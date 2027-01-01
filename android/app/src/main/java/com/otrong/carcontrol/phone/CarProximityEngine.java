package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.phone.GalaxyKeyAcl.GattState;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Brand-agnostic proximity engine encapsulating dual-policy RSSI smoothing, dwell/cooldown
 * arbitration, lock readback, and geofenced profile selection.
 */
final class CarProximityEngine {
    static final int TRANSITION_LIMIT = 50;
    static final long ABSENT_CONFIRM_MS = 25_000L;
    static final long APPROACH_RANGING_BOOST_MS = 15_000L;
    private static final int APPROACH_TREND_RISE_DB = 3;
    private static final long SIGNAL_LOSS_MS = 20_000L;
    private static final long ABSENT_GAP_START_MS = 5_000L;
    private static final int OPTIMISTIC_NEAR_MIN_SAMPLES = 2;
    private static final long OPTIMISTIC_NEAR_DWELL_MS = 800L;
    private static final int OPTIMISTIC_HYSTERESIS_DB = 4;
    private static final long ABANDONED_WAKE_SILENCE_MS = 30_000L;
    static final int STATIONARY_LOCK_REARM_MARGIN_DB = 8;
    static final int STATIONARY_LOCK_REARM_CAP_DBM = -52;
    static final long PASSIVE_CLOSE_REVERIFY_COOLDOWN_MS = 300_000L;
    private static final long SUPPRESSED_LOCK_TRANSITION_THROTTLE_MS = 60_000L;

    record TransitionEntry(long timeMs, String fromState, String toState, String detail) {}
    private record FarEvidence(long atMs, GalaxyUnlockProfiles.Choice profile, boolean awaitingNewAddressSample) {
        boolean freshAt(long now, long maxAgeMs) { return now >= atMs && now - atMs <= maxAgeMs; }
    }

    private final GalaxyProximityPolicy.Tuning tuning;
    private final List<TransitionEntry> transitions = new ArrayList<>();
    private GalaxyProximityPolicy lockPolicy;
    private GalaxyProximityPolicy unlockPolicy;
    private long revision = -1;
    private long unlockSelectionRevision = -1;
    private long acceptAfterElapsedMs;
    private int lastRssi;
    private long lastSampleAtMs = -1;
    private GalaxyUnlockProfiles.Choice upcoming;
    private GalaxyUnlockProfiles.Choice lockProfile;
    private GalaxyProximityPolicy.Proposal observed;
    private enum UnlockPath { NONE, OFFICIAL_WAKE, REGULAR_UNLOCK, POCKET_UNLOCK }

    private String waitingReason = "";
    private boolean waitingForLockReadback;
    private String unlockEndReason = "";
    private GattState boundLink = GattState.UNKNOWN;
    private long boundSinceMs = -1L;
    // Scheduling hints only. None of these is evidence for a vehicle action.
    private long lastPriorityBandAt = -1L;
    private boolean crossedWeakBoundary;
    private boolean trackingPriorityExit;
    private KeyJourneyHistory.Session journey;

    void trackJourney(KeyJourneyHistory.Session session) { journey = session; }

    void recordGate(ProximityMonitorRuntime.GateOutcome state, boolean home, boolean washing) {
        if (journey != null) journey.environment(state, home, washing);
    }

    void recordDispatch(ControlDirection direction, String state) {
        if (journey != null) journey.dispatchResult(direction, state);
    }
    private UnlockPath unlockPath = UnlockPath.NONE;
    private boolean unlockPathReachedNear;
    private long wakeRearmAfterMs = -1L;
    // Starts at wake acceptance and advances on range samples or loss of the bound link.
    private long lastWakeActivityAtMs = -1L;
    private boolean departureFarRun;
    private FarEvidence addressChangeFar;
    private final LateConnectionApproach lateConnection = new LateConnectionApproach();
    private final ReconnectVisit reconnectVisit = new ReconnectVisit();
    private final PocketApproach pocketApproach = new PocketApproach();
    private GalaxyUnlockProfiles.Choice pocketPlan;
    private GalaxyUnlockProfiles.Choice pocketBroadcastFar;
    private boolean pocketSuppressed;
    private long pocketFarSince = -1;
    private long pocketRearmAfter = -1;
    private PocketDeparture pocketDeparture;
    private boolean pocketConfirmedUnlocked;
    private long rangingRevision;
    private boolean monitoringPaused;
    private long monitoringActiveSinceMs = -1L;
    private int recentApproachAnchorRssi = Integer.MIN_VALUE;
    private long approachRangingBoostUntilMs = -1L;
    private long lastOwnBroadcastAt = -1L;
    private long linkLostAt = -1L;
    private long absentStartedAtMs = -1L;
    private long lastPresentAtMs = -1L;
    private long confirmedAbsentSinceMs = 0L;
    private long lastOwnSignalAtMs = 0L;
    private long currentApproachStartedAtMs = 0L;
    private long currentApproachStartedWallMs = 0L;
    private boolean inferredLocked = false;
    private boolean unlockConsumedForVisit = false;
    private boolean stationaryLockSuppressed = false;
    private long lastConfirmedLockedAtMs = -1L;
    private long lastConfirmedLockedWallMs = 0L;
    private boolean passiveLockReverify = false;
    private boolean satisfiedLockLogLatched = false;
    private boolean lastSatisfiedLockLogDuplicate = false;
    private long lastSuppressedLockTransitionAtMs = -1L;
    private int optimisticNearSamples = 0;
    private long optimisticNearStartMs = 0L;
    private GalaxyProximityPolicy.Proposal optimisticProposal = null;
    private boolean optimisticWaitingForLock = false;
    private long retainedGapCount;
    private long expiredLockStateCount;
    private final Map<VehicleBeaconVerifier.Reason, Long> beaconReasonCounts =
            new EnumMap<>(VehicleBeaconVerifier.Reason.class);
    private VehicleBeaconVerifier.Reason lastBeaconReason;
    private boolean lastBeaconBound;
    private long lastBeaconLogAtMs = -1L;

    CarProximityEngine() {
        this(GalaxyProximityPolicy.Tuning.DEFAULT);
    }

    CarProximityEngine(GalaxyProximityPolicy.Tuning tuning) {
        this.tuning = tuning == null ? GalaxyProximityPolicy.Tuning.DEFAULT : tuning;
        this.lockPolicy = new GalaxyProximityPolicy(this.tuning);
        this.unlockPolicy = new GalaxyProximityPolicy(this.tuning.withFarDbm(unlockFarDbm()));
    }

    void syncSettings(long nextRevision, long nowElapsedMs) {
        if (revision == nextRevision) return;
        revision = nextRevision;
        acceptAfterElapsedMs = nowElapsedMs;
        clearConnectionApproaches();
        unlockEndReason = "";
        addressChangeFar = null;
        cancelPocketDeparture();
        clearStationaryLockSuppression();
        resetDistanceEvidence();
        recordTransition("ANY", "WAITING", "sync_revision=" + nextRevision);
    }

    void syncUnlockSelection(long nextRevision) {
        if (unlockSelectionRevision == nextRevision) return;
        clearPriorityRanging();
        unlockSelectionRevision = nextRevision;
        clearConnectionApproaches();
        unlockEndReason = "";
        unlockPolicy = new GalaxyProximityPolicy(tuning.withFarDbm(unlockFarDbm()));
        upcoming = null;
        addressChangeFar = null;
        clearPocketApproach();
        pocketBroadcastFar = null;
        pocketFarSince = -1;
    }

    long unlockSelectionRevision() { return unlockSelectionRevision; }

    void resetDistanceEvidence() {
        clearPriorityRanging();
        lateConnection.interruptConnection();
        reconnectVisit.interruptSamples();
        lockPolicy = new GalaxyProximityPolicy(tuning.withFarDbm(farDbm()));
        unlockPolicy = new GalaxyProximityPolicy(tuning.withFarDbm(unlockFarDbm()));
        lastSampleAtMs = -1;
        recentApproachAnchorRssi = Integer.MIN_VALUE;
        approachRangingBoostUntilMs = -1L;
        departureFarRun = false;
        resetPocketSamples();
    }

    void resetRanging(long nowElapsedMs) {
        reconnectVisit.clear();
        resetRangingWindow(nowElapsedMs);
    }

    /** Clears measurements and commands. A recorded departure still needs an actual link loss and new verification. */
    void resetRangingWindow(long nowElapsedMs) {
        lateConnection.clear();
        reconnectVisit.interruptConnection();
        unlockEndReason = "";
        acceptAfterElapsedMs = nowElapsedMs;
        resetDistanceEvidence();
        upcoming = null;
        addressChangeFar = null;
        observed = null;
        optimisticNearSamples = 0;
        optimisticNearStartMs = 0L;
        optimisticProposal = null;
        optimisticWaitingForLock = false;
        clearWaitState();
    }

    void resetRangingAfterDisconnect(long now) {
        FarEvidence confirmedFar = recentFarForAddressChange(now);
        resetRangingWindow(now);
        addressChangeFar = confirmedFar;
    }

    ReconnectVisit.AddressChange returnForAddressChange(String previous, String next, boolean verified) {
        return reconnectVisit.forAddressChange(previous, next, verified);
    }

    void restoreDisconnectedVisit(ReconnectVisit.AddressChange visit) {
        reconnectVisit.restore(visit, unlockSelectionRevision);
    }

    void cancelReconnectVisit() {
        reconnectVisit.clear();
        unlockPolicy.cancelReconnectedReturn();
    }

