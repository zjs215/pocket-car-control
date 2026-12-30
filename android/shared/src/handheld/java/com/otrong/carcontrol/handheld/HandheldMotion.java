package com.otrong.carcontrol.handheld;

import android.view.MotionEvent;
import android.view.View;
import android.view.animation.OvershootInterpolator;

/** Common transitions for handheld screens. All inputs use pixels or normalized progress. */
public final class HandheldMotion {
    private HandheldMotion() {}

    /**
     * Normalized top-bar scroll collapse progress in {@code [0f, 1f]}.
     */
    public static float headerCollapseFraction(int scrollY, int collapseRangePx) {
        if (scrollY <= 0 || collapseRangePx <= 0) return 0f;
        if (scrollY >= collapseRangePx) return 1f;
        return scrollY / (float) collapseRangePx;
    }

    /**
     * Pinned header title scale factor ({@code 1.0f -> 0.90f}).
     */
    public static float headerTitleScale(float collapseFraction) {
        float clamped = Math.max(0f, Math.min(1f, collapseFraction));
        return 1.0f - 0.10f * clamped;
    }

    public static int blendArgb(int from, int to, float fraction) {
        float t = Math.max(0f, Math.min(1f, fraction));
        int fa = (from >>> 24) & 0xFF;
        int fr = (from >>> 16) & 0xFF;
        int fg = (from >>> 8) & 0xFF;
        int fb = from & 0xFF;
        int ta = (to >>> 24) & 0xFF;
        int tr = (to >>> 16) & 0xFF;
        int tg = (to >>> 8) & 0xFF;
        int tb = to & 0xFF;
        int a = Math.round(fa + (ta - fa) * t);
        int r = Math.round(fr + (tr - fr) * t);
        int g = Math.round(fg + (tg - fg) * t);
        int b = Math.round(fb + (tb - fb) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /**
     * Attaches spring press feedback without consuming touch events,
     * preserving click, long-click, ripple hotspot, and parent ScrollView interception.
     */
    public static void attachSpringPress(View target) {
        if (target == null) return;
        OvershootInterpolator spring = new OvershootInterpolator(1.35f);
        target.setOnTouchListener((v, event) -> {
            if (!v.isEnabled()) return false;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().cancel();
                v.animate().scaleX(0.965f).scaleY(0.965f).setDuration(105L).setInterpolator(null).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().cancel();
                v.animate().scaleX(1f).scaleY(1f).setDuration(210L).setInterpolator(spring).start();
            }
            return false;
        });
    }
}
