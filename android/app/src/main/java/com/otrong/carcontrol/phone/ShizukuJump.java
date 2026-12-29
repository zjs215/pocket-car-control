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
    private static final String KEY = "jump_enabled";
    private static final String BLOCKED_BOOT = "unsafe_cleanup_boot";
    private static final long PREPARE_MS = 4800;
    private boolean removalVerified;
    private boolean removalFailed;
    private final GarageApp app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;
    private Session current;
    private String last = "暂无记录";
    private long generation;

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
            out.append("前置状态：全部满足（允许跳转已开启 + Shizuku 已就绪 + 增强模式已开启，保存后锁屏息屏可尝试临时屏跳转）");
        } else {
            out.append("前置待补齐：允许跳转与增强模式已勾选，但需先").append(state.actionHint())
                    .append("（未就绪前锁屏将自动回退解锁续跑）");
        }

        String recent = (lastEvent == null || lastEvent.trim().isEmpty()) ? "暂无记录" : lastEvent.trim();
        out.append("\n最近一次 · ").append(recent);
        return out.toString();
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
        if (!enabled && current != null) current.finish("已关闭增强模式");
    }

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
        return formatSettingsStatus(
                prereqSnapshot(),
                foregroundSwitchChecked,
                jumpSwitchChecked,
                brandDeclaresForeground,
                appName,
                last);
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

    boolean lockedOff() {
        KeyguardManager guard = app.getSystemService(KeyguardManager.class);
        PowerManager power = app.getSystemService(PowerManager.class);
        DisplayManager manager = app.getSystemService(DisplayManager.class);
        Display d = manager == null ? null : manager.getDisplay(Display.DEFAULT_DISPLAY);
        return guard != null && guard.isDeviceLocked() && guard.isKeyguardLocked()
                && power != null && !power.isInteractive() && d != null && d.getState() == Display.STATE_OFF;
    }

    void check(Consumer<String> result) {
        if (!enabled()) { result.accept("请先勾选「允许跳转官方 App 执行」与「Shizuku 增强模式」并点击保存"); return; }
        String error = readiness();
        if (error != null) { result.accept(error); return; }
        if (current != null) { result.accept("正在使用临时屏幕，请稍后再试"); return; }
        boolean started = start(true, new Listener() {
            @Override public void visible(JumpRelayActivity relay) {
                current.finish("临时屏幕检查通过，未发送车控");
                result.accept(last);
            }
            @Override public void unavailable(String reason) { result.accept(reason); }
        });
        if (!started) result.accept("当前无法检查，请稍后重试");
    }

    boolean start(boolean check, Listener listener) {
        if (!enabled() || current != null || (!check && !lockedOff()) || readiness() != null) return false;
        generation++;
        current = new Session(check, listener);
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

    void attached(JumpRelayActivity activity, String nonce, int id) {
        Session owner = current;
        if (owner == null || !owner.valid(nonce, id) || owner.relay != null) {
            activity.finish();
            return;
        }
        owner.relay = activity;
    }

    void visible(JumpRelayActivity activity, String nonce, int id) {
        Session owner = current;
        if (owner == null || owner.accepted || owner.relay != activity) return;
        if (!owner.valid(nonce, id) || readiness() != null || !enabled()
                || (!owner.check && !lockedOff())) {
            owner.finish("临时屏幕或锁屏状态已变化");
            return;
        }
        owner.accepted = true;
        main.removeCallbacks(owner.timeout);
        main.postDelayed(owner.release, 8000);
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

    private final class Session implements ServiceConnection {
        final boolean check;
        final Listener listener;
        final String nonce = UUID.randomUUID().toString();
        final long started = SystemClock.elapsedRealtime();
        final long deadline = started + PREPARE_MS;
        final Runnable timeout = () -> finish("临时屏幕准备超时");
        final Runnable release = () -> finish("临时屏幕已释放");
        final Runnable lost = () -> finish("Shizuku 连接中断");
        final Shizuku.OnBinderDeadListener death = () -> main.post(lost);
        volatile boolean closed;
        boolean accepted, bound;
        volatile int displayId = -1;
        IJumpDisplay worker;
        Shizuku.UserServiceArgs args;
        JumpRelayActivity relay;
        PendingIntent intent;
        PowerManager.WakeLock wake;

        Session(boolean check, Listener listener) { this.check = check; this.listener = listener; }

        boolean valid(String key, int display) {
            return !closed && nonce.equals(key) && display > 0 && displayId == display
                    && SystemClock.elapsedRealtime() < deadline;
        }

        @SuppressLint("WakelockTimeout")
        void bind() {
            if (closed) return;
            main.postDelayed(timeout, PREPARE_MS);
            try {
                if (!check) {
                    wake = app.getSystemService(PowerManager.class).newWakeLock(
                            PowerManager.PARTIAL_WAKE_LOCK, "PocketCar:Jump");
                    wake.acquire(13500);
                }
                Intent target = new Intent(app, JumpRelayActivity.class).putExtra("run", nonce)
                        .setData(android.net.Uri.fromParts("pcc-jump", nonce, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
                intent = PendingIntent.getActivity(app, 0, target,
                        PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
                args = new Shizuku.UserServiceArgs(new ComponentName(app, JumpDisplayService.class))
                        .daemon(false).processNameSuffix("jump").tag("pcc-jump").version(BuildConfig.VERSION_CODE);
                Shizuku.addBinderDeadListener(death);
                bound = true;
                Shizuku.bindUserService(args, this);
            } catch (RuntimeException e) { finish("无法启动 Shizuku 临时服务"); }
        }

        @SuppressLint("ApplySharedPref")
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            main.post(() -> {
                if (closed || worker != null) return;
                try {
                    worker = IJumpDisplay.Stub.asInterface(binder);
                    worker.open(new IJumpEvents.Stub() {
                        @Override public synchronized PendingIntent relay(int display) {
                            if (closed || display <= 0 || displayId != -1
                                    || SystemClock.elapsedRealtime() >= deadline) return null;
                            displayId = display;
                            return intent;
                        }
                        @Override public void removalChecked(boolean clean) {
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
            });
        }

        @Override public void onServiceDisconnected(ComponentName name) { main.post(lost); }

        void finish(String reason) {
            if (closed) return;
            closed = true;
            current = null;
            main.removeCallbacks(timeout);
            main.removeCallbacks(release);
            Shizuku.removeBinderDeadListener(death);
            try { if (intent != null) intent.cancel(); } catch (RuntimeException ignored) {}
            try { if (relay != null && !relay.isFinishing()) relay.finish(); } catch (RuntimeException ignored) {}
            try { if (worker != null) worker.destroy(); } catch (RemoteException | RuntimeException ignored) {}
            try { if (bound) Shizuku.unbindUserService(args, this, true); } catch (RuntimeException ignored) {}
            if (wake != null && wake.isHeld()) {
                try { wake.release(); } catch (RuntimeException ignored) {}
            }
            if (!accepted || check) last = reason;
            app.appendEvent(check ? "Shizuku 环境检查" : "Shizuku 临时屏幕",
                    reason + " · " + (SystemClock.elapsedRealtime() - started) + " 毫秒", !accepted);
            if (!accepted) listener.unavailable(reason);
        }
    }
}
