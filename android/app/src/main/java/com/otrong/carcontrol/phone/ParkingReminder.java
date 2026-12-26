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


public final class ParkingReminder extends BroadcastReceiver {
    private static final String CHANNEL = "parking";
    private static final int ID = 4280;

    private static Intent identified(Context context, Class<?> type, String owner) {
        return new Intent(context, type).setData(new Uri.Builder().scheme("parking").authority("local")
                .appendPath(owner).build()).putExtra("owner", owner);
    }

    static boolean schedule(Context context, String owner, long at) {
        PendingIntent alarm = PendingIntent.getBroadcast(context, ID,
                identified(context, ParkingReminder.class, owner).putExtra("at", at),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        context.getSystemService(NotificationManager.class).cancel(owner, ID);
        context.getSystemService(NotificationManager.class).cancel(owner, ID + 1);
        if (manager == null) return false;
        manager.cancel(alarm);
        if (at > 0) {
            if (!context.getSystemService(NotificationManager.class).areNotificationsEnabled()) return false;
            try {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm);
            } catch (RuntimeException unavailable) {
                return false;
            }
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
        if (card == null || card.remindAt() <= 0 || card.remindAt() != intent.getLongExtra("at", 0)
                || now < card.remindAt() || now - card.remindAt() > 3600000L) return;
        notifyUser(context, owner, "停车计时提醒", "已停车 " + card.elapsed(now) + "，请留意停车时间。", false);
    }

    private static void notifyUser(Context context, String owner, String title, String message, boolean offer) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null || !nm.areNotificationsEnabled()) return;
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "停车记忆卡", NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(context, ID, identified(context, ParkingActivity.class, owner),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification notice = new Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_garage)
                .setContentTitle(title).setContentText(message).setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true).setContentIntent(open).setTimeoutAfter(offer ? 300000L : 3600000L).build();
        try {
            nm.notify(owner, offer ? ID + 1 : ID, notice);
        } catch (SecurityException ignored) {
            // The notification permission may have been revoked after the check.
        }
    }
}
