package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression suite verifying:
 * 1. Screen-off in-pocket proximity walk-up coach (preflight, departure double-haptic arming,
 *    7 post-walk verdicts, and 1-tap pocket attenuation threshold calibration);
 * 2. Unified "运行与耗电" footer entry consolidating "行程复盘" and "耗电统计" tabs;
 * 3. MIUIX progressive-disclosure compliance for "揣兜熄屏音量下键盲操" (single-line switch + ⓘ
 *    info popup, gesture block collapsed when OFF, zero sprawled grey bullet cards).
 */
public class ProximityGuideUnifiedStatsAndCompactBlindUxTest {

    @Test
    public void preflightPrioritizesBlockersAndRecommendsPocketCompensation() {
        PocketWalkupCoach.Preflight disarmed = PocketWalkupCoach.evaluatePreflight(
                false, true, true, false, false, false, false, false, true, true, -75);
        assertEquals(PhoneUiKit.StatusTone.WARNING, disarmed.tone);
        assertEquals(PocketWalkupCoach.PreflightAction.ARM_CONTROL, disarmed.action);

        PocketWalkupCoach.Preflight wifi = PocketWalkupCoach.evaluatePreflight(
                true, true, true, false, false, true, false, false, true, true, -75);
        assertEquals(PhoneUiKit.StatusTone.WARNING, wifi.tone);
        assertEquals(PocketWalkupCoach.PreflightAction.OPEN_PREFERENCES, wifi.action);
        assertTrue(wifi.summary.contains("Wi-Fi"));

        PocketWalkupCoach.Preflight relay = PocketWalkupCoach.evaluatePreflight(
                true, true, true, false, false, false, true, false, true, true, -75);
        assertEquals(PocketWalkupCoach.PreflightAction.OPEN_SHIZUKU_SETTINGS, relay.action);

        PocketWalkupCoach.Preflight keepAlive = PocketWalkupCoach.evaluatePreflight(
                true, true, true, false, false, false, false, true, true, true, -75);
        assertEquals(PocketWalkupCoach.PreflightAction.OPEN_KEEPALIVE_CHECK, keepAlive.action);

        PocketWalkupCoach.Preflight monitorOff = PocketWalkupCoach.evaluatePreflight(
                true, false, true, false, false, false, false, false, true, true, -75);
        assertEquals(PhoneUiKit.StatusTone.INFO, monitorOff.tone);
        assertEquals(PocketWalkupCoach.PreflightAction.ENABLE_MONITOR_AND_UNLOCK, monitorOff.action);

        PocketWalkupCoach.Preflight pocketOff = PocketWalkupCoach.evaluatePreflight(
                true, true, true, false, false, false, false, false, true, false, -75);
        assertEquals(PhoneUiKit.StatusTone.INFO, pocketOff.tone);
        assertEquals(PocketWalkupCoach.PreflightAction.ENABLE_POCKET_COMPENSATION, pocketOff.action);

        PocketWalkupCoach.Preflight ready = PocketWalkupCoach.evaluatePreflight(
                true, true, true, false, false, false, false, false, true, true, -75);
        assertEquals(PhoneUiKit.StatusTone.READY, ready.tone);
        assertEquals(PocketWalkupCoach.PreflightAction.NONE, ready.action);
    }

    @Test
    public void pocketThresholdMatchingPreservesHysteresisGapAndSafetyFloor() {
        // Peak -81 dBm vs current -75 / -85 dBm -> unlock -82 dBm, lock pushed to -92 dBm (keeps 10 dB gap)
        PocketWalkupCoach.ThresholdTuning tuned =
                PocketWalkupCoach.computePocketMatchedThresholds(-75, -85, -81);
        assertEquals(-82, tuned.unlockDbm);
        assertEquals(-92, tuned.lockDbm);

        // Current tight gap (-75 / -80 dBm = 5 dB) -> enforces at least 8 dB recommended hysteresis gap
        PocketWalkupCoach.ThresholdTuning widened =
                PocketWalkupCoach.computePocketMatchedThresholds(-75, -80, -79);
        assertEquals(-80, widened.unlockDbm);
        assertEquals(-88, widened.lockDbm);

        // Extremely weak signal (-94 dBm) clamps at SAFE_AUTO_TUNING_FLOOR_DBM (-86 dBm)
        PocketWalkupCoach.ThresholdTuning clamped =
                PocketWalkupCoach.computePocketMatchedThresholds(-75, -85, -94);
        assertEquals(PocketWalkupCoach.SAFE_AUTO_TUNING_FLOOR_DBM, clamped.unlockDbm);
        assertEquals(-96, clamped.lockDbm);
    }

