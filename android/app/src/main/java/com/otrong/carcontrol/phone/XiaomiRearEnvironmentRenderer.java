package com.otrong.carcontrol.phone;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

/**
 * Shared MIUIX frosted-glass environment capsule &amp; vector weather glyph renderer used across
 * Shizuku {@link XiaomiRearOverlayController.RearDirectOverlayView}, phone home
 * {@link XiaomiRearStagePageView}, and {@link WearDialStudioDialog} rear-screen live preview.
 */
final class XiaomiRearEnvironmentRenderer {

    private static final Typeface BOLD_TYPEFACE = Typeface.create(Typeface.DEFAULT, Typeface.BOLD);

    private XiaomiRearEnvironmentRenderer() {}

    /**
     * Maximum fraction of {@code fullSafeWidth} reserved for the right-anchored vehicle showcase
     * when the lower-left environment capsule is visible, guaranteeing zero visual collision.
     */
    static float recommendedMaxCarWidthRatio(XiaomiRearEnvironmentModel.EnvironmentDisplaySpec spec) {
        return (spec != null && spec.visible()) ? 0.59f : 0.72f;
    }

    static void drawEnvironmentBadge(
            Canvas canvas,
            Paint paint,
            Paint textPaint,
            RectF scratchRect,
            XiaomiRearEnvironmentModel.EnvironmentDisplaySpec spec,
            float safeLeft,
            float stageBottom,
            float maxAvailWidth,
            float u) {
        if (canvas == null || paint == null || textPaint == null || spec == null
                || !spec.visible() || spec.dateLine().isEmpty() || maxAvailWidth <= 24f * u) {
            return;
        }
        Paint.Align savedAlign = textPaint.getTextAlign();
        try {
            boolean twoLine = spec.hasWeatherLine();
            float padH = 6.8f * u;
            float iconSpan = (twoLine && spec.weatherCategory() != XiaomiRearEnvironmentModel.WeatherVisualCategory.NONE)
                    ? (12.2f * u)
                    : 0f;
            float innerMaxW = Math.max(20f * u, maxAvailWidth - padH * 2f);

            float dateMaxPx = 8.9f * u;
            float dateMinPx = 7.0f * u;
            float dateSizePx = resolveFittedTextSize(textPaint, spec.dateLine(), innerMaxW, dateMaxPx, dateMinPx, !twoLine);
            textPaint.setTypeface(twoLine ? Typeface.DEFAULT : BOLD_TYPEFACE);
            textPaint.setTextSize(dateSizePx);
            String dateDrawn = ellipsizeWithPaint(spec.dateLine(), textPaint, innerMaxW);
            float dateMeasuredW = textPaint.measureText(dateDrawn);

            String weatherDrawn = "";
            float weatherSizePx = 9.4f * u;
            float weatherRowW = 0f;
            if (twoLine) {
                float weatherTextMaxW = Math.max(16f * u, innerMaxW - iconSpan);
                weatherSizePx = resolveFittedTextSize(
                        textPaint, spec.weatherLine(), weatherTextMaxW, 9.4f * u, 7.3f * u, true);
                textPaint.setTypeface(BOLD_TYPEFACE);
                textPaint.setTextSize(weatherSizePx);
                weatherDrawn = ellipsizeWithPaint(spec.weatherLine(), textPaint, weatherTextMaxW);
                weatherRowW = iconSpan + textPaint.measureText(weatherDrawn);
            }

            float contentW = Math.max(dateMeasuredW, weatherRowW);
            float pillW = Math.max(46f * u, Math.min(maxAvailWidth, contentW + padH * 2f));
            float pillH = twoLine ? (34.0f * u) : (19.5f * u);
            float pillRadius = twoLine ? (10.0f * u) : (9.5f * u);
            float pillTop = stageBottom - pillH;

            RectF pill = scratchRect != null ? scratchRect : new RectF();
            pill.set(safeLeft, pillTop, safeLeft + pillW, stageBottom);

            paint.setShader(new LinearGradient(
                    0f, pill.top, 0f, pill.bottom,
                    0x2CFFFFFF, 0x1BFFFFFF, Shader.TileMode.CLAMP));
            paint.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(pill, pillRadius, pillRadius, paint);
            paint.setShader(null);

            float textX = pill.left + padH;
            textPaint.setTextAlign(Paint.Align.LEFT);
            if (!twoLine) {
                textPaint.setTypeface(BOLD_TYPEFACE);
                textPaint.setTextSize(dateSizePx);
                textPaint.setColor(0xE6FFFFFF);
                float baseY = pill.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f;
                canvas.drawText(dateDrawn, textX, baseY, textPaint);
                return;
            }

            textPaint.setTypeface(Typeface.DEFAULT);
            textPaint.setTextSize(dateSizePx);
            textPaint.setColor(0xD4FFFFFF);
            float topCenterY = pill.top + pillH * 0.31f;
            float topBaseY = topCenterY - (textPaint.descent() + textPaint.ascent()) * 0.5f;
            canvas.drawText(dateDrawn, textX, topBaseY, textPaint);

            float botCenterY = pill.top + pillH * 0.72f;
            float weatherTextX = textX;
            if (iconSpan > 0f) {
                drawWeatherGlyph(
                        canvas,
                        paint,
                        spec.weatherCategory(),
                        textX + 4.6f * u,
                        botCenterY,
                        u,
                        spec.weatherCategory().accentArgb);
                weatherTextX = textX + iconSpan;
            }

            textPaint.setTypeface(BOLD_TYPEFACE);
            textPaint.setTextSize(weatherSizePx);
            textPaint.setColor(spec.weatherTextColorArgb());
            float botBaseY = botCenterY - (textPaint.descent() + textPaint.ascent()) * 0.5f;
            canvas.drawText(weatherDrawn, weatherTextX, botBaseY, textPaint);
        } finally {
            textPaint.setTextAlign(savedAlign);
        }
    }

