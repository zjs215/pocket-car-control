package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.appwidget.AppWidgetManager;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

import static org.junit.Assert.*;

public final class WidgetConfigurationPolicyTest {

    @Test public void autoConfiguresOnBindOnlyWhenProviderDeclaresSystemConfigureActivity() {
        assertTrue(WidgetConfigurationPolicy.shouldAutoConfigureOnBind(true, true));
        assertFalse(WidgetConfigurationPolicy.shouldAutoConfigureOnBind(true, false));
        assertFalse(WidgetConfigurationPolicy.shouldAutoConfigureOnBind(false, true));
    }

    @Test public void detectsUninitializedSystemConfigurableCardAndClearsOnceReadingArrives() {
        // Uninitialized BYD initialLayout ("我的爱车", "---", "--%", validReading=false)
        assertTrue(WidgetConfigurationPolicy.needsConfiguration(true, true, false, false, false));
        // Populated BYD card ("豹豹巴士", "523 km", "95%", validReading=true)
        assertFalse(WidgetConfigurationPolicy.needsConfiguration(true, true, true, false, false));
        // Provider without AppWidgetProviderInfo.configure
        assertFalse(WidgetConfigurationPolicy.needsConfiguration(true, false, false, false, false));
        // Loading or unavailable states do not misreport as unconfigured
        assertFalse(WidgetConfigurationPolicy.needsConfiguration(true, true, false, true, false));
        assertFalse(WidgetConfigurationPolicy.needsConfiguration(true, true, false, false, true));
        assertFalse(WidgetConfigurationPolicy.needsConfiguration(false, true, false, false, false));
    }

    @Test public void exposesConfigureAndRebindButtonsAndClearHintsDuringDisarmedSetup() {
        // BYD unconfigured state (0/4 ready, disarmed): show both Configure (highlighted) and Rebind
        assertTrue(WidgetConfigurationPolicy.showsConfigureButton(false, false, true, true));
        assertTrue(WidgetConfigurationPolicy.showsRebindButton(false, false));
        assertEquals("待配置比亚迪小组件",
                WidgetConfigurationPolicy.mappingStatusOverride(false, false, true, true, "比亚迪", "比亚迪"));
        assertEquals("请点击下方「配置小组件」，在比亚迪选择车辆与车控按钮",
                WidgetConfigurationPolicy.setupHint(true, "比亚迪"));

        // BYD configured (4/4 ready, still disarmed): keep Configure available to tweak vehicle/slots, hide Rebind
        assertTrue(WidgetConfigurationPolicy.showsConfigureButton(false, true, true, true));
        assertFalse(WidgetConfigurationPolicy.showsRebindButton(false, true));
        assertEquals("",
                WidgetConfigurationPolicy.mappingStatusOverride(false, false, true, false, "比亚迪", "比亚迪"));
        assertEquals("请刷新车况或在比亚迪 App 核对小组件按钮",
                WidgetConfigurationPolicy.setupHint(false, "比亚迪"));

        // Chery / sub-process widget showing 未登录 (showsSetup=true, needsConfiguration=false): guide user to car tab
        assertEquals("请点击上方卡片打开奇瑞汽车，进入车控页刷新一次车况后切回",
                WidgetConfigurationPolicy.setupHint(false, true, "奇瑞汽车"));
        // System configure takes precedence if both flags are true
        assertEquals("请点击下方「配置小组件」，在比亚迪选择车辆与车控按钮",
                WidgetConfigurationPolicy.setupHint(true, true, "比亚迪"));
        assertEquals("仍未同步登录态，请点击上方卡片打开奇瑞汽车进入车控页刷新一次后切回",
                WidgetConfigurationPolicy.setupRefreshBlockedNote("奇瑞汽车"));

        // Armed state keeps home control panel compact (management remains in Settings -> 车辆 -> 官方小组件)
        assertFalse(WidgetConfigurationPolicy.showsConfigureButton(true, true, true, true));
        assertFalse(WidgetConfigurationPolicy.showsRebindButton(true, true));

        // Non-system-configure brand with in-card settings button: shown only while 0/4 unready & disarmed
        assertTrue(WidgetConfigurationPolicy.showsConfigureButton(false, false, false, true));
        assertFalse(WidgetConfigurationPolicy.showsConfigureButton(false, true, false, true));

        // Unavailable / guest setup messages retain higher precedence
        assertEquals("当前车辆不支持远程控制",
                WidgetConfigurationPolicy.mappingStatusOverride(true, true, true, true, "比亚迪", "比亚迪"));
        assertEquals("请在比亚迪 App 绑定车辆并配置小组件",
                WidgetConfigurationPolicy.mappingStatusOverride(false, true, true, true, "比亚迪", "比亚迪"));
    }

