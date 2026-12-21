package com.otrong.carcontrol.phone;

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

public final class IcarBrandPackTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static JSONObject icarJson() throws Exception {
        return new JSONObject(new String(Files.readAllBytes(brandPacksDir().resolve("icar.json")), StandardCharsets.UTF_8));
    }

    @Test public void verifiesSignedIcarPackMetadataLayoutsAndTenActions() throws Exception {
        byte[] signed = Files.readAllBytes(brandPacksDir().resolve("icar-v1.brandpack"));
        BrandPack pack = BrandPackStore.verified(signed);
        assertTrue(pack.hasVerifiedPayload());
        assertEquals("ICAR", pack.id());
        assertEquals("iCAR", pack.name());
        assertEquals(1, pack.version());
        assertEquals(198, pack.minPhoneVersionCode());
        assertFalse(pack.controls().foregroundLaunch());
        assertEquals("6.5.5", pack.officialVersionName());
        assertEquals("com.chery.icar", pack.packageName());
        assertEquals("com.ldk.vehicle_control.appwidget.widget.MyWidgetProviderM", pack.provider());
        assertEquals(60655L, pack.officialVersion());
        assertEquals("fae0a253de61cbf7923fe46fdaa72c0bbc7ba5edcf6146d684dcb1c82a7c3c0b", pack.certificate());
        assertEquals("my_widget_layout_m", pack.layout());
        assertTrue(pack.matchesLayout("my_widget_layout_m"));
        assertTrue(pack.matchesLayout("my_widget_layout_l"));
        assertFalse(pack.matchesLayout("my_widget_layout_s"));

        assertEquals("car_name", pack.vehicleName());
        assertEquals(List.of("iv_car"), pack.vehicleImages());
        assertEquals("ll_nocar", pack.login());
        assertEquals("car_number", pack.total());
        assertEquals("car_unit", pack.totalUnit());
        assertEquals("car_electric", pack.electric());
        assertEquals(List.of("pb_electric"), pack.electricBars());
        assertEquals("car_oil", pack.fuel());
        assertEquals(List.of("pb_oil"), pack.fuelBars());
        assertEquals("car_warning", pack.motion());
        assertEquals(List.of("car_time"), pack.times());

        assertTrue(pack.evaluateOfficialState(true, true, 60655L, "6.5.5").trusted());
        assertTrue(pack.evaluateOfficialState(true, true, 60700L, "6.6.0").trusted());
        assertFalse(pack.evaluateOfficialState(true, false, 60655L, "6.5.5").trusted());

        var controls = pack.controls();
        assertNotNull(controls);
        assertTrue(controls.isIconButtons());
        assertTrue(controls.minutePrecision());
        assertEquals("ll_hascar", controls.vehicleContainer());
        assertEquals("my_widget_layout_l", controls.alternateLayout());
        assertEquals("car_setting", controls.settings());
        assertEquals(List.of("ll_update", "iv_refresh", "car_time"), controls.refreshViews());
        assertEquals(List.of("car_time"), controls.loading());
        assertEquals("ldk_rke_", controls.iconPrefix());
        assertEquals(4, controls.slots().size());
        for (int i = 1; i <= 4; i++) {
            BrandConfig.Slot slot = controls.slots().get(i - 1);
            assertEquals("car_action" + i, slot.container());
            assertEquals("car_action" + i, slot.icon());
            assertEquals("car_pb" + i, slot.progress());
        }

        var icons = controls.icons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("icon_lock_close_x"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                icons.get("icon_lock_open_x"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
                icons.get("air_condition_x"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE),
                icons.get("air_condition_on_x"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN),
                icons.get("truckdoor_off_x"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE),
                icons.get("truckdoor_on_x"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN),
                icons.get("icon_window_off_x"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.CLOSE),
                icons.get("icon_window_open_x"));
        assertEquals(new WidgetIcons.Match(CarAction.SUNROOF, "", ControlDirection.OPEN),
                icons.get("sunroof_off_x"));
        assertEquals(new WidgetIcons.Match(CarAction.SUNROOF, "", ControlDirection.CLOSE),
                icons.get("sunroof_on_x"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN),
                icons.get("remote_start_off_x"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.CLOSE),
                icons.get("remote_start_x"));
        assertEquals(new WidgetIcons.Match(CarAction.COOL, "", ControlDirection.OPEN),
                icons.get("car_control_cooldown_off_x"));
        assertEquals(new WidgetIcons.Match(CarAction.COOL, "", ControlDirection.CLOSE),
                icons.get("car_control_cooldown_on_x"));
        assertEquals(new WidgetIcons.Match(CarAction.HEAT, "", ControlDirection.OPEN),
                icons.get("car_control_warmup_off_x"));
        assertEquals(new WidgetIcons.Match(CarAction.HEAT, "", ControlDirection.CLOSE),
                icons.get("car_control_warmup_on_x"));
        assertEquals(new WidgetIcons.Match(CarAction.DEFROST, "", ControlDirection.OPEN),
                icons.get("defaust_off_x"));
        assertEquals(new WidgetIcons.Match(CarAction.DEFROST, "", ControlDirection.OPEN),
                icons.get("defaust_rear_off_x"));
        assertEquals(new WidgetIcons.Match(CarAction.DEFROST, "", ControlDirection.CLOSE),
                icons.get("defaust_on_x"));
        assertEquals(new WidgetIcons.Match(CarAction.DEFROST, "", ControlDirection.CLOSE),
                icons.get("defaust_rear_on_x"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), icons.get("car_noice_off_x"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), icons.get("ic_light_noice_close_x"));

        // Filtered or non-unique-silhouette icons must stay excluded.
        for (String excluded : List.of("charge_off_x", "charge_on_x", "off_power_mode_off_x", "off_power_mode_on_x",
                "ic_seatheating_lf_1", "icon_light_close_x", "icon_light_open_x",
                "car_unlock_front_door_off_x", "car_unlock_front_door_on_x")) {
            assertFalse(excluded, icons.containsKey(excluded));
        }
    }

    @Test public void readsBevAndReevTelemetryProgressBarsAndVoiceCommands() throws Exception {
        BrandPack pack = BrandPack.parse(icarJson());
        long novNow = LocalDateTime.of(2026, 11, 3, 18, 5, 0).atZone(ZONE).toInstant().toEpochMilli();

        Map<String, String> texts = new HashMap<>();
        Set<String> visible = new HashSet<>(List.of("ll_hascar"));
        texts.put("car_name", "Christ’s iCAR V23");
        texts.put("car_warning", "车窗未关");
        texts.put("car_number", "168");
        texts.put("car_unit", "km");
        texts.put("car_oil", "65%");
        texts.put("car_electric", "65%");
        texts.put("car_time", "11/03 18:00更新");

        VehicleStatus reev = pack.read(k -> texts.getOrDefault(k, ""), visible::contains, names -> null,
                novNow, ZONE, true);
        assertEquals(Integer.valueOf(168), reev.totalKm());
        assertEquals(Integer.valueOf(65), reev.electricPercent());
        assertEquals(Integer.valueOf(65), reev.fuelPercent());
        assertEquals("车窗未关", reev.motion());
        assertEquals(LocalDateTime.of(2026, 11, 3, 18, 0, 0).atZone(ZONE).toInstant().toEpochMilli(), reev.updatedAt());

        // 4x4 progress bar fallback when percentage text is omitted or km-formatted
        texts.put("car_oil", "420km");
        texts.put("car_electric", "180km");
        VehicleStatus withBars = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> names.contains("pb_electric") ? 72 : (names.contains("pb_oil") ? 54 : null),
                novNow, ZONE, true);
        assertEquals(Integer.valueOf(180), withBars.electricKm());
        assertEquals(Integer.valueOf(72), withBars.electricPercent());
        assertEquals(Integer.valueOf(420), withBars.fuelKm());
        assertEquals(Integer.valueOf(54), withBars.fuelPercent());

        // Unbound overlay blocks reading
        visible.add("ll_nocar");
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, novNow, ZONE, true));

        // Voice routing
        BrandConfig icar = new BrandConfig(pack);
        assertEquals(BrandConfig.ICAR_NAMESPACE, icar.namespace);
        assertTrue(MiHomeVoice.supported(icar.namespace));
        assertEquals(15, MiHomeVoice.commands(icar.namespace).length);

        VoiceAdapter.Proposal cool = new MiHomeVoice().parse(icar,
                new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "ICAR_EXTERNAL:COOL", 60_000, "ICAR_EXTERNAL:COOL", null, null));
        assertNotNull(cool);
        assertEquals(CarAction.COOL, cool.action());
        assertEquals(ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL, ActionRouter.classifyVoice(cool, icar));

        var oppo = new OppoVoiceAdapter().parse(icar, new VoiceAdapter.Notice(
                OppoVoiceAdapter.PACKAGE, "6", 1000L, "ICAR_EXTERNAL:OPEN_CONFIRMATION", null, null));
        assertNotNull(oppo);
        assertEquals(ActionRouter.VoiceRoute.CONFIRMATION_PAGE, ActionRouter.classifyVoice(oppo, icar));
    }
}
