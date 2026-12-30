package com.otrong.carcontrol.handheld;

/** Geometry and gesture thresholds shared by the phone and installer navigation bars. */
public final class BottomNavMotion {
    public static final int TIER_DUAL_CLIP_CAPSULE = 0;
    public static final int TIER_CLEAR_MAGNIFIED_DROPLET = 1;
    public static final int TIER_AGSL_REFRACTION = 2;

    public static final float MAX_SCRUB_OVERSCROLL = 0.14f;
    private static final float SCRUB_OVERSCROLL_DAMPING = 0.22f;
    public static final float MAX_VELOCITY_STRETCH = 0.22f;
    private static final float TAP_GLIDE_BASE_STRETCH = 0.085f;
    private static final float DECK_SWIPE_MAX_STRETCH = 0.085f;
    private static final float LENS_CROSSFADE_LIFT_SPAN = 0.30f;

    private final int tabCount;
    private final float liftExpansion;
    private final float compression;

    public BottomNavMotion(int tabCount, float liftExpansion, float compression) {
        this.tabCount = tabCount;
        this.liftExpansion = liftExpansion;
        this.compression = compression;
    }

    public float computeCellWidthPx(int barWidthPx, int innerPadPx, int cellGapPx) {
        float innerW = Math.max(1f, barWidthPx - innerPadPx * 2f);
        return Math.max(1f, (innerW - cellGapPx * (tabCount - 1f)) / (float) tabCount);
    }

    public float mapTouchXToLensPosition(
            float touchX,
            int barWidthPx,
            int innerPadPx,
            int cellGapPx,
            boolean rtl) {
        if (barWidthPx <= 0) return 0f;
        float cellW = computeCellWidthPx(barWidthPx, innerPadPx, cellGapPx);
        float step = Math.max(1f, cellW + cellGapPx);
        float localFromStart = rtl
                ? (barWidthPx - innerPadPx - touchX)
                : (touchX - innerPadPx);
        float raw = (localFromStart - cellW * 0.5f) / step;
        if (raw < 0f) {
            return Math.max(-MAX_SCRUB_OVERSCROLL, raw * SCRUB_OVERSCROLL_DAMPING);
        }
        float maxIndex = tabCount - 1f;
        if (raw > maxIndex) {
            return maxIndex + Math.min(MAX_SCRUB_OVERSCROLL, (raw - maxIndex) * SCRUB_OVERSCROLL_DAMPING);
        }
        return raw;
    }

    public int resolveTappedIndex(float x, int width, int padding, int gap, boolean rtl) {
        float position = mapTouchXToLensPosition(x, width, padding, gap, rtl);
        return Math.max(0, Math.min(tabCount - 1, Math.round(position)));
    }

    public static boolean shouldEnterBarScrub(float dx, float dy, int touchSlopPx) {
        float minHorizontal = Math.max(8f, (float) touchSlopPx);
        return Math.abs(dx) >= minHorizontal && Math.abs(dx) >= Math.abs(dy) * 0.85f;
    }

    public int resolveScrubSettleTabIndex(float lensPosition, float velocityTabsPerSec) {
        float adjusted = lensPosition;
        if (Math.abs(velocityTabsPerSec) >= 2.2f) {
            adjusted += velocityTabsPerSec > 0f ? 0.28f : -0.28f;
        }
        return Math.max(0, Math.min(tabCount - 1, Math.round(adjusted)));
    }

    public int resolveReleaseSettleTabIndex(
            int touchStartTabIndex,
            int downTabIndex,
            int releaseTouchTabIndex,
            float currentLensPosition,
            boolean draggedHorizontally,
            boolean holdGlideRunning,
            float maxHorizontalDisplacementPx,
            float cellWidthPx,
            float velocityTabsPerSec) {
        int maxIdx = tabCount - 1;
        int clampedReleaseTab = Math.max(0, Math.min(maxIdx, releaseTouchTabIndex));
        if (!draggedHorizontally || holdGlideRunning) {
            return clampedReleaseTab;
        }
        int clampedStart = Math.max(0, Math.min(maxIdx, touchStartTabIndex));
        int clampedDown = Math.max(0, Math.min(maxIdx, downTabIndex));
        float sameTabSlopLimitPx = Math.max(1f, cellWidthPx) * 0.42f;
        if (clampedDown != clampedStart
                && clampedDown == clampedReleaseTab
                && maxHorizontalDisplacementPx < sameTabSlopLimitPx) {
            return clampedReleaseTab;
        }
        return resolveScrubSettleTabIndex(currentLensPosition, velocityTabsPerSec);
    }

    public static boolean shouldIgnoreDeckPositionEcho(
            boolean isScrubbing,
            boolean forwardingBarScrub,
            boolean scrubSettleRunning,
            int settlingTargetIndex,
            float incomingScrollPosition) {
        if (isScrubbing || forwardingBarScrub) {
            return true;
        }
        if (scrubSettleRunning && settlingTargetIndex >= 0) {
            return Math.abs(incomingScrollPosition - settlingTargetIndex) <= 0.03f;
        }
        return false;
    }

