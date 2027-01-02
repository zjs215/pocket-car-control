package com.otrong.carcontrol.phone;

import android.Manifest;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.app.KeyguardManager;
import android.app.usage.UsageStatsManager;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.UserHandle;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Pattern;

/**
 * High-density zero-PII diagnostic probes and in-memory telemetry blackboxes attached to the
 * feedback diagnostic bundle ({@code .txt}).
 *
 * <p>Covers five forensic blind spots without expanding gateway payload limits or requiring R2:
 * <ol>
 *   <li>Dual-app keep-alive, standby bucket, permission, {@code FLAG_STOPPED}, and Android 11+
 *       historical process exit reasons ({@link ApplicationExitInfo}).</li>
 *   <li>Target official package full {@code AppWidgetProvider} inventory, dp/grid dimensions, and
 *       receiver broadcast permission locks.</li>
 *   <li>Active brand rule fingerprint ({@code .brandpack} version/SHA-256), foreground-launch /
 *       confirmation switches, fleet count, and anti-crossover anchor verdict.</li>
 *   <li>Pre-click to post-click control observation micro-window diff ring buffer.</li>
 *   <li>Throttled 3-minute Bluetooth Key RSSI trajectory, 15-minute in-memory per-service/session
 *       screen/unlock/Doze/rescan causal lifecycle ring, &amp; 30-frame wearable wire mini-log.</li>
 * </ol>
 */
final class FeedbackDiagnosticProbes {
    static final int STANDBY_BUCKET_ACTIVE = 10;
    static final int STANDBY_BUCKET_WORKING_SET = 20;
    static final int STANDBY_BUCKET_FREQUENT = 30;
    static final int STANDBY_BUCKET_RARE = 40;
    static final int STANDBY_BUCKET_RESTRICTED = 45;
    static final int STANDBY_BUCKET_NEVER = 50;

    static final int MAX_HISTORICAL_EXITS = 3;
    static final int MAX_CONTROL_TRACES = 10;
    static final int MAX_BLE_RSSI_SAMPLES = 36;
    static final long BLE_SAMPLE_WINDOW_MS = 3L * 60L * 1_000L;
    static final long BLE_SAMPLE_MIN_INTERVAL_MS = 1_500L;
    static final int BLE_SAMPLE_SIGNIFICANT_DELTA_DB = 4;
    static final int MAX_BLE_LIFECYCLE_EVENTS = 32;
    static final long BLE_LIFECYCLE_WINDOW_MS = 15L * 60L * 1_000L;
    static final long BLE_LIFECYCLE_DEDUP_MS = 3_000L;
    static final long BLE_STEADY_STATE_MIN_INTERVAL_MS = 60_000L;
    static final long SCREEN_WAKE_CAUSAL_WINDOW_MS = 8_000L;
    static final long POST_WAKE_STAGE_WINDOW_MS = 30_000L;
    static final int MAX_WEAR_WIRE_EVENTS = 30;

    static final String MARKER_SCREEN_OFF = "screen_off";
    static final String MARKER_AUDIO_DISC_REARM = "audio_disc_rearm_near";
    static final String MARKER_WALK_START = "walk_gate_start";
    static final String MARKER_WALK_LOCK = "walk_gate_lock";
    static final String MARKER_WALK_TIMEOUT = "walk_gate_timeout_abandon";
    static final String MARKER_AJAR_DEFER = "ajar_defer_lock";
    static final String MARKER_SCREEN_ON = "screen_on";
    static final String MARKER_USER_PRESENT = "user_present";
    static final String MARKER_DOZE_ENTER = "doze_enter";
    static final String MARKER_DOZE_EXIT = "doze_exit";
    static final String MARKER_SCREEN_ON_RECOVERY = "screen_on_recovery";
    static final String MARKER_DOZE_EXIT_RECOVERY = "doze_exit_recovery";
    static final String MARKER_WAKE_FIRST_SAMPLE = "wake_first_sample";
    static final String MARKER_WAKE_KEY_CONNECTED = "wake_key_connected";
    static final String MARKER_SCREEN_OFF_NO_HW_FILTER = "screen_off_no_hw_filter";
    static final String MARKER_BONDED_HW_FILTER_FALLBACK = "bonded_hw_filter_fallback";
    static final String MARKER_POCKET_SUPPRESSED = "pocket_suppressed";
    static final String MARKER_LOW_POWER_BACKOFF = "low_power_backoff";
    static final String MARKER_BALANCED_AWAY_KEEP = "balanced_away_keep";
    static final String MARKER_PROBE_PASSIVE_FALLBACK = "probe_passive_fallback";

    static final TimeZone BEIJING_TIME_ZONE = TimeZone.getTimeZone("GMT+08:00");

    private static final Pattern CN_PLATE_PATTERN = Pattern.compile(
            "[京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼][A-HJ-NP-Z][·\\-\\s]?[A-HJ-NP-Z0-9]{5,6}");
    private static final Pattern VOLATILE_RSSI_TOKEN_PATTERN = Pattern.compile(
            "(?i)\\brssi=[-+]?\\d+\\s*dBm\\b");

    private static SimpleDateFormat beijingFormat(String pattern) {
        SimpleDateFormat fmt = new SimpleDateFormat(pattern, Locale.US);
        fmt.setTimeZone(BEIJING_TIME_ZONE);
        return fmt;
    }

    record HistoricalExitEntry(
            long timestampMs,
            int reasonCode,
            String reasonLabel,
            int importance,
            long pssKb,
            String description
    ) {}

    record HostKeepAliveHealth(
            String romDisplay,
            String romCode,
            boolean batteryUnrestricted,
            int standbyBucket,
            boolean backgroundRestricted,
            boolean notificationListenerGranted,
            boolean wearNotificationBlocked,
            boolean bluetoothConnectGranted,
            boolean bluetoothScanGranted,
            boolean fineLocationGranted,
            boolean hideFromRecents,
            boolean vendorChecklistConfirmed,
            List<HistoricalExitEntry> historicalExits
    ) {}

    record TargetOfficialAppHealth(
            String packageName,
            String appName,
            boolean installed,
            String versionName,
            long versionCode,
            boolean batteryUnrestricted,
            boolean appEnabled,
            boolean forceStopped
    ) {}

    record TargetWidgetProviderSpec(
            String providerClass,
            String gridSummary,
            String initialLayout,
            boolean hasConfigure,
            boolean enabled,
            boolean exported,
            String receiverPermission
    ) {}

    record ShizukuDiagnosticDigest(
            String stateLabel,
            boolean jumpSwitchEnabled,
            boolean installed,
            String versionSummary,
            boolean serviceRunning,
            int serviceVersion,
            boolean authorized,
            String serviceMode,
            String lastStageSummary
    ) {
        ShizukuDiagnosticDigest(
                String stateLabel,
                boolean jumpSwitchEnabled,
                boolean installed,
                String versionSummary,
                boolean serviceRunning,
                int serviceVersion,
                boolean authorized,
                String serviceMode) {
            this(stateLabel, jumpSwitchEnabled, installed, versionSummary,
                    serviceRunning, serviceVersion, authorized, serviceMode, "");
        }

        ShizukuDiagnosticDigest {
            stateLabel = (stateLabel == null || stateLabel.trim().isEmpty()) ? "未采集" : stateLabel.trim();
            versionSummary = (versionSummary == null || versionSummary.trim().isEmpty()) ? "-" : versionSummary.trim();
            serviceMode = (serviceMode == null || serviceMode.trim().isEmpty()) ? "-" : serviceMode.trim();
            lastStageSummary = lastStageSummary == null ? "" : lastStageSummary.trim();
        }

        static ShizukuDiagnosticDigest fromSnapshot(ShizukuJump.PrereqSnapshot snap) {
            return fromSnapshot(snap, "");
        }

        static ShizukuDiagnosticDigest fromSnapshot(ShizukuJump.PrereqSnapshot snap, String lastStageSummary) {
            if (snap == null) return null;
            return new ShizukuDiagnosticDigest(
                    snap.state().shortLabel(),
                    snap.jumpSwitchEnabled(),
                    snap.installed(),
                    snap.formattedPackageVersion(),
                    snap.serviceRunning(),
                    snap.serviceVersion(),
                    snap.authorized(),
                    snap.formattedServiceMode(),
                    lastStageSummary);
        }
    }

    record ActiveConfigDigest(
            String brandId,
            String brandName,
            boolean externalPack,
            int packVersion,
            String packShaPrefix,
            boolean readOnly,
            boolean twoWheel,
            boolean armed,
            boolean deferredAuth,
            boolean packDeclaresForegroundLaunch,
            boolean userForegroundLaunchEnabled,
            boolean strictRefreshEnabled,
            boolean switchStateCheckEnabled,
            String highRiskLockscreenMode,
            boolean miHomeVoiceEnabled,
            boolean oppoVoiceEnabled,
            int fleetCount,
            String protectionBadge,
            String antiCrossoverVerdict,
            String wearDialCarMode,
            int wearDialOrderedSlots,
            int wearDialHiddenSlots,
            String wearDialRingStyle,
            String installChannel,
            ShizukuDiagnosticDigest shizuku
    ) {
        ActiveConfigDigest(
                String brandId,
                String brandName,
                boolean externalPack,
                int packVersion,
                String packShaPrefix,
                boolean readOnly,
                boolean twoWheel,
                boolean armed,
                boolean deferredAuth,
                boolean packDeclaresForegroundLaunch,
                boolean userForegroundLaunchEnabled,
                boolean strictRefreshEnabled,
                boolean switchStateCheckEnabled,
                String highRiskLockscreenMode,
                boolean miHomeVoiceEnabled,
                boolean oppoVoiceEnabled,
                int fleetCount,
                String protectionBadge,
                String antiCrossoverVerdict,
                String wearDialCarMode,
                int wearDialOrderedSlots,
                int wearDialHiddenSlots) {
            this(brandId, brandName, externalPack, packVersion, packShaPrefix, readOnly, twoWheel,
                    armed, deferredAuth, packDeclaresForegroundLaunch, userForegroundLaunchEnabled,
                    strictRefreshEnabled, switchStateCheckEnabled, highRiskLockscreenMode,
                    miHomeVoiceEnabled, oppoVoiceEnabled, fleetCount, protectionBadge,
                    antiCrossoverVerdict, wearDialCarMode, wearDialOrderedSlots, wearDialHiddenSlots,
                    WearDialConfig.RingStyle.NONE.id, WearInstallerLink.CHANNEL_STABLE, null);
        }

        ActiveConfigDigest(
                String brandId,
                String brandName,
                boolean externalPack,
                int packVersion,
                String packShaPrefix,
                boolean readOnly,
                boolean twoWheel,
                boolean armed,
                boolean deferredAuth,
                boolean packDeclaresForegroundLaunch,
                boolean userForegroundLaunchEnabled,
                boolean strictRefreshEnabled,
                boolean switchStateCheckEnabled,
                String highRiskLockscreenMode,
                boolean miHomeVoiceEnabled,
                boolean oppoVoiceEnabled,
                int fleetCount,
                String protectionBadge,
                String antiCrossoverVerdict,
                String wearDialCarMode,
                int wearDialOrderedSlots,
                int wearDialHiddenSlots,
                String wearDialRingStyle,
                String installChannel) {
            this(brandId, brandName, externalPack, packVersion, packShaPrefix, readOnly, twoWheel,
                    armed, deferredAuth, packDeclaresForegroundLaunch, userForegroundLaunchEnabled,
                    strictRefreshEnabled, switchStateCheckEnabled, highRiskLockscreenMode,
                    miHomeVoiceEnabled, oppoVoiceEnabled, fleetCount, protectionBadge,
                    antiCrossoverVerdict, wearDialCarMode, wearDialOrderedSlots, wearDialHiddenSlots,
                    wearDialRingStyle, installChannel, null);
        }

        ActiveConfigDigest {
            wearDialRingStyle = (wearDialRingStyle == null || wearDialRingStyle.trim().isEmpty())
                    ? WearDialConfig.RingStyle.NONE.id : wearDialRingStyle.trim();
            installChannel = (installChannel == null || installChannel.trim().isEmpty())
                    ? WearInstallerLink.CHANNEL_STABLE : installChannel.trim();
        }
    }

