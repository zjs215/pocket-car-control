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

    private static PendingIntent close(Notification n, int count) {
        if (n == null || n.actions == null || n.actions.length != count) throw new AssertionError("actions");
        if (count == 3) {
            check(n, 2, "洗车");
            if (n.deleteIntent == null) throw new AssertionError("no system dismiss");
            return n.deleteIntent;
        }
        var action = n.actions[count - 1];
        if (!"× 本轮不再显示".contentEquals(action.title) || !action.actionIntent.isImmutable()
                || !action.actionIntent.isService()) throw new AssertionError("dismiss");
        return action.actionIntent;
    }

    @android.annotation.TargetApi(36)
    static String live(Instrumentation runner) throws Exception {
        var context = runner.getTargetContext();
        var manager = context.getSystemService(NotificationManager.class);
        if (Settings.canDrawOverlays(context)) throw new AssertionError("disable overlay first");
        var open = GalaxyLiveIsland.openKeyPanel(context, 5);
        if (!open.isActivity() || !open.isImmutable()) throw new AssertionError("monitor tap");
        var island = new GalaxyLiveIsland();
        try {
            island.update(context, Band.NEAR, -67, "广播信号 · -67 dBm", "", true, 1);
            Thread.sleep(6200);
            var n = active(manager);
            if (n == null || n.contentIntent == null || n.actions == null || n.actions.length != 3
                    || (n.flags & Notification.FLAG_ONGOING_EVENT) == 0
                    || !n.extras.getBoolean("android.requestPromotedOngoing")
                    || !n.hasPromotableCharacteristics()) throw new AssertionError("live notification " + n);
            var dismiss = close(n, 3);
            var lock = check(n, 0, "上锁");
            var unlock = check(n, 1, "解锁");
            if (lock.equals(unlock)) throw new AssertionError("same intent");
            island.update(context, Band.MIDDLE, -83, "广播信号 · -83 dBm", "", true, 1);
            Thread.sleep(600);
            n = active(manager);
            if (!dismiss.equals(close(n, 1))) throw new AssertionError("buffer");
            island.update(context, null, 0, "蓝牙已连接 · 等待测距", "", true, 1);
            Thread.sleep(600);
            n = active(manager);
            if (!dismiss.equals(close(n, 1))) throw new AssertionError("stale");
            island.update(context, Band.NEAR, -66, "广播信号 · -66 dBm", "", true, 1);
            Thread.sleep(600);
            if (check(active(manager), 1, "解锁").equals(unlock)) throw new AssertionError("reused token");
            island.update(context, Band.NEAR, -66, "广播信号 · -66 dBm", "", false, 1);
            Thread.sleep(600);
            n = active(manager);
            if (!dismiss.equals(close(n, 1))) throw new AssertionError("card mismatch");
            var closeIntent = island.dismissIntent(context);
            if (island.dismiss(context, closeIntent, 2) || !island.dismiss(context, closeIntent, 1)
                    || island.dismiss(context, closeIntent, 1)) throw new AssertionError("dismiss session or replay");
            Thread.sleep(500);
            if (active(manager) != null) throw new AssertionError("cancel");
            island.update(context, Band.NEAR, -66, "广播信号 · -66 dBm", "", true, 1);
            Thread.sleep(500);
            if (island.dismiss(context, closeIntent, 1) || dismiss.equals(close(active(manager), 3))) throw new AssertionError("old dismiss intent");
            var start = island.washIntent(context);
            if (island.consumeWash(start, 2, 0) || !island.consumeWash(start, 1, 0)
                    || island.consumeWash(start, 1, 0)) throw new AssertionError("wash session or replay");
            long end = GalaxyWashMode.deadline(30, System.currentTimeMillis());
            island.update(context, Band.NEAR, -65, "自动解闭锁已暂停", "", true, 1, end);
            Thread.sleep(800);
            n = active(manager);
            check(n, 0, "上锁");
            check(n, 1, "解锁");
            check(n, 2, "恢复");
            if (n.when != end || !n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
                    || !n.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN)) throw new AssertionError("countdown");
            island.update(context, null, 0, "自动解闭锁已暂停", "", false, 1, end);
            Thread.sleep(800);
            n = active(manager);
            if (n == null || n.actions.length != 1) throw new AssertionError("lost signal");
            check(n, 0, "恢复");
            var restore = island.washIntent(context);
            if (island.consumeWash(restore, 1, 0) || !island.consumeWash(restore, 1, end)
                    || island.consumeWash(restore, 1, end)) throw new AssertionError("stale restore");
            var prefs = context.getSharedPreferences("washSmoke", 0);
            prefs.edit().clear().apply();
            var wash = new GalaxyWashMode(prefs);
            if (wash.minutes() != 30) throw new AssertionError("default");
            wash.start();
            long until = wash.state();
            wash = new GalaxyWashMode(prefs);
            if (!wash.active() || wash.state() != until) throw new AssertionError("restore pause");
            wash.resume();
            if (wash.active() || !wash.blocked()) throw new AssertionError("exit guard");
            wash.departed();
            if (wash.blocked()) throw new AssertionError("departure");
            wash.select(0);
            wash.start();
            if (wash.state() != GalaxyWashMode.MANUAL) throw new AssertionError("manual");
            prefs.edit().clear().apply();
            return "PASS live notification, authenticated controls, wash timer, signal loss, persistence, restore and replay";
        } finally {
            island.clear(context);
        }
    }
}
