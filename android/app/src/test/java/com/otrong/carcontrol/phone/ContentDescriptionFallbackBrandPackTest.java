package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class ContentDescriptionFallbackBrandPackTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final long FIXED_NOW_MS =
            Instant.parse("2026-12-27T07:00:00Z").toEpochMilli(); // 15:00 CST

    private static JSONObject buildCompositeHotspotPackJson(
            Boolean fallbackFlag, boolean includeVehicleName) throws JSONException {
        JSONObject root = new JSONObject();
        root.put("schema", 1);
        root.put("id", "COMPOSITE_HOTSPOT_TEST");
        root.put("name", "无障碍热区测试");
        root.put("version", 1);
        root.put("packageName", "com.example.compositewidget");
        root.put("provider", "com.example.compositewidget.VehicleMediumWidgetProvider");
        root.put("officialVersion", 20261212L);
        root.put("certificate", "ea0652a8ee99c7a8bcada625b1ad075c67af19de7020c82913b94bb27bb7917e");
        root.put("layout", "vehicle_medium_widget");

        JSONObject fields = new JSONObject();
        if (includeVehicleName) {
            fields.put("vehicleName", "vehicle_widget_header_hotspot");
        }
        fields.put("vehicleImage", "none");
        fields.put("login", "vehicle_widget_unbound_stub");
        fields.put("noCar", "vehicle_widget_empty_stub");
        fields.put("electric", "vehicle_widget_header_hotspot");
        fields.put("battery", "vehicle_widget_header_hotspot");
        fields.put("charge", "vehicle_widget_top_hotspots");
        fields.put("motion", "vehicle_widget_header_hotspot");
        fields.put("time", "vehicle_widget_header_hotspot");
        if (fallbackFlag != null) {
            fields.put("contentDescriptionFallback", fallbackFlag.booleanValue());
        }
        root.put("fields", fields);

        JSONObject controls = new JSONObject();
        controls.put("profile", "icon_buttons");
        controls.put("vehicleContainer", "vehicle_widget_root");
        controls.put("iconPrefix", "ic_widget_");
        controls.put("refresh", new JSONArray().put("vehicle_widget_refresh_hotspot"));
        controls.put("loading", new JSONArray().put("vehicle_widget_refresh_hotspot"));

        JSONArray slots = new JSONArray();
        String[] hotspots = new String[]{
                "vehicle_widget_lock_hotspot",
                "vehicle_widget_climate_hotspot",
                "vehicle_widget_window_hotspot",
                "vehicle_widget_find_hotspot"
        };
        for (int i = 0; i < hotspots.length; i++) {
            JSONObject s = new JSONObject();
            s.put("container", hotspots[i]);
            s.put("icon", hotspots[i]);
            s.put("label", hotspots[i]);
            slots.put(s);
        }
        controls.put("slots", slots);

        JSONArray actions = new JSONArray();
        JSONObject lockAction = new JSONObject();
        lockAction.put("id", "lock");
        lockAction.put("label", "车锁");
        lockAction.put("unlock", new JSONArray().put("lock_closed"));
        lockAction.put("lock", new JSONArray().put("lock_open"));
        lockAction.put("unlockLabels", new JSONArray().put("已锁车").put("解锁"));
        lockAction.put("lockLabels", new JSONArray().put("已解锁").put("锁车"));
        actions.put(lockAction);
        controls.put("actions", actions);
        root.put("controls", controls);
        return root;
    }

    @Test
    public void defaultFlagRemainsFalseForBuiltinsAndStandardPacksAndRejectsInvalidType() throws Exception {
        assertFalse(BrandConfig.GALAXY.contentDescriptionFallback);
        assertFalse(BrandConfig.LYNKCO.contentDescriptionFallback);
        assertFalse(BrandConfig.GEELY.contentDescriptionFallback);
        assertFalse(BrandConfig.ZEEKR.contentDescriptionFallback);

        BrandPack omitted = BrandPack.parse(buildCompositeHotspotPackJson(null, true));
        assertFalse(omitted.contentDescriptionFallback());
        assertFalse(new BrandConfig(omitted).contentDescriptionFallback);

        JSONObject bad = buildCompositeHotspotPackJson(null, true);
        bad.getJSONObject("fields").put("contentDescriptionFallback", "yes");
        try {
            BrandPack.parse(bad);
            fail("Expected non-boolean contentDescriptionFallback to throw JSONException");
        } catch (JSONException expected) {
            assertTrue(expected.getMessage().contains("contentDescriptionFallback"));
        }
    }

    @Test
    public void compositeHeaderExtractsRangeSocTimestampAndCleanMotionOnlyWhenOptedIn() throws Exception {
        final Map<String, String> texts = new HashMap<String, String>();
        texts.put("vehicle_widget_header_hotspot",
                "我的座驾，续航 435 公里，电量 82%，上次更新于 14:25，打开助手");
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
                return "vehicle_widget_root".equals(key)
                        || "vehicle_widget_header_hotspot".equals(key);
            }
        };
        Function<List<String>, Integer> noProgress = new Function<List<String>, Integer>() {
            @Override
            public Integer apply(List<String> keys) {
                return null;
            }
        };

        // 1. Disabled by default -> composite sentence does NOT parse embedded time (0% impact on official packs)
        BrandPack disabledPack = BrandPack.parse(buildCompositeHotspotPackJson(Boolean.FALSE, true));
        assertEquals(VehicleStatus.EMPTY,
                disabledPack.read(textFn, visibleFn, noProgress, FIXED_NOW_MS, SHANGHAI, true));

        // 2. Enabled -> extracts 435 km, 82%, clean "上次更新于 14:25", and empty motion
        BrandPack enabledPack = BrandPack.parse(buildCompositeHotspotPackJson(Boolean.TRUE, false));
        assertTrue(new BrandConfig(enabledPack).contentDescriptionFallback);
        VehicleStatus status = enabledPack.read(textFn, visibleFn, noProgress, FIXED_NOW_MS, SHANGHAI, true);
        assertEquals(Integer.valueOf(435), status.electricKm());
        assertEquals(Integer.valueOf(82), status.electricPercent());
        assertEquals("上次更新于 14:25", status.updatedLabel());
        assertEquals("", status.motion());
        assertTrue(status.updatedAt() > 0L);
    }

    @Test
    public void compositeHeaderPreservesSentryAndFailureClausesWithoutFalseUnavailableFromCarTitle() throws Exception {
        BrandPack pack = BrandPack.parse(buildCompositeHotspotPackJson(Boolean.TRUE, true));
        final Map<String, String> texts = new HashMap<String, String>();
        // Custom widget title contains "离线", which must NOT trigger UNAVAILABLE once vehicle prefix is isolated
        texts.put("vehicle_widget_header_hotspot",
                "离线测试车，续航 310 公里，电量 60%，哨兵模式开启中，上次更新于 09:08，网络请求超时，打开助手");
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
                return "vehicle_widget_root".equals(key)
                        || "vehicle_widget_header_hotspot".equals(key);
            }
        };
        Function<List<String>, Integer> noProgress = new Function<List<String>, Integer>() {
            @Override
            public Integer apply(List<String> keys) {
                return null;
            }
        };

        VehicleStatus status = pack.read(textFn, visibleFn, noProgress, FIXED_NOW_MS, SHANGHAI, true);
        assertEquals(Integer.valueOf(310), status.electricKm());
        assertEquals(Integer.valueOf(60), status.electricPercent());
        assertEquals("上次更新于 09:08", status.updatedLabel());
        assertEquals("哨兵模式开启中 · 网络请求超时", status.motion());
    }

    @Test
    public void unsyncedAndUnprefixedClockNumbersAreSafelyRejectedAndVehicleAnchorRemainsStable() throws Exception {
        BrandPack pack = BrandPack.parse(buildCompositeHotspotPackJson(Boolean.TRUE, true));
        Predicate<String> visibleFn = new Predicate<String>() {
            @Override
            public boolean test(String key) {
                return "vehicle_widget_root".equals(key)
                        || "vehicle_widget_header_hotspot".equals(key);
            }
        };
        Function<List<String>, Integer> noProgress = new Function<List<String>, Integer>() {
            @Override
            public Integer apply(List<String> keys) {
                return null;
            }
        };

        // Unsynced prompt -> EMPTY
        final Map<String, String> unsynced = Collections.singletonMap(
                "vehicle_widget_header_hotspot", "我的座驾，打开助手同步车况，打开助手");
        Function<String, String> unsyncedFn = new Function<String, String>() {
            @Override
            public String apply(String key) {
                String v = unsynced.get(key);
                return v == null ? "" : v;
            }
        };
        assertEquals(VehicleStatus.EMPTY,
                pack.read(unsyncedFn, visibleFn, noProgress, FIXED_NOW_MS, SHANGHAI, true));
        assertEquals("time_unparsed",
                pack.diagnoseEmpty(unsyncedFn, visibleFn, noProgress, FIXED_NOW_MS, SHANGHAI, true));

        // Car name containing "9:11" without "更新于/同步于" prefix -> must NOT masquerade as timestamp
        final Map<String, String> car911 = Collections.singletonMap(
                "vehicle_widget_header_hotspot", "我的 9:11，续航 400 公里，电量 80%，打开助手");
        Function<String, String> car911Fn = new Function<String, String>() {
            @Override
            public String apply(String key) {
                String v = car911.get(key);
                return v == null ? "" : v;
            }
        };
        assertEquals(VehicleStatus.EMPTY,
                pack.read(car911Fn, visibleFn, noProgress, FIXED_NOW_MS, SHANGHAI, true));

        // VehicleIdentityAnchor stability across changing range / SOC / HH:mm
        String tick1 = BrandPack.sanitizeCompositeVehicleName(
                "我的Model Y，续航 435 公里，电量 82%，上次更新于 14:25，打开助手");
        String tick2 = BrandPack.sanitizeCompositeVehicleName(
                "我的Model Y，续航 412 公里，电量 77%，哨兵模式开启中，上次更新于 16:40，打开助手");
        assertEquals("我的Model Y", tick1);
        assertEquals(tick1, tick2);

        // Slot loading states
        assertTrue(WidgetTree.isSlotActionLoadingText("处理中"));
        assertTrue(WidgetTree.isSlotActionLoadingText("正在刷新车况"));
        assertFalse(WidgetTree.isSlotActionLoadingText("刷新车况"));
        assertFalse(WidgetTree.isSlotActionLoadingText("已锁车"));
        assertFalse(WidgetTree.isSlotActionLoadingText("已解锁"));
    }
}