    enum ControlTraceOutcome {
        IN_FLIGHT("观测中"),
        WIDGET_UPDATED("组件已回刷"),
        OFFICIAL_FAILURE("官方报错回执"),
        CONFIRM_OVERLAY("弹出确认层"),
        TIMEOUT_NO_FRAME("超时无新帧"),
        DISPATCH_BLOCKED("点击未派发"),
        CANCELLED("观测中断");

        final String label;

        ControlTraceOutcome(String label) {
            this.label = label;
        }
    }

    record ControlMicroTrace(
            long traceId,
            long dispatchedAtMs,
            String entry,
            String actionId,
            String slot,
            boolean foregroundLaunch,
            boolean screenInteractive,
            boolean keyguardLocked,
            long preRevision,
            long preOfficialUpdatedAtMs,
            String preMotion,
            String preSlotState,
            boolean completed,
            long elapsedMs,
            ControlTraceOutcome outcome,
            long postRevision,
            long postOfficialUpdatedAtMs,
            String postMotion,
            String postSlotState,
            String officialFailureToken,
            String note
    ) {}

    record BleRssiSample(
            long wallTimeMs,
            String engineTag,
            String scanState,
            boolean connected,
            int rssiDbm,
            String bandLabel
    ) {}

    record BleLifecycleEvent(
            long wallTimeMs,
            String engineTag,
            long sessionId,
            String marker,
            String detail
    ) {
        BleLifecycleEvent(long wallTimeMs, String engineTag, String marker, String detail) {
            this(wallTimeMs, engineTag, 0L, marker, detail);
        }
    }

    record BleKeyEnvironmentHeader(
            String activeEngine,
            boolean monitoringActive,
            boolean unlockEnabled,
            boolean lockEnabled,
            String lockMode,
            String profileSummary,
            boolean pocketUnlockEnabled,
            boolean washModeActive,
            boolean carAudioConfigured,
            int missingPermissionCount
    ) {}

    record WearWireEvent(
            long wallTimeMs,
            boolean inbound,
            String transport,
            String shortNode,
            String msgType,
            String detail
    ) {}

    private final ControlMicroTraceRing controlTraces = new ControlMicroTraceRing();
    private final BleRssiSampleRing bleRssiRing = new BleRssiSampleRing();
    private final BleLifecycleEventRing bleLifecycleRing = new BleLifecycleEventRing();
    private final WearWireEventRing wearWireRing = new WearWireEventRing();

    ControlMicroTraceRing controlTraces() {
        return controlTraces;
    }

    BleRssiSampleRing bleRssiRing() {
        return bleRssiRing;
    }

    BleLifecycleEventRing bleLifecycleRing() {
        return bleLifecycleRing;
    }

    WearWireEventRing wearWireRing() {
        return wearWireRing;
    }

