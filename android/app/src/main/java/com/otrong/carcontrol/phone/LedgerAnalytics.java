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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-JVM analytics, unit-price telemetry, day timeline grouping, keypad sanitization,
 * and lossless charge/fuel tag codecs for Car Ledger 2.0.
 */
final class LedgerAnalytics {
    static final String KEY_BACKSPACE = "BACKSPACE";
    private static final DateTimeFormatter DAY_HEADER_DATE = DateTimeFormatter.ofPattern("M月d日", Locale.ROOT);
    private static final DateTimeFormatter CROSS_YEAR_DAY_HEADER = DateTimeFormatter.ofPattern("uuuu年M月d日", Locale.ROOT);
    private static final String TAG_FAST_CHARGE = "[超充]";
    private static final String TAG_FAST_CHARGE_ALT = "[快充]";
    private static final String TAG_HOME_CHARGE = "[家充]";
    private static final String TAG_FULL_CHARGE = "[充满]";
    private static final Pattern PEAK_VALLEY_TAG_PATTERN =
            Pattern.compile("^\\[峰谷\\s+([0-9]+(?:\\.[0-9]{1,3})?)/([0-9]+(?:\\.[0-9]{1,3})?)]");

    record MonthPoint(YearMonth month, long cents, int count) {}

    record CategoryShare(LedgerEntry.Category category, long cents, int count, int percent) {
        String percentLabel(long monthCents) {
            if (cents > 0 && percent == 0) return "<1%";
            if (percent == 100 && cents < monthCents) return ">99%";
            return percent + "%";
        }
    }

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

    record ParsedChargeNote(
            boolean fastCharge,
            boolean homeCharge,
            boolean fullCharge,
            BigDecimal peakKwh,
            BigDecimal valleyKwh,
            String cleanNote) {

        boolean hasPeakValley() {
            return (peakKwh != null && peakKwh.signum() > 0)
                    || (valleyKwh != null && valleyKwh.signum() > 0);
        }

        boolean hasBothPeakAndValley() {
            return peakKwh != null && peakKwh.signum() > 0
                    && valleyKwh != null && valleyKwh.signum() > 0;
        }

        boolean hasPeakOnly() {
            return peakKwh != null && peakKwh.signum() > 0
                    && (valleyKwh == null || valleyKwh.signum() <= 0);
        }

        boolean hasValleyOnly() {
            return valleyKwh != null && valleyKwh.signum() > 0
                    && (peakKwh == null || peakKwh.signum() <= 0);
        }
    }

    record ParsedFuelNote(LedgerPricing.FuelGrade fuelGrade, String cleanNote) {}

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

    static List<CategoryShare> computeCategoryShares(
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

        // Allocate the rounding remainder to the largest fractions. Stable ties follow the display order.
        EnumMap<LedgerEntry.Category, Integer> percents = new EnumMap<>(LedgerEntry.Category.class);
        if (grandTotal > 0) {
            int remaining = 100;
            for (LedgerEntry.Category cat : present) {
                int whole = (int) (catCents.get(cat) * 100L / grandTotal);
                percents.put(cat, whole);
                remaining -= whole;
            }
            var byRemainder = new ArrayList<>(present);
            byRemainder.sort((a, b) -> Long.compare(
                    catCents.get(b) * 100L % grandTotal, catCents.get(a) * 100L % grandTotal));
            for (int i = 0; i < remaining; i++) percents.merge(byRemainder.get(i), 1, Integer::sum);
        }

        List<CategoryShare> shares = new ArrayList<>(present.size());
        for (LedgerEntry.Category cat : present) {
            long c = catCents.getOrDefault(cat, 0L);
            int cnt = catCounts.getOrDefault(cat, 0);
            shares.add(new CategoryShare(cat, c, cnt, percents.getOrDefault(cat, 0)));
        }
        return shares;
    }

    static String categoryComparison(long cents, int count, long previousCents, int previousCount) {
        if (previousCount == 0) return count == 0 ? "" : "上月无记录";
        if (count == 0) return "上月 " + previousCount + " 笔 · ¥ " + LedgerEntry.amount(previousCents);
        long change = cents - previousCents;
        int visits = count - previousCount;
        if (change == 0 && visits == 0) return "实付和笔数都与上月持平";
        String spent = change == 0 ? "实付与上月持平"
                : (change > 0 ? "比上月多花 ¥ " : "比上月少花 ¥ ") + LedgerEntry.amount(Math.abs(change));
        String frequency = visits == 0 ? "笔数相同" : (visits > 0 ? "多 " : "少 ") + Math.abs(visits) + " 笔";
        return spent + " · " + frequency;
    }

