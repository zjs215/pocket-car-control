package com.otrong.carcontrol.phone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/**
 * Pure Java 8 regression tests for {@link OfficialWidgetWakePolicy} and its wiring across
 * {@link GalaxyWidgets}, {@link ActionRouter}, {@link PhoneCockpitCard}, and {@link ShizukuJump}.
 */
public final class OfficialWidgetWakePolicyTest {

    @Test
    public void flagStoppedAndProviderLockMetadataDetectionWorksWithZeroHardcoding() {
        OfficialWidgetWakePolicy.PackageRuntimeState notInstalled =
                OfficialWidgetWakePolicy.fromPackageMetadata(
                        false, OfficialWidgetWakePolicy.APP_INFO_FLAG_STOPPED, true, false, "");
        assertFalse(notInstalled.installed());
        assertFalse(notInstalled.forceStopped());
        assertFalse(notInstalled.isProviderBroadcastLocked());

        OfficialWidgetWakePolicy.PackageRuntimeState stoppedNonExported =
                OfficialWidgetWakePolicy.fromPackageMetadata(
                        true, OfficialWidgetWakePolicy.APP_INFO_FLAG_STOPPED, true, false, "");
        assertTrue(stoppedNonExported.installed());
        assertTrue(stoppedNonExported.forceStopped());
        assertTrue(stoppedNonExported.isProviderBroadcastLocked());

        OfficialWidgetWakePolicy.PackageRuntimeState alivePermissionLocked =
                OfficialWidgetWakePolicy.fromPackageMetadata(
                        true, 0, true, true, "com.vendor.car.WIDGET_PRIVATE_BROADCAST");
        assertTrue(alivePermissionLocked.installed());
        assertFalse(alivePermissionLocked.forceStopped());
        assertTrue(alivePermissionLocked.providerPermissionLocked());
        assertTrue(alivePermissionLocked.isProviderBroadcastLocked());

        OfficialWidgetWakePolicy.PackageRuntimeState aliveOpenProvider =
                OfficialWidgetWakePolicy.fromPackageMetadata(true, 0, true, true, "");
        assertTrue(aliveOpenProvider.installed());
        assertFalse(aliveOpenProvider.forceStopped());
        assertFalse(aliveOpenProvider.isProviderBroadcastLocked());
    }

    @Test
    public void strictZeroFrameDormancySeparatesDeadAppFromAliveSameTimestampRedraws() {
        // 0 frames returned (endRev == startRev): genuine background dormancy / dynamic receiver dead
        assertTrue(OfficialWidgetWakePolicy.shouldRecordNoFrameDormancy(
                true, 25L, 25L, false, false, false, false));

        // 1+ frames returned (endRev > startRev): official process is alive (e.g. cloud timestamp unchanged)
        assertFalse(OfficialWidgetWakePolicy.shouldRecordNoFrameDormancy(
                true, 25L, 26L, false, false, false, false));

        // Non-timeout, Lynk button wait, setup broadcast probe, official confirmation, or official error
        assertFalse(OfficialWidgetWakePolicy.shouldRecordNoFrameDormancy(
                false, 25L, 25L, false, false, false, false));
        assertFalse(OfficialWidgetWakePolicy.shouldRecordNoFrameDormancy(
                true, 25L, 25L, true, false, false, false));
        assertFalse(OfficialWidgetWakePolicy.shouldRecordNoFrameDormancy(
                true, 25L, 25L, false, true, false, false));
        assertFalse(OfficialWidgetWakePolicy.shouldRecordNoFrameDormancy(
                true, 25L, 25L, false, false, true, false));
        assertFalse(OfficialWidgetWakePolicy.shouldRecordNoFrameDormancy(
                true, 25L, 25L, false, false, false, true));

        OfficialWidgetWakePolicy.PackageRuntimeState alivePkg =
                OfficialWidgetWakePolicy.fromPackageMetadata(true, 0, true, false, "");
        OfficialWidgetWakePolicy.PackageRuntimeState stoppedPkg =
                OfficialWidgetWakePolicy.fromPackageMetadata(
                        true, OfficialWidgetWakePolicy.APP_INFO_FLAG_STOPPED, true, false, "");

        assertEquals(
                OfficialWidgetWakePolicy.DormancyReason.FORCE_STOPPED,
                OfficialWidgetWakePolicy.resolveDormancyReason(stoppedPkg, -1L, 25L));
        assertEquals(
                OfficialWidgetWakePolicy.DormancyReason.NO_FRAME_TIMEOUT,
                OfficialWidgetWakePolicy.resolveDormancyReason(alivePkg, 25L, 25L));

        // First new incoming RemoteViews frame (revision 26 > 25) automatically clears dormancy
        assertTrue(OfficialWidgetWakePolicy.shouldClearNoFrameDormancy(25L, 26L));
        assertFalse(OfficialWidgetWakePolicy.shouldClearNoFrameDormancy(25L, 25L));
        assertEquals(
                OfficialWidgetWakePolicy.DormancyReason.NONE,
                OfficialWidgetWakePolicy.resolveDormancyReason(alivePkg, 25L, 26L));
    }

