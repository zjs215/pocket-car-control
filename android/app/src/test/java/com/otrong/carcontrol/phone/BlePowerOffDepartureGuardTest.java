package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;
import android.os.BatteryManager;

import com.otrong.carcontrol.phone.DepartureWalkDetector.WalkCadenceTracker;
import com.otrong.carcontrol.phone.DepartureWalkDetector.WalkGateState;
import com.otrong.carcontrol.phone.GenericKeyCarAudioMonitor.DepartureDecision;
import com.otrong.carcontrol.phone.GenericKeyCarAudioMonitor.DepartureMode;
import com.otrong.carcontrol.phone.PowerOffDepartureGuard.DoorReading;
import com.otrong.carcontrol.phone.PowerOffDepartureGuard.Source;
import com.otrong.carcontrol.phone.TopHeaderAndCarAudioPolicy.CarAudioBinding;

import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;

import static com.otrong.carcontrol.phone.GenericKeyCarAudioMonitor.DepartureDecision.*;
import static org.junit.Assert.*;

/** Virtual time, fake sensor events and widget readings only. */
public final class BlePowerOffDepartureGuardTest {
    private static final long EXIT = 100_000L;
    private static final String ADDRESS = "00:11:22:33:44:55";
    private static final GalaxyUnlockProfiles.Choice PLAN =
            GalaxyUnlockProfiles.fallback(GalaxyProximityPolicy.NEAR_DBM);
    private static final WalkGateState STILL = WalkGateState.HOLDING_STATIONARY_OR_NEARBY;
    private static final WalkGateState WALKED = WalkGateState.CONFIRMED_WALK_AWAY;
    private static final WalkGateState NO_SENSOR = WalkGateState.DEGRADED_NO_SENSOR;

    private static CarProximityEngine engine() {
        CarProximityEngine engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        engine.syncSettings(1L, 1_000L);
        return engine;
    }

    private static PowerOffDepartureGuard trip(Source source, DepartureMode mode, int delay) {
        return new PowerOffDepartureGuard(source, EXIT, 7L, "A", PLAN, mode, delay);
    }

    private static DepartureDecision decide(PowerOffDepartureGuard trip, long age, WalkGateState state) {
        return decide(trip, age, state, "已停车", 1L);
    }

    private static DepartureDecision decide(PowerOffDepartureGuard trip, long age, WalkGateState state,
                                             String text, long reportedAt) {
        return trip.evaluate(EXIT + age, false, state, () -> new DoorReading(text, reportedAt));
    }

    private static void disconnect(ProximityMonitorRuntime runtime, long duration) throws Exception {
        Method change = GenericKeyCarAudioMonitor.class.getDeclaredMethod(
                "updateConnected", boolean.class, long.class, boolean.class);
        change.setAccessible(true);
        change.invoke(runtime.carAudio, true, EXIT - duration, false);
        change.invoke(runtime.carAudio, false, EXIT, false);
    }

    private static ProximityMonitorRuntime arm(CarProximityEngine engine) throws Exception {
        ProximityMonitorRuntime runtime = new ProximityMonitorRuntime();
        runtime.observeBleNearForCarAudio(-62, -85, EXIT - 100L);
        disconnect(runtime, 5_000L);
        assertTrue(runtime.acceptAudioDisconnect(engine, PLAN, new CarAudioBinding(ADDRESS, "demo"),
                "A", 7L, EXIT));
        assertNotNull(runtime.departure());
        return runtime;
    }

