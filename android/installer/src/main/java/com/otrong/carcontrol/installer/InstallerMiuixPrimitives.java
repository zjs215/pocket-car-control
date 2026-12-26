package com.otrong.carcontrol.installer;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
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
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;

/**
 * Pure-Java Xiaomi HyperOS / MIUIX visual primitives for {@code 车控安装助手}, aligned with
 * {@code 口袋车控} ({@code MiuixUiPrimitives} + {@code PhoneUiKit} + PR #442 zero-inner-border
 * tonal elevation).
 *
 * <p>Zero Kotlin, zero Compose, zero external UI dependencies: provides Day/Night/System adaptive
 * HyperBlue palettes, G2-approximated superellipse ({@code k = 0.62r}) drawables with top-lit
 * glass specular rims on outer cards only, 46x26dp HyperOS {@code SuperSwitch} drawables, Aurora
 * Glass ambient backdrops, hardware {@link RenderEffect} live frosted-glass {@link BackdropBlurView}
 * on API 31+, and non-intercepting {@code 0.965x} spring press feedback.
 */
final class InstallerMiuixPrimitives {
    static final float SMOOTHNESS_FACTOR = 0.62f;
    static final String PREF_THEME_MODE = "installer.themeMode.v1";
    static final String PREF_GLASS_EFFECT = "installer.miuixGlass.v1";

    // HyperOS Accent & Semantic Tokens (aligned with Pocket Car Control PR #442)
    static final int HYPER_BLUE_DAY = 0xFF256FF0;
    static final int HYPER_BLUE_DARK = 0xFF4D94FF;
    static final int HYPER_BLUE_NIGHT_GLASS = 0xFF599CFF;

    static final int SUCCESS_DAY = 0xFF129A66;
    static final int SUCCESS_NIGHT = 0xFF2CC98D;
    static final int WARNING_DAY = 0xFFB45309;
    static final int WARNING_NIGHT = 0xFFF59E0B;
    static final int DANGER_DAY = 0xFFDC2626;
    static final int DANGER_NIGHT = 0xFFF87171;

    // HyperOS Light / Day Glass & Solid Tokens
    static final int LIGHT_BG = 0xFFEEF3FB;
    static final int LIGHT_CARD = 0xC6FFFFFF;
    static final int LIGHT_CARD_SOLID = 0xFFFFFFFF;
    static final int LIGHT_TILE = 0xAAE3EBF7;
    static final int LIGHT_TILE_SOLID = 0xFFEFF3F9;
    static final int LIGHT_PRIMARY_TILE = 0xCCD6E6FF;
    static final int LIGHT_PRIMARY_TILE_SOLID = 0xFFDCE9FF;
    static final int LIGHT_SUCCESS_TILE = 0x24129A66;
    static final int LIGHT_WARNING_TILE = 0x22D97706;
    static final int LIGHT_INK = 0xFF11141C;
    static final int LIGHT_MUTED = 0xFF5B6577;
    static final int LIGHT_GLASS_STROKE = 0x72FFFFFF;
    static final int LIGHT_SWITCH_OFF = 0xFFCFD7E4;
    static final int LIGHT_DISABLED_BTN = 0xFFD8E0EC;

    // HyperOS Night Glass & Pure Dark Tokens
    static final int NIGHT_GLASS_BG = 0xFF09101E;
    static final int DARK_BG = 0xFF0A0C11;
    static final int NIGHT_GLASS_CARD = 0xAD152036;
    static final int DARK_CARD = 0xFF161922;
    static final int NIGHT_GLASS_TILE = 0x9423304A;
    static final int DARK_TILE = 0xFF222633;
    static final int NIGHT_GLASS_PRIMARY_TILE = 0xB81E3C70;
    static final int DARK_PRIMARY_TILE = 0xFF1B3057;
    static final int NIGHT_SUCCESS_TILE = 0x2E2CC98D;
    static final int NIGHT_WARNING_TILE = 0x2EF59E0B;
    static final int NIGHT_GLASS_INK = 0xFFF4F7FC;
    static final int DARK_INK = 0xFFF3F5F9;
    static final int NIGHT_GLASS_MUTED = 0xFFA2B0C6;
    static final int DARK_MUTED = 0xFF8F98A8;
    static final int NIGHT_GLASS_STROKE = 0x1AFFFFFF;
    static final int DARK_SWITCH_OFF = 0xFF363C4A;
    static final int DARK_DISABLED_BTN = 0xFF293246;

    enum ThemeMode {
        SYSTEM("system"),
        DAY("day"),
        NIGHT("night");

        final String key;

        ThemeMode(String key) {
            this.key = key;
        }

