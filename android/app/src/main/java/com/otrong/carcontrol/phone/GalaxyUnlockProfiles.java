package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Local automatic lock and unlock plans (and exclusion zones) for places and phone-local times. */
final class GalaxyUnlockProfiles {
    static final int DEFAULT_DBM = -75;
    static final int MIN_DBM = -95;
    static final int MAX_DBM = -50;
    static final int DEFAULT_LOCK_DBM = -85;
    static final int MIN_LOCK_DBM = -105;
    static final int MAX_LOCK_DBM = -60;
    static final int MIN_DISTANCE_GAP_DBM = 5;
    static final int EVERY_DAY = 0x7f;
    static final double MAX_ACCURACY_METRES = 2_500;
    static final int LEGACY_PLACE_RADIUS_METRES = 1_500;
    static final int DEFAULT_EXCLUDE_RADIUS_METRES = 200;
    static final int DEFAULT_CUSTOM_RADIUS_METRES = 350;
    static final int MIN_PLACE_RADIUS_METRES = 100;
    static final int MAX_PLACE_RADIUS_METRES = 2_000;
    static final int[] RADIUS_PRESETS_METRES = {100, 200, 350, 500, 1_500};
    private static final double PLACE_RADIUS_METRES = LEGACY_PLACE_RADIUS_METRES;
    private static final String PROFILES = "galaxyUnlock.placeProfiles";
    private static final String FALLBACK = "galaxyUnlock.defaultDbm";
    private static final String FALLBACK_ENABLED = "galaxyUnlock.defaultEnabled";
    private static final String FALLBACK_POCKET = "galaxyUnlock.defaultPocketUnlock";
    private static final String LOCK_FALLBACK = "galaxyUnlock.defaultLockDbm";
    private static final String LOCK_FALLBACK_ENABLED = "galaxyUnlock.defaultLockEnabled";
    private static final String POCKET = "pocketUnlock";
    private static final String PAUSE_PLUGGED = "pauseWhenPlugged";
    private static final String FALLBACK_PAUSE_PLUGGED = "galaxyUnlock.defaultPauseWhenPlugged";
    private static final String NOTIFICATION = "preferNotification";
    private static final String PLACE_MODE = "placeMode";
    private static final String RADIUS_METRES = "radiusMetres";
    private static final String WIFI_SSIDS = "wifiSsids";
    static final String LEGACY_DEFAULT_WAKE = "galaxyUnlock.defaultOfficialWake";
    private static final String FALLBACK_NOTIFICATION = "galaxyUnlock.defaultPreferNotification";

    enum PlaceMode {
        CUSTOM("custom"),
        EXCLUDE_ALL("exclude_all"),
        EXCLUDE_UNLOCK_ONLY("exclude_unlock_only");

        private final String wire;

        PlaceMode(String wire) {
            this.wire = wire;
        }

        String wireValue() {
            return wire;
        }

        boolean isExclude() {
            return this != CUSTOM;
        }

        boolean excludes(ControlDirection direction) {
            if (this == EXCLUDE_ALL) {
                return direction == ControlDirection.UNLOCK || direction == ControlDirection.LOCK;
            }
            if (this == EXCLUDE_UNLOCK_ONLY) {
                return direction == ControlDirection.UNLOCK;
            }
            return false;
        }

        static PlaceMode fromWire(String raw) {
            if (raw == null) return CUSTOM;
            String clean = raw.trim();
            for (PlaceMode mode : values()) {
                if (mode.wire.equalsIgnoreCase(clean) || mode.name().equalsIgnoreCase(clean)) {
                    return mode;
                }
            }
            return CUSTOM;
        }
    }

    static int clampRadiusMetres(int metres) {
        return Math.max(MIN_PLACE_RADIUS_METRES, Math.min(MAX_PLACE_RADIUS_METRES, metres));
    }

    static String formatRadiusLabel(int metres) {
        int clamped = clampRadiusMetres(metres);
        if (clamped >= 1_000 && clamped % 100 == 0) {
            if (clamped % 1_000 == 0) return (clamped / 1_000) + " 公里";
            return (clamped / 1_000) + "." + ((clamped % 1_000) / 100) + " 公里";
        }
        return clamped + " 米";
    }

    record Point(double latitude, double longitude, double accuracy) {
        boolean usable() {
            return Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180
                    && accuracy > 0 && accuracy <= MAX_ACCURACY_METRES;
        }

        double metresTo(Point other) {
            double dLat = Math.toRadians(other.latitude - latitude);
            double dLon = Math.toRadians(other.longitude - longitude);
            double sinLat = Math.sin(dLat / 2);
            double sinLon = Math.sin(dLon / 2);
            double a = sinLat * sinLat + Math.cos(Math.toRadians(latitude))
                    * Math.cos(Math.toRadians(other.latitude)) * sinLon * sinLon;
            return 12_742_000 * Math.asin(Math.sqrt(Math.min(1, a)));
        }
    }

    record Period(int days, int startMinute, int endMinute) {
        boolean valid() {
            return days > 0 && days <= EVERY_DAY && startMinute >= 0 && startMinute < 1_440
                    && endMinute >= 0 && endMinute < 1_440 && startMinute != endMinute;
        }

        boolean includes(LocalDateTime time) {
            int minute = time.getHour() * 60 + time.getMinute();
            DayOfWeek today = time.getDayOfWeek();
            if (startMinute < endMinute) return includesDay(today) && minute >= startMinute && minute < endMinute;
            return (includesDay(today) && minute >= startMinute)
                    || (includesDay(today.minus(1)) && minute < endMinute);
        }

