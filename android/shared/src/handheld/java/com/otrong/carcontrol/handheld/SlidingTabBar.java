package com.otrong.carcontrol.handheld;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;

import java.util.function.Consumer;

/**
 * Shared interaction state for the phone and installer tab decks. Tabs are in enum order.
 * The two bars retain their own palettes, icons, badge semantics and accessibility labels.
 */
public abstract class SlidingTabBar<T extends Enum<T>> extends FrameLayout {
    public interface ScrubPositionListener {
        void onBarScrubPositionChanged(float lensPosition);
    }

    public interface HideFractionListener {
        void onHideFractionChanged(float hideFraction);
    }

    private static final long TAP_GLIDE_DURATION_MS = 235L;
    public static final long PRESS_HOLD_SCRUB_DELAY_MS = 185L;
    private static final long SCROLL_HIDE_DURATION_MS = 235L;
    private static final long SCROLL_SHOW_DURATION_MS = 215L;
    private static final TimeInterpolator SCROLL_HIDE_INTERPOLATOR =
            new PathInterpolator(0.32f, 0f, 0.20f, 1f);
    private static final TimeInterpolator SCROLL_SHOW_INTERPOLATOR =
            new PathInterpolator(0.18f, 0.90f, 0.24f, 1f);

    private final T[] tabs;
    private final BottomNavMotion motion;
    private final Consumer<T> onTabTapped;
    private final ScrubPositionListener onBarScrubPositionChanged;
    private final Consumer<T> onTabScrubSettled;

    protected final int innerPadPx;
    protected final int cellGapPx;
    protected final int cellHeightPx;
    protected final float[] lensGeometry = new float[5]; // left, top, right, bottom, radius
    private final int touchSlopPx;
    private T selectedTab;
    private float scrollPosition = 0f;
    private float lensPosition = 0f;
    private float touchLiftProgress = 0f;
    private float tapGlideStretchFactor = 0f;
    private float velocityStretchFactor = 0f;

    // Touch & scrubbing state
    private float downX;
    private float downY;
    private boolean touchDownActive;
    private boolean isScrubbing;
    private boolean draggedHorizontally;
    private float maxHorizontalDisplacementPx;
    private int touchStartTabIndex = 0;
    private int downTabIndex = 0;
    private boolean forwardingBarScrub;
    private int activeHapticDetentIndex = 0;
    private int settlingScrubTargetIndex = -1;
    private long lastMoveUptimeMs;
    private VelocityTracker velocityTracker;
    private ValueAnimator liftAnimator;
    private ValueAnimator holdGlideAnimator;
    private ValueAnimator scrubSettleAnimator;
    private ValueAnimator tapGlideAnimator;
    private ValueAnimator scrollHideAnimator;
    private HideFractionListener onHideFractionChanged = f -> {};
    private boolean scrollHidden;
    private float hideFraction;
    private int activeHideTranslationPx;
    private boolean stretchDecayPosted;

    private final Runnable pressHoldScrubRunnable = () -> {
        if (!touchDownActive || isScrubbing || getWidth() <= 0) return;
        enterBarScrub(downX, true);
    };

    private final Runnable stretchDecayRunnable = new Runnable() {
        @Override
        public void run() {
            stretchDecayPosted = false;
            if (velocityStretchFactor <= 0.002f) {
                if (velocityStretchFactor != 0f) {
                    velocityStretchFactor = 0f;
                    syncLensVisuals();
                }
                return;
            }
            long now = android.os.SystemClock.uptimeMillis();
            if (!touchDownActive || now - lastMoveUptimeMs > 20L) {
                velocityStretchFactor *= 0.78f;
                if (velocityStretchFactor < 0.002f) {
                    velocityStretchFactor = 0f;
                }
                syncLensVisuals();
            }
            if (velocityStretchFactor > 0.002f && isAttachedToWindow()) {
                stretchDecayPosted = true;
                postOnAnimation(this);
            }
        }
    };

