package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class NiuBrandPackTest {
    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void niuRulesParseForegroundLaunchFourControlsRelativeAndHostTimeAndTwoWheelIsolation() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/niu/v1/icon.webp"));
        assertEquals(256, BrandIcons.header(icon).width());
        assertEquals(256, BrandIcons.header(icon).height());
        byte[] preview = Files.readAllBytes(dir.resolve("assets/niu/v1/preview.webp"));
        assertEquals(512, BrandIcons.header(preview).width());

        byte[] rawJson = Files.readAllBytes(dir.resolve("niu.json"));
        byte[] signedBytes = Files.readAllBytes(dir.resolve("niu-v1.brandpack"));
        BrandPack pack = BrandPackStore.verified(signedBytes);
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()),
                pack);

        assertEquals("NIU", pack.id());
        assertEquals("小牛电动", pack.name());
        assertEquals(VehicleType.TWO_WHEEL, pack.vehicleType());
        assertTrue(pack.isTwoWheel());
        assertEquals(223, pack.minPhoneVersionCode());
        assertEquals("com.niu.cloud", pack.packageName());
        assertEquals("com.niu.appwidget.widget.AppWidgetInfoLargeComm", pack.provider());
        assertEquals(51052200L, pack.officialVersion());
        // Manifest-verified: widget clicks dispatch via exported translucent AppWidgetEmptyActivity (com.niu.cloud.WIDGET_CLICK)
        assertTrue(pack.controls().foregroundLaunch());
        assertTrue(pack.hostObservedTime());
        assertTrue(pack.matchesLayout("app_widget_info_comm_4x2"));
        assertTrue(pack.matchesLayout("app_widget_info_comm_4x3"));
        assertTrue(pack.matchesLayout("app_widget_info_comm_4x4"));
        assertTrue(pack.matchesLayout("app_widget_info_comm_4x6"));
        assertTrue(pack.matchesLayout("app_widget_info_map_comm_4x4"));
        assertTrue(pack.matchesLayout("app_widget_info_large"));

        assertEquals("车锁", pack.controls().actionLabels().get(CarAction.LOCK));
        assertEquals("电源", pack.controls().actionLabels().get(CarAction.ENGINE));
        assertEquals("寻车", pack.controls().actionLabels().get(CarAction.FIND));
        assertEquals("开座桶", pack.controls().actionLabels().get(CarAction.TRUNK));
        assertFalse(pack.controls().actionLabels().containsKey(CarAction.CLIMATE));
        assertFalse(pack.controls().actionLabels().containsKey(CarAction.WINDOW_OPEN));
        assertFalse(pack.controls().actionLabels().containsKey(CarAction.SENTRY));

        Map<String, WidgetIcons.Match> iconMap = pack.controls().icons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                iconMap.get("lock_close"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                iconMap.get("lock_open"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN),
                iconMap.get("power_close"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.CLOSE),
                iconMap.get("power_open"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, ""),
                iconMap.get("call_close"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, ""),
                iconMap.get("cons_close"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, ""),
                iconMap.get("cons_open"));
        // Error icon icon_app_widget_opt_power_error is isolated as a disabled candidate
        assertTrue(WidgetIcons.disabledCandidates("power_close").contains("power_error"));
        assertTrue(WidgetIcons.disabledCandidates("power_open").contains("power_error"));

        BrandConfig brand = new BrandConfig(pack);
        assertEquals(BrandConfig.NIU_NAMESPACE, brand.namespace);
        assertEquals(VehicleType.TWO_WHEEL, brand.vehicleType());
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(brand));
        assertEquals(BrandDirectory.GROUP_TWO_WHEEL,
                BrandDirectory.resolveMeta("niu", pack.name(), pack.packageName(), pack.vehicleType()).group());
        List<String> derived = BrandResourceCenter.deriveFeatures(pack);
        assertTrue(derived.contains("车锁"));
        assertTrue(derived.contains("电源"));
        assertTrue(derived.contains("开座桶"));
        assertTrue(derived.contains("寻车"));
        assertFalse(derived.contains("后备箱"));
        assertFalse(derived.contains("发动机"));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 24, 18, 0).atZone(zone).toInstant().toEpochMilli();
        // Relative timestamp in tvBottomHint ("5分钟前" / "20小时前") with unitless battery & range digits
        Map<String, String> texts = Map.of(
                "tvNickName", "NIU NQi",
                "tvBatteryCount", "64",
                "tvMileage", "58",
                "tvHint", "已连接",
                "tvBottomHint", "5分钟前");
        VehicleStatus reading = pack.read(
                k -> texts.getOrDefault(k, ""),
                Set.of("llInfo", "llOpt")::contains,
                bars -> null,
                now, zone, true);
        assertEquals(Integer.valueOf(64), reading.electricPercent());
        assertEquals(Integer.valueOf(58), reading.electricKm());
        assertNull(reading.fuelKm());
        assertNull(reading.fuelPercent());
        assertEquals("已连接", reading.motion());

        // Host-observed time fallback when tvBottomHint / tvUpdateTime are blank
        Map<String, String> blankTimeTexts = Map.of(
                "tvNickName", "NIU UQi+",
                "tvBatteryCount", "92",
                "tvMileage", "76");
        VehicleStatus hostTimeReading = pack.read(
                k -> blankTimeTexts.getOrDefault(k, ""),
                Set.of("llInfo")::contains,
                bars -> null,
                now, zone, true);
        assertEquals(Integer.valueOf(92), hostTimeReading.electricPercent());
        assertEquals(Integer.valueOf(76), hostTimeReading.electricKm());
        assertEquals(now, hostTimeReading.updatedAt());

        // Login overlay llNoLogin visible must yield EMPTY
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> texts.getOrDefault(k, ""),
                Set.of("llNoLogin")::contains,
                bars -> null,
                now, zone, true));

        assertTrue(MiHomeVoice.enabled(BrandConfig.NIU_NAMESPACE, MiHomeVoice.Command.LOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.NIU_NAMESPACE, MiHomeVoice.Command.UNLOCK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.NIU_NAMESPACE, MiHomeVoice.Command.ENGINE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.NIU_NAMESPACE, MiHomeVoice.Command.ENGINE_OPEN));
        assertTrue(MiHomeVoice.enabled(BrandConfig.NIU_NAMESPACE, MiHomeVoice.Command.ENGINE_CLOSE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.NIU_NAMESPACE, MiHomeVoice.Command.TRUNK));
        assertTrue(MiHomeVoice.enabled(BrandConfig.NIU_NAMESPACE, MiHomeVoice.Command.FIND));
        assertFalse(MiHomeVoice.enabled(BrandConfig.NIU_NAMESPACE, MiHomeVoice.Command.CLIMATE));
        assertFalse(MiHomeVoice.enabled(BrandConfig.NIU_NAMESPACE, MiHomeVoice.Command.WINDOW_OPEN));
    }

    @Test
    public void niu5222LeadingHyphenClockAndRelativeTimestampsParseWithoutTimeUnparsedBlock() throws Exception {
        Path dir = brandPacks();
        BrandPack pack = BrandPackStore.verified(Files.readAllBytes(dir.resolve("niu-v1.brandpack")));
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 29, 21, 13).atZone(zone).toInstant().toEpochMilli();

        // FB-261229-LDUV & FB-261229-GT8A: Niu 5.22.2 (51052202) tvBottomHint outputs "-21:12"
        final Map<String, String> hyphenClockTexts = new HashMap<String, String>();
        hyphenClockTexts.put("tvNickName", "F400T");
        hyphenClockTexts.put("tvBatteryCount", "78");
        hyphenClockTexts.put("tvMileage", "52");
        hyphenClockTexts.put("tvHint", "已连接");
        hyphenClockTexts.put("tvBottomHint", "-21:12");
        final Set<String> visibleIds = new HashSet<String>(Arrays.asList("llInfo", "llOpt"));

        assertEquals("", pack.diagnoseEmpty(
                new java.util.function.Function<String, String>() {
                    @Override
                    public String apply(String k) {
                        String v = hyphenClockTexts.get(k);
                        return v == null ? "" : v;
                    }
                },
                new java.util.function.Predicate<String>() {
                    @Override
                    public boolean test(String id) {
                        return visibleIds.contains(id);
                    }
                },
                new java.util.function.Function<List<String>, Integer>() {
                    @Override
                    public Integer apply(List<String> bars) {
                        return null;
                    }
                },
                now, zone, true));

        VehicleStatus reading = pack.read(
                new java.util.function.Function<String, String>() {
                    @Override
                    public String apply(String k) {
                        String v = hyphenClockTexts.get(k);
                        return v == null ? "" : v;
                    }
                },
                new java.util.function.Predicate<String>() {
                    @Override
                    public boolean test(String id) {
                        return visibleIds.contains(id);
                    }
                },
                new java.util.function.Function<List<String>, Integer>() {
                    @Override
                    public Integer apply(List<String> bars) {
                        return null;
                    }
                },
                now, zone, true);
        assertEquals(Integer.valueOf(78), reading.electricPercent());
        assertEquals(Integer.valueOf(52), reading.electricKm());
        assertEquals("21:12", reading.updatedLabel());
        long expected2112 = LocalDateTime.of(2026, 12, 29, 21, 12).atZone(zone).toInstant().toEpochMilli();
        assertEquals(expected2112, reading.updatedAt());

        // Leading separator before relative timestamp ("- 5分钟前") preserves jitter tolerance and parses cleanly
        assertEquals(BrandPack.RELATIVE_MINUTE_JITTER_TOLERANCE_MS,
                BrandPack.relativeTimestampJitterToleranceMs("- 5分钟前"));
        hyphenClockTexts.put("tvBottomHint", "- 5分钟前");
        VehicleStatus relReading = pack.read(
                new java.util.function.Function<String, String>() {
                    @Override
                    public String apply(String k) {
                        String v = hyphenClockTexts.get(k);
                        return v == null ? "" : v;
                    }
                },
                new java.util.function.Predicate<String>() {
                    @Override
                    public boolean test(String id) {
                        return visibleIds.contains(id);
                    }
                },
                new java.util.function.Function<List<String>, Integer>() {
                    @Override
                    public Integer apply(List<String> bars) {
                        return null;
                    }
                },
                now, zone, true);
        assertEquals("5分钟前", relReading.updatedLabel());

        // Pure dash placeholders ("--", "- -", "-") must continue failing cleanly as time_unparsed
        for (String placeholder : Arrays.asList("--", "- -", "-")) {
            hyphenClockTexts.put("tvBottomHint", placeholder);
            assertEquals("time_unparsed", pack.diagnoseEmpty(
                    new java.util.function.Function<String, String>() {
                        @Override
                        public String apply(String k) {
                            String v = hyphenClockTexts.get(k);
                            return v == null ? "" : v;
                        }
                    },
                    new java.util.function.Predicate<String>() {
                        @Override
                        public boolean test(String id) {
                            return visibleIds.contains(id);
                        }
                    },
                    new java.util.function.Function<List<String>, Integer>() {
                        @Override
                        public Integer apply(List<String> bars) {
                            return null;
                        }
                    },
                    now, zone, true));
        }
    }
}
