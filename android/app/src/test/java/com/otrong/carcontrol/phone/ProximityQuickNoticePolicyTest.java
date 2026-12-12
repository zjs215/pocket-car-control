package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ProximityQuickNoticePolicyTest {
    @Test public void showsOnNearAndUpdatesOnlyWhenContentChanges() {
        ProximityQuickNoticePolicy policy = new ProximityQuickNoticePolicy();

        // Not near yet -> NONE
        var middle = policy.evaluate(state(true, true, true, true, false,
                GalaxyProximityPolicy.Band.MIDDLE, KeyLockRefreshCoordinator.LockState.LOCKED, ""));
        assertEquals(ProximityQuickNoticePolicy.Action.NONE, middle.action());
        assertFalse(policy.isVisible());

        // Enter NEAR -> SHOW with firstFloat = true
        var near = policy.evaluate(state(true, true, true, true, false,
                GalaxyProximityPolicy.Band.NEAR, KeyLockRefreshCoordinator.LockState.LOCKED, ""));
        assertEquals(ProximityQuickNoticePolicy.Action.SHOW, near.action());
        assertTrue(near.firstFloat());
        assertTrue(policy.isVisible());

        // Drift to MIDDLE with same lock state -> NONE (no flap, stays visible)
        var driftMiddle = policy.evaluate(state(true, true, true, true, true,
                GalaxyProximityPolicy.Band.MIDDLE, KeyLockRefreshCoordinator.LockState.LOCKED, ""));
        assertEquals(ProximityQuickNoticePolicy.Action.NONE, driftMiddle.action());
        assertTrue(policy.isVisible());

        // Lock state changes to UNLOCKED -> UPDATE with firstFloat = false
        var unlocked = policy.evaluate(state(true, true, true, true, true,
                GalaxyProximityPolicy.Band.NEAR, KeyLockRefreshCoordinator.LockState.UNLOCKED, ""));
        assertEquals(ProximityQuickNoticePolicy.Action.UPDATE, unlocked.action());
        assertFalse(unlocked.firstFloat());
        assertEquals(KeyLockRefreshCoordinator.LockState.UNLOCKED, unlocked.lockState());

        // Feedback arrives -> UPDATE
        var feedback = policy.evaluate(state(true, true, true, true, true,
                GalaxyProximityPolicy.Band.NEAR, KeyLockRefreshCoordinator.LockState.UNLOCKED, "已发送上锁"));
        assertEquals(ProximityQuickNoticePolicy.Action.UPDATE, feedback.action());
        assertEquals("已发送上锁", feedback.feedbackText());
    }

    @Test public void cancelsOnFarRangeDisconnectOrDisabledState() {
        ProximityQuickNoticePolicy policy = new ProximityQuickNoticePolicy();
        assertEquals(ProximityQuickNoticePolicy.Action.SHOW, policy.evaluate(state(
                true, true, true, true, true,
                GalaxyProximityPolicy.Band.NEAR, KeyLockRefreshCoordinator.LockState.LOCKED, "")).action());

        // Far range cancels notification + island
        var far = policy.evaluate(state(true, true, true, true, true,
                GalaxyProximityPolicy.Band.FAR, KeyLockRefreshCoordinator.LockState.LOCKED, ""));
        assertEquals(ProximityQuickNoticePolicy.Action.CANCEL, far.action());
        assertFalse(policy.isVisible());

        // Re-approaching shows again with firstFloat = true
        var reapproach = policy.evaluate(state(true, true, true, true, false,
                GalaxyProximityPolicy.Band.NEAR, KeyLockRefreshCoordinator.LockState.LOCKED, ""));
        assertEquals(ProximityQuickNoticePolicy.Action.SHOW, reapproach.action());
        assertTrue(reapproach.firstFloat());

        // Signal lost and link disconnected -> CANCEL
        var lost = policy.evaluate(state(true, true, true, false, false,
                GalaxyProximityPolicy.Band.NEAR, KeyLockRefreshCoordinator.LockState.LOCKED, ""));
        assertEquals(ProximityQuickNoticePolicy.Action.CANCEL, lost.action());
        assertFalse(policy.isVisible());

        // Monitoring paused (charging/BT off) -> CANCEL
        policy.evaluate(state(true, true, true, true, true,
                GalaxyProximityPolicy.Band.NEAR, KeyLockRefreshCoordinator.LockState.LOCKED, ""));
        assertEquals(ProximityQuickNoticePolicy.Action.CANCEL, policy.evaluate(state(
                true, false, true, true, true,
                GalaxyProximityPolicy.Band.NEAR, KeyLockRefreshCoordinator.LockState.LOCKED, "")).action());

        // Toggle disabled -> CANCEL
        policy.evaluate(state(true, true, true, true, true,
                GalaxyProximityPolicy.Band.NEAR, KeyLockRefreshCoordinator.LockState.LOCKED, ""));
        var disabled = policy.evaluate(state(false, true, true, true, true,
                GalaxyProximityPolicy.Band.NEAR, KeyLockRefreshCoordinator.LockState.LOCKED, ""));
        assertEquals(ProximityQuickNoticePolicy.Action.CANCEL, disabled.action());
        assertFalse(policy.isVisible());

        // Dismissed in NEAR stays hidden until leaving to FAR and re-approaching
        assertEquals(ProximityQuickNoticePolicy.Action.SHOW, policy.evaluate(state(
                true, true, true, true, true,
                GalaxyProximityPolicy.Band.NEAR, KeyLockRefreshCoordinator.LockState.LOCKED, "")).action());
        policy.dismissCurrentVisit();
        assertFalse(policy.isVisible());
        assertEquals(ProximityQuickNoticePolicy.Action.NONE, policy.evaluate(state(
                true, true, true, true, true,
                GalaxyProximityPolicy.Band.NEAR, KeyLockRefreshCoordinator.LockState.UNLOCKED, "")).action());
        assertEquals(ProximityQuickNoticePolicy.Action.NONE, policy.evaluate(state(
                true, true, true, true, true,
                GalaxyProximityPolicy.Band.FAR, KeyLockRefreshCoordinator.LockState.UNLOCKED, "")).action());
        assertEquals(ProximityQuickNoticePolicy.Action.SHOW, policy.evaluate(state(
                true, true, true, true, true,
                GalaxyProximityPolicy.Band.NEAR, KeyLockRefreshCoordinator.LockState.UNLOCKED, "")).action());
    }

    private static ProximityQuickNoticePolicy.State state(boolean enabled, boolean monitoringActive,
                                                           boolean cardAuthorized, boolean sampleFresh,
                                                           boolean hasLiveKeyLink,
                                                           GalaxyProximityPolicy.Band band,
                                                           KeyLockRefreshCoordinator.LockState lockState,
                                                           String feedback) {
        return new ProximityQuickNoticePolicy.State(
                enabled, monitoringActive, cardAuthorized, sampleFresh, hasLiveKeyLink, band, lockState, feedback);
    }
}
