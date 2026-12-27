package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Set;

import static org.junit.Assert.*;

public final class VehicleFleetSnapshotTest {
    @Test public void wearReplyReadsEachEnvelopeOnceAndSwitchGetsANewSnapshot() throws Exception {
        var data = new HashMap<String, String>();
        var order = new JSONArray();
        int[] reads = new int[2];
        for (int i = 0; i < 6; i++) {
            String id = "veh_test" + i;
            var v = new VehicleProfile(id, "GALAXY", VehicleType.CAR, "Car " + i, 100 + i,
                    false, "", 0, "", null, i == 0, false, i != 1, 1, 1);
            data.put(VehicleProfileStore.profileKey(id), new JSONObject().put("meta", v.toJson()).toString());
            order.put(id);
        }
        data.put(VehicleProfileStore.ORDER_KEY, order.toString());
        data.put(VehicleProfileStore.ACTIVE_VEHICLE_KEY, "veh_test5");
        data.put("wear.lastVehicle.v1.GALAXY.100", "{'vehicle':{'totalKm':310,'updatedAt':1}}");
        var prefs = (SharedPreferences) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (o, m, args) -> {
                    if (m.getName().equals("getAll")) {
                        reads[0]++;
                        return new HashMap<>(data);
                    }
                    if (m.getName().equals("getString")) {
                        String key = (String) args[0];
                        if (VehicleProfileStore.isVehicleRecordKey(key)) reads[1]++;
                        return data.getOrDefault(key, (String) args[1]);
                    }
                    throw new AssertionError(m.getName());
                });
        var store = new VehicleProfileStore(prefs);
        var fleet = store.fleet();
        var eval = store.evaluateActiveAntiCrossover(fleet, fleet.active, null, "", "", Set.of(), false);
        var wire = WearVehicleSwitchProtocol.buildWireVehiclesArray(fleet.vehicles, fleet.activeId(),
                VehicleStatus.EMPTY, eval, id -> store.readCachedVehicleStatus(fleet, id),
                v -> store.describeVehicleProtection(fleet, v, null, false, null));
        assertNotNull(wire);
        assertEquals(5, wire.length());
        assertFalse(wire.toString().contains("veh_test1"));
        assertTrue(fleet.hasTwin(fleet.active));
        assertFalse(eval.allowCacheWrite());
        assertEquals(Integer.valueOf(310), store.readCachedVehicleStatus(fleet, "veh_test0").totalKm());
        assertEquals(VehicleStatus.EMPTY, store.readCachedVehicleStatus(fleet, "veh_test5"));
        assertArrayEquals(new int[]{1, 6}, reads);
        data.put(VehicleProfileStore.ACTIVE_VEHICLE_KEY, "veh_test1");
        var next = store.fleet();
        assertEquals("veh_test1", next.activeId());
        assertEquals("veh_test5", fleet.activeId());
        assertArrayEquals(new int[]{2, 12}, reads);
    }
}
