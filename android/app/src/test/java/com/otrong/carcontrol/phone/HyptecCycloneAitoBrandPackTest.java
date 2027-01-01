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
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class HyptecCycloneAitoBrandPackTest {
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

    private static BrandPack assertSignedPack(
            String slug,
            String expectedId,
            String expectedName,
            int expectedMinCode,
            String expectedVersionName,
            long expectedOfficialVersion,
            String expectedPackage,
            String expectedProvider,
            String expectedCert,
            String expectedLayout,
            VehicleType expectedType) throws Exception {
        File dir = brandPacksDir();
        byte[] iconBytes = readBytes(new File(dir, "assets/" + slug + "/v1/icon.webp"));
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(iconBytes);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        byte[] previewBytes = readBytes(new File(dir, "assets/" + slug + "/v1/preview.webp"));
        assertTrue(previewBytes.length > 0 && previewBytes.length <= BrandIcons.MAX_BYTES);
        assertEquals("RIFF", new String(previewBytes, 0, 4, StandardCharsets.US_ASCII));
        assertEquals("WEBP", new String(previewBytes, 8, 4, StandardCharsets.US_ASCII));

        byte[] rawJsonBytes = readBytes(new File(dir, slug + ".json"));
        JSONObject rawRules = new JSONObject(new String(rawJsonBytes, StandardCharsets.UTF_8));
        byte[] signedBytes = readBytes(new File(dir, slug + "-v1.brandpack"));
        JSONObject envelope = new JSONObject(new String(signedBytes, StandardCharsets.UTF_8));
        assertEquals("50d365f3cdc03364", envelope.getString("kid"));
        byte[] rawPayload = java.util.Base64.getDecoder().decode(envelope.getString("payload"));
        String expectedPayloadSha256 = BrandIcons.sha256(rawPayload);

        BrandPack pack = BrandPackStore.verified(signedBytes);
        assertEquals(expectedId, pack.id());
        assertEquals(expectedName, pack.name());
        assertEquals(1, pack.version());
        assertEquals(expectedMinCode, pack.minPhoneVersionCode());
        assertEquals(expectedVersionName, pack.officialVersionName());
        assertEquals(expectedOfficialVersion, pack.officialVersion());
        assertEquals(expectedPackage, pack.packageName());
        assertEquals(expectedProvider, pack.provider());
        assertEquals(expectedCert, pack.certificate());
        assertEquals(expectedLayout, pack.layout());
        assertEquals(expectedType, pack.vehicleType());
        assertEquals(BrandIcons.sha256(iconBytes), pack.icon().sha256());
        assertTrue(pack.hasVerifiedPayload());
        assertEquals(expectedPayloadSha256, pack.payloadSha256());
        assertEquals(BrandPack.parse(rawRules, expectedPayloadSha256), pack);

        JSONObject activeBrands = new JSONObject(new String(
                readBytes(new File(dir, "active-brands.json")), StandardCharsets.UTF_8));
        JSONArray arr = activeBrands.getJSONArray("brands");
        boolean found = false;
        for (int i = 0; i < arr.length(); i++) {
            if (slug.equals(arr.getString(i))) {
                found = true;
                break;
            }
        }
        assertTrue(slug + " must be registered in active-brands.json", found);
        return pack;
    }

    @Test
    public void hyptecPackMatchesSnapshotsEvAndErevTelemetryAndSilentBroadcastActions() throws Exception {
        BrandPack pack = assertSignedPack(
                "hyptec",
                "HYPTEC",
                "广汽昊铂",
                203,
                "1.9.4",
                120L,
                "com.aion.hyperapp",
                "com.ds.widget.widget.VehicleLargeWidget",
                "977f4e0165317f06e0dec25404a40c9b71ef7c55e1855b8c94d5bdae23928743",
                "widget_4x4",
                VehicleType.CAR);

        assertFalse(pack.controls().foregroundLaunch());
        assertTrue(pack.matchesLayout("widget_4x4"));
        assertTrue(pack.matchesLayout("widget_4x2"));
        assertFalse(pack.matchesLayout("widget_2x2"));

        // Taxonomy & published registry lookup
        BrandDirectory.BrandMeta meta = BrandDirectory.resolveMeta(
                "hyptec", "广汽昊铂", "com.aion.hyperapp", VehicleType.CAR);
        assertEquals(BrandDirectory.GROUP_GAC, meta.group());
        BrandDirectory.ExistingBrandMatch existing = BrandDirectory.findExistingBrandByPackage(
                "com.aion.hyperapp", Collections.<BrandConfig>emptyList(),
                Collections.<BrandConfig>emptyList(), Collections.<BrandCatalog.Entry>emptyList());
        assertNotNull(existing);
        assertEquals("hyptec", existing.slug());

        long now = LocalDateTime.of(2026, 12, 31, 15, 0)
                .atZone(ZONE).toInstant().toEpochMilli();

        // 1. Pure EV snapshot (A6KP / PL6H / B6RT): ll_single_charge visible, tv_address strictly ignored
        final Map<String, String> evTexts = new HashMap<String, String>();
        evTexts.put("tv_logo", "昊铂GT");
        evTexts.put("tv_range", "510");
        evTexts.put("tv_km", "km");
        evTexts.put("tv_single_percent", "71%");
        evTexts.put("tv_refresh_time", "14:22");
        evTexts.put("tv_address", "广州市番禺区某私密停车位置");
        final Set<String> evVisible = new HashSet<String>(Arrays.asList(
                "ll_content", "tv_logo", "tv_range", "tv_km", "tv_single_percent",
                "progressSingleBarCharge", "tv_refresh_time", "ll_refresh", "ic_setting",
                "btn_wrapper_1", "icon_1", "btn_wrapper_2", "icon_2",
                "btn_wrapper_3", "icon_3", "btn_wrapper_4", "icon_4"));
        VehicleStatus evStatus = pack.read(
                new java.util.function.Function<String, String>() {
                    @Override public String apply(String k) {
                        String v = evTexts.get(k);
                        return v == null ? "" : v;
                    }
                },
                new java.util.function.Predicate<String>() {
                    @Override public boolean test(String k) { return evVisible.contains(k); }
                },
                new java.util.function.Function<List<String>, Integer>() {
                    @Override public Integer apply(List<String> bars) {
                        return bars.contains("progressSingleBarCharge") ? Integer.valueOf(71) : null;
                    }
                },
                now, ZONE, true);
        assertEquals(Integer.valueOf(510), evStatus.totalKm());
        assertEquals(Integer.valueOf(71), evStatus.electricPercent());
        assertNull(evStatus.fuelPercent());
        assertFalse(evStatus.motion().contains("广州市"));

        // 2. EREV dual-energy mode (昊铂 HL 增程版): ll_percent visible with tv_charge_percent + tv_oil_percent
        final Map<String, String> erevTexts = new HashMap<String, String>();
        erevTexts.put("tv_logo", "昊铂HL");
        erevTexts.put("tv_range", "860");
        erevTexts.put("tv_km", "km");
        erevTexts.put("tv_charge_percent", "62%");
        erevTexts.put("tv_oil_percent", "75%");
        erevTexts.put("tv_refresh_time", "12/31 14:35");
        final Set<String> erevVisible = new HashSet<String>(Arrays.asList(
                "ll_content", "tv_logo", "tv_range", "tv_km", "tv_charge_percent",
                "tv_oil_percent", "tv_refresh_time"));
        VehicleStatus erevStatus = pack.read(
                new java.util.function.Function<String, String>() {
                    @Override public String apply(String k) {
                        String v = erevTexts.get(k);
                        return v == null ? "" : v;
                    }
                },
                new java.util.function.Predicate<String>() {
                    @Override public boolean test(String k) { return erevVisible.contains(k); }
                },
                new java.util.function.Function<List<String>, Integer>() {
                    @Override public Integer apply(List<String> bars) { return null; }
                },
                now, ZONE, true);
        assertEquals(Integer.valueOf(860), erevStatus.totalKm());
        assertEquals(Integer.valueOf(62), erevStatus.electricPercent());
        assertEquals(Integer.valueOf(75), erevStatus.fuelPercent());

        // 3. Initial frame before refresh (LGHL rev=1: tv_refresh_time empty) -> EMPTY
        evTexts.put("tv_refresh_time", "");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                new java.util.function.Function<String, String>() {
                    @Override public String apply(String k) {
                        String v = evTexts.get(k);
                        return v == null ? "" : v;
                    }
                },
                new java.util.function.Predicate<String>() {
                    @Override public boolean test(String k) { return evVisible.contains(k); }
                },
                new java.util.function.Function<List<String>, Integer>() {
                    @Override public Integer apply(List<String> bars) { return Integer.valueOf(0); }
                },
                now, ZONE, true));

        // 4. Verified core 5 control actions & MiHomeVoice namespace
        Map<String, WidgetIcons.Match> icons = pack.controls().icons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("lock_select"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                icons.get("lock_off"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
                icons.get("fan_select"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE),
                icons.get("fan_off"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN),
                icons.get("trunk_select"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE),
                icons.get("trunk_off"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", null),
                icons.get("window_select"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", null),
                icons.get("window_off"));
        assertEquals(CarAction.FIND, icons.get("find_car").action());
        assertTrue(MiHomeVoice.enabled(BrandConfig.HYPTEC_NAMESPACE, MiHomeVoice.Command.UNLOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.HYPTEC_NAMESPACE, MiHomeVoice.Command.WINDOW_TOGGLE));
        assertFalse(MiHomeVoice.enabled(BrandConfig.HYPTEC_NAMESPACE, MiHomeVoice.Command.SUNROOF));
    }

    @Test
    public void cycloneTwoWheelPackParsesPrefixedFuelWithoutOdoAndDedicatedSilentUnlock() throws Exception {
        BrandPack pack = assertSignedPack(
                "cyclone",
                "CYCLONE",
                "赛科龙",
                271,
                "1.6.20",
                185L,
                "com.jczy.cyclone",
                "com.jczy.cyclone.MyWidgetProvider",
                "eb8c176596a09821cc92512c2210f118c9807b017860042be9ee09877f4ee75a",
                "item_component",
                VehicleType.TWO_WHEEL);

        assertTrue(pack.isTwoWheel());
        assertTrue(pack.isPureFuelTwoWheel());
        assertFalse(pack.dualPowertrain());
        assertFalse(pack.controls().foregroundLaunch());

        // Taxonomy & published registry lookup
        BrandDirectory.BrandMeta meta = BrandDirectory.resolveMeta(
                "cyclone", "赛科龙", "com.jczy.cyclone", VehicleType.TWO_WHEEL);
        assertEquals(BrandDirectory.GROUP_TWO_WHEEL, meta.group());
        BrandDirectory.ExistingBrandMatch existing = BrandDirectory.findExistingBrandByPackage(
                "com.jczy.cyclone", Collections.<BrandConfig>emptyList(),
                Collections.<BrandConfig>emptyList(), Collections.<BrandCatalog.Entry>emptyList());
        assertNotNull(existing);
        assertEquals("cyclone", existing.slug());

        long now = LocalDateTime.of(2026, 12, 31, 16, 30)
                .atZone(ZONE).toInstant().toEpochMilli();

        // 1. Real UFYN snapshot frame_b: odo GONE, ll_widget_controls GONE, only "油量：80%" + "电压：12.60V"
        final Map<String, String> ufynTexts = new HashMap<String, String>();
        ufynTexts.put("tv_model_name", "RA401");
        ufynTexts.put("tv_oil", "油量：80%");
        ufynTexts.put("tv_voltage", "电压：12.60V");
        ufynTexts.put("tv_update_time", "2026/12/31 16:10");
        ufynTexts.put("tv_address", "重庆市巴南区渝南大道私密街道门牌号");
        final Set<String> ufynVisible = new HashSet<String>(Arrays.asList(
                "ll_content", "tv_model_name", "tv_oil", "tv_voltage", "tv_update_time", "iv_refresh", "my_mo_car_img"));
        VehicleStatus ufynStatus = pack.read(
                new java.util.function.Function<String, String>() {
                    @Override public String apply(String k) {
                        String v = ufynTexts.get(k);
                        return v == null ? "" : v;
                    }
                },
                new java.util.function.Predicate<String>() {
                    @Override public boolean test(String k) { return ufynVisible.contains(k); }
                },
                new java.util.function.Function<List<String>, Integer>() {
                    @Override public Integer apply(List<String> bars) { return null; }
                },
                now, ZONE, true);
        assertEquals(Integer.valueOf(80), ufynStatus.fuelPercent());
        assertNull(ufynStatus.fuelKm());
        assertNull(ufynStatus.electricPercent());
        assertEquals("电压：12.60V", ufynStatus.motion());
        assertFalse(ufynStatus.motion().contains("重庆市"));

        // Wire JSON adaptation for wearables on pure-fuel two-wheeler
        BrandConfig cycloneConfig = new BrandConfig(pack);
        assertTrue(cycloneConfig.usesFuelTwoWheelPresentation(ufynStatus));
        JSONObject wireJson = BrandPack.adaptTwoWheelWireVehicleJson(cycloneConfig, ufynStatus);
        assertEquals(80, wireJson.getInt("electricPercent"));

        // 2. High-trim T-BOX model with odo ("268km") + id/unlock visible
        ufynTexts.put("tv_mileage", "268km");
        ufynVisible.add("tv_mileage");
        ufynVisible.add("unlock");
        VehicleStatus fullStatus = pack.read(
                new java.util.function.Function<String, String>() {
                    @Override public String apply(String k) {
                        String v = ufynTexts.get(k);
                        return v == null ? "" : v;
                    }
                },
                new java.util.function.Predicate<String>() {
                    @Override public boolean test(String k) { return ufynVisible.contains(k); }
                },
                new java.util.function.Function<List<String>, Integer>() {
                    @Override public Integer apply(List<String> bars) { return null; }
                },
                now, ZONE, true);
        assertEquals(Integer.valueOf(268), fullStatus.fuelKm());
        assertEquals(Integer.valueOf(80), fullStatus.fuelPercent());

        // 3. Unbound gate (ll_bind visible) -> EMPTY
        ufynVisible.add("ll_bind");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                new java.util.function.Function<String, String>() {
                    @Override public String apply(String k) {
                        String v = ufynTexts.get(k);
                        return v == null ? "" : v;
                    }
                },
                new java.util.function.Predicate<String>() {
                    @Override public boolean test(String k) { return ufynVisible.contains(k); }
                },
                new java.util.function.Function<List<String>, Integer>() {
                    @Override public Integer apply(List<String> bars) { return null; }
                },
                now, ZONE, true));

        // 4. Dedicated single-direction UNLOCK action, MiHomeVoice & QuickTile feature derivation
        Map<String, WidgetIcons.Match> icons = pack.controls().icons();
        assertEquals(1, icons.size());
        assertEquals(new WidgetIcons.Match(CarAction.UNLOCK, "", null), icons.get("unlock"));
        assertTrue(MiHomeVoice.enabled(BrandConfig.CYCLONE_NAMESPACE, MiHomeVoice.Command.UNLOCK));
        assertFalse(MiHomeVoice.enabled(BrandConfig.CYCLONE_NAMESPACE, MiHomeVoice.Command.LOCK));
        assertEquals(CarAction.UNLOCK, MiHomeVoice.action(cycloneConfig, MiHomeVoice.Command.UNLOCK));
        List<String> features = BrandResourceCenter.deriveFeatures(pack);
        assertTrue(features.contains("远程解锁"));
        assertTrue(features.contains("语音"));
        assertTrue(features.contains("快捷磁贴"));
    }

    @Test
    public void aitoPackMatchesT58USnapshotDualMileageContainersAndAll12ForegroundActions() throws Exception {
        BrandPack pack = assertSignedPack(
                "aito",
                "AITO",
                "AITO 问界",
                203,
                "3.0.3.310",
                300033100L,
                "app.huawei.auto",
                "app.huawei.auto.vehicle.appwidget.VehAppWidget42",
                "6094097179e76d31d8d0bf475d9c3b9d25996a0985ab8efd0f7ed3324f62c396",
                "veh_app_widget",
                VehicleType.CAR);

        assertTrue(pack.controls().foregroundLaunch());
        assertTrue(pack.matchesLayout("veh_app_widget"));

        BrandDirectory.BrandMeta meta = BrandDirectory.resolveMeta(
                "aito", "AITO 问界", "app.huawei.auto", VehicleType.CAR);
        assertEquals(BrandDirectory.GROUP_SERES, meta.group());
        BrandDirectory.ExistingBrandMatch existing = BrandDirectory.findExistingBrandByPackage(
                "app.huawei.auto", Collections.<BrandConfig>emptyList(),
                Collections.<BrandConfig>emptyList(), Collections.<BrandCatalog.Entry>emptyList());
        assertNotNull(existing);
        assertEquals("aito", existing.slug());

        long now = LocalDateTime.of(2026, 12, 31, 17, 0)
                .atZone(ZONE).toInstant().toEpochMilli();

        // 1. Real T58U EREV snapshot: normal 0-warning state uses tv_veh_mileage_title_4_2_copy + battery% + fuel%
        final Map<String, String> t58uTexts = new HashMap<String, String>();
        t58uTexts.put("tv_veh_name_4_2", "问界M7");
        t58uTexts.put("tv_veh_move_status_title_4_2", " · 停泊中");
        t58uTexts.put("tv_veh_mileage_title_4_2_copy", "842");
        t58uTexts.put("tv_veh_battery_2_4", "76%");
        t58uTexts.put("tv_veh_fuel_2_4", "58%");
        t58uTexts.put("tv_veh_update_time", "更新： 12-31 16:42");
        final Set<String> t58uVisible = new HashSet<String>(Arrays.asList(
                "incl_veh_app_widget_2_4", "tv_veh_name_4_2", "tv_veh_move_status_title_4_2",
                "tv_veh_mileage_title_4_2_copy", "tv_veh_battery_2_4", "tv_veh_fuel_2_4",
                "tv_veh_update_time", "layout_veh_widget_refresh_4_2"));
        VehicleStatus erevStatus = pack.read(
                new java.util.function.Function<String, String>() {
                    @Override public String apply(String k) {
                        String v = t58uTexts.get(k);
                        return v == null ? "" : v;
                    }
                },
                new java.util.function.Predicate<String>() {
                    @Override public boolean test(String k) { return t58uVisible.contains(k); }
                },
                new java.util.function.Function<List<String>, Integer>() {
                    @Override public Integer apply(List<String> bars) { return null; }
                },
                now, ZONE, true);
        assertEquals(Integer.valueOf(842), erevStatus.electricKm());
        assertEquals(Integer.valueOf(76), erevStatus.electricPercent());
        assertEquals(Integer.valueOf(58), erevStatus.fuelPercent());
        assertEquals("· 停泊中", erevStatus.motion());

        // 2. Warning bubble + BEV state: _copy hidden, tv_veh_mileage_title_2_4 visible, tv_veh_fuel_2_4 hidden
        t58uTexts.remove("tv_veh_mileage_title_4_2_copy");
        t58uTexts.remove("tv_veh_fuel_2_4");
        t58uTexts.put("tv_veh_mileage_title_2_4", "518");
        t58uVisible.remove("tv_veh_mileage_title_4_2_copy");
        t58uVisible.remove("tv_veh_fuel_2_4");
        t58uVisible.add("tv_veh_mileage_title_2_4");
        VehicleStatus bevWarningStatus = pack.read(
                new java.util.function.Function<String, String>() {
                    @Override public String apply(String k) {
                        String v = t58uTexts.get(k);
                        return v == null ? "" : v;
                    }
                },
                new java.util.function.Predicate<String>() {
                    @Override public boolean test(String k) { return t58uVisible.contains(k); }
                },
                new java.util.function.Function<List<String>, Integer>() {
                    @Override public Integer apply(List<String> bars) { return null; }
                },
                now, ZONE, true);
        assertEquals(Integer.valueOf(518), bevWarningStatus.electricKm());
        assertEquals(Integer.valueOf(76), bevWarningStatus.electricPercent());
        assertNull(bevWarningStatus.fuelPercent());

        // 3. Unbound vehicle state (incl_veh_app_widget_bind_2_4 visible) -> EMPTY
        t58uVisible.add("incl_veh_app_widget_bind_2_4");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                new java.util.function.Function<String, String>() {
                    @Override public String apply(String k) {
                        String v = t58uTexts.get(k);
                        return v == null ? "" : v;
                    }
                },
                new java.util.function.Predicate<String>() {
                    @Override public boolean test(String k) { return t58uVisible.contains(k); }
                },
                new java.util.function.Function<List<String>, Integer>() {
                    @Override public Integer apply(List<String> bars) { return null; }
                },
                now, ZONE, true));

        // 4. All 12 bytecode-verified actions & MiHomeVoice namespace
        Map<String, WidgetIcons.Match> icons = pack.controls().icons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("lock_close"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                icons.get("lock_open"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN),
                icons.get("trunk_close"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE),
                icons.get("trunk_open"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN),
                icons.get("window_close"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.CLOSE),
                icons.get("window_half"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.CLOSE),
                icons.get("window_open"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
                icons.get("ac_close"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE),
                icons.get("ac_open"));
        assertEquals(new WidgetIcons.Match(CarAction.LI_FRUNK, "", ControlDirection.OPEN),
                icons.get("frond_hood_close"));
        assertEquals(new WidgetIcons.Match(CarAction.CHARGE_PORT, "", ControlDirection.OPEN),
                icons.get("charge_hood_close"));
        assertEquals(new WidgetIcons.Match(CarAction.SUNROOF, "", ControlDirection.CLOSE),
                icons.get("sunroof_half"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", null),
                icons.get("remote_startup_close"));
        assertEquals(new WidgetIcons.Match(CarAction.HEAT, "", ControlDirection.OPEN),
                icons.get("now_departure_plan_close"));
        assertEquals(new WidgetIcons.Match(CarAction.LI_LEFT, "", ControlDirection.OPEN),
                icons.get("widget_left_sliding_door_close"));
        assertEquals(new WidgetIcons.Match(CarAction.LI_RIGHT, "", ControlDirection.CLOSE),
                icons.get("widget_right_sliding_door_open"));
        assertEquals(CarAction.FIND, icons.get("flash_and_whistle_close").action());
        assertEquals("闪灯鸣笛", icons.get("flash_and_whistle_close").variantLabel());
        assertEquals("闪灯", icons.get("flash_close").variantLabel());

        assertTrue(MiHomeVoice.enabled(BrandConfig.AITO_NAMESPACE, MiHomeVoice.Command.CHARGE_PORT_OPEN));
        assertTrue(MiHomeVoice.enabled(BrandConfig.AITO_NAMESPACE, MiHomeVoice.Command.LI_FRUNK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.AITO_NAMESPACE, MiHomeVoice.Command.LI_LEFT));
        assertTrue(MiHomeVoice.enabled(BrandConfig.AITO_NAMESPACE, MiHomeVoice.Command.LI_RIGHT));

        List<String> features = BrandResourceCenter.deriveFeatures(pack);
        assertTrue(features.contains(ForegroundLaunchPolicy.FEATURE_TAG));
        assertTrue(features.contains("车锁"));
        assertTrue(features.contains("车窗"));
        assertTrue(features.contains("立即备车"));
    }
}