    public int resolveHapticDetentTab(float lensPosition, int currentDetentTabIndex) {
        int clampedCurrent = Math.max(0, Math.min(tabCount - 1, currentDetentTabIndex));
        float diff = lensPosition - clampedCurrent;
        if (diff > 0.56f) {
            return Math.min(tabCount - 1, Math.round(lensPosition));
        }
        if (diff < -0.56f) {
            return Math.max(0, Math.round(lensPosition));
        }
        return clampedCurrent;
    }

    public static float computeVelocityStretchFactor(float velocityPxPerSec, float cellWidthPx) {
        float refSpeed = Math.max(120f, cellWidthPx * 7.2f);
        float norm = Math.abs(velocityPxPerSec) / refSpeed;
        float curved = MAX_VELOCITY_STRETCH * (norm / (1f + norm * 0.85f));
        return Math.max(0f, Math.min(MAX_VELOCITY_STRETCH, curved));
    }

    public static float computeDeckMotionStretch(float scrollPosition) {
        float nearest = Math.round(scrollPosition);
        float dist = Math.abs(scrollPosition - nearest);
        if (dist <= 0.008f) {
            return 0f;
        }
        float norm = Math.min(1f, dist * 2f);
        return (float) Math.sin(norm * (Math.PI * 0.5)) * DECK_SWIPE_MAX_STRETCH;
    }

    public static float computeTapGlideStretch(float animProgress, float tabDistance) {
        float t = Math.max(0f, Math.min(1f, animProgress));
        if (t <= 0.001f || t >= 0.999f) {
            return 0f;
        }
        float span = Math.max(1f, Math.min(2f, tabDistance));
        float peak = TAP_GLIDE_BASE_STRETCH + (span - 1f) * 0.03f;
        return (float) Math.sin(Math.PI * t) * Math.min(MAX_VELOCITY_STRETCH, peak);
    }

    public static float computeLensOverlayAlpha(float liftProgress) {
        float lift = Math.max(0f, Math.min(1f, liftProgress));
        if (lift <= 0.004f) {
            return 0f;
        }
        if (lift >= LENS_CROSSFADE_LIFT_SPAN) {
            return 1f;
        }
        float t = lift / LENS_CROSSFADE_LIFT_SPAN;
        return t * t * (3f - 2f * t);
    }

    public static boolean shouldDrawRestingUnderlay(float liftProgress) {
        return computeLensOverlayAlpha(liftProgress) < 0.996f;
    }

    /**
     * Computes capsule/lens bounds using a unified circular-arc full-stadium corner radius
     * ({@code radius = min(width, height) * 0.5f}) across both stopped ({@code lift == 0f}) and
     * dragging ({@code lift == 1f}) states so the corner shape never shifts on stop.
     */
    public void computeLensBounds(
            float[] outBounds5,
            int barWidthPx,
            int barHeightPx,
            int innerPadPx,
            int cellGapPx,
            int restingCellHeightPx,
            float lensPosition,
            float liftProgress,
            float velocityStretchFactor,
            boolean rtl) {
        if (outBounds5 == null || outBounds5.length < 5) return;
        float lift = Math.max(0f, Math.min(1f, liftProgress));
        float stretch = Math.max(0f, Math.min(MAX_VELOCITY_STRETCH, velocityStretchFactor));
        float cellW = computeCellWidthPx(barWidthPx, innerPadPx, cellGapPx);
        float step = cellW + cellGapPx;

        float ltrCenterX = innerPadPx + cellW * 0.5f + lensPosition * step;
        float cx = rtl ? (barWidthPx - ltrCenterX) : ltrCenterX;
        float cy = barHeightPx * 0.5f;

        float width = cellW * (1f + liftExpansion * lift + stretch);
        float restingHeight = Math.max(1f, restingCellHeightPx - (cellW * stretch * compression));
        float extraVerticalPop = Math.max(4f, (barHeightPx - restingCellHeightPx) * 0.74f);
        float liftedHeight = barHeightPx + extraVerticalPop - (cellW * stretch * (2f * compression));
        float height = restingHeight + (liftedHeight - restingHeight) * lift;

        // Identical 100% full semi-circular stadium capsule corner ratio in both stopped & dragged states
        float radius = Math.min(width, height) * 0.5f;

        outBounds5[0] = cx - width * 0.5f;
        outBounds5[1] = cy - height * 0.5f;
        outBounds5[2] = cx + width * 0.5f;
        outBounds5[3] = cy + height * 0.5f;
        outBounds5[4] = Math.max(0f, radius);
    }

    public static int resolveLensRenderTier(
            int sdkInt,
            boolean glassEnabled,
            boolean hasBackdropSource,
            boolean agslShaderAvailable) {
        if (!glassEnabled || !hasBackdropSource) {
            return TIER_DUAL_CLIP_CAPSULE;
        }
        if (sdkInt >= 33 && agslShaderAvailable) {
            return TIER_AGSL_REFRACTION;
        }
        if (sdkInt >= 31) {
            return TIER_CLEAR_MAGNIFIED_DROPLET;
        }
        return TIER_DUAL_CLIP_CAPSULE;
    }
}
