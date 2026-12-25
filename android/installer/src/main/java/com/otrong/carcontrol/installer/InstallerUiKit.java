package com.otrong.carcontrol.installer;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * Theme-reactive Xiaomi HyperOS / MIUIX component kit for {@code 车控安装助手}, aligned with
 * {@code PhoneUiKit} in {@code 口袋车控} and PR #442 zero-inner-border tonal elevation.
 */
final class InstallerUiKit {
    enum PillTone {
        NEUTRAL,
        ACCENT,
        SUCCESS,
        WARNING
    }

    private final Activity activity;
    private final SharedPreferences prefs;
    private final Map<View, BiConsumer<View, InstallerMiuixPrimitives.Palette>> bindings = new WeakHashMap<>();
    private final List<Consumer<InstallerMiuixPrimitives.Palette>> listeners = new ArrayList<>();
    private InstallerMiuixPrimitives.ThemeMode themeMode;
    private boolean glassEnabled;
    private InstallerMiuixPrimitives.Palette palette;

    InstallerUiKit(Activity activity, SharedPreferences prefs) {
        this.activity = activity;
        this.prefs = prefs;
        this.themeMode = InstallerMiuixPrimitives.loadThemeMode(prefs);
        this.glassEnabled = InstallerMiuixPrimitives.isGlassEnabled(prefs);
        this.palette = resolveCurrentPalette();
    }

    private InstallerMiuixPrimitives.Palette resolveCurrentPalette() {
        int uiMode = activity.getResources().getConfiguration().uiMode;
        boolean day = InstallerMiuixPrimitives.resolveIsDay(themeMode, uiMode);
        return InstallerMiuixPrimitives.paletteFor(day, glassEnabled);
    }

    InstallerMiuixPrimitives.Palette palette() {
        return palette;
    }

    InstallerMiuixPrimitives.ThemeMode themeMode() {
        return themeMode;
    }

    boolean isGlassEnabled() {
        return glassEnabled;
    }

    static String themeModeGlyph(InstallerMiuixPrimitives.ThemeMode mode, boolean isDay) {
        if (mode == InstallerMiuixPrimitives.ThemeMode.DAY) return "☀";
        if (mode == InstallerMiuixPrimitives.ThemeMode.NIGHT) return "☾";
        return isDay ? "◐" : "◑";
    }

    int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    float dpF(float value) {
        return value * activity.getResources().getDisplayMetrics().density;
    }

    InstallerMiuixPrimitives.ThemeMode cycleThemeMode() {
        themeMode = InstallerMiuixPrimitives.nextThemeMode(themeMode);
        InstallerMiuixPrimitives.saveThemeMode(prefs, themeMode);
        refreshTheme();
        return themeMode;
    }

    static <K, V> void putDeduplicatedBinding(Map<K, V> store, K key, V binder) {
        if (store == null || key == null || binder == null) return;
        store.put(key, binder);
    }

    void refreshTheme() {
        this.glassEnabled = InstallerMiuixPrimitives.isGlassEnabled(prefs);
        this.palette = resolveCurrentPalette();
        InstallerMiuixPrimitives.applySystemBarAppearance(activity, palette);
        rebindAll();
        for (Consumer<InstallerMiuixPrimitives.Palette> listener : new ArrayList<>(listeners)) {
            listener.accept(palette);
        }
    }

