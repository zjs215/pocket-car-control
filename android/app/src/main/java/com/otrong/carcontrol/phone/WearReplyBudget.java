package com.otrong.carcontrol.phone;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/** Discards optional fields in wire priority order, stopping at the first frame that fits. */
final class WearReplyBudget {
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

        if (drop(reply, "lockedQueueRemainingMs", "lockedQueueId")
                || drop(reply, "autoExitSeconds") || drop(reply, "actionIcons")
                || drop(reply, "theme") || drop(reply, "bandDisplay") || drop(reply, "dial")) return;

        if ("LYNKCO".equals(reply.optString("brand"))) {
            // Ordered slots and their control states stay together on Lynk.
            if (drop(reply, "blocked") || drop(reply, "vehicleName")
                    || drop(reply, "carImageHash", "carImageChunks", "noCarImage")
                    || drop(vehicle, "motion")) return;
        } else if (drop(reply, "controlStates")) return;

        if (slimVehicles(true) || drop(reply, "trigger")) return;
        drop(reply, "vehicles");
    }

    private boolean drop(JSONObject parent, String... group) throws JSONException {
        if (parent == null) return false;
        for (String key : group) {
            Object removed = parent.remove(key);
            if (removed == null || excess <= 0) continue;
            if (excess <= key.length()) {
                // The field name alone covers the excess. Still remove the rest of the group.
                excess = 0;
                continue;
            }
            // Let the platform encoder handle escaping and numbers. Subtract the entry without
            // its two braces, plus one comma if another entry remains in the parent.
            String entry = new JSONObject().put(key, removed).toString();
            excess -= entry.getBytes(StandardCharsets.UTF_8).length - (parent.length() == 0 ? 2 : 1);
        }
        return excess <= 0 && measure();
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
