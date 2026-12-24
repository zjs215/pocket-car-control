package com.otrong.carcontrol.phone;

import android.appwidget.AppWidgetManager;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Comprehensive PR 1 foundation regression suite for multi-vehicle archive store, seamless v1
 * migration, two-wheeler ({@code vehicle_type=two_wheel}) schema & UI protection, mixed-fleet
 * cockpit capsule bar, and 3-tier {@link VehicleIdentityAnchor} anti-crossover protection.
 */
public final class MultiVehicleAndTwoWheelFoundationTest {

    private static final String VALID_CERT_SHA =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String PACK_SHA_A =
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String PACK_SHA_B =
            "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

    @Test
    public void v1SeamlessMigrationPreservesRollbackKeysAndIsolatesPerVehicleAssets() throws Exception {
        InMemoryPrefs mainMap = new InMemoryPrefs();
        InMemoryPrefs lynkPlanMap = new InMemoryPrefs();
        InMemoryPrefs genericPlanMap = new InMemoryPrefs();
        SharedPreferences prefs = mainMap.asSharedPreferences();
        SharedPreferences lynkPlanPrefs = lynkPlanMap.asSharedPreferences();
        SharedPreferences genericPlanPrefs = genericPlanMap.asSharedPreferences();

        Path imgDir = Files.createTempDirectory("multi_veh_img_migrate");
        CustomCarImageStore imageStore = new CustomCarImageStore(imgDir.toFile());
        byte[] legacyGalaxyPng = new byte[]{(byte) 0x89, 'P', 'N', 'G', 1, 3, 5, 7, 9};
        imageStore.saveCustomPngBytes("GALAXY", legacyGalaxyPng);

        // 1. Seed legacy Brand B (LYNKCO) into brandProfile.v1.LYNKCO via BrandProfileStore, then switch to live Brand A (GALAXY).
        ModuleSettings modules = new ModuleSettings(prefs);
        modules.selectBrand(BrandConfig.LYNKCO, false);
        String lynkCards = "[{\"id\":202,\"bindings\":[{\"slot\":\"fr_unlock\",\"fingerprint\":\"fp_lynk\","
                + "\"action\":\"lynk_unlock\",\"lockState\":\"\",\"category\":\"车锁\",\"description\":\"车锁\",\"direction\":\"\"}]}]";
        prefs.edit()
                .putString(BrandConfig.LYNKCO.cardsKey, lynkCards)
                .putString("vehicleName", "领克08")
                .putString("lynkKeyAddress", "11:22:33:44:55:66")
                .putInt("lynkKeyWidgetId", 202)
                .apply();
        lynkPlanPrefs.edit().putInt("galaxyUnlock.defaultDbm", -70).apply();

        BrandProfileStore.switchBrand(prefs, lynkPlanPrefs, genericPlanPrefs, modules, BrandConfig.LYNKCO, BrandConfig.GALAXY);

        // Configure live Brand A (GALAXY) armed on widget 101 + dial config + wear cache + corrupted v1 orphan key.
        String galaxyCards = "[{\"id\":101,\"bindings\":[{\"slot\":\"wgFun1Container\",\"fingerprint\":\"fp_lock\","
                + "\"action\":\"lock\",\"lockState\":\"locked\"}]}]";
        WearDialConfig dialConfig = new WearDialConfig(prefs);
        dialConfig.save("GALAXY", WearDialConfig.TextScale.LARGE, new WearDialConfig.BrandProfile(
                WearDialConfig.CarMode.CUSTOM,
                WearDialConfig.HeroMetric.ELEC_PCT,
                true, true, false,
                List.of("lock", "find"), Set.of(), Map.of("find", "闪灯")));

        JSONObject legacyWearCache = new JSONObject()
                .put("vehicle", new VehicleStatus(510, 510, null, 84, null, "已上锁", 1_735_000_000_000L, "09:30").json())
                .put("mapped", new JSONArray().put("lock").put("find"));
        prefs.edit()
                .putString(BrandConfig.GALAXY.cardsKey, galaxyCards)
                .putInt("armedCardId", 101)
                .putString("armedBrand", "GALAXY")
                .putString("armedCardSignature", "galaxy_prov:px_aaaa1111")
                .putString("vehicleName", "银河E5")
                .putString("galaxyProximity.device", "AA:BB:CC:DD:EE:01")
                .putInt("galaxyProximity.card", 101)
                .putString("wear.lastVehicle.v1.GALAXY.101", legacyWearCache.toString())
                .putString("brandProfile.v1.CORRUPTED_JSON", "{not-valid-json")
                .apply();

        String rawV1LynkBefore = prefs.getString("brandProfile.v1.LYNKCO", "");
        assertFalse(rawV1LynkBefore.isEmpty());

        // 2. Run first-launch migration.
        VehicleProfileStore store = new VehicleProfileStore(prefs, lynkPlanPrefs, genericPlanPrefs);
        long nowMs = 1_735_100_000_000L;
        VehicleProfileStore.MigrationResult firstRun =
                store.migrateFromV1IfNeeded(BrandConfig.options(), imageStore, nowMs);

        assertTrue(firstRun.ranMigration());
        assertEquals(2, firstRun.migratedCount());
        assertEquals("veh_galaxy", firstRun.activeVehicleId());
        assertEquals("veh_galaxy", store.activeVehicleId());

        List<VehicleProfile> migrated = store.listVehicles();
        assertEquals(2, migrated.size());

        VehicleProfile galaxyVeh = store.getVehicle("veh_galaxy");
        assertNotNull(galaxyVeh);
        assertEquals("GALAXY", galaxyVeh.brandId());
        assertEquals(VehicleType.CAR, galaxyVeh.vehicleType());
        assertEquals("银河E5", galaxyVeh.displayName());
        assertEquals(101, galaxyVeh.appWidgetId());
        assertTrue(galaxyVeh.armed());
        assertTrue(galaxyVeh.primaryDefault());
        assertEquals("galaxy_prov:px_aaaa1111", galaxyVeh.armedCardSignature());

        VehicleProfile lynkVeh = store.getVehicle("veh_lynkco");
        assertNotNull(lynkVeh);
        assertEquals("LYNKCO", lynkVeh.brandId());
        assertEquals(VehicleType.CAR, lynkVeh.vehicleType());
        assertEquals("领克08", lynkVeh.displayName());
        assertEquals(202, lynkVeh.appWidgetId());
        assertFalse(lynkVeh.armed());
        assertFalse(lynkVeh.primaryDefault());

        // Per-vehicle asset isolation: custom image, dial config, and telemetry cache migrated to veh_galaxy.
        assertTrue(imageStore.hasCustomImage("veh_galaxy"));
        assertArrayEquals(legacyGalaxyPng, imageStore.readCustomPngBytesForVehicle("veh_galaxy", "GALAXY"));
        WearDialConfig.Snapshot galaxyVehDial = dialConfig.loadForVehicle("veh_galaxy", "GALAXY");
        assertEquals(WearDialConfig.CarMode.CUSTOM, galaxyVehDial.brandProfile().carMode());
        assertEquals("闪灯", galaxyVehDial.brandProfile().customLabels().get("find"));
        VehicleStatus cachedGalaxy = store.readCachedVehicleStatus("veh_galaxy");
        assertEquals(Integer.valueOf(84), cachedGalaxy.electricPercent());
        assertEquals("已上锁", cachedGalaxy.motion());

        // Rollback guarantee: original brandProfile.v1.LYNKCO and live keys untouched!
        assertEquals(rawV1LynkBefore, prefs.getString("brandProfile.v1.LYNKCO", ""));
        assertEquals(galaxyCards, prefs.getString(BrandConfig.GALAXY.cardsKey, ""));

        // 3. Idempotency: second call does not re-run or overwrite user rename.
        store.renameVehicle("veh_galaxy", "我的主驾E5", nowMs + 1_000L);
        VehicleProfileStore.MigrationResult secondRun =
                store.migrateFromV1IfNeeded(BrandConfig.options(), imageStore, nowMs + 2_000L);
        assertFalse(secondRun.ranMigration());
        assertEquals(0, secondRun.migratedCount());
        assertEquals("我的主驾E5", store.getVehicle("veh_galaxy").displayName());

        // 4. Backup sanitizer strips local widget IDs and armed authorization from vehicleProfile.v2.*
        String sanitizedJson = VehicleProfileStore.sanitizeVehicleSnapshotForBackup(
                prefs.getString(VehicleProfileStore.profileKey("veh_galaxy"), ""));
        VehicleProfile fromBackup = VehicleProfile.fromJson(new JSONObject(sanitizedJson).getJSONObject("meta"));
        assertFalse(fromBackup.armed());
        assertEquals(AppWidgetManager.INVALID_APPWIDGET_ID, fromBackup.appWidgetId());
        assertEquals("", fromBackup.armedCardSignature());
        assertEquals("我的主驾E5", fromBackup.displayName());
    }

