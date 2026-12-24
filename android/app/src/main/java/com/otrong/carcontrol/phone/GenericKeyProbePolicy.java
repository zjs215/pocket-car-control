package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;

/**
 * Coordinates dual-mode, read-only GATT RSSI probing for paired encrypted BLE digital keys that
 * emit no legacy advertisements while idle:
 * <ul>
 *   <li>{@link Mode#DIRECT_FAST} ({@code autoConnect = false}) opens a bounded fast-connect window
 *       on wake triggers (screen on, leaving home Wi-Fi, car audio disconnect, cold start, or
 *       post-yield reconnect) for 1–3s door-side acquisition.</li>
 *   <li>{@link Mode#PASSIVE_STANDBY} ({@code autoConnect = true}) offloads the bonded key's
 *       identity/IRK to the Bluetooth controller whitelist during screen-off away idle or smart
 *       {@code NetworkProximityArbiter.HOME} suppression with zero CPU wake polling.</li>
 * </ul>
 * Keys already observed emitting legacy BLE advertisements stay zero-connect while away/home so
 * background power discipline from HyperOS optimization (PR #360) is preserved.
 */
final class GenericKeyProbePolicy {
    static final long PROBE_IDLE_MS = 18_000L;
    static final long PROBE_WINDOW_MS = 10_000L;
    static final long PROBE_COOLDOWN_MS = 20_000L;
    static final long PROBE_MAX_CONTINUOUS_HOLD_MS = 60_000L;
    static final long PROBE_AWAY_RELEASE_HOLD_MS = 12_000L;
    // Strictly below CarProximityEngine.SIGNAL_LOSS_MS (20s) so yielding a single-slot BLE link
    // never drops in-cabin/near visit state while letting OEM PEPS grab the slot for ignition.
    static final long PROBE_NEAR_YIELD_MS = 2_500L;
    static final long PROBE_POST_UNLOCK_YIELD_MS = 2_500L;
    static final long SELF_PROBE_DISCONNECT_GUARD_MS = 1_800L;

    enum Mode { NONE, DIRECT_FAST, PASSIVE_STANDBY }

    record Decision(boolean shouldProbe, String targetAddress, Mode mode) {
        static final Decision STOP = new Decision(false, "", Mode.NONE);

        static Decision direct(String address) {
            return new Decision(true, address, Mode.DIRECT_FAST);
        }

        static Decision passive(String address) {
            return new Decision(true, address, Mode.PASSIVE_STANDBY);
        }

        boolean passiveAutoConnect() {
            return mode == Mode.PASSIVE_STANDBY;
        }
    }

    private long lastSignalAtMs = -1L;
    private long probeWindowUntilMs = -1L;
    private long probeConnectedSinceMs = -1L;
    private long nextProbeAtMs = -1L;
    private boolean broadcastObserved;
    private boolean passiveStandbyActive;
    private boolean nearYieldPending;
    private boolean postUnlockYieldPending;
    private String activeProbeAddress = "";
    private String guardedSelfProbeAddress = "";
    private long selfProbeGuardUntilMs = -1L;

    void reset() {
        lastSignalAtMs = -1L;
        probeWindowUntilMs = -1L;
        probeConnectedSinceMs = -1L;
        nextProbeAtMs = -1L;
        broadcastObserved = false;
        passiveStandbyActive = false;
        nearYieldPending = false;
        postUnlockYieldPending = false;
        activeProbeAddress = "";
        guardedSelfProbeAddress = "";
        selfProbeGuardUntilMs = -1L;
    }

    void onBroadcastSample(long nowElapsedMs) {
        lastSignalAtMs = nowElapsedMs;
        broadcastObserved = true;
        passiveStandbyActive = false;
        nearYieldPending = false;
        postUnlockYieldPending = false;
        probeWindowUntilMs = -1L;
        nextProbeAtMs = -1L;
    }

    void onConnectedRssiSample(long nowElapsedMs) {
        lastSignalAtMs = nowElapsedMs;
    }

    /** Called on wake triggers (screen on, leaving smart HOME, car audio disconnect) to open a fresh fast window. */
    void resetBackoff() {
        passiveStandbyActive = false;
        nearYieldPending = false;
        if (probeWindowUntilMs <= 0L) {
            nextProbeAtMs = -1L;
        }
    }

    /** Schedules a brief one-shot yield after unlock dispatch so single-slot OEM PEPS can take over. */
    void requestPostUnlockYield(long nowElapsedMs) {
        postUnlockYieldPending = true;
    }

