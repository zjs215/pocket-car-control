package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class JetourBrandPackTest {
    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static BrandPack rules() throws Exception {
        Path dir = brandPacks();
        byte[] json = Files.readAllBytes(dir.resolve("jetour.json"));
        BrandPack pack = BrandPack.parse(new JSONObject(new String(json, StandardCharsets.UTF_8)));
        assertEquals("JETOUR", pack.id());
        assertEquals("捷途汽车", pack.name());
        assertEquals(1, pack.version());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("3.2.97", pack.officialVersionName());
        assertEquals("com.jetour.traveller", pack.packageName());
        assertEquals("com.jetour.traveller.androidwidget.MyWidgetProviderM", pack.provider());
        assertEquals(26121701L, pack.officialVersion());
        assertEquals("70b10e925619c61534ca4ca8e71e6008b7e8208885b72a1cb920c8c9635fdac6", pack.certificate());
        assertEquals(List.of("iv_car"), pack.vehicleImages());
        assertFalse(pack.controls().foregroundLaunch());
        assertEquals(pack.icon().sha256(),
                BrandIcons.sha256(Files.readAllBytes(dir.resolve("assets").resolve(pack.icon().path()))));
        return pack;
    }

    @Test public void validatesBrandCenterAssetsSignedPackAndGenericBluetoothKeyEligibility() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/jetour/v1/icon.webp"));
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(icon);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        byte[] preview = Files.readAllBytes(dir.resolve("assets/jetour/v1/preview.webp"));
        assertEquals("image/webp", BrandIcons.header(preview).mimeType());

        Path signed = dir.resolve("jetour-v1.brandpack");
        assertTrue(Files.isRegularFile(signed));
        byte[] signedBytes = Files.readAllBytes(signed);
        assertEquals("50d365f3cdc03364", new JSONObject(new String(signedBytes, StandardCharsets.UTF_8)).getString("kid"));
        BrandPack verified = BrandPackStore.verified(signedBytes);
        byte[] rawJson = Files.readAllBytes(dir.resolve("jetour.json"));
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), verified.payloadSha256()),
                verified);

        BrandConfig config = new BrandConfig(verified);
        assertTrue(verified.matchesLayout("my_widget_layout_m"));
        assertTrue(verified.matchesLayout("my_widget_layout_l"));
        assertFalse(verified.matchesLayout("my_widget_layout_s"));
        assertEquals(GenericKeyEligibility.LockMode.STATEFUL_SINGLE, GenericKeyEligibility.lockMode(config));
        assertTrue(GenericKeyEligibility.supportsBrand(config));
        assertFalse(GenericKeyEligibility.blockedByForegroundLaunch(config, null));
    }

    @Test public void readsHybridFuelAndCompactEvTelemetryAndBlocksUnloginAndNoCarOverlays() throws Exception {
        BrandPack pack = rules();
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 6, 12, 19, 10).atZone(zone).toInstant().toEpochMilli();

        // 1. Shanhai C-DM PHEV 4x2 card matching official preview ("捷途T1N", 1126km, oil 893km 72%, elec 239km 40%)
        Map<String, String> phev = Map.of(
                "car_name", "捷途山海T2",
                "car_number", "1126",
                "car_unit", "km",
                "car_number1", "893",
                "car_oil", "72%",
                "car_electric_km", "239",
                "car_electric", "40%",
                "car_warning", "车窗未关",
                "car_time", "更新于 06-12 19:02");
        VehicleStatus phevReading = pack.read(key -> phev.getOrDefault(key, ""),
                Set.of("ll_hascar")::contains,
                bars -> null, now, zone, true);
        assertEquals(Integer.valueOf(1126), phevReading.totalKm());
        assertEquals(Integer.valueOf(893), phevReading.fuelKm());
        assertEquals(Integer.valueOf(72), phevReading.fuelPercent());
        assertEquals(Integer.valueOf(239), phevReading.electricKm());
        assertEquals(Integer.valueOf(40), phevReading.electricPercent());
        assertEquals("车窗未关", phevReading.motion());

        // 2. Pure Fuel compact card (ll_oil_compact visible)
        Map<String, String> pureFuel = Map.of(
                "car_name", "捷途旅行者",
                "car_number", "620",
                "car_unit", "km",
                "car_oil_compact", "80%",
                "car_time", "更新于 18:55");
        VehicleStatus fuelReading = pack.read(key -> pureFuel.getOrDefault(key, ""),
                Set.of("ll_hascar", "ll_oil_compact")::contains,
                bars -> bars.contains("progress_oil_compact") ? 80 : null, now, zone, true);
        assertEquals(Integer.valueOf(620), fuelReading.totalKm());
        assertEquals(Integer.valueOf(80), fuelReading.fuelPercent());
        assertNull(fuelReading.electricPercent());

        // 3. Default XML unlogged-in state (both ll_hascar and ll_unlogin visible) or ll_nocar visible -> EMPTY
        assertEquals(VehicleStatus.EMPTY, pack.read(key -> phev.getOrDefault(key, ""),
                Set.of("ll_hascar", "ll_unlogin")::contains, bars -> null, now, zone, true));
        assertEquals(VehicleStatus.EMPTY, pack.read(key -> phev.getOrDefault(key, ""),
                Set.of("ll_hascar", "ll_nocar")::contains, bars -> null, now, zone, true));
    }

    @Test public void mapsSixActionsAndFifteenMiHomeVoiceCommands() throws Exception {
        BrandConfig config = new BrandConfig(rules());
        assertEquals(4, config.slotModels.size());
        assertEquals("car_action1", config.slotModels.get(0).container());
        assertEquals("car_pb1", config.slotModels.get(0).progress());

        Map<String, WidgetIcons.Match> icons = config.controls.icons();
        assertEquals(11, icons.size());
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("lock_off"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                icons.get("lock_on"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN), icons.get("air_off"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE), icons.get("air_on"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN), icons.get("engine_off"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.CLOSE), icons.get("engine_on"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN), icons.get("window_off"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.CLOSE), icons.get("window_on"));
        assertEquals(new WidgetIcons.Match(CarAction.SUNROOF, "", ControlDirection.OPEN), icons.get("sunroof_off"));
        assertEquals(new WidgetIcons.Match(CarAction.SUNROOF, "", ControlDirection.CLOSE), icons.get("sunroof_on"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), icons.get("find_car"));

        assertEquals(BrandConfig.JETOUR_NAMESPACE, config.namespace);
        assertTrue(MiHomeVoice.supported(config.namespace));
        Map<String, CarAction> expected = new HashMap<>();
        expected.put("TEST", null);
        expected.put("LOCK_TOGGLE", CarAction.LOCK);
        expected.put("LOCK", CarAction.LOCK);
        expected.put("UNLOCK", CarAction.LOCK);
        expected.put("CLIMATE", CarAction.CLIMATE);
        expected.put("CLIMATE_OPEN", CarAction.CLIMATE);
        expected.put("CLIMATE_CLOSE", CarAction.CLIMATE);
        expected.put("ENGINE", CarAction.ENGINE);
        expected.put("ENGINE_OPEN", CarAction.ENGINE);
        expected.put("ENGINE_CLOSE", CarAction.ENGINE);
        expected.put("WINDOW_TOGGLE", CarAction.WINDOW_OPEN);
        expected.put("WINDOW_OPEN", CarAction.WINDOW_OPEN);
        expected.put("WINDOW_CLOSE", CarAction.WINDOW_OPEN);
        expected.put("SUNROOF", CarAction.SUNROOF);
        expected.put("FIND", CarAction.FIND);
        assertEquals(expected.size(), MiHomeVoice.commands(config.namespace).length);
        for (var e : expected.entrySet()) {
            String code = config.namespace + ":" + e.getKey();
            VoiceAdapter.Proposal proposal = new MiHomeVoice().parse(config,
                    new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, code, 60_000, code, null, null));
            assertNotNull(code, proposal);
            assertEquals(code, e.getValue(), proposal.action());
        }
    }
}
