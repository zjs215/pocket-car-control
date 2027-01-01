package com.otrong.carcontrol.phone;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.IBinder;
import android.os.SystemClock;

public final class BandService extends Service {
    static final String CHANNEL_ID = "band_connection";
    private static final String STOP = "com.garage.bandcontrol.STOP_BAND_SERVICE";
    private static final String RESTART = "com.garage.bandcontrol.RESTART_BAND_SERVICE";
    private static final int NOTIFICATION_ID = 1;
    private static final int RESTART_REQUEST_CODE = 2;
    static final long TASK_REMOVED_RESTART_DELAY_MS = 1_800L;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        GarageApp app = (GarageApp) getApplication();
        String action = intent == null ? null : intent.getAction();
        if (STOP.equals(action)) {
            app.setWearServiceEnabled(false);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ZeppLoopbackLink.ACTION_APPROVE_PAIR.equals(action)) {
            String secret = intent.getStringExtra(ZeppLoopbackLink.EXTRA_PAIR_SECRET);
            app.link.approveZeppPairWithSecret(secret);
            if (!app.wearServiceEnabled()) {
                stopSelf();
                return START_NOT_STICKY;
            }
        } else if (ZeppLoopbackLink.ACTION_DENY_PAIR.equals(action)) {
            String secret = intent.getStringExtra(ZeppLoopbackLink.EXTRA_PAIR_SECRET);
            app.link.denyZeppPairWithSecret(secret);
            if (!app.wearServiceEnabled()) {
                stopSelf();
                return START_NOT_STICKY;
            }
        }
        if ((intent == null || RESTART.equals(action)) && !app.wearServiceEnabled()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "穿戴设备通信", NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        channel.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
        manager.createNotificationChannel(channel);
        int pendingFlags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), pendingFlags);
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, BandService.class).setAction(STOP), pendingFlags);
        Notification notice = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_garage)
                .setContentTitle(getString(R.string.app_name))
                .setContentText("正在运行穿戴设备通信")
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_garage),
                        "停止通信", stop).build())
                .build();
        try {
            startForeground(NOTIFICATION_ID, notice);
        } catch (RuntimeException denied) {
            if (!RESTART.equals(action)) {
                app.note("穿戴通信待恢复", denied instanceof SecurityException
                        ? "请检查系统「附近设备」权限" : "系统限制后台启动，请打开 App 恢复通信", true);
            }
            stopSelf();
            return START_NOT_STICKY;
        }
        app.setWearServiceEnabled(true);
        app.setService(true);
        MiHomeNotificationListener.recoverIfNeeded(app);
        return START_STICKY;
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        GarageApp app = (GarageApp) getApplication();
        if (shouldScheduleTaskRemovedRestart(app != null && app.wearServiceEnabled())) {
            scheduleTaskRemovedRestart();
        }
        super.onTaskRemoved(rootIntent);
    }

    static boolean shouldScheduleTaskRemovedRestart(boolean wearServiceEnabled) {
        return wearServiceEnabled;
    }

    private void scheduleTaskRemovedRestart() {
        try {
            AlarmManager alarms = getSystemService(AlarmManager.class);
            if (alarms == null) return;
            Intent restart = new Intent(this, BandService.class).setAction(RESTART);
            PendingIntent pending = PendingIntent.getService(
                    this, RESTART_REQUEST_CODE, restart,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            alarms.set(AlarmManager.ELAPSED_REALTIME,
                    SystemClock.elapsedRealtime() + TASK_REMOVED_RESTART_DELAY_MS, pending);
        } catch (RuntimeException ignored) {
            // Silent best-effort fallback when ROM restricts background alarm scheduling.
        }
    }

    @Override public void onDestroy() {
        ((GarageApp) getApplication()).setService(false);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
