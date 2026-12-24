package com.otrong.carcontrol.phone;

import android.app.ActivityOptions;

import org.junit.Test;

import static org.junit.Assert.*;

public final class LockscreenRelayPhase1Test {
    @Test public void defersClickUntilUnlockedOnlyForLockedNonQuickTileForegroundLaunch() {
        assertFalse(ForegroundLaunchPolicy.shouldDeferClickUntilUnlocked(false, false, true));
        assertFalse(ForegroundLaunchPolicy.shouldDeferClickUntilUnlocked(true, true, true));
        assertFalse(ForegroundLaunchPolicy.shouldDeferClickUntilUnlocked(true, false, false));
        assertTrue(ForegroundLaunchPolicy.shouldDeferClickUntilUnlocked(true, false, true));
        assertEquals(12_000L, ForegroundLaunchPolicy.RELAY_TIMEOUT_MS);
    }

    @Test public void suppressesRedundantLauncherIntentOnlyWhenPendingIntentIsTrulyActivity() {
        // Broadcast/service PendingIntents (e.g. Changan UNI CarWidget4x2, Chery, Leapmotor)
        // also go through RemoteViews -> Context.startIntentSender, so isActivityPendingIntent
        // MUST return false and keep the 180ms MAIN/LAUNCHER foreground supplement active.
        assertFalse(ForegroundLaunchPolicy.isActivityPendingIntent(null));
        assertFalse(ForegroundLaunchPolicy.isActivityPendingIntent(false));
        assertFalse(ForegroundLaunchPolicy.isActivityIntentSender(null));
        assertTrue(ForegroundLaunchPolicy.shouldSupplementLauncherIntent(
                true, true, false, ForegroundLaunchPolicy.isActivityPendingIntent(false)));

        // Direct Activity PendingIntents (e.g. Mercedes/BMW/Qiankun deep links) report true
        // and suppress the redundant 180ms MAIN/LAUNCHER launch so deep-link extras survive.
        assertTrue(ForegroundLaunchPolicy.isActivityPendingIntent(true));
        assertFalse(ForegroundLaunchPolicy.shouldSupplementLauncherIntent(
                true, true, false, ForegroundLaunchPolicy.isActivityPendingIntent(true)));

        assertFalse(ForegroundLaunchPolicy.shouldSupplementLauncherIntent(true, false, false, false));
        assertFalse(ForegroundLaunchPolicy.shouldSupplementLauncherIntent(true, true, true, false));
        assertFalse(ForegroundLaunchPolicy.shouldSupplementLauncherIntent(false, true, false, false));
    }

    @Test @SuppressWarnings("deprecation")
    public void selectsValidBackgroundActivityStartModeAcrossSdkTiers() {
        assertEquals(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_SYSTEM_DEFINED,
                ForegroundLaunchPolicy.backgroundActivityStartModeForSdk(33));
        assertEquals(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                ForegroundLaunchPolicy.backgroundActivityStartModeForSdk(34));
        assertEquals(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                ForegroundLaunchPolicy.backgroundActivityStartModeForSdk(35));
        assertEquals(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS,
                ForegroundLaunchPolicy.backgroundActivityStartModeForSdk(36));
        assertEquals(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS,
                ForegroundLaunchPolicy.backgroundActivityStartModeForSdk(37));
    }

    @Test public void postsUnlockFallbackNoticeWhenBackgroundStartLacksRelayAndOverlayPrivilege() {
        // Live foreground LockscreenRelayActivity handoff has native foreground BAL privilege.
        assertFalse(ForegroundLaunchPolicy.shouldPostFallbackNoticeAfterLaunchAttempt(
                true, false, false, false));
        // Visible Pocket Car Control window or granted SYSTEM_ALERT_WINDOW also succeeds directly.
        assertFalse(ForegroundLaunchPolicy.shouldPostFallbackNoticeAfterLaunchAttempt(
                false, true, false, false));
        assertFalse(ForegroundLaunchPolicy.shouldPostFallbackNoticeAfterLaunchAttempt(
                false, false, true, false));
        // Manual ACTION_USER_PRESENT unlock without relay window or overlay permission is silently
        // aborted by Android 10-17 BAL, so fallback notification MUST be posted.
        assertTrue(ForegroundLaunchPolicy.shouldPostFallbackNoticeAfterLaunchAttempt(
                false, false, false, false));
        // Any explicit startActivity exception always posts fallback notification.
        assertTrue(ForegroundLaunchPolicy.shouldPostFallbackNoticeAfterLaunchAttempt(
                true, true, true, true));
    }

    @Test public void lockedQueueConsumesAtomicallyOnceAcrossRelayAndUserPresent() {
        LockedActionQueue queue = new LockedActionQueue();
        LockedActionQueue.QueuedContinuation slot =
                queue.enqueue("CHANGAN", "com.changan.uni", "长安引力域", CarAction.LOCK, 10_000L);
        assertNotNull(slot);

        // First unlock callback (e.g. LockscreenRelayActivity.onDismissSucceeded) claims the slot
        LockedActionQueue.PollOutcome first = queue.pollOnUnlock(12_000L, "CHANGAN", true);
        assertEquals(LockedActionQueue.PollStatus.READY_TO_RESUME, first.status());
        assertEquals(slot.id(), first.continuation().id());

        // Racing second callback (e.g. Intent.ACTION_USER_PRESENT) sees NONE -> zero double-click risk
        LockedActionQueue.PollOutcome second = queue.pollOnUnlock(12_050L, "CHANGAN", true);
        assertEquals(LockedActionQueue.PollStatus.NONE, second.status());
        assertNull(second.continuation());
    }

    @Test public void queuedDispatchNoteClearlyIndicatesWaitingForUnlock() {
        String note = LockedActionQueue.queuedDispatchNote("长安引力域", CarAction.LOCK);
        assertTrue(note.contains("等待手机解锁"));
        assertTrue(note.contains("60 秒内解锁手机"));
        assertFalse(note.contains("预发"));
    }
}
