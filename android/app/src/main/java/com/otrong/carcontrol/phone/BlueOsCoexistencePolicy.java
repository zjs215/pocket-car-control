package com.otrong.carcontrol.phone;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java coexistence policies for sharing Android's BLE GATT client multiplexer with
 * {@code com.vivo.health} on dual-mode BlueOS watches (such as vivo WATCH 6 / WATCH GT 2 / iQOO WATCH GT).
 */
final class BlueOsCoexistencePolicy {
    static final long CURSOR_READ_PACING_MS = 16L;
    static final long COEXIST_RECENT_SERVICE_MISSING_DELAY_MS = 3_500L;
    static final long COEXIST_FIRST_SERVICE_MISSING_DELAY_MS = 6_000L;
    static final long COEXIST_SECOND_SERVICE_MISSING_DELAY_MS = 12_000L;
    static final long COEXIST_THIRD_SERVICE_MISSING_DELAY_MS = 20_000L;
    static final long COEXIST_INTERACTIVE_MAX_SERVICE_MISSING_DELAY_MS = 30_000L;
    static final long COEXIST_BACKGROUND_MAX_SERVICE_MISSING_DELAY_MS = 45_000L;

    static final long UNNAMED_PEER_INTERACTIVE_PROBE_COOLDOWN_MS = 15_000L;
    static final long UNNAMED_PEER_BACKGROUND_PROBE_COOLDOWN_MS = 60_000L;
    static final long UNNAMED_PEER_REFRESH_COOLDOWN_MS = 45_000L;
    static final long FOREGROUND_WAKE_DEBOUNCE_MS = 3_000L;

    private static final Pattern BLUETOOTH_MAC_PATTERN =
            Pattern.compile("(?i)(?<![0-9a-f:])([0-9a-f]{2}(?::[0-9a-f]{2}){5})(?![0-9a-f:])");

    private BlueOsCoexistencePolicy() {}

    record ConnectedBlePeer(String address, String name, boolean lowEnergy) {}

    // A cached address, name match or BLE link alone is not proof of a previous app session.
    static boolean isConfirmedSharedPeer(boolean alreadyConnected, boolean unnamedProbe,
                                         String address, String lastConfirmedAddress) {
        return alreadyConnected && !unnamedProbe && address != null && !address.isBlank()
                && address.equalsIgnoreCase(lastConfirmedAddress);
    }

    /**
     * Resolves an OS-connected BLE GATT peer address belonging to the bound BlueOS watch.
     *
     * <p>Dual-mode watches (e.g. {@code vivo WATCH 6 C5F}) expose their Classic BR/EDR identity
     * address in {@code BluetoothAdapter.getBondedDevices()}, while {@code vivo 健康} holds its
     * active BLE GATT link on a separate rotated Resolvable Private Address (RPA). Matching the
     * unique non-classic connected GATT peer by {@link BlueOsWatchLink#matchesBoundWatchName}
     * lets Pocket Car Control multiplex onto the existing LE ACL link immediately instead of
     * timing out on Classic {@code connectGatt(TRANSPORT_LE)} and running futile 5s BLE scans.
     */
    static String resolveConnectedBlePeerAddress(String boundAddress,
                                                 String cachedBleAddress,
                                                 String boundName,
                                                 List<ConnectedBlePeer> connectedPeers) {
        if (connectedPeers == null || connectedPeers.isEmpty()) return "";
        String cleanBound = normalizeAddress(boundAddress);
        String cleanCached = normalizeAddress(cachedBleAddress);
        if (!cleanCached.isEmpty()) {
            for (ConnectedBlePeer peer : connectedPeers) {
                if (isUsableBlePeer(peer) && cleanCached.equalsIgnoreCase(peer.address().trim())) {
                    return peer.address().trim().toUpperCase(Locale.ROOT);
                }
            }
        }
        if (!cleanBound.isEmpty()) {
            for (ConnectedBlePeer peer : connectedPeers) {
                if (isUsableBlePeer(peer) && cleanBound.equalsIgnoreCase(peer.address().trim())) {
                    return peer.address().trim().toUpperCase(Locale.ROOT);
                }
            }
        }
        String cleanBoundName = boundName == null ? "" : boundName.trim();
        if (cleanBoundName.isEmpty()) return "";
        Set<String> matchedAddresses = new LinkedHashSet<>();
        for (ConnectedBlePeer peer : connectedPeers) {
            if (!isUsableBlePeer(peer)) continue;
            if (BlueOsWatchLink.matchesBoundWatchName(cleanBoundName, peer.name())) {
                matchedAddresses.add(peer.address().trim().toUpperCase(Locale.ROOT));
            }
        }
        return matchedAddresses.size() == 1 ? matchedAddresses.iterator().next() : "";
    }

