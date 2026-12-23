package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;

/**
 * Coordinates bounded, read-only GATT RSSI probing for paired encrypted BLE digital keys that
 * emit no legacy advertisements while idle, while isolating self-opened GATT links from official
 * vehicle-app connection state and preserving screen-off {@code awayIdle} battery discipline.
 */
final class GenericKeyProbePolicy {
    static final long PROBE_IDLE_MS = 18_000L;
    static final long PROBE_WINDOW_MS = 8_000L;
    static final long PROBE_COOLDOWN_MS = 20_000L;
    static final long PROBE_SCREEN_ON_MAX_BACKOFF_MS = 45_000L;
    static final long PROBE_SCREEN_OFF_MAX_BACKOFF_MS = 120_000L;
    static final long PROBE_MAX_CONTINUOUS_HOLD_MS = 45_000L;
    static final long PROBE_AWAY_RELEASE_HOLD_MS = 12_000L;
    // Strictly below CarProximityEngine.SIGNAL_LOSS_MS (20s) so yielding a single-slot BLE link
    // never drops in-cabin/near visit state or triggers false optimistic-return unlocks.
    static final long PROBE_NEAR_YIELD_MS = 6_000L;
    static final long SELF_PROBE_DISCONNECT_GUARD_MS = 1_800L;

    record Decision(boolean shouldProbe, String targetAddress) {
        static final Decision STOP = new Decision(false, "");

        static Decision active(String address) {
            return new Decision(true, address);
        }
    }

    private long lastSignalAtMs = -1L;
    private long probeWindowUntilMs = -1L;
    private long probeConnectedSinceMs = -1L;
    private long nextProbeAtMs = -1L;
    private int probeFailures;
    private boolean nearYieldPending;
    private String activeProbeAddress = "";
    private String guardedSelfProbeAddress = "";
    private long selfProbeGuardUntilMs = -1L;

    void reset() {
        lastSignalAtMs = -1L;
        probeWindowUntilMs = -1L;
        probeConnectedSinceMs = -1L;
        nextProbeAtMs = -1L;
        probeFailures = 0;
        nearYieldPending = false;
        activeProbeAddress = "";
        guardedSelfProbeAddress = "";
        selfProbeGuardUntilMs = -1L;
    }

    void onBroadcastSample(long nowElapsedMs) {
        lastSignalAtMs = nowElapsedMs;
        probeFailures = 0;
        nearYieldPending = false;
        probeWindowUntilMs = -1L;
        nextProbeAtMs = -1L;
    }

    void onConnectedRssiSample(long nowElapsedMs) {
        lastSignalAtMs = nowElapsedMs;
        probeFailures = 0;
    }

    void resetBackoff() {
        probeFailures = 0;
        nearYieldPending = false;
        if (probeWindowUntilMs <= 0L) {
            nextProbeAtMs = -1L;
        }
    }

    void onExternalGattActive() {
        probeWindowUntilMs = -1L;
        probeConnectedSinceMs = -1L;
        probeFailures = 0;
        nearYieldPending = false;
        nextProbeAtMs = -1L;
        activeProbeAddress = "";
    }

    void onProbeClosed(String closedAddress, long nowElapsedMs) {
        String addr = closedAddress != null && !closedAddress.isEmpty() ? closedAddress : activeProbeAddress;
        if (addr != null && !addr.isEmpty()) {
            guardedSelfProbeAddress = addr;
            selfProbeGuardUntilMs = nowElapsedMs + SELF_PROBE_DISCONNECT_GUARD_MS;
        }
        activeProbeAddress = "";
        probeConnectedSinceMs = -1L;
    }

    boolean isSelfProbeOwnedAddress(String address,
                                    boolean probeInstanceActive,
                                    String connectedRssiAddress,
                                    long nowElapsedMs) {
        if (address == null || address.isEmpty()) return false;
        if (probeInstanceActive && connectedRssiAddress != null && address.equalsIgnoreCase(connectedRssiAddress)) {
            return true;
        }
        if (!activeProbeAddress.isEmpty() && address.equalsIgnoreCase(activeProbeAddress)) {
            return true;
        }
        return selfProbeGuardUntilMs > nowElapsedMs
                && !guardedSelfProbeAddress.isEmpty()
                && address.equalsIgnoreCase(guardedSelfProbeAddress);
    }

    String filterExternalGattAddress(String rawConnectedAddress,
                                     boolean probeInstanceActive,
                                     String connectedRssiAddress,
                                     long nowElapsedMs) {
        if (rawConnectedAddress == null || rawConnectedAddress.isEmpty()) return "";
        return isSelfProbeOwnedAddress(rawConnectedAddress, probeInstanceActive, connectedRssiAddress, nowElapsedMs)
                ? "" : rawConnectedAddress;
    }

    boolean hasActiveWindow(long nowElapsedMs) {
        return probeWindowUntilMs > nowElapsedMs;
    }

