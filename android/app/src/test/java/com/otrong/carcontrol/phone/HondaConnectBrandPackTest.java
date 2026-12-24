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

public final class HondaConnectBrandPackTest {
    private static final String SETTINGS_DIGEST =
            "000002400ff01998181833cc66666666766e3bdc181819981ff8066000000000:142b295455291700";
    private static final String CLIMATE_OPEN_DIGEST =
            "000001c001e001b03f90239067f07ffc3ffe0ffe0ffc0ff80f80078003000000:040a4a97131b1808";
    private static final String CLIMATE_CLOSE_DIGEST =
            "000001c011e039b03f903f906ff07ffc3ffe0ffe0ffc0ff80fb8079003000000:042a3a871b131b08";
    private static final String FIND_LIGHT_DIGEST =
            "0000000000001cfc3c840084009c38bc78fc00fc00fc3cfc3cfc000000000000:0021296963272700";
    private static final String FIND_HORN_DIGEST =
            "00000000002003103f183148276c2f2c3f2c3f6c3f483f180310002000000000:000b6d1d1d1d0b00";

    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void hondaConnectRulesParseCollectionSlotsSpacedDashesAndDigestIcons() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/hondaconnect/v2/icon.webp"));
        assertEquals(256, BrandIcons.header(icon).width());
        byte[] preview = Files.readAllBytes(dir.resolve("assets/hondaconnect/v2/preview.webp"));
        assertEquals(512, BrandIcons.header(preview).width());

        byte[] rawJson = Files.readAllBytes(dir.resolve("hondaconnect.json"));
        byte[] signedBytes = Files.readAllBytes(dir.resolve("hondaconnect-v2.brandpack"));
        BrandPack pack = BrandPackStore.verified(signedBytes);
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()),
                pack);

        assertEquals("HONDACONNECT", pack.id());
        assertEquals("智导互联", pack.name());
        assertEquals(2, pack.version());
        assertEquals(228, pack.minPhoneVersionCode());
        assertEquals("com.honda.vspAppAndroid", pack.packageName());
        assertEquals(91L, pack.officialVersion());
        assertFalse(pack.controls().foregroundLaunch());

        BrandConfig brand = new BrandConfig(pack);
        assertEquals(BrandConfig.HONDACONNECT_NAMESPACE, brand.namespace);
        assertTrue(brand.hasCollectionSlots());
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(brand));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 24, 5, 0).atZone(zone).toInstant().toEpochMilli();

        // Unrefreshed ZZEM state with spaced dashes "- -" and val=0 progress bars must return EMPTY (no 0% leak)
        Map<String, String> unrefreshed = Map.of(
                "tv_widget_car_name", "CR-V",
                "tv_widget_mileage", "- -",
                "tv_widget_mileage_desc", "km",
                "tv_oil_hybrid", "- -",
                "tv_widget_car_lock", "车锁已闭锁",
                "tv_widget_car_update_time", "- -");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> unrefreshed.getOrDefault(k, ""),
                Set.of("ll_remaining_endurance", "pb_oil_hybrid_light")::contains,
                bars -> 0, now, zone, true));

        // Refreshed fuel/HEV reading where EV container is GONE ("- -") and oil is 76%
        Map<String, String> refreshed = Map.of(
                "tv_widget_car_name", "CR-V",
                "tv_widget_mileage", "540",
                "tv_widget_mileage_desc", "km",
                "tv_oil_hybrid", "76",
                "tv_evn_hybrid", "- -",
                "tv_widget_car_lock", "车锁已闭锁",
                "tv_widget_car_update_time", "12-24 04:30");
        VehicleStatus reading = pack.read(
                k -> refreshed.getOrDefault(k, ""),
                Set.of("ll_remaining_endurance", "pb_oil_hybrid_light")::contains,
                bars -> bars.contains("pb_oil_hybrid_light") ? 76 : 0,
                now, zone, true);
        assertEquals(Integer.valueOf(540), reading.totalKm());
        assertEquals(Integer.valueOf(76), reading.fuelPercent());
        assertNull(reading.electricPercent());
        assertEquals("车锁已闭锁", reading.motion());

        WidgetIcons.Match openAc = WidgetIcons.matchHondaConnectMiddleDigest16(CLIMATE_OPEN_DIGEST);
        WidgetIcons.Match closeAc = WidgetIcons.matchHondaConnectMiddleDigest16(CLIMATE_CLOSE_DIGEST);
        WidgetIcons.Match light = WidgetIcons.matchHondaConnectMiddleDigest16(FIND_LIGHT_DIGEST);
        WidgetIcons.Match horn = WidgetIcons.matchHondaConnectMiddleDigest16(FIND_HORN_DIGEST);
        assertNotNull(openAc);
        assertNotNull(closeAc);
        assertEquals(ControlDirection.OPEN, openAc.direction());
        assertEquals(ControlDirection.CLOSE, closeAc.direction());
        assertEquals("闪灯", light.variantLabel());
        assertEquals("鸣笛", horn.variantLabel());
        assertNull(WidgetIcons.matchHondaConnectMiddleDigest16(SETTINGS_DIGEST));
    }
}
