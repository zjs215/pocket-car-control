package com.otrong.carcontrol.watch;

import java.util.regex.Pattern;

final class VehicleMotionColor {
    private static final Pattern ALERT = Pattern.compile("未驻车|未停车|未关|未闭|未锁|异常|故障|告警|警告|(?:车门|车窗|天窗|后备箱).*(?:开启|打开|已开)");
    private static final Pattern CHARGING_INACTIVE = Pattern.compile("未充电|未插枪|已充满|充电完成|充电结束|补能完成");
    private static final Pattern CHARGING_FORCE_ACTIVE = Pattern.compile("正在充电|充电中|快充中|慢充中|超充中|充电剩余");
    private static final Pattern CHARGING = Pattern.compile("正在充电|充电中|^充电$|充电\\s*·|充电剩余|(?:预计|剩余|还需|约|[0-9]).*充满|快充|慢充|超充|超级充电|补能中|正在补能|已插枪");
    private static final Pattern PARKED = Pattern.compile("已驻车|^驻车$|已停车|^停车$|停止行驶|停驶");
    private static final Pattern MOVING = Pattern.compile("行驶中|正在行驶|驾驶中|移动中|^行驶$|^驾驶$|^移动$");

    private VehicleMotionColor() {}

    static int of(String motion, boolean day) {
        String value = motion == null ? "" : motion.trim();
        if (ALERT.matcher(value).find()) return day ? 0xff9f4a13 : 0xffffb16a;
        if (isActiveCharging(value)) return day ? 0xff683bbc : 0xffc7a7ff;
        if (PARKED.matcher(value).find()) return day ? 0xff17648f : 0xff53b9f5;
        if (MOVING.matcher(value).find()) return day ? 0xff176e63 : 0xff55d8c8;
        return day ? 0xff667787 : 0xff8999a6;
    }

    static boolean isActiveCharging(String value) {
        if (value == null || value.isEmpty()) return false;
        if (CHARGING_INACTIVE.matcher(value).find() && !CHARGING_FORCE_ACTIVE.matcher(value).find()) {
            return false;
        }
        return CHARGING.matcher(value).find();
    }
}
