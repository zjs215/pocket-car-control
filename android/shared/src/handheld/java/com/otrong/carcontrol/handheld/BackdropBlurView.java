package com.otrong.carcontrol.handheld;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;
import android.view.ViewOutlineProvider;

/**
 * Blurs only the layer behind the controls on API 31+. The capture guard also covers
 * sibling blur views, since drawing the source may traverse the entire view hierarchy.
 */
public final class BackdropBlurView extends View {
    private static final ThreadLocal<Boolean> CAPTURING_BACKDROP =
            ThreadLocal.withInitial(() -> Boolean.FALSE);

    public static boolean isCapturingBackdrop() {
        return Boolean.TRUE.equals(CAPTURING_BACKDROP.get());
    }

    private final float blurRadiusPx;
    private final float cornerRadiusPx;
    private final int[] myLoc = new int[2];
    private final int[] srcLoc = new int[2];
    private View sourceView;
    private boolean blurEnabled = true;
    private int fallbackBaseColor = 0xFF09101E;
    private boolean capturing;

    public BackdropBlurView(Context context, float blurRadiusPx, float cornerRadiusPx) {
        super(context);
        this.blurRadiusPx = Math.max(0f, blurRadiusPx);
        this.cornerRadiusPx = Math.max(0f, cornerRadiusPx);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                int w = view.getWidth();
                int h = view.getHeight();
                if (w <= 0 || h <= 0) {
                    outline.setRect(0, 0, 0, 0);
                    return;
                }
                if (BackdropBlurView.this.cornerRadiusPx > 0.5f) {
                    float cr = SquircleDrawable.clampedCornerRadius(w, h, BackdropBlurView.this.cornerRadiusPx);
                    outline.setRoundRect(0, 0, w, h, cr);
                } else {
                    outline.setRect(0, 0, w, h);
                }
            }
        });
        setClipToOutline(true);
        syncRenderEffect();
    }

    View sourceView() {
        return sourceView;
    }

    int fallbackBaseColor() {
        return fallbackBaseColor;
    }

    public void setSourceView(View sourceView) {
        if (this.sourceView == sourceView) return;
        this.sourceView = sourceView;
        syncRenderEffect();
    }

    public void setBlurEnabled(boolean enabled) {
        if (this.blurEnabled == enabled) return;
        this.blurEnabled = enabled;
        syncRenderEffect();
    }

    public void setFallbackBaseColor(int color) {
        if (this.fallbackBaseColor == color) return;
        this.fallbackBaseColor = color;
        if (isLiveBlurActive()) {
            invalidate();
        }
    }

    public boolean isLiveBlurActive() {
        return Build.VERSION.SDK_INT >= 31 && blurEnabled && sourceView != null && blurRadiusPx > 0.5f;
    }

    private void syncRenderEffect() {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                if (isLiveBlurActive()) {
                    setRenderEffect(RenderEffect.createBlurEffect(
                            blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP));
                } else {
                    setRenderEffect(null);
                }
            } catch (Throwable ignored) {
                this.blurEnabled = false;
            }
        }
        invalidate();
    }

    /**
     * Resolves a backdrop/overlay view dimension without allowing {@link View.MeasureSpec#AT_MOST}
     * (from a {@code WRAP_CONTENT} parent) to greedily expand to full-screen {@code specSize}.
     */
    public static int resolveBackdropDimension(int specMode, int specSize, int minSize) {
        int safeMin = Math.max(0, minSize);
        int safeSize = Math.max(0, specSize);
        if (specMode == View.MeasureSpec.EXACTLY) {
            return safeSize;
        }
        if (specMode == View.MeasureSpec.AT_MOST) {
            return Math.min(safeMin, safeSize);
        }
        return safeMin;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = resolveBackdropDimension(
                MeasureSpec.getMode(widthMeasureSpec),
                MeasureSpec.getSize(widthMeasureSpec),
                getSuggestedMinimumWidth());
        int h = resolveBackdropDimension(
                MeasureSpec.getMode(heightMeasureSpec),
                MeasureSpec.getSize(heightMeasureSpec),
                getSuggestedMinimumHeight());
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!canvas.isHardwareAccelerated() || !isLiveBlurActive() || capturing || isCapturingBackdrop()) {
            return;
        }
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0
                || sourceView.getWidth() <= 0 || sourceView.getHeight() <= 0) {
            return;
        }
        if (getAlpha() <= 0.005f || !isShown()) {
            return;
        }
        capturing = true;
        CAPTURING_BACKDROP.set(Boolean.TRUE);
        int save = canvas.save();
        try {
            canvas.clipRect(0, 0, w, h);
            if (((fallbackBaseColor >>> 24) & 0xFF) > 0) {
                canvas.drawColor(fallbackBaseColor);
            }
            getLocationInWindow(myLoc);
            sourceView.getLocationInWindow(srcLoc);
            canvas.translate(srcLoc[0] - myLoc[0], srcLoc[1] - myLoc[1]);
            sourceView.draw(canvas);
        } catch (Throwable ignored) {
            // Fallback gracefully to translucent glass tint layer above
        } finally {
            canvas.restoreToCount(save);
            capturing = false;
            CAPTURING_BACKDROP.set(Boolean.FALSE);
        }
    }
}