    @Test
    public void guidedSessionArmsOnFarOrAbsenceEmitsSingleDoubleHapticAndDiagnosesAllSevenVerdicts() {
        // 1. NEVER_SCREEN_OFF
        PocketWalkupCoach.Session brightOnly = new PocketWalkupCoach.Session(0L, 0);
        brightOnly.step(5_000L, false, true, -68, GalaxyProximityPolicy.Band.NEAR, false, false, 0, false);
        brightOnly.stop();
        assertEquals(PocketWalkupCoach.VerdictKind.NEVER_SCREEN_OFF,
                brightOnly.diagnose(-75, -85).kind);

        // 2. ENV_SUPPRESSED
        PocketWalkupCoach.Session envPaused = new PocketWalkupCoach.Session(0L, 0);
        envPaused.step(3_000L, true, false, -127, null, true, false, 0, false);
        envPaused.stop();
        assertEquals(PocketWalkupCoach.VerdictKind.ENV_SUPPRESSED,
                envPaused.diagnose(-75, -85).kind);

        // 3. DEPARTURE_NOT_ARMED (screen off for 16s near car without walking far, then wake screen)
        PocketWalkupCoach.Session shortTurnaround = new PocketWalkupCoach.Session(0L, 0);
        shortTurnaround.step(2_000L, true, true, -78, GalaxyProximityPolicy.Band.MIDDLE, false, false, 0, false);
        shortTurnaround.step(18_000L, false, true, -70, GalaxyProximityPolicy.Band.NEAR, false, false, 0, false);
        assertFalse(shortTurnaround.active());
        assertEquals(PocketWalkupCoach.VerdictKind.DEPARTURE_NOT_ARMED,
                shortTurnaround.diagnose(-75, -85).kind);

        // 4. 25s signal absence arms departure + triggers single haptic; 0 samples on walk-back -> NO_SCREEN_OFF_SIGNAL
        PocketWalkupCoach.Session noSignalReturn = new PocketWalkupCoach.Session(0L, 0);
        noSignalReturn.step(1_000L, true, false, -127, null, false, false, 0, false);
        assertFalse(noSignalReturn.takeDepartureArmedHaptic());
        noSignalReturn.step(26_500L, true, false, -127, null, false, false, 0, false);
        assertTrue(noSignalReturn.departureArmed());
        assertTrue("Expected one-shot pocket double haptic on arming", noSignalReturn.takeDepartureArmedHaptic());
        assertFalse("Haptic must not repeat on next tick", noSignalReturn.takeDepartureArmedHaptic());
        noSignalReturn.step(40_000L, false, false, -127, null, false, false, 0, false);
        assertFalse(noSignalReturn.active());
        assertEquals(PocketWalkupCoach.VerdictKind.NO_SCREEN_OFF_SIGNAL,
                noSignalReturn.diagnose(-75, -85).kind);

        // 5. 8s FAR dwell arms departure -> pocket walk-back peaks at -81 dBm (< -75 dBm) -> POCKET_SIGNAL_BELOW_THRESHOLD
        PocketWalkupCoach.Session pocketAttenuated = new PocketWalkupCoach.Session(0L, 1);
        pocketAttenuated.step(1_000L, true, true, -92, GalaxyProximityPolicy.Band.FAR, false, false, 1, false);
        pocketAttenuated.step(9_500L, true, true, -93, GalaxyProximityPolicy.Band.FAR, false, false, 1, false);
        assertTrue(pocketAttenuated.departureArmed());
        assertTrue(pocketAttenuated.takeDepartureArmedHaptic());
        pocketAttenuated.step(15_000L, true, true, -81, GalaxyProximityPolicy.Band.MIDDLE, false, false, 1, false);
        pocketAttenuated.step(18_000L, false, true, -81, GalaxyProximityPolicy.Band.MIDDLE, false, false, 1, false);
        PocketWalkupCoach.Verdict weakVerdict = pocketAttenuated.diagnose(-75, -85);
        assertEquals(PocketWalkupCoach.VerdictKind.POCKET_SIGNAL_BELOW_THRESHOLD, weakVerdict.kind);
        assertNotNull(weakVerdict.suggestedTuning);
        assertEquals(-82, weakVerdict.suggestedTuning.unlockDbm);

        // 6. Reached -68 dBm (>= -75 dBm) while screen off, waited on official lock readback without unlock -> READBACK_OR_RELAY_TIMEOUT
        PocketWalkupCoach.Session readbackBlocked = new PocketWalkupCoach.Session(0L, 0);
        readbackBlocked.step(1_000L, true, true, -92, GalaxyProximityPolicy.Band.FAR, false, true, 0, false);
        assertTrue(readbackBlocked.departureArmed());
        readbackBlocked.step(8_000L, true, true, -68, GalaxyProximityPolicy.Band.NEAR, false, false, 0, true);
        readbackBlocked.step(15_000L, false, true, -68, GalaxyProximityPolicy.Band.NEAR, false, false, 0, false);
        PocketWalkupCoach.Verdict readbackVerdict = readbackBlocked.diagnose(-75, -85);
        assertEquals(PocketWalkupCoach.VerdictKind.READBACK_OR_RELAY_TIMEOUT, readbackVerdict.kind);
        assertTrue(readbackVerdict.headline.contains("官方卡片锁态"));

        // 7. UNLOCK_TRIGGERED completes immediately with READY verdict
        PocketWalkupCoach.Session passed = new PocketWalkupCoach.Session(0L, 0);
        passed.step(1_000L, true, true, -92, GalaxyProximityPolicy.Band.FAR, false, true, 0, false);
        passed.step(7_000L, true, true, -72, GalaxyProximityPolicy.Band.NEAR, false, false, 1, false);
        assertFalse(passed.active());
        PocketWalkupCoach.Verdict passVerdict = passed.diagnose(-75, -85);
        assertEquals(PocketWalkupCoach.VerdictKind.UNLOCK_TRIGGERED, passVerdict.kind);
        assertEquals(PhoneUiKit.StatusTone.READY, passVerdict.tone);
        assertNull(passVerdict.suggestedTuning);
    }

