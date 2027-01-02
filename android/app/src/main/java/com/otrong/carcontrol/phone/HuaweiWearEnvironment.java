package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;

import java.util.function.Consumer;

/**
 * Four-point environment readiness inspector and jump helper for Huawei Wear Engine on both
 * third-party Android ROMs (Xiaomi HyperOS, ColorOS, OriginOS, MagicOS) and Huawei HarmonyOS 2–4,
 * covering both Lite Wearable (WATCH GT 3–7 / FIT 2–4 / Ultimate) and HarmonyOS NEXT Stage
 * smartwatches (WATCH 5 / 6+ / Ultimate 2).
 */
final class HuaweiWearEnvironment {

    record Snapshot(
            boolean healthInstalled,
            String healthVersion,
            boolean healthBatteryRestricted,
            boolean hmsCoreInstalled,
            String hmsCoreVersion,
            boolean huaweiRom,
            VendorKeepAlive.RomFamily romFamily,
            boolean watchCertConfigured,
            String watchCertShort) {

        boolean hasBlockingDependencyMissing() {
            return !healthInstalled || (!huaweiRom && !hmsCoreInstalled);
        }

        String summaryLine() {
            StringBuilder sb = new StringBuilder(96);
            sb.append("运动健康=").append(healthInstalled
                    ? ("v" + (healthVersion.isEmpty() ? "?" : healthVersion)
                    + (healthBatteryRestricted ? "(省电受限)" : "(正常)"))
                    : "未安装");
            sb.append(" | HMS Core=").append(hmsCoreInstalled
                    ? ("v" + (hmsCoreVersion.isEmpty() ? "?" : hmsCoreVersion))
                    : (huaweiRom ? "系统内置" : "未安装"));
            sb.append(" | 表端指纹=").append(watchCertConfigured ? watchCertShort : "待填");
            return sb.toString();
        }

        String checklistReport(boolean deviceManagerAuthorized, String liveLinkStatus) {
            StringBuilder out = new StringBuilder(380);
            out.append("1. 华为运动健康：")
                    .append(healthInstalled
                            ? ("✓ 已安装（v" + (healthVersion.isEmpty() ? "未知" : healthVersion) + "）"
                            + (healthBatteryRestricted ? " · 建议将省电设为「无限制」" : ""))
                            : "✗ 未安装（请先从官方应用市场安装最新版华为运动健康并配对手表）")
                    .append('\n');
            out.append("2. HMS Core 服务：")
                    .append(hmsCoreInstalled
                            ? ("✓ 已安装（v" + (hmsCoreVersion.isEmpty() ? "未知" : hmsCoreVersion) + "）")
                            : (huaweiRom
                            ? "✓ 华为系统内置"
                            : "✗ 未安装（非华为手机需安装 HMS Core 并登录与手表一致的华为账号）"))
                    .append('\n');
            if (romFamily == VendorKeepAlive.RomFamily.XIAOMI_HYPEROS) {
                out.append("3. 澎湃跨进程权限：请为「华为运动健康」开启「后台弹出界面 + 自启动 + 省电无限制」，否则授权弹窗会被系统静默拦截\n");
            } else if (!huaweiRom) {
                out.append("3. 跨进程保活权限：请为「华为运动健康」开启「自启动 + 关联启动 + 后台悬浮窗/弹窗」，防止锁屏断连\n");
            } else {
                out.append("3. 系统协同保活：请在手机管家为「口袋车控」开启手动启动管理（自启动 + 关联启动 + 后台活动）\n");
            }
            out.append("4. Wear Engine 授权与对端凭据：")
                    .append(deviceManagerAuthorized ? "✓ 已授权设备通信" : "待点击授权设备通信")
                    .append(" · 表端凭据 ")
                    .append(watchCertConfigured ? ("✓ " + watchCertShort) : "待配置（填入 WATCH 5 appIdentifier/.p7b 或 GT/FIT .cer/SHA-256）");
            if (liveLinkStatus != null && !liveLinkStatus.isBlank()) {
                out.append("\n\n当前链路状态：").append(liveLinkStatus.trim());
            }
            return out.toString();
        }
    }

    static final String HUAWEI_WATCH_INSTALL_GUIDE =
            "适用机型：\n"
                    + "• 纯血鸿蒙 Stage 智能表：华为 WATCH 5 / 6+、WATCH Ultimate 2（HarmonyOS 5.1+ Stage .hap）；\n"
                    + "• 轻鸿蒙运动表：华为 WATCH GT 3 / 4 / 5 / 6 / 7 / Pro、WATCH FIT 2 / 3 / 4、WATCH Ultimate（Lite .hap）。\n"
                    + "（注：华为 WATCH 3 / 4 数字系列标准模式请切换至「安卓手表 APK」模式，用安装助手无线直装，无需 UDID。）\n\n"
                    + "1. 手机端环境准备（非华为安卓手机必看）：\n"
                    + "   • 安装官方最新版「华为运动健康」与「HMS Core」，登录华为账号并保持手表蓝牙已连接；\n"
                    + "   • 在手机系统权限中为「华为运动健康」开启「后台弹出界面 + 自启动 + 省电无限制」（否则运动健康授权框无法弹出）。\n\n"
                    + "2. 安装手表端「腕上车控」（.hap）：\n"
                    + "   • WATCH 5 / Ultimate 2（Stage .hap）：在手表开启无线调试后电脑执行 hdc install 刷入已签名的 Stage .hap（若为个人调试签名，请在手机「配置表端对端凭据」粘贴 .p7b 或 bm dump 输出的 appIdentifier 数字串）；上架华为应用市场后可直接在手表应用市场安装；\n"
                    + "   • WATCH GT 3–7 / FIT 2–4（轻鸿蒙 .hap）：内测期将包含手表 UDID 授权的分组 .hap 放入手机 /sdcard/haps/，通过运动健康「应用调测助手」安装；上架后在「运动健康 → 设备 → 应用市场」一键安装。\n\n"
                    + "3. 授权并连接：\n"
                    + "   • 在口袋车控点击「授权华为穿戴通信」勾选设备基础信息权限，抬腕打开手表「腕上车控」即可秒连同步车况与车图。";

