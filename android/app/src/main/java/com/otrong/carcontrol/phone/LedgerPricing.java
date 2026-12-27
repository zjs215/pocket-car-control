package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure-JVM configuration, persistence codec, keypad input rules, user-customizable Peak/Valley
 * Time-of-Use (TOU) schedule engine, and chained auto-calculation engine
 * ({@code % / time-window -> kWh / L -> CNY}) for Car Ledger.
 */
final class LedgerPricing {
    static final int MINUTES_PER_DAY = 24 * 60;
    static final int DEFAULT_VALLEY_START_MINUTE = 22 * 60;
    static final int DEFAULT_VALLEY_END_MINUTE = 8 * 60;

    static final String PREF_ACTIVE_FUEL_GRADE = "ledger.pricing.activeFuelGrade";
    static final String PREF_FUEL_PRICE_PREFIX = "ledger.pricing.fuel.";
    static final String PREF_PEAK_ELEC_PRICE = "ledger.pricing.elec.peak";
    static final String PREF_VALLEY_ELEC_PRICE = "ledger.pricing.elec.valley";
    static final String PREF_VALLEY_START_MIN = "ledger.pricing.elec.valleyStartMin";
    static final String PREF_VALLEY_END_MIN = "ledger.pricing.elec.valleyEndMin";
    static final String PREF_EXTRA_VALLEY_START_MIN = "ledger.pricing.elec.extraValleyStartMin";
    static final String PREF_EXTRA_VALLEY_END_MIN = "ledger.pricing.elec.extraValleyEndMin";
    static final String PREF_BATTERY_KWH = "ledger.pricing.batteryKwh";
    static final String PREF_FUEL_TANK_L = "ledger.pricing.fuelTankL";
    private static final String PREF_VEHICLE_PREFIX = "ledger.pricing.v.";

    private static final long MAX_CENTS = 99_999_999L;
    private static final BigDecimal MAX_UNIT_PRICE = new BigDecimal("999.9999");
    private static final BigDecimal MAX_CAPACITY = new BigDecimal("9999.99");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    enum FuelGrade {
        GASOLINE_92("92#", "92# 汽油", "[92#]"),
        GASOLINE_95("95#", "95# 汽油", "[95#]"),
        GASOLINE_98("98#", "98# 汽油", "[98#]"),
        DIESEL_0("0#柴油", "0# 柴油", "[0#柴油]");

        final String shortLabel;
        final String fullLabel;
        final String noteTag;

        FuelGrade(String shortLabel, String fullLabel, String noteTag) {
            this.shortLabel = shortLabel;
            this.fullLabel = fullLabel;
            this.noteTag = noteTag;
        }

        static FuelGrade fromNameOrDefault(String raw) {
            if (raw == null || raw.trim().isEmpty()) {
                return GASOLINE_92;
            }
            String clean = raw.trim();
            for (FuelGrade grade : values()) {
                if (grade.name().equalsIgnoreCase(clean)
                        || grade.shortLabel.equalsIgnoreCase(clean)
                        || grade.fullLabel.equalsIgnoreCase(clean)) {
                    return grade;
                }
            }
            return GASOLINE_92;
        }
    }

    record Config(
            FuelGrade activeFuelGrade,
            Map<FuelGrade, BigDecimal> fuelPrices,
            BigDecimal peakElecPrice,
            BigDecimal valleyElecPrice,
            BigDecimal batteryCapacityKwh,
            BigDecimal fuelTankCapacityLiters,
            int valleyStartMinute,
            int valleyEndMinute,
            Integer extraValleyStartMinute,
            Integer extraValleyEndMinute) {

        static final Config EMPTY = new Config(
                FuelGrade.GASOLINE_92,
                new EnumMap<>(FuelGrade.class),
                null,
                null,
                null,
                null,
                DEFAULT_VALLEY_START_MINUTE,
                DEFAULT_VALLEY_END_MINUTE,
                null,
                null);

        Config(
                FuelGrade activeFuelGrade,
                Map<FuelGrade, BigDecimal> fuelPrices,
                BigDecimal peakElecPrice,
                BigDecimal valleyElecPrice,
                BigDecimal batteryCapacityKwh,
                BigDecimal fuelTankCapacityLiters) {
            this(
                    activeFuelGrade,
                    fuelPrices,
                    peakElecPrice,
                    valleyElecPrice,
                    batteryCapacityKwh,
                    fuelTankCapacityLiters,
                    DEFAULT_VALLEY_START_MINUTE,
                    DEFAULT_VALLEY_END_MINUTE,
                    null,
                    null);
        }

        Config(
                FuelGrade activeFuelGrade,
                Map<FuelGrade, BigDecimal> fuelPrices,
                BigDecimal peakElecPrice,
                BigDecimal valleyElecPrice,
                BigDecimal batteryCapacityKwh,
                BigDecimal fuelTankCapacityLiters,
                int valleyStartMinute,
                int valleyEndMinute) {
            this(
                    activeFuelGrade,
                    fuelPrices,
                    peakElecPrice,
                    valleyElecPrice,
                    batteryCapacityKwh,
                    fuelTankCapacityLiters,
                    valleyStartMinute,
                    valleyEndMinute,
                    null,
                    null);
        }

        Config {
            activeFuelGrade = activeFuelGrade == null ? FuelGrade.GASOLINE_92 : activeFuelGrade;
            EnumMap<FuelGrade, BigDecimal> copy = new EnumMap<>(FuelGrade.class);
            if (fuelPrices != null) {
                for (Map.Entry<FuelGrade, BigDecimal> e : fuelPrices.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null && e.getValue().signum() > 0) {
                        copy.put(e.getKey(), normalizePositive(e.getValue()));
                    }
                }
            }
            fuelPrices = Collections.unmodifiableMap(copy);
            peakElecPrice = normalizePositive(peakElecPrice);
            valleyElecPrice = normalizePositive(valleyElecPrice);
            batteryCapacityKwh = normalizePositive(batteryCapacityKwh);
            fuelTankCapacityLiters = normalizePositive(fuelTankCapacityLiters);

            int normStart = MiuixDateTimeSheet.clampMinuteOfDay(valleyStartMinute);
            int normEnd = MiuixDateTimeSheet.clampMinuteOfDay(valleyEndMinute);
            if (normStart == normEnd) {
                normStart = DEFAULT_VALLEY_START_MINUTE;
                normEnd = DEFAULT_VALLEY_END_MINUTE;
            }
            valleyStartMinute = normStart;
            valleyEndMinute = normEnd;

            if (extraValleyStartMinute != null && extraValleyEndMinute != null) {
                int es = MiuixDateTimeSheet.clampMinuteOfDay(extraValleyStartMinute);
                int ee = MiuixDateTimeSheet.clampMinuteOfDay(extraValleyEndMinute);
                if (es == ee || (es == valleyStartMinute && ee == valleyEndMinute)) {
                    extraValleyStartMinute = null;
                    extraValleyEndMinute = null;
                } else {
                    extraValleyStartMinute = es;
                    extraValleyEndMinute = ee;
                }
            } else {
                extraValleyStartMinute = null;
                extraValleyEndMinute = null;
            }
        }

