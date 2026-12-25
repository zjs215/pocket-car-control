package com.otrong.carcontrol.phone;

/**
 * Single-slot lock-screen continuation queue for foreground-launch and per-action official-confirm
 * vehicle commands triggered while the phone keyguard is locked.
 *
 * <p>Implements MVP Batch 1 safety guards and 4-stage honest closed-loop receipt semantics:
 * <ul>
 *   <li>Risk-tiered TTLs: L1 low-risk ({@code 60s}), L2 elevated ({@code 30s}, e.g. unlock / open
 *       window), L3 high physical risk ({@code 20s}, e.g. trunk / frunk / engine / two-wheel power
 *       on, defaulting to {@link HighRiskMode#CONFIRM_AFTER_UNLOCK}).</li>
 *   <li>Multi-vehicle &amp; direction snapshot idempotency: stores {@code vehicleId} and
 *       {@code expectedDirection} at enqueue time so vehicle switching or intermediate physical-key
 *       state flips on {@code STATEFUL_SINGLE} widgets never cause reverse toggle misfires.</li>
 *   <li>Strictly in-memory single-slot replacement (never persisted to disk across process restarts
 *       so no stale ghost action can ever fire later).</li>
 * </ul>
 */
final class LockedActionQueue {
    static final long TTL_MS = 60_000L;
    static final long L2_TTL_MS = 30_000L;
    static final long L3_TTL_MS = 20_000L;
    static final String ACTION_CANCEL_QUEUED = "com.otrong.carcontrol.phone.CANCEL_LOCKED_QUEUE";
    static final String ACTION_CONFIRM_QUEUED = "com.otrong.carcontrol.phone.CONFIRM_LOCKED_QUEUE";

    enum RiskTier {
        L1_LOW(TTL_MS, "低风险"),
        L2_ELEVATED(L2_TTL_MS, "中高风险"),
        L3_HIGH_PHYSICAL(L3_TTL_MS, "高风险");

        final long ttlMs;
        final String label;

        RiskTier(long ttlMs, String label) {
            this.ttlMs = ttlMs;
            this.label = label;
        }

        long ttlSeconds() {
            return ttlMs / 1_000L;
        }
    }

    enum HighRiskMode {
        CONFIRM_AFTER_UNLOCK("confirm_after_unlock", "解锁后点击确认执行（推荐）"),
        AUTO_ON_UNLOCK("auto_on_unlock", "解锁后自动续跑"),
        UNLOCKED_ONLY("unlocked_only", "仅亮屏解锁态可用");

        final String id;
        final String label;

        HighRiskMode(String id, String label) {
            this.id = id;
            this.label = label;
        }

        static HighRiskMode fromId(String raw) {
            if (raw == null || raw.isBlank()) return CONFIRM_AFTER_UNLOCK;
            String normalized = raw.trim();
            for (HighRiskMode candidate : values()) {
                if (candidate.id.equals(normalized)) return candidate;
            }
            return CONFIRM_AFTER_UNLOCK;
        }
    }

    enum ReceiptStage {
        WAITING_UNLOCK,
        AWAITING_CONFIRM,
        HANDED_OFF,
        VERIFIED_BY_WIDGET,
        OFFICIAL_FAILURE,
        UNVERIFIED_TIMEOUT,
        SKIPPED_ALREADY_AT_TARGET
    }

    enum PollStatus {
        NONE,
        READY_TO_RESUME,
        AWAITING_POST_UNLOCK_CONFIRM,
        EXPIRED,
        BRAND_MISMATCH,
        VEHICLE_MISMATCH,
        DISARMED
    }

