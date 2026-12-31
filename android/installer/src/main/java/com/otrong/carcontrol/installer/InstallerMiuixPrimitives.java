package com.otrong.carcontrol.installer;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;

import com.otrong.carcontrol.handheld.AuroraGlassBackdropDrawable;

/** Installer theme preferences, palette and system bar appearance. */
final class InstallerMiuixPrimitives {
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

    static int interpolateScrollY(int phoneScrollY, int wearScrollY, float deckPosition) {
        float t = Math.max(0f, Math.min(1f, deckPosition));
        return Math.max(0, Math.round(phoneScrollY + (wearScrollY - phoneScrollY) * t));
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

    static Drawable auroraBackdrop(boolean day) {
        return day
                ? new AuroraGlassBackdropDrawable(true, 0x280EA5E9, 0x0E3B82F6, 0x003B82F6)
                : new AuroraGlassBackdropDrawable(false, 0x38256FF0, 0x150EA5E9, 0x000EA5E9);
    }
}
