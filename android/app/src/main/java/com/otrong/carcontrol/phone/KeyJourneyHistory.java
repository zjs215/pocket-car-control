package com.otrong.carcontrol.phone;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Locale;

/** A bounded, process-local timeline. Only fixed event labels leave the vehicle-scoped store. */
final class KeyJourneyHistory {
    private static final int MAX_VEHICLES = 8;
    private static final int MAX_EVENTS = 24;
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT);
    private final LinkedHashMap<String, Session> sessions = new LinkedHashMap<>();

    Session begin(String vehicle) {
        if (vehicle == null || vehicle.isEmpty()) return null;
        Session session = new Session();
        sessions.remove(vehicle);
        sessions.put(vehicle, session);
        if (sessions.size() > MAX_VEHICLES) sessions.remove(sessions.keySet().iterator().next());
        return session;
    }

    String describe(String vehicle) {
        Session session = sessions.get(vehicle);
        return session == null ? "本次运行还没有本车的监测记录。" : session.describe();
    }

    void prewarmed(String vehicle, boolean wearTriggered) {
        Session session = sessions.get(vehicle);
        if (session == null) return;
        session.prewarms++;
        session.event(wearTriggered ? "收到穿戴准备请求，提前预热网络" : "识别持续靠近，提前预热网络");
    }

    void unlockVibrated(String vehicle) {
        Session session = sessions.get(vehicle);
        if (session == null) return;
        session.unlockVibrations++;
        session.event("解锁回读确认，已触发轻震回执");
    }

    void sent(String vehicle, ControlDirection direction, long dispatchedAt) {
        Session session = sessions.get(vehicle);
        if (session == null || direction == null) return;
        session.pendingDirection = direction;
        session.pendingSince = dispatchedAt;
        session.event(direction == ControlDirection.UNLOCK ? "解锁已派发，等待官方回读" : "上锁已派发，等待官方回读");
    }

    void confirmed(String vehicle, ControlDirection direction, long dispatchedAt) {
        Session session = sessions.get(vehicle);
        if (session == null || direction == null || direction != session.pendingDirection
                || session.pendingSince != dispatchedAt) return;
        session.pendingDirection = null;
        session.event(direction == ControlDirection.UNLOCK ? "官方卡片回读已解锁" : "官方卡片回读已上锁");
    }

    static final class Session {
        private final ArrayDeque<String> events = new ArrayDeque<>();
        private String last = "";
        private String gate = "";
        private boolean sampled;
        private GalaxyProximityPolicy.Band band;
        private ControlDirection pendingDirection;
        private long pendingSince;
        private int prewarms;
        private int unlockVibrations;

        Session() { event("开始监测"); }

        private void event(String label) {
            if (label.equals(last)) return;
            last = label;
            if (events.size() == MAX_EVENTS) events.removeFirst();
            events.addLast(CLOCK.format(LocalTime.now()) + "  " + label);
        }

        void link(boolean connected) {
            event(connected ? "已识别绑定钥匙连接" : "绑定钥匙连接断开");
            sampled = false;
            band = null;
        }

        void signal(GalaxyProximityPolicy.Band next) {
            if (!sampled) {
                sampled = true;
                event("收到有效测距信号");
            }
            if (next == null || next == band) return;
            band = next;
            event(switch (next) {
                case FAR -> "进入远场，等待离车或返车证据";
                case MIDDLE -> "过渡区，继续测距";
                case NEAR -> "进入近场，仍需确认靠近条件";
            });
        }

        void environment(ProximityMonitorRuntime.GateOutcome state, boolean home, boolean washing) {
            String reason = washing ? "洗车暂停" : switch (state) {
                case PAUSED_CHARGING -> "充电期间暂停";
                case PAUSED_NETWORK -> "网络规则暂停";
                case ACTIVE -> home ? "家庭网络抑制中" : "";
            };
            if (gate.equals(reason)) return;
            gate = reason;
            event(reason.isEmpty() ? "暂停结束，恢复监测" : reason);
        }

        void proposed(ControlDirection direction) {
            event(direction == ControlDirection.UNLOCK ? "满足靠近条件，申请解锁" : "满足离车条件，申请上锁");
        }

        // Never put arbitrary widget text, a place or a vehicle identifier into the history.
        void unlockEnded(String reason) {
            if (reason.contains("其他车控")) event("其他车控操作中断了本轮解锁");
            else if (reason.contains("方案已变化")) event("地点、时段或解锁方案已变化");
            else if (reason.contains("已显示解锁") || reason.contains("跳过重复解锁")) {
                event("已有解锁依据，跳过重复解锁");
            } else if (reason.contains("已关闭") || reason.contains("入口不可用")) {
                event("自动解锁已关闭或车控入口不可用");
            }
        }

        void suppressed() { event("本轮自动解锁已抑制，需先远离"); }
        void expired(boolean waitingForLock) {
            event(waitingForLock ? "未及时取得官方锁态" : "提案已失效，等待重新确认距离");
        }

        void dispatchResult(ControlDirection direction, String state) {
            if (state == null || direction == null) return;
            String name = direction == ControlDirection.UNLOCK ? "解锁" : "上锁";
            switch (state) {
                case "readback" -> event(name + "前等待官方锁态");
                case "dispatched" -> {
                    if (pendingDirection != direction) event(name + "已转交，车锁状态待核对");
                }
                case "satisfied" -> event(name + "目标状态已满足，无需重复操作");
                case "waiting" -> event(name + "仍在等待确认");
                default -> event(name + "未确认，请核对授权与官方车况");
            }
        }

        String describe() {
            String summary = !gate.isEmpty() ? gate
                    : pendingDirection != null ? "未收到匹配的官方回读，车锁状态待核对"
                    : !sampled ? "本轮暂未收到有效测距信号" : last;
            StringBuilder result = new StringBuilder(summary);
            if (prewarms > 0 || unlockVibrations > 0) {
                result.append("\n本轮监测回执 · 网络预热 ").append(prewarms)
                        .append(" 次 · 解锁轻震 ").append(unlockVibrations).append(" 次");
            }
            result.append("\n");
            for (String event : events) result.append("\n").append(event);
            return result.append("\n\n仅显示本车本次监测最近 24 条事件。提案与派发不代表实车动作。").toString();
        }
    }
}
