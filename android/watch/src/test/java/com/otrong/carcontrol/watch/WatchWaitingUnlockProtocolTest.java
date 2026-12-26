package com.otrong.carcontrol.watch;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public final class WatchWaitingUnlockProtocolTest {
    @Test public void acceptsWaitingUnlockExecuteAckAlongsideExistingStatuses() throws JSONException {
        JSONObject waitingAck = new JSONObject()
                .put("v", 1)
                .put("id", "exec_01")
                .put("type", "execute_ack")
                .put("status", WatchProtocol.WAITING_UNLOCK_FEATURE)
                .put("remainingMs", 20_000L)
                .put("queueId", 42L)
                .put("message", "等待手机解锁 · 请在 20 秒内解锁手机");
        assertTrue(WatchProtocol.isExecuteAck(waitingAck));
        assertEquals(36, WatchProtocol.LOCKED_QUEUE_CANCEL_TOKEN.length());

        JSONObject invalidAck = new JSONObject()
                .put("v", 1)
                .put("id", "exec_02")
                .put("type", "execute_ack")
                .put("status", "bogus_state");
        assertFalse(WatchProtocol.isExecuteAck(invalidAck));
    }

    @Test public void cancelRequestAndCancelAckFormattingFollowThreeStateContract() throws JSONException {
        JSONObject legacyReq = WatchProtocol.buildCancelRequest(
                "c_01", WatchProtocol.LOCKED_QUEUE_CANCEL_TOKEN, false, "0.9.8");
        assertEquals("cancel", legacyReq.optString("type"));
        assertFalse(legacyReq.has("ack"));

        JSONObject ackReq = WatchProtocol.buildCancelRequest(
                "c_02", WatchProtocol.LOCKED_QUEUE_CANCEL_TOKEN, true, "0.9.8");
        assertEquals("cancel", ackReq.optString("type"));
        assertTrue(ackReq.optBoolean("ack"));

        JSONObject cancelAck = new JSONObject()
                .put("v", 1)
                .put("id", "c_02")
                .put("type", "cancel_ack")
                .put("status", "cancelled");
        assertTrue(WatchProtocol.isCancelAck(cancelAck));
        assertFalse(WatchProtocol.isCancelAck(new JSONObject().put("v", 2).put("type", "cancel_ack")));
        assertFalse(WatchProtocol.isCancelAck(new JSONObject().put("v", 1).put("type", "reply")));

        assertEquals("已取消锁屏待续发车控", WatchProtocol.formatCancelAckToast("cancelled", ""));
        assertEquals("已取消锁屏待续发", WatchProtocol.formatCancelAckToast("cancelled", "已取消锁屏待续发"));
        assertEquals("指令已转交官方 App，无法撤回", WatchProtocol.formatCancelAckToast("already_dispatched", null));
        assertEquals("锁屏待续发已过期或已结束", WatchProtocol.formatCancelAckToast("expired", "  "));
    }

    @Test public void normalizeWaitingUnlockTtlHonorsPhoneTieredRemainingMs() {
        assertEquals(60_000L, WatchProtocol.normalizeWaitingUnlockTtlMs(0L));
        assertEquals(60_000L, WatchProtocol.normalizeWaitingUnlockTtlMs(-500L));
        assertEquals(20_000L, WatchProtocol.normalizeWaitingUnlockTtlMs(20_000L));
        assertEquals(30_000L, WatchProtocol.normalizeWaitingUnlockTtlMs(30_000L));
        assertEquals(1_000L, WatchProtocol.normalizeWaitingUnlockTtlMs(250L));
        assertEquals(120_000L, WatchProtocol.normalizeWaitingUnlockTtlMs(180_000L));
    }
}
