package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Map;

/** Last confirmed widget reading for display only. Never restore click targets or authorization. */
final class WearVehicleCache {
    private final SharedPreferences prefs;
    private final String prefix;

    WearVehicleCache(SharedPreferences prefs, BrandConfig.Brand brand) {
        this(prefs, brand.name());
    }

    WearVehicleCache(SharedPreferences prefs, String brandId) {
        this.prefs = prefs;
        prefix = "wear.lastVehicle.v1." + brandId + ".";
    }

    void clear(int id) {
        prefs.edit().remove(prefix + id).apply();
    }

    void save(int id, VehicleStatus reading, Map<CarAction, BrandAdapter.Control> controls) {
        if (reading.updatedAt() <= 0) return;
        try {
            String key = prefix + id;
            String previous = prefs.getString(key, "");
            JSONObject old = parse(previous);
            if (old != null && old.getJSONObject("vehicle").optLong("updatedAt") > reading.updatedAt()) return;
            JSONArray mapped = new JSONArray();
            JSONObject labels = new JSONObject();
            for (var entry : controls.entrySet()) {
                String action = entry.getKey().id;
                mapped.put(action);
                String label = entry.getValue().slotLabel();
                if (!label.isEmpty()) labels.put(action, label);
            }
            if (mapped.length() == 0 && old != null) {
                mapped = old.getJSONArray("mapped");
                labels = old.getJSONObject("controlLabels");
            }
            JSONObject saved = new JSONObject().put("vehicle", reading.json())
                    .put("mapped", mapped).put("controlLabels", labels);
            String encoded = saved.toString();
            if (!encoded.equals(previous)) prefs.edit().putString(key, encoded).apply();
        } catch (JSONException ignored) {
            // A cache write must not interfere with live widget updates.
        }
    }

    private static JSONObject parse(String data) {
        if (data.isEmpty()) return null;
        try {
            JSONObject saved = new JSONObject(data);
            if (saved.getJSONObject("vehicle").optLong("updatedAt") <= 0
                    || saved.optJSONArray("mapped") == null || saved.optJSONObject("controlLabels") == null) return null;
            return saved;
        } catch (JSONException invalid) {
            return null;
        }
    }

    JSONObject read(int id) {
        return parse(prefs.getString(prefix + id, ""));
    }

    static JSONObject apply(JSONObject reply, JSONObject saved) throws JSONException {
        JSONObject vehicle = new JSONObject(saved.getJSONObject("vehicle").toString());
        // Telemetry may be cached, but the parking card must come from the current vehicle.
        JSONObject current = reply.optJSONObject("vehicle");
        vehicle.remove("parking");
        if (current != null && !reply.optString("vehicleId").trim().isEmpty()) {
            vehicle.put("parking", current.optJSONObject("parking"));
        }
        vehicle.put("updatedLabel", "缓存 " + vehicle.optString("updatedLabel"));
        reply.put("vehicle", vehicle).put("vehicleCached", true)
                .put("available", new JSONArray()).put("controlDirections", new JSONObject())
                .put("mapped", saved.optJSONArray("mapped")).put("controlLabels", saved.optJSONObject("controlLabels"))
                .put("controlNotice", "手机缓存，仅供查看").put("controlPending", false)
                .put("phoneConfirmation", false);
        if ("ready".equals(reply.optString("status")) || "cached".equals(reply.optString("status"))) {
            reply.put("status", "cached").put("message", "已读取手机缓存，车况未更新");
        }
        return reply;
    }
}
