package com.otrong.carcontrol.phone;

/** Coordinates pre-refresh and proposal-level lock-state refreshes across proximity services. */
final class KeyLockRefreshCoordinator {
    static final long MAX_STALE_LOCK_AGE_MS = GalaxyKeyLockDeliveryPolicy.MAX_CONFIRMED_LOCK_AGE_MS;

    enum LockState { UNKNOWN, LOCKED, UNLOCKED }

    private long activeToken;
    private GalaxyProximityPolicy.Proposal refreshingProposal;
    private GalaxyProximityPolicy.Proposal failedProposal;
    private GalaxyProximityPolicy.Proposal rejectedExpiredProposal;
    private long preRefreshStartedAtMs;
    private long proposalRefreshStartedAtMs;
    private boolean inFlight;
    private boolean preRefreshFailed;
    private LockState preRefreshLockState = LockState.UNKNOWN;
    private long preRefreshLockStateAtMs;
    private long approachStartedWallMs;

    boolean inFlight() {
        return inFlight;
    }

    boolean inFlightFor(GalaxyProximityPolicy.Proposal proposal) {
        return inFlight && proposal != null && refreshingProposal == proposal;
    }

    long lastPreRefreshStartedAtMs() {
        return preRefreshStartedAtMs;
    }

    long activeStartedAtMs() {
        return proposalRefreshStartedAtMs > 0L ? proposalRefreshStartedAtMs : preRefreshStartedAtMs;
    }

    LockState preRefreshLockState() {
        return preRefreshLockState;
    }

    long preRefreshLockStateAtMs() {
        return preRefreshLockStateAtMs;
    }

    void observeWidgetSnapshot(LockState widgetState, long widgetStateAtWallMs) {
        if ((widgetState == LockState.LOCKED || widgetState == LockState.UNLOCKED) && widgetStateAtWallMs > 0L) {
            preRefreshLockState = widgetState;
            preRefreshLockStateAtMs = widgetStateAtWallMs;
        }
    }

    void beginUnlockRefresh(long nowMs, long approachStartedWallMs,
                            LockState currentWidgetState, long currentWidgetStateAtWallMs) {
        if (approachStartedWallMs > 0L) this.approachStartedWallMs = approachStartedWallMs;
        observeWidgetSnapshot(currentWidgetState, currentWidgetStateAtWallMs);
    }

    void clearSnapshot() {
        preRefreshLockState = LockState.UNKNOWN;
        preRefreshLockStateAtMs = 0L;
        approachStartedWallMs = 0L;
    }

    boolean freshUnlockedDuringApproach(long wallNow) {
        return preRefreshLockState == LockState.UNLOCKED
                && approachStartedWallMs > 0L
                && preRefreshLockStateAtMs >= approachStartedWallMs
                && (wallNow <= 0L || preRefreshLockStateAtMs <= wallNow);
    }

    boolean canFallbackAfterRefresh(GalaxyProximityPolicy.Proposal proposal, long nowMs) {
        if (proposal == null || proposal.direction() != ControlDirection.UNLOCK) return false;
        boolean attempted = refreshingProposal == proposal || failedProposal == proposal
                || hasRecentPreRefresh(nowMs);
        boolean failed = failedProposal == proposal
                || (!inFlight && preRefreshFailed && hasRecentPreRefresh(nowMs));
        return GalaxyKeyLockDeliveryPolicy.allowStaleUnlockFallback(
                true, attempted, failed, activeStartedAtMs(), nowMs);
    }

    boolean shouldWaitWhileRefreshing(GalaxyProximityPolicy.Proposal proposal, long nowMs) {
        if (!inFlightFor(proposal)) return false;
        return !canFallbackAfterRefresh(proposal, nowMs);
    }

    static boolean canFallbackToStaleState(ControlDirection direction, long wallNow, long observedWall) {
        return canFallbackToStaleState(direction, false, wallNow, observedWall);
    }

    static boolean canFallbackToStaleState(ControlDirection direction, boolean allowUnbounded,
                                           long wallNow, long observedWall) {
        if (direction != ControlDirection.UNLOCK || observedWall <= 0L || wallNow < observedWall) return false;
        return allowUnbounded || wallNow - observedWall <= MAX_STALE_LOCK_AGE_MS;
    }

