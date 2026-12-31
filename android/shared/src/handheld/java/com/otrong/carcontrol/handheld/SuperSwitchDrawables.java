package com.otrong.carcontrol.handheld;

import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;

/** State-aware 46 x 26 dp switch track and matching thumb. */
public final class SuperSwitchDrawables {
    private SuperSwitchDrawables() {}

    public static Drawable track(int checkedColor, int uncheckedColor, float density) {
        int widthPx = Math.max(2, Math.round(46f * density));
        int heightPx = Math.max(2, Math.round(26f * density));
        float radiusPx = heightPx / 2f;

        int disabledChecked = (checkedColor & 0x00FFFFFF) | 0x66000000;
        int disabledUnchecked = (uncheckedColor & 0x00FFFFFF) | 0x66000000;

        StateListDrawable states = new StateListDrawable();
        states.addState(
                new int[]{-android.R.attr.state_enabled, android.R.attr.state_checked},
                pillTrack(widthPx, heightPx, radiusPx, disabledChecked));
        states.addState(
                new int[]{-android.R.attr.state_enabled},
                pillTrack(widthPx, heightPx, radiusPx, disabledUnchecked));
        states.addState(
                new int[]{android.R.attr.state_checked},
                pillTrack(widthPx, heightPx, radiusPx, checkedColor));
        states.addState(
                new int[]{},
                pillTrack(widthPx, heightPx, radiusPx, uncheckedColor));
        return states;
    }

    public static Drawable thumb(float density) {
        int outerPx = Math.max(4, Math.round(26f * density));
        int insetPx = Math.max(1, Math.round(3f * density));
        int innerPx = Math.max(2, outerPx - insetPx * 2);

        GradientDrawable shadowRing = new GradientDrawable();
        shadowRing.setShape(GradientDrawable.OVAL);
        shadowRing.setColor(0x22000000);
        shadowRing.setSize(innerPx, innerPx);

        GradientDrawable knob = new GradientDrawable();
        knob.setShape(GradientDrawable.OVAL);
        knob.setColor(Color.WHITE);
        knob.setSize(innerPx, innerPx);

        LayerDrawable layer = new LayerDrawable(new Drawable[]{shadowRing, knob});
        int yOffset = Math.max(1, Math.round(0.8f * density));
        layer.setLayerInset(0, insetPx, insetPx + yOffset, insetPx, Math.max(0, insetPx - yOffset));
        layer.setLayerInset(1, insetPx, insetPx, insetPx, insetPx);
        return layer;
    }

    private static GradientDrawable pillTrack(int widthPx, int heightPx, float radiusPx, int color) {
        GradientDrawable pill = new GradientDrawable();
        pill.setShape(GradientDrawable.RECTANGLE);
        pill.setCornerRadius(radiusPx);
        pill.setSize(widthPx, heightPx);
        pill.setColor(color);
        return pill;
    }
}
