package com.otrong.carcontrol.phone;

import java.util.ArrayList;
import java.util.List;

import static com.otrong.carcontrol.phone.SmartVehicleAlerts.*;

/** One read-only interpretation for the cockpit, local alerts and wrist display. */
final class DepartureGuard {
    private DepartureGuard() {}

    record Report(String brief, String detail, String wrist, boolean fresh, Evaluation notices) {}

    static boolean canRefresh(Departure round, long checkedAt, boolean allowed, boolean fresh) {
        return round.time() > 0 && checkedAt != round.time() && allowed && !fresh;
    }

    static Report inspect(Config cfg, String name, VehicleStatus reading, ControlDirection direction,
                          boolean plug, boolean hostTime, long departed, long now) {
        long updated = reading.updatedAt();
        if (departed <= 0 || updated <= 0 || updated < departed || updated > now
                || now - departed > ACTIVE_DEPARTURE_WINDOW_MS) {
            return new Report("离车后未收到新车况", "请刷新官方小组件，核对本车状态。",
                    "离车待核对", false, new Evaluation(null, null, false, false));
        }
        String motion = reading.motion() == null ? "" : reading.motion();
        boolean unplugged = VehiclePlugState.explicitlyUnplugged(motion);
        boolean plugged = !unplugged && (plug || VehiclePlugState.indicatesPlug(motion));
        Evaluation eval = evaluate(cfg, name, reading, direction, plugged, departed);
        List<String> facts = new ArrayList<>();
        String wrist = "";
        if (cfg.unlockedEnabled()) {
            String ajar = detectAjarWarning(motion);
            boolean unlocked = motionExplicitlyUnlocked(motion)
                    || (!motionExplicitlyLocked(motion) && direction == ControlDirection.LOCK);
            boolean locked = motionExplicitlyLocked(motion) || (!unlocked && direction == ControlDirection.UNLOCK);
            facts.add(unlocked ? "未上锁" : locked ? "已上锁" : "锁态待核对");
            if (!ajar.isEmpty()) facts.add(ajar);
            else if (motion.contains("门窗全部关闭") || motion.contains("门窗均已关闭")) facts.add("门窗已关");
            else facts.add("门窗未完整报告");
            if (!ajar.isEmpty()) wrist = ajar;
            else if (!locked) wrist = facts.get(0);
        }
        if (cfg.lowBatteryEnabled()) {
            Integer soc = reading.electricPercent();
            boolean known = soc != null && soc >= 0 && soc <= 100;
            facts.add(known ? "电量 " + soc + "%" : "电量未知");
            facts.add(plugged ? "已插枪" : unplugged ? "未插枪" : "插枪状态未知");
            if (known && soc <= cfg.lowBatteryThreshold() && !plugged) {
                if (wrist.isEmpty() || "锁态待核对".equals(wrist)) wrist = "低电 " + soc + "%";
                if (!unplugged || soc == 0) {
                    String body = "电量 " + soc + "%，" + (unplugged ? "未插枪" : "插枪状态待核对") + "，请留意补能。";
                    eval = new Evaluation(eval.unlockedAlert(),
                            new AlertNotice(name + "低电量提醒", body, "dep:" + departed + ":soc"), eval.resolvedUnlocked(), false);
                }
            } else if (!known && wrist.isEmpty()) wrist = "电量待核对";
        }
        long delay = (updated - departed) / 60_000L;
        String timing = delay == 0 ? "离车后不到 1 分钟" : "离车后 " + delay + " 分钟";
        String source = hostTime ? "手机观察到小组件更新，车辆上报时间未知" : "小组件标记更新";
        return new Report(String.join(" · ", facts), timing + "，" + source + "。", wrist, true, eval);
    }
}