    @Test public void shieldedAwayVisitRearmsAndOnlyNewNonFarBleCanHandOff() throws Exception {
        CarProximityEngine engine = engine();
        GalaxyProximityPolicy policy = engine.activePolicy(ControlDirection.LOCK);
        policy.armFromConfirmedFar(PLAN);
        assertEquals(GalaxyProximityPolicy.Visit.AWAY, policy.visit());
        ProximityMonitorRuntime runtime = arm(engine);
        PowerOffDepartureGuard guard = runtime.departure();
        assertEquals(GalaxyProximityPolicy.Visit.NEAR, policy.visit());
        assertEquals(EXIT, policy.lastNearAt());
        assertNull(policy.pending(EXIT));
        assertNull(policy.signalBand());
        assertTrue(runtime.inDisconnectBurst(EXIT + 14_999L));
        assertFalse(runtime.inDisconnectBurst(EXIT + 15_000L));
        assertFalse(runtime.bleReturned(guard, EXIT + 1L));
        runtime.observeVerifiedKeySample(engine, -85, EXIT + 1_000L);
        assertFalse(runtime.bleReturned(guard, EXIT + 1_000L));
        engine.resetRangingAfterDisconnect(EXIT + 1_200L);
        long returned = EXIT + 12_000L;
        runtime.observeVerifiedKeySample(engine, -72, returned);
        assertTrue(runtime.bleReturned(guard, returned));
        assertEquals(HANDOFF_TO_BLE_NEAR, runtime.advanceDeparture(engine, returned, WALKED,
                () -> { throw new AssertionError("BLE handoff wins even at the instant of release"); }));
        assertEquals(GalaxyProximityPolicy.Visit.NEAR, engine.activePolicy(ControlDirection.LOCK).visit());
        assertFalse(runtime.hasPendingCarAudioDeparture());
        assertEquals(HANDOFF_TO_BLE_NEAR, decide(guard, 100_000L, WALKED));
    }

    @Test public void shortAudioFlapCannotRearmAndSuppressOnlyHasNoCountdown() throws Exception {
        CarProximityEngine engine = engine();
        ProximityMonitorRuntime runtime = new ProximityMonitorRuntime();
        CarAudioBinding suppress = new CarAudioBinding(ADDRESS, "test", DepartureMode.SUPPRESS_ONLY, 30);
        engine.activePolicy(ControlDirection.LOCK).armFromConfirmedFar(PLAN);
        disconnect(runtime, 4_999L);
        assertFalse(runtime.acceptAudioDisconnect(engine, PLAN, suppress, "A", 1L, EXIT));
        assertFalse(runtime.inDisconnectBurst(EXIT));
        assertEquals(GalaxyProximityPolicy.Visit.AWAY, engine.activePolicy(ControlDirection.LOCK).visit());
        disconnect(runtime, 25_000L);
        assertTrue(runtime.acceptAudioDisconnect(engine, PLAN, suppress, "A", 1L, EXIT));
        assertTrue(runtime.inDisconnectBurst(EXIT));
        assertEquals(GalaxyProximityPolicy.Visit.NEAR, engine.activePolicy(ControlDirection.LOCK).visit());
        assertFalse(runtime.hasPendingCarAudioDeparture());
        assertEquals(NONE, decide(trip(Source.AUDIO, DepartureMode.SUPPRESS_ONLY, 15), 60_000L, WALKED));
        assertFalse(trip(Source.NEAR_GATT, DepartureMode.SMART_WALK_AWAY, 30).matchesSettings(suppress));
    }

    @Test public void fixedDelayUsesEachExactDeadlineAndRemainsBleCancellable() {
        for (int seconds : new int[]{15, 30, 60}) {
            long bound = seconds * 1_000L;
            PowerOffDepartureGuard guard = trip(Source.AUDIO, DepartureMode.FIXED_DELAY, seconds);
            assertFalse(guard.needsWalk(EXIT + 1L));
            assertEquals(WAIT_FOR_GRACE, decide(guard, bound - 1L, WALKED));
            assertEquals(TRIGGER_DEPARTURE_LOCK, decide(guard, bound, STILL));
            assertTrue(guard.ready(EXIT + bound));
            assertFalse(guard.ready(EXIT + bound + 12_001L));
            assertEquals(HANDOFF_TO_BLE_NEAR, guard.evaluate(EXIT + bound + 1L, true, WALKED, () -> DoorReading.UNKNOWN));
            assertFalse(guard.ready(EXIT + bound + 1L));
        }
    }

