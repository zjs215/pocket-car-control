package com.otrong.carcontrol.handheld;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;

/**
 * G2-approximated superellipse squircle drawable supporting stateful fill {@link ColorStateList},
 * top-lit glass specular borders when translucent, and hardware ripple outline clipping.
 */
public final class SquircleDrawable extends Drawable {
    private static final float SMOOTHNESS_FACTOR = 0.62f;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path fillPath = new Path();
    private final Path strokePath = new Path();
    private final float radiusPx;
    private final float strokeWidthPx;
    private final ColorStateList fillColors;
    private int currentFillColor;
    private final int strokeColor;
    private int alpha = 255;

    public SquircleDrawable(int fillColor, int strokeColor, float radiusPx, float strokeWidthPx) {
        this(ColorStateList.valueOf(fillColor), strokeColor, radiusPx, strokeWidthPx);
    }

    public SquircleDrawable(ColorStateList fillColors, int strokeColor, float radiusPx, float strokeWidthPx) {
        this.fillColors = fillColors == null ? ColorStateList.valueOf(Color.TRANSPARENT) : fillColors;
        this.strokeColor = strokeColor;
        this.radiusPx = Math.max(0f, radiusPx);
        this.strokeWidthPx = Math.max(0f, strokeWidthPx);
        this.currentFillColor = this.fillColors.getDefaultColor();

        fillPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(this.strokeWidthPx);
        syncPaintColors();
    }

    /**
     * Clamped corner radius for G2 squircle geometry.
     */
    public static float clampedCornerRadius(float width, float height, float requestedRadiusPx) {
        if (width <= 0f || height <= 0f || requestedRadiusPx <= 0f) {
            return 0f;
        }
        return Math.min(requestedRadiusPx, Math.min(width, height) / 2f);
    }

    /**
     * Cubic Bézier handle offset approximating G2 continuous curvature.
     */
    public static float controlArmOffset(float clampedRadiusPx) {
        return Math.max(0f, clampedRadiusPx * SMOOTHNESS_FACTOR);
    }

    /**
     * Populates {@code out} with a closed G2-approximated superellipse squircle path.
     */
    public static void buildSquirclePath(Path out, float left, float top, float right, float bottom, float radiusPx) {
        out.reset();
        float w = right - left;
        float h = bottom - top;
        if (w <= 0f || h <= 0f) return;
        float cr = clampedCornerRadius(w, h, radiusPx);
        if (cr <= 0.5f) {
            out.addRect(left, top, right, bottom, Path.Direction.CW);
            return;
        }
        float k = controlArmOffset(cr);
        out.moveTo(left, top + cr);
        out.cubicTo(left, top + cr - k, left + cr - k, top, left + cr, top);
        out.lineTo(right - cr, top);
        out.cubicTo(right - cr + k, top, right, top + cr - k, right, top + cr);
        out.lineTo(right, bottom - cr);
        out.cubicTo(right, bottom - cr + k, right - cr + k, bottom, right - cr, bottom);
        out.lineTo(left + cr, bottom);
        out.cubicTo(left + cr - k, bottom, left, bottom - cr + k, left, bottom - cr);
        out.close();
    }

    private void syncPaintColors() {
        int resolvedFill = applyAlpha(currentFillColor, alpha);
        fillPaint.setColor(resolvedFill);
        int fillAlpha = Color.alpha(resolvedFill);
        GlassStroke.configure(strokePaint, getBounds(), applyAlpha(strokeColor, alpha),
                strokeWidthPx > 0f && fillAlpha > 0 && fillAlpha < 250);
    }

    private static int applyAlpha(int color, int alphaScale) {
        if (color == 0) return 0;
        int baseAlpha = Color.alpha(color);
        int scaled = (baseAlpha * Math.max(0, Math.min(255, alphaScale))) / 255;
        return (color & 0x00FFFFFF) | (scaled << 24);
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        buildSquirclePath(fillPath, bounds.left, bounds.top, bounds.right, bounds.bottom, radiusPx);
        if (strokeWidthPx > 0f && Color.alpha(strokeColor) > 0) {
            float half = strokeWidthPx / 2f;
            buildSquirclePath(
                    strokePath,
                    bounds.left + half,
                    bounds.top + half,
                    bounds.right - half,
                    bounds.bottom - half,
                    Math.max(0f, radiusPx - half));
        } else {
            strokePath.reset();
        }
        syncPaintColors();
    }

    @Override
    public void draw(Canvas canvas) {
        if (Color.alpha(fillPaint.getColor()) > 0) {
            canvas.drawPath(fillPath, fillPaint);
        }
        if (strokeWidthPx > 0f
                && (strokePaint.getShader() != null || Color.alpha(strokePaint.getColor()) > 0)
                && !strokePath.isEmpty()) {
            canvas.drawPath(strokePath, strokePaint);
        }
    }

    @Override
    public void getOutline(Outline outline) {
        Rect b = getBounds();
        if (b.isEmpty()) {
            outline.setRect(0, 0, 0, 0);
            return;
        }
        if (Build.VERSION.SDK_INT >= 30 && !fillPath.isEmpty()) {
            outline.setPath(fillPath);
        } else {
            float cr = clampedCornerRadius(b.width(), b.height(), radiusPx);
            outline.setRoundRect(b, cr);
        }
        outline.setAlpha(Color.alpha(fillPaint.getColor()) / 255f);
    }

    @Override
    public boolean isStateful() {
        return fillColors != null && fillColors.isStateful();
    }

    @Override
    protected boolean onStateChange(int[] state) {
        if (fillColors == null) return false;
        int next = fillColors.getColorForState(state, fillColors.getDefaultColor());
        if (next != currentFillColor) {
            currentFillColor = next;
            syncPaintColors();
            invalidateSelf();
            return true;
        }
        return false;
    }

    @Override
    public void setAlpha(int alpha) {
        if (this.alpha != alpha) {
            this.alpha = alpha;
            syncPaintColors();
            invalidateSelf();
        }
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        fillPaint.setColorFilter(colorFilter);
        strokePaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    @SuppressWarnings("deprecation")
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
