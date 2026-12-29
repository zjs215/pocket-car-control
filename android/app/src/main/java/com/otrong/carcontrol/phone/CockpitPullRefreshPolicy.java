package com.otrong.carcontrol.phone;

import java.util.Objects;

/**
 * Pure JVM-testable physics, gesture-gating, and state-machine policy for pull-to-refresh on the
 * primary {@code 座舱} (Cockpit) tab.
 *
 * <p>Unifies HyperOS / MIUIX non-linear rubber-band pull damping, horizontal swipe yielding (for
 * {@link PhoneCockpitCard.StageView} and {@link MiuixThreeTabDeck}), scroll-top anti-misfire gating,
 * haptic threshold ticks, and honest multi-state capsule copy synchronized with
 * {@link PhoneCockpitCard.RefreshState}.
 */
final class CockpitPullRefreshPolicy {
    static final float TRIGGER_OFFSET_DP = 56f;
    static final float REFRESH_HOLD_OFFSET_DP = 44f;
    static final float MAX_PULL_OFFSET_DP = 112f;
    static final float PASSIVE_HINT_MAX_RATIO = 0.62f;
    static final float PULL_DAMPING_GAIN = 0.54f;
    static final float PULL_ASYMPTOTE_CURVATURE = 0.82f;
    static final float VERTICAL_DOMINANCE_RATIO = 1.18f;
    static final long RESULT_HOLD_MS = 520L;

    enum TriggerSource {
        INLINE_CAPSULE,
        PULL_GESTURE
    }

    enum Availability {
        READY_LIVE_WIDGET,
        READY_DEMO_COCKPIT,
        ALREADY_REFRESHING,
        CONTROL_BUSY,
        READ_ONLY_BRAND,
        AUTO_PUSH_ONLY,
        UNBOUND_WIDGET
    }

    enum Phase {
        IDLE,
        PULLING,
        ARMED,
        REFRESHING,
        SETTLING_UPDATED,
        SETTLING_PENDING_CONFIRM,
        SETTLING_SAME_TIME_PENDING,
        SETTLING_NO_REPLY,
        SETTLING_UNCHANGED,
        COLLAPSING
    }

    enum GlyphMode {
        ARROW_ROTATING,
        SPINNING,
        CHECKMARK,
        REFRESH_STATIC
    }

    enum ReleaseAction {
        TRIGGER_LIVE_REFRESH,
        TRIGGER_DEMO_REFRESH,
        HOLD_EXISTING_REFRESH,
        COLLAPSE_TO_ZERO
    }

    static final class IndicatorSpec {
        private final String label;
        private final GlyphMode glyphMode;
        private final float arrowRotationDeg;
        private final boolean accentHighlight;
        private final boolean successHighlight;

        IndicatorSpec(
                String label,
                GlyphMode glyphMode,
                float arrowRotationDeg,
                boolean accentHighlight,
                boolean successHighlight) {
            this.label = Objects.requireNonNull(label, "label");
            this.glyphMode = Objects.requireNonNull(glyphMode, "glyphMode");
            this.arrowRotationDeg = arrowRotationDeg;
            this.accentHighlight = accentHighlight;
            this.successHighlight = successHighlight;
        }

        String label() {
            return label;
        }

        GlyphMode glyphMode() {
            return glyphMode;
        }

        float arrowRotationDeg() {
            return arrowRotationDeg;
        }

        boolean accentHighlight() {
            return accentHighlight;
        }

        boolean successHighlight() {
            return successHighlight;
        }
    }

    private CockpitPullRefreshPolicy() {}

    static Availability resolveAvailability(
            boolean needsBrandSelection,
            boolean readOnlyBrand,
            boolean hasBoundCard,
            boolean demoInlineActive,
            boolean manualRefreshSupported,
            boolean refreshSpinning,
            boolean controlBusy) {
        if (needsBrandSelection) {
            return Availability.UNBOUND_WIDGET;
        }
        if (!hasBoundCard) {
            return demoInlineActive ? Availability.READY_DEMO_COCKPIT : Availability.UNBOUND_WIDGET;
        }
        if (refreshSpinning) {
            return Availability.ALREADY_REFRESHING;
        }
        if (controlBusy) {
            return Availability.CONTROL_BUSY;
        }
        if (readOnlyBrand) {
            return Availability.READ_ONLY_BRAND;
        }
        if (!manualRefreshSupported) {
            return Availability.AUTO_PUSH_ONLY;
        }
        return Availability.READY_LIVE_WIDGET;
    }