    static boolean isKeyguardLockedSafe(Context context) {
        if (context == null) return false;
        try {
            KeyguardManager km = context.getSystemService(KeyguardManager.class);
            return km != null && km.isKeyguardLocked();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    static void recordBleLifecycle(GarageApp app, String engineTag, String marker, String detail) {
        recordBleLifecycle(app, engineTag, 0L, marker, detail);
    }

    static void recordBleLifecycle(GarageApp app, String engineTag, long sessionId, String marker, String detail) {
        if (app == null || app.diagnosticProbes == null) return;
        app.diagnosticProbes.bleLifecycleRing().recordEvent(
                System.currentTimeMillis(), engineTag, sessionId, marker, detail);
    }

    static void recordBlePostWakeSample(GarageApp app, String engineTag, long sessionId, String source, int rssiDbm) {
        if (app == null || app.diagnosticProbes == null) return;
        app.diagnosticProbes.bleLifecycleRing().recordPostWakeFirstSample(
                System.currentTimeMillis(), engineTag, sessionId, source, rssiDbm);
    }

    static void recordBlePostWakeKeyConnected(GarageApp app, String engineTag, long sessionId, boolean keyguardLocked) {
        if (app == null || app.diagnosticProbes == null) return;
        app.diagnosticProbes.bleLifecycleRing().recordPostWakeKeyConnected(
                System.currentTimeMillis(), engineTag, sessionId, keyguardLocked);
    }

    static String sanitizeDiagnosticText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String cleaned = CrashRecoveryStore.sanitizeCrashLine(raw);
        return CN_PLATE_PATTERN.matcher(cleaned).replaceAll("[PLATE_REDACTED]");
    }

    static String standbyBucketLabel(int bucket) {
        if (bucket <= 0) return "未知";
        if (bucket <= STANDBY_BUCKET_ACTIVE) return "ACTIVE(活跃=" + bucket + ")";
        if (bucket <= STANDBY_BUCKET_WORKING_SET) return "WORKING_SET(工作集=" + bucket + ")";
        if (bucket <= STANDBY_BUCKET_FREQUENT) return "FREQUENT(常用=" + bucket + ")";
        if (bucket <= STANDBY_BUCKET_RARE) return "RARE(罕用受限=" + bucket + ")";
        if (bucket <= STANDBY_BUCKET_RESTRICTED) return "RESTRICTED(严格受限=" + bucket + ")";
        return "NEVER(静默=" + bucket + ")";
    }

    static String shortenClassName(String packageName, String fqcn) {
        if (fqcn == null || fqcn.isBlank()) return "-";
        String trimmed = fqcn.trim();
        if (packageName != null && !packageName.isBlank() && trimmed.startsWith(packageName + ".")) {
            return trimmed.substring(packageName.length());
        }
        return trimmed;
    }

    static boolean isPrivateReceiverPermission(String permission) {
        if (permission == null || permission.isBlank()) return false;
        String perm = permission.trim();
        return !perm.startsWith("android.permission.");
    }

    static String formatKeepAliveSection(HostKeepAliveHealth host, TargetOfficialAppHealth target) {
        return formatKeepAliveSection(host, target, null);
    }

    static String formatKeepAliveSection(HostKeepAliveHealth host,
                                         TargetOfficialAppHealth target,
                                         JumpPermissionInspector.AuditReport jumpPerms) {
        StringBuilder out = new StringBuilder();
        if (host != null) {
            out.append("宿主ROM: ").append(sanitizeDiagnosticText(host.romDisplay()))
                    .append(" [").append(host.romCode()).append("]")
                    .append(" | 电池无限制: ").append(host.batteryUnrestricted())
                    .append(" | 待机分桶: ").append(standbyBucketLabel(host.standbyBucket()))
                    .append(" | 后台受限: ").append(host.backgroundRestricted()).append('\n');
            out.append("宿主权限: 通知监听=").append(host.notificationListenerGranted())
                    .append(" | 常驻通知受阻=").append(host.wearNotificationBlocked())
                    .append(" | 蓝牙连接=").append(host.bluetoothConnectGranted())
                    .append(" | 蓝牙扫描=").append(host.bluetoothScanGranted())
                    .append(" | 精确定位=").append(host.fineLocationGranted())
                    .append(" | 隐藏最近任务=").append(host.hideFromRecents())
                    .append(" | 保活清单已确认=").append(host.vendorChecklistConfirmed()).append('\n');
            List<HistoricalExitEntry> exits = host.historicalExits();
            if (exits == null || exits.isEmpty()) {
                out.append("历史进程退出: 无记录(或系统<Android 11)\n");
            } else {
                SimpleDateFormat fmt = beijingFormat("MM-dd HH:mm:ss");
                out.append("历史进程退出(近").append(exits.size()).append("次):\n");
                for (HistoricalExitEntry e : exits) {
                    out.append("  * [").append(e.timestampMs() > 0L ? fmt.format(new Date(e.timestampMs())) : "-")
                            .append("] ").append(e.reasonLabel())
                            .append("(code=").append(e.reasonCode())
                            .append(", imp=").append(e.importance());
                    if (e.pssKb() > 0L) {
                        out.append(", pss=").append(e.pssKb() / 1024L).append("MB");
                    }
                    out.append(')');
                    if (e.description() != null && !e.description().isBlank()) {
                        out.append(" — ").append(sanitizeDiagnosticText(e.description()));
                    }
                    out.append('\n');
                }
            }
        }
        if (target != null && target.packageName() != null && !target.packageName().isBlank()) {
            out.append("车企App: ").append(sanitizeDiagnosticText(target.appName()))
                    .append(" (").append(sanitizeDiagnosticText(target.packageName())).append(')');
            if (!target.installed()) {
                out.append(" | 已安装: false [!] 本机未检测到该官方包\n");
            } else {
                out.append(" | 版本: ").append(sanitizeDiagnosticText(target.versionName()))
                        .append(" (").append(target.versionCode()).append(')')
                        .append(" | 电池无限制: ").append(target.batteryUnrestricted())
                        .append(" | 启用: ").append(target.appEnabled())
                        .append(" | 强行停止态(STOPPED): ").append(target.forceStopped());
                if (target.forceStopped()) {
                    out.append(" [!] 处于强行停止态，需先打开一次官方App才能接收组件广播");
                }
                if (!target.appEnabled()) {
                    out.append(" [!] 处于系统停用/冻结态，桌面图标与小组件均被系统屏蔽，需先在系统应用设置中启用");
                }
                out.append('\n');
            }
        }
        if (jumpPerms != null) {
            out.append(JumpPermissionInspector.formatDiagnosticLines(jumpPerms));
        }
        return out.toString();
    }

    static String formatTargetProviderCatalogSection(String packageName,
                                                     boolean packageInstalled,
                                                     List<TargetWidgetProviderSpec> specs) {
        if (packageName == null || packageName.isBlank()) {
            return "未选择目标车企包\n";
        }
        if (!packageInstalled) {
            return "目标包 " + sanitizeDiagnosticText(packageName) + " 未安装，跳过组件扫描\n";
        }
        if (specs == null || specs.isEmpty()) {
            return "目标包 " + sanitizeDiagnosticText(packageName)
                    + ": [!] 未注册任何桌面 AppWidgetProvider（官方原包无桌面小组件）\n";
        }
        StringBuilder out = new StringBuilder();
        out.append("目标包 ").append(sanitizeDiagnosticText(packageName))
                .append(" 共发现 ").append(specs.size()).append(" 个桌面组件:\n");
        for (TargetWidgetProviderSpec spec : specs) {
            out.append("  - ").append(shortenClassName(packageName, spec.providerClass()))
                    .append(" | 规格=").append(spec.gridSummary().isEmpty() ? "-" : spec.gridSummary())
                    .append(" | 初始布局=").append(spec.initialLayout().isEmpty() ? "-" : spec.initialLayout())
                    .append(" | 配置页=").append(spec.hasConfigure())
                    .append(" | 启用=").append(spec.enabled());
            if (!spec.exported()) {
                out.append(" | exported=false");
            }
            if (spec.receiverPermission() != null && !spec.receiverPermission().isBlank()) {
                out.append(" | 广播权限=").append(sanitizeDiagnosticText(spec.receiverPermission()));
                if (isPrivateReceiverPermission(spec.receiverPermission())) {
                    out.append(" [私有广播锁]");
                }
            }
            out.append('\n');
        }
        return out.toString();
    }

    static String formatActiveConfigDigestSection(ActiveConfigDigest d) {
        if (d == null) return "暂无配置摘要\n";
        StringBuilder out = new StringBuilder();
        out.append("规则来源: ").append(d.brandId()).append(" (").append(sanitizeDiagnosticText(d.brandName())).append(") | ")
                .append(d.externalPack() ? "EXTERNAL_PACK" : "BUILTIN");
        if (d.externalPack()) {
            out.append(" v").append(d.packVersion())
                    .append(" sha=").append(d.packShaPrefix().isEmpty() ? "-" : d.packShaPrefix());
        }
        out.append(" | 只读=").append(d.readOnly())
                .append(" | 两轮=").append(d.twoWheel()).append('\n');
        out.append("控车策略: 授权=").append(d.armed())
                .append("(待恢复=").append(d.deferredAuth()).append(')')
                .append(" | 前台拉起=包声明:").append(d.packDeclaresForegroundLaunch())
                .append("/开关:").append(d.userForegroundLaunchEnabled())
                .append(" | 严格刷新=").append(d.strictRefreshEnabled())
                .append(" | 状态核对=").append(d.switchStateCheckEnabled())
                .append(" | 锁屏高敏=").append(d.highRiskLockscreenMode()).append('\n');
        if (d.shizuku() != null) {
            ShizukuDiagnosticDigest sz = d.shizuku();
            out.append("Shizuku增强: 三态=").append(sanitizeDiagnosticText(sz.stateLabel()))
                    .append(" | 增强开关=").append(sz.jumpSwitchEnabled())
                    .append(" | 允许跳转开关=").append(d.userForegroundLaunchEnabled())
                    .append("(包声明=").append(d.packDeclaresForegroundLaunch()).append(')')
                    .append(" | 已安装=").append(sz.installed())
                    .append(" | 版本=").append(sanitizeDiagnosticText(sz.versionSummary()))
                    .append(" | 服务运行=").append(sz.serviceRunning());
            if (sz.serviceRunning() && sz.serviceVersion() > 0) {
                out.append("(v").append(sz.serviceVersion()).append(')');
            }
            out.append(" | 已授权=").append(sz.authorized())
                    .append(" | 模式=").append(sanitizeDiagnosticText(sz.serviceMode()))
                    .append('\n');
            if (!sz.lastStageSummary().isEmpty()) {
                out.append("Shizuku临时屏阶段: ").append(sanitizeDiagnosticText(sz.lastStageSummary())).append('\n');
            }
        }
        out.append("多车与表盘: 车库数=").append(d.fleetCount())
                .append(" | 防串车=").append(sanitizeDiagnosticText(d.protectionBadge()))
                .append('/').append(d.antiCrossoverVerdict())
                .append(" | 语音(米家/小布)=").append(d.miHomeVoiceEnabled()).append('/').append(d.oppoVoiceEnabled())
                .append(" | 表盘车图=").append(d.wearDialCarMode())
                .append("(排序").append(d.wearDialOrderedSlots()).append("/隐藏")
                .append(d.wearDialHiddenSlots()).append(')')
                .append(" | 表盘外圈=").append(sanitizeDiagnosticText(d.wearDialRingStyle()))
                .append(" | installChannel=").append(sanitizeDiagnosticText(d.installChannel()))
                .append('\n');
        return out.toString();
    }

    /**
     * Thread-safe bounded ring buffer capturing pre-click and post-click widget telemetry across
     * the 0–9s observation window after any control command.
     */
    static final class ControlMicroTraceRing {
        private final Map<Long, ControlMicroTrace> traces = new LinkedHashMap<>();
        private long nextTraceId = 1L;

        synchronized long beginTrace(long dispatchedAtMs,
                                     String entry,
                                     String actionId,
                                     String slot,
                                     boolean foregroundLaunch,
                                     boolean screenInteractive,
                                     boolean keyguardLocked,
                                     long preRevision,
                                     long preOfficialUpdatedAtMs,
                                     String preMotion,
                                     String preSlotState) {
            long id = nextTraceId++;
            ControlMicroTrace trace = new ControlMicroTrace(
                    id,
                    dispatchedAtMs,
                    safeToken(entry),
                    safeToken(actionId),
                    safeToken(slot),
                    foregroundLaunch,
                    screenInteractive,
                    keyguardLocked,
                    preRevision,
                    preOfficialUpdatedAtMs,
                    sanitizeDiagnosticText(preMotion),
                    safeToken(preSlotState),
                    false,
                    0L,
                    ControlTraceOutcome.IN_FLIGHT,
                    preRevision,
                    preOfficialUpdatedAtMs,
                    sanitizeDiagnosticText(preMotion),
                    safeToken(preSlotState),
                    "",
                    "");
            putBounded(trace);
            return id;
        }

        synchronized void recordImmediateBlocked(long dispatchedAtMs,
                                                 String entry,
                                                 String actionId,
                                                 String slot,
                                                 boolean foregroundLaunch,
                                                 boolean screenInteractive,
                                                 boolean keyguardLocked,
                                                 String reason) {
            long id = nextTraceId++;
            ControlMicroTrace trace = new ControlMicroTrace(
                    id,
                    dispatchedAtMs,
                    safeToken(entry),
                    safeToken(actionId),
                    safeToken(slot),
                    foregroundLaunch,
                    screenInteractive,
                    keyguardLocked,
                    0L,
                    0L,
                    "",
                    "",
                    true,
                    0L,
                    ControlTraceOutcome.DISPATCH_BLOCKED,
                    0L,
                    0L,
                    "",
                    "",
                    "",
                    sanitizeDiagnosticText(reason));
            putBounded(trace);
        }

        synchronized void finishTrace(long traceId,
                                      long finishedAtMs,
                                      ControlTraceOutcome outcome,
                                      long postRevision,
                                      long postOfficialUpdatedAtMs,
                                      String postMotion,
                                      String postSlotState,
                                      String officialFailureToken,
                                      String note) {
            ControlMicroTrace existing = traces.get(traceId);
            if (existing == null || existing.completed()) return;
            long elapsed = Math.max(0L, finishedAtMs - existing.dispatchedAtMs());
            ControlMicroTrace updated = new ControlMicroTrace(
                    existing.traceId(),
                    existing.dispatchedAtMs(),
                    existing.entry(),
                    existing.actionId(),
                    existing.slot(),
                    existing.foregroundLaunch(),
                    existing.screenInteractive(),
                    existing.keyguardLocked(),
                    existing.preRevision(),
                    existing.preOfficialUpdatedAtMs(),
                    existing.preMotion(),
                    existing.preSlotState(),
                    true,
                    elapsed,
                    outcome == null ? ControlTraceOutcome.WIDGET_UPDATED : outcome,
                    postRevision,
                    postOfficialUpdatedAtMs,
                    sanitizeDiagnosticText(postMotion),
                    safeToken(postSlotState),
                    sanitizeDiagnosticText(officialFailureToken),
                    sanitizeDiagnosticText(note));
            traces.put(traceId, updated);
        }

        synchronized List<ControlMicroTrace> snapshot() {
            return new ArrayList<>(traces.values());
        }

        synchronized void clear() {
            traces.clear();
        }

        private void putBounded(ControlMicroTrace trace) {
            traces.put(trace.traceId(), trace);
            while (traces.size() > MAX_CONTROL_TRACES) {
                Long eldest = traces.keySet().iterator().next();
                traces.remove(eldest);
            }
        }

        String formatSection() {
            List<ControlMicroTrace> list = snapshot();
            if (list.isEmpty()) {
                return "本次会话暂无控车微窗口采样\n";
            }
            SimpleDateFormat timeFmt = beijingFormat("HH:mm:ss.SSS");
            StringBuilder out = new StringBuilder();
            for (int i = list.size() - 1; i >= 0; i--) {
                ControlMicroTrace t = list.get(i);
                out.append('[').append(timeFmt.format(new Date(t.dispatchedAtMs()))).append("] ")
                        .append(t.entry()).append(" | ").append(t.actionId());
                if (!t.slot().isEmpty() && !"-".equals(t.slot())) {
                    out.append('@').append(t.slot());
                }
                out.append(" | 亮屏=").append(t.screenInteractive())
                        .append("/锁屏=").append(t.keyguardLocked())
                        .append("/跳前台=").append(t.foregroundLaunch())
                        .append(" -> ").append(t.outcome().label);
                if (t.completed()) {
                    out.append(" (+").append(t.elapsedMs()).append("ms");
                    long revDelta = Math.max(0L, t.postRevision() - t.preRevision());
                    out.append(", 帧rev+").append(revDelta);
                    if (t.preOfficialUpdatedAtMs() > 0L || t.postOfficialUpdatedAtMs() > 0L) {
                        boolean tsAdvanced = t.postOfficialUpdatedAtMs() > t.preOfficialUpdatedAtMs();
                        out.append(tsAdvanced ? ", 官方时间已推进" : ", 官方时间未动");
                    }
                    out.append(')');
                }
                if (!t.preSlotState().isEmpty() || !t.postSlotState().isEmpty()) {
                    out.append(" | 槽态:").append(emptyDash(t.preSlotState()))
                            .append("→").append(emptyDash(t.postSlotState()));
                }
                if (!t.preMotion().isEmpty() || !t.postMotion().isEmpty()) {
                    String preM = emptyDash(t.preMotion());
                    String postM = emptyDash(t.postMotion());
                    out.append(" | 状态文:").append(preM.equals(postM) ? preM : (preM + "→" + postM));
                }
                if (!t.officialFailureToken().isEmpty()) {
                    out.append(" | 报错词=").append(t.officialFailureToken());
                }
                if (!t.note().isEmpty()) {
                    out.append(" | ").append(t.note());
                }
                out.append('\n');
            }
            return out.toString();
        }
    }

    /**
     * Thread-safe throttled 3-minute RSSI trajectory ring buffer for Bluetooth Proximity Key.
     */
    static final class BleRssiSampleRing {
        private final List<BleRssiSample> samples = new ArrayList<>();

        synchronized void recordSample(long wallTimeMs,
                                       String engineTag,
                                       String scanState,
                                       boolean connected,
                                       int rssiDbm,
                                       String bandLabel) {
            if (wallTimeMs <= 0L) return;
            String cleanEngine = safeToken(engineTag);
            String cleanScan = sanitizeDiagnosticText(scanState);
            String cleanBand = sanitizeDiagnosticText(bandLabel);

            pruneExpiredLocked(wallTimeMs);
            if (!samples.isEmpty()) {
                BleRssiSample prev = samples.get(samples.size() - 1);
                boolean sameState = prev.connected() == connected
                        && prev.engineTag().equals(cleanEngine)
                        && prev.scanState().equals(cleanScan)
                        && prev.bandLabel().equals(cleanBand);
                long dt = wallTimeMs - prev.wallTimeMs();
                int dRssi = Math.abs(rssiDbm - prev.rssiDbm());
                if (sameState && dt >= 0L && dt < BLE_SAMPLE_MIN_INTERVAL_MS
                        && dRssi < BLE_SAMPLE_SIGNIFICANT_DELTA_DB) {
                    return;
                }
            }
            samples.add(new BleRssiSample(wallTimeMs, cleanEngine, cleanScan, connected, rssiDbm, cleanBand));
            while (samples.size() > MAX_BLE_RSSI_SAMPLES) {
                samples.remove(0);
            }
        }

        private void pruneExpiredLocked(long nowMs) {
            samples.removeIf(s -> nowMs > s.wallTimeMs() && (nowMs - s.wallTimeMs()) > BLE_SAMPLE_WINDOW_MS);
        }

        synchronized List<BleRssiSample> snapshot(long nowMs) {
            if (nowMs > 0L) pruneExpiredLocked(nowMs);
            return List.copyOf(samples);
        }

        synchronized void clear() {
            samples.clear();
        }

        String formatSection(BleKeyEnvironmentHeader header, long nowMs) {
            return formatSection(header, null, nowMs);
        }

        String formatSection(BleKeyEnvironmentHeader header, BleLifecycleEventRing lifecycleRing, long nowMs) {
            StringBuilder out = new StringBuilder();
            if (header != null) {
                out.append("引擎=").append(emptyDash(header.activeEngine()))
                        .append(" | 监测中=").append(header.monitoringActive())
                        .append(" | 自动解锁/闭锁=").append(header.unlockEnabled())
                        .append('/').append(header.lockEnabled())
                        .append(" | 锁键模式=").append(emptyDash(header.lockMode()))
                        .append(" | 缺失权限数=").append(header.missingPermissionCount()).append('\n');
                out.append("档位与补偿: ").append(emptyDash(sanitizeDiagnosticText(header.profileSummary())))
                        .append(" | 口袋补偿=").append(header.pocketUnlockEnabled())
                        .append(" | 洗车模式=").append(header.washModeActive())
                        .append(" | 关联车载蓝牙=").append(header.carAudioConfigured()).append('\n');
            }
            List<BleRssiSample> recent = snapshot(nowMs);
            if (recent.isEmpty()) {
                out.append("近 3 分钟 RSSI 轨迹: 暂无测距样本\n");
            } else {
                int minDbm = Integer.MAX_VALUE;
                int maxDbm = Integer.MIN_VALUE;
                for (BleRssiSample s : recent) {
                    if (s.rssiDbm() < minDbm) minDbm = s.rssiDbm();
                    if (s.rssiDbm() > maxDbm) maxDbm = s.rssiDbm();
                }
                out.append("近 3 分钟 RSSI 轨迹 (").append(recent.size())
                        .append(" 点, 范围 ").append(minDbm).append("~").append(maxDbm).append(" dBm) [UTC+8]:\n");
                SimpleDateFormat fmt = beijingFormat("HH:mm:ss");
                StringBuilder row = new StringBuilder("  ");
                int col = 0;
                for (int i = recent.size() - 1; i >= 0; i--) {
                    BleRssiSample s = recent.get(i);
                    if (col > 0) row.append(" | ");
                    row.append(fmt.format(new Date(s.wallTimeMs())))
                            .append(' ')
                            .append(s.connected() ? "GATT:" : "ADV:")
                            .append(s.rssiDbm()).append("dBm");
                    if (!s.bandLabel().isEmpty()) {
                        row.append('(').append(s.bandLabel()).append(')');
                    }
                    col++;
                    if (col == 3 || i == 0) {
                        out.append(row).append('\n');
                        row.setLength(0);
                        row.append("  ");
                        col = 0;
                    }
                }
            }
            if (lifecycleRing != null) {
                out.append(lifecycleRing.formatSection(nowMs));
            }
            return out.toString();
        }
    }

    /**
     * Thread-safe 15-minute in-memory BLE lifecycle &amp; wake causal ring buffer isolated per
     * {@code (engineTag, sessionId)}, separating locked screen-on ({@code screen_on}), phone
     * keyguard unlock ({@code user_present}), stale-scan recovery requests, first valid post-wake
     * samples ({@code wake_first_sample}), and post-wake key connections ({@code wake_key_connected}),
     * with state-normalized deduplication and rate-limiting (formatted in Beijing Time {@code UTC+8}).
     */
    static final class BleLifecycleEventRing {
        private static final int MAX_TRACKED_SESSIONS = 16;

        private static final class SessionWakeState {
            long lastScreenOnAtMs = -1L;
            boolean screenOnLockKnown;
            boolean lastScreenOnLocked;
            long lastUserPresentAtMs = -1L;
            long lastDozeExitAtMs = -1L;
            long lastScreenOnRecoveryReqAtMs = -1L;
            long lastDozeExitRecoveryReqAtMs = -1L;
            long lastWakeFirstSampleAtMs = -1L;
            long lastWakeKeyConnectedAtMs = -1L;
            long latestWakeAnchorMs = -1L;
            String latestWakeOrigin = "";
            boolean awaitingWakeFirstSample;
            boolean awaitingWakeKeyConnected;
            boolean recoveryReqInCurrentWake;
            boolean firstSampleFollowedRecoveryReq;
            final Map<String, String> activeSteadyByCategory = new LinkedHashMap<>();
            final Map<String, Long> lastSteadyAtByKey = new LinkedHashMap<>();
        }

        private final List<BleLifecycleEvent> events = new ArrayList<>();
        private final Map<String, SessionWakeState> sessionStates = new LinkedHashMap<>(8, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, SessionWakeState> eldest) {
                return size() > MAX_TRACKED_SESSIONS;
            }
        };

        synchronized void recordEvent(long wallTimeMs, String engineTag, String marker, String detail) {
            recordEvent(wallTimeMs, engineTag, 0L, marker, detail);
        }

        synchronized void recordEvent(long wallTimeMs,
                                      String engineTag,
                                      long sessionId,
                                      String marker,
                                      String detail) {
            if (wallTimeMs <= 0L) return;
            String cleanEngine = safeToken(engineTag);
            String cleanMarker = safeToken(marker);
            if (cleanMarker.isEmpty()) return;
            String cleanDetail = sanitizeDiagnosticText(detail);
            long cleanSession = Math.max(0L, sessionId);

            pruneExpiredLocked(wallTimeMs);
            SessionWakeState state = getOrCreateSessionLocked(cleanEngine, cleanSession);

            if (isSteadyStateMarker(cleanMarker)) {
                String category = steadyStateCategory(cleanMarker);
                String normalizedDetail = normalizeSteadyStateDetail(cleanDetail);
                String stateSignature = cleanMarker + "|" + normalizedDetail;
                String prevSignature = state.activeSteadyByCategory.get(category);
                Long lastAt = state.lastSteadyAtByKey.get(stateSignature);
                if (stateSignature.equals(prevSignature)) {
                    return;
                }
                if (lastAt != null && wallTimeMs >= lastAt
                        && (wallTimeMs - lastAt) < BLE_STEADY_STATE_MIN_INTERVAL_MS) {
                    state.activeSteadyByCategory.put(category, stateSignature);
                    return;
                }
                state.activeSteadyByCategory.put(category, stateSignature);
                state.lastSteadyAtByKey.put(stateSignature, wallTimeMs);
            } else {
                updateWakeStateLocked(state, cleanMarker, cleanDetail, wallTimeMs);
                if (!events.isEmpty()) {
                    BleLifecycleEvent last = events.get(events.size() - 1);
                    if (last.engineTag().equals(cleanEngine)
                            && last.sessionId() == cleanSession
                            && last.marker().equals(cleanMarker)
                            && cleanEquals(last.detail(), cleanDetail)
                            && wallTimeMs >= last.wallTimeMs()
                            && (wallTimeMs - last.wallTimeMs()) < BLE_LIFECYCLE_DEDUP_MS) {
                        return;
                    }
                }
            }

            appendBoundedLocked(new BleLifecycleEvent(wallTimeMs, cleanEngine, cleanSession, cleanMarker, cleanDetail));
        }

        synchronized void recordPostWakeFirstSample(long wallTimeMs,
                                                    String engineTag,
                                                    long sessionId,
                                                    String source,
                                                    int rssiDbm) {
            if (wallTimeMs <= 0L) return;
            String cleanEngine = safeToken(engineTag);
            long cleanSession = Math.max(0L, sessionId);
            SessionWakeState state = sessionStates.get(sessionKey(cleanEngine, cleanSession));
            if (state == null || !state.awaitingWakeFirstSample || state.latestWakeAnchorMs <= 0L) {
                return;
            }
            if (wallTimeMs < state.latestWakeAnchorMs
                    || (wallTimeMs - state.latestWakeAnchorMs) > POST_WAKE_STAGE_WINDOW_MS) {
                state.awaitingWakeFirstSample = false;
                return;
            }
            pruneExpiredLocked(wallTimeMs);
            state.awaitingWakeFirstSample = false;
            state.lastWakeFirstSampleAtMs = wallTimeMs;
            state.firstSampleFollowedRecoveryReq = state.recoveryReqInCurrentWake;
            String detail = "source=" + emptyDash(safeToken(source))
                    + ", rssi=" + rssiDbm + "dBm"
                    + ", after=" + emptyDash(state.latestWakeOrigin)
                    + "+" + (wallTimeMs - state.latestWakeAnchorMs) + "ms";
            appendBoundedLocked(new BleLifecycleEvent(
                    wallTimeMs, cleanEngine, cleanSession, MARKER_WAKE_FIRST_SAMPLE, detail));
        }

        synchronized void recordPostWakeKeyConnected(long wallTimeMs,
                                                     String engineTag,
                                                     long sessionId,
                                                     boolean keyguardLocked) {
            if (wallTimeMs <= 0L) return;
            String cleanEngine = safeToken(engineTag);
            long cleanSession = Math.max(0L, sessionId);
            SessionWakeState state = sessionStates.get(sessionKey(cleanEngine, cleanSession));
            if (state == null || !state.awaitingWakeKeyConnected || state.latestWakeAnchorMs <= 0L) {
                return;
            }
            if (wallTimeMs < state.latestWakeAnchorMs
                    || (wallTimeMs - state.latestWakeAnchorMs) > POST_WAKE_STAGE_WINDOW_MS) {
                state.awaitingWakeKeyConnected = false;
                return;
            }
            pruneExpiredLocked(wallTimeMs);
            state.awaitingWakeKeyConnected = false;
            state.lastWakeKeyConnectedAtMs = wallTimeMs;
            String detail = "locked=" + keyguardLocked
                    + ", after=" + emptyDash(state.latestWakeOrigin)
                    + "+" + (wallTimeMs - state.latestWakeAnchorMs) + "ms";
            appendBoundedLocked(new BleLifecycleEvent(
                    wallTimeMs, cleanEngine, cleanSession, MARKER_WAKE_KEY_CONNECTED, detail));
        }

        private void updateWakeStateLocked(SessionWakeState state,
                                           String cleanMarker,
                                           String cleanDetail,
                                           long wallTimeMs) {
            switch (cleanMarker) {
                case MARKER_SCREEN_OFF -> {
                    state.awaitingWakeFirstSample = false;
                    state.awaitingWakeKeyConnected = false;
                    state.recoveryReqInCurrentWake = false;
                    state.activeSteadyByCategory.clear();
                }
                case MARKER_SCREEN_ON -> {
                    state.lastScreenOnAtMs = wallTimeMs;
                    if (cleanDetail.contains("locked=true")) {
                        state.screenOnLockKnown = true;
                        state.lastScreenOnLocked = true;
                    } else if (cleanDetail.contains("locked=false")) {
                        state.screenOnLockKnown = true;
                        state.lastScreenOnLocked = false;
                    } else {
                        state.screenOnLockKnown = false;
                        state.lastScreenOnLocked = false;
                    }
                    state.latestWakeAnchorMs = wallTimeMs;
                    state.latestWakeOrigin = MARKER_SCREEN_ON;
                    state.awaitingWakeFirstSample = true;
                    state.awaitingWakeKeyConnected = true;
                    state.recoveryReqInCurrentWake = false;
                    state.firstSampleFollowedRecoveryReq = false;
                    state.activeSteadyByCategory.remove("pocket");
                }
                case MARKER_USER_PRESENT -> {
                    // Strictly separate phone unlock from screen_on so delayed unlock after earlier
                    // screen_on is never misreported as "亮屏后+Xms".
                    state.lastUserPresentAtMs = wallTimeMs;
                    if (state.lastWakeFirstSampleAtMs < state.latestWakeAnchorMs || state.latestWakeAnchorMs <= 0L) {
                        state.latestWakeAnchorMs = wallTimeMs;
                        state.latestWakeOrigin = MARKER_USER_PRESENT;
                        state.awaitingWakeFirstSample = true;
                    }
                    if (state.lastWakeKeyConnectedAtMs < state.latestWakeAnchorMs) {
                        state.awaitingWakeKeyConnected = true;
                    }
                    state.activeSteadyByCategory.remove("pocket");
                }
                case MARKER_SCREEN_ON_RECOVERY -> {
                    state.lastScreenOnRecoveryReqAtMs = wallTimeMs;
                    state.latestWakeAnchorMs = wallTimeMs;
                    state.latestWakeOrigin = MARKER_SCREEN_ON_RECOVERY;
                    state.awaitingWakeFirstSample = true;
                    state.awaitingWakeKeyConnected = true;
                    state.recoveryReqInCurrentWake = true;
                    state.firstSampleFollowedRecoveryReq = false;
                }
                case MARKER_DOZE_EXIT -> {
                    state.lastDozeExitAtMs = wallTimeMs;
                    state.latestWakeAnchorMs = wallTimeMs;
                    state.latestWakeOrigin = MARKER_DOZE_EXIT;
                    state.awaitingWakeFirstSample = true;
                    state.awaitingWakeKeyConnected = true;
                    state.recoveryReqInCurrentWake = false;
                    state.firstSampleFollowedRecoveryReq = false;
                }
                case MARKER_DOZE_EXIT_RECOVERY -> {
                    state.lastDozeExitRecoveryReqAtMs = wallTimeMs;
                    state.latestWakeAnchorMs = wallTimeMs;
                    state.latestWakeOrigin = MARKER_DOZE_EXIT_RECOVERY;
                    state.awaitingWakeFirstSample = true;
                    state.awaitingWakeKeyConnected = true;
                    state.recoveryReqInCurrentWake = true;
                    state.firstSampleFollowedRecoveryReq = false;
                }
                case MARKER_WAKE_FIRST_SAMPLE -> {
                    state.lastWakeFirstSampleAtMs = wallTimeMs;
                    state.awaitingWakeFirstSample = false;
                    state.firstSampleFollowedRecoveryReq = state.recoveryReqInCurrentWake;
                }
                case MARKER_WAKE_KEY_CONNECTED -> {
                    state.lastWakeKeyConnectedAtMs = wallTimeMs;
                    state.awaitingWakeKeyConnected = false;
                }
                default -> { }
            }
        }

        private void appendBoundedLocked(BleLifecycleEvent event) {
            events.add(event);
            while (events.size() > MAX_BLE_LIFECYCLE_EVENTS) {
                events.remove(0);
            }
        }

        private SessionWakeState getOrCreateSessionLocked(String cleanEngine, long cleanSession) {
            String key = sessionKey(cleanEngine, cleanSession);
            SessionWakeState existing = sessionStates.get(key);
            if (existing == null) {
                existing = new SessionWakeState();
                sessionStates.put(key, existing);
            }
            return existing;
        }

        private static String sessionKey(String cleanEngine, long cleanSession) {
            return cleanEngine + "#" + Math.max(0L, cleanSession);
        }

        private static boolean isSteadyStateMarker(String marker) {
            return MARKER_SCREEN_OFF_NO_HW_FILTER.equals(marker)
                    || MARKER_BONDED_HW_FILTER_FALLBACK.equals(marker)
                    || MARKER_POCKET_SUPPRESSED.equals(marker)
                    || MARKER_LOW_POWER_BACKOFF.equals(marker)
                    || MARKER_BALANCED_AWAY_KEEP.equals(marker)
                    || MARKER_PROBE_PASSIVE_FALLBACK.equals(marker);
        }

        private static String steadyStateCategory(String marker) {
            if (MARKER_POCKET_SUPPRESSED.equals(marker)) return "pocket";
            if (MARKER_LOW_POWER_BACKOFF.equals(marker) || MARKER_BALANCED_AWAY_KEEP.equals(marker)) {
                return "scan_power";
            }
            if (MARKER_SCREEN_OFF_NO_HW_FILTER.equals(marker) || MARKER_BONDED_HW_FILTER_FALLBACK.equals(marker)) {
                return "hw_filter";
            }
            if (MARKER_PROBE_PASSIVE_FALLBACK.equals(marker)) return "probe_mode";
            return marker;
        }

        static String normalizeSteadyStateDetail(String cleanDetail) {
            if (cleanDetail == null || cleanDetail.isEmpty()) return "";
            return VOLATILE_RSSI_TOKEN_PATTERN.matcher(cleanDetail).replaceAll("rssi=*").trim();
        }

        private static boolean inCausalWindow(long eventAtMs, long dispatchWallMs) {
            return eventAtMs > 0L
                    && dispatchWallMs >= eventAtMs
                    && (dispatchWallMs - eventAtMs) <= SCREEN_WAKE_CAUSAL_WINDOW_MS;
        }

        private void pruneExpiredLocked(long nowMs) {
            events.removeIf(e -> nowMs > e.wallTimeMs() && (nowMs - e.wallTimeMs()) > BLE_LIFECYCLE_WINDOW_MS);
        }

        synchronized List<BleLifecycleEvent> snapshot(long nowMs) {
            if (nowMs > 0L) pruneExpiredLocked(nowMs);
            return List.copyOf(events);
        }

        synchronized String describeRecentWakeCorrelation(long dispatchWallMs) {
            if (dispatchWallMs <= 0L) return "";
            SessionWakeState best = null;
            long bestAnchor = -1L;
            for (SessionWakeState candidate : sessionStates.values()) {
                long anchor = latestCausalEventBefore(candidate, dispatchWallMs);
                if (anchor > bestAnchor) {
                    bestAnchor = anchor;
                    best = candidate;
                }
            }
            return best == null ? "" : formatSessionWakeCorrelation(best, dispatchWallMs);
        }

        synchronized String describeRecentWakeCorrelation(String engineTag, long sessionId, long dispatchWallMs) {
            if (dispatchWallMs <= 0L) return "";
            String cleanEngine = safeToken(engineTag);
            long cleanSession = Math.max(0L, sessionId);
            SessionWakeState state = sessionStates.get(sessionKey(cleanEngine, cleanSession));
            if (state == null && cleanSession > 0L) {
                state = sessionStates.get(sessionKey(cleanEngine, 0L));
            }
            return state == null ? "" : formatSessionWakeCorrelation(state, dispatchWallMs);
        }

        private static long latestCausalEventBefore(SessionWakeState s, long dispatchWallMs) {
            long best = -1L;
            long[] candidates = new long[]{
                    s.lastScreenOnAtMs,
                    s.lastUserPresentAtMs,
                    s.lastScreenOnRecoveryReqAtMs,
                    s.lastDozeExitAtMs,
                    s.lastDozeExitRecoveryReqAtMs
            };
            for (long ts : candidates) {
                if (inCausalWindow(ts, dispatchWallMs) && ts > best) {
                    best = ts;
                }
            }
            return best;
        }

        private static String formatSessionWakeCorrelation(SessionWakeState s, long dispatchWallMs) {
            boolean recentUserPresent = inCausalWindow(s.lastUserPresentAtMs, dispatchWallMs);
            boolean recentScreenOn = inCausalWindow(s.lastScreenOnAtMs, dispatchWallMs);
            boolean recentScreenOnRecReq = inCausalWindow(s.lastScreenOnRecoveryReqAtMs, dispatchWallMs);
            boolean recentDozeExit = inCausalWindow(s.lastDozeExitAtMs, dispatchWallMs);
            boolean recentDozeExitRecReq = inCausalWindow(s.lastDozeExitRecoveryReqAtMs, dispatchWallMs);

            if (recentUserPresent && (!recentScreenOn || s.lastUserPresentAtMs >= s.lastScreenOnAtMs)) {
                StringBuilder out = new StringBuilder();
                out.append("解锁手机后+").append(dispatchWallMs - s.lastUserPresentAtMs).append("ms");
                StringBuilder tags = new StringBuilder(MARKER_USER_PRESENT);
                if (s.lastWakeFirstSampleAtMs >= s.lastUserPresentAtMs && s.lastWakeFirstSampleAtMs <= dispatchWallMs) {
                    out.append("/首样本后+").append(dispatchWallMs - s.lastWakeFirstSampleAtMs).append("ms");
                    tags.append("->").append(MARKER_WAKE_FIRST_SAMPLE);
                }
                if (s.lastWakeKeyConnectedAtMs >= s.lastUserPresentAtMs && s.lastWakeKeyConnectedAtMs <= dispatchWallMs) {
                    tags.append(',').append(MARKER_WAKE_KEY_CONNECTED)
                            .append('+').append(dispatchWallMs - s.lastWakeKeyConnectedAtMs).append("ms");
                }
                if (recentScreenOn && s.lastUserPresentAtMs > s.lastScreenOnAtMs) {
                    tags.append(",亮屏于").append(dispatchWallMs - s.lastScreenOnAtMs).append("ms前");
                }
                out.append("触发(").append(tags).append(')');
                return out.toString();
            }

            if (recentScreenOn || recentScreenOnRecReq) {
                String screenLabel = !s.screenOnLockKnown ? "亮屏"
                        : (s.lastScreenOnLocked ? "仅亮屏仍锁定" : "亮屏已解锁");
                long screenAnchor = s.lastScreenOnAtMs > 0L ? s.lastScreenOnAtMs : s.lastScreenOnRecoveryReqAtMs;
                if (recentScreenOnRecReq) {
                    boolean hasPostRecoverySample = s.lastWakeFirstSampleAtMs >= s.lastScreenOnRecoveryReqAtMs
                            && s.lastWakeFirstSampleAtMs <= dispatchWallMs;
                    StringBuilder tags = new StringBuilder();
                    StringBuilder out = new StringBuilder();
                    if (hasPostRecoverySample) {
                        out.append(screenLabel).append("·重扫首样本后+")
                                .append(dispatchWallMs - s.lastWakeFirstSampleAtMs).append("ms");
                        tags.append(MARKER_SCREEN_ON_RECOVERY).append("->").append(MARKER_WAKE_FIRST_SAMPLE);
                    } else {
                        out.append(screenLabel).append("后+")
                                .append(dispatchWallMs - screenAnchor).append("ms");
                        tags.append("screen_on_recovery_req_no_sample");
                    }
                    if (s.lastWakeKeyConnectedAtMs >= screenAnchor && s.lastWakeKeyConnectedAtMs <= dispatchWallMs) {
                        tags.append(',').append(MARKER_WAKE_KEY_CONNECTED)
                                .append('+').append(dispatchWallMs - s.lastWakeKeyConnectedAtMs).append("ms");
                    }
                    out.append("触发(").append(tags).append(')');
                    return out.toString();
                }
                StringBuilder out = new StringBuilder();
                StringBuilder tags = new StringBuilder(
                        !s.screenOnLockKnown ? MARKER_SCREEN_ON
                                : (s.lastScreenOnLocked ? "screen_on_locked" : "screen_on_unlocked"));
                out.append(screenLabel).append("后+").append(dispatchWallMs - s.lastScreenOnAtMs).append("ms");
                if (s.lastWakeFirstSampleAtMs >= s.lastScreenOnAtMs && s.lastWakeFirstSampleAtMs <= dispatchWallMs) {
                    out.append("/首样本后+").append(dispatchWallMs - s.lastWakeFirstSampleAtMs).append("ms");
                    tags.append("->").append(MARKER_WAKE_FIRST_SAMPLE);
                }
                if (s.lastWakeKeyConnectedAtMs >= s.lastScreenOnAtMs && s.lastWakeKeyConnectedAtMs <= dispatchWallMs) {
                    tags.append(',').append(MARKER_WAKE_KEY_CONNECTED)
                            .append('+').append(dispatchWallMs - s.lastWakeKeyConnectedAtMs).append("ms");
                }
                out.append("触发(").append(tags).append(')');
                return out.toString();
            }

            if (recentDozeExit || recentDozeExitRecReq) {
                long dozeAnchor = s.lastDozeExitAtMs > 0L ? s.lastDozeExitAtMs : s.lastDozeExitRecoveryReqAtMs;
                if (recentDozeExitRecReq) {
                    boolean hasPostRecoverySample = s.lastWakeFirstSampleAtMs >= s.lastDozeExitRecoveryReqAtMs
                            && s.lastWakeFirstSampleAtMs <= dispatchWallMs;
                    StringBuilder tags = new StringBuilder();
                    StringBuilder out = new StringBuilder();
                    if (hasPostRecoverySample) {
                        out.append("退出Doze重扫首样本后+")
                                .append(dispatchWallMs - s.lastWakeFirstSampleAtMs).append("ms");
                        tags.append(MARKER_DOZE_EXIT_RECOVERY).append("->").append(MARKER_WAKE_FIRST_SAMPLE);
                    } else {
                        out.append("退出Doze后+").append(dispatchWallMs - dozeAnchor).append("ms");
                        tags.append("doze_exit_recovery_req_no_sample");
                    }
                    if (s.lastWakeKeyConnectedAtMs >= dozeAnchor && s.lastWakeKeyConnectedAtMs <= dispatchWallMs) {
                        tags.append(',').append(MARKER_WAKE_KEY_CONNECTED)
                                .append('+').append(dispatchWallMs - s.lastWakeKeyConnectedAtMs).append("ms");
                    }
                    out.append("触发(").append(tags).append(')');
                    return out.toString();
                }
                StringBuilder out = new StringBuilder("退出Doze后+")
                        .append(dispatchWallMs - s.lastDozeExitAtMs).append("ms");
                StringBuilder tags = new StringBuilder(MARKER_DOZE_EXIT);
                if (s.lastWakeFirstSampleAtMs >= s.lastDozeExitAtMs && s.lastWakeFirstSampleAtMs <= dispatchWallMs) {
                    out.append("/首样本后+").append(dispatchWallMs - s.lastWakeFirstSampleAtMs).append("ms");
                    tags.append("->").append(MARKER_WAKE_FIRST_SAMPLE);
                }
                if (s.lastWakeKeyConnectedAtMs >= s.lastDozeExitAtMs && s.lastWakeKeyConnectedAtMs <= dispatchWallMs) {
                    tags.append(',').append(MARKER_WAKE_KEY_CONNECTED)
                            .append('+').append(dispatchWallMs - s.lastWakeKeyConnectedAtMs).append("ms");
                }
                out.append("触发(").append(tags).append(')');
                return out.toString();
            }

            return "";
        }

        synchronized void clear() {
            events.clear();
            sessionStates.clear();
        }

        String formatSection(long nowMs) {
            List<BleLifecycleEvent> recent = snapshot(nowMs);
            if (recent.isEmpty()) {
                return "近 15 分钟息屏/Doze与扫描状态事件: 暂无状态切换记录\n";
            }
            SimpleDateFormat fmt = beijingFormat("HH:mm:ss.SSS");
            StringBuilder out = new StringBuilder();
            out.append("近 15 分钟息屏/Doze与扫描状态事件 (")
                    .append(recent.size()).append(" 条, UTC+8):\n");
            for (int i = recent.size() - 1; i >= 0; i--) {
                BleLifecycleEvent e = recent.get(i);
                out.append("  [").append(fmt.format(new Date(e.wallTimeMs()))).append("] ");
                if (!e.engineTag().isEmpty()) {
                    out.append(e.engineTag());
                    if (e.sessionId() > 0L) {
                        out.append('#').append(e.sessionId());
                    }
                    out.append(" | ");
                }
                out.append(e.marker());
                if (!e.detail().isEmpty()) {
                    out.append(" — ").append(e.detail());
                }
                out.append('\n');
            }
            return out.toString();
        }
    }

