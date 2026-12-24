package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GenericKeyProbePolicyTest {
    private static final String KEY_MAC = "AA:BB:CC:11:22:33";
    private static final String OTHER_MAC = "DD:EE:FF:44:55:66";

    @Test
    public void coldStartOpens10sDirectFastWindowAndClampsAwayIdleAnd900msRssiRetryTicks() {
        GenericKeyProbePolicy policy = new GenericKeyProbePolicy();

        // Cold start (no prior signal) opens a 10s DIRECT_FAST window immediately at t = 0
        GenericKeyProbePolicy.Decision d0 = policy.evaluate(
                0L, false, false, false, false, KEY_MAC, false, false, false, false);
        assertTrue(d0.shouldProbe());
        assertEquals(GenericKeyProbePolicy.Mode.DIRECT_FAST, d0.mode());
        assertFalse(d0.passiveAutoConnect());
        assertEquals(KEY_MAC, d0.targetAddress());
        assertTrue(policy.hasActiveWindow(0L));

        // Screen-off awayIdle base tick is 15_000ms (> 10_000ms window); clamps to <= 2_500ms
        long clampedConnecting = policy.clampTickDelayMs(
                GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS, false, 1_000L);
        assertEquals(GalaxyKeyPowerSavePolicy.IDLE_TICK_INTERVAL_MS, clampedConnecting);

        // In-window GalaxyConnectedRssi PROBE_RETRY_MS (900ms) clamps below IDLE_TICK_INTERVAL_MS (2_500ms)
        long clampedRetry = policy.clampTickDelayMs(
                GalaxyKeyPowerSavePolicy.IDLE_TICK_INTERVAL_MS, false, 1_000L, GalaxyConnectedRssi.PROBE_RETRY_MS);
        assertEquals(GalaxyConnectedRssi.PROBE_RETRY_MS, clampedRetry);

        // Once connected in probeMode, tick delay clamps to 500ms active ranging interval
        long clampedConnected = policy.clampTickDelayMs(
                GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS, true, 1_500L);
        assertEquals(GalaxyKeyPowerSavePolicy.ACTIVE_TICK_INTERVAL_MS, clampedConnected);
    }

    @Test
    public void silentKeyTransitionsToPassiveStandbyWithZeroShortTimersAndWakesOnScreenOn() {
        GenericKeyProbePolicy policy = new GenericKeyProbePolicy();

        // Window 1: [0, 10_000) in DIRECT_FAST
        GenericKeyProbePolicy.Decision w0 = policy.evaluate(
                0L, false, false, false, false, KEY_MAC, false, false, false, false);
        assertEquals(GenericKeyProbePolicy.Mode.DIRECT_FAST, w0.mode());
        assertEquals(GenericKeyProbePolicy.Mode.DIRECT_FAST,
                policy.evaluate(9_999L, false, false, false, false, KEY_MAC, false, false, false, false).mode());

        // Expires at 10_000 -> silent key switches immediately to hardware-whitelist PASSIVE_STANDBY (autoConnect = true)
        GenericKeyProbePolicy.Decision standby = policy.evaluate(
                10_000L, false, false, false, false, KEY_MAC, false, false, false, false);
        assertTrue(standby.shouldProbe());
        assertEquals(GenericKeyProbePolicy.Mode.PASSIVE_STANDBY, standby.mode());
        assertTrue(standby.passiveAutoConnect());
        assertFalse(policy.hasActiveWindow(10_000L));

        // PR #360 power discipline: PASSIVE_STANDBY NEVER sets a short nextProbeAtMs and passes 15s awayIdle untouched!
        assertEquals(GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS,
                policy.clampTickDelayMs(GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS, false, 12_000L));

        // Remains in PASSIVE_STANDBY without timed CPU polling
        assertEquals(GenericKeyProbePolicy.Mode.PASSIVE_STANDBY,
                policy.evaluate(50_000L, false, false, false, false, KEY_MAC, false, false, false, false).mode());

        // User wakes phone screen next to car at t = 51_000 -> re-enters DIRECT_FAST immediately
        policy.resetBackoff();
        GenericKeyProbePolicy.Decision wake = policy.evaluate(
                51_000L, false, false, false, true, KEY_MAC, false, false, false, false);
        assertEquals(GenericKeyProbePolicy.Mode.DIRECT_FAST, wake.mode());
        assertFalse(wake.passiveAutoConnect());
    }

    @Test
    public void selfProbeIsolationPreventsFalseExternalGattAndDisconnectAutoLock() {
        GenericKeyProbePolicy policy = new GenericKeyProbePolicy();
        assertTrue(policy.evaluate(1_000L, false, false, false, true, KEY_MAC, false, false, false, false).shouldProbe());

        // OS BluetoothManager reports our own GATT client on KEY_MAC -> must filter to "" for external link state
        assertEquals("", policy.filterExternalGattAddress(KEY_MAC, true, KEY_MAC, 2_000L));
        assertTrue(policy.isSelfProbeOwnedAddress(KEY_MAC, true, KEY_MAC, 2_000L));
        // Unrelated external address is not masked
        assertEquals(OTHER_MAC, policy.filterExternalGattAddress(OTHER_MAC, true, KEY_MAC, 2_000L));

        // Closing the probe arms a 1.8s teardown guard so async ACTION_ACL_DISCONNECTED is ignored
        policy.onProbeClosed(KEY_MAC, 10_000L);
        assertEquals("", policy.filterExternalGattAddress(KEY_MAC, false, "", 11_200L));
        assertTrue(policy.isSelfProbeOwnedAddress(KEY_MAC, false, "", 11_200L));

        // After 1.8s guard expires (strictly before 2.5s PROBE_NEAR_YIELD_MS finishes), an official-app
        // connection on KEY_MAC is recognized as genuine external GATT
        assertTrue(GenericKeyProbePolicy.PROBE_NEAR_YIELD_MS > GenericKeyProbePolicy.SELF_PROBE_DISCONNECT_GUARD_MS);
        assertEquals(KEY_MAC, policy.filterExternalGattAddress(KEY_MAC, false, "", 12_000L));
        assertFalse(policy.isSelfProbeOwnedAddress(KEY_MAC, false, "", 12_000L));
    }

    @Test
    public void homeSmartSuppressionAndBroadcastClassificationIsolateSilentVsBeaconKeys() {
        GenericKeyProbePolicy silent = new GenericKeyProbePolicy();

        // 1. Silent encrypted key under smart HOME enters PASSIVE_STANDBY to break arbiter deadlock
        // while keeping 15s HOME_TICK_INTERVAL_MS completely untouched (PR #360 boundary)
        GenericKeyProbePolicy.Decision homeDecision = silent.evaluate(
                1_000L, true, false, false, false, KEY_MAC, false, false, false, false);
        assertTrue(homeDecision.shouldProbe());
        assertEquals(GenericKeyProbePolicy.Mode.PASSIVE_STANDBY, homeDecision.mode());
        assertTrue(homeDecision.passiveAutoConnect());
        assertEquals(GalaxyKeyPowerSavePolicy.HOME_TICK_INTERVAL_MS,
                silent.clampTickDelayMs(GalaxyKeyPowerSavePolicy.HOME_TICK_INTERVAL_MS, false, 2_000L));

        // Already connected probe stays active under smart HOME so 500ms RSSI samples can exit HOME
        assertTrue(silent.evaluate(3_000L, true, false, false, false, KEY_MAC, true, false, false, false).shouldProbe());

        // Residual broadcast within 60s of an active GATT link suppresses immediate probing without
        // permanently classifying the silent key as cold-broadcast capable
        silent.onBroadcastSample(10_000L);
        assertFalse(silent.isBroadcastObserved());

        // Car audio, recent BLE broadcast, and empty target always suppress probing
        assertFalse(silent.evaluate(11_000L, false, true, false, true, KEY_MAC, false, false, false, false).shouldProbe());
        assertFalse(silent.evaluate(11_000L, false, false, true, true, KEY_MAC, false, false, false, false).shouldProbe());
        assertFalse(silent.evaluate(11_000L, false, false, false, true, "", false, false, false, false).shouldProbe());

        // 2. Cold standalone broadcast key stays zero-connect in both HOME and screen-off away idle
        GenericKeyProbePolicy beacon = new GenericKeyProbePolicy();
        beacon.onBroadcastSample(10_000L);
        assertTrue(beacon.isBroadcastObserved());
        assertFalse(beacon.evaluate(25_000L, false, false, false, true, KEY_MAC, false, false, false, false).shouldProbe());
        assertFalse(beacon.evaluate(35_000L, true, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
        assertFalse(beacon.evaluate(35_000L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
        // Only interactive screen-on after PROBE_IDLE_MS (18s) falls back to a bounded DIRECT_FAST window
        assertEquals(GenericKeyProbePolicy.Mode.DIRECT_FAST,
                beacon.evaluate(35_000L, false, false, false, true, KEY_MAC, false, false, false, false).mode());
    }

    @Test
    public void threeTierSensitivityEnforcesHighResponsivenessAndPowerSaveDiscipline() {
        // 1. HIGH tier: 1s idle grace, 10s DIRECT_FAST window, short clamped screen-off backoff (2s -> 4s -> 6s),
        // screen-on HOME allows active DIRECT_FAST while screen-off HOME parks in zero-short-timer PASSIVE_STANDBY
        GenericKeyProbePolicy high = new GenericKeyProbePolicy();
        high.setSensitivity(GenericKeyProbePolicy.Sensitivity.HIGH);
        assertEquals(GenericKeyProbePolicy.Sensitivity.HIGH,
                GenericKeyProbePolicy.Sensitivity.fromId("high"));

        high.onBroadcastSample(1_000L);
        assertFalse(high.evaluate(1_500L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
        assertEquals(GenericKeyProbePolicy.Mode.DIRECT_FAST,
                high.evaluate(2_001L, false, false, false, false, KEY_MAC, false, false, false, false).mode());

        // Window [2_001, 12_001) expires -> 2s screen-off cooldown, clamping 15s awayIdle tick down to 2_000ms
        assertFalse(high.evaluate(12_001L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
        assertEquals(2_000L,
                high.clampTickDelayMs(GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS, false, 12_001L));
        assertEquals(GenericKeyProbePolicy.Mode.DIRECT_FAST,
                high.evaluate(14_001L, false, false, false, false, KEY_MAC, false, false, false, false).mode());

        // Screen-on under HOME runs DIRECT_FAST; screen-off under HOME parks in PASSIVE_STANDBY without clamping 15s HOME tick
        high.resetBackoff();
        assertEquals(GenericKeyProbePolicy.Mode.DIRECT_FAST,
                high.evaluate(30_000L, true, false, false, true, KEY_MAC, false, false, false, false).mode());
        GenericKeyProbePolicy.Decision highHomeScreenOff = high.evaluate(
                31_000L, true, false, false, false, KEY_MAC, false, false, false, false);
        assertEquals(GenericKeyProbePolicy.Mode.PASSIVE_STANDBY, highHomeScreenOff.mode());
        assertEquals(GalaxyKeyPowerSavePolicy.HOME_TICK_INTERVAL_MS,
                high.clampTickDelayMs(GalaxyKeyPowerSavePolicy.HOME_TICK_INTERVAL_MS, false, 31_000L));

        // 2. POWER_SAVE tier: 8s window, exponential backoff (20s -> 40s -> 80s -> 120s screen-off), STOP under HOME
        GenericKeyProbePolicy powerSave = new GenericKeyProbePolicy();
        powerSave.setSensitivity(GenericKeyProbePolicy.Sensitivity.POWER_SAVE);
        assertFalse(powerSave.evaluate(0L, true, false, false, true, KEY_MAC, false, false, false, false).shouldProbe());
        assertEquals(GenericKeyProbePolicy.Mode.DIRECT_FAST,
                powerSave.evaluate(0L, false, false, false, false, KEY_MAC, false, false, false, false).mode());
        assertFalse(powerSave.evaluate(8_000L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
        assertFalse(powerSave.evaluate(27_999L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
        assertEquals(GenericKeyProbePolicy.Mode.DIRECT_FAST,
                powerSave.evaluate(28_000L, false, false, false, false, KEY_MAC, false, false, false, false).mode());
    }

    @Test
    public void settledNearAndPostUnlockYield2500msForPepsAndCooldownNextProbeAtMsIsClamped() {
        GenericKeyProbePolicy policy = new GenericKeyProbePolicy();

        // Connected probe starts holding at t = 1_000
        assertTrue(policy.evaluate(1_000L, false, false, false, true, KEY_MAC, true, false, false, true).shouldProbe());
        policy.onConnectedRssiSample(60_500L);

        // Before 60s continuous hold, probe remains connected
        assertTrue(policy.evaluate(59_999L, false, false, false, false, KEY_MAC, true, false, false, true).shouldProbe());

        // At 61_000 (held 60s settled near after unlock, no pending proposal), yields for 2.5s (< 20s SIGNAL_LOSS_MS)
        assertFalse(policy.evaluate(61_000L, false, false, false, false, KEY_MAC, true, false, false, true).shouldProbe());
        assertTrue(policy.hasPendingNearYield(62_000L));
        long yieldDelay = policy.clampTickDelayMs(GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS, false, 61_000L);
        assertEquals(GenericKeyProbePolicy.PROBE_NEAR_YIELD_MS, yieldDelay);

        // Re-opens immediately after 2.5s yield (at 63_500) without waiting 18s PROBE_IDLE_MS
        assertFalse(policy.evaluate(63_000L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
        assertEquals(GenericKeyProbePolicy.Mode.DIRECT_FAST,
                policy.evaluate(63_500L, false, false, false, false, KEY_MAC, false, false, false, false).mode());

        // One-shot post-unlock yield gives OEM PEPS an immediate 2.5s slot right after unlock completes
        assertTrue(policy.evaluate(70_000L, false, false, false, false, KEY_MAC, true, false, false, false).shouldProbe());
        policy.requestPostUnlockYield(71_000L);
        assertFalse(policy.evaluate(71_000L, false, false, false, false, KEY_MAC, true, false, false, false).shouldProbe());
        assertEquals(GenericKeyProbePolicy.PROBE_POST_UNLOCK_YIELD_MS,
                policy.clampTickDelayMs(GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS, false, 71_000L));
        assertEquals(GenericKeyProbePolicy.Mode.DIRECT_FAST,
                policy.evaluate(73_500L, false, false, false, false, KEY_MAC, false, false, false, false).mode());

        // When locked & settled away for >= 12s, releases into 20s cooldown; regular nextProbeAtMs MUST be clamped
        assertTrue(policy.evaluate(80_000L, false, false, false, false, KEY_MAC, true, false, true, false).shouldProbe());
        assertFalse(policy.evaluate(92_000L, false, false, false, false, KEY_MAC, true, false, true, false).shouldProbe());
        // At t = 109_000, 3_000ms remain until nextProbeAtMs = 112_000 (clamps below 15_000ms awayIdle tick!)
        assertEquals(3_000L, policy.clampTickDelayMs(GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS, false, 109_000L));
        assertFalse(policy.evaluate(111_999L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
        assertTrue(policy.evaluate(112_000L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());

        // Second consecutive stationary FAR release escalates to 40s so bedroom-above-garage lets vehicle 12V sleep
        assertTrue(policy.evaluate(115_000L, false, false, false, false, KEY_MAC, true, false, true, false).shouldProbe());
        assertFalse(policy.evaluate(127_000L, false, false, false, false, KEY_MAC, true, false, true, false).shouldProbe());
        assertFalse(policy.evaluate(166_999L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
        assertTrue(policy.evaluate(167_000L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
    }

    @Test
    public void bondedEncryptedSerialKeysAreAdmittedWhilePhonesComputersAndHeadsetsStayExcluded() throws Exception {
        java.nio.file.Path root = java.nio.file.Path.of("").toAbsolutePath();
        while (root != null && !java.nio.file.Files.isDirectory(root.resolve("brand-packs"))) {
            root = root.getParent();
        }
        BrandPack hongqiPack = BrandPackStore.verified(
                java.nio.file.Files.readAllBytes(root.resolve("brand-packs/hongqi-v1.brandpack")));
        BrandConfig hongqi = new BrandConfig(hongqiPack);
        BrandPack xiaomiPack = BrandPackStore.verified(
                java.nio.file.Files.readAllBytes(root.resolve("brand-packs/xiaomi-v1.brandpack")));
        BrandConfig xiaomi = new BrandConfig(xiaomiPack);

        // 1. Hongqi FPHC VIN-like encrypted key reported as DEVICE_TYPE_CLASSIC + UNCATEGORIZED is admitted & recommended
        String hongqiSerial = "FPHC0XX1S2A00001";
        assertTrue(KeySetupAdvisor.matchesBrandKeyName(hongqi, hongqiSerial));
        assertTrue(KeySetupAdvisor.looksLikeVehicleSerialName(hongqiSerial));
        assertTrue(KeySetupAdvisor.isRecommendedVehicleCandidate(hongqi, hongqiSerial, false, true, -127));
        assertTrue(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                hongqi,
                android.bluetooth.BluetoothDevice.DEVICE_TYPE_CLASSIC,
                android.bluetooth.BluetoothClass.Device.Major.UNCATEGORIZED,
                hongqiSerial));

        // 2. Unmatched-brand VIN/ECU serial key still passes admission and outranks random unnamed beacons
        String genericSerial = "GAC1E00XX000123";
        assertTrue(KeySetupAdvisor.looksLikeVehicleSerialName(genericSerial));
        assertTrue(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                BrandConfig.ZEEKR,
                android.bluetooth.BluetoothDevice.DEVICE_TYPE_CLASSIC,
                android.bluetooth.BluetoothClass.Device.Major.UNCATEGORIZED,
                genericSerial));
        int serialScore = KeySetupAdvisor.scoreBleCandidate(BrandConfig.ZEEKR, genericSerial, -127, false, true, false);
        int randomBeaconScore = KeySetupAdvisor.scoreBleCandidate(BrandConfig.ZEEKR, "BLE_NODE", -75, false, false, false);
        assertTrue(serialScore > randomBeaconScore);

        // 3. Consumer phones, PCs, watches, and headsets must NEVER bypass Major class exclusions
        assertFalse(KeySetupAdvisor.looksLikeVehicleSerialName("BEATSSTUDIO3"));
        assertFalse(KeySetupAdvisor.looksLikeVehicleSerialName("MARSHALLACTON3"));
        assertFalse(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                xiaomi,
                android.bluetooth.BluetoothDevice.DEVICE_TYPE_CLASSIC,
                android.bluetooth.BluetoothClass.Device.Major.PHONE,
                "Xiaomi 14 Pro"));
        assertFalse(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                xiaomi,
                android.bluetooth.BluetoothDevice.DEVICE_TYPE_CLASSIC,
                android.bluetooth.BluetoothClass.Device.Major.COMPUTER,
                "DESKTOP9A8B7C"));
        assertFalse(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                hongqi,
                android.bluetooth.BluetoothDevice.DEVICE_TYPE_CLASSIC,
                android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO,
                "SONYWH1000XM5"));
        assertFalse(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                hongqi,
                android.bluetooth.BluetoothDevice.DEVICE_TYPE_CLASSIC,
                android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO,
                "BEATSSTUDIO3"));
    }
}
