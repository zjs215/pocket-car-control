package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.ZoneId;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Regression test for FB-261231-AH7M (Great Wall {@code com.gwm.fusion 2.2.5}, {@code EXTERNAL_PACK v3},
 * {@code MiddleAppWidgetProvider} 4x2 {@code widget_layout_layout_middle} right after 2027-01-01 00:15 CST):
 * <ul>
 *   <li>Verifies yearless {@code <MM-DD> <HH:MM>} timestamps across all prior-year months ({@code 01..12}),
 *       non-January rollovers, leap-day {@code 02-29}, New Year's Eve clock skew, external pack T-Box clock
 *       drift (monotonically clamped to {@code now}), and Unicode NBSP spaces parse cleanly without causing
 *       {@code time_unparsed:<MM-DD> <HH:MM>} whole-card gating that wipes all 4 slots.</li>
 *   <li>Enforces double-lock high-sensitivity anti-mismapping protection for {@code "远程启动"} ({@code engine}):
 *       pixel-level {@code DISABLED} sentinels in {@link WidgetIcons} plus visible-text high-sensitivity veto in
 *       {@link WidgetTree} so an unconfigured remote-start slot can strictly never mis-map to another action.</li>
 * </ul>
 *
 * <p>Strictly 100% Java 8 compatible (no Java 9+ APIs, no Robolectric).
 */
public final class GwmYearRolloverAndEngineGuardTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    // 2027-01-01 00:15:12 +08:00 (exact timestamp window of FB-261231-AH7M)
    private static final long AH7M_NEW_YEAR_NOW_MS = Instant.parse("2026-12-31T16:15:12Z").toEpochMilli();

    private static Path resolveBrandPacksDir() {
        List<String> candidates = Arrays.asList("../../brand-packs", "../brand-packs", "brand-packs");
        for (int i = 0; i < candidates.size(); i++) {
            Path dir = Paths.get(candidates.get(i));
            if (Files.isDirectory(dir)) {
                return dir;
            }
        }
        throw new AssertionError("brand-packs directory not found");
    }

    private static BrandPack loadGwmV3() throws Exception {
        byte[] signed = Files.readAllBytes(resolveBrandPacksDir().resolve("gwm-v3.brandpack"));
        return BrandPackStore.verified(signed);
    }

    @Test
    public void gwmV3ParsesYearlessTimestampsAcrossNewYearRolloverAndTBoxClockSkew() throws Exception {
        BrandPack gwmV3 = loadGwmV3();
        final Map<String, String> texts = new HashMap<String, String>();
        texts.put("appwidget_mileage", "18420");
        texts.put("appwidget_mileage_desc", "总里程");
        texts.put("appwidget_mileage_unit", "km");
        texts.put("appwidget_status_sign", "已闭锁");

        final Set<String> visible = new HashSet<String>(Arrays.asList(
                "appwidget_car_layout",
                "appwidget_mileage",
                "appwidget_mileage_desc",
                "appwidget_mileage_unit",
                "appwidget_single_oil_progress",
                "appwidget_update_time",
                "appwidget_remote_function_one",
                "appwidget_remote_function_two",
                "appwidget_remote_function_three",
                "appwidget_remote_function_four"));
        final Map<String, Integer> bars = new HashMap<String, Integer>();
        bars.put("appwidget_single_oil_progress", Integer.valueOf(100));

        Function<String, String> textFn = new Function<String, String>() {
            @Override
            public String apply(String key) {
                String val = texts.get(key);
                return val == null ? "" : val;
            }
        };
        Predicate<String> visibleFn = new Predicate<String>() {
            @Override
            public boolean test(String key) {
                return visible.contains(key);
            }
        };
        Function<List<String>, Integer> progressFn = new Function<List<String>, Integer>() {
            @Override
            public Integer apply(List<String> names) {
                if (names == null) return null;
                for (int i = 0; i < names.size(); i++) {
                    String name = names.get(i);
                    if (bars.containsKey(name)) return bars.get(name);
                }
                return null;
            }
        };

        // 1. All 12 months (01..12) from 2026 viewed at 2027-01-01 00:15:12 CST must parse to 2026 without time_unparsed
        List<String> priorYearStamps = Arrays.asList(
                "01-02 08:30",
                "02-14 10:15",
                "03-20 12:00",
                "04-05 16:45",
                "05-18 09:10",
                "06-30 21:05",
                "07-11 07:50",
                "08-24 18:00",
                "09-09 13:25",
                "10-15 11:40",
                "11-28 18:30",
                "12-31 23:50",
                "11/28 18:30",
                "11-28\u00a018:30",
                "01-01\u300000:14");
        for (int i = 0; i < priorYearStamps.size(); i++) {
            String stamp = priorYearStamps.get(i);
            texts.put("appwidget_update_time", stamp);
            assertEquals("Expected empty diagnoseEmpty for " + stamp,
                    "",
                    gwmV3.diagnoseEmpty(textFn, visibleFn, progressFn, AH7M_NEW_YEAR_NOW_MS, SHANGHAI, true));
            VehicleStatus reading = gwmV3.read(textFn, visibleFn, progressFn, AH7M_NEW_YEAR_NOW_MS, SHANGHAI, true);
            assertNotEquals("Expected valid reading for " + stamp, VehicleStatus.EMPTY, reading);
            assertEquals(Integer.valueOf(100), reading.fuelPercent());
            assertTrue(reading.updatedAt() > 0L && reading.updatedAt() <= AH7M_NEW_YEAR_NOW_MS);
        }

        // 2. Prior-year December viewed in February (2027-02-15 viewing "12-28 18:30" -> 2026-12-28 18:30)
        long feb2027Now = Instant.parse("2027-02-15T02:00:00Z").toEpochMilli();
        texts.put("appwidget_update_time", "12-28 18:30");
        VehicleStatus decInFeb = gwmV3.read(textFn, visibleFn, progressFn, feb2027Now, SHANGHAI, true);
        assertEquals(Instant.parse("2026-12-28T10:30:00Z").toEpochMilli(), decInFeb.updatedAt());

        // 3. Leap-day rollover: 2024-02-29 viewed in 2025-01-10 succeeds, while 02-29 in 2027-01-01 (2026 non-leap) rejects
        long jan2025Now = Instant.parse("2025-01-10T02:00:00Z").toEpochMilli();
        texts.put("appwidget_update_time", "02-29 14:20");
        VehicleStatus leapReading = gwmV3.read(textFn, visibleFn, progressFn, jan2025Now, SHANGHAI, true);
        assertEquals(Instant.parse("2024-02-29T06:20:00Z").toEpochMilli(), leapReading.updatedAt());
        assertEquals("time_unparsed",
                gwmV3.diagnoseEmpty(textFn, visibleFn, progressFn, AH7M_NEW_YEAR_NOW_MS, SHANGHAI, true));

        // 4. New Year's Eve +4m clock skew: phone at 2026-12-31 23:58 CST, vehicle at "01-01 00:02" -> clamped to now
        long nye2358 = Instant.parse("2026-12-31T15:58:00Z").toEpochMilli();
        assertEquals(Instant.parse("2026-12-31T16:02:00Z").toEpochMilli(),
                WidgetReadings.parseTimestamp("01-01 00:02", nye2358, SHANGHAI));

        // 5. External BrandPack T-Box clock drift (+4m ahead on 01-01: "01-01 00:19" at 00:15:12) clamps monotonically
        texts.put("appwidget_update_time", "01-01 00:19");
        assertEquals("",
                gwmV3.diagnoseEmpty(textFn, visibleFn, progressFn, AH7M_NEW_YEAR_NOW_MS, SHANGHAI, true));
        VehicleStatus t1 = gwmV3.read(textFn, visibleFn, progressFn, AH7M_NEW_YEAR_NOW_MS, SHANGHAI, true);
        VehicleStatus t2 = gwmV3.read(textFn, visibleFn, progressFn, AH7M_NEW_YEAR_NOW_MS + 120_000L, SHANGHAI, true);
        VehicleStatus t3 = gwmV3.read(textFn, visibleFn, progressFn, AH7M_NEW_YEAR_NOW_MS + 300_000L, SHANGHAI, true);
        assertEquals(AH7M_NEW_YEAR_NOW_MS, t1.updatedAt());
        assertTrue(t2.updatedAt() >= t1.updatedAt());
        assertTrue(t3.updatedAt() >= t2.updatedAt());

        // Excessive same-day future drift (+45m: "01-01 01:00" at 00:15:12) remains rejected
        texts.put("appwidget_update_time", "01-01 01:00");
        assertEquals("time_unparsed",
                gwmV3.diagnoseEmpty(textFn, visibleFn, progressFn, AH7M_NEW_YEAR_NOW_MS, SHANGHAI, true));
    }

    @Test
    public void gwmRemoteStartIsDoubleGuardedByDisabledCatalogAndHighSensitivityLabelVeto() throws Exception {
        BrandPack gwmV3 = loadGwmV3();
        BrandConfig gwmConfig = new BrandConfig(gwmV3);

        // 1. GWM v3 does not declare CarAction.ENGINE, and WidgetIcons loads engine/hood/skylight as DISABLED
        assertFalse(WidgetTree.configDeclaresControlAction(gwmConfig, CarAction.ENGINE));
        List<String> gwmDisabled = WidgetIcons.brandDisabledCandidates("GWM");
        assertTrue(gwmDisabled.contains("engine"));
        assertTrue(gwmDisabled.contains("engine_hight_light"));
        assertTrue(gwmDisabled.contains("front_hood_unlock"));
        assertTrue(gwmDisabled.contains("front_hood_unlock_open"));
        assertTrue(gwmDisabled.contains("skylight"));
        assertTrue(gwmDisabled.contains("front_door"));
        assertTrue(gwmDisabled.contains("function_config"));

        // 2. Pixel-level DISABLED sentinel guarantees an engine power icon never fuzzy-matches to another GWM action
        int size = 48 * 48;
        int[] engineSample = new int[size];
        int[] similarActionPixels = new int[size];
        for (int i = 0; i < size; i++) {
            boolean ring = (i % 48 >= 10 && i % 48 <= 38) && (i / 48 >= 10 && i / 48 <= 38);
            engineSample[i] = ring ? 0xFF222222 : 0x00000000;
            similarActionPixels[i] = ring ? 0xFF252525 : 0x00000000;
        }
        similarActionPixels[24 * 48 + 24] = 0xFF252525;

        WidgetIcons.Match disabledSentinel = new WidgetIcons.Match(null, "");
        WidgetIcons.Match climateMatch = new WidgetIcons.Match(CarAction.CLIMATE, "");
        List<Map.Entry<WidgetIcons.Match, int[]>> refs = new ArrayList<Map.Entry<WidgetIcons.Match, int[]>>();
        refs.add(new AbstractMap.SimpleImmutableEntry<WidgetIcons.Match, int[]>(climateMatch, similarActionPixels));
        refs.add(new AbstractMap.SimpleImmutableEntry<WidgetIcons.Match, int[]>(disabledSentinel, engineSample));

        WidgetIcons.Match near = WidgetIcons.nearMatchForPixels(engineSample, refs);
        assertTrue(near == null || near.action() == null);
        WidgetIcons.Match alpha = WidgetIcons.alphaMatchForPixels(engineSample, refs, false);
        assertTrue(alpha == null || alpha.action() == null);

        // 3. Semantic high-sensitivity slot text veto blocks ANY action on GWM "远程启动" / "前机盖" slots
        List<CarAction> allActions = Arrays.asList(CarAction.values());
        List<String> highRiskLabels = Arrays.asList("远程启动", "一键启动", "启动发动机", "发动机", "前机盖", "引擎盖");
        for (int i = 0; i < highRiskLabels.size(); i++) {
            String riskLabel = highRiskLabels.get(i);
            for (int j = 0; j < allActions.size(); j++) {
                WidgetIcons.Match candidate = new WidgetIcons.Match(allActions.get(j), "");
                assertTrue("Must block " + allActions.get(j) + " on GWM label " + riskLabel,
                        WidgetTree.isBlockedHighSensitivitySlotMatch(gwmConfig, riskLabel, candidate));
            }
        }

        // Safe GWM slot labels from AH7M-snap.json ("解锁", "闭锁", "空调") are never blocked
        assertFalse(WidgetTree.isBlockedHighSensitivitySlotMatch(
                gwmConfig, "解锁", new WidgetIcons.Match(CarAction.UNLOCK, "")));
        assertFalse(WidgetTree.isBlockedHighSensitivitySlotMatch(
                gwmConfig, "闭锁", new WidgetIcons.Match(CarAction.LOCK, "", ControlDirection.LOCK)));
        assertFalse(WidgetTree.isBlockedHighSensitivitySlotMatch(
                gwmConfig, "空调", new WidgetIcons.Match(CarAction.CLIMATE, "")));
    }
}
