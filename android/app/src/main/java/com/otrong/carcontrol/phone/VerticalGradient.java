package com.otrong.carcontrol.phone;

import android.graphics.LinearGradient;
import android.graphics.Shader;

/** One vertical color ramp, reusable across all bars with the same height and colors. */
final class VerticalGradient {
    private float top;
    private float bottom;
    private int start;
    private int end;
    private LinearGradient shader;

    LinearGradient forSpan(float top, float bottom, int start, int end) {
        if (shader == null || this.top != top || this.bottom != bottom || this.start != start || this.end != end) {
            shader = new LinearGradient(0f, top, 0f, bottom, start, end, Shader.TileMode.CLAMP);
            this.top = top;
            this.bottom = bottom;
            this.start = start;
            this.end = end;
        }
        return shader;
    }
}