    /**
     * Thread-safe 30-event cross-device wearable protocol mini-log (inbound watch requests and
     * outbound phone replies / send failures) so wearable issues are diagnosable even after BLE drops.
     */
    static final class WearWireEventRing {
        static final long RAPID_HELLO_FLAP_WINDOW_MS = 30_000L;
        static final long BURST_HANDSHAKE_COALESCE_WINDOW_MS = 12_000L;

        private final List<WearWireEvent> events = new ArrayList<>();
        private final java.util.Set<String> observedEndpoints = new java.util.LinkedHashSet<>();
        private int totalHelloCount;
        private int totalDisconnectCount;
        private int rapidHelloCount;
        private int coalescedHandshakeFrames;
        private long lastHelloWallMs = -1L;
        private String lastHelloEndpoint = "";
        private long minHelloIntervalMs = Long.MAX_VALUE;
        private boolean activeBurstCoalescing;

        synchronized void recordInbound(long wallTimeMs,
                                        WearTransport.Session session,
                                        String msgType,
                                        String detail) {
            appendLocked(wallTimeMs, true, session, msgType, detail);
        }

        synchronized void recordOutbound(long wallTimeMs,
                                         WearTransport.Session session,
                                         String msgType,
                                         String detail) {
            appendLocked(wallTimeMs, false, session, msgType, detail);
        }

