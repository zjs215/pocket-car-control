package com.otrong.carcontrol.phone;

import android.content.pm.PackageManager;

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
 * Pure Java 8 unit and static guard tests for F1: post-control on-demand freeze &amp; pre-action
 * unfreeze lifecycle for official OEM car companion apps via Shizuku.
 */
public final class ShizukuAutoFreezeOfficialTest {

    @Test
    public void systemAccelerationAndSummaryIncludePostControlAutoFreeze() {
        assertFalse(TripPolicy.hasSystemAcceleration(false, false, false, false));
        assertTrue(TripPolicy.hasSystemAcceleration(false, false, false, true));

        assertEquals(
                "已启用：控后自动冻结",
                TripPolicy.shizukuSummary(false, false, TripPolicy.NetworkMode.OFF, false, true));
        assertEquals(
                "已启用：锁屏接力 · 智能弱网优先 · 10 秒省电豁免 · 控后自动冻结",
                TripPolicy.shizukuSummary(true, false, TripPolicy.NetworkMode.SMART, true, true));
    }

    @Test
    public void freezeExemptionProtectsSelfSystemReadOnlyOfficialKeyAndForegroundActiveApps() {
        assertEquals(
                TripPolicy.FreezeExemption.INVALID_PACKAGE,
                TripPolicy.evaluateFreezeExemption("", "com.otrong.carcontrol.phone", false, false, false));
        assertEquals(
                TripPolicy.FreezeExemption.INVALID_PACKAGE,
                TripPolicy.evaluateFreezeExemption("com.otrong.carcontrol.phone",
                        "com.otrong.carcontrol.phone", false, false, false));
        assertEquals(
                TripPolicy.FreezeExemption.INVALID_PACKAGE,
                TripPolicy.evaluateFreezeExemption("com.android.systemui",
                        "com.otrong.carcontrol.phone", false, false, false));
        assertEquals(
                TripPolicy.FreezeExemption.READ_ONLY_BRAND,
                TripPolicy.evaluateFreezeExemption("com.changan.uni",
                        "com.otrong.carcontrol.phone", true, false, false));
        assertEquals(
                TripPolicy.FreezeExemption.OFFICIAL_BLE_KEY_NOTIFICATION,
                TripPolicy.evaluateFreezeExemption("com.geely.galaxy",
                        "com.otrong.carcontrol.phone", false, true, false));
        assertEquals(
                TripPolicy.FreezeExemption.USER_FOREGROUND_ACTIVE,
                TripPolicy.evaluateFreezeExemption("com.byd.aeri.caranywhere",
                        "com.otrong.carcontrol.phone", false, false, true));
        assertEquals(
                TripPolicy.FreezeExemption.NONE,
                TripPolicy.evaluateFreezeExemption("com.byd.aeri.caranywhere",
                        "com.otrong.carcontrol.phone", false, false, false));
    }

    @Test
    public void idempotentStateCheckAvoidsRedundantDisableOrEnableMutations() {
        assertFalse(TripPolicy.isPackageDisabledState(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT));
        assertFalse(TripPolicy.isPackageDisabledState(PackageManager.COMPONENT_ENABLED_STATE_ENABLED));
        assertTrue(TripPolicy.isPackageDisabledState(PackageManager.COMPONENT_ENABLED_STATE_DISABLED));
        assertTrue(TripPolicy.isPackageDisabledState(PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER));
        assertTrue(TripPolicy.isPackageDisabledState(PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED));

        // Already disabled -> do not invoke disable again (prevents Hail #398 permission errors)
        assertFalse(TripPolicy.shouldMutateFreezeState(
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, true));
        assertTrue(TripPolicy.shouldMutateFreezeState(
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, false));

        // Already default/enabled -> do not invoke enable again
        assertFalse(TripPolicy.shouldMutateFreezeState(
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, false));
        assertTrue(TripPolicy.shouldMutateFreezeState(
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, true));
    }

    @Test
    public void sourceGuardVerifiesDisableUserInsteadOfSuspendAndJournalRecoveryHooks() throws Exception {
        Path phoneDir = locatePhoneSourceDir();
        String serviceSrc = new String(
                Files.readAllBytes(phoneDir.resolve("TripSupportService.java")),
                StandardCharsets.UTF_8);
        String assistSrc = new String(
                Files.readAllBytes(phoneDir.resolve("TripAssist.java")),
                StandardCharsets.UTF_8);
        String settingsSrc = new String(
                Files.readAllBytes(phoneDir.resolve("TripSettings.java")),
                StandardCharsets.UTF_8);

        // Must use COMPONENT_ENABLED_STATE_DISABLED_USER (not suspend, which keeps background drain alive)
        assertTrue(serviceSrc.contains("COMPONENT_ENABLED_STATE_DISABLED_USER"));
        assertFalse(serviceSrc.contains("setPackagesSuspendedAsUser"));
        assertTrue(serviceSrc.contains("isTargetForegroundVisible"));

        // Pre-action unfreeze hooks & switch-off / vehicle-reset unfreeze recovery
        assertTrue(assistSrc.contains("ensureUnfrozen("));
        assertTrue(assistSrc.contains("unfreezeJournaledIfAny("));
        assertTrue(settingsSrc.contains("控后自动冻结官方应用"));
    }

    private static Path locatePhoneSourceDir() {
        List<Path> candidates = Arrays.asList(
                Paths.get("src/main/java/com/otrong/carcontrol/phone"),
                Paths.get("app/src/main/java/com/otrong/carcontrol/phone"),
                Paths.get("android/app/src/main/java/com/otrong/carcontrol/phone"));
        for (int i = 0; i < candidates.size(); i++) {
            Path p = candidates.get(i);
            File f = p.toFile();
            if (f.isDirectory()) return p;
        }
        throw new AssertionError("Unable to locate phone source directory");
    }
}
