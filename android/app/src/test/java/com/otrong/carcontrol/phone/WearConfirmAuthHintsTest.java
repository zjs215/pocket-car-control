package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * End-to-end policy and closed-loop unit tests for wearable confirmation disable hints,
 * pure-background brand accidental foreground-launch lock-screen guidance, and switchStateCheck=false
 * direction-unknown control usability across ActionRouter and QuickSettingsTilePolicy.
 */
public final class WearConfirmAuthHintsTest {

    @Test public void homeArmedControlCardExpandsWhenWearConfirmOrUnnecessaryFgLaunchActiveAndCollapsesWhenDirect() {
        // When armed with wearable confirmation on, status expands with guidance
        assertTrue(ControlPolicy.shouldExpandArmedControlHint(true, true, false, false, false));
        String wearConfirmHint = ControlPolicy.armedControlStatusHint(true, true, false);
        assertTrue(wearConfirmHint.contains("授权确认"));
        assertFalse(wearConfirmHint.contains("一键设为无感直控"));

        // When armed with pure-background brand accidentally enabling foregroundLaunch, status expands
        assertTrue(ControlPolicy.shouldExpandArmedControlHint(true, false, true, false, false));
        String fgLaunchHint = ControlPolicy.armedControlStatusHint(true, false, true);
        assertTrue(fgLaunchHint.contains("允许跳转官方 App 执行"));
        assertTrue(fgLaunchHint.contains("授权确认"));
        assertFalse(fgLaunchHint.contains("一键设为无感直控"));

        // Both active simultaneously mentions both
        String combinedHint = ControlPolicy.armedControlStatusHint(true, true, true);
        assertTrue(combinedHint.contains("允许跳转官方 App 执行"));
        assertFalse(combinedHint.contains("一键设为无感直控"));

        // Once all set to seamless direct control & no pending confirmations, card collapses cleanly
        assertFalse(ControlPolicy.shouldExpandArmedControlHint(true, false, false, false, false));
        assertTrue(ControlPolicy.armedControlStatusHint(true, false, false).contains("无感直控"));
        assertTrue(ControlPolicy.armedControlStatusHint(false, false, false).contains("车控已授权"));

        // Pending voice or phone confirmation still expands status
        assertTrue(ControlPolicy.shouldExpandArmedControlHint(true, false, false, true, false));
        assertTrue(ControlPolicy.shouldExpandArmedControlHint(true, false, false, false, true));
        assertTrue(ControlPolicy.shouldExpandArmedControlHint(false, false, false, false, false));
    }

    @Test public void enableDialogConfirmationTopHintAndWearTriggerDialogAlignTruthfulDefaults() throws Exception {
        String topHint = ControlPolicy.confirmationDialogTopHint();
        assertTrue(topHint.contains("默认需二次确认"));
        assertTrue(topHint.contains("米家语音默认直控"));
        assertFalse(topHint.contains("一键设为无感直控"));

        String wearDialogHint = ControlPolicy.wearTriggerModeHint(false);
        assertTrue(wearDialogHint.contains("手表/手环默认二次确认"));
        assertTrue(wearDialogHint.contains("米家语音默认直控"));
        assertTrue(wearDialogHint.contains("车控授权 → 授权确认"));
        assertTrue(ControlPolicy.wearTriggerModeHint(true).contains("免穿戴端二次确认框"));

        // Built-in brands (Galaxy / Lynk & Co)
        String galaxyIntro = ControlPolicy.enableControlDialogIntro(BrandConfig.GALAXY);
        assertTrue(galaxyIntro.contains("手表/手环默认需二次确认"));
        assertTrue(galaxyIntro.contains("米家语音默认直控"));
        assertTrue(galaxyIntro.contains("车控授权 → 授权确认"));
        assertFalse(galaxyIntro.contains("穿戴和米家语音默认均需确认"));

        String lynkIntro = ControlPolicy.enableControlDialogIntro(BrandConfig.LYNKCO);
        assertTrue(lynkIntro.contains("手表/手环默认需二次确认"));
        assertTrue(lynkIntro.contains("领克语音无需穿戴设备"));

        // External controls brand (e.g. Deepal / Li Auto)
        Path packDir = List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
        BrandConfig deepal = new BrandConfig(
                BrandPackStore.verified(Files.readAllBytes(packDir.resolve("deepal-v4.brandpack"))));
        String deepalIntro = ControlPolicy.enableControlDialogIntro(deepal);
        assertTrue(deepalIntro.contains("手表/手环默认需二次确认"));
        assertTrue(deepalIntro.contains("米家语音默认直控"));
        assertTrue(deepalIntro.contains("车控授权 → 授权确认"));
        assertFalse(deepalIntro.contains("穿戴和米家语音默认均需确认"));

        BrandConfig lixiang = new BrandConfig(
                BrandPackStore.verified(Files.readAllBytes(packDir.resolve("lixiang-v3.brandpack"))));
        String lixiangIntro = ControlPolicy.enableControlDialogIntro(lixiang);
        assertTrue(lixiangIntro.contains("授权驾驶可能启动车辆"));
        assertFalse(lixiangIntro.contains("穿戴和米家语音默认均需确认"));
    }

