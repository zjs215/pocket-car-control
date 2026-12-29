package com.otrong.carcontrol.phone;

import java.util.HashMap;
import java.util.Map;

/** Main-thread evidence for the current sessions. A transport submission is not a display receipt. */
final class WearStatusReplies {
    enum Phase { WAITING, REQUESTED, SUBMITTED, FAILED }

    private final Map<WearTransport.Session, Attempt> latest = new HashMap<>();

    Phase phase(WearTransport.Session session) {
        Attempt attempt = latest.get(session);
        return attempt == null ? Phase.WAITING : attempt.phase;
    }

    Attempt begin(WearTransport.Session session, Runnable onChange) {
        Phase last = phase(session);
        // Keep the last outcome visible during routine polls instead of flashing on every request.
        Attempt next = new Attempt(session, onChange, last == Phase.WAITING ? Phase.REQUESTED : last);
        latest.put(session, next);
        if (last == Phase.WAITING) onChange.run();
        return next;
    }

    void forget(WearTransport.Session session) {
        Attempt old = latest.remove(session);
        if (old != null) old.onChange.run();
    }

    void clear() {
        latest.clear();
    }

    final class Attempt {
        private final WearTransport.Session session;
        private final Runnable onChange;
        private Phase phase;
        private boolean failed;

        private Attempt(WearTransport.Session session, Runnable onChange, Phase phase) {
            this.session = session;
            this.onChange = onChange;
            this.phase = phase;
        }

        void submitted() {
            if (!failed) update(Phase.SUBMITTED);
        }

        void failed() {
            failed = true;
            update(Phase.FAILED);
        }

        private void update(Phase next) {
            if (latest.get(session) != this || next == phase) return;
            phase = next;
            onChange.run();
        }
    }
}
