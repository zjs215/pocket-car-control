package com.otrong.carcontrol.phone;

import android.os.BatteryManager;

import com.otrong.carcontrol.phone.CabinPowerPolicy.Evidence;
import com.otrong.carcontrol.phone.GalaxyKeyLockDeliveryPolicy.LockEvidence;

import org.junit.Test;

import java.util.List;

import static com.otrong.carcontrol.phone.CabinPowerPolicy.Mode.LOW_POWER;
import static com.otrong.carcontrol.phone.CabinPowerPolicy.Mode.NORMAL;
import static com.otrong.carcontrol.phone.CabinPowerPolicy.Mode.PAUSED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class CabinPowerPolicyTest {
    private static final long CONNECT = 1_000L;
    private static final long STABLE = CONNECT + GenericKeyCarAudioMonitor.STABLE_IN_CABIN_CONNECTED_MS;

    private static CabinPowerPolicy connected() {
        var policy = new CabinPowerPolicy();
        policy.observeAudio(true, CONNECT, CONNECT);
        return policy;
    }

    @Test public void screenOffApproachAndFallbackAclNeverReduceDiscovery() {
        var policy = new CabinPowerPolicy();
        assertEquals(NORMAL, policy.evaluate(60_000, false, Evidence.UNLOCKED));
        // A BLE/ACL link can be reported as "connected" before the driver gets in.
        policy.observeAudio(true, -1, CONNECT);
        assertEquals(NORMAL, policy.evaluate(60_000, false, Evidence.UNLOCKED));
        policy.observeAudio(true, 60_000, 60_000);
        assertEquals(NORMAL, policy.evaluate(64_999, false, Evidence.UNLOCKED));
        assertEquals(NORMAL, policy.evaluate(65_000, false, Evidence.UNKNOWN));
        assertEquals(NORMAL, policy.evaluate(600_000, false, Evidence.UNKNOWN));
        policy.observeAudio(false, -1, 601_000);
        assertFalse(policy.recovering(601_000));
        assertEquals(500, policy.tickDelay(601_000, 500, false));
        assertEquals(15_000, policy.tickDelay(601_000, 15_000, false));
    }

    @Test public void evidenceMustBeFreshAndFromThisApproach() {
        long wall = 1_000_000;
        assertFalse(CabinPowerPolicy.freshForApproach(wall, 0, wall));
        assertFalse(CabinPowerPolicy.freshForApproach(wall - 101, wall - 100, wall));
        assertFalse(CabinPowerPolicy.freshForApproach(wall + 1, wall - 100, wall));
        assertFalse(CabinPowerPolicy.freshForApproach(wall - 90_001, wall - 100_000, wall));
        assertEquals(Evidence.UNKNOWN,
                CabinPowerPolicy.evidence(LockEvidence.UNKNOWN, 0, wall, wall, false, false));
        assertTrue(CabinPowerPolicy.freshForApproach(wall - 90_000, wall - 90_000, wall));
    }

    @Test public void autoLockAtSpeedRetainsLowPowerAndFresherParkingLockExits() {
        var policy = connected();
        var lock = new LockEvidence(true, true, 10_000);
        var moving = CabinPowerPolicy.evidence(lock, 10_000, 8_000, 12_000, false, false);
        assertEquals(Evidence.DRIVING, moving);
        assertEquals(LOW_POWER, policy.evaluate(STABLE, false, moving));
        var parked = CabinPowerPolicy.evidence(lock, 9_999, 8_000, 12_000, false, false);
        assertEquals(Evidence.LOCKED, parked);
        assertEquals(NORMAL, policy.evaluate(STABLE + 1, false, parked));
        assertEquals(Evidence.LOCKED, CabinPowerPolicy.evidence(LockEvidence.CONFLICT, 10_000,
                8_000, 12_000, false, true));
        assertTrue(CabinPowerPolicy.reportsDriving(" 行驶中 "));
        assertFalse(CabinPowerPolicy.reportsDriving("停止行驶"));
        assertFalse(CabinPowerPolicy.reportsDriving("未行驶"));
        assertFalse(CabinPowerPolicy.reportsDriving("预计还可行驶 150 km"));
        assertFalse(CabinPowerPolicy.reportsDriving(null));
    }

    @Test public void unlockOnlyPausesButCannotExtendPauseByPollingOrBriefWork() {
        var policy = connected();
        assertEquals(NORMAL, policy.evaluate(STABLE - 1, false, Evidence.UNLOCKED));
        assertEquals(PAUSED, policy.evaluate(STABLE, false, Evidence.UNLOCKED));
        assertTrue(policy.status().contains("暂停"));
        assertEquals(5_000, policy.tickDelay(STABLE, 500, true));
        policy.observeAudio(true, CONNECT, STABLE + 10_000);
        policy.interrupt();
        assertFalse(policy.saving());
        assertEquals(500, policy.tickDelay(STABLE + 10_000, 500, true));
        long end = STABLE + CabinPowerPolicy.MAX_PAUSE_MS;
        assertEquals(PAUSED, policy.evaluate(end - 1, false, Evidence.UNLOCKED));
        assertEquals(1, policy.tickDelay(end - 1, 500, false));
        assertEquals(LOW_POWER, policy.evaluate(end, false, Evidence.UNLOCKED));
        assertEquals(LOW_POWER, policy.evaluate(end + 60_000, false, Evidence.UNLOCKED));
    }

    @Test public void distanceConsumersAndAgingEvidenceNeverLoseMonitoring() {
        var policy = connected();
        assertEquals(LOW_POWER, policy.evaluate(STABLE, true, Evidence.UNLOCKED));
        assertFalse(policy.paused());
        assertTrue(policy.status().contains("低频"));
        assertEquals(2_000, policy.rssiInterval(STABLE, false));
        assertEquals(2_000, policy.rssiInterval(STABLE, true, true));
        assertEquals(2_000, policy.tickDelay(STABLE, 500, true));
        assertEquals(5_000, policy.tickDelay(STABLE, 500, false));
        assertEquals(PAUSED, policy.evaluate(STABLE + 1, false, Evidence.UNLOCKED));
        assertEquals(LOW_POWER, policy.evaluate(STABLE + 2, false, Evidence.UNKNOWN));
        assertEquals(NORMAL, policy.evaluate(STABLE + 3, false, Evidence.LOCKED));
        assertEquals(NORMAL, policy.evaluate(STABLE + 4, false, Evidence.UNKNOWN));
    }

    @Test public void separateButtonKeysNeedUnlockVisitAndRecentNearRssiAndOnlySlowDown() {
        var runtime = new ProximityMonitorRuntime();
        var engine = new CarProximityEngine();
        engine.onSignalTick(CONNECT, true, -1);
        runtime.cabin.observeAudio(true, CONNECT, CONNECT);
        var unknown = GalaxyKeyLockDeliveryPolicy.LockEvidence.UNKNOWN;
        long now = CONNECT + GenericKeyCarAudioMonitor.MIN_STANDALONE_DEPARTURE_CONNECTED_MS;
        runtime.observeBleNearForCarAudio(-55, -80, CONNECT);
        runtime.updateCabinPower(now, engine, null, wall -> unknown, false, false, true);
        assertFalse(runtime.cabin.saving()); // near evidence expired
        runtime.observeBleNearForCarAudio(-55, -80, now - 2);
        runtime.updateCabinPower(now - 1, engine, null, wall -> unknown, false, false, true);
        assertFalse(runtime.cabin.saving()); // verified audio only 14.999s
        runtime.updateCabinPower(now, engine, null, wall -> unknown, false, false, false);
        assertFalse(runtime.cabin.saving()); // no unlock visit
        runtime.updateCabinPower(now, engine, null, wall -> unknown, false, false, true);
        assertTrue(runtime.cabin.saving());
        assertFalse(runtime.cabin.paused());
        engine.onLocalLockTriggered();
        runtime.updateCabinPower(now + 1, engine, null, wall -> unknown, false, false, true);
        assertFalse(runtime.cabin.saving());
    }

    @Test public void verifiedDisconnectRestoresNormalPollingEvenDuringScreenOffDwell() {
        var policy = connected();
        policy.evaluate(STABLE, true, Evidence.UNLOCKED);
        long exit = 90_000;
        policy.observeAudio(false, -1, exit);
        assertFalse(policy.saving());
        assertTrue(policy.takeRecoveryStart(exit));
        assertFalse(policy.takeRecoveryStart(exit + 1));
        assertEquals(500, policy.rssiInterval(exit, true));
        assertEquals(500, policy.rssiInterval(exit, true, true));
        assertEquals(500, policy.tickDelay(exit, 15_000, false));
        assertEquals(150, policy.tickDelay(exit, 150, false));
        policy.observeAudio(false, -1, exit + 10_000);
        assertEquals(exit, policy.recoveryStartedAt());
        assertFalse(policy.takeRecoveryStart(exit + 10_000));
        assertTrue(policy.recovering(exit + CabinPowerPolicy.RECOVERY_MS - 1));
        assertFalse(policy.recovering(exit + CabinPowerPolicy.RECOVERY_MS));
        assertEquals(2_000, policy.rssiInterval(exit + CabinPowerPolicy.RECOVERY_MS, true));
    }

    @Test public void profileLossOverLiveAclResumesAndRapidReconnectNeedsNewEvidence() {
        var policy = connected();
        policy.evaluate(STABLE, false, Evidence.UNLOCKED);
        policy.observeAudio(true, -1, 9_000);
        assertFalse(policy.saving());
        assertTrue(policy.recovering(9_000));
        policy.observeAudio(true, 9_100, 9_100);
        assertFalse(policy.recovering(9_100));
        assertFalse(policy.takeRecoveryStart(9_100));
        assertEquals(NORMAL, policy.evaluate(14_099, false, Evidence.UNLOCKED));
        assertEquals(NORMAL, policy.evaluate(14_100, false, Evidence.UNKNOWN));
        assertEquals(PAUSED, policy.evaluate(14_101, false, Evidence.UNLOCKED));
        policy.reset();
        assertFalse(policy.saving());
        assertFalse(policy.stable(50_000));
        assertFalse(policy.recovering(50_000));
    }

    @Test public void refreshConflictAndEnvironmentGatesTakePriorityAndRebindingClearsState() {
        var runtime = new ProximityMonitorRuntime();
        var engine = new CarProximityEngine();
        long wallNow = System.currentTimeMillis();
        engine.onSignalTick(CONNECT, true, -1, wallNow - 5_000);
        runtime.cabin.observeAudio(true, CONNECT, CONNECT);
        var unlocked = new ProximityMonitorRuntime.WidgetSnapshot(
                KeyLockRefreshCoordinator.LockState.UNLOCKED, wallNow).lockEvidence();
        runtime.updateCabinPower(STABLE, engine, null, wall -> unlocked, true, false, true);
        assertFalse(runtime.cabin.saving());
        runtime.beginCarAudioRefresh();
        runtime.updateCabinPower(STABLE, engine, null, wall -> unlocked, false, false, true);
        assertFalse(runtime.cabin.saving());
        runtime.finishCarAudioRefresh(true);
        runtime.updateCabinPower(STABLE, engine, null, wall -> unlocked, false, false, true);
        assertTrue(runtime.cabin.paused());
        runtime.updateCabinPower(STABLE, engine, null, wall -> GalaxyKeyLockDeliveryPolicy.LockEvidence.CONFLICT,
                false, false, true);
        assertFalse(runtime.cabin.saving());
        runtime.updateCabinPower(STABLE, engine, null, wall -> GalaxyKeyLockDeliveryPolicy.LockEvidence.UNKNOWN,
                false, false, false);
        assertFalse(runtime.cabin.saving());
        runtime.charging.updatePlug(BatteryManager.BATTERY_PLUGGED_AC);
        runtime.evaluateEnvironment(true, false, false, List.of(), -75, true, false, STABLE);
        runtime.updateCabinPower(STABLE, engine, null, wall -> unlocked, false, false, true);
        assertFalse(runtime.cabin.saving());
        runtime.charging.updatePlug(0);
        runtime.network.updateSnapshot(new NetworkSuppressionGate.WifiSnapshot("Home", -60, true));
        runtime.evaluateEnvironment(false, false, true, List.of("Home"), -75, true, false, STABLE);
        runtime.updateCabinPower(STABLE, engine, null, wall -> unlocked, false, false, true);
        assertFalse(runtime.cabin.saving());
        runtime.resetSessionCarAudioState();
        assertFalse(runtime.cabin.stable(100_000));
        assertFalse(runtime.cabin.recovering(100_000));
        assertFalse(runtime.hasPendingCarAudioDeparture());
    }

    @Test public void sleepingThroughAPauseCannotImmediatelyCreateAnAbsenceOrAnotherUnlock() {
        var engine = new CarProximityEngine();
        engine.markUnlocked();
        engine.observeBoundLink(GalaxyKeyAcl.GattState.ABSENT, CONNECT);
        engine.observeOwnBroadcast(CONNECT);
        engine.onSignalTick(STABLE, true, CONNECT);
        long exit = 600_000;
        engine.resumeAfterCabin(exit);
        engine.onSignalTick(exit, false, CONNECT);
        assertFalse(engine.resetAfterSignalLoss(exit, () -> false));
        assertFalse(engine.currentlyAbsentForVisit(exit));
        assertFalse(engine.isInferredLocked());
        assertFalse(engine.sampleFresh(exit));
        assertTrue(engine.unlockDispatchedThisApproach());
        assertNull(engine.nextProposal(exit));
        assertFalse(engine.resetAfterSignalLoss(exit + 19_999, () -> false));
        assertTrue(engine.resetAfterSignalLoss(exit + 20_000, () -> false));
        engine.onSignalTick(exit + 24_999, false, CONNECT);
        assertFalse(engine.isInferredLocked());
        engine.onSignalTick(exit + 25_000, false, CONNECT);
        assertTrue(engine.isInferredLocked());
    }

    @Test public void recoveryDoesNotBypassDepartureGraceOrNearHandoff() {
        long exit = 80_000;
        var policy = connected();
        policy.evaluate(STABLE, true, Evidence.UNLOCKED);
        policy.observeAudio(false, -1, exit);
        assertTrue(policy.recovering(exit));
        assertEquals(GenericKeyCarAudioMonitor.DepartureDecision.WAIT_FOR_GRACE,
                GenericKeyCarAudioMonitor.evaluateDeparture(true, false, exit, exit + 9_999, false));
        assertEquals(GenericKeyCarAudioMonitor.DepartureDecision.HANDOFF_TO_BLE_NEAR,
                GenericKeyCarAudioMonitor.evaluateDeparture(true, false, exit, exit + 10_000, true));
        assertEquals(GenericKeyCarAudioMonitor.DepartureDecision.NONE,
                GenericKeyCarAudioMonitor.evaluateDeparture(false, false, exit, exit + 10_000, false));
        assertEquals(GenericKeyCarAudioMonitor.DepartureDecision.NONE,
                GenericKeyCarAudioMonitor.evaluateDeparture(true, true, exit, exit + 10_000, false));
    }

    @Test public void autoCanReacquireASilentKeyOnceWithoutForgettingBroadcastHistory() {
        var probe = new GenericKeyProbePolicy();
        probe.onBroadcastSample(CONNECT);
        long exit = 120_000;
        probe.resetBackoff();
        probe.startDepartureWindow(exit, GenericKeyProbePolicy.Sensitivity.AUTO);
        assertTrue(probe.evaluate(exit, false, false, false, false, "test-key",
                false, true, false, false).directFast());
        assertTrue(probe.isBroadcastObserved());
        assertFalse(probe.evaluate(exit + GenericKeyProbePolicy.PROBE_WINDOW_MS,
                false, false, false, false, "test-key", false, true, false, false).directFast());
        assertFalse(probe.hasActiveWindow(exit + GenericKeyProbePolicy.PROBE_WINDOW_MS));
    }

    @Test public void departureProbeRespectsPowerSaveIncludingMidWindowSwitches() {
        long exit = 120_000;
        var probe = new GenericKeyProbePolicy();
        probe.onBroadcastSample(CONNECT);
        probe.startDepartureWindow(exit, GenericKeyProbePolicy.Sensitivity.POWER_SAVE);
        assertFalse(probe.hasActiveWindow(exit));
        probe.startDepartureWindow(exit, GenericKeyProbePolicy.Sensitivity.HIGH);
        assertFalse(probe.hasActiveWindow(exit));
        probe.startDepartureWindow(exit, GenericKeyProbePolicy.Sensitivity.AUTO);
        assertTrue(probe.hasActiveWindow(exit));
        assertFalse(probe.evaluate(exit + 1, false, false, false, false, "test-key",
                false, true, false, false, GenericKeyProbePolicy.Sensitivity.POWER_SAVE).directFast());
        assertFalse(probe.hasActiveWindow(exit + 1));
    }

    @Test public void departureWindowYieldsToHomeAudioFreshBeaconsOrMissingBond() {
        long exit = 120_000;
        for (int gate = 0; gate < 4; gate++) {
            var probe = new GenericKeyProbePolicy();
            probe.onBroadcastSample(CONNECT);
            probe.startDepartureWindow(exit, GenericKeyProbePolicy.Sensitivity.AUTO);
            assertFalse(probe.evaluate(exit, gate == 0, gate == 1, gate == 2, false, gate == 3 ? "" : "test-key",
                    false, true, false, false).directFast());
            assertFalse(probe.hasActiveWindow(exit));
        }
    }
}