    private static String ellipsizeWithPaint(String text, Paint paint, float maxWidth) {
        if (text == null || text.isEmpty() || maxWidth <= 0f) return "";
        if (paint.measureText(text) <= maxWidth) return text;
        String ellipsis = "…";
        float ellW = paint.measureText(ellipsis);
        if (ellW >= maxWidth) return "";
        int n = paint.breakText(text, true, maxWidth - ellW, null);
        if (n <= 0) return ellipsis;
        return text.substring(0, n) + ellipsis;
    }

    private static float resolveFittedTextSize(
            Paint textPaint,
            String text,
            float maxWidth,
            float maxPx,
            float minPx,
            boolean bold) {
        if (text == null || text.isEmpty() || maxWidth <= 0f) return maxPx;
        textPaint.setTypeface(bold ? BOLD_TYPEFACE : Typeface.DEFAULT);
        float size = maxPx;
        textPaint.setTextSize(size);
        while (size > minPx && textPaint.measureText(text) > maxWidth) {
            size -= 0.45f;
            textPaint.setTextSize(Math.max(minPx, size));
        }
        return Math.max(minPx, size);
    }

    private static void drawWeatherGlyph(
            Canvas canvas,
            Paint paint,
            XiaomiRearEnvironmentModel.WeatherVisualCategory category,
            float cx,
            float cy,
            float u,
            int argb) {
        Paint.Cap oldCap = paint.getStrokeCap();
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setShader(null);

        switch (category) {
            case CLEAR -> {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(argb);
                canvas.drawCircle(cx, cy, 2.2f * u, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1.1f, 0.95f * u));
                float r0 = 3.1f * u;
                float r1 = 4.3f * u;
                for (int i = 0; i < 8; i++) {
                    double rad = (Math.PI * 0.25) * i;
                    float cos = (float) Math.cos(rad);
                    float sin = (float) Math.sin(rad);
                    canvas.drawLine(cx + cos * r0, cy + sin * r0, cx + cos * r1, cy + sin * r1, paint);
                }
            }
            case CLOUDY -> {
                drawCloudBody(canvas, paint, cx, cy + 0.4f * u, u, argb);
            }
            case RAIN -> {
                drawCloudBody(canvas, paint, cx, cy - 1.0f * u, u * 0.88f, argb);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1.1f, 0.95f * u));
                paint.setColor(argb);
                canvas.drawLine(cx - 1.5f * u, cy + 1.8f * u, cx - 2.3f * u, cy + 3.9f * u, paint);
                canvas.drawLine(cx + 1.5f * u, cy + 1.8f * u, cx + 0.7f * u, cy + 3.9f * u, paint);
            }
            case SNOW -> {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1.1f, 0.95f * u));
                paint.setColor(argb);
                float r = 3.8f * u;
                for (int i = 0; i < 3; i++) {
                    double rad = (Math.PI / 3.0) * i;
                    float dx = (float) Math.cos(rad) * r;
                    float dy = (float) Math.sin(rad) * r;
                    canvas.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, paint);
                }
            }
            case HAZE -> {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1.1f, 1.0f * u));
                paint.setColor(argb);
                canvas.drawLine(cx - 3.6f * u, cy - 2.0f * u, cx + 3.2f * u, cy - 2.0f * u, paint);
                canvas.drawLine(cx - 4.0f * u, cy, cx + 4.0f * u, cy, paint);
                canvas.drawLine(cx - 2.8f * u, cy + 2.0f * u, cx + 3.6f * u, cy + 2.0f * u, paint);
            }
            default -> {
            }
        }
        paint.setStrokeCap(oldCap);
    }

    private static void drawCloudBody(
            Canvas canvas,
            Paint paint,
            float cx,
            float cy,
            float u,
            int argb) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(argb);
        canvas.drawCircle(cx - 1.5f * u, cy + 0.4f * u, 2.0f * u, paint);
        canvas.drawCircle(cx + 0.6f * u, cy - 0.7f * u, 2.5f * u, paint);
        canvas.drawCircle(cx + 2.4f * u, cy + 0.6f * u, 1.8f * u, paint);
        canvas.drawRect(cx - 1.6f * u, cy + 0.4f * u, cx + 2.5f * u, cy + 2.4f * u, paint);
    }
}
