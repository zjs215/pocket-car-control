package com.otrong.carcontrol.phone;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-JVM analytics, unit-price telemetry, day timeline grouping, keypad sanitization,
 * and lossless charge-tag codec for Car Ledger 2.0.
 */
final class LedgerAnalytics {
    static final String KEY_BACKSPACE = "BACKSPACE";
    private static final DateTimeFormatter DAY_HEADER_DATE = DateTimeFormatter.ofPattern("M月d日", Locale.ROOT);
    private static final DateTimeFormatter CROSS_YEAR_DAY_HEADER = DateTimeFormatter.ofPattern("uuuu年M月d日", Locale.ROOT);
    private static final String TAG_FAST_CHARGE = "[超充]";
    private static final String TAG_FAST_CHARGE_ALT = "[快充]";
    private static final String TAG_HOME_CHARGE = "[家充]";
    private static final String TAG_FULL_CHARGE = "[充满]";

    record MonthPoint(YearMonth month, long cents, int count) {}

    record CategoryShare(LedgerEntry.Category category, long cents, int count, int percent) {}

    record MonthlyTelemetry(
            long totalCents,
            int totalCount,
            long totalDiscountCents,
            BigDecimal chargeKwh,
            int chargeCount,
            String avgChargePrice,
            BigDecimal fuelLiters,
            int fuelCount,
            String avgFuelPrice,
            Integer momDeltaPercent,
            List<CategoryShare> shares) {}

    record DayGroup(LocalDate date, String headerLabel, long dayCents, int count, List<LedgerEntry> entries) {}

    record ParsedChargeNote(boolean fastCharge, boolean homeCharge, boolean fullCharge, String cleanNote) {}

    private LedgerAnalytics() {}

