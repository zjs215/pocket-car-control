package com.otrong.carcontrol.phone;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.LongFunction;
import java.util.function.Supplier;

/**
 * Shared foreground-service runtime coordinator for BLE proximity key monitors
 * ({@link GalaxyProximityService}, {@link LynkKeyService}, and {@link GenericKeyService}).
 *
 * <p>Consolidates charging/Wi-Fi suppression gates, home proximity arbitration,
 * BLE peer encryption tracking, partial wake-lock renewal, Android 12+ foreground
 * location service promotion, widget lock-state reconciliation, and disconnect-lock
 * departure evidence checks without coupling brand-specific BLE protocols.
 */
final class ProximityMonitorRuntime {
    static final long RANGE_WAKE_MS = 20_000L;
    static final long WAKE_RENEW_MS = 8_000L;
    static final long DISCONNECT_LOCK_GRACE_MS = 12_000L;
    static final long DISCONNECT_NEAR_MAX_AGE_MS = 20_000L;
    static final long CAR_AUDIO_BLE_CORROBORATION_WINDOW_MS = 60_000L;
    static final String CHARGING_PAUSED_STATUS = "手机充电中 · 自动解闭锁已暂停";
    static final String CAR_AUDIO_IN_CABIN_STATUS = "车机蓝牙已连接 · 在车防误锁生效中";
    static final String CAR_AUDIO_DISCONNECTED_VERIFYING_STATUS = "车机蓝牙刚断开 · 正在确认离车补锁条件";
    static final String ACTION_TOGGLE_WASH = "com.otrong.carcontrol.phone.MONITOR_TOGGLE_WASH";

    enum GateOutcome { ACTIVE, PAUSED_CHARGING, PAUSED_NETWORK }

    record GateEvaluation(GateOutcome outcome, boolean enteredPause, boolean homeChanged,
                          String ssid, String statusText, long suppressionSequence) {}

    record WidgetSnapshot(KeyLockRefreshCoordinator.LockState state, long observedWallMs) {
        static final WidgetSnapshot UNKNOWN = new WidgetSnapshot(KeyLockRefreshCoordinator.LockState.UNKNOWN, 0L);

        GalaxyKeyLockDeliveryPolicy.LockEvidence lockEvidence() {
            return new GalaxyKeyLockDeliveryPolicy.LockEvidence(state != KeyLockRefreshCoordinator.LockState.UNKNOWN,
                    state == KeyLockRefreshCoordinator.LockState.LOCKED, observedWallMs);
        }
    }

    final ChargingGate charging = new ChargingGate();
    final NetworkSuppressionGate network = new NetworkSuppressionGate();
    final NetworkProximityArbiter arbiter = new NetworkProximityArbiter();
    final KeyPeerEncryption peerEncryption = new KeyPeerEncryption();
    final GenericKeyCarAudioMonitor carAudio = new GenericKeyCarAudioMonitor();
    final CabinPowerPolicy cabin = new CabinPowerPolicy();

    private String monitoredCarAudioAddress = "";
    private long lastBleNearAtElapsedMs = -1L;
    private boolean carAudioRefreshInFlight;
    private boolean carAudioRefreshAttempted;
    private boolean carAudioDepartureLatched;
    private final DepartureWalkDetector walk = new DepartureWalkDetector();
    private PowerOffDepartureGuard departure;
    private PowerOffDepartureGuard confirmingDeparture;
    private long lastNonFarAt = -1L, lastAcceptedAt = -1L, burstStart = -1L;
    private boolean skippedVisit;
    private long skippedAt = -1L;
    private String departureTag;
    private long departureSession;
    private Handler departureHandler;
    private Runnable onDepartureChanged;

    private boolean chargingPaused;
    private long chargingSuppressions;
    private boolean networkPaused;
    private long networkSuppressions;

    private PowerManager.WakeLock rangingWake;
    private final Object wakeTiming = new Object();
    private long nextWakeRenewAtMs;

    final PlaceAnchorLatch placeLatch = new PlaceAnchorLatch();
    private GalaxyUnlockLocation location;
    private GalaxyUnlockProfiles.Point stickyPluggedLocation;
    private boolean locationForeground;
    private boolean triedLocationForeground;

    boolean chargingPaused() { return chargingPaused; }
    boolean networkPaused() { return networkPaused; }
    boolean environmentPaused() { return chargingPaused || networkPaused; }
    long chargingSuppressions() { return chargingSuppressions; }
    long networkSuppressions() { return networkSuppressions; }

    static String networkPausedStatus(String ssid) {
        return "已连上「" + (ssid == null ? "" : ssid) + "」· 自动解闭锁已暂停";
    }

    void startEnvironmentObservers(Context context, Handler main,
                                   Runnable onChargingChange, Runnable onNetworkChange) {
        charging.start(context, onChargingChange);
        network.start(context, onNetworkChange);
        peerEncryption.start(context, main);
        ShizukuVolumeKeyController.onRuntimeStarted(context, this);
    }

    void stopEnvironmentObservers(Context context) {
        ShizukuVolumeKeyController.onRuntimeStopped(this);
        charging.stop(context);
        network.stop(context);
        stopCarAudio(context);
        arbiter.reset();
        peerEncryption.stop(context);
        chargingPaused = false;
        chargingSuppressions = 0L;
        networkPaused = false;
        networkSuppressions = 0L;
        stickyPluggedLocation = null;
        placeLatch.resetAll();
    }

    boolean carAudioConnected() { return carAudio.connected(); }

    boolean carAudioStableInCabin(long nowElapsedMs) {
        return carAudio.stableInCabinAt(nowElapsedMs);
    }

    boolean carAudioSustainedForDepartureAt(long nowElapsedMs) {
        return carAudio.connectedDurationAt(nowElapsedMs)
                >= GenericKeyCarAudioMonitor.MIN_STANDALONE_DEPARTURE_CONNECTED_MS;
    }

    void latchCarAudioDepartureAttempt() {
        carAudioDepartureLatched = true;
    }

    void rearmCarAudioDepartureLatch() {
        carAudioDepartureLatched = false;
    }

    boolean isCarAudioDepartureLatched() {
        return carAudioDepartureLatched;
    }

    boolean suppressesAutoLockForInCabinAudio() {
        return GenericKeyCarAudioMonitor.suppressesAutoLock(carAudio.connected());
    }

    boolean hasPendingCarAudioDeparture() {
        return departure != null || carAudio.disconnectedAtElapsedMs() > 0L;
    }

