package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.ScanSettings;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit tests (zero Robolectric, zero JDK 9+ APIs) covering screen-off BLE proximity
 * unlock fixes, prefix identity guards, manual-intervention pause protection, fresh-connection
 * 500ms ranging, POWER_SAVE Doze discipline, and session-scoped diagnostic blackbox / micro-trace
 * causal markers.
 */
public final class BleKeyScreenOffUnlockAndDiagnosticsTest {
    private static final String KEY_MAC = "AA:BB:CC:11:22:33";
    private static final String KEY_MAC_2 = "DD:EE:FF:44:55:66";
    private static final String AUDIO_MAC = "11:22:33:AA:BB:CC";
    private static final String COMP_MAC_1 = "22:33:44:55:66:77";
    private static final String COMP_MAC_2 = "33:44:55:66:77:88";
    private static final String SAMPLE_UUID = "0000fff0-0000-1000-8000-00805f9b34fb";

    @Test
    public void outdoorScreenOffAutoUnlockKeepsBalancedScanWhileHomeAndStandbyUseLowPower() {
        assertTrue(GalaxyKeyPowerSavePolicy.shouldKeepBalancedForScreenOffUnlock(
                false, false, false, false, true));
        assertEquals(ScanSettings.SCAN_MODE_BALANCED,
                GalaxyKeyPowerSavePolicy.desiredScanMode(false, false, true, true));
        assertEquals(15_000L, GalaxyKeyPowerSavePolicy.tickIntervalMs(false, true, false, false));

        assertEquals(ScanSettings.SCAN_MODE_LOW_LATENCY,
                GalaxyKeyPowerSavePolicy.desiredScanMode(true, false, true, true));

        assertFalse(GalaxyKeyPowerSavePolicy.shouldKeepBalancedForScreenOffUnlock(
                false, true, false, false, true));
        assertFalse(GalaxyKeyPowerSavePolicy.shouldKeepBalancedForScreenOffUnlock(
                false, false, true, false, true));
        assertFalse(GalaxyKeyPowerSavePolicy.shouldKeepBalancedForScreenOffUnlock(
                false, false, false, true, true));
        assertFalse(GalaxyKeyPowerSavePolicy.shouldKeepBalancedForScreenOffUnlock(
                false, false, false, false, false));
        assertFalse(GalaxyKeyPowerSavePolicy.shouldKeepBalancedForScreenOffUnlock(
                true, false, false, false, true));

        assertEquals(ScanSettings.SCAN_MODE_LOW_POWER,
                GalaxyKeyPowerSavePolicy.desiredScanMode(false, true, true, true));
        assertEquals(ScanSettings.SCAN_MODE_LOW_POWER,
                GalaxyKeyPowerSavePolicy.desiredScanMode(false, false, true, false));
    }

