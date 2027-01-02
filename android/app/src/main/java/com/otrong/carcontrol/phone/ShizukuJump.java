package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.RemoteException;
import android.os.SystemClock;
import android.view.Display;

import java.util.UUID;
import java.util.function.Consumer;

import rikka.shizuku.Shizuku;

/** Phone-side owner of the temporary display. All queue decisions stay on the main thread. */
final class ShizukuJump {
    static final String GUIDE = "https://otrong.com/?tab=guide&topic=shizuku";
    static final String MANAGER = "moe.shizuku.privileged.api";
    static final int REQUEST = 7721;
    static final int MIN_SERVICE_VERSION = 13;
    static final int ADB_SHELL_UID = 2000;
    /**
     * Extended from 4,800 ms to 6,400 ms so screen-off cold {@code app_process} spawn + Android 16
     * first-run removal probe + secondary display turn-on don't falsely time out right on the
     * 4.8s edge (Issue #571 4,820 ms), while keeping a safe 1,600 ms buffer below Vela wearable
     * execute request timeout (8,000 ms).
     */
    static final long PREPARE_MS = 6400L;
    static final long RELEASE_AFTER_VISIBLE_MS = 8000L;
    static final long WAKE_LOCK_MS = 15_500L;
    static final long PREWARM_IDLE_TTL_MS = 8000L;
    static final long PREWARM_COOLDOWN_MS = 10_000L;

    private static final String KEY = "jump_enabled";
    private static final String BLOCKED_BOOT = "unsafe_cleanup_boot";

    private boolean removalVerified;
    private boolean removalFailed;
    private final GarageApp app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;
    private Session current;
    private WarmLease warmLease;
    private long lastPrewarmElapsedMs;
    private String last = "暂无记录";
    private String lastFailure = "";
    private String lastStageSummary = "";
    private String lastWearFallbackReceipt = "";
    private long generation;

    /** Four explicit preparation milestones tracked for stage-level latency &amp; stall forensics. */
    enum PrepareStage {
        BIND_USER_SERVICE("bindUserService connected", "Shizuku服务连接"),
        DISPLAY_CREATED("display created", "创建临时屏幕"),
        RELAY_ATTACHED("relay attached", "拉起临时中继页"),
        VISIBLE("visible", "临时页渲染可见");

        private final String key;
        private final String cnLabel;

        PrepareStage(String key, String cnLabel) {
            this.key = key;
            this.cnLabel = cnLabel;
        }

        String key() { return key; }
        String cnLabel() { return cnLabel; }
    }

    /**
     * Pure-Java stage timing tracker recording exact monotonic timestamps for:
     * {@code bindUserService connected -> display created -> relay attached -> visible}.
     */
    static final class StageTimeline {
        private final long startedAtMs;
        private volatile boolean prewarmed;
        private volatile long bindConnectedAtMs = -1L;
        private volatile long removalCheckedAtMs = -1L;
        private volatile long displayCreatedAtMs = -1L;
        private volatile long relayAttachedAtMs = -1L;
        private volatile long visibleAtMs = -1L;

        StageTimeline(long startedAtMs) {
            this.startedAtMs = startedAtMs;
        }

        void markPrewarmed(long nowMs) {
            this.prewarmed = true;
            if (bindConnectedAtMs < 0L) {
                bindConnectedAtMs = Math.max(startedAtMs, nowMs);
            }
        }

        void markBindConnected(long nowMs) {
            if (bindConnectedAtMs < 0L) {
                bindConnectedAtMs = Math.max(startedAtMs, nowMs);
            }
        }

        void markRemovalChecked(long nowMs) {
            if (removalCheckedAtMs < 0L) {
                removalCheckedAtMs = Math.max(startedAtMs, nowMs);
            }
        }

        void markDisplayCreated(long nowMs) {
            if (displayCreatedAtMs < 0L) {
                displayCreatedAtMs = Math.max(startedAtMs, nowMs);
            }
        }

        void markRelayAttached(long nowMs) {
            if (relayAttachedAtMs < 0L) {
                relayAttachedAtMs = Math.max(startedAtMs, nowMs);
            }
        }

        void markVisible(long nowMs) {
            if (visibleAtMs < 0L) {
                visibleAtMs = Math.max(startedAtMs, nowMs);
            }
        }

        long startedAtMs() { return startedAtMs; }
        boolean prewarmed() { return prewarmed; }
        long bindConnectedElapsedMs() { return bindConnectedAtMs < 0L ? -1L : (bindConnectedAtMs - startedAtMs); }
        long removalCheckedElapsedMs() { return removalCheckedAtMs < 0L ? -1L : (removalCheckedAtMs - startedAtMs); }
        long displayCreatedElapsedMs() { return displayCreatedAtMs < 0L ? -1L : (displayCreatedAtMs - startedAtMs); }
        long relayAttachedElapsedMs() { return relayAttachedAtMs < 0L ? -1L : (relayAttachedAtMs - startedAtMs); }
        long visibleElapsedMs() { return visibleAtMs < 0L ? -1L : (visibleAtMs - startedAtMs); }

        PrepareStage stuckStage() {
            if (bindConnectedAtMs < 0L) return PrepareStage.BIND_USER_SERVICE;
            if (displayCreatedAtMs < 0L) return PrepareStage.DISPLAY_CREATED;
            if (relayAttachedAtMs < 0L) return PrepareStage.RELAY_ATTACHED;
            if (visibleAtMs < 0L) return PrepareStage.VISIBLE;
            return null;
        }

        long lastCompletedAtMs() {
            if (visibleAtMs >= 0L) return visibleAtMs;
            if (relayAttachedAtMs >= 0L) return relayAttachedAtMs;
            if (displayCreatedAtMs >= 0L) return displayCreatedAtMs;
            if (removalCheckedAtMs >= 0L) return removalCheckedAtMs;
            if (bindConnectedAtMs >= 0L) return bindConnectedAtMs;
            return startedAtMs;
        }

