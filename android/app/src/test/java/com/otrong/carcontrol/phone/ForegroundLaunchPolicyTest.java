package com.otrong.carcontrol.phone;

import android.content.Intent;

import org.junit.Test;

import static org.junit.Assert.*;

public final class ForegroundLaunchPolicyTest {
    @Test public void defaultsToDisabledForBackwardCompatibility() {
        assertFalse(ForegroundLaunchPolicy.defaultEnabled());
    }

    @Test public void checkReadinessPrioritizesDisabledThenScreenThenKeyguard() {
        assertEquals(ForegroundLaunchPolicy.Readiness.DISABLED,
                ForegroundLaunchPolicy.checkReadiness(false, true, false));
        assertEquals(ForegroundLaunchPolicy.Readiness.DISABLED,
                ForegroundLaunchPolicy.checkReadiness(false, false, true));
        assertEquals(ForegroundLaunchPolicy.Readiness.SCREEN_OFF,
                ForegroundLaunchPolicy.checkReadiness(true, false, false));
        assertEquals(ForegroundLaunchPolicy.Readiness.SCREEN_OFF,
                ForegroundLaunchPolicy.checkReadiness(true, false, true));
        assertEquals(ForegroundLaunchPolicy.Readiness.LOCKED,
                ForegroundLaunchPolicy.checkReadiness(true, true, true));
        assertEquals(ForegroundLaunchPolicy.Readiness.READY,
                ForegroundLaunchPolicy.checkReadiness(true, true, false));
    }

    @Test public void shouldBlockOnlyWhenDisabledAndWakeTryWhenScreenOffOrLocked() {
        assertTrue(ForegroundLaunchPolicy.shouldBlock(ForegroundLaunchPolicy.Readiness.DISABLED));
        assertFalse(ForegroundLaunchPolicy.shouldBlock(ForegroundLaunchPolicy.Readiness.READY));
        assertFalse(ForegroundLaunchPolicy.shouldBlock(ForegroundLaunchPolicy.Readiness.SCREEN_OFF));
        assertFalse(ForegroundLaunchPolicy.shouldBlock(ForegroundLaunchPolicy.Readiness.LOCKED));

        assertFalse(ForegroundLaunchPolicy.needsWakeAttempt(ForegroundLaunchPolicy.Readiness.DISABLED));
        assertFalse(ForegroundLaunchPolicy.needsWakeAttempt(ForegroundLaunchPolicy.Readiness.READY));
        assertTrue(ForegroundLaunchPolicy.needsWakeAttempt(ForegroundLaunchPolicy.Readiness.SCREEN_OFF));
        assertTrue(ForegroundLaunchPolicy.needsWakeAttempt(ForegroundLaunchPolicy.Readiness.LOCKED));
        assertTrue(ForegroundLaunchPolicy.WAKE_LOCK_TIMEOUT_MS >= 2_000L
                && ForegroundLaunchPolicy.WAKE_LOCK_TIMEOUT_MS <= 3_000L);
    }