        BigDecimal fuelPrice(FuelGrade grade) {
            return grade == null ? null : fuelPrices.get(grade);
        }

        BigDecimal activeFuelPrice() {
            return fuelPrices.get(activeFuelGrade);
        }

        boolean hasFuelPrice(FuelGrade grade) {
            BigDecimal p = fuelPrice(grade);
            return p != null && p.signum() > 0;
        }

        boolean hasAnyFuelPrice() {
            return !fuelPrices.isEmpty();
        }

        boolean hasPeakElecPrice() {
            return peakElecPrice != null && peakElecPrice.signum() > 0;
        }

        boolean hasValleyElecPrice() {
            return valleyElecPrice != null && valleyElecPrice.signum() > 0;
        }

        boolean hasAnyElecPrice() {
            return hasPeakElecPrice() || hasValleyElecPrice();
        }

        boolean hasBatteryCapacity() {
            return batteryCapacityKwh != null && batteryCapacityKwh.signum() > 0;
        }

        boolean hasFuelTankCapacity() {
            return fuelTankCapacityLiters != null && fuelTankCapacityLiters.signum() > 0;
        }

        boolean hasExtraValleyWindow() {
            return extraValleyStartMinute != null && extraValleyEndMinute != null;
        }

        boolean hasCustomValleySchedule() {
            return valleyStartMinute != DEFAULT_VALLEY_START_MINUTE
                    || valleyEndMinute != DEFAULT_VALLEY_END_MINUTE
                    || hasExtraValleyWindow();
        }

        int peakStartMinute() {
            return valleyEndMinute;
        }

        int peakEndMinute() {
            return valleyStartMinute;
        }

        boolean isValleyMinute(int minuteOfDay) {
            return LedgerPricing.isValleyMinute(
                    minuteOfDay,
                    valleyStartMinute,
                    valleyEndMinute,
                    extraValleyStartMinute,
                    extraValleyEndMinute);
        }

        boolean isValleyTime(LocalDateTime when) {
            if (when == null) {
                return true;
            }
            return isValleyMinute(when.getHour() * 60 + when.getMinute());
        }

        String formatValleyWindow() {
            String primary = formatTimeWindow(valleyStartMinute, valleyEndMinute);
            if (!hasExtraValleyWindow()) {
                return primary;
            }
            return formatTimeWindowCompact(valleyStartMinute, valleyEndMinute)
                    + " / "
                    + formatTimeWindowCompact(extraValleyStartMinute, extraValleyEndMinute);
        }

        String formatValleyWindowCompact() {
            String primary = formatTimeWindowCompact(valleyStartMinute, valleyEndMinute);
            if (!hasExtraValleyWindow()) {
                return primary;
            }
            return primary + "、" + formatTimeWindowCompact(extraValleyStartMinute, extraValleyEndMinute);
        }

        String formatPeakWindow() {
            if (!hasExtraValleyWindow()) {
                return formatTimeWindow(peakStartMinute(), peakEndMinute());
            }
            return formatDerivedPeakWindows(
                    valleyStartMinute, valleyEndMinute, extraValleyStartMinute, extraValleyEndMinute, false);
        }

        String formatPeakWindowCompact() {
            if (!hasExtraValleyWindow()) {
                return formatTimeWindowCompact(peakStartMinute(), peakEndMinute());
            }
            return formatDerivedPeakWindows(
                    valleyStartMinute, valleyEndMinute, extraValleyStartMinute, extraValleyEndMinute, true);
        }

        boolean isConfigured() {
            return hasAnyFuelPrice()
                    || hasAnyElecPrice()
                    || hasBatteryCapacity()
                    || hasFuelTankCapacity()
                    || hasCustomValleySchedule();
        }

        String formatElecRatesInline() {
            if (hasPeakElecPrice() && hasValleyElecPrice()) {
                return "峰 ¥" + plain(peakElecPrice) + " · 谷 ¥" + plain(valleyElecPrice) + "/度";
            }
            if (hasValleyElecPrice()) {
                return "谷电 ¥" + plain(valleyElecPrice) + "/度";
            }
            if (hasPeakElecPrice()) {
                return "峰电 ¥" + plain(peakElecPrice) + "/度";
            }
            return "未设峰谷电价";
        }

        String formatChargeSummary() {
            StringBuilder sb = new StringBuilder();
            sb.append(formatElecRatesInline());
            if (hasBatteryCapacity()) {
                sb.append(" · 电池 ").append(plain(batteryCapacityKwh)).append(" kWh");
            } else {
                sb.append(" · 电池度数未设");
            }
            return sb.toString();
        }

