package com.otrong.carcontrol.phone;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;

public final class ParkingReminder extends BroadcastReceiver {
    private static final String CHANNEL = "parking";
    private static final int ID = 4280;

    private static Intent identified(Context context, Class<?> type, String owner) {
        return new Intent(context, type).setData(new Uri.Builder().scheme("parking").authority("local")
                .appendPath(owner).build()).putExtra("owner", owner);
    }

    static boolean notificationsEnabled(Context context) {
        return notificationsEnabled(context.getSystemService(NotificationManager.class));
    }

    private static boolean notificationsEnabled(NotificationManager manager) {
        if (manager == null || !manager.areNotificationsEnabled()) return false;
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    private static boolean prepareChannel(NotificationManager manager) {
        if (manager == null) return false;
        manager.createNotificationChannel(new NotificationChannel(
                CHANNEL, "停车记忆卡", NotificationManager.IMPORTANCE_DEFAULT));
        return notificationsEnabled(manager);
    }

    static Intent notificationSettings(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        boolean channelOnly = manager != null && manager.areNotificationsEnabled()
                && manager.getNotificationChannel(CHANNEL) != null;
        Intent settings = new Intent(channelOnly
                ? Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS : Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        if (channelOnly) settings.putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL);
        return settings.putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName());
    }

    static boolean schedule(Context context, String owner, long at) {
        NotificationManager notices = context.getSystemService(NotificationManager.class);
        if (notices != null) {
            notices.cancel(owner, ID);
            notices.cancel(owner, ID + 1);
        }
        return setAlarm(context, owner, at);
    }

    /** Reusing the per-vehicle PendingIntent replaces the previous alarm without clearing notifications. */
    static boolean setAlarm(Context context, String owner, long at) {
        try {
            AlarmManager manager = context.getSystemService(AlarmManager.class);
            if (manager == null) return at <= 0;
            PendingIntent alarm = PendingIntent.getBroadcast(context, ID,
                    identified(context, ParkingReminder.class, owner).putExtra("at", at),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            if (at <= 0 || !prepareChannel(context.getSystemService(NotificationManager.class))) {
                manager.cancel(alarm);
                return at <= 0;
            }
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm);
        } catch (RuntimeException unavailable) {
            return false;
        }
        return true;
    }

    static void offer(GarageApp app) {
        String owner = app.activeVehicleId();
        if (owner.isEmpty() || !ParkingCard.prefs(app).getBoolean("offer." + owner, false)) return;
        notifyUser(app, owner, "要记下车位吗？", "车载蓝牙已断开，点此拍照或填写。", true);
    }

    @Override public void onReceive(Context context, Intent intent) {
        String owner = intent.getStringExtra("owner");
        ParkingCard card = ParkingCard.read(context, owner);
        long now = System.currentTimeMillis();
        ParkingAlarmRecovery.syncEnabled(context);
        if (!isDue(card, intent.getLongExtra("at", 0), now)) return;
        notifyUser(context, owner, "停车计时提醒", "已停车 " + card.elapsed(now) + "，请留意停车时间。", false);
    }

    static boolean isDue(ParkingCard card, long scheduledAt, long now) {
        return card != null && card.hasReminder() && card.remindAt() == scheduledAt
                && now >= scheduledAt && now - scheduledAt <= 3_600_000L;
    }

    private static void notifyUser(Context context, String owner, String title, String message, boolean offer) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (!prepareChannel(nm)) return;
        PendingIntent open = PendingIntent.getActivity(context, ID, identified(context, ParkingActivity.class, owner),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification notice = new Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_garage)
                .setContentTitle(title).setContentText(message)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(GalaxyLiveIsland.buildLockscreenPublicSummary(
                        context, CHANNEL, R.drawable.ic_garage,
                        title, offer ? "解锁手机记录停车位置与计时" : "解锁手机查看停车计时详情", open))
                .setAutoCancel(true).setContentIntent(open).setTimeoutAfter(offer ? 300000L : 3600000L).build();
        try {
            nm.notify(owner, offer ? ID + 1 : ID, notice);
        } catch (SecurityException ignored) {
            // The notification permission may have been revoked after the check.
        }
    }
}
