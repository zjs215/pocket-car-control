package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class BlueOsDialStudioCarImageUxTest {

    @Test
    public void alignsWearableCarImageCapabilityWithPhoneRasterAssetPolicy() {
        assertFalse(WearDeviceMode.BLUEOS.supportsWearableCarImage());
        assertFalse(WearDeviceMode.ZEPP_OS.supportsWearableCarImage());
        assertTrue(WearDeviceMode.XIAOMI_VELA.supportsWearableCarImage());
        assertTrue(WearDeviceMode.ANDROID_WATCH.supportsWearableCarImage());
        assertTrue(WearDeviceMode.AUTO.supportsWearableCarImage());

        assertFalse(WearDialStudioModel.supportsWearableCarImage(
                WearDeviceMode.BLUEOS, Collections.<String>emptyList()));
        assertFalse(WearDialStudioModel.supportsWearableCarImage(
                WearDeviceMode.BLUEOS, Collections.singletonList("vivo WATCH 5"), false));
        assertTrue(WearDialStudioModel.supportsWearableCarImage(
                WearDeviceMode.BLUEOS, Collections.singletonList("vivo WATCH 5"), true));
        assertTrue(WearDialStudioModel.supportsWearableCarImage(
                WearDeviceMode.AUTO, Collections.singletonList("vivo WATCH 5 · 蓝河蓝牙"), true));

        assertFalse(WearDialStudioModel.supportsWearableCarImage(
                WearDeviceMode.ZEPP_OS, Collections.<String>emptyList()));
        assertFalse(WearDialStudioModel.supportsWearableCarImage(
                WearDeviceMode.ZEPP_OS, Collections.singletonList("Amazfit Balance"), true));
        assertFalse(WearDialStudioModel.supportsWearableCarImage(
                WearDeviceMode.AUTO, Collections.singletonList("vivo WATCH 5 · 蓝河蓝牙")));
        assertFalse(WearDialStudioModel.supportsWearableCarImage(
                WearDeviceMode.AUTO, Collections.singletonList("Amazfit Balance · Zepp")));

        assertTrue(WearDialStudioModel.supportsWearableCarImage(
                WearDeviceMode.AUTO, Collections.singletonList("OPPO Watch 3B60")));
        assertTrue(WearDialStudioModel.supportsWearableCarImage(
                WearDeviceMode.AUTO, Arrays.asList("vivo WATCH 5", "OPPO Watch 3B60")));
    }

    @Test
    public void explainsBlueOsStandardCachedSyncVersusLiteAndLegacyNumericFallback() {
        String blueOsLegacyWearHint = WearDialStudioModel.describeCarModeHint(
                WearDialStudioModel.StudioScope.WEARABLE_DIAL,
                WearDeviceMode.BLUEOS,
                Collections.singletonList("vivo WATCH 5"),
                WearDialConfig.CarMode.AUTO,
                "领克",
                false);
        assertTrue(blueOsLegacyWearHint.contains("vivo 运动健康"));
        assertTrue(blueOsLegacyWearHint.contains("20B"));
        assertTrue(blueOsLegacyWearHint.contains("不下发车图"));
        assertTrue(blueOsLegacyWearHint.contains("仅在手机座舱生效"));

        String blueOsLiteWearHint = WearDialStudioModel.describeCarModeHint(
                WearDialStudioModel.StudioScope.WEARABLE_DIAL,
                WearDeviceMode.BLUEOS,
                Collections.singletonList("vivo WATCH GT"),
                WearDialConfig.CarMode.AUTO,
                "领克",
                false,
                false,
                true);
        assertTrue(blueOsLiteWearHint.contains("Lite 轻量版"));
        assertTrue(blueOsLiteWearHint.contains("不下发车图"));

        String blueOsStandardAutoHint = WearDialStudioModel.describeCarModeHint(
                WearDialStudioModel.StudioScope.WEARABLE_DIAL,
                WearDeviceMode.BLUEOS,
                Collections.singletonList("vivo WATCH 5"),
                WearDialConfig.CarMode.AUTO,
                "领克",
                false,
                true,
                false);
        assertTrue(blueOsStandardAutoHint.contains("vivo 运动健康"));
        assertTrue(blueOsStandardAutoHint.contains("一次性加密缓存"));
        assertTrue(blueOsStandardAutoHint.contains("零蓝牙车图流量"));

        String blueOsStandardCustomHint = WearDialStudioModel.describeCarModeHint(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDeviceMode.BLUEOS,
                Collections.singletonList("vivo WATCH 5"),
                WearDialConfig.CarMode.CUSTOM,
                "领克",
                true,
                true,
                false);
        assertTrue(blueOsStandardCustomHint.contains("手机座舱与蓝河手表同步生效"));

        String blueOsCockpitCustomHint = WearDialStudioModel.describeCarModeHint(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDeviceMode.BLUEOS,
                Collections.singletonList("vivo WATCH 5"),
                WearDialConfig.CarMode.CUSTOM,
                "领克",
                true);
        assertTrue(blueOsCockpitCustomHint.contains("手机座舱实时生效"));
        assertTrue(blueOsCockpitCustomHint.contains("蓝河手表保持纯数字"));
        assertFalse(blueOsCockpitCustomHint.contains("与表盘同步生效"));

        String zeppWearHint = WearDialStudioModel.describeCarModeHint(
                WearDialStudioModel.StudioScope.WEARABLE_DIAL,
                WearDeviceMode.ZEPP_OS,
                Collections.<String>emptyList(),
                WearDialConfig.CarMode.AUTO,
                "领克",
                false);
        assertTrue(zeppWearHint.contains("华米 Zepp 手表"));
        assertTrue(zeppWearHint.contains("不下发车图"));

        assertEquals(
                WearDialStudioModel.PHONE_TO_WEAR_SYNC_HINT,
                WearDialStudioModel.phoneToWearSyncHint(
                        WearDeviceMode.XIAOMI_VELA, Collections.<String>emptyList()));
        assertEquals(
                WearDialStudioModel.describeCarModeHint(WearDialConfig.CarMode.CUSTOM, "领克", true),
                WearDialStudioModel.describeCarModeHint(
                        WearDialStudioModel.StudioScope.WEARABLE_DIAL,
                        WearDeviceMode.ANDROID_WATCH,
                        Collections.singletonList("OPPO Watch"),
                        WearDialConfig.CarMode.CUSTOM,
                        "领克",
                        true));

        String blueOsLegacyBanner = WearDialStudioModel.phoneToWearSyncHint(
                WearDeviceMode.BLUEOS, Collections.<String>emptyList(), false);
        assertTrue(blueOsLegacyBanner.contains("蓝河手表"));
        assertTrue(blueOsLegacyBanner.contains("车图仅在手机座舱生效"));

        String blueOsStandardBanner = WearDialStudioModel.phoneToWearSyncHint(
                WearDeviceMode.BLUEOS, Collections.<String>emptyList(), true);
        assertTrue(blueOsStandardBanner.contains("车图、主指标"));
        assertTrue(blueOsStandardBanner.contains("一次性加密缓存"));
    }

    @Test
    public void computesSinglePageRoundQuickSlotCapacityAcrossLegacyLiteAndCarFetchStandardBlueOs() {
        List<CarAction> actions = Arrays.asList(
                CarAction.LYNK_UNLOCK, CarAction.LYNK_WINDOW, CarAction.LYNK_KJCK, CarAction.LYNK_CCQK);
        boolean legacyOrLiteShowCar = WearDialStudioModel.supportsWearableCarImage(
                WearDeviceMode.BLUEOS, Collections.singletonList("vivo WATCH 5"), false);
        boolean standardCarFetchShowCar = WearDialStudioModel.supportsWearableCarImage(
                WearDeviceMode.BLUEOS, Collections.singletonList("vivo WATCH 5"), true);
        assertFalse(legacyOrLiteShowCar);
        assertTrue(standardCarFetchShowCar);

        int blueOsLegacyQuickCap = WearDialStudioModel.firstScreenQuickSlotCapacity(
                WearDialStudioModel.PreviewFrame.ROUND, false, legacyOrLiteShowCar, true);
        int blueOsStandardQuickCap = WearDialStudioModel.firstScreenQuickSlotCapacity(
                WearDialStudioModel.PreviewFrame.ROUND, false, standardCarFetchShowCar, true);
        assertEquals(3, blueOsLegacyQuickCap);
        assertEquals(2, blueOsStandardQuickCap);

        WearDialStudioModel.DualScreenPreviewSpec legacySpec =
                WearDialStudioModel.compileDualScreenPreviewSpec(
                        BrandConfig.GALAXY,
                        Arrays.asList(CarAction.LOCK, CarAction.FIND, CarAction.TRUNK, CarAction.CLIMATE),
                        Collections.<String>emptySet(),
                        Collections.<String, String>emptyMap(),
                        Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                        WearDeviceMode.BLUEOS,
                        WearDialStudioModel.PreviewFrame.ROUND,
                        false,
                        legacyOrLiteShowCar,
                        true);
        assertEquals(Arrays.asList("车锁", "寻车", "后备箱"), legacySpec.screen1QuickButtons());

        WearDialStudioModel.DualScreenPreviewSpec standardSpec =
                WearDialStudioModel.compileDualScreenPreviewSpec(
                        BrandConfig.GALAXY,
                        Arrays.asList(CarAction.LOCK, CarAction.FIND, CarAction.TRUNK, CarAction.CLIMATE),
                        Collections.<String>emptySet(),
                        Collections.<String, String>emptyMap(),
                        Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                        WearDeviceMode.BLUEOS,
                        WearDialStudioModel.PreviewFrame.ROUND,
                        false,
                        standardCarFetchShowCar,
                        true);
        assertEquals(Arrays.asList("车锁", "寻车"), standardSpec.screen1QuickButtons());
        assertEquals(4, actions.size());
    }
}