    @Test public void pureBackgroundBrandForegroundLaunchHintsAndLockscreenQueueGuidance() {
        // Settings hint preserves "纯后台广播车型无需开启" and explains lock-screen unlock impact
        String undeclaredHint = ForegroundLaunchPolicy.settingsHint(false, "深蓝汽车");
        assertTrue(undeclaredHint.contains("纯后台广播车型无需开启"));
        assertTrue(undeclaredHint.contains("锁屏控车将需解锁手机确认"));
        assertTrue(undeclaredHint.contains("车控授权 → 授权确认"));

        // Seamless one-tap reset unchecks foregroundLaunch only when brand does NOT declare foregroundLaunch
        assertTrue(ForegroundLaunchPolicy.shouldResetOnSeamlessDirectControl(false));
        assertFalse(ForegroundLaunchPolicy.shouldResetOnSeamlessDirectControl(true));

        // Dispatched note appends disable hint only when canDisableInAuthSettings is true
        String normalDispatched = ForegroundLaunchPolicy.dispatchedNote("奇瑞汽车", true, false);
        assertFalse(normalDispatched.contains("车控授权 → 授权确认"));
        String accidentalDispatched = ForegroundLaunchPolicy.dispatchedNote("深蓝汽车", true, true);
        assertTrue(accidentalDispatched.contains("车控授权 → 授权确认"));
        assertTrue(accidentalDispatched.contains("允许跳转官方 App 执行"));

        // LockedActionQueue queued receipt, unlock notification, and post-unlock L3 confirm card
        String l1Receipt = LockedActionQueue.queuedDispatchNote(
                "深蓝汽车", CarAction.CLIMATE, false,
                LockedActionQueue.RiskTier.L1_LOW,
                LockedActionQueue.HighRiskMode.AUTO_ON_UNLOCK,
                true);
        assertTrue(l1Receipt.contains("车控授权 → 授权确认"));
        assertTrue(l1Receipt.contains("允许跳转官方 App 执行"));
        assertTrue(l1Receipt.contains("锁屏静默直控"));

        String declaredReceipt = LockedActionQueue.queuedDispatchNote(
                "奇瑞汽车", CarAction.CLIMATE, false,
                LockedActionQueue.RiskTier.L1_LOW,
                LockedActionQueue.HighRiskMode.AUTO_ON_UNLOCK,
                false);
        assertFalse(declaredReceipt.contains("恢复锁屏静默直控"));

        String unlockNoticeBody = LockedActionQueue.notificationBody(
                "深蓝汽车",
                LockedActionQueue.RiskTier.L2_ELEVATED,
                LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK,
                true);
        assertTrue(unlockNoticeBody.contains("车控授权 → 授权确认"));
        assertTrue(unlockNoticeBody.contains("允许跳转官方 App 执行"));

        LockedActionQueue queue = new LockedActionQueue();
        LockedActionQueue.QueuedContinuation enqueued = queue.enqueue(
                "DEEPAL", "veh_1", "com.changan.deepal", "深蓝汽车",
                CarAction.TRUNK, ControlDirection.OPEN, false,
                LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK,
                true, 1_000L);
        assertNotNull(enqueued);
        assertTrue(enqueued.canDisableInAuthSettings());

        LockedActionQueue.PollOutcome unlocked = queue.pollOnUnlock(2_000L, "DEEPAL", "veh_1", true);
        assertEquals(LockedActionQueue.PollStatus.AWAITING_POST_UNLOCK_CONFIRM, unlocked.status());
        assertNotNull(unlocked.continuation());
        assertTrue(unlocked.continuation().canDisableInAuthSettings());

        String postUnlockBody = LockedActionQueue.postUnlockConfirmBody(unlocked.continuation());
        assertTrue(postUnlockBody.contains("车控授权 → 授权确认"));
        assertTrue(postUnlockBody.contains("允许跳转官方 App 执行"));
        assertTrue(postUnlockBody.contains("恢复锁屏静默直控"));
    }

