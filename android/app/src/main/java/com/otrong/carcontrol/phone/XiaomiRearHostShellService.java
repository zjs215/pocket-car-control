package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.Context;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.view.Display;

import java.lang.reflect.Method;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Self-scoped Shizuku UserService (UID 2000 / 0) strictly limited to placing, migrating, or
 * bringing to front our own pre-parked {@link XiaomiRearHostActivity} onto Xiaomi 17 Pro / 18 Pro's
 * built-in secondary rear display ({@code Display.FLAG_OWN_CONTENT_ONLY}). Accepts zero third-party
 * packages or arbitrary commands.
 */
@SuppressLint({"PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "NewApi"})
public final class XiaomiRearHostShellService extends IRearHostShell.Stub {

    private static final long IDLE_EXIT_MS = 45_000L;

    private final ScheduledExecutorService idleTimer = Executors.newSingleThreadScheduledExecutor();
    private ScheduledFuture<?> idleFuture;
    private volatile Context cachedShellContext;
    private volatile int cachedCallerUid = -1;

    public XiaomiRearHostShellService() {
        touchIdleWatchdog();
    }

    private synchronized void touchIdleWatchdog() {
        if (idleFuture != null) {
            idleFuture.cancel(false);
        }
        idleFuture = idleTimer.schedule(this::exitProcess, IDLE_EXIT_MS, TimeUnit.MILLISECONDS);
    }

    private void exitProcess() {
        idleTimer.shutdownNow();
        System.exit(0);
    }

    private static boolean isPrivilegedShellOrRootUid() {
        int myUid = Process.myUid();
        return myUid == ShizukuJump.ADB_SHELL_UID || myUid == 0;
    }

    private Context verifyCallerAndObtainShell(int callerUid) throws Exception {
        Context cached = cachedShellContext;
        if (cached != null && cachedCallerUid == callerUid) {
            return cached;
        }
        Context verified = JumpDisplayService.shell(callerUid);
        cachedCallerUid = callerUid;
        cachedShellContext = verified;
        return verified;
    }

    @Override
    public boolean launchOnDisplay(PendingIntent ownActivityIntent, int targetDisplayId) {
        if (!isPrivilegedShellOrRootUid()
                || Build.VERSION.SDK_INT < 34
                || ownActivityIntent == null
                || targetDisplayId <= Display.DEFAULT_DISPLAY) {
            return false;
        }
        touchIdleWatchdog();
        int callerUid = Binder.getCallingUid();
        long token = Binder.clearCallingIdentity();
        try {
            Context shellCtx = verifyCallerAndObtainShell(callerUid);
            if (!ownActivityIntent.isActivity()
                    || !ownActivityIntent.isImmutable()
                    || ownActivityIntent.getCreatorUid() != callerUid
                    || !BuildConfig.APPLICATION_ID.equals(ownActivityIntent.getCreatorPackage())) {
                return false;
            }
            int bal = Build.VERSION.SDK_INT >= 36
                    ? ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
                    : ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED;
            ActivityOptions opts = ActivityOptions.makeBasic()
                    .setLaunchDisplayId(targetDisplayId)
                    .setPendingIntentBackgroundActivityStartMode(bal);
            ownActivityIntent.send(shellCtx, 0, null, null, null, null, opts.toBundle());
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    @Override
    public boolean moveTaskToDisplay(int taskId, int targetDisplayId) {
        if (!isPrivilegedShellOrRootUid()
                || taskId <= 0
                || targetDisplayId <= Display.DEFAULT_DISPLAY) {
            return false;
        }
        touchIdleWatchdog();
        int callerUid = Binder.getCallingUid();
        long token = Binder.clearCallingIdentity();
        try {
            verifyCallerAndObtainShell(callerUid);
            if (invokeAtmMoveRootTask(taskId, targetDisplayId)) {
                return true;
            }
            return runFixedMoveStackCommand("/system/bin/cmd", "activity", "display", "move-stack",
                    String.valueOf(taskId), String.valueOf(targetDisplayId))
                    || runFixedMoveStackCommand("/system/bin/am", "display", "move-stack",
                    String.valueOf(taskId), String.valueOf(targetDisplayId));
        } catch (Throwable ignored) {
            return false;
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    @Override
    public boolean restoreTaskOnDisplay(int taskId, int targetDisplayId) {
        if (!isPrivilegedShellOrRootUid()
                || taskId <= 0
                || targetDisplayId <= Display.DEFAULT_DISPLAY) {
            return false;
        }
        touchIdleWatchdog();
        int callerUid = Binder.getCallingUid();
        long token = Binder.clearCallingIdentity();
        try {
            verifyCallerAndObtainShell(callerUid);
            boolean moved = invokeAtmMoveRootTask(taskId, targetDisplayId);
            boolean focused = invokeAtmFocusAndFront(taskId, targetDisplayId);
            if (moved || focused) {
                return true;
            }
            return runFixedMoveStackCommand("/system/bin/cmd", "activity", "display", "move-stack",
                    String.valueOf(taskId), String.valueOf(targetDisplayId));
        } catch (Throwable ignored) {
            return false;
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    private static boolean invokeAtmMoveRootTask(int taskId, int targetDisplayId) {
        try {
            Class<?> smCls = Class.forName("android.os.ServiceManager");
            IBinder raw = (IBinder) smCls.getMethod("getService", String.class)
                    .invoke(null, "activity_task");
            if (raw == null) return false;
            Class<?> stubCls = Class.forName("android.app.IActivityTaskManager$Stub");
            Object atm = stubCls.getMethod("asInterface", IBinder.class).invoke(null, raw);
            if (atm == null) return false;
            try {
                Method moveRoot = atm.getClass().getMethod("moveRootTaskToDisplay", int.class, int.class);
                moveRoot.invoke(atm, taskId, targetDisplayId);
                return true;
            } catch (NoSuchMethodException legacy) {
                Method moveStack = atm.getClass().getMethod("moveStackToDisplay", int.class, int.class);
                moveStack.invoke(atm, taskId, targetDisplayId);
                return true;
            }
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean invokeAtmFocusAndFront(int taskId, int targetDisplayId) {
        boolean any = false;
        try {
            Class<?> smCls = Class.forName("android.os.ServiceManager");
            IBinder atmRaw = (IBinder) smCls.getMethod("getService", String.class)
                    .invoke(null, "activity_task");
            if (atmRaw != null) {
                Class<?> atmStub = Class.forName("android.app.IActivityTaskManager$Stub");
                Object atm = atmStub.getMethod("asInterface", IBinder.class).invoke(null, atmRaw);
                if (atm != null) {
                    try {
                        Method setFocus = atm.getClass().getMethod("setFocusedRootTask", int.class);
                        setFocus.invoke(atm, taskId);
                        any = true;
                    } catch (Throwable ignoredFocus) {
                    }
                }
            }
            IBinder amRaw = (IBinder) smCls.getMethod("getService", String.class)
                    .invoke(null, "activity");
            if (amRaw != null) {
                Class<?> amStub = Class.forName("android.app.IActivityManager$Stub");
                Object am = amStub.getMethod("asInterface", IBinder.class).invoke(null, amRaw);
                if (am != null) {
                    Class<?> appThreadCls = Class.forName("android.app.IApplicationThread");
                    Method moveFront = am.getClass().getMethod(
                            "moveTaskToFront",
                            appThreadCls,
                            String.class,
                            int.class,
                            int.class,
                            Bundle.class);
                    String shellPkg = Process.myUid() == 0 ? "root" : "com.android.shell";
                    Bundle opts = ActivityOptions.makeBasic()
                            .setLaunchDisplayId(targetDisplayId)
                            .toBundle();
                    moveFront.invoke(am, null, shellPkg, taskId, 0, opts);
                    any = true;
                }
            }
        } catch (Throwable ignored) {
        }
        return any;
    }

    private static boolean runFixedMoveStackCommand(String... argv) {
        java.lang.Process proc = null;
        try {
            proc = new ProcessBuilder(argv).redirectErrorStream(true).start();
            return proc.waitFor(1200, TimeUnit.MILLISECONDS) && proc.exitValue() == 0;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (proc != null) {
                if (proc.isAlive()) proc.destroyForcibly();
                try { proc.getInputStream().close(); } catch (Exception ignored) {}
            }
        }
    }

    @Override
    public synchronized void destroy() {
        if (!isPrivilegedShellOrRootUid()) return;
        if (idleFuture != null) {
            idleFuture.cancel(false);
        }
        exitProcess();
    }
}
