package com.otrong.carcontrol.watch;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

final class ConnectionEventLog {
    static final int LIMIT = 20;

    record Entry(long ts, String event, String id, String type, String detail) {
        boolean important() {
            return switch (event) {
                case "disconnect", "timeout", "send_failed", "drop", "car_img_fail",
                        "update_ok", "update_fail", "update_commit" -> true;
                case "recv" -> "execute".equals(type);
                default -> false;
            };
        }
    }

    private final List<Entry> recent = new ArrayList<>();
    private final List<Entry> important = new ArrayList<>();
    private final Consumer<List<Entry>> save;

    ConnectionEventLog(Consumer<List<Entry>> save) {
        this.save = save;
    }

    void restore(List<Entry> saved) {
        recent.addAll(saved);
        for (Entry entry : saved) {
            if (entry.important()) important.add(entry);
        }
    }

    void append(Entry entry) {
        appendBounded(recent, entry);
        if (entry.important()) {
            appendBounded(important, entry);
            save.accept(List.copyOf(important));
        }
    }

    List<Entry> recent() {
        return List.copyOf(recent);
    }

    private static void appendBounded(List<Entry> log, Entry entry) {
        log.add(entry);
        if (log.size() > LIMIT) log.remove(0);
    }
}
