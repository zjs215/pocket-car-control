package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Objects;

/**
 * Unified zero-polling location latch shared by both custom place sensitivity profiles and place
 * exclusion zones.
 *
 * <p>Resolves vehicle parking location at most once per visit (preferring connected Wi-Fi or a
 * 5-minute pre-tunnel driving anchor for underground garages), latches the resolved anchor to
 * eliminate periodic 45s background location polling while stationary, and unlatches automatically
 * via zero-power events (car-audio driving reconnect/disconnect, 60s physical BLE separation after
 * Wi-Fi loss, or passive location shift from other apps).
 */
final class PlaceAnchorLatch {
    static final long DRIVING_ANCHOR_MAX_AGE_MS = 5 * 60_000L;
    static final double DRIVING_ANCHOR_MAX_ACCURACY_M = 200.0;
    static final long SIGNAL_ABSENCE_UNLATCH_MS = 60_000L;
    static final double PASSIVE_ESCAPE_MIN_SHIFT_M = 250.0;
    static final double PASSIVE_UPDATE_MAX_ACCURACY_M = 250.0;
    static final long PASSIVE_FRESH_MAX_AGE_MS = 2 * 60_000L;
    static final long PERSISTED_ANCHOR_MAX_WALL_AGE_MS = 18 * 60 * 60_000L;
    private static final String PREF_KEY_PREFIX = "bleKey.placeAnchorLatch.v1.";

    record PersistedAnchor(GalaxyUnlockProfiles.Point point,
                           int escapeRadiusM,
                           String wifiSsid,
                           long savedWallMs) {}

    private GalaxyUnlockProfiles.Point latchedPoint;
    private long latchedAtElapsedMs = -1L;
    private long latchedWallMs;
    private long latchedWifiNetworkKey;
    private String latchedWifiSsid = "";
    private int latchedEscapeRadiusM = GalaxyUnlockProfiles.DEFAULT_EXCLUDE_RADIUS_METRES;

    private GalaxyUnlockProfiles.Point lastDrivingPoint;
    private long lastDrivingObservedElapsedMs = -1L;
    private boolean wasCarAudioConnected;
    private long signalAbsentSinceElapsedMs = -1L;
    private long lastSelectionRevision = -1L;

    private SharedPreferences persistencePrefs;
    private String persistenceScope = "";

    void bindPersistence(SharedPreferences prefs, String scopeKey, long nowElapsedMs, long nowWallMs) {
        String normalizedScope = scopeKey == null || scopeKey.isBlank() ? "default" : scopeKey.trim();
        if (prefs == persistencePrefs && Objects.equals(normalizedScope, persistenceScope)) {
            return;
        }
        this.persistencePrefs = prefs;
        this.persistenceScope = normalizedScope;
        if (latchedPoint == null && prefs != null) {
            PersistedAnchor restored = decodePersisted(prefs.getString(PREF_KEY_PREFIX + normalizedScope, ""), nowWallMs);
            if (restored != null) {
                latchedPoint = restored.point();
                latchedAtElapsedMs = nowElapsedMs;
                latchedWallMs = restored.savedWallMs();
                latchedEscapeRadiusM = GalaxyUnlockProfiles.clampRadiusMetres(restored.escapeRadiusM());
                latchedWifiSsid = NetworkSuppressionGate.normalizeSsid(restored.wifiSsid());
                latchedWifiNetworkKey = 0L;
            }
        }
    }

    boolean isLatched() {
        return latchedPoint != null;
    }

    GalaxyUnlockProfiles.Point latchedPoint() {
        return latchedPoint;
    }

    GalaxyUnlockProfiles.Point validDrivingAnchor(long nowElapsedMs) {
        if (lastDrivingPoint != null
                && lastDrivingObservedElapsedMs >= 0L
                && nowElapsedMs >= lastDrivingObservedElapsedMs
                && nowElapsedMs - lastDrivingObservedElapsedMs <= DRIVING_ANCHOR_MAX_AGE_MS) {
            return lastDrivingPoint;
        }
        return null;
    }

    GalaxyUnlockProfiles.Point effectivePoint(GalaxyUnlockProfiles.Point fallbackLivePoint, long nowElapsedMs) {
        if (latchedPoint != null) return latchedPoint;
        GalaxyUnlockProfiles.Point driving = validDrivingAnchor(nowElapsedMs);
        if (driving != null) return driving;
        return fallbackLivePoint;
    }

