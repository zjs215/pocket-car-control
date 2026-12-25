package com.otrong.carcontrol.phone;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure-Java coexistence policies for sharing Android's BLE GATT client multiplexer with
 * {@code com.vivo.health} on dual-mode BlueOS watches (such as vivo WATCH 6 / iQOO WATCH GT).
 */
final class BlueOsCoexistencePolicy {
    static final long CURSOR_READ_PACING_MS = 16L;
    static final long COEXIST_RECENT_SERVICE_MISSING_DELAY_MS = 3_500L;
    static final long COEXIST_FIRST_SERVICE_MISSING_DELAY_MS = 6_000L;
    static final long COEXIST_SECOND_SERVICE_MISSING_DELAY_MS = 12_000L;
    static final long COEXIST_THIRD_SERVICE_MISSING_DELAY_MS = 20_000L;
    static final long COEXIST_INTERACTIVE_MAX_SERVICE_MISSING_DELAY_MS = 30_000L;
    static final long COEXIST_BACKGROUND_MAX_SERVICE_MISSING_DELAY_MS = 45_000L;

    private BlueOsCoexistencePolicy() {}

    record ConnectedBlePeer(String address, String name, boolean lowEnergy) {}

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
        // Allow at most ONE bounded interactive retry refresh (consecutiveServiceMissing == 2)
        // when the user opens 腕上车控 on the watch while already holding an unlocked phone. Once
        // consecutiveServiceMissing >= 3 (watch app exited), suppress all further refreshes until
        // a real wakeup signal (watch SERVICE_UUID adv, screen wake, ACL reconnect, or manual tap)
        // resets consecutiveServiceMissing to 0, preserving vivo Health notifications intact.
        return screenInteractive && consecutiveServiceMissing == 2;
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

    private static boolean isUsableBlePeer(ConnectedBlePeer peer) {
        return peer != null && peer.lowEnergy() && !normalizeAddress(peer.address()).isEmpty();
    }

    private static String normalizeAddress(String address) {
        return address == null ? "" : address.trim();
    }
}
