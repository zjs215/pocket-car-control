package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression tests for FB-261227-GZFU / FB-261226-QPLG (iQOO WATCH GT2 / vivo WATCH GT2
 * on ColorOS & OriginOS):
 * <ul>
 *   <li>Settle delay after 10s {@code att_timeout} MTU fallback so Android/ColorOS finishes tearing
 *       down the wedged ATT client instead of re-attaching 350ms later to a zombie {@code STATE_CONNECTED}
 *       bearer and hanging 10s in {@code service_discovery_timeout};</li>
 *   <li>Bonded GATT cache refresh ({@code gatt_stale_handle_refresh}) when {@code onServicesDiscovered}
 *       returns a cached {@code MAILBOX_UUID} whose previous 20B session stalled before receiving any
 *       valid watch frame;</li>
 *   <li>Passive {@code BOUND_ADDRESS_ONLY} wake suppression and non-resetting failure counters after
 *       pre-frame {@code att_timeout} so closed/frozen watch sessions do not loop every 11 seconds;</li>
 *   <li>Fine-grained {@code att_timeout_reset_write} vs {@code att_timeout_initial_read} classification
 *       and actionable foreground/keep-alive guidance after repeated post-refresh handshake stalls.</li>
 * </ul>
 */
public final class BlueOsHandshakeStallSelfHealTest {

    @Test
    public void legacyMtuFallbackSettlesAfterAttTimeoutToAvoidZombieBearerServiceDiscoveryHang() {
        assertEquals(BlueOsWatchLink.ATT_TIMEOUT_MTU_FALLBACK_SETTLE_MS,
                BlueOsWatchLink.legacyMtuFallbackRetryDelayMs("att_timeout"));
        assertEquals(1_200L, BlueOsWatchLink.ATT_TIMEOUT_MTU_FALLBACK_SETTLE_MS);

        assertEquals(BlueOsWatchLink.FAST_LEGACY_MTU_FALLBACK_RETRY_MS,
                BlueOsWatchLink.legacyMtuFallbackRetryDelayMs("mtu_negotiation_timeout"));
        assertEquals(BlueOsWatchLink.FAST_LEGACY_MTU_FALLBACK_RETRY_MS,
                BlueOsWatchLink.legacyMtuFallbackRetryDelayMs("write_status_133"));
        assertEquals(BlueOsWatchLink.FAST_LEGACY_MTU_FALLBACK_RETRY_MS,
                BlueOsWatchLink.legacyMtuFallbackRetryDelayMs(null));
    }

    @Test
    public void cachedServiceRefreshesOnNextDiscoveryAfterPreFrameHandshakeStall() {
        assertFalse(BlueOsWatchLink.shouldRefreshCachedServiceAfterHandshakeStall(0, false, false));
        assertTrue(BlueOsWatchLink.shouldRefreshCachedServiceAfterHandshakeStall(1, false, false));
        // Cap stale-handle BluetoothGatt.refresh() to once per stall streak so vivo Health GATT cache is never wiped in a loop
        assertFalse(BlueOsWatchLink.shouldRefreshCachedServiceAfterHandshakeStall(2, false, false));
        assertFalse(BlueOsWatchLink.shouldRefreshCachedServiceAfterHandshakeStall(3, false, false));

        // Never double-refresh inside the same GATT connection attempt or while refresh cooldown is active
        assertFalse(BlueOsWatchLink.shouldRefreshCachedServiceAfterHandshakeStall(1, true, false));
        assertFalse(BlueOsWatchLink.shouldRefreshCachedServiceAfterHandshakeStall(1, false, true));
    }

