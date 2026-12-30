package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;

final class LedgerUi {
    static final int DRAWER_FROSTED_FILL_DAY = MiuixUiPrimitives.LIGHT_TILE;
    static final int DRAWER_FROSTED_FILL_NIGHT = MiuixUiPrimitives.NIGHT_GLASS_TILE;
    static final int MEDALLION_IDLE_FILL_DAY = 0x7AD5E0F0;
    static final int MEDALLION_IDLE_FILL_NIGHT = 0x5E162036;
    static final int CRYSTAL_KEY_FILL_DAY = 0xBCE3ECF8;
    static final int CRYSTAL_KEY_FILL_NIGHT = 0x9426344E;

    enum Tone { INK, MUTED, ACCENT, CHARGE, DANGER }
    enum Action { NORMAL, PRIMARY, SELECTABLE, QUIET, DANGER }

    final Activity activity;
    final ThemeStyles theme;
    final ThemeDialogs dialogs;
    private ThemeStyles.Palette trackedPalette;

    LedgerUi(Activity activity, ThemeStyles theme, ThemeDialogs dialogs) {
        this.activity = activity;
        this.theme = theme;
        this.dialogs = dialogs;
        theme.bind(new View(activity), (target, palette) -> trackedPalette = palette);
    }

    ThemeStyles.Palette currentPalette() {
        return trackedPalette;
    }

    float density() {
        return activity.getResources().getDisplayMetrics().density;
    }

    int dp(float value) {
        return Math.round(value * density());
    }

    boolean isDrawerGlassEnabled() {
        return PhoneUiKit.isGlobalGlassEffectEnabled() && dialogs.isMiuixGlassBlurEnabled();
    }

    static int resolveDrawerFrostedFill(boolean day, boolean glassEnabled, int solidControlColor) {
        if (!glassEnabled) {
            return solidControlColor | 0xFF000000;
        }
        return day ? DRAWER_FROSTED_FILL_DAY : DRAWER_FROSTED_FILL_NIGHT;
    }

    /**
     * Inner controls (chips, buttons, tiles, inputs, spec cards) nested inside an already-framed
     * card or bottom sheet are strictly borderless, relying on HyperOS tonal surface contrast
     * (matching {@link PhoneUiKit#applyButtonBackground} and {@link PhoneCockpitCard}).
     */
    static int resolveDrawerFrostedStroke(boolean day, boolean glassEnabled, int solidBorderColor) {
        return 0;
    }

    static int resolveBottomSheetStroke(boolean day, boolean glassEnabled) {
        if (!glassEnabled) {
            return day ? MiuixUiPrimitives.LIGHT_STROKE : MiuixUiPrimitives.DARK_STROKE;
        }
        return day ? MiuixUiPrimitives.LIGHT_GLASS_STROKE : MiuixUiPrimitives.NIGHT_GLASS_STROKE;
    }

    static int resolvePanelFill(boolean day, boolean highlight, boolean glassEnabled, boolean overPhoto) {
        return MiuixUiPrimitives.glassCardFill(day, overPhoto, glassEnabled);
    }

    static int resolvePanelStroke(boolean day, boolean highlight, boolean glassEnabled, boolean overPhoto) {
        if (!glassEnabled) {
            return day ? MiuixUiPrimitives.LIGHT_STROKE : MiuixUiPrimitives.DARK_STROKE;
        }
        return day
                ? (overPhoto ? 0x82FFFFFF : MiuixUiPrimitives.LIGHT_GLASS_STROKE)
                : (overPhoto ? 0x22FFFFFF : MiuixUiPrimitives.NIGHT_GLASS_STROKE);
    }

    static int resolveInsetTileFill(boolean day, boolean glassEnabled) {
        return MiuixUiPrimitives.glassTileFill(day, false, glassEnabled);
    }

    static int resolveFocusStrokeColor(int accentColor, boolean day) {
        return withAlpha(accentColor, day ? 0x32 : 0x3E);
    }

    static float resolvePodStrokeWidthPx(boolean auroraMode, boolean emphasized, float density) {
        if (!auroraMode || !emphasized) {
            return 0f;
        }
        return Math.max(1f, density * 0.68f);
    }

    static int resolveUnselectedCategoryIconTint(int mutedColor, int categoryColor, boolean day) {
        return HandheldMotion.blendArgb(mutedColor, categoryColor, day ? 0.34f : 0.38f);
    }

    static int resolveCrystalKeyFill(boolean day, boolean glassEnabled, int solidControlColor) {
        if (!glassEnabled) {
            return solidControlColor | 0xFF000000;
        }
        return day ? CRYSTAL_KEY_FILL_DAY : CRYSTAL_KEY_FILL_NIGHT;
    }

    static int resolveCrystalKeyStroke(boolean day, boolean glassEnabled, int solidBorderColor) {
        return 0;
    }

    static int[] resolveAccentJewelGradient(boolean day) {
        if (day) {
            return new int[]{0xFF3B82F6, MiuixUiPrimitives.HYPER_BLUE_DAY};
        }
        return new int[]{MiuixUiPrimitives.HYPER_BLUE_NIGHT_GLASS, 0xFF2B6FE8};
    }

    static int[] resolveCategoryJewelGradient(LedgerEntry.Category category, boolean day) {
        if (category == null) {
            return resolveAccentJewelGradient(day);
        }
        int jewelCore = HandheldMotion.blendArgb(category.dayColor, category.barColor, day ? 0.16f : 0.32f);
        int start = HandheldMotion.blendArgb(jewelCore, Color.WHITE, day ? 0.12f : 0.08f);
        int end = HandheldMotion.blendArgb(category.dayColor, 0xFF081120, day ? 0.06f : 0.14f);
        return new int[]{start, end};
    }

    LinearLayout column() {
        LinearLayout result = new LinearLayout(activity);
        result.setOrientation(LinearLayout.VERTICAL);
        return result;
    }

    LinearLayout row() {
        LinearLayout result = new LinearLayout(activity);
        result.setGravity(Gravity.CENTER_VERTICAL);
        return result;
    }

    void add(LinearLayout parent, View view, int top) {
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(-1, -2);
        bounds.topMargin = dp(top);
        parent.addView(view, bounds);
    }

    void weight(LinearLayout row, View view, int gap) {
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(0, -2, 1f);
        bounds.setMarginStart(dp(gap));
        row.addView(view, bounds);
    }