    @Test public void brandAwareDispatchGateNeverBlocksPureBackgroundBrandsWhenToggleDisabled() {
        // Pure background-broadcast brands (e.g. Arcfox, Li Auto) with foregroundLaunchEnabled=false
        // must NEVER be blocked or acquire foreground wake locks, even if screen is off / keyguard locked.
        assertFalse(ForegroundLaunchPolicy.requiresForegroundGate(false, false));
        assertFalse(ForegroundLaunchPolicy.shouldBlockDispatch(false, false, true, false));
        assertFalse(ForegroundLaunchPolicy.shouldBlockDispatch(false, false, false, true));
        assertFalse(ForegroundLaunchPolicy.needsDispatchWakeAttempt(false, false, false, true));

        // Brands declaring foregroundLaunch=true ARE blocked until user enables foregroundLaunchEnabled.
        assertTrue(ForegroundLaunchPolicy.requiresForegroundGate(true, false));
        assertTrue(ForegroundLaunchPolicy.shouldBlockDispatch(true, false, true, false));
        assertFalse(ForegroundLaunchPolicy.needsDispatchWakeAttempt(true, false, false, true));

        // Once foregroundLaunchEnabled=true (on either declared or opt-in brands), dispatch proceeds
        // and triggers wake attempts only when screen is off or keyguard is locked.
        assertTrue(ForegroundLaunchPolicy.requiresForegroundGate(false, true));
        assertFalse(ForegroundLaunchPolicy.shouldBlockDispatch(false, true, true, false));
        assertFalse(ForegroundLaunchPolicy.needsDispatchWakeAttempt(false, true, true, false));
        assertFalse(ForegroundLaunchPolicy.shouldBlockDispatch(false, true, false, true));
        assertTrue(ForegroundLaunchPolicy.needsDispatchWakeAttempt(false, true, false, true));
        assertTrue(ForegroundLaunchPolicy.needsDispatchWakeAttempt(true, true, true, true));
    }

    @Test public void blockedHintOnlyAppliesWhenDisabled() {
        assertTrue(ForegroundLaunchPolicy.blockedHint(ForegroundLaunchPolicy.Readiness.DISABLED, "奇瑞汽车")
                .contains("允许跳转官方 App 执行"));
        assertTrue(ForegroundLaunchPolicy.blockedHint(ForegroundLaunchPolicy.Readiness.DISABLED, "")
                .contains("官方 App"));
        assertEquals("", ForegroundLaunchPolicy.blockedHint(ForegroundLaunchPolicy.Readiness.SCREEN_OFF, "奇瑞汽车"));
        assertEquals("", ForegroundLaunchPolicy.blockedHint(ForegroundLaunchPolicy.Readiness.LOCKED, "奇瑞汽车"));
        assertEquals("", ForegroundLaunchPolicy.blockedHint(ForegroundLaunchPolicy.Readiness.READY, "奇瑞汽车"));
    }

    @Test public void settingsAndTimeoutCopyClarifyForegroundAndWakeTrySemantics() {
        String declared = ForegroundLaunchPolicy.settingsHint(true, "奇瑞汽车");
        assertTrue(declared.contains("奇瑞汽车"));
        assertTrue(declared.contains("默认关闭"));
        assertTrue(declared.contains("建议亮屏解锁时使用"));
        assertTrue(declared.contains("后台弹出界面/悬浮窗"));
        assertTrue(declared.contains("蓝牙解锁"));
        assertTrue(declared.contains("无状态回传"));

        String undeclared = ForegroundLaunchPolicy.settingsHint(false, "深蓝汽车");
        assertTrue(undeclared.contains("纯后台广播车型无需开启"));
        assertTrue(undeclared.contains("建议亮屏解锁时使用"));
        assertTrue(undeclared.contains("后台弹出界面/悬浮窗"));
        assertTrue(undeclared.contains("蓝牙解锁"));

        assertTrue(ForegroundLaunchPolicy.dispatchedNote("奇瑞汽车").contains("前台执行"));
        assertTrue(ForegroundLaunchPolicy.dispatchedNote("奇瑞汽车", false).contains("前台执行"));
        assertEquals("已在锁屏下尝试转交执行，若未生效请解锁手机核对",
                ForegroundLaunchPolicy.dispatchedNote("奇瑞汽车", true));

        assertTrue(ForegroundLaunchPolicy.timeoutNote("奇瑞汽车").contains("暂未收到小组件状态回传"));
        assertTrue(ForegroundLaunchPolicy.timeoutNote("奇瑞汽车", false).contains("暂未收到小组件状态回传"));
        assertEquals("已在锁屏下尝试转交执行，若未生效请解锁手机核对",
                ForegroundLaunchPolicy.timeoutNote("奇瑞汽车", true));
    }

