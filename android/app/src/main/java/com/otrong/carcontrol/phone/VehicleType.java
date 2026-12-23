package com.otrong.carcontrol.phone;

import java.util.Locale;
import java.util.Set;

/**
 * Canonical vehicle category classifier ({@code car} vs. {@code two_wheel}) shared across
 * {@link BrandPack}, {@link BrandCatalog}, {@link VehicleProfile}, {@link PhoneCockpitCard},
 * and {@link BrandCenterUi}.
 *
 * <p>Compatibility contract:
 * <ul>
 *   <li>Missing / blank {@code vehicle_type} always defaults to {@link #CAR} (zero migration break
 *       for all existing four-wheel {@code .brandpack} rules and {@code brandProfile.v1.*} snapshots).</li>
 *   <li>Two-wheel electric vehicles ({@link #TWO_WHEEL}) strictly forbid four-wheel-only controls
 *       (climate, windows, defrost, sunroof, sentry, fuel, etc.) and never fabricate fallback battery SOC.</li>
 * </ul>
 */
enum VehicleType {
    CAR("car", "汽车"),
    TWO_WHEEL("two_wheel", "两轮电动车");

    static final String DEFAULT_WIRE_ID = "car";

    /**
     * Actions permitted on {@link #TWO_WHEEL} electric scooters / motorcycles.
     * Note: {@link CarAction#TRUNK} is permitted as the backward-compatible carrier for seat-bucket
     * ({@code 开座桶 / 坐垫}) alongside dedicated {@link CarAction#SEAT_OPEN}, while its UI label is
     * strictly rewritten to seat-bucket terminology so "后备箱" is never displayed on a two-wheeler.
     */
    private static final Set<CarAction> TWO_WHEEL_ALLOWED_ACTIONS = Set.of(
            CarAction.LOCK,
            CarAction.UNLOCK,
            CarAction.ENGINE,
            CarAction.FIND,
            CarAction.LI_LEFT,
            CarAction.TRUNK
    );

    final String id;
    final String label;

    VehicleType(String id, String label) {
        this.id = id;
        this.label = label;
    }

    boolean isTwoWheel() {
        return this == TWO_WHEEL;
    }

    /**
     * Parses wire / JSON {@code vehicle_type}, defaulting {@code null} or blank strings to {@link #CAR}.
     * Returns {@code null} if a non-empty value is unrecognized so strict schema parsers can reject typos.
     */
    static VehicleType parseStrictOrDefault(String raw) {
        if (raw == null || raw.trim().isEmpty()) return CAR;
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (VehicleType item : values()) {
            if (item.id.equals(normalized)) return item;
        }
        return null;
    }

    /**
     * Tolerant parser for persisted local preferences / snapshots; falls back to {@link #CAR} on unknown tokens.
     */
    static VehicleType fromIdOrDefault(String raw) {
        VehicleType parsed = parseStrictOrDefault(raw);
        return parsed == null ? CAR : parsed;
    }

    boolean allowsAction(CarAction action) {
        if (action == null) return false;
        if (this == CAR) return true;
        return TWO_WHEEL_ALLOWED_ACTIONS.contains(action);
    }

    /**
     * Rewrites four-wheel trunk / engine terminology into authentic two-wheel terminology
     * ("后备箱 / 尾门" -> "开座桶", "发动机" -> "电驱启停") whenever {@code this == TWO_WHEEL}.
     */
    String sanitizeActionLabel(CarAction action, String candidateLabel) {
        String trimmed = candidateLabel == null ? "" : candidateLabel.trim();
        if (this != TWO_WHEEL) {
            return trimmed.isEmpty() && action != null ? action.label : trimmed;
        }
        if (action == CarAction.TRUNK) {
            if (trimmed.isEmpty()
                    || trimmed.contains("后备箱")
                    || trimmed.contains("后备厢")
                    || trimmed.contains("尾门")
                    || trimmed.contains("前备")) {
                return "开座桶";
            }
            return trimmed;
        }
        if (action == CarAction.ENGINE) {
            if (trimmed.isEmpty() || trimmed.contains("发动机") || trimmed.contains("熄火")) {
                return "电驱启停";
            }
            return trimmed;
        }
        return trimmed.isEmpty() && action != null ? action.label : trimmed;
    }
}
