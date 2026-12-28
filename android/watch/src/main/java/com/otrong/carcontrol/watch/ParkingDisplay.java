package com.otrong.carcontrol.watch;

import org.json.JSONObject;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Read-only user note, separate from widget freshness and all control decisions. */
record ParkingDisplay(String spot, String note, long at, long remindAt) {
    static ParkingDisplay from(JSONObject vehicle, String vehicleId) {
        if (vehicle == null || vehicleId == null || vehicleId.trim().isEmpty()) return null;
        JSONObject value = vehicle.optJSONObject("parking");
        if (value == null || !(value.opt("spot") instanceof String) || !(value.opt("at") instanceof Number)) return null;
        String spot = value.optString("spot").trim();
        String note = value.optString("note", "").trim();
        long at = value.optLong("at");
        if (spot.isEmpty() || spot.length() > 20 || note.length() > 18 || at <= 0 || at >= 10000000000000L) return null;
        Object raw = value.opt("remindAt");
        long reminder = raw instanceof Number n && n.doubleValue() == n.longValue() ? n.longValue() : 0;
        return new ParkingDisplay(spot, note, at, reminder > at && reminder < 10_000_000_000_000L ? reminder : 0);
    }

    long remainingMinutes(long now) {
        return remindAt > now ? (remindAt - now + 59_999L) / 60_000L : 0;
    }

    long nextChangeMs(long now) {
        return remindAt > now ? (remindAt - now - 1) % 60_000L + 1 : 0;
    }

    String summary(long now) {
        long minutes = remainingMinutes(now);
        return spot + (minutes == 0 ? "" : " · " + minutes + "分");
    }

    String detail(long now) {
        String time = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT)
                .format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()));
        long minutes = remainingMinutes(now);
        return "停车  " + spot + (minutes == 0 ? "" : "\n距提醒 " + minutes + " 分钟")
                + (note.isEmpty() ? "" : "\n" + note) + "\n" + time + " 记录";
    }
}
