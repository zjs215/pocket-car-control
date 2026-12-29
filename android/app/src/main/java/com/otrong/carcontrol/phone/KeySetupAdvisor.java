package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure UX decision helpers for Bluetooth Key 2.0:
 * (1) Smart brand BLE candidate scoring, paired HID/BLE key admission, same-vehicle multi-channel
 *     (live GATT + secondary RPA broadcast) folding, & pinned visibility,
 * (2) 3-preset ("近 / 中 / 远") human-readable distance tiers, anti-mislock safety hints,
 *     & live RSSI median stand-here calibration with automatic walk-away lock hysteresis pushing, and
 * (3) Quick car-wash pause countdown & onboarding step labels.
 */
final class KeySetupAdvisor {
    static final int RECOMMENDED_HYSTERESIS_DBM = 10;
    static final int EARLY_LOCK_WARNING_DBM = -78;
    static final int AGGRESSIVE_EARLY_LOCK_DBM = -70;
    static final int FAR_LOCK_NOTICE_DBM = -96;
    private static final int MAX_PINNED_OVERFLOW_CANDIDATES = 8;

    private static final Pattern UNIQUE_GEELY_OR_LYNK_KEY_NAME = Pattern.compile(
            "^(?:GeelyVehicle[A-Z0-9]{3,}|Lynk&CoVehicle[A-Z0-9]{3,}|CO_VEHICLE[_-]?[A-Z0-9]{3,})$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DELIMITED_HEX_SERIAL_SUFFIX = Pattern.compile(
            "[_\\-\\s]([0-9A-F]{4,})$",
            Pattern.CASE_INSENSITIVE);

    enum DistancePreset {
        CLOSE(
                "近 · 早锁",
                "近 · 贴身早锁",
                "走近车门 1–2 步解锁，离开几步提前上锁（适合过道紧凑车位，或走开 10 米信号仍偏强不锁车的车型）",
                -64, -74),
        STANDARD(
                "中 · 标准",
                "中 · 标准推荐",
                "走到门把前约 2–3 步解锁，关门走开约 5–8 米自然上锁（适合大多数车型）",
                -75, -85),
        FAR(
                "远 · 宽松",
                "远 · 远距宽松",
                "距车约 5–8 米提前迎宾解锁，走远约 10–15 米才上锁（适合唤醒偏慢车型、放深背包或常绕车拿物）",
                -85, -95);

        final String shortLabel;
        final String title;
        final String subtitle;
        final int unlockDbm;
        final int lockDbm;

        DistancePreset(String shortLabel, String title, String subtitle, int unlockDbm, int lockDbm) {
            this.shortLabel = shortLabel;
            this.title = title;
            this.subtitle = subtitle;
            this.unlockDbm = unlockDbm;
            this.lockDbm = lockDbm;
        }

        static DistancePreset matching(int unlockDbm, int lockDbm) {
            return matching(true, unlockDbm, true, lockDbm);
        }

        static DistancePreset matching(boolean unlockEnabled, int unlockDbm, boolean lockEnabled, int lockDbm) {
            if (!unlockEnabled && !lockEnabled) return null;
            for (DistancePreset preset : values()) {
                boolean uOk = !unlockEnabled || Math.abs(preset.unlockDbm - unlockDbm) <= 1;
                boolean lOk = !lockEnabled || Math.abs(preset.lockDbm - lockDbm) <= 1;
                if (uOk && lOk) {
                    return preset;
                }
            }
            return null;
        }
    }

    enum ActionPreset {
        UNLOCK_AND_LOCK(
                "靠近自动解锁 + 离开自动上锁（推荐）",
                "走到车门边自动解锁，下车走远自动上锁（下方可选近 / 中 / 远触发距离）",
                true, true, false),
        LOCK_AND_NOTICE(
                "仅离开自动上锁 + 近距离车锁通知（稳妥）",
                "不怕路过车旁误开锁；靠近时点锁屏或实况通知一键解锁",
                false, true, true),
        NOTICE_ONLY(
                "仅近距离车锁通知（半自动）",
                "不自动触发车锁，仅在蓝牙范围内常驻上锁/解锁快捷通知",
                false, false, true);

        final String title;
        final String subtitle;
        final boolean unlock;
        final boolean lock;
        final boolean quickNotice;

        ActionPreset(String title, String subtitle, boolean unlock, boolean lock, boolean quickNotice) {
            this.title = title;
            this.subtitle = subtitle;
            this.unlock = unlock;
            this.lock = lock;
            this.quickNotice = quickNotice;
        }

        static ActionPreset fromCurrent(boolean unlock, boolean lock, boolean quickNotice, boolean firstTimeBind) {
            if (firstTimeBind) return UNLOCK_AND_LOCK;
            if (!unlock && lock && quickNotice) return LOCK_AND_NOTICE;
            if (!unlock && !lock && quickNotice) return NOTICE_ONLY;
            return UNLOCK_AND_LOCK;
        }
    }