    @Test public void perVehicleSettingsRoundTripWithoutChangingLegacyBindingOrOtherVehicle() {
        SharedPreferences prefs = new GenericBluetoothKeyTest.InMemoryPreferences().asSharedPreferences();
        prefs.edit().putString(GenericKeyAutomation.KEY_CAR_AUDIO_ADDRESS, ADDRESS).apply();
        CarAudioBinding legacy = TopHeaderAndCarAudioPolicy.resolveForVehicle(prefs, "A", BrandConfig.ZEEKR, true);
        assertEquals(ADDRESS, legacy.address());
        assertEquals(DepartureMode.SMART_WALK_AWAY, legacy.departureMode());
        assertEquals(30, legacy.fixedDelaySec());
        assertEquals(legacy, legacy.withDepartureSettings("{}"));
        assertEquals(legacy, legacy.withDepartureSettings("broken"));
        assertEquals(legacy, legacy.withDepartureSettings("{\"departureMode\":\"invalid\",\"fixedDelaySec\":45}"));
        TopHeaderAndCarAudioPolicy.saveDepartureSettings(prefs, "A", DepartureMode.FIXED_DELAY, 60);
        TopHeaderAndCarAudioPolicy.saveDepartureSettings(prefs, "B", DepartureMode.SUPPRESS_ONLY, 15);
        CarAudioBinding saved = TopHeaderAndCarAudioPolicy.resolveForVehicle(prefs, "A", BrandConfig.ZEEKR, true);
        assertEquals(legacy.address(), saved.address());
        assertEquals(DepartureMode.FIXED_DELAY, saved.departureMode());
        assertEquals(60, saved.fixedDelaySec());
        CarAudioBinding other = TopHeaderAndCarAudioPolicy.resolveForVehicle(prefs, "B", BrandConfig.ZEEKR, false);
        assertEquals(DepartureMode.SUPPRESS_ONLY, other.departureMode());
        assertEquals(15, other.fixedDelaySec());
        assertTrue(prefs.getString("vehicleCarAudio.v1.A", "").contains("fixed_delay"));
        assertEquals(30, new CarAudioBinding(ADDRESS, "test", DepartureMode.FIXED_DELAY, -1).fixedDelaySec());
    }

    private static void peak(WalkCadenceTracker tracker, long at, float high) {
        tracker.onLinearAcceleration(at - 70, .1f);
        tracker.onLinearAcceleration(at, high);
        tracker.onLinearAcceleration(at + 70, .2f);
    }

    @Test public void doorSlamHandlingShakingAndShortWalkCannotReleaseGate() {
        WalkCadenceTracker tracker = new WalkCadenceTracker(0);
        peak(tracker, 100, 3.5f);
        for (int i = 0; i < 8; i++) peak(tracker, 2_800 + i * 2_200, 1.8f);
        for (int i = 0; i < 40; i++) peak(tracker, 22_000 + i * 200, 2.4f);
        assertEquals(WalkGateState.HOLDING_STATIONARY_OR_NEARBY, tracker.evaluate(30_000));
        for (int i = 0; i < 5; i++) peak(tracker, 33_000 + i * 520, 2f);
        assertEquals(WalkGateState.HOLDING_STATIONARY_OR_NEARBY, tracker.evaluate(36_000));
        for (int i = 0; i < 30; i++) peak(tracker, 38_000 + i * 500, 1.1f);
        assertEquals(WalkGateState.HOLDING_STATIONARY_OR_NEARBY, tracker.evaluate(55_000));
        assertEquals(WalkGateState.HOLDING_STATIONARY_OR_NEARBY, tracker.evaluate(119_999));
        assertEquals(WalkGateState.ABANDONED_DWELL_TIMEOUT, tracker.evaluate(120_000));
    }

