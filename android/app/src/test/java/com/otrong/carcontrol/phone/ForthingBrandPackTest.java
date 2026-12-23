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

public final class ForthingBrandPackTest {
    private static final String REFRESH_DIGEST =
            "00000ff03e3c700e600ec006c000c003c003000360037006700e3e7c0ff00000:0f71c08080e0710f";
    private static final String LOCK_CLOSED_DIGEST =
            "018007e00e700c300c300c303ffc7ffe7ffe7ffe7ffe7ffe7ffe7ffe7ffe3ffc:0e32333313131303";
    private static final String TRUNK_DIGEST =
            "000000003f807fe00078001c0006018603c607e63ffe7ffc03c0018000000000:000e030c0c0f0c00";
    private static final String AIR_DIGEST =
            "008001e001f001f03ff07ff07ff0fffe7fff0ffe0ffe0ffc0f800f8007800100:06063737131b1808";
    private static final String FIND_DIGEST =
            "0000038007980f8c7fa6ffb6ff9aff9bff9bff9affb67fa60f8c079803900000:0a191a1a1a1a190a";

    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void forthingRulesParseAssetsTelemetryDigestIconsAndVoice() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/forthing/v1/icon.webp"));
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(icon);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        byte[] preview = Files.readAllBytes(dir.resolve("assets/forthing/v1/preview.webp"));
        BrandIcons.ImageInfo previewInfo = BrandIcons.header(preview);
        assertEquals("image/webp", previewInfo.mimeType());
        assertEquals(512, previewInfo.width());
        assertEquals(240, previewInfo.height());

