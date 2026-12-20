package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;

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
}