    TextView text(String value, float size, Tone tone, boolean bold) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        theme.bind(view, (target, palette) -> ((TextView) target).setTextColor(color(palette, tone)));
        return view;
    }

    TextView heading(String value, float size) {
        TextView view = text(value, size, Tone.INK, true);
        view.setAccessibilityHeading(true);
        return view;
    }

    Button button(String title, Action type, Runnable click) {
        Button button = new Button(activity);
        button.setText(title);
        button.setTextSize(13.5f);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(46));
        button.setMinimumHeight(dp(46));
        button.setPadding(dp(10), dp(4), dp(10), dp(4));
        button.setStateListAnimator(null);
        if (type == Action.PRIMARY || type == Action.DANGER) {
            button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }
        theme.bind(button, (target, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            ThemeStyles.Palette colors = colors(palette);
            boolean glass = isDrawerGlassEnabled();
            int dangerTint = day ? 0xFFE03A56 : 0xFFFF7288;
            int text = switch (type) {
                case PRIMARY -> Color.WHITE;
                case QUIET -> colors.accent();
                case DANGER -> dangerTint;
                default -> colors.ink();
            };
            if (type == Action.SELECTABLE) {
                ((TextView) target).setTextColor(new ColorStateList(
                        new int[][]{{-android.R.attr.state_enabled}, {android.R.attr.state_activated}, {}},
                        new int[]{colors.muted(), colors.accent(), colors.ink()}));
            } else {
                ((TextView) target).setTextColor(new ColorStateList(
                        new int[][]{{-android.R.attr.state_enabled}, {}},
                        new int[]{colors.muted(), text}));
            }
            int radius = type == Action.SELECTABLE ? 17 : 16;
            int normalFill = switch (type) {
                case PRIMARY -> colors.accent();
                case QUIET -> Color.TRANSPARENT;
                case DANGER -> withAlpha(dangerTint, day ? 0x16 : 0x24);
                default -> resolveDrawerFrostedFill(day, glass, colors.control());
            };
            Drawable normal = type == Action.DANGER && glass
                    ? FrostedGlassPodDrawable.aurora(dangerTint, day, true, false, dp(radius), density())
                    : squircle(normalFill, radius, 0);
            StateListDrawable backgrounds = new StateListDrawable();
            backgrounds.addState(new int[]{-android.R.attr.state_enabled},
                    squircle(resolveDrawerFrostedFill(day, glass, colors.control()), radius, 0));
            if (type == Action.SELECTABLE) {
                backgrounds.addState(new int[]{android.R.attr.state_activated},
                        FrostedGlassPodDrawable.aurora(colors.accent(), day, glass, true, dp(radius), density()));
            }
            backgrounds.addState(new int[0], normal);
            int ripple = type == Action.PRIMARY ? 0x33FFFFFF
                    : type == Action.DANGER ? withAlpha(dangerTint, 0x28)
                    : MiuixUiPrimitives.rippleFor(palette);
            target.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), backgrounds,
                    type == Action.QUIET ? squircle(Color.WHITE, radius, 0) : null));
        });
        HandheldMotion.attachSpringPress(button);
        button.setOnClickListener(view -> click.run());
        return button;
    }

    Button mutedButton(String title, int trailingIconRes, Runnable click) {
        Button button = new Button(activity);
        button.setText(title);
        button.setTextSize(13f);
        button.setAllCaps(false);
        button.setSingleLine(true);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(34));
        button.setMinimumHeight(dp(34));
        button.setPadding(dp(9), dp(3), dp(trailingIconRes != 0 ? 7 : 9), dp(3));
        button.setStateListAnimator(null);
        button.setCompoundDrawablePadding(dp(3));
        theme.bind(button, (target, palette) -> {
            ThemeStyles.Palette colors = colors(palette);
            int muted = colors.muted();
            ((Button) target).setTextColor(muted);
            if (trailingIconRes != 0) {
                Drawable icon = activity.getDrawable(trailingIconRes).mutate();
                int s = dp(13f);
                icon.setBounds(0, 0, s, s);
                icon.setTint(muted);
                ((Button) target).setCompoundDrawablesRelative(null, null, icon, null);
            }
            target.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(withAlpha(muted, 0x20)),
                    null,
                    squircle(Color.WHITE, 14, 0)));
        });
        HandheldMotion.attachSpringPress(button);
        button.setOnClickListener(v -> click.run());
        return button;
    }

    void attachTrailingIcon(Button button, int iconRes, float sizeDp, Tone tone) {
        button.setCompoundDrawablePadding(dp(4));
        theme.bind(button, (target, palette) -> {
            Drawable icon = activity.getDrawable(iconRes).mutate();
            int s = dp(sizeDp);
            icon.setBounds(0, 0, s, s);
            icon.setTint(color(palette, tone));
            ((Button) target).setCompoundDrawablesRelative(null, null, icon, null);
        });
    }

    Button chip(String title, Runnable click) {
        return categoryFilterChip(title, null, click);
    }

    Button categoryFilterChip(String title, LedgerEntry.Category category, Runnable click) {
        Button chip = new Button(activity);
        chip.setText(title);
        chip.setAllCaps(false);
        chip.setSingleLine(true);
        chip.setMinWidth(0);
        chip.setMinimumWidth(0);
        chip.setMinHeight(dp(34));
        chip.setMinimumHeight(dp(34));
        chip.setPadding(dp(category == null ? 15 : 12), dp(4), dp(14), dp(4));
        chip.setTextSize(12.5f);
        chip.setStateListAnimator(null);
        chip.setCompoundDrawablePadding(dp(5));
        theme.bind(chip, (target, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            ThemeStyles.Palette colors = colors(palette);
            boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
            int accent = category != null ? categoryTint(category, palette) : colors.accent();
            ((TextView) target).setTextColor(new ColorStateList(
                    new int[][]{{-android.R.attr.state_enabled}, {android.R.attr.state_activated}, {}},
                    new int[]{colors.muted(), accent, colors.ink()}));

            if (category != null) {
                Drawable icon = activity.getDrawable(categoryIcon(category)).mutate();
                int s = dp(15);
                icon.setBounds(0, 0, s, s);
                int idleIcon = resolveUnselectedCategoryIconTint(colors.muted(), accent, day);
                icon.setTintList(new ColorStateList(
                        new int[][]{{android.R.attr.state_activated}, {}},
                        new int[]{accent, idleIcon}));
                ((Button) target).setCompoundDrawablesRelative(icon, null, null, null);
            }

            int idleFill = resolveDrawerFrostedFill(day, glass, colors.control());
            int idleStroke = resolveDrawerFrostedStroke(day, glass, colors.border());
            Drawable activeBg = FrostedGlassPodDrawable.aurora(accent, day, glass, true, dp(99), density());
            Drawable idleBg = squircle(idleFill, 99, idleStroke);

            StateListDrawable bg = new StateListDrawable();
            bg.addState(new int[]{android.R.attr.state_activated}, activeBg);
            bg.addState(new int[0], idleBg);
            target.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(withAlpha(accent, 0x24)), bg, pillDrawable(Color.WHITE, 0)));
        });
        HandheldMotion.attachSpringPress(chip);
        chip.setOnClickListener(view -> click.run());
        return chip;
    }

    /**
     * Single-line compact quick-scene capsule pairing one dedicated monochrome vector micro-icon
     * with borderless frosted-glass styling.
     */
    Button sceneCapsuleChip(String label, int microIconRes, LedgerEntry.Category category, Runnable click) {
        Button chip = new Button(activity);
        chip.setText(label);
        chip.setAllCaps(false);
        chip.setSingleLine(true);
        chip.setMaxLines(1);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setGravity(Gravity.CENTER);
        chip.setMinWidth(0);
        chip.setMinimumWidth(0);
        chip.setMinHeight(dp(34));
        chip.setMinimumHeight(dp(34));
        chip.setPadding(dp(8.5f), dp(3.5f), dp(9.5f), dp(3.5f));
        chip.setTextSize(11.4f);
        chip.setStateListAnimator(null);
        chip.setCompoundDrawablePadding(dp(3.5f));
        theme.bind(chip, (target, palette) -> styleSceneCapsule((Button) target, microIconRes, category, palette));
        HandheldMotion.attachSpringPress(chip);
        chip.setOnClickListener(v -> click.run());
        return chip;
    }

    void styleSceneCapsule(Button chip, int microIconRes, LedgerEntry.Category category, ThemeStyles.Palette rawPalette) {
        boolean day = MiuixUiPrimitives.isDayPalette(rawPalette);
        ThemeStyles.Palette colors = colors(rawPalette);
        boolean glass = isDrawerGlassEnabled();
        int accent = categoryTint(category, rawPalette);
        boolean active = chip.isActivated();

        chip.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        chip.setTextColor(new ColorStateList(
                new int[][]{{-android.R.attr.state_enabled}, {android.R.attr.state_activated}, {}},
                new int[]{colors.muted(), accent, colors.ink()}));

        if (microIconRes != 0) {
            Drawable icon = activity.getDrawable(microIconRes).mutate();
            int s = dp(13.5f);
            icon.setBounds(0, 0, s, s);
            int idleTint = resolveUnselectedCategoryIconTint(colors.muted(), accent, day);
            icon.setTintList(new ColorStateList(
                    new int[][]{{android.R.attr.state_activated}, {}},
                    new int[]{accent, idleTint}));
            chip.setCompoundDrawablesRelative(icon, null, null, null);
        }

        Drawable activeBg = FrostedGlassPodDrawable.aurora(accent, day, glass, true, dp(99), density());
        Drawable idleBg = squircle(
                resolveDrawerFrostedFill(day, glass, colors.control()),
                99,
                resolveDrawerFrostedStroke(day, glass, colors.border()));
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_activated}, activeBg);
        bg.addState(new int[0], idleBg);
        chip.setBackground(new RippleDrawable(
                ColorStateList.valueOf(withAlpha(accent, 0x24)),
                bg,
                pillDrawable(Color.WHITE, 0)));
    }

    void styleDateQuickChip(Button chip, LedgerEntry.Category category, ThemeStyles.Palette rawPalette) {
        boolean day = MiuixUiPrimitives.isDayPalette(rawPalette);
        ThemeStyles.Palette colors = colors(rawPalette);
        boolean glass = isDrawerGlassEnabled();
        int accent = colors.accent();
        boolean active = chip.isActivated();

        chip.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        chip.setTextColor(new ColorStateList(
                new int[][]{{-android.R.attr.state_enabled}, {android.R.attr.state_activated}, {}},
                new int[]{colors.muted(), accent, colors.ink()}));

        Drawable activeBg = FrostedGlassPodDrawable.aurora(accent, day, glass, true, dp(99), density());
        Drawable idleBg = squircle(
                resolveDrawerFrostedFill(day, glass, colors.control()),
                99,
                resolveDrawerFrostedStroke(day, glass, colors.border()));
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_activated}, activeBg);
        bg.addState(new int[0], idleBg);
        chip.setBackground(new RippleDrawable(
                ColorStateList.valueOf(withAlpha(accent, 0x24)),
                bg,
                pillDrawable(Color.WHITE, 0)));
    }

    void styleDateCapsuleButton(Button button, LedgerEntry.Category category, ThemeStyles.Palette rawPalette) {
        boolean day = MiuixUiPrimitives.isDayPalette(rawPalette);
        ThemeStyles.Palette colors = colors(rawPalette);
        boolean glass = isDrawerGlassEnabled();
        int accent = colors.accent();

        button.setSingleLine(true);
        button.setTextColor(colors.ink());
        button.setCompoundDrawablePadding(dp(5));

        Drawable cal = activity.getDrawable(R.drawable.ic_ledger_calendar).mutate();
        int calSize = dp(14f);
        cal.setBounds(0, 0, calSize, calSize);
        cal.setTint(accent);

        Drawable chevron = activity.getDrawable(R.drawable.ic_chevron_down).mutate();
        int chevSize = dp(13f);
        chevron.setBounds(0, 0, chevSize, chevSize);
        chevron.setTint(colors.muted());

        button.setCompoundDrawablesRelative(cal, null, chevron, null);

        Drawable base = squircle(
                resolveDrawerFrostedFill(day, glass, colors.control()),
                99,
                resolveDrawerFrostedStroke(day, glass, colors.border()));
        button.setBackground(new RippleDrawable(
                ColorStateList.valueOf(withAlpha(accent, 0x22)),
                base,
                pillDrawable(Color.WHITE, 0)));
    }

    void styleSlotAdvanceButton(Button button, LedgerEntry.Category category, ThemeStyles.Palette rawPalette) {
        boolean day = MiuixUiPrimitives.isDayPalette(rawPalette);
        ThemeStyles.Palette colors = colors(rawPalette);
        boolean glass = isDrawerGlassEnabled();
        int accent = colors.accent();

        button.setSingleLine(true);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setTextColor(accent);
        button.setPadding(dp(11), dp(3), dp(9.5f), dp(3));
        button.setCompoundDrawablePadding(dp(4));

        Drawable arrow = activity.getDrawable(R.drawable.ic_ledger_arrow_next).mutate();
        int s = dp(14f);
        arrow.setBounds(0, 0, s, s);
        arrow.setTint(accent);
        button.setCompoundDrawablesRelative(null, null, arrow, null);

        Drawable bg = FrostedGlassPodDrawable.aurora(accent, day, glass, false, dp(99), density());
        button.setBackground(new RippleDrawable(
                ColorStateList.valueOf(withAlpha(accent, 0x26)),
                bg,
                pillDrawable(Color.WHITE, 0)));
    }

    void styleCategoryPrimaryButton(Button button, LedgerEntry.Category category, ThemeStyles.Palette rawPalette) {
        boolean day = MiuixUiPrimitives.isDayPalette(rawPalette);
        ThemeStyles.Palette colors = colors(rawPalette);
        boolean glass = isDrawerGlassEnabled();
        int[] jewel = resolveAccentJewelGradient(day);

        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setTextColor(new ColorStateList(
                new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{colors.muted(), Color.WHITE}));

        Drawable enabledBg = FrostedGlassPodDrawable.jewel(jewel[0], jewel[1], day, dp(17), density());
        Drawable disabledBg = squircle(resolveDrawerFrostedFill(day, glass, colors.control()), 17, 0);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, disabledBg);
        states.addState(new int[0], enabledBg);
        button.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x38FFFFFF),
                states,
                squircle(Color.WHITE, 17, 0)));
    }

    void styleFrostedInput(EditText field, LedgerEntry.Category category, ThemeStyles.Palette rawPalette) {
        boolean day = MiuixUiPrimitives.isDayPalette(rawPalette);
        ThemeStyles.Palette colors = colors(rawPalette);
        boolean glass = isDrawerGlassEnabled();
        int accent = colors.accent();

        field.setTextColor(colors.ink());
        field.setHintTextColor(colors.muted());
        if (field.hasFocus()) {
            field.setBackground(FrostedGlassPodDrawable.aurora(accent, day, glass, true, dp(15), density()));
        } else {
            field.setBackground(squircle(
                    resolveDrawerFrostedFill(day, glass, colors.control()),
                    15,
                    resolveDrawerFrostedStroke(day, glass, colors.border())));
        }
    }

    Button crystalKeypadDigitButton(String key, Runnable click) {
        Button button = new Button(activity);
        button.setText(key);
        button.setAllCaps(false);
        button.setSingleLine(true);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(44));
        button.setMinimumHeight(dp(44));
        button.setPadding(dp(6), dp(2), dp(6), dp(2));
        button.setTextSize(18.5f);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setStateListAnimator(null);
        theme.bind(button, (target, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            ThemeStyles.Palette colors = colors(palette);
            boolean glass = isDrawerGlassEnabled();
            ((Button) target).setTextColor(colors.ink());
            Drawable keycap = squircle(
                    resolveCrystalKeyFill(day, glass, colors.control()),
                    15,
                    resolveCrystalKeyStroke(day, glass, colors.border()));
            target.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(MiuixUiPrimitives.rippleFor(palette)),
                    keycap,
                    squircle(Color.WHITE, 15, 0)));
        });
        HandheldMotion.attachSpringPress(button);
        button.setOnClickListener(v -> click.run());
        return button;
    }

    ImageButton crystalKeypadBackspaceButton(String description, Runnable click, Runnable longClick) {
        ImageButton button = new ImageButton(activity);
        button.setContentDescription(description);
        button.setTooltipText(description);
        button.setImageResource(R.drawable.ic_ledger_backspace);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setMinimumHeight(dp(44));
        button.setPadding(dp(10), dp(10.5f), dp(10), dp(10.5f));
        button.setStateListAnimator(null);
        theme.bind(button, (target, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            ThemeStyles.Palette colors = colors(palette);
            boolean glass = isDrawerGlassEnabled();
            ((ImageButton) target).setImageTintList(ColorStateList.valueOf(colors.ink()));
            Drawable keycap = squircle(
                    resolveCrystalKeyFill(day, glass, colors.control()),
                    15,
                    resolveCrystalKeyStroke(day, glass, colors.border()));
            target.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(MiuixUiPrimitives.rippleFor(palette)),
                    keycap,
                    squircle(Color.WHITE, 15, 0)));
        });
        HandheldMotion.attachSpringPress(button);
        button.setOnClickListener(v -> click.run());
        if (longClick != null) {
            button.setOnLongClickListener(v -> {
                longClick.run();
                return true;
            });
        }
        return button;
    }

    Button glowPillButton(String title, int iconRes, boolean chargeAccent, Runnable click) {
        return glowPillButton(title, iconRes, chargeAccent, false, click);
    }

    Button glowPillButton(String title, int iconRes, boolean chargeAccent, boolean solidFill, Runnable click) {
        Button pill = new Button(activity);
        pill.setText(title);
        pill.setAllCaps(false);
        pill.setMinWidth(0);
        pill.setMinimumWidth(0);
        pill.setMinHeight(dp(34));
        pill.setMinimumHeight(dp(34));
        pill.setPadding(dp(12), dp(3), dp(13.5f), dp(3));
        pill.setTextSize(12.5f);
        pill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        pill.setStateListAnimator(null);
        pill.setCompoundDrawablePadding(dp(4.5f));
        theme.bind(pill, (target, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            ThemeStyles.Palette colors = colors(palette);
            boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
            int accent = chargeAccent ? LedgerEntry.Category.CHARGE.colorForDay(day) : colors.accent();
            int fg = solidFill ? Color.WHITE : accent;
            ((TextView) target).setTextColor(fg);
            if (iconRes != 0) {
                Drawable icon = activity.getDrawable(iconRes).mutate();
                icon.setBounds(0, 0, dp(14.5f), dp(14.5f));
                icon.setTint(fg);
                ((Button) target).setCompoundDrawablesRelative(icon, null, null, null);
            }
            Drawable background;
            if (solidFill) {
                int[] jewel = chargeAccent
                        ? resolveCategoryJewelGradient(LedgerEntry.Category.CHARGE, day)
                        : resolveAccentJewelGradient(day);
                background = FrostedGlassPodDrawable.jewel(jewel[0], jewel[1], day, dp(999), density());
            } else {
                background = FrostedGlassPodDrawable.aurora(accent, day, glass, false, dp(999), density());
            }
            int ripple = solidFill ? 0x36FFFFFF : withAlpha(accent, 0x26);
            target.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(ripple),
                    background,
                    pillDrawable(Color.WHITE, 0)));
        });
        HandheldMotion.attachSpringPress(pill);
        pill.setOnClickListener(v -> click.run());
        return pill;
    }

    ImageButton circleGlassButton(int iconRes, String description, Runnable click) {
        ImageButton button = new ImageButton(activity);
        button.setContentDescription(description);
        button.setTooltipText(description);
        button.setImageResource(iconRes);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setPadding(dp(8.5f), dp(8.5f), dp(8.5f), dp(8.5f));
        button.setStateListAnimator(null);
        theme.bind(button, (view, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            ThemeStyles.Palette colors = colors(palette);
            boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
            ((ImageButton) view).setImageTintList(ColorStateList.valueOf(colors.ink()));
            int fill = MiuixUiPrimitives.glassTileFill(day, false, glass);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(fill);
            GradientDrawable mask = new GradientDrawable();
            mask.setShape(GradientDrawable.OVAL);
            mask.setColor(Color.WHITE);
            view.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(MiuixUiPrimitives.rippleFor(palette)),
                    circle,
                    mask));
        });
        HandheldMotion.attachSpringPress(button);
        button.setOnClickListener(v -> click.run());
        return button;
    }

    void clickable(View view, int radius, Runnable click) {
        view.setClickable(true);
        view.setFocusable(true);
        int upgraded = MiuixUiPrimitives.upgradedCardRadiusDp(radius);
        theme.bind(view, (target, palette) -> target.setForeground(new RippleDrawable(
                ColorStateList.valueOf(MiuixUiPrimitives.rippleFor(palette)),
                null,
                squircle(Color.WHITE, upgraded, 0))));
        HandheldMotion.attachSpringPress(view);
        view.setOnClickListener(target -> click.run());
    }

    ImageButton addButton(String description, int size, Runnable click) {
        ImageButton button = new ImageButton(activity);
        button.setContentDescription(description);
        button.setTooltipText(description);
        button.setImageResource(R.drawable.ic_ledger_add);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = dp(size >= 50 ? 13.5f : 11.5f);
        button.setPadding(pad, pad, pad, pad);
        button.setStateListAnimator(null);
        theme.bind(button, (view, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            ((ImageButton) view).setImageTintList(ColorStateList.valueOf(Color.WHITE));
            int[] jewel = resolveAccentJewelGradient(day);
            GradientDrawable orb = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[]{jewel[0], jewel[1]});
            orb.setShape(GradientDrawable.OVAL);
            GradientDrawable mask = new GradientDrawable();
            mask.setShape(GradientDrawable.OVAL);
            mask.setColor(Color.WHITE);
            view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), orb, mask));
        });
        HandheldMotion.attachSpringPress(button);
        button.setOnClickListener(view -> click.run());
        return button;
    }

    ImageView walletIcon() {
        ImageView view = new ImageView(activity);
        view.setImageResource(R.drawable.ic_ledger_wallet);
        view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        theme.bind(view, (target, palette) ->
                ((ImageView) target).setImageTintList(ColorStateList.valueOf(colors(palette).accent())));
        return view;
    }

    CategoryTileView categoryTile(String label, LedgerEntry.Category category, Runnable click) {
        return new CategoryTileView(label, category, click);
    }

    TextView microTag(String label, LedgerEntry.Category category) {
        TextView tag = new TextView(activity);
        tag.setText(label);
        tag.setTextSize(10.2f);
        tag.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tag.setPadding(dp(7.5f), dp(2f), dp(7.5f), dp(2f));
        theme.bind(tag, (view, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
            int tint = category != null ? categoryTint(category, palette) : colors(palette).accent();
            ((TextView) view).setTextColor(tint);
            view.setBackground(FrostedGlassPodDrawable.badge(tint, day, glass, dp(99), density()));
        });
        return tag;
    }

    TextView telemetryPill(String initialText, int microIconRes, LedgerEntry.Category accentCategory) {
        TextView pill = new TextView(activity);
        pill.setText(initialText);
        pill.setTextSize(11.5f);
        pill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(10.5f), dp(5.5f), dp(11.5f), dp(5.5f));
        pill.setCompoundDrawablePadding(dp(5.5f));
        theme.bind(pill, (view, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
            int tint = accentCategory != null ? categoryTint(accentCategory, palette) : colors(palette).accent();
            ((TextView) view).setTextColor(tint);
            if (microIconRes != 0) {
                Drawable icon = activity.getDrawable(microIconRes).mutate();
                int s = dp(14f);
                icon.setBounds(0, 0, s, s);
                icon.setTint(tint);
                ((TextView) view).setCompoundDrawablesRelative(icon, null, null, null);
            }
            view.setBackground(FrostedGlassPodDrawable.aurora(tint, day, glass, false, dp(13), density()));
        });
        return pill;
    }

    /**
     * 64dp HyperOS squircle category tile housing a borderless 30dp Medallion pedestal:
     * borderless frosted tonal surface when unselected, soft category tonal fill + borderless
     * jewel pedestal with pure-white vector icon when selected.
     */
    final class CategoryTileView extends LinearLayout {
        private final LedgerEntry.Category category;
        private final ImageView medallionView;
        private final TextView labelView;
        private ThemeStyles.Palette palette;
        private boolean tileSelected;

        CategoryTileView(String label, LedgerEntry.Category category, Runnable click) {
            super(activity);
            this.category = category;
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER);
            setMinimumHeight(dp(64));
            setPadding(dp(3), dp(6), dp(3), dp(5.5f));
            setClickable(true);
            setFocusable(true);

            medallionView = new ImageView(activity);
            medallionView.setImageResource(categoryIcon(category));
            medallionView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            int pad = dp(6.2f);
            medallionView.setPadding(pad, pad, pad, pad);
            medallionView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(medallionView, new LayoutParams(dp(30), dp(30)));

            labelView = new TextView(activity);
            labelView.setText(label);
            labelView.setTextSize(11.3f);
            labelView.setSingleLine(true);
            labelView.setEllipsize(TextUtils.TruncateAt.END);
            labelView.setGravity(Gravity.CENTER);
            LayoutParams labelLp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            labelLp.topMargin = dp(4f);
            addView(labelView, labelLp);

            theme.bind(this, (target, newPalette) -> ((CategoryTileView) target).applyPalette(newPalette));
            HandheldMotion.attachSpringPress(this);
            setOnClickListener(v -> click.run());
        }

        void setTileSelected(boolean selected) {
            this.tileSelected = selected;
            super.setActivated(selected);
            super.setSelected(selected);
            setContentDescription(category.label + (selected ? "，已选择" : ""));
            applyPalette(palette != null ? palette : currentPalette());
        }

        private void applyPalette(ThemeStyles.Palette newPalette) {
            this.palette = newPalette;
            boolean day = MiuixUiPrimitives.isDayPalette(newPalette);
            ThemeStyles.Palette colors = colors(newPalette);
            boolean glass = isDrawerGlassEnabled();
            int tint = categoryTint(category, newPalette);

            if (tileSelected) {
                Drawable pod = FrostedGlassPodDrawable.aurora(tint, day, glass, true, dp(18), density());
                setBackground(new RippleDrawable(
                        ColorStateList.valueOf(withAlpha(tint, 0x2A)),
                        pod,
                        squircle(Color.WHITE, 18, 0)));

                int[] jewel = resolveCategoryJewelGradient(category, day);
                medallionView.setBackground(
                        FrostedGlassPodDrawable.jewel(jewel[0], jewel[1], day, dp(11), density()));
                medallionView.setImageTintList(ColorStateList.valueOf(Color.WHITE));

                labelView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                labelView.setTextColor(tint);
            } else {
                int tileFill = resolveDrawerFrostedFill(day, glass, colors.control());
                Drawable idleTile = squircle(tileFill, 18, 0);
                setBackground(new RippleDrawable(
                        ColorStateList.valueOf(withAlpha(tint, 0x22)),
                        idleTile,
                        squircle(Color.WHITE, 18, 0)));

                int slotFill = glass
                        ? (day ? MEDALLION_IDLE_FILL_DAY : MEDALLION_IDLE_FILL_NIGHT)
                        : (day ? 0xFFE3E8F2 : 0xFF192235);
                medallionView.setBackground(squircle(slotFill, 11, 0));
                medallionView.setImageTintList(ColorStateList.valueOf(
                        resolveUnselectedCategoryIconTint(colors.muted(), tint, day)));

                labelView.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
                labelView.setTextColor(HandheldMotion.blendArgb(colors.ink(), colors.muted(), 0.14f));
            }
        }
    }

    /**
     * Borderless translucent category badge used in the editor amount pod,
     * timeline transaction rows, and electronic receipt sheet.
     */
    // The host uses platform Theme.Material and manually tints the badge. AppCompat is transitive via OCR.
    @android.annotation.SuppressLint("AppCompatCustomView")
    final class CategoryBadge extends ImageView {
        private LedgerEntry.Category category;
        private ThemeStyles.Palette palette;
        private final int radiusDp;

        CategoryBadge(int padding) {
            this(padding, 13);
        }

        CategoryBadge(int padding, int radiusDp) {
            super(activity);
            this.radiusDp = radiusDp;
            setScaleType(ScaleType.FIT_CENTER);
            setPadding(dp(padding), dp(padding), dp(padding), dp(padding));
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            theme.bind(this, (target, newPalette) -> ((CategoryBadge) target).applyPalette(newPalette));
        }

        void setCategory(LedgerEntry.Category value) {
            if (category == value) return;
            category = value;
            setImageResource(categoryIcon(value));
            applyPalette(palette != null ? palette : currentPalette());
        }

        private void applyPalette(ThemeStyles.Palette newPalette) {
            palette = newPalette;
            if (category == null) return;
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
            int tint = categoryTint(category, palette);
            setImageTintList(ColorStateList.valueOf(tint));
            setBackground(FrostedGlassPodDrawable.badge(tint, day, glass, dp(radiusDp), density()));
        }
    }

    /**
     * G2-continuous superellipse Xiaomi HyperOS surface drawable:
     * <ul>
     *     <li>{@code JEWEL}, {@code BADGE}, and unemphasized {@code AURORA} are strictly borderless ({@code strokeWidthPx == 0})</li>
     *     <li>Emphasized {@code AURORA} (active input focus / selected filter or category tile) uses a whisper-thin
     *     low-alpha same-hue focus rim without harsh white borders</li>
     * </ul>
     */
    static final class FrostedGlassPodDrawable extends Drawable {
        private enum Mode { AURORA, JEWEL, BADGE }

        private final Mode mode;
        private final int primaryColor;
        private final int secondaryColor;
        private final boolean day;
        private final boolean glassEnabled;
        private final boolean emphasized;
        private final float radiusPx;
        private final float strokeWidthPx;

        private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint washPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path fillPath = new Path();
        private final Path strokePath = new Path();

        static FrostedGlassPodDrawable aurora(
                int accentColor,
                boolean day,
                boolean glassEnabled,
                boolean emphasized,
                float radiusPx,
                float density) {
            float strokePx = resolvePodStrokeWidthPx(true, emphasized, density);
            return new FrostedGlassPodDrawable(
                    Mode.AURORA, accentColor, accentColor, day, glassEnabled, emphasized, radiusPx, strokePx);
        }

        static FrostedGlassPodDrawable jewel(
                int startColor,
                int endColor,
                boolean day,
                float radiusPx,
                float density) {
            return new FrostedGlassPodDrawable(
                    Mode.JEWEL, startColor, endColor, day, true, true, radiusPx, resolvePodStrokeWidthPx(false, true, density));
        }

        static FrostedGlassPodDrawable badge(
                int accentColor,
                boolean day,
                boolean glassEnabled,
                float radiusPx,
                float density) {
            return new FrostedGlassPodDrawable(
                    Mode.BADGE, accentColor, accentColor, day, glassEnabled, false, radiusPx, resolvePodStrokeWidthPx(false, false, density));
        }

        float strokeWidthPx() {
            return strokeWidthPx;
        }

        private FrostedGlassPodDrawable(
                Mode mode,
                int primaryColor,
                int secondaryColor,
                boolean day,
                boolean glassEnabled,
                boolean emphasized,
                float radiusPx,
                float strokeWidthPx) {
            this.mode = mode;
            this.primaryColor = primaryColor;
            this.secondaryColor = secondaryColor;
            this.day = day;
            this.glassEnabled = glassEnabled;
            this.emphasized = emphasized;
            this.radiusPx = Math.max(0f, radiusPx);
            this.strokeWidthPx = Math.max(0f, strokeWidthPx);

            basePaint.setStyle(Paint.Style.FILL);
            washPaint.setStyle(Paint.Style.FILL);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(this.strokeWidthPx);
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            RectF r = new RectF(bounds);
            SquircleDrawable.buildSquirclePath(fillPath, r.left, r.top, r.right, r.bottom, radiusPx);
            if (strokeWidthPx > 0f && r.width() > strokeWidthPx && r.height() > strokeWidthPx) {
                float half = strokeWidthPx / 2f;
                SquircleDrawable.buildSquirclePath(
                        strokePath,
                        r.left + half,
                        r.top + half,
                        r.right - half,
                        r.bottom - half,
                        Math.max(0f, radiusPx - half));
            } else {
                strokePath.reset();
            }

            float h = Math.max(1f, r.height());

            if (mode == Mode.JEWEL) {
                basePaint.setColor(Color.WHITE);
                basePaint.setShader(new LinearGradient(
                        r.left, r.top, r.right, r.bottom,
                        primaryColor, secondaryColor, Shader.TileMode.CLAMP));
                washPaint.setColor(Color.WHITE);
                washPaint.setShader(new LinearGradient(
                        r.left, r.top, r.left, r.top + h * 0.52f,
                        0x1EFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
                strokePaint.setShader(null);
                strokePaint.setColor(Color.TRANSPARENT);
                return;
            }

            if (mode == Mode.BADGE) {
                basePaint.setShader(null);
                basePaint.setColor(withAlpha(primaryColor, glassEnabled ? (day ? 0x1E : 0x2E) : (day ? 0x1A : 0x28)));
                washPaint.setShader(null);
                washPaint.setColor(Color.TRANSPARENT);
                strokePaint.setShader(null);
                strokePaint.setColor(Color.TRANSPARENT);
                return;
            }

            // Mode.AURORA
            if (!glassEnabled) {
                int solidBase = day ? MiuixUiPrimitives.LIGHT_TILE_SOLID : MiuixUiPrimitives.DARK_TILE;
                int solidTint = HandheldMotion.blendArgb(
                        solidBase, primaryColor | 0xFF000000, emphasized ? (day ? 0.14f : 0.22f) : (day ? 0.10f : 0.16f));
                basePaint.setShader(null);
                basePaint.setColor(solidTint);
                washPaint.setShader(null);
                washPaint.setColor(Color.TRANSPARENT);
                strokePaint.setShader(null);
                strokePaint.setColor(emphasized ? resolveFocusStrokeColor(primaryColor, day) : Color.TRANSPARENT);
                return;
            }

            int tintAlpha = emphasized ? (day ? 0x24 : 0x36) : (day ? 0x18 : 0x26);
            basePaint.setShader(null);
            basePaint.setColor(withAlpha(primaryColor, tintAlpha));
            washPaint.setShader(null);
            washPaint.setColor(Color.TRANSPARENT);
            strokePaint.setShader(null);
            strokePaint.setColor(emphasized ? resolveFocusStrokeColor(primaryColor, day) : Color.TRANSPARENT);
        }

        @Override
        public void draw(Canvas canvas) {
            if (fillPath.isEmpty()) return;
            if (basePaint.getShader() != null || Color.alpha(basePaint.getColor()) > 0) {
                canvas.drawPath(fillPath, basePaint);
            }
            if (washPaint.getShader() != null || Color.alpha(washPaint.getColor()) > 0) {
                canvas.drawPath(fillPath, washPaint);
            }
            if (strokeWidthPx > 0f
                    && !strokePath.isEmpty()
                    && (strokePaint.getShader() != null || Color.alpha(strokePaint.getColor()) > 0)) {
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
                float cr = SquircleDrawable.clampedCornerRadius(b.width(), b.height(), radiusPx);
                outline.setRoundRect(b, cr);
            }
            outline.setAlpha(0.9f);
        }

        @Override
        public void setAlpha(int alpha) {
            basePaint.setAlpha(alpha);
            washPaint.setAlpha(alpha);
            strokePaint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            basePaint.setColorFilter(colorFilter);
            washPaint.setColorFilter(colorFilter);
            strokePaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    static int categoryIcon(LedgerEntry.Category category) {
        return switch (category) {
            case CHARGE -> R.drawable.ic_ledger_charge;
            case FUEL -> R.drawable.ic_ledger_fuel;
            case PARKING -> R.drawable.ic_ledger_parking;
            case WASH -> R.drawable.ic_ledger_wash;
            case TOLL -> R.drawable.ic_ledger_toll;
            case SERVICE -> R.drawable.ic_ledger_service;
            case REPAIR -> R.drawable.ic_ledger_repair;
            case INSURANCE -> R.drawable.ic_ledger_insurance;
            case INSPECTION -> R.drawable.ic_ledger_inspection;
            case OTHER -> R.drawable.ic_ledger_other;
        };
    }

    static int categoryTint(LedgerEntry.Category category, ThemeStyles.Palette palette) {
        return category.colorForDay(MiuixUiPrimitives.isDayPalette(palette));
    }

    LinearLayout panel(boolean highlight) {
        LinearLayout panel = column();
        panel.setPadding(dp(16), dp(14), dp(16), dp(14));
        theme.bind(panel, (view, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
            boolean overPhoto = PhoneUiKit.isGlobalPhotoScrimActive();
            int fill = resolvePanelFill(day, highlight, glass, overPhoto);
            int stroke = resolvePanelStroke(day, highlight, glass, overPhoto);
            view.setBackground(squircle(fill, 23, stroke));
        });
        return panel;
    }

    /**
     * Borderless inner tonal block for sub-cards nested inside an outer {@link #panel(boolean)},
     * matching {@link PhoneCockpitCard} control tiles (zero double-card wireframe).
     */
    LinearLayout insetPanel() {
        LinearLayout tile = column();
        tile.setPadding(dp(14), dp(12), dp(14), dp(12));
        theme.bind(tile, (view, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
            view.setBackground(squircle(resolveInsetTileFill(day, glass), 18, 0));
        });
        return tile;
    }

    LinearLayout dayCard() {
        LinearLayout card = column();
        card.setPadding(dp(12), dp(6), dp(12), dp(6));
        theme.bind(card, (view, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
            boolean overPhoto = PhoneUiKit.isGlobalPhotoScrimActive();
            int fill = resolvePanelFill(day, false, glass, overPhoto);
            int stroke = resolvePanelStroke(day, false, glass, overPhoto);
            view.setBackground(squircle(fill, 21, stroke));
        });
        return card;
    }

    /**
     * Builds a HyperOS top drag-handle capsule supporting downward swipe-to-dismiss.
     */
    View dragHandleArea(Runnable onSwipeDismiss) {
        LinearLayout area = column();
        area.setGravity(Gravity.CENTER);
        area.setPadding(0, dp(6), 0, dp(8));
        View pill = new View(activity);
        pill.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        theme.bind(pill, (target, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            target.setBackground(pillDrawable(day ? 0x2611141C : 0x42FFFFFF, 0));
        });
        area.addView(pill, new LinearLayout.LayoutParams(dp(40), dp(4.5f)));
        if (onSwipeDismiss != null) {
            final float[] startY = new float[1];
            area.setOnTouchListener((v, ev) -> {
                int action = ev.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    startY[0] = ev.getRawY();
                    return true;
                }
                if (action == MotionEvent.ACTION_UP) {
                    if (ev.getRawY() - startY[0] > dp(48)) {
                        onSwipeDismiss.run();
                    }
                    return true;
                }
                return true;
            });
        }
        return area;
    }

    /**
     * Applies HyperOS floating 28dp frosted-glass bottom-sheet window styling (API 31+ live cross-window blur)
     * with subtle top-lit glass rim.
     */
    void decorateBottomSheet(Dialog dialog, View sheetRoot) {
        Window window = dialog.getWindow();
        if (window == null) return;
        ThemeStyles.Palette rawPalette = currentPalette();
        boolean day = MiuixUiPrimitives.isDayPalette(rawPalette);
        ThemeStyles.Palette colors = colors(rawPalette);
        boolean glassEnabled = isDrawerGlassEnabled();
        boolean crossBlur = applyWindowGlassBlur(window, glassEnabled);

        int sheetFill = ThemeDialogs.resolveSheetSurfaceColor(colors.surface(), day, glassEnabled, crossBlur);
        int strokeColor = resolveBottomSheetStroke(day, glassEnabled);
        sheetRoot.setBackground(squircle(sheetFill, 28, strokeColor));

        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setDimAmount(crossBlur ? 0.36f : 0.50f);
        window.setWindowAnimations(android.R.style.Animation_InputMethod);

        int screenWidthDp = activity.getResources().getConfiguration().screenWidthDp;
        if (screenWidthDp > 0 && screenWidthDp < 600) {
            window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            WindowManager.LayoutParams attrs = window.getAttributes();
            attrs.y = dp(8);
            window.setAttributes(attrs);
            window.setLayout(dp(Math.max(1, screenWidthDp - 16)), ViewGroup.LayoutParams.WRAP_CONTENT);
        } else {
            window.setGravity(Gravity.CENTER);
            window.setLayout(dp(Math.min(480, Math.max(1, screenWidthDp - 32))), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private boolean applyWindowGlassBlur(Window window, boolean enabled) {
        if (Build.VERSION.SDK_INT < 31) return false;
        try {
            WindowManager wm = window.getWindowManager();
            boolean supported = enabled && wm != null && wm.isCrossWindowBlurEnabled();
            WindowManager.LayoutParams attrs = window.getAttributes();
            if (supported) {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                attrs.setBlurBehindRadius(dp(18));
                window.setAttributes(attrs);
                window.setBackgroundBlurRadius(dp(32));
                return true;
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                attrs.setBlurBehindRadius(0);
                window.setAttributes(attrs);
                window.setBackgroundBlurRadius(0);
                return false;
            }
        } catch (Throwable ignored) {
            return false;
        }
    }

    void background(View view, int radius) {
        theme.bind(view, (target, palette) -> {
            int bg = colors(palette).background();
            if (radius <= 0) {
                if (PhoneUiKit.isGlobalGlassEffectEnabled() && palette != null) {
                    target.setBackground(MiuixUiPrimitives.auroraBackdrop(
                            MiuixUiPrimitives.isDayPalette(palette)));
                } else {
                    target.setBackgroundColor(bg);
                }
            } else {
                target.setBackground(squircle(bg, radius, 0));
            }
        });
    }

    void divider(LinearLayout parent) {
        View divider = new View(activity);
        divider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        theme.bind(divider, (target, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
            target.setBackgroundColor(day
                    ? (glass ? 0x0E111827 : 0x12111827)
                    : (glass ? 0x12FFFFFF : 0x16FFFFFF));
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.75f)));
        lp.setMarginStart(dp(46));
        parent.addView(divider, lp);
    }

    GradientDrawable pillDrawable(int fill, int stroke) {
        GradientDrawable pill = new GradientDrawable();
        pill.setShape(GradientDrawable.RECTANGLE);
        pill.setCornerRadius(dp(999));
        pill.setColor(fill);
        if (stroke != 0) {
            pill.setStroke(Math.max(1, dp(1f)), stroke);
        }
        return pill;
    }

    Drawable squircle(int fill, int radiusDp, int stroke) {
        float strokePx = ((stroke >>> 24) & 0xFF) == 0 ? 0f : Math.max(1f, density() * 0.65f);
        return new SquircleDrawable(fill, stroke, dp(radiusDp), strokePx);
    }

    static int withAlpha(int rgb, int alpha) {
        return (rgb & 0x00FFFFFF) | (Math.max(0, Math.min(255, alpha)) << 24);
    }

    static ThemeStyles.Palette colors(ThemeStyles.Palette palette) {
        return MiuixUiPrimitives.paletteFor(palette);
    }

    private static int color(ThemeStyles.Palette rawPalette, Tone tone) {
        boolean day = MiuixUiPrimitives.isDayPalette(rawPalette);
        ThemeStyles.Palette palette = colors(rawPalette);
        return switch (tone) {
            case INK -> palette.ink();
            case MUTED -> palette.muted();
            case ACCENT -> palette.accent();
            case CHARGE -> LedgerEntry.Category.CHARGE.colorForDay(day);
            case DANGER -> day ? 0xFFE03A56 : 0xFFFF7288;
        };
    }
}
