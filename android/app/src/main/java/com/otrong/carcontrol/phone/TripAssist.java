package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;

import java.util.EnumSet;
import java.util.function.Consumer;

import static com.otrong.carcontrol.phone.TripPolicy.Feature.*;

/** Main-thread coordinator. Stores only local preferences, labels and timestamps. No command queue. */
final class TripAssist {
    static final int RESULT = 7481, HEALTH_NOTICE = 7482, NEAR = 7483, CHECK = 7484, DRIVE_NOTICE = 7485;
    final GarageApp app;
    final Handler main;
    final SharedPreferences prefs;
    final TripBridge bridge;
    final TripJourney journey;
    private final TripNetwork network;
    private final TripPolicy.Approach approach = new TripPolicy.Approach();
    private EnumSet<TripPolicy.Feature> options = EnumSet.noneOf(TripPolicy.Feature.class);
    private String owner = "";
    private String wristLine = "";
    private long wristUntil;
    private long epoch, lastClick, lastScan, readToken;
    private boolean listening;
    private boolean recoveryChecked;
    private Consumer<Boolean> readResult;
    private final Runnable expireClick = this::finish;
    private final Runnable releaseListener = () -> {
        Consumer<Boolean> current = readResult;
        endListen();
        if (current != null) current.accept(false);
    };

    TripAssist(GarageApp app, Handler main) {
        this.app = app;
        this.main = main;
        prefs = app.getSharedPreferences("trip_support_local", Context.MODE_PRIVATE);
        bridge = new TripBridge(app, main, prefs, this::log);
        network = new TripNetwork(app, main, bridge);
        journey = new TripJourney(this);
    }

    String key(String setting) { return "car." + app.activeVehicleId() + "." + setting; }
    String text(String setting) { return prefs.getString(key(setting), ""); }
    boolean enabled(TripPolicy.Feature feature) { return options.contains(feature) && current(); }
    boolean current() { return !owner.isEmpty() && owner.equals(app.activeVehicleId()) && !app.needsBrandSelection(); }
    boolean driving() { return journey.driving(); }
    boolean listening() { return listening; }
    boolean usesAudio() { return journey.usesAudio(); }

    void reload() { reload(true); }

    void reloadOptions() {
        reload(false);
        if (!enabled(APPROACH_NOTIFICATION)) cancelNotice(NEAR);
        if (!journey.usesAudio()) journey.cancel();
    }

    private void reload(boolean resumeJourney) {
        if (!recoveryChecked && bridge.pending()) {
            notify(HEALTH_NOTICE, "上次出行网络设置待核对", "请在车控授权的 Shizuku 增强中确认是否需要恢复", null, 600_000);
        }
        recoveryChecked = true;
        owner = app.activeVehicleId();
        options.clear();
        if (current()) for (TripPolicy.Feature feature : TripPolicy.Feature.values()) {
            if (prefs.getBoolean(key(feature.name()), false)) options.add(feature);
        }
        app.smartAlerts().syncManifestReceiver();
        if (current()) {
            if (resumeJourney) journey.resume();
            packageCheck();
        }
    }

    void reset() {
        finish();
        approach.reset();
        lastScan = 0;
        wristUntil = 0;
        journey.cancel();
        endListen();
        for (int id = RESULT; id <= DRIVE_NOTICE; id++) cancelNotice(id);
        options.clear();
        owner = "";
        main.removeCallbacks(reload);
        main.post(reload);
    }
    private final Runnable reload = this::reload;

    void stopResources() {
        approach.reset();
        finish();
    }

    void finish() {
        main.removeCallbacks(expireClick);
        epoch++;
        lastClick = 0;
        network.stop();
        bridge.release();
    }

    void log(String line) {
        if (options.isEmpty() && !bridge.pending() && !bridge.hotspotOwned()) return;
        String item = android.text.format.DateFormat.format("MM-dd HH:mm:ss", System.currentTimeMillis()) + "  " + line;
        String previous = text("log");
        String history = item + (previous.isEmpty() ? "" : "\n" + previous);
        String[] entries = history.split("\n", 13);
        prefs.edit().putString(key("log"), String.join("\n", java.util.Arrays.copyOf(entries, Math.min(12, entries.length)))).apply();
    }

