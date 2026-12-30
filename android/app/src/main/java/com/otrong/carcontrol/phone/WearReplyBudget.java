package com.otrong.carcontrol.phone;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/** Discards optional fields in wire priority order, stopping at the first frame that fits. */
final class WearReplyBudget {
    private static final String[] LOCKED_QUEUE = {"lockedQueueRemainingMs", "lockedQueueId"};
    private static final String[] CAR_IMAGE = {"carImageHash", "carImageChunks", "carCropHash", "carCropChunks", "noCarImage"};

    private final JSONObject reply;
    private int excess;
    private String fitted;

    private WearReplyBudget(JSONObject reply, int excess) {
        this.reply = reply;
        this.excess = excess;
    }

    static String encode(JSONObject reply) throws JSONException {
        String text = reply.toString();
        int excess = BandMessage.excessBytes(text);
        if (excess == 0) return text;
        WearReplyBudget budget = new WearReplyBudget(reply, excess);
        budget.reduce();
        return budget.fitted;
    }

    private void reduce() throws JSONException {
        JSONObject vehicle = reply.optJSONObject("vehicle");
        JSONObject parking = vehicle == null ? null : vehicle.optJSONObject("parking");
        // A parking note must not displace a departure warning or control evidence.
        if (drop(parking, "note") || drop(parking, "remindAt") || drop(vehicle, "parking")
                || drop(reply, "departureGuard") || slimVehicles(false)) return;

        if (dropGroup(LOCKED_QUEUE)
                || drop(reply, "autoExitSeconds") || drop(reply, "actionIcons")
                || drop(reply, "theme") || drop(reply, "bandDisplay") || drop(reply, "dial")) return;

        if ("LYNKCO".equals(reply.optString("brand"))) {
            // Ordered slots and their control states stay together on Lynk.
            if (drop(reply, "blocked") || drop(reply, "vehicleName")
                    || dropGroup(CAR_IMAGE)
                    || drop(vehicle, "motion")) return;
        } else if (drop(reply, "controlStates")) return;

        if (slimVehicles(true) || drop(reply, "trigger")) return;
        drop(reply, "vehicles");
    }

    private boolean drop(JSONObject parent, String key) throws JSONException {
        if (parent == null) return false;
        remove(parent, key);
        return excess <= 0 && measure();
    }

    private boolean dropGroup(String[] keys) throws JSONException {
        // Queue and image metadata must be removed as a unit, even if the first field is enough.
        for (String key : keys) remove(reply, key);
        return excess <= 0 && measure();
    }

    private void remove(JSONObject parent, String key) throws JSONException {
        Object removed = parent.remove(key);
        if (removed == null || excess <= 0) return;
        if (excess <= key.length()) {
            excess = 0;
            return;
        }
        // Let the platform encoder handle escaping and numbers. Subtract the entry without
        // its two braces, plus one comma if another entry remains in the parent.
        String entry = new JSONObject().put(key, removed).toString();
        excess -= entry.getBytes(StandardCharsets.UTF_8).length - (parent.length() == 0 ? 2 : 1);
    }

    private boolean slimVehicles(boolean capCount) throws JSONException {
        return WearVehicleSwitchProtocol.slimVehiclesForBudget(reply, capCount) && measure();
    }

    private boolean measure() {
        String text = reply.toString();
        excess = BandMessage.excessBytes(text);
        if (excess > 0) return false;
        fitted = text;
        return true;
    }
}
