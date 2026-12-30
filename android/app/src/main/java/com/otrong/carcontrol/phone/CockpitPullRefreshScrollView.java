package com.otrong.carcontrol.phone;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.ScrollView;

import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.BackdropBlurView;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Primary {@code 座舱} (Cockpit) vertical {@link ScrollView} combining Architecture Redline 1
 * {@code ghostKeepAlive} protection (never {@code GONE}/{@code INVISIBLE} when another tab is active)
 * with HyperOS / MIUIX damped pull-to-refresh interaction.
 */
final class CockpitPullRefreshScrollView extends ScrollView {
    private static final long SETTLE_TO_HOLD_DURATION_MS = 210L;
    private static final long COLLAPSE_DURATION_MS = 240L;
    private static final long SPIN_PERIOD_MS = 820L;

    private final float density;
    private final int touchSlop;
    private final float triggerOffsetPx;
    private final float holdOffsetPx;
    private final float maxPullOffsetPx;

    private final Supplier<CockpitPullRefreshPolicy.Availability> availabilitySupplier;
    private final BooleanSupplier isLiveRefreshSpinningSupplier;
    private final Runnable onTriggerLiveRefresh;
    private final Runnable onTriggerDemoRefresh;
    private final Runnable onVisualOffsetChanged;
    private Runnable onPullTakeoverExistingRefresh = () -> {};

    private final Paint pillFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pillRect = new RectF();
    private final RectF shadowRect = new RectF();
    private final RectF glyphArcRect = new RectF();
    private final Path glyphPath = new Path();

    private ThemeStyles.Palette activePalette;
    private View contentView;
    private boolean ghostKeepAlive;

    private int activePointerId = MotionEvent.INVALID_POINTER_ID;
    private float initialDownX;
    private float initialDownY;
    private int initialScrollYAtDown;
    private float pullTouchAnchorY;
    private boolean isPullDragging;
    private boolean horizontalOrChildRejected;

    private CockpitPullRefreshPolicy.Availability activeAvailability =
            CockpitPullRefreshPolicy.Availability.READY_LIVE_WIDGET;
    private CockpitPullRefreshPolicy.Phase phase = CockpitPullRefreshPolicy.Phase.IDLE;
    private boolean activeCycleIsDemo;
    private float visualOffsetPx = 0f;
    private float spinDegrees = 0f;

    private ValueAnimator offsetAnimator;
    private ValueAnimator spinAnimator;
    private final Runnable delayedCollapseTask = this::collapseAfterResultHold;

