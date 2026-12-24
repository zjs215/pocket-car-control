package com.otrong.carcontrol.phone;

enum CarAction {
    LOCK("lock", "车锁"),
    CLIMATE("climate", "空调"),
    WINDOW_VENT("window_vent", "车窗微开"),
    TRUNK("trunk", "后备箱"),
    CHARGE_PORT("charge_port", "充电口盖"),
    FIND("find", "寻车"),
    WINDOW_TOGGLE("window_toggle", "切换车窗"),
    WINDOW_OPEN("window_open", "车窗全开"),
    HEAT("heat", "极速升温"),
    COOL("cool", "极速降温"),
    PURIFY("purify", "净化"),
    DEFROST("defrost", "除霜"),
    ENGINE("engine", "发动机"),
    SUNROOF("sunroof", "天窗"),
    LI_REMOTE("li_remote", "授权驾驶"),
    LI_FRUNK("li_frunk", "前备厢"),
    LI_LEFT("li_left", "左侧滑门"),
    LI_RIGHT("li_right", "右侧滑门"),
    LI_WHEEL("li_wheel", "方向盘加热"),
    SENTRY("sentry", "哨兵模式"),
    LYNK_UNLOCK("lynk_unlock", "车锁槽位（待验证）"),
    LYNK_WINDOW("lynk_window", "车窗槽位（待验证）"),
    LYNK_KJCK("lynk_kjck", "kjck（待验证）"),
    LYNK_CCQK("lynk_ccqk", "ccqk（待验证）"),
    UNLOCK("unlock", "解锁"),
    CLIMATE_TOGGLE("climate_toggle", "空调");

    static final String TWO_WHEEL_ALIAS_POWER_ON = "power_on";
    static final String TWO_WHEEL_ALIAS_SEAT_OPEN = "seat_open";

    final String id;
    final String label;

    CarAction(String id, String label) {
        this.id = id;
        this.label = label;
    }

    boolean isWindow() {
        return this == WINDOW_VENT || this == WINDOW_OPEN;
    }

    boolean isSwitch() {
        return switch (this) {
            case CHARGE_PORT, LI_REMOTE, LI_FRUNK, LI_LEFT, LI_RIGHT, LI_WHEEL,
                    CLIMATE, HEAT, COOL, PURIFY, DEFROST, ENGINE, SUNROOF, SENTRY -> true;
            default -> false;
        };
    }

    boolean acceptsDirection(ControlDirection direction) {
        if (this == LOCK) return direction == ControlDirection.LOCK || direction == ControlDirection.UNLOCK;
        return (isWindow() || isSwitch()) && (direction == ControlDirection.OPEN || direction == ControlDirection.CLOSE);
    }

    static CarAction fromId(String id) {
        for (CarAction action : values()) {
            if (action.id.equals(id)) return action;
        }
        return null;
    }

    /**
     * Resolves {@code .brandpack} action identifiers while preserving the 26-action five-end wire
     * contract: on {@link VehicleType#TWO_WHEEL}, semantic aliases {@code power_on} and
     * {@code seat_open} map transparently to {@link #ENGINE} and {@link #TRUNK} (with UI/wire
     * labels rewritten to {@code 电驱启停} and {@code 开座桶}), while four-wheel {@code car} packs
     * reject two-wheel-only aliases.
     */
    static CarAction fromBrandPackActionId(String id, VehicleType vehicleType) {
        if (vehicleType == VehicleType.TWO_WHEEL) {
            if (TWO_WHEEL_ALIAS_POWER_ON.equals(id)) return ENGINE;
            if (TWO_WHEEL_ALIAS_SEAT_OPEN.equals(id)) return TRUNK;
        }
        return fromId(id);
    }
}
