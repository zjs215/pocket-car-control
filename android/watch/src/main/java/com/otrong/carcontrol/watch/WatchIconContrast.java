package com.otrong.carcontrol.watch;

import android.graphics.Bitmap;

import java.util.Map;
import java.util.WeakHashMap;

final class WatchIconContrast {
    static final int NIGHT_INK_ARGB = 0xFFEEF7F5;
    static final int DEFAULT_DAY_INK_ARGB = 0xFF152C3C;

    private static final int MIN_VISIBLE_ALPHA = 24;
    private static final int DARK_LUM_MAX = 90;
    private static final int LIGHT_LUM_MIN = 170;
    private static final int VIVID_PIXEL_CHROMA_MIN = 68;
    private static final int MONOCHROME_AVG_CHROMA_MAX = 42;
    private static final int NIGHT_ADAPT_MAX_LUM = 175;
    private static final int DAY_ADAPT_MIN_LUM = 125;

    private static final Map<Bitmap, Profile> CACHE = new WeakHashMap<Bitmap, Profile>();

    private WatchIconContrast() {}

    static final class Profile {
        static final Profile PASSTHROUGH = new Profile(false, 0);

        private final boolean monochromeAdaptable;
        private final int avgLum;

        Profile(boolean monochromeAdaptable, int avgLum) {
            this.monochromeAdaptable = monochromeAdaptable;
            this.avgLum = avgLum;
        }

        boolean isMonochromeAdaptable() {
            return monochromeAdaptable;
        }

        int avgLum() {
            return avgLum;
        }

        Integer targetInkArgb(boolean dayTheme, int dayInkArgb) {
            if (!monochromeAdaptable) return null;
            if (!dayTheme && avgLum < NIGHT_ADAPT_MAX_LUM) {
                return Integer.valueOf(NIGHT_INK_ARGB);
            }
            if (dayTheme && avgLum > DAY_ADAPT_MIN_LUM) {
                int rgb = dayInkArgb == 0 ? (DEFAULT_DAY_INK_ARGB & 0xFFFFFF) : (dayInkArgb & 0xFFFFFF);
                return Integer.valueOf(0xFF000000 | rgb);
            }
            return null;
        }
    }

    static synchronized Profile inspect(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) return Profile.PASSTHROUGH;
        Profile cached = CACHE.get(bitmap);
        if (cached != null) return cached;
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        if (w <= 0 || h <= 0) return Profile.PASSTHROUGH;
        int[] pixels = new int[w * h];
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
        Profile analyzed = analyzePixels(pixels);
        CACHE.put(bitmap, analyzed);
        return analyzed;
    }

    static Profile analyzePixels(int[] pixels) {
        if (pixels == null || pixels.length == 0) return Profile.PASSTHROUGH;
        long alphaSum = 0;
        long lumSum = 0;
        long chromaSum = 0;
        long darkAlphaSum = 0;
        long lightAlphaSum = 0;
        long vividAlphaSum = 0;
        int visible = 0;
        for (int i = 0; i < pixels.length; i++) {
            int pixel = pixels[i];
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
        if (visible == 0 || alphaSum == 0) return Profile.PASSTHROUGH;
        int avgLum = (int) (lumSum / alphaSum);
        if (isSelfContainedTwoToneBadge(visible, pixels.length, alphaSum, darkAlphaSum, lightAlphaSum)) {
            return new Profile(false, avgLum);
        }
        int avgChroma = (int) (chromaSum / alphaSum);
        if (avgChroma > MONOCHROME_AVG_CHROMA_MAX || vividAlphaSum * 10 >= alphaSum) {
            return new Profile(false, avgLum);
        }
        return new Profile(true, avgLum);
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
        return visiblePixels * 2 >= totalPixels
                && ((lightAlphaSum * 2 >= alphaSum && darkAlphaSum * 25 >= alphaSum)
                || (darkAlphaSum * 2 >= alphaSum && lightAlphaSum * 25 >= alphaSum));
    }
}