        String formatStageBreakdown(long finishedAtMs) {
            long end = Math.max(startedAtMs, finishedAtMs);
            long totalMs = end - startedAtMs;
            PrepareStage stuck = stuckStage();
            StringBuilder out = new StringBuilder();
            if (stuck == null) {
                out.append("准备完成 · 总耗时 ").append(totalMs).append("ms");
            } else {
                long stalledWaitMs = Math.max(0L, end - lastCompletedAtMs());
                out.append("卡在[").append(stuck.key()).append('/').append(stuck.cnLabel())
                        .append("，等待").append(stalledWaitMs).append("ms] · 总耗时 ").append(totalMs).append("ms");
            }
            out.append("（bindUserService connected=");
            if (bindConnectedAtMs < 0L) {
                out.append("未完成");
            } else {
                out.append(bindConnectedElapsedMs()).append("ms");
                if (prewarmed) out.append("[预热复用]");
            }
            if (removalCheckedAtMs >= 0L) {
                long prev = bindConnectedAtMs >= 0L ? bindConnectedAtMs : startedAtMs;
                out.append(", removalChecked=").append(removalCheckedElapsedMs())
                        .append("ms[+").append(Math.max(0L, removalCheckedAtMs - prev)).append("ms]");
            }
            out.append(", display created=");
            if (displayCreatedAtMs < 0L) {
                out.append("未完成");
            } else {
                long prev = removalCheckedAtMs >= 0L
                        ? removalCheckedAtMs
                        : (bindConnectedAtMs >= 0L ? bindConnectedAtMs : startedAtMs);
                out.append(displayCreatedElapsedMs())
                        .append("ms[+").append(Math.max(0L, displayCreatedAtMs - prev)).append("ms]");
            }
            out.append(", relay attached=");
            if (relayAttachedAtMs < 0L) {
                out.append("未完成");
            } else {
                long prev = displayCreatedAtMs >= 0L ? displayCreatedAtMs : startedAtMs;
                out.append(relayAttachedElapsedMs())
                        .append("ms[+").append(Math.max(0L, relayAttachedAtMs - prev)).append("ms]");
            }
            out.append(", visible=");
            if (visibleAtMs < 0L) {
                out.append("未完成");
            } else {
                long prev = relayAttachedAtMs >= 0L ? relayAttachedAtMs : startedAtMs;
                out.append(visibleElapsedMs())
                        .append("ms[+").append(Math.max(0L, visibleAtMs - prev)).append("ms]");
            }
            out.append('）');
            return out.toString();
        }

        static boolean isPermissionSuspectFailure(String baseReason, PrepareStage stuck) {
            if ("系统未允许打开临时页面".equals(baseReason)) return true;
            if (!"临时屏幕准备超时".equals(baseReason)) return false;
            return stuck == PrepareStage.RELAY_ATTACHED || stuck == PrepareStage.VISIBLE;
        }

        String formatDetailedFailureMessage(String baseReason,
                                            long finishedAtMs,
                                            String officialAppName,
                                            JumpPermissionInspector.AuditReport audit) {
            String cleanReason = (baseReason == null || baseReason.trim().isEmpty())
                    ? "临时屏幕准备失败" : baseReason.trim();
            String breakdown = formatStageBreakdown(finishedAtMs);
            PrepareStage stuck = stuckStage();
            if (!isPermissionSuspectFailure(cleanReason, stuck)) {
                return cleanReason + " · " + breakdown;
            }
            String guidance = audit != null
                    ? audit.conciseTimeoutGuidance(officialAppName)
                    : JumpPermissionInspector.buildDualAppPermissionGuide(
                            JumpPermissionInspector.RomProfile.COLOROS, officialAppName);
            return cleanReason + " · " + breakdown + "；" + guidance;
        }

        String formatCompactWearFallbackReceipt(String baseReason,
                                                long finishedAtMs,
                                                String officialAppName,
                                                JumpPermissionInspector.RomProfile rom) {
            String cleanReason = (baseReason == null || baseReason.trim().isEmpty())
                    ? "临时屏幕未就绪" : baseReason.trim();
            long totalMs = Math.max(0L, finishedAtMs - startedAtMs);
            PrepareStage stuck = stuckStage();
            String stageClause = stuck == null
                    ? (totalMs + "ms")
                    : ("卡在" + stuck.cnLabel() + "[" + stuck.key() + "]·" + totalMs + "ms");
            String carApp = (officialAppName == null || officialAppName.trim().isEmpty())
                    ? "车企App" : officialAppName.trim();
            if (isPermissionSuspectFailure(cleanReason, stuck)) {
                JumpPermissionInspector.RomProfile profile =
                        rom == null ? JumpPermissionInspector.RomProfile.STOCK_ANDROID : rom;
                String permLabel = profile.hasDedicatedLockAndBgPopupSwitches()
                        ? "「锁屏显示/后台弹出界面」与后台无限制权限"
                        : "「悬浮窗」与电池无限制权限";
                return cleanReason + "（" + stageClause + "），未点击，按原设置解锁后继续；请检查口袋车控与"
                        + carApp + permLabel;
            }
            return cleanReason + "（" + stageClause + "），未点击，按原设置解锁后继续";
        }
    }

    /**
     * Explicit Shizuku environment state distinguishing the three core prerequisite states
     * ({@link #NOT_INSTALLED}, {@link #NOT_RUNNING}, {@link #UNAUTHORIZED}) alongside ready and
     * platform guard states.
     */
    enum State {
        NOT_INSTALLED(
                "未安装",
                "Shizuku未安装",
                "未安装 Shizuku（请先安装 Shizuku App 并以无线调试/ADB 启动服务）",
                "安装 Shizuku 并以无线调试/ADB 启动服务、授权口袋车控"),
        NOT_RUNNING(
                "未运行",
                "Shizuku未运行",
                "Shizuku 未运行（已安装，请打开 Shizuku 启动无线调试/ADB 服务）",
                "打开 Shizuku 启动无线调试/ADB 服务并授权口袋车控"),
        UNAUTHORIZED(
                "未授权",
                "Shizuku未授权",
                "Shizuku 未授权（服务已运行，请在 Shizuku 授权应用列表中允许口袋车控）",
                "在 Shizuku 授权应用列表中允许「口袋车控」"),
        READY(
                "已就绪",
                "Shizuku已就绪",
                null,
                "Shizuku 服务已运行并完成 ADB 授权"),
        OUTDATED_SERVICE(
                "版本过低",
                "Shizuku版本过低",
                "需要 Shizuku 13 或更高版本",
                "升级至 Shizuku 13 或更高版本并重新启动服务"),
        NON_ADB_MODE(
                "非ADB模式",
                "Shizuku非ADB模式",
                "请使用 Shizuku 的 ADB 模式",
                "改用无线调试或电脑 ADB 模式启动 Shizuku"),
        UNSUPPORTED_ANDROID(
                "系统不支持",
                "需Android14+",
                "需要 Android 14 或更高版本",
                "当前系统低于 Android 14，锁屏将按解锁续跑执行"),
        CLEANUP_BLOCKED(
                "临时屏回收受限",
                "临时屏回收受限",
                "系统未正常回收临时屏幕，本次开机改用解锁续跑",
                "当前系统临时屏回收受限，本次开机自动改用解锁续跑"),
        ERROR(
                "状态异常",
                "Shizuku暂不可用",
                "Shizuku 暂不可用",
                "打开 Shizuku 检查服务运行状态与授权");

        private final String shortLabel;
        private final String watchBadge;
        private final String readinessError;
        private final String actionHint;

        State(String shortLabel, String watchBadge, String readinessError, String actionHint) {
            this.shortLabel = shortLabel;
            this.watchBadge = watchBadge;
            this.readinessError = readinessError;
            this.actionHint = actionHint;
        }

