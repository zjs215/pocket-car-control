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

public final class NinebotBrandPackTest {
    private static final String LOGO_DIGEST =
            "6000e000e000e480f4bbfffffffffffffffffffffffdfffde000e000e0006000:0000000000000000";
    private static final String REFRESH_DIGEST =
            "0000000007e00c380018200c60047004200e2006300418001c3007e000000000:0c1361614161120c";
    private static final String LOCK_CLOSED_DIGEST =
            "0000000003c00240066006600ff01818100813c813c8100810080ff000000000:000416176d4d2300";
    private static final String SEAT_DIGEST =
            "00000000030007000d700a60161014081c08180c07e00ff80ff807e000000000:000b335331030300";
    private static final String BELL_DIGEST =
            "00000000000007801fce305c6440465e465e6440305c1fce0780000000000000:000c75d5d5650c00";

    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void ninebotRulesParseUnitlessTelemetryBidirectionalLockSeatLabelDigestIconsAndNoFourWheelBleOrAc() throws Exception {
        Path dir = brandPacks();
        // Legacy v1 signed pack remains readable & verified for existing installed devices
        BrandPack legacyV1 = BrandPackStore.verified(Files.readAllBytes(dir.resolve("ninebot-v1.brandpack")));
        assertEquals(1, legacyV1.version());

        byte[] icon = Files.readAllBytes(dir.resolve("assets/ninebot/v2/icon.webp"));
        assertEquals(256, BrandIcons.header(icon).width());
        byte[] preview = Files.readAllBytes(dir.resolve("assets/ninebot/v2/preview.webp"));
        assertEquals(512, BrandIcons.header(preview).width());

        byte[] rawJson = Files.readAllBytes(dir.resolve("ninebot.json"));
        byte[] signedBytes = Files.readAllBytes(dir.resolve("ninebot-v2.brandpack"));
        BrandPack pack = BrandPackStore.verified(signedBytes);
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()),
                pack);

        assertEquals("NINEBOT", pack.id());
        assertEquals("九号出行", pack.name());
        assertEquals(2, pack.version());
        assertEquals(VehicleType.TWO_WHEEL, pack.vehicleType());
        assertTrue(pack.isTwoWheel());
        assertEquals(223, pack.minPhoneVersionCode());
        assertEquals("cn.ninebot.ninebot", pack.packageName());
        assertEquals(610144568L, pack.officialVersion());
        assertFalse(pack.controls().foregroundLaunch());
        assertTrue(pack.matchesLayout("middle_device_app_widget"));
        assertTrue(pack.matchesLayout("middle_device_trans_app_widget"));
        assertTrue(pack.matchesLayout("mini_device_app_widget"));
        assertTrue(pack.matchesLayout("mini_device_trans_app_widget"));
        assertEquals("开座桶", pack.controls().actionLabels().get(CarAction.TRUNK));
        assertFalse(pack.controls().actionLabels().containsKey(CarAction.CLIMATE));
        assertFalse(pack.controls().actionLabels().containsKey(CarAction.WINDOW_OPEN));

        // Official 6.10.14 APK bidirectional lock & grey disabled *_g candidates
        Map<String, WidgetIcons.Match> iconMap = pack.controls().icons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                iconMap.get("btn_lock"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                iconMap.get("btn_lock_open"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, ""), iconMap.get("btn_seat"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, ""), iconMap.get("btn_seat_open"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, ""), iconMap.get("btn_light"));
        assertTrue(WidgetIcons.disabledCandidates("btn_lock").contains("btn_lock_g"));
        assertTrue(WidgetIcons.disabledCandidates("btn_lock_open").contains("btn_lock_g"));
        assertTrue(WidgetIcons.disabledCandidates("btn_seat").contains("btn_seat_g"));
        assertTrue(WidgetIcons.disabledCandidates("btn_light").contains("btn_light_g"));

        BrandConfig brand = new BrandConfig(pack);
        assertEquals(BrandConfig.NINEBOT_NAMESPACE, brand.namespace);
        assertEquals(VehicleType.TWO_WHEEL, brand.vehicleType());
        List<String> derived = BrandResourceCenter.deriveFeatures(pack);
        assertTrue(derived.contains("开座桶"));
        assertFalse(derived.contains("后备箱"));
        // Generic BLE proximity key strictly stays disabled on two-wheelers without verified bidirectional BLE/frame_b
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(brand));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 24, 5, 0).atZone(zone).toInstant().toEpochMilli();
        // tvBattery and tvMileage carry bare digits without inline '%'/'km' (sibling TextViews hold units)
        Map<String, String> texts = Map.of(
                "tvBleName", "Ninebot M95C",
                "tvBattery", "99",
                "tvMileage", "105",
                "tvLockState", "已设防(蓝牙未连接)",
                "tvRefresh", "更新于 04:41");
        VehicleStatus reading = pack.read(
                k -> texts.getOrDefault(k, ""),
                Set.of("rlDevice", "pbBattery")::contains,
                bars -> 99,
                now, zone, true);
        assertEquals(Integer.valueOf(105), reading.electricKm());
        assertEquals(Integer.valueOf(99), reading.electricPercent());
        assertNull(reading.fuelKm());
        assertNull(reading.fuelPercent());
        assertEquals("已设防(蓝牙未连接)", reading.motion());

        // Unplugged battery view yields EMPTY
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> texts.getOrDefault(k, ""),
                Set.of("rlDevice", "tvBatteryUnplugged")::contains,
                bars -> 99,
                now, zone, true));

        WidgetIcons.Match lock = WidgetIcons.matchNinebotMiddleDigest16(LOCK_CLOSED_DIGEST);
        assertNotNull(lock);
        assertEquals(CarAction.LOCK, lock.action());
        assertEquals(ControlDirection.UNLOCK, lock.direction());
        assertEquals(CarAction.TRUNK, WidgetIcons.matchNinebotMiddleDigest16(SEAT_DIGEST).action());
        assertEquals(CarAction.FIND, WidgetIcons.matchNinebotMiddleDigest16(BELL_DIGEST).action());
        assertNull(WidgetIcons.matchNinebotMiddleDigest16(LOGO_DIGEST));
        assertNull(WidgetIcons.matchNinebotMiddleDigest16(REFRESH_DIGEST));

        assertTrue(MiHomeVoice.enabled(BrandConfig.NINEBOT_NAMESPACE, MiHomeVoice.Command.TRUNK));
        assertFalse(MiHomeVoice.enabled(BrandConfig.NINEBOT_NAMESPACE, MiHomeVoice.Command.CLIMATE));
        assertFalse(MiHomeVoice.enabled(BrandConfig.NINEBOT_NAMESPACE, MiHomeVoice.Command.WINDOW_OPEN));
    }
}