        private static boolean isHandshakeNoiseFrame(String cleanType) {
            return "hello".equals(cleanType)
                    || "hello-reply".equals(cleanType)
                    || "status".equals(cleanType);
        }

        private static String stripRepeatSuffix(String detail) {
            if (detail == null || detail.isEmpty()) return "";
            int idx = detail.lastIndexOf(" ×");
            if (idx >= 0) {
                boolean digits = idx + 2 < detail.length();
                for (int i = idx + 2; i < detail.length(); i++) {
                    if (!Character.isDigit(detail.charAt(i))) {
                        digits = false;
                        break;
                    }
                }
                if (digits) return detail.substring(0, idx);
            }
            return detail;
        }

        private static int parseRepeatCount(String detail) {
            if (detail == null || detail.isEmpty()) return 1;
            int idx = detail.lastIndexOf(" ×");
            if (idx >= 0 && idx + 2 < detail.length()) {
                try {
                    return Math.max(1, Integer.parseInt(detail.substring(idx + 2)));
                } catch (NumberFormatException ignored) {
                    return 1;
                }
            }
            return 1;
        }

        private void appendLocked(long wallTimeMs,
                                  boolean inbound,
                                  WearTransport.Session session,
                                  String msgType,
                                  String detail) {
            String transport = session == null || session.transport() == null
                    ? "-" : session.transport().name();
            String node = sanitizeDiagnosticText(
                    session == null ? "-" : WearDiagnostics.formatNodeLabel(session.node(), ""));
            String cleanType = safeToken(msgType);
            String cleanDetail = sanitizeDiagnosticText(detail);
            String endpoint = (!node.isEmpty() && !"-".equals(node))
                    ? (transport + "(" + node + ")") : transport;

            if (inbound && "hello".equals(cleanType)) {
                totalHelloCount++;
                if (observedEndpoints.size() < 6) observedEndpoints.add(endpoint);
                if (lastHelloWallMs > 0L
                        && endpoint.equals(lastHelloEndpoint)
                        && wallTimeMs >= lastHelloWallMs) {
                    long delta = wallTimeMs - lastHelloWallMs;
                    if (delta < minHelloIntervalMs) minHelloIntervalMs = delta;
                    if (delta <= RAPID_HELLO_FLAP_WINDOW_MS) {
                        rapidHelloCount++;
                    }
                    activeBurstCoalescing = delta <= BURST_HANDSHAKE_COALESCE_WINDOW_MS;
                } else {
                    activeBurstCoalescing = false;
                }
                lastHelloWallMs = wallTimeMs;
                lastHelloEndpoint = endpoint;
            } else if (inbound && "disconnect".equals(cleanType)) {
                totalDisconnectCount++;
                if (observedEndpoints.size() < 6) observedEndpoints.add(endpoint);
                activeBurstCoalescing = false;
            } else if (!isHandshakeNoiseFrame(cleanType)) {
                activeBurstCoalescing = false;
            }

            // Deduplicate rapid identical status polls within 2 seconds to preserve 30-slot window for real actions
            if ("status".equals(cleanType) && !events.isEmpty()) {
                WearWireEvent last = events.get(events.size() - 1);
                if (last.inbound() == inbound
                        && "status".equals(last.msgType())
                        && last.transport().equals(transport)
                        && cleanEquals(stripRepeatSuffix(last.detail()), cleanDetail)
                        && wallTimeMs >= last.wallTimeMs()
                        && (wallTimeMs - last.wallTimeMs()) < 2_000L) {
                    return;
                }
            }

            // Coalesce rapid back-to-back identical hello / hello-reply / status frames (<= 12s burst)
            // when no real control action intervened so 30-slot ring retains prepare/execute evidence.
            if (activeBurstCoalescing && isHandshakeNoiseFrame(cleanType)) {
                for (int i = events.size() - 1; i >= Math.max(0, events.size() - 6); i--) {
                    WearWireEvent prev = events.get(i);
                    if (!isHandshakeNoiseFrame(prev.msgType())) {
                        break;
                    }
                    if (prev.inbound() == inbound
                            && prev.msgType().equals(cleanType)
                            && prev.transport().equals(transport)
                            && cleanEquals(prev.shortNode(), node)
                            && cleanEquals(stripRepeatSuffix(prev.detail()), cleanDetail)
                            && wallTimeMs >= prev.wallTimeMs()
                            && (wallTimeMs - prev.wallTimeMs()) <= BURST_HANDSHAKE_COALESCE_WINDOW_MS) {
                        int nextCount = parseRepeatCount(prev.detail()) + 1;
                        String mergedDetail = cleanDetail.isEmpty()
                                ? ("×" + nextCount)
                                : (cleanDetail + " ×" + nextCount);
                        events.remove(i);
                        events.add(new WearWireEvent(
                                wallTimeMs, inbound, transport, node, cleanType, mergedDetail));
                        coalescedHandshakeFrames++;
                        return;
                    }
                }
            }

            events.add(new WearWireEvent(
                    wallTimeMs,
                    inbound,
                    transport,
                    node,
                    cleanType,
                    cleanDetail));
            while (events.size() > MAX_WEAR_WIRE_EVENTS) {
                events.remove(0);
            }
        }