        String shortLabel() { return shortLabel; }
        String watchBadge() { return watchBadge; }
        String readinessError() { return readinessError; }
        String actionHint() { return actionHint; }
    }

    /** Pure-Java immutable snapshot of Shizuku installation, binder, authorization, and toggle state. */
    static final class PrereqSnapshot {
        private final int sdkInt;
        private final boolean cleanupBlocked;
        private final boolean installed;
        private final String packageVersionName;
        private final long packageVersionCode;
        private final boolean serviceRunning;
        private final int serviceVersion;
        private final boolean preV11;
        private final boolean authorized;
        private final int serviceUid;
        private final boolean jumpSwitchEnabled;
        private final State state;

        private PrereqSnapshot(int sdkInt,
                               boolean cleanupBlocked,
                               boolean installed,
                               String packageVersionName,
                               long packageVersionCode,
                               boolean serviceRunning,
                               int serviceVersion,
                               boolean preV11,
                               boolean authorized,
                               int serviceUid,
                               boolean jumpSwitchEnabled,
                               State state) {
            this.sdkInt = sdkInt;
            this.cleanupBlocked = cleanupBlocked;
            this.installed = installed;
            this.packageVersionName = normalizeVersionName(packageVersionName);
            this.packageVersionCode = Math.max(0L, packageVersionCode);
            this.serviceRunning = serviceRunning;
            this.serviceVersion = serviceRunning ? serviceVersion : -1;
            this.preV11 = preV11;
            this.authorized = serviceRunning && authorized;
            this.serviceUid = serviceRunning ? serviceUid : -1;
            this.jumpSwitchEnabled = jumpSwitchEnabled;
            this.state = state == null ? State.ERROR : state;
        }

        static PrereqSnapshot evaluate(int sdkInt,
                                       boolean cleanupBlocked,
                                       boolean binderError,
                                       boolean installed,
                                       String packageVersionName,
                                       long packageVersionCode,
                                       boolean serviceRunning,
                                       boolean preV11,
                                       int serviceVersion,
                                       boolean authorized,
                                       int serviceUid,
                                       boolean jumpSwitchEnabled) {
            boolean effectiveInstalled = installed || serviceRunning;
            State resolved = classifyState(
                    sdkInt, cleanupBlocked, binderError, effectiveInstalled,
                    serviceRunning, preV11, serviceVersion, authorized, serviceUid);
            return new PrereqSnapshot(
                    sdkInt,
                    cleanupBlocked,
                    effectiveInstalled,
                    packageVersionName,
                    packageVersionCode,
                    serviceRunning,
                    serviceVersion,
                    preV11,
                    authorized,
                    serviceUid,
                    jumpSwitchEnabled,
                    resolved);
        }

        int sdkInt() { return sdkInt; }
        boolean cleanupBlocked() { return cleanupBlocked; }
        boolean installed() { return installed; }
        String packageVersionName() { return packageVersionName; }
        long packageVersionCode() { return packageVersionCode; }
        boolean serviceRunning() { return serviceRunning; }
        int serviceVersion() { return serviceVersion; }
        boolean preV11() { return preV11; }
        boolean authorized() { return authorized; }
        int serviceUid() { return serviceUid; }
        boolean jumpSwitchEnabled() { return jumpSwitchEnabled; }
        State state() { return state; }
        boolean isReady() { return state == State.READY; }
        String readinessError() { return state.readinessError(); }

        String formattedPackageVersion() {
            if (!installed) return "-";
            if (!"-".equals(packageVersionName) && packageVersionCode > 0L) {
                return packageVersionName + "(" + packageVersionCode + ")";
            }
            if (!"-".equals(packageVersionName)) {
                return packageVersionName;
            }
            if (packageVersionCode > 0L) {
                return String.valueOf(packageVersionCode);
            }
            return "已安装";
        }

        String formattedServiceMode() {
            if (!serviceRunning || serviceUid < 0) return "-";
            if (serviceUid == ADB_SHELL_UID) return "ADB(2000)";
            if (serviceUid == 0) return "ROOT(0)";
            return "UID(" + serviceUid + ")";
        }

        private static String normalizeVersionName(String raw) {
            if (raw == null) return "-";
            String trimmed = raw.trim();
            return trimmed.isEmpty() ? "-" : trimmed;
        }
    }

    static State classifyState(int sdkInt,
                               boolean cleanupBlocked,
                               boolean binderError,
                               boolean installed,
                               boolean serviceRunning,
                               boolean preV11,
                               int serviceVersion,
                               boolean authorized,
                               int serviceUid) {
        if (sdkInt < 34) return State.UNSUPPORTED_ANDROID;
        if (cleanupBlocked) return State.CLEANUP_BLOCKED;
        if (binderError) return State.ERROR;
        if (!serviceRunning) {
            return installed ? State.NOT_RUNNING : State.NOT_INSTALLED;
        }
        if (preV11 || serviceVersion < MIN_SERVICE_VERSION) return State.OUTDATED_SERVICE;
        if (!authorized) return State.UNAUTHORIZED;
        if (serviceUid != ADB_SHELL_UID) return State.NON_ADB_MODE;
        return State.READY;
    }

    static String formatSettingsStatus(PrereqSnapshot snapshot,
                                       boolean foregroundSwitchChecked,
                                       boolean jumpSwitchChecked,
                                       boolean brandDeclaresForeground,
                                       String appName,
                                       String lastEvent) {
        return formatSettingsStatus(
                snapshot,
                foregroundSwitchChecked,
                jumpSwitchChecked,
                brandDeclaresForeground,
                appName,
                lastEvent,
                null);
    }

