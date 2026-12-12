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

    @Test public void refreshesWithoutRepeatedPosts() {
        var near = new GalaxyLiveIsland.Display(NEAR, 75, "", true, 12);
        assertFalse(near.needsUpdate(near, 5500));
        assertTrue(near.needsUpdate(near, 60000));
        assertTrue(new GalaxyLiveIsland.Display(MIDDLE, 75, "", false, 12).needsUpdate(near, 10));
        assertTrue(new GalaxyLiveIsland.Display(NEAR, 75, "已转交", false, 12).needsUpdate(near, 10));
        assertTrue(new GalaxyLiveIsland.Display(NEAR, 75, "", false, 12).needsUpdate(near, 10));
        assertFalse(new GalaxyLiveIsland.Display(NEAR, 85, "", true, 12).needsUpdate(near, 500));
    }

    @Test public void switchingVehiclesInvalidatesBothActions() {
        var controls = new GalaxyLiveIsland.Controls();
        String original = controls.sync(1, true);
        String next = controls.sync(2, true);
        assertNotEquals(original, next);
        assertNull(controls.consume(2, original, "unlock"));
        assertNull(controls.consume(1, original, "lock"));
        controls.sync(0, false);
        assertNull(controls.consume(2, next, "lock"));
    }

    @Test public void rejectsWrongSessionUnknownDirectionDuplicatesAndRevokedButtons() {
        var controls = new GalaxyLiveIsland.Controls();
        String first = controls.sync(1, true);
        assertEquals(first, controls.sync(1, true));
        assertNull(controls.consume(2, first, "unlock"));
        assertNull(controls.consume(1, first, "open"));
        assertNull(controls.consume(1, first, null));
        assertEquals(ControlDirection.LOCK, controls.consume(1, first, "lock"));
        assertNull(controls.consume(1, first, "unlock"));
        String second = controls.sync(1, true);
        assertNull(controls.sync(1, false));
        assertNull(controls.consume(1, second, "unlock"));
        String third = controls.sync(2, true);
        assertNull(controls.consume(2, first, "lock"));
        assertEquals(ControlDirection.UNLOCK, controls.consume(2, third, "unlock"));
    }
}
