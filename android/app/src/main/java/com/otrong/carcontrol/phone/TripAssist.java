package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.VibrationEffect;
import android.os.Vibrator;

import java.util.EnumSet;
import java.util.function.Consumer;

import static com.otrong.carcontrol.phone.TripPolicy.Feature.*;

/** Main-thread coordinator. Stores only local preferences, labels and timestamps. No command queue. */
final class TripAssist {
    final GarageApp app;
    final Handler main;
    final SharedPreferences prefs;
    final TripBridge bridge;
    private final TripNetwork network;
    private final TripPolicy.Approach approach = new TripPolicy.Approach();
    private final EnumSet<TripPolicy.Feature> options = EnumSet.noneOf(TripPolicy.Feature.class);
    private String owner = "";
    private long epoch, lastClick;
    private final Runnable expireClick = this::finish;
    TripAssist(GarageApp app, Handler main) {
        this.app = app;
        this.main = main;
        prefs = app.getSharedPreferences("trip_support_local", Context.MODE_PRIVATE);
        bridge = new TripBridge(app, main, prefs, this::log);
        network = new TripNetwork(app, main, bridge);
    }

    String key(String setting) { return "car." + app.activeVehicleId() + "." + setting; }
    String text(String setting) { return prefs.getString(key(setting), ""); }
    boolean enabled(TripPolicy.Feature feature) { return options.contains(feature) && current(); }
    boolean current() { return !owner.isEmpty() && owner.equals(app.activeVehicleId()) && !app.needsBrandSelection(); }

    void reload() {
        owner = app.activeVehicleId();
        options.clear();
        if (current()) for (TripPolicy.Feature feature : TripPolicy.Feature.values()) {
            if (prefs.getBoolean(key(feature.name()), false)) options.add(feature);
        }
    }

    void reset() {
        finish();
        approach.reset();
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
        if (!options.isEmpty() || bridge.pending()) app.note("Shizuku 网络", line, false);
    }

    boolean safeCard() {
        return current() && app.widgets != null && app.widgets.primary() != null
                && app.evaluateActiveAntiCrossover().allowCacheWrite();
    }

    void sample(String source, int dbm, int near, long at, long now, boolean allowed) {
        if (!enabled(PREPARE) || !enabled(SYSTEM)) return;
        if (!approach.sample(source, dbm, near, at, now, allowed && !app.washMode.blocked())
                || !safeCard() || !app.isArmed() || !app.evaluateActiveAntiCrossover().allowRemoteControl()) return;
        log("已识别持续靠近，本次仅做准备");
        var galaxy = app.loadedCarKey();
        if (galaxy != null && galaxy.binding() != null && app.actions.canDirectUnlockViaNotification(galaxy.binding())) {
            log("本车官方钥匙通知已就绪，跳过网络准备");
            return;
        }
        if (app.widgets.inspectOfficialPackageState().forceStopped()) log("官方应用已停止，请手动打开核对钥匙");
        // No component click, launch, BLE connection or change of authorization during approach.
        begin(false, false, true);
    }

    void prepareWear() {
        if (enabled(PREPARE) && app.isArmed() && safeCard()) begin(false, false, true);
    }

    private void begin(boolean departure, boolean allowForce, boolean prewarm) {
        if (!current() || options.isEmpty() || !enabled(SYSTEM) || app.washMode.blocked()
                || !TripBridge.available()) return;
        if (departure) return;
        if (prewarm && !enabled(PREPARE)) return;
        if (!prewarm && !options.contains(IDLE) && !options.contains(PREFER)
                && !options.contains(DISCONNECT)) return;
        bridge.request(app.brand.packageName, TripPolicy.Route.KEEP, enabled(IDLE) && !prewarm, true);
        network.begin(options, text("wifi"), allowForce);
    }

    void beforeClick(long wall, ControlDirection direction, boolean automatic) {
        if (options.isEmpty()) return;
        try {
            if (!safeCard()) return;
            lastClick = wall;
            main.removeCallbacks(expireClick);
            main.postDelayed(expireClick, TripPolicy.LEASE_MS);
            begin(automatic && direction == ControlDirection.LOCK, true, false);
        } catch (RuntimeException unavailable) {
            // Optional preparation must not affect dispatch or its result.
            finish();
        }
    }

    void failedClick() {
        if (!options.isEmpty()) finish();
    }

    void result(String vehicle, long wall, boolean confirmed, boolean failed, ControlDirection direction) {
        if (options.isEmpty() || !owner.equals(vehicle) || !current()) return;
        // Older observations may finish after a new control has already been dispatched.
        if (lastClick != 0 && wall != lastClick) return;
        if (wall == lastClick) finish();
        boolean verified = confirmed && !failed;
        if (verified && direction == ControlDirection.UNLOCK && enabled(VIBRATE)) vibrate();
    }

    void refresh(GalaxyWidgets.DetailedRefreshResult callback,
                 Consumer<GalaxyWidgets.DetailedRefreshResult> send) {
        if (!enabled(SYSTEM) || !safeCard() || lastClick != 0) {
            send.accept(callback);
            return;
        }
        // Periodic reads may use the app preference, never switch off whole-device Wi-Fi.
        begin(false, false, false);
        long ticket = ++epoch;
        send.accept((state, note, evidence) -> {
            if (ticket == epoch && lastClick == 0) finish();
            callback.accept(state, note, evidence);
        });
    }

    void check(Consumer<String> report) {
        try { inspectCurrent(report); }
        catch (RuntimeException unavailable) { report.accept("暂时无法读取本机环境"); }
    }

    private void inspectCurrent(Consumer<String> report) {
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
        String data = card + " · " + networkState
                + (app.wantsAnyKeyMonitoring() ? " · 已配置钥匙监测" : " · 未配置钥匙监测")
                + " · " + (snap.isReady() ? "Shizuku 就绪" : snap.readinessError())
                + (jump.cleanupBlocked() ? " · 临时屏回收异常，本次开机已停用临时屏" : "")
                + (audit != null && audit.hasAnyConfirmedBlocker() ? " · 检测到权限限制" : "");
        String stage = jump.lastStageSummary();
        Consumer<Integer> show = bucket -> {
            if (!binding.equals(app.authorizationTarget()) || !current()) return;
            String now = data + " · 官方应用待机分组 " + (bucket < 0 ? "未知" : bucket);
            report.accept(now + (stage == null || stage.isBlank() ? "" : "\n最近临时屏 · " + stage));
        };
        if (enabled(SYSTEM) && TripBridge.available()) bridge.inspect(app.brand.packageName, show);
        else show.accept(-1);
    }

    @SuppressLint("MissingPermission")
    private void vibrate() {
        try {
            Vibrator motor = app.getSystemService(Vibrator.class);
            if (motor != null && motor.hasVibrator()) motor.vibrate(VibrationEffect.createOneShot(75, -1));
        } catch (RuntimeException ignored) {}
    }

}
