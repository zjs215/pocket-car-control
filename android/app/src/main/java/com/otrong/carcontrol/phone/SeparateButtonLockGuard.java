package com.otrong.carcontrol.phone;

/**
 * Inferred lock-state guard for {@link GenericKeyEligibility.LockMode#SEPARATE_BUTTONS} brands
 * whose official widgets expose dedicated lock/unlock buttons without a live door-lock telemetry
 * field (e.g. Changan UNI {@code changan-v4}, BYD {@code byd-v1}, GWM {@code gwm-v1}).
 *
 * <p>Prevents four classes of false or desynchronized proximity actions observed in real-vehicle
 * diagnostics:
 * <ol>
 *   <li>Repeated "靠近解锁" dispatches while remaining in or beside an already-unlocked vehicle
 *       (in-cabin Car Audio connected or auto-lock active without an intervening lock or 25s
 *       BLE absence).</li>
 *   <li>Immediate reverse "靠近解锁" caused by departure multipath RSSI bounces within
 *       {@link #POST_LOCK_REVERSE_UNLOCK_HOLD_MS} after an automatic lock click, and symmetric
 *       reverse "离开上锁" within {@link #POST_UNLOCK_REVERSE_LOCK_HOLD_MS} after an automatic
 *       unlock click.</li>
 *   <li>Redundant repeated automatic lock clicks ({@code 离开上锁 / 离车断连上锁 / 车机蓝牙断连上锁})
 *       when the vehicle is already in {@link State#LOCKED} without an intervening unlock or
 *       corroborated in-cabin near-BLE session.</li>
 *   <li>Stale inferred-locked state and rapid failure-retry loops when the official widget
 *       explicitly rejects a lock or unlock command (e.g. {@code 指令执行失败} when a door/trunk
 *       is ajar or vehicle power is not OFF).</li>
 * </ol>
 */
final class SeparateButtonLockGuard {
    static final long POST_LOCK_REVERSE_UNLOCK_HOLD_MS = 20_000L;
    static final long POST_UNLOCK_REVERSE_LOCK_HOLD_MS = 10_000L;
    static final long MIN_REPEAT_AUTO_LOCK_COOLDOWN_MS = 45_000L;
    static final long POST_LOCK_FAILURE_RETRY_COOLDOWN_MS = 60_000L;

    enum State { UNKNOWN, UNLOCKED, LOCKED }

    enum UnlockGate {
        ALLOW,
        SKIP_ALREADY_UNLOCKED_IN_CABIN,
        SKIP_ALREADY_UNLOCKED,
        WAIT_POST_LOCK_STABILIZE
    }

    enum LockGate {
        ALLOW,
        SKIP_ALREADY_LOCKED,
        WAIT_POST_UNLOCK_STABILIZE,
        WAIT_AFTER_OFFICIAL_LOCK_FAILURE
    }

    private State state = State.UNKNOWN;
    private long lastAutoLockDispatchedWallMs = 0L;
    private long lastAutoUnlockDispatchedWallMs = 0L;
    private long lastLockFailureWallMs = 0L;
    private boolean rearmedNearSinceLockFailure = false;

    void reset() {
        state = State.UNKNOWN;
        lastAutoLockDispatchedWallMs = 0L;
        lastAutoUnlockDispatchedWallMs = 0L;
        lastLockFailureWallMs = 0L;
        rearmedNearSinceLockFailure = false;
    }

    State state() {
        return state;
    }

    long lastAutoLockDispatchedWallMs() {
        return lastAutoLockDispatchedWallMs;
    }

    long lastAutoUnlockDispatchedWallMs() {
        return lastAutoUnlockDispatchedWallMs;
    }

    void observeConfirmedAbsence(boolean engineInferredLocked) {
        if (engineInferredLocked) {
            state = State.LOCKED;
        }
    }

    void observeNearVehiclePresence(boolean sustainedInCabinWithNearBle) {
        if (lastLockFailureWallMs > 0L) {
            rearmedNearSinceLockFailure = true;
        }
        if (sustainedInCabinWithNearBle && state == State.LOCKED) {
            state = State.UNLOCKED;
            lastAutoLockDispatchedWallMs = 0L;
        }
    }

    void onAutoLockDispatched(long dispatchedWallMs, boolean clicked) {
        state = State.LOCKED;
        lastAutoUnlockDispatchedWallMs = 0L;
        lastLockFailureWallMs = 0L;
        rearmedNearSinceLockFailure = false;
        if (clicked && dispatchedWallMs > 0L) {
            lastAutoLockDispatchedWallMs = dispatchedWallMs;
        }
    }

