package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.view.animation.OvershootInterpolator;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

/**
 * Pure-Java Xiaomi HyperOS / MIUIX visual primitives (zero Kotlin, zero Compose, zero 3rd-party dependencies).
 *
 * <p>Provides G2-approximated superellipse ({@code miuix-squircle}) drawables with top-lit glass
 * specular rims, 46x26dp HyperOS capsule {@code SuperSwitch} track/thumb drawables, HyperOS
 * Aurora Glass multi-radial ambient backdrops, hardware {@link RenderEffect} live frosted-glass
 * {@link BackdropBlurView} on API 31+, and non-intercepting {@code 0.965x} spring press feedback.
 */
final class MiuixUiPrimitives {
    static final float SMOOTHNESS_FACTOR = 0.62f;
    static final String PREF_PHONE_GLASS_EFFECT = "phone.miuixGlass.v1";

    // HyperOS Accent & Semantic Tokens
    static final int HYPER_BLUE_DAY = 0xFF256FF0;
    static final int HYPER_BLUE_DARK = 0xFF4D94FF;
    static final int HYPER_BLUE_NIGHT_GLASS = 0xFF599CFF;

    // HyperOS Classic / Pure Dark Tokens (solid flat fallback when glass is disabled & palette == null)
    static final int DARK_BG = 0xFF0A0C11;
    static final int DARK_CARD = 0xFF161922;
    static final int DARK_TILE = 0xFF222633;
    static final int DARK_PRIMARY_TILE = 0xFF1B3057;
    static final int DARK_INK = 0xFFF3F5F9;
    static final int DARK_MUTED = 0xFF8F98A8;
    static final int DARK_STROKE = 0x00000000;
    static final int DARK_BORDER = 0xFF2D3344;
    static final int DARK_SWITCH_OFF = 0xFF363C4A;

    // HyperOS Light / Day Glass & Wallpaper Tokens (palette == ThemeStyles.DAY)
    static final int LIGHT_BG = 0xFFEEF3FB;
    static final int LIGHT_CARD = 0xC2FFFFFF;
    static final int LIGHT_CARD_OVER_PHOTO = 0xD4FFFFFF;
    static final int LIGHT_CARD_SOLID = 0xFFFFFFFF;
    static final int LIGHT_TILE = 0xA8E5ECF7;
    static final int LIGHT_TILE_SOLID = 0xFFEFF2F7;
    static final int LIGHT_PRIMARY_TILE = 0xC8D4E5FF;
    static final int LIGHT_PRIMARY_TILE_SOLID = 0xFFDCE9FF;
    static final int LIGHT_INK = 0xFF11141C;
    static final int LIGHT_MUTED = 0xFF5B6577;
    static final int LIGHT_STROKE = 0x00000000;
    static final int LIGHT_GLASS_STROKE = 0x6EFFFFFF;
    static final int LIGHT_BORDER = 0xFFDCE2EC;
    static final int LIGHT_SWITCH_OFF = 0xFFCFD7E4;

    // HyperOS Night Glass & Wallpaper Tokens (palette == ThemeStyles.NIGHT)
    static final int NIGHT_GLASS_BG = 0xFF09101E;
    static final int NIGHT_GLASS_CARD = 0xA6152036;
    static final int NIGHT_GLASS_CARD_OVER_PHOTO = 0xBC141E32;
    static final int NIGHT_GLASS_TILE = 0x8F23304A;
    static final int NIGHT_GLASS_PRIMARY_TILE = 0xB31E3C70;
    static final int NIGHT_GLASS_INK = 0xFFF4F7FC;
    static final int NIGHT_GLASS_MUTED = 0xFFA2B0C6;
    static final int NIGHT_GLASS_STROKE = 0x16FFFFFF;
    static final int NIGHT_GLASS_BORDER = 0xFF32405A;

