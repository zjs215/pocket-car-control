package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Interactive Xiaomi HyperOS (MIUIX) bottom-sheet studio for customizing phone cockpit card &amp;
 * wearable dial appearance, car-image mode (official widget, custom album cutout, or pure big-numeral),
 * S/M/L typography scale, primary range metric, energy bars, status density, and per-vehicle control
 * slot ordering, visibility, and 1..4-character custom short labels.
 *
 * <p>Architecture highlights:
 * <ul>
 *   <li>Pinned real-time preview stage (never scrolls out of view) with lightweight ghost viewport
 *       chips ({@code 手机座舱 / 圆表 / 方表 / 手环 / 胶囊}) visually distinct from persisted settings;</li>
 *   <li>Two-tab segmented body ({@code 画面与读数} | {@code 按键与车名}) eliminating nested single-choice
 *       popup dialogs and keeping the sheet compact;</li>
 *   <li>Draft-safe non-dismissing {@code 恢复默认} action and online/offline wearable sync receipts.</li>
 * </ul>
 */
final class WearDialStudioDialog {

    private final Activity activity;
    private final GarageApp app;
    private final ThemeDialogs dialogs;
    private final PhoneUiKit ui;
    private final Consumer<String> toast;
    private final Runnable onChanged;
    private final Consumer<Consumer<Uri>> imagePickerLauncher;

    private WearDialStudioModel.PreviewFrame previewFrame;
    private WearDialStudioModel.StudioTab activeTab = WearDialStudioModel.StudioTab.VISUAL;
    private WearDialConfig.CarMode draftCarMode;
    private WearDialConfig.TextScale draftScale;
    private WearDialConfig.HeroMetric draftHeroMetric;
    private boolean draftShowBars;
    private boolean draftShowTitle;
    private boolean draftMinimalMeta;
    private boolean draftShowSettings;
    private String draftVehicleName;

    private byte[] draftCustomPng;
    private boolean draftClearCustomImage;
    private Bitmap draftCustomBitmap;
    private Bitmap officialPreviewBitmap;
    private boolean officialPreviewLoaded;
    private boolean dialogOpen;

    private final List<CarAction> defaultOrder;
    private final List<CarAction> draftOrder = new ArrayList<>();
    private final Set<String> draftHidden = new LinkedHashSet<>();
    private final Map<String, String> draftLabels = new LinkedHashMap<>();
    private final Map<CarAction, BrandAdapter.Control> liveControls;

    private MiniDialPreviewView previewView;
    private TextView onlineSyncBadgeView;
    private TextView viewportCaptionView;
    private final List<Button> frameButtons = new ArrayList<>(5);
    private Button visualTabButton;
    private Button controlsTabButton;
    private LinearLayout visualTabContainer;
    private LinearLayout controlsTabContainer;
    private MaxHeightScrollView bodyScroll;

    private TextView presetStatusView;
    private final List<Button> presetButtons = new ArrayList<>(3);
    private final List<Button> carModeButtons = new ArrayList<>(3);
    private LinearLayout customImageStrip;
    private ImageView customImageThumbView;
    private TextView customImageStatusView;
    private TextView carModeHintView;

    private final List<Button> scaleButtons = new ArrayList<>(3);
    private final List<WearDialConfig.HeroMetric> heroChoices;
    private final List<Button> heroButtons = new ArrayList<>(5);

    private Switch energyBarsSwitch;
    private Switch minimalMetaSwitch;
    private Switch showSettingsSwitch;

    private Switch showTitleSwitch;
    private LinearLayout vehicleNameEditorRow;
    private EditText vehicleNameInput;
    private Button resetVehicleNameButton;
    private TextView slotsSummaryView;
    private ReorderableRows slotRowsView;
    private Button neutralResetButton;
    private boolean syncingControls;

    private WearDialStudioDialog(
            Activity activity,
            GarageApp app,
            ThemeDialogs dialogs,
            PhoneUiKit ui,
            Consumer<String> toast,
            Runnable onChanged,
            Consumer<Consumer<Uri>> imagePickerLauncher,
            WearDialStudioModel.EntrySource entrySource) {
        this.activity = activity;
        this.app = app;
        this.dialogs = dialogs;
        this.ui = ui;
        this.toast = toast == null ? msg -> {} : toast;
        this.onChanged = onChanged == null ? () -> {} : onChanged;
        this.imagePickerLauncher = imagePickerLauncher;

        WearDialConfig.Snapshot snapshot = app.wearDialSnapshot();
        WearDialConfig.BrandProfile profile = snapshot.brandProfile();
        this.previewFrame = WearDialStudioModel.PreviewFrame.defaultFor(entrySource, app.wearDeviceMode());
        this.draftCarMode = profile.carMode();
        if (this.draftCarMode == WearDialConfig.CarMode.CUSTOM && !hasSavedCustomImage()) {
            this.draftCarMode = WearDialConfig.CarMode.AUTO;
        }
        this.draftScale = snapshot.textScale();
        this.draftHeroMetric = WearDialStudioModel.sanitizeHeroMetric(
                profile.heroMetric(), app.brand.vehicleType());
        this.draftShowBars = profile.showEnergyBars();
        this.draftShowTitle = profile.showTitle();
        this.draftMinimalMeta = profile.minimalMeta();
        this.draftShowSettings = profile.showSettings();
        this.draftVehicleName = app.vehicleName();
        this.liveControls = app.resolveLiveControlsSnapshot();
        this.heroChoices = WearDialStudioModel.availableHeroMetrics(app.brand.vehicleType());

        this.defaultOrder = app.wearDialDefaultCandidateActions();
        List<CarAction> candidates = app.wearDialCandidateActions();
        this.draftOrder.addAll(candidates);
        for (CarAction candidate : candidates) {
            if (profile.hiddenActions().contains(candidate.id)) {
                draftHidden.add(candidate.id);
            }
        }
        if (!draftOrder.isEmpty() && draftHidden.size() >= draftOrder.size()) {
            draftHidden.remove(draftOrder.get(0).id);
        }
        this.draftLabels.putAll(profile.customLabels());
    }

    static void show(
            Activity activity,
            GarageApp app,
            ThemeDialogs dialogs,
            PhoneUiKit ui,
            Consumer<String> toast,
            Runnable onChanged,
            Consumer<Consumer<Uri>> imagePickerLauncher) {
        show(activity, app, dialogs, ui, toast, onChanged, imagePickerLauncher,
                WearDialStudioModel.EntrySource.COCKPIT);
    }

    static void show(
            Activity activity,
            GarageApp app,
            ThemeDialogs dialogs,
            PhoneUiKit ui,
            Consumer<String> toast,
            Runnable onChanged,
            Consumer<Consumer<Uri>> imagePickerLauncher,
            WearDialStudioModel.EntrySource entrySource) {
        new WearDialStudioDialog(
                activity,
                app,
                dialogs,
                ui,
                toast,
                onChanged,
                imagePickerLauncher,
                entrySource == null ? WearDialStudioModel.EntrySource.COCKPIT : entrySource).open();
    }

    private void open() {
        dialogOpen = true;
        LinearLayout outerRoot = ui.column();
        outerRoot.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        outerRoot.setFocusableInTouchMode(true);
        outerRoot.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(4));

        // 1. Pinned Top Preview Stage (never scrolls out of view)
        LinearLayout stageCard = buildPinnedPreviewStage();
        ui.add(outerRoot, stageCard, 0);

        // 2. Pinned Two-Tab Segmented Switcher (画面与读数 | 按键与车名)
        LinearLayout tabBar = buildSegmentedTabBar();
        ui.add(outerRoot, tabBar, 8);

        // 3. Clamped Scrollable Tab Body (keeps both top preview & bottom action buttons visible)
        int screenHeightPx = activity.getResources().getDisplayMetrics().heightPixels;
        int maxBodyHeightPx = Math.max(ui.dp(200), Math.min(ui.dp(340), (int) (screenHeightPx * 0.41f)));
        bodyScroll = new MaxHeightScrollView(dialogs.context(), maxBodyHeightPx);
        bodyScroll.setVerticalScrollBarEnabled(false);

        LinearLayout scrollContent = ui.column();
        scrollContent.setPadding(0, ui.dp(8), 0, ui.dp(8));
        bodyScroll.addView(scrollContent, new ScrollView.LayoutParams(-1, -2));

        visualTabContainer = buildVisualAndMetricTab();
        controlsTabContainer = buildControlsAndNameTab();
        scrollContent.addView(visualTabContainer, new LinearLayout.LayoutParams(-1, -2));
        scrollContent.addView(controlsTabContainer, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(-1, -2);
        scrollLp.topMargin = ui.dp(2);
        outerRoot.addView(bodyScroll, scrollLp);

        refreshUiState();

        AlertDialog alertDialog = dialogs.builder()
                .setTitle("自定义座舱与穿戴表盘")
                .setView(outerRoot)
                .setNeutralButton("恢复默认", null)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> commitChanges())
                .show();

        neutralResetButton = alertDialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (neutralResetButton != null) {
            neutralResetButton.setOnClickListener(v -> resetDraftToDefaults());
            updateNeutralResetButtonState();
        }

