package com.otrong.carcontrol.phone;

import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.content.SharedPreferences;
import android.os.ParcelUuid;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Phase 1 multi-vehicle proximity key standby router ("忘切车近场/车机蓝牙自动归位").
 *
 * <p>Allows armed four-wheel vehicles whose Bluetooth proximity key monitoring was left enabled in
 * their {@link VehicleProfileStore} archive to remain standby-ready while the active cockpit is
 * parked on another vehicle (such as a two-wheel electric scooter or a secondary car), without
 * spinning up multiple {@code BluetoothLeScanner} instances or disturbing the existing single-car
 * {@link CarProximityEngine} state machine:
 * <ul>
 *   <li><b>Car Audio Fast-Return</b>: When classic Bluetooth {@code ACTION_ACL_CONNECTED} matches a
 *       unique background standby vehicle's {@code carAudioAddress} and the active vehicle is idle
 *       (neither in-cabin nor awaiting departure auto-lock), switches back immediately.</li>
 *   <li><b>Hardware-Filtered BLE Approach Return</b>: Merges bounded screen-off hardware
 *       {@link ScanFilter}s (at most {@link #MAX_FILTERS_PER_VEHICLE} per vehicle,
 *       {@link #MAX_TOTAL_STANDBY_FILTERS} fleet-wide) and requires at least 2 verified near-field
 *       frames within {@link #APPROACH_CONFIRM_WINDOW_MS} (or 3 frames with an {@code >= 8 dBm}
 *       lead when an adjacent active car also has fresh signal) before auto-switching.</li>
 *   <li><b>Departure-Lock First Iron Rule</b>: Strictly blocks any automatic vehicle switch while
 *       the current active vehicle is in-cabin, awaiting departure auto-lock ({@code WAIT_FOR_LOCK}
 *       or post-audio-disconnect verification), refreshing lock state, or dispatching controls.</li>
 *   <li><b>Seed Sample Handoff</b>: Hands off the triggering verified near-field BLE samples (and
 *       raw {@link ScanResult} when available) to the newly resumed key service within a bounded
 *       {@link #SEED_HANDOFF_TTL_MS} window so first-walkup unlock fires without waiting for cold
 *       re-discovery.</li>
 * </ul>
 */
final class MultiVehicleKeyStandbyRouter {

    static final int MAX_FILTERS_PER_VEHICLE = 3;
    static final int MAX_TOTAL_STANDBY_FILTERS = 8;
    static final int DEFAULT_UNLOCK_DBM = -75;
    static final int MIN_SWITCH_THRESHOLD_DBM = -84;
    static final int APPROACH_PREWARM_MIN_DBM = -86;
    static final int APPROACH_MARGIN_BELOW_UNLOCK_DB = 5;
    static final int ADJACENT_ACTIVE_NEAR_GUARD_MARGIN_DB = 4;
    static final int ADJACENT_LEAD_REQUIRED_DB = 8;
    static final int MULTI_STANDBY_TIEBREAK_DB = 6;
    static final int IDLE_CONFIRM_MIN_FRAMES = 2;
    static final int ADJACENT_CONFIRM_MIN_FRAMES = 3;
    static final long MIN_DISTINCT_FRAME_GAP_MS = 120L;
    static final long APPROACH_CONFIRM_WINDOW_MS = 4_500L;
    static final long AUTO_RETURN_COOLDOWN_MS = 15_000L;
    static final long SEED_HANDOFF_TTL_MS = 3_500L;

    enum EngineKind {
        GALAXY,
        LYNK,
        GENERIC
    }

    enum Verdict {
        IGNORED,
        BLOCKED_ACTIVE_BUSY,
        BLOCKED_POLICY_OR_COOLDOWN,
        BLOCKED_AMBIGUOUS,
        ACCUMULATING_APPROACH,
        SWITCH_BY_CAR_AUDIO,
        SWITCH_BY_BLE_APPROACH
    }

    interface AutoSwitchGate {
        boolean canAutoSwitch(String candidateVehicleId, boolean carAudioConnected);
    }

    /**
     * Snapshot of the currently active vehicle's proximity/control busyness so standby routing
     * never interrupts an ongoing drive, an active near-field session, or a pending departure lock.
     */
    static final class ActiveKeyBusyState {
        static final ActiveKeyBusyState IDLE =
                new ActiveKeyBusyState(false, false, false, false, -127, DEFAULT_UNLOCK_DBM);

        private final boolean activeServiceRunning;
        private final boolean inCabinOrKeyConnected;
        private final boolean lockOrControlPending;
        private final boolean activeSignalFresh;
        private final int activeLastRssi;
        private final int activeUnlockDbm;

        ActiveKeyBusyState(
                boolean activeServiceRunning,
                boolean inCabinOrKeyConnected,
                boolean lockOrControlPending,
                boolean activeSignalFresh,
                int activeLastRssi,
                int activeUnlockDbm) {
            this.activeServiceRunning = activeServiceRunning;
            this.inCabinOrKeyConnected = inCabinOrKeyConnected;
            this.lockOrControlPending = lockOrControlPending;
            this.activeSignalFresh = activeSignalFresh;
            this.activeLastRssi = activeLastRssi;
            this.activeUnlockDbm = clampThresholdDbm(activeUnlockDbm);
        }

        boolean activeServiceRunning() { return activeServiceRunning; }
        boolean inCabinOrKeyConnected() { return inCabinOrKeyConnected; }
        boolean lockOrControlPending() { return lockOrControlPending; }
        boolean activeSignalFresh() { return activeSignalFresh; }
        int activeLastRssi() { return activeLastRssi; }
        int activeUnlockDbm() { return activeUnlockDbm; }

        boolean blocksAnyAutoSwitch() {
            return lockOrControlPending || inCabinOrKeyConnected;
        }

        boolean activeInNearZone() {
            return activeSignalFresh && activeLastRssi > -127
                    && activeLastRssi >= (activeUnlockDbm - ADJACENT_ACTIVE_NEAR_GUARD_MARGIN_DB);
        }
    }

    static final class ObservedAdFrame {
        private final String address;
        private final String advertisedName;
        private final int rssi;
        private final long timestampNanos;
        private final long sampleElapsedMs;
        private final byte[] geelyMfgBytes;
        private final byte[] compatMfgBytes;
        private final byte[] legacyMfgBytes;
        private final ScanResult rawScanResult;

        ObservedAdFrame(
                String address,
                String advertisedName,
                int rssi,
                long timestampNanos,
                long sampleElapsedMs,
                byte[] geelyMfgBytes,
                byte[] compatMfgBytes,
                byte[] legacyMfgBytes,
                ScanResult rawScanResult) {
            this.address = GenericKeyProfile.normalizeMac(address);
            this.advertisedName = GenericKeyBroadcastParser.cleanDecodedName(advertisedName);
            this.rssi = rssi;
            this.timestampNanos = timestampNanos;
            this.sampleElapsedMs = sampleElapsedMs;
            this.geelyMfgBytes = geelyMfgBytes;
            this.compatMfgBytes = compatMfgBytes;
            this.legacyMfgBytes = legacyMfgBytes;
            this.rawScanResult = rawScanResult;
        }

        String address() { return address; }
        String advertisedName() { return advertisedName; }
        int rssi() { return rssi; }
        long timestampNanos() { return timestampNanos; }
        long sampleElapsedMs() { return sampleElapsedMs; }
        byte[] geelyMfgBytes() { return geelyMfgBytes; }
        byte[] compatMfgBytes() { return compatMfgBytes; }
        byte[] legacyMfgBytes() { return legacyMfgBytes; }
        ScanResult rawScanResult() { return rawScanResult; }
    }

    static final class SeedSample {
        private final String address;
        private final int rssi;
        private final long atElapsedMs;

        SeedSample(String address, int rssi, long atElapsedMs) {
            this.address = GenericKeyProfile.normalizeMac(address);
            this.rssi = rssi;
            this.atElapsedMs = atElapsedMs;
        }

        String address() { return address; }
        int rssi() { return rssi; }
        long atElapsedMs() { return atElapsedMs; }
    }

    static final class SeedHandoff {
        private final String vehicleId;
        private final EngineKind engineKind;
        private final List<SeedSample> samples;
        private final ScanResult lastRawScanResult;
        private final long createdAtElapsedMs;

        SeedHandoff(
                String vehicleId,
                EngineKind engineKind,
                List<SeedSample> samples,
                ScanResult lastRawScanResult,
                long createdAtElapsedMs) {
            this.vehicleId = vehicleId == null ? "" : vehicleId.trim();
            this.engineKind = engineKind;
            this.samples = samples == null
                    ? Collections.<SeedSample>emptyList()
                    : Collections.unmodifiableList(new ArrayList<SeedSample>(samples));
            this.lastRawScanResult = lastRawScanResult;
            this.createdAtElapsedMs = createdAtElapsedMs;
        }

        String vehicleId() { return vehicleId; }
        EngineKind engineKind() { return engineKind; }
        List<SeedSample> samples() { return samples; }
        ScanResult lastRawScanResult() { return lastRawScanResult; }
        long createdAtElapsedMs() { return createdAtElapsedMs; }

        boolean freshFor(String targetVehicleId, long nowElapsedMs) {
            if (targetVehicleId == null || !vehicleId.equals(targetVehicleId.trim()) || samples.isEmpty()) {
                return false;
            }
            return nowElapsedMs >= createdAtElapsedMs
                    && (nowElapsedMs - createdAtElapsedMs) <= SEED_HANDOFF_TTL_MS;
        }
    }

    static final class StandbyCandidate {
        private final String vehicleId;
        private final String displayName;
        private final BrandConfig brand;
        private final EngineKind engineKind;
        private final int appWidgetId;
        private final boolean unlockEnabled;
        private final boolean lockEnabled;
        private final boolean nearNoticeEnabled;
        private final int targetUnlockDbm;
        private final int switchThresholdDbm;
        private final String primaryKeyAddress;
        private final Set<String> verifiedKeyAddresses;
        private final String keyName;
        private final GenericKeyProfile.MatchMode matchMode;
        private final GenericKeyProfile genericProfile;
        private final String carAudioAddress;
        private final boolean requiresShizukuRelay;
        private final boolean allowBleAutoReturn;
        private final List<GenericKeyBroadcastParser.FilterSpec> filterSpecs;

        StandbyCandidate(
                String vehicleId,
                String displayName,
                BrandConfig brand,
                EngineKind engineKind,
                int appWidgetId,
                boolean unlockEnabled,
                boolean lockEnabled,
                boolean nearNoticeEnabled,
                int targetUnlockDbm,
                String primaryKeyAddress,
                Set<String> verifiedKeyAddresses,
                String keyName,
                GenericKeyProfile.MatchMode matchMode,
                GenericKeyProfile genericProfile,
                String carAudioAddress,
                boolean requiresShizukuRelay,
                boolean allowBleAutoReturn,
                List<GenericKeyBroadcastParser.FilterSpec> filterSpecs) {
            this.vehicleId = vehicleId == null ? "" : vehicleId.trim();
            this.displayName = (displayName == null || displayName.trim().isEmpty())
                    ? (brand == null ? GarageApp.DEFAULT_VEHICLE_NAME : brand.name)
                    : displayName.trim();
            this.brand = brand;
            this.engineKind = engineKind;
            this.appWidgetId = appWidgetId;
            this.unlockEnabled = unlockEnabled;
            this.lockEnabled = lockEnabled;
            this.nearNoticeEnabled = nearNoticeEnabled;
            this.targetUnlockDbm = clampThresholdDbm(targetUnlockDbm);
            this.switchThresholdDbm = computeSwitchThresholdDbm(this.targetUnlockDbm);
            this.primaryKeyAddress = GenericKeyProfile.normalizeMac(primaryKeyAddress);
            this.verifiedKeyAddresses = verifiedKeyAddresses == null
                    ? Collections.<String>emptySet()
                    : Collections.unmodifiableSet(new LinkedHashSet<String>(verifiedKeyAddresses));
            this.keyName = keyName == null ? "" : keyName.trim();
            this.matchMode = matchMode == null ? GenericKeyProfile.MatchMode.EXACT_NAME : matchMode;
            this.genericProfile = genericProfile;
            this.carAudioAddress = GenericKeyProfile.normalizeMac(carAudioAddress);
            this.requiresShizukuRelay = requiresShizukuRelay;
            this.allowBleAutoReturn = allowBleAutoReturn;
            this.filterSpecs = filterSpecs == null
                    ? Collections.<GenericKeyBroadcastParser.FilterSpec>emptyList()
                    : Collections.unmodifiableList(
                            new ArrayList<GenericKeyBroadcastParser.FilterSpec>(filterSpecs));
        }

        String vehicleId() { return vehicleId; }
        String displayName() { return displayName; }
        BrandConfig brand() { return brand; }
        EngineKind engineKind() { return engineKind; }
        int appWidgetId() { return appWidgetId; }
        boolean unlockEnabled() { return unlockEnabled; }
        boolean lockEnabled() { return lockEnabled; }
        boolean nearNoticeEnabled() { return nearNoticeEnabled; }
        int targetUnlockDbm() { return targetUnlockDbm; }
        int switchThresholdDbm() { return switchThresholdDbm; }
        String primaryKeyAddress() { return primaryKeyAddress; }
        Set<String> verifiedKeyAddresses() { return verifiedKeyAddresses; }
        String keyName() { return keyName; }
        GenericKeyProfile.MatchMode matchMode() { return matchMode; }
        String carAudioAddress() { return carAudioAddress; }
        boolean requiresShizukuRelay() { return requiresShizukuRelay; }
        boolean allowBleAutoReturn() { return allowBleAutoReturn; }
        List<GenericKeyBroadcastParser.FilterSpec> filterSpecs() { return filterSpecs; }

        boolean hasCarAudio() {
            return !carAudioAddress.isEmpty();
        }

        boolean hasHardwareBleFilters() {
            return allowBleAutoReturn && !filterSpecs.isEmpty();
        }

        boolean matchesAdvertisement(ObservedAdFrame frame, Set<String> allFleetCarAudioAddresses) {
            if (!allowBleAutoReturn || frame == null) return false;
            String addr = frame.address();
            if (addr.isEmpty() || frame.rssi() <= -127 || frame.rssi() >= 0) return false;
            if (!carAudioAddress.isEmpty() && carAudioAddress.equalsIgnoreCase(addr)) return false;
            if (allFleetCarAudioAddresses != null && allFleetCarAudioAddresses.contains(addr)) return false;

            if (engineKind == EngineKind.GALAXY) {
                if (verifiedKeyAddresses.contains(addr)) {
                    return !conflictsWithGalaxyName(keyName, frame.advertisedName());
                }
                if (keyName.isEmpty() || GalaxyKeyPeer.isGenericGeelyAutoName(keyName)) {
                    // Generic Geely_Auto without VIN tail requires a confirmed address to avoid stranger cross-triggers.
                    return false;
                }
                VehicleBeaconVerifier verifier = new VehicleBeaconVerifier();
                VehicleBeaconVerifier.Evaluation eval = verifier.evaluateGalaxy(
                        addr,
                        frame.timestampNanos() > 0L ? frame.timestampNanos() : 1_000_000L,
                        keyName,
                        frame.advertisedName(),
                        false,
                        frame.geelyMfgBytes(),
                        frame.compatMfgBytes(),
                        frame.legacyMfgBytes());
                return eval.verdict() == VehicleBeaconVerifier.Verdict.MATCHED;
            }

            if (engineKind == EngineKind.LYNK) {
                if (verifiedKeyAddresses.contains(addr)) {
                    return LynkKeyLink.matchesAdvertisement(
                            addr, keyName, matchMode, addr, frame.advertisedName());
                }
                if (!keyName.isEmpty() && LynkKeyLink.isRecognizedFullKeyName(keyName)
                        && !frame.advertisedName().isEmpty()) {
                    return LynkKeyLink.namesFamilyFor(keyName)
                            .fullMatch(keyName, new GalaxyKeyPeer(addr, frame.advertisedName(), true));
                }
                return false;
            }

            // GENERIC
            if (genericProfile == null || !genericProfile.isValid()) return false;
            if (genericProfile.isGenericGeelyAutoRule()) {
                return verifiedKeyAddresses.contains(addr);
            }
            if (verifiedKeyAddresses.contains(addr)) {
                return genericProfile.matchesAdvertisement(addr, frame.advertisedName());
            }
            if (genericProfile.matchMode() == GenericKeyProfile.MatchMode.EXACT_NAME
                    && !genericProfile.keyName().isEmpty()
                    && !frame.advertisedName().isEmpty()) {
                return genericProfile.matchesAdvertisement(addr, frame.advertisedName());
            }
            return false;
        }

        private static boolean conflictsWithGalaxyName(String boundName, String liveAdName) {
            if (boundName == null || boundName.isEmpty() || liveAdName == null || liveAdName.isEmpty()) {
                return false;
            }
            return GalaxyKeyPeer.namesConflict(boundName, liveAdName);
        }
    }

    static final class RouteDecision {
        static final RouteDecision IGNORED =
                new RouteDecision(Verdict.IGNORED, null, null, false, "");

        private final Verdict verdict;
        private final StandbyCandidate target;
        private final SeedHandoff seedHandoff;
        private final boolean prewarmShizuku;
        private final String detail;

        RouteDecision(
                Verdict verdict,
                StandbyCandidate target,
                SeedHandoff seedHandoff,
                boolean prewarmShizuku,
                String detail) {
            this.verdict = verdict;
            this.target = target;
            this.seedHandoff = seedHandoff;
            this.prewarmShizuku = prewarmShizuku;
            this.detail = detail == null ? "" : detail;
        }

        Verdict verdict() { return verdict; }
        StandbyCandidate target() { return target; }
        SeedHandoff seedHandoff() { return seedHandoff; }
        boolean prewarmShizuku() { return prewarmShizuku; }
        String detail() { return detail; }

        boolean shouldSwitch() {
            return (verdict == Verdict.SWITCH_BY_CAR_AUDIO || verdict == Verdict.SWITCH_BY_BLE_APPROACH)
                    && target != null;
        }
    }

    private static final class ApproachAccumulator {
        private final List<SeedSample> samples = new ArrayList<SeedSample>(4);
        private long lastTimestampNanos = -1L;
        private ScanResult lastRawScanResult;

        void prune(long nowElapsedMs) {
            for (int i = samples.size() - 1; i >= 0; i--) {
                long age = nowElapsedMs - samples.get(i).atElapsedMs();
                if (age < 0L || age > APPROACH_CONFIRM_WINDOW_MS) {
                    samples.remove(i);
                }
            }
            if (samples.isEmpty()) {
                lastTimestampNanos = -1L;
                lastRawScanResult = null;
            }
        }

        boolean record(ObservedAdFrame frame, long nowElapsedMs) {
            prune(nowElapsedMs);
            long sampleAt = frame.sampleElapsedMs() > 0L && frame.sampleElapsedMs() <= nowElapsedMs
                    ? frame.sampleElapsedMs()
                    : nowElapsedMs;
            if (!samples.isEmpty()) {
                if (frame.timestampNanos() > 0L && frame.timestampNanos() == lastTimestampNanos) {
                    return false;
                }
                SeedSample prev = samples.get(samples.size() - 1);
                if (frame.timestampNanos() <= 0L && (sampleAt - prev.atElapsedMs()) < MIN_DISTINCT_FRAME_GAP_MS) {
                    return false;
                }
            }
            lastTimestampNanos = frame.timestampNanos();
            lastRawScanResult = frame.rawScanResult();
            samples.add(new SeedSample(frame.address(), frame.rssi(), sampleAt));
            while (samples.size() > 4) {
                samples.remove(0);
            }
            return true;
        }

        int frameCount() {
            return samples.size();
        }

        int averageRssi() {
            if (samples.isEmpty()) return -127;
            int sum = 0;
            for (SeedSample s : samples) sum += s.rssi();
            return Math.round(sum / (float) samples.size());
        }

        List<SeedSample> copySamples() {
            return new ArrayList<SeedSample>(samples);
        }

        ScanResult lastRawScanResult() {
            return lastRawScanResult;
        }
    }

    private final Map<String, ApproachAccumulator> accumulators =
            new LinkedHashMap<String, ApproachAccumulator>();
    private final GenericKeyBroadcastParser.StickyNameCache stickyNames =
            new GenericKeyBroadcastParser.StickyNameCache();
    private long lastAutoSwitchElapsedMs = -1L;
    private SeedHandoff pendingSeedHandoff;

    static int clampThresholdDbm(int dbm) {
        if (dbm < -95) return -95;
        if (dbm > -45) return -45;
        return dbm;
    }

    static int computeSwitchThresholdDbm(int targetUnlockDbm) {
        int clamped = clampThresholdDbm(targetUnlockDbm);
        return Math.max(MIN_SWITCH_THRESHOLD_DBM, clamped - APPROACH_MARGIN_BELOW_UNLOCK_DB);
    }

    synchronized void resetRuntimeState() {
        accumulators.clear();
        stickyNames.clear();
    }

    synchronized void clearAllIncludingCooldown() {
        accumulators.clear();
        stickyNames.clear();
        lastAutoSwitchElapsedMs = -1L;
        pendingSeedHandoff = null;
    }

    synchronized void markAutoSwitchCompleted(String targetVehicleId, SeedHandoff seed, long nowElapsedMs) {
        accumulators.clear();
        lastAutoSwitchElapsedMs = nowElapsedMs;
        if (seed != null && targetVehicleId != null && targetVehicleId.equals(seed.vehicleId())) {
            pendingSeedHandoff = seed;
        } else {
            pendingSeedHandoff = null;
        }
    }

    synchronized SeedHandoff consumeSeedForVehicle(String vehicleId, long nowElapsedMs) {
        SeedHandoff current = pendingSeedHandoff;
        if (current == null) return null;
        if (!current.freshFor(vehicleId, nowElapsedMs)) {
            if (nowElapsedMs < current.createdAtElapsedMs()
                    || (nowElapsedMs - current.createdAtElapsedMs()) > SEED_HANDOFF_TTL_MS) {
                pendingSeedHandoff = null;
            }
            return null;
        }
        pendingSeedHandoff = null;
        return current;
    }

    synchronized SeedHandoff peekSeedForVehicle(String vehicleId, long nowElapsedMs) {
        SeedHandoff current = pendingSeedHandoff;
        return (current != null && current.freshFor(vehicleId, nowElapsedMs)) ? current : null;
    }

    /**
     * Resolves all background vehicles eligible for Phase 1 standby return from persistent archives
     * without mutating live preferences.
     */
    static List<StandbyCandidate> resolveStandbyCandidates(
            SharedPreferences prefs,
            VehicleProfileStore store,
            Function<String, BrandConfig> brandLookup,
            boolean shizukuGlobalEnabled,
            boolean activeSameBrandFollowerMatched) {
        if (prefs == null || store == null || brandLookup == null) {
            return Collections.emptyList();
        }
        VehicleProfileStore.Fleet fleet = store.fleet();
        List<VehicleProfile> all = fleet.vehicles;
        if (all == null || all.size() <= 1) {
            return Collections.emptyList();
        }
        String activeId = store.activeVehicleId();
        VehicleProfile activeProfile = fleet.active;

        List<StandbyCandidate> out = new ArrayList<StandbyCandidate>();
        for (VehicleProfile profile : all) {
            if (profile == null || profile.vehicleId().equals(activeId)) continue;
            if (profile.vehicleType() == VehicleType.TWO_WHEEL) continue;
            if (!profile.hasBoundWidget() || !profile.armed()) continue;

            BrandConfig brand = brandLookup.apply(profile.brandId());
            if (brand == null || brand.readOnly() || brand.isTwoWheel()) continue;
            if (brand.external()) {
                if (brand.pack == null
                        || profile.armedPackSha256().isEmpty()
                        || !profile.armedPackSha256().equals(brand.pack.payloadSha256())) {
                    continue;
                }
            }

            String rawEnvelope = prefs.getString(VehicleProfileStore.profileKey(profile.vehicleId()), "");
            if (rawEnvelope == null || rawEnvelope.trim().isEmpty()) continue;
            JSONObject root;
            try {
                root = new JSONObject(rawEnvelope);
            } catch (JSONException malformed) {
                continue;
            }
            JSONObject brandKeys = root.optJSONObject("brandKeys");
            if (brandKeys == null) continue;

            TopHeaderAndCarAudioPolicy.CarAudioBinding audioBinding =
                    TopHeaderAndCarAudioPolicy.resolveForVehicle(prefs, profile.vehicleId(), brand, false);
            String carAudioMac = audioBinding == null ? "" : audioBinding.address();

            boolean allowBleReturn = evaluateSameBrandBleReturnAllowed(
                    fleet, profile, activeProfile, store, activeSameBrandFollowerMatched);

            StandbyCandidate built;
            if (brand == BrandConfig.GALAXY) {
                built = buildGalaxyCandidate(profile, brand, brandKeys, carAudioMac, allowBleReturn);
            } else if (brand == BrandConfig.LYNKCO) {
                JSONObject lynkPlan = root.optJSONObject("lynkPlanKeys");
                built = buildLynkCandidate(profile, brand, brandKeys, lynkPlan, carAudioMac, allowBleReturn);
            } else {
                JSONObject genericPlan = root.optJSONObject("genericPlanKeys");
                JSONObject confirmations = root.optJSONObject("confirmations");
                built = buildGenericCandidate(
                        prefs, profile, brand, brandKeys, genericPlan, confirmations,
                        shizukuGlobalEnabled, carAudioMac, allowBleReturn);
            }
            if (built != null) {
                out.add(built);
            }
        }
        return out.isEmpty() ? Collections.<StandbyCandidate>emptyList() : Collections.unmodifiableList(out);
    }

    static Set<String> collectAllFleetCarAudioAddresses(
            SharedPreferences prefs,
            VehicleProfileStore store,
            Function<String, BrandConfig> brandLookup) {
        if (prefs == null || store == null || brandLookup == null) {
            return Collections.emptySet();
        }
        String activeId = store.activeVehicleId();
        Set<String> out = new LinkedHashSet<String>();
        for (VehicleProfile p : store.listVehicles()) {
            if (p == null) continue;
            BrandConfig b = brandLookup.apply(p.brandId());
            boolean isActive = p.vehicleId().equals(activeId);
            TopHeaderAndCarAudioPolicy.CarAudioBinding audio =
                    TopHeaderAndCarAudioPolicy.resolveForVehicle(prefs, p.vehicleId(), b, isActive);
            if (audio != null && audio.isBound()) {
                out.add(audio.address());
            }
        }
        return out.isEmpty() ? Collections.<String>emptySet() : Collections.unmodifiableSet(out);
    }

    private static boolean evaluateSameBrandBleReturnAllowed(
            VehicleProfileStore.Fleet fleet,
            VehicleProfile candidate,
            VehicleProfile activeProfile,
            VehicleProfileStore store,
            boolean activeSameBrandFollowerMatched) {
        int sameBrandCount = fleet.brandCount(candidate);
        if (sameBrandCount < 2) return true;
        if (candidate.identityAnchor().systemConfigurable()) {
            return true;
        }
        // Tier 3 identical twin without session confirmation cannot perform silent background control.
        if ((fleet.hasTwin(candidate) || candidate.identityAnchor().isEmpty())
                && !store.isTwinSwitchConfirmed(candidate.vehicleId())) {
            return false;
        }
        // Tier 2 distinct global-follower sibling: if the active car is the same brand and currently
        // matches the live official widget, switching via BLE would immediately hit anti-crossover fuse.
        if (activeProfile != null
                && activeProfile.brandId().equals(candidate.brandId())
                && !activeProfile.identityAnchor().systemConfigurable()
                && activeSameBrandFollowerMatched) {
            return false;
        }
        return true;
    }

    private static StandbyCandidate buildGalaxyCandidate(
            VehicleProfile profile,
            BrandConfig brand,
            JSONObject brandKeys,
            String unifiedCarAudioMac,
            boolean allowBleReturn) {
        if (!brandKeys.optBoolean("galaxyProximity.monitoring", false)) return null;
        int cardId = brandKeys.optInt("galaxyProximity.card", -1);
        String sig = brandKeys.optString("galaxyProximity.signature", "").trim();
        String primaryMac = GenericKeyProfile.normalizeMac(brandKeys.optString("galaxyProximity.device", ""));
        if (cardId != profile.appWidgetId() || sig.isEmpty() || primaryMac.isEmpty()) return null;

        boolean unlock = brandKeys.optBoolean("galaxyProximity.unlock", false)
                && brandKeys.optBoolean("galaxyUnlock.defaultEnabled", true);
        boolean lock = brandKeys.optBoolean("galaxyProximity.lock", false);
        boolean notice = brandKeys.optBoolean("galaxyProximity.nearQuickNotice", false);
        if (!unlock && !lock && !notice) return null;

        String audioMac = !unifiedCarAudioMac.isEmpty()
                ? unifiedCarAudioMac
                : GenericKeyProfile.normalizeMac(brandKeys.optString(GalaxyProximity.CAR_AUDIO_ADDRESS, ""));
        int defaultDbm = brandKeys.optInt("galaxyUnlock.defaultDbm", DEFAULT_UNLOCK_DBM);
        String deviceName = GenericKeyBroadcastParser.cleanDecodedName(
                brandKeys.optString("galaxyProximity.deviceName", ""));
        Set<String> verified = collectMacSet(
                primaryMac,
                brandKeys.optString("galaxyProximity.confirmedAddresses", ""),
                brandKeys.optString("galaxyProximity.reviewedReturnPeers", ""),
                audioMac);

        List<GenericKeyBroadcastParser.FilterSpec> specs = new ArrayList<GenericKeyBroadcastParser.FilterSpec>();
        addAddressSpecs(specs, verified, MAX_FILTERS_PER_VEHICLE - (deviceName.isEmpty() ? 0 : 1));
        if (!deviceName.isEmpty() && !GalaxyKeyPeer.isGenericGeelyAutoName(deviceName)
                && specs.size() < MAX_FILTERS_PER_VEHICLE) {
            specs.add(new GenericKeyBroadcastParser.FilterSpec(
                    GenericKeyBroadcastParser.FilterKind.DEVICE_NAME,
                    deviceName,
                    GenericKeyProfile.NO_MANUFACTURER_ID));
        }

        return new StandbyCandidate(
                profile.vehicleId(),
                profile.displayName(),
                brand,
                EngineKind.GALAXY,
                profile.appWidgetId(),
                unlock,
                lock,
                notice,
                defaultDbm,
                primaryMac,
                verified,
                deviceName,
                GenericKeyProfile.MatchMode.EXACT_NAME,
                null,
                audioMac,
                false,
                allowBleReturn,
                trimSpecs(specs, MAX_FILTERS_PER_VEHICLE));
    }

    private static StandbyCandidate buildLynkCandidate(
            VehicleProfile profile,
            BrandConfig brand,
            JSONObject brandKeys,
            JSONObject lynkPlan,
            String unifiedCarAudioMac,
            boolean allowBleReturn) {
        if (!brandKeys.optBoolean("lynkKeyMonitoringEnabled", false)) return null;
        int widgetId = brandKeys.optInt("lynkKeyWidgetId", -1);
        String sig = brandKeys.optString("lynkKeyWidgetSignature", "").trim();
        String primaryMac = GenericKeyProfile.normalizeMac(brandKeys.optString("lynkKeyAddress", ""));
        if (widgetId != profile.appWidgetId() || sig.isEmpty() || primaryMac.isEmpty()) return null;

        boolean planDefaultEnabled = lynkPlan == null || lynkPlan.optBoolean("galaxyUnlock.defaultEnabled", true);
        boolean unlock = brandKeys.optBoolean("lynkKeyAutoUnlock", false) && planDefaultEnabled;
        boolean lock = brandKeys.optBoolean("lynkKeyAutoLock", false);
        boolean notice = brandKeys.optBoolean(LynkKeyAutomation.NEAR_QUICK_NOTICE, false);
        if (!unlock && !lock && !notice) return null;

        String audioMac = !unifiedCarAudioMac.isEmpty()
                ? unifiedCarAudioMac
                : GenericKeyProfile.normalizeMac(brandKeys.optString(LynkKeyAutomation.CAR_AUDIO_ADDRESS, ""));
        int defaultDbm = lynkPlan == null
                ? DEFAULT_UNLOCK_DBM
                : lynkPlan.optInt("galaxyUnlock.defaultDbm", DEFAULT_UNLOCK_DBM);
        String reviewedName = GenericKeyBroadcastParser.cleanDecodedName(
                brandKeys.optString("lynkReviewedPeerName", ""));
        GenericKeyProfile.MatchMode mode = GenericKeyProfile.MatchMode.fromId(
                brandKeys.optString(LynkKeyAutomation.MATCH_MODE, GenericKeyProfile.MatchMode.EXACT_NAME.id));
        Set<String> verified = collectMacSet(
                primaryMac,
                brandKeys.optString("lynkOwnerReviewedAddressesV2", ""),
                brandKeys.optString("lynkKeyConfirmedAddresses", ""),
                audioMac);

        List<GenericKeyBroadcastParser.FilterSpec> specs = new ArrayList<GenericKeyBroadcastParser.FilterSpec>();
        boolean includeNameSpec = !reviewedName.isEmpty() && mode == GenericKeyProfile.MatchMode.EXACT_NAME;
        addAddressSpecs(specs, verified, MAX_FILTERS_PER_VEHICLE - (includeNameSpec ? 1 : 0));
        if (includeNameSpec && specs.size() < MAX_FILTERS_PER_VEHICLE) {
            specs.add(new GenericKeyBroadcastParser.FilterSpec(
                    GenericKeyBroadcastParser.FilterKind.DEVICE_NAME,
                    reviewedName,
                    GenericKeyProfile.NO_MANUFACTURER_ID));
        }

        return new StandbyCandidate(
                profile.vehicleId(),
                profile.displayName(),
                brand,
                EngineKind.LYNK,
                profile.appWidgetId(),
                unlock,
                lock,
                notice,
                defaultDbm,
                primaryMac,
                verified,
                reviewedName,
                mode,
                null,
                audioMac,
                false,
                allowBleReturn,
                trimSpecs(specs, MAX_FILTERS_PER_VEHICLE));
    }

    private static StandbyCandidate buildGenericCandidate(
            SharedPreferences prefs,
            VehicleProfile profile,
            BrandConfig brand,
            JSONObject brandKeys,
            JSONObject genericPlan,
            JSONObject confirmations,
            boolean shizukuGlobalEnabled,
            String unifiedCarAudioMac,
            boolean allowBleReturn) {
        if (!GenericKeyEligibility.supportsBrand(brand, true)) return null;
        if (!brandKeys.optBoolean(GenericKeyAutomation.KEY_MONITORING, false)) return null;
        int widgetId = brandKeys.optInt(GenericKeyAutomation.KEY_WIDGET_ID, -1);
        String sig = brandKeys.optString(GenericKeyAutomation.KEY_WIDGET_SIGNATURE, "").trim();
        if (widgetId != profile.appWidgetId() || sig.isEmpty()) return null;

        boolean requiresShizuku = GenericKeyEligibility.requiresShizukuRelay(brand);
        boolean fgSwitchEnabled = readArchivedForegroundLaunchSwitch(prefs, confirmations, brand.id);
        if (requiresShizuku) {
            if (!GenericKeyEligibility.hasShizukuRelaySwitchesConfigured(fgSwitchEnabled, shizukuGlobalEnabled)) {
                return null;
            }
        } else if (GenericKeyEligibility.blockedByForegroundLaunch(brand, fgSwitchEnabled)) {
            return null;
        }

        boolean planDefaultEnabled = genericPlan == null || genericPlan.optBoolean("galaxyUnlock.defaultEnabled", true);
        boolean unlock = brandKeys.optBoolean(GenericKeyAutomation.KEY_UNLOCK, false) && planDefaultEnabled;
        boolean lock = brandKeys.optBoolean(GenericKeyAutomation.KEY_LOCK, false);
        boolean notice = brandKeys.optBoolean(GenericKeyAutomation.KEY_NEAR_QUICK_NOTICE, false);
        if (!unlock && !lock && !notice) return null;

        String audioMac = !unifiedCarAudioMac.isEmpty()
                ? unifiedCarAudioMac
                : GenericKeyProfile.normalizeMac(brandKeys.optString(GenericKeyAutomation.KEY_CAR_AUDIO_ADDRESS, ""));
        GenericKeyProfile keyProfile = new GenericKeyProfile(
                brandKeys.optString(GenericKeyAutomation.KEY_ADDRESS, ""),
                brandKeys.optString(GenericKeyAutomation.KEY_NAME, ""),
                GenericKeyProfile.MatchMode.fromId(
                        brandKeys.optString(GenericKeyAutomation.KEY_MATCH_MODE, GenericKeyProfile.MatchMode.EXACT_NAME.id)),
                brandKeys.optString(GenericKeyAutomation.KEY_SERVICE_UUID, ""),
                brandKeys.optInt(GenericKeyAutomation.KEY_MANUFACTURER_ID, GenericKeyProfile.NO_MANUFACTURER_ID),
                brandKeys.optString(GenericKeyAutomation.KEY_CONFIRMED_ADDRESSES, ""),
                audioMac,
                brandKeys.optString(GenericKeyAutomation.KEY_CAR_AUDIO_NAME, ""));
        if (!keyProfile.isValid()) return null;

        int defaultDbm = genericPlan == null
                ? DEFAULT_UNLOCK_DBM
                : genericPlan.optInt("galaxyUnlock.defaultDbm", DEFAULT_UNLOCK_DBM);
        Set<String> verified = new LinkedHashSet<String>(keyProfile.knownKeyAddresses());
        List<GenericKeyBroadcastParser.FilterSpec> rawSpecs;
        if (keyProfile.isGenericGeelyAutoRule() && verified.isEmpty()) {
            // Unconfirmed generic Geely_Auto cannot uniquely identify this car in background standby.
            rawSpecs = Collections.emptyList();
        } else if (keyProfile.isGenericGeelyAutoRule()) {
            rawSpecs = new ArrayList<GenericKeyBroadcastParser.FilterSpec>();
            addAddressSpecs(rawSpecs, verified, MAX_FILTERS_PER_VEHICLE);
        } else {
            rawSpecs = GenericKeyBroadcastParser.buildFilterSpecs(keyProfile, false, Collections.<String>emptyList());
        }

        return new StandbyCandidate(
                profile.vehicleId(),
                profile.displayName(),
                brand,
                EngineKind.GENERIC,
                profile.appWidgetId(),
                unlock,
                lock,
                notice,
                defaultDbm,
                keyProfile.address(),
                verified,
                keyProfile.keyName(),
                keyProfile.matchMode(),
                keyProfile,
                audioMac,
                requiresShizuku,
                allowBleReturn,
                trimSpecs(rawSpecs, MAX_FILTERS_PER_VEHICLE));
    }

    private static boolean readArchivedForegroundLaunchSwitch(
            SharedPreferences prefs, JSONObject confirmations, String brandId) {
        if (brandId == null || brandId.isEmpty()) return ForegroundLaunchPolicy.defaultEnabled();
        String key = ConfirmationCoordinator.foregroundLaunchKey(brandId);
        if (confirmations != null && confirmations.has(key)) {
            return confirmations.optBoolean(key, ForegroundLaunchPolicy.defaultEnabled());
        }
        if (prefs != null && prefs.contains(key)) {
            return prefs.getBoolean(key, ForegroundLaunchPolicy.defaultEnabled());
        }
        return ForegroundLaunchPolicy.defaultEnabled();
    }

    private static Set<String> collectMacSet(String primary, String csvA, String csvB, String excludedAudio) {
        Set<String> set = new LinkedHashSet<String>();
        String cleanExcluded = GenericKeyProfile.normalizeMac(excludedAudio);
        addMacToken(set, primary, cleanExcluded);
        addMacCsv(set, csvA, cleanExcluded);
        addMacCsv(set, csvB, cleanExcluded);
        return set;
    }

    private static void addMacCsv(Set<String> set, String csv, String excludedAudio) {
        if (csv == null || csv.trim().isEmpty()) return;
        for (String part : csv.split("[,;\\s]+")) {
            addMacToken(set, part, excludedAudio);
        }
    }

    private static void addMacToken(Set<String> set, String raw, String excludedAudio) {
        String norm = GenericKeyProfile.normalizeMac(raw);
        if (!norm.isEmpty() && !norm.equalsIgnoreCase(excludedAudio) && set.size() < 6) {
            set.add(norm);
        }
    }

    private static void addAddressSpecs(
            List<GenericKeyBroadcastParser.FilterSpec> out,
            Set<String> addresses,
            int limit) {
        if (addresses == null || limit <= 0) return;
        for (String addr : addresses) {
            if (out.size() >= limit) break;
            out.add(new GenericKeyBroadcastParser.FilterSpec(
                    GenericKeyBroadcastParser.FilterKind.DEVICE_ADDRESS,
                    addr,
                    GenericKeyProfile.NO_MANUFACTURER_ID));
        }
    }

    private static List<GenericKeyBroadcastParser.FilterSpec> trimSpecs(
            List<GenericKeyBroadcastParser.FilterSpec> specs,
            int maxCount) {
        if (specs == null || specs.isEmpty() || maxCount <= 0) {
            return Collections.emptyList();
        }
        List<GenericKeyBroadcastParser.FilterSpec> out =
                new ArrayList<GenericKeyBroadcastParser.FilterSpec>(Math.min(specs.size(), maxCount));
        for (GenericKeyBroadcastParser.FilterSpec s : specs) {
            if (s == null || s.kind() == GenericKeyBroadcastParser.FilterKind.FOREGROUND_WIDE) continue;
            out.add(s);
            if (out.size() >= maxCount) break;
        }
        return out;
    }

    /**
     * Merges unique screen-off hardware {@link GenericKeyBroadcastParser.FilterSpec}s across all
     * eligible standby vehicles, capped at {@code maxFilters}.
     */
    static List<GenericKeyBroadcastParser.FilterSpec> buildMergedFilterSpecs(
            List<StandbyCandidate> candidates,
            int maxFilters) {
        if (candidates == null || candidates.isEmpty() || maxFilters <= 0) {
            return Collections.emptyList();
        }
        int cap = Math.min(maxFilters, MAX_TOTAL_STANDBY_FILTERS);
        List<GenericKeyBroadcastParser.FilterSpec> merged =
                new ArrayList<GenericKeyBroadcastParser.FilterSpec>(cap);
        Set<String> seen = new LinkedHashSet<String>();
        // Pass 1: guarantee at least 1 primary filter per standby vehicle before adding secondary filters.
        for (StandbyCandidate c : candidates) {
            if (c == null || !c.hasHardwareBleFilters()) continue;
            GenericKeyBroadcastParser.FilterSpec first = c.filterSpecs().get(0);
            if (seen.add(filterSpecKey(first))) {
                merged.add(first);
                if (merged.size() >= cap) return Collections.unmodifiableList(merged);
            }
        }
        // Pass 2: append remaining secondary filters in garage priority order.
        for (StandbyCandidate c : candidates) {
            if (c == null || !c.hasHardwareBleFilters()) continue;
            List<GenericKeyBroadcastParser.FilterSpec> specs = c.filterSpecs();
            for (int i = 1; i < specs.size(); i++) {
                GenericKeyBroadcastParser.FilterSpec spec = specs.get(i);
                if (seen.add(filterSpecKey(spec))) {
                    merged.add(spec);
                    if (merged.size() >= cap) return Collections.unmodifiableList(merged);
                }
            }
        }
        return merged.isEmpty()
                ? Collections.<GenericKeyBroadcastParser.FilterSpec>emptyList()
                : Collections.unmodifiableList(merged);
    }

    static List<ScanFilter> toAndroidScanFilters(List<GenericKeyBroadcastParser.FilterSpec> specs) {
        if (specs == null || specs.isEmpty()) return Collections.emptyList();
        List<ScanFilter> out = new ArrayList<ScanFilter>(specs.size());
        for (GenericKeyBroadcastParser.FilterSpec spec : specs) {
            if (spec == null) continue;
            switch (spec.kind()) {
                case DEVICE_ADDRESS:
                    out.add(new ScanFilter.Builder().setDeviceAddress(spec.value()).build());
                    break;
                case DEVICE_NAME:
                    out.add(new ScanFilter.Builder().setDeviceName(spec.value()).build());
                    break;
                case SERVICE_UUID:
                    try {
                        out.add(new ScanFilter.Builder()
                                .setServiceUuid(ParcelUuid.fromString(spec.value()))
                                .build());
                    } catch (IllegalArgumentException ignored) {
                    }
                    break;
                case MANUFACTURER_ID:
                    out.add(new ScanFilter.Builder()
                            .setManufacturerData(spec.manufacturerId(), new byte[0], new byte[0])
                            .build());
                    break;
                default:
                    break;
            }
        }
        return out.isEmpty() ? Collections.<ScanFilter>emptyList() : Collections.unmodifiableList(out);
    }

    static List<ScanFilter> appendAuxiliaryScanFilters(
            List<ScanFilter> primaryFilters,
            List<ScanFilter> auxiliaryFilters) {
        if (primaryFilters == null || primaryFilters.isEmpty()) return Collections.emptyList();
        if (auxiliaryFilters == null || auxiliaryFilters.isEmpty()) return primaryFilters;
        List<ScanFilter> combined = new ArrayList<ScanFilter>(primaryFilters.size() + auxiliaryFilters.size());
        for (ScanFilter f : primaryFilters) {
            if (f != null && !combined.contains(f)) combined.add(f);
        }
        for (ScanFilter aux : auxiliaryFilters) {
            if (aux != null && !combined.contains(aux)) combined.add(aux);
        }
        return Collections.unmodifiableList(combined);
    }

    private static String filterSpecKey(GenericKeyBroadcastParser.FilterSpec spec) {
        return spec.kind().name() + ":" + spec.value() + ":" + spec.manufacturerId();
    }

    /**
     * Evaluates a classic Bluetooth {@code ACTION_ACL_CONNECTED} event against background standby
     * vehicles' bound infotainment audio MAC addresses.
     */
    synchronized RouteDecision evaluateCarAudioConnected(
            String connectedAddress,
            List<StandbyCandidate> candidates,
            ActiveKeyBusyState activeBusy,
            AutoSwitchGate switchGate,
            long nowElapsedMs) {
        String normAddr = GenericKeyProfile.normalizeMac(connectedAddress);
        if (normAddr.isEmpty() || candidates == null || candidates.isEmpty()) {
            return RouteDecision.IGNORED;
        }
        ActiveKeyBusyState busy = activeBusy == null ? ActiveKeyBusyState.IDLE : activeBusy;
        if (busy.blocksAnyAutoSwitch()) {
            return new RouteDecision(Verdict.BLOCKED_ACTIVE_BUSY, null, null, false,
                    "当前座驾正处于在车或离车待锁保护期，暂不响应后台车载蓝牙切车");
        }

        List<StandbyCandidate> matched = new ArrayList<StandbyCandidate>(2);
        for (StandbyCandidate c : candidates) {
            if (c != null && c.hasCarAudio() && c.carAudioAddress().equalsIgnoreCase(normAddr)) {
                matched.add(c);
            }
        }
        if (matched.isEmpty()) {
            return RouteDecision.IGNORED;
        }
        if (matched.size() > 1) {
            return new RouteDecision(Verdict.BLOCKED_AMBIGUOUS, null, null, false,
                    "多辆后台座驾绑定了同一车载蓝牙地址，已拦截自动切车");
        }

        StandbyCandidate sole = matched.get(0);
        if (switchGate != null && !switchGate.canAutoSwitch(sole.vehicleId(), true)) {
            return new RouteDecision(Verdict.BLOCKED_POLICY_OR_COOLDOWN, sole, null, false,
                    "当前已锁定主车，跳过车载蓝牙自动切车");
        }
        return new RouteDecision(
                Verdict.SWITCH_BY_CAR_AUDIO,
                sole,
                null,
                false,
                "已连接「" + sole.displayName() + "」车载蓝牙，已自动切回并恢复无感钥匙");
    }

    @android.annotation.SuppressLint("MissingPermission")
    ObservedAdFrame parseScanResult(ScanResult result, long nowElapsedMs) {
        if (result == null || result.getDevice() == null) return null;
        String addr;
        try {
            addr = GenericKeyProfile.normalizeMac(result.getDevice().getAddress());
        } catch (SecurityException denied) {
            return null;
        }
        if (addr.isEmpty()) return null;
        GenericKeyBroadcastParser.ParsedAd parsed =
                GenericKeyBroadcastParser.parseScanResult(result, stickyNames);
        long tsNanos = result.getTimestampNanos();
        long sampleAt = tsNanos > 0L ? (tsNanos / 1_000_000L) : nowElapsedMs;
        if (sampleAt <= 0L || sampleAt > nowElapsedMs) sampleAt = nowElapsedMs;
        ScanRecord record = result.getScanRecord();
        byte[] geelyMfg = record == null ? null : record.getManufacturerSpecificData(VehicleBeaconVerifier.GEELY);
        byte[] compatMfg = record == null ? null : record.getManufacturerSpecificData(VehicleBeaconVerifier.COMPAT);
        byte[] legacyMfg = record == null ? null : record.getManufacturerSpecificData(VehicleBeaconVerifier.LEGACY);
        return new ObservedAdFrame(
                addr,
                parsed.name(),
                result.getRssi(),
                tsNanos,
                sampleAt,
                geelyMfg,
                compatMfg,
                legacyMfg,
                result);
    }

    /**
     * Evaluates a non-active BLE advertisement frame against background standby vehicles.
     */
    synchronized RouteDecision evaluateBleFrame(
            ObservedAdFrame frame,
            List<StandbyCandidate> candidates,
            Set<String> allFleetCarAudioAddresses,
            ActiveKeyBusyState activeBusy,
            AutoSwitchGate switchGate,
            long nowElapsedMs) {
        if (frame == null || candidates == null || candidates.isEmpty()) {
            return RouteDecision.IGNORED;
        }
        ActiveKeyBusyState busy = activeBusy == null ? ActiveKeyBusyState.IDLE : activeBusy;
        if (busy.blocksAnyAutoSwitch()) {
            accumulators.clear();
            return new RouteDecision(Verdict.BLOCKED_ACTIVE_BUSY, null, null, false,
                    "当前座驾处于在车或离车待锁保护期");
        }
        if (lastAutoSwitchElapsedMs >= 0L
                && nowElapsedMs >= lastAutoSwitchElapsedMs
                && (nowElapsedMs - lastAutoSwitchElapsedMs) < AUTO_RETURN_COOLDOWN_MS) {
            return new RouteDecision(Verdict.BLOCKED_POLICY_OR_COOLDOWN, null, null, false,
                    "自动归位防抖冷却中");
        }

        List<StandbyCandidate> matched = new ArrayList<StandbyCandidate>(2);
        for (StandbyCandidate c : candidates) {
            if (c != null && c.matchesAdvertisement(frame, allFleetCarAudioAddresses)) {
                matched.add(c);
            }
        }
        if (matched.isEmpty()) {
            return RouteDecision.IGNORED;
        }
        if (matched.size() > 1) {
            return new RouteDecision(Verdict.BLOCKED_AMBIGUOUS, null, null, false,
                    "多辆后台座驾同时匹配同一蓝牙广播，已跳过自动切车");
        }

        StandbyCandidate target = matched.get(0);
        if (switchGate != null && !switchGate.canAutoSwitch(target.vehicleId(), false)) {
            return new RouteDecision(Verdict.BLOCKED_POLICY_OR_COOLDOWN, target, null, false,
                    "主车已锁定或处于手动切车冷却期");
        }

        boolean shouldPrewarmShizuku = target.requiresShizukuRelay()
                && frame.rssi() >= APPROACH_PREWARM_MIN_DBM;

        if (busy.activeInNearZone()) {
            return new RouteDecision(Verdict.BLOCKED_ACTIVE_BUSY, target, null, false,
                    "当前活跃座驾仍在近场区，防并排误切");
        }

        int requiredDbm = busy.activeSignalFresh()
                ? Math.max(target.targetUnlockDbm(), busy.activeLastRssi() + ADJACENT_LEAD_REQUIRED_DB)
                : target.switchThresholdDbm();
        int requiredFrames = busy.activeSignalFresh()
                ? ADJACENT_CONFIRM_MIN_FRAMES
                : IDLE_CONFIRM_MIN_FRAMES;

        pruneAllAccumulators(nowElapsedMs);
        if (frame.rssi() < requiredDbm) {
            return new RouteDecision(
                    shouldPrewarmShizuku ? Verdict.ACCUMULATING_APPROACH : Verdict.IGNORED,
                    target, null, shouldPrewarmShizuku, "");
        }

        ApproachAccumulator acc = accumulators.get(target.vehicleId());
        if (acc == null) {
            acc = new ApproachAccumulator();
            accumulators.put(target.vehicleId(), acc);
        }
        acc.record(frame, nowElapsedMs);

        if (acc.frameCount() < requiredFrames || acc.averageRssi() < requiredDbm) {
            return new RouteDecision(Verdict.ACCUMULATING_APPROACH, target, null, shouldPrewarmShizuku, "");
        }

        // Tie-break against any other background candidate that also accumulated fresh near frames.
        int targetAvg = acc.averageRssi();
        for (Map.Entry<String, ApproachAccumulator> entry : accumulators.entrySet()) {
            if (target.vehicleId().equals(entry.getKey())) continue;
            ApproachAccumulator rival = entry.getValue();
            if (rival.frameCount() >= IDLE_CONFIRM_MIN_FRAMES
                    && (targetAvg - rival.averageRssi()) < MULTI_STANDBY_TIEBREAK_DB) {
                return new RouteDecision(Verdict.BLOCKED_AMBIGUOUS, target, null, false,
                        "多辆后台待命车同时进入近场且信号接近，暂不盲切");
            }
        }

        SeedHandoff seed = new SeedHandoff(
                target.vehicleId(),
                target.engineKind(),
                acc.copySamples(),
                acc.lastRawScanResult(),
                nowElapsedMs);
        String detail = "检测到走近「" + target.displayName() + "」（" + frame.rssi()
                + " dBm），已自动切回座驾并恢复无感钥匙";
        return new RouteDecision(
                Verdict.SWITCH_BY_BLE_APPROACH,
                target,
                seed,
                shouldPrewarmShizuku,
                detail);
    }

    private void pruneAllAccumulators(long nowElapsedMs) {
        List<String> stale = null;
        for (Map.Entry<String, ApproachAccumulator> entry : accumulators.entrySet()) {
            entry.getValue().prune(nowElapsedMs);
            if (entry.getValue().frameCount() == 0) {
                if (stale == null) stale = new ArrayList<String>(2);
                stale.add(entry.getKey());
            }
        }
        if (stale != null) {
            for (String key : stale) accumulators.remove(key);
        }
    }

    static String formatStandbyNotificationBody(
            List<StandbyCandidate> candidates,
            String pauseStatus) {
        if (candidates == null || candidates.isEmpty()) {
            return "暂无后台待命无感钥匙座驾";
        }
        String label = formatCandidateFleetShortLabel(candidates);
        if (pauseStatus != null && !pauseStatus.trim().isEmpty()) {
            return "后台守候" + label + " · " + pauseStatus.trim();
        }
        return "正在后台守候" + label + "，走近或连上车载蓝牙自动切回";
    }

    static String formatPanelStandbyBanner(
            List<StandbyCandidate> candidates,
            boolean primaryLockedToCurrent) {
        if (candidates == null || candidates.isEmpty()) return "";
        String label = formatCandidateFleetShortLabel(candidates);
        if (primaryLockedToCurrent) {
            return "后台钥匙已就绪（" + label + "）· 当前已锁定主车不自动切换";
        }
        return "后台无感待命：" + label + "（走近或连车机自动切回）";
    }

    static String formatCandidateFleetShortLabel(List<StandbyCandidate> candidates) {
        if (candidates == null || candidates.isEmpty()) return "";
        String first = "「" + candidates.get(0).displayName() + "」";
        if (candidates.size() == 1) return first;
        return first + "等 " + candidates.size() + " 辆";
    }

    @Override
    public String toString() {
        return "MultiVehicleKeyStandbyRouter{cooldownAt=" + lastAutoSwitchElapsedMs
                + ", hasSeed=" + (pendingSeedHandoff != null) + "}";
    }
}