    @Test
    public void broadcastObservedPairedKeyFallsBackToZeroTimerPassiveStandbyAfter60sScreenOffSilence() {
        GenericKeyProbePolicy policy = new GenericKeyProbePolicy();
        policy.onBroadcastSample(10_000L);
        assertTrue(policy.isBroadcastObserved());

        assertFalse(policy.evaluate(
                69_999L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());

        GenericKeyProbePolicy.Decision fallback = policy.evaluate(
                70_000L, false, false, false, false, KEY_MAC, false, false, false, false);
        assertTrue(fallback.shouldProbe());
        assertEquals(GenericKeyProbePolicy.Mode.PASSIVE_STANDBY, fallback.mode());
        assertTrue(fallback.passiveAutoConnect());
        assertEquals(KEY_MAC, fallback.targetAddress());

        assertEquals(GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS,
                policy.clampTickDelayMs(GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS, false, 75_000L));

        assertFalse(policy.evaluate(
                80_000L, true, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
    }

    @Test
    public void powerSaveTierSuppressesScreenOffDozeExitProbingAndCleansPendingWindowOnTierSwitch() {
        // 1. Explicit AUTO vs POWER_SAVE comparison on broadcastObserved silent key exiting Doze
        GenericKeyProbePolicy autoPolicy = new GenericKeyProbePolicy();
        autoPolicy.onBroadcastSample(10_000L);
        assertEquals(GenericKeyProbePolicy.Mode.PASSIVE_STANDBY,
                autoPolicy.evaluate(75_000L, false, false, false, false, KEY_MAC, false, false, false, false).mode());
        assertTrue(autoPolicy.onDozeExit(80_000L, GenericKeyProbePolicy.Sensitivity.AUTO));
        GenericKeyProbePolicy.Decision autoWake = autoPolicy.evaluate(
                80_000L, false, false, false, false, KEY_MAC, false, false, false, false,
                GenericKeyProbePolicy.Sensitivity.AUTO);
        assertTrue(autoWake.shouldProbe());
        assertEquals(GenericKeyProbePolicy.Mode.DIRECT_FAST, autoWake.mode());
        assertFalse(autoPolicy.onDozeExit(95_000L, GenericKeyProbePolicy.Sensitivity.AUTO));
        assertEquals(GenericKeyProbePolicy.Mode.PASSIVE_STANDBY,
                autoPolicy.evaluate(90_000L, false, false, false, false, KEY_MAC, false, false, false, false).mode());

        GenericKeyProbePolicy powerSavePolicy = new GenericKeyProbePolicy();
        powerSavePolicy.setSensitivity(GenericKeyProbePolicy.Sensitivity.POWER_SAVE);
        powerSavePolicy.onBroadcastSample(10_000L);
        assertFalse(powerSavePolicy.evaluate(
                75_000L, false, false, false, false, KEY_MAC, false, false, false, false,
                GenericKeyProbePolicy.Sensitivity.POWER_SAVE).shouldProbe());
        // Exiting Doze while screen-off in POWER_SAVE MUST NOT open an 8s DIRECT_FAST window
        assertFalse(powerSavePolicy.onDozeExit(80_000L, GenericKeyProbePolicy.Sensitivity.POWER_SAVE));
        GenericKeyProbePolicy.Decision psAfterDoze = powerSavePolicy.evaluate(
                80_000L, false, false, false, false, KEY_MAC, false, false, false, false,
                GenericKeyProbePolicy.Sensitivity.POWER_SAVE);
        assertFalse(psAfterDoze.shouldProbe());
        assertEquals(GenericKeyProbePolicy.Mode.NONE, psAfterDoze.mode());

        // Silent-only key (broadcastObserved=false) in POWER_SAVE also refuses unscheduled Doze-exit active windows
        GenericKeyProbePolicy silentPowerSave = new GenericKeyProbePolicy();
        silentPowerSave.setSensitivity(GenericKeyProbePolicy.Sensitivity.POWER_SAVE);
        assertFalse(silentPowerSave.onDozeExit(50_000L, GenericKeyProbePolicy.Sensitivity.POWER_SAVE));

        // 2. Dynamic tier switching: AUTO (active Doze DIRECT_FAST window) -> POWER_SAVE -> AUTO -> HIGH
        GenericKeyProbePolicy switching = new GenericKeyProbePolicy();
        switching.onBroadcastSample(10_000L);
        assertTrue(switching.onDozeExit(80_000L, GenericKeyProbePolicy.Sensitivity.AUTO));
        assertEquals(GenericKeyProbePolicy.Mode.DIRECT_FAST,
                switching.evaluate(80_000L, false, false, false, false, KEY_MAC, false, false, false, false,
                        GenericKeyProbePolicy.Sensitivity.AUTO).mode());
        assertTrue(switching.hasActiveWindow(81_000L));

        // Switching to POWER_SAVE mid-window immediately cancels DIRECT_FAST and parks in STOP
        GenericKeyProbePolicy.Decision switchedToPs = switching.evaluate(
                82_000L, false, false, false, false, KEY_MAC, false, false, false, false,
                GenericKeyProbePolicy.Sensitivity.POWER_SAVE);
        assertFalse(switchedToPs.shouldProbe());
        assertFalse(switching.hasActiveWindow(82_000L));

        // Switching back to AUTO restores screen-off PASSIVE_STANDBY, and HIGH opens active DIRECT_FAST
        GenericKeyProbePolicy.Decision switchedBackAuto = switching.evaluate(
                85_000L, false, false, false, false, KEY_MAC, false, false, false, false,
                GenericKeyProbePolicy.Sensitivity.AUTO);
        assertEquals(GenericKeyProbePolicy.Mode.PASSIVE_STANDBY, switchedBackAuto.mode());
        GenericKeyProbePolicy.Decision switchedToHigh = switching.evaluate(
                86_000L, false, false, false, false, KEY_MAC, false, false, false, false,
                GenericKeyProbePolicy.Sensitivity.HIGH);
        assertEquals(GenericKeyProbePolicy.Mode.DIRECT_FAST, switchedToHigh.mode());
    }

    @Test
    public void prefixRuleRejectsUnbondedTemporaryCandidatesFromAutoConfirmAndRanging() {
        GenericKeyProfile prefixOnly = new GenericKeyProfile(
                "", "BYD_", GenericKeyProfile.MatchMode.NAME_PREFIX,
                "", GenericKeyProfile.NO_MANUFACTURER_ID, "", "", "");

        // 1. Unbonded, unconnected nearby scan candidate MUST NOT be written into confirmed keys
        KeySetupAdvisor.MergedBleCandidate nearbyUnbonded = new KeySetupAdvisor.MergedBleCandidate(
                KEY_MAC, "BYD_HAN_9981", -66, -127, false, false, false,
                SAMPLE_UUID, 0x0960, KEY_MAC, Collections.<String>emptyList());
        GenericKeyProfile afterUnbonded = GenericKeyBindDialog.enrichDraftFromUniqueCandidate(
                prefixOnly, Collections.singletonList(nearbyUnbonded));
        assertFalse(afterUnbonded.hasScreenOffHardwareFilter());
        assertTrue(afterUnbonded.knownKeyAddresses().isEmpty());
        // Unnamed frame from that unconfirmed device MUST NOT match
        assertFalse(afterUnbonded.matchesAdvertisement(KEY_MAC, ""));

        // 2. Runtime advertisement identity treats unbonded prefix candidate as DISCOVERY_ONLY
        assertEquals(GenericKeyProbePolicy.RuntimeAdIdentity.DISCOVERY_ONLY,
                GenericKeyProbePolicy.evaluateRuntimeAdvertisementIdentity(
                        prefixOnly, KEY_MAC, "BYD_HAN_9981", "", Collections.<String>emptyList()));
    }

    @Test
    public void prefixRuleBlocksAmbiguousDualBondedCarsInDialogFilterAndRuntimeUntilUniquelyConnected() {
        GenericKeyProfile prefixOnly = new GenericKeyProfile(
                "", "BYD_", GenericKeyProfile.MatchMode.NAME_PREFIX,
                "", GenericKeyProfile.NO_MANUFACTURER_ID, "", "", "");

        KeySetupAdvisor.MergedBleCandidate bondedCar1 = new KeySetupAdvisor.MergedBleCandidate(
                KEY_MAC, "BYD_HAN_9981", -68, -127, false, true, false,
                SAMPLE_UUID, 0x0960, KEY_MAC, Collections.<String>emptyList());
        KeySetupAdvisor.MergedBleCandidate bondedCar2 = new KeySetupAdvisor.MergedBleCandidate(
                KEY_MAC_2, "BYD_SEAL_2204", -72, -127, false, true, false,
                SAMPLE_UUID, 0x0960, KEY_MAC_2, Collections.<String>emptyList());

        // 1. Dialog refuses auto-confirm when >= 2 same-prefix candidates exist
        GenericKeyProfile untouched = GenericKeyBindDialog.enrichDraftFromUniqueCandidate(
                prefixOnly, Arrays.asList(bondedCar1, bondedCar2));
        assertFalse(untouched.hasScreenOffHardwareFilter());

        // 2. Screen-off hardware filter refuses installing multiple same-prefix bonded addresses
        List<String> twoBonded = Arrays.asList(KEY_MAC, KEY_MAC_2);
        assertEquals("", GenericKeyProbePolicy.selectUniqueBondedFallbackAddress(prefixOnly, twoBonded));
        assertTrue(GenericKeyBroadcastParser.buildFilterSpecs(prefixOnly, false, twoBonded).isEmpty());

        // Unique single bonded vehicle still gets its single DEVICE_ADDRESS hardware filter
        List<GenericKeyBroadcastParser.FilterSpec> singleBondedSpecs =
                GenericKeyBroadcastParser.buildFilterSpecs(prefixOnly, false, Collections.singletonList(KEY_MAC));
        assertEquals(1, singleBondedSpecs.size());
        assertEquals(KEY_MAC, singleBondedSpecs.get(0).value());

        // 3. Runtime scan keeps both dual-bonded cars as DISCOVERY_ONLY until one uniquely GATT-connects
        assertEquals(GenericKeyProbePolicy.RuntimeAdIdentity.DISCOVERY_ONLY,
                GenericKeyProbePolicy.evaluateRuntimeAdvertisementIdentity(
                        prefixOnly, KEY_MAC, "BYD_HAN_9981", "", twoBonded));
        assertEquals(GenericKeyProbePolicy.RuntimeAdIdentity.DISCOVERY_ONLY,
                GenericKeyProbePolicy.evaluateRuntimeAdvertisementIdentity(
                        prefixOnly, KEY_MAC_2, "BYD_SEAL_2204", "", twoBonded));

        // Once KEY_MAC_2 is uniquely GATT-connected, only KEY_MAC_2 is CONFIRMED_KEY
        assertEquals(GenericKeyProbePolicy.RuntimeAdIdentity.CONFIRMED_KEY,
                GenericKeyProbePolicy.evaluateRuntimeAdvertisementIdentity(
                        prefixOnly, KEY_MAC_2, "BYD_SEAL_2204", KEY_MAC_2, twoBonded));
        assertEquals(GenericKeyProbePolicy.RuntimeAdIdentity.DISCOVERY_ONLY,
                GenericKeyProbePolicy.evaluateRuntimeAdvertisementIdentity(
                        prefixOnly, KEY_MAC, "BYD_HAN_9981", KEY_MAC_2, twoBonded));
    }

    @Test
    public void prefixRuleExcludesCarAudioOverlapAcrossProfileDialogFilterAndRuntime() {
        // 1. Profile constructor & mutators strip carAudioAddress from primary and confirmedAddresses
        GenericKeyProfile overlapped = new GenericKeyProfile(
                AUDIO_MAC, "BYD_", GenericKeyProfile.MatchMode.NAME_PREFIX,
                "", GenericKeyProfile.NO_MANUFACTURER_ID,
                AUDIO_MAC + "," + KEY_MAC, AUDIO_MAC, "BYD_AUDIO");
        assertEquals("", overlapped.address());
        assertEquals(Collections.singletonList(KEY_MAC), overlapped.knownKeyAddresses());
        assertFalse(overlapped.isKnownKeyAddress(AUDIO_MAC));
        assertFalse(overlapped.matchesAdvertisement(AUDIO_MAC, "BYD_AUDIO"));
        assertFalse(overlapped.matchesAdvertisement(AUDIO_MAC, ""));

        GenericKeyProfile prefixWithAudio = new GenericKeyProfile(
                "", "BYD_", GenericKeyProfile.MatchMode.NAME_PREFIX,
                "", GenericKeyProfile.NO_MANUFACTURER_ID, "", AUDIO_MAC, "BYD_AUDIO");
        assertEquals(prefixWithAudio, prefixWithAudio.withLearnedObservation(AUDIO_MAC, SAMPLE_UUID, 0x0960));
        assertEquals(prefixWithAudio, prefixWithAudio.withVerifiedConnectedAddress(AUDIO_MAC));

        // 2. Dialog ignores car-audio candidate even if bonded & matching prefix, and still enriches unique real key
        KeySetupAdvisor.MergedBleCandidate audioCandidate = new KeySetupAdvisor.MergedBleCandidate(
                AUDIO_MAC, "BYD_AUDIO", -55, -127, true, true, false,
                "0000110b-0000-1000-8000-00805f9b34fb", GenericKeyProfile.NO_MANUFACTURER_ID,
                AUDIO_MAC, Collections.<String>emptyList());
        GenericKeyProfile onlyAudio = GenericKeyBindDialog.enrichDraftFromUniqueCandidate(
                prefixWithAudio, Collections.singletonList(audioCandidate));
        assertFalse(onlyAudio.hasScreenOffHardwareFilter());
        assertTrue(onlyAudio.knownKeyAddresses().isEmpty());

        KeySetupAdvisor.MergedBleCandidate realBondedKey = new KeySetupAdvisor.MergedBleCandidate(
                KEY_MAC, "BYD_BLE_KEY", -68, -127, false, true, false,
                SAMPLE_UUID, 0x0960, KEY_MAC, Collections.<String>emptyList());
        GenericKeyProfile enrichedRealKey = GenericKeyBindDialog.enrichDraftFromUniqueCandidate(
                prefixWithAudio, Arrays.asList(audioCandidate, realBondedKey));
        assertEquals(KEY_MAC, enrichedRealKey.address());
        assertEquals(Collections.singletonList(KEY_MAC), enrichedRealKey.knownKeyAddresses());

        // 3. Runtime filter & advertisement identity reject carAudioAddress
        assertEquals("", GenericKeyProbePolicy.selectUniqueBondedFallbackAddress(
                prefixWithAudio, Collections.singletonList(AUDIO_MAC)));
        assertEquals(KEY_MAC, GenericKeyProbePolicy.selectUniqueBondedFallbackAddress(
                prefixWithAudio, Arrays.asList(AUDIO_MAC, KEY_MAC)));
        assertEquals(GenericKeyProbePolicy.RuntimeAdIdentity.REJECTED,
                GenericKeyProbePolicy.evaluateRuntimeAdvertisementIdentity(
                        prefixWithAudio, AUDIO_MAC, "BYD_AUDIO", AUDIO_MAC, Arrays.asList(AUDIO_MAC, KEY_MAC)));
    }

    @Test
    public void prefixRulePreservesVerifiedPrimaryAddressAgainstCompanionAndSecondaryObservations() {
        GenericKeyProfile prefixOnly = new GenericKeyProfile(
                "", "BYD_", GenericKeyProfile.MatchMode.NAME_PREFIX,
                "", GenericKeyProfile.NO_MANUFACTURER_ID, "", AUDIO_MAC, "BYD_AUDIO");

        // 1. Merged candidate with companion scan channels must keep verified primary and NOT absorb companions
        KeySetupAdvisor.MergedBleCandidate mergedWithCompanions = new KeySetupAdvisor.MergedBleCandidate(
                KEY_MAC, "BYD_HAN_9981", -68, -74, false, true, false,
                SAMPLE_UUID, 0x0960,
                KEY_MAC + "," + COMP_MAC_1 + "," + COMP_MAC_2,
                Arrays.asList(COMP_MAC_1, COMP_MAC_2));
        GenericKeyProfile enriched = GenericKeyBindDialog.enrichDraftFromUniqueCandidate(
                prefixOnly, Collections.singletonList(mergedWithCompanions));
        assertEquals(KEY_MAC, enriched.address());
        assertEquals(Collections.singletonList(KEY_MAC), enriched.knownKeyAddresses());
        assertFalse(enriched.matchesAdvertisement(COMP_MAC_2, ""));

        // 2. Subsequent runtime learned observation on a secondary confirmed address preserves primary address
        GenericKeyProfile afterSecondary = enriched.withLearnedObservation(
                KEY_MAC_2, "", GenericKeyProfile.NO_MANUFACTURER_ID);
        assertEquals(KEY_MAC, afterSecondary.address());
        assertEquals(KEY_MAC, afterSecondary.activeScanAddress());
        assertEquals(Arrays.asList(KEY_MAC, KEY_MAC_2), afterSecondary.knownKeyAddresses());
    }

    @Test
    public void galaxyEngineReplayPreservesManualInterventionAcrossWifiSuspendWithoutLateConnectionUnlock() {
        CarProximityEngine galaxy = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        GalaxyUnlockProfiles.Choice choice = new GalaxyUnlockProfiles.Choice(
                "默认解锁", -72, Collections.<GalaxyUnlockProfiles.Period>emptyList(), false, "default", true, false);
        galaxy.syncSettings(1L, 0L);
        galaxy.syncUnlockSelection(1L);

        // Establish initial connection & far sample, then interrupt visit with another manual control at t = 1_000ms
        galaxy.setAclConnected(true, 500L);
        CarTransport.Sample initSample = new CarTransport.Sample(KEY_MAC, -86, 500L, 500L, "CONNECTION");
        galaxy.recordSample(initSample, true, true, true, () -> choice);
        galaxy.suppressPocketVisit(1_000L);
        assertTrue(galaxy.isPocketSuppressed());

        // 1 second later (t = 2_000ms), home Wi-Fi toggle suspends automation without real departure
        galaxy.suspendAutomation(2_000L);
        assertTrue("Temporary pause must NOT clear manual intervention pocketSuppressed",
                galaxy.isPocketSuppressed());

        // Resume same key with weak-to-strong signal (no confirmed departure); 7.5s post-intervention = 8_500ms
        int[] replayRssi = new int[]{-88, -86, -84, -79, -74, -70, -68, -66, -65, -65, -65, -65, -65};
        long t = 2_500L;
        galaxy.setAclConnected(true, t);
        for (int i = 0; i < replayRssi.length; i++) {
            int rssi = replayRssi[i];
            CarTransport.Sample beacon = new CarTransport.Sample(KEY_MAC, rssi, t, t, "BROADCAST");
            galaxy.recordSample(beacon, true, true, false, () -> choice);
            galaxy.recordLateConnectionBroadcast(galaxy, beacon, choice);

            long connAt = t + 200L;
            CarTransport.Sample conn = new CarTransport.Sample(KEY_MAC, rssi, connAt, connAt, "CONNECTION");
            galaxy.recordSample(conn, true, true, true, () -> choice);
            galaxy.offerLateConnectionUnlock(conn, choice, () -> true);

            GalaxyProximityPolicy.Proposal proposal = galaxy.nextProposal(connAt);
            if (proposal != null && proposal.direction() == ControlDirection.UNLOCK) {
                assertFalse("Must not emit UNLOCK_LATE_CONNECTION without real departure",
                        proposal.lateConnection());
            }
            assertNull("Expected zero unlock proposal after un-departed manual intervention + Wi-Fi toggle at t=" + connAt,
                    proposal);
            t += 500L;
        }
    }

    @Test
    public void signalLoss20sAndAbsence25sDistinguishActivePauseAndBluetoothOffFromRealDeparture() {
        // 1. Active pause / Bluetooth OFF for 30s must NOT count as 20s signal loss or 25s vehicle departure
        CarProximityEngine pausedEngine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        pausedEngine.syncSettings(1L, 1_000L);
        pausedEngine.observeOwnBroadcast(5_000L);
        pausedEngine.observeBoundLink(GalaxyKeyAcl.GattState.ABSENT, 5_000L);
        pausedEngine.onSignalTick(5_000L, false, 5_000L, 1_766_790_005_000L, true);
        pausedEngine.suppressPocketVisit(6_000L);
        assertTrue(pausedEngine.isPocketSuppressed());

        // Turn Bluetooth OFF at t = 7_000 .. 37_000 (30 seconds without samples due to BT OFF)
        pausedEngine.onSignalTick(7_000L, false, 5_000L, 1_766_790_007_000L, false);
        assertFalse(pausedEngine.resetAfterSignalLoss(30_000L, false, () -> false));
        pausedEngine.onSignalTick(37_000L, false, 5_000L, 1_766_790_037_000L, false);
        assertFalse(pausedEngine.isInferredLocked());
        assertTrue(pausedEngine.isPocketSuppressed());

        // Bluetooth turns back ON at t = 38_000: immediate resume tick before first BLE packet MUST NOT false-depart
        pausedEngine.observeBoundLink(GalaxyKeyAcl.GattState.ABSENT, 38_000L);
        pausedEngine.onSignalTick(38_000L, false, 5_000L, 1_766_790_038_000L, true);
        assertFalse(pausedEngine.resetAfterSignalLoss(38_000L, true, () -> false));
        assertFalse(pausedEngine.isInferredLocked());
        assertTrue(pausedEngine.isPocketSuppressed());

        // Now if Bluetooth stays actively monitoring with NO car signal for 25s (38_000 -> 63_000), real departure confirms
        pausedEngine.onSignalTick(63_000L, false, 5_000L, 1_766_790_063_000L, true);
        assertTrue(pausedEngine.isInferredLocked());
        assertFalse(pausedEngine.isPocketSuppressed());

        // 2. Direct 20s signal loss during continuous active monitoring clears pocketSuppressed
        CarProximityEngine activeLossEngine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        activeLossEngine.syncSettings(1L, 1_000L);
        activeLossEngine.observeOwnBroadcast(10_000L);
        activeLossEngine.observeBoundLink(GalaxyKeyAcl.GattState.ABSENT, 10_000L);
        activeLossEngine.suppressPocketVisit(11_000L);
        assertTrue(activeLossEngine.isPocketSuppressed());
        assertTrue(activeLossEngine.resetAfterSignalLoss(31_000L, true, () -> false));
        assertFalse(activeLossEngine.isPocketSuppressed());
    }

    @Test
    public void freshTrustedKeyConnectionKeeps500msNormalRangingAfterLongScreenOffAndReacceleratesOnApproach() {
        // Screen has been off for 5 minutes (screenOffSinceMs = 10_000, now = 310_000), car audio disconnected
        long screenOffSinceMs = 10_000L;
        long keyConnectedSinceMs = 310_000L;

        // Fresh connection window [0, 15_000ms) MUST stay at 500ms normal ranging (connectedDwell == false)
        assertFalse(GalaxyKeyPowerSavePolicy.isScreenOffConnectedDwell(
                false, true, false, false, false, screenOffSinceMs, keyConnectedSinceMs, 310_000L));
        assertFalse(GalaxyKeyPowerSavePolicy.isScreenOffConnectedDwell(
                false, true, false, false, false, screenOffSinceMs, keyConnectedSinceMs, 324_999L));
        assertEquals(500L, GalaxyKeyPowerSavePolicy.tickIntervalMs(true, false, false, false));
        assertEquals(500L, GalaxyKeyPowerSavePolicy.connectedRssiIntervalMs(false));

        // Past 15s stationary without approach trend -> relaxes to 2000ms dwell
        assertTrue(GalaxyKeyPowerSavePolicy.isScreenOffConnectedDwell(
                false, true, false, false, false, screenOffSinceMs, keyConnectedSinceMs, 325_000L));
        assertEquals(2_000L, GalaxyKeyPowerSavePolicy.tickIntervalMs(true, false, false, true));

        // Subsequent approaching trend on CarProximityEngine immediately re-accelerates back to 500ms
        CarProximityEngine galaxy = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        CarProximityEngine generic = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        GalaxyUnlockProfiles.Choice choice = new GalaxyUnlockProfiles.Choice(
                "默认解锁", -75, Collections.<GalaxyUnlockProfiles.Period>emptyList());
        galaxy.syncSettings(1L, 300_000L);
        galaxy.syncUnlockSelection(1L);
        generic.syncSettings(1L, 300_000L);
        generic.syncUnlockSelection(1L);

        // Stationary far samples around -90 .. -89 dBm for 20s -> no approach trend, settles into 2s dwell
        long stationaryTs = 310_000L;
        for (int i = 0; i < 6; i++) {
            int rssi = (i % 2 == 0) ? -90 : -89;
            galaxy.recordSample(new CarTransport.Sample(KEY_MAC, rssi, stationaryTs, stationaryTs, "CONNECTION"),
                    true, true, true, () -> choice);
            generic.recordSample(new CarTransport.Sample(KEY_MAC, rssi, stationaryTs, stationaryTs, "connection"),
                    true, true, true, () -> choice);
            stationaryTs += 2_000L;
        }
        assertFalse(galaxy.hasUnlockApproachTrend(326_000L));
        assertFalse(generic.hasUnlockApproachTrend(326_000L));
        assertTrue(GalaxyKeyPowerSavePolicy.isScreenOffConnectedDwell(
                false, true, false, false, galaxy.hasUnlockApproachTrend(326_000L),
                screenOffSinceMs, keyConnectedSinceMs, 326_000L));

        // Owner starts walking toward car at t = 328_000 (-90 -> -85 dBm, +5 dB rise) -> snaps back to 500ms!
        galaxy.recordSample(new CarTransport.Sample(KEY_MAC, -85, 328_000L, 328_000L, "CONNECTION"),
                true, true, true, () -> choice);
        generic.recordSample(new CarTransport.Sample(KEY_MAC, -85, 328_000L, 328_000L, "connection"),
                true, true, true, () -> choice);
        assertTrue(galaxy.hasUnlockApproachTrend(328_000L));
        assertTrue(generic.hasUnlockApproachTrend(328_000L));
        assertFalse(GalaxyKeyPowerSavePolicy.isScreenOffConnectedDwell(
                false, true, false, false, galaxy.hasUnlockApproachTrend(328_000L),
                screenOffSinceMs, keyConnectedSinceMs, 328_000L));

        // Continuing at 500ms normal ranging cleanly proposes UNLOCK on both engines once threshold & dwell are met
        int[] approachRssi = new int[]{-82, -79, -75, -73, -72, -71, -71, -70};
        long stepTs = 328_500L;
        GalaxyProximityPolicy.Proposal galaxyUnlock = null;
        GalaxyProximityPolicy.Proposal genericUnlock = null;
        for (int i = 0; i < approachRssi.length; i++) {
            int rssi = approachRssi[i];
            galaxy.recordSample(new CarTransport.Sample(KEY_MAC, rssi, stepTs, stepTs, "CONNECTION"),
                    true, true, true, () -> choice);
            generic.recordSample(new CarTransport.Sample(KEY_MAC, rssi, stepTs, stepTs, "connection"),
                    true, true, true, () -> choice);
            if (galaxyUnlock == null) galaxyUnlock = galaxy.nextProposal(stepTs);
            if (genericUnlock == null) genericUnlock = generic.nextProposal(stepTs);
            stepTs += 500L;
        }
        assertNotNull(galaxyUnlock);
        assertEquals(ControlDirection.UNLOCK, galaxyUnlock.direction());
        assertNotNull(genericUnlock);
        assertEquals(ControlDirection.UNLOCK, genericUnlock.direction());
    }

    @Test
    public void bleLifecycleRingSeparatesScreenOnUnlockAndRescanFirstSamplePerSessionWithRssiJitterDedup() {
        TimeZone originalTz = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            FeedbackDiagnosticProbes.BleLifecycleEventRing ring =
                    new FeedbackDiagnosticProbes.BleLifecycleEventRing();

            // 2025-12-27 00:00:00.000 UTC == 08:00:00.000 UTC+8
            long t0 = 1_766_793_600_000L;

            // 1. Screen turns on (still locked) at +1.0s, user unlocks phone at +16.0s, dispatch at +16.3s
            ring.recordEvent(t0, "GENERIC_KEY", 101L, FeedbackDiagnosticProbes.MARKER_SCREEN_OFF, "");
            ring.recordEvent(t0 + 1_000L, "GENERIC_KEY", 101L,
                    FeedbackDiagnosticProbes.MARKER_SCREEN_ON, "locked=true");
            ring.recordEvent(t0 + 16_000L, "GENERIC_KEY", 101L,
                    FeedbackDiagnosticProbes.MARKER_USER_PRESENT, "unlocked=true");

            String unlockTag = ring.describeRecentWakeCorrelation("GENERIC_KEY", 101L, t0 + 16_300L);
            assertEquals("解锁手机后+300ms触发(user_present)", unlockTag);
            assertFalse(unlockTag.startsWith("亮屏后+"));

            // Different session / service must remain completely isolated
            assertEquals("", ring.describeRecentWakeCorrelation("GENERIC_KEY", 102L, t0 + 16_300L));
            assertEquals("", ring.describeRecentWakeCorrelation("GALAXY_KEY", 101L, t0 + 16_300L));

            // 2. Distinguish recovery request (no sample yet) vs rescan success (wake_first_sample + wake_key_connected)
            long t1 = t0 + 60_000L;
            ring.recordEvent(t1, "GALAXY_KEY", 202L,
                    FeedbackDiagnosticProbes.MARKER_SCREEN_ON, "locked=true");
            ring.recordEvent(t1 + 20L, "GALAXY_KEY", 202L,
                    FeedbackDiagnosticProbes.MARKER_SCREEN_ON_RECOVERY, "silence=190s");

            // Before first valid sample arrives, correlation explicitly marks recovery_req_no_sample
            String beforeSampleTag = ring.describeRecentWakeCorrelation("GALAXY_KEY", 202L, t1 + 500L);
            assertEquals("仅亮屏仍锁定后+500ms触发(screen_on_recovery_req_no_sample)", beforeSampleTag);

            // Once first valid sample & key connection arrive, correlation reflects actual rescan discovery & link
            ring.recordPostWakeFirstSample(t1 + 180L, "GALAXY_KEY", 202L, "BROADCAST", -76);
            // Second sample in same wake cycle must not duplicate wake_first_sample
            ring.recordPostWakeFirstSample(t1 + 680L, "GALAXY_KEY", 202L, "BROADCAST", -72);
            ring.recordPostWakeKeyConnected(t1 + 260L, "GALAXY_KEY", 202L, true);

            String afterSampleTag = ring.describeRecentWakeCorrelation("GALAXY_KEY", 202L, t1 + 600L);
            assertEquals(
                    "仅亮屏仍锁定·重扫首样本后+420ms触发(screen_on_recovery->wake_first_sample,wake_key_connected+340ms)",
                    afterSampleTag);

            // 3. 50 rapid RSSI-jitter steady-state markers must be state-deduplicated and rate-limited
            long t2 = t1 + 10_000L;
            for (int i = 0; i < 50; i++) {
                int jitterRssi = -82 + (i % 5);
                ring.recordEvent(t2 + (i * 500L), "GALAXY_KEY", 202L,
                        FeedbackDiagnosticProbes.MARKER_POCKET_SUPPRESSED,
                        "rssi=" + jitterRssi + "dBm");
                ring.recordEvent(t2 + (i * 500L) + 100L, "GALAXY_KEY", 202L,
                        FeedbackDiagnosticProbes.MARKER_BALANCED_AWAY_KEEP,
                        "tick=15s, scan=BALANCED");
            }

            List<FeedbackDiagnosticProbes.BleLifecycleEvent> snap = ring.snapshot(t2 + 30_000L);
            assertTrue("32-slot ring must not be flooded by RSSI jitter (actual=" + snap.size() + ")",
                    snap.size() <= 12);

            String formatted = ring.formatSection(t2 + 30_000L);
            assertTrue(formatted.contains("UTC+8"));
            assertTrue(formatted.contains("[08:00:00.000] GENERIC_KEY#101 | screen_off"));
            assertTrue(formatted.contains("GALAXY_KEY#202 | wake_first_sample — source=BROADCAST, rssi=-76dBm"));
            assertTrue(formatted.contains("GALAXY_KEY#202 | wake_key_connected — locked=true"));
        } finally {
            TimeZone.setDefault(originalTz);
        }
    }

    @Test
    public void sourceGuardsVerifyDozeReceiverRegistrationAndScreenOffRefreshWakeLocks() throws IOException {
        File mainDir = resolvePhoneMainDir();
        String runtimeSrc = readUtf8Java8(new File(mainDir, "ProximityMonitorRuntime.java"));
        String galaxySrc = readUtf8Java8(new File(mainDir, "GalaxyProximityService.java"));
        String genericSrc = readUtf8Java8(new File(mainDir, "GenericKeyService.java"));
        String lynkSrc = readUtf8Java8(new File(mainDir, "LynkKeyService.java"));
        String routerSrc = readUtf8Java8(new File(mainDir, "ActionRouter.java"));
        String engineSrc = readUtf8Java8(new File(mainDir, "CarProximityEngine.java"));

        assertTrue(runtimeSrc.contains("PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED"));
        assertTrue(runtimeSrc.contains("Intent.ACTION_USER_PRESENT"));
        assertTrue(galaxySrc.contains("PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED"));
        assertTrue(galaxySrc.contains("Intent.ACTION_USER_PRESENT"));

        assertTrue(genericSrc.contains("refreshCoordinator.inFlight()"));
        assertTrue(lynkSrc.contains("refreshCoordinator.inFlight()"));
        assertTrue(routerSrc.contains("PocketCar:WidgetRefreshCpu"));
        assertTrue(routerSrc.contains("describeRecentWakeCorrelation(diagEngine, diagSession"));

        // Ensure suspendAutomation does not clear manual intervention protection
        int suspendIdx = engineSrc.indexOf("void suspendAutomation(");
        assertTrue(suspendIdx > 0);
        int suspendEnd = engineSrc.indexOf('}', suspendIdx);
        String suspendBody = engineSrc.substring(suspendIdx, suspendEnd);
        assertFalse(suspendBody.contains("clearPocketSuppression"));
    }

    @Test
    public void homeSmartWifiExternalConnectedKeyClamps2sPollToKeepSignalFreshAndExitHomeWhileAwayKeeps15s() {
        // 1. Indoors away from car (no external link, no active connectedRssi, passive whitelist returns -1 handshake):
        //    15s HOME_TICK_INTERVAL_MS MUST remain completely untouched (PR #360 power discipline).
        assertEquals(GalaxyKeyPowerSavePolicy.HOME_TICK_INTERVAL_MS,
                GalaxyKeyPowerSavePolicy.clampHomeConnectedRangingDelayMs(
                        GalaxyKeyPowerSavePolicy.HOME_TICK_INTERVAL_MS,
                        true, false, false, 2_000L, -1L));

        // Non-HOME mode passes baseDelayMs straight through untouched
        assertEquals(GalaxyKeyPowerSavePolicy.IDLE_TICK_INTERVAL_MS,
                GalaxyKeyPowerSavePolicy.clampHomeConnectedRangingDelayMs(
                        GalaxyKeyPowerSavePolicy.IDLE_TICK_INTERVAL_MS,
                        false, true, true, 2_000L, -1L));

        // 2. External key link active during 800ms settle / connect handshake clamps down to handshake delay
        assertEquals(800L,
                GalaxyKeyPowerSavePolicy.clampHomeConnectedRangingDelayMs(
                        GalaxyKeyPowerSavePolicy.HOME_TICK_INTERVAL_MS,
                        true, true, false, 2_000L, 800L));
        assertEquals(GalaxyKeyPowerSavePolicy.DRIVING_CONNECTED_RSSI_INTERVAL_MS,
                GalaxyKeyPowerSavePolicy.clampHomeConnectedRangingDelayMs(
                        GalaxyKeyPowerSavePolicy.HOME_TICK_INTERVAL_MS,
                        true, true, false, 2_000L, -1L));

        // 3. Connected RSSI under HOME clamps 15s down to 2_000ms (< 3_000ms Galaxy sampleAgeMs & < 5_000ms APPROACH_MS)
        long homePollStep = GalaxyKeyPowerSavePolicy.clampHomeConnectedRangingDelayMs(
                GalaxyKeyPowerSavePolicy.HOME_TICK_INTERVAL_MS,
                true, true, true, GalaxyKeyPowerSavePolicy.DRIVING_CONNECTED_RSSI_INTERVAL_MS, -1L);
        assertEquals(2_000L, homePollStep);

        CarProximityEngine galaxyEngine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        GalaxyUnlockProfiles.Choice plan = new GalaxyUnlockProfiles.Choice(
                "默认解锁", -75, Collections.<GalaxyUnlockProfiles.Period>emptyList());
        galaxyEngine.syncSettings(1L, 0L);
        galaxyEngine.syncUnlockSelection(1L);

        NetworkProximityArbiter arbiter = new NetworkProximityArbiter();
        NetworkSuppressionGate.WifiSnapshot homeWifi =
                new NetworkSuppressionGate.WifiSnapshot("HomeWiFi", -58, true);
        arbiter.update(true, homeWifi, true, true, false, 100L);
        assertTrue(arbiter.home());

        // Stationary samples every 2s keep UI signal fresh (not null / not "等待测距") while still blocking auto-unlock!
        galaxyEngine.recordSample(new CarTransport.Sample(KEY_MAC, -66, 1_000L, 1_000L, "CONNECTION"),
                false, true, true, () -> plan);
        arbiter.sample("CONNECTION", -66, -75, 1_000L, 1_000L);
        assertTrue(galaxyEngine.sampleFresh(1_000L + homePollStep));
        assertNotNull(BluetoothKeyDisplay.signal(galaxyEngine, 1_000L + homePollStep, true, true, false));
        galaxyEngine.recordSample(new CarTransport.Sample(KEY_MAC, -65, 3_000L, 3_000L, "CONNECTION"),
                false, true, true, () -> plan);
        arbiter.sample("CONNECTION", -65, -75, 3_000L, 3_000L);
        assertTrue("Stationary bedroom/garage signal must stay suppressed in HOME", arbiter.home());
        assertTrue(arbiter.blockUnlock());

        // Walking toward parked car in garage/courtyard (-88 -> -74 -> -68 dBm at 2s intervals) breaks out of HOME!
        long t0 = 10_000L;
        int[] walkRssi = new int[]{-88, -74, -68};
        for (int i = 0; i < walkRssi.length; i++) {
            long ts = t0 + (i * homePollStep);
            int dbm = walkRssi[i];
            galaxyEngine.recordSample(new CarTransport.Sample(KEY_MAC, dbm, ts, ts, "CONNECTION"),
                    false, true, true, () -> plan);
            arbiter.sample("CONNECTION", dbm, -75, ts, ts);
            arbiter.update(true, homeWifi, true, true, false, ts);
            assertTrue(galaxyEngine.sampleFresh(ts));
        }
        assertEquals(NetworkProximityArbiter.State.VEHICLE, arbiter.state());
        assertFalse(arbiter.home());
        assertFalse(arbiter.blockUnlock());
    }

    @Test
    public void bondedOsHeldBleAndHidKeysAreMergedIntoCarKeyConnectionsWhileInfotainmentAndConsumerDevicesAreExcluded() {
        // 1. Bonded pure-BLE and BLE HID (Major.PERIPHERAL) keys are admitted
        assertTrue(CarKeyConnections.isEligibleBondedOsHeldLePeer(
                BluetoothDevice.BOND_BONDED,
                BluetoothDevice.DEVICE_TYPE_LE,
                BluetoothClass.Device.Major.UNCATEGORIZED));
        assertTrue(CarKeyConnections.isEligibleBondedOsHeldLePeer(
                BluetoothDevice.BOND_BONDED,
                BluetoothDevice.DEVICE_TYPE_DUAL,
                BluetoothClass.Device.Major.PERIPHERAL));

        // 2. Unbonded, Classic-only, Dual-mode infotainment head units (AUDIO_VIDEO or UNCATEGORIZED),
        //    watches, phones, and computers are strictly excluded
        assertFalse(CarKeyConnections.isEligibleBondedOsHeldLePeer(
                BluetoothDevice.BOND_NONE,
                BluetoothDevice.DEVICE_TYPE_LE,
                BluetoothClass.Device.Major.UNCATEGORIZED));
        assertFalse(CarKeyConnections.isEligibleBondedOsHeldLePeer(
                BluetoothDevice.BOND_BONDED,
                BluetoothDevice.DEVICE_TYPE_CLASSIC,
                BluetoothClass.Device.Major.PERIPHERAL));
        assertFalse(CarKeyConnections.isEligibleBondedOsHeldLePeer(
                BluetoothDevice.BOND_BONDED,
                BluetoothDevice.DEVICE_TYPE_DUAL,
                BluetoothClass.Device.Major.UNCATEGORIZED));
        assertFalse(CarKeyConnections.isEligibleBondedOsHeldLePeer(
                BluetoothDevice.BOND_BONDED,
                BluetoothDevice.DEVICE_TYPE_LE,
                BluetoothClass.Device.Major.AUDIO_VIDEO));
        assertFalse(CarKeyConnections.isEligibleBondedOsHeldLePeer(
                BluetoothDevice.BOND_BONDED,
                BluetoothDevice.DEVICE_TYPE_LE,
                BluetoothClass.Device.Major.WEARABLE));
        assertFalse(CarKeyConnections.isEligibleBondedOsHeldLePeer(
                BluetoothDevice.BOND_BONDED,
                BluetoothDevice.DEVICE_TYPE_LE,
                BluetoothClass.Device.Major.PHONE));

        // 3. Merging deduplicates MACs and lets NAME_PREFIX without saved MAC detect a unique OS-held BLE HID key
        GalaxyKeyPeer hidKey = new GalaxyKeyPeer(KEY_MAC, "BYD_HAN_9981", true);
        GalaxyKeyPeer dupKey = new GalaxyKeyPeer("aa:bb:cc:11:22:33", "BYD_HAN_9981", true);
        List<GalaxyKeyPeer> mergedSingle = CarKeyConnections.mergeConnectedPeers(
                Collections.<GalaxyKeyPeer>emptyList(),
                Arrays.asList(hidKey, dupKey));
        assertEquals(1, mergedSingle.size());

        GenericKeyProfile prefixWithoutMac = new GenericKeyProfile(
                "", "BYD_", GenericKeyProfile.MatchMode.NAME_PREFIX,
                "", GenericKeyProfile.NO_MANUFACTURER_ID, "", AUDIO_MAC, "BYD_AUDIO");
        CarKeyConnections singleSnap = new CarKeyConnections(CarKeyConnections.State.READY, mergedSingle);
        assertEquals(KEY_MAC,
                GenericKeyAutomation.selectUniqueConnectedMatchingPeer(prefixWithoutMac, singleSnap, null));

        // Ambiguous dual-connected same-prefix keys still return "" (never cross-car unlock)
        GalaxyKeyPeer secondHidKey = new GalaxyKeyPeer(KEY_MAC_2, "BYD_SEAL_2204", true);
        List<GalaxyKeyPeer> mergedDual = CarKeyConnections.mergeConnectedPeers(
                Collections.singletonList(hidKey),
                Collections.singletonList(secondHidKey));
        assertEquals(2, mergedDual.size());
        CarKeyConnections dualSnap = new CarKeyConnections(CarKeyConnections.State.READY, mergedDual);
        assertEquals("",
                GenericKeyAutomation.selectUniqueConnectedMatchingPeer(prefixWithoutMac, dualSnap, null));
    }

    @Test
    public void unverifiedCandidateHintAndDialogWarningExplainPrefixWaitingWithoutPinningFastScan() throws IOException {
        // 1. Actionable status copy for unconfirmed prefix/ambiguous beacons vs Geely_Auto discovery hints
        GenericKeyAutomation.UnverifiedCandidateHint prefixHint =
                new GenericKeyAutomation.UnverifiedCandidateHint(KEY_MAC, "BYD_HAN_9981", -64, false, 5_000L);
        String prefixMsg = GenericKeyAutomation.formatUnverifiedCandidateStatus(prefixHint);
        assertTrue(prefixMsg.contains("BYD_HAN_9981 · 尾号 22:33 · -64 dBm"));
        assertTrue(prefixMsg.contains("请打开官方 App 连接或在钥匙配置中点选绑定"));

        GenericKeyAutomation.UnverifiedCandidateHint geelyHint =
                new GenericKeyAutomation.UnverifiedCandidateHint(KEY_MAC_2, "Geely_Auto", -68, true, 6_000L);
        String geelyMsg = GenericKeyAutomation.formatUnverifiedCandidateStatus(geelyHint);
        assertTrue(geelyMsg.contains("Geely_Auto · 尾号 55:66 · -68 dBm"));
        assertTrue(geelyMsg.contains("请打开吉利 App 连接一次以确认本车"));

        // 2. Bind dialog explicitly warns when a NAME_PREFIX draft matches an unconfirmed candidate without locking MAC
        GenericKeyProfile prefixOnly = new GenericKeyProfile(
                "", "BYD_", GenericKeyProfile.MatchMode.NAME_PREFIX,
                "", GenericKeyProfile.NO_MANUFACTURER_ID, "", "", "");
        KeySetupAdvisor.MergedBleCandidate unbondedHit = new KeySetupAdvisor.MergedBleCandidate(
                KEY_MAC, "BYD_HAN_9981", -65, -127, false, false, false,
                SAMPLE_UUID, 0x0960, KEY_MAC, Collections.<String>emptyList());
        GenericKeyProfile unenriched = GenericKeyBindDialog.enrichDraftFromUniqueCandidate(
                prefixOnly, Collections.singletonList(unbondedHit));
        assertTrue(GenericKeyBindDialog.needsExplicitCandidateSelectionWarning(prefixOnly, unenriched));

        KeySetupAdvisor.MergedBleCandidate bondedHit = new KeySetupAdvisor.MergedBleCandidate(
                KEY_MAC, "BYD_HAN_9981", -65, -127, false, true, false,
                SAMPLE_UUID, 0x0960, KEY_MAC, Collections.<String>emptyList());
        GenericKeyProfile enriched = GenericKeyBindDialog.enrichDraftFromUniqueCandidate(
                prefixOnly, Collections.singletonList(bondedHit));
        assertFalse(GenericKeyBindDialog.needsExplicitCandidateSelectionWarning(prefixOnly, enriched));

        // 3. GenericKeyBroadcast must NOT call accepted(at) on non-Geely_Auto DISCOVERY_ONLY beacons
        File mainDir = resolvePhoneMainDir();
        String broadcastSrc = readUtf8Java8(new File(mainDir, "GenericKeyBroadcast.java"));
        int discIdx = broadcastSrc.indexOf("RuntimeAdIdentity.DISCOVERY_ONLY");
        assertTrue(discIdx > 0);
        int returnIdx = broadcastSrc.indexOf("return;", discIdx);
        assertTrue(returnIdx > discIdx);
        String discBlock = broadcastSrc.substring(discIdx, returnIdx);
        int elseIdx = discBlock.indexOf("} else if");
        assertTrue(elseIdx > 0);
        assertTrue(discBlock.substring(0, elseIdx).contains("accepted(at);"));
        assertFalse("Non-Geely DISCOVERY_ONLY branch must not request 20s LOW_LATENCY fast scan",
                discBlock.substring(elseIdx).contains("accepted("));
    }

    @Test
    public void threeKeyServicesWireHomeConnectedRangingClampHomeUiPublishAndConnectedRssiDiagnostics() throws IOException {
        File mainDir = resolvePhoneMainDir();
        String galaxySrc = readUtf8Java8(new File(mainDir, "GalaxyProximityService.java")).replace("\r\n", "\n");
        String genericSrc = readUtf8Java8(new File(mainDir, "GenericKeyService.java")).replace("\r\n", "\n");
        String lynkSrc = readUtf8Java8(new File(mainDir, "LynkKeyService.java")).replace("\r\n", "\n");

        assertTrue(galaxySrc.contains("clampHomeConnectedRangingDelayMs("));
        assertTrue(genericSrc.contains("clampHomeConnectedRangingDelayMs("));
        assertTrue(lynkSrc.contains("clampHomeConnectedRangingDelayMs("));

        assertTrue(galaxySrc.contains("if (runtime.arbiter.home()) {\n            if (firstSample || lastHomeStatusPublishAtMs < 0L"));
        assertTrue(genericSrc.contains("if (runtime.arbiter.home()) {\n                if (lastUiPublishAt < 0L"));
        assertTrue(lynkSrc.contains("if (runtime.arbiter.home()) {\n            if (lastBroadcastUi < 0"));

        assertTrue(galaxySrc.contains("连接态测距 · "));
        assertTrue(genericSrc.contains("连接态测距 · "));
        assertTrue(lynkSrc.contains("连接态测距 · "));
    }

    private static File resolvePhoneMainDir() {
        File cursor = new File("").getAbsoluteFile();
        while (cursor != null) {
            File candidate = new File(cursor, "android/app/src/main/java/com/otrong/carcontrol/phone");
            if (candidate.isDirectory()) return candidate;
            File direct = new File(cursor, "src/main/java/com/otrong/carcontrol/phone");
            if (direct.isDirectory()) return direct;
            cursor = cursor.getParentFile();
        }
        throw new IllegalStateException("Cannot locate phone main source directory");
    }

    private static String readUtf8Java8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        FileInputStream in = new FileInputStream(file);
        try {
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
