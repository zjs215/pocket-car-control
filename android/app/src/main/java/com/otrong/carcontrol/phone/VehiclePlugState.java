package com.otrong.carcontrol.phone;

/** Per hosted card. An unrelated warning is not evidence that the plug has been removed. */
final class VehiclePlugState {
    private static final long CLEAR_AFTER_MS = 60_000L;
    private static final long MAX_SAMPLE_GAP_MS = 10_000L;
    private boolean plugged;
    private long absentSince = -1;
    private long lastSample = -1;

    static boolean explicitlyUnplugged(String motion) {
        return motion != null && (motion.contains("已拔枪") || motion.contains("未插枪")
                || motion.contains("充电枪已拔出") || motion.contains("充电枪已断开")
                || motion.contains("充电枪未连接") || motion.contains("充电枪未插入"));
    }

    static boolean indicatesPlug(String motion) {
        if (motion == null) return false;
        String status = motion.trim();
        if (explicitlyUnplugged(status) || status.contains("充电中断")) return false;
        for (String part : status.split("\\s*·\\s*")) {
            if (part.startsWith("已插枪") || part.startsWith("充电枪已插入")
                    || part.startsWith("充电枪已连接") || part.startsWith("充电中")
                    || part.startsWith("正在充电") || part.startsWith("快充中") || part.startsWith("慢充中")
                    || part.startsWith("充电剩余") || part.endsWith("后充满")) {
                return true;
            }
        }
        return false;
    }

    boolean observe(String motion, long now) {
        if (explicitlyUnplugged(motion)) {
            plugged = false;
            absentSince = -1;
        } else if (motion == null || motion.trim().isEmpty()) {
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
