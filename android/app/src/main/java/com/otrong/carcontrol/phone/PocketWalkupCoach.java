package com.otrong.carcontrol.phone;

/**
 * Pure Java 8 state machine, preflight checker, and post-walk diagnosis engine for
 * real-world screen-off in-pocket proximity unlock coaching.
 *
 * <p>Bridges the four physical gaps between bright-screen broadcast rehearsal and actual
 * daily screen-off pocket walk-up:
 * <ol>
 *   <li>6–12 dB human-body / trouser-pocket RF attenuation;</li>
 *   <li>25s absence / 8s far-field departure arming anti-ping-pong prerequisite;</li>
 *   <li>Environment suppression rules (home Wi-Fi, charging, wash pause);</li>
 *   <li>Screen-off Doze BLE throttling and official widget background lock-state readback.</li>
 * </ol>
 */
final class PocketWalkupCoach {
    static final long SESSION_DURATION_MS = 120_000L;
    static final long FAR_ARM_DWELL_MS = 8_000L;
    static final long ABSENT_ARM_DWELL_MS = 25_000L;
    static final long MIN_POST_ARM_WALK_MS = 5_000L;
    static final int SAFE_AUTO_TUNING_FLOOR_DBM = -86;
    static final int RECOMMENDED_HYSTERESIS_GAP_DBM = 8;

    static final String GUIDE_TAB_POCKET = "熄屏揣兜实测";
    static final String GUIDE_TAB_REHEARSAL = "亮屏广播演练";
    static final String INFO_DIALOG_TITLE = "为什么亮屏演练与熄屏揣兜不同";
    static final String INFO_DIALOG_BODY =
            "1. 口袋遮挡衰减：手机揣入裤兜或背包后人体会遮挡蓝牙信号约 6–12 dB，手持能到的阈值揣兜可能偏弱。\n"
                    + "2. 离场防误开保护：原地刚锁车马上折返不会重复开锁，实测需先远离至口袋震动两下（确认离场）再走近。\n"
                    + "3. 息屏车况回读：真实解锁前需在后台刷新官方小组件确认锁态，受省电策略或 Shizuku 增强状态影响。";

    static final String[] POCKET_STEP_TAGS = new String[]{
            "① 点开始后锁屏揣入裤兜",
            "② 远离车旁等口袋震两下",
            "③ 保持息屏自然走近车门",
            "④ 亮屏即出诊断与一键调优"
    };

    enum PreflightAction {
        NONE,
        ARM_CONTROL,
        ENABLE_MONITOR_AND_UNLOCK,
        OPEN_PREFERENCES,
        OPEN_KEEPALIVE_CHECK,
        OPEN_SHIZUKU_SETTINGS,
        ENABLE_POCKET_COMPENSATION
    }

    static final class Preflight {
        final PhoneUiKit.StatusTone tone;
        final String summary;
        final String actionLabel;
        final PreflightAction action;

        Preflight(PhoneUiKit.StatusTone tone, String summary, String actionLabel, PreflightAction action) {
            this.tone = tone;
            this.summary = summary;
            this.actionLabel = actionLabel == null ? "" : actionLabel;
            this.action = action == null ? PreflightAction.NONE : action;
        }
    }