        synchronized List<WearWireEvent> snapshot() {
            return List.copyOf(events);
        }

        synchronized void clear() {
            events.clear();
            observedEndpoints.clear();
            totalHelloCount = 0;
            totalDisconnectCount = 0;
            rapidHelloCount = 0;
            coalescedHandshakeFrames = 0;
            lastHelloWallMs = -1L;
            lastHelloEndpoint = "";
            minHelloIntervalMs = Long.MAX_VALUE;
            activeBurstCoalescing = false;
        }

        private synchronized String buildFlapSummaryLine() {
            if (totalHelloCount < 3 || (totalDisconnectCount < 2 && rapidHelloCount < 2)) {
                return "";
            }
            StringBuilder sb = new StringBuilder("[重连抖动汇总] ");
            sb.append("hello=").append(totalHelloCount).append("次")
                    .append(" / disconnect=").append(totalDisconnectCount).append("次")
                    .append(" / 短间隔重握(<30s)=").append(rapidHelloCount).append("次");
            if (minHelloIntervalMs > 0L && minHelloIntervalMs < Long.MAX_VALUE) {
                sb.append("(最短").append(minHelloIntervalMs).append("ms)");
            }
            if (coalescedHandshakeFrames > 0) {
                sb.append(" / 折叠重复握手帧=").append(coalescedHandshakeFrames).append("条");
            }
            if (!observedEndpoints.isEmpty()) {
                sb.append(" / 节点=").append(String.join(",", observedEndpoints));
            }
            sb.append('\n');
            return sb.toString();
        }

