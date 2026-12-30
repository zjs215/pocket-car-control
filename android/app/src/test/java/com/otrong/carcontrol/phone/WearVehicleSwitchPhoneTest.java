package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class WearVehicleSwitchPhoneTest {
    @Test public void controlTargetSurvivesDecodingAndMustStillMatchAfterRefresh() throws Exception {
        for (String type : List.of("prepare", "execute")) {
            var input = new JSONObject().put("v", 1).put("id", "test_001").put("type", type)
                    .put("action", "lock").put("brand", "GALAXY").put("token", "a".repeat(36));
            var legacy = BandMessage.decode(input.toString().getBytes(StandardCharsets.UTF_8));
            assertTrue(WearVehicleSwitchProtocol.matchesControlTarget(legacy.vehicleId(), "veh_a", 1));
            assertFalse(WearVehicleSwitchProtocol.matchesControlTarget(legacy.vehicleId(), "veh_a", 2));
            input.put("vehicleId", "veh_a");
            var scoped = BandMessage.decode(input.toString().getBytes(StandardCharsets.UTF_8));
            assertEquals("veh_a", scoped.vehicleId());
            assertTrue(WearVehicleSwitchProtocol.matchesControlTarget(scoped.vehicleId(), "veh_a", 2));
            assertFalse(WearVehicleSwitchProtocol.matchesControlTarget(scoped.vehicleId(), "veh_b", 2));
            assertFalse(WearVehicleSwitchProtocol.matchesControlTarget(scoped.vehicleId(), "", 0));
            for (Object invalid : List.of(123, "", "bad/target", JSONObject.NULL)) {
                input.put("vehicleId", invalid);
                assertNull(BandMessage.decode(input.toString().getBytes(StandardCharsets.UTF_8)));
            }
        }
    }


    @Test
    public void singleVehicleOmitsVehiclesArrayAndMultiVehicleBuildsCompactMixedSummary() throws Exception {
        VehicleProfile car = new VehicleProfile(
                "veh_galaxy", "GALAXY", VehicleType.CAR, "银河星耀8旗舰超长昵称",
                101, true, "", -1, "", VehicleIdentityAnchor.EMPTY, true, false, true, 1000L, 1000L);
        VehicleStatus carLive = new VehicleStatus(1308, 118, 1190, 62, 85, "已驻车", 5000L, "10:20");

        // Single vehicle: zero wire overhead
        assertNull(WearVehicleSwitchProtocol.buildWireVehiclesArray(
                List.of(car), "veh_galaxy", carLive, null, id -> VehicleStatus.EMPTY, null));

        VehicleProfile scooter = new VehicleProfile(
                "veh_ninebot01", "NINEBOT", VehicleType.TWO_WHEEL, "九号 F90M",
                102, true, "", 1, "sha", VehicleIdentityAnchor.EMPTY, false, false, true, 2000L, 2000L);
        VehicleStatus scooterCached = new VehicleStatus(null, 68, 999, 84, 50, "已设防", 4000L, "09:15");

        VehicleProfile hiddenFamilyCar = new VehicleProfile(
                "veh_byd_hidden", "BYD", VehicleType.CAR, "家人代步车",
                103, true, "", 2, "sha2", VehicleIdentityAnchor.EMPTY, false, false, false, 3000L, 3000L);

        JSONArray arr = WearVehicleSwitchProtocol.buildWireVehiclesArray(
                List.of(car, scooter, hiddenFamilyCar),
                "veh_galaxy",
                carLive,
                new VehicleIdentityAnchor.Evaluation(
                        VehicleIdentityAnchor.Tier.INDEPENDENT_WIDGET,
                        VehicleIdentityAnchor.VerdictKind.ALLOW,
                        true,
                        true,
                        ""),
                id -> "veh_ninebot01".equals(id) ? scooterCached : VehicleStatus.EMPTY,
                v -> null);
        assertNotNull(arr);
        assertEquals(2, arr.length());

        JSONObject first = arr.getJSONObject(0);
        assertEquals("veh_galaxy", first.getString("id"));
        assertEquals("银河星耀8旗舰超", first.getString("name")); // truncated to 8 code points
        assertEquals("car", first.getString("type"));
        assertEquals("GALAXY", first.getString("brand"));
        assertEquals("1308 km", first.getString("metric"));
        assertFalse(first.has("guard"));

        JSONObject second = arr.getJSONObject(1);
        assertEquals("veh_ninebot01", second.getString("id"));
        assertEquals("九号 F90M", second.getString("name"));
        assertEquals("two_wheel", second.getString("type"));
        assertEquals("68 km", second.getString("metric")); // two-wheel ignores fuel

        // If non-active vehicles are all wearVisible=false, falls back to null (single visible car)
        assertNull(WearVehicleSwitchProtocol.buildWireVehiclesArray(
                List.of(car, hiddenFamilyCar),
                "veh_galaxy",
                carLive,
                null,
                id -> VehicleStatus.EMPTY,
                null));

        // If the currently active vehicle itself had wearVisible=false, it still remains visible
        JSONArray activeHiddenStillShown = WearVehicleSwitchProtocol.buildWireVehiclesArray(
                List.of(car, hiddenFamilyCar),
                "veh_byd_hidden",
                VehicleStatus.EMPTY,
                null,
                id -> "veh_galaxy".equals(id) ? carLive : VehicleStatus.EMPTY,
                null);
        assertNotNull(activeHiddenStillShown);
        assertEquals(2, activeHiddenStillShown.length());
    }

    @Test
    public void bandMessageDecodesSwitchRequestsConfigPushVehicleIdAndTrimsWithin2048Budget() throws Exception {
        JSONObject validSwitch = new JSONObject()
                .put("v", 1)
                .put("id", "sw_req_01")
                .put("type", "switch_vehicle")
                .put("vehicleId", "veh_8f3a1c2d");
        BandMessage decoded = BandMessage.decode(validSwitch.toString().getBytes(StandardCharsets.UTF_8));
        assertNotNull(decoded);
        assertEquals("switch_vehicle", decoded.type());
        assertEquals("veh_8f3a1c2d", decoded.vehicleId());

        for (String badId : List.of("", "ab", "../veh_1", "veh with space", "x".repeat(60))) {
            JSONObject invalid = new JSONObject()
                    .put("v", 1)
                    .put("id", "sw_bad_01")
                    .put("type", "switch_vehicle")
                    .put("vehicleId", badId);
            assertNull("Expected rejection for bad vehicleId: " + badId,
                    BandMessage.decode(invalid.toString().getBytes(StandardCharsets.UTF_8)));
        }

        JSONObject cfg = new JSONObject(new WearConfig(
                "long_press", true, new JSONObject().put("rev", 4),
                "BYD", "比亚迪", null, null, "veh_byd_02", "")
                .encode(WearConfig.Target.WATCH).text());
        assertEquals("BYD", cfg.getString("brand"));
        assertEquals("veh_byd_02", cfg.getString("vehicleId"));

        // Verify progressive 2048-byte trimming preserves core vehicle state and active vehicle entry
        JSONArray sixCars = new JSONArray();
        for (int i = 1; i <= 6; i++) {
            sixCars.put(new JSONObject()
                    .put("id", "veh_item_0" + i)
                    .put("name", "测试爱车名称0" + i)
                    .put("type", i % 2 == 0 ? "two_wheel" : "car")
                    .put("brand", "GALAXY")
                    .put("metric", (500 + i) + " km")
                    .put("guard", i == 6 ? "tier3_confirm" : ""));
        }
        JSONObject reply = BandMessage.reply("st_budget_1", "ready", "")
                .put("vehicleId", "veh_item_06")
                .put("vehicles", sixCars);
        int baseBytes = reply.toString().getBytes(StandardCharsets.UTF_8).length;
        int overPad = (BandMessage.MAX_BYTES - baseBytes) + 45;
        reply.put("message", "x".repeat(Math.max(1, overPad)));
        assertTrue(reply.toString().getBytes(StandardCharsets.UTF_8).length > BandMessage.MAX_BYTES);

        String encoded = BandMessage.encodeReply("st_budget_1", () -> reply, err -> fail(err.toString())).text();
        assertTrue(encoded.getBytes(StandardCharsets.UTF_8).length <= BandMessage.MAX_BYTES);
        JSONObject wire = new JSONObject(encoded);
        JSONArray wireVehicles = wire.getJSONArray("vehicles");
        assertEquals(6, wireVehicles.length());
        assertFalse("Inactive vehicle secondary metric stripped first to fit budget",
                wireVehicles.getJSONObject(0).has("metric"));
        assertEquals("506 km", wireVehicles.getJSONObject(5).getString("metric"));

        // BlueOS BLE compaction strips brand tags inside vehicles[]
        JSONObject bleState = new JSONObject().put("type", "reply").put("status", "ready")
                .put("vehicles", new JSONArray().put(new JSONObject()
                        .put("id", "veh_1").put("name", "星耀8").put("type", "car").put("brand", "GALAXY").put("metric", "600 km")));
        GarageApp.applyBlueOsStateFields(bleState, null, new JSONObject().put("twoPage", true));
        assertFalse(bleState.getJSONArray("vehicles").getJSONObject(0).has("brand"));
        assertEquals("600 km", bleState.getJSONArray("vehicles").getJSONObject(0).getString("metric"));

        JSONObject bleHello = GarageApp.applyBlueOsHelloFields(
                BandMessage.helloReply("h_ble", "0.10.2"), null, new JSONObject(), true);
        boolean hasSwitchFeature = false;
        JSONArray bleFeatures = bleHello.getJSONArray("features");
        for (int i = 0; i < bleFeatures.length(); i++) {
            if ("switch_vehicle".equals(bleFeatures.getString(i))) hasSwitchFeature = true;
        }
        assertTrue(hasSwitchFeature);
    }

    @Test
    public void manualSwitchCooldownPreventsBleProximityAutoHijackUnlessCarAudioConnects() {
        SharedPreferences prefs = inMemoryPrefs();
        VehicleProfileStore store = new VehicleProfileStore(prefs);
        VehicleProfile car = store.createVehicle(BrandConfig.GALAXY, "银河星耀8", 201, true, 1000L);
        VehicleProfile scooter = store.createVehicle(BrandConfig.ZEEKR, "小电驴", 202, false, 2000L);

        // User manually switches to scooter on watch at t = 10_000
        store.recordManualVehicleSwitch(scooter.vehicleId(), 10_000L);

        // 30 seconds later, nearby car BLE broadcast tries to auto-switch back -> BLOCKED
        assertFalse(store.canAutoSwitchActiveVehicle(car.vehicleId(), 40_000L, false));
        // Auto-switch to the manually selected scooter itself remains allowed
        assertTrue(store.canAutoSwitchActiveVehicle(scooter.vehicleId(), 40_000L, false));
        // If the user actually starts the car and classic car Bluetooth audio connects -> ALLOWED immediately
        assertTrue(store.canAutoSwitchActiveVehicle(car.vehicleId(), 40_000L, true));
        // After 5 minutes cooldown expires -> normal BLE proximity auto-switch resumes
        assertTrue(store.canAutoSwitchActiveVehicle(
                car.vehicleId(), 10_000L + WearVehicleSwitchProtocol.MANUAL_SWITCH_COOLDOWN_MS + 1L, false));

        // Primary lock still overrides everything even when carAudioConnected=true or cooldown expired
        store.setPrimaryLocked(scooter.vehicleId(), true, 50_000L);
        assertFalse(store.canAutoSwitchActiveVehicle(car.vehicleId(), 900_000L, true));

        // Per-vehicle wearVisible flag persists cleanly
        store.setVehicleWearVisible(car.vehicleId(), false, 60_000L);
        assertFalse(store.getVehicle(car.vehicleId()).wearVisible());
        store.setVehicleWearVisible(car.vehicleId(), true, 61_000L);
        assertTrue(store.getVehicle(car.vehicleId()).wearVisible());
    }

    @Test
    public void antiCrossoverGuardTokensMapTier2AndTier3Cleanly() {
        VehicleIdentityAnchor.Evaluation tier2 = new VehicleIdentityAnchor.Evaluation(
                VehicleIdentityAnchor.Tier.GLOBAL_FOLLOWER_DISTINCT,
                VehicleIdentityAnchor.VerdictKind.FREEZE_MISMATCHED_VEHICLE,
                false, false, "官方 App 当前停留在另一辆车");
        assertEquals("tier2_fused", WearVehicleSwitchProtocol.guardToken(tier2));

        VehicleIdentityAnchor.Evaluation tier3 = new VehicleIdentityAnchor.Evaluation(
                VehicleIdentityAnchor.Tier.GLOBAL_FOLLOWER_IDENTICAL,
                VehicleIdentityAnchor.VerdictKind.REQUIRE_SWITCH_CONFIRMATION,
                false, false, "确认已在官方 App 切换至该车");
        assertEquals("tier3_confirm", WearVehicleSwitchProtocol.guardToken(tier3));

        VehicleIdentityAnchor.Evaluation ok = new VehicleIdentityAnchor.Evaluation(
                VehicleIdentityAnchor.Tier.INDEPENDENT_WIDGET,
                VehicleIdentityAnchor.VerdictKind.ALLOW,
                true, true, "");
        assertEquals("", WearVehicleSwitchProtocol.guardToken(ok));
    }

    @SuppressWarnings("unchecked")
    private static SharedPreferences inMemoryPrefs() {
        Map<String, Object> data = new HashMap<>();
        SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                SharedPreferences.Editor.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "putString" -> {
                            if (args[1] == null) data.remove((String) args[0]);
                            else data.put((String) args[0], args[1]);
                            return proxy;
                        }
                        case "putBoolean", "putInt", "putLong", "putFloat" -> {
                            data.put((String) args[0], args[1]);
                            return proxy;
                        }
                        case "putStringSet" -> {
                            if (args[1] == null) data.remove((String) args[0]);
                            else data.put((String) args[0], new HashSet<>((Set<String>) args[1]));
                            return proxy;
                        }
                        case "remove" -> {
                            data.remove((String) args[0]);
                            return proxy;
                        }
                        case "clear" -> {
                            data.clear();
                            return proxy;
                        }
                        case "commit" -> {
                            return true;
                        }
                        case "apply" -> {
                            return null;
                        }
                        default -> {
                            return proxy;
                        }
                    }
                });
        return (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getAll" -> new HashMap<>(data);
                    case "getString" -> data.containsKey((String) args[0]) ? (String) data.get((String) args[0]) : (String) args[1];
                    case "getBoolean" -> data.containsKey((String) args[0]) ? (Boolean) data.get((String) args[0]) : (Boolean) args[1];
                    case "getInt" -> data.containsKey((String) args[0]) ? (Integer) data.get((String) args[0]) : (Integer) args[1];
                    case "getLong" -> data.containsKey((String) args[0]) ? (Long) data.get((String) args[0]) : (Long) args[1];
                    case "getFloat" -> data.containsKey((String) args[0]) ? (Float) data.get((String) args[0]) : (Float) args[1];
                    case "contains" -> data.containsKey((String) args[0]);
                    case "edit" -> editor;
                    default -> null;
                });
    }
}
