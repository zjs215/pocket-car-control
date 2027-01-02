package com.otrong.carcontrol.phone;

import android.bluetooth.le.ScanSettings;

/** Controls background power saving when away from the vehicle (screen-off or sustained screen-on), at home on Wi-Fi, or driving. */
final class GalaxyKeyPowerSavePolicy {
    static final long AWAY_IDLE_DELAY_MS = 180_000L;
    static final long INTERACTIVE_AWAY_IDLE_DELAY_MS = 120_000L;
    static final long AWAY_TICK_INTERVAL_MS = 15_000L;
    static final long HOME_TICK_INTERVAL_MS = 15_000L;
    static final long IDLE_TICK_INTERVAL_MS = 2_500L;
    static final long ACTIVE_TICK_INTERVAL_MS = 500L;
    static final long DRIVING_NEAR_DWELL_MS = 60_000L;
    static final long FRESH_KEY_CONNECTION_RANGING_MS = 15_000L;
    static final long NORMAL_CONNECTED_RSSI_INTERVAL_MS = 500L;
    // Between far and near, a fresh weak seed can still lead to a short return.
    static final long GUARDED_CONNECTED_RSSI_INTERVAL_MS = 1_000L;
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

    static boolean isInteractiveAwayIdle(boolean screenOn, boolean connectedOrLinkActive,
                                         boolean pendingProposal, long lastVehicleActivityAtMs,
                                         long screenOnSinceMs, long nowMs) {
        if (!screenOn || connectedOrLinkActive || pendingProposal) return false;
        if (screenOnSinceMs <= 0L || nowMs < screenOnSinceMs
                || nowMs - screenOnSinceMs < INTERACTIVE_AWAY_IDLE_DELAY_MS) {
            return false;
        }
        return lastVehicleActivityAtMs <= 0L
                || (nowMs >= lastVehicleActivityAtMs
                        && nowMs - lastVehicleActivityAtMs >= INTERACTIVE_AWAY_IDLE_DELAY_MS);
    }

    /**
     * Returns {@code true} when the screen is off, no proximity action/lock verification is
     * pending, and no automatic unlock/lock action can trigger (either because only the manual
     * near-vehicle notification is enabled, or because all enabled automatic plans are currently
     * paused while the vehicle charging gun is plugged in). Allows releasing the CPU wake lock and
     * pausing 500ms connected-RSSI polling until the screen turns on or the vehicle is unplugged.
     */
    static boolean isScreenOffPassiveStandby(boolean screenOn,
                                             boolean pendingProposal,
                                             boolean hasActiveAutoAction,
                                             boolean allAutoPlansPausedByPlug) {
        return isPassiveStandby(screenOn, pendingProposal, hasActiveAutoAction, allAutoPlansPausedByPlug, false);
    }

    static boolean isPassiveStandby(boolean screenOn,
                                    boolean pendingProposal,
                                    boolean hasActiveAutoAction,
                                    boolean allAutoPlansPausedByPlug,
                                    boolean allAutoPlansSuppressedAtPlace) {
        if (pendingProposal) return false;
        if (allAutoPlansSuppressedAtPlace) return true;
        return !screenOn && (!hasActiveAutoAction || allAutoPlansPausedByPlug);
    }

    static boolean isScreenOffConnectedDwell(boolean screenOn,
                                             boolean connectedRssiActive,
                                             boolean pendingProposal,
                                             long screenOffSinceMs,
                                             long nowMs) {
        return isScreenOffConnectedDwell(
                screenOn,
                connectedRssiActive,
                pendingProposal,
                false,
                false,
                screenOffSinceMs,
                screenOffSinceMs,
                nowMs);
    }

    /**
     * Returns {@code true} when the phone remains BLE-connected to the vehicle while screen-off
     * for at least {@link #DRIVING_NEAR_DWELL_MS} (60s) with no pending unlock/lock proposal and
     * no active approaching trend, relaxing 500ms connected-RSSI and evaluation ticks to
     * {@link #DRIVING_CONNECTED_RSSI_INTERVAL_MS} (2s). A fresh weak return between far and
     * near uses {@link #GUARDED_CONNECTED_RSSI_INTERVAL_MS} (1s) during this dwell instead.
     *
     * <p>When infotainment car-audio is disconnected (approaching a parked car after the phone
     * screen has already been off for minutes), preserves {@link #FRESH_KEY_CONNECTION_RANGING_MS}
     * (15s) of normal 500ms ranging from each fresh trusted key connection and immediately
     * re-accelerates back to 500ms whenever a subsequent unlock approaching trend appears.
     */
    static boolean isScreenOffConnectedDwell(boolean screenOn,
                                             boolean connectedRssiActive,
                                             boolean pendingProposal,
                                             boolean carAudioConnected,
                                             boolean approachingUnlock,
                                             long screenOffSinceMs,
                                             long keyConnectedSinceMs,
                                             long nowMs) {
        if (screenOn || !connectedRssiActive || pendingProposal || approachingUnlock) return false;
        if (screenOffSinceMs <= 0L || nowMs < screenOffSinceMs
                || nowMs - screenOffSinceMs < DRIVING_NEAR_DWELL_MS) {
            return false;
        }
        if (!carAudioConnected) {
            if (keyConnectedSinceMs <= 0L || nowMs < keyConnectedSinceMs
                    || nowMs - keyConnectedSinceMs < FRESH_KEY_CONNECTION_RANGING_MS) {
                return false;
            }
        }
        return true;
    }

