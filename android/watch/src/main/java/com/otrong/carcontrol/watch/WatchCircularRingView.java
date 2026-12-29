package com.otrong.carcontrol.watch;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.MotionEvent;
import android.view.View;

/**
 * Non-interactive circular outer-ring battery/fuel bezel overlay for round Wear OS watches.
 *
 * <p>Supports {@code arc_270} (270° Star-Ring), {@code dual_split} (split EREV/PHEV left EV + right
 * fuel flanks), {@code ticks_360} (36-segment chronometer ticks), fast-charging &amp; low-battery
 * amber states, and automatic {@code 1.5dp} ultra-thin monochrome Always-On Display (AOD) rendering
 * when the watch enters {@link Display#STATE_DOZE} or {@link Display#STATE_DOZE_SUSPEND}.
 */
final class WatchCircularRingView extends View {
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcBounds = new RectF();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final DisplayManager displayManager;

    private WatchCircularRingSpec.Spec spec = WatchCircularRingSpec.Spec.DISABLED;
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

    WatchCircularRingView(Context context) {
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

    void updateSpec(WatchCircularRingSpec.Spec nextSpec, boolean daylight) {
        WatchCircularRingSpec.Spec safe = nextSpec == null ? WatchCircularRingSpec.Spec.DISABLED : nextSpec;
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
        if (spec == null || !spec.enabled()) {
            return;
        }
        int w = getWidth();
        int h = getHeight();
        int size = Math.min(w, h);
        if (size <= 24) return;

        float density = getResources().getDisplayMetrics().density;
        WatchCircularRingSpec.RingColors colors = WatchCircularRingSpec.resolveColors(
                spec, daylightTheme, ambientMode, density, size);

        float cx = w / 2f;
        float cy = h / 2f;
        float edgePad = ambientMode
                ? Math.max(2f * density, colors.strokeWidthPx())
                : Math.max(4.2f * density, colors.strokeWidthPx() * 0.85f);
        float radius = size / 2f - edgePad;
        if (radius <= 16f) return;

        arcBounds.set(cx - radius, cy - radius, cx + radius, cy + radius);
        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setStrokeWidth(colors.strokeWidthPx());

        int pPct = spec.primaryPct();
        int sPct = spec.hasSecondary() ? spec.secondaryPct() : pPct;

        if (spec.style() == WatchCircularRingSpec.RingStyle.ARC_270) {
            drawArc270(canvas, cx, cy, h, radius, density, pPct, colors);
        } else if (spec.style() == WatchCircularRingSpec.RingStyle.DUAL_SPLIT) {
            drawDualSplit(canvas, cx, h, density, pPct, sPct, colors);
        } else if (spec.style() == WatchCircularRingSpec.RingStyle.TICKS_360) {
            if (ambientMode) {
                // AOD ultra-low pixel-on ratio: smooth 1.5dp monochrome thin ring
                arcPaint.setColor(colors.trackColor());
                canvas.drawArc(arcBounds, -90f, 360f, false, arcPaint);
                if (pPct > 0) {
                    float sweep = 360f * Math.max(0.02f, pPct / 100f);
                    arcPaint.setColor(colors.primaryColor());
                    canvas.drawArc(arcBounds, -90f, sweep, false, arcPaint);
                }
            } else {
                drawTicks360(canvas, cx, cy, size, density, pPct, colors);
            }
        }
    }

    private void drawArc270(
            Canvas canvas,
            float cx,
            float cy,
            int heightPx,
            float radius,
            float density,
            int primaryPct,
            WatchCircularRingSpec.RingColors colors) {
        arcPaint.setColor(colors.trackColor());
        canvas.drawArc(arcBounds,
                WatchCircularRingSpec.ARC_270_START_DEG,
                WatchCircularRingSpec.ARC_270_SWEEP_DEG,
                false,
                arcPaint);

        if (primaryPct > 0) {
            float sweep = WatchCircularRingSpec.ARC_270_SWEEP_DEG * Math.max(0.025f, primaryPct / 100f);
            arcPaint.setColor(colors.primaryColor());
            canvas.drawArc(arcBounds, WatchCircularRingSpec.ARC_270_START_DEG, sweep, false, arcPaint);

            if (colors.showGlowAndBadge()) {
                double endRad = Math.toRadians(WatchCircularRingSpec.ARC_270_START_DEG + sweep);
                float tipX = cx + (float) Math.cos(endRad) * radius;
                float tipY = cy + (float) Math.sin(endRad) * radius;
                fillPaint.setStyle(Paint.Style.FILL);
                fillPaint.setColor((colors.primaryColor() & 0x00FFFFFF) | 0x55000000);
                canvas.drawCircle(tipX, tipY, colors.strokeWidthPx() * 0.86f, fillPaint);
                fillPaint.setColor(Color.WHITE);
                canvas.drawCircle(tipX, tipY, Math.max(1.5f * density, colors.strokeWidthPx() * 0.34f), fillPaint);
            }
        }

        if (colors.showGlowAndBadge() && !spec.bottomBadgeText().isEmpty()) {
            badgePaint.setColor(colors.primaryColor());
            badgePaint.setTextSize(Math.max(10.5f * density, heightPx * 0.048f));
            canvas.drawText(spec.bottomBadgeText(), cx, heightPx - Math.max(7f * density, heightPx * 0.036f), badgePaint);
        }
    }

    private void drawDualSplit(
            Canvas canvas,
            float cx,
            int heightPx,
            float density,
            int primaryPct,
            int secondaryPct,
            WatchCircularRingSpec.RingColors colors) {
        arcPaint.setColor(colors.trackColor());
        canvas.drawArc(arcBounds,
                WatchCircularRingSpec.DUAL_LEFT_START_DEG,
                WatchCircularRingSpec.DUAL_LEFT_SWEEP_DEG,
                false,
                arcPaint);
        canvas.drawArc(arcBounds,
                WatchCircularRingSpec.DUAL_RIGHT_START_DEG,
                WatchCircularRingSpec.DUAL_RIGHT_SWEEP_DEG,
                false,
                arcPaint);

        if (primaryPct > 0) {
            float leftSweep = WatchCircularRingSpec.DUAL_LEFT_SWEEP_DEG * Math.max(0.03f, primaryPct / 100f);
            arcPaint.setColor(colors.primaryColor());
            canvas.drawArc(arcBounds, WatchCircularRingSpec.DUAL_LEFT_START_DEG, leftSweep, false, arcPaint);
        }
        if (secondaryPct > 0) {
            float rightSweep = WatchCircularRingSpec.DUAL_RIGHT_SWEEP_DEG * Math.max(0.03f, secondaryPct / 100f);
            arcPaint.setColor(colors.secondaryColor());
            canvas.drawArc(arcBounds, WatchCircularRingSpec.DUAL_RIGHT_START_DEG, rightSweep, false, arcPaint);
        }

        if (colors.showGlowAndBadge() && !spec.bottomBadgeText().isEmpty()) {
            badgePaint.setColor(daylightTheme ? 0xFF334155 : 0xFFC8D7EB);
            badgePaint.setTextSize(Math.max(9.8f * density, heightPx * 0.044f));
            canvas.drawText(spec.bottomBadgeText(), cx, heightPx - Math.max(7f * density, heightPx * 0.035f), badgePaint);
        }
    }

    private void drawTicks360(
            Canvas canvas,
            float cx,
            float cy,
            int sizePx,
            float density,
            int primaryPct,
            WatchCircularRingSpec.RingColors colors) {
        int total = WatchCircularRingSpec.TICKS_360_COUNT;
        int activeTicks = WatchCircularRingSpec.activeTickCount(primaryPct);
        float rOuter = sizePx / 2f - Math.max(3.2f * density, sizePx * 0.015f);
        float majorLen = Math.max(7.2f * density, sizePx * 0.036f);
        float minorLen = Math.max(5.0f * density, sizePx * 0.025f);
        float majorW = Math.max(2.2f * density, sizePx * 0.011f);
        float minorW = Math.max(1.6f * density, sizePx * 0.008f);

        for (int i = 0; i < total; i++) {
            boolean major = (i % 9) == 0;
            float rInner = rOuter - (major ? majorLen : minorLen);
            arcPaint.setStrokeWidth(major ? majorW : minorW);
            arcPaint.setColor(i < activeTicks ? colors.primaryColor() : colors.trackColor());
            double rad = Math.toRadians(-90.0 + i * (360.0 / total));
            float cos = (float) Math.cos(rad);
            float sin = (float) Math.sin(rad);
            canvas.drawLine(
                    cx + cos * rInner,
                    cy + sin * rInner,
                    cx + cos * rOuter,
                    cy + sin * rOuter,
                    arcPaint);
        }
    }
}
