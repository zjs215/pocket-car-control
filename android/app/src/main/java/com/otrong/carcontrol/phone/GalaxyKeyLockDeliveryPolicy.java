package com.otrong.carcontrol.phone;

/**
 * Safeguards automatic lock delivery when relying on a stale official notification snapshot,
 * and gates secondary unlock recovery on fresh confirmed LOCKED state.
 */
final class GalaxyKeyLockDeliveryPolicy {
    static final long STALE_NOTICE_MS = 60_000L;
    static final long RETRY_DELAY_MS = 6_000L;
    static final long MAX_RETRY_WINDOW_MS = 15_000L;
    static final long MAX_CONFIRMED_LOCK_AGE_MS = 90_000L;
    static final long UNLOCK_REFRESH_WAIT_MS = 2_000L;
    static final long PRE_REFRESH_COOLDOWN_MS = 20_000L;

    record LockEvidence(boolean known, boolean locked, boolean conflict, long observedWallMs) {
        static final LockEvidence UNKNOWN = new LockEvidence(false, false, false, 0L);
        static final LockEvidence CONFLICT = new LockEvidence(false, false, true, 0L);

        LockEvidence(boolean known, boolean locked, long observedWallMs) {
            this(known, locked, false, observedWallMs);
        }
    }

    static final class PendingRetry {
        final long sentAtMs;
        final long sentWallMs;
        final long manualDispatchSeq;
        final int departureLimitDbm;

        PendingRetry(long sentAtMs, long sentWallMs, long manualDispatchSeq, int departureLimitDbm) {
            this.sentAtMs = sentAtMs;
            this.sentWallMs = sentWallMs;
            this.manualDispatchSeq = manualDispatchSeq;
            this.departureLimitDbm = departureLimitDbm;
        }
    }

    private GalaxyKeyLockDeliveryPolicy() {}

    /** Picks the newer valid reading between official notification and widget; returns CONFLICT on same-time mismatch. */
    static LockEvidence resolveLockEvidence(LockEvidence notice, LockEvidence widget) {
        boolean hasNotice = notice != null && notice.known() && notice.observedWallMs() > 0L;
        boolean hasWidget = widget != null && widget.known() && widget.observedWallMs() > 0L;
        if (hasNotice && hasWidget) {
            if (notice.observedWallMs() == widget.observedWallMs() && notice.locked() != widget.locked()) {
                return LockEvidence.CONFLICT;
            }
            return notice.observedWallMs() >= widget.observedWallMs() ? notice : widget;
        }
        if (hasNotice) return notice;
        if (hasWidget) return widget;
        return LockEvidence.UNKNOWN;
    }

    static boolean isStaleNotification(long postedAtWallMs, long nowWallMs) {
        return postedAtWallMs <= 0L || nowWallMs < postedAtWallMs
                || (nowWallMs - postedAtWallMs) >= STALE_NOTICE_MS;
    }

    static boolean shouldScheduleRetry(ControlDirection direction, boolean deliveredViaNotification,
                                       boolean staleNotification, boolean autoLockEnabled,
                                       boolean confirmedLocked) {
        return direction == ControlDirection.LOCK
                && deliveredViaNotification
                && staleNotification
                && autoLockEnabled
                && !confirmedLocked;
    }

    static boolean shouldCancelRetry(boolean signalFresh, int rawRssi, int farDbm,
                                     boolean inFarBand, boolean confirmedLocked,
                                     boolean manualControlIntervened) {
        return !signalFresh || !inFarBand || rawRssi > farDbm || confirmedLocked || manualControlIntervened;
    }

    static boolean canRetryNow(boolean retryUsed, boolean autoLockEnabled,
                               boolean officialConnected, boolean signalFresh,
                               int rawRssi, int smoothedRssi, int farDbm,
                               boolean inFarBand, boolean inSameDepartureRun,
                               boolean confirmedUnlockedAfterDispatch, boolean manualControlIntervened,
                               long elapsedSinceDeliveryMs) {
        return !retryUsed
                && autoLockEnabled
                && officialConnected
                && signalFresh
                && inFarBand
                && inSameDepartureRun
                && confirmedUnlockedAfterDispatch
                && !manualControlIntervened
                && elapsedSinceDeliveryMs >= RETRY_DELAY_MS
                && elapsedSinceDeliveryMs <= MAX_RETRY_WINDOW_MS
                && rawRssi <= farDbm
                && smoothedRssi <= farDbm;
    }

    static boolean hasFreshConfirmedLock(boolean confirmedLocked, long lockObservedAtMs,
                                         long unlockDispatchedAtMs, long nowMs) {
        return confirmedLocked
                && lockObservedAtMs > 0L
                && unlockDispatchedAtMs > 0L
                && lockObservedAtMs > unlockDispatchedAtMs
                && nowMs >= lockObservedAtMs
                && (nowMs - lockObservedAtMs) <= MAX_CONFIRMED_LOCK_AGE_MS;
    }

