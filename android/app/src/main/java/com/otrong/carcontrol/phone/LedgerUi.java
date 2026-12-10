package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

final class LedgerUi {
    private static final ThemeStyles.Palette CLASSIC = new ThemeStyles.Palette(0xff10161b, 0xff19232b,
            0xff28383e, 0xff223b34, 0xffeff6f7, 0xffa4b7bd, 0xff9ae8ce, 0xff405952);

    enum Tone { INK, MUTED, ACCENT }
    enum Action { NORMAL, PRIMARY, SELECTABLE, QUIET }

    final Activity activity;
    final ThemeStyles theme;
    final ThemeDialogs dialogs;

    LedgerUi(Activity activity, ThemeStyles theme, ThemeDialogs dialogs) {
        this.activity = activity;
        this.theme = theme;
        this.dialogs = dialogs;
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

    TextView text(String value, int size, Tone tone, boolean bold) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        theme.bind(view, (target, palette) -> ((TextView) target).setTextColor(color(colors(palette), tone)));
        return view;
    }

    TextView heading(String value, int size) {
        TextView view = text(value, size, Tone.INK, true);
        view.setAccessibilityHeading(true);
        return view;
    }

    Button button(String title, Action type, Runnable click) {
        Button button = new Button(activity);
        button.setText(title);
        button.setTextSize(13);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(6), dp(4), dp(6), dp(4));
        button.setStateListAnimator(null);
        theme.bind(button, (target, palette) -> {
            ThemeStyles.Palette colors = colors(palette);
            int text = switch (type) {
                case PRIMARY -> palette == ThemeStyles.DAY ? Color.WHITE : colors.background();
                case QUIET -> colors.accent();
                default -> colors.ink();
            };
            ((TextView) target).setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {},},
                    new int[]{colors.muted(), text}));
            int fill = switch (type) {
                case PRIMARY -> colors.accent();
                case QUIET -> Color.TRANSPARENT;
                default -> colors.control();
            };
            GradientDrawable normal = shape(fill, 12, 0);
            StateListDrawable backgrounds = new StateListDrawable();
            backgrounds.addState(new int[]{-android.R.attr.state_enabled}, shape(colors.control(), 12, 0));
            if (type == Action.SELECTABLE) {
                backgrounds.addState(new int[]{android.R.attr.state_activated}, shape(colors.primary(), 12, colors.accent()));
            }
            backgrounds.addState(new int[0], normal);
            target.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30789e8f), backgrounds,
                    type == Action.QUIET ? shape(Color.WHITE, 12, 0) : null));
        });
        button.setOnClickListener(view -> click.run());
        return button;
    }

    Button chip(String title, Runnable click) {
        Button chip = button(title, Action.SELECTABLE, click);
        chip.setMinHeight(dp(36));
        chip.setMinimumHeight(dp(36));
        chip.setPadding(dp(12), dp(4), dp(12), dp(4));
        chip.setTextSize(12);
        return chip;
    }

    Button compactButton(String title, String description, Runnable click) {
        Button button = button(title, Action.NORMAL, click);
        button.setContentDescription(description);
        button.setMinWidth(dp(40));
        button.setMinimumWidth(dp(40));
        button.setMinHeight(dp(40));
        button.setMinimumHeight(dp(40));
        button.setPadding(dp(8), dp(2), dp(8), dp(2));
        button.setTextSize(15);
        return button;
    }

    void clickable(View view, int radius, Runnable click) {
        view.setClickable(true);
        view.setFocusable(true);
        view.setForeground(new RippleDrawable(ColorStateList.valueOf(0x28789e8f), null, shape(Color.WHITE, radius, 0)));
        view.setOnClickListener(target -> click.run());
    }

    ImageButton addButton(String description, int size, Runnable click) {
        ImageButton button = new ImageButton(activity);
        button.setContentDescription(description);
        button.setTooltipText(description);
        button.setImageResource(R.drawable.ic_ledger_add);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setPadding(0, 0, 0, 0);
        button.setStateListAnimator(null);
        theme.bind(button, (view, palette) -> {
            ThemeStyles.Palette colors = colors(palette);
            ((ImageButton) view).setImageTintList(ColorStateList.valueOf(palette == ThemeStyles.DAY ? Color.WHITE : colors.background()));
            view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x320a5045), shape(colors.accent(), size / 2, 0), null));
        });
        button.setOnClickListener(view -> click.run());
        return button;
    }

    ImageView walletIcon() {
        ImageView view = new ImageView(activity);
        view.setImageResource(R.drawable.ic_ledger_wallet);
        view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        theme.bind(view, (target, palette) -> ((ImageView) target).setImageTintList(ColorStateList.valueOf(colors(palette).accent())));
        return view;
    }

    Button categoryButton(String label, LedgerEntry.Category category, Runnable click) {
        Button button = button(label, Action.SELECTABLE, click);
        button.setMinimumHeight(dp(56));
        button.setTextSize(12);
        button.setCompoundDrawablePadding(dp(3));
        theme.bind(button, (view, palette) -> {
            Drawable icon = activity.getDrawable(categoryIcon(category)).mutate();
            icon.setBounds(0, 0, dp(19), dp(19));
            icon.setTint(categoryTint(category, palette));
            ((Button) view).setCompoundDrawablesRelative(null, icon, null, null);
        });
        return button;
    }

    final class CategoryBadge extends ImageView {
        private LedgerEntry.Category category;
        private ThemeStyles.Palette palette;

        CategoryBadge(int padding) {
            super(activity);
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
            int tint = categoryTint(category, palette);
            setImageTintList(ColorStateList.valueOf(tint));
            int background = (tint & 0x00ffffff) | (palette == ThemeStyles.DAY ? 0x14000000 : 0x24000000);
            setBackground(shape(background, 10, 0));
        }
    }

    private static int categoryIcon(LedgerEntry.Category category) {
        return switch (category) {
            case FUEL -> R.drawable.ic_ledger_fuel;
            case CHARGE -> R.drawable.ic_ledger_charge;
            case WASH -> R.drawable.ic_ledger_wash;
            case PARKING -> R.drawable.ic_ledger_parking;
            case SERVICE -> R.drawable.ic_ledger_service;
            case REPAIR -> R.drawable.ic_ledger_repair;
            case TOLL -> R.drawable.ic_ledger_toll;
            case INSPECTION -> R.drawable.ic_ledger_inspection;
            case INSURANCE -> R.drawable.ic_ledger_insurance;
            case OTHER -> R.drawable.ic_ledger_other;
        };
    }

    private static int categoryTint(LedgerEntry.Category category, ThemeStyles.Palette palette) {
        if (palette != ThemeStyles.DAY) return category.barColor;
        return switch (category) {
            case FUEL -> 0xff85521d;
            case CHARGE -> 0xff165c8b;
            case WASH -> 0xff17696e;
            case PARKING -> 0xff1f6b55;
            case SERVICE -> 0xff4b651d;
            case REPAIR -> 0xff963e35;
            case TOLL -> 0xff7c5920;
            case INSPECTION -> 0xff534d8a;
            case INSURANCE -> 0xff744487;
            case OTHER -> 0xff45626a;
        };
    }

    LinearLayout panel(boolean highlight) {
        LinearLayout panel = column();
        panel.setPadding(dp(14), dp(10), dp(14), dp(10));
        theme.bind(panel, (view, palette) -> {
            ThemeStyles.Palette colors = colors(palette);
            view.setBackground(shape(highlight ? colors.primary() : colors.surface(), 18, highlight ? colors.border() : 0));
        });
        return panel;
    }

    void background(View view, int radius) {
        theme.bind(view, (target, palette) -> target.setBackground(shape(colors(palette).background(), radius, 0)));
    }

    void divider(LinearLayout parent) {
        View divider = new View(activity);
        divider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        theme.bind(divider, (target, palette) -> target.setBackgroundColor(colors(palette).border()));
        parent.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    private GradientDrawable shape(int fill, int radius, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        if (stroke != 0) shape.setStroke(dp(1), stroke);
        return shape;
    }

    private static ThemeStyles.Palette colors(ThemeStyles.Palette palette) { return palette == null ? CLASSIC : palette; }

    private static int color(ThemeStyles.Palette palette, Tone tone) {
        return switch (tone) {
            case INK -> palette.ink();
            case MUTED -> palette.muted();
            case ACCENT -> palette.accent();
        };
    }
}
