package com.otrong.carcontrol.phone;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Pure-Java 1:1 finger-tracking horizontal 3-tab swipe deck ({@code 座舱 · 无感 · 穿戴}).
 *
 * <p>Preserves Architecture Redline 1: {@code cockpitScroll} NEVER transitions to {@link View#GONE}
 * or {@link View#INVISIBLE} and always restores {@code translationX = 0f} in ghost keep-alive mode
 * whenever settled on {@code 无感} or {@code 穿戴}, keeping {@code KeepAliveWidgetContainer}
 * permanently laid out at valid screen coordinates.
 *
 * <p>Automatically yields horizontal touches inside {@link PhoneCockpitCard.StageView} (unless
 * {@code StageView} is already at its outer boundary in the swipe direction) and {@link SeekBar}s,
 * while remaining eligible to intercept horizontal swipes starting inside nested vertical scrollers
 * (such as the co-located Runtime Logs box on the {@code 穿戴} tab).
 */
final class MiuixThreeTabDeck extends FrameLayout {
    private static final long SETTLE_DURATION_MS = 235L;

    interface PositionListener {
        void onDeckPositionChanged(float position);
    }

    interface CockpitGhostController {
        void setCockpitGhostKeepAlive(boolean ghost);
    }

    private final ScrollView cockpitScroll;
    private final ScrollView seamlessScroll;
    private final ScrollView wearableScroll;
    private final CockpitGhostController ghostController;
    private final PositionListener positionListener;
    private final Consumer<HomeLayoutMode.Tab> onUserSettledTab;
    private final int touchSlop;
    private final float minFlingVelocityPxPerSec;
    private final int pageGapPx;

    private boolean swipeEnabled = true;
    private float position = 0f;
    private int startTabIndex = 0;
    private float dragStartPosition = 0f;
    private float downX;
    private float downY;
    private boolean draggingHorizontal;
    private boolean verticalOrChildRejected;
    private boolean verticalChildDisallowingParentScroll;
    private VelocityTracker velocityTracker;
    private ValueAnimator settleAnimator;

    MiuixThreeTabDeck(
            Context context,
            ScrollView cockpitScroll,
            ScrollView seamlessScroll,
            ScrollView wearableScroll,
            CockpitGhostController ghostController,
            PositionListener positionListener,
            Consumer<HomeLayoutMode.Tab> onUserSettledTab) {
        super(context);
        this.cockpitScroll = Objects.requireNonNull(cockpitScroll, "cockpitScroll");
        this.seamlessScroll = Objects.requireNonNull(seamlessScroll, "seamlessScroll");
        this.wearableScroll = Objects.requireNonNull(wearableScroll, "wearableScroll");
        this.ghostController = Objects.requireNonNull(ghostController, "ghostController");
        this.positionListener = positionListener == null ? p -> {} : positionListener;
        this.onUserSettledTab = onUserSettledTab == null ? tab -> {} : onUserSettledTab;

        ViewConfiguration vc = ViewConfiguration.get(context);
        this.touchSlop = vc.getScaledTouchSlop();
        this.minFlingVelocityPxPerSec = Math.max(240f, vc.getScaledMinimumFlingVelocity() * 2.2f);
        this.pageGapPx = Math.round(10f * context.getResources().getDisplayMetrics().density);

        addView(cockpitScroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        addView(seamlessScroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        addView(wearableScroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        applyPosition(0f);
    }

    /**
     * Disallows touch interception on ancestor vertical {@link ScrollView}s below this deck while
     * keeping {@link MiuixThreeTabDeck} eligible to intercept horizontal 3-tab swipe gestures.
     */
    static void requestDisallowVerticalAncestorsOnly(View source, boolean disallow) {
        if (source == null) return;
        ViewParent parent = source.getParent();
        if (parent == null) return;
        MiuixThreeTabDeck deck = findAncestorDeck(parent);
        if (deck == null) {
            parent.requestDisallowInterceptTouchEvent(disallow);
            return;
        }
        boolean prev = deck.verticalChildDisallowingParentScroll;
        deck.verticalChildDisallowingParentScroll = true;
        try {
            parent.requestDisallowInterceptTouchEvent(disallow);
        } finally {
            deck.verticalChildDisallowingParentScroll = prev;
        }
    }

    /**
     * Runs a nested vertical scroller {@code super} touch method while preventing internal
     * {@code ScrollView} {@code requestDisallowInterceptTouchEvent(true)} calls from blocking
     * {@link MiuixThreeTabDeck} horizontal tab swipe detection.
     */
    static boolean callWithVerticalAncestorGuard(View source, BooleanSupplier action) {
        ViewParent parent = source == null ? null : source.getParent();
        MiuixThreeTabDeck deck = findAncestorDeck(parent);
        if (deck == null) {
            return action.getAsBoolean();
        }
        boolean prev = deck.verticalChildDisallowingParentScroll;
        deck.verticalChildDisallowingParentScroll = true;
        try {
            return action.getAsBoolean();
        } finally {
            deck.verticalChildDisallowingParentScroll = prev;
        }
    }

    static boolean shouldIgnoreChildDisallowIntercept(
            boolean disallowIntercept, boolean verticalChildScopeActive) {
        return disallowIntercept && verticalChildScopeActive;
    }

    private static MiuixThreeTabDeck findAncestorDeck(ViewParent start) {
        ViewParent cursor = start;
        while (cursor != null) {
            if (cursor instanceof MiuixThreeTabDeck deck) {
                return deck;
            }
            cursor = cursor.getParent();
        }
        return null;
    }

    @Override
    public void requestDisallowInterceptTouchEvent(boolean disallowIntercept) {
        if (shouldIgnoreChildDisallowIntercept(
                disallowIntercept, verticalChildDisallowingParentScroll)) {
            return;
        }
        super.requestDisallowInterceptTouchEvent(disallowIntercept);
    }

    float currentPosition() {
        return position;
    }

    boolean isAnimatingOrDragging() {
        return draggingHorizontal || (settleAnimator != null && settleAnimator.isRunning());
    }

    void setSwipeEnabled(boolean enabled) {
        if (this.swipeEnabled == enabled) return;
        this.swipeEnabled = enabled;
        cancelSettleAnimator();
        draggingHorizontal = false;
        verticalOrChildRejected = false;
        recycleVelocityTracker();
        if (!enabled) {
            this.position = 0f;
            ghostController.setCockpitGhostKeepAlive(false);
            cockpitScroll.setTranslationX(0f);
            seamlessScroll.setVisibility(View.GONE);
            seamlessScroll.setTranslationX(0f);
            wearableScroll.setVisibility(View.GONE);
            wearableScroll.setTranslationX(0f);
        } else {
            applyPosition(this.position);
        }
    }

    /**
     * Synchronizes the 3-tab deck continuously 1:1 with horizontal finger scrubbing on
     * {@link MiuixNavigationBar}, preserving Architecture Redline 1 cockpit ghost keep-alive.
     */
    void syncFromNavigationBarScrub(float navLensPosition) {
        if (!swipeEnabled) return;
        cancelSettleAnimator();
        draggingHorizontal = false;
        applyPosition(HomeLayoutMode.clampDeckPosition(navLensPosition));
    }

    void setTab(HomeLayoutMode.Tab tab, boolean animate) {
        int targetIndex = HomeLayoutMode.tabIndex(tab);
        float targetPos = (float) targetIndex;
        if (!swipeEnabled) {
            cancelSettleAnimator();
            this.position = 0f;
            return;
        }
        if (!animate || getWidth() <= 0 || !isShown()) {
            cancelSettleAnimator();
            applyPosition(targetPos);
            return;
        }
        animateToTab(targetIndex, false);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (swipeEnabled && w > 0) {
            applyPosition(position);
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (!swipeEnabled) return super.onInterceptTouchEvent(ev);
        int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN -> {
                downX = ev.getX();
                downY = ev.getY();
                verticalOrChildRejected = false;
                recycleVelocityTracker();
                velocityTracker = VelocityTracker.obtain();
                velocityTracker.addMovement(ev);

                if (settleAnimator != null && settleAnimator.isRunning()
                        && Math.abs(position - Math.round(position)) > 0.02f) {
                    cancelSettleAnimator();
                    draggingHorizontal = true;
                    dragStartPosition = position;
                    startTabIndex = Math.max(0, Math.min(2, Math.round(position)));
                    requestParentDisallowIntercept();
                    return true;
                }
                draggingHorizontal = false;
                startTabIndex = Math.max(0, Math.min(2, Math.round(position)));
                dragStartPosition = position;
            }
            case MotionEvent.ACTION_MOVE -> {
                if (verticalOrChildRejected) return false;
                if (velocityTracker != null) velocityTracker.addMovement(ev);
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (Math.abs(dy) > touchSlop && Math.abs(dy) > Math.abs(dx)) {
                    verticalOrChildRejected = true;
                    return false;
                }
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                    if (canChildScrollHorizontally(this, false, Math.round(dx),
                            Math.round(ev.getX()), Math.round(ev.getY()))) {
                        verticalOrChildRejected = true;
                        return false;
                    }
                    cancelSettleAnimator();
                    draggingHorizontal = true;
                    downX = ev.getX();
                    dragStartPosition = position;
                    requestParentDisallowIntercept();
                    return true;
                }
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                draggingHorizontal = false;
                verticalOrChildRejected = false;
                recycleVelocityTracker();
            }
            default -> {}
        }
        return draggingHorizontal;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!swipeEnabled) return super.onTouchEvent(ev);
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain();
        }
        velocityTracker.addMovement(ev);
        int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN -> {
                cancelSettleAnimator();
                downX = ev.getX();
                downY = ev.getY();
                startTabIndex = Math.max(0, Math.min(2, Math.round(position)));
                dragStartPosition = position;
                return true;
            }
            case MotionEvent.ACTION_MOVE -> {
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (!draggingHorizontal) {
                    if (Math.abs(dy) > touchSlop && Math.abs(dy) > Math.abs(dx)) {
                        return false;
                    }
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                        if (canChildScrollHorizontally(this, false, Math.round(dx),
                                Math.round(ev.getX()), Math.round(ev.getY()))) {
                            return false;
                        }
                        draggingHorizontal = true;
                        downX = ev.getX();
                        dragStartPosition = position;
                        requestParentDisallowIntercept();
                    } else {
                        return true;
                    }
                }
                int width = Math.max(1, getWidth());
                float raw = dragStartPosition - ((ev.getX() - downX) / (float) width);
                applyPosition(HomeLayoutMode.clampDeckPosition(raw));
                return true;
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                float vx = 0f;
                if (action == MotionEvent.ACTION_UP && velocityTracker != null) {
                    velocityTracker.computeCurrentVelocity(1000);
                    vx = velocityTracker.getXVelocity();
                }
                boolean wasDragging = draggingHorizontal;
                draggingHorizontal = false;
                verticalOrChildRejected = false;
                recycleVelocityTracker();
                if (wasDragging || Math.abs(position - Math.round(position)) > 0.002f) {
                    int settleIndex = action == MotionEvent.ACTION_CANCEL
                            ? Math.max(0, Math.min(2, Math.round(position)))
                            : HomeLayoutMode.resolveSettleTabIndex(
                                    startTabIndex, position, vx, minFlingVelocityPxPerSec);
                    animateToTab(settleIndex, true);
                    return true;
                }
            }
            default -> {}
        }
        return super.onTouchEvent(ev);
    }

    private boolean canChildScrollHorizontally(View v, boolean checkV, int dx, int x, int y) {
        if (v.getVisibility() != View.VISIBLE || v.getAlpha() <= 0.01f) {
            return false;
        }
        if (v instanceof ViewGroup group) {
            int scrollX = v.getScrollX();
            int scrollY = v.getScrollY();
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View child = group.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE || child.getAlpha() <= 0.01f) continue;
                int childLeft = child.getLeft() + Math.round(child.getTranslationX());
                int childTop = child.getTop() + Math.round(child.getTranslationY());
                int childRight = childLeft + child.getWidth();
                int childBottom = childTop + child.getHeight();
                int localX = x + scrollX;
                int localY = y + scrollY;
                if (localX >= childLeft && localX < childRight
                        && localY >= childTop && localY < childBottom) {
                    if (canChildScrollHorizontally(
                            child, true, dx, localX - childLeft, localY - childTop)) {
                        return true;
                    }
                }
            }
        }
        if (!checkV) return false;
        if (v instanceof SeekBar && v.isEnabled()) return true;
        return v.canScrollHorizontally(-dx);
    }

    private void animateToTab(int targetIndex, boolean notifyUserSelected) {
        cancelSettleAnimator();
        int clampedTarget = Math.max(0, Math.min(2, targetIndex));
        float targetPos = (float) clampedTarget;
        HomeLayoutMode.Tab settledTab = HomeLayoutMode.tabAt(clampedTarget);

        if (notifyUserSelected) {
            onUserSettledTab.accept(settledTab);
        }

        float startPos = this.position;
        if (Math.abs(startPos - targetPos) <= 0.002f) {
            applyPosition(targetPos);
            return;
        }
        ValueAnimator animator = ValueAnimator.ofFloat(startPos, targetPos);
        animator.setDuration(SETTLE_DURATION_MS);
        animator.setInterpolator(new DecelerateInterpolator(1.75f));
        animator.addUpdateListener(anim -> applyPosition((Float) anim.getAnimatedValue()));
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (settleAnimator == animator) {
                    settleAnimator = null;
                    applyPosition(targetPos);
                }
            }
        });
        settleAnimator = animator;
        animator.start();
    }

    private void applyPosition(float nextPosition) {
        this.position = nextPosition;
        if (!swipeEnabled) return;

        int width = getWidth();
        int span = width > 0 ? (width + pageGapPx) : 0;

        // Tab 0 (座舱): Redline 1 — ALWAYS View.VISIBLE; restored to translationX = 0f in ghost state when >= 1f.
        if (nextPosition < 0.999f) {
            ghostController.setCockpitGhostKeepAlive(false);
            float tx = Math.abs(nextPosition) <= 0.001f ? 0f : (-nextPosition * span);
            cockpitScroll.setTranslationX(tx);
        } else {
            cockpitScroll.setTranslationX(0f);
            ghostController.setCockpitGhostKeepAlive(true);
        }

        // Tab 1 (无感)
        if (nextPosition > 0.001f && nextPosition < 1.999f) {
            if (seamlessScroll.getVisibility() != View.VISIBLE) {
                seamlessScroll.setVisibility(View.VISIBLE);
            }
            float tx = Math.abs(nextPosition - 1f) <= 0.001f ? 0f : ((1f - nextPosition) * span);
            seamlessScroll.setTranslationX(tx);
        } else {
            if (seamlessScroll.getVisibility() != View.GONE) {
                seamlessScroll.setVisibility(View.GONE);
            }
            seamlessScroll.setTranslationX(0f);
        }

        // Tab 2 (穿戴)
        if (nextPosition > 1.001f) {
            if (wearableScroll.getVisibility() != View.VISIBLE) {
                wearableScroll.setVisibility(View.VISIBLE);
            }
            float tx = Math.abs(nextPosition - 2f) <= 0.001f ? 0f : ((2f - nextPosition) * span);
            wearableScroll.setTranslationX(tx);
        } else {
            if (wearableScroll.getVisibility() != View.GONE) {
                wearableScroll.setVisibility(View.GONE);
            }
            wearableScroll.setTranslationX(0f);
        }

        positionListener.onDeckPositionChanged(nextPosition);
    }

    private void cancelSettleAnimator() {
        if (settleAnimator != null) {
            settleAnimator.cancel();
            settleAnimator = null;
        }
    }

    private void requestParentDisallowIntercept() {
        ViewParent parent = getParent();
        if (parent != null) {
            parent.requestDisallowInterceptTouchEvent(true);
        }
    }

    private void recycleVelocityTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }
}