    @Test public void nineStepsMustSpanEnoughTimeAndWaitForGrace() {
        WalkCadenceTracker tracker = new WalkCadenceTracker(0);
        for (int i = 0; i < 9; i++) peak(tracker, 100 + i * 520, 1.6f);
        assertEquals(9, tracker.totalValidSteps());
        assertEquals(4_160L, tracker.spanMs());
        assertEquals(WalkGateState.WAITING_MIN_GRACE, tracker.evaluate(7_999));
        assertEquals(WalkGateState.CONFIRMED_WALK_AWAY, tracker.evaluate(8_000));
        WalkCadenceTracker shortSpan = new WalkCadenceTracker(0);
        for (int i = 0; i < 9; i++) shortSpan.onHardwareStep(5_000 + i * 350);
        assertEquals(WalkGateState.HOLDING_STATIONARY_OR_NEARBY, shortSpan.evaluate(8_100));
    }

    @Test public void splitWalkNeedsThirteenStepsIncludingRecentActivity() {
        WalkCadenceTracker tracker = new WalkCadenceTracker(0);
        for (int i = 0; i < 6; i++) tracker.onHardwareStep(100 + i * 520);
        for (int i = 0; i < 6; i++) tracker.onHardwareStep(5_700 + i * 520);
        assertEquals(WalkGateState.HOLDING_STATIONARY_OR_NEARBY, tracker.evaluate(8_400));
        tracker.onHardwareStep(8_820);
        assertEquals(WalkGateState.CONFIRMED_WALK_AWAY, tracker.evaluate(8_820));
        assertEquals(WalkGateState.HOLDING_STATIONARY_OR_NEARBY, tracker.evaluate(15_000));
        tracker.onHardwareStep(70_000);
        assertEquals(WalkGateState.HOLDING_STATIONARY_OR_NEARBY, tracker.evaluate(70_000));
        assertEquals(0, tracker.totalValidSteps());
    }

    @Test public void onlyPhysicalDoorsAndLidsBlockDeparture() {
        for (String token : new String[]{"车门未关", "车门开启", "后备箱开启", "后备厢未关", "前备箱未关",
                "前备厢未关", "尾门：开启", "引擎盖未关", "机盖未关", "车窗透气  右后门未关严"}) {
            assertTrue(token, SmartVehicleAlerts.detectDoorOrTrunkAjar(token));
        }
        assertFalse(SmartVehicleAlerts.detectDoorOrTrunkAjar(null));
        assertFalse(SmartVehicleAlerts.detectDoorOrTrunkAjar("车窗透气 天窗未关 车锁未关 车门已关闭"));
        assertFalse(SmartVehicleAlerts.detectDoorOrTrunkAjar("开启后备箱"));
    }

    @Test public void unavailableSensorFallsBackAtThirtySecondsOnlyAfterDoorCheck() {
        assertEquals(2_500L, DepartureWalkDetector.FIRST_FRAME_TIMEOUT_MS);
        for (Source source : new Source[]{Source.AUDIO, Source.NEAR_GATT}) {
            PowerOffDepartureGuard guard = trip(source, DepartureMode.SMART_WALK_AWAY, 30);
            assertEquals(WAIT_FOR_GRACE, decide(guard, 29_999L, NO_SENSOR));
            assertTrue(guard.noticeText().contains("30 秒"));
            assertEquals(TRIGGER_DEPARTURE_LOCK, decide(guard, 30_000L, NO_SENSOR, "车窗透气", 10L));
            assertFalse(guard.needsWalk(EXIT + 30_001L));
            PowerOffDepartureGuard blocked = trip(source, DepartureMode.SMART_WALK_AWAY, 30);
            assertEquals(DEFERRED_DOOR_AJAR, decide(blocked, 30_000L, NO_SENSOR, "后备箱开启", 10L));
            assertFalse(blocked.ready(EXIT + 30_000L));
        }
    }