    @Test public void activeOfficialAppLaunchAndQuickTileCollapseRouting() {
        // Pure background-broadcast brands are 100% untouched
        assertFalse(ForegroundLaunchPolicy.shouldActivelyLaunchOfficialApp(false, true, false));
        assertFalse(ForegroundLaunchPolicy.shouldCollapseAndLaunchFromQuickTile(false, "dispatched"));

        // Failed widget click never launches official app spuriously
        assertFalse(ForegroundLaunchPolicy.shouldActivelyLaunchOfficialApp(true, false, false));
        assertFalse(ForegroundLaunchPolicy.shouldCollapseAndLaunchFromQuickTile(true, "blocked"));

        // Voice / wearable / in-app dispatches actively launch official app after click queues the action
        assertTrue(ForegroundLaunchPolicy.shouldActivelyLaunchOfficialApp(true, true, false));

        // Quick Settings tile delegates to TileService.startActivityAndCollapse without double-launching
        assertFalse(ForegroundLaunchPolicy.shouldActivelyLaunchOfficialApp(true, true, true));
        assertTrue(ForegroundLaunchPolicy.shouldCollapseAndLaunchFromQuickTile(true, "dispatched"));

        assertNull(ForegroundLaunchPolicy.prepareOfficialLaunchIntent(null));
        int flags = ForegroundLaunchPolicy.requiredLaunchFlags();
        assertTrue((flags & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
        assertTrue((flags & Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED) != 0);
        assertTrue(ForegroundLaunchPolicy.POST_CLICK_LAUNCH_DELAY_MS >= 100L
                && ForegroundLaunchPolicy.POST_CLICK_LAUNCH_DELAY_MS <= 350L);
    }

    @Test public void overlayPermissionGuidanceAndSavePromptPolicy() {
        assertTrue(ForegroundLaunchPolicy.shouldPromptOverlayPermissionOnSave(true, true, false));
        assertFalse(ForegroundLaunchPolicy.shouldPromptOverlayPermissionOnSave(true, true, true));
        assertFalse(ForegroundLaunchPolicy.shouldPromptOverlayPermissionOnSave(false, true, false));
        assertFalse(ForegroundLaunchPolicy.shouldPromptOverlayPermissionOnSave(true, false, false));

        String missingCopy = ForegroundLaunchPolicy.overlayPermissionStatusCopy(false, "奇瑞汽车");
        assertTrue(missingCopy.contains("未开启悬浮窗"));
        assertTrue(missingCopy.contains("奇瑞汽车"));

        String grantedCopy = ForegroundLaunchPolicy.overlayPermissionStatusCopy(true, "奇瑞汽车");
        assertTrue(grantedCopy.contains("悬浮窗已开启"));
        assertTrue(grantedCopy.contains("后台弹出界面"));

        String promptMsg = ForegroundLaunchPolicy.overlayPermissionPromptMessage("");
        assertTrue(promptMsg.contains("官方 App"));
        assertTrue(promptMsg.contains("显示在其他应用上层"));
        assertTrue(promptMsg.contains("后台弹出界面"));
    }

    @Test public void confirmationKeyIsScopedPerBrand() {
        assertEquals("confirm.GALAXY.foreground_launch",
                ConfirmationCoordinator.foregroundLaunchKey(BrandConfig.GALAXY));
        assertEquals("confirm.LYNKCO.foreground_launch",
                ConfirmationCoordinator.foregroundLaunchKey(BrandConfig.LYNKCO));
    }

    @Test public void featureTagFitsCatalogLimitAndIdentifiesForegroundNoticeTags() {
        assertTrue(ForegroundLaunchPolicy.FEATURE_TAG.length() <= 20);
        assertTrue(ForegroundLaunchPolicy.isForegroundFeatureTag(ForegroundLaunchPolicy.FEATURE_TAG));
        assertFalse(ForegroundLaunchPolicy.isForegroundFeatureTag("车况"));
        assertFalse(ForegroundLaunchPolicy.isForegroundFeatureTag(null));
    }
}
