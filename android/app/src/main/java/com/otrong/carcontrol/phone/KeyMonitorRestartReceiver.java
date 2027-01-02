package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

/** Restores an owner-enabled Bluetooth key monitor or wearable service after reboot, upgrade, or Bluetooth recovery. */
public final class KeyMonitorRestartReceiver extends BroadcastReceiver {
    private static Boolean lastEnabledState;

    static boolean shouldEnable(boolean wearServiceEnabled, boolean keyMonitoringWanted,
                                boolean needsNotificationListener) {
        return wearServiceEnabled || keyMonitoringWanted || needsNotificationListener;
    }

    static void syncEnabled(Context context, boolean enable) {
        if (context == null || (lastEnabledState != null && lastEnabledState == enable)) return;
        ComponentName component = new ComponentName(context, KeyMonitorRestartReceiver.class);
        int desired = enable ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        try {
            PackageManager pm = context.getPackageManager();
            int current = pm.getComponentEnabledSetting(component);
            boolean effectivelyEnabled = current == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    || current == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
            if (effectivelyEnabled != enable) {
                pm.setComponentEnabledSetting(component, desired, PackageManager.DONT_KILL_APP);
            }
            lastEnabledState = enable;
        } catch (RuntimeException ignored) {
        }
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)
                && intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR) != BluetoothAdapter.STATE_ON) {
            return;
        }
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || Intent.ACTION_USER_UNLOCKED.equals(action)
                || BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)
                || BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
            CarKeyConnections.invalidateCache();
            GarageApp app = (GarageApp) context.getApplicationContext();
            if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
                BluetoothDevice connectedDevice = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                app.onBluetoothAclConnectedForKeyStandby(connectedDevice);
            }
            app.tryResumeKeyMonitoring();
            app.tryResumeWearCommunication();
            MiHomeNotificationListener.recoverIfNeeded(app);
        }
    }
}
