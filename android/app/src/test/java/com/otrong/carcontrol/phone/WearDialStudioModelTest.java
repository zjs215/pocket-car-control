package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class WearDialStudioModelTest {

    @Test
    public void routesDefaultPreviewFrameByEntrySourceAndClarifiesViewportCaption() {
        assertEquals(
                WearDialStudioModel.PreviewFrame.PHONE_COCKPIT,
                WearDialStudioModel.PreviewFrame.defaultFor(
                        WearDialStudioModel.EntrySource.COCKPIT, WearDeviceMode.ANDROID_WATCH));
        assertEquals(
                WearDialStudioModel.PreviewFrame.PHONE_COCKPIT,
                WearDialStudioModel.PreviewFrame.defaultFor(
                        WearDialStudioModel.EntrySource.COCKPIT, WearDeviceMode.XIAOMI_VELA));

        assertEquals(
                WearDialStudioModel.PreviewFrame.RECT,
                WearDialStudioModel.PreviewFrame.defaultFor(
                        WearDialStudioModel.EntrySource.WEARABLE, WearDeviceMode.XIAOMI_VELA));
        assertEquals(
                WearDialStudioModel.PreviewFrame.ROUND,
                WearDialStudioModel.PreviewFrame.defaultFor(
                        WearDialStudioModel.EntrySource.WEARABLE, WearDeviceMode.ANDROID_WATCH));
        assertEquals(
                WearDialStudioModel.PreviewFrame.ROUND,
                WearDialStudioModel.PreviewFrame.defaultFor(
                        WearDialStudioModel.EntrySource.WEARABLE, WearDeviceMode.BLUEOS));
        assertEquals(
                WearDialStudioModel.PreviewFrame.ROUND,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.HUAWEI, List.of("HUAWEI WATCH GT 6 · 华为运动健康")));
        assertEquals(
                WearDialStudioModel.PreviewFrame.SQUARE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.HUAWEI, List.of("HUAWEI WATCH FIT 4 · 华为运动健康")));
        assertEquals(
                WearDialStudioModel.PreviewFrame.SQUARE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.BLUEOS, List.of("vivo WATCH GT")));

        assertTrue(WearDialStudioModel.PreviewFrame.PHONE_COCKPIT.viewportCaption().contains("手机原生座舱"));
        assertTrue(WearDialStudioModel.PreviewFrame.ROUND.viewportCaption().contains("表端按真机屏幕自动适配"));
    }

    @Test
    public void eliminatesRawLynkCcqkKjckLeakAndSkipsPhantomFourthSlotOnThreeSlotLynkCard() {
        for (CarAction action : List.of(
                CarAction.LYNK_UNLOCK, CarAction.LYNK_WINDOW, CarAction.LYNK_KJCK, CarAction.LYNK_CCQK)) {
            String lower = action.label.toLowerCase();
            assertFalse("Must never expose internal kjck slug: " + action.label, lower.contains("kjck"));
            assertFalse("Must never expose internal ccqk slug: " + action.label, lower.contains("ccqk"));
        }

        // Case 1: Bound 3-slot Lynk 03 widget (车窗 / 寻车 / 解锁) -> must NOT inject phantom 4th LYNK_CCQK
        Map<CarAction, BrandAdapter.Control> threeSlotLynk = new LinkedHashMap<>();
        threeSlotLynk.put(CarAction.LYNK_WINDOW, new BrandAdapter.Control(null, "", "", "车窗"));
        threeSlotLynk.put(CarAction.LYNK_KJCK, new BrandAdapter.Control(null, "", "", "寻车"));
        threeSlotLynk.put(CarAction.LYNK_UNLOCK, new BrandAdapter.Control(null, "", "", "解锁"));

        List<CarAction> discovered = WearDialConfig.candidateActions(
                BrandConfig.LYNKCO, threeSlotLynk, null, WearDialConfig.BrandProfile.DEFAULT);
        assertEquals(
                List.of(CarAction.LYNK_WINDOW, CarAction.LYNK_KJCK, CarAction.LYNK_UNLOCK),
                discovered);

        List<String> previewLabels = WearDialStudioModel.buildPreviewButtonLabels(
                BrandConfig.LYNKCO,
                discovered,
                Set.of(),
                Map.of(),
                threeSlotLynk,
                WearDialStudioModel.PreviewFrame.ROUND);
        assertEquals(List.of("车窗", "寻车", "解锁"), previewLabels);

        // Case 2: 4th slot visible in widget XML as unknown/unverified -> skipped in preview, clean label in list
        Map<CarAction, BrandAdapter.Control> withUnverifiedFourth = new LinkedHashMap<>(threeSlotLynk);
        withUnverifiedFourth.put(CarAction.LYNK_CCQK,
                new BrandAdapter.Control(null, "状态未知", "unknown", ""));
        List<CarAction> fourCandidates = WearDialConfig.candidateActions(
                BrandConfig.LYNKCO, withUnverifiedFourth, null, WearDialConfig.BrandProfile.DEFAULT);
        assertEquals(4, fourCandidates.size());
        assertEquals(
                List.of("车窗", "寻车", "解锁"),
                WearDialStudioModel.buildPreviewButtonLabels(
                        BrandConfig.LYNKCO,
                        fourCandidates,
                        Set.of(),
                        Map.of(),
                        withUnverifiedFourth,
                        WearDialStudioModel.PreviewFrame.PHONE_COCKPIT));
        String fourthRowTitle = WearDialStudioModel.formatSlotRowTitle(
                BrandConfig.LYNKCO, CarAction.LYNK_CCQK, withUnverifiedFourth, Map.of("lynk_ccqk", "尾门"), false);
        assertEquals("槽位 4 · 待标记识别", fourthRowTitle);
        assertFalse(fourthRowTitle.toLowerCase().contains("ccqk"));

        // Case 3: Unbound Lynk fallback -> all 4 unverified, preview renders clean "待标记" without ccqk/kjck
        List<CarAction> unboundFallback = WearDialConfig.candidateActions(
                BrandConfig.LYNKCO, Map.of(), null, WearDialConfig.BrandProfile.DEFAULT);
        assertEquals(4, unboundFallback.size());
        List<String> unboundPreview = WearDialStudioModel.buildPreviewButtonLabels(
                BrandConfig.LYNKCO, unboundFallback, Set.of(), Map.of(), Map.of(),
                WearDialStudioModel.PreviewFrame.ROUND);
        for (String btn : unboundPreview) {
            assertEquals("待标记", btn);
        }

        // Placeholder tokens cannot be saved as custom short names
        assertEquals("", WearDialConfig.normalizeCustomLabel("ccqk"));
        assertEquals("", WearDialConfig.normalizeCustomLabel("kjck"));
        assertEquals("", WearDialConfig.normalizeCustomLabel("槽位 4"));
        assertEquals("", WearDialConfig.normalizeCustomLabel("待识别"));
        assertEquals("", WearDialConfig.normalizeCustomLabel("待标记"));
    }

    @Test
    public void matchesActivePresetLiveAndPreservesCustomAlbumCarImageAcrossPresets() {
        assertEquals(
                WearDialConfig.Preset.CLASSIC,
                WearDialStudioModel.matchingPreset(
                        WearDialConfig.TextScale.MEDIUM,
                        WearDialConfig.CarMode.AUTO,
                        WearDialConfig.HeroMetric.AUTO,
                        true,
                        true,
                        false));
        // Custom album car image with classic typography/bars also highlights CLASSIC preset
        assertEquals(
                WearDialConfig.Preset.CLASSIC,
                WearDialStudioModel.matchingPreset(
                        WearDialConfig.TextScale.MEDIUM,
                        WearDialConfig.CarMode.CUSTOM,
                        WearDialConfig.HeroMetric.AUTO,
                        true,
                        true,
                        false));
        assertEquals(
                WearDialConfig.Preset.BIG_NUMERAL,
                WearDialStudioModel.matchingPreset(
                        WearDialConfig.TextScale.LARGE,
                        WearDialConfig.CarMode.OFF,
                        WearDialConfig.HeroMetric.AUTO,
                        true,
                        true,
                        true));
        assertEquals(
                WearDialConfig.Preset.COMPACT_KEYS,
                WearDialStudioModel.matchingPreset(
                        WearDialConfig.TextScale.MEDIUM,
                        WearDialConfig.CarMode.OFF,
                        WearDialConfig.HeroMetric.AUTO,
                        false,
                        false,
                        true));
        assertNull(WearDialStudioModel.matchingPreset(
                WearDialConfig.TextScale.SMALL,
                WearDialConfig.CarMode.AUTO,
                WearDialConfig.HeroMetric.AUTO,
                true,
                true,
                false));
        assertEquals("当前：自定义组合", WearDialStudioModel.presetStatusText(null));
        assertEquals("当前：经典图文", WearDialStudioModel.presetStatusText(WearDialConfig.Preset.CLASSIC));

        // Switching BIG_NUMERAL -> CLASSIC when a custom car photo exists restores CUSTOM instead of clobbering to AUTO
        WearDialConfig.Snapshot bigSnap = WearDialConfig.Snapshot.DEFAULT.applyPreset(WearDialConfig.Preset.BIG_NUMERAL);
        assertEquals(WearDialConfig.CarMode.OFF, bigSnap.brandProfile().carMode());

        WearDialConfig.Snapshot restoredWithCustom = WearDialStudioModel.applyPresetPreservingCustomCar(
                bigSnap, WearDialConfig.Preset.CLASSIC, true);
        assertEquals(WearDialConfig.CarMode.CUSTOM, restoredWithCustom.brandProfile().carMode());
        assertEquals(WearDialConfig.TextScale.MEDIUM, restoredWithCustom.textScale());

        WearDialConfig.Snapshot restoredWithoutCustom = WearDialStudioModel.applyPresetPreservingCustomCar(
                bigSnap, WearDialConfig.Preset.CLASSIC, false);
        assertEquals(WearDialConfig.CarMode.AUTO, restoredWithoutCustom.brandProfile().carMode());
    }

    @Test
    public void filtersFuelHeroMetricForTwoWheelAndFormatsMultiEndSyncReceipts() {
        List<WearDialConfig.HeroMetric> carMetrics = WearDialStudioModel.availableHeroMetrics(VehicleType.CAR);
        assertEquals(5, carMetrics.size());
        assertTrue(carMetrics.contains(WearDialConfig.HeroMetric.FUEL_KM));

        List<WearDialConfig.HeroMetric> twoWheelMetrics = WearDialStudioModel.availableHeroMetrics(VehicleType.TWO_WHEEL);
        assertEquals(4, twoWheelMetrics.size());
        assertFalse(twoWheelMetrics.contains(WearDialConfig.HeroMetric.FUEL_KM));
        assertEquals(
                WearDialConfig.HeroMetric.AUTO,
                WearDialStudioModel.sanitizeHeroMetric(WearDialConfig.HeroMetric.FUEL_KM, VehicleType.TWO_WHEEL));

        assertEquals("官方车图", WearDialStudioModel.carModeSegmentLabel(WearDialConfig.CarMode.AUTO));
        assertEquals("相册爱车", WearDialStudioModel.carModeSegmentLabel(WearDialConfig.CarMode.CUSTOM));
        assertEquals("无车图", WearDialStudioModel.carModeSegmentLabel(WearDialConfig.CarMode.OFF));

        // Draft default check
        List<CarAction> defaultOrder = List.of(CarAction.LOCK, CarAction.CLIMATE);
        assertTrue(WearDialStudioModel.isDraftAtDefault(
                WearDialConfig.TextScale.MEDIUM,
                WearDialConfig.CarMode.AUTO,
                WearDialConfig.HeroMetric.AUTO,
                true, true, false, true,
                defaultOrder, defaultOrder, Set.of(), Map.of()));
        assertFalse(WearDialStudioModel.isDraftAtDefault(
                WearDialConfig.TextScale.MEDIUM,
                WearDialConfig.CarMode.AUTO,
                WearDialConfig.HeroMetric.AUTO,
                true, true, false, true,
                List.of(CarAction.CLIMATE, CarAction.LOCK), defaultOrder, Set.of(), Map.of()));

        // Online vs offline sync badges & save receipts
        assertEquals(
                "座舱实时生效 · 表端在线（Xiaomi Smart Band…）",
                WearDialStudioModel.formatOnlineSyncBadge(List.of("Xiaomi Smart Band 9 Pro"), true));
        assertEquals(
                "已保存，已同步至手机座舱与 Xiaomi Watch S4",
                WearDialStudioModel.buildSaveReceipt(List.of("Xiaomi Watch S4"), true));
        assertEquals(
                "已保存至手机座舱（穿戴设备连接后自动同步）",
                WearDialStudioModel.buildSaveReceipt(List.of(), false));
    }

    @Test
    public void separatesPhoneAndWearableStudioScopesAndCompilesSideBySideDualScreenPreview() {
        assertEquals(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDialStudioModel.StudioScope.defaultFor(WearDialStudioModel.EntrySource.COCKPIT));
        assertEquals(
                WearDialStudioModel.StudioScope.WEARABLE_DIAL,
                WearDialStudioModel.StudioScope.defaultFor(WearDialStudioModel.EntrySource.WEARABLE));

        // Auto-matches connected wearable device form factor (e.g. Mi Band 10 Pro -> RECT)
        assertEquals(
                WearDialStudioModel.PreviewFrame.RECT,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.AUTO, List.of("小米手环10 Pro · 小米运动健康")));
        assertEquals(
                WearDialStudioModel.PreviewFrame.SQUARE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.XIAOMI_VELA, List.of("REDMI Watch 6")));
        assertEquals(
                WearDialStudioModel.PreviewFrame.ROUND,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.XIAOMI_VELA, List.of("Xiaomi Watch S4")));
        assertEquals(4, WearDialStudioModel.PreviewFrame.wearableBezels().size());

        List<CarAction> galaxyActions = List.of(
                CarAction.LOCK, CarAction.FIND, CarAction.PURIFY, CarAction.TRUNK, CarAction.CLIMATE, CarAction.WINDOW_VENT);

        // 1. Dual-page mode (twoPage = true): Screen 1 is pure telemetry (0 buttons), Screen 2 holds top 5 controls
        WearDialStudioModel.DualScreenPreviewSpec twoPageSpec =
                WearDialStudioModel.compileDualScreenPreviewSpec(
                        BrandConfig.GALAXY,
                        galaxyActions,
                        Set.of(),
                        Map.of(),
                        Map.of(),
                        WearDeviceMode.XIAOMI_VELA,
                        WearDialStudioModel.PreviewFrame.RECT,
                        true,
                        true,
                        true);
        assertTrue(twoPageSpec.twoPageLayout());
        assertEquals("第 1 屏 · 车况主屏", twoPageSpec.screen1Title());
        assertEquals("第 2 屏 · 车控副屏", twoPageSpec.screen2Title());
        assertTrue(twoPageSpec.screen1QuickButtons().isEmpty());
        assertEquals(List.of("车锁", "寻车", "净化", "后备箱", "空调"), twoPageSpec.screen2ControlButtons());

        int twoPageQuickCap = WearDialStudioModel.firstScreenQuickSlotCapacity(
                WearDialStudioModel.PreviewFrame.RECT, true, true, true);
        assertEquals(0, twoPageQuickCap);
        assertEquals(
                WearDialStudioModel.SlotScreenGroup.WEAR_SCREEN_2_CONTROLS,
                WearDialStudioModel.classifySlotScreenGroup(true, 1, twoPageQuickCap));
        assertEquals(
                WearDialStudioModel.SlotScreenGroup.PHONE_COCKPIT_ONLY,
                WearDialStudioModel.classifySlotScreenGroup(true, 6, twoPageQuickCap));

        // 2. Single-page scroll mode (twoPage = false): Screen 1 shows first 2 quick buttons, Screen 2 shows remaining 3..5
        WearDialStudioModel.DualScreenPreviewSpec singleScrollSpec =
                WearDialStudioModel.compileDualScreenPreviewSpec(
                        BrandConfig.GALAXY,
                        galaxyActions,
                        Set.of(),
                        Map.of(),
                        Map.of(),
                        WearDeviceMode.XIAOMI_VELA,
                        WearDialStudioModel.PreviewFrame.RECT,
                        false,
                        true,
                        true);
        assertFalse(singleScrollSpec.twoPageLayout());
        assertEquals(List.of("车锁", "寻车"), singleScrollSpec.screen1QuickButtons());
        assertEquals(List.of("净化", "后备箱", "空调"), singleScrollSpec.screen2ControlButtons());

        int singleQuickCap = WearDialStudioModel.firstScreenQuickSlotCapacity(
                WearDialStudioModel.PreviewFrame.RECT, false, true, true);
        assertEquals(2, singleQuickCap);
        assertEquals(
                WearDialStudioModel.SlotScreenGroup.WEAR_SCREEN_1_QUICK,
                WearDialStudioModel.classifySlotScreenGroup(true, 2, singleQuickCap));
        assertEquals(
                WearDialStudioModel.SlotScreenGroup.WEAR_SCREEN_2_CONTROLS,
                WearDialStudioModel.classifySlotScreenGroup(true, 3, singleQuickCap));
    }
}
