package com.otrong.carcontrol.watch;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class WatchVehicleSwitchTest {

    @Test
    public void parsesMultiVehicleListCyclesNextAndFormatsSingleVsMultiCarTitle() throws Exception {
        // Single car omits indicator arrow
        assertEquals("银河星耀 8", WatchProtocol.formatDisplayTitle("银河星耀 8", false));
        assertEquals("银河星耀 8 ▾", WatchProtocol.formatDisplayTitle("银河星耀 8", true));
        assertEquals("", WatchProtocol.formatDisplayTitle("", true));

        JSONArray singleOnly = new JSONArray()
                .put(new JSONObject().put("id", "veh_galaxy").put("name", "星耀8").put("type", "car"));
        assertTrue(WatchProtocol.parseVehicles(singleOnly).isEmpty());

        JSONArray mixed = new JSONArray()
                .put(new JSONObject().put("id", "veh_galaxy").put("name", "星耀8").put("type", "car").put("metric", "1308 km"))
                .put(new JSONObject().put("id", "../bad_id").put("name", "非法"))
                .put(new JSONObject().put("id", "veh_ninebot").put("name", "九号 F90M").put("type", "two_wheel").put("metric", "68 km").put("guard", "tier3_confirm"));
        List<WatchProtocol.VehicleOption> parsed = WatchProtocol.parseVehicles(mixed);
        assertEquals(2, parsed.size());
        assertFalse(parsed.get(0).isTwoWheel());
        assertTrue(parsed.get(1).isTwoWheel());
        assertEquals("星耀8 · 当前\n1308 km", parsed.get(0).pickerLabel("veh_galaxy"));
        assertEquals("[两轮] 九号 F90M · 待确认\n68 km", parsed.get(1).pickerLabel("veh_galaxy"));

        WatchProtocol.VehicleOption next1 = WatchProtocol.nextCycleVehicle(parsed, "veh_galaxy");
        assertNotNull(next1);
        assertEquals("veh_ninebot", next1.id());
        WatchProtocol.VehicleOption next2 = WatchProtocol.nextCycleVehicle(parsed, "veh_ninebot");
        assertNotNull(next2);
        assertEquals("veh_galaxy", next2.id());
        assertNull(WatchProtocol.nextCycleVehicle(List.of(), "veh_galaxy"));
    }

    @Test
    public void detectsSameBrandVehicleSwitchConfigPushAndSuppressesTwoWheelFuelDisplay() throws Exception {
        JSONObject sameBrandPush = new JSONObject()
                .put("v", 1)
                .put("id", "cfg_byd_2")
                .put("type", "config")
                .put("brand", "BYD")
                .put("vehicleId", "veh_byd_02");
        assertFalse(WatchProtocol.isBrandSwitchPush(sameBrandPush, "BYD"));
        assertTrue(WatchProtocol.isVehicleSwitchPush(sameBrandPush, "BYD", "veh_byd_01"));
        assertFalse(WatchProtocol.isVehicleSwitchPush(sameBrandPush, "BYD", "veh_byd_02"));

        JSONObject swReq = WatchProtocol.buildVehicleSwitchRequest("sw_01", WatchProtocol.SWITCH_VEHICLE_FEATURE, "veh_byd_02");
        assertEquals(1, swReq.getInt("v"));
        assertEquals("switch_vehicle", swReq.getString("type"));
        assertEquals("veh_byd_02", swReq.getString("vehicleId"));

        JSONObject rawVehicle = new JSONObject()
                .put("electricKm", 68)
                .put("electricPercent", 84)
                .put("fuelKm", 500)
                .put("fuelPercent", 60);
        WatchProtocol.EnergyBreakdown twoWheelEnergy = WatchProtocol.energyBreakdown(rawVehicle, null, true);
        assertEquals("68 km", twoWheelEnergy.electric());
        assertEquals("— km", twoWheelEnergy.fuel());
        String singleRange = WatchProtocol.singleScreenRangeSummary(rawVehicle, null, true);
        assertFalse(singleRange.contains("油"));
    }

    @Test
    public void carImageLruKeysIsolateMultipleSameBrandVehiclesWithinFourSlots() {
        assertEquals("BYD", WatchAssetCache.carCacheKey("BYD", ""));
        assertEquals("BYD#veh_byd_01", WatchAssetCache.carCacheKey("BYD", "veh_byd_01"));

        LinkedHashMap<String, WatchAssetCache.CachedCarEntry> index = new LinkedHashMap<>();
        WatchAssetCache.recordBrandCarEntry(index, WatchAssetCache.carCacheKey("BYD", "veh_1"), "h1", "/tmp/c1.png", 4);
        WatchAssetCache.recordBrandCarEntry(index, WatchAssetCache.carCacheKey("BYD", "veh_2"), "h2", "/tmp/c2.png", 4);
        WatchAssetCache.recordBrandCarEntry(index, WatchAssetCache.carCacheKey("GALAXY", "veh_3"), "h3", "/tmp/c3.png", 4);
        WatchAssetCache.recordBrandCarEntry(index, WatchAssetCache.carCacheKey("NINEBOT", "veh_4"), "h4", "/tmp/c4.png", 4);
        assertEquals(4, index.size());
        assertEquals("h1", index.get("BYD#veh_1").hash());
        assertEquals("h2", index.get("BYD#veh_2").hash());

        List<String> evicted = WatchAssetCache.recordBrandCarEntry(
                index, WatchAssetCache.carCacheKey("ZEEKR", "veh_5"), "h5", "/tmp/c5.png", 4);
        assertEquals(4, index.size());
        assertEquals(List.of("/tmp/c1.png"), evicted);
        assertFalse(index.containsKey("BYD#veh_1"));
        assertTrue(index.containsKey("BYD#veh_2"));
    }

    @Test
    public void resolvesRelativeVehicleOffsetsAndWrapsAroundMultiCarFleet() {
        List<WatchProtocol.VehicleOption> fleet = Arrays.asList(
                new WatchProtocol.VehicleOption("veh_1", "星耀8", "car", "1308 km", ""),
                new WatchProtocol.VehicleOption("veh_2", "小米 SU7", "car", "680 km", ""),
                new WatchProtocol.VehicleOption("veh_3", "九号 F90M", "two_wheel", "68 km", "tier3_confirm")
        );
        assertEquals("veh_2", WatchProtocol.resolveRelativeVehicle(fleet, "veh_1", 1).id());
        assertEquals("veh_3", WatchProtocol.resolveRelativeVehicle(fleet, "veh_1", -1).id());
        assertEquals("veh_1", WatchProtocol.resolveRelativeVehicle(fleet, "veh_3", 1).id());
        assertEquals("veh_2", WatchProtocol.resolveRelativeVehicle(fleet, "unknown_id", 1).id());
        assertNull(WatchProtocol.resolveRelativeVehicle(Collections.<WatchProtocol.VehicleOption>emptyList(), "veh_1", 1));
    }

    @Test
    public void horizontalDragsCancelTitleClicksButLeaveEdgeBackAndVerticalScrollAlone() {
        assertTrue(WatchProtocol.isHomeHorizontalDrag(220, -85, 4, 36, 20));
        assertTrue(WatchProtocol.isHomeHorizontalDrag(100, 85, 4, 36, 20));
        assertFalse(WatchProtocol.isHomeHorizontalDrag(24, 85, 4, 36, 20));
        assertFalse(WatchProtocol.isHomeHorizontalDrag(220, -5, 2, 36, 20));
        assertFalse(WatchProtocol.isHomeHorizontalDrag(220, -40, 90, 36, 20));
    }

    @Test
    public void routesSinglePageVerticalSwipeWithStrictHoldAndBusyGates() {
        // 35% hold lock gate & busy / overlay gates block accidental cross-car gestures
        assertEquals(0, WatchProtocol.holdProgressPercent(0));
        assertEquals(15, WatchProtocol.holdProgressPercent(1500));
        assertEquals(34, WatchProtocol.holdProgressPercent(3400));
        assertEquals(35, WatchProtocol.holdProgressPercent(3500));
        assertEquals(100, WatchProtocol.holdProgressPercent(10_000));

        assertEquals(WatchProtocol.HomeGestureAction.NONE,
                WatchProtocol.resolveSinglePageVerticalSwipe(true, false, false, false, false, false, false, false, 35, true, -80f));
        assertEquals(WatchProtocol.HomeGestureAction.NONE,
                WatchProtocol.resolveSinglePageVerticalSwipe(false, false, false, false, false, false, false, false, 0, true, -80f));
        assertEquals(WatchProtocol.HomeGestureAction.NONE,
                WatchProtocol.resolveSinglePageVerticalSwipe(true, false, true, false, false, false, false, false, 0, true, -80f));
        assertEquals(WatchProtocol.HomeGestureAction.NONE,
                WatchProtocol.resolveSinglePageVerticalSwipe(true, false, false, true, false, false, false, false, 0, true, -80f));
        assertEquals(WatchProtocol.HomeGestureAction.NONE,
                WatchProtocol.resolveSinglePageVerticalSwipe(true, false, false, false, true, false, false, false, 0, true, -80f));
        assertEquals(WatchProtocol.HomeGestureAction.NONE,
                WatchProtocol.resolveSinglePageVerticalSwipe(true, false, false, false, false, true, false, false, 0, true, -80f));
        assertEquals(WatchProtocol.HomeGestureAction.NONE,
                WatchProtocol.resolveSinglePageVerticalSwipe(true, false, false, false, false, false, true, false, 0, true, -80f));
        assertEquals(WatchProtocol.HomeGestureAction.NONE,
                WatchProtocol.resolveSinglePageVerticalSwipe(true, false, false, false, false, false, false, true, 0, true, -80f));

        // Single-page vertical swipe: blocked on two-page shell, opens next (+1) on up-swipe and prev (-1) on down-swipe
        assertEquals(WatchProtocol.HomeGestureAction.NONE,
                WatchProtocol.resolveSinglePageVerticalSwipe(true, true, false, false, false, false, false, false, 0, true, -80f));
        assertEquals(WatchProtocol.HomeGestureAction.NONE,
                WatchProtocol.resolveSinglePageVerticalSwipe(true, false, false, false, false, false, false, false, 0, false, -80f));
        assertEquals(WatchProtocol.HomeGestureAction.OPEN_VEHICLE_PICKER_NEXT,
                WatchProtocol.resolveSinglePageVerticalSwipe(true, false, false, false, false, false, false, false, 20, true, -80f));
        assertEquals(WatchProtocol.HomeGestureAction.OPEN_VEHICLE_PICKER_PREV,
                WatchProtocol.resolveSinglePageVerticalSwipe(true, false, false, false, false, false, false, false, 0, true, 80f));
        assertEquals(WatchProtocol.HomeGestureAction.NONE,
                WatchProtocol.resolveSinglePageVerticalSwipe(true, false, false, false, false, false, false, false, 35, true, -80f));

        // Back interception keeps right-swipe closing Quick Garage Drawer without exiting app on Page 0 / Single-Page
        assertFalse(WatchProtocol.shouldInterceptBack(false, false, false, true, 0));
        assertTrue(WatchProtocol.shouldInterceptBack(false, true, false, true, 0));
        assertTrue(WatchProtocol.shouldInterceptBack(false, true, false, false, 0));

        // Left-edge right-swipe exits on Page 0 / Single-Page, navigates back on Page 1, and ignores non-edge or diagonal drags
        assertEquals(WatchProtocol.EdgeRightSwipeOutcome.NONE,
                WatchProtocol.resolveHomeEdgeRightSwipe(false, 240f, -128f, 4f, 36, 72));
        assertEquals(WatchProtocol.EdgeRightSwipeOutcome.EXIT_ACTIVITY,
                WatchProtocol.resolveHomeEdgeRightSwipe(false, 24f, 96f, 18f, 36, 72));
        assertEquals(WatchProtocol.EdgeRightSwipeOutcome.NAVIGATE_BACK,
                WatchProtocol.resolveHomeEdgeRightSwipe(true, 24f, 96f, 18f, 36, 72));
        assertEquals(WatchProtocol.EdgeRightSwipeOutcome.NONE,
                WatchProtocol.resolveHomeEdgeRightSwipe(false, 48f, 96f, 18f, 36, 72));
        assertEquals(WatchProtocol.EdgeRightSwipeOutcome.NONE,
                WatchProtocol.resolveHomeEdgeRightSwipe(false, 20f, 60f, 10f, 36, 72));
        assertEquals(WatchProtocol.EdgeRightSwipeOutcome.NONE,
                WatchProtocol.resolveHomeEdgeRightSwipe(false, 20f, 90f, 60f, 36, 72));
    }
}
