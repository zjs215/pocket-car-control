package com.otrong.carcontrol.phone;

import org.junit.Test;
import static com.otrong.carcontrol.phone.KeyRuntimeHistory.Mode.*;
import static org.junit.Assert.*;

public class KeyRuntimeHistoryTest {
    @Test public void approachBurstIsSeparateFromNormalRangingAndStopsWithTheConnection() {
        var h = new KeyRuntimeHistory();
        var token = new Object();
        h.ranging(token, 250, KeyRuntimeHistory.FastReason.MOTION, 1_000L);
        assertTrue(h.describe("连接", 2_000L).contains("250 毫秒"));
        h.ranging(token, 500, KeyRuntimeHistory.FastReason.LOCKED_RETURN, 4_000L);
        h.ranging(token, 0, null, 4_500L);
        assertEquals(3_000L, h.duration(RSSI_BURST, 5_000L));
        assertEquals(500L, h.duration(RSSI_FAST, 5_000L));
        assertFalse(h.describe("停止", 5_000L).contains("靠近确认中"));
    }

    @Test public void mergesOverlappingRequestsAndSeparatesModes() {
        var history = new KeyRuntimeHistory();
        Object a = new Object(), b = new Object();
        history.change(a, FAST, 10);
        history.change(b, FAST, 20);
        history.change(a, BALANCED, 30);
        history.change(a, BALANCED, 35);
        history.change(b, null, 40);
        history.change(b, null, 41);
        assertEquals(30, history.duration(FAST, 50));
        assertEquals(20, history.duration(BALANCED, 50));
        assertEquals(0, history.duration(LOW, 50));
    }

    @Test public void clipsOpenAndFinishedIntervalsAndExpiresPauses() {
        var history = new KeyRuntimeHistory();
        var a = new Object();
        var b = new Object();
        history.change(a, RANGE, 0);
        history.change(b, LOW, 10);
        history.change(b, null, 100);
        history.paused(KeyRuntimeHistory.Pause.NETWORK, 10);
        assertTrue(history.describe("暂停", 100).contains("离开该网络"));
        assertEquals(86_400_000, history.duration(RANGE, 86_400_050));
        assertEquals(50, history.duration(LOW, 86_400_050));
        assertFalse(history.describe("测距", 86_400_050).contains("离开该网络"));
        history.change(a, null, 86_400_051);
        assertFalse(history.describe("停止", 86_400_052).contains("进行中"));
    }

    @Test public void fastReasonChangesDoNotRestartClockAndCloseStopsBothModes() {
        var h = new KeyRuntimeHistory();
        var token = new Object();
        h.ranging(token, 500, KeyRuntimeHistory.FastReason.CONNECTION, 1_000L);
        h.ranging(token, 500, KeyRuntimeHistory.FastReason.MOTION, 3_000L);
        String text = h.describe("连接", 6_000L);
        assertTrue(text.contains("快测已持续 0 分 5 秒"));
        assertTrue(text.contains("离开或重连复核"));
        assertFalse(text.contains("新连接保护"));
        h.ranging(token, 1_000, KeyRuntimeHistory.FastReason.VERIFY, 7_000L);
        assertTrue(h.describe("连接", 8_000L).contains("当前为 1 秒返车保护"));
        h.ranging(token, 2_000, KeyRuntimeHistory.FastReason.VERIFY, 9_000L);
        assertTrue(h.describe("连接", 12_000L).contains("当前为 2 秒测距档"));
        h.ranging(token, 0, null, 13_000L);
        assertEquals(6_000L, h.duration(RSSI_FAST, 40_000L));
        assertEquals(2_000L, h.duration(RSSI_GUARDED, 40_000L));
        assertEquals(4_000L, h.duration(RSSI_IDLE, 40_000L));
        assertFalse(h.describe("暂停", 40_000L).contains("进行中"));
    }

    @Test public void wakeRenewalOverlapReleaseAndTimeoutExcludeSleepingGaps() {
        var h = new KeyRuntimeHistory();
        var a = new Object();
        var b = new Object();
        h.wake(a, 1_000, 20_000);
        h.wake(a, 9_000, 20_000);
        h.wake(b, 11_000, 20_000);
        h.wake(a, 15_000, 0);
        assertEquals(14_000, h.duration(WAKE, 15_000));
        assertEquals(30_000, h.duration(WAKE, 56_000));
        h.wake(a, 60_000, 20_000);
        h.wake(a, 62_000, 0);
        assertEquals(32_000, h.duration(WAKE, 90_000));
        assertFalse(h.describe("停止", 90_000).contains("进行中"));
    }

    @Test public void minuteCountsExpireAndNeverStoreRequestContents() {
        var h = new KeyRuntimeHistory();
        h.locationRequested(1L);
        h.statusRequested(5L);
        h.statusRequested(60_000L);
        assertTrue(h.describe("停止", 61_000L).contains("穿戴车况查询　2 次"));
        String nextDay = h.describe("停止", 86_400_000L);
        assertTrue(nextDay.contains("钥匙定位请求　0 次"));
        assertTrue(nextDay.contains("穿戴车况查询　1 次"));
        assertTrue(new KeyRuntimeHistory().describe("停止", 86_400_000L).contains("穿戴车况查询　0 次"));
    }
}