    static Preflight evaluatePreflight(boolean controlArmed,
                                       boolean monitoringActive,
                                       boolean unlockEnabled,
                                       boolean washPaused,
                                       boolean chargingPaused,
                                       boolean wifiSuppressed,
                                       boolean foregroundRelayMissing,
                                       boolean keepAliveRestricted,
                                       boolean pocketSensorSupported,
                                       boolean pocketCompensationOn,
                                       int currentUnlockDbm) {
        if (!controlArmed) {
            return new Preflight(PhoneUiKit.StatusTone.WARNING,
                    "尚未开启「允许车控」，无法执行真实靠近解锁",
                    "去开启 ›",
                    PreflightAction.ARM_CONTROL);
        }
        if (washPaused) {
            return new Preflight(PhoneUiKit.StatusTone.WARNING,
                    "当前处于洗车与驻留暂停，自动解闭锁已挂起",
                    "去恢复 ›",
                    PreflightAction.OPEN_PREFERENCES);
        }
        if (chargingPaused) {
            return new Preflight(PhoneUiKit.StatusTone.WARNING,
                    "手机正在充电且已启用充电暂停，请拔线后实测",
                    "去设置 ›",
                    PreflightAction.OPEN_PREFERENCES);
        }
        if (wifiSuppressed) {
            return new Preflight(PhoneUiKit.StatusTone.WARNING,
                    "当前命中家庭 Wi-Fi 抑制，车位实测前建议先调整",
                    "去调整 ›",
                    PreflightAction.OPEN_PREFERENCES);
        }
        if (foregroundRelayMissing) {
            return new Preflight(PhoneUiKit.StatusTone.WARNING,
                    "当前车型息屏控车需开启 Shizuku 无感接力",
                    "去配置 ›",
                    PreflightAction.OPEN_SHIZUKU_SETTINGS);
        }
        if (keepAliveRestricted) {
            return new Preflight(PhoneUiKit.StatusTone.WARNING,
                    "后台省电或悬浮/弹出权限受限，息屏易卡在车况回读",
                    "一键体检 ›",
                    PreflightAction.OPEN_KEEPALIVE_CHECK);
        }
        if (!monitoringActive || !unlockEnabled) {
            return new Preflight(PhoneUiKit.StatusTone.INFO,
                    "待开启自动监测与靠近解锁（点下方开始可自动启用）",
                    "一键启用 ›",
                    PreflightAction.ENABLE_MONITOR_AND_UNLOCK);
        }
        if (pocketSensorSupported && !pocketCompensationOn) {
            return new Preflight(PhoneUiKit.StatusTone.INFO,
                    "当前解锁线 " + currentUnlockDbm + " dBm · 建议开启口袋补偿抵消遮挡",
                    "开启补偿 ›",
                    PreflightAction.ENABLE_POCKET_COMPENSATION);
        }
        String compNote = pocketCompensationOn ? "口袋补偿已开" : "按默认距离判定";
        return new Preflight(PhoneUiKit.StatusTone.READY,
                "环境就绪 · 解锁线 " + currentUnlockDbm + " dBm（" + compNote + "）",
                "",
                PreflightAction.NONE);
    }

    static final class ThresholdTuning {
        final int unlockDbm;
        final int lockDbm;

        ThresholdTuning(int unlockDbm, int lockDbm) {
            this.unlockDbm = unlockDbm;
            this.lockDbm = lockDbm;
        }
    }

    /**
     * Computes a safe calibrated unlock & lock dBm pair matching the user's measured in-pocket
     * peak RSSI while enforcing at least an 8 dBm (or existing wider) hysteresis gap.
     */
    static ThresholdTuning computePocketMatchedThresholds(int currentUnlockDbm,
                                                          int currentLockDbm,
                                                          int measuredPocketPeakDbm) {
        int desiredUnlock = Math.min(currentUnlockDbm, measuredPocketPeakDbm - 1);
        int clampedUnlock = Math.max(SAFE_AUTO_TUNING_FLOOR_DBM,
                Math.min(GalaxyUnlockProfiles.MAX_DBM, desiredUnlock));
        int minGap = Math.max(RECOMMENDED_HYSTERESIS_GAP_DBM,
                Math.max(GalaxyUnlockProfiles.MIN_DISTANCE_GAP_DBM, currentUnlockDbm - currentLockDbm));
        int desiredLock = Math.min(currentLockDbm, clampedUnlock - minGap);
        int maxAllowedLock = GalaxyUnlockProfiles.maxLockDbm(clampedUnlock);
        int clampedLock = Math.max(GalaxyUnlockProfiles.MIN_LOCK_DBM,
                Math.min(maxAllowedLock, desiredLock));
        return new ThresholdTuning(clampedUnlock, clampedLock);
    }