    boolean hasKeyDisconnect() { return departure != null && departure.gatt(); }
    void clearKeyDisconnect() { if (hasKeyDisconnect()) finishDeparture(); }
    PowerOffDepartureGuard departure() { return departure; }
    String pendingDepartureStatus() {
        if (departure == null) return CAR_AUDIO_DISCONNECTED_VERIFYING_STATUS;
        String message = departure.noticeText();
        return message.isEmpty() ? "离开自动上锁 · 正在复核车况" : message;
    }

    // Only consulted by the connected RSSI scheduler. No additional BLE scans,
    // location requests, wake locks or changes to lock confirmation.
    long lockedReturnIntervalMs(GarageApp app, CarProximityEngine engine, long now, boolean eligible) {
        if (!eligible && !engine.trackingPriorityExit()) return 0L;
        if (carAudioConnected() || hasPendingCarAudioDeparture() || environmentPaused()
                || cabin.saving() || cabin.recovering(now) || arbiter.home() || arbiter.blockUnlock()
                || app.washMode.blocked() || !app.lockedApproachPriority()) {
            engine.clearPriorityRanging();
            return 0L;
        }
        return eligible ? engine.lockedReturnIntervalMs(now) : 0L;
    }

    long burstStart() { return burstStart; }
    boolean inDisconnectBurst(long now) {
        return burstStart >= 0L && now >= burstStart
                && now - burstStart < GenericKeyCarAudioMonitor.POST_DISCONNECT_BURST_MS;
    }

    /** Preserve the 20 s RSSI recovery, without turning a 15 s filtered scan into a 20 s scan. */
    boolean needsCabinScanRecovery(long now) {
        return cabin.recovering(now) && (burstStart < 0L || burstStart > cabin.recoveryStartedAt());
    }

    boolean carAudioRefreshInFlight() { return carAudioRefreshInFlight; }

    boolean canStartCarAudioRefresh() {
        return !carAudioRefreshInFlight && !carAudioRefreshAttempted;
    }

    void beginCarAudioRefresh() {
        carAudioRefreshInFlight = true;
        carAudioRefreshAttempted = true;
    }

    void finishCarAudioRefresh() {
        carAudioRefreshInFlight = false;
    }

    void resetSessionCarAudioState() {
        cabin.reset();
        lastBleNearAtElapsedMs = -1L;
        lastNonFarAt = lastAcceptedAt = burstStart = -1L;
        skippedVisit = false;
        skippedAt = -1L;
        carAudioDepartureLatched = false;
        clearCarAudioDeparture();
    }

    void clearCarAudioDeparture() {
        carAudio.clearPendingDisconnect();
        confirmingDeparture = null;
        finishDeparture();
    }

    void finishDepartureDispatch(PowerOffDepartureGuard expected, String state) {
        if (departure != expected) return;
        latchCarAudioDepartureAttempt();
        clearCarAudioDeparture();
        // The official app may still show a second confirmation. Keep only its original, bounded permit.
        if ("dispatched".equals(state)) confirmingDeparture = expected;
    }

    private void finishDeparture() {
        if (departure != null) {
            walk.stop();
            departure = null;
            releaseWakeLock();
        }
        carAudioRefreshInFlight = false;
        carAudioRefreshAttempted = false;
    }

    void syncCarAudio(Context context, Handler main, String targetAddress,
                      Runnable onChanged, long nowElapsedMs) {
        departureHandler = main;
        onDepartureChanged = onChanged;
        String normalized = targetAddress == null ? "" : GenericKeyProfile.normalizeMac(targetAddress);
        if (!Objects.equals(monitoredCarAudioAddress, normalized)) {
            carAudio.stop(context);
            monitoredCarAudioAddress = normalized;
            resetSessionCarAudioState();
            if (!normalized.isEmpty()) {
                carAudio.start(context, main, normalized, onChanged);
            }
        }
        carAudio.pollNow(nowElapsedMs);
        if (carAudio.connected()) {
            clearCarAudioDeparture();
            burstStart = -1L;
            if (carAudio.stableInCabinAt(nowElapsedMs)) skippedVisit = false;
        }
        cabin.observeAudio(carAudio.connected(), carAudio.verifiedProfileSinceMs(), nowElapsedMs);
    }

    void stopCarAudio(Context context) {
        carAudio.stop(context);
        monitoredCarAudioAddress = "";
        resetSessionCarAudioState();
    }

    void updateCabinPower(long now, CarProximityEngine engine, GalaxyWidgets widgets,
                          LongFunction<GalaxyKeyLockDeliveryPolicy.LockEvidence> readEvidence,
                          boolean busy, boolean needsDistance, boolean unlockedVisit) {
        if (!cabin.stable(now) || busy || engine.observed() != null || hasPendingCarAudioDeparture()
                || carAudioRefreshInFlight || arbiter.home() || environmentPaused()) {
            cabin.interrupt();
            return;
        }
        long wall = System.currentTimeMillis();
        long approach = engine.currentApproachStartedWallMs();
        // The widened 15 s handoff window must not weaken the separate-button cabin admission rule.
        boolean nearVisit = unlockedVisit && lastBleNearAtElapsedMs > 0 && now >= lastBleNearAtElapsedMs
                && now - lastBleNearAtElapsedMs <= 8_000L;
        var evidence = CabinPowerPolicy.evidence(readEvidence.apply(wall), drivingReportAt(widgets, approach, wall),
                approach, wall, engine.isInferredLocked(), nearVisit);
        cabin.evaluate(now, needsDistance, evidence);
    }

    private static long drivingReportAt(GalaxyWidgets widgets, long approach, long wall) {
        var card = widgets == null ? null : widgets.primary();
        if (card == null) return 0L;
        var status = widgets.read();
        if (!CabinPowerPolicy.freshForApproach(status.updatedAt(), approach, wall)
                || !CabinPowerPolicy.reportsDriving(status.motion())) return 0L;
        return widgets.freshLockObservedAt(card, wall);
    }

    void observeBleNearForCarAudio(int rssi, int farDbm, long sampleAtElapsedMs) {
        lastAcceptedAt = Math.max(lastAcceptedAt, sampleAtElapsedMs);
        if (rssi > farDbm) lastNonFarAt = Math.max(lastNonFarAt, sampleAtElapsedMs);
        if (rssi > farDbm + 3) {
            lastBleNearAtElapsedMs = Math.max(lastBleNearAtElapsedMs, sampleAtElapsedMs);
            if (!skippedVisit) carAudioDepartureLatched = false;
            ShizukuVolumeKeyController.onNearBleSample(this, rssi, farDbm, sampleAtElapsedMs);
        }
        if (departure != null && bleReturned(departure, sampleAtElapsedMs) && onDepartureChanged != null) {
            onDepartureChanged.run();
        }
    }

