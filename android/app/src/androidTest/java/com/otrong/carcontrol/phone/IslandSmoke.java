package com.otrong.carcontrol.phone;

import android.app.Instrumentation;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.provider.Settings;

import com.otrong.carcontrol.phone.GalaxyProximityPolicy.Band;

/** Tests notification rendering and intent identity only. Never sends a vehicle command. */
final class IslandSmoke {
    private static Notification active(NotificationManager manager) {
        for (var item : manager.getActiveNotifications()) {
            if (item.getId() == GalaxyLiveIsland.ID) return item.getNotification();
        }
        return null;
    }

    @android.annotation.TargetApi(31)
    private static PendingIntent check(Notification notification, int index, String label) {
        var action = notification.actions[index];
        if (!label.contentEquals(action.title) || !action.isAuthenticationRequired()
                || !action.actionIntent.isImmutable() || !action.actionIntent.isService()) {
            throw new AssertionError(label);
        }
        return action.actionIntent;
    }

    @android.annotation.TargetApi(36)
    static String live(Instrumentation runner) throws Exception {
        var context = runner.getTargetContext();
        var manager = context.getSystemService(NotificationManager.class);
        if (Settings.canDrawOverlays(context)) throw new AssertionError("disable overlay first");
        var island = new GalaxyLiveIsland();
        try {
            island.update(context, Band.NEAR, -67, "广播信号 · -67 dBm", "", true, 1);
            Thread.sleep(6200);
            var n = active(manager);
            if (n == null || n.contentIntent == null || n.actions == null || n.actions.length != 2
                    || (n.flags & Notification.FLAG_ONGOING_EVENT) == 0
                    || !n.extras.getBoolean("android.requestPromotedOngoing")
                    || !n.hasPromotableCharacteristics()) throw new AssertionError("live notification " + n);
            var lock = check(n, 0, "上锁");
            var unlock = check(n, 1, "解锁");
            if (lock.equals(unlock)) throw new AssertionError("same intent");
            island.update(context, Band.MIDDLE, -83, "广播信号 · -83 dBm", "", true, 1);
            Thread.sleep(600);
            n = active(manager);
            if (n == null || n.actions != null && n.actions.length != 0) throw new AssertionError("buffer");
            island.update(context, null, 0, "蓝牙已连接 · 等待测距", "", true, 1);
            Thread.sleep(600);
            n = active(manager);
            if (n == null || n.actions != null && n.actions.length != 0) throw new AssertionError("stale");
            island.update(context, Band.NEAR, -66, "广播信号 · -66 dBm", "", true, 1);
            Thread.sleep(600);
            if (check(active(manager), 1, "解锁").equals(unlock)) throw new AssertionError("reused token");
            island.update(context, Band.NEAR, -66, "广播信号 · -66 dBm", "", false, 1);
            Thread.sleep(600);
            n = active(manager);
            if (n == null || n.actions != null && n.actions.length != 0) throw new AssertionError("card mismatch");
            island.clear(context);
            Thread.sleep(500);
            if (active(manager) != null) throw new AssertionError("cancel");
            return "PASS ongoing live notification, authenticated distinct buttons, stale signal, reentry and cancel";
        } finally {
            island.clear(context);
        }
    }
}
