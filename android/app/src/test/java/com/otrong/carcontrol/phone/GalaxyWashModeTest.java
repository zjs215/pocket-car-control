package com.otrong.carcontrol.phone;

import org.junit.Test;
import static org.junit.Assert.*;

public class GalaxyWashModeTest {
    @Test public void defaultDeadlineIsThirtyMinutesAndExpiresToExitGuard() {
        long end = GalaxyWashMode.deadline(GalaxyWashMode.DEFAULT_MINUTES, 1000);
        assertEquals(1_801_000L, end);
        assertEquals(end, GalaxyWashMode.phase(end, end - 1));
        assertEquals(GalaxyWashMode.WAIT_FOR_EXIT, GalaxyWashMode.phase(end, end));
        assertEquals(GalaxyWashMode.WAIT_FOR_EXIT, GalaxyWashMode.phase(end, end + 1));
        assertEquals(GalaxyWashMode.WAIT_FOR_EXIT, GalaxyWashMode.phase(GalaxyWashMode.WAIT_FOR_EXIT, end));
    }

    @Test public void manualAndInactiveNeverExpire() {
        assertEquals(0, GalaxyWashMode.phase(0, 100));
        assertEquals(GalaxyWashMode.MANUAL, GalaxyWashMode.phase(GalaxyWashMode.deadline(0, 100), Long.MAX_VALUE));
        assertEquals(900_100, GalaxyWashMode.deadline(15, 100));
        assertEquals(3_600_100, GalaxyWashMode.deadline(60, 100));
    }

    @Test public void nearAndBriefDropCannotRearmButSustainedFarCan() {
        var signal = new GalaxyProximityPolicy(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        for (long at = 1000; at <= 15000; at += 1000) {
            signal.receive(at == 8000 ? -99 : -58, at, at);
            assertFalse(signal.sustainedFarAt(at));
        }
        for (long at = 16000; at <= 40000; at += 1000) signal.receive(-99, at, at);
        assertTrue(signal.sustainedFarAt(40000));
        assertFalse(signal.sustainedFarAt(60000));
    }
}
