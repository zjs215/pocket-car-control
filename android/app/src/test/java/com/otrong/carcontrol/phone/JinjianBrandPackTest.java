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

public final class JinjianBrandPackTest {
    private static final String BATTERY_ICON_DIGEST =
            "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff:0000000000000000";
    private static final String BLANK_RIPPLE_DIGEST =
            "0000000000000000000000000000000000000000000000000000000000000000:0000000000000000";
    private static final String POWER_DIGEST =
            "07e01ff83ffc7ffe7ffeffffffffffffffffffffffff7ffe7ffe3ffc1ff807e0:0f030d0a120d030f";
    private static final String LOCK_CLOSED_DIGEST =
            "03c00ff01ff83ffc7ffe7ffeffffffffffffffff7ffe7ffe3ffc3ffc0ff003c0:0f0131685461030f";
    private static final String FIND_DIGEST =
            "03c00ff01ff83ffc7ffe7ffeffffffffffffffff7ffe7ffe3ffc3ffc0ff003c0:0f0111545075030f";
    private static final String SEAT_DIGEST =
            "03c00ff01ff83ffc7ffe7ffeffffffffffffffff7ffe7ffe3ffc3ffc0ff003c0:0f0111686421030f";
    private static final String TOGGLED_DARK_LOCK_OPEN_DIGEST =
            "07e01ff83ffc7ffe7ffeffffffffffffffffffffffff7ffe7ffe3ffc1ff807e0:0f05652c1461030f";

    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void jinjianRulesParseGlanceAliasHostTimeDigestIconsDirectoryAndTwoWheelIsolation() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/jinjian/v1/icon.webp"));
        assertEquals(256, BrandIcons.header(icon).width());
        assertEquals(256, BrandIcons.header(icon).height());
        byte[] preview = Files.readAllBytes(dir.resolve("assets/jinjian/v1/preview.webp"));
        assertEquals(512, BrandIcons.header(preview).width());
        assertEquals(240, BrandIcons.header(preview).height());