    @Test public void directionUnknownBlockedReasonDecorationAndSwitchStateCheckClosedLoopBypass() {
        BrandAdapter.Target target = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 5, 10L, "slot_trunk", "fp_trunk", "后备箱", "", null, null, 0L);
        BrandAdapter.Control unknownDirControl = new BrandAdapter.Control(
                target, "请在手机核对尾门状态", "unknown", "后备箱");
        BrandAdapter.Control loadingControl = new BrandAdapter.Control(
                target, "加载中", "loading", "后备箱");
        BrandAdapter.Control unmappedControl = new BrandAdapter.Control(
                null, "状态未知，请在官方 App 核对", "unknown", "");

        assertTrue(GarageApp.isDirectionUnknownBlock(unknownDirControl));
        assertFalse(GarageApp.isDirectionUnknownBlock(loadingControl));
        assertFalse(GarageApp.isDirectionUnknownBlock(unmappedControl));

        // 1. When switchStateCheck = true: blocked reason is decorated with disable guidance (idempotent)
        String decorated = ControlPolicy.decorateWearDirectionBlockReason(
                unknownDirControl.blockedReason(),
                GarageApp.isDirectionUnknownBlock(unknownDirControl),
                true);
        assertTrue(decorated.contains("请在手机核对尾门状态"));
        assertTrue(decorated.contains("车控授权 → 授权确认"));
        assertTrue(decorated.contains("开关状态确认"));
        assertEquals(decorated, ControlPolicy.decorateWearDirectionBlockReason(decorated, true, true));

        // Non-direction-unknown blocks (e.g. loading) are NOT decorated with switchStateCheck disable hint
        assertEquals("加载中", ControlPolicy.decorateWearDirectionBlockReason("加载中", false, true));

        // ActionRouter usability & wearBlockedReason when switchStateCheck = true
        assertFalse(ActionRouter.isControlUsableWithStatePolicy(unknownDirControl, true));
        String routerBlockedWhenChecked = ActionRouter.resolveWearBlockedReason(
                unknownDirControl, "未映射", "", true);
        assertEquals(decorated, routerBlockedWhenChecked);

        // 2. Closed-loop Fix 2: when switchStateCheck = false, direction-unknown control with valid target
        // passes ActionRouter usability, wearBlockedReason, and QuickSettingsTilePolicy evaluation + consume!
        assertTrue(ActionRouter.isControlUsableWithStatePolicy(unknownDirControl, false));
        assertEquals("", ActionRouter.resolveWearBlockedReason(unknownDirControl, "未映射", "", false));

        // Non-direction-unknown or targetless controls remain safely blocked even when switchStateCheck = false
        assertFalse(ActionRouter.isControlUsableWithStatePolicy(loadingControl, false));
        assertEquals("加载中", ActionRouter.resolveWearBlockedReason(loadingControl, "未映射", "", false));
        assertFalse(ActionRouter.isControlUsableWithStatePolicy(unmappedControl, false));

        // QuickSettingsTilePolicy closed-loop check for slotState="unknown" + non-empty blockedReason
        assertEquals(QuickSettingsTilePolicy.TileState.UNAVAILABLE,
                QuickSettingsTilePolicy.evaluate(CarAction.TRUNK, true, unknownDirControl, true).state());
        QuickSettingsTilePolicy.Presentation bypassedTile =
                QuickSettingsTilePolicy.evaluate(CarAction.TRUNK, true, unknownDirControl, false);
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, bypassedTile.state());
        QuickSettingsTilePolicy.Request tileReq =
                new QuickSettingsTilePolicy.Request(CarAction.TRUNK, target, 100L);
        assertTrue(tileReq.consume(CarAction.TRUNK, unknownDirControl, 200L, false));
    }
}
