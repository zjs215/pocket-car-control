package com.otrong.carcontrol.phone;

import org.junit.Test;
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
}
