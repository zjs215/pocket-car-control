package com.otrong.carcontrol.handheld;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

public final class StadiumChromeDrawable extends Drawable {
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF fillRect = new RectF();
    private final RectF strokeRect = new RectF();
    private final int fillColor;
    private final int strokeColor;
    private final float requestedRadiusPx;
    private final float strokeWidthPx;

    public StadiumChromeDrawable(int fillColor, int strokeColor, float requestedRadiusPx, float strokeWidthPx) {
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
        float cr = Math.min(requestedRadiusPx, Math.min(fillRect.width(), fillRect.height()) * 0.5f);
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
