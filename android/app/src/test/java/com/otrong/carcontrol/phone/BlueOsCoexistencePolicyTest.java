package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class BlueOsCoexistencePolicyTest {

    @Test
    public void onlyAnAlreadyConnectedPeerWithTheSameConfirmedAddressGetsTheSharedProbe() {
        assertTrue(BlueOsCoexistencePolicy.isConfirmedSharedPeer(true, false, "watch-A", "watch-a"));
        assertFalse(BlueOsCoexistencePolicy.isConfirmedSharedPeer(false, false, "watch-a", "watch-a"));
        assertFalse(BlueOsCoexistencePolicy.isConfirmedSharedPeer(true, true, "watch-a", "watch-a"));
        assertFalse(BlueOsCoexistencePolicy.isConfirmedSharedPeer(true, false, "watch-b", "watch-a"));
        assertFalse(BlueOsCoexistencePolicy.isConfirmedSharedPeer(true, false, "watch-a", ""));
        assertFalse(BlueOsCoexistencePolicy.isConfirmedSharedPeer(true, false, "", ""));
    }

    @Test
    public void resolvesDualModeWatchRotatedBleRpaFromVivoHealthConnectedGattPeers() {
        String boundClassicMac = "B4:C1:88:22:FC:5F";
        String staleBleRpa = "5A:10:20:30:40:50";
        String liveRotatedRpa = "6e:91:ab:cd:ef:12";

        // 1. Dual-mode vivo WATCH 6 C5F: bound MAC is Classic BR/EDR, vivo Health holds BLE GATT on rotated RPA
        List<BlueOsCoexistencePolicy.ConnectedBlePeer> peers = List.of(
                new BlueOsCoexistencePolicy.ConnectedBlePeer("AA:BB:CC:11:22:33", "Changan_BLE_Key", true),
                new BlueOsCoexistencePolicy.ConnectedBlePeer(boundClassicMac, "vivo WATCH 6 C5F", false),
                new BlueOsCoexistencePolicy.ConnectedBlePeer(liveRotatedRpa, "vivo WATCH 6 C5F", true));
        assertEquals("6E:91:AB:CD:EF:12",
                BlueOsCoexistencePolicy.resolveConnectedBlePeerAddress(
                        boundClassicMac, staleBleRpa, "vivo WATCH 6 C5F", peers));

        // 2. Truncated 31-byte BLE peer name ("vivo WATCH 6") still uniquely converges onto vivo Health's BLE RPA
        List<BlueOsCoexistencePolicy.ConnectedBlePeer> truncatedPeers = List.of(
                new BlueOsCoexistencePolicy.ConnectedBlePeer(liveRotatedRpa, "vivo WATCH 6", true));
        assertEquals("6E:91:AB:CD:EF:12",
                BlueOsCoexistencePolicy.resolveConnectedBlePeerAddress(
                        boundClassicMac, "", "vivo WATCH 6 C5F", truncatedPeers));

        // 3. Direct cachedBle or bound BLE match takes immediate priority even when peer name is empty
        List<BlueOsCoexistencePolicy.ConnectedBlePeer> unnamedCachedPeers = List.of(
                new BlueOsCoexistencePolicy.ConnectedBlePeer("5a:10:20:30:40:50", "", true));
        assertEquals("5A:10:20:30:40:50",
                BlueOsCoexistencePolicy.resolveConnectedBlePeerAddress(
                        boundClassicMac, staleBleRpa, "vivo WATCH 6 C5F", unnamedCachedPeers));

        // 4. Classic-only BR/EDR peer or ambiguous multiple matching watches returns empty safely
        List<BlueOsCoexistencePolicy.ConnectedBlePeer> classicOnly = List.of(
                new BlueOsCoexistencePolicy.ConnectedBlePeer(boundClassicMac, "vivo WATCH 6 C5F", false));
        assertEquals("",
                BlueOsCoexistencePolicy.resolveConnectedBlePeerAddress(
                        boundClassicMac, "", "vivo WATCH 6 C5F", classicOnly));

        List<BlueOsCoexistencePolicy.ConnectedBlePeer> twoWatches = List.of(
                new BlueOsCoexistencePolicy.ConnectedBlePeer("6E:91:AB:CD:EF:12", "vivo WATCH 6", true),
                new BlueOsCoexistencePolicy.ConnectedBlePeer("7F:11:22:33:44:55", "vivo WATCH 6", true));
        assertEquals("",
                BlueOsCoexistencePolicy.resolveConnectedBlePeerAddress(
                        boundClassicMac, "", "vivo WATCH 6 C5F", twoWatches));
    }

    @Test
    public void capsGattCacheRefreshToOncePerServiceMissingStreakAndBacksOffSharedLinkProbes() {
        // First missing-service check (consecutiveServiceMissing == 0) may refresh once when not on cooldown
        assertTrue(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 0, false));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(true, 0, false));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 0, true));

        // Continuous service_missing streak while watch app is closed must NEVER repeatedly wipe vivo Health's GATT cache
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 1, false));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 2, false));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 10, false));

        // Shared BLE link progressive backoff while watch app is unopened
        assertEquals(3_500L, BlueOsCoexistencePolicy.computeCoexistServiceMissingDelayMs(1, true, true));
        assertEquals(6_000L, BlueOsCoexistencePolicy.computeCoexistServiceMissingDelayMs(1, true, false));
        assertEquals(12_000L, BlueOsCoexistencePolicy.computeCoexistServiceMissingDelayMs(2, true, true));
        assertEquals(20_000L, BlueOsCoexistencePolicy.computeCoexistServiceMissingDelayMs(3, true, false));
        assertEquals(30_000L, BlueOsCoexistencePolicy.computeCoexistServiceMissingDelayMs(4, true, false));
        assertEquals(45_000L, BlueOsCoexistencePolicy.computeCoexistServiceMissingDelayMs(4, false, false));

        // ATT chunk write and cursor-ack -> chunk-read pacing protect BlueOS RTOS GATT event loop
        assertEquals(24L, BlueOsWatchLink.CHUNK_WRITE_PACING_MS);
        assertEquals(16L, BlueOsCoexistencePolicy.CURSOR_READ_PACING_MS);
    }
}
