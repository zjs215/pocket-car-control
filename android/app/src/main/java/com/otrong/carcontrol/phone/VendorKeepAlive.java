package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Pure vendor detection across domestic Android ROM families (Xiaomi HyperOS/MIUI, ColorOS,
 * vivo OriginOS, Honor MagicOS, Huawei HarmonyOS/EMUI), background auto-start jump helpers with
 * graceful App Info fallbacks, one-tap battery optimization exemption requests, and foreground
 * service notification checks.
 */
final class VendorKeepAlive {
    enum RomFamily {
        GENERIC,
        XIAOMI_HYPEROS,
        COLOROS,
        VIVO_ORIGINOS,
        HONOR_MAGICOS,
        HUAWEI_EMUI;

        boolean requiresVendorChecklist() {
            return this != GENERIC;
        }
    }

    record ComponentTarget(String packageName, String className) {}

    static final String BATTERY_RESTRICTED_HINT_LABEL = "省电策略受限（锁屏易冻结蓝牙）· 设为无限制";
    static final String COLOROS_KEEPALIVE_HINT_LABEL = "ColorOS 后台保活待核对（防锁屏断连）· 点击设置";
    static final String XIAOMI_KEEPALIVE_HINT_LABEL = "澎湃/MIUI 后台保活待核对（防锁屏断连）· 点击设置";
    static final String VIVO_KEEPALIVE_HINT_LABEL = "OriginOS 后台保活待核对（防锁屏断连）· 点击设置";
    static final String HONOR_KEEPALIVE_HINT_LABEL = "荣耀应用启动管理待核对（防锁屏断连）· 点击设置";
    static final String HUAWEI_KEEPALIVE_HINT_LABEL = "华为应用启动管理待核对（防锁屏断连）· 点击设置";
    static final String FOREGROUND_NOTIFICATION_HINT_LABEL = "常驻通知未开启 · 点击开启防后台断连";

    static final String COLOROS_AUTO_START_FALLBACK_TOAST =
            "未直接打开自启动页，请在「手机管家 → 权限隐私 → 自启动」中开启口袋车控";
    static final String XIAOMI_AUTO_START_FALLBACK_TOAST =
            "未直接打开自启动页，请在「手机管家 → 应用管理 → 权限 → 自启动」及应用信息「后台自启动」中开启口袋车控";
    static final String XIAOMI_PERMISSIONS_FALLBACK_TOAST =
            "请在当前应用信息页打开「权限管理」，开启后台自启动、锁屏显示与后台弹出界面";
    static final String VIVO_AUTO_START_FALLBACK_TOAST =
            "未直接打开自启动页，请在「i管家 → 应用管理 → 权限管理 → 自启动」及应用信息「允许后台高耗电」中开启";
    static final String HONOR_AUTO_START_FALLBACK_TOAST =
            "未直接打开应用启动管理，请在「系统管家 → 应用启动管理」关闭口袋车控自动管理并手动开启三项开关";
    static final String HUAWEI_AUTO_START_FALLBACK_TOAST =
            "未直接打开应用启动管理：HarmonyOS 4.x 请在「手机管家 → 应用启动管理」手动开启三项；纯血鸿蒙卓易通/出境易请在容器「我的 → 应用管理」开启权限与通知";

    static final String COLOROS_RECENTS_HIDE_WARNING_TOAST =
            "ColorOS 开启隐藏后无法在多任务锁定卡片，更容易被后台冻结清理";

