package com.otrong.carcontrol.phone;

import java.util.regex.Pattern;

/** Display-only summary. Never use a condensed label to select a control direction. */
final class FleetStatusSummary {
    private static final Pattern SEPARATOR = Pattern.compile("[\\s·•，,、。；;|/：:（）()]+");
    private static final Pattern LOCKED = Pattern.compile("(?:车辆|车门|整车|全车|车锁)?(?:已上锁|已锁车?|已锁定|已闭锁|已落锁|已设防|设防中)");
    private static final Pattern UNLOCKED = Pattern.compile("(?:车辆|车门|整车|全车|车锁)?(?:未上锁|未锁车?|未锁定|未闭锁|未落锁|已解锁|未设防)");
    private static final Pattern LOCK_ACTION = Pattern.compile("上锁|落锁|解锁|锁定|闭锁|设防|车锁|锁车");
    private static final Pattern UNCERTAIN = Pattern.compile("失败|超时|异常|未知|未成功|未完成|取消|处理中|离线|待确认");

    private FleetStatusSummary() {}

    static String fromMotion(String motion) {
        if (motion == null || motion.isBlank()) return "状态未知";
        String text = motion.trim();
        String warning = SmartVehicleAlerts.detectAjarWarning(text);
        boolean locked = false;
        boolean unlocked = false;
        boolean ambiguous = false;
        for (String part : SEPARATOR.split(text)) {
            if (LOCKED.matcher(part).matches()) locked = true;
            else if (UNLOCKED.matcher(part).matches()) unlocked = true;
            else if (LOCK_ACTION.matcher(part).find()) ambiguous = true;
        }
        if (!warning.isEmpty()) {
            if (locked == unlocked || ambiguous || UNCERTAIN.matcher(text).find()) return warning;
            return warning + (locked ? " · 已上锁" : " · 未锁");
        }
        if (locked && unlocked) return "锁态待核对";
        if (locked || unlocked) {
            if (ambiguous || UNCERTAIN.matcher(text).find()) {
                return "锁态待核对";
            }
            return locked ? "已上锁" : "未锁";
        }
        // Preserve negation, progress and failure suffixes, including on charging messages.
        // Never truncate the string before the qualifier just to fit a short label.
        if (text.codePointCount(0, text.length()) <= 12) return text;
        return ambiguous ? "锁态待核对" : "状态待核对";
    }
}