    void observeVerifiedKeySample(CarProximityEngine engine, int rssi, long at) {
        observeBleNearForCarAudio(rssi, engine.farDbm(), at);
        if (inDisconnectBurst(at) && rssi > engine.farDbm() && !skippedVisit
                && engine.activePolicy(ControlDirection.LOCK).visit() == GalaxyProximityPolicy.Visit.WAITING) {
            // A source reset after audio loss must not drop the NEAR anchor in suppress-only mode.
            engine.activePolicy(ControlDirection.LOCK).rearmNearFromInCabinAudio(at);
        }
    }

    /**
     * Never let an old in-cabin proposal race a disconnect decision. Once a verified sample
     * hands back control, the regular policy can use subsequent distance evidence.
     */
    GalaxyProximityPolicy.Proposal filterProposalForInCabinAudio(GalaxyProximityPolicy.Proposal proposal,
                                                                 Runnable clearBleDisconnectGrace) {
        if (departure != null || carAudio.disconnectedAtElapsedMs() > 0L) return null;
        if (skippedVisit && proposal != null && proposal.direction() == ControlDirection.LOCK) return null;
        if (proposal != null && proposal.direction() == ControlDirection.LOCK
                && suppressesAutoLockForInCabinAudio()) {
            if (clearBleDisconnectGrace != null) clearBleDisconnectGrace.run();
            return null;
        }
        return proposal;
    }

    /** Only a new verified sample can hand off. A stale in-car sample is not evidence after power-off. */
    static boolean canBleTakeOverCarAudioDeparture(long disconnect, long lastNonFar, long now) {
        return disconnect > 0L && lastNonFar >= disconnect
                && GenericKeyCarAudioMonitor.isBleNearRecently(lastNonFar, now);
    }

    static boolean isCorroboratedCarAudioDeparture(long disconnectedAtElapsedMs,
                                                   long nowElapsedMs,
                                                   long sessionDurationMs,
                                                   long lastBleNearAtElapsedMs,
                                                   boolean departureLatched,
                                                   boolean engineInferredLocked) {
        if (disconnectedAtElapsedMs <= 0L || departureLatched) {
            return false;
        }
        boolean recentBleNear = lastBleNearAtElapsedMs > 0L
                && nowElapsedMs >= lastBleNearAtElapsedMs
                && (lastBleNearAtElapsedMs >= disconnectedAtElapsedMs
                    || (disconnectedAtElapsedMs - lastBleNearAtElapsedMs) <= CAR_AUDIO_BLE_CORROBORATION_WINDOW_MS);
        if (recentBleNear) {
            return true;
        }
        return !engineInferredLocked
                && sessionDurationMs >= GenericKeyCarAudioMonitor.MIN_STANDALONE_DEPARTURE_CONNECTED_MS;
    }

    static boolean isNearKeyCliff(CarProximityEngine engine, long now) {
        var policy = engine.activePolicy(ControlDirection.LOCK);
        return policy.visit() == GalaxyProximityPolicy.Visit.NEAR && policy.hasFreshSample(now)
                && policy.signalBand() != GalaxyProximityPolicy.Band.FAR
                && policy.smoothedRssi() > engine.farDbm() + 6;
    }

    void armKeyDisconnect(GarageApp app, CarProximityEngine engine, GalaxyUnlockProfiles.Choice plan, long now) {
        if (plan == null || hasPendingCarAudioDeparture() || carAudio.connected() || skippedVisit
                || carAudioDepartureLatched
                || arbiter.home() || environmentPaused() || app.washMode.blocked()) return;
        boolean near = isNearKeyCliff(engine, now);
        if (!near && !hasDisconnectLockSignal(engine, now)) return;
        var binding = app.carAudioForVehicle(app.activeVehicleId());
        if (binding.isBound() && binding.departureMode() == GenericKeyCarAudioMonitor.DepartureMode.SUPPRESS_ONLY) return;
        confirmingDeparture = null;
        lastAcceptedAt = lastNonFarAt = -1L;
        departure = new PowerOffDepartureGuard(near ? PowerOffDepartureGuard.Source.NEAR_GATT
                : PowerOffDepartureGuard.Source.FAR_GATT, now, app.actions.nonProximityDispatchSeq(),
                app.activeVehicleId(), plan, GenericKeyCarAudioMonitor.DepartureMode.SMART_WALK_AWAY, 30);
    }

    void prepareDeparture(GarageApp app, CarProximityEngine engine, GalaxyUnlockProfiles.Choice plan,
                          boolean allowed, long now, String engineTag, long sessionId) {
        departureTag = engineTag;
        departureSession = sessionId;
        if (carAudio.connected() && engine != null) {
            engine.clearStationaryLockSuppression();
        }
        if (skippedVisit && engine.confirmedAbsentSinceMs() > skippedAt) skippedVisit = false;
        if (!allowed || plan == null || skippedVisit || carAudio.connected() || environmentPaused()
                || arbiter.home() || app.washMode.blocked()) {
            clearCarAudioDeparture();
            burstStart = -1L;
            return;
        }
        if (carAudio.disconnectedAtElapsedMs() > 0L && acceptAudioDisconnect(engine, plan,
                app.carAudioForVehicle(app.activeVehicleId()), app.activeVehicleId(),
                app.actions.nonProximityDispatchSeq(), now)) {
            recordDeparture(app, FeedbackDiagnosticProbes.MARKER_AUDIO_DISC_REARM, "");
        }
        if (departure != null && (!departure.vehicleId.equals(app.activeVehicleId())
                || app.actions.nonProximityDispatchSeq() != departure.manualSeq
                || !Objects.equals(plan, departure.plan)
                || !departure.matchesSettings(app.carAudioForVehicle(departure.vehicleId)))) {
            clearCarAudioDeparture();
        }
    }