    static final ThemeStyles.Palette PALETTE_DARK = new ThemeStyles.Palette(
            DARK_BG, DARK_CARD, DARK_TILE, DARK_PRIMARY_TILE,
            DARK_INK, DARK_MUTED, HYPER_BLUE_DARK, DARK_BORDER);

    static final ThemeStyles.Palette PALETTE_LIGHT = new ThemeStyles.Palette(
            LIGHT_BG, LIGHT_CARD, LIGHT_TILE, LIGHT_PRIMARY_TILE,
            LIGHT_INK, LIGHT_MUTED, HYPER_BLUE_DAY, LIGHT_BORDER);

    static final ThemeStyles.Palette PALETTE_NIGHT_GLASS = new ThemeStyles.Palette(
            NIGHT_GLASS_BG, NIGHT_GLASS_CARD, NIGHT_GLASS_TILE, NIGHT_GLASS_PRIMARY_TILE,
            NIGHT_GLASS_INK, NIGHT_GLASS_MUTED, HYPER_BLUE_NIGHT_GLASS, NIGHT_GLASS_BORDER);

    private MiuixUiPrimitives() {}

    static boolean isPhoneGlassEnabled(SharedPreferences prefs) {
        return prefs == null || prefs.getBoolean(PREF_PHONE_GLASS_EFFECT, true);
    }

    static void setPhoneGlassEnabled(SharedPreferences prefs, boolean enabled) {
        if (prefs == null) return;
        prefs.edit().putBoolean(PREF_PHONE_GLASS_EFFECT, enabled).apply();
    }

    static boolean isDayPalette(ThemeStyles.Palette palette) {
        return ThemeDialogs.isDayPalette(palette) || palette == PALETTE_LIGHT;
    }

    static ThemeStyles.Palette paletteFor(ThemeStyles.Palette themePalette) {
        if (isDayPalette(themePalette)) return PALETTE_LIGHT;
        if (themePalette == ThemeStyles.NIGHT
                || themePalette == PALETTE_NIGHT_GLASS
                || (themePalette != null && themePalette.accent() == HYPER_BLUE_NIGHT_GLASS)) {
            return PALETTE_NIGHT_GLASS;
        }
        return PALETTE_DARK;
    }

    static int cardStrokeFor(ThemeStyles.Palette themePalette) {
        if (!PhoneUiKit.isGlobalGlassEffectEnabled()) {
            return 0;
        }
        if (isDayPalette(themePalette)) return LIGHT_GLASS_STROKE;
        if (themePalette == ThemeStyles.NIGHT
                || themePalette == PALETTE_NIGHT_GLASS
                || (themePalette != null && themePalette.accent() == HYPER_BLUE_NIGHT_GLASS)) {
            return NIGHT_GLASS_STROKE;
        }
        return DARK_STROKE;
    }

    static int glassCardFill(boolean day, boolean overPhoto, boolean glassEnabled) {
        if (!glassEnabled) {
            return day ? LIGHT_CARD_SOLID : DARK_CARD;
        }
        if (day) {
            return overPhoto ? LIGHT_CARD_OVER_PHOTO : LIGHT_CARD;
        }
        return overPhoto ? NIGHT_GLASS_CARD_OVER_PHOTO : NIGHT_GLASS_CARD;
    }

    static int glassTileFill(boolean day, boolean primary, boolean glassEnabled) {
        if (!glassEnabled) {
            if (day) return primary ? LIGHT_PRIMARY_TILE_SOLID : LIGHT_TILE_SOLID;
            return primary ? DARK_PRIMARY_TILE : DARK_TILE;
        }
        if (day) {
            return primary ? LIGHT_PRIMARY_TILE : LIGHT_TILE;
        }
        return primary ? NIGHT_GLASS_PRIMARY_TILE : NIGHT_GLASS_TILE;
    }

