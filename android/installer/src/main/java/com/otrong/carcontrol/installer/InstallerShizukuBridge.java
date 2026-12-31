package com.otrong.carcontrol.installer;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.IBinder;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuBinderWrapper;
import rikka.shizuku.SystemServiceHelper;

/**
 * Shizuku 2.0 (F4) privileged silent APK installer and Wear OS / HarmonyOS watch SoftAP helper for
 * {@code com.otrong.carcontrol.installer}.
 *
 * <ul>
 *   <li>Explicitly passes {@code -i com.android.shell} to {@code pm install} so Xiaomi HyperOS /
 *       MIUI valid-installer enforcement does not reject UID 2000 installs.</li>
 *   <li>Preflight-guards MediaTek SoC devices running official Shizuku 13.6.0 (known upstream
 *       regression causing shell/binder stalls) and surfaces actionable developer-option hints when
 *       {@code INSTALL_FAILED_USER_RESTRICTED} occurs, degrading gracefully to {@link PhoneInstall}.</li>
 *   <li>Provides one-tap phone Wi-Fi hotspot activation via Shizuku when router AP isolation hides
 *       Wear OS / HarmonyOS wireless debugging mDNS broadcasts.</li>
 * </ul>
 */
final class InstallerShizukuBridge {
    static final String SHIZUKU_MANAGER_PACKAGE = "moe.shizuku.privileged.api";
    static final String SHELL_INSTALLER_PACKAGE = "com.android.shell";
    static final int SHIZUKU_PERMISSION_REQUEST_CODE = 4404;

    static final String MTK_SHIZUKU_1360_FALLBACK_HINT =
            "检测到天玑芯片搭配官方 Shizuku 13.6.0 存在已知兼容缺陷，已自动切回系统安装程序（可升级 Shizuku-Next 或改用 13.5.4 恢复静默秒装）";
    static final String HYPEROS_USER_RESTRICTED_HINT =
            "系统拦截了 ADB 静默安装（小米澎湃/MIUI 请在开发者选项开启「USB 安装」与「USB 调试（安全设置）」，OPPO/一加请开启「禁止权限监控」），已自动切回系统确认安装";

    private static final long PM_INSTALL_TIMEOUT_MS = 45_000L;
    private static final long HOTSPOT_CMD_TIMEOUT_MS = 4_000L;

    /** Preflight verdict before attempting privileged UID 2000 {@code pm install}. */
    static final class PreflightVerdict {
        private final boolean allowed;
        private final String fallbackReason;

        PreflightVerdict(boolean allowed, String fallbackReason) {
            this.allowed = allowed;
            this.fallbackReason = fallbackReason == null ? "" : fallbackReason.trim();
        }

        boolean allowed() { return allowed; }
        String fallbackReason() { return fallbackReason; }
    }

    /** Result of a Shizuku silent install attempt. */
    static final class SilentInstallResult {
        private final boolean succeeded;
        private final String fallbackNotice;
        private final String rawDiag;

        SilentInstallResult(boolean succeeded, String fallbackNotice, String rawDiag) {
            this.succeeded = succeeded;
            this.fallbackNotice = fallbackNotice == null ? "" : fallbackNotice.trim();
            this.rawDiag = rawDiag == null ? "" : rawDiag.trim();
        }

        boolean succeeded() { return succeeded; }
        String fallbackNotice() { return fallbackNotice; }
        String rawDiag() { return rawDiag; }
    }

    private InstallerShizukuBridge() {}