    static String formatSettingsStatus(PrereqSnapshot snapshot,
                                       boolean foregroundSwitchChecked,
                                       boolean jumpSwitchChecked,
                                       boolean brandDeclaresForeground,
                                       String appName,
                                       String lastEvent,
                                       JumpPermissionInspector.AuditReport permAudit) {
        String targetApp = (appName == null || appName.trim().isEmpty()) ? "官方 App" : appName.trim();
        State state = snapshot == null ? State.ERROR : snapshot.state();
        StringBuilder out = new StringBuilder();
        out.append("Shizuku 三态：");
        switch (state) {
            case NOT_INSTALLED:
                out.append("未安装（请先安装 Shizuku App，并以无线调试/ADB 启动服务）");
                break;
            case NOT_RUNNING:
                String ver = (snapshot != null && !"-".equals(snapshot.packageVersionName()))
                        ? (" v" + snapshot.packageVersionName()) : "";
                out.append("未运行（已安装").append(ver).append("，请打开 Shizuku 启动无线调试/ADB 服务）");
                break;
            case UNAUTHORIZED:
                out.append("未授权（服务已运行，请在 Shizuku 授权应用列表中允许「口袋车控」）");
                break;
            case READY:
                out.append("已就绪（服务已运行并完成 ADB 授权）");
                break;
            case OUTDATED_SERVICE:
                out.append("版本过低（需要 Shizuku 13 或更高版本）");
                break;
            case NON_ADB_MODE:
                out.append("非 ADB 模式（请改用无线调试或电脑 ADB 启动 Shizuku）");
                break;
            case UNSUPPORTED_ANDROID:
                out.append("系统不支持（需要 Android 14 或更高版本）");
                break;
            case CLEANUP_BLOCKED:
                out.append("临时屏回收受限（系统未正常回收临时屏幕，本次开机改用解锁续跑）");
                break;
            case ERROR:
            default:
                out.append("暂不可用（请打开 Shizuku 检查服务与授权）");
                break;
        }
        out.append('\n');

        if (!foregroundSwitchChecked) {
            if (jumpSwitchChecked && brandDeclaresForeground && state == State.READY) {
                if (permAudit != null && permAudit.hasAnyConfirmedBlocker()) {
                    out.append("前置待补齐：Shizuku 临时屏已就绪，但检测到下方系统权限/保活项未满足（锁屏临时屏拉起可能超时）");
                } else {
                    out.append("前置状态：全部满足（Shizuku 已就绪 + 增强模式已开启，锁屏与亮屏均走后台临时屏无感直控；主屏跳转兜底已关闭）");
                }
            } else if (jumpSwitchChecked && brandDeclaresForeground) {
                out.append("前置未满足：上方「允许跳转官方 App 执行」尚未开启，跳转指令在派发前会被拦截，请同步开启并保存");
            } else if (brandDeclaresForeground) {
                out.append("完整前置步骤：1.开启上方「允许跳转官方 App 执行」 → 2.安装并启动 Shizuku 服务（ADB 授权口袋车控） → 3.开启「Shizuku 增强模式」并保存");
            } else {
                out.append("前置状态：当前品牌默认支持后台直控，无需开启允许跳转或 Shizuku 增强模式");
            }
        } else if (!jumpSwitchChecked) {
            out.append("前置状态：允许跳转").append(targetApp)
                    .append("已勾选｜增强模式：未开启（锁屏时按解锁续跑执行；如需锁屏临时屏跳转请完成 Shizuku 授权并开启增强模式）");
        } else if (state == State.READY) {
            if (permAudit != null && permAudit.hasAnyConfirmedBlocker()) {
                out.append("前置待补齐：Shizuku 与双开关已就绪，但检测到下方系统权限/保活项未满足（锁屏临时屏拉起可能超时）");
            } else {
                out.append("前置状态：全部满足（允许跳转已开启 + Shizuku 已就绪 + 增强模式已开启，保存后锁屏息屏可尝试临时屏跳转）");
            }
        } else {
            out.append("前置待补齐：允许跳转与增强模式已勾选，但需先").append(state.actionHint())
                    .append("（未就绪前锁屏将自动回退解锁续跑）");
        }

        // Step-by-step full prerequisite checklist whenever brand requires foreground jump or user forces foreground launch
        if (brandDeclaresForeground || foregroundSwitchChecked) {
            out.append("\n全前置核对清单：");
            boolean step1Install = snapshot != null && snapshot.sdkInt() >= 34 && !snapshot.cleanupBlocked()
                    && (permAudit == null || permAudit.system() == null || !permAudit.system().harmonyNextContainer())
                    && snapshot.installed();
            boolean step2Service = snapshot != null && snapshot.serviceRunning()
                    && !snapshot.preV11() && snapshot.serviceVersion() >= MIN_SERVICE_VERSION
                    && snapshot.serviceUid() == ADB_SHELL_UID;
            boolean step3Auth = state == State.READY;
            boolean step4Switches = jumpSwitchChecked && (foregroundSwitchChecked || state == State.READY);

            out.append("\n① 安装 Shizuku（Android 14+）：")
                    .append(step1Install ? "[已就绪]" : ("[待完成] " + step1Hint(snapshot, permAudit)));
            out.append("\n② 无线调试/ADB 启动服务：")
                    .append(step2Service ? "[已运行]" : "[待启动] 打开 Shizuku 启动无线调试或电脑 ADB 服务");
            out.append("\n③ 授权口袋车控：")
                    .append(step3Auth ? "[已授权]" : "[待授权] 在 Shizuku「已授权应用」允许口袋车控（点下方检查环境可请求授权）");
            out.append("\n④ 开启增强模式并保存：")
                    .append(step4Switches
                            ? (foregroundSwitchChecked
                                    ? "[已勾选] 临时屏直控与解锁接力兜底均已启用，请确保已点击底部「保存」"
                                    : "[已勾选] Shizuku 临时屏直控已启用（主屏跳转兜底已关闭），请确保已点击底部「保存」")
                            : "[待开启] 请开启「Shizuku 增强模式」（可选开启「允许跳转官方 App 执行」作为掉线兜底）并保存");

            JumpPermissionInspector.RomProfile rom = (permAudit != null && permAudit.system() != null)
                    ? permAudit.system().romProfile()
                    : JumpPermissionInspector.RomProfile.COLOROS;
            out.append("\n⑤ 双端「锁屏显示 / 后台弹出界面」与后台保活（ColorOS 等系统限制临时屏拉起的常见前置项）：");
            if (permAudit != null && permAudit.host() != null) {
                out.append("\n   · 口袋车控：")
                        .append(permAudit.host().hasConfirmedBlocker() ? "[待修复] " : "[核对] ")
                        .append(permAudit.host().settingsStatusLine(rom));
                if (permAudit.target() != null && !permAudit.target().packageName().isEmpty()) {
                    out.append("\n   · ").append(targetApp).append("：")
                            .append(permAudit.target().hasConfirmedBlocker() ? "[待修复] " : "[核对] ")
                            .append(permAudit.target().settingsStatusLine(rom));
                }
            } else {
                out.append("\n   · 请分别开启「口袋车控」与「").append(targetApp)
                        .append("」的「锁屏显示」「后台弹出界面」（及悬浮窗、后台无限制/允许自启动）");
            }
            out.append("\n   · 路径提示（").append(rom.displayName()).append("）：").append(rom.settingsPathHint());
            out.append("\n⑥ 息屏实测：先点下方「检查环境（不发送车控）」验证临时屏幕通路，通过后锁屏息屏用穿戴/语音实测");
        }

        String recent = (lastEvent == null || lastEvent.trim().isEmpty()) ? "暂无记录" : lastEvent.trim();
        out.append("\n最近一次 · ").append(recent);
        return out.toString();
    }