    /** LedgerStore returns newest first. Limit rendered rows without cutting the last day's totals. */
    static List<DayGroup> timelineDays(List<LedgerEntry> entries, LocalDate today, int limit) {
        if (limit <= 0 || entries.isEmpty()) return List.of();
        if (entries.size() <= limit) return groupByDay(entries, today);
        List<DayGroup> groups = groupByDay(entries.subList(0, limit), today);
        int last = groups.size() - 1;
        DayGroup day = groups.get(last);
        long cents = day.dayCents();
        int count = day.count();
        for (int i = limit; i < entries.size(); i++) {
            LedgerEntry entry = entries.get(i);
            if (!day.date().equals(entry.when().toLocalDate())) break;
            cents += entry.cents();
            count++;
        }
        groups.set(last, new DayGroup(day.date(), day.headerLabel(), cents, count, day.entries()));
        return groups;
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
            return new ParsedChargeNote(false, false, false, null, null, "");
        }
        String rest = rawNote.trim();
        boolean fast = false;
        boolean home = false;
        boolean full = false;
        BigDecimal peak = null;
        BigDecimal valley = null;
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
            } else {
                Matcher m = PEAK_VALLEY_TAG_PATTERN.matcher(rest);
                if (m.find()) {
                    peak = LedgerPricing.parsePositiveQuantityLenient(m.group(1));
                    valley = LedgerPricing.parsePositiveQuantityLenient(m.group(2));
                    rest = rest.substring(m.end()).trim();
                    matched = true;
                }
            }
        }
        if (fast && home) {
            home = false;
        }
        return new ParsedChargeNote(fast, home, full, peak, valley, rest);
    }

    static String composeChargeNote(boolean fastCharge, boolean homeCharge, boolean fullCharge, String cleanNote) {
        return composeChargeNote(fastCharge, homeCharge, fullCharge, null, null, cleanNote);
    }

    static String composeChargeNote(
            boolean fastCharge,
            boolean homeCharge,
            boolean fullCharge,
            BigDecimal peakKwh,
            BigDecimal valleyKwh,
            String cleanNote) {
        StringBuilder prefix = new StringBuilder();
        if (fastCharge) {
            prefix.append(TAG_FAST_CHARGE);
        } else if (homeCharge) {
            prefix.append(TAG_HOME_CHARGE);
        }
        if (fullCharge) {
            prefix.append(TAG_FULL_CHARGE);
        }
        boolean hasPeak = peakKwh != null && peakKwh.signum() > 0;
        boolean hasValley = valleyKwh != null && valleyKwh.signum() > 0;
        if (hasPeak || hasValley) {
            prefix.append("[峰谷 ")
                    .append(hasPeak ? LedgerPricing.plain(peakKwh) : "0")
                    .append('/')
                    .append(hasValley ? LedgerPricing.plain(valleyKwh) : "0")
                    .append(']');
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

    static String formatPeakValleySpec(ParsedChargeNote parsed) {
        if (parsed == null || !parsed.hasPeakValley()) {
            return null;
        }
        if (parsed.hasBothPeakAndValley()) {
            return "峰 " + LedgerPricing.plain(parsed.peakKwh())
                    + " kWh · 谷 " + LedgerPricing.plain(parsed.valleyKwh()) + " kWh";
        }
        if (parsed.hasPeakOnly()) {
            return "峰电 " + LedgerPricing.plain(parsed.peakKwh()) + " kWh";
        }
        return "谷电 " + LedgerPricing.plain(parsed.valleyKwh()) + " kWh";
    }

    static ParsedFuelNote parseFuelNote(String rawNote) {
        if (rawNote == null || rawNote.isEmpty()) {
            return new ParsedFuelNote(null, "");
        }
        String trimmed = rawNote.trim();
        for (LedgerPricing.FuelGrade grade : LedgerPricing.FuelGrade.values()) {
            if (trimmed.startsWith(grade.noteTag)) {
                String rest = trimmed.substring(grade.noteTag.length()).trim();
                return new ParsedFuelNote(grade, rest);
            }
        }
        return new ParsedFuelNote(null, rawNote);
    }

    static String composeFuelNote(LedgerPricing.FuelGrade fuelGrade, String cleanNote) {
        String body = cleanNote == null ? "" : cleanNote.trim();
        if (fuelGrade == null) {
            return body;
        }
        if (body.isEmpty()) {
            return fuelGrade.noteTag;
        }
        String combined = fuelGrade.noteTag + " " + body;
        if (combined.length() > LedgerEntry.MAX_NOTE) {
            return combined.substring(0, LedgerEntry.MAX_NOTE);
        }
        return combined;
    }

    static List<String> extractBadges(LedgerEntry entry) {
        List<String> badges = new ArrayList<>(4);
        if (entry.category() == LedgerEntry.Category.CHARGE) {
            ParsedChargeNote parsed = parseChargeNote(entry.note());
            if (parsed.fastCharge()) badges.add("超充");
            if (parsed.homeCharge()) badges.add("家充");
            if (parsed.hasBothPeakAndValley()) {
                badges.add("峰谷电");
            } else if (parsed.hasPeakOnly()) {
                badges.add("峰电");
            } else if (parsed.hasValleyOnly() && !parsed.homeCharge()) {
                badges.add("谷电");
            }
            if (parsed.fullCharge()) badges.add("充满");
        } else if (entry.category() == LedgerEntry.Category.FUEL) {
            ParsedFuelNote fuelParsed = parseFuelNote(entry.note());
            if (fuelParsed.fuelGrade() != null) {
                badges.add(fuelParsed.fuelGrade().shortLabel);
            }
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
        if (entry.category() == LedgerEntry.Category.FUEL) {
            ParsedFuelNote parsedFuel = parseFuelNote(entry.note());
            return parsedFuel.fuelGrade() != null ? parsedFuel.cleanNote() : entry.note().trim();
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