    boolean safeCard() {
        return current() && app.widgets != null && app.widgets.primary() != null
                && app.evaluateActiveAntiCrossover().allowCacheWrite();
    }

    void sample(String source, int dbm, int near, long at, long now, boolean allowed) {
        if (!options.contains(PREPARE) && !options.contains(APPROACH_NOTIFICATION)) return;
        if (!approach.sample(source, dbm, near, at, now, allowed && !app.washMode.blocked())
                || !safeCard() || !app.isArmed() || !app.evaluateActiveAntiCrossover().allowRemoteControl()) return;
        log("已识别持续靠近，本次仅做准备");
        if (enabled(APPROACH_NOTIFICATION)) prompt();
        if (!enabled(PREPARE)) return;
        var galaxy = app.loadedCarKey();
        if (galaxy != null && galaxy.binding() != null && app.actions.canDirectUnlockViaNotification(galaxy.binding())) {
            log("本车官方钥匙通知已就绪，跳过网络准备");
            return;
        }
        if (app.widgets.inspectOfficialPackageState().forceStopped()) log("官方应用已停止，请手动打开核对钥匙");
        // No component click, launch, BLE connection or change of authorization during approach.
        begin(false, false, true);
    }

    void prompt() {
        if (!enabled(APPROACH_NOTIFICATION) || !safeCard() || !app.isArmed() || app.washMode.blocked()) return;
        long now = SystemClock.elapsedRealtime();
        if (lastScan != 0 && now - lastScan < 60_000) return;
        lastScan = now;
        wrist("已靠近 · 请确认操作", 30_000);
        notify(NEAR, "已靠近 · " + app.vehicleName(), "请在腕上车控或手机确认所需操作，尚未执行车控", null, 30_000);
        if (enabled(PREPARE) && app.actions.confirmations.foregroundLaunchEnabled())
            app.actions.jump.prewarmForUpcomingExecute();
    }

    void prepareWear() {
        if (enabled(PREPARE) && app.isArmed() && safeCard()) begin(false, false, true);
    }

    // Watch and Vela already render this optional, uncached label separately from actual vehicle data.
    private void wrist(String message, long ttl) {
        wristLine = message;
        wristUntil = SystemClock.elapsedRealtime() + ttl;
    }

    String wristHint() {
        if (wristUntil <= SystemClock.elapsedRealtime() || !current() || !app.isArmed()
                || app.washMode.blocked() || !safeCard()) return "";
        return wristLine;
    }

    void clearPrompt() {
        wristUntil = 0;
        cancelNotice(NEAR);
    }

    private void begin(boolean departure, boolean allowForce, boolean prewarm) {
        if (!current() || options.isEmpty() || !enabled(SYSTEM) || app.washMode.blocked()
                || !TripBridge.available()) return;
        if (departure && !enabled(DEPARTURE)) return;
        if (prewarm && !enabled(PREPARE)) return;
        if (!prewarm && !options.contains(IDLE) && !options.contains(PREFER)
                && !options.contains(DISCONNECT) && !options.contains(RECORDER)) return;
        bridge.request(app.brand.packageName, TripPolicy.Route.KEEP, enabled(IDLE) && !prewarm, true);
        network.begin(options, text("recorder"), text("wifi"), allowForce);
    }

    void beforeClick(long wall, ControlDirection direction, boolean automatic) {
        if (options.isEmpty()) return;
        try {
            if (!safeCard()) return;
            clearPrompt();
            lastClick = wall;
            main.removeCallbacks(expireClick);
            main.postDelayed(expireClick, TripPolicy.LEASE_MS);
            begin(automatic && direction == ControlDirection.LOCK, true, false);
        } catch (RuntimeException unavailable) {
            // Optional preparation must not affect dispatch or its result.
            finish();
        }
    }

    void clicked() {
        if (!options.contains(REPORT) || lastClick == 0) return;
        long ticket = lastClick;
        main.post(() -> {
            if (lastClick != ticket || !enabled(REPORT)) return;
            String message = "已点按，等待官方卡片回读";
            log(message);
            wrist(message, TripPolicy.LEASE_MS);
            notify(RESULT, "车控回执", message, null, TripPolicy.LEASE_MS);
        });
    }

    void failedClick() {
        if (options.isEmpty()) return;
        finish();
        if (enabled(REPORT)) {
            log("组件未就绪，本次未点按");
            inspect(false, null);
        }
    }

