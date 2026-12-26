package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Compact wire protocol & anti-hijack helpers for wearable multi-vehicle switching
 * ({@code BandMessage v1} extension).
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Single-vehicle zero overhead: omits {@code vehicles} completely when fewer than 2
 *       wear-visible vehicles are present in the garage.</li>
 *   <li>2048-byte {@code BandMessage.MAX_BYTES} safety: caps wire vehicle entries at
 *       {@link #MAX_WIRE_VEHICLES} (always preserving the active vehicle), truncates wire display
 *       names to {@link #MAX_WIRE_NAME_CODE_POINTS} code points, and provides two-stage progressive
 *       field slimming before {@code BandMessage.encodeReply} drops core dial/control fields.</li>
 *   <li>3-tier {@link VehicleIdentityAnchor} anti-crossover wire alignment: maps Tier-2 mismatch
 *       circuit-break and Tier-3 twin post-switch confirmation states onto compact wire tokens
 *       ({@code tier2_fused} / {@code tier3_confirm}) and never leaks cross-car telemetry.</li>
 * </ul>
 */
final class WearVehicleSwitchProtocol {
    static final String FEATURE = "switch_vehicle";
    static final String TYPE_SWITCH_VEHICLE = "switch_vehicle";
    static final String TYPE_CONFIRM_VEHICLE_SWITCH = "confirm_vehicle_switch";

    static final String GUARD_NONE = "";
    static final String GUARD_TIER2_FUSED = "tier2_fused";
    static final String GUARD_TIER3_CONFIRM = "tier3_confirm";

    static final int MAX_WIRE_VEHICLES = 6;
    static final int FALLBACK_WIRE_VEHICLES = 4;
    static final int MAX_WIRE_NAME_CODE_POINTS = 8;
    static final long MANUAL_SWITCH_COOLDOWN_MS = 5L * 60_000L;

    private static final Pattern VEHICLE_ID_PATTERN = Pattern.compile("[A-Za-z0-9_-]{3,48}");

    private WearVehicleSwitchProtocol() {}

    static boolean matchesControlTarget(String requested, String active, long sameBrandCount) {
        if (requested == null || requested.isEmpty()) return sameBrandCount <= 1;
        return isValidVehicleId(requested) && requested.equals(active);
    }

    static boolean isValidVehicleId(String raw) {
        return raw != null && VEHICLE_ID_PATTERN.matcher(raw.trim()).matches();
    }

    static String truncateWireName(String raw) {
        if (raw == null) return GarageApp.DEFAULT_VEHICLE_NAME;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return GarageApp.DEFAULT_VEHICLE_NAME;
        int cpCount = trimmed.codePointCount(0, trimmed.length());
        if (cpCount <= MAX_WIRE_NAME_CODE_POINTS) {
            return trimmed;
        }
        int end = trimmed.offsetByCodePoints(0, MAX_WIRE_NAME_CODE_POINTS);
        return trimmed.substring(0, end).trim();
    }

    static String guardToken(VehicleIdentityAnchor.Evaluation eval) {
        if (eval == null) return GUARD_NONE;
        return switch (eval.verdict()) {
            case FREEZE_MISMATCHED_VEHICLE -> GUARD_TIER2_FUSED;
            case REQUIRE_SWITCH_CONFIRMATION -> GUARD_TIER3_CONFIRM;
            default -> GUARD_NONE;
        };
    }

    static String guardToken(VehicleIdentityAnchor.ProtectionDescriptor descriptor) {
        if (descriptor == null || descriptor.mode() == null) return GUARD_NONE;
        return switch (descriptor.mode()) {
            case TIER2_FOLLOWER_FUSED -> GUARD_TIER2_FUSED;
            case TIER3_TWIN_UNCONFIRMED -> GUARD_TIER3_CONFIRM;
            default -> GUARD_NONE;
        };
    }

    static String compactMetric(VehicleStatus status, VehicleType vehicleType) {
        if (status == null) return "";
        boolean twoWheel = vehicleType != null && vehicleType.isTwoWheel();
        if (twoWheel) {
            if (status.electricKm() != null && status.electricKm() >= 0) {
                return status.electricKm() + " km";
            }
            if (status.totalKm() != null && status.totalKm() >= 0) {
                return status.totalKm() + " km";
            }
            if (status.electricPercent() != null && status.electricPercent() >= 0 && status.electricPercent() <= 100) {
                return status.electricPercent() + "%";
            }
            return "";
        }
        if (status.totalKm() != null && status.totalKm() >= 0) {
            return status.totalKm() + " km";
        }
        if (status.electricKm() != null && status.electricKm() >= 0
                && status.fuelKm() != null && status.fuelKm() >= 0) {
            return (status.electricKm() + status.fuelKm()) + " km";
        }
        if (status.electricKm() != null && status.electricKm() >= 0) {
            return status.electricKm() + " km";
        }
        if (status.electricPercent() != null && status.electricPercent() >= 0 && status.electricPercent() <= 100) {
            return status.electricPercent() + "%";
        }
        if (status.fuelKm() != null && status.fuelKm() >= 0) {
            return status.fuelKm() + " km";
        }
        return "";
    }

    static JSONArray buildWireVehiclesArray(
            List<VehicleProfile> allVehicles,
            String activeVehicleId,
            VehicleStatus liveActiveEffectiveReading,
            VehicleIdentityAnchor.Evaluation activeEval,
            Function<String, VehicleStatus> cachedReadingLookup,
            Function<VehicleProfile, VehicleIdentityAnchor.ProtectionDescriptor> protectionLookup)
            throws JSONException {
        if (allVehicles == null || allVehicles.size() < 2) {
            return null;
        }
        String resolvedActiveId = activeVehicleId == null ? "" : activeVehicleId.trim();
        List<VehicleProfile> visible = new ArrayList<>(allVehicles.size());
        for (VehicleProfile v : allVehicles) {
            if (v == null) continue;
            boolean isActive = !resolvedActiveId.isEmpty() && resolvedActiveId.equals(v.vehicleId());
            if (v.wearVisible() || isActive) {
                visible.add(v);
            }
        }
        if (visible.size() < 2) {
            return null;
        }

        List<VehicleProfile> selected = selectBoundedVehicles(visible, resolvedActiveId, MAX_WIRE_VEHICLES);
        JSONArray out = new JSONArray();
        for (VehicleProfile v : selected) {
            boolean isActive = !resolvedActiveId.isEmpty() && resolvedActiveId.equals(v.vehicleId());
            VehicleStatus reading;
            if (isActive) {
                reading = (liveActiveEffectiveReading != null && liveActiveEffectiveReading.updatedAt() > 0L)
                        ? liveActiveEffectiveReading
                        : (cachedReadingLookup == null ? VehicleStatus.EMPTY : cachedReadingLookup.apply(v.vehicleId()));
            } else {
                reading = cachedReadingLookup == null ? VehicleStatus.EMPTY : cachedReadingLookup.apply(v.vehicleId());
            }
            String metric = compactMetric(reading, v.vehicleType());
            String guard = isActive
                    ? guardToken(activeEval)
                    : (protectionLookup == null ? GUARD_NONE : guardToken(protectionLookup.apply(v)));

            JSONObject item = new JSONObject()
                    .put("id", v.vehicleId())
                    .put("name", truncateWireName(v.displayName()))
                    .put("type", v.vehicleType().id)
                    .put("brand", v.brandId());
            if (!metric.isEmpty()) {
                item.put("metric", metric);
            }
            if (!guard.isEmpty()) {
                item.put("guard", guard);
            }
            out.put(item);
        }
        return out;
    }

    private static List<VehicleProfile> selectBoundedVehicles(
            List<VehicleProfile> visible,
            String activeVehicleId,
            int limit) {
        if (visible.size() <= limit) {
            return visible;
        }
        List<VehicleProfile> out = new ArrayList<>(limit);
        VehicleProfile activeObj = null;
        for (VehicleProfile v : visible) {
            if (v.vehicleId().equals(activeVehicleId)) {
                activeObj = v;
                break;
            }
        }
        for (VehicleProfile v : visible) {
            if (out.size() >= limit) break;
            out.add(v);
        }
        if (activeObj != null && !out.contains(activeObj) && !out.isEmpty()) {
            out.set(out.size() - 1, activeObj);
        }
        return out;
    }

    /**
     * Strips verbose {@code brand} tags from {@code vehicles} entries on BLE GATT low-MTU channels
     * (BlueOS / Zepp) while keeping {@code id}, {@code name}, {@code type}, {@code metric}, and {@code guard}.
     */
    static void compactVehiclesForBle(JSONObject response) {
        if (response == null) return;
        JSONArray vehicles = response.optJSONArray("vehicles");
        if (vehicles == null) return;
        for (int i = 0; i < vehicles.length(); i++) {
            JSONObject item = vehicles.optJSONObject(i);
            if (item != null) {
                item.remove("brand");
            }
        }
    }

    /**
     * Progressive two-stage wire budget trimmer invoked by {@link BandMessage#encodeReply} when an
     * outbound reply exceeds {@code 2048} UTF-8 bytes.
     *
     * @param capCountToFallback when {@code false}, strips secondary {@code metric}, {@code brand},
     *                           and {@code guard} fields from inactive vehicle entries; when
     *                           {@code true}, caps the array length to {@link #FALLBACK_WIRE_VEHICLES}
     *                           while retaining the active vehicle.
     * @return {@code true} if {@code reply} was mutated to save bytes.
     */
    static boolean slimVehiclesForBudget(JSONObject reply, boolean capCountToFallback) throws JSONException {
        if (reply == null) return false;
        JSONArray vehicles = reply.optJSONArray("vehicles");
        if (vehicles == null || vehicles.length() == 0) return false;
        String activeId = reply.optString("vehicleId", "");
        boolean mutated = false;

        if (!capCountToFallback) {
            for (int i = 0; i < vehicles.length(); i++) {
                JSONObject item = vehicles.optJSONObject(i);
                if (item == null) continue;
                boolean isActive = !activeId.isEmpty() && activeId.equals(item.optString("id"));
                if (item.remove("brand") != null) mutated = true;
                if (!isActive) {
                    if (item.remove("metric") != null) mutated = true;
                    if (item.remove("guard") != null) mutated = true;
                }
            }
            return mutated;
        }

        if (vehicles.length() > FALLBACK_WIRE_VEHICLES) {
            JSONArray trimmed = new JSONArray();
            JSONObject activeItem = null;
            for (int i = 0; i < vehicles.length(); i++) {
                JSONObject item = vehicles.optJSONObject(i);
                if (item != null && !activeId.isEmpty() && activeId.equals(item.optString("id"))) {
                    activeItem = item;
                    break;
                }
            }
            boolean includedActive = false;
            for (int i = 0; i < vehicles.length() && trimmed.length() < FALLBACK_WIRE_VEHICLES; i++) {
                JSONObject item = vehicles.optJSONObject(i);
                if (item == null) continue;
                if (activeItem != null && item == activeItem) includedActive = true;
                trimmed.put(item);
            }
            if (activeItem != null && !includedActive && trimmed.length() > 0) {
                trimmed.put(trimmed.length() - 1, activeItem);
            }
            reply.put("vehicles", trimmed);
            return true;
        }
        return false;
    }
}
