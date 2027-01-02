package com.otrong.carcontrol.phone;

import android.appwidget.AppWidgetManager;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Pure-Java policy rules decoupling vehicle control authorization and voice dispatch from wearable links.
 */
final class ControlPolicy {
    static final long SETUP_DISARM_GRACE_MS = 30_000L;
    static final String PHONE_STATE_CHECK_DISABLE_HINT =
            "可在「车控授权 → 授权确认」关闭「开关状态确认」直控";
    static final String PHONE_STATE_CHECK_DISABLE_SUFFIX =
            "（" + PHONE_STATE_CHECK_DISABLE_HINT + "）";
    static final String WEAR_STATE_CHECK_DISABLE_SUFFIX =
            "（可在手机「车控授权 → 授权确认」关闭「开关状态确认」直控）";
    static final String REAR_DIRECTION_UNKNOWN_COMPACT_HINT =
            "方向待确认·可在手机「授权确认」关状态确认";

    enum DisarmDecision {
        KEEP_ARMED,
        HOLD_GRACE,
        DISARM_NOW
    }

    private ControlPolicy() {}

    /**
     * Saved control authorization record. External brands bind authorization to the exact verified
     * signed rule payload SHA-256 and pack version in addition to brand ID and widget card ID.
     */
    record AuthorizationRecord(String brandId, int cardId, int packVersion, String packSha256) {
        static final int NO_PACK_VERSION = -1;

        static AuthorizationRecord forBrand(String brandId, int cardId, boolean external, BrandPack pack) {
            if (!external) {
                return new AuthorizationRecord(brandId, cardId, NO_PACK_VERSION, "");
            }
            if (pack == null || !pack.hasVerifiedPayload()) {
                throw new IllegalArgumentException("External authorization requires a verified brand pack");
            }
            return new AuthorizationRecord(brandId, cardId, pack.version(), pack.payloadSha256());
        }

        boolean matches(String currentBrandId, boolean external, BrandPack currentPack,
                        int candidateCardId, boolean officialMatched, boolean updatingPack) {
            if (updatingPack
                    || candidateCardId == AppWidgetManager.INVALID_APPWIDGET_ID
                    || cardId != candidateCardId) {
                return false;
            }
            if (currentBrandId == null || currentBrandId.isEmpty() || !currentBrandId.equals(brandId)) {
                return false;
            }
            if (!external) return true;
            if (!officialMatched || currentPack == null || !currentPack.hasVerifiedPayload()) return false;
            if (!currentBrandId.equals(currentPack.id())) return false;
            if (packVersion < 1 || packVersion != currentPack.version()) return false;
            return packSha256 != null && packSha256.equals(currentPack.payloadSha256());
        }
    }

    static boolean canArm(boolean hasCard, boolean hasReadyControl) {
        return hasCard && hasReadyControl;
    }

    /**
     * Evaluates whether a widget state change should permanently revoke saved control authorization
     * immediately, hold revocation for a bounded grace window during transient official-app cold
     * start / refresh skeleton frames (while {@code isArmed()} already blocks dispatch), or keep
     * authorization intact.
     */
    static DisarmDecision evaluateAutoDisarm(boolean hasSavedArmedCard,
                                             boolean isCurrentlyArmed,
                                             boolean hasDeferredAuthorization,
                                             boolean sameBoundAuthorizedCardInSetupOrUnavailable,
                                             long graceDeadlineElapsedMs,
                                             long nowElapsedMs) {
        if (!hasSavedArmedCard || isCurrentlyArmed || hasDeferredAuthorization) {
            return DisarmDecision.KEEP_ARMED;
        }
        if (!sameBoundAuthorizedCardInSetupOrUnavailable) {
            return DisarmDecision.DISARM_NOW;
        }
        if (graceDeadlineElapsedMs <= 0L || nowElapsedMs < graceDeadlineElapsedMs) {
            return DisarmDecision.HOLD_GRACE;
        }
        return DisarmDecision.DISARM_NOW;
    }

    /** One bounded wait per widget binding. This can retain a record, never authorize dispatch. */
    static final class SetupGrace {
        private final BiConsumer<Runnable, Long> schedule;
        private final Consumer<Runnable> cancel;
        private final Runnable onExpiry;
        private long deadline;
        private Runnable pending;

