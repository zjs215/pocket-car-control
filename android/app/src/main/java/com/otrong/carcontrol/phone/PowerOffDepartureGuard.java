package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.phone.DepartureWalkDetector.WalkGateState;
import com.otrong.carcontrol.phone.GenericKeyCarAudioMonitor.DepartureDecision;
import com.otrong.carcontrol.phone.GenericKeyCarAudioMonitor.DepartureMode;

import java.util.function.Supplier;

import static com.otrong.carcontrol.phone.GenericKeyCarAudioMonitor.DepartureDecision.*;

/** One pending departure for one vehicle and one manual-control generation. No action dispatch here. */
final class PowerOffDepartureGuard {
    enum Source { AUDIO, NEAR_GATT, FAR_GATT }

    record DoorReading(String text, long observedWall) {
        static final DoorReading UNKNOWN = new DoorReading("", 0L);

        boolean ajar() { return SmartVehicleAlerts.detectDoorOrTrunkAjar(text); }

        boolean newerThan(long previous) {
            return observedWall > previous && text != null && !text.isBlank()
                    && !text.contains("加载中") && !text.contains("更新中")
                    && !text.contains("状态未知") && !text.trim().matches("[-—… ]+");
        }
    }

    static final long RESCAN_MS = 6_000L;
    static final long DOOR_DEADLINE_MS = 180_000L;
    static final long DOOR_STABLE_MS = 4_000L;
    static final long WAKE_LIMIT_MS = 125_000L;

    final Source source;
    final long at, manualSeq;
    final String vehicleId;
    final GalaxyUnlockProfiles.Choice plan;
    final DepartureMode mode;
    final int delaySec;
    private boolean releaseReached;
    private boolean deferred;
    private long lastAjarWall, closedSince = -1L;
    private long releasedAt = -1L;
    private boolean refreshRequested;
    private DepartureDecision decision = WAIT_FOR_GRACE;

    PowerOffDepartureGuard(Source source, long at, long manualSeq, String vehicleId,
                           GalaxyUnlockProfiles.Choice plan, DepartureMode mode, int delaySec) {
        this.source = source;
        this.at = at;
        this.manualSeq = manualSeq;
        this.vehicleId = vehicleId;
        this.plan = plan;
        this.mode = mode;
        this.delaySec = GenericKeyCarAudioMonitor.fixedDelaySec(delaySec);
    }

    boolean gatt() { return source != Source.AUDIO; }
    boolean deferred() { return deferred; }
    boolean waitingForWalk() { return decision == WAIT_WALK_AWAY; }

    boolean needsWalk(long now) {
        return !releaseReached && mode == DepartureMode.SMART_WALK_AWAY && source != Source.FAR_GATT
                && now - at >= (gatt() ? RESCAN_MS : 0L)
                && now - at < DepartureWalkDetector.MAX_OBSERVE_WINDOW_MS;
    }

    boolean takeRefresh() {
        if (!deferred || refreshRequested) return false;
        refreshRequested = true;
        return true;
    }

    boolean withinWindow(long now) {
        long age = now - at;
        if (age < 0) return false;
        // A busy/failed widget cannot turn a one-off decision into an unbounded retry loop.
        if (releasedAt >= 0L && now - releasedAt > ProximityMonitorRuntime.DISCONNECT_LOCK_GRACE_MS) return false;
        if (deferred) return age < DOOR_DEADLINE_MS;
        if (source == Source.FAR_GATT) return age <= ProximityMonitorRuntime.DISCONNECT_LOCK_GRACE_MS;
        return age < DepartureWalkDetector.MAX_OBSERVE_WINDOW_MS;
    }

    DepartureDecision evaluate(long now, boolean handoff, WalkGateState walk, Supplier<DoorReading> read) {
        if (decision == ABANDON || decision == NONE || decision == HANDOFF_TO_BLE_NEAR) return decision;
        if (mode == DepartureMode.SUPPRESS_ONLY || now < at) return decision = NONE;
        if (handoff) return decision = HANDOFF_TO_BLE_NEAR;
        if (!withinWindow(now)) return decision = ABANDON;
        if (!releaseReached) {
            if (mode == DepartureMode.FIXED_DELAY) {
                if (now - at < delaySec * 1_000L) return decision = WAIT_FOR_GRACE;
            } else if (source == Source.FAR_GATT) {
                // Existing fast path: the key faded before dropping. 12 s is the expiry, not a delay.
            } else if (source == Source.NEAR_GATT && now - at < RESCAN_MS) {
                return decision = WAIT_FOR_GRACE;
            } else if (walk == WalkGateState.DEGRADED_NO_SENSOR) {
                if (now - at < DepartureWalkDetector.NO_SENSOR_DELAY_MS) return decision = WAIT_FOR_GRACE;
            } else if (walk == WalkGateState.ABANDONED_DWELL_TIMEOUT) {
                return decision = ABANDON;
            } else if (walk != WalkGateState.CONFIRMED_WALK_AWAY
                    || now - at < DepartureWalkDetector.MIN_DEPARTURE_GRACE_MS) {
                return decision = WAIT_WALK_AWAY;
            }
            releaseReached = true;
        }
        DoorReading doors = read.get();
        if (doors.ajar()) {
            deferred = true;
            lastAjarWall = Math.max(lastAjarWall, doors.observedWall());
            releasedAt = -1L;
            closedSince = -1L;
            return decision = DEFERRED_DOOR_AJAR;
        }
        if (deferred) {
            if (!doors.newerThan(lastAjarWall)) {
                closedSince = -1L;
                return decision = DEFERRED_DOOR_AJAR;
            }
            if (closedSince < 0L) closedSince = now;
            if (now - closedSince < DOOR_STABLE_MS) return decision = DEFERRED_DOOR_AJAR;
        }
        if (releasedAt < 0L) releasedAt = now;
        return decision = TRIGGER_DEPARTURE_LOCK;
    }

    boolean doorsStillClear(DoorReading doors) {
        return !doors.ajar() && (!deferred || doors.newerThan(lastAjarWall));
    }

    boolean ready(long now) {
        return decision == TRIGGER_DEPARTURE_LOCK && withinWindow(now);
    }
}
