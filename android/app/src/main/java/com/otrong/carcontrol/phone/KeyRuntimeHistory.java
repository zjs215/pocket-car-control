package com.otrong.carcontrol.phone;

import android.bluetooth.le.ScanSettings;
import android.os.SystemClock;

import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.IdentityHashMap;

/** Process-local resource intervals. No sampling timer, radio identifiers or persistent storage. */
final class KeyRuntimeHistory {
    enum Mode {
        LOW("省电扫描"), BALANCED("平衡扫描"), FAST("快速扫描"), RANGE("测距连接");
        final String label;
        Mode(String label) { this.label = label; }
    }
    enum Pause {
        CHARGING("充电暂停，拔掉充电线后重新判断"),
        NETWORK("指定网络暂停，离开该网络后重新判断"),
        BLUETOOTH("手机蓝牙关闭，开启后重新判断"),
        SCAN_ERROR("扫描启动失败，等待服务恢复扫描");
        final String hint;
        Pause(String hint) { this.hint = hint; }
    }

    static final KeyRuntimeHistory INSTANCE = new KeyRuntimeHistory();
    private static final long DAY = 86_400_000L;
    private record Interval(Mode mode, long start, long end) {}
    private final ArrayDeque<Interval> history = new ArrayDeque<>();
    private final IdentityHashMap<Object, Mode> tokens = new IdentityHashMap<>();
    private final EnumMap<Mode, Long> starts = new EnumMap<>(Mode.class);
    private long discardedUntil;
    private long pauseAt;
    private Pause pause;

    void scan(Object token, int mode) {
        Mode type = switch (mode) {
            case ScanSettings.SCAN_MODE_LOW_POWER -> Mode.LOW;
            case ScanSettings.SCAN_MODE_BALANCED -> Mode.BALANCED;
            case ScanSettings.SCAN_MODE_LOW_LATENCY -> Mode.FAST;
            default -> null;
        };
        change(token, type, SystemClock.elapsedRealtime());
    }

    void stop(Object token) { change(token, null, SystemClock.elapsedRealtime()); }

    // Count overlapping clients in a given mode once. Keys are opaque tokens, never services or callbacks.
    synchronized void change(Object token, Mode next, long now) {
        Mode before = tokens.get(token);
        if (before == next) return;
        tokens.remove(token);
        if (before != null && !tokens.containsValue(before)) {
            long start = starts.remove(before);
            if (now > start) history.addLast(new Interval(before, start, now));
        }
        if (next != null) {
            tokens.put(token, next);
            starts.putIfAbsent(next, now);
        }
        while (!history.isEmpty() && history.peekFirst().end() <= now - DAY) history.removeFirst();
        if (history.size() > 4096) discardedUntil = history.removeFirst().end();
    }

    synchronized void paused(Pause reason, long now) {
        pause = reason;
        pauseAt = now;
    }

    synchronized long duration(Mode mode, long now) {
        long from = Math.max(now - DAY, discardedUntil);
        long sum = Math.max(0L, now - Math.max(from, starts.getOrDefault(mode, now)));
        for (Interval interval : history) {
            if (interval.mode() == mode) sum += Math.max(0L, Math.min(now, interval.end()) - Math.max(from, interval.start()));
        }
        return sum;
    }

    private static String elapsed(long ms) {
        if (ms < 1000) return ms == 0 ? "0 秒" : "不足 1 秒";
        return ms / 60_000 + " 分 " + ms / 1000 % 60 + " 秒";
    }

    synchronized String describe(String state, long now) {
        var out = new StringBuilder("当前状态 · ").append(state);
        if (pause != null && now - pauseAt <= DAY) {
            out.append("\n最近一次暂停或异常（").append(elapsed(now - pauseAt)).append("前）\n").append(pause.hint);
        }
        out.append("\n\n本次运行 · 近 24 小时全车合计");
        for (Mode mode : Mode.values()) {
            out.append("\n").append(mode.label).append("　").append(elapsed(duration(mode, now)));
            if (starts.containsKey(mode)) out.append(" · 进行中");
        }
        if (discardedUntil > 0 && discardedUntil > now - DAY) out.append("\n早期记录已截断");
        return out.append("\n\n仅统计钥匙扫描请求及测距连接保持时间。不同模式可能重叠，不能直接换算耗电量。进程重启后清空。").toString();
    }
}