        SetupGrace(BiConsumer<Runnable, Long> schedule, Consumer<Runnable> cancel, Runnable onExpiry) {
            this.schedule = schedule;
            this.cancel = cancel;
            this.onExpiry = onExpiry;
        }

        boolean pending() { return pending != null; }

        boolean holding(long now) { return pending() && now < deadline; }

        DisarmDecision evaluate(boolean saved, boolean armed, boolean deferred, boolean matchingSetup, long now) {
            DisarmDecision decision = evaluateAutoDisarm(saved, armed, deferred, matchingSetup, deadline, now);
            if (decision != DisarmDecision.HOLD_GRACE) {
                clear();
            } else if (!pending()) {
                deadline = now + SETUP_DISARM_GRACE_MS;
                pending = new Runnable() {
                    @Override public void run() {
                        if (pending != this) return;
                        pending = null;
                        deadline = 0L;
                        onExpiry.run();
                    }
                };
                schedule.accept(pending, SETUP_DISARM_GRACE_MS);
            }
            return decision;
        }

        void clear() {
            if (pending()) cancel.accept(pending);
            pending = null;
            deadline = 0L;
        }
    }

    static boolean shouldListenWidgets(boolean screenVisible, boolean wearServiceRunning,
                                       boolean voiceEnabled, boolean armed) {
        return shouldListenWidgets(screenVisible, wearServiceRunning, voiceEnabled, false, armed, false);
    }

    static boolean shouldListenWidgets(boolean screenVisible, boolean wearServiceRunning,
                                       boolean voiceEnabled, boolean keyMonitoringRunning,
                                       boolean armed) {
        return shouldListenWidgets(screenVisible, wearServiceRunning, voiceEnabled, keyMonitoringRunning, armed, false);
    }

    static boolean shouldListenWidgets(boolean screenVisible, boolean wearServiceRunning,
                                       boolean voiceEnabled, boolean keyMonitoringRunning,
                                       boolean armed, boolean configuringWidget) {
        return shouldListenWidgets(screenVisible, wearServiceRunning, voiceEnabled, keyMonitoringRunning,
                armed, configuringWidget, false);
    }

    static boolean shouldListenWidgets(boolean screenVisible, boolean wearServiceRunning,
                                       boolean voiceEnabled, boolean keyMonitoringRunning,
                                       boolean armed, boolean configuringWidget,
                                       boolean hasActiveAuxiliaryConsumer) {
        return screenVisible || configuringWidget || wearServiceRunning || hasActiveAuxiliaryConsumer
                || ((voiceEnabled || keyMonitoringRunning) && armed);
    }

    /**
     * Determines whether a background {@code RemoteViews} update must traverse and hash the widget
     * View tree immediately, or keep the fresh {@code RemoteViews} inflated in memory and defer
     * View-tree parsing until the next active command / UI / status read (zero IPC latency).
     */
    static boolean shouldParseWidgetImmediately(boolean screenVisible,
                                                boolean configuringWidget,
                                                boolean deferredAuthorization,
                                                boolean hasActiveWearSession,
                                                boolean hasListeningQuickTiles,
                                                boolean hasPendingControlOrConfirmation) {
        return screenVisible
                || configuringWidget
                || deferredAuthorization
                || hasActiveWearSession
                || hasListeningQuickTiles
                || hasPendingControlOrConfirmation;
    }

    static String liveControlNotice(String pauseMessage, boolean requireWearService,
                                    boolean wearServiceRunning, boolean armed) {
        if (pauseMessage != null && !pauseMessage.isEmpty()) return pauseMessage;
        if (requireWearService && !wearServiceRunning) return "请先启动手机端穿戴通信";
        return armed ? "" : "请在手机点击「允许车控」";
    }

    static String decorateWearDirectionBlockReason(String reason,
                                                   boolean isDirectionUnknown,
                                                   boolean switchStateCheck) {
        if (reason == null || reason.isEmpty()) return "";
        if (!switchStateCheck || !isDirectionUnknown || reason.contains("开关状态确认")) {
            return reason;
        }
        return reason + WEAR_STATE_CHECK_DISABLE_SUFFIX;
    }

    static String decoratePhoneDirectionBlockReason(String reason,
                                                    boolean isDirectionUnknown,
                                                    boolean switchStateCheck) {
        if (reason == null || reason.isEmpty()) return "";
        if (!switchStateCheck || !isDirectionUnknown || reason.contains("开关状态确认")) {
            return reason;
        }
        return reason + PHONE_STATE_CHECK_DISABLE_SUFFIX;
    }