    boolean acceptAudioDisconnect(CarProximityEngine engine, GalaxyUnlockProfiles.Choice plan,
                                  TopHeaderAndCarAudioPolicy.CarAudioBinding binding,
                                  String vehicleId, long manualSeq, long now) {
        long at = carAudio.disconnectedAtElapsedMs();
        long duration = carAudio.lastDisconnectedSessionDurationMs();
        if (at <= 0L) return false;
        clearCarAudioDeparture();
        if (duration < GenericKeyCarAudioMonitor.STABLE_IN_CABIN_CONNECTED_MS || now < at
                || now - at >= DepartureWalkDetector.MAX_OBSERVE_WINDOW_MS) return false;
        engine.onInCabinAudioDisconnected(at);
        burstStart = at;
        if (binding.departureMode() != GenericKeyCarAudioMonitor.DepartureMode.SUPPRESS_ONLY
                && isCorroboratedCarAudioDeparture(at, now, duration, lastBleNearAtElapsedMs,
                carAudioDepartureLatched, engine.isInferredLocked())) {
            departure = new PowerOffDepartureGuard(PowerOffDepartureGuard.Source.AUDIO, at,
                    manualSeq, vehicleId, plan, binding.departureMode(), binding.fixedDelaySec());
        }
        return true;
    }

    boolean bleReturned(PowerOffDepartureGuard guard, long now) {
        return canBleTakeOverCarAudioDeparture(guard.at, lastNonFarAt, now)
                || (guard.source == PowerOffDepartureGuard.Source.NEAR_GATT && lastAcceptedAt >= guard.at
                && lastAcceptedAt <= now
                    && lastAcceptedAt - guard.at <= PowerOffDepartureGuard.RESCAN_MS);
    }

    void handOffDeparture(CarProximityEngine engine, long now) {
        // A GATT loss/source change may have cleared the policy since the original rearm.
        var policy = engine.activePolicy(ControlDirection.LOCK);
        if (policy.visit() != GalaxyProximityPolicy.Visit.NEAR || policy.signalBand() == GalaxyProximityPolicy.Band.FAR) {
            policy.rearmNearFromInCabinAudio(now);
        }
        clearCarAudioDeparture();
    }

    private void recordDeparture(GarageApp app, String marker, String details) {
        FeedbackDiagnosticProbes.recordBleLifecycle(app, departureTag, departureSession, marker, details);
    }

    GenericKeyCarAudioMonitor.DepartureDecision advanceDeparture(CarProximityEngine engine, long now,
            DepartureWalkDetector.WalkGateState state, Supplier<PowerOffDepartureGuard.DoorReading> doors) {
        if (departure == null) return GenericKeyCarAudioMonitor.DepartureDecision.NONE;
        var decision = departure.evaluate(now, bleReturned(departure, now), state, doors);
        if (decision == GenericKeyCarAudioMonitor.DepartureDecision.ABANDON) skipDeparture(engine, now);
        if (decision == GenericKeyCarAudioMonitor.DepartureDecision.HANDOFF_TO_BLE_NEAR) handOffDeparture(engine, now);
        return decision;
    }

    GenericKeyCarAudioMonitor.DepartureDecision evaluateDeparture(GarageApp app, CarProximityEngine engine, long now) {
        var guard = departure;
        if (guard == null) return GenericKeyCarAudioMonitor.DepartureDecision.NONE;
        if (carAudio.connected() || skippedVisit || environmentPaused() || arbiter.home()
                || app.washMode.blocked() || guard.manualSeq != app.actions.nonProximityDispatchSeq()
                || !guard.vehicleId.equals(app.activeVehicleId())) {
            clearCarAudioDeparture();
            return GenericKeyCarAudioMonitor.DepartureDecision.NONE;
        }
        boolean handoff = bleReturned(guard, now);
        if (!handoff && guard.needsWalk(now)) {
            if (!walk.started()) recordDeparture(app, FeedbackDiagnosticProbes.MARKER_WALK_START, guard.source.name());
            walk.ensureStarted(app, departureHandler, onDepartureChanged, guard.at, now);
        }
        var state = walk.evaluate(now);
        var decision = advanceDeparture(engine, now, state, () -> app.widgets == null
                ? PowerOffDepartureGuard.DoorReading.UNKNOWN : app.widgets.departureDoors(System.currentTimeMillis()));
        if (!guard.needsWalk(now) || handoff) {
            if (state == DepartureWalkDetector.WalkGateState.CONFIRMED_WALK_AWAY && !handoff) {
                recordDeparture(app, FeedbackDiagnosticProbes.MARKER_WALK_LOCK,
                        "steps=" + walk.steps() + ",spanMs=" + walk.spanMs());
            }
            walk.stop();
        }
        if (decision == GenericKeyCarAudioMonitor.DepartureDecision.DEFERRED_DOOR_AJAR && guard.takeRefresh()) {
            recordDeparture(app, FeedbackDiagnosticProbes.MARKER_AJAR_DEFER, "door_or_trunk");
            app.actions.refresh((result, note) -> {
                if (departure == guard && onDepartureChanged != null) onDepartureChanged.run();
            });
        }
        if (decision == GenericKeyCarAudioMonitor.DepartureDecision.ABANDON) {
            recordDeparture(app, FeedbackDiagnosticProbes.MARKER_WALK_TIMEOUT, guard.deferred() ? "ajar" : "timeout");
            String reason = guard.deferred() ? "车门或行李厢未确认关妥，请检查车锁" : "未能确认离车或锁态，请检查车锁";
            app.appendEvent("已放弃本轮补锁", reason, true);
            GalaxyLiveIsland.remindDepartureAbandoned(app, reason);
        }
        return decision;
    }

    boolean holdsDeparturePermit(PowerOffDepartureGuard expected, long now) {
        return expected != null && (expected == departure || expected == confirmingDeparture)
                && expected.ready(now) && !bleReturned(expected, now) && !carAudio.connected()
                && !skippedVisit && !environmentPaused() && !arbiter.home();
    }

    boolean canDispatchDeparture(GarageApp app, PowerOffDepartureGuard expected) {
        return holdsDeparturePermit(expected, SystemClock.elapsedRealtime())
                && expected.manualSeq == app.actions.nonProximityDispatchSeq()
                && expected.vehicleId.equals(app.activeVehicleId())
                && expected.matchesSettings(app.carAudioForVehicle(expected.vehicleId))
                && !app.washMode.blocked() && app.widgets != null && app.widgets.primary() != null
                && expected.doorsStillClear(app.widgets.departureDoors(System.currentTimeMillis()));
    }

    boolean skipDeparture(CarProximityEngine engine, long now) {
        if (departure == null) return false;
        skippedVisit = true;
        skippedAt = now;
        latchCarAudioDepartureAttempt();
        clearCarAudioDeparture();
        engine.consumeProposal(ControlDirection.LOCK);
        engine.suppressPocketVisit(now);
        return true;
    }

