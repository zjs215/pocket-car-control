package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Pure-JVM configuration, persistence codec, keypad input rules, and chained auto-calculation
 * engine ({@code % -> kWh / L -> CNY}) for Car Ledger fuel pricing, peak/valley electricity
 * tariffs, and vehicle battery/tank capacities.
 */
final class LedgerPricing {
    static final String PREF_ACTIVE_FUEL_GRADE = "ledger.pricing.activeFuelGrade";
    static final String PREF_FUEL_PRICE_PREFIX = "ledger.pricing.fuel.";
    static final String PREF_PEAK_ELEC_PRICE = "ledger.pricing.elec.peak";
    static final String PREF_VALLEY_ELEC_PRICE = "ledger.pricing.elec.valley";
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
            BigDecimal fuelTankCapacityLiters) {

        static final Config EMPTY = new Config(
                FuelGrade.GASOLINE_92,
                new EnumMap<>(FuelGrade.class),
                null,
                null,
                null,
                null);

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

        boolean isConfigured() {
            return hasAnyFuelPrice() || hasAnyElecPrice() || hasBatteryCapacity() || hasFuelTankCapacity();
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

    private LedgerPricing() {}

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

        String gradeRaw = readScopedOrGlobal(map, scope, "activeFuelGrade", PREF_ACTIVE_FUEL_GRADE);
        FuelGrade activeGrade = FuelGrade.fromNameOrDefault(gradeRaw);

        String batteryRaw = stringVal(map, scope.isEmpty() ? PREF_BATTERY_KWH : PREF_VEHICLE_PREFIX + scope + ".batteryKwh");
        BigDecimal battery = safePositiveDecimal(batteryRaw, MAX_CAPACITY, 2);

        String tankRaw = stringVal(map, scope.isEmpty() ? PREF_FUEL_TANK_L : PREF_VEHICLE_PREFIX + scope + ".fuelTankL");
        BigDecimal tank = safePositiveDecimal(tankRaw, MAX_CAPACITY, 2);

        return new Config(activeGrade, prices, peak, valley, battery, tank);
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
                    false, 0L, 0L, "", totalKwh, "尚未设置峰电单价，点「单价与容量」补充后自动算费");
        }
        if (hasValleyInput && (valleyPrice == null || valleyPrice.signum() <= 0)) {
            return new AutoCalcResult(
                    false, 0L, 0L, "", totalKwh, "尚未设置谷电单价，点「单价与容量」补充后自动算费");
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
