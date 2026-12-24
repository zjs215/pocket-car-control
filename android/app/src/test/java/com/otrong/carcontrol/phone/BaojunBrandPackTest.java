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

public final class BaojunBrandPackTest {
    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static BrandPack rules() throws Exception {
        Path dir = brandPacks();
        byte[] json = Files.readAllBytes(dir.resolve("baojun.json"));
        BrandPack pack = BrandPack.parse(new JSONObject(new String(json, StandardCharsets.UTF_8)));
        assertEquals("BAOJUN", pack.id());
        assertEquals("宝骏汽车+", pack.name());
        assertEquals(1, pack.version());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("1.2.15", pack.officialVersionName());
        assertEquals("com.sgmw.baojunplus", pack.packageName());
        assertEquals("com.sgmw.baojunplus.common.widget.provider.CarWidgetControl4x2", pack.provider());
        assertEquals(720L, pack.officialVersion());
        assertEquals("1fcbb1295ae1575f1463dfd3d35d14e52b8556265a95eab90f9b297aa0ef5b3f", pack.certificate());
        assertEquals(List.of("iv_image"), pack.vehicleImages());
        assertTrue(pack.controls().foregroundLaunch());
        assertEquals(pack.icon().sha256(),
                BrandIcons.sha256(Files.readAllBytes(dir.resolve("assets").resolve(pack.icon().path()))));
        return pack;
    }

    @Test public void validatesBrandCenterAssetsSignedPackAndLayoutBoundaries() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/baojun/v1/icon.webp"));
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(icon);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        byte[] preview = Files.readAllBytes(dir.resolve("assets/baojun/v1/preview.webp"));
        BrandIcons.ImageInfo previewInfo = BrandIcons.header(preview);
        assertEquals("image/webp", previewInfo.mimeType());
        assertTrue(previewInfo.width() <= BrandIcons.MAX_DIMENSION && previewInfo.height() <= BrandIcons.MAX_DIMENSION);

