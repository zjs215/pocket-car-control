package com.otrong.carcontrol.phone;

/**
 * Per-vehicle power budget. No transition here is a lock or unlock signal.
 * All state changes run on the monitor's main handler, using elapsed time.
 */
final class CabinPowerPolicy {
    enum Mode { NORMAL, LOW_POWER, PAUSED }
    enum Evidence { UNKNOWN, UNLOCKED, DRIVING, NEAR_AFTER_UNLOCK, LOCKED }

    static final long RECHECK_MS = 5_000L;
    static final long MAX_PAUSE_MS = 90_000L;
    static final long RECOVERY_MS = 20_000L;
    private long profileSince = -1L;
    private long admittedAt = -1L;
    private long recoveryUntil;
    private boolean recoveryPending;
    private Mode mode = Mode.NORMAL;

    void reset() {
        profileSince = admittedAt = -1L;
        recoveryUntil = 0L;
        recoveryPending = false;
        mode = Mode.NORMAL;
    }

    /** An ACL connection alone can protect against locking, but must never stop discovery. */
    void observeAudio(boolean connected, long verifiedProfileSince, long now) {
        if (!connected || verifiedProfileSince < 0L) {
            if (admittedAt >= 0L) {
                recoveryUntil = now + RECOVERY_MS;
                recoveryPending = true;
            }
            profileSince = admittedAt = -1L;
            mode = Mode.NORMAL;
            return;
        }
        recoveryUntil = 0L;
        recoveryPending = false;
        if (profileSince != verifiedProfileSince) {
            profileSince = verifiedProfileSince;
            admittedAt = -1L;
            mode = Mode.NORMAL;
        }
    }

    void interrupt() { mode = Mode.NORMAL; }

    boolean stable(long now) {
        return profileSince >= 0L && now - profileSince >= GenericKeyCarAudioMonitor.STABLE_IN_CABIN_CONNECTED_MS;
    }

    static boolean freshForApproach(long observedWall, long approachWall, long nowWall) {
        return approachWall > 0L && observedWall >= approachWall && observedWall <= nowWall
                && nowWall - observedWall <= GalaxyKeyLockDeliveryPolicy.MAX_CONFIRMED_LOCK_AGE_MS;
    }

    static boolean reportsDriving(String motion) {
        // Avoid matching parking descriptions such as "停止行驶".
        return motion != null && switch (motion.trim()) {
            case "行驶", "行驶中", "正在行驶", "车辆行驶中", "车辆正在行驶", "驾驶中" -> true;
            default -> false;
        };
    }

    static Evidence evidence(GalaxyKeyLockDeliveryPolicy.LockEvidence lock, long drivingAt,
                             long approach, long wall, boolean inferredLocked, boolean nearAfterUnlock) {
        if (lock.conflict()) return Evidence.LOCKED;
        boolean current = lock.known() && freshForApproach(lock.observedWallMs(), approach, wall);
        if (current && !lock.locked()) return Evidence.UNLOCKED;
        // Doors often lock automatically at speed. Prefer a current driving report over
        // a simultaneous lock, but retain ranging and honor a newer parking lock.
        if (freshForApproach(drivingAt, approach, wall) && (!current || drivingAt >= lock.observedWallMs())) {
            return Evidence.DRIVING;
        }
        if (inferredLocked || current) return Evidence.LOCKED;
        return nearAfterUnlock && approach > 0L ? Evidence.NEAR_AFTER_UNLOCK : Evidence.UNKNOWN;
    }

    Mode evaluate(long now, boolean needsDistance, Evidence evidence) {
        mode = Mode.NORMAL;
        if (!stable(now)) return mode;
        if (evidence == Evidence.LOCKED) {
            admittedAt = -1L;
            return mode;
        }
        // Some separate-button widgets have no lock telemetry. In that case allow only
        // low-rate monitoring after a sustained audio link AND independent near evidence.
        if (admittedAt < 0L) {
            if (evidence == Evidence.UNKNOWN) return mode;
            if (evidence == Evidence.NEAR_AFTER_UNLOCK && now - profileSince
                    < GenericKeyCarAudioMonitor.MIN_STANDALONE_DEPARTURE_CONNECTED_MS) return mode;
            admittedAt = now;
        }
        // Bound a full pause even if a head unit stays connected after parking.
        mode = !needsDistance && evidence == Evidence.UNLOCKED && now - admittedAt < MAX_PAUSE_MS
                ? Mode.PAUSED : Mode.LOW_POWER;
        return mode;
    }

    boolean saving() { return mode != Mode.NORMAL; }
    boolean paused() { return mode == Mode.PAUSED; }
    boolean recovering(long now) { return now < recoveryUntil; }
    long recoveryStartedAt() { return recoveryUntil - RECOVERY_MS; }

    /** Consume the transition once, so recurring polls cannot extend a fast scan or a probe. */
    boolean takeRecoveryStart(long now) {
        boolean started = recoveryPending && recovering(now);
        recoveryPending = false;
        return started;
    }

    long rssiInterval(long now, boolean normalDwell) {
        return rssiInterval(now, normalDwell, false);
    }

    long rssiInterval(long now, boolean normalDwell, boolean guardWeakReturn) {
        return GalaxyKeyPowerSavePolicy.connectedRssiIntervalMs(
                saving() || (normalDwell && !recovering(now)), !saving() && guardWeakReturn);
    }

    long tickDelay(long now, long normalMs, boolean ranging) {
        if (recovering(now)) return Math.min(normalMs, GalaxyKeyPowerSavePolicy.ACTIVE_TICK_INTERVAL_MS);
        if (!saving()) return normalMs;
        if (paused()) return Math.min(RECHECK_MS, Math.max(1L, admittedAt + MAX_PAUSE_MS - now));
        return ranging ? GalaxyKeyPowerSavePolicy.DRIVING_CONNECTED_RSSI_INTERVAL_MS : RECHECK_MS;
    }

    String status() {
        return paused() ? "车机蓝牙已连接 · 行车省电，已暂停钥匙扫描"
                : "车机蓝牙已连接 · 行车省电，低频监测中";
    }
}
