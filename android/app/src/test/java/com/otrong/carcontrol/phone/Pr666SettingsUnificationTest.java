package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression tests verifying the PR #666 UI consolidation:
 * unified Shizuku booster entry, 4-layer seamless key card layout without trailing tail button,
 * orthogonal preferences split, and prewarm / unlock-vibration summaries in Journey & Power Stats.
 */
public final class Pr666SettingsUnificationTest {

    @Test
    public void systemAccelerationDerivesAutomaticallyFromNetworkModeOrIdleExemption() {
        assertFalse(TripPolicy.hasSystemAcceleration(false, false, false));
        assertTrue(TripPolicy.hasSystemAcceleration(true, false, false));
        assertTrue(TripPolicy.hasSystemAcceleration(false, true, false));
        assertTrue(TripPolicy.hasSystemAcceleration(false, false, true));
        assertTrue(TripPolicy.hasSystemAcceleration(true, false, true));
    }

    @Test
    public void shizukuAndKeyPreferencesSummariesReflectActiveCapabilities() {
        assertEquals(
                "锁屏/亮屏无打扰接力、弱网移动数据优先与省电豁免 · 未启用",
                TripPolicy.shizukuSummary(false, false, TripPolicy.NetworkMode.OFF, false));
        assertEquals(
                "锁屏/亮屏无打扰接力、弱网移动数据优先与省电豁免 · 未启用",
                TripPolicy.shizukuSummary(false, true, TripPolicy.NetworkMode.OFF, false));
        assertEquals(
                "已启用：锁屏接力 · 亮屏无打扰 · 智能弱网优先 · 10 秒省电豁免",
                TripPolicy.shizukuSummary(true, true, TripPolicy.NetworkMode.SMART, true));
        assertEquals(
                "已启用：强力弱网切换",
                TripPolicy.shizukuSummary(false, false, TripPolicy.NetworkMode.STRONG, false));

        assertEquals(
                "均衡测距",
                TripPolicy.keyPreferencesSummary(false, false, false, false, false));
        assertEquals(
                "锁屏靠近优先 · Wi-Fi 智能互斥 · 靠近网络预热 · 解锁轻震",
                TripPolicy.keyPreferencesSummary(true, true, true, true, true));
        assertEquals(
                "均衡测距 · 指定 Wi-Fi 抑制 · 解锁轻震",
                TripPolicy.keyPreferencesSummary(false, true, false, false, true));
    }

    @Test
    public void journeyHeaderAndTimelineRecordPrewarmCountsAndUnlockVibrationReceiptsPerVehicle() {
        String header = TripPolicy.formatJourneyAssistHeader(true, true, true, 3, 2);
        assertTrue(header.contains("测距与反馈 · 锁屏靠近优先 · 靠近预热已开启 · 解锁轻震已开启"));
        assertTrue(header.contains("本次运行回执 · 靠近网络预热 3 次 · 解锁轻震回执 2 次"));

        KeyJourneyHistory history = new KeyJourneyHistory();
        history.begin("car-a");
        history.begin("car-b");
        history.prewarmed("car-a", false);
        history.prewarmed("car-a", true);
        history.unlockVibrated("car-a");

        String descA = history.describe("car-a");
        assertTrue(descA.contains("本轮监测回执 · 网络预热 2 次 · 解锁轻震 1 次"));
        assertTrue(descA.contains("识别持续靠近，提前预热网络"));
        assertTrue(descA.contains("收到穿戴准备请求，提前预热网络"));
        assertTrue(descA.contains("解锁回读确认，已触发轻震回执"));
        assertFalse(descA.contains("car-a"));

        String descB = history.describe("car-b");
        assertFalse(descB.contains("本轮监测回执"));
        assertFalse(descB.contains("提前预热网络"));
    }

