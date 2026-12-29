package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.*;

public final class KeyJourneyHistoryTest {
    @Test public void separatesProposalDispatchAndMatchingOfficialReadback() {
        var history = new KeyJourneyHistory();
        var session = history.begin("private-a");
        history.begin("private-b");
        session.link(true);
        session.signal(GalaxyProximityPolicy.Band.NEAR);
        session.proposed(ControlDirection.UNLOCK);
        assertTrue(history.describe("private-a").contains("申请解锁"));
        assertFalse(history.describe("private-a").contains("派发，等待"));
        history.sent("private-a", ControlDirection.UNLOCK, 100);
        history.confirmed("private-b", ControlDirection.UNLOCK, 100);
        history.confirmed("private-a", ControlDirection.LOCK, 100);
        history.confirmed("private-a", ControlDirection.UNLOCK, 99);
        assertFalse(history.describe("private-a").contains("回读已解锁"));
        assertFalse(history.describe("private-b").contains("申请解锁"));
        history.confirmed("private-a", ControlDirection.UNLOCK, 100);
        assertTrue(history.describe("private-a").contains("官方卡片回读已解锁"));
        assertFalse(history.describe("private-a").contains("private-a"));
        history.begin("private-a");
        history.confirmed("private-a", ControlDirection.UNLOCK, 100);
        assertFalse(history.describe("private-a").contains("回读已解锁"));
    }

    @Test public void boundedAndDeduplicatedWithoutLoggingUntrustedData() {
        var history = new KeyJourneyHistory();
        var session = history.begin("a");
        session.environment(ProximityMonitorRuntime.GateOutcome.PAUSED_NETWORK, false, false);
        assertTrue(history.describe("a").startsWith("网络规则暂停"));
        session.environment(ProximityMonitorRuntime.GateOutcome.ACTIVE, false, true);
        assertTrue(history.describe("a").startsWith("洗车暂停"));
        session.environment(ProximityMonitorRuntime.GateOutcome.ACTIVE, false, false);
        for (int i = 0; i < 100; i++) session.signal(GalaxyProximityPolicy.Band.MIDDLE);
        assertTrue(history.describe("a").contains("开始监测"));
        for (int i = 0; i < 60; i++) session.link((i % 2) == 0);
        session.dispatchResult(ControlDirection.UNLOCK, "sensitive");
        String result = history.describe("a");
        assertFalse(result.contains("sensitive"));
        assertFalse(result.contains("开始监测"));
        assertEquals(24, result.lines().filter(line -> line.matches("[0-9:]{8}  .*")).count());
        for (int i = 0; i < 8; i++) history.begin("other" + i);
        assertTrue(history.describe("a").contains("还没有"));
    }
}
