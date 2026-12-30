package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** The active parking card is user-entered data, never telemetry or evidence of a vehicle action. */
record ParkingCard(String floor, String zone, String number, String note, long parkedAt, long remindAt) {
    private static final String CARD_PREFIX = "card.";

    ParkingCard {
        floor = normalize(floor, 5);
        zone = normalize(zone, 4);
        number = normalize(number, 8);
        note = normalize(note, 18);
        if (parkedAt <= 0 || (floor.isEmpty() && zone.isEmpty() && number.isEmpty() && note.isEmpty())) {
            throw new IllegalArgumentException("请至少填写一项停车信息");
        }
    }

    private static String normalize(String value, int max) {
        String s = value == null ? "" : value.replaceAll("[\\p{Cc}\\p{Cf}]", "").trim();
        if (s.length() > max) throw new IllegalArgumentException("请缩短车位信息");
        return s;
    }

    String spot() {
        String bay = zone.isEmpty() ? number : number.isEmpty() ? zone : zone + "-" + number;
        String label = (floor + " " + bay).trim();
        return label.isEmpty() ? note : label;
    }

    String description() {
        return spot() + (note.isEmpty() || spot().equals(note) ? "" : " · " + note);
    }

    String time() {
        return DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT)
                .format(Instant.ofEpochMilli(parkedAt).atZone(ZoneId.systemDefault()));
    }

    String elapsed(long now) {
        long minutes = Math.max(0, now - parkedAt) / 60000;
        return minutes < 60 ? minutes + " 分钟" : minutes / 60 + " 小时 " + minutes % 60 + " 分钟";
    }

    boolean hasReminder() {
        return remindAt > parkedAt && remindAt < 10_000_000_000_000L;
    }

    JSONObject wire() throws JSONException {
        JSONObject result = new JSONObject().put("spot", spot()).put("at", parkedAt);
        if (!note.isEmpty() && !note.equals(spot())) result.put("note", note);
        if (hasReminder()) result.put("remindAt", remindAt);
        return result;
    }

    String encode() {
        try {
            return new JSONObject().put("floor", floor).put("zone", zone).put("number", number)
                    .put("note", note).put("at", parkedAt).put("remind", remindAt).toString();
        } catch (JSONException error) {
            throw new IllegalStateException(error);
        }
    }

    static ParkingCard decode(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        try {
            JSONObject json = new JSONObject(raw);
            return new ParkingCard(json.getString("floor"), json.getString("zone"), json.getString("number"),
                    json.getString("note"), json.getLong("at"), json.optLong("remind", 0));
        } catch (JSONException | IllegalArgumentException error) {
            return null;
        }
    }

    static SharedPreferences prefs(Context context) {
        // Kept outside the garage settings export.
        return context.getSharedPreferences("parking_cards", Context.MODE_PRIVATE);
    }

    static ParkingCard read(Context context, String owner) {
        return owner == null || owner.isBlank() ? null : decode(prefs(context).getString(CARD_PREFIX + owner, ""));
    }

    static Map<String, Long> upcoming(Map<String, ?> saved, long now) {
        Map<String, Long> deadlines = new HashMap<>();
        saved.forEach((key, value) -> {
            if (!key.startsWith(CARD_PREFIX) || !(value instanceof String raw)) return;
            String owner = key.substring(CARD_PREFIX.length());
            ParkingCard card = decode(raw);
            if (!owner.isBlank() && card != null && card.hasReminder() && card.remindAt > now) {
                deadlines.put(owner, card.remindAt);
            }
        });
        return deadlines;
    }

    static boolean canEdit(String owner, String active, ParkingCard original, ParkingCard current) {
        return owner != null && !owner.isBlank() && owner.equals(active) && java.util.Objects.equals(original, current);
    }

    static void save(Context context, String owner, ParkingCard card) {
        if (owner == null || owner.isBlank()) return;
        SharedPreferences.Editor edit = prefs(context).edit();
        if (card == null) edit.remove(CARD_PREFIX + owner);
        else edit.putString(CARD_PREFIX + owner, card.encode());
        edit.apply();
        ParkingAlarmRecovery.syncEnabled(context);
    }
}