        byte[] rawJson = Files.readAllBytes(dir.resolve("forthing.json"));
        Path signed = dir.resolve("forthing-v1.brandpack");
        assertTrue(Files.isRegularFile(signed));
        byte[] signedBytes = Files.readAllBytes(signed);
        String kid = new JSONObject(new String(signedBytes, StandardCharsets.UTF_8)).getString("kid");
        assertEquals("50d365f3cdc03364", kid);
        assertTrue(BrandPackStore.trustedKeyIds().contains(kid));
        BrandPack pack = BrandPackStore.verified(signedBytes);
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()),
                pack);

        assertEquals("FORTHING", pack.id());
        assertEquals("东风风行", pack.name());
        assertEquals(1, pack.version());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("3.3.6", pack.officialVersionName());
        assertEquals("com.dflq.aifx", pack.packageName());
        assertEquals("com.dflzm.dflzm.car.widget.CarWidget4x2", pack.provider());
        assertEquals(40112L, pack.officialVersion());
        assertEquals("widget_car_4x2", pack.layout());
        assertFalse(pack.controls().foregroundLaunch());
        assertTrue(pack.controls().minutePrecision());
        assertEquals(pack.icon().sha256(), BrandIcons.sha256(icon));

        BrandConfig brand = new BrandConfig(pack);
        assertEquals(BrandConfig.FORTHING_NAMESPACE, brand.namespace);
        // Only parked closed-lock digest is captured in frame_a; generic BLE key stays disabled until unlocked frame_b is verified.
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(brand));
        assertTrue(KeySetupAdvisor.matchesBrandKeyName(brand, "Forthing_S7_BLE"));
        assertTrue(KeySetupAdvisor.matchesBrandKeyName(brand, "Xinghai_Key"));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 23, 21, 50).atZone(zone).toInstant().toEpochMilli();

        // Pure EV snapshot (Xinghai S7 NUYZ: layout_fuel is GONE so hidden progress_fuel=0 & tv_fuel_rang="km" are excluded)
        Map<String, String> evTexts = Map.of(
                "tv_car_main_series_name", "星海S7",
                "tv_car_main_mileage_info", "345",
                "tv_car_main_mileage_unit", "km",
                "tv_electric_rang", "62%",
                "tv_update_time", "12-23 21:48");
        VehicleStatus evReading = pack.read(
                k -> evTexts.getOrDefault(k, ""),
                Set.of("layout_data", "layout_electric", "progress_electric")::contains,
                bars -> bars.contains("progress_electric") ? 62 : null,
                now, zone, true);
        assertEquals(Integer.valueOf(345), evReading.totalKm());
        assertEquals(Integer.valueOf(62), evReading.electricPercent());
        assertNull(evReading.fuelKm());
        assertNull(evReading.fuelPercent());
        assertEquals(LocalDateTime.of(2026, 12, 23, 21, 48).atZone(zone).toInstant().toEpochMilli(),
                evReading.updatedAt());

        // EREV / PHEV variant where layout_fuel is visible
        Map<String, String> erevTexts = Map.of(
                "tv_car_main_series_name", "星海S7增程",
                "tv_car_main_mileage_info", "980",
                "tv_car_main_mileage_unit", "km",
                "tv_electric_rang", "235km",
                "tv_fuel_rang", "745km",
                "tv_update_time", "12-23 21:48");
        VehicleStatus erevReading = pack.read(
                k -> erevTexts.getOrDefault(k, ""),
                Set.of("layout_data", "layout_electric", "layout_fuel", "progress_electric", "progress_fuel")::contains,
                bars -> {
                    if (bars.contains("progress_electric")) return 88;
                    if (bars.contains("progress_fuel")) return 75;
                    return null;
                },
                now, zone, true);
        assertEquals(Integer.valueOf(980), erevReading.totalKm());
        assertEquals(Integer.valueOf(235), erevReading.electricKm());
        assertEquals(Integer.valueOf(88), erevReading.electricPercent());
        assertEquals(Integer.valueOf(745), erevReading.fuelKm());
        assertEquals(Integer.valueOf(75), erevReading.fuelPercent());

        // Unlogged gate (tv_no_data visible -> EMPTY)
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> evTexts.getOrDefault(k, ""),
                Set.of("layout_data", "tv_no_data")::contains,
                bars -> 62, now, zone, true));

        // Verify all 4 control icon digest16 fingerprints from NUYZ-snap.json
        WidgetIcons.Match lock = WidgetIcons.matchForthing4x2Digest16(LOCK_CLOSED_DIGEST);
        assertNotNull(lock);
        assertEquals(CarAction.LOCK, lock.action());
        assertEquals(WidgetTree.LOCKED, lock.lockState());
        assertEquals(ControlDirection.UNLOCK, lock.direction());

        WidgetIcons.Match trunk = WidgetIcons.matchForthing4x2Digest16(TRUNK_DIGEST);
        assertNotNull(trunk);
        assertEquals(CarAction.TRUNK, trunk.action());
        assertNull(trunk.direction());
        assertTrue(pack.controls().isStatelessTap(CarAction.TRUNK));

        WidgetIcons.Match climate = WidgetIcons.matchForthing4x2Digest16(AIR_DIGEST);
        assertNotNull(climate);
        assertEquals(CarAction.CLIMATE, climate.action());
        assertNull(climate.direction());
        assertTrue(pack.controls().isStatelessTap(CarAction.CLIMATE));

        WidgetIcons.Match find = WidgetIcons.matchForthing4x2Digest16(FIND_DIGEST);
        assertNotNull(find);
        assertEquals(CarAction.FIND, find.action());
        assertNull(find.direction());

        // Refresh arrow icon ic_1 and blank digest must never collide with any control button
        assertNull(WidgetIcons.matchForthing4x2Digest16(REFRESH_DIGEST));
        assertNull(WidgetIcons.matchForthing4x2Digest16("0".repeat(64) + ":" + "0".repeat(16)));

        // Voice support
        assertTrue(MiHomeVoice.supported(BrandConfig.FORTHING_NAMESPACE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FORTHING_NAMESPACE, MiHomeVoice.Command.LOCK_TOGGLE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FORTHING_NAMESPACE, MiHomeVoice.Command.LOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FORTHING_NAMESPACE, MiHomeVoice.Command.UNLOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FORTHING_NAMESPACE, MiHomeVoice.Command.CLIMATE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FORTHING_NAMESPACE, MiHomeVoice.Command.TRUNK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FORTHING_NAMESPACE, MiHomeVoice.Command.FIND));
        assertFalse(MiHomeVoice.enabled(BrandConfig.FORTHING_NAMESPACE, MiHomeVoice.Command.WINDOW_OPEN));
    }
}
