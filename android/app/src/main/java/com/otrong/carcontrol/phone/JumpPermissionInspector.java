package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AppOpsManager;
import android.app.NotificationManager;
import android.app.usage.UsageStatsManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import rikka.shizuku.ShizukuBinderWrapper;
import rikka.shizuku.SystemServiceHelper;

/**
 * Multi-layer Android OS &amp; cross-vendor ROM permission / AppOps inspector and settings guidance
 * helper for lockscreen temporary-display foreground jump ({@link ShizukuJump}).
 *
 * <p>Covers both standard Android system gates (Android 14+ virtual display capability, Android 16
 * display removal health, {@code SYSTEM_ALERT_WINDOW}, {@code USE_FULL_SCREEN_INTENT},
 * {@code PowerManager.isIgnoringBatteryOptimizations}, {@code RUN_IN_BACKGROUND} /
 * {@code RUN_ANY_IN_BACKGROUND}, {@code ActivityManager.isBackgroundRestricted}, standby bucket,
 * notification state, and target {@code FLAG_STOPPED}) and OEM vendor permission systems (OPPO /
 * OnePlus / Realme ColorOS, Xiaomi HyperOS / MIUI, vivo OriginOS / FuntouchOS, Honor MagicOS,
 * Huawei HarmonyOS / EMUI, Samsung One UI, Meizu Flyme, and stock Android) across both
 * <b>口袋车控</b> and the active <b>official OEM car app</b> (e.g. 长城汽车).
 *
 * <p>Every probe is 100% defensive ({@code catch (Throwable)}) and degrades cleanly without
 * throwing on non-ColorOS, unrooted, or permission-restricted devices.
 */
final class JumpPermissionInspector {
    static final int AOSP_OP_SYSTEM_ALERT_WINDOW = 24;
    static final int AOSP_OP_RUN_IN_BACKGROUND = 63;
    static final int AOSP_OP_PICTURE_IN_PICTURE = 67;
    static final int AOSP_OP_RUN_ANY_IN_BACKGROUND = 70;
    static final int AOSP_OP_START_FOREGROUND = 76;
    static final int XIAOMI_OP_SHOW_WHEN_LOCKED = LockscreenExpectationAndSelfTest.XIAOMI_OP_SHOW_WHEN_LOCKED;
    static final int XIAOMI_OP_BACKGROUND_START_ACTIVITY =
            LockscreenExpectationAndSelfTest.XIAOMI_OP_BACKGROUND_START_ACTIVITY;

    static final String OPSTR_RUN_IN_BACKGROUND = "android:run_in_background";
    static final String OPSTR_RUN_ANY_IN_BACKGROUND = "android:run_any_in_background";
    static final String OPSTR_USE_FULL_SCREEN_INTENT = "android:use_full_screen_intent";
    static final String PERM_USE_FULL_SCREEN_INTENT = "android.permission.USE_FULL_SCREEN_INTENT";

    private static final String VIVO_BG_START_URI =
            "content://com.vivo.permissionmanager.provider.permission/start_bg_activity";
    private static final String VIVO_LOCKSCREEN_URI =
            "content://com.vivo.permissionmanager.provider.permission/control_locked_screen_action";
    private static final String VIVO_FLOAT_WINDOW_URI =
            "content://com.vivo.permissionmanager.provider.permission/float_window_apps";

    private static final int MAX_REPORTED_RESTRICTED_OPS = 8;

    /** Extended ROM profile covering domestic OEMs, global OEM skins, and stock Android. */
    enum RomProfile {
        COLOROS(
                "ColorOS",
                "ColorOS（OPPO / 一加 / 真我）",
                true,
                "设置 → 应用 → 应用管理 → 对应应用 → 权限管理：口袋车控开启「锁屏显示」与「后台弹出界面」（及悬浮窗）；"
                        + "车企官方 App 开启「后台弹出界面」（无「锁屏显示」开关属正常现象，如有再开启），并在「耗电管理」开启「完全允许后台行为」与手机管家「自启动」"),
        XIAOMI_HYPEROS(
                "XIAOMI_HYPEROS",
                "小米澎湃 OS / MIUI",
                true,
                "设置 → 应用设置 → 应用管理 → 对应应用 → 权限管理 → 开启「锁屏显示」「后台弹出界面」与「后台自启动」"
                        + "（同时将「省电策略」设为「无限制」）"),
        VIVO_ORIGINOS(
                "VIVO_ORIGINOS",
                "OriginOS / Funtouch OS（vivo / iQOO）",
                true,
                "设置 → 应用与权限 → 权限管理 → 权限 → 开启「锁屏显示」「后台弹出界面」与「自启动」"
                        + "（同时在「设置 → 电池 → 后台耗电管理」开启「允许后台高耗电」）"),
        HONOR_MAGICOS(
                "HONOR_MAGICOS",
                "荣耀 MagicOS",
                true,
                "设置 → 应用 → 应用启动管理 → 关闭自动管理并手动开启「允许自启动 / 关联启动 / 后台活动」"
                        + "，并在「应用管理 → 对应应用 → 权限」开启「悬浮窗 / 锁屏显示 / 后台弹窗」"),
        HUAWEI_EMUI(
                "HUAWEI_EMUI",
                "华为鸿蒙 / EMUI",
                true,
                "手机管家 → 应用启动管理 → 关闭自动管理并手动开启「允许自启动 / 关联启动 / 后台活动」"
                        + "，并在「设置 → 应用和服务 → 权限管理」开启「悬浮窗 / 锁屏显示」"),
        SAMSUNG_ONEUI(
                "SAMSUNG_ONEUI",
                "三星 One UI",
                false,
                "设置 → 应用程序 → 对应应用 → 开启「出现在顶部（悬浮窗）」，并将「电池」设为「不受限制」"),
        MEIZU_FLYME(
                "MEIZU_FLYME",
                "魅族 Flyme",
                true,
                "手机管家 → 权限管理 → 应用权限管理 → 对应应用 → 开启「锁屏显示」「后台弹出界面」，并在后台管理设为「允许后台运行」"),
        STOCK_ANDROID(
                "STOCK_ANDROID",
                "Android 系统",
                false,
                "设置 → 应用 → 对应应用 → 开启「显示在其他应用上层（悬浮窗）」，并将「应用电池用量」设为「无限制」");

        private final String code;
        private final String displayName;
        private final boolean hasDedicatedLockAndBgPopupSwitches;
        private final String settingsPathHint;

        RomProfile(String code,
                   String displayName,
                   boolean hasDedicatedLockAndBgPopupSwitches,
                   String settingsPathHint) {
            this.code = code;
            this.displayName = displayName;
            this.hasDedicatedLockAndBgPopupSwitches = hasDedicatedLockAndBgPopupSwitches;
            this.settingsPathHint = settingsPathHint;
        }

        String code() { return code; }
        String displayName() { return displayName; }
        boolean hasDedicatedLockAndBgPopupSwitches() { return hasDedicatedLockAndBgPopupSwitches; }
        String settingsPathHint() { return settingsPathHint; }
    }

    /** Normalized tri/multi-state permission &amp; AppOps verdict with zero exception leakage. */
    enum PermStatus {
        ALLOWED("已允许", true, false),
        DENIED("已拒绝", false, true),
        FOREGROUND_ONLY("仅前台", false, true),
        DEFAULT("默认(未显式拒绝)", false, false),
        NOT_DECLARED("未声明", false, false),
        NOT_APPLICABLE("无独立项", true, false),
        UNREADABLE("未公开(需手动核对)", false, false);

        private final String label;
        private final boolean confirmedGranted;
        private final boolean explicitlyBlocked;

        PermStatus(String label, boolean confirmedGranted, boolean explicitlyBlocked) {
            this.label = label;
            this.confirmedGranted = confirmedGranted;
            this.explicitlyBlocked = explicitlyBlocked;
        }

        String label() { return label; }
        boolean isConfirmedGranted() { return confirmedGranted; }
        boolean isExplicitlyBlocked() { return explicitlyBlocked; }

        static PermStatus fromAppOpsMode(int mode) {
            if (mode == AppOpsManager.MODE_ALLOWED) return ALLOWED;
            if (mode == AppOpsManager.MODE_IGNORED || mode == AppOpsManager.MODE_ERRORED) return DENIED;
            if (mode == AppOpsManager.MODE_FOREGROUND) return FOREGROUND_ONLY;
            if (mode == AppOpsManager.MODE_DEFAULT) return DEFAULT;
            return UNREADABLE;
        }
    }

    /** Pure-Java Android system &amp; platform readiness report for temporary display jump. */
    static final class SystemValidation {
        private final int sdkInt;
        private final String release;
        private final RomProfile romProfile;
        private final boolean harmonyNextContainer;
        private final boolean cleanupBlocked;
        private final boolean removalVerified;
        private final String probeChannel;

