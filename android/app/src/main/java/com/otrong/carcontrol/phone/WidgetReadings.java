package com.otrong.carcontrol.phone;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class WidgetReadings {
    static final long FUTURE_CLOCK_SKEW_TOLERANCE_MS = 300_000L;
    private static final Pattern RANGE = Pattern.compile(
            "(\\d{1,3}(?:,\\d{3})|\\d{1,5})\\s*(?:km|㎞|公里)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PERCENT = Pattern.compile("(\\d{1,3})\\s*%");
    private static final Pattern PLACEHOLDER_RANGE = Pattern.compile("--+\\s*(?:km|㎞|公里)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PLACEHOLDER_PERCENT = Pattern.compile("--+\\s*%");
    private static final Pattern UPDATED = Pattern.compile(
            "(?:(\\d{4})[-\u2013/.年])?(\\d{1,2})[-\u2013/.月](\\d{1,2})(?:\\s*日\\s*|\\s+)"
                    + "(凌晨|上午|早上|中午|下午|傍晚|晚上)?\\s*(\\d{1,2}):(\\d{2})(?:\\s*(AM|PM))?",
            Pattern.CASE_INSENSITIVE);

    record Distance(String value, String unit) {
        Integer kilometers() {
            String text = value.replace('\u00a0', ' ').trim();
            Matcher distance = RANGE.matcher(text);
            String cleanedUnit = unit.replace('\u00a0', ' ').trim();
            if (!cleanedUnit.isEmpty()) {
                if (!cleanedUnit.equalsIgnoreCase("km") && !cleanedUnit.equals("㎞") && !cleanedUnit.equals("公里")) {
                    return null;
                }
                if (!distance.matches()) distance = RANGE.matcher(text + " " + cleanedUnit);
            }
            return distance.matches() ? Integer.parseInt(distance.group(1).replace(",", "")) : null;
        }

        Integer percent() {
            String text = value.replace('\u00a0', ' ').trim();
            String cleanedUnit = unit.replace('\u00a0', ' ').trim();
            Matcher match = PERCENT.matcher(cleanedUnit.isEmpty() ? text : text + " " + cleanedUnit);
            if (!match.matches()) return null;
            int pct = Integer.parseInt(match.group(1));
            return pct >= 0 && pct <= 100 ? pct : null;
        }
    }

    record Energy(Distance distance, Integer percent) {}

    private WidgetReadings() {}

    /**
     * Extracts a unique kilometer value from a combined telemetry label (e.g. {@code "电量 85%  452km"}).
     * Rejects placeholder dashes ({@code "--km"}) and ambiguous strings containing multiple kilometer numbers.
     */
    static Distance extractEmbeddedKilometers(String raw) {
        if (raw == null) return new Distance("", "");
        String text = raw.replace('\u00a0', ' ').trim();
        if (text.isEmpty() || PLACEHOLDER_RANGE.matcher(text).find()) return new Distance("", "");
        Matcher matcher = RANGE.matcher(text);
        if (!matcher.find() || isPrecededByMinusSign(text, matcher.start())) return new Distance("", "");
        String digits = matcher.group(1).replace(",", "");
        if (matcher.find()) return new Distance("", "");
        return new Distance(digits, "km");
    }

    /**
     * Extracts a unique 0..100 battery percentage from a combined telemetry label (e.g. {@code "电量 85%  452km"}).
     * Rejects placeholder dashes ({@code "--%"}) and ambiguous strings containing multiple percentage numbers.
     */
    static Integer extractEmbeddedPercent(String raw) {
        if (raw == null) return null;
        String text = raw.replace('\u00a0', ' ').trim();
        if (text.isEmpty() || PLACEHOLDER_PERCENT.matcher(text).find()) return null;
        Matcher matcher = PERCENT.matcher(text);
        if (!matcher.find() || isPrecededByMinusSign(text, matcher.start())) return null;
        int pct = Integer.parseInt(matcher.group(1));
        if (matcher.find()) return null;
        return pct >= 0 && pct <= 100 ? pct : null;
    }

    private static boolean isPrecededByMinusSign(String text, int matchStart) {
        int idx = matchStart - 1;
        while (idx >= 0 && Character.isWhitespace(text.charAt(idx))) {
            idx--;
        }
        if (idx < 0) return false;
        char ch = text.charAt(idx);
        return ch == '-' || ch == '−';
    }

    static long parseTimestamp(String updateLabel, long receivedAt, ZoneId zone) {
        if (updateLabel == null) return 0;
        Matcher time = UPDATED.matcher(updateLabel.trim());
        return time.find() ? parseTime(time, receivedAt, zone) : 0;
    }

    static VehicleStatus parse(Distance total, Energy electric, Energy fuel, String motion,
                               String updateLabel, long receivedAt, ZoneId zone) {
        return parse(BrandConfig.GALAXY, total, electric, fuel, motion, updateLabel, receivedAt, zone);
    }

    static boolean isKnownTemplateTimestampLabel(String raw) {
        if (raw == null) return false;
        String trimmed = raw.trim();
        return "03-15 12:00".equals(trimmed)
                || "05-12 12:45".equals(trimmed)
                || "更新于03/15 12:00".equals(trimmed);
    }

    static VehicleStatus parse(BrandConfig config, Distance total, Energy electric, Energy fuel, String motion,
                               String updateLabel, long receivedAt, ZoneId zone) {
        return parse(config, total, electric, fuel, motion, updateLabel, receivedAt, zone, false);
    }

    static VehicleStatus parse(BrandConfig config, Distance total, Energy electric, Energy fuel, String motion,
                               String updateLabel, long receivedAt, ZoneId zone,
                               boolean allowBoundNeutralTelemetry) {
        String label = updateLabel.trim();
        long updatedAt = parseTimestamp(label, receivedAt, zone);
        if (updatedAt == 0) return VehicleStatus.EMPTY;

        Integer totalKm = total.kilometers();
        Integer electricKm = electric.distance().kilometers();
        Integer fuelKm = fuel.distance().kilometers();
        Integer electricPercent = electric.percent() == null ? total.percent() : electric.percent();
        if (config == BrandConfig.GEELY && "更新于03/15 12:00".equals(label)
                && totalKm == null && electricKm == null && fuelKm == null) {
            return VehicleStatus.EMPTY;
        }
        if ("03-15 12:00".equals(label)
                && (Integer.valueOf(364).equals(totalKm)
                || (totalKm == null && Integer.valueOf(37).equals(electric.percent())
                && Integer.valueOf(37).equals(fuel.percent())))
                && electricKm == null && fuelKm == null) {
            return VehicleStatus.EMPTY;
        }
        if (totalKm == null && electricKm == null && fuelKm == null
                && electricPercent == null && fuel.percent() == null) {
            if (!allowBoundNeutralTelemetry
                    || isKnownTemplateTimestampLabel(label)
                    || WidgetTree.isTimeLoadingText(label)
                    || WidgetTree.isTransientTimeTipText(label)) {
                return VehicleStatus.EMPTY;
            }
            return new VehicleStatus(null, null, null, null, null, motion.trim(), updatedAt, label);
        }
        return new VehicleStatus(totalKm, electricKm, fuelKm, electricPercent, fuel.percent(),
                motion.trim(), updatedAt, label);
    }

    private static long parseTime(Matcher time, long now, ZoneId zone) {
        LocalDateTime current = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone);
        int month = Integer.parseInt(time.group(2));
        int year = time.group(1) != null ? Integer.parseInt(time.group(1))
                : current.getYear() - (current.getMonthValue() == 1 && month == 12 ? 1 : 0);
        int hour = adjustHour(Integer.parseInt(time.group(5)), time.group(4), time.group(7));
        try {
            LocalDateTime value = LocalDateTime.of(year, month, Integer.parseInt(time.group(3)),
                    hour, Integer.parseInt(time.group(6)));
            long epoch = value.atZone(zone).toInstant().toEpochMilli();
            return epoch > 0 && epoch <= now + FUTURE_CLOCK_SKEW_TOLERANCE_MS ? epoch : 0;
        } catch (DateTimeException invalid) {
            return 0;
        }
    }

    static int adjustHour(int rawHour, String cnPeriod, String amPm) {
        if (cnPeriod != null) {
            return switch (cnPeriod) {
                case "凌晨", "上午", "早上" -> rawHour == 12 ? 0 : rawHour;
                case "中午" -> rawHour >= 1 && rawHour <= 10 ? rawHour + 12 : rawHour;
                case "下午", "傍晚", "晚上" -> rawHour >= 1 && rawHour <= 11 ? rawHour + 12 : rawHour;
                default -> rawHour;
            };
        }
        if ("AM".equalsIgnoreCase(amPm)) return rawHour == 12 ? 0 : rawHour;
        if ("PM".equalsIgnoreCase(amPm)) return rawHour >= 1 && rawHour <= 11 ? rawHour + 12 : rawHour;
        return rawHour;
    }
}