        alertDialog.setOnDismissListener(d -> {
            dialogOpen = false;
            recyclePreviewBitmaps();
        });
    }

    private LinearLayout buildPinnedPreviewStage() {
        LinearLayout stage = ui.column();
        stage.setPadding(ui.dp(11), ui.dp(9), ui.dp(11), ui.dp(9));
        ui.bindSurface(stage, PhoneUiKit.CONTROL, 16);

        LinearLayout metaRow = ui.row();
        TextView stageTitle = ui.text("实时预览", 12, PhoneUiKit.INK, true);
        metaRow.addView(stageTitle);
        onlineSyncBadgeView = ui.text("", 11, PhoneUiKit.MINT, false);
        onlineSyncBadgeView.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        onlineSyncBadgeView.setSingleLine(true);
        onlineSyncBadgeView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(0, -2, 1f);
        badgeLp.setMarginStart(ui.dp(8));
        metaRow.addView(onlineSyncBadgeView, badgeLp);
        ui.add(stage, metaRow, 0);

        // Lightweight ghost viewport chips (visually distinct from persisted config pills below)
        LinearLayout frameRow = ui.row();
        WearDialStudioModel.PreviewFrame[] frames = WearDialStudioModel.PreviewFrame.values();
        for (int i = 0; i < frames.length; i++) {
            WearDialStudioModel.PreviewFrame frame = frames[i];
            Button chip = viewportGhostChip(frame.label, () -> {
                previewFrame = frame;
                refreshUiState();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(28), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(4));
            frameRow.addView(chip, lp);
            frameButtons.add(chip);
        }
        ui.add(stage, frameRow, 6);

        previewView = new MiniDialPreviewView(dialogs.context());
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(-1, ui.dp(152));
        previewLp.topMargin = ui.dp(6);
        stage.addView(previewView, previewLp);

        viewportCaptionView = ui.text("", 11, PhoneUiKit.MUTED, false);
        viewportCaptionView.setGravity(Gravity.CENTER_HORIZONTAL);
        ui.add(stage, viewportCaptionView, 5);
        return stage;
    }

    private LinearLayout buildSegmentedTabBar() {
        LinearLayout bar = ui.row();
        bar.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));
        ui.bindSurface(bar, PhoneUiKit.CONTROL, 14);

        visualTabButton = compactSegmentButton(WearDialStudioModel.StudioTab.VISUAL.title, () -> {
            selectStudioTab(WearDialStudioModel.StudioTab.VISUAL);
        });
        controlsTabButton = compactSegmentButton(WearDialStudioModel.StudioTab.CONTROLS.title, () -> {
            selectStudioTab(WearDialStudioModel.StudioTab.CONTROLS);
        });

        bar.addView(visualTabButton, new LinearLayout.LayoutParams(0, ui.dp(36), 1f));
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, ui.dp(36), 1f);
        rightLp.setMarginStart(ui.dp(4));
        bar.addView(controlsTabButton, rightLp);
        return bar;
    }

    private void selectStudioTab(WearDialStudioModel.StudioTab nextTab) {
        if (nextTab == null || activeTab == nextTab) return;
        activeTab = nextTab;
        if (bodyScroll != null) {
            bodyScroll.scrollTo(0, 0);
        }
        refreshUiState();
    }

    private LinearLayout buildVisualAndMetricTab() {
        LinearLayout tab = ui.column();

        // 1. Quick Presets Card (with live active-state match highlight)
        LinearLayout presetCard = settingCard();
        LinearLayout presetHeader = ui.row();
        presetHeader.addView(ui.text("一键预设", 13, PhoneUiKit.INK, true),
                new LinearLayout.LayoutParams(0, -2, 1f));
        presetStatusView = ui.text("", 11, PhoneUiKit.MINT, false);
        presetHeader.addView(presetStatusView);
        ui.add(presetCard, presetHeader, 0);

        LinearLayout presetRow = ui.row();
        WearDialConfig.Preset[] presets = WearDialConfig.Preset.values();
        for (int i = 0; i < presets.length; i++) {
            WearDialConfig.Preset preset = presets[i];
            Button btn = compactPillButton(preset.title, () -> applyPreset(preset));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(36), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            presetRow.addView(btn, lp);
            presetButtons.add(btn);
        }
        ui.add(presetCard, presetRow, 7);
        ui.add(tab, presetCard, 0);

        // 2. Flat 3-Segment Car Image Mode Card + Inline Custom Cutout Thumbnail Bar
        LinearLayout carCard = settingCard();
        ui.add(carCard, ui.text("车辆图片", 13, PhoneUiKit.INK, true), 0);

        LinearLayout carModeRow = ui.row();
        WearDialConfig.CarMode[] carModes = {
                WearDialConfig.CarMode.AUTO,
                WearDialConfig.CarMode.CUSTOM,
                WearDialConfig.CarMode.OFF
        };
        for (int i = 0; i < carModes.length; i++) {
            WearDialConfig.CarMode mode = carModes[i];
            Button pill = compactPillButton(WearDialStudioModel.carModeSegmentLabel(mode), () -> onCarModePillTapped(mode));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(36), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            carModeRow.addView(pill, lp);
            carModeButtons.add(pill);
        }
        ui.add(carCard, carModeRow, 7);

        if (imagePickerLauncher != null) {
            customImageStrip = ui.row();
            customImageStrip.setPadding(ui.dp(8), ui.dp(6), ui.dp(8), ui.dp(6));
            ui.bindSurface(customImageStrip, PhoneUiKit.PANEL, 12);

            customImageThumbView = new ImageView(dialogs.context());
            customImageThumbView.setScaleType(ImageView.ScaleType.FIT_CENTER);
            customImageThumbView.setPadding(ui.dp(3), ui.dp(2), ui.dp(3), ui.dp(2));
            ui.themeStyles().bind(customImageThumbView, (v, palette) ->
                    v.setBackground(ui.rounded(palette == ThemeStyles.DAY ? 0xFFE3EAF6 : 0xFF101828, 8)));
            LinearLayout.LayoutParams thumbLp = new LinearLayout.LayoutParams(ui.dp(50), ui.dp(30));
            customImageStrip.addView(customImageThumbView, thumbLp);

            customImageStatusView = ui.text("", 12, PhoneUiKit.INK, false);
            customImageStatusView.setSingleLine(true);
            customImageStatusView.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(0, -2, 1f);
            statusLp.setMarginStart(ui.dp(8));
            customImageStrip.addView(customImageStatusView, statusLp);

            Button replaceBtn = miniActionButton("更换", this::requestAlbumCarImage);
            LinearLayout.LayoutParams repLp = new LinearLayout.LayoutParams(-2, ui.dp(30));
            repLp.setMarginStart(ui.dp(6));
            customImageStrip.addView(replaceBtn, repLp);

            Button clearBtn = miniActionButton("清除", this::clearDraftCustomImage);
            LinearLayout.LayoutParams clrLp = new LinearLayout.LayoutParams(-2, ui.dp(30));
            clrLp.setMarginStart(ui.dp(4));
            customImageStrip.addView(clearBtn, clrLp);

            ui.add(carCard, customImageStrip, 7);
        }

        carModeHintView = ui.text("", 11, PhoneUiKit.MUTED, false);
        ui.add(carCard, carModeHintView, 6);
        ui.add(tab, carCard, 8);

        // 3. Typography Scale & Flat Hero Metric Card (zero popup dialogs)
        LinearLayout metricCard = settingCard();
        ui.add(metricCard, ui.text("字号档位", 13, PhoneUiKit.INK, true), 0);
        LinearLayout scaleRow = ui.row();
        WearDialConfig.TextScale[] scales = WearDialConfig.TextScale.values();
        for (int i = 0; i < scales.length; i++) {
            WearDialConfig.TextScale scale = scales[i];
            Button pill = compactPillButton(scale.label, () -> {
                draftScale = scale;
                refreshUiState();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(36), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            scaleRow.addView(pill, lp);
            scaleButtons.add(pill);
        }
        ui.add(metricCard, scaleRow, 6);

        ui.add(metricCard, ui.text("主续航优先指标", 13, PhoneUiKit.INK, true), 10);
        int firstRowCount = heroChoices.size() <= 4 ? 2 : 3;
        LinearLayout heroRow1 = ui.row();
        LinearLayout heroRow2 = ui.row();
        for (int i = 0; i < heroChoices.size(); i++) {
            WearDialConfig.HeroMetric metric = heroChoices.get(i);
            Button pill = compactPillButton(WearDialStudioModel.heroMetricPillLabel(metric), () -> {
                draftHeroMetric = metric;
                refreshUiState();
            });
            LinearLayout targetRow = i < firstRowCount ? heroRow1 : heroRow2;
            int colInRow = i < firstRowCount ? i : (i - firstRowCount);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(35), 1f);
            if (colInRow > 0) lp.setMarginStart(ui.dp(6));
            targetRow.addView(pill, lp);
            heroButtons.add(pill);
        }
        ui.add(metricCard, heroRow1, 6);
        if (heroRow2.getChildCount() > 0) {
            ui.add(metricCard, heroRow2, 6);
        }
        ui.add(tab, metricCard, 8);

        // 4. Compact Display Details Switch Group
        LinearLayout detailsCard = settingCard();
        ui.add(detailsCard, ui.text("界面细节", 13, PhoneUiKit.INK, true), 0);

        energyBarsSwitch = ui.styledSwitch("显示分项能源进度条");
        ui.add(detailsCard, buildInlineSwitchRow(
                "分项能源进度条",
                "主续航下方展示纯电 / 燃油分项里程与进度条",
                energyBarsSwitch,
                checked -> {
                    draftShowBars = checked;
                    refreshUiState();
                }), 6);

        minimalMetaSwitch = ui.styledSwitch("极简状态提示");
        ui.add(detailsCard, buildInlineSwitchRow(
                "极简状态提示",
                "隐藏「已驻车」等常规文案，仅保留连接圆点与未锁/充电告警",
                minimalMetaSwitch,
                checked -> {
                    draftMinimalMeta = checked;
                    refreshUiState();
                }), 8);

        showSettingsSwitch = ui.styledSwitch("显示穿戴端设置入口");
        ui.add(detailsCard, buildInlineSwitchRow(
                "表端设置入口（仅穿戴端）",
                "关闭后隐藏手表/手环首页设置按钮，未连接异常页仍保留兜底入口",
                showSettingsSwitch,
                checked -> {
                    draftShowSettings = checked;
                    refreshUiState();
                }), 8);

        ui.add(tab, detailsCard, 8);

        TextView showcaseLink = ui.text(SocialFollowHub.DIAL_SHOWCASE_LINK_TEXT, 12, PhoneUiKit.MINT, false);
        showcaseLink.setGravity(Gravity.CENTER_HORIZONTAL);
        showcaseLink.setPadding(ui.dp(8), ui.dp(6), ui.dp(8), ui.dp(4));
        showcaseLink.setOnClickListener(v ->
                SocialFollowHub.show(activity, dialogs, SocialFollowHub.Channel.XIAOHONGSHU));
        ui.add(tab, showcaseLink, 6);
        return tab;
    }

    private LinearLayout buildControlsAndNameTab() {
        LinearLayout tab = ui.column();

        // 1. Vehicle Title Switch + Inline Live EditText (updates preview character-by-character)
        LinearLayout titleCard = settingCard();
        showTitleSwitch = ui.styledSwitch("显示顶部车辆名称");
        ui.add(titleCard, buildInlineSwitchRow(
                "显示顶部车辆名称",
                "关闭后隐藏座舱与表盘顶部的车辆标题",
                showTitleSwitch,
                checked -> {
                    draftShowTitle = checked;
                    refreshUiState();
                }), 0);

        vehicleNameEditorRow = ui.row();
        vehicleNameInput = new EditText(dialogs.context());
        dialogs.styleInput(vehicleNameInput);
        vehicleNameInput.setSingleLine(true);
        vehicleNameInput.setTextSize(14);
        vehicleNameInput.setMinHeight(ui.dp(40));
        vehicleNameInput.setMinimumHeight(ui.dp(40));
        vehicleNameInput.setPadding(ui.dp(11), ui.dp(7), ui.dp(11), ui.dp(7));
        vehicleNameInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        String officialHint = app.officialCardVehicleName();
        String fallbackHint = PhoneCockpitCard.isUsableOfficialVehicleName(officialHint)
                ? officialHint.trim() : GarageApp.DEFAULT_VEHICLE_NAME;
        vehicleNameInput.setHint("默认：" + fallbackHint + "（最多 " + GarageApp.MAX_VEHICLE_NAME_LENGTH + " 字）");
        vehicleNameInput.setFilters(new InputFilter[]{codePointLengthFilter(GarageApp.MAX_VEHICLE_NAME_LENGTH)});
        vehicleNameInput.setText(GarageApp.DEFAULT_VEHICLE_NAME.equals(draftVehicleName) ? "" : draftVehicleName);
        ui.themeStyles().bind(vehicleNameInput, (v, palette) ->
                v.setBackground(ui.squircle(PhoneUiKit.surfaceColor(PhoneUiKit.PANEL, palette), 0, 12)));
        vehicleNameInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (syncingControls) return;
                String raw = s == null ? "" : s.toString();
                draftVehicleName = raw.trim().isEmpty()
                        ? GarageApp.DEFAULT_VEHICLE_NAME
                        : GarageApp.normalizeVehicleName(raw);
                if (resetVehicleNameButton != null) {
                    resetVehicleNameButton.setEnabled(!GarageApp.DEFAULT_VEHICLE_NAME.equals(draftVehicleName));
                }
                if (previewView != null) {
                    previewView.invalidate();
                }
            }
        });
        vehicleNameEditorRow.addView(vehicleNameInput, new LinearLayout.LayoutParams(0, -2, 1f));

        resetVehicleNameButton = miniActionButton("默认", () -> {
            draftVehicleName = GarageApp.DEFAULT_VEHICLE_NAME;
            syncingControls = true;
            try {
                vehicleNameInput.setText("");
            } finally {
                syncingControls = false;
            }
            refreshUiState();
        });
        LinearLayout.LayoutParams resetNameLp = new LinearLayout.LayoutParams(-2, ui.dp(36));
        resetNameLp.setMarginStart(ui.dp(6));
        vehicleNameEditorRow.addView(resetVehicleNameButton, resetNameLp);
        ui.add(titleCard, vehicleNameEditorRow, 8);
        ui.add(tab, titleCard, 0);

        // 2. Per-Vehicle Control Slots (Order, Show/Hide, Short Name)
        LinearLayout slotsCard = settingCard();
        LinearLayout slotsHeader = ui.row();
        slotsHeader.addView(ui.text("车控按键 · " + app.brand.name, 13, PhoneUiKit.INK, true),
                new LinearLayout.LayoutParams(0, -2, 1f));
        slotsSummaryView = ui.text("", 11, PhoneUiKit.MINT, false);
        slotsHeader.addView(slotsSummaryView);
        ui.add(slotsCard, slotsHeader, 0);

        if (app.brand.readOnly()) {
            TextView note = ui.text("当前品牌为只读车况模式，不包含可点击车控按键。", 12, PhoneUiKit.MUTED, false);
            ui.add(slotsCard, note, 6);
        } else if (draftOrder.isEmpty()) {
            TextView note = ui.text("尚未读取到小组件按钮映射，在首页绑定并刷新" + app.brand.name + "小组件后即可在此排序与改名。",
                    12, PhoneUiKit.MUTED, false);
            ui.add(slotsCard, note, 6);
        } else {
            TextView hint = ui.text("勾选控制显隐，按住右侧把手上下拖动排序（手机座舱全量显示，表端最多前 5 项）。",
                    11, PhoneUiKit.MUTED, false);
            ui.add(slotsCard, hint, 4);
            slotRowsView = new ReorderableRows(dialogs.context(), bodyScroll, this::moveSlotRow);
            ui.add(slotsCard, slotRowsView, 8);
            rebuildSlotRows();
        }
        ui.add(tab, slotsCard, 8);
        return tab;
    }

    private void onCarModePillTapped(WearDialConfig.CarMode chosen) {
        if (chosen == WearDialConfig.CarMode.CUSTOM && !hasActiveCustomImage()) {
            requestAlbumCarImage();
            return;
        }
        draftCarMode = chosen;
        refreshUiState();
    }

    private void resetDraftToDefaults() {
        draftScale = WearDialConfig.TextScale.MEDIUM;
        draftCarMode = WearDialConfig.CarMode.AUTO;
        draftHeroMetric = WearDialConfig.HeroMetric.AUTO;
        draftShowBars = true;
        draftShowTitle = true;
        draftMinimalMeta = false;
        draftShowSettings = true;
        draftHidden.clear();
        draftLabels.clear();
        draftOrder.clear();
        draftOrder.addAll(defaultOrder);
        if (draftCustomPng != null) {
            draftCustomPng = null;
            if (draftCustomBitmap != null && !draftCustomBitmap.isRecycled()) {
                draftCustomBitmap.recycle();
            }
            draftCustomBitmap = null;
        }
        draftClearCustomImage = false;
        rebuildSlotRows();
        refreshUiState();
        toast.accept("已重置为默认预览，点「保存」生效");
    }

    private void commitChanges() {
        String normalizedName = GarageApp.normalizeVehicleName(draftVehicleName);
        if (!normalizedName.equals(app.vehicleName())) {
            app.setVehicleName(normalizedName);
        }
        boolean customImageMutated = false;
        CustomCarImageStore store = app.customCarImages();
        if (store != null) {
            String activeVehicleId = app.activeVehicleId();
            String saveKey = CustomCarImageStore.safeVehicleKey(activeVehicleId, app.brand.id);
            if (draftCustomPng != null) {
                try {
                    store.saveCustomPngBytes(saveKey, draftCustomPng);
                    customImageMutated = true;
                } catch (IOException error) {
                    toast.accept("保存自定义车图失败，已回退官方车图模式");
                    if (draftCarMode == WearDialConfig.CarMode.CUSTOM) {
                        draftCarMode = WearDialConfig.CarMode.AUTO;
                    }
                }
            } else if (draftClearCustomImage) {
                if (!activeVehicleId.isEmpty() && store.clearVehicleImage(activeVehicleId)) {
                    customImageMutated = true;
                }
                if (app.boundVehiclesForBrand(app.brand.id).size() <= 1
                        && store.clearCustomImage(app.brand.id)) {
                    customImageMutated = true;
                }
                if (draftCarMode == WearDialConfig.CarMode.CUSTOM) {
                    draftCarMode = WearDialConfig.CarMode.AUTO;
                }
            }
        }
        if (draftCarMode == WearDialConfig.CarMode.CUSTOM && !hasSavedCustomImage()) {
            draftCarMode = WearDialConfig.CarMode.AUTO;
        }

        List<String> orderIds = new ArrayList<>(draftOrder.size());
        if (!draftOrder.equals(defaultOrder) || !draftHidden.isEmpty() || !draftLabels.isEmpty()) {
            for (CarAction action : draftOrder) {
                orderIds.add(action.id);
            }
        }
        WearDialConfig.BrandProfile nextProfile = new WearDialConfig.BrandProfile(
                draftCarMode,
                draftHeroMetric,
                draftShowBars,
                draftShowTitle,
                draftMinimalMeta,
                orderIds,
                draftHidden,
                draftLabels,
                draftShowSettings);
        app.saveWearDialConfig(draftScale, nextProfile, customImageMutated);
        onChanged.run();
        toast.accept(WearDialStudioModel.buildSaveReceipt(
                app.connectedWearDevices(), hasReadyWearSyncSession(), currentWearLinkStatus()));
    }

    private boolean hasReadyWearSyncSession() {
        return (app.link != null && app.link.hasConfirmedSessions()) || app.hasActiveWearSession();
    }

    private String currentWearLinkStatus() {
        return app.link == null ? "" : app.link.status();
    }

    private boolean hasSavedCustomImage() {
        CustomCarImageStore store = app.customCarImages();
        return store != null && store.hasCustomImageForVehicle(app.activeVehicleId(), app.brand.id);
    }

    private boolean hasActiveCustomImage() {
        if (draftCustomPng != null) return true;
        if (draftClearCustomImage) return false;
        return hasSavedCustomImage();
    }

    private void requestAlbumCarImage() {
        if (imagePickerLauncher == null) {
            toast.accept("当前入口暂不支持相册选图");
            return;
        }
        imagePickerLauncher.accept(this::handlePickedCarImageUri);
    }

    private void handlePickedCarImageUri(Uri uri) {
        if (uri == null || !dialogOpen) return;
        toast.accept("正在自动抠底与适配座舱尺寸…");
        app.ioExecutor().execute(() -> {
            CarImage.CustomImportResult imported;
            try {
                imported = CustomCarImageStore.decodeAndNormalizeUri(activity, uri);
            } catch (Exception failed) {
                imported = null;
            }
            CarImage.CustomImportResult finalResult = imported;
            activity.runOnUiThread(() -> {
                if (!dialogOpen || activity.isFinishing() || activity.isDestroyed()) return;
                if (finalResult == null || finalResult.pngBytes() == null) {
                    toast.accept("无法识别该图片，请选择清晰的车辆照片或透明 PNG");
                    return;
                }
                Bitmap preview = BitmapFactory.decodeByteArray(
                        finalResult.pngBytes(), 0, finalResult.pngBytes().length);
                if (draftCustomBitmap != null && !draftCustomBitmap.isRecycled()) {
                    draftCustomBitmap.recycle();
                }
                draftCustomBitmap = preview;
                draftCustomPng = finalResult.pngBytes();
                draftClearCustomImage = false;
                draftCarMode = WearDialConfig.CarMode.CUSTOM;
                refreshUiState();
                int chunks = finalResult.packaged().chunks().size();
                toast.accept(finalResult.mattedBackdrop()
                        ? ("已自动抠除背景（" + chunks + " 片），上方可实时预览")
                        : ("已裁切适配车图（" + chunks + " 片），上方可实时预览"));
            });
        });
    }

    private void clearDraftCustomImage() {
        draftCustomPng = null;
        draftClearCustomImage = true;
        if (draftCustomBitmap != null && !draftCustomBitmap.isRecycled()) {
            draftCustomBitmap.recycle();
        }
        draftCustomBitmap = null;
        if (draftCarMode == WearDialConfig.CarMode.CUSTOM) {
            draftCarMode = WearDialConfig.CarMode.AUTO;
        }
        refreshUiState();
        toast.accept("已移除自定义车图（点「保存」生效）");
    }

    private Bitmap resolveCustomCarBitmap() {
        if (draftCustomBitmap != null && !draftCustomBitmap.isRecycled()) {
            return draftCustomBitmap;
        }
        CustomCarImageStore store = app.customCarImages();
        if (!draftClearCustomImage && store != null) {
            byte[] savedBytes = store.readCustomPngBytesForVehicle(app.activeVehicleId(), app.brand.id);
            if (savedBytes != null && savedBytes.length > 0) {
                draftCustomBitmap = BitmapFactory.decodeByteArray(savedBytes, 0, savedBytes.length);
                return draftCustomBitmap;
            }
        }
        return null;
    }

    private Bitmap resolvePreviewCarBitmap() {
        if (draftCarMode.disablesCarImage()) return null;
        if (draftCarMode == WearDialConfig.CarMode.CUSTOM) {
            return resolveCustomCarBitmap();
        }
        if (!officialPreviewLoaded) {
            officialPreviewLoaded = true;
            byte[] raw = app.officialWidgetCarPngBytes();
            if (raw != null && raw.length > 0) {
                officialPreviewBitmap = BitmapFactory.decodeByteArray(raw, 0, raw.length);
            }
        }
        return officialPreviewBitmap != null && !officialPreviewBitmap.isRecycled()
                ? officialPreviewBitmap : null;
    }

    private void recyclePreviewBitmaps() {
        if (draftCustomBitmap != null && !draftCustomBitmap.isRecycled()) {
            draftCustomBitmap.recycle();
        }
        draftCustomBitmap = null;
        if (officialPreviewBitmap != null && !officialPreviewBitmap.isRecycled()) {
            officialPreviewBitmap.recycle();
        }
        officialPreviewBitmap = null;
    }

    private void applyPreset(WearDialConfig.Preset preset) {
        WearDialConfig.Snapshot current = new WearDialConfig.Snapshot(
                draftScale,
                1L,
                new WearDialConfig.BrandProfile(
                        draftCarMode, draftHeroMetric, draftShowBars, draftShowTitle, draftMinimalMeta,
                        List.of(), draftHidden, draftLabels, draftShowSettings));
        WearDialConfig.Snapshot updated = WearDialStudioModel.applyPresetPreservingCustomCar(
                current, preset, hasActiveCustomImage());
        draftScale = updated.textScale();
        draftCarMode = updated.brandProfile().carMode();
        draftHeroMetric = updated.brandProfile().heroMetric();
        draftShowBars = updated.brandProfile().showEnergyBars();
        draftShowTitle = updated.brandProfile().showTitle();
        draftMinimalMeta = updated.brandProfile().minimalMeta();
        refreshUiState();
    }

    private void promptEditSlotLabel(CarAction action) {
        if (WearDialStudioModel.isUnverifiedLynkAction(action, liveControls)) {
            toast.accept("请先在首页座舱点击该按钮完成图标标记，再自定义短名");
            return;
        }
        EditText input = new EditText(dialogs.context());
        dialogs.styleInput(input);
        input.setSingleLine(true);
        String defaultLabel = WearDialStudioModel.resolveBaseActionLabel(app.brand, action, liveControls);
        input.setHint("默认：" + defaultLabel + "（最多 " + WearDialConfig.MAX_CUSTOM_LABEL_CODE_POINTS + " 字）");
        input.setFilters(new InputFilter[]{codePointLengthFilter(WearDialConfig.MAX_CUSTOM_LABEL_CODE_POINTS)});
        String existing = draftLabels.getOrDefault(action.id, "");
        input.setText(existing);
        input.setSelection(input.getText().length());

        LinearLayout box = ui.column();
        box.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(4));
        box.addView(input);
        TextView tip = ui.text("留空或点「恢复默认」即跟随车辆状态自动显示（如上锁/解锁、开/关空调）。",
                12, PhoneUiKit.MUTED, false);
        ui.add(box, tip, 8);

        dialogs.builder()
                .setTitle("按键短名 · " + defaultLabel)
                .setView(box)
                .setNeutralButton("恢复默认", (d, w) -> {
                    draftLabels.remove(action.id);
                    rebuildSlotRows();
                    refreshUiState();
                })
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                    String raw = input.getText().toString();
                    String cleaned = WearDialConfig.normalizeCustomLabel(raw);
                    if (!raw.trim().isEmpty() && cleaned.isEmpty()) {
                        toast.accept("该名称为保留状态词，请换用其他 1–4 字短名");
                        return;
                    }
                    if (cleaned.isEmpty()) draftLabels.remove(action.id);
                    else draftLabels.put(action.id, cleaned);
                    rebuildSlotRows();
                    refreshUiState();
                })
                .show();
    }

    private void rebuildSlotRows() {
        if (slotRowsView == null) return;
        slotRowsView.removeAllViews();
        int visibleRank = 0;
        for (int index = 0; index < draftOrder.size(); index++) {
            CarAction action = draftOrder.get(index);
            boolean enabled = !draftHidden.contains(action.id);
            boolean unverifiedLynk = WearDialStudioModel.isUnverifiedLynkAction(action, liveControls);
            if (enabled) visibleRank++;
            boolean overLimit = enabled && visibleRank > WearDialConfig.MAX_HOME_SLOTS;

            LinearLayout row = ui.row();
            row.setMinimumHeight(ui.dp(46));
            row.setPaddingRelative(ui.dp(8), ui.dp(3), ui.dp(4), ui.dp(3));
            ui.bindSurface(row, PhoneUiKit.PANEL, 12);

            CheckBox check = new CheckBox(dialogs.context());
            check.setChecked(enabled);
            String title = WearDialStudioModel.formatSlotRowTitle(
                    app.brand, action, liveControls, draftLabels, overLimit);
            check.setText(title);
            check.setTextSize(13.5f);
            check.setSingleLine(true);
            check.setEllipsize(TextUtils.TruncateAt.END);
            boolean mutedRow = !enabled || unverifiedLynk;
            ui.themeStyles().bind(check, (view, palette) -> {
                CheckBox cb = (CheckBox) view;
                cb.setTextColor(PhoneUiKit.foreground(mutedRow ? PhoneUiKit.MUTED : PhoneUiKit.INK, palette));
                cb.setButtonTintList(new ColorStateList(
                        new int[][]{{android.R.attr.state_checked}, {}},
                        new int[]{PhoneUiKit.foreground(PhoneUiKit.MINT, palette),
                                PhoneUiKit.foreground(PhoneUiKit.MUTED, palette)}));
            });
            check.setOnClickListener(v -> {
                boolean wantChecked = check.isChecked();
                if (!wantChecked && enabledSlotCount() <= 1) {
                    check.setChecked(true);
                    toast.accept("请至少保留 1 个车控按键");
                    return;
                }
                if (wantChecked) draftHidden.remove(action.id);
                else draftHidden.add(action.id);
                rebuildSlotRows();
                refreshUiState();
            });
            row.addView(check, new LinearLayout.LayoutParams(0, -2, 1f));

            String custom = draftLabels.getOrDefault(action.id, "");
            String renameText = unverifiedLynk ? "待标记" : (custom.isEmpty() ? "改名" : "已改名");
            Button renameBtn = miniActionButton(renameText, () -> promptEditSlotLabel(action));
            renameBtn.setActivated(!unverifiedLynk && !custom.isEmpty());
            if (unverifiedLynk) {
                renameBtn.setAlpha(0.6f);
            }
            LinearLayout.LayoutParams renameLp = new LinearLayout.LayoutParams(-2, ui.dp(32));
            renameLp.setMarginStart(ui.dp(4));
            row.addView(renameBtn, renameLp);

            String baseLabel = WearDialStudioModel.resolveBaseActionLabel(app.brand, action, liveControls);
            ImageButton handle = ui.addHeaderIcon(row, R.drawable.ic_drag_handle,
                    "调整" + baseLabel + "顺序", () -> chooseSlotPosition(action));
            ui.themeStyles().bind(handle, (view, palette) -> view.setBackground(null));
            handle.setFocusable(true);
            slotRowsView.bindHandle(row, handle);

            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
            if (index > 0) rowLp.topMargin = ui.dp(6);
            slotRowsView.addView(row, rowLp);
        }
    }

    private void chooseSlotPosition(CarAction action) {
        int from = draftOrder.indexOf(action);
        if (from < 0) return;
        String[] positions = new String[draftOrder.size()];
        for (int i = 0; i < positions.length; i++) {
            positions[i] = "第 " + (i + 1) + " 位";
        }
        String label = WearDialStudioModel.resolveBaseActionLabel(app.brand, action, liveControls);
        dialogs.builder()
                .setTitle("调整「" + label + "」顺序")
                .setSingleChoiceItems(positions, from, (d, to) -> {
                    moveSlotRow(from, to);
                    d.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void moveSlotRow(int from, int to) {
        if (from == to || from < 0 || to < 0 || from >= draftOrder.size() || to >= draftOrder.size()) return;
        CarAction moved = draftOrder.remove(from);
        draftOrder.add(to, moved);
        rebuildSlotRows();
        refreshUiState();
    }

    private int enabledSlotCount() {
        int count = 0;
        for (CarAction action : draftOrder) {
            if (!draftHidden.contains(action.id)) count++;
        }
        return count;
    }

    private String resolvePreviewDisplayTitle() {
        return PhoneCockpitCard.resolveCockpitTitle(
                app.brand, draftVehicleName, app.officialCardVehicleName());
    }

    private void updateNeutralResetButtonState() {
        if (neutralResetButton == null) return;
        boolean atDefault = WearDialStudioModel.isDraftAtDefault(
                draftScale,
                draftCarMode,
                draftHeroMetric,
                draftShowBars,
                draftShowTitle,
                draftMinimalMeta,
                draftShowSettings,
                draftOrder,
                defaultOrder,
                draftHidden,
                draftLabels);
        neutralResetButton.setEnabled(!atDefault);
        neutralResetButton.setAlpha(atDefault ? 0.42f : 1.0f);
    }

    private void refreshUiState() {
        syncingControls = true;
        try {
            if (onlineSyncBadgeView != null) {
                List<String> devices = app.connectedWearDevices();
                boolean online = hasReadyWearSyncSession();
                onlineSyncBadgeView.setText(WearDialStudioModel.formatOnlineSyncBadge(
                        devices, online, currentWearLinkStatus()));
                ui.themeStyles().bind(onlineSyncBadgeView, (v, palette) ->
                        ((TextView) v).setTextColor(PhoneUiKit.foreground(
                                online ? PhoneUiKit.MINT : PhoneUiKit.MUTED, palette)));
            }

            WearDialStudioModel.PreviewFrame[] frames = WearDialStudioModel.PreviewFrame.values();
            for (int i = 0; i < frameButtons.size() && i < frames.length; i++) {
                frameButtons.get(i).setActivated(frames[i] == previewFrame);
            }
            if (viewportCaptionView != null) {
                viewportCaptionView.setText(previewFrame.viewportCaption());
            }

            int enabledSlots = enabledSlotCount();
            if (visualTabButton != null && controlsTabButton != null) {
                visualTabButton.setActivated(activeTab == WearDialStudioModel.StudioTab.VISUAL);
                controlsTabButton.setActivated(activeTab == WearDialStudioModel.StudioTab.CONTROLS);
                String controlsTitle = draftOrder.isEmpty()
                        ? WearDialStudioModel.StudioTab.CONTROLS.title
                        : (WearDialStudioModel.StudioTab.CONTROLS.title + " (" + enabledSlots + ")");
                controlsTabButton.setText(controlsTitle);
            }
            if (visualTabContainer != null && controlsTabContainer != null) {
                visualTabContainer.setVisibility(
                        activeTab == WearDialStudioModel.StudioTab.VISUAL ? View.VISIBLE : View.GONE);
                controlsTabContainer.setVisibility(
                        activeTab == WearDialStudioModel.StudioTab.CONTROLS ? View.VISIBLE : View.GONE);
            }

            // Active preset calculation
            WearDialConfig.Preset matchedPreset = WearDialStudioModel.matchingPreset(
                    draftScale, draftCarMode, draftHeroMetric, draftShowBars, draftShowTitle, draftMinimalMeta);
            WearDialConfig.Preset[] presets = WearDialConfig.Preset.values();
            for (int i = 0; i < presetButtons.size() && i < presets.length; i++) {
                presetButtons.get(i).setActivated(presets[i] == matchedPreset);
            }
            if (presetStatusView != null) {
                presetStatusView.setText(WearDialStudioModel.presetStatusText(matchedPreset));
                boolean isMatched = matchedPreset != null;
                ui.themeStyles().bind(presetStatusView, (v, palette) ->
                        ((TextView) v).setTextColor(PhoneUiKit.foreground(
                                isMatched ? PhoneUiKit.MINT : PhoneUiKit.MUTED, palette)));
            }

            // Car mode 3-segment pills + inline custom cutout strip
            WearDialConfig.CarMode[] carModes = {
                    WearDialConfig.CarMode.AUTO,
                    WearDialConfig.CarMode.CUSTOM,
                    WearDialConfig.CarMode.OFF
            };
            for (int i = 0; i < carModeButtons.size() && i < carModes.length; i++) {
                carModeButtons.get(i).setActivated(carModes[i] == draftCarMode);
            }
            boolean hasCustom = hasActiveCustomImage();
            if (customImageStrip != null) {
                customImageStrip.setVisibility(hasCustom ? View.VISIBLE : View.GONE);
                if (hasCustom) {
                    Bitmap thumb = resolveCustomCarBitmap();
                    if (customImageThumbView != null) {
                        customImageThumbView.setImageBitmap(thumb);
                    }
                    if (customImageStatusView != null) {
                        customImageStatusView.setText(draftCarMode == WearDialConfig.CarMode.CUSTOM
                                ? "已启用相册抠底车图"
                                : "已存相册车图（点「相册爱车」启用）");
                    }
                }
            }
            if (carModeHintView != null) {
                carModeHintView.setText(WearDialStudioModel.describeCarModeHint(
                        draftCarMode, app.brand.name, hasCustom));
            }

            // Font scale & Hero metric pills
            WearDialConfig.TextScale[] scales = WearDialConfig.TextScale.values();
            for (int i = 0; i < scaleButtons.size() && i < scales.length; i++) {
                scaleButtons.get(i).setActivated(scales[i] == draftScale);
            }
            for (int i = 0; i < heroButtons.size() && i < heroChoices.size(); i++) {
                heroButtons.get(i).setActivated(heroChoices.get(i) == draftHeroMetric);
            }

            if (energyBarsSwitch != null) {
                energyBarsSwitch.setChecked(draftShowBars);
            }
            if (minimalMetaSwitch != null) {
                minimalMetaSwitch.setChecked(draftMinimalMeta);
            }
            if (showSettingsSwitch != null) {
                showSettingsSwitch.setChecked(draftShowSettings);
            }
            if (showTitleSwitch != null) {
                showTitleSwitch.setChecked(draftShowTitle);
            }
            if (vehicleNameEditorRow != null) {
                vehicleNameEditorRow.setAlpha(draftShowTitle ? 1.0f : 0.45f);
            }
            if (resetVehicleNameButton != null) {
                resetVehicleNameButton.setEnabled(!GarageApp.DEFAULT_VEHICLE_NAME.equals(draftVehicleName));
            }
            if (slotsSummaryView != null) {
                if (app.brand.readOnly()) {
                    slotsSummaryView.setText("只读模式");
                } else if (draftOrder.isEmpty()) {
                    slotsSummaryView.setText("待绑定卡片");
                } else {
                    int wearShown = Math.min(WearDialConfig.MAX_HOME_SLOTS, enabledSlots);
                    slotsSummaryView.setText("已启用 " + enabledSlots + " 项 · 表端前 " + wearShown + " 项");
                }
            }
            updateNeutralResetButtonState();
            if (previewView != null) {
                previewView.invalidate();
            }
        } finally {
            syncingControls = false;
        }
    }

    private LinearLayout settingCard() {
        LinearLayout card = ui.column();
        card.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        ui.bindSurface(card, PhoneUiKit.CONTROL, 14);
        return card;
    }

    private LinearLayout buildInlineSwitchRow(
            String title,
            String subtitle,
            Switch toggle,
            Consumer<Boolean> onToggle) {
        LinearLayout row = ui.row();
        row.setPadding(ui.dp(2), ui.dp(2), ui.dp(2), ui.dp(2));
        LinearLayout copy = ui.column();
        copy.addView(ui.text(title, 13, PhoneUiKit.INK, false));
        TextView sub = ui.text(subtitle, 11, PhoneUiKit.MUTED, false);
        ui.add(copy, sub, 2);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1f));
        toggle.setOnCheckedChangeListener((btn, checked) -> {
            if (syncingControls) return;
            onToggle.accept(checked);
        });
        row.addView(toggle);
        row.setOnClickListener(v -> toggle.toggle());
        return row;
    }

    /**
     * Lightweight ghost/outline chip used exclusively for preview viewport switching so users
     * immediately distinguish preview-bezel toggling from persisted settings pills.
     */
    private Button viewportGhostChip(String text, Runnable onClick) {
        Button chip = new Button(dialogs.context());
        chip.setText(text);
        chip.setAllCaps(false);
        chip.setTextSize(11f);
        chip.setSingleLine(true);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setMinHeight(ui.dp(28));
        chip.setMinimumHeight(ui.dp(28));
        chip.setMinWidth(0);
        chip.setMinimumWidth(0);
        chip.setPadding(ui.dp(4), ui.dp(2), ui.dp(4), ui.dp(2));
        chip.setStateListAnimator(null);
        chip.setElevation(0f);
        ui.themeStyles().bind(chip, (view, palette) -> {
            Button b = (Button) view;
            boolean day = palette == ThemeStyles.DAY;
            int activeInk = PhoneUiKit.foreground(PhoneUiKit.MINT, palette);
            int mutedInk = PhoneUiKit.foreground(PhoneUiKit.MUTED, palette);
            b.setTextColor(new ColorStateList(PhoneUiKit.BUTTON_STATES,
                    new int[]{mutedInk, activeInk, mutedInk}));

            GradientDrawable activeBg = new GradientDrawable();
            activeBg.setCornerRadius(ui.dp(9));
            activeBg.setColor(day ? 0x1F256FF0 : 0x264D94FF);
            activeBg.setStroke(Math.max(1, ui.dp(1)), day ? 0x66256FF0 : 0x73599CFF);

            GradientDrawable idleBg = new GradientDrawable();
            idleBg.setCornerRadius(ui.dp(9));
            idleBg.setColor(Color.TRANSPARENT);
            idleBg.setStroke(1, day ? 0x1F11141C : 0x22FFFFFF);

            android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
            states.addState(new int[]{android.R.attr.state_activated}, activeBg);
            states.addState(new int[]{}, idleBg);

            GradientDrawable mask = new GradientDrawable();
            mask.setCornerRadius(ui.dp(9));
            mask.setColor(Color.WHITE);
            b.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(PhoneUiKit.rippleColor(palette)), states, mask));
        });
        MiuixUiPrimitives.attachSpringPress(chip);
        chip.setOnClickListener(v -> onClick.run());
        return chip;
    }

    private Button compactSegmentButton(String text, Runnable onClick) {
        Button button = ui.button(text, onClick);
        button.setTextSize(12.5f);
        button.setSingleLine(true);
        button.setMinHeight(ui.dp(36));
        button.setMinimumHeight(ui.dp(36));
        button.setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4));
        ui.themeStyles().bind(button, (target, palette) -> {
            int activeFill = PhoneUiKit.surfaceColor(PhoneUiKit.PRIMARY_CONTROL, palette);
            int idleFill = Color.TRANSPARENT;
            ColorStateList fillList = new ColorStateList(
                    PhoneUiKit.BUTTON_STATES, new int[]{idleFill, activeFill, idleFill});
            MiuixUiPrimitives.SquircleDrawable surface =
                    new MiuixUiPrimitives.SquircleDrawable(fillList, 0, ui.dp(11), 0f);
            ((Button) target).setTextColor(new ColorStateList(PhoneUiKit.BUTTON_STATES, new int[]{
                    PhoneUiKit.foreground(PhoneUiKit.MUTED, palette),
                    PhoneUiKit.foreground(PhoneUiKit.MINT, palette),
                    PhoneUiKit.foreground(PhoneUiKit.MUTED, palette)}));
            target.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(PhoneUiKit.rippleColor(palette)),
                    surface,
                    ui.squircle(Color.WHITE, 0, 11)));
        });
        return button;
    }

    private Button compactPillButton(String text, Runnable onClick) {
        Button button = ui.button(text, onClick);
        button.setTextSize(12f);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setMinHeight(ui.dp(35));
        button.setMinimumHeight(ui.dp(35));
        button.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
        ui.themeStyles().bind(button, (target, palette) -> {
            int idleFill = PhoneUiKit.surfaceColor(PhoneUiKit.PANEL, palette);
            int activeFill = PhoneUiKit.surfaceColor(PhoneUiKit.PRIMARY_CONTROL, palette);
            ColorStateList fillList = new ColorStateList(
                    PhoneUiKit.BUTTON_STATES, new int[]{idleFill, activeFill, idleFill});
            MiuixUiPrimitives.SquircleDrawable surface =
                    new MiuixUiPrimitives.SquircleDrawable(fillList, 0, ui.dp(12), 0f);
            ((Button) target).setTextColor(new ColorStateList(PhoneUiKit.BUTTON_STATES, new int[]{
                    PhoneUiKit.foreground(0xff81939a, palette),
                    PhoneUiKit.foreground(PhoneUiKit.MINT, palette),
                    PhoneUiKit.foreground(PhoneUiKit.INK, palette)}));
            target.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(PhoneUiKit.rippleColor(palette)),
                    surface,
                    ui.squircle(Color.WHITE, 0, 12)));
        });
        return button;
    }

    private Button miniActionButton(String text, Runnable onClick) {
        Button btn = compactPillButton(text, onClick);
        btn.setTextSize(11.5f);
        btn.setMinHeight(ui.dp(30));
        btn.setMinimumHeight(ui.dp(30));
        btn.setPadding(ui.dp(9), ui.dp(2), ui.dp(9), ui.dp(2));
        return btn;
    }

    private static InputFilter codePointLengthFilter(int maxCodePoints) {
        return (source, start, end, dest, dstart, dend) -> {
            if (start == end) return null;
            int retained = Character.codePointCount(dest, 0, dstart)
                    + Character.codePointCount(dest, dend, dest.length());
            int available = maxCodePoints - retained;
            if (available <= 0) return "";
            if (Character.codePointCount(source, start, end) <= available) return null;
            return source.subSequence(start, Character.offsetByCodePoints(source, start, available));
        };
    }

    private List<String> previewButtonLabels() {
        return WearDialStudioModel.buildPreviewButtonLabels(
                app.brand,
                draftOrder,
                draftHidden,
                draftLabels,
                liveControls,
                previewFrame);
    }

    private PreviewReading computePreviewReading() {
        VehicleStatus live = app.currentVehicleReading();
        boolean twoWheel = app.brand.isTwoWheel();
        boolean hasLive = live != null && (live.updatedAt() > 0
                || live.totalKm() != null || live.electricKm() != null
                || (!twoWheel && live.fuelKm() != null) || live.electricPercent() != null);
        JSONObject rawJson;
        try {
            if (hasLive) {
                rawJson = new JSONObject(live.json().toString());
                if (twoWheel) {
                    rawJson.remove("fuelKm");
                    rawJson.remove("fuelPercent");
                }
            } else if (twoWheel) {
                rawJson = new JSONObject()
                        .put("totalKm", 78)
                        .put("electricKm", 78)
                        .put("electricPercent", 86)
                        .put("motion", "已驻车")
                        .put("updatedAt", 1L);
            } else {
                rawJson = new JSONObject()
                        .put("totalKm", 520)
                        .put("electricKm", 145)
                        .put("electricPercent", 82)
                        .put("fuelKm", 375)
                        .put("fuelPercent", 64)
                        .put("motion", "已驻车")
                        .put("updatedAt", 1L);
            }
            WearDialConfig.BrandProfile draftProfile = new WearDialConfig.BrandProfile(
                    draftCarMode, draftHeroMetric, draftShowBars, draftShowTitle, draftMinimalMeta,
                    List.of(), Set.of(), Map.of(), draftShowSettings);
            JSONObject compiled = WearDialConfig.compileVehicleJson(rawJson, draftProfile);
            String heroNum;
            String heroUnit;
            if ((draftHeroMetric == WearDialConfig.HeroMetric.ELEC_PCT
                    || (twoWheel && draftHeroMetric == WearDialConfig.HeroMetric.AUTO))
                    && rawJson.has("electricPercent") && !rawJson.isNull("electricPercent")) {
                heroNum = String.valueOf(rawJson.optInt("electricPercent"));
                heroUnit = "%";
            } else if (compiled.has("totalKm") && !compiled.isNull("totalKm")) {
                heroNum = String.valueOf(compiled.optInt("totalKm"));
                heroUnit = " km";
            } else if (compiled.has("electricKm") && !compiled.isNull("electricKm")) {
                heroNum = String.valueOf(compiled.optInt("electricKm"));
                heroUnit = " km";
            } else if (compiled.has("electricPercent") && !compiled.isNull("electricPercent")) {
                heroNum = String.valueOf(compiled.optInt("electricPercent"));
                heroUnit = "%";
            } else {
                heroNum = twoWheel ? "86" : "520";
                heroUnit = twoWheel ? "%" : " km";
            }
            String evText = "";
            int evPct = 0;
            String fuelText = "";
            int fuelPct = 0;
            if (draftShowBars) {
                if (rawJson.has("electricKm") && !rawJson.isNull("electricKm")) {
                    evText = rawJson.optInt("electricKm") + " km";
                } else if (rawJson.has("electricPercent") && !rawJson.isNull("electricPercent")) {
                    evText = rawJson.optInt("electricPercent") + "%";
                }
                evPct = rawJson.optInt("electricPercent", evText.isEmpty() ? 0 : 80);
                if (!twoWheel) {
                    if (rawJson.has("fuelKm") && !rawJson.isNull("fuelKm")) {
                        fuelText = rawJson.optInt("fuelKm") + " km";
                    } else if (rawJson.has("fuelPercent") && !rawJson.isNull("fuelPercent")) {
                        fuelText = rawJson.optInt("fuelPercent") + "%";
                    }
                    fuelPct = rawJson.optInt("fuelPercent", fuelText.isEmpty() ? 0 : 60);
                }
            }
            String motion = compiled.optString("motion", "").trim();
            return new PreviewReading(heroNum, heroUnit, evText, evPct, fuelText, fuelPct, motion);
        } catch (JSONException fallback) {
            return new PreviewReading("520", " km", draftShowBars ? "145 km" : "", 82,
                    draftShowBars && !twoWheel ? "375 km" : "", 64, draftMinimalMeta ? "" : "已驻车");
        }
    }

    private record PreviewReading(
            String heroNum,
            String heroUnit,
            String evText,
            int evPct,
            String fuelText,
            int fuelPct,
            String motion) {}

    private static final class MaxHeightScrollView extends ScrollView {
        private final int maxHeightPx;

        MaxHeightScrollView(Context context, int maxHeightPx) {
            super(context);
            this.maxHeightPx = maxHeightPx;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int cappedHeightSpec = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY
                    ? heightMeasureSpec
                    : MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST);
            super.onMeasure(widthMeasureSpec, cappedHeightSpec);
        }
    }

    private final class MiniDialPreviewView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        MiniDialPreviewView(Context context) {
            super(context);
            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float d = getResources().getDisplayMetrics().density;

            boolean dayBackdrop = dialogs.isDay();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(dayBackdrop ? 0xFFE3EAF5 : 0xFF0E1422);
            rect.set(0, 0, w, h);
            canvas.drawRoundRect(rect, 14 * d, 14 * d, paint);

            PreviewReading reading = computePreviewReading();
            Bitmap previewCarBmp = draftCarMode.disablesCarImage() ? null : resolvePreviewCarBitmap();
            boolean showCar = previewCarBmp != null
                    && !previewCarBmp.isRecycled()
                    && previewCarBmp.getWidth() > 0
                    && previewCarBmp.getHeight() > 0;

            if (previewFrame == WearDialStudioModel.PreviewFrame.PHONE_COCKPIT) {
                drawPhoneCockpitPreview(canvas, w, h, d, dayBackdrop, reading, previewCarBmp, showCar);
                return;
            }
            drawWearableBezelPreview(canvas, w, h, d, reading, previewCarBmp, showCar);
        }

        private void drawPhoneCockpitPreview(
                Canvas canvas,
                float w,
                float h,
                float d,
                boolean dayBackdrop,
                PreviewReading reading,
                Bitmap carBmp,
                boolean showCar) {
            float padX = 12 * d;
            float padY = 8 * d;
            float left = padX;
            float top = padY;
            float right = w - padX;
            float bottom = h - padY;
            float cardW = right - left;

            // Cockpit squircle card surface
            rect.set(left, top, right, bottom);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(dayBackdrop ? 0xFFFDFEFF : 0xFF172033);
            canvas.drawRoundRect(rect, 16 * d, 16 * d, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, 0.8f * d));
            paint.setColor(dayBackdrop ? 0x2211141C : 0x24FFFFFF);
            canvas.drawRoundRect(rect, 16 * d, 16 * d, paint);
            paint.setStyle(Paint.Style.FILL);

            int inkColor = dayBackdrop ? MiuixUiPrimitives.LIGHT_INK : MiuixUiPrimitives.NIGHT_GLASS_INK;
            int mutedColor = dayBackdrop ? MiuixUiPrimitives.LIGHT_MUTED : MiuixUiPrimitives.NIGHT_GLASS_MUTED;
            int accentColor = dayBackdrop ? MiuixUiPrimitives.HYPER_BLUE_DAY : MiuixUiPrimitives.HYPER_BLUE_DARK;
            float scale = draftScale.factor;

            float innerL = left + 12 * d;
            float innerR = right - 12 * d;
            float cursorY = top + 9 * d;

            // 1. Header Row (Optional Vehicle Title + Status Dot / Motion Pill)
            String displayTitle = resolvePreviewDisplayTitle();
            if (draftShowTitle) {
                textPaint.setColor(inkColor);
                textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                textPaint.setTextSize(10.5f * d * Math.min(1.08f, scale));
                textPaint.setTextAlign(Paint.Align.LEFT);
                String clippedTitle = displayTitle.length() > 12
                        ? displayTitle.substring(0, 11) + "…" : displayTitle;
                canvas.drawText(clippedTitle, innerL, cursorY + 8.5f * d, textPaint);
            }
            String motion = reading.motion();
            boolean showMotionText = !draftMinimalMeta && !motion.isEmpty();
            float dotX = showMotionText ? (innerR - 32 * d) : (innerR - 4 * d);
            paint.setColor(accentColor);
            canvas.drawCircle(dotX, cursorY + 5 * d, 2.3f * d, paint);
            if (showMotionText) {
                textPaint.setColor(mutedColor);
                textPaint.setTypeface(Typeface.DEFAULT);
                textPaint.setTextSize(8f * d);
                textPaint.setTextAlign(Paint.Align.RIGHT);
                String shortMotion = motion.length() > 4 ? motion.substring(0, 4) : motion;
                canvas.drawText(shortMotion, innerR, cursorY + 7.8f * d, textPaint);
            }
            cursorY += draftShowTitle ? 15 * d : 8 * d;

            // 2. Bottom Control Tiles Geometry (computed first so middle hero/car fits cleanly)
            List<String> btns = previewButtonLabels();
            int shownBtns = Math.min(6, btns.size());
            int cols = (shownBtns == 3 || shownBtns >= 5) ? 3 : (shownBtns == 1 ? 1 : 2);
            int rows = shownBtns == 0 ? 0 : ((shownBtns + cols - 1) / cols);
            float btnH = rows >= 2 ? 17 * d : 20 * d;
            float btnGap = 4 * d;
            float gridH = rows == 0 ? 0 : (rows * btnH + (rows - 1) * btnGap);
            float gridTop = bottom - 8 * d - gridH;

            // 3. Middle Hero Numeral + Energy Bars + Real Car Bitmap
            float midBottom = gridTop - 5 * d;
            float midH = Math.max(24 * d, midBottom - cursorY);
            if (showCar) {
                float leftZoneW = (innerR - innerL) * 0.50f;
                float heroSize = Math.min(22f * d * scale, midH * 0.56f);
                textPaint.setColor(inkColor);
                textPaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
                textPaint.setTextSize(heroSize);
                textPaint.setTextAlign(Paint.Align.LEFT);
                float heroBaseY = cursorY + heroSize * 0.92f + 2 * d;
                canvas.drawText(reading.heroNum() + reading.heroUnit(), innerL, heroBaseY, textPaint);

                if (draftShowBars && (!reading.evText().isEmpty() || !reading.fuelText().isEmpty())) {
                    float barY = heroBaseY + 5 * d;
                    float barW = leftZoneW - 6 * d;
                    boolean dual = !reading.evText().isEmpty() && !reading.fuelText().isEmpty();
                    if (dual) {
                        float halfW = (barW - 5 * d) / 2f;
                        drawMiniBar(canvas, innerL, barY, halfW, reading.evPct(), 0xFF34C759, dayBackdrop, d);
                        drawMiniBar(canvas, innerL + halfW + 5 * d, barY, halfW, reading.fuelPct(), accentColor, dayBackdrop, d);
                    } else {
                        int pct = !reading.evText().isEmpty() ? reading.evPct() : reading.fuelPct();
                        int barCol = !reading.evText().isEmpty() ? 0xFF34C759 : accentColor;
                        drawMiniBar(canvas, innerL, barY, barW, pct, barCol, dayBackdrop, d);
                    }
                }

                float carBoxW = (innerR - innerL) * 0.48f;
                float carBoxH = Math.max(22 * d, midH - 2 * d);
                float fit = Math.min(carBoxW / carBmp.getWidth(), carBoxH / carBmp.getHeight());
                float dw = carBmp.getWidth() * fit;
                float dh = carBmp.getHeight() * fit;
                float carCx = innerR - carBoxW / 2f;
                float carCy = cursorY + midH / 2f;
                rect.set(carCx - dw / 2f, carCy - dh / 2f, carCx + dw / 2f, carCy + dh / 2f);
                canvas.drawBitmap(carBmp, null, rect, bitmapPaint);
            } else {
                float cx = (left + right) / 2f;
                float heroSize = Math.min(26f * d * scale, midH * 0.62f);
                textPaint.setColor(inkColor);
                textPaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
                textPaint.setTextSize(heroSize);
                textPaint.setTextAlign(Paint.Align.CENTER);
                float heroBaseY = cursorY + (midH - (draftShowBars ? 10 * d : 0)) * 0.64f;
                canvas.drawText(reading.heroNum() + reading.heroUnit(), cx, heroBaseY, textPaint);

                if (draftShowBars && (!reading.evText().isEmpty() || !reading.fuelText().isEmpty())) {
                    float barW = cardW * 0.56f;
                    float barY = heroBaseY + 5 * d;
                    boolean dual = !reading.evText().isEmpty() && !reading.fuelText().isEmpty();
                    if (dual) {
                        float halfW = (barW - 6 * d) / 2f;
                        drawMiniBar(canvas, cx - 3 * d - halfW, barY, halfW, reading.evPct(), 0xFF34C759, dayBackdrop, d);
                        drawMiniBar(canvas, cx + 3 * d, barY, halfW, reading.fuelPct(), accentColor, dayBackdrop, d);
                    } else {
                        int pct = !reading.evText().isEmpty() ? reading.evPct() : reading.fuelPct();
                        int barCol = !reading.evText().isEmpty() ? 0xFF34C759 : accentColor;
                        drawMiniBar(canvas, cx - barW / 2f, barY, barW, pct, barCol, dayBackdrop, d);
                    }
                }
            }

            // 4. Bottom MIUIX Control Tiles Grid
            float gridW = innerR - innerL;
            for (int i = 0; i < shownBtns; i++) {
                int rIdx = i / cols;
                int cIdx = i % cols;
                int itemsInRow = (rIdx == rows - 1 && shownBtns % cols != 0) ? (shownBtns % cols) : cols;
                float cellW = (gridW - btnGap * (itemsInRow - 1)) / itemsInRow;
                float bx = innerL + cIdx * (cellW + btnGap);
                float by = gridTop + rIdx * (btnH + btnGap);
                rect.set(bx, by, bx + cellW, by + btnH);
                drawCockpitTile(canvas, rect, btns.get(i), i == 0, dayBackdrop, scale, d);
            }
        }

        private void drawWearableBezelPreview(
                Canvas canvas,
                float w,
                float h,
                float d,
                PreviewReading reading,
                Bitmap previewCarBmp,
                boolean showCar) {
            float bezelW;
            float bezelH;
            float bezelRadius;
            switch (previewFrame) {
                case SQUARE -> {
                    bezelH = h - 12 * d;
                    bezelW = bezelH * 0.92f;
                    bezelRadius = 26 * d;
                }
                case RECT -> {
                    bezelH = h - 10 * d;
                    bezelW = bezelH * 0.68f;
                    bezelRadius = 20 * d;
                }
                case CAPSULE -> {
                    bezelH = h - 10 * d;
                    bezelW = bezelH * 0.46f;
                    bezelRadius = bezelW / 2f;
                }
                default -> {
                    bezelH = h - 12 * d;
                    bezelW = bezelH;
                    bezelRadius = bezelH / 2f;
                }
            }

            float left = (w - bezelW) / 2f;
            float top = (h - bezelH) / 2f;
            float right = left + bezelW;
            float bottom = top + bezelH;
            float cx = (left + right) / 2f;

            rect.set(left, top, right, bottom);
            paint.setColor(0xFF0B1320);
            canvas.drawRoundRect(rect, bezelRadius, bezelRadius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.0f * d);
            paint.setColor(0xFF38506B);
            canvas.drawRoundRect(rect, bezelRadius, bezelRadius, paint);
            paint.setStyle(Paint.Style.FILL);

            boolean round = previewFrame == WearDialStudioModel.PreviewFrame.ROUND;
            boolean capsule = previewFrame == WearDialStudioModel.PreviewFrame.CAPSULE;
            float scale = draftScale.factor;

            float cursorY = top + (round ? 16 * d : 11 * d)
                    + (showCar ? 0f : (capsule ? 8 * d : 10 * d));

            if (draftShowTitle) {
                textPaint.setColor(0xFFE6F0FA);
                textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                textPaint.setTextSize((capsule ? 7.8f : 9.2f) * d * scale);
                textPaint.setTextAlign(Paint.Align.CENTER);
                String displayTitle = resolvePreviewDisplayTitle();
                int maxChars = capsule ? 6 : 9;
                String title = displayTitle.length() > maxChars
                        ? displayTitle.substring(0, maxChars - 1) + "…" : displayTitle;
                canvas.drawText(title, cx, cursorY + 7.5f * d, textPaint);
                cursorY += (capsule ? 11.5f : 13.5f) * d;
            } else {
                cursorY += 3 * d;
            }

            float baseHeroDp = showCar ? (capsule ? 15f : 19.5f) : (capsule ? 18.5f : 25f);
            textPaint.setColor(Color.WHITE);
            textPaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            textPaint.setTextSize(baseHeroDp * d * scale);
            textPaint.setTextAlign(Paint.Align.CENTER);
            String heroFull = reading.heroNum() + reading.heroUnit();
            float heroBaseline = cursorY + baseHeroDp * 0.88f * d * scale;
            canvas.drawText(heroFull, cx, heroBaseline, textPaint);
            cursorY = heroBaseline + 4 * d;

            if (draftShowBars && (!reading.evText().isEmpty() || !reading.fuelText().isEmpty())) {
                boolean dual = !reading.evText().isEmpty() && !reading.fuelText().isEmpty() && !capsule;
                float barTotalW = bezelW - (round ? 34 * d : 18 * d);
                if (dual) {
                    float eachW = (barTotalW - 5 * d) / 2f;
                    drawMiniBar(canvas, cx - 2.5f * d - eachW, cursorY, eachW, reading.evPct(), 0xFF6FE7A5, false, d);
                    drawMiniBar(canvas, cx + 2.5f * d, cursorY, eachW, reading.fuelPct(), 0xFF74B7FF, false, d);
                } else {
                    int pct = !reading.evText().isEmpty() ? reading.evPct() : reading.fuelPct();
                    int color = !reading.evText().isEmpty() ? 0xFF6FE7A5 : 0xFF74B7FF;
                    drawMiniBar(canvas, cx - barTotalW / 2f, cursorY, barTotalW, pct, color, false, d);
                }
                cursorY += 7.5f * d;
            }

            List<String> btns = previewButtonLabels();
            int shownBtns = capsule ? Math.min(2, btns.size()) : Math.min(5, btns.size());
            float gridPad = round ? 20 * d : 9 * d;
            float gridW = bezelW - gridPad * 2;
            float btnH = capsule ? 12 * d : 13.5f * d;
            float gap = 3f * d;
            int rows = capsule ? shownBtns : (shownBtns <= 3 ? 1 : 2);
            float bottomReserve = round ? 13.5f * d : 9 * d;
            float startY = bottom - bottomReserve - rows * btnH - Math.max(0, rows - 1) * gap;

            if (showCar && startY - cursorY >= 16 * d) {
                float carW = Math.min(bezelW * 0.70f, 84 * d);
                float carH = Math.min(startY - cursorY - 2 * d, 26 * d);
                float carY = cursorY + (startY - cursorY - carH) / 2f;
                float fit = Math.min(carW / previewCarBmp.getWidth(), carH / previewCarBmp.getHeight());
                float dw = previewCarBmp.getWidth() * fit;
                float dh = previewCarBmp.getHeight() * fit;
                rect.set(cx - dw / 2f, carY + (carH - dh) / 2f, cx + dw / 2f, carY + (carH + dh) / 2f);
                canvas.drawBitmap(previewCarBmp, null, rect, bitmapPaint);
            }

            if (capsule) {
                for (int i = 0; i < shownBtns; i++) {
                    float by = startY + i * (btnH + 2.5f * d);
                    rect.set(left + gridPad, by, right - gridPad, by + btnH);
                    drawMiniButton(canvas, rect, btns.get(i), i == 0, scale, d);
                }
            } else if (shownBtns == 5) {
                // 2 on top row + 3 on bottom row (matches 5-slot wearable grid)
                float topCellW = (gridW - gap) / 2f;
                for (int i = 0; i < 2; i++) {
                    float bx = left + gridPad + i * (topCellW + gap);
                    rect.set(bx, startY, bx + topCellW, startY + btnH);
                    drawMiniButton(canvas, rect, btns.get(i), i == 0, scale, d);
                }
                float botCellW = (gridW - gap * 2) / 3f;
                float botY = startY + btnH + gap;
                for (int i = 0; i < 3; i++) {
                    float bx = left + gridPad + i * (botCellW + gap);
                    rect.set(bx, botY, bx + botCellW, botY + btnH);
                    drawMiniButton(canvas, rect, btns.get(i + 2), false, scale, d);
                }
            } else {
                int cols = shownBtns == 3 ? 3 : (shownBtns == 1 ? 1 : 2);
                for (int i = 0; i < shownBtns; i++) {
                    int rIdx = i / cols;
                    int cIdx = i % cols;
                    float cellW = (gridW - gap * (cols - 1)) / cols;
                    float bx = left + gridPad + cIdx * (cellW + gap);
                    float by = startY + rIdx * (btnH + gap);
                    rect.set(bx, by, bx + cellW, by + btnH);
                    drawMiniButton(canvas, rect, btns.get(i), i == 0, scale, d);
                }
            }

            float statusY = top + (round ? 10 * d : 7.5f * d);
            paint.setColor(MiuixUiPrimitives.HYPER_BLUE_DARK);
            canvas.drawCircle(cx - (draftMinimalMeta || reading.motion().isEmpty() ? 0 : 13 * d),
                    statusY, 2.0f * d, paint);
            if (!draftMinimalMeta && !reading.motion().isEmpty() && !capsule) {
                textPaint.setColor(0xFF9FB4C9);
                textPaint.setTypeface(Typeface.DEFAULT);
                textPaint.setTextSize(7f * d);
                textPaint.setTextAlign(Paint.Align.LEFT);
                String shortMotion = reading.motion().length() > 4
                        ? reading.motion().substring(0, 4) : reading.motion();
                canvas.drawText(shortMotion, cx - 8.5f * d, statusY + 2.4f * d, textPaint);
            }
            if (draftShowSettings) {
                if (round) {
                    rect.set(cx - 11 * d, bottom - 10.5f * d, cx + 11 * d, bottom - 4f * d);
                    paint.setColor(0x8824364A);
                    canvas.drawRoundRect(rect, 3.2f * d, 3.2f * d, paint);
                    paint.setColor(0xFFA7BDD4);
                    canvas.drawCircle(cx, bottom - 7.2f * d, 1.3f * d, paint);
                } else {
                    float gx = right - (capsule ? 9f : 11.5f) * d;
                    float gy = top + (capsule ? 9f : 10.5f) * d;
                    paint.setColor(0x9924364A);
                    canvas.drawCircle(gx, gy, 4.2f * d, paint);
                    paint.setColor(0xFFB8CDE0);
                    canvas.drawCircle(gx, gy, 1.5f * d, paint);
                }
            }
        }

        private void drawMiniBar(
                Canvas canvas,
                float x,
                float y,
                float width,
                int pct,
                int fillColor,
                boolean dayCard,
                float d) {
            rect.set(x, y, x + width, y + 3.4f * d);
            paint.setColor(dayCard ? 0x2211141C : 0x42D3DEEB);
            canvas.drawRoundRect(rect, 2 * d, 2 * d, paint);
            float filled = width * Math.max(0.08f, Math.min(1f, pct / 100f));
            rect.set(x, y, x + filled, y + 3.4f * d);
            paint.setColor(fillColor);
            canvas.drawRoundRect(rect, 2 * d, 2 * d, paint);
        }

        private void drawCockpitTile(
                Canvas canvas,
                RectF bounds,
                String label,
                boolean active,
                boolean dayCard,
                float scale,
                float d) {
            if (active) {
                paint.setColor(dayCard ? 0xFFDCE9FF : 0xFF1E3C70);
            } else {
                paint.setColor(dayCard ? 0xFFEFF3FA : 0xFF232E45);
            }
            canvas.drawRoundRect(bounds, 6 * d, 6 * d, paint);
            textPaint.setColor(active
                    ? (dayCard ? MiuixUiPrimitives.HYPER_BLUE_DAY : 0xFF8AB8FF)
                    : (dayCard ? MiuixUiPrimitives.LIGHT_INK : 0xFFF2F7FC));
            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            textPaint.setTextSize(Math.min(10f * d, 8.2f * d * scale));
            textPaint.setTextAlign(Paint.Align.CENTER);
            String shortText = label.codePointCount(0, label.length()) > 4
                    ? label.substring(0, label.offsetByCodePoints(0, 4)) : label;
            canvas.drawText(shortText, bounds.centerX(), bounds.centerY() + 3.0f * d, textPaint);
        }

        private void drawMiniButton(Canvas canvas, RectF bounds, String label, boolean active, float scale, float d) {
            paint.setColor(active ? 0xB8256FF0 : 0xB81D2C43);
            canvas.drawRoundRect(bounds, 4.8f * d, 4.8f * d, paint);
            textPaint.setColor(0xFFF2F7FC);
            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            textPaint.setTextSize(Math.min(9.0f * d, 7.2f * d * scale));
            textPaint.setTextAlign(Paint.Align.CENTER);
            String shortText = label.codePointCount(0, label.length()) > 4
                    ? label.substring(0, label.offsetByCodePoints(0, 4)) : label;
            canvas.drawText(shortText, bounds.centerX(), bounds.centerY() + 2.6f * d, textPaint);
        }
    }
}
