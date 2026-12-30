package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;
import com.otrong.carcontrol.handheld.SuperSwitchDrawables;

/**
 * Shared MIUIX (Xiaomi HyperOS) palette constants, frosted-glass state coordinator, and theme-bound
 * pure-Java View builders for phone home and settings controllers.
 */
final class PhoneUiKit {
    static final int BG = MiuixUiPrimitives.DARK_BG;
    static final int PANEL = MiuixUiPrimitives.DARK_CARD;
    static final int CONTROL = MiuixUiPrimitives.DARK_TILE;
    static final int PRIMARY_CONTROL = MiuixUiPrimitives.DARK_PRIMARY_TILE;
    static final int INK = MiuixUiPrimitives.DARK_INK;
    static final int MUTED = MiuixUiPrimitives.DARK_MUTED;
    static final int MINT = MiuixUiPrimitives.HYPER_BLUE_DARK;
    static final int[][] BUTTON_STATES = {{-android.R.attr.state_enabled}, {android.R.attr.state_activated}, {}};

    private static volatile boolean activeGlassEffectEnabled = true;
    private static volatile boolean activePhotoScrim = false;

    private final Activity activity;
    private final ThemeStyles themeStyles;
    private boolean glassEffectEnabled = true;
    private boolean photoScrimActive = false;

    PhoneUiKit(Activity activity, ThemeStyles themeStyles) {
        this.activity = activity;
        this.themeStyles = themeStyles;
    }

    ThemeStyles themeStyles() {
        return themeStyles;
    }

    boolean isGlassEffectEnabled() {
        return glassEffectEnabled;
    }

    boolean isPhotoScrimActive() {
        return photoScrimActive;
    }

    static boolean isGlobalGlassEffectEnabled() {
        return activeGlassEffectEnabled;
    }

    static boolean isGlobalPhotoScrimActive() {
        return activePhotoScrim;
    }

    /**
     * Synchronizes whether MIUIX frosted-glass rendering and scenic-photo top scrim are active.
     *
     * @return {@code true} if either flag changed and bound views should re-evaluate.
     */
    boolean updateBackdropState(boolean glassEnabled, boolean overPhotoWallpaper) {
        boolean changed = (this.glassEffectEnabled != glassEnabled)
                || (this.photoScrimActive != overPhotoWallpaper);
        this.glassEffectEnabled = glassEnabled;
        this.photoScrimActive = overPhotoWallpaper;
        activeGlassEffectEnabled = glassEnabled;
        activePhotoScrim = overPhotoWallpaper;
        return changed;
    }

    int dp(int size) {
        return Math.round(activity.getResources().getDisplayMetrics().density * size);
    }

    LinearLayout column() {
        LinearLayout value = new LinearLayout(activity);
        value.setOrientation(LinearLayout.VERTICAL);
        return value;
    }

    LinearLayout row() {
        LinearLayout value = new LinearLayout(activity);
        value.setGravity(Gravity.CENTER_VERTICAL);
        return value;
    }

    LinearLayout panel() {
        LinearLayout value = column();
        value.setPadding(dp(16), dp(15), dp(16), dp(16));
        themeStyles.bind(value, (target, palette) -> target.setBackground(
                squircle(surfaceColor(PANEL, palette), panelStrokeColor(palette), 23)));
        return value;
    }

    void add(LinearLayout parent, View child, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        parent.addView(child, params);
    }

    TextView text(String value, int size, int color, boolean strong) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        themeStyles.bind(view, (target, palette) -> ((TextView) target).setTextColor(foreground(color, palette)));
        if (strong) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    TextView photoText(String value, int size, int color, boolean strong) {
        TextView view = text(value, size, color, strong);
        themeStyles.bind(view, (target, palette) -> {
            if (photoScrimActive && palette != null) {
                ((TextView) target).setTextColor(color == MINT ? 0xFF8AB8FF : 0xFFF5F8FC);
            } else {
                ((TextView) target).setTextColor(foreground(color, palette));
            }
        });
        return view;
    }

    Button button(String title, Runnable clicked) {
        return button(title, clicked, false);
    }

    Button button(String title, Runnable clicked, boolean quiet) {
        Button button = new Button(activity);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextSize(quiet ? 13 : 14);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setMinHeight(dp(45));
        button.setMinimumHeight(dp(45));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        int horizontal = dp(quiet ? 9 : 14);
        button.setPadding(horizontal, dp(6), horizontal, dp(6));
        button.setStateListAnimator(null);
        button.setElevation(0f);
        themeStyles.bind(button, (target, palette) -> {
            if (quiet) {
                ((Button) target).setTextColor(palette == ThemeStyles.DAY
                        ? foreground(INK, palette)
                        : palette == null ? foreground(MUTED, null) : 0xFFE2ECF5);
            } else {
                ((Button) target).setTextColor(new ColorStateList(BUTTON_STATES, new int[]{
                        foreground(0xff81939a, palette), foreground(MINT, palette), foreground(INK, palette)}));
            }
            applyButtonBackground(target, palette, quiet);
        });
        HandheldMotion.attachSpringPress(button);
        button.setOnClickListener(view -> clicked.run());
        return button;
    }