        SystemValidation(int sdkInt,
                         String release,
                         RomProfile romProfile,
                         boolean harmonyNextContainer,
                         boolean cleanupBlocked,
                         boolean removalVerified,
                         String probeChannel) {
            this.sdkInt = sdkInt;
            this.release = (release == null || release.trim().isEmpty()) ? String.valueOf(sdkInt) : release.trim();
            this.romProfile = romProfile == null ? RomProfile.STOCK_ANDROID : romProfile;
            this.harmonyNextContainer = harmonyNextContainer;
            this.cleanupBlocked = cleanupBlocked;
            this.removalVerified = removalVerified;
            this.probeChannel = (probeChannel == null || probeChannel.trim().isEmpty())
                    ? "public_api_only" : probeChannel.trim();
        }

        int sdkInt() { return sdkInt; }
        String release() { return release; }
        RomProfile romProfile() { return romProfile; }
        boolean harmonyNextContainer() { return harmonyNextContainer; }
        boolean cleanupBlocked() { return cleanupBlocked; }
        boolean removalVerified() { return removalVerified; }
        String probeChannel() { return probeChannel; }

        boolean virtualDisplaySupported() {
            return sdkInt >= 34 && !harmonyNextContainer && !cleanupBlocked;
        }

        boolean needsAndroid16RemovalProbe() {
            return sdkInt == 36 && !removalVerified && !cleanupBlocked;
        }

        String summaryForSettings() {
            if (harmonyNextContainer) {
                return "容器受限（纯血鸿蒙兼容容器不支持 Android 桌面小组件与临时虚拟屏）";
            }
            if (sdkInt < 34) {
                return "系统不支持（当前 Android " + release + " / API " + sdkInt + "，临时屏需 Android 14+，锁屏按解锁续跑）";
            }
            if (cleanupBlocked) {
                return "临时屏回收受限（Android 16 检测到副屏未正常回收，本次开机自动改用解锁续跑）";
            }
            if (sdkInt == 36) {
                return "Android " + release + " (API 36) · " + romProfile.displayName()
                        + (removalVerified ? "（副屏回收已验证）" : "（首次检查将自动验证副屏安全回收）");
            }
            return "Android " + release + " (API " + sdkInt + ") · " + romProfile.displayName() + "（支持独立虚拟屏）";
        }
    }

    /** Per-package permission &amp; AppOps audit covering both Android OS and vendor ROM gates. */
    static final class SubjectPermAudit {
        private final String appName;
        private final String packageName;
        private final boolean hostApp;
        private final boolean installed;
        private final boolean appEnabled;
        private final boolean forceStopped;
        private final PermStatus lockscreenDisplay;
        private final String lockscreenSource;
        private final PermStatus backgroundPopup;
        private final String backgroundPopupSource;
        private final PermStatus overlay;
        private final boolean declaresOverlay;
        private final PermStatus fullScreenIntent;
        private final boolean batteryUnrestricted;
        private final PermStatus runInBackgroundOp;
        private final PermStatus runAnyInBackgroundOp;
        private final boolean osBackgroundRestricted;
        private final int standbyBucket;
        private final boolean notificationsEnabled;
        private final List<String> restrictedOps;

        SubjectPermAudit(String appName,
                         String packageName,
                         boolean hostApp,
                         boolean installed,
                         boolean appEnabled,
                         boolean forceStopped,
                         PermStatus lockscreenDisplay,
                         String lockscreenSource,
                         PermStatus backgroundPopup,
                         String backgroundPopupSource,
                         PermStatus overlay,
                         boolean declaresOverlay,
                         PermStatus fullScreenIntent,
                         boolean batteryUnrestricted,
                         PermStatus runInBackgroundOp,
                         PermStatus runAnyInBackgroundOp,
                         boolean osBackgroundRestricted,
                         int standbyBucket,
                         boolean notificationsEnabled,
                         List<String> restrictedOps) {
            this.appName = (appName == null || appName.trim().isEmpty())
                    ? (hostApp ? "口袋车控" : "官方 App") : appName.trim();
            this.packageName = packageName == null ? "" : packageName.trim();
            this.hostApp = hostApp;
            this.installed = installed;
            this.appEnabled = appEnabled;
            this.forceStopped = forceStopped;
            this.lockscreenDisplay = lockscreenDisplay == null ? PermStatus.UNREADABLE : lockscreenDisplay;
            this.lockscreenSource = (lockscreenSource == null || lockscreenSource.trim().isEmpty())
                    ? "-" : lockscreenSource.trim();
            this.backgroundPopup = backgroundPopup == null ? PermStatus.UNREADABLE : backgroundPopup;
            this.backgroundPopupSource = (backgroundPopupSource == null || backgroundPopupSource.trim().isEmpty())
                    ? "-" : backgroundPopupSource.trim();
            this.overlay = overlay == null ? PermStatus.UNREADABLE : overlay;
            this.declaresOverlay = declaresOverlay;
            this.fullScreenIntent = fullScreenIntent == null ? PermStatus.NOT_APPLICABLE : fullScreenIntent;
            this.batteryUnrestricted = batteryUnrestricted;
            this.runInBackgroundOp = runInBackgroundOp == null ? PermStatus.UNREADABLE : runInBackgroundOp;
            this.runAnyInBackgroundOp = runAnyInBackgroundOp == null ? PermStatus.UNREADABLE : runAnyInBackgroundOp;
            this.osBackgroundRestricted = osBackgroundRestricted;
            this.standbyBucket = standbyBucket;
            this.notificationsEnabled = notificationsEnabled;
            this.restrictedOps = restrictedOps == null
                    ? Collections.<String>emptyList()
                    : Collections.unmodifiableList(new ArrayList<String>(restrictedOps));
        }

        String appName() { return appName; }
        String packageName() { return packageName; }
        boolean hostApp() { return hostApp; }
        boolean installed() { return installed; }
        boolean appEnabled() { return appEnabled; }
        boolean forceStopped() { return forceStopped; }
        PermStatus lockscreenDisplay() { return lockscreenDisplay; }
        String lockscreenSource() { return lockscreenSource; }
        PermStatus backgroundPopup() { return backgroundPopup; }
        String backgroundPopupSource() { return backgroundPopupSource; }
        PermStatus overlay() { return overlay; }
        boolean declaresOverlay() { return declaresOverlay; }
        PermStatus fullScreenIntent() { return fullScreenIntent; }
        boolean batteryUnrestricted() { return batteryUnrestricted; }
        PermStatus runInBackgroundOp() { return runInBackgroundOp; }
        PermStatus runAnyInBackgroundOp() { return runAnyInBackgroundOp; }
        boolean osBackgroundRestricted() { return osBackgroundRestricted; }
        int standbyBucket() { return standbyBucket; }
        boolean notificationsEnabled() { return notificationsEnabled; }
        List<String> restrictedOps() { return restrictedOps; }

        boolean hasConfirmedBlocker() {
            if (!installed) return !packageName.isEmpty();
            if (!appEnabled || forceStopped) return true;
            if (lockscreenDisplay.isExplicitlyBlocked()) return true;
            if (backgroundPopup.isExplicitlyBlocked()) return true;
            if (hostApp && overlay.isExplicitlyBlocked()) return true;
            if (!hostApp && declaresOverlay && overlay.isExplicitlyBlocked()) return true;
            if (!batteryUnrestricted) return true;
            if (runInBackgroundOp.isExplicitlyBlocked() || runAnyInBackgroundOp.isExplicitlyBlocked()) return true;
            if (hostApp && osBackgroundRestricted) return true;
            return false;
        }

        boolean requiresDedicatedLockscreenSwitch(RomProfile rom) {
            if (rom == null || !rom.hasDedicatedLockAndBgPopupSwitches()) return false;
            // On ColorOS, third-party OEM car apps (e.g. 长城汽车 com.gwm.fusion) typically do not declare
            // lockscreen-overlay capabilities and therefore do NOT expose a standalone「锁屏显示」toggle in
            // ColorOS Permission Manager; only「后台弹出界面」+ battery/autostart apply unless explicitly blocked.
            if (!hostApp && rom == RomProfile.COLOROS) return false;
            return true;
        }

        boolean hasUnreadableVendorSwitches(RomProfile rom) {
            if (!installed || rom == null || !rom.hasDedicatedLockAndBgPopupSwitches()) return false;
            if (requiresDedicatedLockscreenSwitch(rom) && lockscreenDisplay == PermStatus.UNREADABLE) {
                return true;
            }
            return backgroundPopup == PermStatus.UNREADABLE;
        }

