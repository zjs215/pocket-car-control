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
import android.os.SystemClock;
import java.util.Objects;
import java.util.UUID;

import com.otrong.carcontrol.phone.GalaxyProximityPolicy.Band;

final class GalaxyLiveIsland {
    static final String OPEN = "com.otrong.carcontrol.phone.OPEN_GALAXY_KEY";
    static final int ID = 70570;
    private static final String CHANNEL = "galaxy_key_live";
    static final String DISMISS = "com.otrong.carcontrol.phone.DISMISS_GALAXY_NOTICE";
    static final String WASH = "com.otrong.carcontrol.phone.GALAXY_WASH";
    static final String CONTROL = "com.otrong.carcontrol.phone.GALAXY_NOTICE_CONTROL";
    private static final String TOKEN = "noticeToken";
    private static final String DIRECTION = "noticeDirection";
    private static final long LEASE_MS = 120_000L;

    private final Class<?> targetService;
    private final String defaultBrandLabel;
    private String washToken;
    private long washUntil;
    private String dismissToken;
    private final Controls controls = new Controls();
    private Display shown;
    private String shownBrandLabel = "";
    private long postedAt;

    GalaxyLiveIsland() {
        this(GalaxyProximityService.class, "银河");
    }

    GalaxyLiveIsland(Class<?> targetService, String defaultBrandLabel) {
        this.targetService = Objects.requireNonNull(targetService, "targetService");
        this.defaultBrandLabel = (defaultBrandLabel == null || defaultBrandLabel.isEmpty())
                ? "银河" : defaultBrandLabel;
    }

    record Display(Band band, int progress, String feedback, boolean actionable, long session) {
        boolean needsUpdate(Display old, long elapsed) {
            return old == null || band != old.band || session != old.session || actionable != old.actionable
                    || !feedback.equals(old.feedback) || elapsed >= LEASE_MS / 2
                    || elapsed >= 2000 && Math.abs(progress - old.progress) >= 3;
        }
    }

    // One authorization per continuous near visit, replaced after either action or loss of eligibility.
    static final class Controls {
        private String token;
        private long session;

        String sync(long current, boolean allowed) {
            if (!allowed || current == 0) token = null;
            else if (current != session || token == null) token = UUID.randomUUID().toString();
            session = current;
            return token;
        }

        ControlDirection consume(long current, String presented, String direction) {
            if (session != current || token == null || !token.equals(presented)) return null;
            ControlDirection target = ControlDirection.fromId(direction);
            if (target != ControlDirection.LOCK && target != ControlDirection.UNLOCK) return null;
            token = null;
            return target;
        }
    }

    ControlDirection consume(Intent intent, long current) {
        if (shown == null || !shown.actionable() || SystemClock.elapsedRealtime() - postedAt >= LEASE_MS) return null;
        return controls.consume(current, intent.getStringExtra(TOKEN), intent.getStringExtra(DIRECTION));
    }

    static int percent(int dbm) {
        return Math.round((Math.min(-66, Math.max(-100, dbm)) + 100) * 100f / 34);
    }

    static boolean shouldShowWashRestoreAction(long until) {
        return until > 0L;
    }

    static String formatTitle(String brandLabel, String fallbackBrandLabel, String status) {
        String brand = (brandLabel == null || brandLabel.trim().isEmpty())
                ? ((fallbackBrandLabel == null || fallbackBrandLabel.trim().isEmpty()) ? "通用" : fallbackBrandLabel.trim())
                : brandLabel.trim();
        return brand + "无感钥匙 · " + status;
    }

    void clear(Context context) {
        washToken = null;
        washUntil = 0;
        dismissToken = null;
        shownBrandLabel = "";
        controls.sync(0, false);
        if (shown == null) return;
        shown = null;
        cancel(context);
    }

    Intent dismissIntent(Context context) {
        Intent intent = new Intent(context, targetService).setAction(DISMISS)
                .putExtra(TOKEN, dismissToken);
        if (Build.VERSION.SDK_INT >= 31) intent.setIdentifier(dismissToken);
        return intent;
    }

    boolean dismiss(Context context, Intent intent, long current) {
        if (shown == null || shown.session() != current || dismissToken == null
                || !DISMISS.equals(intent.getAction()) || !dismissToken.equals(intent.getStringExtra(TOKEN))) return false;
        clear(context);
        return true;
    }

    static void cancel(Context context) {
        try {
            context.getSystemService(NotificationManager.class).cancel(ID);
        } catch (RuntimeException ignored) {
            // The notification also has a system timeout.
        }
    }

    void update(Context context, Band band, int dbm, String body, String feedback, boolean matched, long session) {
        update(context, defaultBrandLabel, band, dbm, body, feedback, matched, session, 0);
    }

    void update(Context context, Band band, int dbm, String body, String feedback, boolean matched, long session, long until) {
        update(context, defaultBrandLabel, band, dbm, body, feedback, matched, session, until);
    }

    void update(Context context, String brandLabel, Band band, int dbm, String body, String feedback,
                boolean matched, long session) {
        update(context, brandLabel, band, dbm, body, feedback, matched, session, 0);
    }

    boolean consumeWash(Intent intent, long current, long activeUntil) {
        if (shown == null || shown.session() != current || !WASH.equals(intent.getAction())
                || washToken == null || !washToken.equals(intent.getStringExtra(TOKEN))
                || washUntil != activeUntil || SystemClock.elapsedRealtime() - postedAt >= LEASE_MS) return false;
        washToken = null;
        return true;
    }