    enum Phase {
        WAIT_LOCK_AND_FAR,
        ARMED_APPROACH,
        FINISHED
    }

    enum VerdictKind {
        UNLOCK_TRIGGERED,
        NEVER_SCREEN_OFF,
        ENV_SUPPRESSED,
        DEPARTURE_NOT_ARMED,
        NO_SCREEN_OFF_SIGNAL,
        POCKET_SIGNAL_BELOW_THRESHOLD,
        READBACK_OR_RELAY_TIMEOUT
    }

    static final class Verdict {
        final VerdictKind kind;
        final PhoneUiKit.StatusTone tone;
        final String headline;
        final String actionLabel;
        final ThresholdTuning suggestedTuning;

        Verdict(VerdictKind kind,
                PhoneUiKit.StatusTone tone,
                String headline,
                String actionLabel,
                ThresholdTuning suggestedTuning) {
            this.kind = kind;
            this.tone = tone;
            this.headline = headline;
            this.actionLabel = actionLabel == null ? "" : actionLabel;
            this.suggestedTuning = suggestedTuning;
        }
    }

    static final class Session {
        private final long startedAtMs;
        private final int baselineUnlockEvents;
        private Phase phase = Phase.WAIT_LOCK_AND_FAR;
        private boolean sawScreenOff;
        private long screenOffStartedAtMs = -1L;
        private long farSignalSinceMs = -1L;
        private long absentSinceMs = -1L;
        private boolean departureArmed;
        private long armedAtMs = -1L;
        private boolean pendingDepartureHaptic;
        private int screenOffSignalSamples;
        private int peakScreenOffRssiDbm = Integer.MIN_VALUE;
        private int peakPostArmRssiDbm = Integer.MIN_VALUE;
        private boolean sawEnvPauseWhileScreenOff;
        private boolean sawReadbackWaitOrTimeout;
        private boolean unlockTriggered;

        Session(long startedAtMs, int baselineUnlockEvents) {
            this.startedAtMs = startedAtMs;
            this.baselineUnlockEvents = baselineUnlockEvents;
        }

        boolean active() {
            return phase != Phase.FINISHED;
        }

        Phase phase() {
            return phase;
        }

        boolean departureArmed() {
            return departureArmed;
        }

        int peakMeasuredPocketRssi() {
            return peakPostArmRssiDbm != Integer.MIN_VALUE ? peakPostArmRssiDbm : peakScreenOffRssiDbm;
        }

        long remainingSeconds(long nowMs) {
            if (!active()) return 0L;
            long remMs = (startedAtMs + SESSION_DURATION_MS) - nowMs;
            return remMs <= 0L ? 0L : (remMs + 999L) / 1000L;
        }

        boolean takeDepartureArmedHaptic() {
            if (!pendingDepartureHaptic) return false;
            pendingDepartureHaptic = false;
            return true;
        }

        void stop() {
            phase = Phase.FINISHED;
        }

