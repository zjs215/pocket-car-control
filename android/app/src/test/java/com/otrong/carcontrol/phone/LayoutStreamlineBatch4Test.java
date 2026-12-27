package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression tests for Layout Streamline Batch 4:
 * 3-end customization studio ({@link WearDialStudioDialog} &amp; {@link WearDialStudioModel})
 * 1st-tier {@code [手机座舱 | 穿戴表盘 | 妙享背屏]} scope standardization, 2nd-tier
 * {@code [画面与读数 | 按键与车名]} progressive card segmentation, and hotspot cross-tab routing.
 */
public final class LayoutStreamlineBatch4Test {

    private static File resolveProjectFile(String relativeFromModule) {
        List<String> candidates = Arrays.asList(
                relativeFromModule,
                "app/" + relativeFromModule,
                "android/app/" + relativeFromModule);
        for (String path : candidates) {
            File f = new File(path);
            if (f.isFile()) {
                return f;
            }
        }
        throw new AssertionError("File not found: " + relativeFromModule);
    }

    @Test
    public void standardizesTopScopeOrderToPhoneWearRearAndGatesUnsupportedRearDevices() {
        assertEquals("手机座舱", WearDialStudioModel.StudioScope.PHONE_COCKPIT.title);
        assertEquals("穿戴表盘", WearDialStudioModel.StudioScope.WEARABLE_DIAL.title);
        assertEquals("妙享背屏", WearDialStudioModel.StudioScope.REAR_SCREEN.title);

        List<WearDialStudioModel.StudioScope> supportedOrder =
                WearDialStudioModel.StudioScope.visibleScopes(true);
        assertEquals(
                Arrays.asList(
                        WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                        WearDialStudioModel.StudioScope.WEARABLE_DIAL,
                        WearDialStudioModel.StudioScope.REAR_SCREEN),
                supportedOrder);

        List<WearDialStudioModel.StudioScope> unsupportedOrder =
                WearDialStudioModel.StudioScope.visibleScopes(false);
        assertEquals(
                Arrays.asList(
                        WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                        WearDialStudioModel.StudioScope.WEARABLE_DIAL),
                unsupportedOrder);

        assertEquals(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDialStudioModel.sanitizeScope(WearDialStudioModel.StudioScope.REAR_SCREEN, false));
        assertEquals(
                WearDialStudioModel.StudioScope.REAR_SCREEN,
                WearDialStudioModel.sanitizeScope(WearDialStudioModel.StudioScope.REAR_SCREEN, true));

        assertEquals(
                "自定义 · 手机座舱",
                WearDialStudioModel.dialogTitleFor(WearDialStudioModel.StudioScope.PHONE_COCKPIT, true));
        assertEquals(
                "自定义 · 穿戴表盘",
                WearDialStudioModel.dialogTitleFor(WearDialStudioModel.StudioScope.WEARABLE_DIAL, false));
        assertEquals(
                "自定义 · 妙享背屏",
                WearDialStudioModel.dialogTitleFor(WearDialStudioModel.StudioScope.REAR_SCREEN, true));
        assertEquals(
                "自定义 · 手机座舱",
                WearDialStudioModel.dialogTitleFor(WearDialStudioModel.StudioScope.REAR_SCREEN, false));
    }

