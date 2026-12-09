package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

final class LedgerUi {
    private static final ThemeStyles.Palette CLASSIC = new ThemeStyles.Palette(0xff10161b, 0xff19232b,
            0xff28383e, 0xff223b34, 0xffeff6f7, 0xffa4b7bd, 0xff9ae8ce, 0xff405952);

    enum Tone { INK, MUTED, ACCENT }
    enum Action { NORMAL, PRIMARY, SELECTABLE }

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
            int text = type == Action.PRIMARY ? palette == ThemeStyles.DAY ? Color.WHITE : colors.background() : colors.ink();
            ((TextView) target).setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {},},
                    new int[]{colors.muted(), text}));
            GradientDrawable normal = shape(type == Action.PRIMARY ? colors.accent() : colors.control(), 12, 0);
            StateListDrawable backgrounds = new StateListDrawable();
            backgrounds.addState(new int[]{-android.R.attr.state_enabled}, shape(colors.control(), 12, 0));
            if (type == Action.SELECTABLE) {
                backgrounds.addState(new int[]{android.R.attr.state_activated}, shape(colors.primary(), 12, colors.accent()));
            }
            backgrounds.addState(new int[0], normal);
            target.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30789e8f), backgrounds, null));
        });
        button.setOnClickListener(view -> click.run());
        return button;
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
