package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class Batch1FoundationTest {

    @Test public void restrictedSettingsGuideDistinguishesStoreInstallsFromSideloadedSources() {
        assertFalse(RestrictedSettingsGuide.isLikelySideloaded("com.xiaomi.market", "com.miui.packageinstaller"));
        assertFalse(RestrictedSettingsGuide.isLikelySideloaded("com.android.vending", "com.android.vending"));
        assertFalse(RestrictedSettingsGuide.isLikelySideloaded(null, "com.heytap.market"));

        assertTrue(RestrictedSettingsGuide.isLikelySideloaded("com.quark.browser", "com.miui.packageinstaller"));
        assertTrue(RestrictedSettingsGuide.isLikelySideloaded("com.otrong.carcontrol.installer", "com.android.packageinstaller"));
        assertTrue(RestrictedSettingsGuide.isLikelySideloaded(null, null));
        assertTrue(RestrictedSettingsGuide.isLikelySideloaded("com.android.fileexplorer", "com.android.packageinstaller"));

        assertTrue(RestrictedSettingsGuide.shouldShowGuide(34, false, true, false));
        assertFalse(RestrictedSettingsGuide.shouldShowGuide(32, false, true, false));
        assertFalse(RestrictedSettingsGuide.shouldShowGuide(34, true, true, false));
        assertFalse(RestrictedSettingsGuide.shouldShowGuide(34, false, false, false));
        assertFalse(RestrictedSettingsGuide.shouldShowGuide(34, false, true, true));

        assertTrue(RestrictedSettingsGuide.buildStepInstructions(VendorKeepAlive.RomFamily.XIAOMI_HYPEROS)
                .contains("页面最底部"));
        assertTrue(RestrictedSettingsGuide.buildStepInstructions(VendorKeepAlive.RomFamily.COLOROS)
                .contains("右上角「⋮」"));
        String huaweiSteps = RestrictedSettingsGuide.buildStepInstructions(VendorKeepAlive.RomFamily.HUAWEI_EMUI);
        assertTrue(huaweiSteps.contains("纯净模式"));
        assertTrue(huaweiSteps.contains("卓易通"));
        assertTrue(RestrictedSettingsGuide.notificationListenerFallbackMessage(VendorKeepAlive.RomFamily.HUAWEI_EMUI)
                .contains("HarmonyOS NEXT"));
        assertTrue(RestrictedSettingsGuide.notificationListenerFallbackToast(VendorKeepAlive.RomFamily.HUAWEI_EMUI)
                .contains("卓易通"));
        assertEquals("请在系统设置中搜索通知使用权",
                RestrictedSettingsGuide.notificationListenerFallbackToast(VendorKeepAlive.RomFamily.GENERIC));
    }

    @Test public void processExitDiagnosticsClassifiesReclaimsDeduplicatesAndExpiresBanner() {
        assertEquals(ProcessExitDiagnostics.ExitKind.SYSTEM_RECLAIMED,
                ProcessExitDiagnostics.classifyExitReason(ProcessExitDiagnostics.REASON_LOW_MEMORY, 400));
        assertEquals(ProcessExitDiagnostics.ExitKind.SYSTEM_RECLAIMED,
                ProcessExitDiagnostics.classifyExitReason(ProcessExitDiagnostics.REASON_EXCESSIVE_RESOURCE_USAGE, 300));
        assertEquals(ProcessExitDiagnostics.ExitKind.SYSTEM_RECLAIMED,
                ProcessExitDiagnostics.classifyExitReason(ProcessExitDiagnostics.REASON_FREEZER, 400));
        assertEquals(ProcessExitDiagnostics.ExitKind.BENIGN,
                ProcessExitDiagnostics.classifyExitReason(ProcessExitDiagnostics.REASON_USER_REQUESTED, 400));
        assertEquals(ProcessExitDiagnostics.ExitKind.BENIGN,
                ProcessExitDiagnostics.classifyExitReason(ProcessExitDiagnostics.REASON_PACKAGE_UPDATED, 400));
        assertEquals(ProcessExitDiagnostics.ExitKind.APP_CRASH_OR_ANR,
                ProcessExitDiagnostics.classifyExitReason(ProcessExitDiagnostics.REASON_ANR, 100));

        // Deduplicates already-reported timestamps
        assertNull(ProcessExitDiagnostics.evaluateLatestExit(
                ProcessExitDiagnostics.REASON_LOW_MEMORY, 400, 1_000_000L, 1_000_000L));
        ProcessExitDiagnostics.ExitReport fresh = ProcessExitDiagnostics.evaluateLatestExit(
                ProcessExitDiagnostics.REASON_LOW_MEMORY, 400, 2_000_000L, 1_000_000L);
        assertNotNull(fresh);
        assertEquals(ProcessExitDiagnostics.ExitKind.SYSTEM_RECLAIMED, fresh.kind());
        assertTrue(fresh.summary().contains("系统低内存清理"));

        long t0 = 1_700_000_000_000L;
        String within24h = ProcessExitDiagnostics.recentSystemReclaimBanner(
                t0, "系统低内存清理", t0 + 3_600_000L);
        assertTrue(within24h.contains("系统低内存清理"));
        String expired = ProcessExitDiagnostics.recentSystemReclaimBanner(
                t0, "系统低内存清理", t0 + ProcessExitDiagnostics.RECENT_RECLAIM_WINDOW_MS + 1L);
        assertEquals("", expired);
    }

    @Test public void onboardingChecklistTracksFourStepsSupportsStandalonePhoneModeAndAutoHides() {
        var freshInstall = OnboardingChecklistController.evaluate(
                true, "吉利银河", false, false, false, false,
                false, VendorKeepAlive.RomFamily.XIAOMI_HYPEROS, false,
                false, false, false, false, false);
        assertEquals(0, freshInstall.completedCount());
        assertTrue(freshInstall.visible());
        assertTrue(freshInstall.step4Subtitle().contains("REDMI Watch 4–6"));

        var midSetup = OnboardingChecklistController.evaluate(
                false, "吉利银河", false, true, false, true,
                true, VendorKeepAlive.RomFamily.XIAOMI_HYPEROS, false,
                false, false, false, false, false);
        assertEquals(2, midSetup.completedCount());
        assertTrue(midSetup.step1BrandDone());
        assertTrue(midSetup.step2WidgetControlDone());
        assertFalse(midSetup.step3KeepAliveDone());
        assertTrue(midSetup.visible());

        // Pure-phone car owner with steps 1-3 complete can mark standalone phone mode to complete 4/4
        var threeDoneNoWear = OnboardingChecklistController.evaluate(
                false, "吉利银河", false, true, false, true,
                true, VendorKeepAlive.RomFamily.XIAOMI_HYPEROS, true,
                false, false, false, false, false);
        assertEquals(3, threeDoneNoWear.completedCount());
        assertFalse(threeDoneNoWear.step4ChannelDone());
        assertTrue(threeDoneNoWear.visible());

        var standaloneCompleted = threeDoneNoWear.withStandalonePhoneConfirmed(true, false, false);
        assertEquals(4, standaloneCompleted.completedCount());
        assertTrue(standaloneCompleted.step4ChannelDone());
        assertTrue(standaloneCompleted.step4Subtitle().contains("纯手机独立模式"));
        assertFalse(standaloneCompleted.visible());

        var allComplete = OnboardingChecklistController.evaluate(
                false, "吉利银河", false, true, false, true,
                true, VendorKeepAlive.RomFamily.XIAOMI_HYPEROS, true,
                true, false, false, false, false);
        assertEquals(4, allComplete.completedCount());
        assertFalse(allComplete.visible());

        var forceReopened = OnboardingChecklistController.evaluate(
                false, "吉利银河", false, true, false, true,
                true, VendorKeepAlive.RomFamily.XIAOMI_HYPEROS, true,
                true, false, false, true, true);
        assertEquals(4, forceReopened.completedCount());
        assertTrue(forceReopened.visible());
    }
}
