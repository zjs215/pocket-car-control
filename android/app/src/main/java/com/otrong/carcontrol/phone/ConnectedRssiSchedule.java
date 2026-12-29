package com.otrong.carcontrol.phone;

import static com.otrong.carcontrol.phone.GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS;
import static com.otrong.carcontrol.phone.KeyRuntimeHistory.FastReason;

/** Elapsed-time clock for a single bound GATT connection. Never queues a second pending read. */
final class ConnectedRssiSchedule {
    static final long APPROACH_INTERVAL_MS = NORMAL_CONNECTED_RSSI_INTERVAL_MS / 2;
    private static final long APPROACH_WINDOW_MS = 3_000L;
    private long lastReadAt = -1L;
    private long approachUntil = -1L;
    private long interval = NORMAL_CONNECTED_RSSI_INTERVAL_MS;
    private FastReason reason = FastReason.CONNECTION;
    private boolean priorityRead;

    long interval() { return interval; }
    FastReason reason() { return reason; }

    void reset() {
        lastReadAt = approachUntil = -1L;
        priorityRead = false;
        if (interval == APPROACH_INTERVAL_MS) interval = NORMAL_CONNECTED_RSSI_INTERVAL_MS;
        if (reason == FastReason.LOCKED_RETURN) reason = FastReason.CONNECTION;
    }

    // A real trend can start while the priority sampler is already at 500 ms.
    // Re-evaluate once, just as when coming from a slower interval. Repeated
    // strong samples cannot renew this window.
    boolean beginApproach(long now) {
        if (interval > NORMAL_CONNECTED_RSSI_INTERVAL_MS) return true;
        if (!priorityRead || interval != NORMAL_CONNECTED_RSSI_INTERVAL_MS || reason != FastReason.LOCKED_RETURN
                || lastReadAt < 0 || now < lastReadAt || now - lastReadAt >= APPROACH_WINDOW_MS) return false;
        approachUntil = lastReadAt + APPROACH_WINDOW_MS;
        return true;
    }

    boolean configure(long requested, FastReason nextReason, long now) {
        long next = Math.max(NORMAL_CONNECTED_RSSI_INTERVAL_MS, Math.min(5_000L, requested));
        if (approachUntil >= 0 && (next != NORMAL_CONNECTED_RSSI_INTERVAL_MS
                || (nextReason != FastReason.MOTION && nextReason != FastReason.LOCKED_RETURN)
                || lastReadAt >= approachUntil || now >= approachUntil + APPROACH_INTERVAL_MS)) {
            approachUntil = -1L;
        } else if (approachUntil >= 0) {
            next = APPROACH_INTERVAL_MS;
        }
        if (interval == next && reason == nextReason) return false;
        interval = next;
        reason = nextReason;
        return true;
    }

    boolean startReadIfDue(long now) {
        if (lastReadAt >= 0 && now - lastReadAt < interval) return false;
        lastReadAt = now;
        priorityRead = reason == FastReason.LOCKED_RETURN || interval == APPROACH_INTERVAL_MS;
        return true;
    }

    long nextDelay(long now, long delay) {
        if (interval == APPROACH_INTERVAL_MS) return Math.min(delay, interval);
        // When backing off, this tick may already be part-way through the
        // new interval. Sleeping a full interval here skips the next deadline.
        long remaining = lastReadAt + interval - now;
        return priorityRead && remaining > 0 ? Math.min(delay, remaining) : delay;
    }
}
