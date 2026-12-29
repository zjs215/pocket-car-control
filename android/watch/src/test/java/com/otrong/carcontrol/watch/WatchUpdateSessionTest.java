package com.otrong.carcontrol.watch;

import org.junit.Test;

import static com.otrong.carcontrol.watch.WatchSelfUpdater.Phase.*;
import static com.otrong.carcontrol.watch.WatchUpdateSession.Decision.*;
import static org.junit.Assert.*;

public final class WatchUpdateSessionTest {
    private final WatchUpdateSession session = new WatchUpdateSession();
    private final WatchSelfUpdater.Offer offered = offer(176, "a", false);
    private final WatchSelfUpdater.Offer cached = offer(176, "a", true);

    private static WatchSelfUpdater.Offer offer(int code, String digest, boolean cached) {
        return new WatchSelfUpdater.Offer("1.1.2", code, "preview", "RC3", 1_200_000L,
                digest.repeat(64), "", "", cached);
    }

    @Test public void onlyMatchingCachedReplyCanTakeOverBeforeDeadline() {
        session.begin("phone");
        String id = session.id();
        assertEquals(IGNORE, session.receive(WAITING_PHONE, offered, offered, "phone", id, true, ""));
        assertEquals(IGNORE, session.receive(WAITING_PHONE, offered, cached, "other", id, true, ""));
        assertEquals(IGNORE, session.receive(WAITING_PHONE, offered, cached, "phone", "stale", true, ""));
        assertEquals(IGNORE, session.receive(WAITING_PHONE, offered, offer(177, "a", true), "phone", id, true, ""));
        assertEquals(IGNORE, session.receive(WAITING_PHONE, offered, offer(176, "b", true), "phone", id, true, ""));
        assertEquals(RELAY, session.receive(WAITING_PHONE, offered, cached, "phone", id, true, ""));
        assertEquals(RELAY, session.receive(WAITING_PHONE, offered, cached, "phone", "", false, ""));
        for (var phase : new WatchSelfUpdater.Phase[]{TRANSFERRING, VERIFYING, COMMITTING, AWAITING_SYSTEM_CONFIRM}) {
            assertEquals(IGNORE, session.receive(phase, offered, cached, "phone", id, true, ""));
            assertEquals(IGNORE, session.receive(phase, offered, cached, "phone", "", true, ""));
        }
    }

    @Test public void pauseRevokesRequestAndOldGenerationEvenAfterReconnect() {
        session.begin("phone");
        String oldRequest = session.id();
        long oldTimer = session.generation();
        session.pause(offered.sha256);
        assertTrue(session.wasPaused(cached.sha256));
        assertNotEquals(oldTimer, session.generation());
        assertEquals(IGNORE, session.receive(AVAILABLE, offered, cached, "phone", oldRequest, true, ""));
        assertEquals(IGNORE, session.receive(AVAILABLE, offered, cached, "phone", "", true, ""));
        assertEquals(IGNORE, session.receive(AVAILABLE, offered, cached, "phone", "", false, ""));
        assertEquals(DISPLAY, session.receive(AVAILABLE, offered, offer(177, "b", true), "phone", "", true, ""));
        session.begin("phone");
        assertNotEquals(oldRequest, session.id());
        assertEquals(IGNORE, session.receive(WAITING_PHONE, offered, cached, "phone", oldRequest, true, ""));
        assertEquals(RELAY, session.receive(WAITING_PHONE, offered, cached, "phone", session.id(), true, ""));
    }

    @Test public void phoneTapOnlyStartsOnceAndPassiveOfferNeverRestartsPause() {
        assertEquals(DISPLAY, session.receive(IDLE, null, offered, "phone", "", false, ""));
        assertEquals(START, session.receive(AVAILABLE, offered, cached, "phone", "", true, "tap1"));
        session.begin("phone");
        session.pause(cached.sha256);
        assertEquals(IGNORE, session.receive(AVAILABLE, cached, cached, "phone", "", true, "tap1"));
        assertEquals(START, session.receive(AVAILABLE, cached, cached, "phone", "", true, "tap2"));
    }

    @Test public void onlyAutomaticModeCanUseWatchInternet() {
        for (var mode : WatchUpdateSession.Mode.values()) {
            assertEquals(mode, WatchUpdateSession.Mode.restore(mode.name()));
            assertEquals(mode == WatchUpdateSession.Mode.AUTO, mode.allowsWatchNetwork());
        }
        assertEquals(WatchUpdateSession.Mode.AUTO, WatchUpdateSession.Mode.restore("old-value"));
        assertEquals(WatchUpdateSession.Mode.AUTO, WatchUpdateSession.Mode.restore(null));
    }
}
