package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Handler;
import android.os.SystemClock;

import static com.otrong.carcontrol.phone.TripPolicy.Feature.*;

/** Uses the owner's paired car audio profile for trip boundaries. ACL alone never changes a setting. */
final class TripJourney {
    private static final long REVIEW_MS = 90_000L;
    private static final long MAX_AGE_MS = 15 * 60_000L;
    private final TripAssist trip;
    private final GarageApp app;
    private final SharedPreferences prefs;
    private final Handler main;
    private final GenericKeyCarAudioMonitor monitor = new GenericKeyCarAudioMonitor();
    private final Runnable verify = this::verify;
    private final Runnable leave = this::leave;
    private final Runnable review = this::review;
    private String address = "";
    private long started, generation;
    private boolean connected;
    private boolean driving;

    TripJourney(TripAssist trip) {
        this.trip = trip;
        app = trip.app;
        prefs = trip.prefs;
        main = trip.main;
    }

    boolean usesAudio() {
        return trip.enabled(APPROACH_NOTIFICATION) || trip.enabled(MAPS) || trip.enabled(DRIVE)
                || trip.enabled(VOLUME) || trip.enabled(HOTSPOT) || trip.enabled(PARKING)
                || trip.enabled(CHARGE) || trip.enabled(DEPARTURE);
    }

    boolean driving() { return driving; }

    void resume() {
        if (prefs.contains("trip.owner")) {
            String owner = prefs.getString("trip.owner", "");
            if (usesAudio() && owner.equals(app.activeVehicleId())) {
                driving = true;
                watch();
            } else restore();
        }
        if (prefs.contains("check.at")) main.post(review);
    }

    private String bound() { return app.carAudioForVehicle(app.activeVehicleId()).address(); }

    @SuppressLint("MissingPermission")
    void acl(BluetoothDevice device, boolean up) {
        if (device == null || !usesAudio() || !GenericKeyCarAudioMonitor.canConnectBluetooth(app)) return;
        try {
            String id = device.getAddress();
            if (trip.enabled(APPROACH_NOTIFICATION) && id.equalsIgnoreCase(trip.text("peer"))
                    && device.getBondState() == BluetoothDevice.BOND_BONDED) {
                if (up) trip.prompt();
                else trip.clearPrompt();
            }
            if (!id.equalsIgnoreCase(bound()) || id.isEmpty()) return;
            if (up && device.getBondState() == BluetoothDevice.BOND_BONDED) {
                clearReview();
                watch();
            } else if (!up) {
                connected = false;
                main.removeCallbacks(leave);
                main.postDelayed(leave, 5500);
            }
        } catch (RuntimeException ignored) {}
    }

    private void watch() {
        main.removeCallbacks(leave);
        main.removeCallbacks(verify);
        address = bound();
        started = SystemClock.elapsedRealtime();
        monitor.start(app, main, address, () -> {
            main.removeCallbacks(verify);
            main.post(verify);
        });
        main.postDelayed(verify, 1000);
    }

