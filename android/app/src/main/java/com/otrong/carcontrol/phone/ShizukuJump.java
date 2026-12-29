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

    String readiness() {
        if (Build.VERSION.SDK_INT < 34) return "需要 Android 14 或更高版本";
        try {
            if (cleanupBlocked()) return "系统未正常回收临时屏幕，本次开机改用解锁续跑";
            if (!Shizuku.pingBinder()) {
                return app.getPackageManager().getLaunchIntentForPackage(MANAGER) == null
                        ? "未找到 Shizuku" : "请先启动 Shizuku 服务";
            }
            if (Shizuku.isPreV11() || Shizuku.getVersion() < 13) return "需要 Shizuku 13 或更高版本";
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return "等待 Shizuku 授权";
            if (Shizuku.getUid() != 2000) return "请使用 Shizuku 的 ADB 模式";
            return null;
        } catch (RuntimeException e) { return "Shizuku 暂不可用"; }
    }

    String status() {
        String environment = enabled() ? readiness() : "增强模式已关闭";
        return (environment == null ? "Shizuku 已连接并授权" : environment)
                + "\n最近一次 · " + last;
    }

    void request(Activity activity, Consumer<String> notify) {
        try {
            if (cleanupBlocked()) { notify.accept(readiness()); return; }
            if (Build.VERSION.SDK_INT >= 34 && Shizuku.pingBinder() && !Shizuku.isPreV11()
                    && Shizuku.getVersion() >= 13 && Shizuku.checkSelfPermission() != 0) {
                if (Shizuku.shouldShowRequestPermissionRationale()) {
                    notify.accept("请在 Shizuku 的授权应用中允许口袋车控");
                } else {
                    Shizuku.requestPermission(REQUEST);
                }
                return;
            }
            String state = readiness();
            if (state != null) {
                notify.accept(state);
                Intent manager = activity.getPackageManager().getLaunchIntentForPackage(MANAGER);
                if (Build.VERSION.SDK_INT >= 34 && manager != null) activity.startActivity(manager);
            } else {
                notify.accept("Shizuku 已授权，可检查临时屏幕");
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
        if (!enabled()) { result.accept("请先开启并保存增强模式"); return; }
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