    @Test
    public void foregroundRefreshSelfHealingPrefersShizukuAndEnforcesSingleRetryCooldown() {
        // Shizuku offscreen virtual display wins both unlocked and locked (except proximity background polls)
        assertEquals(
                OfficialWidgetWakePolicy.WakeChannel.SHIZUKU_OFFSCREEN,
                OfficialWidgetWakePolicy.resolveRefreshWakeChannel(true, false, true, true, true, false));
        assertEquals(
                OfficialWidgetWakePolicy.WakeChannel.SHIZUKU_OFFSCREEN,
                OfficialWidgetWakePolicy.resolveRefreshWakeChannel(false, false, true, false, false, true));

        // Without Shizuku, only explicit user foreground refresh while unlocked & interactive may launch
        assertEquals(
                OfficialWidgetWakePolicy.WakeChannel.FOREGROUND_LAUNCHER,
                OfficialWidgetWakePolicy.resolveRefreshWakeChannel(true, false, false, true, true, false));
        assertEquals(
                OfficialWidgetWakePolicy.WakeChannel.NONE,
                OfficialWidgetWakePolicy.resolveRefreshWakeChannel(false, false, false, true, true, false));
        assertEquals(
                OfficialWidgetWakePolicy.WakeChannel.NONE,
                OfficialWidgetWakePolicy.resolveRefreshWakeChannel(true, false, false, false, true, false));
        assertEquals(
                OfficialWidgetWakePolicy.WakeChannel.NONE,
                OfficialWidgetWakePolicy.resolveRefreshWakeChannel(true, false, false, true, false, false));
        assertEquals(
                OfficialWidgetWakePolicy.WakeChannel.NONE,
                OfficialWidgetWakePolicy.resolveRefreshWakeChannel(true, false, false, true, true, true));
        assertEquals(
                OfficialWidgetWakePolicy.WakeChannel.NONE,
                OfficialWidgetWakePolicy.resolveRefreshWakeChannel(false, true, true, true, true, false));

        // Immediate 0ms pre-wake on FLAG_STOPPED / confirmed NO_FRAME_TIMEOUT
        assertEquals(
                OfficialWidgetWakePolicy.RefreshPreWakeDecision.WAKE_AND_REFRESH,
                OfficialWidgetWakePolicy.evaluateRefreshPreWake(
                        true,
                        OfficialWidgetWakePolicy.DormancyReason.FORCE_STOPPED,
                        OfficialWidgetWakePolicy.WakeChannel.FOREGROUND_LAUNCHER,
                        false));
        assertEquals(
                OfficialWidgetWakePolicy.RefreshPreWakeDecision.NONE,
                OfficialWidgetWakePolicy.evaluateRefreshPreWake(
                        true,
                        OfficialWidgetWakePolicy.DormancyReason.NONE,
                        OfficialWidgetWakePolicy.WakeChannel.FOREGROUND_LAUNCHER,
                        false));

        // Single retry on 9s NO_FRAME_TIMEOUT; never loops on second timeout or within 20s cooldown
        assertEquals(
                OfficialWidgetWakePolicy.RefreshTimeoutDecision.WAKE_AND_RETRY_ONCE,
                OfficialWidgetWakePolicy.evaluateRefreshTimeoutRecovery(
                        true, true, false, OfficialWidgetWakePolicy.WakeChannel.FOREGROUND_LAUNCHER, false));
        assertEquals(
                OfficialWidgetWakePolicy.RefreshTimeoutDecision.FINISH_TIMEOUT,
                OfficialWidgetWakePolicy.evaluateRefreshTimeoutRecovery(
                        true, true, true, OfficialWidgetWakePolicy.WakeChannel.FOREGROUND_LAUNCHER, false));
        assertEquals(
                OfficialWidgetWakePolicy.RefreshTimeoutDecision.FINISH_TIMEOUT,
                OfficialWidgetWakePolicy.evaluateRefreshTimeoutRecovery(
                        true, true, false, OfficialWidgetWakePolicy.WakeChannel.FOREGROUND_LAUNCHER, true));

        assertTrue(OfficialWidgetWakePolicy.isWithinWakeCooldown(10_000L, 10_000L + 19_999L));
        assertFalse(OfficialWidgetWakePolicy.isWithinWakeCooldown(10_000L, 10_000L + 20_000L));
    }