    static boolean isShizukuRunning() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean isShizukuReady() {
        try {
            return Shizuku.pingBinder()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean requestPermissionIfNeeded() {
        try {
            if (!Shizuku.pingBinder()) return false;
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return true;
            if (Shizuku.shouldShowRequestPermissionRationale()) return false;
            Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Pure Java 8 MediaTek SoC detector across {@code Build.HARDWARE}, {@code Build.BOARD}, and
     * Android 12+ {@code Build.SOC_MODEL} / {@code Build.SOC_MANUFACTURER}.
     */
    static boolean isMediaTekPlatform(String hardware,
                                      String board,
                                      String socManufacturer,
                                      String socModel) {
        return containsMtkToken(hardware)
                || containsMtkToken(board)
                || containsMtkToken(socManufacturer)
                || containsMtkToken(socModel);
    }

    private static boolean containsMtkToken(String raw) {
        if (raw == null) return false;
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) return false;
        return lower.startsWith("mt")
                && lower.length() >= 4
                && Character.isDigit(lower.charAt(2))
                || lower.contains("mediatek")
                || lower.contains("dimensity")
                || lower.contains("helio");
    }

    /**
     * Detects official Shizuku 13.6.0 manager version known to trigger MediaTek shell/binder hangs.
     */
    static boolean isOfficialShizuku1360(String managerVersionName) {
        if (managerVersionName == null) return false;
        String trimmed = managerVersionName.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) return false;
        if (trimmed.contains("next") || trimmed.contains("rish")) return false;
        return trimmed.equals("13.6.0") || trimmed.startsWith("13.6.0.") || trimmed.startsWith("13.6.0-");
    }

    static PreflightVerdict evaluateSilentInstallPreflight(boolean shizukuReady,
                                                           String hardware,
                                                           String board,
                                                           String socManufacturer,
                                                           String socModel,
                                                           String shizukuManagerVersionName) {
        if (!shizukuReady) {
            return new PreflightVerdict(false, "");
        }
        if (isMediaTekPlatform(hardware, board, socManufacturer, socModel)
                && isOfficialShizuku1360(shizukuManagerVersionName)) {
            return new PreflightVerdict(false, MTK_SHIZUKU_1360_FALLBACK_HINT);
        }
        return new PreflightVerdict(true, "");
    }

    /**
     * Builds the HyperOS-compliant {@code pm install} streaming command declaring
     * {@code -i com.android.shell} with exact byte size {@code -S <length>}.
     */
    static String[] buildStreamingPmInstallCommand(int apkByteLength) {
        return new String[]{
                "pm",
                "install",
                "-r",
                "-i",
                SHELL_INSTALLER_PACKAGE,
                "-S",
                Integer.toString(Math.max(0, apkByteLength))
        };
    }

    /**
     * Translates {@code pm install} stdout/stderr into a structured {@link SilentInstallResult}
     * with OEM-tailored actionable troubleshooting guidance on failure.
     */
    static SilentInstallResult parsePmInstallOutput(int exitCode, String rawOutput) {
        String text = rawOutput == null ? "" : rawOutput.trim();
        String lower = text.toLowerCase(Locale.ROOT);
        if (exitCode == 0 && lower.contains("success")) {
            return new SilentInstallResult(true, "", text);
        }
        if (lower.contains("install_failed_user_restricted")
                || lower.contains("install canceled by user")
                || lower.contains("permission of adb is limited")
                || lower.contains("not allowed to install")) {
            return new SilentInstallResult(false, HYPEROS_USER_RESTRICTED_HINT, text);
        }
        if (lower.contains("install_failed_version_downgrade")) {
            return new SilentInstallResult(
                    false,
                    "检测到手机已安装更高构建号版本，Android 阻止低版本覆盖安装",
                    text);
        }
        if (lower.contains("install_failed_update_incompatible")
                || lower.contains("signatures do not match")) {
            return new SilentInstallResult(
                    false,
                    "检测到已装应用签名来源不一致，请先卸载旧版后再安装",
                    text);
        }
        return new SilentInstallResult(
                false,
                "Shizuku 静默安装未完成，已自动切回系统安装器确认",
                text);
    }

    static SilentInstallResult trySilentInstallApk(Context context,
                                                   String expectedPackageName,
                                                   long expectedMinVersionCode,
                                                   byte[] apkBytes) {
        if (context == null || apkBytes == null || apkBytes.length == 0) {
            return new SilentInstallResult(false, "", "empty_args");
        }
        String socMfr = Build.VERSION.SDK_INT >= 31 ? Build.SOC_MANUFACTURER : "";
        String socMod = Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : "";
        String szVer = queryInstalledShizukuVersionName(context);
        PreflightVerdict preflight = evaluateSilentInstallPreflight(
                isShizukuReady(),
                Build.HARDWARE,
                Build.BOARD,
                socMfr,
                socMod,
                szVer);
        if (!preflight.allowed()) {
            return new SilentInstallResult(false, preflight.fallbackReason(), "preflight_skipped");
        }

        String[] cmd = buildStreamingPmInstallCommand(apkBytes.length);
        SilentInstallResult streamed = executeStreamingPmInstall(cmd, apkBytes);
        if (streamed.succeeded() && verifyInstalledAtLeast(context, expectedPackageName, expectedMinVersionCode)) {
            return streamed;
        }
        return streamed.succeeded()
                ? new SilentInstallResult(false, "Shizuku 静默提交后未检测到新版落盘，已自动切回系统安装器", streamed.rawDiag())
                : streamed;
    }

    private static boolean verifyInstalledAtLeast(Context context, String packageName, long minCode) {
        if (packageName == null || packageName.isEmpty() || minCode <= 0L) return true;
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(packageName, 0);
            return info != null && info.getLongVersionCode() >= minCode;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String queryInstalledShizukuVersionName(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(SHIZUKU_MANAGER_PACKAGE, 0);
            return info == null || info.versionName == null ? "" : info.versionName;
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static SilentInstallResult executeStreamingPmInstall(String[] cmd, byte[] apkBytes) {
        java.lang.Process proc = null;
        try {
            Method newProc = Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            newProc.setAccessible(true);
            Object raw = newProc.invoke(null, cmd, null, null);
            if (!(raw instanceof java.lang.Process)) {
                return new SilentInstallResult(false, "", "newProcess_null");
            }
            proc = (java.lang.Process) raw;
            try (OutputStream stdin = proc.getOutputStream()) {
                int offset = 0;
                while (offset < apkBytes.length) {
                    if (Thread.currentThread().isInterrupted()) {
                        proc.destroyForcibly();
                        throw new InterruptedException();
                    }
                    int chunk = Math.min(32 * 1024, apkBytes.length - offset);
                    stdin.write(apkBytes, offset, chunk);
                    offset += chunk;
                }
                stdin.flush();
            }
            String stdout = readBounded(proc.getInputStream(), 2048);
            String stderr = readBounded(proc.getErrorStream(), 2048);
            boolean done = proc.waitFor(PM_INSTALL_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (!done) {
                proc.destroyForcibly();
                return new SilentInstallResult(
                        false,
                        "Shizuku 静默安装等待超时，已自动切回系统安装器",
                        "timeout:" + stdout + " " + stderr);
            }
            String combined = (stdout + "\n" + stderr).trim();
            return parsePmInstallOutput(proc.exitValue(), combined);
        } catch (Throwable err) {
            String msg = err.getMessage() == null ? err.getClass().getSimpleName() : err.getMessage();
            return parsePmInstallOutput(-1, msg);
        } finally {
            if (proc != null) {
                try {
                    proc.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /**
     * Builds the watch wireless AP-isolation guidance banner when Shizuku is running on the phone.
     */
    static String formatWatchHotspotGuidance(String baseGuidance, boolean shizukuRunning, boolean shizukuAuthorized) {
        String base = baseGuidance == null ? "" : baseGuidance.trim();
        if (!shizukuRunning) {
            return base;
        }
        String actionSuffix = shizukuAuthorized
                ? "\n👉 点此通过 Shizuku 一键开启手机热点供手表同网直连 ›"
                : "\n👉 点此授权 Shizuku 一键开启手机热点（免退桌面翻找设置）›";
        return base + actionSuffix;
    }

    /**
     * Attempts to turn on the phone's Wi-Fi SoftAP via UID 2000 ({@code cmd connectivity start-tethering wifi}
     * + {@code IConnectivityManager.startTethering} fallback) so a Wear OS / HarmonyOS watch can
     * join the phone directly without router AP isolation.
     */
    static boolean tryStartWifiHotspotViaShizuku() {
        if (!isShizukuReady()) return false;
        // 1. Android 11+ Connectivity shell command (cleanest cross-OEM UID 2000 entry)
        if (runSimpleShizukuCommand(new String[]{"cmd", "connectivity", "start-tethering", "wifi"})) {
            return true;
        }
        // 2. Fallback reflective IConnectivityManager.startTethering(TETHERING_WIFI = 0, false)
        try {
            IBinder raw = SystemServiceHelper.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (raw != null) {
                Class<?> stubCls = Class.forName("android.net.IConnectivityManager$Stub");
                Object svc = stubCls.getMethod("asInterface", IBinder.class)
                        .invoke(null, new ShizukuBinderWrapper(raw));
                if (svc != null) {
                    for (Method m : svc.getClass().getMethods()) {
                        if (!"startTethering".equals(m.getName())) continue;
                        Class<?>[] p = m.getParameterTypes();
                        if (p.length == 3 && p[0] == int.class && p[2] == boolean.class) {
                            m.invoke(svc, Integer.valueOf(0), null, Boolean.FALSE);
                            return true;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    static void openSystemHotspotSettings(Activity activity) {
        if (activity == null) return;
        Intent[] candidates = new Intent[]{
                new Intent().setComponent(new ComponentName(
                        "com.android.settings", "com.android.settings.TetherSettings")),
                new Intent("android.settings.TETHER_SETTINGS"),
                new Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS)
        };
        for (int i = 0; i < candidates.length; i++) {
            try {
                activity.startActivity(candidates[i]);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
            }
        }
    }

    private static boolean runSimpleShizukuCommand(String[] cmd) {
        java.lang.Process proc = null;
        try {
            Method newProc = Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            newProc.setAccessible(true);
            Object raw = newProc.invoke(null, cmd, null, null);
            if (!(raw instanceof java.lang.Process)) return false;
            proc = (java.lang.Process) raw;
            try {
                proc.getOutputStream().close();
            } catch (Throwable ignored) {
            }
            String stdout = readBounded(proc.getInputStream(), 512);
            String stderr = readBounded(proc.getErrorStream(), 512);
            boolean done = proc.waitFor(HOTSPOT_CMD_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (!done) {
                proc.destroyForcibly();
                return false;
            }
            String out = (stdout + " " + stderr).toLowerCase(Locale.ROOT);
            return proc.exitValue() == 0
                    && !out.contains("error")
                    && !out.contains("exception")
                    && !out.contains("unknown command");
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (proc != null) {
                try {
                    proc.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String readBounded(InputStream stream, int maxChars) {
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
