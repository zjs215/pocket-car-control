package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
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

import java.util.function.IntConsumer;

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

    enum StatusTone {
        READY,
        WARNING,
        INFO
    }

    static final class SegmentedTabBar {
        final LinearLayout root;
        final TextView[] tabs;
        private final PhoneUiKit kit;
        private final ThemeStyles themeStyles;
        private final IntConsumer onTabSelected;
        private int selectedIndex;

        SegmentedTabBar(PhoneUiKit kit,
                        ThemeStyles themeStyles,
                        LinearLayout root,
                        TextView[] tabs,
                        int initialSelectedIndex,
                        IntConsumer onTabSelected) {
            this.kit = kit;
            this.themeStyles = themeStyles;
            this.root = root;
            this.tabs = tabs;
            this.onTabSelected = onTabSelected;
            this.selectedIndex = clampIndex(initialSelectedIndex, tabs.length);
        }

        int selectedIndex() {
            return selectedIndex;
        }

        void select(int index, boolean notify) {
            int clamped = clampIndex(index, tabs.length);
            boolean changed = clamped != selectedIndex;
            selectedIndex = clamped;
            refreshStyles();
            if (notify && changed && onTabSelected != null) {
                onTabSelected.accept(selectedIndex);
            }
        }

        void setTabLabel(int index, String label) {
            if (index < 0 || index >= tabs.length) return;
            tabs[index].setText(label == null ? "" : label);
        }

        void refreshStyles() {
            themeStyles.bind(root, (target, palette) -> kit.applySegmentedTrackSurface(target, palette));
            for (int i = 0; i < tabs.length; i++) {
                final boolean active = (i == selectedIndex);
                themeStyles.bind(tabs[i], (target, palette) ->
                        kit.applySegmentedTabStyle((TextView) target, active, palette));
            }
        }

        private static int clampIndex(int index, int count) {
            if (count <= 0) return 0;
            if (index < 0) return 0;
            if (index >= count) return count - 1;
            return index;
        }
    }

    static final class CompactSwitchRow {
        final LinearLayout root;
        final TextView titleView;
        final TextView subtitleView;
        final Switch toggle;
        final TextView infoBadge;

        CompactSwitchRow(LinearLayout root,
                         TextView titleView,
                         TextView subtitleView,
                         Switch toggle,
                         TextView infoBadge) {
            this.root = root;
            this.titleView = titleView;
            this.subtitleView = subtitleView;
            this.toggle = toggle;
            this.infoBadge = infoBadge;
        }

        void setSubtitle(String copy) {
            String safe = copy == null ? "" : copy.trim();
            subtitleView.setText(safe);
            subtitleView.setVisibility(safe.isEmpty() ? View.GONE : View.VISIBLE);
        }

        void setEnabledState(boolean enabled) {
            toggle.setEnabled(enabled);
            root.setAlpha(enabled ? 1f : 0.55f);
        }
    }

    static final class HealthStatusBanner {
        final LinearLayout root;
        final View dot;
        final TextView summaryView;
        final TextView actionPill;
        private StatusTone currentTone;
        private Runnable currentAction;
        private final ThemeStyles themeStyles;
        private final PhoneUiKit kit;

        HealthStatusBanner(PhoneUiKit kit,
                           ThemeStyles themeStyles,
                           LinearLayout root,
                           View dot,
                           TextView summaryView,
                           TextView actionPill,
                           StatusTone initialTone,
                           Runnable initialAction) {
            this.kit = kit;
            this.themeStyles = themeStyles;
            this.root = root;
            this.dot = dot;
            this.summaryView = summaryView;
            this.actionPill = actionPill;
            this.currentTone = initialTone == null ? StatusTone.INFO : initialTone;
            this.currentAction = initialAction;
        }

        StatusTone tone() {
            return currentTone;
        }

        void update(StatusTone tone, String summaryText, String actionLabel, Runnable action) {
            this.currentTone = tone == null ? StatusTone.INFO : tone;
            this.currentAction = action;
            String safeSummary = summaryText == null ? "" : summaryText.trim();
            summaryView.setText(safeSummary);
            String safeAction = actionLabel == null ? "" : actionLabel.trim();
            boolean hasAction = !safeAction.isEmpty() && action != null;
            actionPill.setText(safeAction);
            actionPill.setVisibility(hasAction ? View.VISIBLE : View.GONE);
            root.setClickable(action != null);
            root.setFocusable(action != null);
            themeStyles.bind(root, (target, palette) -> kit.applyHealthBannerSurface(target, currentTone, palette));
            themeStyles.bind(dot, (target, palette) -> kit.applyHealthDotStyle(target, currentTone, palette));
            themeStyles.bind(actionPill, (target, palette) -> kit.applyHealthActionPillStyle((TextView) target, currentTone, palette));
        }

        void invokeCurrentAction() {
            if (currentAction != null) {
                currentAction.run();
            }
        }
    }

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
        if (clicked != null) {
            pill.setOnClickListener(view -> clicked.run());
        }
        return pill;
    }

    /**
     * Builds a compact tappable info icon badge ("ⓘ") for progressive disclosure of advanced rules.
     */
    TextView infoBadge(String accessibilityTitle, Runnable onInfoClick) {
        TextView badge = new TextView(activity);
        badge.setText("ⓘ");
        badge.setTextSize(12.5f);
        badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(6), dp(2), dp(6), dp(2));
        badge.setContentDescription((accessibilityTitle == null ? "" : accessibilityTitle) + "详细说明");
        badge.setClickable(true);
        badge.setFocusable(true);
        themeStyles.bind(badge, (target, palette) -> {
            boolean day = palette == ThemeStyles.DAY;
            ((TextView) target).setTextColor(foreground(MINT, palette));
            int fill = day ? 0x12256FF0 : 0x1F599CFF;
            int ripple = day ? 0x24256FF0 : 0x33599CFF;
            Drawable surface = squircle(fill, 0, 999);
            Drawable mask = squircle(Color.WHITE, 0, 999);
            target.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), surface, mask));
        });
        HandheldMotion.attachSpringPress(badge);
        if (onInfoClick != null) {
            badge.setOnClickListener(v -> onInfoClick.run());
        }
        return badge;
    }

    /**
     * Builds a standardized MIUIX switch row with a concise 1-2 line subtitle and an optional
     * progressive-disclosure {@code ⓘ} badge so detailed engineering rules don't bloat the main sheet.
     */
    CompactSwitchRow compactSwitchRow(String titleText,
                                      String subtitleText,
                                      boolean initialChecked,
                                      Runnable onInfoClick) {
        LinearLayout item = row();
        item.setMinimumHeight(dp(50));
        item.setPaddingRelative(0, dp(5), 0, dp(5));

        LinearLayout copy = column();
        LinearLayout titleLine = row();
        TextView titleView = text(titleText, 15, INK, false);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleLine.addView(titleView, new LinearLayout.LayoutParams(-2, -2));

        TextView badge = null;
        if (onInfoClick != null) {
            badge = infoBadge(titleText, onInfoClick);
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
            badgeLp.setMarginStart(dp(5));
            titleLine.addView(badge, badgeLp);
        }
        add(copy, titleLine, 0);

        String safeSub = subtitleText == null ? "" : subtitleText.trim();
        TextView subView = text(safeSub, 12, MUTED, false);
        subView.setLineSpacing(dp(2), 1f);
        subView.setMaxLines(2);
        subView.setEllipsize(TextUtils.TruncateAt.END);
        subView.setVisibility(safeSub.isEmpty() ? View.GONE : View.VISIBLE);
        add(copy, subView, 2);

        LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(0, -2, 1f);
        copyLp.setMarginEnd(dp(10));
        item.addView(copy, copyLp);

        Switch toggle = styledSwitch(titleText);
        toggle.setChecked(initialChecked);
        item.addView(toggle, new LinearLayout.LayoutParams(-2, -2));

        item.setOnClickListener(v -> {
            if (toggle.isEnabled()) {
                toggle.toggle();
            }
        });
        return new CompactSwitchRow(item, titleView, subView, toggle, badge);
    }

    /**
     * Builds a compact status indicator capsule strip with a semantic color dot, concise diagnosis,
     * and an optional right-aligned action capsule (replacing multi-line permission walls).
     */
    HealthStatusBanner healthStatusBanner(StatusTone initialTone,
                                          String initialSummary,
                                          String initialActionLabel,
                                          Runnable initialAction) {
        LinearLayout box = row();
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPaddingRelative(dp(12), dp(9), dp(10), dp(9));

        View dot = new View(activity);
        dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(7), dp(7));
        dotLp.setMarginEnd(dp(8));
        box.addView(dot, dotLp);

        TextView summary = text("", 12, INK, false);
        summary.setLineSpacing(dp(2), 1f);
        summary.setMaxLines(2);
        summary.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(summary, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView pill = new TextView(activity);
        pill.setTextSize(12f);
        pill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pill.setSingleLine(true);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(9), dp(4), dp(8), dp(4));
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(-2, -2);
        pillLp.setMarginStart(dp(8));
        box.addView(pill, pillLp);

        HealthStatusBanner banner = new HealthStatusBanner(
                this, themeStyles, box, dot, summary, pill, initialTone, initialAction);
        HandheldMotion.attachSpringPress(box);
        HandheldMotion.attachSpringPress(pill);
        box.setOnClickListener(v -> banner.invokeCurrentAction());
        pill.setOnClickListener(v -> banner.invokeCurrentAction());
        banner.update(initialTone, initialSummary, initialActionLabel, initialAction);
        return banner;
    }

    /**
     * Builds a HyperOS MIUIX concentric capsule segmented switcher track (15dp outer trough +
     * 12dp inner floating active pill, zero nested double borders).
     */
    SegmentedTabBar segmentedTabBar(String[] labels,
                                    int initialSelectedIndex,
                                    IntConsumer onTabSelected) {
        String[] safeLabels = (labels == null || labels.length == 0) ? new String[]{""} : labels;
        LinearLayout track = row();
        track.setGravity(Gravity.CENTER_VERTICAL);
        int trackPad = dp(3);
        track.setPadding(trackPad, trackPad, trackPad, trackPad);

        TextView[] tabViews = new TextView[safeLabels.length];
        for (int i = 0; i < safeLabels.length; i++) {
            TextView tab = new TextView(activity);
            tab.setText(safeLabels[i] == null ? "" : safeLabels[i]);
            tab.setTextSize(13f);
            tab.setSingleLine(true);
            tab.setEllipsize(TextUtils.TruncateAt.END);
            tab.setGravity(Gravity.CENTER);
            tab.setMinHeight(dp(36));
            tab.setMinimumHeight(dp(36));
            tab.setPadding(dp(10), dp(5), dp(10), dp(5));
            tab.setClickable(true);
            tab.setFocusable(true);
            HandheldMotion.attachSpringPress(tab);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(36), 1f);
            if (i > 0) {
                lp.setMarginStart(dp(3));
            }
            track.addView(tab, lp);
            tabViews[i] = tab;
        }

        final SegmentedTabBar bar = new SegmentedTabBar(
                this, themeStyles, track, tabViews, initialSelectedIndex, onTabSelected);
        for (int i = 0; i < tabViews.length; i++) {
            final int tabIdx = i;
            tabViews[i].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    bar.select(tabIdx, true);
                }
            });
        }
        bar.refreshStyles();
        return bar;
    }

    private void applySegmentedTrackSurface(View target, ThemeStyles.Palette palette) {
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        int trackFill = day ? 0x0F0F172A : 0x1AFFFFFF;
        target.setBackground(new SquircleDrawable(trackFill, 0, dp(15), 0f));
    }

    private void applySegmentedTabStyle(TextView tab, boolean active, ThemeStyles.Palette palette) {
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        int radiusPx = dp(12);
        int ripple = rippleColor(palette);
        tab.setSelected(active);
        if (active) {
            float density = activity.getResources().getDisplayMetrics().density;
            int fill = day
                    ? 0xFFFFFFFF
                    : (glassEffectEnabled ? 0x33599CFF : surfaceColor(PRIMARY_CONTROL, palette));
            int stroke = day ? 0x160F172A : 0x36599CFF;
            float strokePx = Math.max(1f, density * 0.75f);
            int dayAccent = (palette != null && palette != ThemeStyles.DAY) ? palette.accent() : MiuixUiPrimitives.HYPER_BLUE_DAY;
            int textColor = day ? dayAccent : Color.WHITE;
            tab.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tab.setTextColor(textColor);
            Drawable surface = new SquircleDrawable(fill, stroke, radiusPx, strokePx);
            Drawable mask = new SquircleDrawable(Color.WHITE, 0, radiusPx, 0f);
            tab.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), surface, mask));
        } else {
            tab.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tab.setTextColor(day ? 0xFF556173 : foreground(MUTED, palette));
            Drawable mask = new SquircleDrawable(Color.WHITE, 0, radiusPx, 0f);
            tab.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), null, mask));
        }
    }

    /**
     * Builds an inline compact parameter chip (e.g., "断开 3 分钟后 ▾", "电量 ≤ 20% ▾", "一键无感直控").
     */
    TextView inlineValueChip(String label, Runnable onClick) {
        TextView chip = new TextView(activity);
        chip.setText(label);
        chip.setTextSize(12.5f);
        chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        chip.setSingleLine(true);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(11), dp(6), dp(11), dp(6));
        chip.setClickable(true);
        chip.setFocusable(true);
        themeStyles.bind(chip, (target, palette) -> {
            ((TextView) target).setTextColor(foreground(MINT, palette));
            int fill = surfaceColor(CONTROL, palette);
            int ripple = rippleColor(palette);
            Drawable surface = squircle(fill, 0, 999);
            Drawable mask = squircle(Color.WHITE, 0, 999);
            target.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), surface, mask));
        });
        HandheldMotion.attachSpringPress(chip);
        if (onClick != null) {
            chip.setOnClickListener(v -> onClick.run());
        }
        return chip;
    }

    /**
     * Builds a scannable 2-column grid of compact scope/rule tags (e.g. "✓ 品牌与表盘", "ⓘ 账本独立导 CSV")
     * to replace long bullet-list paragraphs in backup, migration, and rehearsal sheets.
     */
    LinearLayout scopeTagGroup(String[] tags) {
        LinearLayout wrapper = column();
        if (tags == null || tags.length == 0) {
            return wrapper;
        }
        for (int i = 0; i < tags.length; i += 2) {
            LinearLayout pair = row();
            TextView left = buildScopeTagCell(tags[i]);
            pair.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));
            if (i + 1 < tags.length) {
                TextView right = buildScopeTagCell(tags[i + 1]);
                LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, -2, 1f);
                rightLp.setMarginStart(dp(6));
                pair.addView(right, rightLp);
            }
            add(wrapper, pair, i == 0 ? 0 : 6);
        }
        return wrapper;
    }

    private TextView buildScopeTagCell(String rawTag) {
        String safe = rawTag == null ? "" : rawTag.trim();
        boolean isNote = safe.startsWith("ⓘ") || safe.startsWith("✕");
        TextView cell = new TextView(activity);
        cell.setText(safe);
        cell.setTextSize(12f);
        cell.setSingleLine(true);
        cell.setEllipsize(TextUtils.TruncateAt.END);
        cell.setPaddingRelative(dp(10), dp(7), dp(10), dp(7));
        themeStyles.bind(cell, (target, palette) -> {
            ((TextView) target).setTextColor(foreground(isNote ? MUTED : INK, palette));
            target.setBackground(squircle(surfaceColor(CONTROL, palette), 0, 12));
        });
        return cell;
    }

    /**
     * Builds a zero-dependency collapsible text disclosure block so verbose manual system menu paths
     * stay folded out of sight until the user explicitly taps to expand them.
     */
    LinearLayout collapsibleDetailRow(String collapsedTitle,
                                      String expandedTitle,
                                      String detailBody) {
        LinearLayout wrapper = column();
        TextView trigger = text(collapsedTitle, 12, MINT, false);
        trigger.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        trigger.setPaddingRelative(dp(2), dp(6), dp(8), dp(6));
        trigger.setClickable(true);
        trigger.setFocusable(true);

        TextView detail = text(detailBody == null ? "" : detailBody.trim(), 12, MUTED, false);
        detail.setLineSpacing(dp(2), 1f);
        detail.setPaddingRelative(dp(10), dp(8), dp(10), dp(8));
        bindSurface(detail, CONTROL, 12);
        detail.setVisibility(View.GONE);

        trigger.setOnClickListener(v -> {
            boolean willShow = detail.getVisibility() != View.VISIBLE;
            detail.setVisibility(willShow ? View.VISIBLE : View.GONE);
            trigger.setText(willShow ? expandedTitle : collapsedTitle);
        });
        add(wrapper, trigger, 0);
        add(wrapper, detail, 2);
        return wrapper;
    }

    private void applyHealthBannerSurface(View target, StatusTone tone, ThemeStyles.Palette palette) {
        boolean day = palette == ThemeStyles.DAY;
        int fill;
        if (tone == StatusTone.WARNING) {
            fill = day ? 0xFFFFF4E5 : 0x33F59E0B;
        } else if (tone == StatusTone.READY) {
            fill = day ? 0xFFEEF9F2 : 0x2210B981;
        } else {
            fill = surfaceColor(CONTROL, palette);
        }
        Drawable surface = squircle(fill, 0, 15);
        Drawable mask = squircle(Color.WHITE, 0, 15);
        target.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor(palette)), surface, mask));
    }

    private void applyHealthDotStyle(View target, StatusTone tone, ThemeStyles.Palette palette) {
        boolean day = palette == ThemeStyles.DAY;
        int dotColor;
        if (tone == StatusTone.WARNING) {
            dotColor = day ? 0xFFD97706 : 0xFFF59E0B;
        } else if (tone == StatusTone.READY) {
            dotColor = day ? 0xFF16A34A : 0xFF34D399;
        } else {
            dotColor = foreground(MINT, palette);
        }
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(dotColor);
        target.setBackground(circle);
    }

    private void applyHealthActionPillStyle(TextView pill, StatusTone tone, ThemeStyles.Palette palette) {
        boolean day = palette == ThemeStyles.DAY;
        int textColor;
        int fill;
        if (tone == StatusTone.WARNING) {
            textColor = day ? 0xFFB45309 : 0xFFFBBF24;
            fill = day ? 0x1FD97706 : 0x2EF59E0B;
        } else if (tone == StatusTone.READY) {
            textColor = day ? 0xFF15803D : 0xFF6EE7B7;
            fill = day ? 0x1A16A34A : 0x2910B981;
        } else {
            textColor = foreground(MINT, palette);
            fill = day ? 0x16256FF0 : 0x26599CFF;
        }
        pill.setTextColor(textColor);
        Drawable surface = squircle(fill, 0, 999);
        Drawable mask = squircle(Color.WHITE, 0, 999);
        pill.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor(palette)), surface, mask));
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