    /**
     * Extracts all Bluetooth MAC addresses configured for non-BlueOS peripherals (Car Bluetooth Keys,
     * Car Audio profiles, multi-vehicle snapshots, and other wearables) from {@code garage}
     * {@code SharedPreferences} so unnamed BLE RPA probing never touches vehicle key links.
     */
    static Set<String> extractExcludedMacAddressesFromPreferences(Map<String, ?> allPrefs) {
        if (allPrefs == null || allPrefs.isEmpty()) return Collections.emptySet();
        Set<String> excluded = new LinkedHashSet<>();
        for (Map.Entry<String, ?> entry : allPrefs.entrySet()) {
            String key = entry.getKey();
            if (!isPeripheralExclusionPreferenceKey(key)) continue;
            Object value = entry.getValue();
            if (value instanceof String str) {
                collectMacLiterals(str, excluded);
            } else if (value instanceof Collection<?> items) {
                for (Object item : items) {
                    if (item instanceof String strItem) {
                        collectMacLiterals(strItem, excluded);
                    }
                }
            }
        }
        return Collections.unmodifiableSet(excluded);
    }

    static boolean isPeripheralExclusionPreferenceKey(String key) {
        if (key == null) return false;
        String lower = key.trim().toLowerCase(Locale.ROOT);
        if (lower.isEmpty()
                || lower.startsWith("blueoswatch")
                || lower.equals("uievents")
                || lower.startsWith("exitdiag.")) {
            return false;
        }
        return lower.contains("key")
                || lower.contains("audio")
                || lower.contains("proximity")
                || lower.contains("vehicle")
                || lower.contains("brandprofile")
                || lower.contains("zepp")
                || lower.contains("huawei");
    }

    /**
     * Collects OS-connected low-energy GATT peers whose {@code BluetoothDevice.getName()} is empty
     * (typical on Xiaomi HyperOS, OPPO ColorOS, Honor MagicOS, and Pixel ROMs when {@code com.vivo.health}
     * holds an unbonded BLE RPA connection to a vivo / iQOO watch), strictly excluding known Car Keys,
     * Car Audio MACs, bonded non-watch peripherals, and named non-matching peers.
     */
    static List<String> collectUnnamedConnectedBleCandidates(String boundAddress,
                                                             String cachedBleAddress,
                                                             String boundName,
                                                             List<ConnectedBlePeer> connectedPeers,
                                                             Set<String> excludedMacs) {
        if (connectedPeers == null || connectedPeers.isEmpty()) return Collections.emptyList();
        Set<String> blocked = new LinkedHashSet<>();
        String cleanBound = normalizeUpperMac(boundAddress);
        String cleanCached = normalizeUpperMac(cachedBleAddress);
        if (!cleanBound.isEmpty()) blocked.add(cleanBound);
        if (!cleanCached.isEmpty()) blocked.add(cleanCached);
        if (excludedMacs != null) {
            for (String mac : excludedMacs) {
                String upper = normalizeUpperMac(mac);
                if (!upper.isEmpty()) blocked.add(upper);
            }
        }
        String cleanBoundName = boundName == null ? "" : boundName.trim();
        for (ConnectedBlePeer peer : connectedPeers) {
            if (peer == null) continue;
            String addr = normalizeUpperMac(peer.address());
            if (addr.isEmpty()) continue;
            if (!peer.lowEnergy()) {
                blocked.add(addr);
                continue;
            }
            String peerName = peer.name() == null ? "" : peer.name().trim();
            if (!peerName.isEmpty() && !BlueOsWatchLink.matchesBoundWatchName(cleanBoundName, peerName)) {
                blocked.add(addr);
            }
        }
        Set<String> candidates = new LinkedHashSet<>();
        for (ConnectedBlePeer peer : connectedPeers) {
            if (!isUsableBlePeer(peer)) continue;
            String peerName = peer.name() == null ? "" : peer.name().trim();
            if (!peerName.isEmpty()) continue;
            String addr = normalizeUpperMac(peer.address());
            if (!addr.isEmpty() && !blocked.contains(addr)) {
                candidates.add(addr);
            }
        }
        if (candidates.isEmpty()) return Collections.emptyList();
        return Collections.unmodifiableList(new ArrayList<>(candidates));
    }

