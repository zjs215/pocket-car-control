package com.otrong.carcontrol.phone;

import java.util.Map;

import static com.otrong.carcontrol.phone.CarAction.WINDOW_OPEN;
import static com.otrong.carcontrol.phone.CarAction.WINDOW_VENT;
import static com.otrong.carcontrol.phone.ControlDirection.CLOSE;
import static com.otrong.carcontrol.phone.ControlDirection.OPEN;

final class WindowControl {
    record Decision(ControlDirection direction, String blockedReason) {}

    private static final Decision OPEN_WINDOW = new Decision(OPEN, "");
    private static final Decision CLOSE_WINDOW = new Decision(CLOSE, "");
    private static final Decision UNKNOWN = new Decision(null, "请刷新官方卡片，核对车窗状态");

    private WindowControl() {}

    static Decision resolve(ControlDirection iconDirection) {
        if (iconDirection == CLOSE) return CLOSE_WINDOW;
        return iconDirection == OPEN ? OPEN_WINDOW : UNKNOWN;
    }

    static CarAction preferredCloseAction(Map<CarAction, BrandAdapter.Control> controls) {
        BrandAdapter.Control full = controls.get(WINDOW_OPEN);
        BrandAdapter.Control vent = controls.get(WINDOW_VENT);
        if (canClose(full)) return WINDOW_OPEN;
        if (canClose(vent)) return WINDOW_VENT;
        // Let the caller report the existing block reason when neither button can close.
        return full == null && vent != null ? WINDOW_VENT : WINDOW_OPEN;
    }

    static CarAction preferredToggleAction(Map<CarAction, BrandAdapter.Control> controls) {
        BrandAdapter.Control full = controls.get(WINDOW_OPEN);
        BrandAdapter.Control vent = controls.get(WINDOW_VENT);
        if (canClose(full)) return WINDOW_OPEN;
        if (canClose(vent)) return WINDOW_VENT;
        if (canOpen(full)) return WINDOW_OPEN;
        if (canOpen(vent)) return WINDOW_VENT;
        return full == null && vent != null ? WINDOW_VENT : WINDOW_OPEN;
    }

    private static boolean canOpen(BrandAdapter.Control control) {
        return control != null && control.ready() && control.target() != null
                && control.target().direction() == OPEN;
    }

    private static boolean canClose(BrandAdapter.Control control) {
        return control != null && control.ready() && control.target() != null
                && control.target().direction() == CLOSE;
    }
}
