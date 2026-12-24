package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.time.Instant;

import static org.junit.Assert.*;

public final class LynkKeyRangingTest {
    private static final String ADDRESS = "02:00:00:00:10:01";
    private static final String NAME = "Lynk&CoVehicle007";

    @Test public void broadcastRangingRequiresTheBoundAddressAndRejectsAnExplicitlyDifferentName() {
        assertTrue(LynkKeyLink.matchesAdvertisement(ADDRESS, NAME, ADDRESS, "LYNK&COVEHICLE007"));
        assertTrue(LynkKeyLink.matchesAdvertisement(ADDRESS, NAME, ADDRESS, null));
        assertTrue(LynkKeyLink.matchesAdvertisement(ADDRESS, NAME, ADDRESS, ""));
        assertFalse(LynkKeyLink.matchesAdvertisement(ADDRESS, NAME, "02:00:00:00:10:02", NAME));
        for (String other : new String[]{"Lynk&Co007", "Lynk&CoVehicle7", "GeelyVehicle007"}) {
            assertFalse(LynkKeyLink.matchesAdvertisement(ADDRESS, NAME, ADDRESS, other));
        }
        assertFalse(LynkKeyLink.matchesAdvertisement(ADDRESS, "Lynk&Co007", ADDRESS, "Lynk&Co007"));

        // SEA-platform Lynk Z20 BLE key ("GeelyVehicle951") & picker modes (prefix / MAC-only)
        String z20Addr = "6B:F3:91:07:04:19";
        assertTrue(LynkKeyLink.matchesAdvertisement(z20Addr, "GeelyVehicle951", z20Addr, "GeelyVehicle951"));
        assertTrue(LynkKeyLink.matchesAdvertisement(z20Addr, "GeelyVehicle951", z20Addr, ""));
        assertFalse(LynkKeyLink.matchesAdvertisement(z20Addr, "GeelyVehicle951", z20Addr, "GeelyVehicle999"));

        assertTrue(LynkKeyLink.matchesAdvertisement(
                z20Addr, "GeelyVehicle", GenericKeyProfile.MatchMode.NAME_PREFIX, z20Addr, "GeelyVehicle951"));
        assertFalse(LynkKeyLink.matchesAdvertisement(
                z20Addr, "GeelyVehicle", GenericKeyProfile.MatchMode.NAME_PREFIX, z20Addr, "OtherDevice"));

        assertTrue(LynkKeyLink.matchesAdvertisement(
                z20Addr, "", GenericKeyProfile.MatchMode.ADDRESS_ONLY, z20Addr, ""));
        assertTrue(LynkKeyLink.matchesAdvertisement(
                z20Addr, "", GenericKeyProfile.MatchMode.ADDRESS_ONLY, z20Addr, "UnnamedKey"));
    }

    @Test public void onlyTimedUnlockStartsThirtySecondsEarlyAndIdleWindowsPause() {
        Instant start = Instant.parse("2026-12-03T08:00:00Z");
        assertEquals(KeyRangingWindow.Phase.PAUSED, KeyRangingWindow.phase(false, false, start.minusSeconds(31), start));
        assertEquals(KeyRangingWindow.Phase.PREPARING, KeyRangingWindow.phase(false, false, start.minusSeconds(30), start));
        assertEquals(KeyRangingWindow.Phase.ACTIVE, KeyRangingWindow.phase(false, true, start, null));
        assertEquals(KeyRangingWindow.Phase.PAUSED, KeyRangingWindow.phase(false, false, start, null));
        assertEquals(KeyRangingWindow.Phase.ACTIVE, KeyRangingWindow.phase(true, false, start, null));
    }

    @Test public void optionalWakeNeedsAFreshEligibleSampleAndAnUnconnectedCar() {
        var visit = new LynkWakeVisit();
        assertFalse(visit.observe(false, false, -80, 10_000, 10_000));
        assertFalse(visit.observe(true, true, -80, 11_000, 11_000));
        assertFalse(visit.observe(true, false, -105, 12_000, 12_000));
        assertFalse(visit.observe(true, false, -80, 13_000, 20_000));
        assertFalse(visit.observe(true, false, -80, 21_000, 20_000));
        assertTrue(visit.observe(true, false, -80, 20_000, 20_000));
        assertFalse(visit.observe(true, false, -80, 20_000, 20_100));
    }

