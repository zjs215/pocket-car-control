package com.otrong.carcontrol.watch;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class ParkingDisplayTest {
    @Test public void snapshotKeepsParkingWithoutRequiringFreshTelemetry() throws Exception {
        JSONObject snapshot = new JSONObject().put("vehicleId", "carA")
                .put("parking", new JSONObject().put("spot", "B2 C-058")
                        .put("note", "3 号梯").put("at", 1800000000000L));
        JSONObject restored = new JSONObject(snapshot.toString());
        var display = ParkingDisplay.from(restored, restored.optString("vehicleId"));
        assertEquals("B2 C-058", display.spot());
        assertTrue(display.detail(1800000000000L).contains("3 号梯"));
        assertFalse(WatchProtocol.hasVehicleData(restored));
        assertNull(ParkingDisplay.from(restored, ""));
        restored.remove("parking");
        assertNull(ParkingDisplay.from(restored, "carA"));
    }

    @Test public void countdownUsesPhoneDeadlineAndStopsAtExpiryWithoutTouchingTheSpot() throws Exception {
        long now = 1_800_000_000_000L;
        var card = new JSONObject().put("spot", "B2").put("at", now - 1000L);
        var snapshot = new JSONObject().put("parking", card);
        for (Object invalid : new Object[]{0L, now - 1000L, "1800000003000", now + 0.5, Long.MAX_VALUE}) {
            card.put("remindAt", invalid);
            var display = ParkingDisplay.from(snapshot, "a");
            assertEquals(0L, display.nextChangeMs(now));
            assertFalse(display.detail(now).contains("距提醒"));
        }
        card.put("remindAt", now + 17 * 60_000 + 1);
        var display = ParkingDisplay.from(new JSONObject(snapshot.toString()), "a");
        assertTrue(display.detail(now).contains("距提醒 18 分钟"));
        assertEquals(1L, display.nextChangeMs(now));
        assertEquals(60_000L, display.nextChangeMs(now + 1));
        assertEquals("B2 · 17分", display.summary(now + 1));
        assertEquals("B2 · 1分", display.summary(display.remindAt() - 1));
        assertEquals("B2", display.summary(display.remindAt()));
        assertEquals(0L, display.nextChangeMs(display.remindAt()));
    }

    @Test public void ignoresMalformedAndMissingData() throws Exception {
        var vehicle = new JSONObject().put("parking", new JSONObject().put("spot", "B2").put("at", 0));
        assertNull(ParkingDisplay.from(vehicle, "carA"));
        assertNull(ParkingDisplay.from(null, "carA"));
    }
}
