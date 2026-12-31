package com.otrong.carcontrol.phone;

import android.content.ComponentName;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.SystemClock;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import rikka.shizuku.Shizuku;

/** Serializes all shell work off the main thread. One physical lease, no queue of vehicle actions. */
final class TripBridge {
    private static final String UID = "restore.uid", PKG = "restore.package", MODE = "restore.mode";
    private static final String FROZEN_PKG = "frozen.package", FROZEN_UID = "frozen.uid";
    private final GarageApp app;
    private final Handler main;
    private final SharedPreferences prefs;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Consumer<String> log;
    private final Runnable close = this::release;
    private volatile long generation;
    private volatile long until;
    private long lastIdle;
    private Link link; // IO thread only
    private boolean owns;
    private long journalGeneration; // IO thread only
    TripBridge(GarageApp app, Handler main, SharedPreferences prefs, Consumer<String> log) {
        this.app = app;
        this.main = main;
        this.prefs = prefs;
        this.log = log;
    }

    private final class Link implements ServiceConnection {
        final CountDownLatch connected = new CountDownLatch(1);
        final Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                new ComponentName(app, TripSupportService.class)).daemon(false)
                .processNameSuffix("travel").tag("pcc-travel").version(BuildConfig.VERSION_CODE);
        volatile ITripSupport api;

        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            api = ITripSupport.Stub.asInterface(binder);
            connected.countDown();
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            api = null;
            connected.countDown();
        }
    }

    static boolean available() {
        try {
            return android.os.Build.VERSION.SDK_INT >= 34 && Shizuku.pingBinder() && !Shizuku.isPreV11()
                    && Shizuku.getVersion() >= ShizukuJump.MIN_SERVICE_VERSION
                    && Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
                    && Shizuku.getUid() == ShizukuJump.ADB_SHELL_UID;
        } catch (RuntimeException | LinkageError unavailable) { return false; }
    }

    private ITripSupport obtain() throws Exception {
        if (!available()) throw new IllegalStateException();
        if (link == null || link.api == null || !link.api.asBinder().pingBinder()) {
            unbind();
            link = new Link();
            Shizuku.bindUserService(link.args, link);
            if (!link.connected.await(3200, TimeUnit.MILLISECONDS) || link.api == null) {
                unbind();
                throw new IllegalStateException();
            }
        }
        return link.api;
    }

    private void unbind() {
        if (link == null) return;
        try { Shizuku.unbindUserService(link.args, link, true); } catch (RuntimeException ignored) {}
        link = null;
    }

    boolean pending() { return prefs.contains(MODE); }

    boolean hasFrozenJournal() {
        String pkg = prefs.getString(FROZEN_PKG, "");
        return pkg != null && !pkg.isEmpty();
    }

    String frozenJournalPackage() {
        String pkg = prefs.getString(FROZEN_PKG, "");
        return pkg == null ? "" : pkg;
    }

    private void note(String message) { main.post(() -> log.accept(message)); }

    boolean recordLease(int mode, String pkg, int uid) {
        journalGeneration++;
        return prefs.edit().putInt(MODE, mode).putString(PKG, pkg).putInt(UID, uid).commit();
    }

    private void clearJournal() {
        owns = false;
        // SettingsProvider persists asynchronously. Keep the recovery entry through that window.
        // A process restart during the grace period leaves the entry for explicit review.
        long journal = ++journalGeneration;
        main.postDelayed(() -> io.execute(() -> {
            if (journal == journalGeneration && !owns)
                prefs.edit().remove(MODE).remove(PKG).remove(UID).apply();
        }), 5_000L);
    }

    /**
     * Synchronously (with bounded timeout) or asynchronously unfreezes the official car app if
     * currently disabled so subsequent widget clicks or broadcasts can wake the target package.
     */
    boolean ensureUnfrozen(String pkg, boolean blockBriefly) {
        if (pkg == null || pkg.isBlank()) return false;
        int currentEnabled;
        int uid;
        try {
            PackageManager pm = app.getPackageManager();
            uid = pm.getPackageUid(pkg, 0);
            currentEnabled = pm.getApplicationEnabledSetting(pkg);
        } catch (Exception missing) {
            return false;
        }
        boolean currentlyDisabled = TripPolicy.isPackageDisabledState(currentEnabled);
        if (!currentlyDisabled && !pkg.equals(frozenJournalPackage())) {
            return false;
        }
        if (!available()) {
            if (currentlyDisabled) {
                note("官方应用处于冻结状态，但当前 Shizuku 未连接，请先启动 Shizuku 解冻");
            }
            return false;
        }
        Future<Boolean> task = io.submit(() -> {
            try {
                int code = obtain().setPackageFrozen(pkg, uid, false);
                if (code == TripSupportService.FREEZE_CHANGED || code == TripSupportService.FREEZE_ALREADY) {
                    if (pkg.equals(prefs.getString(FROZEN_PKG, ""))) {
                        prefs.edit().remove(FROZEN_PKG).remove(FROZEN_UID).apply();
                    }
                    if (code == TripSupportService.FREEZE_CHANGED) {
                        note("已自动解冻本车官方应用以响应车控");
                    }
                    if (until == 0) unbind();
                    return code == TripSupportService.FREEZE_CHANGED;
                }
            } catch (Exception | LinkageError ignored) {
            }
            if (until == 0) unbind();
            return false;
        });
        if (!blockBriefly) return false;
        try {
            return Boolean.TRUE.equals(task.get(TripPolicy.UNFREEZE_SETTLE_WAIT_MS, TimeUnit.MILLISECONDS));
        } catch (Exception timeout) {
            return false;
        }
    }

    void freezeAfterIdle(String pkg) {
        if (pkg == null || pkg.isBlank() || !available()) return;
        io.execute(() -> {
            try {
                PackageManager pm = app.getPackageManager();
                int uid = pm.getPackageUid(pkg, 0);
                int currentEnabled = pm.getApplicationEnabledSetting(pkg);
                if (TripPolicy.isPackageDisabledState(currentEnabled)) {
                    prefs.edit().putString(FROZEN_PKG, pkg).putInt(FROZEN_UID, uid).apply();
                    if (until == 0) unbind();
                    return;
                }
                int code = obtain().setPackageFrozen(pkg, uid, true);
                if (code == TripSupportService.FREEZE_CHANGED) {
                    prefs.edit().putString(FROZEN_PKG, pkg).putInt(FROZEN_UID, uid).apply();
                    note("控车已完成，已自动冻结本车官方应用节省后台耗电");
                } else if (code == TripSupportService.FREEZE_SKIPPED_FOREGROUND) {
                    note("检测到官方应用正在前台使用，本轮跳过自动冻结");
                }
            } catch (Exception | LinkageError ignored) {
            }
            if (until == 0) unbind();
        });
    }

    void unfreezeJournaledIfAny(Consumer<Boolean> done) {
        String pkg = frozenJournalPackage();
        int savedUid = prefs.getInt(FROZEN_UID, -1);
        if (pkg.isEmpty()) {
            if (done != null) main.post(() -> done.accept(true));
            return;
        }
        io.execute(() -> {
            boolean ok = false;
            try {
                int uid = savedUid > 0 ? savedUid : app.getPackageManager().getPackageUid(pkg, 0);
                int code = obtain().setPackageFrozen(pkg, uid, false);
                if (code == TripSupportService.FREEZE_CHANGED || code == TripSupportService.FREEZE_ALREADY) {
                    prefs.edit().remove(FROZEN_PKG).remove(FROZEN_UID).apply();
                    ok = true;
                }
            } catch (Exception | LinkageError ignored) {
            }
            if (until == 0) unbind();
            boolean restored = ok;
            if (done != null) main.post(() -> done.accept(restored));
        });
    }

    void request(String pkg, TripPolicy.Route route, boolean idle, boolean prewarm) {
        request(pkg, route, idle, prewarm, "");
    }

    void request(String pkg, TripPolicy.Route route, boolean idle, boolean prewarm, String wifi) {
        if (!prewarm && !idle && route == TripPolicy.Route.KEEP) return;
        long now = SystemClock.elapsedRealtime();
        if (now >= until) {
            until = now + TripPolicy.LEASE_MS;
            main.removeCallbacks(close);
            main.postDelayed(close, TripPolicy.LEASE_MS);
        }
        long ticket = generation, deadline = until;
        io.execute(() -> {
            if (ticket != generation || SystemClock.elapsedRealtime() >= deadline) return;
            try {
                int uid = app.getPackageManager().getPackageUid(pkg, 0);
                ITripSupport api = obtain();
                if (ticket != generation || SystemClock.elapsedRealtime() >= deadline) return;
                int mode = pending() ? 0 : switch (route) {
                    case CELL -> TripSupportService.CELL;
                    case WIFI_OFF -> TripSupportService.WIFI;
                    default -> 0;
                };
                long tick = SystemClock.elapsedRealtime();
                boolean boost = idle && (lastIdle == 0 || tick - lastIdle >= 10_000L);
                if (!boost && mode == 0) return;
                int result = api.prepare(pkg, uid, mode, boost, deadline, wifi);
                if ((result & TripSupportService.IDLE) != 0) {
                    lastIdle = tick;
                    note("已申请短时后台联网，最长 10 秒");
                }
                if ((result & (TripSupportService.CELL | TripSupportService.WIFI)) != 0) {
                    owns = true;
                    if (!recordLease(mode, pkg, uid)) {
                        restore();
                        return;
                    }
                    note(mode == TripSupportService.CELL ? "已设置本车官方应用优先使用移动数据"
                            : "本轮已请求临时关闭 Wi-Fi");
                }
                if ((result & TripSupportService.DENIED) != 0) note("系统未允许部分增强，沿用原流程");
            } catch (Exception | LinkageError e) {
                note("无法使用 Shizuku 出行服务，沿用原流程");
            }
        });
    }

    private void restore() {
        if (!owns) return;
        try {
            if (link != null && link.api != null && link.api.release()) {
                clearJournal();
                note("已释放本轮网络设置");
                return;
            }
        } catch (Exception ignored) {}
        owns = false;
        note("网络恢复未核实，请在「Shizuku 增强」中检查");
    }

    void release() {
        generation++;
        if (until == 0) return;
        until = 0;
        main.removeCallbacks(close);
        io.execute(() -> { restore(); unbind(); });
    }

    void recover(Consumer<Boolean> done) {
        io.execute(() -> {
            boolean ok = !pending();
            try {
                if (pending() && obtain().recover(prefs.getString(PKG, ""), prefs.getInt(UID, -1), prefs.getInt(MODE, 0))) {
                    clearJournal();
                    ok = true;
                }
                if (hasFrozenJournal()) {
                    String fPkg = frozenJournalPackage();
                    int fUid = prefs.getInt(FROZEN_UID, -1);
                    if (fUid <= 0) fUid = app.getPackageManager().getPackageUid(fPkg, 0);
                    int code = obtain().setPackageFrozen(fPkg, fUid, false);
                    if (code == TripSupportService.FREEZE_CHANGED || code == TripSupportService.FREEZE_ALREADY) {
                        prefs.edit().remove(FROZEN_PKG).remove(FROZEN_UID).apply();
                    } else {
                        ok = false;
                    }
                }
            } catch (Exception ignored) {}
            if (until == 0) unbind();
            boolean restored = ok;
            main.post(() -> done.accept(restored));
        });
    }

    void inspect(String pkg, Consumer<Integer> result) {
        io.execute(() -> {
            int bucket = -1;
            try { bucket = obtain().standby(pkg, app.getPackageManager().getPackageUid(pkg, 0)); }
            catch (Exception ignored) {}
            if (until == 0) unbind();
            int value = bucket;
            main.post(() -> result.accept(value));
        });
    }
}