    /**
     * Keeps hardware-filtered BLE scanning in {@link ScanSettings#SCAN_MODE_BALANCED} (instead of
     * {@link ScanSettings#SCAN_MODE_LOW_POWER}) when outdoors away from home Wi-Fi with automatic
     * proximity unlock active while the screen is off. CPU evaluation ticks still relax to 15s and
     * no CPU wake lock is held, preventing HyperOS/MIUI background low-power scan throttling from
     * missing door-side vehicle advertisements while keeping home/plug-paused standby in LOW_POWER.
     */
    static boolean shouldKeepBalancedForScreenOffUnlock(boolean screenOn,
                                                        boolean homeSuppressed,
                                                        boolean passiveStandby,
                                                        boolean connectedDwell,
                                                        boolean autoUnlockActive) {
        return !screenOn && !homeSuppressed && !passiveStandby && !connectedDwell && autoUnlockActive;
    }

    static int desiredScanMode(boolean fast, boolean homeSuppressed) {
        return desiredScanMode(fast, homeSuppressed, false, false);
    }

    static int desiredScanMode(boolean fast, boolean homeSuppressed, boolean awayIdle) {
        return desiredScanMode(fast, homeSuppressed, awayIdle, false);
    }

    static int desiredScanMode(boolean fast,
                               boolean homeSuppressed,
                               boolean lowPowerStandby,
                               boolean keepBalancedForScreenOffUnlock) {
        if (fast) return ScanSettings.SCAN_MODE_LOW_LATENCY;
        if (homeSuppressed) return ScanSettings.SCAN_MODE_LOW_POWER;
        if (lowPowerStandby && !keepBalancedForScreenOffUnlock) return ScanSettings.SCAN_MODE_LOW_POWER;
        return ScanSettings.SCAN_MODE_BALANCED;
    }

    static long tickIntervalMs(boolean activeRanging, boolean awayIdle) {
        return tickIntervalMs(activeRanging, awayIdle, false, false);
    }

    static long tickIntervalMs(boolean activeRanging, boolean awayIdle, boolean homeSuppressed) {
        return tickIntervalMs(activeRanging, awayIdle, homeSuppressed, false);
    }

    static long tickIntervalMs(boolean activeRanging, boolean awayIdle, boolean homeSuppressed, boolean connectedDwell) {
        if (activeRanging) {
            return connectedDwell ? DRIVING_CONNECTED_RSSI_INTERVAL_MS : ACTIVE_TICK_INTERVAL_MS;
        }
        if (homeSuppressed) return HOME_TICK_INTERVAL_MS;
        return awayIdle ? AWAY_TICK_INTERVAL_MS : IDLE_TICK_INTERVAL_MS;
    }

    // Keep the original 15, 17, 19, 21 ... second samples. Inserting two intermediate
    // reads costs less than a fast scan and avoids moving the next two-second window.
    static boolean bridgeFreshConnection(long connectedAt, long now) {
        if (connectedAt < 0L || now < connectedAt) return false;
        long age = now - connectedAt;
        return age >= FRESH_KEY_CONNECTION_RANGING_MS
                && age < FRESH_KEY_CONNECTION_RANGING_MS + 2 * DRIVING_CONNECTED_RSSI_INTERVAL_MS;
    }

    static long connectedRssiIntervalMs(boolean sustainedNearInCar) {
        return connectedRssiIntervalMs(sustainedNearInCar, false);
    }

    static long connectedRssiIntervalMs(boolean dwell, boolean guardWeakReturn) {
        if (!dwell) return NORMAL_CONNECTED_RSSI_INTERVAL_MS;
        return guardWeakReturn ? GUARDED_CONNECTED_RSSI_INTERVAL_MS : DRIVING_CONNECTED_RSSI_INTERVAL_MS;
    }

    /**
     * Preserves the 15s {@link #HOME_TICK_INTERVAL_MS} while indoors away from the vehicle
     * (including zero-timer {@code autoConnect = true} passive whitelist standby), while clamping
     * active or mid-handshake key connections under smart {@code HOME} Wi-Fi down to
     * {@code connectedPollIntervalMs} (2s) or the pending handshake timeout. This keeps
     * {@code sampleFresh()} alive (preventing permanent "车机信号 · 等待测距") and feeds
     * {@link NetworkProximityArbiter} within its 5s approach window so garage/courtyard approaches
     * can exit {@code HOME}.
     */
    static long clampHomeConnectedRangingDelayMs(long baseDelayMs,
                                                 boolean homeSuppressed,
                                                 boolean externalKeyLinkActive,
                                                 boolean connectedRssiConnected,
                                                 long connectedPollIntervalMs,
                                                 long nonPassiveHandshakeDelayMs) {
        if (!homeSuppressed) return baseDelayMs;
        long clamped = baseDelayMs;
        if (connectedRssiConnected) {
            long pollMs = connectedPollIntervalMs > 0L
                    ? connectedPollIntervalMs
                    : DRIVING_CONNECTED_RSSI_INTERVAL_MS;
            clamped = Math.min(clamped, Math.max(ACTIVE_TICK_INTERVAL_MS, pollMs));
        } else if (nonPassiveHandshakeDelayMs > 0L) {
            clamped = Math.min(clamped, Math.max(250L, nonPassiveHandshakeDelayMs));
        } else if (externalKeyLinkActive) {
            clamped = Math.min(clamped, DRIVING_CONNECTED_RSSI_INTERVAL_MS);
        }
        return clamped;
    }
}
