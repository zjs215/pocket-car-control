package com.otrong.carcontrol.phone;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public final class GwmBrandPackTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static JSONObject gwmJson() throws Exception {
        return new JSONObject(new String(Files.readAllBytes(brandPacksDir().resolve("gwm.json")), StandardCharsets.UTF_8));
    }

    @Test public void verifiesSignedGwmPackAndControlDefinitions() throws Exception {
        BrandPack legacyV1 = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("gwm-v1.brandpack")));
        assertEquals(1, legacyV1.version());

        BrandPack legacyV2 = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("gwm-v2.brandpack")));
        assertEquals(2, legacyV2.version());
        assertFalse(legacyV2.controls().foregroundLaunch());

        byte[] signed = Files.readAllBytes(brandPacksDir().resolve("gwm-v3.brandpack"));
        BrandPack pack = BrandPackStore.verified(signed);
        assertTrue(pack.hasVerifiedPayload());
        assertEquals("GWM", pack.id());
        assertEquals("长城汽车", pack.name());
        assertEquals(3, pack.version());
        assertEquals("gwm/v3/icon.webp", pack.icon().path());
        assertEquals(203, pack.minPhoneVersionCode());
        assertTrue(pack.matchesLayout("widget_layout_layout_middle"));
        assertTrue(pack.matchesLayout("widget_layout_layout_large"));
        assertEquals("2.2.5", pack.officialVersionName());
        assertEquals("com.gwm.fusion", pack.packageName());
        assertEquals("com.gwm.widgets.MiddleAppWidgetProvider", pack.provider());
        assertEquals(2250L, pack.officialVersion());
        assertEquals("3f22fc746f95bb0eab0dec0fb49fe71b7f8a7dc9d7e19feab1e36e20adf99267", pack.certificate());
        assertEquals("widget_layout_layout_middle", pack.layout());
        assertEquals("", pack.vehicleName());
        assertEquals("appwidget_un_login_layout", pack.login());
        assertEquals("appwidget_no_car_layout", pack.noCar());
        assertEquals("appwidget_mileage", pack.total());
        assertEquals("appwidget_mileage_unit", pack.totalUnit());
        assertEquals("appwidget_mileage_desc", pack.totalLabel());
        assertEquals("appwidget_electric_mileage", pack.electric());
        assertEquals("appwidget_single_electric_count", pack.battery());
        assertEquals(List.of("appwidget_single_electric_progress", "appwidget_electric_progress"), pack.electricBars());
        assertEquals("appwidget_main_oil_mileage", pack.fuel());
        assertEquals("appwidget_deputy_oil_mileage", pack.deputyFuel());
        assertEquals(List.of("appwidget_single_oil_progress", "appwidget_main_oil_progress", "appwidget_deputy_oil_progress"),
                pack.fuelBars());

        var controls = pack.controls();
        assertNotNull(controls);
        assertTrue(controls.isIconButtons());
        assertFalse(controls.isLiAuto());
        assertTrue(controls.minutePrecision());
        assertEquals("appwidget_car_layout", controls.vehicleContainer());
        assertEquals("appwidget_sort_config", controls.settings());
        assertEquals(List.of("appwidget_refresh_layout", "appwidget_update", "appwidget_update_time"), controls.refreshViews());
        assertEquals(List.of("tv_default_loading", "appwidget_loading"), controls.loading());

        BrandConfig config = new BrandConfig(pack);
        assertEquals("GWM_EXTERNAL", config.namespace);
        assertEquals("appwidget_sort_config", config.settings);
        assertEquals(List.of("appwidget_refresh_layout", "appwidget_update", "appwidget_update_time"), config.refreshViews);
        assertFalse(config.requiresSecondTap(CarAction.LOCK));
        assertFalse(config.requiresSecondTap(CarAction.TRUNK));
        assertTrue(controls.foregroundLaunch());
        assertFalse(ForegroundLaunchPolicy.shouldResetOnSeamlessDirectControl(controls.foregroundLaunch()));
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(config));
        assertFalse(GenericKeyEligibility.supportsBrand(config));
        assertTrue(GenericKeyEligibility.blockedByForegroundLaunch(config, null));

        var icons = controls.icons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, "", ControlDirection.LOCK), icons.get("lock"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, "", ControlDirection.LOCK), icons.get("lock_high_light"));
        assertEquals(new WidgetIcons.Match(CarAction.UNLOCK, "", null), icons.get("unlock"));
        assertEquals(new WidgetIcons.Match(CarAction.UNLOCK, "", null), icons.get("unlock_high_light"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN), icons.get("air"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE), icons.get("air_high_light"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_TOGGLE, "", null), icons.get("window"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_TOGGLE, "", null), icons.get("window_high_light"));
        for (String findIcon : List.of("search_car", "flash_whistle", "whistle", "flash")) {
            assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), icons.get(findIcon));
        }
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN), icons.get("back_door"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE), icons.get("back_door_hight_light"));

        for (String excluded : List.of(
                "engine", "engine_hight_light",
                "skylight", "skylight_high_light", "skylight_open", "skylight_open_high_light",
                "front_door", "front_door_hight_light",
                "front_hood_unlock", "front_hood_unlock_open",
                "window_status_not_learn", "function_config")) {
            assertFalse("Must not expose PIN or high-risk mechanical icon: " + excluded, icons.containsKey(excluded));
        }
    }

    @Test public void readsHybridPureEvPureFuelDualTankAndRejectsOdometerAndPlaceholders() throws Exception {
        BrandPack pack = BrandPack.parse(gwmJson());
        long now = LocalDateTime.of(2026, 12, 17, 17, 40, 0).atZone(ZONE).toInstant().toEpochMilli();

        // 1. PHEV / Hi4 / Hi4-T hybrid mode
        Map<String, String> texts = new HashMap<>();
        Set<String> visible = new HashSet<>(List.of("appwidget_car_layout"));
        Map<String, Integer> bars = new HashMap<>();
        texts.put("appwidget_mileage", "980");
        texts.put("appwidget_mileage_unit", "km");
        texts.put("appwidget_mileage_desc", "可续航");
        texts.put("appwidget_electric_mileage", "185km");
        texts.put("appwidget_main_oil_mileage", "795km");
        texts.put("appwidget_status_car_status", "车门已关闭");
        texts.put("appwidget_status_charging", "充电中");
        texts.put("appwidget_update_time", "12-17 17:35");
        bars.put("appwidget_electric_progress", 82);
        bars.put("appwidget_main_oil_progress", 90);

        VehicleStatus phev = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> firstBar(bars, names), now, ZONE, true);
        assertEquals(Integer.valueOf(980), phev.totalKm());
        assertEquals(Integer.valueOf(185), phev.electricKm());
        assertEquals(Integer.valueOf(795), phev.fuelKm());
        assertEquals(Integer.valueOf(82), phev.electricPercent());
        assertEquals(Integer.valueOf(90), phev.fuelPercent());
        assertEquals("车门已关闭 · 充电中", phev.motion());
        assertTrue(phev.updatedAt() > 0);

        // 2. Dual-tank off-road vehicle (main + deputy fuel summed)
        texts.put("appwidget_mileage", "1075");
        texts.put("appwidget_main_oil_mileage", "590km");
        texts.put("appwidget_deputy_oil_mileage", "300km");
        bars.put("appwidget_deputy_oil_progress", 70);
        VehicleStatus dualTank = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> firstBar(bars, names), now, ZONE, true);
        assertEquals(Integer.valueOf(1075), dualTank.totalKm());
        assertEquals(Integer.valueOf(890), dualTank.fuelKm());
        assertEquals(Integer.valueOf(90), dualTank.fuelPercent());

        // 3. Pure EV (ORA / electric mode)
        texts.clear();
        bars.clear();
        texts.put("appwidget_mileage", "505");
        texts.put("appwidget_mileage_unit", "km");
        texts.put("appwidget_mileage_desc", "可续航");
        texts.put("appwidget_single_electric_count", "78");
        texts.put("appwidget_status_car_status", "已闭锁");
        texts.put("appwidget_update_time", "12-17 17:36");
        bars.put("appwidget_single_electric_progress", 78);
        VehicleStatus pureEv = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> firstBar(bars, names), now, ZONE, true);
        assertEquals(Integer.valueOf(505), pureEv.totalKm());
        assertNull(pureEv.electricKm());
        assertNull(pureEv.fuelKm());
        assertEquals(Integer.valueOf(78), pureEv.electricPercent());
        assertNull(pureEv.fuelPercent());

        // 4. Pure fuel with odometer ("总里程") must NOT expose odometer as cruising range!
        texts.clear();
        bars.clear();
        texts.put("appwidget_mileage", "24680");
        texts.put("appwidget_mileage_unit", "km");
        texts.put("appwidget_mileage_desc", "总里程");
        texts.put("appwidget_status_car_status", "车门已关闭");
        texts.put("appwidget_update_time", "12-17 17:37");
        bars.put("appwidget_single_oil_progress", 64);
        VehicleStatus fuelOdometer = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> firstBar(bars, names), now, ZONE, true);
        assertNull(fuelOdometer.totalKm());
        assertEquals(Integer.valueOf(64), fuelOdometer.fuelPercent());
        assertTrue(fuelOdometer.updatedAt() > 0);

        // 5. Static XML default template ("05-12 12:45" + 999 / 364 / 635) must be rejected
        texts.clear();
        texts.put("appwidget_mileage", "999");
        texts.put("appwidget_mileage_unit", "km");
        texts.put("appwidget_mileage_desc", "可续航");
        texts.put("appwidget_electric_mileage", "364km");
        texts.put("appwidget_main_oil_mileage", "635km");
        texts.put("appwidget_update_time", "05-12 12:45");
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, now, ZONE, true));

        // 6. Guest (un_login) and no-car states must be rejected
        texts.put("appwidget_mileage", "520");
        texts.put("appwidget_update_time", "12-17 17:38");
        visible.add("appwidget_no_car_layout");
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, now, ZONE, true));
        visible.remove("appwidget_no_car_layout");
        visible.add("appwidget_un_login_layout");
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, now, ZONE, true));
    }

    @Test public void supportsGwmMiHomeAndOppoVoiceCommands() throws Exception {
        BrandConfig gwm = new BrandConfig(BrandPack.parse(gwmJson()));
        assertTrue(BrandConfig.knownVoiceNamespace(gwm.namespace));
        assertTrue(MiHomeVoice.supported(gwm.namespace));
        assertEquals(7, MiHomeVoice.commands(gwm.namespace).length);

        MiHomeVoice miHome = new MiHomeVoice();
        var lock = miHome.parse(gwm, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "1", 1000L, "GWM_EXTERNAL:LOCK", null, null));
        assertNotNull(lock);
        assertEquals(CarAction.LOCK, lock.action());
        assertEquals(ControlDirection.LOCK, lock.direction());

        var unlock = miHome.parse(gwm, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "2", 1000L, "GWM_EXTERNAL:UNLOCK", null, null));
        assertNotNull(unlock);
        assertEquals(CarAction.UNLOCK, unlock.action());
        assertNull(unlock.direction());

        var climate = miHome.parse(gwm, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "3", 1000L, "GWM_EXTERNAL:CLIMATE", null, null));
        assertNotNull(climate);
        assertEquals(CarAction.CLIMATE, climate.action());
        assertNull(climate.direction());

        var window = miHome.parse(gwm, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "4", 1000L, "GWM_EXTERNAL:WINDOW_TOGGLE", null, null));
        assertNotNull(window);
        assertEquals(CarAction.WINDOW_OPEN, window.action());
        assertNull(window.direction());

        var trunk = miHome.parse(gwm, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "5", 1000L, "GWM_EXTERNAL:TRUNK", null, null));
        assertNotNull(trunk);
        assertEquals(CarAction.TRUNK, trunk.action());

        var find = miHome.parse(gwm, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "6", 1000L, "GWM_EXTERNAL:FIND", null, null));
        assertNotNull(find);
        assertEquals(CarAction.FIND, find.action());
        assertEquals(ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL, ActionRouter.classifyVoice(find, gwm));

        var oppo = new OppoVoiceAdapter().parse(gwm,
                new VoiceAdapter.Notice(OppoVoiceAdapter.PACKAGE, "7", 1000L, "GWM_EXTERNAL:OPEN_CONFIRMATION", null, null));
        assertNotNull(oppo);
        assertEquals(ActionRouter.VoiceRoute.CONFIRMATION_PAGE, ActionRouter.classifyVoice(oppo, gwm));

        // Reject invalid directional open/close on non-directional actions
        JSONObject invalidDirectional = gwmJson();
        invalidDirectional.getJSONObject("controls").getJSONArray("actions").getJSONObject(1)
                .remove("tap");
        invalidDirectional.getJSONObject("controls").getJSONArray("actions").getJSONObject(1)
                .put("open", new org.json.JSONArray().put("unlock"));
        assertThrows(JSONException.class, () -> BrandPack.parse(invalidDirectional));
    }

    private static Integer firstBar(Map<String, Integer> bars, List<String> names) {
        for (String name : names) {
            if (bars.containsKey(name)) return bars.get(name);
        }
        return null;
    }
}