    void migrateReconnectAddress(String newAddress) {
        reconnectVisit.migrateAddress(newAddress);
    }

    private void clearConnectionApproaches() {
        lateConnection.clear();
        reconnectVisit.clear();
    }

    void clearPriorityRanging() {
        lastPriorityBandAt = -1L;
        crossedWeakBoundary = false;
        trackingPriorityExit = false;
    }

    void resetRangingForAddressChange(long nextRevision, long now) {
        resetRangingForAddressChange(nextRevision, now, null);
    }

    void resetRangingForAddressChange(long nextRevision, long now, String newAddress) {
        FarEvidence confirmedFar = recentFarForAddressChange(now);
        ReconnectVisit.AddressChange migratedVisit = (newAddress != null && !newAddress.isEmpty())
                ? reconnectVisit.snapshotForMigration(newAddress) : null;
        syncSettings(nextRevision, now);
        resetRanging(now);
        if (migratedVisit != null) {
            reconnectVisit.restore(migratedVisit, unlockSelectionRevision);
        }
        if (confirmedFar != null) {
            addressChangeFar = new FarEvidence(confirmedFar.atMs(), confirmedFar.profile(), true);
        }
    }

    void onMonitoringPaused(long nowElapsedMs) {
        monitoringPaused = true;
        absentStartedAtMs = -1L;
        lastOwnBroadcastAt = -1L;
        linkLostAt = -1L;
    }

    private void markMonitoringActive(long nowElapsedMs) {
        if (monitoringPaused) {
            monitoringPaused = false;
            monitoringActiveSinceMs = nowElapsedMs;
            absentStartedAtMs = -1L;
            lastPresentAtMs = Math.max(lastPresentAtMs, nowElapsedMs);
        }
    }

    void observeOwnBroadcast(long at) {
        markMonitoringActive(at);
        lastOwnBroadcastAt = Math.max(lastOwnBroadcastAt, at);
        lastOwnSignalAtMs = Math.max(lastOwnSignalAtMs, at);
    }

    /** A sleeping phone may not have ticked during a trip. Start the absence clocks
     * when monitoring resumes, without synthesizing a beacon, a link or a distance. */
    void resumeAfterCabin(long now) {
        clearPriorityRanging();
        clearStationaryLockSuppression();
        lastPresentAtMs = now;
        absentStartedAtMs = -1L;
        if (boundLink == GattState.ABSENT) linkLostAt = now;
    }

    void onInCabinAudioDisconnected(long nowElapsedMs) {
        clearPriorityRanging();
        clearStationaryLockSuppression();
        lockPolicy.rearmNearFromInCabinAudio(nowElapsedMs);
        departureFarRun = false;
        cancelPocketDeparture();
        if (observed != null && observed.direction() == ControlDirection.LOCK) {
            observed = null;
            clearWaitState();
        }
        approachRangingBoostUntilMs = nowElapsedMs + GenericKeyCarAudioMonitor.POST_DISCONNECT_BURST_MS;
    }

    void onSignalTick(long nowMs, boolean linkConnected, long lastOwnBeaconAtMs) {
        onSignalTick(nowMs, linkConnected, lastOwnBeaconAtMs, System.currentTimeMillis(), true);
    }

    void onSignalTick(long nowMs, boolean linkConnected, long lastOwnBeaconAtMs, long wallNowMs) {
        onSignalTick(nowMs, linkConnected, lastOwnBeaconAtMs, wallNowMs, true);
    }

    /** Tracks persistent 25s away-from-vehicle proof during active Bluetooth monitoring (never during active pause or BT-off). */
    void onSignalTick(long nowMs, boolean linkConnected, long lastOwnBeaconAtMs, long wallNowMs, boolean activelyMonitoring) {
        if (!activelyMonitoring) {
            onMonitoringPaused(nowMs);
            return;
        }
        markMonitoringActive(nowMs);
        long latestSignal = Math.max(lastOwnSignalAtMs, lastOwnBeaconAtMs);
        boolean currentlyAbsent = !linkConnected
                && (latestSignal <= 0L || (nowMs >= latestSignal && nowMs - latestSignal >= ABSENT_GAP_START_MS));
        if (currentlyAbsent) {
            currentApproachStartedAtMs = 0L;
            currentApproachStartedWallMs = 0L;
            if (absentStartedAtMs < 0L) {
                long candidate = nowMs;
                if (lastPresentAtMs >= 0L) {
                    long gapStart = latestSignal > 0L ? latestSignal + ABSENT_GAP_START_MS : lastPresentAtMs;
                    candidate = Math.min(nowMs, Math.max(lastPresentAtMs, gapStart));
                }
                absentStartedAtMs = candidate;
            }
            if (confirmedAbsentSinceMs == 0L && nowMs >= absentStartedAtMs
                    && (nowMs - absentStartedAtMs) >= ABSENT_CONFIRM_MS) {
                confirmedAbsentSinceMs = nowMs;
                inferredLocked = true;
                unlockConsumedForVisit = false;
                clearStationaryLockSuppression();
                clearPocketSuppression();
                recordTransition("ABSENT", "CONFIRMED", "absent_25s_armed");
            }
        } else {
            absentStartedAtMs = -1L;
            lastPresentAtMs = nowMs;
            if (currentApproachStartedAtMs == 0L) {
                currentApproachStartedAtMs = nowMs;
                currentApproachStartedWallMs = wallNowMs;
            }
        }
    }

    boolean isInferredLocked() {
        return inferredLocked;
    }

    boolean currentlyAbsentForVisit(long now) {
        // confirmedAbsentSinceMs can stay armed through re-entry. Only use the ongoing absence.
        return absentStartedAtMs >= 0L && now - absentStartedAtMs >= ABSENT_CONFIRM_MS;
    }

    long confirmedAbsentSinceMs() {
        return confirmedAbsentSinceMs;
    }

    boolean unlockConsumedForVisit() {
        return unlockConsumedForVisit;
    }

    long currentApproachStartedAtMs() {
        return currentApproachStartedAtMs;
    }

    long currentApproachStartedWallMs() {
        return currentApproachStartedWallMs;
    }

    static int closeContactLockRearmDbm(int lockNearDbm) {
        return Math.min(STATIONARY_LOCK_REARM_CAP_DBM, lockNearDbm + STATIONARY_LOCK_REARM_MARGIN_DB);
    }

    boolean isStationaryLockSuppressed() {
        return stationaryLockSuppressed;
    }

    boolean isPassiveLockReverify() {
        return passiveLockReverify;
    }

    long lastConfirmedLockedWallMs() {
        return lastConfirmedLockedWallMs;
    }

    boolean consumeDuplicateSatisfiedLockLog() {
        boolean duplicate = lastSatisfiedLockLogDuplicate;
        lastSatisfiedLockLogDuplicate = false;
        return duplicate;
    }

    void clearStationaryLockSuppression() {
        stationaryLockSuppressed = false;
        lastConfirmedLockedAtMs = -1L;
        lastConfirmedLockedWallMs = 0L;
        passiveLockReverify = false;
        satisfiedLockLogLatched = false;
        lastSatisfiedLockLogDuplicate = false;
        lastSuppressedLockTransitionAtMs = -1L;
    }

    void onConfirmedWidgetAlreadyLocked(long nowElapsedMs) {
        if (hasUnlockActivityThisVisit()) return;
        inferredLocked = true;
        stationaryLockSuppressed = true;
        lastConfirmedLockedAtMs = nowElapsedMs;
        lastConfirmedLockedWallMs = System.currentTimeMillis();
        passiveLockReverify = false;
        recordTransition("ENGINE", "ALREADY_LOCKED", "inferredLocked=true, post_refresh_settled");
    }

    private void suppressRedundantLockProposal(long nowElapsedMs) {
        lockPolicy.consume();
        if (lastSuppressedLockTransitionAtMs < 0L
                || nowElapsedMs < lastSuppressedLockTransitionAtMs
                || nowElapsedMs - lastSuppressedLockTransitionAtMs >= SUPPRESSED_LOCK_TRANSITION_THROTTLE_MS) {
            lastSuppressedLockTransitionAtMs = nowElapsedMs;
            recordTransition("PROPOSAL:LOCK", "SUPPRESSED_ALREADY_LOCKED",
                    "rssi=" + lastRssi + ", keep_approach_armed");
        }
    }

    void onLocalLockTriggered() {
        onLocalLockTriggered(lastSampleAtMs >= 0L ? lastSampleAtMs : 0L);
    }

    void onLocalLockTriggered(long nowElapsedMs) {
        clearPriorityRanging();
        confirmedAbsentSinceMs = 0L;
        absentStartedAtMs = -1L;
        inferredLocked = true;
        unlockConsumedForVisit = true;
        stationaryLockSuppressed = true;
        lastConfirmedLockedAtMs = nowElapsedMs;
        lastConfirmedLockedWallMs = System.currentTimeMillis();
        passiveLockReverify = false;
        satisfiedLockLogLatched = true;
        lastSatisfiedLockLogDuplicate = false;
        recentApproachAnchorRssi = Integer.MIN_VALUE;
        approachRangingBoostUntilMs = -1L;
        optimisticNearSamples = 0;
        optimisticNearStartMs = 0L;
        optimisticProposal = null;
        optimisticWaitingForLock = false;
        recordTransition("ENGINE", "LOCAL_LOCK", "inferredLocked=true, visit_latched");
    }

    void onLocalLockFailed() {
        inferredLocked = false;
        clearStationaryLockSuppression();
        recordTransition("ENGINE", "LOCAL_LOCK_FAILED", "inferredLocked=false, official_failure_rollback");
    }

