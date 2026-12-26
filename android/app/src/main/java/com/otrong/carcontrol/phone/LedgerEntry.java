package com.otrong.carcontrol.phone;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;

record LedgerEntry(UUID id, LocalDateTime when, Category category, long cents, BigDecimal quantity,
                   BigDecimal odometer, Long discountCents, String note, boolean fullTank, boolean lowFuel,
                   String vehicleId) {
    LedgerEntry(UUID id, LocalDateTime when, Category category, long cents, BigDecimal quantity,
                BigDecimal odometer, Long discountCents, String note, boolean fullTank, boolean lowFuel) {
        this(id, when, category, cents, quantity, odometer, discountCents, note, fullTank, lowFuel, "");
    }
    static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("uuuu/MM/dd HH:mm", Locale.ROOT);
    static final int MAX_NOTE = 500;
    private static final long MAX_CENTS = 99_999_999;

    enum Category {
        CHARGE("充电", 0xFF2CC98D, 0xFF129A66),
        FUEL("加油", 0xFFFFA336, 0xFFE8790C),
        PARKING("停车", 0xFF47B8FF, 0xFF0E82D8),
        WASH("洗车", 0xFF28C9DC, 0xFF0D96AA),
        TOLL("高速过路费", 0xFFF7BE38, 0xFFD48806),
        SERVICE("保养", 0xFF6AD04E, 0xFF3E9A24),
        REPAIR("维修", 0xFFFF7288, 0xFFE03A56),
        INSURANCE("保险", 0xFFB985FF, 0xFF7E42EE),
        INSPECTION("年检", 0xFF818CF8, 0xFF4F46E5),
        OTHER("其他", 0xFF98ACC4, 0xFF5A6D85);

        final String label;
        final int barColor;
        final int dayColor;

        Category(String label, int barColor, int dayColor) {
            this.label = label;
            this.barColor = barColor;
            this.dayColor = dayColor;
        }

        String shortLabel() {
            return this == TOLL ? "高速" : label;
        }

        boolean hasQuantity() {
            return this == CHARGE || this == FUEL;
        }

        String unitLabel() {
            return this == CHARGE ? "kWh" : this == FUEL ? "L" : "";
        }

        String priceUnitLabel() {
            return this == CHARGE ? "度" : this == FUEL ? "L" : "";
        }

        int colorForDay(boolean day) {
            return day ? dayColor : barColor;
        }

        static Category fromLabel(String text) {
            String trimmed = text == null ? "" : text.trim();
            for (Category category : values()) {
                if (category.label.equals(trimmed) || category.name().equalsIgnoreCase(trimmed)) return category;
            }
            return switch (trimmed) {
                case "高速", "过路费", "高速过路", "通行费", "ETC" -> TOLL;
                case "充电记录", "快充", "超充", "电费", "补能" -> CHARGE;
                case "加油记录", "油费" -> FUEL;
                case "停车费" -> PARKING;
                case "洗车费" -> WASH;
                default -> throw new IllegalArgumentException("无法识别分类「" + text + "」");
            };
        }
    }

    LedgerEntry {
        vehicleId = vehicleId == null ? "" : vehicleId.trim();
        if (!vehicleId.isEmpty() && !vehicleId.matches("[A-Za-z0-9_][A-Za-z0-9_-]{0,127}")) {
            throw new IllegalArgumentException("座驾编号无效");
        }
        if (when.getYear() < 1900 || when.getYear() > 9999) throw new IllegalArgumentException("日期超出范围");
        when = when.withNano(0);
        if (cents < 0 || cents > MAX_CENTS) throw new IllegalArgumentException("实付金额超出范围");
        if (discountCents != null && (discountCents < 0 || discountCents > MAX_CENTS)) {
            throw new IllegalArgumentException("优惠金额超出范围");
        }
        if (note.length() > MAX_NOTE || note.indexOf('\0') >= 0) throw new IllegalArgumentException("备注过长或含无效字符");
        if (quantity != null && !category.hasQuantity()) throw new IllegalArgumentException("此分类没有加油量或充电量");
        if ((fullTank || lowFuel) && category != Category.FUEL) throw new IllegalArgumentException("已加满和亮红灯仅用于加油记录");
        quantity = validateDecimal(quantity, "加油量或充电量");
        odometer = validateDecimal(odometer, "仪表里程");
    }

    LedgerEntry withId(UUID newId) {
        return new LedgerEntry(newId, when, category, cents, quantity, odometer, discountCents, note, fullTank, lowFuel, vehicleId);
    }

    static long parseCents(String value, String field) {
        String text = value.trim().replace('￥', '¥');
        if (text.startsWith("¥")) text = text.substring(1).trim();
        if (!text.matches("(?:[0-9]+|[0-9]{1,3}(?:,[0-9]{3})+)(?:\\.[0-9]{1,2})?")) {
            throw new IllegalArgumentException(field + "需填写非负金额，最多两位小数");
        }
        try {
            long cents = new BigDecimal(text.replace(",", "")).movePointRight(2).longValueExact();
            if (cents > MAX_CENTS) throw new ArithmeticException();
            return cents;
        } catch (ArithmeticException error) {
            throw new IllegalArgumentException(field + "超出范围");
        }
    }

    static Long optionalCents(String value, String field) {
        return value.trim().isEmpty() ? null : parseCents(value, field);
    }

    static BigDecimal optionalDecimal(String value, String field) {
        if (value.trim().isEmpty()) return null;
        String text = value.trim();
        if (!text.matches("[0-9]+(?:\\.[0-9]{1,3})?")) {
            throw new IllegalArgumentException(field + "需填写非负数，最多三位小数");
        }
        return validateDecimal(new BigDecimal(text), field);
    }

    private static BigDecimal validateDecimal(BigDecimal value, String field) {
        if (value == null) return null;
        BigDecimal normalized = value.stripTrailingZeros();
        if (normalized.signum() < 0 || normalized.scale() > 3 || normalized.compareTo(BigDecimal.valueOf(9_999_999)) > 0) {
            throw new IllegalArgumentException(field + "超出范围");
        }
        return normalized;
    }

    static String decimal(BigDecimal value) { return value == null ? "" : value.toPlainString(); }

    static String amount(long cents) { return BigDecimal.valueOf(cents, 2).toPlainString(); }
}