    static boolean canTriggerRefresh(Availability availability) {
        return availability == Availability.READY_LIVE_WIDGET
                || availability == Availability.READY_DEMO_COCKPIT;
    }

    /**
     * Enforces three anti-conflict rules before capturing a downward pull:
     * <ul>
     *     <li>Never activates while {@code ghostKeepAlive} is active on {@code 无感} / {@code 穿戴}.</li>
     *     <li>Requires {@code initialScrollY <= 0} and {@code currentScrollY <= 0} (with no nested
     *     scrollable child able to scroll up) so scrolling back up from the bottom of the page never
     *     accidentally fires a vehicle refresh.</li>
     *     <li>Requires clear vertical dominance ({@code dy >= |dx| * 1.18}) so diagonal/horizontal
     *     swipes yield cleanly to {@link PhoneCockpitCard.StageView} and {@link MiuixThreeTabDeck}.</li>
     * </ul>
     */
    static boolean shouldStartPullGesture(
            boolean ghostKeepAlive,
            int initialScrollY,
            int currentScrollY,
            boolean nestedChildCanScrollUp,
            float dx,
            float dy,
            int touchSlop) {
        if (ghostKeepAlive || initialScrollY > 0 || currentScrollY > 0 || nestedChildCanScrollUp) {
            return false;
        }
        int safeSlop = Math.max(1, touchSlop);
        return dy > safeSlop && dy >= Math.abs(dx) * VERTICAL_DOMINANCE_RATIO;
    }

    /**
     * Computes HyperOS-style non-linear rubber-band visual pull offset in pixels.
     * Monotonically increasing, smooth at 0, and strictly bounded below {@code effectiveMaxPx}.
     */
    static float computeDampedPullOffsetPx(
            float rawDragDyPx, float maxPullPx, Availability availability) {
        if (rawDragDyPx <= 0f || maxPullPx <= 0f) {
            return 0f;
        }
        boolean fullTravel = canTriggerRefresh(availability)
                || availability == Availability.ALREADY_REFRESHING;
        float effectiveMax = fullTravel ? maxPullPx : (maxPullPx * PASSIVE_HINT_MAX_RATIO);
        float scaled = rawDragDyPx * PULL_DAMPING_GAIN;
        return (effectiveMax * scaled) / (effectiveMax + scaled * PULL_ASYMPTOTE_CURVATURE);
    }

    /**
     * Inverse of {@link #computeDampedPullOffsetPx} so grabbing the page mid-settle or while
     * hovering at {@code REFRESH_HOLD_OFFSET_DP} resumes finger tracking seamlessly with zero jump.
     */
    static float computeEquivalentRawDragDyPx(
            float targetOffsetPx, float maxPullPx, Availability availability) {
        if (targetOffsetPx <= 0f || maxPullPx <= 0f) {
            return 0f;
        }
        boolean fullTravel = canTriggerRefresh(availability)
                || availability == Availability.ALREADY_REFRESHING;
        float effectiveMax = fullTravel ? maxPullPx : (maxPullPx * PASSIVE_HINT_MAX_RATIO);
        float clamped = Math.min(targetOffsetPx, effectiveMax * 0.96f);
        float denom = Math.max(1f, effectiveMax - clamped * PULL_ASYMPTOTE_CURVATURE);
        float scaled = (clamped * effectiveMax) / denom;
        return scaled / PULL_DAMPING_GAIN;
    }

    static float computePullProgress(float dampedOffsetPx, float triggerOffsetPx) {
        if (dampedOffsetPx <= 0f || triggerOffsetPx <= 0f) {
            return 0f;
        }
        return Math.min(1.35f, dampedOffsetPx / triggerOffsetPx);
    }

    static Phase resolveDragPhase(
            Availability availability, float dampedOffsetPx, float triggerOffsetPx) {
        if (dampedOffsetPx <= 0.5f) {
            return availability == Availability.ALREADY_REFRESHING ? Phase.REFRESHING : Phase.IDLE;
        }
        if (availability == Availability.ALREADY_REFRESHING) {
            return Phase.REFRESHING;
        }
        if (canTriggerRefresh(availability) && triggerOffsetPx > 0f && dampedOffsetPx >= triggerOffsetPx) {
            return Phase.ARMED;
        }
        return Phase.PULLING;
    }