    @Test public void stationaryTimeoutEndsTripAndPreventsLateLock() throws Exception {
        CarProximityEngine engine = engine();
        ProximityMonitorRuntime runtime = arm(engine);
        PowerOffDepartureGuard guard = runtime.departure();
        assertTrue(guard.needsWalk(EXIT));
        assertEquals(WAIT_WALK_AWAY, decide(guard, 7_999L, WALKED));
        assertEquals(WAIT_WALK_AWAY, decide(guard, 119_999L, STILL));
        assertEquals(ABANDON, runtime.advanceDeparture(engine, EXIT + 120_000L, STILL, () -> DoorReading.UNKNOWN));
        assertFalse(guard.needsWalk(EXIT + 120_000L));
        assertEquals(ABANDON, decide(guard, 120_001L, WALKED));
        assertTrue(runtime.isCarAudioDepartureLatched());
        assertFalse(runtime.hasPendingCarAudioDeparture());
        assertFalse(runtime.skipDeparture(engine, EXIT + 120_001L));
    }

    @Test public void strongGattCliffGetsSixSecondRescanWhileFadedLinkKeepsFastExpiry() {
        ProximityMonitorRuntime runtime = new ProximityMonitorRuntime();
        CarProximityEngine engine = engine();
        long at = 10_000L;
        for (int i = 0; i < 5; i++, at += 500L) {
            assertTrue(engine.recordSample(new CarTransport.Sample(ADDRESS, -62, at, at, "connection"),
                    true, true, true, () -> PLAN));
        }
        assertTrue(ProximityMonitorRuntime.isNearKeyCliff(engine, at));
        assertFalse(runtime.hasDisconnectLockSignal(engine, at));
        assertFalse(ProximityMonitorRuntime.isNearKeyCliff(engine, at + 10_000L));
        PowerOffDepartureGuard strong = trip(Source.NEAR_GATT, DepartureMode.SMART_WALK_AWAY, 30);
        assertFalse(strong.needsWalk(EXIT + 5_999L));
        assertEquals(WAIT_FOR_GRACE, decide(strong, 5_999L, STILL));
        assertTrue(strong.needsWalk(EXIT + 6_000L));
        assertEquals(WAIT_WALK_AWAY, decide(strong, 6_000L, STILL));
        assertEquals(WAIT_WALK_AWAY, decide(strong, 12_000L, STILL));
        assertEquals(TRIGGER_DEPARTURE_LOCK, decide(strong, 13_000L, WALKED));
        runtime.observeBleNearForCarAudio(-88, -85, EXIT + 5_900L);
        assertTrue(runtime.bleReturned(trip(Source.NEAR_GATT, DepartureMode.SMART_WALK_AWAY, 30), EXIT + 6_000L));
        for (int i = 0; i < 10; i++, at += 600L) {
            assertTrue(engine.recordSample(new CarTransport.Sample(ADDRESS, -86, at, at, "connection"),
                    true, true, true, () -> PLAN));
        }
        assertFalse(ProximityMonitorRuntime.isNearKeyCliff(engine, at));
        assertTrue(runtime.hasDisconnectLockSignal(engine, at));
        PowerOffDepartureGuard faded = trip(Source.FAR_GATT, DepartureMode.SMART_WALK_AWAY, 30);
        assertFalse(faded.needsWalk(EXIT));
        assertEquals(TRIGGER_DEPARTURE_LOCK, decide(faded, 0L, STILL));
        assertTrue(faded.ready(EXIT + 12_000L));
        assertEquals(ABANDON, decide(faded, 12_001L, STILL));
    }