    private static String step1Hint(PrereqSnapshot snapshot, JumpPermissionInspector.AuditReport permAudit) {
        if (permAudit != null && permAudit.system() != null && permAudit.system().harmonyNextContainer()) {
            return permAudit.system().summaryForSettings();
        }
        if (snapshot != null && snapshot.sdkInt() < 34) {
            return "当前 Android API " + snapshot.sdkInt() + " 低于 Android 14，仅支持解锁续跑";
        }
        if (snapshot != null && snapshot.cleanupBlocked()) {
            return "当前系统临时屏回收受限，本次开机自动走解锁续跑";
        }
        return "请先安装 Shizuku App（点下方指南查看教程）";
    }

    interface Listener {
        void visible(JumpRelayActivity relay);
        void unavailable(String reason);
    }

    ShizukuJump(GarageApp app) {
        this.app = app;
        prefs = app.getSharedPreferences("shizuku_jump_local", Context.MODE_PRIVATE);
    }

    boolean enabled() { return prefs.getBoolean(KEY, false); }
    void enable(boolean enabled) {
        prefs.edit().putBoolean(KEY, enabled).apply();
        if (!enabled) {
            releasePrewarm();
            if (current != null) current.finish("已关闭增强模式");
        }
    }

    boolean isRemovalVerified() { return removalVerified; }
    String lastFailure() { return lastFailure; }
    String lastStageSummary() { return lastStageSummary; }
    String lastWearFallbackReceipt() { return lastWearFallbackReceipt; }

    private int boot() {
        try {
            return android.provider.Settings.Global.getInt(app.getContentResolver(),
                    android.provider.Settings.Global.BOOT_COUNT, -1);
        } catch (SecurityException unavailable) { return -1; }
    }

    boolean cleanupBlocked() {
        if (Build.VERSION.SDK_INT != 36) return false;
        int blocked = prefs.getInt(BLOCKED_BOOT, -1);
        return removalFailed || (blocked >= 0 && blocked == boot());
    }

    PrereqSnapshot prereqSnapshot() {
        return prereqSnapshot(true);
    }

    // The display cleanup guard is scoped to display operations. Other services never create one.
    PrereqSnapshot prereqSnapshot(boolean displayRequired) {
        boolean installed = false;
        String pkgVersionName = "-";
        long pkgVersionCode = 0L;
        try {
            PackageManager pm = app.getPackageManager();
            if (pm != null) {
                try {
                    PackageInfo pi = pm.getPackageInfo(MANAGER, 0);
                    if (pi != null) {
                        installed = true;
                        pkgVersionName = pi.versionName;
                        pkgVersionCode = pi.getLongVersionCode();
                    }
                } catch (PackageManager.NameNotFoundException notFound) {
                    installed = pm.getLaunchIntentForPackage(MANAGER) != null;
                }
            }
        } catch (RuntimeException pmFailure) {
            try {
                PackageManager pm = app.getPackageManager();
                installed = pm != null && pm.getLaunchIntentForPackage(MANAGER) != null;
            } catch (RuntimeException ignored) {
                installed = false;
            }
        }

        boolean cleanup = false;
        boolean binderError = false;
        boolean running = false;
        boolean preV11 = false;
        int serviceVer = -1;
        boolean authorized = false;
        int uid = -1;
        try {
            cleanup = displayRequired && cleanupBlocked();
            if (Build.VERSION.SDK_INT >= 34 && !cleanup) {
                running = Shizuku.pingBinder();
                if (running) {
                    preV11 = Shizuku.isPreV11();
                    serviceVer = Shizuku.getVersion();
                    if (!preV11 && serviceVer >= MIN_SERVICE_VERSION) {
                        authorized = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
                        if (authorized) {
                            uid = Shizuku.getUid();
                        } else {
                            try {
                                uid = Shizuku.getUid();
                            } catch (RuntimeException ignored) {
                                uid = -1;
                            }
                        }
                    }
                }
            }
        } catch (RuntimeException e) {
            binderError = true;
        }
        return PrereqSnapshot.evaluate(
                Build.VERSION.SDK_INT,
                cleanup,
                binderError,
                installed,
                pkgVersionName,
                pkgVersionCode,
                running,
                preV11,
                serviceVer,
                authorized,
                uid,
                enabled());
    }

    String readiness() {
        return prereqSnapshot().readinessError();
    }

    JumpPermissionInspector.AuditReport permissionAudit(PrereqSnapshot snap) {
        BrandConfig brand = (app == null || app.needsBrandSelection()) ? null : app.brand;
        return JumpPermissionInspector.inspect(app, brand, snap, removalVerified);
    }

    String status() {
        boolean fgEnabled = app.actions != null && app.actions.confirmations.foregroundLaunchEnabled();
        boolean brandFg = app.brand != null && app.brand.controls != null
                && (app.brand.controls.foregroundLaunch() || app.brand.controls.hasActionLevelForegroundRules());
        String appName = app.brand == null ? "官方 App" : app.brand.appName;
        return status(fgEnabled, enabled(), brandFg, appName);
    }

    String status(boolean foregroundSwitchChecked,
                  boolean jumpSwitchChecked,
                  boolean brandDeclaresForeground,
                  String appName) {
        PrereqSnapshot snap = prereqSnapshot();
        return formatSettingsStatus(
                snap,
                foregroundSwitchChecked,
                jumpSwitchChecked,
                brandDeclaresForeground,
                appName,
                last,
                permissionAudit(snap));
    }

    void request(Activity activity, Consumer<String> notify) {
        request(activity, notify, true);
    }

    void request(Activity activity, Consumer<String> notify, boolean displayRequired) {
        try {
            PrereqSnapshot snap = prereqSnapshot(displayRequired);
            if (snap.cleanupBlocked()) {
                notify.accept(snap.readinessError());
                return;
            }
            if (snap.state() == State.UNAUTHORIZED) {
                if (Shizuku.shouldShowRequestPermissionRationale()) {
                    notify.accept("Shizuku 未授权：请在 Shizuku 的「已授权应用」列表中允许口袋车控");
                    Intent manager = activity.getPackageManager().getLaunchIntentForPackage(MANAGER);
                    if (manager != null) activity.startActivity(manager);
                } else {
                    Shizuku.requestPermission(REQUEST);
                }
                return;
            }
            if (!snap.isReady()) {
                notify.accept(snap.readinessError());
                Intent manager = activity.getPackageManager().getLaunchIntentForPackage(MANAGER);
                if (Build.VERSION.SDK_INT >= 34 && manager != null) {
                    activity.startActivity(manager);
                }
            } else {
                notify.accept(displayRequired ? "Shizuku 已运行并完成授权，可检查临时屏幕" : "Shizuku 出行服务已就绪");
            }
        } catch (RuntimeException ignored) { notify.accept("请打开 Shizuku 检查服务和授权"); }
    }

