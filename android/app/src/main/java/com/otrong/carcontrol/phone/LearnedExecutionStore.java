package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java runtime execution-mode learner and persistence store for brand packs operating in
 * {@link ForegroundLaunchPolicy.ExecutionMode#AUTO}.
 *
 * <p>Eliminates manual guesswork of {@code foregroundLaunch: true/false} when authoring or
 * importing {@code .brandpack} files through a three-tier closed loop:
 * <ol>
 *   <li><b>Layer 1 (Static zero-click probe)</b>: When bound widget control slots expose an
 *       Activity {@code PendingIntent} on Android 12+, immediately marks the action (or entire
 *       brand when all probed control slots launch Activities / package declares no background
 *       control receivers) as requiring foreground launch.</li>
 *   <li><b>Layer 2 (First-click runtime observation)</b>: When {@code WidgetClickContext}
 *       intercepts {@link ForegroundLaunchPolicy.ClickTargetKind#DIRECT_ACTIVITY}, persists the
 *       learned foreground requirement keyed by {@code (brandId, packageName, officialVersionCode)}.</li>
 *   <li><b>Layer 3 (Queued-broadcast dormancy detection)</b>: Tracks consecutive {@code 5s 帧rev+0}
 *       background control timeouts on healthy (non-{@code FLAG_STOPPED}) official packages (such
 *       as Flutter/RN queued receivers) to surface one-tap foreground relay guidance.</li>
 * </ol>
 */
final class LearnedExecutionStore {
    static final String KEY_PREFIX = "learned_exec.v1.";
    static final int SUSPECT_QUEUED_BROADCAST_THRESHOLD = 2;

    enum LearnedSource {
        NONE,
        STATIC_PENDING_INTENT,
        RUNTIME_CLICK_ACTIVITY,
        QUEUED_BROADCAST_CONFIRMED;

        static LearnedSource fromNameOrNone(String raw) {
            if (raw == null || raw.isEmpty()) return NONE;
            for (LearnedSource candidate : values()) {
                if (candidate.name().equals(raw)) {
                    return candidate;
                }
            }
            return NONE;
        }
    }

    interface KeyValueBackend {
        String getString(String key);
        void putString(String key, String value);
        void remove(String key);
    }

    record BrandSnapshot(
            String brandId,
            String packageName,
            long officialVersionCode,
            boolean learnedAllForeground,
            Set<CarAction> learnedForegroundActions,
            int consecutiveHealthyNoFrameBgTimeouts,
            boolean suspectQueuedBroadcast,
            boolean confirmedQueuedBroadcastRelay,
            LearnedSource source) {

        static final BrandSnapshot EMPTY = new BrandSnapshot(
                "", "", 0L, false, Collections.emptySet(), 0, false, false, LearnedSource.NONE);

        static BrandSnapshot of(
                String brandId,
                String packageName,
                long officialVersionCode,
                boolean learnedAllForeground,
                Set<CarAction> learnedForegroundActions,
                int consecutiveHealthyNoFrameBgTimeouts,
                boolean suspectQueuedBroadcast,
                boolean confirmedQueuedBroadcastRelay,
                LearnedSource source) {
            Set<CarAction> frozenActions = (learnedForegroundActions == null || learnedForegroundActions.isEmpty())
                    ? Collections.emptySet()
                    : Collections.unmodifiableSet(EnumSet.copyOf(learnedForegroundActions));
            return new BrandSnapshot(
                    brandId == null ? "" : brandId,
                    packageName == null ? "" : packageName,
                    officialVersionCode,
                    learnedAllForeground,
                    frozenActions,
                    consecutiveHealthyNoFrameBgTimeouts,
                    suspectQueuedBroadcast,
                    confirmedQueuedBroadcastRelay,
                    source == null ? LearnedSource.NONE : source);
        }

        boolean requiresGlobalForeground() {
            return learnedAllForeground || confirmedQueuedBroadcastRelay;
        }

        boolean hasActionSpecificLearnedRules() {
            return !requiresGlobalForeground() && !learnedForegroundActions.isEmpty();
        }

        boolean requiresAnyForegroundJump() {
            return requiresGlobalForeground() || !learnedForegroundActions.isEmpty();
        }

        boolean requiresForegroundFor(CarAction action) {
            if (requiresGlobalForeground()) return true;
            return action != null && learnedForegroundActions.contains(action);
        }

        boolean requiresForegroundForLockOrUnlock() {
            return requiresForegroundFor(CarAction.LOCK) || requiresForegroundFor(CarAction.UNLOCK);
        }

        String diagnosticSummary(ForegroundLaunchPolicy.ExecutionMode declaredMode) {
            ForegroundLaunchPolicy.ExecutionMode mode = declaredMode == null
                    ? ForegroundLaunchPolicy.ExecutionMode.AUTO
                    : declaredMode;
            if (mode == ForegroundLaunchPolicy.ExecutionMode.FOREGROUND) {
                return "FOREGROUND(DECLARED)";
            }
            if (mode == ForegroundLaunchPolicy.ExecutionMode.BACKGROUND) {
                return "BACKGROUND(DECLARED)";
            }
            if (requiresGlobalForeground()) {
                return "AUTO(LEARNED_ALL:" + source.name() + "@v" + officialVersionCode + ")";
            }
            if (!learnedForegroundActions.isEmpty()) {
                StringBuilder actions = new StringBuilder();
                for (CarAction act : learnedForegroundActions) {
                    if (actions.length() > 0) actions.append(',');
                    actions.append(act.id);
                }
                return "AUTO(LEARNED_ACTIONS=[" + actions + "]:" + source.name() + "@v" + officialVersionCode + ")";
            }
            if (suspectQueuedBroadcast) {
                return "AUTO(SUSPECT_QUEUED_BG:" + consecutiveHealthyNoFrameBgTimeouts + ")";
            }
            return "AUTO(NONE)";
        }
    }

    private final KeyValueBackend backend;

    LearnedExecutionStore(KeyValueBackend backend) {
        if (backend == null) throw new IllegalArgumentException("backend == null");
        this.backend = backend;
    }

    static LearnedExecutionStore fromSharedPreferences(SharedPreferences prefs) {
        return new LearnedExecutionStore(new KeyValueBackend() {
            @Override
            public String getString(String key) {
                return prefs == null ? null : prefs.getString(key, null);
            }

            @Override
            public void putString(String key, String value) {
                if (prefs != null) {
                    prefs.edit().putString(key, value).apply();
                }
            }

            @Override
            public void remove(String key) {
                if (prefs != null) {
                    prefs.edit().remove(key).apply();
                }
            }
        });
    }

    static LearnedExecutionStore inMemory() {
        return new LearnedExecutionStore(new KeyValueBackend() {
            private final Map<String, String> map = new HashMap<>();

            @Override
            public synchronized String getString(String key) {
                return map.get(key);
            }

            @Override
            public synchronized void putString(String key, String value) {
                map.put(key, value);
            }

            @Override
            public synchronized void remove(String key) {
                map.remove(key);
            }
        });
    }

    static String storageKey(String brandId) {
        return KEY_PREFIX + (brandId == null ? "" : brandId.trim());
    }

    synchronized BrandSnapshot snapshot(BrandConfig brand, long installedOfficialVersionCode) {
        if (brand == null || brand.controls == null) {
            return BrandSnapshot.EMPTY;
        }
        ForegroundLaunchPolicy.ExecutionMode mode = brand.controls.executionMode();
        if (mode == ForegroundLaunchPolicy.ExecutionMode.BACKGROUND
                || mode == ForegroundLaunchPolicy.ExecutionMode.FOREGROUND) {
            return BrandSnapshot.EMPTY;
        }
        long effectiveVer = installedOfficialVersionCode > 0L
                ? installedOfficialVersionCode
                : (brand.pack == null ? 0L : brand.pack.officialVersion());
        return snapshot(brand.id, brand.packageName, effectiveVer);
    }

    synchronized BrandSnapshot snapshot(String brandId, String packageName, long currentOfficialVersionCode) {
        if (brandId == null || brandId.trim().isEmpty() || packageName == null || packageName.trim().isEmpty()) {
            return BrandSnapshot.EMPTY;
        }
        BrandSnapshot stored = readStored(brandId.trim());
        if (stored == null) {
            return BrandSnapshot.EMPTY;
        }
        if (!packageName.trim().equals(stored.packageName())) {
            backend.remove(storageKey(brandId));
            return BrandSnapshot.EMPTY;
        }
        return stored;
    }

    /**
     * Layer 1: Records zero-click static {@code PendingIntent} classification across bound widget
     * control slots. Returns {@code true} when persisted effective foreground requirements changed.
     */
    synchronized boolean recordStaticSlotProbe(
            String brandId,
            String packageName,
            long officialVersionCode,
            ForegroundLaunchPolicy.ExecutionMode declaredMode,
            Set<CarAction> declaredControlActions,
            Map<CarAction, ForegroundLaunchPolicy.ClickTargetKind> probedSlots,
            boolean packageHasOnlyWidgetReceivers) {
        if (!isAutoLearnable(brandId, packageName, declaredMode)
                || probedSlots == null
                || probedSlots.isEmpty()) {
            return false;
        }
        String cleanBrand = brandId.trim();
        String cleanPkg = packageName.trim();
        BrandSnapshot previous = snapshot(cleanBrand, cleanPkg, officialVersionCode);
        boolean versionChanged = previous.officialVersionCode() > 0L
                && officialVersionCode > 0L
                && previous.officialVersionCode() != officialVersionCode;

        Set<CarAction> directActivityActions = EnumSet.noneOf(CarAction.class);
        int definitiveBackgroundCount = 0;
        int unknownCount = 0;
        for (Map.Entry<CarAction, ForegroundLaunchPolicy.ClickTargetKind> entry : probedSlots.entrySet()) {
            CarAction action = entry.getKey();
            ForegroundLaunchPolicy.ClickTargetKind kind = entry.getValue();
            if (action == null || kind == null) continue;
            if (kind == ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY) {
                directActivityActions.add(action);
            } else if (kind == ForegroundLaunchPolicy.ClickTargetKind.BACKGROUND_COMPONENT) {
                definitiveBackgroundCount++;
            } else {
                unknownCount++;
            }
        }

        if (directActivityActions.isEmpty()) {
            // If the official app upgraded and static probing definitively proves every probed slot
            // now dispatches to a background receiver, clear stale learned-Activity flags from the
            // older version while preserving any user-confirmed queued-broadcast relay.
            if (versionChanged
                    && definitiveBackgroundCount > 0
                    && unknownCount == 0
                    && (previous.learnedAllForeground() || !previous.learnedForegroundActions().isEmpty())
                    && !previous.confirmedQueuedBroadcastRelay()) {
                BrandSnapshot downgraded = BrandSnapshot.of(
                        cleanBrand,
                        cleanPkg,
                        officialVersionCode,
                        false,
                        Collections.emptySet(),
                        0,
                        false,
                        false,
                        LearnedSource.NONE);
                writeStored(downgraded);
                return true;
            }
            return false;
        }

        Set<CarAction> mergedActions = versionChanged
                ? EnumSet.copyOf(directActivityActions)
                : EnumSet.noneOf(CarAction.class);
        if (!versionChanged) {
            mergedActions.addAll(previous.learnedForegroundActions());
            mergedActions.addAll(directActivityActions);
        }

        boolean allProbedAreActivity = definitiveBackgroundCount == 0 && unknownCount == 0;
        boolean coversAllDeclared = declaredControlActions != null
                && !declaredControlActions.isEmpty()
                && mergedActions.containsAll(declaredControlActions);
        boolean learnAll = (!versionChanged && previous.learnedAllForeground())
                || allProbedAreActivity
                || coversAllDeclared
                || (packageHasOnlyWidgetReceivers && definitiveBackgroundCount == 0);

        LearnedSource nextSource = previous.source() == LearnedSource.QUEUED_BROADCAST_CONFIRMED
                ? LearnedSource.QUEUED_BROADCAST_CONFIRMED
                : LearnedSource.STATIC_PENDING_INTENT;
        long nextVer = officialVersionCode > 0L ? officialVersionCode : previous.officialVersionCode();
        BrandSnapshot updated = BrandSnapshot.of(
                cleanBrand,
                cleanPkg,
                nextVer,
                learnAll,
                mergedActions,
                0,
                false,
                previous.confirmedQueuedBroadcastRelay(),
                nextSource);
        if (sameEffectiveState(previous, updated)) {
            return false;
        }
        writeStored(updated);
        return true;
    }

    /**
     * Layer 2: Records an actual runtime widget click target intercepted by {@code WidgetClickContext}.
     * Returns {@code true} when persisted effective foreground requirements changed.
     */
    synchronized boolean recordObservedRuntimeClick(
            String brandId,
            String packageName,
            long officialVersionCode,
            ForegroundLaunchPolicy.ExecutionMode declaredMode,
            Set<CarAction> declaredControlActions,
            CarAction clickedAction,
            ForegroundLaunchPolicy.ClickTargetKind clickKind) {
        if (!isAutoLearnable(brandId, packageName, declaredMode) || clickKind == null) {
            return false;
        }
        String cleanBrand = brandId.trim();
        String cleanPkg = packageName.trim();
        BrandSnapshot previous = snapshot(cleanBrand, cleanPkg, officialVersionCode);
        long nextVer = officialVersionCode > 0L ? officialVersionCode : previous.officialVersionCode();

        if (clickKind != ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY) {
            return false;
        }

        Set<CarAction> mergedActions = EnumSet.noneOf(CarAction.class);
        boolean versionChanged = previous.officialVersionCode() > 0L
                && officialVersionCode > 0L
                && previous.officialVersionCode() != officialVersionCode;
        if (!versionChanged) {
            mergedActions.addAll(previous.learnedForegroundActions());
        }
        if (clickedAction != null) {
            mergedActions.add(clickedAction);
        }
        boolean coversAllDeclared = declaredControlActions != null
                && !declaredControlActions.isEmpty()
                && mergedActions.containsAll(declaredControlActions);
        boolean learnAll = (!versionChanged && previous.learnedAllForeground())
                || clickedAction == null
                || coversAllDeclared;

        BrandSnapshot updated = BrandSnapshot.of(
                cleanBrand,
                cleanPkg,
                nextVer,
                learnAll,
                mergedActions,
                0,
                false,
                previous.confirmedQueuedBroadcastRelay(),
                LearnedSource.RUNTIME_CLICK_ACTIVITY);
        if (sameEffectiveState(previous, updated)) {
            return false;
        }
        writeStored(updated);
        return true;
    }

    /**
     * Layer 3: Tracks post-click observation outcomes for healthy (installed &amp; non-force-stopped)
     * background-broadcast dispatches to detect queued-broadcast engines (e.g. Flutter/RN) and
     * auto-recover when an upgraded official app switches back to real background direct control.
     */
    synchronized boolean recordHealthyBackgroundControlOutcome(
            String brandId,
            String packageName,
            long officialVersionCode,
            ForegroundLaunchPolicy.ExecutionMode declaredMode,
            CarAction action,
            boolean zeroFrameTimedOut) {
        if (!isAutoLearnable(brandId, packageName, declaredMode)) {
            return false;
        }
        String cleanBrand = brandId.trim();
        String cleanPkg = packageName.trim();
        BrandSnapshot previous = snapshot(cleanBrand, cleanPkg, officialVersionCode);
        long nextVer = officialVersionCode > 0L ? officialVersionCode : previous.officialVersionCode();
        boolean versionChanged = previous.officialVersionCode() > 0L
                && officialVersionCode > 0L
                && previous.officialVersionCode() != officialVersionCode;

        if (!zeroFrameTimedOut) {
            // Healthy background broadcast produced real RemoteViews frame progress!
            boolean nextLearnAll = previous.learnedAllForeground();
            Set<CarAction> nextActions = EnumSet.noneOf(CarAction.class);
            nextActions.addAll(previous.learnedForegroundActions());
            LearnedSource nextSource = previous.source();
            if (versionChanged && !previous.confirmedQueuedBroadcastRelay()) {
                if (action == null) {
                    nextLearnAll = false;
                    nextActions.clear();
                } else {
                    nextLearnAll = false;
                    nextActions.remove(action);
                }
                if (!nextLearnAll && nextActions.isEmpty()) {
                    nextSource = LearnedSource.NONE;
                }
            }
            BrandSnapshot recovered = BrandSnapshot.of(
                    cleanBrand,
                    cleanPkg,
                    nextVer,
                    nextLearnAll,
                    nextActions,
                    0,
                    false,
                    previous.confirmedQueuedBroadcastRelay(),
                    nextSource);
            if (sameEffectiveState(previous, recovered)) {
                return false;
            }
            if (!recovered.requiresAnyForegroundJump() && !recovered.suspectQueuedBroadcast()) {
                backend.remove(storageKey(cleanBrand));
            } else {
                writeStored(recovered);
            }
            return true;
        }

        if (previous.requiresForegroundFor(action)) {
            return false;
        }
        int streak = Math.min(99, previous.consecutiveHealthyNoFrameBgTimeouts() + 1);
        boolean suspect = streak >= SUSPECT_QUEUED_BROADCAST_THRESHOLD;
        BrandSnapshot timedOut = BrandSnapshot.of(
                cleanBrand,
                cleanPkg,
                nextVer,
                previous.learnedAllForeground(),
                previous.learnedForegroundActions(),
                streak,
                suspect,
                previous.confirmedQueuedBroadcastRelay(),
                previous.source());
        if (sameEffectiveState(previous, timedOut)) {
            return false;
        }
        writeStored(timedOut);
        return true;
    }

    /**
     * Persists explicit confirmation that a queued-broadcast widget requires foreground app wake
     * relay after suspect background timeouts.
     */
    synchronized boolean confirmQueuedBroadcastForegroundRelay(
            String brandId,
            String packageName,
            long officialVersionCode) {
        if (brandId == null || brandId.trim().isEmpty() || packageName == null || packageName.trim().isEmpty()) {
            return false;
        }
        String cleanBrand = brandId.trim();
        String cleanPkg = packageName.trim();
        BrandSnapshot previous = snapshot(cleanBrand, cleanPkg, officialVersionCode);
        long nextVer = officialVersionCode > 0L ? officialVersionCode : previous.officialVersionCode();
        BrandSnapshot updated = BrandSnapshot.of(
                cleanBrand,
                cleanPkg,
                nextVer,
                previous.learnedAllForeground(),
                previous.learnedForegroundActions(),
                0,
                false,
                true,
                LearnedSource.QUEUED_BROADCAST_CONFIRMED);
        if (sameEffectiveState(previous, updated)) {
            return false;
        }
        writeStored(updated);
        return true;
    }

    synchronized void clearBrand(String brandId) {
        if (brandId == null || brandId.trim().isEmpty()) return;
        backend.remove(storageKey(brandId));
    }

    private static boolean isAutoLearnable(String brandId,
                                           String packageName,
                                           ForegroundLaunchPolicy.ExecutionMode declaredMode) {
        if (brandId == null || brandId.trim().isEmpty() || packageName == null || packageName.trim().isEmpty()) {
            return false;
        }
        ForegroundLaunchPolicy.ExecutionMode mode = declaredMode == null
                ? ForegroundLaunchPolicy.ExecutionMode.AUTO
                : declaredMode;
        return mode == ForegroundLaunchPolicy.ExecutionMode.AUTO;
    }

    private static boolean sameEffectiveState(BrandSnapshot a, BrandSnapshot b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        return a.officialVersionCode() == b.officialVersionCode()
                && a.learnedAllForeground() == b.learnedAllForeground()
                && a.learnedForegroundActions().equals(b.learnedForegroundActions())
                && a.consecutiveHealthyNoFrameBgTimeouts() == b.consecutiveHealthyNoFrameBgTimeouts()
                && a.suspectQueuedBroadcast() == b.suspectQueuedBroadcast()
                && a.confirmedQueuedBroadcastRelay() == b.confirmedQueuedBroadcastRelay()
                && a.source() == b.source()
                && a.packageName().equals(b.packageName());
    }

    private BrandSnapshot readStored(String cleanBrandId) {
        String raw = backend.getString(storageKey(cleanBrandId));
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            JSONObject obj = new JSONObject(raw);
            String pkg = obj.optString("pkg", "").trim();
            if (pkg.isEmpty()) return null;
            long ver = obj.optLong("ver", 0L);
            boolean allFg = obj.optBoolean("allFg", false);
            int streak = Math.max(0, obj.optInt("noFrameStreak", 0));
            boolean suspect = obj.optBoolean("suspectQueued", false);
            boolean confirmedRelay = obj.optBoolean("confirmedRelay", false);
            LearnedSource source = LearnedSource.fromNameOrNone(obj.optString("source", ""));
            Set<CarAction> actions = EnumSet.noneOf(CarAction.class);
            JSONArray arr = obj.optJSONArray("actions");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String id = arr.optString(i, "").trim();
                    CarAction act = CarAction.fromId(id);
                    if (act != null) {
                        actions.add(act);
                    }
                }
            }
            return BrandSnapshot.of(
                    cleanBrandId,
                    pkg,
                    ver,
                    allFg,
                    actions,
                    streak,
                    suspect,
                    confirmedRelay,
                    source);
        } catch (JSONException corrupted) {
            backend.remove(storageKey(cleanBrandId));
            return null;
        }
    }

    private void writeStored(BrandSnapshot snapshot) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("pkg", snapshot.packageName());
            obj.put("ver", snapshot.officialVersionCode());
            obj.put("allFg", snapshot.learnedAllForeground());
            obj.put("noFrameStreak", snapshot.consecutiveHealthyNoFrameBgTimeouts());
            obj.put("suspectQueued", snapshot.suspectQueuedBroadcast());
            obj.put("confirmedRelay", snapshot.confirmedQueuedBroadcastRelay());
            obj.put("source", snapshot.source().name());
            JSONArray arr = new JSONArray();
            for (CarAction act : snapshot.learnedForegroundActions()) {
                arr.put(act.id);
            }
            obj.put("actions", arr);
            backend.putString(storageKey(snapshot.brandId()), obj.toString());
        } catch (JSONException impossible) {
            // Standard scalar/string keys never fail JSON serialization.
        }
    }
}