    static boolean confirmsUnlockedAfter(LockEvidence evidence, long afterWallMs, long nowWallMs) {
        return hasFreshConfirmedLock(evidence.known() && !evidence.conflict() && !evidence.locked(),
                evidence.observedWallMs(), afterWallMs, nowWallMs);
    }

    static boolean canStartPreRefresh(boolean unlockEnabled, boolean unlockChosen,
                                      boolean signatureReady, boolean controlReady,
                                      boolean approaching, boolean refreshInFlight,
                                      long lastRefreshStartedAtMs, long nowElapsedMs) {
        if (!unlockEnabled || unlockChosen || !signatureReady || !controlReady
                || !approaching || refreshInFlight) {
            return false;
        }
        return lastRefreshStartedAtMs <= 0L
                || nowElapsedMs < lastRefreshStartedAtMs
                || (nowElapsedMs - lastRefreshStartedAtMs) >= PRE_REFRESH_COOLDOWN_MS;
    }

    static boolean allowStaleUnlockFallback(boolean unlockDirection,
                                            boolean refreshAttempted,
                                            boolean refreshFinishedWithoutFreshReading,
                                            long refreshStartedAtMs,
                                            long nowElapsedMs) {
        if (!unlockDirection || !refreshAttempted) return false;
        if (refreshFinishedWithoutFreshReading) return true;
        return refreshStartedAtMs > 0L
                && nowElapsedMs >= refreshStartedAtMs
                && (nowElapsedMs - refreshStartedAtMs) >= UNLOCK_REFRESH_WAIT_MS;
    }

    /**
     * When "开关状态确认" (switchStateCheck) is disabled by the user, allows 0ms immediate
     * proximity unlock without waiting for the 2s widget refresh budget when either:
     * 1. Dedicated/separate unlock buttons are used (idempotent, never reverse-locks), or
     * 2. A single-button toggle widget already faces UNLOCK (LOCKED) or carries away-from-vehicle
     *    lock inference (inferredLocked), and no genuine live UNLOCKED event arrived during this approach.
     */
    static boolean allowImmediateUnlockWithoutStateCheck(boolean switchStateCheckEnabled,
                                                         ControlDirection direction,
                                                         boolean quickRelock,
                                                         boolean dedicatedOrSeparateButtons,
                                                         boolean currentWidgetShowsLocked,
                                                         boolean inferredLocked,
                                                         boolean freshUnlockedDuringApproach) {
        if (switchStateCheckEnabled || direction != ControlDirection.UNLOCK || quickRelock) {
            return false;
        }
        if (dedicatedOrSeparateButtons) return true;
        if (freshUnlockedDuringApproach) return false;
        return currentWidgetShowsLocked || inferredLocked;
    }

    /**
     * Guards automatic or quick-notice LOCK against falsely skipping with "卡片当前已锁" on a
     * cached pre-unlock widget frame when either:
     * 1. A recent UNLOCK command was dispatched on this card ({@code effectiveStamp.fromCommandDispatch()
     *    && effectiveStamp.direction() == ControlDirection.UNLOCK}) at or after {@code widgetObservedWallMs}, or
     * 2. A fresh official key notification explicitly reports {@code UNLOCKED} with
     *    {@code officialNoticePostedWallMs > widgetObservedWallMs}.
     *
     * <p>Once a subsequent live widget refresh completes ({@code widgetObservedWallMs > triggerWallMs}),
     * this returns {@code ""} so genuine external re-locks settle cleanly without refresh loops.
     */
    static String staleLockedSkipRefreshReason(ControlDirection requestedDirection,
                                               ControlDirection widgetTargetDirection,
                                               long widgetObservedWallMs,
                                               ActionDispatchLedger.EffectiveLockStamp effectiveStamp,
                                               Boolean officialNoticeLocked,
                                               long officialNoticePostedWallMs,
                                               long nowWallMs) {
        if (requestedDirection != ControlDirection.LOCK
                || widgetTargetDirection == null
                || widgetTargetDirection == ControlDirection.LOCK
                || widgetObservedWallMs <= 0L) {
            return "";
        }
        if (effectiveStamp != null
                && effectiveStamp.fromCommandDispatch()
                && effectiveStamp.direction() == ControlDirection.UNLOCK) {
            long unlockAt = effectiveStamp.dispatchedWallMs();
            if (unlockAt > 0L && nowWallMs >= unlockAt && widgetObservedWallMs <= unlockAt) {
                return "等待解锁操作后的最新银河锁态";
            }
        }
        if (Boolean.FALSE.equals(officialNoticeLocked)
                && !isStaleNotification(officialNoticePostedWallMs, nowWallMs)
                && officialNoticePostedWallMs > widgetObservedWallMs) {
            return "官方钥匙通知显示未锁，正在刷新银河卡片核对锁态";
        }
        return "";
    }
}
