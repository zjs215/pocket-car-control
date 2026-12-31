package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.function.Consumer;

import static com.otrong.carcontrol.phone.TripPolicy.Feature.*;

/** Main-thread coordinator. Stores only local preferences, labels and timestamps. No command queue. */
final class TripAssist {
    private static final int MAX_VEHICLES = 8;
    final GarageApp app;
    final Handler main;
    final SharedPreferences prefs;
    final TripBridge bridge;
    private final TripNetwork network;
    private final ShizukuDisconnectNotice disconnectNotice;
    private final TripPolicy.Approach approach = new TripPolicy.Approach();
    private final TripPolicy.Approach jumpApproach = new TripPolicy.Approach();
    private boolean observingBinderForProximity;
    private final rikka.shizuku.Shizuku.OnBinderReceivedListener proximityBinderReceived =
            this::scheduleShizukuBinderChangedForProximity;
    private final rikka.shizuku.Shizuku.OnBinderDeadListener proximityBinderDead =
            this::scheduleShizukuBinderChangedForProximity;
    private final EnumSet<TripPolicy.Feature> options = EnumSet.noneOf(TripPolicy.Feature.class);
    private final LinkedHashMap<String, int[]> vehicleStats = new LinkedHashMap<>();
    private String owner = "";
    private long epoch, lastClick;
    private final Runnable expireClick = this::onClickLeaseExpired;
    private final Runnable deferredFreezeTask = this::executeDeferredAutoFreeze;

    TripAssist(GarageApp app, Handler main) {
        this.app = app;
        this.main = main;
        prefs = app.getSharedPreferences("trip_support_local", Context.MODE_PRIVATE);
        bridge = new TripBridge(app, main, prefs, this::log);
        disconnectNotice = new ShizukuDisconnectNotice(app, main);
        network = new TripNetwork(app, main, bridge);
    }

    String key(String setting) { return "car." + app.activeVehicleId() + "." + setting; }
    String text(String setting) { return prefs.getString(key(setting), ""); }
    boolean enabled(TripPolicy.Feature feature) { return options.contains(feature) && current(); }
    boolean current() { return !owner.isEmpty() && owner.equals(app.activeVehicleId()) && !app.needsBrandSelection(); }

    boolean hasSystemAcceleration() {
        return current() && enabled(SYSTEM)
                && TripPolicy.hasSystemAcceleration(
                        enabled(PREFER), enabled(DISCONNECT), enabled(IDLE), enabled(FREEZE));
    }

    boolean isPrepareEffective() {
        return hasSystemAcceleration() && enabled(PREPARE);
    }

    TripPolicy.NetworkMode networkMode() {
        if (!current() || !enabled(SYSTEM)) return TripPolicy.NetworkMode.OFF;
        return TripPolicy.NetworkMode.from(enabled(PREFER), enabled(DISCONNECT));
    }

    int prewarmCount(String vehicle) {
        int[] row = vehicle == null ? null : vehicleStats.get(vehicle);
        return row == null ? 0 : row[0];
    }

    int unlockVibrateCount(String vehicle) {
        int[] row = vehicle == null ? null : vehicleStats.get(vehicle);
        return row == null ? 0 : row[1];
    }

    private int[] statsFor(String vehicle) {
        if (vehicle == null || vehicle.isEmpty()) return null;
        int[] existing = vehicleStats.get(vehicle);
        if (existing != null) return existing;
        int[] created = new int[2];
        vehicleStats.put(vehicle, created);
        if (vehicleStats.size() > MAX_VEHICLES) {
            vehicleStats.remove(vehicleStats.keySet().iterator().next());
        }
        return created;
    }

    void reload() {
        main.removeCallbacks(deferredFreezeTask);
        owner = app.activeVehicleId();
        options.clear();
        if (current()) for (TripPolicy.Feature feature : TripPolicy.Feature.values()) {
            if (prefs.getBoolean(key(feature.name()), false)) options.add(feature);
        }
        if (!enabled(FREEZE) && bridge.hasFrozenJournal()) {
            bridge.unfreezeJournaledIfAny(null);
        }
        syncShizukuObservers();
    }

