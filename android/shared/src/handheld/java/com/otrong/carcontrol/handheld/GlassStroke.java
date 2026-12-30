package com.otrong.carcontrol.handheld;

import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;

final class GlassStroke {
    private GlassStroke() {}

    static void configure(Paint paint, Rect bounds, int color, boolean highlight) {
        int alpha = Color.alpha(color);
        if (!highlight || alpha == 0 || bounds.height() <= 2) {
            paint.setShader(null);
            paint.setColor(color);
            return;
        }
        int rgb = color & 0x00FFFFFF;
        int top = Math.min(255, Math.round(alpha * 1.48f));
        int bottom = Math.round(alpha * 0.52f);
        paint.setColor(Color.WHITE);
        paint.setShader(new LinearGradient(
                0f, bounds.top, 0f, bounds.bottom,
                rgb | (top << 24), rgb | (bottom << 24), Shader.TileMode.CLAMP));
    }
}
