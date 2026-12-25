package com.otrong.carcontrol.installer;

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
import java.util.function.Consumer;

/**
 * Pure-Java 1:1 finger-tracking horizontal 2-tab swipe deck ({@code 手机 · 穿戴}) for
 * {@code 车控安装助手}, aligned with {@code MiuixThreeTabDeck} in {@code 口袋车控}.
 *
 * <p>Intercepts horizontal swipes smoothly across both workspace pages while automatically yielding
 * horizontal touches inside nested horizontally scrollable controls (such as the 4-quadrant
 * wearable catalog filter capsule bar) whenever they can still scroll in the swipe direction.
 */
final class InstallerTwoTabDeck extends FrameLayout {
    static final int TAB_COUNT = 2;
    private static final long SETTLE_DURATION_MS = 235L;

    interface PositionListener {
        void onDeckPositionChanged(float position);
    }

    private final ScrollView phoneScroll;
    private final ScrollView wearScroll;
    private final PositionListener positionListener;
    private final Consumer<InstallerActivity.WorkspaceTab> onUserSettledTab;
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
    private VelocityTracker velocityTracker;
    private ValueAnimator settleAnimator;

    InstallerTwoTabDeck(
            Context context,
            ScrollView phoneScroll,
            ScrollView wearScroll,
            PositionListener positionListener,
            Consumer<InstallerActivity.WorkspaceTab> onUserSettledTab) {
        super(context);
        this.phoneScroll = Objects.requireNonNull(phoneScroll, "phoneScroll");
        this.wearScroll = Objects.requireNonNull(wearScroll, "wearScroll");
        this.positionListener = positionListener == null ? p -> {} : positionListener;
        this.onUserSettledTab = onUserSettledTab == null ? tab -> {} : onUserSettledTab;

        ViewConfiguration vc = ViewConfiguration.get(context);
        this.touchSlop = vc.getScaledTouchSlop();
        this.minFlingVelocityPxPerSec = Math.max(240f, vc.getScaledMinimumFlingVelocity() * 2.2f);
        this.pageGapPx = Math.round(10f * context.getResources().getDisplayMetrics().density);

        addView(phoneScroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        addView(wearScroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        applyPosition(0f);
    }

    static int tabIndex(InstallerActivity.WorkspaceTab tab) {
        return tab == InstallerActivity.WorkspaceTab.WEARABLE ? 1 : 0;
    }

    static InstallerActivity.WorkspaceTab tabAt(int index) {
        return index >= 1
                ? InstallerActivity.WorkspaceTab.WEARABLE
                : InstallerActivity.WorkspaceTab.PHONE;
    }

    static float clampDeckPosition(float rawPosition) {
        if (Float.isNaN(rawPosition)) return 0f;
        return Math.max(0f, Math.min(TAB_COUNT - 1f, rawPosition));
    }

    static int resolveSettleTabIndex(
            int startTabIndex,
            float currentPosition,
            float velocityXPxPerSec,
            float minFlingVelocityPxPerSec) {
        int clampedStart = Math.max(0, Math.min(TAB_COUNT - 1, startTabIndex));
        float pos = clampDeckPosition(currentPosition);
        float safeFling = Math.max(120f, minFlingVelocityPxPerSec);

        if (Math.abs(velocityXPxPerSec) >= safeFling) {
            if (velocityXPxPerSec < 0f && pos > clampedStart + 0.05f) {
                return Math.min(TAB_COUNT - 1, clampedStart + 1);
            }
            if (velocityXPxPerSec > 0f && pos < clampedStart - 0.05f) {
                return Math.max(0, clampedStart - 1);
            }
        }
        float delta = pos - clampedStart;
        if (delta >= 0.36f) {
            return Math.min(TAB_COUNT - 1, clampedStart + 1);
        }
        if (delta <= -0.36f) {
            return Math.max(0, clampedStart - 1);
        }
        return Math.max(0, Math.min(TAB_COUNT - 1, Math.round(pos)));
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
        if (!enabled) {
            cancelSettleAnimator();
            draggingHorizontal = false;
            verticalOrChildRejected = false;
            recycleVelocityTracker();
            applyPosition(Math.round(clampDeckPosition(this.position)));
        }
    }

    /**
     * Synchronizes the 2-tab deck continuously 1:1 with horizontal finger scrubbing on
     * {@link InstallerBottomNavBar}.
     */
    void syncFromNavigationBarScrub(float navLensPosition) {
        cancelSettleAnimator();
        draggingHorizontal = false;
        applyPosition(clampDeckPosition(navLensPosition));
    }

    void setTab(InstallerActivity.WorkspaceTab tab, boolean animate) {
        int targetIndex = tabIndex(tab);
        float targetPos = (float) targetIndex;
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
        if (w > 0) {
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
                    startTabIndex = Math.max(0, Math.min(TAB_COUNT - 1, Math.round(position)));
                    requestParentDisallowIntercept();
                    return true;
                }
                draggingHorizontal = false;
                startTabIndex = Math.max(0, Math.min(TAB_COUNT - 1, Math.round(position)));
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
                startTabIndex = Math.max(0, Math.min(TAB_COUNT - 1, Math.round(position)));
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
                float signedDelta = isRtl() ? (ev.getX() - downX) : -(ev.getX() - downX);
                float raw = dragStartPosition + (signedDelta / (float) width);
                applyPosition(clampDeckPosition(raw));
                return true;
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                float vx = 0f;
                if (action == MotionEvent.ACTION_UP && velocityTracker != null) {
                    velocityTracker.computeCurrentVelocity(1000);
                    vx = isRtl() ? -velocityTracker.getXVelocity() : velocityTracker.getXVelocity();
                }
                boolean wasDragging = draggingHorizontal;
                draggingHorizontal = false;
                verticalOrChildRejected = false;
                recycleVelocityTracker();
                if (wasDragging || Math.abs(position - Math.round(position)) > 0.002f) {
                    int settleIndex = action == MotionEvent.ACTION_CANCEL
                            ? Math.max(0, Math.min(TAB_COUNT - 1, Math.round(position)))
                            : resolveSettleTabIndex(
                                    startTabIndex, position, vx, minFlingVelocityPxPerSec);
                    animateToTab(settleIndex, true);
                    return true;
                }
            }
            default -> {}
        }
        return super.onTouchEvent(ev);
    }

