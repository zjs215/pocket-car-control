package com.otrong.carcontrol.phone;

import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;

/**
 * Pure Java 8 directional scroll state machine controlling automatic hide-on-downward-browse
 * ({@code scrollY} increasing) and reveal-on-upward-return ({@code scrollY} decreasing) for the
 * floating Liquid-Glass bottom navigation bar ({@link MiuixNavigationBar}).
 *
 * <p>Guards against common mobile bottom-bar regressions:
 * <ul>
 *   <li><b>Top pin zone</b>: forces the bar visible whenever {@code scrollY <= 24dp} so returning
 *       near the top or pulling down to refresh in {@code 座舱} never leaves the bar hidden.</li>
 *   <li><b>Overscroll bounce clamping</b>: clamps raw {@code scrollY} into
 *       {@code [0, maxScrollRangePx]} so elastic bottom overscroll rebound never falsely pops the
 *       bar back up at the end of a downward fling.</li>
 *   <li><b>Short-page deadlock guard</b>: keeps the bar pinned visible whenever total scrollable
 *       range is below {@code 56dp}.</li>
 *   <li><b>Directional hysteresis</b>: requires {@code 28dp} cumulative downward travel to hide and
 *       {@code 16dp} cumulative upward travel to reveal, filtering out finger micro-jitter.</li>
 * </ul>
 */
final class BottomNavScrollHideTracker {
    static final float TOP_PIN_THRESHOLD_DP = 24f;
    static final float HIDE_SCROLL_DELTA_DP = 28f;
    static final float SHOW_SCROLL_DELTA_DP = 16f;
    static final float MIN_SCROLLABLE_RANGE_DP = 56f;

    private final int topPinThresholdPx;
    private final int hideThresholdPx;
    private final int showThresholdPx;
    private final int minScrollableRangePx;

    private boolean hidden;
    private int accumulatedDeltaPx;
    private boolean hasLastScrollSample = true;
    private int lastClampedScrollYPx;

    BottomNavScrollHideTracker(
            int topPinThresholdPx,
            int hideThresholdPx,
            int showThresholdPx,
            int minScrollableRangePx) {
        this.topPinThresholdPx = Math.max(0, topPinThresholdPx);
        this.hideThresholdPx = Math.max(1, hideThresholdPx);
        this.showThresholdPx = Math.max(1, showThresholdPx);
        this.minScrollableRangePx = Math.max(1, minScrollableRangePx);
    }

    static BottomNavScrollHideTracker forDensity(float density) {
        float safeDensity = density > 0f ? density : 1f;
        return new BottomNavScrollHideTracker(
                Math.max(1, Math.round(TOP_PIN_THRESHOLD_DP * safeDensity)),
                Math.max(1, Math.round(HIDE_SCROLL_DELTA_DP * safeDensity)),
                Math.max(1, Math.round(SHOW_SCROLL_DELTA_DP * safeDensity)),
                Math.max(1, Math.round(MIN_SCROLLABLE_RANGE_DP * safeDensity)));
    }

    static int clampScrollYPx(int rawScrollYPx, int maxScrollRangePx) {
        if (rawScrollYPx <= 0) return 0;
        if (maxScrollRangePx > 0 && rawScrollYPx > maxScrollRangePx) {
            return maxScrollRangePx;
        }
        return rawScrollYPx;
    }

    static int computeMaxScrollRangePx(ScrollView scrollView) {
        if (scrollView == null || scrollView.getChildCount() == 0) return 0;
        int svHeight = scrollView.getHeight();
        if (svHeight <= 0) return 0;
        View child = scrollView.getChildAt(0);
        if (child == null || child.getHeight() <= 0) return 0;
        int viewportHeight = svHeight - scrollView.getPaddingTop() - scrollView.getPaddingBottom();
        if (viewportHeight <= 0) return 0;
        int verticalMargins = 0;
        ViewGroup.LayoutParams lp = child.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
            verticalMargins = mlp.topMargin + mlp.bottomMargin;
        }
        return Math.max(0, child.getHeight() + verticalMargins - viewportHeight);
    }

    static int computeFullHideTranslationPx(
            int barHeightPx,
            int fallbackBarHeightPx,
            int bottomMarginPx,
            int shadowClearancePx) {
        int resolvedHeight = barHeightPx > 0 ? barHeightPx : Math.max(0, fallbackBarHeightPx);
        return resolvedHeight + Math.max(0, bottomMarginPx) + Math.max(0, shadowClearancePx);
    }

    boolean isHidden() {
        return hidden;
    }

    int accumulatedDeltaPx() {
        return accumulatedDeltaPx;
    }

    /**
     * Evaluates a vertical scroll sample from the currently active tab scroller and returns whether
     * the bottom navigation bar should be hidden ({@code true}) or shown ({@code false}).
     */
    boolean onScroll(int rawScrollYPx, int maxScrollRangePx, boolean suppressAutoHide) {
        int clampedY = clampScrollYPx(rawScrollYPx, maxScrollRangePx);
        if (suppressAutoHide) {
            hidden = false;
            accumulatedDeltaPx = 0;
            lastClampedScrollYPx = clampedY;
            hasLastScrollSample = true;
            return false;
        }
        if (maxScrollRangePx >= 0 && maxScrollRangePx < minScrollableRangePx) {
            hidden = false;
            accumulatedDeltaPx = 0;
            lastClampedScrollYPx = clampedY;
            hasLastScrollSample = true;
            return false;
        }
        if (clampedY <= topPinThresholdPx) {
            hidden = false;
            accumulatedDeltaPx = 0;
            lastClampedScrollYPx = clampedY;
            hasLastScrollSample = true;
            return false;
        }
        if (!hasLastScrollSample) {
            hasLastScrollSample = true;
            lastClampedScrollYPx = clampedY;
            accumulatedDeltaPx = 0;
            return hidden;
        }

        int dy = clampedY - lastClampedScrollYPx;
        lastClampedScrollYPx = clampedY;
        if (dy == 0) {
            return hidden;
        }

        if (dy > 0) {
            // Browsing downward (content moving up, finger swiping up) -> accumulate toward hide
            if (accumulatedDeltaPx < 0) {
                accumulatedDeltaPx = 0;
            }
            accumulatedDeltaPx += dy;
            if (!hidden && accumulatedDeltaPx >= hideThresholdPx) {
                hidden = true;
                accumulatedDeltaPx = 0;
            }
        } else {
            // Scrolling back upward (content moving down, finger swiping down) -> accumulate toward show
            if (accumulatedDeltaPx > 0) {
                accumulatedDeltaPx = 0;
            }
            accumulatedDeltaPx += dy;
            if (hidden && -accumulatedDeltaPx >= showThresholdPx) {
                hidden = false;
                accumulatedDeltaPx = 0;
            }
        }
        return hidden;
    }

    /**
     * Forces the bottom bar back to the visible state and clears accumulated deltas, awaiting the
     * next scroll sample or an explicit {@link #reanchor(int, int)} call.
     */
    boolean reveal() {
        boolean wasHidden = hidden;
        hidden = false;
        accumulatedDeltaPx = 0;
        hasLastScrollSample = false;
        return wasHidden;
    }

    /**
     * Anchors the baseline scroll offset to the active tab's current {@code scrollY} without
     * synthesizing a cross-tab delta jump.
     */
    void reanchor(int currentScrollYPx, int maxScrollRangePx) {
        lastClampedScrollYPx = clampScrollYPx(currentScrollYPx, maxScrollRangePx);
        accumulatedDeltaPx = 0;
        hasLastScrollSample = true;
    }
}
