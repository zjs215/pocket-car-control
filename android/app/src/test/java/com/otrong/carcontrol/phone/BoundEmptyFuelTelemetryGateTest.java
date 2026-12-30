package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression suite for bound vehicles with empty/unrefueled telemetry ("--" / 0)
 * and verified official control button fingerprints (FB-261230-MLQR / FB-261229-YGCY /
 * FB-261229-5UD6 vs normal numeric FB-261230-R43N, plus cross-brand hybrid/fuel packs).
 *
 * <p>Strictly 100% pure Java 8 compatible (no Robolectric, no Java 9+ APIs).
 */
public final class BoundEmptyFuelTelemetryGateTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final long FIXED_NOW_MS = Instant.parse("2026-12-30T06:30:00Z").toEpochMilli(); // 14:30 CST

    private static final String CHANGAN_LOCK_DIGEST =
            "000003c007e00c3008100ff03ffc2004218421842004200420043ffc0ff00000:0c12234149494103";
    private static final String CHANGAN_UNLOCK_DIGEST =
            "000000003c004200c300c30087fe0c030c630c630c030c030c0307fe00000000:2050889036341000";
    private static final String CHANGAN_CLIMATE_DIGEST =
            "0000000007e004300c300c6004c007fc7e66426243c26146226c1e3800000000:0816321714cc5100";
    private static final String CHANGAN_FIND_DIGEST =
            "0000000000001e6072c0c200823882fc828f828dc2cf627c3e18040000000000:0016d49195d51100";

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

    private static Function<String, String> mapLookup(final Map<String, String> texts) {
        return new Function<String, String>() {
            @Override
            public String apply(String key) {
                String val = texts.get(key);
                return val == null ? "" : val;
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

    @Test
    public void changanMlqrYgcy5ud6UnrefueledBoundCardUnlocks4Of4ControlsWithNeutralTelemetry() throws Exception {
        BrandPack changanV4 = loadSignedPack("changan-v4.brandpack");
        BrandConfig changanConfig = new BrandConfig(changanV4);

        // 1. Verify all 4 bottom button digests from MLQR-snap.json / YGCY-snap.json / 5UD6-snap.json
        WidgetIcons.Match bt1Lock = WidgetIcons.matchChanganTrad4x2Digest16(CHANGAN_LOCK_DIGEST);
        WidgetIcons.Match bt2Unlock = WidgetIcons.matchChanganTrad4x2Digest16(CHANGAN_UNLOCK_DIGEST);
        WidgetIcons.Match bt3Climate = WidgetIcons.matchChanganTrad4x2Digest16(CHANGAN_CLIMATE_DIGEST);
        WidgetIcons.Match bt4Find = WidgetIcons.matchChanganTrad4x2Digest16(CHANGAN_FIND_DIGEST);
        assertNotNull(bt1Lock);
        assertNotNull(bt2Unlock);
        assertNotNull(bt3Climate);
        assertNotNull(bt4Find);
        assertEquals(CarAction.LOCK, bt1Lock.action());
        assertEquals(ControlDirection.LOCK, bt1Lock.direction());
        assertEquals(CarAction.UNLOCK, bt2Unlock.action());
        assertEquals(CarAction.CLIMATE_TOGGLE, bt3Climate.action());
        assertEquals(CarAction.FIND, bt4Find.action());

        List<WidgetTree.Button> mlqrButtons = Arrays.asList(
                new WidgetTree.Button(null, "widget_bt_refresh", "", null, "刷新车况", "widget_bt_refresh", null, null),
                new WidgetTree.Button(null, "widget_bt1_container", "fp_1", null, "闭锁", "", bt1Lock, null),
                new WidgetTree.Button(null, "widget_bt2_container", "fp_2", null, "解锁", "", bt2Unlock, null),
                new WidgetTree.Button(null, "widget_bt3_container", "fp_3", null, "空调", "", bt3Climate, null),
                new WidgetTree.Button(null, "widget_bt4_container", "fp_4", null, "寻车/鸣笛", "", bt4Find, null));
        assertTrue(WidgetTree.hasAnyVerifiedControlActionButton(mlqrButtons, false));

        // Refresh/settings-only or unmatched slots must NEVER count as verified control action buttons
        List<WidgetTree.Button> refreshAndUnmatchedOnly = Arrays.asList(
                new WidgetTree.Button(null, "widget_bt_refresh", "", null, "刷新车况", "widget_bt_refresh", null, null),
                new WidgetTree.Button(null, "widget_bt1_container", "fp_unknown", null, "", "", null, null));
        assertFalse(WidgetTree.hasAnyVerifiedControlActionButton(refreshAndUnmatchedOnly, false));

        // 2. Exact MLQR-snap.json structure:
        // layout_no_login=G, layout_no_car=G, layout_content=V, tv_car_name="长安V" (vis=V),
        // tv_remaining_distance="--" (vis=V), tv_power_percent="--" (vis=G), layout_distance2 (vis=G),
        // pb_power_percent=50 (vis=G -> ignored by WidgetTree.isVisibleToRoot), pb_fuel_percent=0 (vis=V),
        // widget_tv_control_state="车门已上锁" (vis=V), tv_update="更新于 2026.12.30 14:20" (vis=V).
        Map<String, String> mlqrTexts = new HashMap<String, String>();
        mlqrTexts.put("tv_car_name", "长安V");
        mlqrTexts.put("tv_remaining_distance", "--");
        mlqrTexts.put("widget_tv_control_state", "车门已上锁");
        mlqrTexts.put("tv_update", "更新于 2026.12.30 14:20");

        Set<String> mlqrVisible = new HashSet<String>(Arrays.asList(
                "layout_content", "tv_car_name", "widget_bt_refresh", "tv_update", "iv_car_image",
                "layout_distance", "tv_remaining_distance", "pb_fuel_percent", "widget_tv_control_state",
                "layout_bts", "widget_bt1_container", "widget_bt2_container",
                "widget_bt3_container", "widget_bt4_container",
                "widget_bt1", "widget_bt2", "widget_bt3", "widget_bt4"));
        Map<String, Integer> mlqrVisibleBars = new HashMap<String, Integer>();
        mlqrVisibleBars.put("pb_fuel_percent", Integer.valueOf(0));

        // Without verified buttons, raw telemetry read still flags energy_empty
        assertEquals(VehicleStatus.EMPTY, changanV4.read(
                mapLookup(mlqrTexts), setContains(mlqrVisible), barLookup(mlqrVisibleBars),
                FIXED_NOW_MS, SHANGHAI, true, false));
        assertEquals("energy_empty", changanV4.diagnoseEmpty(
                mapLookup(mlqrTexts), setContains(mlqrVisible), barLookup(mlqrVisibleBars),
                FIXED_NOW_MS, SHANGHAI, true, false));

        // With verified official buttons, reading succeeds with neutral null telemetry (zero fabricated numbers!)
        VehicleStatus mlqrStatus = changanV4.read(
                mapLookup(mlqrTexts), setContains(mlqrVisible), barLookup(mlqrVisibleBars),
                FIXED_NOW_MS, SHANGHAI, true, true);
        long expected1420 = LocalDateTime.of(2026, 12, 30, 14, 20, 0).atZone(SHANGHAI).toInstant().toEpochMilli();
        assertEquals(expected1420, mlqrStatus.updatedAt());
        assertEquals("更新于 2026.12.30 14:20", mlqrStatus.updatedLabel());
        assertEquals("车门已上锁", mlqrStatus.motion());
        assertNull(mlqrStatus.totalKm());
        assertNull(mlqrStatus.electricKm());
        assertNull(mlqrStatus.fuelKm());
        assertNull(mlqrStatus.electricPercent());
        assertNull(mlqrStatus.fuelPercent());
        assertEquals("", changanV4.diagnoseEmpty(
                mapLookup(mlqrTexts), setContains(mlqrVisible), barLookup(mlqrVisibleBars),
                FIXED_NOW_MS, SHANGHAI, true, true));

        // 3. YGCY / 5UD6 variant where widget_tv_control_state is also GONE -> motion stays clean ""
        Map<String, String> ygcyTexts = new HashMap<String, String>(mlqrTexts);
        ygcyTexts.remove("widget_tv_control_state");
        Set<String> ygcyVisible = new HashSet<String>(mlqrVisible);
        ygcyVisible.remove("widget_tv_control_state");
        VehicleStatus ygcyStatus = changanV4.read(
                mapLookup(ygcyTexts), setContains(ygcyVisible), barLookup(mlqrVisibleBars),
                FIXED_NOW_MS, SHANGHAI, true, true);
        assertEquals(expected1420, ygcyStatus.updatedAt());
        assertEquals("", ygcyStatus.motion());
        assertNull(ygcyStatus.totalKm());
        assertNull(ygcyStatus.fuelPercent());

        // 4. Verify 4/4 controls and "允许车控" authorization + neutral "-- km" cockpit & rear-screen display
        Map<CarAction, BrandAdapter.Control> readyControls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        readyControls.put(CarAction.LOCK, new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, 101, 8L, "widget_bt1_container", "fp_1",
                        "闭锁", "", ControlDirection.LOCK, null, 0L),
                "", "", "闭锁", ControlDirection.LOCK, false));
        readyControls.put(CarAction.UNLOCK, new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, 101, 8L, "widget_bt2_container", "fp_2",
                        "解锁", "", ControlDirection.UNLOCK, null, 0L),
                "", "", "解锁", ControlDirection.UNLOCK, true));
        readyControls.put(CarAction.CLIMATE_TOGGLE, new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, 101, 8L, "widget_bt3_container", "fp_3",
                        "空调", "", null, null, 0L),
                "", "", "空调", null, true));
        readyControls.put(CarAction.FIND, new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, 101, 8L, "widget_bt4_container", "fp_4",
                        "寻车/鸣笛", "", null, null, 0L),
                "", "", "寻车/鸣笛", null, true));

        assertEquals(4, readyControls.size());
        assertTrue(ControlPolicy.canArm(true, true));

        PhoneCockpitCard.Model cockpit = PhoneCockpitCard.compileModel(
                changanConfig, "长安V", "长安V", mlqrStatus, WearDialConfig.Snapshot.DEFAULT,
                readyControls, true, false, true);
        assertEquals("--", cockpit.heroNumber());
        assertEquals("km", cockpit.heroUnit());
        assertEquals("暂无车况数据", cockpit.heroCaption());
        assertTrue("Empty/0 fuel must never fabricate energy bars", cockpit.energyBars().isEmpty());
        assertEquals(4, cockpit.tiles().size());
        assertEquals("-- km", XiaomiRearScreenModel.formatRearHeroLine(cockpit));
    }

    @Test
    public void changanR43nNormalFuelCardAndPhevPartialDepletionPreserveAccurateTelemetry() throws Exception {
        BrandPack changanV4 = loadSignedPack("changan-v4.brandpack");

        // 1. R43N-snap.json: normal pure-fuel card with 3-digit range (280 km) and pb_fuel_percent=25,
        // hidden pb_power_percent=50 (GONE) and layout_distance2 (GONE), slot 1 in-flight (3/4 ready).
        Map<String, String> r43nTexts = new HashMap<String, String>();
        r43nTexts.put("tv_car_name", "长安UNI-V");
        r43nTexts.put("tv_remaining_distance", "280");
        r43nTexts.put("widget_tv_control_state", "车门已闭锁");
        r43nTexts.put("tv_update", "更新于 2026.12.30 14:18");
        Set<String> r43nVisible = new HashSet<String>(Arrays.asList(
                "layout_content", "tv_car_name", "tv_remaining_distance",
                "pb_fuel_percent", "widget_tv_control_state", "tv_update",
                "widget_bt2_container", "widget_bt3_container", "widget_bt4_container"));
        Map<String, Integer> r43nBars = new HashMap<String, Integer>();
        r43nBars.put("pb_fuel_percent", Integer.valueOf(25));

        VehicleStatus r43nStatus = changanV4.read(
                mapLookup(r43nTexts), setContains(r43nVisible), barLookup(r43nBars),
                FIXED_NOW_MS, SHANGHAI, true, true);
        assertEquals(Integer.valueOf(280), r43nStatus.totalKm());
        assertEquals(Integer.valueOf(25), r43nStatus.fuelPercent());
        assertNull(r43nStatus.electricKm());
        assertNull(r43nStatus.electricPercent());
        assertNull(r43nStatus.fuelKm());
        assertEquals("车门已闭锁", r43nStatus.motion());

        List<WidgetTree.Button> r43nButtons = Arrays.asList(
                new WidgetTree.Button(null, "widget_bt2_container", "fp_2", null, "解锁", "",
                        WidgetIcons.matchChanganTrad4x2Digest16(CHANGAN_UNLOCK_DIGEST), null),
                new WidgetTree.Button(null, "widget_bt3_container", "fp_3", null, "空调", "",
                        WidgetIcons.matchChanganTrad4x2Digest16(CHANGAN_CLIMATE_DIGEST), null),
                new WidgetTree.Button(null, "widget_bt4_container", "fp_4", null, "寻车/鸣笛", "",
                        WidgetIcons.matchChanganTrad4x2Digest16(CHANGAN_FIND_DIGEST), null));
        assertEquals(3, r43nButtons.size());
        assertTrue(WidgetTree.hasAnyVerifiedControlActionButton(r43nButtons, false));

        // 2. Changan PHEV (layout_distance2 visible) with depleted electric range ("-- km") and 520 km fuel:
        // must NEVER misassign 520 km summary range to electricKm!
        Map<String, String> phevNoElec = new HashMap<String, String>();
        phevNoElec.put("tv_car_name", "长安UNI-Z");
        phevNoElec.put("tv_remaining_distance", "520");
        phevNoElec.put("tv_remaining_power", "-- km");
        phevNoElec.put("tv_remaining_fuel", "520 km");
        phevNoElec.put("tv_update", "更新于 2026.12.30 14:20");
        Set<String> phevVisible = new HashSet<String>(Arrays.asList(
                "layout_content", "layout_distance2", "tv_car_name", "tv_update"));

        VehicleStatus phevFuelOnly = changanV4.read(
                mapLookup(phevNoElec), setContains(phevVisible),
                barLookup(Collections.<String, Integer>emptyMap()),
                FIXED_NOW_MS, SHANGHAI, true, false);
        assertEquals(Integer.valueOf(520), phevFuelOnly.totalKm());
        assertNull("Depleted '-- km' electric sub-range must stay null", phevFuelOnly.electricKm());
        assertEquals(Integer.valueOf(520), phevFuelOnly.fuelKm());

        // 3. Changan PHEV with unrefueled "-- km" fuel sub-range and 115 km electric sub-range
        Map<String, String> phevNoFuel = new HashMap<String, String>();
        phevNoFuel.put("tv_car_name", "长安UNI-Z");
        phevNoFuel.put("tv_remaining_distance", "115");
        phevNoFuel.put("tv_remaining_power", "115 km");
        phevNoFuel.put("tv_remaining_fuel", "-- km");
        phevNoFuel.put("tv_power_percent", "86%");
        phevNoFuel.put("tv_update", "更新于 2026.12.30 14:20");
        VehicleStatus phevElecOnly = changanV4.read(
                mapLookup(phevNoFuel), setContains(phevVisible),
                barLookup(Collections.<String, Integer>emptyMap()),
                FIXED_NOW_MS, SHANGHAI, true, false);
        assertEquals(Integer.valueOf(115), phevElecOnly.totalKm());
        assertEquals(Integer.valueOf(115), phevElecOnly.electricKm());
        assertEquals(Integer.valueOf(86), phevElecOnly.electricPercent());
        assertNull("Unrefueled '-- km' fuel sub-range must stay null", phevElecOnly.fuelKm());
    }

    @Test
    public void trueUnloggedUnboundPlaceholderAndBadTimeCardsStayBlockedEvenWithVerifiedButtons() throws Exception {
        BrandPack changanV4 = loadSignedPack("changan-v4.brandpack");

        Map<String, String> baseTexts = new HashMap<String, String>();
        baseTexts.put("tv_car_name", "长安V");
        baseTexts.put("tv_remaining_distance", "--");
        baseTexts.put("tv_update", "更新于 2026.12.30 14:20");
        Map<String, Integer> zeroFuelBar = Collections.singletonMap("pb_fuel_percent", Integer.valueOf(0));

        // 1. layout_no_login visible -> rejected
        Set<String> noLoginVis = new HashSet<String>(Arrays.asList(
                "layout_content", "pb_fuel_percent", "layout_no_login"));
        assertEquals(VehicleStatus.EMPTY, changanV4.read(
                mapLookup(baseTexts), setContains(noLoginVis), barLookup(zeroFuelBar),
                FIXED_NOW_MS, SHANGHAI, true, true));
        assertEquals("login_or_nocar_overlay", changanV4.diagnoseEmpty(
                mapLookup(baseTexts), setContains(noLoginVis), barLookup(zeroFuelBar),
                FIXED_NOW_MS, SHANGHAI, true, true));

        // 2. layout_no_car visible -> rejected
        Set<String> noCarVis = new HashSet<String>(Arrays.asList(
                "layout_content", "pb_fuel_percent", "layout_no_car"));
        assertEquals(VehicleStatus.EMPTY, changanV4.read(
                mapLookup(baseTexts), setContains(noCarVis), barLookup(zeroFuelBar),
                FIXED_NOW_MS, SHANGHAI, true, true));
        assertEquals("login_or_nocar_overlay", changanV4.diagnoseEmpty(
                mapLookup(baseTexts), setContains(noCarVis), barLookup(zeroFuelBar),
                FIXED_NOW_MS, SHANGHAI, true, true));

        // 3. layout_content (vehicleContainer) hidden -> rejected
        Set<String> hiddenContainerVis = Collections.singleton("pb_fuel_percent");
        assertEquals(VehicleStatus.EMPTY, changanV4.read(
                mapLookup(baseTexts), setContains(hiddenContainerVis), barLookup(zeroFuelBar),
                FIXED_NOW_MS, SHANGHAI, true, true));

        // 4. Explicit unbound or dash vehicleName -> rejected
        for (String invalidName : Arrays.asList("--", "—", "选择我的车辆", "未绑定车辆")) {
            Map<String, String> badNameTexts = new HashMap<String, String>(baseTexts);
            badNameTexts.put("tv_car_name", invalidName);
            assertEquals(VehicleStatus.EMPTY, changanV4.read(
                    mapLookup(badNameTexts),
                    setContains(new HashSet<String>(Arrays.asList("layout_content", "pb_fuel_percent"))),
                    barLookup(zeroFuelBar), FIXED_NOW_MS, SHANGHAI, true, true));
        }

        // 5. Blank vehicleName + dashed time (uninitialized XML template) -> rejected
        Map<String, String> blankSkeleton = new HashMap<String, String>();
        blankSkeleton.put("tv_car_name", "");
        blankSkeleton.put("tv_remaining_distance", "--");
        blankSkeleton.put("tv_update", "--");
        assertEquals(VehicleStatus.EMPTY, changanV4.read(
                mapLookup(blankSkeleton),
                setContains(new HashSet<String>(Arrays.asList("layout_content", "pb_fuel_percent"))),
                barLookup(zeroFuelBar), FIXED_NOW_MS, SHANGHAI, true, true));

        // 6. Empty, dashed, loading, transient-tip, or static XML template timestamps -> rejected
        for (String badTime : Arrays.asList("", "--", "正在刷新", "指令执行失败", "05-12 12:45", "03-15 12:00")) {
            Map<String, String> badTimeTexts = new HashMap<String, String>(baseTexts);
            badTimeTexts.put("tv_update", badTime);
            assertEquals("Must reject invalid time: " + badTime, VehicleStatus.EMPTY, changanV4.read(
                    mapLookup(badTimeTexts),
                    setContains(new HashSet<String>(Arrays.asList("layout_content", "pb_fuel_percent"))),
                    barLookup(zeroFuelBar), FIXED_NOW_MS, SHANGHAI, true, true));
        }
    }

    @Test
    public void crossBrandFuelAndHybridPacksUnlockBoundEmptyFuelWhileRejectingSkeletons() throws Exception {
        Map<String, Integer> zeroAnd50Bars = new HashMap<String, Integer>();
        zeroAnd50Bars.put("pb_ev_per", Integer.valueOf(0));
        zeroAnd50Bars.put("pb_oil_per", Integer.valueOf(0));
        zeroAnd50Bars.put("appwidget_single_oil_progress", Integer.valueOf(0));
        zeroAnd50Bars.put("seekbar_mileage_percent", Integer.valueOf(0));
        zeroAnd50Bars.put("pb_oil_hybrid_light", Integer.valueOf(0));
        zeroAnd50Bars.put("widget_fuel_progress", Integer.valueOf(50));
        zeroAnd50Bars.put("pb_power_percent", Integer.valueOf(50));

        // 1. BYD DM-i / fuel card with "---" / "--%" + 0 bars:
        // stays EMPTY without verified buttons, unlocks neutral telemetry ONLY when bound + verified buttons
        BrandPack byd = loadSignedPack("byd-v2.brandpack");
        Map<String, String> bydTexts = new HashMap<String, String>();
        bydTexts.put("tv_car_name", "秦L DM-i");
        bydTexts.put("tv_km", "---");
        bydTexts.put("tv_elc_unit", "--%");
        bydTexts.put("tv_oil_unit", "--%");
        bydTexts.put("tv_refresh_time", "更新于：12-30 14:20");
        Set<String> bydBoundVis = Collections.singleton("ly_lookup");
        assertEquals(VehicleStatus.EMPTY, byd.read(
                mapLookup(bydTexts), setContains(bydBoundVis), barLookup(zeroAnd50Bars),
                FIXED_NOW_MS, SHANGHAI, true, false));
        VehicleStatus bydBoundNeutral = byd.read(
                mapLookup(bydTexts), setContains(bydBoundVis), barLookup(zeroAnd50Bars),
                FIXED_NOW_MS, SHANGHAI, true, true);
        assertTrue(bydBoundNeutral.updatedAt() > 0L);
        assertNull(bydBoundNeutral.totalKm());
        assertNull(bydBoundNeutral.electricPercent());
        assertNull(bydBoundNeutral.fuelPercent());
        assertEquals(VehicleStatus.EMPTY, byd.read(
                mapLookup(bydTexts),
                setContains(new HashSet<String>(Arrays.asList("ly_lookup", "tv_no_card"))),
                barLookup(zeroAnd50Bars), FIXED_NOW_MS, SHANGHAI, true, true));

        // 2. Changan Qiyuan, Great Wall (GWM), Chery, FAW-VW, Honda Connect, Deepal (ownerButtons), Li Auto (li_auto)
        BrandPack qiyuan = loadSignedPack("qiyuan-v1.brandpack");
        Map<String, String> qiyuanTexts = new HashMap<String, String>();
        qiyuanTexts.put("tv_car_name", "长安启源A07");
        qiyuanTexts.put("tv_remaining_distance", "--");
        qiyuanTexts.put("tv_remaining_power", "-- km");
        qiyuanTexts.put("tv_remaining_fuel", "-- km");
        qiyuanTexts.put("tv_power_percent", "--");
        qiyuanTexts.put("tv_update", "更新于 12.30 14:20");
        VehicleStatus qiyuanNeutral = qiyuan.read(
                mapLookup(qiyuanTexts), setContains(Collections.singleton("layout_content")),
                barLookup(zeroAnd50Bars), FIXED_NOW_MS, SHANGHAI, true, true);
        assertTrue(qiyuanNeutral.updatedAt() > 0L);
        assertNull(qiyuanNeutral.totalKm());
        assertNull(qiyuanNeutral.electricPercent());

        BrandPack gwm = loadSignedPack("gwm-v3.brandpack");
        Map<String, String> gwmTexts = new HashMap<String, String>();
        gwmTexts.put("appwidget_mileage", "--");
        gwmTexts.put("appwidget_update_time", "14:20");
        VehicleStatus gwmNeutral = gwm.read(
                mapLookup(gwmTexts), setContains(Collections.singleton("appwidget_car_layout")),
                barLookup(zeroAnd50Bars), FIXED_NOW_MS, SHANGHAI, true, true);
        assertTrue(gwmNeutral.updatedAt() > 0L);
        assertNull(gwmNeutral.totalKm());
        assertNull(gwmNeutral.fuelPercent());

        BrandPack fawvw = loadSignedPack("fawvw-v2.brandpack");
        Map<String, String> fawvwTexts = new HashMap<String, String>();
        fawvwTexts.put("txt_widget_car_type", "迈腾");
        fawvwTexts.put("txt_widget_remain_mileage", "--");
        fawvwTexts.put("txt_widget_mileage_percent", "--");
        fawvwTexts.put("txt_widget_last_time", "12-30 14:20");
        VehicleStatus fawvwNeutral = fawvw.read(
                mapLookup(fawvwTexts), setContains(Collections.singleton("ll_widget_container")),
                barLookup(zeroAnd50Bars), FIXED_NOW_MS, SHANGHAI, true, true);
        assertTrue(fawvwNeutral.updatedAt() > 0L);
        assertNull(fawvwNeutral.totalKm());
        assertNull(fawvwNeutral.fuelPercent());

        BrandPack chery = loadSignedPack("chery-v1.brandpack");
        Map<String, String> cheryTexts = new HashMap<String, String>();
        cheryTexts.put("car_name", "瑞虎8");
        cheryTexts.put("car_number", "--");
        cheryTexts.put("car_oil", "--");
        cheryTexts.put("car_time", "12-30 14:20");
        VehicleStatus cheryNeutral = chery.read(
                mapLookup(cheryTexts), setContains(Collections.singleton("ll_hascar")),
                barLookup(zeroAnd50Bars), FIXED_NOW_MS, SHANGHAI, true, true);
        assertTrue(cheryNeutral.updatedAt() > 0L);
        assertNull(cheryNeutral.totalKm());

        BrandPack deepal = loadSignedPack("deepal-v4.brandpack");
        Map<String, String> deepalTexts = new HashMap<String, String>();
        deepalTexts.put("tvWidgetPowerMileage", "--");
        deepalTexts.put("tvWidgetOilAmount", "--");
        deepalTexts.put("tvWidgetTime", "12-30 14:20");
        VehicleStatus deepalNeutral = deepal.read(
                mapLookup(deepalTexts), setContains(Collections.singleton("rlLoginView")),
                barLookup(zeroAnd50Bars), FIXED_NOW_MS, SHANGHAI, true, true);
        assertTrue(deepalNeutral.updatedAt() > 0L);
        assertNull(deepalNeutral.electricKm());
        assertNull(deepalNeutral.fuelKm());

        // 3. Pure-fuel two-wheeler Benda ("--" fuel + default 50 XML bar):
        // never fabricates 50%, unlocks neutral placeholder when verified control button matches
        BrandPack benda = loadSignedPack("benda-v1.brandpack");
        Map<String, String> bendaTexts = new HashMap<String, String>();
        bendaTexts.put("widget_fuel_value", "--");
        bendaTexts.put("widget_data_time", "更新于 14:20");
        assertEquals(VehicleStatus.EMPTY, benda.read(
                mapLookup(bendaTexts), setContains(Collections.singleton("widget_content_container")),
                barLookup(zeroAnd50Bars), FIXED_NOW_MS, SHANGHAI, true, false));
        VehicleStatus bendaNeutral = benda.read(
                mapLookup(bendaTexts), setContains(Collections.singleton("widget_content_container")),
                barLookup(zeroAnd50Bars), FIXED_NOW_MS, SHANGHAI, true, true);
        assertTrue(bendaNeutral.updatedAt() > 0L);
        assertNull("Benda '--' fuel must never fabricate 50%", bendaNeutral.fuelPercent());
        PhoneCockpitCard.Model bendaCockpit = PhoneCockpitCard.compileModel(
                new BrandConfig(benda), "金吉拉450", "", bendaNeutral, WearDialConfig.Snapshot.DEFAULT,
                Collections.<CarAction, BrandAdapter.Control>emptyMap(), true, false, true);
        assertEquals("—", bendaCockpit.heroNumber());
        assertEquals("油量 / 续航", bendaCockpit.heroCaption());

        // 4. Electric-only two-wheelers (Jinjian / Ninebot) and hostObservedTime pure-EV (Arcfox)
        // must NOT accept empty "--" battery even with verifiedControlButtons=true
        BrandPack jinjian = loadSignedPack("jinjian-v1.brandpack");
        Map<String, String> jinjianDashed = new HashMap<String, String>();
        jinjianDashed.put("glance_view_id_006", "金箭座驾");
        jinjianDashed.put("glance_view_id_010", "--");
        assertEquals(VehicleStatus.EMPTY, jinjian.read(
                mapLookup(jinjianDashed), setContains(Collections.singleton("glance_view_id_003")),
                barLookup(Collections.<String, Integer>emptyMap()), FIXED_NOW_MS, SHANGHAI, true, true));

        BrandPack arcfox = loadSignedPack("arcfox-v2.brandpack");
        Map<String, String> arcfoxDashed = new HashMap<String, String>();
        arcfoxDashed.put("tv_vehicle_model", "极狐阿尔法T5");
        arcfoxDashed.put("tv_millage_info", "电量 --%  --km");
        assertEquals(VehicleStatus.EMPTY, arcfox.read(
                mapLookup(arcfoxDashed), setContains(Collections.singleton("widget_root_layout")),
                barLookup(Collections.<String, Integer>emptyMap()), FIXED_NOW_MS, SHANGHAI, true, true));

        // 5. Built-in fuel/hybrid brands (Geely / Galaxy / Lynk & Co) via WidgetReadings.parse(..., true)
        WidgetReadings.Distance dashDist = new WidgetReadings.Distance("--", "km");
        WidgetReadings.Energy emptyEnergy = new WidgetReadings.Energy(dashDist, null);
        VehicleStatus geelyBoundNeutral = WidgetReadings.parse(
                BrandConfig.GEELY, dashDist, emptyEnergy, emptyEnergy, "已上锁",
                "更新于12/30 14:20", FIXED_NOW_MS, SHANGHAI, true);
        assertTrue(geelyBoundNeutral.updatedAt() > 0L);
        assertNull(geelyBoundNeutral.totalKm());
        assertEquals("已上锁", geelyBoundNeutral.motion());
        // Built-in static XML template timestamps stay strictly blocked
        assertEquals(VehicleStatus.EMPTY, WidgetReadings.parse(
                BrandConfig.GEELY, dashDist, emptyEnergy, emptyEnergy, "",
                "更新于03/15 12:00", FIXED_NOW_MS, SHANGHAI, true));
        assertEquals(VehicleStatus.EMPTY, WidgetReadings.parse(
                BrandConfig.GALAXY, dashDist, emptyEnergy, emptyEnergy, "",
                "03-15 12:00", FIXED_NOW_MS, SHANGHAI, true));

        // 6. Same-timestamp numeric telemetry preservation guard
        long t1 = expectedEpoch(14, 20);
        long t2 = expectedEpoch(14, 21);
        VehicleStatus prevNumeric = new VehicleStatus(Integer.valueOf(280), null, null, null, Integer.valueOf(25),
                "已闭锁", t1, "更新于 2026.12.30 14:20");
        VehicleStatus sameStampNeutral = new VehicleStatus(null, null, null, null, null,
                "车门已解锁", t1, "更新于 2026.12.30 14:20");
        VehicleStatus preserved = GalaxyWidgets.preserveSameTimestampNumericTelemetryIfPresent(
                prevNumeric, true, sameStampNeutral);
        assertEquals(Integer.valueOf(280), preserved.totalKm());
        assertEquals(Integer.valueOf(25), preserved.fuelPercent());
        assertEquals("车门已解锁", preserved.motion());

        VehicleStatus nextStampNeutral = new VehicleStatus(null, null, null, null, null,
                "车门已闭锁", t2, "更新于 2026.12.30 14:21");
        VehicleStatus advanced = GalaxyWidgets.preserveSameTimestampNumericTelemetryIfPresent(
                prevNumeric, true, nextStampNeutral);
        assertNull(advanced.totalKm());
        assertNull(advanced.fuelPercent());
        assertEquals(t2, advanced.updatedAt());
    }

    private static long expectedEpoch(int hour, int minute) {
        return LocalDateTime.of(2026, 12, 30, hour, minute, 0).atZone(SHANGHAI).toInstant().toEpochMilli();
    }
}
