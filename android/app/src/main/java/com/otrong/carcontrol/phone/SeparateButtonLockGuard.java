package com.otrong.carcontrol.phone;

/**
 * Inferred lock-state guard for {@link GenericKeyEligibility.LockMode#SEPARATE_BUTTONS} brands
 * whose official widgets expose dedicated lock/unlock buttons without a live door-lock telemetry
 * field (e.g. Changan UNI {@code changan-v4}, BYD {@code byd-v1}, GWM {@code gwm-v1}).
 *
 * <p>Prevents three classes of false or desynchronized proximity actions observed in real-vehicle
 * diagnostics:
 * <ol>
 *   <li>Repeated "靠近解锁" dispatches while remaining in or beside an already-unlocked vehicle
 *       (in-cabin Car Audio connected or auto-lock active without an intervening lock or 25s
 *       BLE absence).</li>
 *   <li>Immediate reverse "靠近解锁" caused by departure multipath RSSI bounces within
 *       {@link #POST_LOCK_REVERSE_UNLOCK_HOLD_MS} after an automatic lock click.</li>
 *   <li>Stale inferred-locked state when the official widget explicitly rejects a lock or unlock
 *       command (e.g. {@code 指令执行失败} when a door/trunk is ajar or vehicle power is not OFF).</li>
 * </ol>
 */
final class SeparateButtonLockGuard {
    static final long POST_LOCK_REVERSE_UNLOCK_HOLD_MS = 20_000L;

    enum State { UNKNOWN, UNLOCKED, LOCKED }

    enum UnlockGate {
        ALLOW,
        SKIP_ALREADY_UNLOCKED_IN_CABIN,
        SKIP_ALREADY_UNLOCKED,
        WAIT_POST_LOCK_STABILIZE
    }

    private State state = State.UNKNOWN;
    private long lastAutoLockDispatchedWallMs = 0L;

    void reset() {
        state = State.UNKNOWN;
        lastAutoLockDispatchedWallMs = 0L;
    }

    State state() {
        return state;
    }

    long lastAutoLockDispatchedWallMs() {
        return lastAutoLockDispatchedWallMs;
    }

    void observeConfirmedAbsence(boolean engineInferredLocked) {
        if (engineInferredLocked) {
            state = State.LOCKED;
        }
    }

    void onAutoLockDispatched(long dispatchedWallMs, boolean clicked) {
        state = State.LOCKED;
        if (clicked && dispatchedWallMs > 0L) {
            lastAutoLockDispatchedWallMs = dispatchedWallMs;
        }
    }

    void onAutoUnlockDispatched() {
        state = State.UNLOCKED;
        lastAutoLockDispatchedWallMs = 0L;
    }

    void onManualControl(ControlDirection direction) {
        if (direction == ControlDirection.LOCK) {
            state = State.LOCKED;
            lastAutoLockDispatchedWallMs = 0L;
        } else if (direction == ControlDirection.UNLOCK) {
            state = State.UNLOCKED;
            lastAutoLockDispatchedWallMs = 0L;
        }
    }

    void onOfficialControlFailure(ControlDirection failedDirection) {
        if (failedDirection == ControlDirection.LOCK) {
            state = State.UNLOCKED;
            lastAutoLockDispatchedWallMs = 0L;
        } else if (failedDirection == ControlDirection.UNLOCK) {
            if (state == State.UNLOCKED) {
                state = State.LOCKED;
            }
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
}
