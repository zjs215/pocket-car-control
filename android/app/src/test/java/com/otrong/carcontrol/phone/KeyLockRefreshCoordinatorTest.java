package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class KeyLockRefreshCoordinatorTest {
    @Test public void attachesRunningPreRefreshAndFallsBackAfterUnlockWaitBudget() {
        var coordinator = new KeyLockRefreshCoordinator();
        long preToken = coordinator.startPreRefresh(1_000L);
        assertTrue(preToken > 0L);
        assertTrue(coordinator.inFlight());

        var proposal = new GalaxyProximityPolicy.Proposal(
                ControlDirection.UNLOCK, 2_000L, GalaxyProximityPolicy.ProposalSource.RECONNECTED_RETURN, 1_000L);
        assertEquals(0L, coordinator.startOrAdoptProposalRefresh(proposal, 2_000L));
        assertTrue(coordinator.inFlightFor(proposal));
        assertTrue(coordinator.shouldWaitWhileRefreshing(proposal, 2_000L));
        assertFalse(coordinator.canFallbackAfterRefresh(proposal, 2_999L));
        assertTrue(coordinator.shouldWaitWhileRefreshing(proposal, 2_999L));

        assertTrue(coordinator.canFallbackAfterRefresh(proposal, 3_000L));
        assertFalse(coordinator.shouldWaitWhileRefreshing(proposal, 3_000L));

        // Reset invalidates late callback tokens and prepares a fresh next visit.
        coordinator.resetAll();
        coordinator.complete(preToken, false);
        assertFalse(coordinator.canFallbackAfterRefresh(proposal, 5_000L));
    }

    @Test public void failedPreRefreshImmediatelyAllowsFallbackWithoutRepeatingSlowWait() {
        var coordinator = new KeyLockRefreshCoordinator();
        long preToken = coordinator.startPreRefresh(1_000L);
        coordinator.complete(preToken, false);
        assertFalse(coordinator.inFlight());

        var proposal = new GalaxyProximityPolicy.Proposal(ControlDirection.UNLOCK, 3_000L);
        assertEquals(0L, coordinator.startOrAdoptProposalRefresh(proposal, 3_000L));
        assertTrue(coordinator.canFallbackAfterRefresh(proposal, 3_000L));

        // A pre-refresh failure from UNLOCK must not bypass wait on LOCK.
        var lockProposal = new GalaxyProximityPolicy.Proposal(ControlDirection.LOCK, 3_100L);
        assertFalse(coordinator.canFallbackAfterRefresh(lockProposal, 3_100L));
        long lockToken = coordinator.startOrAdoptProposalRefresh(lockProposal, 3_100L);
        assertTrue(lockToken > 0L);
        assertTrue(coordinator.shouldWaitWhileRefreshing(lockProposal, 10_000L));
        coordinator.complete(lockToken, false);
        assertFalse(coordinator.canFallbackAfterRefresh(lockProposal, 10_000L));
    }

    @Test public void clearingCanceledProposalPreservesRunningPreRefreshUntilReset() {
        var coordinator = new KeyLockRefreshCoordinator();
        long preToken = coordinator.startPreRefresh(2_000L);
        assertEquals(2_000L, coordinator.lastPreRefreshStartedAtMs());
        coordinator.clearProposalOnly();
        assertTrue(coordinator.inFlight());
        assertEquals(2_000L, coordinator.lastPreRefreshStartedAtMs());

        coordinator.complete(preToken, true);
        assertFalse(coordinator.inFlight());
        var unlock = new GalaxyProximityPolicy.Proposal(ControlDirection.UNLOCK, 5_000L);
        assertFalse(coordinator.canFallbackAfterRefresh(unlock, 5_000L));
    }

    @Test public void fallbackRequiresATimestampWithinNinetySecondsAndUnlockDirection() {
        long wall = 200_000L;
        assertTrue(KeyLockRefreshCoordinator.canFallbackToStaleState(ControlDirection.UNLOCK, wall, wall - 30_000L));
        assertTrue(KeyLockRefreshCoordinator.canFallbackToStaleState(ControlDirection.UNLOCK, wall, wall - 90_000L));
        assertFalse(KeyLockRefreshCoordinator.canFallbackToStaleState(ControlDirection.UNLOCK, wall, wall - 120_000L));
        assertFalse(KeyLockRefreshCoordinator.canFallbackToStaleState(ControlDirection.UNLOCK, wall, wall + 1L));
        assertFalse(KeyLockRefreshCoordinator.canFallbackToStaleState(ControlDirection.UNLOCK, wall, 0L));
        assertFalse(KeyLockRefreshCoordinator.canFallbackToStaleState(ControlDirection.LOCK, wall, wall - 30_000L));
    }

    @Test public void allowsOvernightLockedWidgetFallbackOnceTwoSecondRefreshBudgetExpires() {
        var coordinator = new KeyLockRefreshCoordinator();
        long wall = 200_000_000L;
        long tenHoursAgo = wall - 10L * 3600_000L;
        var unlockProposal = new GalaxyProximityPolicy.Proposal(ControlDirection.UNLOCK, 1_000L);
        long token = coordinator.startOrAdoptProposalRefresh(
                unlockProposal, 1_000L, wall - 500L, KeyLockRefreshCoordinator.LockState.LOCKED, tenHoursAgo);
        assertTrue(token > 0L);
        assertFalse(coordinator.canFallbackAfterRefresh(unlockProposal, 2_999L));
        assertTrue(coordinator.canFallbackAfterRefresh(unlockProposal, 3_000L));
        assertTrue(KeyLockRefreshCoordinator.canFallbackToStaleState(ControlDirection.UNLOCK, true, wall, tenHoursAgo));
        assertTrue(coordinator.canFallbackToStaleState(ControlDirection.UNLOCK, false, true, false, false, wall));
    }

    @Test public void rejectsQuickRelockFallbackPastNinetySecondsEvenWhenInferredLocked() {
        var coordinator = new KeyLockRefreshCoordinator();
        long wall = 500_000L;
        var quickRelock = new GalaxyProximityPolicy.Proposal(
                ControlDirection.UNLOCK, 1_000L, GalaxyProximityPolicy.ProposalSource.QUICK_RELOCK_RETURN, 0L);
        coordinator.beginUnlockRefresh(1_000L, wall - 500L, KeyLockRefreshCoordinator.LockState.LOCKED, wall - 120_000L);
        assertFalse(coordinator.canFallbackToStaleState(ControlDirection.UNLOCK, true, true, false, true, wall));
        long token = coordinator.startOrAdoptProposalRefresh(quickRelock, 1_000L);
        assertTrue(token > 0L);
        assertTrue(coordinator.rejectedExpiredFallback(quickRelock, 3_000L, wall, wall - 120_000L));

        coordinator.beginUnlockRefresh(4_000L, wall - 500L, KeyLockRefreshCoordinator.LockState.LOCKED, wall - 80_000L);
        assertTrue(coordinator.canFallbackToStaleState(ControlDirection.UNLOCK, true, true, false, true, wall));
    }

    @Test public void allowsStalePreApproachUnlockedWidgetWithInferredLockButBlocksFreshUnlockedDuringApproach() {
        var coordinator = new KeyLockRefreshCoordinator();
        long approachWall = 1_000_000L;
        long threeHoursAgo = approachWall - 3L * 3600_000L;
        long nowWall = approachWall + 3_000L;

        // UT-11: stale UNLOCKED snapshot from before approach + inferredLocked -> allowed
        coordinator.beginUnlockRefresh(10_000L, approachWall, KeyLockRefreshCoordinator.LockState.UNLOCKED, threeHoursAgo);
        assertFalse(coordinator.freshUnlockedDuringApproach(nowWall));
        assertTrue(coordinator.canFallbackToStaleState(ControlDirection.UNLOCK, false, true, false, true, nowWall));
        assertFalse(coordinator.canFallbackToStaleState(ControlDirection.UNLOCK, false, true, true, true, nowWall));

        // UT-12: fresh UNLOCKED snapshot observed during this approach -> strictly blocked even if inferredLocked
        coordinator.observeWidgetSnapshot(KeyLockRefreshCoordinator.LockState.UNLOCKED, approachWall + 1_500L);
        assertTrue(coordinator.freshUnlockedDuringApproach(nowWall));
        assertFalse(coordinator.canFallbackToStaleState(ControlDirection.UNLOCK, false, true, false, true, nowWall));
    }
}
