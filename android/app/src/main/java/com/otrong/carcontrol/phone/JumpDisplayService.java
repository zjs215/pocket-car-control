package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.Context;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.view.Display;

import java.util.concurrent.atomic.AtomicBoolean;

/** One disposable display. The only launch capability accepted here belongs to the phone app. */
@SuppressLint({"PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "NewApi"})
public final class JumpDisplayService extends IJumpDisplay.Stub {
    private static final long PREWARM_IDLE_WATCHDOG_MS = 12_000L;
    private static final long OPEN_WATCHDOG_MS = 16_500L;
    private static final long ACTIVE_DISPLAY_HOLD_MS = 11_500L;

    private final AtomicBoolean used = new AtomicBoolean();
    private final AtomicBoolean prewarmWatchdogStarted = new AtomicBoolean();
    private volatile Thread worker;
    private volatile boolean stopped;
    private volatile Context cachedShellContext;
    private volatile int cachedCallerUid = -1;

    public JumpDisplayService() {}

    @Override public synchronized void warmup() {
        if (Process.myUid() != 2000 || Build.VERSION.SDK_INT < 34 || used.get() || stopped) return;
        int uid = Binder.getCallingUid();
        if (prewarmWatchdogStarted.compareAndSet(false, true)) {
            Thread idleWatchdog = new Thread(() -> {
                SystemClock.sleep(PREWARM_IDLE_WATCHDOG_MS);
                if (!used.get()) {
                    System.exit(0);
                }
            }, "PCC-prewarm-deadline");
            idleWatchdog.setDaemon(true);
            idleWatchdog.start();
        }
        Thread prewarmWorker = new Thread(() -> {
            try {
                if (stopped || used.get()) return;
                Context ctx = shell(uid);
                cachedCallerUid = uid;
                cachedShellContext = ctx;
                Class.forName("android.view.DisplayInfo");
                Class.forName("android.view.WindowManagerGlobal");
                Class.forName("android.view.IWindowManager");
            } catch (Throwable ignored) {
                // Warmup is strictly best-effort; open() re-verifies caller identity from scratch.
            }
        }, "PCC-prewarm");
        prewarmWorker.setDaemon(true);
        prewarmWorker.start();
    }

    @Override public synchronized void open(IJumpEvents events, boolean checkRemoval) {
        if (events == null) return;
        if (Process.myUid() != 2000 || Build.VERSION.SDK_INT < 34 || !used.compareAndSet(false, true)) {
            try { events.stopped(0); } catch (RemoteException ignored) {}
            return;
        }
        int uid = Binder.getCallingUid();
        worker = new Thread(() -> runOnce(uid, events, checkRemoval), "PCC-display");
        worker.start();
        Thread watchdog = new Thread(() -> {
            SystemClock.sleep(OPEN_WATCHDOG_MS);
            System.exit(0);
        }, "PCC-display-deadline");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    @Override public synchronized void destroy() {
        if (Process.myUid() != 2000) return;
        stopped = true;
        if (worker == null || !worker.isAlive()) System.exit(0);
        else worker.interrupt();
    }

    private static int flag(Class<?> type, String name) throws ReflectiveOperationException {
        return type.getField(name).getInt(null);
    }

    private static int group(Display display) throws ReflectiveOperationException {
        Class<?> cls = Class.forName("android.view.DisplayInfo");
        Object info = cls.getConstructor().newInstance();
        Display.class.getMethod("getDisplayInfo", cls).invoke(display, info);
        return cls.getField("displayGroupId").getInt(info);
    }

    private Context resolveVerifiedShell(int uid) throws Exception {
        Context prewarmed = cachedShellContext;
        if (prewarmed != null && cachedCallerUid == uid) {
            return prewarmed;
        }
        return shell(uid);
    }

    private static Context shell(int uid) throws Exception {
        Class<?> at = Class.forName("android.app.ActivityThread");
        Object thread = at.getMethod("currentActivityThread").invoke(null);
        Context system = (Context) at.getMethod("getSystemContext").invoke(thread);
        if (system.getPackageManager().getPackageUid(BuildConfig.APPLICATION_ID, 0) != uid)
            throw new SecurityException("caller");
        return system.createPackageContext("com.android.shell", 0);
    }

    // Only query the size of our own short-lived display. No window, task or package lists.
    private static boolean windowExists(int id) throws ReflectiveOperationException {
        Object wm = Class.forName("android.view.WindowManagerGlobal")
                .getMethod("getWindowManagerService").invoke(null);
        android.graphics.Point size = new android.graphics.Point();
        Class.forName("android.view.IWindowManager")
                .getMethod("getInitialDisplaySize", int.class, android.graphics.Point.class)
                .invoke(wm, id, size);
        return size.x > 0 && size.y > 0;
    }

    // Some Android 16 releases drop the logical display before WindowManager can remove it.
    // Test an empty display first, without starting any Activity or touching a widget.
    private boolean removalWorks(DisplayManager dm, ImageReader sink, int flags) throws Exception {
        VirtualDisplay probe = dm.createVirtualDisplay("Pocket Car Check", 720, 1280, 320,
                sink.getSurface(), flags);
        if (probe == null) throw new IllegalStateException("no probe");
        int id;
        try {
            id = probe.getDisplay().getDisplayId();
            if (id <= 0) throw new IllegalStateException("no display");
            for (int i = 0; i < 8 && !windowExists(id); i++) Thread.sleep(40);
            if (stopped || !windowExists(id)) throw new IllegalStateException("no window context");
            probe.setSurface(null);
            Thread.sleep(100);
        } finally { probe.release(); }
        for (int i = 0; i < 16 && !stopped; i++) {
            Thread.sleep(80);
            if (dm.getDisplay(id) == null && !windowExists(id)) return true;
        }
        return false;
    }

    private void runOnce(int uid, IJumpEvents events, boolean checkRemoval) {
        HandlerThread drain = new HandlerThread("PCC-discard");
        ImageReader sink = null;
        VirtualDisplay vd = null;
        int phase = 0;
        try {
            events.progress(IJumpEvents.OPEN);
            Context context = resolveVerifiedShell(uid);
            events.asBinder().linkToDeath(this::destroy, 0);
            if (stopped) return;
            phase = 1;
            drain.start();
            sink = ImageReader.newInstance(720, 1280, PixelFormat.RGBA_8888, 3);
            // Drain buffers without reading, storing or transmitting pixels.
            sink.setOnImageAvailableListener(reader -> {
                try (Image ignored = reader.acquireLatestImage()) { /* release only */ }
                catch (IllegalStateException closed) { /* shutdown */ }
            }, new Handler(drain.getLooper()));
            int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                    | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                    | flag(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_TRUSTED")
                    | flag(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP")
                    | flag(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED")
                    | flag(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL");
            for (String focus : new String[]{"OWN_FOCUS", "STEAL_TOP_FOCUS_DISABLED"}) {
                try { flags |= flag(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_" + focus); }
                catch (ReflectiveOperationException unavailable) { /* optional on older releases */ }
            }
            DisplayManager dm = context.getSystemService(DisplayManager.class);
            if (checkRemoval) {
                phase = 2;
                events.progress(IJumpEvents.PROBE);
                boolean clean = removalWorks(dm, sink, flags);
                if (stopped) return;
                events.removalChecked(clean);
                if (!clean) return;
            }
            phase = 3;
            events.progress(IJumpEvents.CREATING);
            vd = dm.createVirtualDisplay("Pocket Car Control", 720, 1280, 320, sink.getSurface(), flags);
            if (vd == null || stopped) return;
            events.progress(IJumpEvents.VALIDATING);
            Display d = vd.getDisplay();
            int required = flag(Display.class, "FLAG_TRUSTED") | flag(Display.class, "FLAG_ALWAYS_UNLOCKED");
            if (d == null || d.getDisplayId() <= 0 || (d.getFlags() & required) != required
                    || group(d) == group(dm.getDisplay(Display.DEFAULT_DISPLAY))) return;
            for (int i = 0; i < 12 && d.getState() != Display.STATE_ON; ++i) Thread.sleep(75);
            if (stopped || !d.isValid() || d.getState() != Display.STATE_ON) return;
            phase = 4;
            PendingIntent own = events.relay(d.getDisplayId());
            if (stopped || own == null || !own.isActivity() || !own.isImmutable()
                    || uid != own.getCreatorUid() || !BuildConfig.APPLICATION_ID.equals(own.getCreatorPackage())) return;
            int bal = Build.VERSION.SDK_INT >= 36 ? ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
                    : ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED;
            ActivityOptions opts = ActivityOptions.makeBasic().setLaunchDisplayId(d.getDisplayId())
                    .setPendingIntentBackgroundActivityStartMode(bal);
            events.progress(IJumpEvents.SENDING);
            own.send(context, 0, null, null, null, null, opts.toBundle());
            phase = 5;
            events.progress(IJumpEvents.SENT);
            Thread.sleep(ACTIVE_DISPLAY_HOLD_MS);
        } catch (Exception | LinkageError unavailable) {
            // The app owns fallback and never receives window data or exception text.
        } finally {
            // Give WindowManager a display-off event before the logical display disappears.
            // Some Android 16 builds otherwise keep the last secondary Activity resumed.
            if (vd != null) {
                try {
                    vd.setSurface(null);
                    SystemClock.sleep(450);
                } catch (RuntimeException ignored) {}
                try { vd.release(); } catch (RuntimeException ignored) {}
            }
            if (sink != null) sink.close();
            drain.quitSafely();
            try { events.stopped(phase); } catch (RemoteException ignored) {}
        }
    }
}