    record CalibrationResult(int unlockDbm, int lockDbm, boolean adjustedCompanion, String message) {}

    record RawBleCandidate(
            String address,
            String name,
            int rssi,
            boolean connectedGatt,
            boolean bonded,
            String serviceUuid,
            int manufacturerId) {
        RawBleCandidate {
            address = GenericKeyProfile.normalizeMac(address);
            name = name == null ? "" : name.trim();
            serviceUuid = GenericKeyProfile.normalizeUuid(serviceUuid);
            manufacturerId = (manufacturerId >= 0 && manufacturerId <= 0xFFFF)
                    ? manufacturerId : GenericKeyProfile.NO_MANUFACTURER_ID;
        }
    }

    record MergedBleCandidate(
            String address,
            String name,
            int rssi,
            int companionRssi,
            boolean connectedGatt,
            boolean bonded,
            boolean companionBonded,
            String serviceUuid,
            int manufacturerId,
            String confirmedAddresses,
            List<String> companionAddresses) {

        MergedBleCandidate {
            address = GenericKeyProfile.normalizeMac(address);
            name = name == null ? "" : name.trim();
            serviceUuid = GenericKeyProfile.normalizeUuid(serviceUuid);
            manufacturerId = (manufacturerId >= 0 && manufacturerId <= 0xFFFF)
                    ? manufacturerId : GenericKeyProfile.NO_MANUFACTURER_ID;
            companionAddresses = companionAddresses == null ? List.of() : List.copyOf(companionAddresses);
            confirmedAddresses = confirmedAddresses == null ? address : confirmedAddresses;
        }

        int effectiveRssi() {
            return isLiveRssi(rssi) ? rssi : companionRssi;
        }

        boolean hasCompanionChannels() {
            return !companionAddresses.isEmpty();
        }

        boolean hasHardwareFilter() {
            return !serviceUuid.isEmpty() || manufacturerId >= 0;
        }

        boolean matchesAddress(String candidateAddress) {
            String norm = GenericKeyProfile.normalizeMac(candidateAddress);
            if (norm.isEmpty()) return false;
            if (norm.equalsIgnoreCase(address)) return true;
            for (String companion : companionAddresses) {
                if (norm.equalsIgnoreCase(companion)) return true;
            }
            return false;
        }

        String displayTitle(String emptyFallback) {
            return (name == null || name.isBlank()) ? emptyFallback : name;
        }

        boolean recommended(BrandConfig brand) {
            return isRecommendedVehicleCandidate(
                    brand, name, connectedGatt, bonded || companionBonded, effectiveRssi());
        }

        int score(BrandConfig brand) {
            return scoreBleCandidate(
                    brand, name, effectiveRssi(), connectedGatt, bonded || companionBonded, hasHardwareFilter());
        }

        String wizardFriendlySubtitle(BrandConfig brand) {
            List<String> parts = new ArrayList<>(3);
            if (recommended(brand)) {
                parts.add("疑似本车 · 推荐点选");
            } else if (connectedGatt) {
                parts.add("当前已连接");
            } else if (bonded || companionBonded) {
                parts.add("已配对");
            }
            parts.add(mergedCandidateSignalHint(this));
            if (!address.isEmpty() && address.length() >= 5) {
                parts.add("尾号 " + address.substring(address.length() - 5));
            }
            return String.join(" · ", parts);
        }

        String manualPickerSubtitle(BrandConfig brand) {
            List<String> parts = new ArrayList<>(6);
            if (recommended(brand)) {
                parts.add("疑似本车");
            }
            if (connectedGatt) {
                parts.add("已连 BLE");
            } else if (bonded || companionBonded) {
                parts.add("已配对");
            }
            if (isLiveRssi(rssi)) {
                parts.add(shortMeterHint(rssi) + " (" + rssi + " dBm)");
            }
            if (hasCompanionChannels()) {
                parts.add(isLiveRssi(companionRssi)
                        ? "已合并同车副广播 (" + companionRssi + " dBm)"
                        : "已合并同车多通道");
            }
            if (hasHardwareFilter()) {
                parts.add("支持息屏唤醒");
            }
            parts.add(address);
            return String.join(" · ", parts);
        }
    }

    private static final List<String> NON_CAR_PERIPHERAL_TOKENS = List.of(
            "airpods", "earbuds", "buds", "headphone", "headset", "watch", "mi band", "smart band",
            "amazfit", "garmin", "coros", "pencil", "stylus", "mouse", "keyboard", "gamepad", "joystick",
            "pro controller", "wireless controller", "xbox", "dualshock", "dualsense", "joy-con",
            "logitech", "razer", "keychron", "wh-1000", "wh1000", "wf-1000", "wf1000", "quietcomfort", "soundcore",
            "printer", "tv ", "bravia", "mi tv", "soundbar", "homepod", "tile", "airtag",
            "手环", "手表", "耳机", "鼠标", "键盘", "手柄"
    );