    boolean lockedOff() {
        KeyguardManager guard = app.getSystemService(KeyguardManager.class);
        PowerManager power = app.getSystemService(PowerManager.class);
        DisplayManager manager = app.getSystemService(DisplayManager.class);
        Display d = manager == null ? null : manager.getDisplay(Display.DEFAULT_DISPLAY);
        boolean deviceLocked = guard != null && guard.isDeviceLocked();
        boolean keyguardLocked = guard != null && guard.isKeyguardLocked();
        boolean primaryOff = d != null && d.getState() == Display.STATE_OFF;
        boolean interactive = power != null && power.isInteractive();
        XiaomiRearCardController rear = app.xiaomiRearCard();
        boolean rearInteractive = rear != null
                && rear.isRearScreenSupported()
                && rear.displayHelper().hasHardwareRearDisplay()
                && rear.displayHelper().isRearDisplayInteractive();
        return power != null && XiaomiRearEnhancementPolicy.isLockedPrimaryOffForJump(
                deviceLocked, keyguardLocked, primaryOff, interactive, rearInteractive);
    }

    /**
     * Lightweight, zero-display, short-TTL ({@code 8s}) {@code UserService} pre-bind triggered only
     * when a wearable {@code prepare} arrives while {@link #lockedOff()} is true. Pre-spawns the
     * {@code :jump} process during user confirmation/long-press so {@code execute} skips the 1.2–2.4s
     * cold {@code app_process} startup without standby battery drain or accidental UI pop-up.
     */
    void prewarmForUpcomingExecute() {
        prewarmInternal(true);
    }

    /**
     * Pre-spawns {@code :jump} on rising BLE approach or departure-lock arming for foreground-launch
     * vehicles regardless of whether the primary screen is off, on lockscreen, or unlocked.
     */
    void prewarmForProximityApproach() {
        prewarmInternal(false);
    }

