package com.otrong.carcontrol.phone;

import android.appwidget.AppWidgetManager;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * End-to-end regression suite for Hub #248 complete Multi-Vehicle UI, per-vehicle binding &
 * brand-pack/custom-image/widget isolation, primary-car locking, 3-tier anti-crossover descriptors
 * & telemetry freeze, and two-wheel strict hiding of four-wheel controls.
 */
public final class MultiVehicleUiAndIsolationTest {

    private static final String VALID_CERT_SHA =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String SHA_BYD_V1 =
            "1111111111111111111111111111111111111111111111111111111111111111";
    private static final String SHA_NINEBOT_V1 =
            "2222222222222222222222222222222222222222222222222222222222222222";
    private static final String SHA_NINEBOT_V2 =
            "3333333333333333333333333333333333333333333333333333333333333333";
    private static final String SHA_YADEA_V1 =
            "4444444444444444444444444444444444444444444444444444444444444444";

    @Test
    public void multiVehicleGarageLifecycleAddEditDeleteSetActiveAndLockPrimary() throws Exception {
        SharedPreferences prefs = new InMemoryPrefs().asSharedPreferences();
        BrandConfig byd = new BrandConfig(BrandPack.parse(syntheticBydCarRules(), SHA_BYD_V1));
        BrandConfig ninebot = new BrandConfig(BrandPack.parse(syntheticNinebotRules(1), SHA_NINEBOT_V1));
        Map<String, BrandConfig> brands = Map.of(
                BrandConfig.GALAXY.id, BrandConfig.GALAXY,
                byd.id, byd,
                ninebot.id, ninebot);

        VehicleProfileStore store = new VehicleProfileStore(prefs);
        long now = 1_735_500_000_000L;

        // 1. Add 1st car (GALAXY) -> single-car mode: standalone strip hidden, single-car settings subtitle
        VehicleProfile galaxy = store.createVehicle(BrandConfig.GALAXY, "银河E5", 101, true, now);
        assertFalse(VehicleGarageController.shouldShowStandaloneFleetStrip(1, false));
        assertFalse(VehicleGarageController.shouldShowStandaloneFleetStrip(1, true));

        VehicleGarageController.GarageOverviewModel singleOverview = VehicleGarageController.compileOverview(
                store.listVehicles(),
                galaxy.vehicleId(),
                true,
                new VehicleStatus(510, 510, null, 85, null, "已上锁", now, "08:00"),
                null,
                brands::get,
                store::readCachedVehicleStatus,
                v -> false,
                null);
        assertEquals(1, singleOverview.totalCount());
        assertEquals(1, singleOverview.carCount());
        assertEquals(0, singleOverview.twoWheelCount());
        assertFalse(singleOverview.vehicles().get(0).canDelete());
        assertEquals("我的车库", VehicleGarageController.GARAGE_TITLE);
        assertTrue(singleOverview.settingsRowSubtitle().contains("银河E5 · 银河 · 已授权"));
        assertEquals("使用中", singleOverview.vehicles().get(0).primaryBadgeForTotal(1));
        assertFalse("Single-car badge must not redundantly repeat 当前车 and ★ 主车",
                singleOverview.vehicles().get(0).primaryBadgeForTotal(1).contains("主车"));
        assertFalse("Main card subtitle must stay clean without raw widget ID jargon",
                singleOverview.vehicles().get(0).cardSubtitleText().contains("#101"));

        // 2. Add 2nd online car (BYD) & 3rd two-wheeler (NINEBOT) -> mixed 4W + 2W overview & standalone strip rules
        assertEquals("比亚迪", VehicleGarageController.suggestNewVehicleDisplayName(byd, store.listVehicles()));
        VehicleProfile bydCar = store.createVehicle(byd, "海豹06", 201, false, now + 10L);
        assertEquals("比亚迪 2", VehicleGarageController.suggestNewVehicleDisplayName(byd, store.listVehicles()));
        VehicleProfile scooter = store.createVehicle(ninebot, "九号F90M", 301, false, now + 20L);

        assertTrue("Unbound setupPanel or Official Widget tab with >=2 cars must show standalone fleet strip",
                VehicleGarageController.shouldShowStandaloneFleetStrip(3, false));
        assertFalse("Native cockpit already embeds capsule bar, so standalone strip stays hidden",
                VehicleGarageController.shouldShowStandaloneFleetStrip(3, true));

        // 3. Edit nickname, reorder forward/backward, and lock primary car (锁定主车)
        store.renameVehicle(bydCar.vehicleId(), "我的海豹DM-i", now + 30L);
        assertEquals("我的海豹DM-i", store.getVehicle(bydCar.vehicleId()).displayName());

        assertTrue(store.moveVehicle(scooter.vehicleId(), -1));
        assertEquals(List.of(galaxy.vehicleId(), scooter.vehicleId(), bydCar.vehicleId()),
                store.listVehicles().stream().map(VehicleProfile::vehicleId).toList());
        assertTrue(store.moveVehicle(galaxy.vehicleId(), 1));
        assertEquals(List.of(scooter.vehicleId(), galaxy.vehicleId(), bydCar.vehicleId()),
                store.listVehicles().stream().map(VehicleProfile::vehicleId).toList());

        // Lock BYD as primary vehicle -> sets primaryDefault=true & primaryLocked=true exclusively, blocks auto-switch
        store.setPrimaryLocked(bydCar.vehicleId(), true, now + 40L);
        assertTrue(store.isPrimaryVehicleLocked());
        assertEquals(bydCar.vehicleId(), store.lockedPrimaryVehicle().vehicleId());
        assertTrue(store.getVehicle(bydCar.vehicleId()).primaryDefault());
        assertTrue(store.getVehicle(bydCar.vehicleId()).primaryLocked());
        assertFalse(store.getVehicle(galaxy.vehicleId()).primaryDefault());
        assertFalse(store.getVehicle(galaxy.vehicleId()).primaryLocked());

        assertFalse("Auto-switch to non-locked vehicle must be suppressed while primary is locked",
                store.canAutoSwitchActiveVehicle(scooter.vehicleId()));
        assertTrue("Auto-switch back to the locked primary vehicle itself is allowed",
                store.canAutoSwitchActiveVehicle(bydCar.vehicleId()));

        // JSON round-trip & live snapshot save preserve primaryLocked
        ModuleSettings modules = new ModuleSettings(prefs);
        modules.setExternalBrands(List.of(byd, ninebot));
        store.switchVehicle(bydCar.vehicleId(), modules, BrandConfig.GALAXY, byd, true, "", now + 50L);
        store.saveLiveSnapshotForVehicle(store.getVehicle(bydCar.vehicleId()), byd, now + 60L);
        assertTrue("saveLiveSnapshotForVehicle must preserve primaryLocked",
                store.getVehicle(bydCar.vehicleId()).primaryLocked());

        // Manual switch ("设为当前车") to Ninebot still works while BYD remains locked primary
        store.switchVehicle(scooter.vehicleId(), modules, byd, ninebot, true, "", now + 70L);
        assertEquals(scooter.vehicleId(), store.activeVehicleId());
        assertTrue(store.getVehicle(bydCar.vehicleId()).primaryLocked());

        VehicleGarageController.GarageOverviewModel mixedOverview = VehicleGarageController.compileOverview(
                store.listVehicles(),
                store.activeVehicleId(),
                false,
                new VehicleStatus(null, 62, null, 76, null, "已设防", now + 70L, "08:10"),
                null,
                brands::get,
                store::readCachedVehicleStatus,
                v -> v.vehicleId().equals(bydCar.vehicleId()),
                null);
        assertEquals(3, mixedOverview.totalCount());
        assertEquals(2, mixedOverview.carCount());
        assertEquals(1, mixedOverview.twoWheelCount());
        assertEquals("我的海豹DM-i", mixedOverview.lockedPrimaryName());
        assertTrue(mixedOverview.settingsRowSubtitle().contains("2 汽车 / 1 两轮"));
        assertTrue(mixedOverview.settingsRowSubtitle().contains("当前：九号F90M"));
        assertTrue(mixedOverview.settingsRowSubtitle().contains("锁主车：我的海豹DM-i"));
        assertTrue(mixedOverview.vehicles().get(0).cardSubtitleText().startsWith("两轮 · 九号出行"));
        assertEquals("锁主车", mixedOverview.vehicles().get(2).primaryBadgeForTotal(3));

        VehicleGarageController.GarageVehicleCardModel scooterCard = mixedOverview.vehicles().get(0);
        assertEquals(VehicleType.TWO_WHEEL, scooterCard.vehicleType());
        assertEquals("两轮电动车", scooterCard.categoryLabel());
        assertEquals("在线包 v1", scooterCard.packBadgeText());
        assertTrue(scooterCard.active());

        VehicleGarageController.GarageVehicleCardModel bydCard = mixedOverview.vehicles().get(2);
        assertEquals(VehicleType.CAR, bydCard.vehicleType());
        assertEquals("四轮汽车", bydCard.categoryLabel());
        assertTrue(bydCard.primaryLocked());
        assertTrue(bydCard.hasCustomImage());
        assertTrue(bydCard.bindingSummaryText().contains("专属车图"));

        // Unlocking primary restores auto-switch capability while keeping primaryDefault
        store.setPrimaryLocked(bydCar.vehicleId(), false, now + 80L);
        assertFalse(store.isPrimaryVehicleLocked());
        assertTrue(store.getVehicle(bydCar.vehicleId()).primaryDefault());
        assertTrue(store.canAutoSwitchActiveVehicle(scooter.vehicleId()));

        // 4. Deleting the primary vehicle promotes remaining vehicle to primaryDefault & prunes widget cleanly
        prefs.edit().putString(byd.cardsKey, "[{\"id\":201,\"bindings\":[]},{\"id\":299,\"bindings\":[]}]").apply();
        GarageApp.prunePersistedWidgetId(prefs, byd.cardsKey, 201);
        JSONArray remainingBydCards = new JSONArray(prefs.getString(byd.cardsKey, "[]"));
        assertEquals(1, remainingBydCards.length());
        assertEquals(299, remainingBydCards.getJSONObject(0).getInt("id"));

        assertTrue(store.removeVehicle(bydCar.vehicleId(), null));
        assertEquals(2, store.listVehicles().size());
        assertTrue("Removing primary vehicle must auto-promote a remaining vehicle to primaryDefault",
                store.listVehicles().stream().anyMatch(VehicleProfile::primaryDefault));
    }