    private static final List<String> GENERIC_VEHICLE_BLE_TOKENS = List.of(
            "vehicle", "carkey", "car_key", "blekey", "ble_key", "dk_", "peps", "bkey", "digikey", "smartkey"
    );

    private KeySetupAdvisor() {}

    private static boolean isLiveRssi(int rssi) {
        return rssi > -127 && rssi < 0;
    }

    static String describeSignalDistance(int dbm) {
        if (dbm >= -56) return "紧贴车门 (<0.5 米)";
        if (dbm >= -63) return "紧贴车旁 (约 0.5–1 米)";
        if (dbm >= -70) return "贴身距离 (约 1–2 米)";
        if (dbm >= -78) return "标准距离 (约 2–4 米)";
        if (dbm >= -86) return "较远距离 (约 4–6 米)";
        if (dbm >= -93) return "远离距离 (约 6–10 米)";
        if (dbm >= -100) return "远距边缘 (约 10–15 米)";
        return "极远弱信号 (>15 米)";
    }

    static String shortMeterHint(int dbm) {
        if (dbm >= -56) return "约 <0.5 米";
        if (dbm >= -63) return "约 0.5–1 米";
        if (dbm >= -70) return "约 1–2 米";
        if (dbm >= -78) return "约 2–4 米";
        if (dbm >= -86) return "约 4–6 米";
        if (dbm >= -93) return "约 6–10 米";
        if (dbm >= -100) return "约 10–15 米";
        return "约 >15 米";
    }

    static String formatThresholdLabel(int dbm) {
        String minusDbm = String.valueOf(dbm).replace('-', '−') + " dBm";
        return shortMeterHint(dbm) + " (" + minusDbm + ")";
    }

    static String formatWifiThresholdLabel(int dbm) {
        String minusDbm = String.valueOf(dbm).replace('-', '−') + " dBm";
        if (dbm >= -68) return "强信号 (" + minusDbm + ")";
        if (dbm >= -76) return "常规室内信号 (" + minusDbm + ")";
        return "弱信号边缘 (" + minusDbm + ")";
    }

    static String describeUnlockThresholdFeel(int dbm) {
        if (dbm >= -60) {
            return "体感：手伸到车门把旁才开锁，极少路过误开；若手机常揣深裤兜建议开启下方口袋补偿。";
        }
        if (dbm >= -70) {
            return "体感：走近车身 1–2 步开锁，适合过道旁或紧凑车位，防路过误解锁。";
        }
        if (dbm >= -79) {
            return "体感：走到车门前约 2–3 步自然迎宾开锁（多数车型推荐）。";
        }
        if (dbm >= -87) {
            return "体感：距车数米提前迎宾开锁，适合官方卡片唤醒偏慢或手机常放背包深处。";
        }
        return "体感：超远距提前开锁（空旷约 8–12 米+），车位紧邻住处或电梯口时留意偶发提前开锁。";
    }

    static String describeLockThresholdFeel(int dbm) {
        if (dbm >= -69) {
            return "体感：刚离开车身一两步即刻落锁（仅建议蓝牙信号极强的车型微调使用）。";
        }
        if (dbm >= -77) {
            return "体感：走开几步尽早落锁；专为车机蓝牙偏强（走开 8–10 米仍有 −75 ~ −80 dBm 不锁车）的车型设计。";
        }
        if (dbm >= -88) {
            return "体感：关门走开约 5–8 米自然落锁，兼顾绕车拿后备箱不断锁（多数车型推荐）。";
        }
        if (dbm >= -96) {
            return "体感：走远约 8–12 米从容落锁，绕车装卸物品或在车旁停留更宽松。";
        }
        return "体感：走得很远（空旷约 12–18 米+ 或转角遮挡）才落锁；蓝牙偏强车型在此区间可能走远仍不锁车。";
    }

    /**
     * Returns an anti-mislock safety warning when walk-away lock threshold is tuned to an early-lock
     * tier ({@code >= -78 dBm}, covering the "近 · 早锁" preset and {@code -75 ~ -60 dBm}), or {@code ""}
     * when in normal/far ranges.
     */
    static String lockSafetyWarning(int lockDbm) {
        if (lockDbm >= AGGRESSIVE_EARLY_LOCK_DBM) {
            return "防误锁提示：当前上锁触发很近，坐车内熄火、手机揣裤兜或绕到车尾拿物时，人体与车体遮挡易引起误锁。"
                    + "强烈建议在「钥匙规则与关联车机」中关联车载蓝牙防车内误锁，下车务必随身带走手机。";
        }
        if (lockDbm >= EARLY_LOCK_WARNING_DBM) {
            return "防误锁提示：提前锁车档适合走开 10 米信号仍偏强的车型；因触发较早，手机放后兜或站车尾开后备箱时"
                    + "信号衰减可能提前落锁，建议关联「车载蓝牙」并避免把手机单独留在车内。";
        }
        return "";
    }

