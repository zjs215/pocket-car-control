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
                .put("message", "等待手机解锁 · 请在 60 秒内解锁手机");
        assertTrue(WatchProtocol.isExecuteAck(waitingAck));
        assertEquals(36, WatchProtocol.LOCKED_QUEUE_CANCEL_TOKEN.length());

        JSONObject invalidAck = new JSONObject()
                .put("v", 1)
                .put("id", "exec_02")
                .put("type", "execute_ack")
                .put("status", "bogus_state");
        assertFalse(WatchProtocol.isExecuteAck(invalidAck));
    }
}
