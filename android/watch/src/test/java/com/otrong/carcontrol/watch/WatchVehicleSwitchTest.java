package com.otrong.carcontrol.watch;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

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
}
