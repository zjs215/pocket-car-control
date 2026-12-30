package com.otrong.carcontrol.phone;

import org.junit.Test;
import org.json.JSONObject;

import static org.junit.Assert.*;

public class ParkingCardTest {
    private final ParkingCard first = new ParkingCard("B2", "C", "058", "3 号梯", 1000, 2000);

    @Test public void perVehicleEditingRejectsSwitchAndConcurrentReplacement() {
        assertTrue(ParkingCard.canEdit("a", "a", first, ParkingCard.decode(first.encode())));
        assertFalse(ParkingCard.canEdit("a", "b", first, first));
        assertFalse(ParkingCard.canEdit("a", "a", first, null));
        assertFalse(ParkingCard.canEdit("", "", null, null));
        assertNull(ParkingCard.decode("bad"));
        assertEquals("1 小时 5 分钟", first.elapsed(3901000));
    }

    @Test public void wearPayloadOnlyIncludesParkingTextAndTime() throws Exception {
        JSONObject wire = first.wire();
        assertEquals("B2 C-058", wire.getString("spot"));
        assertEquals("3 号梯", wire.getString("note"));
        assertEquals(1000, wire.getLong("at"));
        assertEquals(2000L, wire.getLong("remindAt"));
        assertEquals(4, wire.length());
        for (long invalid : new long[]{0, 999, 1000, Long.MAX_VALUE}) {
            assertFalse(new ParkingCard("B2", "", "", "", 1000, invalid).wire().has("remindAt"));
        }
        assertEquals("西门", new ParkingCard("", "", "", "西门", 1, 0).wire().getString("spot"));
    }

    @Test public void cachedTelemetryCannotHideOrResurrectAnotherParkingCard() throws Exception {
        var saved = new JSONObject().put("vehicle", new JSONObject().put("totalKm", 31)
                .put("parking", new JSONObject().put("spot", "old")));
        var reply = new JSONObject().put("vehicleId", "car_a")
                .put("vehicle", new JSONObject().put("parking", first.wire()));
        var reading = WearVehicleCache.apply(reply, saved).getJSONObject("vehicle");
        var dial = WearDialConfig.compileVehicleJson(reading, null);
        assertEquals(31, dial.getInt("totalKm"));
        assertEquals(first.spot(), dial.getJSONObject("parking").getString("spot"));
        assertEquals(first.remindAt(), dial.getJSONObject("parking").getLong("remindAt"));
        reply.put("vehicle", new JSONObject());
        assertFalse(WearVehicleCache.apply(reply, saved).getJSONObject("vehicle").has("parking"));
        assertEquals("old", saved.getJSONObject("vehicle").getJSONObject("parking").getString("spot"));
    }

    @Test public void budgetDropsCountdownBeforeDroppingTheSpot() throws Exception {
        JSONObject vehicle = new JSONObject().put("parking", new JSONObject()
                .put("spot", first.spot()).put("at", first.parkedAt()));
        JSONObject reply = new JSONObject().put("vehicle", vehicle).put("fill", "");
        int free = BandMessage.MAX_BYTES - reply.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        reply.put("fill", new String(new char[free]).replace((char) 0, 'x'));
        vehicle.put("parking", first.wire());
        JSONObject sent = new JSONObject(BandMessage.encodeReply("x", () -> reply, e -> fail(e.toString())).text());
        var card = sent.getJSONObject("vehicle").getJSONObject("parking");
        assertEquals(first.spot(), card.getString("spot"));
        assertFalse(card.has("remindAt"));
    }

    @Test public void oversizedReplyDropsParkingBeforeControlFields() throws Exception {
        JSONObject vehicle = new JSONObject();
        JSONObject reply = new JSONObject().put("vehicle", vehicle).put("vehicleId","car_01")
                .put("controlDirections", new JSONObject().put("lock", "unlock"));
        int slack = BandMessage.MAX_BYTES - reply.toString().length() - 13;
        reply.put("fill", new String(new char[slack]).replace((char) 0, 'x'));
        vehicle.put("parking", first.wire());
        String encoded = BandMessage.encodeReply("x", () -> reply, e -> fail(e.toString())).text();
        var parsed = new JSONObject(encoded);
        assertFalse(parsed.getJSONObject("vehicle").has("parking"));
        assertEquals("unlock", parsed.getJSONObject("controlDirections").getString("lock"));
    }

    @Test public void budgetPreservesDepartureWarningAndTrimsLandmarkBeforeSpot() throws Exception {
        for (boolean fitsSpot : new boolean[]{true, false}) {
            JSONObject vehicle = new JSONObject();
            JSONObject reply = new JSONObject().put("vehicle", vehicle).put("vehicleId", "car_01")
                    .put("departureGuard", "离车后车窗未关").put("fill", "");
            JSONObject spot = first.wire();
            spot.remove("note");
            if (fitsSpot) vehicle.put("parking", spot);
            int free = BandMessage.MAX_BYTES - reply.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            reply.put("fill", new String(new char[free]).replace((char) 0, 'x'));
            vehicle.put("parking", first.wire());
            JSONObject sent = new JSONObject(BandMessage.encodeReply("x", () -> reply, e -> fail(e.toString())).text());
            assertEquals("离车后车窗未关", sent.getString("departureGuard"));
            JSONObject reading = sent.getJSONObject("vehicle");
            assertEquals(fitsSpot, reading.has("parking"));
            if (fitsSpot) {
                assertEquals("B2 C-058", reading.getJSONObject("parking").getString("spot"));
                assertFalse(reading.getJSONObject("parking").has("note"));
            }
        }
    }

    @Test public void signFormatsPreserveLeadingZeroesAndDoNotGuessOneOfSeveralBays() {
        var expected = new ParkingSigns.Candidate("B2", "C", "058");
        assertEquals(expected, ParkingSigns.parse("Ｂ２－Ｃ－０５８").get(0));
        assertEquals(expected, ParkingSigns.parse("地下二层\nC区\n车位号：058").get(0));
        assertEquals(expected, ParkingSigns.parse("负二层 C区 058号车位").get(0));
        assertEquals(2, ParkingSigns.parse("B2\nC-058\nC-059\nC-058").size());
        assertEquals("A", ParkingSigns.parse("A123").get(0).zone());
        assertTrue(ParkingSigns.parse("服务电话 4001234567\n浙A12345\n出口\nB2").isEmpty());
        assertTrue(ParkingSigns.parse("13812345678\nC区\nB1").isEmpty());
    }
}