    record QueuedContinuation(
            long id,
            String brandId,
            String vehicleId,
            String packageName,
            String appName,
            CarAction action,
            ControlDirection expectedDirection,
            boolean twoWheel,
            RiskTier riskTier,
            HighRiskMode highRiskMode,
            boolean awaitingPostUnlockConfirm,
            boolean canDisableInAuthSettings,
            long enqueuedAtElapsedMs,
            long expiresAtElapsedMs) {

        QueuedContinuation(
                long id,
                String brandId,
                String vehicleId,
                String packageName,
                String appName,
                CarAction action,
                ControlDirection expectedDirection,
                boolean twoWheel,
                RiskTier riskTier,
                HighRiskMode highRiskMode,
                boolean awaitingPostUnlockConfirm,
                long enqueuedAtElapsedMs,
                long expiresAtElapsedMs) {
            this(id, brandId, vehicleId, packageName, appName, action, expectedDirection, twoWheel,
                    riskTier, highRiskMode, awaitingPostUnlockConfirm, false,
                    enqueuedAtElapsedMs, expiresAtElapsedMs);
        }

        QueuedContinuation(
                long id,
                String brandId,
                String packageName,
                String appName,
                CarAction action,
                long enqueuedAtElapsedMs,
                long expiresAtElapsedMs) {
            this(id, brandId, "", packageName, appName, action, null, false,
                    RiskTier.L1_LOW, HighRiskMode.AUTO_ON_UNLOCK, false, false,
                    enqueuedAtElapsedMs, expiresAtElapsedMs);
        }

        long remainingSeconds(long nowElapsedMs) {
            long diff = expiresAtElapsedMs - nowElapsedMs;
            return diff <= 0L ? 0L : Math.max(1L, (diff + 999L) / 1_000L);
        }

        String actionLabel() {
            return actionDisplayLabel(action, twoWheel);
        }

        boolean requiresPostUnlockConfirm() {
            return riskTier == RiskTier.L3_HIGH_PHYSICAL
                    && highRiskMode == HighRiskMode.CONFIRM_AFTER_UNLOCK;
        }
    }

    record PollOutcome(PollStatus status, QueuedContinuation continuation) {}

    private long nextId = 1L;
    private QueuedContinuation activeSlot;

    static String actionDisplayLabel(CarAction action, boolean twoWheel) {
        if (action == null) return "车控";
        if (twoWheel) {
            if (action == CarAction.ENGINE) return "电驱启停";
            if (action == CarAction.TRUNK) return "开座桶";
        }
        return action.label;
    }

    static RiskTier classifyRisk(CarAction action, ControlDirection direction, boolean twoWheel) {
        if (action == null) return RiskTier.L2_ELEVATED;
        return switch (action) {
            case TRUNK, LI_FRUNK, LI_LEFT, LI_RIGHT, ENGINE, LI_REMOTE -> RiskTier.L3_HIGH_PHYSICAL;
            case FIND, CLIMATE, CLIMATE_TOGGLE, HEAT, COOL, PURIFY, DEFROST, LI_WHEEL -> RiskTier.L1_LOW;
            case LOCK -> direction == ControlDirection.LOCK ? RiskTier.L1_LOW : RiskTier.L2_ELEVATED;
            case UNLOCK, LYNK_UNLOCK, WINDOW_VENT, WINDOW_OPEN, WINDOW_TOGGLE, LYNK_WINDOW,
                    SUNROOF, CHARGE_PORT, SENTRY, LYNK_KJCK, LYNK_CCQK -> {
                if ((action.isWindow() || action == CarAction.SUNROOF || action == CarAction.CHARGE_PORT)
                        && direction == ControlDirection.CLOSE) {
                    yield RiskTier.L1_LOW;
                }
                yield RiskTier.L2_ELEVATED;
            }
        };
    }

    static boolean shouldBlockInUnlockedOnlyMode(RiskTier tier, HighRiskMode mode, boolean keyguardLocked) {
        return keyguardLocked
                && tier == RiskTier.L3_HIGH_PHYSICAL
                && mode == HighRiskMode.UNLOCKED_ONLY;
    }

    static String unlockedOnlyBlockedHint(CarAction action, boolean twoWheel) {
        String label = actionDisplayLabel(action, twoWheel);
        return "高风险动作「" + label + "」已设为仅亮屏解锁态可用，请先解锁手机后再操作";
    }

    /**
     * Determines whether a stateful toggle widget has already transitioned past the queued
     * {@code expectedDirection} while the phone was locked (e.g. owner unlocked with physical key,
     * flipping a {@code STATEFUL_SINGLE} lock button's next action from {@code UNLOCK} to
     * {@code LOCK}). Stateless tap controls and dedicated single-direction buttons (where
     * {@code currentDirection == expectedDirection}) return {@code false}.
     */
    static boolean isTargetDirectionAlreadySatisfied(ControlDirection expectedDirection,
                                                     ControlDirection currentDirection,
                                                     boolean statelessTap) {
        if (statelessTap || expectedDirection == null || currentDirection == null) {
            return false;
        }
        return currentDirection != expectedDirection;
    }