    @Test
    public void multiVehicleSwitchPreservesArmedWithoutDisarmingAndAutoRestoresOrRejectsTamperedPack() throws Exception {
        InMemoryPrefs mainMap = new InMemoryPrefs();
        SharedPreferences prefs = mainMap.asSharedPreferences();
        BrandPack ninebotPackV1 = BrandPack.parse(syntheticNinebotRules(false), PACK_SHA_A);
        BrandConfig ninebot = new BrandConfig(ninebotPackV1);

        ModuleSettings modules = new ModuleSettings(prefs);
        modules.setExternalBrands(List.of(ninebot));
        modules.selectBrand(BrandConfig.GALAXY, false);

        VehicleProfileStore store = new VehicleProfileStore(prefs);
        long t0 = 1_735_200_000_000L;

        // 1. Bind & arm Vehicle 1: GALAXY #1 ("银河L7", widget 101)
        prefs.edit()
                .putString(BrandConfig.GALAXY.cardsKey, "[{\"id\":101,\"bindings\":[]}]")
                .putString("vehicleName", "银河L7")
                .putInt("armedCardId", 101)
                .putString("armedBrand", "GALAXY")
                .putString("armedCardSignature", "galaxy:px_1111aaaa")
                .apply();
        store.migrateFromV1IfNeeded(List.of(BrandConfig.GALAXY, ninebot), null, t0);
        store.updateActiveAuthorization(
                BrandConfig.GALAXY, 101, true, "galaxy:px_1111aaaa",
                VehicleIdentityAnchor.capture("银河L7", "px_1111aaaa", true), t0);

        // 2. Add & switch to Vehicle 2: Two-wheel NINEBOT ("九号F90M", widget 301) -> GALAXY #1 MUST NOT DISARM!
        VehicleProfile ninebotVeh = store.createVehicle(ninebot, "九号F90M", 301, false, t0 + 100L);
        assertEquals(VehicleType.TWO_WHEEL, ninebotVeh.vehicleType());
        VehicleProfileStore.SwitchVehicleResult toNinebot = store.switchVehicle(
                ninebotVeh.vehicleId(), modules, BrandConfig.GALAXY, ninebot, true, "", t0 + 200L);
        assertFalse(toNinebot.restoredArmed());
        assertTrue("Outgoing vehicle must stay armed in archive (切车不撤防)",
                store.getVehicle("veh_galaxy").armed());
        assertEquals(AppWidgetManager.INVALID_APPWIDGET_ID,
                prefs.getInt("armedCardId", AppWidgetManager.INVALID_APPWIDGET_ID));

        // Bind & arm NINEBOT on widget 301 with signed pack SHA_A
        prefs.edit()
                .putString(ninebot.cardsKey, "[{\"id\":301,\"bindings\":[]}]")
                .putInt("armedCardId", 301)
                .putString("armedBrand", ninebot.id)
                .putInt("armedPackVersion", ninebotPackV1.version())
                .putString("armedPackSha256", PACK_SHA_A)
                .putString("armedCardSignature", "ninebot:px_9999eeee")
                .apply();
        store.updateActiveAuthorization(
                ninebot, 301, true, "ninebot:px_9999eeee",
                VehicleIdentityAnchor.capture("九号F90M", "px_9999eeee", false), t0 + 300L);

        // 3. Add a 2nd same-brand GALAXY vehicle ("星愿代步", widget 102, unarmed) and switch to it
        VehicleProfile galaxy2 = store.createVehicle(BrandConfig.GALAXY, "星愿代步", 102, false, t0 + 400L);
        prefs.edit().putString(BrandConfig.GALAXY.cardsKey,
                "[{\"id\":101,\"bindings\":[]},{\"id\":102,\"bindings\":[]}]").apply();
        VehicleProfileStore.SwitchVehicleResult toGalaxy2 = store.switchVehicle(
                galaxy2.vehicleId(), modules, ninebot, BrandConfig.GALAXY, true, "", t0 + 500L);
        assertFalse(toGalaxy2.restoredArmed());
        assertEquals("星愿代步", prefs.getString("vehicleName", ""));
        assertEquals(AppWidgetManager.INVALID_APPWIDGET_ID,
                prefs.getInt("armedCardId", AppWidgetManager.INVALID_APPWIDGET_ID));
        // Card 102 is promoted to primary position in galaxyCards without losing card 101!
        JSONArray mergedCardsFor2 = new JSONArray(prefs.getString(BrandConfig.GALAXY.cardsKey, "[]"));
        assertEquals(2, mergedCardsFor2.length());
        assertEquals(102, mergedCardsFor2.getJSONObject(0).getInt("id"));
        assertEquals(101, mergedCardsFor2.getJSONObject(1).getInt("id"));

        // Both GALAXY #1 and NINEBOT remain armed in their isolated VehicleProfile records!
        assertTrue(store.getVehicle("veh_galaxy").armed());
        assertTrue(store.getVehicle(ninebotVeh.vehicleId()).armed());
        assertFalse(store.getVehicle(galaxy2.vehicleId()).armed());

        // 4. Switch back to GALAXY #1 -> automatically restores Armed on widget 101!
        VehicleProfileStore.SwitchVehicleResult backToGalaxy1 = store.switchVehicle(
                "veh_galaxy", modules, BrandConfig.GALAXY, BrandConfig.GALAXY, true, "galaxy:px_1111aaaa", t0 + 600L);
        assertTrue("Switching back to valid armed vehicle must auto-restore Armed", backToGalaxy1.restoredArmed());
        assertEquals(101, prefs.getInt("armedCardId", -1));
        assertEquals("GALAXY", prefs.getString("armedBrand", ""));
        assertEquals("银河L7", prefs.getString("vehicleName", ""));
        JSONArray mergedCardsFor1 = new JSONArray(prefs.getString(BrandConfig.GALAXY.cardsKey, "[]"));
        assertEquals(101, mergedCardsFor1.getJSONObject(0).getInt("id"));

        // 5. Switch back to NINEBOT with matching signed pack SHA_A -> auto-restores Armed!
        VehicleProfileStore.SwitchVehicleResult backToNinebotOk = store.switchVehicle(
                ninebotVeh.vehicleId(), modules, BrandConfig.GALAXY, ninebot, true, "ninebot:px_9999eeee", t0 + 700L);
        assertTrue(backToNinebotOk.restoredArmed());
        assertEquals(301, prefs.getInt("armedCardId", -1));
        assertEquals(PACK_SHA_A, prefs.getString("armedPackSha256", ""));

        // 6. Security gate: if NINEBOT's .brandpack SHA-256 changes (PACK_SHA_B) or card signature mismatches, refuse auto-restore!
        BrandConfig ninebotTampered = new BrandConfig(BrandPack.parse(syntheticNinebotRules(false), PACK_SHA_B));
        store.switchVehicle("veh_galaxy", modules, ninebot, BrandConfig.GALAXY, true, "", t0 + 800L);
        VehicleProfileStore.SwitchVehicleResult backToTampered = store.switchVehicle(
                ninebotVeh.vehicleId(), modules, BrandConfig.GALAXY, ninebotTampered, true, "ninebot:px_9999eeee", t0 + 900L);
        assertFalse("Tampered or updated brandpack digest must NOT auto-restore Armed", backToTampered.restoredArmed());
        assertEquals(AppWidgetManager.INVALID_APPWIDGET_ID,
                prefs.getInt("armedCardId", AppWidgetManager.INVALID_APPWIDGET_ID));

        // 7. Per-vehicle custom image & dial config isolation across same-brand vehicles (GALAXY #1 vs GALAXY #2)
        Path imgDir = Files.createTempDirectory("same_brand_img_iso");
        CustomCarImageStore imgStore = new CustomCarImageStore(imgDir.toFile());
        byte[] png1 = new byte[]{(byte) 0x89, 'P', 'N', 'G', 10, 20, 30};
        byte[] png2 = new byte[]{(byte) 0x89, 'P', 'N', 'G', 40, 50, 60, 70};
        CarImage.Packaged pkg1 = imgStore.saveCustomPngBytes("veh_galaxy", png1);
        CarImage.Packaged pkg2 = imgStore.saveCustomPngBytes(galaxy2.vehicleId(), png2);
        assertNotEquals(pkg1.hash(), pkg2.hash());
        assertArrayEquals(png1, imgStore.readCustomPngBytesForVehicle("veh_galaxy", "GALAXY"));
        assertArrayEquals(png2, imgStore.readCustomPngBytesForVehicle(galaxy2.vehicleId(), "GALAXY"));
        assertEquals(pkg2.hash(),
                imgStore.packagedByHashForVehicle(galaxy2.vehicleId(), "GALAXY", WearDialConfig.CarMode.CUSTOM, pkg2.hash()).hash());

        WearDialConfig dial = new WearDialConfig(prefs);
        dial.saveForVehicle("veh_galaxy", "GALAXY", WearDialConfig.TextScale.MEDIUM,
                new WearDialConfig.BrandProfile(WearDialConfig.CarMode.CUSTOM, WearDialConfig.HeroMetric.AUTO,
                        true, true, false, List.of("lock"), Set.of(), Map.of("lock", "主锁")), false);
        dial.saveForVehicle(galaxy2.vehicleId(), "GALAXY", WearDialConfig.TextScale.MEDIUM,
                new WearDialConfig.BrandProfile(WearDialConfig.CarMode.OFF, WearDialConfig.HeroMetric.ELEC_PCT,
                        false, true, true, List.of("find"), Set.of(), Map.of("find", "找星愿")), false);
        assertEquals("主锁", dial.loadForVehicle("veh_galaxy", "GALAXY").brandProfile().customLabels().get("lock"));
        assertEquals("找星愿", dial.loadForVehicle(galaxy2.vehicleId(), "GALAXY").brandProfile().customLabels().get("find"));
    }

