package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import java.util.Collections;

/**
 * Translucent, zero-recents, token-guarded secondary rear-display cockpit host Activity carrying
 * {@code miui.rear.policy = 1} for Xiaomi 17 Pro / 18 Pro ({@link XiaomiRearEnhancementPolicy.CarrierMode#WINDOW_OVERLAY}).
 *
 * <p>Supports unlocked pre-parking onto Display 1 so the task survives Keyguard lockscreen without
 * violating HyperOS {@code ActivityStarterImpl.isAllowedToStartOnRearDisplay()} lockscreen creation
 * restrictions, while enforcing strict main-screen isolation:
 * <ul>
 *   <li>Rejects any launch lacking an active in-process nonce from {@link XiaomiRearOverlayController};</li>
 *   <li>If started on {@link Display#DEFAULT_DISPLAY} while the front screen is awake, aborts on frame 0;</li>
 *   <li>Parks silently in low-power sleeping mode across rear {@code STATE_OFF / DOZE} (zero timers or redraws,
 *       {@code FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE}) and restores immediately on rear wake;</li>
 *   <li>Supports both full-cockpit wake and app-card-like bottom swipe-up handle wake, automatically
 *       resurfacing the bottom handle if an outside touch promotes {@code com.xiaomi.subscreencenter}.</li>
 * </ul>
 */
public final class XiaomiRearHostActivity extends Activity {

    static final String EXTRA_NONCE = "rear_host_nonce";
    static final String EXTRA_TARGET_DISPLAY_ID = "rear_target_display_id";

    private static final long MIGRATE_POLL_INTERVAL_MS = 35L;
    private static final long MIGRATE_DEADLINE_MS = 480L;
    private static final long TRANSIENT_TOP_FOCUS_HOLD_MS = 180L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private DisplayManager displayManager;
    private XiaomiRearOverlayController owner;
    private XiaomiRearOverlayController.RearDirectOverlayView hostView;
    private String activeNonce = "";
    private int targetDisplayId = -1;
    private long migrateDeadlineElapsedMs;
    private boolean settledOnRearDisplay;
    private boolean collapsedToCapsule;
    private boolean displaySleeping;
    private boolean hostResumed;
    private boolean transientFocusAssertionActive;
    private boolean listenerRegistered;
    private XiaomiRearEnhancementPolicy.WakePresentation lastSyncedWakePresentation;