    /** Evaluates whether unlock fallback is allowed once refresh fails or reaches the 2s budget. */
    boolean canFallbackToStaleState(ControlDirection action, boolean isQuickRelock,
                                    boolean widgetIsToggleButton, boolean notifExplicitlyUnlocked,
                                    boolean inferredLocked, long nowWallMs) {
        if (action != ControlDirection.UNLOCK || notifExplicitlyUnlocked) return false;
        if (freshUnlockedDuringApproach(nowWallMs)) return false;
        if (isQuickRelock) {
            return preRefreshLockState == LockState.LOCKED
                    && preRefreshLockStateAtMs > 0L
                    && nowWallMs >= preRefreshLockStateAtMs
                    && (nowWallMs - preRefreshLockStateAtMs) <= MAX_STALE_LOCK_AGE_MS;
        }
        if (widgetIsToggleButton) {
            return preRefreshLockState == LockState.LOCKED || inferredLocked;
        }
        return true;
    }

    boolean rejectedExpiredFallback(GalaxyProximityPolicy.Proposal proposal, long nowMs,
                                    long wallNow, long observedWall) {
        if (!canFallbackAfterRefresh(proposal, nowMs) || observedWall <= 0L
                || canFallbackToStaleState(proposal.direction(), !proposal.quickRelock(), wallNow, observedWall)
                || rejectedExpiredProposal == proposal) return false;
        rejectedExpiredProposal = proposal;
        return true;
    }

    long startPreRefresh(long nowMs) {
        return startPreRefresh(nowMs, 0L, LockState.UNKNOWN, 0L);
    }

    long startPreRefresh(long nowMs, long approachStartedWallMs,
                         LockState widgetState, long widgetStateAtWallMs) {
        beginUnlockRefresh(nowMs, approachStartedWallMs, widgetState, widgetStateAtWallMs);
        activeToken++;
        inFlight = true;
        refreshingProposal = null;
        failedProposal = null;
        preRefreshStartedAtMs = nowMs;
        preRefreshFailed = false;
        return activeToken;
    }

    /** Returns a positive token if a new widget refresh should be started, or 0 when adopted/not needed. */
    long startOrAdoptProposalRefresh(GalaxyProximityPolicy.Proposal proposal, long nowMs) {
        return startOrAdoptProposalRefresh(proposal, nowMs, 0L, LockState.UNKNOWN, 0L);
    }

    long startOrAdoptProposalRefresh(GalaxyProximityPolicy.Proposal proposal, long nowMs,
                                     long approachStartedWallMs, LockState widgetState, long widgetStateAtWallMs) {
        if (proposal == null) return 0L;
        beginUnlockRefresh(nowMs, approachStartedWallMs, widgetState, widgetStateAtWallMs);
        if (inFlight && refreshingProposal == null) {
            refreshingProposal = proposal;
            failedProposal = null;
            proposalRefreshStartedAtMs = preRefreshStartedAtMs > 0L ? preRefreshStartedAtMs : nowMs;
            return 0L;
        }
        if (inFlight && refreshingProposal == proposal) return 0L;
        if (!inFlight && failedProposal == proposal) return 0L;
        if (!inFlight && proposal.direction() == ControlDirection.UNLOCK
                && preRefreshFailed && hasRecentPreRefresh(nowMs)) {
            failedProposal = proposal;
            proposalRefreshStartedAtMs = preRefreshStartedAtMs;
            preRefreshFailed = false;
            return 0L;
        }
        activeToken++;
        inFlight = true;
        refreshingProposal = proposal;
        failedProposal = null;
        proposalRefreshStartedAtMs = nowMs;
        preRefreshStartedAtMs = 0L;
        preRefreshFailed = false;
        return activeToken;
    }

    void complete(long token, boolean refreshed) {
        if (token == 0L || token != activeToken) return;
        inFlight = false;
        if (refreshingProposal != null) {
            if (!refreshed) failedProposal = refreshingProposal;
        } else if (preRefreshStartedAtMs > 0L) {
            if (!refreshed) preRefreshFailed = true;
            else preRefreshStartedAtMs = 0L;
        }
    }

    void clearProposalOnly() {
        refreshingProposal = null;
        failedProposal = null;
        proposalRefreshStartedAtMs = 0L;
        rejectedExpiredProposal = null;
    }

    void resetAll() {
        activeToken++;
        inFlight = false;
        preRefreshStartedAtMs = 0L;
        preRefreshFailed = false;
        clearProposalOnly();
    }

    private boolean hasRecentPreRefresh(long nowMs) {
        return preRefreshStartedAtMs > 0L
                && nowMs >= preRefreshStartedAtMs
                && (nowMs - preRefreshStartedAtMs) < GalaxyKeyLockDeliveryPolicy.PRE_REFRESH_COOLDOWN_MS;
    }
}
