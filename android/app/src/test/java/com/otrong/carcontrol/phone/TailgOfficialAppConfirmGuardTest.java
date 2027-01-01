package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression suite verifying Tailg ({@code TAILG}) official confirmation dialog
 * protection ({@code TransparentDialogActivity}) across foreground policy, Shizuku virtual-display
 * exemptions (both bright-screen quiet mode and screen-off/locked jump queue), and user-facing
 * expectation copy.
 */
public final class TailgOfficialAppConfirmGuardTest {

    private static File resolveBrandPacksDir() {
        String[] candidates = new String[] {
                "../../brand-packs",
                "../brand-packs",
                "brand-packs"
        };
        for (int i = 0; i < candidates.length; i++) {
            File dir = new File(candidates[i]);
            if (dir.isDirectory()) {
                return dir;
            }
        }
        throw new IllegalStateException("brand-packs directory not found");
    }

    private static BrandPack loadBrandPack(String fileName) throws Exception {
        File file = new File(resolveBrandPacksDir(), fileName);
        byte[] raw = Files.readAllBytes(file.toPath());
        return BrandPack.parse(new JSONObject(new String(raw, StandardCharsets.UTF_8)));
    }

    @Test
    public void marksTailgActionsAsOfficialAppConfirmWhilePreservingXiaomiAndOtherBrands() throws Exception {
        BrandPack tailgPack = loadBrandPack("tailg.json");
        BrandConfig tailg = new BrandConfig(tailgPack);
        BrandConfig xiaomi = new BrandConfig(loadBrandPack("xiaomi.json"));
        BrandConfig chery = new BrandConfig(loadBrandPack("chery.json"));
        BrandConfig niu = new BrandConfig(loadBrandPack("niu.json"));

        CarAction[] tailgActions = new CarAction[] {
                CarAction.ENGINE,
                CarAction.LOCK,
                CarAction.FIND
        };
        for (int i = 0; i < tailgActions.length; i++) {
            CarAction action = tailgActions[i];
            assertTrue(action.name(), ForegroundLaunchPolicy.requiresTailgOfficialConfirm("TAILG", action));
            assertTrue(action.name(), ForegroundLaunchPolicy.requiresOfficialAppManualConfirm(
                    "TAILG", action, ControlDirection.OPEN));
            ForegroundLaunchPolicy.ExecutionDecision decEnabled =
                    ForegroundLaunchPolicy.resolveExecution(tailg, action, ControlDirection.UNLOCK, true);
            assertTrue(action.name(), decEnabled.declaredForeground());
            assertTrue(action.name(), decEnabled.officialAppConfirm());
            assertTrue(action.name(), decEnabled.effectiveForegroundLaunch());
            assertTrue(action.name(), decEnabled.requiresForegroundGate());
            assertTrue(action.name(), decEnabled.deferUntilUnlocked());

            ForegroundLaunchPolicy.ExecutionDecision decDisabled =
                    ForegroundLaunchPolicy.resolveExecution(tailg, action, ControlDirection.LOCK, false);
            assertTrue(action.name(), decDisabled.declaredForeground());
            assertTrue(action.name(), decDisabled.officialAppConfirm());
            assertFalse(action.name(), decDisabled.effectiveForegroundLaunch());
            assertTrue(action.name(), decDisabled.requiresForegroundGate());
            assertTrue(action.name(), decDisabled.deferUntilUnlocked());
        }

        // Foreground-jump save warning remains intact for Tailg
        assertTrue(ForegroundLaunchPolicy.brandRequiresForegroundJump(tailg));
        assertTrue(ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(tailg, true, false));

        // Xiaomi remains scoped strictly to door unlock; Chery & Niu remain false for officialAppConfirm
        assertTrue(ForegroundLaunchPolicy.requiresXiaomiOfficialConfirm(
                xiaomi.id, CarAction.LOCK, ControlDirection.UNLOCK));
        assertFalse(ForegroundLaunchPolicy.requiresXiaomiOfficialConfirm(
                xiaomi.id, CarAction.LOCK, ControlDirection.LOCK));
        assertFalse(ForegroundLaunchPolicy.requiresXiaomiOfficialConfirm(
                "TAILG", CarAction.LOCK, ControlDirection.UNLOCK));
        assertFalse(ForegroundLaunchPolicy.resolveExecution(
                chery, CarAction.LOCK, ControlDirection.UNLOCK, true).officialAppConfirm());
        assertFalse(ForegroundLaunchPolicy.resolveExecution(
                niu, CarAction.LOCK, ControlDirection.UNLOCK, true).officialAppConfirm());

        // ActionRouter per-action confirmation helper & confirmation prompt copy
        BrandAdapter.Target unlockTarget = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 1, 10L, "iv_lock", "fp_def_close",
                "车锁", WidgetTree.LOCKED, ControlDirection.UNLOCK, null, 10L);
        BrandAdapter.Target engineTarget = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 1, 10L, "iv_elect", "fp_close",
                "电源", "", ControlDirection.OPEN, null, 10L);
        assertTrue(ActionRouter.requiresPerActionOfficialAppConfirmation(tailg, CarAction.LOCK, unlockTarget));
        assertTrue(ActionRouter.requiresPerActionOfficialAppConfirmation(tailg, CarAction.ENGINE, engineTarget));
        assertEquals("已发起解锁，请在台铃智能 App 二次确认",
                ActionRouter.perActionOfficialConfirmationNote(tailg.appName, CarAction.LOCK, unlockTarget));
        assertEquals("已发起操作，请在台铃智能 App 二次确认",
                ActionRouter.perActionOfficialConfirmationNote(tailg.appName, CarAction.ENGINE, engineTarget));
    }

    @Test
    public void exemptsTailgFromBrightScreenQuietAndLockedOffscreenVirtualDisplayWhileQueueingForUnlock() throws Exception {
        BrandPack tailgPack = loadBrandPack("tailg.json");
        BrandConfig tailg = new BrandConfig(tailgPack);
        ForegroundLaunchPolicy.ExecutionDecision dec =
                ForegroundLaunchPolicy.resolveExecution(tailg, CarAction.ENGINE, ControlDirection.OPEN, true);

        // 1. Bright-screen unlocked watch/voice trigger: TripPolicy.quiet must return false so
        // TransparentDialogActivity pops on the main display instead of hiding in Shizuku virtual display
        assertFalse(TripPolicy.quiet(
                true,
                true,
                true,
                false,
                dec.deferUntilUnlocked(),
                dec.officialAppConfirm(),
                true));

        // 2. Screen-off / lockscreen trigger: LockedActionQueue.jumpEligible must return false for TAILG
        // so it enters the unlock continuation queue rather than expiring inside an invisible 5s virtual display
        LockedActionQueue queue = new LockedActionQueue();
        LockedActionQueue.QueuedContinuation tailgSlot = queue.enqueue(
                "TAILG",
                "veh_tailg_1",
                tailg.packageName,
                tailg.appName,
                CarAction.LOCK,
                ControlDirection.UNLOCK,
                true,
                LockedActionQueue.HighRiskMode.AUTO_ON_UNLOCK,
                false,
                1_000L);
        assertFalse(LockedActionQueue.jumpEligible(tailgSlot));
        assertFalse(queue.claimForJump(tailgSlot, 1_050L));
        assertEquals(LockedActionQueue.PollStatus.READY_TO_RESUME,
                queue.pollOnUnlock(1_200L, "TAILG", "veh_tailg_1", true).status());

        // Non-Tailg foreground brands remain jump-eligible when policy allows
        LockedActionQueue.QueuedContinuation cherySlot = queue.enqueue(
                "CHERY",
                "veh_chery_1",
                "com.digitalmall.chery",
                "奇瑞汽车",
                CarAction.CLIMATE,
                ControlDirection.OPEN,
                false,
                LockedActionQueue.HighRiskMode.AUTO_ON_UNLOCK,
                false,
                2_000L);
        assertTrue(LockedActionQueue.jumpEligible(cherySlot));

        // 3. Lockscreen expectation & Brand Center copy accurately reflect OFFICIAL_APP_CONFIRM
        assertEquals(LockscreenExpectationAndSelfTest.BehaviorTier.OFFICIAL_APP_CONFIRM,
                LockscreenExpectationAndSelfTest.resolveActionTier(
                        tailg, CarAction.ENGINE, ControlDirection.OPEN, false));
        assertEquals(LockscreenExpectationAndSelfTest.BehaviorTier.OFFICIAL_APP_CONFIRM,
                LockscreenExpectationAndSelfTest.resolveActionTier(
                        "TAILG", true, Collections.<CarAction>emptySet(),
                        CarAction.FIND, null, false));
        assertTrue(LockscreenExpectationAndSelfTest.brandCenterConditionCopy(tailgPack, false)
                .contains("确认弹窗"));
        assertTrue(LockscreenExpectationAndSelfTest.buildBrandActionMatrixSummary(
                tailg, Collections.<CarAction, BrandAdapter.Control>emptyMap(), false)
                .contains("确认弹窗"));
    }
}
