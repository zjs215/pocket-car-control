package com.otrong.carcontrol.phone;

/**
 * Pure-Java presentation rules and compact summaries for the streamlined Wearable home card
 * (header status, progressive-disclosure onboarding/alert CTAs, and 2x2 Bento settings grid).
 */
final class WearableCardModel {
    private static final String DIAL_BUTTON_PREFIX = "自定义穿戴表盘 · ";

    private WearableCardModel() {}

    static String headerStatusText(String rawLinkStatus, boolean serviceRunning, String installedWearVersion) {
        String compact = WearDiagnostics.compactLinkStatus(rawLinkStatus, serviceRunning);
        if (serviceRunning
                && ("应用已连接".equals(compact) || "手表已连接".equals(compact))
                && AppUpdater.isVersion(installedWearVersion)) {
            return compact + " · 表端 v" + installedWearVersion.trim();
        }
        return compact;
    }

    static boolean isConnectedLinkStatus(String rawLinkStatus, boolean serviceRunning) {
        if (!serviceRunning) return false;
        String compact = WearDiagnostics.compactLinkStatus(rawLinkStatus, true);
        return "应用已连接".equals(compact) || "手表已连接".equals(compact);
    }

    static boolean shouldShowPrimaryStartCta(boolean serviceRunning) {
        return !serviceRunning;
    }

    static boolean shouldShowTopLevelInstallerCta(WearDeviceMode mode,
                                                  String installedWearVersion,
                                                  String latestWearVersion,
                                                  boolean hasConnectedDevice) {
        if (!WearInstallerLink.supportsInstallerHelper(mode)) return false;
        if (WearInstallerLink.hasWearUpdate(installedWearVersion, latestWearVersion)) return true;
        return !AppUpdater.isVersion(installedWearVersion) && !hasConnectedDevice;
    }

    static boolean shouldShowTopLevelBlueOsCta(WearDeviceMode mode,
                                               boolean hasBlueOsTarget,
                                               boolean serviceRunning,
                                               boolean hasConnectedDevice) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        if (!effective.showsBlueOsControls()) return false;
        if (!hasBlueOsTarget) return true;
        return serviceRunning && !hasConnectedDevice;
    }

    static boolean shouldShowTopLevelZeppCta(WearDeviceMode mode,
                                             boolean hasPendingPair,
                                             boolean quickPairArmed,
                                             boolean hasZeppTarget) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        if (!effective.showsZeppControls()) return false;
        return hasPendingPair || quickPairArmed || !hasZeppTarget;
    }

    static String dialTileSummary(WearDialConfig.Snapshot snapshot) {
        if (snapshot == null || snapshot.isDefault()) {
            return "默认车图与按键";
        }
        String raw = snapshot.buttonSummaryLabel();
        if (raw == null || raw.isBlank()) {
            return "已自定义";
        }
        String trimmed = raw.startsWith(DIAL_BUTTON_PREFIX)
                ? raw.substring(DIAL_BUTTON_PREFIX.length()).trim()
                : raw.trim();
        return trimmed.isEmpty() || "默认".equals(trimmed) ? "默认车图与按键" : trimmed;
    }

    static boolean hasExtendedInteractionControls(WearDeviceMode mode) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        return effective.showsVelaBandControls() || effective.showsAutoExitControl();
    }

    static String interactionTileTitle(WearDeviceMode mode) {
        return hasExtendedInteractionControls(mode) ? "操控与显示" : "车控触发";
    }

    static String interactionTileSummary(WearDeviceMode mode,
                                         boolean longPress,
                                         boolean twoPage,
                                         int autoExitSeconds,
                                         boolean haptics) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        if (!hasExtendedInteractionControls(effective)) {
            return longPress ? "长按触发" : "弹框确认";
        }
        StringBuilder out = new StringBuilder(32);
        if (effective.showsAutoExitControl()) {
            out.append(longPress ? "长按" : "弹框");
        } else {
            out.append(longPress ? "长按触发" : "弹框确认");
        }
        if (effective.showsVelaBandControls()) {
            out.append(" · ").append(twoPage ? "双屏" : "单屏");
        }
        if (effective.showsAutoExitControl()) {
            out.append(" · ").append(autoExitSeconds <= 0 ? "常驻" : autoExitSeconds + "秒退");
        }
        if (effective.showsVelaBandControls()) {
            out.append(" · ").append(haptics ? "震动" : "免震");
        }
        return out.toString();
    }

    static String deviceTileSummary(WearDeviceMode mode,
                                    String installedWearVersion,
                                    String latestWearVersion,
                                    boolean blueOsBound,
                                    String blueOsSummary,
                                    boolean zeppBound,
                                    String zeppSummary) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        if (WearInstallerLink.supportsInstallerHelper(effective)
                && WearInstallerLink.hasWearUpdate(installedWearVersion, latestWearVersion)) {
            return "可更新至 v" + latestWearVersion.trim();
        }
        String verSuffix = AppUpdater.isVersion(installedWearVersion)
                ? " · v" + installedWearVersion.trim()
                : "";
        return switch (effective) {
            case BLUEOS -> blueOsBound && blueOsSummary != null && !blueOsSummary.isBlank()
                    ? "蓝河 · " + blueOsSummary.trim()
                    : "蓝河手表 · 待绑定";
            case ZEPP_OS -> zeppBound && zeppSummary != null && !zeppSummary.isBlank()
                    ? "华米 · " + zeppSummary.trim()
                    : "华米手表 · 待配对";
            case ANDROID_WATCH -> verSuffix.isEmpty() ? "安卓手表 APK" : "安卓手表" + verSuffix;
            case XIAOMI_VELA -> verSuffix.isEmpty() ? "小米手环 / Vela" : "小米手环" + verSuffix;
            case AUTO -> verSuffix.isEmpty() ? "自动（手环 / 手表）" : "自动模式" + verSuffix;
        };
    }

    static boolean isDeviceTileHighlighted(WearDeviceMode mode,
                                           String installedWearVersion,
                                           String latestWearVersion,
                                           boolean blueOsBound,
                                           boolean zeppBound,
                                           boolean zeppPendingPair) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        if (WearInstallerLink.supportsInstallerHelper(effective)
                && WearInstallerLink.hasWearUpdate(installedWearVersion, latestWearVersion)) {
            return true;
        }
        if (effective == WearDeviceMode.BLUEOS && !blueOsBound) return true;
        if (effective == WearDeviceMode.ZEPP_OS && (!zeppBound || zeppPendingPair)) return true;
        return false;
    }
}
