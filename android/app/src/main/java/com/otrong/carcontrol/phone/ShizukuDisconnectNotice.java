package com.otrong.carcontrol.phone;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;

import rikka.shizuku.Shizuku;

/** Application lifetime, independent of the short-lived jump and network user services. */
final class ShizukuDisconnectNotice {
    private static final int ID = 7486;
    private static final String CHANNEL = "shizuku_disconnect";
    private final GarageApp app;
    private final Handler main;
    private final ShizukuConnectionState state = new ShizukuConnectionState();
    private boolean watching;
    private final Shizuku.OnBinderReceivedListener connected = this::changed;
    private final Shizuku.OnBinderDeadListener disconnected = this::changed;
    private final Runnable confirm = this::confirmDisconnect;

    ShizukuDisconnectNotice(GarageApp app, Handler main) {
        this.app = app;
        this.main = main;
        clear();
    }

    void watch(boolean enabled) {
        if (watching == enabled) return;
        watching = enabled;
        if (enabled) {
            Shizuku.addBinderReceivedListener(connected);
            Shizuku.addBinderDeadListener(disconnected);
        } else {
            Shizuku.removeBinderReceivedListener(connected);
            Shizuku.removeBinderDeadListener(disconnected);
        }
        changed();
    }

    private void changed() {
        // Both Shizuku callbacks use the main thread. Recheck queued events after rapid restarts.
        apply(state.update(watching, watching && Shizuku.pingBinder()));
    }

    private void confirmDisconnect() {
        apply(state.confirm(watching, watching && Shizuku.pingBinder()));
    }

    private void apply(ShizukuConnectionState.Action action) {
        switch (action) {
            case WAIT -> main.postDelayed(confirm, 5000);
            case CLEAR -> clear();
            case NOTIFY -> show();
            case NONE -> { }
        }
    }

    private void clear() {
        main.removeCallbacks(confirm);
        try {
            app.getSystemService(NotificationManager.class).cancel(ID);
        } catch (RuntimeException ignored) { /* Notifications are optional. */ }
    }

    private void show() {
        if (Build.VERSION.SDK_INT >= 33 && app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return;
        try {
            NotificationManager manager = app.getSystemService(NotificationManager.class);
            if (!manager.areNotificationsEnabled()) return;
            manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Shizuku 掉线提醒",
                    NotificationManager.IMPORTANCE_DEFAULT));
            Intent open = app.getPackageManager().getLaunchIntentForPackage(ShizukuJump.MANAGER);
            if (open == null) open = new Intent(app, MainActivity.class);
            PendingIntent click = PendingIntent.getActivity(app, ID, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            String body = "依赖 Shizuku 的增强功能暂不可用，请重新启动 Shizuku 服务。";
            manager.notify(ID, new Notification.Builder(app, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle("Shizuku 服务已断开").setContentText(body)
                    .setStyle(new Notification.BigTextStyle().bigText(body))
                    .setContentIntent(click).setAutoCancel(true).setOnlyAlertOnce(true).build());
        } catch (RuntimeException ignored) { /* Service or permission may disappear during delivery. */ }
    }
}
