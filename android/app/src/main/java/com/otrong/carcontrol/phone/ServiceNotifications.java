package com.otrong.carcontrol.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.os.Build;

import java.util.LinkedHashMap;
import java.util.Map;

/** One ongoing card for the app's foreground services. The expiring live controls have their own ID. */
final class ServiceNotifications {
    static final int ID = 1;

    // All services run in the main process. During a brand handoff the newest key service wins.
    // Keep the original notices so stopping either service restores the other's channel and actions.
    private final Map<Service, Notification> active = new LinkedHashMap<>();

    synchronized void start(Service owner, Notification notice, int types) {
        var next = new LinkedHashMap<>(active);
        next.put(owner, notice);
        Notification card = compose(owner, next.values());
        if (types != 0 && Build.VERSION.SDK_INT >= 29) {
            owner.startForeground(ID, card, types);
        } else {
            owner.startForeground(ID, card);
        }
        // A denied start (including a denied location upgrade) must not change the visible state.
        active.put(owner, notice);
    }

    synchronized void update(Service owner, Notification notice) {
        if (active.replace(owner, notice) != null) publish(owner);
    }

    synchronized void remove(Service owner) {
        if (active.remove(owner) != null) publish(owner);
    }

    private void publish(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        try {
            if (active.isEmpty()) manager.cancel(ID);
            else manager.notify(ID, compose(context, active.values()));
        } catch (SecurityException | IllegalStateException ignored) {
            // A blocked notification update must not stop an already running monitor.
        }
    }

    static Notification compose(Context context, Iterable<Notification> notices) {
        Notification wear = null;
        Notification key = null;
        for (Notification notice : notices) {
            if (BandService.CHANNEL_ID.equals(notice.getChannelId())) wear = notice;
            else key = notice;
        }
        if (key == null) return wear;
        if (wear == null) return key;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (blocked(manager, key)) return wear;
        if (blocked(manager, wear)) return key;

        // recoverBuilder mutates its input. Never append the wear action to the saved key card.
        Notification.Builder combined = Notification.Builder.recoverBuilder(context, key.clone())
                .setContentTitle(key.extras.getCharSequence(Notification.EXTRA_TITLE) + " · 穿戴通信")
                .setOnlyAlertOnce(true).setShowWhen(false);
        if (wear.actions != null) {
            for (Notification.Action action : wear.actions) combined.addAction(action);
        }
        return combined.build();
    }

    private static boolean blocked(NotificationManager manager, Notification notice) {
        NotificationChannel channel = manager.getNotificationChannel(notice.getChannelId());
        return channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE;
    }
}