    Intent washIntent(Context context) {
        Intent intent = new Intent(context, targetService).setAction(WASH).putExtra(TOKEN, washToken);
        if (Build.VERSION.SDK_INT >= 29) intent.setIdentifier(washToken);
        return intent;
    }

    @SuppressLint("MissingPermission")
    void update(Context context, String brandLabel, Band band, int dbm, String body, String feedback,
                boolean matched, long session, long until) {
        if (Build.VERSION.SDK_INT < 31) return;
        String effectiveBrand = (brandLabel == null || brandLabel.trim().isEmpty())
                ? defaultBrandLabel : brandLabel.trim();
        boolean actionable = band == Band.NEAR && matched && feedback.isEmpty();
        int progress = band == null ? 0 : percent(dbm);
        Display next = new Display(band, progress, feedback, actionable, session);
        long now = SystemClock.elapsedRealtime();
        if (washUntil == until && effectiveBrand.equals(shownBrandLabel) && !next.needsUpdate(shown, now - postedAt)) {
            return;
        }
        if (shown == null || shown.session() != session || washUntil != until || !effectiveBrand.equals(shownBrandLabel)) {
            dismissToken = null;
            controls.sync(0, false);
        }
        washUntil = until;
        washToken = shouldShowWashRestoreAction(until) ? UUID.randomUUID().toString() : null;
        if (dismissToken == null) dismissToken = UUID.randomUUID().toString();
        String token = controls.sync(session, actionable);
        String status = band == null ? "已连接" : switch (band) {
            case NEAR -> "已靠近";
            case MIDDLE -> "缓冲区";
            case FAR -> "远场";
        };
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (!manager.areNotificationsEnabled()) {
                clear(context);
                return;
            }
            NotificationChannel channel = new NotificationChannel(CHANNEL, "无感钥匙实况通知",
                    NotificationManager.IMPORTANCE_DEFAULT);
            channel.setSound(null, null);
            manager.createNotificationChannel(channel);
            if (until > 0) status = "洗车模式";
            String text = feedback.isEmpty() ? body : feedback;
            boolean posted = false;
            if (Build.VERSION.SDK_INT >= 36) try {
                // API 36.0 lacks the named 36.1 builder setter. Older systems ignore the extra.
                Bundle extras = new Bundle();
                extras.putBoolean("android.requestPromotedOngoing", true);
                Notification.ProgressStyle style = new Notification.ProgressStyle()
                        .setProgressStartIcon(Icon.createWithResource(context, R.drawable.ic_key_bluetooth))
                        .setProgressEndIcon(Icon.createWithResource(context, R.drawable.ic_key_lock))
                        .setProgress(progress).setProgressIndeterminate(band == null);
                manager.notify(ID, base(context, effectiveBrand, status, text, token).addExtras(extras)
                        .setShortCriticalText(status).setStyle(style).build());
                posted = true;
            } catch (RuntimeException | LinkageError unsupported) {
                // Some vendor builds only accept the standard progress style.
            }
            if (!posted) manager.notify(ID, base(context, effectiveBrand, status, text, token)
                    .setProgress(100, progress, band == null).build());
            shown = next;
            shownBrandLabel = effectiveBrand;
            postedAt = now;
        } catch (RuntimeException ignored) {
            clear(context);
            // Notification restrictions must not interrupt key monitoring.
        }
    }

    private Notification.Action action(Context context, ControlDirection direction, String token) {
        if (Build.VERSION.SDK_INT < 31) throw new IllegalStateException("Android 12 required");
        boolean lock = direction == ControlDirection.LOCK;
        Intent intent = new Intent(context, targetService).setAction(CONTROL)
                .putExtra(TOKEN, token).putExtra(DIRECTION, direction.id);
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT;
        // PendingIntent identity ignores extras. Never update a previous visit's buttons in place.
        intent.setIdentifier(token);
        PendingIntent click = PendingIntent.getService(context, lock ? ID + 1 : ID + 2, intent, flags);
        return new Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_key_lock),
                lock ? "上锁" : "解锁", click).setAuthenticationRequired(true).build();
    }

    static PendingIntent openKeyPanel(Context context, int id) {
        Intent open = new Intent(context, MainActivity.class).setAction(OPEN)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification.Builder base(Context context, String brandLabel, String status, String body, String token) {
        Notification.Builder builder = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_key_bluetooth)
                .setContentTitle(formatTitle(brandLabel, defaultBrandLabel, status)).setContentText(body)
                .setContentIntent(openKeyPanel(context, ID))
                .setVisibility(Notification.VISIBILITY_PRIVATE).setShowWhen(false)
                // Renew while monitoring. A killed process cannot leave permanent controls behind.
                .setOngoing(true).setOnlyAlertOnce(true).setTimeoutAfter(LEASE_MS);
        if (token != null && Build.VERSION.SDK_INT >= 31) {
            builder.addAction(action(context, ControlDirection.LOCK, token));
            builder.addAction(action(context, ControlDirection.UNLOCK, token));
        }
        PendingIntent dismiss = PendingIntent.getService(context, ID + 3, dismissIntent(context),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
        builder.setDeleteIntent(dismiss);
        if (washToken != null && Build.VERSION.SDK_INT >= 31) {
            PendingIntent wash = PendingIntent.getService(context, ID + 4, washIntent(context),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
            builder.addAction(new Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_garage),
                    "恢复", wash).setAuthenticationRequired(true).build());
            if (washUntil > 0 && washUntil != GalaxyWashMode.MANUAL) {
                builder.setWhen(washUntil).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true);
            }
        } else {
            builder.addAction(new Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_key_close),
                    "× 本轮不再显示", dismiss).build());
        }
        return builder;
    }
}