    static String resolveRearBlockedFeedback(String fallbackOrBlockedReason,
                                             boolean isDirectionUnknown,
                                             boolean switchStateCheck) {
        if (switchStateCheck && isDirectionUnknown) {
            return REAR_DIRECTION_UNKNOWN_COMPACT_HINT;
        }
        return (fallbackOrBlockedReason == null || fallbackOrBlockedReason.isEmpty())
                ? "按键暂不可用·请点刷新"
                : fallbackOrBlockedReason;
    }

    static boolean shouldExpandArmedControlHint(boolean armed,
                                                boolean anyWearableConfirmOn,
                                                boolean unnecessaryFgLaunch,
                                                boolean hasPendingVoiceConfirm,
                                                boolean hasPendingPhoneConfirm) {
        return !armed
                || anyWearableConfirmOn
                || unnecessaryFgLaunch
                || hasPendingVoiceConfirm
                || hasPendingPhoneConfirm;
    }

    static String armedControlStatusHint(boolean externalControl,
                                         boolean anyWearableConfirmOn,
                                         boolean unnecessaryFgLaunch) {
        if (unnecessaryFgLaunch && anyWearableConfirmOn) {
            return "车控已授权 · 当前开启了穿戴二次确认与非必需「允许跳转官方 App 执行」（锁屏需解锁手机），可在下方「授权确认」按需关闭";
        }
        if (unnecessaryFgLaunch) {
            return "车控已授权 · 纯后台车型误开了「允许跳转官方 App 执行」（锁屏控车需解锁手机确认），可在下方「授权确认」关闭";
        }
        if (anyWearableConfirmOn) {
            return "车控已授权 · 手表/手环点击默认需二次确认，可在下方「授权确认」按动作关闭";
        }
        return externalControl
                ? "车控已授权 · 已设为免二次确认无感直控"
                : "车控已授权 · 可用米家语音或穿戴端控车";
    }

    /**
     * Single-line concise subtitle for the Cockpit Authorization Master Card when armed, avoiding
     * 3-line wrapped paragraphs on the home screen while exposing a clear tap-to-optimize cue.
     */
    static String compactArmedControlSubtitle(boolean unnecessaryFgLaunch) {
        if (unnecessaryFgLaunch) {
            return "纯后台车型已开前台跳转（锁屏需解锁） · 点此优化 ›";
        }
        return CockpitControlBarPolicy.ARMED_CONCISE_SUBTITLE;
    }

    static String confirmationDialogTopHint() {
        return "手表/手环点击默认需二次确认防误触（寻车默认直发），米家语音默认直控，NFC 碰一碰与外部自动化默认仅高风险动作需确认；下方可按动作与通道独立开关。";
    }

    static String compactConfirmationTopHint() {
        return "开启即需二次确认防误触，关闭则免确认直发";
    }

    static String compactStrictRefreshSubtitle() {
        return "开启后控车前先刷新小组件，关闭则即点即发";
    }

    static String strictRefreshInfoDetail(boolean hasOwnerButtons) {
        if (hasOwnerButtons) {
            return "默认关闭（即点即发，不因超过 10 分钟未刷新而隐藏控车按钮）；开启后仅在最近 10 分钟内有新车况时允许控车。";
        }
        return "默认关闭（即点即发，不卡 10 分钟车况时效）；开启后控车前先尝试刷新小组件，若最近 10 分钟内已有有效车况，刷新超时后也会自动兜底放行。";
    }

    static String compactSwitchStateCheckSubtitle() {
        return "车况过期或状态未知时先拦截确认，关闭则直接发送";
    }

    static String switchStateCheckInfoDetail() {
        return "生效范围涵盖米家语音、控制中心磁贴、手表/手环与无感钥匙：\n\n"
                + "• 开启时：当小组件车况过期或单键开关方向未知时先尝试刷新或拦截确认，防止反相误触；\n"
                + "• 关闭时：不因方向未知或车况滞后等待刷新，直接向官方小组件发送点击（无感钥匙在独立解锁键、卡片待解锁或确认离车后默认免等待直解）。";
    }

    static String enableControlDialogIntro(BrandConfig brand) {
        return enableControlDialogIntro(brand, false);
    }

