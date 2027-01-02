package com.otrong.carcontrol.phone;

import android.appwidget.AppWidgetManager;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Unified multi-vehicle archive store keyed by {@code vehicleId}, providing:
 * <ul>
 *   <li>Idempotent, non-destructive first-launch migration from legacy {@code brandProfile.v1.<brandId>}
 *       and active single-brand preferences (retaining all {@code brandProfile.v1.<brandId>} keys for
 *       instant rollback safety per Section 5.2 / 5.3 of the integration plan);</li>
 *   <li>Per-vehicle isolation of {@code appWidgetId}, widget slot bindings, Bluetooth key profiles,
 *       unlock plans, confirmation preferences, custom car images, wearable dial settings, and
 *       authorization records ({@code armedCardSignature}, {@code armedPackVersion}, {@code armedPackSha256});</li>
 *   <li>Non-disarming vehicle switch: switching away preserves the outgoing vehicle's {@code Armed}
 *       authorization in its {@code vehicleProfile.v2.<vehicleId>} archive and automatically restores
 *       {@code Armed} upon switching back whenever its widget ID and signed brand-pack SHA-256 match;</li>
 *   <li>Session confirmation tracking for {@link VehicleIdentityAnchor.Tier#GLOBAL_FOLLOWER_IDENTICAL}
 *       (same-brand twin global-follower cards).</li>
 * </ul>
 */
final class VehicleProfileStore {
    static final String PROFILE_PREFIX = "vehicleProfile.v2.";
    static final String ORDER_KEY = "vehicleProfile.v2.order";
    static final String ACTIVE_VEHICLE_KEY = "vehicleProfile.v2.activeId";
    static final String MIGRATED_V1_KEY = "vehicleProfile.v2.migratedFromV1";
    static final String DIAL_VEHICLE_PREFIX = "wear.dial.vehicle.v2.";
    static final String CACHE_VEHICLE_PREFIX = "wear.lastVehicle.v2.";

    private static final String BRAND_KEY = "brand";
    private static final String ARMED_CARD_ID = "armedCardId";
    private static final String ARMED_BRAND = "armedBrand";
    private static final String ARMED_PACK_VERSION = "armedPackVersion";
    private static final String ARMED_PACK_SHA256 = "armedPackSha256";
    private static final String ARMED_CARD_SIGNATURE = "armedCardSignature";
    private static final String MI_HOME_VOICE_LIVE_KEY = "miHomeVoiceEnabled";
    static final String MI_HOME_VOICE_FIELD = "miHomeVoice";
    static final String OPPO_VOICE_FIELD = "oppoVoice";
    private static final String VEHICLE_NAME_KEY = "vehicleName";
    private static final String QUICK_TILES_ENABLED = "quickTilesEnabled";
    private static final String PAUSE_WHILE_CHARGING = "bluetoothKey.pauseWhileCharging";
    private static final String SMART_NETWORK = "bluetoothKey.smartNetwork";
    private static final String NETWORK_SUPPRESSION_ENABLED = "bluetoothKey.networkSuppressionEnabled";
    private static final String NETWORK_SUPPRESSION_SSIDS = "bluetoothKey.networkSuppressionSsids";
    private static final String NETWORK_SUPPRESSION_MIN_DBM = "bluetoothKey.networkSuppressionMinDbm";

    private enum KeyType { STRING, BOOLEAN, INT }
    private record PrefKey(String name, KeyType type) {}

    private static final List<PrefKey> SHARED_VEHICLE_KEYS = List.of(
            new PrefKey(VEHICLE_NAME_KEY, KeyType.STRING),
            new PrefKey(QUICK_TILES_ENABLED, KeyType.BOOLEAN),
            new PrefKey(PAUSE_WHILE_CHARGING, KeyType.BOOLEAN),
            new PrefKey(SMART_NETWORK, KeyType.BOOLEAN),
            new PrefKey(NETWORK_SUPPRESSION_ENABLED, KeyType.BOOLEAN),
            new PrefKey(NETWORK_SUPPRESSION_SSIDS, KeyType.STRING),
            new PrefKey(NETWORK_SUPPRESSION_MIN_DBM, KeyType.INT));

    private static final List<PrefKey> GALAXY_KEY_PREFS = List.of(
            new PrefKey("galaxyProximity.card", KeyType.INT),
            new PrefKey("galaxyProximity.signature", KeyType.STRING),
            new PrefKey("galaxyProximity.device", KeyType.STRING),
            new PrefKey("galaxyProximity.deviceName", KeyType.STRING),
            new PrefKey("galaxyProximity.confirmedAddresses", KeyType.STRING),
            new PrefKey("galaxyProximity.reviewedReturnPeers", KeyType.STRING),
            new PrefKey(GalaxyProximity.CAR_AUDIO_ADDRESS, KeyType.STRING),
            new PrefKey(GalaxyProximity.CAR_AUDIO_NAME, KeyType.STRING),
            new PrefKey("galaxyProximity.unlock", KeyType.BOOLEAN),
            new PrefKey("galaxyProximity.lock", KeyType.BOOLEAN),
            new PrefKey("galaxyProximity.preferNotification", KeyType.BOOLEAN),
            new PrefKey("galaxyProximity.sharedWakeOfficial", KeyType.BOOLEAN),
            new PrefKey("galaxyProximity.wakeOfficial", KeyType.BOOLEAN),
            new PrefKey(GalaxyProximity.WAKE_OFFICIAL_USER_SET, KeyType.BOOLEAN),
            new PrefKey("galaxyProximity.pocketUnlock", KeyType.INT),
            new PrefKey("galaxyProximity.noticeDismissed", KeyType.BOOLEAN),
            new PrefKey("galaxyProximity.nearQuickNotice", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.placeProfiles", KeyType.STRING),
            new PrefKey("galaxyUnlock.defaultDbm", KeyType.INT),
            new PrefKey("galaxyUnlock.defaultEnabled", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.defaultPocketUnlock", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.defaultLockDbm", KeyType.INT),
            new PrefKey("galaxyUnlock.defaultLockEnabled", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.defaultPauseWhenPlugged", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.defaultPreferNotification", KeyType.BOOLEAN),
            new PrefKey("galaxyWash.minutes", KeyType.INT),
            new PrefKey("galaxyProximity.monitoring", KeyType.BOOLEAN),
            new PrefKey(GalaxyProximity.RESUME_ON_ARM, KeyType.BOOLEAN));

    private static final List<PrefKey> LYNK_KEY_PREFS = List.of(
            new PrefKey("lynkKeyAddress", KeyType.STRING),
            new PrefKey("lynkReviewedPeerName", KeyType.STRING),
            new PrefKey(LynkKeyAutomation.MATCH_MODE, KeyType.STRING),
            new PrefKey("lynkOwnerReviewedAddressesV2", KeyType.STRING),
            new PrefKey("lynkKeyConfirmedAddresses", KeyType.STRING),
            new PrefKey(LynkKeyAutomation.CAR_AUDIO_ADDRESS, KeyType.STRING),
            new PrefKey(LynkKeyAutomation.CAR_AUDIO_NAME, KeyType.STRING),
            new PrefKey("lynkKeyWidgetId", KeyType.INT),
            new PrefKey("lynkKeyWidgetSignature", KeyType.STRING),
            new PrefKey("lynkKeyAutoUnlock", KeyType.BOOLEAN),
            new PrefKey("lynkKeyAutoLock", KeyType.BOOLEAN),
            new PrefKey(LynkKeyAutomation.NEAR_QUICK_NOTICE, KeyType.BOOLEAN),
            new PrefKey(LynkKeyAutomation.NOTICE_DISMISSED, KeyType.BOOLEAN),
            new PrefKey("lynkKeySharedAllowWake", KeyType.BOOLEAN),
            new PrefKey("lynkReviewedKeyAllowWake", KeyType.BOOLEAN),
            new PrefKey("lynkKeyPocketUnlock", KeyType.INT),
            new PrefKey("lynkKeyMonitoringEnabled", KeyType.BOOLEAN),
            new PrefKey(LynkKeyAutomation.RESUME_ON_ARM, KeyType.BOOLEAN));

    private static final List<PrefKey> PLAN_PREFS = List.of(
            new PrefKey("galaxyUnlock.placeProfiles", KeyType.STRING),
            new PrefKey("galaxyUnlock.defaultDbm", KeyType.INT),
            new PrefKey("galaxyUnlock.defaultEnabled", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.defaultPocketUnlock", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.defaultLockDbm", KeyType.INT),
            new PrefKey("galaxyUnlock.defaultLockEnabled", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.defaultPauseWhenPlugged", KeyType.BOOLEAN),
            new PrefKey("galaxyUnlock.defaultPreferNotification", KeyType.BOOLEAN));

    private static final List<PrefKey> GENERIC_KEY_PREFS = List.of(
            new PrefKey(GenericKeyAutomation.KEY_ADDRESS, KeyType.STRING),
            new PrefKey(GenericKeyAutomation.KEY_NAME, KeyType.STRING),
            new PrefKey(GenericKeyAutomation.KEY_MATCH_MODE, KeyType.STRING),
            new PrefKey(GenericKeyAutomation.KEY_SERVICE_UUID, KeyType.STRING),
            new PrefKey(GenericKeyAutomation.KEY_MANUFACTURER_ID, KeyType.INT),
            new PrefKey(GenericKeyAutomation.KEY_CONFIRMED_ADDRESSES, KeyType.STRING),
            new PrefKey(GenericKeyAutomation.KEY_CAR_AUDIO_ADDRESS, KeyType.STRING),
            new PrefKey(GenericKeyAutomation.KEY_CAR_AUDIO_NAME, KeyType.STRING),
            new PrefKey(GenericKeyAutomation.KEY_WIDGET_ID, KeyType.INT),
            new PrefKey(GenericKeyAutomation.KEY_WIDGET_SIGNATURE, KeyType.STRING),
            new PrefKey(GenericKeyAutomation.KEY_UNLOCK, KeyType.BOOLEAN),
            new PrefKey(GenericKeyAutomation.KEY_LOCK, KeyType.BOOLEAN),
            new PrefKey(GenericKeyAutomation.KEY_NEAR_QUICK_NOTICE, KeyType.BOOLEAN),
            new PrefKey(GenericKeyAutomation.KEY_NOTICE_DISMISSED, KeyType.BOOLEAN),
            new PrefKey(GenericKeyAutomation.KEY_POCKET_UNLOCK, KeyType.INT),
            new PrefKey(GenericKeyAutomation.KEY_PROBE_SENSITIVITY, KeyType.STRING),
            new PrefKey(GenericKeyAutomation.KEY_MONITORING, KeyType.BOOLEAN),
            new PrefKey(GenericKeyAutomation.KEY_RESUME_ON_ARM, KeyType.BOOLEAN),
            new PrefKey(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK, KeyType.BOOLEAN));

    record MigrationResult(boolean ranMigration, int migratedCount, String activeVehicleId) {}

    record SwitchVehicleResult(
            VehicleProfile previousVehicle,
            VehicleProfile targetVehicle,
            boolean restoredArmed,
            boolean requiresTwinSwitchConfirm) {}

    private final SharedPreferences prefs;
    private final SharedPreferences lynkPlanPrefs;
    private final SharedPreferences genericPlanPrefs;
    private final Set<String> sessionConfirmedTwinVehicles = new LinkedHashSet<>();
    private String manualOverrideVehicleId = "";
    private long manualOverrideAtMs = 0L;

    VehicleProfileStore(SharedPreferences prefs) {
        this(prefs, null, null);
    }

    VehicleProfileStore(
            SharedPreferences prefs,
            SharedPreferences lynkPlanPrefs,
            SharedPreferences genericPlanPrefs) {
        this.prefs = Objects.requireNonNull(prefs, "prefs");
        this.lynkPlanPrefs = lynkPlanPrefs;
        this.genericPlanPrefs = genericPlanPrefs;
    }

    static String profileKey(String vehicleId) {
        return PROFILE_PREFIX + VehicleProfile.sanitizeVehicleId(vehicleId);
    }

    static String dialVehicleKey(String vehicleId) {
        return DIAL_VEHICLE_PREFIX + VehicleProfile.sanitizeVehicleId(vehicleId);
    }

    static String cacheVehicleKey(String vehicleId) {
        return CACHE_VEHICLE_PREFIX + VehicleProfile.sanitizeVehicleId(vehicleId);
    }

    static boolean isMetadataKey(String key) {
        return ORDER_KEY.equals(key)
                || ACTIVE_VEHICLE_KEY.equals(key)
                || MIGRATED_V1_KEY.equals(key);
    }

    static boolean isVehicleRecordKey(String key) {
        return key != null && key.startsWith(PROFILE_PREFIX) && !isMetadataKey(key);
    }

    /**
     * Performs idempotent migration from {@code brandProfile.v1.<brandId>} snapshots and current
     * live single-brand preferences into {@code vehicleProfile.v2.<vehicleId>} records.
     *
     * <p>Rollback guarantee: never deletes {@code brandProfile.v1.<brandId>} keys; if a corrupted
     * legacy snapshot is encountered, skips or preserves safely without throwing.
     */
    MigrationResult migrateFromV1IfNeeded(List<BrandConfig> availableBrands, CustomCarImageStore imageStore, long nowMs) {
        List<BrandConfig> catalog = (availableBrands == null || availableBrands.isEmpty())
                ? BrandConfig.options()
                : availableBrands;
        Map<String, BrandConfig> brandById = new LinkedHashMap<>();
        for (BrandConfig b : BrandConfig.options()) {
            brandById.put(b.id, b);
        }
        for (BrandConfig b : catalog) {
            if (b != null) brandById.put(b.id, b);
        }

        if (prefs.getBoolean(MIGRATED_V1_KEY, false)) {
            List<VehicleProfile> existing = listVehicles();
            String activeId = activeVehicleId();
            if (!existing.isEmpty() && (activeId.isEmpty() || getVehicle(activeId) == null)) {
                VehicleProfile fallback = selectFallbackPrimary(existing);
                activeId = fallback.vehicleId();
                prefs.edit().putString(ACTIVE_VEHICLE_KEY, activeId).apply();
            }
            return new MigrationResult(false, 0, activeId);
        }

        String liveBrandId = prefs.getString(BRAND_KEY, "").trim();
        Map<String, ?> all = safeGetAll(prefs);
        LinkedHashSet<String> candidateBrandIds = new LinkedHashSet<>();
        if (!liveBrandId.isEmpty() && brandById.containsKey(liveBrandId)) {
            candidateBrandIds.add(liveBrandId);
        }
        for (String key : all.keySet()) {
            if (key != null && key.startsWith(BrandProfileStore.SNAPSHOT_PREFIX)) {
                String brandId = key.substring(BrandProfileStore.SNAPSHOT_PREFIX.length()).trim();
                if (!brandId.isEmpty()) {
                    candidateBrandIds.add(brandId);
                }
            }
        }
        for (BrandConfig b : brandById.values()) {
            if (b.id.equals(liveBrandId)) continue;
            if (BrandProfileStore.hasSavedProfile(prefs, lynkPlanPrefs, genericPlanPrefs, b)) {
                candidateBrandIds.add(b.id);
            }
        }

        SharedPreferences.Editor editor = prefs.edit();
        List<String> order = new ArrayList<>();
        String resolvedActiveVehicleId = "";
        int migratedCount = 0;

        for (String brandId : candidateBrandIds) {
            BrandConfig brandCfg = brandById.get(brandId);
            boolean isLiveActive = brandId.equals(liveBrandId);
            JSONObject v1Snapshot = readLegacyV1Snapshot(brandId);
            if (!isLiveActive && v1Snapshot == null && brandCfg != null
                    && !BrandProfileStore.hasSavedProfile(prefs, lynkPlanPrefs, genericPlanPrefs, brandCfg)) {
                continue;
            }
            if (!isLiveActive && v1Snapshot != null && brandCfg != null
                    && !BrandProfileStore.hasSavedProfile(prefs, lynkPlanPrefs, genericPlanPrefs, brandCfg)) {
                continue;
            }

            String vehicleId = VehicleProfile.deterministicMigratedId(brandId);
            VehicleType vehicleType = brandCfg != null ? brandCfg.vehicleType() : VehicleType.CAR;

            JSONObject payload = buildMigratedPayload(
                    vehicleId, brandId, brandCfg, vehicleType, isLiveActive, v1Snapshot, nowMs);
            if (payload == null) continue;

            editor.putString(profileKey(vehicleId), payload.toString());
            migrateDialAndCacheForVehicle(editor, vehicleId, brandId, payload.optJSONObject("meta"));
            if (imageStore != null) {
                imageStore.copyBrandImageToVehicleIfAbsent(brandId, vehicleId);
            }
            order.add(vehicleId);
            if (isLiveActive || resolvedActiveVehicleId.isEmpty()) {
                resolvedActiveVehicleId = vehicleId;
            }
            migratedCount++;
        }

        editor.putString(ORDER_KEY, new JSONArray(order).toString());
        if (!resolvedActiveVehicleId.isEmpty()) {
            editor.putString(ACTIVE_VEHICLE_KEY, resolvedActiveVehicleId);
            sessionConfirmedTwinVehicles.add(resolvedActiveVehicleId);
        }
        editor.putBoolean(MIGRATED_V1_KEY, true);
        editor.apply();
        return new MigrationResult(true, migratedCount, resolvedActiveVehicleId);
    }

    String activeVehicleId() {
        return prefs.getString(ACTIVE_VEHICLE_KEY, "").trim();
    }

    VehicleProfile activeVehicle() {
        String id = activeVehicleId();
        if (!id.isEmpty()) {
            VehicleProfile found = getVehicle(id);
            if (found != null) return found;
        }
        List<VehicleProfile> all = listVehicles();
        return all.isEmpty() ? null : all.get(0);
    }

    VehicleProfile getVehicle(String vehicleId) {
        if (vehicleId == null || vehicleId.isBlank()) return null;
        JSONObject envelope = readEnvelope(vehicleId);
        if (envelope == null) return null;
        JSONObject meta = envelope.optJSONObject("meta");
        if (meta == null) return null;
        try {
            return VehicleProfile.fromJson(meta);
        } catch (JSONException invalid) {
            return null;
        }
    }

    List<VehicleProfile> listVehicles() {
        Set<String> orderedIds = new LinkedHashSet<>(readOrderList());
        Map<String, VehicleProfile> discovered = new LinkedHashMap<>();
        for (String id : orderedIds) {
            VehicleProfile p = getVehicle(id);
            if (p != null) discovered.put(p.vehicleId(), p);
        }
        Map<String, ?> all = safeGetAll(prefs);
        List<String> extraKeys = new ArrayList<>();
        for (String key : all.keySet()) {
            if (isVehicleRecordKey(key)) {
                extraKeys.add(key.substring(PROFILE_PREFIX.length()));
            }
        }
        Collections.sort(extraKeys);
        for (String id : extraKeys) {
            if (!orderedIds.contains(id) && !discovered.containsKey(id)) {
                VehicleProfile p = getVehicle(id);
                if (p != null) discovered.put(p.vehicleId(), p);
            }
        }
        return List.copyOf(discovered.values());
    }

    /** One render or reply only. Never retain across vehicle changes or use to authorize actions. */
    static final class Fleet {
        static final Fleet EMPTY = new Fleet(List.of(), "");
        private record Follower(String brand, VehicleIdentityAnchor anchor) {}

        final List<VehicleProfile> vehicles;
        final VehicleProfile active;
        private final Map<String, VehicleProfile> byId = new LinkedHashMap<>();
        private final Map<String, Integer> brandCounts = new LinkedHashMap<>();
        private final Map<Follower, Integer> followerCounts = new LinkedHashMap<>();

        Fleet(List<VehicleProfile> vehicles, String activeId) {
            this.vehicles = List.copyOf(vehicles);
            for (VehicleProfile v : vehicles) {
                byId.put(v.vehicleId(), v);
                brandCounts.merge(v.brandId(), 1, Integer::sum);
                if (!v.identityAnchor().systemConfigurable()) {
                    followerCounts.merge(new Follower(v.brandId(), v.identityAnchor()), 1, Integer::sum);
                }
            }
            active = byId.getOrDefault(activeId, vehicles.isEmpty() ? null : vehicles.get(0));
        }

        String activeId() { return active == null ? "" : active.vehicleId(); }

        int brandCount(VehicleProfile v) { return brandCounts.getOrDefault(v.brandId(), 0); }

        boolean hasTwin(VehicleProfile v) {
            if (brandCount(v) < 2 || v.identityAnchor().systemConfigurable()) return false;
            VehicleProfile self = byId.get(v.vehicleId());
            boolean includesSelf = self != null && self.brandId().equals(v.brandId())
                    && self.identityAnchor().sharesIdenticalFollowerIdentityWith(v.identityAnchor());
            return followerCounts.getOrDefault(new Follower(v.brandId(), v.identityAnchor()), 0)
                    > (includesSelf ? 1 : 0);
        }
    }

    Fleet fleet() {
        return new Fleet(listVehicles(), activeVehicleId());
    }

    List<VehicleProfile> listVehiclesForBrand(String brandId) {
        if (brandId == null || brandId.isBlank()) return List.of();
        String norm = VehicleProfile.sanitizeBrandId(brandId);
        List<VehicleProfile> out = new ArrayList<>();
        for (VehicleProfile p : listVehicles()) {
            if (norm.equals(p.brandId())) out.add(p);
        }
        return List.copyOf(out);
    }

    /**
     * Registers a newly added vehicle (either a new brand or a second vehicle of an existing brand)
     * with an isolated {@code vehicleId}.
     */
    VehicleProfile createVehicle(
            BrandConfig brand,
            String requestedName,
            int appWidgetId,
            boolean makePrimaryDefault,
            long nowMs) {
        Objects.requireNonNull(brand, "brand");
        String vehicleId = VehicleProfile.newRandomVehicleId();
        List<VehicleProfile> existing = listVehicles();
        boolean isFirst = existing.isEmpty();
        String resolvedName = (requestedName == null || requestedName.isBlank())
                ? defaultDisplayNameForNewVehicle(brand, existing)
                : GarageApp.normalizeVehicleName(requestedName);
        VehicleProfile profile = new VehicleProfile(
                vehicleId,
                brand.id,
                brand.vehicleType(),
                resolvedName,
                appWidgetId,
                false,
                "",
                ControlPolicy.AuthorizationRecord.NO_PACK_VERSION,
                "",
                VehicleIdentityAnchor.EMPTY,
                isFirst || makePrimaryDefault,
                nowMs,
                nowMs);
        saveProfileMetaOnly(profile, makePrimaryDefault || isFirst, nowMs);
        appendToOrder(vehicleId);
        if (isFirst && activeVehicleId().isEmpty()) {
            prefs.edit().putString(ACTIVE_VEHICLE_KEY, vehicleId).apply();
        }
        return profile;
    }

    /**
     * Ensures an active {@link VehicleProfile} exists for {@code brand} when selecting or binding
     * a brand in single-car or newly added multi-car workflows.
     */
    VehicleProfile ensureVehicleForBrand(BrandConfig brand, boolean createAdditionalSameBrand, long nowMs) {
        if (brand == null) return null;
        if (!createAdditionalSameBrand) {
            VehicleProfile current = activeVehicle();
            if (current != null && brand.id.equals(current.brandId())) {
                if (current.vehicleType() != brand.vehicleType()) {
                    VehicleProfile synced = current.withVehicleType(brand.vehicleType(), nowMs);
                    saveProfileMetaOnly(synced, false, nowMs);
                    return synced;
                }
                return current;
            }
            List<VehicleProfile> sameBrand = listVehiclesForBrand(brand.id);
            if (!sameBrand.isEmpty()) {
                return sameBrand.get(0);
            }
        }
        return createVehicle(brand, "", AppWidgetManager.INVALID_APPWIDGET_ID, listVehicles().isEmpty(), nowMs);
    }

    void updateActiveAuthorization(
            BrandConfig brand,
            int widgetId,
            boolean armed,
            String cardSignature,
            VehicleIdentityAnchor anchor,
            long nowMs) {
        if (brand == null) return;
        VehicleProfile active = ensureVehicleForBrand(brand, false, nowMs);
        int packVer = (armed && brand.external() && brand.pack != null)
                ? brand.pack.version()
                : ControlPolicy.AuthorizationRecord.NO_PACK_VERSION;
        String packSha = (armed && brand.external() && brand.pack != null)
                ? brand.pack.payloadSha256()
                : "";
        String sig = armed ? (cardSignature == null ? "" : cardSignature) : "";
        VehicleIdentityAnchor nextAnchor = (anchor != null && !anchor.isEmpty())
                ? anchor
                : active.identityAnchor();
        VehicleProfile updated = active.withWidgetAndAuthorization(
                widgetId, armed, sig, packVer, packSha, nextAnchor, nowMs);
        saveLiveSnapshotForVehicle(updated, brand, nowMs);
        prefs.edit().putString(ACTIVE_VEHICLE_KEY, updated.vehicleId()).apply();
        if (armed) {
            sessionConfirmedTwinVehicles.add(updated.vehicleId());
        }
    }

    VehicleProfile renameVehicle(String vehicleId, String newDisplayName, long nowMs) {
        VehicleProfile target = getVehicle(vehicleId);
        if (target == null) return null;
        String normalized = GarageApp.normalizeVehicleName(newDisplayName);
        VehicleProfile updated = target.withDisplayName(normalized, nowMs);
        JSONObject envelope = readEnvelope(vehicleId);
        if (envelope == null) envelope = new JSONObject();
        try {
            envelope.put("schema", 2);
            envelope.put("meta", updated.toJson());
            JSONObject shared = envelope.optJSONObject("shared");
            if (shared == null) {
                shared = new JSONObject();
                envelope.put("shared", shared);
            }
            shared.put(VEHICLE_NAME_KEY, normalized);
            SharedPreferences.Editor editor = prefs.edit()
                    .putString(profileKey(updated.vehicleId()), envelope.toString());
            if (updated.vehicleId().equals(activeVehicleId())) {
                editor.putString(VEHICLE_NAME_KEY, normalized);
            }
            editor.apply();
        } catch (JSONException unexpected) {
            throw new IllegalStateException("Unable to rename vehicle profile", unexpected);
        }
        return updated;
    }

    VehicleProfile primaryDefaultVehicle() {
        List<VehicleProfile> all = listVehicles();
        for (VehicleProfile p : all) {
            if (p.primaryLocked()) return p;
        }
        for (VehicleProfile p : all) {
            if (p.primaryDefault()) return p;
        }
        return all.isEmpty() ? null : all.get(0);
    }

    VehicleProfile lockedPrimaryVehicle() {
        for (VehicleProfile p : listVehicles()) {
            if (p.primaryLocked()) return p;
        }
        return null;
    }

    boolean isPrimaryVehicleLocked() {
        return lockedPrimaryVehicle() != null;
    }

    /**
     * Evaluates whether an automated (non-manual) vehicle switch (such as Bluetooth proximity
     * or background suggestion) is permitted to switch away from the locked primary vehicle.
     */
    boolean canAutoSwitchActiveVehicle(String candidateVehicleId) {
        if (candidateVehicleId == null || candidateVehicleId.isBlank()) return false;
        VehicleProfile locked = lockedPrimaryVehicle();
        if (locked == null) return true;
        return locked.vehicleId().equals(candidateVehicleId.trim());
    }

    /**
     * Records an explicit manual vehicle switch (from Phone Garage or Wearable picker) so nearby
     * BLE broadcasts from an adjacent parked vehicle do not hijack focus back during the cooldown
     * window unless classic in-car Bluetooth audio actually connects.
     */
    void recordManualVehicleSwitch(String targetVehicleId, long nowMs) {
        if (targetVehicleId == null || targetVehicleId.isBlank()) return;
        this.manualOverrideVehicleId = targetVehicleId.trim();
        this.manualOverrideAtMs = nowMs;
    }

    void clearManualVehicleSwitchCooldown() {
        this.manualOverrideVehicleId = "";
        this.manualOverrideAtMs = 0L;
    }

    boolean canAutoSwitchActiveVehicle(String candidateVehicleId, long nowMs, boolean carAudioConnected) {
        if (!canAutoSwitchActiveVehicle(candidateVehicleId)) {
            return false;
        }
        String trimmed = candidateVehicleId.trim();
        if (!carAudioConnected
                && !manualOverrideVehicleId.isEmpty()
                && !manualOverrideVehicleId.equals(trimmed)
                && nowMs >= manualOverrideAtMs
                && (nowMs - manualOverrideAtMs) < WearVehicleSwitchProtocol.MANUAL_SWITCH_COOLDOWN_MS) {
            return false;
        }
        return true;
    }

    VehicleProfile setVehicleWearVisible(String vehicleId, boolean wearVisible, long nowMs) {
        VehicleProfile target = getVehicle(vehicleId);
        if (target == null) return null;
        VehicleProfile updated = target.withWearVisible(wearVisible, nowMs);
        if (!updated.equals(target)) {
            saveProfileMetaOnly(updated, false, nowMs);
        }
        return updated;
    }

    void setPrimaryDefaultVehicle(String vehicleId, long nowMs) {
        if (getVehicle(vehicleId) == null) return;
        List<VehicleProfile> all = listVehicles();
        for (VehicleProfile p : all) {
            boolean shouldBePrimary = p.vehicleId().equals(vehicleId);
            VehicleProfile updated = shouldBePrimary
                    ? p.withPrimaryDefault(true, nowMs)
                    : p.withPrimaryDefault(false, nowMs);
            if (!updated.equals(p)) {
                saveProfileMetaOnly(updated, false, nowMs);
            }
        }
    }

    void setPrimaryLocked(String vehicleId, boolean locked, long nowMs) {
        VehicleProfile target = getVehicle(vehicleId);
        if (target == null) return;
        List<VehicleProfile> all = listVehicles();
        for (VehicleProfile p : all) {
            boolean isTarget = p.vehicleId().equals(target.vehicleId());
            VehicleProfile updated;
            if (isTarget) {
                updated = locked
                        ? p.withPrimaryDefault(true, nowMs).withPrimaryLocked(true, nowMs)
                        : p.withPrimaryLocked(false, nowMs);
            } else {
                updated = locked
                        ? p.withPrimaryDefault(false, nowMs)
                        : p;
            }
            if (!updated.equals(p)) {
                saveProfileMetaOnly(updated, false, nowMs);
            }
        }
    }

    VehicleProfile recalibrateIdentityAnchor(String vehicleId, VehicleIdentityAnchor newAnchor, long nowMs) {
        VehicleProfile target = getVehicle(vehicleId);
        if (target == null) return null;
        VehicleProfile updated = target.withIdentityAnchor(newAnchor, nowMs);
        saveProfileMetaOnly(updated, false, nowMs);
        sessionConfirmedTwinVehicles.add(updated.vehicleId());
        return updated;
    }

    boolean moveVehicle(String vehicleId, int delta) {
        if (vehicleId == null || vehicleId.isBlank() || delta == 0) return false;
        List<VehicleProfile> list = listVehicles();
        List<String> ids = new ArrayList<>(list.size());
        int idx = -1;
        for (int i = 0; i < list.size(); i++) {
            String id = list.get(i).vehicleId();
            ids.add(id);
            if (id.equals(vehicleId)) idx = i;
        }
        int targetIdx = idx + delta;
        if (idx < 0 || targetIdx < 0 || targetIdx >= ids.size()) return false;
        Collections.swap(ids, idx, targetIdx);
        reorderVehicles(ids);
        return true;
    }

    void reorderVehicles(List<String> orderedIds) {
        if (orderedIds == null || orderedIds.isEmpty()) return;
        LinkedHashSet<String> valid = new LinkedHashSet<>();
        for (String id : orderedIds) {
            if (getVehicle(id) != null) valid.add(id);
        }
        for (VehicleProfile p : listVehicles()) {
            valid.add(p.vehicleId());
        }
        prefs.edit().putString(ORDER_KEY, new JSONArray(valid).toString()).apply();
    }

    boolean removeVehicle(String vehicleId, CustomCarImageStore imageStore) {
        VehicleProfile target = getVehicle(vehicleId);
        if (target == null) return false;
        boolean wasPrimary = target.primaryDefault() || target.primaryLocked();
        List<String> order = new ArrayList<>();
        for (VehicleProfile p : listVehicles()) {
            if (!p.vehicleId().equals(target.vehicleId())) {
                order.add(p.vehicleId());
            }
        }
        SharedPreferences.Editor editor = prefs.edit()
                .remove(profileKey(target.vehicleId()))
                .remove(dialVehicleKey(target.vehicleId()))
                .remove(cacheVehicleKey(target.vehicleId()))
                .remove(MiHomeCustomCommands.vehiclePrefKey(target.vehicleId()))
                .putString(ORDER_KEY, new JSONArray(order).toString());
        sessionConfirmedTwinVehicles.remove(target.vehicleId());
        String nextActive = activeVehicleId();
        if (target.vehicleId().equals(nextActive)) {
            VehicleProfile fallbackPrimary = null;
            for (String remainId : order) {
                VehicleProfile candidate = getVehicle(remainId);
                if (candidate != null && (candidate.primaryLocked() || candidate.primaryDefault())) {
                    fallbackPrimary = candidate;
                    break;
                }
            }
            nextActive = fallbackPrimary != null
                    ? fallbackPrimary.vehicleId()
                    : (order.isEmpty() ? "" : order.get(0));
            if (nextActive.isEmpty()) editor.remove(ACTIVE_VEHICLE_KEY);
            else editor.putString(ACTIVE_VEHICLE_KEY, nextActive);
        }
        editor.apply();
        if (wasPrimary && !order.isEmpty()) {
            boolean anyStillPrimary = false;
            for (VehicleProfile remain : listVehicles()) {
                if (remain.primaryDefault()) {
                    anyStillPrimary = true;
                    break;
                }
            }
            if (!anyStillPrimary) {
                String promoteId = !nextActive.isEmpty() && order.contains(nextActive) ? nextActive : order.get(0);
                setPrimaryDefaultVehicle(promoteId, System.currentTimeMillis());
            }
        }
        if (imageStore != null) {
            imageStore.clearVehicleImage(target.vehicleId());
        }
        return true;
    }

    /**
     * Switches the active cockpit vehicle from the current active vehicle to {@code targetVehicleId}
     * WITHOUT disarming the outgoing vehicle, and automatically restores {@code Armed} on the target
     * vehicle when its saved {@code appWidgetId} and signed {@code .brandpack} digest remain valid.
     */
    private static VehicleProfile selectFallbackPrimary(List<VehicleProfile> candidates) {
        for (VehicleProfile candidate : candidates) {
            if (candidate.primaryLocked() || candidate.primaryDefault()) {
                return candidate;
            }
        }
        return candidates.get(0);
    }

    private static BrandConfig resolveBrandFromCatalog(String brandId, List<BrandConfig> availableBrands) {
        if (availableBrands != null) {
            for (BrandConfig option : availableBrands) {
                if (option != null && option.id.equals(brandId)) {
                    return option;
                }
            }
        }
        for (BrandConfig builtin : BrandConfig.options()) {
            if (builtin.id.equals(brandId)) {
                return builtin;
            }
        }
        return null;
    }

    /**
     * Reconciles {@link ModuleSettings#brand()} and live brand-scoped preferences against the
     * authoritative active {@link VehicleProfile} in the garage so a single-vehicle or multi-vehicle
     * garage never boots or replies with a stale/deleted {@code brand} after an interrupted brand
     * removal, crash, or config backup restore.
     */
    VehicleProfile reconcileActiveBrand(
            ModuleSettings modules,
            List<BrandConfig> availableBrands,
            long nowMs) {
        List<VehicleProfile> all = listVehicles();
        if (all.isEmpty()) return null;
        VehicleProfile active = activeVehicle();
        if (active == null) {
            active = selectFallbackPrimary(all);
            prefs.edit().putString(ACTIVE_VEHICLE_KEY, active.vehicleId()).apply();
        }
        BrandConfig expectedBrand = resolveBrandFromCatalog(active.brandId(), availableBrands);
        if (expectedBrand == null) return active;
        if (modules != null && (!modules.hasBrand() || !expectedBrand.id.equals(modules.brand().id))) {
            modules.selectBrand(expectedBrand, true);
            boolean officialMatched = !expectedBrand.external() || expectedBrand.pack != null;
            boolean canRestoreArmed = active.canRestoreArmedState(
                    expectedBrand, active.appWidgetId(), "", officialMatched);
            restoreLivePrefsFromVehicle(active, expectedBrand, canRestoreArmed);
        }
        return active;
    }

    SwitchVehicleResult switchVehicle(
            String targetVehicleId,
            ModuleSettings modules,
            BrandConfig fromBrand,
            BrandConfig toBrand,
            boolean targetOfficialAppMatched,
            String targetLiveCardSignature,
            long nowMs) {
        return switchVehicle(
                activeVehicleId(),
                targetVehicleId,
                modules,
                fromBrand,
                toBrand,
                targetOfficialAppMatched,
                targetLiveCardSignature,
                nowMs);
    }

    SwitchVehicleResult switchVehicle(
            String explicitOutgoingVehicleId,
            String targetVehicleId,
            ModuleSettings modules,
            BrandConfig fromBrand,
            BrandConfig toBrand,
            boolean targetOfficialAppMatched,
            String targetLiveCardSignature,
            long nowMs) {
        Objects.requireNonNull(toBrand, "toBrand");
        String outgoingId = explicitOutgoingVehicleId == null ? "" : explicitOutgoingVehicleId.trim();
        VehicleProfile outgoing = outgoingId.isEmpty() ? null : getVehicle(outgoingId);
        if (outgoing != null && fromBrand != null
                && outgoing.brandId().equals(fromBrand.id)
                && !outgoing.vehicleId().equals(targetVehicleId)) {
            saveLiveSnapshotForVehicle(outgoing, fromBrand, nowMs);
        }

        VehicleProfile target = getVehicle(targetVehicleId);
        if (target == null) {
            target = ensureVehicleForBrand(toBrand, false, nowMs);
        } else if (target.vehicleType() != toBrand.vehicleType()) {
            target = target.withVehicleType(toBrand.vehicleType(), nowMs);
            saveProfileMetaOnly(target, false, nowMs);
        }

        if (modules != null) {
            modules.selectBrand(toBrand, true);
        }

        boolean switchedFromDifferentVehicle = outgoingId.isEmpty() || !outgoingId.equals(target.vehicleId());
        boolean sameBrandTwin = hasIdenticalFollowerSibling(target);
        if (sameBrandTwin && switchedFromDifferentVehicle) {
            sessionConfirmedTwinVehicles.remove(target.vehicleId());
        } else {
            sessionConfirmedTwinVehicles.add(target.vehicleId());
        }

        int candidateWidgetId = target.appWidgetId();
        boolean canRestoreArmed = target.canRestoreArmedState(
                toBrand,
                candidateWidgetId,
                targetLiveCardSignature,
                targetOfficialAppMatched);

        restoreLivePrefsFromVehicle(target, toBrand, canRestoreArmed);
        prefs.edit().putString(ACTIVE_VEHICLE_KEY, target.vehicleId()).apply();

        return new SwitchVehicleResult(
                outgoing,
                target,
                canRestoreArmed,
                sameBrandTwin && !sessionConfirmedTwinVehicles.contains(target.vehicleId()));
    }

    boolean isTwinSwitchConfirmed(String vehicleId) {
        return vehicleId != null && sessionConfirmedTwinVehicles.contains(vehicleId);
    }

    void confirmTwinSwitchForSession(String vehicleId) {
        if (vehicleId != null && !vehicleId.isBlank()) {
            sessionConfirmedTwinVehicles.add(vehicleId.trim());
        }
    }

    boolean hasIdenticalFollowerSibling(VehicleProfile target) {
        return target != null && fleet().hasTwin(target);
    }

    VehicleIdentityAnchor.Evaluation evaluateActiveAntiCrossover(
            VehicleProfile vehicle,
            BrandConfig brand,
            String liveOfficialVehicleText,
            String livePixelFingerprint,
            Set<String> liveCompatibleFingerprints,
            boolean hasSystemConfigure) {
        return evaluateActiveAntiCrossover(fleet(), vehicle, brand, liveOfficialVehicleText,
                livePixelFingerprint, liveCompatibleFingerprints, hasSystemConfigure);
    }

    VehicleIdentityAnchor.Evaluation evaluateActiveAntiCrossover(
            Fleet fleet,
            VehicleProfile vehicle,
            BrandConfig brand,
            String liveOfficialVehicleText,
            String livePixelFingerprint,
            Set<String> liveCompatibleFingerprints,
            boolean hasSystemConfigure) {
        if (vehicle == null) {
            return new VehicleIdentityAnchor.Evaluation(
                    VehicleIdentityAnchor.Tier.GLOBAL_FOLLOWER_DISTINCT,
                    VehicleIdentityAnchor.VerdictKind.ALLOW,
                    true,
                    true,
                    "");
        }
        boolean singleVehicleGarage = fleet.vehicles.size() <= 1;
        int sameBrandCount = fleet.brandCount(vehicle);
        boolean hasIdenticalSibling = fleet.hasTwin(vehicle);
        String appName = brand == null ? "官方 App" : brand.appName;
        VehicleIdentityAnchor currentAnchor = vehicle.identityAnchor();
        VehicleIdentityAnchor.Evaluation eval = currentAnchor.evaluate(
                sameBrandCount,
                hasIdenticalSibling,
                liveOfficialVehicleText,
                livePixelFingerprint,
                liveCompatibleFingerprints,
                hasSystemConfigure,
                isTwinSwitchConfirmed(vehicle.vehicleId()),
                appName,
                singleVehicleGarage);
        // Auto-heal drifted px_ car artwork or in-place renamed modelText (verified by matching px_)
        // on a single-vehicle garage so official App car renames and artwork updates refresh cleanly.
        if (singleVehicleGarage && sameBrandCount < 2 && eval.verdict() == VehicleIdentityAnchor.VerdictKind.ALLOW) {
            String normalizedLiveModel = VehicleIdentityAnchor.normalizeModelText(liveOfficialVehicleText);
            String normalizedLivePx = VehicleIdentityAnchor.normalizePixelFingerprint(livePixelFingerprint);
            String nextModel = !normalizedLiveModel.isEmpty() ? normalizedLiveModel : currentAnchor.modelText();
            String nextPx = !normalizedLivePx.isEmpty() ? normalizedLivePx : currentAnchor.pixelFingerprint();
            boolean nextSysCfg = hasSystemConfigure || currentAnchor.systemConfigurable();
            if (!nextModel.equals(currentAnchor.modelText())
                    || !nextPx.equals(currentAnchor.pixelFingerprint())
                    || nextSysCfg != currentAnchor.systemConfigurable()) {
                recalibrateIdentityAnchor(
                        vehicle.vehicleId(),
                        new VehicleIdentityAnchor(nextModel, nextPx, nextSysCfg),
                        System.currentTimeMillis());
            }
        }
        return eval;
    }

    VehicleIdentityAnchor.ProtectionDescriptor describeVehicleProtection(
            VehicleProfile vehicle,
            BrandConfig brand,
            boolean hasSystemConfigure,
            VehicleIdentityAnchor.Evaluation activeEvaluation) {
        return describeVehicleProtection(fleet(), vehicle, brand, hasSystemConfigure, activeEvaluation);
    }

    VehicleIdentityAnchor.ProtectionDescriptor describeVehicleProtection(
            Fleet fleet,
            VehicleProfile vehicle,
            BrandConfig brand,
            boolean hasSystemConfigure,
            VehicleIdentityAnchor.Evaluation activeEvaluation) {
        if (vehicle == null) {
            return VehicleIdentityAnchor.describeProtection(
                    null, 0, 0, false, false, null, brand == null ? "官方 App" : brand.appName);
        }
        int sameBrandCount = fleet.brandCount(vehicle);
        boolean hasIdenticalSibling = fleet.hasTwin(vehicle);
        VehicleIdentityAnchor.Evaluation resolvedEval = activeEvaluation;
        if (resolvedEval == null && sameBrandCount >= 2 && !hasSystemConfigure && !vehicle.identityAnchor().systemConfigurable()) {
            if ((hasIdenticalSibling || vehicle.identityAnchor().isEmpty()) && !isTwinSwitchConfirmed(vehicle.vehicleId())) {
                resolvedEval = new VehicleIdentityAnchor.Evaluation(
                        VehicleIdentityAnchor.Tier.GLOBAL_FOLLOWER_IDENTICAL,
                        VehicleIdentityAnchor.VerdictKind.REQUIRE_SWITCH_CONFIRMATION,
                        false,
                        false,
                        "确认已在" + (brand == null ? "官方 App" : brand.appName) + "切换至该车");
            }
        }
        return VehicleIdentityAnchor.describeProtection(
                vehicle,
                fleet.vehicles.size(),
                sameBrandCount,
                hasIdenticalSibling,
                hasSystemConfigure,
                resolvedEval,
                brand == null ? "官方 App" : brand.appName);
    }

    /**
     * Captures the current live preferences into {@code vehicleProfile.v2.<vehicleId>} WITHOUT
     * clearing live authorization keys (used during vehicle switch, backup export, and arm/disarm).
     */
    void saveLiveSnapshotForVehicle(VehicleProfile currentMeta, BrandConfig brand, long nowMs) {
        if (currentMeta == null || brand == null) return;
        try {
            int liveArmedCardId = prefs.getInt(ARMED_CARD_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
            String liveArmedBrand = prefs.getString(ARMED_BRAND, "");
            boolean liveIsArmedForThisBrand = liveArmedCardId != AppWidgetManager.INVALID_APPWIDGET_ID
                    && brand.id.equals(liveArmedBrand)
                    && (!currentMeta.hasBoundWidget() || currentMeta.appWidgetId() == liveArmedCardId);

            int resolvedWidgetId = currentMeta.hasBoundWidget()
                    ? currentMeta.appWidgetId()
                    : extractFirstCardId(prefs.getString(brand.cardsKey, "[]"));
            boolean resolvedArmed = liveIsArmedForThisBrand || currentMeta.armed();
            // If the live prefs belong to this exact active vehicle and were explicitly disarmed, respect disarmed.
            if (currentMeta.vehicleId().equals(activeVehicleId())) {
                resolvedArmed = liveIsArmedForThisBrand;
            }

            int resolvedPackVer = resolvedArmed
                    ? (liveIsArmedForThisBrand
                            ? prefs.getInt(ARMED_PACK_VERSION, currentMeta.armedPackVersion())
                            : currentMeta.armedPackVersion())
                    : ControlPolicy.AuthorizationRecord.NO_PACK_VERSION;
            String resolvedPackSha = resolvedArmed
                    ? (liveIsArmedForThisBrand
                            ? prefs.getString(ARMED_PACK_SHA256, currentMeta.armedPackSha256())
                            : currentMeta.armedPackSha256())
                    : "";
            String resolvedSig = resolvedArmed
                    ? prefs.getString(ARMED_CARD_SIGNATURE, currentMeta.armedCardSignature())
                    : "";
            String liveName = GarageApp.normalizeVehicleName(
                    prefs.getString(VEHICLE_NAME_KEY, currentMeta.displayName()));

            VehicleProfile syncedMeta = new VehicleProfile(
                    currentMeta.vehicleId(),
                    brand.id,
                    brand.vehicleType(),
                    liveName,
                    resolvedWidgetId,
                    resolvedArmed,
                    resolvedSig,
                    resolvedPackVer,
                    resolvedPackSha,
                    currentMeta.identityAnchor(),
                    currentMeta.primaryDefault(),
                    currentMeta.primaryLocked(),
                    currentMeta.wearVisible(),
                    currentMeta.createdAtMs() > 0L ? currentMeta.createdAtMs() : nowMs,
                    nowMs);

            JSONObject existing = readEnvelope(syncedMeta.vehicleId());
            JSONObject root = existing != null ? existing : new JSONObject();
            root.put("schema", 2);
            root.put("meta", syncedMeta.toJson());
            root.put("shared", captureKeys(prefs, SHARED_VEHICLE_KEYS));
            root.put("confirmations", captureConfirmations(prefs, brand.id));
            String singleCardArray = filterCardsJsonForWidget(
                    prefs.getString(brand.cardsKey, "[]"), syncedMeta.appWidgetId());
            root.put("cards", singleCardArray);
            boolean liveMiHome = !brand.readOnly()
                    && MiHomeVoice.supported(brand.namespace)
                    && prefs.getBoolean(MI_HOME_VOICE_LIVE_KEY, false);
            root.put(MI_HOME_VOICE_FIELD, liveMiHome);
            String oppoKey = "voice.oppo." + brand.id;
            if (prefs.contains(oppoKey)) {
                root.put(OPPO_VOICE_FIELD, prefs.getBoolean(oppoKey, false));
            }
            if (brand == BrandConfig.GALAXY) {
                root.put("brandKeys", captureKeys(prefs, GALAXY_KEY_PREFS));
            } else if (brand == BrandConfig.LYNKCO) {
                root.put("brandKeys", captureKeys(prefs, LYNK_KEY_PREFS));
                if (lynkPlanPrefs != null) {
                    root.put("lynkPlanKeys", captureKeys(lynkPlanPrefs, PLAN_PREFS));
                }
            } else {
                root.put("brandKeys", captureKeys(prefs, GENERIC_KEY_PREFS));
                if (genericPlanPrefs != null) {
                    root.put("genericPlanKeys", captureKeys(genericPlanPrefs, PLAN_PREFS));
                }
            }

            // Mirror dial config into per-vehicle dial key.
            String brandDial = prefs.getString(WearDialConfig.brandPrefKey(brand.id), "");
            SharedPreferences.Editor editor = prefs.edit()
                    .putString(profileKey(syncedMeta.vehicleId()), root.toString());
            if (!brandDial.isEmpty()) {
                editor.putString(dialVehicleKey(syncedMeta.vehicleId()), brandDial);
            } else {
                editor.remove(dialVehicleKey(syncedMeta.vehicleId()));
            }
            if (syncedMeta.hasBoundWidget()) {
                String legacyCache = prefs.getString(
                        "wear.lastVehicle.v1." + brand.id + "." + syncedMeta.appWidgetId(), "");
                if (!legacyCache.isEmpty()) {
                    editor.putString(cacheVehicleKey(syncedMeta.vehicleId()), legacyCache);
                }
            }
            editor.apply();
        } catch (JSONException unexpected) {
            throw new IllegalStateException("Unable to save vehicle profile snapshot", unexpected);
        }
    }

    /**
     * Saves display telemetry into the per-vehicle cache ({@code wear.lastVehicle.v2.<vehicleId>}),
     * gated by {@link VehicleIdentityAnchor.Evaluation#allowCacheWrite()} so Tier-2 / unconfirmed Tier-3
     * cross-vehicle frames never overwrite this vehicle's authentic cached range or lock state.
     */
    void saveVehicleTelemetryCache(
            String vehicleId,
            VehicleStatus reading,
            Map<CarAction, BrandAdapter.Control> controls,
            boolean allowCacheWrite) {
        if (!allowCacheWrite || vehicleId == null || vehicleId.isBlank() || reading == null || reading.updatedAt() <= 0L) {
            return;
        }
        try {
            String key = cacheVehicleKey(vehicleId);
            String previous = prefs.getString(key, "");
            JSONObject old = previous.isEmpty() ? null : new JSONObject(previous);
            if (old != null && old.has("vehicle")
                    && old.getJSONObject("vehicle").optLong("updatedAt") > reading.updatedAt()) {
                return;
            }
            JSONArray mapped = new JSONArray();
            JSONObject labels = new JSONObject();
            if (controls != null) {
                for (Map.Entry<CarAction, BrandAdapter.Control> entry : controls.entrySet()) {
                    String action = entry.getKey().id;
                    mapped.put(action);
                    String label = entry.getValue().slotLabel();
                    if (label != null && !label.isEmpty()) labels.put(action, label);
                }
            }
            JSONObject saved = new JSONObject()
                    .put("vehicleId", VehicleProfile.sanitizeVehicleId(vehicleId))
                    .put("vehicle", reading.json())
                    .put("mapped", mapped)
                    .put("controlLabels", labels);
            prefs.edit().putString(key, saved.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    VehicleStatus readCachedVehicleStatus(String vehicleId) {
        return readCachedVehicleStatus(null, vehicleId);
    }

    VehicleStatus readCachedVehicleStatus(Fleet fleet, String vehicleId) {
        if (vehicleId == null || vehicleId.isBlank()) return VehicleStatus.EMPTY;
        String raw = prefs.getString(cacheVehicleKey(vehicleId), "");
        if (raw == null || raw.isEmpty()) {
            VehicleProfile profile = fleet == null ? getVehicle(vehicleId) : fleet.byId.get(vehicleId);
            if (profile != null && profile.hasBoundWidget()) {
                raw = prefs.getString(
                        "wear.lastVehicle.v1." + profile.brandId() + "." + profile.appWidgetId(), "");
            }
        }
        if (raw == null || raw.isEmpty()) return VehicleStatus.EMPTY;
        try {
            JSONObject obj = new JSONObject(raw);
            JSONObject v = obj.optJSONObject("vehicle");
            if (v == null) return VehicleStatus.EMPTY;
            return new VehicleStatus(
                    readNullableInt(v, "totalKm"),
                    readNullableInt(v, "electricKm"),
                    readNullableInt(v, "fuelKm"),
                    readNullableInt(v, "electricPercent"),
                    readNullableInt(v, "fuelPercent"),
                    v.optString("motion", ""),
                    v.optLong("updatedAt", 0L),
                    v.optString("updatedLabel", ""));
        } catch (JSONException invalid) {
            return VehicleStatus.EMPTY;
        }
    }

    Set<CarAction> readCachedQuickTileActions(Fleet fleet, String vehicleId, BrandConfig brand) {
        if (vehicleId == null || vehicleId.isBlank() || brand == null || brand.readOnly()) {
            return Collections.emptySet();
        }
        String raw = prefs.getString(cacheVehicleKey(vehicleId), "");
        if (raw == null || raw.isEmpty()) {
            VehicleProfile profile = fleet == null ? getVehicle(vehicleId) : fleet.byId.get(vehicleId);
            if (profile != null && profile.hasBoundWidget()) {
                raw = prefs.getString(
                        "wear.lastVehicle.v1." + profile.brandId() + "." + profile.appWidgetId(), "");
            }
        }
        return parseCachedQuickTileActionsJson(raw, brand);
    }

    static Set<CarAction> parseCachedQuickTileActionsJson(String rawJson, BrandConfig brand) {
        if (rawJson == null || rawJson.isBlank() || brand == null || brand.readOnly()) {
            return Collections.emptySet();
        }
        try {
            JSONObject obj = new JSONObject(rawJson);
            JSONArray mapped = obj.optJSONArray("mapped");
            if (mapped == null || mapped.length() == 0) {
                return Collections.emptySet();
            }
            JSONObject labels = obj.optJSONObject("controlLabels");
            Map<CarAction, BrandAdapter.Control> syntheticRaw = new LinkedHashMap<>();
            BrandAdapter.Target placeholderTarget = new BrandAdapter.Target(
                    brand.brand, 1, 1L, "cached_slot", "cached_fp", "缓存", "", null, null, 0L);
            for (int i = 0; i < mapped.length(); i++) {
                String actionId = mapped.optString(i, "").trim();
                if (actionId.isEmpty()) continue;
                CarAction rawAction = CarAction.fromId(actionId);
                if (rawAction == null) continue;
                String slotLabel = labels == null ? "" : labels.optString(actionId, "");
                if ("待验证".equals(slotLabel)) continue;
                syntheticRaw.put(rawAction, new BrandAdapter.Control(placeholderTarget, "", "", slotLabel));
            }
            return QuickTiles.collectAddableActionSet(brand, syntheticRaw);
        } catch (JSONException invalid) {
            return Collections.emptySet();
        }
    }

    boolean isVehicleVoiceEnabled(
            String vehicleId,
            BrandConfig brand,
            ModuleRegistry.Voice source) {
        if (vehicleId == null || vehicleId.isBlank() || brand == null || brand.readOnly() || source == null) {
            return false;
        }
        if (source == ModuleRegistry.Voice.MI_HOME && !MiHomeVoice.supported(brand.namespace)) {
            return false;
        }
        String sanitizedId = VehicleProfile.sanitizeVehicleId(vehicleId);
        if (sanitizedId.equals(activeVehicleId())) {
            String liveKey = source == ModuleRegistry.Voice.MI_HOME
                    ? MI_HOME_VOICE_LIVE_KEY
                    : ("voice.oppo." + brand.id);
            return prefs.getBoolean(liveKey, false);
        }
        JSONObject envelope = readEnvelope(sanitizedId);
        if (envelope == null) return false;
        if (source == ModuleRegistry.Voice.MI_HOME) {
            return envelope.optBoolean(MI_HOME_VOICE_FIELD, false);
        }
        return envelope.has(OPPO_VOICE_FIELD) && envelope.optBoolean(OPPO_VOICE_FIELD, false);
    }

    void persistVehicleVoiceEnabled(
            String vehicleId,
            BrandConfig brand,
            ModuleRegistry.Voice source,
            boolean enabled) {
        if (vehicleId == null || vehicleId.isBlank() || brand == null || source == null) return;
        VehicleProfile target = getVehicle(vehicleId);
        if (target == null) return;
        JSONObject envelope = readEnvelope(target.vehicleId());
        if (envelope == null) return;
        try {
            String field = source == ModuleRegistry.Voice.MI_HOME ? MI_HOME_VOICE_FIELD : OPPO_VOICE_FIELD;
            envelope.put(field, !brand.readOnly() && enabled);
            prefs.edit().putString(profileKey(target.vehicleId()), envelope.toString()).apply();
        } catch (JSONException unexpected) {
            throw new IllegalStateException("Unable to persist per-vehicle voice state", unexpected);
        }
    }

    static String sanitizeVehicleSnapshotForBackup(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) return "";
        try {
            JSONObject envelope = new JSONObject(rawJson);
            envelope.remove("cards");
            envelope.remove(MI_HOME_VOICE_FIELD);
            JSONObject meta = envelope.optJSONObject("meta");
            if (meta != null) {
                meta.put("appWidgetId", AppWidgetManager.INVALID_APPWIDGET_ID);
                meta.put("armed", false);
                meta.put("armedCardSignature", "");
                meta.put("armedPackVersion", ControlPolicy.AuthorizationRecord.NO_PACK_VERSION);
                meta.put("armedPackSha256", "");
            }
            JSONObject brandKeys = envelope.optJSONObject("brandKeys");
            if (brandKeys != null) {
                brandKeys.remove("galaxyProximity.card");
                brandKeys.remove("galaxyProximity.monitoring");
                brandKeys.remove(GalaxyProximity.RESUME_ON_ARM);
                brandKeys.remove("lynkKeyWidgetId");
                brandKeys.remove("lynkKeyMonitoringEnabled");
                brandKeys.remove(LynkKeyAutomation.RESUME_ON_ARM);
                brandKeys.remove(GenericKeyAutomation.KEY_WIDGET_ID);
                brandKeys.remove(GenericKeyAutomation.KEY_MONITORING);
                brandKeys.remove(GenericKeyAutomation.KEY_RESUME_ON_ARM);
                brandKeys.remove(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK);
            }
            return envelope.toString();
        } catch (JSONException corrupt) {
            return "";
        }
    }

    // --- Internal Helpers ---

    private void restoreLivePrefsFromVehicle(
            VehicleProfile target,
            BrandConfig toBrand,
            boolean restoreArmedState) {
        SharedPreferences.Editor editor = prefs.edit();
        JSONObject envelope = readEnvelope(target.vehicleId());

        if (envelope == null) {
            for (PrefKey key : SHARED_VEHICLE_KEYS) editor.remove(key.name());
            editor.putString(VEHICLE_NAME_KEY, target.displayName());
            editor.remove("voice.oppo." + toBrand.id);
            if (toBrand != BrandConfig.GALAXY && toBrand != BrandConfig.LYNKCO) {
                for (PrefKey key : GENERIC_KEY_PREFS) editor.remove(key.name());
                if (genericPlanPrefs != null) {
                    SharedPreferences.Editor planEd = genericPlanPrefs.edit();
                    for (PrefKey key : PLAN_PREFS) planEd.remove(key.name());
                    planEd.apply();
                }
            }
        } else {
            restoreKeys(editor, envelope.optJSONObject("shared"), SHARED_VEHICLE_KEYS, true);
            editor.putString(VEHICLE_NAME_KEY, target.displayName());
            String savedVehicleCards = envelope.optString("cards", "[]");
            String mergedCards = mergeTargetCardFirst(
                    prefs.getString(toBrand.cardsKey, "[]"),
                    savedVehicleCards,
                    target.appWidgetId());
            editor.putString(toBrand.cardsKey, mergedCards);
            if (envelope.has(OPPO_VOICE_FIELD)) {
                editor.putBoolean("voice.oppo." + toBrand.id, envelope.optBoolean(OPPO_VOICE_FIELD, false));
            } else {
                editor.remove("voice.oppo." + toBrand.id);
            }
            restoreConfirmations(editor, envelope.optJSONObject("confirmations"), toBrand.id);
            if (toBrand == BrandConfig.GALAXY) {
                restoreKeys(editor, envelope.optJSONObject("brandKeys"), GALAXY_KEY_PREFS, true);
            } else if (toBrand == BrandConfig.LYNKCO) {
                restoreKeys(editor, envelope.optJSONObject("brandKeys"), LYNK_KEY_PREFS, true);
                if (lynkPlanPrefs != null) {
                    SharedPreferences.Editor planEd = lynkPlanPrefs.edit();
                    restoreKeys(planEd, envelope.optJSONObject("lynkPlanKeys"), PLAN_PREFS, true);
                    planEd.apply();
                }
            } else {
                restoreKeys(editor, envelope.optJSONObject("brandKeys"), GENERIC_KEY_PREFS, true);
                if (genericPlanPrefs != null) {
                    SharedPreferences.Editor planEd = genericPlanPrefs.edit();
                    restoreKeys(planEd, envelope.optJSONObject("genericPlanKeys"), PLAN_PREFS, true);
                    planEd.apply();
                }
            }
        }

        // Sync per-vehicle wearable dial setting into active brand dial key.
        String vehicleDial = prefs.getString(dialVehicleKey(target.vehicleId()), "");
        if (!vehicleDial.isEmpty()) {
            editor.putString(WearDialConfig.brandPrefKey(toBrand.id), vehicleDial);
        } else {
            editor.remove(WearDialConfig.brandPrefKey(toBrand.id));
        }

        // Clear temporary wash timer and inactive-engine monitoring flags across vehicle switch;
        // preserve the target vehicle's own monitoring intent when armed state is automatically restored.
        editor.remove("galaxyWash.until");
        JSONObject savedBrandKeys = envelope == null ? null : envelope.optJSONObject("brandKeys");
        if (toBrand == BrandConfig.GALAXY) {
            editor.remove("lynkKeyMonitoringEnabled")
                    .remove(LynkKeyAutomation.RESUME_ON_ARM)
                    .remove(GenericKeyAutomation.KEY_MONITORING)
                    .remove(GenericKeyAutomation.KEY_RESUME_ON_ARM)
                    .remove(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK);
            if (!restoreArmedState) {
                boolean archivedGalaxyMon = savedBrandKeys != null
                        && savedBrandKeys.optBoolean("galaxyProximity.monitoring", false);
                if (archivedGalaxyMon || prefs.contains("galaxyProximity.monitoring")) {
                    editor.putBoolean("galaxyProximity.monitoring", false);
                }
                if (archivedGalaxyMon) {
                    editor.putBoolean(GalaxyProximity.RESUME_ON_ARM, true);
                }
            }
        } else if (toBrand == BrandConfig.LYNKCO) {
            editor.remove("galaxyProximity.monitoring")
                    .remove(GalaxyProximity.RESUME_ON_ARM)
                    .remove(GenericKeyAutomation.KEY_MONITORING)
                    .remove(GenericKeyAutomation.KEY_RESUME_ON_ARM)
                    .remove(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK);
            if (!restoreArmedState) {
                boolean archivedLynkMon = savedBrandKeys != null
                        && savedBrandKeys.optBoolean("lynkKeyMonitoringEnabled", false);
                editor.remove("lynkKeyMonitoringEnabled");
                if (archivedLynkMon) {
                    editor.putBoolean(LynkKeyAutomation.RESUME_ON_ARM, true);
                }
            }
        } else {
            editor.remove("galaxyProximity.monitoring")
                    .remove(GalaxyProximity.RESUME_ON_ARM)
                    .remove("lynkKeyMonitoringEnabled")
                    .remove(LynkKeyAutomation.RESUME_ON_ARM);
            if (!restoreArmedState) {
                boolean archivedGenericMon = savedBrandKeys != null
                        && (savedBrandKeys.optBoolean(GenericKeyAutomation.KEY_MONITORING, false)
                                || savedBrandKeys.optBoolean(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK, false));
                editor.remove(GenericKeyAutomation.KEY_MONITORING)
                        .remove(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK);
                if (archivedGenericMon) {
                    editor.putBoolean(GenericKeyAutomation.KEY_RESUME_ON_ARM, true);
                }
            }
        }

        boolean downgradedFromArmed = target.armed() && !restoreArmedState;
        boolean restoreMiHomeVoice = !downgradedFromArmed
                && envelope != null
                && !toBrand.readOnly()
                && MiHomeVoice.supported(toBrand.namespace)
                && envelope.optBoolean(MI_HOME_VOICE_FIELD, false);
        if (restoreArmedState) {
            editor.putInt(ARMED_CARD_ID, target.appWidgetId())
                    .putString(ARMED_BRAND, toBrand.id)
                    .putString(ARMED_CARD_SIGNATURE, target.armedCardSignature());
            if (toBrand.external()) {
                editor.putInt(ARMED_PACK_VERSION, target.armedPackVersion())
                        .putString(ARMED_PACK_SHA256, target.armedPackSha256());
            } else {
                editor.remove(ARMED_PACK_VERSION).remove(ARMED_PACK_SHA256);
            }
            editor.putBoolean(MI_HOME_VOICE_LIVE_KEY, restoreMiHomeVoice);
        } else {
            editor.remove(ARMED_CARD_ID)
                    .remove(ARMED_BRAND)
                    .remove(ARMED_CARD_SIGNATURE)
                    .remove(ARMED_PACK_VERSION)
                    .remove(ARMED_PACK_SHA256)
                    .putBoolean(MI_HOME_VOICE_LIVE_KEY, restoreMiHomeVoice);
        }
        editor.apply();
    }

    private JSONObject buildMigratedPayload(
            String vehicleId,
            String brandId,
            BrandConfig brandCfg,
            VehicleType vehicleType,
            boolean isLiveActive,
            JSONObject v1Snapshot,
            long nowMs) {
        try {
            JSONObject shared;
            JSONObject confirmations;
            JSONObject brandKeys;
            JSONObject lynkPlanKeys = null;
            JSONObject genericPlanKeys = null;
            String cardsJson;
            boolean hasOppoVoice = false;
            boolean oppoVoice = false;

            if (isLiveActive && brandCfg != null) {
                shared = captureKeys(prefs, SHARED_VEHICLE_KEYS);
                confirmations = captureConfirmations(prefs, brandId);
                cardsJson = prefs.getString(brandCfg.cardsKey, "[]");
                String oppoKey = "voice.oppo." + brandId;
                if (prefs.contains(oppoKey)) {
                    hasOppoVoice = true;
                    oppoVoice = prefs.getBoolean(oppoKey, false);
                }
                if (brandCfg == BrandConfig.GALAXY) {
                    brandKeys = captureKeys(prefs, GALAXY_KEY_PREFS);
                } else if (brandCfg == BrandConfig.LYNKCO) {
                    brandKeys = captureKeys(prefs, LYNK_KEY_PREFS);
                    if (lynkPlanPrefs != null) lynkPlanKeys = captureKeys(lynkPlanPrefs, PLAN_PREFS);
                } else {
                    brandKeys = captureKeys(prefs, GENERIC_KEY_PREFS);
                    if (genericPlanPrefs != null) genericPlanKeys = captureKeys(genericPlanPrefs, PLAN_PREFS);
                }
            } else if (v1Snapshot != null) {
                shared = v1Snapshot.optJSONObject("shared") != null
                        ? new JSONObject(v1Snapshot.optJSONObject("shared").toString())
                        : new JSONObject();
                confirmations = v1Snapshot.optJSONObject("confirmations") != null
                        ? new JSONObject(v1Snapshot.optJSONObject("confirmations").toString())
                        : captureConfirmations(prefs, brandId);
                cardsJson = v1Snapshot.has("cards")
                        ? v1Snapshot.optString("cards", "[]")
                        : (brandCfg != null ? prefs.getString(brandCfg.cardsKey, "[]") : "[]");
                if (v1Snapshot.has("oppoVoice")) {
                    hasOppoVoice = true;
                    oppoVoice = v1Snapshot.optBoolean("oppoVoice", false);
                }
                brandKeys = v1Snapshot.optJSONObject("brandKeys") != null
                        ? new JSONObject(v1Snapshot.optJSONObject("brandKeys").toString())
                        : new JSONObject();
                if (v1Snapshot.optJSONObject("lynkPlanKeys") != null) {
                    lynkPlanKeys = new JSONObject(v1Snapshot.optJSONObject("lynkPlanKeys").toString());
                }
                if (v1Snapshot.optJSONObject("genericPlanKeys") != null) {
                    genericPlanKeys = new JSONObject(v1Snapshot.optJSONObject("genericPlanKeys").toString());
                }
            } else if (brandCfg != null) {
                shared = new JSONObject();
                confirmations = captureConfirmations(prefs, brandId);
                cardsJson = prefs.getString(brandCfg.cardsKey, "[]");
                String oppoKey = "voice.oppo." + brandId;
                if (prefs.contains(oppoKey)) {
                    hasOppoVoice = true;
                    oppoVoice = prefs.getBoolean(oppoKey, false);
                }
                brandKeys = new JSONObject();
            } else {
                return null;
            }

            int widgetId = extractFirstCardId(cardsJson);
            String displayName = GarageApp.normalizeVehicleName(
                    shared.optString(VEHICLE_NAME_KEY,
                            brandCfg != null ? brandCfg.name : GarageApp.DEFAULT_VEHICLE_NAME));

            boolean armed = false;
            int armedPackVer = ControlPolicy.AuthorizationRecord.NO_PACK_VERSION;
            String armedPackSha = "";
            String armedSig = extractSavedKeySignature(brandId, brandKeys);

            if (isLiveActive) {
                int liveArmedId = prefs.getInt(ARMED_CARD_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
                String liveArmedBrand = prefs.getString(ARMED_BRAND, "");
                if (liveArmedId != AppWidgetManager.INVALID_APPWIDGET_ID && brandId.equals(liveArmedBrand)) {
                    armed = true;
                    if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
                        widgetId = liveArmedId;
                    }
                    armedPackVer = prefs.getInt(ARMED_PACK_VERSION, ControlPolicy.AuthorizationRecord.NO_PACK_VERSION);
                    armedPackSha = prefs.getString(ARMED_PACK_SHA256, "");
                    String liveCardSig = prefs.getString(ARMED_CARD_SIGNATURE, "").trim();
                    if (!liveCardSig.isEmpty()) {
                        armedSig = liveCardSig;
                    }
                }
            }

            // Do not seed anti-crossover pixelFingerprint from legacy v1 Bluetooth-key signatures
            // (which may contain pre-px SHA hashes, older official App renders, or card_<id> tokens).
            VehicleIdentityAnchor anchor = VehicleIdentityAnchor.EMPTY;
            VehicleProfile profile = new VehicleProfile(
                    vehicleId,
                    brandId,
                    vehicleType,
                    displayName,
                    widgetId,
                    armed,
                    armedSig,
                    armedPackVer,
                    armedPackSha,
                    anchor,
                    isLiveActive,
                    nowMs,
                    nowMs);

            JSONObject envelope = new JSONObject()
                    .put("schema", 2)
                    .put("meta", profile.toJson())
                    .put("shared", shared)
                    .put("confirmations", confirmations)
                    .put("cards", cardsJson)
                    .put("brandKeys", brandKeys);
            if (isLiveActive && brandCfg != null && !brandCfg.readOnly()
                    && MiHomeVoice.supported(brandCfg.namespace)
                    && prefs.getBoolean(MI_HOME_VOICE_LIVE_KEY, false)) {
                envelope.put(MI_HOME_VOICE_FIELD, true);
            }
            if (hasOppoVoice) envelope.put(OPPO_VOICE_FIELD, oppoVoice);
            if (lynkPlanKeys != null) envelope.put("lynkPlanKeys", lynkPlanKeys);
            if (genericPlanKeys != null) envelope.put("genericPlanKeys", genericPlanKeys);
            return envelope;
        } catch (JSONException corrupt) {
            return null;
        }
    }

    private void migrateDialAndCacheForVehicle(
            SharedPreferences.Editor editor,
            String vehicleId,
            String brandId,
            JSONObject metaJson) {
        String legacyDial = prefs.getString(WearDialConfig.brandPrefKey(brandId), "");
        if (!legacyDial.isEmpty()) {
            editor.putString(dialVehicleKey(vehicleId), legacyDial);
        }
        int widgetId = metaJson == null
                ? AppWidgetManager.INVALID_APPWIDGET_ID
                : metaJson.optInt("appWidgetId", AppWidgetManager.INVALID_APPWIDGET_ID);
        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            String legacyCache = prefs.getString("wear.lastVehicle.v1." + brandId + "." + widgetId, "");
            if (!legacyCache.isEmpty()) {
                editor.putString(cacheVehicleKey(vehicleId), legacyCache);
            }
        }
    }

    private void saveProfileMetaOnly(VehicleProfile profile, boolean exclusivePrimary, long nowMs) {
        try {
            SharedPreferences.Editor editor = prefs.edit();
            if (exclusivePrimary) {
                for (VehicleProfile existing : listVehicles()) {
                    if (!existing.vehicleId().equals(profile.vehicleId()) && existing.primaryDefault()) {
                        JSONObject otherEnv = readEnvelope(existing.vehicleId());
                        if (otherEnv != null) {
                            otherEnv.put("meta", existing.withPrimaryDefault(false, nowMs).toJson());
                            editor.putString(profileKey(existing.vehicleId()), otherEnv.toString());
                        }
                    }
                }
            }
            JSONObject envelope = readEnvelope(profile.vehicleId());
            if (envelope == null) {
                envelope = new JSONObject()
                        .put("schema", 2)
                        .put("shared", new JSONObject().put(VEHICLE_NAME_KEY, profile.displayName()))
                        .put("confirmations", new JSONObject())
                        .put("cards", "[]")
                        .put("brandKeys", new JSONObject());
            }
            envelope.put("meta", profile.toJson());
            editor.putString(profileKey(profile.vehicleId()), envelope.toString());
            editor.apply();
        } catch (JSONException unexpected) {
            throw new IllegalStateException("Unable to persist vehicle metadata", unexpected);
        }
    }

    private void appendToOrder(String vehicleId) {
        List<String> current = new ArrayList<>(readOrderList());
        if (!current.contains(vehicleId)) {
            current.add(vehicleId);
            prefs.edit().putString(ORDER_KEY, new JSONArray(current).toString()).apply();
        }
    }

    private List<String> readOrderList() {
        String raw = prefs.getString(ORDER_KEY, "[]");
        if (raw == null || raw.isBlank()) return List.of();
        try {
            JSONArray arr = new JSONArray(raw);
            List<String> out = new ArrayList<>(arr.length());
            for (int i = 0; i < arr.length(); i++) {
                String id = arr.optString(i, "").trim();
                if (!id.isEmpty() && !out.contains(id)) out.add(id);
            }
            return List.copyOf(out);
        } catch (JSONException invalid) {
            return List.of();
        }
    }

    private JSONObject readEnvelope(String vehicleId) {
        String raw = prefs.getString(profileKey(vehicleId), "");
        if (raw == null || raw.isBlank()) return null;
        try {
            return new JSONObject(raw);
        } catch (JSONException invalid) {
            return null;
        }
    }

    private JSONObject readLegacyV1Snapshot(String brandId) {
        String raw = prefs.getString(BrandProfileStore.snapshotKey(brandId), "");
        if (raw == null || raw.isBlank()) return null;
        try {
            return new JSONObject(raw);
        } catch (JSONException corrupt) {
            return null;
        }
    }

    private static String defaultDisplayNameForNewVehicle(BrandConfig brand, List<VehicleProfile> existing) {
        int sameBrandCount = 0;
        for (VehicleProfile p : existing) {
            if (brand.id.equals(p.brandId())) sameBrandCount++;
        }
        if (sameBrandCount == 0) {
            return GarageApp.normalizeVehicleName(brand.name);
        }
        return GarageApp.normalizeVehicleName(brand.name + " " + (sameBrandCount + 1));
    }

    private static String extractSavedKeySignature(String brandId, JSONObject brandKeys) {
        if (brandKeys == null) return "";
        if ("GALAXY".equals(brandId)) {
            return brandKeys.optString("galaxyProximity.signature", "");
        }
        if ("LYNKCO".equals(brandId)) {
            return brandKeys.optString("lynkKeyWidgetSignature", "");
        }
        return brandKeys.optString(GenericKeyAutomation.KEY_WIDGET_SIGNATURE, "");
    }

    private static int extractFirstCardId(String cardsJson) {
        if (cardsJson == null || cardsJson.isBlank()) return AppWidgetManager.INVALID_APPWIDGET_ID;
        try {
            JSONArray arr = new JSONArray(cardsJson);
            if (arr.length() == 0) return AppWidgetManager.INVALID_APPWIDGET_ID;
            return arr.getJSONObject(0).optInt("id", AppWidgetManager.INVALID_APPWIDGET_ID);
        } catch (JSONException invalid) {
            return AppWidgetManager.INVALID_APPWIDGET_ID;
        }
    }

    private static String filterCardsJsonForWidget(String cardsJson, int targetWidgetId) {
        if (cardsJson == null || cardsJson.isBlank()) return "[]";
        if (targetWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return "[]";
        try {
            JSONArray arr = new JSONArray(cardsJson);
            JSONArray filtered = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item != null && item.optInt("id", AppWidgetManager.INVALID_APPWIDGET_ID) == targetWidgetId) {
                    filtered.put(item);
                }
            }
            return filtered.toString();
        } catch (JSONException invalid) {
            return "[]";
        }
    }

    /**
     * Places {@code targetWidgetId} first in {@code brand.cardsKey} while keeping all other
     * bound cards of the same brand in the array so {@code AppWidgetHost} retains multi-card
     * bindings for instant switching!
     */
    static String mergeTargetCardFirst(String existingBrandCardsJson, String vehicleCardsJson, int targetWidgetId) {
        Map<Integer, JSONObject> byId = new LinkedHashMap<>();
        if (targetWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            collectCardsInto(byId, vehicleCardsJson, targetWidgetId);
        }
        collectCardsInto(byId, existingBrandCardsJson, AppWidgetManager.INVALID_APPWIDGET_ID);
        collectCardsInto(byId, vehicleCardsJson, AppWidgetManager.INVALID_APPWIDGET_ID);

        JSONArray out = new JSONArray();
        if (targetWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID && byId.containsKey(targetWidgetId)) {
            out.put(byId.get(targetWidgetId));
        }
        for (Map.Entry<Integer, JSONObject> entry : byId.entrySet()) {
            if (entry.getKey() != targetWidgetId) {
                out.put(entry.getValue());
            }
        }
        return out.toString();
    }

    private static void collectCardsInto(Map<Integer, JSONObject> out, String rawJson, int onlyId) {
        if (rawJson == null || rawJson.isBlank()) return;
        try {
            JSONArray arr = new JSONArray(rawJson);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                int id = obj.optInt("id", AppWidgetManager.INVALID_APPWIDGET_ID);
                if (id == AppWidgetManager.INVALID_APPWIDGET_ID) continue;
                if (onlyId != AppWidgetManager.INVALID_APPWIDGET_ID && id != onlyId) continue;
                out.putIfAbsent(id, obj);
            }
        } catch (JSONException ignored) {
        }
    }

    private static Integer readNullableInt(JSONObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null;
        return obj.optInt(key);
    }

    private static JSONObject captureKeys(SharedPreferences prefs, List<PrefKey> keys) throws JSONException {
        JSONObject captured = new JSONObject();
        for (PrefKey key : keys) {
            if (!prefs.contains(key.name())) continue;
            switch (key.type()) {
                case STRING -> captured.put(key.name(), prefs.getString(key.name(), ""));
                case BOOLEAN -> captured.put(key.name(), prefs.getBoolean(key.name(), false));
                case INT -> captured.put(key.name(), prefs.getInt(key.name(), 0));
            }
        }
        return captured;
    }

    private static void restoreKeys(
            SharedPreferences.Editor editor,
            JSONObject source,
            List<PrefKey> keys,
            boolean removeMissing) {
        for (PrefKey key : keys) {
            if (source == null || !source.has(key.name())) {
                if (removeMissing) editor.remove(key.name());
                continue;
            }
            switch (key.type()) {
                case STRING -> editor.putString(key.name(), source.optString(key.name(), ""));
                case BOOLEAN -> editor.putBoolean(key.name(), source.optBoolean(key.name(), false));
                case INT -> editor.putInt(key.name(), source.optInt(key.name(), 0));
            }
        }
    }

    private static JSONObject captureConfirmations(SharedPreferences prefs, String brandId) {
        JSONObject confirmations = new JSONObject();
        String prefix = "confirm." + brandId + ".";
        Map<String, ?> all = safeGetAll(prefs);
        for (Map.Entry<String, ?> entry : all.entrySet()) {
            String key = entry.getKey();
            if (key != null && key.startsWith(prefix) && entry.getValue() instanceof Boolean boolValue) {
                try {
                    confirmations.put(key, boolValue);
                } catch (JSONException ignored) {
                }
            }
        }
        return confirmations;
    }

    private static void restoreConfirmations(
            SharedPreferences.Editor editor,
            JSONObject confirmations,
            String brandId) {
        if (confirmations == null) return;
        String prefix = "confirm." + brandId + ".";
        Iterator<String> names = confirmations.keys();
        while (names.hasNext()) {
            String key = names.next();
            if (key != null && key.startsWith(prefix)) {
                editor.putBoolean(key, confirmations.optBoolean(key, false));
            }
        }
    }

    private static Map<String, ?> safeGetAll(SharedPreferences prefs) {
        try {
            Map<String, ?> all = prefs.getAll();
            return all == null ? Map.of() : all;
        } catch (UnsupportedOperationException unsupported) {
            return Map.of();
        }
    }
}
