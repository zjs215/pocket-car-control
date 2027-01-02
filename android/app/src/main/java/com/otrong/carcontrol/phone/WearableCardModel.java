package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.wear.WearDeviceClassifier;

/**
 * Pure-Java presentation rules and compact summaries for the streamlined Wearable home card
 * (header status, progressive-disclosure onboarding/alert CTAs, auto-detection transparency,
 * and 2x2 Bento settings grid).
 */
final class WearableCardModel {
    private static final String DIAL_BUTTON_PREFIX = "自定义穿戴表盘 · ";
    static final String FIRST_CONNECT_GUIDE_PATH = "穿戴设备 → 设备与连接";
    static final String DEVICE_AND_CONNECTION_BREADCRUMB = "操作路径：" + FIRST_CONNECT_GUIDE_PATH;

    record FirstConnectGuide(String title,
                             String[] steps,
                             String actionHint,
                             boolean highlightBlueOsBanner) {}
    static final String BLUEOS_INSTALL_GUIDE_MESSAGE =
            "车控安装助手暂不支持直接推送 vivo / iQOO 蓝河手表（.rpk），请按以下 3 步安装表端「腕上车控」：\n\n"
                    + "1. 下载安装包：\n"
                    + "   • 点击下方「前往官网下载」，选择蓝河手表完整版或 Lite 轻量流畅版（.rpk）；\n"
                    + "   • 若完整版滑动卡顿或表端存储紧张，推荐优先选择 Lite 轻量流畅版（同包名可直接覆盖切换）。\n\n"
                    + "2. 使用 OrbitV 推送安装：\n"
                    + "   • 先在手机系统设置中「强行停止」后台「vivo 运动健康」；\n"
                    + "   • 打开 OrbitV 连接手表并选择刚下载的 .rpk 完成安装；\n"
                    + "   • 安装完成后重新打开「vivo 运动健康」即可恢复日常连接。\n\n"
                    + "3. 绑定并启动通信：\n"
                    + "   • 先在手表打开「腕上车控」，再回到口袋车控「穿戴设备 → 设备与连接」绑定该手表并保持通信服务运行。";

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
        return shouldShowPrimaryStartCta(serviceRunning, false);
    }

    static boolean shouldShowPrimaryStartCta(boolean serviceRunning, boolean handshakeBannerVisible) {
        return !serviceRunning && handshakeBannerVisible;
    }

    static boolean shouldShowTopLevelInstallerCta(WearDeviceMode mode,
                                                  String installedWearVersion,
                                                  String latestWearVersion,
                                                  boolean hasConnectedDevice) {
        if (!WearInstallerLink.supportsInstallerHelper(mode)) return false;
        if (WearInstallerLink.hasWearUpdate(installedWearVersion, latestWearVersion)) return true;
        return !AppUpdater.isVersion(installedWearVersion) && !hasConnectedDevice;
    }

    static boolean shouldShowTopLevelInstallerCta(WearDeviceMode mode,
                                                  WearVersionTracker.Snapshot wearSnap,
                                                  String latestWearVersion,
                                                  boolean hasConnectedDevice) {
        String effective = wearSnap == null ? "" : wearSnap.effectiveVersion();
        return shouldShowTopLevelInstallerCta(mode, effective, latestWearVersion, hasConnectedDevice);
    }

    static boolean shouldShowTopLevelBlueOsCta(WearDeviceMode mode,
                                               boolean hasBlueOsTarget,
                                               boolean serviceRunning,
                                               boolean hasConnectedDevice) {
        return shouldShowTopLevelBlueOsCta(mode, hasBlueOsTarget, serviceRunning, hasConnectedDevice, "");
    }

    static boolean shouldShowTopLevelBlueOsCta(WearDeviceMode mode,
                                               boolean hasBlueOsTarget,
                                               boolean serviceRunning,
                                               boolean hasConnectedDevice,
                                               String detectedUnboundBlueOsSummary) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        if (effective == WearDeviceMode.AUTO) {
            return !hasBlueOsTarget
                    && !hasConnectedDevice
                    && detectedUnboundBlueOsSummary != null
                    && !detectedUnboundBlueOsSummary.trim().isEmpty();
        }
        if (!effective.showsBlueOsControls()) return false;
        if (!hasBlueOsTarget) return true;
        return serviceRunning && !hasConnectedDevice;
    }

    static String topLevelBlueOsButtonText(WearDeviceMode mode,
                                           boolean hasBlueOsTarget,
                                           String boundTargetSummary,
                                           String detectedUnboundBlueOsSummary) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        if (effective == WearDeviceMode.AUTO
                && !hasBlueOsTarget
                && detectedUnboundBlueOsSummary != null
                && !detectedUnboundBlueOsSummary.trim().isEmpty()) {
            return "检测到 " + detectedUnboundBlueOsSummary.trim() + " · 一键切换蓝河直连";
        }
        if (hasBlueOsTarget) {
            String summary = boundTargetSummary == null ? "" : boundTargetSummary.trim();
            return "蓝河手表 · " + (summary.isEmpty() ? "已绑定" : summary);
        }
        return "选择要连接的蓝河手表";
    }

    static boolean shouldShowTopLevelZeppCta(WearDeviceMode mode,
                                             boolean hasPendingPair,
                                             boolean quickPairArmed,
                                             boolean hasZeppTarget) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        if (!effective.showsZeppControls()) return false;
        return hasPendingPair || quickPairArmed || !hasZeppTarget;
    }

    static boolean shouldShowTopLevelHuaweiCta(WearDeviceMode mode,
                                               boolean healthInstalled,
                                               boolean watchCertConfigured,
                                               boolean serviceRunning,
                                               boolean hasConnectedDevice) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        if (!effective.showsHuaweiControls()) return false;
        if (!healthInstalled || !watchCertConfigured) return true;
        return serviceRunning && !hasConnectedDevice;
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
        return deviceTileSummary(
                mode,
                installedWearVersion,
                latestWearVersion,
                blueOsBound,
                blueOsSummary,
                zeppBound,
                zeppSummary,
                true,
                true,
                "");
    }

    static String deviceTileSummary(WearDeviceMode mode,
                                    String installedWearVersion,
                                    String latestWearVersion,
                                    boolean blueOsBound,
                                    String blueOsSummary,
                                    boolean zeppBound,
                                    String zeppSummary,
                                    boolean huaweiHealthInstalled,
                                    boolean huaweiWatchCertConfigured,
                                    String huaweiSummary) {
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
            case HUAWEI -> {
                if (!huaweiHealthInstalled) yield "华为手表 · 待装运动健康";
                if (!huaweiWatchCertConfigured) yield "华为手表 · 待填表端指纹";
                if (huaweiSummary != null && !huaweiSummary.isBlank()) {
                    yield "华为 · " + huaweiSummary.trim() + verSuffix;
                }
                yield verSuffix.isEmpty() ? "华为运动手表" : "华为手表" + verSuffix;
            }
            case ANDROID_WATCH -> verSuffix.isEmpty() ? "安卓手表 APK" : "安卓手表" + verSuffix;
            case XIAOMI_VELA -> verSuffix.isEmpty() ? "小米手环 / Vela" : "小米手环" + verSuffix;
            case AUTO -> verSuffix.isEmpty() ? "自动（手环 / 手表）" : "自动模式" + verSuffix;
        };
    }

    static String deviceTileSummary(WearDeviceMode mode,
                                    WearVersionTracker.Snapshot wearSnap,
                                    String latestWearVersion,
                                    boolean blueOsBound,
                                    String blueOsSummary,
                                    boolean zeppBound,
                                    String zeppSummary,
                                    boolean hasDetectedUnboundBlueOs) {
        return deviceTileSummary(
                mode,
                wearSnap,
                latestWearVersion,
                blueOsBound,
                blueOsSummary,
                zeppBound,
                zeppSummary,
                hasDetectedUnboundBlueOs,
                true,
                true,
                "");
    }

    static String deviceTileSummary(WearDeviceMode mode,
                                    WearVersionTracker.Snapshot wearSnap,
                                    String latestWearVersion,
                                    boolean blueOsBound,
                                    String blueOsSummary,
                                    boolean zeppBound,
                                    String zeppSummary,
                                    boolean hasDetectedUnboundBlueOs,
                                    boolean huaweiHealthInstalled,
                                    boolean huaweiWatchCertConfigured,
                                    String huaweiSummary) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        String effectiveVer = wearSnap == null ? "" : wearSnap.effectiveVersion();
        if (effective == WearDeviceMode.AUTO
                && !blueOsBound
                && hasDetectedUnboundBlueOs
                && !AppUpdater.isVersion(effectiveVer)) {
            return "检测到蓝河手表 · 待绑定";
        }
        return deviceTileSummary(
                effective,
                wearSnap,
                latestWearVersion,
                blueOsBound,
                blueOsSummary,
                zeppBound,
                zeppSummary,
                huaweiHealthInstalled,
                huaweiWatchCertConfigured,
                huaweiSummary);
    }

    static String deviceTileSummary(WearDeviceMode mode,
                                    WearVersionTracker.Snapshot wearSnap,
                                    String latestWearVersion,
                                    boolean blueOsBound,
                                    String blueOsSummary,
                                    boolean zeppBound,
                                    String zeppSummary) {
        return deviceTileSummary(
                mode,
                wearSnap,
                latestWearVersion,
                blueOsBound,
                blueOsSummary,
                zeppBound,
                zeppSummary,
                true,
                true,
                "");
    }

    static String deviceTileSummary(WearDeviceMode mode,
                                    WearVersionTracker.Snapshot wearSnap,
                                    String latestWearVersion,
                                    boolean blueOsBound,
                                    String blueOsSummary,
                                    boolean zeppBound,
                                    String zeppSummary,
                                    boolean huaweiHealthInstalled,
                                    boolean huaweiWatchCertConfigured,
                                    String huaweiSummary) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        String effectiveVer = wearSnap == null ? "" : wearSnap.effectiveVersion();
        if (WearInstallerLink.supportsInstallerHelper(effective)
                && wearSnap != null
                && wearSnap.hasPendingInstall()
                && effectiveVer.equals(wearSnap.pendingInstalledVersion())
                && !WearInstallerLink.hasWearUpdate(effectiveVer, latestWearVersion)) {
            return "已刷入 v" + effectiveVer + " · 待打开";
        }
        return deviceTileSummary(
                effective,
                effectiveVer,
                latestWearVersion,
                blueOsBound,
                blueOsSummary,
                zeppBound,
                zeppSummary,
                huaweiHealthInstalled,
                huaweiWatchCertConfigured,
                huaweiSummary);
    }

    static String autoAwareDeviceTileSummary(WearAutoModeResolver.Resolution resolution,
                                             WearDeviceMode mode,
                                             WearVersionTracker.Snapshot wearSnap,
                                             String latestWearVersion,
                                             boolean blueOsBound,
                                             String blueOsSummary,
                                             boolean zeppBound,
                                             String zeppSummary,
                                             boolean hasDetectedUnboundBlueOs) {
        return autoAwareDeviceTileSummary(resolution, mode, wearSnap, latestWearVersion,
                blueOsBound, blueOsSummary, zeppBound, zeppSummary, hasDetectedUnboundBlueOs,
                true, true, "");
    }

    static String autoAwareDeviceTileSummary(WearAutoModeResolver.Resolution resolution,
                                             WearDeviceMode mode,
                                             WearVersionTracker.Snapshot wearSnap,
                                             String latestWearVersion,
                                             boolean blueOsBound,
                                             String blueOsSummary,
                                             boolean zeppBound,
                                             String zeppSummary,
                                             boolean hasDetectedUnboundBlueOs,
                                             boolean huaweiHealthInstalled,
                                             boolean huaweiWatchCertConfigured,
                                             String huaweiSummary) {
        String base = deviceTileSummary(
                mode, wearSnap, latestWearVersion, blueOsBound, blueOsSummary,
                zeppBound, zeppSummary, hasDetectedUnboundBlueOs,
                huaweiHealthInstalled, huaweiWatchCertConfigured, huaweiSummary);
        if (resolution == null) return base;
        String effectiveVer = wearSnap == null ? "" : wearSnap.effectiveVersion();
        if (resolution.isAutoDetect()
                && resolution.unsupportedOnlyPeer() != null
                && !AppUpdater.isVersion(effectiveVer)) {
            return "暂不支持表端 · " + resolution.unsupportedOnlyPeer().displayName();
        }
        if (resolution.isAutoDetect()
                && mode != null
                && mode != WearDeviceMode.AUTO
                && !base.startsWith("可更新至")
                && !base.startsWith("已刷入")
                && !base.startsWith("自动")) {
            return "自动 · " + base;
        }
        return base;
    }

    static String modeCardSummary(WearAutoModeResolver.Resolution resolution, WearDeviceMode effectiveMode) {
        WearDeviceMode safeMode = effectiveMode == null ? WearDeviceMode.AUTO : effectiveMode;
        if (resolution == null || !resolution.isAutoDetect()) {
            return "手动锁定 · " + safeMode.choiceLabel;
        }
        if (resolution.unsupportedOnlyPeer() != null) {
            return "自动识别 · " + formatUnsupportedPeerNotice(resolution.unsupportedOnlyPeer());
        }
        if (safeMode == WearDeviceMode.AUTO) {
            return "自动识别已开启 · 将根据已连接 / 已配对的穿戴设备与运动健康环境自动匹配唯一通信通道";
        }
        String matched = resolution.matchedDeviceLabel();
        String head = matched.isEmpty()
                ? ("自动识别 · 已匹配「" + safeMode.shortLabel + "」")
                : ("自动识别 · 已匹配 " + matched + "（" + safeMode.shortLabel + "）");
        String reason = resolution.reasonSummary();
        return reason.isEmpty() ? head : (head + "\n" + reason);
    }

    static String modeButtonLabel(WearAutoModeResolver.Resolution resolution, WearDeviceMode effectiveMode) {
        WearDeviceMode safeMode = effectiveMode == null ? WearDeviceMode.AUTO : effectiveMode;
        if (resolution != null && resolution.isAutoDetect()) {
            if (safeMode == WearDeviceMode.AUTO) {
                return "穿戴设备类型 · 自动识别（待匹配）";
            }
            return "自动识别 · " + safeMode.shortLabel + "（点击可手动锁定）";
        }
        return "手动锁定 · 当前为「" + safeMode.shortLabel + "」（点击可恢复自动）";
    }

    static String formatUnsupportedPeerNotice(WearAutoModeResolver.Peer unsupportedPeer) {
        if (unsupportedPeer == null) return "";
        String name = unsupportedPeer.displayName().isEmpty() ? "当前蓝牙穿戴" : unsupportedPeer.displayName();
        WearDeviceClassifier.Ecosystem eco = unsupportedPeer.classification().ecosystem();
        if (eco == WearDeviceClassifier.Ecosystem.UNSUPPORTED_REDMI_WATCH_4) {
            return "检测到已配对 " + name + "：官方「小米运动健康」未向 Redmi Watch 4 开放第三方跨端通信节点，暂无法建立车控同步；你仍可直接在手机端独立使用原生座舱、控制中心磁贴、语音与无感钥匙。";
        }
        return "检测到已配对 " + name + "：该机型属于未开放第三方车控应用的轻智能系统，无需开启穿戴通信，你可直接在手机端独立使用原生座舱、控制中心磁贴、语音与无感钥匙。";
    }

    static String formatManualSwitchSuggestionText(WearAutoModeResolver.SwitchSuggestion suggestion) {
        if (suggestion == null) return "";
        return "检测到已连接「" + suggestion.peerName() + "」，但当前穿戴类型仍手动锁定为「"
                + suggestion.lockedMode().shortLabel + "」";
    }

    static boolean isDeviceTileHighlighted(WearDeviceMode mode,
                                           String installedWearVersion,
                                           String latestWearVersion,
                                           boolean blueOsBound,
                                           boolean zeppBound,
                                           boolean zeppPendingPair) {
        return isDeviceTileHighlighted(
                mode,
                installedWearVersion,
                latestWearVersion,
                blueOsBound,
                zeppBound,
                zeppPendingPair,
                true,
                true);
    }

    static boolean isDeviceTileHighlighted(WearDeviceMode mode,
                                           String installedWearVersion,
                                           String latestWearVersion,
                                           boolean blueOsBound,
                                           boolean zeppBound,
                                           boolean zeppPendingPair,
                                           boolean huaweiHealthInstalled,
                                           boolean huaweiWatchCertConfigured) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        if (WearInstallerLink.supportsInstallerHelper(effective)
                && WearInstallerLink.hasWearUpdate(installedWearVersion, latestWearVersion)) {
            return true;
        }
        if (effective == WearDeviceMode.BLUEOS && !blueOsBound) return true;
        if (effective == WearDeviceMode.ZEPP_OS && (!zeppBound || zeppPendingPair)) return true;
        if (effective == WearDeviceMode.HUAWEI && (!huaweiHealthInstalled || !huaweiWatchCertConfigured)) {
            return true;
        }
        return false;
    }

    static boolean isDeviceTileHighlighted(WearDeviceMode mode,
                                           WearVersionTracker.Snapshot wearSnap,
                                           String latestWearVersion,
                                           boolean blueOsBound,
                                           boolean zeppBound,
                                           boolean zeppPendingPair) {
        return isDeviceTileHighlighted(
                mode, wearSnap, latestWearVersion, blueOsBound, zeppBound, zeppPendingPair, false, true, true);
    }

    static boolean isDeviceTileHighlighted(WearDeviceMode mode,
                                           WearVersionTracker.Snapshot wearSnap,
                                           String latestWearVersion,
                                           boolean blueOsBound,
                                           boolean zeppBound,
                                           boolean zeppPendingPair,
                                           boolean hasDetectedUnboundBlueOs) {
        return isDeviceTileHighlighted(
                mode,
                wearSnap,
                latestWearVersion,
                blueOsBound,
                zeppBound,
                zeppPendingPair,
                hasDetectedUnboundBlueOs,
                true,
                true);
    }

    static boolean isDeviceTileHighlighted(WearDeviceMode mode,
                                           WearVersionTracker.Snapshot wearSnap,
                                           String latestWearVersion,
                                           boolean blueOsBound,
                                           boolean zeppBound,
                                           boolean zeppPendingPair,
                                           boolean hasDetectedUnboundBlueOs,
                                           boolean huaweiHealthInstalled,
                                           boolean huaweiWatchCertConfigured) {
        String effectiveVer = wearSnap == null ? "" : wearSnap.effectiveVersion();
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        if (effective == WearDeviceMode.AUTO
                && !blueOsBound
                && hasDetectedUnboundBlueOs
                && !AppUpdater.isVersion(effectiveVer)) {
            return true;
        }
        return isDeviceTileHighlighted(
                mode,
                effectiveVer,
                latestWearVersion,
                blueOsBound,
                zeppBound,
                zeppPendingPair,
                huaweiHealthInstalled,
                huaweiWatchCertConfigured);
    }

    static String blueOsChannelDescription(boolean bound, String targetSummary, String status) {
        if (bound) {
            String summary = targetSummary == null ? "" : targetSummary.trim();
            String statusLine = status == null ? "" : status.trim();
            return "已绑定：" + (summary.isEmpty() ? "蓝河手表" : summary)
                    + (statusLine.isEmpty() ? "" : "\n" + statusLine)
                    + "\n如手表尚未出现「腕上车控」，请在下方查看安装说明并用 OrbitV 推送标准版或 Lite 版 RPK";
        }
        return "请先在系统蓝牙或 vivo 运动健康配对手表，再用 OrbitV 安装蓝河版 RPK（标准版 / Lite），最后点击下方绑定";
    }

    static FirstConnectGuide resolveFirstConnectGuide(WearDeviceMode mode,
                                                     boolean hasConnectedDevice,
                                                     boolean handshakeBannerVisible,
                                                     String installedWearVersion,
                                                     boolean hasBlueOsTarget,
                                                     boolean hasZeppTarget,
                                                     String detectedUnboundBlueOsSummary) {
        if (hasConnectedDevice || handshakeBannerVisible) return null;
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        String detectedBlueOs = detectedUnboundBlueOsSummary == null
                ? "" : detectedUnboundBlueOsSummary.trim();
        boolean hasWearVersion = AppUpdater.isVersion(installedWearVersion);

        if (effective == WearDeviceMode.AUTO && !hasBlueOsTarget && !detectedBlueOs.isEmpty()) {
            return new FirstConnectGuide(
                    "首次连接指引 · " + FIRST_CONNECT_GUIDE_PATH,
                    new String[]{
                            "1. 已在系统蓝牙检测到已配对的 " + detectedBlueOs,
                            "2. 点下方「一键切换蓝河直连」，或进入「" + FIRST_CONNECT_GUIDE_PATH + "」选择类型",
                            "3. 在手表打开「腕上车控」，返回即可自动握手连接"
                    },
                    "点此打开「设备与连接」",
                    true);
        }
        if (effective == WearDeviceMode.BLUEOS) {
            if (hasBlueOsTarget) return null;
            return new FirstConnectGuide(
                    "首次连接指引 · " + FIRST_CONNECT_GUIDE_PATH,
                    new String[]{
                            "1. 确认手表已在「vivo 运动健康」或系统蓝牙完成配对",
                            "2. 点下方「选择要连接的蓝河手表」绑定（未装表端可查看 OrbitV 安装说明）",
                            "3. 在手表打开「腕上车控」保持亮屏即可自动连接"
                    },
                    "点此打开「设备与连接」",
                    false);
        }
        if (effective == WearDeviceMode.ZEPP_OS) {
            if (hasZeppTarget) return null;
            return new FirstConnectGuide(
                    "首次连接指引 · " + FIRST_CONNECT_GUIDE_PATH,
                    new String[]{
                            "1. 在手表安装「口袋车控」并保持手机端 Zepp App 运行",
                            "2. 点下方「配对华米手表」开启 90 秒免确认配对",
                            "3. 抬腕打开手表「口袋车控」即可自动绑定"
                    },
                    "点此打开「设备与连接」",
                    false);
        }
        if (hasWearVersion) return null;
        if (effective == WearDeviceMode.XIAOMI_VELA || effective == WearDeviceMode.ANDROID_WATCH) {
            return new FirstConnectGuide(
                    "首次连接指引 · " + FIRST_CONNECT_GUIDE_PATH,
                    new String[]{
                            "1. 点下方「打开安装助手」为手表 / 手环刷入表端「腕上车控」",
                            "2. 保持设备与手机正常连接（小米设备需在小米运动健康内授权）",
                            "3. 在手表 / 手环打开「腕上车控」即可自动握手同步"
                    },
                    "点此打开「设备与连接」",
                    false);
        }
        return new FirstConnectGuide(
                "首次连接指引 · " + FIRST_CONNECT_GUIDE_PATH,
                new String[]{
                        "1. 点下方「设备与连接」卡片，选择手表 / 手环类型",
                        "2. 按页面提示安装表端「腕上车控」或完成配对授权",
                        "3. 保持「启用穿戴通信」开启，在手表打开「腕上车控」"
                },
                "点此打开「设备与连接」",
                false);
    }

    static String blueOsPrimaryButtonLabel(boolean bound) {
        return bound ? "管理蓝河手表（重连 / 安装说明 / 解绑）" : "选择要连接的蓝河手表 / 安装说明";
    }
}