    @Test
    public void vehicleTypeSchemaAndCatalogBackwardForwardCompatibilityAndVersionGating() throws Exception {
        // 1. Missing vehicle_type defaults to CAR in both BrandPack and BrandCatalog
        JSONObject fourWheelRules = syntheticFourWheelRules();
        assertFalse(fourWheelRules.has("vehicle_type"));
        BrandPack fourWheelPack = BrandPack.parse(fourWheelRules, PACK_SHA_A);
        assertEquals(VehicleType.CAR, fourWheelPack.vehicleType());
        assertFalse(fourWheelPack.isTwoWheel());

        // 2. Explicit two_wheel parses cleanly (both Ninebot & Yadea rules, including foregroundLaunch & aliases)
        BrandPack ninebotPack = BrandPack.parse(syntheticNinebotRules(true), PACK_SHA_A);
        assertEquals(VehicleType.TWO_WHEEL, ninebotPack.vehicleType());
        assertTrue(ninebotPack.isTwoWheel());
        assertTrue(ninebotPack.controls().foregroundLaunch());
        assertTrue(ninebotPack.controls().actionLabels().containsKey(CarAction.TRUNK));
        assertTrue(ninebotPack.controls().actionLabels().containsKey(CarAction.ENGINE));

        BrandPack yadeaPack = BrandPack.parse(syntheticYadeaRules(), PACK_SHA_B);
        assertEquals(VehicleType.TWO_WHEEL, yadeaPack.vehicleType());
        assertTrue(yadeaPack.isTwoWheel());

        // 3. Schema 1 rejects vehicle_type; invalid vehicle_type token rejected
        JSONObject schema1WithType = syntheticFourWheelRules();
        schema1WithType.put("schema", 1);
        schema1WithType.remove("minPhoneVersionCode");
        schema1WithType.remove("officialVersionName");
        schema1WithType.remove("icon");
        schema1WithType.remove("changeNotes");
        schema1WithType.put("vehicle_type", "two_wheel");
        assertThrows(JSONException.class, () -> BrandPack.parse(schema1WithType));

        JSONObject badType = syntheticFourWheelRules();
        badType.put("vehicle_type", "hovercraft");
        assertThrows(JSONException.class, () -> BrandPack.parse(badType));

        // 4. BrandCatalog mixed car + two_wheel parsing, verifyCatalogMatch, and minPhoneVersionCode upgrade gating
        JSONObject catalogRoot = new JSONObject().put("schema", 1);
        JSONArray brands = new JSONArray()
                .put(new JSONObject()
                        .put("id", "demo4w")
                        .put("name", "四轮示例")
                        .put("version", 1)
                        .put("minPhoneVersionCode", 200)
                        .put("officialVersionName", "1.0.0")
                        .put("officialVersion", 100L)
                        .put("package", "demo4w/v1/demo4w.brandpack")
                        .put("icon", "demo4w/v1/icon.webp")
                        .put("features", new JSONArray().put("车况").put("车锁"))
                        .put("status", "可用")
                        .put("androidPackage", "com.example.car"))
                .put(new JSONObject()
                        .put("id", "ninebot")
                        .put("name", "九号出行")
                        .put("vehicle_type", "two_wheel")
                        .put("version", 1)
                        .put("minPhoneVersionCode", 218)
                        .put("officialVersionName", "6.10.14")
                        .put("officialVersion", 610144568L)
                        .put("package", "ninebot/v1/ninebot.brandpack")
                        .put("icon", "ninebot/v1/icon.webp")
                        .put("features", new JSONArray().put("车况").put("开座桶").put("寻车"))
                        .put("status", "试用")
                        .put("trial", true)
                        .put("foregroundLaunch", true)
                        .put("androidPackage", "cn.ninebot.ninebot"));
        catalogRoot.put("brands", brands);

        List<BrandCatalog.Entry> entries = BrandCatalog.parse(catalogRoot.toString().getBytes(StandardCharsets.UTF_8));
        assertEquals(2, entries.size());
        BrandCatalog.Entry carEntry = entries.get(0);
        BrandCatalog.Entry twoWheelEntry = entries.get(1);
        assertEquals(VehicleType.CAR, carEntry.vehicleType());
        assertFalse(carEntry.isTwoWheel());
        assertEquals(VehicleType.TWO_WHEEL, twoWheelEntry.vehicleType());
        assertTrue(twoWheelEntry.isTwoWheel());
        assertTrue(twoWheelEntry.trial());
        assertTrue(twoWheelEntry.foregroundLaunch());

        // Category tab bar visibility: hidden when only 4-wheel entries exist, visible when any two_wheel exists
        assertFalse(BrandCenterUi.shouldShowCategoryFilterBar(List.of(carEntry), List.of()));
        assertTrue(BrandCenterUi.shouldShowCategoryFilterBar(entries, List.of()));
        assertTrue(BrandCenterUi.CategoryTab.TWO_WHEEL.matches(VehicleType.TWO_WHEEL));
        assertFalse(BrandCenterUi.CategoryTab.TWO_WHEEL.matches(VehicleType.CAR));

        // verifyCatalogMatch enforces vehicle_type consistency between catalog.json and signed .brandpack
        BrandResourceCenter.verifyCatalogMatch(twoWheelEntry, ninebotPack);
        BrandCatalog.Entry spoofedCarEntry = new BrandCatalog.Entry(
                twoWheelEntry.id(), twoWheelEntry.name(), twoWheelEntry.version(),
                twoWheelEntry.minPhoneVersionCode(), twoWheelEntry.officialVersionName(),
                twoWheelEntry.officialVersion(), twoWheelEntry.packagePath(), twoWheelEntry.iconPath(),
                twoWheelEntry.features(), twoWheelEntry.status(), twoWheelEntry.androidPackage(),
                VehicleType.CAR, true, true);
        IOException typeMismatch = assertThrows(IOException.class,
                () -> BrandResourceCenter.verifyCatalogMatch(spoofedCarEntry, ninebotPack));
        assertTrue(typeMismatch.getMessage().contains("品类"));

        // Older phone version (< minPhoneVersionCode) gets UPGRADE_PHONE & explicit two-wheel upgrade prompt
        BrandResourceCenter.OnlineCardPlan oldPhonePlan = BrandResourceCenter.resolveOnlineCard(
                twoWheelEntry, 217, null, false, false, null);
        assertEquals(BrandResourceCenter.OnlineActionKind.UPGRADE_PHONE, oldPhonePlan.primary());
        String upgradeCopy = BrandResourceCenter.incompatibleUpgradePrompt(twoWheelEntry);
        assertTrue(upgradeCopy.contains("请升级至新版口袋车控后添加两轮电动车"));
    }

