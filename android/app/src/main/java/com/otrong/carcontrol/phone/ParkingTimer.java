package com.otrong.carcontrol.phone;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Saved reminders keep their deadline. A newly selected duration starts when the user saves. */
record ParkingTimer(long at, int minutes) {
    static final ParkingTimer OFF = new ParkingTimer(0, 0);
    static final int MAX_MINUTES = 24 * 60;
    private static final long MINUTE = 60_000L;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT);

    ParkingTimer {
        if (at < 0 || minutes < 0 || minutes > MAX_MINUTES || (at != 0 && minutes != 0)) {
            throw new IllegalArgumentException("请输入 1 至 1440 之间的整数分钟数");
        }
    }

    static ParkingTimer saved(ParkingCard card) {
        return card != null && card.hasReminder() ? new ParkingTimer(card.remindAt(), 0) : OFF;
    }

    static ParkingTimer custom(String raw) {
        String digits = raw == null ? "" : raw.trim();
        int count = digits.matches("[0-9]{1,4}") ? Integer.parseInt(digits) : 0;
        if (count == 0) {
            throw new IllegalArgumentException("请输入 1 至 1440 之间的整数分钟数");
        }
        return new ParkingTimer(0, count);
    }

    long deadline(long now) {
        return minutes > 0 ? now + minutes * MINUTE : at > now ? at : 0;
    }

    String clock(long now, ZoneId zone) {
        long deadline = deadline(now);
        if (deadline == 0) return "";
        var today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        var due = Instant.ofEpochMilli(deadline).atZone(zone);
        if (due.toLocalDate().equals(today)) return TIME.format(due);
        if (due.toLocalDate().equals(today.plusDays(1))) return "明天 " + TIME.format(due);
        return DATE_TIME.format(due);
    }

    static String countdown(long at, long now) {
        if (at <= now) return "已到提醒时间";
        return "距提醒 " + ((at - now - 1) / MINUTE + 1) + " 分钟";
    }

    static long nextChange(long at, long now) {
        return at > now ? (at - now - 1) % MINUTE + 1 : 0;
    }

    record Choice(String label, ParkingTimer timer) {}
    record Choices(List<Choice> rows, int checked) {
        String[] labels() {
            return rows.stream().map(Choice::label).toArray(String[]::new);
        }
    }

    Choices choices(ParkingCard original, long now, ZoneId zone) {
        var rows = new ArrayList<Choice>();
        ParkingTimer previous = saved(original);
        if (previous.at > now) {
            rows.add(new Choice("保留原提醒 · " + previous.clock(now, zone), previous));
            ParkingTimer later = new ParkingTimer(previous.at + 15 * MINUTE, 0);
            rows.add(new Choice("延后 15 分钟 · " + later.clock(now, zone), later));
        } else if (at > now) {
            rows.add(new Choice("保留已选时间 · " + clock(now, zone), this));
        }
        rows.add(new Choice("不提醒", OFF));
        rows.add(new Choice("30 分钟后", new ParkingTimer(0, 30)));
        rows.add(new Choice("1 小时后", new ParkingTimer(0, 60)));
        rows.add(new Choice("2 小时后", new ParkingTimer(0, 120)));
        ParkingTimer selected = deadline(now) == 0 ? OFF : this;
        int checked = 0;
        while (checked < rows.size() && !selected.equals(rows.get(checked).timer())) checked++;
        String custom = checked == rows.size() ? "自定义 · " + minutes + " 分钟" : "自定义分钟数";
        rows.add(new Choice(custom, null));
        return new Choices(List.copyOf(rows), checked);
    }
}