        List<String> listIssues(RomProfile rom) {
            List<String> issues = new ArrayList<String>();
            if (!installed) {
                if (!packageName.isEmpty()) {
                    issues.add("未安装（" + packageName + "）");
                }
                return issues;
            }
            if (!appEnabled) issues.add("应用已被系统停用");
            if (forceStopped) issues.add("处于强行停止态（需先手动打开一次）");
            if (lockscreenDisplay.isExplicitlyBlocked()) {
                issues.add("锁屏显示=" + lockscreenDisplay.label());
            }
            if (backgroundPopup.isExplicitlyBlocked()) {
                issues.add("后台弹出界面=" + backgroundPopup.label());
            }
            if (hostApp && overlay.isExplicitlyBlocked()) {
                issues.add("悬浮窗未开启");
            } else if (!hostApp && declaresOverlay && overlay.isExplicitlyBlocked()) {
                issues.add("悬浮窗未开启");
            }
            if (!batteryUnrestricted) {
                issues.add("电池未设为无限制");
            }
            if (runInBackgroundOp.isExplicitlyBlocked() || runAnyInBackgroundOp.isExplicitlyBlocked()) {
                issues.add("系统后台运行权限受限");
            }
            if (hostApp && osBackgroundRestricted) {
                issues.add("Android 后台受限已开启");
            }
            if (hostApp && standbyBucket >= FeedbackDiagnosticProbes.STANDBY_BUCKET_RARE) {
                issues.add("待机分桶受限(" + standbyBucket + ")");
            }
            if (hasUnreadableVendorSwitches(rom)) {
                List<String> manual = new ArrayList<String>();
                if (requiresDedicatedLockscreenSwitch(rom) && lockscreenDisplay == PermStatus.UNREADABLE) {
                    manual.add("锁屏显示");
                }
                if (backgroundPopup == PermStatus.UNREADABLE) {
                    manual.add("后台弹出界面");
                }
                if (!manual.isEmpty()) {
                    issues.add(String.join("/", manual) + "待手动确认开启");
                }
            }
            return issues;
        }

        String settingsStatusLine(RomProfile rom) {
            if (!installed) {
                return packageName.isEmpty() ? "未选择目标车企 App" : ("未安装（" + packageName + "）");
            }
            List<String> issues = listIssues(rom);
            if (issues.isEmpty()) {
                if (!hostApp && rom == RomProfile.COLOROS) {
                    return "已通过校验（后台弹出/电池无限制正常；ColorOS 车企 App 无「锁屏显示」开关属正常现象）";
                }
                return "已通过校验（锁屏显示/后台弹出/悬浮窗/电池无限制均正常）";
            }
            if (!hasConfirmedBlocker() && hasUnreadableVendorSwitches(rom)) {
                String baseOk = hostApp
                        ? ("悬浮窗=" + overlay.label() + "、电池无限制=已开启")
                        : ("电池无限制=已开启" + (forceStopped ? "" : "、未强停"));
                if (!hostApp && rom == RomProfile.COLOROS) {
                    return baseOk + "；请确认「后台弹出界面」已允许（ColorOS 车企 App 无「锁屏显示」开关属正常现象，如有再开启）";
                }
                return baseOk + "；系统未公开「锁屏显示/后台弹出界面」读取接口，请按下方路径确认已设为允许";
            }
            return String.join("、", issues);
        }
    }

    /** Complete dual-subject Android OS + ROM jump permission report. */
    static final class AuditReport {
        private final SystemValidation system;
        private final SubjectPermAudit host;
        private final SubjectPermAudit target;

        AuditReport(SystemValidation system, SubjectPermAudit host, SubjectPermAudit target) {
            this.system = system;
            this.host = host;
            this.target = target;
        }

        SystemValidation system() { return system; }
        SubjectPermAudit host() { return host; }
        SubjectPermAudit target() { return target; }

        String targetAppDisplayName() {
            return (target != null && !target.appName().isEmpty()) ? target.appName() : "官方车控 App";
        }

        boolean hasAnyConfirmedBlocker() {
            if (system != null && !system.virtualDisplaySupported()) return true;
            if (host != null && host.hasConfirmedBlocker()) return true;
            if (target != null && !target.packageName().isEmpty() && target.hasConfirmedBlocker()) return true;
            return false;
        }

        boolean needsManualVendorPermissionConfirm() {
            RomProfile rom = system == null ? RomProfile.STOCK_ANDROID : system.romProfile();
            if (host != null && host.hasUnreadableVendorSwitches(rom)) return true;
            if (target != null && !target.packageName().isEmpty() && target.hasUnreadableVendorSwitches(rom)) {
                return true;
            }
            return false;
        }

        /** Concise actionable permission troubleshooting hint for timeout/fallback logs &amp; UI. */
        String conciseTimeoutGuidance(String fallbackAppName) {
            RomProfile rom = system == null ? RomProfile.STOCK_ANDROID : system.romProfile();
            String carApp = (target != null && !target.appName().isEmpty() && !"官方 App".equals(target.appName()))
                    ? target.appName()
                    : ((fallbackAppName == null || fallbackAppName.trim().isEmpty())
                            ? "官方车控 App" : fallbackAppName.trim());

            List<String> confirmed = new ArrayList<String>();
            if (host != null && host.hasConfirmedBlocker()) {
                confirmed.add("口袋车控[" + String.join("/", host.listIssues(rom)) + "]");
            }
            if (target != null && !target.packageName().isEmpty() && target.hasConfirmedBlocker()) {
                confirmed.add(carApp + "[" + String.join("/", target.listIssues(rom)) + "]");
            }
            String detectedPrefix = confirmed.isEmpty()
                    ? ""
                    : ("检测到待修复项：" + String.join("；", confirmed) + "。");

            return detectedPrefix + buildDualAppPermissionGuide(rom, carApp);
        }
    }

    /** Cached dynamically-discovered OEM AppOps integer codes on the running device. */
    private static final class DiscoveredOemOps {
        final Map<Integer, String> lockscreenOps;
        final Map<Integer, String> bgStartOps;
        final Map<Integer, String> allInterestingOps;

        DiscoveredOemOps(Map<Integer, String> lockscreenOps,
                         Map<Integer, String> bgStartOps,
                         Map<Integer, String> allInterestingOps) {
            this.lockscreenOps = lockscreenOps;
            this.bgStartOps = bgStartOps;
            this.allInterestingOps = allInterestingOps;
        }
    }

    private static volatile DiscoveredOemOps cachedOemOps;

    private JumpPermissionInspector() {}

    static RomProfile currentRomProfile() {
        return detectRomProfile(Build.MANUFACTURER, Build.BRAND, Build.DISPLAY);
    }

    static RomProfile detectRomProfile(String manufacturer, String brand, String display) {
        VendorKeepAlive.RomFamily base = VendorKeepAlive.detectRomFamily(manufacturer, brand, display);
        switch (base) {
            case COLOROS:
                return RomProfile.COLOROS;
            case XIAOMI_HYPEROS:
                return RomProfile.XIAOMI_HYPEROS;
            case VIVO_ORIGINOS:
                return RomProfile.VIVO_ORIGINOS;
            case HONOR_MAGICOS:
                return RomProfile.HONOR_MAGICOS;
            case HUAWEI_EMUI:
                return RomProfile.HUAWEI_EMUI;
            case GENERIC:
            default:
                if (matchesAnyIgnoreCase(manufacturer, brand, "samsung")) {
                    return RomProfile.SAMSUNG_ONEUI;
                }
                if (matchesAnyIgnoreCase(manufacturer, brand, "meizu")) {
                    return RomProfile.MEIZU_FLYME;
                }
                return RomProfile.STOCK_ANDROID;
        }
    }

    private static boolean matchesAnyIgnoreCase(String a, String b, String... tokens) {
        return matchesToken(a, tokens) || matchesToken(b, tokens);
    }

