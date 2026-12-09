package com.otrong.carcontrol.phone;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;

record LedgerEntry(UUID id, LocalDateTime when, Category category, long cents, BigDecimal quantity,
                   BigDecimal odometer, Long discountCents, String note, boolean fullTank, boolean lowFuel) {
    static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("uuuu/MM/dd HH:mm", Locale.ROOT);
    static final int MAX_NOTE = 500;
    private static final long MAX_CENTS = 99_999_999;

    enum Category {
        FUEL("加油", 0xffe6b48a), CHARGE("充电", 0xff92c0d8), WASH("洗车", 0xffa3d1e2),
        PARKING("停车", 0xffa5d8c5), SERVICE("保养", 0xffc7db99), REPAIR("维修", 0xffefa99d),
        TOLL("高速过路费", 0xffe6bc7b), INSPECTION("年检", 0xffb9bddf), INSURANCE("保险", 0xffd3bcdf),
        OTHER("其他", 0xffc4d9da);

        final String label;
        final int barColor;

        Category(String label, int barColor) {
            this.label = label;
            this.barColor = barColor;
        }

        boolean hasQuantity() { return this == FUEL || this == CHARGE; }

        static Category fromLabel(String text) {
            for (Category category : values()) {
                if (category.label.equals(text) || category.name().equalsIgnoreCase(text)) return category;
            }
            return switch (text) {
                case "高速", "过路费", "高速过路", "通行费" -> TOLL;
                case "加油记录" -> FUEL;
                case "充电记录" -> CHARGE;
                default -> throw new IllegalArgumentException("无法识别分类「" + text + "」");
            };
        }
    }

    LedgerEntry {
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
        return new LedgerEntry(newId, when, category, cents, quantity, odometer, discountCents, note, fullTank, lowFuel);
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
