package com.otrong.carcontrol.phone;

import android.bluetooth.le.ScanCallback;

import java.util.ArrayDeque;

/** Evaluates BLE scan health, failure recovery intensity, and screen-on rescan throttling. */
final class GalaxyKeyScanHealthPolicy {
    enum Action { NONE, RESTART, HARD_RESET }

    static final long STALE_CALLBACK_MS = 30_000L;
    static final long SCREEN_ON_RECOVERY_STALE_MS = 60_000L;
    static final long IDLE_BACKOFF_STALE_MS = 180_000L;
    static final long DEEP_IDLE_STALE_MS = 15 * 60_000L;
    static final long INTERACTIVE_STALE_CALLBACK_MS = 8_000L;
    static final long RESTART_THROTTLE_MS = 25_000L;
    static final long INTERACTIVE_FORCE_THROTTLE_MS = 8_000L;
    static final int HARD_RESET_AFTER_RESTARTS = 2;
    static final int DEEP_IDLE_AFTER_RESTARTS = 4;

    static final long HARD_RESET_RETRY_MS = 3_000L;
    static final long NORMAL_RETRY_MS = 1_800L;
    static final long TOO_FREQUENT_RETRY_MS = 6_500L;

    static final class StartBudget {
        private static final long WINDOW_MS = 30_000L;
        private static final long MIN_GAP_MS = 1_000L;
        private static final int MAX_STARTS = 4;
        private final ArrayDeque<Long> starts = new ArrayDeque<>(MAX_STARTS);

        long nextStartAt(long now) {
            while (!starts.isEmpty() && now - starts.getFirst() >= WINDOW_MS) starts.removeFirst();
            if (starts.isEmpty()) return now;
            long next = Math.max(now, starts.getLast() + MIN_GAP_MS);
            return starts.size() >= MAX_STARTS ? Math.max(next, starts.getFirst() + WINDOW_MS) : next;
        }

        void started(long now) { starts.addLast(now); }
    }

    /** Temporarily boosts balanced scans to fast mode on generic Geely hints or unconfirmed reconnects. */
    static final class DiscoveryBoost {
        static final long DURATION_MS = 6_000L;
        static final long HINT_COOLDOWN_MS = 25_000L;
        static final long RECONNECT_COOLDOWN_MS = 12_000L;

        private long boostUntilMs;
        private long lastHintBoostAtMs = -1L;
        private long lastReconnectBoostAtMs = -1L;

        boolean onDiscoveryHint(long nowMs, boolean waitingForOwnSignal, boolean fastOrPinned) {
            if (!waitingForOwnSignal || fastOrPinned) return false;
            if (lastHintBoostAtMs >= 0L && nowMs >= lastHintBoostAtMs
                    && nowMs - lastHintBoostAtMs < HINT_COOLDOWN_MS) {
                return false;
            }
            lastHintBoostAtMs = nowMs;
            boostUntilMs = Math.max(boostUntilMs, nowMs + DURATION_MS);
            return true;
        }

        boolean onMatchedReconnect(long nowMs, boolean waitingForOwnSignal, boolean hasCandidate,
                                   boolean fastOrPinned) {
            if (!waitingForOwnSignal || hasCandidate || fastOrPinned) return false;
            if (lastReconnectBoostAtMs >= 0L && nowMs >= lastReconnectBoostAtMs
                    && nowMs - lastReconnectBoostAtMs < RECONNECT_COOLDOWN_MS) {
                return false;
            }
            lastReconnectBoostAtMs = nowMs;
            boostUntilMs = Math.max(boostUntilMs, nowMs + DURATION_MS);
            return true;
        }

        boolean active(long nowMs) {
            return boostUntilMs > 0L && nowMs < boostUntilMs;
        }

        long boostUntilMs() {
            return boostUntilMs;
        }

        void clearWindow() {
            boostUntilMs = 0L;
        }

        void reset() {
            boostUntilMs = 0L;
            lastHintBoostAtMs = -1L;
            lastReconnectBoostAtMs = -1L;
        }
    }

    private GalaxyKeyScanHealthPolicy() {}

    static boolean requiresHardReset(int errorCode) {
        return errorCode == ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED
                || errorCode == ScanCallback.SCAN_FAILED_INTERNAL_ERROR
                || errorCode == ScanCallback.SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES;
    }