    void result(String vehicle, long wall, boolean confirmed, boolean failed, ControlDirection direction) {
        if (options.isEmpty() || !owner.equals(vehicle) || !current()) return;
        // Older observations may finish after a new control has already been dispatched.
        if (lastClick != 0 && wall != lastClick) return;
        if (wall == lastClick) finish();
        boolean verified = confirmed && !failed;
        if (verified && direction == ControlDirection.UNLOCK && enabled(VIBRATE)) vibrate();
        if (!enabled(REPORT)) return;
        String summary = failed ? "官方组件反馈失败" : !verified ? "已点按，结果仍未核实，请勿重复发送"
                : direction == ControlDirection.LOCK ? "官方卡片显示已锁"
                : direction == ControlDirection.UNLOCK ? "官方卡片显示已解锁" : "官方卡片已回读目标状态";
        log(summary);
        wrist(summary, verified ? 8000 : 25_000);
        notify(RESULT, "车控回执", summary, null, verified ? 8000 : 30_000);
        inspect(verified, null);
    }

    void refresh(boolean departure, GalaxyWidgets.DetailedRefreshResult callback,
                 Consumer<GalaxyWidgets.DetailedRefreshResult> send) {
        if (!enabled(SYSTEM) || !safeCard() || lastClick != 0 || departure && !enabled(DEPARTURE)) {
            send.accept(callback);
            return;
        }
        // Periodic reads may use the app preference, never switch off whole-device Wi-Fi.
        begin(departure, false, false);
        long ticket = ++epoch;
        send.accept((state, note, evidence) -> {
            if (ticket == epoch && lastClick == 0) finish();
            callback.accept(state, note, evidence);
        });
    }

    void check(Consumer<String> report) {
        inspect(false, report);
    }

    private long version() {
        try { return app.getPackageManager().getPackageInfo(app.brand.packageName, 0).getLongVersionCode(); }
        catch (PackageManager.NameNotFoundException | RuntimeException absent) { return -1; }
    }

    void packageCheck() {
        if (!enabled(HEALTH)) return;
        long installed = version();
        String k = key("version." + app.brand.id);
        long prior = prefs.getLong(k, Long.MIN_VALUE);
        if (prior == installed) return;
        prefs.edit().putLong(k, installed).apply();
        if (prior == Long.MIN_VALUE) return;
        String detail = installed < 0 ? "未找到官方应用"
                : !safeCard() || !app.widgets.boundForJump(app.widgets.primary().id)
                ? "原卡片需要重新核对" : app.isArmed() ? "原卡片仍在，建议核对按钮" : "请核对车控授权";
        log("官方应用发生变化 · " + detail);
        notify(HEALTH_NOTICE, "官方应用变更检查", detail, null, 120_000);
        inspect(false, null);
    }

    void inspect(boolean successful, Consumer<String> report) {
        try { inspectCurrent(successful, report); }
        catch (RuntimeException unavailable) {
            if (report != null) report.accept("暂时无法读取本机环境");
        }
    }

    private void inspectCurrent(boolean successful, Consumer<String> report) {
        if (!current()) return;
        var binding = app.authorizationTarget();
        var jump = app.actions.jump;
        var snap = jump.prereqSnapshot(false);
        var audit = jump.permissionAudit(snap);
        var wifi = NetworkSuppressionGate.readCurrentSnapshot(app);
        String networkState = !wifi.hasSsid() ? "未识别 Wi-Fi" : !wifi.validated() ? "Wi-Fi 未通过联网验证"
                : wifi.weakSignal(app.networkSuppressionMinDbm()) ? "Wi-Fi 信号偏弱" : "Wi-Fi 已验证";
        String card = !safeCard() ? "卡片待核对" : !app.isArmed() ? "未授权车控"
                : app.widgets.inspectOfficialPackageState().forceStopped() ? "官方应用已停止" : "已授权卡片";
        String data = "版本 " + version() + " · " + card + " · " + networkState
                + (app.wantsAnyKeyMonitoring() ? " · 已配置钥匙监测" : " · 未配置钥匙监测")
                + " · " + (snap.isReady() ? "Shizuku 就绪" : snap.readinessError())
                + (jump.cleanupBlocked() ? " · 临时屏回收异常，本次开机已停用临时屏" : "")
                + (audit != null && audit.hasAnyConfirmedBlocker() ? " · 检测到权限限制" : "");
        String stage = jump.lastStageSummary();
        Consumer<Integer> show = bucket -> {
            if (!binding.equals(app.authorizationTarget()) || !current()) return;
            String now = data + " · 官方应用待机分组 " + (bucket < 0 ? "未知" : bucket);
            String prior = text("success");
            if (successful) prefs.edit().putString(key("success"), now).apply();
            String diff = !successful && !prior.isEmpty() && !prior.equals(now) ? "\n上次成功 · " + prior : "";
            String details = now + diff + (stage == null || stage.isBlank() ? "" : "\n最近临时屏 · " + stage);
            if (report != null) report.accept(details);
            if (enabled(REPORT) || enabled(HEALTH)) prefs.edit().putString(key("diagnosis"), details).apply();
        };
        if (enabled(SYSTEM) && TripBridge.available()) bridge.inspect(app.brand.packageName, show);
        else show.accept(-1);
    }

