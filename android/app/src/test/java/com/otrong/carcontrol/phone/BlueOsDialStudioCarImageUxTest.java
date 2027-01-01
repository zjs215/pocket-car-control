package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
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
                WearDeviceMode.ZEPP_OS, Collections.<String>emptyList()));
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
    public void explainsBlueOsAndZeppNumericDialBehaviorWithoutBreakingVelaOrAndroidWatchCopy() {
        String blueOsWearHint = WearDialStudioModel.describeCarModeHint(
                WearDialStudioModel.StudioScope.WEARABLE_DIAL,
                WearDeviceMode.BLUEOS,
                Collections.singletonList("vivo WATCH 5"),
                WearDialConfig.CarMode.AUTO,
                "领克",
                false);
        assertTrue(blueOsWearHint.contains("vivo 运动健康"));
        assertTrue(blueOsWearHint.contains("20B"));
        assertTrue(blueOsWearHint.contains("不下发车图"));
        assertTrue(blueOsWearHint.contains("仅在手机座舱生效"));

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

        // Vela & Android Watch retain existing sync hints verbatim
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

        String blueOsSyncBanner = WearDialStudioModel.phoneToWearSyncHint(
                WearDeviceMode.BLUEOS, Collections.<String>emptyList());
        assertTrue(blueOsSyncBanner.contains("蓝河手表"));
        assertTrue(blueOsSyncBanner.contains("车图仅在手机座舱生效"));
    }

    @Test
    public void computesSinglePageRoundQuickSlotCapacityWithoutCarImageOnBlueOs() {
        List<CarAction> actions = Arrays.asList(
                CarAction.LYNK_UNLOCK, CarAction.LYNK_WINDOW, CarAction.LYNK_KJCK, CarAction.LYNK_CCQK);
        boolean wearShowCarOnBlueOs = WearDialStudioModel.supportsWearableCarImage(
                WearDeviceMode.BLUEOS, Collections.singletonList("vivo WATCH 5"));
        assertFalse(wearShowCarOnBlueOs);

        int blueOsQuickCap = WearDialStudioModel.firstScreenQuickSlotCapacity(
                WearDialStudioModel.PreviewFrame.ROUND, false, wearShowCarOnBlueOs, true);
        int rasterWatchQuickCap = WearDialStudioModel.firstScreenQuickSlotCapacity(
                WearDialStudioModel.PreviewFrame.ROUND, false, true, true);
        assertEquals(3, blueOsQuickCap);
        assertEquals(2, rasterWatchQuickCap);

        WearDialStudioModel.DualScreenPreviewSpec spec =
                WearDialStudioModel.compileDualScreenPreviewSpec(
                        BrandConfig.GALAXY,
                        Arrays.asList(CarAction.LOCK, CarAction.FIND, CarAction.TRUNK, CarAction.CLIMATE),
                        Collections.<String>emptySet(),
                        Collections.<String, String>emptyMap(),
                        Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                        WearDeviceMode.BLUEOS,
                        WearDialStudioModel.PreviewFrame.ROUND,
                        false,
                        wearShowCarOnBlueOs,
                        true);
        assertEquals(Arrays.asList("车锁", "寻车", "后备箱"), spec.screen1QuickButtons());
        assertEquals(4, actions.size());
    }

    @Test
    public void blueOsWireStateStripsCarImageFieldsAndToleratesLegacyWatchCarFetchHello() throws Exception {
        // Legacy 1.1.6-1.1.8 watch sending carFetch=true in hello must decode cleanly without error.
        BandMessage legacyHello = BandMessage.decode(
                "{\"v\":1,\"id\":\"hello_legacy_1\",\"type\":\"hello\",\"bandApp\":\"1.1.8\",\"screen\":\"round\",\"carFetch\":true}"
                        .getBytes(StandardCharsets.UTF_8));
        assertNotNull(legacyHello);
        assertEquals("hello", legacyHello.type());
        assertEquals("1.1.8", legacyHello.bandApp());
        assertFalse(legacyHello.lite());
        assertEquals("round", legacyHello.screenForm());

        JSONObject helloReply = WearWireState.applyBlueOsHelloFields(
                new JSONObject().put("id", "hello_legacy_1").put("type", "hello-reply"),
                null,
                null,
                false);
        JSONArray features = helloReply.getJSONArray("features");
        for (int i = 0; i < features.length(); i++) {
            assertFalse("BlueOS hello-reply must never advertise car_fetch",
                    "car_fetch".equals(features.getString(i)));
            assertFalse("BlueOS hello-reply must never advertise car_image",
                    "car_image".equals(features.getString(i)));
        }

        JSONObject stateReply = WearWireState.applyBlueOsStateFields(
                new JSONObject()
                        .put("status", "ready")
                        .put("carImageHash", "a1b2c3d4e5f6")
                        .put("carImageChunks", 12)
                        .put("carCropHash", "f6e5d4c3b2a1")
                        .put("carCropChunks", 6)
                        .put("noCarImage", false)
                        .put("actionIcons", new JSONObject()),
                null,
                null);
        assertFalse(stateReply.has("carImageHash"));
        assertFalse(stateReply.has("carImageChunks"));
        assertFalse(stateReply.has("carCropHash"));
        assertFalse(stateReply.has("carCropChunks"));
        assertFalse(stateReply.has("noCarImage"));
        assertFalse(stateReply.has("actionIcons"));
    }
}