    void handleDepartureAction(GarageApp app, CarProximityEngine engine, GalaxyLiveIsland island,
                               Intent intent, long session, BooleanSupplier manualAllowed,
                               Supplier<ActionRouter.DispatchResult> lock) {
        long now = SystemClock.elapsedRealtime();
        var pending = departure;
        if (pending == null || !pending.vehicleId.equals(app.activeVehicleId())
                || !island.consumeDeparture(intent, session, pending, now)) return;
        island.clear(app);
        if (GalaxyLiveIsland.SKIP_DEPARTURE.equals(intent.getAction())) {
            skipDeparture(engine, now);
            app.appendEvent("本轮不锁", "已取消本次离车自动上锁", false);
        } else if (GalaxyLiveIsland.LOCK_DEPARTURE.equals(intent.getAction())) {
            // Manual lock is authenticated and direction-checked, even if ordinary quick controls allow toggling.
            if (!manualAllowed.getAsBoolean() || pending.manualSeq != app.actions.nonProximityDispatchSeq()
                    || !pending.matchesSettings(app.carAudioForVehicle(pending.vehicleId))
                    || carAudio.connected() || bleReturned(pending, now) || app.washMode.blocked()
                    || arbiter.home() || automationBlockedByEnvironment(app) || app.widgets == null
                    || app.widgets.primary() == null || isVehicleDriving(app.widgets, System.currentTimeMillis(), true)
                    || !pending.doorsStillClear(app.widgets.departureDoors(System.currentTimeMillis()))) {
                app.note("通知上锁", "离车条件或门盖状态已变化，请确认车况", true);
            } else {
                var result = lock.get();
                boolean done = "dispatched".equals(result.state()) || "satisfied".equals(result.state());
                if (done || "unknown".equals(result.state())) {
                    skipDeparture(engine, now);
                    if (done) engine.onLocalLockTriggered();
                }
                app.note("通知上锁", result.note(), !done);
            }
        }
        if (onDepartureChanged != null) onDepartureChanged.run();
    }

    String carAudioBindingDetailLine(String configuredCarAudioAddress) {
        if (configuredCarAudioAddress == null || configuredCarAudioAddress.isEmpty()) return "";
        return "关联车机 · " + (carAudio.connected() ? "已连接（防车内误锁）" : "未连接");
    }

    boolean strictNetworkPause(GarageApp app) {
        return strictNetworkPause(app.smartNetworkSuppression(), app.networkSuppressionEnabled(),
                app.networkSuppressionSsids(), app.networkSuppressionMinDbm());
    }

    boolean strictNetworkPause(boolean smartSuppression, boolean networkSuppressionEnabled,
                               List<String> ssids, int minDbm) {
        return !smartSuppression && network.blocksAutomation(networkSuppressionEnabled, ssids, minDbm);
    }

    private void refreshNetworkIfNeeded(GarageApp app) {
        if (app != null && (app.networkSuppressionEnabled() || placeLatch.isLatched())
                && (app.phoneVisible() || !network.snapshot().hasSsid())) {
            network.refresh(app);
        }
    }

    boolean automationBlockedByEnvironment(GarageApp app) {
        refreshNetworkIfNeeded(app);
        return charging.blocksAutomation(app.pauseKeyWhileCharging()) || strictNetworkPause(app);
    }

    boolean syncWashEnvironmentState(GarageApp app) {
        refreshNetworkIfNeeded(app);
        chargingPaused = charging.blocksAutomation(app.pauseKeyWhileCharging());
        networkPaused = strictNetworkPause(app);
        return !chargingPaused && !networkPaused;
    }

    GateEvaluation evaluateEnvironment(GarageApp app, boolean lockEnabled, boolean lockInProgress, long nowElapsedMs) {
        refreshNetworkIfNeeded(app);
        return evaluateEnvironment(
                app.pauseKeyWhileCharging(),
                app.smartNetworkSuppression(),
                app.networkSuppressionEnabled(),
                app.networkSuppressionSsids(),
                app.networkSuppressionMinDbm(),
                lockEnabled,
                lockInProgress,
                nowElapsedMs);
    }

    GateEvaluation evaluateEnvironment(boolean pauseWhileCharging, boolean smartSuppression,
                                       boolean networkSuppressionEnabled, List<String> configuredSsids,
                                       int minDbm, boolean lockEnabled, boolean lockInProgress,
                                       long nowElapsedMs) {
        if (charging.blocksAutomation(pauseWhileCharging)) {
            clearCarAudioDeparture();
            burstStart = -1L;
            arbiter.reset();
            networkPaused = false;
            boolean entered = !chargingPaused;
            chargingPaused = true;
            long sequence = entered ? ++chargingSuppressions : chargingSuppressions;
            if (entered) KeyRuntimeHistory.INSTANCE.paused(KeyRuntimeHistory.Pause.CHARGING, nowElapsedMs);
            return new GateEvaluation(GateOutcome.PAUSED_CHARGING, entered, false, "", CHARGING_PAUSED_STATUS, sequence);
        }
        chargingPaused = false;
        List<String> smartNetworks = smartSuppression && configuredSsids != null ? configuredSsids : List.of();
        boolean smart = !smartNetworks.isEmpty();
        var wifi = network.snapshot();
        boolean wasHome = arbiter.home();
        arbiter.update(smart, wifi, smart && NetworkSuppressionGate.matchesNetwork(wifi.ssid(), smartNetworks),
                lockEnabled, lockInProgress, nowElapsedMs, minDbm);
        boolean homeChanged = wasHome != arbiter.home();
        if (arbiter.home()) {
            clearCarAudioDeparture();
            burstStart = -1L;
        }
        if (strictNetworkPause(smartSuppression, networkSuppressionEnabled, configuredSsids, minDbm)) {
            clearCarAudioDeparture();
            burstStart = -1L;
            String ssid = network.connectedSsid();
            boolean entered = !networkPaused;
            networkPaused = true;
            long sequence = entered ? ++networkSuppressions : networkSuppressions;
            if (entered) KeyRuntimeHistory.INSTANCE.paused(KeyRuntimeHistory.Pause.NETWORK, nowElapsedMs);
            return new GateEvaluation(GateOutcome.PAUSED_NETWORK, entered, homeChanged, ssid,
                    networkPausedStatus(ssid), sequence);
        }
        networkPaused = false;
        return new GateEvaluation(GateOutcome.ACTIVE, false, homeChanged, "", "", 0L);
    }