    private void verify() {
        main.removeCallbacks(verify);
        long now = SystemClock.elapsedRealtime();
        monitor.pollNow(now);
        long since = monitor.verifiedProfileSinceMs();
        if (!usesAudio() || !address.equals(bound()) || address.isEmpty()) { cancel(); return; }
        if (since < 0) {
            if (now - started < 18_000 && !connected) { main.postDelayed(verify, 1500); return; }
            connected = false;
            main.removeCallbacks(leave);
            main.postDelayed(leave, 5500);
            return;
        }
        connected = true;
        main.removeCallbacks(leave);
        if (now - since < 5000) { main.postDelayed(verify, 5000 - (now - since)); return; }
        if (driving || app.washMode.blocked()) return;
        driving = true;
        clearReview();
        trip.finish();
        prefs.edit().putString("trip.owner", app.activeVehicleId()).apply();
        trip.clearPrompt();
        if (trip.enabled(VOLUME)) volume();
        if (trip.enabled(HOTSPOT) && trip.enabled(SYSTEM)) trip.bridge.hotspot(true);
        Intent maps = trip.enabled(MAPS) ? Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MAPS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) : null;
        if (maps != null && app.phoneVisible() && !app.getSystemService(KeyguardManager.class).isDeviceLocked()) {
            try { app.startActivity(maps); } catch (RuntimeException ignored) { maps = null; }
        }
        if (trip.enabled(DRIVE) || maps != null) {
            trip.notify(TripAssist.DRIVE_NOTICE, "行车模式 · " + app.vehicleName(),
                    maps == null ? "车机音频已连接，断开后自动结束" : "车机音频已连接，点此打开地图", maps, 0);
        }
        trip.log("车机音频稳定连接，已进入行程");
    }

    private void volume() {
        try {
            AudioManager a = app.getSystemService(AudioManager.class);
            if (a == null || a.getMode() != AudioManager.MODE_NORMAL || a.isVolumeFixed()) return;
            int before = a.getStreamVolume(AudioManager.STREAM_MUSIC);
            int percent = Math.max(0, Math.min(100, prefs.getInt(trip.key("percent"), 35)));
            int target = Math.round(a.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * percent / 100f);
            if (before == target) return;
            prefs.edit().putInt("volume.old", before).putInt("volume.new", target)
                    .putBoolean("volume.bt", a.isBluetoothA2dpOn()).apply();
            a.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
        } catch (RuntimeException ignored) { trip.log("系统未允许调节媒体音量"); }
    }

    private void restore() {
        driving = false;
        trip.cancelNotice(TripAssist.DRIVE_NOTICE);
        if (prefs.contains("volume.old")) {
            try {
                AudioManager a = app.getSystemService(AudioManager.class);
                int before = prefs.getInt("volume.old", -1);
                if (a != null && a.isBluetoothA2dpOn() == prefs.getBoolean("volume.bt", false)
                        && TripPolicy.mayRestore(before, prefs.getInt("volume.new", -1), a.getStreamVolume(AudioManager.STREAM_MUSIC)))
                    a.setStreamVolume(AudioManager.STREAM_MUSIC, before, 0);
            } catch (RuntimeException ignored) { trip.log("请核对媒体音量"); }
        }
        prefs.edit().remove("volume.old").remove("volume.new").remove("volume.bt").remove("trip.owner").apply();
        trip.bridge.hotspot(false);
    }

    private void leave() {
        if (monitor.verifiedProfileSinceMs() >= 0 && connected) return;
        monitor.stop(app);
        if (!driving) return;
        restore();
        if (trip.enabled(PARKING)) ParkingReminder.offerForTrip(app);
        if (!trip.safeCard() || app.washMode.blocked()) return;
        boolean independentLock = trip.enabled(DEPARTURE) && !app.smartAlerts().currentConfig().anyEnabled();
        if (trip.enabled(CHARGE) || independentLock) scheduleReview(independentLock);
    }

    void plugged(int card) {
        if (!trip.enabled(CHARGE) || !trip.safeCard() || app.widgets.primary().id != card
                || app.washMode.blocked() || driving || connected || prefs.contains("check.at")) return;
        scheduleReview(false);
    }

    private void scheduleReview(boolean lock) {
        long now = System.currentTimeMillis();
        prefs.edit().putLong("check.at", now).putString("check.owner", app.activeVehicleId())
                .putInt("check.card", app.widgets.primary().id).putBoolean("check.lock", lock)
                .putLong("check.previous", app.widgets.read().updatedAt()).apply();
        arm(REVIEW_MS);
    }

    private PendingIntent alarm() {
        return PendingIntent.getBroadcast(app, 7460, new Intent(app, TripReceiver.class).setAction(TripReceiver.CHECK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
    private void arm(long delay) {
        main.removeCallbacks(review);
        main.postDelayed(review, delay);
        try {
            app.getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + delay, alarm());
        } catch (RuntimeException ignored) {}
    }
    private void clearReview() {
        generation++;
        main.removeCallbacks(review);
        if (!prefs.contains("check.at")) return;
        prefs.edit().remove("check.at").remove("check.owner").remove("check.card")
                .remove("check.lock").remove("check.previous").apply();
        try { app.getSystemService(AlarmManager.class).cancel(alarm()); } catch (RuntimeException ignored) {}
    }

    void review() {
        if (!prefs.contains("check.at")) return;
        long departed = prefs.getLong("check.at", 0);
        long age = System.currentTimeMillis() - departed;
        boolean lock = prefs.getBoolean("check.lock", false) && trip.enabled(DEPARTURE)
                && !app.smartAlerts().currentConfig().anyEnabled();
        if (driving || connected || !trip.safeCard() || (!trip.enabled(CHARGE) && !lock)
                || app.washMode.blocked() || age < 0 || age > MAX_AGE_MS
                || prefs.getInt("check.card", -1) != app.widgets.primary().id
                || !app.activeVehicleId().equals(prefs.getString("check.owner", ""))) {
            clearReview();
            return;
        }
        if (age < REVIEW_MS) { arm(REVIEW_MS - age); return; }
        long previous = prefs.getLong("check.previous", 0);
        clearReview(); // Alarm and in-process timer share this one-shot claim.
        long token = generation;
        if (trip.fresh(app.widgets.read(), Math.max(previous, departed))) {
            report(token, departed, lock);
        } else {
            trip.readOnce(true, fresh -> report(token, Math.max(previous, departed), lock));
        }
    }

    private void report(long token, long departed, boolean lock) {
        if (generation != token || driving || !trip.safeCard()) return;
        VehicleStatus reading = app.widgets.read();
        boolean fresh = trip.fresh(reading, departed);
        String motion = fresh && reading.motion() != null ? reading.motion() : "";
        String result = lock ? (SmartVehicleAlerts.motionExplicitlyUnlocked(motion) ? "官方卡片显示未上锁"
                : SmartVehicleAlerts.motionExplicitlyLocked(motion) ? "官方卡片显示已上锁" : "锁态待核对") : "";
        if (trip.enabled(CHARGE)) {
            String charge = switch (TripPolicy.charge(motion, fresh)) {
                case ACTIVE -> "官方卡片显示正在充电";
                case PLUG_ONLY -> "已插枪，尚未确认开始充电";
                case UNPLUGGED -> "";
                case UNKNOWN -> app.vehiclePluggedIn() ? "尚未取得有效充电状态" : "";
            };
            if (!charge.isEmpty()) result += (result.isEmpty() ? "" : " · ") + charge;
        }
        if (!result.isEmpty()) {
            trip.log(result);
            trip.notify(TripAssist.CHECK, "离车复核", result, null, 600_000);
        } else trip.log("离车复核未发现可确认的充电信息");
    }

    void cancel() {
        clearReview();
        connected = false;
        main.removeCallbacks(leave);
        main.removeCallbacks(verify);
        monitor.stop(app);
        if (driving || prefs.contains("trip.owner")) restore();
    }
}
