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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class QiankunBrandPackTest {
    private static final String BOLT_DIGEST =
            "00000000000000800180038007800ff80ff003e001c001c00180010000000000:000c0c0f060c0c08";
    private static final String REFRESH_DIGEST =
            "000001800ff01818300c20042004600c600020002000300018180ff000000000:0000000000000000";
    private static final String LOCK_DIGEST =
            "000003c00660042004200ff83ffc300c300c318c318c300c300c300c1ff80000:0000000000000000";
    private static final String CLIMATE_DIGEST =
            "000000000ef01fd8330c230c23fc33f81ff83fcc30c430cc1be80e7000000000:0000000000000000";
    private static final String WINDOW_DIGEST =
            "0000000007fc0c06185a30b260027ffe40024002400240027ffe3ffc00000000:0000000000000000";
    private static final String FIND_DIGEST =
            "000000000008003c01e41f043c04240424043c041f8406e4023c020800000000:0000000000000000";

    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void qiankunRulesParseForegroundLaunchTelemetryLabelsAndDigestIcons() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/qiankun/v1/icon.webp"));
        assertEquals(256, BrandIcons.header(icon).width());
        byte[] preview = Files.readAllBytes(dir.resolve("assets/qiankun/v1/preview.webp"));
        assertEquals(512, BrandIcons.header(preview).width());

        byte[] rawJson = Files.readAllBytes(dir.resolve("qiankun.json"));
        byte[] signedBytes = Files.readAllBytes(dir.resolve("qiankun-v1.brandpack"));
        BrandPack pack = BrandPackStore.verified(signedBytes);
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()),
                pack);

        assertEquals("QIANKUN", pack.id());
        assertEquals("华为乾崑", pack.name());
        assertEquals("com.yinwang.qiankunapp", pack.packageName());
        assertEquals(2005302L, pack.officialVersion());
        assertTrue(pack.controls().foregroundLaunch());

        BrandConfig brand = new BrandConfig(pack);
        assertEquals(BrandConfig.QIANKUN_NAMESPACE, brand.namespace);
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(brand));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 24, 5, 0).atZone(zone).toInstant().toEpochMilli();
        Map<String, String> texts = Map.of(
                "appwidget_vehicle_4x4_vehicle_name", "阿维塔07",
                "appwidget_vehicle_4x4_vehicle_move_status", "驻车中",
                "appwidget_vehicle_4x4_total_mileage_value", "610",
                "appwidget_vehicle_4x4_total_mileage_unit", "km",
                "appwidget_vehicle_4x4_fuel_range", "10%",
                "appwidget_vehicle_4x4_electric_range", "92%",
                "appwidget_last_update_time", "更新于 12-24 04:38");
        VehicleStatus reading = pack.read(
                k -> texts.getOrDefault(k, ""),
                Set.of("appwidget_vehicle_4x4_content", "appwidget_vehicle_4x4_electric_progress_green",
                        "appwidget_vehicle_4x4_fuel_progress")::contains,
                bars -> bars.contains("appwidget_vehicle_4x4_fuel_progress") ? 10 : 92,
                now, zone, true);
        assertEquals(Integer.valueOf(610), reading.totalKm());
        assertEquals(Integer.valueOf(92), reading.electricPercent());
        assertEquals(Integer.valueOf(10), reading.fuelPercent());
        assertEquals("驻车中", reading.motion());

        assertEquals(CarAction.LOCK, pack.controls().matchTextLabel("车锁").action());
        assertEquals(CarAction.CLIMATE, pack.controls().matchTextLabel("空调").action());
        assertEquals(CarAction.WINDOW_OPEN, pack.controls().matchTextLabel("车窗").action());
        assertEquals(CarAction.FIND, pack.controls().matchTextLabel("闪灯鸣笛").action());

        assertNotNull(WidgetIcons.matchQiankun4x4Digest16(LOCK_DIGEST));
        assertEquals(CarAction.CLIMATE, WidgetIcons.matchQiankun4x4Digest16(CLIMATE_DIGEST).action());
        assertEquals(CarAction.WINDOW_OPEN, WidgetIcons.matchQiankun4x4Digest16(WINDOW_DIGEST).action());
        assertEquals(CarAction.FIND, WidgetIcons.matchQiankun4x4Digest16(FIND_DIGEST).action());
        assertNull(WidgetIcons.matchQiankun4x4Digest16(BOLT_DIGEST));
        assertNull(WidgetIcons.matchQiankun4x4Digest16(REFRESH_DIGEST));
    }
}