    static String lockFarRangeNotice(int lockDbm) {
        if (lockDbm <= FAR_LOCK_NOTICE_DBM) {
            return "距离提示：当前上锁设得较远（空旷处可能需走开 12–18 米以上才锁车）；若遇到走开 10 米仍不锁车，"
                    + "请点上方「近 · 早锁」或向右调至 −75 ~ −70 dBm。";
        }
        return "";
    }

    static int medianValidRssi(List<Integer> samples) {
        if (samples == null || samples.isEmpty()) return Integer.MIN_VALUE;
        List<Integer> valid = new ArrayList<>(samples.size());
        for (Integer rssi : samples) {
            if (rssi != null && rssi >= -115 && rssi <= -25) {
                valid.add(rssi);
            }
        }
        if (valid.isEmpty()) return Integer.MIN_VALUE;
        Collections.sort(valid);
        int mid = valid.size() / 2;
        if ((valid.size() & 1) == 1) {
            return valid.get(mid);
        }
        return Math.round((valid.get(mid - 1) + valid.get(mid)) / 2.0f);
    }

    static CalibrationResult calibrateUnlockFromSamples(List<Integer> samples, int currentLockDbm) {
        int median = medianValidRssi(samples);
        if (median == Integer.MIN_VALUE) return null;
        int nextUnlock = GalaxyUnlockProfiles.clamp(median);
        int safeLockCeiling = Math.min(GalaxyUnlockProfiles.maxLockDbm(nextUnlock),
                Math.max(GalaxyUnlockProfiles.MIN_LOCK_DBM, nextUnlock - RECOMMENDED_HYSTERESIS_DBM));
        int clampedCurrentLock = GalaxyUnlockProfiles.clampLock(currentLockDbm);
        boolean adjustedLock = clampedCurrentLock > safeLockCeiling;
        int nextLock = adjustedLock ? safeLockCeiling : clampedCurrentLock;
        String msg = "已按当前站位标定解锁距离：" + formatThresholdLabel(nextUnlock)
                + (adjustedLock ? "，并自动将上锁距离推远至 " + formatThresholdLabel(nextLock) + " 防跳锁" : "");
        return new CalibrationResult(nextUnlock, nextLock, adjustedLock, msg);
    }

    static CalibrationResult calibrateLockFromSamples(List<Integer> samples, int currentUnlockDbm) {
        int median = medianValidRssi(samples);
        if (median == Integer.MIN_VALUE) return null;
        int nextLock = GalaxyUnlockProfiles.clampLock(median);
        int clampedCurrentUnlock = GalaxyUnlockProfiles.clamp(currentUnlockDbm);
        int minRequiredUnlock = Math.min(GalaxyUnlockProfiles.MAX_DBM,
                nextLock + GalaxyUnlockProfiles.MIN_DISTANCE_GAP_DBM);
        int recommendedUnlock = Math.min(GalaxyUnlockProfiles.MAX_DBM,
                nextLock + RECOMMENDED_HYSTERESIS_DBM);
        boolean adjustedUnlock = clampedCurrentUnlock < minRequiredUnlock;
        int nextUnlock = adjustedUnlock ? Math.max(minRequiredUnlock, recommendedUnlock) : clampedCurrentUnlock;
        // Final guarantee against MIN_DBM / MAX_LOCK_DBM boundary edge cases:
        if (nextLock > GalaxyUnlockProfiles.maxLockDbm(nextUnlock)) {
            nextLock = GalaxyUnlockProfiles.maxLockDbm(nextUnlock);
        }
        String msg = "已按当前站位标定离开上锁距离：" + formatThresholdLabel(nextLock)
                + (adjustedUnlock ? "，并自动将靠近解锁调近至 " + formatThresholdLabel(nextUnlock) : "");
        return new CalibrationResult(nextUnlock, nextLock, adjustedUnlock, msg);
    }

    static boolean isLikelyNonCarPeripheralName(String name) {
        if (name == null || name.isBlank()) return false;
        String lower = name.trim().toLowerCase(Locale.ROOT);
        for (String token : NON_CAR_PERIPHERAL_TOKENS) {
            if (lower.contains(token)) return true;
        }
        return false;
    }

    /**
     * Encrypted digital keys often advertise a compact VIN/ECU-style uppercase serial (e.g.
     * {@code FPHC0XX1S2A00001}, {@code GAC1E00XX000123}) without human-readable brand words.
     * Requiring >= 4 digits and >= 3 uppercase ASCII letters separates vehicle serial beacons
     * from consumer speaker/headset model names like {@code BEATSSTUDIO3}.
     */
    static boolean looksLikeVehicleSerialName(String name) {
        if (name == null || isLikelyNonCarPeripheralName(name)) return false;
        String clean = name.trim();
        if (clean.length() < 12 || clean.length() > 24) return false;
        int digits = 0;
        int upperLetters = 0;
        for (int i = 0; i < clean.length(); i++) {
            char c = clean.charAt(i);
            if (c >= '0' && c <= '9') digits++;
            else if (c >= 'A' && c <= 'Z') upperLetters++;
            else return false;
        }
        return digits >= 4 && upperLetters >= 3;
    }

