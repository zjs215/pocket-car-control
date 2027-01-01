package com.otrong.carcontrol.phone;

import android.content.pm.PackageManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/** Pure decisions. This module can request resources or report observations, never vehicle actions. */
final class TripPolicy {
    enum Feature {
        SYSTEM, PREFER, DISCONNECT, IDLE, PREPARE, QUIET, VIBRATE, FREEZE
    }
    enum NetworkMode {
        OFF("关闭", "沿用系统网络设置。"),
        SMART("智能模式（推荐）", "弱网时仅为官方应用优先使用移动数据（最长 15 秒），可穿透家庭边缘弱 Wi-Fi 且不影响家庭网络抑制。"),
        STRONG("强力模式", "仅车控时临时关闭指定的弱 Wi-Fi，可能中断其他应用。排除家庭网络保护列表。");
        final String label, detail;
        NetworkMode(String label, String detail) { this.label = label; this.detail = detail; }
        static NetworkMode from(boolean prefer, boolean disconnect) {
            return prefer ? SMART : disconnect ? STRONG : OFF;
        }
    }

    enum FreezeExemption {
        NONE,
        INVALID_PACKAGE,
        READ_ONLY_BRAND,
        OFFICIAL_BLE_KEY_NOTIFICATION,
        USER_FOREGROUND_ACTIVE
    }

    enum Route { KEEP, CELL, WIFI_OFF }
    static final long LEASE_MS = 15_000L;
    static final long WEAK_MS = 1_500L;
    static final long COOLDOWN_MS = 45_000L;
    static final long AUTO_FREEZE_DELAY_MS = 15_000L;
    static final long UNFREEZE_SETTLE_WAIT_MS = 1_200L;

    record Network(boolean defaultWifi, boolean cellReady, boolean vpnOrRestricted,
                   boolean weak, boolean knownWifi, boolean safeToDisconnect) {}

    static boolean hasSystemAcceleration(boolean prefer, boolean disconnect, boolean idle) {
        return hasSystemAcceleration(prefer, disconnect, idle, false);
    }

    static boolean hasSystemAcceleration(boolean prefer, boolean disconnect, boolean idle, boolean freeze) {
        return prefer || disconnect || idle || freeze;
    }

    static String shizukuSummary(boolean jumpEnabled, boolean quietEnabled,
                                 NetworkMode mode, boolean idleEnabled) {
        return shizukuSummary(jumpEnabled, quietEnabled, mode, idleEnabled, false);
    }

    static String shizukuSummary(boolean jumpEnabled, boolean quietEnabled,
                                 NetworkMode mode, boolean idleEnabled, boolean freezeEnabled) {
        return shizukuSummary(jumpEnabled, quietEnabled, mode, idleEnabled, freezeEnabled, false);
    }

    static String shizukuSummary(boolean jumpEnabled, boolean quietEnabled,
                                 NetworkMode mode, boolean idleEnabled, boolean freezeEnabled,
                                 boolean blindVolumeEnabled) {
        List<String> active = new ArrayList<>();
        if (jumpEnabled) active.add("锁屏接力");
        if (jumpEnabled && quietEnabled) active.add("亮屏无打扰");
        if (mode == NetworkMode.SMART) active.add("智能弱网优先");
        else if (mode == NetworkMode.STRONG) active.add("强力弱网切换");
        if (idleEnabled) active.add("10 秒省电豁免");
        if (freezeEnabled) active.add("控后自动冻结");
        if (blindVolumeEnabled) active.add("熄屏音量键盲操");
        if (active.isEmpty()) {
            return "锁屏/亮屏无打扰接力、弱网移动数据优先与省电豁免 · 未启用";
        }
        return "已启用：" + String.join(" · ", active);
    }

    static FreezeExemption evaluateFreezeExemption(String targetPkg,
                                                   String selfPkg,
                                                   boolean readOnlyBrand,
                                                   boolean directOfficialKeyReady,
                                                   boolean targetInForeground) {
        String cleanTarget = targetPkg == null ? "" : targetPkg.trim();
        String cleanSelf = selfPkg == null ? "" : selfPkg.trim();
        if (cleanTarget.isEmpty() || cleanTarget.equals(cleanSelf) || "android".equals(cleanTarget)
                || cleanTarget.startsWith("com.android.")) {
            return FreezeExemption.INVALID_PACKAGE;
        }
        if (readOnlyBrand) {
            return FreezeExemption.READ_ONLY_BRAND;
        }
        if (directOfficialKeyReady) {
            return FreezeExemption.OFFICIAL_BLE_KEY_NOTIFICATION;
        }
        if (targetInForeground) {
            return FreezeExemption.USER_FOREGROUND_ACTIVE;
        }
        return FreezeExemption.NONE;
    }

    static boolean isPackageDisabledState(int componentEnabledState) {
        return componentEnabledState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                || componentEnabledState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                || componentEnabledState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED;
    }

    static boolean shouldMutateFreezeState(int currentEnabledState, boolean targetFrozen) {
        boolean currentlyDisabled = isPackageDisabledState(currentEnabledState);
        return targetFrozen != currentlyDisabled;
    }

    static String keyPreferencesSummary(boolean lockedApproachPriority,
                                        boolean networkSuppressionEnabled,
                                        boolean smartNetworkSuppression,
                                        boolean prepareActive,
                                        boolean vibrateEnabled) {
        return keyPreferencesSummary(
                lockedApproachPriority,
                networkSuppressionEnabled,
                smartNetworkSuppression,
                prepareActive,
                vibrateEnabled,
                false);
    }

    static String keyPreferencesSummary(boolean lockedApproachPriority,
                                        boolean networkSuppressionEnabled,
                                        boolean smartNetworkSuppression,
                                        boolean prepareActive,
                                        boolean vibrateEnabled,
                                        boolean blindVolumeEnabled) {
        List<String> tags = new ArrayList<>();
        tags.add(lockedApproachPriority ? "锁屏靠近优先" : "均衡测距");
        if (networkSuppressionEnabled) {
            tags.add(smartNetworkSuppression ? "Wi-Fi 智能互斥" : "指定 Wi-Fi 抑制");
        }
        if (prepareActive) tags.add("靠近网络预热");
        if (vibrateEnabled) tags.add("解锁轻震");
        if (blindVolumeEnabled) tags.add("熄屏音量盲操");
        return String.join(" · ", tags);
    }

    static String formatJourneyAssistHeader(boolean lockedApproachPriority,
                                            boolean prepareActive,
                                            boolean vibrateEnabled,
                                            int prewarmCount,
                                            int vibrateCount) {
        String mode = lockedApproachPriority ? "锁屏靠近优先" : "均衡测距";
        String prep = prepareActive ? "靠近预热已开启" : "靠近预热未开启";
        String vib = vibrateEnabled ? "解锁轻震已开启" : "解锁轻震未开启";
        return "测距与反馈 · " + mode + " · " + prep + " · " + vib
                + "\n本次运行回执 · 靠近网络预热 " + Math.max(0, prewarmCount)
                + " 次 · 解锁轻震回执 " + Math.max(0, vibrateCount) + " 次";
    }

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
