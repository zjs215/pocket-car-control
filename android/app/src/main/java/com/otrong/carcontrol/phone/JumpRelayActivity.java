package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.os.Bundle;
import android.view.Display;
import android.view.WindowManager;
import android.widget.FrameLayout;

/** Empty, private, one-shot surface. No command, vehicle ID or widget is accepted from the intent. */
public final class JumpRelayActivity extends Activity {
    private ShizukuJump owner;
    private String nonce;
    private FrameLayout content;
    private boolean resumed;
    private final Runnable recheck = this::checkFrame;
    private final Runnable firstFrame = () -> content.postOnAnimation(recheck);

    private void checkFrame() {
        if (!resumed || isFinishing() || isDestroyed()
                || !owner.preparing(this, JumpPreparation.Stage.DRAWING)) return;
        if (canLaunch()) {
            owner.visible(this, nonce, displayId());
        } else {
            // A new display can take more than two frames to attach or lay out.
            content.postOnAnimationDelayed(recheck, 50);
        }
    }

    int displayId() {
        Display display = getWindowManager().getDefaultDisplay();
        return display == null || !display.isValid() || display.getState() != Display.STATE_ON
                ? -1 : display.getDisplayId();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        nonce = getIntent().getStringExtra("run");
        ActionRouter router = ((GarageApp) getApplication()).actions;
        if (router == null) { finish(); return; }
        owner = router.jump;
        owner.attached(this, nonce, displayId(), state != null);
        if (isFinishing()) return;
        // Reassert the manifest flag only on the verified relay. Never wake or dismiss the main lock screen.
        setShowWhenLocked(true);
        content = new FrameLayout(this);
        setContentView(content);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (content != null && owner.preparing(this, JumpPreparation.Stage.RESUMED)) {
            content.postOnAnimation(firstFrame);
        }
    }

    boolean canLaunch() {
        return resumed && !isFinishing() && !isDestroyed() && content != null
                && content.isAttachedToWindow() && content.isShown() && content.getWindowVisibility() == android.view.View.VISIBLE
                && content.getWidth() > 0 && content.getHeight() > 0 && displayId() > 0;
    }

    @Override protected void onPause() {
        resumed = false;
        if (content != null) {
            content.removeCallbacks(firstFrame);
            content.removeCallbacks(recheck);
        }
        super.onPause();
    }
    @Override protected void onDestroy() {
        if (owner != null) owner.detached(this);
        super.onDestroy();
    }
}