        void step(long nowMs,
                  boolean screenOff,
                  boolean hasSignal,
                  int rssiDbm,
                  GalaxyProximityPolicy.Band band,
                  boolean pausedByEnv,
                  boolean farConfirmedInEngineStatus,
                  int currentUnlockEventCount,
                  boolean readbackWaitingOrTimedOut) {
            if (!active()) return;
            if (currentUnlockEventCount > baselineUnlockEvents) {
                unlockTriggered = true;
                if (hasSignal && rssiDbm > -127 && rssiDbm < 0) {
                    if (rssiDbm > peakScreenOffRssiDbm) peakScreenOffRssiDbm = rssiDbm;
                    if (rssiDbm > peakPostArmRssiDbm) peakPostArmRssiDbm = rssiDbm;
                }
                phase = Phase.FINISHED;
                return;
            }
            if (nowMs - startedAtMs >= SESSION_DURATION_MS) {
                phase = Phase.FINISHED;
                return;
            }
            if (screenOff) {
                if (!sawScreenOff) {
                    sawScreenOff = true;
                    screenOffStartedAtMs = nowMs;
                }
                if (pausedByEnv) {
                    sawEnvPauseWhileScreenOff = true;
                }
                if (readbackWaitingOrTimedOut) {
                    sawReadbackWaitOrTimeout = true;
                }
                boolean validSample = hasSignal && rssiDbm > -127 && rssiDbm < 0;
                if (validSample) {
                    screenOffSignalSamples++;
                    if (rssiDbm > peakScreenOffRssiDbm) {
                        peakScreenOffRssiDbm = rssiDbm;
                    }
                    absentSinceMs = -1L;
                    if (band == GalaxyProximityPolicy.Band.FAR) {
                        if (farSignalSinceMs < 0L) farSignalSinceMs = nowMs;
                    } else {
                        farSignalSinceMs = -1L;
                    }
                } else if (!pausedByEnv) {
                    farSignalSinceMs = -1L;
                    if (absentSinceMs < 0L) absentSinceMs = nowMs;
                }

                if (!departureArmed && !pausedByEnv) {
                    boolean farDwellDone = farSignalSinceMs >= 0L && (nowMs - farSignalSinceMs) >= FAR_ARM_DWELL_MS;
                    boolean absentDwellDone = absentSinceMs >= 0L && (nowMs - absentSinceMs) >= ABSENT_ARM_DWELL_MS;
                    if (farConfirmedInEngineStatus || farDwellDone || absentDwellDone) {
                        departureArmed = true;
                        armedAtMs = nowMs;
                        phase = Phase.ARMED_APPROACH;
                        pendingDepartureHaptic = true;
                    }
                } else if (departureArmed && validSample) {
                    if (rssiDbm > peakPostArmRssiDbm) {
                        peakPostArmRssiDbm = rssiDbm;
                    }
                }
            } else {
                // Screen turned back ON after a real pocket walk-up attempt: auto-finish to show verdict
                farSignalSinceMs = -1L;
                absentSinceMs = -1L;
                if (departureArmed && armedAtMs >= 0L && (nowMs - armedAtMs) >= MIN_POST_ARM_WALK_MS
                        && (peakPostArmRssiDbm != Integer.MIN_VALUE || (nowMs - armedAtMs) >= 12_000L)) {
                    phase = Phase.FINISHED;
                } else if (sawScreenOff && !departureArmed && screenOffStartedAtMs >= 0L
                        && (nowMs - screenOffStartedAtMs) >= 15_000L) {
                    phase = Phase.FINISHED;
                }
            }
        }

        String liveBannerSummary(long nowMs) {
            long sec = remainingSeconds(nowMs);
            if (phase == Phase.WAIT_LOCK_AND_FAR) {
                if (!sawScreenOff) {
                    return "剩余 " + sec + " 秒 · 请按电源键锁屏揣入裤兜，向远离车辆方向走";
                }
                return "剩余 " + sec + " 秒 · 正在确认离场武装，请继续远离至口袋震动两下";
            }
            if (phase == Phase.ARMED_APPROACH) {
                String sig = peakPostArmRssiDbm == Integer.MIN_VALUE
                        ? "等待近车信号"
                        : ("入袋峰值 " + peakPostArmRssiDbm + " dBm");
                return "剩余 " + sec + " 秒 · 已震动武装，请保持息屏走近车门（" + sig + "）";
            }
            return "实测已结束";
        }