    @Test
    public void twoWheelActionWhitelistUiFilteringAndZeroFake50PercentBatteryProtection() throws Exception {
        // 1. Schema validation: two_wheel strictly rejects 4-wheel controls and fuel fields
        for (String forbiddenAction : List.of(
                "climate", "climate_toggle", "window_vent", "window_open", "window_toggle",
                "heat", "cool", "purify", "defrost", "sunroof", "sentry", "charge_port", "li_frunk")) {
            JSONObject illegalTwoWheel = syntheticNinebotRules(false);
            illegalTwoWheel.getJSONObject("controls").getJSONArray("actions").put(
                    new JSONObject()
                            .put("id", forbiddenAction)
                            .put("label", "违规四轮动作")
                            .put("tap", new JSONArray().put("ic_forbidden_" + forbiddenAction)));
            assertThrows("two_wheel must reject 4-wheel action: " + forbiddenAction,
                    JSONException.class, () -> BrandPack.parse(illegalTwoWheel));
        }

        JSONObject illegalFuel = syntheticNinebotRules(false);
        illegalFuel.getJSONObject("fields").put("fuel", "tv_fuel_km");
        assertThrows(JSONException.class, () -> BrandPack.parse(illegalFuel));

        // 4-wheel car rejects two-wheel-only aliases ("seat_open", "power_on")
        assertNull(CarAction.fromBrandPackActionId("seat_open", VehicleType.CAR));
        assertNull(CarAction.fromBrandPackActionId("power_on", VehicleType.CAR));
        assertEquals(CarAction.TRUNK, CarAction.fromBrandPackActionId("seat_open", VehicleType.TWO_WHEEL));
        assertEquals(CarAction.ENGINE, CarAction.fromBrandPackActionId("power_on", VehicleType.TWO_WHEEL));

        // 2. Two-wheel BrandConfig disables GenericKeyEligibility 4-wheel BLE key prompt
        BrandPack ninebotPack = BrandPack.parse(syntheticNinebotRules(false), PACK_SHA_A);
        BrandConfig ninebotConfig = new BrandConfig(ninebotPack);
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(ninebotConfig));
        List<String> derivedFeatures = BrandResourceCenter.deriveFeatures(ninebotPack);
        assertTrue(derivedFeatures.contains("开座桶"));
        assertTrue(derivedFeatures.contains("电驱启停"));
        assertFalse(derivedFeatures.contains("后备箱"));
        assertFalse(derivedFeatures.contains("发动机"));

