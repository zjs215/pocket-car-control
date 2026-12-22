package com.otrong.carcontrol.installer;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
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
    public void watchEndpointKeyTrimsHostAndPort() {
        assertEquals("192.168.1.28|38491",
                WatchInstallController.formatEndpointKey(" 192.168.1.28 ", " 38491 "));
        assertEquals("|", WatchInstallController.formatEndpointKey(null, null));
    }

    @Test
    public void watchInitialStageSelectsPairForFirstTimeAndConnectForPairedOrSavedPort() {
        assertEquals(WatchInstallController.Stage.PAIR,
                WatchInstallController.initialStage(false, ""));
        assertEquals(WatchInstallController.Stage.PAIR,
                WatchInstallController.initialStage(false, "   "));
        assertEquals(WatchInstallController.Stage.CONNECT,
                WatchInstallController.initialStage(true, ""));
        assertEquals(WatchInstallController.Stage.CONNECT,
                WatchInstallController.initialStage(false, "41235"));
    }

    @Test
    public void watchPairingCodeValidationAcceptsExactSixDigits() {
        assertTrue(WatchInstallController.isValidPairingCode("048291"));
        assertTrue(WatchInstallController.isValidPairingCode(" 123456 "));
        assertFalse(WatchInstallController.isValidPairingCode("12345"));
        assertFalse(WatchInstallController.isValidPairingCode("1234567"));
        assertFalse(WatchInstallController.isValidPairingCode("12a456"));
        assertFalse(WatchInstallController.isValidPairingCode(null));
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
                MAC_B, "我的运动手环", "REDMI Watch 5", WearableProfile.VELA_WATCH);
        assertEquals("我的运动手环\nA2:10:20:30:40:02  ·  小米 Watch S3 · REDMI Watch 4/5 等 Vela 手表  ·  普通 RPK",
                DiagnosticsExportController.formatLogDeviceOption(
                        customNick, "未命名设备", "小米 Watch S3 · REDMI Watch 4/5 等 Vela 手表", "普通 RPK"));
    }

    @Test
    public void bandOnboardingSelectsProfileSpecificGuidanceWithoutHardcoding10ProEverywhere() {
        assertEquals(R.string.band_pair_onboarding_10_pro,
                BandInstallController.onboardingTextRes(WearableProfile.BAND_10_PRO));
        assertEquals(R.string.band_pair_onboarding_pro_band,
                BandInstallController.onboardingTextRes(WearableProfile.BAND_9_PRO));
        assertEquals(R.string.band_pair_onboarding_straight_band,
                BandInstallController.onboardingTextRes(WearableProfile.STRAIGHT_BAND));
        assertEquals(R.string.band_pair_onboarding_vela_watch,
                BandInstallController.onboardingTextRes(WearableProfile.WATCH_S4));
        assertEquals(R.string.band_pair_onboarding,
                BandInstallController.onboardingTextRes(WearableProfile.MANUAL_FULL));
    }

    @Test
    public void releaseNotesTargetSwitchesToWatchWhenUnselectedBandIsCurrentAndWatchHasUpdate() {
        assertEquals(InstallTarget.WATCH,
                ReleaseUpdateController.selectReleaseNotesTarget(InstallTarget.BAND, null, false, true));
        assertEquals(InstallTarget.BAND,
                ReleaseUpdateController.selectReleaseNotesTarget(InstallTarget.BAND, WearableProfile.BAND_10_PRO, false, true));
        assertEquals(InstallTarget.PHONE,
                ReleaseUpdateController.selectReleaseNotesTarget(InstallTarget.PHONE, null, false, true));
    }

    @Test
    public void releaseNotesHeadingAppendsReleaseNameOnlyWhenDistinctFromTag() {
        assertEquals("更新说明 (wear-v0.6.11) · 腕上车控 0.6.11",
                ReleaseUpdateController.formatReleaseNotesHeading("更新说明 (wear-v0.6.11)", "wear-v0.6.11", "腕上车控 0.6.11"));
        assertEquals("更新说明 (wear-v0.6.11)",
                ReleaseUpdateController.formatReleaseNotesHeading("更新说明 (wear-v0.6.11)", "wear-v0.6.11", "wear-v0.6.11"));
    }

    @Test
    public void failureMessageExposesInstallFailureAndMasksUnexpectedExceptions() {
        assertEquals("自定义安装失败原因",
                InstallerOperationRunner.failureMessage(new InstallFailure("自定义安装失败原因"), "默认错误"));
        assertEquals("默认错误",
                InstallerOperationRunner.failureMessage(new IllegalStateException("内部栈细节"), "默认错误"));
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
