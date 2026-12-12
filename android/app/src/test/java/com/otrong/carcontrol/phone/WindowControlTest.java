package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.Map;

import static com.otrong.carcontrol.phone.CarAction.WINDOW_OPEN;
import static com.otrong.carcontrol.phone.CarAction.WINDOW_VENT;
import static com.otrong.carcontrol.phone.ControlDirection.CLOSE;
import static com.otrong.carcontrol.phone.ControlDirection.OPEN;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

public final class WindowControlTest {
    @Test public void windowDirectionFollowsRecognizedIconDirectly() {
        assertEquals(OPEN, WindowControl.resolve(OPEN).direction());
        assertEquals(CLOSE, WindowControl.resolve(CLOSE).direction());
        WindowControl.Decision unknown = WindowControl.resolve(null);
        assertNull(unknown.direction());
        assertFalse(unknown.blockedReason().isEmpty());
    }

    @Test public void closeSelectsTheWindowSlotWithTheClosingDirection() {
        var open = control(OPEN, "");
        var close = control(CLOSE, "");
        assertEquals(WINDOW_VENT, WindowControl.preferredCloseAction(Map.of(WINDOW_VENT, close)));
        assertEquals(WINDOW_VENT, WindowControl.preferredCloseAction(Map.of(WINDOW_VENT, close, WINDOW_OPEN, open)));
        assertEquals(WINDOW_OPEN, WindowControl.preferredCloseAction(Map.of(WINDOW_VENT, open, WINDOW_OPEN, close)));
        assertEquals(WINDOW_OPEN, WindowControl.preferredCloseAction(Map.of(WINDOW_VENT, close, WINDOW_OPEN, close)));
    }

    @Test public void closePrefersAnUnblockedButtonAndKeepsTheFallbackForRejection() {
        var close = control(CLOSE, "");
        var loading = control(CLOSE, "加载中");
        assertEquals(WINDOW_VENT, WindowControl.preferredCloseAction(Map.of(WINDOW_VENT, close, WINDOW_OPEN, loading)));

        var openOnly = Map.of(WINDOW_VENT, control(OPEN, ""));
        var selected = openOnly.get(WindowControl.preferredCloseAction(openOnly));
        assertEquals(OPEN, selected.target().direction());
        assertFalse(MiHomeVoice.Command.WINDOW_CLOSE.directionBlock(selected.target().direction()).isEmpty());
    }

    @Test public void togglePrefersClosingOpenWindowAndFallsBackToAvailableSlot() {
        var open = control(OPEN, "");
        var close = control(CLOSE, "");
        var loadingClose = control(CLOSE, "加载中");
        assertEquals(WINDOW_VENT, WindowControl.preferredToggleAction(Map.of(WINDOW_VENT, open)));
        assertEquals(WINDOW_VENT, WindowControl.preferredToggleAction(Map.of(WINDOW_VENT, close)));
        assertEquals(WINDOW_OPEN, WindowControl.preferredToggleAction(Map.of(WINDOW_OPEN, open)));
        assertEquals(WINDOW_OPEN, WindowControl.preferredToggleAction(Map.of(WINDOW_OPEN, close)));
        assertEquals(WINDOW_VENT, WindowControl.preferredToggleAction(Map.of(WINDOW_VENT, close, WINDOW_OPEN, open)));
        assertEquals(WINDOW_OPEN, WindowControl.preferredToggleAction(Map.of(WINDOW_VENT, open, WINDOW_OPEN, close)));
        assertEquals(WINDOW_OPEN, WindowControl.preferredToggleAction(Map.of(WINDOW_VENT, open, WINDOW_OPEN, open)));
        assertEquals(WINDOW_VENT, WindowControl.preferredToggleAction(Map.of(WINDOW_VENT, close, WINDOW_OPEN, loadingClose)));
        assertEquals(WINDOW_VENT, WindowControl.preferredToggleAction(Map.of(WINDOW_VENT, control(null, "请刷新银河卡片，核对车窗状态"))));
        assertEquals(WINDOW_OPEN, WindowControl.preferredToggleAction(Map.of()));
    }

    private static BrandAdapter.Control control(ControlDirection direction, String blockedReason) {
        var target = new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 1, 1, "window", "", "", "",
                direction, null, 0);
        return new BrandAdapter.Control(target, blockedReason);
    }
}