    private void prewarmInternal(boolean requireLockedOff) {
        main.post(() -> {
            if (!enabled() || current != null || warmLease != null
                    || (requireLockedOff && !lockedOff()) || readiness() != null) {
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (lastPrewarmElapsedMs > 0L && now - lastPrewarmElapsedMs < PREWARM_COOLDOWN_MS) {
                return;
            }
            lastPrewarmElapsedMs = now;
            WarmLease lease = new WarmLease();
            warmLease = lease;
            lease.bind();
        });
    }

    private void releasePrewarm() {
        WarmLease lease = warmLease;
        warmLease = null;
        if (lease != null) {
            lease.release();
        }
    }

    void check(Consumer<String> result) {
        if (!enabled()) { result.accept("请先开启「Shizuku 增强模式」并点击保存"); return; }
        String error = readiness();
        if (error != null) { result.accept(error); return; }
        if (current != null) { result.accept("正在使用临时屏幕，请稍后再试"); return; }
        boolean started = start(true, new Listener() {
            @Override public void visible(JumpRelayActivity relay) {
                Session active = current;
                String breakdown = active == null ? "" : active.timeline.formatStageBreakdown(SystemClock.elapsedRealtime());
                if (active != null) {
                    active.finish("临时屏幕检查通过，未发送车控");
                }
                PrereqSnapshot snap = prereqSnapshot();
                JumpPermissionInspector.AuditReport audit = permissionAudit(snap);
                String targetName = app.brand == null ? "官方车控 App" : app.brand.appName;
                StringBuilder msg = new StringBuilder("临时屏幕检查通过，未发送车控");
                if (!breakdown.isEmpty()) {
                    msg.append("（").append(breakdown).append("）");
                }
                if (audit != null && (audit.hasAnyConfirmedBlocker() || audit.needsManualVendorPermissionConfirm())) {
                    msg.append("。息屏实测前提示：").append(audit.conciseTimeoutGuidance(targetName));
                }
                result.accept(msg.toString());
            }
            @Override public void unavailable(String reason) { result.accept(reason); }
        });
        if (!started) result.accept("当前无法检查，请稍后重试");
    }

    private enum SessionMode {
        LOCKED_CONTROL,
        QUIET_CONTROL,
        PROXIMITY_SILENT_CONTROL,
        ENV_CHECK,
        OFFSCREEN_WAKE
    }

    boolean canWakeOffscreen() {
        return enabled() && current == null && readiness() == null;
    }

    boolean canStartProximitySilent() {
        return enabled() && current == null && readiness() == null;
    }

    boolean startProximitySilent(Listener listener) {
        if (!canStartProximitySilent() || listener == null) return false;
        generation++;
        lastFailure = "";
        lastWearFallbackReceipt = "";
        WarmLease adopted = warmLease;
        warmLease = null;
        current = new Session(SessionMode.PROXIMITY_SILENT_CONTROL, listener, adopted);
        main.post(current::bind);
        return true;
    }

    boolean wakeOffscreen(String packageName, Runnable onLaunched, Consumer<String> onUnavailable) {
        if (!canWakeOffscreen() || packageName == null || packageName.trim().isEmpty()) {
            return false;
        }
        String pkg = packageName.trim();
        Intent launch;
        try {
            PackageManager pm = app.getPackageManager();
            launch = pm == null ? null : pm.getLaunchIntentForPackage(pkg);
        } catch (RuntimeException pmFailed) {
            launch = null;
        }
        if (launch == null || launch.getComponent() == null
                || !pkg.equals(launch.getComponent().getPackageName())) {
            return false;
        }
        final Intent verifiedLaunch = launch;
        generation++;
        WarmLease adopted = warmLease;
        warmLease = null;
        current = new Session(SessionMode.OFFSCREEN_WAKE, new Listener() {
            @Override public void visible(JumpRelayActivity relay) {
                Session active = current;
                if (active == null || !relay.canLaunch()) {
                    if (active != null) active.finish("临时屏幕未就绪");
                    if (onUnavailable != null) onUnavailable.accept("临时屏幕未就绪");
                    return;
                }
                try {
                    relay.startActivity(verifiedLaunch, android.app.ActivityOptions.makeBasic()
                            .setLaunchDisplayId(relay.displayId()).toBundle());
                    if (onLaunched != null) onLaunched.run();
                } catch (RuntimeException launchFailed) {
                    active.finish("临时屏幕唤醒官方应用失败");
                    if (onUnavailable != null) onUnavailable.accept("临时屏幕唤醒官方应用失败");
                }
            }

            @Override public void unavailable(String reason) {
                if (onUnavailable != null) onUnavailable.accept(reason);
            }
        }, adopted);
        main.post(current::bind);
        return true;
    }

    boolean quietReady() {
        KeyguardManager guard = app.getSystemService(KeyguardManager.class);
        PowerManager power = app.getSystemService(PowerManager.class);
        boolean quietPreferred = (app.trip != null && app.trip.enabled(TripPolicy.Feature.QUIET))
                || (app.actions != null && !app.actions.confirmations.foregroundLaunchEnabled());
        return quietPreferred
                && guard != null && !guard.isKeyguardLocked() && !guard.isDeviceLocked()
                && power != null && power.isInteractive();
    }

    boolean controlScreenMatches() {
        if (current == null) return false;
        if (current.mode == SessionMode.PROXIMITY_SILENT_CONTROL) return true;
        return current.mode == SessionMode.QUIET_CONTROL ? quietReady()
                : current.mode == SessionMode.LOCKED_CONTROL && lockedOff();
    }

    boolean start(boolean check, Listener listener) {
        return start(check, listener, false);
    }

    boolean start(boolean check, Listener listener, boolean quiet) {
        if (!enabled() || current != null || (!check && !(quiet ? quietReady() : lockedOff()))
                || readiness() != null) return false;
        generation++;
        lastFailure = "";
        lastWearFallbackReceipt = "";
        WarmLease adopted = warmLease;
        warmLease = null;
        current = new Session(check ? SessionMode.ENV_CHECK : quiet ? SessionMode.QUIET_CONTROL : SessionMode.LOCKED_CONTROL, listener, adopted);
        main.post(current::bind);
        return true;
    }

    void cancelPreparation() {
        if (current != null && !current.accepted && (current.mode == SessionMode.LOCKED_CONTROL
                || current.mode == SessionMode.QUIET_CONTROL
                || current.mode == SessionMode.PROXIMITY_SILENT_CONTROL)) {
            current.finish("本次准备已取消");
        }
    }

    long generation() { return generation; }

    void record(String text) {
        last = text;
        app.appendEvent("Shizuku 增强模式", text, false);
    }

    void observed(long expected, String text) {
        if (expected != 0 && generation == expected) record(text);
    }

    void attached(JumpRelayActivity activity, String nonce, int id) {
        Session owner = current;
        if (owner == null || !owner.valid(nonce, id) || owner.relay != null) {
            activity.finish();
            return;
        }
        owner.timeline.markRelayAttached(SystemClock.elapsedRealtime());
        owner.relay = activity;
    }

    void visible(JumpRelayActivity activity, String nonce, int id) {
        Session owner = current;
        if (owner == null || owner.accepted || owner.relay != activity) return;
        if (!owner.valid(nonce, id) || readiness() != null || !enabled()
                || ((owner.mode == SessionMode.LOCKED_CONTROL || owner.mode == SessionMode.QUIET_CONTROL)
                        && !controlScreenMatches())) {
            owner.finish("临时屏幕或锁屏状态已变化");
            return;
        }
        long now = SystemClock.elapsedRealtime();
        owner.timeline.markVisible(now);
        lastStageSummary = owner.timeline.formatStageBreakdown(now);
        owner.accepted = true;
        main.removeCallbacks(owner.timeout);
        long holdMs = owner.mode == SessionMode.OFFSCREEN_WAKE
                ? OfficialWidgetWakePolicy.OFFSCREEN_WAKE_DISPLAY_HOLD_MS
                : RELEASE_AFTER_VISIBLE_MS;
        main.postDelayed(owner.release, holdMs);
        owner.listener.visible(activity);
    }

    void detached(JumpRelayActivity activity) {
        if (current != null && current.relay == activity) current.finish("临时页面已关闭");
    }

    boolean owns(JumpRelayActivity activity) {
        return current != null && current.relay == activity && current.accepted
                && (current.mode == SessionMode.LOCKED_CONTROL
                        || current.mode == SessionMode.QUIET_CONTROL
                        || current.mode == SessionMode.PROXIMITY_SILENT_CONTROL);
    }

    void close(JumpRelayActivity activity) {
        if (owns(activity)) current.finish("已结束");
    }

    /** Short-lived pre-bound service lease with zero VirtualDisplay or Activity side effects. */
    private final class WarmLease implements ServiceConnection {
        final Shizuku.UserServiceArgs args;
        final Runnable expire = this::onIdleExpired;
        boolean bound;
        boolean released;
        IJumpDisplay worker;
        Session handoffTarget;

        WarmLease() {
            args = new Shizuku.UserServiceArgs(new ComponentName(app, JumpDisplayService.class))
                    .daemon(false).processNameSuffix("jump").tag("pcc-jump").version(BuildConfig.VERSION_CODE);
        }

        void bind() {
            if (released) return;
            try {
                bound = true;
                Shizuku.bindUserService(args, this);
                main.postDelayed(expire, PREWARM_IDLE_TTL_MS);
            } catch (RuntimeException unavailable) {
                bound = false;
                if (warmLease == this) warmLease = null;
                released = true;
            }
        }

        void handoffTo(Session target) {
            main.removeCallbacks(expire);
            this.handoffTarget = target;
        }

        private void onIdleExpired() {
            if (warmLease == this) {
                warmLease = null;
            }
            if (handoffTarget == null) {
                release();
            }
        }

        void release() {
            if (released) return;
            released = true;
            main.removeCallbacks(expire);
            try { if (worker != null) worker.destroy(); } catch (RemoteException | RuntimeException ignored) {}
            try { if (bound) Shizuku.unbindUserService(args, this, true); } catch (RuntimeException ignored) {}
            worker = null;
        }

        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            main.post(() -> {
                if (released) return;
                IJumpDisplay connected = IJumpDisplay.Stub.asInterface(binder);
                if (handoffTarget != null) {
                    handoffTarget.onWarmConnected(connected);
                    return;
                }
                worker = connected;
                try {
                    if (worker != null) worker.warmup();
                } catch (RemoteException | RuntimeException ignored) {
                }
            });
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            main.post(() -> {
                if (handoffTarget != null) {
                    handoffTarget.onServiceDisconnected(name);
                    return;
                }
                if (warmLease == this) warmLease = null;
                released = true;
            });
        }
    }

    private final class Session implements ServiceConnection {
        final SessionMode mode;
        final Listener listener;
        final String nonce = UUID.randomUUID().toString();
        final long started = SystemClock.elapsedRealtime();
        final long deadline = started + PREPARE_MS;
        final StageTimeline timeline = new StageTimeline(started);
        final Runnable timeout = () -> finish("临时屏幕准备超时");
        final Runnable release = () -> finish("临时屏幕已释放");
        final Runnable lost = () -> finish("Shizuku 连接中断");
        final Shizuku.OnBinderDeadListener death = () -> main.post(lost);
        final WarmLease adoptedWarm;
        volatile boolean closed;
        boolean accepted, bound;
        volatile int displayId = -1;
        IJumpDisplay worker;
        Shizuku.UserServiceArgs args;
        JumpRelayActivity relay;
        PendingIntent intent;
        PowerManager.WakeLock wake;

        Session(SessionMode mode, Listener listener, WarmLease adoptedWarm) {
            this.mode = mode;
            this.listener = listener;
            this.adoptedWarm = adoptedWarm;
        }

        boolean valid(String key, int display) {
            return !closed && nonce.equals(key) && display > 0 && displayId == display
                    && SystemClock.elapsedRealtime() < deadline;
        }

