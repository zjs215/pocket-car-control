package com.otrong.carcontrol.phone;

import java.util.ArrayDeque;
import java.util.function.Supplier;

/** Disposable proximity policy. Proposals can only become text in this session. */
final class BleKeyRehearsal {
    static final long DURATION_MS = 90_000;
    record Conditions(boolean armed, boolean driving, boolean plugged, boolean unlockOn, boolean lockOn) {}

    private final GalaxyUnlockProfiles.Actions plan;
    private final GalaxyUnlockProfiles.Choice near;
    private final GalaxyProximityPolicy policy;
    private final GalaxyProximityPolicy.Tuning tuning;
    private final ArrayDeque<String> events = new ArrayDeque<>();
    private final long start;
    private long last = -1;
    private int samples;
    private int approaches;
    private int departures;
    private String status = "等待钥匙广播，请从远处走近，再走远";
    private String stopped = "";
    private boolean gap;
    private String previousPhase = "";

    BleKeyRehearsal(long start, GalaxyUnlockProfiles.Actions plan, GalaxyProximityPolicy.Tuning tuning) {
        this.start = start;
        this.plan = plan;
        this.tuning = tuning.withFarDbm(plan.lockDbm());
        this.near = GalaxyUnlockProfiles.fallback(plan.unlockDbm());
        policy = new GalaxyProximityPolicy(this.tuning);
    }

    static BleKeyRehearsal example() {
        var demo = new BleKeyRehearsal(0, new GalaxyUnlockProfiles.Actions(true, -75, true, -85),
                GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        var simulated = new Conditions(true, false, false, true, true);
        for (int second = 0; second < 30; second++) {
            int rssi = second < 9 || second >= 17 ? -94 : -64;
            demo.sample(rssi, second * 1000L, second * 1000L, simulated);
        }
        demo.stop("示例结束");
        return demo;
    }

    boolean active() { return stopped.isEmpty(); }

    void stop(String reason) {
        if (active()) stopped = reason;
    }

    void tick(long now) {
        if (!active()) return;
        if (now < start || now - start >= DURATION_MS) {
            stop(samples == 0 ? "未收到目标广播，请检查钥匙是否在广播" : "90 秒演练结束");
        } else if (!gap && last >= 0 && now - last > tuning.sampleAgeMs()) {
            gap = true;
            previousPhase = "";
            record(now, "信号中断，不能据此判断离开");
        }
    }

    void sample(int rssi, long at, long now, Conditions conditions) {
        sample(rssi, at, now, () -> conditions);
    }

    void sample(int rssi, long at, long now, Supplier<Conditions> conditions) {
        tick(now);
        if (!active() || at < start || at <= last || at > now || now - at > tuning.sampleAgeMs()
                || rssi <= -127 || rssi >= 0) return;
        last = at;
        gap = false;
        samples++;
        policy.receive(rssi, at, now, near);
        GalaxyProximityPolicy.Proposal proposal = policy.pending(now);
        if (proposal != null) {
            boolean unlock = proposal.direction() == ControlDirection.UNLOCK;
            String block = blockedReason(unlock, conditions.get());
            if (unlock) approaches++;
            else departures++;
            String outcome = block.isEmpty() ? (unlock ? "模拟解锁" : "模拟上锁") : block;
            record(now, (unlock ? "靠近" : "离开") + "条件满足，" + outcome);
            if (unlock && block.isEmpty()) policy.markUnlocked();
            policy.consume();
            previousPhase = policy.visit().name();
        } else if (!previousPhase.equals(policy.visit().name())) {
            previousPhase = policy.visit().name();
            record(now, switch (policy.visit()) {
                case WAITING -> "等待信号稳定，先在远处停留";
                case AWAY -> "远场稳定，可以走近";
                case NEAR -> "已在近场，原地启动不算靠近";
                case LEFT -> "已离开，等待下一次靠近";
            });
        }
    }

    private String blockedReason(boolean unlock, Conditions conditions) {
        if (conditions.driving()) return "车况显示行驶中，跳过";
        if (conditions.plugged() && plan.pauseWhenPlugged()) return "插枪暂停";
        if (!(unlock ? plan.unlock() : plan.lock())) return "默认方案未启用该方向";
        if (!(unlock ? conditions.unlockOn() : conditions.lockOn())) return "该方向的自动开关已关闭";
        if (!conditions.armed()) return "未授权车控";
        return "";
    }

    private void record(long now, String text) {
        status = text;
        if (events.size() >= 8) events.removeFirst();
        events.addLast((now - start) / 1000 + " 秒　" + text);
    }

    String summary(long now) {
        String header = active() ? "剩余 " + Math.max(0, (start + DURATION_MS - now + 999) / 1000) + " 秒"
                : stopped;
        String signal = samples == 0 || gap ? "暂无信号" : "平滑信号 " + policy.smoothedRssi() + " dBm";
        return header + "\n" + signal + " · " + samples + " 次采样"
                + "\n靠近 ≥ " + near.dbm() + " dBm · 离开 ≤ " + policy.farThreshold(near) + " dBm"
                + "\n靠近 " + approaches + " 次 · 离开 " + departures + " 次"
                + "\n\n" + (events.isEmpty() ? status : String.join("\n", events))
                + "\n\n仅模拟默认方案，未发送车控。地点方案、车内连接、官方授权结果请另行核对。";
    }
}