        private boolean includesDay(DayOfWeek day) { return (days & (1 << (day.getValue() - 1))) != 0; }
    }

    record Actions(boolean unlock, int unlockDbm, boolean lock, int lockDbm, boolean pocketUnlock,
                   boolean preferNotification, boolean pauseWhenPlugged) {
        Actions(boolean unlock, int unlockDbm, boolean lock, int lockDbm, boolean pocketUnlock,
                boolean preferNotification) {
            this(unlock, unlockDbm, lock, lockDbm, pocketUnlock, preferNotification, false);
        }

        Actions(boolean unlock, int unlockDbm, boolean lock, int lockDbm) {
            this(unlock, unlockDbm, lock, lockDbm, false, false);
        }

        Actions(boolean unlock, int unlockDbm, boolean lock, int lockDbm, boolean pocketUnlock) {
            this(unlock, unlockDbm, lock, lockDbm, pocketUnlock, false);
        }

        Choice choice(String id, String name, List<Period> periods, ControlDirection direction) {
            boolean unlocking = direction == ControlDirection.UNLOCK;
            return new Choice(name, dbm(direction), periods, id.isEmpty(), id,
                    unlocking && pocketUnlock, preferNotification);
        }

        Actions withoutPocketUnlock() { return new Actions(unlock, unlockDbm, lock, lockDbm, false, preferNotification, pauseWhenPlugged); }

        Actions {
            unlockDbm = clamp(unlockDbm);
            lockDbm = clampLock(lockDbm);
        }

        boolean enabled(ControlDirection direction) {
            return direction == ControlDirection.UNLOCK ? unlock : direction == ControlDirection.LOCK && lock;
        }

        int dbm(ControlDirection direction) { return direction == ControlDirection.LOCK ? lockDbm : unlockDbm; }

        boolean distancesValid() { return !unlock || !lock || lockDbm <= maxLockDbm(unlockDbm); }
    }

    static int maxLockDbm(int unlockDbm) { return Math.min(MAX_LOCK_DBM, unlockDbm - MIN_DISTANCE_GAP_DBM); }

    static int minUnlockDbm(int lockDbm) { return Math.max(MIN_DBM, Math.min(MAX_DBM, lockDbm + MIN_DISTANCE_GAP_DBM)); }

    static int clampLock(int dbm) { return Math.max(MIN_LOCK_DBM, Math.min(MAX_LOCK_DBM, dbm)); }

    record Profile(String id, String name, Point point, Actions actions, List<Period> periods, String nearbyAddress,
                   boolean enabled, PlaceMode mode, int radiusMetres, List<String> wifiSsids) {
        Profile(String id, String name, Point point, Actions actions, List<Period> periods, String nearbyAddress,
                boolean enabled) {
            this(id, name, point, actions, periods, nearbyAddress, enabled,
                    PlaceMode.CUSTOM, LEGACY_PLACE_RADIUS_METRES, List.of());
        }

        Profile {
            periods = periods == null ? List.of() : List.copyOf(periods);
            nearbyAddress = nearbyAddress == null ? "" : nearbyAddress.trim();
            mode = mode == null ? PlaceMode.CUSTOM : mode;
            radiusMetres = radiusMetres <= 0
                    ? (mode.isExclude() ? DEFAULT_EXCLUDE_RADIUS_METRES : LEGACY_PLACE_RADIUS_METRES)
                    : clampRadiusMetres(radiusMetres);
            wifiSsids = sanitizeWifiList(wifiSsids);
        }

        boolean matches(Point location) {
            return matches(location, "");
        }

        boolean matches(Point location, String connectedWifiSsid) {
            if (matchesWifi(connectedWifiSsid)) return true;
            if (location == null || !location.usable()) return false;
            if (mode.isExclude()) {
                double maxAllowedAccuracy = Math.max(350.0, radiusMetres * 1.5);
                if (location.accuracy() > maxAllowedAccuracy) return false;
                double accuracyAllowance = Math.min(100.0, Math.max(point.accuracy(), location.accuracy()) * 0.5);
                return point.metresTo(location) <= radiusMetres + accuracyAllowance;
            }
            if (radiusMetres < LEGACY_PLACE_RADIUS_METRES) {
                double radius = Math.max(radiusMetres, Math.min(500.0, Math.max(point.accuracy(), location.accuracy())));
                return point.metresTo(location) <= radius;
            }
            double radius = Math.max(PLACE_RADIUS_METRES, Math.max(point.accuracy(), location.accuracy()));
            return point.metresTo(location) <= radius;
        }

        boolean matchesWifi(String connectedWifiSsid) {
            return !wifiSsids.isEmpty() && NetworkSuppressionGate.matchesNetwork(connectedWifiSsid, wifiSsids);
        }

        boolean excludes(ControlDirection direction) {
            return enabled && mode.excludes(direction);
        }

        boolean enabled(ControlDirection direction) {
            return enabled && !mode.isExclude() && actions.enabled(direction);
        }

        Choice choice(ControlDirection direction) {
            return actions.choice(id, name, periods, direction);
        }

        Profile withEnabled(boolean enabled) {
            return new Profile(id, name, point, actions, periods, nearbyAddress, enabled, mode, radiusMetres, wifiSsids);
        }
    }

