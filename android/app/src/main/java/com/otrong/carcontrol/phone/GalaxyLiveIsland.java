package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.KeyguardManager;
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
    static final String SKIP_DEPARTURE = "com.otrong.carcontrol.phone.SKIP_DEPARTURE_LOCK";
    static final String LOCK_DEPARTURE = "com.otrong.carcontrol.phone.LOCK_DEPARTURE_NOW";
    private static final String TOKEN = "noticeToken";
    private static final String DIRECTION = "noticeDirection";
    private static final long LEASE_MS = 120_000L;

    private final Class<?> targetService;
    private final String defaultBrandLabel;
    private String washToken;
    private long washUntil;
    private String dismissToken;
    private final Controls controls = new Controls();
    private final DepartureControls departureControls = new DepartureControls();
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

    /** Sharing one token makes the two buttons mutually exclusive. A new trip always gets a new token. */
    static final class DepartureControls {
        private PowerOffDepartureGuard guard;
        private String token;
        private long session;

        boolean matches(long current, PowerOffDepartureGuard pending) {
            return guard == pending && (pending == null || (current == session && token != null));
        }

        String sync(long current, PowerOffDepartureGuard pending) {
            if (matches(current, pending)) return token;
            guard = pending;
            session = current;
            token = pending == null || current == 0L ? null : UUID.randomUUID().toString();
            return token;
        }

        boolean consume(long current, PowerOffDepartureGuard pending, String presented, long now) {
            if (pending == null || !matches(current, pending) || !token.equals(presented)
                    || !pending.withinWindow(now) || pending.noticeText().isEmpty()) return false;
            token = null;
            return true;
        }
    }

    static boolean isDepartureAction(String action) {
        return SKIP_DEPARTURE.equals(action) || LOCK_DEPARTURE.equals(action);
    }

    boolean consumeDeparture(Intent intent, long current, PowerOffDepartureGuard pending, long now) {
        return shown != null && shown.session() == current && now >= postedAt && now - postedAt < LEASE_MS
                && isDepartureAction(intent.getAction())
                && departureControls.consume(current, pending, intent.getStringExtra(TOKEN), now);
    }

    static int percent(int dbm) {
        return Math.round((Math.min(-66, Math.max(-100, dbm)) + 100) * 100f / 34);
    }

    static boolean shouldShowWashRestoreAction(long until) {
        return until > 0L;
    }

    static boolean shouldSuppressLockedRearScreenPassiveUpdate(
            boolean xiaomiRearDevice,
            boolean deviceLocked,
            boolean hasPendingDeparture,
            boolean hasTransientFeedback) {
        return xiaomiRearDevice
                && deviceLocked
                && !hasPendingDeparture
                && !hasTransientFeedback;
    }

    static boolean isDeviceLocked(Context context) {
        if (context == null) return false;
        KeyguardManager km = context.getSystemService(KeyguardManager.class);
        return km != null && (km.isKeyguardLocked() || km.isDeviceLocked());
    }

    static boolean isXiaomiRearScreenDevice(Context context) {
        if (context == null) return false;
        Context appCtx = context.getApplicationContext();
        if (appCtx instanceof GarageApp ga && ga.xiaomiRearCard() != null) {
            return ga.xiaomiRearCard().isRearScreenSupported();
        }
        return false;
    }

    static Notification buildLockscreenPublicSummary(
            Context context,
            String channelId,
            int smallIconRes,
            String publicTitle,
            String publicText,
            PendingIntent contentIntent) {
        Notification.Builder pub = new Notification.Builder(context, channelId)
                .setSmallIcon(smallIconRes)
                .setContentTitle(publicTitle)
                .setContentText(publicText)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC);
        if (contentIntent != null) {
            pub.setContentIntent(contentIntent);
        }
        return pub.build();
    }

    static String formatTitle(String brandLabel, String fallbackBrandLabel, String status) {
        String brand = (brandLabel == null || brandLabel.trim().isEmpty())
                ? ((fallbackBrandLabel == null || fallbackBrandLabel.trim().isEmpty()) ? "通用" : fallbackBrandLabel.trim())
                : brandLabel.trim();
        return brand + "无感钥匙 · " + status;
    }

    void clear(Context context) {
        departureControls.sync(0, null);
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

    @SuppressLint("MissingPermission")
    static void remindDepartureAbandoned(Context context, String reason) {
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager == null || !manager.areNotificationsEnabled()) return;
            String channel = "key_departure_reminders";
            int reminderId = ID + 7;
            NotificationChannel silent = new NotificationChannel(channel, "离车补锁提醒",
                    NotificationManager.IMPORTANCE_LOW);
            silent.setSound(null, null);
            manager.createNotificationChannel(silent);
            PendingIntent openReminder = openKeyPanel(context, reminderId);
            manager.notify(reminderId, new Notification.Builder(context, channel)
                    .setSmallIcon(R.drawable.ic_key_lock)
                    .setContentTitle("本轮未自动上锁").setContentText(reason)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setPublicVersion(buildLockscreenPublicSummary(
                            context, channel, R.drawable.ic_key_lock,
                            "本轮未自动上锁", "解锁手机查看离车补锁详情", openReminder))
                    .setOnlyAlertOnce(true)
                    .setContentIntent(openReminder).setAutoCancel(true)
                    .setTimeoutAfter(300_000L).build());
        } catch (RuntimeException ignored) {
            // The local event remains available even if notifications are disabled.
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

    void update(Context context, String brandLabel, Band band, int dbm, String body, String feedback,
                boolean matched, long session, long until) {
        show(context, brandLabel, band, dbm, body, feedback, matched, session, until, null);
    }

    boolean updateDeparture(Context context, String brandLabel, long session, PowerOffDepartureGuard pending) {
        if (pending == null || pending.noticeText().isEmpty()
                || !pending.withinWindow(SystemClock.elapsedRealtime())) return false;
        show(context, brandLabel, null, 0, "", pending.noticeText(), false, session, 0L, pending);
        return true;
    }

    @SuppressLint("MissingPermission")
    private void show(Context context, String brandLabel, Band band, int dbm, String body, String feedback,
                      boolean matched, long session, long until, PowerOffDepartureGuard pending) {
        if (Build.VERSION.SDK_INT < 31) return;
        String safeFeedback = feedback == null ? "" : feedback;
        if (shouldSuppressLockedRearScreenPassiveUpdate(
                isXiaomiRearScreenDevice(context),
                isDeviceLocked(context),
                pending != null,
                !safeFeedback.isEmpty())) {
            if (shown != null) {
                clear(context);
            }
            return;
        }
        String effectiveBrand = (brandLabel == null || brandLabel.trim().isEmpty())
                ? defaultBrandLabel : brandLabel.trim();
        boolean actionable = band == Band.NEAR && matched && feedback.isEmpty();
        int progress = band == null ? 0 : percent(dbm);
        Display next = new Display(band, progress, feedback, actionable, session);
        long now = SystemClock.elapsedRealtime();
        boolean sameDeparture = departureControls.matches(session, pending);
        if (sameDeparture && washUntil == until && effectiveBrand.equals(shownBrandLabel)
                && !next.needsUpdate(shown, now - postedAt)) {
            return;
        }
        if (!sameDeparture || shown == null || shown.session() != session || washUntil != until
                || !effectiveBrand.equals(shownBrandLabel)) {
            dismissToken = null;
            controls.sync(0, false);
        }
        washUntil = until;
        departureControls.sync(session, pending);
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
            if (pending != null) status = pending.deferred() ? "等关门" : "待离车";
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

    private Notification.Action departureAction(Context context, boolean skip) {
        if (Build.VERSION.SDK_INT < 31) throw new IllegalStateException("Android 12 required");
        Intent intent = new Intent(context, targetService).setAction(skip ? SKIP_DEPARTURE : LOCK_DEPARTURE)
                .setIdentifier(departureControls.token).putExtra(TOKEN, departureControls.token);
        PendingIntent click = PendingIntent.getService(context, skip ? ID + 5 : ID + 6, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
        return new Notification.Action.Builder(Icon.createWithResource(context,
                skip ? R.drawable.ic_key_close : R.drawable.ic_key_lock), skip ? "本轮不锁" : "立即上锁", click)
                .setAuthenticationRequired(!skip).build();
    }

    static PendingIntent openKeyPanel(Context context, int id) {
        Intent open = new Intent(context, MainActivity.class).setAction(OPEN)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification.Builder base(Context context, String brandLabel, String status, String body, String token) {
        PendingIntent open = openKeyPanel(context, ID);
        String publicText = departureControls.token != null
                ? "请查看离车自动上锁选项"
                : "解锁手机查看无感钥匙状态";
        Notification.Builder builder = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_key_bluetooth)
                .setContentTitle(formatTitle(brandLabel, defaultBrandLabel, status)).setContentText(body)
                .setContentIntent(open)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(buildLockscreenPublicSummary(
                        context, CHANNEL, R.drawable.ic_key_bluetooth,
                        "无感钥匙 · " + status, publicText, open))
                .setShowWhen(false)
                // Renew while monitoring. A killed process cannot leave permanent controls behind.
                .setOngoing(true).setOnlyAlertOnce(true).setTimeoutAfter(LEASE_MS);
        if (token != null && Build.VERSION.SDK_INT >= 31) {
            builder.addAction(action(context, ControlDirection.LOCK, token));
            builder.addAction(action(context, ControlDirection.UNLOCK, token));
        }
        PendingIntent dismiss = PendingIntent.getService(context, ID + 3, dismissIntent(context),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
        builder.setDeleteIntent(dismiss);
        if (departureControls.token != null && Build.VERSION.SDK_INT >= 31) {
            builder.addAction(departureAction(context, true));
            builder.addAction(departureAction(context, false));
            long end = departureControls.guard.at + (departureControls.guard.deferred()
                    ? PowerOffDepartureGuard.DOOR_DEADLINE_MS : DepartureWalkDetector.MAX_OBSERVE_WINDOW_MS);
            return builder.setTimeoutAfter(Math.max(1L, Math.min(LEASE_MS, end - SystemClock.elapsedRealtime())));
        }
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
