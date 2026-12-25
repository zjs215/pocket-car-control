package com.otrong.carcontrol.phone;

import android.app.NotificationManager;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class VendorKeepAliveTest {

    @Test public void detectsColorOsFamilyAcrossOppoOnePlusAndRealmeCaseInsensitively() {
        assertTrue(VendorKeepAlive.isColorOsFamily("OPPO", "OPPO"));
        assertTrue(VendorKeepAlive.isColorOsFamily("oppo", "generic"));
        assertTrue(VendorKeepAlive.isColorOsFamily("OnePlus", "OnePlus"));
        assertTrue(VendorKeepAlive.isColorOsFamily("oplus_custom", "  oneplus "));
        assertTrue(VendorKeepAlive.isColorOsFamily("realme", "realme"));
        assertTrue(VendorKeepAlive.isColorOsFamily("", "REALME"));

        assertFalse(VendorKeepAlive.isColorOsFamily(null, null));
        assertFalse(VendorKeepAlive.isColorOsFamily("", "   "));
        assertFalse(VendorKeepAlive.isColorOsFamily("Xiaomi", "Redmi"));
        assertFalse(VendorKeepAlive.isColorOsFamily("vivo", "iQOO"));
        assertFalse(VendorKeepAlive.isColorOsFamily("HUAWEI", "HONOR"));
        assertFalse(VendorKeepAlive.isColorOsFamily("Google", "google"));
    }

    @Test public void detectsAllFourDomesticRomFamiliesAccurately() {
        assertEquals(VendorKeepAlive.RomFamily.XIAOMI_HYPEROS,
                VendorKeepAlive.detectRomFamily("Xiaomi", "Redmi"));
        assertEquals(VendorKeepAlive.RomFamily.XIAOMI_HYPEROS,
                VendorKeepAlive.detectRomFamily("Xiaomi", "POCO"));
        assertEquals(VendorKeepAlive.RomFamily.COLOROS,
                VendorKeepAlive.detectRomFamily("OPPO", "OnePlus"));
        assertEquals(VendorKeepAlive.RomFamily.VIVO_ORIGINOS,
                VendorKeepAlive.detectRomFamily("vivo", "iQOO"));
        assertEquals(VendorKeepAlive.RomFamily.HONOR_MAGICOS,
                VendorKeepAlive.detectRomFamily("HONOR", "HONOR"));
        assertEquals(VendorKeepAlive.RomFamily.HUAWEI_EMUI,
                VendorKeepAlive.detectRomFamily("HUAWEI", "HUAWEI"));
        assertEquals(VendorKeepAlive.RomFamily.GENERIC,
                VendorKeepAlive.detectRomFamily("Google", "Pixel"));
        assertEquals(VendorKeepAlive.RomFamily.GENERIC,
                VendorKeepAlive.detectRomFamily(null, ""));
    }

    @Test public void colorOsAutoStartTargetsFollowOplusThenLegacyColorOsFallbackOrder() {
        assertEquals(List.of(
                new VendorKeepAlive.ComponentTarget("com.oplus.safecenter",
                        "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
                new VendorKeepAlive.ComponentTarget("com.coloros.safecenter",
                        "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                new VendorKeepAlive.ComponentTarget("com.coloros.safecenter",
                        "com.coloros.safecenter.startupapp.StartupAppListActivity")
        ), VendorKeepAlive.COLOROS_AUTO_START_TARGETS);

        List<String> attempted = new ArrayList<>();
        boolean matchedSecond = VendorKeepAlive.tryLaunchTargets(
                VendorKeepAlive.COLOROS_AUTO_START_TARGETS, target -> {
                    attempted.add(target.className());
                    return target.packageName().equals("com.coloros.safecenter");
                });
        assertTrue(matchedSecond);
        assertEquals(2, attempted.size());

        List<String> allFailed = new ArrayList<>();
        assertFalse(VendorKeepAlive.tryLaunchTargets(
                VendorKeepAlive.COLOROS_AUTO_START_TARGETS, target -> {
                    allFailed.add(target.className());
                    return false;
                }));
        assertEquals(3, allFailed.size());
    }

    @Test public void domesticRomAutoStartTargetsAndWearableHintsCoverXiaomiVivoHonorHuawei() {
        assertFalse(VendorKeepAlive.autoStartTargetsFor(VendorKeepAlive.RomFamily.XIAOMI_HYPEROS).isEmpty());
        assertFalse(VendorKeepAlive.autoStartTargetsFor(VendorKeepAlive.RomFamily.VIVO_ORIGINOS).isEmpty());
        assertFalse(VendorKeepAlive.autoStartTargetsFor(VendorKeepAlive.RomFamily.HONOR_MAGICOS).isEmpty());
        assertFalse(VendorKeepAlive.autoStartTargetsFor(VendorKeepAlive.RomFamily.HUAWEI_EMUI).isEmpty());
        assertTrue(VendorKeepAlive.autoStartTargetsFor(VendorKeepAlive.RomFamily.GENERIC).isEmpty());

        assertEquals(VendorKeepAlive.XIAOMI_KEEPALIVE_HINT_LABEL,
                VendorKeepAlive.wearableKeepAliveHintLabel(
                        true, true, VendorKeepAlive.RomFamily.XIAOMI_HYPEROS, false));
        assertEquals("",
                VendorKeepAlive.wearableKeepAliveHintLabel(
                        true, true, VendorKeepAlive.RomFamily.XIAOMI_HYPEROS, true));
        assertEquals(VendorKeepAlive.VIVO_KEEPALIVE_HINT_LABEL,
                VendorKeepAlive.wearableKeepAliveHintLabel(
                        true, true, VendorKeepAlive.RomFamily.VIVO_ORIGINOS, false));
        assertEquals(VendorKeepAlive.HONOR_KEEPALIVE_HINT_LABEL,
                VendorKeepAlive.wearableKeepAliveHintLabel(
                        true, true, VendorKeepAlive.RomFamily.HONOR_MAGICOS, false));
        assertEquals(VendorKeepAlive.HUAWEI_KEEPALIVE_HINT_LABEL,
                VendorKeepAlive.wearableKeepAliveHintLabel(
                        true, true, VendorKeepAlive.RomFamily.HUAWEI_EMUI, false));
    }

    @Test public void colorOsBatterySubtitleAndWearableHintExposeFalseExemptionBlindSpotUntilConfirmed() {
        assertEquals("Android 电池优化已豁免", VendorKeepAlive.batterySettingsSubtitle(true, false));
        assertEquals("Android 电池优化未豁免", VendorKeepAlive.batterySettingsSubtitle(false, false));
        assertEquals("电池优化已豁免 · 还需核对自启动与完全允许后台行为",
                VendorKeepAlive.batterySettingsSubtitle(true, true));
        assertEquals("电池优化未豁免 · 还需核对自启动与完全允许后台行为",
                VendorKeepAlive.batterySettingsSubtitle(false, true));

        // Service stopped -> never clutter the Wearable card.
        assertEquals("", VendorKeepAlive.wearableKeepAliveHintLabel(false, false, true, false));
        assertEquals("", VendorKeepAlive.wearableKeepAliveHintLabel(false, true, true, false));

        // Battery optimization not yet exempted -> always prioritize unrestricted battery prompt.
        assertEquals(VendorKeepAlive.BATTERY_RESTRICTED_HINT_LABEL,
                VendorKeepAlive.wearableKeepAliveHintLabel(true, false, false, false));
        assertEquals(VendorKeepAlive.BATTERY_RESTRICTED_HINT_LABEL,
                VendorKeepAlive.wearableKeepAliveHintLabel(true, false, true, true));

        // Battery optimization exempted -> hidden on non-ColorOS, shown on ColorOS until user confirms checklist.
        assertEquals("", VendorKeepAlive.wearableKeepAliveHintLabel(true, true, false, false));
        assertEquals(VendorKeepAlive.COLOROS_KEEPALIVE_HINT_LABEL,
                VendorKeepAlive.wearableKeepAliveHintLabel(true, true, true, false));
        assertEquals("", VendorKeepAlive.wearableKeepAliveHintLabel(true, true, true, true));
    }

    @Test public void foregroundNotificationVisibilityDetectsDisabledAppOrMutedChannel() {
        assertFalse(VendorKeepAlive.shouldShowForegroundNotificationWarning(
                false, false, NotificationManager.IMPORTANCE_NONE));
        assertTrue(VendorKeepAlive.shouldShowForegroundNotificationWarning(
                true, false, NotificationManager.IMPORTANCE_LOW));
        assertTrue(VendorKeepAlive.shouldShowForegroundNotificationWarning(
                true, true, NotificationManager.IMPORTANCE_NONE));
        assertFalse(VendorKeepAlive.shouldShowForegroundNotificationWarning(
                true, true, NotificationManager.IMPORTANCE_LOW));
        assertFalse(VendorKeepAlive.shouldShowForegroundNotificationWarning(
                true, true, NotificationManager.IMPORTANCE_DEFAULT));
    }

    @Test public void recentsLockAndNotificationListenerKeepAliveAnchorsMatchWearLifecycle() {
        assertTrue(VendorKeepAlive.hideFromRecentsSummary(true).contains("无法在多任务锁定卡片"));
        assertFalse(VendorKeepAlive.hideFromRecentsSummary(false).contains("ColorOS"));
        assertEquals("多任务点卡片右上角 ⋮ → 锁定", VendorKeepAlive.lockGuideSubtitle(false, true));
        assertEquals("请先关闭隐藏（ColorOS 隐藏后无法锁定）", VendorKeepAlive.lockGuideSubtitle(true, true));
        assertEquals("在最近任务中锁定应用", VendorKeepAlive.lockGuideSubtitle(false, false));

        // Wear communication alone anchors NotificationListenerService rebind recovery when granted.
        assertFalse(GarageApp.shouldNeedNotificationListener(false, false, false, false, false));
        assertTrue(GarageApp.shouldNeedNotificationListener(false, false, true, false, false));
        assertTrue(GarageApp.shouldNeedNotificationListener(true, false, false, false, false));

        // BandService onTaskRemoved schedules gentle self-recovery only when wear communication remains enabled.
        assertTrue(BandService.shouldScheduleTaskRemovedRestart(true));
        assertFalse(BandService.shouldScheduleTaskRemovedRestart(false));
        assertTrue(BandService.TASK_REMOVED_RESTART_DELAY_MS >= 1_500L
                && BandService.TASK_REMOVED_RESTART_DELAY_MS <= 2_000L);
    }

    @Test public void officialAppBatteryHintAndActionRouterFailureDiagnosticsGuideLockscreenFgsExemption() {
        assertTrue(VendorKeepAlive.shouldShowOfficialAppBatteryHint(true, true, false, true));
        assertFalse(VendorKeepAlive.shouldShowOfficialAppBatteryHint(false, true, false, true));
        assertFalse(VendorKeepAlive.shouldShowOfficialAppBatteryHint(true, false, false, true));
        assertFalse(VendorKeepAlive.shouldShowOfficialAppBatteryHint(true, true, true, true));
        assertFalse(VendorKeepAlive.shouldShowOfficialAppBatteryHint(true, true, false, false));

        assertEquals("「长安启源」省电受限（锁屏控车易失败）· 点击设置",
                VendorKeepAlive.officialAppBatteryRestrictedHintLabel("长安启源"));
        assertTrue(VendorKeepAlive.officialAppKeepAliveGuideMessage(
                "长安启源", VendorKeepAlive.RomFamily.XIAOMI_HYPEROS).contains("后台自启动"));
        assertTrue(VendorKeepAlive.officialAppKeepAliveGuideMessage(
                "长安启源", VendorKeepAlive.RomFamily.COLOROS).contains("完全允许后台行为"));

        assertEquals("指令执行失败", ActionRouter.extractOfficialControlFailure("指令执行失败"));
        assertEquals("指令执行失败", ActionRouter.extractOfficialControlFailure("已驻车 · 指令执行失败"));
        assertEquals("控制失败", ActionRouter.extractOfficialControlFailure("远程 · 控制失败"));
        assertEquals("", ActionRouter.extractOfficialControlFailure("指令发送中"));
        assertEquals("", ActionRouter.extractOfficialControlFailure("指令执行成功"));
        assertEquals("", ActionRouter.extractOfficialControlFailure(""));

        assertTrue(ActionRouter.officialControlFailureHint("长安启源", true, true)
                .contains("省电策略设为无限制"));
        String lockedOfficialFailureHint = ActionRouter.officialControlFailureHint("长安启源", false, true);
        assertTrue(lockedOfficialFailureHint.contains("车辆当前状态是否允许远控"));
        assertTrue(lockedOfficialFailureHint.contains("允许锁屏联网"));
        assertTrue(ActionRouter.officialControlFailureHint("长安启源", false, false)
                .contains("核对网络与车辆连接状态"));
    }

    @Test public void harmonyOsAndDroiTongContainerDetectionAndGuidanceCoverNextAnd4x() {
        assertEquals(VendorKeepAlive.RomFamily.HUAWEI_EMUI,
                VendorKeepAlive.detectRomFamily("HUAWEI", "HUAWEI", "HarmonyOS 4.2.0"));
        assertEquals(VendorKeepAlive.RomFamily.HUAWEI_EMUI,
                VendorKeepAlive.detectRomFamily("unknown", "DroiTong", "ALN-AL00"));
        assertEquals(VendorKeepAlive.RomFamily.HUAWEI_EMUI,
                VendorKeepAlive.detectRomFamily("Generic", "Generic", "HarmonyOS-NEXT-ZhuoYiTong"));
        assertEquals("华为鸿蒙 / EMUI",
                VendorKeepAlive.vendorDisplayName(VendorKeepAlive.RomFamily.HUAWEI_EMUI));
        assertTrue(VendorKeepAlive.HUAWEI_AUTO_START_FALLBACK_TOAST.contains("卓易通"));
        assertTrue(VendorKeepAlive.officialAppKeepAliveGuideMessage(
                "吉利银河", VendorKeepAlive.RomFamily.HUAWEI_EMUI).contains("卓易通"));
        String bindGuide = VendorKeepAlive.widgetBindUnavailableGuideMessage(
                "吉利银河", VendorKeepAlive.RomFamily.HUAWEI_EMUI);
        assertTrue(bindGuide.contains("HarmonyOS NEXT"));
        assertTrue(bindGuide.contains("纯净模式"));
    }
}
