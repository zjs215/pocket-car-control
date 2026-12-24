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

public final class BestuneBrandPackTest {
    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void bestuneRulesParseAssetsTelemetryFindVariantsBleAndVoice() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/bestune/v1/icon.webp"));
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(icon);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        byte[] preview = Files.readAllBytes(dir.resolve("assets/bestune/v1/preview.webp"));
        BrandIcons.ImageInfo previewInfo = BrandIcons.header(preview);
        assertEquals("image/webp", previewInfo.mimeType());
        assertEquals(512, previewInfo.width());
        assertEquals(240, previewInfo.height());

        byte[] rawJson = Files.readAllBytes(dir.resolve("bestune.json"));
        Path signed = dir.resolve("bestune-v1.brandpack");
        assertTrue(Files.isRegularFile(signed));
        byte[] signedBytes = Files.readAllBytes(signed);
        String kid = new JSONObject(new String(signedBytes, StandardCharsets.UTF_8)).getString("kid");
        assertEquals("50d365f3cdc03364", kid);
        BrandPack pack = BrandPackStore.verified(signedBytes);
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()),
                pack);

        assertEquals("BESTUNE", pack.id());
        assertEquals("奔腾", pack.name());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("5.4.2", pack.officialVersionName());
        assertEquals("com.qm.dms.mobile.jtclub", pack.packageName());
        assertEquals("com.qm.dms.mobile.jtclub.dlife2.cardwidget.VehState4x2WidgetProvider", pack.provider());
        assertEquals(542L, pack.officialVersion());
        assertEquals("d_life_2_widget_vehstate_4_2", pack.layout());
        assertTrue(pack.matchesLayout("d_life_2_widget_vehstate_4_4"));
        assertFalse(pack.controls().foregroundLaunch());
        assertTrue(pack.controls().minutePrecision());

        BrandConfig brand = new BrandConfig(pack);
        assertEquals(BrandConfig.BESTUNE_NAMESPACE, brand.namespace);
        assertEquals(GenericKeyEligibility.LockMode.STATEFUL_SINGLE, GenericKeyEligibility.lockMode(brand));
        assertTrue(KeySetupAdvisor.matchesBrandKeyName(brand, "Bestune_YOMI_BLE"));

        // Verify find variant labels for flash_whistle + navication_to_car (both present side-by-side in JLYD)
        WidgetIcons.Match flashWhistle = pack.controls().icons().get("ic_flash_whistle");
        WidgetIcons.Match navToCar = pack.controls().icons().get("ic_navication_to_car");
        assertNotNull(flashWhistle);
        assertNotNull(navToCar);
        assertEquals("闪灯鸣笛", flashWhistle.variantLabel());
        assertEquals("车辆位置", navToCar.variantLabel());

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 24, 5, 0).atZone(zone).toInstant().toEpochMilli();

        // EV snapshot (JLYD)
        Map<String, String> evTexts = Map.of(
                "tv_series_name", "小马",
                "tv_over_mileage", "185",
                "tv_over_mileage_unit", "km",
                "tv_over_energy", "82%",
                "tv_report_time", "更新于 12-24 04:42");
        VehicleStatus ev = pack.read(
                k -> evTexts.getOrDefault(k, ""),
                Set.of("rl_veh_state", "tv_over_energy")::contains,
                bars -> 0,
                now, zone, true);
        assertEquals(Integer.valueOf(185), ev.totalKm());
        assertEquals(Integer.valueOf(82), ev.electricPercent());
        assertNull(ev.fuelPercent());
        assertEquals(LocalDateTime.of(2026, 12, 24, 4, 42).atZone(zone).toInstant().toEpochMilli(), ev.updatedAt());

        // XML default spaced dash placeholder "-\u2006-\u2006-" must be rejected as placeholder
        Map<String, String> unpopulated = Map.of(
                "tv_series_name", "-\u2006-\u2006-",
                "tv_over_mileage", "185",
                "tv_over_mileage_unit", "km",
                "tv_over_energy", "82%",
                "tv_report_time", "更新于 12-24 04:42");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> unpopulated.getOrDefault(k, ""),
                Set.of("rl_veh_state")::contains,
                bars -> 0, now, zone, true));

        assertTrue(MiHomeVoice.supported(BrandConfig.BESTUNE_NAMESPACE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.BESTUNE_NAMESPACE, MiHomeVoice.Command.LOCK_TOGGLE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.BESTUNE_NAMESPACE, MiHomeVoice.Command.CLIMATE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.BESTUNE_NAMESPACE, MiHomeVoice.Command.ENGINE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.BESTUNE_NAMESPACE, MiHomeVoice.Command.FIND));
    }
}
