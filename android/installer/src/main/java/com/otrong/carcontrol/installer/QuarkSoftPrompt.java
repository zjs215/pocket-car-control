package com.otrong.carcontrol.installer;

import android.content.SharedPreferences;

import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeoutException;

/**
 * Policy helper for the non-blocking Quark netdisk soft entry and download/install timeout
 * rescue guidance in {@code 车控安装助手}.
 * <p>
 * Auto-update and direct install buttons always stay primary and unthrottled.
 * <ul>
 *   <li>Post-install soft card respects a 14-day cooldown and permanent "关闭不再打扰".</li>
 *   <li>Timeout rescue guidance triggers deterministically whenever package download or
 *       device/system installation times out (bypassing soft-card cooldown/dismissal so
 *       blocked users always have a fast direct fallback).</li>
 * </ul>
 */
final class QuarkSoftPrompt {
    static final String QUARK_BASE_URL = "https://otrong.com/quark";
    /**
     * Direct Quark Netdisk share URL (not behind Cloudflare), used when online download
     * or installation times out so users can reach the full bundle even if {@code otrong.com}
     * or GitHub release mirrors are unreachable.
     */
    static final String QUARK_DIRECT_SHARE_URL = "https://pan.quark.cn/s/d3dd8ef1cf7a";

    static final String SRC_FIRST_INSTALL = "installer_first_install";
    static final String SRC_MAJOR_UPDATE = "installer_major_update";
    static final String SRC_SHARE = "installer_share";
    static final String SRC_TIMEOUT_RESCUE = "installer_timeout_rescue";

    static final String KEY_DISMISSED = "quark_soft_prompt_dismissed";
    static final String KEY_LAST_PROMPT_MS = "quark_soft_prompt_last_ms";
    static final String KEY_LAST_PROMPT_VERSION = "quark_soft_prompt_last_version";
    static final String KEY_LAST_PHONE_VERSION = "quark_last_phone_version";

    static final long COOLDOWN_MS = 14L * 24L * 60L * 60L * 1000L;
    static final long PHONE_INSTALL_SESSION_TIMEOUT_MS = 45_000L;

    enum Trigger {
        FIRST_INSTALL(SRC_FIRST_INSTALL,
                "已安装完成，欢迎把全套包存一份备用或分享给车友"),
        MAJOR_UPDATE(SRC_MAJOR_UPDATE,
                "已完成重要版本更新，顺手保存最新全套包或分享给车友");

        final String src;
        final String headline;

        Trigger(String src, String headline) {
            this.src = src;
            this.headline = headline;
        }
    }

    enum TimeoutKind {
        NONE,
        DOWNLOAD_TIMEOUT,
        INSTALL_TIMEOUT
    }

    enum TimeoutScope {
        PHONE_APP,
        INSTALLER_SELF,
        WEAR_BAND_RPK,
        WEAR_WATCH_APK
    }

    record TimeoutGuide(
            TimeoutKind kind,
            TimeoutScope scope,
            String sheetTitle,
            String sheetMessage,
            String statusFallback,
            boolean offerChooseLocalPackage) {}

    static final String BODY_COPY =
            "自动升级通道保持不变。如想备份或推荐给车友，可手机打开夸克先保存整包再下载安装（保存整包也能免费支持作者持续维护）。";

    private QuarkSoftPrompt() {}

