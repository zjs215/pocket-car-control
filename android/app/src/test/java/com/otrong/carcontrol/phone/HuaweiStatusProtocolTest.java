package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class HuaweiStatusProtocolTest {
    private static final String VERSION = "test-huawei-preview";
    private static final VehicleStatus VEHICLE = new VehicleStatus(480, 85, 395, 65, 53, "parked", 200L, "time");

    @Test public void advertisesOnlyPreviewAndRefresh() throws Exception {
        List<String> responses = new ArrayList<>();
        HuaweiStatusProtocol.serve(bytes(request("hello")), VERSION, () -> {
            throw new AssertionError("Hello does not read the widget");
        }, refresh -> fail("Hello does not refresh the widget"), responses::add);
        JSONObject reply = new JSONObject(responses.get(0));
        assertEquals("hello-reply", reply.getString("type"));
        assertEquals(VERSION, reply.getString("phoneApp"));
        assertEquals("[\"watch_status_preview\",\"refresh\"]", reply.getJSONArray("features").toString());
    }

    @Test public void readsMinimalVehicleFieldsAndReturnsFreshRefreshResult() throws Exception {
        List<String> responses = new ArrayList<>();
        AtomicInteger refreshes = new AtomicInteger();
        HuaweiStatusProtocol.serve(bytes(request("status")), VERSION,
                () -> new HuaweiStatusProtocol.Snapshot(VEHICLE, true, "unlocked"),
                callback -> fail("Status does not refresh"), responses::add);
        JSONObject cached = new JSONObject(responses.get(0));
        assertEquals("live", cached.getString("mode"));
        assertTrue(cached.getBoolean("vehicleCached"));
        assertFalse(cached.has("lockState"));
        assertFalse(cached.getJSONObject("vehicle").has("motion"));
        assertFalse(cached.has("available"));

        HuaweiStatusProtocol.serve(bytes(request("refresh")), VERSION,
                () -> new HuaweiStatusProtocol.Snapshot(VEHICLE, false, "locked"),
                callback -> {
                    refreshes.incrementAndGet();
                    callback.accept("refreshed", "已刷新");
                }, responses::add);
        JSONObject fresh = new JSONObject(responses.get(1));
        assertEquals(1, refreshes.get());
        assertEquals("refreshed", fresh.getString("status"));
        assertEquals("wat_123", fresh.getString("id"));
        assertEquals("locked", fresh.getString("lockState"));
        assertEquals(480, fresh.getJSONObject("vehicle").getInt("totalKm"));
        assertEquals(200L, fresh.getJSONObject("vehicle").getLong("updatedAt"));
    }

    @Test public void rejectsControlsAssetsAndMalformedRequestsBeforeAnyWidgetAccess() {
        String controls = ",\"action\":\"lock\",\"token\":\"00000000-0000-0000-0000-000000000000\"}";
        for (String type : List.of("prepare", "execute", "cancel", "car_image", "control_icon", "theme_asset")) {
            reject(request(type));
            reject(request(type).replace("}", controls));
        }
        reject(request("refresh").replace("}", controls));
        reject(request("status") + "unexpected");
        reject("{");
        reject(request("status").replace("\"v\":1", "\"v\":\"1\""));
        reject(request("status").replace("wat_123", "id"));
        reject(request("status") + " ".repeat(HuaweiStatusProtocol.MAX_BYTES));
    }

    private static void reject(String request) {
        HuaweiStatusProtocol.serve(bytes(request), VERSION, () -> {
            throw new AssertionError("Rejected request read the widget");
        }, ignored -> fail("Rejected request refreshed the widget"),
                ignored -> fail("Rejected request produced a response"));
    }

    private static String request(String type) {
        return "{\"v\":1,\"id\":\"wat_123\",\"type\":\"" + type + "\"}";
    }

    private static byte[] bytes(String request) {
        return request.getBytes(StandardCharsets.UTF_8);
    }
}
