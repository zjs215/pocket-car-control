package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.appearance.ThemeConfig;
import com.otrong.carcontrol.appearance.WearThemeSync;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

/** One configuration snapshot. Only the outer envelope is changed to fit a transport. */
record WearConfig(String trigger, boolean haptics, JSONObject dial, String brandId, String brandName,
                  JSONObject theme, JSONObject bandDisplay, String vehicleId, String vehicleName) {
    enum Target {
        WATCH, VELA, BLUE_OS, BLUE_OS_LITE, ZEPP;

        static Target forSession(WearTransport.Session session, WearSessionRegistry sessions) {
            return switch (session.transport()) {
                case SPP -> WATCH;
                case VELA, HUAWEI_WEAR_ENGINE -> VELA;
                case BLUEOS_BLE -> sessions.isLiteSession(session) ? BLUE_OS_LITE : BLUE_OS;
                case ZEPP_LOOPBACK -> ZEPP;
            };
        }
    }

    BandMessage.EncodedFrame encode(Target target) throws JSONException {
        JSONObject wireTheme = switch (target) {
            case WATCH, VELA -> theme;
            case BLUE_OS, ZEPP -> sanitizeBlueOsTheme(theme);
            case BLUE_OS_LITE -> null;
        };
        JSONObject display = switch (target) {
            case WATCH, ZEPP -> null;
            case VELA, BLUE_OS, BLUE_OS_LITE -> bandDisplay;
        };
        JSONObject payload = BandMessage.envelope("cfg_" + Long.toString(System.currentTimeMillis(), 36), "config")
                .put("trigger", BandMessage.normalizeTrigger(trigger))
                .put("haptics", haptics);
        if (brandId != null && !brandId.isEmpty()) payload.put("brand", brandId);
        if (brandName != null && !brandName.isEmpty()) payload.put("brandName", brandName);
        if (vehicleId != null && !vehicleId.isEmpty()) payload.put("vehicleId", vehicleId);
        if (vehicleName != null && !vehicleName.trim().isEmpty()) payload.put("vehicleName", vehicleName.trim());
        payload.put("dial", dial).put("bandDisplay", display).put("theme", wireTheme);
        String text = payload.toString();
        if (BandMessage.excessBytes(text) == 0) return new BandMessage.EncodedFrame(text, wireTheme);

        // Keep dial ahead of name. A large display must not crowd out a smaller theme.
        if (payload.remove("theme") != null) {
            text = payload.toString();
            if (BandMessage.excessBytes(text) == 0) return new BandMessage.EncodedFrame(text, null);
        }
        for (String field : new String[]{"bandDisplay", "vehicleName", "dial"}) {
            if (payload.remove(field) == null) continue;
            text = payload.toString();
            if (BandMessage.excessBytes(text) != 0) continue;
            if (!"bandDisplay".equals(field)) text = addIfFits(payload, "bandDisplay", display, text);
            text = addIfFits(payload, "theme", wireTheme, text);
            return new BandMessage.EncodedFrame(text, payload.optJSONObject("theme"));
        }
        throw new JSONException("Mandatory config exceeds frame budget");
    }

    private static String addIfFits(JSONObject payload, String key, JSONObject value, String previous)
            throws JSONException {
        if (value == null) return previous;
        String candidate = payload.put(key, value).toString();
        if (BandMessage.excessBytes(candidate) == 0) return candidate;
        payload.remove(key);
        return previous;
    }

    static JSONObject sanitizeBlueOsTheme(JSONObject theme) throws JSONException {
        if (theme == null) return null;
        JSONObject copy = new JSONObject();
        for (var keys = theme.keys(); keys.hasNext(); ) {
            String key = keys.next();
            if ("online".equals(key) || ThemeConfig.FOLLOW_TOKEN.equals(key)
                    || WearThemeSync.RETRY_TOKEN.equals(key)) continue;
            copy.put(key, theme.get(key));
        }
        JSONObject online = theme.optJSONObject("online");
        if (online != null && "classic".equals(copy.optString("themeId"))) {
            String id = online.optString("id", "").trim();
            if (!isBuiltInScene(id)) return null;
            copy.put("themeId", id);
        }
        return copy;
    }

    private static boolean isBuiltInScene(String id) {
        for (ThemeConfig.Scene scene : ThemeConfig.Scene.values()) {
            if (scene != ThemeConfig.Scene.CLASSIC && scene.name().toLowerCase(Locale.ROOT).equals(id)) {
                return true;
            }
        }
        return false;
    }
}
