package com.otrong.carcontrol.phone;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.annotation.TargetApi;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeStyles;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Pure-Java HyperOS / MIUIX floating capsule 3-tab bottom navigation bar ({@code 座舱 · 无感 · 穿戴})
 * featuring a hardware-accelerated Liquid Glass sliding convex lens indicator:
 * <ul>
 *   <li><b>1:1 real-time drag switching</b>: pressing or dragging horizontally inflates the
 *       resting stadium capsule into a floating convex water-droplet lens while synchronously
 *       driving the 3-tab deck ({@code 座舱 · 无感 · 穿戴}) in real time without waiting for finger
 *       release.</li>
 *   <li><b>Unified circular-arc full-stadium capsule geometry</b>: both the stopped resting state
 *       and the lifted dragging lens use identical semi-circular stadium capsule corners
 *       ({@code radius = min(width, height) * 0.5f} via circular-arc {@code RoundRect} / SDF
 *       {@code sdRoundRect}), nested concentrically inside the {@code 29dp}-radius outer bar.</li>
 *   <li><b>Dual-layer clipped active split</b>: outside the lens capsule renders outline icons and
 *       muted labels ({@link Canvas#clipOutPath(Path)}), while inside the lens renders solid-filled
 *       accented icons and bold labels with zero transition lag.</li>
 *   <li><b>Android 13+ (API 33+) AGSL {@link RuntimeShader}</b>: GPU SDF rounded-capsule meniscus
 *       refraction, RGB prism chromatic dispersion, directional Fresnel specular rim, and soft
 *       contact shadow, grading down smoothly on API 28–32.</li>
 * </ul>
 */
final class MiuixNavigationBar extends FrameLayout {
    interface ScrubPositionListener {
        void onBarScrubPositionChanged(float lensPosition);
    }

    interface HideFractionListener {
        void onHideFractionChanged(float hideFraction);
    }

    static final int TIER_DUAL_CLIP_CAPSULE = 0;
    static final int TIER_CLEAR_MAGNIFIED_DROPLET = 1;
    static final int TIER_AGSL_REFRACTION = 2;

    static final float MAX_SCRUB_OVERSCROLL = 0.14f;
    static final float SCRUB_OVERSCROLL_DAMPING = 0.22f;
    static final float MAX_VELOCITY_STRETCH = 0.22f;
    static final float TAP_GLIDE_BASE_STRETCH = 0.085f;
    static final float DECK_SWIPE_MAX_STRETCH = 0.085f;
    static final float LENS_CROSSFADE_LIFT_SPAN = 0.30f;
    static final long TAP_GLIDE_DURATION_MS = 235L;
    static final long PRESS_HOLD_SCRUB_DELAY_MS = 185L;
    static final long SCROLL_HIDE_DURATION_MS = 235L;
    static final long SCROLL_SHOW_DURATION_MS = 215L;
    private static final TimeInterpolator SCROLL_HIDE_INTERPOLATOR =
            new PathInterpolator(0.32f, 0f, 0.20f, 1f);
    private static final TimeInterpolator SCROLL_SHOW_INTERPOLATOR =
            new PathInterpolator(0.18f, 0.90f, 0.24f, 1f);

    /**
     * Android 13+ (API 33+) AGSL convex water-droplet refraction & prism dispersion shader.
     * Uses NaN-proof polynomial/sqrt bevel curves and premultiplied Porter-Duff src-over output.
     */
    static final String LIQUID_GLASS_AGSL_SHADER =
            "uniform shader content;\n"
            + "uniform float2 uResolution;\n"
            + "uniform float2 uLensCenter;\n"
            + "uniform float2 uLensHalfSize;\n"
            + "uniform float uCornerRadius;\n"
            + "uniform float uLift;\n"
            + "uniform float uDayMode;\n"
            + "\n"
            + "float sdRoundRect(float2 p, float2 b, float r) {\n"
            + "    float2 q = abs(p) - b + float2(r);\n"
            + "    return min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0))) - r;\n"
            + "}\n"
            + "\n"
            + "half4 main(float2 fragCoord) {\n"
            + "    float r = min(uCornerRadius, min(uLensHalfSize.x, uLensHalfSize.y));\n"
            + "    float2 p = fragCoord - uLensCenter;\n"
            + "    float d = sdRoundRect(p, uLensHalfSize, r);\n"
            + "    float shadowSpan = max(2.0, r * 0.26) * uLift;\n"
            + "    if (d > shadowSpan + 2.0) {\n"
            + "        return half4(0.0);\n"
            + "    }\n"
            + "    float shadowA = 0.0;\n"
            + "    float3 shadowPremul = float3(0.0);\n"
            + "    if (uLift > 0.01) {\n"
            + "        float2 sp = fragCoord - float2(uLensCenter.x, uLensCenter.y + r * 0.09 * uLift);\n"
            + "        float sd = sdRoundRect(sp, uLensHalfSize, r);\n"
            + "        float sFalloff = 1.0 - smoothstep(0.0, max(1.0, shadowSpan), max(0.0, sd));\n"
            + "        shadowA = sFalloff * sFalloff * mix(0.32, 0.14, uDayMode) * uLift;\n"
            + "        float3 sColor = mix(float3(0.0, 0.02, 0.06), float3(0.06, 0.09, 0.16), uDayMode);\n"
            + "        shadowPremul = sColor * shadowA;\n"
            + "    }\n"
            + "    if (d >= 0.75) {\n"
            + "        return half4(half3(shadowPremul), half(shadowA));\n"
            + "    }\n"
            + "\n"
            + "    float edgeCoverage = 1.0 - smoothstep(-0.85, 0.75, d);\n"
            + "    float eps = 1.25;\n"
            + "    float dx = sdRoundRect(p + float2(eps, 0.0), uLensHalfSize, r)\n"
            + "             - sdRoundRect(p - float2(eps, 0.0), uLensHalfSize, r);\n"
            + "    float dy = sdRoundRect(p + float2(0.0, eps), uLensHalfSize, r)\n"
            + "             - sdRoundRect(p - float2(0.0, eps), uLensHalfSize, r);\n"
            + "    float2 grad = float2(dx, dy);\n"
            + "    float gradLen = length(grad);\n"
            + "    float2 normal = (gradLen > 0.0001) ? (grad / gradLen) : float2(0.0, -1.0);\n"
            + "\n"
            + "    float bevelWidth = max(4.0, r * 0.60);\n"
            + "    float bevelT = clamp(1.0 + d / bevelWidth, 0.0, 1.0);\n"
            + "    float bevelCurve = bevelT * bevelT * sqrt(max(bevelT, 0.0));\n"
            + "    float maxShift = r * 0.48 * uLift;\n"
            + "    float2 domeOffset = p * (0.042 * uLift);\n"
            + "    float2 refractVec = domeOffset + normal * (bevelCurve * maxShift);\n"
            + "\n"
            + "    float2 minBound = float2(1.0, 1.0);\n"
            + "    float2 maxBound = max(minBound, uResolution - float2(1.0, 1.0));\n"
            + "    float disp = 0.16 * bevelCurve * uLift;\n"
            + "    float2 uvR = clamp(fragCoord - refractVec * (1.0 - disp), minBound, maxBound);\n"
            + "    float2 uvG = clamp(fragCoord - refractVec, minBound, maxBound);\n"
            + "    float2 uvB = clamp(fragCoord - refractVec * (1.0 + disp), minBound, maxBound);\n"
            + "\n"
            + "    half4 cR = content.eval(uvR);\n"
            + "    half4 cG = content.eval(uvG);\n"
            + "    half4 cB = content.eval(uvB);\n"
            + "    float baseA = max(0.0001, float(cG.a));\n"
            + "    float3 rgb = float3(\n"
            + "            float(cR.r) / max(0.0001, float(cR.a)),\n"
            + "            float(cG.g) / baseA,\n"
            + "            float(cB.b) / max(0.0001, float(cB.a)));\n"
            + "\n"
            + "    float fresnel = bevelCurve * bevelCurve * uLift;\n"
            + "    float dirTL = max(0.0, dot(normal, float2(-0.5547, -0.8320)));\n"
            + "    float dirBR = max(0.0, dot(normal, float2(0.6000, 0.8000)));\n"
            + "    float rimBand = smoothstep(-3.4, -0.9, d) * (1.0 - smoothstep(-0.7, 0.70, d));\n"
            + "    float spec = (fresnel * (0.13 + 0.24 * dirTL + 0.12 * dirBR)\n"
            + "               + rimBand * (0.20 + 0.44 * dirTL + 0.24 * dirBR)) * uLift;\n"
            + "    rgb = rgb + float3(spec * mix(0.68, 0.94, uDayMode));\n"
            + "\n"
            + "    float meniscusContour = rimBand * mix(0.26, 0.15, uDayMode) * uLift;\n"
            + "    float3 contourColor = mix(float3(0.76, 0.88, 1.0), float3(0.16, 0.42, 0.90), uDayMode);\n"
            + "    rgb = clamp(mix(rgb, contourColor, meniscusContour), float3(0.0), float3(1.0));\n"
            + "\n"
            + "    float3 outPremul = rgb * edgeCoverage + shadowPremul * (1.0 - edgeCoverage);\n"
            + "    float outA = edgeCoverage + shadowA * (1.0 - edgeCoverage);\n"
            + "    return half4(half3(outPremul), half(outA));\n"
            + "}\n";

    private final PhoneUiKit ui;
    private final Consumer<HomeLayoutMode.Tab> onTabTapped;
    private final ScrubPositionListener onBarScrubPositionChanged;
    private final Consumer<HomeLayoutMode.Tab> onTabScrubSettled;
    private final MiuixUiPrimitives.BackdropBlurView backdropBlurView;
    private final View chromeOverlayView;
    private final BarTabsAndRestingPillView barContentView;
    private final LiquidGlassLensView liquidGlassLensView;
    private final LinearLayout tabsRow;
    private final Map<HomeLayoutMode.Tab, LinearLayout> tabContainers =
            new EnumMap<>(HomeLayoutMode.Tab.class);
    private final Map<HomeLayoutMode.Tab, TextView> tabLabels =
            new EnumMap<>(HomeLayoutMode.Tab.class);

    private final int innerPadPx;
    private final int cellGapPx;
    private final int cellHeightPx;
    private final int outerCapsuleRadiusPx;
    private final int lensBleedPx;
    private final int iconSizePx;
    private final int labelTopGapPx;
    private final float labelTextSizePx;
    private final int touchSlopPx;

    private final float[] lensGeometry = new float[5]; // left, top, right, bottom, radius
    private final Typeface regularLabelTypeface = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface boldLabelTypeface = Typeface.create("sans-serif-medium", Typeface.BOLD);

    private HomeLayoutMode.Tab selectedTab = HomeLayoutMode.Tab.COCKPIT;
    private float scrollPosition = 0f;
    private float lensPosition = 0f;
    private float touchLiftProgress = 0f;
    private float tapGlideStretchFactor = 0f;
    private float velocityStretchFactor = 0f;
    private ThemeStyles.Palette activePalette;
    private View backdropSourceView;
    private int fallbackBaseColor = MiuixUiPrimitives.NIGHT_GLASS_BG;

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

    MiuixNavigationBar(
            Context context,
            PhoneUiKit ui,
            Consumer<HomeLayoutMode.Tab> onTabSelected) {
        this(context, ui, onTabSelected, pos -> {}, onTabSelected);
    }

    MiuixNavigationBar(
            Context context,
            PhoneUiKit ui,
            Consumer<HomeLayoutMode.Tab> onTabTapped,
            ScrubPositionListener onBarScrubPositionChanged,
            Consumer<HomeLayoutMode.Tab> onTabScrubSettled) {
        super(context);
        this.ui = Objects.requireNonNull(ui, "ui");
        this.onTabTapped = onTabTapped == null ? tab -> {} : onTabTapped;
        this.onBarScrubPositionChanged = onBarScrubPositionChanged == null
                ? pos -> {} : onBarScrubPositionChanged;
        this.onTabScrubSettled = onTabScrubSettled == null ? this.onTabTapped : onTabScrubSettled;
        this.innerPadPx = ui.dp(5);
        this.cellGapPx = ui.dp(4);
        this.cellHeightPx = ui.dp(48);
        // Concentric full-stadium outer bar radius: 24dp inner semicircle + 5dp padding = 29dp
        this.outerCapsuleRadiusPx = ui.dp(29);
        this.lensBleedPx = ui.dp(14);
        this.iconSizePx = ui.dp(20);
        this.labelTopGapPx = ui.dp(2);
        this.labelTextSizePx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 11.5f, context.getResources().getDisplayMetrics());
        this.touchSlopPx = ViewConfiguration.get(context).getScaledTouchSlop();

        setElevation(ui.dp(12));
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                int w = view.getWidth();
                int h = view.getHeight();
                if (w <= 0 || h <= 0) {
                    outline.setRect(0, 0, 0, 0);
                    return;
                }
                float cr = MiuixUiPrimitives.clampedCornerRadius(w, h, outerCapsuleRadiusPx);
                outline.setRoundRect(0, 0, w, h, cr);
            }
        });
        setClipToOutline(false);
        setClipChildren(false);
        setClipToPadding(false);

        backdropBlurView = new MiuixUiPrimitives.BackdropBlurView(
                context, ui.dp(14), outerCapsuleRadiusPx);
        addView(backdropBlurView, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        chromeOverlayView = new View(context);
        chromeOverlayView.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(chromeOverlayView, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        barContentView = new BarTabsAndRestingPillView(context);
        barContentView.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(barContentView, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        liquidGlassLensView = new LiquidGlassLensView(context);
        liquidGlassLensView.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        liquidGlassLensView.setVisibility(View.INVISIBLE);
        addView(liquidGlassLensView, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.TOP | Gravity.LEFT));

        tabsRow = new LinearLayout(context);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabsRow.setGravity(Gravity.CENTER_VERTICAL);
        tabsRow.setPadding(innerPadPx, innerPadPx, innerPadPx, innerPadPx);
        tabsRow.setClipToPadding(false);
        tabsRow.setClipChildren(false);

        for (HomeLayoutMode.Tab tab : HomeLayoutMode.Tab.values()) {
            LinearLayout cell = buildAccessibleTabCell(context, tab);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, cellHeightPx, 1f);
            if (tab != HomeLayoutMode.Tab.COCKPIT) {
                lp.setMarginStart(cellGapPx);
            }
            tabsRow.addView(cell, lp);
            tabContainers.put(tab, cell);
        }
        addView(tabsRow, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        ui.themeStyles().bind(this, (view, palette) -> {
            this.activePalette = palette;
            backdropBlurView.setBlurEnabled(ui.isGlassEffectEnabled());
            applyBarChrome(palette);
            refreshAccessibilitySelection();
            syncLensVisuals();
        });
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

    void setBackdropBlurSource(View sourceView) {
        this.backdropSourceView = sourceView;
        backdropBlurView.setSourceView(sourceView);
        applyBarChrome(activePalette);
        syncLensVisuals();
    }

    void setGlassBlurEnabled(boolean enabled) {
        backdropBlurView.setBlurEnabled(enabled);
        applyBarChrome(activePalette);
        syncLensVisuals();
    }

    void setBackdropFallbackColor(int color) {
        this.fallbackBaseColor = color;
        backdropBlurView.setFallbackBaseColor(color);
        if (liquidGlassLensView.getVisibility() == View.VISIBLE) {
            liquidGlassLensView.invalidate();
        }
    }

    void invalidateBackdropBlur() {
        if (getVisibility() != View.VISIBLE || isFullyScrollHidden()) return;
        if (backdropBlurView.isLiveBlurActive()) {
            backdropBlurView.invalidate();
        }
        if (liquidGlassLensView.getVisibility() == View.VISIBLE) {
            liquidGlassLensView.invalidate();
        }
    }

    void setOnHideFractionChangedListener(HideFractionListener listener) {
        this.onHideFractionChanged = listener == null ? f -> {} : listener;
    }

    boolean isUserInteracting() {
        return touchDownActive
                || isScrubbing
                || (holdGlideAnimator != null && holdGlideAnimator.isRunning())
                || (scrubSettleAnimator != null && scrubSettleAnimator.isRunning());
    }

    boolean isScrollHidden() {
        return scrollHidden;
    }

    float hideFraction() {
        return hideFraction;
    }

    boolean isFullyScrollHidden() {
        return scrollHidden && hideFraction >= 0.999f;
    }

    void refreshHideTranslationPx(int fullHideTranslationPx) {
        this.activeHideTranslationPx = Math.max(0, fullHideTranslationPx);
        if (hideFraction > 0f) {
            setTranslationY(hideFraction * this.activeHideTranslationPx);
            onHideFractionChanged.onHideFractionChanged(hideFraction);
        }
    }

    void setScrollHidden(boolean hidden, boolean animate, int fullHideTranslationPx) {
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

    private LinearLayout buildAccessibleTabCell(Context context, HomeLayoutMode.Tab tab) {
        LinearLayout cell = new LinearLayout(context);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setFocusable(true);
        cell.setClickable(false);
        cell.setContentDescription(tab.label + "栏目");

        View iconSpacer = new View(context);
        iconSpacer.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        cell.addView(iconSpacer, new LinearLayout.LayoutParams(iconSizePx, iconSizePx));

        TextView labelView = new TextView(context);
        labelView.setText(tab.label);
        labelView.setTextSize(11.5f);
        labelView.setSingleLine(true);
        labelView.setGravity(Gravity.CENTER);
        labelView.setTextColor(Color.TRANSPARENT);
        labelView.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        labelLp.topMargin = labelTopGapPx;
        cell.addView(labelView, labelLp);
        tabLabels.put(tab, labelView);

        cell.setAccessibilityDelegate(new AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClickable(true);
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
            }

            @Override
            public boolean performAccessibilityAction(View host, int action, Bundle args) {
                if (action == AccessibilityNodeInfo.ACTION_CLICK) {
                    if (selectedTab != tab) {
                        float span = Math.abs(HomeLayoutMode.tabIndex(tab) - lensPosition);
                        selectedTab = tab;
                        refreshAccessibilitySelection();
                        triggerTapGlideStretch(span);
                        onTabTapped.accept(tab);
                    }
                    return true;
                }
                return super.performAccessibilityAction(host, action, args);
            }
        });
        return cell;
    }

    void setSelectedTab(HomeLayoutMode.Tab tab) {
        HomeLayoutMode.Tab next = tab == null ? HomeLayoutMode.Tab.COCKPIT : tab;
        this.selectedTab = next;
        if (getWidth() <= 0 && !isScrubbing) {
            float idx = HomeLayoutMode.tabIndex(next);
            this.scrollPosition = idx;
            this.lensPosition = idx;
        }
        refreshAccessibilitySelection();
        syncLensVisuals();
    }

    void setScrollPosition(float position) {
        float clamped = Math.max(0f, Math.min(2f, position));
        this.scrollPosition = clamped;
        HomeLayoutMode.Tab nearest = HomeLayoutMode.tabAt(Math.round(clamped));
        this.selectedTab = nearest;
        refreshAccessibilitySelection();

        if (shouldIgnoreDeckPositionEcho(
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

    HomeLayoutMode.Tab selectedTab() {
        return selectedTab;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        int mw = getMeasuredWidth();
        int mh = getMeasuredHeight();
        if (mw > 0 && mh > 0) {
            liquidGlassLensView.measure(
                    MeasureSpec.makeMeasureSpec(mw + lensBleedPx * 2, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(mh + lensBleedPx * 2, MeasureSpec.EXACTLY));
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        int w = right - left;
        int h = bottom - top;
        if (w > 0 && h > 0) {
            liquidGlassLensView.layout(-lensBleedPx, -lensBleedPx, w + lensBleedPx, h + lensBleedPx);
        }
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

                touchStartTabIndex = HomeLayoutMode.tabIndex(selectedTab);
                downTabIndex = HomeLayoutMode.tabIndex(
                        resolveTappedTab(downX, getWidth(), innerPadPx, cellGapPx, isRtl()));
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
                boolean crossedScrubSlop = shouldEnterBarScrub(dx, dy, touchSlopPx);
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
                    float targetPos = mapTouchXToLensPosition(
                            x, getWidth(), innerPadPx, cellGapPx, isRtl());
                    lensPosition = lensPosition + (targetPos - lensPosition) * 0.80f;
                    if (Math.abs(targetPos - lensPosition) < 0.003f) {
                        lensPosition = targetPos;
                    }

                    if (velocityTracker != null) {
                        velocityTracker.computeCurrentVelocity(1000);
                        float vx = velocityTracker.getXVelocity();
                        float cellW = computeCellWidthPx(getWidth(), innerPadPx, cellGapPx);
                        float targetStretch = computeVelocityStretchFactor(vx, cellW);
                        velocityStretchFactor = velocityStretchFactor
                                + (targetStretch - velocityStretchFactor) * 0.46f;
                        scheduleStretchDecay();
                    }

                    int nextDetent = resolveHapticDetentTab(lensPosition, activeHapticDetentIndex);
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
                    HomeLayoutMode.Tab tapped = resolveTappedTab(
                            event.getX(), getWidth(), innerPadPx, cellGapPx, isRtl());
                    if (touchLiftProgress > 0.004f) {
                        animateTouchLiftTo(0f, 180L);
                    }
                    int tappedIndex = HomeLayoutMode.tabIndex(tapped);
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
                    float cellW = computeCellWidthPx(getWidth(), innerPadPx, cellGapPx);
                    float stepPx = Math.max(1f, cellW + cellGapPx);
                    int releaseTabIndex = HomeLayoutMode.tabIndex(
                            resolveTappedTab(event.getX(), getWidth(), innerPadPx, cellGapPx, isRtl()));
                    int targetIndex = resolveReleaseSettleTabIndex(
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
                    HomeLayoutMode.Tab settledTab = HomeLayoutMode.tabAt(targetIndex);
                    selectedTab = settledTab;
                    refreshAccessibilitySelection();
                    startScrubSettleAnimation(targetIndex, settledTab);
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL -> {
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
                    int targetIndex = Math.max(0, Math.min(2, Math.round(lensPosition)));
                    HomeLayoutMode.Tab settledTab = HomeLayoutMode.tabAt(targetIndex);
                    selectedTab = settledTab;
                    refreshAccessibilitySelection();
                    startScrubSettleAnimation(targetIndex, settledTab);
                }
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
        float targetPos = mapTouchXToLensPosition(
                currentTouchX, getWidth(), innerPadPx, cellGapPx, isRtl());
        int nextDetent = resolveHapticDetentTab(targetPos, activeHapticDetentIndex);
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
            tapGlideStretchFactor = computeTapGlideStretch(t, clampedSpan);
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

    private void startScrubSettleAnimation(int targetTabIndex, HomeLayoutMode.Tab settledTab) {
        if (liftAnimator != null) {
            liftAnimator.cancel();
        }
        if (scrubSettleAnimator != null) {
            scrubSettleAnimator.cancel();
        }
        float startPos = lensPosition;
        float startLift = effectiveLiftProgress();
        float startStretch = velocityStretchFactor;
        float endPos = Math.max(0, Math.min(2, targetTabIndex));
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

    private boolean isRtl() {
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
        return Math.max(velocityStretchFactor, computeDeckMotionStretch(scrollPosition));
    }

    private void applyBarChrome(ThemeStyles.Palette palette) {
        boolean glass = ui.isGlassEffectEnabled();
        boolean liveBlur = glass && backdropBlurView.isLiveBlurActive();
        int bg = PhoneUiKit.surfaceColor(PhoneUiKit.BG, palette);
        this.fallbackBaseColor = bg;
        backdropBlurView.setFallbackBaseColor(bg);
        backdropBlurView.setVisibility(liveBlur ? View.VISIBLE : View.INVISIBLE);
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        setOutlineAmbientShadowColor(day ? 0x220F172A : 0x58000000);
        setOutlineSpotShadowColor(day ? 0x2C1E293B : 0x6B000000);

        int fill = MiuixUiPrimitives.glassChromeFill(palette, glass, liveBlur);
        int stroke = MiuixUiPrimitives.glassChromeStroke(palette, glass);
        float strokePx = ((stroke >>> 24) & 0xFF) == 0
                ? 0f
                : Math.max(1f, getResources().getDisplayMetrics().density * 0.7f);
        chromeOverlayView.setBackground(
                new StadiumChromeDrawable(fill, stroke, outerCapsuleRadiusPx, strokePx));
    }

    private void refreshAccessibilitySelection() {
        for (HomeLayoutMode.Tab tab : HomeLayoutMode.Tab.values()) {
            LinearLayout cell = tabContainers.get(tab);
            TextView label = tabLabels.get(tab);
            if (cell == null || label == null) continue;
            cell.setSelected(tab == selectedTab);
            label.setTextColor(Color.TRANSPARENT);
        }
    }

    private void syncLensVisuals() {
        int w = getWidth();
        int h = getHeight();
        float lift = effectiveLiftProgress();
        float stretch = effectiveStretchFactor();
        if (w > 0 && h > 0) {
            computeLensBounds(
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
        float overlayAlpha = computeLensOverlayAlpha(lift);
        boolean lensOverlayActive = overlayAlpha > 0.004f && w > 0 && h > 0;
        if (lensOverlayActive) {
            if (liquidGlassLensView.getVisibility() != View.VISIBLE) {
                liquidGlassLensView.setVisibility(View.VISIBLE);
            }
            liquidGlassLensView.setAlpha(overlayAlpha);
            liquidGlassLensView.syncShaderAndInvalidate(lift);
        } else {
            if (liquidGlassLensView.getVisibility() == View.VISIBLE) {
                liquidGlassLensView.clearShaderEffect();
                liquidGlassLensView.setAlpha(1f);
                liquidGlassLensView.setVisibility(View.INVISIBLE);
            }
        }
        barContentView.invalidate();
    }

    // =========================================================================
    // Pure JVM-testable geometry, physics, gesture & rendering tier algorithms
    // =========================================================================

    static float computeCellWidthPx(int barWidthPx, int innerPadPx, int cellGapPx) {
        float innerW = Math.max(1f, barWidthPx - innerPadPx * 2f);
        return Math.max(1f, (innerW - cellGapPx * 2f) / 3f);
    }

    static float mapTouchXToLensPosition(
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
        float maxIndex = HomeLayoutMode.TAB_COUNT - 1f;
        if (raw > maxIndex) {
            return maxIndex + Math.min(MAX_SCRUB_OVERSCROLL, (raw - maxIndex) * SCRUB_OVERSCROLL_DAMPING);
        }
        return raw;
    }

    static HomeLayoutMode.Tab resolveTappedTab(
            float touchX,
            int barWidthPx,
            int innerPadPx,
            int cellGapPx,
            boolean rtl) {
        float pos = mapTouchXToLensPosition(touchX, barWidthPx, innerPadPx, cellGapPx, rtl);
        int idx = Math.max(0, Math.min(HomeLayoutMode.TAB_COUNT - 1, Math.round(pos)));
        return HomeLayoutMode.tabAt(idx);
    }

    static boolean shouldEnterBarScrub(float dx, float dy, int touchSlopPx) {
        float minHorizontal = Math.max(8f, (float) touchSlopPx);
        return Math.abs(dx) >= minHorizontal && Math.abs(dx) >= Math.abs(dy) * 0.85f;
    }

    static int resolveScrubSettleTabIndex(float lensPosition, float velocityTabsPerSec) {
        float adjusted = lensPosition;
        if (Math.abs(velocityTabsPerSec) >= 2.2f) {
            adjusted += velocityTabsPerSec > 0f ? 0.28f : -0.28f;
        }
        return Math.max(0, Math.min(HomeLayoutMode.TAB_COUNT - 1, Math.round(adjusted)));
    }

    static int resolveReleaseSettleTabIndex(
            int touchStartTabIndex,
            int downTabIndex,
            int releaseTouchTabIndex,
            float currentLensPosition,
            boolean draggedHorizontally,
            boolean holdGlideRunning,
            float maxHorizontalDisplacementPx,
            float cellWidthPx,
            float velocityTabsPerSec) {
        int maxIdx = HomeLayoutMode.TAB_COUNT - 1;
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

    static boolean shouldIgnoreDeckPositionEcho(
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

    static int resolveHapticDetentTab(float lensPosition, int currentDetentTabIndex) {
        int clampedCurrent = Math.max(0, Math.min(HomeLayoutMode.TAB_COUNT - 1, currentDetentTabIndex));
        float diff = lensPosition - clampedCurrent;
        if (diff > 0.56f) {
            return Math.min(HomeLayoutMode.TAB_COUNT - 1, Math.round(lensPosition));
        }
        if (diff < -0.56f) {
            return Math.max(0, Math.round(lensPosition));
        }
        return clampedCurrent;
    }

    static float computeVelocityStretchFactor(float velocityPxPerSec, float cellWidthPx) {
        float refSpeed = Math.max(120f, cellWidthPx * 7.2f);
        float norm = Math.abs(velocityPxPerSec) / refSpeed;
        float curved = MAX_VELOCITY_STRETCH * (norm / (1f + norm * 0.85f));
        return Math.max(0f, Math.min(MAX_VELOCITY_STRETCH, curved));
    }

    static float computeDeckMotionLift(float scrollPosition) {
        // Direct tab taps and upper page swipes remain on the frosted translucent-blue resting pill
        // layer (lift == 0f) so the capsule never flashes transparent before turning back to blue.
        return 0f;
    }

    static float computeDeckMotionStretch(float scrollPosition) {
        float nearest = Math.round(scrollPosition);
        float dist = Math.abs(scrollPosition - nearest);
        if (dist <= 0.008f) {
            return 0f;
        }
        float norm = Math.min(1f, dist * 2f);
        return (float) Math.sin(norm * (Math.PI * 0.5)) * DECK_SWIPE_MAX_STRETCH;
    }

    static float computeTapGlideStretch(float animProgress, float tabDistance) {
        float t = Math.max(0f, Math.min(1f, animProgress));
        if (t <= 0.001f || t >= 0.999f) {
            return 0f;
        }
        float span = Math.max(1f, Math.min(2f, tabDistance));
        float peak = TAP_GLIDE_BASE_STRETCH + (span - 1f) * 0.03f;
        return (float) Math.sin(Math.PI * t) * Math.min(MAX_VELOCITY_STRETCH, peak);
    }

    static float computeLensOverlayAlpha(float liftProgress) {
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

    static boolean shouldDrawRestingUnderlay(float liftProgress) {
        return computeLensOverlayAlpha(liftProgress) < 0.996f;
    }

    /**
     * Computes capsule/lens bounds using a unified circular-arc full-stadium corner radius
     * ({@code radius = min(width, height) * 0.5f}) across both stopped ({@code lift == 0f}) and
     * dragging ({@code lift == 1f}) states so the corner shape never shifts on stop.
     */
    static void computeLensBounds(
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

        float width = cellW * (1f + 0.10f * lift + stretch);
        float restingHeight = Math.max(1f, restingCellHeightPx - (cellW * stretch * 0.08f));
        float extraVerticalPop = Math.max(4f, (barHeightPx - restingCellHeightPx) * 0.74f);
        float liftedHeight = barHeightPx + extraVerticalPop - (cellW * stretch * 0.16f);
        float height = restingHeight + (liftedHeight - restingHeight) * lift;

        // Identical 100% full semi-circular stadium capsule corner ratio in both stopped & dragged states
        float radius = Math.min(width, height) * 0.5f;

        outBounds5[0] = cx - width * 0.5f;
        outBounds5[1] = cy - height * 0.5f;
        outBounds5[2] = cx + width * 0.5f;
        outBounds5[3] = cy + height * 0.5f;
        outBounds5[4] = Math.max(0f, radius);
    }

    static int resolveLensRenderTier(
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

    static int resolveRestingPillFill(ThemeStyles.Palette palette) {
        return MiuixUiPrimitives.isDayPalette(palette) ? 0x1E256FF0 : 0x33599CFF;
    }

    static int resolveDropletClarityVeilColor(ThemeStyles.Palette palette, boolean liveBackdropSampled) {
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        if (liveBackdropSampled) {
            return day ? 0x6CDCE9FF : 0x74182C4F;
        }
        return day ? 0xEAE8F1FF : 0xE6192B4D;
    }

    static int resolveActiveLensVeilColor(
            ThemeStyles.Palette palette,
            boolean liveBackdropSampled,
            float liftProgress) {
        int resting = resolveRestingPillFill(palette);
        int lifted = resolveDropletClarityVeilColor(palette, liveBackdropSampled);
        return MiuixUiPrimitives.blendArgb(resting, lifted, Math.max(0f, Math.min(1f, liftProgress)));
    }

    static int resolveActiveIconCutoutColor(ThemeStyles.Palette palette) {
        return MiuixUiPrimitives.isDayPalette(palette) ? 0xFFFFFFFF : 0xFF0B1324;
    }

    /**
     * Concentric circular-arc full-stadium frosted chrome drawable with top-lit glass specular rim,
     * matching the circular-arc stadium capsule corners of the resting and dragged lens indicator.
     */
    private static final class StadiumChromeDrawable extends Drawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF fillRect = new RectF();
        private final RectF strokeRect = new RectF();
        private final int fillColor;
        private final int strokeColor;
        private final float requestedRadiusPx;
        private final float strokeWidthPx;

        StadiumChromeDrawable(int fillColor, int strokeColor, float requestedRadiusPx, float strokeWidthPx) {
            this.fillColor = fillColor;
            this.strokeColor = strokeColor;
            this.requestedRadiusPx = Math.max(0f, requestedRadiusPx);
            this.strokeWidthPx = Math.max(0f, strokeWidthPx);
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(fillColor);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(this.strokeWidthPx);
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            fillRect.set(bounds);
            float half = strokeWidthPx * 0.5f;
            strokeRect.set(bounds.left + half, bounds.top + half, bounds.right - half, bounds.bottom - half);
            if (strokeWidthPx > 0f && Color.alpha(strokeColor) > 0 && bounds.height() > 2) {
                int sAlpha = Color.alpha(strokeColor);
                int topAlpha = Math.min(255, Math.round(sAlpha * 1.48f));
                int bottomAlpha = Math.max(0, Math.round(sAlpha * 0.52f));
                int rgb = strokeColor & 0x00FFFFFF;
                strokePaint.setColor(Color.WHITE);
                strokePaint.setShader(new LinearGradient(
                        0f, bounds.top, 0f, bounds.bottom,
                        rgb | (topAlpha << 24), rgb | (bottomAlpha << 24),
                        Shader.TileMode.CLAMP));
            } else {
                strokePaint.setShader(null);
                strokePaint.setColor(strokeColor);
            }
        }

        @Override
        public void draw(Canvas canvas) {
            if (fillRect.isEmpty()) return;
            float cr = MiuixUiPrimitives.clampedCornerRadius(
                    fillRect.width(), fillRect.height(), requestedRadiusPx);
            if (Color.alpha(fillColor) > 0) {
                canvas.drawRoundRect(fillRect, cr, cr, fillPaint);
            }
            if (strokeWidthPx > 0f && Color.alpha(strokeColor) > 0 && !strokeRect.isEmpty()) {
                float sr = Math.max(0f, cr - strokeWidthPx * 0.5f);
                canvas.drawRoundRect(strokeRect, sr, sr, strokePaint);
            }
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter colorFilter) {}

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    // =========================================================================
    // Shared Dual-Layer Tab Vector Icon & Typography Renderer
    // =========================================================================

    private void drawTabsContent(
            Canvas canvas,
            int barWidth,
            int barHeight,
            float offsetX,
            float offsetY,
            boolean activeStyle,
            Paint iconPaint,
            Paint cutoutPaint,
            Paint textPaint,
            RectF scratchRect,
            Path scratchPath) {
        if (barWidth <= 0 || barHeight <= 0) return;
        int ink = PhoneUiKit.foreground(activeStyle ? PhoneUiKit.MINT : PhoneUiKit.MUTED, activePalette);
        int cutoutColor = resolveActiveIconCutoutColor(activePalette);

        textPaint.setTextSize(labelTextSizePx);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(activeStyle ? boldLabelTypeface : regularLabelTypeface);
        textPaint.setColor(ink);

        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float textHeight = fm.descent - fm.ascent;
        float blockHeight = iconSizePx + labelTopGapPx + textHeight;
        float blockTop = offsetY + (barHeight - blockHeight) * 0.5f;
        float iconTop = blockTop;
        float textBaseline = blockTop + iconSizePx + labelTopGapPx - fm.ascent;

        float cellW = computeCellWidthPx(barWidth, innerPadPx, cellGapPx);
        float step = cellW + cellGapPx;
        boolean rtl = isRtl();

        for (HomeLayoutMode.Tab tab : HomeLayoutMode.Tab.values()) {
            int idx = tab.ordinal();
            float ltrCx = innerPadPx + cellW * 0.5f + idx * step;
            float cx = offsetX + (rtl ? (barWidth - ltrCx) : ltrCx);
            float iconLeft = cx - iconSizePx * 0.5f;

            int save = canvas.save();
            canvas.translate(iconLeft, iconTop);
            drawTabVectorIcon(
                    canvas,
                    tab,
                    iconSizePx,
                    iconSizePx,
                    activeStyle,
                    ink,
                    cutoutColor,
                    iconPaint,
                    cutoutPaint,
                    scratchRect,
                    scratchPath);
            canvas.restoreToCount(save);

            canvas.drawText(tab.label, cx, textBaseline, textPaint);
        }
    }

    private static void drawTabVectorIcon(
            Canvas canvas,
            HomeLayoutMode.Tab tab,
            float w,
            float h,
            boolean activeFilled,
            int inkColor,
            int cutoutColor,
            Paint paint,
            Paint cutoutPaint,
            RectF rect,
            Path path) {
        float stroke = Math.max(1.8f, Math.min(w, h) * 0.095f);
        paint.setColor(inkColor);
        paint.setStrokeWidth(stroke);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);

        cutoutPaint.setColor(cutoutColor);
        cutoutPaint.setStyle(Paint.Style.STROKE);
        cutoutPaint.setStrokeWidth(stroke * 1.08f);
        cutoutPaint.setStrokeCap(Paint.Cap.ROUND);
        cutoutPaint.setStrokeJoin(Paint.Join.ROUND);

        switch (tab) {
            case COCKPIT -> {
                if (activeFilled) {
                    float padX = w * 0.11f;
                    float padY = h * 0.15f;
                    rect.set(padX, padY, w - padX, h - padY);
                    float r = Math.min(w, h) * 0.20f;
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawRoundRect(rect, r, r, paint);
                    canvas.drawLine(w * 0.27f, h * 0.62f, w * 0.50f, h * 0.62f, cutoutPaint);
                    canvas.drawLine(w * 0.61f, h * 0.39f, w * 0.73f, h * 0.39f, cutoutPaint);
                } else {
                    float padX = w * 0.13f;
                    float padY = h * 0.17f;
                    rect.set(padX, padY, w - padX, h - padY);
                    float r = Math.min(w, h) * 0.18f;
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawRoundRect(rect, r, r, paint);
                    canvas.drawLine(w * 0.29f, h * 0.62f, w * 0.49f, h * 0.62f, paint);
                    canvas.drawLine(w * 0.63f, h * 0.39f, w * 0.72f, h * 0.39f, paint);
                }
            }
            case SEAMLESS -> {
                if (activeFilled) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor((inkColor & 0x00FFFFFF) | 0x42000000);
                    rect.set(w * 0.10f, h * 0.20f, w * 0.90f, h * 1.00f);
                    canvas.drawArc(rect, 205f, 130f, true, paint);

                    paint.setColor(inkColor);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(stroke * 1.24f);
                    rect.set(w * 0.11f, h * 0.21f, w * 0.89f, h * 0.99f);
                    canvas.drawArc(rect, 205f, 130f, false, paint);
                    rect.set(w * 0.27f, h * 0.38f, w * 0.73f, h * 0.84f);
                    canvas.drawArc(rect, 208f, 124f, false, paint);

                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(w * 0.5f, h * 0.68f, stroke * 1.55f, paint);
                } else {
                    paint.setStyle(Paint.Style.STROKE);
                    rect.set(w * 0.12f, h * 0.22f, w * 0.88f, h * 0.98f);
                    canvas.drawArc(rect, 205f, 130f, false, paint);
                    rect.set(w * 0.27f, h * 0.38f, w * 0.73f, h * 0.84f);
                    canvas.drawArc(rect, 208f, 124f, false, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(w * 0.5f, h * 0.68f, stroke * 1.15f, paint);
                }
            }
            case WEARABLE -> {
                float cx = w * 0.5f;
                float cy = h * 0.5f;
                if (activeFilled) {
                    float dialR = Math.min(w, h) * 0.275f;
                    paint.setStyle(Paint.Style.FILL);
                    path.reset();
                    path.moveTo(w * 0.35f, cy - dialR * 0.80f);
                    path.lineTo(w * 0.39f, h * 0.10f);
                    path.lineTo(w * 0.61f, h * 0.10f);
                    path.lineTo(w * 0.65f, cy - dialR * 0.80f);
                    path.close();
                    canvas.drawPath(path, paint);

                    path.reset();
                    path.moveTo(w * 0.35f, cy + dialR * 0.80f);
                    path.lineTo(w * 0.39f, h * 0.90f);
                    path.lineTo(w * 0.61f, h * 0.90f);
                    path.lineTo(w * 0.65f, cy + dialR * 0.80f);
                    path.close();
                    canvas.drawPath(path, paint);

                    canvas.drawCircle(cx, cy, dialR, paint);
                    cutoutPaint.setStrokeWidth(stroke * 0.98f);
                    canvas.drawLine(cx, cy - dialR * 0.46f, cx, cy, cutoutPaint);
                    canvas.drawLine(cx, cy, cx + dialR * 0.40f, cy, cutoutPaint);
                } else {
                    float dialR = Math.min(w, h) * 0.25f;
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawCircle(cx, cy, dialR, paint);
                    path.reset();
                    path.moveTo(w * 0.38f, cy - dialR * 0.92f);
                    path.lineTo(w * 0.41f, h * 0.13f);
                    path.lineTo(w * 0.59f, h * 0.13f);
                    path.lineTo(w * 0.62f, cy - dialR * 0.92f);
                    path.moveTo(w * 0.38f, cy + dialR * 0.92f);
                    path.lineTo(w * 0.41f, h * 0.87f);
                    path.lineTo(w * 0.59f, h * 0.87f);
                    path.lineTo(w * 0.62f, cy + dialR * 0.92f);
                    canvas.drawPath(path, paint);
                }
            }
        }
    }

    /**
     * Renders the resting stadium capsule (using the exact same circular-arc {@code addRoundRect}
     * geometry as the lifted dragging lens) and clips inactive outline tabs strictly outside the
     * active capsule/lens contour via {@link Canvas#clipOutPath(Path)}.
     */
    private final class BarTabsAndRestingPillView extends View {
        private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cutoutPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private final Path clipCapsulePath = new Path();
        private final RectF scratchRect = new RectF();
        private final Path scratchPath = new Path();

        BarTabsAndRestingPillView(Context context) {
            super(context);
            pillPaint.setStyle(Paint.Style.FILL);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float left = lensGeometry[0];
            float top = lensGeometry[1];
            float right = lensGeometry[2];
            float bottom = lensGeometry[3];
            float radius = lensGeometry[4];
            float lift = effectiveLiftProgress();
            boolean lensFullyOpaque = liquidGlassLensView.getVisibility() == View.VISIBLE
                    && !shouldDrawRestingUnderlay(lift);

            clipCapsulePath.reset();
            clipCapsulePath.addRoundRect(left, top, right, bottom, radius, radius, Path.Direction.CW);

            if (!lensFullyOpaque) {
                pillPaint.setColor(resolveRestingPillFill(activePalette));
                canvas.drawPath(clipCapsulePath, pillPaint);
            }

            // 1. Outside the capsule/lens: inactive outline icons & normal muted labels
            int outerSave = canvas.save();
            canvas.clipOutPath(clipCapsulePath);
            drawTabsContent(
                    canvas, w, h, 0f, 0f, false,
                    iconPaint, cutoutPaint, textPaint, scratchRect, scratchPath);
            canvas.restoreToCount(outerSave);

            // 2. When resting or cross-fading (lift < LENS_CROSSFADE_LIFT_SPAN), keep clipped active tabs underneath
            if (!lensFullyOpaque) {
                int innerSave = canvas.save();
                canvas.clipPath(clipCapsulePath);
                drawTabsContent(
                        canvas, w, h, 0f, 0f, true,
                        iconPaint, cutoutPaint, textPaint, scratchRect, scratchPath);
                canvas.restoreToCount(innerSave);
            }
        }
    }

    /**
     * Floating Liquid Glass convex water-droplet lens layer extending {@code lensBleedPx} beyond
     * all four sides of {@link MiuixNavigationBar}.
     */
    private final class LiquidGlassLensView extends View {
        private final Paint veilPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cutoutPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private final Path fallbackLensPath = new Path();
        private final RectF scratchRect = new RectF();
        private final Path scratchPath = new Path();
        private final int[] myLoc = new int[2];
        private final int[] srcLoc = new int[2];
        private final Api33LiquidGlassShaderBridge agslBridge;
        private boolean capturing;
        private boolean agslActiveOnNode;

        LiquidGlassLensView(Context context) {
            super(context);
            this.agslBridge = Build.VERSION.SDK_INT >= 33
                    ? Api33LiquidGlassShaderBridge.tryCreate()
                    : null;
            veilPaint.setStyle(Paint.Style.FILL);
            rimPaint.setStyle(Paint.Style.STROKE);
            shadowPaint.setStyle(Paint.Style.FILL);
        }

        void syncShaderAndInvalidate(float lift) {
            int barW = MiuixNavigationBar.this.getWidth();
            int barH = MiuixNavigationBar.this.getHeight();
            int myW = getWidth();
            int myH = getHeight();
            if (myW <= 0) myW = barW + lensBleedPx * 2;
            if (myH <= 0) myH = barH + lensBleedPx * 2;

            int tier = resolveLensRenderTier(
                    Build.VERSION.SDK_INT,
                    ui.isGlassEffectEnabled(),
                    backdropSourceView != null,
                    agslBridge != null);

            if (tier == TIER_AGSL_REFRACTION && agslBridge != null && myW > 0 && myH > 0) {
                float cx = lensBleedPx + (lensGeometry[0] + lensGeometry[2]) * 0.5f;
                float cy = lensBleedPx + (lensGeometry[1] + lensGeometry[3]) * 0.5f;
                float hx = Math.max(1f, (lensGeometry[2] - lensGeometry[0]) * 0.5f);
                float hy = Math.max(1f, (lensGeometry[3] - lensGeometry[1]) * 0.5f);
                float r = lensGeometry[4];
                boolean day = MiuixUiPrimitives.isDayPalette(activePalette);
                agslActiveOnNode = agslBridge.applyToView(
                        this, myW, myH, cx, cy, hx, hy, r, lift, day);
            } else if (agslActiveOnNode) {
                clearShaderEffect();
            }
            invalidate();
        }

        void clearShaderEffect() {
            if (agslActiveOnNode && Build.VERSION.SDK_INT >= 33 && agslBridge != null) {
                agslBridge.clearFromView(this);
            }
            agslActiveOnNode = false;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int barW = MiuixNavigationBar.this.getWidth();
            int barH = MiuixNavigationBar.this.getHeight();
            int myW = getWidth();
            int myH = getHeight();
            if (barW <= 0 || barH <= 0 || myW <= 0 || myH <= 0) return;
            if (capturing || MiuixUiPrimitives.BackdropBlurView.isCapturingBackdrop()) return;

            float lift = effectiveLiftProgress();
            if (lift <= 0.004f) return;

            boolean hw = canvas.isHardwareAccelerated();
            boolean canSampleBackdrop = hw
                    && ui.isGlassEffectEnabled()
                    && backdropSourceView != null
                    && backdropSourceView.getWidth() > 0
                    && backdropSourceView.getHeight() > 0;

            if (agslActiveOnNode && hw && canSampleBackdrop) {
                drawLiveBackdropIntoCanvas(canvas, myW, myH, 1f, 0f, 0f);
                veilPaint.setColor(resolveActiveLensVeilColor(activePalette, true, lift));
                canvas.drawRect(0f, 0f, myW, myH, veilPaint);
                drawTabsContent(
                        canvas, barW, barH, lensBleedPx, lensBleedPx, true,
                        iconPaint, cutoutPaint, textPaint, scratchRect, scratchPath);
                return;
            }

            float left = lensBleedPx + lensGeometry[0];
            float top = lensBleedPx + lensGeometry[1];
            float right = lensBleedPx + lensGeometry[2];
            float bottom = lensBleedPx + lensGeometry[3];
            float radius = lensGeometry[4];
            float cx = (left + right) * 0.5f;
            float cy = (top + bottom) * 0.5f;
            boolean day = MiuixUiPrimitives.isDayPalette(activePalette);

            float shadowOffset = Math.max(1f, radius * 0.08f) * lift;
            int shadowAlpha = Math.round((day ? 28 : 68) * lift);
            if (shadowAlpha > 0) {
                shadowPaint.setColor((shadowAlpha << 24) | (day ? 0x0F172A : 0x000510));
                scratchRect.set(left, top + shadowOffset, right, bottom + shadowOffset);
                canvas.drawRoundRect(scratchRect, radius, radius, shadowPaint);
            }

            fallbackLensPath.reset();
            fallbackLensPath.addRoundRect(left, top, right, bottom, radius, radius, Path.Direction.CW);

            int save = canvas.save();
            canvas.clipPath(fallbackLensPath);
            if (canSampleBackdrop) {
                float mag = 1f + 0.045f * lift;
                drawLiveBackdropIntoCanvas(canvas, myW, myH, mag, cx, cy);
                veilPaint.setColor(resolveActiveLensVeilColor(activePalette, true, lift));
            } else {
                veilPaint.setColor(resolveActiveLensVeilColor(activePalette, false, lift));
            }
            canvas.drawRect(left, top, right, bottom, veilPaint);
            drawTabsContent(
                    canvas, barW, barH, lensBleedPx, lensBleedPx, true,
                    iconPaint, cutoutPaint, textPaint, scratchRect, scratchPath);
            canvas.restoreToCount(save);

            int rimAlphaScale = Math.round(255f * lift);
            if (rimAlphaScale > 2) {
                float density = getResources().getDisplayMetrics().density;
                float strokeW = Math.max(1f, density * 1.05f);
                rimPaint.setStrokeWidth(strokeW);
                int topSpec = scaleAlpha(day ? 0xE6FFFFFF : 0x70FFFFFF, rimAlphaScale);
                int midSpec = scaleAlpha(day ? 0x4294A3B8 : 0x22599CFF, rimAlphaScale);
                int botSpec = scaleAlpha(day ? 0xB8FFFFFF : 0x4893C5FD, rimAlphaScale);
                rimPaint.setShader(new LinearGradient(
                        left, top, right, bottom,
                        new int[]{topSpec, midSpec, botSpec},
                        new float[]{0f, 0.52f, 1f},
                        Shader.TileMode.CLAMP));
                float halfS = strokeW * 0.5f;
                scratchRect.set(left + halfS, top + halfS, right - halfS, bottom - halfS);
                canvas.drawRoundRect(scratchRect,
                        Math.max(0f, radius - halfS), Math.max(0f, radius - halfS), rimPaint);
                rimPaint.setShader(null);
            }
        }

        private static int scaleAlpha(int color, int scale255) {
            int a = (((color >>> 24) & 0xFF) * Math.max(0, Math.min(255, scale255))) / 255;
            return (color & 0x00FFFFFF) | (a << 24);
        }

        private void drawLiveBackdropIntoCanvas(
                Canvas canvas,
                int w,
                int h,
                float magnification,
                float pivotX,
                float pivotY) {
            View src = backdropSourceView;
            if (src == null) return;
            capturing = true;
            int save = canvas.save();
            try {
                canvas.clipRect(0, 0, w, h);
                if (((fallbackBaseColor >>> 24) & 0xFF) > 0) {
                    canvas.drawColor(fallbackBaseColor);
                }
                if (magnification > 1.001f) {
                    canvas.scale(magnification, magnification, pivotX, pivotY);
                }
                getLocationInWindow(myLoc);
                src.getLocationInWindow(srcLoc);
                canvas.translate(srcLoc[0] - myLoc[0], srcLoc[1] - myLoc[1]);
                src.draw(canvas);
            } catch (Throwable ignored) {
                // Graceful fallback to translucent droplet veil
            } finally {
                canvas.restoreToCount(save);
                capturing = false;
            }
        }
    }

    /**
     * Isolated API 33+ class-verification boundary for {@link RuntimeShader} and
     * {@link RenderEffect#createRuntimeShaderEffect(RuntimeShader, String)}.
     */
    @TargetApi(33)
    private static final class Api33LiquidGlassShaderBridge {
        private final RuntimeShader shader;

        private Api33LiquidGlassShaderBridge(RuntimeShader shader) {
            this.shader = shader;
        }

        static Api33LiquidGlassShaderBridge tryCreate() {
            if (Build.VERSION.SDK_INT < 33) return null;
            try {
                return new Api33LiquidGlassShaderBridge(new RuntimeShader(LIQUID_GLASS_AGSL_SHADER));
            } catch (Throwable ignored) {
                return null;
            }
        }

        boolean applyToView(
                View target,
                int width,
                int height,
                float cx,
                float cy,
                float hx,
                float hy,
                float cornerRadius,
                float lift,
                boolean dayMode) {
            if (Build.VERSION.SDK_INT < 33) return false;
            try {
                shader.setFloatUniform("uResolution", (float) width, (float) height);
                shader.setFloatUniform("uLensCenter", cx, cy);
                shader.setFloatUniform("uLensHalfSize", hx, hy);
                shader.setFloatUniform("uCornerRadius", Math.max(1f, cornerRadius));
                shader.setFloatUniform("uLift", Math.max(0f, Math.min(1f, lift)));
                shader.setFloatUniform("uDayMode", dayMode ? 1f : 0f);
                target.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"));
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }

        void clearFromView(View target) {
            if (Build.VERSION.SDK_INT >= 33) {
                try {
                    target.setRenderEffect(null);
                } catch (Throwable ignored) {
                    // Ignore stub/teardown failures
                }
            }
        }
    }
}