    private static List<String> sanitizeWifiList(List<String> raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        LinkedHashSet<String> cleaned = new LinkedHashSet<>();
        for (String item : raw) {
            String norm = NetworkSuppressionGate.normalizeSsid(item);
            if (!norm.isEmpty()) cleaned.add(norm);
        }
        return cleaned.isEmpty() ? List.of() : List.copyOf(cleaned);
    }

    record Choice(String name, int dbm, List<Period> periods, boolean fallback, String planId,
                  boolean pocketUnlock, boolean preferNotification) {
        Choice(String name, int dbm, List<Period> periods, boolean fallback) {
            this(name, dbm, periods, fallback, fallback ? "" : null, false, false);
        }

        Choice(String name, int dbm, List<Period> periods) { this(name, dbm, periods, false); }

        boolean activeAt(LocalDateTime time) { return activeDuring(periods, time); }
    }

    private static boolean activeDuring(List<Period> periods, LocalDateTime time) {
        return periods.isEmpty() || periods.stream().anyMatch(period -> period.includes(time));
    }

    private final java.util.function.BooleanSupplier vehiclePlugged;
    private final SharedPreferences prefs;
    private final Map<String, Profile> profiles = new LinkedHashMap<>();
    private Actions defaults;
    private long selectionRevision;

    GalaxyUnlockProfiles(SharedPreferences prefs) {
        this(prefs, 0);
    }

    GalaxyUnlockProfiles(SharedPreferences prefs, int legacyPocketMode) {
        this(prefs, legacyPocketMode, false);
    }

    GalaxyUnlockProfiles(SharedPreferences prefs, int legacyPocketMode, boolean legacyNotification) {
        this(prefs, legacyPocketMode, legacyNotification, () -> false);
    }

    GalaxyUnlockProfiles(SharedPreferences prefs, int legacyPocketMode, boolean legacyNotification,
                         java.util.function.BooleanSupplier vehiclePlugged) {
        this.vehiclePlugged = vehiclePlugged;
        this.prefs = prefs;
        boolean migratePocket = !prefs.contains(FALLBACK_POCKET);
        boolean migrateNotification = !prefs.contains(FALLBACK_NOTIFICATION);
        // The former brand preference used 2 to opt in to unlock and 1 for diagnostics.
        boolean pocket = migratePocket && legacyPocketMode == 2;
        boolean notification = migrateNotification && legacyNotification;
        defaults = restoredActions(prefs.getBoolean(FALLBACK_ENABLED, true), prefs.getInt(FALLBACK, DEFAULT_DBM),
                prefs.getBoolean(LOCK_FALLBACK_ENABLED, true), prefs.getInt(LOCK_FALLBACK, DEFAULT_LOCK_DBM),
                prefs.getBoolean(FALLBACK_POCKET, pocket), prefs.getBoolean(FALLBACK_NOTIFICATION, notification),
                prefs.getBoolean(FALLBACK_PAUSE_PLUGGED, false));
        SharedPreferences.Editor migration = migratePocket || migrateNotification
                ? prefs.edit().putBoolean(FALLBACK_POCKET, defaults.pocketUnlock())
                        .putBoolean(FALLBACK_NOTIFICATION, defaults.preferNotification()) : null;
        try {
            JSONArray saved = new JSONArray(prefs.getString(PROFILES, "[]"));
            boolean changed = false;
            for (int index = 0; index < saved.length(); index++) {
                JSONObject entry = saved.optJSONObject(index);
                Profile profile = entry == null ? null : decode(entry, pocket, notification);
                if (profile == null) continue;
                profiles.put(profile.id(), profile);
                changed |= migrateOptIn(entry, POCKET, pocket);
                changed |= migrateOptIn(entry, NOTIFICATION, notification);
            }
            if (migration != null && changed) migration.putString(PROFILES, saved.toString());
        } catch (JSONException invalid) {
            // Missing or unreadable settings fall back to the standard sensitivity.
        }
        if (migration != null) migration.apply();
    }

    static boolean sharedOfficialWake(SharedPreferences settings, SharedPreferences plans, String key, String legacyKey) {
        if (settings.contains(key)) return settings.getBoolean(key, false);
        // 0.5.45 stored this in the default plan. Older versions used the previous brand-wide key.
        boolean initial = plans.getBoolean(LEGACY_DEFAULT_WAKE, settings.getBoolean(legacyKey, false));
        settings.edit().putBoolean(key, initial).apply();
        return initial;
    }

    private static boolean migrateOptIn(JSONObject entry, String key, boolean legacyEnabled) throws JSONException {
        if (!legacyEnabled || entry.has(key)) return false;
        entry.put(key, true);
        return true;
    }

    Actions defaults() { return defaults; }
    boolean defaultEnabled() { return defaults.unlock(); }
    boolean canUnlockAt(LocalDateTime time) { return defaults.unlock() || hasActivePlaces(time, ControlDirection.UNLOCK); }
    boolean canLockAt(LocalDateTime time) { return defaults.lock() || hasActivePlaces(time, ControlDirection.LOCK); }

    boolean hasActivePlaces(LocalDateTime time, ControlDirection direction) {
        return hasActivePlaces(profiles.values(), time, direction);
    }

    private static boolean hasActivePlaces(Iterable<Profile> profiles, LocalDateTime time, ControlDirection direction) {
        for (Profile profile : profiles) {
            if (profile.enabled(direction) && activeDuring(profile.periods(), time)) return true;
        }
        return false;
    }

