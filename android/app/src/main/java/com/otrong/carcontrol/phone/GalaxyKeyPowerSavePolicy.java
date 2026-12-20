package com.otrong.carcontrol.phone;

import android.bluetooth.le.ScanSettings;

/** Controls background power saving when away from the vehicle with screen off, at home on Wi-Fi, or driving. */
final class GalaxyKeyPowerSavePolicy {
    static final long AWAY_IDLE_DELAY_MS = 180_000L;
    static final long AWAY_TICK_INTERVAL_MS = 15_000L;
    static final long HOME_TICK_INTERVAL_MS = 15_000L;
    static final long IDLE_TICK_INTERVAL_MS = 2_500L;
    static final long ACTIVE_TICK_INTERVAL_MS = 500L;
    static final long DRIVING_NEAR_DWELL_MS = 60_000L;
    static final long NORMAL_CONNECTED_RSSI_INTERVAL_MS = 500L;
    static final long DRIVING_CONNECTED_RSSI_INTERVAL_MS = 2_000L;

    private GalaxyKeyPowerSavePolicy() {}

    static boolean isAwayIdle(boolean screenOn, boolean connectedRssiActive,
                              boolean pendingProposal, long lastVehicleActivityAtMs,
                              long screenOffSinceMs, long nowMs) {
        if (screenOn || connectedRssiActive || pendingProposal) return false;
        if (screenOffSinceMs <= 0L || nowMs < screenOffSinceMs
                || nowMs - screenOffSinceMs < AWAY_IDLE_DELAY_MS) {
            return false;
        }
        return lastVehicleActivityAtMs <= 0L
                || (nowMs >= lastVehicleActivityAtMs && nowMs - lastVehicleActivityAtMs >= AWAY_IDLE_DELAY_MS);
    }

    static int desiredScanMode(boolean fast, boolean homeSuppressed) {
        if (fast) return ScanSettings.SCAN_MODE_LOW_LATENCY;
        return homeSuppressed ? ScanSettings.SCAN_MODE_LOW_POWER : ScanSettings.SCAN_MODE_BALANCED;
    }

    static long tickIntervalMs(boolean activeRanging, boolean awayIdle) {
        return tickIntervalMs(activeRanging, awayIdle, false);
    }

    static long tickIntervalMs(boolean activeRanging, boolean awayIdle, boolean homeSuppressed) {
        if (activeRanging) return ACTIVE_TICK_INTERVAL_MS;
        if (homeSuppressed) return HOME_TICK_INTERVAL_MS;
        return awayIdle ? AWAY_TICK_INTERVAL_MS : IDLE_TICK_INTERVAL_MS;
    }

    static long connectedRssiIntervalMs(boolean sustainedNearInCar) {
        return sustainedNearInCar ? DRIVING_CONNECTED_RSSI_INTERVAL_MS : NORMAL_CONNECTED_RSSI_INTERVAL_MS;
    }
}