    @Test
    public void guardrail1PreservesCheryClickThenLaunchOrderAndHealthySilentBackgroundControl() {
        // 1. Healthy background-direct brand (Hongqi / BYD / Deepal / Galaxy): zero pre-wake, silent click
        assertEquals(
                OfficialWidgetWakePolicy.ControlPreWakeDecision.NONE,
                OfficialWidgetWakePolicy.evaluateControlPreWake(
                        false,
                        false,
                        false,
                        OfficialWidgetWakePolicy.DormancyReason.NONE,
                        OfficialWidgetWakePolicy.WakeChannel.FOREGROUND_LAUNCHER,
                        false));

        // 2. foregroundLaunch=true brand (Chery / Exeed / Jetour / iCAR):
        //    even after a prior NO_FRAME_TIMEOUT, keeps native 0ms click -> +180ms launch order!
        assertEquals(
                OfficialWidgetWakePolicy.ControlPreWakeDecision.NONE,
                OfficialWidgetWakePolicy.evaluateControlPreWake(
                        false,
                        false,
                        true,
                        OfficialWidgetWakePolicy.DormancyReason.NONE,
                        OfficialWidgetWakePolicy.WakeChannel.FOREGROUND_LAUNCHER,
                        false));
        assertEquals(
                OfficialWidgetWakePolicy.ControlPreWakeDecision.NONE,
                OfficialWidgetWakePolicy.evaluateControlPreWake(
                        false,
                        false,
                        true,
                        OfficialWidgetWakePolicy.DormancyReason.NO_FRAME_TIMEOUT,
                        OfficialWidgetWakePolicy.WakeChannel.FOREGROUND_LAUNCHER,
                        false));

        //    Only when FLAG_STOPPED canceled Chery's PendingIntents does pre-wake rescue it
        assertEquals(
                OfficialWidgetWakePolicy.ControlPreWakeDecision.PRE_WAKE_THEN_CLICK,
                OfficialWidgetWakePolicy.evaluateControlPreWake(
                        false,
                        false,
                        true,
                        OfficialWidgetWakePolicy.DormancyReason.FORCE_STOPPED,
                        OfficialWidgetWakePolicy.WakeChannel.FOREGROUND_LAUNCHER,
                        false));

        // 3. Dormant / Force-stopped background-direct brand (Hongqi): pre-wake before clicking
        assertEquals(
                OfficialWidgetWakePolicy.ControlPreWakeDecision.PRE_WAKE_THEN_CLICK,
                OfficialWidgetWakePolicy.evaluateControlPreWake(
                        false,
                        false,
                        false,
                        OfficialWidgetWakePolicy.DormancyReason.FORCE_STOPPED,
                        OfficialWidgetWakePolicy.WakeChannel.FOREGROUND_LAUNCHER,
                        false));
        assertEquals(
                OfficialWidgetWakePolicy.ControlPreWakeDecision.PRE_WAKE_THEN_CLICK,
                OfficialWidgetWakePolicy.evaluateControlPreWake(
                        false,
                        false,
                        false,
                        OfficialWidgetWakePolicy.DormancyReason.NO_FRAME_TIMEOUT,
                        OfficialWidgetWakePolicy.WakeChannel.SHIZUKU_OFFSCREEN,
                        false));
    }

