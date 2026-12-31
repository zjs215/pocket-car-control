package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static com.otrong.carcontrol.phone.ModuleRegistry.Wear.*;
import static com.otrong.carcontrol.phone.WearStatusReplies.Phase.*;
import static org.junit.Assert.*;

public final class WearStatusRepliesTest {
    private final WearSessionRegistry registry = new WearSessionRegistry();
    private final WearStatusReplies replies = registry.statusReplies;
    private final WearTransport.Session band = new WearTransport.Session(VELA, "band", 1);
    private final AtomicInteger changes = new AtomicInteger();

    @Test public void submissionIsNotAnAckAndAnAsyncFailureOverridesIt() {
        assertEquals(WAITING, replies.phase(band));
        var attempt = replies.begin(band, changes::incrementAndGet);
        assertEquals(REQUESTED, replies.phase(band));
        attempt.submitted();
        assertEquals(SUBMITTED, replies.phase(band));
        attempt.failed();
        assertEquals(FAILED, replies.phase(band));
        attempt.submitted();
        assertEquals(FAILED, replies.phase(band));
    }

    @Test public void staleCallbacksDoNotChangeNewerRepliesOrRefreshAnUnchangedScreen() {
        var old = replies.begin(band, changes::incrementAndGet);
        old.submitted();
        int first = changes.get();
        assertTrue(first > 0);
        var next = replies.begin(band, changes::incrementAndGet);
        next.submitted();
        old.failed();
        assertEquals(SUBMITTED, replies.phase(band));
        assertEquals(first, changes.get());
        next.failed();
        assertEquals(first + 1, changes.get());
        replies.begin(band, changes::incrementAndGet).submitted();
        assertEquals(SUBMITTED, replies.phase(band));
    }

    @Test public void freshHelloDisconnectAndStopDiscardEvidenceForEveryChannel() {
        for (var channel : new ModuleRegistry.Wear[]{VELA, SPP, BLUEOS_BLE, ZEPP_LOOPBACK}) {
            var watch = new WearTransport.Session(channel, "watch", 7);
            var old = replies.begin(watch, changes::incrementAndGet);
            old.submitted();
            assertEquals(WAITING, replies.phase(band));
            int visibleChanges = changes.get();
            registry.recordHello(watch, "1.0.0", false, 100L);
            assertTrue("A new hello must clear the previous outcome on screen", changes.get() > visibleChanges);
            old.failed();
            assertEquals(WAITING, replies.phase(watch));
            var pending = replies.begin(watch, changes::incrementAndGet);
            registry.onDisconnected(watch);
            pending.submitted();
            assertEquals(WAITING, replies.phase(watch));
            replies.begin(watch, changes::incrementAndGet).submitted();
            registry.clear();
            assertEquals(WAITING, replies.phase(watch));
        }
    }

    @Test public void velaAfterIdleCannotReuseTheOldReplyEvenWhenNodeAndSessionAreReused() {
        registry.recordInboundActivity(band, 100L);
        var old = replies.begin(band, changes::incrementAndGet);
        old.submitted();
        registry.recordInboundActivity(band, 45_100L);
        assertEquals(SUBMITTED, replies.phase(band));
        registry.recordInboundActivity(band, 90_101L);
        old.failed();
        assertEquals(WAITING, replies.phase(band));
    }

    @Test public void sendingAnErrorEnvelopeIsNeverCountedAsSubmittingVehicleStatus() throws Exception {
        for (String reason : new String[]{"too_large", "internal"}) {
            var attempt = replies.begin(band, changes::incrementAndGet);
            String encoded = BandMessage.encodeReply("q", () -> {
                if ("internal".equals(reason)) throw new IllegalArgumentException();
                return new JSONObject().put("huge", "a".repeat(65536));
            }, error -> {}, attempt::failed).text();
            assertEquals(reason, new JSONObject(encoded).getString("error"));
            attempt.submitted();
            assertEquals(FAILED, replies.phase(band));
        }
        var good = replies.begin(band, changes::incrementAndGet);
        String encoded = BandMessage.encodeReply("ok", () -> new JSONObject().put("vehicle", new JSONObject()),
                error -> fail(), good::failed).text();
        assertTrue(new JSONObject(encoded).has("vehicle"));
        good.submitted();
        assertEquals(SUBMITTED, replies.phase(band));
    }
}
