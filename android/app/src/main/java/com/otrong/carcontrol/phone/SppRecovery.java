package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;

final class SppRecovery {
    enum Decision { STOPPED, WAIT_PERMISSION, WAIT_BLUETOOTH, RESTART, HEALTHY }

    static final long INITIAL_LISTENER_BACKOFF_MS = 1_500L;
    static final long MAX_LISTENER_BACKOFF_MS = 60_000L;
    static final long LISTENER_STABLE_WINDOW_MS = 1_200L;
    static final long USER_PRESENT_RETRY_COOLDOWN_MS = 15_000L;
    static final int CONSECUTIVE_FAILURE_GUIDANCE_THRESHOLD = 3;

    static Decision decide(boolean enabled, boolean permission, boolean bluetooth, boolean threadAlive) {
        return decide(enabled, permission, bluetooth, threadAlive, true);
    }

    static Decision decide(boolean enabled, boolean permission, boolean bluetooth,
                           boolean secureAlive, boolean compatAlive) {
        if (!enabled) return Decision.STOPPED;
        if (!permission) return Decision.WAIT_PERMISSION;
        if (!bluetooth) return Decision.WAIT_BLUETOOTH;
        return secureAlive && compatAlive ? Decision.HEALTHY : Decision.RESTART;
    }

    static boolean resumeService(boolean enabled, boolean running, boolean permission) {
        return enabled && !running && permission;
    }

    /**
     * Exponential backoff delay for consecutive RFCOMM bind/accept failures
     * (e.g. HarmonyOS API 36 / Android watch dual-listener {@code IOException} loops):
     * 1.5s -> 3s -> 6s -> 12s -> 24s -> 48s -> 60s (capped).
     */
    static long listenerRetryDelayMs(int consecutiveFailures) {
        if (consecutiveFailures <= 1) return INITIAL_LISTENER_BACKOFF_MS;
        int shift = Math.min(consecutiveFailures - 1, 6);
        long candidate = INITIAL_LISTENER_BACKOFF_MS << shift;
        return Math.min(MAX_LISTENER_BACKOFF_MS, candidate);
    }

    /**
     * Combines secure + compat RFCOMM failure counts into a unified dual-listener failure round
     * so parallel startup failures on both sockets count as 1 round instead of double-counting.
     */
    static int combinedDualListenerFailureStreak(int secureFailures, int compatFailures, boolean bothThreadsActive) {
        int s = Math.max(0, secureFailures);
        int c = Math.max(0, compatFailures);
        if (bothThreadsActive) {
            if (s > 0 && c > 0) return Math.min(s, c);
            return (s > 0 || c > 0) ? 1 : 0;
        }
        return Math.max(s, c);
    }

    static String listenerFailedReason(int consecutiveFailures) {
        if (consecutiveFailures >= CONSECUTIVE_FAILURE_GUIDANCE_THRESHOLD) {
            return "监听连续失败，请检查蓝牙开关与附近设备权限（必要时重开蓝牙）";
        }
        return "监听失效，正在退避重试";
    }

    static String permissionRevokedReason(int consecutiveFailures) {
        if (consecutiveFailures >= CONSECUTIVE_FAILURE_GUIDANCE_THRESHOLD) {
            return "权限受限连续失败，请在系统设置检查附近设备权限并重开蓝牙";
        }
        return "权限已收回，请允许附近设备";
    }

    static String listenerFailedDiagnosticCode(int consecutiveFailures) {
        return consecutiveFailures >= CONSECUTIVE_FAILURE_GUIDANCE_THRESHOLD
                ? "listener_failed_backoff"
                : "listener_failed";
    }

    static boolean shouldResetBackoffOnBroadcast(String action, int bluetoothAdapterState) {
        if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) return true;
        return BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)
                && bluetoothAdapterState == BluetoothAdapter.STATE_ON;
    }

    static boolean shouldWakeBackoffOnUserPresent(long nowElapsedMs, long lastWakeElapsedMs, int maxConsecutiveFailures) {
        if (maxConsecutiveFailures <= 0) return false;
        if (lastWakeElapsedMs <= 0L) return true;
        return (nowElapsedMs - lastWakeElapsedMs) >= USER_PRESENT_RETRY_COOLDOWN_MS;
    }
}
