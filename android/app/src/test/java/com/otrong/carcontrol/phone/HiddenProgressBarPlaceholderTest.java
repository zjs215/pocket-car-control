package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Regression suite for FB-261228-4WQK (Changan Uni v4, SM-S9260, phone 1.1.0):
 * ensures hidden or uninitialized placeholder {@code ProgressBar} values ({@code progress=50} / {@code 0})
 * and range-only sub-cards without SOC/tank percentages never mis-render as 50%,
 * while preserving genuine visible 50% readings across EV, fuel, and PHEV models.
 *
 * <p>Strictly 100% pure Java 8 compatible (no Java 9+ APIs).
 */
public final class HiddenProgressBarPlaceholderTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final long FIXED_NOW_MS = Instant.parse("2026-12-28T07:40:00Z").toEpochMilli();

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

    private static BrandPack loadSignedPack(String filename) throws Exception {
        byte[] bytes = Files.readAllBytes(resolveBrandPacksDir().resolve(filename));
        return BrandPackStore.verified(bytes);
    }

    private static BrandPack loadJsonPack(String filename) throws Exception {
        byte[] bytes = Files.readAllBytes(resolveBrandPacksDir().resolve(filename));
        String json = new String(bytes, StandardCharsets.UTF_8);
        return BrandPack.parse(new JSONObject(json));
    }

    private static Function<String, String> mapLookup(final Map<String, String> texts) {
        return new Function<String, String>() {
            @Override
            public String apply(String key) {
                String value = texts.get(key);
                return value == null ? "" : value;
            }
        };
    }

    private static Predicate<String> setContains(final Set<String> visibleIds) {
        return new Predicate<String>() {
            @Override
            public boolean test(String id) {
                return visibleIds.contains(id);
            }
        };
    }

    private static Function<List<String>, Integer> barLookup(final Map<String, Integer> barValues) {
        return new Function<List<String>, Integer>() {
            @Override
            public Integer apply(List<String> names) {
                if (names == null) return null;
                for (int i = 0; i < names.size(); i++) {
                    String name = names.get(i);
                    if (barValues.containsKey(name)) {
                        return barValues.get(name);
                    }
                }
                return null;
            }
        };
    }

    /**
     * Scenario 1: 「隐藏+占位 50」
     * Reproduces FB-261228-4WQK (Changan v4 CarWidget4x2 PHEV):
     * tv_power_percent is "--" (GONE), pb_power_percent (val=50, GONE) and pb_fuel_percent (val=50, GONE)
     * carry Android XML placeholder progress=50 while layout_distance2 shows electric & fuel ranges.
     */
    @Test
    public void hiddenProgressBarsWithPlaceholder50NeverRenderAs50Percent() throws Exception {
        // 1a. WidgetTree view-visibility gate rejects invisible/GONE ProgressBar with progress=50
        assertNull(WidgetTree.parseProgressPercent(false, false, 0, 100, 50));
        assertNull(WidgetTree.parseProgressPercent(true, true, 0, 100, 50));
        assertNull(WidgetTree.parseProgressPercent(true, false, 100, 100, 50));

        // 1b. Exact FB-261228-4WQK Changan v4 snapshot structure:
        // actual battery 100% (~145 km), actual fuel ~25% (~155 km), total 300 km;
        // tv_power_percent ("--", GONE), pb_power_percent (50, GONE), pb_fuel_percent (50, GONE).
        BrandPack changanV4 = loadSignedPack("changan-v4.brandpack");
        BrandConfig changanConfig = new BrandConfig(changanV4);

        Map<String, String> texts = new HashMap<String, String>();
        texts.put("tv_car_name", "我的爱车");
        texts.put("tv_remaining_distance", "300");
        texts.put("tv_remaining_power", "145 km");
        texts.put("tv_remaining_fuel", "155 km");
        texts.put("tv_update", "更新于 2026.12.28 15:36");

        Set<String> visible = new HashSet<String>(Arrays.asList(
                "layout_content", "layout_distance", "layout_distance2",
                "tv_car_name", "tv_remaining_distance", "tv_remaining_power", "tv_remaining_fuel", "tv_update"));
        Map<String, Integer> hiddenPlaceholderBars = new HashMap<String, Integer>();
        hiddenPlaceholderBars.put("pb_power_percent", Integer.valueOf(50));
        hiddenPlaceholderBars.put("pb_fuel_percent", Integer.valueOf(50));

        VehicleStatus status = changanV4.read(
                mapLookup(texts),
                setContains(visible),
                barLookup(hiddenPlaceholderBars),
                FIXED_NOW_MS,
                SHANGHAI,
                true);

        assertEquals(Integer.valueOf(300), status.totalKm());
        assertEquals(Integer.valueOf(145), status.electricKm());
        assertEquals(Integer.valueOf(155), status.fuelKm());
        assertNull("Hidden pb_power_percent=50 must stay null", status.electricPercent());
        assertNull("Hidden pb_fuel_percent=50 must stay null", status.fuelPercent());

        // Even if pb_power_percent / pb_fuel_percent transiently remained visible inside _container2
        // while layout_distance2 dual-range PHEV mode is active, XML placeholder 50 must not leak.
        Set<String> raceVisible = new HashSet<String>(visible);
        raceVisible.add("pb_power_percent");
        raceVisible.add("pb_fuel_percent");
        VehicleStatus raceStatus = changanV4.read(
                mapLookup(texts),
                setContains(raceVisible),
                barLookup(hiddenPlaceholderBars),
                FIXED_NOW_MS,
                SHANGHAI,
                true);
        assertNull(raceStatus.electricPercent());
        assertNull(raceStatus.fuelPercent());

        // 1c. PhoneCockpitCard & XiaomiRearScreenModel must NOT fabricate ~50% (145/300 or 155/300) bars!
        PhoneCockpitCard.Model cockpitModel = PhoneCockpitCard.compileModel(
                changanConfig,
                "长安引力域",
                status,
                WearDialConfig.Snapshot.DEFAULT,
                Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                true,
                false,
                true);

        assertEquals("300", cockpitModel.heroNumber());
        assertEquals("km", cockpitModel.heroUnit());
        assertEquals("综合续航", cockpitModel.heroCaption());
        assertEquals(2, cockpitModel.energyBars().size());

        PhoneCockpitCard.EnergyBarModel evBar = cockpitModel.energyBars().get(0);
        assertEquals("纯电", evBar.kindLabel());
        assertEquals("145 km", evBar.valueLabel());
        assertFalse("Unknown electricPercent keeps exact hasPercent false instead of faking 50% text", evBar.hasPercent());
        assertEquals(0, evBar.percent());
        assertTrue(evBar.hasTrack());
        assertEquals(29, evBar.trackPercent());

        PhoneCockpitCard.EnergyBarModel fuelBar = cockpitModel.energyBars().get(1);
        assertEquals("燃油", fuelBar.kindLabel());
        assertEquals("155 km", fuelBar.valueLabel());
        assertFalse("Unknown fuelPercent keeps exact hasPercent false instead of faking 50% text", fuelBar.hasPercent());
        assertEquals(0, fuelBar.percent());
        assertTrue(fuelBar.hasTrack());
        assertEquals(19, fuelBar.trackPercent());

        assertEquals("300 km", XiaomiRearScreenModel.formatRearHeroLine(cockpitModel));
    }

    /**
     * Scenario 2: 「文本为 --」（及空/隐藏占位态）
     * Ensures that when associated percentage or range text is "--", "--%", "- -", "—", or empty placeholder,
     * a placeholder ProgressBar value of 50 is never adopted as valid battery/fuel percentage.
     */
    @Test
    public void dashOrEmptyPlaceholderPercentageTextSuppressesPlaceholder50ProgressBar() throws Exception {
        BrandPack changanV4 = loadSignedPack("changan-v4.brandpack");
        Map<String, Integer> placeholder50Bars = new HashMap<String, Integer>();
        placeholder50Bars.put("pb_power_percent", Integer.valueOf(50));
        placeholder50Bars.put("pb_fuel_percent", Integer.valueOf(50));

        // 2a. Changan single-mode EV where tv_power_percent explicitly says "--" while pb_power_percent=50 is visible
        for (String dashToken : Arrays.asList("--", "--%", "- -", "—")) {
            Map<String, String> changanDashPct = new HashMap<String, String>();
            changanDashPct.put("tv_car_name", "我的爱车");
            changanDashPct.put("tv_remaining_distance", "410");
            changanDashPct.put("tv_power_percent", dashToken);
            changanDashPct.put("tv_update", "更新于 2026.12.28 15:36");
            Set<String> evVisible = new HashSet<String>(Arrays.asList(
                    "layout_content", "tv_power_percent", "pb_power_percent"));

            VehicleStatus reading = changanV4.read(
                    mapLookup(changanDashPct),
                    setContains(evVisible),
                    barLookup(placeholder50Bars),
                    FIXED_NOW_MS,
                    SHANGHAI,
                    true);
            assertEquals(Integer.valueOf(410), reading.electricKm());
            assertNull("tv_power_percent='" + dashToken + "' must suppress pb_power_percent=50",
                    reading.electricPercent());
        }

        // 2b. Changan unpopulated skeleton where range text is "--" or empty while pb_power_percent=50 is visible
        for (String emptyOrDashRange : Arrays.asList("", "--")) {
            Map<String, String> skeletonTexts = new HashMap<String, String>();
            skeletonTexts.put("tv_car_name", "我的爱车");
            skeletonTexts.put("tv_remaining_distance", emptyOrDashRange);
            skeletonTexts.put("tv_power_percent", "");
            skeletonTexts.put("tv_update", "更新于 2026.12.28 15:36");
            Set<String> barVisible = new HashSet<String>(Arrays.asList("layout_content", "pb_power_percent"));

            VehicleStatus emptyReading = changanV4.read(
                    mapLookup(skeletonTexts),
                    setContains(barVisible),
                    barLookup(placeholder50Bars),
                    FIXED_NOW_MS,
                    SHANGHAI,
                    true);
            assertEquals(VehicleStatus.EMPTY, emptyReading);
        }

        // 2c. Changan Qiyuan (electricBars=["pb_power_percent"]) with tv_power_percent="--" and pb_power_percent=50
        BrandPack qiyuan = loadJsonPack("qiyuan.json");
        Map<String, String> qiyuanTexts = new HashMap<String, String>();
        qiyuanTexts.put("tv_car_name", "长安启源A07");
        qiyuanTexts.put("tv_remaining_distance", "319");
        qiyuanTexts.put("tv_remaining_power", "150 km");
        qiyuanTexts.put("tv_remaining_fuel", "169 km");
        qiyuanTexts.put("tv_power_percent", "--");
        qiyuanTexts.put("tv_update", "更新于 12.28 15:36");
        Set<String> qiyuanVisible = new HashSet<String>(Arrays.asList("layout_content", "pb_power_percent"));

        VehicleStatus qiyuanReading = qiyuan.read(
                mapLookup(qiyuanTexts),
                setContains(qiyuanVisible),
                barLookup(placeholder50Bars),
                FIXED_NOW_MS,
                SHANGHAI,
                true);
        assertEquals(Integer.valueOf(319), qiyuanReading.totalKm());
        assertEquals(Integer.valueOf(150), qiyuanReading.electricKm());
        assertEquals(Integer.valueOf(169), qiyuanReading.fuelKm());
        assertNull("Qiyuan tv_power_percent='--' must suppress pb_power_percent=50", qiyuanReading.electricPercent());

        // 2d. BYD (electricBars + fuelBars) where tv_elc_unit="--%" and tv_oil_unit="--%" with default 50 bars
        BrandPack byd = loadJsonPack("byd.json");
        Map<String, String> bydTexts = new HashMap<String, String>();
        bydTexts.put("tv_car_name", "宋PLUS");
        bydTexts.put("tv_km", "680");
        bydTexts.put("tv_km_d", "km");
        bydTexts.put("tv_xh_d", "续航");
        bydTexts.put("tv_elc_unit", "--%");
        bydTexts.put("tv_oil_unit", "--%");
        bydTexts.put("tv_refresh_time", "更新于：15:36");
        Map<String, Integer> bydBars50 = new HashMap<String, Integer>();
        bydBars50.put("pb_ev_per", Integer.valueOf(50));
        bydBars50.put("pb_oil_per", Integer.valueOf(50));

        VehicleStatus bydReading = byd.read(
                mapLookup(bydTexts),
                setContains(Collections.singleton("rl_car_bg")),
                barLookup(bydBars50),
                FIXED_NOW_MS,
                SHANGHAI,
                true);
        assertEquals(Integer.valueOf(680), bydReading.totalKm());
        assertNull("BYD tv_elc_unit='--%' must suppress pb_ev_per=50", bydReading.electricPercent());
        assertNull("BYD tv_oil_unit='--%' must suppress pb_oil_per=50", bydReading.fuelPercent());
    }

    /**
     * Scenario 3: 「正常可见 50%」
     * Ensures genuinely visible 50% progress bars and 50% text readings render accurately
     * across Pure EV, Pure Fuel, and PHEV/EREV models.
     */
    @Test
    public void genuineVisible50PercentRendersNormallyAcrossEvFuelAndPhevModels() throws Exception {
        // 3a. WidgetTree parses visible ProgressBar at 50% (including scaled min/max ranges)
        assertEquals(Integer.valueOf(50), WidgetTree.parseProgressPercent(true, false, 0, 100, 50));
        assertEquals(Integer.valueOf(50), WidgetTree.parseProgressPercent(true, false, 0, 200, 100));

        BrandPack changanV4 = loadSignedPack("changan-v4.brandpack");
        BrandConfig changanConfig = new BrandConfig(changanV4);
        Map<String, Integer> visible50Bars = new HashMap<String, Integer>();
        visible50Bars.put("pb_power_percent", Integer.valueOf(50));
        visible50Bars.put("pb_fuel_percent", Integer.valueOf(50));

        // 3b. Changan Pure EV with visible pb_power_percent=50 (tv_power_percent hidden) and real 215 km range
        Map<String, String> evTexts = new HashMap<String, String>();
        evTexts.put("tv_car_name", "深蓝电动车");
        evTexts.put("tv_remaining_distance", "215");
        evTexts.put("tv_update", "更新于 2026.12.28 15:36");
        Set<String> evVisible = new HashSet<String>(Arrays.asList("layout_content", "pb_power_percent"));

        VehicleStatus evStatus = changanV4.read(
                mapLookup(evTexts),
                setContains(evVisible),
                barLookup(visible50Bars),
                FIXED_NOW_MS,
                SHANGHAI,
                true);
        assertEquals(Integer.valueOf(215), evStatus.electricKm());
        assertEquals(Integer.valueOf(50), evStatus.electricPercent());
        assertNull(evStatus.fuelPercent());

        PhoneCockpitCard.Model evCockpit = PhoneCockpitCard.compileModel(
                changanConfig,
                "深蓝电动车",
                evStatus,
                WearDialConfig.Snapshot.DEFAULT,
                Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                true,
                false,
                true);
        assertEquals(1, evCockpit.energyBars().size());
        assertTrue(evCockpit.energyBars().get(0).hasPercent());
        assertEquals(50, evCockpit.energyBars().get(0).percent());
        assertEquals("215 km · 50%", evCockpit.energyBars().get(0).valueLabel());
        assertEquals("215 km · 50%", XiaomiRearScreenModel.formatRearHeroLine(evCockpit));

        // 3c. Changan Pure Fuel with visible pb_fuel_percent=50 and real 310 km range
        Map<String, String> fuelTexts = new HashMap<String, String>();
        fuelTexts.put("tv_car_name", "长安CS75");
        fuelTexts.put("tv_remaining_distance", "310");
        fuelTexts.put("tv_update", "更新于 2026.12.28 15:36");
        Set<String> fuelVisible = new HashSet<String>(Arrays.asList("layout_content", "pb_fuel_percent"));

        VehicleStatus fuelStatus = changanV4.read(
                mapLookup(fuelTexts),
                setContains(fuelVisible),
                barLookup(visible50Bars),
                FIXED_NOW_MS,
                SHANGHAI,
                true);
        assertEquals(Integer.valueOf(310), fuelStatus.totalKm());
        assertNull(fuelStatus.electricPercent());
        assertEquals(Integer.valueOf(50), fuelStatus.fuelPercent());

        PhoneCockpitCard.Model fuelCockpit = PhoneCockpitCard.compileModel(
                changanConfig,
                "长安CS75",
                fuelStatus,
                WearDialConfig.Snapshot.DEFAULT,
                Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                true,
                false,
                true);
        assertEquals(1, fuelCockpit.energyBars().size());
        assertTrue(fuelCockpit.energyBars().get(0).fuel());
        assertTrue(fuelCockpit.energyBars().get(0).hasPercent());
        assertEquals(50, fuelCockpit.energyBars().get(0).percent());
        assertEquals("50%", fuelCockpit.energyBars().get(0).valueLabel());

        // 3d. Changan PHEV with visible tv_power_percent="50%" and dual ranges
        Map<String, String> phevTexts = new HashMap<String, String>();
        phevTexts.put("tv_car_name", "长安UNI-Z");
        phevTexts.put("tv_remaining_distance", "520");
        phevTexts.put("tv_remaining_power", "75 km");
        phevTexts.put("tv_remaining_fuel", "445 km");
        phevTexts.put("tv_power_percent", "50%");
        phevTexts.put("tv_update", "更新于 2026.12.28 15:36");
        Set<String> phevVisible = new HashSet<String>(Arrays.asList(
                "layout_content", "layout_distance2", "tv_power_percent"));

        VehicleStatus phevStatus = changanV4.read(
                mapLookup(phevTexts),
                setContains(phevVisible),
                barLookup(Collections.<String, Integer>emptyMap()),
                FIXED_NOW_MS,
                SHANGHAI,
                true);
        assertEquals(Integer.valueOf(520), phevStatus.totalKm());
        assertEquals(Integer.valueOf(75), phevStatus.electricKm());
        assertEquals(Integer.valueOf(445), phevStatus.fuelKm());
        assertEquals(Integer.valueOf(50), phevStatus.electricPercent());
        assertNull(phevStatus.fuelPercent());

        PhoneCockpitCard.Model phevCockpit = PhoneCockpitCard.compileModel(
                changanConfig,
                "长安UNI-Z",
                phevStatus,
                WearDialConfig.Snapshot.DEFAULT,
                Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                true,
                false,
                true);
        assertEquals(2, phevCockpit.energyBars().size());
        assertTrue(phevCockpit.energyBars().get(0).hasPercent());
        assertEquals(50, phevCockpit.energyBars().get(0).percent());
        assertEquals("75 km · 50%", phevCockpit.energyBars().get(0).valueLabel());
        assertFalse(phevCockpit.energyBars().get(1).hasPercent());
        assertEquals(0, phevCockpit.energyBars().get(1).percent());

        // 3e. Qiyuan EREV with genuinely visible pb_power_percent=50 (tv_power_percent hidden) and real ranges
        BrandPack qiyuan = loadJsonPack("qiyuan.json");
        Map<String, String> qiyuanTexts = new HashMap<String, String>();
        qiyuanTexts.put("tv_car_name", "长安启源A07");
        qiyuanTexts.put("tv_remaining_distance", "319");
        qiyuanTexts.put("tv_remaining_power", "75 km");
        qiyuanTexts.put("tv_remaining_fuel", "244 km");
        qiyuanTexts.put("tv_update", "更新于 12.28 15:36");
        VehicleStatus qiyuan50 = qiyuan.read(
                mapLookup(qiyuanTexts),
                setContains(new HashSet<String>(Arrays.asList("layout_content", "pb_power_percent"))),
                barLookup(visible50Bars),
                FIXED_NOW_MS,
                SHANGHAI,
                true);
        assertEquals(Integer.valueOf(50), qiyuan50.electricPercent());
    }
}