    void addPaletteListener(Consumer<InstallerMiuixPrimitives.Palette> listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    <T extends View> T bind(T view, BiConsumer<View, InstallerMiuixPrimitives.Palette> binder) {
        if (view == null || binder == null) return view;
        putDeduplicatedBinding(bindings, view, binder);
        binder.accept(view, palette);
        return view;
    }

    private void rebindAll() {
        List<Map.Entry<View, BiConsumer<View, InstallerMiuixPrimitives.Palette>>> snapshot =
                new ArrayList<>(bindings.entrySet());
        for (Map.Entry<View, BiConsumer<View, InstallerMiuixPrimitives.Palette>> entry : snapshot) {
            View target = entry.getKey();
            BiConsumer<View, InstallerMiuixPrimitives.Palette> binder = entry.getValue();
            if (target != null && binder != null) {
                binder.accept(target, palette);
            }
        }
    }

    LinearLayout column() {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    LinearLayout row() {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    void add(LinearLayout parent, View child, int topMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topMarginDp);
        parent.addView(child, lp);
    }

    /** 23dp outer G2 superellipse card with 0.65dp top-lit glass specular rim. */
    LinearLayout outerCard() {
        LinearLayout card = column();
        card.setPadding(dp(17), dp(16), dp(17), dp(16));
        bind(card, (v, p) -> {
            float strokePx = p.outerCardStroke() == 0 ? 0f : Math.max(1f, dpF(0.65f));
            v.setBackground(new InstallerMiuixPrimitives.SquircleDrawable(
                    p.card(), p.outerCardStroke(), dp(23), strokePx));
        });
        return card;
    }

    /** 15dp inner tonal tile with strictly zero border (PR #442 tonal elevation). */
    LinearLayout insetTile() {
        LinearLayout tile = column();
        tile.setPadding(dp(13), dp(11), dp(13), dp(11));
        bind(tile, (v, p) -> v.setBackground(new InstallerMiuixPrimitives.SquircleDrawable(
                p.tile(), p.innerTileStroke(), dp(15), 0f)));
        return tile;
    }

    /** 15dp accent-tinted tonal banner (zero inner stroke). */
    LinearLayout tonalBanner(PillTone tone, boolean clickable) {
        LinearLayout box = column();
        box.setPadding(dp(13), dp(11), dp(13), dp(11));
        bind(box, (v, p) -> {
            int fill = switch (tone) {
                case ACCENT -> p.primaryTile();
                case SUCCESS -> p.successTile();
                case WARNING -> p.warningTile();
                default -> p.tile();
            };
            Drawable surface = new InstallerMiuixPrimitives.SquircleDrawable(fill, 0, dp(15), 0f);
            if (clickable) {
                Drawable mask = new InstallerMiuixPrimitives.SquircleDrawable(Color.WHITE, 0, dp(15), 0f);
                v.setBackground(new RippleDrawable(
                        ColorStateList.valueOf(InstallerMiuixPrimitives.rippleColor(p)), surface, mask));
            } else {
                v.setBackground(surface);
            }
        });
        if (clickable) {
            box.setClickable(true);
            box.setFocusable(true);
            InstallerMiuixPrimitives.attachSpringPress(box);
        }
        return box;
    }

    TextView heading(int textRes, float sizeSp) {
        return heading(activity.getString(textRes), sizeSp);
    }

    TextView heading(CharSequence text, float sizeSp) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(sizeSp);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setAccessibilityHeading(true);
        bind(view, (v, p) -> ((TextView) v).setTextColor(p.ink()));
        return view;
    }

    TextView inkText(CharSequence text, float sizeSp, boolean mediumWeight) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(sizeSp);
        if (mediumWeight) {
            view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        bind(view, (v, p) -> ((TextView) v).setTextColor(p.ink()));
        return view;
    }

    TextView mutedText(CharSequence text, float sizeSp) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(sizeSp);
        view.setLineSpacing(dp(2), 1f);
        bind(view, (v, p) -> ((TextView) v).setTextColor(p.muted()));
        return view;
    }

