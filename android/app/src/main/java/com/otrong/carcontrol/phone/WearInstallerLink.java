package com.otrong.carcontrol.phone;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.util.List;

/**
 * Bidirectional deep-link contract, button label policy, and post-install handshake verification
 * state machine connecting the phone companion app ({@code 口袋车控}) with {@code 车控安装助手}.
 */
final class WearInstallerLink {
    static final String EXTRA_TARGET_TAB = "com.otrong.carcontrol.installer.EXTRA_TARGET_TAB";
    static final String TAB_WEARABLE = "wearable";
    static final String EXTRA_WEAR_MODE_HINT = "com.otrong.carcontrol.installer.EXTRA_WEAR_MODE_HINT";
    static final String HINT_VELA = "vela";
    static final String HINT_ANDROID_WATCH = "android_watch";
    static final String HINT_AUTO = "auto";
    static final String EXTRA_FROM_COMPANION = "com.otrong.carcontrol.installer.EXTRA_FROM_COMPANION";
    static final String EXTRA_COMPANION_READY = "com.otrong.carcontrol.installer.EXTRA_COMPANION_READY";
    static final String EXTRA_COMPANION_BRAND = "com.otrong.carcontrol.installer.EXTRA_COMPANION_BRAND";

    static final String EXTRA_VERIFY_WEARABLE = "com.otrong.carcontrol.phone.EXTRA_VERIFY_WEARABLE";
    static final String EXTRA_INSTALLED_WEAR_TARGET = "com.otrong.carcontrol.phone.EXTRA_INSTALLED_WEAR_TARGET";
    static final String EXTRA_INSTALLED_WEAR_VERSION = "com.otrong.carcontrol.phone.EXTRA_INSTALLED_WEAR_VERSION";
    static final String EXTRA_INSTALLED_WEAR_DEVICE = "com.otrong.carcontrol.phone.EXTRA_INSTALLED_WEAR_DEVICE";

    record HandshakeSession(String targetHint, String expectedVersion, String deviceLabel) {}

    record HandshakeBanner(boolean confirmed, String message) {}

    private WearInstallerLink() {}

    static boolean supportsInstallerHelper(WearDeviceMode mode) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        return !effective.runsBlueOs() && !effective.runsZepp();
    }

    static String wearModeHint(WearDeviceMode mode) {
        if (mode == WearDeviceMode.ANDROID_WATCH) return HINT_ANDROID_WATCH;
        if (mode == WearDeviceMode.XIAOMI_VELA) return HINT_VELA;
        return HINT_AUTO;
    }

    static boolean hasWearUpdate(String installedWearVersion, String latestWearVersion) {
        return AppUpdater.isNewerVersion(installedWearVersion, latestWearVersion);
    }

    static String buttonLabel(boolean installerInstalled,
                              String installedWearVersion,
                              String latestWearVersion) {
        if (hasWearUpdate(installedWearVersion, latestWearVersion)) {
            return "更新腕上车控至 v" + latestWearVersion.trim()
                    + (installerInstalled ? " · 打开安装助手" : " · 一键下载助手");
        }
        if (AppUpdater.isVersion(installedWearVersion)) {
            return "安装或重装腕上车控 · 表端 v" + installedWearVersion.trim();
        }
        return installerInstalled
                ? "打开安装助手 · 安装手表 / 手环端"
                : "安装手表 / 手环端 · 一键下载安装助手";
    }

    static WearDeviceMode reconcileModeAfterInstall(WearDeviceMode currentMode, String installedTargetHint) {
        WearDeviceMode effective = currentMode == null ? WearDeviceMode.AUTO : currentMode;
        if (HINT_ANDROID_WATCH.equals(installedTargetHint)) {
            if (effective == WearDeviceMode.XIAOMI_VELA) return WearDeviceMode.AUTO;
            if (effective == WearDeviceMode.BLUEOS || effective == WearDeviceMode.ZEPP_OS) {
                return WearDeviceMode.ANDROID_WATCH;
            }
        } else if (HINT_VELA.equals(installedTargetHint)) {
            if (effective == WearDeviceMode.ANDROID_WATCH) return WearDeviceMode.AUTO;
            if (effective == WearDeviceMode.BLUEOS || effective == WearDeviceMode.ZEPP_OS) {
                return WearDeviceMode.XIAOMI_VELA;
            }
        }
        return effective;
    }

    static HandshakeBanner evaluateHandshakeBanner(HandshakeSession session,
                                                   boolean serviceRunning,
                                                   List<String> connectedDevices,
                                                   String reportedWearVersion) {
        if (session == null) return null;
        boolean hasLiveDevice = connectedDevices != null && !connectedDevices.isEmpty();
        boolean expectedMatched = AppUpdater.isVersion(session.expectedVersion())
                && session.expectedVersion().trim().equals(reportedWearVersion == null ? "" : reportedWearVersion.trim());
        if (hasLiveDevice || (serviceRunning && expectedMatched)) {
            String ver = AppUpdater.isVersion(reportedWearVersion)
                    ? " v" + reportedWearVersion.trim()
                    : (AppUpdater.isVersion(session.expectedVersion()) ? " v" + session.expectedVersion().trim() : "");
            return new HandshakeBanner(true, "✓ 穿戴通信握手成功！已连接腕上车控" + ver + "，现在抬腕打开即可同步车况与控车。");
        }
        String device = (session.deviceLabel() == null || session.deviceLabel().isBlank())
                ? "穿戴设备" : session.deviceLabel().trim();
        String verNote = AppUpdater.isVersion(session.expectedVersion())
                ? "（刚刷入 v" + session.expectedVersion().trim() + "）" : "";
        if (!serviceRunning) {
            return new HandshakeBanner(false,
                    "已从安装助手返回" + verNote + "：请点击下方「启动通信」，再在" + device + "上打开「腕上车控」核对首次握手。");
        }
        if (HINT_ANDROID_WATCH.equals(session.targetHint())) {
            return new HandshakeBanner(false,
                    "穿戴通信已就绪" + verNote + "：请确认" + device + "已与手机保持蓝牙配对，并在手表上打开「腕上车控」，此处将自动确认握手…");
        }
        return new HandshakeBanner(false,
                "穿戴通信已就绪" + verNote + "：请先打开小米运动健康确认设备回连，再在" + device + "上打开「腕上车控」（如弹出权限提示请点允许）…");
    }

    static boolean isInstallerInstalled(PackageManager pm) {
        if (pm == null) return false;
        try {
            PackageInfo info = pm.getPackageInfo(AppUpdater.INSTALLER_PACKAGE, 0);
            return info != null;
        } catch (PackageManager.NameNotFoundException missing) {
            return false;
        }
    }

    static Intent buildInstallerLaunchIntent(PackageManager pm,
                                             WearDeviceMode mode,
                                             boolean companionReady,
                                             String brandName) {
        if (pm == null) return null;
        Intent launch = pm.getLaunchIntentForPackage(AppUpdater.INSTALLER_PACKAGE);
        if (launch == null) return null;
        launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        launch.putExtra(EXTRA_TARGET_TAB, TAB_WEARABLE);
        launch.putExtra(EXTRA_WEAR_MODE_HINT, wearModeHint(mode));
        launch.putExtra(EXTRA_FROM_COMPANION, true);
        launch.putExtra(EXTRA_COMPANION_READY, companionReady);
        launch.putExtra(EXTRA_COMPANION_BRAND, brandName == null ? "" : brandName.trim());
        return launch;
    }
}