    static String formatEntryUnitPrice(LedgerEntry.Category category, long cents, BigDecimal quantity) {
        if (category == null || !category.hasQuantity() || cents < 0 || quantity == null) {
            return null;
        }
        if (quantity.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        BigDecimal yuan = BigDecimal.valueOf(cents, 2);
        BigDecimal unitPrice = yuan.divide(quantity, 2, RoundingMode.HALF_UP);
        return "¥" + unitPrice.toPlainString() + "/" + category.priceUnitLabel();
    }

    static String formatLiveUnitPrice(LedgerEntry.Category category, String rawAmount, String rawQuantity) {
        if (category == null || !category.hasQuantity() || rawAmount == null || rawQuantity == null) {
            return null;
        }
        String amt = rawAmount.trim();
        String qty = rawQuantity.trim();
        if (amt.isEmpty() || qty.isEmpty() || ".".equals(amt) || ".".equals(qty)) {
            return null;
        }
        try {
            String normalizedAmt = amt.endsWith(".") ? amt + "0" : amt;
            String normalizedQty = qty.endsWith(".") ? qty + "0" : qty;
            long cents = LedgerEntry.parseCents(normalizedAmt, "实付金额");
            BigDecimal quantity = LedgerEntry.optionalDecimal(normalizedQty, "补能量");
            if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) {
                return null;
            }
            BigDecimal unitPrice = BigDecimal.valueOf(cents, 2).divide(quantity, 2, RoundingMode.HALF_UP);
            return "≈ ¥" + unitPrice.toPlainString() + " / " + category.unitLabel();
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    static MonthlyTelemetry analyzeMonth(List<LedgerEntry> entries, long previousMonthCents) {
        long totalCents = 0L;
        long totalDiscountCents = 0L;
        int totalCount = entries == null ? 0 : entries.size();

        BigDecimal chargeKwh = BigDecimal.ZERO;
        long chargeWithQtyCents = 0L;
        int chargeCount = 0;

        BigDecimal fuelLiters = BigDecimal.ZERO;
        long fuelWithQtyCents = 0L;
        int fuelCount = 0;

        EnumMap<LedgerEntry.Category, Long> catCents = new EnumMap<>(LedgerEntry.Category.class);
        EnumMap<LedgerEntry.Category, Integer> catCounts = new EnumMap<>(LedgerEntry.Category.class);

        if (entries != null) {
            for (LedgerEntry entry : entries) {
                totalCents += entry.cents();
                if (entry.discountCents() != null && entry.discountCents() > 0) {
                    totalDiscountCents += entry.discountCents();
                }
                catCents.merge(entry.category(), entry.cents(), Long::sum);
                catCounts.merge(entry.category(), 1, Integer::sum);

                if (entry.category() == LedgerEntry.Category.CHARGE) {
                    chargeCount++;
                    if (entry.quantity() != null && entry.quantity().compareTo(BigDecimal.ZERO) > 0) {
                        chargeKwh = chargeKwh.add(entry.quantity());
                        chargeWithQtyCents += entry.cents();
                    }
                } else if (entry.category() == LedgerEntry.Category.FUEL) {
                    fuelCount++;
                    if (entry.quantity() != null && entry.quantity().compareTo(BigDecimal.ZERO) > 0) {
                        fuelLiters = fuelLiters.add(entry.quantity());
                        fuelWithQtyCents += entry.cents();
                    }
                }
            }
        }

        String avgCharge = chargeKwh.compareTo(BigDecimal.ZERO) > 0
                ? formatEntryUnitPrice(LedgerEntry.Category.CHARGE, chargeWithQtyCents, chargeKwh)
                : null;
        String avgFuel = fuelLiters.compareTo(BigDecimal.ZERO) > 0
                ? formatEntryUnitPrice(LedgerEntry.Category.FUEL, fuelWithQtyCents, fuelLiters)
                : null;

        Integer momDelta = null;
        if (previousMonthCents > 0L) {
            momDelta = Math.round((totalCents - previousMonthCents) * 100f / previousMonthCents);
        }

        List<CategoryShare> shares = computeCategoryShares(catCents, catCounts);
        return new MonthlyTelemetry(
                totalCents,
                totalCount,
                totalDiscountCents,
                chargeKwh.stripTrailingZeros(),
                chargeCount,
                avgCharge,
                fuelLiters.stripTrailingZeros(),
                fuelCount,
                avgFuel,
                momDelta,
                shares);
    }

    static List<CategoryShare> computeCategoryShares(List<LedgerEntry> entries) {
        EnumMap<LedgerEntry.Category, Long> catCents = new EnumMap<>(LedgerEntry.Category.class);
        EnumMap<LedgerEntry.Category, Integer> catCounts = new EnumMap<>(LedgerEntry.Category.class);
        if (entries != null) {
            for (LedgerEntry entry : entries) {
                catCents.merge(entry.category(), entry.cents(), Long::sum);
                catCounts.merge(entry.category(), 1, Integer::sum);
            }
        }
        return computeCategoryShares(catCents, catCounts);
    }

    private static List<CategoryShare> computeCategoryShares(
            EnumMap<LedgerEntry.Category, Long> catCents,
            EnumMap<LedgerEntry.Category, Integer> catCounts) {
        long positiveTotal = 0L;
        for (long c : catCents.values()) {
            if (c > 0L) positiveTotal += c;
        }
        final long grandTotal = positiveTotal;
        List<LedgerEntry.Category> present = new ArrayList<>();
        for (LedgerEntry.Category category : LedgerEntry.Category.values()) {
            long c = catCents.getOrDefault(category, 0L);
            int cnt = catCounts.getOrDefault(category, 0);
            if (c > 0L || cnt > 0) {
                present.add(category);
            }
        }
        present.sort((a, b) -> {
            int cmp = Long.compare(catCents.getOrDefault(b, 0L), catCents.getOrDefault(a, 0L));
            return cmp != 0 ? cmp : Integer.compare(a.ordinal(), b.ordinal());
        });

        List<CategoryShare> shares = new ArrayList<>(present.size());
        for (LedgerEntry.Category cat : present) {
            long c = catCents.getOrDefault(cat, 0L);
            int cnt = catCounts.getOrDefault(cat, 0);
            int pct = (grandTotal > 0L && c > 0L) ? Math.max(1, Math.round(c * 100f / grandTotal)) : 0;
            shares.add(new CategoryShare(cat, c, cnt, pct));
        }
        return shares;
    }

    static List<DayGroup> groupByDay(List<LedgerEntry> entries, LocalDate today) {
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        LocalDate anchor = today == null ? LocalDate.now() : today;
        Map<LocalDate, List<LedgerEntry>> buckets = new LinkedHashMap<>();
        for (LedgerEntry entry : entries) {
            buckets.computeIfAbsent(entry.when().toLocalDate(), ignored -> new ArrayList<>()).add(entry);
        }
        List<DayGroup> result = new ArrayList<>(buckets.size());
        for (Map.Entry<LocalDate, List<LedgerEntry>> bucket : buckets.entrySet()) {
            LocalDate date = bucket.getKey();
            List<LedgerEntry> dayEntries = bucket.getValue();
            long dayCents = 0L;
            for (LedgerEntry item : dayEntries) {
                dayCents += item.cents();
            }
            result.add(new DayGroup(date, formatDayHeader(date, anchor), dayCents, dayEntries.size(), dayEntries));
        }
        return result;
    }

    static String formatDayHeader(LocalDate date, LocalDate today) {
        String datePart = date.getYear() == today.getYear()
                ? date.format(DAY_HEADER_DATE)
                : date.format(CROSS_YEAR_DAY_HEADER);
        if (date.equals(today)) {
            return datePart + " · 今天";
        }
        if (date.equals(today.minusDays(1))) {
            return datePart + " · 昨天";
        }
        return datePart + " · " + weekdayName(date.getDayOfWeek());
    }

    private static String weekdayName(DayOfWeek dayOfWeek) {
        return switch (dayOfWeek) {
            case MONDAY -> "周一";
            case TUESDAY -> "周二";
            case WEDNESDAY -> "周三";
            case THURSDAY -> "周四";
            case FRIDAY -> "周五";
            case SATURDAY -> "周六";
            case SUNDAY -> "周日";
        };
    }

    static ParsedChargeNote parseChargeNote(String rawNote) {
        if (rawNote == null || rawNote.isEmpty()) {
            return new ParsedChargeNote(false, false, false, "");
        }
        String rest = rawNote.trim();
        boolean fast = false;
        boolean home = false;
        boolean full = false;
        boolean matched = true;
        while (matched) {
            matched = false;
            if (rest.startsWith(TAG_FAST_CHARGE)) {
                fast = true;
                rest = rest.substring(TAG_FAST_CHARGE.length()).trim();
                matched = true;
            } else if (rest.startsWith(TAG_FAST_CHARGE_ALT)) {
                fast = true;
                rest = rest.substring(TAG_FAST_CHARGE_ALT.length()).trim();
                matched = true;
            } else if (rest.startsWith(TAG_HOME_CHARGE)) {
                home = true;
                rest = rest.substring(TAG_HOME_CHARGE.length()).trim();
                matched = true;
            } else if (rest.startsWith(TAG_FULL_CHARGE)) {
                full = true;
                rest = rest.substring(TAG_FULL_CHARGE.length()).trim();
                matched = true;
            }
        }
        if (fast && home) {
            home = false;
        }
        return new ParsedChargeNote(fast, home, full, rest);
    }

    static String composeChargeNote(boolean fastCharge, boolean homeCharge, boolean fullCharge, String cleanNote) {
        StringBuilder prefix = new StringBuilder();
        if (fastCharge) {
            prefix.append(TAG_FAST_CHARGE);
        } else if (homeCharge) {
            prefix.append(TAG_HOME_CHARGE);
        }
        if (fullCharge) {
            prefix.append(TAG_FULL_CHARGE);
        }
        String body = cleanNote == null ? "" : cleanNote.trim();
        if (prefix.length() == 0) {
            return body;
        }
        if (body.isEmpty()) {
            return prefix.toString();
        }
        String combined = prefix + " " + body;
        if (combined.length() > LedgerEntry.MAX_NOTE) {
            return combined.substring(0, LedgerEntry.MAX_NOTE);
        }
        return combined;
    }

    static List<String> extractBadges(LedgerEntry entry) {
        List<String> badges = new ArrayList<>(3);
        if (entry.category() == LedgerEntry.Category.CHARGE) {
            ParsedChargeNote parsed = parseChargeNote(entry.note());
            if (parsed.fastCharge()) badges.add("超充");
            if (parsed.homeCharge()) badges.add("家充");
            if (parsed.fullCharge()) badges.add("充满");
        } else if (entry.category() == LedgerEntry.Category.FUEL) {
            if (entry.fullTank()) badges.add("已加满");
            if (entry.lowFuel()) badges.add("亮红灯");
        }
        return badges;
    }

    static String cleanDisplayNote(LedgerEntry entry) {
        if (entry == null || entry.note() == null || entry.note().isEmpty()) {
            return "";
        }
        if (entry.category() == LedgerEntry.Category.CHARGE) {
            return parseChargeNote(entry.note()).cleanNote();
        }
        return entry.note().trim();
    }

    /**
     * Pure-JVM keypad input mutator supporting 2-decimal currency slots and 3-decimal energy slots.
     * Returns {@code null} when the keystroke should be rejected.
     */
    static String applyKeypadKey(String current, String key, boolean threeDecimals) {
        String base = current == null ? "" : current;
        String next;
        if (KEY_BACKSPACE.equals(key) || "⌫".equals(key)) {
            next = base.substring(0, Math.max(0, base.length() - 1));
        } else if (".".equals(key)) {
            if (base.contains(".")) return null;
            next = base.isEmpty() ? "0." : base + ".";
        } else {
            next = base + key;
        }
        next = next.replaceFirst("^0+(?=[0-9])", "");
        String pattern = threeDecimals
                ? "[0-9]{0,5}(\\.[0-9]{0,3})?"
                : "[0-9]{0,6}(\\.[0-9]{0,2})?";
        return next.matches(pattern) ? next : null;
    }

    static String formatCompactYuan(long cents) {
        if (cents <= 0L) return "¥0";
        if (cents >= 1_000_000L) {
            BigDecimal wan = BigDecimal.valueOf(cents).divide(BigDecimal.valueOf(1_000_000L), 1, RoundingMode.HALF_UP);
            return "¥" + wan.stripTrailingZeros().toPlainString() + "w";
        }
        long yuan = Math.round(cents / 100.0);
        return "¥" + yuan;
    }
}