        Path signed = dir.resolve("baojun-v1.brandpack");
        assertTrue(Files.isRegularFile(signed));
        byte[] signedBytes = Files.readAllBytes(signed);
        assertEquals("50d365f3cdc03364", new JSONObject(new String(signedBytes, StandardCharsets.UTF_8)).getString("kid"));
        BrandPack verified = BrandPackStore.verified(signedBytes);
        byte[] rawJson = Files.readAllBytes(dir.resolve("baojun.json"));
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), verified.payloadSha256()),
                verified);

        BrandConfig config = new BrandConfig(verified);
        assertTrue(verified.matchesLayout("layout_car_widget_control_4x2"));
        assertTrue(verified.matchesLayout("layout_car_widget_control_4x5"));
        assertTrue(verified.matchesLayout("layout_car_widget_control_phev_4x5"));
        assertTrue(verified.matchesLayout("layout_car_widget_control_2x2"));
        // Telemetry-only CarWidget4x2 / CarWidget2x2 / CarWidget4x5 (no control slots) must not match
        assertFalse(verified.matchesLayout("layout_car_widget_4x2"));
        assertFalse(verified.matchesLayout("layout_car_widget_2x2"));
        assertFalse(verified.matchesLayout("layout_car_widget_4x5"));
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(config));
        assertFalse(GenericKeyEligibility.supportsBrand(config));
        assertTrue(GenericKeyEligibility.blockedByForegroundLaunch(config, null));
    }

    @Test public void readsEvAndPhevControlWidgetsAndBlocksNoDataOrPlaceholder() throws Exception {
        BrandPack pack = rules();
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 24, 14, 0).atZone(zone).toInstant().toEpochMilli();

        // 1. 4x2 EV control card matching official preview ("宝骏悦也PLUS", "10-17 09:52", "49")
        Map<String, String> ev4x2 = Map.of(
                "tv_car_name", "宝骏悦也PLUS",
                "tv_battery", "49",
                "tv_time", "12-24 13:23");
        VehicleStatus evReading = pack.read(key -> ev4x2.getOrDefault(key, ""),
                Set.of("ll_root", "bar_battery")::contains,
                bars -> bars.contains("bar_battery") ? 49 : null, now, zone, true);
        assertEquals(Integer.valueOf(49), evReading.electricPercent());
        assertNull(evReading.fuelPercent());

        // 2. 4x5 PHEV control card ("宝骏享境PHEV", pure EV range + hybrid range)
        Map<String, String> phev4x5 = Map.of(
                "tv_car_name", "宝骏享境PHEV",
                "tv_battery", "78",
                "tv_mileage", "140",
                "tv_hybrid_mileage", "1100",
                "tv_time", "12-24 13:20");
        VehicleStatus phevReading = pack.read(key -> phev4x5.getOrDefault(key, ""),
                Set.of("ll_root", "bar_battery")::contains,
                bars -> bars.contains("bar_battery") ? 78 : null, now, zone, true);
        assertEquals(Integer.valueOf(1100), phevReading.totalKm());
        assertEquals(Integer.valueOf(140), phevReading.electricKm());
        assertEquals(Integer.valueOf(78), phevReading.electricPercent());

        // 3. Guards: ly_control_no_data visible or "--" placeholder vehicle name
        assertEquals(VehicleStatus.EMPTY, pack.read(key -> ev4x2.getOrDefault(key, ""),
                Set.of("ll_root", "ly_control_no_data")::contains, bars -> null, now, zone, true));
        Map<String, String> uninit = Map.of("tv_car_name", "--", "tv_battery", "--", "tv_time", "--");
        assertEquals(VehicleStatus.EMPTY, pack.read(key -> uninit.getOrDefault(key, ""),
                Set.of("ll_root")::contains, bars -> null, now, zone, true));
    }

    @Test public void mapsDynamicControlSlotTextLabelsAndMiHomeVoiceNamespace() throws Exception {
        BrandConfig config = new BrandConfig(rules());
        assertEquals(4, config.slotModels.size());
        assertEquals("ly_control_item_0", config.slotModels.get(0).container());
        assertEquals("iv_control_icon_0", config.slotModels.get(0).icon());
        assertEquals("tv_control_name_0", config.slotModels.get(0).labelView());

        // Preview & SGMW UnifyControlBtnStat text labels
        assertEquals(new WidgetIcons.Match(CarAction.COOL, "", ControlDirection.OPEN),
                config.controls.matchTextLabel("快速降温"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN),
                config.controls.matchTextLabel("远程启动"));
        assertNull(config.controls.matchTextLabel("导航到车"));
        assertNull(config.controls.matchTextLabel("车辆体检"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                config.controls.matchTextLabel("已上锁"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                config.controls.matchTextLabel("已解锁"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
                config.controls.matchTextLabel("开空调"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN),
                config.controls.matchTextLabel("开后备箱"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN),
                config.controls.matchTextLabel("车窗已关"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null),
                config.controls.matchTextLabel("双闪鸣笛"));

        // Mi Home voice namespace BAOJUN_EXTERNAL (20 commands)
        assertEquals(BrandConfig.BAOJUN_NAMESPACE, config.namespace);
        assertTrue(MiHomeVoice.supported(config.namespace));
        Map<String, CarAction> expected = new HashMap<>();
        expected.put("TEST", null);
        expected.put("LOCK_TOGGLE", CarAction.LOCK);
        expected.put("LOCK", CarAction.LOCK);
        expected.put("UNLOCK", CarAction.LOCK);
        expected.put("CLIMATE", CarAction.CLIMATE);
        expected.put("CLIMATE_OPEN", CarAction.CLIMATE);
        expected.put("CLIMATE_CLOSE", CarAction.CLIMATE);
        expected.put("TRUNK", CarAction.TRUNK);
        expected.put("TRUNK_OPEN", CarAction.TRUNK);
        expected.put("TRUNK_CLOSE", CarAction.TRUNK);
        expected.put("WINDOW_TOGGLE", CarAction.WINDOW_OPEN);
        expected.put("WINDOW_OPEN", CarAction.WINDOW_OPEN);
        expected.put("WINDOW_CLOSE", CarAction.WINDOW_OPEN);
        expected.put("SUNROOF", CarAction.SUNROOF);
        expected.put("ENGINE", CarAction.ENGINE);
        expected.put("ENGINE_OPEN", CarAction.ENGINE);
        expected.put("ENGINE_CLOSE", CarAction.ENGINE);
        expected.put("HEAT", CarAction.HEAT);
        expected.put("COOL", CarAction.COOL);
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