        static ThemeMode fromKey(String raw) {
            if (raw == null) return SYSTEM;
            String trimmed = raw.trim();
            for (ThemeMode candidate : values()) {
                if (candidate.key.equalsIgnoreCase(trimmed)) {
                    return candidate;
                }
            }
            return SYSTEM;
        }
    }

    record Palette(
            boolean day,
            boolean glassEnabled,
            int bg,
            int card,
            int tile,
            int primaryTile,
            int successTile,
            int warningTile,
            int ink,
            int muted,
            int accent,
            int success,
            int warning,
            int danger,
            int outerCardStroke,
            int innerTileStroke,
            int switchOff,
            int disabledButtonFill) {}

    private InstallerMiuixPrimitives() {}

    static ThemeMode loadThemeMode(SharedPreferences prefs) {
        if (prefs == null) return ThemeMode.SYSTEM;
        return ThemeMode.fromKey(prefs.getString(PREF_THEME_MODE, ThemeMode.SYSTEM.key));
    }

    static void saveThemeMode(SharedPreferences prefs, ThemeMode mode) {
        if (prefs == null || mode == null) return;
        prefs.edit().putString(PREF_THEME_MODE, mode.key).apply();
    }

    static ThemeMode nextThemeMode(ThemeMode current) {
        if (current == null || current == ThemeMode.SYSTEM) return ThemeMode.DAY;
        if (current == ThemeMode.DAY) return ThemeMode.NIGHT;
        return ThemeMode.SYSTEM;
    }

    static boolean isGlassEnabled(SharedPreferences prefs) {
        return prefs == null || prefs.getBoolean(PREF_GLASS_EFFECT, true);
    }

    static boolean resolveIsDay(ThemeMode mode, int uiModeConfig) {
        if (mode == ThemeMode.DAY) return true;
        if (mode == ThemeMode.NIGHT) return false;
        int nightBits = uiModeConfig & Configuration.UI_MODE_NIGHT_MASK;
        return nightBits != Configuration.UI_MODE_NIGHT_YES;
    }

    /**
     * Resolves the active HyperOS palette enforcing PR #442 tonal elevation:
     * outer cards carry a subtle top-lit glass rim only when glass is active,
     * while {@code innerTileStroke} is strictly {@code 0} (zero nested borders).
     */
    static Palette paletteFor(boolean day, boolean glassEnabled) {
        if (day) {
            return new Palette(
                    true,
                    glassEnabled,
                    LIGHT_BG,
                    glassEnabled ? LIGHT_CARD : LIGHT_CARD_SOLID,
                    glassEnabled ? LIGHT_TILE : LIGHT_TILE_SOLID,
                    glassEnabled ? LIGHT_PRIMARY_TILE : LIGHT_PRIMARY_TILE_SOLID,
                    LIGHT_SUCCESS_TILE,
                    LIGHT_WARNING_TILE,
                    LIGHT_INK,
                    LIGHT_MUTED,
                    HYPER_BLUE_DAY,
                    SUCCESS_DAY,
                    WARNING_DAY,
                    DANGER_DAY,
                    glassEnabled ? LIGHT_GLASS_STROKE : 0,
                    0,
                    LIGHT_SWITCH_OFF,
                    LIGHT_DISABLED_BTN);
        }
        return new Palette(
                false,
                glassEnabled,
                glassEnabled ? NIGHT_GLASS_BG : DARK_BG,
                glassEnabled ? NIGHT_GLASS_CARD : DARK_CARD,
                glassEnabled ? NIGHT_GLASS_TILE : DARK_TILE,
                glassEnabled ? NIGHT_GLASS_PRIMARY_TILE : DARK_PRIMARY_TILE,
                NIGHT_SUCCESS_TILE,
                NIGHT_WARNING_TILE,
                glassEnabled ? NIGHT_GLASS_INK : DARK_INK,
                glassEnabled ? NIGHT_GLASS_MUTED : DARK_MUTED,
                glassEnabled ? HYPER_BLUE_NIGHT_GLASS : HYPER_BLUE_DARK,
                SUCCESS_NIGHT,
                WARNING_NIGHT,
                DANGER_NIGHT,
                glassEnabled ? NIGHT_GLASS_STROKE : 0,
                0,
                DARK_SWITCH_OFF,
                DARK_DISABLED_BTN);
    }

    static int rippleColor(Palette palette) {
        int accent = palette == null ? HYPER_BLUE_NIGHT_GLASS : palette.accent();
        return (accent & 0x00FFFFFF) | 0x24000000;
    }

