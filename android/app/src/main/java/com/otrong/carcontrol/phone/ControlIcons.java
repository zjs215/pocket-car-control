package com.otrong.carcontrol.phone;

import android.graphics.Bitmap;
import android.view.View;

final class ControlIcons {
    static final int MAX_SIDE = 64;
    static final int MAX_CHUNKS = 8;
    static final int NIGHT_INK_RGB = 0xEEF7F5;
    static final int DAY_INK_RGB = 0x152C3C;

    private static final int MIN_VISIBLE_ALPHA = 24;
    private static final int DARK_LUM_MAX = 90;
    private static final int LIGHT_LUM_MIN = 170;
    private static final int VIVID_PIXEL_CHROMA_MIN = 68;
    private static final int MONOCHROME_AVG_CHROMA_MAX = 42;
    private static final int NIGHT_ADAPT_MAX_LUM = 175;
    private static final int DAY_ADAPT_MIN_LUM = 125;

    private ControlIcons() {}

    static Boolean effectiveWearThemeDay(Boolean themeDay) {
        return themeDay != null ? themeDay : Boolean.FALSE;
    }

    static CarImage.Packaged extract(View view, Boolean themeDay) {
        if (view == null || view.getWidth() <= 0 || view.getHeight() <= 0) return null;
        Bitmap source = CarImage.captureSource(view);
        if (source == null) return null;
        try {
            Bitmap cropped = CarImage.trimTransparent(source, 8, 8);
            Bitmap subject = cropped != null ? cropped : source;
            Bitmap scaled = CarImage.scaleDown(subject, MAX_SIDE, MAX_SIDE);
            if (scaled == null) return null;
            try {
                Bitmap adapted = adaptContrast(scaled, effectiveWearThemeDay(themeDay));
                try {
                    byte[] png = CarImage.toPng(adapted);
                    return CarImage.packagePng(png, MAX_CHUNKS);
                } finally {
                    if (adapted != scaled) adapted.recycle();
                }
            } finally {
                if (scaled != subject) scaled.recycle();
                if (cropped != null) cropped.recycle();
            }
        } finally {
            source.recycle();
        }
    }

    static Integer targetInkRgb(int[] pixels, Boolean themeDay) {
        if (themeDay == null || pixels == null || pixels.length == 0) return null;
        long alphaSum = 0;
        long lumSum = 0;
        long chromaSum = 0;
        long darkAlphaSum = 0;
        long lightAlphaSum = 0;
        long vividAlphaSum = 0;
        int visible = 0;
        for (int pixel : pixels) {
            int a = (pixel >>> 24) & 0xFF;
            if (a <= MIN_VISIBLE_ALPHA) continue;
            int r = (pixel >>> 16) & 0xFF;
            int g = (pixel >>> 8) & 0xFF;
            int b = pixel & 0xFF;
            int max = Math.max(r, Math.max(g, b));
            int min = Math.min(r, Math.min(g, b));
            int chroma = max - min;
            int lum = (r * 30 + g * 59 + b * 11) / 100;
            alphaSum += a;
            lumSum += (long) lum * a;
            chromaSum += (long) chroma * a;
            if (lum <= DARK_LUM_MAX) darkAlphaSum += a;
            else if (lum >= LIGHT_LUM_MIN) lightAlphaSum += a;
            if (chroma >= VIVID_PIXEL_CHROMA_MIN) vividAlphaSum += a;
            visible++;
        }
        if (visible == 0 || alphaSum == 0) return null;
        // Self-contained two-tone badges carry internal foreground-vs-disc contrast and must never be
        // flattened into a single solid ink color (which wipes thin 5%-8% dark glyphs inside >=50% opaque
        // white circular badges such as Deepal 1.10.7 control buttons into blank discs).
        if (isSelfContainedTwoToneBadge(visible, pixels.length, alphaSum, darkAlphaSum, lightAlphaSum)) {
            return null;
        }
        int avgLum = (int) (lumSum / alphaSum);
        int avgChroma = (int) (chromaSum / alphaSum);
        // Preserve vivid semantic icons (active green/blue/amber/red or >=10% saturated status badge).
        if (avgChroma > MONOCHROME_AVG_CHROMA_MAX || vividAlphaSum * 10 >= alphaSum) return null;
        if (!themeDay.booleanValue() && avgLum < NIGHT_ADAPT_MAX_LUM) return Integer.valueOf(NIGHT_INK_RGB);
        if (themeDay.booleanValue() && avgLum > DAY_ADAPT_MIN_LUM) return Integer.valueOf(DAY_INK_RGB);
        return null;
    }

    static boolean isSelfContainedTwoToneBadge(
            int visiblePixels,
            int totalPixels,
            long alphaSum,
            long darkAlphaSum,
            long lightAlphaSum) {
        if (alphaSum <= 0 || totalPixels <= 0) return false;
        if (darkAlphaSum * 8 >= alphaSum && lightAlphaSum * 8 >= alphaSum) {
            return true;
        }
        // Opaque filled badge disc (>=50% canvas coverage) with a thin contrasting inner line glyph (>=4% ink)
        return visiblePixels * 2 >= totalPixels
                && ((lightAlphaSum * 2 >= alphaSum && darkAlphaSum * 25 >= alphaSum)
                || (darkAlphaSum * 2 >= alphaSum && lightAlphaSum * 25 >= alphaSum));
    }

    static Bitmap adaptContrast(Bitmap source, Boolean themeDay) {
        if (themeDay == null) return source;
        int w = source.getWidth();
        int h = source.getHeight();
        int[] pixels = new int[w * h];
        source.getPixels(pixels, 0, w, 0, 0, w, h);
        Integer targetRgb = targetInkRgb(pixels, themeDay);
        if (targetRgb == null) return source;
        int rgb = targetRgb & 0xFFFFFF;
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        for (int i = 0; i < pixels.length; i++) {
            int a = (pixels[i] >>> 24) & 0xFF;
            pixels[i] = a == 0 ? 0 : (a << 24) | rgb;
        }
        out.setPixels(pixels, 0, w, 0, 0, w, h);
        return out;
    }
}
