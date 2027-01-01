package com.otrong.carcontrol.phone;

/**
 * Single-slot lock-screen continuation queue for foreground-launch and per-action official-confirm
 * vehicle commands triggered while the phone keyguard is locked.
 *
 * <p>Implements safety guards and honest closed-loop receipt semantics:
 * <ul>
 *   <li>Risk-tiered TTLs: L1 low-risk ({@code 60s}), L2 elevated ({@code 30s}, e.g. unlock / open
 *       window), L3 high physical risk ({@code 20s}, e.g. trunk / frunk / engine / two-wheel power
 *       on, defaulting to {@link HighRiskMode#CONFIRM_AFTER_UNLOCK}).</li>
 *   <li>Separate {@link ContinuationStage#PENDING_CLICK} vs
 *       {@link ContinuationStage#CLICKED_PENDING_LAUNCH} so a screen re-lock during the 180ms
 *       post-click launcher handoff never clicks a stateful toggle widget button a second time.</li>
 *   <li>Distinguishes active user keyguard cancellation (aborts immediately) from system BAL block
 *       or relay timeout (marks L2/L3 sensitive commands to require explicit user confirmation
 *       instead of silently firing on a subsequent casual phone unlock).</li>
 *   <li>Request-ID ({@code slot.id()}) locking across confirm, cancel, and expiry callbacks so
 *       stale notifications never affect a newer queued request.</li>
 * </ul>
 */
final class LockedActionQueue {
    static final long TTL_MS = 60_000L;
    static final long L2_TTL_MS = 30_000L;
    static final long L3_TTL_MS = 20_000L;
    static final String ACTION_CANCEL_QUEUED = "com.otrong.carcontrol.phone.CANCEL_LOCKED_QUEUE";
    static final String ACTION_CONFIRM_QUEUED = "com.otrong.carcontrol.phone.CONFIRM_LOCKED_QUEUE";
    static final String EXTRA_SLOT_ID = "com.otrong.carcontrol.phone.LOCKED_SLOT_ID";

    enum ContinuationStage {
        /** Official widget button has NOT been clicked yet (0 clicks performed while waiting). */
        PENDING_CLICK,
        /** Official widget button was ALREADY clicked once; only official foreground page launch remains. */
        CLICKED_PENDING_LAUNCH
    }

    enum RelayInterruption {
        /** User explicitly dismissed or cancelled the system keyguard unlock UI. */
        USER_CANCELLED,
        /** System/ROM rejected automatic keyguard dismiss prompt from background. */
        SYSTEM_BLOCKED,
        /** 12-second relay window elapsed without keyguard completion. */
        RELAY_TIMEOUT
    }

    enum CancelStatus {
        CANCELLED,
        ALREADY_DISPATCHED,
        EXPIRED
    }

    record CancelOutcome(CancelStatus status, QueuedContinuation continuation, long queueId) {
        String wearReplyStatus() {
            return switch (status) {
                case CANCELLED -> "cancelled";
                case ALREADY_DISPATCHED -> "already_dispatched";
                case EXPIRED -> "expired";
            };
        }