    static final List<ComponentTarget> COLOROS_AUTO_START_TARGETS = List.of(
            new ComponentTarget("com.oplus.safecenter",
                    "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
            new ComponentTarget("com.coloros.safecenter",
                    "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            new ComponentTarget("com.coloros.safecenter",
                    "com.coloros.safecenter.startupapp.StartupAppListActivity")
    );

    static final List<ComponentTarget> XIAOMI_AUTO_START_TARGETS = List.of(
            new ComponentTarget("com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity")
    );

    static final List<ComponentTarget> XIAOMI_PERMISSIONS_TARGETS = List.of(
            new ComponentTarget("com.miui.securitycenter",
                    "com.miui.permcenter.permissions.PermissionsEditorActivity"),
            new ComponentTarget("com.miui.securitycenter",
                    "com.miui.permcenter.permissions.AppPermissionsEditorActivity")
    );

    static final List<ComponentTarget> VIVO_AUTO_START_TARGETS = List.of(
            new ComponentTarget("com.vivo.permissionmanager",
                    "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            new ComponentTarget("com.iqoo.secure",
                    "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
            new ComponentTarget("com.vivo.permissionmanager",
                    "com.vivo.permissionmanager.activity.PurviewTabActivity"),
            new ComponentTarget("com.iqoo.secure",
                    "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")
    );

    static final List<ComponentTarget> HONOR_AUTO_START_TARGETS = List.of(
            new ComponentTarget("com.hihonor.systemmanager",
                    "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            new ComponentTarget("com.hihonor.systemmanager",
                    "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity")
    );

    static final List<ComponentTarget> HUAWEI_AUTO_START_TARGETS = List.of(
            new ComponentTarget("com.huawei.systemmanager",
                    "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            new ComponentTarget("com.huawei.systemmanager",
                    "com.huawei.systemmanager.optimize.process.ProtectActivity"),
            new ComponentTarget("com.huawei.systemmanager",
                    "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity")
    );

    private VendorKeepAlive() {}

    static RomFamily currentRomFamily() {
        return detectRomFamily(Build.MANUFACTURER, Build.BRAND, Build.DISPLAY);
    }

    static RomFamily detectRomFamily(String manufacturer, String brand) {
        return detectRomFamily(manufacturer, brand, null);
    }

    static RomFamily detectRomFamily(String manufacturer, String brand, String display) {
        if (isColorOsFamily(manufacturer, brand)) return RomFamily.COLOROS;
        if (matchesAny(manufacturer, brand, "xiaomi", "redmi", "poco", "blackshark")) {
            return RomFamily.XIAOMI_HYPEROS;
        }
        if (matchesAny(manufacturer, brand, "vivo", "iqoo")) {
            return RomFamily.VIVO_ORIGINOS;
        }
        if (matchesAny(manufacturer, brand, "honor")) {
            return RomFamily.HONOR_MAGICOS;
        }
        if (matchesAny(manufacturer, brand, "huawei", "harmony", "harmonyos", "droitong", "zhuoyitong")
                || containsHarmonyHint(manufacturer)
                || containsHarmonyHint(brand)
                || containsHarmonyHint(display)) {
            return RomFamily.HUAWEI_EMUI;
        }
        return RomFamily.GENERIC;
    }

    private static boolean containsHarmonyHint(String raw) {
        if (raw == null) return false;
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) return false;
        return lower.contains("harmony")
                || lower.contains("droitong")
                || lower.contains("zhuoyitong")
                || lower.contains("chujingyi");
    }

    static boolean isColorOsFamily() {
        return isColorOsFamily(Build.MANUFACTURER, Build.BRAND);
    }

    static boolean isColorOsFamily(String manufacturer, String brand) {
        return isColorOsToken(manufacturer) || isColorOsToken(brand);
    }

    private static boolean isColorOsToken(String raw) {
        if (raw == null) return false;
        String token = raw.trim().toLowerCase(Locale.ROOT);
        return "oppo".equals(token) || "oneplus".equals(token) || "realme".equals(token);
    }

    private static boolean matchesAny(String manufacturer, String brand, String... tokens) {
        return matchesToken(manufacturer, tokens) || matchesToken(brand, tokens);
    }

    private static boolean matchesToken(String raw, String... tokens) {
        if (raw == null) return false;
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) return false;
        for (String token : tokens) {
            if (token.equals(normalized)) return true;
        }
        return false;
    }

    static String vendorDisplayName(RomFamily rom) {
        return switch (rom == null ? RomFamily.GENERIC : rom) {
            case XIAOMI_HYPEROS -> "小米澎湃 OS / MIUI";
            case COLOROS -> "ColorOS（OPPO / 一加 / 真我）";
            case VIVO_ORIGINOS -> "OriginOS（vivo / iQOO）";
            case HONOR_MAGICOS -> "荣耀 MagicOS";
            case HUAWEI_EMUI -> "华为鸿蒙 / EMUI";
            case GENERIC -> "Android 系统";
        };
    }

