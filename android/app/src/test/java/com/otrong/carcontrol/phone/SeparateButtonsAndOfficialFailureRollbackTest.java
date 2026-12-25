package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class SeparateButtonsAndOfficialFailureRollbackTest {

    @Test
    public void separateButtonGuardSuppressesInCabinAndUnrelockedRepeatsWhileAllowingAbsentAndRemoteAcReturns() {
        SeparateButtonLockGuard guard = new SeparateButtonLockGuard();
        assertEquals(SeparateButtonLockGuard.State.UNKNOWN, guard.state());

        // 1. Fresh approach (UNKNOWN) allows initial proximity unlock
        assertEquals(SeparateButtonLockGuard.UnlockGate.ALLOW,
                guard.evaluateUnlock(false, false, true, false, 1_000_000L));
        guard.onAutoUnlockDispatched();
        assertEquals(SeparateButtonLockGuard.State.UNLOCKED, guard.state());

        // 2. While inside cabin with Car Audio connected (19:58:24 / 20:00:51 / 20:01:48 in FB-261224-J7GX),
        // pocket/cupholder RSSI dips must NEVER re-click UNLOCK on a SEPARATE_BUTTONS widget
        assertEquals(SeparateButtonLockGuard.UnlockGate.SKIP_ALREADY_UNLOCKED_IN_CABIN,
                guard.evaluateUnlock(false, true, true, false, 1_054_000L));
        assertEquals(SeparateButtonLockGuard.UnlockGate.SKIP_ALREADY_UNLOCKED_IN_CABIN,
                guard.evaluateUnlock(false, true, false, false, 1_201_000L));

        // 3. Even without Car Audio connected, when auto-lock is active and no lock or 25s absence occurred,
        // standing near the unlocked car across multipath fluctuations skips redundant UNLOCK clicks
        assertEquals(SeparateButtonLockGuard.UnlockGate.SKIP_ALREADY_UNLOCKED,
                guard.evaluateUnlock(false, false, true, false, 1_258_000L));

        // 4. When auto-lock is disabled/inactive and Car Audio is disconnected, open-lot manual fob lock
        // without a 25s BLE gap still permits return unlock
        assertEquals(SeparateButtonLockGuard.UnlockGate.ALLOW,
                guard.evaluateUnlock(false, false, false, false, 1_300_000L));

        // 5. Remote-AC pre-conditioning after >= 25s BLE absence (engineInferredLocked=true) promotes state
        // back to LOCKED even if Car Audio already auto-connected to the woken head unit, allowing ONE arrival unlock
        assertEquals(SeparateButtonLockGuard.UnlockGate.ALLOW,
                guard.evaluateUnlock(true, true, true, false, 2_000_000L));
        assertEquals(SeparateButtonLockGuard.State.LOCKED, guard.state());
        guard.onAutoUnlockDispatched();
        assertEquals(SeparateButtonLockGuard.UnlockGate.SKIP_ALREADY_UNLOCKED_IN_CABIN,
                guard.evaluateUnlock(false, true, true, false, 2_030_000L));
    }

    @Test
    public void separateButtonGuardHoldsPostLockBounceAndRollsBackOnOfficialFailure() {
        SeparateButtonLockGuard guard = new SeparateButtonLockGuard();

        // 1. Departure auto-lock at 19:54:59 (T = 100_000) enters 20s stabilization hold
        guard.onAutoLockDispatched(100_000L, true);
        assertEquals(SeparateButtonLockGuard.State.LOCKED, guard.state());

        // Multipath bounce 15s later (19:55:14, T = 115_000) is held in WAIT_POST_LOCK_STABILIZE instead of unlocking
        assertEquals(SeparateButtonLockGuard.UnlockGate.WAIT_POST_LOCK_STABILIZE,
                guard.evaluateUnlock(true, false, true, false, 115_000L));

        // Genuine return after 20s stabilization window (T = 120_500) unlocks cleanly
        assertEquals(SeparateButtonLockGuard.UnlockGate.ALLOW,
                guard.evaluateUnlock(true, false, true, false, 120_500L));

        // 2. Manual unlock immediately clears post-lock hold and latches UNLOCKED
        guard.onAutoLockDispatched(200_000L, true);
        guard.onManualControl(ControlDirection.UNLOCK);
        assertEquals(SeparateButtonLockGuard.State.UNLOCKED, guard.state());
        assertEquals(0L, guard.lastAutoLockDispatchedWallMs());
        assertEquals(SeparateButtonLockGuard.UnlockGate.SKIP_ALREADY_UNLOCKED_IN_CABIN,
                guard.evaluateUnlock(false, true, true, false, 205_000L));

        // 3. Departure auto-lock rejected 2s later by official widget ("指令执行失败" at 19:55:51 / 19:57:22 / 20:03:29)
        // rolls state back to UNLOCKED and clears post-lock hold
        guard.onAutoLockDispatched(300_000L, true);
        assertEquals(SeparateButtonLockGuard.State.LOCKED, guard.state());
        guard.onOfficialControlFailure(ControlDirection.LOCK);
        assertEquals(SeparateButtonLockGuard.State.UNLOCKED, guard.state());
        assertEquals(0L, guard.lastAutoLockDispatchedWallMs());
        // Walking back to close the ajar door does not spam UNLOCK on an already-unlocked car
        assertEquals(SeparateButtonLockGuard.UnlockGate.SKIP_ALREADY_UNLOCKED,
                guard.evaluateUnlock(false, false, true, false, 308_000L));
        // Leaving for >= 25s afterwards re-arms LOCKED via engineInferredLocked
        assertEquals(SeparateButtonLockGuard.UnlockGate.ALLOW,
                guard.evaluateUnlock(true, false, true, false, 345_000L));

        // 4. Official unlock failure rolls UNLOCKED back to LOCKED so retry/re-approach is not blocked
        guard.onAutoUnlockDispatched();
        assertEquals(SeparateButtonLockGuard.State.UNLOCKED, guard.state());
        guard.onOfficialControlFailure(ControlDirection.UNLOCK);
        assertEquals(SeparateButtonLockGuard.State.LOCKED, guard.state());
        assertEquals(SeparateButtonLockGuard.UnlockGate.ALLOW,
                guard.evaluateUnlock(false, false, true, false, 360_000L));
    }

    @Test
    public void engineAndNetworkArbiterRollBackOptimisticLockStateWhenOfficialWidgetReportsFailure() {
        CarProximityEngine engine = new CarProximityEngine();
        engine.onLocalLockTriggered();
        assertTrue(engine.isInferredLocked());
        assertTrue(engine.unlockConsumedForVisit());

        // Official widget returns "指令执行失败" 2s after click -> roll back inferredLocked while keeping visit latched
        engine.onLocalLockFailed();
        assertFalse(engine.isInferredLocked());
        assertTrue(engine.unlockConsumedForVisit());
        assertTrue(engine.recentTransitions().stream()
                .anyMatch(t -> "LOCAL_LOCK_FAILED".equals(t.toState())));

        // Manual unlock via CarProximityEngine.markUnlocked() latches unlockConsumedForVisit and clears inferredLocked
        engine.onSignalTick(0L, false, 0L, 1_000_000L);
        engine.onSignalTick(30_000L, false, 0L, 1_030_000L);
        assertTrue(engine.isInferredLocked());
        assertFalse(engine.unlockConsumedForVisit());
        engine.markUnlocked();
        assertFalse(engine.isInferredLocked());
        assertTrue(engine.unlockConsumedForVisit());
        assertTrue(engine.unlockDispatchedThisApproach());

        // NetworkProximityArbiter: rolling back a failed unconfirmed lock prevents false 45s HOME transition
        NetworkProximityArbiter arbiter = new NetworkProximityArbiter();
        NetworkSuppressionGate.WifiSnapshot homeWifi =
                new NetworkSuppressionGate.WifiSnapshot("Home_5G", -55, true);
        arbiter.update(true, homeWifi, true, true, false, 10_000L);
        assertEquals(NetworkProximityArbiter.State.HOME, arbiter.state());

        arbiter.lockResult(false, 1_000_000L, 12_000L);
        assertEquals(NetworkProximityArbiter.State.DEPARTURE, arbiter.state());

        arbiter.lockFailed();
        assertEquals(NetworkProximityArbiter.State.CHECKING, arbiter.state());
        // Advancing past the 45s EXIT_MS deadline must NOT mark timedOut ("上锁结果未确认，请核对车锁")
        arbiter.update(true, homeWifi, true, true, false, 70_000L);
        assertEquals("智能互斥 · Wi-Fi 优先，监听本车靠近", arbiter.status());
    }

    @Test
    public void officialFailureSingleEventAndLockPreconditionGuidanceEliminateDuplicateInvertedLogs() {
        // 1. 3-arg overload remains backwards-compatible, 4-arg lockAttempt adds physical lock precondition checks
        String genericUnlockHint = ActionRouter.officialControlFailureHint("长安引力域", false, false, false);
        assertEquals("请打开「长安引力域」核对网络与车辆连接状态", genericUnlockHint);

        String lockFailureHint = ActionRouter.officialControlFailureHint("长安引力域", false, false, true);
        assertTrue(lockFailureHint.contains("车门/尾门是否关严"));
        assertTrue(lockFailureHint.contains("车钥匙是否在车内"));
        assertTrue(lockFailureHint.contains("完全下电"));
        assertTrue(lockFailureHint.contains("核对网络与车辆连接状态"));

        String lockedScreenLockFailure = ActionRouter.officialControlFailureHint("长安引力域", false, true, true);
        assertTrue(lockedScreenLockFailure.contains("车门/尾门是否关严"));
        assertTrue(lockedScreenLockFailure.contains("允许锁屏联网"));
        assertFalse(lockedScreenLockFailure.contains("允许自启动"));

        String lockedScreenNonLockFailure = ActionRouter.officialControlFailureHint("长安引力域", false, true, false);
        assertTrue(lockedScreenNonLockFailure.contains("车辆当前状态是否允许远控"));
        assertTrue(lockedScreenNonLockFailure.contains("允许锁屏联网"));
        assertFalse(lockedScreenNonLockFailure.contains("允许自启动"));

        String batteryRestrictedLockFailure = ActionRouter.officialControlFailureHint("长安引力域", true, true, true);
        assertTrue(batteryRestrictedLockFailure.contains("省电策略设为无限制"));
        assertTrue(batteryRestrictedLockFailure.contains("开启自启动与后台运行"));
        assertTrue(batteryRestrictedLockFailure.contains("车门/尾门是否关严"));

        // 2. Direction resolution covers both STATEFUL_SINGLE and SEPARATE_BUTTONS lock/unlock actions
        assertEquals(ControlDirection.LOCK, ActionRouter.resolveLockOrUnlockDirection(
                CarAction.LOCK, null, null, GenericKeyEligibility.LockMode.SEPARATE_BUTTONS));
        assertEquals(ControlDirection.UNLOCK, ActionRouter.resolveLockOrUnlockDirection(
                CarAction.UNLOCK, null, null, GenericKeyEligibility.LockMode.SEPARATE_BUTTONS));
        assertEquals(ControlDirection.LOCK, ActionRouter.resolveLockOrUnlockDirection(
                CarAction.LOCK, ControlDirection.LOCK, null, GenericKeyEligibility.LockMode.STATEFUL_SINGLE));
        assertTrue(ActionRouter.isLockAttempt(
                CarAction.LOCK, null, null, GenericKeyEligibility.LockMode.SEPARATE_BUTTONS));
        assertFalse(ActionRouter.isLockAttempt(
                CarAction.UNLOCK, null, null, GenericKeyEligibility.LockMode.SEPARATE_BUTTONS));

        // 3. Separate-buttons dispatch note accurately states official receipt observation instead of lock-state readback
        assertEquals("已点按官方小组件，等待官方状态回执", ActionRouter.proximityDispatchedNote(true));
        assertEquals("已点按官方小组件，等待锁态回读", ActionRouter.proximityDispatchedNote(false));

        // 4. Failure UI event records exactly ONE non-inverted warning entry while keeping combined lastResult
        String title = "长安引力域小组件返回「指令执行失败」";
        assertEquals(title + " · " + lockFailureHint, GarageApp.formatFailureResultText(title, lockFailureHint));
        List<Runnable> delayed = new ArrayList<>();
        List<List<GarageApp.UiEvent>> writes = new ArrayList<>();
        UiEventLog log = new UiEventLog(delayed::add, writes::add);
        log.append(GarageApp.buildFailureUiEvent(1234L, title, lockFailureHint));
        assertEquals(1, log.snapshot().size());
        assertEquals(title, log.snapshot().get(0).title());
        assertEquals(lockFailureHint, log.snapshot().get(0).detail());
        assertTrue(log.snapshot().get(0).warning());

        // 5. Car audio 10s departure-lock notices clearly warn slow-exit drivers across all setup & bind UIs
        String bindNotice = GenericKeyCarAudioMonitor.bindingSectionNotice();
        assertTrue(bindNotice.contains("10 秒"));
        assertTrue(bindNotice.contains("车门"));
        assertTrue(bindNotice.contains("不关联"));

        String step2Notice = GenericKeyCarAudioMonitor.wizardStep2Notice();
        assertTrue(step2Notice.contains("10 秒"));
        assertTrue(step2Notice.contains("车门"));
        assertTrue(step2Notice.contains("暂不关联"));

        String step3Hint = GenericKeyCarAudioMonitor.wizardStep3ActiveHint();
        assertTrue(step3Hint.contains("10 秒"));
        assertTrue(step3Hint.contains("门未关"));
        assertTrue(step3Hint.contains("取消关联"));
    }
}