    TextView accentText(CharSequence text, float sizeSp, boolean bold) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(sizeSp);
        if (bold) {
            view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }
        bind(view, (v, p) -> ((TextView) v).setTextColor(p.accent()));
        return view;
    }

    TextView pillBadge(CharSequence text, PillTone tone) {
        TextView pill = new TextView(activity);
        pill.setText(text);
        pill.setTextSize(11.5f);
        pill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        pill.setSingleLine(true);
        pill.setEllipsize(TextUtils.TruncateAt.END);
        pill.setPadding(dp(9), dp(3), dp(9), dp(3));
        applyPillTone(pill, tone);
        return pill;
    }

    void applyPillTone(TextView pill, PillTone tone) {
        bind(pill, (v, p) -> {
            TextView tv = (TextView) v;
            int fill;
            int fg;
            switch (tone) {
                case ACCENT -> {
                    fill = p.primaryTile();
                    fg = p.accent();
                }
                case SUCCESS -> {
                    fill = p.successTile();
                    fg = p.success();
                }
                case WARNING -> {
                    fill = p.warningTile();
                    fg = p.warning();
                }
                default -> {
                    fill = p.tile();
                    fg = p.muted();
                }
            }
            tv.setTextColor(fg);
            tv.setBackground(new InstallerMiuixPrimitives.SquircleDrawable(fill, 0, dp(99), 0f));
        });
    }

    Button primaryButton(int labelRes, Runnable onClick) {
        return primaryButton(activity.getText(labelRes), onClick);
    }

    Button primaryButton(CharSequence label, Runnable onClick) {
        Button btn = new Button(activity);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(15f);
        btn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        btn.setMinHeight(dp(48));
        btn.setMinimumHeight(dp(48));
        btn.setPadding(dp(16), dp(8), dp(16), dp(8));
        btn.setElevation(0f);
        btn.setStateListAnimator(null);
        bind(btn, (v, p) -> {
            int[][] states = {{-android.R.attr.state_enabled}, {}};
            ColorStateList fills = new ColorStateList(states, new int[]{p.disabledButtonFill(), p.accent()});
            Drawable bg = new InstallerMiuixPrimitives.SquircleDrawable(fills, 0, dp(15), 0f);
            Drawable mask = new InstallerMiuixPrimitives.SquircleDrawable(Color.WHITE, 0, dp(15), 0f);
            v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, mask));
            ((Button) v).setTextColor(new ColorStateList(states, new int[]{p.muted(), Color.WHITE}));
        });
        InstallerMiuixPrimitives.attachSpringPress(btn);
        if (onClick != null) {
            btn.setOnClickListener(v -> onClick.run());
        }
        return btn;
    }

    Button secondaryButton(int labelRes, Runnable onClick) {
        return tonalButton(activity.getText(labelRes), false, onClick);
    }

    Button secondaryButton(CharSequence label, Runnable onClick) {
        return tonalButton(label, false, onClick);
    }

    Button tonalButton(int labelRes, boolean accentTonal, Runnable onClick) {
        return tonalButton(activity.getText(labelRes), accentTonal, onClick);
    }

    Button tonalButton(CharSequence label, boolean accentTonal, Runnable onClick) {
        Button btn = new Button(activity);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(14f);
        btn.setTypeface(accentTonal
                ? Typeface.DEFAULT_BOLD
                : Typeface.create("sans-serif-medium", Typeface.NORMAL));
        btn.setMinHeight(dp(45));
        btn.setMinimumHeight(dp(45));
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        btn.setPadding(dp(13), dp(7), dp(13), dp(7));
        btn.setElevation(0f);
        btn.setStateListAnimator(null);
        bind(btn, (v, p) -> {
            int[][] states = {{-android.R.attr.state_enabled}, {}};
            int enabledFill = accentTonal ? p.primaryTile() : p.tile();
            ColorStateList fills = new ColorStateList(states, new int[]{p.disabledButtonFill(), enabledFill});
            Drawable bg = new InstallerMiuixPrimitives.SquircleDrawable(fills, 0, dp(15), 0f);
            Drawable mask = new InstallerMiuixPrimitives.SquircleDrawable(Color.WHITE, 0, dp(15), 0f);
            v.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(InstallerMiuixPrimitives.rippleColor(p)), bg, mask));
            int enabledFg = accentTonal ? p.accent() : p.ink();
            ((Button) v).setTextColor(new ColorStateList(states, new int[]{p.muted(), enabledFg}));
        });
        InstallerMiuixPrimitives.attachSpringPress(btn);
        if (onClick != null) {
            btn.setOnClickListener(v -> onClick.run());
        }
        return btn;
    }

    Button compactPillButton(CharSequence label, boolean accentTonal, Runnable onClick) {
        Button btn = new Button(activity);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(12.5f);
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        btn.setMinHeight(dp(32));
        btn.setMinimumHeight(dp(32));
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        btn.setPadding(dp(11), dp(4), dp(11), dp(4));
        btn.setElevation(0f);
        btn.setStateListAnimator(null);
        bind(btn, (v, p) -> {
            int fill = accentTonal ? p.primaryTile() : p.tile();
            Drawable bg = new InstallerMiuixPrimitives.SquircleDrawable(fill, 0, dp(99), 0f);
            Drawable mask = new InstallerMiuixPrimitives.SquircleDrawable(Color.WHITE, 0, dp(99), 0f);
            v.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(InstallerMiuixPrimitives.rippleColor(p)), bg, mask));
            ((Button) v).setTextColor(accentTonal ? p.accent() : p.ink());
        });
        InstallerMiuixPrimitives.attachSpringPress(btn);
        if (onClick != null) {
            btn.setOnClickListener(v -> onClick.run());
        }
        return btn;
    }

    TextView headerCircleButton(CharSequence glyph, CharSequence description, Runnable onClick) {
        TextView btn = new TextView(activity);
        btn.setText(glyph);
        btn.setContentDescription(description);
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            btn.setTooltipText(description);
        }
        btn.setGravity(Gravity.CENTER);
        btn.setTextSize(15f);
        btn.setClickable(true);
        btn.setFocusable(true);
        bind(btn, (v, p) -> {
            ((TextView) v).setTextColor(p.ink());
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(p.tile());
            GradientDrawable mask = new GradientDrawable();
            mask.setShape(GradientDrawable.OVAL);
            mask.setColor(Color.WHITE);
            v.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(InstallerMiuixPrimitives.rippleColor(p)), circle, mask));
        });
        InstallerMiuixPrimitives.attachSpringPress(btn);
        if (onClick != null) {
            btn.setOnClickListener(v -> onClick.run());
        }
        return btn;
    }

    void addEqualButton(LinearLayout row, Button button) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (row.getChildCount() > 0) {
            lp.setMarginStart(dp(7));
        }
        row.addView(button, lp);
    }

    /** Zero-border 15dp MIUIX tonal navigation/catalog cell with chevron and optional pill badge. */
    LinearLayout navCell(CharSequence title, CharSequence subtitle, CharSequence badge,
                         PillTone badgeTone, Runnable onClick) {
        LinearLayout cell = row();
        cell.setMinimumHeight(dp(54));
        cell.setPadding(dp(14), dp(11), dp(13), dp(11));
        bind(cell, (v, p) -> {
            Drawable surface = new InstallerMiuixPrimitives.SquircleDrawable(p.tile(), 0, dp(15), 0f);
            Drawable mask = new InstallerMiuixPrimitives.SquircleDrawable(Color.WHITE, 0, dp(15), 0f);
            v.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(InstallerMiuixPrimitives.rippleColor(p)), surface, mask));
        });
        cell.setClickable(true);
        cell.setFocusable(true);
        InstallerMiuixPrimitives.attachSpringPress(cell);
        if (onClick != null) {
            cell.setOnClickListener(v -> onClick.run());
        }

        LinearLayout copy = column();
        TextView titleView = inkText(title, 15f, true);
        copy.addView(titleView);
        if (!TextUtils.isEmpty(subtitle)) {
            TextView subView = mutedText(subtitle, 12.5f);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = dp(2);
            copy.addView(subView, subLp);
        }
        cell.addView(copy, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!TextUtils.isEmpty(badge)) {
            TextView badgeView = pillBadge(badge, badgeTone);
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            badgeLp.setMarginStart(dp(8));
            cell.addView(badgeView, badgeLp);
        }

        TextView chevron = mutedText("›", 19f);
        chevron.setPadding(dp(7), 0, 0, 0);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        cell.addView(chevron);
        return cell;
    }

    EditText styledInput(int hintRes, int inputType) {
        EditText input = new EditText(activity);
        input.setId(View.generateViewId());
        input.setSingleLine(true);
        input.setTextSize(15f);
        input.setHint(hintRes);
        input.setInputType(inputType);
        input.setPadding(dp(14), dp(11), dp(14), dp(11));
        bind(input, (v, p) -> {
            EditText et = (EditText) v;
            et.setTextColor(p.ink());
            et.setHintTextColor(p.muted());
            int[][] states = {{android.R.attr.state_focused}, {}};
            ColorStateList fills = new ColorStateList(states, new int[]{p.primaryTile(), p.tile()});
            et.setBackground(new InstallerMiuixPrimitives.SquircleDrawable(fills, 0, dp(15), 0f));
        });
        return input;
    }

    Switch styledSwitch(CharSequence description) {
        Switch toggle = new Switch(activity);
        toggle.setContentDescription(description);
        toggle.setShowText(false);
        toggle.setSplitTrack(false);
        float density = activity.getResources().getDisplayMetrics().density;
        toggle.setSwitchMinWidth(dp(46));
        toggle.setThumbTextPadding(0);
        toggle.setThumbDrawable(InstallerMiuixPrimitives.createSuperSwitchThumb(density));
        toggle.setThumbTintList(null);
        bind(toggle, (v, p) -> {
            Switch sw = (Switch) v;
            sw.setTrackDrawable(InstallerMiuixPrimitives.createSuperSwitchTrack(p.accent(), p.switchOff(), density));
            sw.setTrackTintList(null);
        });
        return toggle;
    }

    /**
     * HyperOS capsule segmented switcher supporting equal-width tabs (e.g. Phone/Wearable or Watch
     * Pair/Connect) and horizontally scrollable filter pills (e.g. 4-quadrant wearable catalog).
     */
    final class SegmentedCapsuleBar extends FrameLayout {
        private final LinearLayout track;
        private final List<TextView> tabs = new ArrayList<>();
        private final boolean[] badgeFlags;
        private final CharSequence[] baseLabels;
        private final boolean scrollable;
        private int selectedIndex;
        private IntConsumer listener;

        SegmentedCapsuleBar(Context context, CharSequence[] labels, boolean scrollable) {
            super(context);
            this.scrollable = scrollable;
            this.baseLabels = Arrays.copyOf(labels, labels.length);
            this.badgeFlags = new boolean[labels.length];

            track = new LinearLayout(context);
            track.setOrientation(LinearLayout.HORIZONTAL);
            track.setGravity(Gravity.CENTER_VERTICAL);
            int pad = dp(3);
            track.setPadding(pad, pad, pad, pad);

            for (int i = 0; i < labels.length; i++) {
                final int idx = i;
                TextView tab = new TextView(context);
                tab.setGravity(Gravity.CENTER);
                tab.setSingleLine(true);
                tab.setTextSize(scrollable ? 12.5f : 13.8f);
                tab.setMinimumHeight(dp(scrollable ? 34 : 38));
                tab.setPadding(dp(scrollable ? 12 : 10), dp(6), dp(scrollable ? 12 : 10), dp(6));
                tab.setClickable(true);
                tab.setFocusable(true);
                InstallerMiuixPrimitives.attachSpringPress(tab);
                tab.setOnClickListener(v -> select(idx, true));
                tabs.add(tab);
                if (scrollable) {
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    if (i > 0) lp.setMarginStart(dp(6));
                    track.addView(tab, lp);
                } else {
                    track.addView(tab, new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                }
            }

            if (scrollable) {
                HorizontalScrollView hsv = new HorizontalScrollView(context);
                hsv.setHorizontalScrollBarEnabled(false);
                hsv.setClipToPadding(false);
                hsv.addView(track, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                addView(hsv, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            } else {
                addView(track, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }

            bind(this, (v, p) -> syncAppearance(p));
        }

        void setOnTabSelectedListener(IntConsumer listener) {
            this.listener = listener;
        }

        int selectedIndex() {
            return selectedIndex;
        }

        void select(int index, boolean notify) {
            if (index < 0 || index >= tabs.size()) return;
            boolean changed = this.selectedIndex != index;
            this.selectedIndex = index;
            syncAppearance(palette);
            if (changed && notify && listener != null) {
                listener.accept(index);
            }
        }

        void setTabBadge(int index, boolean hasBadge) {
            if (index < 0 || index >= badgeFlags.length) return;
            if (badgeFlags[index] != hasBadge) {
                badgeFlags[index] = hasBadge;
                syncAppearance(palette);
            }
        }

        void setTabLabel(int index, CharSequence label) {
            if (index < 0 || index >= baseLabels.length) return;
            baseLabels[index] = label;
            syncAppearance(palette);
        }

        private void syncAppearance(InstallerMiuixPrimitives.Palette p) {
            if (!scrollable) {
                track.setBackground(new InstallerMiuixPrimitives.SquircleDrawable(p.tile(), 0, dp(16), 0f));
            } else {
                track.setBackground(null);
                track.setPadding(0, 0, 0, 0);
            }
            for (int i = 0; i < tabs.size(); i++) {
                TextView tab = tabs.get(i);
                boolean active = i == selectedIndex;
                CharSequence base = baseLabels[i];
                tab.setText(badgeFlags[i] ? base + " ●" : base);
                tab.setSelected(active);
                if (active) {
                    int fill = scrollable ? p.primaryTile() : (p.day() ? 0xFFFFFFFF : p.primaryTile());
                    int fg = scrollable ? p.accent() : (p.day() ? p.accent() : Color.WHITE);
                    tab.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                    tab.setTextColor(fg);
                    tab.setBackground(new InstallerMiuixPrimitives.SquircleDrawable(
                            fill, 0, dp(scrollable ? 99 : 13), 0f));
                } else {
                    int fill = scrollable ? p.tile() : Color.TRANSPARENT;
                    tab.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                    tab.setTextColor(badgeFlags[i] ? p.accent() : p.muted());
                    Drawable mask = new InstallerMiuixPrimitives.SquircleDrawable(
                            Color.WHITE, 0, dp(scrollable ? 99 : 13), 0f);
                    Drawable surface = scrollable
                            ? new InstallerMiuixPrimitives.SquircleDrawable(fill, 0, dp(99), 0f)
                            : null;
                    tab.setBackground(new RippleDrawable(
                            ColorStateList.valueOf(InstallerMiuixPrimitives.rippleColor(p)), surface, mask));
                }
            }
        }
    }

    /**
     * Visual 4-node horizontal wizard stepper replacing raw text arrows for Band/Vela RPK setup.
     */
    final class WizardStepperView extends LinearLayout {
        private final TextView[] circles = new TextView[4];
        private final TextView[] captions = new TextView[4];
        private final View[] connectors = new View[3];
        private BandWizard.Step currentStep = BandWizard.Step.SELECT_DEVICE;

        WizardStepperView(Context context, String s1, String s2, String s3, String s4) {
            super(context);
            setOrientation(VERTICAL);
            setPadding(dp(12), dp(11), dp(12), dp(10));

            String[] labels = {s1, s2, s3, s4};
            LinearLayout trackRow = new LinearLayout(context);
            trackRow.setOrientation(HORIZONTAL);
            trackRow.setGravity(Gravity.CENTER_VERTICAL);
            trackRow.setPadding(dp(12), 0, dp(12), 0);

            for (int i = 0; i < 4; i++) {
                TextView node = new TextView(context);
                node.setGravity(Gravity.CENTER);
                node.setTextSize(12f);
                node.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                circles[i] = node;
                trackRow.addView(node, new LayoutParams(dp(24), dp(24)));
                if (i < 3) {
                    View line = new View(context);
                    connectors[i] = line;
                    LayoutParams lineLp = new LayoutParams(0, dp(2), 1f);
                    lineLp.setMarginStart(dp(5));
                    lineLp.setMarginEnd(dp(5));
                    trackRow.addView(line, lineLp);
                }
            }
            addView(trackRow, new LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout labelRow = new LinearLayout(context);
            labelRow.setOrientation(HORIZONTAL);
            LayoutParams labelRowLp = new LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            labelRowLp.topMargin = dp(5);
            for (int i = 0; i < 4; i++) {
                TextView cap = new TextView(context);
                cap.setText(labels[i]);
                cap.setTextSize(11.5f);
                cap.setSingleLine(true);
                cap.setEllipsize(TextUtils.TruncateAt.END);
                cap.setGravity(i == 0 ? Gravity.START : (i == 3 ? Gravity.END : Gravity.CENTER_HORIZONTAL));
                captions[i] = cap;
                labelRow.addView(cap, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            addView(labelRow, labelRowLp);

            bind(this, (v, p) -> syncAppearance(p));
        }

        void setStep(BandWizard.Step step, String summaryContentDesc) {
            if (step == null) return;
            this.currentStep = step;
            if (summaryContentDesc != null) {
                setContentDescription(summaryContentDesc);
            }
            syncAppearance(palette);
        }

        BandWizard.Step currentStep() {
            return currentStep;
        }

        private void syncAppearance(InstallerMiuixPrimitives.Palette p) {
            setBackground(new InstallerMiuixPrimitives.SquircleDrawable(p.tile(), 0, dp(15), 0f));
            int activeIdx = currentStep.ordinal();
            for (int i = 0; i < 4; i++) {
                GradientDrawable circleBg = new GradientDrawable();
                circleBg.setShape(GradientDrawable.OVAL);
                if (i < activeIdx) {
                    circles[i].setText("✓");
                    circles[i].setTextColor(p.success());
                    circleBg.setColor(p.successTile());
                    captions[i].setTextColor(p.ink());
                    captions[i].setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                } else if (i == activeIdx) {
                    circles[i].setText(Integer.toString(i + 1));
                    circles[i].setTextColor(Color.WHITE);
                    circleBg.setColor(p.accent());
                    captions[i].setTextColor(p.accent());
                    captions[i].setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                } else {
                    circles[i].setText(Integer.toString(i + 1));
                    circles[i].setTextColor(p.muted());
                    circleBg.setColor(p.day() ? 0x1611141C : 0x22FFFFFF);
                    captions[i].setTextColor(p.muted());
                    captions[i].setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
                }
                circles[i].setBackground(circleBg);
            }
            for (int i = 0; i < 3; i++) {
                connectors[i].setBackgroundColor(i < activeIdx ? p.success()
                        : (p.day() ? 0x1F11141C : 0x26FFFFFF));
            }
        }
    }

    /**
     * 6-slot independent 14dp G2 superellipse digit cells synced 1-to-1 with a backing numeric
     * {@link EditText} for Wear OS / ColorOS Watch wireless ADB pairing codes.
     */
    static String sanitizePinDigits(CharSequence raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder(6);
        for (int i = 0, len = raw.length(); i < len && sb.length() < 6; i++) {
            char c = raw.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    static int activePinSlotIndex(int digitCount, boolean focused) {
        if (!focused) return -1;
        if (digitCount <= 0) return 0;
        return Math.min(5, digitCount);
    }

    final class SixDigitPinInput extends FrameLayout {
        private final EditText backingInput;
        private final TextView[] cells = new TextView[6];

        SixDigitPinInput(Context context, EditText backingInput) {
            super(context);
            this.backingInput = backingInput;

            // Configure backing EditText as a full-area invisible IME receiver so paste, autofill,
            // hardware keyboard, and TalkBack work natively while 6 visual squircle cells render on top.
            backingInput.setInputType(InputType.TYPE_CLASS_NUMBER);
            backingInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
            backingInput.setCursorVisible(false);
            backingInput.setTextColor(Color.TRANSPARENT);
            backingInput.setHintTextColor(Color.TRANSPARENT);
            backingInput.setBackground(null);
            backingInput.setSaveEnabled(false);
            backingInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);

            LinearLayout boxesRow = new LinearLayout(context);
            boxesRow.setOrientation(LinearLayout.HORIZONTAL);
            boxesRow.setGravity(Gravity.CENTER);
            for (int i = 0; i < 6; i++) {
                TextView cell = new TextView(context);
                cell.setGravity(Gravity.CENTER);
                cell.setTextSize(20f);
                cell.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                cell.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                cells[i] = cell;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(50), 1f);
                if (i > 0) lp.setMarginStart(dp(7));
                boxesRow.addView(cell, lp);
            }

            addView(boxesRow, new LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            addView(backingInput, new LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(50)));

            OnClickListener focusKeyboard = v -> {
                backingInput.requestFocus();
                backingInput.setSelection(backingInput.getText().length());
                InputMethodManager imm = context.getSystemService(InputMethodManager.class);
                if (imm != null) {
                    imm.showSoftInput(backingInput, InputMethodManager.SHOW_IMPLICIT);
                }
                syncCells(palette);
            };
            setOnClickListener(focusKeyboard);
            backingInput.setOnClickListener(focusKeyboard);
            backingInput.setOnFocusChangeListener((v, hasFocus) -> syncCells(palette));
            backingInput.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(Editable s) {
                    String clean = sanitizePinDigits(s);
                    if (s != null && !clean.equals(s.toString())) {
                        backingInput.setText(clean);
                        backingInput.setSelection(clean.length());
                        return;
                    }
                    syncCells(palette);
                }
            });

            bind(this, (v, p) -> syncCells(p));
        }

        private void syncCells(InstallerMiuixPrimitives.Palette p) {
            String digits = sanitizePinDigits(backingInput.getText());
            int activeIdx = activePinSlotIndex(digits.length(), backingInput.hasFocus());
            for (int i = 0; i < 6; i++) {
                boolean filled = i < digits.length();
                boolean cursor = i == activeIdx;
                cells[i].setText(filled ? Character.toString(digits.charAt(i)) : (cursor ? "│" : ""));
                cells[i].setTextColor(filled ? p.ink() : p.accent());
                int fill = (filled || cursor) ? p.primaryTile() : p.tile();
                int stroke = cursor ? p.accent() : 0;
                float strokePx = cursor ? Math.max(1f, dpF(1.2f)) : 0f;
                cells[i].setBackground(new InstallerMiuixPrimitives.SquircleDrawable(
                        fill, stroke, dp(14), strokePx));
            }
        }
    }

    /** Custom thin 6dp capsule progress bar matching HyperOS transfer bars. */
    static final class HyperProgressBar extends View {
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int percent = -1;
        private float indeterminatePhase = 0f;

        HyperProgressBar(Context context) {
            super(context);
        }

        void setColors(int trackColor, int fillColor) {
            trackPaint.setColor(trackColor);
            fillPaint.setColor(fillColor);
            invalidate();
        }

        void setProgressPercent(int percent) {
            this.percent = percent;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = h / 2f;
            canvas.drawRoundRect(0f, 0f, w, h, r, r, trackPaint);
            if (percent >= 0) {
                float clamped = Math.max(0.04f, Math.min(1f, percent / 100f));
                canvas.drawRoundRect(0f, 0f, w * clamped, h, r, r, fillPaint);
            } else {
                indeterminatePhase = (indeterminatePhase + 0.022f) % 1f;
                float segW = w * 0.34f;
                float start = (w + segW) * indeterminatePhase - segW;
                float left = Math.max(0f, start);
                float right = Math.min(w, start + segW);
                if (right > left) {
                    canvas.drawRoundRect(left, 0f, right, h, r, r, fillPaint);
                }
                if (isShown()) {
                    postInvalidateDelayed(16L);
                }
            }
        }
    }
}