    void onLocalUnlockFailed() {
        inferredLocked = true;
        recordTransition("ENGINE", "LOCAL_UNLOCK_FAILED", "inferredLocked=true, official_failure_rollback");
    }

    void onUnlockCompleted() {
        confirmedAbsentSinceMs = 0L;
        absentStartedAtMs = -1L;
        inferredLocked = false;
        unlockConsumedForVisit = true;
        clearStationaryLockSuppression();
        recentApproachAnchorRssi = Integer.MIN_VALUE;
        approachRangingBoostUntilMs = -1L;
        optimisticNearSamples = 0;
        optimisticNearStartMs = 0L;
        optimisticProposal = null;
        optimisticWaitingForLock = false;
    }

    void onFreshUnlockedObserved() {
        inferredLocked = false;
        clearStationaryLockSuppression();
    }

    void restoreAbsenceFrom(CarProximityEngine previous) {
        if (previous == null) return;
        absentStartedAtMs = previous.absentStartedAtMs;
        lastPresentAtMs = Math.max(lastPresentAtMs, previous.lastPresentAtMs);
        confirmedAbsentSinceMs = previous.confirmedAbsentSinceMs;
        inferredLocked = previous.inferredLocked;
        unlockConsumedForVisit = previous.unlockConsumedForVisit;
        stationaryLockSuppressed = previous.stationaryLockSuppressed;
        lastConfirmedLockedAtMs = previous.lastConfirmedLockedAtMs;
        lastConfirmedLockedWallMs = previous.lastConfirmedLockedWallMs;
        passiveLockReverify = previous.passiveLockReverify;
        satisfiedLockLogLatched = previous.satisfiedLockLogLatched;
        lastOwnSignalAtMs = Math.max(lastOwnSignalAtMs, previous.lastOwnSignalAtMs);
        pocketSuppressed = previous.pocketSuppressed;
        pocketRearmAfter = previous.pocketRearmAfter;
        monitoringPaused = previous.monitoringPaused;
        monitoringActiveSinceMs = previous.monitoringActiveSinceMs;
    }

    boolean evaluateOptimisticReturnUnlock(long nowMs, int smoothedRssi, int unlockDbm) {
        return evaluateOptimisticReturnUnlock(nowMs, smoothedRssi, unlockDbm, false);
    }

    boolean evaluateOptimisticReturnUnlock(long nowMs, int smoothedRssi, int unlockDbm, boolean chargingBlocked) {
        if (confirmedAbsentSinceMs == 0L || unlockConsumedForVisit || chargingBlocked
                || reconnectVisit.offline() != null || optimisticProposal != null) {
            if (chargingBlocked || confirmedAbsentSinceMs == 0L || unlockConsumedForVisit) {
                optimisticNearSamples = 0;
                optimisticNearStartMs = 0L;
            }
            return false;
        }
        if (smoothedRssi >= unlockDbm) {
            if (optimisticNearSamples == 0) optimisticNearStartMs = nowMs;
            optimisticNearSamples++;
            if (optimisticNearSamples >= OPTIMISTIC_NEAR_MIN_SAMPLES
                    && nowMs >= optimisticNearStartMs
                    && (nowMs - optimisticNearStartMs) >= OPTIMISTIC_NEAR_DWELL_MS) {
                confirmedAbsentSinceMs = 0L;
                absentStartedAtMs = -1L;
                unlockConsumedForVisit = true;
                optimisticNearSamples = 0;
                optimisticNearStartMs = 0L;
                optimisticProposal = new GalaxyProximityPolicy.Proposal(
                        ControlDirection.UNLOCK, nowMs, GalaxyProximityPolicy.ProposalSource.OPTIMISTIC_RETURN);
                optimisticWaitingForLock = false;
                recordTransition("ABSENT_RETURN", "UNLOCK:OPTIMISTIC_NEAR",
                        "rssi=" + smoothedRssi + ", dbm=" + unlockDbm);
                return true;
            }
        } else if (smoothedRssi < unlockDbm - OPTIMISTIC_HYSTERESIS_DB) {
            optimisticNearSamples = 0;
            optimisticNearStartMs = 0L;
        }
        return false;
    }

    boolean resetAfterSignalLoss(long now, BooleanSupplier stillConnected) {
        return resetAfterSignalLoss(now, true, stillConnected);
    }

    boolean resetAfterSignalLoss(long now, boolean activelyMonitoring, BooleanSupplier stillConnected) {
        if (!activelyMonitoring) {
            onMonitoringPaused(now);
            return false;
        }
        markMonitoringActive(now);
        long lastSeen = Math.max(lastOwnBroadcastAt, linkLostAt);
        long effectiveStart = monitoringActiveSinceMs > 0L ? Math.max(lastSeen, monitoringActiveSinceMs) : lastSeen;
        if (boundLink != GattState.ABSENT || lastSeen < 0L || now < effectiveStart
                || now - effectiveStart < SIGNAL_LOSS_MS
                || stillConnected.getAsBoolean()) return false;
        lastOwnBroadcastAt = -1L;
        linkLostAt = -1L;
        resetRangingWindow(now);
        clearUnlockPath();
        cancelPocketDeparture();
        clearStationaryLockSuppression();
        clearPocketSuppression();
        recordTransition("LINK_ABSENT", "UNKNOWN", "signal_lost_20s");
        return true;
    }

    void suspendAutomation(long now) {
        resetRanging(now);
        clearUnlockPath();
        cancelPocketDeparture();
        boundLink = GattState.UNKNOWN;
        onMonitoringPaused(now);
    }

    void recordChargingSuppression(ChargingGate.Plug plug, long count) {
        recordTransition("AUTOMATION", "SUPPRESSED_BY_CHARGING", "plug=" + plug + ", count=" + count);
    }

    void recordNetworkSuppression(String ssid, long count) {
        String label = ssid == null || ssid.isBlank() ? "unknown" : ssid;
        recordTransition("AUTOMATION", "SUPPRESSED_BY_NETWORK", "ssid=" + label + ", count=" + count);
    }

    void recordExpiredLockState() {
        recordTransition("PROPOSAL:UNLOCK", "STALE_LOCK_REJECTED", "cached_lock_age_outside_90s, count=" + ++expiredLockStateCount);
    }

    /** Records throttled, sanitized beacon filter verdicts for diagnostics without flooding transitions. */
    boolean recordBeaconDecision(VehicleBeaconVerifier.Evaluation evaluation, boolean bound,
                                 int rssi, long nowElapsedMs) {
        if (evaluation == null || evaluation.reason() == VehicleBeaconVerifier.Reason.CACHED) return false;
        var reason = evaluation.reason();
        long count = beaconReasonCounts.getOrDefault(reason, 0L) + 1L;
        beaconReasonCounts.put(reason, count);
        boolean changed = reason != lastBeaconReason || bound != lastBeaconBound;
        boolean priorityEvent = reason == VehicleBeaconVerifier.Reason.REJECT_OTHER_VEHICLE
                || reason == VehicleBeaconVerifier.Reason.HINT_GENERIC_NAME
                || (!bound && evaluation.verdict() == VehicleBeaconVerifier.Verdict.MATCHED);
        boolean minGapElapsed = lastBeaconLogAtMs < 0L || nowElapsedMs < lastBeaconLogAtMs
                || nowElapsedMs - lastBeaconLogAtMs >= (priorityEvent ? 5_000L : 30_000L);
        if (!changed && !minGapElapsed) return false;
        if (changed && !priorityEvent && lastBeaconLogAtMs >= 0L
                && nowElapsedMs >= lastBeaconLogAtMs && nowElapsedMs - lastBeaconLogAtMs < 5_000L) {
            return false;
        }
        lastBeaconReason = reason;
        lastBeaconBound = bound;
        lastBeaconLogAtMs = nowElapsedMs;
        recordTransition("BEACON:" + (bound ? "BOUND" : "UNBOUND"), reason.name(),
                "verdict=" + evaluation.verdict().name() + ", rssi=" + rssi + ", count=" + count);
        return true;
    }

    private FarEvidence recentFarForAddressChange(long now) {
        FarEvidence far = addressChangeFar;
        return far != null && !far.awaitingNewAddressSample() && !unlockPathChosenThisApproach()
                && far.freshAt(now, tuning.requestAgeMs()) ? far : null;
    }

    void changeSampleSource() {
        lateConnection.interruptConnection();
        reconnectVisit.interruptSamples();
        lockPolicy.changeSampleSource();
        unlockPolicy.changeSampleSource();
        departureFarRun = false;
        resetPocketSamples();
    }

    boolean sampleFresh(long now) {
        return lastSampleAtMs >= 0 && now >= lastSampleAtMs && now - lastSampleAtMs <= tuning.sampleAgeMs();
    }

    int lastRssi() { return lastRssi; }

    int smoothedRssi(ControlDirection direction) {
        int smoothed = activePolicy(direction).smoothedRssi();
        return smoothed == Integer.MIN_VALUE ? lastRssi : smoothed;
    }

    int farDbm() { return lockProfile == null ? tuning.farDbm() : lockProfile.dbm(); }

    int unlockFarDbm() { return Math.max(tuning.farDbm(), farDbm()); }

    GalaxyUnlockProfiles.Choice lockProfile() { return lockProfile; }

