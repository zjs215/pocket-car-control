package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.*;

public final class LockscreenMvpBatch1Test {
    @Test public void classifiesRiskTiersAndTtlsAcrossFourWheelAndTwoWheelActions() {
        // L1 Low risk (60s): lock close, find, climate/defrost/purify/heat/cool/wheel
        assertEquals(LockedActionQueue.RiskTier.L1_LOW,
                LockedActionQueue.classifyRisk(CarAction.LOCK, ControlDirection.LOCK, false));
        assertEquals(LockedActionQueue.RiskTier.L1_LOW,
                LockedActionQueue.classifyRisk(CarAction.FIND, null, false));
        assertEquals(LockedActionQueue.RiskTier.L1_LOW,
                LockedActionQueue.classifyRisk(CarAction.CLIMATE, ControlDirection.OPEN, false));
        assertEquals(LockedActionQueue.RiskTier.L1_LOW,
                LockedActionQueue.classifyRisk(CarAction.WINDOW_OPEN, ControlDirection.CLOSE, false));
        assertEquals(60_000L, LockedActionQueue.RiskTier.L1_LOW.ttlMs);

        // L2 Elevated risk (30s): door unlock, open/vent windows, sunroof open, sentry, charge port open
        assertEquals(LockedActionQueue.RiskTier.L2_ELEVATED,
                LockedActionQueue.classifyRisk(CarAction.LOCK, ControlDirection.UNLOCK, false));
        assertEquals(LockedActionQueue.RiskTier.L2_ELEVATED,
                LockedActionQueue.classifyRisk(CarAction.UNLOCK, ControlDirection.UNLOCK, false));
        assertEquals(LockedActionQueue.RiskTier.L2_ELEVATED,
                LockedActionQueue.classifyRisk(CarAction.WINDOW_OPEN, ControlDirection.OPEN, false));
        assertEquals(LockedActionQueue.RiskTier.L2_ELEVATED,
                LockedActionQueue.classifyRisk(CarAction.WINDOW_VENT, ControlDirection.OPEN, false));
        assertEquals(LockedActionQueue.RiskTier.L2_ELEVATED,
                LockedActionQueue.classifyRisk(CarAction.SENTRY, ControlDirection.OPEN, false));
        assertEquals(30_000L, LockedActionQueue.RiskTier.L2_ELEVATED.ttlMs);

        // L3 High physical risk (20s): trunk, frunk, sliding doors, engine/power_on, remote drive, seat_open
        assertEquals(LockedActionQueue.RiskTier.L3_HIGH_PHYSICAL,
                LockedActionQueue.classifyRisk(CarAction.TRUNK, ControlDirection.OPEN, false));
        assertEquals(LockedActionQueue.RiskTier.L3_HIGH_PHYSICAL,
                LockedActionQueue.classifyRisk(CarAction.LI_FRUNK, ControlDirection.OPEN, false));
        assertEquals(LockedActionQueue.RiskTier.L3_HIGH_PHYSICAL,
                LockedActionQueue.classifyRisk(CarAction.ENGINE, ControlDirection.OPEN, false));
        assertEquals(LockedActionQueue.RiskTier.L3_HIGH_PHYSICAL,
                LockedActionQueue.classifyRisk(CarAction.LI_REMOTE, ControlDirection.OPEN, false));
        assertEquals(LockedActionQueue.RiskTier.L3_HIGH_PHYSICAL,
                LockedActionQueue.classifyRisk(CarAction.ENGINE, ControlDirection.OPEN, true));
        assertEquals(LockedActionQueue.RiskTier.L3_HIGH_PHYSICAL,
                LockedActionQueue.classifyRisk(CarAction.TRUNK, ControlDirection.OPEN, true));
        assertEquals(20_000L, LockedActionQueue.RiskTier.L3_HIGH_PHYSICAL.ttlMs);
    }

