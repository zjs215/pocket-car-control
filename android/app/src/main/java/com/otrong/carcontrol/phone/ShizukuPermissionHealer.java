package com.otrong.carcontrol.phone;

import android.app.AppOpsManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuBinderWrapper;
import rikka.shizuku.SystemServiceHelper;

/**
 * Shizuku 2.0 (F2) two-tier permission auto-healer and append-only service guardian:
 * <ul>
 *   <li><b>L2 Instant Binder / Shell Repair</b>: When Shizuku (UID 2000) is active, repairs
 *       {@code RUN_IN_BACKGROUND}, {@code RUN_ANY_IN_BACKGROUND}, {@code START_FOREGROUND},
 *       {@code SYSTEM_ALERT_WINDOW} (when declared), Xiaomi {@code 10020/10021}, discovered OEM
 *       lockscreen/background-popup AppOps, Doze battery-optimization whitelist
 *       ({@code IDeviceIdleController} / {@code cmd deviceidle whitelist}), and standby bucket
 *       without permanent daemon processes, and grants L1 {@code WRITE_SECURE_SETTINGS}.</li>
 *   <li><b>L1 Persistent Normalized Append-Only Guardian</b>: Once {@code WRITE_SECURE_SETTINGS}
 *       is granted, heals revoked {@code enabled_notification_listeners} or
 *       {@code enabled_accessibility_services} entries even after reboot when Shizuku is offline,
 *       normalizing {@code pkg/.ShortClass} vs {@code pkg/full.Class} forms to avoid ColorOS
 *       observer rewrite loops and never overwriting third-party entries.</li>
 * </ul>
 */
final class ShizukuPermissionHealer {
    static final String PERM_WRITE_SECURE_SETTINGS = "android.permission.WRITE_SECURE_SETTINGS";
    static final String SECURE_ENABLED_NOTIFICATION_LISTENERS = "enabled_notification_listeners";
    static final String SECURE_ENABLED_ACCESSIBILITY_SERVICES = "enabled_accessibility_services";
    static final int AOSP_OP_GET_USAGE_STATS = 43;
    static final int XIAOMI_OP_AUTO_START = 10008;
    static final int STANDBY_BUCKET_ACTIVE = 10;

    static final String COLOROS_ADB_FIREWALL_GUIDANCE =
            "检测到 ColorOS 拦截了 ADB 权限修改：请前往「设置 → 开发者选项」开启「禁止权限监控」（或关闭底部「系统优化」）后重试一键修复";

    private static final long SHELL_CMD_TIMEOUT_MS = 2_500L;
    private static final long L1_HEAL_COOLDOWN_MS = 30_000L;
    private static volatile long lastNotificationHealElapsedMs = -1L;

    /** Structured outcome of a one-tap Shizuku subject permission repair pass. */
    static final class HealOutcome {
        private final boolean attempted;
        private final boolean colorOsFirewallBlocked;
        private final boolean batteryWhitelisted;
        private final boolean l1SecureSettingsGranted;
        private final List<String> repairedItems;
        private final String diagnosticMessage;

        HealOutcome(boolean attempted,
                    boolean colorOsFirewallBlocked,
                    boolean batteryWhitelisted,
                    boolean l1SecureSettingsGranted,
                    List<String> repairedItems,
                    String diagnosticMessage) {
            this.attempted = attempted;
            this.colorOsFirewallBlocked = colorOsFirewallBlocked;
            this.batteryWhitelisted = batteryWhitelisted;
            this.l1SecureSettingsGranted = l1SecureSettingsGranted;
            this.repairedItems = repairedItems == null
                    ? Collections.<String>emptyList()
                    : Collections.unmodifiableList(new ArrayList<String>(repairedItems));
            this.diagnosticMessage = diagnosticMessage == null ? "" : diagnosticMessage.trim();
        }

