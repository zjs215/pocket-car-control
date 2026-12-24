package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class HyundaiKiaMazdaBrandPackTest {
    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void bluelinkAndKiaShareUbiveloxStaticShortcutSemanticsAndTelemetry() throws Exception {
        Path dir = brandPacks();
        for (String slug : List.of("bluelink", "kia")) {
            byte[] icon = Files.readAllBytes(dir.resolve("assets/" + slug + "/v1/icon.webp"));
            assertEquals(256, BrandIcons.header(icon).width());
            assertEquals(256, BrandIcons.header(icon).height());
            byte[] preview = Files.readAllBytes(dir.resolve("assets/" + slug + "/v1/preview.webp"));
            assertEquals(512, BrandIcons.header(preview).width());

            byte[] rawJson = Files.readAllBytes(dir.resolve(slug + ".json"));
            byte[] signedBytes = Files.readAllBytes(dir.resolve(slug + "-v1.brandpack"));
            JSONObject envelope = new JSONObject(new String(signedBytes, StandardCharsets.UTF_8));
            assertEquals("50d365f3cdc03364", envelope.getString("kid"));
            BrandPack pack = BrandPackStore.verified(signedBytes);
            assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()),
                    pack);

            boolean isBluelink = "bluelink".equals(slug);
            assertEquals(isBluelink ? "BLUELINK" : "KIA", pack.id());
            assertEquals(isBluelink ? "现代 Bluelink" : "起亚 Kia Connect", pack.name());
            assertEquals(VehicleType.CAR, pack.vehicleType());
            assertFalse(pack.isTwoWheel());
            assertEquals(203, pack.minPhoneVersionCode());
            assertEquals(isBluelink ? "com.ubivelox.bluelink_c" : "com.ubivelox.uvo_c", pack.packageName());
            assertEquals("com.ubivelox.bluelink_c.widget.WidgetProvider", pack.provider());
            assertEquals(isBluelink ? 510L : 425L, pack.officialVersion());
            assertEquals("2ec98f9676d6c609aa11897065fcbdb7d6c4d7ec3568683ff6d6995fbb358f08", pack.certificate());
            assertTrue(pack.disablesVehicleImage());
            assertFalse(pack.controls().foregroundLaunch());
            assertTrue(pack.matchesLayout("bluelink_widget"));
            assertEquals(3, pack.controls().slots().size());
            assertEquals(12, pack.controls().actionLabels().size());

            Map<String, WidgetIcons.Match> icons = pack.controls().icons();
            assertEquals(new WidgetIcons.Match(CarAction.UNLOCK, ""), icons.get("door_unlock"));
            assertEquals(new WidgetIcons.Match(CarAction.LOCK, "", ControlDirection.LOCK), icons.get("door_lock"));
            assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN), icons.get("climate_on"));
            assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN), icons.get("climate_fast_cooling"));
            assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE), icons.get("climate_off"));
            assertEquals(new WidgetIcons.Match(CarAction.HEAT, "", ControlDirection.OPEN), icons.get("climate_fast_heating"));
            assertEquals(new WidgetIcons.Match(CarAction.HEAT, "", ControlDirection.OPEN), icons.get("battery_precondition_on"));
            assertEquals(new WidgetIcons.Match(CarAction.HEAT, "", ControlDirection.CLOSE), icons.get("battery_precondition_off"));
            assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN), icons.get("engine_start"));
            assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.CLOSE), icons.get("engine_stop"));
            assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN), icons.get("trunk_open"));
            assertEquals(new WidgetIcons.Match(CarAction.TRUNK, ""), icons.get("power_tail_trunke"));
            assertEquals(new WidgetIcons.Match(CarAction.LI_FRUNK, "", ControlDirection.OPEN), icons.get("front_open"));
            assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN), icons.get("window_open"));
            assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.CLOSE), icons.get("window_close"));
            assertEquals(new WidgetIcons.Match(CarAction.WINDOW_VENT, "", ControlDirection.OPEN), icons.get("window_ventilation"));
            assertEquals(new WidgetIcons.Match(CarAction.SUNROOF, "", ControlDirection.OPEN), icons.get("sunroof_open"));
            assertEquals(new WidgetIcons.Match(CarAction.SUNROOF, "", ControlDirection.CLOSE), icons.get("sunroof_close"));
            assertEquals(new WidgetIcons.Match(CarAction.CHARGE_PORT, "", ControlDirection.OPEN), icons.get("charging_door_open"));
            assertEquals(new WidgetIcons.Match(CarAction.CHARGE_PORT, "", ControlDirection.CLOSE), icons.get("charging_door_close"));
            assertEquals(CarAction.FIND, icons.get("horn_light").action());

            Map<String, WidgetIcons.Match> texts = pack.controls().textMatches();
            assertEquals(new WidgetIcons.Match(CarAction.UNLOCK, ""), texts.get("车门解锁"));
            assertEquals(new WidgetIcons.Match(CarAction.LOCK, "", ControlDirection.LOCK), texts.get("车门上锁"));
            assertEquals(new WidgetIcons.Match(CarAction.TRUNK, ""), texts.get("电动尾门"));
            assertEquals(new WidgetIcons.Match(CarAction.CHARGE_PORT, "", ControlDirection.OPEN), texts.get("开充电口"));

            BrandConfig brand = new BrandConfig(pack);
            String expectedNs = isBluelink ? BrandConfig.BLUELINK_NAMESPACE : BrandConfig.KIA_NAMESPACE;
            assertEquals(expectedNs, brand.namespace);
            assertEquals(GenericKeyEligibility.LockMode.SEPARATE_BUTTONS, GenericKeyEligibility.lockMode(brand));
            assertEquals(BrandDirectory.GROUP_HYUNDAI_KIA,
                    BrandDirectory.resolveMeta(slug, pack.name(), pack.packageName(), pack.vehicleType()).group());
            assertTrue(MiHomeVoice.usesDedicatedUnlockButton(brand));
            assertTrue(MiHomeVoice.usesStaticDirectionalButtons(brand));
            assertEquals(CarAction.UNLOCK, MiHomeVoice.action(brand, MiHomeVoice.Command.UNLOCK));
            assertNull(MiHomeVoice.requiredDirection(brand, MiHomeVoice.Command.UNLOCK));
            assertTrue(MiHomeVoice.enabled(expectedNs, MiHomeVoice.Command.CHARGE_PORT_OPEN));
            assertTrue(MiHomeVoice.enabled(expectedNs, MiHomeVoice.Command.CHARGE_PORT_CLOSE));
            assertTrue(MiHomeVoice.enabled(expectedNs, MiHomeVoice.Command.LI_FRUNK));
            assertTrue(MiHomeVoice.enabled(expectedNs, MiHomeVoice.Command.SUNROOF));
            assertFalse(MiHomeVoice.enabled(expectedNs, MiHomeVoice.Command.LOCK_TOGGLE));
            assertEquals("电池调节/升温", MiHomeVoice.commandLabel(expectedNs, MiHomeVoice.Command.HEAT));
            assertTrue(MiHomeVoice.directionBlock(expectedNs, MiHomeVoice.Command.CLIMATE_CLOSE, ControlDirection.OPEN)
                    .contains("不会自动翻转"));

            ZoneId zone = ZoneId.of("Asia/Shanghai");
            long now = LocalDateTime.of(2026, 12, 24, 10, 45).atZone(zone).toInstant().toEpochMilli();
            // Fuel model snapshot (like FB-261224-TXLG: total=220km, fuel=45%, time=12.24 10:38)
            Map<String, String> fuelTexts = Map.of(
                    "widget_title", "全新伊兰特",
                    "widget_distance_value", "220km",
                    "widget_fuel_value", "45%",
                    "widget_update_time", "12.24 10:38");
            VehicleStatus fuelReading = pack.read(
                    k -> fuelTexts.getOrDefault(k, ""),
                    Set.of("widget_content")::contains,
                    bars -> null,
                    now, zone, true);
            assertEquals(Integer.valueOf(220), fuelReading.totalKm());
            assertEquals(Integer.valueOf(45), fuelReading.fuelPercent());
            assertNull(fuelReading.fuelKm());

            // EV charging snapshot
            Map<String, String> evTexts = Map.of(
                    "widget_title", "EV5",
                    "widget_distance_value", "410km",
                    "widget_ev_fuel_value", "82%",
                    "widget_charging_value", "35分",
                    "widget_update_time", "12.24 10:40");
            VehicleStatus evReading = pack.read(
                    k -> evTexts.getOrDefault(k, ""),
                    Set.of("widget_content")::contains,
                    bars -> null,
                    now, zone, true);
            assertEquals(Integer.valueOf(410), evReading.totalKm());
            assertEquals(Integer.valueOf(82), evReading.electricPercent());
            assertTrue(evReading.motion().contains("35分"));

            // Login/empty overlay blocks telemetry
            assertEquals(VehicleStatus.EMPTY, pack.read(
                    k -> fuelTexts.getOrDefault(k, ""),
                    Set.of("widget_empty")::contains,
                    bars -> null,
                    now, zone, true));
        }
    }

    @Test public void mazdaRulesParseStatefulIconsNewEnergyTelemetryAndOilCarIsolation() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/mazda/v1/icon.webp"));
        assertEquals(256, BrandIcons.header(icon).width());
        assertEquals(256, BrandIcons.header(icon).height());
        byte[] preview = Files.readAllBytes(dir.resolve("assets/mazda/v1/preview.webp"));
        assertEquals(512, BrandIcons.header(preview).width());

        byte[] rawJson = Files.readAllBytes(dir.resolve("mazda.json"));
        byte[] signedBytes = Files.readAllBytes(dir.resolve("mazda-v1.brandpack"));
        JSONObject envelope = new JSONObject(new String(signedBytes, StandardCharsets.UTF_8));
        assertEquals("50d365f3cdc03364", envelope.getString("kid"));
        BrandPack pack = BrandPackStore.verified(signedBytes);
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()),
                pack);

        assertEquals("MAZDA", pack.id());
        assertEquals("长安马自达", pack.name());
        assertEquals(VehicleType.CAR, pack.vehicleType());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("com.cma.yuemaxk", pack.packageName());
        assertEquals("com.cma.yuemaxk.desktopwidget.NewAppWidgetMedium", pack.provider());
        assertEquals(105L, pack.officialVersion());
        assertEquals("4ac7934612c13176f9a0c5379d0079239b3206b7399cb74dcc2e03039612d526", pack.certificate());
        assertFalse(pack.disablesVehicleImage());
        assertFalse(pack.controls().foregroundLaunch());
        assertTrue(pack.matchesLayout("new_app_widget2"));
        assertTrue(pack.matchesLayout("new_app_widget3"));
        assertFalse(pack.matchesLayout("new_app_widget"));

        Map<String, WidgetIcons.Match> icons = pack.controls().icons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK), icons.get("lock"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK), icons.get("lock_big"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK), icons.get("unlock"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK), icons.get("unlock_big"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN), icons.get("air_conditioner"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE), icons.get("air_conditioner_open"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN), icons.get("trunk_close"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE), icons.get("trunk_open"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN), icons.get("window_close"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.CLOSE), icons.get("window_open_seams"));
        assertEquals(new WidgetIcons.Match(CarAction.HEAT, ""), icons.get("prepare"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, ""), icons.get("search_big"));

        BrandConfig brand = new BrandConfig(pack);
        assertEquals(BrandConfig.MAZDA_NAMESPACE, brand.namespace);
        assertEquals(GenericKeyEligibility.LockMode.STATEFUL_SINGLE, GenericKeyEligibility.lockMode(brand));
        assertEquals(BrandDirectory.GROUP_MAZDA,
                BrandDirectory.resolveMeta("mazda", pack.name(), pack.packageName(), pack.vehicleType()).group());
        assertFalse(MiHomeVoice.usesDedicatedUnlockButton(brand));
        assertFalse(MiHomeVoice.usesStaticDirectionalButtons(brand));
        assertTrue(MiHomeVoice.enabled(BrandConfig.MAZDA_NAMESPACE, MiHomeVoice.Command.LOCK_TOGGLE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.MAZDA_NAMESPACE, MiHomeVoice.Command.HEAT));
        assertEquals("一键备车", MiHomeVoice.commandLabel(BrandConfig.MAZDA_NAMESPACE, MiHomeVoice.Command.HEAT));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 24, 10, 45).atZone(zone).toInstant().toEpochMilli();
        Map<String, String> erevTexts = Map.of(
                "txtMyCarName", "MAZDA EZ-6",
                "txtEndurance", "1050",
                "textRemainedPowerMile", "179",
                "textFuelLevel", "871",
                "txtUpdateTime", "更新于 2026-12-24 10:35");
        VehicleStatus reading = pack.read(
                k -> erevTexts.getOrDefault(k, ""),
                Set.of("energyCarTypeLayout")::contains,
                bars -> null,
                now, zone, true);
        assertEquals(Integer.valueOf(1050), reading.totalKm());
        assertEquals(Integer.valueOf(179), reading.electricKm());
        assertEquals(Integer.valueOf(871), reading.fuelKm());

        // Login, unbound, oil-car shortcut panel, and no-data panel must all block telemetry
        for (String blockedPanel : List.of("noLoginLayout", "noBindLayout", "oilCarTypeLayout", "carNoDataLayout")) {
            assertEquals("Expected EMPTY when " + blockedPanel + " is visible",
                    VehicleStatus.EMPTY,
                    pack.read(
                            k -> erevTexts.getOrDefault(k, ""),
                            Set.of(blockedPanel)::contains,
                            bars -> null,
                            now, zone, true));
        }
    }
}
