package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/**
 * Minimal translucent relay Activity used for {@code foregroundLaunch} vehicle commands triggered
 * while the phone keyguard is locked, plus an isolated {@code EXTRA_DRY_RUN} 15-second lockscreen
 * self-test mode that never touches {@link ActionRouter} or {@link GalaxyWidgets}.
 *
 * <p>Uses modern {@link #setShowWhenLocked(boolean)} and {@link #setTurnScreenOn(boolean)} flags
 * together with {@link KeyguardManager#requestDismissKeyguard} so wearable Bluetooth Smart Lock
 * (0-step) or face/fingerprint unlock (1-step) can smoothly clear the keyguard and execute the
 * queued official widget control exactly once. Automatically finishes after
 * {@link ForegroundLaunchPolicy#RELAY_TIMEOUT_MS} so it can never linger on screen.
 */
public final class LockscreenRelayActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean settled;
    private boolean dryRun;
    private long dryRunSessionId;
    private final Runnable timeoutTask = () -> {
        if (!settled && !isFinishing() && !isDestroyed()) {
            settled = true;
            if (dryRun) {
                LockscreenExpectationAndSelfTest.onDryRunRelayCancelledOrTimeout(dryRunSessionId);
            } else {
                GarageApp app = (GarageApp) getApplication();
                if (app.actions != null) {
                    app.actions.onLockscreenRelayTimeout();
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
                completeCancelled(app, "未完成锁屏解锁");
            }

            @Override
            public void onDismissError() {
                completeCancelled(app, "系统暂不允许自动拉起解锁界面");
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
                deferFinish = app.actions.onLockscreenRelayUnlocked(this);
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

    private void completeCancelled(GarageApp app, String reason) {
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
            app.actions.onLockscreenRelayCancelled(reason);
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