    boolean hasActiveExclusions(LocalDateTime time, ControlDirection direction) {
        for (Profile profile : profiles.values()) {
            if (profile.excludes(direction) && activeDuring(profile.periods(), time)) return true;
        }
        return false;
    }

    boolean hasEnabledExclusions(ControlDirection direction) {
        return profiles.values().stream().anyMatch(profile -> profile.excludes(direction));
    }

    boolean hasAnyEnabledPlaceRules(boolean unlockEnabled, boolean lockEnabled) {
        for (Profile profile : profiles.values()) {
            if (!profile.enabled()) continue;
            if (unlockEnabled && (profile.enabled(ControlDirection.UNLOCK) || profile.excludes(ControlDirection.UNLOCK))) {
                return true;
            }
            if (lockEnabled && (profile.enabled(ControlDirection.LOCK) || profile.excludes(ControlDirection.LOCK))) {
                return true;
            }
        }
        return false;
    }

    boolean hasActivePlaceRulesAt(boolean unlockEnabled, boolean lockEnabled, boolean preparingUnlockWindow,
                                  LocalDateTime time) {
        for (Profile profile : profiles.values()) {
            if (!profile.enabled()) continue;
            boolean inPeriod = activeDuring(profile.periods(), time);
            if (unlockEnabled && (profile.enabled(ControlDirection.UNLOCK) || profile.excludes(ControlDirection.UNLOCK))
                    && (preparingUnlockWindow || inPeriod)) {
                return true;
            }
            if (lockEnabled && (profile.enabled(ControlDirection.LOCK) || profile.excludes(ControlDirection.LOCK))
                    && inPeriod) {
                return true;
            }
        }
        return false;
    }

    boolean hasWifiLinkedPlaces() {
        for (Profile profile : profiles.values()) {
            if (profile.enabled() && !profile.wifiSsids().isEmpty()) return true;
        }
        return false;
    }

    /**
     * Returns {@code true} when the currently connected Wi-Fi SSID already deterministically
     * resolves the active place rule (either directly hitting an active exclusion zone covering
     * all enabled directions, or matching the only active place rules without needing a GPS/network fix).
     */
    boolean satisfiedByConnectedWifi(boolean unlockEnabled, boolean lockEnabled,
                                     String connectedWifiSsid, LocalDateTime time) {
        String cleanSsid = NetworkSuppressionGate.normalizeSsid(connectedWifiSsid);
        if (cleanSsid.isEmpty()) return false;
        boolean unlockCovered = !unlockEnabled;
        boolean lockCovered = !lockEnabled;
        List<Profile> wifiMatched = new ArrayList<>();
        for (Profile profile : profiles.values()) {
            if (!profile.enabled() || !activeDuring(profile.periods(), time)) continue;
            if (!profile.matchesWifi(cleanSsid)) continue;
            wifiMatched.add(profile);
            if (unlockEnabled && (profile.excludes(ControlDirection.UNLOCK) || profile.enabled(ControlDirection.UNLOCK))) {
                unlockCovered = true;
            }
            if (lockEnabled && (profile.excludes(ControlDirection.LOCK) || profile.enabled(ControlDirection.LOCK))) {
                lockCovered = true;
            }
        }
        if (wifiMatched.isEmpty()) return false;
        // Only require a coordinate fix if another active exclusion zone physically overlaps one of
        // the Wi-Fi-matched places and could override a custom sensitivity plan.
        for (Profile profile : profiles.values()) {
            if (!profile.enabled() || !activeDuring(profile.periods(), time) || profile.matchesWifi(cleanSsid)) {
                continue;
            }
            boolean overlapsMatched = false;
            for (Profile hit : wifiMatched) {
                double safeSeparation = profile.radiusMetres() + hit.radiusMetres() + 100.0;
                if (profile.point().metresTo(hit.point()) <= safeSeparation) {
                    overlapsMatched = true;
                    break;
                }
            }
            if (!overlapsMatched) continue;
            if (unlockEnabled && profile.excludes(ControlDirection.UNLOCK)
                    && matchedExclusion(ControlDirection.UNLOCK, null, cleanSsid, time) == null) {
                return false;
            }
            if (lockEnabled && profile.excludes(ControlDirection.LOCK)
                    && matchedExclusion(ControlDirection.LOCK, null, cleanSsid, time) == null) {
                return false;
            }
        }
        return unlockCovered && lockCovered;
    }

    int effectiveMatchedRadiusMetres(Point location, String connectedWifiSsid, LocalDateTime time) {
        int best = DEFAULT_EXCLUDE_RADIUS_METRES;
        boolean found = false;
        for (Profile profile : profiles.values()) {
            if (!profile.enabled() || !activeDuring(profile.periods(), time)) continue;
            if (profile.matches(location, connectedWifiSsid)) {
                int r = profile.radiusMetres();
                best = !found ? r : Math.min(best, r);
                found = true;
            }
        }
        return best;
    }

    boolean canUseOfficialNotifications(boolean unlock, boolean lock) {
        if (defaults.preferNotification() && (unlock && defaults.unlock() || lock && defaults.lock())) return true;
        return profiles.values().stream().anyMatch(profile -> !profile.mode().isExclude()
                && profile.actions().preferNotification()
                && (unlock && profile.enabled(ControlDirection.UNLOCK) || lock && profile.enabled(ControlDirection.LOCK)));
    }

