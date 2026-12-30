package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

/**
 * Zero-polling manifest broadcast receiver activated only when the user enables at least one
 * smart departure alert (unlocked/ajar or low-battery unplugged). Listens for car audio
 * {@code ACTION_ACL_DISCONNECTED}/{@code ACTION_ACL_CONNECTED} events and one-shot delayed check alarms.
 */
public final class SmartVehicleAlertReceiver extends BroadcastReceiver {
    static final String ACTION_CHECK_DEPARTURE = "com.otrong.carcontrol.phone.ACTION_SMART_VEHICLE_ALERT_CHECK";
    private static Boolean lastEnabledState;

    static void syncEnabled(Context context, boolean enable) {
        if (context == null || (lastEnabledState != null && lastEnabledState == enable)) return;
        ComponentName component = new ComponentName(context, SmartVehicleAlertReceiver.class);
        int desired = enable ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        try {
            PackageManager pm = context.getPackageManager();
            int current = pm.getComponentEnabledSetting(component);
            boolean effectivelyEnabled = current == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
            if (effectivelyEnabled != enable) {
                pm.setComponentEnabledSetting(component, desired, PackageManager.DONT_KILL_APP);
            }
            lastEnabledState = enable;
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        Context appCtx = context.getApplicationContext();
        if (!(appCtx instanceof GarageApp app) || app.smartAlerts() == null) return;
        String action = intent.getAction();
        if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)) {
            BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            app.trip.journey.acl(device, false);
            app.smartAlerts().onBluetoothAclDisconnected(device);
        } else if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
            BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            app.trip.journey.acl(device, true);
            app.smartAlerts().onBluetoothAclConnected(device);
        } else if (ACTION_CHECK_DEPARTURE.equals(action)) {
            app.smartAlerts().onDepartureAlarmFired();
        }
    }
}