    @Test
    public void perVehicleIsolationAcrossBrandPacksWidgetsCustomImagesAndArmedRestore() throws Exception {
        SharedPreferences prefs = new InMemoryPrefs().asSharedPreferences();
        Path imgDir = Files.createTempDirectory("hub248_vehicle_isolation");
        CustomCarImageStore imgStore = new CustomCarImageStore(imgDir.toFile());
        WearDialConfig dialConfig = new WearDialConfig(prefs);

        // Seed legacy brand-level GALAXY.png & brand-level dial config
        byte[] legacyBrandPng = new byte[]{(byte) 0x89, 'P', 'N', 'G', 1, 2, 3, 4};
        imgStore.saveCustomPngBytes("GALAXY", legacyBrandPng);
        dialConfig.save("GALAXY", WearDialConfig.TextScale.LARGE, new WearDialConfig.BrandProfile(
                WearDialConfig.CarMode.CUSTOM,
                WearDialConfig.HeroMetric.ELEC_PCT,
                true, true, false,
                List.of("lock"), Set.of(), Map.of("lock", "老银河锁")));

        // 1. Migrated Car 1 ("veh_galaxy") inherits legacy image, while newly added same-brand Car 2 NEVER bleeds it!
        assertTrue(imgStore.hasCustomImageForVehicle("veh_galaxy", "GALAXY"));
        assertArrayEquals(legacyBrandPng, imgStore.readCustomPngBytesForVehicle("veh_galaxy", "GALAXY"));

        String newSameBrandVehId = "veh_a1b2c3d4";
        assertFalse("Newly added 2nd vehicle of same brand must NOT inherit Car 1 legacy brandId.png",
                imgStore.hasCustomImageForVehicle(newSameBrandVehId, "GALAXY"));
        assertNull(imgStore.readCustomPngBytesForVehicle(newSameBrandVehId, "GALAXY"));

        WearDialConfig.Snapshot car2InitialDial = dialConfig.loadForVehicle(newSameBrandVehId, "GALAXY");
        assertEquals("Newly added 2nd vehicle of same brand must NOT inherit Car 1 brand dial config",
                WearDialConfig.CarMode.AUTO, car2InitialDial.brandProfile().carMode());
        assertTrue(car2InitialDial.brandProfile().customLabels().isEmpty());

        // Customize Car 2 dial, then reset Car 2 to DEFAULT -> must stay DEFAULT and NOT fall back to Car 1!
        byte[] car2Png = new byte[]{(byte) 0x89, 'P', 'N', 'G', 9, 8, 7, 6, 5};
        imgStore.saveCustomPngBytes(newSameBrandVehId, car2Png);
        assertTrue(imgStore.hasCustomImageForVehicle(newSameBrandVehId, "GALAXY"));
        assertArrayEquals(car2Png, imgStore.readCustomPngBytesForVehicle(newSameBrandVehId, "GALAXY"));

        dialConfig.saveForVehicle(newSameBrandVehId, "GALAXY", WearDialConfig.TextScale.MEDIUM,
                new WearDialConfig.BrandProfile(WearDialConfig.CarMode.CUSTOM, WearDialConfig.HeroMetric.ELEC_KM,
                        true, true, false, List.of("find"), Set.of(), Map.of("find", "二车寻车")), false);
        dialConfig.resetVehicleAndGlobal(newSameBrandVehId, "GALAXY");
        assertEquals(WearDialConfig.CarMode.AUTO,
                dialConfig.loadForVehicle(newSameBrandVehId, "GALAXY").brandProfile().carMode());

        // 2. Widget slot isolation: unbound 2nd same-brand car must NOT hijack Car 1's bound appWidgetId!
        List<Integer> hostCards = List.of(101);
        assertEquals("Unbound 2nd same-brand vehicle must return INVALID_APPWIDGET_ID to show setupPanel",
                AppWidgetManager.INVALID_APPWIDGET_ID,
                GalaxyWidgets.selectPrimaryCardId(
                        hostCards, AppWidgetManager.INVALID_APPWIDGET_ID, true, Set.of(101)));
        assertEquals("Once Car 2 binds widget 102, Car 2 selects 102 while Car 1 retains 101",
                102,
                GalaxyWidgets.selectPrimaryCardId(
                        List.of(101, 102), 102, true, Set.of(101)));
        assertEquals("Single-car legacy fallback without sibling reservation adopts 101 normally",
                101,
                GalaxyWidgets.selectPrimaryCardId(
                        hostCards, AppWidgetManager.INVALID_APPWIDGET_ID, false, Set.of()));

        // 3. Cross-brand & online brandpack switching preserves independent Armed states (切车不撤防、切回自动恢复)
        BrandConfig ninebotV1 = new BrandConfig(BrandPack.parse(syntheticNinebotRules(1), SHA_NINEBOT_V1));
        BrandConfig yadeaV1 = new BrandConfig(BrandPack.parse(syntheticYadeaRules(), SHA_YADEA_V1));
        ModuleSettings modules = new ModuleSettings(prefs);
        modules.setExternalBrands(List.of(ninebotV1, yadeaV1));
        modules.selectBrand(ninebotV1, false);

        VehicleProfileStore store = new VehicleProfileStore(prefs);
        long t = 1_735_600_000_000L;
        VehicleProfile vNinebot = store.createVehicle(ninebotV1, "九号主力", 301, true, t);
        prefs.edit()
                .putString(ninebotV1.cardsKey, "[{\"id\":301,\"bindings\":[]}]")
                .putInt("armedCardId", 301)
                .putString("armedBrand", ninebotV1.id)
                .putInt("armedPackVersion", 1)
                .putString("armedPackSha256", SHA_NINEBOT_V1)
                .putString("armedCardSignature", "nb:px_nb01")
                .apply();
        store.updateActiveAuthorization(
                ninebotV1, 301, true, "nb:px_nb01",
                VehicleIdentityAnchor.capture("九号F90M", "px_nb01", false), t + 10L);

        VehicleProfile vYadea = store.createVehicle(yadeaV1, "雅迪通勤", 401, false, t + 20L);
        store.switchVehicle(vYadea.vehicleId(), modules, ninebotV1, yadeaV1, true, "", t + 30L);
        prefs.edit()
                .putString(yadeaV1.cardsKey, "[{\"id\":401,\"bindings\":[]}]")
                .putInt("armedCardId", 401)
                .putString("armedBrand", yadeaV1.id)
                .putInt("armedPackVersion", 1)
                .putString("armedPackSha256", SHA_YADEA_V1)
                .putString("armedCardSignature", "yd:px_yd01")
                .apply();
        store.updateActiveAuthorization(
                yadeaV1, 401, true, "yd:px_yd01",
                VehicleIdentityAnchor.capture("雅迪冠能", "px_yd01", false), t + 40L);

        // Switch back to Ninebot -> Armed restored automatically with Ninebot's SHA_NINEBOT_V1
        VehicleProfileStore.SwitchVehicleResult backToNinebot = store.switchVehicle(
                vNinebot.vehicleId(), modules, yadeaV1, ninebotV1, true, "nb:px_nb01", t + 50L);
        assertTrue(backToNinebot.restoredArmed());
        assertEquals(301, prefs.getInt("armedCardId", -1));
        assertEquals(SHA_NINEBOT_V1, prefs.getString("armedPackSha256", ""));
        assertTrue("Yadea must remain armed in archive while Ninebot is active",
                store.getVehicle(vYadea.vehicleId()).armed());

        // Switch back to Yadea -> Armed restored automatically with Yadea's SHA_YADEA_V1
        VehicleProfileStore.SwitchVehicleResult backToYadea = store.switchVehicle(
                vYadea.vehicleId(), modules, ninebotV1, yadeaV1, true, "yd:px_yd01", t + 60L);
        assertTrue(backToYadea.restoredArmed());
        assertEquals(401, prefs.getInt("armedCardId", -1));
        assertEquals(SHA_YADEA_V1, prefs.getString("armedPackSha256", ""));

        // If Ninebot online brandpack updates to v2 (SHA_NINEBOT_V2), Yadea stays armed while Ninebot requires re-auth
        BrandConfig ninebotV2 = new BrandConfig(BrandPack.parse(syntheticNinebotRules(2), SHA_NINEBOT_V2));
        VehicleProfileStore.SwitchVehicleResult toUpdatedNinebot = store.switchVehicle(
                vNinebot.vehicleId(), modules, yadeaV1, ninebotV2, true, "nb:px_nb01", t + 70L);
        assertFalse("Updated online brandpack rules must require re-authorization on that vehicle",
                toUpdatedNinebot.restoredArmed());
        assertTrue("Other brand's vehicle authorization remains untouched",
                store.getVehicle(vYadea.vehicleId()).armed());
    }