    CockpitPullRefreshScrollView(
            Context context,
            PhoneUiKit ui,
            Supplier<CockpitPullRefreshPolicy.Availability> availabilitySupplier,
            BooleanSupplier isLiveRefreshSpinningSupplier,
            Runnable onTriggerLiveRefresh,
            Runnable onTriggerDemoRefresh,
            Runnable onVisualOffsetChanged) {
        super(context);
        this.availabilitySupplier = Objects.requireNonNull(availabilitySupplier, "availabilitySupplier");
        this.isLiveRefreshSpinningSupplier = isLiveRefreshSpinningSupplier == null
                ? () -> false
                : isLiveRefreshSpinningSupplier;
        this.onTriggerLiveRefresh = onTriggerLiveRefresh == null ? () -> {} : onTriggerLiveRefresh;
        this.onTriggerDemoRefresh = onTriggerDemoRefresh == null ? () -> {} : onTriggerDemoRefresh;
        this.onVisualOffsetChanged = onVisualOffsetChanged == null ? () -> {} : onVisualOffsetChanged;

        this.density = context.getResources().getDisplayMetrics().density;
        float scaledDensity = context.getResources().getDisplayMetrics().scaledDensity;
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        this.triggerOffsetPx = CockpitPullRefreshPolicy.TRIGGER_OFFSET_DP * density;
        this.holdOffsetPx = CockpitPullRefreshPolicy.REFRESH_HOLD_OFFSET_DP * density;
        this.maxPullOffsetPx = CockpitPullRefreshPolicy.MAX_PULL_OFFSET_DP * density;

        pillFillPaint.setStyle(Paint.Style.FILL);
        pillShadowPaint.setStyle(Paint.Style.FILL);
        pillStrokePaint.setStyle(Paint.Style.STROKE);
        pillStrokePaint.setStrokeWidth(Math.max(1f, 1f * density));

        glyphPaint.setStyle(Paint.Style.STROKE);
        glyphPaint.setStrokeCap(Paint.Cap.ROUND);
        glyphPaint.setStrokeJoin(Paint.Join.ROUND);

        textPaint.setTextSize(12f * scaledDensity);
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));

        setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        if (ui != null) {
            ui.themeStyles().bind(this, (view, palette) -> {
                this.activePalette = palette;
                if (visualOffsetPx > 0.5f) {
                    invalidate();
                }
            });
        }
    }

    void bindContentView(View content) {
        this.contentView = content;
    }

    void setOnPullTakeoverExistingRefresh(Runnable listener) {
        this.onPullTakeoverExistingRefresh = listener == null ? () -> {} : listener;
    }

    boolean isPullRefreshCycleActive() {
        return !ghostKeepAlive
                && visualOffsetPx > 0.5f
                && (isPullDragging
                        || phase == CockpitPullRefreshPolicy.Phase.ARMED
                        || phase == CockpitPullRefreshPolicy.Phase.REFRESHING);
    }

    void setGhostKeepAlive(boolean ghost) {
        if (this.ghostKeepAlive == ghost) return;
        this.ghostKeepAlive = ghost;
        if (ghost) {
            resetPullStateImmediate();
        }
        setAlpha(ghost ? 0f : 1f);
        setImportantForAccessibility(ghost
                ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        setDescendantFocusability(ghost
                ? ViewGroup.FOCUS_BLOCK_DESCENDANTS
                : ViewGroup.FOCUS_AFTER_DESCENDANTS);
        if (ghost) {
            clearFocus();
        }
    }

    boolean isGhostKeepAlive() {
        return ghostKeepAlive;
    }

    /**
     * Synchronizes pull-to-refresh hover/result visuals with {@link PhoneCockpitCard.RefreshState}.
     */
    void onCockpitRefreshStateChanged(PhoneCockpitCard.RefreshState state) {
        if (ghostKeepAlive) return;
        if (state == PhoneCockpitCard.RefreshState.REFRESHING) {
            if (visualOffsetPx > 0.5f && !isPullDragging) {
                activeCycleIsDemo = false;
                phase = CockpitPullRefreshPolicy.Phase.REFRESHING;
                syncSpinAnimator();
                invalidate();
            }
            return;
        }
        if (visualOffsetPx <= 0.5f && phase == CockpitPullRefreshPolicy.Phase.IDLE) {
            stopSpinAnimator();
            return;
        }
        if (activeCycleIsDemo) {
            return;
        }
        removeCallbacks(delayedCollapseTask);
        CockpitPullRefreshPolicy.Phase mapped = CockpitPullRefreshPolicy.mapTerminalRefreshState(state);
        if (mapped == CockpitPullRefreshPolicy.Phase.SETTLING_UPDATED
                || mapped == CockpitPullRefreshPolicy.Phase.SETTLING_SAME_TIME_PENDING
                || mapped == CockpitPullRefreshPolicy.Phase.SETTLING_NO_REPLY
                || mapped == CockpitPullRefreshPolicy.Phase.SETTLING_PENDING_CONFIRM
                || mapped == CockpitPullRefreshPolicy.Phase.SETTLING_UNCHANGED) {
            phase = mapped;
            syncSpinAnimator();
            invalidate();
            if (!isPullDragging) {
                if (visualOffsetPx > holdOffsetPx + 1f) {
                    animateOffsetTo(holdOffsetPx, SETTLE_TO_HOLD_DURATION_MS, null);
                }
                postDelayed(delayedCollapseTask, CockpitPullRefreshPolicy.RESULT_HOLD_MS);
            }
        } else if (!isPullDragging && phase == CockpitPullRefreshPolicy.Phase.REFRESHING) {
            collapseToZero();
        }
    }

    void resetPullStateImmediate() {
        removeCallbacks(delayedCollapseTask);
        cancelOffsetAnimator();
        stopSpinAnimator();
        isPullDragging = false;
        horizontalOrChildRejected = false;
        activePointerId = MotionEvent.INVALID_POINTER_ID;
        activeCycleIsDemo = false;
        phase = CockpitPullRefreshPolicy.Phase.IDLE;
        applyVisualOffset(0f);
    }

    @Override
    protected void onDetachedFromWindow() {
        resetPullStateImmediate();
        super.onDetachedFromWindow();
    }

    @Override
    public void draw(Canvas canvas) {
        if (ghostKeepAlive && BackdropBlurView.isCapturingBackdrop()) {
            return;
        }
        super.draw(canvas);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        return !ghostKeepAlive && super.dispatchTouchEvent(ev);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (ghostKeepAlive) return true;
        int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                activePointerId = ev.getPointerId(0);
                initialDownX = ev.getX(0);
                initialDownY = ev.getY(0);
                initialScrollYAtDown = getScrollY();
                isPullDragging = false;
                horizontalOrChildRejected = false;
                activeAvailability = safeResolveAvailability();
                break;
            }
            case MotionEvent.ACTION_POINTER_DOWN: {
                int idx = ev.getActionIndex();
                activePointerId = ev.getPointerId(idx);
                initialDownX = ev.getX(idx);
                initialDownY = ev.getY(idx);
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                if (isPullDragging) return true;
                if (horizontalOrChildRejected) break;
                int idx = findActivePointerIndex(ev);
                if (idx < 0) break;
                float x = ev.getX(idx);
                float y = ev.getY(idx);
                float dx = x - initialDownX;
                float dy = y - initialDownY;
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy)) {
                    horizontalOrChildRejected = true;
                    break;
                }
                boolean childCanScrollUp = canNestedChildScrollUpAt(x, y);
                if (CockpitPullRefreshPolicy.shouldStartPullGesture(
                        ghostKeepAlive,
                        initialScrollYAtDown,
                        getScrollY(),
                        childCanScrollUp,
                        dx,
                        dy,
                        touchSlop)) {
                    beginPullDrag(y);
                    updatePullDrag(y);
                    return true;
                }
                break;
            }
            case MotionEvent.ACTION_POINTER_UP: {
                onSecondaryPointerUp(ev);
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                activePointerId = MotionEvent.INVALID_POINTER_ID;
                horizontalOrChildRejected = false;
                break;
            }
            default:
                break;
        }
        return MiuixThreeTabDeck.callWithVerticalAncestorGuard(
                this, () -> super.onInterceptTouchEvent(ev));
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (ghostKeepAlive) return false;
        int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
                    activePointerId = ev.getPointerId(0);
                    initialDownX = ev.getX(0);
                    initialDownY = ev.getY(0);
                    initialScrollYAtDown = getScrollY();
                    horizontalOrChildRejected = false;
                    activeAvailability = safeResolveAvailability();
                }
                break;
            }
            case MotionEvent.ACTION_POINTER_DOWN: {
                int idx = ev.getActionIndex();
                activePointerId = ev.getPointerId(idx);
                float x = ev.getX(idx);
                float y = ev.getY(idx);
                initialDownX = x;
                initialDownY = y;
                if (isPullDragging) {
                    float eqRaw = CockpitPullRefreshPolicy.computeEquivalentRawDragDyPx(
                            visualOffsetPx, maxPullOffsetPx, activeAvailability);
                    pullTouchAnchorY = y - eqRaw;
                }
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                int idx = findActivePointerIndex(ev);
                if (idx < 0) break;
                float x = ev.getX(idx);
                float y = ev.getY(idx);
                if (!isPullDragging && !horizontalOrChildRejected) {
                    float dx = x - initialDownX;
                    float dy = y - initialDownY;
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy)) {
                        horizontalOrChildRejected = true;
                    } else if (CockpitPullRefreshPolicy.shouldStartPullGesture(
                            ghostKeepAlive,
                            initialScrollYAtDown,
                            getScrollY(),
                            canNestedChildScrollUpAt(x, y),
                            dx,
                            dy,
                            touchSlop)) {
                        beginPullDrag(y);
                    }
                }
                if (isPullDragging) {
                    updatePullDrag(y);
                    return true;
                }
                break;
            }
            case MotionEvent.ACTION_POINTER_UP: {
                onSecondaryPointerUp(ev);
                if (isPullDragging) return true;
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                boolean wasPulling = isPullDragging;
                isPullDragging = false;
                horizontalOrChildRejected = false;
                activePointerId = MotionEvent.INVALID_POINTER_ID;
                if (wasPulling) {
                    finishPullDrag(action == MotionEvent.ACTION_CANCEL);
                    return true;
                }
                break;
            }
            default:
                break;
        }
        return MiuixThreeTabDeck.callWithVerticalAncestorGuard(
                this, () -> super.onTouchEvent(ev));
    }

    private void beginPullDrag(float currentTouchY) {
        removeCallbacks(delayedCollapseTask);
        cancelOffsetAnimator();
        activeAvailability = safeResolveAvailability();
        isPullDragging = true;
        if (visualOffsetPx > 0.5f) {
            float eqRaw = CockpitPullRefreshPolicy.computeEquivalentRawDragDyPx(
                    visualOffsetPx, maxPullOffsetPx, activeAvailability);
            pullTouchAnchorY = currentTouchY - eqRaw;
        } else {
            pullTouchAnchorY = currentTouchY;
        }
        ViewParent parent = getParent();
        if (parent != null) {
            parent.requestDisallowInterceptTouchEvent(true);
        }
    }

    private void updatePullDrag(float currentTouchY) {
        float rawDy = Math.max(0f, currentTouchY - pullTouchAnchorY);
        float damped = CockpitPullRefreshPolicy.computeDampedPullOffsetPx(
                rawDy, maxPullOffsetPx, activeAvailability);
        CockpitPullRefreshPolicy.Phase prevPhase = this.phase;
        CockpitPullRefreshPolicy.Phase nextPhase = CockpitPullRefreshPolicy.resolveDragPhase(
                activeAvailability, damped, triggerOffsetPx);
        if (CockpitPullRefreshPolicy.didCrossArmThreshold(prevPhase, nextPhase)) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
        this.phase = nextPhase;
        if (activeAvailability == CockpitPullRefreshPolicy.Availability.ALREADY_REFRESHING
                && damped >= triggerOffsetPx * 0.35f) {
            onPullTakeoverExistingRefresh.run();
        }
        this.activeCycleIsDemo = activeAvailability == CockpitPullRefreshPolicy.Availability.READY_DEMO_COCKPIT;
        syncSpinAnimator();
        applyVisualOffset(damped);
    }

    private void finishPullDrag(boolean cancelled) {
        CockpitPullRefreshPolicy.Availability latestAvailability = safeResolveAvailability();
        CockpitPullRefreshPolicy.ReleaseAction action = CockpitPullRefreshPolicy.resolveReleaseAction(
                latestAvailability, visualOffsetPx, triggerOffsetPx, cancelled);
        switch (action) {
            case TRIGGER_LIVE_REFRESH: {
                activeCycleIsDemo = false;
                phase = CockpitPullRefreshPolicy.Phase.REFRESHING;
                syncSpinAnimator();
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                animateOffsetTo(holdOffsetPx, SETTLE_TO_HOLD_DURATION_MS, null);
                onTriggerLiveRefresh.run();
                if (!isLiveRefreshSpinningSupplier.getAsBoolean()
                        && phase == CockpitPullRefreshPolicy.Phase.REFRESHING) {
                    collapseToZero();
                }
                break;
            }
            case TRIGGER_DEMO_REFRESH: {
                activeCycleIsDemo = true;
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                onTriggerDemoRefresh.run();
                phase = CockpitPullRefreshPolicy.Phase.SETTLING_UPDATED;
                syncSpinAnimator();
                animateOffsetTo(holdOffsetPx, SETTLE_TO_HOLD_DURATION_MS, () -> {
                    removeCallbacks(delayedCollapseTask);
                    postDelayed(delayedCollapseTask, CockpitPullRefreshPolicy.RESULT_HOLD_MS);
                });
                break;
            }
            case HOLD_EXISTING_REFRESH: {
                activeCycleIsDemo = false;
                phase = CockpitPullRefreshPolicy.Phase.REFRESHING;
                onPullTakeoverExistingRefresh.run();
                syncSpinAnimator();
                animateOffsetTo(holdOffsetPx, SETTLE_TO_HOLD_DURATION_MS, null);
                break;
            }
            case COLLAPSE_TO_ZERO:
            default: {
                collapseToZero();
                break;
            }
        }
    }

    private void collapseAfterResultHold() {
        if (!isPullDragging) {
            collapseToZero();
        }
    }

    private void collapseToZero() {
        removeCallbacks(delayedCollapseTask);
        phase = CockpitPullRefreshPolicy.Phase.COLLAPSING;
        stopSpinAnimator();
        animateOffsetTo(0f, COLLAPSE_DURATION_MS, () -> {
            if (!isPullDragging && visualOffsetPx <= 0.5f) {
                activeCycleIsDemo = false;
                phase = CockpitPullRefreshPolicy.Phase.IDLE;
                applyVisualOffset(0f);
            }
        });
    }

    private void animateOffsetTo(float targetPx, long durationMs, Runnable onEnd) {
        cancelOffsetAnimator();
        float startPx = this.visualOffsetPx;
        if (Math.abs(startPx - targetPx) <= 0.5f) {
            applyVisualOffset(targetPx);
            if (onEnd != null) onEnd.run();
            return;
        }
        ValueAnimator animator = ValueAnimator.ofFloat(startPx, targetPx);
        animator.setDuration(durationMs);
        animator.setInterpolator(new DecelerateInterpolator(1.75f));
        animator.addUpdateListener(anim -> applyVisualOffset((Float) anim.getAnimatedValue()));
        animator.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (offsetAnimator == animator) {
                    offsetAnimator = null;
                }
                if (!cancelled) {
                    applyVisualOffset(targetPx);
                    if (onEnd != null) onEnd.run();
                }
            }
        });
        offsetAnimator = animator;
        animator.start();
    }

    private void cancelOffsetAnimator() {
        if (offsetAnimator != null) {
            offsetAnimator.cancel();
            offsetAnimator = null;
        }
    }

    private void syncSpinAnimator() {
        boolean shouldSpin = phase == CockpitPullRefreshPolicy.Phase.REFRESHING;
        if (shouldSpin) {
            if (spinAnimator != null && spinAnimator.isRunning()) return;
            spinAnimator = ValueAnimator.ofFloat(0f, 360f);
            spinAnimator.setDuration(SPIN_PERIOD_MS);
            spinAnimator.setRepeatCount(ValueAnimator.INFINITE);
            spinAnimator.setInterpolator(new LinearInterpolator());
            spinAnimator.addUpdateListener(anim -> {
                spinDegrees = (Float) anim.getAnimatedValue();
                if (visualOffsetPx > 0.5f) {
                    invalidate();
                }
            });
            spinAnimator.start();
        } else {
            stopSpinAnimator();
        }
    }

    private void stopSpinAnimator() {
        if (spinAnimator != null) {
            spinAnimator.cancel();
            spinAnimator = null;
        }
        spinDegrees = 0f;
    }

    private void applyVisualOffset(float nextOffsetPx) {
        float clamped = Math.max(0f, nextOffsetPx);
        boolean changed = Math.abs(this.visualOffsetPx - clamped) > 0.05f;
        this.visualOffsetPx = clamped;
        View target = contentView != null ? contentView : (getChildCount() > 0 ? getChildAt(0) : null);
        if (target != null && Math.abs(target.getTranslationY() - clamped) > 0.05f) {
            target.setTranslationY(clamped);
        }
        if (changed) {
            onVisualOffsetChanged.run();
            invalidate();
        }
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (ghostKeepAlive || visualOffsetPx <= 0.5f) {
            return;
        }
        drawPullIndicatorCapsule(canvas);
    }

    private void drawPullIndicatorCapsule(Canvas canvas) {
        int viewWidth = getWidth();
        if (viewWidth <= 0) return;

        float scrollFade = 1f;
        int sy = getScrollY();
        if (sy > 0) {
            scrollFade = Math.max(0f, Math.min(1f, 1f - (sy / Math.max(1f, holdOffsetPx * 0.9f))));
            if (scrollFade <= 0.01f) return;
        }

        float reveal = Math.max(0f, Math.min(1f, visualOffsetPx / Math.max(1f, holdOffsetPx * 0.82f))) * scrollFade;
        if (reveal <= 0.01f) return;

        float progress = CockpitPullRefreshPolicy.computePullProgress(visualOffsetPx, triggerOffsetPx);
        CockpitPullRefreshPolicy.IndicatorSpec spec = CockpitPullRefreshPolicy.formatIndicatorSpec(
                phase, activeAvailability, progress, activeCycleIsDemo);

        boolean day = MiuixUiPrimitives.isDayPalette(activePalette);
        boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();

        int bg;
        int stroke;
        int fg;
        if (spec.successHighlight()) {
            fg = day ? 0xFF0F7B58 : 0xFF6FE7B8;
            bg = day ? 0xEBECFBF5 : 0xE614332A;
            stroke = day ? 0x5915996E : 0x665CE0B2;
        } else if (spec.accentHighlight()) {
            fg = PhoneUiKit.foreground(PhoneUiKit.MINT, activePalette);
            bg = day ? 0xF0EEF5FF : 0xEB15243D;
            stroke = (fg & 0x00FFFFFF) | (day ? 0x48000000 : 0x58000000);
        } else {
            ThemeStyles.Palette resolved = MiuixUiPrimitives.paletteFor(activePalette);
            fg = resolved.ink();
            bg = MiuixUiPrimitives.glassCardFill(day, false, glass);
            if (((bg >>> 24) & 0xFF) < 0xD8) {
                bg = (bg & 0x00FFFFFF) | (day ? 0xEA000000 : 0xE0000000);
            }
            stroke = day ? 0x7AFFFFFF : 0x26FFFFFF;
        }

        float pillH = 33f * density;
        float padH = 13f * density;
        float glyphSize = 14f * density;
        float gap = 6.5f * density;
        float textWidth = textPaint.measureText(spec.label());
        float pillW = Math.min(viewWidth - 32f * density, padH * 2f + glyphSize + gap + textWidth);

        View target = contentView != null ? contentView : (getChildCount() > 0 ? getChildAt(0) : null);
        int topPad = target != null ? target.getPaddingTop() : Math.round(66f * density);
        float centerX = viewWidth * 0.5f;
        float centerY = topPad + Math.min(visualOffsetPx * 0.50f, holdOffsetPx * 0.54f) + 2f * density;
        float scale = 0.84f + 0.16f * reveal;

        int save = canvas.save();
        canvas.scale(scale, scale, centerX, centerY);

        float left = centerX - pillW * 0.5f;
        float top = centerY - pillH * 0.5f;
        float right = centerX + pillW * 0.5f;
        float bottom = centerY + pillH * 0.5f;
        float radius = pillH * 0.5f;

        // Soft ambient drop shadow
        int shadowAlpha = Math.round((day ? 22 : 52) * reveal);
        if (shadowAlpha > 0) {
            pillShadowPaint.setColor(Color.argb(shadowAlpha, 6, 12, 24));
            shadowRect.set(left, top + 2f * density, right, bottom + 2.5f * density);
            canvas.drawRoundRect(shadowRect, radius, radius, pillShadowPaint);
        }

        // Capsule surface & specular rim
        pillFillPaint.setColor(applyAlphaFactor(bg, reveal));
        pillRect.set(left, top, right, bottom);
        canvas.drawRoundRect(pillRect, radius, radius, pillFillPaint);

        if (stroke != 0) {
            pillStrokePaint.setColor(applyAlphaFactor(stroke, reveal));
            canvas.drawRoundRect(pillRect, radius, radius, pillStrokePaint);
        }

        // Glyph
        int fgWithAlpha = applyAlphaFactor(fg, reveal);
        float glyphLeft = left + padH;
        float glyphTop = centerY - glyphSize * 0.5f;
        drawIndicatorGlyph(canvas, spec, glyphLeft, glyphTop, glyphSize, fgWithAlpha);

        // Label
        textPaint.setColor(fgWithAlpha);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baseline = centerY - (fm.ascent + fm.descent) * 0.5f;
        canvas.drawText(spec.label(), glyphLeft + glyphSize + gap, baseline, textPaint);

        canvas.restoreToCount(save);
    }

    private void drawIndicatorGlyph(
            Canvas canvas,
            CockpitPullRefreshPolicy.IndicatorSpec spec,
            float left,
            float top,
            float size,
            int color) {
        float stroke = Math.max(1.6f, size * 0.145f);
        glyphPaint.setStrokeWidth(stroke);
        glyphPaint.setColor(color);
        glyphPath.reset();

        if (spec.glyphMode() == CockpitPullRefreshPolicy.GlyphMode.CHECKMARK) {
            glyphPath.moveTo(left + size * 0.16f, top + size * 0.53f);
            glyphPath.lineTo(left + size * 0.42f, top + size * 0.77f);
            glyphPath.lineTo(left + size * 0.85f, top + size * 0.25f);
            canvas.drawPath(glyphPath, glyphPaint);
            return;
        }

        int save = canvas.save();
        float cx = left + size * 0.5f;
        float cy = top + size * 0.5f;
        if (spec.glyphMode() == CockpitPullRefreshPolicy.GlyphMode.SPINNING) {
            canvas.rotate(spinDegrees, cx, cy);
        } else if (spec.glyphMode() == CockpitPullRefreshPolicy.GlyphMode.ARROW_ROTATING) {
            canvas.rotate(spec.arrowRotationDeg(), cx, cy);
        }

        float pad = stroke * 1.15f;
        glyphArcRect.set(left + pad, top + pad, left + size - pad, top + size - pad);
        canvas.drawArc(glyphArcRect, 35f, 285f, false, glyphPaint);
        float ax = left + size * 0.79f;
        float ay = top + size * 0.25f;
        glyphPath.moveTo(ax - size * 0.21f, ay - size * 0.02f);
        glyphPath.lineTo(ax + size * 0.03f, ay + size * 0.04f);
        glyphPath.lineTo(ax - size * 0.02f, ay - size * 0.20f);
        canvas.drawPath(glyphPath, glyphPaint);
        canvas.restoreToCount(save);
    }

    private static int applyAlphaFactor(int argb, float factor) {
        int baseA = (argb >>> 24) & 0xFF;
        int nextA = Math.max(0, Math.min(255, Math.round(baseA * Math.max(0f, Math.min(1f, factor)))));
        return (argb & 0x00FFFFFF) | (nextA << 24);
    }

    private CockpitPullRefreshPolicy.Availability safeResolveAvailability() {
        CockpitPullRefreshPolicy.Availability resolved = availabilitySupplier.get();
        return resolved == null ? CockpitPullRefreshPolicy.Availability.UNBOUND_WIDGET : resolved;
    }

    private int findActivePointerIndex(MotionEvent ev) {
        if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
            return ev.getPointerCount() > 0 ? 0 : -1;
        }
        int idx = ev.findPointerIndex(activePointerId);
        if (idx < 0 && ev.getPointerCount() > 0) {
            activePointerId = ev.getPointerId(0);
            return 0;
        }
        return idx;
    }

    private void onSecondaryPointerUp(MotionEvent ev) {
        int pointerIndex = ev.getActionIndex();
        int pointerId = ev.getPointerId(pointerIndex);
        if (pointerId == activePointerId) {
            int newIndex = pointerIndex == 0 ? 1 : 0;
            if (newIndex < ev.getPointerCount()) {
                activePointerId = ev.getPointerId(newIndex);
                initialDownX = ev.getX(newIndex);
                initialDownY = ev.getY(newIndex);
                if (isPullDragging) {
                    float eqRaw = CockpitPullRefreshPolicy.computeEquivalentRawDragDyPx(
                            visualOffsetPx, maxPullOffsetPx, activeAvailability);
                    pullTouchAnchorY = ev.getY(newIndex) - eqRaw;
                }
            } else {
                activePointerId = MotionEvent.INVALID_POINTER_ID;
            }
        }
    }

    private boolean canNestedChildScrollUpAt(float x, float y) {
        if (getChildCount() == 0) return false;
        View rootChild = getChildAt(0);
        int localX = Math.round(x + getScrollX() - rootChild.getLeft() - rootChild.getTranslationX());
        int localY = Math.round(y + getScrollY() - rootChild.getTop() - rootChild.getTranslationY());
        return canViewOrDescendantScrollUp(rootChild, localX, localY);
    }

    private static boolean canViewOrDescendantScrollUp(View v, int x, int y) {
        if (v == null || v.getVisibility() != View.VISIBLE || v.getAlpha() <= 0.01f) {
            return false;
        }
        if (v instanceof ViewGroup group) {
            int sx = v.getScrollX();
            int sy = v.getScrollY();
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View child = group.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE || child.getAlpha() <= 0.01f) continue;
                int cl = child.getLeft() + Math.round(child.getTranslationX());
                int ct = child.getTop() + Math.round(child.getTranslationY());
                int cr = cl + child.getWidth();
                int cb = ct + child.getHeight();
                int lx = x + sx;
                int ly = y + sy;
                if (lx >= cl && lx < cr && ly >= ct && ly < cb) {
                    if (canViewOrDescendantScrollUp(child, lx - cl, ly - ct)) {
                        return true;
                    }
                }
            }
        }
        return v.canScrollVertically(-1);
    }
}
