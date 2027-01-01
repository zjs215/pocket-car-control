package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.ActivityManager;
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
    private static final String[] ROOT_UID_CALLING_PACKAGES = {"android", "com.android.shell"};
    private static final String[] SHELL_UID_CALLING_PACKAGES = {"com.android.shell"};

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

    static String[] candidateCallingPackagesForPrivilegedUid(int uid) {
        return uid == 0 ? ROOT_UID_CALLING_PACKAGES : SHELL_UID_CALLING_PACKAGES;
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

    private static boolean isVerifiedOwnActivityPendingIntent(
            PendingIntent ownActivityIntent,
            int callerUid) {
        return ownActivityIntent != null
                && ownActivityIntent.isActivity()
                && ownActivityIntent.isImmutable()
                && ownActivityIntent.getCreatorUid() == callerUid
                && BuildConfig.APPLICATION_ID.equals(ownActivityIntent.getCreatorPackage());
    }

    private static boolean sendVerifiedPendingIntentToDisplay(
            Context shellCtx,
            PendingIntent ownActivityIntent,
            int targetDisplayId) {
        try {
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
        }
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
            if (!isVerifiedOwnActivityPendingIntent(ownActivityIntent, callerUid)) {
                return false;
            }
            return sendVerifiedPendingIntentToDisplay(shellCtx, ownActivityIntent, targetDisplayId);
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
            invokeAtmMoveRootTask(taskId, targetDisplayId);
            // Note: invokeAtmMoveRootTask is a Z-order no-op when taskId is already on targetDisplayId,
            // so top-Z restoration requires an actual focus / moveTaskToFront assertion.
            if (invokeAtmFocusAndFront(taskId, targetDisplayId)) {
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

    @Override
    public boolean bringExistingHostToFront(
            PendingIntent ownActivityIntent,
            int taskId,
            int targetDisplayId) {
        if (!isPrivilegedShellOrRootUid()
                || Build.VERSION.SDK_INT < 34
                || targetDisplayId <= Display.DEFAULT_DISPLAY) {
            return false;
        }
        touchIdleWatchdog();
        int callerUid = Binder.getCallingUid();
        long token = Binder.clearCallingIdentity();
        try {
            Context shellCtx = verifyCallerAndObtainShell(callerUid);
            boolean focused = false;
            if (taskId > 0) {
                invokeAtmMoveRootTask(taskId, targetDisplayId);
                focused = invokeAtmFocusAndFront(taskId, targetDisplayId);
            }
            boolean reordered = false;
            if (isVerifiedOwnActivityPendingIntent(ownActivityIntent, callerUid)) {
                reordered = sendVerifiedPendingIntentToDisplay(
                        shellCtx, ownActivityIntent, targetDisplayId);
            }
            return focused || reordered;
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
        int myUid = Process.myUid();
        Bundle opts = ActivityOptions.makeBasic()
                .setLaunchDisplayId(targetDisplayId)
                .toBundle();
        try {
            Class<?> smCls = Class.forName("android.os.ServiceManager");
            Class<?> appThreadCls = Class.forName("android.app.IApplicationThread");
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
                    if (tryInvokeMoveTaskToFront(atm, appThreadCls, myUid, taskId, opts)) {
                        any = true;
                    }
                }
            }
            IBinder amRaw = (IBinder) smCls.getMethod("getService", String.class)
                    .invoke(null, "activity");
            if (amRaw != null) {
                Class<?> amStub = Class.forName("android.app.IActivityManager$Stub");
                Object am = amStub.getMethod("asInterface", IBinder.class).invoke(null, amRaw);
                if (am != null && tryInvokeMoveTaskToFront(am, appThreadCls, myUid, taskId, opts)) {
                    any = true;
                }
            }
        } catch (Throwable ignored) {
        }
        return any;
    }

    private static boolean tryInvokeMoveTaskToFront(
            Object managerBinderProxy,
            Class<?> appThreadCls,
            int privilegedUid,
            int taskId,
            Bundle opts) {
        try {
            Method moveFront = managerBinderProxy.getClass().getMethod(
                    "moveTaskToFront",
                    appThreadCls,
                    String.class,
                    int.class,
                    int.class,
                    Bundle.class);
            for (String pkg : candidateCallingPackagesForPrivilegedUid(privilegedUid)) {
                try {
                    moveFront.invoke(
                            managerBinderProxy,
                            null,
                            pkg,
                            taskId,
                            ActivityManager.MOVE_TASK_NO_USER_ACTION,
                            opts);
                    return true;
                } catch (Throwable ignoredCandidate) {
                }
            }
        } catch (NoSuchMethodException ignoredNoMethod) {
        } catch (Throwable ignored) {
        }
        return false;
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
