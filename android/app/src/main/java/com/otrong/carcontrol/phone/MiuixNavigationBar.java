package com.otrong.carcontrol.phone;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Outline;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeStyles;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Pure-Java HyperOS / MIUIX floating capsule 3-tab bottom navigation bar ({@code 座舱 · 无感 · 穿戴})
 * with live hardware {@code RenderEffect} frosted-glass backdrop blur (API 31+) and a continuous
 * finger-tracking sliding capsule indicator.
 */
final class MiuixNavigationBar extends FrameLayout {
    private final PhoneUiKit ui;
    private final Consumer<HomeLayoutMode.Tab> onTabSelected;
    private final MiuixUiPrimitives.BackdropBlurView backdropBlurView;
    private final View chromeOverlayView;
    private final View slidingPillView;
    private final LinearLayout tabsRow;
    private final Map<HomeLayoutMode.Tab, LinearLayout> tabContainers =
            new EnumMap<>(HomeLayoutMode.Tab.class);
    private final Map<HomeLayoutMode.Tab, TabIconView> tabIcons =
            new EnumMap<>(HomeLayoutMode.Tab.class);
    private final Map<HomeLayoutMode.Tab, TextView> tabLabels =
            new EnumMap<>(HomeLayoutMode.Tab.class);

    private HomeLayoutMode.Tab selectedTab = HomeLayoutMode.Tab.COCKPIT;
    private float scrollPosition = 0f;
    private ThemeStyles.Palette activePalette;
    private final int innerPadPx;
    private final int cellGapPx;
    private final int cellHeightPx;

