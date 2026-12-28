package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.Set;

import static org.junit.Assert.*;

public final class XiaomiNodeDiscoveryTest {
    @Test public void countsOnlyConsecutiveCompletedEmptyPollsWithinOneBinding() {
        XiaomiNodeDiscovery state = new XiaomiNodeDiscovery();
        state.reset(XiaomiNodeDiscovery.Result.WAITING_BIND);
        state.beginQuery();
        assertEquals(XiaomiNodeDiscovery.Result.WAITING_REPLY, state.result());
        state.recordReply(0, 0, 0);
        state.beginQuery();
        assertEquals("XMS=EMPTY(连续1次，跨度0秒)", state.summary());
        state.recordReply(0, 0, 5_020);
        state.recordReply(0, 0, 10_086);
        assertEquals("XMS=EMPTY(连续3次，跨度10秒)", state.summary());
        state.reset(XiaomiNodeDiscovery.Result.QUERY_TIMEOUT);
        assertEquals("XMS=QUERY_TIMEOUT", state.summary());
        state.recordReply(0, 0, 30_000);
        assertEquals("XMS=EMPTY(连续1次，跨度0秒)", state.summary());
        state.recordReply(3, 1, 40_000);
        assertEquals("XMS=VISIBLE(1)", state.summary());
        state.reset(XiaomiNodeDiscovery.Result.INACTIVE);
        assertEquals("XMS=INACTIVE", state.summary());
        state.reset(XiaomiNodeDiscovery.Result.WAITING_BIND);
        state.recordReply(0, 0, 60_000);
        assertEquals("XMS=EMPTY(连续1次，跨度0秒)", state.summary());
    }

    @Test public void nullAndMalformedRepliesDoNotCountAsEmpty() {
        XiaomiNodeDiscovery state = new XiaomiNodeDiscovery();
        for (int count : new int[]{-1, 1, 4}) {
            state.recordReply(0, 0, 1);
            state.recordReply(count, 0, 2);
            assertEquals(XiaomiNodeDiscovery.Result.INVALID_REPLY, state.result());
            state.recordReply(0, 0, 3);
            assertEquals("XMS=EMPTY(连续1次，跨度0秒)", state.summary());
        }
    }

    @Test public void manualAuthorizationSupersedesOldPollAndEarlierPromptForTheSameNode() {
        var checks = new XiaomiNodeDiscovery.Checks();
        var poll = checks.begin("watch", 0, 10_000);
        var other = checks.begin("other", 0, 10_000);
        checks.cancel("watch");
        assertFalse(checks.finish(poll));
        assertTrue(checks.finish(other));

        var nodes = Set.of("watch");
        var first = new XiaomiNodeDiscovery.PermissionRequest("watch", 4);
        var retry = new XiaomiNodeDiscovery.PermissionRequest("watch", 4);
        assertFalse(first.isCurrent(null, 4, nodes));
        assertFalse(first.isCurrent(retry, 4, nodes));
        assertFalse(retry.isCurrent(retry, 5, nodes));
        assertFalse(retry.isCurrent(retry, 4, Set.of("other")));
        assertTrue(retry.isCurrent(retry, 4, nodes));
    }

    @Test public void checksExpireOnNextPollAndIgnoreOldCallbacksEvenWhenNodeReturns() {
        var checks = new XiaomiNodeDiscovery.Checks();
        var first = checks.begin("watch", 0, 10_000);
        assertNull(checks.begin("watch", 9_999, 10_000));
        var retry = checks.begin("watch", 10_000, 10_000);
        assertNotNull(retry);
        assertFalse(checks.finish(first));
        checks.retainAll(Set.of());
        var reappeared = checks.begin("watch", 10_000, 10_000);
        assertFalse(checks.finish(retry));
        assertTrue(checks.finish(reappeared));
        assertFalse(checks.finish(reappeared));
        var other = checks.begin("other", 15_000, 10_000);
        checks.clear();
        assertFalse(checks.finish(other));
    }
}
