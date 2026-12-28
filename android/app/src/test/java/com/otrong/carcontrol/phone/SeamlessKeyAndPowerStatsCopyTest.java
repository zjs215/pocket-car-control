package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression tests verifying the rename from "蓝牙钥匙" to "无感钥匙"
 * and "为什么在耗电" to "耗电统计" across phone cards, dialogs, notifications,
 * brand directory search, and associated copy while preserving persistence keys
 * and official OEM Bluetooth key references.
 */
public final class SeamlessKeyAndPowerStatsCopyTest {

    @Test
    public void primaryCardRehearsalAndPowerStatsLabelsUseSeamlessKeyAndPowerStats() {
        assertEquals("bluetooth_key", HomeFeature.BLUETOOTH_KEY.key);
        assertEquals("无感钥匙", HomeFeature.BLUETOOTH_KEY.label);

        assertEquals("无感钥匙", BluetoothKeyPanelController.CARD_TITLE);
        assertEquals("无感钥匙演练", BluetoothKeyPanelController.REHEARSAL_BUTTON_LABEL);
        assertEquals("无感钥匙演练", BluetoothKeyPanelController.REHEARSAL_DIALOG_TITLE);
        assertEquals("无感钥匙演练 · 只读", BleRehearsalDialog.DIALOG_TITLE);
        assertEquals("耗电统计", BluetoothKeyPanelController.POWER_STATS_BUTTON_LABEL);
        assertEquals("耗电统计 · 无感钥匙运行明细", BluetoothKeyPanelController.POWER_STATS_DIALOG_TITLE);

        assertEquals("启用无感钥匙监测", BluetoothKeyPanelController.masterSwitchContentDescription(false, false));
        assertEquals("启用监测", BluetoothKeyPanelController.masterSwitchContentDescription(true, false));
        assertEquals("停止监测", BluetoothKeyPanelController.masterSwitchContentDescription(true, true));

        assertEquals("绑定无感钥匙", MainActivity.KeyStep.KEY.action);
        assertEquals("当前品牌未使用无感钥匙", MainActivity.KeyStep.INACTIVE.title);
    }

    @Test
    public void feedbackCategoryAndAssociatedModuleCopyRemainConsistentAndPreserveWireKeys() {
        assertEquals("ble_key", FeedbackUploader.Category.BLE_KEY.wireKey);
        assertEquals("无感钥匙", FeedbackUploader.Category.BLE_KEY.label);

        GenericKeyProfile addressOnly = new GenericKeyProfile(
                "AA:BB:CC:DD:A8:F7",
                "",
                GenericKeyProfile.MatchMode.ADDRESS_ONLY,
                "",
                GenericKeyProfile.NO_MANUFACTURER_ID,
                "",
                "11:22:33:44:55:66",
                "银河星耀8");
        assertEquals("无感钥匙 · 尾号 A8:F7 · 关联车机 银河星耀8", addressOnly.summaryLabel());

        String step1Card = KeySetupAdvisor.onboardingStepBanner(MainActivity.KeyStep.CARD, false, "吉利银河");
        assertTrue(step1Card.contains("无感钥匙需要借用首页顶部的「吉利银河」官方小组件"));
        String step3Key = KeySetupAdvisor.onboardingStepBanner(MainActivity.KeyStep.KEY, false, "吉利银河");
        assertTrue(step3Key.contains("进度 3/3 · 车旁绑定无感钥匙"));

        assertTrue(ControlPolicy.manualDisarmConfirmMessage("吉利银河").contains("无感钥匙自动解闭锁监测"));
        assertEquals("车控、语音直控与无感钥匙监测已暂停", ControlPolicy.formatDisarmEventDetail(""));

        assertTrue(BrandProfileStore.brandCenterHint().contains("含无感钥匙与小组件"));
        String switchMsg = BrandProfileStore.switchDialogMessage(BrandConfig.GALAXY, BrandConfig.LYNKCO, true);
        assertTrue(switchMsg.contains("无感钥匙与车控偏好"));
        assertTrue(switchMsg.contains("无感钥匙监测将立即暂停"));
        assertTrue(switchMsg.contains("无感钥匙需手动启用监测"));

        TopHeaderAndCarAudioPolicy.CarAudioBinding unboundAudio =
                new TopHeaderAndCarAudioPolicy.CarAudioBinding("", "");
        assertTrue(unboundAudio.smartAlertsSummaryLabel().contains("与无感钥匙防误锁共用"));
        TopHeaderAndCarAudioPolicy.CarAudioBinding boundAudio =
                new TopHeaderAndCarAudioPolicy.CarAudioBinding("AA:BB:CC:DD:12:34", "星耀音响");
        assertTrue(boundAudio.smartAlertsSummaryLabel().contains("与车库档案及无感钥匙共用"));

        TopHeaderAndCarAudioPolicy.HealthSummary health = TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                true, false, false, "", "", false, false, false, Collections.<String>emptySet());
        assertEquals(1, health.issueCount());
        assertTrue(health.issues().get(0).subtitle().contains("无感钥匙"));