    void selectLockProfile(GalaxyUnlockProfiles.Choice choice) {
        if (Objects.equals(lockProfile, choice)) return;
        clearPriorityRanging();
        clearStationaryLockSuppression();
        int prevUnlockFarDbm = unlockFarDbm();
        lockProfile = choice;
        lockPolicy = new GalaxyProximityPolicy(tuning.withFarDbm(farDbm()));
        if (unlockFarDbm() != prevUnlockFarDbm) {
            unlockPolicy = new GalaxyProximityPolicy(tuning.withFarDbm(unlockFarDbm()));
        }
        departureFarRun = false;
        clearPocketApproach();
        cancelPocketDeparture();
    }

    void markUnlocked() {
        clearConnectionApproaches();
        // Only the automatic lock paired with this accelerated return needs
        // a handoff. Manual operations and ordinary visits keep their clock.
        trackingPriorityExit = lockProfile != null && lockPolicy.visit() == GalaxyProximityPolicy.Visit.NEAR
                && lastPriorityBandAt >= 0 && lastSampleAtMs >= lastPriorityBandAt
                && lastSampleAtMs - lastPriorityBandAt <= APPROACH_RANGING_BOOST_MS;
        lastPriorityBandAt = -1L;
        unlockEndReason = "";
        unlockPolicy.markUnlocked();
        unlockPath = UnlockPath.REGULAR_UNLOCK;
        unlockPathReachedNear = true;
        clearPocketApproach();
        pocketBroadcastFar = null;
        pocketFarSince = -1;
        cancelPocketDeparture();
        onUnlockCompleted();
    }

    void markOfficialWakeChosen(long nowElapsedMs) {
        reconnectVisit.clear();
        clearPocketApproach();
        clearStationaryLockSuppression();
        unlockPath = UnlockPath.OFFICIAL_WAKE;
        unlockPathReachedNear = sampleFresh(nowElapsedMs) && unlockPolicy.visit() == GalaxyProximityPolicy.Visit.NEAR;
        wakeRearmAfterMs = -1L;
        lastWakeActivityAtMs = nowElapsedMs;
        recordTransition("WAKE", "CHOSEN", "official_wake_accepted");
    }

    private void clearUnlockPath() {
        unlockPath = UnlockPath.NONE;
        unlockPathReachedNear = false;
        wakeRearmAfterMs = -1L;
        lastWakeActivityAtMs = -1L;
    }

    boolean officialWakeChosen() {
        return unlockPath == UnlockPath.OFFICIAL_WAKE;
    }

    boolean blocksUnlockProposal(GalaxyProximityPolicy.Proposal proposal) {
        return unlockPathChosenThisApproach()
                && !(proposal.source() == GalaxyProximityPolicy.ProposalSource.LATE_CONNECTION && officialWakeChosen());
    }

    boolean unlockDispatchedThisApproach() {
        return unlockPath == UnlockPath.REGULAR_UNLOCK || unlockPath == UnlockPath.POCKET_UNLOCK;
    }

    boolean unlockPathChosenThisApproach() {
        return unlockPath != UnlockPath.NONE;
    }

    boolean shouldPreRefreshForUnlock(long nowElapsedMs) {
        return approachingForUnlock(nowElapsedMs, true);
    }

    private boolean approachingForUnlock(long nowElapsedMs, boolean includeWeak) {
        if (unlockPathChosenThisApproach() || unlockConsumedForVisit || upcoming == null) return false;
        if (reconnectVisit.isRechecking() || lateConnection.isConfirming()) return true;
        boolean notStayingFar = sampleFresh(nowElapsedMs) && lastRssi > unlockPolicy.farThreshold(upcoming);
        if (notStayingFar && (confirmedAbsentSinceMs > 0L
                || reconnectVisit.offline() != null
                || lateConnection.hasArmedReturn(includeWeak))) {
            return true;
        }
        return pocketApproach.isApproaching(nowElapsedMs) || unlockPolicy.approachingNear(nowElapsedMs);
    }

    boolean hasUnlockApproachTrend(long nowElapsedMs) {
        if (unlockPathChosenThisApproach() || unlockConsumedForVisit || pocketSuppressed || upcoming == null) {
            return false;
        }
        if (approachRangingBoostUntilMs > nowElapsedMs && sampleFresh(nowElapsedMs)) {
            return true;
        }
        // Keep the original pacing for a visit already tracking departure. A weak
        // seed alone may renew indefinitely, but is still valid for widget prefetch.
        return approachingForUnlock(nowElapsedMs, lockPolicy.visit() == GalaxyProximityPolicy.Visit.NEAR);
    }

    private boolean awaitingReturn(long now) {
        return upcoming != null && !unlockPathChosenThisApproach() && !unlockConsumedForVisit
                && !pocketSuppressed && sampleFresh(now) && lastRssi > unlockPolicy.farThreshold(upcoming);
    }

    boolean hasWeakReturnEvidence(long now) {
        return awaitingReturn(now) && lateConnection.hasRecentWeakSignal(now, tuning);
    }

    private boolean inReturnBand(long now) {
        return boundLink == GattState.PRESENT && awaitingReturn(now) && lastRssi < upcoming.dbm()
                && lockPolicy.visit() != GalaxyProximityPolicy.Visit.NEAR;
    }

    boolean guardWeakReturn(long now) {
        return hasWeakReturnEvidence(now) || (GalaxyKeyPowerSavePolicy.bridgeFreshConnection(boundSinceMs, now)
                && inReturnBand(now));
    }

    boolean trackingPriorityExit() { return trackingPriorityExit; }

    boolean shouldRecheckRanging(long now, boolean priorityRead) {
        return hasUnlockApproachTrend(now)
                || (priorityRead && crossedWeakBoundary && sampleFresh(now) && !pocketSuppressed);
    }

    // A supplemental read must not remove the next regular read when RSSI
    // crosses either edge of the weak band. A steady far signal cannot renew it.
    long lockedReturnIntervalMs(long now) {
        if (boundLink != GattState.PRESENT || pocketSuppressed || !sampleFresh(now)) return 0L;
        if (trackingPriorityExit) {
            // Catch the first falling edge. Never accelerate the far confirmation:
            // a few seconds of body shielding must not be mistaken for leaving.
            return GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS;
        }
        if (upcoming == null || unlockConsumedForVisit || unlockPathChosenThisApproach()
                || lockPolicy.visit() == GalaxyProximityPolicy.Visit.NEAR || lastRssi >= upcoming.dbm()) return 0L;
        boolean inBand = lastRssi > unlockPolicy.farThreshold(upcoming);
        // With both directions armed, missing a short weak dip can also hide
        // the near visit required for a subsequent independent departure lock.
        boolean weak = lastRssi <= upcoming.dbm() - GalaxyUnlockProfiles.MIN_DISTANCE_GAP_DBM
                && lateConnection.hasRecentWeakSignal(now, tuning);
        if (inBand && (lockProfile != null || weak)) {
            lastPriorityBandAt = lastSampleAtMs;
        }
        // Cover one slow poll and the fast tick which evaluates the sample.
        long holdMs = GalaxyKeyPowerSavePolicy.DRIVING_CONNECTED_RSSI_INTERVAL_MS
                + GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS;
        if (lastPriorityBandAt >= 0 && now >= lastPriorityBandAt && now - lastPriorityBandAt <= holdMs) {
            return GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS;
        }
        return inBand ? GalaxyKeyPowerSavePolicy.GUARDED_CONNECTED_RSSI_INTERVAL_MS : 0L;
    }

    void recordStaleUnlockFallback(GalaxyProximityPolicy.Proposal proposal) {
        if (proposal != null && proposal.direction() == ControlDirection.UNLOCK) {
            recordTransition("PROPOSAL:UNLOCK", "STALE_FALLBACK", "刷新超时，按刷新前已锁状态执行");
        }
    }

    void beginDepartureFarRun() {
        departureFarRun = lockPolicy.signalBand() == GalaxyProximityPolicy.Band.FAR;
    }

    boolean inDepartureFarRun() {
        return departureFarRun;
    }

    void clearDepartureFarRun() {
        departureFarRun = false;
    }

    boolean unlockedThisVisit() {
        return unlockPolicy.unlockedThisVisit();
    }

    boolean hasUnlockActivityThisVisit() {
        return unlockPathChosenThisApproach() || unlockedThisVisit() || unlockConsumedForVisit;
    }

    /**
     * Records an automatic RSSI-departure LOCK outcome.
     *
     * <p>Latches the visit and suppresses pocket/late-connection unlock when a lock command was
     * actually dispatched, an unlock/wake occurred during this visit, or an in-cabin car-audio
     * departure was pending. When the official card merely reports {@code satisfied} ("卡片当前已锁")
     * during an approach where no unlock or cabin visit ever occurred, marks {@code inferredLocked}
     * without latching {@code unlockConsumedForVisit} or {@code pocketSuppressed}.
     */
    boolean recordAutoLockOutcome(boolean delivered, boolean carAudioDeparturePending, long nowElapsedMs) {
        boolean wasSatisfiedLatched = satisfiedLockLogLatched;
        if (delivered || carAudioDeparturePending || hasUnlockActivityThisVisit()) {
            suppressPocketVisit(nowElapsedMs);
            onLocalLockTriggered(nowElapsedMs);
            lastSatisfiedLockLogDuplicate = !delivered && wasSatisfiedLatched;
            return true;
        }
        inferredLocked = true;
        stationaryLockSuppressed = true;
        lastConfirmedLockedAtMs = nowElapsedMs;
        lastConfirmedLockedWallMs = System.currentTimeMillis();
        passiveLockReverify = false;
        satisfiedLockLogLatched = true;
        lastSatisfiedLockLogDuplicate = wasSatisfiedLatched;
        recordTransition("ENGINE", "ALREADY_LOCKED", "inferredLocked=true, keep_approach_armed");
        return false;
    }

