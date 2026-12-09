package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

final class HuaweiStatusProtocol {
    static final int MAX_BYTES = 1024;
    private static final Pattern ID = Pattern.compile("[a-zA-Z0-9_-]{6,48}");
    private static final String FEATURE = "watch_status_preview";

    record Snapshot(VehicleStatus vehicle, boolean cached, String lockState) {}

    private HuaweiStatusProtocol() {}

    static void serve(byte[] data, String phoneVersion, Supplier<Snapshot> snapshot,
                      Consumer<GalaxyWidgets.RefreshResult> refresh, Consumer<String> respond) {
        if (data == null || data.length == 0 || data.length > MAX_BYTES) return;
        try {
            JSONTokener input = new JSONTokener(new String(data, StandardCharsets.UTF_8));
            if (!(input.nextValue() instanceof JSONObject request) || input.nextClean() != 0
                    || request.length() != 3 || !(request.opt("v") instanceof Number version)
                    || version.doubleValue() != 1 || !(request.opt("id") instanceof String id)
                    || !ID.matcher(id).matches()) return;
            switch (request.optString("type")) {
                case "hello" -> respond.accept(BandMessage.helloReply(id, phoneVersion)
                        .put("features", new JSONArray().put(FEATURE).put("refresh")).toString());
                case "status" -> sendStatus(id, "ready", "", snapshot, respond);
                case "refresh" -> refresh.accept((state, note) -> sendStatus(id, state, note, snapshot, respond));
                default -> { }
            }
        } catch (JSONException ignored) {
            // Invalid messages on this channel have no side effects.
        }
    }

    private static void sendStatus(String id, String state, String note, Supplier<Snapshot> supplier,
                                   Consumer<String> respond) {
        try {
            Snapshot snapshot = supplier.get();
            VehicleStatus vehicle = snapshot.vehicle();
            JSONObject reply = BandMessage.reply(id, state, note)
                    .put("mode", "live")
                    .put("vehicleCached", snapshot.cached())
                    .put("vehicle", new JSONObject()
                            .put("totalKm", vehicle.totalKm())
                            .put("electricKm", vehicle.electricKm())
                            .put("fuelKm", vehicle.fuelKm())
                            .put("electricPercent", vehicle.electricPercent())
                            .put("fuelPercent", vehicle.fuelPercent())
                            .put("updatedAt", vehicle.updatedAt()));
            if (!snapshot.cached() && ("locked".equals(snapshot.lockState()) || "unlocked".equals(snapshot.lockState()))) {
                reply.put("lockState", snapshot.lockState());
            }
            String encoded = reply.toString();
            respond.accept(encoded.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES
                    ? encoded : BandMessage.reply(id, "error", "").put("error", "too_large").toString());
        } catch (JSONException ignored) {
            // No partial snapshot is sent.
        }
    }
}