    protected SlidingTabBar(
            Context context, T[] tabs, BottomNavMotion motion,
            Consumer<T> onTabTapped, ScrubPositionListener onBarScrubPositionChanged,
            Consumer<T> onTabScrubSettled) {
        super(context);
        this.tabs = tabs;
        this.motion = motion;
        selectedTab = tabs[0];
        this.onTabTapped = onTabTapped == null ? tab -> {} : onTabTapped;
        this.onBarScrubPositionChanged = onBarScrubPositionChanged == null
                ? pos -> {} : onBarScrubPositionChanged;
        this.onTabScrubSettled = onTabScrubSettled == null ? this.onTabTapped : onTabScrubSettled;
        float density = context.getResources().getDisplayMetrics().density;
        innerPadPx = Math.round(5 * density);
        cellGapPx = Math.round(4 * density);
        cellHeightPx = Math.round(48 * density);
        touchSlopPx = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    protected abstract void refreshAccessibilitySelection();
    protected abstract void applyLensState(float lift);
    public abstract void invalidateBackdropBlur();

    protected final void selectFromAccessibility(T tab) {
        if (selectedTab == tab) return;
        float span = Math.abs(tab.ordinal() - lensPosition);
        selectedTab = tab;
        refreshAccessibilitySelection();
        triggerTapGlideStretch(span);
        onTabTapped.accept(tab);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ViewParent parent = getParent();
        if (parent instanceof ViewGroup vg) {
            vg.setClipChildren(false);
        }
    }

    @Override
    public void setEnabled(boolean enabled) {
        boolean wasEnabled = isEnabled();
        super.setEnabled(enabled);
        if (wasEnabled && !enabled) {
            abortActiveTouchInteraction();
        }
        refreshAccessibilitySelection();
    }

    private void abortActiveTouchInteraction() {
        boolean wasScrubbing = isScrubbing;
        touchDownActive = false;
        isScrubbing = false;
        draggedHorizontally = false;
        removeCallbacks(pressHoldScrubRunnable);
        if (holdGlideAnimator != null && holdGlideAnimator.isRunning()) {
            holdGlideAnimator.cancel();
        }
        recycleVelocityTracker();
        if (wasScrubbing
                || touchLiftProgress > 0.004f
                || Math.abs(lensPosition - Math.round(lensPosition)) > 0.01f) {
            int targetIndex = Math.max(0, Math.min(tabs.length - 1, Math.round(lensPosition)));
            T settledTab = tabs[targetIndex];
            selectedTab = settledTab;
            refreshAccessibilitySelection();
            if (isAttachedToWindow() && getWidth() > 0) {
                startScrubSettleAnimation(targetIndex, settledTab);
            } else {
                cancelAnimators();
                touchLiftProgress = 0f;
                velocityStretchFactor = 0f;
                lensPosition = targetIndex;
                scrollPosition = targetIndex;
                settlingScrubTargetIndex = -1;
                syncLensVisuals();
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(pressHoldScrubRunnable);
        removeCallbacks(stretchDecayRunnable);
        stretchDecayPosted = false;
        if (scrollHideAnimator != null) {
            scrollHideAnimator.cancel();
            scrollHideAnimator = null;
        }
        cancelAnimators();
        recycleVelocityTracker();
        super.onDetachedFromWindow();
    }

    public final void setOnHideFractionChangedListener(HideFractionListener listener) {
        this.onHideFractionChanged = listener == null ? f -> {} : listener;
    }

    public final boolean isUserInteracting() {
        return touchDownActive
                || isScrubbing
                || (holdGlideAnimator != null && holdGlideAnimator.isRunning())
                || (scrubSettleAnimator != null && scrubSettleAnimator.isRunning());
    }

    public final boolean isScrollHidden() {
        return scrollHidden;
    }

    public final float hideFraction() {
        return hideFraction;
    }

    public final boolean isFullyScrollHidden() {
        return scrollHidden && hideFraction >= 0.999f;
    }

    public final void refreshHideTranslationPx(int fullHideTranslationPx) {
        this.activeHideTranslationPx = Math.max(0, fullHideTranslationPx);
        if (hideFraction > 0f) {
            setTranslationY(hideFraction * this.activeHideTranslationPx);
            onHideFractionChanged.onHideFractionChanged(hideFraction);
        }
    }

    public final void setScrollHidden(boolean hidden, boolean animate, int fullHideTranslationPx) {
        if (hidden && isUserInteracting()) {
            return;
        }
        this.activeHideTranslationPx = Math.max(0, fullHideTranslationPx);
        float target = hidden ? 1f : 0f;
        if (this.scrollHidden == hidden) {
            if ((scrollHideAnimator == null || !scrollHideAnimator.isRunning())
                    && Math.abs(hideFraction - target) > 0.002f) {
                applyHideFraction(target);
            } else if (hidden && (scrollHideAnimator == null || !scrollHideAnimator.isRunning())) {
                setTranslationY(this.activeHideTranslationPx);
            }
            return;
        }
        this.scrollHidden = hidden;
        setImportantForAccessibility(hidden
                ? IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                : IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        if (scrollHideAnimator != null) {
            scrollHideAnimator.cancel();
            scrollHideAnimator = null;
        }
        float distance = Math.abs(target - hideFraction);
        if (!animate || !isAttachedToWindow() || getVisibility() != View.VISIBLE || distance < 0.002f) {
            applyHideFraction(target);
            return;
        }
        long baseDuration = hidden ? SCROLL_HIDE_DURATION_MS : SCROLL_SHOW_DURATION_MS;
        long duration = Math.max(90L, Math.round(baseDuration * distance));
        ValueAnimator animator = ValueAnimator.ofFloat(hideFraction, target);
        animator.setDuration(duration);
        animator.setInterpolator(hidden ? SCROLL_HIDE_INTERPOLATOR : SCROLL_SHOW_INTERPOLATOR);
        animator.addUpdateListener(a -> applyHideFraction((Float) a.getAnimatedValue()));
        animator.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (scrollHideAnimator == animation) {
                    scrollHideAnimator = null;
                }
                if (!cancelled) {
                    applyHideFraction(target);
                }
            }
        });
        scrollHideAnimator = animator;
        animator.start();
    }

    private void applyHideFraction(float fraction) {
        float clamped = Math.max(0f, Math.min(1f, fraction));
        this.hideFraction = clamped;
        setTranslationY(clamped * activeHideTranslationPx);
        onHideFractionChanged.onHideFractionChanged(clamped);
        if (clamped < 0.999f) {
            invalidateBackdropBlur();
        }
    }

    public final void setSelectedTab(T tab) {
        selectedTab = tab == null ? tabs[0] : tab;
        if (getWidth() <= 0 && !isScrubbing) {
            float idx = selectedTab.ordinal();
            this.scrollPosition = idx;
            this.lensPosition = idx;
        }
        refreshAccessibilitySelection();
        syncLensVisuals();
    }

    public final void setScrollPosition(float position) {
        float clamped = Math.max(0f, Math.min(tabs.length - 1f, position));
        this.scrollPosition = clamped;
        this.selectedTab = tabs[Math.round(clamped)];
        refreshAccessibilitySelection();

        if (BottomNavMotion.shouldIgnoreDeckPositionEcho(
                isScrubbing,
                forwardingBarScrub,
                scrubSettleAnimator != null && scrubSettleAnimator.isRunning(),
                settlingScrubTargetIndex,
                clamped)) {
            invalidateBackdropBlur();
            return;
        }
        if (scrubSettleAnimator != null && scrubSettleAnimator.isRunning()) {
            scrubSettleAnimator.cancel();
            settlingScrubTargetIndex = -1;
        }
        this.lensPosition = clamped;
        syncLensVisuals();
        invalidateBackdropBlur();
    }

    public final T selectedTab() {
        return selectedTab;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        syncLensVisuals();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (scrollHidden && hideFraction > 0.35f) {
            return false;
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (!isEnabled() || getVisibility() != View.VISIBLE) {
            return super.onInterceptTouchEvent(ev);
        }
        return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled() || getVisibility() != View.VISIBLE || getWidth() <= 0) {
            return super.onTouchEvent(event);
        }
        int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN -> {
                if (scrubSettleAnimator != null && scrubSettleAnimator.isRunning()) {
                    scrubSettleAnimator.cancel();
                    settlingScrubTargetIndex = -1;
                }
                if (holdGlideAnimator != null && holdGlideAnimator.isRunning()) {
                    holdGlideAnimator.cancel();
                }
                if (tapGlideAnimator != null && tapGlideAnimator.isRunning()) {
                    tapGlideAnimator.cancel();
                    tapGlideStretchFactor = 0f;
                }
                removeCallbacks(pressHoldScrubRunnable);
                recycleVelocityTracker();
                velocityTracker = VelocityTracker.obtain();
                velocityTracker.addMovement(event);

                touchDownActive = true;
                isScrubbing = false;
                draggedHorizontally = false;
                maxHorizontalDisplacementPx = 0f;
                downX = event.getX();
                downY = event.getY();
                lastMoveUptimeMs = event.getEventTime();

                touchStartTabIndex = selectedTab.ordinal();
                downTabIndex = tabAtX(downX);
                activeHapticDetentIndex = touchStartTabIndex;
                postDelayed(pressHoldScrubRunnable, PRESS_HOLD_SCRUB_DELAY_MS);
                return true;
            }
            case MotionEvent.ACTION_MOVE -> {
                if (!touchDownActive) return false;
                if (velocityTracker != null) {
                    velocityTracker.addMovement(event);
                }
                float x = event.getX();
                float y = event.getY();
                float dx = x - downX;
                float dy = y - downY;
                maxHorizontalDisplacementPx = Math.max(maxHorizontalDisplacementPx, Math.abs(dx));
                boolean crossedScrubSlop = BottomNavMotion.shouldEnterBarScrub(dx, dy, touchSlopPx);
                if (!isScrubbing && crossedScrubSlop) {
                    removeCallbacks(pressHoldScrubRunnable);
                    draggedHorizontally = true;
                    enterBarScrub(x, false);
                }
                if (isScrubbing) {
                    if (!draggedHorizontally && crossedScrubSlop) {
                        draggedHorizontally = true;
                    }
                    if (!draggedHorizontally) {
                        return true;
                    }
                    if (holdGlideAnimator != null && holdGlideAnimator.isRunning()) {
                        holdGlideAnimator.cancel();
                    }
                    lastMoveUptimeMs = event.getEventTime();
                    float targetPos = motion.mapTouchXToLensPosition(
                            x, getWidth(), innerPadPx, cellGapPx, isRtl());
                    lensPosition = lensPosition + (targetPos - lensPosition) * 0.80f;
                    if (Math.abs(targetPos - lensPosition) < 0.003f) {
                        lensPosition = targetPos;
                    }

                    if (velocityTracker != null) {
                        velocityTracker.computeCurrentVelocity(1000);
                        float vx = velocityTracker.getXVelocity();
                        float cellW = motion.computeCellWidthPx(getWidth(), innerPadPx, cellGapPx);
                        float targetStretch = BottomNavMotion.computeVelocityStretchFactor(vx, cellW);
                        velocityStretchFactor = velocityStretchFactor
                                + (targetStretch - velocityStretchFactor) * 0.46f;
                        scheduleStretchDecay();
                    }

                    int nextDetent = motion.resolveHapticDetentTab(lensPosition, activeHapticDetentIndex);
                    if (nextDetent != activeHapticDetentIndex) {
                        activeHapticDetentIndex = nextDetent;
                        fireTickHaptic();
                    }
                    notifyBarScrubPosition(lensPosition);
                    syncLensVisuals();
                }
                return true;
            }
            case MotionEvent.ACTION_UP -> {
                if (!touchDownActive) return false;
                touchDownActive = false;
                removeCallbacks(pressHoldScrubRunnable);
                maxHorizontalDisplacementPx = Math.max(
                        maxHorizontalDisplacementPx, Math.abs(event.getX() - downX));
                boolean holdGlideWasRunning = holdGlideAnimator != null && holdGlideAnimator.isRunning();
                if (holdGlideWasRunning) {
                    holdGlideAnimator.cancel();
                }

                float vx = 0f;
                if (velocityTracker != null) {
                    velocityTracker.addMovement(event);
                    velocityTracker.computeCurrentVelocity(1000);
                    vx = isRtl() ? -velocityTracker.getXVelocity() : velocityTracker.getXVelocity();
                }
                recycleVelocityTracker();

                if (!isScrubbing) {
                    int tappedIndex = tabAtX(event.getX());
                    T tapped = tabs[tappedIndex];
                    if (touchLiftProgress > 0.004f) {
                        animateTouchLiftTo(0f, 180L);
                    }
                    boolean unsettledAtTarget = Math.abs(tappedIndex - lensPosition) > 0.01f
                            || Math.abs(tappedIndex - scrollPosition) > 0.01f;
                    if (tapped != selectedTab || unsettledAtTarget) {
                        boolean tabChanged = tapped != selectedTab;
                        float span = Math.max(1f, Math.abs(tappedIndex - lensPosition));
                        selectedTab = tapped;
                        refreshAccessibilitySelection();
                        if (tabChanged) {
                            triggerTapGlideStretch(span);
                            fireTickHaptic();
                        }
                        onTabTapped.accept(tapped);
                    }
                } else {
                    isScrubbing = false;
                    float cellW = motion.computeCellWidthPx(getWidth(), innerPadPx, cellGapPx);
                    float stepPx = Math.max(1f, cellW + cellGapPx);
                    int releaseTabIndex = tabAtX(event.getX());
                    int targetIndex = motion.resolveReleaseSettleTabIndex(
                            touchStartTabIndex,
                            downTabIndex,
                            releaseTabIndex,
                            lensPosition,
                            draggedHorizontally,
                            holdGlideWasRunning,
                            maxHorizontalDisplacementPx,
                            cellW,
                            vx / stepPx);
                    if (targetIndex != activeHapticDetentIndex) {
                        activeHapticDetentIndex = targetIndex;
                        fireTickHaptic();
                    }
                    T settledTab = tabs[targetIndex];
                    selectedTab = settledTab;
                    refreshAccessibilitySelection();
                    startScrubSettleAnimation(targetIndex, settledTab);
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL -> {
                abortActiveTouchInteraction();
                return true;
            }
            default -> {
                return super.onTouchEvent(event);
            }
        }
    }

    private void notifyBarScrubPosition(float currentLensPos) {
        forwardingBarScrub = true;
        try {
            onBarScrubPositionChanged.onBarScrubPositionChanged(currentLensPos);
        } finally {
            forwardingBarScrub = false;
        }
    }

    private void enterBarScrub(float currentTouchX, boolean animateGlideToFinger) {
        isScrubbing = true;
        ViewParent parent = getParent();
        if (parent != null) {
            parent.requestDisallowInterceptTouchEvent(true);
        }
        animateTouchLiftTo(1f, 145L);
        float targetPos = motion.mapTouchXToLensPosition(
                currentTouchX, getWidth(), innerPadPx, cellGapPx, isRtl());
        int nextDetent = motion.resolveHapticDetentTab(targetPos, activeHapticDetentIndex);
        if (nextDetent != activeHapticDetentIndex) {
            activeHapticDetentIndex = nextDetent;
            fireTickHaptic();
        }
        if (animateGlideToFinger && Math.abs(targetPos - lensPosition) > 0.08f) {
            if (holdGlideAnimator != null) {
                holdGlideAnimator.cancel();
            }
            float startPos = lensPosition;
            holdGlideAnimator = ValueAnimator.ofFloat(0f, 1f);
            holdGlideAnimator.setDuration(140L);
            holdGlideAnimator.setInterpolator(new DecelerateInterpolator(1.6f));
            holdGlideAnimator.addUpdateListener(anim -> {
                if (!isScrubbing) {
                    anim.cancel();
                    return;
                }
                float t = (float) anim.getAnimatedValue();
                lensPosition = startPos + (targetPos - startPos) * t;
                notifyBarScrubPosition(lensPosition);
                syncLensVisuals();
            });
            holdGlideAnimator.start();
        } else {
            lensPosition = targetPos;
            notifyBarScrubPosition(lensPosition);
            syncLensVisuals();
        }
    }

    private void animateTouchLiftTo(float target, long durationMs) {
        if (liftAnimator != null) {
            liftAnimator.cancel();
        }
        float start = touchLiftProgress;
        if (Math.abs(target - start) < 0.004f) {
            touchLiftProgress = target;
            syncLensVisuals();
            return;
        }
        liftAnimator = ValueAnimator.ofFloat(start, target);
        liftAnimator.setDuration(durationMs);
        liftAnimator.setInterpolator(target > start
                ? new OvershootInterpolator(1.12f)
                : new DecelerateInterpolator(1.5f));
        liftAnimator.addUpdateListener(anim -> {
            touchLiftProgress = Math.max(0f, Math.min(1.06f, (float) anim.getAnimatedValue()));
            syncLensVisuals();
        });
        liftAnimator.start();
    }

    private void triggerTapGlideStretch(float tabDistance) {
        if (tapGlideAnimator != null) {
            tapGlideAnimator.cancel();
        }
        float clampedSpan = Math.max(1f, Math.min(2f, tabDistance));
        tapGlideAnimator = ValueAnimator.ofFloat(0f, 1f);
        tapGlideAnimator.setDuration(TAP_GLIDE_DURATION_MS);
        tapGlideAnimator.addUpdateListener(anim -> {
            float t = (float) anim.getAnimatedValue();
            tapGlideStretchFactor = BottomNavMotion.computeTapGlideStretch(t, clampedSpan);
            syncLensVisuals();
        });
        tapGlideAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationCancel(Animator animation) {
                tapGlideStretchFactor = 0f;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                tapGlideStretchFactor = 0f;
                syncLensVisuals();
            }
        });
        tapGlideAnimator.start();
    }