    static String selectUnnamedBleProbeCandidate(List<String> unnamedCandidates,
                                                 Map<String, Long> cooldownUntilByMac,
                                                 long nowMs,
                                                 int roundRobinCursor) {
        if (unnamedCandidates == null || unnamedCandidates.isEmpty()) return "";
        List<String> ready = new ArrayList<>(unnamedCandidates.size());
        for (String candidate : unnamedCandidates) {
            String upper = normalizeUpperMac(candidate);
            if (upper.isEmpty()) continue;
            Long cooldownUntil = cooldownUntilByMac == null ? null : cooldownUntilByMac.get(upper);
            if (cooldownUntil == null || nowMs >= cooldownUntil.longValue()) {
                ready.add(upper);
            }
        }
        if (ready.isEmpty()) return "";
        int index = Math.floorMod(roundRobinCursor, ready.size());
        return ready.get(index);
    }

    static long unnamedPeerProbeCooldownMs(boolean screenInteractive) {
        return screenInteractive
                ? UNNAMED_PEER_INTERACTIVE_PROBE_COOLDOWN_MS
                : UNNAMED_PEER_BACKGROUND_PROBE_COOLDOWN_MS;
    }

    static boolean isUnnamedPeerRefreshOnCooldown(long nowMs, long lastUnnamedRefreshMs) {
        return lastUnnamedRefreshMs > 0L
                && nowMs >= lastUnnamedRefreshMs
                && (nowMs - lastUnnamedRefreshMs) < UNNAMED_PEER_REFRESH_COOLDOWN_MS;
    }

    /**
     * Strictly gates hidden {@code BluetoothGatt.refresh()} on an unverified unnamed BLE peer:
     * never refreshes when the phone screen is off, never refreshes when more than one unnamed BLE
     * peripheral is connected, and caps interactive refreshes by a 45s cooldown plus post-miss quiet
     * intervals so third-party peripherals and {@code com.vivo.health} remain undisturbed.
     */
    static boolean shouldAllowUnnamedPeerGattRefresh(boolean alreadyRefreshedInAttempt,
                                                     int unnamedCandidateCount,
                                                     boolean unnamedRefreshOnCooldown,
                                                     boolean screenInteractive,
                                                     int consecutiveUnnamedProbeMisses) {
        if (alreadyRefreshedInAttempt || unnamedRefreshOnCooldown || !screenInteractive) {
            return false;
        }
        if (unnamedCandidateCount != 1) {
            return false;
        }
        if (consecutiveUnnamedProbeMisses <= 1) {
            return true;
        }
        return consecutiveUnnamedProbeMisses >= 4 && (consecutiveUnnamedProbeMisses % 4 == 0);
    }

