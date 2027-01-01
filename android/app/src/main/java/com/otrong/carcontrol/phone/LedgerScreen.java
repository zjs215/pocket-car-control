package com.otrong.carcontrol.phone;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.AnchoredGlassBarHost;
import com.otrong.carcontrol.handheld.BackdropBlurView;
import com.otrong.carcontrol.handheld.HandheldMotion;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.CharacterCodingException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

final class LedgerScreen {
    static final int FAB_SIZE_DP = 54;
    static final int HEADER_ICON_BUTTON_SIZE_DP = 40;
    static final int PAGE_SCROLL_BOTTOM_PADDING_DP = 92;
    private static final int MAX_INITIAL_TIMELINE_ITEMS = 120;
    static final int IMPORT_REQUEST = MainActivityRequestCodes.LEDGER_IMPORT_CSV_REQUEST;
    static final int EXPORT_REQUEST = MainActivityRequestCodes.LEDGER_EXPORT_CSV_REQUEST;
    private static final DateTimeFormatter MONTH_TEXT = DateTimeFormatter.ofPattern("uuuu 年 M 月", Locale.ROOT);
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("M月d日", Locale.ROOT);
    private static final DateTimeFormatter TIME_ONLY = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final DateTimeFormatter EXPORT_STAMP = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss", Locale.ROOT);

    static String resolveSettingsVehicleScope(String selectedVehicle, String activeVehicleId, String brandId) {
        if (selectedVehicle != null && !selectedVehicle.isEmpty()) {
            return selectedVehicle;
        }
        if (activeVehicleId != null && !activeVehicleId.isEmpty()) {
            return activeVehicleId;
        }
        return brandId != null ? brandId : "";
    }

    private final LedgerUi ui;
    private final LedgerStore store;
    private final SharedPreferences homeDisplayPrefs;
    private final LinearLayout homePanel, scrollContent, filterChips, timelineContainer, telemetryContainer;
    private final LinearLayout homeChargeInline, emptyAddWrap;
    private final FrameLayout page, sceneLayer;
    private final AnchoredGlassBarHost headerGlassHost;
    private final LinearLayout headerColumn;
    private final ScrollView scrollView;
    private final BackdropBlurView topBlurView;
    private final View topChromeOverlay, headerDivider;
    private final TextView pageTitleView;

    private final TextView homeTotal, homeCount, homeChargeKwh, homeAllTotal, homeEmpty;
    private final LedgerCharts.EnergyBarView homeEnergyBar;

    private final TextView monthTotal, monthCount, momBadge, allTotal, monthStatus, distributionLabel;
    private final LinearLayout filterBar;
    private final HorizontalScrollView chipScroll;
    private final TextView filterCaption, filterSubtotal, filterComparison;
    private final EnumMap<LedgerEntry.Category, LedgerAnalytics.CategoryShare> monthShares =
            new EnumMap<>(LedgerEntry.Category.class);
    private Map<LedgerEntry.Category, LedgerStore.Totals> previousCategories = Map.of();
    private final LedgerCharts.EnergyBarView monthEnergyBar;
    private final LedgerCharts.SixMonthTrendView trendView;
    private final Button monthSelector;
    private final Button vehicleScope, assignMonth;
    private String selectedVehicle;
    private final View floatingButton;
    private final Button quickChargeBtn;
    private final Rect visibleBounds = new Rect();
    private final int[] fabPosition = new int[2];
    private final View pageFloatingButton;

    private ThemeStyles.Palette activeHeaderPalette;
    private LedgerEditor editor;
    private LedgerSettingsSheet settingsSheet;
    private Dialog receiptDialog;
    private ValueAnimator totalAnimator;
    private long displayedMonthCents = -1L;
    private boolean transferBusy;

    private final LedgerSettingsSheet.DataTransferActions pageTransferActions =
            new LedgerSettingsSheet.DataTransferActions() {
                @Override public void onImportCsv() { pickCsv(false); }
                @Override public void onExportCsv() { pickCsv(true); }
                @Override public boolean isBusy() { return transferBusy; }
            };

    private YearMonth selectedMonth = YearMonth.now();
    private YearMonth readyMonth;
    private LedgerEntry.Category filter;
    private List<LedgerEntry> monthlyEntries = new ArrayList<>();
    private boolean showAllTimelineItems;
    private boolean enabled, pageOpen, destroyed;
    private int monthRequest;
    private int homeRequest;

