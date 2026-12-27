package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Coordinates dual-mode, read-only GATT RSSI probing for paired encrypted BLE digital keys that
 * emit no matchable advertisements while idle:
 * <ul>
 *   <li>{@link Mode#DIRECT_FAST} ({@code autoConnect = false}) opens a bounded {@code 10s}
 *       fast-connect window ({@code 900ms} retry / {@code 2.5s} timeout) on wake triggers (cold
 *       start, screen on, Doze exit in {@code AUTO}/{@code HIGH}, leaving home Wi-Fi, car-audio
 *       disconnect, or post-yield reconnect) for 1–3s door-side acquisition.</li>
 *   <li>{@link Mode#PASSIVE_STANDBY} ({@code autoConnect = true}) offloads the bonded key's
 *       identity/IRK to the Bluetooth controller Resolving List + Filter Accept List during
 *       screen-off {@code awayIdle} or smart {@code NetworkProximityArbiter.HOME} suppression
 *       with zero short timers, passing {@code AWAY_TICK_INTERVAL_MS}/{@code HOME_TICK_INTERVAL_MS}
 *       (15s) straight through to preserve HyperOS background battery discipline (PR #360).</li>
 *   <li>{@link Sensitivity} tiers ({@code AUTO}, {@code HIGH}, {@code POWER_SAVE}) combine
 *       standalone broadcast auto-classification with optional aggressive active probing for
 *       vendor BT firmwares that throttle background {@code autoConnect = true} scan duty cycle,
 *       while strictly respecting {@code POWER_SAVE} on Doze exit and tier transitions.</li>
 * </ul>
 */
final class GenericKeyProbePolicy {
    static final long PROBE_IDLE_MS = 18_000L;
    static final long HIGH_PROBE_IDLE_MS = 1_000L;
    static final long POST_LINK_BROADCAST_GRACE_MS = 60_000L;
    static final long PROBE_BROADCAST_SILENCE_PASSIVE_MS = 60_000L;
    static final long DOZE_EXIT_WAKE_THROTTLE_MS = 60_000L;

    static final long PROBE_WINDOW_MS = 10_000L;
    static final long PROBE_POWER_SAVE_WINDOW_MS = 8_000L;

    static final long PROBE_COOLDOWN_MS = 20_000L;
    static final long PROBE_AWAY_RELEASE_MAX_MS = 60_000L;

    static final long PROBE_HIGH_COOLDOWN_MS = 2_000L;
    static final long PROBE_HIGH_SCREEN_ON_MAX_BACKOFF_MS = 3_000L;
    static final long PROBE_HIGH_SCREEN_OFF_MAX_BACKOFF_MS = 6_000L;
    static final long PROBE_HIGH_AWAY_RELEASE_MAX_MS = 12_000L;

    static final long PROBE_POWER_SAVE_SCREEN_ON_MAX_BACKOFF_MS = 45_000L;
    static final long PROBE_POWER_SAVE_SCREEN_OFF_MAX_BACKOFF_MS = 120_000L;

    static final long PROBE_MAX_CONTINUOUS_HOLD_MS = 60_000L;
    static final long PROBE_AWAY_RELEASE_HOLD_MS = 12_000L;

    // Strictly above SELF_PROBE_DISCONNECT_GUARD_MS (1.8s) so an OEM vehicle-app GATT link
    // established during the yield window is immediately recognized as external, and strictly below
    // CarProximityEngine.SIGNAL_LOSS_MS (20s) so yielding never drops near/in-cabin visit state.
    static final long PROBE_NEAR_YIELD_MS = 2_500L;
    static final long PROBE_POST_UNLOCK_YIELD_MS = 2_500L;
    static final long SELF_PROBE_DISCONNECT_GUARD_MS = 1_800L;

    enum Mode { NONE, DIRECT_FAST, PASSIVE_STANDBY }

    enum RuntimeAdIdentity {
        REJECTED,
        DISCOVERY_ONLY,
        CONFIRMED_KEY
    }

    enum Sensitivity {
        AUTO("auto", "智能双模（推荐）"),
        HIGH("high", "高灵敏常驻"),
        POWER_SAVE("power_save", "省电优先");

        final String id;
        final String label;

        Sensitivity(String id, String label) {
            this.id = id;
            this.label = label;
        }

        static Sensitivity fromId(String raw) {
            if (raw != null) {
                for (Sensitivity value : values()) {
                    if (value.id.equalsIgnoreCase(raw.trim())) return value;
                }
            }
            return AUTO;
        }
    }

    record Decision(boolean shouldProbe, String targetAddress, Mode mode) {
        static final Decision STOP = new Decision(false, "", Mode.NONE);

        static Decision direct(String address) {
            return new Decision(true, address, Mode.DIRECT_FAST);
        }

        static Decision passive(String address) {
            return new Decision(true, address, Mode.PASSIVE_STANDBY);
        }

        boolean passiveAutoConnect() {
            return shouldProbe && mode == Mode.PASSIVE_STANDBY;
        }

        boolean directFast() {
            return shouldProbe && mode == Mode.DIRECT_FAST;
        }
    }

    private Sensitivity sensitivity = Sensitivity.AUTO;
    private long lastSignalAtMs = -1L;
    private long lastGattActiveAtMs = -1L;
    private long probeWindowUntilMs = -1L;
    private long departureWindowUntilMs = -1L;
    private long probeConnectedSinceMs = -1L;
    private long nextProbeAtMs = -1L;
    private int probeFailures;
    private int awayReleaseStreak;
    private boolean broadcastObserved;
    private boolean passiveStandbyActive;
    private boolean nearYieldPending;
    private boolean postUnlockYieldPending;
    private boolean wakeResetPending;
    private boolean dozeWakeDirectPending;
    private long lastDozeExitWakeAtMs = -1L;
    private String activeProbeAddress = "";
    private String guardedSelfProbeAddress = "";
    private long selfProbeGuardUntilMs = -1L;

    void setSensitivity(Sensitivity mode) {
        Sensitivity next = mode == null ? Sensitivity.AUTO : mode;
        if (this.sensitivity != next) {
            this.sensitivity = next;
            dozeWakeDirectPending = false;
            if (next == Sensitivity.POWER_SAVE) {
                passiveStandbyActive = false;
                wakeResetPending = false;
                if (broadcastObserved) {
                    probeWindowUntilMs = -1L;
                }
            } else {
                resetBackoff();
            }
        }
    }

    Sensitivity sensitivity() {
        return sensitivity;
    }

    void reset() {
        departureWindowUntilMs = -1L;
        lastSignalAtMs = -1L;
        lastGattActiveAtMs = -1L;
        probeWindowUntilMs = -1L;
        probeConnectedSinceMs = -1L;
        nextProbeAtMs = -1L;
        probeFailures = 0;
        awayReleaseStreak = 0;
        broadcastObserved = false;
        passiveStandbyActive = false;
        nearYieldPending = false;
        postUnlockYieldPending = false;
        wakeResetPending = false;
        dozeWakeDirectPending = false;
        lastDozeExitWakeAtMs = -1L;
        activeProbeAddress = "";
        guardedSelfProbeAddress = "";
        selfProbeGuardUntilMs = -1L;
    }

    void onBroadcastSample(long nowElapsedMs) {
        lastSignalAtMs = nowElapsedMs;
        probeFailures = 0;
        awayReleaseStreak = 0;
        // Residual advertisements within 60s of an active GATT session (e.g. right after closing an
        // official car app) suppress immediate probing without permanently classifying a silent
        // encrypted key as cold-broadcast capable.
        boolean withinPostLinkGrace = lastGattActiveAtMs >= 0L
                && nowElapsedMs >= lastGattActiveAtMs
                && (nowElapsedMs - lastGattActiveAtMs) <= POST_LINK_BROADCAST_GRACE_MS;
        if (!withinPostLinkGrace) {
            broadcastObserved = true;
        }
        passiveStandbyActive = false;
        nearYieldPending = false;
        postUnlockYieldPending = false;
        dozeWakeDirectPending = false;
        probeWindowUntilMs = -1L;
        nextProbeAtMs = -1L;
    }

    void onConnectedRssiSample(long nowElapsedMs) {
        lastSignalAtMs = nowElapsedMs;
        lastGattActiveAtMs = nowElapsedMs;
        probeFailures = 0;
    }

    void onApproachSignalObserved() {
        awayReleaseStreak = 0;
    }

    /** Called on wake triggers (screen on, leaving smart HOME, car audio disconnect) to open a fresh fast window. */
    void resetBackoff() {
        probeFailures = 0;
        awayReleaseStreak = 0;
        passiveStandbyActive = false;
        nearYieldPending = false;
        wakeResetPending = true;
        if (probeWindowUntilMs <= 0L) {
            nextProbeAtMs = -1L;
        }
    }

    /**
     * Opens a throttled one-shot fast probe window when Android exits Doze (e.g. walking toward
     * the vehicle with the screen still off) in {@link Sensitivity#AUTO} or {@link Sensitivity#HIGH},
     * bounded to at most once every 60 seconds. Strictly disabled in {@link Sensitivity#POWER_SAVE}.
     */
    boolean onDozeExit(long nowElapsedMs) {
        return onDozeExit(nowElapsedMs, sensitivity);
    }

    boolean onDozeExit(long nowElapsedMs, Sensitivity activeSensitivity) {
        Sensitivity tier = activeSensitivity == null ? Sensitivity.AUTO : activeSensitivity;
        if (this.sensitivity != tier) {
            setSensitivity(tier);
        }
        if (tier == Sensitivity.POWER_SAVE) {
            dozeWakeDirectPending = false;
            return false;
        }
        if (lastDozeExitWakeAtMs >= 0L
                && nowElapsedMs >= lastDozeExitWakeAtMs
                && (nowElapsedMs - lastDozeExitWakeAtMs) < DOZE_EXIT_WAKE_THROTTLE_MS) {
            return false;
        }
        lastDozeExitWakeAtMs = nowElapsedMs;
        resetBackoff();
        dozeWakeDirectPending = true;
        return true;
    }

    /** Schedules a brief one-shot 2.5s yield after unlock dispatch so single-slot OEM PEPS can take over. */
    void requestPostUnlockYield(long nowElapsedMs) {
        awayReleaseStreak = 0;
        postUnlockYieldPending = true;
    }

    void onExternalGattActive() {
        onExternalGattActive(-1L);
    }

    void onExternalGattActive(long nowElapsedMs) {
        if (nowElapsedMs >= 0L) {
            lastGattActiveAtMs = nowElapsedMs;
        }
        probeWindowUntilMs = -1L;
        probeConnectedSinceMs = -1L;
        probeFailures = 0;
        awayReleaseStreak = 0;
        passiveStandbyActive = false;
        nearYieldPending = false;
        postUnlockYieldPending = false;
        dozeWakeDirectPending = false;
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

    /** One bounded AUTO window after a verified trip. evaluate() still requires a bonded
     * target, no recent beacon or external GATT, and no HOME or audio suppression. */
    void startDepartureWindow(long nowElapsedMs, Sensitivity tier) {
        if (tier != Sensitivity.AUTO) return;
        departureWindowUntilMs = nowElapsedMs + PROBE_WINDOW_MS;
        probeWindowUntilMs = departureWindowUntilMs;
    }

    private void reconcileDepartureWindow(long now, Sensitivity tier) {
        if (departureWindowUntilMs > 0L) {
            // Changing the setting must cancel only the extra AUTO probe opened on exit.
            if (tier != Sensitivity.AUTO && probeWindowUntilMs == departureWindowUntilMs) {
                probeWindowUntilMs = -1L;
            }
            if (now >= departureWindowUntilMs || probeWindowUntilMs != departureWindowUntilMs) {
                departureWindowUntilMs = -1L;
            }
        }
    }

    boolean hasActiveWindow(long nowElapsedMs) {
        return probeWindowUntilMs > nowElapsedMs;
    }

    boolean hasPendingNearYield(long nowElapsedMs) {
        return nearYieldPending && nextProbeAtMs > nowElapsedMs;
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
        return evaluate(now, homeSuppressed, carAudioConnected, bleRecentlySeen, screenOn,
                bondedTargetAddress, probeCurrentlyConnected, transactionBusy,
                settledAwayOrLockedFar, settledNearAfterUnlock, sensitivity);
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
                      boolean settledNearAfterUnlock,
                      Sensitivity activeSensitivity) {
        Sensitivity tier = activeSensitivity == null ? Sensitivity.AUTO : activeSensitivity;
        if (this.sensitivity != tier) {
            setSensitivity(tier);
        }
        if (tier == Sensitivity.POWER_SAVE) {
            dozeWakeDirectPending = false;
            passiveStandbyActive = false;
        }
        if (wakeResetPending) {
            wakeResetPending = false;
            if (probeWindowUntilMs > 0L && probeWindowUntilMs <= now) {
                probeWindowUntilMs = -1L;
            }
            nextProbeAtMs = -1L;
        }
        reconcileDepartureWindow(now, tier);
        String target = bondedTargetAddress == null ? "" : bondedTargetAddress.trim();
        if (carAudioConnected || bleRecentlySeen || target.isEmpty()) {
            probeWindowUntilMs = -1L;
            probeConnectedSinceMs = -1L;
            passiveStandbyActive = false;
            nearYieldPending = false;
            postUnlockYieldPending = false;
            dozeWakeDirectPending = false;
            return Decision.STOP;
        }

        if (probeCurrentlyConnected) {
            lastGattActiveAtMs = now;
            if (probeConnectedSinceMs < 0L) {
                probeConnectedSinceMs = now;
            }
            probeWindowUntilMs = -1L;
            probeFailures = 0;
            passiveStandbyActive = false;
            nearYieldPending = false;
            dozeWakeDirectPending = false;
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
                    awayReleaseStreak = Math.min(awayReleaseStreak + 1, 4);
                    nextProbeAtMs = now + computeAwayReleaseCooldownMs(tier, awayReleaseStreak);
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

        if (tier == Sensitivity.POWER_SAVE && broadcastObserved && !screenOn && !nearYieldPending) {
            probeWindowUntilMs = -1L;
            return Decision.STOP;
        }

        // Smart NetworkProximityArbiter.HOME: strict pause already returned earlier in GenericKeyService.
        // - POWER_SAVE: strictly suppresses probing under HOME.
        // - AUTO (and screen-off HIGH): silent encrypted keys hang passive autoConnect=true in the BT
        //   controller whitelist with ZERO short timers (15s HOME_TICK_INTERVAL_MS passes straight
        //   through), breaking the HOME deadlock without active page-scan drain; broadcast-confirmed
        //   keys stay zero-connect in AUTO.
        // - Screen-on HIGH: permits active DIRECT_FAST windows across HOME for instant courtyard response.
        if (homeSuppressed) {
            dozeWakeDirectPending = false;
            if (tier == Sensitivity.POWER_SAVE) {
                probeWindowUntilMs = -1L;
                passiveStandbyActive = false;
                nearYieldPending = false;
                postUnlockYieldPending = false;
                return Decision.STOP;
            }
            if (tier == Sensitivity.AUTO || !screenOn) {
                probeWindowUntilMs = -1L;
                nearYieldPending = false;
                postUnlockYieldPending = false;
                if ((tier == Sensitivity.AUTO && broadcastObserved) || now < nextProbeAtMs) {
                    passiveStandbyActive = false;
                    return Decision.STOP;
                }
                nextProbeAtMs = -1L;
                passiveStandbyActive = true;
                activeProbeAddress = target;
                return Decision.passive(target);
            }
        }

        boolean broadcastSilentLongEnoughForPassive = broadcastObserved
                && !screenOn
                && lastSignalAtMs >= 0L
                && now >= lastSignalAtMs
                && (now - lastSignalAtMs) >= PROBE_BROADCAST_SILENCE_PASSIVE_MS;

        if (probeWindowUntilMs > now) {
            passiveStandbyActive = false;
            activeProbeAddress = target;
            return Decision.direct(target);
        }
        if (probeWindowUntilMs > 0L) {
            probeWindowUntilMs = -1L;
            probeFailures = Math.min(probeFailures + 1, 4);
            if (tier == Sensitivity.AUTO) {
                if (!broadcastObserved || broadcastSilentLongEnoughForPassive) {
                    // PR #360 discipline: PASSIVE_STANDBY never sets a short nextProbeAtMs.
                    nextProbeAtMs = -1L;
                    passiveStandbyActive = true;
                    activeProbeAddress = target;
                    return Decision.passive(target);
                }
                nextProbeAtMs = now + PROBE_COOLDOWN_MS;
                return Decision.STOP;
            }
            if (tier == Sensitivity.HIGH) {
                long maxBackoff = screenOn ? PROBE_HIGH_SCREEN_ON_MAX_BACKOFF_MS : PROBE_HIGH_SCREEN_OFF_MAX_BACKOFF_MS;
                long backoff = Math.min(PROBE_HIGH_COOLDOWN_MS << (probeFailures - 1), maxBackoff);
                nextProbeAtMs = now + backoff;
                return Decision.STOP;
            }
            // Sensitivity.POWER_SAVE
            long maxBackoff = screenOn
                    ? PROBE_POWER_SAVE_SCREEN_ON_MAX_BACKOFF_MS
                    : PROBE_POWER_SAVE_SCREEN_OFF_MAX_BACKOFF_MS;
            long backoff = Math.min(PROBE_COOLDOWN_MS << (probeFailures - 1), maxBackoff);
            nextProbeAtMs = now + backoff;
            return Decision.STOP;
        }

        if (now < nextProbeAtMs) {
            return Decision.STOP;
        }
        if (tier == Sensitivity.AUTO && passiveStandbyActive && !dozeWakeDirectPending
                && (!broadcastObserved || broadcastSilentLongEnoughForPassive)) {
            nextProbeAtMs = -1L;
            activeProbeAddress = target;
            return Decision.passive(target);
        }
        long idleGraceMs = tier == Sensitivity.HIGH ? HIGH_PROBE_IDLE_MS : PROBE_IDLE_MS;
        if (!nearYieldPending && !dozeWakeDirectPending && lastSignalAtMs >= 0L && now - lastSignalAtMs < idleGraceMs) {
            return Decision.STOP;
        }
        if (tier != Sensitivity.HIGH && broadcastObserved && !screenOn && !nearYieldPending && !dozeWakeDirectPending) {
            // Paired keys (e.g. BYD digital key) often advertise a matchable Local Name right after
            // driving/unlocking (setting broadcastObserved=true) and later sleep into unnamed encrypted
            // RPA frames that bypass MAC/name ScanFilters while screen-off. After >= 60s of broadcast
            // silence outdoors, arm zero-timer controller IRK whitelist PASSIVE_STANDBY instead of STOP.
            if (tier == Sensitivity.AUTO && broadcastSilentLongEnoughForPassive) {
                nextProbeAtMs = -1L;
                passiveStandbyActive = true;
                activeProbeAddress = target;
                return Decision.passive(target);
            }
            return Decision.STOP;
        }
        dozeWakeDirectPending = false;
        nearYieldPending = false;
        postUnlockYieldPending = false;
        passiveStandbyActive = false;
        long windowMs = tier == Sensitivity.POWER_SAVE ? PROBE_POWER_SAVE_WINDOW_MS : PROBE_WINDOW_MS;
        probeWindowUntilMs = now + windowMs;
        activeProbeAddress = target;
        return Decision.direct(target);
    }

    private static long computeAwayReleaseCooldownMs(Sensitivity tier, int streak) {
        int shift = Math.max(0, Math.min(streak - 1, 3));
        if (tier == Sensitivity.HIGH) {
            return Math.min(3_000L << shift, PROBE_HIGH_AWAY_RELEASE_MAX_MS);
        }
        if (tier == Sensitivity.POWER_SAVE) {
            return Math.min(PROBE_COOLDOWN_MS << shift, PROBE_POWER_SAVE_SCREEN_OFF_MAX_BACKOFF_MS);
        }
        // AUTO: first away-release uses exact 20s PROBE_COOLDOWN_MS; consecutive stationary FAR
        // releases (e.g. bedroom above garage) escalate up to 60s so vehicle 12V BLE sleeps.
        return Math.min(PROBE_COOLDOWN_MS << shift, PROBE_AWAY_RELEASE_MAX_MS);
    }

    long clampTickDelayMs(long baseDelayMs, boolean probeConnected, long nowElapsedMs) {
        return clampTickDelayMs(baseDelayMs, probeConnected, nowElapsedMs, -1L);
    }

    /**
     * Clamps the next service tick delay so active ranging, {@link Mode#DIRECT_FAST} windows,
     * in-window {@link GalaxyConnectedRssi#PROBE_RETRY_MS} retries, and scheduled
     * {@code nextProbeAtMs} wakeups (yield / cooldown) fire on time. {@link Mode#PASSIVE_STANDBY}
     * never arms {@code probeWindowUntilMs} or {@code nextProbeAtMs}, so PR #360's 15s
     * {@code awayIdle}/{@code HOME} tick interval passes straight through untouched.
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
     * Returns the single non-car-audio bonded fallback MAC when and only when system bonded matches
     * resolve uniquely ({@code size == 1}). Multiple same-prefix bonded vehicles return {@code ""}
     * so unconfirmed dual-car peers are never installed into hardware filters or auto-confirmed.
     */
    static String selectUniqueBondedFallbackAddress(GenericKeyProfile profile, List<String> bondedMatchingAddresses) {
        if (profile == null || !profile.isValid() || bondedMatchingAddresses == null || bondedMatchingAddresses.isEmpty()) {
            return "";
        }
        List<String> unique = new ArrayList<>(2);
        for (String raw : bondedMatchingAddresses) {
            String norm = GenericKeyProfile.normalizeMac(raw);
            if (norm.isEmpty() || profile.isCarAudioAddress(norm) || unique.contains(norm)) {
                continue;
            }
            unique.add(norm);
            if (unique.size() > 1) {
                return "";
            }
        }
        return unique.size() == 1 ? unique.get(0) : "";
    }

    /**
     * Classifies a runtime BLE advertisement into confirmed own-vehicle key ({@link RuntimeAdIdentity#CONFIRMED_KEY}),
     * unconfirmed discovery-only candidate ({@link RuntimeAdIdentity#DISCOVERY_ONLY}), or rejected
     * ({@link RuntimeAdIdentity#REJECTED}, including car-audio overlap).
     */
    static RuntimeAdIdentity evaluateRuntimeAdvertisementIdentity(
            GenericKeyProfile profile,
            String seenAddress,
            String resolvedName,
            String uniqueConnectedMatchingPeer,
            List<String> bondedMatchingAddresses) {
        if (profile == null || !profile.isValid()) return RuntimeAdIdentity.REJECTED;
        String normAddr = GenericKeyProfile.normalizeMac(seenAddress);
        if (normAddr.isEmpty() || profile.isCarAudioAddress(normAddr)) {
            return RuntimeAdIdentity.REJECTED;
        }
        if (!profile.matchesAdvertisement(normAddr, resolvedName)) {
            return RuntimeAdIdentity.REJECTED;
        }
        if (profile.isKnownKeyAddress(normAddr)) {
            return RuntimeAdIdentity.CONFIRMED_KEY;
        }
        String normConnected = GenericKeyProfile.normalizeMac(uniqueConnectedMatchingPeer);
        if (!normConnected.isEmpty()
                && !profile.isCarAudioAddress(normConnected)
                && normAddr.equalsIgnoreCase(normConnected)) {
            return RuntimeAdIdentity.CONFIRMED_KEY;
        }
        if (profile.isGenericGeelyAutoRule()) {
            return RuntimeAdIdentity.DISCOVERY_ONLY;
        }
        List<String> cleanBonded = new ArrayList<>();
        if (bondedMatchingAddresses != null) {
            for (String rawBonded : bondedMatchingAddresses) {
                String normBonded = GenericKeyProfile.normalizeMac(rawBonded);
                if (!normBonded.isEmpty()
                        && !profile.isCarAudioAddress(normBonded)
                        && !cleanBonded.contains(normBonded)) {
                    cleanBonded.add(normBonded);
                }
            }
        }
        if (profile.matchMode() == GenericKeyProfile.MatchMode.NAME_PREFIX) {
            if (profile.knownKeyAddresses().isEmpty()
                    && cleanBonded.size() == 1
                    && normAddr.equalsIgnoreCase(cleanBonded.get(0))) {
                return RuntimeAdIdentity.CONFIRMED_KEY;
            }
            return RuntimeAdIdentity.DISCOVERY_ONLY;
        }
        if (cleanBonded.size() >= 2) {
            return RuntimeAdIdentity.DISCOVERY_ONLY;
        }
        return RuntimeAdIdentity.CONFIRMED_KEY;
    }

    /**
     * Resolves a system-bonded target MAC for proactive read-only GATT probing. Unbonded public
     * beacons and stale rotated non-bonded RPAs return {@code ""} so background radio probes run
     * exclusively for paired keys.
     */
    static boolean isEligibleBondedProbeCandidate(
            String candidateAddress,
            int bondState,
            int deviceType,
            int majorDeviceClass,
            String deviceName,
            String configuredCarAudioAddress) {
        if (bondState != BluetoothDevice.BOND_BONDED) return false;
        String normCandidate = GenericKeyProfile.normalizeMac(candidateAddress);
        if (normCandidate.isEmpty()) return false;
        String normCarAudio = GenericKeyProfile.normalizeMac(configuredCarAudioAddress);
        if (!normCarAudio.isEmpty() && normCarAudio.equalsIgnoreCase(normCandidate)) {
            return false;
        }
        if (majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO
                || majorDeviceClass == BluetoothClass.Device.Major.WEARABLE
                || majorDeviceClass == BluetoothClass.Device.Major.PHONE
                || majorDeviceClass == BluetoothClass.Device.Major.COMPUTER
                || majorDeviceClass == BluetoothClass.Device.Major.IMAGING
                || majorDeviceClass == BluetoothClass.Device.Major.TOY
                || majorDeviceClass == BluetoothClass.Device.Major.HEALTH) {
            return false;
        }
        if (deviceType == BluetoothDevice.DEVICE_TYPE_UNKNOWN) {
            return false;
        }
        if (deviceType == BluetoothDevice.DEVICE_TYPE_CLASSIC) {
            return majorDeviceClass == BluetoothClass.Device.Major.PERIPHERAL
                    || KeySetupAdvisor.looksLikeVehicleSerialName(deviceName);
        }
        return true;
    }

    @SuppressLint("MissingPermission")
    private static int safeMajorDeviceClass(BluetoothDevice dev) {
        if (dev == null) return BluetoothClass.Device.Major.UNCATEGORIZED;
        try {
            BluetoothClass btClass = dev.getBluetoothClass();
            return btClass == null ? BluetoothClass.Device.Major.UNCATEGORIZED : btClass.getMajorDeviceClass();
        } catch (RuntimeException ignored) {
            return BluetoothClass.Device.Major.UNCATEGORIZED;
        }
    }

    @SuppressLint("MissingPermission")
    private static int safeDeviceType(BluetoothDevice dev) {
        if (dev == null) return BluetoothDevice.DEVICE_TYPE_UNKNOWN;
        try {
            return dev.getType();
        } catch (RuntimeException ignored) {
            return BluetoothDevice.DEVICE_TYPE_LE;
        }
    }

    @SuppressLint("MissingPermission")
    static List<String> resolveBondedMatchingAddresses(BluetoothAdapter adapter, GenericKeyProfile profile) {
        if (adapter == null || !adapter.isEnabled() || profile == null || !profile.isValid() || !profile.hasNameRule()) {
            return Collections.emptyList();
        }
        String carAudioMac = profile.carAudioAddress();
        try {
            var bonded = adapter.getBondedDevices();
            if (bonded == null || bonded.isEmpty()) return Collections.emptyList();
            List<String> matches = new ArrayList<>();
            for (BluetoothDevice dev : bonded) {
                if (dev == null) continue;
                String name = GenericKeyBroadcastParser.cleanDecodedName(dev.getName());
                if (name.isEmpty() || !profile.matchesName(name)) continue;
                String norm = GenericKeyProfile.normalizeMac(dev.getAddress());
                if (norm.isEmpty() || matches.contains(norm)) continue;
                if (!isEligibleBondedProbeCandidate(
                        norm,
                        dev.getBondState(),
                        safeDeviceType(dev),
                        safeMajorDeviceClass(dev),
                        name,
                        carAudioMac)) {
                    continue;
                }
                matches.add(norm);
                if (matches.size() >= GenericKeyProfile.MAX_CONFIRMED_ADDRESSES) break;
            }
            return List.copyOf(matches);
        } catch (RuntimeException ignored) {
            return Collections.emptyList();
        }
    }

    @SuppressLint("MissingPermission")
    static String resolveBondedTargetAddress(BluetoothAdapter adapter, GenericKeyProfile profile) {
        if (adapter == null || !adapter.isEnabled() || profile == null || !profile.isValid()) {
            return "";
        }
        String carAudioMac = profile.carAudioAddress();
        for (String candidate : profile.knownKeyAddresses()) {
            if (!BluetoothAdapter.checkBluetoothAddress(candidate)) continue;
            try {
                BluetoothDevice dev = adapter.getRemoteDevice(candidate);
                if (dev == null) continue;
                String name = GenericKeyBroadcastParser.cleanDecodedName(dev.getName());
                if (isEligibleBondedProbeCandidate(
                        candidate,
                        dev.getBondState(),
                        safeDeviceType(dev),
                        safeMajorDeviceClass(dev),
                        name,
                        carAudioMac)) {
                    return GenericKeyProfile.normalizeMac(candidate);
                }
            } catch (RuntimeException ignored) {
            }
        }
        List<String> matches = resolveBondedMatchingAddresses(adapter, profile);
        return matches.size() == 1 ? matches.get(0) : "";
    }
}
