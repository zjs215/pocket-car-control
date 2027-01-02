package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.app.AppOpsManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuBinderWrapper;
import rikka.shizuku.SystemServiceHelper;

/**
 * Zero-notification rear-screen interactive cockpit controller
 * ({@link XiaomiRearEnhancementPolicy.CarrierMode#WINDOW_OVERLAY}).
 *
 * <p>On Xiaomi 17 Pro / 18 Pro (HyperOS 3.0.318+ / HyperOS 4):
 * <ul>
 *   <li>Display 1 carries {@code XiaomiRearScreenModel.DISPLAY_FLAG_OWN_CONTENT_ONLY} (blocking
 *       app-UID {@code TYPE_APPLICATION_OVERLAY});</li>
 *   <li>HyperOS {@code ActivityStarterImpl.isAllowedToStartOnRearDisplay()} allows
 *       {@code miui.rear.policy=1} activities when unlocked, but blocks cold-starting new
 *       activities on Display 1 while {@code isKeyguardLocked() == true}.</li>
 * </ul>
 * Therefore this controller pre-parks our translucent {@link XiaomiRearHostActivity} onto
 * {@code rearDisplayId} via Shizuku {@code UID 2000} while unlocked (keeping it sleeping with zero
 * redraws during {@code STATE_OFF / DOZE}) and brings the already-parked {@code taskId} to the top
 * of Display 1 via {@code IActivityTaskManager} / {@code IActivityManager} / {@link IRearHostShell}
 * whenever the locked rear screen lights up or when an outside touch promotes
 * {@code com.xiaomi.subscreencenter} above the minimized bottom swipe-up capsule.
 */
@SuppressLint({"PrivateApi", "DiscouragedPrivateApi", "ClickableViewAccessibility"})
final class XiaomiRearOverlayController {

    private static final DateTimeFormatter REAR_CLOCK_FMT = DateTimeFormatter.ofPattern("H:mm");
    private static final int MIUI_EXTRA_FLAG_SHOW_ON_LOCK_SCREEN = 0x00001000;
    private static final int MIUI_OP_AUTO_START = 10008;
    private static final long HOST_LAUNCH_WATCHDOG_MS = 2_600L;
    private static final long SHELL_IDLE_UNBIND_MS = 25_000L;
    private static final long WAKE_REASSERT_FIRST_MS = 180L;
    private static final long WAKE_REASSERT_SECOND_MS = 480L;
    private static final long WAKE_REASSERT_THIRD_MS = 960L;
    private static final long COVERED_RESURFACE_DELAY_MS = 260L;
    private static final long COVERED_RESURFACE_VERIFY_MS = 680L;

    private record FramePayload(
            String title,
            String heroLine,
            String subtitleLine,
            int subtitleColor,
            Bitmap carThumb,
            XiaomiRearScreenModel.BackgroundStyle bgStyle,
            int accentColor,
            List<PhoneCockpitCard.TileModel> slots,
            List<Bitmap> renderedSlotIcons,
            boolean modelArmed,
            boolean showButtonBackground,
            CarAction pendingConfirm,
            XiaomiRearScreenModel.LensGeometry lensGeo,
            XiaomiRearScreenModel.LensRingsSpec ringsSpec,
            List<XiaomiRearScreenModel.RearSwitchableVehicle> switchableVehicles,
            XiaomiRearFaceAuthCoordinator.FaceUiSnapshot faceUi,
            XiaomiRearEnvironmentModel.EnvironmentDisplaySpec envSpec,
            boolean carouselLocked) {}

