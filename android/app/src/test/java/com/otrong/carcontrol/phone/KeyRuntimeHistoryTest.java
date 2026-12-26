package com.otrong.carcontrol.phone;

import org.junit.Test;
import static com.otrong.carcontrol.phone.KeyRuntimeHistory.Mode.*;
import static org.junit.Assert.*;

public class KeyRuntimeHistoryTest {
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
}