    @Test
    public void powerStatsRuntimeHistoryCountsAndExpiresPrewarmRequestsIn24HourWindow() {
        KeyRuntimeHistory runtime = new KeyRuntimeHistory();
        runtime.prewarmRequested(1_000L);
        runtime.prewarmRequested(65_000L);
        String activeSummary = runtime.describe("平衡扫描", 70_000L);
        assertTrue(activeSummary.contains("靠近网络预热　2 次（瞬时路由租约，零额外蓝牙扫描）"));

        String nextDaySummary = runtime.describe("平衡扫描", 86_400_000L);
        assertTrue(nextDaySummary.contains("靠近网络预热　1 次（瞬时路由租约，零额外蓝牙扫描）"));

        String expiredSummary = runtime.describe("停止", 86_465_000L);
        assertTrue(expiredSummary.contains("靠近网络预热　0 次（瞬时路由租约，零额外蓝牙扫描）"));
    }

    @Test
    public void sourceGuardVerifiesUnifiedEntriesAndFourLayerKeyCardLayout() throws Exception {
        Path phoneDir = locatePhoneSourceDir();
        String mainSrc = new String(
                Files.readAllBytes(phoneDir.resolve("MainActivity.java")),
                StandardCharsets.UTF_8);
        String keyPanelSrc = new String(
                Files.readAllBytes(phoneDir.resolve("BluetoothKeyPanelController.java")),
                StandardCharsets.UTF_8);
        String settingsSrc = new String(
                Files.readAllBytes(phoneDir.resolve("SettingsPageController.java")),
                StandardCharsets.UTF_8);
        String tripSettingsSrc = new String(
                Files.readAllBytes(phoneDir.resolve("TripSettings.java")),
                StandardCharsets.UTF_8);

        // Cockpit controlPanel no longer appends a standalone full-width "Shizuku 增强" button
        assertFalse(mainSrc.contains("add(controlPanel, button(\"Shizuku 增强\""));
        assertTrue(mainSrc.contains("TripSettings.DIALOG_TITLE"));

        // Global Settings -> Background section mounts the unified Shizuku entry
        assertTrue(settingsSrc.contains("openShizukuSettings"));
        assertTrue(settingsSrc.contains("TripSettings.DIALOG_TITLE"));

        // Seamless key card drops trailing "靠近与解锁反馈" tail button and mounts 3-pill diagnostic footer
        assertFalse(keyPanelSrc.contains("withTripOptions"));
        assertFalse(keyPanelSrc.contains("靠近与解锁反馈"));
        assertEquals("实测与引导", BluetoothKeyPanelController.WALKUP_GUIDE_BUTTON_LABEL);
        assertEquals("运行与耗电", BluetoothKeyPanelController.RUNTIME_STATS_BUTTON_LABEL);
        assertEquals("行程复盘", BluetoothKeyPanelController.JOURNEY_BUTTON_LABEL);
        assertEquals("耗电统计", BluetoothKeyPanelController.POWER_STATS_BUTTON_LABEL);
        assertEquals("测距、防误触与反馈", GalaxyUnlockProfileDialogs.PREFERENCES_DIALOG_TITLE);
        assertTrue(keyPanelSrc.contains("GalaxyUnlockProfileDialogs.PREFERENCES_DIALOG_TITLE"));
        assertTrue(keyPanelSrc.contains("WALKUP_GUIDE_BUTTON_LABEL"));
        assertTrue(keyPanelSrc.contains("RUNTIME_STATS_BUTTON_LABEL"));

        // Unified TripSettings removes the manual redundant "Shizuku 系统联动" toggle
        assertFalse(tripSettingsSrc.contains("Shizuku 系统联动"));
        assertTrue(tripSettingsSrc.contains("屏幕无感接力"));
        assertTrue(tripSettingsSrc.contains("弱网与后台加速"));
    }

    private static Path locatePhoneSourceDir() {
        List<Path> candidates = Arrays.asList(
                Paths.get("src/main/java/com/otrong/carcontrol/phone"),
                Paths.get("app/src/main/java/com/otrong/carcontrol/phone"),
                Paths.get("android/app/src/main/java/com/otrong/carcontrol/phone"));
        for (Path p : candidates) {
            File f = p.toFile();
            if (f.isDirectory()) {
                return p;
            }
        }
        throw new AssertionError("Unable to locate phone source directory");
    }
}
