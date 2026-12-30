package com.otrong.carcontrol.phone;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/** Pure decisions. This module can request resources or report observations, never vehicle actions. */
final class TripPolicy {
    enum Feature {
        SYSTEM, PREFER, DISCONNECT, IDLE, PREPARE, QUIET, VIBRATE
    }
    enum NetworkMode {
        OFF("关闭", "沿用系统网络设置。"),
        SMART("智能模式（推荐）", "弱网时仅为官方应用优先使用移动数据，最长 15 秒，可能产生流量费用。"),
        STRONG("强力模式", "仅车控时临时关闭指定的弱 Wi-Fi，可能中断其他应用。排除家庭网络保护列表。");
        final String label, detail;
        NetworkMode(String label, String detail) { this.label = label; this.detail = detail; }
        static NetworkMode from(boolean prefer, boolean disconnect) {
            return prefer ? SMART : disconnect ? STRONG : OFF;
        }
    }

    enum Route { KEEP, CELL, WIFI_OFF }
    static final long LEASE_MS = 15_000L;
    static final long WEAK_MS = 1_500L;
    static final long COOLDOWN_MS = 45_000L;

    record Network(boolean defaultWifi, boolean cellReady, boolean vpnOrRestricted,
                   boolean weak, boolean knownWifi, boolean safeToDisconnect) {}

    static Route route(Network n, boolean prefer, boolean disconnect) {
        if (!n.defaultWifi() || n.vpnOrRestricted() || !n.cellReady()) return Route.KEEP;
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

    static boolean quiet(boolean enabled, boolean manual, boolean interactive, boolean locked,
                         boolean defer, boolean officialConfirmation, boolean eligible) {
        return enabled && manual && interactive && !locked && defer && !officialConfirmation && eligible;
    }

    private TripPolicy() {}
}
