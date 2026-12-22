package com.otrong.carcontrol.phone;

import android.appwidget.AppWidgetManager;

/**
 * Pure-Java policy rules decoupling vehicle control authorization and voice dispatch from wearable links.
 */
final class ControlPolicy {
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
}