    void onAutoUnlockDispatched() {
        onAutoUnlockDispatched(0L);
    }

    void onAutoUnlockDispatched(long dispatchedWallMs) {
        state = State.UNLOCKED;
        lastAutoLockDispatchedWallMs = 0L;
        lastAutoUnlockDispatchedWallMs = dispatchedWallMs > 0L ? dispatchedWallMs : 0L;
        lastLockFailureWallMs = 0L;
        rearmedNearSinceLockFailure = false;
    }

    void onManualControl(ControlDirection direction) {
        if (direction == ControlDirection.LOCK) {
            state = State.LOCKED;
            lastAutoLockDispatchedWallMs = 0L;
            lastAutoUnlockDispatchedWallMs = 0L;
            lastLockFailureWallMs = 0L;
            rearmedNearSinceLockFailure = false;
        } else if (direction == ControlDirection.UNLOCK) {
            state = State.UNLOCKED;
            lastAutoLockDispatchedWallMs = 0L;
            lastAutoUnlockDispatchedWallMs = 0L;
            lastLockFailureWallMs = 0L;
            rearmedNearSinceLockFailure = false;
        }
    }

    void onOfficialControlFailure(ControlDirection failedDirection) {
        onOfficialControlFailure(failedDirection, 0L);
    }

    void onOfficialControlFailure(ControlDirection failedDirection, long failedWallMs) {
        if (failedDirection == ControlDirection.LOCK) {
            state = State.UNLOCKED;
            lastAutoLockDispatchedWallMs = 0L;
            lastLockFailureWallMs = failedWallMs > 0L ? failedWallMs : 0L;
            rearmedNearSinceLockFailure = false;
        } else if (failedDirection == ControlDirection.UNLOCK) {
            if (state == State.UNLOCKED) {
                state = State.LOCKED;
            }
            lastAutoUnlockDispatchedWallMs = 0L;
        }
    }

    UnlockGate evaluateUnlock(boolean engineInferredLocked,
                              boolean carAudioConnected,
                              boolean autoLockActive,
                              boolean quickRelock,
                              long nowWallMs) {
        observeConfirmedAbsence(engineInferredLocked);
        if (state == State.UNLOCKED && !quickRelock) {
            if (carAudioConnected) {
                return UnlockGate.SKIP_ALREADY_UNLOCKED_IN_CABIN;
            }
            if (autoLockActive) {
                return UnlockGate.SKIP_ALREADY_UNLOCKED;
            }
        }
        if (lastAutoLockDispatchedWallMs > 0L
                && nowWallMs >= lastAutoLockDispatchedWallMs
                && (nowWallMs - lastAutoLockDispatchedWallMs) < POST_LOCK_REVERSE_UNLOCK_HOLD_MS) {
            return UnlockGate.WAIT_POST_LOCK_STABILIZE;
        }
        return UnlockGate.ALLOW;
    }

    LockGate evaluateLock(boolean engineInferredLocked,
                          boolean autoUnlockActive,
                          long nowWallMs) {
        observeConfirmedAbsence(engineInferredLocked);
        if (lastLockFailureWallMs > 0L
                && !rearmedNearSinceLockFailure
                && nowWallMs >= lastLockFailureWallMs
                && (nowWallMs - lastLockFailureWallMs) < POST_LOCK_FAILURE_RETRY_COOLDOWN_MS) {
            return LockGate.WAIT_AFTER_OFFICIAL_LOCK_FAILURE;
        }
        if (lastAutoUnlockDispatchedWallMs > 0L
                && nowWallMs >= lastAutoUnlockDispatchedWallMs
                && (nowWallMs - lastAutoUnlockDispatchedWallMs) < POST_UNLOCK_REVERSE_LOCK_HOLD_MS) {
            return LockGate.WAIT_POST_UNLOCK_STABILIZE;
        }
        if (state == State.LOCKED) {
            boolean inRepeatLockCooldown = lastAutoLockDispatchedWallMs > 0L
                    && nowWallMs >= lastAutoLockDispatchedWallMs
                    && (nowWallMs - lastAutoLockDispatchedWallMs) < MIN_REPEAT_AUTO_LOCK_COOLDOWN_MS;
            if (autoUnlockActive || inRepeatLockCooldown) {
                return LockGate.SKIP_ALREADY_LOCKED;
            }
        }
        return LockGate.ALLOW;
    }
}