    TextView actionCapsule(String title, Runnable clicked) {
        TextView pill = new TextView(activity);
        pill.setText(title);
        pill.setTextSize(12f);
        pill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pill.setSingleLine(true);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(9), dp(3), dp(8), dp(3));
        pill.setClickable(true);
        pill.setFocusable(true);
        themeStyles.bind(pill, (target, palette) -> {
            boolean day = palette == ThemeStyles.DAY;
            int accent = foreground(MINT, palette);
            int fill = day ? 0x16256FF0 : 0x26599CFF;
            int ripple = day ? 0x26256FF0 : 0x33599CFF;
            ((TextView) target).setTextColor(accent);
            Drawable surface = squircle(fill, 0, 999);
            Drawable mask = squircle(Color.WHITE, 0, 999);
            target.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), surface, mask));
        });
        HandheldMotion.attachSpringPress(pill);
        pill.setOnClickListener(view -> clicked.run());
        return pill;
    }

    ImageButton addHeaderIcon(LinearLayout row, int icon, String label, Runnable clicked) {
        return addHeaderIcon(row, icon, label, clicked, false);
    }

    ImageButton addHeaderIcon(LinearLayout row, int icon, String label, Runnable clicked, boolean overPhoto) {
        ImageButton button = new ImageButton(activity);
        button.setContentDescription(label);
        button.setTooltipText(label);
        button.setImageResource(icon);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setPadding(0, 0, 0, 0);
        button.setStateListAnimator(null);
        button.setElevation(0f);
        themeStyles.bind(button, (view, palette) -> {
            boolean usePhotoOverlay = overPhoto && photoScrimActive && palette != null;
            int tint = usePhotoOverlay ? 0xFFF5F8FC : foreground(INK, palette);
            ((ImageButton) view).setImageTintList(ColorStateList.valueOf(tint));
            applyHeaderCircleBackground(view, palette, usePhotoOverlay);
        });
        HandheldMotion.attachSpringPress(button);
        button.setOnClickListener(view -> clicked.run());
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(dp(40), dp(40));
        bounds.setMarginStart(dp(6));
        row.addView(button, bounds);
        return button;
    }

    private void applyHeaderCircleBackground(View view, ThemeStyles.Palette palette, boolean overPhotoScrim) {
        int fill = overPhotoScrim
                ? 0x2AFFFFFF
                : surfaceColor(CONTROL, palette);
        int stroke = (overPhotoScrim && glassEffectEnabled) ? 0x26FFFFFF : 0;
        int ripple = overPhotoScrim ? 0x33FFFFFF : rippleColor(palette);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(fill);
        if (stroke != 0) {
            circle.setStroke(1, stroke);
        }
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(Color.WHITE);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), circle, mask));
    }

    LinearLayout addSettingsGroup(LinearLayout parent, String label, int top) {
        LinearLayout group = panel();
        TextView heading = text(label, 16, INK, true);
        heading.setAccessibilityHeading(true);
        add(group, heading, 0);
        add(parent, group, top);
        return group;
    }

    TextView addSettingsRow(LinearLayout parent, String label, String summary, Runnable open) {
        LinearLayout item = row();
        item.setMinimumHeight(dp(50));
        item.setPaddingRelative(dp(12), dp(9), dp(12), dp(9));
        themeStyles.bind(item, (view, palette) -> applyButtonBackground(view, palette, false));
        LinearLayout copy = column();
        TextView title = text(label, 15, INK, false);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setGravity(Gravity.START | Gravity.TOP);
        add(copy, title, 0);
        item.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        TextView detail = text(summary, 12, MUTED, false);
        detail.setGravity(Gravity.START | Gravity.TOP);
        add(copy, detail, 2);
        TextView chevron = text("›", 20, MUTED, false);
        chevron.setPaddingRelative(dp(8), 0, 0, 0);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        item.addView(chevron);
        item.setFocusable(true);
        HandheldMotion.attachSpringPress(item);
        item.setOnClickListener(view -> open.run());
        add(parent, item, 8);
        return detail;
    }

    void applyButtonBackground(View view, ThemeStyles.Palette palette, boolean quiet) {
        int ripple = quiet && palette != ThemeStyles.DAY ? 0x26FFFFFF : rippleColor(palette);
        if (quiet) {
            Drawable mask = squircle(Color.WHITE, 0, 15);
            view.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), null, mask));
            return;
        }
        int control = surfaceColor(CONTROL, palette);
        int active = surfaceColor(PRIMARY_CONTROL, palette);
        ColorStateList fillList = new ColorStateList(BUTTON_STATES, new int[]{control, active, control});
        Drawable surface = new SquircleDrawable(fillList, 0, dp(15), 0f);
        Drawable mask = squircle(Color.WHITE, 0, 15);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), surface, mask));
    }

    void bindSurface(View view, int color, int radius) {
        themeStyles.bind(view, (target, palette) -> {
            if (radius <= 0) {
                if (color == BG && glassEffectEnabled && palette != null) {
                    target.setBackground(MiuixUiPrimitives.auroraBackdrop(
                            palette == ThemeStyles.DAY));
                } else {
                    target.setBackgroundColor(surfaceColor(color, palette));
                }
            } else {
                int fill = surfaceColor(color, palette);
                int stroke = color == PANEL && radius >= 18 ? panelStrokeColor(palette) : 0;
                int upgradedRadius = radius == 18 ? 23 : (radius == 12 || radius == 10 ? 15 : radius);
                target.setBackground(squircle(fill, stroke, upgradedRadius));
            }
        });
    }

    Switch styledSwitch(String description) {
        Switch toggle = new Switch(activity);
        toggle.setContentDescription(description);
        toggle.setShowText(false);
        toggle.setSplitTrack(false);
        float density = activity.getResources().getDisplayMetrics().density;
        toggle.setSwitchMinWidth(dp(46));
        toggle.setThumbTextPadding(0);
        toggle.setThumbDrawable(SuperSwitchDrawables.thumb(density));
        toggle.setThumbTintList(null);
        themeStyles.bind(toggle, (view, palette) -> {
            Switch sw = (Switch) view;
            int checkedTrack = foreground(MINT, palette);
            int uncheckedTrack = palette == ThemeStyles.DAY
                    ? MiuixUiPrimitives.LIGHT_SWITCH_OFF
                    : MiuixUiPrimitives.DARK_SWITCH_OFF;
            sw.setTrackDrawable(SuperSwitchDrawables.track(checkedTrack, uncheckedTrack, density));
            sw.setTrackTintList(null);
        });
        return toggle;
    }

    Drawable squircle(int fillColor, int strokeColor, int radiusDp) {
        float strokePx = ((strokeColor >>> 24) & 0xFF) == 0
                ? 0f
                : Math.max(1f, activity.getResources().getDisplayMetrics().density * 0.65f);
        return new SquircleDrawable(fillColor, strokeColor, dp(radiusDp), strokePx);
    }

    GradientDrawable rounded(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    static int rippleColor(ThemeStyles.Palette palette) {
        return (foreground(MINT, palette) & 0x00FFFFFF) | 0x26000000;
    }

    static int panelStrokeColor(ThemeStyles.Palette palette) {
        if (palette == ThemeStyles.DAY) {
            return activeGlassEffectEnabled ? MiuixUiPrimitives.LIGHT_GLASS_STROKE : MiuixUiPrimitives.LIGHT_STROKE;
        }
        if (palette == ThemeStyles.NIGHT) {
            return activeGlassEffectEnabled ? MiuixUiPrimitives.NIGHT_GLASS_STROKE : MiuixUiPrimitives.DARK_STROKE;
        }
        return MiuixUiPrimitives.DARK_STROKE;
    }

    static int foreground(int color, ThemeStyles.Palette palette) {
        if (palette == null) {
            if (color == 0xff81939a) return 0xFF5D6575;
            return color;
        }
        boolean day = palette == ThemeStyles.DAY;
        if (color == MINT) {
            return day ? MiuixUiPrimitives.HYPER_BLUE_DAY : MiuixUiPrimitives.HYPER_BLUE_NIGHT_GLASS;
        }
        if (color == MUTED || color == 0xff81939a) {
            return day ? MiuixUiPrimitives.LIGHT_MUTED : MiuixUiPrimitives.NIGHT_GLASS_MUTED;
        }
        if (color == 0xffffbd69) {
            return day ? 0xFFB45309 : color;
        }
        return day ? MiuixUiPrimitives.LIGHT_INK : MiuixUiPrimitives.NIGHT_GLASS_INK;
    }

    static int surfaceColor(int color, ThemeStyles.Palette palette) {
        if (palette == null) return color;
        boolean day = palette == ThemeStyles.DAY;
        boolean glass = activeGlassEffectEnabled;
        if (color == BG) {
            return day ? MiuixUiPrimitives.LIGHT_BG : MiuixUiPrimitives.NIGHT_GLASS_BG;
        }
        if (color == PANEL) {
            return MiuixUiPrimitives.glassCardFill(day, activePhotoScrim, glass);
        }
        if (color == PRIMARY_CONTROL) {
            return MiuixUiPrimitives.glassTileFill(day, true, glass);
        }
        if (color == 0xff3a3028) {
            return day ? 0xFFFFF3E0 : color;
        }
        return MiuixUiPrimitives.glassTileFill(day, false, glass);
    }
}