    @Test public void detectsStatefulToggleDriftWithoutBlockingStatelessOrSeparateButtons() {
        // STATEFUL_SINGLE lock button: queued UNLOCK while locked; owner physically unlocked car so
        // widget flipped to next action = LOCK -> target direction already satisfied, skip click!
        assertTrue(LockedActionQueue.isTargetDirectionAlreadySatisfied(
                ControlDirection.UNLOCK, ControlDirection.LOCK, false));
        assertTrue(LockedActionQueue.isTargetDirectionAlreadySatisfied(
                ControlDirection.LOCK, ControlDirection.UNLOCK, false));
        assertTrue(LockedActionQueue.isTargetDirectionAlreadySatisfied(
                ControlDirection.OPEN, ControlDirection.CLOSE, false));

        // Still needing queued direction -> must NOT skip
        assertFalse(LockedActionQueue.isTargetDirectionAlreadySatisfied(
                ControlDirection.UNLOCK, ControlDirection.UNLOCK, false));
        assertFalse(LockedActionQueue.isTargetDirectionAlreadySatisfied(
                ControlDirection.LOCK, ControlDirection.LOCK, false));

        // Stateless tap or unknown direction -> must NOT falsely skip
        assertFalse(LockedActionQueue.isTargetDirectionAlreadySatisfied(
                ControlDirection.UNLOCK, ControlDirection.LOCK, true));
        assertFalse(LockedActionQueue.isTargetDirectionAlreadySatisfied(
                null, ControlDirection.LOCK, false));
        assertFalse(LockedActionQueue.isTargetDirectionAlreadySatisfied(
                ControlDirection.UNLOCK, null, false));
    }

    @Test public void enforcesVehicleIsolationAndShortenedL2TtlOnUnlock() {
        LockedActionQueue queue = new LockedActionQueue();
        LockedActionQueue.QueuedContinuation slot = queue.enqueue(
                "CHERY", "veh-tiggo8", "com.digitalmall.chery", "奇瑞汽车",
                CarAction.LOCK, ControlDirection.UNLOCK, false,
                LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK, 10_000L);
        assertNotNull(slot);
        assertEquals(LockedActionQueue.RiskTier.L2_ELEVATED, slot.riskTier());
        assertEquals(40_000L, slot.expiresAtElapsedMs());

        // Switching active vehicle before unlock aborts execution safely
        LockedActionQueue.PollOutcome mismatch =
                queue.pollOnUnlock(15_000L, "CHERY", "veh-arrizo8", true);
        assertEquals(LockedActionQueue.PollStatus.VEHICLE_MISMATCH, mismatch.status());
        assertNull(queue.peek(15_001L));

        // L2 expires strictly after 30s (not 60s)
        queue.enqueue("CHERY", "veh-tiggo8", "com.digitalmall.chery", "奇瑞汽车",
                CarAction.LOCK, ControlDirection.UNLOCK, false,
                LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK, 10_000L);
        LockedActionQueue.PollOutcome expiredAt31s =
                queue.pollOnUnlock(41_000L, "CHERY", "veh-tiggo8", true);
        assertEquals(LockedActionQueue.PollStatus.EXPIRED, expiredAt31s.status());
    }