    synchronized QueuedContinuation enqueue(String brandId,
                                            String packageName,
                                            String appName,
                                            CarAction action,
                                            long nowElapsedMs) {
        if (brandId == null || brandId.isEmpty() || packageName == null || packageName.isEmpty() || action == null) {
            return null;
        }
        String safeAppName = (appName == null || appName.isBlank()) ? "官方 App" : appName.trim();
        QueuedContinuation slot = new QueuedContinuation(
                nextId++,
                brandId,
                "",
                packageName,
                safeAppName,
                action,
                null,
                false,
                RiskTier.L1_LOW,
                HighRiskMode.AUTO_ON_UNLOCK,
                false,
                false,
                nowElapsedMs,
                nowElapsedMs + TTL_MS);
        activeSlot = slot;
        return slot;
    }

    synchronized QueuedContinuation enqueue(String brandId,
                                            String vehicleId,
                                            String packageName,
                                            String appName,
                                            CarAction action,
                                            ControlDirection expectedDirection,
                                            boolean twoWheel,
                                            HighRiskMode configuredHighRiskMode,
                                            long nowElapsedMs) {
        return enqueue(brandId, vehicleId, packageName, appName, action,
                expectedDirection, twoWheel, configuredHighRiskMode, false, nowElapsedMs);
    }

    synchronized QueuedContinuation enqueue(String brandId,
                                            String vehicleId,
                                            String packageName,
                                            String appName,
                                            CarAction action,
                                            ControlDirection expectedDirection,
                                            boolean twoWheel,
                                            HighRiskMode configuredHighRiskMode,
                                            boolean canDisableInAuthSettings,
                                            long nowElapsedMs) {
        if (brandId == null || brandId.isEmpty() || packageName == null || packageName.isEmpty() || action == null) {
            return null;
        }
        String safeAppName = (appName == null || appName.isBlank()) ? "官方 App" : appName.trim();
        String safeVehicleId = vehicleId == null ? "" : vehicleId.trim();
        RiskTier tier = classifyRisk(action, expectedDirection, twoWheel);
        HighRiskMode mode = configuredHighRiskMode == null ? HighRiskMode.CONFIRM_AFTER_UNLOCK : configuredHighRiskMode;
        QueuedContinuation slot = new QueuedContinuation(
                nextId++,
                brandId,
                safeVehicleId,
                packageName,
                safeAppName,
                action,
                expectedDirection,
                twoWheel,
                tier,
                mode,
                false,
                canDisableInAuthSettings,
                nowElapsedMs,
                nowElapsedMs + tier.ttlMs);
        activeSlot = slot;
        return slot;
    }

    synchronized QueuedContinuation peek(long nowElapsedMs) {
        if (activeSlot == null) return null;
        if (nowElapsedMs >= activeSlot.expiresAtElapsedMs()) {
            activeSlot = null;
            return null;
        }
        return activeSlot;
    }

    synchronized PollOutcome pollOnUnlock(long nowElapsedMs, String currentBrandId, boolean isArmed) {
        return pollOnUnlock(nowElapsedMs, currentBrandId, "", isArmed);
    }

    synchronized PollOutcome pollOnUnlock(long nowElapsedMs,
                                          String currentBrandId,
                                          String currentVehicleId,
                                          boolean isArmed) {
        QueuedContinuation slot = activeSlot;
        if (slot == null) {
            return new PollOutcome(PollStatus.NONE, null);
        }
        if (slot.awaitingPostUnlockConfirm()) {
            if (nowElapsedMs >= slot.expiresAtElapsedMs() || nowElapsedMs < slot.enqueuedAtElapsedMs()) {
                activeSlot = null;
                return new PollOutcome(PollStatus.EXPIRED, slot);
            }
            return new PollOutcome(PollStatus.NONE, null);
        }
        activeSlot = null;
        if (nowElapsedMs >= slot.expiresAtElapsedMs() || nowElapsedMs < slot.enqueuedAtElapsedMs()) {
            return new PollOutcome(PollStatus.EXPIRED, slot);
        }
        if (currentBrandId == null || !currentBrandId.equals(slot.brandId())) {
            return new PollOutcome(PollStatus.BRAND_MISMATCH, slot);
        }
        if (!vehicleMatches(slot.vehicleId(), currentVehicleId)) {
            return new PollOutcome(PollStatus.VEHICLE_MISMATCH, slot);
        }
        if (!isArmed) {
            return new PollOutcome(PollStatus.DISARMED, slot);
        }
        if (slot.requiresPostUnlockConfirm()) {
            QueuedContinuation awaiting = new QueuedContinuation(
                    slot.id(),
                    slot.brandId(),
                    slot.vehicleId(),
                    slot.packageName(),
                    slot.appName(),
                    slot.action(),
                    slot.expectedDirection(),
                    slot.twoWheel(),
                    slot.riskTier(),
                    slot.highRiskMode(),
                    true,
                    slot.canDisableInAuthSettings(),
                    slot.enqueuedAtElapsedMs(),
                    nowElapsedMs + L3_TTL_MS);
            activeSlot = awaiting;
            return new PollOutcome(PollStatus.AWAITING_POST_UNLOCK_CONFIRM, awaiting);
        }
        return new PollOutcome(PollStatus.READY_TO_RESUME, slot);
    }

