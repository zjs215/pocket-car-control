package com.otrong.carcontrol.phone;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Explicit, non-exported broadcast receiver handling interactive button taps and notification
 * dismissals from Xiaomi 17 Pro / 18 Pro native rear-screen cards ({@code miui.rear.rv}).
 */
public final class XiaomiRearActionReceiver extends BroadcastReceiver {

    static final String ACTION_SLOT_0 = "com.otrong.carcontrol.phone.XIAOMI_REAR_SLOT_0";
    static final String ACTION_SLOT_1 = "com.otrong.carcontrol.phone.XIAOMI_REAR_SLOT_1";
    static final String ACTION_SLOT_2 = "com.otrong.carcontrol.phone.XIAOMI_REAR_SLOT_2";
    static final String ACTION_SLOT_3 = "com.otrong.carcontrol.phone.XIAOMI_REAR_SLOT_3";
    static final String ACTION_REFRESH = "com.otrong.carcontrol.phone.XIAOMI_REAR_REFRESH";
    static final String ACTION_SWITCH_VEHICLE = "com.otrong.carcontrol.phone.XIAOMI_REAR_SWITCH_VEHICLE";
    static final String ACTION_CYCLE_ENV = "com.otrong.carcontrol.phone.XIAOMI_REAR_CYCLE_ENV";
    static final String ACTION_DISMISSED = "com.otrong.carcontrol.phone.XIAOMI_REAR_DISMISSED";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        Context appCtx = context.getApplicationContext();
        if (!(appCtx instanceof GarageApp app)) return;
        XiaomiRearCardController controller = app.xiaomiRearCard();
        if (controller != null) {
            controller.handleBroadcastIntent(intent);
        }
    }
}
