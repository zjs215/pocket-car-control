package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class ProximityDynamicIslandOverlayTest {
    @Test public void formatsVehicleTitleBadgeAndFeedback() {
        assertEquals("银河星舰7 · 尾号 12:34 · 已靠近",
                ProximityDynamicIslandOverlay.titleFor("银河星舰7 · 尾号 12:34"));
        assertEquals("蓝牙钥匙 · 已靠近车辆", ProximityDynamicIslandOverlay.titleFor(" "));

        assertEquals("已闭锁", ProximityDynamicIslandOverlay.lockBadgeFor(KeyLockRefreshCoordinator.LockState.LOCKED));
        assertEquals("已解锁", ProximityDynamicIslandOverlay.lockBadgeFor(KeyLockRefreshCoordinator.LockState.UNLOCKED));
        assertEquals("车旁近场", ProximityDynamicIslandOverlay.lockBadgeFor(KeyLockRefreshCoordinator.LockState.UNKNOWN));

        assertEquals("当前已闭锁 · 点击解锁或上锁",
                ProximityDynamicIslandOverlay.subtitleFor(KeyLockRefreshCoordinator.LockState.LOCKED, ""));
        assertEquals("已通过官方通知派发解锁",
                ProximityDynamicIslandOverlay.subtitleFor(KeyLockRefreshCoordinator.LockState.LOCKED, "已通过官方通知派发解锁"));
    }
}