    @Test public void fallsBackToProviderBroadcastRefreshOnlyForUnconfiguredGuestOrPendingCards() {
        // Chery 未登录 (ll_nocar visible, ll_hascar gone -> no visible refresh button): allow broadcast refresh
        assertTrue(WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                false, false, false, false, false, true, false));
        // Newly bound card whose initial RemoteViews has not arrived yet (layoutPending=true)
        assertTrue(WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                false, false, false, false, false, false, true));

        // Normal logged-in card without a refresh button, read-only brand, system-configure card, loading, or unavailable
        assertFalse(WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                false, false, false, false, false, false, false));
        assertFalse(WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                true, false, false, false, false, true, false));
        assertFalse(WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                false, true, false, false, false, true, false));
        assertFalse(WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                false, false, true, false, false, true, false));
        assertFalse(WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                false, false, false, true, false, true, false));
        assertFalse(WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                false, false, false, false, true, true, false));
    }

    @Test public void refreshesSetupOrPendingCardOnHostResumeWithCooldown() {
        // Returning from Chery App (pausedSinceResume=true) while card shows 未登录 -> trigger reload & exposure nudge
        assertTrue(WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                true, true, false, false, true, false, -1L, 10_000L));
        assertTrue(WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                true, true, false, false, false, true, -1L, 10_000L));

        // Cold initial launch (pausedSinceResume=false) must not double-reload
        assertFalse(WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                false, true, false, false, true, false, -1L, 10_000L));

        // Cooldown suppresses rapid consecutive nudges within 3s, then allows after 3s
        assertFalse(WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                true, true, false, false, true, false, 10_000L, 12_999L));
        assertTrue(WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                true, true, false, false, true, false, 10_000L, 13_000L));

        // Normal logged-in card, system-configure card, or unavailable card must not reload on resume
        assertFalse(WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                true, true, false, false, false, false, -1L, 10_000L));
        assertFalse(WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                true, true, true, false, true, false, -1L, 10_000L));
        assertFalse(WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                true, true, false, true, true, false, -1L, 10_000L));
    }

    @Test public void mapsVerifiedExportedProviderCustomRefreshActions() {
        assertEquals(List.of("com.digitalmall.chery.ACTION_UPDATE_MYWIDGET"),
                WidgetConfigurationPolicy.providerCustomRefreshActions("com.digitalmall.chery"));
        assertEquals(List.of("com.ldk.vehicle_control.WIDGET_REFRESH"),
                WidgetConfigurationPolicy.providerCustomRefreshActions("com.chery.icar"));
        assertEquals(List.of(),
                WidgetConfigurationPolicy.providerCustomRefreshActions("com.geely.galaxy"));
        assertEquals(List.of(),
                WidgetConfigurationPolicy.providerCustomRefreshActions(""));
        assertEquals(List.of(),
                WidgetConfigurationPolicy.providerCustomRefreshActions(null));
    }

    @Test public void handlesSingleTaskEarlyCancelWithoutDroppingSessionUntilHostResumes() {
        var session = new WidgetConfigurationPolicy.ConfigureSession();
        session.start(108, 1_000L);
        assertTrue(session.isActive(1_000L));
        assertEquals(108, session.widgetId());

        // Cross-task launchMode="singleTask" (BYD WidgetSetActivity) immediately delivers RESULT_CANCELED
        // before MainActivity pauses. Session must stay alive so AppWidgetHost keeps listening.
        assertEquals(AppWidgetManager.INVALID_APPWIDGET_ID,
                session.onActivityResult(Activity.RESULT_CANCELED, 1_010L));
        assertTrue(session.isActive(1_010L));

        // MainActivity now pauses/stops while user configures vehicle & 4 slots in WidgetSetActivity.
        session.onHostPaused();
        assertTrue(session.pausedSinceLaunch());
        assertTrue(session.isActive(15_000L));

        // User saves in WidgetSetActivity and returns to MainActivity -> onResume completes session once.
        assertEquals(108, session.onHostResumed(20_000L));
        assertFalse(session.isActive(20_000L));
        assertEquals(AppWidgetManager.INVALID_APPWIDGET_ID, session.onHostResumed(20_010L));
    }

    @Test public void handlesStandardActivityForResultAndRestoresOrExpiresCleanly() {
        var session = new WidgetConfigurationPolicy.ConfigureSession();
        session.start(205, 5_000L);
        session.onHostPaused();

        // Simulate Activity recreation while external configuration screen is open
        int savedId = session.widgetId();
        boolean savedPaused = session.pausedSinceLaunch();
        long savedDeadline = session.deadlineElapsedMs();

        var restored = new WidgetConfigurationPolicy.ConfigureSession();
        restored.restore(savedId, savedPaused, savedDeadline, 12_000L);
        assertTrue(restored.isActive(12_000L));

        // Standard RESULT_OK completion on return
        assertEquals(205, restored.onActivityResult(Activity.RESULT_OK, 12_500L));
        assertFalse(restored.isActive(12_500L));
        // Subsequent onResume must not double-trigger
        assertEquals(AppWidgetManager.INVALID_APPWIDGET_ID, restored.onHostResumed(12_510L));

        // Timeout expiration clears stale session
        session.start(309, 10_000L);
        session.onHostPaused();
        long expiredAt = 10_000L + WidgetConfigurationPolicy.CONFIGURE_LISTEN_TIMEOUT_MS;
        assertFalse(session.isActive(expiredAt));
        assertEquals(AppWidgetManager.INVALID_APPWIDGET_ID, session.onHostResumed(expiredAt));
    }

    @Test public void detectsGalaxyGeelyCrossInstalledSiblingAppAndOffersOneTapBrandSwitch() {
        assertSame(BrandConfig.GEELY, WidgetConfigurationPolicy.siblingGeelyFamilyBrand(BrandConfig.GALAXY));
        assertSame(BrandConfig.GALAXY, WidgetConfigurationPolicy.siblingGeelyFamilyBrand(BrandConfig.GEELY));
        assertNull(WidgetConfigurationPolicy.siblingGeelyFamilyBrand(BrandConfig.LYNKCO));
        assertNull(WidgetConfigurationPolicy.siblingGeelyFamilyBrand(BrandConfig.ZEEKR));

        // 1. User selected 银河 (GALAXY) while only 吉利汽车 (com.geely.consumer) is installed
        var galaxyToGeely = WidgetConfigurationPolicy.resolveMissingProviderGuidance(
                BrandConfig.GALAXY, null, false, true);
        assertSame(BrandConfig.GEELY, galaxyToGeely.switchTarget());
        assertEquals("切换至「吉利汽车」品牌", galaxyToGeely.switchButtonLabel());
        assertTrue(galaxyToGeely.statusHint().contains("未检测到吉利银河 App"));
        assertTrue(galaxyToGeely.statusHint().contains("已安装「吉利汽车」App"));

        // 2. User selected 吉利汽车 (GEELY) while only 吉利银河 (com.geelygalaxy.customer) is installed
        var geelyToGalaxy = WidgetConfigurationPolicy.resolveMissingProviderGuidance(
                BrandConfig.GEELY, null, false, true);
        assertSame(BrandConfig.GALAXY, geelyToGalaxy.switchTarget());
        assertEquals("切换至「银河」品牌", geelyToGalaxy.switchButtonLabel());
        assertTrue(geelyToGalaxy.statusHint().contains("未检测到吉利汽车 App"));
        assertTrue(geelyToGalaxy.statusHint().contains("已安装「吉利银河」App"));

        // 3. Both 吉利银河 and 吉利汽车 are installed, yet 吉利银河 widget provider is missing from AppWidgetManager
        var bothInstalled = WidgetConfigurationPolicy.resolveMissingProviderGuidance(
                BrandConfig.GALAXY, null, true, true);
        assertSame(BrandConfig.GEELY, bothInstalled.switchTarget());
        assertEquals("切换至「吉利汽车」品牌", bothInstalled.switchButtonLabel());
        assertTrue(bothInstalled.statusHint().contains("已安装吉利银河 App 但系统未返回其小组件"));

        // 4. Only 吉利银河 is installed, yet widget provider is missing (e.g. never opened / cloned / frozen)
        var onlyCurrentInstalled = WidgetConfigurationPolicy.resolveMissingProviderGuidance(
                BrandConfig.GALAXY, null, true, false);
        assertNull(onlyCurrentInstalled.switchTarget());
        assertEquals("", onlyCurrentInstalled.switchButtonLabel());
        assertTrue(onlyCurrentInstalled.statusHint().contains("已检测到吉利银河 App，但系统未返回其桌面小组件"));

        // 5. Neither package is visible (uninstalled, privacy/dual-app space, or OEM app-list permission denied)
        var neitherVisible = WidgetConfigurationPolicy.resolveMissingProviderGuidance(
                BrandConfig.GALAXY, null, false, false);
        assertNull(neitherVisible.switchTarget());
        assertTrue(neitherVisible.statusHint().contains("读取应用列表"));
        assertTrue(neitherVisible.statusHint().contains("应用分身/隐私空间"));

        // 6. External brand with UNRECOGNIZED signature preserves strict signature warning
        BrandPack fakeExternalPack = new BrandPack(
                "TESTEXT", "测试品牌", 1, "com.example.car", "com.example.car.Widget",
                100L, "0".repeat(64), "widget_main", "tv_car", List.of(),
                "tv_login", "", List.of(), "", "", "",
                "tv_km", List.of("tv_km"), "", List.of(), List.of(),
                "", List.of(), "", List.of(),
                "", List.of(), "", List.of(),
                "", "tv_time", List.of("tv_time"), false,
                null, null, null, 200, "1.0.0", null, null, "", "a".repeat(64));
        BrandConfig extBrand = new BrandConfig(fakeExternalPack);
        var unrecognized = WidgetConfigurationPolicy.resolveMissingProviderGuidance(
                extBrand, BrandPack.OfficialStatus.UNRECOGNIZED, true, false);
        assertNull(unrecognized.switchTarget());
        assertEquals("检测到签名不符的应用，请安装官方正版测试品牌 App。", unrecognized.statusHint());

        var trustedMissingWidget = WidgetConfigurationPolicy.resolveMissingProviderGuidance(
                extBrand, BrandPack.OfficialStatus.MATCHED, true, false);
        assertNull(trustedMissingWidget.switchTarget());
        assertTrue(trustedMissingWidget.statusHint().contains("未在当前测试品牌 App 中发现对应桌面小组件"));
    }

    @Test public void fallsBackToProfileProvidersOnlyWhenPackageFilteredQueryMisses() {
        int[] fallbackCalls = {0};
        // Fast path: matched directly in per-package provider list without invoking profile-wide fallback
        String fast = WidgetConfigurationPolicy.selectMatchingProvider(
                List.of("other.Provider", "com.geely.galaxy.car.weight.appwidget.WgProviderMiddle"),
                () -> {
                    fallbackCalls[0]++;
                    return List.of("com.geely.galaxy.car.weight.appwidget.WgProviderMiddle");
                },
                "com.geely.galaxy.car.weight.appwidget.WgProviderMiddle"::equals);
        assertEquals("com.geely.galaxy.car.weight.appwidget.WgProviderMiddle", fast);
        assertEquals(0, fallbackCalls[0]);

        // Fallback path: per-package query returned empty on restrictive ROM -> recovers from profile list
        String recovered = WidgetConfigurationPolicy.selectMatchingProvider(
                List.of(),
                () -> {
                    fallbackCalls[0]++;
                    return List.of("com.other.Widget", "com.geely.galaxy.car.weight.appwidget.WgProviderMiddle");
                },
                "com.geely.galaxy.car.weight.appwidget.WgProviderMiddle"::equals);
        assertEquals("com.geely.galaxy.car.weight.appwidget.WgProviderMiddle", recovered);
        assertEquals(1, fallbackCalls[0]);

        // Degrades safely to null if profile enumeration throws SecurityException / RuntimeException
        assertNull(WidgetConfigurationPolicy.selectMatchingProvider(
                List.of(),
                () -> { throw new SecurityException("restricted"); },
                "com.geely.galaxy.car.weight.appwidget.WgProviderMiddle"::equals));
    }

    @Test public void recognizesLegacyRangeOnlyFawvwLayoutsAndIgnoresOtherLayoutsOrBrands() {
        assertTrue(WidgetConfigurationPolicy.isLegacyRangeOnlyFawvwLayout("FAWVW", "mos_love_car_mqb_widget_2x4"));
        assertTrue(WidgetConfigurationPolicy.isLegacyRangeOnlyFawvwLayout("FAWVW", "mos_love_car_meb_widget_2x4"));
        assertTrue(WidgetConfigurationPolicy.isLegacyRangeOnlyFawvwLayout("FAWVW", "mos_love_car_phev_widget_2x4"));

        assertFalse(WidgetConfigurationPolicy.isLegacyRangeOnlyFawvwLayout("FAWVW", "mdk_meb_widget_2x4"));
        assertFalse(WidgetConfigurationPolicy.isLegacyRangeOnlyFawvwLayout("FAWVW", "mos_cea_mqb_widget_2x4"));
        assertFalse(WidgetConfigurationPolicy.isLegacyRangeOnlyFawvwLayout("SVW", "mos_love_car_mqb_widget_2x4"));
        assertFalse(WidgetConfigurationPolicy.isLegacyRangeOnlyFawvwLayout("FAWVW", ""));
        assertFalse(WidgetConfigurationPolicy.isLegacyRangeOnlyFawvwLayout("FAWVW", null));

        assertEquals("legacy_range_only:mos_love_car_mqb_widget_2x4",
                WidgetConfigurationPolicy.unsupportedLegacyCardReason("FAWVW", "mos_love_car_mqb_widget_2x4"));
        assertEquals("当前车辆仅支持旧版续航卡（不含车控按钮）",
                WidgetConfigurationPolicy.unsupportedLegacyCardStatus("FAWVW", "mos_love_car_mqb_widget_2x4"));
        assertEquals(
                "一汽大众当前返回旧代际卡片 mos_love_car_mqb_widget_2x4（仅含续航与健康报告，无远程控车按钮）。请升级或在一汽大众 App 切换新版 MOS CEA / MDK 桌面组件后再试",
                WidgetConfigurationPolicy.unsupportedLegacyCardHint("FAWVW", "mos_love_car_mqb_widget_2x4", "一汽大众"));
        assertEquals("", WidgetConfigurationPolicy.unsupportedLegacyCardReason("FAWVW", "mdk_mqb_widget_2x4"));
        assertEquals("", WidgetConfigurationPolicy.unsupportedLegacyCardStatus("FAWVW", "mdk_mqb_widget_2x4"));
        assertEquals("", WidgetConfigurationPolicy.unsupportedLegacyCardHint("FAWVW", "mdk_mqb_widget_2x4", "一汽大众"));
    }

    @Test public void huaweiHarmonyMissingProviderGuidanceAvoidsNonExistentAppListPermissionAndExplainsContainer() {
        var huaweiMissing = WidgetConfigurationPolicy.resolveMissingProviderGuidance(
                BrandConfig.GALAXY, null, false, false, VendorKeepAlive.RomFamily.HUAWEI_EMUI);
        assertNull(huaweiMissing.switchTarget());
        assertTrue(huaweiMissing.statusHint().contains("未申请「读取应用列表」权限"));
        assertTrue(huaweiMissing.statusHint().contains("HarmonyOS NEXT"));
        assertTrue(huaweiMissing.statusHint().contains("卓易通"));

        var huaweiVisibleNoWidget = WidgetConfigurationPolicy.resolveMissingProviderGuidance(
                BrandConfig.GALAXY, null, true, false, VendorKeepAlive.RomFamily.HUAWEI_EMUI);
        assertTrue(huaweiVisibleNoWidget.statusHint().contains("卓易通"));

        assertEquals("鸿蒙权限与小组件兼容说明",
                WidgetConfigurationPolicy.missingProviderActionLabel(VendorKeepAlive.RomFamily.HUAWEI_EMUI));
        assertEquals("打开应用权限设置",
                WidgetConfigurationPolicy.missingProviderActionLabel(VendorKeepAlive.RomFamily.XIAOMI_HYPEROS));

        String fullGuide = WidgetConfigurationPolicy.harmonyMissingWidgetGuideMessage("吉利银河");
        assertTrue(fullGuide.contains("读取已安装应用列表"));
        assertTrue(fullGuide.contains("ACTION_APPWIDGET_BIND"));
        assertTrue(fullGuide.contains("纯净模式"));
    }

    @Test public void surfacesSnapshotFeedbackGuideOnlyWhenBoundReadyCardHasIncompleteControlRecognition() {
        List<String> mercedesUnrecognized = Arrays.asList(
                "1 待识别", "2 待识别", "3 待识别", "4 待识别", "5 待识别");
        WidgetConfigurationPolicy.IncompleteRecognitionGuide zeroOfFive =
                WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                        true, false, false, false, false, false, false, false, false, false,
                        false, 0, 0, 5,
                        "梅赛德斯-奔驰", "梅赛德斯-奔驰",
                        "功能已同步 · 0/5", mercedesUnrecognized);
        assertTrue(zeroOfFive.visible());
        assertEquals(0, zeroOfFive.recognizedCount());
        assertEquals(5, zeroOfFive.totalSlotCount());
        assertEquals("反馈快照 ›", zeroOfFive.actionLabel());
        assertTrue(zeroOfFive.disarmedZeroReadyHint().contains("梅赛德斯-奔驰 App"));
        assertTrue(zeroOfFive.disarmedZeroReadyHint().contains("反馈快照"));
        assertTrue(WidgetConfigurationPolicy.isIncompleteRecognitionSummary(zeroOfFive.prefillSummary()));
        assertEquals("", FeedbackUploader.validateSummary(zeroOfFive.prefillSummary()));
        assertEquals(Arrays.asList("无按钮或灰显"),
                FeedbackUploader.extractSelectedSymptomTags(
                        zeroOfFive.prefillSummary(),
                        FeedbackUploader.symptomPresetsForCategory(FeedbackUploader.Category.CONTROL)));
        assertTrue(zeroOfFive.prefillSummary().contains("功能已同步 · 0/5"));
        assertTrue(zeroOfFive.prefillSummary().contains("5 待识别"));

        // Partial recognition (3/5 recognized, 2 slots still unrecognized) keeps guide visible
        WidgetConfigurationPolicy.IncompleteRecognitionGuide threeOfFive =
                WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                        true, false, false, false, false, false, false, false, false, false,
                        false, 3, 3, 5,
                        "梅赛德斯-奔驰", "梅赛德斯-奔驰",
                        "功能已同步 · 3/5",
                        Arrays.asList("1 车锁", "2 空调", "3 寻车", "4 待识别", "5 待识别"));
        assertTrue(threeOfFive.visible());
        assertEquals(3, threeOfFive.recognizedCount());

        // Lynk & Co partial auto-recognition (2/4 verified) also exposes snapshot feedback guide
        WidgetConfigurationPolicy.IncompleteRecognitionGuide lynkPartial =
                WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                        true, false, false, false, false, false, false, false, false, false,
                        true, 2, 2, 4,
                        "领克", "领克",
                        "已同步 2/4 个功能",
                        Arrays.asList("车锁", "空调"));
        assertTrue(lynkPartial.visible());
        assertEquals(2, lynkPartial.recognizedCount());
        assertEquals(4, lynkPartial.totalSlotCount());

        // Full recognition (5/5 and Lynk 4/4) hides the guide completely
        assertFalse(WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                true, false, false, false, false, false, false, false, false, false,
                false, 5, 5, 5,
                "梅赛德斯-奔驰", "梅赛德斯-奔驰",
                "功能已同步 · 5/5", Collections.<String>emptyList()).visible());
        assertFalse(WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                true, false, false, false, false, false, false, false, false, false,
                true, 4, 4, 4,
                "领克", "领克",
                "已同步 4 个功能", Arrays.asList("车锁", "车窗", "后备箱", "空调")).visible());

        // Non-anomaly states (no card, read-only, 10-min strict refresh stale, layout pending,
        // unavailable, guest setup, needs configure, legacy range-only card, loading, confirm overlay)
        // must never show false-positive snapshot feedback prompts
        assertFalse(WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                false, false, false, false, false, false, false, false, false, false,
                false, 0, 0, 5, "梅赛德斯-奔驰", "梅赛德斯-奔驰", "", mercedesUnrecognized).visible());
        assertFalse(WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                true, true, false, false, false, false, false, false, false, false,
                false, 0, 0, 5, "梅赛德斯-奔驰", "梅赛德斯-奔驰", "", mercedesUnrecognized).visible());
        assertFalse(WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                true, false, true, false, false, false, false, false, false, false,
                false, 0, 0, 5, "梅赛德斯-奔驰", "梅赛德斯-奔驰", "", mercedesUnrecognized).visible());
        assertFalse(WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                true, false, false, true, false, false, false, false, false, false,
                false, 0, 0, 5, "梅赛德斯-奔驰", "梅赛德斯-奔驰", "", mercedesUnrecognized).visible());
        assertFalse(WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                true, false, false, false, true, false, false, false, false, false,
                false, 0, 0, 5, "梅赛德斯-奔驰", "梅赛德斯-奔驰", "", mercedesUnrecognized).visible());
        assertFalse(WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                true, false, false, false, false, true, false, false, false, false,
                false, 0, 0, 5, "梅赛德斯-奔驰", "梅赛德斯-奔驰", "", mercedesUnrecognized).visible());
        assertFalse(WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                true, false, false, false, false, false, true, false, false, false,
                false, 0, 0, 5, "比亚迪", "比亚迪", "", mercedesUnrecognized).visible());
        assertFalse(WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                true, false, false, false, false, false, false, true, false, false,
                false, 0, 0, 4, "一汽大众", "一汽大众", "", mercedesUnrecognized).visible());
        assertFalse(WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                true, false, false, false, false, false, false, false, true, false,
                false, 0, 0, 5, "梅赛德斯-奔驰", "梅赛德斯-奔驰", "", mercedesUnrecognized).visible());
        assertFalse(WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                true, false, false, false, false, false, false, false, false, true,
                false, 0, 0, 5, "梅赛德斯-奔驰", "梅赛德斯-奔驰", "", mercedesUnrecognized).visible());
    }

    @Test public void controlHeaderWiresBorderlessSnapshotCapsuleBesideMappingStatus() throws Exception {
        Path mainPath = resolvePhoneMainSource("MainActivity.java");
        String mainSrc = new String(Files.readAllBytes(mainPath), StandardCharsets.UTF_8);
        int headerIdx = mainSrc.indexOf("controlHeader.addView(mappingStatus);");
        int capsuleIdx = mainSrc.indexOf("controlHeader.addView(mappingFeedbackAction");
        assertTrue("Expected mappingStatus in controlHeader", headerIdx > 0);
        assertTrue("Expected mappingFeedbackAction beside mappingStatus in controlHeader",
                capsuleIdx > headerIdx);
        assertTrue("Expected openFeedback under Category.CONTROL",
                mainSrc.contains("probeSandbox.openFeedback(FeedbackUploader.Category.CONTROL, prefill)"));

        Path uiKitPath = resolvePhoneMainSource("PhoneUiKit.java");
        String uiKitSrc = new String(Files.readAllBytes(uiKitPath), StandardCharsets.UTF_8);
        assertTrue("Expected borderless squircle(fill, 0, 999) in actionCapsule",
                uiKitSrc.contains("squircle(fill, 0, 999)"));
    }

    @Test public void detectsDisabledOrFrozenOfficialPackageAndWiresOneTapEnableAction() throws Exception {
        BrandPack gwmPack = new BrandPack(
                "GWM", "长城汽车", 3, "com.gwm.fusion", "com.gwm.widgets.MiddleAppWidgetProvider",
                2250L, "3f22fc746f95bb0e3f22fc746f95bb0e3f22fc746f95bb0e3f22fc746f95bb0e",
                "widget_layout_layout_middle", "tv_car", Collections.<String>emptyList(),
                "tv_login", "", Collections.<String>emptyList(), "", "", "",
                "tv_km", Collections.singletonList("tv_km"), "", Collections.<String>emptyList(), Collections.<String>emptyList(),
                "", Collections.<String>emptyList(), "", Collections.<String>emptyList(),
                "", Collections.<String>emptyList(), "", Collections.<String>emptyList(),
                "", "tv_time", Collections.singletonList("tv_time"), false,
                null, null, null, 200, "2.2.5", null, null, "",
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        BrandConfig gwmBrand = new BrandConfig(gwmPack);

        // 1. Trusted external brand disabled/frozen on Xiaomi HyperOS (FB-270101-T4MP / 3H77)
        WidgetConfigurationPolicy.MissingProviderGuidance disabledGwm =
                WidgetConfigurationPolicy.resolveMissingProviderGuidance(
                        gwmBrand,
                        BrandPack.OfficialStatus.MATCHED,
                        true,
                        true,
                        false,
                        VendorKeepAlive.RomFamily.XIAOMI_HYPEROS);
        assertNull(disabledGwm.switchTarget());
        assertEquals("", disabledGwm.switchButtonLabel());
        assertTrue(disabledGwm.statusHint().contains("已被系统停用或冻结"));
        assertTrue(disabledGwm.statusHint().contains("去启用长城汽车 App"));
        assertEquals("去启用长城汽车 App",
                WidgetConfigurationPolicy.missingProviderActionLabel(
                        VendorKeepAlive.RomFamily.XIAOMI_HYPEROS, true, "长城汽车"));
        assertEquals("去启用吉利银河 App",
                WidgetConfigurationPolicy.missingProviderActionLabel(
                        VendorKeepAlive.RomFamily.HUAWEI_EMUI, true, "吉利银河"));

        // 2. Built-in Geely/Galaxy brand disabled while sibling is installed preserves both enable & switch guidance
        WidgetConfigurationPolicy.MissingProviderGuidance disabledGalaxyWithGeely =
                WidgetConfigurationPolicy.resolveMissingProviderGuidance(
                        BrandConfig.GALAXY,
                        null,
                        true,
                        true,
                        true,
                        VendorKeepAlive.RomFamily.XIAOMI_HYPEROS);
        assertSame(BrandConfig.GEELY, disabledGalaxyWithGeely.switchTarget());
        assertEquals("切换至「吉利汽车」品牌", disabledGalaxyWithGeely.switchButtonLabel());
        assertTrue(disabledGalaxyWithGeely.statusHint().contains("吉利银河 App 当前已被系统停用或冻结"));
        assertTrue(disabledGalaxyWithGeely.statusHint().contains("去启用吉利银河 App"));

        // 3. Unrecognized signature still takes precedence even if package is disabled
        WidgetConfigurationPolicy.MissingProviderGuidance disabledUnrecognized =
                WidgetConfigurationPolicy.resolveMissingProviderGuidance(
                        gwmBrand,
                        BrandPack.OfficialStatus.UNRECOGNIZED,
                        true,
                        true,
                        false,
                        VendorKeepAlive.RomFamily.XIAOMI_HYPEROS);
        assertEquals("检测到签名不符的应用，请安装官方正版长城汽车 App。", disabledUnrecognized.statusHint());

        // 4. Diagnostic probe section explicitly flags disabled/frozen official app (启用: false)
        FeedbackDiagnosticProbes.HostKeepAliveHealth host =
                new FeedbackDiagnosticProbes.HostKeepAliveHealth(
                        "小米澎湃 OS", "XIAOMI_HYPEROS", true, 5, false,
                        true, false, true, true, true, true, false,
                        Collections.<FeedbackDiagnosticProbes.HistoricalExitEntry>emptyList());
        FeedbackDiagnosticProbes.TargetOfficialAppHealth disabledTarget =
                new FeedbackDiagnosticProbes.TargetOfficialAppHealth(
                        "com.gwm.fusion", "长城汽车", true, "2.2.5", 2250L, true, false, false);
        String diagSection = FeedbackDiagnosticProbes.formatKeepAliveSection(host, disabledTarget);
        assertTrue(diagSection.contains("启用: false"));
        assertTrue(diagSection.contains("[!] 处于系统停用/冻结态"));

        // 5. Static source guard verifying MainActivity & VendorKeepAlive wire one-tap jump to official package
        Path mainPath = resolvePhoneMainSource("MainActivity.java");
        String mainSrc = new String(Files.readAllBytes(mainPath), StandardCharsets.UTF_8);
        assertTrue("Expected VendorKeepAlive.isPackageDisabled probe in MainActivity",
                mainSrc.contains("VendorKeepAlive.isPackageDisabled(getPackageManager(), app.brand.packageName)"));
        assertTrue("Expected one-tap openPackageApplicationDetails for disabled official app",
                mainSrc.contains("VendorKeepAlive.openPackageApplicationDetails("));

        Path keepAlivePath = resolvePhoneMainSource("VendorKeepAlive.java");
        String keepAliveSrc = new String(Files.readAllBytes(keepAlivePath), StandardCharsets.UTF_8);
        assertTrue("Expected isPackageDisabled checking !info.enabled in VendorKeepAlive",
                keepAliveSrc.contains("static boolean isPackageDisabled(PackageManager pm, String targetPackage)"));
    }

    private static Path resolvePhoneMainSource(String fileName) {
        String[] prefixes = new String[]{
                "src/main/java/com/otrong/carcontrol/phone/",
                "app/src/main/java/com/otrong/carcontrol/phone/",
                "android/app/src/main/java/com/otrong/carcontrol/phone/"
        };
        for (int i = 0; i < prefixes.length; i++) {
            Path candidate = Paths.get(prefixes[i] + fileName);
            if (Files.isRegularFile(candidate)) return candidate;
        }
        throw new IllegalStateException("Unable to locate " + fileName);
    }
}
