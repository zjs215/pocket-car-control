package com.otrong.carcontrol.phone;

import android.graphics.Bitmap;
import android.view.View;

import com.otrong.carcontrol.appearance.ControlIconContrast;

final class ControlIcons {
    static final int MAX_SIDE = 64;
    static final int MAX_CHUNKS = 8;
    static final int NIGHT_INK_RGB = 0xEEF7F5;
    static final int DAY_INK_RGB = 0x152C3C;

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
        if (themeDay == null) return null;
        return ControlIconContrast.analyze(pixels).tint(themeDay, DAY_INK_RGB, NIGHT_INK_RGB);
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