    private final Context appContext;
    private final IntConsumer onSlotTapped;
    private final Runnable onRefreshTapped;
    private final Runnable onFallbackRequired;
    private final Runnable onUnexpectedHostDetached;
    private final Runnable onSwitchHeaderTapped;
    private final Consumer<String> onSelectVehicle;
    private final Runnable onFaceCancelTapped;
    private final Runnable onFaceRetryTapped;
    private final Runnable onWeatherProbeRequested;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService shellExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pcc-rear-host-shell");
        t.setDaemon(true);
        return t;
    });

    private WindowManager attachedWindowManager;
    private RearDirectOverlayView attachedView;
    private XiaomiRearHostActivity activeHostActivity;
    private int activeHostTaskId = -1;
    private int attachedDisplayId = -1;
    private boolean collapsedToCapsule;
    private boolean displayListenerRegistered;
    private boolean intentionalDetachInProgress;

    private String activeNonce = "";
    private int pendingTargetDisplayId = -1;
    private boolean launchInFlight;
    private boolean launchAttemptedWhileLocked;
    private boolean directHostFailedForCurrentWake;
    private boolean lockedColdStartDeferredUntilUnlock;
    private int coveredResurfaceCountThisWake;
    private long lastCoveredResurfaceElapsedMs = -1L;
    private XiaomiRearEnhancementPolicy.WakePresentation currentWakePresentation =
            XiaomiRearEnhancementPolicy.WakePresentation.EXPANDED;
    private FramePayload latestFrame;
    private ShellLease shellLease;

    private final Runnable launchWatchdogRunnable = () -> {
        if (!launchInFlight) return;
        launchInFlight = false;
        if (activeHostActivity == null || attachedDisplayId <= Display.DEFAULT_DISPLAY) {
            handleLaunchFailure(launchAttemptedWhileLocked);
        }
    };

    private final Runnable wakeReassertFirstRunnable = this::reassertParkedHostIfNotResumed;
    private final Runnable wakeReassertSecondRunnable = this::reassertParkedHostIfNotResumed;
    private final Runnable wakeReassertThirdRunnable = this::reassertParkedHostIfNotResumed;
    private final Runnable coveredResurfaceRunnable = this::resurfaceCoveredParkedHostIfNeeded;
    private final Runnable coveredResurfaceVerifyRunnable = this::reassertParkedHostIfNotResumed;
    private final Runnable idleUnbindShellRunnable = this::releaseShellLeaseAsync;
    private final Runnable pickerAutoCloseRunnable = this::closeVehiclePickerDrawer;
    private final Runnable autoCollapseRunnable = this::collapseToSwipeHandleIfExpanded;

    private final DisplayManager.DisplayListener activeDisplayWatcher = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int displayId) {}

        @Override public void onDisplayRemoved(int displayId) {
            if (displayId == attachedDisplayId || displayId == pendingTargetDisplayId) {
                detachWindow();
            }
        }

        @Override public void onDisplayChanged(int displayId) {
            int trackedId = attachedDisplayId > Display.DEFAULT_DISPLAY
                    ? attachedDisplayId : pendingTargetDisplayId;
            if (trackedId <= Display.DEFAULT_DISPLAY || displayId != trackedId) return;
            DisplayManager dm = appContext.getSystemService(DisplayManager.class);
            Display d = dm == null ? null : dm.getDisplay(displayId);
            if (d == null) {
                detachWindow();
            } else if (!XiaomiRearScreenModel.isRearDisplayStateInteractive(d.getState())) {
                onRearDisplayTurnedOff();
            }
        }
    };

    XiaomiRearOverlayController(
            Context appContext,
            IntConsumer onSlotTapped,
            Runnable onRefreshTapped) {
        this(appContext, onSlotTapped, onRefreshTapped, null, null);
    }

    XiaomiRearOverlayController(
            Context appContext,
            IntConsumer onSlotTapped,
            Runnable onRefreshTapped,
            Runnable onFallbackRequired) {
        this(appContext, onSlotTapped, onRefreshTapped, onFallbackRequired, null);
    }

    XiaomiRearOverlayController(
            Context appContext,
            IntConsumer onSlotTapped,
            Runnable onRefreshTapped,
            Runnable onFallbackRequired,
            Runnable onUnexpectedHostDetached) {
        this(appContext, onSlotTapped, onRefreshTapped, onFallbackRequired, onUnexpectedHostDetached, null, null);
    }

    XiaomiRearOverlayController(
            Context appContext,
            IntConsumer onSlotTapped,
            Runnable onRefreshTapped,
            Runnable onFallbackRequired,
            Runnable onUnexpectedHostDetached,
            Runnable onSwitchHeaderTapped,
            Consumer<String> onSelectVehicle) {
        this(appContext, onSlotTapped, onRefreshTapped, onFallbackRequired, onUnexpectedHostDetached,
                onSwitchHeaderTapped, onSelectVehicle, null, null);
    }

    XiaomiRearOverlayController(
            Context appContext,
            IntConsumer onSlotTapped,
            Runnable onRefreshTapped,
            Runnable onFallbackRequired,
            Runnable onUnexpectedHostDetached,
            Runnable onSwitchHeaderTapped,
            Consumer<String> onSelectVehicle,
            Runnable onFaceCancelTapped,
            Runnable onFaceRetryTapped) {
        this(appContext, onSlotTapped, onRefreshTapped, onFallbackRequired, onUnexpectedHostDetached,
                onSwitchHeaderTapped, onSelectVehicle, onFaceCancelTapped, onFaceRetryTapped, null);
    }

    XiaomiRearOverlayController(
            Context appContext,
            IntConsumer onSlotTapped,
            Runnable onRefreshTapped,
            Runnable onFallbackRequired,
            Runnable onUnexpectedHostDetached,
            Runnable onSwitchHeaderTapped,
            Consumer<String> onSelectVehicle,
            Runnable onFaceCancelTapped,
            Runnable onFaceRetryTapped,
            Runnable onWeatherProbeRequested) {
        this.appContext = appContext.getApplicationContext();
        this.onSlotTapped = onSlotTapped == null ? idx -> {} : onSlotTapped;
        this.onRefreshTapped = onRefreshTapped == null ? () -> {} : onRefreshTapped;
        this.onFallbackRequired = onFallbackRequired == null ? () -> {} : onFallbackRequired;
        this.onUnexpectedHostDetached = onUnexpectedHostDetached == null ? () -> {} : onUnexpectedHostDetached;
        this.onSwitchHeaderTapped = onSwitchHeaderTapped == null ? () -> {} : onSwitchHeaderTapped;
        this.onSelectVehicle = onSelectVehicle == null ? id -> {} : onSelectVehicle;
        this.onFaceCancelTapped = onFaceCancelTapped == null ? () -> {} : onFaceCancelTapped;
        this.onFaceRetryTapped = onFaceRetryTapped == null ? () -> {} : onFaceRetryTapped;
        this.onWeatherProbeRequested = onWeatherProbeRequested == null ? () -> {} : onWeatherProbeRequested;
    }

    static boolean canDrawRearOverlay(Context context) {
        return context != null && Settings.canDrawOverlays(context);
    }

    static boolean isShizukuReadyForRearHost() {
        try {
            if (Build.VERSION.SDK_INT < 34
                    || !Shizuku.pingBinder()
                    || Shizuku.isPreV11()
                    || Shizuku.getVersion() < ShizukuJump.MIN_SERVICE_VERSION
                    || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
            int uid = Shizuku.getUid();
            return uid == ShizukuJump.ADB_SHELL_UID || uid == 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean tryAutoGrantOwnOverlayOpsViaShizuku(Context context) {
        if (context == null) return false;
        try {
            if (!isShizukuReadyForRearHost()) {
                return false;
            }
            int myUid = Process.myUid();
            String myPkg = context.getPackageName();
            IBinder raw = SystemServiceHelper.getSystemService(Context.APP_OPS_SERVICE);
            if (raw != null) {
                Class<?> stubCls = Class.forName("com.android.internal.app.IAppOpsService$Stub");
                Object service = stubCls.getMethod("asInterface", IBinder.class)
                        .invoke(null, new ShizukuBinderWrapper(raw));
                if (service != null) {
                    Method setMode = service.getClass().getMethod(
                            "setMode", int.class, int.class, String.class, int.class);
                    setMode.invoke(service, JumpPermissionInspector.AOSP_OP_SYSTEM_ALERT_WINDOW,
                            myUid, myPkg, AppOpsManager.MODE_ALLOWED);
                    int[] xiaomiOps = {
                            MIUI_OP_AUTO_START,
                            JumpPermissionInspector.XIAOMI_OP_SHOW_WHEN_LOCKED,
                            JumpPermissionInspector.XIAOMI_OP_BACKGROUND_START_ACTIVITY
                    };
                    for (int op : xiaomiOps) {
                        try {
                            setMode.invoke(service, op, myUid, myPkg, AppOpsManager.MODE_ALLOWED);
                        } catch (Throwable ignoredMiuiOp) {
                        }
                    }
                }
            }
            try {
                IBinder idleRaw = SystemServiceHelper.getSystemService("deviceidle");
                if (idleRaw != null) {
                    Class<?> idleStub = Class.forName("android.os.IDeviceIdleController$Stub");
                    Object idleSvc = idleStub.getMethod("asInterface", IBinder.class)
                            .invoke(null, new ShizukuBinderWrapper(idleRaw));
                    if (idleSvc != null) {
                        Method addWhitelist = idleSvc.getClass().getMethod(
                                "addPowerSaveWhitelistApp", String.class);
                        addWhitelist.invoke(idleSvc, myPkg);
                    }
                }
            } catch (Throwable ignoredDeviceIdle) {
            }
            return Settings.canDrawOverlays(context);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean moveTaskToDisplayViaShizukuBinder(int taskId, int targetDisplayId) {
        if (taskId <= 0 || targetDisplayId <= Display.DEFAULT_DISPLAY) return false;
        try {
            if (!isShizukuReadyForRearHost()) return false;
            IBinder raw = SystemServiceHelper.getSystemService("activity_task");
            if (raw == null) return false;
            Class<?> stubCls = Class.forName("android.app.IActivityTaskManager$Stub");
            Object atm = stubCls.getMethod("asInterface", IBinder.class)
                    .invoke(null, new ShizukuBinderWrapper(raw));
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

    static boolean restoreTaskToFrontOnDisplayViaShizukuBinder(int taskId, int targetDisplayId) {
        if (taskId <= 0 || targetDisplayId <= Display.DEFAULT_DISPLAY) return false;
        moveTaskToDisplayViaShizukuBinder(taskId, targetDisplayId);
        boolean zOrderAsserted = false;
        try {
            if (!isShizukuReadyForRearHost()) return false;
            int shizukuUid = Shizuku.getUid();
            String[] candidatePkgs =
                    XiaomiRearHostShellService.candidateCallingPackagesForPrivilegedUid(shizukuUid);
            Bundle opts = ActivityOptions.makeBasic()
                    .setLaunchDisplayId(targetDisplayId)
                    .toBundle();
            Class<?> appThreadCls = Class.forName("android.app.IApplicationThread");

            IBinder atmRaw = SystemServiceHelper.getSystemService("activity_task");
            if (atmRaw != null) {
                Class<?> atmStub = Class.forName("android.app.IActivityTaskManager$Stub");
                Object atm = atmStub.getMethod("asInterface", IBinder.class)
                        .invoke(null, new ShizukuBinderWrapper(atmRaw));
                if (atm != null) {
                    try {
                        Method setFocus = atm.getClass().getMethod("setFocusedRootTask", int.class);
                        setFocus.invoke(atm, taskId);
                        zOrderAsserted = true;
                    } catch (Throwable ignoredFocus) {
                    }
                    if (tryInvokeMoveTaskToFrontBinder(atm, appThreadCls, candidatePkgs, taskId, opts)) {
                        zOrderAsserted = true;
                    }
                }
            }
            IBinder amRaw = SystemServiceHelper.getSystemService("activity");
            if (amRaw != null) {
                Class<?> amStub = Class.forName("android.app.IActivityManager$Stub");
                Object am = amStub.getMethod("asInterface", IBinder.class)
                        .invoke(null, new ShizukuBinderWrapper(amRaw));
                if (am != null
                        && tryInvokeMoveTaskToFrontBinder(am, appThreadCls, candidatePkgs, taskId, opts)) {
                    zOrderAsserted = true;
                }
            }
        } catch (Throwable ignored) {
        }
        return zOrderAsserted;
    }

    private static boolean tryInvokeMoveTaskToFrontBinder(
            Object managerProxy,
            Class<?> appThreadCls,
            String[] candidatePkgs,
            int taskId,
            Bundle opts) {
        try {
            Method moveFront = managerProxy.getClass().getMethod(
                    "moveTaskToFront",
                    appThreadCls,
                    String.class,
                    int.class,
                    int.class,
                    Bundle.class);
            for (String pkg : candidatePkgs) {
                try {
                    moveFront.invoke(
                            managerProxy,
                            null,
                            pkg,
                            taskId,
                            ActivityManager.MOVE_TASK_NO_USER_ACTION,
                            opts);
                    return true;
                } catch (Throwable ignoredPkg) {
                }
            }
        } catch (NoSuchMethodException ignoredNoMethod) {
        } catch (Throwable ignored) {
        }
        return false;
    }

    boolean isAttached() {
        return isHostActivityAlive() || (attachedView != null && attachedWindowManager != null);
    }

    boolean isHostParkedOnRearDisplay() {
        return isHostActivityAlive() && attachedDisplayId > Display.DEFAULT_DISPLAY;
    }

    private boolean isHostActivityAlive() {
        return activeHostActivity != null
                && !activeHostActivity.isFinishing()
                && !activeHostActivity.isDestroyed();
    }

    boolean isDirectHostFailedForCurrentWake() {
        return directHostFailedForCurrentWake;
    }

    boolean isLockedColdStartDeferredUntilUnlock() {
        return lockedColdStartDeferredUntilUnlock && !isHostParkedOnRearDisplay();
    }

    void resetPlacementFailureState() {
        directHostFailedForCurrentWake = false;
        lockedColdStartDeferredUntilUnlock = false;
    }

    void onDeviceUnlocked() {
        directHostFailedForCurrentWake = false;
        lockedColdStartDeferredUntilUnlock = false;
    }

    XiaomiRearEnhancementPolicy.WakePresentation currentWakePresentation() {
        return currentWakePresentation == null
                ? XiaomiRearEnhancementPolicy.WakePresentation.EXPANDED
                : currentWakePresentation;
    }

    boolean resolveInitialCollapsedState() {
        return currentWakePresentation != null && currentWakePresentation.startsCollapsed();
    }

    void setWakePresentation(XiaomiRearEnhancementPolicy.WakePresentation mode) {
        this.currentWakePresentation = mode == null
                ? XiaomiRearEnhancementPolicy.WakePresentation.EXPANDED
                : mode;
        if (isHostActivityAlive()) {
            activeHostActivity.syncWakePresentationPreference(this.currentWakePresentation);
        }
    }

    boolean isCurrentlyCollapsed() {
        if (isHostActivityAlive()) {
            return activeHostActivity.isCollapsedToCapsule();
        }
        return attachedView != null && attachedView.isCollapsed();
    }

    void toggleVehiclePickerDrawer() {
        if (attachedView == null || isCurrentlyCollapsed()) return;
        boolean nextOpen = !attachedView.isVehiclePickerOpen();
        setVehiclePickerDrawerOpen(nextOpen);
    }

    void closeVehiclePickerDrawer() {
        setVehiclePickerDrawerOpen(false);
    }

    private void setVehiclePickerDrawerOpen(boolean open) {
        mainHandler.removeCallbacks(pickerAutoCloseRunnable);
        if (attachedView != null) {
            attachedView.setVehiclePickerOpen(open);
        }
        if (open) {
            cancelPendingAutoCollapse();
            mainHandler.postDelayed(
                    pickerAutoCloseRunnable,
                    XiaomiRearScreenModel.INLINE_PICKER_WINDOW_MS);
        }
    }

    private void armPickerAutoCloseTimer() {
        mainHandler.removeCallbacks(pickerAutoCloseRunnable);
        if (attachedView != null && attachedView.isVehiclePickerOpen()) {
            mainHandler.postDelayed(
                    pickerAutoCloseRunnable,
                    XiaomiRearScreenModel.INLINE_PICKER_WINDOW_MS);
        }
    }

    void scheduleAutoCollapseAfterVerified(long delayMs) {
        mainHandler.removeCallbacks(autoCollapseRunnable);
        if (delayMs <= 0L) {
            collapseToSwipeHandleIfExpanded();
            return;
        }
        mainHandler.postDelayed(autoCollapseRunnable, delayMs);
    }

    void cancelPendingAutoCollapse() {
        mainHandler.removeCallbacks(autoCollapseRunnable);
    }

    private void collapseToSwipeHandleIfExpanded() {
        mainHandler.removeCallbacks(autoCollapseRunnable);
        if (isCurrentlyCollapsed()) return;
        if (attachedView != null && (attachedView.isVehiclePickerOpen() || attachedView.isFaceModalVisible())) {
            return;
        }
        if (isHostActivityAlive()) {
            activeHostActivity.setCollapsedCapsuleState(true);
        } else if (attachedWindowManager != null && attachedView != null) {
            setLegacyCollapsedState(true);
        }
    }

    void onRearDisplayTurnedOff() {
        cancelPendingAutoCollapse();
        closeVehiclePickerDrawer();
        cancelWakeReasserts();
        coveredResurfaceCountThisWake = 0;
        lastCoveredResurfaceElapsedMs = -1L;
        directHostFailedForCurrentWake = false;
        if (isHostActivityAlive()) {
            activeHostActivity.enterRearSleepState();
            return;
        }
        if (attachedWindowManager != null) {
            detachWindow();
        }
    }

    boolean validateHostLaunch(String nonce, int targetDisplayId) {
        if (nonce == null || nonce.isEmpty() || !nonce.equals(activeNonce)
                || targetDisplayId <= Display.DEFAULT_DISPLAY) {
            return false;
        }
        return targetDisplayId == pendingTargetDisplayId || targetDisplayId == attachedDisplayId;
    }

    RearDirectOverlayView createHostOverlayView(
            Context hostContext,
            Consumer<Boolean> onSetCollapsed,
            boolean initialCollapsed) {
        RearDirectOverlayView view = new RearDirectOverlayView(
                hostContext,
                onSlotTapped,
                onRefreshTapped,
                onSetCollapsed,
                onSwitchHeaderTapped,
                onSelectVehicle,
                this::cancelPendingAutoCollapse,
                this::armPickerAutoCloseTimer,
                onFaceCancelTapped,
                onFaceRetryTapped,
                onWeatherProbeRequested);
        FramePayload snap = latestFrame;
        if (snap != null) {
            view.bindFrame(
                    snap.title(), snap.heroLine(), snap.subtitleLine(), snap.subtitleColor(),
                    snap.carThumb(), snap.bgStyle(), snap.accentColor(), snap.slots(),
                    snap.renderedSlotIcons(), snap.modelArmed(), snap.showButtonBackground(),
                    snap.pendingConfirm(), snap.lensGeo(), snap.ringsSpec(),
                    snap.switchableVehicles(), snap.faceUi(), snap.envSpec(), snap.carouselLocked(), initialCollapsed);
        } else {
            view.setCollapsed(initialCollapsed);
        }
        return view;
    }

    void migrateHostTaskToRearDisplay(String nonce, int taskId, int targetDisplayId) {
        if (!validateHostLaunch(nonce, targetDisplayId) || taskId <= 0) return;
        if (moveTaskToDisplayViaShizukuBinder(taskId, targetDisplayId)) {
            return;
        }
        scheduleShellIdleRelease();
        shellExecutor.execute(() -> {
            try {
                IRearHostShell api = obtainRearHostShell();
                if (api != null) {
                    api.moveTaskToDisplay(taskId, targetDisplayId);
                }
            } catch (Throwable ignored) {
            }
        });
    }

    void onHostAttachedOnRearDisplay(
            XiaomiRearHostActivity activity,
            RearDirectOverlayView view,
            int rearDisplayId,
            int taskId) {
        mainHandler.removeCallbacks(launchWatchdogRunnable);
        launchInFlight = false;
        directHostFailedForCurrentWake = false;
        lockedColdStartDeferredUntilUnlock = false;
        activeHostActivity = activity;
        activeHostTaskId = taskId;
        attachedView = view;
        attachedDisplayId = rearDisplayId;
        pendingTargetDisplayId = rearDisplayId;
        FramePayload snap = latestFrame;
        if (snap != null && view != null) {
            view.bindFrame(
                    snap.title(), snap.heroLine(), snap.subtitleLine(), snap.subtitleColor(),
                    snap.carThumb(), snap.bgStyle(), snap.accentColor(), snap.slots(),
                    snap.renderedSlotIcons(), snap.modelArmed(), snap.showButtonBackground(),
                    snap.pendingConfirm(), snap.lensGeo(), snap.ringsSpec(),
                    snap.switchableVehicles(), snap.faceUi(), snap.envSpec(), snap.carouselLocked(), view.isCollapsed());
        }
    }

    void onParkedHostRearDisplayWoke(XiaomiRearHostActivity activity, int taskId, int rearDisplayId) {
        if (activity != activeHostActivity || rearDisplayId <= Display.DEFAULT_DISPLAY) return;
        activeHostTaskId = taskId;
        coveredResurfaceCountThisWake = 0;
        lastCoveredResurfaceElapsedMs = -1L;
        if (!isPrimaryDisplayCurrentlyInteractive()) {
            restoreParkedHostTaskToRearFront(taskId, rearDisplayId, true, false);
        }
    }

    void reassertActiveHostOnTopNow(XiaomiRearHostActivity activity, int taskId, int rearDisplayId) {
        if (activity != activeHostActivity || rearDisplayId <= Display.DEFAULT_DISPLAY) return;
        activeHostTaskId = taskId;
        restoreParkedHostTaskToRearFront(taskId, rearDisplayId, false, true);
    }

    void onHostYieldedToNativeRearForCurrentWake() {
        cancelPendingAutoCollapse();
        closeVehiclePickerDrawer();
        cancelWakeReasserts();
    }

    void onParkedHostCoveredWhileRearAwake(
            XiaomiRearHostActivity activity,
            int taskId,
            int rearDisplayId,
            boolean collapsedToCapsule,
            boolean yieldedToNativeRearThisWake,
            boolean userInteractingWithNativeRearCards) {
        if (activity != activeHostActivity || rearDisplayId <= Display.DEFAULT_DISPLAY) return;
        activeHostTaskId = taskId;
        if (!collapsedToCapsule || yieldedToNativeRearThisWake || userInteractingWithNativeRearCards) {
            cancelWakeReasserts();
            return;
        }
        long nowElapsed = SystemClock.elapsedRealtime();
        long sinceLast = lastCoveredResurfaceElapsedMs < 0L
                ? -1L : (nowElapsed - lastCoveredResurfaceElapsedMs);
        if (!XiaomiRearEnhancementPolicy.shouldAutoResurfaceCoveredHost(
                true,
                isRearDisplayCurrentlyInteractive(rearDisplayId),
                isPrimaryDisplayCurrentlyInteractive(),
                false,
                activity.isHostTopResumed(),
                collapsedToCapsule,
                yieldedToNativeRearThisWake,
                userInteractingWithNativeRearCards,
                coveredResurfaceCountThisWake,
                sinceLast)) {
            return;
        }
        mainHandler.removeCallbacks(coveredResurfaceRunnable);
        mainHandler.postDelayed(coveredResurfaceRunnable, COVERED_RESURFACE_DELAY_MS);
    }

    private void resurfaceCoveredParkedHostIfNeeded() {
        if (!isHostActivityAlive() || attachedDisplayId <= Display.DEFAULT_DISPLAY) {
            return;
        }
        if (!isRearDisplayCurrentlyInteractive(attachedDisplayId)
                || isPrimaryDisplayCurrentlyInteractive()) {
            return;
        }
        if (activeHostActivity.isHostTopResumed()) {
            return;
        }
        long nowElapsed = SystemClock.elapsedRealtime();
        long sinceLast = lastCoveredResurfaceElapsedMs < 0L
                ? -1L : (nowElapsed - lastCoveredResurfaceElapsedMs);
        if (!XiaomiRearEnhancementPolicy.shouldAutoResurfaceCoveredHost(
                true,
                true,
                false,
                activeHostActivity.isDisplaySleeping(),
                false,
                activeHostActivity.isCollapsedToCapsule(),
                activeHostActivity.isYieldedToNativeRearThisWake(),
                activeHostActivity.hasPresentedThisWake(),
                coveredResurfaceCountThisWake,
                sinceLast)) {
            return;
        }
        coveredResurfaceCountThisWake++;
        lastCoveredResurfaceElapsedMs = nowElapsed;
        int taskId = activeHostTaskId > 0 ? activeHostTaskId : activeHostActivity.getTaskId();
        activeHostTaskId = taskId;
        restoreParkedHostTaskToRearFront(taskId, attachedDisplayId, false, true);
        mainHandler.removeCallbacks(coveredResurfaceVerifyRunnable);
        mainHandler.postDelayed(coveredResurfaceVerifyRunnable, COVERED_RESURFACE_VERIFY_MS);
    }

    private boolean isRearDisplayCurrentlyInteractive(int displayId) {
        if (displayId <= Display.DEFAULT_DISPLAY) return false;
        DisplayManager dm = appContext.getSystemService(DisplayManager.class);
        Display d = dm == null ? null : dm.getDisplay(displayId);
        return d != null && XiaomiRearScreenModel.isRearDisplayStateInteractive(d.getState());
    }

    private boolean isPrimaryDisplayCurrentlyInteractive() {
        DisplayManager dm = appContext.getSystemService(DisplayManager.class);
        Display primary = dm == null ? null : dm.getDisplay(Display.DEFAULT_DISPLAY);
        return primary != null && XiaomiRearScreenModel.isRearDisplayStateInteractive(primary.getState());
    }

    private void reassertParkedHostIfNotResumed() {
        if (!isHostActivityAlive()
                || activeHostTaskId <= 0
                || attachedDisplayId <= Display.DEFAULT_DISPLAY) {
            return;
        }
        if (!isRearDisplayCurrentlyInteractive(attachedDisplayId)
                || isPrimaryDisplayCurrentlyInteractive()) {
            return;
        }
        if (activeHostActivity.isHostTopResumed()
                || activeHostActivity.isYieldedToNativeRearThisWake()
                || activeHostActivity.hasPresentedThisWake()) {
            return;
        }
        restoreParkedHostTaskToRearFront(activeHostTaskId, attachedDisplayId, false, true);
    }

    private void cancelWakeReasserts() {
        mainHandler.removeCallbacks(wakeReassertFirstRunnable);
        mainHandler.removeCallbacks(wakeReassertSecondRunnable);
        mainHandler.removeCallbacks(wakeReassertThirdRunnable);
        mainHandler.removeCallbacks(coveredResurfaceRunnable);
        mainHandler.removeCallbacks(coveredResurfaceVerifyRunnable);
    }

    private PendingIntent buildActiveHostReorderPendingIntent(int rearDisplayId) {
        if (activeNonce == null || activeNonce.isEmpty() || rearDisplayId <= Display.DEFAULT_DISPLAY) {
            return null;
        }
        Intent reorderIntent = new Intent(appContext, XiaomiRearHostActivity.class)
                .putExtra(XiaomiRearHostActivity.EXTRA_NONCE, activeNonce)
                .putExtra(XiaomiRearHostActivity.EXTRA_TARGET_DISPLAY_ID, rearDisplayId)
                .setData(Uri.fromParts("pcc-rear-host", activeNonce, "reorder"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                        | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        return PendingIntent.getActivity(
                appContext,
                1,
                reorderIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void restoreParkedHostTaskToRearFront(
            int taskId,
            int rearDisplayId,
            boolean scheduleFollowUps,
            boolean escalateToShellReorder) {
        if (taskId <= 0 || rearDisplayId <= Display.DEFAULT_DISPLAY) return;
        if (isHostActivityAlive()) {
            activeHostActivity.prepareForTopZAssertion();
        }
        boolean restoredInProc = restoreTaskToFrontOnDisplayViaShizukuBinder(taskId, rearDisplayId);
        if (!restoredInProc || escalateToShellReorder) {
            final PendingIntent reorderPi = buildActiveHostReorderPendingIntent(rearDisplayId);
            scheduleShellIdleRelease();
            shellExecutor.execute(() -> {
                try {
                    IRearHostShell api = obtainRearHostShell();
                    if (api != null) {
                        if (!api.bringExistingHostToFront(reorderPi, taskId, rearDisplayId)) {
                            api.restoreTaskOnDisplay(taskId, rearDisplayId);
                        }
                    }
                } catch (Throwable ignored) {
                }
            });
        }
        if (scheduleFollowUps) {
            cancelWakeReasserts();
            mainHandler.postDelayed(wakeReassertFirstRunnable, WAKE_REASSERT_FIRST_MS);
            mainHandler.postDelayed(wakeReassertSecondRunnable, WAKE_REASSERT_SECOND_MS);
            mainHandler.postDelayed(wakeReassertThirdRunnable, WAKE_REASSERT_THIRD_MS);
        }
    }

    void onHostDetached(XiaomiRearHostActivity activity) {
        if (activeHostActivity == activity) {
            cancelWakeReasserts();
            activeHostActivity = null;
            activeHostTaskId = -1;
            if (attachedWindowManager == null) {
                attachedView = null;
                attachedDisplayId = -1;
            }
            if (!intentionalDetachInProgress) {
                mainHandler.postDelayed(onUnexpectedHostDetached, 900L);
            }
        }
    }

    void onHostPlacementFailed(String nonce) {
        if (nonce == null || !nonce.equals(activeNonce)) return;
        mainHandler.removeCallbacks(launchWatchdogRunnable);
        launchInFlight = false;
        handleLaunchFailure(launchAttemptedWhileLocked);
    }

    private void handleLaunchFailure(boolean attemptedWhileLocked) {
        if (attemptedWhileLocked && isShizukuReadyForRearHost()) {
            lockedColdStartDeferredUntilUnlock = true;
            detachWindow();
            return;
        }
        markPlacementFailedAndFallback();
    }

    private void markPlacementFailedAndFallback() {
        if (directHostFailedForCurrentWake) return;
        directHostFailedForCurrentWake = true;
        detachWindow();
        mainHandler.post(onFallbackRequired);
    }

    void syncOverlay(
            int rearDisplayId,
            boolean rearInteractive,
            boolean deviceLocked,
            XiaomiRearEnhancementPolicy.WakePresentation wakePresentation,
            String title,
            String heroLine,
            String subtitleLine,
            int subtitleColor,
            Bitmap carThumb,
            XiaomiRearScreenModel.BackgroundStyle bgStyle,
            int accentColor,
            List<PhoneCockpitCard.TileModel> slots,
            List<Bitmap> renderedSlotIcons,
            boolean modelArmed,
            boolean showButtonBackground,
            CarAction pendingConfirm,
            XiaomiRearScreenModel.LensGeometry lensGeo,
            XiaomiRearScreenModel.LensRingsSpec ringsSpec) {
        syncOverlay(
                rearDisplayId,
                rearInteractive,
                deviceLocked,
                wakePresentation,
                title,
                heroLine,
                subtitleLine,
                subtitleColor,
                carThumb,
                bgStyle,
                accentColor,
                slots,
                renderedSlotIcons,
                modelArmed,
                showButtonBackground,
                pendingConfirm,
                lensGeo,
                ringsSpec,
                Collections.emptyList(),
                XiaomiRearFaceAuthCoordinator.FaceUiSnapshot.IDLE);
    }

    void syncOverlay(
            int rearDisplayId,
            boolean rearInteractive,
            boolean deviceLocked,
            XiaomiRearEnhancementPolicy.WakePresentation wakePresentation,
            String title,
            String heroLine,
            String subtitleLine,
            int subtitleColor,
            Bitmap carThumb,
            XiaomiRearScreenModel.BackgroundStyle bgStyle,
            int accentColor,
            List<PhoneCockpitCard.TileModel> slots,
            List<Bitmap> renderedSlotIcons,
            boolean modelArmed,
            boolean showButtonBackground,
            CarAction pendingConfirm,
            XiaomiRearScreenModel.LensGeometry lensGeo,
            XiaomiRearScreenModel.LensRingsSpec ringsSpec,
            List<XiaomiRearScreenModel.RearSwitchableVehicle> switchableVehicles) {
        syncOverlay(
                rearDisplayId,
                rearInteractive,
                deviceLocked,
                wakePresentation,
                title,
                heroLine,
                subtitleLine,
                subtitleColor,
                carThumb,
                bgStyle,
                accentColor,
                slots,
                renderedSlotIcons,
                modelArmed,
                showButtonBackground,
                pendingConfirm,
                lensGeo,
                ringsSpec,
                switchableVehicles,
                XiaomiRearFaceAuthCoordinator.FaceUiSnapshot.IDLE,
                XiaomiRearEnvironmentModel.EnvironmentDisplaySpec.HIDDEN);
    }

    void syncOverlay(
            int rearDisplayId,
            boolean rearInteractive,
            boolean deviceLocked,
            XiaomiRearEnhancementPolicy.WakePresentation wakePresentation,
            String title,
            String heroLine,
            String subtitleLine,
            int subtitleColor,
            Bitmap carThumb,
            XiaomiRearScreenModel.BackgroundStyle bgStyle,
            int accentColor,
            List<PhoneCockpitCard.TileModel> slots,
            List<Bitmap> renderedSlotIcons,
            boolean modelArmed,
            boolean showButtonBackground,
            CarAction pendingConfirm,
            XiaomiRearScreenModel.LensGeometry lensGeo,
            XiaomiRearScreenModel.LensRingsSpec ringsSpec,
            List<XiaomiRearScreenModel.RearSwitchableVehicle> switchableVehicles,
            XiaomiRearFaceAuthCoordinator.FaceUiSnapshot faceUi) {
        syncOverlay(
                rearDisplayId,
                rearInteractive,
                deviceLocked,
                wakePresentation,
                title,
                heroLine,
                subtitleLine,
                subtitleColor,
                carThumb,
                bgStyle,
                accentColor,
                slots,
                renderedSlotIcons,
                modelArmed,
                showButtonBackground,
                pendingConfirm,
                lensGeo,
                ringsSpec,
                switchableVehicles,
                faceUi,
                XiaomiRearEnvironmentModel.EnvironmentDisplaySpec.HIDDEN);
    }

    void syncOverlay(
            int rearDisplayId,
            boolean rearInteractive,
            boolean deviceLocked,
            XiaomiRearEnhancementPolicy.WakePresentation wakePresentation,
            String title,
            String heroLine,
            String subtitleLine,
            int subtitleColor,
            Bitmap carThumb,
            XiaomiRearScreenModel.BackgroundStyle bgStyle,
            int accentColor,
            List<PhoneCockpitCard.TileModel> slots,
            List<Bitmap> renderedSlotIcons,
            boolean modelArmed,
            boolean showButtonBackground,
            CarAction pendingConfirm,
            XiaomiRearScreenModel.LensGeometry lensGeo,
            XiaomiRearScreenModel.LensRingsSpec ringsSpec,
            List<XiaomiRearScreenModel.RearSwitchableVehicle> switchableVehicles,
            XiaomiRearFaceAuthCoordinator.FaceUiSnapshot faceUi,
            XiaomiRearEnvironmentModel.EnvironmentDisplaySpec envSpec) {
        syncOverlay(
                rearDisplayId,
                rearInteractive,
                deviceLocked,
                wakePresentation,
                title,
                heroLine,
                subtitleLine,
                subtitleColor,
                carThumb,
                bgStyle,
                accentColor,
                slots,
                renderedSlotIcons,
                modelArmed,
                showButtonBackground,
                pendingConfirm,
                lensGeo,
                ringsSpec,
                switchableVehicles,
                faceUi,
                envSpec,
                pendingConfirm != null || !modelArmed);
    }

    void syncOverlay(
            int rearDisplayId,
            boolean rearInteractive,
            boolean deviceLocked,
            XiaomiRearEnhancementPolicy.WakePresentation wakePresentation,
            String title,
            String heroLine,
            String subtitleLine,
            int subtitleColor,
            Bitmap carThumb,
            XiaomiRearScreenModel.BackgroundStyle bgStyle,
            int accentColor,
            List<PhoneCockpitCard.TileModel> slots,
            List<Bitmap> renderedSlotIcons,
            boolean modelArmed,
            boolean showButtonBackground,
            CarAction pendingConfirm,
            XiaomiRearScreenModel.LensGeometry lensGeo,
            XiaomiRearScreenModel.LensRingsSpec ringsSpec,
            List<XiaomiRearScreenModel.RearSwitchableVehicle> switchableVehicles,
            XiaomiRearFaceAuthCoordinator.FaceUiSnapshot faceUi,
            XiaomiRearEnvironmentModel.EnvironmentDisplaySpec envSpec,
            boolean carouselLocked) {
        List<XiaomiRearScreenModel.RearSwitchableVehicle> safeVehicles =
                switchableVehicles == null ? Collections.emptyList() : switchableVehicles;
        XiaomiRearFaceAuthCoordinator.FaceUiSnapshot safeFace =
                faceUi == null ? XiaomiRearFaceAuthCoordinator.FaceUiSnapshot.IDLE : faceUi;
        XiaomiRearEnvironmentModel.EnvironmentDisplaySpec safeEnv =
                envSpec == null ? XiaomiRearEnvironmentModel.EnvironmentDisplaySpec.HIDDEN : envSpec;
        this.currentWakePresentation = wakePresentation == null
                ? XiaomiRearEnhancementPolicy.WakePresentation.EXPANDED
                : wakePresentation;
        if (rearDisplayId <= Display.DEFAULT_DISPLAY
                || directHostFailedForCurrentWake
                || !isShizukuReadyForRearHost()) {
            detachWindow();
            return;
        }
        DisplayManager dm = appContext.getSystemService(DisplayManager.class);
        Display rearDisplay = dm == null ? null : dm.getDisplay(rearDisplayId);
        if (rearDisplay == null || rearDisplay.getDisplayId() <= Display.DEFAULT_DISPLAY) {
            detachWindow();
            return;
        }

        boolean liveRearAwake = rearInteractive
                && XiaomiRearScreenModel.isRearDisplayStateInteractive(rearDisplay.getState());
        boolean allowUnlockedPrePark = !deviceLocked;
        if (!deviceLocked) {
            lockedColdStartDeferredUntilUnlock = false;
        }

        latestFrame = new FramePayload(
                title, heroLine, subtitleLine, subtitleColor, carThumb,
                bgStyle, accentColor, slots, renderedSlotIcons, modelArmed,
                showButtonBackground, pendingConfirm, lensGeo, ringsSpec, safeVehicles, safeFace, safeEnv, carouselLocked);

        if (isHostActivityAlive()
                && attachedDisplayId == rearDisplay.getDisplayId()
                && attachedView != null) {
            activeHostActivity.syncWakePresentationPreference(this.currentWakePresentation);
            if (!liveRearAwake) {
                activeHostActivity.enterRearSleepState();
            } else if (!activeHostActivity.isYieldedToNativeRearThisWake() || safeFace.isVisible()) {
                if (activeHostActivity.isDisplaySleeping() || safeFace.isVisible()) {
                    activeHostActivity.wakeFromRearSleepState();
                }
                if (safeFace.isVisible() && activeHostActivity.isCollapsedToCapsule()) {
                    activeHostActivity.setCollapsedCapsuleState(false);
                }
                int taskId = activeHostTaskId > 0 ? activeHostTaskId : activeHostActivity.getTaskId();
                activeHostTaskId = taskId;
                boolean primaryInteractive = isPrimaryDisplayCurrentlyInteractive();
                if (primaryInteractive) {
                    cancelWakeReasserts();
                } else if ((!activeHostActivity.hasPresentedThisWake() || safeFace.isVisible())
                        && XiaomiRearEnhancementPolicy.shouldAssertRearHostTopFocus(
                                true,
                                liveRearAwake,
                                false,
                                activeHostActivity.isHostTopResumed())) {
                    restoreParkedHostTaskToRearFront(taskId, rearDisplay.getDisplayId(), true, false);
                }
            }
            attachedView.bindFrame(
                    title, heroLine, subtitleLine, subtitleColor, carThumb,
                    bgStyle, accentColor, slots, renderedSlotIcons, modelArmed,
                    showButtonBackground, pendingConfirm, lensGeo, ringsSpec,
                    safeVehicles,
                    safeFace,
                    safeEnv,
                    carouselLocked,
                    attachedView.isCollapsed());
            return;
        }

        if (attachedView != null && attachedWindowManager != null
                && attachedDisplayId == rearDisplay.getDisplayId()) {
            if (!liveRearAwake) {
                detachWindow();
                return;
            }
            if (safeFace.isVisible() && collapsedToCapsule) {
                setLegacyCollapsedState(false);
            }
            attachedView.bindFrame(
                    title, heroLine, subtitleLine, subtitleColor, carThumb,
                    bgStyle, accentColor, slots, renderedSlotIcons, modelArmed,
                    showButtonBackground, pendingConfirm, lensGeo, ringsSpec,
                    safeVehicles,
                    safeFace,
                    safeEnv,
                    carouselLocked,
                    collapsedToCapsule);
            return;
        }

        if (!liveRearAwake && !allowUnlockedPrePark) {
            return;
        }
        if (deviceLocked && lockedColdStartDeferredUntilUnlock) {
            return;
        }
        if (launchInFlight && pendingTargetDisplayId == rearDisplay.getDisplayId()) {
            return;
        }

        detachWindow();
        if (!displayListenerRegistered) {
            dm.registerDisplayListener(activeDisplayWatcher, mainHandler);
            displayListenerRegistered = true;
        }
        launchShizukuRearHost(dm, rearDisplay, deviceLocked, liveRearAwake);
    }

    private void launchShizukuRearHost(
            DisplayManager dm,
            Display rearDisplay,
            boolean deviceLocked,
            boolean rearAwake) {
        tryAutoGrantOwnOverlayOpsViaShizuku(appContext);
        int rearId = rearDisplay.getDisplayId();
        String nonce = UUID.randomUUID().toString();
        this.activeNonce = nonce;
        this.pendingTargetDisplayId = rearId;
        this.launchInFlight = true;
        this.launchAttemptedWhileLocked = deviceLocked;

        mainHandler.removeCallbacks(launchWatchdogRunnable);
        mainHandler.postDelayed(launchWatchdogRunnable, HOST_LAUNCH_WATCHDOG_MS);

        Intent hostIntent = new Intent(appContext, XiaomiRearHostActivity.class)
                .putExtra(XiaomiRearHostActivity.EXTRA_NONCE, nonce)
                .putExtra(XiaomiRearHostActivity.EXTRA_TARGET_DISPLAY_ID, rearId)
                .setData(Uri.fromParts("pcc-rear-host", nonce, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);

        Display primary = dm.getDisplay(Display.DEFAULT_DISPLAY);
        boolean primaryOff = primary != null
                && !XiaomiRearScreenModel.isRearDisplayStateInteractive(primary.getState());
        if (deviceLocked && rearAwake && primaryOff && canDrawRearOverlay(appContext)) {
            try {
                appContext.startActivity(hostIntent);
                return;
            } catch (RuntimeException ignoredDirectStart) {
            }
        }

        PendingIntent ownPi = PendingIntent.getActivity(
                appContext,
                0,
                hostIntent,
                PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
        scheduleShellIdleRelease();
        shellExecutor.execute(() -> {
            boolean ok = false;
            try {
                IRearHostShell api = obtainRearHostShell();
                if (api != null) {
                    ok = api.launchOnDisplay(ownPi, rearId);
                }
            } catch (Throwable ignored) {
                ok = false;
            }
            if (!ok) {
                final String failedNonce = nonce;
                mainHandler.post(() -> {
                    if (failedNonce.equals(activeNonce) && activeHostActivity == null) {
                        if (rearAwake && tryAttachLegacyDisplayContextOverlay(rearDisplay)) {
                            return;
                        }
                        onHostPlacementFailed(failedNonce);
                    }
                });
            }
        });
    }

    private boolean tryAttachLegacyDisplayContextOverlay(Display rearDisplay) {
        if (rearDisplay == null
                || (rearDisplay.getFlags() & XiaomiRearScreenModel.DISPLAY_FLAG_OWN_CONTENT_ONLY) != 0
                || !canDrawRearOverlay(appContext)
                || latestFrame == null) {
            return false;
        }
        try {
            Context rearCtx = appContext.createDisplayContext(rearDisplay);
            WindowManager wm = rearCtx.getSystemService(WindowManager.class);
            if (wm == null) return false;
            Display.Mode mode = rearDisplay.getMode();
            int physW = mode != null && mode.getPhysicalWidth() > 0
                    ? Math.max(mode.getPhysicalWidth(), mode.getPhysicalHeight())
                    : XiaomiRearScreenModel.DEFAULT_REAR_WIDTH_PX;
            int physH = mode != null && mode.getPhysicalHeight() > 0
                    ? Math.min(mode.getPhysicalWidth(), mode.getPhysicalHeight())
                    : XiaomiRearScreenModel.DEFAULT_REAR_HEIGHT_PX;
            collapsedToCapsule = resolveInitialCollapsedState();
            RearDirectOverlayView view = new RearDirectOverlayView(
                    rearCtx,
                    onSlotTapped,
                    onRefreshTapped,
                    this::setLegacyCollapsedState,
                    onSwitchHeaderTapped,
                    onSelectVehicle,
                    this::cancelPendingAutoCollapse,
                    this::armPickerAutoCloseTimer,
                    onFaceCancelTapped,
                    onFaceRetryTapped,
                    onWeatherProbeRequested);
            FramePayload snap = latestFrame;
            view.bindFrame(
                    snap.title(), snap.heroLine(), snap.subtitleLine(), snap.subtitleColor(),
                    snap.carThumb(), snap.bgStyle(), snap.accentColor(), snap.slots(),
                    snap.renderedSlotIcons(), snap.modelArmed(), snap.showButtonBackground(),
                    snap.pendingConfirm(), snap.lensGeo(), snap.ringsSpec(),
                    snap.switchableVehicles(), snap.faceUi(), snap.envSpec(), snap.carouselLocked(), collapsedToCapsule);
            WindowManager.LayoutParams lp = buildLayoutParams(collapsedToCapsule, physW, physH);
            wm.addView(view, lp);
            mainHandler.removeCallbacks(launchWatchdogRunnable);
            launchInFlight = false;
            attachedWindowManager = wm;
            attachedView = view;
            attachedDisplayId = rearDisplay.getDisplayId();
            return true;
        } catch (RuntimeException attachFailed) {
            return false;
        }
    }

    private void setLegacyCollapsedState(boolean targetCollapsed) {
        if (attachedView == null || attachedWindowManager == null) return;
        collapsedToCapsule = targetCollapsed;
        DisplayManager dm = appContext.getSystemService(DisplayManager.class);
        Display d = (dm != null && attachedDisplayId > Display.DEFAULT_DISPLAY)
                ? dm.getDisplay(attachedDisplayId) : null;
        Display.Mode m = d == null ? null : d.getMode();
        int physW = m != null && m.getPhysicalWidth() > 0
                ? Math.max(m.getPhysicalWidth(), m.getPhysicalHeight())
                : XiaomiRearScreenModel.DEFAULT_REAR_WIDTH_PX;
        int physH = m != null && m.getPhysicalHeight() > 0
                ? Math.min(m.getPhysicalWidth(), m.getPhysicalHeight())
                : XiaomiRearScreenModel.DEFAULT_REAR_HEIGHT_PX;
        try {
            attachedView.setCollapsed(collapsedToCapsule);
            attachedWindowManager.updateViewLayout(
                    attachedView, buildLayoutParams(collapsedToCapsule, physW, physH));
        } catch (RuntimeException ignored) {
        }
    }

    private final class ShellLease implements ServiceConnection {
        final CountDownLatch connected = new CountDownLatch(1);
        final Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                new ComponentName(appContext, XiaomiRearHostShellService.class))
                .daemon(false)
                .processNameSuffix("rear")
                .tag("pcc-rear")
                .version(BuildConfig.VERSION_CODE);
        volatile IRearHostShell api;

        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            api = IRearHostShell.Stub.asInterface(binder);
            connected.countDown();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            api = null;
            connected.countDown();
        }
    }

    private IRearHostShell obtainRearHostShell() throws Exception {
        if (!isShizukuReadyForRearHost()) return null;
        ShellLease current = shellLease;
        if (current != null && current.api != null && current.api.asBinder().pingBinder()) {
            return current.api;
        }
        unbindShellLeaseInternal();
        ShellLease next = new ShellLease();
        shellLease = next;
        Shizuku.bindUserService(next.args, next);
        if (!next.connected.await(2_000L, TimeUnit.MILLISECONDS) || next.api == null) {
            unbindShellLeaseInternal();
            return null;
        }
        return next.api;
    }

    private void scheduleShellIdleRelease() {
        mainHandler.removeCallbacks(idleUnbindShellRunnable);
        mainHandler.postDelayed(idleUnbindShellRunnable, SHELL_IDLE_UNBIND_MS);
    }

    private void releaseShellLeaseAsync() {
        mainHandler.removeCallbacks(idleUnbindShellRunnable);
        shellExecutor.execute(this::unbindShellLeaseInternal);
    }

    private void unbindShellLeaseInternal() {
        ShellLease lease = shellLease;
        shellLease = null;
        if (lease == null) return;
        try {
            if (lease.api != null) {
                lease.api.destroy();
            }
        } catch (Throwable ignored) {
        }
        try {
            Shizuku.unbindUserService(lease.args, lease, true);
        } catch (Throwable ignored) {
        }
    }

    void detachWindow() {
        intentionalDetachInProgress = true;
        try {
            mainHandler.removeCallbacks(launchWatchdogRunnable);
            mainHandler.removeCallbacks(pickerAutoCloseRunnable);
            mainHandler.removeCallbacks(autoCollapseRunnable);
            cancelWakeReasserts();
            launchInFlight = false;
            activeNonce = "";
            pendingTargetDisplayId = -1;
            coveredResurfaceCountThisWake = 0;
            lastCoveredResurfaceElapsedMs = -1L;
            if (displayListenerRegistered) {
                displayListenerRegistered = false;
                try {
                    DisplayManager dm = appContext.getSystemService(DisplayManager.class);
                    if (dm != null) dm.unregisterDisplayListener(activeDisplayWatcher);
                } catch (RuntimeException ignored) {
                }
            }
            XiaomiRearHostActivity host = activeHostActivity;
            activeHostActivity = null;
            activeHostTaskId = -1;
            if (host != null) {
                host.finishSilently();
            }
            WindowManager wm = attachedWindowManager;
            RearDirectOverlayView view = attachedView;
            attachedWindowManager = null;
            attachedView = null;
            attachedDisplayId = -1;
            collapsedToCapsule = false;
            if (wm != null && view != null) {
                try {
                    wm.removeViewImmediate(view);
                } catch (RuntimeException ignored) {
                }
            }
        } finally {
            intentionalDetachInProgress = false;
        }
    }

    static void configureCollapsedSwipeHandleBounds(WindowManager.LayoutParams lp, int physW, int physH) {
        int cutoutLeft = Math.round(
                physW * (XiaomiRearScreenModel.CONTENT_CUTOUT_WEIGHT_PERMILLE
                        / (float) XiaomiRearScreenModel.CONTENT_WEIGHT_SUM_PERMILLE));
        int safeZoneW = Math.max(180, physW - cutoutLeft);
        lp.width = Math.max(232, Math.min(460, Math.round(safeZoneW * 0.66f)));
        lp.height = Math.max(74, Math.min(110, Math.round(physH * 0.158f)));
        lp.gravity = Gravity.BOTTOM | Gravity.START;
        lp.x = cutoutLeft + Math.max(0, (safeZoneW - lp.width) / 2);
        lp.y = Math.max(26, Math.round(physH * 0.048f));
        lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        lp.flags &= ~WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
    }

    @SuppressWarnings("deprecation")
    private static WindowManager.LayoutParams buildLayoutParams(boolean collapsed, int physW, int physH) {
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        if (!collapsed) {
            flags |= WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        }
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                flags,
                PixelFormat.TRANSLUCENT);
        if (collapsed) {
            configureCollapsedSwipeHandleBounds(lp, physW, physH);
        } else {
            lp.gravity = Gravity.TOP | Gravity.START;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        lp.setTitle("PocketCarRearOverlay");
        applyMiuiExtraLockscreenFlag(lp);
        return lp;
    }

    static void applyMiuiExtraLockscreenFlag(WindowManager.LayoutParams lp) {
        try {
            Field extraFlags = WindowManager.LayoutParams.class.getField("extraFlags");
            int cur = extraFlags.getInt(lp);
            extraFlags.setInt(lp, cur | MIUI_EXTRA_FLAG_SHOW_ON_LOCK_SCREEN);
        } catch (Throwable ignored) {
        }
    }

    /**
     * DPI-invariant physical-pixel interactive cockpit rendered directly on the secondary rear
     * display with inline multi-vehicle drawer and rear-camera face verification modal.
     */
    static final class RearDirectOverlayView extends View {
        private static final Typeface BOLD_TYPEFACE = Typeface.create(Typeface.DEFAULT, Typeface.BOLD);

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Drawable refreshDrawable;
        private final Matrix shaderMatrix = new Matrix();
        private final float touchSlopPx;

        private final RectF rootRect = new RectF();
        private final RectF ringOvalRect = new RectF();
        private final RectF carDstRect = new RectF();
        private final RectF subtitleCycleHitRect = new RectF();
        private final RectF floatingEnvHitRect = new RectF();
        private final RectF iconDstRect = new RectF();
        private final RectF clockPillRect = new RectF();
        private final RectF collapseHitRect = new RectF();
        private final RectF refreshHitRect = new RectF();
        private final RectF titleSwitchHitRect = new RectF();
        private final RectF pickerPanelRect = new RectF();
        private final RectF pickerCloseHitRect = new RectF();
        private final RectF[] pickerItemHitRects = {
                new RectF(), new RectF(), new RectF(), new RectF(), new RectF(), new RectF()
        };
        private final RectF faceModalPanelRect = new RectF();
        private final RectF faceCancelHitRect = new RectF();
        private final RectF faceRetryHitRect = new RectF();
        private final RectF[] slotHitRects = {new RectF(), new RectF(), new RectF(), new RectF()};

        private final Drawable carTypeDrawable;
        private final Drawable scooterTypeDrawable;
        private final IntConsumer onSlotTapped;
        private final Runnable onRefreshTapped;
        private final Consumer<Boolean> onSetCollapsed;
        private final Runnable onSwitchHeaderTapped;
        private final Consumer<String> onSelectVehicle;
        private final Runnable onUserTouchInteraction;
        private final Runnable onPickerDrawerTouched;
        private final Runnable onFaceCancelTapped;
        private final Runnable onFaceRetryTapped;
        private final Runnable onWeatherProbeRequested;

        private String title = "";
        private String heroLine = "--";
        private String subtitleLine = "";
        private int subtitleColor = 0xB8FFFFFF;
        private Bitmap carThumb;
        private XiaomiRearScreenModel.BackgroundStyle bgStyle = XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW;
        private int accentColor = 0xFF0D6EFD;
        private List<PhoneCockpitCard.TileModel> slots = Collections.emptyList();
        private List<Bitmap> slotIcons = Collections.emptyList();
        private List<XiaomiRearScreenModel.RearSwitchableVehicle> switchableVehicles = Collections.emptyList();
        private XiaomiRearFaceAuthCoordinator.FaceUiSnapshot faceUi =
                XiaomiRearFaceAuthCoordinator.FaceUiSnapshot.IDLE;
        private XiaomiRearEnvironmentModel.EnvironmentDisplaySpec envSpec =
                XiaomiRearEnvironmentModel.EnvironmentDisplaySpec.HIDDEN;
        private boolean carouselLocked;
        private int manualCarouselOffset;
        private long carouselClockBaseElapsedMs = SystemClock.elapsedRealtime();
        private boolean floatingEnvDetailOpen;
        private boolean carouselTickerScheduled;
        private final Runnable carouselTickRunnable = new Runnable() {
            @Override public void run() {
                carouselTickerScheduled = false;
                if (shouldRunCarouselTicker()) {
                    invalidate();
                    scheduleCarouselTickerIfNeeded();
                }
            }
        };
        private final Runnable floatingEnvDismissRunnable = new Runnable() {
            @Override public void run() {
                if (floatingEnvDetailOpen) {
                    floatingEnvDetailOpen = false;
                    if (!displaySleeping) {
                        invalidate();
                    }
                }
            }
        };
        private boolean modelArmed;
        private boolean showButtonBackground = true;
        private CarAction pendingConfirm;
        private XiaomiRearScreenModel.LensGeometry lensGeo =
                XiaomiRearScreenModel.LensGeometry.baseline(
                        XiaomiRearScreenModel.LensRingScale.STANDARD,
                        XiaomiRearScreenModel.LensRingOffset.CENTER);
        private XiaomiRearScreenModel.LensRingsSpec ringsSpec = XiaomiRearScreenModel.LensRingsSpec.OFF;
        private boolean collapsed;
        private boolean vehiclePickerOpen;
        private boolean displaySleeping;
        private float downX;
        private float downY;
        private float downRawX;
        private float downRawY;
        private float lastRawDx;
        private float lastRawDy;
        private long downElapsedMs;
        private boolean downInSlotControls;
        private boolean gestureConsumedThisStream;

        private XiaomiRearScreenModel.BackgroundStyle cachedBackdropStyle;
        private int cachedBackdropSeed;
        private Bitmap cachedBackdropBmp;
        private BitmapShader cachedBackdropShader;

        RearDirectOverlayView(
                Context context,
                IntConsumer onSlotTapped,
                Runnable onRefreshTapped,
                Consumer<Boolean> onSetCollapsed,
                Runnable onSwitchHeaderTapped,
                Consumer<String> onSelectVehicle,
                Runnable onUserTouchInteraction,
                Runnable onPickerDrawerTouched,
                Runnable onFaceCancelTapped,
                Runnable onFaceRetryTapped,
                Runnable onWeatherProbeRequested) {
            super(context);
            this.onSlotTapped = onSlotTapped;
            this.onRefreshTapped = onRefreshTapped;
            this.onSetCollapsed = onSetCollapsed == null ? c -> {} : onSetCollapsed;
            this.onSwitchHeaderTapped = onSwitchHeaderTapped == null ? () -> {} : onSwitchHeaderTapped;
            this.onSelectVehicle = onSelectVehicle == null ? id -> {} : onSelectVehicle;
            this.onUserTouchInteraction = onUserTouchInteraction == null ? () -> {} : onUserTouchInteraction;
            this.onPickerDrawerTouched = onPickerDrawerTouched == null ? () -> {} : onPickerDrawerTouched;
            this.onFaceCancelTapped = onFaceCancelTapped == null ? () -> {} : onFaceCancelTapped;
            this.onFaceRetryTapped = onFaceRetryTapped == null ? () -> {} : onFaceRetryTapped;
            this.onWeatherProbeRequested = onWeatherProbeRequested == null ? () -> {} : onWeatherProbeRequested;
            ViewConfiguration vc = ViewConfiguration.get(context);
            this.touchSlopPx = vc == null ? 16f : Math.max(8f, vc.getScaledTouchSlop());
            Drawable icon = context.getDrawable(R.drawable.ic_rear_refresh);
            this.refreshDrawable = icon == null ? null : icon.mutate();
            if (this.refreshDrawable != null) {
                this.refreshDrawable.setColorFilter(
                        new PorterDuffColorFilter(0xE6FFFFFF, PorterDuff.Mode.SRC_IN));
            }
            Drawable carIcon = context.getDrawable(R.drawable.ic_rear_vehicle_car);
            this.carTypeDrawable = carIcon == null ? null : carIcon.mutate();
            Drawable scooterIcon = context.getDrawable(R.drawable.ic_rear_vehicle_scooter);
            this.scooterTypeDrawable = scooterIcon == null ? null : scooterIcon.mutate();
            setClickable(true);
        }

        boolean isCollapsed() {
            return collapsed;
        }

        boolean isVehiclePickerOpen() {
            return vehiclePickerOpen;
        }

        boolean isFaceModalVisible() {
            return faceUi != null && faceUi.isVisible();
        }

        void setVehiclePickerOpen(boolean open) {
            boolean effective = open && !collapsed && switchableVehicles.size() >= 3;
            if (this.vehiclePickerOpen != effective) {
                this.vehiclePickerOpen = effective;
                if (!displaySleeping) {
                    invalidate();
                }
            }
        }

        private boolean shouldRunCarouselTicker() {
            return isAttachedToWindow()
                    && getWindowVisibility() == View.VISIBLE
                    && !displaySleeping
                    && !collapsed
                    && !vehiclePickerOpen
                    && !isFaceModalVisible()
                    && !carouselLocked
                    && envSpec != null
                    && envSpec.visible();
        }

        private void scheduleCarouselTickerIfNeeded() {
            if (!shouldRunCarouselTicker()) {
                cancelCarouselTimers();
                return;
            }
            if (!carouselTickerScheduled) {
                carouselTickerScheduled = true;
                postDelayed(carouselTickRunnable, XiaomiRearEnvironmentModel.CAROUSEL_ROTATION_INTERVAL_MS);
            }
        }

        private void cancelCarouselTimers() {
            removeCallbacks(carouselTickRunnable);
            carouselTickerScheduled = false;
        }

        private void dismissFloatingEnvDetail() {
            removeCallbacks(floatingEnvDismissRunnable);
            if (floatingEnvDetailOpen) {
                floatingEnvDetailOpen = false;
                if (!displaySleeping) {
                    invalidate();
                }
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            carouselClockBaseElapsedMs = SystemClock.elapsedRealtime();
            scheduleCarouselTickerIfNeeded();
        }

        @Override
        protected void onDetachedFromWindow() {
            cancelCarouselTimers();
            removeCallbacks(floatingEnvDismissRunnable);
            floatingEnvDetailOpen = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility == View.VISIBLE) {
                scheduleCarouselTickerIfNeeded();
            } else {
                cancelCarouselTimers();
                dismissFloatingEnvDetail();
            }
        }

        void setCollapsed(boolean collapsed) {
            this.collapsed = collapsed;
            if (collapsed) {
                this.vehiclePickerOpen = false;
                dismissFloatingEnvDetail();
                cancelCarouselTimers();
            } else {
                scheduleCarouselTickerIfNeeded();
            }
            updateSystemGestureExclusions(getWidth(), getHeight());
            if (!displaySleeping) {
                invalidate();
            }
        }

        void setDisplaySleeping(boolean sleeping) {
            this.displaySleeping = sleeping;
            if (sleeping) {
                cancelCarouselTimers();
                dismissFloatingEnvDetail();
            } else {
                carouselClockBaseElapsedMs = SystemClock.elapsedRealtime();
                scheduleCarouselTickerIfNeeded();
            }
            updateSystemGestureExclusions(getWidth(), getHeight());
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            updateSystemGestureExclusions(w, h);
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            updateSystemGestureExclusions(right - left, bottom - top);
        }

        private void updateSystemGestureExclusions(int w, int h) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
            if (displaySleeping || w <= 0 || h <= 0) {
                setSystemGestureExclusionRects(Collections.<Rect>emptyList());
                return;
            }
            if (collapsed) {
                setSystemGestureExclusionRects(
                        Collections.singletonList(new Rect(0, 0, w, h)));
            } else {
                setSystemGestureExclusionRects(Collections.<Rect>emptyList());
            }
        }

        void bindFrame(
                String title,
                String heroLine,
                String subtitleLine,
                int subtitleColor,
                Bitmap carThumb,
                XiaomiRearScreenModel.BackgroundStyle bgStyle,
                int accentColor,
                List<PhoneCockpitCard.TileModel> slots,
                List<Bitmap> slotIcons,
                boolean modelArmed,
                boolean showButtonBackground,
                CarAction pendingConfirm,
                XiaomiRearScreenModel.LensGeometry lensGeo,
                XiaomiRearScreenModel.LensRingsSpec ringsSpec,
                List<XiaomiRearScreenModel.RearSwitchableVehicle> switchableVehicles,
                XiaomiRearFaceAuthCoordinator.FaceUiSnapshot faceUi,
                XiaomiRearEnvironmentModel.EnvironmentDisplaySpec envSpec,
                boolean carouselLocked,
                boolean collapsed) {
            this.title = title == null ? "" : title;
            this.heroLine = heroLine == null ? "--" : heroLine;
            this.subtitleLine = subtitleLine == null ? "" : subtitleLine;
            this.subtitleColor = subtitleColor;
            this.carThumb = carThumb;
            this.bgStyle = bgStyle == null ? XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW : bgStyle;
            this.accentColor = accentColor;
            this.slots = slots == null ? Collections.emptyList() : slots;
            this.slotIcons = slotIcons == null ? Collections.emptyList() : slotIcons;
            this.switchableVehicles = switchableVehicles == null ? Collections.emptyList() : switchableVehicles;
            this.faceUi = faceUi == null ? XiaomiRearFaceAuthCoordinator.FaceUiSnapshot.IDLE : faceUi;
            this.envSpec = envSpec == null ? XiaomiRearEnvironmentModel.EnvironmentDisplaySpec.HIDDEN : envSpec;
            this.carouselLocked = carouselLocked;
            if (!this.envSpec.visible()) {
                dismissFloatingEnvDetail();
            }
            if (this.switchableVehicles.size() < 3 || collapsed || this.faceUi.isVisible()) {
                this.vehiclePickerOpen = false;
            }
            this.modelArmed = modelArmed;
            this.showButtonBackground = showButtonBackground;
            this.pendingConfirm = pendingConfirm;
            this.lensGeo = lensGeo == null
                    ? XiaomiRearScreenModel.LensGeometry.baseline(
                            XiaomiRearScreenModel.LensRingScale.STANDARD,
                            XiaomiRearScreenModel.LensRingOffset.CENTER)
                    : lensGeo;
            this.ringsSpec = ringsSpec == null ? XiaomiRearScreenModel.LensRingsSpec.OFF : ringsSpec;
            this.collapsed = collapsed;
            updateSystemGestureExclusions(getWidth(), getHeight());
            scheduleCarouselTickerIfNeeded();
            if (!displaySleeping) {
                invalidate();
            }
        }

        private boolean hitsAnyQuickSlot(float x, float y) {
            for (RectF r : slotHitRects) {
                if (!r.isEmpty() && r.contains(x, y)) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                onUserTouchInteraction.run();
                if (vehiclePickerOpen) {
                    onPickerDrawerTouched.run();
                }
                downX = event.getX();
                downY = event.getY();
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                lastRawDx = 0f;
                lastRawDy = 0f;
                downElapsedMs = SystemClock.elapsedRealtime();
                downInSlotControls = !collapsed
                        && !vehiclePickerOpen
                        && !isFaceModalVisible()
                        && hitsAnyQuickSlot(downX, downY);
                gestureConsumedThisStream = false;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                return true;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                lastRawDx = event.getRawX() - downRawX;
                lastRawDy = event.getRawY() - downRawY;
                if (collapsed
                        && !gestureConsumedThisStream
                        && XiaomiRearEnhancementPolicy.shouldExpandCollapsedOnMove(
                                lastRawDx, lastRawDy, touchSlopPx)) {
                    gestureConsumedThisStream = true;
                    onSetCollapsed.accept(false);
                }
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                if (gestureConsumedThisStream) {
                    gestureConsumedThisStream = false;
                    return true;
                }
                float x = event.getX();
                float y = event.getY();
                float rawDx = event.getRawX() - downRawX;
                float rawDy = event.getRawY() - downRawY;
                XiaomiRearEnhancementPolicy.OverlayGesture gesture =
                        XiaomiRearEnhancementPolicy.classifyOverlayVerticalGesture(
                                collapsed, rawDx, rawDy, touchSlopPx);
                if (collapsed) {
                    if (gesture == XiaomiRearEnhancementPolicy.OverlayGesture.EXPAND) {
                        gestureConsumedThisStream = true;
                        onSetCollapsed.accept(false);
                    }
                    return true;
                }
                if (isFaceModalVisible()) {
                    if (gesture == XiaomiRearEnhancementPolicy.OverlayGesture.TAP) {
                        if (!faceRetryHitRect.isEmpty() && faceRetryHitRect.contains(x, y)) {
                            onFaceRetryTapped.run();
                            return true;
                        }
                        if (!faceCancelHitRect.isEmpty() && faceCancelHitRect.contains(x, y)) {
                            onFaceCancelTapped.run();
                            return true;
                        }
                    }
                    return true;
                }
                if (vehiclePickerOpen) {
                    if (gesture == XiaomiRearEnhancementPolicy.OverlayGesture.COLLAPSE) {
                        gestureConsumedThisStream = true;
                        setVehiclePickerOpen(false);
                        return true;
                    }
                    if (gesture == XiaomiRearEnhancementPolicy.OverlayGesture.TAP) {
                        if (!pickerCloseHitRect.isEmpty() && pickerCloseHitRect.contains(x, y)) {
                            setVehiclePickerOpen(false);
                            return true;
                        }
                        int count = Math.min(pickerItemHitRects.length, switchableVehicles.size());
                        for (int i = 0; i < count; i++) {
                            if (!pickerItemHitRects[i].isEmpty() && pickerItemHitRects[i].contains(x, y)) {
                                XiaomiRearScreenModel.RearSwitchableVehicle target = switchableVehicles.get(i);
                                setVehiclePickerOpen(false);
                                if (target != null && !target.active()) {
                                    onSelectVehicle.accept(target.vehicleId());
                                }
                                return true;
                            }
                        }
                        if (pickerPanelRect.isEmpty() || !pickerPanelRect.contains(x, y)) {
                            setVehiclePickerOpen(false);
                        }
                    }
                    return true;
                }
                if (gesture == XiaomiRearEnhancementPolicy.OverlayGesture.COLLAPSE
                        && !downInSlotControls) {
                    gestureConsumedThisStream = true;
                    onSetCollapsed.accept(true);
                    return true;
                }
                if (gesture == XiaomiRearEnhancementPolicy.OverlayGesture.TAP) {
                    if (!collapseHitRect.isEmpty() && collapseHitRect.contains(x, y)) {
                        onSetCollapsed.accept(true);
                        return true;
                    }
                    if (floatingEnvDetailOpen && !floatingEnvHitRect.isEmpty() && floatingEnvHitRect.contains(x, y)) {
                        dismissFloatingEnvDetail();
                        return true;
                    }
                    if (envSpec != null && envSpec.visible()
                            && !clockPillRect.isEmpty() && clockPillRect.contains(x, y)) {
                        onWeatherProbeRequested.run();
                        if (floatingEnvDetailOpen) {
                            dismissFloatingEnvDetail();
                        } else {
                            floatingEnvDetailOpen = true;
                            removeCallbacks(floatingEnvDismissRunnable);
                            postDelayed(floatingEnvDismissRunnable, XiaomiRearEnvironmentModel.FLOATING_DETAIL_DURATION_MS);
                            invalidate();
                        }
                        return true;
                    }
                    if (!titleSwitchHitRect.isEmpty() && titleSwitchHitRect.contains(x, y)) {
                        onSwitchHeaderTapped.run();
                        return true;
                    }
                    if (!refreshHitRect.isEmpty() && refreshHitRect.contains(x, y)) {
                        onRefreshTapped.run();
                        return true;
                    }
                    if (!subtitleCycleHitRect.isEmpty() && subtitleCycleHitRect.contains(x, y)) {
                        manualCarouselOffset++;
                        carouselClockBaseElapsedMs = SystemClock.elapsedRealtime();
                        cancelCarouselTimers();
                        scheduleCarouselTickerIfNeeded();
                        invalidate();
                        return true;
                    }
                    for (int i = 0; i < slotHitRects.length; i++) {
                        if (!slotHitRects[i].isEmpty() && slotHitRects[i].contains(x, y)) {
                            onSlotTapped.accept(i);
                            return true;
                        }
                    }
                }
                return true;
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                if (collapsed && !gestureConsumedThisStream) {
                    long dur = SystemClock.elapsedRealtime() - downElapsedMs;
                    if (XiaomiRearEnhancementPolicy.shouldSalvageCollapsedExpandOnCancel(
                            lastRawDx, lastRawDy, dur, touchSlopPx)) {
                        gestureConsumedThisStream = true;
                        onSetCollapsed.accept(false);
                    }
                }
                return true;
            }
            return true;
        }

        private Bitmap ensureBackdropBitmap() {
            int seed = bgStyle == XiaomiRearScreenModel.BackgroundStyle.CAR_PALETTE
                    ? accentColor : 0xFF0D6EFD;
            if (cachedBackdropBmp != null && !cachedBackdropBmp.isRecycled()
                    && cachedBackdropStyle == bgStyle && cachedBackdropSeed == seed) {
                return cachedBackdropBmp;
            }
            cachedBackdropBmp = XiaomiRearCardController.renderRearBackdropBitmap(
                    XiaomiRearScreenModel.BG_FRAME_W_PX,
                    XiaomiRearScreenModel.BG_FRAME_H_PX,
                    bgStyle,
                    seed);
            cachedBackdropShader = (cachedBackdropBmp == null || cachedBackdropBmp.isRecycled())
                    ? null
                    : new BitmapShader(cachedBackdropBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            cachedBackdropStyle = bgStyle;
            cachedBackdropSeed = seed;
            return cachedBackdropBmp;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (displaySleeping) return;
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;

            if (collapsed) {
                drawCollapsedCapsule(canvas, w, h);
                return;
            }

            float u = h / XiaomiRearScreenModel.REAR_TOTAL_HEIGHT_DP;
            rootRect.set(0f, 0f, w, h);

            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF05070B);
            canvas.drawRect(rootRect, paint);

            Bitmap backdrop = ensureBackdropBitmap();
            if (backdrop != null && !backdrop.isRecycled() && cachedBackdropShader != null) {
                shaderMatrix.reset();
                shaderMatrix.setScale(w / backdrop.getWidth(), h / backdrop.getHeight());
                cachedBackdropShader.setLocalMatrix(shaderMatrix);
                paint.setShader(cachedBackdropShader);
                canvas.drawRect(rootRect, paint);
                paint.setShader(null);
            }

            if (ringsSpec != null && ringsSpec.isVisible()) {
                float topCx = w * lensGeo.topCxRatio();
                float topCy = h * lensGeo.topCyRatio();
                float botCx = w * lensGeo.botCxRatio();
                float botCy = h * lensGeo.botCyRatio();
                float ringR = h * lensGeo.ringRadiusHeightRatio();
                float stroke = Math.max(3.6f, h * 0.0145f);
                XiaomiRearCardController.drawLensRingOnCanvas(
                        canvas, paint, ringOvalRect, topCx, topCy, ringR, stroke, ringsSpec.topRing(), false);
                XiaomiRearCardController.drawLensRingOnCanvas(
                        canvas, paint, ringOvalRect, botCx, botCy, ringR, stroke, ringsSpec.bottomRing(), false);
            }

            float cutoutRight = w * 0.303f;
            float padH = 8.5f * u;
            float safeLeft = cutoutRight + padH;
            float safeRight = w - padH;
            float safeTop = 8.5f * u;
            float safeBottom = h - 9.0f * u;

            float fullSafeW = Math.max(100f * u, safeRight - safeLeft);
            float collapseW = 34f * u;
            float pillH = 17.5f * u;
            boolean inlineClockWx = XiaomiRearEnvironmentRenderer.shouldShowInlineWeatherInClockPill(
                    envSpec, fullSafeW, title, heroLine, u);
            float clockW = XiaomiRearEnvironmentRenderer.recommendClockPillWidth(
                    envSpec, fullSafeW, title, heroLine, 38f * u, u);
            collapseHitRect.set(safeRight - collapseW, safeTop, safeRight, safeTop + pillH + 6f * u);
            RectF collapseDraw = new RectF(safeRight - collapseW, safeTop + 1f * u, safeRight, safeTop + 1f * u + pillH);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x2EFFFFFF);
            canvas.drawRoundRect(collapseDraw, pillH * 0.5f, pillH * 0.5f, paint);
            drawCenteredText(canvas, "收起", collapseDraw.centerX(), collapseDraw.centerY(),
                    collapseW - 4f * u, 8.8f * u, 7.5f * u, 0xE6FFFFFF);

            clockPillRect.set(collapseDraw.left - 4.5f * u - clockW, collapseDraw.top,
                    collapseDraw.left - 4.5f * u, collapseDraw.bottom);
            String nowClock = LocalTime.now().format(REAR_CLOCK_FMT);
            XiaomiRearEnvironmentRenderer.drawLinkedClockPill(
                    canvas, paint, textPaint, clockPillRect, nowClock, envSpec,
                    inlineClockWx, clockW, floatingEnvDetailOpen ? 0x36FFFFFF : 0x22FFFFFF, u);

            float headerSafeW = Math.max(80f * u, clockPillRect.left - safeLeft - 5f * u);
            float btnH = 42f * u;
            float btnTop = safeBottom - btnH;

            carDstRect.setEmpty();
            float stageBottom = btnTop - 4f * u;
            if (carThumb != null && !carThumb.isRecycled()) {
                float stageTop = safeTop + (title.isEmpty() ? 26f * u : 38f * u);
                float maxCarW = fullSafeW * XiaomiRearEnvironmentRenderer.recommendedMaxCarWidthRatio(envSpec);
                float maxCarH = Math.max(36f * u, stageBottom - stageTop);
                float scale = Math.min(maxCarW / carThumb.getWidth(), maxCarH / carThumb.getHeight());
                float cw = carThumb.getWidth() * scale;
                float ch = carThumb.getHeight() * scale;
                carDstRect.set(safeRight - cw, stageBottom - ch, safeRight, stageBottom);
                bmpPaint.setAlpha(255);
                canvas.drawBitmap(carThumb, null, carDstRect, bmpPaint);
            }

            titleSwitchHitRect.setEmpty();
            float heroBaseY;
            float subBaseY;
            if (!title.isEmpty()) {
                boolean canSwitchFromHeader = switchableVehicles.size() >= 2;
                if (canSwitchFromHeader) {
                    textPaint.setTypeface(BOLD_TYPEFACE);
                    textPaint.setTextSize(11.2f * u);
                    float approxW = Math.min(headerSafeW, textPaint.measureText(title) + 10f * u);
                    RectF titlePill = new RectF(
                            safeLeft - 2.5f * u,
                            safeTop - 1.5f * u,
                            safeLeft + approxW - 2.5f * u,
                            safeTop + 15.5f * u);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(0x20FFFFFF);
                    canvas.drawRoundRect(titlePill, 8.5f * u, 8.5f * u, paint);
                    drawLeftFittedText(canvas, title, safeLeft + 2.5f * u, safeTop + 11.3f * u,
                            Math.max(40f * u, headerSafeW - 6f * u), 11.0f * u, 9.0f * u, true, 0xEEFFFFFF);
                    titleSwitchHitRect.set(
                            safeLeft - 4f * u,
                            safeTop - 4f * u,
                            Math.min(safeLeft + headerSafeW, titlePill.right + 6f * u),
                            safeTop + 19.5f * u);
                } else {
                    drawLeftFittedText(canvas, title, safeLeft, safeTop + 11.5f * u,
                            headerSafeW, 11.2f * u, 9.2f * u, true, 0xCCFFFFFF);
                }
                heroBaseY = safeTop + 31.5f * u;
                subBaseY = safeTop + 47.0f * u;
            } else {
                heroBaseY = safeTop + 18.0f * u;
                subBaseY = safeTop + 34.0f * u;
            }
            drawLeftFittedText(canvas, heroLine, safeLeft, heroBaseY,
                    headerSafeW, 16.5f * u, 11.0f * u, true, 0xFFFFFFFF);

            float refR = 9.5f * u;
            float subAvailW = Math.max(60f * u, fullSafeW - refR * 2f - 8f * u);
            List<XiaomiRearEnvironmentModel.CarouselFrame> carouselFrames =
                    XiaomiRearEnvironmentModel.buildTopCarouselFrames(
                            subtitleLine, envSpec, LocalDate.now(), carouselLocked, subtitleColor);
            long elapsedDeltaMs = Math.max(0L, SystemClock.elapsedRealtime() - carouselClockBaseElapsedMs);
            XiaomiRearEnvironmentModel.CarouselFrame activeFrame =
                    XiaomiRearEnvironmentModel.selectCarouselFrame(
                            carouselFrames, elapsedDeltaMs, manualCarouselOffset);
            float subW = XiaomiRearEnvironmentRenderer.drawCarouselSubtitleLine(
                    canvas, paint, textPaint, activeFrame, safeLeft, subBaseY,
                    subAvailW, 10.4f * u, 8.6f * u, pendingConfirm != null, subtitleColor, u);

            float refCx = Math.min(safeRight - refR, safeLeft + subW + 5.5f * u + refR);
            float refCy = subBaseY - 3.6f * u;
            refreshHitRect.set(refCx - refR - 5f * u, refCy - refR - 5f * u,
                    refCx + refR + 5f * u, refCy + refR + 5f * u);
            subtitleCycleHitRect.setEmpty();
            if (carouselFrames.size() > 1) {
                float cycleRight = Math.max(safeLeft + 32f * u, refreshHitRect.left - 1f * u);
                subtitleCycleHitRect.set(safeLeft - 3f * u, subBaseY - 14f * u, cycleRight, subBaseY + 6f * u);
                scheduleCarouselTickerIfNeeded();
            }
            if (showButtonBackground) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x26FFFFFF);
                canvas.drawCircle(refCx, refCy, refR, paint);
            }
            if (refreshDrawable != null) {
                int half = Math.max(6, Math.round(5.8f * u));
                int icx = Math.round(refCx);
                int icy = Math.round(refCy);
                refreshDrawable.setBounds(icx - half, icy - half, icx + half, icy + half);
                refreshDrawable.draw(canvas);
            }

            floatingEnvHitRect.setEmpty();
            if (floatingEnvDetailOpen && envSpec != null && envSpec.visible()) {
                XiaomiRearEnvironmentRenderer.drawFloatingEnvDetailBanner(
                        canvas, paint, textPaint, floatingEnvHitRect, envSpec,
                        safeLeft, subBaseY + 6.5f * u, fullSafeW, u);
            }

            for (RectF r : slotHitRects) r.setEmpty();
            int count = slots.isEmpty()
                    ? XiaomiRearScreenModel.MAX_QUICK_SLOTS
                    : Math.max(1, Math.min(XiaomiRearScreenModel.MAX_QUICK_SLOTS, slots.size()));
            float gap = 6f * u;
            float slotW = (fullSafeW - gap * (count - 1)) / count;
            float pillRadius = 14.5f * u;

            for (int i = 0; i < count; i++) {
                PhoneCockpitCard.TileModel tile = i < slots.size() ? slots.get(i) : null;
                if (tile == null) continue;
                float l = safeLeft + i * (slotW + gap);
                slotHitRects[i].set(l, btnTop, l + slotW, safeBottom);
                boolean waitingSecond = pendingConfirm != null && tile.slotAction() == pendingConfirm;
                XiaomiRearScreenModel.SlotVisualState st =
                        XiaomiRearScreenModel.resolveSlotVisualState(tile, modelArmed, waitingSecond);

                if (showButtonBackground) {
                    paint.setShader(null);
                    paint.setStyle(Paint.Style.FILL);
                    if (st == XiaomiRearScreenModel.SlotVisualState.CONFIRM_WAIT) {
                        paint.setShader(new LinearGradient(0, btnTop, 0, safeBottom,
                                0xEEB45309, 0xD992400E, Shader.TileMode.CLAMP));
                    } else if (st == XiaomiRearScreenModel.SlotVisualState.ACTIVE) {
                        paint.setShader(new LinearGradient(0, btnTop, 0, safeBottom,
                                0xEC2B86FF, 0xD9105BE0, Shader.TileMode.CLAMP));
                    } else if (st == XiaomiRearScreenModel.SlotVisualState.DISABLED) {
                        paint.setColor(0x14FFFFFF);
                    } else {
                        paint.setColor(0x26FFFFFF);
                    }
                    canvas.drawRoundRect(slotHitRects[i], pillRadius, pillRadius, paint);
                    paint.setShader(null);
                }

                if (st == XiaomiRearScreenModel.SlotVisualState.ACTIVE
                        || st == XiaomiRearScreenModel.SlotVisualState.CONFIRM_WAIT) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(st == XiaomiRearScreenModel.SlotVisualState.CONFIRM_WAIT
                            ? 0xFFFFD166 : 0xFF6EE7B7);
                    canvas.drawCircle(
                            slotHitRects[i].right - 6.2f * u,
                            slotHitRects[i].top + 5.8f * u,
                            2.2f * u,
                            paint);
                }

                Bitmap bmp = i < slotIcons.size() ? slotIcons.get(i) : null;
                if (bmp != null && !bmp.isRecycled()) {
                    float side = Math.min(24f * u, btnH * 0.64f);
                    float ix = slotHitRects[i].centerX() - side * 0.5f;
                    float iy = slotHitRects[i].centerY() - side * 0.5f;
                    iconDstRect.set(ix, iy, ix + side, iy + side);
                    bmpPaint.setAlpha(255);
                    canvas.drawBitmap(bmp, null, iconDstRect, bmpPaint);
                }
            }

            if (vehiclePickerOpen && switchableVehicles.size() >= 3 && !isFaceModalVisible()) {
                drawMicroGaragePickerDrawer(canvas, safeLeft, safeTop, safeRight, safeBottom, u);
            } else {
                pickerPanelRect.setEmpty();
                pickerCloseHitRect.setEmpty();
                for (RectF r : pickerItemHitRects) r.setEmpty();
            }

            if (isFaceModalVisible()) {
                drawFaceVerificationModal(canvas, safeLeft, safeTop, safeRight, safeBottom, u);
            } else {
                faceModalPanelRect.setEmpty();
                faceCancelHitRect.setEmpty();
                faceRetryHitRect.setEmpty();
            }
        }

        private void drawFaceVerificationModal(
                Canvas canvas,
                float safeLeft,
                float safeTop,
                float safeRight,
                float safeBottom,
                float u) {
            faceCancelHitRect.setEmpty();
            faceRetryHitRect.setEmpty();
            faceModalPanelRect.set(safeLeft - 2f * u, safeTop - 1f * u, safeRight + 2f * u, safeBottom + 1f * u);
            float panelRadius = 16f * u;

            paint.setShader(new LinearGradient(
                    0, faceModalPanelRect.top, 0, faceModalPanelRect.bottom,
                    0xF4101A2C, 0xF8080D16, Shader.TileMode.CLAMP));
            paint.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(faceModalPanelRect, panelRadius, panelRadius, paint);
            paint.setShader(null);

            XiaomiRearFaceAuthCoordinator.FacePanelState st = faceUi.state();
            int accentTone = st == XiaomiRearFaceAuthCoordinator.FacePanelState.SUCCEEDED
                    ? 0xFF2DD4BF
                    : (st == XiaomiRearFaceAuthCoordinator.FacePanelState.SCANNING ? 0xFF599CFF : 0xFFF59E0B);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1.2f, 0.9f * u));
            paint.setColor((accentTone & 0x00FFFFFF) | 0x48000000);
            canvas.drawRoundRect(faceModalPanelRect, panelRadius, panelRadius, paint);

            float cx = faceModalPanelRect.centerX();
            float iconCy = faceModalPanelRect.top + 48f * u;
            float haloR = 20f * u;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor((accentTone & 0x00FFFFFF) | 0x26000000);
            canvas.drawCircle(cx, iconCy, haloR, paint);

            // Corner viewfinder brackets + status glyph
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(Math.max(2f, 1.9f * u));
            paint.setColor(accentTone);
            float m = 11.5f * u;
            float bl = 5.0f * u;
            canvas.drawLine(cx - m, iconCy - m + bl, cx - m, iconCy - m, paint);
            canvas.drawLine(cx - m, iconCy - m, cx - m + bl, iconCy - m, paint);
            canvas.drawLine(cx + m - bl, iconCy - m, cx + m, iconCy - m, paint);
            canvas.drawLine(cx + m, iconCy - m, cx + m, iconCy - m + bl, paint);
            canvas.drawLine(cx - m, iconCy + m - bl, cx - m, iconCy + m, paint);
            canvas.drawLine(cx - m, iconCy + m, cx - m + bl, iconCy + m, paint);
            canvas.drawLine(cx + m - bl, iconCy + m, cx + m, iconCy + m, paint);
            canvas.drawLine(cx + m, iconCy + m, cx + m, iconCy + m - bl, paint);

            if (st == XiaomiRearFaceAuthCoordinator.FacePanelState.SUCCEEDED) {
                canvas.drawLine(cx - 5.5f * u, iconCy + 0.5f * u, cx - 1.2f * u, iconCy + 4.8f * u, paint);
                canvas.drawLine(cx - 1.2f * u, iconCy + 4.8f * u, cx + 6.5f * u, iconCy - 4.2f * u, paint);
            } else if (st == XiaomiRearFaceAuthCoordinator.FacePanelState.SCANNING) {
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(cx - 4.2f * u, iconCy - 2.2f * u, 1.5f * u, paint);
                canvas.drawCircle(cx + 4.2f * u, iconCy - 2.2f * u, 1.5f * u, paint);
                paint.setStyle(Paint.Style.STROKE);
                RectF smile = new RectF(cx - 4.5f * u, iconCy - 1.5f * u, cx + 4.5f * u, iconCy + 5.5f * u);
                canvas.drawArc(smile, 20f, 140f, false, paint);
            } else {
                canvas.drawLine(cx - 4.5f * u, iconCy - 4.5f * u, cx + 4.5f * u, iconCy + 4.5f * u, paint);
                canvas.drawLine(cx + 4.5f * u, iconCy - 4.5f * u, cx - 4.5f * u, iconCy + 4.5f * u, paint);
            }

            float maxTextW = faceModalPanelRect.width() - 20f * u;
            drawCenteredText(canvas, faceUi.title(), cx, faceModalPanelRect.top + 88f * u,
                    maxTextW, 13.0f * u, 10.0f * u, 0xFFFFFFFF);
            drawCenteredText(canvas, faceUi.hint(), cx, faceModalPanelRect.top + 109f * u,
                    maxTextW, 9.6f * u, 7.8f * u, 0xB8FFFFFF);

            if (st == XiaomiRearFaceAuthCoordinator.FacePanelState.SUCCEEDED) {
                return;
            }

            float btnH = 29f * u;
            float btnTop = faceModalPanelRect.bottom - btnH - 12f * u;
            if (faceUi.canRetry()) {
                float pillW = 74f * u;
                float gap = 8f * u;
                faceCancelHitRect.set(cx - gap * 0.5f - pillW, btnTop, cx - gap * 0.5f, btnTop + btnH);
                faceRetryHitRect.set(cx + gap * 0.5f, btnTop, cx + gap * 0.5f + pillW, btnTop + btnH);

                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x26FFFFFF);
                canvas.drawRoundRect(faceCancelHitRect, btnH * 0.5f, btnH * 0.5f, paint);
                drawCenteredText(canvas, "取消", faceCancelHitRect.centerX(), faceCancelHitRect.centerY(),
                        pillW - 8f * u, 10.2f * u, 8.5f * u, 0xE6FFFFFF);

                paint.setColor(0xFF256FF0);
                canvas.drawRoundRect(faceRetryHitRect, btnH * 0.5f, btnH * 0.5f, paint);
                drawCenteredText(canvas, "重试", faceRetryHitRect.centerX(), faceRetryHitRect.centerY(),
                        pillW - 8f * u, 10.2f * u, 8.5f * u, 0xFFFFFFFF);
            } else {
                float pillW = 86f * u;
                faceCancelHitRect.set(cx - pillW * 0.5f, btnTop, cx + pillW * 0.5f, btnTop + btnH);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x28FFFFFF);
                canvas.drawRoundRect(faceCancelHitRect, btnH * 0.5f, btnH * 0.5f, paint);
                drawCenteredText(canvas, "取消", faceCancelHitRect.centerX(), faceCancelHitRect.centerY(),
                        pillW - 8f * u, 10.2f * u, 8.5f * u, 0xE6FFFFFF);
            }
        }

        private void drawMicroGaragePickerDrawer(
                Canvas canvas,
                float safeLeft,
                float safeTop,
                float safeRight,
                float safeBottom,
                float u) {
            for (RectF r : pickerItemHitRects) r.setEmpty();
            pickerPanelRect.set(safeLeft - 2f * u, safeTop - 1f * u, safeRight + 2f * u, safeBottom + 1f * u);
            float panelRadius = 15f * u;

            paint.setShader(new LinearGradient(
                    0, pickerPanelRect.top, 0, pickerPanelRect.bottom,
                    0xF20D1729, 0xF5070C15, Shader.TileMode.CLAMP));
            paint.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(pickerPanelRect, panelRadius, panelRadius, paint);
            paint.setShader(null);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1.2f, 0.85f * u));
            paint.setColor(0x405EEAD4);
            canvas.drawRoundRect(pickerPanelRect, panelRadius, panelRadius, paint);

            float innerL = pickerPanelRect.left + 7f * u;
            float innerR = pickerPanelRect.right - 7f * u;
            float headerTop = pickerPanelRect.top + 5.5f * u;
            float closeW = 38f * u;
            float closeH = 17.5f * u;
            RectF closeDraw = new RectF(innerR - closeW, headerTop, innerR, headerTop + closeH);
            pickerCloseHitRect.set(closeDraw.left - 4f * u, closeDraw.top - 4f * u,
                    closeDraw.right + 4f * u, closeDraw.bottom + 4f * u);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x28FFFFFF);
            canvas.drawRoundRect(closeDraw, closeH * 0.5f, closeH * 0.5f, paint);
            drawCenteredText(canvas, "取消 ✕", closeDraw.centerX(), closeDraw.centerY(),
                    closeW - 4f * u, 8.6f * u, 7.2f * u, 0xE6FFFFFF);

            drawLeftFittedText(canvas, "切换座驾 (" + switchableVehicles.size() + ")",
                    innerL, headerTop + 12.6f * u,
                    Math.max(50f * u, closeDraw.left - innerL - 6f * u),
                    11.0f * u, 9.0f * u, true, 0xFFF0FDFA);

            int total = Math.min(pickerItemHitRects.length, switchableVehicles.size());
            int cols = 2;
            int rows = (total + 1) / 2;
            float gridTop = headerTop + closeH + 5.5f * u;
            float gridBottom = pickerPanelRect.bottom - 6f * u;
            float colGap = 5.5f * u;
            float rowGap = rows >= 3 ? (4.2f * u) : (5.5f * u);
            float cardW = (innerR - innerL - colGap) / cols;
            float cardH = Math.max(26f * u, (gridBottom - gridTop - rowGap * (rows - 1)) / rows);
            float cardRadius = Math.min(12f * u, cardH * 0.32f);

            for (int i = 0; i < total; i++) {
                XiaomiRearScreenModel.RearSwitchableVehicle v = switchableVehicles.get(i);
                if (v == null) continue;
                int row = i / cols;
                int col = i % cols;
                float cl = innerL + col * (cardW + colGap);
                float ct = gridTop + row * (cardH + rowGap);
                RectF card = pickerItemHitRects[i];
                card.set(cl, ct, cl + cardW, ct + cardH);

                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                if (v.active()) {
                    paint.setShader(new LinearGradient(
                            0, card.top, 0, card.bottom,
                            0xE61F6FEB, 0xD91146A6, Shader.TileMode.CLAMP));
                } else {
                    paint.setColor(0x24FFFFFF);
                }
                canvas.drawRoundRect(card, cardRadius, cardRadius, paint);
                paint.setShader(null);

                if (v.active()) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(0xFF6EE7B7);
                    canvas.drawCircle(card.right - 6.0f * u, card.top + 6.0f * u, 2.2f * u, paint);
                }

                float textStartX = card.left + 6.5f * u;
                Drawable typeIcon = v.isTwoWheel() ? scooterTypeDrawable : carTypeDrawable;
                if (typeIcon != null) {
                    int iconPx = Math.max(10, Math.round(10.5f * u));
                    int ix = Math.round(card.left + 5.5f * u);
                    int iy = Math.round(card.top + (rows >= 3 ? 4.2f * u : 6.0f * u));
                    typeIcon.setColorFilter(new PorterDuffColorFilter(
                            v.active() ? 0xFF6EE7B7 : 0xD9FFFFFF, PorterDuff.Mode.SRC_IN));
                    typeIcon.setBounds(ix, iy, ix + iconPx, iy + iconPx);
                    typeIcon.draw(canvas);
                    textStartX = ix + iconPx + 3.5f * u;
                }

                float nameRightPad = v.active() ? (10f * u) : (5.5f * u);
                float nameAvailW = Math.max(24f * u, card.right - nameRightPad - textStartX);
                float nameBaseY = card.top + (rows >= 3 ? 13.0f * u : 15.8f * u);
                drawLeftFittedText(canvas, v.displayName(), textStartX, nameBaseY,
                        nameAvailW, rows >= 3 ? 9.8f * u : 10.6f * u, 7.8f * u, true, 0xFFFFFFFF);

                String metaText;
                if (WearVehicleSwitchProtocol.GUARD_TIER2_FUSED.equals(v.guardToken())) {
                    metaText = "异车保护";
                } else if (WearVehicleSwitchProtocol.GUARD_TIER3_CONFIRM.equals(v.guardToken())) {
                    metaText = v.compactMetric().isEmpty() ? "待确认" : (v.compactMetric() + " · 待确认");
                } else if (!v.compactMetric().isEmpty()) {
                    metaText = v.active() ? ("当前 · " + v.compactMetric()) : v.compactMetric();
                } else {
                    metaText = v.active() ? "当前座驾" : (v.isTwoWheel() ? "两轮出行" : "轻点切换");
                }
                float metaBaseY = card.bottom - (rows >= 3 ? 4.5f * u : 6.2f * u);
                drawLeftFittedText(canvas, metaText, card.left + 6.5f * u, metaBaseY,
                        Math.max(24f * u, card.width() - 12f * u),
                        rows >= 3 ? 8.2f * u : 8.8f * u, 7.0f * u, false,
                        v.active() ? 0xFFE0F2FE : 0xB3FFFFFF);
            }
        }

        private void drawCollapsedCapsule(Canvas canvas, float w, float h) {
            float vPad = Math.max(4f, h * 0.085f);
            float hPad = Math.max(4f, w * 0.025f);
            RectF pill = new RectF(hPad, vPad, w - hPad, h - vPad);
            float pillH = Math.max(24f, pill.height());
            paint.setShader(new LinearGradient(pill.left, pill.top, pill.right, pill.bottom,
                    0xEE121F33, 0xEE0A1220, Shader.TileMode.CLAMP));
            paint.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(pill, pillH * 0.5f, pillH * 0.5f, paint);
            paint.setShader(null);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1.6f, pillH * 0.028f));
            paint.setColor(0x665EEAD4);
            canvas.drawRoundRect(pill, pillH * 0.5f, pillH * 0.5f, paint);

            float barW = Math.max(26f, pill.width() * 0.22f);
            float barH = Math.max(2.6f, pillH * 0.058f);
            float barLeft = pill.centerX() - barW * 0.5f;
            float barTop = pill.top + Math.max(5f, pillH * 0.135f);
            RectF grabber = new RectF(barLeft, barTop, barLeft + barW, barTop + barH);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xAAFFFFFF);
            canvas.drawRoundRect(grabber, barH * 0.5f, barH * 0.5f, paint);

            String summary = XiaomiRearEnhancementPolicy.formatSwipeHandleSummary(title, heroLine);
            drawCenteredText(canvas, summary, pill.centerX(), pill.top + pillH * 0.60f,
                    pill.width() * 0.88f, pillH * 0.34f, pillH * 0.22f, 0xFFF0FDFA);
        }

        private float drawLeftFittedText(
                Canvas canvas,
                String text,
                float x,
                float baselineY,
                float maxWidth,
                float maxPx,
                float minPx,
                boolean bold,
                int color) {
            if (text == null || text.isEmpty() || maxWidth <= 0f) return 0f;
            textPaint.setTypeface(bold ? BOLD_TYPEFACE : Typeface.DEFAULT);
            textPaint.setColor(color);
            float size = maxPx;
            textPaint.setTextSize(size);
            while (size > minPx && textPaint.measureText(text) > maxWidth) {
                size -= 0.75f;
                textPaint.setTextSize(Math.max(minPx, size));
            }
            CharSequence clipped = TextUtils.ellipsize(text, textPaint, maxWidth, TextUtils.TruncateAt.END);
            String drawn = clipped.toString();
            canvas.drawText(drawn, x, baselineY, textPaint);
            return textPaint.measureText(drawn);
        }

        private void drawCenteredText(
                Canvas canvas,
                String text,
                float cx,
                float cy,
                float maxWidth,
                float maxPx,
                float minPx,
                int color) {
            if (text == null || text.isEmpty()) return;
            textPaint.setTypeface(BOLD_TYPEFACE);
            textPaint.setColor(color);
            float size = maxPx;
            textPaint.setTextSize(size);
            while (size > minPx && textPaint.measureText(text) > maxWidth) {
                size -= 0.5f;
                textPaint.setTextSize(Math.max(minPx, size));
            }
            float tw = textPaint.measureText(text);
            float baseY = cy - (textPaint.descent() + textPaint.ascent()) * 0.5f;
            canvas.drawText(text, cx - tw * 0.5f, baseY, textPaint);
        }
    }
}
