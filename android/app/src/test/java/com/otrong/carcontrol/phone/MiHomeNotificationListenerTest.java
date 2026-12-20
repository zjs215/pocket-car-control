package com.otrong.carcontrol.phone;

import android.content.pm.PackageManager;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class MiHomeNotificationListenerTest {
    @Test public void enforcesCooldownBeforeTogglingComponentBinding() {
        assertTrue(MiHomeNotificationListener.canRecover(1_000L, -1L));
        assertFalse(MiHomeNotificationListener.canRecover(10_000L, 1_000L));
        assertFalse(MiHomeNotificationListener.canRecover(300_999L, 1_000L));
        assertTrue(MiHomeNotificationListener.canRecover(301_000L, 1_000L));
    }

    @Test public void enforcesShorterCooldownForLightweightRebindRequests() {
        assertTrue(MiHomeNotificationListener.canRebind(1_000L, -1L));
        assertFalse(MiHomeNotificationListener.canRebind(15_999L, 1_000L));
        assertTrue(MiHomeNotificationListener.canRebind(16_000L, 1_000L));
    }

    @Test public void repairsStrandedDisabledComponentOnlyWhenNotInFlight() {
        assertTrue(MiHomeNotificationListener.needsEnableRepair(
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED, false));
        assertFalse(MiHomeNotificationListener.needsEnableRepair(
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED, true));
        assertFalse(MiHomeNotificationListener.needsEnableRepair(
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, false));
        assertFalse(MiHomeNotificationListener.needsEnableRepair(
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED, false));
    }

    @Test public void runsAsyncToggleInTwoSeparatedStepsAndSkipsOverlap() {
        List<String> steps = new ArrayList<>();
        AtomicReference<Runnable> scheduledEnable = new AtomicReference<>();

        assertFalse(MiHomeNotificationListener.runToggleSequence(
                true,
                () -> steps.add("disable"),
                scheduledEnable::set,
                () -> steps.add("enable+rebind")));
        assertTrue(steps.isEmpty());

        assertTrue(MiHomeNotificationListener.runToggleSequence(
                false,
                () -> steps.add("disable"),
                scheduledEnable::set,
                () -> steps.add("enable+rebind")));
        assertEquals(List.of("disable"), steps);
        assertNotNull(scheduledEnable.get());

        scheduledEnable.get().run();
        assertEquals(List.of("disable", "enable+rebind"), steps);
    }
}