    boolean tryRelockRecovery(boolean confirmedLocked, long lockObservedWallMs, long unlockDispatchedWallMs,
                              long wallNow, long nowElapsedMs) {
        if (unlockPolicy.tryRelockRecovery(confirmedLocked, lockObservedWallMs, unlockDispatchedWallMs,
                wallNow, nowElapsedMs)) {
            recordTransition("UNLOCK:NEAR", "UNLOCK:WAITING", "relock_recovery");
            return true;
        }
        return false;
    }

    void setAclConnected(boolean connected, long at) {
        // A connection event timestamps the end of the wait, even before the next range sample.
        if (connected) {
            lastOwnSignalAtMs = Math.max(lastOwnSignalAtMs, at);
            observeWakeSilence(at);
        }
        observeBoundLink(connected ? GattState.PRESENT : GattState.ABSENT, at);
    }

    void observeBoundLink(GattState state, long at) {
        if (state == GattState.UNKNOWN) return;
        if (state == GattState.PRESENT) reconnectVisit.connected(at);
        if (state == GattState.ABSENT) {
            if (boundLink == GattState.PRESENT && officialWakeChosen()) {
                // Radio silence while the link was up does not count towards an abandoned wake.
                lastWakeActivityAtMs = Math.max(lastWakeActivityAtMs, at);
            } else {
                observeWakeSilence(at);
            }
        }
        if (state != boundLink) {
            clearPriorityRanging();
            if (state == GattState.ABSENT) {
                linkLostAt = at;
                clearPocketApproach();
                stopWaitingForOfficialLock();
                unlockPolicy.cancelReconnectedReturn();
                if (boundLink == GattState.PRESENT) {
                    reconnectVisit.disconnected();
                    if (reconnectVisit.offline() != null) {
                        recordTransition("UNLOCK:AWAY", "UNLOCK:DISCONNECTED", "已确认离开，等待本车重连");
                    }
                }
            }
            recordTransition("LINK_" + boundLink, "LINK_" + state, "bound_link_changed");
            if (journey != null) journey.link(state == GattState.PRESENT);
            boundSinceMs = state == GattState.PRESENT ? at : -1L;
            boundLink = state;
        }
    }

    long revision() {
        return revision;
    }

    GalaxyUnlockProfiles.Choice upcoming() {
        return upcoming;
    }

    void armUnlockFromConfirmedFar(GalaxyUnlockProfiles.Choice profile) {
        upcoming = profile;
        unlockPolicy.armFromConfirmedFar(profile);
    }

    void selectUnlockProfile(Supplier<GalaxyUnlockProfiles.Choice> chooser) {
        GalaxyUnlockProfiles.Choice next = chooser.get();
        if (!Objects.equals(upcoming, next)) lastPriorityBandAt = -1L;
        boolean allowMigration = tuning.resolveFallbackProfile();
        lateConnection.selectPlan(next, allowMigration);
        reconnectVisit.selectPlan(next, allowMigration);
        boolean fallbackResolved = allowMigration && upcoming != null && next != null
                && upcoming.fallback() && !next.fallback();
        if (!Objects.equals(next, upcoming)) {
            if (fallbackResolved) {
                unlockPolicy.migrateFallbackSensitivity(next);
            } else {
                clearPocketApproach();
                unlockPolicy.stopWaitingForLock();
            }
        }
        if (next == null && upcoming != null) unlockPolicy = new GalaxyProximityPolicy(tuning.withFarDbm(unlockFarDbm()));
        if (addressChangeFar != null && !addressChangeFar.profile().equals(next)) {
            if (fallbackResolved && addressChangeFar.profile().equals(upcoming)) {
                addressChangeFar = new FarEvidence(addressChangeFar.atMs(), next,
                        addressChangeFar.awaitingNewAddressSample());
            } else {
                addressChangeFar = null;
            }
        }
        upcoming = next;
    }

    boolean acceptsSample(CarTransport.Sample sample) {
        long at = sample.atElapsedMs();
        long now = sample.nowElapsedMs();
        return at >= acceptAfterElapsedMs && at <= now && at > lastSampleAtMs
                && now - at <= tuning.sampleAgeMs() && sample.rssi() > -127 && sample.rssi() < 0;
    }

    boolean recordSample(CarTransport.Sample sample, boolean lockEnabled, boolean unlockEnabled,
                         Supplier<GalaxyUnlockProfiles.Choice> profileChooser) {
        return recordSample(sample, lockEnabled, unlockEnabled, false, profileChooser);
    }

    boolean recordSample(CarTransport.Sample sample, boolean lockEnabled, boolean unlockEnabled,
                         boolean allowApproachFallback, Supplier<GalaxyUnlockProfiles.Choice> profileChooser) {
        return recordSample(sample, lockEnabled, unlockEnabled, allowApproachFallback, false, profileChooser);
    }

    boolean recordSample(CarTransport.Sample sample, boolean lockEnabled, boolean unlockEnabled,
                         boolean allowApproachFallback, boolean chargingBlocked,
                         Supplier<GalaxyUnlockProfiles.Choice> profileChooser) {
        if (!acceptsSample(sample)) return false;
        crossedWeakBoundary = false;
        long at = sample.atElapsedMs();
        long now = sample.nowElapsedMs();
        markMonitoringActive(now);
        lastOwnSignalAtMs = Math.max(lastOwnSignalAtMs, at);
        absentStartedAtMs = -1L;
        lastPresentAtMs = now;
        if (currentApproachStartedAtMs == 0L) {
            currentApproachStartedAtMs = now;
            currentApproachStartedWallMs = System.currentTimeMillis();
        }
        if (lastSampleAtMs >= 0 && at - lastSampleAtMs > tuning.sampleAgeMs()) {
            clearPriorityRanging();
            departureFarRun = false;
            if (pocketApproach.qualifiedAt(now, tuning.requestAgeMs()) >= 0L) unlockPolicy.stopWaitingForLock();
            pocketApproach.suspend();
            unlockPolicy.clearPocketResume();
            resetPocketSampleWindow();
        }
        if (unlockEnabled) {
            restoreFarAfterAddressChange(now, profileChooser);
        } else {
            addressChangeFar = null;
            reconnectVisit.clear();
            unlockPolicy.clearApproach();
            clearPocketApproach();
        }
        GalaxyProximityPolicy.Visit prevLockVisit = lockPolicy.visit();
        GalaxyProximityPolicy.Visit prevUnlockVisit = unlockPolicy.visit();
        int rssi = sample.rssi();
        long retainedBefore = lockPolicy.retainedGaps() + unlockPolicy.retainedGaps();
        if (lockEnabled) {
            lockPolicy.receive(rssi, at, now);
            if (stationaryLockSuppressed) {
                int closeRearmDbm = closeContactLockRearmDbm(lockPolicy.sensitivity().dbm());
                boolean cooldownElapsed = lastConfirmedLockedAtMs <= 0L
                        || (at >= lastConfirmedLockedAtMs
                                && at - lastConfirmedLockedAtMs >= PASSIVE_CLOSE_REVERIFY_COOLDOWN_MS);
                if (cooldownElapsed
                        && lockPolicy.visit() == GalaxyProximityPolicy.Visit.NEAR
                        && rssi >= closeRearmDbm
                        && lockPolicy.smoothedRssi() >= closeRearmDbm
                        && lockPolicy.medianRssi() >= closeRearmDbm) {
                    stationaryLockSuppressed = false;
                    passiveLockReverify = true;
                    recordTransition("ENGINE", "PASSIVE_LOCK_REARM",
                            "rssi=" + rssi + ", dbm=" + closeRearmDbm);
                } else {
                    GalaxyProximityPolicy.Proposal suppressedLock = lockPolicy.pending(now);
                    if (suppressedLock != null && suppressedLock.direction() == ControlDirection.LOCK) {
                        lastRssi = rssi;
                        suppressRedundantLockProposal(now);
                    }
                }
            }
        }
        if (!lockEnabled || rssi <= farDbm()) trackingPriorityExit = false;
        if (!unlockEnabled) lastPriorityBandAt = -1L;
        boolean approachFallback = false;
        if (unlockEnabled) {
            boolean trackApproach = allowApproachFallback && !reconnectVisit.confirming() && !unlockPathChosenThisApproach()
                    && unlockPolicy.canTrackApproach();
            if (upcoming == null || tuning.resolveFallbackProfile() && upcoming.fallback()
                    || rssi <= unlockFarDbm() || trackApproach) {
                selectUnlockProfile(profileChooser);
            }
            if (upcoming != null) {
                if (!unlockConsumedForVisit && !unlockPathChosenThisApproach() && !pocketSuppressed) {
                    int farThreshold = unlockPolicy.farThreshold(upcoming);
                    int weakBoundary = upcoming.dbm() - GalaxyUnlockProfiles.MIN_DISTANCE_GAP_DBM;
                    crossedWeakBoundary = lockEnabled && boundLink == GattState.PRESENT && sampleFresh(now)
                            && lastRssi > weakBoundary && lastRssi < upcoming.dbm() && rssi <= weakBoundary;
                    // One fading sample just outside the band must not silence
                    // a return already being monitored at the guarded interval.
                    if (boundLink == GattState.PRESENT && sampleFresh(now)
                            && lastRssi > farThreshold && lastRssi < upcoming.dbm() && rssi <= farThreshold) {
                        lastPriorityBandAt = at;
                    }
                    boolean crossedOutOfFar = lastSampleAtMs >= 0 && lastRssi <= farThreshold && rssi > farThreshold;
                    boolean crossedIntoNear = lastSampleAtMs >= 0 && lastRssi < upcoming.dbm()
                            && rssi >= upcoming.dbm();
                    if (recentApproachAnchorRssi == Integer.MIN_VALUE) {
                        recentApproachAnchorRssi = rssi;
                    } else if (rssi - recentApproachAnchorRssi >= APPROACH_TREND_RISE_DB
                            || crossedOutOfFar || crossedIntoNear) {
                        approachRangingBoostUntilMs = Math.max(
                                approachRangingBoostUntilMs, now + APPROACH_RANGING_BOOST_MS);
                        recentApproachAnchorRssi = rssi;
                    } else if (rssi < recentApproachAnchorRssi) {
                        recentApproachAnchorRssi = rssi;
                    }
                }
                unlockPolicy.receive(rssi, at, now, upcoming, trackApproach);
                if (reconnectVisit.confirming()) unlockPolicy.consume();
                if (!unlockConsumedForVisit && upcoming != null) lateConnection.observeWeakSignal(sample, upcoming);
                observeUnlockPath(at, prevUnlockVisit);
                if (prevUnlockVisit != GalaxyProximityPolicy.Visit.AWAY
                        && unlockPolicy.visit() == GalaxyProximityPolicy.Visit.AWAY) {
                    unlockConsumedForVisit = false;
                }
                GalaxyProximityPolicy.Proposal proposal = unlockPolicy.pending(now);
                approachFallback = proposal != null && proposal.approachFallback();
                if (approachFallback
                        || (prevUnlockVisit == GalaxyProximityPolicy.Visit.AWAY
                        && unlockPolicy.signalBand() == GalaxyProximityPolicy.Band.NEAR)) {
                    // A returning owner can meet the unlock threshold during the old departure run.
                    lockPolicy.consume();
                    departureFarRun = false;
                }
                if (unlockPolicy.sustainedFarAt(now) && !unlockPathChosenThisApproach()) {
                    addressChangeFar = new FarEvidence(at, unlockPolicy.sensitivity(), false);
                    if (boundLink == GattState.PRESENT && !pocketSuppressed) {
                        reconnectVisit.rememberFar(sample.address(), unlockPolicy.sensitivity(), unlockSelectionRevision);
                    }
                } else if (unlockPolicy.visit() == GalaxyProximityPolicy.Visit.NEAR) {
                    addressChangeFar = null;
                    reconnectVisit.reachedNear();
                }
            }
        }
        if (lockPolicy.retainedGaps() + unlockPolicy.retainedGaps() > retainedBefore) {
            recordTransition("RANGING", "GAP_RETAINED", "count=" + ++retainedGapCount);
        }
        if (lockPolicy.visit() != prevLockVisit) {
            recordTransition("LOCK:" + prevLockVisit, "LOCK:" + lockPolicy.visit(), "rssi=" + rssi);
        }
        if (lockPolicy.signalBand() != GalaxyProximityPolicy.Band.FAR || rssi > farDbm()) {
            departureFarRun = false;
        }
        if (unlockEnabled && unlockPolicy.visit() != prevUnlockVisit) {
            if (unlockPolicy.visit() == GalaxyProximityPolicy.Visit.AWAY) unlockEndReason = "";
            String reason = approachFallback ? "approach_fallback, " : "";
            recordTransition("UNLOCK:" + prevUnlockVisit, "UNLOCK:" + unlockPolicy.visit(), reason + "rssi=" + rssi);
        }
        lastSampleAtMs = at;
        lastRssi = rssi;
        if (unlockEnabled && upcoming != null && confirmedAbsentSinceMs > 0L) {
            evaluateOptimisticReturnUnlock(at, smoothedRssi(ControlDirection.UNLOCK), upcoming.dbm(), chargingBlocked);
        }
        if (journey != null) journey.signal(unlockEnabled && !unlockConsumedForVisit
                ? unlockPolicy.signalBand() : lockPolicy.signalBand());
        recordPocketDeparture(lockEnabled, at, rssi);
        rearmPocketVisit(unlockEnabled && upcoming != null, at);
        return true;
    }

