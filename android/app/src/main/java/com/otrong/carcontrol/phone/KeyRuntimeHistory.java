package com.otrong.carcontrol.phone;

import android.bluetooth.le.ScanSettings;
import android.os.SystemClock;

import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.IdentityHashMap;

/** Process-local resource intervals. No sampling timer, radio identifiers or persistent storage. */
final class KeyRuntimeHistory {
    enum Mode {
        LOW("省电扫描"), BALANCED("平衡扫描"), FAST("快速扫描"), RANGE("测距连接"),
        RSSI_BURST("250 毫秒靠近确认"), RSSI_FAST("500 毫秒测距"), RSSI_GUARDED("1 秒返车保护"),
        RSSI_IDLE("2 秒测距"), WAKE("测距唤醒锁");
        final String label;
        Mode(String label) { this.label = label; }
    }
    enum FastReason {
        SCREEN("亮屏中，息屏满 60 秒后可降频"),
        RECENT_SCREEN("刚息屏，满 60 秒后可降频"),
        CONNECTION("新连接保护，连接满 15 秒后可降频"),
        MOTION("靠近、离开或重连复核，趋势和确认结束后可降频"),
        LOCKED_RETURN("锁屏靠近优先，正在跟踪返车或解锁后的首次离车信号"),
        PENDING("等待动作或回读，处理结束后可降频"),
        RECOVERY("车机音频断开，恢复测距保护结束后可降频"),
        VERIFY("等待连接确认，稳定后可降频");
        final String hint;
        FastReason(String hint) { this.hint = hint; }
    }

    static FastReason fastReason(boolean recovering, boolean pending, boolean motion, boolean screenOn,
                                 long screenOffSince, long connectedSince, long now) {
        if (recovering) return FastReason.RECOVERY;
        if (pending) return FastReason.PENDING;
        if (motion) return FastReason.MOTION;
        if (screenOn) return FastReason.SCREEN;
        if (screenOffSince <= 0 || now - screenOffSince < GalaxyKeyPowerSavePolicy.DRIVING_NEAR_DWELL_MS) {
            return FastReason.RECENT_SCREEN;
        }
        if (connectedSince > 0 && now - connectedSince < GalaxyKeyPowerSavePolicy.FRESH_KEY_CONNECTION_RANGING_MS) {
            return FastReason.CONNECTION;
        }
        return FastReason.VERIFY;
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
    private final IdentityHashMap<Object, FastReason> fastReasons = new IdentityHashMap<>();
    private final IdentityHashMap<Object, Long> wakeUntil = new IdentityHashMap<>();
    private final Object wakeGroup = new Object();
    private final ArrayDeque<Minute> counts = new ArrayDeque<>();
    private static final class Minute {
        final long minute;
        int locations;
        int queries;
        int prewarms;
        Minute(long minute) { this.minute = minute; }
    }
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

    synchronized void ranging(Object token, long interval, FastReason reason, long now) {
        Mode mode = interval == ConnectedRssiSchedule.APPROACH_INTERVAL_MS ? Mode.RSSI_BURST
                : interval == GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS ? Mode.RSSI_FAST
                : interval == GalaxyKeyPowerSavePolicy.GUARDED_CONNECTED_RSSI_INTERVAL_MS ? Mode.RSSI_GUARDED
                : interval == GalaxyKeyPowerSavePolicy.DRIVING_CONNECTED_RSSI_INTERVAL_MS ? Mode.RSSI_IDLE : null;
        if (mode == Mode.RSSI_FAST) fastReasons.put(token, reason);
        else fastReasons.remove(token);
        change(token, mode, now);
    }

    // Timed wake locks may expire without a callback. Close the union at the actual
    // deadline on the next event or read, never charge a sleep gap to the key.
    private void expireWake(long now) {
        if (wakeUntil.isEmpty()) return;
        long last = 0L;
        var iterator = wakeUntil.values().iterator();
        while (iterator.hasNext()) {
            long until = iterator.next();
            if (until <= now) {
                last = Math.max(last, until);
                iterator.remove();
            }
        }
        if (wakeUntil.isEmpty()) change(wakeGroup, null, last);
    }

    synchronized void wake(Object token, long now, long timeoutMs) {
        expireWake(now);
        if (timeoutMs > 0L) {
            wakeUntil.put(token, now + timeoutMs);
            change(wakeGroup, Mode.WAKE, now);
        } else if (wakeUntil.remove(token) != null && wakeUntil.isEmpty()) {
            change(wakeGroup, null, now);
        }
    }

    private void pruneCounts(long minute) {
        while (!counts.isEmpty() && counts.peekFirst().minute <= minute - 1440L) counts.removeFirst();
    }

    private Minute bucket(long now) {
        long minute = now / 60_000L;
        pruneCounts(minute);
        if (counts.isEmpty() || counts.peekLast().minute < minute) counts.addLast(new Minute(minute));
        return counts.peekLast();
    }

    synchronized void locationRequested(long now) { bucket(now).locations++; }
    synchronized void statusRequested(long now) { bucket(now).queries++; }
    synchronized void prewarmRequested(long now) { bucket(now).prewarms++; }

    synchronized void paused(Pause reason, long now) {
        pause = reason;
        pauseAt = now;
    }

    synchronized long duration(Mode mode, long now) {
        if (mode == Mode.WAKE) expireWake(now);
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
        if (starts.containsKey(Mode.RSSI_BURST)) {
            out.append("\n锁屏靠近确认中，短时使用 250 毫秒测距");
        } else if (!fastReasons.isEmpty()) {
            out.append("\n500 毫秒快测已持续 ").append(elapsed(now - starts.get(Mode.RSSI_FAST)));
            for (FastReason reason : FastReason.values()) {
                if (fastReasons.containsValue(reason)) out.append("\n").append(reason.hint);
            }
            out.append("\n息屏稳定后可转为 1 秒返车保护或 2 秒测距档");
        } else if (starts.containsKey(Mode.RSSI_GUARDED)) {
            out.append("\n当前为 1 秒返车保护，靠近时加速，弱信号依据失效后可转为 2 秒档");
        } else if (starts.containsKey(Mode.RSSI_IDLE)) {
            out.append("\n当前为 2 秒测距档");
        }
        out.append("\n\n本次运行 · 近 24 小时全车合计");
        for (Mode mode : Mode.values()) {
            out.append("\n").append(mode.label).append("　").append(elapsed(duration(mode, now)));
            if (starts.containsKey(mode)) out.append(" · 进行中");
        }
        if (discardedUntil > 0 && discardedUntil > now - DAY) out.append("\n早期记录已截断");
        pruneCounts(now / 60_000L);
        int locations = 0, queries = 0, prewarms = 0;
        for (Minute count : counts) {
            locations += count.locations;
            queries += count.queries;
            prewarms += count.prewarms;
        }
        return out.append("\n钥匙定位请求　").append(locations).append(" 次")
                .append("\n穿戴车况查询　").append(queries).append(" 次")
                .append("\n靠近网络预热　").append(prewarms).append(" 次（瞬时路由租约，零额外蓝牙扫描）")
                .append("\n\n按连接采样档位和持锁请求计时，次数按分钟汇总。各项可能重叠，不能换算电量。进程重启后清空。")
                .toString();
    }
}