    @Test
    public void sourceGuardsEnforceMiuixProgressiveDisclosureAndUnifiedFooterEntries() throws IOException {
        File mainDir = resolvePhoneMainDir();
        String volDialogSrc = readUtf8Java8(new File(mainDir, "ShizukuVolumeKeySettingsDialog.java"));
        String profileDialogsSrc = readUtf8Java8(new File(mainDir, "GalaxyUnlockProfileDialogs.java"));
        String keyPanelSrc = readUtf8Java8(new File(mainDir, "BluetoothKeyPanelController.java"));
        String guideDialogSrc = readUtf8Java8(new File(mainDir, "PocketWalkupGuideDialog.java"));

        // 1. Volume-key blind control strictly follows progressive disclosure:
        //    no sprawled "生效时机与防误触保护" card or standalone "按键手势与动作映射" heading,
        //    rules live in ⓘ popup, and gestureBox folds to View.GONE when OFF.
        assertFalse(volDialogSrc.contains("生效时机与防误触保护"));
        assertFalse(volDialogSrc.contains("按键手势与动作映射"));
        assertFalse(volDialogSrc.contains("safetyCard"));
        assertTrue(volDialogSrc.contains("makeMiniInfoBadge("));
        assertTrue(volDialogSrc.contains("gestureBox.setVisibility(effectiveOn ? View.VISIBLE : View.GONE)"));
        assertTrue(profileDialogsSrc.contains("控锁回执与盲操"));
        assertFalse(profileDialogsSrc.contains("heading(\"揣兜熄屏音量键盲操\")"));

        // 2. Seamless key footer consolidates into 2 symmetric pills: [实测与引导] | [运行与耗电]
        assertEquals("实测与引导", BluetoothKeyPanelController.WALKUP_GUIDE_BUTTON_LABEL);
        assertEquals("运行与耗电", BluetoothKeyPanelController.RUNTIME_STATS_BUTTON_LABEL);
        assertTrue(keyPanelSrc.contains("showWalkupGuide("));
        assertTrue(keyPanelSrc.contains("showRuntimeAndPowerStats("));

        // 3. Guide dialog & Runtime/Power stats dialog both share PhoneUiKit.segmentedTabBar
        //    (15dp outer trough + 12dp concentric inner floating capsule, zero swapped SquircleDrawable args)
        String uiKitSrc = readUtf8Java8(new File(mainDir, "PhoneUiKit.java"));
        assertTrue(uiKitSrc.contains("SegmentedTabBar segmentedTabBar("));
        assertTrue(uiKitSrc.contains("new SquircleDrawable(trackFill, 0, dp(15), 0f)"));
        assertTrue(uiKitSrc.contains("new SquircleDrawable(fill, stroke, radiusPx, strokePx)"));
        assertTrue(guideDialogSrc.contains("ui.segmentedTabBar("));
        assertTrue(keyPanelSrc.contains("ui.segmentedTabBar("));
        assertFalse(guideDialogSrc.contains("0f, radiusPx"));
        assertFalse(keyPanelSrc.contains("0f, radiusPx"));

        // 4. Guide dialog uses HealthStatusBanner + 2x2 scopeTagGroup + ⓘ infoBadge (zero paragraph walls)
        assertTrue(guideDialogSrc.contains("ui.healthStatusBanner("));
        assertTrue(guideDialogSrc.contains("ui.scopeTagGroup(PocketWalkupCoach.POCKET_STEP_TAGS)"));
        assertTrue(guideDialogSrc.contains("ui.infoBadge("));
    }

    private static File resolvePhoneMainDir() {
        File cursor = new File("").getAbsoluteFile();
        while (cursor != null) {
            File candidate = new File(cursor, "android/app/src/main/java/com/otrong/carcontrol/phone");
            if (candidate.isDirectory()) return candidate;
            File direct = new File(cursor, "src/main/java/com/otrong/carcontrol/phone");
            if (direct.isDirectory()) return direct;
            cursor = cursor.getParentFile();
        }
        throw new IllegalStateException("Cannot locate phone main source directory");
    }

    private static String readUtf8Java8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        FileInputStream in = new FileInputStream(file);
        try {
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