    boolean hasEnabledPlaces(ControlDirection direction) {
        return profiles.values().stream().anyMatch(profile -> profile.enabled(direction));
    }
    long selectionRevision() { return selectionRevision; }
    List<Profile> profiles() { return List.copyOf(profiles.values()); }

    long exclusionProfileCount() {
        return profiles.values().stream().filter(p -> p.mode().isExclude()).count();
    }

    void setDefaults(Actions settings) {
        if (defaults.equals(settings)) return;
        validateDistances(settings);
        defaults = settings;
        selectionRevision++;
        prefs.edit().putBoolean(FALLBACK_ENABLED, settings.unlock()).putInt(FALLBACK, settings.unlockDbm())
                .putBoolean(LOCK_FALLBACK_ENABLED, settings.lock()).putInt(LOCK_FALLBACK, settings.lockDbm())
                .putBoolean(FALLBACK_POCKET, settings.pocketUnlock())
                .putBoolean(FALLBACK_NOTIFICATION, settings.preferNotification())
                .putBoolean(FALLBACK_PAUSE_PLUGGED, settings.pauseWhenPlugged()).apply();
    }

    void save(Profile profile) {
        if (!profile.mode().isExclude()) {
            validateDistances(profile.actions());
        }
        Profile previous = profiles.put(profile.id(), profile);
        if (Objects.equals(previous, profile)) return;
        if (profile.enabled() || previous != null && previous.enabled()) selectionRevision++;
        persist();
    }

    void setEnabled(String id, boolean enabled) {
        Profile profile = profiles.get(id);
        if (profile == null || profile.enabled() == enabled) return;
        save(profile.withEnabled(enabled));
    }

    void clearPocketUnlock() {
        boolean changed = defaults.pocketUnlock();
        if (changed) defaults = defaults.withoutPocketUnlock();
        for (var entry : profiles.entrySet()) {
            Profile profile = entry.getValue();
            if (!profile.actions().pocketUnlock()) continue;
            entry.setValue(new Profile(profile.id(), profile.name(), profile.point(),
                    profile.actions().withoutPocketUnlock(), profile.periods(), profile.nearbyAddress(),
                    profile.enabled(), profile.mode(), profile.radiusMetres(), profile.wifiSsids()));
            changed = true;
        }
        if (!changed) return;
        selectionRevision++;
        prefs.edit().putBoolean(FALLBACK_POCKET, false).putString(PROFILES, encodeProfiles()).apply();
    }

    void remove(String id) {
        Profile removed = profiles.remove(id);
        if (removed == null) return;
        persist();
        if (removed.enabled()) selectionRevision++;
    }

    Instant nextWindowChange(ZonedDateTime now) {
        return defaults.unlock() ? null : nextWindowChange(profiles(), now);
    }

    static Instant nextWindowChange(List<Profile> profiles, ZonedDateTime now) {
        List<Profile> enabled = profiles.stream().filter(profile -> profile.enabled(ControlDirection.UNLOCK))
                .collect(Collectors.toList());
        if (enabled.isEmpty() || enabled.stream().anyMatch(profile -> profile.periods().isEmpty())) return null;
        Instant after = now.toInstant();
        ZoneRules zone = now.getZone().getRules();
        TreeSet<Instant> boundaries = new TreeSet<>();
        for (int day = -1; day <= 7; day++) {
            LocalDate date = now.toLocalDate().plusDays(day);
            for (Profile profile : enabled) {
                for (Period period : profile.periods()) {
                    if (!period.includesDay(date.getDayOfWeek())) continue;
                    addBoundary(boundaries, zone, date.atStartOfDay().plusMinutes(period.startMinute()));
                    LocalDate end = period.endMinute() < period.startMinute() ? date.plusDays(1) : date;
                    addBoundary(boundaries, zone, end.atStartOfDay().plusMinutes(period.endMinute()));
                }
            }
        }
        var transition = zone.nextTransition(after);
        if (transition != null && !transition.getDateTimeBefore().toLocalDate().isAfter(now.toLocalDate().plusDays(8))) {
            boundaries.add(transition.getInstant());
        }
        for (Instant boundary : boundaries.tailSet(after, false)) {
            LocalDateTime before = LocalDateTime.ofInstant(boundary.minusNanos(1), now.getZone());
            LocalDateTime at = LocalDateTime.ofInstant(boundary, now.getZone());
            if (hasActivePlaces(enabled, before, ControlDirection.UNLOCK)
                    != hasActivePlaces(enabled, at, ControlDirection.UNLOCK)) return boundary;
        }
        return null;
    }

    private static void addBoundary(TreeSet<Instant> boundaries, ZoneRules zone, LocalDateTime time) {
        for (var offset : zone.getValidOffsets(time)) boundaries.add(time.toInstant(offset));
    }

    boolean hasActiveNoticePlan(boolean unlock, boolean lock, Point location, LocalDateTime time) {
        return hasActiveNoticePlan(unlock, lock, location, "", time);
    }

    boolean hasActiveNoticePlan(boolean unlock, boolean lock, Point location, String connectedWifiSsid,
                                LocalDateTime time) {
        return (unlock && chooseFor(ControlDirection.UNLOCK, location, connectedWifiSsid, time) != null)
                || (lock && chooseFor(ControlDirection.LOCK, location, connectedWifiSsid, time) != null);
    }

