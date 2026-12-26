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
        assertTrue(display.detail().contains("3 号梯"));
        assertFalse(WatchProtocol.hasVehicleData(restored));
        assertNull(ParkingDisplay.from(restored, ""));
        restored.remove("parking");
        assertNull(ParkingDisplay.from(restored, "carA"));
    }

    @Test public void ignoresMalformedAndMissingData() throws Exception {
        var vehicle = new JSONObject().put("parking", new JSONObject().put("spot", "B2").put("at", 0));
        assertNull(ParkingDisplay.from(vehicle, "carA"));
        assertNull(ParkingDisplay.from(null, "carA"));
    }
}