    synchronized PollOutcome confirmPostUnlock(long nowElapsedMs,
                                               String currentBrandId,
                                               String currentVehicleId,
                                               boolean isArmed) {
        QueuedContinuation slot = activeSlot;
        activeSlot = null;
        if (slot == null) {
            return new PollOutcome(PollStatus.NONE, null);
        }
        if (nowElapsedMs >= slot.expiresAtElapsedMs() || nowElapsedMs < slot.enqueuedAtElapsedMs()) {
            return new PollOutcome(PollStatus.EXPIRED, slot);
        }
        if (currentBrandId == null || !currentBrandId.equals(slot.brandId())) {
            return new PollOutcome(PollStatus.BRAND_MISMATCH, slot);
        }
        if (!vehicleMatches(slot.vehicleId(), currentVehicleId)) {
            return new PollOutcome(PollStatus.VEHICLE_MISMATCH, slot);
        }
        if (!isArmed) {
            return new PollOutcome(PollStatus.DISARMED, slot);
        }
        return new PollOutcome(PollStatus.READY_TO_RESUME, slot);
    }

    private static boolean vehicleMatches(String queuedVehicleId, String currentVehicleId) {
        String q = queuedVehicleId == null ? "" : queuedVehicleId.trim();
        if (q.isEmpty()) return true;
        String c = currentVehicleId == null ? "" : currentVehicleId.trim();
        return q.equals(c);
    }

    synchronized QueuedContinuation expireIfMatches(long expectedId, long nowElapsedMs) {
        if (activeSlot == null || activeSlot.id() != expectedId) return null;
        if (nowElapsedMs < activeSlot.expiresAtElapsedMs()) return null;
        QueuedContinuation expired = activeSlot;
        activeSlot = null;
        return expired;
    }

    synchronized QueuedContinuation clear() {
        QueuedContinuation previous = activeSlot;
        activeSlot = null;
        return previous;
    }

    static String queuedDispatchNote(String appName, CarAction action) {
        return queuedDispatchNote(appName, action, false, RiskTier.L1_LOW, HighRiskMode.AUTO_ON_UNLOCK, false);
    }

    static String queuedDispatchNote(String appName,
                                     CarAction action,
                                     boolean twoWheel,
                                     RiskTier tier,
                                     HighRiskMode mode) {
        return queuedDispatchNote(appName, action, twoWheel, tier, mode, false);
    }

    static String queuedDispatchNote(String appName,
                                     CarAction action,
                                     boolean twoWheel,
                                     RiskTier tier,
                                     HighRiskMode mode,
                                     boolean canDisableInAuthSettings) {
        String safeName = (appName == null || appName.isBlank()) ? "官方 App" : appName.trim();
        String label = actionDisplayLabel(action, twoWheel);
        RiskTier safeTier = tier == null ? RiskTier.L1_LOW : tier;
        long sec = safeTier.ttlSeconds();
        String base = (safeTier == RiskTier.L3_HIGH_PHYSICAL && mode == HighRiskMode.CONFIRM_AFTER_UNLOCK)
                ? "等待手机解锁确认 · 请在 " + sec + " 秒内解锁并点击确认执行「" + label + "」（" + safeName + "）"
                : "等待手机解锁 · 请在 " + sec + " 秒内解锁手机，将自动执行「" + label + "」并转交" + safeName;
        return canDisableInAuthSettings
                ? base + "（" + ForegroundLaunchPolicy.UNNECESSARY_FOREGROUND_DISABLE_HINT + "）"
                : base;
    }

    static String notificationTitle(String appName, CarAction action) {
        return notificationTitle(appName, action, false, RiskTier.L1_LOW, HighRiskMode.AUTO_ON_UNLOCK);
    }

    static String notificationTitle(String appName,
                                    CarAction action,
                                    boolean twoWheel,
                                    RiskTier tier,
                                    HighRiskMode mode) {
        String label = actionDisplayLabel(action, twoWheel);
        RiskTier safeTier = tier == null ? RiskTier.L1_LOW : tier;
        long sec = safeTier.ttlSeconds();
        if (safeTier == RiskTier.L3_HIGH_PHYSICAL && mode == HighRiskMode.CONFIRM_AFTER_UNLOCK) {
            return "高风险车控 · 解锁后需确认「" + label + "」（" + sec + " 秒内有效）";
        }
        return "解锁手机以继续执行「" + label + "」（" + sec + " 秒内有效）";
    }

