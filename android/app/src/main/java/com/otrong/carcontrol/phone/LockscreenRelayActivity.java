package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/**
 * Minimal translucent relay and post-unlock direct confirmation Activity used for
 * {@code foregroundLaunch} vehicle commands triggered while the phone keyguard is locked, plus an
 * isolated {@code EXTRA_DRY_RUN} 15-second lockscreen self-test mode that never touches
 * {@link ActionRouter} or {@link GalaxyWidgets}.
 *
 * <p>Also handles direct {@link PendingIntent#getActivity} notification taps ({@code MODE_RELAY_UNLOCK}
 * and {@code MODE_CONFIRM_POST_UNLOCK}) bound to a one-time {@code slotId}, completely avoiding
 * Android 12+ notification broadcast trampolines when launching the official vehicle app.
 */
public final class LockscreenRelayActivity extends Activity {
    static final String EXTRA_RELAY_MODE = "com.otrong.carcontrol.phone.RELAY_MODE";
    static final String EXTRA_SLOT_ID = LockedActionQueue.EXTRA_SLOT_ID;
    static final String EXTRA_EXPLICIT_NOTICE_TAP = "com.otrong.carcontrol.phone.EXPLICIT_NOTICE_TAP";
    static final String MODE_RELAY_UNLOCK = "relay_unlock";
    static final String MODE_CONFIRM_POST_UNLOCK = "confirm_post_unlock";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean settled;
    private boolean dryRun;
    private long dryRunSessionId;
    private String relayMode = MODE_RELAY_UNLOCK;
    private long targetSlotId;
    private boolean explicitNoticeTap;

    private final Runnable timeoutTask = () -> {
        if (!settled && !isFinishing() && !isDestroyed()) {
            settled = true;
            if (dryRun) {
                LockscreenExpectationAndSelfTest.onDryRunRelayCancelledOrTimeout(dryRunSessionId);
            } else {
                GarageApp app = (GarageApp) getApplication();
                if (app.actions != null) {
                    app.actions.onLockscreenRelayTimeout(targetSlotId);
                }
            }
            finish();
            overridePendingTransition(0, 0);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent incoming = getIntent();
        dryRun = incoming != null && incoming.getBooleanExtra(LockscreenExpectationAndSelfTest.EXTRA_DRY_RUN, false);
        dryRunSessionId = incoming == null
                ? 0L : incoming.getLongExtra(LockscreenExpectationAndSelfTest.EXTRA_DRY_RUN_SESSION_ID, 0L);
        if (incoming != null) {
            String rawMode = incoming.getStringExtra(EXTRA_RELAY_MODE);
            if (rawMode != null && !rawMode.isEmpty()) {
                relayMode = rawMode;
            }
            targetSlotId = incoming.getLongExtra(EXTRA_SLOT_ID, 0L);
            explicitNoticeTap = incoming.getBooleanExtra(EXTRA_EXPLICIT_NOTICE_TAP, false);
        }

        setShowWhenLocked(true);
        setTurnScreenOn(true);

        if (dryRun) {
            LockscreenExpectationAndSelfTest.onDryRunRelayCreated(dryRunSessionId);
        }

        handler.postDelayed(timeoutTask, ForegroundLaunchPolicy.RELAY_TIMEOUT_MS);

        GarageApp app = (GarageApp) getApplication();
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km == null || (!km.isKeyguardLocked() && !km.isDeviceLocked())) {
            completeUnlocked(app);
            return;
        }
        km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
            @Override
            public void onDismissSucceeded() {
                completeUnlocked(app);
            }

            @Override
            public void onDismissCancelled() {
                // Android also reports this when the system hides its credential prompt.
                completeUserCancelled(app, "系统解锁流程已取消");
            }

            @Override
            public void onDismissError() {
                completeSystemBlocked(app, "系统暂不允许自动拉起解锁界面");
            }
        });
    }

    private void completeUnlocked(GarageApp app) {
        if (settled || isFinishing() || isDestroyed()) return;
        settled = true;
        handler.removeCallbacks(timeoutTask);
        if (dryRun) {
            // Physical redline: Dry-Run self-test NEVER invokes ActionRouter or GalaxyWidgets.
            LockscreenExpectationAndSelfTest.onDryRunRelayUnlocked(dryRunSessionId);
            finish();
            overridePendingTransition(0, 0);
            return;
        }
        boolean deferFinish = false;
        try {
            if (app.actions != null) {
                if (MODE_CONFIRM_POST_UNLOCK.equals(relayMode)) {
                    deferFinish = app.actions.onUserConfirmedQueuedAction(this, targetSlotId);
                } else {
                    deferFinish = app.actions.onLockscreenRelayUnlocked(this, targetSlotId, explicitNoticeTap);
                }
            }
        } finally {
            if (deferFinish) {
                handler.postDelayed(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        finish();
                        overridePendingTransition(0, 0);
                    }
                }, ForegroundLaunchPolicy.POST_CLICK_LAUNCH_DELAY_MS + 1_000L);
            } else {
                finish();
                overridePendingTransition(0, 0);
            }
        }
    }

    private void completeUserCancelled(GarageApp app, String reason) {
        if (settled || isFinishing() || isDestroyed()) return;
        settled = true;
        handler.removeCallbacks(timeoutTask);
        if (dryRun) {
            LockscreenExpectationAndSelfTest.onDryRunRelayCancelledOrTimeout(dryRunSessionId);
            finish();
            overridePendingTransition(0, 0);
            return;
        }
        if (app.actions != null) {
            app.actions.onLockscreenRelayUserCancelled(targetSlotId, reason);
        }
        finish();
        overridePendingTransition(0, 0);
    }

    private void completeSystemBlocked(GarageApp app, String reason) {
        if (settled || isFinishing() || isDestroyed()) return;
        settled = true;
        handler.removeCallbacks(timeoutTask);
        if (dryRun) {
            LockscreenExpectationAndSelfTest.onDryRunRelayCancelledOrTimeout(dryRunSessionId);
            finish();
            overridePendingTransition(0, 0);
            return;
        }
        if (app.actions != null) {
            app.actions.onLockscreenRelaySystemBlocked(targetSlotId, reason);
        }
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