    @Test
    public void guardrail2ExemptsReadOnlyPacksAndAutoPushRefreshlessWidgets() {
        // Read-only brand packs (Deepal v1 read-only, Feifan, Ford)
        assertFalse(OfficialWidgetWakePolicy.isCardEligibleForRefreshWake(
                true, true, false, false, true, false, false));
        assertEquals(
                OfficialWidgetWakePolicy.ControlPreWakeDecision.NONE,
                OfficialWidgetWakePolicy.evaluateControlPreWake(
                        true,
                        false,
                        false,
                        OfficialWidgetWakePolicy.DormancyReason.FORCE_STOPPED,
                        OfficialWidgetWakePolicy.WakeChannel.FOREGROUND_LAUNCHER,
                        false));

        // Auto-push refreshless cards (e.g. OnStar with no refresh button)
        assertFalse(OfficialWidgetWakePolicy.isCardEligibleForRefreshWake(
                false, true, false, false, false, false, false));

        // Unconfigured or confirmation-active cards
        assertFalse(OfficialWidgetWakePolicy.isCardEligibleForRefreshWake(
                false, true, true, false, true, false, false));
        assertFalse(OfficialWidgetWakePolicy.isCardEligibleForRefreshWake(
                false, true, false, true, true, false, false));

        // Normal refreshable card (Hongqi, BYD, Galaxy, Lynk, etc.)
        assertTrue(OfficialWidgetWakePolicy.isCardEligibleForRefreshWake(
                false, true, false, false, true, false, false));
        assertTrue(OfficialWidgetWakePolicy.isCardEligibleForRefreshWake(
                false, true, false, false, false, true, false));
    }