    /**
     * Returns {@code true} only when {@code rawName} carries a per-vehicle unique digital key
     * identifier (such as {@code GeelyVehicle464}, {@code Lynk&CoVehicle08123}, an encrypted
     * VIN/ECU serial like {@code FPHC0XX1S2A00001}, or a vehicle BLE key ending in a delimited
     * 4+ character hex/numeric serial like {@code ZEEKR_DK_9A4F}).
     *
     * <p>Shared model names without a per-car serial ({@code GeelyAuto}, {@code Geely_Auto},
     * {@code 银河星耀8}, {@code 领克Z20}, {@code ZEEKR 001}, {@code 坦克300}) return {@code false}
     * so two different vehicles of the same model in a parking garage are never merged together.
     */
    static boolean hasUniqueVehicleKeyIdentity(BrandConfig brand, String rawName) {
        if (rawName == null || rawName.isBlank() || isLikelyNonCarPeripheralName(rawName)) {
            return false;
        }
        String clean = rawName.trim();
        if (GalaxyKeyPeer.isGenericGeelyAutoName(clean)) {
            return false;
        }
        if (UNIQUE_GEELY_OR_LYNK_KEY_NAME.matcher(clean).matches()) {
            return true;
        }
        if (looksLikeVehicleSerialName(clean)) {
            return true;
        }
        if (!matchesBrandKeyName(brand, clean)) {
            return false;
        }
        Matcher suffix = DELIMITED_HEX_SERIAL_SUFFIX.matcher(clean);
        if (!suffix.find()) {
            return false;
        }
        String serial = suffix.group(1);
        int digits = 0;
        for (int i = 0; i < serial.length(); i++) {
            char c = serial.charAt(i);
            if (c >= '0' && c <= '9') digits++;
        }
        return digits >= 2;
    }