    private boolean isRtl() {
        return getLayoutDirection() == LAYOUT_DIRECTION_RTL;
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
        int clampedTarget = Math.max(0, Math.min(TAB_COUNT - 1, targetIndex));
        float targetPos = (float) clampedTarget;
        InstallerActivity.WorkspaceTab settledTab = tabAt(clampedTarget);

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
        float clamped = clampDeckPosition(nextPosition);
        this.position = clamped;

        int width = getWidth();
        int span = width > 0 ? (width + pageGapPx) : 0;
        float dir = isRtl() ? -1f : 1f;

        // Tab 0 (手机)
        if (clamped < 0.999f) {
            if (phoneScroll.getVisibility() != View.VISIBLE) {
                phoneScroll.setVisibility(View.VISIBLE);
            }
            float tx = clamped <= 0.001f ? 0f : (-clamped * span * dir);
            phoneScroll.setTranslationX(tx);
        } else {
            if (phoneScroll.getVisibility() != View.GONE) {
                phoneScroll.setVisibility(View.GONE);
            }
            phoneScroll.setTranslationX(0f);
        }

        // Tab 1 (穿戴)
        if (clamped > 0.001f) {
            if (wearScroll.getVisibility() != View.VISIBLE) {
                wearScroll.setVisibility(View.VISIBLE);
            }
            float tx = Math.abs(1f - clamped) <= 0.001f ? 0f : ((1f - clamped) * span * dir);
            wearScroll.setTranslationX(tx);
        } else {
            if (wearScroll.getVisibility() != View.GONE) {
                wearScroll.setVisibility(View.GONE);
            }
            wearScroll.setTranslationX(0f);
        }

        positionListener.onDeckPositionChanged(clamped);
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