        String wearReplyMessage() {
            return switch (status) {
                case CANCELLED -> "已取消锁屏待续发车控";
                case ALREADY_DISPATCHED -> "指令已转交官方 App，无法撤回";
                case EXPIRED -> "锁屏待续发已过期或已结束";
            };
        }
    }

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
        HANDED_OFF_PENDING_VERIFY,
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
            ContinuationStage stage,
            boolean explicitContinueRequired,
            boolean awaitingPostUnlockConfirm,
            boolean canDisableInAuthSettings,
            long enqueuedAtElapsedMs,
            long expiresAtElapsedMs,
            String customActionLabel) {

        QueuedContinuation {
            customActionLabel = customActionLabel == null ? "" : customActionLabel.trim();
        }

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
                ContinuationStage stage,
                boolean explicitContinueRequired,
                boolean awaitingPostUnlockConfirm,
                boolean canDisableInAuthSettings,
                long enqueuedAtElapsedMs,
                long expiresAtElapsedMs) {
            this(id, brandId, vehicleId, packageName, appName, action, expectedDirection, twoWheel,
                    riskTier, highRiskMode, stage, explicitContinueRequired,
                    awaitingPostUnlockConfirm, canDisableInAuthSettings,
                    enqueuedAtElapsedMs, expiresAtElapsedMs, "");
        }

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
                boolean canDisableInAuthSettings,
                long enqueuedAtElapsedMs,
                long expiresAtElapsedMs) {
            this(id, brandId, vehicleId, packageName, appName, action, expectedDirection, twoWheel,
                    riskTier, highRiskMode, ContinuationStage.PENDING_CLICK, false,
                    awaitingPostUnlockConfirm, canDisableInAuthSettings,
                    enqueuedAtElapsedMs, expiresAtElapsedMs, "");
        }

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

        boolean shouldClickWidget() {
            return stage == ContinuationStage.PENDING_CLICK;
        }

        long remainingMillis(long nowElapsedMs) {
            long diff = expiresAtElapsedMs - nowElapsedMs;
            return Math.max(0L, diff);
        }

        long remainingSeconds(long nowElapsedMs) {
            long diff = expiresAtElapsedMs - nowElapsedMs;
            return diff <= 0L ? 0L : Math.max(1L, (diff + 999L) / 1_000L);
        }

        String actionLabel() {
            return !customActionLabel.isEmpty() ? customActionLabel : actionDisplayLabel(action, twoWheel);
        }

        boolean requiresPostUnlockConfirm() {
            return stage == ContinuationStage.PENDING_CLICK
                    && riskTier == RiskTier.L3_HIGH_PHYSICAL
                    && highRiskMode == HighRiskMode.CONFIRM_AFTER_UNLOCK;
        }

        boolean requiresExplicitConfirmOnUnlock(boolean explicitContinueFromNotice) {
            if (stage != ContinuationStage.PENDING_CLICK) {
                return false;
            }
            if (requiresPostUnlockConfirm()) {
                return true;
            }
            return explicitContinueRequired
                    && !explicitContinueFromNotice
                    && riskTier != RiskTier.L1_LOW;
        }
    }

    record PollOutcome(PollStatus status, QueuedContinuation continuation) {}

    private long nextId = 1L;
    private QueuedContinuation activeSlot;
    private long lastDispatchedSlotId = -1L;

    static String actionDisplayLabel(CarAction action, boolean twoWheel) {
        if (action == null) return "车控";
        if (twoWheel) {
            if (action == CarAction.ENGINE) return "电驱启停";
            if (action == CarAction.TRUNK) return "开座桶";
        }
        return action.label;
    }

    static String actionDisplayLabel(BrandConfig brand, CarAction action, String slotLabel) {
        if (action == null) return "车控";
        CarAction canonical = brand == null ? action : brand.canonicalControlAction(action);
        if (slotLabel != null && !slotLabel.trim().isEmpty()) {
            String expanded = PhoneCockpitCard.expandStandardShortActionLabel(slotLabel.trim());
            return brand != null ? brand.vehicleType().sanitizeActionLabel(canonical, expanded) : expanded;
        }
        if (brand != null) {
            if (brand.isTwoWheel()) {
                if (canonical == CarAction.ENGINE) return "电驱启停";
                if (canonical == CarAction.TRUNK) return "开座桶";
            }
            String resolved = brand.defaultActionLabel(action);
            if (!resolved.isEmpty()) return resolved;
        }
        return actionDisplayLabel(canonical, brand != null && brand.isTwoWheel());
    }

    static RiskTier classifyRisk(BrandConfig brand, CarAction action, ControlDirection direction) {
        CarAction effective = brand == null ? action : brand.canonicalControlAction(action);
        return classifyRisk(effective, direction, brand != null && brand.isTwoWheel());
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
        return unlockedOnlyBlockedHint(actionDisplayLabel(action, twoWheel));
    }

    static String unlockedOnlyBlockedHint(String actionLabel) {
        String safe = (actionLabel == null || actionLabel.trim().isEmpty()) ? "车控" : actionLabel.trim();
        return "高风险动作「" + safe + "」已设为仅亮屏解锁态可用，请先解锁手机后再操作";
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
                ContinuationStage.PENDING_CLICK,
                false,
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
        return enqueue(brandId, vehicleId, packageName, appName, action,
                expectedDirection, twoWheel, configuredHighRiskMode, canDisableInAuthSettings,
                classifyRisk(action, expectedDirection, twoWheel), "", nowElapsedMs);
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
                                            RiskTier resolvedRiskTier,
                                            String customActionLabel,
                                            long nowElapsedMs) {
        if (brandId == null || brandId.isEmpty() || packageName == null || packageName.isEmpty() || action == null) {
            return null;
        }
        String safeAppName = (appName == null || appName.isBlank()) ? "官方 App" : appName.trim();
        String safeVehicleId = vehicleId == null ? "" : vehicleId.trim();
        RiskTier tier = resolvedRiskTier == null ? classifyRisk(action, expectedDirection, twoWheel) : resolvedRiskTier;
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
                ContinuationStage.PENDING_CLICK,
                false,
                false,
                canDisableInAuthSettings,
                nowElapsedMs,
                nowElapsedMs + tier.ttlMs,
                customActionLabel);
        activeSlot = slot;
        return slot;
    }

    /**
     * Enqueues a post-click foreground-launch-only continuation when the phone re-locked within the
     * 180ms handoff delay AFTER the official widget button was already clicked once. Resuming this
     * slot on unlock opens the official app page without ever clicking the widget button again.
     */
    synchronized QueuedContinuation enqueueLaunchOnly(String brandId,
                                                      String vehicleId,
                                                      String packageName,
                                                      String appName,
                                                      CarAction action,
                                                      boolean twoWheel,
                                                      boolean canDisableInAuthSettings,
                                                      long nowElapsedMs) {
        if (brandId == null || brandId.isEmpty() || packageName == null || packageName.isEmpty() || action == null) {
            return null;
        }
        String safeAppName = (appName == null || appName.isBlank()) ? "官方 App" : appName.trim();
        String safeVehicleId = vehicleId == null ? "" : vehicleId.trim();
        QueuedContinuation slot = new QueuedContinuation(
                nextId++,
                brandId,
                safeVehicleId,
                packageName,
                safeAppName,
                action,
                null,
                twoWheel,
                RiskTier.L1_LOW,
                HighRiskMode.AUTO_ON_UNLOCK,
                ContinuationStage.CLICKED_PENDING_LAUNCH,
                false,
                false,
                canDisableInAuthSettings,
                nowElapsedMs,
                nowElapsedMs + L2_TTL_MS);
        activeSlot = slot;
        return slot;
    }

    synchronized QueuedContinuation onRelayInterrupted(RelayInterruption interruption,
                                                       long expectedSlotId,
                                                       long nowElapsedMs) {
        if (activeSlot == null) return null;
        if (nowElapsedMs >= activeSlot.expiresAtElapsedMs()) {
            activeSlot = null;
            return null;
        }
        if (expectedSlotId > 0L && activeSlot.id() != expectedSlotId) {
            return null;
        }
        if (interruption == RelayInterruption.USER_CANCELLED) {
            QueuedContinuation cancelled = activeSlot;
            activeSlot = null;
            return cancelled;
        }
        if (activeSlot.stage() == ContinuationStage.PENDING_CLICK
                && activeSlot.riskTier() != RiskTier.L1_LOW
                && !activeSlot.explicitContinueRequired()) {
            activeSlot = new QueuedContinuation(
                    activeSlot.id(),
                    activeSlot.brandId(),
                    activeSlot.vehicleId(),
                    activeSlot.packageName(),
                    activeSlot.appName(),
                    activeSlot.action(),
                    activeSlot.expectedDirection(),
                    activeSlot.twoWheel(),
                    activeSlot.riskTier(),
                    activeSlot.highRiskMode(),
                    activeSlot.stage(),
                    true,
                    activeSlot.awaitingPostUnlockConfirm(),
                    activeSlot.canDisableInAuthSettings(),
                    activeSlot.enqueuedAtElapsedMs(),
                    activeSlot.expiresAtElapsedMs(),
                    activeSlot.customActionLabel());
        }
        return activeSlot;
    }

    // A claim removes the one live continuation BEFORE calling into another process.
    // Neither an unlock broadcast nor a late cancel can become a second sender.
    synchronized boolean claimForJump(QueuedContinuation expected, long nowElapsedMs) {
        if (!jumpEligible(expected) || peek(nowElapsedMs) != expected) return false;
        activeSlot = null;
        lastDispatchedSlotId = expected.id();
        return true;
    }

    static boolean jumpEligible(QueuedContinuation slot) {
        return slot != null && slot.shouldClickWidget() && !slot.awaitingPostUnlockConfirm()
                && !ForegroundLaunchPolicy.requiresTailgOfficialConfirm(slot.brandId(), slot.action())
                && !slot.requiresExplicitConfirmOnUnlock(false)
                && !shouldBlockInUnlockedOnlyMode(slot.riskTier(), slot.highRiskMode(), true);
    }

    synchronized void markDispatched(long slotId) {
        if (slotId > 0L) {
            lastDispatchedSlotId = slotId;
        }
    }

    synchronized CancelOutcome cancelForWear(long expectedSlotId, long nowElapsedMs) {
        if (activeSlot != null) {
            if (nowElapsedMs >= activeSlot.expiresAtElapsedMs()) {
                long expiredId = activeSlot.id();
                activeSlot = null;
                if (expectedSlotId > 0L && expectedSlotId == lastDispatchedSlotId) {
                    return new CancelOutcome(CancelStatus.ALREADY_DISPATCHED, null, expectedSlotId);
                }
                return new CancelOutcome(CancelStatus.EXPIRED, null, expectedSlotId > 0L ? expectedSlotId : expiredId);
            }
            if (expectedSlotId <= 0L || activeSlot.id() == expectedSlotId) {
                QueuedContinuation cancelled = activeSlot;
                activeSlot = null;
                return new CancelOutcome(CancelStatus.CANCELLED, cancelled, cancelled.id());
            }
        }
        if (expectedSlotId > 0L && expectedSlotId == lastDispatchedSlotId) {
            return new CancelOutcome(CancelStatus.ALREADY_DISPATCHED, null, expectedSlotId);
        }
        return new CancelOutcome(CancelStatus.EXPIRED, null, Math.max(0L, expectedSlotId));
    }

    synchronized QueuedContinuation cancelIfMatches(long expectedSlotId) {
        if (activeSlot == null) return null;
        if (expectedSlotId > 0L && activeSlot.id() != expectedSlotId) return null;
        QueuedContinuation cancelled = activeSlot;
        activeSlot = null;
        return cancelled;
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
        return pollOnUnlock(nowElapsedMs, currentBrandId, "", isArmed, 0L, false);
    }

    synchronized PollOutcome pollOnUnlock(long nowElapsedMs,
                                          String currentBrandId,
                                          String currentVehicleId,
                                          boolean isArmed) {
        return pollOnUnlock(nowElapsedMs, currentBrandId, currentVehicleId, isArmed, 0L, false);
    }

    synchronized PollOutcome pollOnUnlock(long nowElapsedMs,
                                          String currentBrandId,
                                          String currentVehicleId,
                                          boolean isArmed,
                                          long expectedSlotId,
                                          boolean explicitContinueFromNotice) {
        QueuedContinuation slot = activeSlot;
        if (slot == null) {
            return new PollOutcome(PollStatus.NONE, null);
        }
        if (expectedSlotId > 0L && slot.id() != expectedSlotId) {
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
        if (slot.requiresExplicitConfirmOnUnlock(explicitContinueFromNotice)) {
            long confirmExpiry = slot.requiresPostUnlockConfirm()
                    ? (nowElapsedMs + L3_TTL_MS)
                    : Math.min(slot.expiresAtElapsedMs(), nowElapsedMs + L3_TTL_MS);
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
                    slot.stage(),
                    slot.explicitContinueRequired(),
                    true,
                    slot.canDisableInAuthSettings(),
                    slot.enqueuedAtElapsedMs(),
                    confirmExpiry,
                    slot.customActionLabel());
            activeSlot = awaiting;
            return new PollOutcome(PollStatus.AWAITING_POST_UNLOCK_CONFIRM, awaiting);
        }
        return new PollOutcome(PollStatus.READY_TO_RESUME, slot);
    }

    synchronized PollOutcome confirmPostUnlock(long nowElapsedMs,
                                               String currentBrandId,
                                               String currentVehicleId,
                                               boolean isArmed) {
        return confirmPostUnlock(0L, nowElapsedMs, currentBrandId, currentVehicleId, isArmed);
    }

    synchronized PollOutcome confirmPostUnlock(long expectedSlotId,
                                               long nowElapsedMs,
                                               String currentBrandId,
                                               String currentVehicleId,
                                               boolean isArmed) {
        QueuedContinuation slot = activeSlot;
        if (slot == null) {
            return new PollOutcome(PollStatus.NONE, null);
        }
        if (expectedSlotId > 0L && slot.id() != expectedSlotId) {
            // Stale confirmation from an outdated notification must never clobber a newer active request.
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
        return new PollOutcome(PollStatus.READY_TO_RESUME, slot);
    }

    static boolean vehicleMatches(String queuedVehicleId, String currentVehicleId) {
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
        return queuedDispatchNoteForLabel(
                appName, actionDisplayLabel(action, twoWheel), tier, mode, canDisableInAuthSettings);
    }

    static String queuedDispatchNoteForLabel(String appName,
                                             String actionLabel,
                                             RiskTier tier,
                                             HighRiskMode mode,
                                             boolean canDisableInAuthSettings) {
        String safeName = (appName == null || appName.isBlank()) ? "官方 App" : appName.trim();
        String label = (actionLabel == null || actionLabel.trim().isEmpty()) ? "车控" : actionLabel.trim();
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

    static String notificationTitle(QueuedContinuation slot) {
        if (slot == null) return notificationTitleForLabel("车控", RiskTier.L1_LOW, HighRiskMode.AUTO_ON_UNLOCK);
        return notificationTitleForLabel(slot.actionLabel(), slot.riskTier(), slot.highRiskMode());
    }

    static String notificationTitle(String appName,
                                    CarAction action,
                                    boolean twoWheel,
                                    RiskTier tier,
                                    HighRiskMode mode) {
        return notificationTitleForLabel(actionDisplayLabel(action, twoWheel), tier, mode);
    }

    private static String notificationTitleForLabel(String actionLabel,
                                                    RiskTier tier,
                                                    HighRiskMode mode) {
        String label = (actionLabel == null || actionLabel.trim().isEmpty()) ? "车控" : actionLabel.trim();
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
                : "点击「解锁并继续」完成认证后将单次转交" + safeName + "；如无需执行可点击取消";
        return canDisableInAuthSettings
                ? base + "（" + ForegroundLaunchPolicy.UNNECESSARY_FOREGROUND_DISABLE_HINT + "）"
                : base;
    }

    static String postUnlockConfirmTitle(QueuedContinuation slot) {
        return postUnlockConfirmTitle(slot, "");
    }

    static String postUnlockConfirmTitle(QueuedContinuation slot, String vehicleName) {
        String label = slot == null ? "车控" : slot.actionLabel();
        String prefix = (vehicleName == null || vehicleName.isBlank()) ? "" : ("[" + vehicleName.trim() + "] ");
        if (slot != null && slot.riskTier() != RiskTier.L3_HIGH_PHYSICAL) {
            return prefix + "手机已解锁 · 请点击继续执行「" + label + "」";
        }
        return prefix + "手机已解锁 · 请点击确认执行「" + label + "」（20 秒内有效）";
    }

    static String postUnlockConfirmBody(QueuedContinuation slot) {
        return postUnlockConfirmBody(slot, slot != null && slot.canDisableInAuthSettings());
    }

    static String postUnlockConfirmBody(QueuedContinuation slot, boolean canDisableInAuthSettings) {
        String safeName = (slot == null || slot.appName().isBlank()) ? "官方 App" : slot.appName();
        String base = (slot != null && slot.riskTier() != RiskTier.L3_HIGH_PHYSICAL)
                ? "解锁接力超时保护：点击下方「确认执行」单次触发并打开" + safeName
                : "高风险动作防误触：点击下方「确认执行」将单次触发并拉起" + safeName;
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
            case HANDED_OFF_PENDING_VERIFY -> "已转交" + safeName + " · 「" + safeAction + "」结果待核对";
            case VERIFIED_BY_WIDGET -> safeName + "小组件已确认「" + safeAction + "」状态更新";
            case OFFICIAL_FAILURE -> safeName + "小组件返回「"
                    + ((detail == null || detail.isBlank()) ? "执行失败" : detail.trim()) + "」";
            case UNVERIFIED_TIMEOUT -> "已转交" + safeName + " · 小组件暂未回传「" + safeAction + "」（结果待核对）";
            case SKIPPED_ALREADY_AT_TARGET -> "已处于目标状态 · 已跳过重复「" + safeAction + "」";
        };
    }

    static String receiptBody(ReceiptStage stage, String appName, String detail) {
        String safeName = (appName == null || appName.isBlank()) ? "官方 App" : appName.trim();
        return switch (stage) {
            case WAITING_UNLOCK -> "请在有效期内解锁手机以继续执行";
            case AWAITING_CONFIRM -> "点击「确认执行」后单次转交" + safeName;
            case HANDED_OFF -> "已单次触发小组件并拉起" + safeName + "，正在等待车况回读（约 5 秒）";
            case HANDED_OFF_PENDING_VERIFY -> "小组件已刷新但无法单向证实目标状态，请以" + safeName + "界面实况为准";
            case VERIFIED_BY_WIDGET -> "已核对同车目标状态匹配，本通知将自动收起";
            case OFFICIAL_FAILURE -> (detail == null || detail.isBlank())
                    ? "请打开" + safeName + "核对车辆车门/电源状态" : detail.trim();
            case UNVERIFIED_TIMEOUT -> "未在回读窗口确认目标状态，请以" + safeName + "界面实况为准";
            case SKIPPED_ALREADY_AT_TARGET -> "解锁前官方小组件状态已变更为目标方向，避免二次点击反向误控";
        };
    }
}