    void syncShizukuObservers() {
        boolean genericNeedsJump = app.genericKey != null && app.genericKey.needsShizukuRelayWatch();
        boolean watchDisconnect = (app.actions != null && app.actions.jump.enabled())
                || hasSystemAcceleration()
                || genericNeedsJump;
        disconnectNotice.watch(watchDisconnect);
        if (observingBinderForProximity != genericNeedsJump) {
            observingBinderForProximity = genericNeedsJump;
            try {
                if (genericNeedsJump) {
                    rikka.shizuku.Shizuku.addBinderReceivedListener(proximityBinderReceived);
                    rikka.shizuku.Shizuku.addBinderDeadListener(proximityBinderDead);
                } else {
                    rikka.shizuku.Shizuku.removeBinderReceivedListener(proximityBinderReceived);
                    rikka.shizuku.Shizuku.removeBinderDeadListener(proximityBinderDead);
                }
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void scheduleShizukuBinderChangedForProximity() {
        main.post(this::onShizukuBinderChangedForProximity);
    }

    private void onShizukuBinderChangedForProximity() {
        if (app.genericKey != null) {
            app.genericKey.onShizukuConnectionChanged();
        }
    }

    void reset() {
        main.removeCallbacks(deferredFreezeTask);
        if (bridge.hasFrozenJournal()) {
            bridge.unfreezeJournaledIfAny(null);
        }
        finish();
        approach.reset();
        jumpApproach.reset();
        options.clear();
        owner = "";
        main.removeCallbacks(reload);
        main.post(reload);
    }
    private final Runnable reload = this::reload;

    void stopResources() {
        main.removeCallbacks(deferredFreezeTask);
        approach.reset();
        jumpApproach.reset();
        finish();
    }

    private void onClickLeaseExpired() {
        finish();
        scheduleAutoFreezeIfEligible();
    }

    void finish() {
        main.removeCallbacks(expireClick);
        epoch++;
        lastClick = 0;
        network.stop();
        bridge.release();
    }

    private boolean hasDirectOfficialKeyReady() {
        var galaxy = app.loadedCarKey();
        return galaxy != null && galaxy.binding() != null
                && app.actions != null && app.actions.canDirectUnlockViaNotification(galaxy.binding());
    }

    private void scheduleAutoFreezeIfEligible() {
        main.removeCallbacks(deferredFreezeTask);
        if (!current() || !enabled(SYSTEM) || !enabled(FREEZE)) return;
        TripPolicy.FreezeExemption exemption = TripPolicy.evaluateFreezeExemption(
                app.brand == null ? "" : app.brand.packageName,
                BuildConfig.APPLICATION_ID,
                app.brand != null && app.brand.controls == null,
                hasDirectOfficialKeyReady(),
                false);
        if (exemption != TripPolicy.FreezeExemption.NONE) return;
        main.postDelayed(deferredFreezeTask, TripPolicy.AUTO_FREEZE_DELAY_MS);
    }

    private void executeDeferredAutoFreeze() {
        if (!current() || !enabled(SYSTEM) || !enabled(FREEZE) || lastClick != 0) return;
        if (app.actions != null && app.actions.hasPendingWidgetObservation()) {
            main.postDelayed(deferredFreezeTask, 4_000L);
            return;
        }
        TripPolicy.FreezeExemption exemption = TripPolicy.evaluateFreezeExemption(
                app.brand == null ? "" : app.brand.packageName,
                BuildConfig.APPLICATION_ID,
                app.brand != null && app.brand.controls == null,
                hasDirectOfficialKeyReady(),
                false);
        if (exemption == TripPolicy.FreezeExemption.NONE) {
            bridge.freezeAfterIdle(app.brand.packageName);
        }
    }

    void log(String line) {
        if (!options.isEmpty() || bridge.pending() || bridge.hasFrozenJournal()) {
            app.note("Shizuku 网络", line, false);
        }
    }

    boolean safeCard() {
        return current() && app.widgets != null && app.widgets.primary() != null
                && app.evaluateActiveAntiCrossover().allowCacheWrite();
    }

    private boolean shouldPrewarmJumpOnApproach() {
        return current()
                && app.actions != null
                && app.actions.jump.enabled()
                && app.actions.confirmations.foregroundLaunchEnabled()
                && ForegroundLaunchPolicy.brandRequiresForegroundForLockOrUnlock(app.brand);
    }

    void sample(String source, int dbm, int near, long at, long now, boolean allowed) {
        boolean effectiveAllowed = allowed && (app.washMode == null || !app.washMode.blocked());
        if (shouldPrewarmJumpOnApproach()
                && jumpApproach.sample(source, dbm, near, at, now, effectiveAllowed)
                && safeCard() && app.isArmed()
                && app.evaluateActiveAntiCrossover().allowRemoteControl()) {
            main.removeCallbacks(deferredFreezeTask);
            bridge.ensureUnfrozen(app.brand.packageName, false);
            app.actions.jump.prewarmForProximityApproach();
        }
        if (!enabled(PREPARE) || !enabled(SYSTEM)) return;
        if (!approach.sample(source, dbm, near, at, now, effectiveAllowed)
                || !safeCard() || !app.isArmed() || !app.evaluateActiveAntiCrossover().allowRemoteControl()) return;
        log("已识别持续靠近，本次仅做准备");
        if (hasDirectOfficialKeyReady()) {
            log("本车官方钥匙通知已就绪，跳过网络准备");
            return;
        }
        main.removeCallbacks(deferredFreezeTask);
        bridge.ensureUnfrozen(app.brand.packageName, false);
        if (app.widgets.inspectOfficialPackageState().forceStopped()) log("官方应用已停止，请手动打开核对钥匙");
        // No component click, launch, BLE connection or change of authorization during approach.
        if (begin(false, false, true)) {
            recordPrewarm(owner, false);
        }
    }

    void prepareWear() {
        if (enabled(PREPARE) && app.isArmed() && safeCard()) {
            main.removeCallbacks(deferredFreezeTask);
            bridge.ensureUnfrozen(app.brand.packageName, false);
            if (begin(false, false, true)) {
                recordPrewarm(owner, true);
            }
        }
    }

    private void recordPrewarm(String vehicle, boolean wearTriggered) {
        int[] stats = statsFor(vehicle);
        if (stats != null) stats[0]++;
        KeyRuntimeHistory.INSTANCE.prewarmRequested(SystemClock.elapsedRealtime());
        app.keyJourneys.prewarmed(vehicle, wearTriggered);
    }

    private boolean begin(boolean departure, boolean allowForce, boolean prewarm) {
        if (!current() || options.isEmpty() || !enabled(SYSTEM) || app.washMode.blocked()
                || !TripBridge.available()) return false;
        if (departure) return false;
        if (prewarm && !enabled(PREPARE)) return false;
        if (!options.contains(IDLE) && !options.contains(PREFER)
                && !options.contains(DISCONNECT) && !options.contains(FREEZE)) return false;
        if (!options.contains(IDLE) && !options.contains(PREFER) && !options.contains(DISCONNECT)) {
            return true;
        }
        bridge.request(app.brand.packageName, TripPolicy.Route.KEEP, enabled(IDLE) && !prewarm, true);
        network.begin(options, text("wifi"), allowForce);
        return true;
    }

    void beforeClick(long wall, ControlDirection direction, boolean automatic) {
        main.removeCallbacks(deferredFreezeTask);
        if (current() && app.brand != null && !app.brand.packageName.isBlank()
                && (enabled(FREEZE) || bridge.hasFrozenJournal())) {
            bridge.ensureUnfrozen(app.brand.packageName, true);
        }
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
        if (!options.isEmpty()) {
            finish();
            scheduleAutoFreezeIfEligible();
        }
    }

    void result(String vehicle, long wall, boolean confirmed, boolean failed, ControlDirection direction) {
        if (options.isEmpty() || !owner.equals(vehicle) || !current()) return;
        // Older observations may finish after a new control has already been dispatched.
        if (lastClick != 0 && wall != lastClick) return;
        if (wall == lastClick) finish();
        boolean verified = confirmed && !failed;
        if (verified && direction == ControlDirection.UNLOCK && enabled(VIBRATE) && vibrate()) {
            int[] stats = statsFor(vehicle);
            if (stats != null) stats[1]++;
            app.keyJourneys.unlockVibrated(vehicle);
        }
        scheduleAutoFreezeIfEligible();
    }

    void refresh(GalaxyWidgets.DetailedRefreshResult callback,
                 Consumer<GalaxyWidgets.DetailedRefreshResult> send) {
        main.removeCallbacks(deferredFreezeTask);
        if (current() && app.brand != null && !app.brand.packageName.isBlank()
                && (enabled(FREEZE) || bridge.hasFrozenJournal())) {
            bridge.ensureUnfrozen(app.brand.packageName, true);
        }
        if (!enabled(SYSTEM) || !safeCard() || lastClick != 0) {
            send.accept((state, note, evidence) -> {
                callback.accept(state, note, evidence);
                if (lastClick == 0) scheduleAutoFreezeIfEligible();
            });
            return;
        }
        // Periodic reads may use the app preference, never switch off whole-device Wi-Fi.
        begin(false, false, false);
        long ticket = ++epoch;
        send.accept((state, note, evidence) -> {
            if (ticket == epoch && lastClick == 0) {
                finish();
                scheduleAutoFreezeIfEligible();
            }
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
        String freezeTag = bridge.hasFrozenJournal() ? " · 官方包已静默冻结待命" : "";
        String data = card + " · " + networkState
                + (app.wantsAnyKeyMonitoring() ? " · 已配置钥匙监测" : " · 未配置钥匙监测")
                + " · " + (snap.isReady() ? "Shizuku 就绪" : snap.readinessError())
                + freezeTag
                + (jump.cleanupBlocked() ? " · 临时屏回收异常，本次开机已停用临时屏" : "")
                + (audit != null && audit.hasAnyConfirmedBlocker() ? " · 检测到权限限制" : "");
        String stage = jump.lastStageSummary();
        Consumer<Integer> show = bucket -> {
            if (!binding.equals(app.authorizationTarget()) || !current()) return;
            String now = data + " · 官方应用待机分组 " + (bucket < 0 ? "未知" : bucket);
            report.accept(now + (stage == null || stage.isBlank() ? "" : "\n最近临时屏 · " + stage));
        };
        if (TripBridge.available()) bridge.inspect(app.brand.packageName, show);
        else show.accept(-1);
    }

    @SuppressLint("MissingPermission")
    private boolean vibrate() {
        try {
            Vibrator motor = app.getSystemService(Vibrator.class);
            if (motor != null && motor.hasVibrator()) {
                motor.vibrate(VibrationEffect.createOneShot(75, -1));
                return true;
            }
        } catch (RuntimeException ignored) {}
        return false;
    }
}
