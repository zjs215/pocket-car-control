package com.otrong.carcontrol.phone;

import org.junit.Test;
import static org.junit.Assert.*;
import static com.otrong.carcontrol.phone.NetworkProximityArbiter.State.*;

public class NetworkProximityArbiterTest {
    private final NetworkProximityArbiter policy = new NetworkProximityArbiter();

    private void wifi(int dbm, boolean pending, long now) {
        policy.update(true, new NetworkSuppressionGate.WifiSnapshot("home", dbm, true), true, true, pending, now);
    }

    private void sample(int dbm, long at) {
        policy.sample("connected", dbm, -75, at, at);
    }

    @Test public void customThresholdAlsoControlsSmartModeAndRecovery() {
        var signal = new NetworkSuppressionGate.WifiSnapshot("home", -78, true);
        policy.update(true, signal, true, true, false, 1, -80);
        assertTrue(policy.home());
        policy.update(true, signal, true, true, false, 2, -75);
        assertFalse(policy.home());
        policy.update(true, signal, true, true, false, 3, -80);
        assertTrue(policy.home());
        policy.update(true, new NetworkSuppressionGate.WifiSnapshot("home", -81, true), true, true, false, 4, -80);
        policy.update(true, new NetworkSuppressionGate.WifiSnapshot("home", -71, true), true, true, false, 5, -80);
        assertFalse(policy.home());
        policy.update(true, new NetworkSuppressionGate.WifiSnapshot("home", -70, true), true, true, false, 6, -80);
        assertTrue(policy.home());
    }

    @Test public void hysteresisAndInvalidNetwork() {
        wifi(-70, false, 1);
        assertTrue(policy.home());
        wifi(-75, false, 2);
        assertTrue(policy.home());
        wifi(-76, false, 3);
        assertFalse(policy.home());
        wifi(-70, false, 4);
        assertFalse(policy.home());
        wifi(-65, false, 5);
        assertTrue(policy.home());
        policy.update(true, new NetworkSuppressionGate.WifiSnapshot("home", -60, false), true, true, false, 6);
        assertFalse(policy.home());
        policy.update(true, new NetworkSuppressionGate.WifiSnapshot("other", -60, true), false, true, false, 7);
        assertFalse(policy.home());
    }

    @Test public void stationaryAndTransientSignalsDoNotOpenGate() {
        wifi(-55, false, 1);
        sample(-65, 100);
        sample(-64, 2300);
        sample(-88, 3000);
        sample(-69, 4000);
        sample(-82, 4500);
        sample(-70, 6000);
        assertTrue(policy.home());
        assertTrue(policy.blockUnlock());
    }

    @Test public void rejectsMixedSourcesStaleAndDuplicateSamples() {
        wifi(-50, false, 1);
        sample(-86, 100);
        policy.sample("broadcast", -68, -75, 1200, 1200);
        sample(-65, 3300);
        sample(-90, 3400);
        policy.sample("connected", -66, -75, 3500, 9000);
        sample(-65, 5700);
        sample(-63, 5700);
        assertTrue(policy.home());
    }

    @Test public void approachDoesNotBypassOriginalEngineAndExpires() {
        wifi(-50, false, 1);
        sample(-87, 100);
        sample(-73, 2100);
        assertTrue(policy.home());
        sample(-69, 4100);
        wifi(-50, false, 4200);
        assertEquals(VEHICLE, policy.state());
        assertFalse(policy.blockUnlock());
        wifi(-50, false, 50000);
        assertTrue(policy.home());
    }

    @Test public void returningWifiProtectsDepartureUntilFreshReadback() {
        wifi(-80, false, 1);
        sample(-65, 100);
        wifi(-50, false, 200);
        assertEquals(DEPARTURE, policy.state());
        assertTrue(policy.blockUnlock());
        wifi(-50, true, 46000);
        assertFalse(policy.home());
        policy.lockResult(false, 50000, 47000);
        policy.observeLocked(49999);
        assertEquals(DEPARTURE, policy.state());
        policy.observeLocked(50001);
        assertTrue(policy.home());
    }

    @Test public void timeoutWarnsAndDoesNotInventConfirmation() {
        wifi(-50, true, 1);
        policy.lockResult(false, 1000, 100);
        wifi(-50, false, 45100);
        assertTrue(policy.home());
        assertTrue(policy.status().contains("未确认"));
        policy.reset();
        assertFalse(policy.blockUnlock());
    }

    @Test public void noLockPlanAndDisabledMode() {
        wifi(-80, false, 1);
        sample(-60, 100);
        var home = new NetworkSuppressionGate.WifiSnapshot("home", -60, true);
        policy.update(true, home, true, false, false, 200);
        assertTrue(policy.home());
        policy.update(false, home, true, true, true, 300);
        assertFalse(policy.blockUnlock());
    }

    @Test public void awayFromConfiguredWifiLeavesRegularPolicyInCharge() {
        wifi(-85, false, 1);
        sample(-89, 400);
        sample(-72, 1400);
        sample(-67, 3500);
        assertEquals(CHECKING, policy.state());
        policy.lockResult(false, 5000, 3600);
        assertFalse(policy.blockUnlock());
        wifi(-50, false, 4000);
        assertEquals(DEPARTURE, policy.state());
        policy.observeLocked(5001);
        assertTrue(policy.home());
    }

    @Test public void returningToVehicleRequiresFreshTrend() {
        wifi(-80, false, 1);
        sample(-60, 100);
        wifi(-50, false, 200);
        sample(-89, 400);
        sample(-72, 1400);
        sample(-67, 3500);
        assertEquals(VEHICLE, policy.state());
    }
}