        String formatSection() {
            List<WearWireEvent> list = snapshot();
            if (list.isEmpty()) {
                return "本次会话暂无穿戴跨端报文记录\n";
            }
            String summary = buildFlapSummaryLine();
            SimpleDateFormat fmt = beijingFormat("HH:mm:ss.SSS");
            StringBuilder out = new StringBuilder();
            if (!summary.isEmpty()) {
                out.append(summary);
            }
            for (int i = list.size() - 1; i >= 0; i--) {
                WearWireEvent e = list.get(i);
                out.append('[').append(fmt.format(new Date(e.wallTimeMs()))).append("] ")
                        .append(e.inbound() ? "表→机 " : "机→表 ")
                        .append(e.transport());
                if (!e.shortNode().isEmpty() && !"-".equals(e.shortNode())) {
                    out.append('(').append(e.shortNode()).append(')');
                }
                out.append(" | ").append(e.msgType());
                if (!e.detail().isEmpty()) {
                    out.append(" — ").append(e.detail());
                }
                out.append('\n');
            }
            return out.toString();
        }
    }

    private static boolean cleanEquals(String a, String b) {
        return (a == null ? "" : a).equals(b == null ? "" : b);
    }

    private static String safeToken(String raw) {
        if (raw == null || raw.isBlank()) return "";
        return sanitizeDiagnosticText(raw.trim());
    }

    private static String emptyDash(String raw) {
        return (raw == null || raw.isBlank()) ? "-" : raw.trim();
    }

    private static String summarizeUnlockProfiles(GalaxyUnlockProfiles prof) {
        if (prof == null) return "-";
        GalaxyUnlockProfiles.Actions def = prof.defaults();
        return "默认解锁=" + def.unlock() + "(" + def.unlockDbm() + "dBm)"
                + "/默认闭锁=" + def.lock() + "(" + def.lockDbm() + "dBm)"
                + "/地点方案数=" + prof.profiles().size()
                + "/排除方案数=" + prof.exclusionProfileCount();
    }

    // ---- Android Runtime Collectors (defensive against any OEM binder error) ----

