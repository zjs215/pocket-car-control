package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;
import android.graphics.RenderEffect;
import android.graphics.drawable.Drawable;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.AuroraGlassBackdropDrawable;
import com.otrong.carcontrol.handheld.HandheldMotion;

/** Phone theme selection, palettes and color rules for surfaces and headers. */
final class MiuixUiPrimitives {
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
        return HandheldMotion.blendArgb(overPhotoLight, normal, collapseFraction);
    }

    static int headerCapsuleFillColor(
            ThemeStyles.Palette palette,
            boolean photoScrimActive,
            boolean glassEnabled,
            float collapseFraction) {
        if (photoScrimActive && palette != null) {
            if (isDayPalette(palette)) {
                return HandheldMotion.blendArgb(0x2AFFFFFF, 0x14111827, collapseFraction);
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
                return HandheldMotion.blendArgb(0x36FFFFFF, 0x00FFFFFF, collapseFraction);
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

    static Drawable auroraBackdrop(boolean day) {
        return day
                ? new AuroraGlassBackdropDrawable(true, 0x2E0EA5E9, 0x1014B8A6, 0x0014B8A6)
                : new AuroraGlassBackdropDrawable(false, 0x4018B777, 0x1714B8A6, 0x0018B777);
    }
}