    @Test
    public void guardrail3ProtectsProximityLockedScreenPostWakeDirectionAndNoControlReplay() throws Exception {
        // BLE proximity never wakes foreground or offscreen virtual display
        assertEquals(
                OfficialWidgetWakePolicy.WakeChannel.NONE,
                OfficialWidgetWakePolicy.resolveControlWakeChannel(
                        true, false, true, true, true, false, true));

        // Locked or screen-off without Shizuku never pops onto main screen
        assertEquals(
                OfficialWidgetWakePolicy.WakeChannel.NONE,
                OfficialWidgetWakePolicy.resolveControlWakeChannel(
                        false, true, false, true, true, true, true));
        assertEquals(
                OfficialWidgetWakePolicy.WakeChannel.NONE,
                OfficialWidgetWakePolicy.resolveControlWakeChannel(
                        false, true, false, true, false, false, true));

        // Post-wake directional safety prevents reverse-toggling an already-locked car
        assertEquals(
                OfficialWidgetWakePolicy.PostWakeControlCheck.ALREADY_AT_TARGET_DIRECTION,
                OfficialWidgetWakePolicy.evaluatePostWakeControlSafety(
                        true, true, true, "item_1", "item_1",
                        ControlDirection.LOCK, ControlDirection.UNLOCK));
        assertEquals(
                OfficialWidgetWakePolicy.PostWakeControlCheck.PROCEED_CLICK,
                OfficialWidgetWakePolicy.evaluatePostWakeControlSafety(
                        true, true, true, "item_1", "item_1",
                        ControlDirection.LOCK, ControlDirection.LOCK));
        assertEquals(
                OfficialWidgetWakePolicy.PostWakeControlCheck.PROCEED_CLICK,
                OfficialWidgetWakePolicy.evaluatePostWakeControlSafety(
                        true, true, true, "item_2", "item_2",
                        null, null));
        assertEquals(
                OfficialWidgetWakePolicy.PostWakeControlCheck.ABORT_UNUSABLE_OR_CHANGED,
                OfficialWidgetWakePolicy.evaluatePostWakeControlSafety(
                        false, true, true, "item_1", "item_1",
                        ControlDirection.LOCK, ControlDirection.LOCK));

        // 5s TIMEOUT_NO_FRAME only wakes & refreshes telemetry when eligible; never for proximity or foregroundLaunch
        assertTrue(OfficialWidgetWakePolicy.shouldWakeAndRefreshOnlyAfterControlNoFrameTimeout(
                false, false, false, true, OfficialWidgetWakePolicy.WakeChannel.FOREGROUND_LAUNCHER, false));
        assertFalse(OfficialWidgetWakePolicy.shouldWakeAndRefreshOnlyAfterControlNoFrameTimeout(
                false, true, false, true, OfficialWidgetWakePolicy.WakeChannel.FOREGROUND_LAUNCHER, false));
        assertFalse(OfficialWidgetWakePolicy.shouldWakeAndRefreshOnlyAfterControlNoFrameTimeout(
                false, false, true, true, OfficialWidgetWakePolicy.WakeChannel.FOREGROUND_LAUNCHER, false));

        // Source-level guardrail verification: 5s control timeout recovery NEVER dispatches a control click
        String routerSrc = readUtf8(resolveFile(
                "src/main/java/com/otrong/carcontrol/phone/ActionRouter.java",
                "android/app/src/main/java/com/otrong/carcontrol/phone/ActionRouter.java"));
        int helperStart = routerSrc.indexOf("private boolean maybeWakeAndRefreshOnlyAfterControlNoFrameTimeout(");
        assertTrue("ActionRouter must define maybeWakeAndRefreshOnlyAfterControlNoFrameTimeout", helperStart > 0);
        int helperEnd = routerSrc.indexOf("void refresh(GalaxyWidgets.RefreshResult result)", helperStart);
        assertTrue(helperEnd > helperStart);
        String helperBody = routerSrc.substring(helperStart, helperEnd);
        assertTrue(helperBody.contains("refreshInternal("));
        assertFalse("5s control no-frame recovery must NEVER click control buttons",
                helperBody.contains("clickAuthorized"));
    }

