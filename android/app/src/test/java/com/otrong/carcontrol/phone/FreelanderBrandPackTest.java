package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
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

public final class FreelanderBrandPackTest {
    private static Path brandPacks() {
        List<String> candidates = Arrays.asList("../../brand-packs", "../brand-packs", "brand-packs");
        for (int i = 0; i < candidates.size(); i++) {
            Path p = Paths.get(candidates.get(i));
            if (Files.isDirectory(p)) {
                return p;
            }
        }
        throw new IllegalStateException("brand-packs directory not found");
    }

    @Test
    public void freelanderPackValidatesSignedBundlePhevTelemetryDigestFallbackAndVoice() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/freelander/v1/icon.webp"));
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(icon);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        byte[] preview = Files.readAllBytes(dir.resolve("assets/freelander/v1/preview.webp"));
        assertEquals("image/webp", BrandIcons.header(preview).mimeType());

        Path signed = dir.resolve("freelander-v1.brandpack");
        assertTrue(Files.isRegularFile(signed));
        byte[] signedBytes = Files.readAllBytes(signed);
        String kid = new JSONObject(new String(signedBytes, StandardCharsets.UTF_8)).getString("kid");
        assertTrue(BrandPackStore.trustedKeyIds().contains(kid));

        BrandPack verified = BrandPackStore.verified(signedBytes);
        byte[] rawJson = Files.readAllBytes(dir.resolve("freelander.json"));
        assertEquals(
                BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), verified.payloadSha256()),
                verified);
        assertEquals("FREELANDER", verified.id());
        assertEquals("FREELANDER神行者", verified.name());
        assertEquals(1, verified.version());
        assertEquals(203, verified.minPhoneVersionCode());
        assertEquals("1.3.1", verified.officialVersionName());
        assertEquals("com.chery.app.fr", verified.packageName());
        assertEquals("com.chery.ldk.plugin.widget.view.WidgetProviderM", verified.provider());
        assertEquals(1111241028L, verified.officialVersion());
        assertEquals("056bef899675929db084771e5938d3ec878fd77afbb937016b6bb5b7ffa02d2f", verified.certificate());
        assertEquals("widget_layout_m", verified.layout());
        assertEquals(VehicleType.CAR, verified.vehicleType());
        assertTrue(verified.controls().foregroundLaunch());
        assertEquals(verified.icon().sha256(), BrandIcons.sha256(icon));

        assertTrue(verified.matchesLayout("widget_layout_m"));
        assertTrue(verified.matchesLayout("widget_layout_l"));
        assertFalse(verified.matchesLayout("widget_layout_s"));

        // Verify PHEV dual-range & dual-progress-bar telemetry matching FB-261229-24FR-snap.json
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 29, 12, 0, 0).atZone(zone).toInstant().toEpochMilli();
        final Map<String, String> phevTexts = new HashMap<String, String>();
        phevTexts.put("car_name", "神行者8-旗舰版");
        phevTexts.put("car_warning", "已锁车");
        phevTexts.put("car_number", "665");
        phevTexts.put("car_unit", "km");
        phevTexts.put("car_oil", "520km");
        phevTexts.put("car_electric", "145km");
        phevTexts.put("car_time", "更新时间：2026-12-29 11:54:13");

        final Set<String> visibleHasCar = Collections.singleton("ll_hascar");
        VehicleStatus phevReading = verified.read(
                key -> phevTexts.containsKey(key) ? phevTexts.get(key) : "",
                visibleHasCar::contains,
                bars -> {
                    if (bars.contains("progress_electric")) return Integer.valueOf(72);
                    if (bars.contains("progress_oil")) return Integer.valueOf(68);
                    return null;
                },
                now, zone, true);
        assertEquals(Integer.valueOf(665), phevReading.totalKm());
        assertEquals(Integer.valueOf(145), phevReading.electricKm());
        assertEquals(Integer.valueOf(72), phevReading.electricPercent());
        assertEquals(Integer.valueOf(520), phevReading.fuelKm());
        assertEquals(Integer.valueOf(68), phevReading.fuelPercent());
        assertEquals("已锁车", phevReading.motion());
        assertEquals(
                LocalDateTime.of(2026, 12, 29, 11, 54, 13).atZone(zone).toInstant().toEpochMilli(),
                phevReading.updatedAt());

        // No-car / login overlay visible -> EMPTY
        final Set<String> visibleNoCar = new HashSet<String>(Arrays.asList("ll_hascar", "ll_nocar"));
        assertEquals(VehicleStatus.EMPTY, verified.read(
                key -> phevTexts.containsKey(key) ? phevTexts.get(key) : "",
                visibleNoCar::contains,
                bars -> Integer.valueOf(72),
                now, zone, true));

        // Snapshot digest16 fallback verification (FB-261229-24FR ic_4..ic_7)
        WidgetIcons.Match lockMatch = WidgetIcons.matchFreelander4x2Digest16(
                "00000000000003c00660042004200ff010081188118810080fd0000000000000:000c161329290b00");
        assertNotNull(lockMatch);
        assertEquals(CarAction.LOCK, lockMatch.action());
        assertEquals(WidgetTree.LOCKED, lockMatch.lockState());
        assertEquals(ControlDirection.UNLOCK, lockMatch.direction());

        WidgetIcons.Match climateOnMatch = WidgetIcons.matchFreelander4x2Digest16(
                "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff:01182b1716120401");
        assertNotNull(climateOnMatch);
        assertEquals(CarAction.CLIMATE, climateOnMatch.action());
        assertEquals(ControlDirection.CLOSE, climateOnMatch.direction());

        WidgetIcons.Match findMatch = WidgetIcons.matchFreelander4x2Digest16(
                "0000000000000180024004481c68106810681c68064802400180000000000000:000c157777150c00");
        assertNotNull(findMatch);
        assertEquals(CarAction.FIND, findMatch.action());

        WidgetIcons.Match trunkMatch = WidgetIcons.matchFreelander4x2Digest16(
                "00000000000007f809c003c00dc0080019c012400e20025801c0000000000000:00072c2424170c00");
        assertNotNull(trunkMatch);
        assertEquals(CarAction.TRUNK, trunkMatch.action());
        assertEquals(ControlDirection.OPEN, trunkMatch.direction());

        assertNull(WidgetIcons.matchFreelander4x2Digest16(
                "000001c00f701c38100c11cc22662626226613cc100c18080e7003c000000000:0c336d5445691700"));

        // BrandDirectory & derived features & BLE advisor & voice commands
        assertEquals(BrandDirectory.GROUP_CHERY,
                BrandDirectory.resolveMeta("freelander", "FREELANDER神行者", "com.chery.app.fr").group());
        assertNotNull(BrandDirectory.findExistingBrandByPackage(
                "com.chery.app.fr",
                BrandConfig.options(),
                Collections.<BrandConfig>emptyList(),
                Collections.<BrandCatalog.Entry>emptyList()));

        BrandConfig brand = new BrandConfig(verified);
        assertEquals(BrandConfig.FREELANDER_NAMESPACE, brand.namespace);
        assertTrue(KeySetupAdvisor.isRecommendedVehicleCandidate(
                brand, "FREELANDER_8_BLE", false, true, -62));
        assertEquals(
                Arrays.asList("车况", ForegroundLaunchPolicy.FEATURE_TAG,
                        "车锁", "空调", "后备箱", "前备箱", "车窗", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(verified));

        assertTrue(MiHomeVoice.supported(BrandConfig.FREELANDER_NAMESPACE));
        assertEquals(14, MiHomeVoice.commands(BrandConfig.FREELANDER_NAMESPACE).length);
        assertTrue(MiHomeVoice.enabled(BrandConfig.FREELANDER_NAMESPACE, MiHomeVoice.Command.LOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FREELANDER_NAMESPACE, MiHomeVoice.Command.UNLOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FREELANDER_NAMESPACE, MiHomeVoice.Command.LOCK_TOGGLE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FREELANDER_NAMESPACE, MiHomeVoice.Command.CLIMATE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FREELANDER_NAMESPACE, MiHomeVoice.Command.CLIMATE_OPEN));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FREELANDER_NAMESPACE, MiHomeVoice.Command.CLIMATE_CLOSE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FREELANDER_NAMESPACE, MiHomeVoice.Command.TRUNK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FREELANDER_NAMESPACE, MiHomeVoice.Command.TRUNK_OPEN));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FREELANDER_NAMESPACE, MiHomeVoice.Command.TRUNK_CLOSE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FREELANDER_NAMESPACE, MiHomeVoice.Command.WINDOW_TOGGLE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FREELANDER_NAMESPACE, MiHomeVoice.Command.WINDOW_OPEN));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FREELANDER_NAMESPACE, MiHomeVoice.Command.WINDOW_CLOSE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.FREELANDER_NAMESPACE, MiHomeVoice.Command.FIND));
        assertFalse(MiHomeVoice.enabled(BrandConfig.FREELANDER_NAMESPACE, MiHomeVoice.Command.ENGINE));
        assertFalse(MiHomeVoice.enabled(BrandConfig.FREELANDER_NAMESPACE, MiHomeVoice.Command.SUNROOF));
    }
}