    static String sanitizeSource(String raw) {
        if (raw == null) return "direct";
        String cleaned = raw.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_-]", "_")
                .replaceAll("_+", "_")
                .replaceAll("^[-_]+|[-_]+$", "");
        if (cleaned.length() > 32) cleaned = cleaned.substring(0, 32);
        return cleaned.isEmpty() ? "direct" : cleaned;
    }

    static String urlForSource(String src) {
        return QUARK_BASE_URL + "?src=" + sanitizeSource(src);
    }

    static String directRescueUrl() {
        return QUARK_DIRECT_SHARE_URL;
    }

    static String shareText() {
        return "推荐「口袋车控 / 腕上车控」，手机打开夸克先保存整包再下载安装"
                + "（含手机端、穿戴端与安装助手，自动同步更新）："
                + urlForSource(SRC_SHARE);
    }

    static boolean isTimeoutMessage(String raw) {
        if (raw == null || raw.isEmpty()) return false;
        String lower = raw.toLowerCase(Locale.ROOT);
        return lower.contains("超时")
                || lower.contains("timed out")
                || lower.contains("timeout")
                || lower.contains("time out");
    }

    static boolean isTimeoutThrowable(Throwable error) {
        if (error == null) return false;
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        return scanTimeoutThrowable(error, visited, 0);
    }

    private static boolean scanTimeoutThrowable(Throwable cur, Set<Throwable> visited, int depth) {
        if (cur == null || depth > 16 || !visited.add(cur)) return false;
        if (cur instanceof SocketTimeoutException || cur instanceof TimeoutException) {
            return true;
        }
        if (!(cur instanceof InterruptedException)) {
            if (cur instanceof InterruptedIOException && isTimeoutMessage(cur.getMessage())) {
                return true;
            }
            if (isTimeoutMessage(cur.getMessage())) {
                return true;
            }
        }
        if (scanTimeoutThrowable(cur.getCause(), visited, depth + 1)) {
            return true;
        }
        for (Throwable sup : cur.getSuppressed()) {
            if (scanTimeoutThrowable(sup, visited, depth + 1)) {
                return true;
            }
        }
        return false;
    }

    static boolean isDownloadProgressStage(TimeoutScope scope, String lastStage) {
        String clean = lastStage == null ? "" : lastStage.trim();
        if (clean.contains("正在下载") || clean.contains("下载并校验")) {
            return true;
        }
        if (scope == TimeoutScope.PHONE_APP || scope == TimeoutScope.INSTALLER_SELF) {
            return !clean.contains("安卓安装程序");
        }
        return false;
    }

    static TimeoutKind classifyFailure(TimeoutScope scope,
                                       boolean operationTimedOut,
                                       String lastStage,
                                       Throwable failure) {
        if (scope == null) return TimeoutKind.NONE;
        if (operationTimedOut) {
            return isDownloadProgressStage(scope, lastStage)
                    ? TimeoutKind.DOWNLOAD_TIMEOUT
                    : TimeoutKind.INSTALL_TIMEOUT;
        }
        if (failure == null || failure instanceof InterruptedException) {
            return TimeoutKind.NONE;
        }
        String msg = failure.getMessage() == null ? "" : failure.getMessage();
        if (scope == TimeoutScope.PHONE_APP && msg.contains("安装包未内置手机端")) {
            return TimeoutKind.DOWNLOAD_TIMEOUT;
        }
        if (!isTimeoutThrowable(failure)) {
            return TimeoutKind.NONE;
        }
        if (scope == TimeoutScope.PHONE_APP
                || scope == TimeoutScope.INSTALLER_SELF
                || msg.contains("下载或校验失败")
                || msg.contains("下载")
                || isDownloadProgressStage(scope, lastStage)) {
            return TimeoutKind.DOWNLOAD_TIMEOUT;
        }
        return TimeoutKind.INSTALL_TIMEOUT;
    }

    static TimeoutGuide evaluateTimeoutGuide(TimeoutScope scope,
                                             boolean operationTimedOut,
                                             String lastStage,
                                             Throwable failure) {
        TimeoutKind kind = classifyFailure(scope, operationTimedOut, lastStage, failure);
        if (kind == TimeoutKind.NONE) return null;
        return buildTimeoutGuide(kind, scope);
    }

    static TimeoutGuide buildTimeoutGuide(TimeoutKind kind, TimeoutScope scope) {
        if (kind == null || kind == TimeoutKind.NONE || scope == null) return null;
        return switch (scope) {
            case PHONE_APP -> kind == TimeoutKind.DOWNLOAD_TIMEOUT
                    ? new TimeoutGuide(
                            kind,
                            scope,
                            "下载超时 · 可跳转夸克网盘获取",
                            "当前在线拉取「口袋车控」手机安装包超时。可直接跳转夸克网盘合集（国内直连免等待，版本自动同步），手机打开先保存整包再下载安装即可。",
                            "在线下载口袋车控安装包超时，可跳转夸克网盘高速获取并安装。",
                            false)
                    : new TimeoutGuide(
                            kind,
                            scope,
                            "安装响应超时 · 可从夸克网盘安装",
                            "等待系统安装程序完成响应超时（部分机型安全守护扫描可能卡住安装回调）。若手机桌面尚未出现「口袋车控」，可跳转夸克网盘保存最新 APK 后直接点击安装。",
                            "系统安装响应超时，可核对桌面图标或跳转夸克网盘下载 APK 直接安装。",
                            false);
            case INSTALLER_SELF -> kind == TimeoutKind.DOWNLOAD_TIMEOUT
                    ? new TimeoutGuide(
                            kind,
                            scope,
                            "安装助手更新下载超时",
                            "在线拉取「车控安装助手」新版安装包超时。可直接跳转夸克网盘合集保存最新安装助手与全套离线包，下载后覆盖安装即可。",
                            "下载安装助手新版超时，可跳转夸克网盘获取最新版本。",
                            false)
                    : new TimeoutGuide(
                            kind,
                            scope,
                            "安装助手更新安装超时",
                            "等待系统安装程序响应超时。若安装助手尚未完成覆盖升级，可直接跳转夸克网盘保存最新 APK 手动安装。",
                            "系统安装响应超时，可跳转夸克网盘保存最新安装助手 APK 直接安装。",
                            false);
            case WEAR_BAND_RPK -> kind == TimeoutKind.DOWNLOAD_TIMEOUT
                    ? new TimeoutGuide(
                            kind,
                            scope,
                            "穿戴包下载超时 · 可从夸克网盘获取",
                            "在线拉取新版穿戴 RPK 安装包超时。可跳转夸克网盘保存最新离线 .rpk 到手机，返回后点「选择本地 RPK」即可免联网直装。",
                            "在线下载穿戴 RPK 超时，可跳转夸克网盘保存离线包后选本地 RPK 安装。",
                            true)
                    : new TimeoutGuide(
                            kind,
                            scope,
                            "穿戴安装超时 · 可从夸克网盘获取离线包",
                            "穿戴设备蓝牙连接或安装等待超时。请先确认设备亮屏、已划掉小米运动健康后台并查看表端应用列表；也可跳转夸克网盘保存最新全套离线 .rpk（支持本助手选本地包或备用工具刷入）。",
                            "穿戴设备连接或安装等待超时。请先在穿戴设备上核对状态，或从夸克网盘获取离线包。",
                            true);
            case WEAR_WATCH_APK -> kind == TimeoutKind.DOWNLOAD_TIMEOUT
                    ? new TimeoutGuide(
                            kind,
                            scope,
                            "手表包下载超时 · 可从夸克网盘获取",
                            "在线拉取新版手表 APK 超时。可跳转夸克网盘保存最新 wrist-car-control-watch.apk 到手机，返回点「选择本地手表 APK」即可免联网直装。",
                            "在线下载手表 APK 超时，可跳转夸克网盘保存离线包后选本地 APK 安装。",
                            true)
                    : new TimeoutGuide(
                            kind,
                            scope,
                            "手表连接或安装超时 · 可从夸克网盘获取",
                            "等待手表调试响应或安装完成超时。请确认手表保持亮屏、已临时关闭手表蓝牙保 WLAN 在线并在表上点击允许；也可跳转夸克网盘保存最新手表离线 APK（支持选本地包或底座/ADB 安装）。",
                            "手表连接或安装等待超时。请核对手表屏幕提示，或从夸克网盘获取离线手表 APK。",
                            true);
        };
    }

    /**
     * Returns true only when {@code newVersion} advances the major or minor
     * component relative to {@code previousVersion} (e.g. 0.6.3 -&gt; 0.7.0 or
     * 0.7.5 -&gt; 1.0.0). Patch-only bumps (e.g. 0.7.4 -&gt; 0.7.5) return false.
     */
    static boolean isMajorOrMinorUpgrade(String previousVersion, String newVersion) {
        int[] prev = parseMajorMinor(previousVersion);
        int[] next = parseMajorMinor(newVersion);
        if (prev == null || next == null) return false;
        if (next[0] != prev[0]) return next[0] > prev[0];
        return next[1] > prev[1];
    }

    private static int[] parseMajorMinor(String raw) {
        if (raw == null) return null;
        String clean = raw.trim();
        if (clean.startsWith("v") || clean.startsWith("V")) {
            clean = clean.substring(1);
        }
        String[] parts = clean.split("\\.");
        if (parts.length < 2) return null;
        try {
            int major = Integer.parseInt(parts[0].trim());
            int minor = Integer.parseInt(parts[1].trim());
            if (major < 0 || minor < 0) return null;
            return new int[]{major, minor};
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /**
     * Pure evaluation helper for unit tests and runtime callers.
     */
    static Trigger evaluate(boolean dismissed,
                            long lastPromptMs,
                            String lastPromptVersion,
                            String previousVersion,
                            String currentVersion,
                            long nowMs) {
        if (dismissed) return null;
        String normalizedCurrent = currentVersion == null ? "" : currentVersion.trim();
        if (!normalizedCurrent.isEmpty() && normalizedCurrent.equals(lastPromptVersion)) {
            return null;
        }
        if (lastPromptMs > 0 && nowMs >= lastPromptMs && (nowMs - lastPromptMs) < COOLDOWN_MS) {
            return null;
        }
        if (previousVersion == null || previousVersion.trim().isEmpty()) {
            return Trigger.FIRST_INSTALL;
        }
        if (isMajorOrMinorUpgrade(previousVersion, normalizedCurrent)) {
            return Trigger.MAJOR_UPDATE;
        }
        return null;
    }

    static Trigger recordAndEvaluatePhoneInstall(SharedPreferences prefs,
                                                 String installedVersion,
                                                 long nowMs) {
        if (prefs == null) return null;
        boolean dismissed = prefs.getBoolean(KEY_DISMISSED, false);
        long lastPromptMs = prefs.getLong(KEY_LAST_PROMPT_MS, 0L);
        String lastPromptVersion = prefs.getString(KEY_LAST_PROMPT_VERSION, "");
        String previousVersion = prefs.getString(KEY_LAST_PHONE_VERSION, "");
        String currentVersion = installedVersion == null ? "" : installedVersion.trim();

        Trigger trigger = evaluate(dismissed, lastPromptMs, lastPromptVersion,
                previousVersion, currentVersion, nowMs);

        SharedPreferences.Editor editor = prefs.edit();
        if (!currentVersion.isEmpty()) {
            editor.putString(KEY_LAST_PHONE_VERSION, currentVersion);
        }
        if (trigger != null) {
            editor.putLong(KEY_LAST_PROMPT_MS, nowMs);
            editor.putString(KEY_LAST_PROMPT_VERSION, currentVersion);
        }
        editor.apply();
        return trigger;
    }

    static void dismissForever(SharedPreferences prefs) {
        if (prefs == null) return;
        prefs.edit().putBoolean(KEY_DISMISSED, true).apply();
    }
}