    void recordLateConnectionBroadcast(CarProximityEngine radio, CarTransport.Sample sample,
                                       GalaxyUnlockProfiles.Choice choice) {
        var policy = radio.unlockPolicy;
        boolean far = choice != null && choice.equals(policy.sensitivity()) && policy.sustainedFarAt(sample.nowElapsedMs());
        if (far) unlockEndReason = "";
        if (far && sample.atElapsedMs() - pocketRearmAfter >= tuning.returnDwellMs()) {
            if (unlockDispatchedThisApproach()) clearUnlockPath();
            pocketSuppressed = false;
        }
        if (pocketSuppressed || unlockDispatchedThisApproach()) return;
        lateConnection.record(sample, choice, far, tuning);
    }

    void offerLateConnectionUnlock(CarTransport.Sample sample, GalaxyUnlockProfiles.Choice choice, BooleanSupplier verifyReturnPeer) {
        if (choice == null || pocketSuppressed || unlockDispatchedThisApproach()) return;
        long now = sample.nowElapsedMs();
        var pending = unlockPolicy.pending(now);
        if (pending != null && pending.direction() == ControlDirection.UNLOCK && !blocksUnlockProposal(pending)) {
            clearConnectionApproaches();
            return;
        }
        boolean stableNear = unlockPolicy.stableNearFor(choice, now);
        long returnSince = -1L;
        if (boundLink == GattState.PRESENT && !unlockPathChosenThisApproach() && lastSampleAtMs == sample.atElapsedMs()) {
            String previousReason = reconnectVisit.reason();
            boolean sampleNear = unlockPolicy.signalBand() == GalaxyProximityPolicy.Band.NEAR;
            returnSince = reconnectVisit.confirmNear(sample, choice, unlockSelectionRevision, sampleNear, stableNear,
                    unlockPolicy.sustainedFarAt(now), verifyReturnPeer, tuning);
            String reason = reconnectVisit.reason();
            if (!reason.isEmpty() && !reason.equals(previousReason)) {
                recordTransition("UNLOCK:DISCONNECTED", "UNLOCK:RECHECK", reason);
            }
        }
        if (returnSince < 0 && (reconnectVisit.confirming()
                || unlockConsumedForVisit
                || !lateConnection.confirm(sample, choice, stableNear, confirmedAbsentSinceMs > 0L, tuning))) return;
        if (returnSince < 0) {
            confirmedAbsentSinceMs = 0L;
            absentStartedAtMs = -1L;
        }
        clearConnectionApproaches();
        unlockEndReason = "";
        clearPocketApproach();
        pocketBroadcastFar = null;
        lockPolicy.consume();
        departureFarRun = false;
        optimisticProposal = null;
        unlockPolicy.proposeLateConnection(sample.atElapsedMs(), returnSince);
        if (returnSince >= 0) recordTransition("UNLOCK:NEAR", "UNLOCK:RECONNECTED_RETURN", "同车重连后重新确认近场");
        else recordTransition("UNLOCK:NEAR", "UNLOCK:LATE_CONNECTION", "verified_connection_after_confirmed_far");
    }

    void selectPocketPlan(GalaxyUnlockProfiles.Choice choice) {
        var next = choice != null && choice.pocketUnlock() ? choice : null;
        if (Objects.equals(pocketPlan, next)) return;
        pocketPlan = next;
        clearPocketApproach();
        pocketBroadcastFar = null;
    }

    boolean isPocketSuppressed() {
        return pocketSuppressed;
    }

    void clearPocketSuppression() {
        pocketSuppressed = false;
        pocketFarSince = -1;
        pocketRearmAfter = -1;
    }

    boolean pocketMonitoring(long now) {
        return pocketPlan != null && !pocketSuppressed
                && (!unlockPathChosenThisApproach() || pocketApproach.confirmationPending(now));
    }

    void observePocketFar(CarProximityEngine broadcast, GalaxyUnlockProfiles.Choice choice, long now) {
        if (choice != null && choice.equals(pocketPlan) && broadcast.unlockPolicy.confirmedFarFor(now, choice)) {
            pocketBroadcastFar = choice;
        }
    }

    void recordPocketApproach(long coveredAt, long now) {
        var choice = pocketPlan;
        if (!pocketMonitoring(now) || !sampleFresh(now) || choice == null || !Objects.equals(upcoming, choice)) {
            clearPocketApproach();
            return;
        }
        long qualifiedAt = pocketApproach.qualifiedAt(now, tuning.requestAgeMs());
        if (qualifiedAt >= 0 && unlockPolicy.signalBand() == GalaxyProximityPolicy.Band.FAR) {
            clearPocketApproach();
            qualifiedAt = -1;
        }
        boolean far = choice.equals(pocketBroadcastFar)
                || unlockPolicy.visit() == GalaxyProximityPolicy.Visit.AWAY && choice.equals(unlockPolicy.sensitivity());
        if (!far && qualifiedAt < 0 && !pocketApproach.confirmationPending(now)) {
            clearPocketApproach();
            return;
        }
        int farDbm = unlockPolicy.farThreshold(choice);
        if (lockProfile != null) farDbm = Math.max(farDbm, lockProfile.dbm());
        int threshold = PocketApproach.threshold(choice.dbm(), farDbm);
        var previous = pocketApproach.pending(now, tuning.requestAgeMs());
        pocketApproach.record(choice, coveredAt, threshold, lastRssi, unlockPolicy.medianRssi(),
                unlockPolicy.smoothedRssi(), lastSampleAtMs, tuning);
        if (qualifiedAt >= 0 && qualifiedAt == pocketApproach.qualifiedAt(now, tuning.requestAgeMs())
                && unlockPolicy.stableNearFor(choice, now) && unlockPolicy.pending(now) == null) {
            // Recover only an approach already witnessed on the bound link, using a new ordinary near dwell.
            unlockPolicy.resumePocketApproach(qualifiedAt);
            recordTransition("UNLOCK", "POCKET_RESUME", "稳定近场，继续本轮解锁");
            return;
        }
        var next = pocketApproach.pending(now, tuning.requestAgeMs());
        if (next != null && next != previous) {
            recordTransition("UNLOCK", "POCKET_NEAR",
                    "原始 " + lastRssi + " dBm · 滤波 " + unlockPolicy.smoothedRssi()
                            + " dBm · 门槛 " + threshold + " dBm");
        }
    }

