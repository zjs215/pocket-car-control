package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.Intent;

/** Test APK only. Reports its own display and finishes. Never accesses a vehicle application. */
public final class JumpFixtureActivity extends Activity {
    @Override protected void onResume() {
        super.onResume();
        sendBroadcast(new Intent("com.otrong.carcontrol.phone.JUMP_FIXTURE")
                .setPackage("com.otrong.carcontrol.phone")
                .putExtra("run", getIntent().getStringExtra("run"))
                .putExtra("display", getWindowManager().getDefaultDisplay().getDisplayId()));
        finish();
    }
}