    Decision evaluate(long now,
                      boolean homeSuppressed,
                      boolean carAudioConnected,
                      boolean bleRecentlySeen,
                      boolean screenOn,
                      String bondedTargetAddress,
                      boolean probeCurrentlyConnected,
                      boolean transactionBusy,
                      boolean settledAwayOrLockedFar,
                      boolean settledNearAfterUnlock) {
        String target = bondedTargetAddress == null ? "" : bondedTargetAddress.trim();
        if (homeSuppressed || carAudioConnected || bleRecentlySeen || target.isEmpty()) {
            probeWindowUntilMs = -1L;
            probeConnectedSinceMs = -1L;
            nearYieldPending = false;
            return Decision.STOP;
        }

        if (probeCurrentlyConnected) {
            if (probeConnectedSinceMs < 0L) {
                probeConnectedSinceMs = now;
            }
            probeWindowUntilMs = -1L;
            probeFailures = 0;
            nearYieldPending = false;
            long heldMs = now - probeConnectedSinceMs;
            if (!transactionBusy) {
                if (settledAwayOrLockedFar && heldMs >= PROBE_AWAY_RELEASE_HOLD_MS) {
                    probeConnectedSinceMs = -1L;
                    nextProbeAtMs = now + PROBE_COOLDOWN_MS;
                    return Decision.STOP;
                }
                if (settledNearAfterUnlock && heldMs >= PROBE_MAX_CONTINUOUS_HOLD_MS) {
                    probeConnectedSinceMs = -1L;
                    nearYieldPending = true;
                    nextProbeAtMs = now + PROBE_NEAR_YIELD_MS;
                    return Decision.STOP;
                }
            }
            activeProbeAddress = target;
            return Decision.active(target);
        }

        probeConnectedSinceMs = -1L;
        if (probeWindowUntilMs > now) {
            activeProbeAddress = target;
            return Decision.active(target);
        }
        if (probeWindowUntilMs > 0L) {
            probeWindowUntilMs = -1L;
            probeFailures = Math.min(probeFailures + 1, 4);
            long maxBackoff = screenOn ? PROBE_SCREEN_ON_MAX_BACKOFF_MS : PROBE_SCREEN_OFF_MAX_BACKOFF_MS;
            long backoff = Math.min(PROBE_COOLDOWN_MS << (probeFailures - 1), maxBackoff);
            nextProbeAtMs = now + backoff;
            return Decision.STOP;
        }

        if (now < nextProbeAtMs) {
            return Decision.STOP;
        }
        if (!nearYieldPending && lastSignalAtMs >= 0L && now - lastSignalAtMs < PROBE_IDLE_MS) {
            return Decision.STOP;
        }
        nearYieldPending = false;
        probeWindowUntilMs = now + PROBE_WINDOW_MS;
        activeProbeAddress = target;
        return Decision.active(target);
    }

    long clampTickDelayMs(long baseDelayMs, boolean probeConnected, long nowElapsedMs) {
        if (probeConnected) {
            return Math.min(baseDelayMs, GalaxyKeyPowerSavePolicy.ACTIVE_TICK_INTERVAL_MS);
        }
        if (probeWindowUntilMs > nowElapsedMs) {
            long remaining = Math.max(250L, probeWindowUntilMs - nowElapsedMs);
            return Math.min(baseDelayMs, Math.min(GalaxyKeyPowerSavePolicy.IDLE_TICK_INTERVAL_MS, remaining));
        }
        if (nearYieldPending && nextProbeAtMs > nowElapsedMs) {
            return Math.min(baseDelayMs, Math.max(250L, nextProbeAtMs - nowElapsedMs));
        }
        return baseDelayMs;
    }

    /**
     * Resolves a system-bonded target MAC for proactive read-only GATT probing. Unbonded public
     * beacons and stale rotated non-bonded RPAs return {@code ""} so background radio probes run
     * exclusively for paired keys.
     */
    @SuppressLint("MissingPermission")
    static String resolveBondedTargetAddress(BluetoothAdapter adapter, GenericKeyProfile profile) {
        if (adapter == null || !adapter.isEnabled() || profile == null || !profile.isValid()) {
            return "";
        }
        for (String candidate : profile.knownKeyAddresses()) {
            if (!BluetoothAdapter.checkBluetoothAddress(candidate)) continue;
            try {
                BluetoothDevice dev = adapter.getRemoteDevice(candidate);
                if (dev != null && dev.getBondState() == BluetoothDevice.BOND_BONDED) {
                    return GenericKeyProfile.normalizeMac(candidate);
                }
            } catch (RuntimeException ignored) {
            }
        }
        if (!profile.hasNameRule()) return "";
        try {
            var bonded = adapter.getBondedDevices();
            if (bonded == null) return "";
            String uniqueMatch = "";
            for (BluetoothDevice dev : bonded) {
                if (dev == null) continue;
                String name = GenericKeyBroadcastParser.cleanDecodedName(dev.getName());
                if (name.isEmpty() || !profile.matchesName(name)) continue;
                String norm = GenericKeyProfile.normalizeMac(dev.getAddress());
                if (norm.isEmpty()) continue;
                if (!uniqueMatch.isEmpty() && !uniqueMatch.equalsIgnoreCase(norm)) {
                    return "";
                }
                uniqueMatch = norm;
            }
            return uniqueMatch;
        } catch (RuntimeException ignored) {
            return "";
        }
    }
}
