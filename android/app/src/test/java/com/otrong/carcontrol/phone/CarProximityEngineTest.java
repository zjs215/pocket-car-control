package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.phone.GalaxyKeyAcl.GattState;

import org.junit.Test;

import java.time.LocalDateTime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class CarProximityEngineTest {
    @Test public void dismissedNoticeNeedsContinuousAbsenceNotAnOldReturnFlag() {
        var engine = new CarProximityEngine();
        engine.onSignalTick(1000, true, 1000);
        engine.onSignalTick(7000, false, 1000);
        assertFalse(engine.currentlyAbsentForVisit(7000));
        engine.onSignalTick(12000, true, 12000);
        assertFalse(engine.currentlyAbsentForVisit(12000));
        engine.onSignalTick(18000, false, 12000);
        engine.onSignalTick(45000, false, 12000);
        assertTrue(engine.currentlyAbsentForVisit(45000));
        engine.onSignalTick(47000, false, 47000);
        assertFalse(engine.currentlyAbsentForVisit(47000));
    }

    @Test public void twentySecondsWithoutOwnBroadcastOrLinkClearsTheConfirmedApproach() {
        var engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        engine.markUnlocked();
        engine.setAclConnected(false, 10_000L);
        engine.observeOwnBroadcast(11_000L);
        assertFalse(engine.resetAfterSignalLoss(30_999L, () -> false));
        assertFalse(engine.resetAfterSignalLoss(31_000L, () -> true));
        assertTrue(engine.unlockDispatchedThisApproach());
        assertTrue(engine.resetAfterSignalLoss(31_000L, () -> false));
        assertFalse(engine.unlockDispatchedThisApproach());
        assertFalse(engine.resetAfterSignalLoss(32_000L, () -> false));
    }
    @Test public void tunedEngineGeneratesProposalsAndRespectsRevisionReset() {
        CarProximityEngine engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        GalaxyUnlockProfiles.Choice profile = GalaxyUnlockProfiles.fallback(GalaxyProximityPolicy.NEAR_DBM);
        engine.syncSettings(1, 10_000);

        // Samples older than acceptAfterElapsedMs are ignored.
        assertFalse(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -90, 9_500, 10_100, "ble_scan"),
                false, true, () -> profile));

        long t = 11_000;
        for (int i = 0; i < 4; i++) {
            assertTrue(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -92, t + i * 3_000L, t + i * 3_000L, "ble_scan"),
                    false, true, () -> profile));
        }
        assertEquals(GalaxyProximityPolicy.Visit.AWAY, engine.activePolicy(ControlDirection.UNLOCK).visit());

        t += 12_000;
        for (int i = 0; i < 4; i++) {
            assertTrue(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -62, t + i * 500L, t + i * 500L, "ble_scan"),
                    false, true, () -> profile));
        }
        GalaxyProximityPolicy.Proposal unlock = engine.nextProposal(t + 1_500);
        assertNotNull(unlock);
        assertEquals(ControlDirection.UNLOCK, unlock.direction());
        assertTrue(engine.isProposalValid(ControlDirection.UNLOCK, 1, t + 1_500, unlock, LocalDateTime.now()));

        // Revision change resets pending evidence.
        engine.syncSettings(2, t + 2_000);
        assertNull(engine.nextProposal(t + 2_000));
    }

    @Test public void galaxyCapabilityPackContract() {
        ModuleRegistry.CarKey galaxyKey = ModuleRegistry.CarKey.forBrand(BrandConfig.GALAXY);
        assertNotNull(galaxyKey);
        CapabilityPack pack = galaxyKey.capabilityPack();
        assertEquals(BrandConfig.GALAXY, pack.brand());
        assertTrue(pack.supportsProximity(CarAction.LOCK, ControlDirection.LOCK));
        assertTrue(pack.supportsProximity(CarAction.LOCK, ControlDirection.UNLOCK));
        assertFalse(pack.supportsProximity(CarAction.FIND, null));
    }

    @Test public void keepsTheMostRecentFiftyBluetoothTransitions() {
        var engine = new CarProximityEngine();
        for (int i = 0; i < 60; i++) engine.syncSettings(i, i);
        var history = engine.recentTransitions();
        assertEquals(50, history.size());
        assertEquals("sync_revision=10", history.get(0).detail());
        assertEquals("sync_revision=59", history.get(49).detail());
    }

    @Test public void longestRangeUnlockGivesAConfirmedReturnPriorityOverOldDeparture() {
        CarProximityEngine engine = new CarProximityEngine();
        var profile = GalaxyUnlockProfiles.fallback(-85);
        samples(engine, profile, -65, 1_000, 4_000);
        samples(engine, profile, -94, 5_000, 18_000);
        assertEquals(ControlDirection.LOCK, engine.nextProposal(18_000).direction());
        engine.beginDepartureFarRun();

        samples(engine, profile, -85, 19_000, 21_000);
        assertFalse(engine.inDepartureFarRun());
        assertNull(engine.activePolicy(ControlDirection.LOCK).pending(21_000));
        samples(engine, profile, -85, 22_000, 24_000);
        assertEquals(ControlDirection.UNLOCK, engine.nextProposal(24_000).direction());
    }

    @Test public void aLockPlanUsesItsOwnThresholdAndExpiresWhenNoPlanMatches() {
        CarProximityEngine engine = new CarProximityEngine();
        var lock = new GalaxyUnlockProfiles.Choice("上锁", -92, java.util.List.of());
        engine.selectLockProfile(lock);
        assertEquals(-92, engine.farDbm());
        samples(engine, -65, 1_000, 4_000);
        samples(engine, -88, 5_000, 14_000);
        assertNull(engine.nextProposal(14_000));
        samples(engine, -96, 15_000, 21_000);
        assertEquals(ControlDirection.LOCK, engine.nextProposal(21_000).direction());
        engine.selectLockProfile(null);
        assertNull(engine.nextProposal(21_000));
    }

    @Test public void earlyLockThresholdAtMinus73LocksAndRearmsUnlockWhenStrongBeaconStaysAtMinus79AtTenMeters() {
        CarProximityEngine engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        engine.syncSettings(1L, 0L);
        var unlockPlan = new GalaxyUnlockProfiles.Choice("近 · 贴身早锁", -63, java.util.List.of());
        var lockPlan = new GalaxyUnlockProfiles.Choice("近 · 贴身早锁", -73, java.util.List.of());
        engine.selectLockProfile(lockPlan);
        assertEquals(-73, engine.farDbm());
        assertEquals(-73, engine.unlockFarDbm());

        // 1. Owner stands beside the car door (-59 dBm) -> both policies confirm Visit.NEAR
        samples(engine, unlockPlan, -59, 1_000, 3_000);
        assertNull(engine.nextProposal(3_000));

        // 2. Owner walks ~10m away; high-power car BLE beacon still reads -79 dBm (never reaches -85 dBm!)
        samples(engine, unlockPlan, -79, 4_000, 11_000);
        var lockProposal = engine.nextProposal(11_000);
        assertNotNull("Expected LOCK proposal at -79 dBm when lockDbm is -73 dBm", lockProposal);
        assertEquals(ControlDirection.LOCK, lockProposal.direction());
        engine.consumeProposal(ControlDirection.LOCK);

        // 3. Continuing to dwell at -79 dBm re-arms unlockPolicy (Visit.AWAY), so walking back to -60 dBm unlocks!
        samples(engine, unlockPlan, -79, 12_000, 18_000);
        assertEquals(GalaxyProximityPolicy.Visit.AWAY, engine.activePolicy(ControlDirection.UNLOCK).visit());
        samples(engine, unlockPlan, -60, 19_000, 23_000);
        var unlockProposal = engine.nextProposal(23_000);
        assertNotNull("Expected UNLOCK proposal on return after -79 dBm departure", unlockProposal);
        assertEquals(ControlDirection.UNLOCK, unlockProposal.direction());
    }

    @Test public void longestRangeUnlockStillRequiresMovingFarEnoughFirst() {
        CarProximityEngine engine = new CarProximityEngine();
        var profile = GalaxyUnlockProfiles.fallback(-85);
        samples(engine, profile, -88, 1_000, 11_000);
        samples(engine, profile, -84, 12_000, 16_000);
        assertNull(engine.nextProposal(16_000));
        samples(engine, profile, -93, 17_000, 32_000);
        samples(engine, profile, -85, 33_000, 37_000);
        assertEquals(ControlDirection.UNLOCK, engine.nextProposal(37_000).direction());
    }

    @Test public void verifiedAddressChangeAfterDisconnectRequiresFreshStableNearSamples() {
        CarProximityEngine engine = confirmedFar();
        engine.setAclConnected(false, 11_000);
        engine.resetRangingAfterDisconnect(11_000);
        engine.resetRangingForAddressChange(2, 14_000);
        // The service starts a fresh sample window for the new connection.
        engine.resetDistanceEvidence();

        var profile = GalaxyUnlockProfiles.fallback(GalaxyProximityPolicy.NEAR_DBM);
        assertFalse(engine.recordSample(new CarTransport.Sample("previous", -62, 13_999, 14_000, "ble_scan"),
                true, true, () -> profile));
        samples(engine, -62, 14_000, 15_000);
        assertNull(engine.nextProposal(15_000));
        samples(engine, -62, 16_000, 16_000);
        var unlock = engine.nextProposal(16_000);
        assertNotNull(unlock);
        assertEquals(ControlDirection.UNLOCK, unlock.direction());
        assertTrue(engine.isProposalValid(ControlDirection.UNLOCK, 2, 16_000, unlock, LocalDateTime.now()));

        engine.consumeProposal(ControlDirection.UNLOCK);
        engine.markUnlocked();
        engine.resetRangingForAddressChange(3, 16_500);
        samples(engine, -62, 17_000, 19_000);
        assertNull(engine.nextProposal(19_000));
    }

    @Test public void verifiedAddressChangeCanBridgeAnExpiredSampleWindow() {
        CarProximityEngine engine = confirmedFar();
        assertFalse(engine.sampleFresh(14_000));
        assertNull(engine.nextProposal(14_000));
        engine.resetRangingForAddressChange(2, 14_000);
        samples(engine, -62, 14_000, 16_000);
        var unlock = engine.nextProposal(16_000);
        assertNotNull(unlock);
        assertEquals(ControlDirection.UNLOCK, unlock.direction());
    }

    @Test public void addressChangeCannotCarryFarEvidencePastItsDeadline() {
        CarProximityEngine engine = confirmedFar();
        engine.resetRangingForAddressChange(2, 14_000);
        samples(engine, -62, 23_000, 25_000);
        assertNull(engine.nextProposal(25_000));
    }

    @Test public void anotherAddressChangeRequiresItsOwnFarDwell() {
        CarProximityEngine engine = confirmedFar();
        engine.resetRangingForAddressChange(2, 11_000);
        samples(engine, -90, 11_000, 12_000);
        engine.resetRangingForAddressChange(3, 13_000);
        samples(engine, -62, 13_000, 15_000);
        assertNull(engine.nextProposal(15_000));
    }

    @Test public void changingUnlockSelectionInvalidatesCarriedFarEvidence() {
        CarProximityEngine engine = confirmedFar();
        engine.resetRangingForAddressChange(2, 11_000);
        engine.syncUnlockSelection(2);
        samples(engine, -62, 11_000, 13_000);
        assertNull(engine.nextProposal(13_000));
    }

    @Test public void officialWakeRetainsTheUnlockOpportunityAcrossAddressChange() {
        CarProximityEngine engine = confirmedFar();
        engine.resetRangingForAddressChange(2, 11_000);
        engine.markOfficialWakeChosen(11_000);
        samples(engine, -62, 11_000, 13_000);
        assertTrue(engine.officialWakeChosen());
        assertNull(engine.nextProposal(13_000));
    }

    @Test public void ordinaryRangingResetStillRequiresFreshFarDwell() {
        CarProximityEngine engine = confirmedFar();
        engine.resetRangingAfterDisconnect(11_000);
        samples(engine, -62, 12_000, 14_000);
        assertNull(engine.nextProposal(14_000));

        engine = confirmedFar();
        engine.resetRanging(11_000);
        engine.resetRangingForAddressChange(2, 12_000);
        samples(engine, -62, 12_000, 14_000);
        assertNull(engine.nextProposal(14_000));
    }

    @Test public void losingUnlockProfileCancelsUnlockWithoutResettingLockRanging() {
        CarProximityEngine engine = new CarProximityEngine();
        GalaxyUnlockProfiles.Choice profile = GalaxyUnlockProfiles.fallback(GalaxyProximityPolicy.NEAR_DBM);
        engine.syncSettings(1, 10_000);
        for (long at = 11_000; at <= 20_000; at += 3_000) {
            engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -92, at, at, "ble_scan"),
                    true, true, () -> profile);
        }
        for (long at = 23_000; at <= 24_500; at += 500) {
            engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -62, at, at, "ble_scan"),
                    true, true, () -> profile);
        }
        assertEquals(ControlDirection.UNLOCK, engine.nextProposal(24_500).direction());

        engine.selectUnlockProfile(() -> null);
        assertNull(engine.nextProposal(24_500));
        assertEquals(GalaxyProximityPolicy.Visit.NEAR, engine.activePolicy(ControlDirection.LOCK).visit());

        engine.resetRanging(25_000);
        assertEquals(GalaxyProximityPolicy.Visit.WAITING, engine.activePolicy(ControlDirection.LOCK).visit());
        assertFalse(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -62, 24_900, 25_100, "ble_scan"),
                true, true, () -> profile));
    }

    @Test public void abandonedFarWakeReleasesOnNextFarConfirmationEvenWhenAclConnectsEarly() {
        CarProximityEngine engine = new CarProximityEngine();
        GalaxyUnlockProfiles.Choice profile = GalaxyUnlockProfiles.fallback(GalaxyProximityPolicy.NEAR_DBM);
        engine.syncSettings(1, 1_000);
        // First visit: far beacon triggers official wake, never connects or enters near.
        assertTrue(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -92, 2_000, 2_000, "ble_scan"),
                true, true, () -> profile));
        engine.markOfficialWakeChosen(2_000L);
        assertTrue(engine.unlockPathChosenThisApproach());

        // 62s silence, then second arrival: far beacon at 64s, early ACL connect at 66s, 8s far confirmation -> AWAY.
        long base = 64_000;
        assertTrue(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -92, base, base, "ble_scan"),
                true, true, () -> profile));
        for (long at = base + 1_000; at <= base + 9_000; at += 1_000) {
            if (at == base + 2_000) engine.setAclConnected(true, at);
            assertTrue(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -92, at, at, "CONNECTION"),
                    true, true, () -> profile));
        }
        assertEquals(GalaxyProximityPolicy.Visit.AWAY, engine.activePolicy(ControlDirection.UNLOCK).visit());
        assertFalse(engine.unlockPathChosenThisApproach());

        // Approaching now generates UNLOCK normally.
        for (long at = base + 10_000; at <= base + 13_000; at += 1_000) {
            assertTrue(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -68, at, at, "CONNECTION"),
                    true, true, () -> profile));
        }
        assertEquals(ControlDirection.UNLOCK, engine.nextProposal(base + 13_000).direction());
    }

    @Test public void unbrokenAclConnectionKeepsOfficialWakeLockedAcrossSilence() {
        CarProximityEngine engine = new CarProximityEngine();
        GalaxyUnlockProfiles.Choice profile = GalaxyUnlockProfiles.fallback(GalaxyProximityPolicy.NEAR_DBM);
        engine.syncSettings(1, 1_000);
        // Wake in far field, then connect ACL and stay connected across 62s silence.
        assertTrue(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -92, 2_000, 2_000, "ble_scan"),
                true, true, () -> profile));
        engine.markOfficialWakeChosen(2_000L);
        engine.setAclConnected(true, 2_500);

        long base = 64_000;
        for (long at = base; at <= base + 9_000; at += 1_000) {
            assertTrue(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -92, at, at, "CONNECTION"),
                    true, true, () -> profile));
        }
        assertEquals(GalaxyProximityPolicy.Visit.AWAY, engine.activePolicy(ControlDirection.UNLOCK).visit());
        // Must still hold OFFICIAL_WAKE because the link never disconnected.
        assertTrue(engine.officialWakeChosen());
        assertTrue(engine.unlockPathChosenThisApproach());
    }

    @Test public void gattOnlyConnectionKeepsOfficialWakeAcrossMissingSamples() {
        CarProximityEngine engine = farWake();
        GalaxyKeyAcl acl = new GalaxyKeyAcl("bound");
        for (long at = 15_000; at <= 70_000; at += 5_000) {
            engine.observeBoundLink(acl.observeGatt(GattState.PRESENT, at), at);
        }
        engine.observeBoundLink(acl.observeGatt(GattState.UNKNOWN, 71_000), 71_000);
        samples(engine, -92, 72_000, 80_000);
        samples(engine, -68, 81_000, 85_000);
        assertEquals(GalaxyProximityPolicy.Visit.NEAR, engine.activePolicy(ControlDirection.UNLOCK).visit());
        assertTrue(engine.officialWakeChosen());
    }

    @Test public void reconnectBeforeFirstReturningSampleStillRequiresFreshFarDwell() {
        CarProximityEngine engine = farWake();
        engine.setAclConnected(true, 11_000);
        engine.setAclConnected(false, 12_000);
        engine.resetRanging(12_000);
        engine.setAclConnected(true, 71_500);
        samples(engine, -92, 72_000, 79_000);
        assertTrue(engine.officialWakeChosen());
        samples(engine, -92, 80_000, 80_000);
        assertFalse(engine.unlockPathChosenThisApproach());
        samples(engine, -68, 81_000, 85_000);
        assertEquals(ControlDirection.UNLOCK, engine.nextProposal(85_000).direction());
    }

    @Test public void briefDisconnectAtTheEndOfLongRadioSilenceKeepsOfficialWake() {
        CarProximityEngine engine = farWake();
        engine.setAclConnected(true, 11_000);
        engine.setAclConnected(false, 70_000);
        engine.resetRanging(70_000);
        engine.setAclConnected(true, 71_500);
        samples(engine, -92, 72_000, 80_000);
        assertTrue(engine.officialWakeChosen());
    }

    @Test public void firstConnectionAfterAnUnansweredWakeCanPrecedeTheReturningBeacon() {
        CarProximityEngine engine = farWake();
        engine.setAclConnected(true, 71_500);
        samples(engine, -92, 72_000, 80_000);
        assertFalse(engine.unlockPathChosenThisApproach());
    }

    @Test public void delayedRangeSampleCanDisproveSilenceObservedByTheLinkPoll() {
        CarProximityEngine engine = farWake();
        engine.observeBoundLink(GattState.ABSENT, 12_000);
        engine.observeBoundLink(GattState.ABSENT, 40_000);
        var profile = GalaxyUnlockProfiles.fallback(GalaxyProximityPolicy.NEAR_DBM);
        assertTrue(engine.recordSample(new CarTransport.Sample("bound", -92, 39_500, 40_500, "ble_scan"),
                true, true, () -> profile));
        samples(engine, -92, 40_500, 47_500);
        assertEquals(GalaxyProximityPolicy.Visit.AWAY, engine.activePolicy(ControlDirection.UNLOCK).visit());
        assertTrue(engine.officialWakeChosen());
    }

    @Test public void firstBeaconAfterSleepChecksTheLiveLinkBeforeAbandoningTheWake() {
        CarProximityEngine engine = farWake();
        assertFalse(engine.wakeMayBeAbandoned(39_999));
        assertTrue(engine.wakeMayBeAbandoned(72_000));
        engine.observeBoundLink(GattState.PRESENT, 72_000);
        assertFalse(engine.wakeMayBeAbandoned(72_000));
        samples(engine, -92, 72_000, 80_000);
        assertTrue(engine.officialWakeChosen());
    }

    @Test public void confirmedOfflinePollsRearmEvenIfTheNextOnlinePollArrivesBeforeRanging() {
        CarProximityEngine engine = farWake();
        engine.observeBoundLink(GattState.PRESENT, 11_000);
        for (long at = 15_000; at <= 70_000; at += 5_000) {
            engine.observeBoundLink(GattState.ABSENT, at);
        }
        engine.observeBoundLink(GattState.PRESENT, 71_500);
        assertTrue(engine.officialWakeChosen());
        samples(engine, -92, 72_000, 80_000);
        assertFalse(engine.unlockPathChosenThisApproach());
    }

    @Test public void connectedApproachOffersOnlyOneFallbackBeforeFarDwell() {
        var engine = new CarProximityEngine();
        var profile = GalaxyUnlockProfiles.fallback(-90);
        approachSamples(engine, profile, true, -96, -96, -96, -93, -72, -72, -72, -72);
        var proposal = engine.nextProposal(8_000);
        assertNotNull(proposal);
        assertEquals(ControlDirection.UNLOCK, proposal.direction());
        assertTrue(proposal.approachFallback());
        assertTrue(engine.recentTransitions().stream().anyMatch(t -> t.detail().contains("approach_fallback")));
        engine.consumeProposal(ControlDirection.UNLOCK);
        assertTrue(engine.recordSample(new CarTransport.Sample("bound", -72, 9_000, 9_000, "connection"),
                true, true, true, () -> profile));
        assertNull(engine.nextProposal(9_000));
    }

    @Test public void connectedReturnAfterDepartureCanReuseTheApproachFallback() {
        var profile = GalaxyUnlockProfiles.fallback(-75);
        var engine = leftWithCarAlreadyLocked(profile, false);

        approachSamples(engine, profile, 10_000, true, -92, -92, -92, -78, -68, -68, -68, -68);
        var proposal = engine.nextProposal(17_000);

        assertEquals(GalaxyProximityPolicy.Visit.NEAR, engine.activePolicy(ControlDirection.UNLOCK).visit());
        assertNotNull(proposal);
        assertEquals(ControlDirection.UNLOCK, proposal.direction());
        assertTrue(proposal.approachFallback());
    }

    @Test public void returningSignalJumpOrBroadcastCannotOfferTheConnectedFallback() {
        var profile = GalaxyUnlockProfiles.fallback(-75);
        var jumped = leftWithCarAlreadyLocked(profile, false);
        approachSamples(jumped, profile, 10_000, true, -92, -92, -92, -68, -68, -68, -68);
        assertNull(jumped.nextProposal(16_000));

        var broadcast = leftWithCarAlreadyLocked(profile, false);
        approachSamples(broadcast, profile, 10_000, false, -92, -92, -92, -78, -68, -68, -68, -68);
        assertNull(broadcast.nextProposal(17_000));
    }

    @Test public void quickReturnCannotUnlockTwiceInAnAlreadyDispatchedApproach() {
        var profile = GalaxyUnlockProfiles.fallback(-75);
        var engine = leftWithCarAlreadyLocked(profile, true);

        approachSamples(engine, profile, 10_000, true, -92, -92, -92, -78, -68, -68, -68, -68);
        assertTrue(engine.unlockDispatchedThisApproach());
        assertNull(engine.nextProposal(17_000));
    }

    private static CarProximityEngine leftWithCarAlreadyLocked(GalaxyUnlockProfiles.Choice profile, boolean previouslyUnlocked) {
        var engine = new CarProximityEngine();
        approachSamples(engine, profile, true, -68, -68, -68);
        if (previouslyUnlocked) engine.markUnlocked();
        approachSamples(engine, profile, 4_000, true, -92, -92, -92, -92, -92, -92);
        assertEquals(GalaxyProximityPolicy.Visit.LEFT, engine.activePolicy(ControlDirection.UNLOCK).visit());
        var lock = engine.nextProposal(9_000);
        assertNotNull(lock);
        assertEquals(ControlDirection.LOCK, lock.direction());
        engine.consumeProposal(lock);
        engine.suppressPocketVisit(9_000);
        return engine;
    }

    @Test public void firstNearReadingOrInstantSignalJumpCannotOfferFallback() {
        var profile = GalaxyUnlockProfiles.fallback(-85);
        var nextToCar = new CarProximityEngine();
        approachSamples(nextToCar, profile, true, -72, -72, -72, -72);
        assertNull(nextToCar.nextProposal(4_000));

        var jumped = new CarProximityEngine();
        approachSamples(jumped, profile, true, -92, -92, -92, -72, -72, -72, -72);
        assertEquals(GalaxyProximityPolicy.Visit.NEAR, jumped.activePolicy(ControlDirection.UNLOCK).visit());
        assertNull(jumped.nextProposal(7_000));
    }

    @Test public void passiveRangingCannotOfferTheConnectedApproachFallback() {
        var engine = new CarProximityEngine();
        approachSamples(engine, GalaxyUnlockProfiles.fallback(-85), false, -92, -92, -92, -88, -72, -72, -72, -72);
        assertEquals(GalaxyProximityPolicy.Visit.NEAR, engine.activePolicy(ControlDirection.UNLOCK).visit());
        assertNull(engine.nextProposal(8_000));
    }

    @Test public void gapInConnectedSamplesCannotOfferAnApproachFallback() {
        var engine = new CarProximityEngine();
        var profile = GalaxyUnlockProfiles.fallback(-85);
        approachSamples(engine, profile, true, -92, -92, -92);
        assertTrue(engine.recordSample(new CarTransport.Sample("bound", -88, 7_000, 7_000, "connection"),
                true, true, true, () -> profile));
        for (long at = 8_000; at <= 12_000; at += 1_000) {
            assertTrue(engine.recordSample(new CarTransport.Sample("bound", -72, at, at, "connection"),
                    true, true, true, () -> profile));
        }
        assertEquals(GalaxyProximityPolicy.Visit.NEAR, engine.activePolicy(ControlDirection.UNLOCK).visit());
        assertNull(engine.nextProposal(12_000));
    }

    @Test public void sourceChangeCannotKeepOrPromoteAnApproachFallback() {
        var engine = new CarProximityEngine();
        var profile = GalaxyUnlockProfiles.fallback(-85);
        approachSamples(engine, profile, true, -92, -92, -92, -88, -72, -72, -72, -72);
        assertNotNull(engine.nextProposal(8_000));
        engine.changeSampleSource();
        assertEquals(GalaxyProximityPolicy.Visit.WAITING, engine.activePolicy(ControlDirection.UNLOCK).visit());
        samples(engine, profile, -72, 9_000, 12_000);
        assertNull(engine.nextProposal(12_000));
    }

    @Test public void requestsPreRefreshOnlyWhenApproachingUnlockOrRecheckingReconnect() {
        var profile = GalaxyUnlockProfiles.fallback(-70);
        var engine = new CarProximityEngine();
        engine.syncSettings(1, 1_000);
        engine.syncUnlockSelection(1);
        engine.setAclConnected(true, 1_000);
        samples(engine, profile, -92, 1_000, 10_000);
        assertEquals(GalaxyProximityPolicy.Visit.AWAY, engine.activePolicy(ControlDirection.UNLOCK).visit());
        assertFalse(engine.shouldPreRefreshForUnlock(10_000));

        // Crossing into NEAR while dwell/samples are still gathering enables pre-refresh.
        assertTrue(engine.recordSample(new CarTransport.Sample("bound", -60, 11_000, 11_000, "ble_scan"),
                true, true, () -> profile));
        assertTrue(engine.recordSample(new CarTransport.Sample("bound", -60, 11_500, 11_500, "ble_scan"),
                true, true, () -> profile));
        assertNull(engine.nextProposal(11_500));
        assertTrue(engine.shouldPreRefreshForUnlock(11_500));

        // Disconnecting after confirmed far and reconnecting immediately triggers pre-refresh on first verified sample.
        var reconnect = new CarProximityEngine();
        reconnect.syncSettings(1, 1_000);
        reconnect.syncUnlockSelection(1);
        reconnect.setAclConnected(true, 1_000);
        samples(reconnect, profile, -92, 1_000, 10_000);
        reconnect.setAclConnected(false, 11_000);
        reconnect.resetRangingAfterDisconnect(11_000);
        assertFalse(reconnect.shouldPreRefreshForUnlock(11_000));
        reconnect.setAclConnected(true, 20_000);
        reconnect.resetDistanceEvidence();
        var s = new CarTransport.Sample("bound", -62, 20_500, 20_500, "connection");
        assertTrue(reconnect.recordSample(s, true, true, true, () -> profile));
        reconnect.offerLateConnectionUnlock(s, profile, () -> true);
        assertTrue(reconnect.shouldPreRefreshForUnlock(20_500));

        var proposal = new GalaxyProximityPolicy.Proposal(ControlDirection.UNLOCK, 21_500L);
        reconnect.recordStaleUnlockFallback(proposal);
        assertTrue(reconnect.recentTransitions().stream().anyMatch(t -> "STALE_FALLBACK".equals(t.toState())));
    }

    private static void approachSamples(CarProximityEngine engine, GalaxyUnlockProfiles.Choice profile,
                                        boolean connection, int... readings) {
        approachSamples(engine, profile, 1_000, connection, readings);
    }

    private static void approachSamples(CarProximityEngine engine, GalaxyUnlockProfiles.Choice profile,
                                        long firstAt, boolean connection, int... readings) {
        String source = connection ? "connection" : "ble_scan";
        long at = firstAt;
        for (int rssi : readings) {
            assertTrue(engine.recordSample(new CarTransport.Sample("bound", rssi, at, at, source),
                    true, true, connection, () -> profile));
            at += 1_000;
        }
    }

    private static CarProximityEngine farWake() {
        CarProximityEngine engine = new CarProximityEngine();
        engine.syncSettings(1, 1_000);
        samples(engine, -92, 2_000, 2_000);
        engine.markOfficialWakeChosen(2_000);
        samples(engine, -92, 3_000, 10_000);
        return engine;
    }

    private static CarProximityEngine confirmedFar() {
        CarProximityEngine engine = new CarProximityEngine();
        engine.syncSettings(1, 1_000);
        engine.syncUnlockSelection(1);
        samples(engine, -90, 1_000, 10_000);
        assertEquals(GalaxyProximityPolicy.Visit.AWAY, engine.activePolicy(ControlDirection.UNLOCK).visit());
        return engine;
    }

    private static void samples(CarProximityEngine engine, int dbm, long from, long through) {
        var profile = GalaxyUnlockProfiles.fallback(GalaxyProximityPolicy.NEAR_DBM);
        samples(engine, profile, dbm, from, through);
    }

    private static void samples(CarProximityEngine engine, GalaxyUnlockProfiles.Choice profile, int dbm,
                                long from, long through) {
        for (long at = from; at <= through; at += 1_000) {
            assertTrue(engine.recordSample(new CarTransport.Sample("bound", dbm, at, at, "ble_scan"),
                    true, true, () -> profile));
        }
    }

    @Test public void recordsThrottledBeaconDiagnosticsWithoutSpammingTransitions() {
        var engine = new CarProximityEngine();
        assertFalse(engine.recordBeaconDecision(
                new VehicleBeaconVerifier.Evaluation(VehicleBeaconVerifier.Verdict.CACHED,
                        VehicleBeaconVerifier.Reason.CACHED), true, -70, 1_000L));
        assertTrue(engine.recordBeaconDecision(
                new VehicleBeaconVerifier.Evaluation(VehicleBeaconVerifier.Verdict.DISCOVERY_HINT,
                        VehicleBeaconVerifier.Reason.HINT_GENERIC_NAME), false, -84, 1_000L));
        assertFalse(engine.recordBeaconDecision(
                new VehicleBeaconVerifier.Evaluation(VehicleBeaconVerifier.Verdict.DISCOVERY_HINT,
                        VehicleBeaconVerifier.Reason.HINT_GENERIC_NAME), false, -82, 2_000L));
        assertTrue(engine.recordBeaconDecision(
                new VehicleBeaconVerifier.Evaluation(VehicleBeaconVerifier.Verdict.MATCHED,
                        VehicleBeaconVerifier.Reason.MATCH_VENDOR_TAIL), false, -76, 2_500L));
        assertEquals(2, engine.recentTransitions().size());
        assertEquals("BEACON:UNBOUND", engine.recentTransitions().get(1).fromState());
        assertEquals("MATCH_VENDOR_TAIL", engine.recentTransitions().get(1).toState());
    }

    @Test public void ut01OptimisticUnlockAfterAbsenceWithoutFarSamples() {
        var profile = GalaxyUnlockProfiles.fallback(-75);
        var engine = new CarProximityEngine();
        engine.syncSettings(1, 0L);
        engine.onSignalTick(0L, false, 0L, 1_000_000L);
        engine.onSignalTick(30_000L, false, 0L, 1_030_000L);
        assertTrue(engine.confirmedAbsentSinceMs() > 0L);
        assertTrue(engine.isInferredLocked());

        // Enter near field directly without any far samples (e.g. exiting elevator next to the car).
        assertTrue(engine.recordSample(new CarTransport.Sample("bound", -65, 31_000L, 31_000L, "ble_scan"),
                true, true, false, false, () -> profile));
        assertTrue(engine.shouldPreRefreshForUnlock(31_000L));
        assertTrue(engine.hasUnlockApproachTrend(31_000L));
        assertNull(engine.nextProposal(31_000L));
        assertTrue(engine.recordSample(new CarTransport.Sample("bound", -65, 31_800L, 31_800L, "ble_scan"),
                true, true, false, false, () -> profile));

        var proposal = engine.nextProposal(31_800L);
        assertNotNull(proposal);
        assertEquals(ControlDirection.UNLOCK, proposal.direction());
        assertEquals(GalaxyProximityPolicy.ProposalSource.OPTIMISTIC_RETURN, proposal.source());
    }

    @Test public void ut02SingleFarBeaconThenConnectedNearHandoffUnlocks() {
        var profile = GalaxyUnlockProfiles.fallback(-75);
        var engine = new CarProximityEngine();
        engine.syncSettings(1, 0L);
        engine.onSignalTick(0L, false, 0L, 1_000_000L);
        engine.onSignalTick(30_000L, false, 0L, 1_030_000L);
        assertTrue(engine.recordSample(new CarTransport.Sample("bound", -92, 30_200L, 30_200L, "ble_scan"),
                false, true, false, false, () -> profile));
        engine.changeSampleSource();
        assertTrue(engine.recordSample(new CarTransport.Sample("bound", -68, 30_600L, 30_600L, "connection"),
                false, true, true, false, () -> profile));
        assertTrue(engine.recordSample(new CarTransport.Sample("bound", -68, 31_500L, 31_500L, "connection"),
                false, true, true, false, () -> profile));

        var proposal = engine.nextProposal(31_500L);
        assertNotNull(proposal);
        assertEquals(ControlDirection.UNLOCK, proposal.direction());
    }

    @Test public void ut03LongAbsencePreservesArmedAndInferredLockAcrossRpaRotation() {
        var profile = GalaxyUnlockProfiles.fallback(-75);
        var engine = new CarProximityEngine();
        engine.syncSettings(1, 0L);
        engine.onSignalTick(0L, false, 0L, 1_000_000L);
        engine.onSignalTick(25_000L, false, 0L, 1_025_000L);
        assertTrue(engine.confirmedAbsentSinceMs() > 0L);
        assertTrue(engine.isInferredLocked());

        var visit = engine.returnForAddressChange("11:22:33:44:55:01", "11:22:33:44:55:02", true);
        engine.resetRangingForAddressChange(2L, 1_200_000L, "11:22:33:44:55:02");
        engine.restoreDisconnectedVisit(visit);

        assertTrue(engine.confirmedAbsentSinceMs() > 0L);
        assertTrue(engine.isInferredLocked());

        assertTrue(engine.recordSample(new CarTransport.Sample("11:22:33:44:55:02", -65, 1_200_500L, 1_200_500L, "ble_scan"),
                false, true, false, false, () -> profile));
        assertTrue(engine.recordSample(new CarTransport.Sample("11:22:33:44:55:02", -65, 1_201_400L, 1_201_400L, "ble_scan"),
                false, true, false, false, () -> profile));
        var proposal = engine.nextProposal(1_201_400L);
        assertNotNull(proposal);
        assertEquals(ControlDirection.UNLOCK, proposal.direction());
    }

    @Test public void ut04FortyFiveSecondAutoRelockDoesNotTriggerLoopWhileRemainingNear() {
        var profile = GalaxyUnlockProfiles.fallback(-75);
        var engine = new CarProximityEngine();
        engine.syncSettings(1, 0L);
        engine.onSignalTick(0L, false, 0L, 1_000_000L);
        engine.onSignalTick(30_000L, false, 0L, 1_030_000L);
        assertTrue(engine.recordSample(new CarTransport.Sample("bound", -65, 31_000L, 31_000L, "ble_scan"),
                false, true, false, false, () -> profile));
        assertTrue(engine.recordSample(new CarTransport.Sample("bound", -65, 31_900L, 31_900L, "ble_scan"),
                false, true, false, false, () -> profile));
        var unlocked = engine.nextProposal(31_900L);
        assertNotNull(unlocked);
        engine.consumeProposal(unlocked);
        engine.markUnlocked();
        engine.onUnlockCompleted();
        assertFalse(engine.isInferredLocked());
        assertTrue(engine.unlockConsumedForVisit());

        // Stay stationary at -65 dBm for 120 seconds (past official 45s auto-relock): must not loop.
        for (long t = 33_000L; t <= 153_000L; t += 1_000L) {
            engine.onSignalTick(t, true, t, 1_000_000L + t);
            assertTrue(engine.recordSample(new CarTransport.Sample("bound", -65, t, t, "ble_scan"),
                    true, true, false, false, () -> profile));
            assertNull(engine.nextProposal(t));
        }

        // Only after walking away (>= 25s absence) can another optimistic unlock fire.
        engine.onSignalTick(154_000L, false, 153_000L, 1_154_000L);
        engine.onSignalTick(185_000L, false, 153_000L, 1_185_000L);
        assertTrue(engine.confirmedAbsentSinceMs() > 0L);
        assertFalse(engine.unlockConsumedForVisit());
        assertTrue(engine.recordSample(new CarTransport.Sample("bound", -65, 186_000L, 186_000L, "ble_scan"),
                false, true, false, false, () -> profile));
        assertTrue(engine.recordSample(new CarTransport.Sample("bound", -65, 186_900L, 186_900L, "ble_scan"),
                false, true, false, false, () -> profile));
        assertNotNull(engine.nextProposal(186_900L));
    }

    @Test public void ut05ColdStartBesideCarNeverUnlocksWithoutDeparture() {
        var profile = GalaxyUnlockProfiles.fallback(-75);
        var engine = new CarProximityEngine();
        engine.syncSettings(1, 1_000L);
        for (long t = 1_000L; t <= 15_000L; t += 1_000L) {
            assertTrue(engine.recordSample(new CarTransport.Sample("bound", -62, t, t, "ble_scan"),
                    false, true, false, false, () -> profile));
            assertNull(engine.nextProposal(t));
        }
        assertEquals(0L, engine.confirmedAbsentSinceMs());
        assertFalse(engine.isInferredLocked());
    }

    @Test public void ut09ChargingBlocksOptimisticReturnUnlockEvenWhenAbsentAndNear() {
        var profile = GalaxyUnlockProfiles.fallback(-75);
        var engine = new CarProximityEngine();
        engine.syncSettings(1, 0L);
        engine.onSignalTick(0L, false, 0L, 1_000_000L);
        engine.onSignalTick(30_000L, false, 0L, 1_030_000L);
        assertTrue(engine.recordSample(new CarTransport.Sample("bound", -65, 31_000L, 31_000L, "ble_scan"),
                false, true, false, true, () -> profile));
        assertTrue(engine.recordSample(new CarTransport.Sample("bound", -65, 31_900L, 31_900L, "ble_scan"),
                false, true, false, true, () -> profile));
        assertNull(engine.nextProposal(31_900L));
    }
}
