package com.otrong.carcontrol.phone;

import android.appwidget.AppWidgetManager;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * First-class vehicle archive record indexed by an independent {@code vehicleId}
 * (e.g. {@code veh_8f3a1c} or migrated {@code veh_galaxy}).
 *
 * <p>Unifies four-wheel cars ({@link VehicleType#CAR}) and two-wheel electric vehicles
 * ({@link VehicleType#TWO_WHEEL}) under a single per-vehicle isolation model:
 * <ul>
 *   <li>Per-vehicle {@code appWidgetId}, {@code armed}, {@code armedCardSignature},
 *       {@code armedPackVersion}, and {@code armedPackSha256}: switching vehicles does NOT
 *       disarm the previous vehicle, and switching back automatically restores {@code Armed}
 *       whenever the bound widget ID and signed brand-pack digest remain intact.</li>
 *   <li>Per-vehicle {@link VehicleIdentityAnchor} for 3-tier same-brand anti-crossover protection.</li>
 *   <li>Per-vehicle primary-car designation ({@code primaryDefault}) and explicit manual primary
 *       lock ({@code primaryLocked}) to suppress unwanted automatic vehicle switches.</li>
 *   <li>Per-vehicle custom car image ({@code custom_car_images/<vehicleId>.png}), wearable dial
 *       settings ({@code wear.dial.vehicle.v2.<vehicleId>}), and telemetry cache
 *       ({@code wear.lastVehicle.v2.<vehicleId>}).</li>
 * </ul>
 */
record VehicleProfile(
        String vehicleId,
        String brandId,
        VehicleType vehicleType,
        String displayName,
        int appWidgetId,
        boolean armed,
        String armedCardSignature,
        int armedPackVersion,
        String armedPackSha256,
        VehicleIdentityAnchor identityAnchor,
        boolean primaryDefault,
        boolean primaryLocked,
        boolean wearVisible,
        long createdAtMs,
        long updatedAtMs) {

    static final String ID_PREFIX = "veh_";

    VehicleProfile {
        vehicleId = sanitizeVehicleId(vehicleId);
        brandId = sanitizeBrandId(brandId);
        vehicleType = vehicleType == null ? VehicleType.CAR : vehicleType;
        displayName = GarageApp.normalizeVehicleName(
                (displayName == null || displayName.isBlank()) ? GarageApp.DEFAULT_VEHICLE_NAME : displayName);
        armedCardSignature = armedCardSignature == null ? "" : armedCardSignature.trim();
        armedPackSha256 = armedPackSha256 == null ? "" : armedPackSha256.trim();
        identityAnchor = identityAnchor == null ? VehicleIdentityAnchor.EMPTY : identityAnchor;
        if (primaryLocked) {
            primaryDefault = true;
        }
    }

    VehicleProfile(
            String vehicleId,
            String brandId,
            VehicleType vehicleType,
            String displayName,
            int appWidgetId,
            boolean armed,
            String armedCardSignature,
            int armedPackVersion,
            String armedPackSha256,
            VehicleIdentityAnchor identityAnchor,
            boolean primaryDefault,
            boolean primaryLocked,
            long createdAtMs,
            long updatedAtMs) {
        this(
                vehicleId,
                brandId,
                vehicleType,
                displayName,
                appWidgetId,
                armed,
                armedCardSignature,
                armedPackVersion,
                armedPackSha256,
                identityAnchor,
                primaryDefault,
                primaryLocked,
                true,
                createdAtMs,
                updatedAtMs);
    }

    VehicleProfile(
            String vehicleId,
            String brandId,
            VehicleType vehicleType,
            String displayName,
            int appWidgetId,
            boolean armed,
            String armedCardSignature,
            int armedPackVersion,
            String armedPackSha256,
            VehicleIdentityAnchor identityAnchor,
            boolean primaryDefault,
            long createdAtMs,
            long updatedAtMs) {
        this(
                vehicleId,
                brandId,
                vehicleType,
                displayName,
                appWidgetId,
                armed,
                armedCardSignature,
                armedPackVersion,
                armedPackSha256,
                identityAnchor,
                primaryDefault,
                false,
                createdAtMs,
                updatedAtMs);
    }

    static String newRandomVehicleId() {
        String hex = UUID.randomUUID().toString().replace("-", "").toLowerCase(Locale.ROOT);
        return ID_PREFIX + hex.substring(0, 8);
    }

    static String deterministicMigratedId(String brandId) {
        String cleaned = sanitizeBrandId(brandId).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
        if (cleaned.isEmpty()) cleaned = "default";
        return ID_PREFIX + cleaned;
    }

    static String sanitizeVehicleId(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return newRandomVehicleId();
        }
        String cleaned = raw.trim().replaceAll("[^A-Za-z0-9_-]", "_");
        return cleaned.isEmpty() ? newRandomVehicleId() : cleaned;
    }

    static String sanitizeBrandId(String raw) {
        if (raw == null || raw.trim().isEmpty()) return BrandConfig.GALAXY.id;
        String cleaned = raw.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_-]", "_");
        return cleaned.isEmpty() ? BrandConfig.GALAXY.id : cleaned;
    }

    boolean hasBoundWidget() {
        return appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID;
    }

    /**
     * Evaluates whether this vehicle's saved authorization remains valid for automatic {@code Armed}
     * restoration upon switching back to this vehicle.
     */
    boolean canRestoreArmedState(
            BrandConfig brand,
            int liveWidgetId,
            String liveCardSignature,
            boolean officialAppMatched) {
        if (!armed || brand == null || brand.readOnly()) return false;
        if (!brand.id.equals(brandId)) return false;
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID || appWidgetId != liveWidgetId) {
            return false;
        }
        if (brand.external()) {
            BrandPack pack = brand.pack;
            if (!officialAppMatched || pack == null || !pack.hasVerifiedPayload()) return false;
            if (armedPackVersion < 1 || armedPackVersion != pack.version()) return false;
            if (armedPackSha256.isEmpty() || !armedPackSha256.equals(pack.payloadSha256())) return false;
        }
        if (!armedCardSignature.isEmpty() && liveCardSignature != null && !liveCardSignature.isEmpty()) {
            if (!GalaxyWidgets.sameAppVersionAndCarImage(armedCardSignature, liveCardSignature)
                    && !Objects.equals(
                            VehicleIdentityAnchor.normalizePixelFingerprint(armedCardSignature),
                            VehicleIdentityAnchor.normalizePixelFingerprint(liveCardSignature))) {
                return false;
            }
        }
        return true;
    }

    VehicleProfile withDisplayName(String nextName, long nowMs) {
        return new VehicleProfile(
                vehicleId, brandId, vehicleType, nextName, appWidgetId,
                armed, armedCardSignature, armedPackVersion, armedPackSha256,
                identityAnchor, primaryDefault, primaryLocked, wearVisible, createdAtMs, nowMs);
    }

    VehicleProfile withWidgetAndAuthorization(
            int nextWidgetId,
            boolean nextArmed,
            String nextCardSignature,
            int nextPackVersion,
            String nextPackSha256,
            VehicleIdentityAnchor nextAnchor,
            long nowMs) {
        return new VehicleProfile(
                vehicleId,
                brandId,
                vehicleType,
                displayName,
                nextWidgetId,
                nextArmed,
                nextCardSignature,
                nextPackVersion,
                nextPackSha256,
                nextAnchor == null ? identityAnchor : nextAnchor,
                primaryDefault,
                primaryLocked,
                wearVisible,
                createdAtMs,
                nowMs);
    }

    VehicleProfile withIdentityAnchor(VehicleIdentityAnchor nextAnchor, long nowMs) {
        return new VehicleProfile(
                vehicleId,
                brandId,
                vehicleType,
                displayName,
                appWidgetId,
                armed,
                armedCardSignature,
                armedPackVersion,
                armedPackSha256,
                nextAnchor == null ? VehicleIdentityAnchor.EMPTY : nextAnchor,
                primaryDefault,
                primaryLocked,
                wearVisible,
                createdAtMs,
                nowMs);
    }

    VehicleProfile withPrimaryDefault(boolean isDefault, long nowMs) {
        boolean nextLocked = isDefault && this.primaryLocked;
        if (this.primaryDefault == isDefault && this.primaryLocked == nextLocked) return this;
        return new VehicleProfile(
                vehicleId, brandId, vehicleType, displayName, appWidgetId,
                armed, armedCardSignature, armedPackVersion, armedPackSha256,
                identityAnchor, isDefault, nextLocked, wearVisible, createdAtMs, nowMs);
    }

    VehicleProfile withPrimaryLocked(boolean locked, long nowMs) {
        boolean nextPrimary = locked || this.primaryDefault;
        if (this.primaryLocked == locked && this.primaryDefault == nextPrimary) return this;
        return new VehicleProfile(
                vehicleId, brandId, vehicleType, displayName, appWidgetId,
                armed, armedCardSignature, armedPackVersion, armedPackSha256,
                identityAnchor, nextPrimary, locked, wearVisible, createdAtMs, nowMs);
    }

    VehicleProfile withVehicleType(VehicleType nextType, long nowMs) {
        if (nextType == null || this.vehicleType == nextType) return this;
        return new VehicleProfile(
                vehicleId, brandId, nextType, displayName, appWidgetId,
                armed, armedCardSignature, armedPackVersion, armedPackSha256,
                identityAnchor, primaryDefault, primaryLocked, wearVisible, createdAtMs, nowMs);
    }

    VehicleProfile withWearVisible(boolean nextVisible, long nowMs) {
        if (this.wearVisible == nextVisible) return this;
        return new VehicleProfile(
                vehicleId, brandId, vehicleType, displayName, appWidgetId,
                armed, armedCardSignature, armedPackVersion, armedPackSha256,
                identityAnchor, primaryDefault, primaryLocked, nextVisible, createdAtMs, nowMs);
    }

    JSONObject toJson() throws JSONException {
        return new JSONObject()
                .put("vehicleId", vehicleId)
                .put("brandId", brandId)
                .put("vehicleType", vehicleType.id)
                .put("displayName", displayName)
                .put("appWidgetId", appWidgetId)
                .put("armed", armed)
                .put("armedCardSignature", armedCardSignature)
                .put("armedPackVersion", armedPackVersion)
                .put("armedPackSha256", armedPackSha256)
                .put("identityAnchor", identityAnchor.toJson())
                .put("primaryDefault", primaryDefault)
                .put("primaryLocked", primaryLocked)
                .put("wearVisible", wearVisible)
                .put("createdAtMs", createdAtMs)
                .put("updatedAtMs", updatedAtMs);
    }

    static VehicleProfile fromJson(JSONObject json) throws JSONException {
        if (json == null) throw new JSONException("Empty vehicle profile JSON");
        String id = json.getString("vehicleId");
        String brandId = json.getString("brandId");
        VehicleType type = VehicleType.fromIdOrDefault(json.optString("vehicleType", VehicleType.CAR.id));
        String name = json.optString("displayName", GarageApp.DEFAULT_VEHICLE_NAME);
        int widgetId = json.optInt("appWidgetId", AppWidgetManager.INVALID_APPWIDGET_ID);
        boolean armed = json.optBoolean("armed", false);
        String cardSig = json.optString("armedCardSignature", "");
        int packVer = json.optInt("armedPackVersion", ControlPolicy.AuthorizationRecord.NO_PACK_VERSION);
        String packSha = json.optString("armedPackSha256", "");
        VehicleIdentityAnchor anchor = VehicleIdentityAnchor.fromJson(json.optJSONObject("identityAnchor"));
        boolean primaryLocked = json.optBoolean("primaryLocked", false);
        boolean primaryDefault = primaryLocked || json.optBoolean("primaryDefault", false);
        boolean wearVisible = json.optBoolean("wearVisible", true);
        long createdAt = json.optLong("createdAtMs", 0L);
        long updatedAt = json.optLong("updatedAtMs", createdAt);
        return new VehicleProfile(
                id, brandId, type, name, widgetId, armed, cardSig, packVer, packSha,
                anchor, primaryDefault, primaryLocked, wearVisible, createdAt, updatedAt);
    }
}
