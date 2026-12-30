package com.otrong.carcontrol.handheld;

import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;

/** Tracks one active scroll view, with different thresholds for hiding and revealing the bar. */
public final class BottomNavScrollHideTracker {
    private final int topPinThresholdPx;
    private final int hideThresholdPx;
    private final int showThresholdPx;
    private final int minScrollableRangePx;

    private boolean hidden;
    private int accumulatedDeltaPx;
    private boolean hasLastScrollSample = true;
    private int lastClampedScrollYPx;

    private BottomNavScrollHideTracker(float density) {
        topPinThresholdPx = Math.max(1, Math.round(24f * density));
        hideThresholdPx = Math.max(1, Math.round(28f * density));
        showThresholdPx = Math.max(1, Math.round(16f * density));
        minScrollableRangePx = Math.max(1, Math.round(56f * density));
    }

    public static BottomNavScrollHideTracker forDensity(float density) {
        return new BottomNavScrollHideTracker(density > 0f ? density : 1f);
    }

    private static int clampScrollYPx(int rawScrollYPx, int maxScrollRangePx) {
        if (rawScrollYPx <= 0) return 0;
        if (maxScrollRangePx > 0 && rawScrollYPx > maxScrollRangePx) {
            return maxScrollRangePx;
        }
        return rawScrollYPx;
    }

    public static int computeMaxScrollRangePx(ScrollView scrollView) {
        if (scrollView == null || scrollView.getChildCount() == 0) return 0;
        int svHeight = scrollView.getHeight();
        if (svHeight <= 0) return 0;
        View child = scrollView.getChildAt(0);
        if (child == null || child.getHeight() <= 0) return 0;
        int viewportHeight = svHeight - scrollView.getPaddingTop() - scrollView.getPaddingBottom();
        if (viewportHeight <= 0) return 0;
        int verticalMargins = 0;
        ViewGroup.LayoutParams lp = child.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams mlp) {
            verticalMargins = mlp.topMargin + mlp.bottomMargin;
        }
        return Math.max(0, child.getHeight() + verticalMargins - viewportHeight);
    }

    public static int computeFullHideTranslationPx(
            int barHeightPx,
            int fallbackBarHeightPx,
            int bottomMarginPx,
            int shadowClearancePx) {
        int resolvedHeight = barHeightPx > 0 ? barHeightPx : Math.max(0, fallbackBarHeightPx);
        return resolvedHeight + Math.max(0, bottomMarginPx) + Math.max(0, shadowClearancePx);
    }

    public boolean isHidden() {
        return hidden;
    }

    public boolean onScroll(int rawScrollYPx, int maxScrollRangePx, boolean suppressAutoHide) {
        int clampedY = clampScrollYPx(rawScrollYPx, maxScrollRangePx);
        boolean shortPage = maxScrollRangePx >= 0 && maxScrollRangePx < minScrollableRangePx;
        if (suppressAutoHide || shortPage || clampedY <= topPinThresholdPx) {
            hidden = false;
            anchor(clampedY);
            return false;
        }
        if (!hasLastScrollSample) {
            anchor(clampedY);
            return hidden;
        }

        int dy = clampedY - lastClampedScrollYPx;
        lastClampedScrollYPx = clampedY;
        if (dy == 0) return hidden;

        int towardToggle = hidden ? -dy : dy;
        accumulatedDeltaPx = towardToggle > 0 ? accumulatedDeltaPx + towardToggle : 0;
        if (accumulatedDeltaPx >= (hidden ? showThresholdPx : hideThresholdPx)) {
            hidden = !hidden;
            accumulatedDeltaPx = 0;
        }
        return hidden;
    }

    /** Show the bar and wait for a fresh scroll sample after a tab switch. */
    public boolean reveal() {
        boolean wasHidden = hidden;
        hidden = false;
        accumulatedDeltaPx = 0;
        hasLastScrollSample = false;
        return wasHidden;
    }

    public void reanchor(int currentScrollYPx, int maxScrollRangePx) {
        anchor(clampScrollYPx(currentScrollYPx, maxScrollRangePx));
    }

    private void anchor(int clampedY) {
        lastClampedScrollYPx = clampedY;
        accumulatedDeltaPx = 0;
        hasLastScrollSample = true;
    }
}
