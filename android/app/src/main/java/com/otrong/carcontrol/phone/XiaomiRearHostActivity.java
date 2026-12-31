package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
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

/**
 * Translucent, zero-recents, token-guarded secondary rear-display cockpit host Activity carrying
 * {@code miui.rear.policy = 1} for Xiaomi 17 Pro / 18 Pro ({@link XiaomiRearEnhancementPolicy.CarrierMode#WINDOW_OVERLAY}).
 *
 * <p>Enforces strict main-screen isolation so the rear cockpit can never leak onto or hijack
 * {@link Display#DEFAULT_DISPLAY}:
 * <ul>
 *   <li>Rejects any launch lacking an active in-process nonce from {@link XiaomiRearOverlayController};</li>
 *   <li>If started on {@link Display#DEFAULT_DISPLAY} while the front screen is awake, finishes on frame 0;</li>
 *   <li>If started on a dark {@link Display#DEFAULT_DISPLAY} during lockscreen Shizuku stack migration,
 *       keeps alpha at {@code 0f} until {@code moveRootTaskToDisplay} places it on {@code targetRearDisplayId},
 *       or aborts within {@code 480ms} and triggers automatic {@code NATIVE_CARD} fallback;</li>
 *   <li>Immediately finishes and removes its task when the rear display enters {@code STATE_OFF / DOZE}.</li>
 * </ul>
 */
public final class XiaomiRearHostActivity extends Activity {

    static final String EXTRA_NONCE = "rear_host_nonce";
    static final String EXTRA_TARGET_DISPLAY_ID = "rear_target_display_id";

    private static final long MIGRATE_POLL_INTERVAL_MS = 35L;
    private static final long MIGRATE_DEADLINE_MS = 480L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private DisplayManager displayManager;
    private XiaomiRearOverlayController owner;
    private XiaomiRearOverlayController.RearDirectOverlayView hostView;
    private String activeNonce = "";
    private int targetDisplayId = -1;
    private long migrateDeadlineElapsedMs;
    private boolean settledOnRearDisplay;
    private boolean collapsedToCapsule;
    private boolean listenerRegistered;

    private final Runnable migrationPollRunnable = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            verifyOrCompleteRearPlacement();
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
                if (rear == null || !XiaomiRearScreenModel.isRearDisplayStateInteractive(rear.getState())) {
                    finishSilently();
                    return;
                }
            }
            if (!settledOnRearDisplay) {
                verifyOrCompleteRearPlacement();
            } else if (resolveCurrentDisplayId() == Display.DEFAULT_DISPLAY) {
                // Guard against ROM display-stack fallback pushing rear task onto main screen.
                finishSilently();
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
        collapsedToCapsule = false;
        hostView = owner.createHostOverlayView(this, this::toggleCollapsedCapsule);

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
        setIntent(intent);
        if (!bindIntentAndValidate(intent)) {
            finishSilently();
            return;
        }
        if (settledOnRearDisplay && resolveCurrentDisplayId() == targetDisplayId && hostView != null) {
            owner.onHostAttachedOnRearDisplay(this, hostView, targetDisplayId);
        } else {
            verifyOrCompleteRearPlacement();
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!settledOnRearDisplay) {
            verifyOrCompleteRearPlacement();
        } else if (resolveCurrentDisplayId() == Display.DEFAULT_DISPLAY) {
            finishSilently();
        } else {
            applyWindowBoundsForState(collapsedToCapsule);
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
        if (rear == null || !XiaomiRearScreenModel.isRearDisplayStateInteractive(rear.getState())) {
            finishSilently();
            return;
        }
        settledOnRearDisplay = true;
        applyWindowBoundsForState(collapsedToCapsule);
        if (hostView != null) {
            hostView.setAlpha(1f);
            hostView.invalidate();
        }
        if (owner != null) {
            owner.onHostAttachedOnRearDisplay(this, hostView, targetDisplayId);
        }
    }

    private void toggleCollapsedCapsule() {
        if (!settledOnRearDisplay || hostView == null) return;
        collapsedToCapsule = !collapsedToCapsule;
        hostView.setCollapsed(collapsedToCapsule);
        applyWindowBoundsForState(collapsedToCapsule);
    }

    @SuppressWarnings("deprecation")
    private void configureRearWindowChrome() {
        Window w = getWindow();
        if (w == null) return;
        w.setFormat(PixelFormat.TRANSLUCENT);
        w.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);
        WindowManager.LayoutParams lp = w.getAttributes();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        XiaomiRearOverlayController.applyMiuiExtraLockscreenFlag(lp);
        w.setAttributes(lp);
    }

    private void applyWindowBoundsForState(boolean collapsed) {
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
        if (collapsed) {
            lp.width = Math.max(96, Math.round(physH * 0.24f));
            lp.height = Math.max(52, Math.round(physH * 0.118f));
            lp.gravity = Gravity.TOP | Gravity.END;
            lp.x = Math.max(12, Math.round(physW * 0.022f));
            lp.y = Math.max(24, Math.round(physH * 0.145f));
            lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            lp.flags &= ~WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        } else {
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.MATCH_PARENT;
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = 0;
            lp.y = 0;
            lp.flags |= WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
            lp.flags &= ~(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        XiaomiRearOverlayController.applyMiuiExtraLockscreenFlag(lp);
        w.setAttributes(lp);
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
                controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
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
        mainHandler.removeCallbacks(migrationPollRunnable);
        unregisterWatcherIfNeeded();
        if (owner != null) {
            owner.onHostDetached(this);
        }
        super.onDestroy();
    }
}