    static boolean didCrossArmThreshold(Phase previousPhase, Phase nextPhase) {
        return previousPhase == Phase.PULLING && nextPhase == Phase.ARMED;
    }

    static ReleaseAction resolveReleaseAction(
            Availability availability,
            float dampedOffsetPx,
            float triggerOffsetPx,
            boolean actionCancelled) {
        if (actionCancelled) {
            return availability == Availability.ALREADY_REFRESHING
                    ? ReleaseAction.HOLD_EXISTING_REFRESH
                    : ReleaseAction.COLLAPSE_TO_ZERO;
        }
        if (availability == Availability.ALREADY_REFRESHING) {
            return dampedOffsetPx >= triggerOffsetPx * 0.5f
                    ? ReleaseAction.HOLD_EXISTING_REFRESH
                    : ReleaseAction.COLLAPSE_TO_ZERO;
        }
        if (triggerOffsetPx > 0f && dampedOffsetPx >= triggerOffsetPx) {
            if (availability == Availability.READY_LIVE_WIDGET) {
                return ReleaseAction.TRIGGER_LIVE_REFRESH;
            }
            if (availability == Availability.READY_DEMO_COCKPIT) {
                return ReleaseAction.TRIGGER_DEMO_REFRESH;
            }
        }
        return ReleaseAction.COLLAPSE_TO_ZERO;
    }

    /**
     * Enforces single-focus refresh feedback: whenever a refresh cycle was initiated (or taken over)
     * by the top pull-to-refresh capsule, the card's top-right capsule stays in quiet {@code IDLE}
     * timestamp mode instead of duplicating "刷新中…" / "已更新" / "暂未更新" right below the pull pill.
     */
    static PhoneCockpitCard.RefreshState resolveInlineCapsuleDisplayState(
            PhoneCockpitCard.RefreshState actualState, boolean suppressedByPull) {
        if (actualState == null || suppressedByPull) {
            return PhoneCockpitCard.RefreshState.IDLE;
        }
        return actualState;
    }

    static boolean shouldHideInlineGlyphDuringPull(
            PhoneCockpitCard.RefreshState actualState, boolean suppressedByPull) {
        return suppressedByPull && actualState == PhoneCockpitCard.RefreshState.REFRESHING;
    }

    static boolean shouldHidePlaceholderInlineCapsuleDuringPull(
            PhoneCockpitCard.RefreshState actualState,
            boolean suppressedByPull,
            String compactIdleLabel) {
        return suppressedByPull
                && actualState != null
                && actualState != PhoneCockpitCard.RefreshState.IDLE
                && "刷新车况".equals(compactIdleLabel);
    }

    static boolean shouldSuppressUnchangedToast(
            PhoneCockpitCard.RefreshState outcome,
            boolean suppressedByPull,
            boolean officialBlockedOrConfirm) {
        return !officialBlockedOrConfirm
                && suppressedByPull
                && (outcome == PhoneCockpitCard.RefreshState.UNCHANGED
                        || outcome == PhoneCockpitCard.RefreshState.NO_REPLY);
    }

    static boolean shouldSuppressPendingConfirmToast(
            PhoneCockpitCard.RefreshState outcome,
            boolean suppressedByPull,
            boolean officialBlockedOrConfirm) {
        return !officialBlockedOrConfirm
                && suppressedByPull
                && (outcome == PhoneCockpitCard.RefreshState.PENDING_CONFIRM
                        || outcome == PhoneCockpitCard.RefreshState.SAME_TIME_PENDING);
    }

    static String feedbackToast(PhoneCockpitCard.RefreshState outcome, boolean suppressedByPull) {
        if (shouldSuppressPendingConfirmToast(outcome, suppressedByPull, false)
                || shouldSuppressUnchangedToast(outcome, suppressedByPull, false)) return "";
        return switch (outcome) {
            case PENDING_CONFIRM -> PhoneCockpitCard.REFRESH_PENDING_CONFIRM_HINT;
            case SAME_TIME_PENDING -> PhoneCockpitCard.SAME_TIME_HINT;
            case NO_REPLY -> PhoneCockpitCard.NO_REPLY_HINT;
            case UNCHANGED -> PhoneCockpitCard.REFRESH_UNCHANGED_TIMEOUT_HINT;
            default -> "";
        };
    }

