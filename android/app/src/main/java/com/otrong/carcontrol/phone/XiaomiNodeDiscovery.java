package com.otrong.carcontrol.phone;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Last XMS observation for this binding, independent of Android Bluetooth and other transports. */
final class XiaomiNodeDiscovery {
    enum Result {
        INACTIVE, NO_SERVICE, WAITING_BIND, BIND_TIMEOUT, WAITING_REPLY,
        QUERY_TIMEOUT, QUERY_FAILED, INVALID_REPLY, EMPTY, VISIBLE
    }

    private Result result = Result.INACTIVE;
    private int emptyStreak;
    private long firstEmptyMs;
    private long lastEmptyMs;
    private int visible;

    // Two taps separated by a timeout can target the same node on the same SDK binding.
    record PermissionRequest(String node, int generation) {
        boolean isCurrent(PermissionRequest pending, int currentGeneration, Set<String> connected) {
            return this == pending && generation == currentGeneration && connected.contains(node);
        }
    }

    /** Read-only checks share the normal node poll cadence. No extra wakeups or permission prompts. */
    static final class Checks {
        record Ticket(String node, long expiresAtMs) {}
        private final Map<String, Ticket> pending = new HashMap<>();

        boolean expired(String id, long nowMs) {
            Ticket current = pending.get(id);
            return current != null && nowMs >= current.expiresAtMs();
        }

        Ticket begin(String id, long nowMs, long timeoutMs) {
            if (pending.containsKey(id) && !expired(id, nowMs)) return null;
            Ticket ticket = new Ticket(id, nowMs + timeoutMs);
            pending.put(id, ticket);
            return ticket;
        }

        boolean finish(Ticket ticket) {
            // Compare identity even if a reconnect reused the same node and elapsed millisecond.
            if (pending.get(ticket.node()) != ticket) return false;
            pending.remove(ticket.node());
            return true;
        }

        void cancel(String id) { pending.remove(id); }
        void retainAll(Set<String> nodes) { pending.keySet().retainAll(nodes); }
        void clear() { pending.clear(); }
    }

    Result result() { return result; }

    void reset(Result state) {
        result = state;
        visible = 0;
        emptyStreak = 0;
    }

    void beginQuery() {
        // Keep a completed observation while the next routine poll is in flight.
        if (result == Result.WAITING_BIND || result == Result.BIND_TIMEOUT || result == Result.INACTIVE) {
            reset(Result.WAITING_REPLY);
        }
    }

    void recordReply(int returnedCount, int validCount, long nowMs) {
        if (validCount > 0) {
            reset(Result.VISIBLE);
            visible = validCount;
        } else if (returnedCount != 0) {
            // A null list or entries with no usable node ID cannot establish an empty result.
            reset(Result.INVALID_REPLY);
        } else {
            if (emptyStreak == 0) firstEmptyMs = nowMs;
            lastEmptyMs = nowMs;
            emptyStreak++;
            result = Result.EMPTY;
            visible = 0;
        }
    }

    String summary() {
        return switch (result) {
            case EMPTY -> "XMS=EMPTY(连续" + emptyStreak + "次，跨度"
                    + Math.max(0L, lastEmptyMs - firstEmptyMs) / 1000L + "秒)";
            case VISIBLE -> "XMS=VISIBLE(" + visible + ")";
            default -> "XMS=" + result;
        };
    }
}