    static List<ComponentTarget> autoStartTargetsFor(RomFamily rom) {
        return switch (rom == null ? RomFamily.GENERIC : rom) {
            case COLOROS -> COLOROS_AUTO_START_TARGETS;
            case XIAOMI_HYPEROS -> XIAOMI_AUTO_START_TARGETS;
            case VIVO_ORIGINOS -> VIVO_AUTO_START_TARGETS;
            case HONOR_MAGICOS -> HONOR_AUTO_START_TARGETS;
            case HUAWEI_EMUI -> HUAWEI_AUTO_START_TARGETS;
            case GENERIC -> List.of();
        };
    }

    static boolean isIgnoringBatteryOptimizations(Context context) {
        PowerManager power = context.getSystemService(PowerManager.class);
        return power != null && power.isIgnoringBatteryOptimizations(context.getPackageName());
    }

    static boolean isInstalledPackageBatteryRestricted(Context context, String packageName) {
        if (context == null || packageName == null) return false;
        String pkg = packageName.trim();
        if (pkg.isEmpty()) return false;
        try {
            PackageManager pm = context.getPackageManager();
            if (pm == null) return false;
            pm.getPackageInfo(pkg, 0);
            PowerManager power = context.getSystemService(PowerManager.class);
            return power != null && !power.isIgnoringBatteryOptimizations(pkg);
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return false;
        }
    }

    static boolean shouldShowOfficialAppBatteryHint(boolean featureActive,
                                                    boolean armed,
                                                    boolean readOnly,
                                                    boolean officialBatteryRestricted) {
        return featureActive && armed && !readOnly && officialBatteryRestricted;
    }

    static String officialAppBatteryRestrictedHintLabel(String appName) {
        String safeName = (appName == null || appName.trim().isEmpty()) ? "官方车控 App" : appName.trim();
        return "「" + safeName + "」省电受限（锁屏控车易失败）· 点击设置";
    }

    static String officialAppKeepAliveGuideMessage(String appName, RomFamily rom) {
        String safeName = (appName == null || appName.trim().isEmpty()) ? "官方车控 App" : appName.trim();
        RomFamily family = rom == null ? RomFamily.GENERIC : rom;
        String romStep = switch (family) {
            case XIAOMI_HYPEROS -> "开启「自启动」与权限管理中的「后台自启动」，并保持锁屏联网；";
            case COLOROS -> "开启「自启动」并在耗电管理中开启「完全允许后台行为」；";
            case VIVO_ORIGINOS -> "开启「自启动」与「允许后台高耗电」；";
            case HONOR_MAGICOS -> "在「应用启动管理」关闭自动管理，手动开启允许自启动、关联启动与后台活动；";
            case HUAWEI_EMUI -> "HarmonyOS 4.x 在「手机管家 → 应用启动管理」关闭自动管理并手动开启允许自启动、关联启动与后台活动（纯血鸿蒙卓易通/出境易请在容器「我的 → 应用管理」开启权限与通知）；";
            case GENERIC -> "开启「自启动 / 允许后台运行」及锁屏联网权限；";
        };
        return "手机锁屏时，Android 系统不会将前台窗口豁免传递给「" + safeName + "」小组件；"
                + "若「" + safeName + "」后台受限，锁屏状态下通过手环/手表、语音或无感钥匙控车"
                + "会被拦截后台服务并提示「指令执行失败」（长安启源等小组件连续失败 5 次后还会降级为需亮屏打开官方 App）。"
                + "\n\n请在「" + safeName + "」应用信息中完成："
                + "\n1. 省电策略 / 电池用量：设为「无限制」（Android 电池优化设为不优化）；"
                + "\n2. 厂商后台权限：" + romStep
                + "\n3. 若已多次锁屏控车失败，请亮屏打开一次「" + safeName + "」或在未锁屏下执行一次控车以恢复后台通道。";
    }