        @SuppressLint("WakelockTimeout")
        void bind() {
            if (closed) return;
            main.postDelayed(timeout, PREPARE_MS);
            try {
                if (mode != SessionMode.ENV_CHECK) {
                    wake = app.getSystemService(PowerManager.class).newWakeLock(
                            PowerManager.PARTIAL_WAKE_LOCK, "PocketCar:Jump");
                    wake.acquire(WAKE_LOCK_MS);
                }
                Intent target = new Intent(app, JumpRelayActivity.class).putExtra("run", nonce)
                        .setData(android.net.Uri.fromParts("pcc-jump", nonce, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
                intent = PendingIntent.getActivity(app, 0, target,
                        PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
                Shizuku.addBinderDeadListener(death);

                if (adoptedWarm != null && !adoptedWarm.released && adoptedWarm.bound) {
                    adoptedWarm.handoffTo(this);
                    args = adoptedWarm.args;
                    if (adoptedWarm.worker != null) {
                        timeline.markPrewarmed(SystemClock.elapsedRealtime());
                        openDisplayWithWorker(adoptedWarm.worker);
                        return;
                    }
                    // Warm bind is already in flight; wait for its onServiceConnected callback.
                    return;
                }

                args = new Shizuku.UserServiceArgs(new ComponentName(app, JumpDisplayService.class))
                        .daemon(false).processNameSuffix("jump").tag("pcc-jump").version(BuildConfig.VERSION_CODE);
                bound = true;
                Shizuku.bindUserService(args, this);
            } catch (RuntimeException e) { finish("无法启动 Shizuku 临时服务"); }
        }

        void onWarmConnected(IJumpDisplay prewarmedWorker) {
            if (closed || worker != null) return;
            timeline.markPrewarmed(SystemClock.elapsedRealtime());
            openDisplayWithWorker(prewarmedWorker);
        }

        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            main.post(() -> {
                if (closed || worker != null) return;
                timeline.markBindConnected(SystemClock.elapsedRealtime());
                openDisplayWithWorker(IJumpDisplay.Stub.asInterface(binder));
            });
        }

        @SuppressLint("ApplySharedPref")
        private void openDisplayWithWorker(IJumpDisplay connectedWorker) {
            if (closed || worker != null) return;
            if (connectedWorker == null) {
                finish("临时屏幕创建失败");
                return;
            }
            try {
                worker = connectedWorker;
                worker.open(new IJumpEvents.Stub() {
                    @Override public synchronized PendingIntent relay(int display) {
                        long now = SystemClock.elapsedRealtime();
                        if (closed || display <= 0 || displayId != -1 || now >= deadline) return null;
                        displayId = display;
                        timeline.markDisplayCreated(now);
                        return intent;
                    }
                    @Override public void removalChecked(boolean clean) {
                        long checkedAt = SystemClock.elapsedRealtime();
                        timeline.markRemovalChecked(checkedAt);
                        main.post(() -> {
                            if (closed) return;
                            if (clean) removalVerified = true;
                            else {
                                removalFailed = true;
                                // Persist this one safety decision before handing the queue back.
                                prefs.edit().putInt(BLOCKED_BOOT, boot()).commit();
                                finish("系统未正常回收临时屏幕");
                            }
                        });
                    }
                    @Override public void stopped(int phase) {
                        main.post(() -> finish(switch (phase) {
                            case 0 -> "无法验证临时服务身份";
                            case 1 -> "系统不支持临时屏幕";
                            case 2 -> "无法验证临时屏幕回收";
                            case 3 -> "临时屏幕不满足独立显示条件";
                            case 4 -> "系统未允许打开临时页面";
                            default -> "临时屏幕已关闭";
                        }));
                    }
                }, Build.VERSION.SDK_INT == 36 && !removalVerified);
            } catch (RemoteException | RuntimeException e) { finish("临时屏幕创建失败"); }
        }

        @Override public void onServiceDisconnected(ComponentName name) { main.post(lost); }

        void finish(String reason) {
            if (closed) return;
            closed = true;
            current = null;
            long finishedAt = SystemClock.elapsedRealtime();
            main.removeCallbacks(timeout);
            main.removeCallbacks(release);
            Shizuku.removeBinderDeadListener(death);
            try { if (intent != null) intent.cancel(); } catch (RuntimeException ignored) {}
            try { if (relay != null && !relay.isFinishing()) relay.finish(); } catch (RuntimeException ignored) {}
            try { if (worker != null) worker.destroy(); } catch (RemoteException | RuntimeException ignored) {}
            if (adoptedWarm != null) {
                adoptedWarm.release();
            } else {
                try { if (bound) Shizuku.unbindUserService(args, this, true); } catch (RuntimeException ignored) {}
            }
            if (wake != null && wake.isHeld()) {
                try { wake.release(); } catch (RuntimeException ignored) {}
            }

            String stageBreakdown = timeline.formatStageBreakdown(finishedAt);
            lastStageSummary = reason + " · " + stageBreakdown;

            String eventTitle = mode == SessionMode.ENV_CHECK
                    ? "Shizuku 环境检查"
                    : (mode == SessionMode.OFFSCREEN_WAKE
                            ? "Shizuku 后台唤醒"
                            : (mode == SessionMode.PROXIMITY_SILENT_CONTROL
                                    ? "Shizuku 无感钥匙临时屏" : "Shizuku 临时屏幕"));
            if (accepted) {
                if (mode == SessionMode.ENV_CHECK) last = reason + "（" + stageBreakdown + "）";
                app.appendEvent(eventTitle,
                        reason + " · " + (finishedAt - started) + " 毫秒（" + stageBreakdown + "）", false);
                return;
            }

            if (mode == SessionMode.OFFSCREEN_WAKE) {
                app.appendEvent(eventTitle, reason + "（" + stageBreakdown + "）", false);
                listener.unavailable(reason);
                return;
            }

            String officialAppName = (app.brand == null || app.brand.appName == null || app.brand.appName.isEmpty())
                    ? "车企官方 App" : app.brand.appName;
            JumpPermissionInspector.AuditReport audit = null;
            try {
                audit = permissionAudit(prereqSnapshot());
            } catch (Throwable ignored) {
            }
            JumpPermissionInspector.RomProfile rom = (audit != null && audit.system() != null)
                    ? audit.system().romProfile()
                    : JumpPermissionInspector.currentRomProfile();

            String detailedFailure = timeline.formatDetailedFailureMessage(
                    reason, finishedAt, officialAppName, audit);
            String wearCompactNote = timeline.formatCompactWearFallbackReceipt(
                    reason, finishedAt, officialAppName, rom);

            last = detailedFailure;
            lastFailure = detailedFailure;
            lastWearFallbackReceipt = wearCompactNote;
            app.appendEvent(eventTitle, detailedFailure, true);
            listener.unavailable(detailedFailure);
        }
    }
}
