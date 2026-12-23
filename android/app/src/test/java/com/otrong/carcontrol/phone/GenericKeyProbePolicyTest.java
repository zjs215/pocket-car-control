package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GenericKeyProbePolicyTest {
    private static final String KEY_MAC = "AA:BB:CC:11:22:33";
    private static final String OTHER_MAC = "DD:EE:FF:44:55:66";

    @Test
    public void coldStartOpensImmediateBoundedWindowAndClampsAwayIdleTickDelay() {
        GenericKeyProbePolicy policy = new GenericKeyProbePolicy();

        // Cold start (no prior signal) opens an 8s probe window immediately at t = 0
        GenericKeyProbePolicy.Decision d0 = policy.evaluate(
                0L, false, false, false, false, KEY_MAC, false, false, false, false);
        assertTrue(d0.shouldProbe());
        assertEquals(KEY_MAC, d0.targetAddress());
        assertTrue(policy.hasActiveWindow(0L));

        // Screen-off awayIdle base tick is 15_000ms (> 8_000ms window); policy MUST clamp it <= 2_500ms!
        long clampedConnecting = policy.clampTickDelayMs(
                GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS, false, 1_000L);
        assertEquals(GalaxyKeyPowerSavePolicy.IDLE_TICK_INTERVAL_MS, clampedConnecting);

        // Once connected in probeMode, tick delay clamps to 500ms active ranging interval
        long clampedConnected = policy.clampTickDelayMs(
                GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS, true, 1_500L);
        assertEquals(GalaxyKeyPowerSavePolicy.ACTIVE_TICK_INTERVAL_MS, clampedConnected);
    }

    @Test
    public void failedWindowsApplyExponentialBackoffAndResetInstantlyOnScreenWake() {
        GenericKeyProbePolicy policy = new GenericKeyProbePolicy();

        // Window 1: [0, 8_000)
        assertTrue(policy.evaluate(0L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
        assertTrue(policy.evaluate(7_999L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());

        // Expires at 8_000 -> failure #1 -> 20_000ms backoff -> next window at 28_000
        assertFalse(policy.evaluate(8_000L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
        assertFalse(policy.evaluate(27_999L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
        assertTrue(policy.evaluate(28_000L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());

        // Expires at 36_000 -> failure #2 -> 40_000ms backoff -> next window at 76_000
        assertFalse(policy.evaluate(36_000L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
        assertFalse(policy.evaluate(50_000L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());

        // User wakes phone screen next to car at t = 51_000 -> backoff clears immediately!
        policy.resetBackoff();
        assertTrue(policy.evaluate(51_000L, false, false, false, true, KEY_MAC, false, false, false, false).shouldProbe());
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

        // After guard expires, an official-app connection on KEY_MAC is recognized as genuine external GATT
        assertEquals(KEY_MAC, policy.filterExternalGattAddress(KEY_MAC, false, "", 12_000L));
        assertFalse(policy.isSelfProbeOwnedAddress(KEY_MAC, false, "", 12_000L));
    }

    @Test
    public void homeWifiCarAudioAndRecentBleBroadcastSuppressProactiveProbing() {
        GenericKeyProbePolicy policy = new GenericKeyProbePolicy();

        assertFalse(policy.evaluate(1_000L, true, false, false, true, KEY_MAC, false, false, false, false).shouldProbe());
        assertFalse(policy.evaluate(1_000L, false, true, false, true, KEY_MAC, false, false, false, false).shouldProbe());
        assertFalse(policy.evaluate(1_000L, false, false, true, true, KEY_MAC, false, false, false, false).shouldProbe());
        assertFalse(policy.evaluate(1_000L, false, false, false, true, "", false, false, false, false).shouldProbe());

        // Broadcast sample suppresses probing until PROBE_IDLE_MS (18s) of silence elapses
        policy.onBroadcastSample(10_000L);
        assertFalse(policy.evaluate(25_000L, false, false, false, true, KEY_MAC, false, false, false, false).shouldProbe());
        assertTrue(policy.evaluate(28_500L, false, false, false, true, KEY_MAC, false, false, false, false).shouldProbe());
    }

    @Test
    public void settledNearYieldsBrieflyBelowSignalLossThresholdAndAwayReleasesIntoCooldown() {
        GenericKeyProbePolicy policy = new GenericKeyProbePolicy();

        // Connected probe starts holding at t = 1_000
        assertTrue(policy.evaluate(1_000L, false, false, false, true, KEY_MAC, true, false, false, true).shouldProbe());
        policy.onConnectedRssiSample(45_500L);

        // At 46_000 (held 45s settled near after unlock, no pending proposal), yields for 6s (< 20s SIGNAL_LOSS_MS)
        assertFalse(policy.evaluate(46_000L, false, false, false, false, KEY_MAC, true, false, false, true).shouldProbe());
        long yieldDelay = policy.clampTickDelayMs(GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS, false, 46_000L);
        assertEquals(GenericKeyProbePolicy.PROBE_NEAR_YIELD_MS, yieldDelay);

        // Re-opens immediately after 6s yield (at 52_000) without waiting 18s PROBE_IDLE_MS!
        assertFalse(policy.evaluate(51_000L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
        assertTrue(policy.evaluate(52_000L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());

        // When locked & settled away for >= 12s, releases into 20s cooldown so vehicle BLE can sleep
        assertTrue(policy.evaluate(60_000L, false, false, false, false, KEY_MAC, true, false, true, false).shouldProbe());
        assertFalse(policy.evaluate(72_000L, false, false, false, false, KEY_MAC, true, false, true, false).shouldProbe());
        assertFalse(policy.evaluate(85_000L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
        assertTrue(policy.evaluate(92_000L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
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