    /**
     * Caps hidden {@code BluetoothGatt.refresh()} strictly so Android's system-wide GATT attribute
     * cache (shared with {@code com.vivo.health}) is never wiped repeatedly after the user exits
     * {@code 腕上车控} on the watch.
     */
    static boolean shouldAllowGattRefreshOnMissingService(boolean alreadyRefreshedInAttempt,
                                                          int consecutiveServiceMissing,
                                                          boolean refreshOnCooldown) {
        return shouldAllowGattRefreshOnMissingService(
                alreadyRefreshedInAttempt, consecutiveServiceMissing, refreshOnCooldown, false);
    }

    static boolean shouldAllowGattRefreshOnMissingService(boolean alreadyRefreshedInAttempt,
                                                          int consecutiveServiceMissing,
                                                          boolean refreshOnCooldown,
                                                          boolean screenInteractive) {
        if (alreadyRefreshedInAttempt || refreshOnCooldown) return false;
        if (consecutiveServiceMissing <= 0) return true;
        if (!screenInteractive) return false;
        // Allow one fast interactive retry refresh (== 2, ~18s), keep a quiet post-exit window
        // (3..7, ~2.3 min) so vivo Health notifications are never disturbed when exiting the watch
        // app, and permit a gentle ~2-minute self-heal (>= 8 && % 4 == 0) while the phone remains
        // unlocked on a desk or car mount.
        return consecutiveServiceMissing == 2
                || (consecutiveServiceMissing >= 8 && (consecutiveServiceMissing % 4 == 0));
    }

    static boolean shouldTriggerForegroundEntryWake(boolean active,
                                                    boolean hasTarget,
                                                    boolean connected,
                                                    boolean gattInFlight,
                                                    boolean activeConnectScanRunning,
                                                    long nowMs,
                                                    long lastForegroundWakeMs) {
        if (!active || !hasTarget || connected || gattInFlight || activeConnectScanRunning) {
            return false;
        }
        if (lastForegroundWakeMs > 0L
                && nowMs >= lastForegroundWakeMs
                && (nowMs - lastForegroundWakeMs) < FOREGROUND_WAKE_DEBOUNCE_MS) {
            return false;
        }
        return true;
    }

    /**
     * Computes a gentle progressive probe interval when {@code vivo 健康} already holds an active
     * BLE GATT link to the watch (suppressing over-the-air advertisements) while the watch's
     * {@code 腕上车控} quick app is closed ({@code SERVICE_UUID} absent).
     */
    static long computeCoexistServiceMissingDelayMs(int consecutiveServiceMissing,
                                                    boolean screenInteractive,
                                                    boolean recentSession) {
        if (consecutiveServiceMissing <= 1) {
            return recentSession
                    ? COEXIST_RECENT_SERVICE_MISSING_DELAY_MS
                    : COEXIST_FIRST_SERVICE_MISSING_DELAY_MS;
        }
        if (consecutiveServiceMissing == 2) {
            return COEXIST_SECOND_SERVICE_MISSING_DELAY_MS;
        }
        if (consecutiveServiceMissing == 3) {
            return COEXIST_THIRD_SERVICE_MISSING_DELAY_MS;
        }
        return screenInteractive
                ? COEXIST_INTERACTIVE_MAX_SERVICE_MISSING_DELAY_MS
                : COEXIST_BACKGROUND_MAX_SERVICE_MISSING_DELAY_MS;
    }

    private static void collectMacLiterals(String raw, Set<String> sink) {
        if (raw == null || raw.length() < 17) return;
        Matcher matcher = BLUETOOTH_MAC_PATTERN.matcher(raw);
        while (matcher.find()) {
            sink.add(matcher.group(1).toUpperCase(Locale.ROOT));
        }
    }

    private static boolean isUsableBlePeer(ConnectedBlePeer peer) {
        return peer != null && peer.lowEnergy() && !normalizeAddress(peer.address()).isEmpty();
    }

    private static String normalizeUpperMac(String address) {
        String trimmed = normalizeAddress(address);
        return trimmed.isEmpty() ? "" : trimmed.toUpperCase(Locale.ROOT);
    }

    private static String normalizeAddress(String address) {
        return address == null ? "" : address.trim();
    }
}
