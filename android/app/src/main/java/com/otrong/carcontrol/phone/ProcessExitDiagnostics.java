package com.otrong.carcontrol.phone;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;

/**
 * Inspects Android 11+ ({@code ApplicationExitInfo}) historical process exit records once on
 * startup to distinguish OEM background memory/battery reclamation from benign exits or crashes,
 * recording a deduplicated event in the runtime log and surfacing a 24-hour keep-alive hint.
 */
final class ProcessExitDiagnostics {
    enum ExitKind {
        BENIGN,
        SYSTEM_RECLAIMED,
        APP_CRASH_OR_ANR
    }

    record ExitReport(ExitKind kind, int reasonCode, int importance, long timestampMs, String summary) {}

    static final String KEY_LAST_REPORTED_EXIT_TS = "exitDiag.lastReportedTs";
    static final String KEY_LAST_RECLAIMED_AT_MS = "exitDiag.lastReclaimedAtMs";
    static final String KEY_LAST_RECLAIMED_REASON = "exitDiag.lastReclaimedReason";
    static final long RECENT_RECLAIM_WINDOW_MS = 24L * 60L * 60L * 1000L;

    // Mirror Android 11-15 ApplicationExitInfo constants for pure JVM unit test portability.
    static final int REASON_EXIT_SELF = 1;
    static final int REASON_SIGNALED = 2;
    static final int REASON_LOW_MEMORY = 3;
    static final int REASON_CRASH = 4;
    static final int REASON_CRASH_NATIVE = 5;
    static final int REASON_ANR = 6;
    static final int REASON_INITIALIZATION_FAILURE = 7;
    static final int REASON_PERMISSION_CHANGE = 8;
    static final int REASON_EXCESSIVE_RESOURCE_USAGE = 9;
    static final int REASON_USER_REQUESTED = 10;
    static final int REASON_USER_STOPPED = 11;
    static final int REASON_DEPENDENCY_DIED = 12;
    static final int REASON_OTHER = 13;
    static final int REASON_FREEZER = 14;
    static final int REASON_PACKAGE_STATE_CHANGE = 15;
    static final int REASON_PACKAGE_UPDATED = 16;

    static final int IMPORTANCE_FOREGROUND = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;

    private ProcessExitDiagnostics() {}

    static ExitKind classifyExitReason(int reasonCode, int importance) {
        return switch (reasonCode) {
            case REASON_LOW_MEMORY, REASON_EXCESSIVE_RESOURCE_USAGE, REASON_OTHER, REASON_FREEZER ->
                    ExitKind.SYSTEM_RECLAIMED;
            case REASON_SIGNALED ->
                    importance > IMPORTANCE_FOREGROUND ? ExitKind.SYSTEM_RECLAIMED : ExitKind.BENIGN;
            case REASON_CRASH, REASON_CRASH_NATIVE, REASON_ANR ->
                    ExitKind.APP_CRASH_OR_ANR;
            default -> ExitKind.BENIGN;
        };
    }

    static String reasonLabel(int reasonCode) {
        return switch (reasonCode) {
            case REASON_LOW_MEMORY -> "系统低内存清理";
            case REASON_EXCESSIVE_RESOURCE_USAGE -> "系统省电与资源策略限制";
            case REASON_FREEZER -> "系统缓存冻结回收";
            case REASON_SIGNALED -> "后台信号终止";
            case REASON_OTHER -> "系统后台闲置清理";
            case REASON_CRASH -> "应用运行异常";
            case REASON_CRASH_NATIVE -> "底层组件异常";
            case REASON_ANR -> "主线程响应超时";
            default -> "常规退出";
        };
    }

    static ExitReport evaluateLatestExit(int reasonCode, int importance, long timestampMs, long lastReportedTs) {
        if (timestampMs <= 0L || timestampMs <= lastReportedTs) return null;
        ExitKind kind = classifyExitReason(reasonCode, importance);
        if (kind == ExitKind.BENIGN) {
            return new ExitReport(ExitKind.BENIGN, reasonCode, importance, timestampMs, "");
        }
        String timeText = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date(timestampMs));
        String label = reasonLabel(reasonCode);
        String summary = kind == ExitKind.SYSTEM_RECLAIMED
                ? "上次后台进程于 " + timeText + " 因「" + label + "」被系统回收，若穿戴或无感钥匙断连请检查自启动与无限制省电设置"
                : "上次进程于 " + timeText + " 因「" + label + "」退出，已自动恢复运行";
        return new ExitReport(kind, reasonCode, importance, timestampMs, summary);
    }

    static String recentSystemReclaimBanner(long lastReclaimedAtMs, String reasonLabel, long nowMs) {
        if (lastReclaimedAtMs <= 0L || nowMs < lastReclaimedAtMs
                || nowMs - lastReclaimedAtMs > RECENT_RECLAIM_WINDOW_MS) {
            return "";
        }
        String timeText = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                .format(new Date(lastReclaimedAtMs));
        String reason = (reasonLabel == null || reasonLabel.isBlank()) ? "系统后台策略" : reasonLabel.trim();
        return "后台自检：上次于 " + timeText + " 因「" + reason + "」被系统回收，请核对下方保活项防止锁屏断连。";
    }

    static void inspectOnStartup(Context context,
                                 SharedPreferences prefs,
                                 BiConsumer<String, String> warningLogger) {
        if (Build.VERSION.SDK_INT < 30 || context == null || prefs == null) return;
        ActivityManager am = context.getSystemService(ActivityManager.class);
        if (am == null) return;
        List<ApplicationExitInfo> exits;
        try {
            exits = am.getHistoricalProcessExitReasons(context.getPackageName(), 0, 3);
        } catch (RuntimeException unavailable) {
            return;
        }
        if (exits == null || exits.isEmpty()) return;
        ApplicationExitInfo latest = exits.get(0);
        if (latest == null) return;

        long lastReported = prefs.getLong(KEY_LAST_REPORTED_EXIT_TS, 0L);
        ExitReport report = evaluateLatestExit(
                latest.getReason(),
                latest.getImportance(),
                latest.getTimestamp(),
                lastReported);
        if (report == null) return;

        SharedPreferences.Editor editor = prefs.edit()
                .putLong(KEY_LAST_REPORTED_EXIT_TS, report.timestampMs());
        if (report.kind() == ExitKind.SYSTEM_RECLAIMED) {
            editor.putLong(KEY_LAST_RECLAIMED_AT_MS, report.timestampMs())
                    .putString(KEY_LAST_RECLAIMED_REASON, reasonLabel(report.reasonCode()));
        }
        editor.apply();

        if (report.kind() != ExitKind.BENIGN && warningLogger != null && !report.summary().isEmpty()) {
            warningLogger.accept("后台退出自检", report.summary());
        }
    }

    static void clearRecentReclaimHint(SharedPreferences prefs) {
        if (prefs == null) return;
        prefs.edit().remove(KEY_LAST_RECLAIMED_AT_MS).remove(KEY_LAST_RECLAIMED_REASON).apply();
    }

    static String activeReclaimBanner(SharedPreferences prefs, long nowMs) {
        if (prefs == null) return "";
        return recentSystemReclaimBanner(
                prefs.getLong(KEY_LAST_RECLAIMED_AT_MS, 0L),
                prefs.getString(KEY_LAST_RECLAIMED_REASON, ""),
                nowMs);
    }
}
