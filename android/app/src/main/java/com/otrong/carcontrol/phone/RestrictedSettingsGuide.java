package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.os.Build;
import android.provider.Settings;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Detects Android 13+ (API 33+) sideloaded installations where {@code NotificationListenerService}
 * is initially greyed out by Enhanced Confirmation Mode ("Restricted settings / 受限设置"),
 * presents a clear 3-step unlock wizard linking both Notification Access and App Info, and degrades
 * gracefully on HarmonyOS NEXT (卓易通 / 出境易) containers where Android Notification Listener
 * settings are absent or blocked.
 */
final class RestrictedSettingsGuide {
    static final String PREFS_KEY_SKIP_GUIDE = "skipRestrictedNotificationGuide";

    private static final Set<String> TRUSTED_APP_STORES = Set.of(
            "com.android.vending",
            "com.xiaomi.market",
            "com.heytap.market",
            "com.oppo.market",
            "com.bbk.appstore",
            "com.vivo.appstore",
            "com.huawei.appmarket",
            "com.hihonor.appmarket",
            "com.sec.android.app.samsungapps",
            "com.meizu.mstore"
    );

    private RestrictedSettingsGuide() {}

    static boolean isTrustedAppStoreInstaller(String installerPackage) {
        if (installerPackage == null) return false;
        String normalized = installerPackage.trim().toLowerCase(Locale.ROOT);
        return !normalized.isEmpty() && TRUSTED_APP_STORES.contains(normalized);
    }

    static boolean isLikelySideloaded(String initiatingPackage, String installingPackage) {
        if (isTrustedAppStoreInstaller(initiatingPackage)) return false;
        if ((initiatingPackage == null || initiatingPackage.isBlank())
                && isTrustedAppStoreInstaller(installingPackage)) {
            return false;
        }
        return true;
    }