    static String widgetBindUnavailableGuideMessage(String appName, RomFamily rom) {
        String safeName = (appName == null || appName.trim().isEmpty()) ? "官方车控" : appName.trim();
        if (rom == RomFamily.HUAWEI_EMUI) {
            return "系统未能打开 Android 桌面小组件绑定授权页（ACTION_APPWIDGET_BIND）："
                    + "\n\n1. HarmonyOS NEXT（5.0 / 6.0 纯血鸿蒙 + 卓易通 / 出境易）：兼容层容器未实现完整的 Android 桌面小组件宿主授权界面，且宿主鸿蒙原生服务卡片与安卓容器不互通，属容器系统限制（蓝牙直连类功能仍可在容器「我的 → 应用管理 → 口袋车控」授予蓝牙、位置与通知权限后使用）。"
                    + "\n2. HarmonyOS 3.x / 4.x：请确认口袋车控与安卓版「" + safeName + "」均安装在主空间（非隐私空间/应用分身），并在「设置 → 系统和更新 → 纯净模式」关闭「增强防护」后重试。";
        }
        return "当前系统未能打开桌面小组件授权页面，请确认口袋车控与「" + safeName + "」均安装在主空间且系统桌面支持第三方小组件托管。";
    }

    static String batterySettingsSubtitle(boolean batteryOptimizationExempt, boolean colorOsFamily) {
        return batterySettingsSubtitle(
                batteryOptimizationExempt,
                colorOsFamily ? RomFamily.COLOROS : RomFamily.GENERIC);
    }

    static String batterySettingsSubtitle(boolean batteryOptimizationExempt, RomFamily rom) {
        RomFamily family = rom == null ? RomFamily.GENERIC : rom;
        String prefix = batteryOptimizationExempt ? "电池优化已豁免" : "电池优化未豁免";
        return switch (family) {
            case COLOROS -> prefix + " · 还需核对自启动与完全允许后台行为";
            case XIAOMI_HYPEROS -> prefix + " · 还需核对自启动、后台自启动与锁屏显示";
            case VIVO_ORIGINOS -> prefix + " · 还需核对自启动与允许后台高耗电";
            case HONOR_MAGICOS -> prefix + " · 还需核对应用启动管理手动三项";
            case HUAWEI_EMUI -> prefix + " · 还需核对应用启动管理或卓易通权限";
            case GENERIC -> batteryOptimizationExempt ? "Android 电池优化已豁免" : "Android 电池优化未豁免";
        };
    }

    static String lockGuideSubtitle(boolean hideFromRecents, boolean colorOsFamily) {
        return lockGuideSubtitle(hideFromRecents, colorOsFamily ? RomFamily.COLOROS : RomFamily.GENERIC);
    }

    static String lockGuideSubtitle(boolean hideFromRecents, RomFamily rom) {
        RomFamily family = rom == null ? RomFamily.GENERIC : rom;
        if (hideFromRecents) {
            return family == RomFamily.COLOROS ? "请先关闭隐藏（ColorOS 隐藏后无法锁定）" : "请先关闭隐藏";
        }
        return switch (family) {
            case COLOROS -> "多任务点卡片右上角 ⋮ → 锁定";
            case XIAOMI_HYPEROS -> "最近任务长按卡片点锁形图标（或手机管家锁定任务）";
            case VIVO_ORIGINOS -> "最近任务点卡片上方菜单 → 锁定";
            case HONOR_MAGICOS, HUAWEI_EMUI -> "最近任务下拉口袋车控卡片出现锁头图标";
            case GENERIC -> "在最近任务中锁定应用";
        };
    }

    static String wearableKeepAliveHintLabel(boolean serviceRunning, boolean batteryOptimizationExempt,
                                             boolean colorOsFamily, boolean colorOsKeepAliveConfirmed) {
        return wearableKeepAliveHintLabel(
                serviceRunning,
                batteryOptimizationExempt,
                colorOsFamily ? RomFamily.COLOROS : RomFamily.GENERIC,
                colorOsKeepAliveConfirmed);
    }