        boolean attempted() { return attempted; }
        boolean colorOsFirewallBlocked() { return colorOsFirewallBlocked; }
        boolean batteryWhitelisted() { return batteryWhitelisted; }
        boolean l1SecureSettingsGranted() { return l1SecureSettingsGranted; }
        List<String> repairedItems() { return repairedItems; }
        String diagnosticMessage() { return diagnosticMessage; }

        boolean repairedAnything() {
            return !repairedItems.isEmpty() || batteryWhitelisted || l1SecureSettingsGranted;
        }
    }

    private ShizukuPermissionHealer() {}

    static boolean isShizukuReady() {
        try {
            return Shizuku.pingBinder()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean hasWriteSecureSettings(Context context) {
        if (context == null) return false;
        try {
            return context.checkSelfPermission(PERM_WRITE_SECURE_SETTINGS)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Canonicalizes a {@code ComponentName}-style {@code pkg/cls} token so both
     * {@code com.example/.MyService} and {@code com.example/com.example.MyService} map to
     * {@code com.example/com.example.MyService}. Returns {@code ""} for malformed entries.
     */
    static String canonicalizeComponentToken(String rawToken) {
        if (rawToken == null) return "";
        String trimmed = rawToken.trim();
        int slash = trimmed.indexOf('/');
        if (slash <= 0 || slash >= trimmed.length() - 1) return "";
        String pkg = trimmed.substring(0, slash).trim();
        String cls = trimmed.substring(slash + 1).trim();
        if (pkg.isEmpty() || cls.isEmpty()) return "";
        if (cls.charAt(0) == '.') {
            cls = pkg + cls;
        }
        return pkg + "/" + cls;
    }

    /**
     * Pure append-only normalizer for {@code enabled_accessibility_services} and
     * {@code enabled_notification_listeners}.
     *
     * <p>Returns {@code null} when the target component is already present in either short
     * ({@code pkg/.Cls}) or full ({@code pkg/pkg.Cls}) notation so callers perform <b>zero</b>
     * redundant {@code Settings.Secure.putString} writes (preventing ColorOS settings-observer
     * infinite rewrite loops). Preserves all third-party entries verbatim when appending.
     */
    static String buildNormalizedAppendValue(String currentRaw,
                                             String targetPackage,
                                             String targetFullClassName) {
        String canonicalTarget = canonicalizeComponentToken(
                (targetPackage == null ? "" : targetPackage.trim())
                        + "/"
                        + (targetFullClassName == null ? "" : targetFullClassName.trim()));
        if (canonicalTarget.isEmpty()) return null;

        List<String> preservedTokens = new ArrayList<String>();
        if (currentRaw != null && !currentRaw.trim().isEmpty()) {
            String[] parts = currentRaw.split(":");
            for (int i = 0; i < parts.length; i++) {
                String token = parts[i] == null ? "" : parts[i].trim();
                if (token.isEmpty()) continue;
                String canonicalExisting = canonicalizeComponentToken(token);
                if (canonicalTarget.equals(canonicalExisting)) {
                    return null;
                }
                preservedTokens.add(token);
            }
        }
        preservedTokens.add(canonicalTarget);
        return String.join(":", preservedTokens);
    }

    /**
     * Detects ColorOS / OPlus developer-options ADB permission monitoring interception
     * ({@code "The permission of ADB is limited"} / {@code OPPO_COMPONENT_SAFE}) from Binder
     * exceptions or shell stderr lines.
     */
    static boolean isColorOsAdbPermissionLimited(String rawMessage) {
        if (rawMessage == null || rawMessage.trim().isEmpty()) return false;
        String lower = rawMessage.toLowerCase(Locale.ROOT);
        return lower.contains("permission of adb is limited")
                || lower.contains("oppo_component_safe")
                || lower.contains("oplus_component_safe")
                || lower.contains("coloros permission monitor")
                || (lower.contains("securityexception") && lower.contains("disallow") && lower.contains("adb"));
    }

    static boolean isColorOsAdbPermissionLimited(Throwable error) {
        Throwable cursor = error;
        int depth = 0;
        while (cursor != null && depth < 6) {
            if (isColorOsAdbPermissionLimited(cursor.getMessage())) {
                return true;
            }
            cursor = cursor.getCause();
            depth++;
        }
        return false;
    }

    /**
     * Summarizes user-facing toast feedback after running {@link #healSubjectPermissions}.
     */
    static String summarizeHealFeedback(String appName,
                                        boolean isHost,
                                        HealOutcome outcome,
                                        boolean stillHasBlocker,
                                        boolean needsManualVendorConfirm) {
        String safeName = (appName == null || appName.trim().isEmpty())
                ? (isHost ? "口袋车控" : "官方车控 App") : appName.trim();
        if (outcome == null || !outcome.attempted()) return "";
        if (outcome.colorOsFirewallBlocked() && !outcome.repairedAnything()) {
            return COLOROS_ADB_FIREWALL_GUIDANCE;
        }
        if (outcome.repairedAnything()) {
            String joined = outcome.repairedItems().isEmpty()
                    ? "后台与省电权限"
                    : String.join("、", outcome.repairedItems());
            if (!stillHasBlocker && !needsManualVendorConfirm) {
                return "已通过 Shizuku 一键修复「" + safeName + "」：" + joined;
            }
            if (outcome.colorOsFirewallBlocked()) {
                return "已修复「" + safeName + "」(" + joined + ")；部分项被拦截：" + COLOROS_ADB_FIREWALL_GUIDANCE;
            }
            return "已通过 Shizuku 自动修复「" + safeName + "」(" + joined + ")，请继续核对厂商私有自启动/后台弹窗开关";
        }
        if (outcome.colorOsFirewallBlocked()) {
            return COLOROS_ADB_FIREWALL_GUIDANCE;
        }
        return "";
    }

    /**
     * Attempts L1 ({@code WRITE_SECURE_SETTINGS}) or L2 (Shizuku {@code cmd notification allow_listener})
     * append-only healing for {@link com.garage.bandcontrol.MiHomeNotificationListener} when the
     * user's configuration actively requires notification listener access.
     */
    static boolean tryHealNotificationListenerAccess(GarageApp app) {
        if (app == null || !app.needsNotificationListener()) return false;
        long now = android.os.SystemClock.elapsedRealtime();
        long prev = lastNotificationHealElapsedMs;
        if (prev >= 0L && now - prev < L1_HEAL_COOLDOWN_MS) {
            return false;
        }
        lastNotificationHealElapsedMs = now;

        String pkg = app.getPackageName();
        String listenerCls = com.garage.bandcontrol.MiHomeNotificationListener.class.getName();

        // Tier L1: Direct in-process Settings.Secure append (survives reboot without Shizuku running)
        if (hasWriteSecureSettings(app)) {
            if (appendSecureComponentIfMissing(
                    app.getContentResolver(),
                    SECURE_ENABLED_NOTIFICATION_LISTENERS,
                    pkg,
                    listenerCls)) {
                app.appendEvent("权限自愈", "已通过 L1 持久授权自动恢复通知监听白名单", false);
                return true;
            }
        }

        // Tier L2: Shizuku active — grant L1 WRITE_SECURE_SETTINGS first, then allow_listener
        if (isShizukuReady()) {
            grantWriteSecureSettingsViaShizuku(pkg, new StringBuilder());
            if (hasWriteSecureSettings(app)
                    && appendSecureComponentIfMissing(
                            app.getContentResolver(),
                            SECURE_ENABLED_NOTIFICATION_LISTENERS,
                            pkg,
                            listenerCls)) {
                app.appendEvent("权限自愈", "已通过 Shizuku 激活 L1 并恢复通知监听权限", false);
                return true;
            }
            String component = pkg + "/" + listenerCls;
            ShellResult res = runShizukuShellCommand(
                    new String[]{"cmd", "notification", "allow_listener", component});
            if (res.exitCode == 0 && MiHomeNotificationListener.hasAccess(app)) {
                app.appendEvent("权限自愈", "已通过 Shizuku 自动授权通知监听组件", false);
                return true;
            }
        }
        return false;
    }

    static boolean appendSecureComponentIfMissing(ContentResolver resolver,
                                                  String settingKey,
                                                  String targetPkg,
                                                  String targetFullClass) {
        if (resolver == null || settingKey == null || settingKey.isEmpty()) return false;
        try {
            String current = Settings.Secure.getString(resolver, settingKey);
            String updated = buildNormalizedAppendValue(current, targetPkg, targetFullClass);
            if (updated == null) {
                return false;
            }
            return Settings.Secure.putString(resolver, settingKey, updated);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Executes one-tap L2 + L1 Shizuku permission healing for either 口袋车控 ({@code isHost=true})
     * or the selected official car app ({@code isHost=false}). Never throws on any ROM.
     */
    static HealOutcome healSubjectPermissions(Context context,
                                              String packageName,
                                              String appName,
                                              boolean isHost,
                                              JumpPermissionInspector.RomProfile rom) {
        if (context == null || !isShizukuReady()) {
            return new HealOutcome(false, false, false, false, Collections.<String>emptyList(), "shizuku_not_ready");
        }
        String pkg = (packageName == null || packageName.trim().isEmpty())
                ? (isHost ? context.getPackageName() : "") : packageName.trim();
        if (pkg.isEmpty()) {
            return new HealOutcome(false, false, false, false, Collections.<String>emptyList(), "empty_pkg");
        }

        int uid = isHost ? Process.myUid() : -1;
        boolean declaresOverlay = isHost;
        try {
            PackageManager pm = context.getPackageManager();
            if (pm != null) {
                PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
                if (pi != null) {
                    if (pi.applicationInfo != null) {
                        uid = pi.applicationInfo.uid;
                    }
                    if (!isHost && pi.requestedPermissions != null) {
                        for (int i = 0; i < pi.requestedPermissions.length; i++) {
                            if (android.Manifest.permission.SYSTEM_ALERT_WINDOW.equals(pi.requestedPermissions[i])) {
                                declaresOverlay = true;
                                break;
                            }
                        }
                    }
                }
            }
        } catch (PackageManager.NameNotFoundException notFound) {
            return new HealOutcome(false, false, false, false, Collections.<String>emptyList(), "not_installed");
        } catch (Throwable fallbackErr) {
            try {
                ApplicationInfo ai = context.getPackageManager().getApplicationInfo(pkg, 0);
                if (ai != null) uid = ai.uid;
            } catch (Throwable ignored) {
            }
        }

        if (uid < 0) {
            return new HealOutcome(false, false, false, false, Collections.<String>emptyList(), "uid_unavailable");
        }

        JumpPermissionInspector.RomProfile profile =
                rom == null ? JumpPermissionInspector.currentRomProfile() : rom;
        Set<String> repaired = new LinkedHashSet<String>();
        StringBuilder diag = new StringBuilder();
        boolean colorOsBlocked = false;

        // 1. Doze / Battery Optimization Whitelist
        boolean wasBatteryExempt = isBatteryOptimizationExempt(context, pkg);
        boolean batteryNowExempt = wasBatteryExempt;
        if (!wasBatteryExempt) {
            boolean binderAdded = addDozeWhitelistViaBinder(pkg, diag);
            if (!binderAdded || !isBatteryOptimizationExempt(context, pkg)) {
                ShellResult idleCmd = runShizukuShellCommand(
                        new String[]{"cmd", "deviceidle", "whitelist", "+" + pkg});
                if (isColorOsAdbPermissionLimited(idleCmd.output)) {
                    colorOsBlocked = true;
                }
            }
            batteryNowExempt = isBatteryOptimizationExempt(context, pkg);
            if (batteryNowExempt) {
                repaired.add("省电无限制");
            }
        }

        // 2. AppOps repair via IAppOpsService ShizukuBinderWrapper (zero subprocess overhead)
        int repairedBgOps = 0;
        int repairedLockPopupOps = 0;
        try {
            IBinder rawAppOps = SystemServiceHelper.getSystemService(Context.APP_OPS_SERVICE);
            if (rawAppOps != null) {
                Class<?> stubCls = Class.forName("com.android.internal.app.IAppOpsService$Stub");
                Object svc = stubCls.getMethod("asInterface", IBinder.class)
                        .invoke(null, new ShizukuBinderWrapper(rawAppOps));
                if (svc != null) {
                    Method setMode = svc.getClass().getMethod(
                            "setMode", int.class, int.class, String.class, int.class);
                    Method setUidMode = null;
                    try {
                        setUidMode = svc.getClass().getMethod("setUidMode", int.class, int.class, int.class);
                    } catch (Throwable ignored) {
                    }

                    int[] bgCodes = new int[]{
                            JumpPermissionInspector.AOSP_OP_RUN_IN_BACKGROUND,
                            JumpPermissionInspector.AOSP_OP_RUN_ANY_IN_BACKGROUND,
                            JumpPermissionInspector.AOSP_OP_START_FOREGROUND
                    };
                    for (int i = 0; i < bgCodes.length; i++) {
                        if (applyAppOpAllow(svc, setMode, setUidMode, bgCodes[i], uid, pkg, diag)) {
                            repairedBgOps++;
                        }
                    }

                    if (isHost) {
                        applyAppOpAllow(svc, setMode, null, AOSP_OP_GET_USAGE_STATS, uid, pkg, diag);
                    }

                    if (isHost || declaresOverlay) {
                        boolean hadOverlay = isHost && Settings.canDrawOverlays(context);
                        if (applyAppOpAllow(svc, setMode, null,
                                JumpPermissionInspector.AOSP_OP_SYSTEM_ALERT_WINDOW, uid, pkg, diag)) {
                            if (!isHost || (!hadOverlay && Settings.canDrawOverlays(context))) {
                                repaired.add("悬浮窗");
                            }
                        }
                    }

                    if (profile == JumpPermissionInspector.RomProfile.XIAOMI_HYPEROS) {
                        if (applyAppOpAllow(svc, setMode, null,
                                JumpPermissionInspector.XIAOMI_OP_SHOW_WHEN_LOCKED, uid, pkg, diag)) {
                            repairedLockPopupOps++;
                        }
                        if (applyAppOpAllow(svc, setMode, null,
                                JumpPermissionInspector.XIAOMI_OP_BACKGROUND_START_ACTIVITY, uid, pkg, diag)) {
                            repairedLockPopupOps++;
                        }
                        applyAppOpAllow(svc, setMode, null, XIAOMI_OP_AUTO_START, uid, pkg, diag);
                    }

                    List<Integer> oemCodes = JumpPermissionInspector.collectRepairableOemOpCodes(profile, isHost);
                    for (int i = 0; i < oemCodes.size(); i++) {
                        if (applyAppOpAllow(svc, setMode, null, oemCodes.get(i).intValue(), uid, pkg, diag)) {
                            repairedLockPopupOps++;
                        }
                    }
                }
            }
        } catch (Throwable err) {
            if (isColorOsAdbPermissionLimited(err)) {
                colorOsBlocked = true;
            }
            diag.append("appops_err=").append(err.getClass().getSimpleName()).append(';');
        }

        if (isColorOsAdbPermissionLimited(diag.toString())) {
            colorOsBlocked = true;
        }
        if (repairedBgOps > 0) {
            repaired.add("后台运行限制解除");
        }
        if (repairedLockPopupOps > 0) {
            repaired.add("锁屏/后台弹出权限");
        }

        // 3. Lift Standby Bucket to ACTIVE so Android doesn't defer background jobs/broadcasts
        liftStandbyBucketActive(pkg, diag);

        // 4. Host-only L1 Persistent WRITE_SECURE_SETTINGS & Notification Listener self-heal
        boolean l1GrantedNow = false;
        if (isHost) {
            boolean hadL1 = hasWriteSecureSettings(context);
            if (!hadL1) {
                boolean ok = grantWriteSecureSettingsViaShizuku(pkg, diag);
                if (ok || hasWriteSecureSettings(context)) {
                    l1GrantedNow = true;
                    repaired.add("L1 重启防杀自愈");
                } else if (isColorOsAdbPermissionLimited(diag.toString())) {
                    colorOsBlocked = true;
                }
            }
            Context appCtx = context.getApplicationContext();
            if (appCtx instanceof GarageApp) {
                GarageApp garageApp = (GarageApp) appCtx;
                if (garageApp.needsNotificationListener() && !MiHomeNotificationListener.hasAccess(garageApp)) {
                    if (tryHealNotificationListenerAccess(garageApp)) {
                        repaired.add("通知监听");
                    }
                }
            }
        }

        return new HealOutcome(
                true,
                colorOsBlocked,
                !wasBatteryExempt && batteryNowExempt,
                l1GrantedNow,
                new ArrayList<String>(repaired),
                diag.toString());
    }

    private static boolean applyAppOpAllow(Object service,
                                           Method setMode,
                                           Method setUidMode,
                                           int code,
                                           int uid,
                                           String pkg,
                                           StringBuilder diag) {
        boolean ok = false;
        try {
            setMode.invoke(service,
                    Integer.valueOf(code),
                    Integer.valueOf(uid),
                    pkg,
                    Integer.valueOf(AppOpsManager.MODE_ALLOWED));
            ok = true;
        } catch (Throwable err) {
            if (isColorOsAdbPermissionLimited(err)) {
                diag.append("coloros_adb_limited_op#").append(code).append(';');
            }
        }
        if (setUidMode != null) {
            try {
                setUidMode.invoke(service,
                        Integer.valueOf(code),
                        Integer.valueOf(uid),
                        Integer.valueOf(AppOpsManager.MODE_ALLOWED));
                ok = true;
            } catch (Throwable err) {
                if (isColorOsAdbPermissionLimited(err)) {
                    diag.append("coloros_adb_limited_uidop#").append(code).append(';');
                }
            }
        }
        return ok;
    }

    private static boolean addDozeWhitelistViaBinder(String pkg, StringBuilder diag) {
        try {
            IBinder raw = SystemServiceHelper.getSystemService("deviceidle");
            if (raw == null) return false;
            Class<?> stubCls = Class.forName("android.os.IDeviceIdleController$Stub");
            Object svc = stubCls.getMethod("asInterface", IBinder.class)
                    .invoke(null, new ShizukuBinderWrapper(raw));
            if (svc == null) return false;
            Method addMethod = svc.getClass().getMethod("addPowerSaveWhitelistApp", String.class);
            addMethod.invoke(svc, pkg);
            return true;
        } catch (Throwable err) {
            if (isColorOsAdbPermissionLimited(err)) {
                diag.append("coloros_adb_limited_deviceidle;");
            }
            return false;
        }
    }

    private static boolean grantWriteSecureSettingsViaShizuku(String hostPkg, StringBuilder diag) {
        try {
            IBinder raw = SystemServiceHelper.getSystemService("package");
            if (raw != null) {
                Class<?> stubCls = Class.forName("android.content.pm.IPackageManager$Stub");
                Object pmSvc = stubCls.getMethod("asInterface", IBinder.class)
                        .invoke(null, new ShizukuBinderWrapper(raw));
                if (pmSvc != null) {
                    int userId = Process.myUid() / 100000;
                    Method grant = pmSvc.getClass().getMethod(
                            "grantRuntimePermission", String.class, String.class, int.class);
                    grant.invoke(pmSvc, hostPkg, PERM_WRITE_SECURE_SETTINGS, Integer.valueOf(userId));
                    return true;
                }
            }
        } catch (Throwable err) {
            if (isColorOsAdbPermissionLimited(err)) {
                diag.append("coloros_adb_limited_pm_grant;");
            }
        }
        ShellResult shell = runShizukuShellCommand(
                new String[]{"pm", "grant", hostPkg, PERM_WRITE_SECURE_SETTINGS});
        if (isColorOsAdbPermissionLimited(shell.output)) {
            diag.append("coloros_adb_limited_pm_shell;");
        }
        return shell.exitCode == 0;
    }

    private static void liftStandbyBucketActive(String pkg, StringBuilder diag) {
        if (Build.VERSION.SDK_INT < 28) return;
        try {
            IBinder raw = SystemServiceHelper.getSystemService(Context.USAGE_STATS_SERVICE);
            if (raw != null) {
                Class<?> stubCls = Class.forName("android.app.usage.IUsageStatsManager$Stub");
                Object usm = stubCls.getMethod("asInterface", IBinder.class)
                        .invoke(null, new ShizukuBinderWrapper(raw));
                if (usm != null) {
                    int userId = Process.myUid() / 100000;
                    Method setBucket = usm.getClass().getMethod(
                            "setAppStandbyBucket", String.class, int.class, int.class);
                    setBucket.invoke(usm, pkg, Integer.valueOf(STANDBY_BUCKET_ACTIVE), Integer.valueOf(userId));
                    return;
                }
            }
        } catch (Throwable err) {
            if (isColorOsAdbPermissionLimited(err)) {
                diag.append("coloros_adb_limited_bucket;");
            }
        }
        runShizukuShellCommand(new String[]{"am", "set-standby-bucket", pkg, "active"});
    }

    private static boolean isBatteryOptimizationExempt(Context context, String pkg) {
        try {
            PowerManager power = context.getSystemService(PowerManager.class);
            return power != null && power.isIgnoringBatteryOptimizations(pkg);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static final class ShellResult {
        final int exitCode;
        final String output;

        ShellResult(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output == null ? "" : output;
        }
    }

    private static ShellResult runShizukuShellCommand(String[] cmd) {
        java.lang.Process proc = null;
        try {
            Method newProc = Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            newProc.setAccessible(true);
            Object raw = newProc.invoke(null, cmd, null, null);
            if (!(raw instanceof java.lang.Process)) {
                return new ShellResult(-1, "");
            }
            proc = (java.lang.Process) raw;
            try {
                proc.getOutputStream().close();
            } catch (Throwable ignored) {
            }
            String stdout = readBoundedStream(proc.getInputStream(), 1024);
            String stderr = readBoundedStream(proc.getErrorStream(), 1024);
            boolean done = proc.waitFor(SHELL_CMD_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (!done) {
                proc.destroyForcibly();
                return new ShellResult(-2, stdout + "\n" + stderr);
            }
            String combined = (stdout + "\n" + stderr).trim();
            return new ShellResult(proc.exitValue(), combined);
        } catch (Throwable err) {
            String msg = err.getMessage() == null ? err.getClass().getSimpleName() : err.getMessage();
            return new ShellResult(-1, msg);
        } finally {
            if (proc != null) {
                try {
                    proc.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String readBoundedStream(InputStream stream, int maxChars) {
        if (stream == null || maxChars <= 0) return "";
        StringBuilder sb = new StringBuilder();
        try {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8));
            char[] buf = new char[256];
            int n;
            while ((n = reader.read(buf)) != -1) {
                int remain = maxChars - sb.length();
                if (remain <= 0) break;
                sb.append(buf, 0, Math.min(n, remain));
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }
}