    private void startScrubSettleAnimation(int targetTabIndex, T settledTab) {
        if (liftAnimator != null) {
            liftAnimator.cancel();
        }
        if (scrubSettleAnimator != null) {
            scrubSettleAnimator.cancel();
        }
        float startPos = lensPosition;
        float startLift = effectiveLiftProgress();
        float startStretch = velocityStretchFactor;
        float endPos = Math.max(0, Math.min(tabs.length - 1, targetTabIndex));
        settlingScrubTargetIndex = targetTabIndex;

        scrubSettleAnimator = ValueAnimator.ofFloat(0f, 1f);
        scrubSettleAnimator.setDuration(225L);
        DecelerateInterpolator posEase = new DecelerateInterpolator(1.85f);
        DecelerateInterpolator liftEase = new DecelerateInterpolator(1.45f);
        scrubSettleAnimator.addUpdateListener(anim -> {
            float raw = (float) anim.getAnimatedValue();
            float pT = posEase.getInterpolation(raw);
            float lT = liftEase.getInterpolation(raw);
            lensPosition = startPos + (endPos - startPos) * pT;
            touchLiftProgress = startLift * (1f - lT);
            velocityStretchFactor = startStretch * (1f - pT);
            notifyBarScrubPosition(lensPosition);
            syncLensVisuals();
        });
        scrubSettleAnimator.addListener(new AnimatorListenerAdapter() {
            private boolean canceled;

            @Override
            public void onAnimationCancel(Animator animation) {
                canceled = true;
                settlingScrubTargetIndex = -1;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                settlingScrubTargetIndex = -1;
                if (!canceled) {
                    lensPosition = endPos;
                    scrollPosition = endPos;
                    touchLiftProgress = 0f;
                    velocityStretchFactor = 0f;
                    notifyBarScrubPosition(endPos);
                    onTabScrubSettled.accept(settledTab);
                    syncLensVisuals();
                }
            }
        });
        scrubSettleAnimator.start();
    }

