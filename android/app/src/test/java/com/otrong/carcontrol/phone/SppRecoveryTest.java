package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public final class SppRecoveryTest {
    @Test public void listenerDecisionsFollowPermissionAndThreadRecovery() {
        assertEquals(SppRecovery.Decision.STOPPED, SppRecovery.decide(false, true, true, false));
        assertEquals(SppRecovery.Decision.WAIT_PERMISSION, SppRecovery.decide(true, false, true, true));
        assertEquals(SppRecovery.Decision.WAIT_PERMISSION, SppRecovery.decide(true, false, false, false));
        assertEquals(SppRecovery.Decision.WAIT_BLUETOOTH, SppRecovery.decide(true, true, false, true));
        assertEquals(SppRecovery.Decision.RESTART, SppRecovery.decide(true, true, true, false));
        assertEquals(SppRecovery.Decision.HEALTHY, SppRecovery.decide(true, true, true, true));
    }

    @Test public void dualListenerDecisionsRestartWhenEitherSecureOrCompatExits() {
        assertEquals(SppRecovery.Decision.HEALTHY, SppRecovery.decide(true, true, true, true, true));
        assertEquals(SppRecovery.Decision.RESTART, SppRecovery.decide(true, true, true, true, false));
        assertEquals(SppRecovery.Decision.RESTART, SppRecovery.decide(true, true, true, false, true));
        assertEquals(SppRecovery.Decision.RESTART, SppRecovery.decide(true, true, true, false, false));
        assertEquals(SppRecovery.Decision.WAIT_BLUETOOTH, SppRecovery.decide(true, true, false, true, true));
        assertEquals(SppRecovery.Decision.WAIT_PERMISSION, SppRecovery.decide(true, false, true, true, true));
    }

    @Test public void serviceResumesOnlyPreviouslyEnabledAndPermitted() {
        for (boolean enabled : new boolean[]{true, false}) {
            for (boolean running : new boolean[]{true, false}) {
                for (boolean permission : new boolean[]{true, false}) {
                    assertEquals(enabled && !running && permission,
                            SppRecovery.resumeService(enabled, running, permission));
                }
            }
        }
    }

    @Test public void permissionFailureAndPairingBlockRemainReadableEvenWithVelaOrRememberedWatch() {
        String error = "蓝牙直连不可用：请允许附近设备权限";
        assertTrue(WearLink.combineStatus("等待手环连接", error, false, true).startsWith(error));
        assertTrue(WearLink.combineStatus("已收到手环消息", error, false, false).startsWith(error));
        assertEquals("手表已连接（蓝牙直连）", WearLink.combineStatus("等待手环连接", "手表已连接（蓝牙直连）", true));
        assertNotEquals(BluetoothWatchLink.SERVICE_UUID, BluetoothWatchLink.INSECURE_SERVICE_UUID);
    }

    @Test public void listenerFailureExponentialBackoffAndConsecutiveGuidancePreventHarmonyApi36Spam() {
        // 1. Exponential backoff sequence: 1.5s -> 3s -> 6s -> 12s -> 24s -> 48s -> 60s cap (FB-261229-C3ZX)
        assertEquals(1_500L, SppRecovery.listenerRetryDelayMs(0));
        assertEquals(1_500L, SppRecovery.listenerRetryDelayMs(1));
        assertEquals(3_000L, SppRecovery.listenerRetryDelayMs(2));
        assertEquals(6_000L, SppRecovery.listenerRetryDelayMs(3));
        assertEquals(12_000L, SppRecovery.listenerRetryDelayMs(4));
        assertEquals(24_000L, SppRecovery.listenerRetryDelayMs(5));
        assertEquals(48_000L, SppRecovery.listenerRetryDelayMs(6));
        assertEquals(60_000L, SppRecovery.listenerRetryDelayMs(7));
        assertEquals(60_000L, SppRecovery.listenerRetryDelayMs(20));

        // 2. Dual RFCOMM parallel failures combine by completed round instead of double-counting secure + compat
        assertEquals(0, SppRecovery.combinedDualListenerFailureStreak(0, 0, true));
        assertEquals(1, SppRecovery.combinedDualListenerFailureStreak(1, 0, true));
        assertEquals(1, SppRecovery.combinedDualListenerFailureStreak(1, 1, true));
        assertEquals(2, SppRecovery.combinedDualListenerFailureStreak(2, 2, true));
        assertEquals(3, SppRecovery.combinedDualListenerFailureStreak(3, 2, false));
        assertEquals(3, SppRecovery.combinedDualListenerFailureStreak(3, 3, true));

        // 3. Status reason & diagnostic code escalate cleanly at threshold (3) and remain surfaced by WearLink
        assertEquals("监听失效，正在退避重试", SppRecovery.listenerFailedReason(1));
        assertEquals("监听失效，正在退避重试", SppRecovery.listenerFailedReason(2));
        assertEquals("listener_failed", SppRecovery.listenerFailedDiagnosticCode(1));
        assertEquals("listener_failed", SppRecovery.listenerFailedDiagnosticCode(2));

        String escalatedReason = SppRecovery.listenerFailedReason(3);
        assertTrue(escalatedReason.contains("蓝牙"));
        assertTrue(escalatedReason.contains("权限"));
        assertEquals(escalatedReason, SppRecovery.listenerFailedReason(8));
        assertEquals("listener_failed_backoff", SppRecovery.listenerFailedDiagnosticCode(3));
        assertEquals("listener_failed_backoff", SppRecovery.listenerFailedDiagnosticCode(8));

        String escalatedFullStatus = "蓝牙直连不可用：" + escalatedReason;
        assertTrue(WearLink.combineStatus("等待手环连接", escalatedFullStatus, false, true)
                .startsWith(escalatedFullStatus));
        assertTrue(SppRecovery.permissionRevokedReason(3).contains("权限"));
    }

    @Test public void broadcastResetAndUserPresentCooldownAllowImmediateRecoveryWithoutResettingLoop() {
        assertTrue(SppRecovery.shouldResetBackoffOnBroadcast(
                BluetoothAdapter.ACTION_STATE_CHANGED, BluetoothAdapter.STATE_ON));
        assertFalse(SppRecovery.shouldResetBackoffOnBroadcast(
                BluetoothAdapter.ACTION_STATE_CHANGED, BluetoothAdapter.STATE_OFF));
        assertFalse(SppRecovery.shouldResetBackoffOnBroadcast(
                BluetoothAdapter.ACTION_STATE_CHANGED, BluetoothAdapter.STATE_TURNING_ON));
        assertTrue(SppRecovery.shouldResetBackoffOnBroadcast(
                BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothAdapter.ERROR));
        assertFalse(SppRecovery.shouldResetBackoffOnBroadcast(
                Intent.ACTION_USER_PRESENT, BluetoothAdapter.STATE_ON));

        // User unlock wakes backoff once (subject to 15s cooldown) only when failures > 0
        assertFalse(SppRecovery.shouldWakeBackoffOnUserPresent(10_000L, 0L, 0));
        assertTrue(SppRecovery.shouldWakeBackoffOnUserPresent(10_000L, 0L, 2));
        assertFalse(SppRecovery.shouldWakeBackoffOnUserPresent(20_000L, 10_000L, 2));
        assertTrue(SppRecovery.shouldWakeBackoffOnUserPresent(
                10_000L + SppRecovery.USER_PRESENT_RETRY_COOLDOWN_MS, 10_000L, 2));
    }

    @Test public void bluetoothWatchLinkSourceUsesWaitableBackoffAndStabilizationWindow() throws Exception {
        List<String> candidates = Arrays.asList(
                "src/main/java/com/otrong/carcontrol/phone/BluetoothWatchLink.java",
                "app/src/main/java/com/otrong/carcontrol/phone/BluetoothWatchLink.java",
                "android/app/src/main/java/com/otrong/carcontrol/phone/BluetoothWatchLink.java");
        Path sourcePath = null;
        for (int i = 0; i < candidates.size(); i++) {
            Path p = Paths.get(candidates.get(i));
            if (Files.isRegularFile(p)) {
                sourcePath = p;
                break;
            }
        }
        assertNotNull("BluetoothWatchLink.java must be readable in unit test", sourcePath);
        String src = new String(Files.readAllBytes(sourcePath), StandardCharsets.UTF_8);
        assertFalse("Must not use blind fixed 1.5s Thread.sleep loop", src.contains("sleepQuietly(1_500)"));
        assertTrue("Must wait on bluetoothState for exponential backoff", src.contains("awaitRetryBackoff("));
        assertTrue("Must stabilize listener past immediate accept() IOException window before resetting status",
                src.contains("SppRecovery.LISTENER_STABLE_WINDOW_MS"));
        assertTrue("Must escalate consecutive listener failures via SppRecovery.listenerFailedReason",
                src.contains("SppRecovery.listenerFailedReason("));
    }

    @Test public void xiaomiDiscoveryPollSlowsDownDuringScreenOffStandby() {
        assertEquals(5_000L, XiaomiLink.targetNodePollMs(true));
        assertEquals(60_000L, XiaomiLink.targetNodePollMs(false));
    }

    @Test public void xiaomiSteadyReadyPausesScreenOffPollingAndRelaxesInteractivePollTo60Seconds() {
        assertTrue(XiaomiLink.isSteadyReady(true, true, false, false));
        assertFalse(XiaomiLink.isSteadyReady(false, true, false, false));
        assertFalse(XiaomiLink.isSteadyReady(true, false, false, false));
        assertFalse(XiaomiLink.isSteadyReady(true, true, true, false));
        assertFalse(XiaomiLink.isSteadyReady(true, true, false, true));

        // Steady state: screen-off pauses periodic polling (< 0 => 0 wakeups), screen-on relaxes to 60s
        assertEquals(XiaomiLink.STEADY_SCREEN_OFF_POLL_PAUSED_MS,
                XiaomiLink.targetNodePollMs(false, true, true, false, false));
        assertTrue(XiaomiLink.targetNodePollMs(false, true, true, false, false) < 0L);
        assertEquals(60_000L,
                XiaomiLink.targetNodePollMs(true, true, true, false, false));

        // Non-steady recovery states (unbound / listener not ready / retiring / authorizing) keep 5s interactive recovery
        assertEquals(5_000L, XiaomiLink.targetNodePollMs(true, false, true, false, false));
        assertEquals(5_000L, XiaomiLink.targetNodePollMs(true, true, false, false, false));
        assertEquals(5_000L, XiaomiLink.targetNodePollMs(true, true, true, true, false));
        assertEquals(5_000L, XiaomiLink.targetNodePollMs(true, true, true, false, true));
        assertEquals(60_000L, XiaomiLink.targetNodePollMs(false, true, false, false, false));

        // Event-driven broadcast triggers cover screen-on, ACL connect, and bound ACL disconnect
        assertTrue(XiaomiLink.shouldTriggerImmediateRecheckOnBroadcast(Intent.ACTION_SCREEN_ON, false));
        assertTrue(XiaomiLink.shouldTriggerImmediateRecheckOnBroadcast(BluetoothDevice.ACTION_ACL_CONNECTED, false));
        assertTrue(XiaomiLink.shouldTriggerImmediateRecheckOnBroadcast(BluetoothDevice.ACTION_ACL_DISCONNECTED, true));
        assertFalse(XiaomiLink.shouldTriggerImmediateRecheckOnBroadcast(BluetoothDevice.ACTION_ACL_DISCONNECTED, false));
    }

    @Test public void xiaomiMissingWearAppCooldownPreventsRepeatedSecondaryDeviceIpcUntilExpiryOrManualReset() {
        Set<String> checked = new HashSet<String>();
        Set<String> verified = new HashSet<String>();
        Map<String, Long> cooldowns = new HashMap<String, Long>();

        // Primary device verified once -> stays in checked, never re-queried
        assertTrue(XiaomiLink.shouldQueryWearAppInstalled("vela-watch", checked, cooldowns, 1_000L));
        verified.add("vela-watch");
        assertFalse(XiaomiLink.shouldQueryWearAppInstalled("vela-watch", checked, cooldowns, 6_000L));

        // Secondary device without RPK -> isWearAppInstalled returns false -> 5-minute cooldown
        assertTrue(XiaomiLink.shouldQueryWearAppInstalled("mi-scale-sub", checked, cooldowns, 1_000L));
        XiaomiLink.recordMissingWearAppCooldown("mi-scale-sub", checked, cooldowns, 1_200L);

        assertFalse(checked.contains("mi-scale-sub"));
        assertTrue(XiaomiLink.isMissingWearAppCoolingDown("mi-scale-sub", cooldowns, 60_000L));
        assertFalse(XiaomiLink.shouldQueryWearAppInstalled("mi-scale-sub", checked, cooldowns, 60_000L));
        assertFalse(XiaomiLink.shouldQueryWearAppInstalled("mi-scale-sub", checked, cooldowns,
                1_200L + XiaomiLink.MISSING_WEAR_APP_COOLDOWN_MS - 1L));

        // Cooldown naturally expires at 5 minutes
        assertTrue(XiaomiLink.shouldQueryWearAppInstalled("mi-scale-sub", checked, cooldowns,
                1_200L + XiaomiLink.MISSING_WEAR_APP_COOLDOWN_MS));
        XiaomiLink.recordMissingWearAppCooldown("mi-scale-sub", checked, cooldowns, 305_000L);
        assertFalse(XiaomiLink.shouldQueryWearAppInstalled("mi-scale-sub", checked, cooldowns, 310_000L));

        // Manual discoverVela() or ACL reconnect clears cooldown while preserving verified nodes
        XiaomiLink.clearMissingWearAppCooldowns(checked, verified, cooldowns);
        assertTrue(checked.contains("vela-watch"));
        assertFalse(XiaomiLink.isMissingWearAppCoolingDown("mi-scale-sub", cooldowns, 310_000L));
        assertTrue(XiaomiLink.shouldQueryWearAppInstalled("mi-scale-sub", checked, cooldowns, 310_000L));
    }
}