    static String notificationBody(String appName) {
        return notificationBody(appName, RiskTier.L1_LOW, HighRiskMode.AUTO_ON_UNLOCK, false);
    }

    static String notificationBody(String appName, RiskTier tier, HighRiskMode mode) {
        return notificationBody(appName, tier, mode, false);
    }

    static String notificationBody(String appName,
                                   RiskTier tier,
                                   HighRiskMode mode,
                                   boolean canDisableInAuthSettings) {
        String safeName = (appName == null || appName.isBlank()) ? "官方 App" : appName.trim();
        String base = (tier == RiskTier.L3_HIGH_PHYSICAL && mode == HighRiskMode.CONFIRM_AFTER_UNLOCK)
                ? "防误触保护已启用：解锁后请点击「确认执行」再转交" + safeName + "，或点击取消"
                : "解锁后将自动打开" + safeName + "完成发包；如无需执行可点击下方取消";
        return canDisableInAuthSettings
                ? base + "（" + ForegroundLaunchPolicy.UNNECESSARY_FOREGROUND_DISABLE_HINT + "）"
                : base;
    }

    static String postUnlockConfirmTitle(QueuedContinuation slot) {
        String label = slot == null ? "车控" : slot.actionLabel();
        return "手机已解锁 · 请点击确认执行「" + label + "」（20 秒内有效）";
    }

    static String postUnlockConfirmBody(QueuedContinuation slot) {
        return postUnlockConfirmBody(slot, slot != null && slot.canDisableInAuthSettings());
    }

    static String postUnlockConfirmBody(QueuedContinuation slot, boolean canDisableInAuthSettings) {
        String safeName = (slot == null || slot.appName().isBlank()) ? "官方 App" : slot.appName();
        String base = "高风险动作防误触：点击下方「确认执行」将单次触发并拉起" + safeName;
        return canDisableInAuthSettings
                ? base + "（" + ForegroundLaunchPolicy.UNNECESSARY_FOREGROUND_DISABLE_HINT + "）"
                : base;
    }

    static String receiptTitle(ReceiptStage stage, String appName, String actionLabel, String detail) {
        String safeName = (appName == null || appName.isBlank()) ? "官方 App" : appName.trim();
        String safeAction = (actionLabel == null || actionLabel.isBlank()) ? "车控" : actionLabel.trim();
        return switch (stage) {
            case WAITING_UNLOCK -> "等待手机解锁 · 「" + safeAction + "」";
            case AWAITING_CONFIRM -> "手机已解锁 · 待确认「" + safeAction + "」";
            case HANDED_OFF -> "已转交" + safeName + " · 「" + safeAction + "」";
            case VERIFIED_BY_WIDGET -> safeName + "小组件已确认「" + safeAction + "」状态更新";
            case OFFICIAL_FAILURE -> safeName + "小组件返回「"
                    + ((detail == null || detail.isBlank()) ? "执行失败" : detail.trim()) + "」";
            case UNVERIFIED_TIMEOUT -> "已转交" + safeName + " · 小组件暂未回传「" + safeAction + "」";
            case SKIPPED_ALREADY_AT_TARGET -> "已处于目标状态 · 已跳过重复「" + safeAction + "」";
        };
    }

    static String receiptBody(ReceiptStage stage, String appName, String detail) {
        String safeName = (appName == null || appName.isBlank()) ? "官方 App" : appName.trim();
        return switch (stage) {
            case WAITING_UNLOCK -> "请在有效期内解锁手机以继续执行";
            case AWAITING_CONFIRM -> "点击「确认执行」后单次转交" + safeName;
            case HANDED_OFF -> "已单次触发小组件并拉起" + safeName + "，正在等待车况回读（约 5 秒）";
            case VERIFIED_BY_WIDGET -> "已捕获官方小组件车况变化，本通知将自动收起";
            case OFFICIAL_FAILURE -> (detail == null || detail.isBlank())
                    ? "请打开" + safeName + "核对车辆车门/电源状态" : detail.trim();
            case UNVERIFIED_TIMEOUT -> "未在回读窗口收到小组件刷新，请以" + safeName + "界面实况为准";
            case SKIPPED_ALREADY_AT_TARGET -> "解锁前官方小组件状态已变更为目标方向，避免二次点击反向误控";
        };
    }
}
