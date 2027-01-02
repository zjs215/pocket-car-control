package com.otrong.carcontrol.phone;

import android.content.Context;

import java.time.LocalDateTime;

/** Status text and signal values for the Galaxy, Lynk, and Generic key panels. */
final class BluetoothKeyDisplay {
    private BluetoothKeyDisplay() {}

    static GalaxyProximity.Signal signal(CarProximityEngine engine, long now, boolean connected,
                                        boolean unlockInWindow, boolean lockOn) {
        return signal(engine, now, connected, unlockInWindow, lockOn, null);
    }

    static GalaxyProximity.Signal signal(CarProximityEngine engine, long now, boolean connected,
                                        boolean unlockInWindow, boolean lockOn,
                                        GalaxyProximityPolicy.Band fallbackBand) {
        if (!engine.sampleFresh(now)) return null;
        GalaxyProximityPolicy.Band band = null;
        if (unlockInWindow && engine.effectiveUnlockProfile() != null) {
            band = engine.activePolicy(ControlDirection.UNLOCK).signalBand();
        } else if (lockOn) {
            band = engine.activePolicy(ControlDirection.LOCK).signalBand();
        }
        if (band == null) {
            band = fallbackBand;
        }
        return new GalaxyProximity.Signal(connected, engine.lastRssi(), band);
    }

    static String distanceStatus(CarProximityEngine engine, long now, boolean monitorLock, boolean monitorUnlock) {
        return distanceStatus(engine, now, monitorLock, monitorUnlock, "");
    }

    static String distanceStatus(CarProximityEngine engine, long now, boolean monitorLock, boolean monitorUnlock,
                                 String placeSuppressionHint) {
        if (placeSuppressionHint != null && !placeSuppressionHint.isEmpty()
                && engine.upcoming() == null && (!monitorLock || engine.lockProfile() == null)) {
            return placeSuppressionHint + " · 驻留省电待命";
        }
        boolean locationMatched = engine.upcoming() != null;
        if (monitorLock && !monitorUnlock) return "仅监测离开上锁 · " + lockDistanceStatus(engine, now);
        if (monitorUnlock && !locationMatched && engine.sampleFresh(now)) {
            String unlockHint = (placeSuppressionHint != null && !placeSuppressionHint.isEmpty())
                    ? placeSuppressionHint
                    : "靠近解锁 · 不在设定的自动解锁地点范围内";
            return monitorLock
                    ? unlockHint + "\n离开上锁 · " + lockDistanceStatus(engine, now)
                    : unlockHint;
        }
        if (!engine.sampleFresh(now)) return "等待车机测距信号";
        if (!monitorLock && !monitorUnlock) return "近距离车锁通知 · 正在监测距离";
        String unlock = "";
        if (monitorUnlock) {
            unlock = "靠近解锁 · " + unlockDistanceStatus(engine);
        }
        if (!monitorLock) return unlock;
        String lock = "离开上锁 · " + lockDistanceStatus(engine, now);
        return unlock.isEmpty() ? lock : unlock + "\n" + lock;
    }

    private static String unlockDistanceStatus(CarProximityEngine engine) {
        var proposal = engine.observed();
        if (proposal != null && proposal.direction() == ControlDirection.UNLOCK) {
            if (!engine.waitingReason().isEmpty()) return engine.waitingReason();
            if (proposal.lateConnection()) return "已确认靠近和本车连接，正在核对锁态";
            return "已确认靠近，正在核对解锁条件";
        }
        String reconnect = engine.reconnectProgress();
        if (!reconnect.isEmpty()) return reconnect;
        return switch (engine.activePolicy(ControlDirection.UNLOCK).visit()) {
            case WAITING, LEFT -> "防原地重复开锁保护中（离开约 10 米后再走近即自动解锁）";
            case AWAY -> "已确认离车，走近车门旁即自动解锁";
            case NEAR -> nearUnlockStatus(engine);
        };
    }

    private static String nearUnlockStatus(CarProximityEngine engine) {
        if (engine.unlockDispatchedThisApproach()) return "已发出解锁请求，等待车况确认";
        if (!engine.unlockEndReason().isEmpty()) return engine.unlockEndReason() + "，离开后再走近可重试";
        if (engine.officialWakeChosen()) return "已唤醒官方钥匙，等待车辆响应";
        String reason = engine.lateHandoffEndReason();
        return reason.isEmpty()
                ? "已在车旁 · 本轮靠近已处理（远离后再走近即自动解锁）"
                : reason + "，离开后再走近可重试";
    }

    private static String lockDistanceStatus(CarProximityEngine engine, long now) {
        if (engine.lockProfile() == null) return "等待生效的上锁方案";
        if (!engine.sampleFresh(now)) return "等待车机测距信号";
        var proposal = engine.observed();
        if (proposal != null && proposal.direction() == ControlDirection.LOCK && !engine.waitingReason().isEmpty()) {
            return engine.waitingReason();
        }
        return switch (engine.activePolicy(ControlDirection.LOCK).visit()) {
            case WAITING, AWAY -> "等待先走近车辆（到车旁识别一次后离开即自动上锁）";
            case NEAR -> "已识别在车旁，下车走远后自动上锁";
            case LEFT -> "已确认离车远去，等待下次走近";
        };
    }

    static String planMatchStatus(ControlDirection direction, boolean enabled, GalaxyUnlockProfiles profiles,
                                  GalaxyUnlockProfiles.Choice match, GalaxyUnlockLocation location,
                                  Context context, LocalDateTime now) {
        GalaxyUnlockProfiles.Point livePoint = location == null ? null : location.current();
        return planMatchStatus(direction, enabled, profiles, match, livePoint, "", location, context, now);
    }

    static String planMatchStatus(ControlDirection direction, boolean enabled, GalaxyUnlockProfiles profiles,
                                  GalaxyUnlockProfiles.Choice match, GalaxyUnlockProfiles.Point effectivePoint,
                                  String connectedWifiSsid, GalaxyUnlockLocation location,
                                  Context context, LocalDateTime now) {
        boolean lock = direction == ControlDirection.LOCK;
        if (!enabled) return lock ? "自动上锁已关闭" : "自动解锁已关闭";
        if (!(lock ? profiles.canLockAt(now) : profiles.canUnlockAt(now))) {
            return profiles.hasEnabledPlaces(direction) ? "当前不在设定时段内" : "暂无启用的方案";
        }
        if (match != null) return profileLabel(match);
        GalaxyUnlockProfiles.Profile excluded =
                profiles.matchedExclusion(direction, effectivePoint, connectedWifiSsid, now);
        if (excluded != null) {
            return "已按「" + excluded.name() + "」排除暂停";
        }
        if (profiles.pausedAt(direction, effectivePoint, connectedWifiSsid, now)) {
            return "车辆已插枪，本方案已暂停";
        }
        if (!GalaxyUnlockLocation.allowed(context)) return "等待授予位置权限以匹配地点方案";
        if (location != null && location.locating()) return "正在定位匹配地点方案";
        return effectivePoint == null ? "等待近车单次定位匹配地点方案" : "当前位置不在已启用的地点方案内";
    }

    static String profileLabel(GalaxyUnlockProfiles.Choice choice) {
        return (choice.fallback() ? "默认方案" : choice.name()) + " · "
                + KeySetupAdvisor.shortMeterHint(choice.dbm()) + " (" + choice.dbm() + " dBm)";
    }
}