    void initWakeLock(Context context, String wakeTag) {
        PowerManager power = context.getSystemService(PowerManager.class);
        if (power != null && rangingWake == null) {
            rangingWake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, wakeTag);
            rangingWake.setReferenceCounted(false);
        }
    }

    static boolean shouldRenewWake(boolean held, long nowElapsedMs, long nextWakeRenewAtMs) {
        return !held || nowElapsedMs >= nextWakeRenewAtMs;
    }

    void updateWakeLock(boolean shouldHold, long nowElapsedMs) {
        if (rangingWake == null) return;
        long lease = departure == null ? RANGE_WAKE_MS
                : Math.min(RANGE_WAKE_MS, departure.at + PowerOffDepartureGuard.WAKE_LIMIT_MS - nowElapsedMs);
        if (shouldHold && !cabin.saving() && lease > 0) {
            if (shouldRenewWake(rangingWake.isHeld(), nowElapsedMs, nextWakeRenewAtMs)) {
                rangingWake.acquire(lease);
                KeyRuntimeHistory.INSTANCE.wake(wakeTiming, nowElapsedMs, lease);
                nextWakeRenewAtMs = nowElapsedMs + WAKE_RENEW_MS;
            }
        } else {
            releaseWakeLock();
        }
    }

    void releaseWakeLock() {
        if (nextWakeRenewAtMs != 0L) {
            KeyRuntimeHistory.INSTANCE.wake(wakeTiming, SystemClock.elapsedRealtime(), 0L);
            nextWakeRenewAtMs = 0L;
        }
        if (rangingWake != null && rangingWake.isHeld()) {
            rangingWake.release();
        }
    }

    void initLocation(Context context) {
        location = new GalaxyUnlockLocation(context);
        placeLatch.resetAll();
        locationForeground = false;
        triedLocationForeground = false;
    }

    GalaxyUnlockLocation location() {
        return location;
    }

    GalaxyUnlockProfiles.Point effectivePlacePoint() {
        GalaxyUnlockProfiles.Point live = location == null ? null : location.current();
        return placeLatch.effectivePoint(live, SystemClock.elapsedRealtime());
    }

    String effectivePlaceWifiSsid() {
        NetworkSuppressionGate.WifiSnapshot snap = network.snapshot();
        return snap != null && snap.hasSsid() ? snap.ssid() : "";
    }

    void cancelInFlightLocationOnly() {
        if (location != null) location.cancelInFlight();
    }

    GalaxyUnlockProfiles.Point effectivePlugPauseLocation(boolean vehiclePlugged) {
        GalaxyUnlockProfiles.Point live = effectivePlacePoint();
        if (!vehiclePlugged) {
            stickyPluggedLocation = null;
            return live;
        }
        if (live != null) {
            stickyPluggedLocation = live;
            return live;
        }
        return stickyPluggedLocation;
    }

    void stopLocation() {
        if (location != null) location.stop();
    }

    void resetLocationState() {
        stopLocation();
        placeLatch.resetAll();
        stickyPluggedLocation = null;
        locationForeground = false;
        triedLocationForeground = false;
    }

    /**
     * Promotes the foreground service bitmask to include {@code FOREGROUND_SERVICE_TYPE_LOCATION}
     * while the app UI is visible when Wi-Fi suppression or place rules are configured (without
     * activating GPS providers), so Android 11+ continues delivering unredacted Wi-Fi SSIDs and
     * single-shot location fixes after screen-off.
     */
    void syncLocationForegroundForSuppression(Service service,
                                              GarageApp app,
                                              int noticeId,
                                              Supplier<Notification> notificationSupplier) {
        syncLocationForegroundForSuppression(service, app, noticeId, notificationSupplier, false);
    }

    void syncLocationForegroundForSuppression(Service service,
                                              GarageApp app,
                                              int noticeId,
                                              Supplier<Notification> notificationSupplier,
                                              boolean hasPlaceWifiOrRules) {
        boolean globalWifi = app != null && app.networkSuppressionEnabled()
                && !app.networkSuppressionSsids().isEmpty();
        if (service == null || app == null || (!globalWifi && !hasPlaceWifiOrRules)) {
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !GalaxyUnlockLocation.allowed(service)) {
            return;
        }
        ensureLocationForegroundIfVisible(service, app, noticeId, notificationSupplier);
    }

    private boolean ensureLocationForegroundIfVisible(Service service,
                                                      GarageApp app,
                                                      int noticeId,
                                                      Supplier<Notification> notificationSupplier) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false;
        if (locationForeground) return true;
        if (app == null || !app.phoneVisible()) {
            triedLocationForeground = false;
            return false;
        }
        if (triedLocationForeground) return false;
        triedLocationForeground = true;
        try {
            service.startForeground(noticeId, notificationSupplier.get(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                            | ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            locationForeground = true;
            return true;
        } catch (SecurityException | IllegalStateException unavailable) {
            return false;
        }
    }

    void syncLocationTracking(Service service, GarageApp app, int noticeId,
                              Supplier<Notification> notificationSupplier,
                              GalaxyUnlockProfiles profiles, boolean unlockEnabled, boolean lockEnabled,
                              boolean preparingUnlockWindow, boolean hasRecentSignal,
                              boolean suppressForHome, boolean stopWhenSignalIdle) {
        if (location == null || profiles == null) return;
        long nowElapsed = SystemClock.elapsedRealtime();
        long nowWall = System.currentTimeMillis();
        if (app != null) {
            placeLatch.bindPersistence(app.getSharedPreferences("place_anchor_latch", Context.MODE_PRIVATE), app.activeVehicleId(), nowElapsed, nowWall);
            if (profiles.hasWifiLinkedPlaces() && (app.phoneVisible() || !network.snapshot().hasSsid())) {
                network.refresh(app);
            }
        }
        if (suppressForHome) {
            location.cancelInFlight();
            location.stopPassiveTracking();
            return;
        }
        boolean anyPlaceRules = profiles.hasAnyEnabledPlaceRules(unlockEnabled, lockEnabled);
        if (!anyPlaceRules) {
            location.stop();
            placeLatch.clearLatch(true);
            if (app == null || !app.networkSuppressionEnabled() || app.networkSuppressionSsids().isEmpty()) {
                triedLocationForeground = false;
            }
            return;
        }
        String wifiSsid = effectivePlaceWifiSsid();
        long wifiKey = network.activeNetworkKey();
        LocalDateTime time = LocalDateTime.now();
        int matchedRadius = profiles.effectiveMatchedRadiusMetres(effectivePlacePoint(), wifiSsid, time);
        boolean activeSignal = hasRecentSignal || cabin.recovering(nowElapsed);
        placeLatch.onEnvironmentTick(
                carAudio.connected(),
                activeSignal,
                wifiKey,
                wifiSsid,
                profiles.selectionRevision(),
                matchedRadius,
                nowElapsed,
                nowWall);

        boolean lockRules = lockEnabled
                && (profiles.hasEnabledPlaces(ControlDirection.LOCK) || profiles.hasEnabledExclusions(ControlDirection.LOCK));
        if (cabin.saving() && !lockRules && !carAudio.connected()) {
            location.cancelInFlight();
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !GalaxyUnlockLocation.allowed(service)) {
            location.stop();
            if (app == null || !app.networkSuppressionEnabled() || app.networkSuppressionSsids().isEmpty()) {
                triedLocationForeground = false;
            }
            return;
        }
        if (!ensureLocationForegroundIfVisible(service, app, noticeId, notificationSupplier)) {
            // Even when launched in background without location-FGS promotion yet, keep any restored
            // persisted latch or Wi-Fi direct match intact without spinning up active requests.
            location.cancelInFlight();
            return;
        }
        boolean activeRulesNow = profiles.hasActivePlaceRulesAt(unlockEnabled, lockEnabled, preparingUnlockWindow, time);
        if (!activeRulesNow) {
            location.cancelInFlight();
            location.stopPassiveTracking();
            return;
        }
        // Zero-power passive listener captures pre-garage driving anchors & out-of-zone shifts.
        location.syncPassiveTracking(true, reading -> {
            long rNow = SystemClock.elapsedRealtime();
            long rWall = System.currentTimeMillis();
            String curWifi = effectivePlaceWifiSsid();
            int rad = profiles.effectiveMatchedRadiusMetres(reading.point(), curWifi, LocalDateTime.now());
            placeLatch.observePassiveReading(
                    reading.point(),
                    reading.observedAt(),
                    rNow,
                    rWall,
                    carAudio.connected() || hasRecentSignal,
                    network.activeNetworkKey(),
                    curWifi,
                    rad);
        });

        boolean wifiSatisfied = profiles.satisfiedByConnectedWifi(unlockEnabled, lockEnabled, wifiSsid, time);
        if (placeLatch.shouldRequestSingleFix(activeRulesNow, wifiSatisfied, activeSignal, carAudio.connected())) {
            location.requestSingleFix(reading -> {
                long fixNow = SystemClock.elapsedRealtime();
                long fixWall = System.currentTimeMillis();
                String curWifi = effectivePlaceWifiSsid();
                int rad = profiles.effectiveMatchedRadiusMetres(reading.point(), curWifi, LocalDateTime.now());
                placeLatch.latch(reading.point(), rad, network.activeNetworkKey(), curWifi, fixNow, fixWall);
            });
        } else {
            // Once latched, satisfied by Wi-Fi, driving on car-audio, or away from vehicle signal,
            // cancel any in-flight active location request so periodic 45s polling never runs.
            if (placeLatch.isLatched() || wifiSatisfied || (!activeSignal && stopWhenSignalIdle)) {
                location.cancelInFlight();
            }
        }
    }

    static Notification buildMonitorNotification(Context context, String channelId, String channelName,
                                                 boolean createChannel, int noticeId, String title,
                                                 String contentText, Intent stopIntent, boolean quietOnce) {
        return buildMonitorNotification(context, channelId, channelName, createChannel, noticeId,
                title, contentText, stopIntent, null, "", quietOnce);
    }

    static Notification buildMonitorNotification(Context context, String channelId, String channelName,
                                                 boolean createChannel, int noticeId, String title,
                                                 String contentText, Intent stopIntent,
                                                 Intent washIntent, String washActionLabel,
                                                 boolean quietOnce) {
        if (createChannel) {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager != null) {
                NotificationChannel channel =
                        new NotificationChannel(channelId, channelName, NotificationManager.IMPORTANCE_LOW);
                channel.setShowBadge(false);
                channel.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
                manager.createNotificationChannel(channel);
            }
        }
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent stop = PendingIntent.getService(context, noticeId, stopIntent, flags);
        PendingIntent open = GalaxyLiveIsland.openKeyPanel(context, noticeId);
        Notification.Builder builder = new Notification.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_garage)
                .setContentTitle(title)
                .setContentText(contentText)
                .setContentIntent(open)
                .setOngoing(true)
                .setVisibility(Notification.VISIBILITY_SECRET);
        if (washIntent != null && washActionLabel != null && !washActionLabel.isEmpty()) {
            PendingIntent wash = PendingIntent.getService(context, noticeId + 50, washIntent, flags);
            builder.addAction(new Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_garage), washActionLabel, wash).build());
        }
        builder.addAction(new Notification.Action.Builder(
                Icon.createWithResource(context, R.drawable.ic_garage), "停止监测", stop).build());
        if (quietOnce) {
            builder.setShowWhen(false).setOnlyAlertOnce(true);
        }
        return builder.build();
    }

    static WidgetSnapshot reconcileWidgetLock(KeyLockRefreshCoordinator refreshCoordinator,
                                              CarProximityEngine engine,
                                              KeyLockRefreshCoordinator.LockState freshState,
                                              long freshObservedWallMs,
                                              boolean cachedLockedAvailable,
                                              long cachedLockedObservedWallMs) {
        return reconcileWidgetLock(refreshCoordinator, engine, freshState, freshObservedWallMs, 0L,
                cachedLockedAvailable, cachedLockedObservedWallMs);
    }

    static WidgetSnapshot reconcileWidgetLock(KeyLockRefreshCoordinator refreshCoordinator,
                                              CarProximityEngine engine,
                                              KeyLockRefreshCoordinator.LockState freshState,
                                              long freshObservedWallMs,
                                              long liveLockEventWallMs,
                                              boolean cachedLockedAvailable,
                                              long cachedLockedObservedWallMs) {
        if (freshState != null && freshState != KeyLockRefreshCoordinator.LockState.UNKNOWN && freshObservedWallMs > 0L) {
            long effectiveWallMs = freshState == KeyLockRefreshCoordinator.LockState.UNLOCKED && liveLockEventWallMs > 0L
                    ? Math.min(freshObservedWallMs, liveLockEventWallMs)
                    : freshObservedWallMs;
            refreshCoordinator.observeWidgetSnapshot(freshState, effectiveWallMs);
            if (freshState == KeyLockRefreshCoordinator.LockState.UNLOCKED
                    && ((engine.currentApproachStartedWallMs() > 0L
                            && effectiveWallMs >= engine.currentApproachStartedWallMs())
                        || (engine.lastConfirmedLockedWallMs() > 0L
                            && effectiveWallMs > engine.lastConfirmedLockedWallMs()))) {
                engine.onFreshUnlockedObserved();
            }
            return new WidgetSnapshot(freshState, effectiveWallMs);
        }
        if (cachedLockedAvailable && cachedLockedObservedWallMs > 0L) {
            refreshCoordinator.observeWidgetSnapshot(KeyLockRefreshCoordinator.LockState.LOCKED, cachedLockedObservedWallMs);
            return new WidgetSnapshot(KeyLockRefreshCoordinator.LockState.LOCKED, cachedLockedObservedWallMs);
        }
        return new WidgetSnapshot(refreshCoordinator.preRefreshLockState(), refreshCoordinator.preRefreshLockStateAtMs());
    }

    /**
     * Checks whether a completed widget refresh delivered a genuinely post-approach lock reading,
     * rather than re-displaying an unchanged pre-approach UNLOCKED cache.
     */
    static boolean refreshSatisfiedUnlockReadback(String refreshState,
                                                  KeyLockRefreshCoordinator.LockState currentState,
                                                  long effectiveStateWallMs,
                                                  long approachStartedWallMs) {
        if (!"refreshed".equals(refreshState)) return false;
        if (currentState == KeyLockRefreshCoordinator.LockState.UNLOCKED
                && approachStartedWallMs > 0L
                && effectiveStateWallMs > 0L
                && effectiveStateWallMs < approachStartedWallMs) {
            return false;
        }
        return true;
    }

    boolean hasDisconnectLockSignal(CarProximityEngine engine, long nowElapsedMs) {
        if (arbiter.home()) return false;
        var lockPolicy = engine.activePolicy(ControlDirection.LOCK);
        var queued = lockPolicy.pending(nowElapsedMs);
        boolean pendingLock = (engine.observed() != null && engine.observed().direction() == ControlDirection.LOCK)
                || (queued != null && queued.direction() == ControlDirection.LOCK);
        boolean recentNear = (lockPolicy.lastNearAt() >= 0L
                        && nowElapsedMs - lockPolicy.lastNearAt() <= DISCONNECT_NEAR_MAX_AGE_MS)
                || (lockPolicy.visit() == GalaxyProximityPolicy.Visit.NEAR && engine.sampleFresh(nowElapsedMs));
        int smoothed = lockPolicy.smoothedRssi();
        boolean leavingSignal = lockPolicy.signalBand() == GalaxyProximityPolicy.Band.FAR
                || (smoothed != Integer.MIN_VALUE && smoothed <= engine.farDbm() + 6);
        return pendingLock || (recentNear && leavingSignal);
    }

    static final String WASH_PAUSED_NOTIFICATION_BODY = "洗车暂停中 · 自动解闭锁已暂停";

    enum StartCommand {
        LIVE_ISLAND,
        STICKY_RESTORE,
        STOP_SELECTED,
        STOP_SELF_IF_IDLE,
        TOGGLE_WASH,
        EVALUATE_WINDOW,
        START_OR_KEEP
    }

    static boolean isLiveIslandAction(String action) {
        return GalaxyLiveIsland.isDepartureAction(action)
                || GalaxyLiveIsland.CONTROL.equals(action)
                || GalaxyLiveIsland.WASH.equals(action)
                || GalaxyLiveIsland.DISMISS.equals(action);
    }

    static StartCommand classifyStartCommand(boolean hasIntent,
                                             String action,
                                             boolean selectedValid,
                                             boolean requestMatchesSelected,
                                             String stopAction,
                                             String windowAction) {
        if (!hasIntent) return StartCommand.STICKY_RESTORE;
        if (isLiveIslandAction(action)) return StartCommand.LIVE_ISLAND;
        if (stopAction != null && stopAction.equals(action)) {
            return selectedValid && requestMatchesSelected ? StartCommand.STOP_SELECTED : StartCommand.STOP_SELF_IF_IDLE;
        }
        if (!selectedValid || !requestMatchesSelected) return StartCommand.STOP_SELF_IF_IDLE;
        if (ACTION_TOGGLE_WASH.equals(action)) return StartCommand.TOGGLE_WASH;
        if (windowAction != null && windowAction.equals(action)) return StartCommand.EVALUATE_WINDOW;
        return StartCommand.START_OR_KEEP;
    }

    static boolean toggleWashMode(GalaxyWashMode washMode) {
        if (washMode == null) return false;
        if (washMode.state() > 0L) washMode.resume();
        else washMode.start();
        return true;
    }

    static String washNotificationBody(long activeWash, String defaultBody) {
        return activeWash > 0L ? WASH_PAUSED_NOTIFICATION_BODY : defaultBody;
    }

    @android.annotation.TargetApi(Build.VERSION_CODES.S)
    static boolean startConnectedDeviceForeground(Service service, int noticeId, Notification notification) {
        try {
            service.startForeground(noticeId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            return true;
        } catch (SecurityException | IllegalStateException unavailable) {
            return false;
        }
    }

    static void registerClockAndScreenReceiver(Context context, BroadcastReceiver receiver) {
        var filter = new IntentFilter(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        filter.addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            context.registerReceiver(receiver, filter);
        }
    }

    static void registerBluetoothStateReceiver(Context context, BroadcastReceiver receiver, Handler handler) {
        var filter = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        String senderPermission = android.Manifest.permission.BLUETOOTH_PRIVILEGED;
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, senderPermission, handler, Context.RECEIVER_EXPORTED);
        } else {
            context.registerReceiver(receiver, filter, senderPermission, handler);
        }
    }

    static void safeUnregisterReceiver(Context context, BroadcastReceiver receiver) {
        if (context == null || receiver == null) return;
        try {
            context.unregisterReceiver(receiver);
        } catch (IllegalArgumentException ignored) {
        }
    }

    static PendingIntent cancelWindowAlarm(Context context, PendingIntent alarm) {
        if (alarm != null && context != null) {
            AlarmManager alarms = context.getSystemService(AlarmManager.class);
            if (alarms != null) alarms.cancel(alarm);
        }
        return null;
    }

    static boolean isVehicleDriving(GalaxyWidgets widgets, long nowWallMs, boolean checkUpperBound) {
        var card = widgets == null ? null : widgets.primary();
        if (card == null) return false;
        long observedAt = widgets.freshLockObservedAt(card, nowWallMs);
        if (observedAt <= 0L || (checkUpperBound && observedAt > nowWallMs)) return false;
        return widgets.read().motion().contains("行驶");
    }
}
