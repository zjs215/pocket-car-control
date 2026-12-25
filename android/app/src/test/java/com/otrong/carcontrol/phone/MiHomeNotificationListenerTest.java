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

    @Test public void dismissesHandledClearableMiHomeNotificationOnlyWhenAutoDismissEnabled() {
        assertTrue(MiHomeNotificationListener.shouldDismissHandledMiHomeNotification(
                true, MiHomeVoice.PACKAGE, true, true));

        // Turning off the auto-dismiss switch keeps the Mi Home notification for test verification.
        assertFalse(MiHomeNotificationListener.shouldDismissHandledMiHomeNotification(
                true, MiHomeVoice.PACKAGE, true, false));

        // Never dismiss unrelated/unmatched Mi Home notifications, non-clearable notices, or other apps.
        assertFalse(MiHomeNotificationListener.shouldDismissHandledMiHomeNotification(
                false, MiHomeVoice.PACKAGE, true, true));
        assertFalse(MiHomeNotificationListener.shouldDismissHandledMiHomeNotification(
                true, MiHomeVoice.PACKAGE, false, true));
        assertFalse(MiHomeNotificationListener.shouldDismissHandledMiHomeNotification(
                true, OppoVoiceAdapter.PACKAGE, true, true));
        assertFalse(MiHomeNotificationListener.shouldDismissHandledMiHomeNotification(
                true, null, true, true));
    }

    @Test public void formatsVoiceSetupAutoDismissSubtitlesAndTestHints() {
        assertTrue(VoiceSectionController.autoDismissSubtitle(true).contains("自动清除米家通知"));
        assertTrue(VoiceSectionController.autoDismissSubtitle(false).contains("保留米家原始通知"));
        assertTrue(VoiceSectionController.testGuideDismissHint(true).contains("自动清除该条米家通知"));
        assertTrue(VoiceSectionController.testGuideDismissHint(false).contains("已关闭「自动清除米家通知」"));
    }
}
