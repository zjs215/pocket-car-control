package com.otrong.carcontrol.phone;

/** Matches the official prompt to an already authorized, explicitly identified action. */
enum LynkConfirmation {
    LOCK("上锁车门", "确认上锁车辆", "确认锁车", "确认锁定车辆", "确认上锁车门", "确认上锁", "确认闭锁车辆", "确认闭锁"),
    UNLOCK("解锁车门", "确认解锁车辆", "确认解锁车门"),
    VENT("微开车窗", "确认微开车窗", "确认车窗微开", "确认开窗透气", "确认打开开窗透气", "确认开启开窗透气", "确认打开透气", "确认开启透气"),
    OPEN("全开车窗", "确认打开车窗", "确认开启车窗", "确认全开车窗", "确认车窗全开"),
    CLOSE("关闭车窗", "确认关闭车窗", "确认关窗", "确认关闭开窗透气", "确认关闭透气"),
    WINDOW_TOGGLE("切换车窗"),
    LOCK_TOGGLE("切换车锁"),
    TRUNK_OPEN("打开后备箱", "确认打开后备箱", "确认开启后备箱", "确认解锁后备箱",
            "确认打开尾门", "确认开启尾门", "确认解锁尾门",
            "确认打开电动尾门", "确认开启电动尾门"),
    TRUNK_CLOSE("关闭后备箱", "确认关闭后备箱", "确认关闭尾门", "确认关闭电动尾门"),
    TRUNK_TOGGLE("切换后备箱"),
    CLIMATE_OPEN("开启空调", "确认开启空调", "确认打开空调"),
    CLIMATE_CLOSE("关闭空调", "确认关闭空调"),
    CLIMATE("空调"),
    FIND("寻车"),
    ENGINE_OPEN("启动发动机", "确认启动引擎", "确认开启引擎", "确认启动发动机", "确认开启发动机"),
    ENGINE_CLOSE("关闭发动机", "确认关闭引擎", "确认关闭发动机", "确认熄火"),
    ENGINE("发动机"),
    SUNROOF_OPEN("打开天窗", "确认打开天窗", "确认开启天窗"),
    SUNROOF_CLOSE("关闭天窗", "确认关闭天窗"),
    SUNROOF("天窗"),
    SUNSHADE("遮阳帘", "确认打开遮阳帘", "确认开启遮阳帘", "确认关闭遮阳帘"),
    HEAT_OPEN("开启快速升温", "极速升温", "快速升温", "确认打开极速升温", "确认开启极速升温",
            "确认打开快速升温", "确认开启快速升温"),
    HEAT_CLOSE("关闭快速升温", "确认关闭极速升温", "确认关闭快速升温"),
    HEAT("快速升温"),
    COOL_OPEN("开启快速降温", "极速降温", "快速降温", "确认打开极速降温", "确认开启极速降温",
            "确认打开快速降温", "确认开启快速降温"),
    COOL_CLOSE("关闭快速降温", "确认关闭极速降温", "确认关闭快速降温"),
    COOL("快速降温"),
    PURIFY_OPEN("开启净化", "确认打开座舱通风", "确认开启座舱通风",
            "确认打开空气净化", "确认开启空气净化", "确认开启净化", "确认打开净化"),
    PURIFY_CLOSE("关闭净化", "确认关闭座舱通风", "确认关闭空气净化", "确认关闭净化"),
    PURIFY("净化"),
    DEFROST_OPEN("开启除霜", "确认开启除霜", "确认打开除霜"),
    DEFROST_CLOSE("关闭除霜", "确认关闭除霜"),
    DEFROST("除霜"),
    SENTRY_OPEN("开启哨兵模式", "确认开启哨兵模式", "确认打开哨兵模式",
            "确认开启停车守卫", "确认打开停车守卫"),
    SENTRY_CLOSE("关闭哨兵模式", "确认关闭哨兵模式", "确认关闭停车守卫"),
    SENTRY("哨兵模式"),
    CHARGE_PORT("充电口", "确认打开充电口", "确认开启充电口", "确认关闭充电口",
            "确认打开充电口盖", "确认开启充电口盖", "确认关闭充电口盖");

