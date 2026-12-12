package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;

import com.otrong.carcontrol.phone.GalaxyProximityPolicy.Band;

final class GalaxyLiveIsland {
    static final String OPEN = "com.otrong.carcontrol.phone.OPEN_GALAXY_KEY";
    static final int ID = 70570;
    private static final String CHANNEL = "galaxy_key_live";
    private Band previous;

    static int percent(int dbm) {
        return Math.round((Math.min(-66, Math.max(-100, dbm)) + 100) * 100f / 34);
    }

    String transition(Band band) {
        if (previous == band) return null;
        Band from = previous;
        previous = band;
        return switch (band) {
            case NEAR -> "已靠近";
            case MIDDLE -> "缓冲区";
            case FAR -> from == null ? "待命" : "离车中";
        };
    }

    void clear(Context context) {
        if (previous == null) return;
        previous = null;
        cancel(context);
    }

    static void cancel(Context context) {
        try {
            context.getSystemService(NotificationManager.class).cancel(ID);
        } catch (RuntimeException ignored) {
            // The notification also has a system timeout.
        }
    }

    @SuppressLint("MissingPermission")
    void update(Context context, Band band, int dbm, String body) {
        if (Build.VERSION.SDK_INT < 36) return;
        String status = transition(band);
        if (status == null) return;
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (!manager.areNotificationsEnabled()) return;
            NotificationChannel channel = new NotificationChannel(CHANNEL, "银河钥匙实况通知",
                    NotificationManager.IMPORTANCE_DEFAULT);
            channel.setSound(null, null);
            manager.createNotificationChannel(channel);
            int progress = percent(dbm);
            try {
                // API 36.0 lacks the named 36.1 builder setter. Older systems ignore the extra.
                Bundle extras = new Bundle();
                extras.putBoolean("android.requestPromotedOngoing", true);
                Notification.ProgressStyle style = new Notification.ProgressStyle()
                        .setProgressStartIcon(Icon.createWithResource(context, R.drawable.ic_key_bluetooth))
                        .setProgressEndIcon(Icon.createWithResource(context, R.drawable.ic_key_lock))
                        .setProgress(progress);
                manager.notify(ID, base(context, status, body).addExtras(extras)
                        .setShortCriticalText(status).setStyle(style).build());
            } catch (RuntimeException | LinkageError unsupported) {
                manager.notify(ID, base(context, status, body).setProgress(100, progress, false).build());
            }
        } catch (RuntimeException ignored) {
            // Notification restrictions must not interrupt key monitoring.
        }
    }

    private Notification.Builder base(Context context, String status, String body) {
        Intent open = new Intent(context, MainActivity.class).setAction(OPEN)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_key_bluetooth)
                .setContentTitle("银河蓝牙钥匙 · " + status).setContentText(body)
                .setContentIntent(PendingIntent.getActivity(context, ID, open, PendingIntent.FLAG_IMMUTABLE))
                .setVisibility(Notification.VISIBILITY_PRIVATE).setShowWhen(false)
                .setOngoing(true).setTimeoutAfter(5000);
    }
}
