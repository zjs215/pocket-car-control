package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class BandMessageContractTest {
    private static JSONObject loadFixtures() throws Exception {
        for (Path candidate : List.of(
                Paths.get("..", "..", "protocol", "band-message-v1-fixtures.json"),
                Paths.get("..", "protocol", "band-message-v1-fixtures.json"),
                Paths.get("protocol", "band-message-v1-fixtures.json"))) {
            if (Files.isRegularFile(candidate)) {
                return new JSONObject(new String(Files.readAllBytes(candidate), StandardCharsets.UTF_8));
            }
        }
        throw new IllegalStateException("Missing protocol/band-message-v1-fixtures.json");
    }

    @Test public void actionCatalogAndPrepareDirectionsMatchSharedFiveEndContract() throws Exception {
        JSONObject fixtures = loadFixtures();
        JSONObject meta = fixtures.getJSONObject("meta");
        assertEquals(1, meta.getInt("protocolVersion"));
        assertEquals(BandMessage.MAX_BYTES, meta.getInt("maxFrameBytes"));

        JSONArray contractActions = fixtures.getJSONArray("actions");
        assertEquals(CarAction.values().length, contractActions.length());

        Set<String> seenIds = new HashSet<>();
        for (int i = 0; i < contractActions.length(); i++) {
            JSONObject entry = contractActions.getJSONObject(i);
            String actionId = entry.getString("id");
            assertTrue("Duplicate action id: " + actionId, seenIds.add(actionId));
            CarAction carAction = CarAction.fromId(actionId);
            assertNotNull("Phone CarAction missing contract action: " + actionId, carAction);

            JSONArray allowedArray = entry.getJSONArray("prepareDirections");
            List<String> allowed = new ArrayList<>();
            for (int j = 0; j < allowedArray.length(); j++) {
                allowed.add(allowedArray.getString(j));
            }

            for (ControlDirection dir : ControlDirection.values()) {
                JSONObject req = new JSONObject()
                        .put("v", 1)
                        .put("id", "contract_prep_" + i)
                        .put("type", "prepare")
                        .put("action", actionId)
                        .put("controlDirection", dir.id);
                BandMessage decoded = BandMessage.decode(req.toString().getBytes(StandardCharsets.UTF_8));
                if (allowed.contains(dir.id)) {
                    assertNotNull("Expected " + actionId + " to accept direction " + dir.id, decoded);
                    assertEquals(dir, decoded.direction());
                } else {
                    assertNull("Expected " + actionId + " to reject direction " + dir.id, decoded);
                }
            }
        }
    }

    @Test public void decodesValidWatchRequestsAndRejectsInvalidContractSamples() throws Exception {
        JSONObject fixtures = loadFixtures();
        JSONObject requests = fixtures.getJSONObject("watchRequests");

        BandMessage hello = decodeJson(requests.getJSONObject("hello"));
        assertNotNull(hello);
        assertEquals("hello", hello.type());
        assertEquals("0.7.7", hello.bandApp());
        assertFalse(hello.lite());

        BandMessage helloLite = decodeJson(requests.getJSONObject("helloLite"));
        assertNotNull(helloLite);
        assertTrue(helloLite.lite());

        BandMessage status = decodeJson(requests.getJSONObject("status"));
        assertNotNull(status);
        assertEquals(Boolean.TRUE, status.themeDay());
        assertEquals(new BandDisplay(true, 1), status.bandDisplay());

        BandMessage refresh = decodeJson(requests.getJSONObject("refresh"));
        assertNotNull(refresh);
        assertEquals("refresh", refresh.type());

        BandMessage prepLock = decodeJson(requests.getJSONObject("prepareLockUnlock"));
        assertNotNull(prepLock);
        assertEquals(CarAction.LOCK, prepLock.action());
        assertEquals(ControlDirection.UNLOCK, prepLock.direction());
        assertEquals("GALAXY", prepLock.brand());

        BandMessage prepClimate = decodeJson(requests.getJSONObject("prepareClimateOpen"));
        assertNotNull(prepClimate);
        assertEquals(CarAction.CLIMATE, prepClimate.action());
        assertEquals(ControlDirection.OPEN, prepClimate.direction());
        assertEquals("ZEEKR", prepClimate.brand());

        BandMessage prepTap = decodeJson(requests.getJSONObject("prepareStatelessTap"));
        assertNotNull(prepTap);
        assertEquals(CarAction.FIND, prepTap.action());
        assertNull(prepTap.direction());

        BandMessage exec = decodeJson(requests.getJSONObject("executeCompact"));
        assertNotNull(exec);
        assertEquals(CarAction.LOCK, exec.action());
        assertEquals(36, exec.token().length());
        assertTrue(exec.compactAck());

        BandMessage cancel = decodeJson(requests.getJSONObject("cancel"));
        assertNotNull(cancel);
        assertEquals("cancel", cancel.type());
        assertEquals(exec.token(), cancel.token());

        BandMessage openPhone = decodeJson(requests.getJSONObject("openPhone"));
        assertNotNull(openPhone);
        assertEquals("open_phone", openPhone.type());

        BandMessage switchVeh = decodeJson(requests.getJSONObject("switchVehicle"));
        assertNotNull(switchVeh);
        assertEquals("switch_vehicle", switchVeh.type());
        assertEquals("veh_ninebot01", switchVeh.vehicleId());

        BandMessage confirmSw = decodeJson(requests.getJSONObject("confirmVehicleSwitch"));
        assertNotNull(confirmSw);
        assertEquals("confirm_vehicle_switch", confirmSw.type());
        assertEquals("veh_byd_twin2", confirmSw.vehicleId());

        JSONArray invalidCases = requests.getJSONArray("invalid");
        for (int i = 0; i < invalidCases.length(); i++) {
            JSONObject invalid = invalidCases.getJSONObject(i);
            assertNull("Expected null for invalid case: " + invalid.getString("name"),
                    decodeJson(invalid.getJSONObject("payload")));
        }
    }

    @Test public void outboundPhoneContractMessagesFitWireBudgetWithoutDroppingFields() throws Exception {
        JSONObject fixtures = loadFixtures();
        JSONObject phone = fixtures.getJSONObject("phoneMessages");

        for (String key : List.of("helloReply", "prepareConfirmReply",
                "executeAckDispatched", "brandSwitchConfigPush")) {
            JSONObject payload = phone.getJSONObject(key);
            assertTrue(key + " exceeds MAX_BYTES",
                    payload.toString().getBytes(StandardCharsets.UTF_8).length <= BandMessage.MAX_BYTES);
        }

        for (String stateKey : List.of("statusReadyHybrid", "statusReadyDialPct", "statusMultiVehicleMixed")) {
            JSONObject payload = phone.getJSONObject(stateKey).getJSONObject("payload");
            String encoded = BandMessage.encodeReply(payload.getString("id"),
                    () -> new JSONObject(payload.toString()),
                    err -> fail(err.toString())).text();
            assertTrue(encoded.getBytes(StandardCharsets.UTF_8).length <= BandMessage.MAX_BYTES);
            JSONObject roundTripped = new JSONObject(encoded);
            assertEquals(payload.getString("vehicleName"), roundTripped.getString("vehicleName"));
            assertEquals(payload.getJSONArray("mapped").toString(), roundTripped.getJSONArray("mapped").toString());
        }
    }

    private static BandMessage decodeJson(JSONObject obj) throws Exception {
        return BandMessage.decode(obj.toString().getBytes(StandardCharsets.UTF_8));
    }
}
