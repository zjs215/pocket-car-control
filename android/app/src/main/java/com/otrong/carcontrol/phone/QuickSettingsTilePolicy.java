package com.otrong.carcontrol.phone;

/**
 * Pure-Java presentation and lock-screen gating policy for Android Quick Settings tiles.
 */
final class QuickSettingsTilePolicy {
    enum TileState { UNAVAILABLE, INACTIVE, ACTIVE }

    record Presentation(TileState state, String label, String subtitle, boolean requiresUnlock) {}

    private QuickSettingsTilePolicy() {}

    static final class Request {
        private final CarAction action;
        private final String key;
        private final long created;
        private boolean consumed;

        Request(CarAction action, BrandAdapter.Target target, long now) {
            this.action = action;
            key = target.key();
            created = now;
        }

        boolean consume(CarAction requested, BrandAdapter.Control current, long now) {
            if (consumed) return false;
            consumed = true;
            return now >= created && now - created < 15_000 && action == requested
                    && evaluate(action, true, current).state() != TileState.UNAVAILABLE
                    && key.equals(current.target().key());
        }
    }

    static Presentation evaluate(CarAction action, boolean armed, BrandAdapter.Control control) {
        String label = action == null ? "车控" : action.label;
        if (action == null) {
            return new Presentation(TileState.UNAVAILABLE, label, "不支持的功能", false);
        }
        if (!armed) {
            return new Presentation(TileState.UNAVAILABLE, label, "请先开启允许车控", false);
        }
        if (control == null) {
            return new Presentation(TileState.UNAVAILABLE, label, "未映射", false);
        }
        if (!control.ready()) {
            String reason = control.blockedReason() == null || control.blockedReason().isEmpty()
                    ? "暂不可用" : control.blockedReason();
            return new Presentation(TileState.UNAVAILABLE, label, reason, false);
        }
        BrandAdapter.Target target = control.target();
        if (target == null) return new Presentation(TileState.UNAVAILABLE, label, "未映射", false);
        if ((action == CarAction.LOCK || action.isWindow() || action.isSwitch())
                && !action.acceptsDirection(target.direction())) {
            return new Presentation(TileState.UNAVAILABLE, label, "请先核对操作方向", false);
        }
        ControlDirection direction = target.direction();
        if (action == CarAction.LOCK) {
            if (direction == ControlDirection.UNLOCK) {
                return new Presentation(TileState.ACTIVE, label, "已闭锁 · 点击解锁", true);
            }
            if (direction == ControlDirection.LOCK) {
                return new Presentation(TileState.INACTIVE, label, "已解锁 · 点击上锁", true);
            }
        }
        if (action.isWindow()) {
            if (direction == ControlDirection.CLOSE) {
                return new Presentation(TileState.ACTIVE, label, "已开启 · 点击关窗", true);
            }
            return new Presentation(TileState.INACTIVE, label, "点击" + label, true);
        }
        if (action.isSwitch()) {
            if (direction == ControlDirection.CLOSE) {
                return new Presentation(TileState.ACTIVE, label, "已开启", true);
            }
            return new Presentation(TileState.INACTIVE, label, "已关闭", true);
        }
        return new Presentation(TileState.INACTIVE, label, "点击" + label, true);
    }
}
