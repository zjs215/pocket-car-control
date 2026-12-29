package com.otrong.carcontrol.phone;

import org.junit.Test;
import static org.junit.Assert.*;

public final class JumpContinuationTest {
    private final LockedActionQueue queue = new LockedActionQueue();
    private static final long START = 1_000;

    private LockedActionQueue.QueuedContinuation add(CarAction action, ControlDirection direction,
                                                      LockedActionQueue.HighRiskMode mode) {
        return queue.enqueue("provider", "vehicle", "pkg", "official", action, direction,
                false, mode, false, START);
    }

    @Test public void everyActionParticipatesWhenOriginalPolicyAllows() {
        for (CarAction action : CarAction.values()) {
            var slot = add(action, ControlDirection.OPEN, LockedActionQueue.HighRiskMode.AUTO_ON_UNLOCK);
            assertTrue(action.name(), queue.claimForJump(slot, START + 1));
            assertFalse(queue.claimForJump(slot, START + 2));
        }
    }

    @Test public void userConfirmationAndUnlockedOnlyArePreserved() {
        var sensitive = add(CarAction.TRUNK, ControlDirection.OPEN,
                LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK);
        assertFalse(queue.claimForJump(sensitive, START + 1));
        assertEquals(LockedActionQueue.PollStatus.AWAITING_POST_UNLOCK_CONFIRM,
                queue.pollOnUnlock(START + 2, "provider", "vehicle", true).status());
        assertFalse(queue.claimForJump(queue.peek(START + 3), START + 3));
        var unlockedOnly = add(CarAction.ENGINE, ControlDirection.OPEN, LockedActionQueue.HighRiskMode.UNLOCKED_ONLY);
        assertFalse(LockedActionQueue.jumpEligible(unlockedOnly));
        assertTrue(LockedActionQueue.jumpEligible(add(CarAction.UNLOCK, ControlDirection.UNLOCK,
                LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK)));
    }

    @Test public void noAutomaticReplayAfterAttemptOrAmbiguousFailure() {
        var slot = add(CarAction.LOCK, ControlDirection.UNLOCK, LockedActionQueue.HighRiskMode.AUTO_ON_UNLOCK);
        assertTrue(queue.claimForJump(slot, START + 100));
        assertEquals(LockedActionQueue.PollStatus.NONE,
                queue.pollOnUnlock(START + 101, "provider", "vehicle", true).status());
        assertEquals(LockedActionQueue.CancelStatus.ALREADY_DISPATCHED,
                queue.cancelForWear(slot.id(), START + 102).status());
        var launch = queue.enqueueLaunchOnly("provider", "vehicle", "pkg", "official",
                CarAction.LOCK, false, false, START + 103);
        assertFalse(queue.claimForJump(launch, START + 104));
        assertSame(launch, queue.peek(START + 105));
    }

    @Test public void noNewDeadlineWhenDisplayFails() {
        var slot = add(CarAction.CLIMATE, ControlDirection.OPEN, LockedActionQueue.HighRiskMode.AUTO_ON_UNLOCK);
        assertEquals(START + 60_000, slot.expiresAtElapsedMs());
        assertEquals(LockedActionQueue.PollStatus.READY_TO_RESUME,
                queue.pollOnUnlock(START + 4000, "provider", "vehicle", true).status());
        assertFalse(queue.claimForJump(slot, START + 4001));
        var next = add(CarAction.TRUNK, ControlDirection.OPEN, LockedActionQueue.HighRiskMode.AUTO_ON_UNLOCK);
        assertFalse(queue.claimForJump(next, START + 20_000));
        assertNull(queue.peek(START + 20_001));
    }

    private BrandAdapter.Target target(int id, long revision, ControlDirection direction, long generation) {
        return new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, id, revision, "slot1", "fp",
                "测试按钮", "", direction, null, generation);
    }

    @Test public void buttonMustStillMatchCardRevisionGenerationAndDirection() {
        var original = target(7, 3, ControlDirection.OPEN, 8);
        var same = new BrandAdapter.Control(target(7, 3, ControlDirection.OPEN, 8), "");
        assertTrue(ActionRouter.sameJumpButton(original, same, ControlDirection.OPEN));
        assertFalse(ActionRouter.sameJumpButton(original, same, ControlDirection.CLOSE));
        assertFalse(ActionRouter.sameJumpButton(original, null, ControlDirection.OPEN));
        assertFalse(ActionRouter.sameJumpButton(original, new BrandAdapter.Control(original, "方向未知"),
                ControlDirection.OPEN));
        for (var changed : new BrandAdapter.Target[] {
                target(6, 3, ControlDirection.OPEN, 8),
                target(7, 4, ControlDirection.OPEN, 8),
                target(7, 3, ControlDirection.CLOSE, 8),
                target(7, 3, ControlDirection.OPEN, 9)}) {
            assertFalse(ActionRouter.sameJumpButton(original,
                    new BrandAdapter.Control(changed, ""), ControlDirection.OPEN));
        }
        var tap = target(7, 3, null, 8);
        assertTrue(ActionRouter.sameJumpButton(tap, new BrandAdapter.Control(tap, ""), null));
    }

    @Test public void secondTapCheckRejectsExpiredConsumedAndCancelledWindowsBeforeClick() {
        var window = new LiAuto.Confirmation(START, 500);
        assertFalse(window.isOpen(START - 1));
        assertTrue(window.isOpen(START + 499));
        assertFalse(window.isOpen(START + 500));
        var consumed = new LiAuto.Confirmation(START, 500);
        assertTrue(consumed.consume(START + 1, true));
        assertFalse(consumed.isOpen(START + 2));
        var cancelled = new LiAuto.Confirmation(START, 500);
        cancelled.cancel();
        assertFalse(cancelled.isOpen(START + 1));
    }

    @Test public void interruptionCannotBypassExplicitContinuation() {
        var slot = add(CarAction.LOCK, ControlDirection.UNLOCK, LockedActionQueue.HighRiskMode.AUTO_ON_UNLOCK);
        var interrupted = queue.onRelayInterrupted(LockedActionQueue.RelayInterruption.SYSTEM_BLOCKED,
                slot.id(), START + 100);
        assertTrue(interrupted.explicitContinueRequired());
        assertFalse(queue.claimForJump(slot, START + 200));
        assertFalse(queue.claimForJump(interrupted, START + 200));
        assertSame(interrupted, queue.peek(START + 201));
    }

    @Test public void staleWorkerCannotTakeOrCancelNewerRequest() {
        var older = add(CarAction.CLIMATE, ControlDirection.OPEN, LockedActionQueue.HighRiskMode.AUTO_ON_UNLOCK);
        var newer = add(CarAction.CLIMATE, ControlDirection.CLOSE, LockedActionQueue.HighRiskMode.AUTO_ON_UNLOCK);
        assertFalse(queue.claimForJump(older, START + 5));
        assertNull(queue.cancelIfMatches(older.id()));
        assertSame(newer, queue.peek(START + 6));
        assertEquals(LockedActionQueue.CancelStatus.CANCELLED,
                queue.cancelForWear(newer.id(), START + 7).status());
        assertFalse(queue.claimForJump(newer, START + 8));
        assertFalse(queue.claimForJump(null, START + 9));
    }
}
