package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothDevice;
import android.content.Intent;

import org.junit.Test;

import java.util.HashMap;
import java.util.HashSet;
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
        Set<String> checked = new HashSet<>();
        Set<String> verified = new HashSet<>();
        Map<String, Long> cooldowns = new HashMap<>();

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
