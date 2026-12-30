package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.wifi.WifiManager;
import android.os.Binder;
import android.os.Process;
import android.os.SystemClock;

import java.lang.reflect.Proxy;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** ADB UserService. No vehicle commands, app launches, network traffic or arbitrary shell commands. */
@SuppressLint({"PrivateApi", "SoonBlockedPrivateApi", "MissingPermission", "WifiManagerPotentialLeak"})
public final class TripSupportService extends ITripSupport.Stub {
    static final int CELL = 1, WIFI = 2, IDLE = 4, EXISTING = 8, DENIED = 16;
    private static final String KEY = "mobile_data_preferred_uids";
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private ScheduledFuture<?> expiry;
    private int ownedUid;
    private boolean wifiChanged;
    private Context wifiObserver;
    private final BroadcastReceiver wifiEvents = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            if (isInitialStickyBroadcast()) return;
            int state = intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN);
            synchronized (TripSupportService.this) {
                // If the user or OS takes over, a later manual switch-off must be respected.
                if (state == WifiManager.WIFI_STATE_ENABLING || state == WifiManager.WIFI_STATE_ENABLED) {
                    wifiChanged = false;
                    stopWifiObserver();
                }
            }
        }
    };
    private Context shell;

    private interface Op<T> { T run(Context context) throws Exception; }

    private synchronized <T> T run(Op<T> op, T failure) {
        if (android.os.Build.VERSION.SDK_INT < 34 || Process.myUid() != 2000) return failure;
        int caller = Binder.getCallingUid();
        long identity = Binder.clearCallingIdentity();
        try {
            shell = JumpDisplayService.shell(caller);
            return op.run(shell);
        } catch (Exception | LinkageError denied) {
            if (BuildConfig.DEBUG) {
                // Stage and exception class only. Never log SSIDs, package names or settings values.
                Throwable cause = denied.getCause() == null ? denied : denied.getCause();
                android.util.Log.d("PccTrip", cause.getClass().getSimpleName() + " at "
                        + (cause.getStackTrace().length == 0 ? "unknown" : cause.getStackTrace()[0].getMethodName()));
            }
            return failure;
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private static boolean valid(Context c, String pkg, int uid) throws Exception {
        if (uid < 10000 || uid >= 20000 || pkg == null || pkg.equals(BuildConfig.APPLICATION_ID)) return false;
        PackageManager pm = c.getPackageManager();
        String[] names = pm.getPackagesForUid(uid);
        return names != null && names.length == 1 && pkg.equals(names[0]) && pm.getPackageUid(pkg, 0) == uid;
    }

    @Override public int standby(String pkg, int uid) {
        return run(c -> {
            if (!valid(c, pkg, uid)) return -1;
            return (int) UsageStatsManager.class.getMethod("getAppStandbyBucket", String.class)
                    .invoke(c.getSystemService(UsageStatsManager.class), pkg);
        }, -1);
    }

    // ADB UserService has no Application. Use the system settings command with fixed argv,
    // never sh -c. Only the validated UID list is variable, including its semicolon delimiters.
    private static String settings(String operation, String value) throws Exception {
        ProcessBuilder builder = new ProcessBuilder("/system/bin/cmd", "settings", "--user", "0",
                operation, "secure", KEY);
        if (value != null) builder.command().add(value);
        java.lang.Process proc = builder.redirectErrorStream(true).start();
        try {
            if (!proc.waitFor(1500, TimeUnit.MILLISECONDS) || proc.exitValue() != 0)
                throw new IllegalStateException("settings");
            byte[] data = new byte[4097];
            int size = 0;
            while (size < data.length) {
                int count = proc.getInputStream().read(data, size, data.length - size);
                if (count < 0) return new String(data, 0, size, java.nio.charset.StandardCharsets.UTF_8).trim();
                size += count;
            }
            throw new IllegalStateException("settings size");
        } finally {
            if (proc.isAlive()) proc.destroyForcibly();
            proc.getInputStream().close();
        }
    }

    private static String read() throws Exception {
        String raw = settings("get", null);
        return "null".equals(raw) ? null : raw;
    }

    private boolean change(int uid, boolean add) throws Exception {
        String before = read();
        String after = TripPolicy.changeUid(before, uid, add);
        if (Objects.equals(before, after) || before == null && after.isEmpty()) return !add;
        if (!Objects.equals(read(), before)) return false;
        if (add) ownedUid = uid; // Even if post-write readback fails, the watchdog will try to restore.
        if (after.isEmpty()) settings("delete", null);
        else settings("put", after);
        String current = read();
        return TripPolicy.changeUid(current, uid, true).equals(current) == add;
    }

    @SuppressWarnings("deprecation")
    private static boolean wifi(Context c, boolean on) {
        WifiManager manager = c.getSystemService(WifiManager.class);
        return manager != null && (manager.isWifiEnabled() == on || manager.setWifiEnabled(on));
    }

    private static int ap(Context c) throws Exception {
        return (int) WifiManager.class.getMethod("getWifiApState").invoke(c.getSystemService(WifiManager.class));
    }

    private void stopWifiObserver() {
        if (wifiObserver == null) return;
        try { wifiObserver.unregisterReceiver(wifiEvents); } catch (RuntimeException ignored) {}
        wifiObserver = null;
    }

    @SuppressWarnings("deprecation")
    private boolean mayDisableWifi(Context c, String expected) throws Exception {
        if (expected == null || expected.isEmpty() || ap(c) != 11) return false;
        WifiManager wifi = c.getSystemService(WifiManager.class);
        if (wifi == null || !wifi.isWifiEnabled() || wifi.getConnectionInfo() == null) return false;
        String actual = NetworkSuppressionGate.normalizeSsid(wifi.getConnectionInfo().getSSID());
        if (!expected.equals(actual)) return false;
        android.net.ConnectivityManager cm = c.getSystemService(android.net.ConnectivityManager.class);
        var active = cm.getNetworkCapabilities(cm.getActiveNetwork());
        if (active == null || !active.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) return false;
        boolean mobile = false;
        for (android.net.Network n : cm.getAllNetworks()) {
            var caps = cm.getNetworkCapabilities(n);
            if (caps == null) continue;
            if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) return false;
            if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)
                    && TripNetwork.usable(caps)) mobile = true;
        }
        return mobile;
    }

    @Override public int prepare(String pkg, int uid, int route, boolean idle, long deadline, String approvedSsid) {
        return run(c -> {
            long remaining = deadline - SystemClock.elapsedRealtime();
            if (remaining < 800 || remaining > TripPolicy.LEASE_MS || !valid(c, pkg, uid)) {
                if (BuildConfig.DEBUG) android.util.Log.d("PccTrip", remaining < 800 ? "expired" : "identity");
                return DENIED;
            }
            int result = 0;
            if (idle) {
                try {
                    Class<?> type = Class.forName("android.os.PowerExemptionManager");
                    type.getMethod("addToTemporaryAllowList", String.class, int.class, String.class, long.class)
                            .invoke(c.getSystemService(type), pkg, 316, "PCC", Math.min(10_000L, remaining));
                    result |= IDLE;
                } catch (Exception unavailable) { result |= DENIED; }
            }
            if (route == 0) return result;
            if (ownedUid != 0 || wifiChanged) return result | EXISTING;
            if (route == CELL) {
                String before = read();
                if (TripPolicy.changeUid(before, uid, true).equals(before)) return result | EXISTING;
                if (!startWatchdog(deadline)) return result | DENIED;
                if (!change(uid, true)) return result | DENIED;
                return result | CELL;
            }
            if (route == WIFI && android.os.Build.VERSION.SDK_INT >= 34
                    && mayDisableWifi(c, approvedSsid) && startWatchdog(deadline)) {
                c.registerReceiver(wifiEvents, new IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION),
                        Context.RECEIVER_NOT_EXPORTED);
                wifiObserver = c;
                if (c.getSystemService(WifiManager.class).isWifiEnabled() && wifi(c, false)) {
                    wifiChanged = true;
                    return result | WIFI;
                }
                stopWifiObserver();
            }
            return result | DENIED;
        }, DENIED);
    }

    // Only arm after validation. An earlier rejected request must never expire a later lease.
    private boolean startWatchdog(long deadline) {
        long remaining = deadline - SystemClock.elapsedRealtime();
        if (remaining < 500) return false;
        if (expiry != null) expiry.cancel(false);
        expiry = timer.schedule(this::restore, remaining, TimeUnit.MILLISECONDS);
        return true;
    }

    private synchronized boolean restore() {
        try {
            if (ownedUid != 0 && !change(ownedUid, false)) return false;
            ownedUid = 0;
            if (wifiChanged && (ap(shell) != 11 || !wifi(shell, true))) return false;
            stopWifiObserver();
            wifiChanged = false;
            if (expiry != null) expiry.cancel(false);
            return true;
        } catch (Exception e) { return false; }
    }

    @Override public boolean release() { return run(c -> restore(), false); }

    // Only called after explicit confirmation for the journaled package and mode.
    @Override public boolean recover(String pkg, int uid, int route) {
        return run(c -> valid(c, pkg, uid) && (route == CELL ? change(uid, false)
                : route == WIFI && ap(c) == 11 && wifi(c, true)), false);
    }

    private static boolean securedHotspot(Context c) throws Exception {
        Object config = WifiManager.class.getMethod("getSoftApConfiguration")
                .invoke(c.getSystemService(WifiManager.class));
        if (config == null) return false;
        int security = (int) config.getClass().getMethod("getSecurityType").invoke(config);
        // Restrict automation to WPA2-PSK, WPA3 transition and WPA3-SAE. No password access.
        return security == 1 || security == 2 || security == 3;
    }

    // Tethering (with upstream), never startSoftAp. Leave existing hotspots untouched.
    @Override public int hotspot(boolean enable) {
        return run(c -> {
            int state = ap(c);
            if (enable && state == 13 || !enable && state == 11) return EXISTING;
            if (state != (enable ? 11 : 13) || enable && !securedHotspot(c)) return DENIED;
            Class<?> type = Class.forName("android.net.TetheringManager");
            Object tether = c.getSystemService(type);
            if (enable) {
                Class<?> callback = Class.forName("android.net.TetheringManager$StartTetheringCallback");
                CountDownLatch ready = new CountDownLatch(1);
                AtomicBoolean success = new AtomicBoolean();
                Object observer = Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{callback},
                        (self, method, args) -> {
                            switch (method.getName()) {
                                case "onTetheringStarted" -> { success.set(true); ready.countDown(); }
                                case "onTetheringFailed" -> ready.countDown();
                                case "hashCode" -> { return System.identityHashCode(self); }
                                case "equals" -> { return self == args[0]; }
                                case "toString" -> { return "PCC"; }
                            }
                            return null;
                        });
                type.getMethod("startTethering", int.class, Executor.class, callback)
                        .invoke(tether, 0, (Executor) Runnable::run, observer);
                if (ready.await(5, TimeUnit.SECONDS) && !success.get()) return DENIED;
            } else type.getMethod("stopTethering", int.class).invoke(tether, 0);
            for (int i = 0; i < 20; i++) {
                if (ap(c) == (enable ? 13 : 11)) return 0;
                Thread.sleep(100);
            }
            return DENIED;
        }, DENIED);
    }

    @Override public synchronized void destroy() {
        if (Process.myUid() != 2000) return;
        restore();
        timer.shutdownNow();
        System.exit(0);
    }
}