    @Test public void oneWakePerVisitAndCooldownSurvivesASettingsChange() {
        var visit = new LynkWakeVisit();
        assertTrue(visit.observe(true, false, -97, 10_000, 10_000));
        for (long at = 15_000; at <= 75_000; at += 5_000) {
            assertFalse(visit.observe(true, false, -80, at, at));
        }
        assertTrue(visit.observe(true, false, -80, 106_000, 106_000));
        visit.reset();
        assertFalse(visit.observe(true, false, -80, 108_000, 108_000));
        assertTrue(visit.observe(true, false, -80, 113_000, 113_000));
    }

    @Test public void reportsRealSampleSourceStrengthAndBandAndExpiresOldReadings() {
        var radio = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        var control = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        var choice = GalaxyUnlockProfiles.fallback(-70);
        radio.syncSettings(1, 1000);
        control.syncSettings(1, 1000);
        for (long at = 1500; at <= 4500; at += 500) {
            assertTrue(radio.recordSample(new CarTransport.Sample(ADDRESS, -90, at, at, "ble_scan"), true, true, () -> choice));
        }
        var displayed = BluetoothKeyDisplay.signal(radio, 4500, false, true, true);
        assertEquals("广播信号 · -90 dBm · 约 6–10 米 · 远场", displayed.label());
        assertNull(BluetoothKeyDisplay.signal(control, 4500, true, true, true));
        assertNull(control.nextProposal(4500));
        assertTrue(control.recordSample(new CarTransport.Sample(ADDRESS, -60, 4800, 4800, "connection"),
                true, true, () -> choice));
        assertTrue(BluetoothKeyDisplay.signal(control, 4800, true, true, true).label().startsWith("连接态信号 · -60 dBm"));
        assertNull(BluetoothKeyDisplay.signal(radio, 60_000, false, true, true));
        assertEquals("等待车机测距信号", BluetoothKeyDisplay.distanceStatus(radio, 60_000, true, true));
    }

    @Test public void departureProposalHandsOffToDisconnectLockInsteadOfInvalidEvidenceErrorWhenGattJustDropped() {
        assertEquals(LynkKeyAutomation.ProposalLinkDecision.PROCEED,
                LynkKeyAutomation.evaluateProposalLink(ControlDirection.LOCK, true, false));
        assertEquals(LynkKeyAutomation.ProposalLinkDecision.PROCEED,
                LynkKeyAutomation.evaluateProposalLink(ControlDirection.UNLOCK, true, false));

        // GATT drops right at departure edge: hand off to disconnect lock while proposal is still observed
        assertEquals(LynkKeyAutomation.ProposalLinkDecision.HANDOFF_DISCONNECT_LOCK,
                LynkKeyAutomation.evaluateProposalLink(ControlDirection.LOCK, false, true));

        // Conflicting vehicle or unlock direction never hands off to disconnect lock
        assertEquals(LynkKeyAutomation.ProposalLinkDecision.WAIT_FOR_LINK,
                LynkKeyAutomation.evaluateProposalLink(ControlDirection.LOCK, false, false));
        assertEquals(LynkKeyAutomation.ProposalLinkDecision.WAIT_FOR_LINK,
                LynkKeyAutomation.evaluateProposalLink(ControlDirection.UNLOCK, false, true));
    }

    @Test public void secondTapLockConfirmationAllowsRangeExitAfterFirstTapWhileRejectingReturnNear() {
        // Session/environment or car-audio suppression invalidates confirmation
        assertFalse(LynkKeyAutomation.canConfirmAutoLockAfterFirstTap(
                false, true, true, true, true, GalaxyProximityPolicy.Band.FAR));

        // Live connected FAR reading confirms normally
        assertTrue(LynkKeyAutomation.canConfirmAutoLockAfterFirstTap(
                true, true, true, false, true, GalaxyProximityPolicy.Band.FAR));

        // Owner walks back into MIDDLE/NEAR with fresh connected reading -> abort second tap
        assertFalse(LynkKeyAutomation.canConfirmAutoLockAfterFirstTap(
                true, false, true, false, true, GalaxyProximityPolicy.Band.MIDDLE));
        assertFalse(LynkKeyAutomation.canConfirmAutoLockAfterFirstTap(
                true, false, true, false, true, GalaxyProximityPolicy.Band.NEAR));

        // Owner walks completely out of BLE range between Tap 1 and "确认上锁车辆？" dialog -> confirm!
        assertTrue(LynkKeyAutomation.canConfirmAutoLockAfterFirstTap(
                true, false, false, true, false, null));
        assertTrue(LynkKeyAutomation.canConfirmAutoLockAfterFirstTap(
                true, false, false, false, true, GalaxyProximityPolicy.Band.FAR));

        // Stale NEAR band or conflicting peer after disconnect still blocks confirmation
        assertFalse(LynkKeyAutomation.canConfirmAutoLockAfterFirstTap(
                true, false, false, false, true, GalaxyProximityPolicy.Band.NEAR));
        assertFalse(LynkKeyAutomation.canConfirmAutoLockAfterFirstTap(
                true, false, false, false, false, null));
    }

