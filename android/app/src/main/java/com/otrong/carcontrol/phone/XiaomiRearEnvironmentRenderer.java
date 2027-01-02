package com.otrong.carcontrol.phone;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

/**
 * Shared MIUIX top segmented carousel renderer, weather-linked clock capsule painter, 4-second
 * floating environment detail strip, and vector weather glyph renderer used identically across
 * Shizuku {@link XiaomiRearOverlayController.RearDirectOverlayView}, phone home
 * {@link XiaomiRearStagePageView}, and {@link WearDialStudioDialog} rear-screen live preview.
 */
final class XiaomiRearEnvironmentRenderer {

    static final float FULL_STAGE_CAR_WIDTH_RATIO = 0.72f;
    private static Typeface cachedBoldTypeface;

    private static Typeface boldTypeface() {
        if (cachedBoldTypeface == null) {
            cachedBoldTypeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD);
        }
        return cachedBoldTypeface;
    }

    private XiaomiRearEnvironmentRenderer() {}

    /**
     * Full-size vehicle showcase ratio ({@code 72%}) preserved unconditionally now that calendar
     * and weather rotate inside the top status row and top-right clock capsule without any
     * lower-left box encroaching on the car stage.
     */
    static float recommendedMaxCarWidthRatio(XiaomiRearEnvironmentModel.EnvironmentDisplaySpec spec) {
        return FULL_STAGE_CAR_WIDTH_RATIO;
    }

    /**
     * Computes the width of the top-right clock capsule (expanding smoothly to fit inline mini
     * weather glyph + temperature when live weather is active and the header has comfortable room).
     */
    static float recommendClockPillWidth(
            XiaomiRearEnvironmentModel.EnvironmentDisplaySpec envSpec,
            float fullSafeWidth,
            String title,
            String heroLine,
            float baseClockWidth,
            float u) {
        if (!shouldShowInlineWeatherInClockPill(envSpec, fullSafeWidth, title, heroLine, u)) {
            return baseClockWidth;
        }
        String temp = envSpec.compactTempText();
        float extraChars = Math.max(2, temp.length());
        return baseClockWidth + (11.5f + extraChars * 4.4f) * u;
    }

    static boolean shouldShowInlineWeatherInClockPill(
            XiaomiRearEnvironmentModel.EnvironmentDisplaySpec envSpec,
            float fullSafeWidth,
            String title,
            String heroLine,
            float u) {
        if (envSpec == null
                || !envSpec.hasWeatherLine()
                || envSpec.compactTempText().isEmpty()
                || u <= 0f) {
            return false;
        }
        if (fullSafeWidth < 195f * u) {
            return false;
        }
        int titleLen = title == null ? 0 : title.trim().length();
        int heroLen = heroLine == null ? 0 : heroLine.trim().length();
        return titleLen <= 15 && heroLen <= 16;
    }

    /**
     * Draws the top-right clock capsule ({@code 15:48} or linked {@code 15:48  ☀ 12°}) inside
     * {@code pillRect}.
     */
    static void drawLinkedClockPill(
            Canvas canvas,
            Paint paint,
            Paint textPaint,
            RectF pillRect,
            String clockText,
            XiaomiRearEnvironmentModel.EnvironmentDisplaySpec envSpec,
            boolean showInlineWeather,
            float pillFillArgbWidth,
            int pillBgArgb,
            float u) {
        if (canvas == null || paint == null || textPaint == null || pillRect == null || pillRect.isEmpty()) {
            return;
        }
        String safeClock = (clockText == null || clockText.isEmpty()) ? "--:--" : clockText;
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(pillBgArgb);
        float radius = pillRect.height() * 0.5f;
        canvas.drawRoundRect(pillRect, radius, radius, paint);

        Paint.Align savedAlign = textPaint.getTextAlign();
        try {
            if (!showInlineWeather
                    || envSpec == null
                    || envSpec.compactTempText().isEmpty()) {
                textPaint.setTypeface(boldTypeface());
                float fontPx = resolveFittedTextSize(
                        textPaint, safeClock, pillRect.width() - 5f * u, 9.2f * u, 7.4f * u, true);
                textPaint.setTextSize(fontPx);
                textPaint.setColor(0xD9FFFFFF);
                textPaint.setTextAlign(Paint.Align.CENTER);
                float baseY = pillRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f;
                canvas.drawText(safeClock, pillRect.centerX(), baseY, textPaint);
                return;
            }

            String tempText = envSpec.compactTempText();
            XiaomiRearEnvironmentModel.WeatherVisualCategory cat = envSpec.weatherCategory();
            boolean hasGlyph = cat != null && cat != XiaomiRearEnvironmentModel.WeatherVisualCategory.NONE;

            float padH = 5.0f * u;
            float availInnerW = Math.max(24f * u, pillRect.width() - padH * 2f);
            float glyphSpan = hasGlyph ? (9.2f * u) : (3.5f * u);
            float gapBeforeWeather = 3.6f * u;

            float fontPx = 8.7f * u;
            textPaint.setTypeface(boldTypeface());
            textPaint.setTextSize(fontPx);
            while (fontPx > 7.0f * u
                    && (textPaint.measureText(safeClock) + gapBeforeWeather + glyphSpan + textPaint.measureText(tempText))
                            > availInnerW) {
                fontPx -= 0.35f;
                textPaint.setTextSize(fontPx);
            }

            float clockW = textPaint.measureText(safeClock);
            float tempW = textPaint.measureText(tempText);
            float totalW = clockW + gapBeforeWeather + glyphSpan + tempW;
            float startX = pillRect.centerX() - totalW * 0.5f;
            float baseY = pillRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f;

            textPaint.setTextAlign(Paint.Align.LEFT);
            textPaint.setColor(0xE0FFFFFF);
            canvas.drawText(safeClock, startX, baseY, textPaint);

            float wxStartX = startX + clockW + gapBeforeWeather;
            if (hasGlyph) {
                drawWeatherGlyph(
                        canvas,
                        paint,
                        cat,
                        wxStartX + 3.8f * u,
                        pillRect.centerY(),
                        u * 0.78f,
                        cat.accentArgb);
            }
            textPaint.setTypeface(boldTypeface());
            textPaint.setTextSize(fontPx);
            textPaint.setColor(envSpec.advisoryTag().isEmpty() ? 0xF2FFFFFF : envSpec.weatherTextColorArgb());
            canvas.drawText(tempText, wxStartX + glyphSpan, baseY, textPaint);
        } finally {
            textPaint.setTextAlign(savedAlign);
        }
    }

    /**
     * Renders the active Row 3 segmented carousel frame (vehicle status, date/weekday/lunar, or
     * inline vector weather icon + temperature/advisory) and returns the exact drawn width so the
     * trailing circular refresh button hugs the text cleanly.
     */
    static float drawCarouselSubtitleLine(
            Canvas canvas,
            Paint paint,
            Paint textPaint,
            XiaomiRearEnvironmentModel.CarouselFrame frame,
            float x,
            float baselineY,
            float maxWidth,
            float maxSizePx,
            float minSizePx,
            boolean forceBold,
            int fallbackColorArgb,
            float u) {
        if (canvas == null || paint == null || textPaint == null || frame == null || maxWidth <= 8f) {
            return 0f;
        }
        Paint.Align savedAlign = textPaint.getTextAlign();
        try {
            textPaint.setTextAlign(Paint.Align.LEFT);
            boolean isWeather = frame.kind() == XiaomiRearEnvironmentModel.CarouselFrameKind.LIVE_WEATHER;
            XiaomiRearEnvironmentModel.WeatherVisualCategory cat = frame.weatherCategory();
            boolean hasGlyph = isWeather
                    && cat != null
                    && cat != XiaomiRearEnvironmentModel.WeatherVisualCategory.NONE;

            if (!hasGlyph) {
                String full = frame.plainFullText();
                if (full.isEmpty()) return 0f;
                boolean bold = forceBold;
                float fitted = resolveFittedTextSize(textPaint, full, maxWidth, maxSizePx, minSizePx, bold);
                textPaint.setTypeface(bold ? boldTypeface() : Typeface.DEFAULT);
                textPaint.setTextSize(fitted);
                String drawn = ellipsizeWithPaint(full, textPaint, maxWidth);
                if (frame.kind() == XiaomiRearEnvironmentModel.CarouselFrameKind.CALENDAR_DATE
                        && !frame.prefixText().isEmpty()
                        && drawn.startsWith(frame.prefixText())) {
                    textPaint.setColor(fallbackColorArgb);
                    canvas.drawText(frame.prefixText(), x, baselineY, textPaint);
                    float prefixW = textPaint.measureText(frame.prefixText());
                    String tail = drawn.substring(frame.prefixText().length());
                    textPaint.setColor(frame.bodyColorArgb());
                    canvas.drawText(tail, x + prefixW, baselineY, textPaint);
                    return prefixW + textPaint.measureText(tail);
                }
                int color = frame.kind() == XiaomiRearEnvironmentModel.CarouselFrameKind.VEHICLE_STATUS
                        ? fallbackColorArgb
                        : frame.bodyColorArgb();
                textPaint.setColor(color);
                canvas.drawText(drawn, x, baselineY, textPaint);
                return textPaint.measureText(drawn);
            }

            // LIVE_WEATHER frame with crisp vector weather glyph between state prefix and weather body
            String prefix = frame.prefixText();
            String body = frame.bodyText();
            float glyphSpan = 11.4f * u;
            String measureSample = prefix + "晴" + body;
            float fitted = resolveFittedTextSize(textPaint, measureSample, maxWidth, maxSizePx, minSizePx, false);

            textPaint.setTypeface(Typeface.DEFAULT);
            textPaint.setTextSize(fitted);
            float curX = x;
            if (!prefix.isEmpty()) {
                String drawnPrefix = ellipsizeWithPaint(prefix, textPaint, maxWidth * 0.55f);
                textPaint.setColor(fallbackColorArgb);
                canvas.drawText(drawnPrefix, curX, baselineY, textPaint);
                curX += textPaint.measureText(drawnPrefix);
            }

            float remainForIconAndBody = maxWidth - (curX - x);
            if (remainForIconAndBody > glyphSpan + 10f) {
                float textCenterY = baselineY + (textPaint.ascent() + textPaint.descent()) * 0.5f;
                drawWeatherGlyph(
                        canvas,
                        paint,
                        cat,
                        curX + 4.4f * u,
                        textCenterY,
                        u * 0.90f,
                        cat.accentArgb);
                curX += glyphSpan;
            }

            float remainBodyW = Math.max(0f, maxWidth - (curX - x));
            if (remainBodyW > 4f && !body.isEmpty()) {
                textPaint.setTypeface(boldTypeface());
                textPaint.setTextSize(fitted);
                String drawnBody = ellipsizeWithPaint(body, textPaint, remainBodyW);
                textPaint.setColor(frame.bodyColorArgb());
                canvas.drawText(drawnBody, curX, baselineY, textPaint);
                curX += textPaint.measureText(drawnBody);
            }
            return Math.max(0f, curX - x);
        } finally {
            textPaint.setTextAlign(savedAlign);
        }
    }

    /**
     * Draws the sleek 4-second top floating environment detail strip opened on demand when the user
     * taps the top-right clock capsule (zero permanent space occupied, zero car image shrinkage).
     */
    static void drawFloatingEnvDetailBanner(
            Canvas canvas,
            Paint paint,
            Paint textPaint,
            RectF outHitRect,
            XiaomiRearEnvironmentModel.EnvironmentDisplaySpec spec,
            float safeLeft,
            float topY,
            float maxAvailWidth,
            float u) {
        if (outHitRect != null) {
            outHitRect.setEmpty();
        }
        if (canvas == null || paint == null || textPaint == null || spec == null || !spec.visible()) {
            return;
        }
        String detail = spec.floatingDetailBannerLine();
        if (detail.isEmpty() || maxAvailWidth <= 40f * u) {
            return;
        }
        Paint.Align savedAlign = textPaint.getTextAlign();
        try {
            boolean hasGlyph = spec.hasWeatherLine()
                    && spec.weatherCategory() != XiaomiRearEnvironmentModel.WeatherVisualCategory.NONE;
            float padH = 8.0f * u;
            float glyphSpan = hasGlyph ? (12.0f * u) : 0f;
            float maxTextW = Math.max(24f * u, maxAvailWidth - padH * 2f - glyphSpan);

            float fontPx = resolveFittedTextSize(textPaint, detail, maxTextW, 9.2f * u, 7.2f * u, true);
            textPaint.setTypeface(boldTypeface());
            textPaint.setTextSize(fontPx);
            String drawn = ellipsizeWithPaint(detail, textPaint, maxTextW);
            float textW = textPaint.measureText(drawn);

            float pillW = Math.min(maxAvailWidth, padH * 2f + glyphSpan + textW);
            float pillH = 20.5f * u;
            RectF pill = outHitRect != null ? outHitRect : new RectF();
            pill.set(safeLeft, topY, safeLeft + pillW, topY + pillH);

            paint.setShader(new LinearGradient(
                    0f, pill.top, 0f, pill.bottom,
                    0xDC162234, 0xCC0E1726, Shader.TileMode.CLAMP));
            paint.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(pill, pillH * 0.5f, pillH * 0.5f, paint);
            paint.setShader(null);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, 0.75f * u));
            paint.setColor(0x38FFFFFF);
            canvas.drawRoundRect(pill, pillH * 0.5f, pillH * 0.5f, paint);

            float curX = pill.left + padH;
            if (hasGlyph) {
                drawWeatherGlyph(
                        canvas,
                        paint,
                        spec.weatherCategory(),
                        curX + 4.4f * u,
                        pill.centerY(),
                        u * 0.92f,
                        spec.weatherCategory().accentArgb);
                curX += glyphSpan;
            }
            textPaint.setTextAlign(Paint.Align.LEFT);
            textPaint.setTypeface(boldTypeface());
            textPaint.setTextSize(fontPx);
            textPaint.setColor(spec.advisoryTag().isEmpty() ? 0xF5FFFFFF : spec.weatherTextColorArgb());
            float baseY = pill.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f;
            canvas.drawText(drawn, curX, baseY, textPaint);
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
        textPaint.setTypeface(bold ? boldTypeface() : Typeface.DEFAULT);
        float size = maxPx;
        textPaint.setTextSize(size);
        while (size > minPx && textPaint.measureText(text) > maxWidth) {
            size -= 0.40f;
            textPaint.setTextSize(Math.max(minPx, size));
        }
        return Math.max(minPx, size);
    }

    static void drawWeatherGlyph(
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
            case CLOUDY -> drawCloudBody(canvas, paint, cx, cy + 0.4f * u, u, argb);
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