    Choice choose(Point location, LocalDateTime time) {
        return choose(location, "", time);
    }

    Choice choose(Point location, String connectedWifiSsid, LocalDateTime time) {
        return chooseFor(ControlDirection.UNLOCK, location, connectedWifiSsid, time);
    }

    Choice chooseLock(Point location, LocalDateTime time, Choice plannedUnlock, Choice activeUnlock) {
        return chooseLock(location, "", time, plannedUnlock, activeUnlock);
    }

    Choice chooseLock(Point location, String connectedWifiSsid, LocalDateTime time,
                      Choice plannedUnlock, Choice activeUnlock) {
        return limitLockDistance(chooseFor(ControlDirection.LOCK, location, connectedWifiSsid, time),
                plannedUnlock, activeUnlock);
    }

    static Choice limitLockDistance(Choice lock, Choice plannedUnlock, Choice activeUnlock) {
        if (lock == null) return null;
        int dbm = lock.dbm();
        if (plannedUnlock != null) dbm = Math.min(dbm, maxLockDbm(plannedUnlock.dbm()));
        if (activeUnlock != null) dbm = Math.min(dbm, maxLockDbm(activeUnlock.dbm()));
        return dbm == lock.dbm() ? lock : new Choice(lock.name(), dbm, lock.periods(), lock.fallback(),
                lock.planId(), lock.pocketUnlock(), lock.preferNotification());
    }

    private Choice chooseFor(ControlDirection direction, Point location, String connectedWifiSsid,
                             LocalDateTime time) {
        // Resolve the winning plan first. An excluded or plug-paused place must never silently activate the default.
        if (matchedExclusion(profiles.values(), direction, location, connectedWifiSsid, time) != null) {
            return null;
        }
        Choice selected = matchedPlan(direction, location, connectedWifiSsid, time);
        return pausedByPlug(selected) ? null : selected;
    }

    private Choice matchedPlan(ControlDirection direction, Point location, String connectedWifiSsid,
                               LocalDateTime time) {
        Choice fallback = defaults.enabled(direction) ? defaults.choice("", "其他地点", List.of(), direction) : null;
        return choose(profiles.values(), fallback, location, connectedWifiSsid, time, direction);
    }

    Profile matchedExclusion(ControlDirection direction, Point location, LocalDateTime time) {
        return matchedExclusion(direction, location, "", time);
    }

    Profile matchedExclusion(ControlDirection direction, Point location, String connectedWifiSsid,
                             LocalDateTime time) {
        return matchedExclusion(profiles.values(), direction, location, connectedWifiSsid, time);
    }

    static Profile matchedExclusion(Iterable<Profile> profiles, ControlDirection direction,
                                    Point location, String connectedWifiSsid, LocalDateTime time) {
        for (Profile profile : profiles) {
            if (!profile.excludes(direction)) continue;
            if (!activeDuring(profile.periods(), time)) continue;
            if (profile.matches(location, connectedWifiSsid)) return profile;
        }
        return null;
    }

    /**
     * Returns {@code true} when all active automatic actions are currently suppressed at this
     * location (either by an explicit exclusion zone, or in whitelist-only mode when a latched
     * location confirms the vehicle is outside every enabled place), allowing the service to
     * suspend connected-RSSI polling and CPU wake locks for minimal power draw.
     */
    boolean allEnabledPlansSuppressedAtPlace(boolean unlockMonitorActive,
                                             boolean lockMonitorActive,
                                             boolean lockAlreadySatisfiedForVisit,
                                             Point location,
                                             String connectedWifiSsid,
                                             boolean locationLatched,
                                             LocalDateTime time) {
        if (!unlockMonitorActive && !lockMonitorActive) return false;
        boolean unlockSuppressed = !unlockMonitorActive
                || matchedExclusion(ControlDirection.UNLOCK, location, connectedWifiSsid, time) != null
                || (locationLatched && !defaults.unlock()
                        && chooseFor(ControlDirection.UNLOCK, location, connectedWifiSsid, time) == null);
        boolean lockSuppressed = !lockMonitorActive
                || matchedExclusion(ControlDirection.LOCK, location, connectedWifiSsid, time) != null
                || (lockAlreadySatisfiedForVisit
                        && matchedExclusion(ControlDirection.UNLOCK, location, connectedWifiSsid, time) != null)
                || (locationLatched && !defaults.lock()
                        && chooseFor(ControlDirection.LOCK, location, connectedWifiSsid, time) == null);
        return unlockSuppressed && lockSuppressed;
    }

    String placeSuppressionStatus(boolean unlockMonitorActive,
                                  boolean lockMonitorActive,
                                  Point location,
                                  String connectedWifiSsid,
                                  LocalDateTime time) {
        Profile unlockEx = unlockMonitorActive
                ? matchedExclusion(ControlDirection.UNLOCK, location, connectedWifiSsid, time) : null;
        Profile lockEx = lockMonitorActive
                ? matchedExclusion(ControlDirection.LOCK, location, connectedWifiSsid, time) : null;
        if (unlockEx != null && (!lockMonitorActive || lockEx != null)) {
            return "已按「" + unlockEx.name() + "」排除暂停解闭锁";
        }
        if (unlockEx != null) {
            return "「" + unlockEx.name() + "」已暂停靠近解锁 · 保留离车上锁";
        }
        if (lockEx != null) {
            return "已按「" + lockEx.name() + "」暂停离开上锁";
        }
        return "";
    }