    static String collectKeepAliveSection(GarageApp app) {
        if (app == null) return "";
        VendorKeepAlive.RomFamily rom = VendorKeepAlive.currentRomFamily();
        boolean hostBatteryExempt = false;
        try {
            hostBatteryExempt = VendorKeepAlive.isIgnoringBatteryOptimizations(app);
        } catch (RuntimeException ignored) {
        }
        int standbyBucket = -1;
        try {
            UsageStatsManager usm = app.getSystemService(UsageStatsManager.class);
            if (usm != null) standbyBucket = usm.getAppStandbyBucket();
        } catch (RuntimeException ignored) {
        }
        boolean bgRestricted = false;
        try {
            ActivityManager am = app.getSystemService(ActivityManager.class);
            if (am != null) bgRestricted = am.isBackgroundRestricted();
        } catch (RuntimeException ignored) {
        }
        boolean notifListener = false;
        try {
            notifListener = MiHomeNotificationListener.hasAccess(app);
        } catch (RuntimeException ignored) {
        }
        boolean wearNotifBlocked = false;
        try {
            wearNotifBlocked = VendorKeepAlive.isWearNotificationBlocked(app, app.wearServiceEnabled());
        } catch (RuntimeException ignored) {
        }
        boolean btConnect = Build.VERSION.SDK_INT < 31
                || checkPerm(app, Manifest.permission.BLUETOOTH_CONNECT);
        boolean btScan = Build.VERSION.SDK_INT < 31
                || checkPerm(app, Manifest.permission.BLUETOOTH_SCAN);
        boolean fineLoc = checkPerm(app, Manifest.permission.ACCESS_FINE_LOCATION);

        List<HistoricalExitEntry> exits = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                ActivityManager am = app.getSystemService(ActivityManager.class);
                if (am != null) {
                    List<ApplicationExitInfo> rawExits =
                            am.getHistoricalProcessExitReasons(app.getPackageName(), 0, MAX_HISTORICAL_EXITS);
                    if (rawExits != null) {
                        for (ApplicationExitInfo info : rawExits) {
                            if (info == null) continue;
                            exits.add(new HistoricalExitEntry(
                                    info.getTimestamp(),
                                    info.getReason(),
                                    ProcessExitDiagnostics.reasonLabel(info.getReason()),
                                    info.getImportance(),
                                    info.getPss(),
                                    info.getDescription()));
                        }
                    }
                }
            } catch (RuntimeException ignored) {
            }
        }

        HostKeepAliveHealth hostHealth = new HostKeepAliveHealth(
                VendorKeepAlive.vendorDisplayName(rom),
                rom.name(),
                hostBatteryExempt,
                standbyBucket,
                bgRestricted,
                notifListener,
                wearNotifBlocked,
                btConnect,
                btScan,
                fineLoc,
                app.hideFromRecents(),
                app.vendorKeepAliveConfirmed(rom),
                exits);

        TargetOfficialAppHealth targetHealth = null;
        if (!app.needsBrandSelection() && app.brand != null && !app.brand.packageName.isBlank()) {
            String pkg = app.brand.packageName;
            boolean installed = false;
            String verName = "";
            long verCode = 0L;
            boolean enabled = false;
            boolean stopped = false;
            try {
                PackageManager pm = app.getPackageManager();
                if (pm != null) {
                    PackageInfo pi = pm.getPackageInfo(pkg, 0);
                    if (pi != null) {
                        installed = true;
                        verName = pi.versionName == null ? "" : pi.versionName;
                        verCode = pi.getLongVersionCode();
                        if (pi.applicationInfo != null) {
                            enabled = pi.applicationInfo.enabled;
                            stopped = (pi.applicationInfo.flags & ApplicationInfo.FLAG_STOPPED) != 0;
                        }
                    }
                }
            } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            }
            boolean targetUnrestricted = installed && !VendorKeepAlive.isInstalledPackageBatteryRestricted(app, pkg);
            targetHealth = new TargetOfficialAppHealth(
                    pkg, app.brand.appName, installed, verName, verCode, targetUnrestricted, enabled, stopped);
        }
        JumpPermissionInspector.AuditReport jumpPerms = null;
        try {
            ShizukuJump jump = app.actions == null ? null : app.actions.jump;
            ShizukuJump.PrereqSnapshot szSnap = jump == null ? null : jump.prereqSnapshot();
            boolean removalOk = jump != null && jump.isRemovalVerified();
            BrandConfig activeBrand = app.needsBrandSelection() ? null : app.brand;
            jumpPerms = JumpPermissionInspector.inspect(app, activeBrand, szSnap, removalOk);
        } catch (Throwable ignored) {
        }
        return formatKeepAliveSection(hostHealth, targetHealth, jumpPerms);
    }

    static String collectTargetProviderCatalogSection(Context context, BrandConfig brand) {
        if (context == null || brand == null || brand.packageName == null || brand.packageName.isBlank()) {
            return "未选择目标车企包\n";
        }
        String pkg = brand.packageName.trim();
        PackageManager pm = context.getPackageManager();
        if (pm == null) return "";
        boolean installed = false;
        try {
            installed = pm.getPackageInfo(pkg, 0) != null;
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
        }
        if (!installed) {
            return formatTargetProviderCatalogSection(pkg, false, List.of());
        }

        float density = 1f;
        try {
            density = context.getResources().getDisplayMetrics().density;
        } catch (RuntimeException ignored) {
        }

        Map<String, ActivityInfo> receiverMap = new LinkedHashMap<>();
        try {
            Intent updateIntent = new Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).setPackage(pkg);
            int flags = PackageManager.MATCH_DISABLED_COMPONENTS;
            List<ResolveInfo> receivers = pm.queryBroadcastReceivers(updateIntent, flags);
            if (receivers != null) {
                for (ResolveInfo ri : receivers) {
                    if (ri != null && ri.activityInfo != null && ri.activityInfo.name != null) {
                        receiverMap.put(ri.activityInfo.name, ri.activityInfo);
                    }
                }
            }
        } catch (RuntimeException ignored) {
        }

        List<AppWidgetProviderInfo> providers = new ArrayList<>();
        try {
            AppWidgetManager awm = AppWidgetManager.getInstance(context);
            if (awm != null) {
                List<AppWidgetProviderInfo> direct =
                        awm.getInstalledProvidersForPackage(pkg, (UserHandle) null);
                if (direct != null) providers.addAll(direct);
            }
        } catch (RuntimeException ignored) {
        }

        List<TargetWidgetProviderSpec> specs = new ArrayList<>();
        for (AppWidgetProviderInfo info : providers) {
            if (info == null || info.provider == null) continue;
            ComponentName cn = info.provider;
            String className = cn.getClassName();
            String label = "";
            try {
                String loaded = info.loadLabel(pm);
                label = loaded == null ? "" : loaded.trim();
            } catch (RuntimeException ignored) {
            }
            String layoutName = WidgetSnapshotDumper.resolveExternalEntryName(pm, pkg, info.initialLayout);
            int targetCols = Build.VERSION.SDK_INT >= 31 ? info.targetCellWidth : 0;
            int targetRows = Build.VERSION.SDK_INT >= 31 ? info.targetCellHeight : 0;
            UnlistedWidgetAdvisor.GridSpec grid = UnlistedWidgetAdvisor.resolveGridSpec(
                    info.minWidth, info.minHeight, targetCols, targetRows,
                    density, label, className, layoutName);

            ActivityInfo ai = receiverMap.remove(className);
            boolean enabled = ai == null || ai.enabled;
            boolean exported = ai == null || ai.exported;
            String perm = ai == null || ai.permission == null ? "" : ai.permission;
            specs.add(new TargetWidgetProviderSpec(
                    className,
                    grid.dimensionSummary(),
                    layoutName,
                    info.configure != null,
                    enabled,
                    exported,
                    perm));
        }

        // Include any disabled AppWidget receivers not returned by AppWidgetManager
        for (Map.Entry<String, ActivityInfo> leftover : receiverMap.entrySet()) {
            ActivityInfo ai = leftover.getValue();
            specs.add(new TargetWidgetProviderSpec(
                    leftover.getKey(),
                    "未激活/禁用",
                    "",
                    false,
                    ai.enabled,
                    ai.exported,
                    ai.permission == null ? "" : ai.permission));
        }
        return formatTargetProviderCatalogSection(pkg, true, specs);
    }

    static String collectActiveConfigDigestSection(GarageApp app) {
        if (app == null) return "";
        boolean unselected = app.needsBrandSelection() || app.brand == null;
        BrandConfig b = unselected ? null : app.brand;
        boolean ext = b != null && b.external() && b.pack != null;
        String sha = ext ? b.pack.payloadSha256() : "";
        String shaShort = sha != null && sha.length() > 12 ? sha.substring(0, 12) : (sha == null ? "" : sha);

        boolean packFg = b != null && b.controls != null
                && (b.controls.foregroundLaunch() || b.controls.hasActionLevelForegroundRules());
        boolean userFg = app.actions != null && app.actions.confirmations.foregroundLaunchEnabled();
        boolean strictRefresh = app.actions != null && app.actions.confirmations.strictRefreshEnabled();
        boolean stateCheck = app.actions != null && app.actions.confirmations.switchStateCheckEnabled();
        String highRiskMode = app.actions == null
                ? "-" : app.actions.confirmations.highRiskLockscreenMode().name();

        int fleetCount = app.boundVehicles().size();
        VehicleProfile activeVeh = app.activeVehicleProfile();
        String badge = activeVeh == null ? "-" : app.describeVehicleProtection(activeVeh).shortBadge();
        String verdict = app.evaluateActiveAntiCrossover().verdict().name();

        WearDialConfig.Snapshot dial = app.wearDialSnapshot();
        WearDialConfig.BrandProfile dialProfile = dial.brandProfile();
        ActiveConfigDigest digest = new ActiveConfigDigest(
                unselected ? "UNSELECTED" : b.id,
                unselected ? "未选择品牌" : b.name,
                ext,
                ext ? b.pack.version() : 0,
                shaShort,
                b != null && b.readOnly(),
                b != null && b.isTwoWheel(),
                app.isArmed(),
                app.hasDeferredControlAuthorization(),
                packFg,
                userFg,
                strictRefresh,
                stateCheck,
                highRiskMode,
                app.voiceEnabled(ModuleRegistry.Voice.MI_HOME),
                app.voiceEnabled(ModuleRegistry.Voice.OPPO),
                fleetCount,
                badge,
                verdict,
                dialProfile.carMode().name(),
                dialProfile.slotOrder().size(),
                dialProfile.hiddenActions().size(),
                dialProfile.diagnosticGaugeSummary(),
                WearInstallerLink.queryInstallerDiagnosticChannelSummary(app),
                ShizukuDiagnosticDigest.fromSnapshot(
                        app.actions == null || app.actions.jump == null ? null : app.actions.jump.prereqSnapshot(),
                        app.actions == null || app.actions.jump == null ? "" : app.actions.jump.lastStageSummary()));
        String baseSection = formatActiveConfigDigestSection(digest);
        if (b != null && b.controls != null) {
            return baseSection + "前后台执行探测: "
                    + app.learnedForegroundSnapshot().diagnosticSummary(b.controls.executionMode()) + "\n";
        }
        return baseSection;
    }

    static String collectBleKeyBlackboxSection(GarageApp app, long nowMs) {
        if (app == null) return "";
        int missingPerms = 0;
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                missingPerms = GalaxyKeyScan.missingPermissions(app).length;
            }
        } catch (RuntimeException ignored) {
        }
        boolean washActive = app.washMode != null && app.washMode.active();
        BleKeyEnvironmentHeader header;
        if (!app.needsBrandSelection() && app.brand == BrandConfig.LYNKCO) {
            LynkKeyAutomation lk = app.lynkKey;
            GalaxyUnlockProfiles prof = lk.unlockProfiles();
            header = new BleKeyEnvironmentHeader(
                    "LYNK_KEY",
                    lk.run() != null,
                    lk.unlock(),
                    lk.lock(),
                    "LYNK_STATEFUL",
                    summarizeUnlockProfiles(prof),
                    prof.defaults().pocketUnlock(),
                    washActive,
                    !lk.carAudioAddress().isEmpty(),
                    missingPerms);
        } else if (app.genericKey != null && app.genericKey.supportedForCurrentBrand()) {
            GenericKeyAutomation gk = app.genericKey;
            GalaxyUnlockProfiles prof = gk.unlockProfiles();
            header = new BleKeyEnvironmentHeader(
                    "GENERIC_KEY(" + app.brand.id + ")",
                    gk.run() != null,
                    gk.unlock(),
                    gk.lock(),
                    gk.lockMode().name(),
                    summarizeUnlockProfiles(prof) + " / 探测灵敏度=" + gk.probeSensitivity().id,
                    prof.defaults().pocketUnlock(),
                    washActive,
                    gk.profile().hasCarAudio(),
                    missingPerms);
        } else {
            GalaxyProximity gp = app.loadedCarKey();
            if (gp != null) {
                GalaxyUnlockProfiles prof = gp.unlockProfiles();
                header = new BleKeyEnvironmentHeader(
                        "GALAXY_KEY",
                        gp.running(),
                        gp.enabled(ControlDirection.UNLOCK),
                        gp.enabled(ControlDirection.LOCK),
                        "GALAXY_DUAL",
                        summarizeUnlockProfiles(prof),
                        prof.defaults().pocketUnlock(),
                        washActive,
                        !gp.carAudioAddress().isEmpty(),
                        missingPerms);
            } else {
                header = new BleKeyEnvironmentHeader(
                        app.hasCarKey() ? "GALAXY_KEY(未加载)" : "未启用",
                        false,
                        false,
                        false,
                        "-",
                        "-",
                        false,
                        washActive,
                        false,
                        missingPerms);
            }
        }
        String baseSection = app.diagnosticProbes.bleRssiRing().formatSection(
                header, app.diagnosticProbes.bleLifecycleRing(), nowMs);
        String shizukuStack = ShizukuBleBlackboxCollector.collectIfRequested();
        if (shizukuStack == null || shizukuStack.isEmpty()) {
            return baseSection;
        }
        if (baseSection == null || baseSection.isEmpty()) {
            return shizukuStack;
        }
        return baseSection.endsWith("\n")
                ? (baseSection + shizukuStack)
                : (baseSection + "\n" + shizukuStack);
    }

    private static boolean checkPerm(Context context, String perm) {
        try {
            return context.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException ignored) {
            return false;
        }
    }
}