    private void scheduleStretchDecay() {
        if (!stretchDecayPosted && velocityStretchFactor > 0.002f && isAttachedToWindow()) {
            stretchDecayPosted = true;
            postOnAnimation(stretchDecayRunnable);
        }
    }

    private void cancelAnimators() {
        if (liftAnimator != null) {
            liftAnimator.cancel();
            liftAnimator = null;
        }
        if (holdGlideAnimator != null) {
            holdGlideAnimator.cancel();
            holdGlideAnimator = null;
        }
        if (scrubSettleAnimator != null) {
            scrubSettleAnimator.cancel();
            scrubSettleAnimator = null;
        }
        if (tapGlideAnimator != null) {
            tapGlideAnimator.cancel();
            tapGlideAnimator = null;
        }
        tapGlideStretchFactor = 0f;
    }

    private void recycleVelocityTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    private void fireTickHaptic() {
        try {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        } catch (Throwable ignored) {
            // Safe no-op on devices without vibrator service
        }
    }

    protected final boolean isRtl() {
        return getLayoutDirection() == LAYOUT_DIRECTION_RTL;
    }

    private float effectiveLiftProgress() {
        return Math.max(0f, Math.min(1f, touchLiftProgress));
    }

    private float effectiveStretchFactor() {
        if (isScrubbing || (scrubSettleAnimator != null && scrubSettleAnimator.isRunning())) {
            return velocityStretchFactor;
        }
        if (tapGlideAnimator != null && tapGlideAnimator.isRunning()) {
            return Math.max(velocityStretchFactor, tapGlideStretchFactor);
        }
        return Math.max(velocityStretchFactor, BottomNavMotion.computeDeckMotionStretch(scrollPosition));
    }

    protected final void syncLensVisuals() {
        int w = getWidth();
        int h = getHeight();
        float lift = effectiveLiftProgress();
        float stretch = effectiveStretchFactor();
        if (w > 0 && h > 0) {
            motion.computeLensBounds(
                    lensGeometry,
                    w,
                    h,
                    innerPadPx,
                    cellGapPx,
                    cellHeightPx,
                    lensPosition,
                    lift,
                    stretch,
                    isRtl());
        }
        applyLensState(lift);
    }

    private int tabAtX(float x) {
        return motion.resolveTappedIndex(x, getWidth(), innerPadPx, cellGapPx, isRtl());
    }
}