        // 3. Zero fake 50% battery SOC from Android ProgressBar default when text battery/range are placeholders!
        long now = 1_735_300_000_000L;
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        Map<String, String> emptyTextFields = Map.of(
                "tv_device_name", "九号F90M",
                "tv_battery", "--",
                "tv_range", "--",
                "tv_lock_state", "已设防");
        VehicleStatus emptyTwoWheelRead = ninebotPack.read(
                key -> emptyTextFields.getOrDefault(key, ""),
                key -> !"ll_login".equals(key) && !"ll_no_device".equals(key),
                bars -> 50, // Android ProgressBar default xml progress=50!
                now,
                zone,
                true);
        assertNull("Must NEVER adopt fake 50% ProgressBar fallback when battery/range texts are placeholders",
                emptyTwoWheelRead.electricPercent());

        // Real telemetry parses accurately without fuel
        Map<String, String> realTextFields = Map.of(
                "tv_device_name", "九号F90M",
                "tv_battery", "78%",
                "tv_range", "64km",
                "tv_lock_state", "已上锁");
        VehicleStatus validTwoWheelRead = ninebotPack.read(
                key -> realTextFields.getOrDefault(key, ""),
                key -> !"ll_login".equals(key) && !"ll_no_device".equals(key),
                bars -> 50,
                now,
                zone,
                true);
        assertEquals(Integer.valueOf(78), validTwoWheelRead.electricPercent());
        assertEquals(Integer.valueOf(64), validTwoWheelRead.electricKm());
        assertNull(validTwoWheelRead.fuelKm());
        assertNull(validTwoWheelRead.fuelPercent());

        // 4. PhoneCockpitCard, WearDialConfig & QuickTiles strip 4-wheel controls/fuel & rewrite labels + zero fake 50% bar
        Map<CarAction, BrandAdapter.Control> mixedControls = new LinkedHashMap<>();
        mixedControls.put(CarAction.LOCK, readyControl(301, "s1", "上锁", ControlDirection.LOCK));
        mixedControls.put(CarAction.UNLOCK, readyControl(301, "s2", "解锁", null));
        mixedControls.put(CarAction.ENGINE, readyControl(301, "s3", "发动机", ControlDirection.OPEN));
        mixedControls.put(CarAction.TRUNK, readyControl(301, "s4", "后备箱", null));
        mixedControls.put(CarAction.FIND, readyControl(301, "s5", "寻车", null));
        // Polluted 4-wheel controls that must NEVER appear on two_wheel UI:
        mixedControls.put(CarAction.CLIMATE, readyControl(301, "s6", "空调", ControlDirection.OPEN));
        mixedControls.put(CarAction.WINDOW_OPEN, readyControl(301, "s7", "车窗", ControlDirection.OPEN));
        mixedControls.put(CarAction.SENTRY, readyControl(301, "s8", "哨兵", ControlDirection.OPEN));

        // Case A: Only lock status known, battery & range both missing -> Hero shows "—", zero energy bars (no fake 50%!)
        VehicleStatus statusOnlyNoSoc = new VehicleStatus(null, null, 450, null, 50, "已上锁", now, "10:15");
        PhoneCockpitCard.Model noSocModel = PhoneCockpitCard.compileModel(
                ninebotConfig, "九号F90M", "九号F90M", statusOnlyNoSoc,
                WearDialConfig.Snapshot.DEFAULT, mixedControls, true, false, true);
        assertEquals(VehicleType.TWO_WHEEL, noSocModel.vehicleType());
        assertEquals("—", noSocModel.heroNumber());
        assertEquals("", noSocModel.heroUnit());
        assertEquals("电量 / 续航", noSocModel.heroCaption());
        assertTrue("Two-wheel missing SOC must NOT render fake 50% or fuel bars", noSocModel.energyBars().isEmpty());

        List<String> tileLabels = noSocModel.tiles().stream().map(PhoneCockpitCard.TileModel::label).toList();
        assertFalse(tileLabels.contains("空调"));
        assertFalse(tileLabels.contains("车窗"));
        assertFalse(tileLabels.contains("哨兵"));
        assertFalse(tileLabels.contains("后备箱"));
        assertFalse(tileLabels.contains("发动机"));
        assertTrue(tileLabels.contains("开座桶"));
        assertTrue(tileLabels.contains("电驱启停"));

        // Case B: Range known (52 km), SOC unknown (null) -> Hero shows 52 km, energyBars remains empty (no estimated 52/500 fake %!)
        VehicleStatus rangeOnlyNoSoc = new VehicleStatus(null, 52, null, null, null, "已上锁", now, "10:16");
        PhoneCockpitCard.Model rangeOnlyModel = PhoneCockpitCard.compileModel(
                ninebotConfig, "九号F90M", "九号F90M", rangeOnlyNoSoc,
                WearDialConfig.Snapshot.DEFAULT, mixedControls, true, false, true);
        assertEquals("52", rangeOnlyModel.heroNumber());
        assertEquals("km", rangeOnlyModel.heroUnit());
        assertTrue("Range-only two-wheeler must not fabricate estimated % progress bar",
                rangeOnlyModel.energyBars().isEmpty());

        // QuickTiles & WearDialConfig wire sanitization
        Map<CarAction, QuickTiles.ResolvedTile> resolvedTiles = QuickTiles.resolveTiles(ninebotConfig, mixedControls);
        assertFalse(resolvedTiles.containsKey(CarAction.CLIMATE));
        assertFalse(resolvedTiles.containsKey(CarAction.WINDOW_OPEN));
        assertFalse(resolvedTiles.containsKey(CarAction.SENTRY));
        assertEquals("开座桶", QuickTiles.pickerLabel(ninebotConfig, CarAction.TRUNK, mixedControls.get(CarAction.TRUNK)));
        assertEquals("电驱启停", QuickTiles.pickerLabel(ninebotConfig, CarAction.ENGINE, mixedControls.get(CarAction.ENGINE)));

