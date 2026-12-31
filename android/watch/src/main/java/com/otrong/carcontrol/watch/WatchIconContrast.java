package com.otrong.carcontrol.watch;

import android.graphics.Bitmap;

import com.otrong.carcontrol.appearance.ControlIconContrast;

import java.util.Map;
import java.util.WeakHashMap;

final class WatchIconContrast {
    static final int NIGHT_INK_ARGB = 0xFFEEF7F5;
    static final int DEFAULT_DAY_INK_ARGB = 0xFF152C3C;

    private static final Map<Bitmap, ControlIconContrast> CACHE = new WeakHashMap<>();

    private WatchIconContrast() {}

    static synchronized ControlIconContrast inspect(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) return ControlIconContrast.ORIGINAL;
        ControlIconContrast cached = CACHE.get(bitmap);
        if (cached != null) return cached;
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        if (w <= 0 || h <= 0) return ControlIconContrast.ORIGINAL;
        int[] pixels = new int[w * h];
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
        ControlIconContrast analyzed = ControlIconContrast.analyze(pixels);
        CACHE.put(bitmap, analyzed);
        return analyzed;
    }

    static Integer targetInkArgb(ControlIconContrast contrast, boolean day, int dayInkArgb) {
        int opaqueDayInk = dayInkArgb == 0 ? DEFAULT_DAY_INK_ARGB : (0xff000000 | dayInkArgb);
        return contrast.tint(day, opaqueDayInk, NIGHT_INK_ARGB);
    }
}
