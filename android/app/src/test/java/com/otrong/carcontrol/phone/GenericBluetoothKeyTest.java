package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GenericBluetoothKeyTest {

    @Test
    public void dynamicBrandEligibilityClassifiesAllBuiltInAndExternalBrandPacksWithoutHardcoding() throws Exception {
        // Dedicated Galaxy & Lynk modules remain separate and untouched
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(BrandConfig.GALAXY));
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(BrandConfig.LYNKCO));
        assertFalse(GenericKeyEligibility.supportsBrand(BrandConfig.GALAXY));
        assertFalse(GenericKeyEligibility.supportsBrand(BrandConfig.LYNKCO));

        // Built-in Geely & Zeekr use stateful single lock button
        assertEquals(GenericKeyEligibility.LockMode.STATEFUL_SINGLE, GenericKeyEligibility.lockMode(BrandConfig.GEELY));
        assertEquals(GenericKeyEligibility.LockMode.STATEFUL_SINGLE, GenericKeyEligibility.lockMode(BrandConfig.ZEEKR));
        assertTrue(GenericKeyEligibility.supportsBrand(BrandConfig.GEELY));
        assertTrue(GenericKeyEligibility.supportsBrand(BrandConfig.ZEEKR));

        Path dir = locateBrandPacksDir();

        // Read-only legacy pack (deepal v1 without controls/ownerButtons) is excluded
        BrandConfig deepalReadOnly = loadPackConfig(dir, "deepal.brandpack");
        assertTrue(deepalReadOnly.readOnly());
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(deepalReadOnly));

        // Stateful single-button external brandpacks (ownerButtons, li_auto, icon_buttons)
        for (String packFile : List.of(
                "avatr-v1.brandpack", "deepal-v4.brandpack", "firefly-v1.brandpack",
                "fengyunxing-v1.brandpack", "fengyunxing-v2.brandpack", "hongqi-v1.brandpack", "jetour-v1.brandpack", "jiyue-v2.brandpack", "jiyue-v3.brandpack", "jiyue-v4.brandpack", "lixiang-v3.brandpack",
                "mg-v1.brandpack", "nio-v1.brandpack", "onvo-v1.brandpack",
                "qiyuan-v1.brandpack", "roewe-v1.brandpack", "voyah-v1.brandpack",
                "xiaomi-v1.brandpack", "xpeng-v1.brandpack", "zhiji-v1.brandpack")) {
            BrandConfig cfg = loadPackConfig(dir, packFile);
            assertEquals(packFile, GenericKeyEligibility.LockMode.STATEFUL_SINGLE, GenericKeyEligibility.lockMode(cfg));
            assertTrue(packFile, GenericKeyEligibility.supportsBrand(cfg));
        }

        // Separate dual-button (CarAction.UNLOCK + CarAction.LOCK(direction=LOCK)) external brandpacks
        for (String packFile : List.of(
                "buick-v1.brandpack", "buick-v2.brandpack", "byd-v1.brandpack", "changan-v2.brandpack", "changan-v4.brandpack", "gwm-v1.brandpack", "trumpchi-v1.brandpack", "trumpchi-v2.brandpack", "volvo-v1.brandpack")) {
            BrandConfig cfg = loadPackConfig(dir, packFile);
            assertEquals(packFile, GenericKeyEligibility.LockMode.SEPARATE_BUTTONS, GenericKeyEligibility.lockMode(cfg));
            assertTrue(packFile, GenericKeyEligibility.supportsBrand(cfg));
        }

        // Foreground-launch external brandpacks cannot execute screen-off background proximity control
        for (String packFile : List.of("changan-v3.brandpack", "chery-v2.brandpack", "exeed-v1.brandpack", "jetour-v2.brandpack", "leapmotor-v2.brandpack", "mercedes-v1.brandpack", "mercedes-v2.brandpack", "nio-v2.brandpack", "nissan-v1.brandpack", "roewe-v2.brandpack", "wuling-v1.brandpack")) {
            BrandConfig cfg = loadPackConfig(dir, packFile);
            assertEquals(packFile, GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(cfg));
            assertFalse(packFile, GenericKeyEligibility.supportsBrand(cfg));
            assertTrue(packFile, GenericKeyEligibility.blockedByForegroundLaunch(cfg, null));
        }
    }

    @Test
    public void bleAdParserDecodesUtf8AndGb18030NamesExtractsUuidManufacturerAndCachesStickyNames() throws Exception {
        ByteArrayOutputStream packet1 = new ByteArrayOutputStream();
        // AD 0x03 (16-bit Complete Service UUIDs): 0xFFE0 (little-endian: E0, FF)
        packet1.write(new byte[]{0x03, 0x03, (byte) 0xE0, (byte) 0xFF});
        // AD 0x09 (Complete Local Name) in UTF-8 with trailing NUL
        byte[] utf8Name = "极氪钥匙_001\0".getBytes(StandardCharsets.UTF_8);
        packet1.write(utf8Name.length + 1);
        packet1.write(0x09);
        packet1.write(utf8Name);
        // AD 0xFF (Manufacturer Specific Data): company ID 0x038F (little-endian: 8F, 03) + payload
        packet1.write(new byte[]{0x05, (byte) 0xFF, (byte) 0x8F, 0x03, 0x11, 0x22});

        GenericKeyBroadcastParser.ParsedAd parsedUtf8 =
                GenericKeyBroadcastParser.parseRecordBytes(packet1.toByteArray());
        assertEquals("极氪钥匙_001", parsedUtf8.name());
        assertEquals("0000ffe0-0000-1000-8000-00805f9b34fb", parsedUtf8.firstServiceUuid());
        assertEquals(0x038F, parsedUtf8.firstManufacturerId());

        // AD 0x09 encoded in GB18030 (invalid UTF-8 byte sequence) must cleanly fallback to GB18030
        byte[] gbBytes = "吉利数字钥匙A8".getBytes(Charset.forName("GB18030"));
        ByteArrayOutputStream packetGb = new ByteArrayOutputStream();
        // AD 0x08 shortened name should be overridden by AD 0x09 complete name
        byte[] shortAscii = "GEELY".getBytes(StandardCharsets.US_ASCII);
        packetGb.write(shortAscii.length + 1);
        packetGb.write(0x08);
        packetGb.write(shortAscii);
        packetGb.write(gbBytes.length + 1);
        packetGb.write(0x09);
        packetGb.write(gbBytes);

        GenericKeyBroadcastParser.ParsedAd parsedGb =
                GenericKeyBroadcastParser.parseRecordBytes(packetGb.toByteArray());
        assertEquals("吉利数字钥匙A8", parsedGb.name());

        // 128-bit Service UUID (AD 0x07) little-endian decoding
        // Target UUID: 12345678-9abc-def0-1122-334455667788
        byte[] uuid128Le = new byte[]{
                (byte) 0x88, 0x77, 0x66, 0x55, 0x44, 0x33, 0x22, 0x11,
                (byte) 0xf0, (byte) 0xde, (byte) 0xbc, (byte) 0x9a, 0x78, 0x56, 0x34, 0x12
        };
        ByteArrayOutputStream packet128 = new ByteArrayOutputStream();
        packet128.write(17);
        packet128.write(0x07);
        packet128.write(uuid128Le);
        assertEquals("12345678-9abc-def0-1122-334455667788",
                GenericKeyBroadcastParser.parseRecordBytes(packet128.toByteArray()).firstServiceUuid());

        // Sticky name cache retains decoded name across subsequent unnamed primary advertising frames
        GenericKeyBroadcastParser.StickyNameCache cache = new GenericKeyBroadcastParser.StickyNameCache();
        assertEquals("极氪钥匙_001", cache.resolve("aa:bb:cc:dd:ee:01", "极氪钥匙_001", null, null));
        assertEquals("极氪钥匙_001", cache.resolve("AA:BB:CC:DD:EE:01", "", null, "???"));
        assertEquals("", cache.resolve("AA:BB:CC:DD:EE:99", "", null, null));
    }

    @Test
    public void profileMatchingAndScreenOffFilterSpecsHandleExactPrefixAddressAndRpaRotation() {
        // 1. Prefix mode without MAC/UUID/Manufacturer initially has no screen-off hardware filter
        GenericKeyProfile purePrefix = new GenericKeyProfile(
                "", "ZEEKR_", GenericKeyProfile.MatchMode.NAME_PREFIX,
                "", GenericKeyProfile.NO_MANUFACTURER_ID, "", "", "");
        assertTrue(purePrefix.isValid());
        assertFalse(purePrefix.hasScreenOffHardwareFilter());
        assertTrue(GenericKeyBroadcastParser.buildFilterSpecs(purePrefix, false).isEmpty());
        assertEquals(1, GenericKeyBroadcastParser.buildFilterSpecs(purePrefix, true).size());
        assertEquals(GenericKeyBroadcastParser.FilterKind.FOREGROUND_WIDE,
                GenericKeyBroadcastParser.buildFilterSpecs(purePrefix, true).get(0).kind());

        assertTrue(purePrefix.matchesAdvertisement("AA:11:22:33:44:55", "ZEEKR_9876"));
        assertTrue(purePrefix.matchesAdvertisement("BB:11:22:33:44:55", "zeekr_key"));
        assertFalse(purePrefix.matchesAdvertisement("CC:11:22:33:44:55", "BYD_9876"));
        assertFalse(purePrefix.matchesAdvertisement("CC:11:22:33:44:55", ""));

        // Learning first observation upgrades prefix rule to hardware-filtered screen-off capable
        GenericKeyProfile learnedPrefix = purePrefix.withLearnedObservation(
                "aa:11:22:33:44:55", "0000ffe0-0000-1000-8000-00805f9b34fb", 0x038F);
        assertTrue(learnedPrefix.hasScreenOffHardwareFilter());
        assertEquals("AA:11:22:33:44:55", learnedPrefix.address());
        // Known MAC now matches unnamed primary frames, AND rotated RPA MAC still matches via prefix!
        assertTrue(learnedPrefix.matchesAdvertisement("AA:11:22:33:44:55", ""));
        assertTrue(learnedPrefix.matchesAdvertisement("DD:22:33:44:55:66", "ZEEKR_9876"));
        // Prefix mode must NOT emit Android exact setDeviceName filter, using ADDRESS + UUID + MANUFACTURER instead
        List<GenericKeyBroadcastParser.FilterSpec> prefixSpecs =
                GenericKeyBroadcastParser.buildFilterSpecs(learnedPrefix, false);
        assertEquals(3, prefixSpecs.size());
        assertTrue(prefixSpecs.stream().noneMatch(
                s -> s.kind() == GenericKeyBroadcastParser.FilterKind.DEVICE_NAME));
        assertTrue(prefixSpecs.stream().anyMatch(
                s -> s.kind() == GenericKeyBroadcastParser.FilterKind.SERVICE_UUID));
        assertTrue(prefixSpecs.stream().anyMatch(
                s -> s.kind() == GenericKeyBroadcastParser.FilterKind.MANUFACTURER_ID && s.manufacturerId() == 0x038F));

        // 2. Exact name mode emits DEVICE_NAME hardware filter and matches across RPA rotation
        GenericKeyProfile exact = new GenericKeyProfile(
                "11:22:33:44:55:66", "Xiaomi_Car_01", GenericKeyProfile.MatchMode.EXACT_NAME,
                "", GenericKeyProfile.NO_MANUFACTURER_ID, "", "66:55:44:33:22:11", "Xiaomi SU7 Audio");
        assertTrue(exact.hasScreenOffHardwareFilter());
        assertTrue(exact.hasCarAudio());
        assertTrue(exact.matchesAdvertisement("99:88:77:66:55:44", "xiaomi_car_01"));
        assertFalse(exact.matchesAdvertisement("99:88:77:66:55:44", "Xiaomi_Car_01_Extra"));
        // Known MAC advertising a conflicting neighbor car name must be rejected
        assertFalse(exact.matchesAdvertisement("11:22:33:44:55:66", "Other_Car"));
        List<GenericKeyBroadcastParser.FilterSpec> exactSpecs =
                GenericKeyBroadcastParser.buildFilterSpecs(exact, false);
        assertEquals(2, exactSpecs.size());
        assertTrue(exactSpecs.stream().anyMatch(
                s -> s.kind() == GenericKeyBroadcastParser.FilterKind.DEVICE_NAME
                        && "Xiaomi_Car_01".equals(s.value())));
    }

    @Test
    public void associatedCarAudioSuppressesInCabinAutoLockAndCoordinatesDepartureAssist() {
        assertTrue(GenericKeyCarAudioMonitor.suppressesAutoLock(true));
        assertFalse(GenericKeyCarAudioMonitor.suppressesAutoLock(false));

        long disconnectAt = 100_000L;
        // Connected -> never trigger departure lock
        assertEquals(GenericKeyCarAudioMonitor.DepartureDecision.NONE,
                GenericKeyCarAudioMonitor.evaluateDeparture(true, true, disconnectAt, 112_000L, false));

        // Within 10s grace window -> wait for grace
        assertEquals(GenericKeyCarAudioMonitor.DepartureDecision.WAIT_FOR_GRACE,
                GenericKeyCarAudioMonitor.evaluateDeparture(true, false, disconnectAt, 106_000L, false));

        // After 10s grace: if BLE key is still actively advertising NEAR, hand off to normal BLE departure ranging
        assertTrue(GenericKeyCarAudioMonitor.isBleNearRecently(105_000L, 111_000L));
        assertEquals(GenericKeyCarAudioMonitor.DepartureDecision.HANDOFF_TO_BLE_NEAR,
                GenericKeyCarAudioMonitor.evaluateDeparture(true, false, disconnectAt, 111_000L, true));

        // After 10s grace: if BLE key stopped advertising / silent, trigger departure lock
        assertFalse(GenericKeyCarAudioMonitor.isBleNearRecently(98_000L, 111_000L));
        assertEquals(GenericKeyCarAudioMonitor.DepartureDecision.TRIGGER_DEPARTURE_LOCK,
                GenericKeyCarAudioMonitor.evaluateDeparture(true, false, disconnectAt, 111_000L, false));

        // Past 30s bounded window -> expired (NONE)
        assertEquals(GenericKeyCarAudioMonitor.DepartureDecision.NONE,
                GenericKeyCarAudioMonitor.evaluateDeparture(true, false, disconnectAt, 135_000L, false));
    }

    @Test
    public void brandProfileStoreIsolatesGenericKeyAndPlansAcrossBrandsAndEnforcesDisarmedSwitch() throws Exception {
        Path dir = locateBrandPacksDir();
        BrandConfig byd = loadPackConfig(dir, "byd-v1.brandpack");

        InMemoryPreferences mainStore = new InMemoryPreferences();
        InMemoryPreferences lynkPlanStore = new InMemoryPreferences();
        InMemoryPreferences genericPlanStore = new InMemoryPreferences();
        SharedPreferences main = mainStore.asSharedPreferences();
        SharedPreferences lynkPlans = lynkPlanStore.asSharedPreferences();
        SharedPreferences genericPlans = genericPlanStore.asSharedPreferences();
        ModuleSettings modules = new ModuleSettings(main);
        modules.setExternalBrands(List.of(byd));

        // 1. Configure ZEEKR with Generic Bluetooth Key + Car Audio + custom Unlock Plan + active monitoring
        modules.selectBrand(BrandConfig.ZEEKR, false);
        GenericKeyProfile zeekrProfile = new GenericKeyProfile(
                "AA:BB:CC:DD:EE:11", "ZEEKR_", GenericKeyProfile.MatchMode.NAME_PREFIX,
                "0000ffe0-0000-1000-8000-00805f9b34fb", 0x038F, "AA:BB:CC:DD:EE:11,AA:BB:CC:DD:EE:22",
                "11:22:33:AA:BB:CC", "ZEEKR_AUDIO");
        SharedPreferences.Editor zEdit = main.edit();
        GenericKeyAutomation.writeProfile(zEdit, zeekrProfile);
        zEdit.putInt(GenericKeyAutomation.KEY_WIDGET_ID, 501)
                .putString(GenericKeyAutomation.KEY_WIDGET_SIGNATURE, "40200:1700000000:zeekr_img_hash")
                .putBoolean(GenericKeyAutomation.KEY_UNLOCK, true)
                .putBoolean(GenericKeyAutomation.KEY_LOCK, true)
                .putBoolean(GenericKeyAutomation.KEY_MONITORING, true)
                .putInt("armedCardId", 501)
                .putString("armedBrand", BrandConfig.ZEEKR.id)
                .apply();

        GalaxyUnlockProfiles zeekrUnlockPlans = new GalaxyUnlockProfiles(genericPlans);
        zeekrUnlockPlans.setDefaults(new GalaxyUnlockProfiles.Actions(true, -68, true, -84, true, false, true));

        assertTrue(BrandProfileStore.hasSavedProfile(main, lynkPlans, genericPlans, BrandConfig.ZEEKR));
        assertFalse(BrandProfileStore.hasSavedProfile(main, lynkPlans, genericPlans, byd));

        // 2. Switch ZEEKR -> BYD: BYD must start clean and disarmed with zero leakage from ZEEKR
        BrandProfileStore.SwitchResult zToB = BrandProfileStore.switchBrand(
                main, lynkPlans, genericPlans, modules, BrandConfig.ZEEKR, byd);
        assertTrue(zToB.preservedPrevious());
        assertFalse(zToB.restoredTarget());
        assertFalse(main.contains("armedCardId"));
        assertFalse(main.getBoolean(GenericKeyAutomation.KEY_MONITORING, false));
        assertFalse(GenericKeyAutomation.readProfile(main).isValid());
        assertEquals(GalaxyUnlockProfiles.DEFAULT_DBM, new GalaxyUnlockProfiles(genericPlans).defaults().unlockDbm());

        // 3. Configure BYD with its own Generic Bluetooth Key & Unlock Plan
        GenericKeyProfile bydProfile = new GenericKeyProfile(
                "CC:DD:EE:FF:00:11", "BYD_BLE_KEY", GenericKeyProfile.MatchMode.EXACT_NAME,
                "", GenericKeyProfile.NO_MANUFACTURER_ID, "", "CC:DD:EE:FF:00:99", "BYD Auto");
        SharedPreferences.Editor bEdit = main.edit();
        GenericKeyAutomation.writeProfile(bEdit, bydProfile);
        bEdit.putInt(GenericKeyAutomation.KEY_WIDGET_ID, 602)
                .putString(GenericKeyAutomation.KEY_WIDGET_SIGNATURE, "91000:1700000500:veh_粤B12345")
                .putBoolean(GenericKeyAutomation.KEY_UNLOCK, false)
                .putBoolean(GenericKeyAutomation.KEY_LOCK, true)
                .putBoolean(GenericKeyAutomation.KEY_MONITORING, true)
                .apply();
        new GalaxyUnlockProfiles(genericPlans)
                .setDefaults(new GalaxyUnlockProfiles.Actions(false, -78, true, -88, false, false, false));

        // 4. Switch BYD -> ZEEKR: full ZEEKR key + car audio + unlock plans restored, monitoring strictly disarmed
        BrandProfileStore.SwitchResult bToZ = BrandProfileStore.switchBrand(
                main, lynkPlans, genericPlans, modules, byd, BrandConfig.ZEEKR);
        assertTrue(bToZ.preservedPrevious());
        assertTrue(bToZ.restoredTarget());
        assertFalse(main.contains("armedCardId"));
        assertFalse(main.getBoolean(GenericKeyAutomation.KEY_MONITORING, false));

        GenericKeyProfile restoredZeekr = GenericKeyAutomation.readProfile(main);
        assertEquals(zeekrProfile, restoredZeekr);
        assertEquals("11:22:33:AA:BB:CC", restoredZeekr.carAudioAddress());
        assertEquals("ZEEKR_AUDIO", restoredZeekr.carAudioName());
        assertEquals(501, main.getInt(GenericKeyAutomation.KEY_WIDGET_ID, -1));
        assertTrue(main.getBoolean(GenericKeyAutomation.KEY_UNLOCK, false));
        assertTrue(main.getBoolean(GenericKeyAutomation.KEY_LOCK, false));
        assertEquals(-68, new GalaxyUnlockProfiles(genericPlans).defaults().unlockDbm());
        assertTrue(new GalaxyUnlockProfiles(genericPlans).defaults().pocketUnlock());

        // 5. Switch ZEEKR -> BYD: BYD's distinct key & unlock plan also survived intact
        BrandProfileStore.switchBrand(main, lynkPlans, genericPlans, modules, BrandConfig.ZEEKR, byd);
        assertEquals(bydProfile, GenericKeyAutomation.readProfile(main));
        assertFalse(main.getBoolean(GenericKeyAutomation.KEY_UNLOCK, true));
        assertTrue(main.getBoolean(GenericKeyAutomation.KEY_LOCK, false));
        assertEquals(-88, new GalaxyUnlockProfiles(genericPlans).defaults().lockDbm());
    }

    private static BrandConfig loadPackConfig(Path dir, String filename) throws Exception {
        BrandPack pack = BrandPackStore.verified(Files.readAllBytes(dir.resolve(filename)));
        return new BrandConfig(pack);
    }

    @Test
    public void preservesNearQuickNoticeAcrossOnlineBrandsAndLynkWhileClearingMonitoringAndWash() throws Exception {
        Path packsDir = locateBrandPacksDir();
        BrandPack bydPack = findPack(packsDir, "byd-v");
        BrandPack arcfoxPack = findPack(packsDir, "arcfox-v");
        BrandConfig byd = new BrandConfig(bydPack);
        BrandConfig arcfox = new BrandConfig(arcfoxPack);

        assertEquals(GenericKeyEligibility.LockMode.SEPARATE_BUTTONS, GenericKeyEligibility.lockMode(byd));
        assertEquals(GenericKeyEligibility.LockMode.STATEFUL_SINGLE, GenericKeyEligibility.lockMode(arcfox));

        InMemoryPreferences prefs = new InMemoryPreferences();
        InMemoryPreferences lynkPlanPrefs = new InMemoryPreferences();
        InMemoryPreferences genericPlanPrefs = new InMemoryPreferences();
        SharedPreferences main = prefs.asSharedPreferences();
        SharedPreferences lynkPlans = lynkPlanPrefs.asSharedPreferences();
        SharedPreferences genericPlans = genericPlanPrefs.asSharedPreferences();
        ModuleSettings modules = new ModuleSettings(main);
        modules.setExternalBrands(List.of(byd, arcfox));

        // 1. Configure BYD with nearQuickNotice=true (unlock/lock off) and active wash mode
        modules.selectBrand(byd, false);
        main.edit()
                .putString(GenericKeyAutomation.KEY_ADDRESS, "AA:BB:CC:11:22:33")
                .putString(GenericKeyAutomation.KEY_NAME, "BYD_BLE_KEY")
                .putString(GenericKeyAutomation.KEY_MATCH_MODE, GenericKeyProfile.MatchMode.EXACT_NAME.id)
                .putInt(GenericKeyAutomation.KEY_WIDGET_ID, 501)
                .putString(GenericKeyAutomation.KEY_WIDGET_SIGNATURE, "581:1700000000:byd_hash")
                .putBoolean(GenericKeyAutomation.KEY_UNLOCK, false)
                .putBoolean(GenericKeyAutomation.KEY_LOCK, false)
                .putBoolean(GenericKeyAutomation.KEY_NEAR_QUICK_NOTICE, true)
                .putBoolean(GenericKeyAutomation.KEY_NOTICE_DISMISSED, true)
                .putBoolean(GenericKeyAutomation.KEY_MONITORING, true)
                .putLong("galaxyWash.until", 999_999_999L)
                .apply();

        // 2. Switch BYD -> ARCFOX (fresh online brand): BYD snapshot preserved, ARCFOX clean & disarmed
        BrandProfileStore.switchBrand(main, lynkPlans, genericPlans, modules, byd, arcfox);
        assertFalse(main.getBoolean(GenericKeyAutomation.KEY_NEAR_QUICK_NOTICE, false));
        assertFalse(main.getBoolean(GenericKeyAutomation.KEY_NOTICE_DISMISSED, false));
        assertFalse(main.contains(GenericKeyAutomation.KEY_MONITORING));
        assertFalse(main.contains("galaxyWash.until"));

        // Configure ARCFOX with unlock=true, nearQuickNotice=false
        main.edit()
                .putString(GenericKeyAutomation.KEY_ADDRESS, "DD:EE:FF:44:55:66")
                .putString(GenericKeyAutomation.KEY_NAME, "ARCFOX_KEY")
                .putInt(GenericKeyAutomation.KEY_WIDGET_ID, 502)
                .putBoolean(GenericKeyAutomation.KEY_UNLOCK, true)
                .putBoolean(GenericKeyAutomation.KEY_NEAR_QUICK_NOTICE, false)
                .apply();

        // 3. Switch ARCFOX -> LYNKCO and enable Lynk nearQuickNotice
        BrandProfileStore.switchBrand(main, lynkPlans, genericPlans, modules, arcfox, BrandConfig.LYNKCO);
        main.edit()
                .putString("lynkKeyAddress", "11:22:33:44:55:77")
                .putInt("lynkKeyWidgetId", 503)
                .putBoolean(LynkKeyAutomation.NEAR_QUICK_NOTICE, true)
                .putBoolean(LynkKeyAutomation.NOTICE_DISMISSED, true)
                .putBoolean("lynkKeyMonitoringEnabled", true)
                .apply();

        // 4. Switch LYNKCO -> BYD: BYD nearQuickNotice=true restored, monitoring remains paused
        BrandProfileStore.switchBrand(main, lynkPlans, genericPlans, modules, BrandConfig.LYNKCO, byd);
        assertEquals("BYD_BLE_KEY", main.getString(GenericKeyAutomation.KEY_NAME, ""));
        assertTrue(main.getBoolean(GenericKeyAutomation.KEY_NEAR_QUICK_NOTICE, false));
        assertTrue(main.getBoolean(GenericKeyAutomation.KEY_NOTICE_DISMISSED, false));
        assertFalse(main.getBoolean(GenericKeyAutomation.KEY_UNLOCK, true));
        assertFalse(main.contains(GenericKeyAutomation.KEY_MONITORING));
        assertFalse(main.contains("lynkKeyMonitoringEnabled"));

        // 5. Switch BYD -> LYNKCO: Lynk nearQuickNotice=true restored
        BrandProfileStore.switchBrand(main, lynkPlans, genericPlans, modules, byd, BrandConfig.LYNKCO);
        assertTrue(main.getBoolean(LynkKeyAutomation.NEAR_QUICK_NOTICE, false));
        assertTrue(main.getBoolean(LynkKeyAutomation.NOTICE_DISMISSED, false));
        assertFalse(main.contains("lynkKeyMonitoringEnabled"));
    }

    private static BrandPack findPack(Path packsDir, String prefix) throws Exception {
        try (var stream = java.nio.file.Files.list(packsDir)) {
            Path match = stream
                    .filter(path -> path.getFileName().toString().startsWith(prefix)
                            && path.getFileName().toString().endsWith(".brandpack"))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("Missing brandpack for " + prefix));
            return BrandPackStore.verified(java.nio.file.Files.readAllBytes(match));
        }
    }

    @Test
    public void unavailableGuidanceExplainsForegroundLaunchReadOnlyAndIncompleteWidgetsWhileHidingTwoWheel() throws Exception {
        Path dir = locateBrandPacksDir();

        // Supported / built-in dedicated brands do not show unavailable card
        assertFalse(GenericKeyEligibility.unavailableGuidance(
                BrandConfig.GALAXY, false, false, "").shouldShowCard());
        assertFalse(GenericKeyEligibility.unavailableGuidance(
                BrandConfig.LYNKCO, false, false, "").shouldShowCard());
        BrandConfig changanV2 = loadPackConfig(dir, "changan-v2.brandpack");
        assertFalse(GenericKeyEligibility.unavailableGuidance(
                changanV2, false, true, "UNI-V 蓝牙钥匙").shouldShowCard());

        // Upgrading Changan v2 -> Changan v3 (foregroundLaunch) explains why background key stopped and reassures saved config is preserved
        BrandConfig changanV3 = loadPackConfig(dir, "changan-v3.brandpack");
        GenericKeyEligibility.UnavailableGuidance v3WithSaved = GenericKeyEligibility.unavailableGuidance(
                changanV3, false, true, "UNI-V 蓝牙钥匙");
        assertTrue(v3WithSaved.shouldShowCard());
        assertEquals(GenericKeyEligibility.UnavailableReason.FOREGROUND_LAUNCH_REQUIRED, v3WithSaved.reason());
        assertTrue(v3WithSaved.stateLabel().contains("需前台执行"));
        assertTrue(v3WithSaved.detail().contains("已保留原无感钥匙配置（UNI-V 蓝牙钥匙），未丢失"));
        assertTrue(v3WithSaved.detail().contains("长安引力域"));
        assertEquals("打开长安引力域 App", v3WithSaved.actionLabel());

        // Fresh foregroundLaunch brand without saved profile (e.g. K83F first-time check) explains cleanly without saved-profile prefix
        GenericKeyEligibility.UnavailableGuidance v3Fresh = GenericKeyEligibility.unavailableGuidance(
                changanV3, false, false, "");
        assertTrue(v3Fresh.shouldShowCard());
        assertFalse(v3Fresh.detail().contains("已保留原无感钥匙配置"));
        assertTrue(v3Fresh.detail().contains("息屏锁屏下无法通过小组件静默自动解闭锁"));

        // Unselected brand on onboarding stays hidden
        assertFalse(GenericKeyEligibility.unavailableGuidance(
                changanV3, true, false, "").shouldShowCard());

        // Upgrading Changan v3 -> Changan v4 (foregroundLaunch=false) restores background Bluetooth key eligibility
        BrandConfig changanV4 = loadPackConfig(dir, "changan-v4.brandpack");
        assertFalse(GenericKeyEligibility.unavailableGuidance(
                changanV4, false, true, "UNI-V 蓝牙钥匙").shouldShowCard());

        // Read-only legacy pack explains read-only widget limitation
        BrandConfig deepalReadOnly = loadPackConfig(dir, "deepal.brandpack");
        GenericKeyEligibility.UnavailableGuidance readOnlyGuidance = GenericKeyEligibility.unavailableGuidance(
                deepalReadOnly, false, false, "");
        assertTrue(readOnlyGuidance.shouldShowCard());
        assertEquals(GenericKeyEligibility.UnavailableReason.READ_ONLY_WIDGET, readOnlyGuidance.reason());
        assertTrue(readOnlyGuidance.stateLabel().contains("仅读车况"));

        // Widget lacking bidirectional lock/unlock (Forthing v1) explains missing bidirectional lock controls
        BrandConfig forthing = loadPackConfig(dir, "forthing-v1.brandpack");
        GenericKeyEligibility.UnavailableGuidance singleDirGuidance = GenericKeyEligibility.unavailableGuidance(
                forthing, false, false, "");
        assertTrue(singleDirGuidance.shouldShowCard());
        assertEquals(GenericKeyEligibility.UnavailableReason.MISSING_BIDIRECTIONAL_LOCK, singleDirGuidance.reason());
        assertTrue(singleDirGuidance.stateLabel().contains("缺少双向车锁"));
    }

    private static Path locateBrandPacksDir() {
        Path cwd = Path.of("").toAbsolutePath();
        for (Path cursor = cwd; cursor != null; cursor = cursor.getParent()) {
            Path candidate = cursor.resolve("brand-packs");
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new IllegalStateException("Could not locate brand-packs directory from " + cwd);
    }

    private static final class InMemoryPreferences {
        private final Map<String, Object> data = new HashMap<>();

        SharedPreferences asSharedPreferences() {
            return (SharedPreferences) Proxy.newProxyInstance(
                    InMemoryPreferences.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "contains" -> data.containsKey(args[0]);
                        case "getAll" -> Map.copyOf(data);
                        case "getString" -> {
                            Object val = data.get(args[0]);
                            yield val instanceof String s ? s : args[1];
                        }
                        case "getBoolean" -> {
                            Object val = data.get(args[0]);
                            yield val instanceof Boolean b ? b : args[1];
                        }
                        case "getInt" -> {
                            Object val = data.get(args[0]);
                            yield val instanceof Integer i ? i : args[1];
                        }
                        case "getLong" -> {
                            Object val = data.get(args[0]);
                            yield val instanceof Long l ? l : args[1];
                        }
                        case "getFloat" -> {
                            Object val = data.get(args[0]);
                            yield val instanceof Float f ? f : args[1];
                        }
                        case "getStringSet" -> {
                            Object val = data.get(args[0]);
                            yield val instanceof Set<?> s ? s : args[1];
                        }
                        case "edit" -> createEditor();
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }

        private SharedPreferences.Editor createEditor() {
            Map<String, Object> staged = new HashMap<>();
            boolean[] clearAll = {false};
            return (SharedPreferences.Editor) Proxy.newProxyInstance(
                    InMemoryPreferences.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.Editor.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "putString", "putBoolean", "putInt", "putLong", "putFloat", "putStringSet" -> {
                            staged.put((String) args[0], args[1]);
                            yield proxy;
                        }
                        case "remove" -> {
                            staged.put((String) args[0], null);
                            yield proxy;
                        }
                        case "clear" -> {
                            clearAll[0] = true;
                            staged.clear();
                            yield proxy;
                        }
                        case "apply", "commit" -> {
                            if (clearAll[0]) data.clear();
                            staged.forEach((k, v) -> {
                                if (v == null) data.remove(k);
                                else data.put(k, v);
                            });
                            yield Boolean.TRUE;
                        }
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }
}
