package com.otrong.carcontrol.phone;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Non-exported, one-shot alarms only. No intent extras can trigger an action. */
public final class TripReceiver extends BroadcastReceiver {
    static final String CHECK = BuildConfig.APPLICATION_ID + ".TRIP_REVIEW";
    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !(context.getApplicationContext() instanceof GarageApp app) || app.trip == null) return;
        if (CHECK.equals(intent.getAction())) app.trip.journey.review();
        else if (Intent.ACTION_PACKAGE_REPLACED.equals(intent.getAction()) && intent.getData() != null
                && !app.needsBrandSelection() && app.brand.packageName.equals(intent.getData().getSchemeSpecificPart()))
            app.trip.packageCheck();
    }
}