    @Test
    public void actionableDormancyCopyAndAllBrandZeroHardcodingContractHold() throws Exception {
        OfficialWidgetWakePolicy.PackageRuntimeState stopped =
                OfficialWidgetWakePolicy.fromPackageMetadata(
                        true, OfficialWidgetWakePolicy.APP_INFO_FLAG_STOPPED, true, false, "");
        OfficialWidgetWakePolicy.PackageRuntimeState alive =
                OfficialWidgetWakePolicy.fromPackageMetadata(true, 0, true, false, "");

        String stoppedNote = OfficialWidgetWakePolicy.formatRefreshTimeoutNote(
                "红旗智联", stopped, false, false, false, false, true, "12/29 22:54", false);
        assertTrue(stoppedNote.contains("红旗智联"));
        assertTrue(stoppedNote.contains("强停"));

        String dormantNote = OfficialWidgetWakePolicy.formatRefreshTimeoutNote(
                "红旗智联", alive, false, false, false, false, true, "12/29 22:54", false);
        assertTrue(dormantNote.contains("红旗智联"));
        assertTrue(dormantNote.contains("休眠"));

        String sameTimeNote = OfficialWidgetWakePolicy.formatRefreshTimeoutNote(
                "红旗智联", alive, false, false, true, true, true, "12/29 22:54", false);
        assertEquals("卡片已回传，车况时间仍为 12/29 22:54", sameTimeNote);

        assertTrue(PhoneCockpitCard.NO_REPLY_HINT.contains("暂未收到"));
        assertTrue(PhoneCockpitCard.NO_REPLY_HINT.contains("休眠"));
        assertTrue(PhoneCockpitCard.REFRESH_WATCHDOG_TIMEOUT_MS > GalaxyWidgets.MAX_REFRESH_WAIT_MS);

        // Verify OfficialWidgetWakePolicy contains zero hardcoded car brand IDs or vendor package names
        String policySrc = readUtf8(resolveFile(
                "src/main/java/com/otrong/carcontrol/phone/OfficialWidgetWakePolicy.java",
                "android/app/src/main/java/com/otrong/carcontrol/phone/OfficialWidgetWakePolicy.java"));
        List<String> forbiddenHardcodes = Arrays.asList(
                "com.sunao.qm", "com.chery.", "com.byd.", "com.geely.", "HONGQI", "CHERY", "DEEPAL");
        for (int i = 0; i < forbiddenHardcodes.size(); i++) {
            String token = forbiddenHardcodes.get(i);
            assertFalse("Policy must not hardcode brand/package token: " + token, policySrc.contains(token));
        }

        // Verify compatibility across external brand-packs/*.json definitions
        File packsDir = resolveDir("../../brand-packs", "../brand-packs", "brand-packs");
        File[] jsonFiles = packsDir.listFiles();
        assertTrue(jsonFiles != null && jsonFiles.length >= 50);
        int verifiedPacks = 0;
        for (int i = 0; i < jsonFiles.length; i++) {
            File f = jsonFiles[i];
            if (!f.isFile() || !f.getName().endsWith(".json") || "catalog.json".equals(f.getName())) {
                continue;
            }
            JSONObject obj = new JSONObject(readUtf8(f));
            if (!obj.has("id") || !obj.has("packageName")) {
                continue;
            }
            verifiedPacks++;
            boolean hasControls = obj.has("controls") && !obj.isNull("controls");
            boolean readOnly = !hasControls && !obj.has("ownerButtons");
            boolean fgLaunch = hasControls && obj.getJSONObject("controls").optBoolean("foregroundLaunch", false);
            OfficialWidgetWakePolicy.ControlPreWakeDecision stoppedDecision =
                    OfficialWidgetWakePolicy.evaluateControlPreWake(
                            readOnly,
                            false,
                            fgLaunch,
                            OfficialWidgetWakePolicy.DormancyReason.FORCE_STOPPED,
                            OfficialWidgetWakePolicy.WakeChannel.FOREGROUND_LAUNCHER,
                            false);
            if (readOnly) {
                assertEquals(f.getName(), OfficialWidgetWakePolicy.ControlPreWakeDecision.NONE, stoppedDecision);
            } else {
                assertEquals(f.getName(),
                        OfficialWidgetWakePolicy.ControlPreWakeDecision.PRE_WAKE_THEN_CLICK, stoppedDecision);
            }
        }
        assertTrue("Expected >= 50 active brand pack JSON specs, saw " + verifiedPacks, verifiedPacks >= 50);
    }

    private static File resolveFile(String... candidates) {
        for (int i = 0; i < candidates.length; i++) {
            File f = new File(candidates[i]);
            if (f.isFile()) return f;
        }
        throw new IllegalStateException("File not found in " + new File(".").getAbsolutePath());
    }

    private static File resolveDir(String... candidates) {
        for (int i = 0; i < candidates.length; i++) {
            File d = new File(candidates[i]);
            if (d.isDirectory()) return d;
        }
        throw new IllegalStateException("Directory not found in " + new File(".").getAbsolutePath());
    }

    private static String readUtf8(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
