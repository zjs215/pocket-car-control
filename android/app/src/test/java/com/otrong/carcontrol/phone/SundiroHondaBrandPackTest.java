package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class SundiroHondaBrandPackTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static File brandPacksDir() {
        List<String> candidates = Arrays.asList("../../brand-packs", "../brand-packs", "brand-packs");
        for (int i = 0; i < candidates.size(); i++) {
            File dir = new File(candidates.get(i));
            if (dir.isDirectory()) return dir;
        }
        throw new IllegalStateException("brand-packs directory not found: " + new File(".").getAbsolutePath());
    }

    private static byte[] readBytes(File file) throws IOException {
        return Files.readAllBytes(file.toPath());
    }

    @Test
    public void verifiesSignedPackAssetsOfficialCertContinuityAndTwoWheelTaxonomy() throws Exception {
        File dir = brandPacksDir();
        byte[] iconBytes = readBytes(new File(dir, "assets/sundirohonda/v1/icon.webp"));
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(iconBytes);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        byte[] previewBytes = readBytes(new File(dir, "assets/sundirohonda/v1/preview.webp"));
        assertTrue(previewBytes.length > 0 && previewBytes.length <= BrandIcons.MAX_BYTES);
        assertEquals("RIFF", new String(previewBytes, 0, 4, StandardCharsets.US_ASCII));
        assertEquals("WEBP", new String(previewBytes, 8, 4, StandardCharsets.US_ASCII));

        byte[] rawJsonBytes = readBytes(new File(dir, "sundirohonda.json"));
        JSONObject rawRules = new JSONObject(new String(rawJsonBytes, StandardCharsets.UTF_8));
        byte[] signedBytes = readBytes(new File(dir, "sundirohonda-v1.brandpack"));
        JSONObject envelope = new JSONObject(new String(signedBytes, StandardCharsets.UTF_8));
        assertEquals("50d365f3cdc03364", envelope.getString("kid"));
        byte[] rawPayload = java.util.Base64.getDecoder().decode(envelope.getString("payload"));
        String expectedPayloadSha256 = BrandIcons.sha256(rawPayload);
        BrandPack pack = BrandPackStore.verified(signedBytes);

        assertEquals("SUNDIROHONDA", pack.id());
        assertEquals("新大洲本田", pack.name());
        assertEquals(1, pack.version());
        assertEquals(267, pack.minPhoneVersionCode());
        assertEquals("2.0.1", pack.officialVersionName());
        assertEquals(26122901L, pack.officialVersion());
        assertEquals("com.sundirohonda.app", pack.packageName());
        assertEquals("com.sundirohonda.app.widget.VehicleWidgetProviderMedium", pack.provider());
        assertEquals("9f5518da973cf1bf3d333afcc051884f985ee1a6ed490e0fa3b4372d3c33de75", pack.certificate());
        assertEquals("widget_vehicle_medium", pack.layout());
        assertEquals(VehicleType.TWO_WHEEL, pack.vehicleType());
        assertTrue(pack.isTwoWheel());
        assertTrue(pack.dualPowertrain());
        assertFalse(pack.isPureFuelTwoWheel());
        assertEquals("tv_fuel_total", pack.fuelTotal());
        assertEquals(BrandIcons.sha256(iconBytes), pack.icon().sha256());
        assertTrue(pack.hasVerifiedPayload());
        assertEquals(expectedPayloadSha256, pack.payloadSha256());
        assertEquals(BrandPack.parse(rawRules, expectedPayloadSha256), pack);

        // Matches 4x2 normal, 2x2 small, and logged-out/unbound empty layouts
        assertTrue(pack.matchesLayout("widget_vehicle_medium"));
        assertTrue(pack.matchesLayout("widget_vehicle_small"));
        assertTrue(pack.matchesLayout("widget_vehicle_medium_empty"));
        assertTrue(pack.matchesLayout("widget_vehicle_small_empty"));
        assertFalse(pack.matchesLayout("widget_map_default"));

        // Official cert continuity: v2.0.1 (26122901) MATCHED and probe users' v2.0.0 (26122701) VERSION_MISMATCH are both trusted
        assertTrue(pack.evaluateOfficialState(true, true, 26122901L, "2.0.1").trusted());
        assertEquals(BrandPack.OfficialStatus.MATCHED,
                pack.evaluateOfficialState(true, true, 26122901L, "2.0.1").status());
        assertTrue(pack.evaluateOfficialState(true, true, 26122701L, "2.0.0").trusted());
        assertEquals(BrandPack.OfficialStatus.VERSION_MISMATCH,
                pack.evaluateOfficialState(true, true, 26122701L, "2.0.0").status());
        assertFalse(pack.evaluateOfficialState(true, false, 26122901L, "2.0.1").trusted());

        // Registered in active-brands.json and classified strictly into GROUP_TWO_WHEEL (never four-wheel GROUP_HONDA)
        JSONObject activeBrands = new JSONObject(new String(
                readBytes(new File(dir, "active-brands.json")), StandardCharsets.UTF_8));
        JSONArray brandsArr = activeBrands.getJSONArray("brands");
        boolean foundInActive = false;
        for (int i = 0; i < brandsArr.length(); i++) {
            if ("sundirohonda".equals(brandsArr.getString(i))) {
                foundInActive = true;
                break;
            }
        }
        assertTrue("sundirohonda must be listed in active-brands.json", foundInActive);

        assertEquals(BrandDirectory.GROUP_TWO_WHEEL,
                BrandDirectory.resolveMeta("sundirohonda", "新大洲本田", "com.sundirohonda.app", VehicleType.TWO_WHEEL).group());
        assertEquals(BrandDirectory.GROUP_TWO_WHEEL,
                BrandDirectory.resolveMeta("unknown_sdh", "新大洲本田", "com.sundirohonda.app", VehicleType.CAR).group());
        BrandDirectory.ExistingBrandMatch offlineMatch = BrandDirectory.findExistingBrandByPackage(
                "com.sundirohonda.app", BrandConfig.options(),
                Collections.<BrandConfig>emptyList(), Collections.<BrandCatalog.Entry>emptyList());
        assertNotNull(offlineMatch);
        assertEquals("sundirohonda", offlineMatch.slug());
        assertEquals(BrandDirectory.GROUP_TWO_WHEEL, offlineMatch.group());
    }

    @Test
    public void replaysFuelAndElectricTelemetryCrossDayDatesUnignitedDaysAndPrivacyGuards() throws Exception {
        BrandPack pack = BrandPackStore.verified(readBytes(new File(brandPacksDir(), "sundirohonda-v1.brandpack")));
        BrandConfig brand = new BrandConfig(pack);
        long now = LocalDateTime.of(2026, 12, 30, 14, 30, 0).atZone(ZONE).toInstant().toEpochMilli();

        // 1. K5BH real-device replay: fuel scooter same-day "更新于 14:12", 2/6 fuel bars -> 33%, street GPS isolated
        Map<String, String> k5bhTexts = new HashMap<String, String>();
        k5bhTexts.put("tv_vehicle_name", "NS125LA");
        k5bhTexts.put("tv_fuel_val", "2");
        k5bhTexts.put("tv_fuel_total", "/6");
        k5bhTexts.put("tv_location_text", "上海市青浦区嘉松中路188号新大洲本田园区");
        k5bhTexts.put("tv_update_time", "更新于 14:12");
        Set<String> fuelVisible = new HashSet<String>(Arrays.asList(
                "widget_root", "ll_bottom_actions", "btn_action_unlock", "btn_action_find",
                "tv_vehicle_name", "ll_fuel_val", "ll_fuel_valid", "tv_fuel_val", "tv_fuel_total",
                "iv_meter", "tv_location_text", "tv_update_time", "iv_vehicle_image"));

        VehicleStatus k5bhStatus = pack.read(
                k -> k5bhTexts.containsKey(k) ? k5bhTexts.get(k) : "",
                fuelVisible::contains,
                bars -> null,
                now, ZONE, true);
        assertEquals(Integer.valueOf(33), k5bhStatus.fuelPercent());
        assertNull(k5bhStatus.electricPercent());
        assertNull(k5bhStatus.electricKm());
        assertEquals("", k5bhStatus.motion());
        assertEquals("更新于 14:12", k5bhStatus.updatedLabel());
        assertTrue(brand.usesFuelTwoWheelPresentation(k5bhStatus));

        // 2. LBAG / GT3G real-device replay: cross-day date-only "更新于 12月29日", 5/6 fuel bars -> 83%
        long sameDayEvening = LocalDateTime.of(2026, 12, 29, 20, 55, 0).atZone(ZONE).toInstant().toEpochMilli();
        k5bhTexts.put("tv_fuel_val", "5");
        k5bhTexts.put("tv_update_time", "更新于 12月29日");
        VehicleStatus lbagStatus = pack.read(
                k -> k5bhTexts.containsKey(k) ? k5bhTexts.get(k) : "",
                fuelVisible::contains,
                bars -> null,
                now, ZONE, true);
        assertEquals(Integer.valueOf(83), lbagStatus.fuelPercent());
        assertEquals("更新于 12月29日", lbagStatus.updatedLabel());
        assertTrue("Cross-day date-only stamp must not roll back behind 12-29 20:55 reading",
                lbagStatus.updatedAt() >= sameDayEvening && lbagStatus.updatedAt() <= now);

        // Cross-year January replay ("更新于 12月29日" observed on 2027-01-02 resolves to 2026-12-29, never future 2027)
        long janNow = LocalDateTime.of(2027, 1, 2, 10, 0, 0).atZone(ZONE).toInstant().toEpochMilli();
        VehicleStatus crossYearStatus = pack.read(
                k -> k5bhTexts.containsKey(k) ? k5bhTexts.get(k) : "",
                fuelVisible::contains,
                bars -> null,
                janNow, ZONE, true);
        assertEquals(Integer.valueOf(83), crossYearStatus.fuelPercent());
        assertEquals(LocalDateTime.of(2026, 12, 29, 23, 59, 0).atZone(ZONE).toInstant().toEpochMilli(),
                crossYearStatus.updatedAt());

        // 3. Long-unignited ">= 7 days" format ("7天未点火") from VehicleWidgetDataManager.formatUpdateText
        k5bhTexts.put("tv_fuel_val", "0");
        k5bhTexts.put("tv_update_time", "7天未点火");
        VehicleStatus unignitedStatus = pack.read(
                k -> k5bhTexts.containsKey(k) ? k5bhTexts.get(k) : "",
                fuelVisible::contains,
                bars -> null,
                now, ZONE, true);
        assertEquals("0/6 tank must parse to 0% rather than null", Integer.valueOf(0), unignitedStatus.fuelPercent());
        assertEquals("7天未点火", unignitedStatus.updatedLabel());
        assertTrue(unignitedStatus.updatedAt() > 0L && unignitedStatus.updatedAt() < now);
        assertTrue(BrandPack.hasRelativeTimestampPrecision("7天未点火"));
        assertTrue(BrandPack.hasRelativeTimestampPrecision("更新于 12月29日"));

        // 4. Invalid fuel "-/-" (ll_fuel_valid hidden -> tv_fuel_val & tv_fuel_total empty) must not fabricate fuel
        Map<String, String> invalidFuelTexts = new HashMap<String, String>();
        invalidFuelTexts.put("tv_vehicle_name", "NS125LA");
        invalidFuelTexts.put("tv_update_time", "更新于 14:12");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> invalidFuelTexts.containsKey(k) ? invalidFuelTexts.get(k) : "",
                fuelVisible::contains,
                bars -> null,
                now, ZONE, true, false));
        VehicleStatus boundNeutral = pack.read(
                k -> invalidFuelTexts.containsKey(k) ? invalidFuelTexts.get(k) : "",
                fuelVisible::contains,
                bars -> null,
                now, ZONE, true, true);
        assertTrue(boundNeutral.updatedAt() > 0L);
        assertNull(boundNeutral.fuelPercent());

        // 5. Electric scooter parked (ll_electric_val visible, ll_charging hidden) & charging (ll_charging visible)
        Map<String, String> evTexts = new HashMap<String, String>();
        evTexts.put("tv_vehicle_name", "U-GO");
        evTexts.put("tv_mileage_val", "52");
        evTexts.put("tv_update_time", "更新于 14:25");
        Set<String> evVisible = new HashSet<String>(Arrays.asList(
                "widget_root", "ll_bottom_actions", "btn_action_unlock", "btn_action_fortify", "btn_action_find",
                "tv_vehicle_name", "ll_electric_val", "tv_mileage_val", "iv_meter", "tv_update_time"));
        VehicleStatus evParked = pack.read(
                k -> evTexts.containsKey(k) ? evTexts.get(k) : "",
                evVisible::contains,
                bars -> null,
                now, ZONE, true);
        assertEquals(Integer.valueOf(52), evParked.electricKm());
        assertNull(evParked.electricPercent());
        assertNull(evParked.fuelPercent());
        assertEquals("", evParked.motion());
        assertFalse(brand.usesFuelTwoWheelPresentation(evParked));

        evTexts.put("tv_charging_text", "充电中");
        evTexts.put("tv_charging_percent", "78");
        evVisible.add("ll_charging");
        evVisible.add("tv_charging_text");
        evVisible.add("tv_charging_percent");
        VehicleStatus evCharging = pack.read(
                k -> evTexts.containsKey(k) ? evTexts.get(k) : "",
                evVisible::contains,
                bars -> null,
                now, ZONE, true);
        assertEquals(Integer.valueOf(52), evCharging.electricKm());
        assertEquals(Integer.valueOf(78), evCharging.electricPercent());
        assertEquals("充电中", evCharging.motion());
        assertFalse(brand.usesFuelTwoWheelPresentation(evCharging));

        // 6. Empty layout (btn_empty_action visible) is cleanly intercepted as login_or_nocar_overlay
        Set<String> emptyVisible = new HashSet<String>(Arrays.asList("widget_root", "btn_empty_action"));
        Map<String, String> emptyTexts = Collections.singletonMap("btn_empty_action", "注册/登录");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> emptyTexts.containsKey(k) ? emptyTexts.get(k) : "",
                emptyVisible::contains,
                bars -> null,
                now, ZONE, true, true));
        assertEquals("login_or_nocar_overlay", pack.diagnoseEmpty(
                k -> emptyTexts.containsKey(k) ? emptyTexts.get(k) : "",
                emptyVisible::contains,
                bars -> null,
                now, ZONE, true, true));

        // 7. Schema guard: four-wheel car pack cannot declare dualPowertrain: true
        JSONObject badCarDual = new JSONObject(new String(
                readBytes(new File(brandPacksDir(), "sundirohonda.json")), StandardCharsets.UTF_8));
        badCarDual.put("vehicle_type", "car");
        assertThrows(JSONException.class, () -> BrandPack.parse(badCarDual));
    }

    @Test
    public void verifiesDirectionalUnlockDoubleTapTransientNoticesCockpitGarageRearAndVoice() throws Exception {
        BrandPack pack = BrandPackStore.verified(readBytes(new File(brandPacksDir(), "sundirohonda-v1.brandpack")));
        BrandConfig brand = new BrandConfig(pack);
        LiAuto.Profile controls = pack.controls();
        assertNotNull(controls);
        assertFalse(controls.foregroundLaunch());
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(brand));

        // 1. Directional double-tap confirm: ONLY power_on:open ("解锁" -> "确认解锁" within 3000ms official window)
        // requires tap #2; power_on:close ("上锁"), lock ("设防"/"撤防"), and find ("寻车") are single-tap!
        assertTrue(brand.requiresDoubleTapConfirm(CarAction.ENGINE, ControlDirection.OPEN));
        assertTrue(brand.requiresSecondTap(CarAction.ENGINE, ControlDirection.OPEN));
        assertEquals(450L, brand.secondTapMinDelayMs(CarAction.ENGINE, ControlDirection.OPEN));
        assertEquals(2_400L, brand.secondTapTimeoutMs(CarAction.ENGINE, ControlDirection.OPEN));

        assertFalse(brand.requiresDoubleTapConfirm(CarAction.ENGINE, ControlDirection.CLOSE));
        assertFalse(brand.requiresSecondTap(CarAction.ENGINE, ControlDirection.CLOSE));
        assertEquals(0L, brand.secondTapMinDelayMs(CarAction.ENGINE, ControlDirection.CLOSE));

        assertFalse(brand.requiresSecondTap(CarAction.LOCK, ControlDirection.LOCK));
        assertFalse(brand.requiresSecondTap(CarAction.LOCK, ControlDirection.UNLOCK));
        assertFalse(brand.requiresSecondTap(CarAction.FIND, null));

        // 2. Slot label matching & double-tap readiness across "解锁" -> "确认解锁" transition
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN),
                controls.matchTextLabel("解锁"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN),
                controls.matchTextLabel("确认解锁"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.CLOSE),
                controls.matchTextLabel("上锁"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                controls.matchTextLabel("撤防"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                controls.matchTextLabel("设防"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null),
                controls.matchTextLabel("寻车"));
        assertNull("Projection jump button must never map to any CarAction", controls.matchTextLabel("投屏"));

        BrandAdapter.Target tap1Target = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 601, 10L, "btn_action_unlock", "fp_unlock_step1",
                "开启电源", "", ControlDirection.OPEN, null, 0L);
        BrandAdapter.Control tap2ReadyControl = new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, 601, 11L, "btn_action_unlock", "fp_confirm_step2",
                        "开启电源", "", ControlDirection.OPEN, null, 0L),
                "", "", "", ControlDirection.OPEN, false);
        assertEquals(GalaxyWidgets.SecondTapOutcome.CLICKED_SECOND_TAP,
                GalaxyWidgets.evaluateDoubleTapReadiness(tap1Target, false, tap2ReadyControl, "NS125LA", "NS125LA"));

        // 3. Transient 5s orange notices on tv_update_time & Vivo "执行中…" slot loading guard
        List<String> officialNotices = Arrays.asList(
                "解锁成功", "上锁成功", "设防成功", "撤防成功", "寻车指令已发送",
                "操作成功", "操作失败，请重试", "操作超时，请重试",
                "网络异常，请检查网络", "车辆服务已过期",
                "车辆启动中，无法设防", "车辆启动中，无法寻车");
        for (int i = 0; i < officialNotices.size(); i++) {
            String notice = officialNotices.get(i);
            assertTrue("Official transient notice must preserve telemetry: " + notice,
                    WidgetTree.isTransientTimeTipText(notice));
        }
        assertTrue(WidgetTree.isSlotActionLoadingText("执行中…"));
        assertTrue(WidgetTree.isSlotActionLoadingText("执行中..."));

        // 4. PhoneCockpitCard, VehicleGarageController, XiaomiRearScreenModel & Wearable Wire JSON for BOTH powertrains
        long now = LocalDateTime.of(2026, 12, 30, 14, 30, 0).atZone(ZONE).toInstant().toEpochMilli();
        Map<CarAction, BrandAdapter.Control> fuelControls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        fuelControls.put(CarAction.ENGINE, new BrandAdapter.Control(tap1Target, "", "", "", ControlDirection.OPEN, false));
        fuelControls.put(CarAction.FIND, new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, 601, 10L, "btn_action_find", "fp_find",
                        "寻车", "", null, null, 0L),
                "", "", "", null, true));

        VehicleStatus fuelReading = new VehicleStatus(null, null, null, null, Integer.valueOf(33), "", now, "更新于 12月29日");
        PhoneCockpitCard.Model fuelCockpit = PhoneCockpitCard.compileModel(
                brand, "NS125LA", "", fuelReading, WearDialConfig.Snapshot.DEFAULT,
                fuelControls, true, false, true);
        assertEquals("33", fuelCockpit.heroNumber());
        assertEquals("%", fuelCockpit.heroUnit());
        assertEquals("当前油量", fuelCockpit.heroCaption());
        assertEquals(1, fuelCockpit.energyBars().size());
        assertTrue(fuelCockpit.energyBars().get(0).fuel());
        assertEquals(33, fuelCockpit.energyBars().get(0).percent());

        XiaomiRearScreenModel.LensRingsSpec fuelRings = XiaomiRearScreenModel.resolveLensRings(
                XiaomiRearScreenModel.LensRingMode.AUTO, VehicleType.TWO_WHEEL, fuelReading, fuelCockpit);
        assertTrue(fuelRings.bottomRing().hasProgress());
        assertEquals(33, fuelRings.bottomRing().percent());

        VehicleProfile fuelProfile = new VehicleProfile(
                "veh_sdh_fuel", brand.id, VehicleType.TWO_WHEEL, "NS125LA",
                601, true, "", 1, pack.payloadSha256(), VehicleIdentityAnchor.EMPTY, true, true, now, now);
        VehicleGarageController.GarageOverviewModel fuelOverview = VehicleGarageController.compileOverview(
                Collections.singletonList(fuelProfile), fuelProfile.vehicleId(), true, fuelReading, null,
                id -> brand, id -> VehicleStatus.EMPTY, v -> false, null);
        assertEquals("油量 33%", fuelOverview.vehicles().get(0).telemetrySummary());

        JSONObject fuelWire = BrandPack.adaptTwoWheelWireVehicleJson(brand, fuelReading);
        assertEquals(33, fuelWire.getInt("electricPercent"));

        VehicleStatus evReading = new VehicleStatus(null, Integer.valueOf(52), null, Integer.valueOf(78), null, "充电中", now, "更新于 14:25");
        PhoneCockpitCard.Model evCockpit = PhoneCockpitCard.compileModel(
                brand, "U-GO", "", evReading, WearDialConfig.Snapshot.DEFAULT,
                fuelControls, true, false, true);
        assertEquals("78", evCockpit.heroNumber());
        assertEquals("%", evCockpit.heroUnit());
        assertEquals("当前电量 · 预估续航 52 km", evCockpit.heroCaption());
        assertFalse(evCockpit.energyBars().get(0).fuel());

        // 5. Features & MiHomeVoice (SUNDIROHONDA_EXTERNAL)
        assertEquals(Arrays.asList("车况", "电源", "车锁", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(pack));
        assertTrue(MiHomeVoice.enabled(BrandConfig.SUNDIROHONDA_NAMESPACE, MiHomeVoice.Command.ENGINE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.SUNDIROHONDA_NAMESPACE, MiHomeVoice.Command.ENGINE_OPEN));
        assertTrue(MiHomeVoice.enabled(BrandConfig.SUNDIROHONDA_NAMESPACE, MiHomeVoice.Command.ENGINE_CLOSE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.SUNDIROHONDA_NAMESPACE, MiHomeVoice.Command.LOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.SUNDIROHONDA_NAMESPACE, MiHomeVoice.Command.UNLOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.SUNDIROHONDA_NAMESPACE, MiHomeVoice.Command.FIND));
        assertFalse(MiHomeVoice.enabled(BrandConfig.SUNDIROHONDA_NAMESPACE, MiHomeVoice.Command.CLIMATE));

        // 6. SnapshotRedactor preserves two-wheel control & status phrases
        assertEquals("确认解锁", SnapshotRedactor.redactText("确认解锁"));
        assertEquals("设防", SnapshotRedactor.redactText("设防"));
        assertEquals("撤防", SnapshotRedactor.redactText("撤防"));
        assertEquals("<NUM:1>天未点火", SnapshotRedactor.redactText("7天未点火"));
    }
}