    void readOnce(Consumer<Boolean> done) {
        readOnce(false, done);
    }

    void readOnce(boolean departure, Consumer<Boolean> done) {
        if (!safeCard() || listening || app.brand.readOnly() || !app.widgets.hasRefreshButton()
                || app.washMode.blocked() || app.actions.busyForRelay()) { done.accept(false); return; }
        var binding = app.authorizationTarget();
        long previous = app.widgets.read().updatedAt();
        long token = ++readToken;
        listening = true;
        readResult = done;
        app.widgets.setListening(true);
        main.postDelayed(releaseListener, 22_000L);
        GalaxyWidgets.RefreshResult callback = (state, note) -> {
            if (!listening || token != readToken) return;
            endListen();
            if (!binding.equals(app.authorizationTarget()) || !safeCard()) return;
            VehicleStatus after = app.widgets.read();
            done.accept(fresh(after, previous));
        };
        if (departure) app.actions.refreshDeparture(callback);
        else app.actions.refresh(callback);
    }

    boolean fresh(VehicleStatus after, long previous) {
        return TripPolicy.freshReading(after.updatedAt(), previous, System.currentTimeMillis(),
                after.updatedLabel(), app.brand.pack != null && app.brand.pack.hostObservedTime());
    }

    private void endListen() {
        if (!listening) return;
        listening = false;
        readResult = null;
        main.removeCallbacks(releaseListener);
        app.updateWidgetListening();
    }

    @SuppressLint("MissingPermission")
    private void vibrate() {
        try {
            Vibrator motor = app.getSystemService(Vibrator.class);
            if (motor != null && motor.hasVibrator()) motor.vibrate(VibrationEffect.createOneShot(75, -1));
        } catch (RuntimeException ignored) {}
    }

    @SuppressLint("MissingPermission")
    void notify(int id, String title, String body, Intent destination, long timeout) {
        try {
            NotificationManager mgr = app.getSystemService(NotificationManager.class);
            if (mgr == null || !mgr.areNotificationsEnabled()) return;
            boolean cue = id == NEAR || id == CHECK;
            String channel = cue ? "trip_cues" : "trip_status";
            mgr.createNotificationChannel(new NotificationChannel(channel, cue ? "出行提醒" : "出行状态",
                    cue ? NotificationManager.IMPORTANCE_HIGH : NotificationManager.IMPORTANCE_DEFAULT));
            Intent open = destination == null ? new Intent(app, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP) : destination;
            PendingIntent click = PendingIntent.getActivity(app, id, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification.Builder n = new Notification.Builder(app, channel)
                    .setSmallIcon(android.R.drawable.ic_menu_directions).setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setContentTitle(title).setContentText(body).setStyle(new Notification.BigTextStyle().bigText(body))
                    .setContentIntent(click).setOnlyAlertOnce(true).setAutoCancel(true);
            if (timeout > 0) n.setTimeoutAfter(timeout);
            mgr.notify(id, n.build());
        } catch (RuntimeException ignored) {}
    }
    void cancelNotice(int id) {
        try { app.getSystemService(NotificationManager.class).cancel(id); } catch (RuntimeException ignored) {}
    }
}