    static boolean isLikelySideloaded(Context context) {
        if (context == null) return true;
        PackageManager pm = context.getPackageManager();
        if (pm == null) return true;
        String pkg = context.getPackageName();
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                InstallSourceInfo info = pm.getInstallSourceInfo(pkg);
                return isLikelySideloaded(
                        info.getInitiatingPackageName(),
                        info.getInstallingPackageName());
            }
            @SuppressWarnings("deprecation")
            String legacy = pm.getInstallerPackageName(pkg);
            return !isTrustedAppStoreInstaller(legacy);
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            return true;
        }
    }

    static boolean shouldShowGuide(int sdkInt,
                                   boolean hasNotificationAccess,
                                   boolean sideloaded,
                                   boolean userSkippedGuide) {
        return sdkInt >= 33 && !hasNotificationAccess && sideloaded && !userSkippedGuide;
    }

    static String buildStepInstructions(VendorKeepAlive.RomFamily rom) {
        if (rom == VendorKeepAlive.RomFamily.HUAWEI_EMUI) {
            return "华为鸿蒙 / EMUI 对侧载安装应用的「通知使用权」有额外保护：\n\n"
                    + "1. HarmonyOS 3.x / 4.x：若开关置灰或找不到入口，请先在「设置 → 系统和更新 → 纯净模式」关闭「增强防护」，"
                    + "再通过下方按钮（或在系统设置顶部搜索「通知使用权」）找到口袋车控；若提示受限设置，请在应用信息右上角「⋮」点击「允许受限设置」。\n"
                    + "2. HarmonyOS NEXT（5.0 / 6.0 纯血鸿蒙 + 卓易通 / 出境易）：兼容层容器暂未开放 Android「通知使用权」特殊权限入口（属系统限制，不影响手环/手表或车载蓝牙直连；常规蓝牙、位置与通知权限可在容器「我的 → 应用管理 → 口袋车控」开启）。";
        }
        String allowMenuLocation = rom == VendorKeepAlive.RomFamily.XIAOMI_HYPEROS
                ? "滑到「应用信息」页面最底部（部分机型在右上角「⋮」菜单），点击「允许受限设置」并验证锁屏密码；"
                : "在「应用信息」页面点击右上角「⋮」菜单（部分机型在页面底部），选择「允许受限设置」并验证锁屏密码；";
        return "Android 13 及以上系统对网盘或安装包直接安装的应用默认锁定「通知使用权」（开关呈灰色或提示受限设置）。\n\n"
                + "若开关正常可直接开启；若遇到开关变灰无法打开，请按以下 3 步解锁：\n\n"
                + "1. 触发记录：点下方「第 1 / 3 步 · 去通知使用权」，找到「口袋车控」并点一下灰色开关；\n"
                + "2. 解锁限制：返回此处点「第 2 步 · 去应用信息解锁」，" + allowMenuLocation + "\n"
                + "3. 开启权限：再次进入「通知使用权」，即可正常打开口袋车控开关。";
    }

    static String notificationListenerFallbackMessage(VendorKeepAlive.RomFamily rom) {
        if (rom == VendorKeepAlive.RomFamily.HUAWEI_EMUI) {
            return "当前系统未响应 Android「通知使用权」设置页：\n\n"
                    + "• HarmonyOS NEXT（5.0 / 6.0 纯血鸿蒙 + 卓易通 / 出境易）：容器环境暂未提供 Android「通知使用权」特殊权限入口（属系统限制；常规蓝牙、定位与通知开关可在「卓易通 → 我的 → 应用管理 → 口袋车控」或下方「打开应用信息」中管理）。\n"
                    + "• HarmonyOS 3.x / 4.x：请在系统「设置」顶部直接搜索「通知使用权」（路径：设置 → 隐私 / 安全 → 更多安全设置 → 通知使用权），若侧载被拦截请先关闭「纯净模式 → 增强防护」。";
        }
        return "当前系统未能直接打开「通知使用权」页面，请在系统设置顶部搜索「通知使用权」并允许口袋车控，或先打开应用信息检查特殊权限。";
    }

    static String notificationListenerFallbackToast(VendorKeepAlive.RomFamily rom) {
        return rom == VendorKeepAlive.RomFamily.HUAWEI_EMUI
                ? "未找到通知使用权入口：HarmonyOS 4.x 请在设置搜索「通知使用权」；纯血鸿蒙卓易通暂不支持该特殊权限"
                : "请在系统设置中搜索通知使用权";
    }

    static void openNotificationAccessOrGuide(Activity activity,
                                              ThemeDialogs dialogs,
                                              PhoneUiKit ui,
                                              SharedPreferences prefs,
                                              Consumer<String> toast) {
        VendorKeepAlive.RomFamily rom = VendorKeepAlive.currentRomFamily();
        boolean hasAccess = MiHomeNotificationListener.hasAccess(activity);
        boolean skipped = prefs != null && prefs.getBoolean(PREFS_KEY_SKIP_GUIDE, false);
        if (!shouldShowGuide(Build.VERSION.SDK_INT, hasAccess, isLikelySideloaded(activity), skipped)) {
            launchNotificationListenerSettings(activity, dialogs, rom, toast);
            return;
        }

        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout body = ui.column();
        body.setPadding(ui.dp(22), ui.dp(8), ui.dp(22), ui.dp(8));

        TextView guideText = ui.text(
                buildStepInstructions(rom),
                14, PhoneUiKit.MUTED, false);
        guideText.setLineSpacing(ui.dp(3), 1f);
        ui.add(body, guideText, 0);

        AlertDialog[] holder = new AlertDialog[1];

        ui.add(body, ui.button("第 1 / 3 步 · 去通知使用权", () -> {
            launchNotificationListenerSettings(activity, dialogs, rom, toast);
        }), 12);

        ui.add(body, ui.button("第 2 步 · 去应用信息开启「允许受限设置」", () -> {
            VendorKeepAlive.openApplicationDetails(activity, toast);
        }), 8);

        CheckBox skipBox = new CheckBox(dialogs.context());
        skipBox.setText("后续不再提示，直接跳转通知使用权");
        skipBox.setTextSize(13);
        skipBox.setMinimumHeight(ui.dp(42));
        ui.themeStyles().bind(skipBox, (view, palette) -> {
            CheckBox cb = (CheckBox) view;
            cb.setTextColor(PhoneUiKit.foreground(PhoneUiKit.MUTED, palette));
            cb.setButtonTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}},
                    new int[]{PhoneUiKit.foreground(PhoneUiKit.MINT, palette),
                            PhoneUiKit.foreground(PhoneUiKit.MUTED, palette)}));
        });
        if (prefs != null) {
            skipBox.setOnCheckedChangeListener((btn, checked) ->
                    prefs.edit().putBoolean(PREFS_KEY_SKIP_GUIDE, checked).apply());
        }
        ui.add(body, skipBox, 8);

        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        holder[0] = dialogs.builder()
                .setTitle("开启通知使用权（受限设置指引）")
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .show();
    }

    static void launchNotificationListenerSettings(Activity activity, Consumer<String> toast) {
        launchNotificationListenerSettings(activity, null, VendorKeepAlive.currentRomFamily(), toast);
    }

    static void launchNotificationListenerSettings(Activity activity,
                                                   ThemeDialogs dialogs,
                                                   VendorKeepAlive.RomFamily rom,
                                                   Consumer<String> toast) {
        try {
            activity.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            if (dialogs != null) {
                dialogs.builder()
                        .setTitle("未打开「通知使用权」页面")
                        .setMessage(notificationListenerFallbackMessage(rom))
                        .setPositiveButton("打开应用信息",
                                (dialog, which) -> VendorKeepAlive.openApplicationDetails(activity, toast))
                        .setNegativeButton("知道了", null)
                        .show();
                return;
            }
            if (toast != null) {
                toast.accept(notificationListenerFallbackToast(rom));
            }
        }
    }
}
