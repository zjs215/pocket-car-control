package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.wear.WearDeviceClassifier;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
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
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Interactive Xiaomi HyperOS (MIUIX) bottom-sheet studio 2.0 for customizing phone cockpit card &amp;
 * wearable dual-screen dial appearance.
 *
 * <p>Key Studio 2.0 upgrades:
 * <ul>
 *   <li>Top-level 1st-tier segmented switcher ({@code 手机座舱} | {@code 穿戴表盘}) filtering phone-only vs
 *       wearable-only options cleanly;</li>
 *   <li>Side-by-side dual-screen live wearable stage ({@code 第 1 屏 · 车况主屏} + {@code 第 2 屏 · 车控副屏})
 *       aligned 1:1 with real 4-platform rendering and {@link BandDisplay#twoPage()};</li>
 *   <li>Interactive "tap-what-you-see" canvas hotspots jumping &amp; highlighting the target setting card;</li>
 *   <li>Unified MIUIX grouped flow with live Screen 1 / Screen 2 button list dividers and anti-clip
 *       {@link MaxHeightScrollView} bottom padding.</li>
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

    private WearDialStudioModel.StudioScope activeScope;
    private WearDialStudioModel.StudioTab activeSubTab = WearDialStudioModel.StudioTab.VISUAL;
    private final WearDialStudioModel.PreviewFrame initialAutoBezel;
    private final WearDialStudioModel.PreviewFrame initialBezelOverride;
    private WearDialStudioModel.PreviewFrame draftBezelOverride;
    private WearDialStudioModel.PreviewFrame wearableBezel;
    private AlertDialog studioAlertDialog;
    private LinearLayout secondarySubTabBar;
    private Button visualSubTabButton;
    private Button controlsSubTabButton;
    private LinearLayout rearQuickSlotsCard;
    private WearDialConfig.CarMode draftCarMode;
    private WearDialConfig.TextScale draftScale;
    private WearDialConfig.HeroMetric draftHeroMetric;
    private boolean draftShowBars;
    private boolean draftShowTitle;
    private boolean draftMinimalMeta;
    private boolean draftShowSettings;
    private WearDialConfig.RingStyle draftRingStyle;
    private WearDialConfig.RingMetric draftRingMetric;
    private WearDialConfig.RoundLayout draftRoundLayout;
    private WearDialConfig.SquareStyle draftSquareStyle;
    private WearDialConfig.SquareLayout draftSquareLayout;
    private WearDialConfig.BandStyle draftRectStyle;
    private WearDialConfig.BandCarView draftRectCarView;
    private WearDialConfig.BandStyle draftCapsuleStyle;
    private WearDialConfig.BandCarView draftCapsuleCarView;
    private WearDialStudioModel.PreviewSimState previewSimState = WearDialStudioModel.PreviewSimState.LIVE;
    private boolean draftBandTwoPage;
    private final boolean initialBandTwoPage;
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

    private static final DateTimeFormatter REAR_CLOCK_FMT = DateTimeFormatter.ofPattern("HH:mm");

    private final boolean rearScreenSupported;
    private Button phoneScopeButton;
    private Button rearScopeButton;
    private Button wearScopeButton;
    private LinearLayout rearScreenCard;
    private TextView rearEnvHintView;
    private Switch rearEnabledSwitch;
    private Switch rearPreviewPageSwitch;
    private Switch phoneRearPreviewToggleSwitch;
    private Switch rearDoubleTapSwitch;
    private Switch rearAllowLockedSwitch;
    private Switch rearButtonBgSwitch;
    private Switch rearButtonLabelSwitch;
    private Switch rearQuietShadeSwitch;
    private LinearLayout rearQuietShadeRow;
    private Button rearInstallSystemCardButton;
    private TextView rearFaceAuthHintView;
    private LinearLayout rearLockAuthBox;
    private Switch rearAutoCollapseSwitch;
    private LinearLayout rearAutoCollapseRow;
    private LinearLayout rearWakePresentationBox;
    private final List<Button> rearCarrierModeButtons = new ArrayList<>(3);
    private final List<Button> rearWakePresentationButtons = new ArrayList<>(2);
    private final List<Button> rearConfirmModeButtons = new ArrayList<>(3);
    private final List<Button> rearFaceSceneButtons = new ArrayList<>(3);
    private final List<Button> rearLockAuthButtons = new ArrayList<>(2);
    private final List<Button> rearBgButtons = new ArrayList<>(3);
    private final List<Button> rearLensModeButtons = new ArrayList<>(3);
    private final List<Button> rearLensScaleButtons = new ArrayList<>(3);
    private final List<Button> rearLensOffsetButtons = new ArrayList<>(3);
    private LinearLayout rearLensFineTuneBox;
    private final List<Button> rearSlotButtons = new ArrayList<>(XiaomiRearScreenModel.MAX_QUICK_SLOTS);
    private final List<XiaomiRearScreenModel.RearSlotOption> draftRearSlots = new ArrayList<>(XiaomiRearScreenModel.MAX_QUICK_SLOTS);
    private boolean draftRearEnabled;
    private boolean draftRearPreviewPage;
    private boolean draftRearDoubleTap = true;
    private boolean draftRearAllowLocked;
    private boolean draftRearShowButtonBg = true;
    private boolean draftRearShowButtonLabels = false;
    private boolean draftRearQuietShade = false;
    private boolean draftRearAutoCollapse = false;
    private XiaomiRearEnhancementPolicy.CarrierMode draftRearCarrierMode =
            XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD;
    private XiaomiRearEnhancementPolicy.WakePresentation draftRearWakePresentation =
            XiaomiRearEnhancementPolicy.WakePresentation.EXPANDED;
    private boolean previewRearSwipeCollapsed = false;
    private XiaomiRearEnhancementPolicy.ConfirmMode draftRearConfirmMode =
            XiaomiRearEnhancementPolicy.ConfirmMode.ALL_DOUBLE_TAP;
    private XiaomiRearEnhancementPolicy.RearFaceAuthScene draftRearFaceAuthScene =
            XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY;
    private XiaomiRearEnhancementPolicy.RearLockAuthMode draftRearLockAuthMode =
            XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE;
    private XiaomiRearScreenModel.BackgroundStyle draftRearBgStyle = XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW;
    private XiaomiRearScreenModel.LensRingMode draftRearLensRingMode = XiaomiRearScreenModel.LensRingMode.AUTO;
    private XiaomiRearScreenModel.LensRingScale draftRearLensRingScale = XiaomiRearScreenModel.LensRingScale.STANDARD;
    private XiaomiRearScreenModel.LensRingOffset draftRearLensRingOffset = XiaomiRearScreenModel.LensRingOffset.CENTER;
    private final List<Button> rearEnvModeButtons = new ArrayList<>(3);
    private LinearLayout rearEnvLunarRow;
    private Switch rearEnvLunarSwitch;
    private XiaomiRearEnvironmentModel.RearEnvInfoMode draftRearEnvMode =
            XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEATHER;
    private boolean draftRearShowLunar = false;
    private LinearLayout wearableBezelRow;
    private final List<Button> wearableBezelButtons = new ArrayList<>(4);
    private MiniDialPreviewView previewView;
    private TextView onlineSyncBadgeView;
    private TextView viewportCaptionView;
    private MaxHeightScrollView bodyScroll;
    private LinearLayout scrollContent;

    private LinearLayout phoneSyncHintCard;
    private TextView phoneSyncNoteView;
    private LinearLayout wearSpaceCard;
    private Button twoPageSplitButton;
    private Button singlePageScrollButton;
    private TextView wearPageLayoutHintView;
    private Switch showSettingsSwitch;
    private Switch minimalMetaSwitch;

    private LinearLayout wearTypographyPresetCard;
    private TextView presetStatusView;
    private TextView formFactorPresetHeaderTitleView;
    private LinearLayout formFactorPresetRow;
    private final List<WearDialConfig.Preset> activeFormFactorPresets = new ArrayList<>(4);
    private final List<Button> presetButtons = new ArrayList<>(3);
    private final List<Button> circularPresetButtons = new ArrayList<>(4);
    private final List<Button> scaleButtons = new ArrayList<>(3);

    private LinearLayout wearCircularRingCard;
    private TextView formFactorGaugeTitleView;
    private TextView circularRingStatusView;
    private LinearLayout roundGaugeBox;
    private LinearLayout squareGaugeBox;
    private LinearLayout rectGaugeBox;
    private LinearLayout capsuleGaugeBox;
    private final List<Button> ringStyleButtons = new ArrayList<>(4);
    private LinearLayout roundLayoutSection;
    private LinearLayout squareLayoutSection;
    private LinearLayout rectCarViewSection;
    private LinearLayout capsuleCarViewSection;
    private LinearLayout circularRingDetailBox;
    private final List<WearDialConfig.RingMetric> ringMetricChoices;
    private final List<Button> ringMetricButtons = new ArrayList<>(4);
    private final List<Button> roundLayoutButtons = new ArrayList<>(4);
    private final List<Button> squareStyleButtons = new ArrayList<>(3);
    private final List<Button> squareLayoutButtons = new ArrayList<>(3);
    private final List<WearDialConfig.BandStyle> rectStyleOrder = List.of(
            WearDialConfig.BandStyle.NONE,
            WearDialConfig.BandStyle.PERIMETER_RING,
            WearDialConfig.BandStyle.TWIN_RAIL,
            WearDialConfig.BandStyle.CROWN_ARC,
            WearDialConfig.BandStyle.SIDE_PILLAR);
    private final List<WearDialConfig.BandStyle> capsuleStyleOrder = List.of(
            WearDialConfig.BandStyle.NONE,
            WearDialConfig.BandStyle.PERIMETER_RING,
            WearDialConfig.BandStyle.CROWN_ARC,
            WearDialConfig.BandStyle.TWIN_RAIL,
            WearDialConfig.BandStyle.SIDE_PILLAR);
    private final List<Button> rectStyleButtons = new ArrayList<>(5);
    private final List<Button> capsuleStyleButtons = new ArrayList<>(5);
    private final List<Button> rectCarViewButtons = new ArrayList<>(3);
    private final List<Button> capsuleCarViewButtons = new ArrayList<>(3);
    private final List<Button> previewSimStateButtons = new ArrayList<>(3);
    private TextView circularRingHintView;

    private LinearLayout carImageCard;
    private final List<Button> carModeButtons = new ArrayList<>(3);
    private LinearLayout customImageStrip;
    private ImageView customImageThumbView;
    private TextView customImageStatusView;
    private TextView carModeHintView;

    private LinearLayout heroMetricCard;
    private final List<WearDialConfig.HeroMetric> heroChoices;
    private final List<Button> heroButtons = new ArrayList<>(5);
    private TextView heroMetricHintView;
    private Switch energyBarsSwitch;

    private LinearLayout titleCard;
    private LinearLayout rearScopeShortcutCard;
    private TextView rearScopeShortcutSubtitleView;
    private Switch showTitleSwitch;
    private LinearLayout vehicleNameEditorRow;
    private EditText vehicleNameInput;
    private Button resetVehicleNameButton;

    private LinearLayout controlSlotsCard;
    private TextView slotsSummaryView;
    private TextView slotsHintView;
    private ReorderableRows slotRowsView;
    private Button neutralResetButton;
    private ValueAnimator highlightAnimator;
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
        XiaomiRearCardController rearCtrl = app.xiaomiRearCard();
        this.rearScreenSupported = rearCtrl != null && rearCtrl.shouldShowStudioRearScope();
        this.activeScope = WearDialStudioModel.StudioScope.defaultFor(entrySource, this.rearScreenSupported);
        this.initialAutoBezel = WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                app.wearDeviceMode(),
                app.connectedWearDevices(),
                app.wearRememberedOrLiveScreenForm(),
                app.wearFallbackDeviceModelHint(),
                "");
        this.initialBezelOverride = WearDialStudioModel.PreviewFrame.fromScreenFormFactor(
                app.wearDialBezelOverride());
        this.draftBezelOverride = this.initialBezelOverride;
        this.wearableBezel = this.draftBezelOverride != null
                ? this.draftBezelOverride
                : this.initialAutoBezel;
        if (this.rearScreenSupported && rearCtrl != null) {
            XiaomiRearScreenModel.Config rearCfg = rearCtrl.currentConfig();
            this.draftRearEnabled = rearCfg.enabled();
            this.draftRearPreviewPage = rearCfg.previewPageEnabled();
            XiaomiRearEnhancementPolicy.EnhancementOptions rearEnh = rearCtrl.currentEnhancementOptions();
            this.draftRearCarrierMode = rearEnh.carrierMode();
            this.draftRearWakePresentation = rearEnh.wakePresentation();
            this.previewRearSwipeCollapsed = rearEnh.carrierMode().usesDirectRearOverlay()
                    && rearEnh.wakePresentation().startsCollapsed();
            this.draftRearConfirmMode = rearEnh.confirmMode();
            this.draftRearFaceAuthScene = rearEnh.faceAuthScene();
            this.draftRearLockAuthMode = rearEnh.lockAuthMode().normalizedActiveScope();
            this.draftRearDoubleTap = rearEnh.confirmMode() != XiaomiRearEnhancementPolicy.ConfirmMode.SINGLE_TAP;
            this.draftRearAllowLocked = rearCfg.allowWhileLocked();
            this.draftRearShowButtonBg = rearCfg.showButtonBackground();
            this.draftRearShowButtonLabels = rearEnh.showButtonLabels();
            this.draftRearQuietShade = rearEnh.quietShadeNotice();
            this.draftRearAutoCollapse = rearEnh.autoCollapseAfterVerified();
            this.draftRearBgStyle = rearCfg.backgroundStyle();
            this.draftRearLensRingMode = rearCfg.lensRingMode();
            this.draftRearLensRingScale = rearCfg.lensRingScale();
            this.draftRearLensRingOffset = rearCfg.lensRingOffset();
            this.draftRearSlots.addAll(rearCfg.preferredSlotOptions());
            XiaomiRearEnvironmentModel.EnvironmentOptions rearEnvOpts = rearCtrl.currentEnvironmentOptions();
            this.draftRearEnvMode = rearEnvOpts.mode();
            this.draftRearShowLunar = rearEnvOpts.showLunar();
        }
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
        this.draftRingStyle = profile.ringStyle();
        this.draftRingMetric = WearDialStudioModel.sanitizeRingMetric(
                profile.ringMetric(), app.brand.vehicleType());
        this.draftRoundLayout = profile.roundLayout();
        this.draftSquareStyle = profile.squareStyle();
        this.draftSquareLayout = profile.squareLayout();
        this.draftRectStyle = profile.rectStyle();
        this.draftRectCarView = profile.rectCarView();
        this.draftCapsuleStyle = profile.capsuleStyle();
        this.draftCapsuleCarView = profile.capsuleCarView();
        this.initialBandTwoPage = app.bandDisplay() != null && app.bandDisplay().twoPage();
        this.draftBandTwoPage = this.initialBandTwoPage;
        this.draftVehicleName = app.vehicleName();
        this.liveControls = app.resolveLiveControlsSnapshot();
        this.heroChoices = WearDialStudioModel.availableHeroMetrics(app.brand.vehicleType());
        this.ringMetricChoices = WearDialStudioModel.availableRingMetrics(app.brand.vehicleType());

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
        outerRoot.setPadding(ui.dp(16), ui.dp(2), ui.dp(16), ui.dp(2));

        // 1. Top-Level 1st-Tier Scope Switcher (手机座舱 | 穿戴表盘 | 妙享背屏)
        LinearLayout scopeBar = buildTopScopeBar();
        ui.add(outerRoot, scopeBar, 0);

        // 2. Pinned Real-Time Preview Stage (Single HD Cockpit Card / Dual-Screen Wearable / Rear Deco)
        LinearLayout stageCard = buildPinnedPreviewStage();
        ui.add(outerRoot, stageCard, 7);

        // 2B. Pinned 2nd-Tier Sub-Tab Switcher (画面与读数 | 按键与车名)
        secondarySubTabBar = buildSecondarySubTabBar();
        ui.add(outerRoot, secondarySubTabBar, 6);

        // 3. Anti-Clip Scrollable MIUIX Grouped Flow (weight = 1f + AT_MOST clamp prevents bottom-bar guillotine)
        int screenHeightPx = activity.getResources().getDisplayMetrics().heightPixels;
        int maxBodyHeightPx = Math.max(ui.dp(200), Math.min(ui.dp(340), (int) (screenHeightPx * 0.39f)));
        bodyScroll = new MaxHeightScrollView(dialogs.context(), maxBodyHeightPx);
        bodyScroll.setVerticalScrollBarEnabled(false);
        bodyScroll.setClipToPadding(false);
        bodyScroll.setPadding(0, ui.dp(4), 0, ui.dp(18));

        scrollContent = ui.column();
        scrollContent.setClipToPadding(false);
        scrollContent.setPadding(0, ui.dp(2), 0, ui.dp(12));
        bodyScroll.addView(scrollContent, new ScrollView.LayoutParams(-1, -2));

        buildUnifiedGroupedCards(scrollContent);

        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.topMargin = ui.dp(4);
        outerRoot.addView(bodyScroll, scrollLp);

        refreshUiState();

        AlertDialog alertDialog = dialogs.builder()
                .setTitle(WearDialStudioModel.dialogTitleFor(activeScope, rearScreenSupported))
                .setView(outerRoot)
                .setNeutralButton("恢复默认", null)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> commitChanges())
                .show();
        studioAlertDialog = alertDialog;

        neutralResetButton = alertDialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (neutralResetButton != null) {
            neutralResetButton.setOnClickListener(v -> resetDraftToDefaults());
            updateNeutralResetButtonState();
        }

        alertDialog.setOnDismissListener(d -> {
            dialogOpen = false;
            studioAlertDialog = null;
            if (highlightAnimator != null) {
                highlightAnimator.cancel();
                highlightAnimator = null;
            }
            recyclePreviewBitmaps();
        });
    }

    private LinearLayout buildTopScopeBar() {
        LinearLayout bar = ui.row();
        bar.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));
        ui.bindSurface(bar, PhoneUiKit.CONTROL, 14);

        phoneScopeButton = compactSegmentButton(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT.title,
                () -> selectStudioScope(WearDialStudioModel.StudioScope.PHONE_COCKPIT));
        wearScopeButton = compactSegmentButton(
                WearDialStudioModel.StudioScope.WEARABLE_DIAL.title,
                () -> selectStudioScope(WearDialStudioModel.StudioScope.WEARABLE_DIAL));
        rearScopeButton = compactSegmentButton(
                WearDialStudioModel.StudioScope.REAR_SCREEN.title,
                () -> selectStudioScope(WearDialStudioModel.StudioScope.REAR_SCREEN));

        bar.addView(phoneScopeButton, new LinearLayout.LayoutParams(0, ui.dp(36), 1f));
        LinearLayout.LayoutParams wearLp = new LinearLayout.LayoutParams(0, ui.dp(36), 1f);
        wearLp.setMarginStart(ui.dp(4));
        bar.addView(wearScopeButton, wearLp);
        if (rearScreenSupported) {
            LinearLayout.LayoutParams rearLp = new LinearLayout.LayoutParams(0, ui.dp(36), 1f);
            rearLp.setMarginStart(ui.dp(4));
            bar.addView(rearScopeButton, rearLp);
        } else {
            rearScopeButton.setVisibility(View.GONE);
        }
        return bar;
    }

    private LinearLayout buildSecondarySubTabBar() {
        LinearLayout row = ui.row();
        visualSubTabButton = compactPillButton(
                WearDialStudioModel.StudioTab.VISUAL.title,
                () -> selectStudioSubTab(WearDialStudioModel.StudioTab.VISUAL));
        visualSubTabButton.setMinHeight(ui.dp(32));
        visualSubTabButton.setMinimumHeight(ui.dp(32));
        controlsSubTabButton = compactPillButton(
                WearDialStudioModel.StudioTab.CONTROLS.title,
                () -> selectStudioSubTab(WearDialStudioModel.StudioTab.CONTROLS));
        controlsSubTabButton.setMinHeight(ui.dp(32));
        controlsSubTabButton.setMinimumHeight(ui.dp(32));

        row.addView(visualSubTabButton, new LinearLayout.LayoutParams(0, ui.dp(32), 1f));
        LinearLayout.LayoutParams ctrlLp = new LinearLayout.LayoutParams(0, ui.dp(32), 1f);
        ctrlLp.setMarginStart(ui.dp(6));
        row.addView(controlsSubTabButton, ctrlLp);
        return row;
    }

    private void jumpToRearScreenScopeFromShortcut() {
        if (!rearScreenSupported) return;
        activeSubTab = WearDialStudioModel.resolveTabOnRearShortcutJump(draftRearEnabled);
        selectStudioScope(WearDialStudioModel.StudioScope.REAR_SCREEN);
    }

    private void selectStudioScope(WearDialStudioModel.StudioScope nextScope) {
        if (nextScope == null || activeScope == nextScope) return;
        activeScope = nextScope;
        if (bodyScroll != null) {
            bodyScroll.scrollTo(0, 0);
        }
        rebuildSlotRows();
        refreshUiState();
    }

    private void selectStudioSubTab(WearDialStudioModel.StudioTab nextTab) {
        if (nextTab == null || activeSubTab == nextTab) return;
        activeSubTab = nextTab;
        if (bodyScroll != null) {
            bodyScroll.scrollTo(0, 0);
        }
        refreshUiState();
    }

    private LinearLayout buildPinnedPreviewStage() {
        LinearLayout stage = ui.column();
        stage.setPadding(ui.dp(11), ui.dp(8), ui.dp(11), ui.dp(8));
        ui.bindSurface(stage, PhoneUiKit.CONTROL, 16);

        LinearLayout metaRow = ui.row();
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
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

        // Compact 4-chip Wearable Bezel Switcher (visible ONLY in 穿戴表盘 scope)
        wearableBezelRow = ui.row();
        List<WearDialStudioModel.PreviewFrame> bezels = WearDialStudioModel.PreviewFrame.wearableBezels();
        for (int i = 0; i < bezels.size(); i++) {
            WearDialStudioModel.PreviewFrame bezel = bezels.get(i);
            Button chip = viewportGhostChip(bezel.label, () -> {
                selectWearableBezel(bezel, true);
                rebuildFormFactorPresetButtons();
                rebuildSlotRows();
                refreshUiState();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(27), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(5));
            wearableBezelRow.addView(chip, lp);
            wearableBezelButtons.add(chip);
        }
        ui.add(stage, wearableBezelRow, 6);

        previewView = new MiniDialPreviewView(dialogs.context());
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(-1, resolvePreviewStageHeightPx());
        previewLp.topMargin = ui.dp(6);
        stage.addView(previewView, previewLp);

        viewportCaptionView = ui.text("", 11, PhoneUiKit.MUTED, false);
        viewportCaptionView.setGravity(Gravity.CENTER_HORIZONTAL);
        viewportCaptionView.setSingleLine(true);
        viewportCaptionView.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(stage, viewportCaptionView, 4);
        return stage;
    }

    private void selectWearableBezel(WearDialStudioModel.PreviewFrame bezel, boolean explicitChipTap) {
        if (bezel == null || bezel == WearDialStudioModel.PreviewFrame.PHONE_COCKPIT) return;
        wearableBezel = bezel;
        if (explicitChipTap || draftBezelOverride != null || bezel != initialAutoBezel) {
            draftBezelOverride = bezel;
        }
    }

    private void syncDraftBezelAfterIndirectChange() {
        if (wearableBezel == null || wearableBezel == WearDialStudioModel.PreviewFrame.PHONE_COCKPIT) return;
        if (draftBezelOverride != null || wearableBezel != initialAutoBezel) {
            draftBezelOverride = wearableBezel;
        }
    }

    private int resolvePreviewStageHeightPx() {
        if (activeScope == WearDialStudioModel.StudioScope.WEARABLE_DIAL) {
            return ui.dp(174);
        }
        if (activeScope == WearDialStudioModel.StudioScope.REAR_SCREEN) {
            return ui.dp(166);
        }
        return ui.dp(150);
    }

    private void buildUnifiedGroupedCards(LinearLayout container) {
        // 0. Phone-only gentle cross-device sync notice (VISUAL sub-tab)
        phoneSyncHintCard = ui.column();
        phoneSyncHintCard.setPadding(ui.dp(11), ui.dp(8), ui.dp(11), ui.dp(8));
        ui.bindSurface(phoneSyncHintCard, PhoneUiKit.CONTROL, 12);
        phoneSyncNoteView = ui.text(
                "✦ " + WearDialStudioModel.phoneToWearSyncHint(
                        app.wearDeviceMode(), app.connectedWearDevices()),
                12,
                PhoneUiKit.MINT,
                false);
        phoneSyncHintCard.addView(phoneSyncNoteView);
        if (rearScreenSupported) {
            phoneRearPreviewToggleSwitch = ui.styledSwitch("在座舱栏显示小米背屏卡片页");
            ui.add(phoneSyncHintCard, buildInlineSwitchRow(
                    "在座舱栏并列显示「妙享背屏」第 3 页",
                    "与首页「原生座舱」「官方卡片」同栏左右滑动切换",
                    phoneRearPreviewToggleSwitch,
                    checked -> {
                        draftRearPreviewPage = checked;
                        refreshUiState();
                    }), 6);
        }
        ui.add(container, phoneSyncHintCard, 0);

        // 0B. Xiaomi 17/18 Pro Rear Screen Card Visual & Environment Configuration (REAR_SCREEN + VISUAL)
        rearScreenCard = settingCard();
        ui.add(rearScreenCard, ui.text("小米 17 / 18 Pro 妙享背屏", 13, PhoneUiKit.INK, true), 0);
        rearEnabledSwitch = ui.styledSwitch("常驻背屏车控卡");
        ui.add(rearScreenCard, buildInlineSwitchRow(
                "常驻背屏车控卡",
                "联动原生妙享/百变背屏卡片与息屏显示，支持反扣桌面快捷控车",
                rearEnabledSwitch,
                checked -> {
                    draftRearEnabled = checked;
                    refreshUiState();
                }), 8);
        rearPreviewPageSwitch = ui.styledSwitch("在首页座舱栏显示背屏页");
        ui.add(rearScreenCard, buildInlineSwitchRow(
                "在首页座舱栏并列显示第 3 页",
                "与「原生座舱」「官方卡片」同栏左右滑动切换",
                rearPreviewPageSwitch,
                checked -> {
                    draftRearPreviewPage = checked;
                    refreshUiState();
                }), 8);
        ui.add(rearScreenCard, ui.text("背屏底色风格", 12, PhoneUiKit.MUTED, false), 8);
        LinearLayout rearBgRow = ui.row();
        XiaomiRearScreenModel.BackgroundStyle[] bgStyles = XiaomiRearScreenModel.BackgroundStyle.values();
        for (int i = 0; i < bgStyles.length; i++) {
            XiaomiRearScreenModel.BackgroundStyle st = bgStyles[i];
            Button pill = compactPillButton(st.label, () -> {
                draftRearBgStyle = st;
                refreshUiState();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(34), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            rearBgRow.addView(pill, lp);
            rearBgButtons.add(pill);
        }
        ui.add(rearScreenCard, rearBgRow, 6);

        ui.add(rearScreenCard, ui.text("背屏日期与天气（顶部轮换 · 不压车图）", 12, PhoneUiKit.MUTED, false), 8);
        LinearLayout rearEnvModeRow = ui.row();
        XiaomiRearEnvironmentModel.RearEnvInfoMode[] rearEnvModes =
                XiaomiRearEnvironmentModel.RearEnvInfoMode.values();
        for (int i = 0; i < rearEnvModes.length; i++) {
            XiaomiRearEnvironmentModel.RearEnvInfoMode em = rearEnvModes[i];
            Button pill = compactPillButton(em.label, () -> {
                draftRearEnvMode = em;
                refreshUiState();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(34), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            rearEnvModeRow.addView(pill, lp);
            rearEnvModeButtons.add(pill);
        }
        ui.add(rearScreenCard, rearEnvModeRow, 6);

        rearEnvLunarSwitch = ui.styledSwitch("显示农历");
        rearEnvLunarRow = buildInlineSwitchRow(
                "同时显示农历",
                "在背屏日期星期后补充农历月日（如 腊月廿四）",
                rearEnvLunarSwitch,
                checked -> {
                    draftRearShowLunar = checked;
                    refreshUiState();
                });
        ui.add(rearScreenCard, rearEnvLunarRow, 6);

        ui.add(rearScreenCard, ui.text("背屏运行形态（可自由切换）", 12, PhoneUiKit.MUTED, false), 8);
        LinearLayout rearCarrierRow = ui.row();
        XiaomiRearEnhancementPolicy.CarrierMode[] carrierModes = XiaomiRearEnhancementPolicy.CarrierMode.values();
        for (int i = 0; i < carrierModes.length; i++) {
            XiaomiRearEnhancementPolicy.CarrierMode cm = carrierModes[i];
            Button pill = compactPillButton(cm.label, () -> {
                draftRearCarrierMode = cm;
                previewRearSwipeCollapsed = cm.usesDirectRearOverlay()
                        && draftRearWakePresentation.startsCollapsed();
                if (cm.usesDirectRearOverlay()) {
                    if (XiaomiRearOverlayController.isShizukuReadyForRearHost()) {
                        XiaomiRearOverlayController.tryAutoGrantOwnOverlayOpsViaShizuku(activity);
                    } else {
                        toast.accept("无通知直显需 Shizuku 运行并授权，未就绪时自动回退系统应用卡或原生卡片保底");
                    }
                }
                refreshUiState();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(34), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            rearCarrierRow.addView(pill, lp);
            rearCarrierModeButtons.add(pill);
        }
        ui.add(rearScreenCard, rearCarrierRow, 6);

        rearInstallSystemCardButton = compactPillButton("＋ 添加至背屏「我的应用」", () -> {
            XiaomiRearCardController ctrl = app.xiaomiRearCard();
            if (ctrl != null) {
                draftRearEnabled = true;
                ctrl.launchSystemAppCardInstaller(activity, toast);
                refreshUiState();
            }
        });
        rearInstallSystemCardButton.setMinHeight(ui.dp(35));
        rearInstallSystemCardButton.setMinimumHeight(ui.dp(35));
        ui.add(rearScreenCard, rearInstallSystemCardButton, 6);

        rearWakePresentationBox = ui.column();
        ui.add(rearWakePresentationBox, ui.text("点亮默认呼出形态（类应用卡底部上滑 / 点亮直显）", 12, PhoneUiKit.MUTED, false), 6);
        LinearLayout rearWakeRow = ui.row();
        XiaomiRearEnhancementPolicy.WakePresentation[] wakeModes =
                XiaomiRearEnhancementPolicy.WakePresentation.values();
        for (int i = 0; i < wakeModes.length; i++) {
            XiaomiRearEnhancementPolicy.WakePresentation wm = wakeModes[i];
            Button pill = compactPillButton(wm.label, () -> {
                draftRearWakePresentation = wm;
                previewRearSwipeCollapsed = draftRearCarrierMode.usesDirectRearOverlay()
                        && wm.startsCollapsed();
                toast.accept(wm.subtitle);
                refreshUiState();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(34), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            rearWakeRow.addView(pill, lp);
            rearWakePresentationButtons.add(pill);
        }
        ui.add(rearWakePresentationBox, rearWakeRow, 5);
        rearAutoCollapseSwitch = ui.styledSwitch("控车完成后自动收起回灵动条");
        rearAutoCollapseRow = buildInlineSwitchRow(
                "控车完成后自动收起回灵动条",
                "底部上滑模式下收到完成确认 2.5 秒无新触控自动缩回底部灵动条",
                rearAutoCollapseSwitch,
                checked -> {
                    draftRearAutoCollapse = checked;
                    refreshUiState();
                });
        ui.add(rearWakePresentationBox, rearAutoCollapseRow, 6);
        ui.add(rearScreenCard, rearWakePresentationBox, 2);

        rearQuietShadeSwitch = ui.styledSwitch("弱化主屏通知栏存在感");
        rearQuietShadeRow = buildInlineSwitchRow(
                "弱化主屏通知栏存在感",
                "原生卡片模式下折叠精简主屏通知文案（若完全不需要常驻通知栏可切至「系统应用卡」或「无通知直显」）",
                rearQuietShadeSwitch,
                checked -> {
                    draftRearQuietShade = checked;
                    refreshUiState();
                });
        ui.add(rearScreenCard, rearQuietShadeRow, 8);

        rearButtonBgSwitch = ui.styledSwitch("显示按钮背景");
        ui.add(rearScreenCard, buildInlineSwitchRow(
                "显示快捷按钮背景",
                "关闭后隐藏背屏按钮圆角底板，仅保留纯图标与状态圆点悬浮显示",
                rearButtonBgSwitch,
                checked -> {
                    draftRearShowButtonBg = checked;
                    refreshUiState();
                }), 8);

        rearButtonLabelSwitch = ui.styledSwitch("显示按钮短标签");
        ui.add(rearScreenCard, buildInlineSwitchRow(
                "显示按钮 2 字短标签",
                "在背屏快捷图标下方叠加「解锁 / 锁车 / 空调 / 寻车」精简文字，关闭则保持纯图标",
                rearButtonLabelSwitch,
                checked -> {
                    draftRearShowButtonLabels = checked;
                    refreshUiState();
                }), 8);

        ui.add(rearScreenCard, ui.text("双摄镜头油电百分比光环（上镜头纯电 · 下镜头燃油）", 12, PhoneUiKit.MUTED, false), 8);
        LinearLayout rearLensModeRow = ui.row();
        XiaomiRearScreenModel.LensRingMode[] ringModes = XiaomiRearScreenModel.LensRingMode.values();
        for (int i = 0; i < ringModes.length; i++) {
            XiaomiRearScreenModel.LensRingMode rm = ringModes[i];
            Button pill = compactPillButton(rm.label, () -> {
                draftRearLensRingMode = rm;
                refreshUiState();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(34), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            rearLensModeRow.addView(pill, lp);
            rearLensModeButtons.add(pill);
        }
        ui.add(rearScreenCard, rearLensModeRow, 6);

        rearLensFineTuneBox = ui.column();
        ui.add(rearLensFineTuneBox, ui.text("镜头光环尺寸与水平对位微调", 11, PhoneUiKit.MUTED, false), 6);
        LinearLayout rearLensScaleRow = ui.row();
        XiaomiRearScreenModel.LensRingScale[] rearLensScales = XiaomiRearScreenModel.LensRingScale.values();
        for (int i = 0; i < rearLensScales.length; i++) {
            XiaomiRearScreenModel.LensRingScale sc = rearLensScales[i];
            Button pill = compactPillButton("环径 · " + sc.label, () -> {
                draftRearLensRingScale = sc;
                refreshUiState();
            });
            pill.setTextSize(11f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(31), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(5));
            rearLensScaleRow.addView(pill, lp);
            rearLensScaleButtons.add(pill);
        }
        ui.add(rearLensFineTuneBox, rearLensScaleRow, 5);

        LinearLayout rearLensOffsetRow = ui.row();
        XiaomiRearScreenModel.LensRingOffset[] rearLensOffsets = XiaomiRearScreenModel.LensRingOffset.values();
        for (int i = 0; i < rearLensOffsets.length; i++) {
            XiaomiRearScreenModel.LensRingOffset off = rearLensOffsets[i];
            Button pill = compactPillButton("位置 · " + off.label, () -> {
                draftRearLensRingOffset = off;
                refreshUiState();
            });
            pill.setTextSize(11f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(31), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(5));
            rearLensOffsetRow.addView(pill, lp);
            rearLensOffsetButtons.add(pill);
        }
        ui.add(rearLensFineTuneBox, rearLensOffsetRow, 5);
        Button rearLensPixelCalBtn = compactPillButton("机型档案与像素级双轴精调 ›", () -> {
            XiaomiRearCardController ctrl = app.xiaomiRearCard();
            if (ctrl != null) {
                XiaomiRearLensCalibratorDialog.show(activity, ui, dialogs, toast, ctrl, () -> {
                    XiaomiRearScreenModel.Config synced = ctrl.currentConfig();
                    draftRearLensRingScale = synced.lensRingScale();
                    draftRearLensRingOffset = synced.lensRingOffset();
                    if (draftRearLensRingMode == XiaomiRearScreenModel.LensRingMode.OFF
                            && synced.lensRingMode() != XiaomiRearScreenModel.LensRingMode.OFF) {
                        draftRearLensRingMode = synced.lensRingMode();
                    }
                    refreshUiState();
                });
            }
        });
        rearLensPixelCalBtn.setTextSize(11f);
        rearLensPixelCalBtn.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(31)));
        ui.add(rearLensFineTuneBox, rearLensPixelCalBtn, 5);
        ui.add(rearScreenCard, rearLensFineTuneBox, 2);

        rearEnvHintView = ui.text("", 11, PhoneUiKit.MUTED, false);
        ui.add(rearScreenCard, rearEnvHintView, 8);
        LinearLayout rearGuideRow = ui.row();
        Button rearSysBtn = compactPillButton("系统背屏设置", () ->
                XiaomiRearDisplayHelper.openSubScreenSettings(
                        activity,
                        draftRearCarrierMode.usesDirectRearOverlay()
                                && XiaomiRearOverlayController.isShizukuReadyForRearHost(),
                        toast));
        Button rearTroubleBtn = compactPillButton("只显示时钟？排查引导 ›", () -> {
            XiaomiRearCardController ctrl = app.xiaomiRearCard();
            if (ctrl != null) {
                XiaomiRearDisplayHelper.showSetupAndTroubleshootingDialog(
                        activity, ui, dialogs, toast, ctrl, this::refreshUiState);
            }
        });
        rearGuideRow.addView(rearSysBtn, new LinearLayout.LayoutParams(0, ui.dp(34), 0.88f));
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(0, ui.dp(34), 1.12f);
        trLp.setMarginStart(ui.dp(6));
        rearGuideRow.addView(rearTroubleBtn, trLp);
        ui.add(rearScreenCard, rearGuideRow, 6);
        ui.add(container, rearScreenCard, 0);

        // 1. Wearable-only Presets & Typography Scale Card (WEARABLE_DIAL + VISUAL, surfaced first)
        wearTypographyPresetCard = settingCard();
        LinearLayout presetHeader = ui.row();
        presetHeader.addView(ui.text("表盘预设与字号", 13, PhoneUiKit.INK, true),
                new LinearLayout.LayoutParams(0, -2, 1f));
        presetStatusView = ui.text("", 11, PhoneUiKit.MINT, false);
        presetHeader.addView(presetStatusView);
        ui.add(wearTypographyPresetCard, presetHeader, 0);

        LinearLayout presetRow = ui.row();
        List<WearDialConfig.Preset> universalPresets = WearDialConfig.Preset.universalPresets();
        for (int i = 0; i < universalPresets.size(); i++) {
            WearDialConfig.Preset preset = universalPresets.get(i);
            Button btn = compactPillButton(preset.title, () -> applyPreset(preset));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(35), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            presetRow.addView(btn, lp);
            presetButtons.add(btn);
        }
        ui.add(wearTypographyPresetCard, presetRow, 6);

        LinearLayout circularPresetHeader = ui.row();
        circularPresetHeader.setGravity(Gravity.CENTER_VERTICAL);
        formFactorPresetHeaderTitleView = ui.text(
                WearDialStudioModel.formFactorPresetSectionTitle(wearableBezel), 11, PhoneUiKit.MUTED, false);
        circularPresetHeader.addView(formFactorPresetHeaderTitleView, new LinearLayout.LayoutParams(0, -2, 1f));
        circularPresetHeader.addView(ui.text("预览版通道抢先", 10, PhoneUiKit.MINT, false));
        ui.add(wearTypographyPresetCard, circularPresetHeader, 7);

        formFactorPresetRow = ui.column();
        rebuildFormFactorPresetButtons();
        ui.add(wearTypographyPresetCard, formFactorPresetRow, 4);

        LinearLayout scaleRow = ui.row();
        WearDialConfig.TextScale[] scales = WearDialConfig.TextScale.values();
        for (int i = 0; i < scales.length; i++) {
            WearDialConfig.TextScale scale = scales[i];
            Button pill = compactPillButton("字号 · " + scale.label, () -> {
                draftScale = scale;
                refreshUiState();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(34), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            scaleRow.addView(pill, lp);
            scaleButtons.add(pill);
        }
        ui.add(wearTypographyPresetCard, scaleRow, 6);
        ui.add(container, wearTypographyPresetCard, 0);

        // 1B. Form-Factor Adaptive Perimeter Gauge & Layout Card (圆表 / 方表 / 窄矩手环 / 胶囊手环)
        wearCircularRingCard = settingCard();
        LinearLayout ringHeader = ui.row();
        ringHeader.setGravity(Gravity.CENTER_VERTICAL);
        formFactorGaugeTitleView = ui.text("圆表外圈电量环", 13, PhoneUiKit.INK, true);
        ringHeader.addView(formFactorGaugeTitleView, new LinearLayout.LayoutParams(0, -2, 1f));
        circularRingStatusView = ui.text("", 11, PhoneUiKit.MINT, false);
        ringHeader.addView(circularRingStatusView);
        ui.add(wearCircularRingCard, ringHeader, 0);

        // (A) Round Watch Outer-Ring Style Pills
        roundGaugeBox = ui.column();
        WearDialConfig.RingStyle[] ringStyles = WearDialConfig.RingStyle.values();
        LinearLayout ringRow1 = ui.row();
        LinearLayout ringRow2 = ui.row();
        for (int i = 0; i < ringStyles.length; i++) {
            WearDialConfig.RingStyle style = ringStyles[i];
            Button pill = compactPillButton(style.label, () -> onRingStylePillTapped(style));
            LinearLayout targetRow = i < 2 ? ringRow1 : ringRow2;
            int col = i % 2;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(35), 1f);
            if (col > 0) lp.setMarginStart(ui.dp(6));
            targetRow.addView(pill, lp);
            ringStyleButtons.add(pill);
        }
        ui.add(roundGaugeBox, ringRow1, 0);
        ui.add(roundGaugeBox, ringRow2, 6);
        ui.add(wearCircularRingCard, roundGaugeBox, 6);

        // (B) Square Watch Squircle Halo / Dual Rail Pills
        squareGaugeBox = ui.column();
        WearDialConfig.SquareStyle[] squareStyles = WearDialConfig.SquareStyle.values();
        LinearLayout sqRow = ui.row();
        for (int i = 0; i < squareStyles.length; i++) {
            WearDialConfig.SquareStyle sq = squareStyles[i];
            Button pill = compactPillButton(sq.label, () -> onSquareStylePillTapped(sq));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(35), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            sqRow.addView(pill, lp);
            squareStyleButtons.add(pill);
        }
        ui.add(squareGaugeBox, sqRow, 0);
        ui.add(wearCircularRingCard, squareGaugeBox, 6);

        // (C1) Narrow-Rect Pro Smart Band (336x480) Dedicated Perimeter Ring / Light Rail / Crown Arc / Liquid Pillar Pills
        rectGaugeBox = ui.column();
        LinearLayout activeRectRow = null;
        for (int i = 0; i < rectStyleOrder.size(); i++) {
            int col = i % 2;
            if (col == 0) {
                activeRectRow = ui.row();
                ui.add(rectGaugeBox, activeRectRow, i == 0 ? 0 : 6);
            }
            WearDialConfig.BandStyle bs = rectStyleOrder.get(i);
            String label = WearDialStudioModel.bandStylePillLabel(
                    WearDialStudioModel.PreviewFrame.RECT, bs);
            Button pill = compactPillButton(label, () -> onRectBandStylePillTapped(bs));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(35), 1f);
            if (col > 0) lp.setMarginStart(ui.dp(6));
            activeRectRow.addView(pill, lp);
            rectStyleButtons.add(pill);
        }
        ui.add(wearCircularRingCard, rectGaugeBox, 6);

        // (C2) Pill Capsule Smart Band (192x490) Dedicated Stadium Perimeter Ring / Crown Arc / Twin Rail / Liquid Pillar Pills
        capsuleGaugeBox = ui.column();
        LinearLayout activeCapRow = null;
        for (int i = 0; i < capsuleStyleOrder.size(); i++) {
            int col = i % 2;
            if (col == 0) {
                activeCapRow = ui.row();
                ui.add(capsuleGaugeBox, activeCapRow, i == 0 ? 0 : 6);
            }
            WearDialConfig.BandStyle bs = capsuleStyleOrder.get(i);
            String label = WearDialStudioModel.bandStylePillLabel(
                    WearDialStudioModel.PreviewFrame.CAPSULE, bs);
            Button pill = compactPillButton(label, () -> onCapsuleBandStylePillTapped(bs));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(35), 1f);
            if (col > 0) lp.setMarginStart(ui.dp(6));
            activeCapRow.addView(pill, lp);
            capsuleStyleButtons.add(pill);
        }
        ui.add(wearCircularRingCard, capsuleGaugeBox, 6);

        // Shared Energy Data Source + Form-Factor Specific Inner Layout / Car View + 3-State Rehearsal
        circularRingDetailBox = ui.column();
        ui.add(circularRingDetailBox, ui.text("能量数据源", 11, PhoneUiKit.MUTED, false), 6);
        LinearLayout rmRow1 = ui.row();
        LinearLayout rmRow2 = ui.row();
        int rmFirstCount = ringMetricChoices.size() <= 2 ? ringMetricChoices.size() : 2;
        for (int i = 0; i < ringMetricChoices.size(); i++) {
            WearDialConfig.RingMetric rm = ringMetricChoices.get(i);
            Button pill = compactPillButton(rm.label, () -> {
                draftRingMetric = rm;
                refreshUiState();
            });
            LinearLayout targetRow = i < rmFirstCount ? rmRow1 : rmRow2;
            int col = i < rmFirstCount ? i : (i - rmFirstCount);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(34), 1f);
            if (col > 0) lp.setMarginStart(ui.dp(6));
            targetRow.addView(pill, lp);
            ringMetricButtons.add(pill);
        }
        ui.add(circularRingDetailBox, rmRow1, 4);
        if (rmRow2.getChildCount() > 0) {
            ui.add(circularRingDetailBox, rmRow2, 6);
        }

        roundLayoutSection = ui.column();
        ui.add(roundLayoutSection, ui.text("圆表内盘布局", 11, PhoneUiKit.MUTED, false), 8);
        WearDialConfig.RoundLayout[] roundLayouts = WearDialConfig.RoundLayout.values();
        LinearLayout rlRow1 = ui.row();
        LinearLayout rlRow2 = ui.row();
        for (int i = 0; i < roundLayouts.length; i++) {
            WearDialConfig.RoundLayout rl = roundLayouts[i];
            Button pill = compactPillButton(rl.label, () -> onRoundLayoutPillTapped(rl));
            LinearLayout targetRow = i < 2 ? rlRow1 : rlRow2;
            int col = i % 2;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(34), 1f);
            if (col > 0) lp.setMarginStart(ui.dp(6));
            targetRow.addView(pill, lp);
            roundLayoutButtons.add(pill);
        }
        ui.add(roundLayoutSection, rlRow1, 4);
        ui.add(roundLayoutSection, rlRow2, 6);
        ui.add(circularRingDetailBox, roundLayoutSection, 0);

        squareLayoutSection = ui.column();
        ui.add(squareLayoutSection, ui.text("方表内盘布局", 11, PhoneUiKit.MUTED, false), 8);
        WearDialConfig.SquareLayout[] squareLayouts = WearDialConfig.SquareLayout.values();
        LinearLayout sqlRow = ui.row();
        for (int i = 0; i < squareLayouts.length; i++) {
            WearDialConfig.SquareLayout sql = squareLayouts[i];
            Button pill = compactPillButton(sql.label, () -> onSquareLayoutPillTapped(sql));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(34), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            sqlRow.addView(pill, lp);
            squareLayoutButtons.add(pill);
        }
        ui.add(squareLayoutSection, sqlRow, 4);
        ui.add(circularRingDetailBox, squareLayoutSection, 0);

        WearDialConfig.BandCarView[] bandCarViews = WearDialConfig.BandCarView.values();

        rectCarViewSection = ui.column();
        ui.add(rectCarViewSection, ui.text(
                WearDialStudioModel.bandCarViewSectionTitle(WearDialStudioModel.PreviewFrame.RECT),
                11, PhoneUiKit.MUTED, false), 8);
        LinearLayout rectCvRow = ui.row();
        for (int i = 0; i < bandCarViews.length; i++) {
            WearDialConfig.BandCarView bcv = bandCarViews[i];
            Button pill = compactPillButton(bcv.label, () -> onRectBandCarViewPillTapped(bcv));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(34), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            rectCvRow.addView(pill, lp);
            rectCarViewButtons.add(pill);
        }
        ui.add(rectCarViewSection, rectCvRow, 4);
        ui.add(circularRingDetailBox, rectCarViewSection, 0);

        capsuleCarViewSection = ui.column();
        ui.add(capsuleCarViewSection, ui.text(
                WearDialStudioModel.bandCarViewSectionTitle(WearDialStudioModel.PreviewFrame.CAPSULE),
                11, PhoneUiKit.MUTED, false), 8);
        LinearLayout capCvRow = ui.row();
        for (int i = 0; i < bandCarViews.length; i++) {
            WearDialConfig.BandCarView bcv = bandCarViews[i];
            Button pill = compactPillButton(bcv.label, () -> onCapsuleBandCarViewPillTapped(bcv));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(34), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            capCvRow.addView(pill, lp);
            capsuleCarViewButtons.add(pill);
        }
        ui.add(capsuleCarViewSection, capCvRow, 4);
        ui.add(circularRingDetailBox, capsuleCarViewSection, 0);

        ui.add(circularRingDetailBox, ui.text("三态动效演练（仅预览画布）", 11, PhoneUiKit.MUTED, false), 8);
        LinearLayout simRow = ui.row();
        WearDialStudioModel.PreviewSimState[] simStates = WearDialStudioModel.PreviewSimState.values();
        for (int i = 0; i < simStates.length; i++) {
            WearDialStudioModel.PreviewSimState st = simStates[i];
            Button chip = viewportGhostChip(st.label, () -> {
                previewSimState = st;
                refreshUiState();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(29), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(5));
            simRow.addView(chip, lp);
            previewSimStateButtons.add(chip);
        }
        ui.add(circularRingDetailBox, simRow, 4);
        ui.add(wearCircularRingCard, circularRingDetailBox, 0);

        circularRingHintView = ui.text("", 11, PhoneUiKit.MUTED, false);
        ui.add(wearCircularRingCard, circularRingHintView, 6);
        ui.add(container, wearCircularRingCard, 8);

        // 2. Wearable-only Layout & Screen Space Card (WEARABLE_DIAL + VISUAL)
        wearSpaceCard = settingCard();
        ui.add(wearSpaceCard, ui.text("穿戴分页与空间释放", 13, PhoneUiKit.INK, true), 0);

        if (WearDialStudioModel.supportsPhoneSyncedTwoPageToggle(app.wearDeviceMode())) {
            LinearLayout pageSplitRow = ui.row();
            twoPageSplitButton = compactPillButton("双屏分页（车况 + 车控）", () -> {
                if (!draftBandTwoPage) {
                    draftBandTwoPage = true;
                    rebuildSlotRows();
                    refreshUiState();
                }
            });
            singlePageScrollButton = compactPillButton("单屏上下滚动", () -> {
                if (draftBandTwoPage) {
                    draftBandTwoPage = false;
                    rebuildSlotRows();
                    refreshUiState();
                }
            });
            pageSplitRow.addView(twoPageSplitButton, new LinearLayout.LayoutParams(0, ui.dp(35), 1.15f));
            LinearLayout.LayoutParams singleLp = new LinearLayout.LayoutParams(0, ui.dp(35), 0.85f);
            singleLp.setMarginStart(ui.dp(6));
            pageSplitRow.addView(singlePageScrollButton, singleLp);
            ui.add(wearSpaceCard, pageSplitRow, 6);

            wearPageLayoutHintView = ui.text("", 11, PhoneUiKit.MUTED, false);
            ui.add(wearSpaceCard, wearPageLayoutHintView, 4);
        } else {
            wearPageLayoutHintView = ui.text(
                    "安卓手表默认支持第 1 屏车况 + 第 2 屏控车上下分页（亦可在手表端设置切换单/双屏）。",
                    11, PhoneUiKit.MUTED, false);
            ui.add(wearSpaceCard, wearPageLayoutHintView, 4);
        }

        showSettingsSwitch = ui.styledSwitch("显示穿戴端设置按钮");
        ui.add(wearSpaceCard, buildInlineSwitchRow(
                "显示穿戴端设置按钮",
                "关闭后隐藏手表/手环首页设置入口，让控车界面更宽裕（未连接页仍保留兜底设置）",
                showSettingsSwitch,
                checked -> {
                    draftShowSettings = checked;
                    refreshUiState();
                }), 8);

        minimalMetaSwitch = ui.styledSwitch("极简状态提示");
        ui.add(wearSpaceCard, buildInlineSwitchRow(
                "极简状态提示",
                "隐藏「已驻车」等常规文案，仅保留在线点与未锁/充电告警",
                minimalMetaSwitch,
                checked -> {
                    draftMinimalMeta = checked;
                    refreshUiState();
                }), 8);
        ui.add(container, wearSpaceCard, 8);

        // 3. Car Image Mode Card (Shared: Phone Cockpit & Wearable Dial)
        carImageCard = settingCard();
        ui.add(carImageCard, ui.text("车辆图片", 13, PhoneUiKit.INK, true), 0);

        LinearLayout carModeRow = ui.row();
        WearDialConfig.CarMode[] carModes = {
                WearDialConfig.CarMode.AUTO,
                WearDialConfig.CarMode.CUSTOM,
                WearDialConfig.CarMode.OFF
        };
        for (int i = 0; i < carModes.length; i++) {
            WearDialConfig.CarMode mode = carModes[i];
            Button pill = compactPillButton(
                    WearDialStudioModel.carModeSegmentLabel(mode),
                    () -> onCarModePillTapped(mode));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(35), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            carModeRow.addView(pill, lp);
            carModeButtons.add(pill);
        }
        ui.add(carImageCard, carModeRow, 6);

        if (imagePickerLauncher != null) {
            customImageStrip = ui.row();
            customImageStrip.setPadding(ui.dp(8), ui.dp(6), ui.dp(8), ui.dp(6));
            ui.bindSurface(customImageStrip, PhoneUiKit.PANEL, 12);

            customImageThumbView = new ImageView(dialogs.context());
            customImageThumbView.setScaleType(ImageView.ScaleType.FIT_CENTER);
            customImageThumbView.setPadding(ui.dp(3), ui.dp(2), ui.dp(3), ui.dp(2));
            ui.themeStyles().bind(customImageThumbView, (v, palette) ->
                    v.setBackground(ui.rounded(palette == ThemeStyles.DAY ? 0xFFE3EAF6 : 0xFF101828, 8)));
            customImageStrip.addView(customImageThumbView, new LinearLayout.LayoutParams(ui.dp(50), ui.dp(30)));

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

            ui.add(carImageCard, customImageStrip, 7);
        }

        carModeHintView = ui.text("", 11, PhoneUiKit.MUTED, false);
        ui.add(carImageCard, carModeHintView, 6);
        ui.add(container, carImageCard, 8);

        // 4. Primary Hero Metric & Energy Bars Card (Shared)
        heroMetricCard = settingCard();
        ui.add(heroMetricCard, ui.text("主续航优先指标", 13, PhoneUiKit.INK, true), 0);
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
        ui.add(heroMetricCard, heroRow1, 6);
        if (heroRow2.getChildCount() > 0) {
            ui.add(heroMetricCard, heroRow2, 6);
        }
        heroMetricHintView = ui.text("", 11, PhoneUiKit.MUTED, false);
        heroMetricHintView.setVisibility(View.GONE);
        ui.add(heroMetricCard, heroMetricHintView, 6);

        energyBarsSwitch = ui.styledSwitch("显示分项能源进度条");
        ui.add(heroMetricCard, buildInlineSwitchRow(
                "分项能源进度条",
                "主续航下方展示纯电 / 燃油分项里程与进度条",
                energyBarsSwitch,
                checked -> {
                    draftShowBars = checked;
                    rebuildSlotRows();
                    refreshUiState();
                }), 8);
        ui.add(container, heroMetricCard, 8);

        // 5. Rear Quick Slots & Mistouch Safety Card (REAR_SCREEN + CONTROLS, surfaced at top)
        rearQuickSlotsCard = settingCard();
        ui.add(rearQuickSlotsCard, ui.text("背屏快捷按键与防误触", 13, PhoneUiKit.INK, true), 0);
        ui.add(rearQuickSlotsCard, ui.text("轻点上方预览画布或下方槽位可更换背屏快捷按键", 11, PhoneUiKit.MUTED, false), 4);
        LinearLayout rearSlotsRow = ui.row();
        for (int i = 0; i < XiaomiRearScreenModel.MAX_QUICK_SLOTS; i++) {
            final int slotIdx = i;
            Button slotBtn = compactPillButton((i + 1) + " · 未设", () -> promptRearSlotPicker(slotIdx));
            slotBtn.setTextSize(11f);
            slotBtn.setPadding(ui.dp(4), ui.dp(2), ui.dp(4), ui.dp(2));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, ui.dp(34), 1f);
            if (i > 0) slp.setMarginStart(ui.dp(5));
            rearSlotsRow.addView(slotBtn, slp);
            rearSlotButtons.add(slotBtn);
        }
        ui.add(rearQuickSlotsCard, rearSlotsRow, 6);
        ui.add(rearQuickSlotsCard, ui.text("防误触确认档位", 12, PhoneUiKit.MUTED, false), 8);
        LinearLayout rearConfirmRow = ui.row();
        XiaomiRearEnhancementPolicy.ConfirmMode[] confirmModes = XiaomiRearEnhancementPolicy.ConfirmMode.values();
        for (int i = 0; i < confirmModes.length; i++) {
            XiaomiRearEnhancementPolicy.ConfirmMode fm = confirmModes[i];
            Button pill = compactPillButton(fm.label, () -> {
                draftRearConfirmMode = fm;
                draftRearDoubleTap = fm != XiaomiRearEnhancementPolicy.ConfirmMode.SINGLE_TAP;
                refreshUiState();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(34), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            rearConfirmRow.addView(pill, lp);
            rearConfirmModeButtons.add(pill);
        }
        ui.add(rearQuickSlotsCard, rearConfirmRow, 6);

        rearDoubleTapSwitch = ui.styledSwitch("防误触双击确认");
        ui.add(rearQuickSlotsCard, buildInlineSwitchRow(
                "防误触二次确认总开关",
                "开启支持全部双击或仅高风险双击，关闭后单击立即直发",
                rearDoubleTapSwitch,
                checked -> {
                    draftRearDoubleTap = checked;
                    draftRearConfirmMode = checked
                            ? XiaomiRearEnhancementPolicy.ConfirmMode.ALL_DOUBLE_TAP
                            : XiaomiRearEnhancementPolicy.ConfirmMode.SINGLE_TAP;
                    refreshUiState();
                }), 8);
        rearAllowLockedSwitch = ui.styledSwitch("锁屏直接控车");
        ui.add(rearQuickSlotsCard, buildInlineSwitchRow(
                "锁屏直接控车",
                "锁屏无需翻转点亮主屏，可在背屏直接控车",
                rearAllowLockedSwitch,
                checked -> {
                    draftRearAllowLocked = checked;
                    refreshUiState();
                }), 8);

        ui.add(rearQuickSlotsCard, ui.text("背屏面部识别", 12, PhoneUiKit.INK, true), 10);
        rearFaceAuthHintView = ui.text("", 11, PhoneUiKit.MUTED, false);
        rearFaceAuthHintView.setSingleLine(true);
        rearFaceAuthHintView.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(rearQuickSlotsCard, rearFaceAuthHintView, 2);
        LinearLayout rearFaceSceneRow = ui.row();
        XiaomiRearEnhancementPolicy.RearFaceAuthScene[] faceScenes =
                XiaomiRearEnhancementPolicy.RearFaceAuthScene.values();
        for (int i = 0; i < faceScenes.length; i++) {
            XiaomiRearEnhancementPolicy.RearFaceAuthScene scene = faceScenes[i];
            Button pill = compactPillButton(scene.label, () -> {
                draftRearFaceAuthScene = scene;
                if (scene == XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY
                        && !draftRearAllowLocked) {
                    toast.accept("仅锁屏验证需同时开启上方「锁屏直接控车」后生效");
                }
                refreshUiState();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(34), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            rearFaceSceneRow.addView(pill, lp);
            rearFaceSceneButtons.add(pill);
        }
        ui.add(rearQuickSlotsCard, rearFaceSceneRow, 5);

        rearLockAuthBox = ui.column();
        ui.add(rearLockAuthBox, ui.text("需面部验证的动作范围", 11, PhoneUiKit.MUTED, false), 6);
        LinearLayout rearLockAuthRow = ui.row();
        XiaomiRearEnhancementPolicy.RearLockAuthMode[] lockAuthModes =
                XiaomiRearEnhancementPolicy.RearLockAuthMode.activeActionScopes();
        for (int i = 0; i < lockAuthModes.length; i++) {
            XiaomiRearEnhancementPolicy.RearLockAuthMode lam = lockAuthModes[i];
            Button pill = compactPillButton(lam.label, () -> {
                draftRearLockAuthMode = lam;
                toast.accept(lam.subtitle);
                refreshUiState();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(33), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            rearLockAuthRow.addView(pill, lp);
            rearLockAuthButtons.add(pill);
        }
        ui.add(rearLockAuthBox, rearLockAuthRow, 4);
        Button rearTestFaceBtn = compactPillButton("测试背屏面部识别", () -> {
            XiaomiRearCardController ctrl = app.xiaomiRearCard();
            if (ctrl != null) {
                ctrl.startFaceAuthSelfTest(toast);
            }
        });
        rearTestFaceBtn.setMinHeight(ui.dp(33));
        rearTestFaceBtn.setMinimumHeight(ui.dp(33));
        ui.add(rearLockAuthBox, rearTestFaceBtn, 6);
        ui.add(rearQuickSlotsCard, rearLockAuthBox, 2);
        ui.add(container, rearQuickSlotsCard, 0);

        // 6. Control Slots Reorder & Screen 1 / Screen 2 Grouping Card (PHONE & WEARABLE + CONTROLS, surfaced at top)
        controlSlotsCard = settingCard();
        LinearLayout slotsHeader = ui.row();
        slotsHeader.addView(ui.text("车控按键排序与显隐 · " + app.brand.name, 13, PhoneUiKit.INK, true),
                new LinearLayout.LayoutParams(0, -2, 1f));
        slotsSummaryView = ui.text("", 11, PhoneUiKit.MINT, false);
        slotsHeader.addView(slotsSummaryView);
        ui.add(controlSlotsCard, slotsHeader, 0);

        if (app.brand.readOnly()) {
            TextView note = ui.text("当前品牌为只读车况模式，不包含可点击车控按键。", 12, PhoneUiKit.MUTED, false);
            ui.add(controlSlotsCard, note, 6);
        } else if (draftOrder.isEmpty()) {
            TextView note = ui.text("尚未读取到小组件按钮映射，在首页绑定并刷新" + app.brand.name + "小组件后即可在此排序与改名。",
                    12, PhoneUiKit.MUTED, false);
            ui.add(controlSlotsCard, note, 6);
        } else {
            slotsHintView = ui.text("", 11, PhoneUiKit.MUTED, false);
            ui.add(controlSlotsCard, slotsHintView, 4);
            slotRowsView = new ReorderableRows(dialogs.context(), bodyScroll, this::moveSlotRow);
            ui.add(controlSlotsCard, slotRowsView, 8);
            rebuildSlotRows();
        }
        ui.add(container, controlSlotsCard, 0);

        // 7. Vehicle Title & Inline Live Editor Card (Shared across all 3 scopes under CONTROLS)
        titleCard = settingCard();
        showTitleSwitch = ui.styledSwitch("显示顶部车辆名称");
        ui.add(titleCard, buildInlineSwitchRow(
                "显示顶部车辆名称",
                "关闭后隐藏座舱、表盘与背屏卡片顶部的车辆标题",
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
        ui.add(container, titleCard, 8);

        // 7B. Compact single-row cross-scope shortcut under [手机座舱 / 穿戴表盘 -> 按键与车名] for Xiaomi 17/18 Pro
        rearScopeShortcutCard = settingCard();
        LinearLayout rearJumpRow = ui.row();
        rearJumpRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout rearJumpLabels = ui.column();
        ui.add(rearJumpLabels, ui.text("妙享 / 百变背屏开关与快捷按键", 13, PhoneUiKit.INK, true), 0);
        rearScopeShortcutSubtitleView = ui.text(
                WearDialStudioModel.formatRearScopeShortcutSubtitle(draftRearEnabled),
                11,
                PhoneUiKit.MUTED,
                false);
        rearScopeShortcutSubtitleView.setSingleLine(true);
        rearScopeShortcutSubtitleView.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(rearJumpLabels, rearScopeShortcutSubtitleView, 2);
        rearJumpRow.addView(rearJumpLabels, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView rearJumpPill = ui.actionCapsule("去设置 ›", this::jumpToRearScreenScopeFromShortcut);
        LinearLayout.LayoutParams rearJumpPillLp = new LinearLayout.LayoutParams(-2, -2);
        rearJumpPillLp.setMarginStart(ui.dp(8));
        rearJumpRow.addView(rearJumpPill, rearJumpPillLp);
        ui.add(rearScopeShortcutCard, rearJumpRow, 0);
        rearScopeShortcutCard.setClickable(true);
        rearScopeShortcutCard.setFocusable(true);
        rearScopeShortcutCard.setOnClickListener(v -> jumpToRearScreenScopeFromShortcut());
        ui.add(container, rearScopeShortcutCard, 8);

        TextView showcaseLink = ui.text(SocialFollowHub.DIAL_SHOWCASE_LINK_TEXT, 12, PhoneUiKit.MINT, false);
        showcaseLink.setGravity(Gravity.CENTER_HORIZONTAL);
        showcaseLink.setPadding(ui.dp(8), ui.dp(6), ui.dp(8), ui.dp(6));
        showcaseLink.setOnClickListener(v ->
                SocialFollowHub.show(activity, dialogs, SocialFollowHub.Channel.XIAOHONGSHU));
        ui.add(container, showcaseLink, 6);
    }

    private void jumpToHotspotTarget(WearDialStudioModel.HotspotTarget target) {
        if (target == null || bodyScroll == null) return;
        WearDialStudioModel.StudioTab wantedTab = WearDialStudioModel.resolveSubTabForHotspot(target);
        if (activeSubTab != wantedTab) {
            activeSubTab = wantedTab;
            refreshUiState();
        }
        if (target == WearDialStudioModel.HotspotTarget.REAR_SLOT_0) {
            previewView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            promptRearSlotPicker(0);
            return;
        }
        if (target == WearDialStudioModel.HotspotTarget.REAR_SLOT_1) {
            previewView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            promptRearSlotPicker(1);
            return;
        }
        if (target == WearDialStudioModel.HotspotTarget.REAR_SLOT_2) {
            previewView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            promptRearSlotPicker(2);
            return;
        }
        if (target == WearDialStudioModel.HotspotTarget.REAR_SLOT_3) {
            previewView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            promptRearSlotPicker(3);
            return;
        }
        LinearLayout targetCard = switch (target) {
            case VEHICLE_NAME -> titleCard;
            case HERO_METRIC -> heroMetricCard;
            case CAR_IMAGE -> carImageCard;
            case OUTER_RING -> wearCircularRingCard;
            case CONTROL_SLOTS -> controlSlotsCard;
            case WEAR_SETTINGS -> wearSpaceCard;
            case REAR_LENS_RINGS -> rearScreenCard;
            case REAR_SLOT_0, REAR_SLOT_1, REAR_SLOT_2, REAR_SLOT_3 -> rearQuickSlotsCard;
        };
        if (targetCard == null || targetCard.getVisibility() != View.VISIBLE) return;

        previewView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        bodyScroll.post(() -> {
            int y = computeScrollOffsetToChild(targetCard);
            bodyScroll.smoothScrollTo(0, Math.max(0, y - ui.dp(6)));
            pulseCardHighlight(targetCard);
            if (target == WearDialStudioModel.HotspotTarget.VEHICLE_NAME && vehicleNameInput != null) {
                if (!draftShowTitle) {
                    draftShowTitle = true;
                    refreshUiState();
                }
                vehicleNameInput.requestFocus();
                vehicleNameInput.setSelection(vehicleNameInput.getText().length());
                InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(vehicleNameInput, InputMethodManager.SHOW_IMPLICIT);
                }
            }
        });
    }

    private int computeScrollOffsetToChild(View child) {
        int top = 0;
        View cursor = child;
        while (cursor != null && cursor != bodyScroll && cursor.getParent() instanceof View parentView) {
            top += cursor.getTop();
            cursor = parentView;
        }
        return top;
    }

    private void pulseCardHighlight(LinearLayout card) {
        if (card == null) return;
        if (highlightAnimator != null) {
            highlightAnimator.cancel();
            highlightAnimator = null;
        }
        boolean day = dialogs.isDay();
        int baseFill = day ? 0xFFF0F4FB : 0xFF222E47;
        int accentRgb = (day ? MiuixUiPrimitives.HYPER_BLUE_DAY : MiuixUiPrimitives.HYPER_BLUE_NIGHT_GLASS) & 0x00FFFFFF;
        ValueAnimator animator = ValueAnimator.ofFloat(1f, 0f);
        animator.setDuration(950L);
        animator.addUpdateListener(anim -> {
            float t = (Float) anim.getAnimatedValue();
            int strokeAlpha = Math.round(t * (day ? 205f : 230f));
            if (t <= 0.02f) {
                ui.bindSurface(card, PhoneUiKit.CONTROL, 14);
            } else {
                int strokeColor = (strokeAlpha << 24) | accentRgb;
                GradientDrawable highlight = ui.rounded(baseFill, 14);
                highlight.setStroke(Math.max(2, ui.dp(2)), strokeColor);
                card.setBackground(highlight);
            }
        });
        highlightAnimator = animator;
        animator.start();
    }

    private void onRingStylePillTapped(WearDialConfig.RingStyle chosen) {
        if (chosen == null) return;
        boolean wasDisabled = !draftRingStyle.isEnabled();
        draftRingStyle = chosen;
        if (!chosen.isEnabled()) {
            draftRingMetric = WearDialConfig.RingMetric.AUTO;
            draftRoundLayout = WearDialConfig.RoundLayout.CLASSIC_STACK;
            previewSimState = WearDialStudioModel.PreviewSimState.LIVE;
        } else {
            wearableBezel = WearDialStudioModel.PreviewFrame.ROUND;
            syncDraftBezelAfterIndirectChange();
            if (WearDialStudioModel.supportsPhoneSyncedTwoPageToggle(app.wearDeviceMode())) {
                draftBandTwoPage = true;
            }
            if (wasDisabled) {
                draftShowBars = false;
            }
            if (chosen == WearDialConfig.RingStyle.ARC_270
                    && draftRoundLayout == WearDialConfig.RoundLayout.CLASSIC_STACK) {
                draftRoundLayout = WearDialConfig.RoundLayout.COCKPIT_CARD;
            } else if (chosen == WearDialConfig.RingStyle.DUAL_SPLIT) {
                if (draftRoundLayout == WearDialConfig.RoundLayout.CLASSIC_STACK) {
                    draftRoundLayout = WearDialConfig.RoundLayout.CHRONO_NUMERAL;
                }
                if (!app.brand.isTwoWheel() && draftRingMetric == WearDialConfig.RingMetric.AUTO) {
                    draftRingMetric = WearDialConfig.RingMetric.DUAL_ENERGY;
                }
            } else if (chosen == WearDialConfig.RingStyle.TICKS_360
                    && draftRoundLayout == WearDialConfig.RoundLayout.CLASSIC_STACK
                    && draftCarMode.disablesCarImage()) {
                draftRoundLayout = WearDialConfig.RoundLayout.ORBITAL_DOCK;
            }
        }
        rebuildSlotRows();
        refreshUiState();
    }

    private void rebuildFormFactorPresetButtons() {
        if (formFactorPresetRow == null) return;
        List<WearDialConfig.Preset> wanted = WearDialStudioModel.formFactorPresetsForBezel(wearableBezel);
        if (wanted.equals(activeFormFactorPresets) && circularPresetButtons.size() == wanted.size()) {
            return;
        }
        activeFormFactorPresets.clear();
        activeFormFactorPresets.addAll(wanted);
        circularPresetButtons.clear();
        formFactorPresetRow.removeAllViews();
        int perRow = wanted.size() >= 4 ? 2 : Math.max(1, wanted.size());
        LinearLayout currentRow = null;
        for (int i = 0; i < wanted.size(); i++) {
            int col = i % perRow;
            if (col == 0) {
                currentRow = ui.row();
                ui.add(formFactorPresetRow, currentRow, i == 0 ? 0 : 6);
            }
            WearDialConfig.Preset preset = wanted.get(i);
            Button btn = compactPillButton(preset.title, () -> applyPreset(preset));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(35), 1f);
            if (col > 0) lp.setMarginStart(ui.dp(6));
            currentRow.addView(btn, lp);
            circularPresetButtons.add(btn);
        }
    }

    private void onRoundLayoutPillTapped(WearDialConfig.RoundLayout chosen) {
        if (chosen == null) return;
        draftRoundLayout = chosen;
        wearableBezel = WearDialStudioModel.PreviewFrame.ROUND;
        syncDraftBezelAfterIndirectChange();
        if (chosen == WearDialConfig.RoundLayout.ORBITAL_DOCK) {
            draftCarMode = WearDialConfig.CarMode.OFF;
        }
        rebuildFormFactorPresetButtons();
        rebuildSlotRows();
        refreshUiState();
    }

    private void onSquareStylePillTapped(WearDialConfig.SquareStyle chosen) {
        if (chosen == null) return;
        boolean wasDisabled = !draftSquareStyle.isEnabled();
        draftSquareStyle = chosen;
        wearableBezel = WearDialStudioModel.PreviewFrame.SQUARE;
        syncDraftBezelAfterIndirectChange();
        if (!chosen.isEnabled()) {
            if (!draftRingStyle.isEnabled() && !draftRectStyle.isEnabled() && !draftCapsuleStyle.isEnabled()) {
                previewSimState = WearDialStudioModel.PreviewSimState.LIVE;
            }
        } else {
            if (WearDialStudioModel.supportsPhoneSyncedTwoPageToggle(app.wearDeviceMode())) {
                draftBandTwoPage = true;
            }
            if (wasDisabled) {
                draftShowBars = false;
            }
            if (chosen == WearDialConfig.SquareStyle.SQUIRCLE_HALO
                    && draftSquareLayout == WearDialConfig.SquareLayout.CLASSIC) {
                draftSquareLayout = WearDialConfig.SquareLayout.BENTO_2X2;
            } else if (chosen == WearDialConfig.SquareStyle.DUAL_RAIL) {
                if (draftSquareLayout == WearDialConfig.SquareLayout.CLASSIC) {
                    draftSquareLayout = WearDialConfig.SquareLayout.HUD_DOCK;
                }
                if (!app.brand.isTwoWheel() && draftRingMetric == WearDialConfig.RingMetric.AUTO) {
                    draftRingMetric = WearDialConfig.RingMetric.DUAL_ENERGY;
                }
            }
        }
        rebuildFormFactorPresetButtons();
        rebuildSlotRows();
        refreshUiState();
    }

    private void onSquareLayoutPillTapped(WearDialConfig.SquareLayout chosen) {
        if (chosen == null) return;
        draftSquareLayout = chosen;
        wearableBezel = WearDialStudioModel.PreviewFrame.SQUARE;
        syncDraftBezelAfterIndirectChange();
        rebuildFormFactorPresetButtons();
        rebuildSlotRows();
        refreshUiState();
    }

    private void onRectBandStylePillTapped(WearDialConfig.BandStyle chosen) {
        if (chosen == null) return;
        boolean wasDisabled = !draftRectStyle.isEnabled();
        draftRectStyle = chosen;
        wearableBezel = WearDialStudioModel.PreviewFrame.RECT;
        syncDraftBezelAfterIndirectChange();
        if (!chosen.isEnabled()) {
            if (!draftRingStyle.isEnabled() && !draftSquareStyle.isEnabled() && !draftCapsuleStyle.isEnabled()) {
                previewSimState = WearDialStudioModel.PreviewSimState.LIVE;
            }
        } else {
            if (WearDialStudioModel.supportsPhoneSyncedTwoPageToggle(app.wearDeviceMode())) {
                draftBandTwoPage = true;
            }
            if (wasDisabled) {
                draftShowBars = false;
            }
        }
        rebuildFormFactorPresetButtons();
        rebuildSlotRows();
        refreshUiState();
    }

    private void onCapsuleBandStylePillTapped(WearDialConfig.BandStyle chosen) {
        if (chosen == null) return;
        boolean wasDisabled = !draftCapsuleStyle.isEnabled();
        draftCapsuleStyle = chosen;
        wearableBezel = WearDialStudioModel.PreviewFrame.CAPSULE;
        syncDraftBezelAfterIndirectChange();
        if (!chosen.isEnabled()) {
            if (!draftRingStyle.isEnabled() && !draftSquareStyle.isEnabled() && !draftRectStyle.isEnabled()) {
                previewSimState = WearDialStudioModel.PreviewSimState.LIVE;
            }
        } else {
            if (WearDialStudioModel.supportsPhoneSyncedTwoPageToggle(app.wearDeviceMode())) {
                draftBandTwoPage = true;
            }
            if (wasDisabled) {
                draftShowBars = false;
            }
            if ((chosen == WearDialConfig.BandStyle.CROWN_ARC
                    || chosen == WearDialConfig.BandStyle.PERIMETER_RING)
                    && draftCapsuleCarView == WearDialConfig.BandCarView.STANDARD
                    && !draftCarMode.disablesCarImage()) {
                draftCapsuleCarView = WearDialConfig.BandCarView.HEADLIGHT_CROP;
            }
        }
        rebuildFormFactorPresetButtons();
        rebuildSlotRows();
        refreshUiState();
    }

    private void onRectBandCarViewPillTapped(WearDialConfig.BandCarView chosen) {
        if (chosen == null) return;
        draftRectCarView = chosen;
        wearableBezel = WearDialStudioModel.PreviewFrame.RECT;
        syncDraftBezelAfterIndirectChange();
        if (chosen != WearDialConfig.BandCarView.STANDARD && draftCarMode.disablesCarImage()) {
            draftCarMode = hasActiveCustomImage() ? WearDialConfig.CarMode.CUSTOM : WearDialConfig.CarMode.AUTO;
        }
        rebuildFormFactorPresetButtons();
        rebuildSlotRows();
        refreshUiState();
    }

    private void onCapsuleBandCarViewPillTapped(WearDialConfig.BandCarView chosen) {
        if (chosen == null) return;
        draftCapsuleCarView = chosen;
        wearableBezel = WearDialStudioModel.PreviewFrame.CAPSULE;
        syncDraftBezelAfterIndirectChange();
        if (chosen != WearDialConfig.BandCarView.STANDARD && draftCarMode.disablesCarImage()) {
            draftCarMode = hasActiveCustomImage() ? WearDialConfig.CarMode.CUSTOM : WearDialConfig.CarMode.AUTO;
        }
        rebuildFormFactorPresetButtons();
        rebuildSlotRows();
        refreshUiState();
    }

    private void onCarModePillTapped(WearDialConfig.CarMode chosen) {
        if (chosen == WearDialConfig.CarMode.CUSTOM && !hasActiveCustomImage()) {
            requestAlbumCarImage();
            rebuildSlotRows();
            return;
        }
        draftCarMode = chosen;
        if (!chosen.disablesCarImage() && draftRoundLayout == WearDialConfig.RoundLayout.ORBITAL_DOCK) {
            draftRoundLayout = WearDialConfig.RoundLayout.COCKPIT_CARD;
        }
        rebuildSlotRows();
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
        draftRingStyle = WearDialConfig.RingStyle.NONE;
        draftRingMetric = WearDialConfig.RingMetric.AUTO;
        draftRoundLayout = WearDialConfig.RoundLayout.CLASSIC_STACK;
        draftSquareStyle = WearDialConfig.SquareStyle.NONE;
        draftSquareLayout = WearDialConfig.SquareLayout.CLASSIC;
        draftRectStyle = WearDialConfig.BandStyle.NONE;
        draftRectCarView = WearDialConfig.BandCarView.STANDARD;
        draftCapsuleStyle = WearDialConfig.BandStyle.NONE;
        draftCapsuleCarView = WearDialConfig.BandCarView.STANDARD;
        previewSimState = WearDialStudioModel.PreviewSimState.LIVE;
        draftBezelOverride = null;
        wearableBezel = initialAutoBezel;
        draftBandTwoPage = initialBandTwoPage;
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
        if (rearScreenSupported) {
            draftRearCarrierMode = XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD;
            draftRearWakePresentation = XiaomiRearEnhancementPolicy.WakePresentation.EXPANDED;
            previewRearSwipeCollapsed = false;
            draftRearConfirmMode = XiaomiRearEnhancementPolicy.ConfirmMode.ALL_DOUBLE_TAP;
            draftRearFaceAuthScene = XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY;
            draftRearLockAuthMode = XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE;
            draftRearDoubleTap = true;
            draftRearAllowLocked = false;
            draftRearShowButtonBg = true;
            draftRearShowButtonLabels = false;
            draftRearQuietShade = false;
            draftRearAutoCollapse = false;
            draftRearBgStyle = XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW;
            draftRearLensRingMode = XiaomiRearScreenModel.LensRingMode.AUTO;
            draftRearLensRingScale = XiaomiRearScreenModel.LensRingScale.STANDARD;
            draftRearLensRingOffset = XiaomiRearScreenModel.LensRingOffset.CENTER;
            draftRearSlots.clear();
            draftRearEnvMode = XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEATHER;
            draftRearShowLunar = false;
        }
        rebuildFormFactorPresetButtons();
        rebuildSlotRows();
        refreshUiState();
        toast.accept("已重置为默认预览，点「保存」生效");
    }

    private void commitChanges() {
        boolean pushedConfig = false;
        String normalizedName = GarageApp.normalizeVehicleName(draftVehicleName);
        if (!normalizedName.equals(app.vehicleName())) {
            app.setVehicleName(normalizedName);
            pushedConfig = true;
        }
        if (WearDialStudioModel.supportsPhoneSyncedTwoPageToggle(app.wearDeviceMode())
                && app.bandDisplay() != null
                && draftBandTwoPage != app.bandDisplay().twoPage()) {
            app.selectBandDisplay(draftBandTwoPage);
            pushedConfig = true;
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
        XiaomiRearCardController rearCtrl = app.xiaomiRearCard();
        if (rearScreenSupported && rearCtrl != null) {
            rearCtrl.saveEnvironmentSettings(draftRearEnvMode, draftRearShowLunar);
            if (draftRearEnabled && draftRearCarrierMode.usesDirectRearOverlay()) {
                if (XiaomiRearOverlayController.isShizukuReadyForRearHost()) {
                    XiaomiRearOverlayController.tryAutoGrantOwnOverlayOpsViaShizuku(activity);
                } else if (app.actions != null && app.actions.jump != null) {
                    app.actions.jump.request(activity, toast, false);
                }
            }
            rearCtrl.applyStudioBatchSettings(
                    draftRearEnabled,
                    draftRearPreviewPage,
                    draftRearCarrierMode,
                    draftRearWakePresentation,
                    draftRearConfirmMode,
                    draftRearFaceAuthScene,
                    draftRearLockAuthMode,
                    draftRearAllowLocked,
                    draftRearBgStyle,
                    draftRearShowButtonBg,
                    draftRearShowButtonLabels,
                    draftRearQuietShade,
                    draftRearAutoCollapse,
                    draftRearLensRingMode,
                    draftRearLensRingScale,
                    draftRearLensRingOffset,
                    draftRearSlots);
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
                draftShowSettings,
                draftRingStyle,
                WearDialStudioModel.sanitizeRingMetric(draftRingMetric, app.brand.vehicleType()),
                draftRoundLayout,
                draftSquareStyle,
                draftSquareLayout,
                draftRectStyle,
                draftRectCarView,
                draftCapsuleStyle,
                draftCapsuleCarView);
        WearDeviceClassifier.ScreenFormFactor nextBezelOverride = draftBezelOverride == null
                ? WearDeviceClassifier.ScreenFormFactor.UNKNOWN
                : WearDeviceClassifier.ScreenFormFactor.fromWireToken(draftBezelOverride.wireToken());
        boolean bezelOverrideChanged = app.saveWearDialBezelOverride(nextBezelOverride);
        if (app.saveWearDialConfig(draftScale, nextProfile, customImageMutated || bezelOverrideChanged)) {
            pushedConfig = true;
        }
        if (!pushedConfig) {
            app.pushWearableConfigNow();
        }
        onChanged.run();
        toast.accept(WearDialStudioModel.buildSaveReceipt(
                app.connectedWearDevices(), hasReadyWearSyncSession(), currentWearLinkStatus()));
    }

    private boolean hasReadyWearSyncSession() {
        return app.hasActiveWearSession();
    }

    private boolean wearableSupportsCarImage() {
        return WearDialStudioModel.supportsWearableCarImage(
                app.wearDeviceMode(), app.connectedWearDevices());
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
                rebuildSlotRows();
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
        rebuildSlotRows();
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
        if (previewView != null) {
            previewView.recycleCachedBitmaps();
        }
    }

    private void applyPreset(WearDialConfig.Preset preset) {
        if (preset == null) return;
        WearDialConfig.Snapshot current = new WearDialConfig.Snapshot(
                draftScale,
                1L,
                new WearDialConfig.BrandProfile(
                        draftCarMode, draftHeroMetric, draftShowBars, draftShowTitle, draftMinimalMeta,
                        List.of(), draftHidden, draftLabels, draftShowSettings,
                        draftRingStyle, draftRingMetric, draftRoundLayout,
                        draftSquareStyle, draftSquareLayout,
                        draftRectStyle, draftRectCarView, draftCapsuleStyle, draftCapsuleCarView));
        WearDialConfig.Snapshot updated = WearDialStudioModel.applyPresetPreservingCustomCar(
                current, preset, hasActiveCustomImage());
        draftScale = updated.textScale();
        draftCarMode = updated.brandProfile().carMode();
        draftHeroMetric = updated.brandProfile().heroMetric();
        draftShowBars = updated.brandProfile().showEnergyBars();
        draftShowTitle = updated.brandProfile().showTitle();
        draftMinimalMeta = updated.brandProfile().minimalMeta();
        draftRingStyle = updated.brandProfile().ringStyle();
        draftRingMetric = WearDialStudioModel.sanitizeRingMetric(
                updated.brandProfile().ringMetric(), app.brand.vehicleType());
        draftRoundLayout = updated.brandProfile().roundLayout();
        draftSquareStyle = updated.brandProfile().squareStyle();
        draftSquareLayout = updated.brandProfile().squareLayout();
        draftRectStyle = updated.brandProfile().rectStyle();
        draftRectCarView = updated.brandProfile().rectCarView();
        draftCapsuleStyle = updated.brandProfile().capsuleStyle();
        draftCapsuleCarView = updated.brandProfile().capsuleCarView();
        wearableBezel = WearDialStudioModel.targetBezelForPreset(preset, wearableBezel);
        syncDraftBezelAfterIndirectChange();
        if (WearDialStudioModel.presetRequiresTwoPageLayout(preset)
                && WearDialStudioModel.supportsPhoneSyncedTwoPageToggle(app.wearDeviceMode())) {
            draftBandTwoPage = true;
        }
        rebuildFormFactorPresetButtons();
        rebuildSlotRows();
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

        boolean twoPage = WearDialStudioModel.effectiveWearTwoPageLayout(
                app.wearDeviceMode(), wearableBezel, draftBandTwoPage);
        Bitmap carBmp = resolvePreviewCarBitmap();
        boolean showCar = !draftCarMode.disablesCarImage()
                && carBmp != null && !carBmp.isRecycled() && carBmp.getWidth() > 0;
        boolean wearShowCar = showCar && wearableSupportsCarImage();
        int quickCap = WearDialStudioModel.firstScreenQuickSlotCapacity(
                wearableBezel, twoPage, wearShowCar, draftShowBars, draftRingStyle, draftRoundLayout, draftSquareLayout);

        if (slotsHintView != null) {
            slotsHintView.setText(WearDialStudioModel.formatSlotsHint(activeScope, twoPage, quickCap));
        }

        int visibleRank = 0;
        for (int index = 0; index < draftOrder.size(); index++) {
            CarAction action = draftOrder.get(index);
            boolean enabled = !draftHidden.contains(action.id);
            boolean unverifiedLynk = WearDialStudioModel.isUnverifiedLynkAction(action, liveControls);
            if (enabled) visibleRank++;
            boolean overLimit = enabled && visibleRank > WearDialConfig.MAX_HOME_SLOTS;
            WearDialStudioModel.SlotScreenGroup group = WearDialStudioModel.classifySlotScreenGroup(
                    enabled, enabled ? visibleRank : 0, quickCap);

            LinearLayout row = ui.row();
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(ui.dp(46));
            row.setPaddingRelative(ui.dp(8), ui.dp(3), ui.dp(4), ui.dp(3));
            ui.bindSurface(row, PhoneUiKit.PANEL, 12);

            CheckBox check = new CheckBox(dialogs.context());
            check.setChecked(enabled);
            String title = WearDialStudioModel.formatSlotRowTitle(
                    app.brand, action, liveControls, draftLabels, false);
            check.setText(title);
            check.setTextSize(13f);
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

            // Screen 1 / Screen 2 / Cockpit-only visual badge pill (keeps each child in ReorderableRows 1:1 with draftOrder!)
            TextView screenTag = new TextView(dialogs.context());
            screenTag.setText(group.rowBadge);
            screenTag.setTextSize(10.5f);
            screenTag.setSingleLine(true);
            screenTag.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            screenTag.setPadding(ui.dp(6), ui.dp(2), ui.dp(6), ui.dp(2));
            styleSlotScreenTag(screenTag, group, overLimit);
            LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(-2, -2);
            tagLp.setMarginStart(ui.dp(4));
            row.addView(screenTag, tagLp);

            String custom = draftLabels.getOrDefault(action.id, "");
            String renameText = unverifiedLynk ? "待标记" : (custom.isEmpty() ? "改名" : "已改名");
            Button renameBtn = miniActionButton(renameText, () -> promptEditSlotLabel(action));
            renameBtn.setActivated(!unverifiedLynk && !custom.isEmpty());
            if (unverifiedLynk) {
                renameBtn.setAlpha(0.6f);
            }
            LinearLayout.LayoutParams renameLp = new LinearLayout.LayoutParams(-2, ui.dp(30));
            renameLp.setMarginStart(ui.dp(4));
            row.addView(renameBtn, renameLp);

            String baseLabel = WearDialStudioModel.resolveBaseActionLabel(app.brand, action, liveControls);
            ImageButton handle = ui.addHeaderIcon(row, R.drawable.ic_drag_handle,
                    "调整" + baseLabel + "顺序", () -> chooseSlotPosition(action));
            ui.themeStyles().bind(handle, (view, palette) -> view.setBackground(null));
            handle.setFocusable(true);
            slotRowsView.bindHandle(row, handle);

            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
            // Visual boundary spacing when crossing from Screen 1 -> Screen 2 or Screen 2 -> Cockpit-only
            if (index > 0) {
                boolean crossedBoundary = enabled && (visibleRank == quickCap + 1 && quickCap > 0
                        || visibleRank == WearDialConfig.MAX_HOME_SLOTS + 1);
                rowLp.topMargin = ui.dp(crossedBoundary ? 11 : 6);
            }
            slotRowsView.addView(row, rowLp);
        }
    }

    private void styleSlotScreenTag(
            TextView tag,
            WearDialStudioModel.SlotScreenGroup group,
            boolean overLimit) {
        ui.themeStyles().bind(tag, (view, palette) -> {
            boolean day = palette == ThemeStyles.DAY;
            int bg;
            int fg;
            switch (group) {
                case WEAR_SCREEN_1_QUICK -> {
                    bg = day ? 0x20188A68 : 0x3322B07D;
                    fg = day ? 0xFF0F7B58 : 0xFF6FE7B8;
                }
                case WEAR_SCREEN_2_CONTROLS -> {
                    bg = day ? 0x1F256FF0 : 0x334D94FF;
                    fg = day ? MiuixUiPrimitives.HYPER_BLUE_DAY : 0xFF8AB8FF;
                }
                case PHONE_COCKPIT_ONLY -> {
                    bg = day ? 0x22E67700 : 0x33F08C00;
                    fg = day ? 0xFF9C4A00 : 0xFFFFCC80;
                }
                default -> {
                    bg = day ? 0x1411141C : 0x22FFFFFF;
                    fg = PhoneUiKit.foreground(PhoneUiKit.MUTED, palette);
                }
            }
            view.setBackground(ui.rounded(bg, 7));
            ((TextView) view).setTextColor(fg);
        });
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
        boolean rearAtDefault = !rearScreenSupported
                || (draftRearCarrierMode == XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD
                && draftRearWakePresentation == XiaomiRearEnhancementPolicy.WakePresentation.EXPANDED
                && draftRearConfirmMode == XiaomiRearEnhancementPolicy.ConfirmMode.ALL_DOUBLE_TAP
                && draftRearFaceAuthScene == XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY
                && draftRearLockAuthMode == XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE
                && draftRearDoubleTap
                && !draftRearAllowLocked
                && draftRearShowButtonBg
                && !draftRearShowButtonLabels
                && !draftRearQuietShade
                && !draftRearAutoCollapse
                && draftRearBgStyle == XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW
                && draftRearLensRingMode == XiaomiRearScreenModel.LensRingMode.AUTO
                && draftRearLensRingScale == XiaomiRearScreenModel.LensRingScale.STANDARD
                && draftRearLensRingOffset == XiaomiRearScreenModel.LensRingOffset.CENTER
                && draftRearEnvMode == XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEATHER
                && !draftRearShowLunar
                && draftRearSlots.isEmpty());
        boolean atDefault = WearDialStudioModel.isDraftAtDefault(
                draftScale,
                draftCarMode,
                draftHeroMetric,
                draftShowBars,
                draftShowTitle,
                draftMinimalMeta,
                draftShowSettings,
                draftRingStyle,
                draftRingMetric,
                draftRoundLayout,
                draftSquareStyle,
                draftSquareLayout,
                draftRectStyle,
                draftRectCarView,
                draftCapsuleStyle,
                draftCapsuleCarView,
                draftOrder,
                defaultOrder,
                draftHidden,
                draftLabels) && draftBezelOverride == null && draftBandTwoPage == initialBandTwoPage && rearAtDefault;
        neutralResetButton.setEnabled(!atDefault);
        neutralResetButton.setAlpha(atDefault ? 0.42f : 1.0f);
    }

    private void refreshUiState() {
        syncingControls = true;
        try {
            activeScope = WearDialStudioModel.sanitizeScope(activeScope, rearScreenSupported);
            if (activeSubTab == null) {
                activeSubTab = WearDialStudioModel.StudioTab.VISUAL;
            }
            boolean isPhoneScope = activeScope == WearDialStudioModel.StudioScope.PHONE_COCKPIT;
            boolean isRearScope = rearScreenSupported
                    && activeScope == WearDialStudioModel.StudioScope.REAR_SCREEN;
            boolean isWearScope = activeScope == WearDialStudioModel.StudioScope.WEARABLE_DIAL;
            boolean showRearTab = rearScreenSupported;
            if (studioAlertDialog != null) {
                ThemeDialogs.updateDialogTitle(
                        studioAlertDialog,
                        WearDialStudioModel.dialogTitleFor(activeScope, rearScreenSupported));
            }
            if (phoneScopeButton != null && wearScopeButton != null) {
                phoneScopeButton.setActivated(isPhoneScope);
                wearScopeButton.setActivated(isWearScope);
                if (rearScopeButton != null) {
                    rearScopeButton.setVisibility(showRearTab ? View.VISIBLE : View.GONE);
                    rearScopeButton.setActivated(isRearScope);
                }
            }
            if (visualSubTabButton != null && controlsSubTabButton != null) {
                visualSubTabButton.setActivated(activeSubTab == WearDialStudioModel.StudioTab.VISUAL);
                controlsSubTabButton.setActivated(activeSubTab == WearDialStudioModel.StudioTab.CONTROLS);
            }

            XiaomiRearDisplayHelper.EnvironmentHealth rearEnv =
                    (rearScreenSupported && app.xiaomiRearCard() != null)
                            ? app.xiaomiRearCard().displayHelper().inspectEnvironment()
                            : null;

            int enabledSlotsForBadge = enabledSlotCount();
            if (onlineSyncBadgeView != null) {
                if (isRearScope) {
                    boolean hasHwRear = rearEnv != null && rearEnv.hasHardwareRearDisplay();
                    int rearId = rearEnv == null ? -1 : rearEnv.rearDisplayId();
                    onlineSyncBadgeView.setText(WearDialStudioModel.formatRearPreviewBadge(
                            hasHwRear, rearId, draftRearEnabled));
                    boolean rearBadgeMint = draftRearEnabled;
                    ui.themeStyles().bind(onlineSyncBadgeView, (v, palette) ->
                            ((TextView) v).setTextColor(PhoneUiKit.foreground(
                                    rearBadgeMint ? PhoneUiKit.MINT : PhoneUiKit.MUTED, palette)));
                } else if (isPhoneScope) {
                    boolean readOnlyBrand = app.brand.readOnly();
                    int activeCount = draftOrder.isEmpty() ? 0 : enabledSlotsForBadge;
                    onlineSyncBadgeView.setText(WearDialStudioModel.formatPhonePreviewBadge(
                            activeCount, readOnlyBrand));
                    boolean phoneReadyMint = !readOnlyBrand && activeCount > 0;
                    ui.themeStyles().bind(onlineSyncBadgeView, (v, palette) ->
                            ((TextView) v).setTextColor(PhoneUiKit.foreground(
                                    phoneReadyMint ? PhoneUiKit.MINT : PhoneUiKit.MUTED, palette)));
                } else {
                    List<String> devices = app.connectedWearDevices();
                    boolean online = hasReadyWearSyncSession();
                    onlineSyncBadgeView.setText(WearDialStudioModel.formatOnlineSyncBadge(
                            devices, online, currentWearLinkStatus()));
                    ui.themeStyles().bind(onlineSyncBadgeView, (v, palette) ->
                            ((TextView) v).setTextColor(PhoneUiKit.foreground(
                                    online ? PhoneUiKit.MINT : PhoneUiKit.MUTED, palette)));
                }
            }

            if (wearableBezelRow != null) {
                wearableBezelRow.setVisibility(isWearScope ? View.VISIBLE : View.GONE);
            }
            List<WearDialStudioModel.PreviewFrame> bezels = WearDialStudioModel.PreviewFrame.wearableBezels();
            for (int i = 0; i < wearableBezelButtons.size() && i < bezels.size(); i++) {
                wearableBezelButtons.get(i).setActivated(bezels.get(i) == wearableBezel);
            }

            if (previewView != null) {
                ViewGroup.LayoutParams lp = previewView.getLayoutParams();
                int wantedH = resolvePreviewStageHeightPx();
                if (lp != null && lp.height != wantedH) {
                    lp.height = wantedH;
                    previewView.setLayoutParams(lp);
                }
            }

            // Filter cards deterministically by 1st-tier StudioScope x 2nd-tier StudioTab
            applyCardVisibility(phoneSyncHintCard, WearDialStudioModel.StudioCardKind.PHONE_SYNC_HINT);
            applyCardVisibility(rearScreenCard, WearDialStudioModel.StudioCardKind.REAR_SCREEN_VISUAL);
            applyCardVisibility(rearQuickSlotsCard, WearDialStudioModel.StudioCardKind.REAR_QUICK_SLOTS);
            applyCardVisibility(wearTypographyPresetCard, WearDialStudioModel.StudioCardKind.WEAR_PRESET_TYPOGRAPHY);
            applyCardVisibility(wearCircularRingCard, WearDialStudioModel.StudioCardKind.WEAR_CIRCULAR_RING);
            applyCardVisibility(wearSpaceCard, WearDialStudioModel.StudioCardKind.WEAR_SPACE_LAYOUT);
            applyCardVisibility(carImageCard, WearDialStudioModel.StudioCardKind.CAR_IMAGE);
            applyCardVisibility(heroMetricCard, WearDialStudioModel.StudioCardKind.HERO_METRIC);
            applyCardVisibility(controlSlotsCard, WearDialStudioModel.StudioCardKind.CONTROL_SLOTS);
            applyCardVisibility(titleCard, WearDialStudioModel.StudioCardKind.VEHICLE_TITLE);
            applyCardVisibility(rearScopeShortcutCard, WearDialStudioModel.StudioCardKind.REAR_SCOPE_SHORTCUT);
            if (rearScopeShortcutSubtitleView != null) {
                rearScopeShortcutSubtitleView.setText(
                        WearDialStudioModel.formatRearScopeShortcutSubtitle(draftRearEnabled));
            }

            if (phoneRearPreviewToggleSwitch != null) {
                phoneRearPreviewToggleSwitch.setChecked(draftRearPreviewPage);
            }
            if (rearEnabledSwitch != null) rearEnabledSwitch.setChecked(draftRearEnabled);
            if (rearPreviewPageSwitch != null) rearPreviewPageSwitch.setChecked(draftRearPreviewPage);
            if (rearDoubleTapSwitch != null) {
                rearDoubleTapSwitch.setChecked(
                        draftRearConfirmMode != XiaomiRearEnhancementPolicy.ConfirmMode.SINGLE_TAP);
            }
            if (rearAllowLockedSwitch != null) rearAllowLockedSwitch.setChecked(draftRearAllowLocked);
            if (rearButtonBgSwitch != null) rearButtonBgSwitch.setChecked(draftRearShowButtonBg);
            if (rearButtonLabelSwitch != null) rearButtonLabelSwitch.setChecked(draftRearShowButtonLabels);
            if (rearQuietShadeSwitch != null) rearQuietShadeSwitch.setChecked(draftRearQuietShade);
            if (rearAutoCollapseSwitch != null) rearAutoCollapseSwitch.setChecked(draftRearAutoCollapse);
            if (rearQuietShadeRow != null) {
                rearQuietShadeRow.setVisibility(
                        draftRearCarrierMode.requiresOngoingNotification() ? View.VISIBLE : View.GONE);
            }
            if (rearInstallSystemCardButton != null) {
                rearInstallSystemCardButton.setVisibility(
                        draftRearCarrierMode.usesSystemAppCard() ? View.VISIBLE : View.GONE);
                XiaomiRearCardController rCtrl = app.xiaomiRearCard();
                boolean reg = rCtrl != null && rCtrl.hasRegisteredSystemAppCard();
                String btnLabel = rCtrl == null ? "添加至背屏「我的应用」" : rCtrl.systemAppCardButtonLabel();
                rearInstallSystemCardButton.setText((reg ? "↻ " : "＋ ") + btnLabel + "（主屏零常驻通知）");
            }
            if (rearFaceAuthHintView != null) {
                rearFaceAuthHintView.setText(XiaomiRearEnhancementPolicy.formatFaceAuthStatusHint(
                        draftRearFaceAuthScene, draftRearLockAuthMode, draftRearAllowLocked));
            }
            XiaomiRearEnhancementPolicy.RearFaceAuthScene[] fScenes =
                    XiaomiRearEnhancementPolicy.RearFaceAuthScene.values();
            for (int i = 0; i < rearFaceSceneButtons.size() && i < fScenes.length; i++) {
                rearFaceSceneButtons.get(i).setActivated(fScenes[i] == draftRearFaceAuthScene);
            }
            if (rearLockAuthBox != null) {
                rearLockAuthBox.setVisibility(draftRearFaceAuthScene.isEnabled() ? View.VISIBLE : View.GONE);
            }
            XiaomiRearEnhancementPolicy.RearLockAuthMode[] laModes =
                    XiaomiRearEnhancementPolicy.RearLockAuthMode.activeActionScopes();
            XiaomiRearEnhancementPolicy.RearLockAuthMode normalizedScope =
                    draftRearLockAuthMode.normalizedActiveScope();
            for (int i = 0; i < rearLockAuthButtons.size() && i < laModes.length; i++) {
                rearLockAuthButtons.get(i).setActivated(laModes[i] == normalizedScope);
            }
            if (rearWakePresentationBox != null) {
                rearWakePresentationBox.setVisibility(
                        draftRearCarrierMode.usesDirectRearOverlay() ? View.VISIBLE : View.GONE);
            }
            if (rearAutoCollapseRow != null) {
                rearAutoCollapseRow.setVisibility(
                        draftRearCarrierMode.usesDirectRearOverlay()
                                && draftRearWakePresentation == XiaomiRearEnhancementPolicy.WakePresentation.SWIPE_UP_HANDLE
                                ? View.VISIBLE : View.GONE);
            }
            XiaomiRearEnhancementPolicy.CarrierMode[] cModes = XiaomiRearEnhancementPolicy.CarrierMode.values();
            for (int i = 0; i < rearCarrierModeButtons.size() && i < cModes.length; i++) {
                rearCarrierModeButtons.get(i).setActivated(cModes[i] == draftRearCarrierMode);
            }
            XiaomiRearEnhancementPolicy.WakePresentation[] wModes =
                    XiaomiRearEnhancementPolicy.WakePresentation.values();
            for (int i = 0; i < rearWakePresentationButtons.size() && i < wModes.length; i++) {
                rearWakePresentationButtons.get(i).setActivated(wModes[i] == draftRearWakePresentation);
            }
            XiaomiRearEnhancementPolicy.ConfirmMode[] fModes = XiaomiRearEnhancementPolicy.ConfirmMode.values();
            for (int i = 0; i < rearConfirmModeButtons.size() && i < fModes.length; i++) {
                rearConfirmModeButtons.get(i).setActivated(fModes[i] == draftRearConfirmMode);
            }
            XiaomiRearScreenModel.BackgroundStyle[] bgStyles = XiaomiRearScreenModel.BackgroundStyle.values();
            for (int i = 0; i < rearBgButtons.size() && i < bgStyles.length; i++) {
                rearBgButtons.get(i).setActivated(bgStyles[i] == draftRearBgStyle);
            }
            XiaomiRearScreenModel.LensRingMode[] ringModes = XiaomiRearScreenModel.LensRingMode.values();
            for (int i = 0; i < rearLensModeButtons.size() && i < ringModes.length; i++) {
                rearLensModeButtons.get(i).setActivated(ringModes[i] == draftRearLensRingMode);
            }
            XiaomiRearScreenModel.LensRingScale[] ringScales = XiaomiRearScreenModel.LensRingScale.values();
            for (int i = 0; i < rearLensScaleButtons.size() && i < ringScales.length; i++) {
                rearLensScaleButtons.get(i).setActivated(ringScales[i] == draftRearLensRingScale);
            }
            XiaomiRearScreenModel.LensRingOffset[] ringOffsets = XiaomiRearScreenModel.LensRingOffset.values();
            for (int i = 0; i < rearLensOffsetButtons.size() && i < ringOffsets.length; i++) {
                rearLensOffsetButtons.get(i).setActivated(ringOffsets[i] == draftRearLensRingOffset);
            }
            if (rearLensFineTuneBox != null) {
                rearLensFineTuneBox.setVisibility(
                        draftRearLensRingMode == XiaomiRearScreenModel.LensRingMode.OFF ? View.GONE : View.VISIBLE);
            }
            XiaomiRearEnvironmentModel.RearEnvInfoMode[] envModes =
                    XiaomiRearEnvironmentModel.RearEnvInfoMode.values();
            for (int i = 0; i < rearEnvModeButtons.size() && i < envModes.length; i++) {
                rearEnvModeButtons.get(i).setActivated(envModes[i] == draftRearEnvMode);
            }
            if (rearEnvLunarSwitch != null) {
                rearEnvLunarSwitch.setChecked(draftRearShowLunar);
            }
            if (rearEnvLunarRow != null) {
                rearEnvLunarRow.setVisibility(draftRearEnvMode.isEnabled() ? View.VISIBLE : View.GONE);
            }
            if (isRearScope && !rearSlotButtons.isEmpty()) {
                List<PhoneCockpitCard.TileModel> resolvedRearSlots = resolveDraftRearDisplaySlots();
                boolean multiSwitchable = XiaomiRearScreenModel.countSwitchableVehicles(
                        app.boundVehicles(), app.activeVehicleId()) >= 2;
                boolean editableSlots = !app.brand.readOnly() || multiSwitchable;
                for (int i = 0; i < rearSlotButtons.size(); i++) {
                    Button sb = rearSlotButtons.get(i);
                    PhoneCockpitCard.TileModel mapped = i < resolvedRearSlots.size() ? resolvedRearSlots.get(i) : null;
                    sb.setText(XiaomiRearScreenModel.formatCompactSlotPillLabel(i, mapped));
                    sb.setEnabled(editableSlots);
                }
            }
            if (rearEnvHintView != null && rearEnv != null && app.xiaomiRearCard() != null) {
                if (draftRearCarrierMode.usesDirectRearOverlay()
                        && XiaomiRearOverlayController.isShizukuReadyForRearHost()) {
                    rearEnvHintView.setText("无通知直显已就绪 · 建议在系统「背屏通知」取消勾选口袋车控防消息横幅");
                } else if (draftRearCarrierMode.requiresOngoingNotification()) {
                    String banner = rearEnv.primaryIssueBanner(
                            draftRearEnabled, app.xiaomiRearCard().isShadeDismissedWhileEnabled());
                    rearEnvHintView.setText(banner.isEmpty()
                            ? ("澎湃环境体检：" + rearEnv.summaryLine())
                            : banner);
                } else {
                    boolean cardReg = app.xiaomiRearCard().hasRegisteredSystemAppCard();
                    boolean needsRefresh = app.xiaomiRearCard().needsSystemAppCardTemplateRefresh();
                    String banner = rearEnv.primarySystemCardIssueBanner(draftRearEnabled, cardReg, needsRefresh);
                    rearEnvHintView.setText(banner.isEmpty()
                            ? ("运行体检：" + rearEnv.systemCardSummaryLine(cardReg, draftRearFaceAuthScene, draftRearLockAuthMode))
                            : banner);
                }
            }

            boolean effectiveTwoPage = WearDialStudioModel.effectiveWearTwoPageLayout(
                    app.wearDeviceMode(), wearableBezel, draftBandTwoPage);
            boolean singlePageSuppressesGauge = WearDialStudioModel.isSquareOrBandPerimeterSuppressedOnSinglePage(
                    wearableBezel, effectiveTwoPage, draftSquareStyle, draftRectStyle, draftCapsuleStyle);
            if (twoPageSplitButton != null && singlePageScrollButton != null) {
                twoPageSplitButton.setActivated(draftBandTwoPage);
                singlePageScrollButton.setActivated(!draftBandTwoPage);
                if (wearPageLayoutHintView != null) {
                    wearPageLayoutHintView.setText(WearDialStudioModel.formatWearPageLayoutHint(
                            draftBandTwoPage, singlePageSuppressesGauge));
                }
            }

            if (phoneSyncNoteView != null) {
                phoneSyncNoteView.setText("✦ " + WearDialStudioModel.phoneToWearSyncHint(
                        app.wearDeviceMode(), app.connectedWearDevices()));
            }
            Bitmap previewCar = resolvePreviewCarBitmap();
            boolean showCar = !draftCarMode.disablesCarImage()
                    && previewCar != null && !previewCar.isRecycled() && previewCar.getWidth() > 0;
            boolean wearShowCar = showCar && wearableSupportsCarImage();
            if (viewportCaptionView != null) {
                if (isRearScope) {
                    viewportCaptionView.setText("轻点车图、续航或槽位可快捷调整 · 同步应用于小米 17/18 Pro 背屏");
                } else if (isPhoneScope) {
                    viewportCaptionView.setText(WearDialStudioModel.INTERACTIVE_HOTSPOT_CAPTION);
                } else {
                    WearDialStudioModel.DualScreenPreviewSpec dualSpec =
                            WearDialStudioModel.compileDualScreenPreviewSpec(
                                    app.brand, draftOrder, draftHidden, draftLabels, liveControls,
                                    app.wearDeviceMode(), wearableBezel, draftBandTwoPage, wearShowCar, draftShowBars,
                                    draftRingStyle, draftRoundLayout,
                                    draftSquareStyle, draftSquareLayout,
                                    draftRectStyle, draftRectCarView, draftCapsuleStyle, draftCapsuleCarView);
                    viewportCaptionView.setText(dualSpec.relationCaption() + " · 轻点元素跳转设置");
                }
            }

            rebuildFormFactorPresetButtons();
            if (formFactorPresetHeaderTitleView != null) {
                formFactorPresetHeaderTitleView.setText(
                        WearDialStudioModel.formFactorPresetSectionTitle(wearableBezel));
            }

            // Active preset calculation (universal + form-factor rows)
            WearDialConfig.Preset matchedPreset = WearDialStudioModel.matchingPreset(
                    draftScale, draftCarMode, draftHeroMetric, draftShowBars, draftShowTitle, draftMinimalMeta,
                    draftRingStyle, draftRingMetric, draftRoundLayout,
                    draftSquareStyle, draftSquareLayout,
                    draftRectStyle, draftRectCarView, draftCapsuleStyle, draftCapsuleCarView, wearableBezel);
            List<WearDialConfig.Preset> universalPresets = WearDialConfig.Preset.universalPresets();
            for (int i = 0; i < presetButtons.size() && i < universalPresets.size(); i++) {
                presetButtons.get(i).setActivated(universalPresets.get(i) == matchedPreset);
            }
            for (int i = 0; i < circularPresetButtons.size() && i < activeFormFactorPresets.size(); i++) {
                circularPresetButtons.get(i).setActivated(activeFormFactorPresets.get(i) == matchedPreset);
            }
            if (presetStatusView != null) {
                presetStatusView.setText(WearDialStudioModel.presetStatusText(matchedPreset));
                boolean isMatched = matchedPreset != null;
                ui.themeStyles().bind(presetStatusView, (v, palette) ->
                        ((TextView) v).setTextColor(PhoneUiKit.foreground(
                                isMatched ? PhoneUiKit.MINT : PhoneUiKit.MUTED, palette)));
            }

            // Form-factor adaptive perimeter gauge & layout controls state (explicitly separated RECT vs CAPSULE)
            boolean isSquareBezel = wearableBezel == WearDialStudioModel.PreviewFrame.SQUARE;
            boolean isRectBandBezel = wearableBezel == WearDialStudioModel.PreviewFrame.RECT;
            boolean isCapsuleBandBezel = wearableBezel == WearDialStudioModel.PreviewFrame.CAPSULE;
            boolean isBandBezel = isRectBandBezel || isCapsuleBandBezel;
            boolean isRoundBezel = !isSquareBezel && !isBandBezel;

            if (formFactorGaugeTitleView != null) {
                formFactorGaugeTitleView.setText(WearDialStudioModel.formFactorGaugeCardTitle(wearableBezel));
            }
            if (roundGaugeBox != null) roundGaugeBox.setVisibility(isRoundBezel ? View.VISIBLE : View.GONE);
            if (squareGaugeBox != null) squareGaugeBox.setVisibility(isSquareBezel ? View.VISIBLE : View.GONE);
            if (rectGaugeBox != null) rectGaugeBox.setVisibility(isRectBandBezel ? View.VISIBLE : View.GONE);
            if (capsuleGaugeBox != null) capsuleGaugeBox.setVisibility(isCapsuleBandBezel ? View.VISIBLE : View.GONE);

            WearDialConfig.RingStyle[] ringStyles = WearDialConfig.RingStyle.values();
            for (int i = 0; i < ringStyleButtons.size() && i < ringStyles.length; i++) {
                ringStyleButtons.get(i).setActivated(ringStyles[i] == draftRingStyle);
            }
            WearDialConfig.SquareStyle[] sqStyles = WearDialConfig.SquareStyle.values();
            for (int i = 0; i < squareStyleButtons.size() && i < sqStyles.length; i++) {
                squareStyleButtons.get(i).setActivated(sqStyles[i] == draftSquareStyle);
            }
            for (int i = 0; i < rectStyleButtons.size() && i < rectStyleOrder.size(); i++) {
                rectStyleButtons.get(i).setActivated(rectStyleOrder.get(i) == draftRectStyle);
            }
            for (int i = 0; i < capsuleStyleButtons.size() && i < capsuleStyleOrder.size(); i++) {
                capsuleStyleButtons.get(i).setActivated(capsuleStyleOrder.get(i) == draftCapsuleStyle);
            }

            WearDialConfig.BandStyle activeBandStyle = isCapsuleBandBezel ? draftCapsuleStyle : draftRectStyle;
            WearDialConfig.BandCarView activeBandCarView = isCapsuleBandBezel ? draftCapsuleCarView : draftRectCarView;
            boolean detailActive = isSquareBezel
                    ? (draftSquareStyle.isEnabled() || draftSquareLayout != WearDialConfig.SquareLayout.CLASSIC)
                    : (isBandBezel
                    ? (activeBandStyle.isEnabled() || activeBandCarView != WearDialConfig.BandCarView.STANDARD)
                    : draftRingStyle.isEnabled());
            if (circularRingStatusView != null) {
                String formScopeTag = isRectBandBezel ? "窄矩专属"
                        : (isCapsuleBandBezel ? "胶囊专属" : "预览尝鲜");
                String activeBadge = isSquareBezel
                        ? (draftSquareStyle.isEnabled() ? draftSquareStyle.shortLabel : draftSquareLayout.shortLabel)
                        : (isBandBezel
                        ? (activeBandStyle.isEnabled() ? activeBandStyle.shortLabel : activeBandCarView.shortLabel)
                        : draftRingStyle.shortLabel);
                String idleText = isRectBandBezel ? "窄矩默认关闭"
                        : (isCapsuleBandBezel ? "胶囊默认关闭" : "默认关闭");
                String statusText = singlePageSuppressesGauge
                        ? "单屏自动隐藏 · 双屏生效"
                        : (detailActive ? (activeBadge + " · " + formScopeTag) : idleText);
                boolean highlightStatus = detailActive && !singlePageSuppressesGauge;
                circularRingStatusView.setText(statusText);
                ui.themeStyles().bind(circularRingStatusView, (v, palette) ->
                        ((TextView) v).setTextColor(PhoneUiKit.foreground(
                                highlightStatus ? PhoneUiKit.MINT : PhoneUiKit.MUTED, palette)));
            }
            if (circularRingDetailBox != null) {
                circularRingDetailBox.setVisibility((detailActive || isSquareBezel || isBandBezel) ? View.VISIBLE : View.GONE);
            }
            if (roundLayoutSection != null) roundLayoutSection.setVisibility(isRoundBezel ? View.VISIBLE : View.GONE);
            if (squareLayoutSection != null) squareLayoutSection.setVisibility(isSquareBezel ? View.VISIBLE : View.GONE);
            if (rectCarViewSection != null) rectCarViewSection.setVisibility(isRectBandBezel ? View.VISIBLE : View.GONE);
            if (capsuleCarViewSection != null) capsuleCarViewSection.setVisibility(isCapsuleBandBezel ? View.VISIBLE : View.GONE);

            for (int i = 0; i < ringMetricButtons.size() && i < ringMetricChoices.size(); i++) {
                ringMetricButtons.get(i).setActivated(ringMetricChoices.get(i) == draftRingMetric);
            }
            WearDialConfig.RoundLayout[] roundLayouts = WearDialConfig.RoundLayout.values();
            for (int i = 0; i < roundLayoutButtons.size() && i < roundLayouts.length; i++) {
                roundLayoutButtons.get(i).setActivated(roundLayouts[i] == draftRoundLayout);
            }
            WearDialConfig.SquareLayout[] sqLayouts = WearDialConfig.SquareLayout.values();
            for (int i = 0; i < squareLayoutButtons.size() && i < sqLayouts.length; i++) {
                squareLayoutButtons.get(i).setActivated(sqLayouts[i] == draftSquareLayout);
            }
            WearDialConfig.BandCarView[] bdCars = WearDialConfig.BandCarView.values();
            for (int i = 0; i < rectCarViewButtons.size() && i < bdCars.length; i++) {
                rectCarViewButtons.get(i).setActivated(bdCars[i] == draftRectCarView);
            }
            for (int i = 0; i < capsuleCarViewButtons.size() && i < bdCars.length; i++) {
                capsuleCarViewButtons.get(i).setActivated(bdCars[i] == draftCapsuleCarView);
            }
            WearDialStudioModel.PreviewSimState[] simStates = WearDialStudioModel.PreviewSimState.values();
            for (int i = 0; i < previewSimStateButtons.size() && i < simStates.length; i++) {
                previewSimStateButtons.get(i).setActivated(simStates[i] == previewSimState);
            }
            if (circularRingHintView != null) {
                String baseHint = isSquareBezel
                        ? WearDialStudioModel.describeSquareDialHint(
                                draftSquareStyle, draftSquareLayout, app.brand.vehicleType())
                        : (isBandBezel
                        ? WearDialStudioModel.describeBandDialHint(
                                wearableBezel, activeBandStyle, activeBandCarView, app.brand.vehicleType())
                        : WearDialStudioModel.describeCircularRingHint(
                                wearableBezel, draftRingStyle, draftRoundLayout, app.brand.vehicleType()));
                String hint = singlePageSuppressesGauge
                        ? ("【当前为单屏滚动，外圈/光轨已自动隐藏以防重叠；点选光轨或切回「双屏分页」即生效】" + baseHint)
                        : baseHint;
                circularRingHintView.setText(hint);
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
                        activeScope,
                        app.wearDeviceMode(),
                        app.connectedWearDevices(),
                        draftCarMode,
                        app.brand.name,
                        hasCustom));
            }

            // Font scale & Hero metric pills
            WearDialConfig.TextScale[] scales = WearDialConfig.TextScale.values();
            for (int i = 0; i < scaleButtons.size() && i < scales.length; i++) {
                scaleButtons.get(i).setActivated(scales[i] == draftScale);
            }
            for (int i = 0; i < heroButtons.size() && i < heroChoices.size(); i++) {
                heroButtons.get(i).setActivated(heroChoices.get(i) == draftHeroMetric);
            }
            if (heroMetricHintView != null) {
                String heroHint = WearDialStudioModel.describeHeroMetricHint(
                        draftHeroMetric, app.currentVehicleReading(), app.brand.name, app.brand.vehicleType());
                heroMetricHintView.setText(heroHint);
                heroMetricHintView.setVisibility(heroHint.isEmpty() ? View.GONE : View.VISIBLE);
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
            int enabledSlots = enabledSlotCount();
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

    private void applyCardVisibility(View card, WearDialStudioModel.StudioCardKind kind) {
        if (card == null) return;
        boolean visible = WearDialStudioModel.isCardVisible(
                activeScope, activeSubTab, kind, rearScreenSupported);
        card.setVisibility(visible ? View.VISIBLE : View.GONE);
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
        row.setGravity(Gravity.CENTER_VERTICAL);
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

    private Button viewportGhostChip(String text, Runnable onClick) {
        Button chip = new Button(dialogs.context());
        chip.setText(text);
        chip.setAllCaps(false);
        chip.setTextSize(11f);
        chip.setSingleLine(true);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setMinHeight(ui.dp(27));
        chip.setMinimumHeight(ui.dp(27));
        chip.setMinWidth(0);
        chip.setMinimumWidth(0);
        chip.setPadding(ui.dp(6), ui.dp(2), ui.dp(6), ui.dp(2));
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
        HandheldMotion.attachSpringPress(chip);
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
            SquircleDrawable surface =
                    new SquircleDrawable(fillList, 0, ui.dp(11), 0f);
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
            SquircleDrawable surface =
                    new SquircleDrawable(fillList, 0, ui.dp(12), 0f);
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

    private List<PhoneCockpitCard.TileModel> resolveDraftRearDisplaySlots() {
        XiaomiRearCardController rearCtrl = app.xiaomiRearCard();
        boolean multiSwitchable = rearCtrl != null
                ? rearCtrl.hasMultipleSwitchableVehicles()
                : (XiaomiRearScreenModel.countSwitchableVehicles(app.boundVehicles(), app.activeVehicleId()) >= 2);
        PhoneCockpitCard.Model liveModel = rearCtrl == null ? null : rearCtrl.compileCurrentCockpitModel();
        if (liveModel != null && liveModel.tiles() != null && !liveModel.tiles().isEmpty()) {
            return XiaomiRearScreenModel.resolveDisplaySlotOptions(
                    app.brand, liveModel, draftRearSlots, multiSwitchable);
        }
        if (app.brand.readOnly()) {
            if (multiSwitchable && draftRearSlots.contains(XiaomiRearScreenModel.RearSlotOption.SWITCH_VEHICLE)) {
                return java.util.Collections.singletonList(XiaomiRearScreenModel.createSwitchVehicleTile(true));
            }
            return List.of();
        }
        List<XiaomiRearScreenModel.RearSlotOption> pool = new ArrayList<>();
        for (XiaomiRearScreenModel.RearSlotOption pref : draftRearSlots) {
            if (pref == null || pool.contains(pref)) continue;
            if (pref.refresh()) {
                pool.add(pref);
            } else if (pref.switchVehicle()) {
                if (multiSwitchable) {
                    pool.add(pref);
                }
            } else if (pref.carAction() != null && app.brand.vehicleType().allowsAction(pref.carAction())) {
                pool.add(pref);
            }
        }
        for (CarAction cand : draftOrder) {
            if (cand != null && !draftHidden.contains(cand.id)) {
                XiaomiRearScreenModel.RearSlotOption opt = XiaomiRearScreenModel.RearSlotOption.ofAction(cand);
                if (opt != null && !pool.contains(opt)) {
                    pool.add(opt);
                }
            }
        }
        if (pool.isEmpty()) {
            for (CarAction fb : List.of(CarAction.LOCK, CarAction.CLIMATE, CarAction.TRUNK, CarAction.FIND)) {
                if (app.brand.vehicleType().allowsAction(fb)) {
                    XiaomiRearScreenModel.RearSlotOption opt = XiaomiRearScreenModel.RearSlotOption.ofAction(fb);
                    if (opt != null && !pool.contains(opt)) {
                        pool.add(opt);
                    }
                }
            }
        }
        if (!pool.isEmpty() && pool.size() < XiaomiRearScreenModel.MAX_QUICK_SLOTS
                && !pool.contains(XiaomiRearScreenModel.RearSlotOption.REFRESH)) {
            pool.add(XiaomiRearScreenModel.RearSlotOption.REFRESH);
        }
        List<PhoneCockpitCard.TileModel> synthetic = new ArrayList<>(XiaomiRearScreenModel.MAX_QUICK_SLOTS);
        for (int i = 0; i < Math.min(XiaomiRearScreenModel.MAX_QUICK_SLOTS, pool.size()); i++) {
            XiaomiRearScreenModel.RearSlotOption opt = pool.get(i);
            if (opt.refresh()) {
                synthetic.add(XiaomiRearScreenModel.createRefreshTile(true));
            } else if (opt.switchVehicle()) {
                synthetic.add(XiaomiRearScreenModel.createSwitchVehicleTile(true));
            } else {
                CarAction act = opt.carAction();
                String lbl = WearDialStudioModel.resolveBaseActionLabel(app.brand, act, liveControls);
                synthetic.add(new PhoneCockpitCard.TileModel(
                        act, act, lbl, act == CarAction.LOCK ? "已上锁" : "",
                        true, act == CarAction.LOCK, false, ""));
            }
        }
        return synthetic;
    }

    private void promptRearSlotPicker(int slotIndex) {
        XiaomiRearCardController ctrl = app.xiaomiRearCard();
        if (!rearScreenSupported || ctrl == null
                || (app.brand.readOnly() && !ctrl.hasMultipleSwitchableVehicles())) {
            return;
        }
        List<XiaomiRearScreenModel.RearSlotOption> candidates = ctrl.selectableSlotOptionsForCurrentVehicle();
        if (candidates.isEmpty()) {
            toast.accept("当前小组件暂无可分配的车控按键");
            return;
        }
        String[] labels = new String[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            labels[i] = XiaomiRearScreenModel.resolveSlotOptionPickerLabel(
                    app.brand, candidates.get(i), liveControls);
        }
        dialogs.builder()
                .setTitle("选择背屏快捷槽位 " + (slotIndex + 1))
                .setItems(labels, (d, which) -> {
                    XiaomiRearScreenModel.RearSlotOption picked = candidates.get(which);
                    List<PhoneCockpitCard.TileModel> current = resolveDraftRearDisplaySlots();
                    List<XiaomiRearScreenModel.RearSlotOption> nextOrder =
                            XiaomiRearScreenModel.assignSlotAtIndex(current, slotIndex, picked, candidates);
                    draftRearSlots.clear();
                    draftRearSlots.addAll(nextOrder);
                    refreshUiState();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private List<String> cockpitPreviewButtonLabels() {
        return WearDialStudioModel.buildPreviewButtonLabels(
                app.brand,
                draftOrder,
                draftHidden,
                draftLabels,
                liveControls,
                WearDialStudioModel.PreviewFrame.PHONE_COCKPIT);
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
                rawJson = live.json();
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
            WearDialConfig.RingStyle previewRing = wearableBezel == WearDialStudioModel.PreviewFrame.ROUND
                    ? draftRingStyle : WearDialConfig.RingStyle.NONE;
            WearDialConfig.SquareStyle previewSq = wearableBezel == WearDialStudioModel.PreviewFrame.SQUARE
                    ? draftSquareStyle : WearDialConfig.SquareStyle.NONE;
            WearDialConfig.BandStyle previewRect = wearableBezel == WearDialStudioModel.PreviewFrame.RECT
                    ? draftRectStyle : WearDialConfig.BandStyle.NONE;
            WearDialConfig.BandStyle previewCap = wearableBezel == WearDialStudioModel.PreviewFrame.CAPSULE
                    ? draftCapsuleStyle : WearDialConfig.BandStyle.NONE;
            WearDialConfig.BrandProfile draftProfile = new WearDialConfig.BrandProfile(
                    draftCarMode, draftHeroMetric, draftShowBars, draftShowTitle, draftMinimalMeta,
                    List.of(), Set.of(), Map.of(), draftShowSettings,
                    previewRing, draftRingMetric, draftRoundLayout,
                    previewSq, draftSquareLayout,
                    previewRect, draftRectCarView, previewCap, draftCapsuleCarView);
            WearDialConfig.RingTelemetry ring = WearDialConfig.resolveRingTelemetry(
                    rawJson, draftProfile, app.brand.vehicleType());
            if (ring != null && draftProfile.hasAnyPerimeterGaugeEnabled()) {
                if (previewSimState == WearDialStudioModel.PreviewSimState.FAST_CHARGE) {
                    ring = new WearDialConfig.RingTelemetry(
                            ring.channel(),
                            Math.max(68, ring.primaryPct()),
                            ring.secondaryPct(),
                            WearDialConfig.RingState.CHARGING,
                            false,
                            false);
                } else if (previewSimState == WearDialStudioModel.PreviewSimState.LOW_BATTERY) {
                    int lowSecondary = ring.hasSecondary() ? Math.min(12, ring.secondaryPct()) : -1;
                    ring = new WearDialConfig.RingTelemetry(
                            ring.channel(),
                            15,
                            lowSecondary,
                            WearDialConfig.RingState.LOW,
                            true,
                            ring.hasSecondary());
                }
            }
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
                boolean hasEvKm = rawJson.has("electricKm") && !rawJson.isNull("electricKm");
                boolean hasEvPct = rawJson.has("electricPercent") && !rawJson.isNull("electricPercent");
                if (hasEvKm) {
                    evText = rawJson.optInt("electricKm") + " km";
                } else if (hasEvPct) {
                    evText = rawJson.optInt("electricPercent") + "%";
                }
                if (hasEvPct) {
                    evPct = Math.max(0, Math.min(100, rawJson.optInt("electricPercent")));
                } else if (hasEvKm) {
                    evPct = WearDialConfig.estimateElectricGaugePercent(rawJson.optInt("electricKm"), twoWheel);
                }
                if (!twoWheel) {
                    boolean hasFuelKm = rawJson.has("fuelKm") && !rawJson.isNull("fuelKm");
                    boolean hasFuelPct = rawJson.has("fuelPercent") && !rawJson.isNull("fuelPercent");
                    if (hasFuelKm) {
                        fuelText = rawJson.optInt("fuelKm") + " km";
                    } else if (hasFuelPct) {
                        fuelText = rawJson.optInt("fuelPercent") + "%";
                    }
                    if (hasFuelPct) {
                        fuelPct = Math.max(0, Math.min(100, rawJson.optInt("fuelPercent")));
                    } else if (hasFuelKm) {
                        fuelPct = WearDialConfig.estimateFuelGaugePercent(rawJson.optInt("fuelKm"));
                    }
                }
            }
            String motion = compiled.optString("motion", "").trim();
            if (draftProfile.hasAnyPerimeterGaugeEnabled()) {
                if (previewSimState == WearDialStudioModel.PreviewSimState.FAST_CHARGE) {
                    motion = "⚡ 快充中";
                } else if (previewSimState == WearDialStudioModel.PreviewSimState.LOW_BATTERY) {
                    motion = "低电量 15%";
                }
            }
            return new PreviewReading(heroNum, heroUnit, evText, evPct, fuelText, fuelPct, motion, ring);
        } catch (JSONException fallback) {
            WearDialConfig.RingTelemetry fallbackRing = new WearDialConfig.RingTelemetry(
                    twoWheel ? WearDialConfig.RingChannel.EV : WearDialConfig.RingChannel.DUAL,
                    82,
                    twoWheel ? -1 : 64,
                    WearDialConfig.RingState.NORMAL,
                    false,
                    false);
            return new PreviewReading("520", " km", draftShowBars ? "145 km" : "", 82,
                    draftShowBars && !twoWheel ? "375 km" : "", 64, draftMinimalMeta ? "" : "已驻车",
                    fallbackRing);
        }
    }

    private record PreviewReading(
            String heroNum,
            String heroUnit,
            String evText,
            int evPct,
            String fuelText,
            int fuelPct,
            String motion,
            WearDialConfig.RingTelemetry ring) {}

    /**
     * Anti-clip ScrollView that clamps to {@code Math.min(maxHeightPx, specSize)} whenever the parent
     * dialog window passes an {@code AT_MOST} or {@code EXACTLY} constraint, preventing the bottom
     * dialog button bar ({@code [恢复默认] [取消] [保存]}) from ever slicing through bottom setting pills.
     */
    private static final class MaxHeightScrollView extends ScrollView {
        private final int maxHeightPx;

        MaxHeightScrollView(Context context, int maxHeightPx) {
            super(context);
            this.maxHeightPx = maxHeightPx;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int mode = MeasureSpec.getMode(heightMeasureSpec);
            int size = MeasureSpec.getSize(heightMeasureSpec);
            int cappedHeightSpec;
            if (mode == MeasureSpec.AT_MOST) {
                cappedHeightSpec = MeasureSpec.makeMeasureSpec(
                        Math.min(maxHeightPx, Math.max(0, size)), MeasureSpec.AT_MOST);
            } else if (mode == MeasureSpec.EXACTLY) {
                cappedHeightSpec = MeasureSpec.makeMeasureSpec(
                        Math.min(maxHeightPx, Math.max(0, size)), MeasureSpec.EXACTLY);
            } else {
                cappedHeightSpec = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST);
            }
            super.onMeasure(widthMeasureSpec, cappedHeightSpec);
        }
    }

    private record HotspotBox(RectF bounds, WearDialStudioModel.HotspotTarget target) {}

    private final class MiniDialPreviewView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path arrowPath = new Path();
        private final RectF rect = new RectF();
        private final RectF rearOuterRect = new RectF();
        private final RectF rearSubRect = new RectF();
        private final Matrix rearShaderMatrix = new Matrix();
        private final List<HotspotBox> hotspots = new ArrayList<>(8);
        private final Path haloPath = new Path();
        private final Path haloSegmentPath = new Path();
        private XiaomiRearScreenModel.BackgroundStyle cachedRearBgStyle;
        private int cachedRearBgSeed;
        private Bitmap cachedRearBgBitmap;
        private Bitmap cachedHeadlightCropSource;
        private Bitmap cachedHeadlightCropBitmap;
        private final RectF rearPreviewSwipeToggleRect = new RectF();
        private final int touchSlop;
        private float downX;
        private float downY;

        MiniDialPreviewView(Context context) {
            super(context);
            this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            setClickable(true);
            setFocusable(true);
            setContentDescription("座舱与穿戴表盘实时预览画布，轻点车名、续航、车图或按键可直达对应设置");
        }

        private void registerHotspot(float l, float t, float r, float b, WearDialStudioModel.HotspotTarget target) {
            if (r > l && b > t && target != null) {
                hotspots.add(new HotspotBox(new RectF(l, t, r, b), target));
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = event.getX();
                downY = event.getY();
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                boolean canPreviewSwipe = activeScope == WearDialStudioModel.StudioScope.REAR_SCREEN
                        && draftRearCarrierMode.usesDirectRearOverlay()
                        && draftRearWakePresentation.startsCollapsed();
                if (canPreviewSwipe && previewRearSwipeCollapsed && dy <= -touchSlop * 0.85f && Math.abs(dy) >= Math.abs(dx)) {
                    previewRearSwipeCollapsed = false;
                    invalidate();
                    return true;
                }
                if (Math.hypot(dx, dy) <= touchSlop * 1.5f) {
                    if (canPreviewSwipe
                            && !rearPreviewSwipeToggleRect.isEmpty()
                            && rearPreviewSwipeToggleRect.contains(event.getX(), event.getY())) {
                        previewRearSwipeCollapsed = !previewRearSwipeCollapsed;
                        invalidate();
                        return true;
                    }
                    // Hit-test in reverse paint order so specific inner targets (like wear settings pill) win over outer areas
                    for (int i = hotspots.size() - 1; i >= 0; i--) {
                        HotspotBox box = hotspots.get(i);
                        if (box.bounds().contains(event.getX(), event.getY())) {
                            performClick();
                            jumpToHotspotTarget(box.target());
                            return true;
                        }
                    }
                }
            }
            return super.onTouchEvent(event);
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            hotspots.clear();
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

            if (activeScope == WearDialStudioModel.StudioScope.PHONE_COCKPIT) {
                drawPhoneCockpitPreview(canvas, w, h, d, dayBackdrop, reading, previewCarBmp, showCar);
                return;
            }
            if (activeScope == WearDialStudioModel.StudioScope.REAR_SCREEN) {
                drawRearScreenPreview(canvas, w, h, d, reading, previewCarBmp, showCar);
                return;
            }
            boolean wearSupportsCar = wearableSupportsCarImage();
            Bitmap wearCarBmp = wearSupportsCar ? previewCarBmp : null;
            drawDualScreenWearablePreview(canvas, w, h, d, dayBackdrop, reading, wearCarBmp, showCar && wearSupportsCar);
        }

        void recycleCachedBitmaps() {
            if (cachedRearBgBitmap != null && !cachedRearBgBitmap.isRecycled()) {
                cachedRearBgBitmap.recycle();
            }
            cachedRearBgBitmap = null;
            if (cachedHeadlightCropBitmap != null && !cachedHeadlightCropBitmap.isRecycled()) {
                cachedHeadlightCropBitmap.recycle();
            }
            cachedHeadlightCropBitmap = null;
            cachedHeadlightCropSource = null;
        }

        private Bitmap ensureHeadlightCropBitmap(Bitmap carBmp) {
            if (carBmp == null || carBmp.isRecycled()) return null;
            if (cachedHeadlightCropBitmap != null
                    && !cachedHeadlightCropBitmap.isRecycled()
                    && cachedHeadlightCropSource == carBmp) {
                return cachedHeadlightCropBitmap;
            }
            if (cachedHeadlightCropBitmap != null && !cachedHeadlightCropBitmap.isRecycled()) {
                cachedHeadlightCropBitmap.recycle();
            }
            cachedHeadlightCropSource = carBmp;
            cachedHeadlightCropBitmap = CarImage.cropCapsuleHeadlightBitmap(carBmp);
            return cachedHeadlightCropBitmap != null ? cachedHeadlightCropBitmap : carBmp;
        }

        private Bitmap ensureRearBackdropBitmap(Bitmap carBmp, boolean showCar) {
            int seed = (draftRearBgStyle == XiaomiRearScreenModel.BackgroundStyle.CAR_PALETTE && showCar && carBmp != null)
                    ? XiaomiRearCardController.sampleVibrantColor(carBmp)
                    : 0xFF0D6EFD;
            if (cachedRearBgBitmap != null && !cachedRearBgBitmap.isRecycled()
                    && cachedRearBgStyle == draftRearBgStyle
                    && cachedRearBgSeed == seed) {
                return cachedRearBgBitmap;
            }
            if (cachedRearBgBitmap != null && !cachedRearBgBitmap.isRecycled()) {
                cachedRearBgBitmap.recycle();
            }
            cachedRearBgBitmap = XiaomiRearCardController.renderRearBackdropBitmap(
                    XiaomiRearScreenModel.BG_FRAME_W_PX,
                    XiaomiRearScreenModel.BG_FRAME_H_PX,
                    draftRearBgStyle,
                    seed);
            cachedRearBgStyle = draftRearBgStyle;
            cachedRearBgSeed = seed;
            return cachedRearBgBitmap;
        }

        private void drawRearScreenPreview(
                Canvas canvas,
                float w,
                float h,
                float d,
                PreviewReading reading,
                Bitmap carBmp,
                boolean showCar) {
            float maxW = w - 12f * d;
            float maxH = h - 8f * d;
            XiaomiRearCardController rearCtrlForAspect = app.xiaomiRearCard();
            XiaomiRearScreenModel.LensGeometry aspectGeo = rearCtrlForAspect != null
                    ? rearCtrlForAspect.currentLensGeometry(draftRearLensRingScale, draftRearLensRingOffset)
                    : XiaomiRearScreenModel.LensGeometry.baseline(draftRearLensRingScale, draftRearLensRingOffset);
            float targetRatio = aspectGeo.displayAspect() > 0.5f
                    ? aspectGeo.displayAspect()
                    : XiaomiRearScreenModel.DEFAULT_REAR_DISPLAY_ASPECT;
            float decoW = maxW;
            float decoH = decoW / targetRatio;
            if (decoH > maxH) {
                decoH = maxH;
                decoW = decoH * targetRatio;
            }
            float left = (w - decoW) * 0.5f;
            float top = (h - decoH) * 0.5f;
            rearOuterRect.set(left, top, left + decoW, top + decoH);
            float corner = 17f * d;

            // 1. Opaque OLED Deco glass shell + live background style shader (澎湃流光 / 实车取色 / 纯黑省电)
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF070C14);
            paint.setAlpha(255);
            canvas.drawRoundRect(rearOuterRect, corner, corner, paint);

            Bitmap backdrop = ensureRearBackdropBitmap(carBmp, showCar);
            if (backdrop != null && !backdrop.isRecycled()) {
                BitmapShader bs = new BitmapShader(backdrop, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                rearShaderMatrix.reset();
                rearShaderMatrix.setScale(
                        rearOuterRect.width() / backdrop.getWidth(),
                        rearOuterRect.height() / backdrop.getHeight());
                rearShaderMatrix.postTranslate(rearOuterRect.left, rearOuterRect.top);
                bs.setLocalMatrix(rearShaderMatrix);
                paint.setColor(0xFFFFFFFF);
                paint.setAlpha(255);
                paint.setShader(bs);
                canvas.drawRoundRect(rearOuterRect, corner, corner, paint);
                paint.setShader(null);
            }

            // 2. Left Dual-Camera Cutouts + Live EV/Fuel Neon Percentage Rings (1:1 with real 976x596 cutout screen)
            float cutoutRight = rearOuterRect.left + rearOuterRect.width()
                    * (XiaomiRearScreenModel.REAR_CUTOUT_LEFT_DP / XiaomiRearScreenModel.REAR_TOTAL_WIDTH_DP);
            XiaomiRearCardController rearCtrlForLens = app.xiaomiRearCard();
            XiaomiRearScreenModel.LensGeometry previewLensGeo = rearCtrlForLens != null
                    ? rearCtrlForLens.currentLensGeometry(draftRearLensRingScale, draftRearLensRingOffset)
                    : XiaomiRearScreenModel.LensGeometry.baseline(draftRearLensRingScale, draftRearLensRingOffset);

            Integer simEvPct = reading.evPct() > 0 ? reading.evPct() : null;
            Integer simFuelPct = (!app.brand.isTwoWheel() && reading.fuelPct() > 0) ? reading.fuelPct() : null;
            if (previewSimState == WearDialStudioModel.PreviewSimState.LOW_BATTERY && simEvPct != null) {
                simEvPct = 15;
            }
            String simMotion = previewSimState == WearDialStudioModel.PreviewSimState.FAST_CHARGE
                    ? "快充中"
                    : reading.motion();
            VehicleStatus syntheticRearStatus = new VehicleStatus(
                    null, null, null, simEvPct, simFuelPct, simMotion, 1L, "");
            XiaomiRearScreenModel.LensRingsSpec previewRings = XiaomiRearScreenModel.resolveLensRings(
                    draftRearLensRingMode, app.brand.vehicleType(), syntheticRearStatus, null);

            float ow = rearOuterRect.width();
            float oh = rearOuterRect.height();
            float topLensCx = rearOuterRect.left + ow * previewLensGeo.topCxRatio();
            float topLensCy = rearOuterRect.top + oh * previewLensGeo.topCyRatio();
            float botLensCx = rearOuterRect.left + ow * previewLensGeo.botCxRatio();
            float botLensCy = rearOuterRect.top + oh * previewLensGeo.botCyRatio();
            float ringR = oh * previewLensGeo.ringRadiusHeightRatio();
            float physicalLensR = ringR * 0.935f;
            float ringStroke = Math.max(2.0f * d, oh * 0.0142f);

            drawRearCameraLens(canvas, topLensCx, topLensCy, physicalLensR, d);
            drawRearCameraLens(canvas, botLensCx, botLensCy, physicalLensR, d);
            if (previewRings.isVisible()) {
                XiaomiRearCardController.drawLensRingOnCanvas(
                        canvas, paint, rearSubRect, topLensCx, topLensCy, ringR, ringStroke, previewRings.topRing(), false);
                XiaomiRearCardController.drawLensRingOnCanvas(
                        canvas, paint, rearSubRect, botLensCx, botLensCy, ringR, ringStroke, previewRings.bottomRing(), false);
            }
            paint.setStyle(Paint.Style.FILL);
            registerHotspot(rearOuterRect.left, rearOuterRect.top, cutoutRight, rearOuterRect.bottom,
                    WearDialStudioModel.HotspotTarget.REAR_LENS_RINGS);

            // 3. Right 242/347 Safe Car Control Area (1:1 with rear MAML cockpit)
            float pad = 9.5f * d;
            float safeLeft = cutoutRight + pad;
            float safeRight = rearOuterRect.right - pad;
            float safeTop = rearOuterRect.top + 8.5f * d;
            float safeBottom = rearOuterRect.bottom - 8.5f * d;
            float btnH = Math.min(34f * d, decoH * 0.228f);
            float btnTop = safeBottom - btnH;

            XiaomiRearCardController previewEnvCtrl = app.xiaomiRearCard();
            XiaomiRearEnvironmentModel.EnvironmentDisplaySpec previewEnvSpec = previewEnvCtrl == null
                    ? XiaomiRearEnvironmentModel.EnvironmentDisplaySpec.HIDDEN
                    : previewEnvCtrl.previewEnvironmentDisplaySpec(
                            draftRearEnvMode, draftRearShowLunar, previewEnvCtrl.compileCurrentCockpitModel());

            // Top-right simulated Xiaomi system clock pill (+ linked mini weather glyph & temperature)
            float studioSafeW = Math.max(56f * d, safeRight - safeLeft);
            boolean studioInlineClockWx = XiaomiRearEnvironmentRenderer.shouldShowInlineWeatherInClockPill(
                    previewEnvSpec, studioSafeW, resolvePreviewDisplayTitle(), resolveHonestRearPreviewHeroLine(reading), d);
            float clockW = XiaomiRearEnvironmentRenderer.recommendClockPillWidth(
                    previewEnvSpec, studioSafeW, resolvePreviewDisplayTitle(), resolveHonestRearPreviewHeroLine(reading), 36f * d, d);
            float clockH = 14.5f * d;
            float clockTop = safeTop + (draftShowTitle ? 7f * d : 1.5f * d);
            rearSubRect.set(safeRight - clockW, clockTop, safeRight, clockTop + clockH);
            String nowText = LocalTime.now().format(REAR_CLOCK_FMT);
            XiaomiRearEnvironmentRenderer.drawLinkedClockPill(
                    canvas, paint, textPaint, rearSubRect, nowText, previewEnvSpec,
                    studioInlineClockWx, clockW, 0x36FFFFFF, d);

            rearPreviewSwipeToggleRect.setEmpty();
            boolean swipeUpModeActive = draftRearCarrierMode.usesDirectRearOverlay()
                    && draftRearWakePresentation == XiaomiRearEnhancementPolicy.WakePresentation.SWIPE_UP_HANDLE
                    && activeSubTab == WearDialStudioModel.StudioTab.VISUAL;
            if (swipeUpModeActive && previewRearSwipeCollapsed) {
                // Render authentic minimized bottom swipe-up capsule preview leaving native rear clock & stage unobstructed
                String previewTitle = draftShowTitle ? resolvePreviewDisplayTitle() : "";
                String previewHero = resolveHonestRearPreviewHeroLine(reading);
                String pillSummary = XiaomiRearEnhancementPolicy.formatSwipeHandleSummary(previewTitle, previewHero);

                textPaint.setTypeface(Typeface.DEFAULT);
                textPaint.setTextSize(8.2f * d);
                textPaint.setColor(0x88FFFFFF);
                textPaint.setTextAlign(Paint.Align.CENTER);
                float midCx = (safeLeft + safeRight) * 0.5f;
                float midCy = (safeTop + safeBottom) * 0.44f;
                canvas.drawText("原生时钟与壁纸不遮挡", midCx, midCy, textPaint);
                textPaint.setTextSize(7.4f * d);
                textPaint.setColor(0x66FFFFFF);
                canvas.drawText("上滑或轻点底部灵动条展开车控", midCx, midCy + 12f * d, textPaint);

                float safeW = safeRight - safeLeft;
                float pillW = Math.max(96f * d, Math.min(156f * d, safeW * 0.68f));
                float pillH = 22f * d;
                float pillL = safeLeft + (safeW - pillW) * 0.5f;
                float pillB = safeBottom - 3.5f * d;
                float pillT = pillB - pillH;
                RectF handlePill = new RectF(pillL, pillT, pillL + pillW, pillB);
                rearPreviewSwipeToggleRect.set(pillL - 10f * d, pillT - 10f * d, pillL + pillW + 10f * d, safeBottom + 4f * d);

                paint.setShader(new LinearGradient(pillL, pillT, pillL + pillW, pillB,
                        0xEE121F33, 0xEE0A1220, Shader.TileMode.CLAMP));
                paint.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(handlePill, pillH * 0.5f, pillH * 0.5f, paint);
                paint.setShader(null);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1f, 0.9f * d));
                paint.setColor(0x785EEAD4);
                canvas.drawRoundRect(handlePill, pillH * 0.5f, pillH * 0.5f, paint);
                paint.setStyle(Paint.Style.FILL);

                float barW = pillW * 0.22f;
                float barH = 1.6f * d;
                RectF grab = new RectF(handlePill.centerX() - barW * 0.5f, pillT + 2.8f * d,
                        handlePill.centerX() + barW * 0.5f, pillT + 2.8f * d + barH);
                paint.setColor(0xAAFFFFFF);
                canvas.drawRoundRect(grab, barH * 0.5f, barH * 0.5f, paint);

                textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
                textPaint.setTextSize(8.2f * d);
                textPaint.setColor(0xFFF0FDFA);
                textPaint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(
                        ellipsizeRearText(pillSummary, textPaint, pillW * 0.88f),
                        handlePill.centerX(),
                        pillT + pillH * 0.62f - (textPaint.descent() + textPaint.ascent()) * 0.5f,
                        textPaint);
                return;
            }
            if (swipeUpModeActive) {
                float collapseW = 28f * d;
                RectF collapseChip = new RectF(
                        rearSubRect.left - 3.5f * d - collapseW,
                        clockTop,
                        rearSubRect.left - 3.5f * d,
                        clockTop + clockH);
                rearPreviewSwipeToggleRect.set(
                        collapseChip.left - 4f * d, collapseChip.top - 4f * d,
                        collapseChip.right + 2f * d, collapseChip.bottom + 4f * d);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x32FFFFFF);
                canvas.drawRoundRect(collapseChip, clockH * 0.5f, clockH * 0.5f, paint);
                textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
                textPaint.setTextSize(7.6f * d);
                textPaint.setColor(0xE6FFFFFF);
                textPaint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(
                        "收起",
                        collapseChip.centerX(),
                        collapseChip.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f,
                        textPaint);
            }

            // Full-size 72% right-anchored vehicle showcase (never shrunk by lower-left box)
            float stageTop = safeTop + (draftShowTitle ? 36f * d : 25f * d);
            float stageBottom = btnTop - 3f * d;
            if (showCar && carBmp != null) {
                float maxCarW = (safeRight - safeLeft)
                        * XiaomiRearEnvironmentRenderer.recommendedMaxCarWidthRatio(previewEnvSpec);
                float maxCarH = Math.max(26f * d, stageBottom - stageTop);
                float fit = Math.min(maxCarW / carBmp.getWidth(), maxCarH / carBmp.getHeight());
                float cw = carBmp.getWidth() * fit;
                float ch = carBmp.getHeight() * fit;
                rect.set(safeRight - cw, stageBottom - ch, safeRight, stageBottom);
                bitmapPaint.setAlpha(255);
                canvas.drawBitmap(carBmp, null, rect, bitmapPaint);
                registerHotspot(safeRight - maxCarW, stageTop, safeRight, stageBottom,
                        WearDialStudioModel.HotspotTarget.CAR_IMAGE);
            } else if (!showCar) {
                rect.set(safeRight - 42f * d, stageBottom - 16f * d, safeRight, stageBottom - 2f * d);
                paint.setColor(0x24FFFFFF);
                canvas.drawRoundRect(rect, 7f * d, 7f * d, paint);
                textPaint.setColor(0xB8FFFFFF);
                textPaint.setTypeface(Typeface.DEFAULT);
                textPaint.setTextSize(7f * d);
                textPaint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText("+ 车图", rect.centerX(), rect.centerY() + 2.4f * d, textPaint);
                registerHotspot(rect.left - 4f * d, rect.top - 4f * d, rect.right + 4f * d, rect.bottom + 4f * d,
                        WearDialStudioModel.HotspotTarget.CAR_IMAGE);
            }

            // Top telemetry stack + inline circular refresh chip next to status timestamp
            float extraRightChipsW = swipeUpModeActive ? (31.5f * d) : 0f;
            float titleAvailW = Math.max(36f * d, (safeRight - clockW - extraRightChipsW) - safeLeft - 6f * d);
            float fullAvailW = Math.max(56f * d, safeRight - safeLeft);

            float heroBaseY;
            float subBaseY;
            if (draftShowTitle) {
                int switchableCount = XiaomiRearScreenModel.countSwitchableVehicles(
                        app.boundVehicles(), app.activeVehicleId());
                String basePreviewTitle = resolvePreviewDisplayTitle();
                String displayTitle = switchableCount < 2
                        ? basePreviewTitle
                        : (switchableCount == 2 ? (basePreviewTitle + " ⇄") : (basePreviewTitle + " ▾"));
                textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
                textPaint.setTextSize(10.5f * d);
                textPaint.setColor(0xCCFFFFFF);
                textPaint.setTextAlign(Paint.Align.LEFT);
                canvas.drawText(ellipsizeRearText(displayTitle, textPaint, titleAvailW),
                        safeLeft, safeTop + 10.5f * d, textPaint);
                registerHotspot(safeLeft, safeTop, safeLeft + titleAvailW, safeTop + 15f * d,
                        WearDialStudioModel.HotspotTarget.VEHICLE_NAME);
                heroBaseY = safeTop + 28.5f * d;
                subBaseY = safeTop + 41.5f * d;
            } else {
                heroBaseY = safeTop + 16.5f * d;
                subBaseY = safeTop + 30.5f * d;
            }

            String rearHero = resolveHonestRearPreviewHeroLine(reading);
            drawRearAutoSizedText(canvas, rearHero, safeLeft, heroBaseY,
                    titleAvailW, 15.6f * d, 10.2f * d, true, 0xFFFFFFFF);
            registerHotspot(safeLeft, heroBaseY - 14f * d, safeLeft + fullAvailW * 0.65f, subBaseY + 3f * d,
                    WearDialStudioModel.HotspotTarget.HERO_METRIC);

            String motionPart = reading.motion().isEmpty() ? "已驻车" : reading.motion();
            String tapModePart = draftRearConfirmMode.label;
            String rearSubtitle = draftMinimalMeta ? tapModePart : (motionPart + " · " + tapModePart);
            float refR = 8.0f * d;
            float subMaxW = Math.max(44f * d, fullAvailW - refR * 2f - 7f * d);
            List<XiaomiRearEnvironmentModel.CarouselFrame> studioFrames =
                    XiaomiRearEnvironmentModel.buildTopCarouselFrames(
                            rearSubtitle, previewEnvSpec, LocalDate.now(), false, 0xB8FFFFFF);
            // In studio draft preview, immediately showcase the selected date/weather frame when enabled
            int studioShowcaseIdx = !previewEnvSpec.visible()
                    ? 0
                    : (previewEnvSpec.hasWeatherLine() && !draftRearShowLunar ? 2 : 1);
            XiaomiRearEnvironmentModel.CarouselFrame studioFrame =
                    studioShowcaseIdx < studioFrames.size()
                            ? studioFrames.get(studioShowcaseIdx)
                            : studioFrames.get(0);
            float subW = XiaomiRearEnvironmentRenderer.drawCarouselSubtitleLine(
                    canvas, paint, textPaint, studioFrame, safeLeft, subBaseY,
                    subMaxW, 9.5f * d, 8.0f * d, false, 0xB8FFFFFF, d);

            float refCx = Math.min(safeRight - refR, safeLeft + subW + 5f * d + refR);
            float refCy = subBaseY - 3.1f * d;
            if (draftRearShowButtonBg) {
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x24FFFFFF);
                canvas.drawCircle(refCx, refCy, refR, paint);
            }
            Drawable refDrawable = getContext().getDrawable(R.drawable.ic_rear_refresh);
            if (refDrawable != null) {
                Drawable copy = refDrawable.mutate();
                copy.setColorFilter(new PorterDuffColorFilter(0xE6FFFFFF, PorterDuff.Mode.SRC_IN));
                int half = Math.round(5.0f * d);
                int cx = Math.round(refCx);
                int cy = Math.round(refCy);
                copy.setBounds(cx - half, cy - half, cx + half, cy + half);
                copy.draw(canvas);
            }

            // 4. Bottom 4 Borderless, Caption-Free Pure-Icon Capsules
            List<PhoneCockpitCard.TileModel> slots = resolveDraftRearDisplaySlots();
            XiaomiRearCardController rearCtrl = app.xiaomiRearCard();
            Map<String, Bitmap> officialIcons = rearCtrl == null
                    ? Map.of()
                    : rearCtrl.currentPreviewOfficialControlIcons();
            boolean modelArmed = !app.brand.readOnly();

            int slotCount = XiaomiRearScreenModel.MAX_QUICK_SLOTS;
            float gap = 4.6f * d;
            float slotW = ((safeRight - safeLeft) - gap * (slotCount - 1)) / slotCount;
            float btnRadius = 12.5f * d;
            WearDialStudioModel.HotspotTarget[] slotTargets = {
                    WearDialStudioModel.HotspotTarget.REAR_SLOT_0,
                    WearDialStudioModel.HotspotTarget.REAR_SLOT_1,
                    WearDialStudioModel.HotspotTarget.REAR_SLOT_2,
                    WearDialStudioModel.HotspotTarget.REAR_SLOT_3
            };

            for (int i = 0; i < slotCount; i++) {
                float sl = safeLeft + i * (slotW + gap);
                rect.set(sl, btnTop, sl + slotW, safeBottom);
                PhoneCockpitCard.TileModel tile = i < slots.size() ? slots.get(i) : null;
                XiaomiRearScreenModel.SlotVisualState state =
                        XiaomiRearScreenModel.resolveSlotVisualState(tile, modelArmed, false);

                if (draftRearShowButtonBg) {
                    paint.setShader(null);
                    paint.setStyle(Paint.Style.FILL);
                    if (state == XiaomiRearScreenModel.SlotVisualState.ACTIVE) {
                        paint.setColor(0xFFFFFFFF);
                        paint.setAlpha(255);
                        paint.setShader(new LinearGradient(
                                sl, btnTop, sl, safeBottom, 0xEC2B86FF, 0xD9105BE0, Shader.TileMode.CLAMP));
                    } else if (state == XiaomiRearScreenModel.SlotVisualState.DISABLED) {
                        paint.setColor(0x12FFFFFF);
                    } else {
                        paint.setColor(0xFFFFFFFF);
                        paint.setAlpha(255);
                        paint.setShader(new LinearGradient(
                                sl, btnTop, sl, safeBottom, 0x29FFFFFF, 0x1BFFFFFF, Shader.TileMode.CLAMP));
                    }
                    canvas.drawRoundRect(rect, btnRadius, btnRadius, paint);
                    paint.setShader(null);
                }

                if (state == XiaomiRearScreenModel.SlotVisualState.ACTIVE) {
                    paint.setColor(0xFF6EE7B7);
                    canvas.drawCircle(rect.right - 5f * d, rect.top + 5f * d, 1.8f * d, paint);
                }

                Bitmap slotIcon = (tile != null && rearCtrl != null)
                        ? rearCtrl.renderSlotIconBitmap(tile, officialIcons, state, draftRearShowButtonLabels, false)
                        : null;

                if (slotIcon != null && !slotIcon.isRecycled()) {
                    float iconSide = draftRearShowButtonLabels
                            ? Math.min(25.5f * d, btnH * 0.78f)
                            : Math.min(18.0f * d, btnH * 0.54f);
                    float ix = rect.centerX() - iconSide * 0.5f;
                    float iy = rect.centerY() - iconSide * 0.5f;
                    rearSubRect.set(ix, iy, ix + iconSide, iy + iconSide);
                    bitmapPaint.setAlpha(255);
                    canvas.drawBitmap(slotIcon, null, rearSubRect, bitmapPaint);
                } else {
                    drawRearCenteredAutoText(
                            canvas, "+", rect.centerX(),
                            rect.centerY() + 3.5f * d, slotW - 4f * d, 12f * d, 9.5f * d, 0x66FFFFFF);
                }
                registerHotspot(rect.left, rect.top, rect.right, rect.bottom, slotTargets[i]);
            }
        }

        private void drawRearCameraLens(Canvas canvas, float cx, float cy, float r, float d) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF06090F);
            canvas.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.1f * d);
            paint.setColor(0x3694A3B8);
            canvas.drawCircle(cx, cy, r * 0.96f, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF0D1526);
            canvas.drawCircle(cx, cy, r * 0.62f, paint);
            paint.setColor(0xFF16274C);
            canvas.drawCircle(cx, cy, r * 0.34f, paint);
            paint.setColor(0x6693C5FD);
            canvas.drawCircle(cx - r * 0.12f, cy - r * 0.12f, r * 0.10f, paint);
        }

        private float drawRearAutoSizedText(
                Canvas canvas,
                String text,
                float x,
                float baselineY,
                float maxWidth,
                float maxSizePx,
                float minSizePx,
                boolean bold,
                int color) {
            if (text == null || text.isEmpty()) return 0f;
            textPaint.setTypeface(bold ? Typeface.create(Typeface.DEFAULT, Typeface.BOLD) : Typeface.DEFAULT);
            textPaint.setColor(color);
            textPaint.setTextAlign(Paint.Align.LEFT);
            float size = maxSizePx;
            textPaint.setTextSize(size);
            while (size > minSizePx && textPaint.measureText(text) > maxWidth) {
                size -= 0.75f;
                textPaint.setTextSize(Math.max(minSizePx, size));
            }
            String drawn = ellipsizeRearText(text, textPaint, maxWidth);
            canvas.drawText(drawn, x, baselineY, textPaint);
            return textPaint.measureText(drawn);
        }

        private void drawRearCenteredAutoText(
                Canvas canvas,
                String text,
                float centerX,
                float baselineY,
                float maxWidth,
                float maxSizePx,
                float minSizePx,
                int color) {
            if (text == null || text.isEmpty()) return;
            textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            textPaint.setColor(color);
            textPaint.setTextAlign(Paint.Align.LEFT);
            float size = maxSizePx;
            textPaint.setTextSize(size);
            while (size > minSizePx && textPaint.measureText(text) > maxWidth) {
                size -= 0.5f;
                textPaint.setTextSize(Math.max(minSizePx, size));
            }
            String clipped = ellipsizeRearText(text, textPaint, maxWidth);
            float tw = textPaint.measureText(clipped);
            canvas.drawText(clipped, centerX - tw * 0.5f, baselineY, textPaint);
        }

        private String ellipsizeRearText(String text, Paint p, float maxWidth) {
            if (text == null || text.isEmpty() || maxWidth <= 0f) return "";
            if (p.measureText(text) <= maxWidth) return text;
            CharSequence clipped = TextUtils.ellipsize(
                    text, new android.text.TextPaint(p), maxWidth, TextUtils.TruncateAt.END);
            return clipped.toString();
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
            float padX = 11 * d;
            float padY = 7 * d;
            float left = padX;
            float top = padY;
            float right = w - padX;
            float bottom = h - padY;
            float cardW = right - left;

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
            float cursorY = top + 8 * d;

            // 1. Header Row (Vehicle Title + Refresh Capsule + Hex Icon)
            String displayTitle = resolvePreviewDisplayTitle();
            if (draftShowTitle) {
                textPaint.setColor(inkColor);
                textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                textPaint.setTextSize(10.5f * d * Math.min(1.08f, scale));
                textPaint.setTextAlign(Paint.Align.LEFT);
                String clippedTitle = displayTitle.length() > 12
                        ? displayTitle.substring(0, 11) + "…" : displayTitle;
                paint.setColor(accentColor);
                canvas.drawCircle(innerL + 2.5f * d, cursorY + 5.2f * d, 2.3f * d, paint);
                canvas.drawText(clippedTitle, innerL + 8 * d, cursorY + 8.5f * d, textPaint);
            }
            registerHotspot(innerL, top, innerL + (innerR - innerL) * 0.56f, cursorY + 15 * d,
                    WearDialStudioModel.HotspotTarget.VEHICLE_NAME);

            // Mini MIUIX refresh capsule + safe gap + [⬡] button on right
            rect.set(innerR - 54 * d, cursorY + 0.5f * d, innerR - 14 * d, cursorY + 11.5f * d);
            paint.setColor(dayBackdrop ? 0x160F2538 : 0x26FFFFFF);
            canvas.drawRoundRect(rect, 5.5f * d, 5.5f * d, paint);
            textPaint.setColor(mutedColor);
            textPaint.setTypeface(Typeface.DEFAULT);
            textPaint.setTextSize(6.8f * d);
            textPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("↻ 实时", rect.centerX(), cursorY + 8.4f * d, textPaint);

            paint.setColor(dayBackdrop ? 0x160F2538 : 0x26FFFFFF);
            canvas.drawCircle(innerR - 5.5f * d, cursorY + 6f * d, 5.5f * d, paint);

            cursorY += draftShowTitle ? 15 * d : 11 * d;

            // 2. Bottom Control Tiles Geometry
            List<String> btns = cockpitPreviewButtonLabels();
            int shownBtns = Math.min(6, btns.size());
            int cols = (shownBtns == 3 || shownBtns >= 5) ? 3 : (shownBtns == 1 ? 1 : 2);
            int rows = shownBtns == 0 ? 0 : ((shownBtns + cols - 1) / cols);
            float btnH = rows >= 2 ? 16.5f * d : 19.5f * d;
            float btnGap = 4 * d;
            float gridH = rows == 0 ? 0 : (rows * btnH + (rows - 1) * btnGap);
            float gridTop = bottom - 7.5f * d - gridH;

            // 3. Middle Hero Numeral + Energy Bars + Car Stage
            float midBottom = gridTop - 5 * d;
            float midH = Math.max(24 * d, midBottom - cursorY);
            if (showCar) {
                float leftZoneW = (innerR - innerL) * 0.50f;
                float heroSize = Math.min(21.5f * d * scale, midH * 0.55f);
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
                registerHotspot(innerL, cursorY, innerL + leftZoneW, midBottom,
                        WearDialStudioModel.HotspotTarget.HERO_METRIC);

                float carBoxW = (innerR - innerL) * 0.48f;
                float carBoxH = Math.max(22 * d, midH - 2 * d);
                float fit = Math.min(carBoxW / carBmp.getWidth(), carBoxH / carBmp.getHeight());
                float dw = carBmp.getWidth() * fit;
                float dh = carBmp.getHeight() * fit;
                float carCx = innerR - carBoxW / 2f;
                float carCy = cursorY + midH / 2f;
                rect.set(carCx - dw / 2f, carCy - dh / 2f, carCx + dw / 2f, carCy + dh / 2f);
                canvas.drawBitmap(carBmp, null, rect, bitmapPaint);
                registerHotspot(innerR - carBoxW, cursorY, innerR, midBottom,
                        WearDialStudioModel.HotspotTarget.CAR_IMAGE);
            } else {
                float cx = (left + right) / 2f;
                float heroSize = Math.min(25f * d * scale, midH * 0.60f);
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
                registerHotspot(innerL, cursorY, innerR - 46 * d, midBottom,
                        WearDialStudioModel.HotspotTarget.HERO_METRIC);

                // Subtle "[+ 车图]" chip on right so user can still tap to re-enable car artwork
                rect.set(innerR - 42 * d, cursorY + 4 * d, innerR, cursorY + 18 * d);
                paint.setColor(dayBackdrop ? 0x140F2538 : 0x22FFFFFF);
                canvas.drawRoundRect(rect, 7 * d, 7 * d, paint);
                textPaint.setColor(mutedColor);
                textPaint.setTypeface(Typeface.DEFAULT);
                textPaint.setTextSize(7f * d);
                textPaint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText("+ 车图", rect.centerX(), rect.centerY() + 2.5f * d, textPaint);
                registerHotspot(rect.left - 4 * d, rect.top - 4 * d, rect.right + 4 * d, rect.bottom + 4 * d,
                        WearDialStudioModel.HotspotTarget.CAR_IMAGE);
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
            if (shownBtns > 0) {
                registerHotspot(innerL, gridTop - 2 * d, innerR, bottom,
                        WearDialStudioModel.HotspotTarget.CONTROL_SLOTS);
            }
        }

        private void drawDualScreenWearablePreview(
                Canvas canvas,
                float w,
                float h,
                float d,
                boolean dayBackdrop,
                PreviewReading reading,
                Bitmap previewCarBmp,
                boolean showCar) {
            WearDialStudioModel.DualScreenPreviewSpec spec =
                    WearDialStudioModel.compileDualScreenPreviewSpec(
                            app.brand,
                            draftOrder,
                            draftHidden,
                            draftLabels,
                            liveControls,
                            app.wearDeviceMode(),
                            wearableBezel,
                            draftBandTwoPage,
                            showCar,
                            draftShowBars,
                            draftRingStyle,
                            draftRoundLayout,
                            draftSquareStyle,
                            draftSquareLayout,
                            draftRectStyle,
                            draftRectCarView,
                            draftCapsuleStyle,
                            draftCapsuleCarView);

            float badgeHeaderH = 18 * d;
            float bezelAreaTop = 5 * d + badgeHeaderH;
            float bezelAreaBottom = h - 6 * d;
            float availH = Math.max(80 * d, bezelAreaBottom - bezelAreaTop);
            float centerGap = 20 * d;
            float maxSingleW = (w - 22 * d - centerGap) / 2f;

            float aspect = switch (wearableBezel) {
                case SQUARE -> 0.90f;
                case RECT -> 0.68f;
                case CAPSULE -> 0.48f;
                default -> 1.0f;
            };
            float bezelH = availH;
            float bezelW = bezelH * aspect;
            if (bezelW > maxSingleW) {
                bezelW = maxSingleW;
                bezelH = bezelW / aspect;
            }
            float bezelRadius = switch (wearableBezel) {
                case SQUARE -> bezelW * 0.22f;
                case RECT -> bezelW * 0.25f;
                case CAPSULE -> bezelW / 2f;
                default -> Math.min(bezelW, bezelH) / 2f;
            };

            float totalSpanW = bezelW * 2f + centerGap;
            float left1 = (w - totalSpanW) / 2f;
            float left2 = left1 + bezelW + centerGap;
            float bezelTop = bezelAreaTop + (availH - bezelH) / 2f;
            float bezelBottom = bezelTop + bezelH;

            // Top Screen 1 & Screen 2 page badges
            drawScreenBadge(canvas, left1 + bezelW / 2f, 5 * d + 11 * d, "① " + spec.screen1Title(), true, dayBackdrop, d);
            drawScreenBadge(canvas, left2 + bezelW / 2f, 5 * d + 11 * d, "② " + spec.screen2Title(), false, dayBackdrop, d);

            // Center swipe relationship glyph (↕)
            float midX = left1 + bezelW + centerGap / 2f;
            float midY = (bezelTop + bezelBottom) / 2f;
            drawCenterSwipeIndicator(canvas, midX, midY, spec.twoPageLayout(), dayBackdrop, d);

            // Render Screen 1 (Left Bezel: Vehicle Telemetry & Car Main Screen)
            drawWearableScreen1(
                    canvas, left1, bezelTop, left1 + bezelW, bezelBottom, bezelRadius,
                    d, reading, previewCarBmp, showCar, spec);

            // Render Screen 2 (Right Bezel: Dedicated Vehicle Control Secondary Screen)
            drawWearableScreen2(
                    canvas, left2, bezelTop, left2 + bezelW, bezelBottom, bezelRadius,
                    d, spec);
        }

        private void drawScreenBadge(
                Canvas canvas,
                float cx,
                float baselineY,
                String text,
                boolean primary,
                boolean dayBackdrop,
                float d) {
            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            textPaint.setTextSize(8.8f * d);
            textPaint.setTextAlign(Paint.Align.CENTER);
            float tw = textPaint.measureText(text);
            rect.set(cx - tw / 2f - 6 * d, baselineY - 9.5f * d, cx + tw / 2f + 6 * d, baselineY + 3.2f * d);
            paint.setStyle(Paint.Style.FILL);
            if (primary) {
                paint.setColor(dayBackdrop ? 0x22256FF0 : 0x334D94FF);
            } else {
                paint.setColor(dayBackdrop ? 0x1611141C : 0x24FFFFFF);
            }
            canvas.drawRoundRect(rect, 6.5f * d, 6.5f * d, paint);
            textPaint.setColor(primary
                    ? (dayBackdrop ? MiuixUiPrimitives.HYPER_BLUE_DAY : 0xFF8AB8FF)
                    : (dayBackdrop ? MiuixUiPrimitives.LIGHT_MUTED : 0xFFB8C7DC));
            canvas.drawText(text, cx, baselineY, textPaint);
        }

        private void drawCenterSwipeIndicator(
                Canvas canvas,
                float cx,
                float cy,
                boolean twoPage,
                boolean dayBackdrop,
                float d) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.3f * d);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(dayBackdrop ? 0x665B6577 : 0x779FB4C9);
            arrowPath.reset();
            arrowPath.moveTo(cx, cy - 6.5f * d);
            arrowPath.lineTo(cx, cy + 6.5f * d);
            if (twoPage) {
                arrowPath.moveTo(cx - 2.6f * d, cy - 3.8f * d);
                arrowPath.lineTo(cx, cy - 6.5f * d);
                arrowPath.lineTo(cx + 2.6f * d, cy - 3.8f * d);
            }
            arrowPath.moveTo(cx - 2.6f * d, cy + 3.8f * d);
            arrowPath.lineTo(cx, cy + 6.5f * d);
            arrowPath.lineTo(cx + 2.6f * d, cy + 3.8f * d);
            canvas.drawPath(arrowPath, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        private void drawBezelFrame(Canvas canvas, float left, float top, float right, float bottom, float radius, float d) {
            rect.set(left, top, right, bottom);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF0B1320);
            canvas.drawRoundRect(rect, radius, radius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.8f * d);
            paint.setColor(0xFF38506B);
            canvas.drawRoundRect(rect, radius, radius, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        private void drawVerticalPagerDots(Canvas canvas, float right, float cy, boolean firstActive, float d) {
            float dotX = right - 4.2f * d;
            paint.setColor(firstActive ? MiuixUiPrimitives.HYPER_BLUE_DARK : 0x559FB4C9);
            rect.set(dotX - 1.3f * d, cy - 6.5f * d, dotX + 1.3f * d, cy - (firstActive ? 0.8f * d : 3.6f * d));
            canvas.drawRoundRect(rect, 1.3f * d, 1.3f * d, paint);

            paint.setColor(!firstActive ? MiuixUiPrimitives.HYPER_BLUE_DARK : 0x559FB4C9);
            rect.set(dotX - 1.3f * d, cy + (!firstActive ? 0.8f * d : 3.6f * d), dotX + 1.3f * d, cy + 6.5f * d);
            canvas.drawRoundRect(rect, 1.3f * d, 1.3f * d, paint);
        }

        private void drawWearableScreen1(
                Canvas canvas,
                float left,
                float top,
                float right,
                float bottom,
                float radius,
                float d,
                PreviewReading reading,
                Bitmap previewCarBmp,
                boolean showCar,
                WearDialStudioModel.DualScreenPreviewSpec spec) {
            drawBezelFrame(canvas, left, top, right, bottom, radius, d);
            float bezelW = right - left;
            float bezelH = bottom - top;
            float cx = (left + right) / 2f;
            float cy = (top + bottom) / 2f;
            boolean round = wearableBezel == WearDialStudioModel.PreviewFrame.ROUND;
            boolean square = wearableBezel == WearDialStudioModel.PreviewFrame.SQUARE;
            boolean rectBand = wearableBezel == WearDialStudioModel.PreviewFrame.RECT;
            boolean capsule = wearableBezel == WearDialStudioModel.PreviewFrame.CAPSULE;
            boolean band = rectBand || capsule;
            WearDialConfig.BandStyle activeBandStyle = capsule ? draftCapsuleStyle : draftRectStyle;
            WearDialConfig.BandCarView activeBandCarView = capsule ? draftCapsuleCarView : draftRectCarView;
            boolean outerRingOn = round && draftRingStyle.isEnabled();
            boolean squareGaugeOn = spec.twoPageLayout() && square && draftSquareStyle.isEnabled();
            boolean bandGaugeOn = spec.twoPageLayout() && band && activeBandStyle.isEnabled();
            boolean anyGaugeOn = outerRingOn || squareGaugeOn || bandGaugeOn;
            boolean orbitalDock = round && draftRoundLayout == WearDialConfig.RoundLayout.ORBITAL_DOCK;
            boolean squareBento = square && draftSquareLayout == WearDialConfig.SquareLayout.BENTO_2X2;
            boolean squareHud = square && draftSquareLayout == WearDialConfig.SquareLayout.HUD_DOCK;
            boolean sidePillar = bandGaugeOn && activeBandStyle == WearDialConfig.BandStyle.SIDE_PILLAR;
            float scale = draftScale.factor;

            if (outerRingOn) {
                drawCircularOuterRing(canvas, left, top, right, bottom, d, reading.ring());
            } else if (squareGaugeOn) {
                drawSquarePerimeterGauge(canvas, left, top, right, bottom, radius, d, reading.ring());
            } else if (bandGaugeOn) {
                drawBandPerimeterGauge(canvas, left, top, right, bottom, radius, capsule, activeBandStyle, d, reading.ring());
            }

            float ringInsetTop = outerRingOn ? 6.5f * d
                    : (squareGaugeOn ? 4.5f * d
                    : (bandGaugeOn && (activeBandStyle == WearDialConfig.BandStyle.CROWN_ARC
                            || activeBandStyle == WearDialConfig.BandStyle.PERIMETER_RING) ? 6.8f * d : 0f));
            float innerPadX = outerRingOn ? 8 * d : ((squareGaugeOn || bandGaugeOn) ? 8.0f * d : 4 * d);

            // Classic rect/square two-page mode without perimeter gauge puts vehicle title top-left & status top-right;
            // whenever any perimeter gauge (Crown Arc / Twin Rail / Squircle Halo / Side Pillar) is enabled, center both 1:1 with Vela!
            boolean classicTopLeftTitle = !anyGaugeOn && (rectBand || square) && spec.twoPageLayout();
            WearDialConfig.RingTelemetry ringTel = reading.ring();
            boolean ringCharging = anyGaugeOn && ringTel != null
                    && ringTel.state() == WearDialConfig.RingState.CHARGING;
            boolean ringLow = anyGaugeOn && ringTel != null
                    && (ringTel.state() == WearDialConfig.RingState.LOW || ringTel.primaryLow());
            paint.setColor(ringLow ? 0xFFF59E0B : (ringCharging ? 0xFF10B981 : 0xFF4EE0B5));

            float cursorY;
            if (classicTopLeftTitle) {
                float rowY = top + 10.5f * d;
                if (draftShowTitle) {
                    textPaint.setColor(0xFFE6F0FA);
                    textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                    textPaint.setTextSize(8.8f * d * Math.min(1.12f, scale));
                    textPaint.setTextAlign(Paint.Align.LEFT);
                    String displayTitle = resolvePreviewDisplayTitle();
                    String title = displayTitle.length() > 6
                            ? displayTitle.substring(0, 5) + "…" : displayTitle;
                    canvas.drawText(title, left + 6.5f * d, rowY + 3.0f * d, textPaint);
                }
                registerHotspot(left + 4 * d, top + 2 * d, cx + 6 * d, rowY + 7 * d,
                        WearDialStudioModel.HotspotTarget.VEHICLE_NAME);
                canvas.drawCircle(right - 22.5f * d, rowY, 1.7f * d, paint);
                textPaint.setColor(0xFFD6E4F2);
                textPaint.setTypeface(Typeface.DEFAULT);
                textPaint.setTextSize(5.6f * d);
                textPaint.setTextAlign(Paint.Align.RIGHT);
                canvas.drawText("已连接", right - 5.5f * d, rowY + 2.0f * d, textPaint);
                cursorY = top + 19.5f * d;
            } else {
                float statusY = top + ringInsetTop + (round ? 10.5f * d : 8.2f * d);
                boolean showStatusText = !capsule;
                canvas.drawCircle(cx - (showStatusText ? 12.5f * d : 0), statusY, 1.8f * d, paint);
                if (showStatusText) {
                    textPaint.setColor(ringLow ? 0xFFFBBF24 : (ringCharging ? 0xFF6EE7B7 : 0xFFD6E4F2));
                    textPaint.setTypeface(Typeface.DEFAULT);
                    textPaint.setTextSize(6.0f * d);
                    textPaint.setTextAlign(Paint.Align.LEFT);
                    canvas.drawText("已连接", cx - 8.8f * d, statusY + 2.1f * d, textPaint);
                }

                cursorY = top + ringInsetTop + (round ? 15.0f * d : 12.2f * d);
                if (draftShowTitle) {
                    textPaint.setColor(0xFFE6F0FA);
                    textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                    textPaint.setTextSize((capsule ? 8.2f : (outerRingOn ? 8.0f : 8.6f)) * d * Math.min(1.14f, scale));
                    textPaint.setTextAlign(Paint.Align.CENTER);
                    String displayTitle = resolvePreviewDisplayTitle();
                    int maxChars = capsule ? 5 : (outerRingOn ? 7 : 8);
                    String title = displayTitle.length() > maxChars
                            ? displayTitle.substring(0, maxChars - 1) + "…" : displayTitle;
                    canvas.drawText(title, cx, cursorY + 7.2f * d, textPaint);
                    registerHotspot(left + innerPadX, top + ringInsetTop, right - innerPadX, cursorY + 10.8f * d,
                            WearDialStudioModel.HotspotTarget.VEHICLE_NAME);
                    cursorY += (capsule ? 10.8f : (outerRingOn ? 11.2f : 12.0f)) * d;
                } else {
                    registerHotspot(left + innerPadX + 2 * d, top + ringInsetTop, right - innerPadX - 2 * d, cursorY + 5 * d,
                            WearDialStudioModel.HotspotTarget.VEHICLE_NAME);
                    cursorY += orbitalDock ? 7.5f * d : 3 * d;
                }
            }

            float heroStartTop = cursorY;
            float baseHeroDp = showCar
                    ? (capsule ? 15.2f : (outerRingOn ? 15.5f : ((bandGaugeOn || squareGaugeOn) ? 16.2f : 17.5f)))
                    : (capsule ? 18.6f : (orbitalDock ? 20.5f : (outerRingOn ? 19.5f : 21.5f)));
            textPaint.setColor(Color.WHITE);
            textPaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            textPaint.setTextSize(baseHeroDp * d * scale);
            textPaint.setTextAlign(Paint.Align.CENTER);
            float heroBaseline = cursorY + baseHeroDp * 0.88f * d * scale;
            canvas.drawText(reading.heroNum() + reading.heroUnit(), cx, heroBaseline, textPaint);
            cursorY = heroBaseline + 3.0f * d;

            boolean crownDualSplitPills = bandGaugeOn
                    && activeBandStyle == WearDialConfig.BandStyle.CROWN_ARC
                    && ringTel != null
                    && ringTel.hasSecondary()
                    && !ringTel.primaryEstimated()
                    && !ringTel.secondaryEstimated();
            boolean hasAnyExactRingPct = ringTel == null
                    || !ringTel.primaryEstimated()
                    || (ringTel.hasSecondary() && !ringTel.secondaryEstimated());
            if ((bandGaugeOn || squareGaugeOn) && hasAnyExactRingPct && !(sidePillar && !showCar)) {
                if (crownDualSplitPills) {
                    cursorY = drawSingleChannelEnergyPill(
                            canvas, cx, cursorY, bezelW - innerPadX * 1.4f, capsule, d, ringTel, false);
                } else {
                    cursorY = drawHighContrastEnergyPill(
                            canvas, cx, cursorY, bezelW - innerPadX * 1.4f, capsule, d, ringTel);
                }
            }

            if (draftShowBars && (!reading.evText().isEmpty() || !reading.fuelText().isEmpty())) {
                boolean dual = !reading.evText().isEmpty() && !reading.fuelText().isEmpty() && !capsule;
                float barTotalW = bezelW - (round ? (outerRingOn ? 36 * d : 28 * d) : 16 * d);
                if (dual) {
                    float eachW = (barTotalW - 4 * d) / 2f;
                    drawMiniBar(canvas, cx - 2 * d - eachW, cursorY, eachW, reading.evPct(), 0xFF6FE7A5, false, d);
                    drawMiniBar(canvas, cx + 2 * d, cursorY, eachW, reading.fuelPct(), 0xFF74B7FF, false, d);
                } else {
                    int pct = !reading.evText().isEmpty() ? reading.evPct() : reading.fuelPct();
                    int color = !reading.evText().isEmpty() ? 0xFF6FE7A5 : 0xFF74B7FF;
                    drawMiniBar(canvas, cx - barTotalW / 2f, cursorY, barTotalW, pct, color, false, d);
                }
                cursorY += 6.5f * d;
            }
            registerHotspot(left + innerPadX, heroStartTop, right - innerPadX, cursorY + 2 * d,
                    WearDialStudioModel.HotspotTarget.HERO_METRIC);

            List<String> quickBtns = spec.screen1QuickButtons();
            if (orbitalDock && !quickBtns.isEmpty()) {
                drawOrbitalDockButtons(canvas, cx, cy, Math.min(bezelW, bezelH) / 2f, quickBtns, d);
                registerHotspot(left + innerPadX, bottom - 34 * d, right - innerPadX, bottom - 4 * d,
                        WearDialStudioModel.HotspotTarget.CONTROL_SLOTS);
            } else if (squareBento && !quickBtns.isEmpty()) {
                // Square Watch 2x2 Frosted Glass Bento Layout (+ compact car strip above if showCar)
                float padX = (squareGaugeOn ? 9.5f : 7.0f) * d;
                float padBot = (squareGaugeOn ? 9.0f : 6.5f) * d;
                float gap = 3.0f * d;
                float gridW = bezelW - padX * 2f;
                int shown = Math.min(4, quickBtns.size());
                int rows = shown <= 2 ? 1 : 2;
                float cellH = rows == 2 ? 14.2f * d : 16.5f * d;
                float bentoH = rows * cellH + (rows - 1) * gap;
                float bentoTop = bottom - padBot - bentoH;

                if (showCar && bentoTop - cursorY >= 13 * d) {
                    float carW = gridW * 0.84f;
                    float carH = bentoTop - cursorY - 2.5f * d;
                    float fit = Math.min(carW / previewCarBmp.getWidth(), carH / previewCarBmp.getHeight());
                    float dw = previewCarBmp.getWidth() * fit;
                    float dh = previewCarBmp.getHeight() * fit;
                    rect.set(cx - dw / 2f, cursorY + (carH - dh) / 2f, cx + dw / 2f, cursorY + (carH + dh) / 2f);
                    canvas.drawBitmap(previewCarBmp, null, rect, bitmapPaint);
                    registerHotspot(left + innerPadX, cursorY, right - innerPadX, bentoTop,
                            WearDialStudioModel.HotspotTarget.CAR_IMAGE);
                }
                for (int i = 0; i < shown; i++) {
                    int rIdx = i / 2;
                    int cIdx = i % 2;
                    int colsInRow = (rIdx == rows - 1 && shown % 2 == 1) ? 1 : 2;
                    float cellW = (gridW - gap * (colsInRow - 1)) / colsInRow;
                    float bx = left + padX + cIdx * (cellW + gap);
                    float by = bentoTop + rIdx * (cellH + gap);
                    rect.set(bx, by, bx + cellW, by + cellH);
                    drawMiniButton(canvas, rect, quickBtns.get(i), i == 0, scale, d);
                }
                registerHotspot(left + innerPadX, bentoTop - 2 * d, right - innerPadX, bottom - 3 * d,
                        WearDialStudioModel.HotspotTarget.CONTROL_SLOTS);
            } else if (sidePillar && !showCar) {
                // Capsule / Narrow Band Liquid Energy Pillar Stage
                drawLiquidSidePillar(canvas, left, cursorY + 2 * d, right, bottom - 12 * d, capsule, d, reading.ring());
                registerHotspot(left + 4 * d, cursorY, right - 4 * d, bottom - 10 * d,
                        WearDialStudioModel.HotspotTarget.OUTER_RING);
            } else {
                float footerBottomReserve = spec.twoPageLayout()
                        ? (round ? (outerRingOn ? 16 * d : 13 * d)
                        : (crownDualSplitPills ? (capsule ? 18.0f * d : 19.5f * d)
                        : ((squareGaugeOn || bandGaugeOn) ? 13.5f * d : 11 * d)))
                        : (outerRingOn ? 11 * d : 7 * d);
                if (squareHud) {
                    footerBottomReserve = squareGaugeOn ? 9.5f * d : 7.0f * d;
                }
                float quickAreaH = quickBtns.isEmpty() ? 0f : (squareHud ? 14.5f * d : 14 * d);
                float quickStartY = bottom - footerBottomReserve - quickAreaH;

                Bitmap activeCarBmp = (band && activeBandCarView == WearDialConfig.BandCarView.HEADLIGHT_CROP && showCar)
                        ? ensureHeadlightCropBitmap(previewCarBmp)
                        : previewCarBmp;

                if (showCar && activeCarBmp != null && quickStartY - cursorY >= 13 * d) {
                    boolean headlightZoom = band && activeBandCarView == WearDialConfig.BandCarView.HEADLIGHT_CROP;
                    float carW = bezelW * (round
                            ? (outerRingOn ? 0.64f : 0.72f)
                            : (headlightZoom ? (capsule ? 0.90f : 0.86f)
                            : (squareHud ? 0.84f : (bandGaugeOn ? 0.74f : 0.80f))));
                    float carH = Math.min(quickStartY - cursorY - 2 * d,
                            squareHud ? 42 * d : (spec.twoPageLayout() ? (outerRingOn ? 32 * d : 38 * d) : 22 * d));
                    float carY = cursorY + (quickStartY - cursorY - carH) / 2f;
                    if (band && activeBandCarView == WearDialConfig.BandCarView.TOPDOWN_AERO) {
                        paint.setStyle(Paint.Style.STROKE);
                        paint.setStrokeWidth(0.9f * d);
                        paint.setColor(0x44599CFF);
                        rect.set(cx - carW * 0.48f, carY + 2 * d, cx + carW * 0.48f, carY + carH - 2 * d);
                        canvas.drawRoundRect(rect, 6 * d, 6 * d, paint);
                        paint.setStyle(Paint.Style.FILL);
                    }
                    float fit = Math.min(carW / activeCarBmp.getWidth(), carH / activeCarBmp.getHeight());
                    float dw = activeCarBmp.getWidth() * fit;
                    float dh = activeCarBmp.getHeight() * fit;
                    rect.set(cx - dw / 2f, carY + (carH - dh) / 2f, cx + dw / 2f, carY + (carH + dh) / 2f);
                    canvas.drawBitmap(activeCarBmp, null, rect, bitmapPaint);
                    registerHotspot(left + innerPadX, cursorY, right - innerPadX, quickStartY,
                            WearDialStudioModel.HotspotTarget.CAR_IMAGE);
                } else if (!showCar && wearableSupportsCarImage()) {
                    float pillY = cursorY + Math.max(2 * d, (quickStartY - cursorY - 10.5f * d) / 2f);
                    if (quickStartY - cursorY >= 12.5f * d) {
                        rect.set(cx - 15 * d, pillY, cx + 15 * d, pillY + 10.0f * d);
                        paint.setColor(0x2838506B);
                        canvas.drawRoundRect(rect, 5 * d, 5 * d, paint);
                        textPaint.setColor(0xFF8CA4BE);
                        textPaint.setTypeface(Typeface.DEFAULT);
                        textPaint.setTextSize(6.0f * d);
                        textPaint.setTextAlign(Paint.Align.CENTER);
                        canvas.drawText("+ 车图", cx, rect.centerY() + 2.1f * d, textPaint);
                        registerHotspot(left + innerPadX, pillY - 2 * d, right - innerPadX, pillY + 12 * d,
                                WearDialStudioModel.HotspotTarget.CAR_IMAGE);
                    }
                }

                if (!quickBtns.isEmpty()) {
                    if (capsule) {
                        float gridPad = 5.5f * d;
                        float pillH = 15.0f * d;
                        float pillTop = Math.max(cursorY + 2 * d, bottom - footerBottomReserve - pillH);
                        rect.set(left + gridPad, pillTop, right - gridPad, pillTop + pillH);
                        WearDialStudioModel.CapsuleControlLayoutSpec quickSpec =
                                WearDialStudioModel.resolveCapsuleControlLayout(1, pillH, d);
                        drawCapsuleStadiumButton(canvas, rect, quickSpec, quickBtns.get(0), true, scale, d);
                    } else {
                        float gridPad = round ? (outerRingOn ? 18 * d : 14 * d)
                                : ((squareGaugeOn || bandGaugeOn) ? 9.5f * d : 8 * d);
                        float gridW = bezelW - gridPad * 2f;
                        float gap = 3 * d;
                        int cols = Math.min(3, quickBtns.size());
                        float cellW = (gridW - gap * (cols - 1)) / cols;
                        for (int i = 0; i < cols; i++) {
                            float bx = left + gridPad + i * (cellW + gap);
                            rect.set(bx, quickStartY, bx + cellW, quickStartY + 12.5f * d);
                            drawMiniButton(canvas, rect, quickBtns.get(i), i == 0, scale, d);
                        }
                    }
                    registerHotspot(left + innerPadX, quickStartY - 2 * d, right - innerPadX, bottom - 4 * d,
                            WearDialStudioModel.HotspotTarget.CONTROL_SLOTS);
                } else if (crownDualSplitPills) {
                    float botPillH = (capsule ? 8.8f : 9.6f) * d;
                    float botPillTop = bottom - (capsule ? 6.6f : 7.4f) * d - botPillH;
                    drawSingleChannelEnergyPill(
                            canvas, cx, botPillTop, bezelW - innerPadX * 1.4f, capsule, d, ringTel, true);
                } else if (!anyGaugeOn || (outerRingOn && draftRingStyle == WearDialConfig.RingStyle.TICKS_360)) {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(1.3f * d);
                    paint.setColor(0x999FB4C9);
                    float chevronY = bottom - (anyGaugeOn ? 11.5f : (round ? 7.5f : 6.5f)) * d;
                    canvas.drawLine(cx - 3.2f * d, chevronY - 1.5f * d, cx, chevronY + 1.3f * d, paint);
                    canvas.drawLine(cx, chevronY + 1.3f * d, cx + 3.2f * d, chevronY - 1.5f * d, paint);
                    paint.setStyle(Paint.Style.FILL);
                }
            }

            if (spec.twoPageLayout() && !anyGaugeOn && !squareBento && !squareHud) {
                drawVerticalPagerDots(canvas, right, cy, true, d);
            }

            if (anyGaugeOn) {
                // Top and side outer-bezel zones jump directly to Form-Factor Gauge Card
                registerHotspot(left, top, right, top + 8 * d, WearDialStudioModel.HotspotTarget.OUTER_RING);
                registerHotspot(left, top, left + 8 * d, bottom, WearDialStudioModel.HotspotTarget.OUTER_RING);
                registerHotspot(right - 8 * d, top, right, bottom, WearDialStudioModel.HotspotTarget.OUTER_RING);
            }
        }

        private void drawCircularOuterRing(
                Canvas canvas,
                float left,
                float top,
                float right,
                float bottom,
                float d,
                WearDialConfig.RingTelemetry ring) {
            float size = Math.min(right - left, bottom - top);
            float cx = (left + right) / 2f;
            float cy = (top + bottom) / 2f;
            float inset = 5.2f * d;
            float radius = size / 2f - inset;
            if (radius <= 8 * d) return;

            int primaryPct = ring == null ? 82 : ring.primaryPct();
            int secondaryPct = (ring != null && ring.hasSecondary()) ? ring.secondaryPct() : primaryPct;
            boolean charging = ring != null && ring.state() == WearDialConfig.RingState.CHARGING;
            boolean pLow = ring != null && (ring.primaryLow() || ring.state() == WearDialConfig.RingState.LOW);
            boolean sLow = ring != null && ring.secondaryLow();
            boolean isFuel = ring != null && ring.channel() == WearDialConfig.RingChannel.FUEL;

            int primaryColor = charging ? 0xFF10B981
                    : (pLow ? 0xFFF59E0B : (isFuel ? 0xFF60A5FA : 0xFF34D399));
            int secondaryColor = charging ? 0xFF38BDF8
                    : (sLow ? 0xFFF59E0B : (ring != null && ring.hasSecondary() ? 0xFF60A5FA : primaryColor));
            int trackColor = 0x4238506B;

            rect.set(cx - radius, cy - radius, cx + radius, cy + radius);

            if (draftRingStyle == WearDialConfig.RingStyle.ARC_270) {
                float strokeW = 3.6f * d;
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeWidth(strokeW);
                paint.setColor(trackColor);
                canvas.drawArc(rect, 135f, 270f, false, paint);

                float sweep = 270f * Math.max(0.03f, primaryPct / 100f);
                paint.setColor(primaryColor);
                canvas.drawArc(rect, 135f, sweep, false, paint);
                paint.setStyle(Paint.Style.FILL);

                // Glowing endpoint bead
                double endRad = Math.toRadians(135.0 + sweep);
                float tipX = cx + (float) Math.cos(endRad) * radius;
                float tipY = cy + (float) Math.sin(endRad) * radius;
                paint.setColor(0x55FFFFFF & (primaryColor | 0xFF000000));
                canvas.drawCircle(tipX, tipY, 3.0f * d, paint);
                paint.setColor(Color.WHITE);
                canvas.drawCircle(tipX, tipY, 1.4f * d, paint);

                // Bottom 90° open notch badge: suppress when percentage was only estimated from range km
                if (ring == null || !ring.primaryEstimated()) {
                    boolean twoWheel = app.brand.isTwoWheel();
                    String badge = (charging ? "⚡" : (pLow ? "⚠" : ""))
                            + (!twoWheel && isFuel ? "油" : "")
                            + primaryPct + "%";
                    textPaint.setColor(primaryColor);
                    textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                    textPaint.setTextSize(6.6f * d);
                    textPaint.setTextAlign(Paint.Align.CENTER);
                    canvas.drawText(badge, cx, bottom - 5.5f * d, textPaint);
                }
            } else if (draftRingStyle == WearDialConfig.RingStyle.DUAL_SPLIT) {
                float strokeW = 3.4f * d;
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeWidth(strokeW);

                // Left arc (114° -> +132° up left flank) & Right arc (66° -> -132° up right flank)
                paint.setColor(trackColor);
                canvas.drawArc(rect, 114f, 132f, false, paint);
                canvas.drawArc(rect, 66f, -132f, false, paint);

                float leftSweep = 132f * Math.max(0.04f, primaryPct / 100f);
                paint.setColor(primaryColor);
                canvas.drawArc(rect, 114f, leftSweep, false, paint);

                float rightSweep = -132f * Math.max(0.04f, secondaryPct / 100f);
                paint.setColor(secondaryColor);
                canvas.drawArc(rect, 66f, rightSweep, false, paint);
                paint.setStyle(Paint.Style.FILL);

                // Bottom dual-energy mini readout: never print fabricated km-estimated % numbers
                String dualLabel = formatHonestDualSplitBadge(ring, primaryPct, secondaryPct, isFuel, app.brand.isTwoWheel());
                if (!dualLabel.isEmpty()) {
                    textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                    textPaint.setTextSize(5.8f * d);
                    textPaint.setTextAlign(Paint.Align.CENTER);
                    textPaint.setColor(0xFFB8CDE0);
                    canvas.drawText(dualLabel, cx, bottom - 5.4f * d, textPaint);
                }
            } else if (draftRingStyle == WearDialConfig.RingStyle.TICKS_360) {
                int totalTicks = 36;
                int activeTicks = primaryPct <= 0 ? 0 : Math.max(1, Math.round(totalTicks * (primaryPct / 100f)));
                float rOuter = size / 2f - 3.0f * d;
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeCap(Paint.Cap.ROUND);
                for (int i = 0; i < totalTicks; i++) {
                    boolean major = (i % 9) == 0;
                    float rInner = rOuter - (major ? 4.8f * d : 3.4f * d);
                    paint.setStrokeWidth((major ? 1.7f : 1.25f) * d);
                    paint.setColor(i < activeTicks ? primaryColor : trackColor);
                    double rad = Math.toRadians(-90.0 + i * (360.0 / totalTicks));
                    float cos = (float) Math.cos(rad);
                    float sin = (float) Math.sin(rad);
                    canvas.drawLine(cx + cos * rInner, cy + sin * rInner,
                            cx + cos * rOuter, cy + sin * rOuter, paint);
                }
                paint.setStyle(Paint.Style.FILL);
            }
        }

        private void drawSquarePerimeterGauge(
                Canvas canvas,
                float left,
                float top,
                float right,
                float bottom,
                float bezelRadius,
                float d,
                WearDialConfig.RingTelemetry ring) {
            int primaryPct = ring == null ? 82 : ring.primaryPct();
            int secondaryPct = (ring != null && ring.hasSecondary()) ? ring.secondaryPct() : primaryPct;
            boolean charging = ring != null && ring.state() == WearDialConfig.RingState.CHARGING;
            boolean pLow = ring != null && (ring.primaryLow() || ring.state() == WearDialConfig.RingState.LOW);
            boolean sLow = ring != null && ring.secondaryLow();
            boolean isFuel = ring != null && ring.channel() == WearDialConfig.RingChannel.FUEL;

            int primaryColor = charging ? 0xFF10B981
                    : (pLow ? 0xFFF59E0B : (isFuel ? 0xFF60A5FA : 0xFF34D399));
            int secondaryColor = charging ? 0xFF38BDF8
                    : (sLow ? 0xFFF59E0B : (ring != null && ring.hasSecondary() ? 0xFF60A5FA : primaryColor));
            int trackColor = 0x4238506B;

            float inset = 4.2f * d;
            float r = Math.max(8 * d, bezelRadius - inset);
            float cx = (left + right) * 0.5f;

            boolean hasDual = ring != null && ring.hasSecondary();
            if (draftSquareStyle == WearDialConfig.SquareStyle.SQUIRCLE_HALO) {
                drawRoundedPerimeterProgressRing(
                        canvas,
                        left + inset,
                        top + inset,
                        right - inset,
                        bottom - inset,
                        r,
                        false,
                        3.3f * d,
                        trackColor,
                        primaryColor,
                        secondaryColor == 0xFF60A5FA ? 0xFF38BDF8 : secondaryColor,
                        hasDual,
                        primaryPct,
                        secondaryPct,
                        d);
            } else if (draftSquareStyle == WearDialConfig.SquareStyle.DUAL_RAIL) {
                float railXPad = 5.2f * d;
                float railTop = top + Math.max(13 * d, bezelRadius * 0.72f);
                float railBot = bottom - Math.max(13 * d, bezelRadius * 0.72f);
                float railH = Math.max(16 * d, railBot - railTop);
                float strokeW = 4.6f * d;

                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeWidth(strokeW);
                paint.setColor(0x88132438);
                canvas.drawLine(left + railXPad, railTop, left + railXPad, railBot, paint);
                canvas.drawLine(right - railXPad, railTop, right - railXPad, railBot, paint);

                float leftFillH = railH * Math.max(0.06f, primaryPct / 100f);
                paint.setColor(primaryColor);
                canvas.drawLine(left + railXPad, railBot - leftFillH, left + railXPad, railBot, paint);

                float rightFillH = railH * Math.max(0.06f, secondaryPct / 100f);
                paint.setColor(secondaryColor == 0xFF60A5FA ? 0xFF38BDF8 : secondaryColor);
                canvas.drawLine(right - railXPad, railBot - rightFillH, right - railXPad, railBot, paint);
                paint.setStyle(Paint.Style.FILL);
            }
        }

        private void drawRoundedPerimeterProgressRing(
                Canvas canvas,
                float boxL,
                float boxT,
                float boxR,
                float boxB,
                float cornerR,
                boolean stadiumCapsule,
                float strokeW,
                int trackColor,
                int primaryColor,
                int secondaryColor,
                boolean hasDual,
                int primaryPct,
                int secondaryPct,
                float d) {
            float boxW = boxR - boxL;
            float boxH = boxB - boxT;
            if (boxW <= 4f || boxH <= 4f) return;
            float r = stadiumCapsule
                    ? boxW * 0.5f
                    : Math.min(cornerR, Math.min(boxW, boxH) * 0.46f);
            float cx = (boxL + boxR) * 0.5f;

            if (hasDual) {
                float[] tipPos = new float[2];
                boolean pureDome = stadiumCapsule || (boxW * 0.5f - r) <= 3.5f * d;

                // 1. Left Electric C-Ring (6 o'clock gap -> left bezel -> 12 o'clock gap)
                haloPath.reset();
                if (pureDome) {
                    float domeR = boxW * 0.5f;
                    float gapDeg = 14f;
                    rearSubRect.set(boxL, boxB - 2f * domeR, boxR, boxB);
                    haloPath.arcTo(rearSubRect, 90f + gapDeg, 90f - gapDeg, true);
                    haloPath.lineTo(boxL, boxT + domeR);
                    rearSubRect.set(boxL, boxT, boxR, boxT + 2f * domeR);
                    haloPath.arcTo(rearSubRect, 180f, 90f - gapDeg, false);
                } else {
                    float gapHalf = Math.min(5.2f * d, Math.max(2.4f * d, (boxW * 0.5f - r) * 0.30f));
                    haloPath.moveTo(cx - gapHalf, boxB);
                    haloPath.lineTo(boxL + r, boxB);
                    rearSubRect.set(boxL, boxB - 2f * r, boxL + 2f * r, boxB);
                    haloPath.arcTo(rearSubRect, 90f, 90f, false);
                    haloPath.lineTo(boxL, boxT + r);
                    rearSubRect.set(boxL, boxT, boxL + 2f * r, boxT + 2f * r);
                    haloPath.arcTo(rearSubRect, 180f, 90f, false);
                    haloPath.lineTo(cx - gapHalf, boxT);
                }
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setStrokeWidth(strokeW);
                paint.setColor(trackColor);
                canvas.drawPath(haloPath, paint);

                PathMeasure leftPm = new PathMeasure(haloPath, false);
                float leftLen = leftPm.getLength();
                if (leftLen > 0f && primaryPct > 0) {
                    float leftStop = leftLen * Math.max(0.04f, Math.min(1f, primaryPct / 100f));
                    haloSegmentPath.reset();
                    leftPm.getSegment(0f, leftStop, haloSegmentPath, true);
                    paint.setColor(primaryColor);
                    canvas.drawPath(haloSegmentPath, paint);
                    if (leftPm.getPosTan(leftStop, tipPos, null)) {
                        paint.setStyle(Paint.Style.FILL);
                        paint.setColor(Color.WHITE);
                        canvas.drawCircle(tipPos[0], tipPos[1], 1.25f * d, paint);
                    }
                }

                // 2. Right Fuel C-Ring (6 o'clock gap -> right bezel -> 12 o'clock gap)
                haloPath.reset();
                if (pureDome) {
                    float domeR = boxW * 0.5f;
                    float gapDeg = 14f;
                    rearSubRect.set(boxL, boxB - 2f * domeR, boxR, boxB);
                    haloPath.arcTo(rearSubRect, 90f - gapDeg, -(90f - gapDeg), true);
                    haloPath.lineTo(boxR, boxT + domeR);
                    rearSubRect.set(boxL, boxT, boxR, boxT + 2f * domeR);
                    haloPath.arcTo(rearSubRect, 0f, -(90f - gapDeg), false);
                } else {
                    float gapHalf = Math.min(5.2f * d, Math.max(2.4f * d, (boxW * 0.5f - r) * 0.30f));
                    haloPath.moveTo(cx + gapHalf, boxB);
                    haloPath.lineTo(boxR - r, boxB);
                    rearSubRect.set(boxR - 2f * r, boxB - 2f * r, boxR, boxB);
                    haloPath.arcTo(rearSubRect, 90f, -90f, false);
                    haloPath.lineTo(boxR, boxT + r);
                    rearSubRect.set(boxR - 2f * r, boxT, boxR, boxT + 2f * r);
                    haloPath.arcTo(rearSubRect, 0f, -90f, false);
                    haloPath.lineTo(cx + gapHalf, boxT);
                }
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setStrokeWidth(strokeW);
                paint.setColor(trackColor);
                canvas.drawPath(haloPath, paint);

                PathMeasure rightPm = new PathMeasure(haloPath, false);
                float rightLen = rightPm.getLength();
                if (rightLen > 0f && secondaryPct > 0) {
                    float rightStop = rightLen * Math.max(0.04f, Math.min(1f, secondaryPct / 100f));
                    haloSegmentPath.reset();
                    rightPm.getSegment(0f, rightStop, haloSegmentPath, true);
                    paint.setColor(secondaryColor);
                    canvas.drawPath(haloSegmentPath, paint);
                    if (rightPm.getPosTan(rightStop, tipPos, null)) {
                        paint.setStyle(Paint.Style.FILL);
                        paint.setColor(Color.WHITE);
                        canvas.drawCircle(tipPos[0], tipPos[1], 1.25f * d, paint);
                    }
                }
                paint.setStyle(Paint.Style.FILL);
                return;
            }

            // Single-channel 360° clockwise rounded-rect / stadium perimeter progress starting at 12 o'clock
            rect.set(boxL, boxT, boxR, boxB);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(strokeW);
            paint.setColor(trackColor);
            canvas.drawRoundRect(rect, r, r, paint);

            haloPath.reset();
            if (stadiumCapsule) {
                float domeR = boxW * 0.5f;
                rearSubRect.set(boxL, boxT, boxR, boxT + 2f * domeR);
                haloPath.arcTo(rearSubRect, -90f, 90f, true);
                haloPath.lineTo(boxR, boxB - domeR);
                rearSubRect.set(boxL, boxB - 2f * domeR, boxR, boxB);
                haloPath.arcTo(rearSubRect, 0f, 180f, false);
                haloPath.lineTo(boxL, boxT + domeR);
                rearSubRect.set(boxL, boxT, boxR, boxT + 2f * domeR);
                haloPath.arcTo(rearSubRect, 180f, 90f, false);
            } else {
                haloPath.moveTo(cx, boxT);
                haloPath.lineTo(boxR - r, boxT);
                rearSubRect.set(boxR - 2f * r, boxT, boxR, boxT + 2f * r);
                haloPath.arcTo(rearSubRect, -90f, 90f, false);
                haloPath.lineTo(boxR, boxB - r);
                rearSubRect.set(boxR - 2f * r, boxB - 2f * r, boxR, boxB);
                haloPath.arcTo(rearSubRect, 0f, 90f, false);
                haloPath.lineTo(boxL + r, boxB);
                rearSubRect.set(boxL, boxB - 2f * r, boxL + 2f * r, boxB);
                haloPath.arcTo(rearSubRect, 90f, 90f, false);
                haloPath.lineTo(boxL, boxT + r);
                rearSubRect.set(boxL, boxT, boxL + 2f * r, boxT + 2f * r);
                haloPath.arcTo(rearSubRect, 180f, 90f, false);
                haloPath.lineTo(cx, boxT);
            }

            PathMeasure pm = new PathMeasure(haloPath, false);
            float len = pm.getLength();
            if (len > 0f && primaryPct > 0) {
                float stop = len * Math.max(0.04f, Math.min(1f, primaryPct / 100f));
                haloSegmentPath.reset();
                pm.getSegment(0f, stop, haloSegmentPath, true);
                paint.setColor(primaryColor);
                canvas.drawPath(haloSegmentPath, paint);
                paint.setStyle(Paint.Style.FILL);
                float[] tipPos = new float[2];
                if (pm.getPosTan(stop, tipPos, null)) {
                    paint.setColor(0x55FFFFFF & (primaryColor | 0xFF000000));
                    canvas.drawCircle(tipPos[0], tipPos[1], 2.5f * d, paint);
                    paint.setColor(Color.WHITE);
                    canvas.drawCircle(tipPos[0], tipPos[1], 1.25f * d, paint);
                }
            }
            paint.setStyle(Paint.Style.FILL);
        }

        private String resolveHonestRearPreviewHeroLine(PreviewReading reading) {
            VehicleStatus live = app.currentVehicleReading();
            boolean twoWheel = app.brand.isTwoWheel();
            boolean hasLive = live != null && (live.updatedAt() > 0
                    || live.totalKm() != null || live.electricKm() != null
                    || (!twoWheel && live.fuelKm() != null) || live.electricPercent() != null);
            if (!hasLive) {
                return WearDialStudioModel.formatRearPreviewHeroLine(
                        reading.heroNum(), reading.heroUnit(), draftShowBars,
                        twoWheel ? 86 : 82, twoWheel ? 0 : 64, !twoWheel);
            }
            int exactEvPct = (live.electricPercent() != null && live.electricPercent() > 0)
                    ? Math.min(100, live.electricPercent()) : 0;
            int exactFuelPct = (!twoWheel && live.fuelPercent() != null && live.fuelPercent() > 0)
                    ? Math.min(100, live.fuelPercent()) : 0;
            boolean hasFuelChannel = !twoWheel && (live.fuelKm() != null || live.fuelPercent() != null);
            return WearDialStudioModel.formatRearPreviewHeroLine(
                    reading.heroNum(), reading.heroUnit(), draftShowBars,
                    exactEvPct, exactFuelPct, hasFuelChannel);
        }

        private static String formatHonestDualSplitBadge(
                WearDialConfig.RingTelemetry ring,
                int primaryPct,
                int secondaryPct,
                boolean isFuel,
                boolean twoWheel) {
            if (ring == null) {
                return twoWheel ? (primaryPct + "%") : ("电" + primaryPct + "%·油" + secondaryPct + "%");
            }
            boolean pEst = ring.primaryEstimated();
            boolean sEst = ring.secondaryEstimated();
            if (ring.hasSecondary()) {
                if (!pEst && !sEst) {
                    return "电" + primaryPct + "%·油" + secondaryPct + "%";
                }
                if (!pEst) {
                    return "电" + primaryPct + "%";
                }
                if (!sEst) {
                    return "油" + secondaryPct + "%";
                }
                return "";
            }
            if (pEst) return "";
            if (!twoWheel) {
                return (isFuel ? "油" : "电") + primaryPct + "%";
            }
            return primaryPct + "%";
        }

        private float drawSingleChannelEnergyPill(
                Canvas canvas,
                float cx,
                float topY,
                float maxPillW,
                boolean capsule,
                float d,
                WearDialConfig.RingTelemetry ring,
                boolean secondaryFuel) {
            if (ring != null && (secondaryFuel ? ring.secondaryEstimated() : ring.primaryEstimated())) {
                return topY;
            }
            boolean hasDual = ring != null && ring.hasSecondary();
            int pct = ring == null ? 82 : (secondaryFuel && hasDual ? ring.secondaryPct() : ring.primaryPct());
            boolean charging = !secondaryFuel && ring != null && ring.state() == WearDialConfig.RingState.CHARGING;
            boolean low = ring != null && (secondaryFuel
                    ? ring.secondaryLow()
                    : (ring.primaryLow() || ring.state() == WearDialConfig.RingState.LOW));
            boolean isFuel = secondaryFuel || (ring != null && ring.channel() == WearDialConfig.RingChannel.FUEL);
            int textCol = low ? 0xFFFBBF24 : (isFuel ? 0xFF7DD3FC : 0xFF4ADE80);

            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            textPaint.setTextSize((capsule ? 5.6f : 6.5f) * d);
            textPaint.setTextAlign(Paint.Align.CENTER);
            String label = (charging ? "⚡" : "") + (isFuel ? "油 " : "电 ") + pct + "%";
            float textW = textPaint.measureText(label);
            float padX = (capsule ? 4.0f : 5.2f) * d;
            float pillW = Math.min(maxPillW, textW + padX * 2f);
            float pillH = (capsule ? 8.8f : 9.6f) * d;

            rect.set(cx - pillW * 0.5f, topY, cx + pillW * 0.5f, topY + pillH);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xDC0A1626);
            canvas.drawRoundRect(rect, pillH * 0.5f, pillH * 0.5f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.75f * d);
            paint.setColor(0x88335172);
            canvas.drawRoundRect(rect, pillH * 0.5f, pillH * 0.5f, paint);
            paint.setStyle(Paint.Style.FILL);

            textPaint.setColor(textCol);
            canvas.drawText(label, cx, topY + pillH * 0.72f, textPaint);
            return topY + pillH + 2.4f * d;
        }

        private float drawHighContrastEnergyPill(
                Canvas canvas,
                float cx,
                float topY,
                float maxPillW,
                boolean capsule,
                float d,
                WearDialConfig.RingTelemetry ring) {
            if (ring != null && ring.primaryEstimated()) {
                if (ring.hasSecondary() && !ring.secondaryEstimated()) {
                    return drawSingleChannelEnergyPill(canvas, cx, topY, maxPillW, capsule, d, ring, true);
                }
                return topY;
            }
            if (ring != null && ring.hasSecondary() && ring.secondaryEstimated()) {
                return drawSingleChannelEnergyPill(canvas, cx, topY, maxPillW, capsule, d, ring, false);
            }
            int primaryPct = ring == null ? 82 : ring.primaryPct();
            boolean hasDual = ring != null && ring.hasSecondary();
            int secondaryPct = hasDual ? ring.secondaryPct() : primaryPct;
            boolean charging = ring != null && ring.state() == WearDialConfig.RingState.CHARGING;
            boolean pLow = ring != null && (ring.primaryLow() || ring.state() == WearDialConfig.RingState.LOW);
            boolean sLow = ring != null && ring.secondaryLow();
            boolean isFuel = ring != null && ring.channel() == WearDialConfig.RingChannel.FUEL;

            int evTextCol = pLow ? 0xFFFBBF24 : 0xFF4ADE80;
            int fuelTextCol = sLow ? 0xFFFBBF24 : 0xFF7DD3FC;

            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            textPaint.setTextSize((capsule ? 5.6f : 6.5f) * d);
            textPaint.setTextAlign(Paint.Align.LEFT);

            String leftPart = (charging ? "⚡" : "") + (isFuel && !hasDual ? "油 " : "电 ") + primaryPct + "%";
            String sepPart = hasDual ? " · " : "";
            String rightPart = hasDual ? ("油 " + secondaryPct + "%") : "";

            float wLeft = textPaint.measureText(leftPart);
            float wSep = hasDual ? textPaint.measureText(sepPart) : 0f;
            float wRight = hasDual ? textPaint.measureText(rightPart) : 0f;
            float textW = wLeft + wSep + wRight;
            float padX = (capsule ? 3.8f : 5.0f) * d;
            float pillW = Math.min(maxPillW, textW + padX * 2f);
            float pillH = (capsule ? 8.8f : 10.0f) * d;

            rect.set(cx - pillW * 0.5f, topY, cx + pillW * 0.5f, topY + pillH);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xDC0A1626);
            canvas.drawRoundRect(rect, pillH * 0.5f, pillH * 0.5f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.75f * d);
            paint.setColor(0x88335172);
            canvas.drawRoundRect(rect, pillH * 0.5f, pillH * 0.5f, paint);
            paint.setStyle(Paint.Style.FILL);

            float startX = cx - textW * 0.5f;
            float baseY = topY + pillH * 0.72f;
            textPaint.setColor(isFuel && !hasDual ? fuelTextCol : evTextCol);
            canvas.drawText(leftPart, startX, baseY, textPaint);
            if (hasDual) {
                textPaint.setColor(0xFF94A3B8);
                canvas.drawText(sepPart, startX + wLeft, baseY, textPaint);
                textPaint.setColor(fuelTextCol);
                canvas.drawText(rightPart, startX + wLeft + wSep, baseY, textPaint);
            }
            return topY + pillH + 2.4f * d;
        }

        private void drawBandPerimeterGauge(
                Canvas canvas,
                float left,
                float top,
                float right,
                float bottom,
                float bezelRadius,
                boolean capsule,
                WearDialConfig.BandStyle activeBandStyle,
                float d,
                WearDialConfig.RingTelemetry ring) {
            int primaryPct = ring == null ? 82 : ring.primaryPct();
            boolean hasDual = ring != null && ring.hasSecondary();
            int secondaryPct = hasDual ? ring.secondaryPct() : primaryPct;
            boolean charging = ring != null && ring.state() == WearDialConfig.RingState.CHARGING;
            boolean pLow = ring != null && (ring.primaryLow() || ring.state() == WearDialConfig.RingState.LOW);
            boolean sLow = ring != null && ring.secondaryLow();
            boolean isFuel = ring != null && ring.channel() == WearDialConfig.RingChannel.FUEL;

            int primaryColor = charging ? 0xFF10B981
                    : (pLow ? 0xFFF59E0B : (isFuel ? 0xFF38BDF8 : 0xFF34D399));
            int secondaryColor = charging ? 0xFF38BDF8
                    : (sLow ? 0xFFF59E0B : (hasDual ? 0xFF38BDF8 : primaryColor));
            int trackColor = 0x8816283D;
            float cx = (left + right) * 0.5f;

            if (activeBandStyle == WearDialConfig.BandStyle.PERIMETER_RING) {
                float inset = (capsule ? 3.5f : 3.9f) * d;
                float boxL = left + inset;
                float boxT = top + inset;
                float boxR = right - inset;
                float boxB = bottom - inset;
                float cornerR = capsule
                        ? Math.max(8 * d, (boxR - boxL) * 0.5f)
                        : Math.max(8 * d, Math.min(bezelRadius - inset, (boxR - boxL) * 0.34f));
                drawRoundedPerimeterProgressRing(
                        canvas,
                        boxL,
                        boxT,
                        boxR,
                        boxB,
                        cornerR,
                        capsule,
                        (capsule ? 3.2f : 3.5f) * d,
                        trackColor,
                        primaryColor,
                        secondaryColor,
                        hasDual,
                        primaryPct,
                        secondaryPct,
                        d);
            } else if (activeBandStyle == WearDialConfig.BandStyle.TWIN_RAIL) {
                float xPad = (capsule ? 4.4f : 5.2f) * d;
                float railTop = top + (capsule ? bezelRadius * 0.82f : 14 * d);
                float railBot = bottom - (capsule ? bezelRadius * 0.82f : 14 * d);
                float railH = Math.max(18 * d, railBot - railTop);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeWidth((capsule ? 3.8f : 4.6f) * d);
                paint.setColor(trackColor);
                canvas.drawLine(left + xPad, railTop, left + xPad, railBot, paint);
                canvas.drawLine(right - xPad, railTop, right - xPad, railBot, paint);

                paint.setColor(primaryColor);
                canvas.drawLine(left + xPad, railBot - railH * Math.max(0.06f, primaryPct / 100f),
                        left + xPad, railBot, paint);
                paint.setColor(secondaryColor);
                canvas.drawLine(right - xPad, railBot - railH * Math.max(0.06f, secondaryPct / 100f),
                        right - xPad, railBot, paint);
                paint.setStyle(Paint.Style.FILL);
            } else if (activeBandStyle == WearDialConfig.BandStyle.CROWN_ARC) {
                // 1:1 with Vela Top (Electric) + Bottom (Fuel) Skyline Dual Arcs:
                // capsule ±72° dome (144° span), narrow-rect ±54° dome (108° span), both sweeping left -> right
                float inset = (capsule ? 3.8f : 4.2f) * d;
                float arcR = Math.max(10 * d, (right - left) * 0.5f - inset);
                float strokeW = (capsule ? 3.4f : 3.9f) * d;
                float topStart = capsule ? 198f : 216f;
                float fullSpan = capsule ? 144f : 108f;

                // 1. Top Crown Skyline Arc (Electric / Primary)
                float topArcCy = top + inset + arcR;
                rect.set(cx - arcR, topArcCy - arcR, cx + arcR, topArcCy + arcR);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeWidth(strokeW);
                paint.setColor(trackColor);
                canvas.drawArc(rect, topStart, fullSpan, false, paint);

                float topSweep = fullSpan * Math.max(0.06f, primaryPct / 100f);
                paint.setColor(primaryColor);
                canvas.drawArc(rect, topStart, topSweep, false, paint);
                paint.setStyle(Paint.Style.FILL);

                double topEndRad = Math.toRadians(topStart + topSweep);
                paint.setColor(Color.WHITE);
                canvas.drawCircle(
                        cx + (float) Math.cos(topEndRad) * arcR,
                        topArcCy + (float) Math.sin(topEndRad) * arcR,
                        1.25f * d, paint);

                // 2. Bottom Horizon Skyline Arc (Fuel / Secondary on PHEV & EREV, sweeping left -> right)
                if (hasDual) {
                    float botStart = capsule ? 162f : 144f;
                    float botArcCy = bottom - inset - arcR;
                    rect.set(cx - arcR, botArcCy - arcR, cx + arcR, botArcCy + arcR);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeCap(Paint.Cap.ROUND);
                    paint.setStrokeWidth(strokeW);
                    paint.setColor(trackColor);
                    canvas.drawArc(rect, botStart, -fullSpan, false, paint);

                    float botSweep = -fullSpan * Math.max(0.06f, secondaryPct / 100f);
                    paint.setColor(secondaryColor);
                    canvas.drawArc(rect, botStart, botSweep, false, paint);
                    paint.setStyle(Paint.Style.FILL);

                    double botEndRad = Math.toRadians(botStart + botSweep);
                    paint.setColor(Color.WHITE);
                    canvas.drawCircle(
                            cx + (float) Math.cos(botEndRad) * arcR,
                            botArcCy + (float) Math.sin(botEndRad) * arcR,
                            1.25f * d, paint);
                }
            }
        }

        private void drawLiquidSidePillar(
                Canvas canvas,
                float left,
                float top,
                float right,
                float bottom,
                boolean capsule,
                float d,
                WearDialConfig.RingTelemetry ring) {
            int primaryPct = ring == null ? 82 : ring.primaryPct();
            boolean hasDual = ring != null && ring.hasSecondary();
            int secondaryPct = hasDual ? ring.secondaryPct() : primaryPct;
            boolean charging = ring != null && ring.state() == WearDialConfig.RingState.CHARGING;
            boolean pLow = ring != null && (ring.primaryLow() || ring.state() == WearDialConfig.RingState.LOW);
            boolean sLow = ring != null && ring.secondaryLow();
            boolean isFuel = ring != null && ring.channel() == WearDialConfig.RingChannel.FUEL;
            int evCol = charging ? 0xFF10B981 : (pLow ? 0xFFF59E0B : (isFuel ? 0xFF60A5FA : 0xFF34D399));
            int fuelCol = charging ? 0xFF38BDF8 : (sLow ? 0xFFF59E0B : 0xFF60A5FA);

            float cx = (left + right) * 0.5f;
            float pillarH = Math.max(18 * d, bottom - top);
            paint.setStyle(Paint.Style.FILL);

            if (hasDual) {
                float gap = (capsule ? 3.5f : 5.0f) * d;
                float eachW = Math.min(((right - left) * 0.58f - gap) * 0.5f, (capsule ? 11.5f : 15f) * d);
                float pr = eachW * 0.46f;

                // Left Electric Pillar
                rect.set(cx - gap * 0.5f - eachW, top, cx - gap * 0.5f, bottom);
                paint.setColor(0x3638506B);
                canvas.drawRoundRect(rect, pr, pr, paint);
                float evFillH = Math.max(eachW * 0.7f, pillarH * Math.max(0.08f, primaryPct / 100f));
                rearSubRect.set(rect.left, bottom - evFillH, rect.right, bottom);
                paint.setColor(evCol);
                canvas.drawRoundRect(rearSubRect, pr, pr, paint);

                // Right Fuel Pillar
                rect.set(cx + gap * 0.5f, top, cx + gap * 0.5f + eachW, bottom);
                paint.setColor(0x3638506B);
                canvas.drawRoundRect(rect, pr, pr, paint);
                float fuelFillH = Math.max(eachW * 0.7f, pillarH * Math.max(0.08f, secondaryPct / 100f));
                rearSubRect.set(rect.left, bottom - fuelFillH, rect.right, bottom);
                paint.setColor(fuelCol);
                canvas.drawRoundRect(rearSubRect, pr, pr, paint);

                drawHighContrastEnergyPill(canvas, cx, bottom + 2.2f * d, (right - left) - 6 * d, capsule, d, ring);
            } else {
                float pillarW = Math.min((right - left) * 0.42f, (capsule ? 18f : 24f) * d);
                rect.set(cx - pillarW * 0.5f, top, cx + pillarW * 0.5f, bottom);
                float pr = pillarW * 0.45f;
                paint.setColor(0x3638506B);
                canvas.drawRoundRect(rect, pr, pr, paint);

                float fillH = Math.max(pillarW * 0.55f, pillarH * Math.max(0.08f, primaryPct / 100f));
                rearSubRect.set(rect.left, bottom - fillH, rect.right, bottom);
                paint.setColor(evCol);
                canvas.drawRoundRect(rearSubRect, pr, pr, paint);

                if (ring == null || !ring.primaryEstimated()) {
                    textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                    textPaint.setTextSize((capsule ? 6.0f : 6.6f) * d);
                    textPaint.setTextAlign(Paint.Align.CENTER);
                    textPaint.setColor(Color.WHITE);
                    canvas.drawText((charging ? "⚡" : "") + primaryPct + "%", cx, bottom - 3.6f * d, textPaint);
                }
            }
        }

        private void drawOrbitalDockButtons(
                Canvas canvas,
                float cx,
                float cy,
                float bezelRadius,
                List<String> buttons,
                float d) {
            int count = Math.min(WearDialStudioModel.MAX_ORBITAL_DOCK_BUTTONS, buttons.size());
            if (count <= 0) return;
            float orbitR = bezelRadius - 17.5f * d;
            float btnR = count >= 4 ? 7.4f * d : 8.2f * d;
            float[] anglesDeg = switch (count) {
                case 1 -> new float[]{90f};
                case 2 -> new float[]{114f, 66f};
                case 3 -> new float[]{128f, 90f, 52f};
                default -> new float[]{141f, 107f, 73f, 39f};
            };
            for (int i = 0; i < count; i++) {
                double rad = Math.toRadians(anglesDeg[i]);
                float bx = cx + (float) Math.cos(rad) * orbitR;
                float by = cy + (float) Math.sin(rad) * orbitR;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(i == 0 ? 0xCC256FF0 : 0xD81B2A40);
                canvas.drawCircle(bx, by, btnR, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(0.9f * d);
                paint.setColor(i == 0 ? 0x888AB8FF : 0x449FB4C9);
                canvas.drawCircle(bx, by, btnR, paint);
                paint.setStyle(Paint.Style.FILL);

                String raw = buttons.get(i);
                String glyph = raw.codePointCount(0, raw.length()) > 2
                        ? raw.substring(0, raw.offsetByCodePoints(0, 2))
                        : raw;
                textPaint.setColor(0xFFF2F7FC);
                textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                textPaint.setTextSize((glyph.length() > 1 ? 5.3f : 6.2f) * d);
                textPaint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(glyph, bx, by + 2.0f * d, textPaint);
            }
        }

        private void drawWearableScreen2(
                Canvas canvas,
                float left,
                float top,
                float right,
                float bottom,
                float radius,
                float d,
                WearDialStudioModel.DualScreenPreviewSpec spec) {
            drawBezelFrame(canvas, left, top, right, bottom, radius, d);
            float bezelW = right - left;
            float cx = (left + right) / 2f;
            boolean round = wearableBezel == WearDialStudioModel.PreviewFrame.ROUND;
            boolean capsule = wearableBezel == WearDialStudioModel.PreviewFrame.CAPSULE;
            float scale = draftScale.factor;

            // Top pull/tap refresh pill on Screen 2
            float topPillY = top + (round ? 10 * d : 7.5f * d);
            float topPillW = Math.min(bezelW - (round ? 34 * d : 18 * d), capsule ? 36 * d : 52 * d);
            rect.set(cx - topPillW / 2f, topPillY, cx + topPillW / 2f, topPillY + 10.5f * d);
            paint.setColor(0x881D2C43);
            canvas.drawRoundRect(rect, 5.2f * d, 5.2f * d, paint);
            textPaint.setColor(0xFFB8CDE0);
            textPaint.setTypeface(Typeface.DEFAULT);
            textPaint.setTextSize(6.2f * d);
            textPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(capsule ? "↻ 刷新" : "↻ 刷新车况", cx, rect.centerY() + 2.2f * d, textPaint);

            float gridTopBound = topPillY + 14 * d;
            // Live space reclaim when draftShowSettings is turned OFF!
            float settingsReserve = draftShowSettings
                    ? (round ? 16.5f * d : 15 * d)
                    : (round ? 9 * d : 6.5f * d);
            float gridBottomBound = bottom - settingsReserve;
            float availGridH = Math.max(24 * d, gridBottomBound - gridTopBound);

            List<String> btns = spec.screen2ControlButtons();
            int count = btns.size();
            float gridPadL = round ? 13 * d : (capsule ? 5.2f * d : 7.5f * d);
            float gridPadR = (round ? 13 * d : (capsule ? 5.2f * d : 7.5f * d))
                    + (spec.twoPageLayout() ? (capsule ? 2.2f * d : 3 * d) : 0f);
            float gridW = Math.max(20 * d, right - gridPadR - (left + gridPadL));
            float gridStartX = left + gridPadL;
            float gap = 3.2f * d;

            if (capsule) {
                WearDialStudioModel.CapsuleControlLayoutSpec capSpec =
                        WearDialStudioModel.resolveCapsuleControlLayout(count, availGridH, d);
                int shown = capSpec.shownCount();
                float btnH = capSpec.buttonHeight();
                float capGap = capSpec.verticalGap();
                float startY = gridTopBound + capSpec.startOffsetY();
                for (int i = 0; i < shown; i++) {
                    float by = startY + i * (btnH + capGap);
                    rect.set(gridStartX, by, gridStartX + gridW, by + btnH);
                    drawCapsuleStadiumButton(
                            canvas, rect, capSpec, btns.get(i), i == 0 && spec.twoPageLayout(), scale, d);
                }
            } else if (count == 5) {
                float btnH = Math.min(22 * d, (availGridH - gap) / 2f);
                float totalH = btnH * 2f + gap;
                float startY = gridTopBound + (availGridH - totalH) / 2f;
                float topCellW = (gridW - gap) / 2f;
                for (int i = 0; i < 2; i++) {
                    float bx = gridStartX + i * (topCellW + gap);
                    rect.set(bx, startY, bx + topCellW, startY + btnH);
                    drawMiniButton(canvas, rect, btns.get(i), i == 0 && spec.twoPageLayout(), scale, d);
                }
                float botCellW = (gridW - gap * 2f) / 3f;
                float botY = startY + btnH + gap;
                for (int i = 0; i < 3; i++) {
                    float bx = gridStartX + i * (botCellW + gap);
                    rect.set(bx, botY, bx + botCellW, botY + btnH);
                    drawMiniButton(canvas, rect, btns.get(i + 2), false, scale, d);
                }
            } else if (count > 0) {
                int cols = count == 1 ? 1 : (count == 3 ? 3 : 2);
                int rows = (count + cols - 1) / cols;
                float btnH = Math.min(rows == 1 ? 26 * d : 22 * d,
                        (availGridH - Math.max(0, rows - 1) * gap) / Math.max(1, rows));
                float totalH = rows * btnH + Math.max(0, rows - 1) * gap;
                float startY = gridTopBound + (availGridH - totalH) / 2f;
                for (int i = 0; i < count; i++) {
                    int rIdx = i / cols;
                    int cIdx = i % cols;
                    int inRow = (rIdx == rows - 1 && count % cols != 0) ? (count % cols) : cols;
                    float cellW = (gridW - gap * (inRow - 1)) / inRow;
                    float bx = gridStartX + cIdx * (cellW + gap);
                    float by = startY + rIdx * (btnH + gap);
                    rect.set(bx, by, bx + cellW, by + btnH);
                    drawMiniButton(canvas, rect, btns.get(i), i == 0 && spec.twoPageLayout(), scale, d);
                }
            }

            // Entire Screen 2 control zone jumps straight to Control Slots Card
            registerHotspot(left, top, right, bottom, WearDialStudioModel.HotspotTarget.CONTROL_SLOTS);

            // Optional Wearable Settings Pill at bottom of Screen 2 (registered AFTER controls so tapping it jumps to Wear Settings!)
            if (draftShowSettings) {
                float pillW = capsule ? Math.min(28 * d, bezelW - 12 * d) : 34 * d;
                float pillTop = bottom - (round ? 13.5f : 12f) * d;
                float pillBottom = pillTop + 9.2f * d;
                rect.set(cx - pillW / 2f, pillTop, cx + pillW / 2f, pillBottom);
                paint.setColor(0x9924364A);
                canvas.drawRoundRect(rect, 4.6f * d, 4.6f * d, paint);
                textPaint.setColor(0xFFB8CDE0);
                textPaint.setTypeface(Typeface.DEFAULT);
                textPaint.setTextSize(5.8f * d);
                textPaint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(capsule ? "⚙" : "⚙ 设置", cx, rect.centerY() + 2.0f * d, textPaint);
                registerHotspot(rect.left - 5 * d, rect.top - 4 * d, rect.right + 5 * d, bottom,
                        WearDialStudioModel.HotspotTarget.WEAR_SETTINGS);
            }

            if (spec.twoPageLayout()) {
                drawVerticalPagerDots(canvas, right, (top + bottom) / 2f, false, d);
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
            rect.set(x, y, x + width, y + 3.2f * d);
            paint.setColor(dayCard ? 0x2211141C : 0x42D3DEEB);
            canvas.drawRoundRect(rect, 1.8f * d, 1.8f * d, paint);
            float filled = width * Math.max(0.08f, Math.min(1f, pct / 100f));
            rect.set(x, y, x + filled, y + 3.2f * d);
            paint.setColor(fillColor);
            canvas.drawRoundRect(rect, 1.8f * d, 1.8f * d, paint);
        }

        private void drawCockpitTile(
                Canvas canvas,
                RectF bounds,
                String label,
                boolean active,
                boolean dayCard,
                float scale,
                float d) {
            paint.setColor(active
                    ? (dayCard ? 0xFFDCE9FF : 0xFF1E3C70)
                    : (dayCard ? 0xFFEFF3FA : 0xFF232E45));
            canvas.drawRoundRect(bounds, 6 * d, 6 * d, paint);
            textPaint.setColor(active
                    ? (dayCard ? MiuixUiPrimitives.HYPER_BLUE_DAY : 0xFF8AB8FF)
                    : (dayCard ? MiuixUiPrimitives.LIGHT_INK : 0xFFF2F7FC));
            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            float availW = Math.max(12f * d, bounds.width() - 6f * d);
            float size = Math.min(10f * d, 8.2f * d * scale);
            float minSize = 6.2f * d;
            textPaint.setTextSize(size);
            while (size > minSize && textPaint.measureText(label) > availW) {
                size -= 0.4f * d;
                textPaint.setTextSize(Math.max(minSize, size));
            }
            textPaint.setTextAlign(Paint.Align.CENTER);
            String fittedText = ellipsizeRearText(label, textPaint, availW);
            canvas.drawText(fittedText, bounds.centerX(), bounds.centerY() + 3.0f * d, textPaint);
        }

        private void drawMiniButton(Canvas canvas, RectF bounds, String label, boolean active, float scale, float d) {
            paint.setColor(active ? 0xB8256FF0 : 0xC81D2C43);
            canvas.drawRoundRect(bounds, 5.0f * d, 5.0f * d, paint);
            textPaint.setColor(0xFFF2F7FC);
            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            textPaint.setTextSize(Math.min(8.6f * d, 7.0f * d * scale));
            textPaint.setTextAlign(Paint.Align.CENTER);
            String shortText = label.codePointCount(0, label.length()) > 4
                    ? label.substring(0, label.offsetByCodePoints(0, 4)) : label;
            canvas.drawText(shortText, bounds.centerX(), bounds.centerY() + 2.5f * d, textPaint);
        }

        private void drawCapsuleStadiumButton(
                Canvas canvas,
                RectF bounds,
                WearDialStudioModel.CapsuleControlLayoutSpec capSpec,
                String label,
                boolean active,
                float scale,
                float d) {
            float rx = capSpec.cornerRadius();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(active ? 0xD8236E5C : 0xDC182738);
            canvas.drawRoundRect(bounds, rx, rx, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.75f * d);
            paint.setColor(active ? 0x669EE9CE : 0x367EACE0);
            canvas.drawRoundRect(bounds, rx, rx, paint);
            paint.setStyle(Paint.Style.FILL);

            float orbD = capSpec.orbDiameter();
            float orbR = orbD / 2f;
            float orbCx = bounds.left + capSpec.orbMarginLeft() + orbR;
            float orbCy = bounds.centerY();
            paint.setColor(active ? 0x38FFFFFF : 0x18FFFFFF);
            canvas.drawCircle(orbCx, orbCy, orbR, paint);

            // Minimal crisp vector glyph inside frosted orb
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.05f * d);
            paint.setColor(active ? 0xFFECFDF5 : 0xFFD8E8F8);
            float gr = orbR * 0.42f;
            if (label.contains("锁")) {
                canvas.drawRoundRect(orbCx - gr, orbCy - gr * 0.2f, orbCx + gr, orbCy + gr * 0.95f,
                        1.1f * d, 1.1f * d, paint);
                canvas.drawArc(orbCx - gr * 0.65f, orbCy - gr * 1.05f, orbCx + gr * 0.65f, orbCy + gr * 0.15f,
                        label.contains("解") ? 215f : 180f, label.contains("解") ? 145f : 180f, false, paint);
            } else if (label.contains("寻") || label.contains("鸣") || label.contains("闪")) {
                canvas.drawCircle(orbCx, orbCy, gr * 0.48f, paint);
                canvas.drawArc(orbCx - gr, orbCy - gr, orbCx + gr, orbCy + gr, -45f, 90f, false, paint);
            } else {
                canvas.drawCircle(orbCx, orbCy, gr * 0.72f, paint);
            }
            paint.setStyle(Paint.Style.FILL);

            float textLeft = orbCx + orbR + Math.max(2.4f * d, bounds.height() * 0.13f);
            float availTextW = Math.max(10f * d, bounds.right - 3.2f * d - textLeft);
            float size = capSpec.labelTextSize(scale, d);
            float minSize = 5.8f * d;
            textPaint.setColor(0xFFF4F8FF);
            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            textPaint.setTextSize(size);
            String shortText = label.codePointCount(0, label.length()) > 4
                    ? label.substring(0, label.offsetByCodePoints(0, 4)) : label;
            while (size > minSize && textPaint.measureText(shortText) > availTextW) {
                size -= 0.35f * d;
                textPaint.setTextSize(Math.max(minSize, size));
            }
            textPaint.setTextAlign(Paint.Align.LEFT);
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float baseline = bounds.centerY() - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(shortText, textLeft, baseline, textPaint);
        }
    }
}