    void observePassiveReading(GalaxyUnlockProfiles.Point point,
                               long observedElapsedMs,
                               long nowElapsedMs,
                               long nowWallMs,
                               boolean inVehicleConnected,
                               long wifiNetworkKey,
                               String wifiSsid,
                               int matchedRadiusM) {
        if (point == null || !point.usable() || observedElapsedMs < 0L || nowElapsedMs < observedElapsedMs) {
            return;
        }
        long age = nowElapsedMs - observedElapsedMs;
        if (inVehicleConnected && age <= DRIVING_ANCHOR_MAX_AGE_MS && point.accuracy() <= DRIVING_ANCHOR_MAX_ACCURACY_M) {
            lastDrivingPoint = point;
            lastDrivingObservedElapsedMs = observedElapsedMs;
        }
        if (latchedPoint != null && !inVehicleConnected && age <= PASSIVE_FRESH_MAX_AGE_MS
                && point.accuracy() <= PASSIVE_UPDATE_MAX_ACCURACY_M) {
            double escapeThreshold = Math.max(PASSIVE_ESCAPE_MIN_SHIFT_M, latchedEscapeRadiusM + 150.0);
            if (latchedPoint.metresTo(point) > escapeThreshold) {
                clearLatch(true);
            }
        } else if (latchedPoint == null && !inVehicleConnected && age <= PASSIVE_FRESH_MAX_AGE_MS
                && point.accuracy() <= DRIVING_ANCHOR_MAX_ACCURACY_M) {
            // Opportunistically latch a fresh high-accuracy passive reading without triggering an active fix.
            latch(point, matchedRadiusM, wifiNetworkKey, wifiSsid, nowElapsedMs, nowWallMs);
        }
    }

    void onEnvironmentTick(boolean carAudioConnected,
                           boolean hasVehiclePresenceOrSignal,
                           long wifiNetworkKey,
                           String wifiSsid,
                           long selectionRevision,
                           int currentMatchedRadiusM,
                           long nowElapsedMs,
                           long nowWallMs) {
        String cleanWifi = NetworkSuppressionGate.normalizeSsid(wifiSsid);
        if (lastSelectionRevision != -1L && lastSelectionRevision != selectionRevision) {
            if (latchedPoint != null) {
                latchedEscapeRadiusM = GalaxyUnlockProfiles.clampRadiusMetres(currentMatchedRadiusM);
            }
        }
        lastSelectionRevision = selectionRevision;

        if (carAudioConnected) {
            wasCarAudioConnected = true;
            signalAbsentSinceElapsedMs = -1L;
            if (latchedPoint != null) {
                clearLatch(true);
            }
            return;
        }

        if (wasCarAudioConnected) {
            wasCarAudioConnected = false;
            signalAbsentSinceElapsedMs = -1L;
            GalaxyUnlockProfiles.Point anchor = validDrivingAnchor(nowElapsedMs);
            if (anchor != null) {
                latch(anchor, currentMatchedRadiusM, wifiNetworkKey, cleanWifi, nowElapsedMs, nowWallMs);
                return;
            }
            clearLatch(true);
        }

        if (latchedPoint == null) {
            signalAbsentSinceElapsedMs = -1L;
            return;
        }

        // Refresh latched Wi-Fi handle if the user arrives home and connects to home Wi-Fi right after parking.
        if (wifiNetworkKey > 0L && !cleanWifi.isEmpty()
                && (latchedWifiSsid.isEmpty() || latchedWifiSsid.equalsIgnoreCase(cleanWifi))) {
            latchedWifiNetworkKey = wifiNetworkKey;
            if (latchedWifiSsid.isEmpty()) {
                latchedWifiSsid = cleanWifi;
                persistCurrentLatch();
            }
        }

        boolean sameWifiHeld = (latchedWifiNetworkKey > 0L && wifiNetworkKey == latchedWifiNetworkKey)
                || (!latchedWifiSsid.isEmpty() && latchedWifiSsid.equalsIgnoreCase(cleanWifi));

        if (hasVehiclePresenceOrSignal || sameWifiHeld) {
            signalAbsentSinceElapsedMs = -1L;
        } else {
            if (signalAbsentSinceElapsedMs < 0L) {
                signalAbsentSinceElapsedMs = nowElapsedMs;
            } else if (nowElapsedMs - signalAbsentSinceElapsedMs >= SIGNAL_ABSENCE_UNLATCH_MS) {
                clearLatch(true);
                signalAbsentSinceElapsedMs = -1L;
            }
        }
    }

