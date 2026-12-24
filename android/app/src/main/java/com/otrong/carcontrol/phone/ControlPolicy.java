package com.otrong.carcontrol.phone;

import android.appwidget.AppWidgetManager;

/**
 * Pure-Java policy rules decoupling vehicle control authorization and voice dispatch from wearable links.
 */
final class ControlPolicy {
    static final long SETUP_DISARM_GRACE_MS = 30_000L;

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
        return screenVisible || configuringWidget || wearServiceRunning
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
        return "关闭后将暂停" + safeBrand + "穿戴控车、米家语音直控与蓝牙钥匙自动解闭锁监测。后续可随时重新开启。";
    }

    static String formatDisarmEventDetail(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        return "车控、语音直控与蓝牙钥匙监测已暂停" + (trimmed.isEmpty() ? "" : " · " + trimmed);
    }
}