    final String label;
    private final String[] titles;

    LynkConfirmation(String label, String... titles) {
        this.label = label;
        this.titles = titles;
    }

    String functionName() {
        return switch (this) {
            case LOCK, UNLOCK, LOCK_TOGGLE -> "车锁";
            case VENT -> "车窗微开";
            case OPEN -> "车窗全开";
            case CLOSE, WINDOW_TOGGLE -> "车窗";
            case TRUNK_OPEN, TRUNK_CLOSE, TRUNK_TOGGLE -> "后备箱";
            case CLIMATE_OPEN, CLIMATE_CLOSE, CLIMATE -> "空调";
            case ENGINE_OPEN, ENGINE_CLOSE, ENGINE -> "发动机";
            case SUNROOF_OPEN, SUNROOF_CLOSE, SUNROOF -> "天窗";
            case HEAT_OPEN, HEAT_CLOSE, HEAT -> "快速升温";
            case COOL_OPEN, COOL_CLOSE, COOL -> "快速降温";
            case PURIFY_OPEN, PURIFY_CLOSE, PURIFY -> "净化";
            case DEFROST_OPEN, DEFROST_CLOSE, DEFROST -> "除霜";
            case SENTRY_OPEN, SENTRY_CLOSE, SENTRY -> "哨兵模式";
            default -> label.startsWith("切换") ? label.substring("切换".length()) : label;
        };
    }

    ControlDirection requiredDirection() {
        return switch (this) {
            case LOCK -> ControlDirection.LOCK;
            case UNLOCK -> ControlDirection.UNLOCK;
            case VENT, OPEN, TRUNK_OPEN, CLIMATE_OPEN, ENGINE_OPEN, SUNROOF_OPEN,
                    HEAT_OPEN, COOL_OPEN, PURIFY_OPEN, DEFROST_OPEN, SENTRY_OPEN -> ControlDirection.OPEN;
            case CLOSE, TRUNK_CLOSE, CLIMATE_CLOSE, ENGINE_CLOSE, SUNROOF_CLOSE,
                    HEAT_CLOSE, COOL_CLOSE, PURIFY_CLOSE, DEFROST_CLOSE, SENTRY_CLOSE -> ControlDirection.CLOSE;
            default -> null;
        };
    }

    static LynkConfirmation forMark(String ownerCategory, ControlDirection direction) {
        if (ownerCategory == null || ownerCategory.isEmpty()) return null;
        return switch (ownerCategory) {
            case "锁", "车锁" -> forLockDirection(direction);
            case "车窗", "车窗微开", "车窗全开" -> {
                if (direction == ControlDirection.CLOSE) yield CLOSE;
                if (direction == ControlDirection.OPEN) yield "车窗微开".equals(ownerCategory) ? VENT : OPEN;
                yield null;
            }
            case "空调" -> forClimateDirection(direction);
            case "发动机" -> forEngineDirection(direction);
            case "后备箱" -> forTrunkDirection(direction);
            case "天窗" -> forSunroofDirection(direction);
            case "遮阳帘" -> SUNSHADE;
            case "快速升温" -> forHeatDirection(direction);
            case "快速降温" -> forCoolDirection(direction);
            case "净化" -> forPurifyDirection(direction);
            case "除霜" -> forDefrostDirection(direction);
            case "哨兵", "哨兵模式" -> forSentryDirection(direction);
            case "充电口" -> CHARGE_PORT;
            default -> null;
        };
    }

    static LynkConfirmation forLockDirection(ControlDirection direction) {
        if (direction == ControlDirection.LOCK) return LOCK;
        if (direction == ControlDirection.UNLOCK) return UNLOCK;
        return null;
    }

    static LynkConfirmation forTrunkDirection(ControlDirection direction) {
        return forOpenCloseDirection(direction, TRUNK_OPEN, TRUNK_CLOSE, TRUNK_TOGGLE);
    }

