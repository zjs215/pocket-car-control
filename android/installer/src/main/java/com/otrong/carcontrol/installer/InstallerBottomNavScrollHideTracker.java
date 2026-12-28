package com.otrong.carcontrol.installer;

import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;

/**
 * Pure Java 8 directional scroll state machine controlling automatic hide-on-downward-browse
 * ({@code scrollY} increasing) and reveal-on-upward-return ({@code scrollY} decreasing) for
 * {@link InstallerBottomNavBar}, kept 1-to-1 aligned with {@code BottomNavScrollHideTracker} in
 * the main companion app.
 */
final class InstallerBottomNavScrollHideTracker {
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

    InstallerBottomNavScrollHideTracker(
            int topPinThresholdPx,
            int hideThresholdPx,
            int showThresholdPx,
            int minScrollableRangePx) {
        this.topPinThresholdPx = Math.max(0, topPinThresholdPx);
        this.hideThresholdPx = Math.max(1, hideThresholdPx);
        this.showThresholdPx = Math.max(1, showThresholdPx);
        this.minScrollableRangePx = Math.max(1, minScrollableRangePx);
    }

    static InstallerBottomNavScrollHideTracker forDensity(float density) {
        float safeDensity = density > 0f ? density : 1f;
        return new InstallerBottomNavScrollHideTracker(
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
            if (accumulatedDeltaPx < 0) {
                accumulatedDeltaPx = 0;
            }
            accumulatedDeltaPx += dy;
            if (!hidden && accumulatedDeltaPx >= hideThresholdPx) {
                hidden = true;
                accumulatedDeltaPx = 0;
            }
        } else {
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

    boolean reveal() {
        boolean wasHidden = hidden;
        hidden = false;
        accumulatedDeltaPx = 0;
        hasLastScrollSample = false;
        return wasHidden;
    }

    void reanchor(int currentScrollYPx, int maxScrollRangePx) {
        lastClampedScrollYPx = clampScrollYPx(currentScrollYPx, maxScrollRangePx);
        accumulatedDeltaPx = 0;
        hasLastScrollSample = true;
    }
}
