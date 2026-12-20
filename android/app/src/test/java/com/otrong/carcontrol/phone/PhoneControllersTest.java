package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class PhoneControllersTest {

    @Test public void homeFeatureParseOrderInsertsNewQuickTilesAfterBluetoothKeyAndRoundTrips() {
        List<HomeFeature> legacyOrder = HomeFeature.parseOrder("voice,bluetooth_key,wearable,logs");
        assertEquals(List.of(
                HomeFeature.VOICE,
                HomeFeature.BLUETOOTH_KEY,
                HomeFeature.QUICK_TILES,
                HomeFeature.WEARABLE,
                HomeFeature.LOGS
        ), legacyOrder);
        assertEquals("voice,bluetooth_key,quick_tiles,wearable,logs",
                HomeFeature.serializeOrder(legacyOrder));
    }

    @Test public void homeFeatureParseOrderDeduplicatesAndIgnoresUnknownKeys() {
        List<HomeFeature> order = HomeFeature.parseOrder("logs,unknown,logs,voice");
        assertEquals(List.of(
                HomeFeature.LOGS,
                HomeFeature.VOICE,
                HomeFeature.BLUETOOTH_KEY,
                HomeFeature.QUICK_TILES,
                HomeFeature.WEARABLE
        ), order);
    }

    @Test public void bluetoothKeyPanelStateLabelExtractsPauseReasonOrFallsBackToScanLabel() {
        assertEquals("未监测", BluetoothKeyPanelController.keyPanelStateLabel(
                MainActivity.KeyStep.READY, false, GalaxyProximity.ScanState.STOPPED, ""));
        assertEquals("监测中 · 平衡扫描", BluetoothKeyPanelController.keyPanelStateLabel(
                MainActivity.KeyStep.MONITORING, true, GalaxyProximity.ScanState.BALANCED, "信号正常"));
        assertEquals("监测中 · 快速扫描", BluetoothKeyPanelController.keyPanelStateLabel(
                MainActivity.KeyStep.MONITORING, true, GalaxyProximity.ScanState.FAST, ""));
        assertEquals("已暂停 · 家庭 Wi-Fi 静默", BluetoothKeyPanelController.keyPanelStateLabel(
                MainActivity.KeyStep.MONITORING, true, GalaxyProximity.ScanState.PAUSED,
                "家庭 Wi-Fi 静默 · 离开后自动恢复\n附加说明"));
    }

    @Test public void wearableTriggerModeButtonLabelReflectsDialogAndLongPressModes() {
        assertEquals("车控触发方式 · 弹框确认", WearableSectionController.triggerModeButtonLabel(false));
        assertEquals("车控触发方式 · 长按触发", WearableSectionController.triggerModeButtonLabel(true));
    }

    @Test public void wearableBatteryOptimizationHintShowsOnlyWhenServiceRunningAndNotExempt() {
        assertTrue(WearableSectionController.shouldShowBatteryOptimizationHint(true, false));
        assertFalse(WearableSectionController.shouldShowBatteryOptimizationHint(true, true));
        assertFalse(WearableSectionController.shouldShowBatteryOptimizationHint(false, false));
        assertFalse(WearableSectionController.shouldShowBatteryOptimizationHint(false, true));
    }

    @Test public void wearDeviceModeMigrationAndChannelIsolation() {
        // Unset preference migrates smoothly from existing persisted device footprints.
        assertEquals(WearDeviceMode.BLUEOS, WearDeviceMode.resolve("", true, false));
        assertEquals(WearDeviceMode.BLUEOS, WearDeviceMode.resolve("", true, true));
        assertEquals(WearDeviceMode.ANDROID_WATCH, WearDeviceMode.resolve("", false, true));
        assertEquals(WearDeviceMode.AUTO, WearDeviceMode.resolve("", false, false));

        // Explicit user selection overrides legacy inferred state.
        assertEquals(WearDeviceMode.XIAOMI_VELA, WearDeviceMode.resolve("vela", true, true));
        assertEquals(WearDeviceMode.ANDROID_WATCH, WearDeviceMode.resolve("android_watch", true, false));
        assertEquals(WearDeviceMode.BLUEOS, WearDeviceMode.resolve("blueos", false, false));
        assertEquals(WearDeviceMode.AUTO, WearDeviceMode.resolve("auto", true, true));

        // BlueOS UI and BLE GATT transport are strictly isolated to BLUEOS mode.
        assertFalse(WearDeviceMode.XIAOMI_VELA.showsBlueOsControls());
        assertFalse(WearDeviceMode.ANDROID_WATCH.showsBlueOsControls());
        assertFalse(WearDeviceMode.AUTO.showsBlueOsControls());
        assertTrue(WearDeviceMode.BLUEOS.showsBlueOsControls());

        assertTrue(WearDeviceMode.XIAOMI_VELA.runsVela());
        assertFalse(WearDeviceMode.XIAOMI_VELA.runsSpp());
        assertFalse(WearDeviceMode.XIAOMI_VELA.runsBlueOs());

        assertFalse(WearDeviceMode.ANDROID_WATCH.runsVela());
        assertTrue(WearDeviceMode.ANDROID_WATCH.runsSpp());
        assertFalse(WearDeviceMode.ANDROID_WATCH.runsBlueOs());
        assertFalse(WearDeviceMode.ANDROID_WATCH.showsVelaBandControls());
        assertTrue(WearDeviceMode.ANDROID_WATCH.showsThemePreview());

        assertFalse(WearDeviceMode.BLUEOS.runsVela());
        assertFalse(WearDeviceMode.BLUEOS.runsSpp());
        assertTrue(WearDeviceMode.BLUEOS.runsBlueOs());
        assertFalse(WearDeviceMode.BLUEOS.showsThemePreview());

        assertEquals("穿戴设备类型 · 安卓手表 APK", WearDeviceMode.buttonLabel(WearDeviceMode.ANDROID_WATCH));
        assertEquals(4, WearDeviceMode.dialogChoiceLabels().length);
    }

    @Test public void configBroadcastCoversVelaSppAndBlueOsBleTransports() {
        assertTrue(WearLink.supportsConfigBroadcast(ModuleRegistry.Wear.VELA));
        assertTrue(WearLink.supportsConfigBroadcast(ModuleRegistry.Wear.SPP));
        assertTrue(WearLink.supportsConfigBroadcast(ModuleRegistry.Wear.BLUEOS_BLE));
    }
}