    void updatePocketCover(long coveredAt) { pocketApproach.updateCover(coveredAt); }

    void clearPocketApproach() {
        pocketApproach.clear();
        unlockPolicy.clearPocketResume();
    }

    void suppressPocketVisit(long now) {
        clearPriorityRanging();
        if (!pocketSuppressed && journey != null) journey.suppressed();
        clearConnectionApproaches();
        var proposal = unlockPolicy.pending(now);
        if (proposal != null && proposal.lateConnection()) {
            recordUnlockEnd(proposal, "其他车控操作已中断本轮补解锁");
            unlockPolicy.consume();
        }
        clearPocketApproach();
        cancelPocketDeparture();
        pocketBroadcastFar = null;
        pocketSuppressed = true;
        pocketFarSince = -1;
        pocketRearmAfter = now;
        recentApproachAnchorRssi = Integer.MIN_VALUE;
        approachRangingBoostUntilMs = -1L;
    }

    boolean matchesPocketApproach(GalaxyUnlockProfiles.Choice choice, long coveredAt) {
        return pocketPlan != null && pocketPlan.equals(choice) && pocketApproach.matches(choice, coveredAt);
    }

    boolean canConfirmPocketUnlock(GalaxyProximityPolicy.Proposal expected, GalaxyUnlockProfiles.Choice choice,
                                   long coveredAt, long now) {
        return pocketPlan != null && pocketPlan.equals(choice)
                && pocketApproach.canConfirm(expected, choice, coveredAt, now);
    }

    void markPocketUnlocked(GalaxyProximityPolicy.Proposal proposal, long now, long wall, boolean awaitConfirmation) {
        clearConnectionApproaches();
        unlockEndReason = "";
        if (!pocketApproach.delivered(proposal, now, awaitConfirmation)) clearPocketApproach();
        unlockPath = UnlockPath.POCKET_UNLOCK;
        pocketFarSince = -1;
        pocketRearmAfter = now;
        pocketBroadcastFar = null;
        observed = null;
        clearWaitState();
        if (awaitConfirmation) {
            confirmedAbsentSinceMs = 0L;
            absentStartedAtMs = -1L;
            inferredLocked = false;
            clearStationaryLockSuppression();
            optimisticNearSamples = 0;
            optimisticNearStartMs = 0L;
            optimisticProposal = null;
            optimisticWaitingForLock = false;
        } else {
            onUnlockCompleted();
        }
        cancelPocketDeparture();
        if (lockProfile != null && lockPolicy.visit() != GalaxyProximityPolicy.Visit.NEAR) {
            pocketDeparture = new PocketDeparture(now, wall, lockProfile);
        }
        recordTransition("UNLOCK", "POCKET_DISPATCHED", "等待官方锁态回读");
    }

    long pocketUnlockDispatchWall() { return pocketDeparture == null ? 0L : pocketDeparture.dispatchedWall; }
    long rangingRevision() { return rangingRevision; }
    int pocketDepartureDbm() { return pocketDeparture == null ? Integer.MIN_VALUE : pocketDeparture.departureDbm(); }

    void updatePocketDepartureEvidence(GalaxyKeyLockDeliveryPolicy.LockEvidence evidence, long nowWall) {
        if (pocketDeparture == null) return;
        if (evidence.conflict() || evidence.known() && evidence.locked()
                && evidence.observedWallMs() > pocketDeparture.dispatchedWall) {
            cancelPocketDeparture();
        } else {
            pocketConfirmedUnlocked = GalaxyKeyLockDeliveryPolicy.confirmsUnlockedAfter(
                    evidence, pocketDeparture.dispatchedWall, nowWall);
        }
    }

    void cancelPocketDeparture() {
        pocketDeparture = null;
        pocketConfirmedUnlocked = false;
    }

    private void resetPocketSamples() {
        clearPocketApproach();
        resetPocketSampleWindow();
    }

    private void resetPocketSampleWindow() {
        rangingRevision++;
        pocketBroadcastFar = null;
        pocketFarSince = -1;
        if (pocketDeparture != null) pocketDeparture.resetSamples();
    }

    private void recordPocketDeparture(boolean lockEnabled, long at, int raw) {
        if (pocketDeparture == null) return;
        if (!lockEnabled || !pocketDeparture.forProfile(lockProfile)
                || lockPolicy.visit() == GalaxyProximityPolicy.Visit.NEAR) {
            cancelPocketDeparture();
        } else {
            pocketDeparture.record(lockPolicy, raw, at, tuning);
        }
    }

    private void rearmPocketVisit(boolean unlockEnabled, long at) {
        if (unlockPath != UnlockPath.POCKET_UNLOCK && !pocketSuppressed) return;
        if (at <= pocketRearmAfter) return;
        boolean far = unlockEnabled && unlockPolicy.signalBand() == GalaxyProximityPolicy.Band.FAR;
        if (!far) pocketFarSince = -1;
        else if (pocketFarSince < 0) pocketFarSince = at;
        else if (at - pocketFarSince >= tuning.returnDwellMs()) {
            if (unlockPath == UnlockPath.POCKET_UNLOCK) clearUnlockPath();
            pocketSuppressed = false;
            unlockConsumedForVisit = false;
            pocketFarSince = -1;
            pocketRearmAfter = -1;
            clearPocketApproach();
        }
    }

    private void restoreFarAfterAddressChange(long now, Supplier<GalaxyUnlockProfiles.Choice> profileChooser) {
        FarEvidence far = addressChangeFar;
        if (far == null || !far.awaitingNewAddressSample()) return;
        addressChangeFar = null;
        if (unlockPathChosenThisApproach() || !far.freshAt(now, tuning.requestAgeMs())
                || !far.profile().equals(profileChooser.get())) return;
        armUnlockFromConfirmedFar(far.profile());
        recordTransition("UNLOCK:WAITING", "UNLOCK:AWAY", "same_vehicle_address_change");
    }

    boolean wakeMayBeAbandoned(long at) {
        return officialWakeChosen() && !unlockPathReachedNear && boundLink != GattState.PRESENT
                && wakeRearmAfterMs < 0L && at - lastWakeActivityAtMs >= ABANDONED_WAKE_SILENCE_MS;
    }

    private void observeWakeSilence(long at) {
        if (wakeMayBeAbandoned(at)) wakeRearmAfterMs = lastWakeActivityAtMs + ABANDONED_WAKE_SILENCE_MS;
    }

    private void observeUnlockPath(long at, GalaxyProximityPolicy.Visit previousVisit) {
        if (unlockPath == UnlockPath.NONE || unlockPath == UnlockPath.POCKET_UNLOCK) return;
        // A sample received after a link check can have been taken before the silence threshold.
        if (at < wakeRearmAfterMs) wakeRearmAfterMs = -1L;
        observeWakeSilence(at);
        lastWakeActivityAtMs = Math.max(lastWakeActivityAtMs, at);
        GalaxyProximityPolicy.Visit visit = unlockPolicy.visit();
        if (visit == GalaxyProximityPolicy.Visit.NEAR) unlockPathReachedNear = true;
        // The first far reading may still belong to the approach that already chose a path.
        if ((unlockPathReachedNear || wakeRearmAfterMs >= 0L)
                && previousVisit != visit && visit == GalaxyProximityPolicy.Visit.AWAY) {
            clearUnlockPath();
        }
    }

    GalaxyProximityPolicy.Proposal nextProposal(long nowElapsedMs) {
        reconnectVisit.expire(nowElapsedMs, tuning);
        if (optimisticProposal != null && (!sampleFresh(nowElapsedMs)
                || nowElapsedMs - optimisticProposal.at() > optimisticProposal.maxAge(tuning, optimisticWaitingForLock))) {
            optimisticProposal = null;
            optimisticWaitingForLock = false;
        }
        GalaxyProximityPolicy.Proposal lock = lockPolicy.pending(nowElapsedMs);
        if (stationaryLockSuppressed && lock != null && lock.direction() == ControlDirection.LOCK) {
            suppressRedundantLockProposal(nowElapsedMs);
            lock = null;
        }
        GalaxyProximityPolicy.Proposal unlock = unlockPolicy.pending(nowElapsedMs);
        if (lock != null && lock.direction() == ControlDirection.LOCK) return lock;
        if (pocketDeparture != null) {
            var departure = pocketDeparture.pending(nowElapsedMs, lockPolicy.lastNearAt(), pocketConfirmedUnlocked, tuning);
            if (departure != null) return departure;
        }
        if (optimisticProposal != null) return optimisticProposal;
        if (unlock != null && unlock.direction() == ControlDirection.UNLOCK
                && !unlockConsumedForVisit) return unlock;
        return pocketPlan != null && !pocketSuppressed && !unlockPathChosenThisApproach() && !unlockConsumedForVisit
                ? pocketApproach.pending(nowElapsedMs, tuning.requestAgeMs()) : null;
    }

