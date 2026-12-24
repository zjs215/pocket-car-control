package com.otrong.carcontrol.phone;

// Main-thread policy. It can veto automation but never produces a vehicle command.
final class NetworkProximityArbiter {
    enum State { HOME, CHECKING, VEHICLE, DEPARTURE }
    private static final long APPROACH_MS = 5_000L;
    private static final long EXIT_MS = 45_000L;
    private State state = State.CHECKING;
    private String wifi = "";
    private boolean suppressed;
    private int lastCutoff;
    private boolean enabled;
    private long lockSentWall, lockDeadline;
    private boolean timedOut;
    private long lastNear = -1, lastSample = -1, baselineAt = -1, strongSince = -1;
    private int baseline;
    private String source = "";

    void reset() {
        enabled = suppressed = timedOut = false;
        lockSentWall = lockDeadline = 0;
        wifi = "";
        state = State.CHECKING;
        clearTrend();
        lastNear = -1;
    }

    private void clearTrend() {
        lastSample = baselineAt = strongSince = -1;
        source = "";
    }

    void update(boolean smart, NetworkSuppressionGate.WifiSnapshot current, boolean configured,
                boolean lockEnabled, boolean pendingLock, long now) {
        update(smart, current, configured, lockEnabled, pendingLock, now, NetworkSuppressionGate.MIN_SUPPRESSION_RSSI_DBM);
    }

    void update(boolean smart, NetworkSuppressionGate.WifiSnapshot current, boolean configured,
                boolean lockEnabled, boolean pendingLock, long now, int threshold) {
        if (!smart) {
            reset();
            return;
        }
        enabled = true;
        // Keep a 10 dB gap on recovery to avoid rapid toggling near the selected cutoff.
        int cutoff = NetworkSuppressionGate.clampThresholdDbm(threshold);
        boolean healthy = configured && current.healthyForSuppression(cutoff);
        suppressed = healthy && (lastCutoff != cutoff || !wifi.equals(current.ssid()) || suppressed
                || current.rssiDbm() >= cutoff + 10 || current.rssiDbm() == NetworkSuppressionGate.UNKNOWN_RSSI);
        lastCutoff = cutoff;
        wifi = configured ? current.ssid() : "";
        if (lockSentWall > 0 && now >= lockDeadline) {
            locked();
            timedOut = true;
        }
        boolean recent = lastNear >= 0 && now - lastNear <= EXIT_MS;
        if (state == State.VEHICLE && !recent) state = State.CHECKING;
        if (lockEnabled && suppressed && (lockSentWall > 0 || pendingLock || recent && state != State.VEHICLE)) {
            state = State.DEPARTURE;
        } else if (state != State.VEHICLE) {
            state = suppressed ? State.HOME : State.CHECKING;
        }
        if (!recent) lastNear = -1;
    }

    // Only accepted samples for the bound peer. Never compare connection and beacon RSSI.
    void sample(String channel, int dbm, int near, long at, long now) {
        if (!enabled || suppressed && lockSentWall > 0 || at <= 0 || at > now || now - at > 3_000 || dbm <= -127 || dbm >= 0) return;
        if (!source.equals(channel)) clearTrend();
        if (at <= lastSample) return;
        source = channel;
        lastSample = at;
        if (baselineAt < 0 || at - baselineAt > APPROACH_MS || dbm < baseline) {
            baseline = dbm;
            baselineAt = at;
            strongSince = -1;
        }
        if (dbm < near) {
            strongSince = -1;
            return;
        }
        if (state != State.HOME && state != State.DEPARTURE) lastNear = at;
        if (dbm - baseline < 8 || baseline >= near) {
            strongSince = -1;
            return;
        }
        if (strongSince < 0) strongSince = at;
        if (suppressed && at - strongSince >= 2_000) {
            timedOut = false;
            state = State.VEHICLE;
            lastNear = at;
            clearTrend();
        }
    }

    void lockResult(boolean confirmed, long wall, long now) {
        if (!enabled) return;
        if (confirmed) {
            locked();
        } else {
            lockSentWall = wall;
            lockDeadline = now + EXIT_MS;
            if (suppressed) state = State.DEPARTURE;
        }
    }

    void lockFailed() {
        if (!enabled) return;
        lockSentWall = lockDeadline = 0;
        timedOut = false;
        if (state == State.DEPARTURE) {
            state = State.CHECKING;
        }
    }

    void observeLocked(long observedWall) {
        if (lockSentWall > 0 && observedWall > lockSentWall) locked();
    }

    void locked() {
        lockSentWall = lockDeadline = 0;
        timedOut = false;
        lastNear = -1;
        clearTrend();
        state = suppressed ? State.HOME : State.CHECKING;
    }

    State state() { return state; }
    boolean home() { return state == State.HOME; }
    boolean blockUnlock() { return home() || state == State.DEPARTURE; }
    String status() {
        if (timedOut && home()) return "上锁结果未确认，请核对车锁 · 网络抑制中";
        return switch (state) {
            case HOME -> "智能互斥 · Wi-Fi 优先，监听本车靠近";
            case VEHICLE -> "智能互斥 · 已确认靠近，按原方案判断";
            case DEPARTURE -> "智能互斥 · 离车上锁优先";
            case CHECKING -> "";
        };
    }
}
