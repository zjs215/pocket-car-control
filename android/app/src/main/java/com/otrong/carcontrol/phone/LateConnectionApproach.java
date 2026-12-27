package com.otrong.carcontrol.phone;

/** Hands recent, confirmed far or progressive weak-to-near evidence for this vehicle to the verified connection. */
final class LateConnectionApproach {
    private static final int PROGRESSIVE_DROP_DB = GalaxyUnlockProfiles.MIN_DISTANCE_GAP_DBM;
    private String address;
    private GalaxyUnlockProfiles.Choice plan;
    private long farAt = -1;
    private long lastBroadcastAt;
    private long lastConnectionAt = -1;
    private long confirmUntil = -1;
    private String weakAddress;
    private GalaxyUnlockProfiles.Choice weakPlan;
    private long weakSignalAt = -1;
    private String endedReason = "";

    void record(CarTransport.Sample sample, GalaxyUnlockProfiles.Choice choice, boolean confirmedFar,
                GalaxyProximityPolicy.Tuning tuning) {
        long at = sample.atElapsedMs();
        if (plan != null && at <= lastBroadcastAt) return;
        interruptConnection();
        if (plan != null) {
            if (!matches(sample, choice)) end("解锁方案或本车地址已变化");
            else if (tuning.gapRetainMs() > 0 && at - lastBroadcastAt > tuning.gapRetainMs()) {
                end("连接前的测距广播中断");
            } else if (at - farAt > tuning.lateHandoffAgeMs()) {
                end("连接前的远场记录已过期");
            }
        }
        if (choice == null) return;
        if (confirmedFar) {
            address = sample.address();
            plan = choice;
            farAt = at;
            endedReason = "";
        }
        observeWeakSignal(sample, choice);
        if (plan != null) lastBroadcastAt = at;
    }

    /** Captures a weak approach seed (<= unlockDbm - 8 dB) for short departures that skipped full AWAY dwell. */
    void observeWeakSignal(CarTransport.Sample sample, GalaxyUnlockProfiles.Choice choice) {
        if (sample == null || choice == null) return;
        if (sample.rssi() <= choice.dbm() - PROGRESSIVE_DROP_DB) {
            weakAddress = sample.address();
            weakPlan = choice;
            weakSignalAt = sample.atElapsedMs();
            endedReason = "";
        }
    }

    boolean confirm(CarTransport.Sample sample, GalaxyUnlockProfiles.Choice choice, boolean stableNear,
                    GalaxyProximityPolicy.Tuning tuning) {
        return confirm(sample, choice, stableNear, false, tuning);
    }

    boolean confirm(CarTransport.Sample sample, GalaxyUnlockProfiles.Choice choice, boolean stableNear,
                    boolean hasConfirmedAbsence, GalaxyProximityPolicy.Tuning tuning) {
        long at = sample.atElapsedMs();
        long now = sample.nowElapsedMs();
        if (plan != null) {
            if (!matches(sample, choice)) return end("解锁方案或本车地址已变化");
            if (lastConnectionAt < 0) {
                if (at <= lastBroadcastAt) return false;
                if (now - farAt > tuning.lateHandoffAgeMs()) return end("连接前的远场记录已过期");
                confirmUntil = tuning.lateHandoffAgeMs() > tuning.requestAgeMs()
                        ? now + Math.max(tuning.requestAgeMs(), tuning.sampleAgeMs())
                        : Math.max(farAt + tuning.requestAgeMs(), now + tuning.sampleAgeMs());
            } else {
                if (at <= lastConnectionAt) return false;
                if (at - lastConnectionAt > tuning.sampleAgeMs()) return end("连接态测距中断");
                if (now > confirmUntil) return end("连接后确认近场超时");
            }
            lastConnectionAt = at;
            if (!stableNear) return false;
            clear();
            return true;
        }
        if (hasConfirmedAbsence) {
            if (!stableNear) return false;
            clear();
            return true;
        }
        if (choice != null && weakAddress != null && weakAddress.equals(sample.address())
                && choice.equals(weakPlan) && weakSignalAt >= 0L && at >= weakSignalAt
                && (now - weakSignalAt) <= tuning.lateHandoffAgeMs()) {
            observeWeakSignal(sample, choice);
            if (!stableNear) return false;
            clear();
            return true;
        }
        if (endedReason.isEmpty()) endedReason = "车旁静止或未经历离车，跳过自动解锁";
        return false;
    }

    void selectPlan(GalaxyUnlockProfiles.Choice choice) {
        selectPlan(choice, false);
    }

    void selectPlan(GalaxyUnlockProfiles.Choice choice, boolean allowFallbackMigration) {
        if (plan != null && !plan.equals(choice)) {
            if (allowFallbackMigration && choice != null && plan.fallback() && !choice.fallback()) plan = choice;
            else end("解锁方案已变化");
        }
        if (weakPlan != null && !weakPlan.equals(choice)) {
            if (allowFallbackMigration && choice != null && weakPlan.fallback() && !choice.fallback()) weakPlan = choice;
            else {
                weakPlan = null;
                weakAddress = null;
                weakSignalAt = -1L;
            }
        }
    }

    void interruptConnection() {
        if (lastConnectionAt >= 0) end("连接态测距中断");
    }

    boolean isConfirming() { return plan != null && lastConnectionAt >= 0; }

    boolean hasArmedReturn(boolean includeWeak) { return plan != null || (includeWeak && weakPlan != null); }

    boolean hasRecentWeakSignal(long now, GalaxyProximityPolicy.Tuning tuning) {
        return weakPlan != null && weakSignalAt >= 0 && now >= weakSignalAt
                && now - weakSignalAt <= tuning.lateHandoffAgeMs();
    }

    String endedReason() { return endedReason; }

    private boolean matches(CarTransport.Sample sample, GalaxyUnlockProfiles.Choice choice) {
        return plan.equals(choice) && address.equals(sample.address());
    }

    private boolean end(String reason) {
        clear();
        endedReason = reason;
        return false;
    }

    void clear() {
        address = null;
        plan = null;
        farAt = -1;
        lastBroadcastAt = -1;
        lastConnectionAt = -1;
        confirmUntil = -1;
        weakAddress = null;
        weakPlan = null;
        weakSignalAt = -1;
        endedReason = "";
    }
}
