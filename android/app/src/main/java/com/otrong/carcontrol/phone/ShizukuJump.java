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
    private static final long LOCK_WAIT_MS = 15_000;
    private enum Mode { CONTROL, CHECK, LOCKED_CHECK }
    private LockedCheck waitingCheck;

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
            if ("未能发起临时页面请求".equals(baseReason)) return true;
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
                            JumpPermissionInspector.RomProfile.STOCK_ANDROID, officialAppName);
            return cleanReason + " · " + breakdown + "。仅凭此阶段无法判断是否被权限拦截。" + guidance;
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
                if (profile == JumpPermissionInspector.RomProfile.COLOROS) {
                    return cleanReason + "（" + stageClause + "），未点击，按原设置解锁后继续；"
                            + "请核对" + carApp + "的锁屏显示，口袋车控无此项可跳过";
                }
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
            if (jumpSwitchChecked) {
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
            } else if (permAudit != null && permAudit.needsManualVendorPermissionConfirm()) {
                out.append("Shizuku 与双开关已就绪，部分厂商选项无法读取。仅需核对系统实际列出的项目。");
            } else {
                out.append("前置状态：全部满足（允许跳转已开启 + Shizuku 已就绪 + 增强模式已开启，保存后锁屏息屏可尝试临时屏跳转）");
            }
        } else {
            out.append("前置待补齐：允许跳转与增强模式已勾选，但需先").append(state.actionHint())
                    .append("（未就绪前锁屏将自动回退解锁续跑）");
        }

        // Step-by-step full prerequisite checklist whenever brand requires foreground jump or user toggles on jump
        if (brandDeclaresForeground || foregroundSwitchChecked || jumpSwitchChecked) {
            out.append("\n全前置核对清单：");
            boolean step1Install = snapshot != null && snapshot.sdkInt() >= 34 && !snapshot.cleanupBlocked()
                    && (permAudit == null || permAudit.system() == null || !permAudit.system().harmonyNextContainer())
                    && snapshot.installed();
            boolean step2Service = snapshot != null && snapshot.serviceRunning()
                    && !snapshot.preV11() && snapshot.serviceVersion() >= MIN_SERVICE_VERSION
                    && snapshot.serviceUid() == ADB_SHELL_UID;
            boolean step3Auth = state == State.READY;
            boolean step4Switches = foregroundSwitchChecked && jumpSwitchChecked;

            out.append("\n① 安装 Shizuku（Android 14+）：")
                    .append(step1Install ? "[已就绪]" : ("[待完成] " + step1Hint(snapshot, permAudit)));
            out.append("\n② 无线调试/ADB 启动服务：")
                    .append(step2Service ? "[已运行]" : "[待启动] 打开 Shizuku 启动无线调试或电脑 ADB 服务");
            out.append("\n③ 授权口袋车控：")
                    .append(step3Auth ? "[已授权]" : "[待授权] 在 Shizuku「已授权应用」允许口袋车控（点下方检查环境可请求授权）");
            out.append("\n④ 开启双开关并保存：")
                    .append(step4Switches
                            ? "[已勾选] 请确保已点击底部「保存」"
                            : "[待开启] 需同时勾选「允许跳转官方 App 执行」与「Shizuku 增强模式」并保存");

            JumpPermissionInspector.RomProfile rom = (permAudit != null && permAudit.system() != null)
                    ? permAudit.system().romProfile()
                    : JumpPermissionInspector.RomProfile.STOCK_ANDROID;
            out.append("\n⑤ 后台与显示权限（按各应用实际列项核对）：");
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
                out.append("\n   · 请查看「口袋车控」与「").append(targetApp)
                        .append("」的后台运行与弹出权限，未列出的项目可跳过");
            }
            if (rom == JumpPermissionInspector.RomProfile.COLOROS) {
                out.append("\n   · ").append(ForegroundLaunchPolicy.colorOsJumpHint(targetApp));
            }
            out.append("\n   · 路径提示（").append(rom.displayName()).append("）：").append(rom.settingsPathHint());
            out.append("\n⑥ 息屏实测：点「锁屏自检（不发送车控）」，15 秒内锁屏，息屏约 8 秒再解锁查看结果。自检只验证口袋车控临时页。");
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
            if (waitingCheck != null) waitingCheck.stop("增强模式已关闭，自检已取消");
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
            cleanup = cleanupBlocked();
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
        try {
            PrereqSnapshot snap = prereqSnapshot();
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
                notify.accept("Shizuku 已运行并完成授权，可检查临时屏幕");
            }
        } catch (RuntimeException ignored) { notify.accept("请打开 Shizuku 检查服务和授权"); }
    }

    private JumpPreparation.Screen screen() {
        KeyguardManager guard = app.getSystemService(KeyguardManager.class);
        PowerManager power = app.getSystemService(PowerManager.class);
        DisplayManager manager = app.getSystemService(DisplayManager.class);
        Display d = manager == null ? null : manager.getDisplay(Display.DEFAULT_DISPLAY);
        return new JumpPreparation.Screen(guard != null && guard.isDeviceLocked(),
                guard != null && guard.isKeyguardLocked(), power == null || power.isInteractive(),
                d == null ? Display.STATE_UNKNOWN : d.getState());
    }

    boolean lockedOff() { return screen().blockedReason().isEmpty(); }

    void skipped(String reason) {
        skipped(reason, screen());
    }

    private void skipped(String reason, JumpPreparation.Screen state) {
        last = reason + "，已转回解锁续跑";
        app.appendEvent("Shizuku 跳过增强", last + " · " + state.summary(), false);
    }

    /**
     * Lightweight, zero-display, short-TTL ({@code 8s}) {@code UserService} pre-bind triggered only
     * when a wearable {@code prepare} arrives while {@link #lockedOff()} is true. Pre-spawns the
     * {@code :jump} process during user confirmation/long-press so {@code execute} skips the 1.2–2.4s
     * cold {@code app_process} startup without standby battery drain or accidental UI pop-up.
     */
    void prewarmForUpcomingExecute() {
        main.post(() -> {
            if (!enabled() || current != null || warmLease != null || !lockedOff() || readiness() != null) {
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
        if (waitingCheck != null) { result.accept("正在等待锁屏自检，请先取消或完成自检"); return; }
        check(Mode.CHECK, result);
    }

    private void check(Mode mode, Consumer<String> result) {
        if (!enabled()) { result.accept("请先勾选「允许跳转官方 App 执行」与「Shizuku 增强模式」并点击保存"); return; }
        String error = readiness();
        if (error != null) { result.accept(error); return; }
        if (current != null) { result.accept("正在使用临时屏幕，请稍后再试"); return; }
        boolean started = start(mode, new Listener() {
            @Override public void visible(JumpRelayActivity relay) {
                if (mode == Mode.LOCKED_CHECK) {
                    String passed = "锁屏临时页检查通过，未发送车控";
                    current.finish(passed);
                    result.accept(passed);
                    return;
                }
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

    boolean checkingLock() {
        return waitingCheck != null || (current != null && current.mode == Mode.LOCKED_CHECK);
    }

    private boolean checkAllowed() {
        return enabled() && app.actions != null && app.actions.confirmations.foregroundLaunchEnabled()
                && !app.actions.busyForRelay() && !app.actions.hasPendingWidgetObservation()
                && app.actions.activeLockedQueueSnapshot() == null;
    }

    // Only exercises the private blank page. Never creates a continuation or holds a control target.
    @SuppressLint("WakelockTimeout")
    void toggleLockedCheck(Consumer<String> result) {
        if (waitingCheck != null) { waitingCheck.stop("锁屏检查已取消"); return; }
        if (current != null && current.mode == Mode.LOCKED_CHECK) {
            current.finish("锁屏检查已取消");
            return;
        }
        if (current != null || !checkAllowed()) {
            result.accept("请先保存两个开关，并等待当前车控或续跑结束");
            return;
        }
        String error = readiness();
        if (error != null) { result.accept(error); return; }
        LockedCheck task = new LockedCheck(result);
        waitingCheck = task;
        try {
            task.wake = app.getSystemService(PowerManager.class).newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK, "PocketCar:JumpCheck");
            task.wake.acquire(LOCK_WAIT_MS + 1_000);
            last = "请在 15 秒内锁屏并保持息屏，检查后解锁查看结果";
            main.postDelayed(task, 300);
        } catch (RuntimeException unavailable) {
            task.stop("无法准备锁屏检查");
        }
    }

    private final class LockedCheck implements Runnable {
        final long deadline = SystemClock.elapsedRealtime() + LOCK_WAIT_MS;
        final Consumer<String> result;
        PowerManager.WakeLock wake;

        LockedCheck(Consumer<String> result) { this.result = result; }

        @Override public void run() {
            if (waitingCheck != this) return;
            if (current != null || !checkAllowed()) { stop("车控或设置已变化，锁屏检查已取消"); return; }
            JumpPreparation.Screen state = screen();
            if (SystemClock.elapsedRealtime() >= deadline) {
                stop("等待锁屏超时" + (state.blockedReason().isEmpty() ? "" : "，" + state.blockedReason()));
            } else if (!state.blockedReason().isEmpty()) {
                main.postDelayed(this, 300);
            } else {
                waitingCheck = null;
                try {
                    check(Mode.LOCKED_CHECK, message -> {
                        last = message;
                        result.accept(message);
                    });
                } finally { release(); }
            }
        }

        void stop(String reason) {
            waitingCheck = null;
            main.removeCallbacks(this);
            release();
            last = reason;
            app.appendEvent("Shizuku 锁屏检查", reason + " · " + screen().summary(), false);
            result.accept(reason);
        }

        void release() {
            if (wake != null && wake.isHeld()) {
                try { wake.release(); } catch (RuntimeException ignored) {}
            }
        }
    }

    boolean start(boolean check, Listener listener) {
        return start(check ? Mode.CHECK : Mode.CONTROL, listener);
    }

    private boolean start(Mode mode, Listener listener) {
        if (!enabled()) return false;
        if (mode == Mode.CONTROL && waitingCheck != null) waitingCheck.stop("收到车控，已取消锁屏检查");
        JumpPreparation.Screen state = screen();
        String reason = current != null ? "临时屏正忙"
                : mode != Mode.CHECK && !state.blockedReason().isEmpty() ? state.blockedReason() : readiness();
        if (reason != null) {
            if (mode == Mode.CONTROL) skipped(reason, state);
            return false;
        }
        generation++;
        lastFailure = "";
        lastWearFallbackReceipt = "";
        WarmLease adopted = warmLease;
        warmLease = null;
        current = new Session(mode, listener, state, adopted);
        main.post(current::bind);
        return true;
    }

    void cancelPreparation() {
        if (current != null && !current.accepted && !current.check) current.finish("本次准备已取消");
    }

    long generation() { return generation; }

    void record(String text) {
        last = text;
        app.appendEvent("Shizuku 增强模式", text, false);
    }

    void observed(long expected, String text) {
        if (expected != 0 && generation == expected) record(text);
    }

    void attached(JumpRelayActivity activity, String nonce, int id, boolean restored) {
        Session owner = current;
        if (owner == null || !owner.nonce.equals(nonce) || owner.relay != null) {
            activity.finish();
            return;
        }
        owner.mark(JumpPreparation.Stage.CREATED);
        if (restored || !owner.valid(nonce, id)) {
            activity.finish();
            owner.finish(restored ? "临时页面已重建" : "临时页面的显示器或会话无效");
            return;
        }
        owner.timeline.markRelayAttached(SystemClock.elapsedRealtime());
        owner.relay = activity;
        owner.mark(JumpPreparation.Stage.ATTACHED);
    }

    boolean preparing(JumpRelayActivity activity, JumpPreparation.Stage stage) {
        Session owner = current;
        if (owner == null || owner.relay != activity || owner.accepted || owner.closed) return false;
        owner.mark(stage);
        if (owner.progress.remaining(SystemClock.elapsedRealtime()) > 0) return true;
        owner.timeout.run();
        return false;
    }

    void visible(JumpRelayActivity activity, String nonce, int id) {
        Session owner = current;
        if (owner == null || owner.accepted || owner.relay != activity) return;
        if (!owner.valid(nonce, id) || readiness() != null || !enabled()
                || (owner.mode != Mode.CHECK && !lockedOff())
                || (owner.mode == Mode.LOCKED_CHECK && !checkAllowed())) {
            owner.finish("临时屏幕或锁屏状态已变化");
            return;
        }
        long now = SystemClock.elapsedRealtime();
        owner.timeline.markVisible(now);
        lastStageSummary = owner.timeline.formatStageBreakdown(now);
        owner.mark(JumpPreparation.Stage.READY);
        owner.accepted = true;
        main.removeCallbacks(owner.timeout);
        main.postDelayed(owner.release, RELEASE_AFTER_VISIBLE_MS);
        owner.listener.visible(activity);
    }

    void detached(JumpRelayActivity activity) {
        if (current != null && current.relay == activity) current.finish("临时页面已关闭");
    }

    boolean owns(JumpRelayActivity activity) {
        return current != null && current.relay == activity && current.accepted && !current.check;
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
        final Mode mode;
        final JumpPreparation.Screen initial;
        final boolean check;
        final Listener listener;
        final String nonce = UUID.randomUUID().toString();
        final long started = SystemClock.elapsedRealtime();
        final JumpPreparation progress = new JumpPreparation(started);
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

        Session(Mode mode, Listener listener, JumpPreparation.Screen initial, WarmLease adoptedWarm) {
            this.mode = mode;
            this.initial = initial;
            this.adoptedWarm = adoptedWarm;
            check = mode != Mode.CONTROL;
            this.listener = listener;
        }

        void mark(JumpPreparation.Stage stage) {
            if (!closed) progress.mark(stage, SystemClock.elapsedRealtime());
        }

        boolean valid(String key, int display) {
            return !closed && nonce.equals(key) && display > 0 && displayId == display
                    && progress.remaining(SystemClock.elapsedRealtime()) > 0;
        }

        @SuppressLint("WakelockTimeout")
        void bind() {
            if (closed) return;
            long remaining = progress.remaining(SystemClock.elapsedRealtime());
            if (remaining == 0) { timeout.run(); return; }
            mark(JumpPreparation.Stage.BINDING);
            main.postDelayed(timeout, remaining);
            try {
                if (mode != Mode.CHECK) {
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
            if (progress.remaining(SystemClock.elapsedRealtime()) == 0) { timeout.run(); return; }
            mark(JumpPreparation.Stage.CONNECTED);
            if (connectedWorker == null) {
                finish("临时屏幕创建失败");
                return;
            }
            try {
                worker = connectedWorker;
                worker.open(new IJumpEvents.Stub() {
                    @Override public void progress(int stage) {
                        switch (stage) {
                            case OPEN -> mark(JumpPreparation.Stage.OPEN);
                            case PROBE -> mark(JumpPreparation.Stage.PROBE);
                            case CREATING -> mark(JumpPreparation.Stage.CREATING);
                            case VALIDATING -> mark(JumpPreparation.Stage.VALIDATING);
                            case SENDING -> mark(JumpPreparation.Stage.SENDING);
                            case SENT -> mark(JumpPreparation.Stage.SENT);
                        }
                    }
                    @Override public synchronized PendingIntent relay(int display) {
                        long now = SystemClock.elapsedRealtime();
                        if (closed || display <= 0 || displayId != -1 || progress.remaining(now) == 0) return null;
                        displayId = display;
                        timeline.markDisplayCreated(now);
                        mark(JumpPreparation.Stage.REQUESTED);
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
                            case 4 -> "未能发起临时页面请求";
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
            String label = mode == Mode.LOCKED_CHECK ? "Shizuku 锁屏检查"
                    : check ? "Shizuku 环境检查" : "Shizuku 临时屏幕";

            String stageBreakdown = timeline.formatStageBreakdown(finishedAt);
            String trace = initial.summary() + " · " + progress.summary();
            String diagnosis = "临时屏幕准备超时".equals(reason) ? progress.timeoutReason() : reason;
            lastStageSummary = diagnosis + " · " + stageBreakdown + " · " + trace;

            if (accepted) {
                if (check) last = reason + "（" + stageBreakdown + "）";
                app.appendEvent(label,
                        reason + " · " + (finishedAt - started) + " 毫秒（" + stageBreakdown + "） · " + trace, false);
                return;
            }

            String officialAppName = (app.brand == null || app.brand.appName == null || app.brand.appName.isEmpty())
                    ? "车企官方 App" : app.brand.appName;
            JumpPermissionInspector.AuditReport audit = null;
            if (StageTimeline.isPermissionSuspectFailure(reason, timeline.stuckStage())) {
                try {
                    audit = permissionAudit(prereqSnapshot());
                } catch (RuntimeException ignored) {
                    // An unavailable permission report must never block the unlock continuation.
                }
            }
            JumpPermissionInspector.RomProfile rom = (audit != null && audit.system() != null)
                    ? audit.system().romProfile()
                    : JumpPermissionInspector.currentRomProfile();

            String detailedFailure = timeline.formatDetailedFailureMessage(
                    reason, finishedAt, officialAppName, audit);
            String wearCompactNote = timeline.formatCompactWearFallbackReceipt(
                    reason, finishedAt, officialAppName, rom);

            if (!diagnosis.equals(reason)) {
                detailedFailure = diagnosis + detailedFailure.substring(reason.length());
            }
            last = detailedFailure;
            lastFailure = detailedFailure;
            lastWearFallbackReceipt = wearCompactNote;
            app.appendEvent(label, detailedFailure + " · " + trace, true);
            listener.unavailable(detailedFailure);
        }
    }
}