        Verdict diagnose(int currentUnlockDbm, int currentLockDbm) {
            int peak = peakMeasuredPocketRssi();
            if (unlockTriggered) {
                String suffix = peak != Integer.MIN_VALUE ? "（揣兜峰值 " + peak + " dBm）" : "";
                return new Verdict(
                        VerdictKind.UNLOCK_TRIGGERED,
                        PhoneUiKit.StatusTone.READY,
                        "实测通过 · 熄屏揣兜已触发靠近解锁" + suffix,
                        "",
                        null);
            }
            if (!sawScreenOff) {
                return new Verdict(
                        VerdictKind.NEVER_SCREEN_OFF,
                        PhoneUiKit.StatusTone.INFO,
                        "全程未锁屏 · 请点开始后按电源键锁屏并揣入裤兜实测",
                        "重新开始 ›",
                        null);
            }
            if (sawEnvPauseWhileScreenOff) {
                return new Verdict(
                        VerdictKind.ENV_SUPPRESSED,
                        PhoneUiKit.StatusTone.WARNING,
                        "息屏期间命中防误触暂停（家庭 Wi-Fi / 充电 / 洗车）",
                        "去调整 ›",
                        null);
            }
            if (!departureArmed) {
                return new Verdict(
                        VerdictKind.DEPARTURE_NOT_ARMED,
                        PhoneUiKit.StatusTone.WARNING,
                        "未完成离场确认（远离不足 25 秒，未等到口袋双震即折返）",
                        "重新实测 ›",
                        null);
            }
            if (screenOffSignalSamples == 0 || peak == Integer.MIN_VALUE) {
                return new Verdict(
                        VerdictKind.NO_SCREEN_OFF_SIGNAL,
                        PhoneUiKit.StatusTone.WARNING,
                        "息屏走近期间未收到钥匙信号（后台省电受限或钥匙休眠）",
                        "权限与灵敏度 ›",
                        null);
            }
            if (peak < currentUnlockDbm) {
                ThresholdTuning tuning = computePocketMatchedThresholds(currentUnlockDbm, currentLockDbm, peak);
                boolean canTune = tuning.unlockDbm < currentUnlockDbm;
                return new Verdict(
                        VerdictKind.POCKET_SIGNAL_BELOW_THRESHOLD,
                        PhoneUiKit.StatusTone.WARNING,
                        "揣兜峰值 " + peak + " dBm 弱于解锁线 " + currentUnlockDbm + " dBm（人体遮挡）",
                        canTune ? ("调至 " + tuning.unlockDbm + " dBm ›") : "调整距离 ›",
                        canTune ? tuning : null);
            }
            return new Verdict(
                    VerdictKind.READBACK_OR_RELAY_TIMEOUT,
                    PhoneUiKit.StatusTone.WARNING,
                    "信号已达标（" + peak + " dBm），"
                            + (sawReadbackWaitOrTimeout ? "但后台刷新官方卡片锁态超时" : "但驻留不足或官方车况已显示未锁"),
                    "Shizuku 增强 ›",
                    null);
        }
    }

    static int countUnlockDispatchesInJourney(String journeyText) {
        if (journeyText == null || journeyText.isEmpty()) return 0;
        int count = 0;
        String[] lines = journeyText.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.contains("解锁已派发")
                    || line.contains("官方卡片回读已解锁")
                    || line.contains("解锁已转交")) {
                count++;
            }
        }
        return count;
    }

    static boolean statusShowsConfirmedFarOrAbsent(String statusText, String journeyText) {
        if (statusText != null) {
            if (statusText.contains("已确认远场") || statusText.contains("已确认离开")) {
                return true;
            }
        }
        if (journeyText != null && journeyText.contains("进入远场")) {
            return false; // entry alone still needs 8s dwell, handled by timer
        }
        return false;
    }

    static boolean statusShowsReadbackWaitOrTimeout(String statusText, String journeyText) {
        if (statusText != null) {
            if (statusText.contains("等待官方锁态")
                    || statusText.contains("等待官方卡片")
                    || statusText.contains("回传超时")) {
                return true;
            }
        }
        return journeyText != null && journeyText.contains("未及时取得官方锁态");
    }

    private PocketWalkupCoach() {}
}
