package com.otrong.carcontrol.watch;

import org.json.JSONObject;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Read-only user note, separate from widget freshness and all control decisions. */
record ParkingDisplay(String spot, String note, long at) {
    static ParkingDisplay from(JSONObject vehicle, String vehicleId) {
        if (vehicle == null || vehicleId == null || vehicleId.trim().isEmpty()) return null;
        JSONObject value = vehicle.optJSONObject("parking");
        if (value == null || !(value.opt("spot") instanceof String) || !(value.opt("at") instanceof Number)) return null;
        String spot = value.optString("spot").trim();
        String note = value.optString("note", "").trim();
        long at = value.optLong("at");
        if (spot.isEmpty() || spot.length() > 20 || note.length() > 18 || at <= 0 || at >= 10000000000000L) return null;
        return new ParkingDisplay(spot, note, at);
    }

    String detail() {
        String time = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT)
                .format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()));
        return "停车  " + spot + (note.isEmpty() ? "" : "\n" + note) + "\n" + time + " 记录";
    }
}