    static long retryDelayMs(int errorCode) {
        if (errorCode == ScanCallback.SCAN_FAILED_SCANNING_TOO_FREQUENTLY) return TOO_FREQUENT_RETRY_MS;
        return requiresHardReset(errorCode) ? HARD_RESET_RETRY_MS : NORMAL_RETRY_MS;
    }

    static boolean shouldRecoverOnScreenOn(boolean scanning,
                                           long nowMs,
                                           long scanStartedAtMs,
                                           long lastCallbackAtMs) {
        if (!scanning) return true;
        long lastEvidenceAtMs = Math.max(scanStartedAtMs, lastCallbackAtMs);
        return lastEvidenceAtMs <= 0L
                || nowMs < lastEvidenceAtMs
                || (nowMs - lastEvidenceAtMs) >= SCREEN_ON_RECOVERY_STALE_MS;
    }

    static boolean shouldRecoverOnDozeExit(boolean deviceIdleMode,
                                           boolean scanning,
                                           long nowMs,
                                           long scanStartedAtMs,
                                           long lastCallbackAtMs) {
        return !deviceIdleMode && shouldRecoverOnScreenOn(scanning, nowMs, scanStartedAtMs, lastCallbackAtMs);
    }

    static Action evaluate(boolean scanning, boolean connectedRssiActive,
                           boolean interactive, boolean forceInteractive,
                           long nowMs, long scanStartedAtMs,
                           long lastCallbackAtMs, long lastRestartAtMs,
                           int consecutiveStaleRestarts) {
        return evaluate(scanning, connectedRssiActive, false, interactive, forceInteractive, false,
                nowMs, scanStartedAtMs, lastCallbackAtMs, lastRestartAtMs, consecutiveStaleRestarts);
    }

    static Action evaluate(boolean scanning, boolean connectedRssiActive,
                           boolean homeSuppressed,
                           boolean interactive, boolean forceInteractive,
                           long nowMs, long scanStartedAtMs,
                           long lastCallbackAtMs, long lastRestartAtMs,
                           int consecutiveStaleRestarts) {
        return evaluate(scanning, connectedRssiActive, homeSuppressed, interactive, forceInteractive, false,
                nowMs, scanStartedAtMs, lastCallbackAtMs, lastRestartAtMs, consecutiveStaleRestarts);
    }

    static Action evaluate(boolean scanning, boolean connectedRssiActive,
                           boolean homeSuppressed,
                           boolean interactive, boolean forceInteractive,
                           boolean interactiveAwayBackoff,
                           long nowMs, long scanStartedAtMs,
                           long lastCallbackAtMs, long lastRestartAtMs,
                           int consecutiveStaleRestarts) {
        if (!scanning || connectedRssiActive || (homeSuppressed && !forceInteractive)) return Action.NONE;
        long lastEvidenceAtMs = Math.max(scanStartedAtMs, lastCallbackAtMs);
        boolean deepIdle = consecutiveStaleRestarts >= DEEP_IDLE_AFTER_RESTARTS;
        boolean idleBackedOff = interactiveAwayBackoff || consecutiveStaleRestarts >= HARD_RESET_AFTER_RESTARTS;
        long backoffWindowMs = deepIdle ? DEEP_IDLE_STALE_MS : IDLE_BACKOFF_STALE_MS;
        long staleMs;
        if (forceInteractive) {
            staleMs = INTERACTIVE_STALE_CALLBACK_MS;
        } else if (deepIdle) {
            staleMs = DEEP_IDLE_STALE_MS;
        } else if (idleBackedOff) {
            staleMs = IDLE_BACKOFF_STALE_MS;
        } else if (interactive) {
            staleMs = INTERACTIVE_STALE_CALLBACK_MS;
        } else {
            staleMs = STALE_CALLBACK_MS;
        }
        if (lastEvidenceAtMs <= 0L || nowMs - lastEvidenceAtMs < staleMs) return Action.NONE;

        long throttleMs = forceInteractive
                ? INTERACTIVE_FORCE_THROTTLE_MS
                : (idleBackedOff ? backoffWindowMs : RESTART_THROTTLE_MS);
        if (lastRestartAtMs > 0L && nowMs - lastRestartAtMs < throttleMs) return Action.NONE;

        if (forceInteractive) return Action.HARD_RESET;
        return ((consecutiveStaleRestarts + 1) % HARD_RESET_AFTER_RESTARTS) == 0
                ? Action.HARD_RESET : Action.RESTART;
    }
}