    boolean pausedAt(ControlDirection direction, Point location, LocalDateTime time) {
        return pausedAt(direction, location, "", time);
    }

    boolean pausedAt(ControlDirection direction, Point location, String connectedWifiSsid, LocalDateTime time) {
        if (matchedExclusion(direction, location, connectedWifiSsid, time) != null) return false;
        return pausedByPlug(matchedPlan(direction, location, connectedWifiSsid, time));
    }

    boolean allEnabledPlansPausedByPlug(boolean unlockMonitorActive,
                                        boolean lockMonitorActive,
                                        Point location,
                                        LocalDateTime time) {
        return allEnabledPlansPausedByPlug(
                defaults, profiles.values(), vehiclePlugged.getAsBoolean(),
                unlockMonitorActive, lockMonitorActive, location, "", time);
    }

    boolean allEnabledPlansPausedByPlug(boolean unlockMonitorActive,
                                        boolean lockMonitorActive,
                                        Point location,
                                        String connectedWifiSsid,
                                        LocalDateTime time) {
        return allEnabledPlansPausedByPlug(
                defaults, profiles.values(), vehiclePlugged.getAsBoolean(),
                unlockMonitorActive, lockMonitorActive, location, connectedWifiSsid, time);
    }

    static boolean allEnabledPlansPausedByPlug(Actions defaults,
                                               Iterable<Profile> profiles,
                                               boolean vehiclePlugged,
                                               boolean unlockMonitorActive,
                                               boolean lockMonitorActive,
                                               Point location,
                                               LocalDateTime time) {
        return allEnabledPlansPausedByPlug(defaults, profiles, vehiclePlugged,
                unlockMonitorActive, lockMonitorActive, location, "", time);
    }

    static boolean allEnabledPlansPausedByPlug(Actions defaults,
                                               Iterable<Profile> profiles,
                                               boolean vehiclePlugged,
                                               boolean unlockMonitorActive,
                                               boolean lockMonitorActive,
                                               Point location,
                                               String connectedWifiSsid,
                                               LocalDateTime time) {
        if (!unlockMonitorActive && !lockMonitorActive) return false;
        if (!vehiclePlugged) return false;
        boolean unlockPaused = !unlockMonitorActive
                || directionPausedByPlug(defaults, profiles, ControlDirection.UNLOCK, location, connectedWifiSsid, time);
        boolean lockPaused = !lockMonitorActive
                || directionPausedByPlug(defaults, profiles, ControlDirection.LOCK, location, connectedWifiSsid, time);
        return unlockPaused && lockPaused;
    }

    private static boolean directionPausedByPlug(Actions defaults,
                                                 Iterable<Profile> profiles,
                                                 ControlDirection direction,
                                                 Point location,
                                                 String connectedWifiSsid,
                                                 LocalDateTime time) {
        if (matchedExclusion(profiles, direction, location, connectedWifiSsid, time) != null) return true;
        if (!hasUnpausedPlanAtTime(defaults, profiles, direction, time)) return true;
        Choice fallback = defaults.enabled(direction) ? defaults.choice("", "其他地点", List.of(), direction) : null;
        Choice matched = choose(profiles, fallback, location, connectedWifiSsid, time, direction);
        if (matched == null) return false;
        if (matched.fallback()) return defaults.pauseWhenPlugged();
        for (Profile profile : profiles) {
            if (profile.id().equals(matched.planId())) {
                return profile.actions().pauseWhenPlugged();
            }
        }
        return false;
    }

    private static boolean hasUnpausedPlanAtTime(Actions defaults,
                                                 Iterable<Profile> profiles,
                                                 ControlDirection direction,
                                                 LocalDateTime time) {
        if (defaults.enabled(direction) && !defaults.pauseWhenPlugged()) return true;
        for (Profile profile : profiles) {
            if (!profile.enabled(direction)) continue;
            if (profile.choice(direction).activeAt(time) && !profile.actions().pauseWhenPlugged()) {
                return true;
            }
        }
        return false;
    }

    boolean pausedByPlug(Choice selected) {
        if (selected == null) return false;
        Actions actions = defaults;
        if (!selected.fallback()) {
            Profile place = profiles.get(selected.planId());
            if (place == null) return false;
            actions = place.actions();
        }
        return actions.pauseWhenPlugged() && vehiclePlugged.getAsBoolean();
    }

    static Choice choose(Iterable<Profile> profiles, Choice fallback, Point location, LocalDateTime time) {
        return choose(profiles, fallback, location, "", time, ControlDirection.UNLOCK);
    }

    static Choice choose(Iterable<Profile> profiles, Choice fallback, Point location, LocalDateTime time,
                         ControlDirection direction) {
        return choose(profiles, fallback, location, "", time, direction);
    }

    static Choice choose(Iterable<Profile> profiles, Choice fallback, Point location, String connectedWifiSsid,
                         LocalDateTime time, ControlDirection direction) {
        if (matchedExclusion(profiles, direction, location, connectedWifiSsid, time) != null) {
            return null;
        }
        boolean hasWifi = !NetworkSuppressionGate.normalizeSsid(connectedWifiSsid).isEmpty();
        boolean hasLoc = location != null && location.usable();
        if (!hasLoc && !hasWifi) return fallback;
        Choice match = null;
        for (Profile profile : profiles) {
            if (!profile.enabled(direction)) continue;
            Choice choice = profile.choice(direction);
            if (!choice.activeAt(time) || !profile.matches(location, connectedWifiSsid)) continue;
            if (match != null) return fallback;
            match = choice;
        }
        return match == null ? fallback : match;
    }