    @Test
    public void passiveBoundAddressOnlyWakeIsSuppressedAfterPreFrameTimeoutAndDoesNotResetBackoff() {
        assertTrue(BlueOsWatchLink.shouldSuppressPassiveBoundWakeAfterFailure(false, "att_timeout"));
        assertTrue(BlueOsWatchLink.shouldSuppressPassiveBoundWakeAfterFailure(false, "service_discovery_timeout"));
        assertFalse(BlueOsWatchLink.shouldSuppressPassiveBoundWakeAfterFailure(true, "att_timeout"));
        assertFalse(BlueOsWatchLink.shouldSuppressPassiveBoundWakeAfterFailure(false, "peer_disconnected"));
        assertFalse(BlueOsWatchLink.shouldSuppressPassiveBoundWakeAfterFailure(false, null));

        // Only explicit FOREGROUND_SERVICE advertisements reset consecutiveConnectFailures;
        // BOUND_ADDRESS_ONLY watch-name beacons must preserve backoff when watch app is closed/frozen
        assertTrue(BlueOsWatchLink.shouldResetConnectFailuresOnScanMatch(
                BlueOsWatchLink.ScanMatchKind.FOREGROUND_SERVICE));
        assertTrue(BlueOsWatchLink.shouldResetConnectFailuresOnScanMatch(
                BlueOsWatchLink.ScanMatchKind.FOREGROUND_SERVICE, 0));
        // Ongoing pre-frame handshake stall must NOT let continuous watch advertisements wipe backoff counters
        assertFalse(BlueOsWatchLink.shouldResetConnectFailuresOnScanMatch(
                BlueOsWatchLink.ScanMatchKind.FOREGROUND_SERVICE, 1));
        assertFalse(BlueOsWatchLink.shouldResetConnectFailuresOnScanMatch(
                BlueOsWatchLink.ScanMatchKind.FOREGROUND_SERVICE, 2));

        // Progressive wake-scan cooldown prevents 1.5s scan reconnect storm when watch JS engine is stalled
        assertEquals(1_500L, BlueOsWatchLink.computeHandshakeStallWakeCooldownMs(0, true));
        assertEquals(4_000L, BlueOsWatchLink.computeHandshakeStallWakeCooldownMs(1, true));
        assertEquals(10_000L, BlueOsWatchLink.computeHandshakeStallWakeCooldownMs(2, true));
        assertEquals(20_000L, BlueOsWatchLink.computeHandshakeStallWakeCooldownMs(3, true));
        assertEquals(30_000L, BlueOsWatchLink.computeHandshakeStallWakeCooldownMs(4, true));
        assertEquals(45_000L, BlueOsWatchLink.computeHandshakeStallWakeCooldownMs(4, false));
        assertFalse(BlueOsWatchLink.shouldResetConnectFailuresOnScanMatch(
                BlueOsWatchLink.ScanMatchKind.BOUND_ADDRESS_ONLY));
        assertFalse(BlueOsWatchLink.shouldResetConnectFailuresOnScanMatch(
                BlueOsWatchLink.ScanMatchKind.STANDBY_SERVICE));
        assertFalse(BlueOsWatchLink.shouldResetConnectFailuresOnScanMatch(
                BlueOsWatchLink.ScanMatchKind.NONE));
    }

    @Test
    public void classifiesAttTimeoutStageAndEscalatesActionablePromptOnRepeatedHandshakeStalls() {
        assertEquals("att_timeout_reset_write",
                BlueOsWatchLink.classifyAttTimeoutCode(true, false, false));
        assertEquals("att_timeout_initial_read",
                BlueOsWatchLink.classifyAttTimeoutCode(false, true, false));
        assertEquals("att_timeout_write",
                BlueOsWatchLink.classifyAttTimeoutCode(true, true, false));
        assertEquals("att_timeout_write",
                BlueOsWatchLink.classifyAttTimeoutCode(true, true, true));
        assertEquals("att_timeout_read",
                BlueOsWatchLink.classifyAttTimeoutCode(false, true, true));

        String defaultTimeoutStatus = "蓝河手表响应超时，正在自动重连…";
        assertEquals(defaultTimeoutStatus,
                BlueOsWatchLink.resolveSessionFailureStatus(defaultTimeoutStatus, "att_timeout", 0));
        assertEquals(defaultTimeoutStatus,
                BlueOsWatchLink.resolveSessionFailureStatus(defaultTimeoutStatus, "att_timeout", 1));

        String escalated = BlueOsWatchLink.resolveSessionFailureStatus(defaultTimeoutStatus, "att_timeout", 2);
        assertTrue(escalated.contains("腕上车控"));
        assertTrue(escalated.contains("vivo 运动健康"));

        assertEquals("蓝河服务发现超时，正在自动重连…",
                BlueOsWatchLink.resolveSessionFailureStatus(
                        "蓝河服务发现超时，正在自动重连…", "service_discovery_timeout", 3));
    }

    @Test
    public void activateMailboxSessionDefersPeerVerifiedResetUntilFirstValidWatchFrameArrives() throws Exception {
        Path linkPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/BlueOsWatchLink.java",
                "src/main/java/com/otrong/carcontrol/phone/BlueOsWatchLink.java");
        String src = new String(Files.readAllBytes(linkPath), StandardCharsets.UTF_8);

        int activateStart = src.indexOf("private void activateMailboxSession(");
        int activateEnd = src.indexOf("private void beginServiceDiscovery(", activateStart);
        assertTrue(activateStart > 0 && activateEnd > activateStart);
        String activateBody = src.substring(activateStart, activateEnd);
        assertFalse("activateMailboxSession must not prematurely wipe consecutiveConnectFailures before watch frame",
                activateBody.contains("consecutiveConnectFailures = 0"));
        assertFalse("activateMailboxSession must not prematurely clear passive wake guard before watch frame",
                activateBody.contains("requireServiceSignalForPassiveWake = false"));
        assertTrue(activateBody.contains("armFastPollWindow()"));
        assertTrue(src.contains("gatt_stale_handle_refresh"));
    }

    private static Path resolveProjectFile(String fromRepoRoot, String fromModuleDir) {
        Path p1 = Paths.get(fromModuleDir);
        if (Files.isRegularFile(p1)) return p1;
        Path p2 = Paths.get("app", fromModuleDir);
        if (Files.isRegularFile(p2)) return p2;
        return Paths.get("..", fromRepoRoot);
    }
}
