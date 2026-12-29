package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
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

public final class FordLincolnBendaBrandPackTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static Path brandPacksDir() {
        List<String> candidates = Arrays.asList("../../brand-packs", "../brand-packs", "brand-packs");
        for (int i = 0; i < candidates.size(); i++) {
            Path dir = Paths.get(candidates.get(i));
            if (Files.isDirectory(dir)) {
                return dir;
            }
        }
        throw new IllegalStateException("brand-packs directory not found: " + new File(".").getAbsolutePath());
    }

    private static BrandPack verifySignedPackAndAssets(String slug, int expectedVersion, int expectedMinCode)
            throws Exception {
        Path dir = brandPacksDir();
        byte[] iconBytes = Files.readAllBytes(dir.resolve("assets/" + slug + "/v" + expectedVersion + "/icon.webp"));
        assertTrue(iconBytes.length > 0 && iconBytes.length <= BrandIcons.MAX_BYTES);
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(iconBytes);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        byte[] previewBytes = Files.readAllBytes(
                dir.resolve("assets/" + slug + "/v" + expectedVersion + "/preview.webp"));
        assertTrue(previewBytes.length > 0 && previewBytes.length <= 128 * 1024);
        BrandIcons.ImageInfo previewInfo = BrandIcons.header(previewBytes);
        assertEquals("image/webp", previewInfo.mimeType());
        assertEquals(512, previewInfo.width());
        assertEquals(241, previewInfo.height());

        byte[] rawJson = Files.readAllBytes(dir.resolve(slug + ".json"));
        byte[] signedBytes = Files.readAllBytes(dir.resolve(slug + "-v" + expectedVersion + ".brandpack"));
        JSONObject envelope = new JSONObject(new String(signedBytes, StandardCharsets.UTF_8));
        assertEquals("50d365f3cdc03364", envelope.getString("kid"));

        byte[] rawPayload = java.util.Base64.getDecoder().decode(envelope.getString("payload"));
        String expectedPayloadSha256 = BrandIcons.sha256(rawPayload);
        assertFalse(expectedPayloadSha256.equals(BrandIcons.sha256(signedBytes)));

        JSONObject rules = new JSONObject(new String(rawJson, StandardCharsets.UTF_8));
        assertEquals(2, rules.getInt("schema"));
        assertEquals(expectedVersion, rules.getInt("version"));
        assertEquals(expectedMinCode, rules.getInt("minPhoneVersionCode"));
        assertTrue(rules.getInt("minPhoneVersionCode") <= BuildConfig.VERSION_CODE);

        BrandPack parsed = BrandPack.parse(rules, expectedPayloadSha256);
        BrandPack verified = BrandPackStore.verified(signedBytes);
        assertTrue(verified.hasVerifiedPayload());
        assertEquals(parsed, verified);
        assertEquals(expectedPayloadSha256, verified.payloadSha256());
        assertNotNull(verified.icon());
        assertEquals(slug + "/v" + expectedVersion + "/icon.webp", verified.icon().path());
        assertEquals(BrandIcons.sha256(iconBytes), verified.icon().sha256());
        assertFalse(verified.changeNotes().trim().isEmpty());

        List<String> features = BrandResourceCenter.deriveFeatures(verified);
        BrandCatalog.Entry catalogEntry = new BrandCatalog.Entry(
                slug,
                verified.name(),
                verified.version(),
                verified.minPhoneVersionCode(),
                verified.officialVersionName(),
                verified.officialVersion(),
                slug + "/v" + expectedVersion + "/" + slug + ".brandpack",
                slug + "/v" + expectedVersion + "/icon.webp",
                features,
                "试用",
                verified.packageName(),
                verified.vehicleType(),
                true,
                verified.controls() != null && verified.controls().foregroundLaunch());
        BrandResourceCenter.verifyCatalogMatch(catalogEntry, verified);
        return verified;
    }

    @Test
    public void verifiesFordReadOnlyPackAndRealSnapshotTelemetry() throws Exception {
        BrandPack pack = verifySignedPackAndAssets("ford", 1, 203);
        assertEquals("FORD", pack.id());
        assertEquals("福特派互联", pack.name());
        assertEquals("6.19.0", pack.officialVersionName());
        assertEquals(20850L, pack.officialVersion());
        assertEquals("com.ford.fordpasscn", pack.packageName());
        assertEquals("com.ford.fordpasscn.MiddleHomeWidgetProvider", pack.provider());
        assertEquals("222c72cd8f6e3fc05635be1aded79f0d7450f707df786ec91e07871160d5554b", pack.certificate());
        assertEquals("ford_home_widget_middle", pack.layout());
        assertEquals(VehicleType.CAR, pack.vehicleType());
        assertFalse(pack.isTwoWheel());
        assertFalse(pack.isPureFuelTwoWheel());
        assertNull(pack.controls());
        assertNotNull(pack.owner());
        assertEquals(Collections.singletonList("车况"), BrandResourceCenter.deriveFeatures(pack));

        BrandConfig ford = new BrandConfig(pack);
        assertTrue(ford.readOnly());
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(ford));

        long now = LocalDateTime.of(2026, 12, 29, 0, 20, 0).atZone(ZONE).toInstant().toEpochMilli();
        Map<String, String> texts = new HashMap<String, String>();
        texts.put("tv_mileage", "512");
        texts.put("vehicle_dte_oil_value", "89%");
        texts.put("tv_update_time", "12-29 00:14");
        Set<String> visible = new HashSet<String>(Arrays.asList(
                "rl_vehicle_authed_detail", "tv_mileage", "vehicle_dte_oil_value",
                "vehicle_oil_progress_bar_normal", "tv_update_time", "iv_vehicle"));

        VehicleStatus status = pack.read(
                k -> texts.containsKey(k) ? texts.get(k) : "",
                visible::contains,
                bars -> bars.contains("vehicle_oil_progress_bar_normal") ? Integer.valueOf(89) : null,
                now, ZONE, true);
        assertEquals(Integer.valueOf(512), status.totalKm());
        assertEquals(Integer.valueOf(89), status.fuelPercent());
        assertNull(status.electricPercent());
        assertEquals(LocalDateTime.of(2026, 12, 29, 0, 14, 0).atZone(ZONE).toInstant().toEpochMilli(),
                status.updatedAt());

        // Login prompt or unactivated vehicle prompt blocks reading cleanly
        visible.add("tv_start_ford_trip");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> texts.containsKey(k) ? texts.get(k) : "",
                visible::contains,
                bars -> null,
                now, ZONE, true));
        visible.remove("tv_start_ford_trip");
        visible.add("tv_go_to_activate_vehicle");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> texts.containsKey(k) ? texts.get(k) : "",
                visible::contains,
                bars -> null,
                now, ZONE, true));
    }

    @Test
    public void verifiesLincolnControlPackDisabledIconExclusionVoiceAndBleKey() throws Exception {
        BrandPack pack = verifySignedPackAndAssets("lincoln", 1, 203);
        assertEquals("LINCOLN", pack.id());
        assertEquals("林肯之道", pack.name());
        assertEquals("6.9.0", pack.officialVersionName());
        assertEquals(2020734L, pack.officialVersion());
        assertEquals("com.lincoln.lincolnwaycn", pack.packageName());
        assertEquals("com.lincoln.lincolnwaycn.MiddleHomeWidgetProvider", pack.provider());
        assertEquals("222c72cd8f6e3fc05635be1aded79f0d7450f707df786ec91e07871160d5554b", pack.certificate());
        assertEquals("home_widget_middle", pack.layout());
        assertEquals(VehicleType.CAR, pack.vehicleType());

        LiAuto.Profile controls = pack.controls();
        assertNotNull(controls);
        assertFalse(controls.foregroundLaunch());
        assertEquals("item_active_middle_widget", controls.vehicleContainer());
        assertEquals(Collections.singletonList("home_widget_middle_dark"), controls.alternateLayouts());
        assertEquals("middle_widget_", controls.iconPrefix());
        assertEquals(4, controls.slots().size());

        Map<String, WidgetIcons.Match> icons = controls.icons();
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN),
                icons.get("start_default"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN),
                icons.get("start_default_dark"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.CLOSE),
                icons.get("start_successful"));
        assertEquals(new WidgetIcons.Match(CarAction.UNLOCK, "", null),
                icons.get("unlock_default"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, "", ControlDirection.LOCK),
                icons.get("lock_default"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null),
                icons.get("horn_default"));

        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN),
                controls.matchTextLabel("启动"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.CLOSE),
                controls.matchTextLabel("熄火"));
        assertEquals(new WidgetIcons.Match(CarAction.UNLOCK, "", null),
                controls.matchTextLabel("解锁"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, "", ControlDirection.LOCK),
                controls.matchTextLabel("上锁"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null),
                controls.matchTextLabel("寻车"));

        // Disabled variants must never appear in active icons and must be generated by disabledCandidates
        assertFalse(icons.containsKey("start_disabled"));
        assertFalse(icons.containsKey("start_disabled_dark"));
        List<String> startDis = WidgetIcons.disabledCandidates("start_default");
        assertTrue(startDis.contains("start_disabled"));
        assertTrue(startDis.contains("start_disabled_dark"));
        List<String> unlockDarkDis = WidgetIcons.disabledCandidates("unlock_default_dark");
        assertTrue(unlockDarkDis.contains("unlock_disabled"));
        assertTrue(unlockDarkDis.contains("unlock_disabled_dark"));

        // FB-261228-CLES active widget telemetry replay
        long now = LocalDateTime.of(2026, 12, 28, 18, 10, 0).atZone(ZONE).toInstant().toEpochMilli();
        Map<String, String> texts = new HashMap<String, String>();
        texts.put("tv_active_title_km", "468");
        texts.put("tv_active_title_km_unit", "km");
        texts.put("tv_active_fuel", "76%");
        texts.put("tv_active_lock_status", "已上锁");
        texts.put("tv_active_title_time", "12-28 18:05");
        Set<String> visible = new HashSet<String>(Arrays.asList(
                "item_active_middle_widget", "start_layout", "unlock_layout", "lock_layout", "horn_layout",
                "progress_fuel"));

        VehicleStatus status = pack.read(
                k -> texts.containsKey(k) ? texts.get(k) : "",
                visible::contains,
                bars -> bars.contains("progress_fuel") ? Integer.valueOf(76) : null,
                now, ZONE, true);
        assertEquals(Integer.valueOf(468), status.totalKm());
        assertEquals(Integer.valueOf(76), status.fuelPercent());
        assertEquals("已上锁", status.motion());

        visible.add("item_not_active_middle_widget");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> texts.containsKey(k) ? texts.get(k) : "",
                visible::contains,
                bars -> null,
                now, ZONE, true));

        BrandConfig lincoln = new BrandConfig(pack);
        assertEquals(BrandConfig.LINCOLN_NAMESPACE, lincoln.namespace);
        assertEquals(GenericKeyEligibility.LockMode.SEPARATE_BUTTONS, GenericKeyEligibility.lockMode(lincoln));
        assertTrue(GenericKeyEligibility.supportsBrand(lincoln));
        assertTrue(KeySetupAdvisor.isRecommendedVehicleCandidate(
                lincoln, "Lincoln_Nautilus_BLE", false, true, -62));

        assertTrue(MiHomeVoice.usesDedicatedUnlockButton(lincoln));
        assertEquals(CarAction.UNLOCK, MiHomeVoice.action(lincoln, MiHomeVoice.Command.UNLOCK));
        assertNull(MiHomeVoice.requiredDirection(lincoln, MiHomeVoice.Command.UNLOCK));
        assertEquals(Arrays.asList("车况", "启动", "解锁", "上锁", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(pack));

        MiHomeVoice miHome = new MiHomeVoice();
        VoiceAdapter.Proposal engineOpen = miHome.parse(lincoln, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "l_eng", 1000L, "LINCOLN_EXTERNAL:ENGINE_OPEN", null, null));
        assertNotNull(engineOpen);
        assertEquals(CarAction.ENGINE, engineOpen.action());
        assertEquals(ControlDirection.OPEN, MiHomeVoice.requiredDirection(lincoln, MiHomeVoice.Command.ENGINE_OPEN));
    }

    @Test
    public void verifiesBendaPureFuelTwoWheelPrivacyCockpitGarageWearableAndTaxonomy() throws Exception {
        BrandPack pack = verifySignedPackAndAssets("benda", 1, 250);
        assertEquals("BENDA", pack.id());
        assertEquals("奔达", pack.name());
        assertEquals("1.9.1", pack.officialVersionName());
        assertEquals(10031L, pack.officialVersion());
        assertEquals("com.benda.motor", pack.packageName());
        assertEquals("com.benda.motor.widget.BendaCarWidget4x2Provider", pack.provider());
        assertEquals("36ee46239bc979ca53afe0214145fa5f62158784d4dc6159e7c582c68c88f523", pack.certificate());
        assertEquals("widget_current_car_4x2", pack.layout());
        assertEquals(VehicleType.TWO_WHEEL, pack.vehicleType());
        assertTrue(pack.isTwoWheel());
        assertTrue(pack.isPureFuelTwoWheel());

        LiAuto.Profile controls = pack.controls();
        assertNotNull(controls);
        assertTrue(controls.foregroundLaunch());
        assertEquals("widget_", controls.iconPrefix());
        assertEquals(1, controls.slots().size());
        assertEquals("车辆开关机", controls.actionLabels().get(CarAction.ENGINE));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", null), controls.icons().get("ic_power"));

        // Hybrid/polluted electric + fuel on two_wheel MUST STILL be rejected by schema parser
        JSONObject mixedTwoWheel = new JSONObject(new String(
                Files.readAllBytes(brandPacksDir().resolve("benda.json")), StandardCharsets.UTF_8));
        mixedTwoWheel.getJSONObject("fields").put("battery", "widget_battery_num");
        JSONException mixedErr = assertThrows(JSONException.class, () -> BrandPack.parse(mixedTwoWheel));
        assertTrue(mixedErr.getMessage().contains("燃油字段"));

        // FB-261228-9DW6 real-device replay: bare integer "85" in widget_fuel_value + street GPS in widget_car_address
        long now = LocalDateTime.of(2026, 12, 28, 19, 45, 0).atZone(ZONE).toInstant().toEpochMilli();
        Map<String, String> texts = new HashMap<String, String>();
        texts.put("widget_fuel_value", "85");
        texts.put("widget_fuel_percent", "%");
        texts.put("widget_car_address", "浙江省杭州市临平区运河街道东湖北路88号");
        texts.put("widget_data_time", "更新于 19:42");
        Set<String> visible = new HashSet<String>(Arrays.asList(
                "widget_content_container", "widget_fuel_chip", "widget_fuel_value", "widget_btn_lock",
                "widget_car_image", "widget_car_address", "widget_data_time"));

        VehicleStatus status = pack.read(
                k -> texts.containsKey(k) ? texts.get(k) : "",
                visible::contains,
                bars -> Integer.valueOf(0),
                now, ZONE, true);
        assertEquals(Integer.valueOf(85), status.fuelPercent());
        assertNull(status.electricPercent());
        assertNull(status.totalKm());
        // Privacy redline: street GPS address in widget_car_address must NEVER leak into VehicleStatus.motion()
        assertEquals("", status.motion());

        // Placeholder "--" with default XML ProgressBar 50 must NEVER fabricate a fake 50% fuel reading
        texts.put("widget_fuel_value", "--");
        VehicleStatus dashFuel = pack.read(
                k -> texts.containsKey(k) ? texts.get(k) : "",
                visible::contains,
                bars -> Integer.valueOf(50),
                now, ZONE, true);
        assertEquals(VehicleStatus.EMPTY, dashFuel);

        BrandConfig benda = new BrandConfig(pack);
        assertTrue(benda.isTwoWheel());
        assertTrue(benda.isPureFuelTwoWheel());
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(benda));

        // PhoneCockpitCard renders fuel percentage hero + single fuel bar + "车辆开关机" tile
        Map<CarAction, BrandAdapter.Control> liveControls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        liveControls.put(CarAction.ENGINE, new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, 501, 1L, "widget_btn_lock", "fp_power",
                        "车辆开关机", "", null, null, 0L),
                "", "", "车辆开关机", null, true));
        PhoneCockpitCard.Model cockpit = PhoneCockpitCard.compileModel(
                benda, "金吉拉450", "", status, WearDialConfig.Snapshot.DEFAULT,
                liveControls, true, false, true);
        assertEquals(VehicleType.TWO_WHEEL, cockpit.vehicleType());
        assertEquals("85", cockpit.heroNumber());
        assertEquals("%", cockpit.heroUnit());
        assertEquals("当前油量", cockpit.heroCaption());
        assertEquals(1, cockpit.energyBars().size());
        assertTrue(cockpit.energyBars().get(0).fuel());
        assertEquals(85, cockpit.energyBars().get(0).percent());
        assertEquals(1, cockpit.tiles().size());
        assertEquals("车辆开关机", cockpit.tiles().get(0).label());

        PhoneCockpitCard.Model emptyCockpit = PhoneCockpitCard.compileModel(
                benda, "金吉拉450", "", new VehicleStatus(null, null, null, null, null, "", now, "19:42"),
                WearDialConfig.Snapshot.DEFAULT, liveControls, true, false, true);
        assertEquals("—", emptyCockpit.heroNumber());
        assertEquals("油量 / 续航", emptyCockpit.heroCaption());
        assertTrue(emptyCockpit.energyBars().isEmpty());

        // VehicleGarageController displays "油量 85%" on pure-fuel two-wheel motorcycle
        VehicleProfile bendaProfile = new VehicleProfile(
                "veh_benda1", benda.id, VehicleType.TWO_WHEEL, "金吉拉450",
                501, true, "", 1, pack.payloadSha256(), VehicleIdentityAnchor.EMPTY, true, true, now, now);
        VehicleGarageController.GarageOverviewModel overview = VehicleGarageController.compileOverview(
                Collections.singletonList(bendaProfile),
                bendaProfile.vehicleId(),
                true,
                status,
                null,
                id -> benda,
                id -> VehicleStatus.EMPTY,
                v -> false,
                null);
        assertEquals("油量 85%", overview.vehicles().get(0).telemetrySummary());

        // Wearable wire JSON adapts pure-fuel two-wheel fuelPercent so existing WearDialConfig renders gauge & label
        JSONObject wireReply = new JSONObject()
                .put("mapped", new JSONArray().put("engine"))
                .put("available", new JSONArray().put("engine"))
                .put("controlLabels", new JSONObject().put("engine", "车辆开关机"))
                .put("vehicle", BrandPack.adaptTwoWheelWireVehicleJson(benda, status));
        WearDialConfig.applyToWireReply(benda, WearDialConfig.Snapshot.DEFAULT, wireReply, false, null);
        assertEquals(85, wireReply.getJSONObject("vehicle").getInt("electricPercent"));
        assertFalse(wireReply.getJSONObject("vehicle").has("fuelPercent"));
        assertEquals("车辆开关机", wireReply.getJSONObject("controlLabels").getString("engine"));

        // MiHomeVoice & MiHomeCommandList expose BENDA_EXTERNAL:ENGINE as "车辆开关机"
        assertEquals(Arrays.asList("车况", ForegroundLaunchPolicy.FEATURE_TAG, "车辆开关机", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(pack));
        MiHomeCommandList.Snapshot cmdSnapshot = MiHomeCommandList.read(
                benda, 501, true, Collections.singleton("widget_btn_lock"), liveControls);
        boolean foundBendaEngine = false;
        for (int i = 0; i < cmdSnapshot.rows().size(); i++) {
            MiHomeCommandList.Row row = cmdSnapshot.rows().get(i);
            if ("BENDA_EXTERNAL:ENGINE".equals(row.code())) {
                assertEquals("车辆开关机", row.label());
                assertEquals("已配置", row.status());
                foundBendaEngine = true;
            }
        }
        assertTrue(foundBendaEngine);

        // BrandDirectory taxonomy & offline lookup
        assertEquals(BrandDirectory.GROUP_FORD,
                BrandDirectory.resolveMeta("ford", "福特派互联", "com.ford.fordpasscn").group());
        assertEquals(BrandDirectory.GROUP_FORD,
                BrandDirectory.resolveMeta("lincoln", "林肯之道", "com.lincoln.lincolnwaycn").group());
        assertEquals(BrandDirectory.GROUP_TWO_WHEEL,
                BrandDirectory.resolveMeta("benda", "奔达", "com.benda.motor", VehicleType.TWO_WHEEL).group());
        assertNotNull(BrandDirectory.findExistingBrandByPackage(
                "com.ford.fordpasscn", BrandConfig.options(), Collections.<BrandConfig>emptyList(),
                Collections.<BrandCatalog.Entry>emptyList()));
        assertNotNull(BrandDirectory.findExistingBrandByPackage(
                "com.lincoln.lincolnwaycn", BrandConfig.options(), Collections.<BrandConfig>emptyList(),
                Collections.<BrandCatalog.Entry>emptyList()));
        assertNotNull(BrandDirectory.findExistingBrandByPackage(
                "com.benda.motor", BrandConfig.options(), Collections.<BrandConfig>emptyList(),
                Collections.<BrandCatalog.Entry>emptyList()));
    }
}
