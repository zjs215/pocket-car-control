package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class BluetoothKeyUx2Test {

    @Test
    public void distancePresetsMatchNearMidFarAndProvideAntiMislockAndFeelCopy() {
        assertTrue(KeySetupAdvisor.DistancePreset.CLOSE.shortLabel.contains("近"));
        assertTrue(KeySetupAdvisor.DistancePreset.STANDARD.shortLabel.contains("中"));
        assertTrue(KeySetupAdvisor.DistancePreset.FAR.shortLabel.contains("远"));

        // CLOSE lockDbm sits directly inside -70 ~ -75 dBm for strong-signal cars
        assertTrue(KeySetupAdvisor.DistancePreset.CLOSE.lockDbm <= -70
                && KeySetupAdvisor.DistancePreset.CLOSE.lockDbm >= -75);

        assertEquals(KeySetupAdvisor.DistancePreset.CLOSE,
                KeySetupAdvisor.DistancePreset.matching(-64, -74));
        assertEquals(KeySetupAdvisor.DistancePreset.STANDARD,
                KeySetupAdvisor.DistancePreset.matching(-75, -85));
        assertEquals(KeySetupAdvisor.DistancePreset.FAR,
                KeySetupAdvisor.DistancePreset.matching(-85, -95));
        // +/- 1 dBm tolerance & single-direction lock-only matching
        assertEquals(KeySetupAdvisor.DistancePreset.CLOSE,
                KeySetupAdvisor.DistancePreset.matching(-65, -75));
        assertEquals(KeySetupAdvisor.DistancePreset.CLOSE,
                KeySetupAdvisor.DistancePreset.matching(false, -80, true, -74));
        assertEquals(KeySetupAdvisor.DistancePreset.STANDARD,
                KeySetupAdvisor.DistancePreset.matching(-74, -85));
        assertNull(KeySetupAdvisor.DistancePreset.matching(-60, -95));
        assertNull(KeySetupAdvisor.DistancePreset.matching(false, -75, false, -85));

        // Anti-mislock warning triggers for CLOSE preset & -75 ~ -60 dBm early lock, silent at -85 / -95 dBm
        assertTrue(KeySetupAdvisor.lockSafetyWarning(KeySetupAdvisor.DistancePreset.CLOSE.lockDbm).contains("防误锁提示"));
        assertTrue(KeySetupAdvisor.lockSafetyWarning(-75).contains("防误锁提示"));
        assertTrue(KeySetupAdvisor.lockSafetyWarning(-70).contains("防误锁提示"));
        assertTrue(KeySetupAdvisor.lockSafetyWarning(-70).contains("车载蓝牙"));
        assertEquals("", KeySetupAdvisor.lockSafetyWarning(-85));
        assertEquals("", KeySetupAdvisor.lockSafetyWarning(-95));
        assertTrue(KeySetupAdvisor.lockFarRangeNotice(-100).contains("距离提示"));
        assertEquals("", KeySetupAdvisor.lockFarRangeNotice(-85));

        // Human-feel descriptions across full widened range (-105 ~ -50 dBm)
        assertTrue(KeySetupAdvisor.formatThresholdLabel(-75).contains("约 2–4 米"));
        assertTrue(KeySetupAdvisor.formatThresholdLabel(-75).contains("−75 dBm"));
        assertTrue(KeySetupAdvisor.describeSignalDistance(-53).contains("<0.5 米"));
        assertTrue(KeySetupAdvisor.describeSignalDistance(-66).contains("1–2 米"));
        assertTrue(KeySetupAdvisor.describeSignalDistance(-84).contains("4–6 米"));
        assertTrue(KeySetupAdvisor.describeSignalDistance(-103).contains(">15 米"));
        assertTrue(KeySetupAdvisor.describeUnlockThresholdFeel(-64).contains("体感："));
        assertTrue(KeySetupAdvisor.describeLockThresholdFeel(-73).contains("体感："));
        assertTrue(KeySetupAdvisor.formatWifiThresholdLabel(-75).contains("常规室内信号"));

        // Live signal label includes human meter hint alongside dBm
        String liveSig = new GalaxyProximity.Signal(false, -80, GalaxyProximityPolicy.Band.MIDDLE).label();
        assertTrue(liveSig.contains("-80 dBm"));
        assertTrue(liveSig.contains("约 4–6 米"));
    }

    @Test
    public void standHereLiveCalibrationFiltersOutliersAndMaintainsValidHysteresisAcrossAllRanges() {
        // Median of [-98 (spike), -74, -73, -72, -51 (spike)] -> -73 dBm.
        // Current lock is -80 dBm (only 7 dBm away < 10 dBm recommended safety buffer) -> auto-pushed to -83 dBm!
        KeySetupAdvisor.CalibrationResult unlockRes = KeySetupAdvisor.calibrateUnlockFromSamples(
                List.of(-98, -74, -73, -72, -51), -80);
        assertNotNull(unlockRes);
        assertEquals(-73, unlockRes.unlockDbm());
        assertEquals(-83, unlockRes.lockDbm());
        assertTrue(unlockRes.adjustedCompanion());
        assertTrue(new GalaxyUnlockProfiles.Actions(true, unlockRes.unlockDbm(), true, unlockRes.lockDbm()).distancesValid());

        // When current lock (-90 dBm) already has >= 10 dBm safety gap from -73 dBm, lock stays untouched.
        KeySetupAdvisor.CalibrationResult keepLock = KeySetupAdvisor.calibrateUnlockFromSamples(
                List.of(-73, -74, -72), -90);
        assertNotNull(keepLock);
        assertEquals(-73, keepLock.unlockDbm());
        assertEquals(-90, keepLock.lockDbm());
        assertFalse(keepLock.adjustedCompanion());

        // Calibrating walk-away lock at -82 dBm when unlock was too far (-84 dBm) auto-pulls unlock closer to -72 dBm.
        KeySetupAdvisor.CalibrationResult lockRes = KeySetupAdvisor.calibrateLockFromSamples(
                List.of(-81, -82, -83), -84);
        assertNotNull(lockRes);
        assertEquals(-82, lockRes.lockDbm());
        assertEquals(-72, lockRes.unlockDbm());
        assertTrue(lockRes.adjustedCompanion());
        assertTrue(new GalaxyUnlockProfiles.Actions(true, lockRes.unlockDbm(), true, lockRes.lockDbm()).distancesValid());

        // Calibrating early walk-away lock at -72 dBm (strong-beacon car at ~10m) is now accepted without clamping to -80!
        KeySetupAdvisor.CalibrationResult earlyLockRes = KeySetupAdvisor.calibrateLockFromSamples(
                List.of(-71, -72, -73), -75);
        assertNotNull(earlyLockRes);
        assertEquals(-72, earlyLockRes.lockDbm());
        assertEquals(-62, earlyLockRes.unlockDbm());
        assertTrue(earlyLockRes.adjustedCompanion());
        assertTrue(new GalaxyUnlockProfiles.Actions(true, earlyLockRes.unlockDbm(), true, earlyLockRes.lockDbm()).distancesValid());

        // Sweep every extreme RSSI from -110 to -40 dBm: calibrated pairs must ALWAYS pass GalaxyUnlockProfiles.distancesValid()
        for (int rssi = -110; rssi <= -40; rssi += 3) {
            KeySetupAdvisor.CalibrationResult u = KeySetupAdvisor.calibrateUnlockFromSamples(List.of(rssi), -80);
            assertNotNull(u);
            assertTrue("Unlock sweep invalid at " + rssi,
                    new GalaxyUnlockProfiles.Actions(true, u.unlockDbm(), true, u.lockDbm()).distancesValid());

            KeySetupAdvisor.CalibrationResult l = KeySetupAdvisor.calibrateLockFromSamples(List.of(rssi), -90);
            assertNotNull(l);
            assertTrue("Lock sweep invalid at " + rssi,
                    new GalaxyUnlockProfiles.Actions(true, l.unlockDbm(), true, l.lockDbm()).distancesValid());
        }

        // Empty or out-of-range garbage samples return null safely.
        assertNull(KeySetupAdvisor.calibrateUnlockFromSamples(List.of(-127, 0), -85));
    }

    @Test
    public void candidateScorerPinsBrandVehiclesAndSinksConsumerPeripherals() {
        int lynkCar = KeySetupAdvisor.scoreBleCandidate(
                BrandConfig.LYNKCO, "Lynk&CoVehicle08123", -68, true, false, true);
        int randomNamed = KeySetupAdvisor.scoreBleCandidate(
                BrandConfig.LYNKCO, "BLE_SENSOR_01", -62, false, false, false);
        int earbuds = KeySetupAdvisor.scoreBleCandidate(
                BrandConfig.LYNKCO, "AirPods Pro", -54, false, true, true);
        int smartBand = KeySetupAdvisor.scoreBleCandidate(
                BrandConfig.GALAXY, "Xiaomi Smart Band 9", -58, true, true, true);
        int galaxyCar = KeySetupAdvisor.scoreBleCandidate(
                BrandConfig.GALAXY, "GeelyVehicle9527", -76, false, false, true);

        assertTrue(lynkCar > randomNamed);
        assertTrue(galaxyCar > randomNamed);
        assertTrue(randomNamed > earbuds);
        assertTrue(randomNamed > smartBand);

        assertTrue(KeySetupAdvisor.isRecommendedVehicleCandidate(
                BrandConfig.LYNKCO, "Lynk&CoVehicle08123", false, false, -74));
        assertTrue(KeySetupAdvisor.isRecommendedVehicleCandidate(
                BrandConfig.GALAXY, "GeelyVehicle9527", false, false, -74));
        assertTrue(KeySetupAdvisor.isRecommendedVehicleCandidate(
                BrandConfig.ZEEKR, "ZEEKR_001_KEY", false, false, -72));
        assertFalse(KeySetupAdvisor.isRecommendedVehicleCandidate(
                BrandConfig.GALAXY, "Xiaomi Smart Band 9", true, true, -55));
        assertFalse(KeySetupAdvisor.isRecommendedVehicleCandidate(
                BrandConfig.LYNKCO, "AirPods Pro", true, true, -50));
    }

    @Test
    public void bondedKeyDiscoveryAdmitsBleHidPeripheralKeysAndPinsThemAboveTruncation() {
        // 1. BLE HID car keys (Major.PERIPHERAL 0x0500) must be admitted across LE, DUAL, and CLASSIC caches
        assertTrue(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                BrandConfig.ZEEKR, BluetoothDevice.DEVICE_TYPE_LE,
                BluetoothClass.Device.Major.PERIPHERAL, "BT_KEY_9021"));
        assertTrue(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                BrandConfig.GEELY, BluetoothDevice.DEVICE_TYPE_DUAL,
                BluetoothClass.Device.Major.PERIPHERAL, "BCM_Controller_A1"));
        assertTrue(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                BrandConfig.GEELY, BluetoothDevice.DEVICE_TYPE_CLASSIC,
                BluetoothClass.Device.Major.PERIPHERAL, "HID_CAR_8812"));
        assertTrue(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                BrandConfig.ZEEKR, BluetoothDevice.DEVICE_TYPE_LE,
                BluetoothClass.Device.Major.UNCATEGORIZED, "DK_8899"));

        // 2. Real consumer mice, keyboards, gamepads, watches, and classic audio headsets stay excluded
        assertFalse(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                BrandConfig.ZEEKR, BluetoothDevice.DEVICE_TYPE_LE,
                BluetoothClass.Device.Major.PERIPHERAL, "Logitech MX Master 3S"));
        assertFalse(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                BrandConfig.ZEEKR, BluetoothDevice.DEVICE_TYPE_LE,
                BluetoothClass.Device.Major.PERIPHERAL, "Magic Keyboard"));
        assertFalse(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                BrandConfig.ZEEKR, BluetoothDevice.DEVICE_TYPE_DUAL,
                BluetoothClass.Device.Major.PERIPHERAL, "Xbox Wireless Controller"));
        assertFalse(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                BrandConfig.ZEEKR, BluetoothDevice.DEVICE_TYPE_LE,
                BluetoothClass.Device.Major.WEARABLE, "HUAWEI WATCH 3 Pro"));
        assertFalse(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                BrandConfig.ZEEKR, BluetoothDevice.DEVICE_TYPE_CLASSIC,
                BluetoothClass.Device.Major.AUDIO_VIDEO, "Sony WH-1000XM5"));

        // 3. Low-energy ACL connection fallback admits LE & HID PERIPHERAL while rejecting classic car audio
        assertTrue(BleCarTransport.isEligibleForLowEnergyAclFallback(
                BluetoothDevice.DEVICE_TYPE_LE, BluetoothClass.Device.Major.UNCATEGORIZED));
        assertTrue(BleCarTransport.isEligibleForLowEnergyAclFallback(
                BluetoothDevice.DEVICE_TYPE_DUAL, BluetoothClass.Device.Major.PERIPHERAL));
        assertFalse(BleCarTransport.isEligibleForLowEnergyAclFallback(
                BluetoothDevice.DEVICE_TYPE_CLASSIC, BluetoothClass.Device.Major.AUDIO_VIDEO));
        assertFalse(BleCarTransport.isEligibleForLowEnergyAclFallback(
                BluetoothDevice.DEVICE_TYPE_DUAL, BluetoothClass.Device.Major.AUDIO_VIDEO));

        // 4. Pinned visibility keeps a paired non-advertising car key (ranked #14 behind 13 noisy garage beacons) visible!
        List<Integer> visible = KeySetupAdvisor.selectVisibleCandidateIndices(
                16, 8, false, idx -> idx == 13);
        assertEquals(List.of(0, 1, 2, 3, 4, 5, 6, 7, 13), visible);

        List<Integer> expanded = KeySetupAdvisor.selectVisibleCandidateIndices(
                16, 8, true, idx -> idx == 13);
        assertEquals(16, expanded.size());

        assertTrue(KeySetupAdvisor.candidateSignalHint(-127, false, true).contains("本机已配对"));
    }

    @Test
    public void actionPresetsDefaultToUnlockAndLockOnFirstBindAndPreserveExistingChoices() {
        assertEquals(KeySetupAdvisor.ActionPreset.UNLOCK_AND_LOCK,
                KeySetupAdvisor.ActionPreset.fromCurrent(false, false, false, true));
        assertEquals(KeySetupAdvisor.ActionPreset.LOCK_AND_NOTICE,
                KeySetupAdvisor.ActionPreset.fromCurrent(false, true, true, false));
        assertEquals(KeySetupAdvisor.ActionPreset.NOTICE_ONLY,
                KeySetupAdvisor.ActionPreset.fromCurrent(false, false, true, false));
        assertEquals(KeySetupAdvisor.ActionPreset.UNLOCK_AND_LOCK,
                KeySetupAdvisor.ActionPreset.fromCurrent(true, true, false, false));
    }

    @Test
    public void washLabelsAndOnboardingBannersProvideActionableHumanCopy() {
        long now = 1_700_000_000_000L;
        assertEquals("洗车暂停 30 分钟", KeySetupAdvisor.washQuickButtonLabel(0L, 30, now));
        assertEquals("洗车暂停（手动恢复）", KeySetupAdvisor.washQuickButtonLabel(0L, 0, now));
        assertEquals("洗车暂停中（剩 15 分钟）· 点击恢复",
                KeySetupAdvisor.washQuickButtonLabel(now + 15 * 60_000L, 30, now));
        assertEquals("洗车暂停中（手动恢复）· 点击恢复",
                KeySetupAdvisor.washQuickButtonLabel(GalaxyWashMode.MANUAL, 0, now));
        assertTrue(KeySetupAdvisor.washQuickButtonLabel(GalaxyWashMode.WAIT_FOR_EXIT, 30, now).contains("远离一次后自动恢复"));

        assertEquals("洗车暂停", KeySetupAdvisor.washNotificationActionLabel(0L));
        assertEquals("结束洗车", KeySetupAdvisor.washNotificationActionLabel(now + 60_000L));

        assertTrue(KeySetupAdvisor.onboardingStepBanner(MainActivity.KeyStep.CARD, false, "领克").contains("1/3"));
        assertTrue(KeySetupAdvisor.onboardingStepBanner(MainActivity.KeyStep.AUTHORIZATION, false, "领克").contains("2/3"));
        assertTrue(KeySetupAdvisor.onboardingStepBanner(MainActivity.KeyStep.KEY, false, "银河").contains("3/3"));
    }

    @Test
    public void plainLanguageRuntimeDisplayReplacesCrypticStateMachineTerms() {
        CarProximityEngine engine = new CarProximityEngine();
        GalaxyUnlockProfiles.Choice defaultPlan = GalaxyUnlockProfiles.fallback(-75);
        engine.syncSettings(1L, 0L);

        // Standing right next to car immediately after turning on monitoring (visit == WAITING, no prior FAR):
        assertTrue(engine.recordSample(
                new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -64, 1_000L, 1_000L, "BEACON"),
                false, true, () -> defaultPlan));
        String status = BluetoothKeyDisplay.distanceStatus(engine, 1_200L, false, true);
        assertTrue("Expected plain-language anti-repeat hint, got: " + status,
                status.contains("防原地重复开锁保护中"));
        assertFalse(status.contains("等待连续远场"));

        String profileText = BluetoothKeyDisplay.profileLabel(defaultPlan);
        assertTrue(profileText.contains("默认方案"));
        assertTrue(profileText.contains("约 2–4 米"));
        assertTrue(profileText.contains("-75 dBm"));
    }

    @Test
    public void sameVehicleDualChannelBleCandidatesFoldIntoConnectedPrimaryWhileIsolatingSharedModelNames() {
        // 1. Exact real-car Galaxy Starshine 8 reproduction:
        //    - Active GATT connection on tail 17:20 (stopped advertising -> rssi = -127)
        //    - Concurrent secondary RPA broadcast on tail 3D:BD (-91 dBm, carrying wake UUID & mfg ID)
        //    - Bonded car audio infotainment "银河星耀8" on tail D6:D3
        List<KeySetupAdvisor.RawBleCandidate> starshine8Scan = List.of(
                new KeySetupAdvisor.RawBleCandidate(
                        "AA:BB:CC:DD:17:20", "GeelyVehicle464", -127, true, false, "", -1),
                new KeySetupAdvisor.RawBleCandidate(
                        "11:22:33:44:D6:D3", "银河星耀8", -127, false, true, "", -1),
                new KeySetupAdvisor.RawBleCandidate(
                        "EE:FF:00:11:3D:BD", "GeelyVehicle464", -91, false, false,
                        "0000180f-0000-1000-8000-00805f9b34fb", 0x038F)
        );

        List<KeySetupAdvisor.MergedBleCandidate> merged = KeySetupAdvisor.mergeSameVehicleCandidates(
                BrandConfig.GALAXY, starshine8Scan, "AA:BB:CC:DD:17:20");
        assertEquals(2, merged.size());

        KeySetupAdvisor.MergedBleCandidate keyCard = merged.get(0);
        assertEquals("GeelyVehicle464", keyCard.name());
        assertEquals("AA:BB:CC:DD:17:20", keyCard.address());
        assertTrue(keyCard.connectedGatt());
        assertEquals(-91, keyCard.companionRssi());
        assertEquals("0000180f-0000-1000-8000-00805f9b34fb", keyCard.serviceUuid());
        assertEquals(0x038F, keyCard.manufacturerId());
        assertEquals("AA:BB:CC:DD:17:20,EE:FF:00:11:3D:BD", keyCard.confirmedAddresses());
        assertTrue(keyCard.matchesAddress("AA:BB:CC:DD:17:20"));
        assertTrue(keyCard.matchesAddress("ee:ff:00:11:3d:bd"));
        String subtitle = keyCard.wizardFriendlySubtitle(BrandConfig.GALAXY);
        assertTrue("Unexpected subtitle: " + subtitle, subtitle.contains("当前已直连 BLE"));
        assertTrue("Unexpected subtitle: " + subtitle, subtitle.contains("已合并同车副广播 -91 dBm"));
        assertTrue("Unexpected subtitle: " + subtitle, subtitle.contains("尾号 17:20"));

        assertEquals("银河星耀8", merged.get(1).name());
        assertFalse(merged.get(1).hasCompanionChannels());

        // 2. Offline historical bonded RPA + live rotated RPA promotes live broadcasting MAC as primary
        List<KeySetupAdvisor.MergedBleCandidate> rotated = KeySetupAdvisor.mergeSameVehicleCandidates(
                BrandConfig.GALAXY,
                List.of(
                        new KeySetupAdvisor.RawBleCandidate(
                                "11:22:33:44:55:01", "GeelyVehicle464", -127, false, true, "", -1),
                        new KeySetupAdvisor.RawBleCandidate(
                                "66:77:88:99:AA:02", "GeelyVehicle464", -68, false, false, "", -1)),
                "");
        assertEquals(1, rotated.size());
        assertEquals("66:77:88:99:AA:02", rotated.get(0).address());
        assertEquals("66:77:88:99:AA:02,11:22:33:44:55:01", rotated.get(0).confirmedAddresses());
        assertTrue(rotated.get(0).companionBonded());
        assertTrue(rotated.get(0).wizardFriendlySubtitle(BrandConfig.GALAXY).contains("已合并同车配对记录"));

        // 3. Shared model names without per-vehicle serial (Starwish GeelyAuto/Geely_Auto, infotainment,
        //    3-digit car model numbers like ZEEKR 001 / 坦克300) MUST NEVER merge across different MACs!
        assertFalse(KeySetupAdvisor.hasUniqueVehicleKeyIdentity(BrandConfig.GALAXY, "GeelyAuto"));
        assertFalse(KeySetupAdvisor.hasUniqueVehicleKeyIdentity(BrandConfig.GALAXY, "Geely_Auto"));
        assertFalse(KeySetupAdvisor.hasUniqueVehicleKeyIdentity(BrandConfig.GALAXY, "银河星耀8"));
        assertFalse(KeySetupAdvisor.hasUniqueVehicleKeyIdentity(BrandConfig.GALAXY, "GeelyVehicle48"));
        assertFalse(KeySetupAdvisor.hasUniqueVehicleKeyIdentity(BrandConfig.ZEEKR, "ZEEKR 001"));
        assertFalse(KeySetupAdvisor.hasUniqueVehicleKeyIdentity(BrandConfig.ZEEKR, "ZEEKR001"));
        assertFalse(KeySetupAdvisor.hasUniqueVehicleKeyIdentity(BrandConfig.fromId("tank"), "TANK300"));
        assertFalse(KeySetupAdvisor.hasUniqueVehicleKeyIdentity(BrandConfig.GALAXY, "Sony WH-1000XM5"));

        assertTrue(KeySetupAdvisor.hasUniqueVehicleKeyIdentity(BrandConfig.GALAXY, "GeelyVehicle464"));
        assertTrue(KeySetupAdvisor.hasUniqueVehicleKeyIdentity(BrandConfig.LYNKCO, "Lynk&CoVehicle08123"));
        assertTrue(KeySetupAdvisor.hasUniqueVehicleKeyIdentity(BrandConfig.fromId("hongqi"), "FPHC0XX1S2A00001"));
        assertTrue(KeySetupAdvisor.hasUniqueVehicleKeyIdentity(BrandConfig.ZEEKR, "ZEEKR_DK_9A4F"));

        List<KeySetupAdvisor.MergedBleCandidate> twoStarwishCars = KeySetupAdvisor.mergeSameVehicleCandidates(
                BrandConfig.GALAXY,
                List.of(
                        new KeySetupAdvisor.RawBleCandidate(
                                "AA:00:00:00:00:01", "GeelyAuto", -127, true, false, "", -1),
                        new KeySetupAdvisor.RawBleCandidate(
                                "BB:00:00:00:00:02", "Geely_Auto", -82, false, false, "", -1),
                        new KeySetupAdvisor.RawBleCandidate(
                                "CC:00:00:00:00:03", "GeelyAuto", -86, false, false, "", -1)),
                "");
        assertEquals(3, twoStarwishCars.size());
    }

    @Test
    public void changanUniZAndSeriesModelNamesMatchBrandKeyHeuristic() throws Exception {
        Path dir = List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
        BrandConfig changan = new BrandConfig(
                BrandPackStore.verified(Files.readAllBytes(dir.resolve("changan-v4.brandpack"))));
        assertTrue(KeySetupAdvisor.matchesBrandKeyName(changan, "UNI-Z_9A4F"));
        assertTrue(KeySetupAdvisor.matchesBrandKeyName(changan, "UNIZ_BLE"));
        assertTrue(KeySetupAdvisor.matchesBrandKeyName(changan, "CS75PLUS_KEY"));
        assertTrue(KeySetupAdvisor.matchesBrandKeyName(changan, "YIDA_BLE"));
    }
}
