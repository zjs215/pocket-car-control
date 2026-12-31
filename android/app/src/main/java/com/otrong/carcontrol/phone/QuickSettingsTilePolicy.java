package com.otrong.carcontrol.phone;

/**
 * Pure-Java presentation and lock-screen gating policy for Android Quick Settings tiles.
 */
final class QuickSettingsTilePolicy {
    static final String DIRECTION_UNKNOWN_TILE_SUBTITLE = "方向待确认 · 点此查看";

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
            return consume(requested, current, now, true);
        }

        boolean consume(CarAction requested, BrandAdapter.Control current, long now, boolean switchStateCheck) {
            if (consumed) return false;
            consumed = true;
            return now >= created && now - created < 15_000 && action == requested
                    && evaluate(action, true, current, switchStateCheck).state() != TileState.UNAVAILABLE
                    && key.equals(current.target().key());
        }
    }

    static boolean isDirectionUnknownTileBlock(CarAction action,
                                               BrandAdapter.Control control,
                                               Presentation presentation,
                                               boolean switchStateCheck) {
        if (!switchStateCheck || control == null || control.target() == null) {
            return false;
        }
        if (GarageApp.isDirectionUnknownBlock(control)) {
            return true;
        }
        String sub = presentation == null || presentation.subtitle() == null ? "" : presentation.subtitle().trim();
        if (DIRECTION_UNKNOWN_TILE_SUBTITLE.equals(sub) || "请先核对操作方向".equals(sub)) {
            return true;
        }
        ControlDirection dir = control.target().direction() != null
                ? control.target().direction() : control.wearDirection();
        return control.ready()
                && dir == null
                && control.target().brand() != BrandConfig.Brand.LYNKCO
                && !control.statelessTap()
                && action != null
                && (action == CarAction.LOCK || action.isWindow() || action.isSwitch());
    }

    static Presentation evaluate(CarAction action, boolean armed, BrandAdapter.Control control) {
        return evaluate(null, action, armed, control, true);
    }

    static Presentation evaluate(CarAction action, boolean armed, BrandAdapter.Control control, boolean switchStateCheck) {
        return evaluate(null, action, armed, control, switchStateCheck);
    }

    static Presentation evaluate(BrandConfig brand, CarAction action, boolean armed, BrandAdapter.Control control) {
        return evaluate(brand, action, armed, control, true);
    }

    static Presentation evaluate(BrandConfig brand, CarAction action, boolean armed,
                                 BrandAdapter.Control control, boolean switchStateCheck) {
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
        if (!ActionRouter.isControlUsableWithStatePolicy(control, switchStateCheck)) {
            if (switchStateCheck && GarageApp.isDirectionUnknownBlock(control)) {
                return new Presentation(TileState.UNAVAILABLE, label, DIRECTION_UNKNOWN_TILE_SUBTITLE, false);
            }
            String reason = control.blockedReason() == null || control.blockedReason().isEmpty()
                    ? "暂不可用" : control.blockedReason();
            return new Presentation(TileState.UNAVAILABLE, label, reason, false);
        }
        BrandAdapter.Target target = control.target();
        if (target == null) return new Presentation(TileState.UNAVAILABLE, label, "未映射", false);
        if (action == CarAction.WINDOW_OPEN && target.brand() == BrandConfig.Brand.LYNKCO
                && "车窗".equals(target.lynkCategory())) {
            label = "车窗";
        }
        String lockState = target.lockState() == null ? "" : target.lockState();
        boolean dedicatedStaticLock = MiHomeVoice.usesDedicatedUnlockButton(brand) && lockState.isEmpty();
        boolean staticDirectional = MiHomeVoice.usesStaticDirectionalButtons(brand);
        ControlDirection direction = target.direction() != null ? target.direction() : control.wearDirection();
        if ((action == CarAction.LOCK || action.isWindow() || action.isSwitch())
                && !action.acceptsDirection(direction)) {
            if (action == CarAction.LOCK && dedicatedStaticLock && control.statelessTap() && direction == null) {
                return new Presentation(TileState.INACTIVE, "解锁", "点击解锁", true);
            }
            if ((target.brand() == BrandConfig.Brand.LYNKCO || control.statelessTap() || !switchStateCheck) && direction == null) {
                return new Presentation(TileState.INACTIVE, label, "点击切换" + label, true);
            }
            return new Presentation(TileState.UNAVAILABLE, label,
                    direction == null ? DIRECTION_UNKNOWN_TILE_SUBTITLE : "请先核对操作方向", false);
        }
        if (action == CarAction.LOCK) {
            if (direction == ControlDirection.UNLOCK) {
                return new Presentation(TileState.ACTIVE, label, "已闭锁 · 点击解锁", true);
            }
            if (direction == ControlDirection.LOCK) {
                if (dedicatedStaticLock) {
                    String lockTitle = target.title() != null && !target.title().isEmpty()
                            && target.title().length() <= 4 ? target.title() : "上锁";
                    return new Presentation(TileState.INACTIVE, lockTitle, "点击" + lockTitle, true);
                }
                return new Presentation(TileState.INACTIVE, label, "已解锁 · 点击上锁", true);
            }
        }
        if (action.isWindow()) {
            if (direction == ControlDirection.CLOSE) {
                if (staticDirectional) {
                    return new Presentation(TileState.INACTIVE, "关窗", "点击关窗", true);
                }
                return new Presentation(TileState.ACTIVE, label, "已开启 · 点击关窗", true);
            }
            return new Presentation(TileState.INACTIVE, label, "点击" + label, true);
        }
        if (action.isSwitch()) {
            if (direction == ControlDirection.CLOSE) {
                if ("一键熄火".equals(target.title()) || "熄火".equals(target.title())) {
                    return new Presentation(TileState.INACTIVE, label, "点击一键熄火", true);
                }
                if (staticDirectional) {
                    if (action == CarAction.ENGINE) {
                        return new Presentation(TileState.INACTIVE, "熄火", "点击熄火", true);
                    }
                    return new Presentation(TileState.INACTIVE, label, "点击关闭" + label, true);
                }
                return new Presentation(TileState.ACTIVE, label, "已开启", true);
            }
            if (staticDirectional && direction == ControlDirection.OPEN) {
                if (action == CarAction.ENGINE) {
                    return new Presentation(TileState.INACTIVE, "启动", "点击启动", true);
                }
                return new Presentation(TileState.INACTIVE, label, "点击开启" + label, true);
            }
            return new Presentation(TileState.INACTIVE, label, "已关闭", true);
        }
        if (action == CarAction.TRUNK) {
            ControlDirection trunkDirection = direction != null ? direction : control.wearDirection();
            if (staticDirectional) {
                if (trunkDirection == ControlDirection.CLOSE) {
                    return new Presentation(TileState.INACTIVE, label, "点击关闭", true);
                }
                if (trunkDirection == ControlDirection.OPEN) {
                    return new Presentation(TileState.INACTIVE, label, "点击开启", true);
                }
            }
            if (trunkDirection == ControlDirection.CLOSE) {
                return new Presentation(TileState.ACTIVE, label, "已开启 · 点击关闭", true);
            }
            if (trunkDirection == ControlDirection.OPEN) {
                return new Presentation(TileState.INACTIVE, label, "已关闭 · 点击开启", true);
            }
        }
        if (action == CarAction.FIND && control.slotLabel() != null && !control.slotLabel().isEmpty()) {
            return new Presentation(TileState.INACTIVE, control.slotLabel(), "点击" + control.slotLabel(), true);
        }
        return new Presentation(TileState.INACTIVE, label, "点击" + label, true);
    }
}
