package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit tests verifying rear-screen and built-in widget secondary confirmation alignment:
 * 1) In-widget official confirmation auto-submit for Galaxy & Geely alongside Lynk, plus
 *    auto-submit ordering before rear-screen NEED_FLIP_UNLOCK notification;
 * 2) Post-unlock direct continuation (AUTO_ON_UNLOCK) for rear-screen verified locked triggers
 *    without requiring Shizuku virtual display, while preserving SINGLE_TAP and UNLOCKED_ONLY gates.
 */
public final class RearScreenPhoneConfirmAlignmentTest {

    @Test
    public void galaxyAndGeelyInCardConfirmationMappingAndPromptSafety() {
        BrandAdapter.Target galaxyUnlockTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 11, 4L, "wgFun1Container", "fp-unlock",
                "解锁车门", WidgetTree.LOCKED, ControlDirection.UNLOCK, null, 0L);
        BrandAdapter.Target galaxyLockTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 11, 4L, "wgFun1Container", "fp-lock",
                "上锁车门", WidgetTree.UNLOCKED, ControlDirection.LOCK, null, 0L);
        BrandAdapter.Target galaxyTrunkTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 11, 4L, "wgFun2Container", "fp-trunk",
                "后备箱", "", null, null, 0L);
        BrandAdapter.Target geelyClimateOpenTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GEELY, 12, 7L, "wgFun2Container", "fp-air-open",
                "开启空调", "", ControlDirection.OPEN, null, 0L);
        BrandAdapter.Target geelyVentOpenTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GEELY, 12, 7L, "wgFun3Container", "fp-vent-open",
                "车窗微开", "", ControlDirection.OPEN, null, 0L);
        BrandAdapter.Target geelyFindTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GEELY, 12, 7L, "wgFun4Container", "fp-find",
                "寻车", "", null, null, 0L);
        BrandAdapter.Target zeekrLockTarget = new BrandAdapter.Target(
                BrandConfig.Brand.ZEEKR, 15, 2L, "fl_control_1", "fp-zlock",
                "解锁车门", WidgetTree.LOCKED, ControlDirection.UNLOCK, null, 0L);

        assertEquals(LynkConfirmation.UNLOCK,
                ActionRouter.inCardConfirmationForBrand(BrandConfig.GALAXY, false, CarAction.LOCK, galaxyUnlockTarget));
        assertEquals(LynkConfirmation.LOCK,
                ActionRouter.inCardConfirmationForBrand(BrandConfig.GALAXY, false, CarAction.LOCK, galaxyLockTarget));
        assertEquals(LynkConfirmation.TRUNK_TOGGLE,
                ActionRouter.inCardConfirmationForBrand(BrandConfig.GALAXY, false, CarAction.TRUNK, galaxyTrunkTarget));
        assertEquals(LynkConfirmation.CLIMATE_OPEN,
                ActionRouter.inCardConfirmationForBrand(BrandConfig.GEELY, false, CarAction.CLIMATE, geelyClimateOpenTarget));
        assertEquals(LynkConfirmation.VENT,
                ActionRouter.inCardConfirmationForBrand(BrandConfig.GEELY, false, CarAction.WINDOW_VENT, geelyVentOpenTarget));
        assertEquals(LynkConfirmation.FIND,
                ActionRouter.inCardConfirmationForBrand(BrandConfig.GEELY, false, CarAction.FIND, geelyFindTarget));
        assertNull(ActionRouter.inCardConfirmationForBrand(BrandConfig.ZEEKR, true, CarAction.LOCK, zeekrLockTarget));

        // Lynk keeps strict hasValidReading requirement
        BrandAdapter.Target lynkUnlockTarget = new BrandAdapter.Target(
                BrandConfig.Brand.LYNKCO, 21, 3L, "fr_kjck", "fp-lynk-unlock",
                "车锁", "", ControlDirection.UNLOCK, LynkWidgetIcons.Kind.CLOSED_LOCK, 0L);
        assertNull(ActionRouter.inCardConfirmationForBrand(BrandConfig.LYNKCO, false, CarAction.LOCK, lynkUnlockTarget));
        assertEquals(LynkConfirmation.UNLOCK,
                ActionRouter.inCardConfirmationForBrand(BrandConfig.LYNKCO, true, CarAction.LOCK, lynkUnlockTarget));

        // Voice directional override for Galaxy/Geely
        assertEquals(LynkConfirmation.TRUNK_OPEN,
                ActionRouter.inCardVoiceConfirmationForBrand(
                        BrandConfig.GALAXY, false, CarAction.TRUNK, galaxyTrunkTarget, LynkConfirmation.TRUNK_OPEN));

        // Galaxy & Geely official wg_middle_confirm_title matching
        assertTrue(LynkConfirmation.UNLOCK.matchesPromptForBrand(BrandConfig.GALAXY, "确认解锁车门？"));
        assertTrue(LynkConfirmation.UNLOCK.matchesPromptForBrand(BrandConfig.GALAXY, "确定要解锁车辆吗？"));
        assertTrue(LynkConfirmation.UNLOCK.matchesPromptForBrand(BrandConfig.GEELY, "确认开锁？"));
        assertTrue(LynkConfirmation.LOCK.matchesPromptForBrand(BrandConfig.GALAXY, "确认上锁车门？"));
        assertTrue(LynkConfirmation.LOCK.matchesPromptForBrand(BrandConfig.GEELY, "确定要锁车吗？"));
        assertTrue(LynkConfirmation.LOCK.matchesPromptForBrand(BrandConfig.GALAXY, "是否确认关锁？"));
        assertTrue(LynkConfirmation.TRUNK_TOGGLE.matchesPromptForBrand(BrandConfig.GALAXY, "确认开启后备箱？"));
        assertTrue(LynkConfirmation.TRUNK_TOGGLE.matchesPromptForBrand(BrandConfig.GALAXY, "确定要打开尾门吗？"));
        assertTrue(LynkConfirmation.TRUNK_OPEN.matchesPromptForBrand(BrandConfig.GALAXY, "确认开启行李箱？"));
        assertTrue(LynkConfirmation.CLIMATE_OPEN.matchesPromptForBrand(BrandConfig.GEELY, "确认要开启空调吗？"));
        assertTrue(LynkConfirmation.VENT.matchesPromptForBrand(BrandConfig.GEELY, "确认开启透气？"));
        assertTrue(LynkConfirmation.CLOSE.matchesPromptForBrand(BrandConfig.GEELY, "确定要关闭车窗吗？"));
        assertTrue(LynkConfirmation.FIND.matchesPromptForBrand(BrandConfig.GALAXY, "确认寻车？"));
        assertTrue(LynkConfirmation.FIND.matchesPromptForBrand(BrandConfig.GEELY, "确认闪灯鸣笛？"));
        assertTrue(LynkConfirmation.COOL_OPEN.matchesPromptForBrand(BrandConfig.GALAXY, "确认开启极速降温？"));
        assertTrue(LynkConfirmation.SENTRY_OPEN.matchesPromptForBrand(BrandConfig.GALAXY, "确认开启守卫模式？"));

        // Cross-direction & cross-action safety rejections (zero blind auto-click)
        assertFalse(LynkConfirmation.UNLOCK.matchesPromptForBrand(BrandConfig.GALAXY, "确认上锁车门？"));
        assertFalse(LynkConfirmation.UNLOCK.matchesPromptForBrand(BrandConfig.GALAXY, "确定要锁车吗？"));
        assertFalse(LynkConfirmation.UNLOCK.matchesPromptForBrand(BrandConfig.GALAXY, "确认车锁操作？"));
        assertFalse(LynkConfirmation.UNLOCK.matchesPromptForBrand(BrandConfig.GALAXY, "确认解锁后备箱？"));
        assertFalse(LynkConfirmation.UNLOCK.matchesPromptForBrand(BrandConfig.GALAXY, "是否确认操作？"));
        assertFalse(LynkConfirmation.LOCK.matchesPromptForBrand(BrandConfig.GALAXY, "确认解锁车辆？"));
        assertFalse(LynkConfirmation.LOCK.matchesPromptForBrand(BrandConfig.GALAXY, "确认开锁？"));
        assertFalse(LynkConfirmation.LOCK.matchesPromptForBrand(BrandConfig.GALAXY, "确认车锁操作？"));
        assertFalse(LynkConfirmation.VENT.matchesPromptForBrand(BrandConfig.GEELY, "确认关闭透气？"));
        assertFalse(LynkConfirmation.VENT.matchesPromptForBrand(BrandConfig.GEELY, "确认开启座舱通风？"));
        assertFalse(LynkConfirmation.CLIMATE_OPEN.matchesPromptForBrand(BrandConfig.GEELY, "确认关闭空调？"));

        // Existing Lynk prompt contract remains untouched
        assertFalse(LynkConfirmation.FIND.matches("确认寻车"));
        assertFalse(LynkConfirmation.FIND.matchesPromptForBrand(BrandConfig.LYNKCO, "确认寻车"));
    }

    @Test
    public void autoInCardConfirmationEntryIsolationAndObservationPolicy() {
        assertTrue(ActionRouter.supportsAutoInCardConfirmation(BrandConfig.LYNKCO));
        assertTrue(ActionRouter.supportsAutoInCardConfirmation(BrandConfig.GALAXY));
        assertTrue(ActionRouter.supportsAutoInCardConfirmation(BrandConfig.GEELY));
        assertFalse(ActionRouter.supportsAutoInCardConfirmation(BrandConfig.ZEEKR));

        // User-initiated entries prepare auto-confirmation on Galaxy & Geely
        assertTrue(ActionRouter.shouldPrepareInCardConfirmation(
                BrandConfig.GALAXY, ActionRouter.LegacyEntry.PHONE_WIDGET, LynkConfirmation.UNLOCK));
        assertTrue(ActionRouter.shouldPrepareInCardConfirmation(
                BrandConfig.GALAXY, ActionRouter.LegacyEntry.WEAR, LynkConfirmation.TRUNK_TOGGLE));
        assertTrue(ActionRouter.shouldPrepareInCardConfirmation(
                BrandConfig.GEELY, ActionRouter.LegacyEntry.QUICK_TILE, LynkConfirmation.CLIMATE_OPEN));
        assertTrue(ActionRouter.shouldPrepareInCardConfirmation(
                BrandConfig.GALAXY, ActionRouter.LegacyEntry.QUICK_ISLAND, LynkConfirmation.UNLOCK));
        assertTrue(ActionRouter.shouldPrepareInCardConfirmation(
                BrandConfig.GEELY, ActionRouter.LegacyEntry.MI_HOME, LynkConfirmation.VENT));

        // Automatic BLE proximity & phone-key entries on Galaxy stay strictly untouched
        assertFalse(ActionRouter.shouldPrepareInCardConfirmation(
                BrandConfig.GALAXY, ActionRouter.LegacyEntry.PROXIMITY, LynkConfirmation.LOCK));
        assertFalse(ActionRouter.shouldPrepareInCardConfirmation(
                BrandConfig.GALAXY, ActionRouter.LegacyEntry.PROXIMITY, null));
        assertFalse(ActionRouter.shouldPrepareInCardConfirmation(
                BrandConfig.GALAXY, ActionRouter.LegacyEntry.PHONE_KEY, null));
        assertFalse(ActionRouter.shouldPrepareInCardConfirmation(
                BrandConfig.GALAXY, ActionRouter.LegacyEntry.GENERIC_PROXIMITY, LynkConfirmation.LOCK));

        // Lynk proximity keeps its dedicated auto-confirmation path
        assertTrue(ActionRouter.shouldPrepareInCardConfirmation(
                BrandConfig.LYNKCO, ActionRouter.LegacyEntry.LYNK_PROXIMITY, LynkConfirmation.LOCK));

        // Rear screen / phone widget keeps in-flight observation active after auto-confirm click
        assertTrue(ActionRouter.shouldKeepObservationAfterAutoConfirm(ActionRouter.LegacyEntry.PHONE_WIDGET));
        assertTrue(ActionRouter.shouldKeepObservationAfterAutoConfirm(ActionRouter.LegacyEntry.LYNK_PROXIMITY));
        assertTrue(ActionRouter.shouldKeepObservationAfterAutoConfirm(ActionRouter.LegacyEntry.QUICK_ISLAND));
        assertEquals(5_000L, ActionRouter.postAutoConfirmWaitMs(ActionRouter.LegacyEntry.PHONE_WIDGET));
        assertEquals(9_000L, ActionRouter.postAutoConfirmWaitMs(ActionRouter.LegacyEntry.LYNK_PROXIMITY));

        // Single-flight exclusivity guard prevents overlapping card-level confirmation prompts
        BrandAdapter.Target galaxyTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 5, 1L, "wgFun1Container", "fp", "解锁车门",
                WidgetTree.LOCKED, ControlDirection.UNLOCK, null, 0L);
        assertTrue(ActionRouter.lynkRequiresExclusive(galaxyTarget, LynkConfirmation.UNLOCK));
        assertFalse(ActionRouter.lynkRequiresExclusive(galaxyTarget, null));
    }

    @Test
    public void rearLockedVerifiedContinuationResumesOnUnlockWithoutSecondAppConfirm() {
        // 1. Rear screen + allowWhileLocked + double-tap/face verified + Shizuku OFF:
        //    even L3 high-risk actions (e.g. TRUNK) resume immediately once main screen is unlocked.
        LockedActionQueue.HighRiskMode effectiveVerifiedNoShizuku =
                XiaomiRearEnhancementPolicy.resolveEffectiveJumpHighRiskMode(
                        LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK,
                        true,
                        true,
                        true,
                        false);
        assertEquals(LockedActionQueue.HighRiskMode.AUTO_ON_UNLOCK, effectiveVerifiedNoShizuku);

        LockedActionQueue queue = new LockedActionQueue();
        LockedActionQueue.QueuedContinuation verifiedSlot = queue.enqueue(
                "BYD",
                "veh-1",
                "com.byd.aeri.caranywhere",
                "比亚迪王朝",
                CarAction.TRUNK,
                ControlDirection.OPEN,
                false,
                effectiveVerifiedNoShizuku,
                false,
                LockedActionQueue.RiskTier.L3_HIGH_PHYSICAL,
                "开启后备箱",
                1_000L);
        assertNotNull(verifiedSlot);
        assertFalse(verifiedSlot.requiresPostUnlockConfirm());
        LockedActionQueue.PollOutcome verifiedOutcome =
                queue.pollOnUnlock(3_000L, "BYD", "veh-1", true, 0L, false);
        assertEquals(LockedActionQueue.PollStatus.READY_TO_RESUME, verifiedOutcome.status());

        // 2. Rear screen SINGLE_TAP without face auth (rearDoubleTapVerified == false):
        //    keeps CONFIRM_AFTER_UNLOCK for L3 high-risk actions to prevent accidental single-tap triggers.
        LockedActionQueue.HighRiskMode effectiveSingleTap =
                XiaomiRearEnhancementPolicy.resolveEffectiveJumpHighRiskMode(
                        LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK,
                        true,
                        true,
                        false,
                        false);
        assertEquals(LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK, effectiveSingleTap);

        LockedActionQueue singleTapQueue = new LockedActionQueue();
        singleTapQueue.enqueue(
                "BYD",
                "veh-1",
                "com.byd.aeri.caranywhere",
                "比亚迪王朝",
                CarAction.TRUNK,
                ControlDirection.OPEN,
                false,
                effectiveSingleTap,
                false,
                LockedActionQueue.RiskTier.L3_HIGH_PHYSICAL,
                "开启后备箱",
                1_000L);
        LockedActionQueue.PollOutcome singleTapOutcome =
                singleTapQueue.pollOnUnlock(3_000L, "BYD", "veh-1", true, 0L, false);
        assertEquals(LockedActionQueue.PollStatus.AWAITING_POST_UNLOCK_CONFIRM, singleTapOutcome.status());

        // 3. Explicit UNLOCKED_ONLY and non-rear triggers stay strictly preserved.
        assertEquals(
                LockedActionQueue.HighRiskMode.UNLOCKED_ONLY,
                XiaomiRearEnhancementPolicy.resolveEffectiveJumpHighRiskMode(
                        LockedActionQueue.HighRiskMode.UNLOCKED_ONLY,
                        true, true, true, false));
        assertEquals(
                LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK,
                XiaomiRearEnhancementPolicy.resolveEffectiveJumpHighRiskMode(
                        LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK,
                        false, true, true, false));
    }

    @Test
    public void staticSourceGuardAutoConfirmRunsBeforeRearNeedFlipUnlock() throws IOException {
        String routerSrc = readMainJava("ActionRouter.java");
        int methodStart = routerSrc.indexOf("private void finishControlObservation(PendingControl pending, boolean widgetUpdated, boolean timedOut)");
        assertTrue("finishControlObservation 3-arg overload must exist", methodStart >= 0);
        String body = routerSrc.substring(methodStart, Math.min(routerSrc.length(), methodStart + 6500));

        int autoSubmitIdx = body.indexOf("legacyLynk.submit(");
        int rearFlipIdx = body.indexOf("XiaomiRearEnhancementPolicy.ExecutionStage.NEED_FLIP_UNLOCK");
        assertTrue("auto-submit call must exist in finishControlObservation", autoSubmitIdx > 0);
        assertTrue("rear NEED_FLIP_UNLOCK fallback must exist in finishControlObservation", rearFlipIdx > 0);
        assertTrue(
                "In-card official confirmation auto-submit MUST execute before firing rear NEED_FLIP_UNLOCK",
                autoSubmitIdx < rearFlipIdx);

        String legacySrc = readMainJava("LegacyLynkConfirmation.java");
        assertTrue(
                "LegacyLynkConfirmation must match prompts using brand-aware matchesPromptForBrand",
                legacySrc.contains("matchesPromptForBrand(app.brand, prompt.title())"));
    }

    private static String readMainJava(String fileName) throws IOException {
        String rel = "src/main/java/com/otrong/carcontrol/phone/" + fileName;
        File[] candidates = new File[] {
            new File(rel),
            new File("app/" + rel),
            new File("android/app/" + rel)
        };
        for (int i = 0; i < candidates.length; i++) {
            if (candidates[i].isFile()) {
                return new String(Files.readAllBytes(candidates[i].toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError("Cannot locate " + fileName);
    }
}
