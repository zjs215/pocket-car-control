package com.otrong.carcontrol.phone;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/** Pure decisions. This module can request resources or report observations, never vehicle actions. */
final class TripPolicy {
    enum Feature {
        SYSTEM, PREFER, DISCONNECT, RECORDER, DEPARTURE, IDLE, PREPARE, QUIET, HEALTH, REPORT,
        APPROACH_NOTIFICATION, CHARGE, VIBRATE, VOLUME, DRIVE, MAPS, HOTSPOT, PARKING
    }
    enum NetworkMode {
        OFF("关闭", "普通 Wi-Fi 沿用系统网络，记录仪共存可单独设置。"),
        SMART("智能模式（推荐）", "弱网时仅为官方应用优先使用移动数据，最长 15 秒，可能产生流量费用。"),
        STRONG("强力模式", "仅车控时临时关闭指定的弱 Wi-Fi，可能中断其他应用。排除家庭网络保护列表。");
        final String label, detail;
        NetworkMode(String label, String detail) { this.label = label; this.detail = detail; }
        static NetworkMode from(boolean prefer, boolean disconnect) {
            return prefer ? SMART : disconnect ? STRONG : OFF;
        }
    }

    enum Route { KEEP, CELL, WIFI_OFF }
    enum Charge { ACTIVE, PLUG_ONLY, UNPLUGGED, UNKNOWN }
    static final long LEASE_MS = 15_000L;
    static final long WEAK_MS = 1_500L;
    static final long COOLDOWN_MS = 45_000L;

    record Network(boolean defaultWifi, boolean cellReady, boolean vpnOrRestricted,
                   boolean weak, boolean recorder, boolean knownWifi, boolean safeToDisconnect) {}

    static Route route(Network n, boolean prefer, boolean disconnect, boolean allowRecorder) {
        if (!n.defaultWifi() || n.vpnOrRestricted() || !n.cellReady()) return Route.KEEP;
        if (n.recorder()) return allowRecorder ? Route.CELL : Route.KEEP;
        if (!n.weak()) return Route.KEEP;
        if (prefer) return Route.CELL;
        return disconnect && n.knownWifi() && n.safeToDisconnect() ? Route.WIFI_OFF : Route.KEEP;
    }

    // A prepare signal may only warm resources. Require fresh, same-source, rising RSSI samples.
    static final class Approach {
        private String source = "";
        private int floor;
        private long start = -1, last = -1, cooldown;
        boolean sample(String channel, int dbm, int near, long at, long now, boolean enabled) {
            if (!enabled || at <= 0 || at > now || now - at > 2500 || dbm <= -127 || dbm >= 0) {
                reset();
                return false;
            }
            if (now < cooldown || at <= last) return false;
            if (!channel.equals(source) || start < 0 || at - start > 6000 || at - last > 3000 || dbm < floor) {
                source = channel;
                start = at;
                floor = dbm;
            }
            last = at;
            if (at - start < 400 || floor >= near || dbm < near - 5 || dbm - floor < 7) return false;
            cooldown = now + COOLDOWN_MS;
            reset();
            return true;
        }
        void reset() { start = last = -1; source = ""; }
    }

    static boolean freshReading(long observed, long previous, long now, String label, boolean hostTime) {
        return !hostTime && observed > 0 && observed > previous && observed <= now + 30_000
                && observed >= now - 3 * 60_000L && (label == null || !label.startsWith("同步于 "));
    }

    static Charge charge(String motion, boolean fresh) {
        if (!fresh || motion == null || motion.isBlank()) return Charge.UNKNOWN;
        if (VehiclePlugState.explicitlyUnplugged(motion)) return Charge.UNPLUGGED;
        if (motion.contains("未充电") || motion.contains("没有充电") || motion.contains("充电暂停")
                || motion.contains("预约充电") || motion.contains("已停止") || motion.contains("充电结束")
                || motion.contains("充电完成") || motion.contains("充电异常") || motion.contains("未在充电")
                || motion.contains("充电故障") || motion.contains("充电中止") || motion.contains("充电失败")
                || motion.contains("充电已暂停") || motion.contains("充电中断"))
            return Charge.UNKNOWN;
        for (String part : motion.split("[\\s·，,、|/；;]+")) {
            if (part.equals("充电中") || part.equals("正在充电") || part.equals("快充中")
                    || part.equals("慢充中")) return Charge.ACTIVE;
        }
        return VehiclePlugState.indicatesPlug(motion) ? Charge.PLUG_ONLY : Charge.UNKNOWN;
    }

    private static final Pattern UID_LIST = Pattern.compile("[0-9]+(?:;[0-9]+)*");
    static String changeUid(String raw, int uid, boolean add) {
        if (uid < 10000 || uid >= 20000) throw new IllegalArgumentException("user or uid");
        String value = raw == null ? "" : raw;
        if (!value.isEmpty() && !UID_LIST.matcher(value).matches()) throw new IllegalArgumentException("unknown format");
        List<String> list = new ArrayList<>();
        if (!value.isEmpty()) list.addAll(Arrays.asList(value.split(";")));
        String key = String.valueOf(uid);
        if (add && !list.contains(key)) list.add(key);
        if (!add) list.remove(key);
        return String.join(";", list);
    }

    static boolean mayRestore(int before, int applied, int current) {
        return before >= 0 && before != applied && current == applied;
    }

    static boolean quiet(boolean enabled, boolean manual, boolean interactive, boolean locked,
                         boolean defer, boolean officialConfirmation, boolean eligible) {
        return enabled && manual && interactive && !locked && defer && !officialConfirmation && eligible;
    }

    private TripPolicy() {}
}
