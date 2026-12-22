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

public final class WulingBrandPackTest {
    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static BrandPack rules() throws Exception {
        Path dir = brandPacks();
        byte[] json = Files.readAllBytes(dir.resolve("wuling.json"));
        BrandPack pack = BrandPack.parse(new JSONObject(new String(json, StandardCharsets.UTF_8)));
        assertEquals("WULING", pack.id());
        assertEquals("五菱汽车", pack.name());
        assertEquals(1, pack.version());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("V8.2.26", pack.officialVersionName());
        assertEquals("com.cloudy.linglingbang", pack.packageName());
        assertEquals("com.cloudy.linglingbang.app.widget.provider.CarWidgetControl4x2", pack.provider());
        assertEquals(1956L, pack.officialVersion());
        assertEquals("1fcbb1295ae1575f1463dfd3d35d14e52b8556265a95eab90f9b297aa0ef5b3f", pack.certificate());
        assertEquals(List.of("iv_image"), pack.vehicleImages());
        assertTrue(pack.controls().foregroundLaunch());
        assertEquals(pack.icon().sha256(),
                BrandIcons.sha256(Files.readAllBytes(dir.resolve("assets").resolve(pack.icon().path()))));
        return pack;
    }

    @Test public void validatesBrandCenterAssetsSignedPackAndForegroundLaunchEligibility() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/wuling/v1/icon.webp"));
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(icon);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        byte[] preview = Files.readAllBytes(dir.resolve("assets/wuling/v1/preview.webp"));
        assertEquals("image/webp", BrandIcons.header(preview).mimeType());

        Path signed = dir.resolve("wuling-v1.brandpack");
        assertTrue(Files.isRegularFile(signed));
        byte[] signedBytes = Files.readAllBytes(signed);
        assertEquals("50d365f3cdc03364", new JSONObject(new String(signedBytes, StandardCharsets.UTF_8)).getString("kid"));
        BrandPack verified = BrandPackStore.verified(signedBytes);
        byte[] rawJson = Files.readAllBytes(dir.resolve("wuling.json"));
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), verified.payloadSha256()),
                verified);

        BrandConfig config = new BrandConfig(verified);
        assertTrue(verified.matchesLayout("layout_car_widget_control_4x2"));
        assertTrue(verified.matchesLayout("layout_car_widget_control_4x5"));
        assertTrue(verified.matchesLayout("layout_car_widget_control_phev_4x5"));
        assertTrue(verified.matchesLayout("layout_car_widget_control_fuel_4x5"));
        assertFalse(verified.matchesLayout("layout_car_widget_2x2"));
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(config));
        assertFalse(GenericKeyEligibility.supportsBrand(config));
        assertTrue(GenericKeyEligibility.blockedByForegroundLaunch(config, null));
    }

    @Test public void readsEvPhevAndPureFuelLayoutsAndBlocksNoDataOrPlaceholder() throws Exception {
        BrandPack pack = rules();
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 22, 15, 0).atZone(zone).toInstant().toEpochMilli();

        // 1. 4x2 EV card matching official preview ("五菱星光EV", "下午 2:45", "剩余电量", "51")
        Map<String, String> ev4x2 = Map.of(
                "tv_car_name", "五菱星光EV",
                "tv_battery_label", "剩余电量",
                "tv_battery", "51",
                "tv_time", "下午 2:45");
        VehicleStatus evReading = pack.read(key -> ev4x2.getOrDefault(key, ""),
                Set.of("ll_root", "bar_battery")::contains,
                bars -> bars.contains("bar_battery") ? 51 : null, now, zone, true);
        assertEquals(Integer.valueOf(51), evReading.electricPercent());
        assertNull(evReading.fuelPercent());

        // 2. 4x5 PHEV card with "车况更新于： 14:45", hybrid range & pure EV range
        Map<String, String> phev4x5 = Map.of(
                "tv_car_name", "五菱星光PHEV",
                "tv_battery_label", "剩余电量",
                "tv_battery", "68",
                "tv_mileage", "105",
                "tv_hybrid_mileage", "980",
                "tv_time", "车况更新于： 14:45");
        VehicleStatus phevReading = pack.read(key -> phev4x5.getOrDefault(key, ""),
                Set.of("ll_root", "bar_battery")::contains,
                bars -> bars.contains("bar_battery") ? 68 : null, now, zone, true);
        assertEquals(Integer.valueOf(980), phevReading.totalKm());
        assertEquals(Integer.valueOf(105), phevReading.electricKm());
        assertEquals(Integer.valueOf(68), phevReading.electricPercent());

        // 3. Pure Fuel card ("剩余油量" + bar_battery_fuel visible) maps percentage to fuelPercent instead of electricPercent
        Map<String, String> fuelCard = Map.of(
                "tv_car_name", "五菱星辰",
                "tv_battery_label", "剩余油量",
                "tv_battery", "73",
                "tv_hybrid_mileage", "540",
                "tv_time", "更新时间：14:30");
        VehicleStatus fuelReading = pack.read(key -> fuelCard.getOrDefault(key, ""),
                Set.of("ll_root", "bar_battery_fuel")::contains,
                bars -> bars.contains("bar_battery_fuel") ? 73 : null, now, zone, true);
        assertEquals(Integer.valueOf(540), fuelReading.totalKm());
        assertEquals(Integer.valueOf(73), fuelReading.fuelPercent());
        assertNull(fuelReading.electricPercent());

        // 4. Guards: ly_control_no_data visible or "--" placeholder vehicle name
        assertEquals(VehicleStatus.EMPTY, pack.read(key -> ev4x2.getOrDefault(key, ""),
                Set.of("ll_root", "ly_control_no_data")::contains, bars -> null, now, zone, true));
        Map<String, String> uninit = Map.of("tv_car_name", "--", "tv_battery", "--", "tv_time", "--");
        assertEquals(VehicleStatus.EMPTY, pack.read(key -> uninit.getOrDefault(key, ""),
                Set.of("ll_root")::contains, bars -> null, now, zone, true));
    }

    @Test public void mapsBothStateAndActionSlotTextLabelsPlusIconsAndMiHomeVoice() throws Exception {
        BrandConfig config = new BrandConfig(rules());
        assertEquals(4, config.slotModels.size());
        assertEquals("ly_control_item_0", config.slotModels.get(0).container());
        assertEquals("iv_control_icon_0", config.slotModels.get(0).icon());
        assertEquals("tv_control_name_0", config.slotModels.get(0).labelView());

        // State labels on live preview ("已上锁" -> current LOCKED -> next UNLOCK; "车窗已关" -> next OPEN)
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                config.controls.matchTextLabel("已上锁"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                config.controls.matchTextLabel("已解锁"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                config.controls.matchTextLabel("开车锁"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                config.controls.matchTextLabel("关车锁"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN),
                config.controls.matchTextLabel("开后备箱"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE),
                config.controls.matchTextLabel("关后备箱"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN),
                config.controls.matchTextLabel("车窗已关"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.CLOSE),
                config.controls.matchTextLabel("车窗已开"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null),
                config.controls.matchTextLabel("双闪鸣笛"));

        // Icon table check
        Map<String, WidgetIcons.Match> icons = config.controls.icons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("lock_normal"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                icons.get("lock_doing"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", null), icons.get("remote_fire"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), icons.get("find_normal"));

        // Mi Home voice namespace WULING_EXTERNAL
        assertEquals(BrandConfig.WULING_NAMESPACE, config.namespace);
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