    @Test public void doorInterlockNeedsFreshClosedReadingAndFourStableSeconds() {
        PowerOffDepartureGuard guard = trip(Source.AUDIO, DepartureMode.SMART_WALK_AWAY, 30);
        assertEquals(DEFERRED_DOOR_AJAR, decide(guard, 8_000L, WALKED, "后备箱开启", 100L));
        assertTrue(guard.takeRefresh());
        assertFalse(guard.takeRefresh());
        assertFalse(guard.needsWalk(EXIT + 8_001L));
        assertEquals(DEFERRED_DOOR_AJAR, decide(guard, 10_000L, STILL, "车门已关闭", 100L));
        assertEquals(DEFERRED_DOOR_AJAR, decide(guard, 16_000L, STILL, "状态未知", 110L));
        assertEquals(DEFERRED_DOOR_AJAR, decide(guard, 21_000L, STILL, "", 120L));
        assertEquals(DEFERRED_DOOR_AJAR, decide(guard, 22_000L, STILL, "车辆正常", 130L));
        assertEquals(DEFERRED_DOOR_AJAR, decide(guard, 25_999L, STILL, "车辆正常", 130L));
        assertEquals(DEFERRED_DOOR_AJAR, decide(guard, 26_000L, STILL, "尾门开启", 140L));
        assertFalse(guard.takeRefresh());
        assertEquals(DEFERRED_DOOR_AJAR, decide(guard, 27_000L, STILL, "车窗透气", 150L));
        assertEquals(TRIGGER_DEPARTURE_LOCK, decide(guard, 31_000L, STILL, "车窗透气", 150L));
        assertTrue(guard.doorsStillClear(new DoorReading("车窗透气", 150L)));
        assertFalse(guard.doorsStillClear(DoorReading.UNKNOWN));
        assertFalse(guard.doorsStillClear(new DoorReading("前备箱开启", 160L)));
    }

    @Test public void ajarTimeoutIsMeasuredFromDisconnectForEverySource() {
        for (Source source : Source.values()) {
            PowerOffDepartureGuard guard = trip(source, DepartureMode.SMART_WALK_AWAY, 30);
            assertEquals(DEFERRED_DOOR_AJAR, decide(guard, 10_000L, WALKED, "车门未关", 1L));
            assertEquals(DEFERRED_DOOR_AJAR, decide(guard, 179_999L, STILL, "车门未关", 2L));
            assertEquals(ABANDON, decide(guard, 180_000L, STILL, "已关闭", 3L));
            assertFalse(guard.ready(EXIT + 180_000L));
        }
    }

    @Test public void skipIsBoundToOneSessionAndTripAndSuppressesPocketReentry() throws Exception {
        assertTrue(ProximityMonitorRuntime.isLiveIslandAction(GalaxyLiveIsland.SKIP_DEPARTURE));
        assertTrue(ProximityMonitorRuntime.isLiveIslandAction(GalaxyLiveIsland.LOCK_DEPARTURE));
        assertFalse(GalaxyLiveIsland.isDepartureAction(GalaxyLiveIsland.CONTROL));
        CarProximityEngine engine = engine();
        ProximityMonitorRuntime runtime = arm(engine);
        PowerOffDepartureGuard guard = runtime.departure();
        assertEquals(WAIT_WALK_AWAY, decide(guard, 10_000L, STILL));
        GalaxyLiveIsland.DepartureControls controls = new GalaxyLiveIsland.DepartureControls();
        String token = controls.sync(22L, guard);
        assertNotNull(token);
        assertFalse(controls.consume(23L, guard, token, EXIT + 10_000L));
        assertFalse(controls.consume(22L, trip(Source.AUDIO, DepartureMode.SMART_WALK_AWAY, 30), token, EXIT + 10_000L));
        assertFalse(controls.consume(22L, guard, "old", EXIT + 10_000L));
        assertTrue(controls.consume(22L, guard, token, EXIT + 10_000L));
        assertFalse(controls.consume(22L, guard, token, EXIT + 10_000L));
        assertTrue(runtime.skipDeparture(engine, EXIT + 10_000L));
        assertTrue(engine.isPocketSuppressed());
        assertTrue(runtime.isCarAudioDepartureLatched());
        assertNull(runtime.departure());
        runtime.observeVerifiedKeySample(engine, -61, EXIT + 10_100L);
        assertTrue(runtime.isCarAudioDepartureLatched());
        runtime.resetSessionCarAudioState();
        assertFalse(runtime.isCarAudioDepartureLatched());
    }