    LedgerScreen(Activity activity, ThemeStyles styles, ThemeDialogs dialogs, Runnable open, Runnable close) {
        ui = new LedgerUi(activity, styles, dialogs);
        store = new LedgerStore(activity);
        homeDisplayPrefs = activity.getSharedPreferences("home_display", Context.MODE_PRIVATE);
        floatingButton = ui.addButton("记一笔", FAB_SIZE_DP, () -> openEditor(null, LedgerEntry.Category.CHARGE));
        floatingButton.setElevation(ui.dp(6));
        floatingButton.setVisibility(View.GONE);

        // ======================== 1. HOME SUMMARY CARD ========================
        homePanel = ui.panel(false);
        LinearLayout header = ui.row();
        header.addView(ui.walletIcon(), new LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)));
        ui.weight(header, ui.heading("用车账本", 17.5f), 7);
        quickChargeBtn = ui.glowPillButton(
                "快记充电", R.drawable.ic_ledger_charge, false,
                () -> openEditor(null, LedgerEntry.Category.CHARGE));
        header.addView(quickChargeBtn);
        Button openBtn = ui.mutedButton("账本", R.drawable.ic_ledger_forward, open);
        openBtn.setMinHeight(ui.dp(34));
        openBtn.setMinimumHeight(ui.dp(34));
        openBtn.setPadding(ui.dp(8), ui.dp(2), ui.dp(4), ui.dp(2));
        header.addView(openBtn);
        ui.add(homePanel, header, 0);

        homeTotal = ui.text("—", 28f, LedgerUi.Tone.INK, true);
        homeCount = ui.text("", 12f, LedgerUi.Tone.MUTED, false);

        homeChargeInline = ui.row();
        homeChargeInline.setVisibility(View.GONE);
        TextView dotSep = ui.text(" · ", 12f, LedgerUi.Tone.MUTED, false);
        homeChargeInline.addView(dotSep);
        ImageView boltIcon = new ImageView(activity);
        boltIcon.setImageResource(R.drawable.ic_ledger_bolt);
        boltIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        boltIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        styles.bind(boltIcon, (v, palette) -> ((ImageView) v).setImageTintList(
                ColorStateList.valueOf(LedgerEntry.Category.CHARGE.colorForDay(
                        MiuixUiPrimitives.isDayPalette(palette)))));
        LinearLayout.LayoutParams boltLp = new LinearLayout.LayoutParams(ui.dp(12.5f), ui.dp(12.5f));
        boltLp.setMarginEnd(ui.dp(2.5f));
        homeChargeInline.addView(boltIcon, boltLp);
        homeChargeKwh = ui.text("", 12f, LedgerUi.Tone.CHARGE, true);
        homeChargeInline.addView(homeChargeKwh);

        LinearLayout homeMetaLine = ui.row();
        homeMetaLine.addView(homeCount);
        homeMetaLine.addView(homeChargeInline);

        LinearLayout overview = ui.row();
        LinearLayout overviewLabel = ui.column();
        ui.add(overviewLabel, ui.text("本月实付", 11.8f, LedgerUi.Tone.MUTED, false), 0);
        ui.add(overviewLabel, homeMetaLine, 2);
        ui.weight(overview, overviewLabel, 0);
        overview.addView(homeTotal);

        LinearLayout summaryTile = ui.insetPanel();
        ui.add(summaryTile, overview, 0);
        homeEnergyBar = new LedgerCharts.EnergyBarView(activity, styles, true, null);
        homeEnergyBar.setVisibility(View.GONE);
        ui.add(summaryTile, homeEnergyBar, 8);

        homeAllTotal = ui.text("—", 12.5f, LedgerUi.Tone.INK, true);
        LinearLayout allOverview = ui.row();
        ui.weight(allOverview, ui.text("累计养车", 11.8f, LedgerUi.Tone.MUTED, false), 0);
        allOverview.addView(homeAllTotal);
        ui.add(summaryTile, allOverview, 7);
        ui.clickable(summaryTile, 18, open);
        ui.add(homePanel, summaryTile, 10);

        homeEmpty = ui.text("", 12.2f, LedgerUi.Tone.MUTED, false);
        homeEmpty.setVisibility(View.GONE);
        ui.add(homePanel, homeEmpty, 4);
        homePanel.setVisibility(View.GONE);

        // ======================== 2. FULL LEDGER PAGE ========================
        page = new FrameLayout(activity);
        page.setVisibility(View.GONE);
        page.setClickable(true);
        page.setAccessibilityPaneTitle("用车账本");

        // Underlying Aurora Glass Scene Layer (acts as live blur source with day/night base color)
        sceneLayer = new FrameLayout(activity);
        ui.background(sceneLayer, 0);

        scrollView = new ScrollView(activity);
        scrollView.setClipToPadding(false);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setOnScrollChangeListener((v, sx, sy, osx, osy) -> syncHeaderScroll());
        scrollContent = ui.column();
        scrollContent.setPadding(ui.dp(14), ui.dp(62), ui.dp(14), ui.dp(PAGE_SCROLL_BOTTOM_PADDING_DP));
        scrollView.addView(scrollContent, new ScrollView.LayoutParams(-1, -2));
        sceneLayer.addView(scrollView, new FrameLayout.LayoutParams(-1, -1));
        page.addView(sceneLayer, new FrameLayout.LayoutParams(-1, -1));

        // Seamless Edge-to-Edge HyperOS Pinned Header (symmetrical: [Back 40dp] --- Title --- [Settings 40dp])
        headerGlassHost = new AnchoredGlassBarHost(activity);
        topBlurView = new BackdropBlurView(activity, ui.dp(22), 0f);
        topBlurView.setSourceView(sceneLayer);
        topBlurView.setAlpha(0f);
        topBlurView.setVisibility(View.INVISIBLE);
        headerGlassHost.addView(topBlurView, new FrameLayout.LayoutParams(-1, -1));

        topChromeOverlay = new View(activity);
        topChromeOverlay.setAlpha(0f);
        topChromeOverlay.setVisibility(View.INVISIBLE);
        topChromeOverlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        headerGlassHost.addView(topChromeOverlay, new FrameLayout.LayoutParams(-1, -1));

        headerColumn = ui.column();
        headerColumn.setPadding(0, ui.dp(6), 0, 0);
        FrameLayout toolbarRow = new FrameLayout(activity);
        toolbarRow.setPadding(ui.dp(14), 0, ui.dp(14), 0);

        int headerBtnSize = ui.dp(HEADER_ICON_BUTTON_SIZE_DP);
        ImageButton backButton = ui.circleGlassButton(R.drawable.ic_ledger_back, "返回", close);
        backButton.setPadding(ui.dp(9f), ui.dp(9f), ui.dp(9.5f), ui.dp(9f));
        toolbarRow.addView(backButton, new FrameLayout.LayoutParams(
                headerBtnSize, headerBtnSize, Gravity.START | Gravity.CENTER_VERTICAL));

        pageTitleView = ui.heading("用车账本", 19.5f);
        toolbarRow.addView(pageTitleView, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        ImageButton topSettingsBtn = ui.circleGlassButton(
                R.drawable.ic_settings, "账本设置",
                () -> openSettingsSheet(null, null, null, pageTransferActions));
        topSettingsBtn.setScaleType(ImageView.ScaleType.CENTER);
        topSettingsBtn.setPadding(0, 0, 0, 0);
        toolbarRow.addView(topSettingsBtn, new FrameLayout.LayoutParams(
                headerBtnSize, headerBtnSize, Gravity.END | Gravity.CENTER_VERTICAL));
        headerColumn.addView(toolbarRow, new LinearLayout.LayoutParams(-1, ui.dp(50)));

        headerDivider = new View(activity);
        headerDivider.setAlpha(0f);
        headerDivider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        headerColumn.addView(headerDivider, new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(0.8f))));

        headerGlassHost.addView(headerColumn, new FrameLayout.LayoutParams(-1, -2));
        headerGlassHost.setAnchorContentView(headerColumn);
        page.addView(headerGlassHost, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // Bottom-right thumb-zone Floating Action Button matching cockpit habit
        pageFloatingButton = ui.addButton("记一笔", FAB_SIZE_DP, () -> openEditor(null, null));
        pageFloatingButton.setElevation(ui.dp(6));
        FrameLayout.LayoutParams pageFabBounds = new FrameLayout.LayoutParams(
                ui.dp(FAB_SIZE_DP), ui.dp(FAB_SIZE_DP), Gravity.END | Gravity.BOTTOM);
        pageFabBounds.setMarginEnd(ui.dp(16));
        pageFabBounds.bottomMargin = ui.dp(18);
        page.addView(pageFloatingButton, pageFabBounds);

        styles.bind(headerGlassHost, (target, palette) -> {
            activeHeaderPalette = palette;
            topBlurView.setFallbackBaseColor(LedgerUi.colors(palette).background());
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            headerDivider.setBackgroundColor(day ? 0x16111827 : 0x22FFFFFF);
            syncHeaderScroll();
        });

        // Hero Monthly Overview Card (neutral MIUIX glass card, aligned with PhoneCockpitCard)
        LinearLayout heroCard = ui.panel(false);
        attachMonthSwipeGesture(heroCard);

        LinearLayout monthRow = ui.row();
        ImageButton prevMonthBtn = ui.circleGlassButton(R.drawable.ic_ledger_back, "上个月", () -> shiftMonth(-1));
        prevMonthBtn.setPadding(ui.dp(8f), ui.dp(8f), ui.dp(8.5f), ui.dp(8f));
        monthRow.addView(prevMonthBtn, new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)));

        LinearLayout selectorWrap = ui.row();
        selectorWrap.setGravity(Gravity.CENTER);
        monthSelector = ui.button("", LedgerUi.Action.QUIET, this::chooseMonth);
        monthSelector.setMinHeight(ui.dp(36));
        monthSelector.setMinimumHeight(ui.dp(36));
        monthSelector.setPadding(ui.dp(12), ui.dp(3), ui.dp(10), ui.dp(3));
        monthSelector.setTextSize(15f);
        monthSelector.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        monthSelector.setGravity(Gravity.CENTER);
        ui.attachTrailingIcon(monthSelector, R.drawable.ic_chevron_down, 13.5f, LedgerUi.Tone.ACCENT);
        selectorWrap.addView(monthSelector);
        ui.weight(monthRow, selectorWrap, 4);

        ImageButton nextMonthBtn = ui.circleGlassButton(R.drawable.ic_ledger_forward, "下个月", () -> shiftMonth(1));
        nextMonthBtn.setPadding(ui.dp(8.5f), ui.dp(8f), ui.dp(8f), ui.dp(8f));
        LinearLayout.LayoutParams nextBounds = new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36));
        nextBounds.setMarginStart(ui.dp(4));
        monthRow.addView(nextMonthBtn, nextBounds);
        ui.add(heroCard, monthRow, 0);
        vehicleScope = ui.button("家庭合计", LedgerUi.Action.QUIET,
                () -> LedgerVehicles.choose(ui, true, true, this::selectVehicle));
        ui.attachTrailingIcon(vehicleScope, R.drawable.ic_chevron_down, 13.5f, LedgerUi.Tone.ACCENT);
        ui.add(heroCard, vehicleScope, 2);
        assignMonth = ui.button("分配本月未归属账目", LedgerUi.Action.NORMAL, this::assignUnassigned);
        assignMonth.setVisibility(View.GONE);
        ui.add(heroCard, assignMonth, 4);

        LinearLayout totalMetaRow = ui.row();
        ui.weight(totalMetaRow, ui.text("当月实付合计（左右轻扫可切月）", 11.5f, LedgerUi.Tone.MUTED, false), 0);
        momBadge = ui.microTag("", null);
        momBadge.setVisibility(View.GONE);
        totalMetaRow.addView(momBadge);
        ui.add(heroCard, totalMetaRow, 8);

        monthTotal = ui.text("—", 33f, LedgerUi.Tone.INK, true);
        monthCount = ui.text("", 12.8f, LedgerUi.Tone.MUTED, false);
        LinearLayout figuresRow = ui.row();
        ui.weight(figuresRow, monthTotal, 0);
        figuresRow.addView(monthCount);
        ui.add(heroCard, figuresRow, 2);

        // Energy & Discount Telemetry Capsules (borderless tonal capsules, vector micro-icons)
        telemetryContainer = ui.column();
        telemetryContainer.setVisibility(View.GONE);
        ui.add(heroCard, telemetryContainer, 8);

        // Interactive Segmented Category Distribution Bar
        monthEnergyBar = new LedgerCharts.EnergyBarView(activity, styles, false, this::toggleFilter);
        monthEnergyBar.setVisibility(View.GONE);
        ui.add(heroCard, monthEnergyBar, 10);

        distributionLabel = ui.text("", 11.8f, LedgerUi.Tone.MUTED, false);
        distributionLabel.setVisibility(View.GONE);
        ui.add(heroCard, distributionLabel, 6);

        // 6-Month Interactive Trend Chart
        LinearLayout trendHeader = ui.row();
        ui.weight(trendHeader, ui.text("近 6 个月趋势", 11.5f, LedgerUi.Tone.MUTED, true), 0);
        allTotal = ui.text("—", 12f, LedgerUi.Tone.INK, true);
        allTotal.setPaddingRelative(ui.dp(6), 0, 0, 0);
        trendHeader.addView(allTotal);
        ui.add(heroCard, trendHeader, 12);

        trendView = new LedgerCharts.SixMonthTrendView(activity, styles, targetMonth -> {
            if (!targetMonth.equals(selectedMonth)) {
                heroCard.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                selectedMonth = targetMonth;
                showAllTimelineItems = false;
                updateMonthSelector();
                refreshMonth();
            }
        });
        ui.add(heroCard, trendView, 4);
        ui.add(scrollContent, heroCard, 4);

        // Filter Header & Category Chips (CHARGE First)
        LinearLayout sectionTitleRow = ui.row();
        ui.weight(sectionTitleRow, ui.heading("账目时间轴", 16.5f), 0);
        ui.add(scrollContent, sectionTitleRow, 12);

        chipScroll = new HorizontalScrollView(activity);
        chipScroll.setHorizontalScrollBarEnabled(false);
        filterChips = ui.row();
        chipScroll.addView(filterChips, new HorizontalScrollView.LayoutParams(-2, -2));
        ui.add(scrollContent, chipScroll, 7);
        filterComparison = ui.text("", 12.5f, LedgerUi.Tone.INK, true);
        filterComparison.setVisibility(View.GONE);
        filterComparison.setPaddingRelative(ui.dp(4), 0, ui.dp(4), 0);
        ui.add(scrollContent, filterComparison, 9);

        // Keep the subtotal and reset action in reach even after scrolling past all category chips.
        filterBar = ui.row();
        filterBar.setVisibility(View.GONE);
        filterBar.setElevation(ui.dp(3));
        filterBar.setClickable(true);
        filterBar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        styles.bind(filterBar, (view, palette) ->
                view.setBackgroundColor(LedgerUi.colors(palette).surface() | 0xFF000000));
        LinearLayout amounts = ui.column();
        amounts.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        filterCaption = ui.text("", 12f, LedgerUi.Tone.MUTED, true);
        filterSubtotal = ui.text("", 21f, LedgerUi.Tone.INK, true);
        ui.add(amounts, filterCaption, 0);
        ui.add(amounts, filterSubtotal, 2);
        ui.weight(filterBar, amounts, 0);
        filterBar.addView(ui.button("看全部", LedgerUi.Action.NORMAL, () -> toggleFilter(null)));
        page.addView(filterBar, page.indexOfChild(pageFloatingButton),
                new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        sizeFilterBar(0, 0, 0);
        filterBar.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (v.getHeight() > 0) {
                int bottom = Math.max(v.getHeight() + ui.dp(6), ui.dp(PAGE_SCROLL_BOTTOM_PADDING_DP)
                        + pageFabBounds.bottomMargin - ui.dp(18));
                scrollContent.setPadding(scrollContent.getPaddingLeft(), scrollContent.getPaddingTop(),
                        scrollContent.getPaddingRight(), bottom);
            }
        });

        monthStatus = ui.text("正在加载账目…", 13.5f, LedgerUi.Tone.MUTED, false);
        monthStatus.setGravity(Gravity.CENTER);
        monthStatus.setPadding(0, ui.dp(22), 0, ui.dp(8));
        ui.add(scrollContent, monthStatus, 4);

        emptyAddWrap = ui.row();
        emptyAddWrap.setGravity(Gravity.CENTER);
        emptyAddWrap.setPadding(0, 0, 0, ui.dp(14));
        emptyAddWrap.setVisibility(View.GONE);
        Button emptyAddBtn = ui.glowPillButton(
                "记一笔", R.drawable.ic_ledger_add, false, false,
                () -> openEditor(null, null));
        emptyAddWrap.addView(emptyAddBtn);
        ui.add(scrollContent, emptyAddWrap, 4);

        timelineContainer = ui.column();
        ui.add(scrollContent, timelineContainer, 4);

        if (Build.VERSION.SDK_INT >= 30) {
            page.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bounds = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                headerColumn.setPadding(bounds.left, ui.dp(6) + bounds.top, bounds.right, 0);
                scrollContent.setPadding(
                        ui.dp(14) + bounds.left,
                        ui.dp(62) + bounds.top,
                        ui.dp(14) + bounds.right,
                        ui.dp(PAGE_SCROLL_BOTTOM_PADDING_DP) + bounds.bottom);
                pageFabBounds.setMarginEnd(ui.dp(16) + bounds.right);
                pageFabBounds.bottomMargin = ui.dp(18) + bounds.bottom;
                pageFloatingButton.setLayoutParams(pageFabBounds);
                sizeFilterBar(bounds.left, bounds.right, bounds.bottom);
                return insets;
            });
        }
        updateMonthSelector();
        renderFilterChips();
    }

    private void sizeFilterBar(int left, int right, int bottom) {
        filterBar.setMinimumHeight(ui.dp(86) + bottom);
        filterBar.setPadding(ui.dp(18) + left, ui.dp(10), ui.dp(86) + right, ui.dp(12) + bottom);
    }

    private void syncHeaderScroll() {
        int scrollY = scrollView != null ? scrollView.getScrollY() : 0;
        float fraction = HandheldMotion.headerCollapseFraction(scrollY, Math.max(1, ui.dp(48)));
        boolean showChrome = fraction > 0.005f;
        boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();

        topBlurView.setBlurEnabled(glass);
        boolean liveBlur = glass && topBlurView.isLiveBlurActive();
        int chromeFill = MiuixUiPrimitives.glassChromeFill(activeHeaderPalette, glass, liveBlur);
        topChromeOverlay.setBackgroundColor(chromeFill);

        if (pageTitleView != null) {
            float scale = 1.0f - 0.05f * fraction;
            if (pageTitleView.getWidth() > 0) {
                pageTitleView.setPivotX(pageTitleView.getWidth() / 2f);
                pageTitleView.setPivotY(pageTitleView.getHeight() / 2f);
            }
            pageTitleView.setScaleX(scale);
            pageTitleView.setScaleY(scale);
        }

        headerDivider.setAlpha(showChrome ? fraction : 0f);

        if (showChrome && liveBlur) {
            if (topBlurView.getVisibility() != View.VISIBLE) {
                topBlurView.setVisibility(View.VISIBLE);
            }
            topBlurView.setAlpha(fraction);
            topBlurView.invalidate();
        } else {
            topBlurView.setAlpha(0f);
            if (topBlurView.getVisibility() == View.VISIBLE) {
                topBlurView.setVisibility(View.INVISIBLE);
            }
        }

        if (showChrome) {
            if (topChromeOverlay.getVisibility() != View.VISIBLE) {
                topChromeOverlay.setVisibility(View.VISIBLE);
            }
            topChromeOverlay.setAlpha(fraction);
        } else {
            topChromeOverlay.setAlpha(0f);
            if (topChromeOverlay.getVisibility() == View.VISIBLE) {
                topChromeOverlay.setVisibility(View.INVISIBLE);
            }
        }
    }

    private void attachMonthSwipeGesture(View target) {
        final float[] downXY = new float[2];
        target.setOnTouchListener((v, ev) -> {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downXY[0] = ev.getX();
                downXY[1] = ev.getY();
            } else if (action == MotionEvent.ACTION_UP) {
                float dx = ev.getX() - downXY[0];
                float dy = ev.getY() - downXY[1];
                if (Math.abs(dx) > ui.dp(46) && Math.abs(dx) > Math.abs(dy) * 1.6f) {
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    shiftMonth(dx < 0 ? 1 : -1);
                    return true;
                }
            }
            return false;
        });
    }

    View homePanel() { return homePanel; }
    View floatingButton() { return floatingButton; }

    // Both home actions open the same editor. Keep the inline one while the FAB would cover the ledger.
    void showHomeFabIfClear() {
        if (!enabled) return;
        boolean hasShortcut = quickChargeBtn.getGlobalVisibleRect(visibleBounds)
                && visibleBounds.height() == quickChargeBtn.getHeight();
        boolean overlaps = false;
        if (hasShortcut && homePanel.getGlobalVisibleRect(visibleBounds)) {
            floatingButton.getLocationInWindow(fabPosition);
            overlaps = visibleBounds.intersects(fabPosition[0], fabPosition[1],
                    fabPosition[0] + floatingButton.getWidth(), fabPosition[1] + floatingButton.getHeight());
        }
        floatingButton.setVisibility(overlaps ? View.INVISIBLE : View.VISIBLE);
    }

    View page() { return page; }
    boolean pageOpen() { return pageOpen; }

    void setEnabled(boolean show) {
        enabled = show;
        homePanel.setVisibility(show ? View.VISIBLE : View.GONE);
        floatingButton.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) refreshHome();
    }

    void showPage(boolean show) {
        pageOpen = show;
        page.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            activeHeaderPalette = ui.currentPalette();
            topBlurView.setFallbackBaseColor(LedgerUi.colors(activeHeaderPalette).background());
            syncHeaderScroll();
            page.requestApplyInsets();
            refreshMonth();
        }
    }

    void refresh() {
        refreshHome();
        if (pageOpen) refreshMonth();
    }

    void saveState(Bundle state) {
        state.putBoolean("ledgerOpen", pageOpen);
        state.putString("ledgerMonth", selectedMonth.toString());
        state.putString("ledgerVehicle", selectedVehicle);
        if (filter != null) state.putString("ledgerFilter", filter.name());
    }

    boolean restoreState(Bundle state) {
        if (state == null) return false;
        String month = state.getString("ledgerMonth");
        selectedVehicle = state.getString("ledgerVehicle");
        if (month != null) selectedMonth = YearMonth.parse(month);
        String savedFilter = state.getString("ledgerFilter");
        if (savedFilter != null) {
            try {
                filter = LedgerEntry.Category.valueOf(savedFilter);
            } catch (IllegalArgumentException ignored) {
                filter = null;
            }
        }
        updateMonthSelector();
        renderFilterChips();
        return state.getBoolean("ledgerOpen");
    }

    void destroy() {
        destroyed = true;
        if (totalAnimator != null) totalAnimator.cancel();
        if (editor != null) editor.dismiss();
        if (settingsSheet != null) settingsSheet.dismiss();
        if (receiptDialog != null && receiptDialog.isShowing()) receiptDialog.dismiss();
        LedgerStore.execute(store::close);
    }

    private void refreshHome() {
        if (!enabled) return;
        int request = ++homeRequest;
        run(() -> store.summary(YearMonth.now()), summary -> {
            if (request != homeRequest || !enabled) return;
            homeTotal.setText(money(summary.cents()));
            homeCount.setText(ui.activity.getString(R.string.ledger_display_count, summary.count()));
            if (summary.monthChargeKwh() != null && summary.monthChargeKwh().compareTo(BigDecimal.ZERO) > 0) {
                homeChargeKwh.setText(summary.monthChargeKwh().toPlainString() + " kWh");
                homeChargeInline.setVisibility(View.VISIBLE);
            } else {
                homeChargeInline.setVisibility(View.GONE);
            }
            homeEnergyBar.setData(summary.monthShares(), null, false);
            homeAllTotal.setText(money(summary.allCents()) + " · "
                    + ui.activity.getString(R.string.ledger_display_count, summary.allCount()));
            homeEmpty.setVisibility(View.GONE);
        }, message -> {
            if (request == homeRequest) {
                homeEmpty.setText(message);
                homeEmpty.setVisibility(View.VISIBLE);
            }
        }, "暂时无法读取账本");
    }

    private void selectVehicle(String vehicle) {
        selectedVehicle = vehicle;
        readyMonth = null;
        showAllTimelineItems = false;
        refreshMonth();
    }

    private void assignUnassigned() {
        if (!"".equals(selectedVehicle) || monthlyEntries.isEmpty() || !selectedMonth.equals(readyMonth)) return;
        var rows = List.copyOf(monthlyEntries);
        YearMonth month = selectedMonth;
        long cents = rows.stream().mapToLong(LedgerEntry::cents).sum();
        LedgerVehicles.choose(ui, false, false, id -> ui.dialogs.builder()
                .setTitle("分配本月全部未归属账目")
                .setMessage(MONTH_TEXT.format(month) + " 共 " + rows.size() + " 笔，合计 " + money(cents)
                        + "，全部归入「" + LedgerVehicles.label(ui, id) + "」？此操作包含所有分类。")
                .setPositiveButton("确认分配", (dialog, which) -> {
                    if (LedgerVehicles.app(ui).boundVehicles().stream().noneMatch(v -> v.vehicleId().equals(id))) {
                        toast("座驾已移除，请重新选择");
                        return;
                    }
                    run(() -> {
                        store.assignUnassigned(rows, id);
                        return rows.size();
                    }, count -> {
                        toast("已分配 " + count + " 笔账目");
                        refresh();
                    }, message -> {
                        toast(message);
                        refresh();
                    }, "账目已变更或写入失败，本次未分配");
                }).setNegativeButton("取消", null).show());
    }

    private void refreshMonth() {
        YearMonth target = selectedMonth;
        String scope = selectedVehicle;
        vehicleScope.setText("查看 · " + LedgerVehicles.label(ui, scope));
        assignMonth.setVisibility(View.GONE);
        int request = ++monthRequest;
        if (!target.equals(readyMonth)) {
            readyMonth = null;
            monthlyEntries = new ArrayList<>();
            monthShares.clear();
            previousCategories = Map.of();
            filterComparison.setVisibility(View.GONE);
            filterBar.setVisibility(View.GONE);
            timelineContainer.removeAllViews();
            if (totalAnimator != null) totalAnimator.cancel();
            displayedMonthCents = -1L;
            monthTotal.setText("—");
            allTotal.setText("—");
            trendView.setTrend(List.of(), target, false);
            monthCount.setText("");
            momBadge.setVisibility(View.GONE);
            telemetryContainer.setVisibility(View.GONE);
            monthEnergyBar.setData(List.of(), filter, false);
            distributionLabel.setVisibility(View.GONE);
            renderFilterChips();
            emptyAddWrap.setVisibility(View.GONE);
            monthStatus.setText("正在加载账目…");
            monthStatus.setVisibility(View.VISIBLE);
        }
        run(() -> store.monthSummary(target, scope), summary -> {
            if (request != monthRequest) return;
            List<LedgerEntry> entries = summary.entries();
            monthlyEntries = entries;
            previousCategories = summary.previousCategories();
            assignMonth.setVisibility("".equals(scope) && !entries.isEmpty() ? View.VISIBLE : View.GONE);
            readyMonth = target;

            LedgerAnalytics.MonthlyTelemetry telemetry =
                    LedgerAnalytics.analyzeMonth(entries, summary.previousMonthCents());
            animateMonthTotal(telemetry.totalCents());
            monthCount.setText(ui.activity.getString(R.string.ledger_display_count, telemetry.totalCount()));
            allTotal.setText("累计 " + money(summary.all().cents()) + " · "
                    + ui.activity.getString(R.string.ledger_display_count, summary.all().count()));

            renderMomBadge(telemetry.momDeltaPercent());
            renderTelemetryPills(telemetry);
            renderDistribution(telemetry);
            trendView.setTrend(summary.trend(), target, true);
            renderFilterChips();
            showFiltered();
            syncHeaderScroll();
        }, message -> {
            if (request == monthRequest) {
                emptyAddWrap.setVisibility(View.GONE);
                monthStatus.setText(message);
                monthStatus.setVisibility(View.VISIBLE);
            }
        }, "暂时无法读取账本");
    }

    private void animateMonthTotal(long targetCents) {
        if (totalAnimator != null) {
            totalAnimator.cancel();
        }
        if (displayedMonthCents < 0L || displayedMonthCents == targetCents || !page.isAttachedToWindow()) {
            displayedMonthCents = targetCents;
            monthTotal.setText(money(targetCents));
            return;
        }
        long startCents = displayedMonthCents;
        displayedMonthCents = targetCents;
        totalAnimator = ValueAnimator.ofFloat(0f, 1f);
        totalAnimator.setDuration(260L);
        totalAnimator.setInterpolator(new DecelerateInterpolator(1.5f));
        totalAnimator.addUpdateListener(anim -> {
            float fraction = (float) anim.getAnimatedValue();
            long current = startCents + Math.round((targetCents - startCents) * (double) fraction);
            monthTotal.setText(money(current));
        });
        totalAnimator.start();
    }

    private void renderMomBadge(Integer deltaPercent) {
        if (deltaPercent == null) {
            momBadge.setVisibility(View.GONE);
            return;
        }
        String text;
        LedgerEntry.Category toneCategory;
        if (deltaPercent == 0) {
            text = "与上月持平";
            toneCategory = null;
        } else if (deltaPercent < 0) {
            text = "较上月 " + deltaPercent + "% ↓";
            toneCategory = LedgerEntry.Category.CHARGE;
        } else {
            text = "较上月 +" + deltaPercent + "% ↑";
            toneCategory = LedgerEntry.Category.FUEL;
        }
        momBadge.setText(text);
        ui.theme.bind(momBadge, (view, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
            int tint = toneCategory != null ? toneCategory.colorForDay(day) : LedgerUi.colors(palette).accent();
            ((TextView) view).setTextColor(tint);
            view.setBackground(LedgerUi.FrostedGlassPodDrawable.badge(
                    tint, day, glass, ui.dp(99), ui.density()));
        });
        momBadge.setVisibility(View.VISIBLE);
    }

    private void renderTelemetryPills(LedgerAnalytics.MonthlyTelemetry telemetry) {
        telemetryContainer.removeAllViews();
        List<View> pills = new ArrayList<>(3);

        if (telemetry.chargeCount() > 0) {
            String chargeCopy;
            if (telemetry.chargeKwh().compareTo(BigDecimal.ZERO) > 0) {
                chargeCopy = "充电 " + telemetry.chargeKwh().toPlainString() + " kWh";
                if (telemetry.avgChargePrice() != null) {
                    chargeCopy += " · 均价 " + telemetry.avgChargePrice();
                }
            } else {
                chargeCopy = "本月充电 " + telemetry.chargeCount() + " 笔";
            }
            pills.add(ui.telemetryPill(chargeCopy, R.drawable.ic_ledger_bolt, LedgerEntry.Category.CHARGE));
        }

        if (telemetry.fuelCount() > 0) {
            String fuelCopy;
            if (telemetry.fuelLiters().compareTo(BigDecimal.ZERO) > 0) {
                fuelCopy = "加油 " + telemetry.fuelLiters().toPlainString() + " L";
                if (telemetry.avgFuelPrice() != null) {
                    fuelCopy += " · 均价 " + telemetry.avgFuelPrice();
                }
            } else {
                fuelCopy = "本月加油 " + telemetry.fuelCount() + " 笔";
            }
            pills.add(ui.telemetryPill(fuelCopy, R.drawable.ic_ledger_fuel, LedgerEntry.Category.FUEL));
        }

        if (telemetry.totalDiscountCents() > 0L) {
            pills.add(ui.telemetryPill(
                    "累计优惠省 " + money(telemetry.totalDiscountCents()),
                    R.drawable.ic_ledger_discount,
                    null));
        }

        if (pills.isEmpty()) {
            telemetryContainer.setVisibility(View.GONE);
            return;
        }
        telemetryContainer.setVisibility(View.VISIBLE);
        for (int i = 0; i < pills.size(); i++) {
            ui.add(telemetryContainer, pills.get(i), i == 0 ? 0 : 5);
        }
    }

    private void renderDistribution(LedgerAnalytics.MonthlyTelemetry telemetry) {
        monthShares.clear();
        monthEnergyBar.setData(telemetry.shares(), filter, true);
        List<String> labels = new ArrayList<>();
        for (LedgerAnalytics.CategoryShare share : telemetry.shares()) {
            monthShares.put(share.category(), share);
            if (share.cents() > 0L) {
                labels.add(share.category().shortLabel() + " " + share.percentLabel(telemetry.totalCents()));
            }
        }
        distributionLabel.setVisibility(labels.isEmpty() ? View.GONE : View.VISIBLE);
        distributionLabel.setText(String.join(" · ", labels));
    }

    private void showFiltered() {
        if (!selectedMonth.equals(readyMonth)) return;
        filterBar.setVisibility(filter == null ? View.GONE : View.VISIBLE);
        filterComparison.setVisibility(View.GONE);
        if (filter != null) {
            LedgerAnalytics.CategoryShare subtotal = monthShares.get(filter);
            long cents = subtotal == null ? 0 : subtotal.cents();
            int count = subtotal == null ? 0 : subtotal.count();
            filterCaption.setText(ui.activity.getString(R.string.ledger_category_subtotal,
                    selectedMonth.getMonthValue(), filter.shortLabel(), count));
            filterSubtotal.setText(money(cents));
            LedgerStore.Totals previous = previousCategories.get(filter);
            String comparison = LedgerAnalytics.categoryComparison(cents, count,
                    previous == null ? 0 : previous.cents(), previous == null ? 0 : previous.count());
            if (!comparison.isEmpty()) {
                filterComparison.setText(comparison);
                filterComparison.setVisibility(View.VISIBLE);
            }
        }
        List<LedgerEntry> visible = new ArrayList<>();
        for (LedgerEntry entry : monthlyEntries) {
            if (filter == null || entry.category() == filter) {
                visible.add(entry);
            }
        }
        monthEnergyBar.setActiveFilter(filter);
        timelineContainer.removeAllViews();

        if (visible.isEmpty()) {
            monthStatus.setText(filter == null
                    ? "本月还没有账目，点右下角「+」记下第一笔开销"
                    : "当前分类在本月暂无记录");
            monthStatus.setVisibility(View.VISIBLE);
            emptyAddWrap.setVisibility(filter == null ? View.VISIBLE : View.GONE);
            return;
        }
        monthStatus.setVisibility(View.GONE);
        emptyAddWrap.setVisibility(View.GONE);

        int limit = showAllTimelineItems ? visible.size() : Math.min(visible.size(), MAX_INITIAL_TIMELINE_ITEMS);
        List<LedgerAnalytics.DayGroup> dayGroups = LedgerAnalytics.timelineDays(visible, LocalDate.now(), limit);

        for (int g = 0; g < dayGroups.size(); g++) {
            LedgerAnalytics.DayGroup group = dayGroups.get(g);
            LinearLayout dayHeader = ui.row();
            dayHeader.setPadding(ui.dp(4), 0, ui.dp(4), 0);
            ui.weight(dayHeader, ui.text(group.headerLabel(), 12.2f, LedgerUi.Tone.MUTED, true), 0);
            dayHeader.addView(ui.text(
                    group.count() + " 笔 · " + money(group.dayCents()),
                    12f, LedgerUi.Tone.MUTED, false));
            ui.add(timelineContainer, dayHeader, g == 0 ? 4 : 11);

            LinearLayout card = ui.dayCard();
            List<LedgerEntry> items = group.entries();
            for (int i = 0; i < items.size(); i++) {
                if (i > 0) ui.divider(card);
                LedgerEntry entry = items.get(i);
                TransactionRow row = new TransactionRow(true);
                row.bind(entry);
                ui.clickable(row.root, 14, () -> showReceiptSheet(entry));
                ui.add(card, row.root, 0);
            }
            ui.add(timelineContainer, card, 5);
        }

        if (visible.size() > limit) {
            int remaining = visible.size() - limit;
            Button expandMore = ui.button("展开剩余 " + remaining + " 笔账目", LedgerUi.Action.NORMAL, () -> {
                showAllTimelineItems = true;
                showFiltered();
            });
            ui.attachTrailingIcon(expandMore, R.drawable.ic_chevron_down, 13.5f, LedgerUi.Tone.MUTED);
            ui.add(timelineContainer, expandMore, 10);
        }
    }

    private void chooseMonth() {
        run(store::months, months -> {
            if (!pageOpen) return;
            YearMonth current = YearMonth.now();
            if (!months.contains(current)) months.add(current);
            if (!months.contains(selectedMonth)) months.add(selectedMonth);
            months.sort((first, second) -> second.compareTo(first));
            String[] labels = new String[months.size()];
            for (int index = 0; index < months.size(); index++) {
                labels[index] = months.get(index).format(MONTH_TEXT);
            }
            ui.dialogs.builder()
                    .setTitle("选择月份")
                    .setSingleChoiceItems(labels, months.indexOf(selectedMonth), (dialog, which) -> {
                        selectedMonth = months.get(which);
                        showAllTimelineItems = false;
                        updateMonthSelector();
                        refreshMonth();
                        dialog.dismiss();
                    })
                    .setNegativeButton("取消", null)
                    .show();
        }, this::toast, "暂时无法读取账本");
    }

    private void shiftMonth(int delta) {
        selectedMonth = selectedMonth.plusMonths(delta);
        showAllTimelineItems = false;
        updateMonthSelector();
        refreshMonth();
    }

    private void updateMonthSelector() {
        monthSelector.setText(ui.activity.getString(R.string.ledger_select_month, selectedMonth.format(MONTH_TEXT)));
    }

    private void toggleFilter(LedgerEntry.Category target) {
        filter = (filter == target) ? null : target;
        showAllTimelineItems = false;
        renderFilterChips();
        showFiltered();
    }

    private void renderFilterChips() {
        filterChips.removeAllViews();
        addFilterChip("全部", null, filter == null, () -> {
            if (filter != null) toggleFilter(null);
        });
        for (LedgerEntry.Category category : LedgerEntry.Category.values()) {
            var share = monthShares.get(category);
            int count = share == null ? 0 : share.count();
            if (count == 0 && filter != category) continue;
            String label = count > 0 ? category.shortLabel() + " " + count : category.shortLabel();
            addFilterChip(label, category, filter == category, () -> toggleFilter(category));
        }
    }

    private void addFilterChip(String label, LedgerEntry.Category category, boolean active, Runnable click) {
        Button chip = ui.categoryFilterChip(label, category, click);
        chip.setActivated(active);
        chip.setSelected(active);
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(-2, -2);
        if (filterChips.getChildCount() > 0) bounds.setMarginStart(ui.dp(6));
        filterChips.addView(chip, bounds);
        if (active) {
            chip.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                int x = chipScroll.getScrollX();
                int width = chipScroll.getWidth();
                if (left < x) chipScroll.scrollTo(left, 0);
                else if (right > x + width) chipScroll.scrollTo(right - width, 0);
            });
        }
    }

    private GarageApp garageApp() {
        return ui.activity.getApplication() instanceof GarageApp g ? g : null;
    }

    private String currentPricingVehicleScope() {
        GarageApp g = garageApp();
        String activeId = g != null ? g.activeVehicleId() : null;
        String brandId = (g != null && g.brand != null) ? g.brand.id : null;
        return resolveSettingsVehicleScope(selectedVehicle, activeId, brandId);
    }

    private VehicleStatus currentLiveVehicleStatus() {
        GarageApp g = garageApp();
        if (g == null) return VehicleStatus.EMPTY;
        return g.cockpitEffectiveReading(g.evaluateActiveAntiCrossover());
    }

    private void openSettingsSheet(
            LedgerPricing.FuelGrade preferredGrade,
            LedgerSettingsSheet.Slot initialSlot,
            Consumer<LedgerPricing.Config> onUpdated,
            LedgerSettingsSheet.DataTransferActions transferActions) {
        openSettingsFor(currentPricingVehicleScope(), preferredGrade, initialSlot, transferActions, onUpdated);
    }

    private void openSettingsFor(
            String owner,
            LedgerPricing.FuelGrade preferredGrade,
            LedgerSettingsSheet.Slot initialSlot,
            LedgerSettingsSheet.DataTransferActions transferActions,
            Consumer<LedgerPricing.Config> onUpdated) {
        if (settingsSheet != null) {
            settingsSheet.dismiss();
        }
        LedgerPricing.Config current = LedgerPricing.load(homeDisplayPrefs, owner);
        settingsSheet = new LedgerSettingsSheet(
                ui,
                current,
                LedgerVehicles.label(ui, owner),
                preferredGrade,
                initialSlot,
                transferActions,
                updated -> {
                    LedgerPricing.save(homeDisplayPrefs, owner, updated);
                    if (onUpdated != null) {
                        onUpdated.accept(updated);
                    }
                    toast("已保存账本设置");
                },
                () -> settingsSheet = null);
        settingsSheet.show();
    }

    private LedgerEditor.EditorContext editorContext(String owner, boolean create) {
        boolean bound = !owner.isEmpty();
        VehicleStatus live = bound && owner.equals(LedgerVehicles.app(ui).activeVehicleId())
                ? currentLiveVehicleStatus() : VehicleStatus.EMPTY;
        String tracker = LedgerChargeSessionTracker.resolveScope(owner, "");
        var suggestion = create && bound ? LedgerChargeSessionTracker.readSuggestion(
                ui.activity, tracker, live, System.currentTimeMillis()) : null;
        return new LedgerEditor.EditorContext(
                LedgerPricing.load(homeDisplayPrefs, owner), live, suggestion,
                suggestion == null ? null : () -> LedgerChargeSessionTracker.markConsumed(
                        ui.activity, tracker, suggestion.pluggedAtMs()),
                (grade, slot, updated) -> openSettingsFor(owner, grade, slot, null, updated));
    }

    private void openEditor(LedgerEntry entry, LedgerEntry.Category preferredCategory) {
        if (editor != null) return;
        LedgerEntry.Category initial = preferredCategory != null
                ? preferredCategory
                : (filter != null ? filter : LedgerEntry.Category.CHARGE);
        editor = new LedgerEditor(ui, entry, initial, owner -> editorContext(owner, entry == null), (record, edit, saved, failed) ->
                run(() -> {
                    store.save(record, edit);
                    return record;
                }, added -> {
                    saved.run();
                    if (pageOpen) {
                        selectedMonth = YearMonth.from(added.when());
                        if (selectedVehicle != null && !selectedVehicle.equals(added.vehicleId())) {
                            selectedVehicle = added.vehicleId();
                            readyMonth = null;
                        }
                        updateMonthSelector();
                        if (filter != null && filter != added.category()) {
                            filter = null;
                            renderFilterChips();
                        }
                    }
                    refresh();
                    toast("已保存账目");
                }, failed, "账目保存失败，请重试"), () -> editor = null);
        editor.show();
    }

    /**
     * Borderless Frosted-Glass Electronic Receipt Sheet with tonal detail card
     * and HyperOS Blue primary CTA.
     */
    private void showReceiptSheet(LedgerEntry entry) {
        if (receiptDialog != null && receiptDialog.isShowing()) {
            receiptDialog.dismiss();
        }
        Dialog dialog = new Dialog(ui.dialogs.context());
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);

        LinearLayout sheet = ui.column();
        sheet.setPadding(ui.dp(18), ui.dp(4), ui.dp(18), ui.dp(16));
        sheet.addView(ui.dragHandleArea(dialog::dismiss));

        // Receipt Hero Row
        LinearLayout hero = ui.row();
        LedgerUi.CategoryBadge bigBadge = ui.new CategoryBadge(10, 16);
        bigBadge.setCategory(entry.category());
        hero.addView(bigBadge, new LinearLayout.LayoutParams(ui.dp(46), ui.dp(46)));

        LinearLayout titleCol = ui.column();
        LinearLayout titleBadges = ui.row();
        titleBadges.addView(ui.heading(entry.category().label, 18.5f));
        for (String b : LedgerAnalytics.extractBadges(entry)) {
            TextView tag = ui.microTag(b, entry.category());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMarginStart(ui.dp(6));
            titleBadges.addView(tag, lp);
        }
        ui.add(titleCol, titleBadges, 0);
        ui.add(titleCol, ui.text(entry.when().format(LedgerEntry.DISPLAY_TIME), 12.2f, LedgerUi.Tone.MUTED, false), 3);
        ui.weight(hero, titleCol, 11);

        TextView heroMoney = ui.text(money(entry.cents()), 25f, LedgerUi.Tone.INK, true);
        hero.addView(heroMoney);
        ui.add(sheet, hero, 4);

        // Telemetry Spec Grid (borderless tonal frosted card)
        LinearLayout specCard = ui.column();
        specCard.setPadding(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11));
        ui.theme.bind(specCard, (v, palette) -> {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            ThemeStyles.Palette colors = LedgerUi.colors(palette);
            boolean glass = ui.isDrawerGlassEnabled();
            v.setBackground(ui.squircle(
                    LedgerUi.resolveDrawerFrostedFill(day, glass, colors.control()),
                    18,
                    LedgerUi.resolveDrawerFrostedStroke(day, glass, colors.border())));
        });

        int specRows = 0;
        if (entry.category() == LedgerEntry.Category.FUEL) {
            LedgerAnalytics.ParsedFuelNote parsedFuel = LedgerAnalytics.parseFuelNote(entry.note());
            if (parsedFuel.fuelGrade() != null) {
                specRows += addSpecRow(specCard, "燃油标号", parsedFuel.fuelGrade().fullLabel, specRows > 0);
            }
        }
        if (entry.quantity() != null) {
            specRows += addSpecRow(specCard,
                    entry.category() == LedgerEntry.Category.CHARGE ? "补能电量" : "加油升数",
                    LedgerEntry.decimal(entry.quantity()) + " " + entry.category().unitLabel(),
                    specRows > 0);
            String unitPrice = LedgerAnalytics.formatEntryUnitPrice(entry.category(), entry.cents(), entry.quantity());
            if (unitPrice != null) {
                specRows += addSpecRow(specCard, "折算单价", unitPrice, true);
            }
        }
        if (entry.category() == LedgerEntry.Category.CHARGE) {
            String pvSpec = LedgerAnalytics.formatPeakValleySpec(LedgerAnalytics.parseChargeNote(entry.note()));
            if (pvSpec != null) {
                specRows += addSpecRow(specCard, "峰谷明细", pvSpec, specRows > 0);
            }
        }
        if (entry.discountCents() != null && entry.discountCents() > 0) {
            specRows += addSpecRow(specCard, "优惠立减", "省 " + money(entry.discountCents()), specRows > 0);
        }
        if (entry.odometer() != null) {
            specRows += addSpecRow(specCard, "仪表里程", LedgerEntry.decimal(entry.odometer()) + " km", specRows > 0);
        }
        String cleanNote = LedgerAnalytics.cleanDisplayNote(entry);
        if (!cleanNote.isEmpty()) {
            specRows += addSpecRow(specCard, "备注说明", cleanNote, specRows > 0);
        }
        addSpecRow(specCard, "归属座驾", LedgerVehicles.label(ui, entry.vehicleId()), specRows > 0);
        ui.add(sheet, specCard, 13);

        // Action Bar
        LinearLayout actions = ui.row();
        Button deleteBtn = ui.button("删除", LedgerUi.Action.DANGER, () -> {
            dialog.dismiss();
            confirmDelete(entry);
        });
        Button editBtn = ui.button("编辑账目", LedgerUi.Action.PRIMARY, () -> {
            dialog.dismiss();
            openEditor(entry, entry.category());
        });
        ui.theme.bind(editBtn, (v, palette) -> ui.styleCategoryPrimaryButton((Button) v, entry.category(), palette));
        LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(0, -2, 0.36f);
        actions.addView(deleteBtn, delLp);
        LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(0, -2, 0.64f);
        editLp.setMarginStart(ui.dp(8));
        actions.addView(editBtn, editLp);
        ui.add(sheet, actions, 14);

        dialog.setContentView(sheet);
        receiptDialog = dialog;
        dialog.show();
        ui.decorateBottomSheet(dialog, sheet);
    }

    private int addSpecRow(LinearLayout parent, String label, String val, boolean topGap) {
        LinearLayout r = ui.row();
        TextView keyView = ui.text(label, 12.5f, LedgerUi.Tone.MUTED, false);
        TextView valView = ui.text(val, 13.2f, LedgerUi.Tone.INK, true);
        valView.setGravity(Gravity.END);
        r.addView(keyView);
        ui.weight(r, valView, 12);
        ui.add(parent, r, topGap ? 8 : 0);
        return 1;
    }

    private void confirmDelete(LedgerEntry entry) {
        ui.dialogs.builder()
                .setTitle("删除这笔账目？")
                .setMessage(entry.when().format(LedgerEntry.DISPLAY_TIME) + "  " + entry.category().label + "  " + money(entry.cents()))
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) ->
                        run(() -> store.delete(entry.id()), removed -> {
                            refresh();
                            toast(removed ? "已删除账目" : "这笔账目已删除");
                        }, this::toast, "删除失败，请重试"))
                .show();
    }

    private void pickCsv(boolean export) {
        if (transferBusy) {
            toast("正在处理 CSV 数据，请稍候");
            return;
        }
        Intent intent = new Intent(export ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(export ? "text/csv" : "*/*");
        if (export) {
            intent.putExtra(Intent.EXTRA_TITLE, "用车账本-" + LocalDateTime.now().format(EXPORT_STAMP) + ".csv");
        } else {
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                    "text/csv", "text/comma-separated-values", "text/plain",
                    "application/csv", "application/vnd.ms-excel", "application/octet-stream"});
        }
        try {
            setTransferBusy(true);
            ui.activity.startActivityForResult(intent, export ? EXPORT_REQUEST : IMPORT_REQUEST);
        } catch (ActivityNotFoundException unavailable) {
            setTransferBusy(false);
            toast("当前设备没有可用的文件选择器");
        }
    }

    boolean onActivityResult(int request, int result, Intent data) {
        if (request != IMPORT_REQUEST && request != EXPORT_REQUEST) return false;
        Uri uri = result == Activity.RESULT_OK && data != null ? data.getData() : null;
        if (uri == null) setTransferBusy(false);
        else if (request == IMPORT_REQUEST) readCsv(uri);
        else writeCsv(uri);
        return true;
    }

    private void readCsv(Uri uri) {
        setTransferBusy(true);
        run(() -> {
            try (var input = ui.activity.getContentResolver().openInputStream(uri)) {
                if (input == null) throw new IOException("无法打开文件");
                return LedgerCsv.preview(input, store.ids());
            } catch (CharacterCodingException error) {
                throw new IOException("请使用 UTF-8 编码的 CSV 文件");
            }
        }, this::showPreview, message -> {
            setTransferBusy(false);
            ui.dialogs.builder().setTitle("无法导入 CSV").setMessage(message).setPositiveButton("确定", null).show();
        }, "无法读取文件，请重新选择");
    }

    private void writeCsv(Uri uri) {
        setTransferBusy(true);
        run(() -> {
            List<LedgerEntry> records = store.all();
            try (var output = ui.activity.getContentResolver().openOutputStream(uri, "wt")) {
                if (output == null) throw new IOException();
                LedgerCsv.write(output, records);
            }
            return records.size();
        }, count -> {
            setTransferBusy(false);
            toast("已导出 " + count + " 笔账目");
        }, message -> {
            setTransferBusy(false);
            toast(message);
        }, "导出失败，请重试");
    }

    private void showPreview(LedgerCsv.Preview preview) {
        setTransferBusy(false);
        String counts = "新增 " + preview.entries().size() + " 笔  |  重复 " + preview.duplicates()
                + " 笔  |  异常 " + preview.issues().size() + " 行";
        var dialog = ui.dialogs.builder().setTitle("导入预览")
                .setMessage(counts + "\n\n确认后合并新增账目，跳过重复与异常记录。")
                .setNegativeButton(preview.entries().isEmpty() ? "关闭" : "取消", null);
        if (!preview.issues().isEmpty()) dialog.setNeutralButton("查看异常", (alert, button) -> showIssues(preview));
        if (!preview.entries().isEmpty()) dialog.setPositiveButton("确认合并", (alert, button) -> merge(preview));
        dialog.show();
    }

    private void showIssues(LedgerCsv.Preview preview) {
        String[] labels = new String[preview.issues().size()];
        for (int i = 0; i < labels.length; i++) {
            LedgerCsv.Issue issue = preview.issues().get(i);
            labels[i] = "第 " + issue.line() + " 行  " + safeMessage(issue.reason(), "格式无效");
        }
        ui.dialogs.builder().setTitle("导入异常").setItems(labels, null)
                .setPositiveButton("返回预览", (dialog, which) -> showPreview(preview)).show();
    }

    private void merge(LedgerCsv.Preview preview) {
        setTransferBusy(true);
        run(() -> store.merge(preview.entries()), count -> {
            setTransferBusy(false);
            refresh();
            int duplicates = preview.duplicates() + preview.entries().size() - count;
            toast("已导入 " + count + " 笔，跳过 " + duplicates + " 笔重复记录");
        }, message -> {
            setTransferBusy(false);
            toast(message);
        }, "合并失败，账目未写入");
    }

    private void setTransferBusy(boolean busy) {
        transferBusy = busy;
        if (settingsSheet != null) {
            settingsSheet.setTransferBusy(busy);
        }
    }

    private <T> void run(Callable<T> work, Consumer<T> success, Consumer<String> failure, String errorText) {
        if (destroyed) return;
        LedgerStore.execute(() -> {
            try {
                T result = work.call();
                ui.activity.runOnUiThread(() -> { if (!destroyed) success.accept(result); });
            } catch (Exception error) {
                String message = error instanceof IOException && errorText.equals("无法读取文件，请重新选择")
                        ? safeMessage(error.getMessage(), errorText) : errorText;
                ui.activity.runOnUiThread(() -> { if (!destroyed) failure.accept(message); });
            }
        });
    }

    private static String safeMessage(String message, String fallback) {
        if (message == null || message.trim().isEmpty()) return fallback;
        return message.length() <= 100 ? message : message.substring(0, 100) + "…";
    }

    private void toast(String value) { Toast.makeText(ui.activity, value, Toast.LENGTH_SHORT).show(); }

    private String money(long cents) { return ui.activity.getString(R.string.ledger_display_amount, LedgerEntry.amount(cents)); }

    private final class TransactionRow {
        final LinearLayout root;
        final LinearLayout badgeStrip;
        final TextView title, subtitle, amount, discountHint;
        final LedgerUi.CategoryBadge badge;
        final boolean detailed;

        TransactionRow(boolean detailed) {
            this.detailed = detailed;
            root = ui.row();
            root.setMinimumHeight(ui.dp(detailed ? 58 : 46));
            root.setPadding(ui.dp(detailed ? 4 : 2), ui.dp(detailed ? 6 : 4), ui.dp(detailed ? 4 : 2), ui.dp(detailed ? 6 : 4));

            badge = ui.new CategoryBadge(detailed ? 7 : 6, detailed ? 13 : 11);
            int badgeSize = ui.dp(detailed ? 38 : 31);
            root.addView(badge, new LinearLayout.LayoutParams(badgeSize, badgeSize));

            LinearLayout copy = ui.column();
            LinearLayout topLine = ui.row();
            title = ui.text("", detailed ? 14.5f : 13.8f, LedgerUi.Tone.INK, true);
            topLine.addView(title);
            badgeStrip = ui.row();
            topLine.addView(badgeStrip);
            ui.add(copy, topLine, 0);

            subtitle = ui.text("", 11.8f, LedgerUi.Tone.MUTED, false);
            subtitle.setMaxLines(1);
            subtitle.setEllipsize(TextUtils.TruncateAt.END);
            ui.add(copy, subtitle, 2);
            ui.weight(root, copy, 10);

            LinearLayout rightCol = ui.column();
            rightCol.setGravity(Gravity.END);
            amount = ui.text("", detailed ? 15.5f : 14.5f, LedgerUi.Tone.INK, true);
            rightCol.addView(amount);
            discountHint = ui.text("", 10.5f, LedgerUi.Tone.ACCENT, false);
            discountHint.setVisibility(View.GONE);
            rightCol.addView(discountHint);
            root.addView(rightCol);
        }

        void bind(LedgerEntry entry) {
            badge.setCategory(entry.category());
            title.setText(entry.category().shortLabel());

            badgeStrip.removeAllViews();
            List<String> badges = LedgerAnalytics.extractBadges(entry);
            int maxBadges = detailed ? 3 : 1;
            for (int i = 0; i < Math.min(badges.size(), maxBadges); i++) {
                TextView tag = ui.microTag(badges.get(i), entry.category());
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.setMarginStart(ui.dp(5));
                badgeStrip.addView(tag, lp);
            }

            List<String> parts = new ArrayList<>(4);
            parts.add(entry.when().format(detailed ? TIME_ONLY : SHORT_DATE));
            if (entry.quantity() != null) {
                parts.add(LedgerEntry.decimal(entry.quantity()) + " " + entry.category().unitLabel());
                String unitPrice = LedgerAnalytics.formatEntryUnitPrice(entry.category(), entry.cents(), entry.quantity());
                if (unitPrice != null) {
                    parts.add(unitPrice);
                }
            }
            String cleanNote = LedgerAnalytics.cleanDisplayNote(entry);
            if (!cleanNote.isEmpty()) {
                parts.add(cleanNote);
            }
            subtitle.setText(String.join(" · ", parts));

            amount.setText(money(entry.cents()));
            if (detailed && entry.discountCents() != null && entry.discountCents() > 0) {
                discountHint.setText("省 " + money(entry.discountCents()));
                discountHint.setVisibility(View.VISIBLE);
            } else {
                discountHint.setVisibility(View.GONE);
            }
        }
    }
}
