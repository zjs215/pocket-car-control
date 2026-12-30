package com.otrong.carcontrol.handheld;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.View.MeasureSpec;
import android.widget.FrameLayout;
import android.widget.FrameLayout.LayoutParams;

/** Visual layers below the bar's accessible tab row. The host owns tab semantics and gestures. */
public final class BottomNavGlass {
    @FunctionalInterface
    public interface TabPainter {
        void draw(Canvas canvas, int width, int height, float offsetX, float offsetY, boolean active);
    }

    private final FrameLayout bar;
    private final BackdropBlurView backdrop;
    private final int lensBleedPx;
    private final float[] lensGeometry;
    private final TabPainter tabs;
    private final RestingPill content;
    private final Lens lens;
    private float lift;
    private boolean day;
    private boolean glassEnabled;

    /** Adds both layers in draw order and reads the bounds updated by BottomNavMotion in place. */
    public BottomNavGlass(FrameLayout bar, BackdropBlurView backdrop, int bleedPx,
                          float[] lensGeometry, TabPainter tabs) {
        this.bar = bar;
        this.backdrop = backdrop;
        this.lensBleedPx = bleedPx;
        this.lensGeometry = lensGeometry;
        this.tabs = tabs;
        content = new RestingPill(bar.getContext());
        content.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        bar.addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        lens = new Lens(bar.getContext());
        lens.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        lens.setVisibility(View.INVISIBLE);
        bar.addView(lens, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.TOP | Gravity.LEFT));
    }

    public void measureLens(int width, int height) {
        if (width <= 0 || height <= 0) return;
        lens.measure(
                MeasureSpec.makeMeasureSpec(width + lensBleedPx * 2, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height + lensBleedPx * 2, MeasureSpec.EXACTLY));
    }

    public void layoutLens(int width, int height) {
        if (width <= 0 || height <= 0) return;
        lens.layout(-lensBleedPx, -lensBleedPx, width + lensBleedPx, height + lensBleedPx);
    }

    public void invalidateLens() {
        if (lens.getVisibility() == View.VISIBLE) lens.invalidate();
    }

    public void sync(float lift, boolean day, boolean glassEnabled) {
        this.lift = lift;
        this.day = day;
        this.glassEnabled = glassEnabled;
        float alpha = BottomNavMotion.computeLensOverlayAlpha(lift);
        if (alpha > 0.004f && bar.getWidth() > 0 && bar.getHeight() > 0) {
            if (lens.getVisibility() != View.VISIBLE) lens.setVisibility(View.VISIBLE);
            lens.setAlpha(alpha);
            lens.syncShaderAndInvalidate();
        } else if (lens.getVisibility() == View.VISIBLE) {
            lens.clearShaderEffect();
            lens.setAlpha(1f);
            lens.setVisibility(View.INVISIBLE);
        }
        content.invalidate();
    }

    public static int resolveRestingPillFill(boolean day) {
        return day ? 0x1E256FF0 : 0x33599CFF;
    }

    public static int resolveDropletClarityVeilColor(boolean day, boolean liveBackdropSampled) {
        if (liveBackdropSampled) {
            return day ? 0x6CDCE9FF : 0x74182C4F;
        }
        return day ? 0xEAE8F1FF : 0xE6192B4D;
    }

    public static int resolveActiveLensVeilColor(
            boolean day,
            boolean liveBackdropSampled,
            float liftProgress) {
        int resting = resolveRestingPillFill(day);
        int lifted = resolveDropletClarityVeilColor(day, liveBackdropSampled);
        return HandheldMotion.blendArgb(resting, lifted, liftProgress);
    }

    public static int resolveActiveIconCutoutColor(boolean day) {
        return day ? 0xFFFFFFFF : 0xFF0B1324;
    }

    private final class RestingPill extends View {
        private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clipCapsulePath = new Path();

        RestingPill(Context context) {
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
            boolean lensFullyOpaque = lens.getVisibility() == View.VISIBLE
                    && !BottomNavMotion.shouldDrawRestingUnderlay(lift);

            clipCapsulePath.reset();
            clipCapsulePath.addRoundRect(left, top, right, bottom, radius, radius, Path.Direction.CW);

            if (!lensFullyOpaque) {
                pillPaint.setColor(resolveRestingPillFill(day));
                canvas.drawPath(clipCapsulePath, pillPaint);
            }

            // 1. Outside the capsule/lens: inactive outline icons & normal muted labels
            int outerSave = canvas.save();
            canvas.clipOutPath(clipCapsulePath);
            tabs.draw(canvas, w, h, 0f, 0f, false);
            canvas.restoreToCount(outerSave);

            // 2. When resting or cross-fading (lift < LENS_CROSSFADE_LIFT_SPAN), keep clipped active tabs underneath
            if (!lensFullyOpaque) {
                int innerSave = canvas.save();
                canvas.clipPath(clipCapsulePath);
                tabs.draw(canvas, w, h, 0f, 0f, true);
                canvas.restoreToCount(innerSave);
            }
        }
    }

    private final class Lens extends View {
        private final Paint veilPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final GradientLine rimGradient = new GradientLine();
        private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path fallbackLensPath = new Path();
        private final int[] myLoc = new int[2];
        private final int[] srcLoc = new int[2];
        private final Api33LiquidGlassShaderBridge agslBridge;
        private boolean capturing;
        private boolean agslActiveOnNode;

        Lens(Context context) {
            super(context);
            this.agslBridge = Build.VERSION.SDK_INT >= 33
                    ? Api33LiquidGlassShaderBridge.tryCreate()
                    : null;
            veilPaint.setStyle(Paint.Style.FILL);
            rimPaint.setStyle(Paint.Style.STROKE);
            shadowPaint.setStyle(Paint.Style.FILL);
        }

        void syncShaderAndInvalidate() {
            int barW = bar.getWidth();
            int barH = bar.getHeight();
            int myW = getWidth();
            int myH = getHeight();
            if (myW <= 0) myW = barW + lensBleedPx * 2;
            if (myH <= 0) myH = barH + lensBleedPx * 2;

            int tier = BottomNavMotion.resolveLensRenderTier(
                    Build.VERSION.SDK_INT,
                    glassEnabled,
                    backdrop.sourceView() != null,
                    agslBridge != null);

            if (tier == BottomNavMotion.TIER_AGSL_REFRACTION && agslBridge != null && myW > 0 && myH > 0) {
                float cx = lensBleedPx + (lensGeometry[0] + lensGeometry[2]) * 0.5f;
                float cy = lensBleedPx + (lensGeometry[1] + lensGeometry[3]) * 0.5f;
                float hx = Math.max(1f, (lensGeometry[2] - lensGeometry[0]) * 0.5f);
                float hy = Math.max(1f, (lensGeometry[3] - lensGeometry[1]) * 0.5f);
                float r = lensGeometry[4];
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
            int barW = bar.getWidth();
            int barH = bar.getHeight();
            int myW = getWidth();
            int myH = getHeight();
            if (barW <= 0 || barH <= 0 || myW <= 0 || myH <= 0) return;
            if (capturing || BackdropBlurView.isCapturingBackdrop()) return;

            if (lift <= 0.004f) return;

            boolean hw = canvas.isHardwareAccelerated();
            View source = backdrop.sourceView();
            boolean canSampleBackdrop = hw
                    && glassEnabled
                    && source != null
                    && source.getWidth() > 0
                    && source.getHeight() > 0;

            if (agslActiveOnNode && hw && canSampleBackdrop) {
                drawLiveBackdropIntoCanvas(canvas, myW, myH, 1f, 0f, 0f);
                veilPaint.setColor(resolveActiveLensVeilColor(day, true, lift));
                canvas.drawRect(0f, 0f, myW, myH, veilPaint);
                tabs.draw(canvas, barW, barH, lensBleedPx, lensBleedPx, true);
                return;
            }

            float left = lensBleedPx + lensGeometry[0];
            float top = lensBleedPx + lensGeometry[1];
            float right = lensBleedPx + lensGeometry[2];
            float bottom = lensBleedPx + lensGeometry[3];
            float radius = lensGeometry[4];
            float cx = (left + right) * 0.5f;
            float cy = (top + bottom) * 0.5f;

            float shadowOffset = Math.max(1f, radius * 0.08f) * lift;
            int shadowAlpha = Math.round((day ? 28 : 68) * lift);
            if (shadowAlpha > 0) {
                shadowPaint.setColor((shadowAlpha << 24) | (day ? 0x0F172A : 0x000510));
                canvas.drawRoundRect(left, top + shadowOffset, right, bottom + shadowOffset,
                        radius, radius, shadowPaint);
            }

            fallbackLensPath.reset();
            fallbackLensPath.addRoundRect(left, top, right, bottom, radius, radius, Path.Direction.CW);

            int save = canvas.save();
            canvas.clipPath(fallbackLensPath);
            if (canSampleBackdrop) {
                float mag = 1f + 0.045f * lift;
                drawLiveBackdropIntoCanvas(canvas, myW, myH, mag, cx, cy);
                veilPaint.setColor(resolveActiveLensVeilColor(day, true, lift));
            } else {
                veilPaint.setColor(resolveActiveLensVeilColor(day, false, lift));
            }
            canvas.drawRect(left, top, right, bottom, veilPaint);
            tabs.draw(canvas, barW, barH, lensBleedPx, lensBleedPx, true);
            canvas.restoreToCount(save);

            int rimAlphaScale = Math.round(255f * lift);
            if (rimAlphaScale > 2) {
                float density = getResources().getDisplayMetrics().density;
                float strokeW = Math.max(1f, density * 1.05f);
                rimPaint.setStrokeWidth(strokeW);
                int topSpec = scaleAlpha(day ? 0xE6FFFFFF : 0x70FFFFFF, rimAlphaScale);
                int midSpec = scaleAlpha(day ? 0x4294A3B8 : 0x22599CFF, rimAlphaScale);
                int botSpec = scaleAlpha(day ? 0xB8FFFFFF : 0x4893C5FD, rimAlphaScale);
                rimPaint.setShader(rimGradient.rim(left, top, right, bottom, topSpec, midSpec, botSpec));
                float halfS = strokeW * 0.5f;
                float innerRadius = Math.max(0f, radius - halfS);
                canvas.drawRoundRect(left + halfS, top + halfS, right - halfS, bottom - halfS,
                        innerRadius, innerRadius, rimPaint);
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
            View src = backdrop.sourceView();
            if (src == null) return;
            capturing = true;
            int save = canvas.save();
            try {
                canvas.clipRect(0, 0, w, h);
                if (Color.alpha(backdrop.fallbackBaseColor()) != 0) {
                    canvas.drawColor(backdrop.fallbackBaseColor());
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
}