    /**
     * Folds multiple BLE channels belonging to the exact same uniquely-identified vehicle key
     * (for example, Geely Galaxy's active GATT connection {@code 17:20} alongside its concurrent
     * secondary RPA advertisement {@code 3D:BD} both named {@code GeelyVehicle464}) into a single
     * sorted candidate row while keeping non-unique / shared model names strictly separate per MAC.
     */
    static List<MergedBleCandidate> mergeSameVehicleCandidates(BrandConfig brand,
                                                               List<RawBleCandidate> rawCandidates,
                                                               String preferredSelectedAddress) {
        if (rawCandidates == null || rawCandidates.isEmpty()) return List.of();
        String normSelected = GenericKeyProfile.normalizeMac(preferredSelectedAddress);
        Map<String, List<RawBleCandidate>> grouped = new LinkedHashMap<>();
        int distinctSeq = 0;
        for (RawBleCandidate raw : rawCandidates) {
            if (raw == null || raw.address().isEmpty()) continue;
            String groupKey = hasUniqueVehicleKeyIdentity(brand, raw.name())
                    ? "veh:" + raw.name().toLowerCase(Locale.ROOT)
                    : "mac:" + raw.address() + "#" + (distinctSeq++);
            grouped.computeIfAbsent(groupKey, ignored -> new ArrayList<>(2)).add(raw);
        }

        List<MergedBleCandidate> merged = new ArrayList<>(grouped.size());
        for (List<RawBleCandidate> members : grouped.values()) {
            if (members.size() == 1) {
                RawBleCandidate single = members.get(0);
                merged.add(new MergedBleCandidate(
                        single.address(),
                        single.name(),
                        single.rssi(),
                        -127,
                        single.connectedGatt(),
                        single.bonded(),
                        false,
                        single.serviceUuid(),
                        single.manufacturerId(),
                        single.address(),
                        List.of()));
                continue;
            }
            members.sort((a, b) -> compareSameVehicleChannelPriority(a, b, normSelected));
            RawBleCandidate primary = members.get(0);
            int bestCompanionRssi = -127;
            boolean anyCompanionBonded = false;
            String inheritedUuid = primary.serviceUuid();
            int inheritedMfg = primary.manufacturerId();
            Set<String> allAddresses = new LinkedHashSet<>();
            allAddresses.add(primary.address());
            List<String> companions = new ArrayList<>(members.size() - 1);

            for (int i = 1; i < members.size(); i++) {
                RawBleCandidate comp = members.get(i);
                if (!comp.address().equalsIgnoreCase(primary.address()) && !companions.contains(comp.address())) {
                    companions.add(comp.address());
                }
                if (allAddresses.size() < GenericKeyProfile.MAX_CONFIRMED_ADDRESSES) {
                    allAddresses.add(comp.address());
                }
                if (isLiveRssi(comp.rssi()) && (!isLiveRssi(bestCompanionRssi) || comp.rssi() > bestCompanionRssi)) {
                    bestCompanionRssi = comp.rssi();
                }
                if (comp.bonded()) {
                    anyCompanionBonded = true;
                }
                if (inheritedUuid.isEmpty() && !comp.serviceUuid().isEmpty()) {
                    inheritedUuid = comp.serviceUuid();
                }
                if (inheritedMfg < 0 && comp.manufacturerId() >= 0) {
                    inheritedMfg = comp.manufacturerId();
                }
            }

            merged.add(new MergedBleCandidate(
                    primary.address(),
                    primary.name(),
                    primary.rssi(),
                    bestCompanionRssi,
                    primary.connectedGatt(),
                    primary.bonded(),
                    anyCompanionBonded,
                    inheritedUuid,
                    inheritedMfg,
                    String.join(",", allAddresses),
                    companions));
        }

        merged.sort(Comparator
                .comparingInt((MergedBleCandidate c) -> c.score(brand)).reversed()
                .thenComparing(c -> c.displayTitle(""), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(MergedBleCandidate::address, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(merged);
    }

    private static int compareSameVehicleChannelPriority(RawBleCandidate a,
                                                         RawBleCandidate b,
                                                         String normSelected) {
        if (a.connectedGatt() != b.connectedGatt()) {
            return a.connectedGatt() ? -1 : 1;
        }
        boolean aLive = isLiveRssi(a.rssi());
        boolean bLive = isLiveRssi(b.rssi());
        if (!a.connectedGatt() && aLive != bLive) {
            return aLive ? -1 : 1;
        }
        if (a.bonded() != b.bonded()) {
            return a.bonded() ? -1 : 1;
        }
        if (aLive && bLive && a.rssi() != b.rssi()) {
            return Integer.compare(b.rssi(), a.rssi());
        }
        if (!normSelected.isEmpty()) {
            boolean aSelected = normSelected.equalsIgnoreCase(a.address());
            boolean bSelected = normSelected.equalsIgnoreCase(b.address());
            if (aSelected != bSelected) return aSelected ? -1 : 1;
        }
        boolean aHw = !a.serviceUuid().isEmpty() || a.manufacturerId() >= 0;
        boolean bHw = !b.serviceUuid().isEmpty() || b.manufacturerId() >= 0;
        if (aHw != bHw) {
            return aHw ? -1 : 1;
        }
        return a.address().compareToIgnoreCase(b.address());
    }

    /**
     * Determines whether a system-bonded {@link BluetoothDevice} should be surfaced as a BLE key
     * candidate even when it stops broadcasting advertisements after pairing/connecting.
     *
     * <p>Crucially, BLE HID car keys report {@link BluetoothClass.Device.Major#PERIPHERAL} (0x0500)
     * so they can leverage OS auto-reconnect; we MUST admit {@code PERIPHERAL} unless its name
     * clearly belongs to a consumer mouse/keyboard/stylus/gamepad.
     */
    static boolean shouldIncludeBondedKeyCandidate(BrandConfig brand, int deviceType,
                                                   int majorDeviceClass, String name) {
        if (isLikelyNonCarPeripheralName(name)) return false;
        if (majorDeviceClass == BluetoothClass.Device.Major.WEARABLE
                || majorDeviceClass == BluetoothClass.Device.Major.IMAGING
                || majorDeviceClass == BluetoothClass.Device.Major.TOY
                || majorDeviceClass == BluetoothClass.Device.Major.HEALTH
                || majorDeviceClass == BluetoothClass.Device.Major.COMPUTER
                || majorDeviceClass == BluetoothClass.Device.Major.PHONE) {
            return false;
        }
        if (majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO) {
            return false;
        }
        boolean brandMatched = matchesBrandKeyName(brand, name);
        if (deviceType == BluetoothDevice.DEVICE_TYPE_CLASSIC) {
            return brandMatched
                    || looksLikeVehicleSerialName(name)
                    || majorDeviceClass == BluetoothClass.Device.Major.PERIPHERAL;
        }
        return true;
    }

    /**
     * Selects visible candidate indices from a score-sorted list: always shows the top
     * {@code defaultLimit} candidates PLUS pins any bonded/connected vehicle candidates that fell
     * below {@code defaultLimit} because they stopped advertising ({@code rssi = -127}) in a noisy
     * parking garage.
     */
    static List<Integer> selectVisibleCandidateIndices(int totalSorted,
                                                       int defaultLimit,
                                                       boolean showAll,
                                                       IntPredicate pinnedBondedOrConnected) {
        if (totalSorted <= 0) return List.of();
        int cap = Math.max(1, defaultLimit);
        if (showAll || totalSorted <= cap) {
            List<Integer> all = new ArrayList<>(totalSorted);
            for (int i = 0; i < totalSorted; i++) all.add(i);
            return List.copyOf(all);
        }
        List<Integer> selected = new ArrayList<>(cap + MAX_PINNED_OVERFLOW_CANDIDATES);
        for (int i = 0; i < cap; i++) {
            selected.add(i);
        }
        if (pinnedBondedOrConnected != null) {
            int extra = 0;
            for (int i = cap; i < totalSorted && extra < MAX_PINNED_OVERFLOW_CANDIDATES; i++) {
                if (pinnedBondedOrConnected.test(i)) {
                    selected.add(i);
                    extra++;
                }
            }
        }
        return List.copyOf(selected);
    }

    static boolean matchesBrandKeyName(BrandConfig brand, String rawName) {
        if (rawName == null || rawName.isBlank() || isLikelyNonCarPeripheralName(rawName)) return false;
        String lower = rawName.trim().toLowerCase(Locale.ROOT);
        for (String genericToken : GENERIC_VEHICLE_BLE_TOKENS) {
            if (lower.contains(genericToken)) return true;
        }
        if (brand == null) return false;
        String id = brand.id == null ? "" : brand.id.trim().toLowerCase(Locale.ROOT);
        if (id.length() >= 3 && lower.contains(id)) return true;
        if (brand.name != null && brand.name.length() >= 2 && lower.contains(brand.name.toLowerCase(Locale.ROOT))) {
            return true;
        }
        for (String token : brandSpecificTokens(id)) {
            if (lower.contains(token)) return true;
        }
        return false;
    }

    private static List<String> brandSpecificTokens(String brandIdLower) {
        return switch (brandIdLower) {
            case "galaxy", "geely" -> List.of("geely", "galaxy", "yinhe", "zeekr");
            case "lynkco" -> List.of("lynk", "co_vehicle", "geelyvehicle", "08", "07", "09", "z10", "z20");
            case "zeekr" -> List.of("zeekr", "geelyvehicle");
            case "byd", "denza", "fangchengbao" -> List.of("byd", "denza", "fcb", "yangwang", "qin", "seal", "han", "tang", "song", "yuan");
            case "deepal", "changan", "qiyuan", "avatr" -> List.of(
                    "deepal", "shenlan", "changan", "qiyuan", "avatr",
                    "sl03", "s07", "s05", "l07", "g318",
                    "uni", "uni-z", "uniz", "uni-v", "uni-k", "uni-t",
                    "cs75", "cs55", "yida", "yidong");
            case "xiaomi" -> List.of("xiaomi", "su7", "yu7", "mijia");
            case "xpeng" -> List.of("xpeng", "xiaopeng", "mona");
            case "nio", "onvo", "firefly" -> List.of("nio", "onvo", "ledao", "firefly", "alps");
            case "liauto", "li_auto", "li" -> List.of("liauto", "lixiang", "li_");
            case "leapmotor" -> List.of("leap", "lingpao");
            case "chery", "cheryqq", "exeed", "icar", "jetour", "freelander" -> List.of("chery", "exeed", "xingtu", "icar", "jetour", "jietu", "freelander");
            case "haval", "tank", "wey", "ora", "gwm" -> List.of("gwm", "haval", "tank", "wey", "ora");
            case "aion", "gac", "trumpchi" -> List.of("aion", "gac", "trumpchi", "hyper", "hyptec");
            case "volvo" -> List.of("volvo");
            case "mercedes" -> List.of("mercedes", "mb_");
            case "buick" -> List.of("buick");
            case "nissan" -> List.of("nissan");
            case "roewe", "mg", "zhiji" -> List.of("roewe", "mg_", "zhiji", "im_");
            case "hongqi" -> List.of("hongqi", "faw", "fphc");
            case "yipai", "voyah", "forthing", "fengshen" -> List.of("yipai", "epi", "voyah", "dongfeng", "forthing", "xinghai", "dflq", "dflzm", "fengxing", "fengshen", "aeolus", "dffs");
            case "arcfox" -> List.of("arcfox", "bjev");
            case "jiyue" -> List.of("jiyue", "robocar");
            case "vw", "svw", "fawvw" -> List.of("vw", "volkswagen", "id.");
            case "baic" -> List.of("baic", "beijing", "bj30", "bj40", "bj60", "bj80");
            case "bestune" -> List.of("bestune", "benteng", "yomi", "faw");
            case "hondaconnect" -> List.of("honda", "dongfenghonda", "gachonda");
            case "qiankun" -> List.of("qiankun", "yinwang", "aito", "luxeed", "stelato", "maextro");
            case "bluelink", "kia" -> List.of("hyundai", "bluelink", "kia", "genesis", "elantra", "sonata", "tucson", "ev5", "ev6");
            case "mazda" -> List.of("mazda", "ez-6", "ez6", "ez-60", "ez60", "changan");
            case "ford", "lincoln" -> List.of("ford", "lincoln", "mustang", "mach-e", "mache", "corsair", "nautilus", "aviator", "zephyr");
            default -> List.of();
        };
    }

    static boolean isRecommendedVehicleCandidate(BrandConfig brand, String name,
                                                 boolean connectedGatt, boolean bonded, int rssi) {
        if (isLikelyNonCarPeripheralName(name)) return false;
        if (matchesBrandKeyName(brand, name)) return true;
        if (connectedGatt && name != null && !name.isBlank()) return true;
        return connectedGatt && rssi > -78;
    }

    static int scoreBleCandidate(BrandConfig brand, String name, int rssi,
                                 boolean connectedGatt, boolean bonded, boolean hasHardwareFilter) {
        int clampedRssi = isLiveRssi(rssi) ? Math.max(-105, Math.min(-35, rssi)) : -105;
        if (isLikelyNonCarPeripheralName(name)) {
            // Wrist wearables and earbuds are frequently GATT-connected and bonded at strong RSSI;
            // keep them strictly below all plausible vehicle candidates.
            return -1_000 + (clampedRssi + 105);
        }
        int score = 0;
        boolean hasName = name != null && !name.isBlank();
        if (matchesBrandKeyName(brand, name)) score += 1_000;
        else if (looksLikeVehicleSerialName(name)) score += 450;
        if (connectedGatt) score += 600;
        if (bonded) score += 180;
        if (hasName) score += 140;
        if (hasHardwareFilter) score += 60;
        score += (clampedRssi + 105) * 4;
        return score;
    }

    static String candidateSignalHint(int rssi, boolean connectedGatt) {
        return candidateSignalHint(rssi, connectedGatt, false);
    }

    static String candidateSignalHint(int rssi, boolean connectedGatt, boolean bonded) {
        if (isLiveRssi(rssi)) {
            return shortMeterHint(rssi) + " (" + rssi + " dBm)";
        }
        if (connectedGatt) {
            return "当前已直连 BLE";
        }
        return bonded ? "本机已配对（连车停播时可直接点选）" : "已记录设备";
    }

    static String mergedCandidateSignalHint(MergedBleCandidate candidate) {
        if (candidate == null) return "已记录设备";
        if (!candidate.hasCompanionChannels()) {
            return candidateSignalHint(candidate.rssi(), candidate.connectedGatt(), candidate.bonded());
        }
        boolean primaryLive = isLiveRssi(candidate.rssi());
        boolean companionLive = isLiveRssi(candidate.companionRssi());
        if (candidate.connectedGatt()) {
            if (primaryLive) {
                return "当前已直连 BLE · " + shortMeterHint(candidate.rssi())
                        + " (" + candidate.rssi() + " dBm，已合并同车副广播)";
            }
            if (companionLive) {
                return "当前已直连 BLE（已合并同车副广播 " + candidate.companionRssi() + " dBm）";
            }
            return "当前已直连 BLE（已合并同车历史通道）";
        }
        if (primaryLive) {
            String suffix = candidate.companionBonded() ? "，已合并同车配对记录" : "，已合并同车副广播";
            return shortMeterHint(candidate.rssi()) + " (" + candidate.rssi() + " dBm" + suffix + ")";
        }
        if (candidate.bonded() || candidate.companionBonded()) {
            return "本机已配对（已合并同车多通道记录）";
        }
        return "已记录设备";
    }

    static String washQuickButtonLabel(long washState, int configuredMinutes, long nowWallMs) {
        if (washState == GalaxyWashMode.MANUAL) {
            return "洗车暂停中（手动恢复）· 点击恢复";
        }
        if (washState > 0L) {
            long remainingMinutes = Math.max(1L, (washState - nowWallMs + 59_999L) / 60_000L);
            return "洗车暂停中（剩 " + remainingMinutes + " 分钟）· 点击恢复";
        }
        if (washState == GalaxyWashMode.WAIT_FOR_EXIT) {
            return "洗车已到期 · 远离一次后自动恢复（点击立即重置）";
        }
        int mins = configuredMinutes <= 0 ? GalaxyWashMode.DEFAULT_MINUTES : configuredMinutes;
        return configuredMinutes == 0 ? "洗车暂停（手动恢复）" : "洗车暂停 " + mins + " 分钟";
    }

    static String washNotificationActionLabel(long washState) {
        return washState > 0L ? "结束洗车" : "洗车暂停";
    }

    static String onboardingStepBanner(MainActivity.KeyStep step, boolean missingOfficialApp, String brandName) {
        String safeBrand = (brandName == null || brandName.isBlank()) ? "官方" : brandName;
        return switch (step) {
            case CARD -> "进度 1/3 · 添加官方小组件\n"
                    + (missingOfficialApp
                    ? "请先在手机安装并登录「" + safeBrand + "」官方 App，再回到此处添加小组件作为控锁通道。"
                    : "无感钥匙需要借用首页顶部的「" + safeBrand + "」官方小组件执行上锁与解锁，请点下方按钮一键添加。");
            case AUTHORIZATION -> "进度 2/3 · 开启允许车控\n"
                    + "顶部车卡已就绪！请点下方「开启允许车控」，授权口袋车控在走近/离开时帮您触发车锁。";
            case KEY -> "进度 3/3 · 车旁绑定无感钥匙\n"
                    + "请站在爱车旁 1–3 米内点击下方按钮，按 3 步向导点选爱车即可自动开启无感解闭锁。";
            case LOADING -> "正在读取顶部官方车卡信息，加载完成后即可继续…";
            default -> "";
        };
    }
}
