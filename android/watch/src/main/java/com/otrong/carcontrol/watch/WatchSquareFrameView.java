package com.otrong.carcontrol.watch;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.MotionEvent;
import android.view.View;

/**
 * Non-interactive square outer-bezel battery/fuel halo &amp; dual-rail overlay for square Wear OS
 * watches. Passes all touch events through ({@link #onTouchEvent} returns {@code false}) and
 * degrades to a {@code 1.5dp} ultra-thin monochrome squircle outline in Wear OS AOD mode.
 */
final class WatchSquareFrameView extends View {
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF frameBounds = new RectF();
    private final RectF railBounds = new RectF();
    private final Path fullSquirclePath = new Path();
    private final Path activeSquirclePath = new Path();
    private final PathMeasure pathMeasure = new PathMeasure();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final DisplayManager displayManager;

    private WatchSquareDialSpec.Spec spec = WatchSquareDialSpec.Spec.DISABLED;
    private boolean daylightTheme;
    private boolean ambientMode;
    private boolean listenerRegistered;
    private Runnable onAmbientChanged;

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int displayId) {}

        @Override
        public void onDisplayRemoved(int displayId) {}

        @Override
        public void onDisplayChanged(int displayId) {
            refreshDisplayAmbientState();
        }
    };

    WatchSquareFrameView(Context context) {
        super(context);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        badgePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        badgePaint.setTextAlign(Paint.Align.CENTER);
        this.displayManager = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        return false;
    }

    void setOnAmbientChangedListener(Runnable listener) {
        this.onAmbientChanged = listener;
    }

    void updateSpec(WatchSquareDialSpec.Spec nextSpec, boolean daylight) {
        WatchSquareDialSpec.Spec safe = nextSpec == null ? WatchSquareDialSpec.Spec.DISABLED : nextSpec;
        this.spec = safe;
        this.daylightTheme = daylight;
        invalidate();
    }

    boolean isAmbientMode() {
        return ambientMode;
    }

    void setAmbientMode(boolean ambient) {
        if (this.ambientMode == ambient) return;
        this.ambientMode = ambient;
        if (onAmbientChanged != null) {
            onAmbientChanged.run();
        }
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (displayManager != null && !listenerRegistered) {
            displayManager.registerDisplayListener(displayListener, mainHandler);
            listenerRegistered = true;
        }
        refreshDisplayAmbientState();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (displayManager != null && listenerRegistered) {
            displayManager.unregisterDisplayListener(displayListener);
            listenerRegistered = false;
        }
        super.onDetachedFromWindow();
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        refreshDisplayAmbientState();
    }

    private void refreshDisplayAmbientState() {
        Display display = getDisplay();
        if (display == null && displayManager != null) {
            display = displayManager.getDisplay(Display.DEFAULT_DISPLAY);
        }
        if (display != null) {
            setAmbientMode(WatchCircularRingSpec.isAmbientDisplayState(display.getState()));
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (spec == null || !spec.perimeterEnabled()) return;
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float density = getResources().getDisplayMetrics().density;
        WatchSquareDialSpec.FrameColors colors = WatchSquareDialSpec.resolveColors(
                spec, daylightTheme, ambientMode, density);

        if (ambientMode) {
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(0xAD000000);
            canvas.drawRect(0f, 0f, w, h, fillPaint);
        }

        if (spec.style() == WatchSquareDialSpec.SquareStyle.SQUIRCLE_HALO) {
            drawSquircleHalo(canvas, w, h, density, colors);
        } else if (spec.style() == WatchSquareDialSpec.SquareStyle.DUAL_RAIL) {
            drawDualRail(canvas, w, h, density, colors);
        }

        if (colors.showGlowAndBadge() && !spec.badgeText().isEmpty()) {
            badgePaint.setTextSize(10.5f * density);
            badgePaint.setColor((spec.style() == WatchSquareDialSpec.SquareStyle.DUAL_RAIL || spec.hasSecondary())
                    ? (daylightTheme ? 0xFF334155 : 0xCCCEE0F2)
                    : colors.primaryColor());
            canvas.drawText(spec.badgeText(), w * 0.5f, h - (6.5f * density), badgePaint);
        }
    }

    private void drawSquircleHalo(
            Canvas canvas,
            int w,
            int h,
            float density,
            WatchSquareDialSpec.FrameColors colors) {
        float inset = Math.max(colors.strokeWidthPx() * 0.65f, 3.0f * density);
        frameBounds.set(inset, inset, w - inset, h - inset);
        float r = Math.min(colors.cornerRadiusPx(), Math.min(frameBounds.width(), frameBounds.height()) * 0.34f);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);

        if (spec.hasSecondary()) {
            float gapHalf = Math.min(7.5f * density, Math.max(3.5f * density, (frameBounds.width() * 0.5f - r) * 0.28f));

            // 1. Left Electric C-Ring (bottom-center gap -> left bezel -> top-center gap)
            buildDualFlankRoundRect(fullSquirclePath, frameBounds, r, gapHalf, true);
            strokePaint.setStrokeWidth(colors.strokeWidthPx());
            strokePaint.setColor(colors.trackColor());
            canvas.drawPath(fullSquirclePath, strokePaint);
            drawMeasuredPathSegment(canvas, fullSquirclePath, spec.primaryPct(), colors.primaryColor(), colors);

            // 2. Right Fuel C-Ring (bottom-center gap -> right bezel -> top-center gap)
            buildDualFlankRoundRect(fullSquirclePath, frameBounds, r, gapHalf, false);
            strokePaint.setStrokeWidth(colors.strokeWidthPx());
            strokePaint.setColor(colors.trackColor());
            canvas.drawPath(fullSquirclePath, strokePaint);
            drawMeasuredPathSegment(canvas, fullSquirclePath, spec.secondaryPct(), colors.secondaryColor(), colors);
            return;
        }

        buildClockwiseTopCenterRoundRect(fullSquirclePath, frameBounds, r);
        strokePaint.setStrokeWidth(colors.strokeWidthPx());
        strokePaint.setColor(colors.trackColor());
        canvas.drawPath(fullSquirclePath, strokePaint);
        drawMeasuredPathSegment(canvas, fullSquirclePath, spec.primaryPct(), colors.primaryColor(), colors);
    }

    private void drawMeasuredPathSegment(
            Canvas canvas,
            Path sourcePath,
            int pct,
            int activeColor,
            WatchSquareDialSpec.FrameColors colors) {
        if (pct <= 0) return;
        pathMeasure.setPath(sourcePath, false);
        float totalLen = pathMeasure.getLength();
        if (totalLen <= 0f) return;

        activeSquirclePath.reset();
        float stop = Math.max(totalLen * 0.02f, totalLen * (pct / 100f));
        pathMeasure.getSegment(0f, stop, activeSquirclePath, true);

        if (colors.showGlowAndBadge()) {
            strokePaint.setStrokeWidth(colors.strokeWidthPx() * 1.9f);
            strokePaint.setColor(withAlpha(activeColor, 46));
            canvas.drawPath(activeSquirclePath, strokePaint);
        }
        strokePaint.setStrokeWidth(colors.strokeWidthPx());
        strokePaint.setColor(activeColor);
        canvas.drawPath(activeSquirclePath, strokePaint);
    }

    private static void buildDualFlankRoundRect(Path out, RectF b, float r, float gapHalf, boolean leftFlank) {
        out.reset();
        float cx = b.centerX();
        if (leftFlank) {
            out.moveTo(cx - gapHalf, b.bottom);
            out.lineTo(b.left + r, b.bottom);
            out.arcTo(b.left, b.bottom - 2f * r, b.left + 2f * r, b.bottom, 90f, 90f, false);
            out.lineTo(b.left, b.top + r);
            out.arcTo(b.left, b.top, b.left + 2f * r, b.top + 2f * r, 180f, 90f, false);
            out.lineTo(cx - gapHalf, b.top);
        } else {
            out.moveTo(cx + gapHalf, b.bottom);
            out.lineTo(b.right - r, b.bottom);
            out.arcTo(b.right - 2f * r, b.bottom - 2f * r, b.right, b.bottom, 90f, -90f, false);
            out.lineTo(b.right, b.top + r);
            out.arcTo(b.right - 2f * r, b.top, b.right, b.top + 2f * r, 0f, -90f, false);
            out.lineTo(cx + gapHalf, b.top);
        }
    }

    private void drawDualRail(
            Canvas canvas,
            int w,
            int h,
            float density,
            WatchSquareDialSpec.FrameColors colors) {
        float railW = colors.strokeWidthPx();
        float sidePad = Math.max(3.5f * density, railW * 0.8f);
        float vPad = Math.max(32f * density, h * 0.17f);
        float railTop = vPad;
        float railBot = h - vPad;
        if (railBot <= railTop + 8f) return;
        float railH = railBot - railTop;
        float rx = railW * 0.5f;

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(colors.trackColor());
        railBounds.set(sidePad, railTop, sidePad + railW, railBot);
        canvas.drawRoundRect(railBounds, rx, rx, fillPaint);
        float rightX = w - sidePad - railW;
        railBounds.set(rightX, railTop, rightX + railW, railBot);
        canvas.drawRoundRect(railBounds, rx, rx, fillPaint);

        int leftPct = spec.primaryPct();
        if (leftPct > 0) {
            float fillH = Math.max(railW, railH * (leftPct / 100f));
            railBounds.set(sidePad, railBot - fillH, sidePad + railW, railBot);
            if (colors.showGlowAndBadge()) {
                fillPaint.setColor(withAlpha(colors.primaryColor(), 48));
                canvas.drawRoundRect(
                        sidePad - 1.5f * density, railBot - fillH - 1f,
                        sidePad + railW + 1.5f * density, railBot + 1f,
                        rx * 1.4f, rx * 1.4f, fillPaint);
            }
            fillPaint.setColor(colors.primaryColor());
            canvas.drawRoundRect(railBounds, rx, rx, fillPaint);
        }

        int rightPct = spec.hasSecondary() ? spec.secondaryPct() : spec.primaryPct();
        if (rightPct > 0) {
            float fillH = Math.max(railW, railH * (rightPct / 100f));
            railBounds.set(rightX, railBot - fillH, rightX + railW, railBot);
            if (colors.showGlowAndBadge()) {
                fillPaint.setColor(withAlpha(colors.secondaryColor(), 48));
                canvas.drawRoundRect(
                        rightX - 1.5f * density, railBot - fillH - 1f,
                        rightX + railW + 1.5f * density, railBot + 1f,
                        rx * 1.4f, rx * 1.4f, fillPaint);
            }
            fillPaint.setColor(colors.secondaryColor());
            canvas.drawRoundRect(railBounds, rx, rx, fillPaint);
        }
    }

    private static void buildClockwiseTopCenterRoundRect(Path out, RectF b, float r) {
        out.reset();
        float cx = b.centerX();
        out.moveTo(cx, b.top);
        out.lineTo(b.right - r, b.top);
        out.arcTo(b.right - 2f * r, b.top, b.right, b.top + 2f * r, -90f, 90f, false);
        out.lineTo(b.right, b.bottom - r);
        out.arcTo(b.right - 2f * r, b.bottom - 2f * r, b.right, b.bottom, 0f, 90f, false);
        out.lineTo(b.left + r, b.bottom);
        out.arcTo(b.left, b.bottom - 2f * r, b.left + 2f * r, b.bottom, 90f, 90f, false);
        out.lineTo(b.left, b.top + r);
        out.arcTo(b.left, b.top, b.left + 2f * r, b.top + 2f * r, 180f, 90f, false);
        out.lineTo(cx, b.top);
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(Math.max(0, Math.min(255, alpha)),
                Color.red(color), Color.green(color), Color.blue(color));
    }
}