    GalaxyProximityPolicy activePolicy(ControlDirection direction) {
        return direction == ControlDirection.LOCK ? lockPolicy : unlockPolicy;
    }

    GalaxyProximityPolicy.Proposal observed() {
        return observed;
    }

    String waitingReason() { return waitingReason; }

    String unlockEndReason() { return unlockEndReason; }

    String lateHandoffEndReason() {
        return reconnectVisit.reason().isEmpty() ? lateConnection.endedReason() : reconnectVisit.reason();
    }

    String reconnectProgress() { return reconnectVisit.progress(); }

    void setWaitingReason(String reason) {
        String next = reason == null ? "" : reason;
        if (observed != null && observed.reconnectedReturn() && !next.isEmpty() && !next.equals(waitingReason)) {
            recordTransition("UNLOCK:RECONNECTED_RETURN", "PROPOSAL:WAITING", next);
        }
        waitingReason = next;
        waitingForLockReadback = false;
    }

    void markWaitingForLockReadback() {
        waitingForLockReadback = true;
        if (observed != null) {
            if (journey != null) journey.dispatchResult(observed.direction(), "readback");
            if (observed == optimisticProposal) optimisticWaitingForLock = true;
            else activePolicy(observed.direction()).waitForLock(observed);
        }
    }

    void stopWaitingForOfficialLock() {
        lockPolicy.stopWaitingForLock();
        unlockPolicy.stopWaitingForLock();
    }

    void recordUnlockEnd(GalaxyProximityPolicy.Proposal proposal, String reason) {
        if (proposal.direction() != ControlDirection.UNLOCK || reason == null || reason.isEmpty()) return;
        unlockEndReason = reason;
        if (journey != null) journey.unlockEnded(reason);
    }

    /** Returns the reason when an observed request ends while waiting. */
    String observeProposal(GalaxyProximityPolicy.Proposal next, long now) {
        if (observed == next) return "";
        if (observed != null && next == null && activePolicy(observed.direction()).waitingForFreshRange(observed, now)) {
            waitingReason = observed.direction() == ControlDirection.UNLOCK
                    ? "信号波动，正在重新确认靠近" : "信号波动，正在重新确认远离";
            return "";
        }
        long pocketAt = pocketApproach.qualifiedAt(now, tuning.requestAgeMs());
        boolean sameApproach = pocketAt >= 0 && observed != null && observed.direction() == ControlDirection.UNLOCK
                && observed.at() >= pocketAt && (next == null || next.direction() == ControlDirection.UNLOCK);
        if (sameApproach && next == null) {
            // Keep the display attempt through a brief gap. Only nextProposal can authorize dispatch.
            waitingReason = "靠近信号短暂变化，正在重新测距";
            return "";
        }
        String cancelledReason = "";
        if (observed != null && !sameApproach) {
            var band = activePolicy(observed.direction()).signalBand();
            boolean expired = now - observed.at() > observed.maxAge(tuning, waitingForLockReadback);
            String reason;
            if (expired && waitingForLockReadback) reason = "等待官方锁态回传超时";
            else if (expired) reason = "本轮车锁请求已超时";
            else if (!sampleFresh(now) || band == null) reason = "缺少连续的本车测距数据";
            else if (observed.direction() == ControlDirection.UNLOCK && band == GalaxyProximityPolicy.Band.FAR) reason = "本车信号已回到远场";
            else if (observed.direction() == ControlDirection.LOCK && band == GalaxyProximityPolicy.Band.NEAR) reason = "本车信号已回到近场";
            else reason = "本轮距离条件未能再次确认";
            if (!expired && waitingForLockReadback) reason += "，此前在等待官方锁态";
            if (observed.direction() == ControlDirection.LOCK
                    && passiveLockReverify
                    && inferredLocked
                    && !hasUnlockActivityThisVisit()) {
                passiveLockReverify = false;
                stationaryLockSuppressed = true;
                recordTransition("PROPOSAL:LOCK", "PASSIVE_REVERIFY_CANCELLED", reason);
            } else {
                recordUnlockEnd(observed, reason);
                if (!waitingReason.isEmpty()) cancelledReason = reason;
            }
        }
        if (journey != null) {
            if (next != null) journey.proposed(next.direction());
            else if (observed != null) journey.expired(waitingForLockReadback);
        }
        observed = next;
        clearWaitState();
        if (next != null && next.direction() == ControlDirection.UNLOCK) unlockEndReason = "";
        return cancelledReason;
    }

    void consumeProposal(ControlDirection direction) {
        recordTransition("PROPOSAL:" + direction, "CONSUMED", waitingReason.isEmpty() ? "completed" : waitingReason);
        activePolicy(direction).consume();
        if (direction == ControlDirection.UNLOCK && unlockPath != UnlockPath.POCKET_UNLOCK) clearPocketApproach();
        else if (direction == ControlDirection.LOCK) {
            cancelPocketDeparture();
            passiveLockReverify = false;
        }
        observed = null;
        clearWaitState();
    }

    void consumeProposal(GalaxyProximityPolicy.Proposal proposal) {
        if (proposal == optimisticProposal) {
            recordTransition("PROPOSAL:" + proposal.direction(), "CONSUMED",
                    waitingReason.isEmpty() ? "completed" : waitingReason);
            optimisticProposal = null;
            optimisticWaitingForLock = false;
            observed = null;
            clearWaitState();
            return;
        }
        if (proposal.pocketUnlock()) {
            clearPocketApproach();
        } else if (proposal.pocketDeparture()) {
            cancelPocketDeparture();
        } else {
            consumeProposal(proposal.direction());
            return;
        }
        observed = null;
        clearWaitState();
    }

    List<TransitionEntry> recentTransitions() {
        return List.copyOf(transitions);
    }

    private void recordTransition(String fromState, String toState, String detail) {
        transitions.add(new TransitionEntry(System.currentTimeMillis(), fromState, toState,
                detail == null ? "" : detail));
        if (transitions.size() > TRANSITION_LIMIT) transitions.remove(0);
    }

    boolean isProposalValid(ControlDirection direction, long currentRevision, long nowElapsedMs,
                            GalaxyProximityPolicy.Proposal proposal, LocalDateTime wallClockNow) {
        if (proposal.source() == GalaxyProximityPolicy.ProposalSource.OPTIMISTIC_RETURN) {
            return revision == currentRevision && optimisticProposal == proposal
                    && sampleFresh(nowElapsedMs) && upcoming != null && upcoming.activeAt(wallClockNow);
        }
        GalaxyProximityPolicy policy = activePolicy(direction);
        if (proposal.pocketUnlock() || proposal.pocketDeparture()) {
            return revision == currentRevision && nextProposal(nowElapsedMs) == proposal
                    && (proposal.pocketDeparture() || upcoming != null && upcoming.activeAt(wallClockNow));
        }
        return revision == currentRevision
                && (!proposal.reconnectedReturn() || boundLink == GattState.PRESENT
                    && policy.stableNearFor(upcoming, nowElapsedMs))
                && policy.pending(nowElapsedMs) == proposal
                && (direction == ControlDirection.LOCK || policy.sensitivity().activeAt(wallClockNow));
    }

    void reset() {
        clearConnectionApproaches();
        unlockEndReason = "";
        revision = -1;
        unlockSelectionRevision = -1;
        upcoming = null;
        lockProfile = null;
        addressChangeFar = null;
        resetDistanceEvidence();
        observed = null;
        clearWaitState();
        boundLink = GattState.UNKNOWN;
        monitoringPaused = false;
        monitoringActiveSinceMs = -1L;
        recentApproachAnchorRssi = Integer.MIN_VALUE;
        approachRangingBoostUntilMs = -1L;
        lastOwnBroadcastAt = -1L;
        linkLostAt = -1L;
        absentStartedAtMs = -1L;
        lastPresentAtMs = -1L;
        confirmedAbsentSinceMs = 0L;
        lastOwnSignalAtMs = 0L;
        currentApproachStartedAtMs = 0L;
        currentApproachStartedWallMs = 0L;
        inferredLocked = false;
        unlockConsumedForVisit = false;
        clearStationaryLockSuppression();
        optimisticNearSamples = 0;
        optimisticNearStartMs = 0L;
        optimisticProposal = null;
        optimisticWaitingForLock = false;
        retainedGapCount = 0L;
        expiredLockStateCount = 0L;
        beaconReasonCounts.clear();
        lastBeaconReason = null;
        lastBeaconBound = false;
        lastBeaconLogAtMs = -1L;
        clearUnlockPath();
        pocketPlan = null;
        pocketSuppressed = false;
        pocketRearmAfter = -1;
        cancelPocketDeparture();
        departureFarRun = false;
        transitions.clear();
    }

    GalaxyUnlockProfiles.Choice effectiveUnlockProfile() {
        return upcoming == null || unlockPolicy.visit() == GalaxyProximityPolicy.Visit.WAITING
                ? upcoming : unlockPolicy.sensitivity();
    }

    private void clearWaitState() {
        waitingReason = "";
        waitingForLockReadback = false;
    }
}
