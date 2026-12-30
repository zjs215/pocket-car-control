package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Detach mutable wire fields before display overrides or the frame budget can edit them. */
final class WearJson {
    private WearJson() {}

    static JSONObject copy(JSONObject source) throws JSONException {
        JSONObject copy = new JSONObject();
        for (var keys = source.keys(); keys.hasNext(); ) {
            String key = keys.next();
            copy.put(key, copyValue(source.get(key)));
        }
        return copy;
    }

    private static Object copyValue(Object value) throws JSONException {
        if (value instanceof JSONObject object) return copy(object);
        if (value instanceof JSONArray array) {
            JSONArray copy = new JSONArray();
            for (int i = 0; i < array.length(); i++) {
                copy.put(copyValue(array.opt(i)));
            }
            return copy;
        }
        return value;
    }
}