    @Test public void environmentAndManualSettingsChangesInvalidatePriorDecisions() throws Exception {
        ProximityMonitorRuntime runtime = arm(engine());
        PowerOffDepartureGuard guard = runtime.departure();
        assertFalse(guard.matchesSettings(new CarAudioBinding(ADDRESS, "demo", DepartureMode.SUPPRESS_ONLY, 15)));
        assertFalse(guard.matchesSettings(new CarAudioBinding(ADDRESS, "demo", DepartureMode.FIXED_DELAY, 30)));
        runtime.charging.updatePlug(BatteryManager.BATTERY_PLUGGED_USB);
        runtime.evaluateEnvironment(true, false, false, Collections.<String>emptyList(), -75, true, true, EXIT + 5L);
        assertNull(runtime.departure());
        assertFalse(runtime.inDisconnectBurst(EXIT + 5L));
        runtime = arm(engine());
        runtime.network.updateSnapshot(new NetworkSuppressionGate.WifiSnapshot("Garage", -60, true));
        runtime.evaluateEnvironment(false, true, true, Collections.singletonList("Garage"), -75, true, false, EXIT + 6L);
        assertTrue(runtime.arbiter.home());
        assertNull(runtime.departure());
        assertFalse(runtime.inDisconnectBurst(EXIT + 6L));
    }

    @Test public void confirmationRetainsOnlyTheDispatchedTripUntilExpiryOrNewEvidence() throws Exception {
        CarProximityEngine engine = engine();
        ProximityMonitorRuntime runtime = arm(engine);
        PowerOffDepartureGuard guard = runtime.departure();
        assertFalse(runtime.holdsDeparturePermit(guard, EXIT + 7_999L));
        assertEquals(TRIGGER_DEPARTURE_LOCK, runtime.advanceDeparture(engine, EXIT + 8_000L, WALKED,
                () -> new DoorReading("已停车", 100L)));
        assertTrue(runtime.holdsDeparturePermit(guard, EXIT + 8_000L));
        runtime.finishDepartureDispatch(guard, "dispatched");
        assertNull(runtime.departure());
        assertTrue(runtime.holdsDeparturePermit(guard, EXIT + 8_500L));
        assertFalse(runtime.holdsDeparturePermit(trip(Source.AUDIO, DepartureMode.SMART_WALK_AWAY, 30), EXIT + 8_500L));
        assertFalse(runtime.holdsDeparturePermit(guard, EXIT + 20_001L));
        runtime.observeVerifiedKeySample(engine, -70, EXIT + 9_000L);
        assertFalse(runtime.holdsDeparturePermit(guard, EXIT + 9_000L));
        runtime.resetSessionCarAudioState();
        assertFalse(runtime.holdsDeparturePermit(guard, EXIT + 9_100L));
        runtime = arm(engine);
        guard = runtime.departure();
        decide(guard, 10_000L, WALKED);
        runtime.finishDepartureDispatch(guard, "blocked");
        assertFalse(runtime.holdsDeparturePermit(guard, EXIT + 10_001L));
    }

    @Test public void oneSpuriousPeakCannotResetRealCadenceOrCountAsAnotherStep() {
        WalkCadenceTracker tracker = new WalkCadenceTracker(0L);
        for (int i = 0; i < 9; i++) {
            tracker.onHardwareStep(3_000L + i * 520L);
            if (i == 4) tracker.onHardwareStep(3_100L + i * 520L);
        }
        assertEquals(9, tracker.totalValidSteps());
        assertEquals(WALKED, tracker.evaluate(8_000L));
        tracker.onHardwareStep(10_000L);
        assertEquals(STILL, tracker.evaluate(10_500L));
        tracker.onLinearAcceleration(10_600L, Float.NaN);
        tracker.onLinearAcceleration(10_700L, Float.POSITIVE_INFINITY);
        assertEquals(STILL, tracker.evaluate(11_000L));
    }

