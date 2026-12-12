package com.otrong.carcontrol.phone;

/** Per hosted card. An unrelated warning is not evidence that the plug has been removed. */
final class VehiclePlugState {
    private static final long CLEAR_AFTER_MS = 60_000L;
    private static final long MAX_SAMPLE_GAP_MS = 10_000L;
    private boolean plugged;
    private long absentSince = -1;
    private long lastSample = -1;

    static boolean indicatesPlug(String motion) {
        if (motion == null) return false;
        String status = motion.trim();
        if (status.startsWith("充电中断") || status.contains("已拔枪") || status.contains("未插枪")) return false;
        return status.startsWith("已插枪") || status.startsWith("充电枪已插入")
                || status.startsWith("充电枪已连接") || status.startsWith("充电中")
                || status.startsWith("正在充电") || status.startsWith("快充中") || status.startsWith("慢充中");
    }

    boolean observe(String motion, long now) {
        if (motion == null || motion.trim().isEmpty()) {
            absentSince = -1;
        } else if (indicatesPlug(motion)) {
            plugged = true;
            absentSince = -1;
        } else if (plugged) {
            if (absentSince < 0 || now < lastSample || now - lastSample > MAX_SAMPLE_GAP_MS) absentSince = now;
            if (now - absentSince >= CLEAR_AFTER_MS) {
                plugged = false;
                absentSince = -1;
            }
        }
        lastSample = now;
        return plugged;
    }
}
