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

    static String normalizeTimestampWhitespace(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder out = null;
        int len = raw.length();
        for (int i = 0; i < len; i++) {
            char c = raw.charAt(i);
            if (c == '\u200b' || c == '\ufeff') {
                if (out == null) {
                    out = new StringBuilder(len);
                    out.append(raw, 0, i);
                }
                continue;
            }
            char mapped = (c == '\u00a0' || c == '\u2007' || c == '\u202f' || c == '\u3000') ? ' ' : c;
            if (mapped != c && out == null) {
                out = new StringBuilder(len);
                out.append(raw, 0, i);
            }
            if (out != null) {
                out.append(mapped);
            }
        }
        return (out == null ? raw : out.toString()).trim();
    }

    static long parseTimestamp(String updateLabel, long receivedAt, ZoneId zone) {
        return parseTimestamp(updateLabel, receivedAt, zone, FUTURE_CLOCK_SKEW_TOLERANCE_MS);
    }

    static long parseTimestamp(String updateLabel, long receivedAt, ZoneId zone, long futureSkewToleranceMs) {
        if (updateLabel == null) return 0;
        String cleaned = normalizeTimestampWhitespace(updateLabel);
        if (cleaned.isEmpty()) return 0;
        Matcher time = UPDATED.matcher(cleaned);
        return time.find() ? parseTime(time, receivedAt, zone, futureSkewToleranceMs) : 0;
    }

    static VehicleStatus parse(Distance total, Energy electric, Energy fuel, String motion,
                               String updateLabel, long receivedAt, ZoneId zone) {
        return parse(BrandConfig.GALAXY, total, electric, fuel, motion, updateLabel, receivedAt, zone);
    }

    static VehicleStatus parse(Distance total, Energy electric, Energy fuel, String motion,
                               String updateLabel, long receivedAt, ZoneId zone, long futureSkewToleranceMs) {
        return parse(BrandConfig.GALAXY, total, electric, fuel, motion, updateLabel, receivedAt, zone,
                false, futureSkewToleranceMs);
    }

    static boolean isKnownTemplateTimestampLabel(String raw) {
        if (raw == null) return false;
        String trimmed = normalizeTimestampWhitespace(raw);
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
        return parse(config, total, electric, fuel, motion, updateLabel, receivedAt, zone,
                allowBoundNeutralTelemetry, FUTURE_CLOCK_SKEW_TOLERANCE_MS);
    }

    static VehicleStatus parse(BrandConfig config, Distance total, Energy electric, Energy fuel, String motion,
                               String updateLabel, long receivedAt, ZoneId zone,
                               boolean allowBoundNeutralTelemetry, long futureSkewToleranceMs) {
        String label = normalizeTimestampWhitespace(updateLabel);
        long updatedAt = parseTimestamp(label, receivedAt, zone, futureSkewToleranceMs);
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

    private static long parseTime(Matcher time, long now, ZoneId zone, long futureSkewToleranceMs) {
        LocalDateTime current = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone);
        int month = Integer.parseInt(time.group(2));
        int day = Integer.parseInt(time.group(3));
        int hour = adjustHour(Integer.parseInt(time.group(5)), time.group(4), time.group(7));
        int minute = Integer.parseInt(time.group(6));
        long maxAllowedEpoch = now + Math.max(0L, futureSkewToleranceMs);
        if (time.group(1) != null) {
            long explicitEpoch = tryToEpochMilli(Integer.parseInt(time.group(1)), month, day, hour, minute, zone);
            return explicitEpoch > 0 && explicitEpoch <= maxAllowedEpoch ? explicitEpoch : 0;
        }
        int currentYear = current.getYear();
        if (current.getMonthValue() == 12 && month == 1 && day == 1) {
            long nextYearEpoch = tryToEpochMilli(currentYear + 1, month, day, hour, minute, zone);
            if (nextYearEpoch > 0 && nextYearEpoch <= maxAllowedEpoch) {
                return nextYearEpoch;
            }
        }
        LocalDateTime currentYearCandidate = tryLocalDateTime(currentYear, month, day, hour, minute);
        if (currentYearCandidate != null) {
            long epoch = currentYearCandidate.atZone(zone).toInstant().toEpochMilli();
            if (epoch > 0 && epoch <= maxAllowedEpoch) {
                return epoch;
            }
            if (currentYearCandidate.toLocalDate().isAfter(current.toLocalDate())) {
                long prevYearEpoch = tryToEpochMilli(currentYear - 1, month, day, hour, minute, zone);
                return prevYearEpoch > 0 && prevYearEpoch <= maxAllowedEpoch ? prevYearEpoch : 0;
            }
            return 0;
        }
        if (month == 2 && day == 29) {
            long prevLeapEpoch = tryToEpochMilli(currentYear - 1, month, day, hour, minute, zone);
            return prevLeapEpoch > 0 && prevLeapEpoch <= maxAllowedEpoch ? prevLeapEpoch : 0;
        }
        return 0;
    }

    private static LocalDateTime tryLocalDateTime(int year, int month, int day, int hour, int minute) {
        try {
            return LocalDateTime.of(year, month, day, hour, minute);
        } catch (DateTimeException invalid) {
            return null;
        }
    }

    private static long tryToEpochMilli(int year, int month, int day, int hour, int minute, ZoneId zone) {
        LocalDateTime dt = tryLocalDateTime(year, month, day, hour, minute);
        return dt == null ? 0 : dt.atZone(zone).toInstant().toEpochMilli();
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