    boolean shouldRequestSingleFix(boolean hasActivePlaceRules,
                                   boolean satisfiedByConnectedWifi,
                                   boolean hasVehicleSignalOrRecovery,
                                   boolean carAudioConnected) {
        if (!hasActivePlaceRules || satisfiedByConnectedWifi || carAudioConnected) {
            return false;
        }
        return latchedPoint == null && hasVehicleSignalOrRecovery;
    }

    void latch(GalaxyUnlockProfiles.Point point,
               int escapeRadiusM,
               long wifiNetworkKey,
               String wifiSsid,
               long nowElapsedMs,
               long nowWallMs) {
        if (point == null || !point.usable()) return;
        this.latchedPoint = point;
        this.latchedAtElapsedMs = nowElapsedMs;
        this.latchedWallMs = nowWallMs;
        this.latchedEscapeRadiusM = GalaxyUnlockProfiles.clampRadiusMetres(
                escapeRadiusM <= 0 ? GalaxyUnlockProfiles.DEFAULT_EXCLUDE_RADIUS_METRES : escapeRadiusM);
        this.latchedWifiNetworkKey = Math.max(0L, wifiNetworkKey);
        this.latchedWifiSsid = NetworkSuppressionGate.normalizeSsid(wifiSsid);
        this.signalAbsentSinceElapsedMs = -1L;
        persistCurrentLatch();
    }

    void clearLatch(boolean clearPersisted) {
        latchedPoint = null;
        latchedAtElapsedMs = -1L;
        latchedWallMs = 0L;
        latchedWifiNetworkKey = 0L;
        latchedWifiSsid = "";
        signalAbsentSinceElapsedMs = -1L;
        if (clearPersisted && persistencePrefs != null && !persistenceScope.isEmpty()) {
            persistencePrefs.edit().remove(PREF_KEY_PREFIX + persistenceScope).apply();
        }
    }

    void resetAll() {
        clearLatch(false);
        lastDrivingPoint = null;
        lastDrivingObservedElapsedMs = -1L;
        wasCarAudioConnected = false;
        lastSelectionRevision = -1L;
    }

    private void persistCurrentLatch() {
        if (persistencePrefs == null || persistenceScope.isEmpty() || latchedPoint == null) return;
        String encoded = encodePersisted(new PersistedAnchor(
                latchedPoint, latchedEscapeRadiusM, latchedWifiSsid, latchedWallMs));
        if (!encoded.isEmpty()) {
            persistencePrefs.edit().putString(PREF_KEY_PREFIX + persistenceScope, encoded).apply();
        }
    }

    static String encodePersisted(PersistedAnchor anchor) {
        if (anchor == null || anchor.point() == null || !anchor.point().usable()) return "";
        try {
            return new JSONObject()
                    .put("lat", anchor.point().latitude())
                    .put("lon", anchor.point().longitude())
                    .put("acc", anchor.point().accuracy())
                    .put("rad", anchor.escapeRadiusM())
                    .put("wifi", NetworkSuppressionGate.normalizeSsid(anchor.wifiSsid()))
                    .put("wall", anchor.savedWallMs())
                    .toString();
        } catch (JSONException ignored) {
            return "";
        }
    }

    static PersistedAnchor decodePersisted(String raw, long nowWallMs) {
        if (raw == null || raw.isBlank()) return null;
        try {
            JSONObject obj = new JSONObject(raw);
            GalaxyUnlockProfiles.Point pt = new GalaxyUnlockProfiles.Point(
                    obj.optDouble("lat", Double.NaN),
                    obj.optDouble("lon", Double.NaN),
                    obj.optDouble("acc", -1));
            if (!pt.usable()) return null;
            long savedWall = obj.optLong("wall", 0L);
            if (savedWall <= 0L || (nowWallMs > savedWall && nowWallMs - savedWall > PERSISTED_ANCHOR_MAX_WALL_AGE_MS)) {
                return null;
            }
            int rad = GalaxyUnlockProfiles.clampRadiusMetres(
                    obj.optInt("rad", GalaxyUnlockProfiles.DEFAULT_EXCLUDE_RADIUS_METRES));
            String wifi = NetworkSuppressionGate.normalizeSsid(obj.optString("wifi", ""));
            return new PersistedAnchor(pt, rad, wifi, savedWall);
        } catch (JSONException invalid) {
            return null;
        }
    }
}