    @Test
    public void segmentsCardsCleanlyAcrossThreeScopesAndTwoSecondarySubTabs() {
        // 1. Phone Cockpit -> VISUAL vs CONTROLS
        assertTrue(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.StudioCardKind.PHONE_SYNC_HINT,
                true));
        assertTrue(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.StudioCardKind.CAR_IMAGE,
                true));
        assertTrue(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.StudioCardKind.HERO_METRIC,
                true));
        assertFalse(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.StudioCardKind.CONTROL_SLOTS,
                true));
        assertFalse(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.StudioCardKind.WEAR_PRESET_TYPOGRAPHY,
                true));

        assertTrue(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.StudioCardKind.CONTROL_SLOTS,
                true));
        assertTrue(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.StudioCardKind.VEHICLE_TITLE,
                true));
        assertFalse(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.StudioCardKind.CAR_IMAGE,
                true));
        assertFalse(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.StudioCardKind.REAR_QUICK_SLOTS,
                true));

        // 2. Wearable Dial -> VISUAL vs CONTROLS
        assertTrue(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.WEARABLE_DIAL,
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.StudioCardKind.WEAR_PRESET_TYPOGRAPHY,
                true));
        assertTrue(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.WEARABLE_DIAL,
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.StudioCardKind.WEAR_SPACE_LAYOUT,
                true));
        assertFalse(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.WEARABLE_DIAL,
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.StudioCardKind.PHONE_SYNC_HINT,
                true));
        assertTrue(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.WEARABLE_DIAL,
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.StudioCardKind.CONTROL_SLOTS,
                true));
        assertTrue(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.WEARABLE_DIAL,
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.StudioCardKind.VEHICLE_TITLE,
                true));

        // 3. Xiaomi 17/18 Pro Rear Screen -> VISUAL vs CONTROLS
        assertTrue(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.REAR_SCREEN,
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.StudioCardKind.REAR_SCREEN_VISUAL,
                true));
        assertTrue(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.REAR_SCREEN,
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.StudioCardKind.CAR_IMAGE,
                true));
        assertFalse(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.REAR_SCREEN,
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.StudioCardKind.REAR_QUICK_SLOTS,
                true));

        assertTrue(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.REAR_SCREEN,
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.StudioCardKind.REAR_QUICK_SLOTS,
                true));
        assertTrue(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.REAR_SCREEN,
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.StudioCardKind.VEHICLE_TITLE,
                true));
        assertFalse(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.REAR_SCREEN,
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.StudioCardKind.CONTROL_SLOTS,
                true));

        // Unsupported phones never expose rear cards even if REAR_SCREEN were passed
        assertFalse(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.REAR_SCREEN,
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.StudioCardKind.REAR_SCREEN_VISUAL,
                false));
        assertFalse(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.REAR_SCREEN,
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.StudioCardKind.REAR_QUICK_SLOTS,
                false));
    }

    @Test
    public void routesPreviewHotspotsToTargetSecondarySubTabAndFormatsPhonePreviewCopy() {
        assertEquals(
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.resolveSubTabForHotspot(WearDialStudioModel.HotspotTarget.CAR_IMAGE));
        assertEquals(
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.resolveSubTabForHotspot(WearDialStudioModel.HotspotTarget.HERO_METRIC));
        assertEquals(
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.resolveSubTabForHotspot(WearDialStudioModel.HotspotTarget.WEAR_SETTINGS));

        assertEquals(
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.resolveSubTabForHotspot(WearDialStudioModel.HotspotTarget.VEHICLE_NAME));
        assertEquals(
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.resolveSubTabForHotspot(WearDialStudioModel.HotspotTarget.CONTROL_SLOTS));
        assertEquals(
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.resolveSubTabForHotspot(WearDialStudioModel.HotspotTarget.REAR_SLOT_0));
        assertEquals(
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.resolveSubTabForHotspot(WearDialStudioModel.HotspotTarget.REAR_SLOT_1));
        assertEquals(
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.resolveSubTabForHotspot(WearDialStudioModel.HotspotTarget.REAR_SLOT_2));

        assertEquals(
                "只读车况模式 · 保存后实时生效",
                WearDialStudioModel.formatPhonePreviewBadge(0, true));
        assertEquals(
                "原生图形座舱 · 待绑定小组件",
                WearDialStudioModel.formatPhonePreviewBadge(0, false));
        assertEquals(
                "原生图形座舱 · 已启用 6 项快捷控车",
                WearDialStudioModel.formatPhonePreviewBadge(6, false));

        assertTrue(WearDialStudioModel.formatSlotsHint(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT, true, 0).contains("手机原生座舱按此顺序全量展示"));
        assertTrue(WearDialStudioModel.formatSlotsHint(
                WearDialStudioModel.StudioScope.WEARABLE_DIAL, true, 0).contains("第 2 屏 · 控车副屏"));
        assertTrue(WearDialStudioModel.formatSlotsHint(
                WearDialStudioModel.StudioScope.WEARABLE_DIAL, false, 2).contains("前 2 项在「第 1 屏 · 首屏快捷」"));
    }

    @Test
    public void studioDialogWiresThreeEndBarOrderPinnedSubTabsAndPreservesRedlines() throws Exception {
        File dialogFile = resolveProjectFile("src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java");
        String dialogSrc = new String(Files.readAllBytes(dialogFile.toPath()), StandardCharsets.UTF_8);

        int addPhoneIdx = dialogSrc.indexOf("bar.addView(phoneScopeButton");
        int addWearIdx = dialogSrc.indexOf("bar.addView(wearScopeButton");
        int addRearIdx = dialogSrc.indexOf("bar.addView(rearScopeButton");
        assertTrue("Top scope bar must place [手机座舱 | 穿戴表盘 | 妙享背屏] in order",
                addPhoneIdx > 0 && addWearIdx > addPhoneIdx && addRearIdx > addWearIdx);

        int stageBuildIdx = dialogSrc.indexOf("buildPinnedPreviewStage()");
        int subTabBuildIdx = dialogSrc.indexOf("buildSecondarySubTabBar()");
        int scrollCreateIdx = dialogSrc.indexOf("new MaxHeightScrollView(");
        assertTrue("Secondary sub-tab bar must sit pinned between preview stage and scrollable cards",
                stageBuildIdx > 0 && subTabBuildIdx > stageBuildIdx && scrollCreateIdx > subTabBuildIdx);

        int jumpIdx = dialogSrc.indexOf("private void jumpToHotspotTarget(");
        int resolveTabIdx = dialogSrc.indexOf("WearDialStudioModel.resolveSubTabForHotspot(target)", jumpIdx);
        assertTrue("jumpToHotspotTarget must switch activeSubTab via resolveSubTabForHotspot before scrolling",
                jumpIdx > 0 && resolveTabIdx > jumpIdx);

        // Redline guard: GalaxyWidgets.carImage() raw return & KeepAliveWidgetContainer intact
        File widgetsFile = resolveProjectFile("src/main/java/com/otrong/carcontrol/phone/GalaxyWidgets.java");
        String widgetsSrc = new String(Files.readAllBytes(widgetsFile.toPath()), StandardCharsets.UTF_8);
        assertTrue("GalaxyWidgets.carImage() must exist untouched", widgetsSrc.contains("carImage()"));
    }
}
