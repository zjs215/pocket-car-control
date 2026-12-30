package com.otrong.carcontrol.phone;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

import java.util.Map;

/** Independent of key monitoring and wearable services. Only enabled while a timer is pending. */
public final class ParkingAlarmRecovery extends BroadcastReceiver {
    private static Map<String, Long> pending(Context context) {
        return ParkingCard.upcoming(ParkingCard.prefs(context).getAll(), System.currentTimeMillis());
    }

    static void syncEnabled(Context context) {
        setEnabled(context, !pending(context).isEmpty());
    }

    private static void setEnabled(Context context, boolean enable) {
        ComponentName receiver = new ComponentName(context, ParkingAlarmRecovery.class);
        PackageManager pm = context.getPackageManager();
        try {
            boolean current = pm.getComponentEnabledSetting(receiver) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
            if (current == enable) return;
            pm.setComponentEnabledSetting(receiver, enable ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    : PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        } catch (RuntimeException ignored) {
            // A restricted package manager must not prevent an ordinary timer or saving the spot.
        }
    }

    /** Repair earlier versions' timers on launch or when notification access has just returned. */
    static boolean blockedOnResume(GarageApp app, boolean repair) {
        Map<String, Long> deadlines = pending(app);
        if (deadlines.isEmpty()) return false;
        if (!ParkingReminder.notificationsEnabled(app)) return true;
        if (repair) restore(app, deadlines);
        return false;
    }

    private static void restore(GarageApp app, Map<String, Long> deadlines) {
        boolean scheduled = false;
        for (var entry : deadlines.entrySet()) {
            String owner = entry.getKey();
            if (app.vehicleProfiles().getVehicle(owner) == null) continue;
            scheduled |= ParkingReminder.setAlarm(app, owner, entry.getValue());
        }
        setEnabled(app, scheduled);
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) {
            restore((GarageApp) context.getApplicationContext(), pending(context));
        }
    }
}