    static Choice fallback(int dbm) { return new Choice("其他地点", clamp(dbm), List.of(), true); }

    static int clamp(int dbm) { return Math.max(MIN_DBM, Math.min(MAX_DBM, dbm)); }

    private static Actions restoredActions(boolean unlock, int unlockDbm, boolean lock, int lockDbm, boolean pocket,
                                           boolean notification, boolean pauseWhenPlugged) {
        Actions actions = new Actions(unlock, unlockDbm, lock, lockDbm, pocket, notification, pauseWhenPlugged);
        return actions.distancesValid() ? actions : new Actions(true, actions.unlockDbm(),
                true, maxLockDbm(actions.unlockDbm()), pocket, notification, pauseWhenPlugged);
    }

    private static void validateDistances(Actions actions) {
        if (!actions.distancesValid()) throw new IllegalArgumentException("Overlapping lock and unlock distances");
    }

    private void persist() {
        prefs.edit().putString(PROFILES, encodeProfiles()).apply();
    }

    private String encodeProfiles() {
        JSONArray saved = new JSONArray();
        for (Profile profile : profiles.values()) {
            try {
                saved.put(encode(profile));
            } catch (JSONException invalid) {
                throw new IllegalArgumentException("Invalid unlock profile", invalid);
            }
        }
        return saved.toString();
    }

    static JSONObject encode(Profile profile) throws JSONException {
        JSONArray periods = new JSONArray();
        for (Period p : profile.periods()) {
            periods.put(new JSONObject().put("days", p.days()).put("start", p.startMinute()).put("end", p.endMinute()));
        }
        JSONObject obj = new JSONObject().put("id", profile.id()).put("name", profile.name())
                .put("lat", profile.point().latitude()).put("lon", profile.point().longitude())
                .put("accuracy", profile.point().accuracy()).put("dbm", profile.actions().unlockDbm()).put("periods", periods)
                .put("unlock", profile.actions().unlock()).put("lock", profile.actions().lock())
                .put("lockDbm", profile.actions().lockDbm()).put(POCKET, profile.actions().pocketUnlock())
                .put(NOTIFICATION, profile.actions().preferNotification())
                .put(PAUSE_PLUGGED, profile.actions().pauseWhenPlugged())
                .put("nearbyAddress", profile.nearbyAddress()).put("enabled", profile.enabled());
        if (profile.mode() != PlaceMode.CUSTOM) {
            obj.put(PLACE_MODE, profile.mode().wireValue());
        }
        if (profile.radiusMetres() != LEGACY_PLACE_RADIUS_METRES || profile.mode() != PlaceMode.CUSTOM) {
            obj.put(RADIUS_METRES, profile.radiusMetres());
        }
        if (!profile.wifiSsids().isEmpty()) {
            JSONArray wifis = new JSONArray();
            for (String ssid : profile.wifiSsids()) wifis.put(ssid);
            obj.put(WIFI_SSIDS, wifis);
        }
        return obj;
    }

    static Profile decode(JSONObject entry) {
        return decode(entry, false, false);
    }

    private static Profile decode(JSONObject entry, boolean pocket, boolean notification) {
        String id = entry.optString("id");
        String name = entry.optString("name").trim();
        Point point = new Point(entry.optDouble("lat"), entry.optDouble("lon"), entry.optDouble("accuracy"));
        if (id.isEmpty() || name.isEmpty() || !point.usable()) return null;
        List<Period> periods = new ArrayList<>();
        JSONArray stored = entry.optJSONArray("periods");
        if (stored != null) {
            for (int index = 0; index < stored.length(); index++) {
                JSONObject item = stored.optJSONObject(index);
                if (item == null) return null;
                Period period = new Period(item.optInt("days", 0), item.optInt("start", -1), item.optInt("end", -1));
                if (!period.valid()) return null;
                periods.add(period);
            }
        }
        Actions actions = restoredActions(entry.optBoolean("unlock", true), entry.optInt("dbm", DEFAULT_DBM),
                entry.optBoolean("lock", false), entry.optInt("lockDbm", DEFAULT_LOCK_DBM),
                entry.optBoolean(POCKET, pocket), entry.optBoolean(NOTIFICATION, notification),
                entry.optBoolean(PAUSE_PLUGGED, false));
        PlaceMode mode = PlaceMode.fromWire(entry.optString(PLACE_MODE, PlaceMode.CUSTOM.wireValue()));
        int defaultRadius = mode.isExclude() ? DEFAULT_EXCLUDE_RADIUS_METRES : LEGACY_PLACE_RADIUS_METRES;
        int radius = clampRadiusMetres(entry.optInt(RADIUS_METRES, defaultRadius));
        List<String> wifis = new ArrayList<>();
        JSONArray wifiArr = entry.optJSONArray(WIFI_SSIDS);
        if (wifiArr != null) {
            for (int i = 0; i < wifiArr.length(); i++) {
                String norm = NetworkSuppressionGate.normalizeSsid(wifiArr.optString(i, ""));
                if (!norm.isEmpty()) wifis.add(norm);
            }
        }
        return new Profile(id, name, point, actions, periods,
                entry.optString("nearbyAddress", ""), entry.optBoolean("enabled", true),
                mode, radius, wifis);
    }
}