    static String enableControlDialogIntro(BrandConfig brand, boolean duplicateLockIconsDropped) {
        String base;
        if (brand != null && brand.ownerButtons != null) {
            base = "请确认官方小组件当前绑定车辆。手表/手环默认需二次确认（寻车默认直发）、米家语音默认直控，均可在首页「车控授权 → 授权确认」按动作关闭。";
        } else if (brand != null && brand.controls != null) {
            base = "请确认官方小组件选中目标车辆。手表/手环默认需二次确认（寻车默认直发）、米家语音默认直控，均可在首页「车控授权 → 授权确认」按动作关闭"
                    + (brand.controls.isIconButtons() ? "。" : "，授权驾驶可能启动车辆。");
        } else {
            String brandName = brand == null ? "官方" : brand.name;
            base = "请确认当前卡片选中目标车辆，且映射按钮与" + brandName + "小组件配置一致。手表/手环默认需二次确认（寻车默认直发）、米家语音默认直控，均可在首页「车控授权 → 授权确认」按需关闭。"
                    + (brand == BrandConfig.LYNKCO ? "领克语音无需穿戴设备。切换车锁、车窗或后备箱会点击对应的官方按钮，由车主判断当前状态。与本次动作匹配的官方弹窗可由伴侣提交。" : "");
        }
        return duplicateLockIconsDropped
                ? (base + "\n\n提示：" + WidgetConfigurationPolicy.DUPLICATE_LOCK_ICONS_HINT)
                : base;
    }

    static String wearTriggerModeHint(boolean longPress) {
        if (longPress) {
            return "按住穿戴按钮蓄力直接执行，免穿戴端二次确认框";
        }
        return "点击穿戴按钮后按需弹出二次确认框（手表/手环默认二次确认、米家语音默认直控，均可在首页「车控授权 → 授权确认」关闭）";
    }

    /** Transient widget refresh or confirmation-overlay wait states should not spam passive diagnostic warnings. */
    static boolean isTransientWidgetBlock(String slotState, String blockedReason) {
        return "loading".equals(slotState)
                || "加载中".equals(blockedReason)
                || GalaxyWidgets.WAITING_FOR_WIDGET_REASON.equals(blockedReason);
    }

    static final String MANUAL_DISARM_REASON = "手动关闭车控授权";

    static String manualDisarmConfirmTitle() {
        return "关闭车控授权";
    }

    static String manualDisarmConfirmMessage(String brandName) {
        String safeBrand = (brandName == null || brandName.trim().isEmpty()) ? "当前车辆" : brandName.trim();
        return "关闭后将暂停" + safeBrand + "穿戴控车、米家语音直控与无感钥匙自动解闭锁监测。后续可随时重新开启。";
    }

    static String formatDisarmEventDetail(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        return "车控、语音直控与无感钥匙监测已暂停" + (trimmed.isEmpty() ? "" : " · " + trimmed);
    }

    static final String DISARMED_CONFIRMATION_BANNER_TEXT = "当前车控未开启 · 保存下方规则不会开启控车";
    static final String DISARMED_CONFIRMATION_BANNER_ACTION = "立即开启";
    static final String DISARMED_CONFIRMATION_SAVED_HINT = "确认规则已保存 · 车控尚未开启，请点击「允许车控」开启";
    static final String STALE_AUTHORIZATION_RETRY_TOAST = "小组件状态已更新，请再次点击确认开启";

    static boolean shouldShowDisarmedConfirmationBanner(boolean armed, boolean readOnly) {
        return !armed && !readOnly;
    }

    static boolean needsDisplayedAuthorizationSync(
            ControlAuthorizationPrompt.Target displayed,
            ControlAuthorizationPrompt.Target live) {
        return live != null
                && live.card() != null
                && live.brand() != null
                && !live.brand().readOnly()
                && !live.armed()
                && !live.equals(displayed);
    }

    static String resolveArmBlockedToast(String brandName, String lastResult) {
        String trimmed = lastResult == null ? "" : lastResult.trim();
        if (!trimmed.isEmpty()) {
            return trimmed;
        }
        String safeBrand = (brandName == null || brandName.trim().isEmpty()) ? "官方" : brandName.trim();
        return "请先核对" + safeBrand + "卡片按钮和车况";
    }
}