    @Test public void diagnosticsRetainTripMarkersAndSessionIsolation() {
        FeedbackDiagnosticProbes.BleLifecycleEventRing ring = new FeedbackDiagnosticProbes.BleLifecycleEventRing();
        String[] markers = {FeedbackDiagnosticProbes.MARKER_AUDIO_DISC_REARM, FeedbackDiagnosticProbes.MARKER_WALK_START,
                FeedbackDiagnosticProbes.MARKER_WALK_LOCK, FeedbackDiagnosticProbes.MARKER_AJAR_DEFER,
                FeedbackDiagnosticProbes.MARKER_WALK_TIMEOUT};
        for (int i = 0; i < markers.length; i++) {
            ring.recordEvent(EXIT + i, "GENERIC_KEY", 9L, markers[i], i == 2 ? "steps=9,spanMs=4160" : "");
        }
        ring.recordEvent(EXIT + 9L, "LYNK_KEY", 10L, markers[0], "");
        List<FeedbackDiagnosticProbes.BleLifecycleEvent> events = ring.snapshot(EXIT + 10L);
        assertEquals(6, events.size());
        for (int i = 0; i < markers.length; i++) {
            assertEquals(markers[i], events.get(i).marker());
            assertEquals(9L, events.get(i).sessionId());
        }
        assertTrue(events.get(2).detail().contains("steps=9"));
        assertEquals(10L, events.get(5).sessionId());
    }

    private static String source(String name) throws IOException {
        Path folder = Paths.get("").toAbsolutePath();
        while (folder != null) {
            Path file = folder.resolve("android/app/src/main/java/com/otrong/carcontrol/phone/" + name + ".java");
            if (Files.isRegularFile(file)) return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            folder = folder.getParent();
        }
        throw new IOException("Missing source for " + name);
    }

    @Test public void allServicesUseTheSameTripGatesAndNotificationActions() throws IOException {
        for (String name : new String[]{"GalaxyProximityService", "LynkKeyService", "GenericKeyService"}) {
            String service = source(name);
            for (String call : new String[]{"runtime.prepareDeparture(", "runtime.armKeyDisconnect(",
                    "runtime.observeVerifiedKeySample(", "runtime.evaluateDeparture(app, engine, now)",
                    "runtime.canDispatchDeparture(app, guard)", "runtime.finishDepartureDispatch(guard, result.state())",
                    "runtime.handleDepartureAction(", "liveIsland.updateDeparture(", "runtime.inDisconnectBurst(",
                    "runtime.filterProposalForInCabinAudio(", "runtime.clearCarAudioDeparture()"}) {
                assertTrue(name + " missing " + call, service.contains(call));
            }
            assertFalse(name, service.contains("new DepartureWalkDetector("));
            assertFalse(name, service.contains("new PendingDisconnectLock("));
        }
        for (String name : new String[]{"GenericKeyBroadcast", "LynkKeyBroadcast"}) {
            String scan = source(name);
            assertTrue(name, scan.contains("triggerPostAudioDisconnectBurst("));
            assertTrue(name, scan.contains("POST_DISCONNECT_BURST_MS"));
            assertTrue(name, scan.contains("budget.nextStartAt("));
        }
        assertTrue(source("GenericKeyBroadcast").contains("Sensitivity.POWER_SAVE"));
        assertTrue(source("GenericKeyBindDialog").contains("departurePicker.save(app)"));
        assertTrue(source("KeySetupWizardDialog").contains("departurePicker.save(app)"));
        String detector = source("DepartureWalkDetector");
        assertTrue(detector.contains("Sensor.TYPE_LINEAR_ACCELERATION"));
        assertTrue(detector.contains("Sensor.TYPE_ACCELEROMETER"));
        assertFalse(detector.contains("Sensor.TYPE_STEP_"));
        assertTrue(detector.contains("unregisterListener("));
        assertTrue(source("ProximityMonitorRuntime").contains("PowerOffDepartureGuard.WAKE_LIMIT_MS"));
        assertTrue(source("GalaxyLiveIsland").contains(".setAuthenticationRequired(!skip)"));
    }
}