    @Test
    public void threeTierAntiCrossoverDescriptorsTelemetryFreezeAndAnchorRecalibration() throws Exception {
        SharedPreferences prefs = new InMemoryPrefs().asSharedPreferences();
        BrandConfig byd = new BrandConfig(BrandPack.parse(syntheticBydCarRules(), SHA_BYD_V1));
        BrandConfig ninebot = new BrandConfig(BrandPack.parse(syntheticNinebotRules(1), SHA_NINEBOT_V1));
        ModuleSettings modules = new ModuleSettings(prefs);
        modules.setExternalBrands(List.of(byd, ninebot));
        VehicleProfileStore store = new VehicleProfileStore(prefs);
        long now = 1_735_700_000_000L;

        // Tier 1: Same-brand configurable widgets (configure != null) -> "独立多卡" badge, no warning
        VehicleProfile byd1 = store.createVehicle(byd, "海豹", 201, true, now);
        VehicleProfile byd2 = store.createVehicle(byd, "汉EV", 202, false, now + 10L);
        store.recalibrateIdentityAnchor(
                byd1.vehicleId(), VehicleIdentityAnchor.capture("海豹", "px_byd01", true), now + 15L);
        VehicleIdentityAnchor.ProtectionDescriptor tier1Desc = store.describeVehicleProtection(
                store.getVehicle(byd1.vehicleId()), byd, true, null);
        assertEquals(VehicleIdentityAnchor.ProtectionMode.TIER1_INDEPENDENT_WIDGET, tier1Desc.mode());
        assertEquals("独立多卡", tier1Desc.shortBadge());
        assertFalse(tier1Desc.warning());

        // Tier 2: Global follower (configure == null) with distinct anchors -> freezes mismatched live reading
        VehicleProfile nb1 = store.createVehicle(ninebot, "九号F90M", 301, false, now + 20L);
        VehicleProfile nb2 = store.createVehicle(ninebot, "九号MzMIX", 302, false, now + 30L);
        store.switchVehicle(nb1.vehicleId(), modules, byd, ninebot, true, "", now + 35L);
        store.updateActiveAuthorization(
                ninebot, 301, true, "nb:px_f90m",
                VehicleIdentityAnchor.capture("九号F90M", "px_f90m", false), now + 40L);
        store.saveVehicleTelemetryCache(
                nb1.vehicleId(),
                new VehicleStatus(null, 65, null, 88, null, "已上锁", now + 40L, "09:00"),
                Map.of(),
                true);

        // Matched live reading -> TIER2_FOLLOWER_ANCHORED ("防串车")
        VehicleIdentityAnchor.Evaluation tier2Ok = store.evaluateActiveAntiCrossover(
                store.getVehicle(nb1.vehicleId()), ninebot, "九号F90M", "px_f90m", Set.of(), false);
        VehicleIdentityAnchor.ProtectionDescriptor tier2OkDesc = store.describeVehicleProtection(
                store.getVehicle(nb1.vehicleId()), ninebot, false, tier2Ok);
        assertEquals(VehicleIdentityAnchor.ProtectionMode.TIER2_FOLLOWER_ANCHORED, tier2OkDesc.mode());
        assertEquals("防串车", tier2OkDesc.shortBadge());
        assertFalse(tier2OkDesc.warning());

        // Official App switches to MzMIX ("九号MzMIX", 22% / 15 km) while nb1 (F90M, cached 88% / 65 km) is active!
        VehicleIdentityAnchor.Evaluation tier2Fused = store.evaluateActiveAntiCrossover(
                store.getVehicle(nb1.vehicleId()), ninebot, "九号MzMIX", "px_mzmix", Set.of(), false);
        assertEquals(VehicleIdentityAnchor.VerdictKind.FREEZE_MISMATCHED_VEHICLE, tier2Fused.verdict());
        VehicleIdentityAnchor.ProtectionDescriptor tier2FusedDesc = store.describeVehicleProtection(
                store.getVehicle(nb1.vehicleId()), ninebot, false, tier2Fused);
        assertEquals(VehicleIdentityAnchor.ProtectionMode.TIER2_FOLLOWER_FUSED, tier2FusedDesc.mode());
        assertEquals("异车熔断", tier2FusedDesc.shortBadge());
        assertTrue(tier2FusedDesc.warning());
        assertTrue(VehicleGarageController.shouldShowStandaloneAntiCrossoverBanner(true, false, tier2Fused));
        assertFalse(VehicleGarageController.shouldShowStandaloneAntiCrossoverBanner(true, true, tier2Fused));
        assertTrue(VehicleGarageController.formatStandaloneAntiCrossoverBanner(tier2Fused).contains("防串车熔断保护"));

        // Mismatched live reading (22% / 15 km) MUST NOT overwrite nb1's capsule metric (must keep cached 88% · 65 km)!
        VehicleStatus wrongCarLiveReading = new VehicleStatus(null, 15, null, 22, null, "未锁", now + 50L, "09:05");
        List<PhoneCockpitCard.FleetCapsuleModel> capsulesDuringMismatch = PhoneCockpitCard.compileFleetCapsules(
                List.of(store.getVehicle(nb1.vehicleId()), store.getVehicle(nb2.vehicleId())),
                nb1.vehicleId(),
                wrongCarLiveReading,
                store::readCachedVehicleStatus,
                tier2Fused,
                v -> v.vehicleId().equals(nb1.vehicleId()) ? tier2FusedDesc.shortBadge() : "");
        assertEquals("88% · 65 km", capsulesDuringMismatch.get(0).metricSummary());
        assertEquals("已上锁", capsulesDuringMismatch.get(0).lockSummary());
        assertEquals("异车熔断", capsulesDuringMismatch.get(0).antiCrossoverBadge());

        // User recalibrates nb1 anchor after changing vehicle skin/name in official App -> unlocks immediately!
        store.recalibrateIdentityAnchor(
                nb1.vehicleId(),
                VehicleIdentityAnchor.capture("九号F90M改装版", "px_f90m_newskin", false),
                now + 60L);
        VehicleIdentityAnchor.Evaluation afterRecalibrate = store.evaluateActiveAntiCrossover(
                store.getVehicle(nb1.vehicleId()), ninebot, "九号F90M改装版", "px_f90m_newskin", Set.of(), false);
        assertEquals(VehicleIdentityAnchor.VerdictKind.ALLOW, afterRecalibrate.verdict());

        // Tier 3: Twin identical anchors -> "待确认" before confirm, "同款护栏" after session confirm
        store.recalibrateIdentityAnchor(
                nb2.vehicleId(),
                VehicleIdentityAnchor.capture("九号F90M改装版", "px_f90m_newskin", false),
                now + 70L);
        store.switchVehicle(nb2.vehicleId(), modules, ninebot, ninebot, true, "", now + 80L);
        VehicleIdentityAnchor.Evaluation tier3Pending = store.evaluateActiveAntiCrossover(
                store.getVehicle(nb2.vehicleId()), ninebot, "九号F90M改装版", "px_f90m_newskin", Set.of(), false);
        VehicleIdentityAnchor.ProtectionDescriptor tier3PendingDesc = store.describeVehicleProtection(
                store.getVehicle(nb2.vehicleId()), ninebot, false, tier3Pending);
        assertEquals(VehicleIdentityAnchor.ProtectionMode.TIER3_TWIN_UNCONFIRMED, tier3PendingDesc.mode());
        assertEquals("待确认", tier3PendingDesc.shortBadge());
        assertTrue(tier3PendingDesc.warning());

        store.confirmTwinSwitchForSession(nb2.vehicleId());
        VehicleIdentityAnchor.Evaluation tier3Confirmed = store.evaluateActiveAntiCrossover(
                store.getVehicle(nb2.vehicleId()), ninebot, "九号F90M改装版", "px_f90m_newskin", Set.of(), false);
        VehicleIdentityAnchor.ProtectionDescriptor tier3ConfirmedDesc = store.describeVehicleProtection(
                store.getVehicle(nb2.vehicleId()), ninebot, false, tier3Confirmed);
        assertEquals(VehicleIdentityAnchor.ProtectionMode.TIER3_TWIN_CONFIRMED, tier3ConfirmedDesc.mode());
        assertEquals("同款护栏", tier3ConfirmedDesc.shortBadge());
        assertFalse(tier3ConfirmedDesc.warning());
    }

