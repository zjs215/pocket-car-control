package com.otrong.carcontrol.phone;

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