    /**
     * Pure JVM-testable floating bar / header frosted glass tint color.
     * Uses lower opacity when hardware {@link RenderEffect} backdrop blur is active on API 31+
     * so blurred scrolling content shows through vividly, and higher opacity on API 28-30 fallback.
     */
    static int glassChromeFill(ThemeStyles.Palette palette, boolean glassEnabled, boolean liveBlurActive) {
        boolean day = isDayPalette(palette);
        if (!glassEnabled) {
            return day ? 0xF5F6F8FC : 0xF2151922;
        }
        if (day) {
            return liveBlurActive ? 0x63F5F8FE : 0xDCF5F8FE;
        }
        if (palette == null) {
            return liveBlurActive ? 0x68141924 : 0xD6141924;
        }
        return liveBlurActive ? 0x6110192B : 0xD4121B2E;
    }

    static int glassChromeStroke(ThemeStyles.Palette palette, boolean glassEnabled) {
        if (!glassEnabled) {
            return 0;
        }
        boolean day = isDayPalette(palette);
        return day ? 0x82FFFFFF : 0x1EFFFFFF;
    }

    static int headerHairlineDividerColor(ThemeStyles.Palette palette) {
        return isDayPalette(palette) ? 0x10111827 : 0x14FFFFFF;
    }

    static int blendArgb(int from, int to, float fraction) {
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
     * Resolves a backdrop/overlay view dimension without allowing {@link View.MeasureSpec#AT_MOST}
     * (from a {@code WRAP_CONTENT} parent) to greedily expand to full-screen {@code specSize}.
     */
    static int resolveBackdropDimension(int specMode, int specSize, int minSize) {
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

    /**
     * Top header foreground color (ink or muted) that smoothly transitions from light photo-scrim
     * ink to crisp dark Day ink as the frosted-white Day header bar fades in on downward scroll.
     */
    static int headerForegroundColor(
            boolean muted,
            ThemeStyles.Palette palette,
            boolean photoScrimActive,
            float collapseFraction) {
        ThemeStyles.Palette resolved = paletteFor(palette);
        int normal = muted ? resolved.muted() : resolved.ink();
        if (!photoScrimActive || palette == null) {
            return normal;
        }
        int overPhotoLight = muted ? 0xE6F3F8FC : 0xFFF5F8FC;
        if (!isDayPalette(palette)) {
            return overPhotoLight;
        }
        return blendArgb(overPhotoLight, normal, collapseFraction);
    }

    static int headerCapsuleFillColor(
            ThemeStyles.Palette palette,
            boolean photoScrimActive,
            boolean glassEnabled,
            float collapseFraction) {
        if (photoScrimActive && palette != null) {
            if (isDayPalette(palette)) {
                return blendArgb(0x2AFFFFFF, 0x14111827, collapseFraction);
            }
            return 0x2AFFFFFF;
        }
        if (palette == null) {
            return DARK_CARD;
        }
        return glassCardFill(isDayPalette(palette), false, glassEnabled);
    }

    static int headerCapsuleStrokeColor(
            ThemeStyles.Palette palette,
            boolean photoScrimActive,
            boolean glassEnabled,
            float collapseFraction) {
        if (photoScrimActive && palette != null) {
            if (!glassEnabled) {
                return 0;
            }
            if (isDayPalette(palette)) {
                return blendArgb(0x36FFFFFF, 0x00FFFFFF, collapseFraction);
            }
            return 0x22FFFFFF;
        }
        return 0;
    }

    static boolean shouldUseLightStatusBarIcons(
            ThemeStyles.Palette palette,
            boolean solidPage,
            boolean photoScrimActive,
            float collapseFraction) {
        if (!isDayPalette(palette)) {
            return false;
        }
        return solidPage || !photoScrimActive || collapseFraction >= 0.45f;
    }

    static int rippleFor(ThemeStyles.Palette themePalette) {
        ThemeStyles.Palette resolved = paletteFor(themePalette);
        return (resolved.accent() & 0x00FFFFFF) | 0x26000000;
    }

    static int upgradedCardRadiusDp(int requestedDp) {
        if (requestedDp >= 18) return 23;
        if (requestedDp == 16) return 20;
        if (requestedDp == 14) return 18;
        return requestedDp;
    }

    /**
     * Pure JVM-testable normalized top-bar scroll collapse progress in {@code [0f, 1f]}.
     */
    static float headerCollapseFraction(int scrollY, int collapseRangePx) {
        if (scrollY <= 0 || collapseRangePx <= 0) return 0f;
        if (scrollY >= collapseRangePx) return 1f;
        return scrollY / (float) collapseRangePx;
    }

    /**
     * Pure JVM-testable HyperOS pinned header title scale factor ({@code 1.0f -> 0.90f}).
     */
    static float headerTitleScale(float collapseFraction) {
        float clamped = Math.max(0f, Math.min(1f, collapseFraction));
        return 1.0f - 0.10f * clamped;
    }

    /**
     * Pure JVM-testable clamped corner radius for G2 squircle geometry.
     */
    static float clampedCornerRadius(float width, float height, float requestedRadiusPx) {
        if (width <= 0f || height <= 0f || requestedRadiusPx <= 0f) {
            return 0f;
        }
        return Math.min(requestedRadiusPx, Math.min(width, height) / 2f);
    }

    /**
     * Pure JVM-testable cubic Bézier handle offset approximating G2 continuous curvature.
     */
    static float controlArmOffset(float clampedRadiusPx) {
        return Math.max(0f, clampedRadiusPx * SMOOTHNESS_FACTOR);
    }

    /**
     * Populates {@code out} with a closed G2-approximated superellipse squircle path.
     */
    static void buildSquirclePath(Path out, float left, float top, float right, float bottom, float radiusPx) {
        out.reset();
        float w = right - left;
        float h = bottom - top;
        if (w <= 0f || h <= 0f) return;
        float cr = clampedCornerRadius(w, h, radiusPx);
        if (cr <= 0.5f) {
            out.addRect(left, top, right, bottom, Path.Direction.CW);
            return;
        }
        float k = controlArmOffset(cr);
        out.moveTo(left, top + cr);
        out.cubicTo(left, top + cr - k, left + cr - k, top, left + cr, top);
        out.lineTo(right - cr, top);
        out.cubicTo(right - cr + k, top, right, top + cr - k, right, top + cr);
        out.lineTo(right, bottom - cr);
        out.cubicTo(right, bottom - cr + k, right - cr + k, bottom, right - cr, bottom);
        out.lineTo(left + cr, bottom);
        out.cubicTo(left + cr - k, bottom, left, bottom - cr + k, left, bottom - cr);
        out.close();
    }

    /**
     * Attaches MIUIX {@code 0.965x} spring press feedback without consuming touch events,
     * preserving click, long-click, ripple hotspot, and parent ScrollView interception.
     */
    static void attachSpringPress(View target) {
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

    /**
     * Builds a 46x26dp HyperOS capsule track drawable for {@link android.widget.Switch}.
     */
    static Drawable createSuperSwitchTrack(int checkedColor, int uncheckedColor, float density) {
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

    /**
     * Builds a 26x26dp inset thumb drawable housing a crisp 20x20dp white circular thumb,
     * yielding an exact 20dp horizontal travel inside the 46x26dp capsule track.
     */
    static Drawable createSuperSwitchThumb(float density) {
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
        layer.setLayerInset(0, insetPx, insetPx + Math.max(1, Math.round(0.8f * density)),
                insetPx, Math.max(0, insetPx - Math.max(1, Math.round(0.8f * density))));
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

    /**
     * G2-approximated superellipse squircle drawable supporting stateful fill {@link ColorStateList},
     * top-lit glass specular borders when translucent, and hardware ripple outline clipping.
     */
    static final class SquircleDrawable extends Drawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path fillPath = new Path();
        private final Path strokePath = new Path();
        private final float radiusPx;
        private final float strokeWidthPx;
        private final ColorStateList fillColors;
        private int currentFillColor;
        private final int strokeColor;
        private int alpha = 255;

        SquircleDrawable(int fillColor, int strokeColor, float radiusPx, float strokeWidthPx) {
            this(ColorStateList.valueOf(fillColor), strokeColor, radiusPx, strokeWidthPx);
        }

        SquircleDrawable(ColorStateList fillColors, int strokeColor, float radiusPx, float strokeWidthPx) {
            this.fillColors = fillColors == null ? ColorStateList.valueOf(Color.TRANSPARENT) : fillColors;
            this.strokeColor = strokeColor;
            this.radiusPx = Math.max(0f, radiusPx);
            this.strokeWidthPx = Math.max(0f, strokeWidthPx);
            this.currentFillColor = this.fillColors.getDefaultColor();

            fillPaint.setStyle(Paint.Style.FILL);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(this.strokeWidthPx);
            syncPaintColors();
        }

        private void syncPaintColors() {
            int resolvedFill = applyAlpha(currentFillColor, alpha);
            fillPaint.setColor(resolvedFill);
            Rect bounds = getBounds();
            int baseStroke = applyAlpha(strokeColor, alpha);
            if (strokeWidthPx > 0f
                    && Color.alpha(baseStroke) > 0
                    && Color.alpha(resolvedFill) > 0
                    && Color.alpha(resolvedFill) < 250
                    && bounds.height() > 2) {
                int sAlpha = Color.alpha(baseStroke);
                int topAlpha = Math.min(255, Math.round(sAlpha * 1.48f));
                int bottomAlpha = Math.max(0, Math.round(sAlpha * 0.52f));
                int rgb = baseStroke & 0x00FFFFFF;
                int topColor = rgb | (topAlpha << 24);
                int bottomColor = rgb | (bottomAlpha << 24);
                strokePaint.setColor(Color.WHITE);
                strokePaint.setShader(new LinearGradient(
                        0f, bounds.top, 0f, bounds.bottom,
                        topColor, bottomColor, Shader.TileMode.CLAMP));
            } else {
                strokePaint.setShader(null);
                strokePaint.setColor(baseStroke);
            }
        }

        private static int applyAlpha(int color, int alphaScale) {
            if (color == 0) return 0;
            int baseAlpha = Color.alpha(color);
            int scaled = (baseAlpha * Math.max(0, Math.min(255, alphaScale))) / 255;
            return (color & 0x00FFFFFF) | (scaled << 24);
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            RectF r = new RectF(bounds);
            buildSquirclePath(fillPath, r.left, r.top, r.right, r.bottom, radiusPx);
            if (strokeWidthPx > 0f && Color.alpha(strokeColor) > 0) {
                float half = strokeWidthPx / 2f;
                buildSquirclePath(
                        strokePath,
                        r.left + half,
                        r.top + half,
                        r.right - half,
                        r.bottom - half,
                        Math.max(0f, radiusPx - half));
            } else {
                strokePath.reset();
            }
            syncPaintColors();
        }

        @Override
        public void draw(Canvas canvas) {
            if (Color.alpha(fillPaint.getColor()) > 0) {
                canvas.drawPath(fillPath, fillPaint);
            }
            if (strokeWidthPx > 0f
                    && (strokePaint.getShader() != null || Color.alpha(strokePaint.getColor()) > 0)
                    && !strokePath.isEmpty()) {
                canvas.drawPath(strokePath, strokePaint);
            }
        }

        @Override
        public void getOutline(Outline outline) {
            Rect b = getBounds();
            if (b.isEmpty()) {
                outline.setRect(0, 0, 0, 0);
                return;
            }
            if (Build.VERSION.SDK_INT >= 30 && !fillPath.isEmpty()) {
                outline.setPath(fillPath);
            } else {
                float cr = clampedCornerRadius(b.width(), b.height(), radiusPx);
                outline.setRoundRect(b, cr);
            }
            outline.setAlpha(Color.alpha(fillPaint.getColor()) / 255f);
        }

        @Override
        public boolean isStateful() {
            return fillColors != null && fillColors.isStateful();
        }

        @Override
        protected boolean onStateChange(int[] state) {
            if (fillColors == null) return false;
            int next = fillColors.getColorForState(state, fillColors.getDefaultColor());
            if (next != currentFillColor) {
                currentFillColor = next;
                syncPaintColors();
                invalidateSelf();
                return true;
            }
            return false;
        }

        @Override
        public void setAlpha(int alpha) {
            if (this.alpha != alpha) {
                this.alpha = alpha;
                syncPaintColors();
                invalidateSelf();
            }
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
            strokePaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /**
     * Zero-bitmap pure-Java HyperOS Aurora Glass backdrop rendering multi-radial ambient light blooms
     * over a full-bleed opaque gradient base (matching the MIUIX v0.8.5 interactive design spec).
     */
    static final class AuroraGlassBackdropDrawable extends Drawable {
        private final boolean day;
        private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint primaryBloomPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint secondaryBloomPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint lowerBloomPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

        AuroraGlassBackdropDrawable(boolean day) {
            this.day = day;
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            float w = Math.max(1f, bounds.width());
            float h = Math.max(1f, bounds.height());
            float span = Math.max(w, h);

            int[] baseStops = day
                    ? new int[]{0xFFE8F0FC, 0xFFF3F6FC, 0xFFE5EEF9}
                    : new int[]{0xFF0D172A, 0xFF080E1B, 0xFF050811};
            basePaint.setShader(new LinearGradient(
                    bounds.left, bounds.top, bounds.left, bounds.bottom,
                    baseStops, new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));

            int[] topBlueBloom = day
                    ? new int[]{0x38256FF0, 0x16256FF0, 0x00256FF0}
                    : new int[]{0x593482FF, 0x223482FF, 0x003482FF};
            primaryBloomPaint.setShader(new RadialGradient(
                    bounds.left + w * 0.15f,
                    bounds.top + h * 0.09f,
                    Math.max(16f, span * 0.56f),
                    topBlueBloom, new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));

            int[] rightCyanBloom = day
                    ? new int[]{0x2E0EA5E9, 0x1014B8A6, 0x0014B8A6}
                    : new int[]{0x4018B777, 0x1714B8A6, 0x0018B777};
            secondaryBloomPaint.setShader(new RadialGradient(
                    bounds.left + w * 0.88f,
                    bounds.top + h * 0.24f,
                    Math.max(16f, span * 0.50f),
                    rightCyanBloom, new float[]{0f, 0.50f, 1f}, Shader.TileMode.CLAMP));

            int[] lowerIndigoBloom = day
                    ? new int[]{0x243B82F6, 0x0C3B82F6, 0x003B82F6}
                    : new int[]{0x324D94FF, 0x124D94FF, 0x004D94FF};
            lowerBloomPaint.setShader(new RadialGradient(
                    bounds.left + w * 0.50f,
                    bounds.top + h * 0.80f,
                    Math.max(16f, span * 0.58f),
                    lowerIndigoBloom, new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            canvas.drawRect(b, basePaint);
            canvas.drawRect(b, primaryBloomPaint);
            canvas.drawRect(b, secondaryBloomPaint);
            canvas.drawRect(b, lowerBloomPaint);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter colorFilter) {}

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.OPAQUE;
        }
    }

    /**
     * Hardware-accelerated live backdrop frosted-glass view on Android 12+ (API 31+).
     *
     * <p>Applies {@link RenderEffect#createBlurEffect} strictly to this background layer while
     * rendering the underlying {@code sourceView} translated into local coordinates, keeping
     * sibling foreground icons, pills, and typography razor-sharp and consuming zero idle CPU/GPU.
     */
    /**
     * Content-anchored frosted-glass bar container whose height is determined exclusively by its
     * foreground {@code anchorContentView} (never inflating backdrop/tint overlay layers to full screen).
     */
    static final class AnchoredGlassBarHost extends FrameLayout {
        private View anchorContentView;

        AnchoredGlassBarHost(Context context) {
            super(context);
            setClipChildren(true);
            setClipToPadding(true);
            setOutlineProvider(ViewOutlineProvider.BOUNDS);
            setClipToOutline(true);
        }

        void setAnchorContentView(View anchorContentView) {
            this.anchorContentView = anchorContentView;
            requestLayout();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            View anchor = anchorContentView;
            if (anchor == null || anchor.getParent() != this || anchor.getVisibility() == GONE) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
                return;
            }
            measureChildWithMargins(anchor, widthMeasureSpec, 0, heightMeasureSpec, 0);
            LayoutParams anchorLp = (LayoutParams) anchor.getLayoutParams();
            int contentW = Math.max(0, anchor.getMeasuredWidth() + anchorLp.leftMargin + anchorLp.rightMargin
                    + getPaddingLeft() + getPaddingRight());
            int contentH = Math.max(0, anchor.getMeasuredHeight() + anchorLp.topMargin + anchorLp.bottomMargin
                    + getPaddingTop() + getPaddingBottom());

            int resolvedW = resolveSize(contentW, widthMeasureSpec);
            int resolvedH = resolveSize(contentH, heightMeasureSpec);
            int exactW = Math.max(0, resolvedW - getPaddingLeft() - getPaddingRight());
            int exactH = Math.max(0, resolvedH - getPaddingTop() - getPaddingBottom());
            int childWSpec = MeasureSpec.makeMeasureSpec(exactW, MeasureSpec.EXACTLY);
            int childHSpec = MeasureSpec.makeMeasureSpec(exactH, MeasureSpec.EXACTLY);

            for (int i = 0, count = getChildCount(); i < count; i++) {
                View child = getChildAt(i);
                if (child == anchor || child.getVisibility() == GONE) continue;
                child.measure(childWSpec, childHSpec);
            }
            setMeasuredDimension(resolvedW, resolvedH);
        }
    }

    static final class BackdropBlurView extends View {
        private static final ThreadLocal<Boolean> CAPTURING_BACKDROP =
                ThreadLocal.withInitial(() -> Boolean.FALSE);

        static boolean isCapturingBackdrop() {
            return Boolean.TRUE.equals(CAPTURING_BACKDROP.get());
        }

        private final float blurRadiusPx;
        private final float cornerRadiusPx;
        private final int[] myLoc = new int[2];
        private final int[] srcLoc = new int[2];
        private View sourceView;
        private boolean blurEnabled = true;
        private int fallbackBaseColor = NIGHT_GLASS_BG;
        private boolean capturing;

        BackdropBlurView(Context context, float blurRadiusPx, float cornerRadiusPx) {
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
                        float cr = clampedCornerRadius(w, h, BackdropBlurView.this.cornerRadiusPx);
                        outline.setRoundRect(0, 0, w, h, cr);
                    } else {
                        outline.setRect(0, 0, w, h);
                    }
                }
            });
            setClipToOutline(true);
            syncRenderEffect();
        }

        void setSourceView(View sourceView) {
            if (this.sourceView == sourceView) return;
            this.sourceView = sourceView;
            syncRenderEffect();
        }

        void setBlurEnabled(boolean enabled) {
            if (this.blurEnabled == enabled) return;
            this.blurEnabled = enabled;
            syncRenderEffect();
        }

        void setFallbackBaseColor(int color) {
            if (this.fallbackBaseColor == color) return;
            this.fallbackBaseColor = color;
            if (isLiveBlurActive()) {
                invalidate();
            }
        }

        boolean isLiveBlurActive() {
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
}