        byte[] rawJson = Files.readAllBytes(dir.resolve("jinjian.json"));
        byte[] signedBytes = Files.readAllBytes(dir.resolve("jinjian-v1.brandpack"));
        String kid = new JSONObject(new String(signedBytes, StandardCharsets.UTF_8)).getString("kid");
        assertEquals("50d365f3cdc03364", kid);
        BrandPack pack = BrandPackStore.verified(signedBytes);
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()),
                pack);

        assertEquals("JINJIAN", pack.id());
        assertEquals("金箭智行", pack.name());
        assertEquals(VehicleType.TWO_WHEEL, pack.vehicleType());
        assertTrue(pack.isTwoWheel());
        assertEquals(1, pack.version());
        assertEquals(231, pack.minPhoneVersionCode());
        assertEquals("com.jinjiankjjt.jjzx", pack.packageName());
        assertEquals("com.jjcy.garow.ui.desktopwidget.AppWidget4x2Receiver", pack.provider());
        assertEquals(2331L, pack.officialVersion());
        assertEquals("4.2.1", pack.officialVersionName());
        assertFalse(pack.controls().foregroundLaunch());
        assertTrue(pack.hostObservedTime());

        // Jetpack Glance root_alias_* layout family matching (stub layout must stay rejected)
        assertTrue(pack.matchesLayout("root_alias_001"));
        assertTrue(pack.matchesLayout("root_alias_000"));
        assertTrue(pack.matchesLayout("root_alias_042"));
        assertFalse(pack.matchesLayout("glance_app_widget_stub"));
        assertFalse(pack.matchesLayout("widget_vehicle_new"));

        // Semantic two-wheel labels and four-wheel action isolation
        assertEquals("电源", pack.controls().actionLabels().get(CarAction.ENGINE));
        assertEquals("车锁", pack.controls().actionLabels().get(CarAction.LOCK));
        assertEquals("寻车", pack.controls().actionLabels().get(CarAction.FIND));
        assertEquals("开座桶", pack.controls().actionLabels().get(CarAction.TRUNK));
        assertFalse(pack.controls().actionLabels().containsKey(CarAction.CLIMATE));
        assertFalse(pack.controls().actionLabels().containsKey(CarAction.WINDOW_OPEN));

        BrandConfig brand = new BrandConfig(pack);
        assertEquals(BrandConfig.JINJIAN_NAMESPACE, brand.namespace);
        assertEquals(VehicleType.TWO_WHEEL, brand.vehicleType());
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(brand));
        List<String> derived = BrandResourceCenter.deriveFeatures(pack);
        assertTrue(derived.contains("电源"));
        assertTrue(derived.contains("车锁"));
        assertTrue(derived.contains("寻车"));
        assertTrue(derived.contains("开座桶"));
        assertFalse(derived.contains("发动机"));
        assertFalse(derived.contains("后备箱"));

        // Read NE82 telemetry with bare-digit battery percentage + host_observed time
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 24, 20, 15).atZone(zone).toInstant().toEpochMilli();
        Map<String, String> texts = Map.of(
                "glance_view_id_006", "金箭座驾",
                "glance_view_id_010", "86",
                "glance_view_id_012", "蓝牙已连接 · 已设防");
        VehicleStatus reading = pack.read(
                k -> texts.getOrDefault(k, ""),
                Set.of("glance_view_id_003")::contains,
                bars -> null,
                now, zone, true);
        assertEquals(Integer.valueOf(86), reading.electricPercent());
        assertNull(reading.fuelPercent());
        assertEquals("蓝牙已连接 · 已设防", reading.motion());
        assertEquals("同步于 20:15", reading.updatedLabel());

        // Glance error_text_view or dashed battery placeholder yields EMPTY
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> texts.getOrDefault(k, ""),
                Set.of("glance_view_id_003", "error_text_view")::contains,
                bars -> null, now, zone, true));
        Map<String, String> dashed = Map.of(
                "glance_view_id_006", "金箭座驾",
                "glance_view_id_010", "--",
                "glance_view_id_012", "未连接");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> dashed.getOrDefault(k, ""),
                Set.of("glance_view_id_003")::contains,
                bars -> null, now, zone, true));

        // Verify shared circular-mask dHash matching + toggled circular slot fallback + non-button rejection
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, ""),
                WidgetIcons.matchJinjian4x2("glance_view_id_017", POWER_DIGEST));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                WidgetIcons.matchJinjian4x2("glance_view_id_021", LOCK_CLOSED_DIGEST));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, ""),
                WidgetIcons.matchJinjian4x2("glance_view_id_025", FIND_DIGEST));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, ""),
                WidgetIcons.matchJinjian4x2("glance_view_id_029", SEAT_DIGEST));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                WidgetIcons.matchJinjian4x2("glance_view_id_021", TOGGLED_DARK_LOCK_OPEN_DIGEST));
        assertNull(WidgetIcons.matchJinjian4x2("glance_view_id_008", BATTERY_ICON_DIGEST));
        assertNull(WidgetIcons.matchJinjian4x2("glance_view_id_018", BLANK_RIPPLE_DIGEST));

        // Directory taxonomy & offline published registry
        assertEquals(BrandDirectory.GROUP_TWO_WHEEL,
                BrandDirectory.resolveMeta("jinjian", "金箭智行", "com.jinjiankjjt.jjzx", VehicleType.TWO_WHEEL).group());
        BrandDirectory.ExistingBrandMatch offline = BrandDirectory.findExistingBrandByPackage(
                "com.jinjiankjjt.jjzx", BrandConfig.options(), List.of(), List.of());
        assertNotNull(offline);
        assertEquals("jinjian", offline.slug());
        assertEquals(BrandDirectory.GROUP_TWO_WHEEL, offline.group());

        // Mi Home voice alignment
        assertTrue(MiHomeVoice.enabled(BrandConfig.JINJIAN_NAMESPACE, MiHomeVoice.Command.ENGINE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.JINJIAN_NAMESPACE, MiHomeVoice.Command.LOCK_TOGGLE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.JINJIAN_NAMESPACE, MiHomeVoice.Command.LOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.JINJIAN_NAMESPACE, MiHomeVoice.Command.UNLOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.JINJIAN_NAMESPACE, MiHomeVoice.Command.TRUNK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.JINJIAN_NAMESPACE, MiHomeVoice.Command.FIND));
        assertFalse(MiHomeVoice.enabled(BrandConfig.JINJIAN_NAMESPACE, MiHomeVoice.Command.CLIMATE));
    }
}