    void onExternalGattActive() {
        probeWindowUntilMs = -1L;
        probeConnectedSinceMs = -1L;
        passiveStandbyActive = false;
        nearYieldPending = false;
        postUnlockYieldPending = false;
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

    boolean isBroadcastObserved() {
        return broadcastObserved;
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
        if (carAudioConnected || bleRecentlySeen || target.isEmpty()) {
            probeWindowUntilMs = -1L;
            probeConnectedSinceMs = -1L;
            passiveStandbyActive = false;
            nearYieldPending = false;
            postUnlockYieldPending = false;
            return Decision.STOP;
        }

        if (probeCurrentlyConnected) {
            if (probeConnectedSinceMs < 0L) {
                probeConnectedSinceMs = now;
            }
            probeWindowUntilMs = -1L;
            passiveStandbyActive = false;
            nearYieldPending = false;
            long heldMs = now - probeConnectedSinceMs;
            if (!transactionBusy) {
                if (postUnlockYieldPending) {
                    postUnlockYieldPending = false;
                    probeConnectedSinceMs = -1L;
                    nearYieldPending = true;
                    nextProbeAtMs = now + PROBE_POST_UNLOCK_YIELD_MS;
                    return Decision.STOP;
                }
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
            return Decision.direct(target);
        }

        probeConnectedSinceMs = -1L;

        // Smart NetworkProximityArbiter.HOME: strict pause already returned earlier in GenericKeyService.
        // Silent encrypted keys hang passive autoConnect=true in the BT controller whitelist so they can
        // break the HOME deadlock without CPU polling; broadcast-confirmed keys stay zero-connect.
        if (homeSuppressed) {
            probeWindowUntilMs = -1L;
            nearYieldPending = false;
            postUnlockYieldPending = false;
            if (broadcastObserved || now < nextProbeAtMs) {
                passiveStandbyActive = false;
                return Decision.STOP;
            }
            passiveStandbyActive = true;
            activeProbeAddress = target;
            return Decision.passive(target);
        }

        if (probeWindowUntilMs > now) {
            passiveStandbyActive = false;
            activeProbeAddress = target;
            return Decision.direct(target);
        }
        if (probeWindowUntilMs > 0L) {
            probeWindowUntilMs = -1L;
            if (!broadcastObserved) {
                passiveStandbyActive = true;
                activeProbeAddress = target;
                return Decision.passive(target);
            }
            nextProbeAtMs = now + PROBE_COOLDOWN_MS;
            return Decision.STOP;
        }

        if (now < nextProbeAtMs) {
            return Decision.STOP;
        }
        if (passiveStandbyActive && !broadcastObserved) {
            activeProbeAddress = target;
            return Decision.passive(target);
        }
        if (!nearYieldPending && lastSignalAtMs >= 0L && now - lastSignalAtMs < PROBE_IDLE_MS) {
            return Decision.STOP;
        }
        if (broadcastObserved && !screenOn && !nearYieldPending) {
            return Decision.STOP;
        }
        nearYieldPending = false;
        postUnlockYieldPending = false;
        passiveStandbyActive = false;
        probeWindowUntilMs = now + PROBE_WINDOW_MS;
        activeProbeAddress = target;
        return Decision.direct(target);
    }

    long clampTickDelayMs(long baseDelayMs, boolean probeConnected, long nowElapsedMs) {
        return clampTickDelayMs(baseDelayMs, probeConnected, nowElapsedMs, -1L);
    }

    /**
     * Clamps the next service tick delay so active ranging, DIRECT_FAST windows, in-window
     * {@link GalaxyConnectedRssi#PROBE_RETRY_MS} retries, and scheduled {@code nextProbeAtMs}
     * wakeups (yield / cooldown) fire on time. PASSIVE_STANDBY never arms a short timer, so
     * PR #360's 15s {@code awayIdle}/{@code HOME} tick interval remains completely untouched.
     */
    long clampTickDelayMs(long baseDelayMs, boolean probeConnected, long nowElapsedMs, long rssiRetryDelayMs) {
        if (probeConnected) {
            return Math.min(baseDelayMs, GalaxyKeyPowerSavePolicy.ACTIVE_TICK_INTERVAL_MS);
        }
        long delay = baseDelayMs;
        if (probeWindowUntilMs > nowElapsedMs) {
            long remaining = Math.max(250L, probeWindowUntilMs - nowElapsedMs);
            delay = Math.min(delay, Math.min(GalaxyKeyPowerSavePolicy.IDLE_TICK_INTERVAL_MS, remaining));
            if (rssiRetryDelayMs > 0L) {
                delay = Math.min(delay, Math.max(250L, rssiRetryDelayMs));
            }
            return delay;
        }
        if (nextProbeAtMs > nowElapsedMs) {
            return Math.min(delay, Math.max(250L, nextProbeAtMs - nowElapsedMs));
        }
        return delay;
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
