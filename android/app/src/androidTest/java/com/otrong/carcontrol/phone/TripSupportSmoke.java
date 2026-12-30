package com.otrong.carcontrol.phone;

import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import rikka.shizuku.Shizuku;

/** Explicit isolated emulator test using ONLY the test APK as a stand-in for another app. */
final class TripSupportSmoke {
    static String exercise(Instrumentation runner, boolean recover) throws Exception {
        runner.runOnMainSync(() -> {});
        GarageApp app = (GarageApp) runner.getTargetContext().getApplicationContext();
        if (Build.VERSION.SDK_INT < 34 || !Build.MODEL.contains("sdk_gphone")
                || app.isArmed() || app.widgets != null && app.widgets.primary() != null)
            throw new AssertionError("requires unarmed blank test emulator");
        String pkg = runner.getContext().getPackageName();
        if (!pkg.equals(BuildConfig.APPLICATION_ID + ".test")) throw new AssertionError("test APK only");
        int uid = app.getPackageManager().getPackageUid(pkg, 0);
        for (int i = 0; i < 70 && !Shizuku.pingBinder(); i++) Thread.sleep(100);
        if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission() != 0 || Shizuku.getUid() != 2000)
            throw new AssertionError("Shizuku ADB not ready");
        if (!TripBridge.available() || !app.actions.jump.prereqSnapshot(false).isReady())
            throw new AssertionError("travel service unavailable");
        boolean displayBlocked = app.actions.jump.cleanupBlocked();
        if (displayBlocked && app.actions.jump.prereqSnapshot().isReady())
            throw new AssertionError("display guard lost");
        if (recover) {
            // Only used on a disposable AVD with this test APK's prior preference confirmed.
            TripBridge bridge = app.trip.bridge;
            if (bridge.pending() || !bridge.recordLease(TripSupportService.CELL, pkg, uid))
                throw new AssertionError("not a blank recovery journal");
            ArrayBlockingQueue<Boolean> restored = new ArrayBlockingQueue<>(1);
            bridge.recover(restored::offer);
            if (!Boolean.TRUE.equals(restored.poll(10, TimeUnit.SECONDS)) || !bridge.pending())
                throw new AssertionError("recovery or grace period");
            Thread.sleep(6000);
            if (bridge.pending()) throw new AssertionError("journal not released");
            return "PASS isolated recovery, journal retained through delayed settings write";
        }
        var args = new Shizuku.UserServiceArgs(new ComponentName(app, TripSupportService.class))
                .daemon(false).processNameSuffix("traveltest").tag("pcc-trip-test").version(BuildConfig.VERSION_CODE);
        ArrayBlockingQueue<ITripSupport> queue = new ArrayBlockingQueue<>(1);
        ServiceConnection conn = new ServiceConnection() {
            public void onServiceConnected(ComponentName name, IBinder service) {
                queue.offer(ITripSupport.Stub.asInterface(service));
            }
            public void onServiceDisconnected(ComponentName name) {}
        };
        Shizuku.bindUserService(args, conn);
        ITripSupport service = null;
        try {
            service = queue.poll(12, TimeUnit.SECONDS);
            if (service == null) throw new AssertionError("bind timed out");
            int bucket = service.standby(pkg, uid);
            int denied = service.prepare(pkg, uid + 1, TripSupportService.CELL, false,
                    SystemClock.elapsedRealtime() + 8000, "");
            if (denied != TripSupportService.DENIED) throw new AssertionError("uid guard");
            if (service.prepare(pkg, uid, TripSupportService.CELL, false, SystemClock.elapsedRealtime() - 1, "")
                    != TripSupportService.DENIED) throw new AssertionError("expired request");
            if (service.prepare(pkg, uid, TripSupportService.WIFI, false, SystemClock.elapsedRealtime() + 4000, "")
                    != TripSupportService.DENIED) throw new AssertionError("wifi without allowlist");
            int first = service.prepare(pkg, uid, TripSupportService.CELL, true,
                    SystemClock.elapsedRealtime() + 9000, "");
            if ((first & TripSupportService.CELL) == 0) throw new AssertionError("cell result=" + first + " bucket=" + bucket);
            if (service.prepare(pkg, uid, TripSupportService.CELL, false, SystemClock.elapsedRealtime() + 9000, "")
                    != TripSupportService.EXISTING) throw new AssertionError("duplicate lease");
            if (!service.release()) throw new AssertionError("restore");
            int timed = service.prepare(pkg, uid, TripSupportService.CELL, false,
                    SystemClock.elapsedRealtime() + 3500, "");
            if (timed != TripSupportService.CELL) throw new AssertionError("second lease=" + timed);
            Thread.sleep(5100);
            int again = service.prepare(pkg, uid, TripSupportService.CELL, false,
                    SystemClock.elapsedRealtime() + 8500, "");
            if (again != TripSupportService.CELL || !service.release()) throw new AssertionError("expiry=" + again);
            return "PASS isolated trip UID guard, preference apply/restore/expiry, bucket=" + bucket
                    + " doze=" + ((first & TripSupportService.IDLE) != 0) + " displayBlocked=" + displayBlocked;
        } finally {
            if (service != null) service.release();
            Shizuku.unbindUserService(args, conn, true);
        }
    }
}
