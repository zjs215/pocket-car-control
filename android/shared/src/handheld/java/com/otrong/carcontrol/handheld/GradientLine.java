package com.otrong.carcontrol.handheld;

import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Shader;

/** Repositions a color ramp during animation without rebuilding its stops every frame. */
public final class GradientLine {
    private static final float[] RIM_STOPS = {0f, 0.52f, 1f};

    private final Matrix matrix = new Matrix();
    private final float[] values = {1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f};
    private LinearGradient gradient;
    private int start;
    private int middle;
    private int end;
    private boolean rim;

    public LinearGradient between(float x0, float y0, float x1, float y1, int from, int to) {
        if (gradient == null || rim || start != from || end != to) {
            start = from;
            end = to;
            rim = false;
            gradient = new LinearGradient(0f, 0f, 1f, 0f, from, to, Shader.TileMode.CLAMP);
            gradient.setLocalMatrix(matrix);
        }
        return place(x0, y0, x1, y1);
    }

    LinearGradient rim(float x0, float y0, float x1, float y1, int top, int mid, int bottom) {
        if (gradient == null || !rim || start != top || middle != mid || end != bottom) {
            start = top;
            middle = mid;
            end = bottom;
            rim = true;
            gradient = new LinearGradient(0f, 0f, 1f, 0f,
                    new int[]{top, mid, bottom}, RIM_STOPS, Shader.TileMode.CLAMP);
            gradient.setLocalMatrix(matrix);
        }
        return place(x0, y0, x1, y1);
    }

    private LinearGradient place(float x0, float y0, float x1, float y1) {
        float dx = x1 - x0;
        float dy = y1 - y0;
        if (values[Matrix.MSCALE_X] != dx || values[Matrix.MSKEW_Y] != dy
                || values[Matrix.MTRANS_X] != x0 || values[Matrix.MTRANS_Y] != y0) {
            // Map (0,0) to the start, (1,0) to the end. Equal scale on both axes keeps
            // the gradient perpendicular to the line as the bar changes aspect ratio.
            values[Matrix.MSCALE_X] = dx;
            values[Matrix.MSKEW_X] = -dy;
            values[Matrix.MTRANS_X] = x0;
            values[Matrix.MSKEW_Y] = dy;
            values[Matrix.MSCALE_Y] = dx;
            values[Matrix.MTRANS_Y] = y0;
            matrix.setValues(values);
            gradient.setLocalMatrix(matrix);
        }
        return gradient;
    }
}
