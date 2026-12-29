package com.otrong.carcontrol.installer;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class InstallerControllersTest {
    private static final String MAC_A = "A2:10:20:30:40:01";
    private static final String MAC_B = "A2:10:20:30:40:02";
    private static final String KEY_A = "00112233445566778899aabbccddeeff";
    private static final String KEY_B = "ffeeddccbbaa99887766554433221100";

    @Test
    public void diagnosticsFilenameFormatsUtcTimestampDeterministically() {
        Instant sample = Instant.parse("2026-12-20T06:05:09Z");
        assertEquals("vela-diagnostics-20261220-060509.txt",
                DiagnosticsExportController.formatDiagnosticsFilename(sample, ZoneOffset.UTC));
    }

    @Test
    public void exportedRpkFilenameIncludesVersionAndSanitizesCustomLocalNames() {
        assertEquals("wrist-car-control-v0.7.2.rpk",
                DiagnosticsExportController.formatExportedRpkFilename(InstallTarget.BAND, "v0.7.2", null));
        assertEquals("wrist-car-control-lite-v0.7.2.rpk",
                DiagnosticsExportController.formatExportedRpkFilename(InstallTarget.BAND_LITE, "0.7.2", ""));
        assertEquals("wrist-car-control.rpk",
                DiagnosticsExportController.formatExportedRpkFilename(InstallTarget.BAND, "", null));
        assertEquals("custom_build_test.rpk",
                DiagnosticsExportController.formatExportedRpkFilename(InstallTarget.BAND_LITE, "0.7.2", "custom/build:test"));
    }

    @Test
    public void watchEndpointKeyTrimsHostAndPort() {
        assertEquals("192.168.1.28|38491",
                WatchInstallController.formatEndpointKey(" 192.168.1.28 ", " 38491 "));
        assertEquals("|", WatchInstallController.formatEndpointKey(null, null));
    }

    @Test
    public void watchInitialStageAndDefaultPortSupportLegacyHuawei5555AndAndroidTwoStageMdns() {
        assertEquals(WatchInstallController.Stage.PAIR,
                WatchInstallController.initialStage(false, ""));
        assertEquals(WatchInstallController.Stage.PAIR,
                WatchInstallController.initialStage(false, "   "));
        assertEquals(WatchInstallController.Stage.CONNECT,
                WatchInstallController.initialStage(true, ""));
        assertEquals(WatchInstallController.Stage.CONNECT,
                WatchInstallController.initialStage(false, "41235"));

        // Huawei WATCH 3 / 4 bypasses Stage 1 pairing and prefills port 5555 when empty
        assertEquals(WatchInstallController.Stage.CONNECT,
                WatchInstallController.initialStage(true, false, ""));
        assertEquals("5555",
                WatchInstallController.resolveInitialConnectPort(true, "", ""));
        assertEquals("39100",
                WatchInstallController.resolveInitialConnectPort(true, "", "39100"));
        assertEquals("",
                WatchInstallController.resolveInitialConnectPort(false, "", ""));
    }

    @Test
    public void watchPairingCodeSameHostConnectPortCorrelationAndProfileGuidanceWorkCleanly() {
        assertTrue(WatchInstallController.isValidPairingCode("048291"));
        assertTrue(WatchInstallController.isValidPairingCode(" 123456 "));
        assertFalse(WatchInstallController.isValidPairingCode("12345"));
        assertFalse(WatchInstallController.isValidPairingCode("1234567"));
        assertFalse(WatchInstallController.isValidPairingCode("12a456"));
        assertFalse(WatchInstallController.isValidPairingCode(null));

        assertTrue(WatchInstallController.shouldAutoTriggerPairOnSixDigits("123456", "192.168.43.66", "41923", false));
        assertFalse(WatchInstallController.shouldAutoTriggerPairOnSixDigits("12345", "192.168.43.66", "41923", false));
        assertFalse(WatchInstallController.shouldAutoTriggerPairOnSixDigits("123456", "", "41923", false));
        assertFalse(WatchInstallController.shouldAutoTriggerPairOnSixDigits("123456", "8.8.8.8", "41923", false));
        assertFalse(WatchInstallController.shouldAutoTriggerPairOnSixDigits("123456", "192.168.43.66", "41923", true));

        // Same-IP mDNS connect port continues immediately; stale port from another Wi-Fi subnet is rejected
        assertTrue(WatchInstallController.canAutoContinueWithKnownConnectPort(
                "192.168.43.66", 41923, "192.168.43.66", "38511", false));
        assertFalse(WatchInstallController.canAutoContinueWithKnownConnectPort(
                "192.168.43.66", 41923, "192.168.43.66", "41923", false));
        assertFalse(WatchInstallController.canAutoContinueWithKnownConnectPort(
                "192.168.43.66", 41923, "192.168.1.50", "37111", false));
        assertTrue(WatchInstallController.canAutoContinueWithKnownConnectPort(
                "192.168.43.66", 41923, "", "38511", true));

        assertEquals(R.string.watch_oppo_tip, WatchInstallController.resolveWatchTipRes(WearableProfile.OPPO_ONEPLUS_WATCH));
        assertEquals(R.string.watch_huawei_tip, WatchInstallController.resolveWatchTipRes(WearableProfile.HUAWEI_WATCH_3_4));
        assertEquals(R.string.watch_samsung_tip, WatchInstallController.resolveWatchTipRes(WearableProfile.SAMSUNG_GALAXY_WATCH));
        assertEquals(R.string.watch_ticwatch_tip, WatchInstallController.resolveWatchTipRes(WearableProfile.TICWATCH_WEAR_OS));
        assertEquals(R.string.watch_hotspot_tip, WatchInstallController.resolveWatchTipRes(WearableProfile.WATCH_5));
        assertEquals(R.string.watch_hotspot_tip, WatchInstallController.resolveWatchTipRes(WearableProfile.WEAR_OS_WATCH));

        assertEquals(WatchInstallController.UsbPresentation.HIDDEN,
                WatchInstallController.resolveUsbPresentation(WearableProfile.SAMSUNG_GALAXY_WATCH, WatchUsbHelper.State.NONE));
        assertEquals(WatchInstallController.UsbPresentation.HIDDEN,
                WatchInstallController.resolveUsbPresentation(WearableProfile.HUAWEI_WATCH_3_4, WatchUsbHelper.State.NONE));
        assertEquals(WatchInstallController.UsbPresentation.COMPACT_IDLE,
                WatchInstallController.resolveUsbPresentation(WearableProfile.OPPO_ONEPLUS_WATCH, WatchUsbHelper.State.NONE));
        assertEquals(WatchInstallController.UsbPresentation.COMPACT_IDLE,
                WatchInstallController.resolveUsbPresentation(WearableProfile.TICWATCH_WEAR_OS, WatchUsbHelper.State.NONE));
        assertEquals(WatchInstallController.UsbPresentation.ELEVATED_PRIMARY,
                WatchInstallController.resolveUsbPresentation(WearableProfile.SAMSUNG_GALAXY_WATCH, WatchUsbHelper.State.ADB_READY));

        assertEquals(R.string.watch_oppo_complete_box_body,
                WatchInstallController.resolveCompleteBoxBodyRes(WearableProfile.OPPO_ONEPLUS_WATCH));
        assertEquals(R.string.watch_complete_box_body,
                WatchInstallController.resolveCompleteBoxBodyRes(WearableProfile.WATCH_5));

        assertEquals("已安装", WatchInstallController.appendSelfUpdateGrantNote("已安装", false));
        assertTrue(WatchInstallController.appendSelfUpdateGrantNote("已安装", true)
                .contains("已同步开启表端应用内自更新权限"));

        String grantedMsg = WatchInstallController.describeSelfUpdateGrantResult(
                "Galaxy Watch7",
                new WatchAdb.SelfUpdateGrantResult(
                        "SM-L310",
                        new AppUpdate.Installed("1.1.3", 176L),
                        WatchAdb.SelfUpdateGrantStatus.GRANTED));
        assertTrue(grantedMsg.contains("SM-L310"));
        assertTrue(grantedMsg.contains("v1.1.3 (#176)"));
        assertTrue(grantedMsg.contains("激活表端应用内自更新权限"));

        String oldApkMsg = WatchInstallController.describeSelfUpdateGrantResult(
                "OPPO Watch X2",
                new WatchAdb.SelfUpdateGrantResult(
                        "",
                        new AppUpdate.Installed("1.1.0", 173L),
                        WatchAdb.SelfUpdateGrantStatus.OLD_WATCH_APK_MISSING_PERMISSION));
        assertTrue(oldApkMsg.contains("OPPO Watch X2"));
        assertTrue(oldApkMsg.contains("暂未包含应用内自更新模块"));

        String missingMsg = WatchInstallController.describeSelfUpdateGrantResult(
                "Pixel Watch 3",
                new WatchAdb.SelfUpdateGrantResult(
                        "Pixel Watch 3",
                        null,
                        WatchAdb.SelfUpdateGrantStatus.APP_NOT_INSTALLED));
        assertTrue(missingMsg.contains("尚未安装腕上车控"));

        String restrictedMsg = WatchInstallController.describeSelfUpdateGrantResult(
                "HUAWEI WATCH 4",
                new WatchAdb.SelfUpdateGrantResult(
                        "HUAWEI WATCH 4",
                        new AppUpdate.Installed("1.1.3", 176L),
                        WatchAdb.SelfUpdateGrantStatus.ROM_RESTRICTED));
        assertTrue(restrictedMsg.contains("允许安装外部来源应用"));
    }

    @Test
    public void logClaimAutoClaimsSingleDeviceAndPreservesWatchModeOnAutoRescan() throws Exception {
        String log = "{\"mac\":\"" + MAC_A + "\",\"deviceName\":\"小米手环 9 Pro\",\"encryptKey\":\"" + KEY_A + "\"}";
        try (WearableLog.Keys keys = WearableLog.read(zip("XiaomiFit.main.log", log))) {
            DiagnosticsExportController.ClaimDecision emptyClaim =
                    DiagnosticsExportController.decideLogClaim(keys, "", null, false);
            assertEquals(DiagnosticsExportController.ClaimAction.AUTO_CLAIM, emptyClaim.action());
            assertNotNull(emptyClaim.primary());
            assertEquals(WearableProfile.BAND_9_PRO, emptyClaim.primary().profile());

            DiagnosticsExportController.ClaimDecision watchAutoScan =
                    DiagnosticsExportController.decideLogClaim(keys, "", WearableProfile.WATCH_5, true);
            assertEquals(DiagnosticsExportController.ClaimAction.KEEP_CURRENT, watchAutoScan.action());

            DiagnosticsExportController.ClaimDecision samsungWatchAutoScan =
                    DiagnosticsExportController.decideLogClaim(keys, "", WearableProfile.SAMSUNG_GALAXY_WATCH, true);
            assertEquals(DiagnosticsExportController.ClaimAction.KEEP_CURRENT, samsungWatchAutoScan.action());

            DiagnosticsExportController.ClaimDecision huaweiWatchAutoScan =
                    DiagnosticsExportController.decideLogClaim(keys, "", WearableProfile.HUAWEI_WATCH_3_4, true);
            assertEquals(DiagnosticsExportController.ClaimAction.KEEP_CURRENT, huaweiWatchAutoScan.action());

            DiagnosticsExportController.ClaimDecision upgradeGeneric =
                    DiagnosticsExportController.decideLogClaim(keys, MAC_A, WearableProfile.MANUAL_FULL, false);
            assertEquals(DiagnosticsExportController.ClaimAction.UPGRADE_PROFILE, upgradeGeneric.action());
            assertEquals(WearableProfile.BAND_9_PRO, upgradeGeneric.primary().profile());

            DiagnosticsExportController.ClaimDecision alreadyMatched =
                    DiagnosticsExportController.decideLogClaim(keys, MAC_A, WearableProfile.BAND_9_PRO, true);
            assertEquals(DiagnosticsExportController.ClaimAction.KEEP_CURRENT, alreadyMatched.action());
        }
    }

    @Test
    public void logClaimRecognizesBand8ProAndFlagsRedmiWatch4InternalModelCodeUnsupported() throws Exception {
        String log = "{\"mac\":\"" + MAC_A + "\",\"deviceName\":\"我的穿戴\",\"model\":\"lchz.watch.m67\",\"encryptKey\":\"" + KEY_A + "\"}";
        try (WearableLog.Keys keys = WearableLog.read(zip("XiaomiFit.device.log", log))) {
            DiagnosticsExportController.ClaimDecision decision =
                    DiagnosticsExportController.decideLogClaim(keys, "", null, false);
            assertEquals(DiagnosticsExportController.ClaimAction.AUTO_CLAIM, decision.action());
            assertEquals(WearableProfile.BAND_8_PRO, decision.primary().profile());
        }

        String rw4Log = "{\"mac\":\"" + MAC_B + "\",\"deviceName\":\"我的手表\",\"model\":\"lchz.watch.n65\",\"productId\":\"14666\",\"encryptKey\":\"" + KEY_B + "\"}";
        try (WearableLog.Keys keys = WearableLog.read(zip("XiaomiFit.device.log", rw4Log))) {
            DiagnosticsExportController.ClaimDecision decision =
                    DiagnosticsExportController.decideLogClaim(keys, "", null, false);
            assertEquals(DiagnosticsExportController.ClaimAction.AUTO_CLAIM, decision.action());
            assertNull(decision.primary().profile());
            assertEquals("lchz.watch.n65", decision.primary().model());
            assertNotNull(WearableProfile.classifyUnsupported(
                    decision.primary().displayName(), decision.primary().model()));
        }
    }

    @Test
    public void logClaimKeepsSelectedDeviceReadyForAutoMatchWhenMultipleUnboundKeysExist() throws Exception {
        String log = "encryptKey=" + KEY_A + "\nencryptKey=" + KEY_B;
        try (WearableLog.Keys keys = WearableLog.read(zip("XiaomiFit.device.log", log))) {
            assertEquals(2, keys.unboundCount());
            DiagnosticsExportController.ClaimDecision selectedReady =
                    DiagnosticsExportController.decideLogClaim(keys, MAC_A, WearableProfile.STRAIGHT_BAND, false);
            assertEquals(DiagnosticsExportController.ClaimAction.KEEP_CURRENT, selectedReady.action());

            DiagnosticsExportController.ClaimDecision unselected =
                    DiagnosticsExportController.decideLogClaim(keys, "", WearableProfile.STRAIGHT_BAND, false);
            assertEquals(DiagnosticsExportController.ClaimAction.NONE, unselected.action());
        }
    }

    @Test
    public void logClaimPromptsPickerForMultipleDevicesOrMismatchedCurrentAddress() throws Exception {
        String log = "{\"mac\":\"" + MAC_A + "\",\"deviceName\":\"小米手环 8 Pro\",\"encryptKey\":\"" + KEY_A + "\"}\n"
                + "{\"mac\":\"" + MAC_B + "\",\"deviceName\":\"小米手环 10 Pro\",\"encryptKey\":\"" + KEY_B + "\"}";
        try (WearableLog.Keys keys = WearableLog.read(zip("XiaomiFit.main.log", log))) {
            DiagnosticsExportController.ClaimDecision multiEmpty =
                    DiagnosticsExportController.decideLogClaim(keys, "", null, false);
            assertEquals(DiagnosticsExportController.ClaimAction.PROMPT_PICKER, multiEmpty.action());
            assertEquals(2, multiEmpty.candidates().size());

            DiagnosticsExportController.ClaimDecision mismatched =
                    DiagnosticsExportController.decideLogClaim(keys, "A2:10:20:30:40:99", WearableProfile.BAND_9_PRO, false);
            assertEquals(DiagnosticsExportController.ClaimAction.PROMPT_PICKER, mismatched.action());
        }
    }

    @Test
    public void formatLogDeviceOptionAvoidsDuplicateProfileNameAndIncludesNicknameProfile() {
        WearableLog.DeviceRecord exactName = new WearableLog.DeviceRecord(
                MAC_A, "小米手环 9 Pro", "m2402b1", WearableProfile.BAND_9_PRO);
        assertEquals("小米手环 9 Pro\nA2:10:20:30:40:01  ·  Lite RPK",
                DiagnosticsExportController.formatLogDeviceOption(exactName, "未命名设备", "小米手环 9 Pro", "Lite RPK"));

        WearableLog.DeviceRecord customNick = new WearableLog.DeviceRecord(
                MAC_B, "我的运动手环", "REDMI Watch 5", WearableProfile.REDMI_WATCH_5);
        assertEquals("我的运动手环\nA2:10:20:30:40:02  ·  REDMI Watch 5 / 5 eSIM  ·  普通 RPK",
                DiagnosticsExportController.formatLogDeviceOption(
                        customNick, "未命名设备", "REDMI Watch 5 / 5 eSIM", "普通 RPK"));
    }

    @Test
    public void bandOnboardingSelectsV1AndV2GuidancePerDeviceModel() {
        assertEquals(R.string.band_pair_onboarding_v1_spp,
                BandInstallController.onboardingTextRes(WearableProfile.BAND_8_PRO));
        assertEquals(R.string.band_pair_onboarding_v1_spp,
                BandInstallController.onboardingTextRes(WearableProfile.WATCH_H1));
        assertEquals(R.string.band_pair_onboarding_10_pro,
                BandInstallController.onboardingTextRes(WearableProfile.BAND_10_PRO));
        assertEquals(R.string.band_pair_onboarding_pro_band,
                BandInstallController.onboardingTextRes(WearableProfile.BAND_9_PRO));
        assertEquals(R.string.band_pair_onboarding_straight_band,
                BandInstallController.onboardingTextRes(WearableProfile.STRAIGHT_BAND));
        assertEquals(R.string.band_pair_onboarding_vela_watch,
                BandInstallController.onboardingTextRes(WearableProfile.WATCH_S4));
        assertEquals(R.string.band_pair_onboarding_vela_watch,
                BandInstallController.onboardingTextRes(WearableProfile.WATCH_S5));
        assertEquals(R.string.band_pair_onboarding_vela_watch,
                BandInstallController.onboardingTextRes(WearableProfile.WATCH_S3));
        assertEquals(R.string.band_pair_onboarding_vela_watch,
                BandInstallController.onboardingTextRes(WearableProfile.REDMI_WATCH_5));
        assertEquals(R.string.band_pair_onboarding_vela_watch,
                BandInstallController.onboardingTextRes(WearableProfile.REDMI_WATCH_6));
        assertEquals(R.string.band_pair_onboarding,
                BandInstallController.onboardingTextRes(WearableProfile.MANUAL_FULL));
    }

    @Test
    public void wearableCatalogExposesExpandedWearOsSppV1VelaV2AndHuaweiWatchModelsCleanly() {
        Set<WearableProfile> bandProfiles = WearableCatalog.bandModels().stream()
                .map(WearableCatalog.ModelChoice::profile).collect(Collectors.toSet());
        assertTrue(bandProfiles.contains(WearableProfile.BAND_8_PRO));
        assertTrue(bandProfiles.contains(WearableProfile.BAND_9_PRO));
        assertTrue(bandProfiles.contains(WearableProfile.BAND_10_PRO));
        assertTrue(bandProfiles.contains(WearableProfile.STRAIGHT_BAND));

        Set<WearableProfile> watchProfiles = WearableCatalog.watchModels().stream()
                .map(WearableCatalog.ModelChoice::profile).collect(Collectors.toSet());
        assertTrue(watchProfiles.contains(WearableProfile.REDMI_WATCH_6));
        assertTrue(watchProfiles.contains(WearableProfile.REDMI_WATCH_5));
        assertTrue(watchProfiles.contains(WearableProfile.WATCH_S3));
        assertTrue(watchProfiles.contains(WearableProfile.WATCH_S4));
        assertTrue(watchProfiles.contains(WearableProfile.VELA_WATCH));
        assertTrue(watchProfiles.contains(WearableProfile.OPPO_ONEPLUS_WATCH));
        assertTrue(watchProfiles.contains(WearableProfile.WATCH_5));
        assertTrue(watchProfiles.contains(WearableProfile.SAMSUNG_GALAXY_WATCH));
        assertTrue(watchProfiles.contains(WearableProfile.TICWATCH_WEAR_OS));
        assertTrue(watchProfiles.contains(WearableProfile.HUAWEI_WATCH_3_4));
        assertTrue(watchProfiles.contains(WearableProfile.WEAR_OS_WATCH));
        assertFalse(watchProfiles.contains(WearableProfile.WATCH_2));

        assertEquals(17, WearableCatalog.unrecognizedDeviceModelChoices().size());
        assertFalse(WearableCatalog.unrecognizedDeviceModelChoices().stream()
                .map(WearableCatalog.ModelChoice::profile).collect(Collectors.toSet())
                .contains(WearableProfile.WATCH_2));

        Set<WearableProfile> catA = WearableCatalog.categoryAModels().stream()
                .map(WearableCatalog.ModelChoice::profile).collect(Collectors.toSet());
        Set<WearableProfile> expectedCatA = new HashSet<WearableProfile>(Arrays.asList(
                WearableProfile.OPPO_ONEPLUS_WATCH,
                WearableProfile.WATCH_5,
                WearableProfile.SAMSUNG_GALAXY_WATCH,
                WearableProfile.TICWATCH_WEAR_OS,
                WearableProfile.HUAWEI_WATCH_3_4,
                WearableProfile.WEAR_OS_WATCH));
        assertEquals(expectedCatA, catA);

        Set<WearableProfile> expectedCatB = new HashSet<WearableProfile>(Arrays.asList(
                WearableProfile.BAND_10_PRO, WearableProfile.WATCH_S3,
                WearableProfile.WATCH_S4, WearableProfile.WATCH_S5,
                WearableProfile.WATCH_H1,
                WearableProfile.REDMI_WATCH_6, WearableProfile.REDMI_WATCH_5));
        assertTrue(WearableCatalog.categoryBModels().stream()
                .map(WearableCatalog.ModelChoice::profile).collect(Collectors.toSet())
                .containsAll(expectedCatB));

        Set<WearableProfile> expectedCatC = new HashSet<WearableProfile>(Arrays.asList(
                WearableProfile.BAND_8_PRO, WearableProfile.BAND_9_PRO, WearableProfile.STRAIGHT_BAND));
        assertTrue(WearableCatalog.categoryCModels().stream()
                .map(WearableCatalog.ModelChoice::profile).collect(Collectors.toSet())
                .containsAll(expectedCatC));
    }

    @Test
    public void bandWizardComputesStepProgressAndScrubsPiiFromTroubleshootingSummary() {
        assertEquals(BandWizard.Step.SELECT_DEVICE, BandWizard.currentStep(false, false, false, false));
        assertEquals(BandWizard.Step.IMPORT_KEY, BandWizard.currentStep(true, false, false, false));
        assertEquals(BandWizard.Step.PAIR_AND_INSTALL, BandWizard.currentStep(true, false, true, false));
        assertEquals(BandWizard.Step.PAIR_AND_INSTALL, BandWizard.currentStep(true, true, false, false));
        assertEquals(BandWizard.Step.VERIFY_CONNECTION, BandWizard.currentStep(true, true, true, true));

        assertEquals("✓ 选设备  →  ✓ 导密钥  →  【3. 蓝牙直装】  →  4. 核对完成",
                BandWizard.formatWizardBarText(BandWizard.Step.PAIR_AND_INSTALL,
                        "选设备", "导密钥", "蓝牙直装", "核对完成"));

        assertEquals(BandWizard.TransferNode.RESET_BOND,
                BandWizard.classifyProgressStage("正在直连已配对穿戴设备"));
        assertEquals(BandWizard.TransferNode.AUTHENTICATE,
                BandWizard.classifyProgressStage("正在连接穿戴设备并认证"));
        assertEquals(BandWizard.TransferNode.PUSH_RPK,
                BandWizard.classifyProgressStage("正在发送 RPK"));
        assertEquals(BandWizard.TransferNode.AWAIT_RECEIPT,
                BandWizard.classifyProgressStage("等待手环确认安装"));
        assertEquals("✓建立连接 › ✓认证握手 › ● 发送安装包 › ○ 等待回执",
                BandWizard.formatTransferNodesText(BandWizard.TransferNode.PUSH_RPK,
                        "建立连接", "认证握手", "发送安装包", "等待回执"));

        String rawError = "连接 A2:10:20:30:40:01 失败，密钥 00112233445566778899aabbccddeeff 校验不匹配";
        String summary = BandWizard.formatTroubleshootingSummary(
                "0.6.2", "小米手环 8 Pro", "Lite RPK", "v0.7.2",
                "Xiaomi", "23127PN0CC", 35, rawError,
                Instant.parse("2026-12-21T14:30:00Z"), ZoneOffset.UTC);
        assertFalse(summary.contains(MAC_A));
        assertFalse(summary.contains(KEY_A));
        assertTrue(summary.contains("[已脱敏地址]"));
        assertTrue(summary.contains("[已脱敏密钥]"));
        assertEquals(4, summary.split("\n").length);
    }

    @Test
    public void releaseNotesTargetAndSummaryTagSupportUnifiedStackedPhoneAndWearSections() {
        assertEquals(InstallTarget.WATCH,
                ReleaseUpdateController.selectReleaseNotesTarget(InstallTarget.BAND, null, false, true));
        assertEquals(InstallTarget.BAND,
                ReleaseUpdateController.selectReleaseNotesTarget(InstallTarget.BAND, WearableProfile.BAND_10_PRO, false, true));
        assertEquals(InstallTarget.PHONE,
                ReleaseUpdateController.selectReleaseNotesTarget(InstallTarget.PHONE, null, false, true));

        assertEquals(InstallTarget.PHONE,
                ReleaseUpdateController.selectStackedReleaseNotesTarget(
                        WearableProfile.BAND_10_PRO, InstallTarget.BAND, true, true, false));
        assertEquals(InstallTarget.BAND_LITE,
                ReleaseUpdateController.selectStackedReleaseNotesTarget(
                        WearableProfile.BAND_9_PRO, InstallTarget.BAND_LITE, false, true, false));
        assertEquals(InstallTarget.WATCH,
                ReleaseUpdateController.selectStackedReleaseNotesTarget(
                        null, InstallTarget.BAND, false, false, true));
        assertEquals(InstallTarget.WATCH,
                ReleaseUpdateController.selectStackedReleaseNotesTarget(
                        WearableProfile.SAMSUNG_GALAXY_WATCH, InstallTarget.WATCH, false, true, true));

        assertEquals("phone-v0.8.2 / wear-v0.7.8",
                ReleaseUpdateController.formatOnlineReleaseSummaryTag("phone-v0.8.2", "wear-v0.7.8"));
        assertEquals("v0.7.0",
                ReleaseUpdateController.formatOnlineReleaseSummaryTag("v0.7.0", "v0.7.0"));
        assertEquals("wear-v0.7.8",
                ReleaseUpdateController.formatOnlineReleaseSummaryTag("", "wear-v0.7.8"));
        assertEquals("phone-v0.8.2",
                ReleaseUpdateController.formatOnlineReleaseSummaryTag("phone-v0.8.2", null));
    }

    @Test
    public void releaseNotesHeadingAppendsReleaseNameOnlyWhenDistinctFromTag() {
        assertEquals("更新说明 (wear-v0.6.11) · 腕上车控 0.6.11",
                ReleaseUpdateController.formatReleaseNotesHeading("更新说明 (wear-v0.6.11)", "wear-v0.6.11", "腕上车控 0.6.11"));
        assertEquals("更新说明 (wear-v0.6.11)",
                ReleaseUpdateController.formatReleaseNotesHeading("更新说明 (wear-v0.6.11)", "wear-v0.6.11", "wear-v0.6.11"));
    }

    @Test
    public void companionBridgeParsesLaunchRequestsEvaluatesStep0ReadinessAndResolvesHints() {
        CompanionBridge.LaunchRequest wearableReq = CompanionBridge.parseLaunchRequest(
                "wearable", "android_watch", true, true, true, "吉利银河");
        assertEquals(CompanionBridge.TargetTab.WEARABLE, wearableReq.targetTab());
        assertEquals("android_watch", wearableReq.wearModeHint());
        assertTrue(wearableReq.fromCompanion());
        assertEquals(Boolean.TRUE, wearableReq.companionReady());
        assertEquals("吉利银河", wearableReq.companionBrand());

        CompanionBridge.LaunchRequest defaultReq = CompanionBridge.parseLaunchRequest(
                null, null, false, false, false, null);
        assertEquals(CompanionBridge.TargetTab.DEFAULT, defaultReq.targetTab());
        assertEquals(null, defaultReq.companionReady());

        assertEquals(WearableProfile.WATCH_5, CompanionBridge.resolveProfileForHint(
                "android_watch", WearableProfile.BAND_8_PRO, WearableProfile.BAND_8_PRO));
        assertEquals(WearableProfile.SAMSUNG_GALAXY_WATCH, CompanionBridge.resolveProfileForHint(
                "android_watch", WearableProfile.SAMSUNG_GALAXY_WATCH, WearableProfile.BAND_8_PRO));
        assertEquals(WearableProfile.HUAWEI_WATCH_3_4, CompanionBridge.resolveProfileForHint(
                "android_watch", WearableProfile.HUAWEI_WATCH_3_4, WearableProfile.BAND_8_PRO));
        assertEquals(WearableProfile.BAND_8_PRO, CompanionBridge.resolveProfileForHint(
                "vela", WearableProfile.WATCH_5, WearableProfile.BAND_8_PRO));
        assertEquals(WearableProfile.BAND_8_PRO, CompanionBridge.resolveProfileForHint(
                "vela", WearableProfile.HUAWEI_WATCH_3_4, WearableProfile.BAND_8_PRO));
        assertEquals(WearableProfile.BAND_10_PRO, CompanionBridge.resolveProfileForHint(
                "vela", WearableProfile.BAND_10_PRO, WearableProfile.BAND_8_PRO));

        BundledPackages.Package bundled = new BundledPackages.Package(
                "pocket-car-control.apk", 1000, "0.7.4", 204, "sha");
        CompanionBridge.PhoneReadiness missing = CompanionBridge.evaluatePhoneReadiness(
                null, null, null, "");
        assertEquals(CompanionBridge.ReadinessState.MISSING, missing.state());

        AppUpdate.Installed installedOld = new AppUpdate.Installed("0.7.3", 203);
        AppUpdate outdated = AppUpdate.compare(bundled, null, InstallTarget.PHONE, installedOld);
        CompanionBridge.PhoneReadiness updateAvail = CompanionBridge.evaluatePhoneReadiness(
                installedOld, outdated, true, "领克");
        assertEquals(CompanionBridge.ReadinessState.UPDATE_AVAILABLE, updateAvail.state());
        assertEquals("0.7.4", updateAvail.availableVersion());

        AppUpdate.Installed installedCurrent = new AppUpdate.Installed("0.7.4", 204);
        AppUpdate current = AppUpdate.compare(bundled, null, InstallTarget.PHONE, installedCurrent);
        CompanionBridge.PhoneReadiness needsSetup = CompanionBridge.evaluatePhoneReadiness(
                installedCurrent, current, false, "");
        assertEquals(CompanionBridge.ReadinessState.NEEDS_VEHICLE_SETUP, needsSetup.state());

        CompanionBridge.PhoneReadiness ready = CompanionBridge.evaluatePhoneReadiness(
                installedCurrent, current, true, "广汽埃安");
        assertEquals(CompanionBridge.ReadinessState.READY, ready.state());
        assertEquals("广汽埃安", ready.brandLabel());

        assertEquals("android_watch", CompanionBridge.wearTargetHint(InstallTarget.WATCH));
        assertEquals("vela", CompanionBridge.wearTargetHint(InstallTarget.BAND_LITE));
        assertEquals("vela", CompanionBridge.wearTargetHint(InstallTarget.BAND));
    }

    @Test
    public void failureMessageExposesInstallFailureAndMasksUnexpectedExceptions() {
        assertEquals("自定义安装失败原因",
                InstallerOperationRunner.failureMessage(new InstallFailure("自定义安装失败原因"), "默认错误"));
        assertEquals("默认错误",
                InstallerOperationRunner.failureMessage(new IllegalStateException("内部栈细节"), "默认错误"));
    }

    @Test
    public void rejectionRecoveryPlanOffersOneTapLiteSwitchOnLowStorageAndAvoidsMisleadingRePair() {
        BandProtocol.InstallRejected lowStorage = new BandProtocol.InstallRejected(
                BandProtocol.RejectStage.MASS_PREPARE, BandMessages.PREPARE_LOW_STORAGE, -1, "空间不足");
        BandInstallController.RejectionRecoveryPlan fullLowStorage =
                BandInstallController.planRejectionRecovery(lowStorage, InstallTarget.BAND, false);
        assertEquals(BandInstallController.RejectAction.SWITCH_LITE_AND_RETRY, fullLowStorage.primaryAction());
        assertEquals(R.string.reject_switch_lite_retry, fullLowStorage.primaryLabelRes());
        assertEquals(BandInstallController.RejectAction.RETRY_INSTALL, fullLowStorage.secondaryAction());
        assertFalse(fullLowStorage.showAstroBoxGuide());

        BandInstallController.RejectionRecoveryPlan liteLowStorage =
                BandInstallController.planRejectionRecovery(lowStorage, InstallTarget.BAND_LITE, false);
        assertEquals(BandInstallController.RejectAction.RETRY_INSTALL, liteLowStorage.primaryAction());
        assertEquals(R.string.reject_uninstall_quickapps_retry, liteLowStorage.primaryLabelRes());
        assertEquals(BandInstallController.RejectAction.NONE, liteLowStorage.secondaryAction());
        assertFalse(liteLowStorage.showAstroBoxGuide());

        BandInstallController.RejectionRecoveryPlan watchSwitchedLiteLowStorage =
                BandInstallController.planRejectionRecovery(
                        lowStorage, InstallTarget.BAND_LITE, InstallTarget.BAND, false);
        assertEquals(BandInstallController.RejectAction.RESTORE_FULL_AND_RETRY,
                watchSwitchedLiteLowStorage.primaryAction());
        assertEquals(R.string.reject_restore_full_retry, watchSwitchedLiteLowStorage.primaryLabelRes());
        assertEquals(BandInstallController.RejectAction.RETRY_INSTALL,
                watchSwitchedLiteLowStorage.secondaryAction());
        assertFalse(watchSwitchedLiteLowStorage.showAstroBoxGuide());

        BandProtocol.InstallRejected slotFullLowStorage = new BandProtocol.InstallRejected(
                BandProtocol.RejectStage.APP_PREPARE, BandMessages.PREPARE_LOW_STORAGE, -1, 19, 573 * 1024, "槽位已满");
        BandInstallController.RejectionRecoveryPlan slotFullPlan =
                BandInstallController.planRejectionRecovery(
                        slotFullLowStorage, InstallTarget.BAND, InstallTarget.BAND, false);
        assertEquals(BandInstallController.RejectAction.RETRY_INSTALL, slotFullPlan.primaryAction());
        assertEquals(R.string.reject_uninstall_quickapps_retry, slotFullPlan.primaryLabelRes());
        assertEquals(BandInstallController.RejectAction.SWITCH_LITE_AND_RETRY, slotFullPlan.secondaryAction());

        BandProtocol.InstallRejected notSupported = new BandProtocol.InstallRejected(
                BandProtocol.RejectStage.APP_PREPARE, BandMessages.PREPARE_OP_NOT_SUPPORT, -1, "不支持");
        BandInstallController.RejectionRecoveryPlan reselect =
                BandInstallController.planRejectionRecovery(notSupported, InstallTarget.BAND_LITE, false);
        assertEquals(BandInstallController.RejectAction.RESELECT_MODEL, reselect.primaryAction());
        assertFalse(reselect.showAstroBoxGuide());

        BandProtocol.InstallRejected downgrade = new BandProtocol.InstallRejected(
                BandProtocol.RejectStage.APP_PREPARE, BandMessages.PREPARE_DOWNGRADE, 999999, "降级");
        BandInstallController.RejectionRecoveryPlan downgradePlan =
                BandInstallController.planRejectionRecovery(downgrade, InstallTarget.BAND, false);
        assertEquals(BandInstallController.RejectAction.RETRY_INSTALL, downgradePlan.primaryAction());
        assertEquals(R.string.reject_retry_after_uninstall, downgradePlan.primaryLabelRes());
        assertEquals(BandInstallController.RejectAction.EXPORT_RPK, downgradePlan.secondaryAction());
        assertTrue(downgradePlan.showAstroBoxGuide());

        BandProtocol.InstallRejected postTransferFail = new BandProtocol.InstallRejected(
                BandProtocol.RejectStage.INSTALL_RESULT, 1, 147, "安装失败");
        BandInstallController.RejectionRecoveryPlan postPlan =
                BandInstallController.planRejectionRecovery(postTransferFail, InstallTarget.BAND, false);
        assertEquals(BandInstallController.RejectAction.EXPORT_RPK, postPlan.primaryAction());
        assertEquals(BandInstallController.RejectAction.RETRY_INSTALL, postPlan.secondaryAction());
        assertTrue(postPlan.showAstroBoxGuide());
    }

    private static ByteArrayInputStream zip(String name, String content) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream archive = new ZipOutputStream(bytes)) {
            archive.putNextEntry(new ZipEntry(name));
            archive.write(content.getBytes(StandardCharsets.UTF_8));
            archive.closeEntry();
        }
        return new ByteArrayInputStream(bytes.toByteArray());
    }
}