        String formatFuelSummary() {
            StringBuilder sb = new StringBuilder();
            BigDecimal price = activeFuelPrice();
            if (price != null) {
                sb.append(activeFuelGrade.shortLabel).append(" ¥").append(plain(price)).append("/L");
            } else {
                sb.append(activeFuelGrade.shortLabel).append(" 油价未设");
            }
            if (hasFuelTankCapacity()) {
                sb.append(" · 油箱 ").append(plain(fuelTankCapacityLiters)).append(" L");
            } else {
                sb.append(" · 油箱未设");
            }
            return sb.toString();
        }
    }

    record QuantityCalcResult(
            boolean valid,
            BigDecimal deltaPercent,
            BigDecimal quantity,
            String hint) {
        static final QuantityCalcResult EMPTY = new QuantityCalcResult(false, null, null, null);
    }

    record AutoCalcResult(
            boolean active,
            long grossCents,
            long netCents,
            String formattedAmount,
            BigDecimal totalQuantity,
            String warning) {
        static final AutoCalcResult EMPTY = new AutoCalcResult(false, 0L, 0L, "", null, null);
    }

    record PeakValleySplit(String peakKwhText, String valleyKwhText) {}

    record TimeWindowOverlap(
            int totalMinutes,
            int peakMinutes,
            int valleyMinutes) {

        boolean hasMixedPeakAndValley() {
            return totalMinutes > 0 && peakMinutes > 0 && valleyMinutes > 0;
        }

        boolean isPureValley() {
            return valleyMinutes > 0 && peakMinutes == 0;
        }

        boolean isPurePeak() {
            return peakMinutes > 0 && valleyMinutes == 0;
        }

        String formatBreakdownCompact() {
            if (totalMinutes <= 0) {
                return isPureValley() ? "谷电时段" : "峰电时段";
            }
            if (isPureValley()) {
                return "全段谷电 " + formatHoursCompact(valleyMinutes);
            }
            if (isPurePeak()) {
                return "全段峰电 " + formatHoursCompact(peakMinutes);
            }
            return "峰 " + formatHoursCompact(peakMinutes) + " / 谷 " + formatHoursCompact(valleyMinutes);
        }
    }

    record ScheduleChargeCalcResult(
            PeakValleySplit split,
            TimeWindowOverlap overlap,
            AutoCalcResult calc,
            String badgePrefix) {}

    private LedgerPricing() {}

    static String formatHoursCompact(int minutes) {
        if (minutes <= 0) return "0h";
        if (minutes % 60 == 0) {
            return (minutes / 60) + "h";
        }
        if (minutes % 30 == 0) {
            return (minutes / 60) + ".5h";
        }
        int h = minutes / 60;
        int m = minutes % 60;
        return h > 0 ? (h + "h" + m + "m") : (m + "m");
    }

    static String formatTimeWindow(int startMinuteOfDay, int endMinuteOfDay) {
        int s = MiuixDateTimeSheet.clampMinuteOfDay(startMinuteOfDay);
        int e = MiuixDateTimeSheet.clampMinuteOfDay(endMinuteOfDay);
        String startText = MiuixDateTimeSheet.formatMinuteOfDay(s);
        if (e == 0 && s > 0) {
            return startText + " - 24:00";
        }
        String endText = MiuixDateTimeSheet.formatMinuteOfDay(e);
        if (s > e) {
            return startText + " - 次日" + endText;
        }
        return startText + " - " + endText;
    }

    static String formatTimeWindowCompact(int startMinuteOfDay, int endMinuteOfDay) {
        int s = MiuixDateTimeSheet.clampMinuteOfDay(startMinuteOfDay);
        int e = MiuixDateTimeSheet.clampMinuteOfDay(endMinuteOfDay);
        String startText = MiuixDateTimeSheet.formatMinuteOfDay(s);
        if (e == 0 && s > 0) {
            return startText + "-24:00";
        }
        String endText = MiuixDateTimeSheet.formatMinuteOfDay(e);
        if (s > e) {
            return startText + "-次日" + endText;
        }
        return startText + "-" + endText;
    }

    static boolean isMinuteInWindow(int minuteOfDay, int windowStartMin, int windowEndMin) {
        int m = MiuixDateTimeSheet.clampMinuteOfDay(minuteOfDay);
        int s = MiuixDateTimeSheet.clampMinuteOfDay(windowStartMin);
        int e = MiuixDateTimeSheet.clampMinuteOfDay(windowEndMin);
        if (s == e) {
            return false;
        }
        if (s < e) {
            return m >= s && m < e;
        }
        return m >= s || m < e;
    }

    static boolean isValleyMinute(int minuteOfDay, int valleyStartMin, int valleyEndMin) {
        return isValleyMinute(minuteOfDay, valleyStartMin, valleyEndMin, null, null);
    }

    static boolean isValleyMinute(
            int minuteOfDay,
            int valleyStartMin,
            int valleyEndMin,
            Integer extraValleyStartMin,
            Integer extraValleyEndMin) {
        if (isMinuteInWindow(minuteOfDay, valleyStartMin, valleyEndMin)) {
            return true;
        }
        return extraValleyStartMin != null
                && extraValleyEndMin != null
                && isMinuteInWindow(minuteOfDay, extraValleyStartMin, extraValleyEndMin);
    }

    static void validateSchedule(
            int valleyStartMin,
            int valleyEndMin,
            Integer extraValleyStartMin,
            Integer extraValleyEndMin) {
        int s = MiuixDateTimeSheet.clampMinuteOfDay(valleyStartMin);
        int e = MiuixDateTimeSheet.clampMinuteOfDay(valleyEndMin);
        if (s == e) {
            throw new IllegalArgumentException("谷电开始与结束时间不能相同");
        }
        if (extraValleyStartMin != null && extraValleyEndMin != null) {
            int es = MiuixDateTimeSheet.clampMinuteOfDay(extraValleyStartMin);
            int ee = MiuixDateTimeSheet.clampMinuteOfDay(extraValleyEndMin);
            if (es == ee) {
                throw new IllegalArgumentException("第二谷电段开始与结束时间不能相同");
            }
        }
    }

    private static String formatDerivedPeakWindows(
            int valleyStartMin,
            int valleyEndMin,
            Integer extraStart,
            Integer extraEnd,
            boolean compact) {
        int firstValley = -1;
        int valleyCount = 0;
        for (int m = 0; m < MINUTES_PER_DAY; m++) {
            if (isValleyMinute(m, valleyStartMin, valleyEndMin, extraStart, extraEnd)) {
                valleyCount++;
                if (firstValley < 0) firstValley = m;
            }
        }
        if (valleyCount == 0) {
            return compact ? "00:00-24:00" : "00:00 - 24:00";
        }
        if (valleyCount >= MINUTES_PER_DAY) {
            return "无峰电时段";
        }
        List<int[]> peakRuns = new ArrayList<>(2);
        int offset = 0;
        while (offset < MINUTES_PER_DAY) {
            int m = (firstValley + offset) % MINUTES_PER_DAY;
            if (isValleyMinute(m, valleyStartMin, valleyEndMin, extraStart, extraEnd)) {
                offset++;
                continue;
            }
            int runStart = m;
            int endOffset = offset + 1;
            while (endOffset < MINUTES_PER_DAY) {
                int nextM = (firstValley + endOffset) % MINUTES_PER_DAY;
                if (isValleyMinute(nextM, valleyStartMin, valleyEndMin, extraStart, extraEnd)) {
                    break;
                }
                endOffset++;
            }
            int runEnd = (firstValley + endOffset) % MINUTES_PER_DAY;
            peakRuns.add(new int[]{runStart, runEnd});
            offset = endOffset;
        }
        peakRuns.sort((a, b) -> Integer.compare(a[0], b[0]));
        List<String> parts = new ArrayList<>(peakRuns.size());
        for (int[] run : peakRuns) {
            parts.add(compact ? formatTimeWindowCompact(run[0], run[1]) : formatTimeWindow(run[0], run[1]));
        }
        return String.join(compact ? "、" : " / ", parts);
    }

    static TimeWindowOverlap computeWindowOverlap(
            int chargeStartMin,
            int chargeEndMin,
            Config config) {
        Config safe = config == null ? Config.EMPTY : config;
        return computeWindowOverlap(
                chargeStartMin,
                chargeEndMin,
                safe.valleyStartMinute(),
                safe.valleyEndMinute(),
                safe.extraValleyStartMinute(),
                safe.extraValleyEndMinute());
    }

    static TimeWindowOverlap computeWindowOverlap(
            int chargeStartMin,
            int chargeEndMin,
            int valleyStartMin,
            int valleyEndMin) {
        return computeWindowOverlap(chargeStartMin, chargeEndMin, valleyStartMin, valleyEndMin, null, null);
    }

    static TimeWindowOverlap computeWindowOverlap(
            int chargeStartMin,
            int chargeEndMin,
            int valleyStartMin,
            int valleyEndMin,
            Integer extraValleyStartMin,
            Integer extraValleyEndMin) {
        int s = MiuixDateTimeSheet.clampMinuteOfDay(chargeStartMin);
        int e = MiuixDateTimeSheet.clampMinuteOfDay(chargeEndMin);
        if (s == e) {
            boolean valley = isValleyMinute(s, valleyStartMin, valleyEndMin, extraValleyStartMin, extraValleyEndMin);
            return new TimeWindowOverlap(0, valley ? 0 : 1, valley ? 1 : 0);
        }
        int duration = ((e - s) % MINUTES_PER_DAY + MINUTES_PER_DAY) % MINUTES_PER_DAY;
        int valleyMins = countValleyMinutes(
                s, duration, valleyStartMin, valleyEndMin, extraValleyStartMin, extraValleyEndMin);
        return new TimeWindowOverlap(duration, duration - valleyMins, valleyMins);
    }

    static TimeWindowOverlap computeDateTimeOverlap(
            LocalDateTime start,
            LocalDateTime end,
            Config config) {
        Config safe = config == null ? Config.EMPTY : config;
        if (start == null) {
            return new TimeWindowOverlap(0, 0, 1);
        }
        if (end == null || !end.isAfter(start)) {
            boolean valley = safe.isValleyTime(start);
            return new TimeWindowOverlap(0, valley ? 0 : 1, valley ? 1 : 0);
        }
        long rawMinutes = Duration.between(start, end).toMinutes();
        if (rawMinutes <= 0L) {
            boolean valley = safe.isValleyTime(start);
            return new TimeWindowOverlap(0, valley ? 0 : 1, valley ? 1 : 0);
        }
        int boundedMinutes = (int) Math.min(rawMinutes, 14L * MINUTES_PER_DAY);
        int fullDays = boundedMinutes / MINUTES_PER_DAY;
        int remMinutes = boundedMinutes % MINUTES_PER_DAY;
        int valleyPerDay = fullDays > 0
                ? countValleyMinutes(
                        0,
                        MINUTES_PER_DAY,
                        safe.valleyStartMinute(),
                        safe.valleyEndMinute(),
                        safe.extraValleyStartMinute(),
                        safe.extraValleyEndMinute())
                : 0;
        int startMin = start.getHour() * 60 + start.getMinute();
        int remValley = countValleyMinutes(
                startMin,
                remMinutes,
                safe.valleyStartMinute(),
                safe.valleyEndMinute(),
                safe.extraValleyStartMinute(),
                safe.extraValleyEndMinute());
        int totalValley = fullDays * valleyPerDay + remValley;
        return new TimeWindowOverlap(boundedMinutes, boundedMinutes - totalValley, totalValley);
    }

    private static int countValleyMinutes(
            int startMin,
            int durationMinutes,
            int valleyStartMin,
            int valleyEndMin,
            Integer extraValleyStartMin,
            Integer extraValleyEndMin) {
        int valley = 0;
        for (int i = 0; i < durationMinutes; i++) {
            int minute = (startMin + i) % MINUTES_PER_DAY;
            if (isValleyMinute(minute, valleyStartMin, valleyEndMin, extraValleyStartMin, extraValleyEndMin)) {
                valley++;
            }
        }
        return valley;
    }

    static PeakValleySplit splitQuantityByOverlap(BigDecimal totalKwh, TimeWindowOverlap overlap) {
        if (totalKwh == null || totalKwh.signum() <= 0 || overlap == null) {
            return new PeakValleySplit("", "");
        }
        BigDecimal cleanTotal = stripDecimal(totalKwh);
        if (overlap.isPureValley()) {
            return new PeakValleySplit("", plain(cleanTotal));
        }
        if (overlap.isPurePeak()) {
            return new PeakValleySplit(plain(cleanTotal), "");
        }
        int totalMins = overlap.totalMinutes();
        if (totalMins <= 0) {
            return new PeakValleySplit("", plain(cleanTotal));
        }
        BigDecimal peakPart = cleanTotal
                .multiply(BigDecimal.valueOf(overlap.peakMinutes()))
                .divide(BigDecimal.valueOf(totalMins), 3, RoundingMode.HALF_UP);
        if (peakPart.signum() <= 0) {
            return new PeakValleySplit("", plain(cleanTotal));
        }
        if (peakPart.compareTo(cleanTotal) >= 0) {
            return new PeakValleySplit(plain(cleanTotal), "");
        }
        BigDecimal valleyPart = stripDecimal(cleanTotal.subtract(peakPart));
        return new PeakValleySplit(plain(peakPart), plain(valleyPart));
    }

    static PeakValleySplit allocateTotalKwhForSchedule(
            BigDecimal totalKwh,
            Config config,
            LocalDateTime entryWhen,
            Integer chargeSpanStartMin,
            Integer chargeSpanEndMin,
            boolean fastCharge,
            boolean homeCharge) {
        if (totalKwh == null || totalKwh.signum() <= 0 || fastCharge) {
            return new PeakValleySplit("", "");
        }
        Config safe = config == null ? Config.EMPTY : config;
        if (chargeSpanStartMin != null
                && chargeSpanEndMin != null
                && !chargeSpanStartMin.equals(chargeSpanEndMin)) {
            TimeWindowOverlap overlap = computeWindowOverlap(chargeSpanStartMin, chargeSpanEndMin, safe);
            return splitQuantityByOverlap(totalKwh, overlap);
        }
        if (homeCharge) {
            if (safe.hasValleyElecPrice() || !safe.hasPeakElecPrice()) {
                return new PeakValleySplit("", plain(totalKwh));
            }
            return new PeakValleySplit(plain(totalKwh), "");
        }
        boolean inValley = safe.isValleyTime(entryWhen);
        return inValley
                ? new PeakValleySplit("", plain(totalKwh))
                : new PeakValleySplit(plain(totalKwh), "");
    }

    static ScheduleChargeCalcResult calculateScheduledCharge(
            BigDecimal totalKwh,
            Config config,
            LocalDateTime entryWhen,
            Integer chargeSpanStartMin,
            Integer chargeSpanEndMin,
            boolean fastCharge,
            boolean homeCharge,
            String rawDiscountYuan) {
        Config safe = config == null ? Config.EMPTY : config;
        boolean hasSpan = !fastCharge
                && chargeSpanStartMin != null
                && chargeSpanEndMin != null
                && !chargeSpanStartMin.equals(chargeSpanEndMin);
        TimeWindowOverlap overlap = hasSpan
                ? computeWindowOverlap(chargeSpanStartMin, chargeSpanEndMin, safe)
                : (safe.isValleyTime(entryWhen)
                        ? new TimeWindowOverlap(0, 0, 1)
                        : new TimeWindowOverlap(0, 1, 0));
        PeakValleySplit split = allocateTotalKwhForSchedule(
                totalKwh, safe, entryWhen, chargeSpanStartMin, chargeSpanEndMin, fastCharge, homeCharge);
        AutoCalcResult calc = computePeakValleyCharge(
                split.peakKwhText(),
                split.valleyKwhText(),
                safe.peakElecPrice(),
                safe.valleyElecPrice(),
                rawDiscountYuan);
        String prefix;
        if (!split.peakKwhText().isEmpty() && !split.valleyKwhText().isEmpty()) {
            prefix = "跨峰谷时段算费";
        } else if (!split.valleyKwhText().isEmpty()) {
            prefix = hasSpan || !homeCharge ? "谷电时段算费" : "家充谷电算费";
        } else {
            prefix = "峰电时段算费";
        }
        return new ScheduleChargeCalcResult(split, overlap, calc, prefix);
    }

    static String normalizeVehicleScope(String rawScope) {
        if (rawScope == null) return "";
        String clean = rawScope.trim().replaceAll("[^A-Za-z0-9._-]", "_");
        return "default".equalsIgnoreCase(clean) ? "" : clean;
    }

    static Config load(SharedPreferences prefs, String vehicleScope) {
        if (prefs == null) return Config.EMPTY;
        return fromMap(prefs.getAll(), vehicleScope);
    }

    static void save(SharedPreferences prefs, String vehicleScope, Config config) {
        if (prefs == null || config == null) return;
        Map<String, String> encoded = toStringMap(config, vehicleScope);
        SharedPreferences.Editor editor = prefs.edit();
        for (Map.Entry<String, String> e : encoded.entrySet()) {
            editor.putString(e.getKey(), e.getValue());
        }
        editor.apply();
    }

    static Config fromMap(Map<String, ?> map, String vehicleScope) {
        if (map == null || map.isEmpty()) return Config.EMPTY;
        String scope = normalizeVehicleScope(vehicleScope);

        EnumMap<FuelGrade, BigDecimal> prices = new EnumMap<>(FuelGrade.class);
        for (FuelGrade grade : FuelGrade.values()) {
            BigDecimal p = safePositiveDecimal(stringVal(map, PREF_FUEL_PRICE_PREFIX + grade.name()), MAX_UNIT_PRICE, 4);
            if (p != null) {
                prices.put(grade, p);
            }
        }

        BigDecimal peak = safePositiveDecimal(stringVal(map, PREF_PEAK_ELEC_PRICE), MAX_UNIT_PRICE, 4);
        BigDecimal valley = safePositiveDecimal(stringVal(map, PREF_VALLEY_ELEC_PRICE), MAX_UNIT_PRICE, 4);

        Integer parsedStart = parseMinuteOfDayOptional(stringVal(map, PREF_VALLEY_START_MIN));
        Integer parsedEnd = parseMinuteOfDayOptional(stringVal(map, PREF_VALLEY_END_MIN));
        int valleyStart = parsedStart != null ? parsedStart : DEFAULT_VALLEY_START_MINUTE;
        int valleyEnd = parsedEnd != null ? parsedEnd : DEFAULT_VALLEY_END_MINUTE;
        if (valleyStart == valleyEnd) {
            valleyStart = DEFAULT_VALLEY_START_MINUTE;
            valleyEnd = DEFAULT_VALLEY_END_MINUTE;
        }

        Integer extraStart = parseMinuteOfDayOptional(stringVal(map, PREF_EXTRA_VALLEY_START_MIN));
        Integer extraEnd = parseMinuteOfDayOptional(stringVal(map, PREF_EXTRA_VALLEY_END_MIN));

        String gradeRaw = readScopedOrGlobal(map, scope, "activeFuelGrade", PREF_ACTIVE_FUEL_GRADE);
        FuelGrade activeGrade = FuelGrade.fromNameOrDefault(gradeRaw);

        String batteryRaw = stringVal(map, scope.isEmpty() ? PREF_BATTERY_KWH : PREF_VEHICLE_PREFIX + scope + ".batteryKwh");
        BigDecimal battery = safePositiveDecimal(batteryRaw, MAX_CAPACITY, 2);

        String tankRaw = stringVal(map, scope.isEmpty() ? PREF_FUEL_TANK_L : PREF_VEHICLE_PREFIX + scope + ".fuelTankL");
        BigDecimal tank = safePositiveDecimal(tankRaw, MAX_CAPACITY, 2);

        return new Config(activeGrade, prices, peak, valley, battery, tank, valleyStart, valleyEnd, extraStart, extraEnd);
    }

    static Map<String, String> toStringMap(Config config, String vehicleScope) {
        Config safe = config == null ? Config.EMPTY : config;
        String scope = normalizeVehicleScope(vehicleScope);
        Map<String, String> out = new LinkedHashMap<>();

        out.put(PREF_ACTIVE_FUEL_GRADE, safe.activeFuelGrade().name());
        for (FuelGrade grade : FuelGrade.values()) {
            BigDecimal p = safe.fuelPrice(grade);
            out.put(PREF_FUEL_PRICE_PREFIX + grade.name(), p == null ? "" : plain(p));
        }
        out.put(PREF_PEAK_ELEC_PRICE, safe.peakElecPrice() == null ? "" : plain(safe.peakElecPrice()));
        out.put(PREF_VALLEY_ELEC_PRICE, safe.valleyElecPrice() == null ? "" : plain(safe.valleyElecPrice()));
        out.put(PREF_VALLEY_START_MIN, String.valueOf(safe.valleyStartMinute()));
        out.put(PREF_VALLEY_END_MIN, String.valueOf(safe.valleyEndMinute()));
        out.put(PREF_EXTRA_VALLEY_START_MIN,
                safe.extraValleyStartMinute() == null ? "" : String.valueOf(safe.extraValleyStartMinute()));
        out.put(PREF_EXTRA_VALLEY_END_MIN,
                safe.extraValleyEndMinute() == null ? "" : String.valueOf(safe.extraValleyEndMinute()));
        if (scope.isEmpty()) {
            out.put(PREF_BATTERY_KWH, safe.batteryCapacityKwh() == null ? "" : plain(safe.batteryCapacityKwh()));
            out.put(PREF_FUEL_TANK_L, safe.fuelTankCapacityLiters() == null ? "" : plain(safe.fuelTankCapacityLiters()));
        }

        if (!scope.isEmpty()) {
            String prefix = PREF_VEHICLE_PREFIX + scope + ".";
            out.put(prefix + "activeFuelGrade", safe.activeFuelGrade().name());
            out.put(prefix + "batteryKwh", safe.batteryCapacityKwh() == null ? "" : plain(safe.batteryCapacityKwh()));
            out.put(prefix + "fuelTankL", safe.fuelTankCapacityLiters() == null ? "" : plain(safe.fuelTankCapacityLiters()));
        }
        return out;
    }

    static Integer parseMinuteOfDayOptional(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        if (t.isEmpty()) return null;
        if (t.matches("[0-9]{1,4}")) {
            int val = Integer.parseInt(t);
            if (val >= 0 && val < MINUTES_PER_DAY) {
                return val;
            }
            if (val == MINUTES_PER_DAY) {
                return 0;
            }
            return null;
        }
        if (t.matches("[0-2]?[0-9]:[0-5][0-9]")) {
            int colon = t.indexOf(':');
            int h = Integer.parseInt(t.substring(0, colon));
            int m = Integer.parseInt(t.substring(colon + 1));
            if (h == 24 && m == 0) {
                return 0;
            }
            if (h >= 0 && h <= 23 && m >= 0 && m <= 59) {
                return h * 60 + m;
            }
        }
        return null;
    }

    private static String readScopedOrGlobal(Map<String, ?> map, String scope, String scopedSuffix, String globalKey) {
        if (!scope.isEmpty()) {
            String scopedKey = PREF_VEHICLE_PREFIX + scope + "." + scopedSuffix;
            if (map.containsKey(scopedKey)) {
                return stringVal(map, scopedKey);
            }
        }
        return stringVal(map, globalKey);
    }

    private static String stringVal(Map<String, ?> map, String key) {
        Object v = map.get(key);
        return v == null ? "" : String.valueOf(v).trim();
    }

    static String applyUnitPriceKeypadKey(String current, String key) {
        return applyPatternKeypadKey(current, key, "[0-9]{0,3}(\\.[0-9]{0,4})?", null);
    }

    static String applyCapacityKeypadKey(String current, String key) {
        return applyPatternKeypadKey(current, key, "[0-9]{0,4}(\\.[0-9]{0,2})?", null);
    }

    static String applyPercentKeypadKey(String current, String key) {
        return applyPatternKeypadKey(current, key, "[0-9]{0,3}(\\.[0-9])?", HUNDRED);
    }

    private static String applyPatternKeypadKey(String current, String key, String regex, BigDecimal maxInclusive) {
        String base = current == null ? "" : current;
        String next;
        if (LedgerAnalytics.KEY_BACKSPACE.equals(key)) {
            next = base.substring(0, Math.max(0, base.length() - 1));
        } else if (".".equals(key)) {
            if (base.contains(".")) return null;
            next = base.isEmpty() ? "0." : base + ".";
        } else if (key != null && key.length() == 1 && key.charAt(0) >= '0' && key.charAt(0) <= '9') {
            next = base + key;
        } else {
            return null;
        }
        next = next.replaceFirst("^0+(?=[0-9])", "");
        if (!next.matches(regex)) {
            return null;
        }
        if (maxInclusive != null && !next.isEmpty() && !".".equals(next)) {
            String check = next.endsWith(".") ? next.substring(0, next.length() - 1) : next;
            if (!check.isEmpty() && new BigDecimal(check).compareTo(maxInclusive) > 0) {
                return null;
            }
        }
        return next;
    }

    static BigDecimal parseOptionalUnitPrice(String raw, String fieldLabel) {
        return parseOptionalPositive(raw, fieldLabel, MAX_UNIT_PRICE, 4);
    }

    static BigDecimal parseOptionalCapacity(String raw, String fieldLabel) {
        return parseOptionalPositive(raw, fieldLabel, MAX_CAPACITY, 2);
    }

    private static BigDecimal parseOptionalPositive(String raw, String fieldLabel, BigDecimal max, int maxScale) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String text = raw.trim();
        if (text.endsWith(".")) {
            text = text + "0";
        }
        if (!text.matches("[0-9]+(\\.[0-9]{1," + maxScale + "})?")) {
            throw new IllegalArgumentException(fieldLabel + "格式无效，最多支持 " + maxScale + " 位小数");
        }
        BigDecimal value = stripDecimal(new BigDecimal(text));
        if (value.signum() <= 0) {
            throw new IllegalArgumentException(fieldLabel + "需大于 0，留空表示不启用");
        }
        if (value.compareTo(max) > 0) {
            throw new IllegalArgumentException(fieldLabel + "超出合理范围");
        }
        return value;
    }

    static QuantityCalcResult computeQuantityFromPercent(
            String rawStartPct,
            String rawEndPct,
            BigDecimal capacity,
            String capacityLabel) {
        BigDecimal start = parseNonNegativePercentLenient(rawStartPct);
        BigDecimal end = parseNonNegativePercentLenient(rawEndPct);
        if (start == null || end == null) {
            return QuantityCalcResult.EMPTY;
        }
        if (end.compareTo(start) <= 0) {
            return new QuantityCalcResult(false, null, null, "结束百分比需大于起始百分比");
        }
        BigDecimal delta = stripDecimal(end.subtract(start));
        if (capacity == null || capacity.signum() <= 0) {
            String label = (capacityLabel == null || capacityLabel.isEmpty()) ? "车辆容量" : capacityLabel;
            return new QuantityCalcResult(false, delta, null, "请先在设置中填写" + label + "以按百分比换算");
        }
        BigDecimal qty = capacity.multiply(delta)
                .divide(HUNDRED, 3, RoundingMode.HALF_UP);
        qty = stripDecimal(qty);
        if (qty.signum() <= 0) {
            return QuantityCalcResult.EMPTY;
        }
        return new QuantityCalcResult(true, delta, qty, null);
    }

    static AutoCalcResult computeFuelAmount(String rawLiters, BigDecimal fuelUnitPrice, String rawDiscountYuan) {
        if (fuelUnitPrice == null || fuelUnitPrice.signum() <= 0) {
            return AutoCalcResult.EMPTY;
        }
        BigDecimal liters = parsePositiveQuantityLenient(rawLiters);
        if (liters == null) {
            return AutoCalcResult.EMPTY;
        }
        long grossCents = toCentsBounded(liters.multiply(fuelUnitPrice));
        long discountCents = parseDiscountCentsLenient(rawDiscountYuan);
        long netCents = Math.max(0L, grossCents - discountCents);
        return new AutoCalcResult(
                true,
                grossCents,
                netCents,
                LedgerEntry.amount(netCents),
                stripDecimal(liters),
                null);
    }

    static AutoCalcResult computePeakValleyCharge(
            String rawPeakKwh,
            String rawValleyKwh,
            BigDecimal peakPrice,
            BigDecimal valleyPrice,
            String rawDiscountYuan) {
        BigDecimal peakKwh = parseNonNegativeQuantityLenient(rawPeakKwh);
        BigDecimal valleyKwh = parseNonNegativeQuantityLenient(rawValleyKwh);
        boolean hasPeakInput = peakKwh != null && peakKwh.signum() > 0;
        boolean hasValleyInput = valleyKwh != null && valleyKwh.signum() > 0;
        if (!hasPeakInput && !hasValleyInput) {
            return AutoCalcResult.EMPTY;
        }
        BigDecimal safePeak = hasPeakInput ? peakKwh : BigDecimal.ZERO;
        BigDecimal safeValley = hasValleyInput ? valleyKwh : BigDecimal.ZERO;
        BigDecimal totalKwh = stripDecimal(safePeak.add(safeValley));
        if (totalKwh.compareTo(BigDecimal.valueOf(9_999_999)) > 0) {
            return new AutoCalcResult(false, 0L, 0L, "", null, "充电度数超出范围");
        }

        if (hasPeakInput && (peakPrice == null || peakPrice.signum() <= 0)) {
            return new AutoCalcResult(
                    false, 0L, 0L, "", totalKwh, "尚未设置峰电单价，点「单价与时段」补充后自动算费");
        }
        if (hasValleyInput && (valleyPrice == null || valleyPrice.signum() <= 0)) {
            return new AutoCalcResult(
                    false, 0L, 0L, "", totalKwh, "尚未设置谷电单价，点「单价与时段」补充后自动算费");
        }

        BigDecimal peakYuan = hasPeakInput ? safePeak.multiply(peakPrice) : BigDecimal.ZERO;
        BigDecimal valleyYuan = hasValleyInput ? safeValley.multiply(valleyPrice) : BigDecimal.ZERO;
        long grossCents = toCentsBounded(peakYuan.add(valleyYuan));
        long discountCents = parseDiscountCentsLenient(rawDiscountYuan);
        long netCents = Math.max(0L, grossCents - discountCents);
        return new AutoCalcResult(
                true,
                grossCents,
                netCents,
                LedgerEntry.amount(netCents),
                totalKwh,
                null);
    }

    /**
     * Allocates percentage-derived total kWh into Peak/Valley slots based on active scene and configured tariffs.
     */
    static PeakValleySplit allocatePercentTotalToPeakValley(
            BigDecimal totalKwh,
            String existingPeakText,
            String existingValleyText,
            BigDecimal peakPrice,
            BigDecimal valleyPrice,
            boolean fastCharge,
            boolean homeCharge) {
        if (totalKwh == null || totalKwh.signum() <= 0 || fastCharge) {
            return new PeakValleySplit("", "");
        }
        BigDecimal existingPeak = parseNonNegativeQuantityLenient(existingPeakText);
        BigDecimal existingValley = parseNonNegativeQuantityLenient(existingValleyText);

        // Preserve proportional/explicit split if one side already fits inside the new total
        if (!homeCharge && existingPeak != null && existingPeak.signum() > 0 && existingPeak.compareTo(totalKwh) < 0) {
            BigDecimal rem = stripDecimal(totalKwh.subtract(existingPeak));
            return new PeakValleySplit(plain(existingPeak), plain(rem));
        }
        if (valleyPrice != null && valleyPrice.signum() > 0) {
            return new PeakValleySplit("", plain(totalKwh));
        }
        if (peakPrice != null && peakPrice.signum() > 0) {
            return new PeakValleySplit(plain(totalKwh), "");
        }
        if (homeCharge || (existingValley != null && existingValley.signum() > 0)) {
            return new PeakValleySplit("", plain(totalKwh));
        }
        return new PeakValleySplit("", "");
    }

    /**
     * When percentage mode defines a fixed {@code percentageTotalKwh} and the user edits one side
     * (e.g. types 10 kWh into Peak out of 48.75 kWh total), automatically computes the complementary
     * remainder for the other side (38.75 kWh Valley). Returns {@code null} if {@code editedValue}
     * reaches or exceeds {@code percentageTotalKwh} so normal additive Peak + Valley mode takes over.
     */
    static PeakValleySplit adjustRemainderForFixedTotal(
            BigDecimal percentageTotalKwh,
            String editedText,
            boolean editedPeak) {
        if (percentageTotalKwh == null || percentageTotalKwh.signum() <= 0) {
            return null;
        }
        if (editedText == null || editedText.trim().isEmpty()) {
            return editedPeak
                    ? new PeakValleySplit("", plain(percentageTotalKwh))
                    : new PeakValleySplit(plain(percentageTotalKwh), "");
        }
        BigDecimal edited = parseNonNegativeQuantityLenient(editedText);
        if (edited == null || edited.compareTo(percentageTotalKwh) >= 0) {
            return null;
        }
        BigDecimal remainder = stripDecimal(percentageTotalKwh.subtract(edited));
        String remText = remainder.signum() <= 0 ? "" : plain(remainder);
        return editedPeak
                ? new PeakValleySplit(editedText, remText)
                : new PeakValleySplit(remText, editedText);
    }

    static BigDecimal stripDecimal(BigDecimal value) {
        if (value == null) return null;
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    static String plain(BigDecimal value) {
        return value == null ? "" : stripDecimal(value).toPlainString();
    }

    private static BigDecimal normalizePositive(BigDecimal value) {
        if (value == null || value.signum() <= 0) return null;
        return stripDecimal(value);
    }

    private static BigDecimal safePositiveDecimal(String raw, BigDecimal max, int maxScale) {
        try {
            return parseOptionalPositive(raw, "", max, maxScale);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static BigDecimal parseNonNegativePercentLenient(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        if (t.isEmpty() || ".".equals(t)) return null;
        if (t.endsWith(".")) t = t + "0";
        if (!t.matches("[0-9]{1,3}(\\.[0-9])?")) return null;
        BigDecimal v = new BigDecimal(t);
        if (v.signum() < 0 || v.compareTo(HUNDRED) > 0) return null;
        return stripDecimal(v);
    }

    static BigDecimal parsePositiveQuantityLenient(String raw) {
        BigDecimal v = parseNonNegativeQuantityLenient(raw);
        return (v != null && v.signum() > 0) ? v : null;
    }

    static BigDecimal parseNonNegativeQuantityLenient(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        if (t.isEmpty() || ".".equals(t)) return null;
        if (t.endsWith(".")) t = t + "0";
        if (!t.matches("[0-9]{1,7}(\\.[0-9]{1,3})?")) return null;
        BigDecimal v = stripDecimal(new BigDecimal(t));
        if (v.signum() < 0 || v.compareTo(BigDecimal.valueOf(9_999_999)) > 0) return null;
        return v;
    }

    private static long parseDiscountCentsLenient(String raw) {
        if (raw == null) return 0L;
        String t = raw.trim();
        if (t.isEmpty() || ".".equals(t)) return 0L;
        if (t.endsWith(".")) t = t + "0";
        try {
            return LedgerEntry.parseCents(t, "优惠金额");
        } catch (IllegalArgumentException ignored) {
            return 0L;
        }
    }

    private static long toCentsBounded(BigDecimal yuan) {
        BigDecimal scaled = yuan.multiply(HUNDRED).setScale(0, RoundingMode.HALF_UP);
        if (scaled.signum() <= 0) return 0L;
        if (scaled.compareTo(BigDecimal.valueOf(MAX_CENTS)) > 0) {
            return MAX_CENTS;
        }
        return scaled.longValueExact();
    }
}