        JSONObject wireReply = new JSONObject()
                .put("mapped", new JSONArray().put("lock").put("climate").put("trunk").put("engine").put("window_open"))
                .put("available", new JSONArray().put("lock").put("climate").put("trunk").put("engine"))
                .put("vehicle", new JSONObject().put("electricPercent", 78).put("electricKm", 64).put("fuelKm", 500).put("fuelPercent", 60));
        WearDialConfig.applyToWireReply(ninebotConfig, WearDialConfig.Snapshot.DEFAULT, wireReply, false, null);
        JSONArray wireMapped = wireReply.getJSONArray("mapped");
        assertEquals(List.of("lock", "trunk", "engine"), jsonStringList(wireMapped));
        assertEquals("开座桶", wireReply.getJSONObject("controlLabels").getString("trunk"));
        assertEquals("电驱启停", wireReply.getJSONObject("controlLabels").getString("engine"));
        assertFalse(wireReply.getJSONObject("vehicle").has("fuelKm"));
        assertFalse(wireReply.getJSONObject("vehicle").has("fuelPercent"));
    }

    @Test
    public void mixedFleetCapsuleBarAndThreeTierAntiCrossoverRegression() throws Exception {
        InMemoryPrefs mainMap = new InMemoryPrefs();
        SharedPreferences prefs = mainMap.asSharedPreferences();
        BrandPack ninebotPack = BrandPack.parse(syntheticNinebotRules(false), PACK_SHA_A);
        BrandConfig ninebot = new BrandConfig(ninebotPack);
        BrandPack yadeaPack = BrandPack.parse(syntheticYadeaRules(), PACK_SHA_B);
        BrandConfig yadea = new BrandConfig(yadeaPack);

        VehicleProfileStore store = new VehicleProfileStore(prefs);
        long now = 1_735_400_000_000L;

        // 1. Single vehicle -> zero capsule bar disturbance!
        VehicleProfile onlyCar = store.createVehicle(BrandConfig.GALAXY, "银河E5", 101, true, now);
        VehicleStatus carLive = new VehicleStatus(520, 520, null, 82, null, "已上锁", now, "12:00");
        assertTrue(PhoneCockpitCard.compileFleetCapsules(
                store.listVehicles(), onlyCar.vehicleId(), carLive, store::readCachedVehicleStatus).isEmpty());
        PhoneCockpitCard.Model singleCarModel = PhoneCockpitCard.compileModel(
                BrandConfig.GALAXY, "银河E5", "", carLive, WearDialConfig.Snapshot.DEFAULT,
                Map.of(), true, false, true, List.of(), null);
        assertFalse(singleCarModel.showsFleetCapsuleBar());

        // 2. Add Ninebot & Yadea -> mixed 4-wheel + 2-wheel capsule bar & fleet overview
        VehicleProfile ninebot1 = store.createVehicle(ninebot, "九号F90M", 301, false, now + 10L);
        VehicleProfile yadea1 = store.createVehicle(yadea, "雅迪冠能", 401, false, now + 20L);
        store.saveVehicleTelemetryCache(
                ninebot1.vehicleId(),
                new VehicleStatus(null, 54, null, 68, null, "未锁", now, "11:58"),
                Map.of(),
                true);

        List<PhoneCockpitCard.FleetCapsuleModel> capsules = PhoneCockpitCard.compileFleetCapsules(
                store.listVehicles(), onlyCar.vehicleId(), carLive, store::readCachedVehicleStatus);
        assertEquals(3, capsules.size());
        assertEquals("汽车", capsules.get(0).categoryBadgeText());
        assertEquals("82% · 520 km", capsules.get(0).metricSummary());
        assertEquals("已上锁", capsules.get(0).lockSummary());
        assertTrue(capsules.get(0).primaryDefault());

        assertEquals("两轮", capsules.get(1).categoryBadgeText());
        assertEquals("68% · 54 km", capsules.get(1).metricSummary());
        assertEquals("未锁", capsules.get(1).lockSummary());

        assertEquals("两轮", capsules.get(2).categoryBadgeText());
        assertEquals("—", capsules.get(2).metricSummary());
        assertEquals("待同步", capsules.get(2).updatedSummary());

        // Reorder & primary default management
        store.setPrimaryDefaultVehicle(ninebot1.vehicleId(), now + 30L);
        assertFalse(store.getVehicle(onlyCar.vehicleId()).primaryDefault());
        assertTrue(store.getVehicle(ninebot1.vehicleId()).primaryDefault());
        store.reorderVehicles(List.of(ninebot1.vehicleId(), onlyCar.vehicleId(), yadea1.vehicleId()));
        assertEquals(ninebot1.vehicleId(), store.listVehicles().get(0).vehicleId());
        assertTrue(store.removeVehicle(yadea1.vehicleId(), null));
        assertEquals(2, store.listVehicles().size());

        // 3. Three-Tier Anti-Crossover (VehicleIdentityAnchor) Regression
        // Tier 1: System configure != null (INDEPENDENT_WIDGET) -> always allow direct control & cache write
        VehicleIdentityAnchor tier1Anchor = VehicleIdentityAnchor.capture("极氪001", "px_11112222", true);
        VehicleIdentityAnchor.Evaluation tier1Eval = tier1Anchor.evaluate(
                2, false, "极氪007", "px_99998888", Set.of(), true, false, "极氪");
        assertEquals(VehicleIdentityAnchor.Tier.INDEPENDENT_WIDGET, tier1Eval.tier());
        assertTrue(tier1Eval.allowCacheWrite());
        assertTrue(tier1Eval.allowRemoteControl());

        // Tier 2: Global follower (configure == null) with distinct model text OR distinct px_ pixel fingerprint
        store.updateActiveAuthorization(
                ninebot, 301, true, "ninebot:px_aaaa1111",
                VehicleIdentityAnchor.capture("九号F90M", "px_aaaa1111", false), now + 100L);
        VehicleProfile refreshedNinebot1 = store.getVehicle(ninebot1.vehicleId());

        // Official App switched to a different scooter ("九号MzMIX" / px_bbbb2222) -> FREEZE cache & FUSE remote controls!
        VehicleIdentityAnchor.Evaluation tier2MismatchText = store.evaluateActiveAntiCrossover(
                refreshedNinebot1, ninebot, "九号MzMIX", "px_aaaa1111", Set.of(), false);
        assertEquals(VehicleIdentityAnchor.Tier.GLOBAL_FOLLOWER_DISTINCT, tier2MismatchText.tier());
        assertEquals(VehicleIdentityAnchor.VerdictKind.FREEZE_MISMATCHED_VEHICLE, tier2MismatchText.verdict());
        assertFalse(tier2MismatchText.allowCacheWrite());
        assertFalse(tier2MismatchText.allowRemoteControl());
        assertEquals("九号出行当前停留在另一辆车，点击前往切换", tier2MismatchText.userPrompt());

        // Even when model text is hidden/absent, px_ car image fingerprint mismatch also freezes & circuit-breaks!
        VehicleIdentityAnchor.Evaluation tier2MismatchPx = store.evaluateActiveAntiCrossover(
                refreshedNinebot1, ninebot, "", "px_bbbb2222", Set.of(), false);
        assertEquals(VehicleIdentityAnchor.VerdictKind.FREEZE_MISMATCHED_VEHICLE, tier2MismatchPx.verdict());
        assertFalse(tier2MismatchPx.allowCacheWrite());
        assertFalse(tier2MismatchPx.allowRemoteControl());

        // PhoneCockpitCard compiles circuit-broken tiles + anti-crossover banner when Tier 2 triggers
        Map<CarAction, BrandAdapter.Control> ninebotControls = Map.of(
                CarAction.LOCK, readyControl(301, "s1", "上锁", ControlDirection.LOCK),
                CarAction.TRUNK, readyControl(301, "s2", "开座桶", null));
        PhoneCockpitCard.Model fusedModel = PhoneCockpitCard.compileModel(
                ninebot, "九号F90M", "九号MzMIX",
                new VehicleStatus(null, 54, null, 68, null, "已上锁", now, "12:01"),
                WearDialConfig.Snapshot.DEFAULT, ninebotControls, true, false, true, capsules, tier2MismatchText);
        assertEquals("九号出行当前停留在另一辆车，点击前往切换", fusedModel.antiCrossoverBanner());
        assertTrue(fusedModel.tiles().stream().noneMatch(PhoneCockpitCard.TileModel::ready));

        // Official App switches back to 九号F90M -> auto-recovers immediately!
        VehicleIdentityAnchor.Evaluation tier2Recovered = store.evaluateActiveAntiCrossover(
                refreshedNinebot1, ninebot, "九号F90M", "px_aaaa1111", Set.of("px_aaaa1111"), false);
        assertEquals(VehicleIdentityAnchor.VerdictKind.ALLOW, tier2Recovered.verdict());
        assertTrue(tier2Recovered.allowCacheWrite());
        assertTrue(tier2Recovered.allowRemoteControl());

        // Tier 3: Global follower with >= 2 same-brand twin vehicles sharing identical model text & px_ fingerprint
        VehicleProfile ninebotTwin2 = store.createVehicle(ninebot, "老婆的F90M", 302, false, now + 200L);
        ModuleSettings modules = new ModuleSettings(prefs);
        modules.setExternalBrands(List.of(ninebot));
        store.switchVehicle(ninebotTwin2.vehicleId(), modules, ninebot, ninebot, true, "", now + 210L);
        store.updateActiveAuthorization(
                ninebot, 302, true, "ninebot:px_aaaa1111",
                VehicleIdentityAnchor.capture("九号F90M", "px_aaaa1111", false), now + 220L);

        // Switch from Twin 2 back to Twin 1 -> unconfirmed twin switch requires one-time session guard!
        VehicleProfileStore.SwitchVehicleResult switchToTwin1 = store.switchVehicle(
                ninebot1.vehicleId(), modules, ninebot, ninebot, true, "ninebot:px_aaaa1111", now + 230L);
        assertTrue(switchToTwin1.requiresTwinSwitchConfirm());

        VehicleIdentityAnchor.Evaluation tier3BeforeConfirm = store.evaluateActiveAntiCrossover(
                store.getVehicle(ninebot1.vehicleId()), ninebot, "九号F90M", "px_aaaa1111", Set.of(), false);
        assertEquals(VehicleIdentityAnchor.Tier.GLOBAL_FOLLOWER_IDENTICAL, tier3BeforeConfirm.tier());
        assertEquals(VehicleIdentityAnchor.VerdictKind.REQUIRE_SWITCH_CONFIRMATION, tier3BeforeConfirm.verdict());
        assertFalse("Unconfirmed twin must block cross-vehicle cache pollution", tier3BeforeConfirm.allowCacheWrite());
        assertFalse("Unconfirmed twin must guard first remote control", tier3BeforeConfirm.allowRemoteControl());
        assertEquals("确认已在九号出行切换至该车 / 一键打开九号出行", tier3BeforeConfirm.userPrompt());

        // User confirms switch in dialog -> unlocks remote control & cache write for the session!
        store.confirmTwinSwitchForSession(ninebot1.vehicleId());
        VehicleIdentityAnchor.Evaluation tier3AfterConfirm = store.evaluateActiveAntiCrossover(
                store.getVehicle(ninebot1.vehicleId()), ninebot, "九号F90M", "px_aaaa1111", Set.of(), false);
        assertEquals(VehicleIdentityAnchor.VerdictKind.ALLOW, tier3AfterConfirm.verdict());
        assertTrue(tier3AfterConfirm.allowCacheWrite());
        assertTrue(tier3AfterConfirm.allowRemoteControl());
    }

    // --- Synthetic Rules & Test Helpers ---

    private static BrandAdapter.Control readyControl(int cardId, String slot, String title, ControlDirection dir) {
        return new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, cardId, 1L, slot, "fp_" + slot,
                        title, dir == ControlDirection.LOCK ? WidgetTree.UNLOCKED : "", dir, null, 0L),
                "", "", title, dir, dir == null);
    }

    private static List<String> jsonStringList(JSONArray array) throws JSONException {
        java.util.ArrayList<String> out = new java.util.ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            out.add(array.getString(i));
        }
        return out;
    }

    private static JSONObject syntheticFourWheelRules() throws JSONException {
        return new JSONObject()
                .put("schema", 2)
                .put("id", "DEMO4W")
                .put("name", "四轮示例")
                .put("version", 1)
                .put("minPhoneVersionCode", 200)
                .put("officialVersionName", "1.0.0")
                .put("officialVersion", 100L)
                .put("packageName", "com.example.car")
                .put("provider", "com.example.car.WidgetProvider")
                .put("certificate", VALID_CERT_SHA)
                .put("layout", "widget_car_4x2")
                .put("icon", new JSONObject().put("path", "demo4w/v1/icon.webp").put("sha256", VALID_CERT_SHA))
                .put("changeNotes", "四轮测试适配包")
                .put("fields", new JSONObject()
                        .put("vehicleName", "tv_car_name")
                        .put("login", "ll_login")
                        .put("electric", "tv_elec_km")
                        .put("battery", "tv_soc")
                        .put("charge", "tv_charge")
                        .put("motion", "tv_status")
                        .put("timePolicy", "host_observed"));
    }

    private static JSONObject syntheticNinebotRules(boolean foregroundLaunch) throws JSONException {
        return new JSONObject()
                .put("schema", 2)
                .put("id", "NINEBOT")
                .put("name", "九号出行")
                .put("vehicle_type", "two_wheel")
                .put("version", 1)
                .put("minPhoneVersionCode", 218)
                .put("officialVersionName", "6.10.14")
                .put("officialVersion", 610144568L)
                .put("packageName", "cn.ninebot.ninebot")
                .put("provider", "cn.ninebot.device.appWidget.widget.MiddleDeviceAppWidget")
                .put("certificate", VALID_CERT_SHA)
                .put("layout", "middle_device_app_widget")
                .put("icon", new JSONObject().put("path", "ninebot/v1/icon.webp").put("sha256", VALID_CERT_SHA))
                .put("changeNotes", "九号两轮测试规则（含 seat_open / power_on 语义别名映射）")
                .put("fields", new JSONObject()
                        .put("vehicleName", "tv_device_name")
                        .put("vehicleImage", "iv_device_car")
                        .put("login", "ll_login")
                        .put("noCar", "ll_no_device")
                        .put("electric", "tv_range")
                        .put("battery", "tv_battery")
                        .put("electricBars", new JSONArray().put("pb_battery"))
                        .put("motion", "tv_lock_state")
                        .put("timePolicy", "host_observed"))
                .put("controls", new JSONObject()
                        .put("profile", "icon_buttons")
                        .put("vehicleContainer", "rl_content")
                        .put("refresh", "iv_refresh")
                        .put("iconPrefix", "ic_nb_")
                        .put("foregroundLaunch", foregroundLaunch)
                        .put("slots", new JSONArray()
                                .put(new JSONObject().put("container", "btn_1").put("icon", "iv_1"))
                                .put(new JSONObject().put("container", "btn_2").put("icon", "iv_2"))
                                .put(new JSONObject().put("container", "btn_3").put("icon", "iv_3"))
                                .put(new JSONObject().put("container", "btn_4").put("icon", "iv_4")))
                        .put("actions", new JSONArray()
                                .put(new JSONObject()
                                        .put("id", "lock")
                                        .put("label", "车锁")
                                        .put("unlock", new JSONArray().put("ic_nb_locked"))
                                        .put("lock", new JSONArray().put("ic_nb_unlocked")))
                                .put(new JSONObject()
                                        .put("id", "power_on")
                                        .put("label", "电驱启停")
                                        .put("open", new JSONArray().put("ic_nb_power_off"))
                                        .put("close", new JSONArray().put("ic_nb_power_on")))
                                .put(new JSONObject()
                                        .put("id", "seat_open")
                                        .put("label", "开座桶")
                                        .put("tap", new JSONArray().put("ic_nb_seat")))
                                .put(new JSONObject()
                                        .put("id", "find")
                                        .put("label", "寻车")
                                        .put("tap", new JSONArray().put("ic_nb_find")))));
    }

    private static JSONObject syntheticYadeaRules() throws JSONException {
        return new JSONObject()
                .put("schema", 2)
                .put("id", "YADEA")
                .put("name", "雅迪智行")
                .put("vehicle_type", "two_wheel")
                .put("version", 1)
                .put("minPhoneVersionCode", 218)
                .put("officialVersionName", "8.8.15")
                .put("officialVersion", 80815L)
                .put("packageName", "com.yadea.smartmoto")
                .put("provider", "com.yadea.smartmoto.main.appwidget.VehicleAppWidgetProvider")
                .put("certificate", VALID_CERT_SHA)
                .put("layout", "widget_vehicle_new")
                .put("icon", new JSONObject().put("path", "yadea/v1/icon.webp").put("sha256", VALID_CERT_SHA))
                .put("changeNotes", "雅迪两轮测试规则")
                .put("fields", new JSONObject()
                        .put("vehicleName", "tv_car_name")
                        .put("vehicleImage", "iv_car_img")
                        .put("login", "rl_unlogin")
                        .put("noCar", "rl_nocar")
                        .put("electric", "tv_endurance")
                        .put("battery", "tv_soc")
                        .put("motion", "tv_lock_status")
                        .put("timePolicy", "host_observed"))
                .put("controls", new JSONObject()
                        .put("profile", "icon_buttons")
                        .put("vehicleContainer", "rl_vehicle_root")
                        .put("refresh", "iv_refresh")
                        .put("iconPrefix", "ic_yd_")
                        .put("foregroundLaunch", true)
                        .put("slots", new JSONArray()
                                .put(new JSONObject().put("container", "ll_btn1").put("icon", "iv_btn1"))
                                .put(new JSONObject().put("container", "ll_btn2").put("icon", "iv_btn2"))
                                .put(new JSONObject().put("container", "ll_btn3").put("icon", "iv_btn3"))
                                .put(new JSONObject().put("container", "ll_btn4").put("icon", "iv_btn4")))
                        .put("actions", new JSONArray()
                                .put(new JSONObject()
                                        .put("id", "lock")
                                        .put("label", "上锁")
                                        .put("direction", "lock")
                                        .put("tap", new JSONArray().put("ic_yd_lock")))
                                .put(new JSONObject()
                                        .put("id", "unlock")
                                        .put("label", "解锁")
                                        .put("tap", new JSONArray().put("ic_yd_unlock")))
                                .put(new JSONObject()
                                        .put("id", "trunk")
                                        .put("label", "开坐垫")
                                        .put("tap", new JSONArray().put("ic_yd_seat")))
                                .put(new JSONObject()
                                        .put("id", "find")
                                        .put("label", "鸣笛寻车")
                                        .put("tap", new JSONArray().put("ic_yd_find")))));
    }

    private static final class InMemoryPrefs {
        private final Map<String, Object> data = new HashMap<>();

        @SuppressWarnings("unchecked")
        SharedPreferences asSharedPreferences() {
            SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                    SharedPreferences.Editor.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.Editor.class},
                    new java.lang.reflect.InvocationHandler() {
                        private final Map<String, Object> staged = new HashMap<>();
                        private boolean clearAll;

                        @Override
                        public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args) {
                            String name = method.getName();
                            return switch (name) {
                                case "putString", "putInt", "putLong", "putFloat", "putBoolean" -> {
                                    staged.put((String) args[0], args[1]);
                                    yield proxy;
                                }
                                case "putStringSet" -> {
                                    staged.put((String) args[0], args[1] == null ? null : Set.copyOf((Set<String>) args[1]));
                                    yield proxy;
                                }
                                case "remove" -> {
                                    staged.put((String) args[0], null);
                                    yield proxy;
                                }
                                case "clear" -> {
                                    clearAll = true;
                                    yield proxy;
                                }
                                case "commit", "apply" -> {
                                    if (clearAll) {
                                        data.clear();
                                        clearAll = false;
                                    }
                                    for (Map.Entry<String, Object> e : staged.entrySet()) {
                                        if (e.getValue() == null) data.remove(e.getKey());
                                        else data.put(e.getKey(), e.getValue());
                                    }
                                    staged.clear();
                                    yield true;
                                }
                                default -> throw new UnsupportedOperationException(name);
                            };
                        }
                    });

            return (SharedPreferences) Proxy.newProxyInstance(
                    SharedPreferences.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getAll" -> Map.copyOf(data);
                        case "contains" -> data.containsKey((String) args[0]);
                        case "getString" -> data.getOrDefault((String) args[0], args[1]);
                        case "getInt" -> data.containsKey((String) args[0]) ? ((Number) data.get(args[0])).intValue() : args[1];
                        case "getLong" -> data.containsKey((String) args[0]) ? ((Number) data.get(args[0])).longValue() : args[1];
                        case "getFloat" -> data.containsKey((String) args[0]) ? ((Number) data.get(args[0])).floatValue() : args[1];
                        case "getBoolean" -> data.containsKey((String) args[0]) ? (Boolean) data.get(args[0]) : args[1];
                        case "getStringSet" -> data.getOrDefault((String) args[0], args[1]);
                        case "edit" -> editor;
                        case "registerOnSharedPreferenceChangeListener",
                                "unregisterOnSharedPreferenceChangeListener" -> null;
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }
}
