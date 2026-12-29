package com.otrong.carcontrol.phone;

import android.Manifest;

import com.otrong.carcontrol.appearance.ThemeConfig;
import com.otrong.carcontrol.appearance.WearThemeSync;

import org.json.JSONObject;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class PhoneControllersTest {

    @Test public void homeFeatureParseOrderInsertsNfcAndQuickTilesAfterBluetoothKeyAndRoundTrips() {
        List<HomeFeature> legacyOrder = HomeFeature.parseOrder("voice,bluetooth_key,wearable,logs");
        assertEquals(java.util.Arrays.asList(
                HomeFeature.VOICE,
                HomeFeature.BLUETOOTH_KEY,
                HomeFeature.NFC_AUTOMATION,
                HomeFeature.QUICK_TILES,
                HomeFeature.WEARABLE,
                HomeFeature.LOGS
        ), legacyOrder);
        assertEquals("voice,bluetooth_key,nfc_automation,quick_tiles,wearable,logs",
                HomeFeature.serializeOrder(legacyOrder));
    }

    @Test public void homeFeatureParseOrderDeduplicatesAndIgnoresUnknownKeys() {
        List<HomeFeature> order = HomeFeature.parseOrder("logs,unknown,logs,voice");
        assertEquals(java.util.Arrays.asList(
                HomeFeature.LOGS,
                HomeFeature.VOICE,
                HomeFeature.BLUETOOTH_KEY,
                HomeFeature.NFC_AUTOMATION,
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
        assertEquals("蓝河手表确认、执行与异常提示时短震",
                WearableSectionController.hapticsSubtitleLabel(WearDeviceMode.BLUEOS));
        assertEquals("华米手表确认、执行与异常提示时短震",
                WearableSectionController.hapticsSubtitleLabel(WearDeviceMode.ZEPP_OS));
        assertEquals("轻量版手环确认、执行与异常提示时短震",
                WearableSectionController.hapticsSubtitleLabel(WearDeviceMode.XIAOMI_VELA));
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
        assertEquals(WearDeviceMode.ZEPP_OS, WearDeviceMode.resolve("", false, true, false));
        assertEquals(WearDeviceMode.ANDROID_WATCH, WearDeviceMode.resolve("", false, true));
        assertEquals(WearDeviceMode.AUTO, WearDeviceMode.resolve("", false, false));

        // Explicit user selection overrides legacy inferred state.
        assertEquals(WearDeviceMode.XIAOMI_VELA, WearDeviceMode.resolve("vela", true, true));
        assertEquals(WearDeviceMode.ANDROID_WATCH, WearDeviceMode.resolve("android_watch", true, false));
        assertEquals(WearDeviceMode.BLUEOS, WearDeviceMode.resolve("blueos", false, false));
        assertEquals(WearDeviceMode.ZEPP_OS, WearDeviceMode.resolve("zepp", true, false, true));
        assertEquals(WearDeviceMode.AUTO, WearDeviceMode.resolve("auto", true, true));

        // BlueOS & Zepp OS UI and transports are strictly isolated to their respective modes.
        assertFalse(WearDeviceMode.XIAOMI_VELA.showsBlueOsControls());
        assertFalse(WearDeviceMode.ANDROID_WATCH.showsBlueOsControls());
        assertFalse(WearDeviceMode.ZEPP_OS.showsBlueOsControls());
        assertFalse(WearDeviceMode.AUTO.showsBlueOsControls());
        assertTrue(WearDeviceMode.BLUEOS.showsBlueOsControls());

        assertFalse(WearDeviceMode.XIAOMI_VELA.showsZeppControls());
        assertFalse(WearDeviceMode.ANDROID_WATCH.showsZeppControls());
        assertFalse(WearDeviceMode.BLUEOS.showsZeppControls());
        assertFalse(WearDeviceMode.AUTO.showsZeppControls());
        assertTrue(WearDeviceMode.ZEPP_OS.showsZeppControls());

        assertTrue(WearDeviceMode.XIAOMI_VELA.runsVela());
        assertFalse(WearDeviceMode.XIAOMI_VELA.runsSpp());
        assertFalse(WearDeviceMode.XIAOMI_VELA.runsBlueOs());
        assertFalse(WearDeviceMode.XIAOMI_VELA.runsZepp());
        assertTrue(WearDeviceMode.XIAOMI_VELA.showsAutoExitControl());
        assertTrue(WearDeviceMode.AUTO.showsAutoExitControl());

        assertFalse(WearDeviceMode.ANDROID_WATCH.runsVela());
        assertTrue(WearDeviceMode.ANDROID_WATCH.runsSpp());
        assertFalse(WearDeviceMode.ANDROID_WATCH.runsBlueOs());
        assertFalse(WearDeviceMode.ANDROID_WATCH.runsZepp());
        assertFalse(WearDeviceMode.ANDROID_WATCH.showsVelaBandControls());
        assertFalse(WearDeviceMode.ANDROID_WATCH.showsAutoExitControl());
        assertTrue(WearDeviceMode.ANDROID_WATCH.showsThemePreview());

        assertFalse(WearDeviceMode.BLUEOS.runsVela());
        assertFalse(WearDeviceMode.BLUEOS.runsSpp());
        assertTrue(WearDeviceMode.BLUEOS.runsBlueOs());
        assertFalse(WearDeviceMode.BLUEOS.runsZepp());
        assertTrue(WearDeviceMode.BLUEOS.showsVelaBandControls());
        assertFalse(WearDeviceMode.BLUEOS.showsAutoExitControl());
        assertTrue(WearDeviceMode.BLUEOS.showsThemePreview());
        assertTrue(WearDeviceMode.BLUEOS.usesWatchLayoutTerminology());

        assertFalse(WearDeviceMode.ZEPP_OS.runsVela());
        assertFalse(WearDeviceMode.ZEPP_OS.runsSpp());
        assertFalse(WearDeviceMode.ZEPP_OS.runsBlueOs());
        assertTrue(WearDeviceMode.ZEPP_OS.runsZepp());
        assertTrue(WearDeviceMode.ZEPP_OS.showsVelaBandControls());
        assertFalse(WearDeviceMode.ZEPP_OS.showsAutoExitControl());
        assertTrue(WearDeviceMode.ZEPP_OS.showsThemePreview());
        assertTrue(WearDeviceMode.ZEPP_OS.usesWatchLayoutTerminology());

        assertFalse(WearDeviceMode.HUAWEI.runsVela());
        assertFalse(WearDeviceMode.HUAWEI.runsSpp());
        assertFalse(WearDeviceMode.HUAWEI.runsBlueOs());
        assertFalse(WearDeviceMode.HUAWEI.runsZepp());
        assertTrue(WearDeviceMode.HUAWEI.runsHuawei());
        assertTrue(WearDeviceMode.HUAWEI.showsHuaweiControls());
        assertTrue(WearDeviceMode.HUAWEI.showsVelaBandControls());
        assertFalse(WearDeviceMode.HUAWEI.showsAutoExitControl());
        assertTrue(WearDeviceMode.HUAWEI.showsThemePreview());
        assertTrue(WearDeviceMode.HUAWEI.usesWatchLayoutTerminology());

        assertEquals("穿戴设备类型 · 小米手环 / 小米·REDMI 手表", WearDeviceMode.buttonLabel(WearDeviceMode.XIAOMI_VELA));
        assertEquals("穿戴设备类型 · 安卓手表 APK", WearDeviceMode.buttonLabel(WearDeviceMode.ANDROID_WATCH));
        assertEquals("穿戴设备类型 · 华米手表（Amazfit / Zepp）", WearDeviceMode.buttonLabel(WearDeviceMode.ZEPP_OS));
        assertEquals("穿戴设备类型 · 华为运动手表（GT / FIT）", WearDeviceMode.buttonLabel(WearDeviceMode.HUAWEI));
        assertEquals(6, WearDeviceMode.dialogChoiceLabels().length);
        assertTrue(WearDeviceMode.XIAOMI_VELA.choiceLabel.contains("REDMI Watch 5–6"));
        assertTrue(WearDeviceMode.XIAOMI_VELA.choiceLabel.contains("8 Pro–11"));
        assertTrue(WearDeviceMode.ANDROID_WATCH.choiceLabel.contains("华为 WATCH 3 / 4"));
    }

    @Test public void blueOsWearCommunicationRequestsBluetoothScanOnApi31Plus() {
        assertEquals(List.of(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN),
                WearableSectionController.requiredWearCommunicationPermissions(34, false, false, true, false));
        assertEquals(List.of(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.POST_NOTIFICATIONS),
                WearableSectionController.requiredWearCommunicationPermissions(34, true, false, true, true));
        assertEquals(List.of(),
                WearableSectionController.requiredWearCommunicationPermissions(34, true, false, false, false));
        assertEquals(List.of(),
                WearableSectionController.requiredWearCommunicationPermissions(30, false, false, true, true));
    }

    @Test public void configBroadcastCoversVelaSppBlueOsZeppAndHuaweiTransports() {
        assertTrue(WearLink.supportsConfigBroadcast(ModuleRegistry.Wear.VELA));
        assertTrue(WearLink.supportsConfigBroadcast(ModuleRegistry.Wear.SPP));
        assertTrue(WearLink.supportsConfigBroadcast(ModuleRegistry.Wear.BLUEOS_BLE));
        assertTrue(WearLink.supportsConfigBroadcast(ModuleRegistry.Wear.ZEPP_LOOPBACK));
        assertTrue(WearLink.supportsConfigBroadcast(ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE));
    }

    @Test public void sanitizeBlueOsThemeAndWirePayloadsExcludeBandAutoExitSeconds() throws Exception {
        JSONObject raw = new JSONObject()
                .put("themeId", "ridge")
                .put("mode", "fixed")
                .put("variant", "night")
                .put("dayStartMinute", 360)
                .put("nightStartMinute", 1080)
                .put("online", new JSONObject().put("id", "custom_photo"))
                .put(ThemeConfig.FOLLOW_TOKEN, "tok_follow")
                .put(WearThemeSync.RETRY_TOKEN, "tok_retry");

        JSONObject cleaned = GarageApp.sanitizeBlueOsTheme(raw);
        assertEquals("ridge", cleaned.getString("themeId"));
        assertEquals("fixed", cleaned.getString("mode"));
        assertEquals("night", cleaned.getString("variant"));
        assertFalse(cleaned.has("online"));
        assertFalse(cleaned.has(ThemeConfig.FOLLOW_TOKEN));
        assertFalse(cleaned.has(WearThemeSync.RETRY_TOKEN));

        JSONObject bandDisplayJson = new JSONObject().put("twoPage", true).put("revision", 3);
        JSONObject hello = BandMessage.helloReply("hello_1", "0.6.29").put("autoExitSeconds", 10);
        GarageApp.applyBlueOsHelloFields(hello, cleaned, bandDisplayJson);
        assertFalse("BLUEOS_BLE/ZEPP_LOOPBACK hello-reply must never carry band autoExitSeconds",
                hello.has("autoExitSeconds"));
        assertEquals("ridge", hello.getJSONObject("theme").getString("themeId"));
        assertTrue(hello.getJSONObject("bandDisplay").getBoolean("twoPage"));

        JSONObject state = new JSONObject()
                .put("type", "reply")
                .put("status", "ready")
                .put("message", "已读取手机车况")
                .put("mode", "live")
                .put("switchStateCheck", false)
                .put("brandControls", true)
                .put("refreshBeforePrepare", false)
                .put("autoExitSeconds", 10)
                .put("carImageHash", "abc")
                .put("carImageChunks", 4)
                .put("noCarImage", true);
        GarageApp.applyBlueOsStateFields(state, cleaned, bandDisplayJson);
        assertFalse("BLUEOS_BLE/ZEPP_LOOPBACK state reply must never carry band autoExitSeconds",
                state.has("autoExitSeconds"));
        assertFalse(state.has("carImageHash"));
        assertFalse(state.has("carImageChunks"));
        assertFalse(state.has("noCarImage"));
        assertFalse(state.has("mode"));
        assertFalse(state.has("switchStateCheck"));
        assertFalse(state.has("brandControls"));
        assertFalse(state.has("refreshBeforePrepare"));
        assertFalse(state.has("message"));
        assertEquals("ridge", state.getJSONObject("theme").getString("themeId"));

        JSONObject compactConfirm = BandMessage.reply("prep_1", "confirm", "解锁")
                .put("token", "123e4567-e89b-12d3-a456-426614174000");
        assertTrue(GarageApp.isBlueOsCompactConfirmReply(compactConfirm));
        assertFalse(GarageApp.isBlueOsCompactConfirmReply(BandMessage.reply("st_1", "ready", "ok")));

        // Online theme whose id matches a built-in scene ('ridge') remaps themeId from 'classic' to 'ridge'
        JSONObject onlineBuiltInMatch = new JSONObject()
                .put("themeId", "classic")
                .put("mode", "fixed")
                .put("variant", "day")
                .put("dayStartMinute", 360)
                .put("nightStartMinute", 1080)
                .put("online", new JSONObject().put("id", "ridge").put("version", 3).put("title", "山脊"));
        JSONObject remapped = GarageApp.sanitizeBlueOsTheme(onlineBuiltInMatch);
        assertEquals("ridge", remapped.getString("themeId"));
        assertFalse(remapped.has("online"));

        // Pure online-only wallpaper ('bamboo') returns null so BlueOS/Zepp watches omit 'theme' rather than wiping to black 'classic'
        JSONObject pureOnline = new JSONObject()
                .put("themeId", "classic")
                .put("mode", "fixed")
                .put("variant", "day")
                .put("dayStartMinute", 360)
                .put("nightStartMinute", 1080)
                .put("online", new JSONObject().put("id", "bamboo").put("version", 1).put("title", "翠竹"));
        assertEquals(null, GarageApp.sanitizeBlueOsTheme(pureOnline));

        JSONObject helloNoTheme = BandMessage.helloReply("hello_2", "0.7.8").put("theme", pureOnline);
        GarageApp.applyBlueOsHelloFields(helloNoTheme, null, bandDisplayJson);
        assertFalse(helloNoTheme.has("theme"));

        JSONObject stateNoTheme = new JSONObject().put("type", "reply").put("theme", pureOnline);
        GarageApp.applyBlueOsStateFields(stateNoTheme, null, bandDisplayJson);
        assertFalse(stateNoTheme.has("theme"));

        assertTrue(WearDeviceMode.XIAOMI_VELA.supportsOnlineWearableThemes());
        assertTrue(WearDeviceMode.ANDROID_WATCH.supportsOnlineWearableThemes());
        assertTrue(WearDeviceMode.HUAWEI.supportsOnlineWearableThemes());
        assertTrue(WearDeviceMode.AUTO.supportsOnlineWearableThemes());
        assertFalse(WearDeviceMode.BLUEOS.supportsOnlineWearableThemes());
        assertFalse(WearDeviceMode.ZEPP_OS.supportsOnlineWearableThemes());

        JSONObject huaweiHello = BandMessage.helloReply("hw_h1", "0.10.7").put("autoExitSeconds", 15);
        GarageApp.applyHuaweiHelloFields(huaweiHello, pureOnline, bandDisplayJson);
        assertFalse(huaweiHello.has("autoExitSeconds"));
        assertEquals("bamboo", huaweiHello.getJSONObject("theme").getJSONObject("online").getString("id"));
        assertTrue(huaweiHello.getJSONObject("bandDisplay").getBoolean("twoPage"));

        JSONObject huaweiState = new JSONObject()
                .put("type", "reply")
                .put("status", "ready")
                .put("message", "已读取手机车况")
                .put("carImageHash", "car_hash_01")
                .put("carImageChunks", 12)
                .put("actionIcons", new JSONObject().put("lock", "x"))
                .put("autoExitSeconds", 15);
        GarageApp.applyHuaweiStateFields(huaweiState, bandDisplayJson);
        assertEquals("car_hash_01", huaweiState.getString("carImageHash"));
        assertFalse(huaweiState.has("actionIcons"));
        assertFalse(huaweiState.has("autoExitSeconds"));
        assertFalse(huaweiState.has("message"));
    }
}