    private static boolean matchesToken(String raw, String... tokens) {
        if (raw == null) return false;
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) return false;
        for (int i = 0; i < tokens.length; i++) {
            if (tokens[i].equals(lower)) return true;
        }
        return false;
    }

    static String buildDualAppPermissionGuide(RomProfile rom, String officialAppName) {
        RomProfile profile = rom == null ? RomProfile.STOCK_ANDROID : rom;
        String carApp = (officialAppName == null || officialAppName.trim().isEmpty())
                ? "车企官方 App" : officialAppName.trim();
        if (profile == RomProfile.COLOROS) {
            return "请检查「口袋车控」的「锁屏显示」「后台弹出界面」与悬浮窗，以及「" + carApp + "」的「后台弹出界面」权限"
                    + "（ColorOS 路径：设置 → 应用 → 应用管理 → 对应应用 → 权限管理；注：车企 App 无「锁屏显示」开关属正常现象，重点开启「后台弹出界面」"
                    + "、耗电管理「完全允许后台行为」与手机管家「自启动」）";
        }
        if (profile.hasDedicatedLockAndBgPopupSwitches()) {
            return "请分别检查「口袋车控」与「" + carApp + "」的「锁屏显示」「后台弹出界面」与后台无限制/自启动权限"
                    + "（" + profile.displayName() + " 路径：" + profile.settingsPathHint() + "）";
        }
        return "请分别检查「口袋车控」与「" + carApp + "」的「悬浮窗（显示在其他应用上层）」与电池「无限制/不受限制」权限"
                + "（" + profile.displayName() + " 路径：" + profile.settingsPathHint() + "）";
    }

    /**
     * Collects a complete zero-PII Android OS + ROM permission &amp; AppOps report for both
     * 口袋车控 and the active official car app. Never throws on any ROM or security restriction.
     */
    static AuditReport inspect(Context context,
                               BrandConfig brand,
                               ShizukuJump.PrereqSnapshot shizuku,
                               boolean removalVerified) {
        RomProfile rom = currentRomProfile();
        boolean harmonyContainer = LockscreenExpectationAndSelfTest.isHarmonyNextContainer();
        boolean cleanupBlocked = shizuku != null && shizuku.cleanupBlocked();
        if (context == null) {
            SystemValidation sys = new SystemValidation(
                    Build.VERSION.SDK_INT, Build.VERSION.RELEASE, rom,
                    harmonyContainer, cleanupBlocked, removalVerified, "no_context");
            return new AuditReport(sys, null, null);
        }

        ShizukuAppOpsBridge shizukuBridge = (shizuku != null && shizuku.isReady())
                ? ShizukuAppOpsBridge.tryConnect()
                : null;
        AppOpsManager localAppOps = null;
        try {
            localAppOps = context.getSystemService(AppOpsManager.class);
        } catch (Throwable ignored) {
        }

        String probeChannel = shizukuBridge != null
                ? "shizuku_binder(UID 2000)"
                : (localAppOps != null ? "local_appops" : "public_api_only");

        SystemValidation sys = new SystemValidation(
                Build.VERSION.SDK_INT,
                Build.VERSION.RELEASE,
                rom,
                harmonyContainer,
                cleanupBlocked,
                removalVerified,
                probeChannel);

        DiscoveredOemOps oemOps = discoverOemOpsOnce();

        SubjectPermAudit hostAudit = inspectSubject(
                context,
                localAppOps,
                shizukuBridge,
                oemOps,
                rom,
                context.getPackageName(),
                "口袋车控",
                true);

        SubjectPermAudit targetAudit = null;
        if (brand != null && brand.packageName != null && !brand.packageName.trim().isEmpty()) {
            String targetName = (brand.appName == null || brand.appName.trim().isEmpty())
                    ? brand.name : brand.appName.trim();
            targetAudit = inspectSubject(
                    context,
                    localAppOps,
                    shizukuBridge,
                    oemOps,
                    rom,
                    brand.packageName.trim(),
                    targetName,
                    false);
        }
        return new AuditReport(sys, hostAudit, targetAudit);
    }

    private static SubjectPermAudit inspectSubject(Context context,
                                                   AppOpsManager localAppOps,
                                                   ShizukuAppOpsBridge shizukuBridge,
                                                   DiscoveredOemOps oemOps,
                                                   RomProfile rom,
                                                   String pkg,
                                                   String displayName,
                                                   boolean isHost) {
        boolean installed = isHost;
        boolean appEnabled = true;
        boolean forceStopped = false;
        int uid = isHost ? Process.myUid() : -1;
        boolean declaresOverlay = isHost;
        boolean declaresFullScreenIntent = false;

        try {
            PackageManager pm = context.getPackageManager();
            if (pm != null) {
                PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
                if (pi != null) {
                    installed = true;
                    if (pi.applicationInfo != null) {
                        uid = pi.applicationInfo.uid;
                        appEnabled = pi.applicationInfo.enabled;
                        forceStopped = (pi.applicationInfo.flags & ApplicationInfo.FLAG_STOPPED) != 0;
                    }
                    declaresFullScreenIntent = containsPermission(
                            pi.requestedPermissions, PERM_USE_FULL_SCREEN_INTENT);
                    if (!isHost) {
                        declaresOverlay = containsPermission(
                                pi.requestedPermissions, android.Manifest.permission.SYSTEM_ALERT_WINDOW);
                    }
                }
            }
        } catch (PackageManager.NameNotFoundException notFound) {
            if (!isHost) installed = false;
        } catch (Throwable ignored) {
            // Fallback without GET_PERMISSIONS if TransactionTooLargeException occurs on bloated packages
            try {
                PackageManager pm = context.getPackageManager();
                if (pm != null) {
                    ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                    if (ai != null) {
                        installed = true;
                        uid = ai.uid;
                        appEnabled = ai.enabled;
                        forceStopped = (ai.flags & ApplicationInfo.FLAG_STOPPED) != 0;
                    }
                }
            } catch (Throwable ignoredFallback) {
                if (!isHost) installed = false;
            }
        }

        if (!installed) {
            return new SubjectPermAudit(
                    displayName, pkg, isHost, false, false, false,
                    PermStatus.UNREADABLE, "-",
                    PermStatus.UNREADABLE, "-",
                    PermStatus.UNREADABLE, false,
                    PermStatus.NOT_APPLICABLE,
                    false,
                    PermStatus.UNREADABLE,
                    PermStatus.UNREADABLE,
                    false, -1, false,
                    Collections.<String>emptyList());
        }

        // 1. Standard Android Battery Optimization & Process Restrictions
        boolean batteryUnrestricted = false;
        try {
            PowerManager power = context.getSystemService(PowerManager.class);
            batteryUnrestricted = power != null && power.isIgnoringBatteryOptimizations(pkg);
        } catch (Throwable ignored) {
        }

        boolean osBgRestricted = false;
        int standbyBucket = -1;
        boolean notificationsEnabled = true;
        PermStatus fsiStatus = PermStatus.NOT_APPLICABLE;
        if (isHost) {
            try {
                ActivityManager am = context.getSystemService(ActivityManager.class);
                osBgRestricted = am != null && am.isBackgroundRestricted();
            } catch (Throwable ignored) {
            }
            try {
                UsageStatsManager usm = context.getSystemService(UsageStatsManager.class);
                if (usm != null) standbyBucket = usm.getAppStandbyBucket();
            } catch (Throwable ignored) {
            }
            try {
                NotificationManager nm = context.getSystemService(NotificationManager.class);
                if (nm != null) {
                    notificationsEnabled = nm.areNotificationsEnabled();
                    if (Build.VERSION.SDK_INT >= 34) {
                        fsiStatus = resolveHostFullScreenIntentStatus(
                                Build.VERSION.SDK_INT, declaresFullScreenIntent, nm.canUseFullScreenIntent());
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        // 2. Standard Android Overlay (SYSTEM_ALERT_WINDOW) & Background AppOps
        PermStatus overlayStatus;
        if (isHost) {
            boolean canDraw = false;
            try {
                canDraw = Settings.canDrawOverlays(context);
            } catch (Throwable ignored) {
            }
            overlayStatus = canDraw ? PermStatus.ALLOWED : PermStatus.DENIED;
        } else {
            OpProbeResult sawOp = queryOpByNameOrCode(
                    localAppOps, shizukuBridge, AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                    AOSP_OP_SYSTEM_ALERT_WINDOW, uid, pkg);
            if (sawOp.readable) {
                overlayStatus = sawOp.status;
            } else if (!declaresOverlay) {
                overlayStatus = PermStatus.NOT_DECLARED;
            } else if (rom == RomProfile.VIVO_ORIGINOS) {
                PermStatus vivoFloat = queryVivoProvider(context, VIVO_FLOAT_WINDOW_URI, pkg);
                overlayStatus = vivoFloat;
            } else {
                overlayStatus = PermStatus.UNREADABLE;
            }
        }

        PermStatus runInBg = queryOpByNameOrCode(
                localAppOps, shizukuBridge, OPSTR_RUN_IN_BACKGROUND,
                AOSP_OP_RUN_IN_BACKGROUND, uid, pkg).status;
        PermStatus runAnyInBg = queryOpByNameOrCode(
                localAppOps, shizukuBridge, OPSTR_RUN_ANY_IN_BACKGROUND,
                AOSP_OP_RUN_ANY_IN_BACKGROUND, uid, pkg).status;

        // 3. Multi-ROM Lockscreen Display (锁屏显示) & Background Pop-up (后台弹出界面)
        OpProbeResult lockProbe = probeLockscreenDisplay(
                context, localAppOps, shizukuBridge, oemOps, rom, uid, pkg, fsiStatus);
        OpProbeResult bgPopupProbe = probeBackgroundPopup(
                context, localAppOps, shizukuBridge, oemOps, rom, uid, pkg, overlayStatus, declaresOverlay);

        // 4. Collect any non-allowed background/window/OEM custom AppOps for forensic diagnosis
        List<String> restrictedOps = collectRestrictedOps(
                localAppOps, shizukuBridge, oemOps, uid, pkg);

        return new SubjectPermAudit(
                displayName,
                pkg,
                isHost,
                true,
                appEnabled,
                forceStopped,
                lockProbe.status,
                lockProbe.source,
                bgPopupProbe.status,
                bgPopupProbe.source,
                overlayStatus,
                declaresOverlay,
                fsiStatus,
                batteryUnrestricted,
                runInBg,
                runAnyInBg,
                osBgRestricted,
                standbyBucket,
                notificationsEnabled,
                restrictedOps);
    }

    private static final class OpProbeResult {
        final PermStatus status;
        final String source;
        final boolean readable;

        OpProbeResult(PermStatus status, String source, boolean readable) {
            this.status = status;
            this.source = source;
            this.readable = readable;
        }

        static OpProbeResult unreadable(String source) {
            return new OpProbeResult(PermStatus.UNREADABLE, source, false);
        }
    }

    static PermStatus resolveHostFullScreenIntentStatus(int sdkInt,
                                                        boolean declaresFullScreenIntent,
                                                        boolean canUseFullScreenIntent) {
        if (sdkInt < 34) return PermStatus.NOT_APPLICABLE;
        if (!declaresFullScreenIntent) return PermStatus.NOT_DECLARED;
        return canUseFullScreenIntent ? PermStatus.ALLOWED : PermStatus.DENIED;
    }

    static final class OpProbeResultView {
        final PermStatus status;
        final String source;

        OpProbeResultView(PermStatus status, String source) {
            this.status = status;
            this.source = source;
        }
    }

    static OpProbeResultView probeNonDedicatedRomLockscreenFallback(RomProfile rom, PermStatus hostFsiStatus) {
        OpProbeResult res = probeLockscreenDisplay(null, null, null, null, rom, -1, "", hostFsiStatus);
        return new OpProbeResultView(res.status, res.source);
    }

    private static OpProbeResult probeLockscreenDisplay(Context context,
                                                        AppOpsManager localAppOps,
                                                        ShizukuAppOpsBridge shizukuBridge,
                                                        DiscoveredOemOps oemOps,
                                                        RomProfile rom,
                                                        int uid,
                                                        String pkg,
                                                        PermStatus hostFsiStatus) {
        if (rom == RomProfile.XIAOMI_HYPEROS) {
            OpProbeResult mi = queryOpByCode(
                    localAppOps, shizukuBridge, XIAOMI_OP_SHOW_WHEN_LOCKED, "miui_op#10020", uid, pkg);
            if (mi.readable) return mi;
        }
        if (rom == RomProfile.VIVO_ORIGINOS) {
            PermStatus vivo = queryVivoProvider(context, VIVO_LOCKSCREEN_URI, pkg);
            if (vivo != PermStatus.UNREADABLE) {
                return new OpProbeResult(vivo, "vivo_provider", true);
            }
        }
        // Probe candidate OEM string op names (ColorOS / OPlus / Flyme / MagicOS / EMUI)
        String[] lockOpStrings = new String[]{
                "oplus:show_when_locked",
                "oppo:show_when_locked",
                "coloros:show_when_locked",
                "oplus:lock_screen_show",
                "android:show_when_locked"
        };
        for (int i = 0; i < lockOpStrings.length; i++) {
            OpProbeResult res = queryOpByStringOnly(localAppOps, lockOpStrings[i], uid, pkg);
            if (res.readable) return res;
        }
        // Probe dynamically discovered OEM AppOps matching lockscreen display
        if (oemOps != null && !oemOps.lockscreenOps.isEmpty()) {
            for (Map.Entry<Integer, String> entry : oemOps.lockscreenOps.entrySet()) {
                OpProbeResult res = queryOpByCode(
                        localAppOps, shizukuBridge, entry.getKey().intValue(),
                        "oem_op#" + entry.getKey() + "(" + entry.getValue() + ")", uid, pkg);
                if (res.readable) return res;
            }
        }
        if (!rom.hasDedicatedLockAndBgPopupSwitches()) {
            if (hostFsiStatus == PermStatus.ALLOWED || hostFsiStatus == PermStatus.DENIED) {
                return new OpProbeResult(hostFsiStatus, "android14_fsi", true);
            }
            return new OpProbeResult(PermStatus.NOT_APPLICABLE, "aosp_no_separate_op", true);
        }
        return OpProbeResult.unreadable(rom.code().toLowerCase(Locale.ROOT) + "_private");
    }

    private static OpProbeResult probeBackgroundPopup(Context context,
                                                      AppOpsManager localAppOps,
                                                      ShizukuAppOpsBridge shizukuBridge,
                                                      DiscoveredOemOps oemOps,
                                                      RomProfile rom,
                                                      int uid,
                                                      String pkg,
                                                      PermStatus overlayStatus,
                                                      boolean declaresOverlay) {
        if (rom == RomProfile.XIAOMI_HYPEROS) {
            OpProbeResult mi = queryOpByCode(
                    localAppOps, shizukuBridge, XIAOMI_OP_BACKGROUND_START_ACTIVITY, "miui_op#10021", uid, pkg);
            if (mi.readable) return mi;
        }
        if (rom == RomProfile.VIVO_ORIGINOS) {
            PermStatus vivo = queryVivoProvider(context, VIVO_BG_START_URI, pkg);
            if (vivo != PermStatus.UNREADABLE) {
                return new OpProbeResult(vivo, "vivo_provider", true);
            }
        }
        String[] bgOpStrings = new String[]{
                "oplus:background_start_activity",
                "oppo:background_start_activity",
                "coloros:background_start_activity",
                "oplus:start_bg_activity",
                "android:background_start_activity"
        };
        for (int i = 0; i < bgOpStrings.length; i++) {
            OpProbeResult res = queryOpByStringOnly(localAppOps, bgOpStrings[i], uid, pkg);
            if (res.readable) return res;
        }
        if (oemOps != null && !oemOps.bgStartOps.isEmpty()) {
            for (Map.Entry<Integer, String> entry : oemOps.bgStartOps.entrySet()) {
                OpProbeResult res = queryOpByCode(
                        localAppOps, shizukuBridge, entry.getKey().intValue(),
                        "oem_op#" + entry.getKey() + "(" + entry.getValue() + ")", uid, pkg);
                if (res.readable) return res;
            }
        }
        if (!rom.hasDedicatedLockAndBgPopupSwitches()) {
            // On stock Android & Samsung One UI, SYSTEM_ALERT_WINDOW is the standard BAL exemption
            if (overlayStatus == PermStatus.ALLOWED || overlayStatus == PermStatus.DENIED) {
                return new OpProbeResult(overlayStatus, "android_saw_bal", true);
            }
            if (!declaresOverlay) {
                return new OpProbeResult(PermStatus.NOT_APPLICABLE, "aosp_no_separate_op", true);
            }
        }
        return OpProbeResult.unreadable(rom.code().toLowerCase(Locale.ROOT) + "_private");
    }

    private static PermStatus queryVivoProvider(Context context, String uriString, String pkg) {
        if (context == null || pkg == null || pkg.isEmpty()) return PermStatus.UNREADABLE;
        Cursor cursor = null;
        try {
            cursor = context.getContentResolver().query(
                    Uri.parse(uriString),
                    null,
                    "pkgname = ?",
                    new String[]{pkg},
                    null);
            if (cursor != null && cursor.moveToFirst()) {
                int col = cursor.getColumnIndex("currentstate");
                if (col >= 0) {
                    int state = cursor.getInt(col);
                    return state == 0 ? PermStatus.ALLOWED : PermStatus.DENIED;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (cursor != null) {
                try { cursor.close(); } catch (Throwable ignored) {}
            }
        }
        return PermStatus.UNREADABLE;
    }

    private static OpProbeResult queryOpByNameOrCode(AppOpsManager localAppOps,
                                                     ShizukuAppOpsBridge shizukuBridge,
                                                     String opStr,
                                                     int fallbackCode,
                                                     int uid,
                                                     String pkg) {
        if (uid < 0 || pkg == null || pkg.isEmpty()) return OpProbeResult.unreadable("no_uid");
        if (shizukuBridge != null && fallbackCode >= 0) {
            Integer mode = shizukuBridge.checkOperation(fallbackCode, uid, pkg);
            if (mode != null) {
                return new OpProbeResult(
                        PermStatus.fromAppOpsMode(mode.intValue()),
                        "shizuku_op#" + fallbackCode,
                        true);
            }
        }
        OpProbeResult byStr = queryOpByStringOnly(localAppOps, opStr, uid, pkg);
        if (byStr.readable) return byStr;
        if (fallbackCode >= 0) {
            return queryOpByCode(localAppOps, null, fallbackCode, "appops_op#" + fallbackCode, uid, pkg);
        }
        return OpProbeResult.unreadable("unreadable");
    }

    @SuppressWarnings("deprecation")
    private static OpProbeResult queryOpByStringOnly(AppOpsManager localAppOps,
                                                     String opStr,
                                                     int uid,
                                                     String pkg) {
        if (localAppOps == null || opStr == null || opStr.isEmpty() || uid < 0) {
            return OpProbeResult.unreadable("no_appops");
        }
        try {
            int mode = Build.VERSION.SDK_INT >= 29
                    ? localAppOps.unsafeCheckOpNoThrow(opStr, uid, pkg)
                    : localAppOps.checkOpNoThrow(opStr, uid, pkg);
            return new OpProbeResult(PermStatus.fromAppOpsMode(mode), opStr, true);
        } catch (Throwable ignored) {
            return OpProbeResult.unreadable("unsupported:" + opStr);
        }
    }

    private static OpProbeResult queryOpByCode(AppOpsManager localAppOps,
                                               ShizukuAppOpsBridge shizukuBridge,
                                               int opCode,
                                               String sourceLabel,
                                               int uid,
                                               String pkg) {
        if (uid < 0 || pkg == null || pkg.isEmpty()) return OpProbeResult.unreadable("no_uid");
        if (shizukuBridge != null) {
            Integer mode = shizukuBridge.checkOperation(opCode, uid, pkg);
            if (mode != null) {
                return new OpProbeResult(
                        PermStatus.fromAppOpsMode(mode.intValue()),
                        "shizuku_" + sourceLabel,
                        true);
            }
        }
        if (localAppOps != null) {
            try {
                Method m = AppOpsManager.class.getMethod("checkOpNoThrow", int.class, int.class, String.class);
                Object raw = m.invoke(localAppOps, Integer.valueOf(opCode), Integer.valueOf(uid), pkg);
                if (raw instanceof Integer) {
                    return new OpProbeResult(
                            PermStatus.fromAppOpsMode(((Integer) raw).intValue()),
                            sourceLabel,
                            true);
                }
            } catch (Throwable ignored) {
            }
        }
        return OpProbeResult.unreadable("unreadable:" + sourceLabel);
    }

    private static List<String> collectRestrictedOps(AppOpsManager localAppOps,
                                                     ShizukuAppOpsBridge shizukuBridge,
                                                     DiscoveredOemOps oemOps,
                                                     int uid,
                                                     String pkg) {
        if (uid < 0 || pkg == null || pkg.isEmpty()) return Collections.emptyList();
        List<String> restricted = new ArrayList<String>();
        Map<Integer, String> candidates = new LinkedHashMap<Integer, String>();
        candidates.put(Integer.valueOf(AOSP_OP_SYSTEM_ALERT_WINDOW), "SYSTEM_ALERT_WINDOW");
        candidates.put(Integer.valueOf(AOSP_OP_RUN_IN_BACKGROUND), "RUN_IN_BACKGROUND");
        candidates.put(Integer.valueOf(AOSP_OP_PICTURE_IN_PICTURE), "PICTURE_IN_PICTURE");
        candidates.put(Integer.valueOf(AOSP_OP_RUN_ANY_IN_BACKGROUND), "RUN_ANY_IN_BACKGROUND");
        candidates.put(Integer.valueOf(AOSP_OP_START_FOREGROUND), "START_FOREGROUND");
        if (oemOps != null) {
            candidates.putAll(oemOps.allInterestingOps);
        }

        // First try Shizuku getOpsForPackage to catch any undocumented OEM op code >= 90 in non-allowed state
        if (shizukuBridge != null) {
            Map<Integer, Integer> packageOps = shizukuBridge.queryNonAllowedPackageOps(uid, pkg);
            for (Map.Entry<Integer, Integer> e : packageOps.entrySet()) {
                int code = e.getKey().intValue();
                int mode = e.getValue().intValue();
                if (!isRelevantForensicOpCode(code, candidates)) continue;
                String name = candidates.containsKey(e.getKey())
                        ? candidates.get(e.getKey())
                        : resolveOpNameSafe(code);
                restricted.add("op#" + code + "(" + name + ")=" + modeCodeLabel(mode));
                if (restricted.size() >= MAX_REPORTED_RESTRICTED_OPS) return restricted;
            }
            if (!packageOps.isEmpty()) return restricted;
        }

        for (Map.Entry<Integer, String> entry : candidates.entrySet()) {
            OpProbeResult probe = queryOpByCode(
                    localAppOps, shizukuBridge, entry.getKey().intValue(),
                    entry.getValue(), uid, pkg);
            if (probe.readable && probe.status.isExplicitlyBlocked()) {
                restricted.add("op#" + entry.getKey() + "(" + entry.getValue() + ")=" + probe.status.name());
                if (restricted.size() >= MAX_REPORTED_RESTRICTED_OPS) break;
            }
        }
        return restricted;
    }

    private static boolean isRelevantForensicOpCode(int code, Map<Integer, String> candidates) {
        if (candidates.containsKey(Integer.valueOf(code))) return true;
        // Standard privacy runtime ops (contacts/sms/camera/audio/calendar in 0..89) are unrelated to jump;
        // OEM custom window/startup/lockscreen ops always live at >= 90 or >= 10000.
        return code >= 90;
    }

    private static String modeCodeLabel(int mode) {
        if (mode == AppOpsManager.MODE_IGNORED) return "IGNORED(1)";
        if (mode == AppOpsManager.MODE_ERRORED) return "ERRORED(2)";
        if (mode == AppOpsManager.MODE_FOREGROUND) return "FOREGROUND(4)";
        return "MODE(" + mode + ")";
    }

    static List<Integer> collectRepairableOemOpCodes(RomProfile rom, boolean isHost) {
        DiscoveredOemOps ops = discoverOemOpsOnce();
        if (ops == null) return Collections.emptyList();
        List<Integer> codes = new ArrayList<Integer>();
        boolean allowLockSwitch = isHost || rom != RomProfile.COLOROS;
        if (allowLockSwitch) {
            for (Integer code : ops.lockscreenOps.keySet()) {
                if (code != null && !codes.contains(code)) {
                    codes.add(code);
                }
            }
        }
        for (Integer code : ops.bgStartOps.keySet()) {
            if (code != null && !codes.contains(code)) {
                codes.add(code);
            }
        }
        return codes;
    }

    private static DiscoveredOemOps discoverOemOpsOnce() {
        DiscoveredOemOps existing = cachedOemOps;
        if (existing != null) return existing;
        Map<Integer, String> lockOps = new LinkedHashMap<Integer, String>();
        Map<Integer, String> bgOps = new LinkedHashMap<Integer, String>();
        Map<Integer, String> interesting = new LinkedHashMap<Integer, String>();
        try {
            // 1. Inspect static OP_* integer fields on AppOpsManager (catches OEM SDK extensions)
            Field[] fields = AppOpsManager.class.getDeclaredFields();
            for (int i = 0; i < fields.length; i++) {
                Field f = fields[i];
                if (f.getType() != int.class) continue;
                String name = f.getName();
                if (!name.startsWith("OP_")) continue;
                f.setAccessible(true);
                int code = f.getInt(null);
                if (code < 0) continue;
                classifyDiscoveredOp(code, name, lockOps, bgOps, interesting);
            }
        } catch (Throwable ignored) {
        }
        try {
            // 2. Probe AppOpsManager.opToName(int) across standard extension range (90..199) & OEM range (10000..10060)
            Method opToName = AppOpsManager.class.getMethod("opToName", int.class);
            int[][] ranges = new int[][]{{90, 199}, {10000, 10060}};
            for (int r = 0; r < ranges.length; r++) {
                for (int code = ranges[r][0]; code <= ranges[r][1]; code++) {
                    try {
                        Object raw = opToName.invoke(null, Integer.valueOf(code));
                        if (!(raw instanceof String)) continue;
                        String name = ((String) raw).trim();
                        if (name.isEmpty() || name.startsWith("Unknown(")) continue;
                        classifyDiscoveredOp(code, name, lockOps, bgOps, interesting);
                    } catch (Throwable ignoredInner) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        DiscoveredOemOps built = new DiscoveredOemOps(lockOps, bgOps, interesting);
        cachedOemOps = built;
        return built;
    }

    static void classifyDiscoveredOp(int code,
                                     String rawName,
                                     Map<Integer, String> lockOps,
                                     Map<Integer, String> bgOps,
                                     Map<Integer, String> interesting) {
        if (rawName == null || rawName.trim().isEmpty()) return;
        String upper = rawName.trim().toUpperCase(Locale.ROOT);
        Integer key = Integer.valueOf(code);
        boolean isLock = upper.contains("SHOW_WHEN_LOCKED")
                || upper.contains("LOCK_SCREEN")
                || upper.contains("LOCKSCREEN");
        boolean isBgPopup = upper.contains("BACKGROUND_START_ACTIVITY")
                || upper.contains("BG_START")
                || upper.contains("START_BG")
                || upper.contains("POPUP_WINDOW")
                || upper.contains("FLOAT_WINDOW");
        boolean isStartupOrFg = upper.contains("AUTO_START")
                || upper.contains("AUTOSTART")
                || upper.contains("ASSOCIATE_START")
                || upper.contains("FULL_SCREEN_INTENT")
                || upper.contains("SYSTEM_ALERT_WINDOW")
                || upper.contains("RUN_IN_BACKGROUND")
                || upper.contains("RUN_ANY_IN_BACKGROUND");
        if (isLock) {
            lockOps.put(key, rawName.trim());
            interesting.put(key, rawName.trim());
        }
        if (isBgPopup) {
            bgOps.put(key, rawName.trim());
            interesting.put(key, rawName.trim());
        }
        if (isStartupOrFg) {
            interesting.put(key, rawName.trim());
        }
    }

    private static String resolveOpNameSafe(int code) {
        try {
            Method opToName = AppOpsManager.class.getMethod("opToName", int.class);
            Object raw = opToName.invoke(null, Integer.valueOf(code));
            if (raw instanceof String && !((String) raw).trim().isEmpty()) {
                return ((String) raw).trim();
            }
        } catch (Throwable ignored) {
        }
        return "UNKNOWN";
    }

    private static boolean containsPermission(String[] perms, String target) {
        if (perms == null || target == null) return false;
        for (int i = 0; i < perms.length; i++) {
            if (target.equals(perms[i])) return true;
        }
        return false;
    }

    /** Formats zero-PII multi-ROM &amp; Android OS jump permission lines for the diagnostic bundle. */
    static String formatDiagnosticLines(AuditReport report) {
        if (report == null || report.system() == null) return "";
        StringBuilder out = new StringBuilder();
        SystemValidation sys = report.system();
        out.append("锁屏跳转系统校验: Android=").append(FeedbackDiagnosticProbes.sanitizeDiagnosticText(sys.release()))
                .append("(API ").append(sys.sdkInt()).append(')')
                .append(" | ROM=").append(FeedbackDiagnosticProbes.sanitizeDiagnosticText(sys.romProfile().displayName()))
                .append('[').append(sys.romProfile().code()).append(']')
                .append(" | 临时屏系统支持=").append(sys.virtualDisplaySupported())
                .append("(API16首跑已验=").append(sys.removalVerified())
                .append("/回收受限=").append(sys.cleanupBlocked()).append(')')
                .append(" | 容器受限=").append(sys.harmonyNextContainer())
                .append(" | AppOps探针=").append(FeedbackDiagnosticProbes.sanitizeDiagnosticText(sys.probeChannel()))
                .append('\n');

        if (report.host() != null) {
            appendSubjectDiagnosticLine(out, "口袋车控", report.host());
        }
        if (report.target() != null && !report.target().packageName().isEmpty()) {
            String label = FeedbackDiagnosticProbes.sanitizeDiagnosticText(report.target().appName())
                    + " " + FeedbackDiagnosticProbes.sanitizeDiagnosticText(report.target().packageName());
            appendSubjectDiagnosticLine(out, label, report.target());
        }
        return out.toString();
    }

    private static void appendSubjectDiagnosticLine(StringBuilder out, String title, SubjectPermAudit s) {
        out.append("锁屏与后台弹出权限(").append(title).append("): ");
        if (!s.installed()) {
            out.append("已安装=false\n");
            return;
        }
        out.append("锁屏显示=").append(s.lockscreenDisplay().name())
                .append('(').append(FeedbackDiagnosticProbes.sanitizeDiagnosticText(s.lockscreenSource())).append(')')
                .append(" | 后台弹出界面=").append(s.backgroundPopup().name())
                .append('(').append(FeedbackDiagnosticProbes.sanitizeDiagnosticText(s.backgroundPopupSource())).append(')')
                .append(" | 悬浮窗(SAW)=").append(s.overlay().name());
        if (!s.hostApp()) {
            out.append("(声明=").append(s.declaresOverlay()).append(')');
        } else if (s.fullScreenIntent() != PermStatus.NOT_APPLICABLE) {
            out.append(" | 全屏锁屏通知(FSI)=").append(s.fullScreenIntent().name());
        }
        out.append(" | 电池无限制=").append(s.batteryUnrestricted())
                .append(" | 后台AppOp(RUN_BG/ANY)=").append(s.runInBackgroundOp().name())
                .append('/').append(s.runAnyInBackgroundOp().name());
        if (s.hostApp()) {
            out.append(" | 系统后台受限=").append(s.osBackgroundRestricted())
                    .append(" | 通知开启=").append(s.notificationsEnabled());
        } else {
            out.append(" | 启用=").append(s.appEnabled())
                    .append(" | 强行停止态=").append(s.forceStopped());
        }
        out.append(" | 受限AppOps=");
        if (s.restrictedOps().isEmpty()) {
            out.append("无");
        } else {
            out.append('[').append(FeedbackDiagnosticProbes.sanitizeDiagnosticText(
                    String.join(", ", s.restrictedOps()))).append(']');
        }
        out.append('\n');
    }

    private static SubjectPermAudit inspectSingleSubjectAfterHeal(Context context,
                                                                  RomProfile rom,
                                                                  String pkg,
                                                                  String safeName,
                                                                  boolean isHost) {
        if (context == null) return null;
        AppOpsManager localAppOps = null;
        try {
            localAppOps = context.getSystemService(AppOpsManager.class);
        } catch (Throwable ignored) {
        }
        ShizukuAppOpsBridge bridge = ShizukuPermissionHealer.isShizukuReady()
                ? ShizukuAppOpsBridge.tryConnect() : null;
        return inspectSubject(context, localAppOps, bridge, discoverOemOpsOnce(), rom, pkg, safeName, isHost);
    }

    /** Opens permission settings for 口袋车控 tailored to the active Android / OEM ROM. */
    static void openHostJumpPermissionSettings(Activity activity, Consumer<String> toast) {
        if (activity == null) return;
        openSubjectJumpPermissionSettings(
                activity, activity.getPackageName(), "口袋车控", true, currentRomProfile(), toast);
    }

    /** Opens permission settings for the target official OEM car app tailored to the active ROM. */
    static void openTargetJumpPermissionSettings(Activity activity,
                                                 String packageName,
                                                 String appName,
                                                 Consumer<String> toast) {
        if (activity == null) return;
        openSubjectJumpPermissionSettings(
                activity, packageName, appName, false, currentRomProfile(), toast);
    }

    static void openSubjectJumpPermissionSettings(Activity activity,
                                                  String packageName,
                                                  String appName,
                                                  boolean isHost,
                                                  RomProfile rom,
                                                  Consumer<String> toast) {
        if (activity == null) return;
        Consumer<String> safeToast = toast == null ? msg -> {} : toast;
        RomProfile profile = rom == null ? RomProfile.STOCK_ANDROID : rom;
        String safeName = (appName == null || appName.trim().isEmpty())
                ? (isHost ? "口袋车控" : "官方车控 App") : appName.trim();
        String pkg = (packageName == null || packageName.trim().isEmpty())
                ? (isHost ? activity.getPackageName() : "") : packageName.trim();

        if (pkg.isEmpty()) {
            safeToast.accept("请先在品牌中心选择目标车企品牌");
            return;
        }

        // 0. Shizuku 2.0 (F2): If Shizuku is active, execute one-tap L2/L1 auto-heal first
        if (ShizukuPermissionHealer.isShizukuReady()) {
            ShizukuPermissionHealer.HealOutcome outcome =
                    ShizukuPermissionHealer.healSubjectPermissions(activity, pkg, safeName, isHost, profile);
            SubjectPermAudit postAudit = inspectSingleSubjectAfterHeal(activity, profile, pkg, safeName, isHost);
            boolean stillBlocked = postAudit == null || postAudit.hasConfirmedBlocker();
            boolean needsManualVendor = postAudit != null && postAudit.hasUnreadableVendorSwitches(profile);
            String feedback = ShizukuPermissionHealer.summarizeHealFeedback(
                    safeName, isHost, outcome, stillBlocked, needsManualVendor);
            if (outcome.repairedAnything() && !stillBlocked && !needsManualVendor) {
                safeToast.accept(feedback);
                return;
            }
            if (outcome.colorOsFirewallBlocked()) {
                safeToast.accept(feedback);
                return;
            }
            if (!feedback.isEmpty()) {
                safeToast.accept(feedback);
            }
        }

        // 1. Xiaomi HyperOS / MIUI supports direct per-package APP_PERM_EDITOR jump for any package
        if (profile == RomProfile.XIAOMI_HYPEROS) {
            VendorKeepAlive.openXiaomiPermissionsEditorForPackage(activity, pkg, safeName, safeToast);
            safeToast.accept("请在「" + safeName + "」权限页开启「锁屏显示」「后台弹出界面」与「后台自启动」，并将省电设为无限制");
            return;
        }

        // 2. ColorOS (OPPO / OnePlus / Realme): try per-package permission manager or Application Details
        if (profile == RomProfile.COLOROS) {
            String permToast = isHost
                    ? ("请在「" + safeName + "」权限管理中开启「锁屏显示」与「后台弹出界面」，并保持耗电管理完全允许后台行为")
                    : ("请在「" + safeName + "」权限管理开启「后台弹出界面」（无「锁屏显示」开关属正常现象），并在耗电管理开启「完全允许后台行为」与自启动");
            if (tryOpenColorOsPackagePermissionPage(activity, pkg)) {
                safeToast.accept(permToast);
                return;
            }
            VendorKeepAlive.openPackageApplicationDetails(activity, pkg, safeName, safeToast);
            safeToast.accept(isHost
                    ? "ColorOS 请点「权限管理 → 开启锁屏显示、后台弹出界面」，并在「耗电管理」允许后台行为与自启动"
                    : ("ColorOS 请点「权限管理 → 开启后台弹出界面」（" + safeName + "无锁屏显示开关属正常），并在「耗电管理」允许后台行为与自启动"));
            return;
        }

        // 3. Vivo OriginOS / FuntouchOS
        if (profile == RomProfile.VIVO_ORIGINOS) {
            VendorKeepAlive.openPackageApplicationDetails(activity, pkg, safeName, safeToast);
            safeToast.accept("请在「权限 → 开启锁屏显示、后台弹出界面、自启动」，并在电池中允许「" + safeName + "」后台高耗电");
            return;
        }

        // 4. Honor MagicOS / Huawei HarmonyOS / EMUI / Meizu Flyme
        if (profile == RomProfile.HONOR_MAGICOS || profile == RomProfile.HUAWEI_EMUI || profile == RomProfile.MEIZU_FLYME) {
            if (isHost && !ForegroundLaunchPolicy.canDrawOverlays(activity)) {
                ForegroundLaunchPolicy.openOverlayPermissionSettings(activity, safeToast);
                safeToast.accept("请先开启「" + safeName + "」悬浮窗，随后在应用信息/手机管家开启锁屏显示、自启动与关联启动");
                return;
            }
            VendorKeepAlive.openPackageApplicationDetails(activity, pkg, safeName, safeToast);
            safeToast.accept("请在「" + safeName + "」权限中开启悬浮窗/锁屏显示/后台弹窗，并在应用启动管理手动允许自启动与关联启动");
            return;
        }

        // 5. Stock Android / Samsung One UI: overlay permission for host if missing, else app details
        if (isHost && !ForegroundLaunchPolicy.canDrawOverlays(activity)) {
            ForegroundLaunchPolicy.openOverlayPermissionSettings(activity, safeToast);
            safeToast.accept("请开启「" + safeName + "」显示在其他应用上层（悬浮窗），并将电池设为无限制");
            return;
        }
        VendorKeepAlive.openPackageApplicationDetails(activity, pkg, safeName, safeToast);
        safeToast.accept("请在「" + safeName + "」设置中开启悬浮窗（出现在顶部）并将电池用量设为「无限制/不受限制」");
    }

    private static boolean tryOpenColorOsPackagePermissionPage(Activity activity, String pkg) {
        String[][] candidates = new String[][]{
                {"com.oplus.securitypermission", "com.oplus.securitypermission.permission.ui.ManageAppPermissionActivity"},
                {"com.oplus.safecenter", "com.oplus.safecenter.permission.PermissionAppDetailActivity"},
                {"com.coloros.safecenter", "com.coloros.safecenter.permission.PermissionAppDetailActivity"}
        };
        for (int i = 0; i < candidates.length; i++) {
            try {
                Intent intent = new Intent()
                        .setComponent(new ComponentName(candidates[i][0], candidates[i][1]))
                        .putExtra("packageName", pkg)
                        .putExtra("android.intent.extra.PACKAGE_NAME", pkg)
                        .putExtra("pkg_name", pkg);
                activity.startActivity(intent);
                return true;
            } catch (ActivityNotFoundException | SecurityException ignored) {
            } catch (RuntimeException ignored) {
            }
        }
        return false;
    }

    /**
     * Lightweight, zero-process-spawn reflective wrapper over Shizuku-wrapped {@code IAppOpsService}
     * (runs as ADB Shell UID 2000 in &lt; 1ms when Shizuku is already authorized, allowing cross-UID
     * AppOps verification for the target car app without root or shell subprocesses).
     */
    private static final class ShizukuAppOpsBridge {
        private final Object service;
        private final Method checkOperationMethod;
        private final Method getOpsForPackageMethod;

        private ShizukuAppOpsBridge(Object service,
                                    Method checkOperationMethod,
                                    Method getOpsForPackageMethod) {
            this.service = service;
            this.checkOperationMethod = checkOperationMethod;
            this.getOpsForPackageMethod = getOpsForPackageMethod;
        }

        static ShizukuAppOpsBridge tryConnect() {
            try {
                IBinder raw = SystemServiceHelper.getSystemService(Context.APP_OPS_SERVICE);
                if (raw == null) return null;
                IBinder wrapped = new ShizukuBinderWrapper(raw);
                Class<?> stubCls = Class.forName("com.android.internal.app.IAppOpsService$Stub");
                Method asInterface = stubCls.getMethod("asInterface", IBinder.class);
                Object svc = asInterface.invoke(null, wrapped);
                if (svc == null) return null;
                Class<?> iface = Class.forName("com.android.internal.app.IAppOpsService");
                Method checkOp = iface.getMethod("checkOperation", int.class, int.class, String.class);
                Method getOps = null;
                try {
                    getOps = iface.getMethod("getOpsForPackage", int.class, String.class, int[].class);
                } catch (Throwable ignored) {
                }
                return new ShizukuAppOpsBridge(svc, checkOp, getOps);
            } catch (Throwable ignored) {
                return null;
            }
        }

        Integer checkOperation(int code, int uid, String packageName) {
            try {
                Object res = checkOperationMethod.invoke(
                        service, Integer.valueOf(code), Integer.valueOf(uid), packageName);
                return (res instanceof Integer) ? (Integer) res : null;
            } catch (Throwable ignored) {
                return null;
            }
        }

        Map<Integer, Integer> queryNonAllowedPackageOps(int uid, String packageName) {
            Map<Integer, Integer> out = new LinkedHashMap<Integer, Integer>();
            if (getOpsForPackageMethod == null) return out;
            try {
                Object pkgOpsList = getOpsForPackageMethod.invoke(
                        service, Integer.valueOf(uid), packageName, null);
                if (!(pkgOpsList instanceof List<?>)) return out;
                List<?> list = (List<?>) pkgOpsList;
                for (int i = 0; i < list.size(); i++) {
                    Object pkgOps = list.get(i);
                    if (pkgOps == null) continue;
                    Method getOps = pkgOps.getClass().getMethod("getOps");
                    Object opsObj = getOps.invoke(pkgOps);
                    if (!(opsObj instanceof List<?>)) continue;
                    List<?> entries = (List<?>) opsObj;
                    for (int j = 0; j < entries.size(); j++) {
                        Object opEntry = entries.get(j);
                        if (opEntry == null) continue;
                        int op = ((Integer) opEntry.getClass().getMethod("getOp").invoke(opEntry)).intValue();
                        int mode = ((Integer) opEntry.getClass().getMethod("getMode").invoke(opEntry)).intValue();
                        if (mode != AppOpsManager.MODE_ALLOWED && mode != AppOpsManager.MODE_DEFAULT) {
                            out.put(Integer.valueOf(op), Integer.valueOf(mode));
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            return out;
        }
    }
}
