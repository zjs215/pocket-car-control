package com.otrong.carcontrol.watch;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class WatchProtocolContractTest {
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

    @Test public void recognizesAllContractActionsAndDefaultWearLabels() throws Exception {
        JSONObject fixtures = loadFixtures();
        JSONObject meta = fixtures.getJSONObject("meta");
        assertEquals(WatchProtocol.PROTOCOL, meta.getInt("protocolVersion"));
        assertEquals(WatchProtocol.MIN_PHONE_APP, meta.getString("minPhoneApp"));

        JSONArray actions = fixtures.getJSONArray("actions");
        JSONArray wireIds = new JSONArray();
        List<String> expectedIds = new ArrayList<>();
        for (int i = 0; i < actions.length(); i++) {
            JSONObject item = actions.getJSONObject(i);
            String id = item.getString("id");
            wireIds.put(id);
            expectedIds.add(id);
            assertEquals("Label mismatch for " + id,
                    item.getString("wearLabel"), WatchProtocol.controlLabel(id, null));
        }
        assertEquals(expectedIds, WatchProtocol.knownActions(wireIds));
    }

    @Test public void rendersSharedPhoneStateAndConfigMessagesConsistently() throws Exception {
        JSONObject fixtures = loadFixtures();
        JSONObject phone = fixtures.getJSONObject("phoneMessages");

        JSONObject helloReply = phone.getJSONObject("helloReply");
        assertEquals("", WatchProtocol.compatibilityMessage(helloReply, "0.7.7"));
        assertEquals("", WatchProtocol.compatibilityMessage(helloReply, "1.0.0"));

        JSONObject hybridCase = phone.getJSONObject("statusReadyHybrid");
        JSONObject hybrid = hybridCase.getJSONObject("payload");
        JSONObject hybridExpected = hybridCase.getJSONObject("expected");
        JSONObject hybridVehicle = hybrid.getJSONObject("vehicle");

        String hybridHero = WatchProtocol.heroDisplay(hybridVehicle, null);
        assertEquals(hybridExpected.getString("heroValue"), WatchProtocol.heroNumber(hybridHero));
        assertEquals(" " + hybridExpected.getString("heroUnit"), WatchProtocol.heroUnit(hybridHero));
        WatchProtocol.EnergyBreakdown breakdown = WatchProtocol.energyBreakdown(hybridVehicle, null);
        assertEquals(hybridExpected.getString("electricKm") + " km", breakdown.electric());
        assertEquals(hybridExpected.getString("fuelKm") + " km", breakdown.fuel());

        Map<String, String> hybridDirs = WatchProtocol.readControlDirections(
                hybrid.getJSONObject("controlDirections"), hybrid.getString("lockState"));
        List<String> hybridLabels = renderSlotLabels(hybrid, hybridDirs);
        assertEquals(jsonStringList(hybridExpected.getJSONArray("slotLabels")), hybridLabels);

        JSONObject dialCase = phone.getJSONObject("statusReadyDialPct");
        JSONObject dialMsg = dialCase.getJSONObject("payload");
        JSONObject dialExpected = dialCase.getJSONObject("expected");
        JSONObject dial = dialMsg.getJSONObject("dial");
        JSONObject dialVehicle = dialMsg.getJSONObject("vehicle");

        assertEquals(5, WatchProtocol.homeActions(dialMsg.getString("brand"), dial));
        assertFalse(WatchProtocol.dialShowsBars(dial));
        assertFalse(WatchProtocol.dialShowsTitle(dial));
        assertTrue(WatchProtocol.dialMinimalMeta(dial));
        assertEquals(1.14f, WatchProtocol.textScaleFactor(dial), 0.001f);

        String pctHero = WatchProtocol.heroDisplay(dialVehicle, dial);
        assertEquals("91%", pctHero);
        assertEquals("", WatchProtocol.heroUnit(pctHero));
        assertFalse(WatchProtocol.isAlertMotion(dialVehicle.getString("motion")));

        Set<String> tapSet = WatchProtocol.readTapActions(dialMsg.optJSONArray("tapActions"));
        assertFalse(WatchProtocol.needsDirection("sentry", true, tapSet));
        Map<String, String> dialDirs = WatchProtocol.readControlDirections(
                dialMsg.getJSONObject("controlDirections"), dialMsg.getString("lockState"));
        List<String> dialLabels = renderSlotLabels(dialMsg, dialDirs);
        assertEquals(jsonStringList(dialExpected.getJSONArray("slotLabels")), dialLabels);

        assertTrue(WatchProtocol.isExecuteAck(phone.getJSONObject("executeAckDispatched")));
        JSONObject configPush = phone.getJSONObject("brandSwitchConfigPush");
        assertTrue(WatchProtocol.isConfigPush(configPush));
        assertTrue(WatchProtocol.isBrandSwitchPush(configPush, "ZEEKR"));

        JSONObject openPhoneFixture = fixtures.getJSONObject("watchRequests").getJSONObject("openPhone");
        JSONObject builtOpenPhone = WatchProtocol.buildRequest(
                openPhoneFixture.getString("id"), WatchProtocol.OPEN_PHONE_FEATURE, null, null, null, "0.8.2");
        assertEquals(openPhoneFixture.getInt("v"), builtOpenPhone.getInt("v"));
        assertEquals(openPhoneFixture.getString("type"), builtOpenPhone.getString("type"));
        assertTrue(jsonStringList(helloReply.getJSONArray("features")).contains(WatchProtocol.OPEN_PHONE_FEATURE));
    }

    private static List<String> renderSlotLabels(JSONObject payload, Map<String, String> dirs) throws Exception {
        JSONArray mapped = payload.getJSONArray("mapped");
        JSONObject labels = payload.optJSONObject("controlLabels");
        JSONObject states = payload.optJSONObject("controlStates");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < mapped.length(); i++) {
            String action = mapped.getString(i);
            out.add(WatchProtocol.displayControlLabel(labels, states, action, dirs.get(action)));
        }
        return out;
    }

    private static List<String> jsonStringList(JSONArray array) throws Exception {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            out.add(array.getString(i));
        }
        return out;
    }
}