    @Test
    public void twoWheelStrictlyHidesFourWheelControlsAcrossCockpitGarageDialAndTiles() throws Exception {
        BrandConfig yadea = new BrandConfig(BrandPack.parse(syntheticYadeaRules(), SHA_YADEA_V1));
        long now = 1_735_800_000_000L;

        // Even if live controls or user dial order contain every 4-wheel control (climate, window, trunk, sentry, etc.)
        Map<CarAction, BrandAdapter.Control> allControls = new LinkedHashMap<>();
        allControls.put(CarAction.LOCK, readyControl(401, "s1", "上锁", ControlDirection.LOCK));
        allControls.put(CarAction.UNLOCK, readyControl(401, "s2", "解锁", null));
        allControls.put(CarAction.TRUNK, readyControl(401, "s3", "后备箱", null));
        allControls.put(CarAction.ENGINE, readyControl(401, "s4", "发动机", ControlDirection.OPEN));
        allControls.put(CarAction.FIND, readyControl(401, "s5", "鸣笛寻车", null));
        allControls.put(CarAction.CLIMATE, readyControl(401, "s6", "空调", ControlDirection.OPEN));
        allControls.put(CarAction.CLIMATE_TOGGLE, readyControl(401, "s7", "空调开关", null));
        allControls.put(CarAction.WINDOW_OPEN, readyControl(401, "s8", "开窗", ControlDirection.OPEN));
        allControls.put(CarAction.WINDOW_VENT, readyControl(401, "s9", "通风", ControlDirection.OPEN));
        allControls.put(CarAction.WINDOW_TOGGLE, readyControl(401, "s10", "车窗", null));
        allControls.put(CarAction.DEFROST, readyControl(401, "s11", "除霜", ControlDirection.OPEN));
        allControls.put(CarAction.SUNROOF, readyControl(401, "s12", "天窗", ControlDirection.OPEN));
        allControls.put(CarAction.SENTRY, readyControl(401, "s13", "哨兵模式", ControlDirection.OPEN));

        WearDialConfig.Snapshot pollutedDial = new WearDialConfig.Snapshot(
                WearDialConfig.TextScale.MEDIUM,
                1L,
                new WearDialConfig.BrandProfile(
                        WearDialConfig.CarMode.AUTO,
                        WearDialConfig.HeroMetric.FUEL_KM,
                        true, true, false,
                        List.of("climate", "window_open", "trunk", "lock", "find"),
                        Set.of(),
                        Map.of()));

        VehicleStatus statusWithPollutedFuel = new VehicleStatus(null, 58, 420, 75, 60, "已上锁", now, "10:30");
        PhoneCockpitCard.Model model = PhoneCockpitCard.compileModel(
                yadea, "雅迪冠能", "雅迪冠能", statusWithPollutedFuel,
                pollutedDial, allControls, true, false, true);

        // Hero & energy bars ignore fuel completely on two_wheel
        assertEquals("75", model.heroNumber());
        assertEquals("%", model.heroUnit());
        assertEquals(1, model.energyBars().size());
        assertFalse(model.energyBars().get(0).fuel());

        // Zero four-wheel tiles (climate / window / defrost / sunroof / sentry) and zero "后备箱" label!
        List<CarAction> renderedActions = model.tiles().stream().map(PhoneCockpitCard.TileModel::slotAction).toList();
        assertFalse(renderedActions.contains(CarAction.CLIMATE));
        assertFalse(renderedActions.contains(CarAction.CLIMATE_TOGGLE));
        assertFalse(renderedActions.contains(CarAction.WINDOW_OPEN));
        assertFalse(renderedActions.contains(CarAction.WINDOW_VENT));
        assertFalse(renderedActions.contains(CarAction.WINDOW_TOGGLE));
        assertFalse(renderedActions.contains(CarAction.DEFROST));
        assertFalse(renderedActions.contains(CarAction.SUNROOF));
        assertFalse(renderedActions.contains(CarAction.SENTRY));

        List<String> labels = model.tiles().stream().map(PhoneCockpitCard.TileModel::label).toList();
        assertFalse(labels.contains("空调"));
        assertFalse(labels.contains("开窗"));
        assertFalse(labels.contains("车窗"));
        assertFalse(labels.contains("后备箱"));
        assertTrue("TRUNK carrier on two_wheel must render seat-bucket label",
                labels.contains("开坐垫") || labels.contains("开座桶"));

        // Garage card telemetry summary also strips fuelKm when electric metrics are absent on two_wheel
        VehicleProfile yadeaProfile = new VehicleProfile(
                "veh_yadea1", yadea.id, VehicleType.TWO_WHEEL, "雅迪冠能",
                401, true, "", 1, SHA_YADEA_V1, VehicleIdentityAnchor.EMPTY, true, true, now, now);
        VehicleGarageController.GarageOverviewModel overview = VehicleGarageController.compileOverview(
                List.of(yadeaProfile),
                yadeaProfile.vehicleId(),
                true,
                new VehicleStatus(null, null, 420, null, 60, "已上锁", now, "10:31"),
                null,
                id -> yadea,
                id -> VehicleStatus.EMPTY,
                v -> false,
                null);
        assertFalse("Two-wheel garage card must never display fuel range",
                overview.vehicles().get(0).telemetrySummary().contains("油"));
    }