        String step4Sub = OnboardingChecklistController.evaluate(
                false, "吉利银河", false, true, false, true,
                true, VendorKeepAlive.RomFamily.XIAOMI_HYPEROS, true,
                false, false, true, true, true).step4Subtitle();
        assertTrue(step4Sub.contains("已启用穿戴通信、语音直控或无感钥匙"));

        ProcessExitDiagnostics.ExitReport reclaim = ProcessExitDiagnostics.evaluateLatestExit(
                ProcessExitDiagnostics.REASON_LOW_MEMORY, 400, 2_000_000L, 1_000_000L);
        assertNotNull(reclaim);
        assertTrue(reclaim.summary().contains("若穿戴或无感钥匙断连"));
    }

    @Test
    public void brandDirectoryDisplaysSeamlessKeyAndMatchesBothNewAndLegacySearchTerms() {
        List<BrandConfig> builtIns = Arrays.asList(
                BrandConfig.GALAXY, BrandConfig.GEELY, BrandConfig.LYNKCO, BrandConfig.ZEEKR);
        BrandDirectory.DirectoryView allView = BrandDirectory.organize(
                builtIns,
                Collections.<BrandCatalog.Entry>emptyList(),
                Collections.<BrandConfig>emptyList(),
                BrandDirectory.SourceFilter.BUILT_IN,
                BrandDirectory.ALL_GROUPS,
                "");
        Set<String> galaxyFeatures = new HashSet<String>();
        for (BrandDirectory.GroupedSection section : allView.sections()) {
            for (BrandDirectory.Item item : section.builtInItems()) {
                if ("galaxy".equals(item.slug())) {
                    galaxyFeatures.addAll(item.features());
                }
            }
        }
        assertTrue(galaxyFeatures.contains("无感钥匙"));
        assertFalse(galaxyFeatures.contains("蓝牙钥匙"));

        BrandDirectory.DirectoryView seamlessSearch = BrandDirectory.organize(
                builtIns,
                Collections.<BrandCatalog.Entry>emptyList(),
                Collections.<BrandConfig>emptyList(),
                BrandDirectory.SourceFilter.ALL,
                BrandDirectory.ALL_GROUPS,
                "吉利 无感钥匙");
        assertEquals(2, seamlessSearch.matchedCount());

        BrandDirectory.DirectoryView legacySearch = BrandDirectory.organize(
                builtIns,
                Collections.<BrandCatalog.Entry>emptyList(),
                Collections.<BrandConfig>emptyList(),
                BrandDirectory.SourceFilter.ALL,
                BrandDirectory.ALL_GROUPS,
                "吉利 蓝牙钥匙");
        assertEquals(2, legacySearch.matchedCount());
    }

    @Test
    public void sourceGuardEliminatesLegacyWhyPowerDrainAndBluetoothKeyCardLabels() throws Exception {
        Path phoneDir = locatePhoneSourceDir();
        String panelSrc = new String(
                Files.readAllBytes(phoneDir.resolve("BluetoothKeyPanelController.java")),
                StandardCharsets.UTF_8);
        String rehearsalSrc = new String(
                Files.readAllBytes(phoneDir.resolve("BleRehearsalDialog.java")),
                StandardCharsets.UTF_8);

        assertFalse(panelSrc.contains("为什么在耗电"));
        assertFalse(panelSrc.contains("为什么耗电"));
        assertFalse(panelSrc.contains("耗电诊断"));
        assertFalse(panelSrc.contains("蓝牙钥匙"));
        assertFalse(rehearsalSrc.contains("蓝牙钥匙"));

        // Verify OEM native Bluetooth key guidance remains clearly distinguished in GenericKeyEligibility
        String eligibilitySrc = new String(
                Files.readAllBytes(phoneDir.resolve("GenericKeyEligibility.java")),
                StandardCharsets.UTF_8);
        assertTrue(eligibilitySrc.contains("原生蓝牙钥匙"));
        assertTrue(eligibilitySrc.contains("无感钥匙"));
        assertFalse(eligibilitySrc.contains("无感蓝牙钥匙"));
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