    private final Runnable migrationPollRunnable = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            verifyOrCompleteRearPlacement();
        }
    };

    private final Runnable releaseTransientFocusRunnable = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            transientFocusAssertionActive = false;
            if (settledOnRearDisplay) {
                applyWindowBoundsForState(collapsedToCapsule, displaySleeping);
            }
        }
    };

    private final DisplayManager.DisplayListener rearDisplayWatcher = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int displayId) {}

        @Override
        public void onDisplayRemoved(int displayId) {
            if (displayId == targetDisplayId) {
                finishSilently();
            }
        }

        @Override
        public void onDisplayChanged(int displayId) {
            if (isFinishing() || isDestroyed()) return;
            if (displayId == targetDisplayId) {
                Display rear = displayManager == null ? null : displayManager.getDisplay(targetDisplayId);
                if (rear == null) {
                    finishSilently();
                    return;
                }
                boolean nowAwake = XiaomiRearScreenModel.isRearDisplayStateInteractive(rear.getState());
                if (!nowAwake) {
                    if (settledOnRearDisplay) {
                        enterRearSleepState();
                    }
                    return;
                }
                if (settledOnRearDisplay && displaySleeping) {
                    wakeFromRearSleepState();
                    if (owner != null) {
                        owner.onParkedHostRearDisplayWoke(XiaomiRearHostActivity.this, getTaskId(), targetDisplayId);
                    }
                }
            }
            if (!settledOnRearDisplay) {
                verifyOrCompleteRearPlacement();
            } else if (resolveCurrentDisplayId() == Display.DEFAULT_DISPLAY) {
                // Guard against ROM display-stack fallback pushing rear task onto main screen.
                finishSilently();
            } else if (displayId == Display.DEFAULT_DISPLAY && !displaySleeping) {
                // Refresh focusability flag when front screen turns ON/OFF while rear host is awake.
                applyWindowBoundsForState(collapsedToCapsule, false);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(savedInstanceState);
        overridePendingTransition(0, 0);

        displayManager = getSystemService(DisplayManager.class);
        if (!bindIntentAndValidate(getIntent())) {
            finishSilently();
            return;
        }

        configureRearWindowChrome();
        lastSyncedWakePresentation = owner.currentWakePresentation();
        collapsedToCapsule = owner.resolveInitialCollapsedState();
        hostView = owner.createHostOverlayView(this, this::setCollapsedCapsuleState, collapsedToCapsule);

        int curDisplayId = resolveCurrentDisplayId();
        if (curDisplayId == targetDisplayId) {
            hostView.setAlpha(1f);
            setContentView(hostView);
            applySystemBarsImmersive();
            registerWatcherIfNeeded();
            completeSettlementOnRearDisplay();
            return;
        }

        // Landed on DEFAULT_DISPLAY initially: strictly refuse if front screen is interactive!
        if (isPrimaryDisplayInteractive()) {
            owner.onHostPlacementFailed(activeNonce);
            finishSilently();
            return;
        }

        // Front screen is OFF (locked face-down): stay invisible (alpha=0) while migrating stack to rear display.
        hostView.setAlpha(0f);
        setContentView(hostView);
        applySystemBarsImmersive();
        registerWatcherIfNeeded();

        migrateDeadlineElapsedMs = SystemClock.elapsedRealtime() + MIGRATE_DEADLINE_MS;
        owner.migrateHostTaskToRearDisplay(activeNonce, getTaskId(), targetDisplayId);
        verifyOrCompleteRearPlacement();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        overridePendingTransition(0, 0);
        setIntent(intent);
        if (!bindIntentAndValidate(intent)) {
            finishSilently();
            return;
        }
        if (settledOnRearDisplay && resolveCurrentDisplayId() == targetDisplayId && hostView != null) {
            Display rear = displayManager == null ? null : displayManager.getDisplay(targetDisplayId);
            boolean rearAwake = rear != null && XiaomiRearScreenModel.isRearDisplayStateInteractive(rear.getState());
            if (rearAwake) {
                wakeFromRearSleepState();
            } else {
                enterRearSleepState();
            }
            owner.onHostAttachedOnRearDisplay(this, hostView, targetDisplayId, getTaskId());
        } else {
            verifyOrCompleteRearPlacement();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        hostResumed = true;
        overridePendingTransition(0, 0);
        updateDecorSystemGestureExclusion();
    }

    @Override
    protected void onPause() {
        hostResumed = false;
        overridePendingTransition(0, 0);
        super.onPause();
        notifyIfCoveredWhileRearAwake();
    }

    @Override
    protected void onStop() {
        hostResumed = false;
        super.onStop();
        notifyIfCoveredWhileRearAwake();
    }

    private void notifyIfCoveredWhileRearAwake() {
        if (!settledOnRearDisplay || displaySleeping || isFinishing() || isDestroyed()) {
            return;
        }
        Display rear = displayManager == null ? null : displayManager.getDisplay(targetDisplayId);
        if (rear != null
                && XiaomiRearScreenModel.isRearDisplayStateInteractive(rear.getState())
                && owner != null) {
            owner.onParkedHostCoveredWhileRearAwake(this, getTaskId(), targetDisplayId);
        }
    }

    boolean isHostTopResumed() {
        return settledOnRearDisplay
                && !displaySleeping
                && hostResumed
                && !isFinishing()
                && !isDestroyed();
    }

    /**
     * Temporarily clears {@code FLAG_NOT_FOCUSABLE} on the rear host window (when the primary front
     * screen is off) so Android's {@code Task.canBeFocused()} allows {@code setFocusedRootTask} and
     * {@code moveTaskToFront} to elevate even the minimized bottom swipe-up handle above
     * {@code com.xiaomi.subscreencenter}, then automatically restores {@code FLAG_NOT_FOCUSABLE}
     * after {@link #TRANSIENT_TOP_FOCUS_HOLD_MS}.
     */
    void prepareForTopZAssertion() {
        if (!settledOnRearDisplay || displaySleeping || isFinishing() || isDestroyed()) {
            return;
        }
        mainHandler.removeCallbacks(releaseTransientFocusRunnable);
        transientFocusAssertionActive = true;
        applyWindowBoundsForState(collapsedToCapsule, false);
        mainHandler.postDelayed(releaseTransientFocusRunnable, TRANSIENT_TOP_FOCUS_HOLD_MS);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!settledOnRearDisplay) {
            verifyOrCompleteRearPlacement();
        } else if (resolveCurrentDisplayId() == Display.DEFAULT_DISPLAY) {
            finishSilently();
        } else {
            applyWindowBoundsForState(collapsedToCapsule, displaySleeping);
            updateDecorSystemGestureExclusion();
        }
    }

    private boolean bindIntentAndValidate(Intent intent) {
        if (intent == null) return false;
        GarageApp app = (GarageApp) getApplication();
        XiaomiRearCardController cardCtrl = app == null ? null : app.xiaomiRearCard();
        owner = cardCtrl == null ? null : cardCtrl.peekOverlayController();
        String nonce = intent.getStringExtra(EXTRA_NONCE);
        int targetId = intent.getIntExtra(EXTRA_TARGET_DISPLAY_ID, -1);
        if (owner == null || !owner.validateHostLaunch(nonce, targetId)) {
            return false;
        }
        this.activeNonce = nonce;
        this.targetDisplayId = targetId;
        return true;
    }

    private void verifyOrCompleteRearPlacement() {
        mainHandler.removeCallbacks(migrationPollRunnable);
        int curId = resolveCurrentDisplayId();
        if (curId == targetDisplayId) {
            completeSettlementOnRearDisplay();
            return;
        }
        if (isPrimaryDisplayInteractive() || SystemClock.elapsedRealtime() >= migrateDeadlineElapsedMs) {
            if (owner != null) {
                owner.onHostPlacementFailed(activeNonce);
            }
            finishSilently();
            return;
        }
        mainHandler.postDelayed(migrationPollRunnable, MIGRATE_POLL_INTERVAL_MS);
    }

    private void completeSettlementOnRearDisplay() {
        Display rear = displayManager == null ? null : displayManager.getDisplay(targetDisplayId);
        if (rear == null) {
            finishSilently();
            return;
        }
        boolean rearAwake = XiaomiRearScreenModel.isRearDisplayStateInteractive(rear.getState());
        settledOnRearDisplay = true;
        displaySleeping = !rearAwake;
        if (owner != null && displaySleeping) {
            lastSyncedWakePresentation = owner.currentWakePresentation();
            collapsedToCapsule = owner.resolveInitialCollapsedState();
        }
        applyWindowBoundsForState(collapsedToCapsule, displaySleeping);
        updateDecorSystemGestureExclusion();
        if (hostView != null) {
            hostView.setCollapsed(collapsedToCapsule);
            hostView.setDisplaySleeping(displaySleeping);
            hostView.setAlpha(1f);
            if (!displaySleeping) {
                hostView.invalidate();
            }
        }
        if (owner != null) {
            owner.onHostAttachedOnRearDisplay(this, hostView, targetDisplayId, getTaskId());
        }
    }

    void enterRearSleepState() {
        if (!settledOnRearDisplay) return;
        mainHandler.removeCallbacks(releaseTransientFocusRunnable);
        transientFocusAssertionActive = false;
        displaySleeping = true;
        if (owner != null) {
            lastSyncedWakePresentation = owner.currentWakePresentation();
            collapsedToCapsule = owner.resolveInitialCollapsedState();
        }
        if (hostView != null) {
            hostView.setVehiclePickerOpen(false);
            hostView.setCollapsed(collapsedToCapsule);
            hostView.setDisplaySleeping(true);
        }
        applyWindowBoundsForState(collapsedToCapsule, true);
    }

    void wakeFromRearSleepState() {
        if (!settledOnRearDisplay) return;
        if (displaySleeping) {
            displaySleeping = false;
            if (hostView != null) {
                hostView.setDisplaySleeping(false);
            }
        }
        prepareForTopZAssertion();
        applySystemBarsImmersive();
        updateDecorSystemGestureExclusion();
        if (hostView != null) {
            hostView.setAlpha(1f);
            hostView.invalidate();
        }
    }

    void syncWakePresentationPreference(XiaomiRearEnhancementPolicy.WakePresentation wakeMode) {
        if (!settledOnRearDisplay || hostView == null || wakeMode == null) return;
        boolean preferenceChanged = wakeMode != lastSyncedWakePresentation;
        lastSyncedWakePresentation = wakeMode;
        if (displaySleeping || preferenceChanged) {
            setCollapsedCapsuleState(wakeMode.startsCollapsed());
        }
    }

    boolean isCollapsedToCapsule() {
        return collapsedToCapsule;
    }

    void setCollapsedCapsuleState(boolean targetCollapsed) {
        if (!settledOnRearDisplay || hostView == null) return;
        boolean expandingNow = collapsedToCapsule && !targetCollapsed;
        collapsedToCapsule = targetCollapsed;
        if (targetCollapsed) {
            hostView.setVehiclePickerOpen(false);
        }
        hostView.setCollapsed(collapsedToCapsule);
        if (expandingNow && !displaySleeping) {
            prepareForTopZAssertion();
            applySystemBarsImmersive();
            updateDecorSystemGestureExclusion();
            if (owner != null) {
                owner.reassertActiveHostOnTopNow(this, getTaskId(), targetDisplayId);
            }
            return;
        }
        applyWindowBoundsForState(collapsedToCapsule, displaySleeping);
        applySystemBarsImmersive();
        updateDecorSystemGestureExclusion();
    }

    @SuppressWarnings("deprecation")
    private void configureRearWindowChrome() {
        Window w = getWindow();
        if (w == null) return;
        w.setFormat(PixelFormat.TRANSLUCENT);
        w.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);
        WindowManager.LayoutParams lp = w.getAttributes();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        XiaomiRearOverlayController.applyMiuiExtraLockscreenFlag(lp);
        w.setAttributes(lp);
    }

    private void applyWindowBoundsForState(boolean collapsed, boolean sleeping) {
        Window w = getWindow();
        if (w == null) return;
        Display d = displayManager == null ? null : displayManager.getDisplay(targetDisplayId);
        Display.Mode m = d == null ? null : d.getMode();
        int physW = (m != null && m.getPhysicalWidth() > 0)
                ? Math.max(m.getPhysicalWidth(), m.getPhysicalHeight())
                : XiaomiRearScreenModel.XIAOMI_18_PRO_WIDTH_PX;
        int physH = (m != null && m.getPhysicalHeight() > 0)
                ? Math.min(m.getPhysicalWidth(), m.getPhysicalHeight())
                : XiaomiRearScreenModel.XIAOMI_18_PRO_HEIGHT_PX;

        WindowManager.LayoutParams lp = w.getAttributes();
        boolean frontInteractive = isPrimaryDisplayInteractive();
        if (collapsed) {
            XiaomiRearOverlayController.configureCollapsedSwipeHandleBounds(lp, physW, physH);
            if (sleeping) {
                lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            } else {
                lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                if (transientFocusAssertionActive && !frontInteractive) {
                    lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                } else {
                    lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                }
            }
        } else {
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.MATCH_PARENT;
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = 0;
            lp.y = 0;
            lp.flags |= WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
            lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
            if (sleeping) {
                lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            } else {
                lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                if (frontInteractive) {
                    lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                } else {
                    lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        XiaomiRearOverlayController.applyMiuiExtraLockscreenFlag(lp);
        w.setAttributes(lp);
    }

    private void updateDecorSystemGestureExclusion() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        Window w = getWindow();
        if (w == null) return;
        View decor = w.peekDecorView();
        if (decor == null) return;
        int dw = decor.getWidth();
        int dh = decor.getHeight();
        if (collapsedToCapsule && !displaySleeping) {
            int safeW = dw > 0 ? dw : 500;
            int safeH = dh > 0 ? dh : 120;
            decor.setSystemGestureExclusionRects(
                    Collections.singletonList(new Rect(0, 0, safeW, safeH)));
        } else {
            decor.setSystemGestureExclusionRects(Collections.<Rect>emptyList());
        }
    }

    @SuppressWarnings("deprecation")
    private void applySystemBarsImmersive() {
        Window w = getWindow();
        if (w == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = w.getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                if (!collapsedToCapsule) {
                    controller.setSystemBarsBehavior(
                            WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                }
            }
        } else {
            View decor = w.getDecorView();
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @SuppressWarnings("deprecation")
    int resolveCurrentDisplayId() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Display d = getDisplay();
                if (d != null) return d.getDisplayId();
            }
            WindowManager wm = getWindowManager();
            Display d = wm == null ? null : wm.getDefaultDisplay();
            return d == null ? -1 : d.getDisplayId();
        } catch (RuntimeException ignored) {
            return -1;
        }
    }

    private boolean isPrimaryDisplayInteractive() {
        if (displayManager == null) return false;
        Display def = displayManager.getDisplay(Display.DEFAULT_DISPLAY);
        return def != null && XiaomiRearScreenModel.isRearDisplayStateInteractive(def.getState());
    }

    private void registerWatcherIfNeeded() {
        if (!listenerRegistered && displayManager != null) {
            listenerRegistered = true;
            displayManager.registerDisplayListener(rearDisplayWatcher, mainHandler);
        }
    }

    private void unregisterWatcherIfNeeded() {
        if (listenerRegistered) {
            listenerRegistered = false;
            try {
                if (displayManager != null) {
                    displayManager.unregisterDisplayListener(rearDisplayWatcher);
                }
            } catch (RuntimeException ignored) {
            }
        }
    }

    void finishSilently() {
        mainHandler.removeCallbacks(migrationPollRunnable);
        mainHandler.removeCallbacks(releaseTransientFocusRunnable);
        transientFocusAssertionActive = false;
        unregisterWatcherIfNeeded();
        try {
            if (!isFinishing()) {
                finishAndRemoveTask();
                overridePendingTransition(0, 0);
            }
        } catch (RuntimeException fallback) {
            try {
                finish();
                overridePendingTransition(0, 0);
            } catch (RuntimeException ignored) {
            }
        }
    }

    @Override
    protected void onDestroy() {
        hostResumed = false;
        mainHandler.removeCallbacks(migrationPollRunnable);
        mainHandler.removeCallbacks(releaseTransientFocusRunnable);
        unregisterWatcherIfNeeded();
        if (owner != null) {
            owner.onHostDetached(this);
        }
        super.onDestroy();
    }
}