    @Test public void enforcesL3PostUnlockConfirmationByDefaultAndSupportsUnlockedOnlyBlock() {
        assertTrue(LockedActionQueue.shouldBlockInUnlockedOnlyMode(
                LockedActionQueue.RiskTier.L3_HIGH_PHYSICAL,
                LockedActionQueue.HighRiskMode.UNLOCKED_ONLY,
                true));
        assertFalse(LockedActionQueue.shouldBlockInUnlockedOnlyMode(
                LockedActionQueue.RiskTier.L2_ELEVATED,
                LockedActionQueue.HighRiskMode.UNLOCKED_ONLY,
                true));
        String twoWheelBlock = LockedActionQueue.unlockedOnlyBlockedHint(CarAction.ENGINE, true);
        assertTrue(twoWheelBlock.contains("电驱启停"));

        LockedActionQueue queue = new LockedActionQueue();
        LockedActionQueue.QueuedContinuation slot = queue.enqueue(
                "NIU", "veh-niu-nqi", "com.niu.cloud", "小牛电动",
                CarAction.ENGINE, ControlDirection.OPEN, true,
                LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK, 5_000L);
        assertNotNull(slot);
        assertEquals(LockedActionQueue.RiskTier.L3_HIGH_PHYSICAL, slot.riskTier());
        assertEquals("电驱启停", slot.actionLabel());
        assertEquals(25_000L, slot.expiresAtElapsedMs());

        // Step 1: Unlock transitions L3 slot to AWAITING_POST_UNLOCK_CONFIRM without executing yet
        LockedActionQueue.PollOutcome onUnlock =
                queue.pollOnUnlock(12_000L, "NIU", "veh-niu-nqi", true);
        assertEquals(LockedActionQueue.PollStatus.AWAITING_POST_UNLOCK_CONFIRM, onUnlock.status());
        assertTrue(onUnlock.continuation().awaitingPostUnlockConfirm());

        // Duplicate ACTION_USER_PRESENT while awaiting user tap is a safe no-op
        LockedActionQueue.PollOutcome duplicateUnlock =
                queue.pollOnUnlock(12_100L, "NIU", "veh-niu-nqi", true);
        assertEquals(LockedActionQueue.PollStatus.NONE, duplicateUnlock.status());

        // Step 2: Explicit user confirmation tap consumes slot and authorizes execution
        LockedActionQueue.PollOutcome confirmed =
                queue.confirmPostUnlock(15_000L, "NIU", "veh-niu-nqi", true);
        assertEquals(LockedActionQueue.PollStatus.READY_TO_RESUME, confirmed.status());
        assertNull(queue.peek(15_001L));

        // Opt-in AUTO_ON_UNLOCK mode resumes directly on unlock within 20s TTL
        queue.enqueue("NIU", "veh-niu-nqi", "com.niu.cloud", "小牛电动",
                CarAction.TRUNK, ControlDirection.OPEN, true,
                LockedActionQueue.HighRiskMode.AUTO_ON_UNLOCK, 20_000L);
        LockedActionQueue.PollOutcome autoResume =
                queue.pollOnUnlock(25_000L, "NIU", "veh-niu-nqi", true);
        assertEquals(LockedActionQueue.PollStatus.READY_TO_RESUME, autoResume.status());
        assertEquals("开座桶", autoResume.continuation().actionLabel());
    }

    @Test public void generatesHonestFourStageClosedLoopReceiptCopyWithoutFalseSuccess() {
        String handoffTitle = LockedActionQueue.receiptTitle(
                LockedActionQueue.ReceiptStage.HANDED_OFF, "奇瑞汽车", "空调", "");
        assertTrue(handoffTitle.contains("已转交奇瑞汽车"));
        assertFalse(handoffTitle.contains("已确认"));

        String verifiedTitle = LockedActionQueue.receiptTitle(
                LockedActionQueue.ReceiptStage.VERIFIED_BY_WIDGET, "奇瑞汽车", "车锁", "");
        assertTrue(verifiedTitle.contains("奇瑞汽车小组件已确认「车锁」状态更新"));

        String timeoutTitle = LockedActionQueue.receiptTitle(
                LockedActionQueue.ReceiptStage.UNVERIFIED_TIMEOUT, "梅赛德斯-奔驰", "车锁", "");
        String timeoutBody = LockedActionQueue.receiptBody(
                LockedActionQueue.ReceiptStage.UNVERIFIED_TIMEOUT, "梅赛德斯-奔驰", "");
        assertTrue(timeoutTitle.contains("小组件暂未回传"));
        assertTrue(timeoutBody.contains("请以梅赛德斯-奔驰界面实况为准"));
        assertFalse(timeoutTitle.contains("已成功"));

        String failureTitle = LockedActionQueue.receiptTitle(
                LockedActionQueue.ReceiptStage.OFFICIAL_FAILURE, "蔚来", "车锁", "指令执行失败");
        assertTrue(failureTitle.contains("蔚来小组件返回「指令执行失败」"));
    }
}
