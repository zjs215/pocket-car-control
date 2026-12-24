package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

final class LedgerUi {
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

    int dp(float value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }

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
            int dangerTint = day ? 0xFFC42F46 : 0xFFFB7185;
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
            int fill = switch (type) {
                case PRIMARY -> colors.accent();
                case QUIET -> Color.TRANSPARENT;
                case DANGER -> withAlpha(dangerTint, day ? 0x16 : 0x22);
                default -> colors.control();
            };
            int stroke = type == Action.DANGER ? withAlpha(dangerTint, day ? 0x38 : 0x4C) : 0;
            Drawable normal = squircle(fill, radius, stroke);
            StateListDrawable backgrounds = new StateListDrawable();
            backgrounds.addState(new int[]{-android.R.attr.state_enabled}, squircle(colors.control(), radius, 0));
            if (type == Action.SELECTABLE) {
                backgrounds.addState(new int[]{android.R.attr.state_activated},
                        squircle(colors.primary(), radius, colors.accent()));
            }
            backgrounds.addState(new int[0], normal);
            int ripple = type == Action.PRIMARY ? 0x33FFFFFF
                    : type == Action.DANGER ? withAlpha(dangerTint, 0x28)
                    : MiuixUiPrimitives.rippleFor(palette);
            target.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), backgrounds,
                    type == Action.QUIET ? squircle(Color.WHITE, radius, 0) : null));
        });
        MiuixUiPrimitives.attachSpringPress(button);
        button.setOnClickListener(view -> click.run());
        return button;
    }

    Button chip(String title, Runnable click) {
        return categoryFilterChip(title, null, click);
    }

    Button categoryFilterChip(String title, LedgerEntry.Category category, Runnable click) {
        Button chip = new Button(activity);
        chip.setText(title);
        chip.setAllCaps(false);
        chip.setMinWidth(0);
        chip.setMinimumWidth(0);
        chip.setMinHeight(dp(34));
        chip.setMinimumHeight(dp(34));
        chip.setPadding(dp(category == null ? 15 : 12), dp(4), dp(15), dp(4));
        chip.setTextSize(12.5f);
        chip.setStateListAnimator(null);
        chip.setCompoundDrawablePadding(dp(5));
        theme.bind(chip, (target, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            ThemeStyles.Palette colors = colors(palette);
            int accent = category != null ? categoryTint(category, palette) : colors.accent();
            ((TextView) target).setTextColor(new ColorStateList(
                    new int[][]{{-android.R.attr.state_enabled}, {android.R.attr.state_activated}, {}},
                    new int[]{colors.muted(), accent, colors.ink()}));

            if (category != null) {
                Drawable icon = activity.getDrawable(categoryIcon(category)).mutate();
                icon.setBounds(0, 0, dp(15), dp(15));
                icon.setTint(accent);
                ((Button) target).setCompoundDrawablesRelative(icon, null, null, null);
            }

            int activeFill = category != null ? withAlpha(accent, day ? 0x1A : 0x28) : colors.primary();
            int activeStroke = category != null ? withAlpha(accent, day ? 0x88 : 0xAA) : withAlpha(accent, day ? 0x7A : 0x9E);
            int idleFill = day ? 0xB8FFFFFF : colors.control();
            int idleStroke = day ? 0x18111827 : 0x1EFFFFFF;

            StateListDrawable bg = new StateListDrawable();
            bg.addState(new int[]{android.R.attr.state_activated}, pillDrawable(activeFill, activeStroke));
            bg.addState(new int[0], pillDrawable(idleFill, idleStroke));
            target.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(withAlpha(accent, 0x24)), bg, pillDrawable(Color.WHITE, 0)));
        });
        MiuixUiPrimitives.attachSpringPress(chip);
        chip.setOnClickListener(view -> click.run());
        return chip;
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
                int startCol = day ? 0xFF10B981 : 0xFF14C68A;
                int endCol = day ? 0xFF0C9463 : 0xFF2584FF;
                GradientDrawable grad = new GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[]{startCol, endCol});
                grad.setCornerRadius(dp(999));
                grad.setStroke(Math.max(1, dp(1f)), 0x38FFFFFF);
                background = grad;
            } else {
                int fill = withAlpha(accent, day ? 0x16 : 0x24);
                int stroke = withAlpha(accent, day ? 0x48 : 0x6A);
                background = pillDrawable(fill, stroke);
            }
            int ripple = solidFill ? 0x36FFFFFF : withAlpha(accent, 0x26);
            target.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(ripple),
                    background,
                    pillDrawable(Color.WHITE, 0)));
        });
        MiuixUiPrimitives.attachSpringPress(pill);
        pill.setOnClickListener(v -> click.run());
        return pill;
    }

    ImageButton circleGlassButton(int iconRes, String description, Runnable click) {
        ImageButton button = new ImageButton(activity);
        button.setContentDescription(description);
        button.setTooltipText(description);
        button.setImageResource(iconRes);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setPadding(dp(8.5f), dp(8.5f), dp(9.5f), dp(8.5f));
        button.setStateListAnimator(null);
        theme.bind(button, (view, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            ThemeStyles.Palette colors = colors(palette);
            ((ImageButton) view).setImageTintList(ColorStateList.valueOf(colors.ink()));
            int fill = day ? 0xCCFFFFFF : 0x72223049;
            int stroke = day ? 0x1C111827 : 0x2EFFFFFF;
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(fill);
            circle.setStroke(Math.max(1, dp(1f)), stroke);
            GradientDrawable mask = new GradientDrawable();
            mask.setShape(GradientDrawable.OVAL);
            mask.setColor(Color.WHITE);
            view.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(MiuixUiPrimitives.rippleFor(palette)),
                    circle,
                    mask));
        });
        MiuixUiPrimitives.attachSpringPress(button);
        button.setOnClickListener(v -> click.run());
        return button;
    }

    Button compactButton(String title, String description, Runnable click) {
        Button button = button(title, Action.NORMAL, click);
        button.setContentDescription(description);
        button.setMinWidth(dp(38));
        button.setMinimumWidth(dp(38));
        button.setMinHeight(dp(38));
        button.setMinimumHeight(dp(38));
        button.setPadding(dp(8), dp(2), dp(8), dp(2));
        button.setTextSize(15.5f);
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
        MiuixUiPrimitives.attachSpringPress(view);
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
            ThemeStyles.Palette colors = colors(palette);
            ((ImageButton) view).setImageTintList(ColorStateList.valueOf(Color.WHITE));
            int startCol = day ? 0xFF10B981 : 0xFF15C88B;
            int endCol = colors.accent();
            GradientDrawable orb = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[]{startCol, endCol});
            orb.setShape(GradientDrawable.OVAL);
            orb.setStroke(Math.max(1, dp(1.2f)), 0x52FFFFFF);
            GradientDrawable mask = new GradientDrawable();
            mask.setShape(GradientDrawable.OVAL);
            mask.setColor(Color.WHITE);
            view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), orb, mask));
        });
        MiuixUiPrimitives.attachSpringPress(button);
        button.setOnClickListener(view -> click.run());
        return button;
    }

    ImageView walletIcon() {
        ImageView view = new ImageView(activity);
        view.setImageResource(R.drawable.ic_ledger_wallet);
        view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        theme.bind(view, (target, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            ((ImageView) target).setImageTintList(ColorStateList.valueOf(
                    LedgerEntry.Category.CHARGE.colorForDay(day)));
        });
        return view;
    }

    Button categoryButton(String label, LedgerEntry.Category category, Runnable click) {
        Button button = new Button(activity);
        button.setText(label);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinimumHeight(dp(58));
        button.setMinHeight(dp(58));
        button.setPadding(dp(4), dp(7), dp(4), dp(6));
        button.setTextSize(11.8f);
        button.setStateListAnimator(null);
        button.setCompoundDrawablePadding(dp(4));
        theme.bind(button, (view, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            ThemeStyles.Palette colors = colors(palette);
            int tint = categoryTint(category, palette);

            Drawable icon = activity.getDrawable(categoryIcon(category)).mutate();
            icon.setBounds(0, 0, dp(21), dp(21));
            icon.setTint(tint);
            ((Button) view).setCompoundDrawablesRelative(null, icon, null, null);

            ((TextView) view).setTextColor(new ColorStateList(
                    new int[][]{{android.R.attr.state_activated}, {}},
                    new int[]{tint, colors.ink()}));

            int activeFill = withAlpha(tint, day ? 0x1D : 0x2A);
            int activeStroke = withAlpha(tint, day ? 0x99 : 0xCC);
            int normalFill = colors.control();
            int normalStroke = day ? 0x12111827 : 0x16FFFFFF;

            StateListDrawable states = new StateListDrawable();
            states.addState(new int[]{android.R.attr.state_activated}, squircle(activeFill, 17, activeStroke));
            states.addState(new int[0], squircle(normalFill, 17, normalStroke));
            view.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(withAlpha(tint, 0x28)), states, null));
        });
        MiuixUiPrimitives.attachSpringPress(button);
        button.setOnClickListener(v -> click.run());
        return button;
    }

    TextView microTag(String label, LedgerEntry.Category category) {
        TextView tag = new TextView(activity);
        tag.setText(label);
        tag.setTextSize(10.2f);
        tag.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tag.setPadding(dp(7f), dp(1.8f), dp(7f), dp(1.8f));
        theme.bind(tag, (view, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            int tint = category != null ? categoryTint(category, palette) : colors(palette).accent();
            ((TextView) view).setTextColor(tint);
            view.setBackground(pillDrawable(withAlpha(tint, day ? 0x18 : 0x26), withAlpha(tint, day ? 0x36 : 0x48)));
        });
        return tag;
    }

    TextView telemetryPill(String initialText, LedgerEntry.Category accentCategory) {
        TextView pill = new TextView(activity);
        pill.setText(initialText);
        pill.setTextSize(11.5f);
        pill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        pill.setPadding(dp(11), dp(5), dp(11), dp(5));
        theme.bind(pill, (view, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            int tint = accentCategory != null ? categoryTint(accentCategory, palette) : colors(palette).accent();
            ((TextView) view).setTextColor(tint);
            view.setBackground(squircle(
                    withAlpha(tint, day ? 0x15 : 0x22),
                    12,
                    withAlpha(tint, day ? 0x38 : 0x4E)));
        });
        return pill;
    }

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
            applyPalette(palette);
        }

        private void applyPalette(ThemeStyles.Palette newPalette) {
            palette = newPalette;
            if (category == null) return;
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            int tint = categoryTint(category, palette);
            setImageTintList(ColorStateList.valueOf(tint));
            int background = withAlpha(tint, day ? 0x18 : 0x26);
            int stroke = withAlpha(tint, day ? 0x36 : 0x52);
            setBackground(squircle(background, radiusDp, stroke));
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
            ThemeStyles.Palette colors = colors(palette);
            if (highlight) {
                int chargeTint = LedgerEntry.Category.CHARGE.colorForDay(day);
                int fill = day ? 0xDCF6FAFF : 0xB8142238;
                int stroke = withAlpha(chargeTint, day ? 0x32 : 0x50);
                view.setBackground(squircle(fill, 24, stroke));
            } else {
                int stroke = MiuixUiPrimitives.cardStrokeFor(palette);
                view.setBackground(squircle(colors.surface(), 23, stroke));
            }
        });
        return panel;
    }

    LinearLayout dayCard() {
        LinearLayout card = column();
        card.setPadding(dp(12), dp(6), dp(12), dp(6));
        theme.bind(card, (view, palette) -> {
            ThemeStyles.Palette colors = colors(palette);
            view.setBackground(squircle(colors.surface(), 21, MiuixUiPrimitives.cardStrokeFor(palette)));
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
            target.setBackground(pillDrawable(day ? 0x2A11141C : 0x45FFFFFF, 0));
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
     * Applies HyperOS floating 28dp frosted-glass bottom-sheet window styling (API 31+ live cross-window blur).
     */
    void decorateBottomSheet(Dialog dialog, View sheetRoot) {
        Window window = dialog.getWindow();
        if (window == null) return;
        ThemeStyles.Palette rawPalette = currentPalette();
        boolean day = MiuixUiPrimitives.isDayPalette(rawPalette);
        ThemeStyles.Palette colors = colors(rawPalette);
        boolean glassEnabled = PhoneUiKit.isGlobalGlassEffectEnabled() && dialogs.isMiuixGlassBlurEnabled();
        boolean crossBlur = applyWindowGlassBlur(window, glassEnabled);

        int sheetFill = ThemeDialogs.resolveSheetSurfaceColor(colors.surface(), day, glassEnabled, crossBlur);
        int strokeColor = glassEnabled
                ? (day ? 0x2411141C : 0x36FFFFFF)
                : (day ? 0x1611141C : 0x22FFFFFF);
        sheetRoot.setBackground(squircle(sheetFill, 28, strokeColor));

        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setDimAmount(crossBlur ? 0.38f : 0.52f);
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
                    target.setBackground(new MiuixUiPrimitives.AuroraGlassBackdropDrawable(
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
            target.setBackgroundColor(day ? 0x14111827 : 0x1AFFFFFF);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.8f)));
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
        float strokePx = stroke == 0 ? 0f : Math.max(1f, activity.getResources().getDisplayMetrics().density);
        return new MiuixUiPrimitives.SquircleDrawable(fill, stroke, dp(radiusDp), strokePx);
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
            case DANGER -> day ? 0xFFC42F46 : 0xFFFB7185;
        };
    }
}