    @Test public void carAudioSuppressionPreservesPendingFarProposalForImmediatePostDisconnectLockAndExpiresInCabin() {
        var engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        var unlockChoice = GalaxyUnlockProfiles.fallback(-70);
        var lockChoice = new GalaxyUnlockProfiles.Choice("离开上锁", -85, java.util.List.of());
        engine.syncSettings(1L, 1_000L);
        engine.selectLockProfile(lockChoice);

        // 1. Establish confirmed NEAR visit in car
        long t = 1_500L;
        for (int i = 0; i < 4; i++, t += 500L) {
            assertTrue(engine.recordSample(new CarTransport.Sample(ADDRESS, -62, t, t, "connection"),
                    true, true, true, () -> unlockChoice));
        }
        assertEquals(GalaxyProximityPolicy.Visit.NEAR, engine.activePolicy(ControlDirection.LOCK).visit());

        // 2. Owner steps out at t=8_000; BLE reaches FAR at t=10_500 while head-unit Classic BT is still connected
        t = 8_000L;
        for (int i = 0; i < 6; i++, t += 500L) {
            assertTrue(engine.recordSample(new CarTransport.Sample(ADDRESS, -90, t, t, "connection"),
                    true, true, true, () -> unlockChoice));
        }
        var suppressed = engine.nextProposal(10_500L);
        assertNotNull(suppressed);
        assertEquals(ControlDirection.LOCK, suppressed.direction());
        // Suppressing without calling consumeProposal keeps observed null and avoids false error logging
        assertEquals("", engine.observeProposal(null, 10_500L));
        assertNull(engine.observed());

        // 3. Classic Car Audio disconnects 3.5s later while BLE is still in FAR -> LOCK fires immediately!
        assertTrue(engine.recordSample(new CarTransport.Sample(ADDRESS, -91, 14_000L, 14_000L, "connection"),
                true, true, true, () -> unlockChoice));
        var released = engine.nextProposal(14_000L);
        assertSame(suppressed, released);
        assertTrue(engine.isProposalValid(ControlDirection.LOCK, 1L, 14_000L, released, java.time.LocalDateTime.now()));

        // 4. If car audio had stayed connected past requestAgeMs (15s), the unconsumed proposal expires cleanly
        assertTrue(engine.recordSample(new CarTransport.Sample(ADDRESS, -91, 18_500L, 18_500L, "connection"),
                true, true, true, () -> unlockChoice));
        assertTrue(engine.recordSample(new CarTransport.Sample(ADDRESS, -91, 22_500L, 22_500L, "connection"),
                true, true, true, () -> unlockChoice));
        assertTrue(engine.recordSample(new CarTransport.Sample(ADDRESS, -91, 26_000L, 26_000L, "connection"),
                true, true, true, () -> unlockChoice));
        assertNull(engine.nextProposal(26_000L));
    }

    @Test public void carAudioDisconnectHandoffRequiresActiveConnectedNearVisitOnLynk() {
        // Active connected NEAR visit in cabin -> hand off to BLE ranging instead of locking driver inside
        assertTrue(LynkKeyAutomation.isBleNearForCarAudioHandoff(
                true, true, true, GalaxyProximityPolicy.Visit.NEAR, GalaxyProximityPolicy.Band.NEAR));
        assertTrue(LynkKeyAutomation.isBleNearForCarAudioHandoff(
                true, true, true, GalaxyProximityPolicy.Visit.NEAR, GalaxyProximityPolicy.Band.MIDDLE));

        // BLE GATT already disconnected (passive beacon cannot trigger Lynk lock) -> must trigger departure lock
        assertFalse(LynkKeyAutomation.isBleNearForCarAudioHandoff(
                false, true, true, GalaxyProximityPolicy.Visit.NEAR, GalaxyProximityPolicy.Band.NEAR));

        // Connected in FAR band -> must trigger departure lock
        assertFalse(LynkKeyAutomation.isBleNearForCarAudioHandoff(
                true, true, true, GalaxyProximityPolicy.Visit.LEFT, GalaxyProximityPolicy.Band.FAR));

        // Mid-drive pocket shielding drifted lockVisit to AWAY before owner exited in MIDDLE -> trigger departure lock
        assertFalse(LynkKeyAutomation.isBleNearForCarAudioHandoff(
                true, true, true, GalaxyProximityPolicy.Visit.AWAY, GalaxyProximityPolicy.Band.MIDDLE));
    }
}