    static int glassChromeFill(boolean day, boolean glassEnabled, boolean liveBlurActive) {
        if (!glassEnabled) {
            return day ? 0xF5F6F8FC : 0xF2151922;
        }
        if (day) {
            return liveBlurActive ? 0x6AF5F8FE : 0xE2F5F8FE;
        }
        return liveBlurActive ? 0x6810192B : 0xDC121B2E;
    }

    static int glassChromeStroke(boolean day, boolean glassEnabled) {
        if (!glassEnabled) return 0;
        return day ? 0x82FFFFFF : 0x1EFFFFFF;
    }

    static int headerHairlineDividerColor(boolean day) {
        return day ? 0x12111827 : 0x16FFFFFF;
    }

    static float headerCollapseFraction(int scrollY, int collapseRangePx) {
        if (scrollY <= 0 || collapseRangePx <= 0) return 0f;
        if (scrollY >= collapseRangePx) return 1f;
        return scrollY / (float) collapseRangePx;
    }

    static float headerTitleScale(float collapseFraction) {
        float clamped = Math.max(0f, Math.min(1f, collapseFraction));
        return 1.0f - 0.10f * clamped;
    }

    static int interpolateScrollY(int phoneScrollY, int wearScrollY, float deckPosition) {
        float t = Math.max(0f, Math.min(1f, deckPosition));
        return Math.max(0, Math.round(phoneScrollY + (wearScrollY - phoneScrollY) * t));
    }

    static int blendArgb(int fromColor, int toColor, float fraction) {
        float t = Math.max(0f, Math.min(1f, fraction));
        int a1 = (fromColor >>> 24) & 0xFF;
        int r1 = (fromColor >>> 16) & 0xFF;
        int g1 = (fromColor >>> 8) & 0xFF;
        int b1 = fromColor & 0xFF;
        int a2 = (toColor >>> 24) & 0xFF;
        int r2 = (toColor >>> 16) & 0xFF;
        int g2 = (toColor >>> 8) & 0xFF;
        int b2 = toColor & 0xFF;
        int a = Math.round(a1 + (a2 - a1) * t);
        int r = Math.round(r1 + (r2 - r1) * t);
        int g = Math.round(g1 + (g2 - g1) * t);
        int b = Math.round(b1 + (b2 - b1) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    static float clampedCornerRadius(float width, float height, float requestedRadiusPx) {
        if (width <= 0f || height <= 0f || requestedRadiusPx <= 0f) {
            return 0f;
        }
        return Math.min(requestedRadiusPx, Math.min(width, height) / 2f);
    }

    static float controlArmOffset(float clampedRadiusPx) {
        return Math.max(0f, clampedRadiusPx * SMOOTHNESS_FACTOR);
    }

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

    static boolean canApplyWindowBarAppearance(boolean hasWindow, boolean hasDecorView) {
        return hasWindow && hasDecorView;
    }

    @SuppressWarnings("deprecation")
    static void applySystemBarAppearance(Activity activity, Palette palette) {
        if (activity == null || palette == null) return;
        Window window = activity.getWindow();
        // Guard against Xiaomi HyperOS MiuiPhoneWindow cold-launch crash (PR #346):
        // never call getInsetsController() or touch DecorView before setContentView attaches DecorView.
        if (window == null || window.peekDecorView() == null) return;
        boolean day = palette.day();
        try {
            int barColor = Build.VERSION.SDK_INT >= 30 ? Color.TRANSPARENT : palette.bg();
            window.setStatusBarColor(barColor);
            window.setNavigationBarColor(barColor);
            if (Build.VERSION.SDK_INT >= 29) {
                window.setStatusBarContrastEnforced(false);
                window.setNavigationBarContrastEnforced(false);
            }
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController controller = window.getInsetsController();
                if (controller != null) {
                    int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    controller.setSystemBarsAppearance(day ? mask : 0, mask);
                }
            } else {
                View decor = window.peekDecorView();
                if (decor != null) {
                    int flags = decor.getSystemUiVisibility();
                    if (day) {
                        flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    } else {
                        flags &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
                    }
                    decor.setSystemUiVisibility(flags);
                }
            }
        } catch (Throwable ignored) {
            // Best-effort system bar appearance on custom OEM Window implementations.
        }
    }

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
                    ? new int[]{0x280EA5E9, 0x0E3B82F6, 0x003B82F6}
                    : new int[]{0x38256FF0, 0x150EA5E9, 0x000EA5E9};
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
            if (w <= 0 || h <= 0 || sourceView.getWidth() <= 0 || sourceView.getHeight() <= 0) {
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
                // Fallback gracefully to translucent glass tint layer above.
            } finally {
                canvas.restoreToCount(save);
                capturing = false;
                CAPTURING_BACKDROP.set(Boolean.FALSE);
            }
        }
    }
}