    static LynkConfirmation forClimateDirection(ControlDirection direction) {
        return forOpenCloseDirection(direction, CLIMATE_OPEN, CLIMATE_CLOSE, CLIMATE);
    }

    static LynkConfirmation forEngineDirection(ControlDirection direction) {
        return forOpenCloseDirection(direction, ENGINE_OPEN, ENGINE_CLOSE, ENGINE);
    }

    static LynkConfirmation forSunroofDirection(ControlDirection direction) {
        return forOpenCloseDirection(direction, SUNROOF_OPEN, SUNROOF_CLOSE, SUNROOF);
    }

    static LynkConfirmation forHeatDirection(ControlDirection direction) {
        return forOpenCloseDirection(direction, HEAT_OPEN, HEAT_CLOSE, HEAT);
    }

    static LynkConfirmation forCoolDirection(ControlDirection direction) {
        return forOpenCloseDirection(direction, COOL_OPEN, COOL_CLOSE, COOL);
    }

    static LynkConfirmation forPurifyDirection(ControlDirection direction) {
        return forOpenCloseDirection(direction, PURIFY_OPEN, PURIFY_CLOSE, PURIFY);
    }

    static LynkConfirmation forDefrostDirection(ControlDirection direction) {
        return forOpenCloseDirection(direction, DEFROST_OPEN, DEFROST_CLOSE, DEFROST);
    }

    static LynkConfirmation forSentryDirection(ControlDirection direction) {
        return forOpenCloseDirection(direction, SENTRY_OPEN, SENTRY_CLOSE, SENTRY);
    }

    private static LynkConfirmation forOpenCloseDirection(ControlDirection direction,
                                                          LynkConfirmation open,
                                                          LynkConfirmation close,
                                                          LynkConfirmation toggle) {
        if (direction == ControlDirection.OPEN) return open;
        if (direction == ControlDirection.CLOSE) return close;
        return toggle;
    }

    boolean matches(String title) {
        if (title == null) return false;
        if (this == WINDOW_TOGGLE) return VENT.matches(title) || OPEN.matches(title) || CLOSE.matches(title);
        if (this == LOCK_TOGGLE) return LOCK.matches(title) || UNLOCK.matches(title);
        if (this == TRUNK_TOGGLE) return TRUNK_OPEN.matches(title) || TRUNK_CLOSE.matches(title);
        if (this == CLIMATE) return CLIMATE_OPEN.matches(title) || CLIMATE_CLOSE.matches(title);
        if (this == ENGINE) return ENGINE_OPEN.matches(title) || ENGINE_CLOSE.matches(title);
        if (this == SUNROOF) return SUNROOF_OPEN.matches(title) || SUNROOF_CLOSE.matches(title);
        if (this == HEAT) return HEAT_OPEN.matches(title) || HEAT_CLOSE.matches(title);
        if (this == COOL) return COOL_OPEN.matches(title) || COOL_CLOSE.matches(title);
        if (this == PURIFY) return PURIFY_OPEN.matches(title) || PURIFY_CLOSE.matches(title);
        if (this == DEFROST) return DEFROST_OPEN.matches(title) || DEFROST_CLOSE.matches(title);
        if (this == SENTRY) return SENTRY_OPEN.matches(title) || SENTRY_CLOSE.matches(title);
        String text = title.trim();
        if (text.endsWith("？") || text.endsWith("?")) text = text.substring(0, text.length() - 1).trim();
        if (text.endsWith("吗") || text.endsWith("么")) text = text.substring(0, text.length() - 1).trim();
        if (text.startsWith("是否确认")) text = text.substring("是否".length());
        else if (text.startsWith("是否确定")) text = "确认" + text.substring("是否确定".length());
        else if (text.startsWith("确定")) text = "确认" + text.substring("确定".length());
        for (String candidate : titles) if (candidate.equals(text)) return true;
        return false;
    }
}