    private HuaweiWearEnvironment() {}

    static Snapshot inspect(Context context, SharedPreferences prefs) {
        VendorKeepAlive.RomFamily rom = VendorKeepAlive.currentRomFamily();
        boolean huaweiRom = rom == VendorKeepAlive.RomFamily.HUAWEI_EMUI;
        String lastName = prefs == null ? "" : prefs.getString(HuaweiWearConfig.PREF_LAST_DEVICE_NAME, "");
        String lastModel = prefs == null ? "" : prefs.getString(HuaweiWearConfig.PREF_LAST_DEVICE_MODEL, "");
        String peerId = HuaweiWearConfig.peerIdentityForDevice(prefs, lastName, lastModel);
        boolean watchCertConfigured = !peerId.isEmpty();
        String watchCertShort = HuaweiWearConfig.describeConfiguredWatchIdentity(prefs, lastName, lastModel);
        if (context == null) {
            return new Snapshot(false, "", false, false, "", huaweiRom, rom, watchCertConfigured, watchCertShort);
        }
        PackageManager pm = context.getPackageManager();
        String healthVer = queryInstalledVersion(pm, HuaweiWearConfig.HUAWEI_HEALTH_PACKAGE);
        boolean healthInstalled = healthVer != null;
        boolean healthRestricted = healthInstalled
                && VendorKeepAlive.isInstalledPackageBatteryRestricted(context, HuaweiWearConfig.HUAWEI_HEALTH_PACKAGE);
        String hmsVer = queryInstalledVersion(pm, HuaweiWearConfig.HMS_CORE_PACKAGE);
        boolean hmsInstalled = hmsVer != null;
        return new Snapshot(
                healthInstalled,
                healthInstalled ? healthVer : "",
                healthRestricted,
                hmsInstalled,
                hmsInstalled ? hmsVer : "",
                huaweiRom,
                rom,
                watchCertConfigured,
                watchCertShort);
    }

    static boolean isHealthInstalled(Context context) {
        if (context == null) return false;
        return queryInstalledVersion(context.getPackageManager(), HuaweiWearConfig.HUAWEI_HEALTH_PACKAGE) != null;
    }

    private static String queryInstalledVersion(PackageManager pm, String packageName) {
        if (pm == null || packageName == null || packageName.isEmpty()) return null;
        try {
            PackageInfo info = pm.getPackageInfo(packageName, 0);
            if (info == null || (info.applicationInfo != null && !info.applicationInfo.enabled)) {
                return null;
            }
            return info.versionName == null ? "" : info.versionName.trim();
        } catch (PackageManager.NameNotFoundException | RuntimeException missing) {
            return null;
        }
    }

    static void openHuaweiHealthAppOrMarket(Activity activity, Consumer<String> toast) {
        if (activity == null) return;
        PackageManager pm = activity.getPackageManager();
        Intent launch = pm == null ? null : pm.getLaunchIntentForPackage(HuaweiWearConfig.HUAWEI_HEALTH_PACKAGE);
        if (launch != null) {
            try {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(launch);
                return;
            } catch (RuntimeException ignored) {
            }
        }
        openMarketForPackage(activity, HuaweiWearConfig.HUAWEI_HEALTH_PACKAGE, "华为运动健康", toast);
    }

    static void openHuaweiHealthPermissionsSettings(Activity activity, Consumer<String> toast) {
        if (activity == null) return;
        if (VendorKeepAlive.currentRomFamily() == VendorKeepAlive.RomFamily.XIAOMI_HYPEROS) {
            VendorKeepAlive.openXiaomiPermissionsEditorForPackage(
                    activity, HuaweiWearConfig.HUAWEI_HEALTH_PACKAGE, "华为运动健康", toast);
            return;
        }
        VendorKeepAlive.openPackageApplicationDetails(
                activity, HuaweiWearConfig.HUAWEI_HEALTH_PACKAGE, "华为运动健康", toast);
    }

    static void openMarketForPackage(Activity activity, String packageName, String appLabel, Consumer<String> toast) {
        if (activity == null) return;
        try {
            Intent market = new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(market);
        } catch (RuntimeException noMarket) {
            if (toast != null) {
                toast.accept("请在应用商店搜索安装「" + appLabel + "」");
            }
        }
    }
}
