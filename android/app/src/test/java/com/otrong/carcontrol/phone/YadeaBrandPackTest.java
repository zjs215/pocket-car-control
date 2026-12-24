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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class YadeaBrandPackTest {
    private static final String LOGO_DIGEST =
            "00000000000007e00ff01ff81c381e780e700ff007e003c00180000000000000:000e0f3317160c00";
    private static final String REFRESH_DIGEST =
            "000003c40ff61c3e381e307e603c600060006000300c381c1c380ff003c00000:0c3361434161330e";
    private static final String LOCK_CLOSED_DIGEST =
            "000003c007e006600c300c301ff83ffc300c300c300c300c300c3ffc1ff80000:0c16123361616103";
    private static final String LOCK_OPEN_DIGEST =
            "0000007800fc008c018601843ff07ff8601860186018601860187ff83ff00000:03050d4b43434306";
    private static final String FIND_HORN_DIGEST =
            "000000000006001e003e3fe6ff86c006fe06ffc6c6f67e3e780e000400000000:0001029c9c926100";

    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void yadeaRulesParsePowerSwitchBidirectionalLockNoFourWheelBleAndCrossVersionTrust() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/yadea/v1/icon.webp"));
        assertEquals(256, BrandIcons.header(icon).width());
        byte[] preview = Files.readAllBytes(dir.resolve("assets/yadea/v1/preview.webp"));
        assertEquals(512, BrandIcons.header(preview).width());

        byte[] rawJson = Files.readAllBytes(dir.resolve("yadea.json"));
        byte[] signedBytes = Files.readAllBytes(dir.resolve("yadea-v1.brandpack"));
        BrandPack pack = BrandPackStore.verified(signedBytes);
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()),
                pack);

        assertEquals("YADEA", pack.id());
        assertEquals("雅迪智行", pack.name());
        assertEquals(VehicleType.TWO_WHEEL, pack.vehicleType());
        assertTrue(pack.isTwoWheel());
        assertEquals(223, pack.minPhoneVersionCode());
        assertEquals("com.yadea.smartmoto", pack.packageName());
        assertEquals(88100L, pack.officialVersion());
        assertFalse(pack.controls().foregroundLaunch());
        assertTrue(pack.matchesLayout("widget_vehicle_new"));
        assertTrue(pack.matchesLayout("widget_vehicle_action"));

        // 8.8.15 (88150) signed with the same official Yadea cert is trusted seamlessly
        BrandPack.OfficialState state8815 = pack.evaluateOfficialState(true, true, 88150L, "8.8.15");
        assertTrue(state8815.trusted());

        // power_on alias maps to CarAction.ENGINE with two-wheel label "电源" (never "发动机")
        assertEquals("电源", pack.controls().actionLabels().get(CarAction.ENGINE));
        assertEquals("车锁", pack.controls().actionLabels().get(CarAction.LOCK));
        assertEquals("寻车", pack.controls().actionLabels().get(CarAction.FIND));
        assertFalse(pack.controls().actionLabels().containsKey(CarAction.CLIMATE));
        assertFalse(pack.controls().actionLabels().containsKey(CarAction.WINDOW_OPEN));

        // Verify counter-intuitive Yadea drawable naming:
        // mipmap/widget_ic_lock = power off -> OPEN, mipmap/widget_ic_unlock = power on -> CLOSE
        // mipmap/widget_ic_close = padlock closed -> UNLOCK, mipmap/widget_ic_open = padlock open -> LOCK
        Map<String, WidgetIcons.Match> iconMap = pack.controls().icons();
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN), iconMap.get("lock"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.CLOSE), iconMap.get("unlock"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK), iconMap.get("close"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK), iconMap.get("open"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, ""), iconMap.get("find"));

        BrandConfig brand = new BrandConfig(pack);
        assertEquals(BrandConfig.YADEA_NAMESPACE, brand.namespace);
        assertEquals(VehicleType.TWO_WHEEL, brand.vehicleType());
        List<String> derived = BrandResourceCenter.deriveFeatures(pack);
        assertTrue(derived.contains("电源"));
        assertTrue(derived.contains("车锁"));
        assertTrue(derived.contains("寻车"));
        assertFalse(derived.contains("发动机"));
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(brand));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 24, 12, 30).atZone(zone).toInstant().toEpochMilli();
        Map<String, String> texts = Map.of(
                "widget_vehicle_battery", "86",
                "widget_vehicle_power", "已锁车",
                "widget_vehicle_updated", "更新于 12:18");
        VehicleStatus reading = pack.read(
                k -> texts.getOrDefault(k, ""),
                Set.of("widget_vehicle_content", "widget_vehicle_progress")::contains,
                bars -> 86,
                now, zone, true);
        assertEquals(Integer.valueOf(86), reading.electricPercent());
        assertNull(reading.electricKm());
        assertNull(reading.fuelKm());
        assertNull(reading.fuelPercent());
        assertEquals("已锁车", reading.motion());

        // Offline overlay or dashed battery placeholder must yield EMPTY (no fake ProgressBar SOC)
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> texts.getOrDefault(k, ""),
                Set.of("widget_vehicle_content", "widget_vehicle_offline")::contains,
                bars -> 86,
                now, zone, true));
        Map<String, String> dashedTexts = Map.of(
                "widget_vehicle_battery", "--",
                "widget_vehicle_power", "已锁车",
                "widget_vehicle_updated", "更新于 12:18");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> dashedTexts.getOrDefault(k, ""),
                Set.of("widget_vehicle_content", "widget_vehicle_progress")::contains,
                bars -> 50,
                now, zone, true));

        WidgetIcons.Match closedLock = WidgetIcons.matchYadeaVehicleDigest16(LOCK_CLOSED_DIGEST);
        assertNotNull(closedLock);
        assertEquals(CarAction.LOCK, closedLock.action());
        assertEquals(ControlDirection.UNLOCK, closedLock.direction());
        WidgetIcons.Match openLock = WidgetIcons.matchYadeaVehicleDigest16(LOCK_OPEN_DIGEST);
        assertNotNull(openLock);
        assertEquals(CarAction.LOCK, openLock.action());
        assertEquals(ControlDirection.LOCK, openLock.direction());
        assertEquals(CarAction.FIND, WidgetIcons.matchYadeaVehicleDigest16(FIND_HORN_DIGEST).action());
        assertNull(WidgetIcons.matchYadeaVehicleDigest16(LOGO_DIGEST));
        assertNull(WidgetIcons.matchYadeaVehicleDigest16(REFRESH_DIGEST));

        assertTrue(MiHomeVoice.enabled(BrandConfig.YADEA_NAMESPACE, MiHomeVoice.Command.ENGINE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.YADEA_NAMESPACE, MiHomeVoice.Command.ENGINE_OPEN));
        assertTrue(MiHomeVoice.enabled(BrandConfig.YADEA_NAMESPACE, MiHomeVoice.Command.ENGINE_CLOSE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.YADEA_NAMESPACE, MiHomeVoice.Command.LOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.YADEA_NAMESPACE, MiHomeVoice.Command.UNLOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.YADEA_NAMESPACE, MiHomeVoice.Command.FIND));
        assertFalse(MiHomeVoice.enabled(BrandConfig.YADEA_NAMESPACE, MiHomeVoice.Command.CLIMATE));
        assertFalse(MiHomeVoice.enabled(BrandConfig.YADEA_NAMESPACE, MiHomeVoice.Command.WINDOW_OPEN));
    }
}
