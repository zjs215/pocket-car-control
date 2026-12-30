package com.otrong.carcontrol.handheld;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** Opaque ambient gradient behind handheld content. */
public final class AuroraGlassBackdropDrawable extends Drawable {
    private static final float[] BASE_STOPS = {0f, 0.52f, 1f};
    private static final float[] PRIMARY_STOPS = {0f, 0.48f, 1f};
    private static final float[] SECONDARY_STOPS = {0f, 0.50f, 1f};
    private static final int[] DAY_BASE = {0xFFE8F0FC, 0xFFF3F6FC, 0xFFE5EEF9};
    private static final int[] NIGHT_BASE = {0xFF0D172A, 0xFF080E1B, 0xFF050811};
    private static final int[] DAY_PRIMARY = {0x38256FF0, 0x16256FF0, 0x00256FF0};
    private static final int[] NIGHT_PRIMARY = {0x593482FF, 0x223482FF, 0x003482FF};
    private static final int[] DAY_LOWER = {0x243B82F6, 0x0C3B82F6, 0x003B82F6};
    private static final int[] NIGHT_LOWER = {0x324D94FF, 0x124D94FF, 0x004D94FF};
    private final int[] secondaryColors;
    private final boolean day;
    private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint primaryBloomPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint secondaryBloomPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint lowerBloomPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

    public AuroraGlassBackdropDrawable(boolean day, int center, int middle, int edge) {
        this.day = day;
        this.secondaryColors = new int[]{center, middle, edge};
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        float w = Math.max(1f, bounds.width());
        float h = Math.max(1f, bounds.height());
        float span = Math.max(w, h);

        basePaint.setShader(new LinearGradient(
                bounds.left, bounds.top, bounds.left, bounds.bottom,
                day ? DAY_BASE : NIGHT_BASE, BASE_STOPS, Shader.TileMode.CLAMP));

        primaryBloomPaint.setShader(new RadialGradient(
                bounds.left + w * 0.15f,
                bounds.top + h * 0.09f,
                Math.max(16f, span * 0.56f),
                day ? DAY_PRIMARY : NIGHT_PRIMARY, PRIMARY_STOPS, Shader.TileMode.CLAMP));

        secondaryBloomPaint.setShader(new RadialGradient(
                bounds.left + w * 0.88f,
                bounds.top + h * 0.24f,
                Math.max(16f, span * 0.50f),
                secondaryColors, SECONDARY_STOPS, Shader.TileMode.CLAMP));

        lowerBloomPaint.setShader(new RadialGradient(
                bounds.left + w * 0.50f,
                bounds.top + h * 0.80f,
                Math.max(16f, span * 0.58f),
                day ? DAY_LOWER : NIGHT_LOWER, BASE_STOPS, Shader.TileMode.CLAMP));
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        canvas.drawRect(b, basePaint);
        canvas.drawRect(b, primaryBloomPaint);
        canvas.drawRect(b, secondaryBloomPaint);
        canvas.drawRect(b, lowerBloomPaint);
    }

    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter colorFilter) {}

    @Override
    @SuppressWarnings("deprecation")
    public int getOpacity() {
        return PixelFormat.OPAQUE;
    }
}
