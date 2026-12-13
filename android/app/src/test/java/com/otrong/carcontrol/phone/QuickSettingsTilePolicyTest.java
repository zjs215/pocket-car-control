package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class QuickSettingsTilePolicyTest {
    @Test public void unavailableWhenUnarmedUnmappedOrBlocked() {
        var unarmed = QuickSettingsTilePolicy.evaluate(CarAction.LOCK, false,
                control(ControlDirection.UNLOCK, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.UNAVAILABLE, unarmed.state());
        assertEquals("请先开启允许车控", unarmed.subtitle());

        var unmapped = QuickSettingsTilePolicy.evaluate(CarAction.CLIMATE, true, null);
        assertEquals(QuickSettingsTilePolicy.TileState.UNAVAILABLE, unmapped.state());
        assertEquals("未映射", unmapped.subtitle());

        var blocked = QuickSettingsTilePolicy.evaluate(CarAction.TRUNK, true,
                control(ControlDirection.OPEN, "行驶中不可开启"));
        assertEquals(QuickSettingsTilePolicy.TileState.UNAVAILABLE, blocked.state());
        assertEquals("行驶中不可开启", blocked.subtitle());
    }

    @Test public void lockAndWindowRespectActiveStateAndLockscreenGate() {
        var locked = QuickSettingsTilePolicy.evaluate(CarAction.LOCK, true,
                control(ControlDirection.UNLOCK, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.ACTIVE, locked.state());
        assertEquals("已闭锁 · 点击解锁", locked.subtitle());
        assertTrue(locked.requiresUnlock());

        var unlocked = QuickSettingsTilePolicy.evaluate(CarAction.LOCK, true,
                control(ControlDirection.LOCK, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, unlocked.state());
        assertEquals("已解锁 · 点击上锁", unlocked.subtitle());
        assertTrue(unlocked.requiresUnlock());

        var openWindow = QuickSettingsTilePolicy.evaluate(CarAction.WINDOW_VENT, true,
                control(ControlDirection.OPEN, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, openWindow.state());
        assertTrue(openWindow.requiresUnlock());

        var closeWindow = QuickSettingsTilePolicy.evaluate(CarAction.WINDOW_VENT, true,
                control(ControlDirection.CLOSE, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.ACTIVE, closeWindow.state());
        assertTrue(closeWindow.requiresUnlock());
    }

    @Test public void switchAndMomentaryActionsEvaluateCleanly() {
        var climateOn = QuickSettingsTilePolicy.evaluate(CarAction.CLIMATE, true,
                control(ControlDirection.CLOSE, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.ACTIVE, climateOn.state());
        assertEquals("已开启", climateOn.subtitle());
        assertTrue(climateOn.requiresUnlock());

        var climateOff = QuickSettingsTilePolicy.evaluate(CarAction.CLIMATE, true,
                control(ControlDirection.OPEN, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, climateOff.state());
        assertEquals("已关闭", climateOff.subtitle());

        var trunk = QuickSettingsTilePolicy.evaluate(CarAction.TRUNK, true,
                control(ControlDirection.OPEN, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, trunk.state());
        assertTrue(trunk.requiresUnlock());

        var find = QuickSettingsTilePolicy.evaluate(CarAction.FIND, true,
                control(ControlDirection.OPEN, ""));
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, find.state());
        assertTrue(find.requiresUnlock());
    }

    @Test public void ambiguousDirectionsAreUnavailable() {
        for (var action : new CarAction[]{CarAction.LOCK, CarAction.WINDOW_OPEN, CarAction.CLIMATE}) {
            assertEquals(QuickSettingsTilePolicy.TileState.UNAVAILABLE,
                    QuickSettingsTilePolicy.evaluate(action, true, control(null, "")).state());
        }
    }

    @Test public void requestsAreBoundToOneTargetAndExpire() {
        var c = control(ControlDirection.UNLOCK, "");
        var request = new QuickSettingsTilePolicy.Request(CarAction.LOCK, c.target(), 0);
        assertFalse(request.consume(CarAction.LOCK, control(ControlDirection.LOCK, ""), 100));
        assertFalse(request.consume(CarAction.LOCK, c, 101));
        assertFalse(new QuickSettingsTilePolicy.Request(CarAction.LOCK, c.target(), 0)
                .consume(CarAction.LOCK, c, 15000));
        assertFalse(new QuickSettingsTilePolicy.Request(CarAction.LOCK, c.target(), 0)
                .consume(CarAction.TRUNK, c, 10));
        var once = new QuickSettingsTilePolicy.Request(CarAction.LOCK, c.target(), 0);
        assertTrue(once.consume(CarAction.LOCK, c, 100));
        assertFalse(once.consume(CarAction.LOCK, c, 101));
    }

    private static BrandAdapter.Control control(ControlDirection direction, String blockedReason) {
        var target = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 1, 1L, "slot", "fp", "测试", "", direction, null, 0L);
        return new BrandAdapter.Control(target, blockedReason);
    }
}