    static Phase mapTerminalRefreshState(PhoneCockpitCard.RefreshState state) {
        if (state == PhoneCockpitCard.RefreshState.UPDATED) {
            return Phase.SETTLING_UPDATED;
        }
        if (state == PhoneCockpitCard.RefreshState.SAME_TIME_PENDING) return Phase.SETTLING_SAME_TIME_PENDING;
        if (state == PhoneCockpitCard.RefreshState.NO_REPLY) return Phase.SETTLING_NO_REPLY;
        if (state == PhoneCockpitCard.RefreshState.PENDING_CONFIRM) {
            return Phase.SETTLING_PENDING_CONFIRM;
        }
        if (state == PhoneCockpitCard.RefreshState.UNCHANGED) {
            return Phase.SETTLING_UNCHANGED;
        }
        if (state == PhoneCockpitCard.RefreshState.REFRESHING) {
            return Phase.REFRESHING;
        }
        return Phase.COLLAPSING;
    }

    static IndicatorSpec formatIndicatorSpec(
            Phase phase, Availability availability, float pullProgress, boolean demoMode) {
        Phase safePhase = phase == null ? Phase.IDLE : phase;
        Availability safeAvail = availability == null ? Availability.UNBOUND_WIDGET : availability;
        float clampedProgress = Math.max(0f, Math.min(1f, pullProgress));
        float arrowDeg = clampedProgress * 180f;

        if (safePhase == Phase.SETTLING_UPDATED) {
            return new IndicatorSpec(
                    demoMode ? "演示车况已更新" : "车况已更新",
                    GlyphMode.CHECKMARK,
                    0f,
                    false,
                    true);
        }
        if (safePhase == Phase.SETTLING_SAME_TIME_PENDING) {
            return new IndicatorSpec("已回传，时间未变，状态待确认", GlyphMode.REFRESH_STATIC, 0f, true, false);
        }
        if (safePhase == Phase.SETTLING_NO_REPLY) {
            return new IndicatorSpec(PhoneCockpitCard.NO_REPLY_HINT, GlyphMode.REFRESH_STATIC, 0f, false, false);
        }
        if (safePhase == Phase.SETTLING_PENDING_CONFIRM) {
            return new IndicatorSpec(
                    WidgetReadBackJudge.PENDING_CONFIRM_PROMPT,
                    GlyphMode.REFRESH_STATIC,
                    0f,
                    true,
                    false);
        }
        if (safePhase == Phase.SETTLING_UNCHANGED) {
            return new IndicatorSpec(
                    "暂未收到新数据",
                    GlyphMode.REFRESH_STATIC,
                    0f,
                    false,
                    false);
        }
        if (safePhase == Phase.REFRESHING || safeAvail == Availability.ALREADY_REFRESHING) {
            return new IndicatorSpec(
                    "正在刷新车况…",
                    GlyphMode.SPINNING,
                    0f,
                    true,
                    false);
        }

        switch (safeAvail) {
            case READY_LIVE_WIDGET:
                if (safePhase == Phase.ARMED) {
                    return new IndicatorSpec("松手刷新车况", GlyphMode.ARROW_ROTATING, 180f, true, false);
                }
                return new IndicatorSpec("下拉刷新车况", GlyphMode.ARROW_ROTATING, arrowDeg, false, false);
            case READY_DEMO_COCKPIT:
                if (safePhase == Phase.ARMED) {
                    return new IndicatorSpec("松手刷新演示车况", GlyphMode.ARROW_ROTATING, 180f, true, false);
                }
                return new IndicatorSpec("下拉刷新演示车况", GlyphMode.ARROW_ROTATING, arrowDeg, false, false);
            case CONTROL_BUSY:
                return new IndicatorSpec("正在执行车控，请稍候", GlyphMode.REFRESH_STATIC, 0f, false, false);
            case READ_ONLY_BRAND:
                return new IndicatorSpec("请在官方 App 刷新车况", GlyphMode.REFRESH_STATIC, 0f, false, false);
            case AUTO_PUSH_ONLY:
                return new IndicatorSpec("官方小组件自动同步车况", GlyphMode.REFRESH_STATIC, 0f, false, false);
            case UNBOUND_WIDGET:
            default:
                return new IndicatorSpec("绑定小组件后可下拉刷新", GlyphMode.REFRESH_STATIC, 0f, false, false);
        }
    }
}