    static String wearableKeepAliveHintLabel(boolean serviceRunning, boolean batteryOptimizationExempt,
                                             RomFamily rom, boolean vendorKeepAliveConfirmed) {
        if (!serviceRunning) return "";
        if (!batteryOptimizationExempt) return BATTERY_RESTRICTED_HINT_LABEL;
        RomFamily family = rom == null ? RomFamily.GENERIC : rom;
        if (!family.requiresVendorChecklist() || vendorKeepAliveConfirmed) return "";
        return switch (family) {
            case COLOROS -> COLOROS_KEEPALIVE_HINT_LABEL;
            case XIAOMI_HYPEROS -> XIAOMI_KEEPALIVE_HINT_LABEL;
            case VIVO_ORIGINOS -> VIVO_KEEPALIVE_HINT_LABEL;
            case HONOR_MAGICOS -> HONOR_KEEPALIVE_HINT_LABEL;
            case HUAWEI_EMUI -> HUAWEI_KEEPALIVE_HINT_LABEL;
            case GENERIC -> "";
        };
    }

    static String hideFromRecentsSummary(boolean colorOsFamily) {
        if (colorOsFamily) {
            return "返回桌面后隐藏最近任务卡片。ColorOS 开启后无法在多任务锁定卡片，易被后台清理，建议关闭";
        }
        return "返回桌面后在最近任务中隐藏本应用卡片";
    }

    static void applyRecentTaskVisibility(Activity activity, boolean hide) {
        ActivityManager activityManager = activity.getSystemService(ActivityManager.class);
        if (activityManager == null) return;
        for (ActivityManager.AppTask task : activityManager.getAppTasks()) {
            try {
                task.setExcludeFromRecents(hide);
            } catch (IllegalArgumentException removed) {
                Log.d("VendorKeepAlive", "Recent task already removed", removed);
            }
        }
    }

    static boolean shouldShowForegroundNotificationWarning(boolean wearActive,
                                                           boolean appNotificationsEnabled,
                                                           int channelImportance) {
        if (!wearActive) return false;
        return !appNotificationsEnabled || channelImportance == NotificationManager.IMPORTANCE_NONE;
    }

    static boolean isWearNotificationBlocked(Context context, boolean wearActive) {
        if (!wearActive) return false;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return false;
        boolean appEnabled = manager.areNotificationsEnabled();
        int importance = NotificationManager.IMPORTANCE_LOW;
        NotificationChannel channel = manager.getNotificationChannel(BandService.CHANNEL_ID);
        if (channel != null) {
            importance = channel.getImportance();
            if (importance != NotificationManager.IMPORTANCE_NONE && channel.getGroup() != null) {
                NotificationChannelGroup group = manager.getNotificationChannelGroup(channel.getGroup());
                if (group != null && group.isBlocked()) {
                    importance = NotificationManager.IMPORTANCE_NONE;
                }
            }
        }
        return shouldShowForegroundNotificationWarning(true, appEnabled, importance);
    }

    static boolean tryLaunchTargets(List<ComponentTarget> targets, Predicate<ComponentTarget> launcher) {
        for (ComponentTarget target : targets) {
            if (launcher.test(target)) return true;
        }
        return false;
    }