    MiuixNavigationBar(
            Context context,
            PhoneUiKit ui,
            Consumer<HomeLayoutMode.Tab> onTabSelected) {
        super(context);
        this.ui = Objects.requireNonNull(ui, "ui");
        this.onTabSelected = onTabSelected == null ? tab -> {} : onTabSelected;
        this.innerPadPx = ui.dp(5);
        this.cellGapPx = ui.dp(4);
        this.cellHeightPx = ui.dp(48);

        int capsuleRadiusPx = ui.dp(25);
        setElevation(ui.dp(12));
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                int w = view.getWidth();
                int h = view.getHeight();
                if (w <= 0 || h <= 0) {
                    outline.setRect(0, 0, 0, 0);
                    return;
                }
                float cr = MiuixUiPrimitives.clampedCornerRadius(w, h, capsuleRadiusPx);
                outline.setRoundRect(0, 0, w, h, cr);
            }
        });
        setClipToOutline(false);
        setClipChildren(false);
        setClipToPadding(false);

        backdropBlurView = new MiuixUiPrimitives.BackdropBlurView(
                context, ui.dp(14), capsuleRadiusPx);
        addView(backdropBlurView, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        chromeOverlayView = new View(context);
        chromeOverlayView.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(chromeOverlayView, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        FrameLayout pillHost = new FrameLayout(context);
        pillHost.setPadding(innerPadPx, innerPadPx, innerPadPx, innerPadPx);
        pillHost.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        slidingPillView = new View(context);
        slidingPillView.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        pillHost.addView(slidingPillView, new LayoutParams(0, cellHeightPx, Gravity.START | Gravity.CENTER_VERTICAL));
        addView(pillHost, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        tabsRow = new LinearLayout(context);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabsRow.setGravity(Gravity.CENTER_VERTICAL);
        tabsRow.setPadding(innerPadPx, innerPadPx, innerPadPx, innerPadPx);
        tabsRow.setClipToPadding(false);

        for (HomeLayoutMode.Tab tab : HomeLayoutMode.Tab.values()) {
            LinearLayout cell = buildTabCell(context, tab);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, cellHeightPx, 1f);
            if (tab != HomeLayoutMode.Tab.COCKPIT) {
                lp.setMarginStart(cellGapPx);
            }
            tabsRow.addView(cell, lp);
            tabContainers.put(tab, cell);
        }
        addView(tabsRow, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        ui.themeStyles().bind(this, (view, palette) -> {
            this.activePalette = palette;
            backdropBlurView.setBlurEnabled(ui.isGlassEffectEnabled());
            applyBarChrome(palette);
            refreshTabStyles();
        });
    }

    void setBackdropBlurSource(View sourceView) {
        backdropBlurView.setSourceView(sourceView);
        applyBarChrome(activePalette);
    }

    void setGlassBlurEnabled(boolean enabled) {
        backdropBlurView.setBlurEnabled(enabled);
        applyBarChrome(activePalette);
    }

    void setBackdropFallbackColor(int color) {
        backdropBlurView.setFallbackBaseColor(color);
    }

    void invalidateBackdropBlur() {
        if (getVisibility() == View.VISIBLE && backdropBlurView.isLiveBlurActive()) {
            backdropBlurView.invalidate();
        }
    }

    private LinearLayout buildTabCell(Context context, HomeLayoutMode.Tab tab) {
        LinearLayout cell = new LinearLayout(context);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setFocusable(true);
        cell.setClickable(true);
        cell.setContentDescription(tab.label + "栏目");

        TabIconView iconView = new TabIconView(context, tab);
        cell.addView(iconView, new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));
        tabIcons.put(tab, iconView);

        TextView labelView = new TextView(context);
        labelView.setText(tab.label);
        labelView.setTextSize(11.5f);
        labelView.setSingleLine(true);
        labelView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        labelLp.topMargin = ui.dp(2);
        cell.addView(labelView, labelLp);
        tabLabels.put(tab, labelView);

        MiuixUiPrimitives.attachSpringPress(cell);
        cell.setOnClickListener(v -> {
            if (selectedTab != tab) {
                this.selectedTab = tab;
                this.onTabSelected.accept(tab);
            }
        });
        return cell;
    }

    void setSelectedTab(HomeLayoutMode.Tab tab) {
        HomeLayoutMode.Tab next = tab == null ? HomeLayoutMode.Tab.COCKPIT : tab;
        this.selectedTab = next;
        refreshTabStyles();
    }

    void setScrollPosition(float position) {
        float clamped = Math.max(0f, Math.min(2f, position));
        this.scrollPosition = clamped;
        HomeLayoutMode.Tab nearest = HomeLayoutMode.tabAt(Math.round(clamped));
        this.selectedTab = nearest;
        updateSlidingPillBounds();
        refreshTabStyles();
        invalidateBackdropBlur();
    }

    HomeLayoutMode.Tab selectedTab() {
        return selectedTab;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateSlidingPillBounds();
    }

    private void updateSlidingPillBounds() {
        int totalW = getWidth();
        if (totalW <= 0) return;
        int innerW = Math.max(0, totalW - innerPadPx * 2);
        float cellW = Math.max(0f, (innerW - cellGapPx * 2f) / 3f);
        int pillWidthPx = Math.max(1, Math.round(cellW));
        ViewGroup.LayoutParams lp = slidingPillView.getLayoutParams();
        if (lp.width != pillWidthPx) {
            lp.width = pillWidthPx;
            slidingPillView.setLayoutParams(lp);
        }
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        float offset = scrollPosition * (cellW + cellGapPx);
        slidingPillView.setTranslationX(rtl ? -offset : offset);
    }

    private void applyBarChrome(ThemeStyles.Palette palette) {
        boolean glass = ui.isGlassEffectEnabled();
        boolean liveBlur = glass && backdropBlurView.isLiveBlurActive();
        backdropBlurView.setFallbackBaseColor(PhoneUiKit.surfaceColor(PhoneUiKit.BG, palette));
        backdropBlurView.setVisibility(liveBlur ? View.VISIBLE : View.INVISIBLE);
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        setOutlineAmbientShadowColor(day ? 0x220F172A : 0x58000000);
        setOutlineSpotShadowColor(day ? 0x2C1E293B : 0x6B000000);

        int fill = MiuixUiPrimitives.glassChromeFill(palette, glass, liveBlur);
        int stroke = MiuixUiPrimitives.glassChromeStroke(palette, glass);
        float strokePx = ((stroke >>> 24) & 0xFF) == 0
                ? 0f
                : Math.max(1f, getResources().getDisplayMetrics().density * 0.7f);
        chromeOverlayView.setBackground(
                new MiuixUiPrimitives.SquircleDrawable(fill, stroke, ui.dp(25), strokePx));

        int activePillFill = day ? 0x22256FF0 : 0x33599CFF;
        slidingPillView.setBackground(new MiuixUiPrimitives.SquircleDrawable(
                activePillFill, 0, ui.dp(20), 0f));
        updateSlidingPillBounds();
    }

    private void refreshTabStyles() {
        int activeInk = PhoneUiKit.foreground(PhoneUiKit.MINT, activePalette);
        int inactiveInk = PhoneUiKit.foreground(PhoneUiKit.MUTED, activePalette);

        for (HomeLayoutMode.Tab tab : HomeLayoutMode.Tab.values()) {
            int idx = tab.ordinal();
            float weight = Math.max(0f, 1f - Math.abs(scrollPosition - idx));
            boolean active = tab == selectedTab;
            LinearLayout cell = tabContainers.get(tab);
            TabIconView icon = tabIcons.get(tab);
            TextView label = tabLabels.get(tab);
            if (cell == null || icon == null || label == null) continue;

            cell.setSelected(active);
            int blended = MiuixUiPrimitives.blendArgb(inactiveInk, activeInk, weight);
            icon.setTint(blended);
            label.setTextColor(blended);
            label.setTypeface(Typeface.create(
                    "sans-serif-medium", weight >= 0.5f ? Typeface.BOLD : Typeface.NORMAL));
        }
    }

    /**
     * Pure-Java vector icon renderer for Cockpit, Seamless, and Wearable tabs (0 XML drawables needed).
     */
    private static final class TabIconView extends View {
        private final HomeLayoutMode.Tab tab;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path path = new Path();

        TabIconView(Context context, HomeLayoutMode.Tab tab) {
            super(context);
            this.tab = tab;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(Color.WHITE);
        }

        void setTint(int color) {
            if (paint.getColor() != color) {
                paint.setColor(color);
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;
            float stroke = Math.max(1.8f, Math.min(w, h) * 0.095f);
            paint.setStrokeWidth(stroke);
            paint.setStyle(Paint.Style.STROKE);

            switch (tab) {
                case COCKPIT -> {
                    float padX = w * 0.13f;
                    float padY = h * 0.17f;
                    rect.set(padX, padY, w - padX, h - padY);
                    float r = Math.min(w, h) * 0.18f;
                    canvas.drawRoundRect(rect, r, r, paint);
                    canvas.drawLine(w * 0.29f, h * 0.62f, w * 0.49f, h * 0.62f, paint);
                    canvas.drawLine(w * 0.63f, h * 0.39f, w * 0.72f, h * 0.39f, paint);
                }
                case SEAMLESS -> {
                    rect.set(w * 0.12f, h * 0.22f, w * 0.88f, h * 0.98f);
                    canvas.drawArc(rect, 205f, 130f, false, paint);
                    rect.set(w * 0.27f, h * 0.38f, w * 0.73f, h * 0.84f);
                    canvas.drawArc(rect, 208f, 124f, false, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(w * 0.5f, h * 0.68f, stroke * 1.15f, paint);
                }
                case WEARABLE -> {
                    float cx = w * 0.5f;
                    float cy = h * 0.5f;
                    float dialR = Math.min(w, h) * 0.25f;
                    canvas.drawCircle(cx, cy, dialR, paint);
                    path.reset();
                    path.moveTo(w * 0.38f, cy - dialR * 0.92f);
                    path.lineTo(w * 0.41f, h * 0.13f);
                    path.lineTo(w * 0.59f, h * 0.13f);
                    path.lineTo(w * 0.62f, cy - dialR * 0.92f);
                    path.moveTo(w * 0.38f, cy + dialR * 0.92f);
                    path.lineTo(w * 0.41f, h * 0.87f);
                    path.lineTo(w * 0.59f, h * 0.87f);
                    path.lineTo(w * 0.62f, cy + dialR * 0.92f);
                    canvas.drawPath(path, paint);
                }
            }
        }
    }
}
