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

    int displayId() {
        Display display = getWindowManager().getDefaultDisplay();
        return display == null || !display.isValid() || display.getState() != Display.STATE_ON
                ? -1 : display.getDisplayId();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (state != null || displayId() <= 0) { finish(); return; }
        nonce = getIntent().getStringExtra("run");
        ActionRouter router = ((GarageApp) getApplication()).actions;
        if (router == null) { finish(); return; }
        owner = router.jump;
        owner.attached(this, nonce, displayId());
        if (isFinishing()) return;
        content = new FrameLayout(this);
        setContentView(content);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (content != null) content.postOnAnimation(() -> content.postOnAnimation(() -> {
            if (canLaunch()) owner.visible(this, nonce, displayId());
        }));
    }

    boolean canLaunch() {
        return resumed && !isFinishing() && !isDestroyed() && content != null
                && content.isAttachedToWindow() && content.isShown() && content.getWindowVisibility() == android.view.View.VISIBLE
                && content.getWidth() > 0 && displayId() > 0;
    }

    @Override protected void onPause() { resumed = false; super.onPause(); }
    @Override protected void onDestroy() {
        if (owner != null) owner.detached(this);
        super.onDestroy();
    }
}