    @SuppressLint("BatteryLife")
    static void requestIgnoreBatteryOptimizations(Activity activity, Consumer<String> toast) {
        Consumer<String> safeToast = toast == null ? msg -> {} : toast;
        if (!isIgnoringBatteryOptimizations(activity) && ShizukuPermissionHealer.isShizukuReady()) {
            ShizukuPermissionHealer.HealOutcome healed = ShizukuPermissionHealer.healSubjectPermissions(
                    activity, activity.getPackageName(), "口袋车控", true, JumpPermissionInspector.currentRomProfile());
            if (isIgnoringBatteryOptimizations(activity)) {
                safeToast.accept("已通过 Shizuku 一键将省电策略设为「无限制」并解除后台限制");
                return;
            }
            if (healed.colorOsFirewallBlocked()) {
                safeToast.accept(ShizukuPermissionHealer.COLOROS_ADB_FIREWALL_GUIDANCE);
            }
        }
        if (!isIgnoringBatteryOptimizations(activity)) {
            Intent direct = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.fromParts("package", activity.getPackageName(), null));
            try {
                activity.startActivity(direct);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // Fall back to system battery optimization list or application info.
            }
        }
        openBatteryOptimizationSettings(activity, toast);
    }

    static void openBatteryOptimizationSettings(Activity activity, Consumer<String> toast) {
        try {
            activity.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            openApplicationDetails(activity, toast);
        }
    }

    static void openColorOsAutoStart(Activity activity, Consumer<String> toast) {
        openVendorAutoStart(activity, RomFamily.COLOROS, toast);
    }

    static void openVendorAutoStart(Activity activity, RomFamily rom, Consumer<String> toast) {
        RomFamily family = rom == null ? RomFamily.GENERIC : rom;
        List<ComponentTarget> targets = autoStartTargetsFor(family);
        boolean opened = !targets.isEmpty() && tryLaunchTargets(targets, target -> {
            try {
                Intent intent = new Intent()
                        .setComponent(new ComponentName(target.packageName(), target.className()));
                activity.startActivity(intent);
                return true;
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                return false;
            }
        });
        if (!opened) {
            openApplicationDetails(activity, toast);
            String fallback = switch (family) {
                case COLOROS -> COLOROS_AUTO_START_FALLBACK_TOAST;
                case XIAOMI_HYPEROS -> XIAOMI_AUTO_START_FALLBACK_TOAST;
                case VIVO_ORIGINOS -> VIVO_AUTO_START_FALLBACK_TOAST;
                case HONOR_MAGICOS -> HONOR_AUTO_START_FALLBACK_TOAST;
                case HUAWEI_EMUI -> HUAWEI_AUTO_START_FALLBACK_TOAST;
                case GENERIC -> "";
            };
            if (!fallback.isEmpty()) toast.accept(fallback);
        }
    }

    static void openXiaomiPermissionsEditor(Activity activity, Consumer<String> toast) {
        openXiaomiPermissionsEditorForPackage(activity, activity.getPackageName(), "口袋车控", toast);
    }

    static void openXiaomiPermissionsEditorForPackage(Activity activity, String packageName,
                                                      String appName, Consumer<String> toast) {
        String pkg = (packageName == null || packageName.trim().isEmpty())
                ? activity.getPackageName() : packageName.trim();
        boolean opened = tryLaunchTargets(XIAOMI_PERMISSIONS_TARGETS, target -> {
            try {
                Intent intent = new Intent("miui.intent.action.APP_PERM_EDITOR")
                        .setComponent(new ComponentName(target.packageName(), target.className()))
                        .putExtra("extra_pkgname", pkg);
                activity.startActivity(intent);
                return true;
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                return false;
            }
        });
        if (!opened) {
            openPackageApplicationDetails(activity, pkg, appName, toast);
            toast.accept(XIAOMI_PERMISSIONS_FALLBACK_TOAST);
        }
    }

    static void openAppNotificationSettings(Activity activity, Consumer<String> toast) {
        Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName());
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            openApplicationDetails(activity, toast);
        }
    }

    static boolean isPackageDisabled(PackageManager pm, String targetPackage) {
        if (pm == null || targetPackage == null || targetPackage.trim().isEmpty()) return false;
        try {
            ApplicationInfo info = pm.getApplicationInfo(targetPackage.trim(), 0);
            return info != null && !info.enabled;
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return false;
        }
    }

    static void openApplicationDetails(Activity activity, Consumer<String> toast) {
        openPackageApplicationDetails(activity, activity.getPackageName(), "口袋车控", toast);
    }

    static boolean openPackageApplicationDetails(Activity activity, String packageName, String appName,
                                                 Consumer<String> toast) {
        String safeName = (appName == null || appName.trim().isEmpty()) ? "对应应用" : appName.trim();
        String pkg = packageName == null ? "" : packageName.trim();
        if (!pkg.isEmpty()) {
            try {
                activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", pkg, null)));
                return true;
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                // Fall back to system settings prompt.
            }
        }
        toast.accept(currentRomFamily() == RomFamily.HUAWEI_EMUI
                ? "请在系统「设置 → 应用」或卓易通「我的 → 应用管理」中查找" + safeName
                : "请在系统设置中搜索" + safeName);
        return false;
    }
}
