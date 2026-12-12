package com.otrong.carcontrol.phone;

/**
 * Pure-Java state machine governing when the near-range quick-control notification
 * (and Xiaomi HyperOS Super Island) should be shown, updated, or automatically cancelled.
 */
final class ProximityQuickNoticePolicy {
    enum Action { NONE, SHOW, UPDATE, CANCEL }

    record State(
            boolean enabled,
            boolean monitoringActive,
            boolean cardAuthorized,
            boolean sampleFresh,
            boolean hasLiveKeyLink,
            GalaxyProximityPolicy.Band band,
            KeyLockRefreshCoordinator.LockState lockState,
            String feedbackText
    ) {}

    record Decision(
            Action action,
            KeyLockRefreshCoordinator.LockState lockState,
            String feedbackText,
            boolean firstFloat
    ) {}
    private boolean visible;
    private boolean dismissedThisVisit;
    private KeyLockRefreshCoordinator.LockState shownLockState;
    private String shownFeedback = "";

    Decision evaluate(State state) {
        if (state == null) return new Decision(Action.NONE, KeyLockRefreshCoordinator.LockState.UNKNOWN, "", false);
        boolean canShow = state.enabled() && state.monitoringActive() && state.cardAuthorized();
        boolean signalAvailable = state.sampleFresh() || state.hasLiveKeyLink();
        if (!canShow || !signalAvailable || state.band() == GalaxyProximityPolicy.Band.FAR) {
            boolean wasVisible = visible;
            reset();
            if (wasVisible) {
                return new Decision(Action.CANCEL, state.lockState(), "", false);
            }
            return new Decision(Action.NONE, state.lockState(), "", false);
        }
        if (dismissedThisVisit) {
            return new Decision(Action.NONE, state.lockState(), "", false);
        }
        String feedback = normalize(state.feedbackText());
        KeyLockRefreshCoordinator.LockState lockState = state.lockState() == null
                ? KeyLockRefreshCoordinator.LockState.UNKNOWN
                : state.lockState();
        if (!visible) {
            if (state.band() == GalaxyProximityPolicy.Band.NEAR && state.sampleFresh()) {
                visible = true;
                shownLockState = lockState;
                shownFeedback = feedback;
                return new Decision(Action.SHOW, lockState, feedback, true);
            }
            return new Decision(Action.NONE, lockState, "", false);
        }
        if (shownLockState != lockState || !shownFeedback.equals(feedback)) {
            shownLockState = lockState;
            shownFeedback = feedback;
            return new Decision(Action.UPDATE, lockState, feedback, false);
        }
        return new Decision(Action.NONE, lockState, feedback, false);
    }

    boolean isVisible() { return visible; }

    void dismissCurrentVisit() {
        visible = false;
        dismissedThisVisit = true;
        shownLockState = null;
        shownFeedback = "";
    }

    void reset() {
        visible = false;
        dismissedThisVisit = false;
        shownLockState = null;
        shownFeedback = "";
    }

    private static String normalize(String text) {
        return text == null ? "" : text.trim();
    }
}
