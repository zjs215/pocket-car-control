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

public final class TailgBrandPackTest {
    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void tailgRulesParseForegroundLaunchPowerSwitchBidirectionalDefenceAndOfflineIsolation() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/tailg/v1/icon.webp"));
        assertEquals(256, BrandIcons.header(icon).width());
        assertEquals(256, BrandIcons.header(icon).height());
        byte[] preview = Files.readAllBytes(dir.resolve("assets/tailg/v1/preview.webp"));
        assertEquals(512, BrandIcons.header(preview).width());

        byte[] rawJson = Files.readAllBytes(dir.resolve("tailg.json"));
        byte[] signedBytes = Files.readAllBytes(dir.resolve("tailg-v1.brandpack"));
        BrandPack pack = BrandPackStore.verified(signedBytes);
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()),
                pack);

        assertEquals("TAILG", pack.id());
        assertEquals("台铃智能", pack.name());
        assertEquals(VehicleType.TWO_WHEEL, pack.vehicleType());
        assertTrue(pack.isTwoWheel());
        assertEquals(223, pack.minPhoneVersionCode());
        assertEquals("com.tailg.run.intelligence", pack.packageName());
        assertEquals("com.tailg.run.intelligence.widget.MulAppWidgetProvider2", pack.provider());
        assertEquals(1081L, pack.officialVersion());
        assertTrue(pack.disablesVehicleImage());
        // Bytecode-verified: MulAppWidgetProvider2.updateIntent binds PendingIntent.getActivity -> TransparentDialogActivity
        assertTrue(pack.controls().foregroundLaunch());
        assertTrue(pack.matchesLayout("new_app_widget"));
        assertTrue(pack.matchesLayout("new_app_widget_small"));

        assertEquals("电源", pack.controls().actionLabels().get(CarAction.ENGINE));
        assertEquals("车锁", pack.controls().actionLabels().get(CarAction.LOCK));
        assertEquals("寻车", pack.controls().actionLabels().get(CarAction.FIND));
        assertFalse(pack.controls().actionLabels().containsKey(CarAction.CLIMATE));
        assertFalse(pack.controls().actionLabels().containsKey(CarAction.WINDOW_OPEN));

        Map<String, WidgetIcons.Match> iconMap = pack.controls().icons();
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN), iconMap.get("close"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.CLOSE), iconMap.get("open"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK), iconMap.get("def_close"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK), iconMap.get("def_open"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, ""), iconMap.get("find"));

        // Offline greyed icons (widget_off_elect / widget_off_def / widget_off_find) are registered as disabled candidates
        assertTrue(WidgetIcons.disabledCandidates("close").contains("off_elect"));
        assertTrue(WidgetIcons.disabledCandidates("open").contains("off_elect"));
        assertTrue(WidgetIcons.disabledCandidates("def_close").contains("off_def"));
        assertTrue(WidgetIcons.disabledCandidates("def_open").contains("off_def"));
        assertTrue(WidgetIcons.disabledCandidates("find").contains("off_find"));

        BrandConfig brand = new BrandConfig(pack);
        assertEquals(BrandConfig.TAILG_NAMESPACE, brand.namespace);
        assertEquals(VehicleType.TWO_WHEEL, brand.vehicleType());
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(brand));
        assertEquals(BrandDirectory.GROUP_TWO_WHEEL,
                BrandDirectory.resolveMeta("tailg", pack.name(), pack.packageName(), pack.vehicleType()).group());
        List<String> derived = BrandResourceCenter.deriveFeatures(pack);
        assertTrue(derived.contains("电源"));
        assertTrue(derived.contains("车锁"));
        assertTrue(derived.contains("寻车"));
        assertFalse(derived.contains("发动机"));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 24, 17, 45).atZone(zone).toInstant().toEpochMilli();
        Map<String, String> onlineTexts = Map.of(
                "widget_name", "赤兔EBK-E版",
                "widget_battery", "80%",
                "widget_trip", "79km",
                "widget_des", "已开机 设防",
                "widget_time", "更新于 17:30");
        VehicleStatus reading = pack.read(
                k -> onlineTexts.getOrDefault(k, ""),
                Set.of("ll_online", "online")::contains,
                bars -> null,
                now, zone, true);
        assertEquals(Integer.valueOf(80), reading.electricPercent());
        assertEquals(Integer.valueOf(79), reading.electricKm());
        assertNull(reading.fuelKm());
        assertNull(reading.fuelPercent());
        assertEquals("已开机 设防", reading.motion());

        // Offline badge, VIP expired overlay, or unbound overlay must yield EMPTY
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> onlineTexts.getOrDefault(k, ""),
                Set.of("ll_online", "offline")::contains,
                bars -> null,
                now, zone, true));
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> onlineTexts.getOrDefault(k, ""),
                Set.of("ll_fllow")::contains,
                bars -> null,
                now, zone, true));
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> onlineTexts.getOrDefault(k, ""),
                Set.of("ll_nocar")::contains,
                bars -> null,
                now, zone, true));

        assertTrue(MiHomeVoice.enabled(BrandConfig.TAILG_NAMESPACE, MiHomeVoice.Command.ENGINE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.TAILG_NAMESPACE, MiHomeVoice.Command.ENGINE_OPEN));
        assertTrue(MiHomeVoice.enabled(BrandConfig.TAILG_NAMESPACE, MiHomeVoice.Command.ENGINE_CLOSE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.TAILG_NAMESPACE, MiHomeVoice.Command.LOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.TAILG_NAMESPACE, MiHomeVoice.Command.UNLOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.TAILG_NAMESPACE, MiHomeVoice.Command.FIND));
        assertFalse(MiHomeVoice.enabled(BrandConfig.TAILG_NAMESPACE, MiHomeVoice.Command.CLIMATE));
        assertFalse(MiHomeVoice.enabled(BrandConfig.TAILG_NAMESPACE, MiHomeVoice.Command.WINDOW_OPEN));
    }
}