    // --- Helpers ---

    private static BrandAdapter.Control readyControl(int cardId, String slot, String title, ControlDirection dir) {
        return new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, cardId, 1L, slot, "fp_" + slot,
                        title, dir == ControlDirection.LOCK ? WidgetTree.UNLOCKED : "", dir, null, 0L),
                "", "", title, dir, dir == null);
    }

    private static JSONObject syntheticBydCarRules() throws JSONException {
        return new JSONObject()
                .put("schema", 2)
                .put("id", "BYD")
                .put("name", "比亚迪")
                .put("vehicle_type", "car")
                .put("version", 1)
                .put("minPhoneVersionCode", 200)
                .put("officialVersionName", "9.6.0")
                .put("officialVersion", 90600L)
                .put("packageName", "com.byd.aeri.caranywhere")
                .put("provider", "com.byd.aeri.caranywhere.widget.CarWidgetProvider")
                .put("certificate", VALID_CERT_SHA)
                .put("layout", "widget_byd_medium")
                .put("icon", new JSONObject().put("path", "byd/v1/icon.webp").put("sha256", VALID_CERT_SHA))
                .put("changeNotes", "比亚迪测试规则")
                .put("fields", new JSONObject()
                        .put("vehicleName", "tv_car_name")
                        .put("login", "ll_login")
                        .put("electric", "tv_elec_km")
                        .put("battery", "tv_soc")
                        .put("charge", "tv_charge")
                        .put("motion", "tv_lock")
                        .put("timePolicy", "host_observed"));
    }

    private static JSONObject syntheticNinebotRules(int version) throws JSONException {
        return new JSONObject()
                .put("schema", 2)
                .put("id", "NINEBOT")
                .put("name", "九号出行")
                .put("vehicle_type", "two_wheel")
                .put("version", version)
                .put("minPhoneVersionCode", 218)
                .put("officialVersionName", "6.10.14")
                .put("officialVersion", 610144568L)
                .put("packageName", "cn.ninebot.ninebot")
                .put("provider", "cn.ninebot.device.appWidget.widget.MiddleDeviceAppWidget")
                .put("certificate", VALID_CERT_SHA)
                .put("layout", "middle_device_app_widget")
                .put("icon", new JSONObject().put("path", "ninebot/v" + version + "/icon.webp").put("sha256", VALID_CERT_SHA))
                .put("changeNotes", "九号两轮测试规则")
                .put("fields", new JSONObject()
                        .put("vehicleName", "tv_device_name")
                        .put("vehicleImage", "iv_device_car")
                        .put("login", "ll_login")
                        .put("noCar", "ll_no_device")
                        .put("electric", "tv_range")
                        .put("battery", "tv_battery")
                        .put("motion", "tv_lock_state")
                        .put("timePolicy", "host_observed"))
                .put("controls", new JSONObject()
                        .put("profile", "icon_buttons")
                        .put("vehicleContainer", "rl_content")
                        .put("refresh", "iv_refresh")
                        .put("iconPrefix", "ic_nb_")
                        .put("slots", new JSONArray()
                                .put(new JSONObject().put("container", "btn_1").put("icon", "iv_1"))
                                .put(new JSONObject().put("container", "btn_2").put("icon", "iv_2")))
                        .put("actions", new JSONArray()
                                .put(new JSONObject()
                                        .put("id", "lock")
                                        .put("label", "车锁")
                                        .put("unlock", new JSONArray().put("ic_nb_locked"))
                                        .put("lock", new JSONArray().put("ic_nb_unlocked")))
                                .put(new JSONObject()
                                        .put("id", "seat_open")
                                        .put("label", "开座桶")
                                        .put("tap", new JSONArray().put("ic_nb_seat")))));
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
                                .put(new JSONObject().put("container", "ll_btn3").put("icon", "iv_btn3")))
                        .put("actions", new JSONArray()
                                .put(new JSONObject()
                                        .put("id", "lock")
                                        .put("label", "上锁")
                                        .put("direction", "lock")
                                        .put("tap", new JSONArray().put("ic_yd_lock")))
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
