package com.otrong.carcontrol.phone;

import org.junit.Test;
import static org.junit.Assert.*;
import static com.otrong.carcontrol.phone.GalaxyProximityPolicy.Band.*;

public final class GalaxyLiveIslandTest {
    @Test public void clampsSmoothedSignal() {
        assertEquals(0, GalaxyLiveIsland.percent(-120));
        assertEquals(0, GalaxyLiveIsland.percent(-100));
        assertEquals(50, GalaxyLiveIsland.percent(-83));
        assertEquals(100, GalaxyLiveIsland.percent(-66));
        assertEquals(100, GalaxyLiveIsland.percent(-45));
    }

    @Test public void onlyChangesZoneOnce() {
        GalaxyLiveIsland island = new GalaxyLiveIsland();
        assertEquals("待命", island.transition(FAR));
        assertNull(island.transition(FAR));
        assertEquals("缓冲区", island.transition(MIDDLE));
        assertEquals("已靠近", island.transition(NEAR));
        assertNull(island.transition(NEAR));
        assertEquals("缓冲区", island.transition(MIDDLE));
        assertEquals("离车中", island.transition(FAR));
        assertNull(island.transition(FAR));
    }
}
