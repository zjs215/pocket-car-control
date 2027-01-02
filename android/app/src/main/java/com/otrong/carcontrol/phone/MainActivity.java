package com.otrong.carcontrol.phone;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.appwidget.AppWidgetManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.content.res.ColorStateList;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import com.otrong.carcontrol.appearance.ThemeClock;
import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.AnchoredGlassBarHost;
import com.otrong.carcontrol.handheld.BackdropBlurView;
import com.otrong.carcontrol.handheld.BottomNavScrollHideTracker;
import com.otrong.carcontrol.handheld.HandheldMotion;

import org.json.JSONException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public final class MainActivity extends Activity {
    static final String SHOW_CONFIRMATION = "com.garage.bandcontrol.SHOW_CONFIRMATION";
    static final String SHOW_VOICE_CONFIRMATION = "com.garage.bandcontrol.SHOW_VOICE_CONFIRMATION";
    static final String SHOW_OPPO_CONFIRMATION = "com.otrong.carcontrol.phone.SHOW_OPPO_CONFIRMATION";
    static final String SHOW_WEAR_SETUP = "com.otrong.carcontrol.phone.SHOW_WEAR_SETUP";
    private static final int INK = PhoneUiKit.INK;
    private static final int MUTED = PhoneUiKit.MUTED;
    private static final int MINT = PhoneUiKit.MINT;
    // Centralized in MainActivityRequestCodes (71..79 & 4021..4031) to prevent request-code collisions.
    static final int BLUETOOTH_REQUEST = MainActivityRequestCodes.WEAR_BLUETOOTH_PERMISSION_REQUEST;
    static final int VOICE_NOTIFICATIONS_REQUEST = MainActivityRequestCodes.VOICE_NOTIFICATIONS_PERMISSION_REQUEST;
    static final int GALAXY_PROXIMITY_REQUEST = MainActivityRequestCodes.PROXIMITY_KEY_PERMISSION_REQUEST;
    static final int BLUEOS_BLUETOOTH_REQUEST = MainActivityRequestCodes.BLUEOS_BLUETOOTH_PERMISSION_REQUEST;
    private static final String BIND_ID = "pendingWidgetId";
    private static final String SETTINGS_OPEN = "settingsOpen";
    private static final int NO_WIDGET = AppWidgetManager.INVALID_APPWIDGET_ID;
    static final int IMPORT_BRAND_PACK_REQUEST = MainActivityRequestCodes.IMPORT_BRAND_PACK_REQUEST;
    static final int EXPORT_DIAGNOSTICS_REQUEST = MainActivityRequestCodes.EXPORT_DIAGNOSTICS_REQUEST;

    enum KeyStep {
        CARD("待添加卡片", "添加官方卡片"),
        AUTHORIZATION("待授权", "允许车控"),
        KEY("待绑定", "绑定无感钥匙"),
        LOADING("正在读取车卡", ""),
        READY("未监测", "启用监测"),
        MONITORING("监测中", "停止监测"),
        INACTIVE("当前品牌未使用无感钥匙", ""),
        UNSUPPORTED("系统版本过低", "");

        final String title;
        final String action;

        KeyStep(String title, String action) {
            this.title = title;
            this.action = action;
        }
    }

    record KeyCardContent(KeyStep step, String identity, String detail, GalaxyProximity.ScanState scan,
                          GalaxyProximity.Signal signal, boolean missingOfficialApp,
                          boolean unlock, boolean lock, boolean quickNotice) {}

    private GarageApp app;
    private PhoneUiKit ui;
    private BrandCenterUi brandCenter;
    private WidgetProbeSandbox probeSandbox;
    private RuntimeLogSectionController runtimeLogs;
    private NfcSectionController nfcSection;
    private QuickTilesSectionController quickTilesSection;
    private VoiceSectionController voiceSection;
    private WearableSectionController wearableSection;
    private BluetoothKeyPanelController bluetoothKeySection;
    private OnboardingChecklistController onboardingSection;
    private SettingsPageController settingsController;
    private VehicleGarageController vehicleGarage;
    private TextView standaloneAntiCrossoverBanner;
    private boolean pendingAddNewVehicleFromGarage;
    private static volatile boolean pendingPostRecreateSwitchPrompt;
    private CockpitPullRefreshScrollView homeScroll;
    private MiuixThreeTabDeck tabDeck;
    private ScrollView seamlessTabScroll;
    private LinearLayout seamlessTabScreen;
    private ScrollView wearableTabScroll;
    private LinearLayout wearableTabScreen;
    private LinearLayout classicFeaturesHost;
    private MiuixNavigationBar miuixNavBar;
    private BottomNavScrollHideTracker navScrollHideTracker;
    private HomeLayoutMode.Mode homeLayoutMode = HomeLayoutMode.Mode.THREE_TAB;
    private HomeLayoutMode.Tab activeHomeTab = HomeLayoutMode.Tab.COCKPIT;
    private SharedPreferences homeDisplay;
    private SharedPreferences noticePrefs;
    private LinearLayout homeFeatures;
    private final Map<HomeFeature, View> homeFeaturePanels = new EnumMap<>(HomeFeature.class);
    private int pendingBind = NO_WIDGET;
    private GalaxyWidgets.Card shownWidget;
    private PhoneCockpitCard.KeepAliveWidgetContainer widgetContainer;
    private PhoneCockpitCard.StageView cockpitStage;
    private PhoneCockpitCard cockpitCard;
    private XiaomiRearStagePageView xiaomiRearStagePage;
    private PhoneUiKit.HealthStatusBanner rearDiscoveryBanner;
    private boolean viewingOfficialCardPage;
    private boolean viewingXiaomiRearCardPage;
    private boolean lastAutoRevealOfficial;
    private boolean cockpitCalibrationAlertTone;
    private LinearLayout cockpitSwitcherBar;
    private Button cockpitConfigureBtn;
    private TextView cockpitAutoRevealTag;
    private Button lynkSample;
    private TextView officialUpgradeBanner;
    private LinearLayout parkingCardHost;
    private LinearLayout parkingCardCopyBox;
    private TextView parkingCard;
    private TextView parkingCardSubtitle;
    private final Runnable parkingTick = this::updateParkingCard;
    private Boolean parkingNotificationsBlocked;
    private LinearLayout recentControlsHost;
    private View authStateDot;
    private TextView authStateTitle;
    private CockpitControlBarPolicy.AuthVisualTone activeAuthTone =
            CockpitControlBarPolicy.AuthVisualTone.DISARMED_BLOCKED;
    private LinearLayout setupPanel;
    private TextView vehicleNameText;
    private TextView homeBrand;
    private View settingsPage;
    private boolean settingsOpen;
    private LedgerScreen ledger;
    private ConfigBackupController configBackup;
    private Runnable ledgerSpacing;
    private Object pageBackCallback;
    private TextView setupStatus;
    private TextView readOnlyStatus;
    private TextView controlStatus;
    private TextView pendingConfirmationBanner;
    private TextView urgentOfficialNoticeBanner;
    private AlertDialog urgentNoticePopupDialog;
    private TextView recentControls;
    private TextView departureCard;
    private LinearLayout controlPanel;
    private TextView mappingStatus;
    private TextView mappingFeedbackAction;
    private String pendingIncompleteRecognitionSummary = "";
    private TextView lynkIconStatus;
    private boolean resumed;
    private Button addWidget;
    private Button switchSiblingBrand;
    private Button setupPermissionHelp;
    private BrandConfig pendingSiblingSwitchTarget;
    private boolean pendingDisabledOfficialPackage;
    private Button configureWidget;
    private Button rebindWidget;
    private Button liveControl;
    private ControlAuthorizationPrompt.Target displayedAuthorization;
    private AlertDialog authorizationDialog;
    private Button widgetMoreBtn;
    private LinearLayout externalControlRow;
    private Button phoneConfirmation;
    private Button externalControl;
    private Button externalRefresh;
    private boolean externalControlBusy;
    private AlertDialog officialDialog;
    private AlertDialog freeNoticeDialog;
    private AppUpdateController appUpdater;
    private Button confirmationSettings;
    private Button lynkManualMark;
    private Button voiceConfirmation;
    private ThemeClock themeClock;
    private DemoCockpitController demoCockpit;
    private final ThemeStyles themeStyles = new ThemeStyles();
    private final ThemeDialogs dialogs = new ThemeDialogs(this, themeStyles);
    private FrameLayout homeRoot;
    private FrameLayout sceneLayer;
    private AnchoredGlassBarHost headerGlassHost;
    private BackdropBlurView headerBlurView;
    private View headerTintView;
    private ImageView homeBackdrop;
    private View homeFade;
    private View navigationShade;
    private LinearLayout vehicleHeaderBar;
    private View vehicleHeaderDivider;
    private Drawable homeBrandChevron;
    private LinearLayout headerKeepAliveCapsule;
    private ImageView headerKeepAliveBellIcon;
    private TextView headerKeepAliveBadgeText;
    private TopHeaderAndCarAudioPolicy.HealthSummary lastHeaderHealthSummary;
    private ImageButton headerSettingsButton;
    private ThemeStyles.Palette activeHeaderPalette;
    private Boolean lastAppliedHeaderLightBars;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        app = (GarageApp) getApplication();
        dialogs.setMiuixBottomSheetEnabled(true);
        homeDisplay = getSharedPreferences("home_display", MODE_PRIVATE);
        dialogs.setMiuixGlassBlurEnabled(MiuixUiPrimitives.isPhoneGlassEnabled(homeDisplay));
        homeLayoutMode = HomeLayoutMode.fromPreferences(homeDisplay);
        activeHomeTab = HomeLayoutMode.activeTabFromPreferences(homeDisplay);
        noticePrefs = getSharedPreferences(AppNotices.PREFS_NAME, MODE_PRIVATE);
        if (state != null) {
            pendingBind = state.getInt(BIND_ID, NO_WIDGET);
            if (app.widgets != null) app.widgets.restoreConfigureState(state);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().setStatusBarContrastEnforced(false);
            getWindow().setNavigationBarContrastEnforced(false);
        }
        ui = new PhoneUiKit(this, themeStyles);
        ledger = new LedgerScreen(this, themeStyles, dialogs, () -> setLedgerOpen(true), () -> setLedgerOpen(false));
        configBackup = new ConfigBackupController(this, app, homeDisplay, dialogs, ui, this::toast, () -> {
            settingsOpen = false;
            recreate();
        });
        brandCenter = new BrandCenterUi(this, app, themeStyles, dialogs,
                this::onBrandCenterOpened, this::onBrandCenterClosed);
        probeSandbox = new WidgetProbeSandbox(this, app, dialogs);
        initControllers();

        FrameLayout content = new FrameLayout(this);
        content.addView(buildScreen());
        settingsPage = settingsController.buildSettingsScreen();
        settingsPage.setVisibility(View.GONE);
        content.addView(settingsPage, new FrameLayout.LayoutParams(-1, -1));
        content.addView(ledger.page(), new FrameLayout.LayoutParams(-1, -1));
        content.addView(brandCenter.page(), new FrameLayout.LayoutParams(-1, -1));
        setContentView(content);
        themeClock = new ThemeClock(this, List.of(app::phoneTheme, app::wearableTheme),
                now -> {
                    lastAppliedHeaderLightBars = null;
                    wearableSection.renderThemes(now, homeRoot, homeBackdrop, homeFade, navigationShade,
                            settingsController.phoneThemeSettingView(),
                            isSolidSubpageOpen());
                    if (resumed) updateParkingCard();
                    syncMiuixHeaderScroll();
                    invalidateGlassChrome();
                });
        if (state != null && state.getBoolean(SETTINGS_OPEN)) setSettingsOpen(true);
        if (ledger.restoreState(state)) setLedgerOpen(true);
        boolean restoredBrandCenter = brandCenter.restoreState(state);
        if ((restoredBrandCenter || app.needsBrandSelection()) && !BrandCenterUi.hasImportLink(getIntent())) {
            chooseBrand();
        }
    }

    private void initControllers() {
        runtimeLogs = new RuntimeLogSectionController(this, app, dialogs, ui,
                probeSandbox, EXPORT_DIAGNOSTICS_REQUEST, () -> resumed, this::toast,
                new RuntimeLogSectionController.SettingsRouter() {
                    @Override public void openControlConfirmationSettings() {
                        if (settingsOpen) setSettingsOpen(false);
                        openConfirmationSettingsFromAutomation();
                    }
                    @Override public void switchToCockpit() {
                        if (settingsOpen) setSettingsOpen(false);
                        if (homeLayoutMode == HomeLayoutMode.Mode.THREE_TAB) {
                            selectHomeTab(HomeLayoutMode.Tab.COCKPIT, false, true);
                        } else if (homeScroll != null) {
                            homeScroll.smoothScrollTo(0, 0);
                        }
                    }
                    @Override public void switchToSeamlessQuickTiles() {
                        if (settingsOpen) setSettingsOpen(false);
                        View tilesPanel = homeFeaturePanels.get(HomeFeature.QUICK_TILES);
                        if (homeLayoutMode == HomeLayoutMode.Mode.THREE_TAB) {
                            selectHomeTab(HomeLayoutMode.Tab.SEAMLESS, false, true);
                            if (seamlessTabScroll != null && tilesPanel != null) {
                                seamlessTabScroll.post(() ->
                                        seamlessTabScroll.smoothScrollTo(0, Math.max(0, tilesPanel.getTop())));
                            }
                        } else {
                            if (!settingsController.showsHomeFeature(HomeFeature.QUICK_TILES)) {
                                homeDisplay.edit().putBoolean(HomeFeature.QUICK_TILES.key, true).apply();
                                updateHomeFeature(HomeFeature.QUICK_TILES);
                            }
                            if (homeScroll != null && tilesPanel != null) {
                                homeScroll.post(() -> {
                                    int y = tilesPanel.getTop()
                                            + (homeFeatures == null ? 0 : homeFeatures.getTop())
                                            + (classicFeaturesHost == null ? 0 : classicFeaturesHost.getTop());
                                    homeScroll.smoothScrollTo(0, Math.max(0, y));
                                });
                            }
                        }
                    }
                    @Override public void openOverlayPermissionSettings() {
                        ForegroundLaunchPolicy.openOverlayPermissionSettings(MainActivity.this, MainActivity.this::toast);
                    }
                    @Override public void openNotificationAccessSettings() {
                        runtimeLogs.openNotificationAccess();
                    }
                });
        nfcSection = new NfcSectionController(this, app, dialogs, ui, this::openConfirmationSettingsFromAutomation);
        quickTilesSection = new QuickTilesSectionController(this, app, dialogs, ui);
        voiceSection = new VoiceSectionController(this, app, dialogs, ui,
                VOICE_NOTIFICATIONS_REQUEST, new VoiceSectionController.Host() {
            @Override public boolean isResumed() { return resumed; }
            @Override public boolean isControlScreenReady() { return controlScreenReady(); }
            @Override public void openNotificationAccess() { runtimeLogs.openNotificationAccess(); }
            @Override public void chooseExternalControl(BooleanSupplier sourceReady, String title) {
                MainActivity.this.chooseExternalControl(sourceReady, title);
            }
            @Override public void toast(String message) { MainActivity.this.toast(message); }
        });
        wearableSection = new WearableSectionController(this, app, dialogs, ui,
                BLUETOOTH_REQUEST, BLUEOS_BLUETOOTH_REQUEST, () -> {
            if (themeClock != null) themeClock.refresh();
        }, runtimeLogs::showBatteryGuide, this::toast);
        bluetoothKeySection = new BluetoothKeyPanelController(this, app, homeDisplay, dialogs, ui,
                GALAXY_PROXIMITY_REQUEST, new BluetoothKeyPanelController.Host() {
            @Override public boolean isResumed() { return resumed; }
            @Override public boolean isWidgetBindPending() { return pendingBind != NO_WIDGET; }
            @Override public boolean showsKeyFeature() {
                if (homeLayoutMode == HomeLayoutMode.Mode.THREE_TAB) {
                    return HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                            HomeLayoutMode.Tab.SEAMLESS,
                            HomeFeature.BLUETOOTH_KEY,
                            app.brand.readOnly());
                }
                return HomeLayoutMode.showsFeaturePanel(
                        homeLayoutMode,
                        activeHomeTab,
                        HomeFeature.BLUETOOTH_KEY,
                        settingsController.showsHomeFeature(HomeFeature.BLUETOOTH_KEY),
                        app.brand.readOnly());
            }
            @Override public boolean canConnectBluetooth() { return wearableSection.canConnectBluetooth(); }
            @Override public void bindWidget() { MainActivity.this.bindWidget(); }
            @Override public void requestControlAuthorization() { MainActivity.this.requestControlAuthorization(); }
            @Override public void openNotificationAccess() { runtimeLogs.openNotificationAccess(); }
            @Override public void toast(String message) { MainActivity.this.toast(message); }
        });
        vehicleGarage = new VehicleGarageController(this, app, dialogs, ui, new VehicleGarageController.Host() {
            @Override public void switchToVehicle(String vehicleId) {
                switchToFleetVehicle(vehicleId);
            }
            @Override public void openBrandCenterForNewVehicle() {
                pendingAddNewVehicleFromGarage = true;
                MainActivity.this.chooseBrand();
            }
            @Override public void openBrandCenterForActiveVehicle() {
                pendingAddNewVehicleFromGarage = false;
                MainActivity.this.chooseBrand();
            }
            @Override public void openCustomImageAndDialStudioForVehicle(String vehicleId) {
                if (vehicleId != null && !vehicleId.isBlank() && !vehicleId.equals(app.activeVehicleId())) {
                    String prevBrand = app.brand.id;
                    app.switchToVehicle(vehicleId);
                    if (!prevBrand.equals(app.brand.id)) {
                        settingsOpen = false;
                        recreate();
                        toast("已切换至目标座驾，请在穿戴页或座舱点击车图进入表盘定制");
                        return;
                    }
                    shownWidget = null;
                    updateScreen();
                }
                setSettingsOpen(false);
                wearableSection.openWearDialStudio(() -> {
                    updateScreen();
                    if (settingsOpen) settingsController.updateSettingsSummary();
                });
            }
            @Override public void bindOrRebindWidgetForVehicle(String vehicleId) {
                if (vehicleId != null && !vehicleId.isBlank() && !vehicleId.equals(app.activeVehicleId())) {
                    String prevBrand = app.brand.id;
                    app.switchToVehicle(vehicleId);
                    if (!prevBrand.equals(app.brand.id)) {
                        settingsOpen = false;
                        recreate();
                        return;
                    }
                    shownWidget = null;
                    updateScreen();
                }
                setSettingsOpen(false);
                GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
                if (card == null) {
                    MainActivity.this.bindWidget();
                } else {
                    MainActivity.this.confirmRebindWidget();
                }
            }
            @Override public Drawable brandIcon(BrandConfig brand) {
                return MainActivity.this.brandIcon(brand);
            }
            @Override public void onGarageStateMutated(boolean brandChanged) {
                if (brandChanged) {
                    settingsOpen = false;
                    recreate();
                } else {
                    shownWidget = null;
                    updateScreen();
                    if (settingsOpen) settingsController.updateSettingsSummary();
                }
            }
            @Override public void toast(String message) {
                MainActivity.this.toast(message);
            }
        });
        settingsController = new SettingsPageController(this, app, homeDisplay, dialogs, ui,
                probeSandbox, new SettingsPageController.Host() {
            @Override public void closeSettings() { setSettingsOpen(false); }
            @Override public void openVehicleGarage() { vehicleGarage.showGarageManagerDialog(); }
            @Override public String garageSettingsSubtitle() {
                return vehicleGarage.currentOverview().settingsRowSubtitle();
            }
            @Override public void chooseBrand() { MainActivity.this.chooseBrand(); }
            @Override public void showBrandIcon(TextView view, BrandConfig brand, int sizeDp) {
                MainActivity.this.showBrandIcon(view, brand, sizeDp);
            }
            @Override public void openPhoneTheme() { wearableSection.openPhoneTheme(); }
            @Override public void openLauncherIcons(Runnable onChanged) { wearableSection.openLauncherIcons(onChanged); }
            @Override public void openLedger() { setLedgerOpen(true); }
            @Override public void openConfigBackup() {
                if (configBackup != null) configBackup.showBackupDialog();
            }
            @Override public void setLedgerEnabled(boolean enabled) { ledger.setEnabled(enabled); }
            @Override public void updateLedgerSpacing() {
                if (ledgerSpacing != null) ledgerSpacing.run();
            }
            @Override public void onHomeFeatureToggled(HomeFeature feature, boolean checked) {
                if (feature == HomeFeature.BLUETOOTH_KEY) bluetoothKeySection.setVisitingFromNotification(false);
                updateHomeFeature(feature);
            }
            @Override public void onHomeLayoutModeChanged(HomeLayoutMode.Mode mode) {
                setHomeLayoutMode(mode);
            }
            @Override public void onPhoneGlassEffectChanged(boolean enabled) {
                dialogs.setMiuixGlassBlurEnabled(enabled);
                if (headerBlurView != null) headerBlurView.setBlurEnabled(enabled);
                if (miuixNavBar != null) miuixNavBar.setGlassBlurEnabled(enabled);
                if (themeClock != null) themeClock.refresh();
                syncMiuixHeaderScroll();
                invalidateGlassChrome();
            }
            @Override public void bindWidget() { MainActivity.this.bindWidget(); }
            @Override public void openWidgetConfiguration() { MainActivity.this.openWidgetConfiguration(); }
            @Override public void confirmRebindWidget() { MainActivity.this.confirmRebindWidget(); }
            @Override public void updateScreen() { MainActivity.this.updateScreen(); }
            @Override public void showBatteryGuide() { runtimeLogs.showBatteryGuide(); }
            @Override public void showLockGuide() { runtimeLogs.showLockGuide(); }
            @Override public void showNotificationKeepAliveGuide() { runtimeLogs.showNotificationKeepAliveGuide(); }
            @Override public String keepAliveReminderSubtitle() { return currentKeepAliveReminderSubtitle(); }
            @Override public void openKeepAliveReminderManager() { showKeepAliveHealthSheet(true); }
            @Override public void reopenOnboardingChecklist() {
                reopenOnboardingChecklistToHome();
            }
            @Override public void openShizukuSettings() {
                new TripSettings(MainActivity.this, app, dialogs, ui).show(
                        null, null, () -> {
                            updateScreen();
                            if (settingsOpen) settingsController.updateSettingsSummary();
                        });
            }
            @Override public void openRuntimeLogs() {
                setSettingsOpen(false);
                View logsPanel = homeFeaturePanels.get(HomeFeature.LOGS);
                if (homeLayoutMode == HomeLayoutMode.Mode.THREE_TAB) {
                    selectHomeTab(HomeLayoutMode.Tab.WEARABLE, false);
                    if (wearableTabScroll != null && logsPanel != null) {
                        wearableTabScroll.post(() -> wearableTabScroll.smoothScrollTo(0, Math.max(0, logsPanel.getTop())));
                    }
                } else {
                    if (!settingsController.showsHomeFeature(HomeFeature.LOGS)) {
                        homeDisplay.edit().putBoolean(HomeFeature.LOGS.key, true).apply();
                        updateHomeFeature(HomeFeature.LOGS);
                    }
                    if (homeScroll != null && logsPanel != null) {
                        homeScroll.post(() -> {
                            int y = logsPanel.getTop()
                                    + (homeFeatures == null ? 0 : homeFeatures.getTop())
                                    + (classicFeaturesHost == null ? 0 : classicFeaturesHost.getTop());
                            homeScroll.smoothScrollTo(0, Math.max(0, y));
                        });
                    }
                }
            }
            @Override public void checkForUpdates() {
                if (appUpdater != null) appUpdater.checkManually();
            }
            @Override public String officialNoticesSubtitle() { return currentOfficialNoticesSubtitle(); }
            @Override public void openOfficialNotices() { showOfficialNoticesSheet(); }
            @Override public boolean isRearScreenSupported() {
                return app.xiaomiRearCard() != null && app.xiaomiRearCard().isRearScreenSupported();
            }
            @Override public String rearScreenSettingsSubtitle() {
                return app.xiaomiRearCard() == null ? "" : app.xiaomiRearCard().settingsSummarySubtitle();
            }
            @Override public void openRearScreenSettings() {
                openRearScreenConfigurationFromEntry();
            }
        });
        appUpdater = new AppUpdateController(this, dialogs,
                getSharedPreferences(AppUpdater.PREFS_NAME, MODE_PRIVATE),
                new AppUpdateController.Host() {
                    @Override public boolean isScreenReady() { return controlScreenReady(); }
                    @Override public boolean isOtherDialogShowing() {
                        return (officialDialog != null && officialDialog.isShowing())
                                || (freeNoticeDialog != null && freeNoticeDialog.isShowing());
                    }
                    @Override public boolean isCoveredByOverlay() {
                        return settingsOpen || ledger.pageOpen()
                                || (brandCenter != null && brandCenter.pageOpen())
                                || app.needsBrandSelection();
                    }
                    @Override public WearDeviceMode wearDeviceMode() { return app.wearDeviceMode(); }
                    @Override public WearVersionTracker.Snapshot wearVersionSnapshot() { return app.wearVersionSnapshot(); }
                    @Override public void syncInstallerWearStatus() { app.syncInstallerWearStatus(); }
                    @Override public boolean isBlueOsLiteActive() { return app.isBlueOsLiteActive(); }
                    @Override public boolean isCompanionVehicleReady() {
                        return !app.needsBrandSelection() && app.widgets != null && app.widgets.primary() != null;
                    }
                    @Override public String companionBrandName() {
                        return app.needsBrandSelection() ? "" : app.brand.name;
                    }
                    @Override public void onLatestWearVersionKnown(String latestWearVersion) {
                        app.maybeRefreshWatchSelfUpdateCache();
                        wearableSection.refreshStatus();
                    }
                    @Override public boolean canDirectUpgradeAndroidWatch() {
                        PhoneWatchSelfUpdateCoordinator.PhoneUiState s = app.watchSelfUpdateUiState();
                        return s.shouldShowDirectWatchUpdateCta() && !s.needsInstallerAppopsOnce;
                    }
                    @Override public String directUpgradeAndroidWatchLabel() {
                        PhoneWatchSelfUpdateCoordinator.PhoneUiState s = app.watchSelfUpdateUiState();
                        return s.phoneCached ? "蓝牙一键升级手表" : "一键升级手表";
                    }
                    @Override public void triggerDirectUpgradeAndroidWatch() {
                        if (!app.hasService()) {
                            wearableSection.requestWearCommunication();
                        }
                        app.triggerOneTapWatchUpgrade();
                        Toast.makeText(MainActivity.this, "已发起手表蓝牙升级，可在穿戴卡片查看实时进度",
                                Toast.LENGTH_SHORT).show();
                    }
                });
        wearableSection.bindInstallerActions(
                appUpdater::openOrDownloadInstaller,
                appUpdater::cachedLatestWearVersion);
        onboardingSection = new OnboardingChecklistController(ui, homeDisplay,
                new OnboardingChecklistController.Actions() {
                    @Override public void chooseBrand() { MainActivity.this.chooseBrand(); }
                    @Override public void completeWidgetOrControlStep() {
                        if (app.needsBrandSelection()) {
                            MainActivity.this.chooseBrand();
                            return;
                        }
                        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
                        if (card == null) {
                            MainActivity.this.bindWidget();
                        } else if (app.widgets.needsConfiguration(card) && app.widgets.canConfigure(card)) {
                            MainActivity.this.openWidgetConfiguration();
                        } else if (!app.brand.readOnly() && !app.isArmed()) {
                            MainActivity.this.requestControlAuthorization();
                        }
                    }
                    @Override public void openKeepAliveGuide() { runtimeLogs.showBatteryGuide(); }
                    @Override public void scrollToWearableOrVoice() {
                        if (homeLayoutMode == HomeLayoutMode.Mode.THREE_TAB) {
                            selectHomeTab(HomeLayoutMode.tabForDeepLink(
                                    HomeLayoutMode.DeepLinkTarget.ONBOARDING_WEAR_STEP), true);
                            return;
                        }
                        if (!settingsController.showsHomeFeature(HomeFeature.WEARABLE)) {
                            homeDisplay.edit().putBoolean(HomeFeature.WEARABLE.key, true).apply();
                            updateHomeFeature(HomeFeature.WEARABLE);
                        }
                        LinearLayout wearPanel = wearableSection.panelView();
                        if (wearPanel != null && wearPanel.getVisibility() == View.VISIBLE) {
                            wearPanel.post(() -> wearPanel.requestRectangleOnScreen(
                                    new Rect(0, 0, wearPanel.getWidth(), dp(160)), true));
                        }
                    }
                    @Override public void openVideoTutorials() {
                        SocialFollowHub.show(MainActivity.this, dialogs, SocialFollowHub.Channel.BILIBILI);
                    }
                });
    }

    private void chooseBrand() {
        if (brandCenter != null) brandCenter.show();
    }

    AlertDialog.Builder dialogBuilder() { return dialogs.builder(); }

    boolean openBrandPack() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*"), IMPORT_BRAND_PACK_REQUEST);
            return true;
        } catch (ActivityNotFoundException unavailable) {
            toast("当前系统无法打开文件选择器");
            return false;
        }
    }

    void openQuarkBrandPacks() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(BrandCatalog.QUARK_SHARE_URL)));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            ClipboardManager clipboard = getSystemService(ClipboardManager.class);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("口袋车控夸克网盘", BrandCatalog.QUARK_SHARE_URL));
            }
            toast("未找到可用浏览器，已复制夸克网盘链接：" + BrandCatalog.QUARK_SHARE_URL);
        }
    }

    private List<BrandConfig> installedExternalBrandConfigs() {
        List<BrandConfig> externals = new ArrayList<>();
        if (app != null) {
            for (BrandConfig option : app.brandOptions()) {
                if (option != null && option.external()) {
                    externals.add(option);
                }
            }
        }
        return externals;
    }

    private List<BrandCatalog.Entry> availableCachedCatalogEntries() {
        if (brandCenter != null) {
            List<BrandCatalog.Entry> live = brandCenter.currentCatalogEntries();
            if (live != null && !live.isEmpty()) return live;
        }
        return BrandCatalog.readCachedEntries(this);
    }

    BrandDirectory.ExistingBrandMatch findExistingBrandByPackage(String packageName) {
        return BrandDirectory.findExistingBrandByPackage(
                packageName,
                BrandConfig.options(),
                installedExternalBrandConfigs(),
                availableCachedCatalogEntries());
    }

    BrandDirectory.ExistingBrandMatch findExistingBrandForUnlisted(String packageName, String summaryText) {
        List<BrandConfig> builtIns = BrandConfig.options();
        List<BrandConfig> externals = installedExternalBrandConfigs();
        List<BrandCatalog.Entry> cached = availableCachedCatalogEntries();
        BrandDirectory.ExistingBrandMatch byPkg = BrandDirectory.findExistingBrandByPackage(
                packageName, builtIns, externals, cached);
        if (byPkg != null) return byPkg;
        return BrandDirectory.findExistingBrandInText(summaryText, builtIns, externals, cached);
    }

    void openBrandCenterForExistingMatch(BrandDirectory.ExistingBrandMatch match) {
        setSettingsOpen(false);
        if (ledger != null && ledger.pageOpen()) {
            setLedgerOpen(false);
        }
        if (brandCenter != null) {
            brandCenter.focusExistingBrand(match);
        }
    }

    void showExistingBrandGuideDialog(BrandDirectory.ExistingBrandMatch match, Runnable onCancelBack) {
        if (match == null || isFinishing() || isDestroyed()) return;
        AlertDialog.Builder builder = dialogs.builder()
                .setTitle("「" + match.displayName() + "」已有适配支持")
                .setMessage(BrandDirectory.buildExistingBrandGuidanceMessage(match))
                .setNegativeButton("返回", (d, w) -> {
                    if (onCancelBack != null) onCancelBack.run();
                });
        if (match.isReadyOnDevice()) {
            builder.setPositiveButton("去品牌中心启用", (d, w) -> openBrandCenterForExistingMatch(match));
        } else {
            builder.setNeutralButton("去品牌中心下载/导入", (d, w) -> openBrandCenterForExistingMatch(match));
            builder.setPositiveButton("去夸克网盘下载", (d, w) -> {
                openBrandCenterForExistingMatch(match);
                openQuarkBrandPacks();
            });
        }
        AlertDialog shown = builder.create();
        shown.setOnCancelListener(d -> {
            if (onCancelBack != null) onCancelBack.run();
        });
        shown.show();
    }

    void confirmBrandChange(BrandConfig selected) {
        if (selected == null) return;
        if (pendingAddNewVehicleFromGarage) {
            pendingAddNewVehicleFromGarage = false;
            if (brandCenter != null && brandCenter.pageOpen()) brandCenter.close();
            if (vehicleGarage != null) {
                vehicleGarage.showAddVehicleDialog(selected);
                return;
            }
        }
        List<VehicleProfile> existingForTarget = app.boundVehiclesForBrand(selected.id);
        boolean hasExistingVehicle = !existingForTarget.isEmpty();
        boolean targetHasSaved = hasExistingVehicle || app.hasSavedBrandProfile(selected);
        String categoryLabel = selected.isTwoWheel() ? "两轮电动车" : "车辆";
        String msg = hasExistingVehicle
                ? ("将切换至已绑定的「" + existingForTarget.get(0).displayName() + "」（" + selected.name
                        + "）。当前「" + app.vehicleName() + "」的小组件绑定与车控授权将自动保留在多车车库中，切回时无需重新授权。")
                : ("将向多车车库添加" + selected.name + categoryLabel + "并切换至该座驾。当前「"
                        + app.vehicleName() + "」的小组件绑定与车控授权将原样保留（切车不撤防）。"
                        + (targetHasSaved ? "\n\n检测到历史保存配置，将自动恢复。" : ""));
        AlertDialog.Builder builder = dialogs.builder()
                .setTitle((hasExistingVehicle ? "切换到" : "添加并切换到") + selected.name + "？")
                .setMessage(msg)
                .setNegativeButton("取消", null)
                .setPositiveButton(hasExistingVehicle ? "切换座驾" : "添加并切换",
                        (dialog, which) -> selectBrand(selected));
        if (hasExistingVehicle) {
            builder.setNeutralButton("再添一辆" + selected.name,
                    (dialog, which) -> confirmAddAdditionalSameBrandVehicle(selected));
        }
        builder.show();
    }

    void confirmAddAdditionalSameBrandVehicle(BrandConfig targetBrand) {
        if (targetBrand == null) return;
        pendingAddNewVehicleFromGarage = false;
        if (brandCenter != null && brandCenter.pageOpen()) brandCenter.close();
        if (vehicleGarage != null) {
            vehicleGarage.showAddVehicleDialog(targetBrand);
            return;
        }
        addAdditionalSameBrandVehicle(targetBrand);
    }

    private void addAdditionalSameBrandVehicle(BrandConfig targetBrand) {
        if (pendingBind != NO_WIDGET && app.widgets != null) app.widgets.cancelBind(pendingBind);
        pendingBind = NO_WIDGET;
        if (brandCenter != null && brandCenter.pageOpen()) brandCenter.close();
        settingsOpen = false;
        VehicleProfile created = app.addNewVehicleForBrand(targetBrand, "");
        if (created != null) {
            toast("已添加「" + created.displayName() + "」，请绑定对应官方小组件");
        }
        recreate();
    }

    void selectBrand(BrandConfig selected) {
        if (pendingBind != NO_WIDGET && app.widgets != null) app.widgets.cancelBind(pendingBind);
        pendingBind = NO_WIDGET;
        if (brandCenter != null && brandCenter.pageOpen()) brandCenter.close();
        settingsOpen = false;
        app.selectBrand(selected);
        recreate();
    }

    void showBrandIcon(TextView view, BrandConfig brand, int sizeDp) {
        Drawable icon = brandIcon(brand);
        int size = dp(sizeDp);
        icon.setBounds(0, 0, size, size);
        view.setCompoundDrawablePadding(dp(7));
        view.setCompoundDrawablesRelative(icon, null, view.getCompoundDrawablesRelative()[2], null);
    }

    Drawable brandIcon(BrandConfig brand) {
        if (brand == BrandConfig.LYNKCO) return getDrawable(R.drawable.ic_brand_lynkco);
        if (brand == BrandConfig.ZEEKR) return getDrawable(R.drawable.ic_brand_zeekr);
        if (brand.external() && brand.pack != null) {
            Bitmap bitmap = BrandIcons.cachedBitmap(this, brand.pack);
            if (bitmap != null) return new BitmapDrawable(getResources(), bitmap);
        }
        PackageManager packages = getPackageManager();
        try {
            Intent launcher = packages.getLaunchIntentForPackage(brand.packageName);
            if (launcher != null) {
                Drawable icon = packages.getActivityIcon(launcher);
                if (!isSystemAppIcon(packages, icon)) return icon;
            }
            Drawable icon = packages.getApplicationIcon(brand.packageName);
            if (!isSystemAppIcon(packages, icon)) return icon;
        } catch (PackageManager.NameNotFoundException unavailable) {
            // The official app may be missing or have been removed since the last load.
        }
        if (brand.external()) return brandInitialIcon(brand.name);
        return getDrawable(brand == BrandConfig.GEELY ? R.drawable.ic_brand_geely : R.drawable.ic_brand_galaxy);
    }

    private Drawable brandInitialIcon(String name) {
        int size = dp(96);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint background = new Paint(Paint.ANTI_ALIAS_FLAG);
        background.setColor(Color.rgb(42, 52, 64));
        float radius = size * 0.22f;
        canvas.drawRoundRect(0, 0, size, size, radius, radius, background);
        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(Color.WHITE);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setTextSize(size * 0.46f);
        String initial = name == null || name.isBlank() ? "车" : name.substring(0, 1);
        Paint.FontMetrics metrics = text.getFontMetrics();
        canvas.drawText(initial, size / 2f, size / 2f - (metrics.ascent + metrics.descent) / 2f, text);
        return new BitmapDrawable(getResources(), bitmap);
    }

    private static boolean isSystemAppIcon(PackageManager packages, Drawable icon) {
        if (Build.VERSION.SDK_INT >= 30) return packages.isDefaultApplicationIcon(icon);
        Drawable.ConstantState state = icon.getConstantState();
        return state != null && state.equals(packages.getDefaultActivityIcon().getConstantState());
    }

    @Override protected void onStart() {
        super.onStart();
        themeClock.start();
        app.setScreen(true, this::updateScreen, this::onKeyTelemetryUpdated);
        updateScreen();
        handleConfirmationIntent(getIntent());
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (app.widgets != null && app.widgets.onHostResumed()) {
            updateScreen();
        }
        if (probeSandbox != null) probeSandbox.onHostResumed();
        runtimeLogs.startWifiMonitoring();
        ledger.refresh();
        parkingNotificationsBlocked = ParkingAlarmRecovery.blockedOnResume(app,
                parkingNotificationsBlocked == null || parkingNotificationsBlocked);
        updateParkingCard();
        updateHomeFeature(HomeFeature.BLUETOOTH_KEY);
        app.syncNotificationListener();
        if (app.xiaomiRearCard() != null) app.xiaomiRearCard().onHostResumed(this::updateScreen);
        if (app.link != null) app.link.onHostUiForeground();
        if (wearableSection != null) wearableSection.onHostResumed();
        if (vehicleNameText != null) showBrandIcon(vehicleNameText, app.brand, 20);
        if (homeBrand != null) showBrandIcon(homeBrand, app.brand, 22);
        refreshTopHeaderKeepAliveCapsule();
        settingsController.updateSettingsSummary();
        settingsController.applyRecentTaskVisibility(app.hideFromRecents());
        voiceSection.updateVoiceControls();
        voiceSection.refreshCopyPageIfOpen();
        if (nfcSection != null) nfcSection.refreshSummary();
        if (quickTilesSection != null) quickTilesSection.refreshTilesPanel();
        if (app.xiaomiRearCard() != null) {
            app.xiaomiRearCard().displayHelper().refreshFocusPermissionAsync(() -> {
                if (resumed && xiaomiRearStagePage != null && cockpitStage != null && cockpitStage.isShowingRearCard()) {
                    updateScreen();
                }
            });
        }
        LauncherShortcuts.sync(this, app);
        Intent entry = getIntent();
        if (entry != null && GalaxyLiveIsland.OPEN.equals(entry.getAction())) {
            entry.setAction(null);
            if (app.brand == BrandConfig.GALAXY || app.brand == BrandConfig.LYNKCO || app.genericKey.supportedForCurrentBrand()) {
                bluetoothKeySection.setVisitingFromNotification(true);
                if (brandCenter != null && brandCenter.pageOpen() && !app.needsBrandSelection()) {
                    brandCenter.close();
                }
                if (ledger.pageOpen()) setLedgerOpen(false);
                setSettingsOpen(false);
                if (homeLayoutMode == HomeLayoutMode.Mode.THREE_TAB) {
                    selectHomeTab(HomeLayoutMode.tabForDeepLink(
                            HomeLayoutMode.DeepLinkTarget.BLUETOOTH_KEY_NOTIFICATION), false);
                }
                updateHomeFeature(HomeFeature.BLUETOOTH_KEY);
                LinearLayout keyPanel = bluetoothKeySection.panelView();
                if (keyPanel != null) {
                    keyPanel.post(() -> keyPanel.requestRectangleOnScreen(
                            new Rect(0, 0, keyPanel.getWidth(), dp(96)), true));
                }
            }
        }
        app.syncInstallerWearStatus();
        handleConfirmationIntent(entry);
        handleWearInstallerReturn(entry);
        if (brandCenter != null && entry != null) brandCenter.handleDeepLink(entry);
        if (app.wearServiceEnabled() && !app.hasService()) app.tryResumeWearCommunication();
        app.tryResumeKeyMonitoring();
        bluetoothKeySection.continuePendingPermissionAction();
        bluetoothKeySection.resumePendingKeyBindings();
        maybeShowFreeNotice();
        maybeShowUrgentOfficialNoticePopup();
        OfficialNoticeCenter.maybeFetchInForeground(noticePrefs, false, () -> {
            if (!isFinishing() && !isDestroyed()) {
                refreshTopHeaderKeepAliveCapsule();
                if (settingsOpen && settingsController != null) {
                    settingsController.updateSettingsSummary();
                }
                maybeShowUrgentOfficialNoticePopup();
            }
        });
        if (appUpdater != null) {
            appUpdater.continuePendingInstall();
            appUpdater.maybeAutoCheck();
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleConfirmationIntent(intent);
        handleWearInstallerReturn(intent);
        if (brandCenter != null) brandCenter.handleDeepLink(intent);
    }

    private void handleWearInstallerReturn(Intent intent) {
        if (wearableSection == null || !wearableSection.handleInstallerReturnIntent(intent)) {
            return;
        }
        if (brandCenter != null && brandCenter.pageOpen() && !app.needsBrandSelection()) {
            brandCenter.close();
        }
        if (ledger.pageOpen()) setLedgerOpen(false);
        setSettingsOpen(false);
        if (homeLayoutMode == HomeLayoutMode.Mode.THREE_TAB) {
            selectHomeTab(HomeLayoutMode.tabForDeepLink(
                    HomeLayoutMode.DeepLinkTarget.WEAR_INSTALLER_RETURN), true);
        } else if (!settingsController.showsHomeFeature(HomeFeature.WEARABLE)) {
            homeDisplay.edit().putBoolean(HomeFeature.WEARABLE.key, true).apply();
        }
        updateHomeFeature(HomeFeature.WEARABLE);
        LinearLayout wearPanel = wearableSection.panelView();
        if (wearPanel != null && wearPanel.getVisibility() == View.VISIBLE) {
            wearPanel.post(() -> wearPanel.requestRectangleOnScreen(
                    new Rect(0, 0, wearPanel.getWidth(), dp(140)), true));
        }
    }

    @Override protected void onPause() {
        resumed = false;
        if (parkingCard != null) parkingCard.removeCallbacks(parkingTick);
        bluetoothKeySection.stopRehearsal();
        if (app.widgets != null) app.widgets.onHostPaused();
        if (probeSandbox != null) probeSandbox.onHostPaused();
        runtimeLogs.stopWifiMonitoring();
        voiceSection.onPause();
        super.onPause();
    }

    @Override protected void onStop() {
        bluetoothKeySection.setVisitingFromNotification(false);
        themeClock.stop();
        voiceSection.onStop();
        app.setScreen(false, null, null);
        super.onStop();
    }

    private void onKeyTelemetryUpdated() {
        if (isFinishing() || isDestroyed()) return;
        updateHomeFeature(HomeFeature.BLUETOOTH_KEY);
        refreshTopHeaderKeepAliveCapsule();
        if (settingsOpen) {
            settingsController.updateSettingsSummary();
        }
    }

    @Override protected void onDestroy() {
        if (appUpdater != null) {
            appUpdater.onDestroy();
            appUpdater = null;
        }
        if (authorizationDialog != null) authorizationDialog.dismiss();
        if (freeNoticeDialog != null) {
            freeNoticeDialog.dismiss();
            freeNoticeDialog = null;
        }
        if (probeSandbox != null) probeSandbox.onDestroy();
        if (brandCenter != null) brandCenter.destroy();
        ledger.destroy();
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        ledger.saveState(state);
        if (brandCenter != null) brandCenter.saveState(state);
        state.putInt(BIND_ID, pendingBind);
        if (app.widgets != null) app.widgets.saveConfigureState(state);
        state.putBoolean(SETTINGS_OPEN, settingsOpen);
        super.onSaveInstanceState(state);
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (brandCenter != null && brandCenter.pageOpen()) {
            if (!app.needsBrandSelection()) brandCenter.close();
            else super.onBackPressed();
        } else if (ledger.pageOpen()) setLedgerOpen(false);
        else if (settingsOpen) setSettingsOpen(false);
        else if (HomeLayoutMode.shouldInterceptBackToCockpit(homeLayoutMode, activeHomeTab, false)) {
            selectHomeTab(HomeLayoutMode.Tab.COCKPIT, false, true);
        } else super.onBackPressed();
    }

    private View buildScreen() {
        homeRoot = new FrameLayout(this);
        homeRoot.setClipChildren(false);
        homeRoot.setClipToPadding(false);

        // Scene layer holds backdrop + 3-tab swipe deck (excluded from chrome overlays to enable zero-recursion live blur)
        sceneLayer = new FrameLayout(this);
        homeBackdrop = new ImageView(this);
        homeBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        homeBackdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        sceneLayer.addView(homeBackdrop, new FrameLayout.LayoutParams(-1, -1));

        homeFade = new View(this);
        homeFade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        sceneLayer.addView(homeFade, new FrameLayout.LayoutParams(-1, dp(248), Gravity.TOP));

        CockpitPullRefreshScrollView scroll = new CockpitPullRefreshScrollView(
                this,
                ui,
                this::resolveCockpitPullAvailability,
                () -> cockpitCard != null && cockpitCard.isRefreshSpinning(),
                this::refreshCockpitReading,
                () -> {
                    if (demoCockpit != null && demoCockpit.isInlineActive()) {
                        demoCockpit.triggerManualRefresh();
                    }
                },
                this::invalidateGlassChrome);
        homeScroll = scroll;
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        navScrollHideTracker = BottomNavScrollHideTracker.forDensity(
                getResources().getDisplayMetrics().density);
        scroll.setOnScrollChangeListener((v, sx, sy, osx, osy) -> {
            onHomeTabVerticalScroll(HomeLayoutMode.Tab.COCKPIT, scroll, sy);
            if (ledger.floatingButton().getVisibility() != View.GONE) ledger.showHomeFabIfClear();
            syncMiuixHeaderScroll();
            invalidateGlassChrome();
        });

        seamlessTabScroll = new ScrollView(this);
        seamlessTabScroll.setFillViewport(false);
        seamlessTabScroll.setClipToPadding(false);
        seamlessTabScroll.setVerticalScrollBarEnabled(false);
        seamlessTabScroll.setVisibility(View.GONE);
        seamlessTabScroll.setOnScrollChangeListener((v, sx, sy, osx, osy) -> {
            onHomeTabVerticalScroll(HomeLayoutMode.Tab.SEAMLESS, seamlessTabScroll, sy);
            syncMiuixHeaderScroll();
            invalidateGlassChrome();
        });
        seamlessTabScreen = column();
        seamlessTabScroll.addView(seamlessTabScreen, new ScrollView.LayoutParams(-1, -2));

        wearableTabScroll = new ScrollView(this);
        wearableTabScroll.setFillViewport(false);
        wearableTabScroll.setClipToPadding(false);
        wearableTabScroll.setVerticalScrollBarEnabled(false);
        wearableTabScroll.setVisibility(View.GONE);
        wearableTabScroll.setOnScrollChangeListener((v, sx, sy, osx, osy) -> {
            onHomeTabVerticalScroll(HomeLayoutMode.Tab.WEARABLE, wearableTabScroll, sy);
            syncMiuixHeaderScroll();
            invalidateGlassChrome();
        });
        wearableTabScreen = column();
        wearableTabScroll.addView(wearableTabScreen, new ScrollView.LayoutParams(-1, -2));

        LinearLayout screen = column();
        scroll.addView(screen, new ScrollView.LayoutParams(-1, -2));
        scroll.bindContentView(screen);

        tabDeck = new MiuixThreeTabDeck(
                this,
                scroll,
                seamlessTabScroll,
                wearableTabScroll,
                scroll::setGhostKeepAlive,
                this::onTabDeckPositionChanged,
                this::onUserSwipedToHomeTab);
        sceneLayer.addView(tabDeck, new FrameLayout.LayoutParams(-1, -1));
        homeRoot.addView(sceneLayer, new FrameLayout.LayoutParams(-1, -1));

        int horizontal = dp(GalaxyWidgets.screenPaddingDp(this));
        int[] barInsets = new int[]{0, 0, 0, 0}; // left, top, right, bottom

        themeStyles.bind(sceneLayer, (target, palette) -> {
            int bg = PhoneUiKit.surfaceColor(PhoneUiKit.BG, palette);
            target.setBackgroundColor(bg);
            if (headerBlurView != null) headerBlurView.setFallbackBaseColor(bg);
            if (miuixNavBar != null) miuixNavBar.setBackdropFallbackColor(bg);
        });

        // Overlapping Pinned MIUIX Frosted-Glass Header Bar strictly anchored to headerColumn height
        headerGlassHost = new AnchoredGlassBarHost(this);
        headerBlurView = new BackdropBlurView(this, dp(16), 0f);
        headerBlurView.setSourceView(sceneLayer);
        headerBlurView.setBlurEnabled(MiuixUiPrimitives.isPhoneGlassEnabled(homeDisplay));
        headerBlurView.setAlpha(0f);
        headerBlurView.setVisibility(View.INVISIBLE);
        headerGlassHost.addView(headerBlurView, new FrameLayout.LayoutParams(-1, -1));

        headerTintView = new View(this);
        headerTintView.setAlpha(0f);
        headerTintView.setVisibility(View.INVISIBLE);
        headerTintView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        headerGlassHost.addView(headerTintView, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout headerColumn = column();
        LinearLayout vehicleHeader = row();
        vehicleHeaderBar = vehicleHeader;
        vehicleHeader.setPadding(horizontal, dp(10), horizontal, dp(6));
        FrameLayout leftGarageSlot = new FrameLayout(this);
        vehicleNameText = text(
                TopHeaderAndCarAudioPolicy.formatTopGarageCapsuleTitle(app.needsBrandSelection(), app.vehicleName()),
                17, INK, true);
        vehicleNameText.setSingleLine(true);
        vehicleNameText.setEllipsize(TextUtils.TruncateAt.END);
        vehicleNameText.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        vehicleNameText.setPaddingRelative(dp(11), 0, dp(10), 0);
        vehicleNameText.setFocusable(true);
        Drawable brandChevron = getDrawable(R.drawable.ic_chevron_down);
        if (brandChevron != null) {
            Drawable trailing = brandChevron.mutate();
            trailing.setBounds(0, 0, dp(13), dp(13));
            vehicleNameText.setCompoundDrawablesRelative(null, null, trailing, null);
            homeBrandChevron = trailing;
        }
        showBrandIcon(vehicleNameText, app.brand, 20);
        vehicleNameText.setContentDescription(
                TopHeaderAndCarAudioPolicy.formatTopGarageCapsuleAccessibilityLabel(
                        app.needsBrandSelection(), app.brand.name, app.vehicleName(), app.boundVehicles().size()));
        HandheldMotion.attachSpringPress(vehicleNameText);
        vehicleNameText.setOnClickListener(v -> {
            if (TopHeaderAndCarAudioPolicy.resolveTopCapsuleTarget(app.needsBrandSelection())
                    == TopHeaderAndCarAudioPolicy.TopCapsuleTarget.BRAND_CENTER) {
                pendingAddNewVehicleFromGarage = false;
                chooseBrand();
            } else if (vehicleGarage != null) {
                vehicleGarage.showGarageManagerDialog();
            }
        });
        leftGarageSlot.addView(vehicleNameText,
                new FrameLayout.LayoutParams(-2, dp(40), Gravity.START | Gravity.CENTER_VERTICAL));
        vehicleHeader.addView(leftGarageSlot, new LinearLayout.LayoutParams(0, dp(44), 1));

        String brandLabel = app.brand == BrandConfig.GEELY ? "吉利" : app.brand.name;
        homeBrand = text(brandLabel, 13, INK, true);
        homeBrand.setVisibility(
                TopHeaderAndCarAudioPolicy.shouldShowSeparateRightBrandCapsule() ? View.VISIBLE : View.GONE);
        vehicleHeader.addView(homeBrand, new LinearLayout.LayoutParams(-2, dp(38)));

        headerKeepAliveCapsule = new LinearLayout(this);
        headerKeepAliveCapsule.setOrientation(LinearLayout.HORIZONTAL);
        headerKeepAliveCapsule.setGravity(Gravity.CENTER_VERTICAL);
        headerKeepAliveCapsule.setPaddingRelative(dp(11), 0, dp(10), 0);
        headerKeepAliveCapsule.setFocusable(true);
        headerKeepAliveCapsule.setClickable(true);
        headerKeepAliveCapsule.setVisibility(View.GONE);

        headerKeepAliveBellIcon = new ImageView(this);
        headerKeepAliveBellIcon.setImageResource(R.drawable.ic_header_bell);
        headerKeepAliveBellIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        headerKeepAliveBellIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        headerKeepAliveCapsule.addView(
                headerKeepAliveBellIcon,
                new LinearLayout.LayoutParams(dp(18), dp(18)));

        headerKeepAliveBadgeText = new TextView(this);
        headerKeepAliveBadgeText.setText("1");
        headerKeepAliveBadgeText.setTextSize(10.5f);
        headerKeepAliveBadgeText.setTypeface(Typeface.DEFAULT_BOLD);
        headerKeepAliveBadgeText.setSingleLine(true);
        headerKeepAliveBadgeText.setIncludeFontPadding(false);
        headerKeepAliveBadgeText.setGravity(Gravity.CENTER);
        headerKeepAliveBadgeText.setMinimumWidth(dp(17));
        headerKeepAliveBadgeText.setPaddingRelative(dp(4), 0, dp(4), 0);
        headerKeepAliveBadgeText.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams keepAliveBadgeLp = new LinearLayout.LayoutParams(-2, dp(17));
        keepAliveBadgeLp.setMarginStart(dp(5));
        headerKeepAliveCapsule.addView(headerKeepAliveBadgeText, keepAliveBadgeLp);

        HandheldMotion.attachSpringPress(headerKeepAliveCapsule);
        headerKeepAliveCapsule.setOnClickListener(v -> showKeepAliveHealthSheet());
        LinearLayout.LayoutParams healthBounds = new LinearLayout.LayoutParams(
                -2, dp(TopHeaderAndCarAudioPolicy.HEADER_NOTIFICATION_HEIGHT_DP));
        healthBounds.setMarginStart(dp(6));
        vehicleHeader.addView(headerKeepAliveCapsule, healthBounds);

        headerSettingsButton = addHeaderIcon(
                vehicleHeader, R.drawable.ic_settings, "设置", () -> setSettingsOpen(true), true);
        themeStyles.bind(vehicleHeader, (view, palette) -> {
            activeHeaderPalette = palette;
            syncMiuixHeaderScroll();
        });
        headerColumn.addView(vehicleHeader, new LinearLayout.LayoutParams(-1, -2));

        vehicleHeaderDivider = new View(this);
        vehicleHeaderDivider.setAlpha(0f);
        vehicleHeaderDivider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        themeStyles.bind(vehicleHeaderDivider, (target, palette) ->
                target.setBackgroundColor(MiuixUiPrimitives.headerHairlineDividerColor(palette)));
        headerColumn.addView(vehicleHeaderDivider, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));
        headerGlassHost.addView(headerColumn, new FrameLayout.LayoutParams(-1, -2));
        headerGlassHost.setAnchorContentView(headerColumn);
        homeRoot.addView(headerGlassHost, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        navigationShade = new View(this);
        navigationShade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        homeRoot.addView(navigationShade, new FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM));

        miuixNavBar = new MiuixNavigationBar(
                this,
                ui,
                tab -> selectHomeTab(tab, false, true),
                this::onNavBarScrubPositionChanged,
                this::onNavBarScrubSettled);
        miuixNavBar.setBackdropBlurSource(sceneLayer);
        miuixNavBar.setOnHideFractionChangedListener(fraction -> syncLedgerFabForDeckPosition());
        FrameLayout.LayoutParams navBarBounds = new FrameLayout.LayoutParams(-1, dp(58), Gravity.BOTTOM);
        navBarBounds.setMarginStart(horizontal);
        navBarBounds.setMarginEnd(horizontal);
        navBarBounds.bottomMargin = dp(10);
        homeRoot.addView(miuixNavBar, navBarBounds);

        View ledgerButton = ledger.floatingButton();
        int ledgerButtonSize = dp(LedgerScreen.FAB_SIZE_DP);
        FrameLayout.LayoutParams ledgerButtonBounds = new FrameLayout.LayoutParams(ledgerButtonSize, ledgerButtonSize,
                Gravity.END | Gravity.BOTTOM);
        ledgerButtonBounds.setMarginEnd(horizontal);
        ledgerButtonBounds.bottomMargin = dp(14);
        homeRoot.addView(ledgerButton, ledgerButtonBounds);
        View.OnLayoutChangeListener syncLedgerPosition = (v, l, t, r, b, oldL, oldT, oldR, oldB) ->
                syncLedgerFabForDeckPosition();
        ledger.homePanel().addOnLayoutChangeListener(syncLedgerPosition);
        ledgerButton.addOnLayoutChangeListener(syncLedgerPosition);

        Runnable updateLedgerSpacing = () -> {
            int sideL = horizontal + barInsets[0];
            int sideR = horizontal + barInsets[2];
            int topContentPad = barInsets[1] + dp(66);
            int navigation = navigationShade.getLayoutParams().height;
            int navExtra = dp(HomeLayoutMode.extraBottomScrollPaddingDp(homeLayoutMode));
            int cockpitBottom = dp(settingsController.showsHomeLedger() ? 84 : 24) + navExtra + navigation;

            vehicleHeader.setPadding(sideL, barInsets[1] + dp(10), sideR, dp(6));
            screen.setPadding(sideL, topContentPad, sideR, cockpitBottom);
            seamlessTabScreen.setPadding(sideL, topContentPad, sideR, dp(24) + navExtra + navigation);
            wearableTabScreen.setPadding(sideL, topContentPad, sideR, dp(24) + navExtra + navigation);

            int fabExtra = dp(HomeLayoutMode.extraLedgerFabBottomMarginDp(homeLayoutMode));
            int desiredFabBottom = dp(14) + fabExtra + navigation;
            if (ledgerButtonBounds.bottomMargin != desiredFabBottom) {
                ledgerButtonBounds.bottomMargin = desiredFabBottom;
                ledgerButton.setLayoutParams(ledgerButtonBounds);
            }
            syncLedgerFabForDeckPosition();
        };
        ledgerSpacing = updateLedgerSpacing;
        updateLedgerSpacing.run();

        if (Build.VERSION.SDK_INT >= 30) {
            homeRoot.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bounds = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                barInsets[0] = bounds.left;
                barInsets[1] = bounds.top;
                barInsets[2] = bounds.right;
                barInsets[3] = bounds.bottom;
                ViewGroup.LayoutParams shade = navigationShade.getLayoutParams();
                if (shade.height != bounds.bottom) {
                    shade.height = bounds.bottom;
                    navigationShade.setLayoutParams(shade);
                }
                int sideStart = horizontal + bounds.left;
                int sideEnd = horizontal + bounds.right;
                int navBottom = dp(10) + bounds.bottom;
                if (navBarBounds.leftMargin != sideStart
                        || navBarBounds.rightMargin != sideEnd
                        || navBarBounds.bottomMargin != navBottom) {
                    navBarBounds.leftMargin = sideStart;
                    navBarBounds.rightMargin = sideEnd;
                    navBarBounds.bottomMargin = navBottom;
                    miuixNavBar.setLayoutParams(navBarBounds);
                }
                miuixNavBar.refreshHideTranslationPx(resolveNavBarHideTranslationPx());
                int endInset = homeRoot.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? bounds.left : bounds.right;
                int end = horizontal + endInset;
                if (ledgerButtonBounds.getMarginEnd() != end) {
                    ledgerButtonBounds.setMarginEnd(end);
                    ledgerButton.setLayoutParams(ledgerButtonBounds);
                }
                updateLedgerSpacing.run();
                return insets;
            });
        }

        if (onboardingSection != null) {
            add(screen, onboardingSection.buildCard(), 10);
        }

        add(screen, vehicleGarage.buildStandaloneFleetStrip(), 8);

        cockpitSwitcherBar = buildCockpitSwitcherBar();
        cockpitSwitcherBar.setVisibility(View.GONE);
        add(screen, cockpitSwitcherBar, 8);

        standaloneAntiCrossoverBanner = text("", 13, INK, true);
        standaloneAntiCrossoverBanner.setPadding(dp(13), dp(9), dp(13), dp(9));
        standaloneAntiCrossoverBanner.setFocusable(true);
        standaloneAntiCrossoverBanner.setOnClickListener(v -> handleAntiCrossoverInteraction());
        themeStyles.bind(standaloneAntiCrossoverBanner, (view, palette) -> {
            int bg = palette == ThemeStyles.DAY ? 0xffffe0b3 : 0xff492810;
            int fg = palette == ThemeStyles.DAY ? 0xff8d4b13 : 0xffffbd69;
            view.setBackground(rounded(bg, 12));
            ((TextView) view).setTextColor(fg);
        });
        standaloneAntiCrossoverBanner.setVisibility(View.GONE);
        add(screen, standaloneAntiCrossoverBanner, 8);

        widgetContainer = new PhoneCockpitCard.KeepAliveWidgetContainer(this, dp(20));
        cockpitCard = new PhoneCockpitCard(
                this,
                ui,
                this::refreshCockpitReading,
                () -> wearableSection.openWearDialStudio(this::updateScreen),
                this::requestControlAuthorization,
                this::onCockpitTileClicked);
        cockpitCard.bindFleetCallbacks(
                this::onFleetCapsuleTapped,
                this::showFleetVehicleManageDialog,
                this::handleAntiCrossoverInteraction,
                () -> vehicleGarage.showGarageManagerDialog());
        if (homeScroll != null) {
            homeScroll.setOnPullTakeoverExistingRefresh(
                    cockpitCard::handoffRefreshFeedbackToPullIndicator);
        }
        cockpitCard.setOnRefreshStateChangedListener(state -> {
            if (homeScroll != null) {
                homeScroll.onCockpitRefreshStateChanged(state);
            }
        });
        xiaomiRearStagePage = new XiaomiRearStagePageView(
                this,
                ui,
                dialogs,
                this::toast,
                () -> wearableSection.openWearDialStudio(this::updateScreen, WearDialStudioModel.EntrySource.REAR_CARD),
                this::updateScreen);
        rearDiscoveryBanner = buildRearDiscoveryBanner();
        rearDiscoveryBanner.root.setVisibility(View.GONE);
        add(screen, rearDiscoveryBanner.root, 8);

        cockpitStage = new PhoneCockpitCard.StageView(
                this, ui, widgetContainer, cockpitCard, xiaomiRearStagePage, dp(app.brand.heightDp), this::selectCockpitStagePage);
        cockpitStage.setVisibility(View.GONE);
        add(screen, cockpitStage, 8);
        readOnlyStatus = text("", 16, INK, false);
        readOnlyStatus.setVisibility(View.GONE);
        add(screen, readOnlyStatus, 12);

        add(screen, runtimeLogs.buildWeakWifiBanner(), 8);

        pendingConfirmationBanner = text("", 14, INK, true);
        pendingConfirmationBanner.setPadding(dp(14), dp(11), dp(14), dp(11));
        pendingConfirmationBanner.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        themeStyles.bind(pendingConfirmationBanner, (view, palette) -> {
            int bg = palette == ThemeStyles.DAY ? 0xffffe0b3 : 0xff492810;
            int fg = palette == ThemeStyles.DAY ? 0xff8d4b13 : 0xffffbd69;
            view.setBackground(rounded(bg, 12));
            ((TextView) view).setTextColor(fg);
        });
        pendingConfirmationBanner.setVisibility(View.GONE);
        add(screen, pendingConfirmationBanner, 8);

        urgentOfficialNoticeBanner = text("", 13, INK, true);
        urgentOfficialNoticeBanner.setPadding(dp(14), dp(10), dp(14), dp(10));
        urgentOfficialNoticeBanner.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        themeStyles.bind(urgentOfficialNoticeBanner, (view, palette) -> {
            int bg = palette == ThemeStyles.DAY ? 0xffffe4e6 : 0xff451218;
            int fg = palette == ThemeStyles.DAY ? 0xffb91c1c : 0xfffca5a5;
            view.setBackground(rounded(bg, 12));
            ((TextView) view).setTextColor(fg);
        });
        urgentOfficialNoticeBanner.setVisibility(View.GONE);
        add(screen, urgentOfficialNoticeBanner, 8);

        departureCard = text("", 13, INK, true);
        departureCard.setPadding(dp(14), dp(11), dp(14), dp(11));
        departureCard.setVisibility(View.GONE);
        departureCard.setOnClickListener(view -> showDepartureGuard());
        ui.bindSurface(departureCard, PhoneUiKit.PANEL, 16);
        HandheldMotion.attachSpringPress(departureCard);
        add(screen, departureCard, 8);

        officialUpgradeBanner = text("", 13, INK, true);
        officialUpgradeBanner.setPadding(dp(14), dp(10), dp(14), dp(10));
        themeStyles.bind(officialUpgradeBanner, (view, palette) -> {
            int bg = palette == ThemeStyles.DAY ? 0xffffe0b3 : 0xff492810;
            int fg = palette == ThemeStyles.DAY ? 0xff8d4b13 : 0xffffbd69;
            view.setBackground(rounded(bg, 12));
            ((TextView) view).setTextColor(fg);
        });
        officialUpgradeBanner.setOnClickListener(view -> showOfficialUpgradeAlertDialog());
        officialUpgradeBanner.setVisibility(View.GONE);
        add(screen, officialUpgradeBanner, 8);

        LinearLayout cockpitQuickRow = row();
        cockpitQuickRow.setBaselineAligned(false);

        parkingCardHost = row();
        parkingCardHost.setPadding(dp(15), dp(12), dp(13), dp(12));
        parkingCardHost.setClickable(true);
        parkingCardHost.setFocusable(true);
        parkingCardHost.setOnClickListener(view -> startActivity(new Intent(this, ParkingActivity.class)
                .putExtra("owner", app.activeVehicleId())));
        ui.bindSurface(parkingCardHost, PhoneUiKit.PANEL, 22);
        HandheldMotion.attachSpringPress(parkingCardHost);

        ImageView parkingIcon = buildCardHeaderAccentIcon(R.drawable.ic_ledger_parking);
        parkingCardHost.addView(parkingIcon, new LinearLayout.LayoutParams(dp(21), dp(21)));

        parkingCardCopyBox = row();
        LinearLayout.LayoutParams parkingCopyBoxLp = new LinearLayout.LayoutParams(0, -2, 1f);
        parkingCopyBoxLp.setMarginStart(dp(8));
        parkingCopyBoxLp.setMarginEnd(dp(4));

        parkingCard = text("停车记忆卡", 15, INK, true);
        parkingCard.setSingleLine(true);
        parkingCard.setEllipsize(android.text.TextUtils.TruncateAt.END);
        parkingCardCopyBox.addView(parkingCard, new LinearLayout.LayoutParams(0, -2, 1f));

        parkingCardSubtitle = text("拍照或手填车位", 12, MUTED, false);
        parkingCardSubtitle.setSingleLine(true);
        parkingCardSubtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        parkingCardCopyBox.addView(parkingCardSubtitle, new LinearLayout.LayoutParams(-2, -2));

        parkingCardHost.addView(parkingCardCopyBox, parkingCopyBoxLp);
        parkingCardHost.addView(buildTrailingChevronIcon(), new LinearLayout.LayoutParams(dp(15), dp(15)));
        cockpitQuickRow.addView(parkingCardHost,
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        recentControlsHost = row();
        recentControlsHost.setPadding(dp(14), dp(11), dp(12), dp(11));
        recentControlsHost.setVisibility(View.GONE);
        recentControlsHost.setClickable(true);
        recentControlsHost.setFocusable(true);
        recentControlsHost.setOnClickListener(view -> showRecentControls());
        ui.bindSurface(recentControlsHost, PhoneUiKit.PANEL, 22);
        HandheldMotion.attachSpringPress(recentControlsHost);

        ImageView recentIcon = buildCardHeaderAccentIcon(R.drawable.ic_auth_shield);
        recentControlsHost.addView(recentIcon, new LinearLayout.LayoutParams(dp(20), dp(20)));

        recentControls = text("", 12, INK, false);
        recentControls.setLineSpacing(dp(2), 1f);
        recentControls.setMaxLines(2);
        recentControls.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams recentTextLp = new LinearLayout.LayoutParams(0, -2, 1f);
        recentTextLp.setMarginStart(dp(7));
        recentTextLp.setMarginEnd(dp(3));
        recentControlsHost.addView(recentControls, recentTextLp);
        recentControlsHost.addView(buildTrailingChevronIcon(), new LinearLayout.LayoutParams(dp(14), dp(14)));

        LinearLayout.LayoutParams recentLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        recentLp.setMarginStart(dp(8));
        cockpitQuickRow.addView(recentControlsHost, recentLp);
        add(screen, cockpitQuickRow, 10);

        lynkSample = button("查看领克卡片采样", this::showLynkSample);
        lynkSample.setVisibility(View.GONE);
        add(screen, lynkSample, 6);

        setupPanel = panel();
        add(setupPanel, text("银河官方小组件".replace("银河", app.brand.name), 19, INK, true), 0);
        setupStatus = text("", 14, MUTED, false);
        add(setupPanel, setupStatus, 5);
        String addWidgetLabel = app.brand == BrandConfig.ZEEKR ? "添加极氪大号小组件"
                : "添加" + app.brand.name + "中号小组件";
        addWidget = button(addWidgetLabel, this::bindWidget);
        addWidget.setActivated(true);
        add(setupPanel, addWidget, 12);
        switchSiblingBrand = button("切换关联品牌", () -> {
            if (pendingSiblingSwitchTarget != null) {
                confirmBrandChange(pendingSiblingSwitchTarget);
            }
        });
        switchSiblingBrand.setActivated(true);
        switchSiblingBrand.setVisibility(View.GONE);
        add(setupPanel, switchSiblingBrand, 8);
        setupPermissionHelp = button(
                WidgetConfigurationPolicy.missingProviderActionLabel(VendorKeepAlive.currentRomFamily()),
                this::openSetupPermissionOrHarmonyGuide);
        setupPermissionHelp.setVisibility(View.GONE);
        add(setupPanel, setupPermissionHelp, 8);
        demoCockpit = new DemoCockpitController(
                this,
                app,
                ui,
                this::bindWidget,
                () -> wearableSection.openWearDialStudio(this::updateScreen),
                this::updateScreen);
        add(setupPanel, button("体验虚拟演示座驾（免绑卡预览）", () -> demoCockpit.setInlineActive(true)), 8);
        add(screen, setupPanel, 18);
        add(screen, demoCockpit.homeContainer(), 14);
        add(screen, ledger.homePanel(), 12);
        ledger.setEnabled(settingsController.showsHomeLedger());

        controlPanel = panel();
        LinearLayout controlHeader = row();
        ImageView authHeaderIcon = buildCardHeaderAccentIcon(R.drawable.ic_auth_shield);
        controlHeader.addView(authHeaderIcon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView authHeading = text("车控授权", 18, INK, true);
        authHeading.setTextSize(17.5f);
        LinearLayout.LayoutParams authHeadingLp = new LinearLayout.LayoutParams(0, -2, 1f);
        authHeadingLp.setMarginStart(dp(7));
        controlHeader.addView(authHeading, authHeadingLp);

        mappingStatus = text("", 12, MINT, true);
        mappingStatus.setTextSize(11.8f);
        mappingStatus.setSingleLine(true);
        mappingStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mappingStatus.setPadding(dp(9), dp(3), dp(9), dp(3));
        themeStyles.bind(mappingStatus, (target, palette) -> {
            boolean day = palette == ThemeStyles.DAY;
            ((TextView) target).setTextColor(PhoneUiKit.foreground(MINT, palette));
            target.setBackground(ui.squircle(day ? 0x16256FF0 : 0x24599CFF, 0, 999));
        });
        controlHeader.addView(mappingStatus);

        mappingFeedbackAction = ui.actionCapsule(
                WidgetConfigurationPolicy.INCOMPLETE_RECOGNITION_ACTION_LABEL,
                this::openIncompleteRecognitionFeedback);
        mappingFeedbackAction.setContentDescription("功能识别不全，反馈并提交当前组件快照");
        mappingFeedbackAction.setVisibility(View.GONE);
        LinearLayout.LayoutParams feedbackActionBounds = new LinearLayout.LayoutParams(-2, -2);
        feedbackActionBounds.setMarginStart(dp(6));
        controlHeader.addView(mappingFeedbackAction, feedbackActionBounds);
        add(controlPanel, controlHeader, 0);

        lynkIconStatus = text("", 12, MUTED, false);
        lynkIconStatus.setLineSpacing(dp(2), 1f);
        lynkIconStatus.setVisibility(View.GONE);
        add(controlPanel, lynkIconStatus, 6);

        LinearLayout authMasterTile = row();
        authMasterTile.setPadding(dp(14), dp(12), dp(12), dp(12));
        ui.bindSurface(authMasterTile, PhoneUiKit.CONTROL, 18);

        LinearLayout authMasterCopy = column();
        LinearLayout authTitleRow = row();
        authStateDot = new View(this);
        authStateDot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        themeStyles.bind(authStateDot, (target, palette) -> applyAuthStateDotStyle(target, palette));
        authTitleRow.addView(authStateDot, new LinearLayout.LayoutParams(dp(8), dp(8)));

        authStateTitle = text("车控未开启", 15, INK, true);
        authStateTitle.setSingleLine(true);
        authStateTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams authTitleLp = new LinearLayout.LayoutParams(0, -2, 1f);
        authTitleLp.setMarginStart(dp(7));
        authTitleRow.addView(authStateTitle, authTitleLp);
        add(authMasterCopy, authTitleRow, 0);

        controlStatus = text("", 12, MUTED, false);
        controlStatus.setLineSpacing(dp(2), 1f);
        add(authMasterCopy, controlStatus, 3);

        LinearLayout.LayoutParams authCopyLp = new LinearLayout.LayoutParams(0, -2, 1f);
        authCopyLp.setMarginEnd(dp(10));
        authMasterTile.addView(authMasterCopy, authCopyLp);

        displayedAuthorization = null;
        liveControl = buildAuthMasterActionPill();
        authMasterTile.addView(liveControl, new LinearLayout.LayoutParams(-2, -2));
        add(controlPanel, authMasterTile, 10);

        configureWidget = button("配置小组件", this::openWidgetConfiguration);
        configureWidget.setVisibility(View.GONE);
        add(controlPanel, configureWidget, 8);

        LinearLayout controlActionsRow = row();
        confirmationSettings = button("授权确认", this::showControlConfirmationSettings);
        confirmationSettings.setSingleLine(true);
        confirmationSettings.setEllipsize(android.text.TextUtils.TruncateAt.END);
        confirmationSettings.setMinHeight(dp(43));
        confirmationSettings.setMinimumHeight(dp(43));
        widgetMoreBtn = button(CockpitControlBarPolicy.MORE_MENU_BUTTON_LABEL, this::showWidgetMaintenanceMenu);
        widgetMoreBtn.setSingleLine(true);
        widgetMoreBtn.setEllipsize(android.text.TextUtils.TruncateAt.END);
        widgetMoreBtn.setMinHeight(dp(43));
        widgetMoreBtn.setMinimumHeight(dp(43));

        LinearLayout.LayoutParams confirmActionLp = new LinearLayout.LayoutParams(0, -2, 1f);
        LinearLayout.LayoutParams moreActionLp = new LinearLayout.LayoutParams(0, -2, 1f);
        moreActionLp.setMarginStart(dp(8));
        controlActionsRow.addView(confirmationSettings, confirmActionLp);
        controlActionsRow.addView(widgetMoreBtn, moreActionLp);
        add(controlPanel, controlActionsRow, 8);

        lynkManualMark = button("手动标记待验证按钮", this::showLynkManualMarkDialog);
        lynkManualMark.setVisibility(View.GONE);
        add(controlPanel, lynkManualMark, 6);

        externalControlRow = row();
        externalControl = button("在手机控车", this::chooseExternalControl);
        externalControl.setSingleLine(true);
        externalRefresh = button("刷新车况", this::refreshOfficialCard);
        externalRefresh.setSingleLine(true);
        LinearLayout.LayoutParams extCtrlLp = new LinearLayout.LayoutParams(0, -2, 1f);
        LinearLayout.LayoutParams extRefLp = new LinearLayout.LayoutParams(0, -2, 1f);
        extRefLp.setMarginStart(dp(6));
        externalControlRow.addView(externalControl, extCtrlLp);
        externalControlRow.addView(externalRefresh, extRefLp);
        externalControlRow.setVisibility(View.GONE);
        add(controlPanel, externalControlRow, 6);

        voiceConfirmation = button("确认米家语音操作", () -> showVoiceConfirmation(null));
        voiceConfirmation.setVisibility(View.GONE);
        phoneConfirmation = button("处理银河官方确认".replace("银河", app.brand.name), this::showOfficialConfirmation);
        phoneConfirmation.setVisibility(View.GONE);
        rebindWidget = button("重新绑定小组件", this::confirmRebindWidget);
        rebindWidget.setVisibility(View.GONE);
        add(screen, controlPanel, 10);

        classicFeaturesHost = column();
        add(screen, classicFeaturesHost, 0);

        homeFeatures = column();
        addHomeFeature(HomeFeature.BLUETOOTH_KEY, bluetoothKeySection.buildBluetoothKeyPanel());
        addHomeFeature(HomeFeature.VOICE, voiceSection.buildVoicePanel());
        addHomeFeature(HomeFeature.NFC_AUTOMATION, nfcSection.buildPanel());
        addHomeFeature(HomeFeature.QUICK_TILES, quickTilesSection.buildPanel());
        addHomeFeature(HomeFeature.WEARABLE, wearableSection.buildWearablePanel());
        addHomeFeature(HomeFeature.LOGS, runtimeLogs.buildLogsPanel());
        for (HomeFeature feature : settingsController.homeFeatureOrder()) {
            add(homeFeatures, homeFeaturePanels.get(feature), 12);
        }
        settingsController.bindHomeFeatures(homeFeatures, homeFeaturePanels);
        applyHomeLayoutAndTab(false, false);

        return homeRoot;
    }

    private void setHomeLayoutMode(HomeLayoutMode.Mode nextMode) {
        HomeLayoutMode.Mode target = nextMode == null ? HomeLayoutMode.Mode.THREE_TAB : nextMode;
        if (this.homeLayoutMode == target) return;
        this.homeLayoutMode = target;
        HomeLayoutMode.saveMode(homeDisplay, target);
        applyHomeLayoutAndTab(true, false);
        updatePageBackCallback();
    }

    private void selectHomeTab(HomeLayoutMode.Tab tab, boolean resetScroll) {
        selectHomeTab(tab, resetScroll, false);
    }

    private void selectHomeTab(HomeLayoutMode.Tab tab, boolean resetScroll, boolean animate) {
        HomeLayoutMode.Tab target = tab == null ? HomeLayoutMode.Tab.COCKPIT : tab;
        this.activeHomeTab = target;
        HomeLayoutMode.saveActiveTab(homeDisplay, target);
        if (target != HomeLayoutMode.Tab.SEAMLESS) {
            bluetoothKeySection.setVisitingFromNotification(false);
        }
        applyHomeLayoutAndTab(resetScroll, animate);
        updatePageBackCallback();
    }

    private void onNavBarScrubPositionChanged(float lensPosition) {
        if (homeLayoutMode != HomeLayoutMode.Mode.THREE_TAB) return;
        if (tabDeck != null) {
            tabDeck.syncFromNavigationBarScrub(lensPosition);
        }
        HomeLayoutMode.Tab liveNearest = HomeLayoutMode.tabAt(
                Math.round(Math.max(0f, Math.min(2f, lensPosition))));
        if (this.activeHomeTab != liveNearest) {
            this.activeHomeTab = liveNearest;
            HomeLayoutMode.saveActiveTab(homeDisplay, liveNearest);
            if (liveNearest != HomeLayoutMode.Tab.SEAMLESS) {
                bluetoothKeySection.setVisitingFromNotification(false);
            }
            updatePageBackCallback();
        }
    }

    private void onNavBarScrubSettled(HomeLayoutMode.Tab settledTab) {
        HomeLayoutMode.Tab target = settledTab == null ? HomeLayoutMode.Tab.COCKPIT : settledTab;
        if (tabDeck != null && homeLayoutMode == HomeLayoutMode.Mode.THREE_TAB) {
            tabDeck.setTab(target, false);
        }
        onUserSwipedToHomeTab(target);
    }

    private void onUserSwipedToHomeTab(HomeLayoutMode.Tab settledTab) {
        HomeLayoutMode.Tab target = settledTab == null ? HomeLayoutMode.Tab.COCKPIT : settledTab;
        if (this.activeHomeTab != target) {
            this.activeHomeTab = target;
            HomeLayoutMode.saveActiveTab(homeDisplay, target);
            if (target != HomeLayoutMode.Tab.COCKPIT && homeScroll != null) {
                homeScroll.resetPullStateImmediate();
            }
            if (target != HomeLayoutMode.Tab.SEAMLESS) {
                bluetoothKeySection.setVisitingFromNotification(false);
            }
            updatePageBackCallback();
        }
        revealBottomNavBar(true);
        syncLedgerFabForDeckPosition();
        syncMiuixHeaderScroll();
        invalidateGlassChrome();
    }

    private void onTabDeckPositionChanged(float position) {
        if (miuixNavBar != null && HomeLayoutMode.showsBottomNavBar(homeLayoutMode)) {
            miuixNavBar.setScrollPosition(position);
            if (miuixNavBar.isScrollHidden()
                    && Math.abs(position - HomeLayoutMode.tabIndex(activeHomeTab)) > 0.04f) {
                revealBottomNavBar(true);
            }
        }
        syncLedgerFabForDeckPosition();
        syncMiuixHeaderScroll();
        invalidateGlassChrome();
    }

    private void syncLedgerFabForDeckPosition() {
        if (ledger == null) return;
        View ledgerButton = ledger.floatingButton();
        if (ledgerButton == null) return;
        boolean enabled = settingsController != null && settingsController.showsHomeLedger();
        if (!enabled) {
            ledgerButton.setTranslationY(0f);
            ledgerButton.setVisibility(View.GONE);
            return;
        }
        if (homeLayoutMode == HomeLayoutMode.Mode.CLASSIC) {
            ledgerButton.setAlpha(1f);
            ledgerButton.setScaleX(1f);
            ledgerButton.setScaleY(1f);
            ledgerButton.setTranslationY(0f);
            ledger.showHomeFabIfClear();
            return;
        }
        float hideFraction = miuixNavBar != null ? miuixNavBar.hideFraction() : 0f;
        int fabDropPx = dp(HomeLayoutMode.extraLedgerFabBottomMarginDp(homeLayoutMode));
        ledgerButton.setTranslationY(hideFraction * fabDropPx);
        float pos = tabDeck != null ? tabDeck.currentPosition() : HomeLayoutMode.tabIndex(activeHomeTab);
        float weight = Math.max(0f, Math.min(1f, 1f - pos * 1.35f));
        if (weight <= 0.01f) {
            ledgerButton.setVisibility(View.GONE);
        } else {
            ledger.showHomeFabIfClear();
            ledgerButton.setAlpha(weight);
            float scale = 0.82f + 0.18f * weight;
            ledgerButton.setScaleX(scale);
            ledgerButton.setScaleY(scale);
        }
    }

    private void applyHomeLayoutAndTab(boolean resetScroll, boolean animateTabTransition) {
        boolean threeTab = homeLayoutMode == HomeLayoutMode.Mode.THREE_TAB;
        if (miuixNavBar != null) {
            miuixNavBar.setVisibility(HomeLayoutMode.showsBottomNavBar(homeLayoutMode)
                    ? View.VISIBLE : View.GONE);
            if (!animateTabTransition) {
                miuixNavBar.setScrollPosition(HomeLayoutMode.tabIndex(activeHomeTab));
            } else {
                miuixNavBar.setSelectedTab(activeHomeTab);
            }
        }

        if (!threeTab) {
            if (homeFeatures != null && classicFeaturesHost != null
                    && homeFeatures.getParent() != classicFeaturesHost) {
                if (homeFeatures.getParent() instanceof ViewGroup oldParent) {
                    oldParent.removeView(homeFeatures);
                }
                classicFeaturesHost.addView(homeFeatures, new LinearLayout.LayoutParams(-1, -2));
            }
            if (homeFeatures != null) {
                for (HomeFeature item : settingsController.homeFeatureOrder()) {
                    attachFeaturePanel(homeFeatures, homeFeaturePanels.get(item), dp(12));
                }
            }
        } else {
            if (homeFeatures != null && homeFeatures.getParent() instanceof ViewGroup oldParent) {
                oldParent.removeView(homeFeatures);
            }
            if (seamlessTabScreen != null) {
                for (HomeFeature item : HomeLayoutMode.orderedFeaturesFor(
                        HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.SEAMLESS, List.of())) {
                    attachFeaturePanel(seamlessTabScreen, homeFeaturePanels.get(item), dp(12));
                }
            }
            if (wearableTabScreen != null) {
                for (HomeFeature item : List.of(HomeFeature.WEARABLE, HomeFeature.LOGS)) {
                    attachFeaturePanel(wearableTabScreen, homeFeaturePanels.get(item), dp(12));
                }
            }
        }

        for (HomeFeature feature : HomeFeature.values()) {
            updateHomeFeature(feature);
        }
        syncDedicatedTabTopMargins();

        if (tabDeck != null) {
            tabDeck.setSwipeEnabled(threeTab);
            if (threeTab) {
                tabDeck.setTab(activeHomeTab, animateTabTransition);
            }
        }

        if (resetScroll) {
            if (!threeTab || activeHomeTab == HomeLayoutMode.Tab.COCKPIT) {
                if (homeScroll != null) homeScroll.scrollTo(0, 0);
            } else if (activeHomeTab == HomeLayoutMode.Tab.SEAMLESS) {
                if (seamlessTabScroll != null) seamlessTabScroll.scrollTo(0, 0);
            } else if (activeHomeTab == HomeLayoutMode.Tab.WEARABLE) {
                if (wearableTabScroll != null) wearableTabScroll.scrollTo(0, 0);
            }
        }

        revealBottomNavBar(animateTabTransition);
        if (ledgerSpacing != null) {
            ledgerSpacing.run();
        }
        syncMiuixHeaderScroll();
        invalidateGlassChrome();
    }

    private ScrollView activeHomeScroller() {
        if (homeLayoutMode != HomeLayoutMode.Mode.THREE_TAB) {
            return homeScroll;
        }
        return switch (activeHomeTab) {
            case COCKPIT -> homeScroll;
            case SEAMLESS -> seamlessTabScroll;
            case WEARABLE -> wearableTabScroll;
        };
    }

    private int resolveNavBarHideTranslationPx() {
        if (miuixNavBar == null) return 0;
        int bottomMargin = dp(10);
        if (miuixNavBar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams mlp) {
            bottomMargin = Math.max(0, mlp.bottomMargin);
        }
        return BottomNavScrollHideTracker.computeFullHideTranslationPx(
                miuixNavBar.getHeight(), dp(58), bottomMargin, dp(16));
    }

    private boolean isTouchExplorationActive() {
        AccessibilityManager am = (AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
        return am != null && am.isEnabled() && am.isTouchExplorationEnabled();
    }

    private void onHomeTabVerticalScroll(
            HomeLayoutMode.Tab sourceTab, ScrollView scroller, int scrollY) {
        if (navScrollHideTracker == null || miuixNavBar == null) return;
        if (!HomeLayoutMode.showsBottomNavBar(homeLayoutMode)) {
            revealBottomNavBar(false);
            return;
        }
        if (sourceTab != activeHomeTab) {
            return;
        }
        boolean deckSwiping = tabDeck != null
                && Math.abs(tabDeck.currentPosition() - HomeLayoutMode.tabIndex(activeHomeTab)) > 0.02f;
        boolean suppress = isSolidSubpageOpen()
                || deckSwiping
                || miuixNavBar.isUserInteracting()
                || isTouchExplorationActive();
        int maxRange = BottomNavScrollHideTracker.computeMaxScrollRangePx(scroller);
        boolean shouldHide = navScrollHideTracker.onScroll(scrollY, maxRange, suppress);
        miuixNavBar.setScrollHidden(shouldHide, true, resolveNavBarHideTranslationPx());
    }

    private void revealBottomNavBar(boolean animate) {
        if (navScrollHideTracker != null) {
            navScrollHideTracker.reveal();
            ScrollView activeScroller = activeHomeScroller();
            if (activeScroller != null) {
                navScrollHideTracker.reanchor(
                        activeScroller.getScrollY(),
                        BottomNavScrollHideTracker.computeMaxScrollRangePx(activeScroller));
            }
        }
        if (miuixNavBar != null) {
            miuixNavBar.setScrollHidden(
                    false,
                    animate && HomeLayoutMode.showsBottomNavBar(homeLayoutMode),
                    resolveNavBarHideTranslationPx());
        }
    }

    private void attachFeaturePanel(LinearLayout parent, View panel, int topMarginPx) {
        if (parent == null || panel == null) return;
        if (panel.getParent() != parent) {
            if (panel.getParent() instanceof ViewGroup oldParent) {
                oldParent.removeView(panel);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = topMarginPx;
            parent.addView(panel, lp);
        } else {
            parent.bringChildToFront(panel);
            if (panel.getLayoutParams() instanceof LinearLayout.LayoutParams lp
                    && lp.topMargin != topMarginPx) {
                lp.topMargin = topMarginPx;
                panel.setLayoutParams(lp);
            }
        }
    }

    private void syncDedicatedTabTopMargins() {
        if (homeLayoutMode != HomeLayoutMode.Mode.THREE_TAB) return;
        normalizeFirstVisibleChildMargin(seamlessTabScreen);
        normalizeFirstVisibleChildMargin(wearableTabScreen);
    }

    private void normalizeFirstVisibleChildMargin(LinearLayout container) {
        if (container == null) return;
        boolean seenVisible = false;
        for (int i = 0; i < container.getChildCount(); i++) {
            View child = container.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) continue;
            int desiredTop = seenVisible ? dp(12) : dp(8);
            seenVisible = true;
            if (child.getLayoutParams() instanceof LinearLayout.LayoutParams lp
                    && lp.topMargin != desiredTop) {
                lp.topMargin = desiredTop;
                child.setLayoutParams(lp);
            }
        }
    }

    private boolean isSolidSubpageOpen() {
        return settingsOpen || (ledger != null && ledger.pageOpen())
                || (brandCenter != null && brandCenter.pageOpen());
    }

    private void invalidateGlassChrome() {
        if (miuixNavBar != null) {
            miuixNavBar.invalidateBackdropBlur();
        }
        if (headerBlurView != null
                && headerBlurView.getVisibility() == View.VISIBLE
                && headerBlurView.getAlpha() > 0.005f
                && headerBlurView.isLiveBlurActive()) {
            headerBlurView.invalidate();
        }
    }

    private void syncMiuixHeaderScroll() {
        int cockpitY = homeScroll != null ? homeScroll.getScrollY() : 0;
        int activeScrollY;
        if (homeLayoutMode == HomeLayoutMode.Mode.THREE_TAB && tabDeck != null) {
            int seamlessY = seamlessTabScroll != null ? seamlessTabScroll.getScrollY() : 0;
            int wearableY = wearableTabScroll != null ? wearableTabScroll.getScrollY() : 0;
            activeScrollY = HomeLayoutMode.interpolateHeaderScrollY(
                    cockpitY, seamlessY, wearableY, tabDeck.currentPosition());
        } else {
            activeScrollY = cockpitY;
        }

        float fraction = HandheldMotion.headerCollapseFraction(activeScrollY, Math.max(1, dp(56)));
        boolean showChrome = fraction > 0.005f;
        boolean glass = ui.isGlassEffectEnabled();
        boolean photoScrim = ui.isPhotoScrimActive();
        boolean liveBlur = glass && headerBlurView != null && headerBlurView.isLiveBlurActive();

        if (vehicleHeaderDivider != null) {
            vehicleHeaderDivider.setAlpha(showChrome ? fraction : 0f);
        }
        int headerInk = MiuixUiPrimitives.headerForegroundColor(
                false, activeHeaderPalette, photoScrim, fraction);
        int headerMuted = MiuixUiPrimitives.headerForegroundColor(
                true, activeHeaderPalette, photoScrim, fraction);
        int pillFill = MiuixUiPrimitives.headerCapsuleFillColor(
                activeHeaderPalette, photoScrim, glass, fraction);
        int pillStroke = MiuixUiPrimitives.headerCapsuleStrokeColor(
                activeHeaderPalette, photoScrim, glass, fraction);

        if (vehicleNameText != null) {
            float scale = HandheldMotion.headerTitleScale(fraction);
            vehicleNameText.setPivotX(vehicleNameText.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL
                    ? vehicleNameText.getWidth() : 0f);
            vehicleNameText.setPivotY(vehicleNameText.getHeight() > 0 ? vehicleNameText.getHeight() / 2f : dp(20));
            vehicleNameText.setScaleX(scale);
            vehicleNameText.setScaleY(scale);
            vehicleNameText.setTextColor(headerInk);
            if (homeBrandChevron != null) {
                homeBrandChevron.setTint(headerMuted);
            }
            vehicleNameText.setBackground(ui.squircle(pillFill, pillStroke, 20));
        }
        if (homeBrand != null) {
            homeBrand.setTextColor(headerInk);
            homeBrand.setBackground(ui.squircle(pillFill, pillStroke, 20));
        }
        if (headerKeepAliveCapsule != null) {
            boolean dayHeader = !photoScrim && MiuixUiPrimitives.isDayPalette(activeHeaderPalette);
            if (headerKeepAliveBellIcon != null) {
                headerKeepAliveBellIcon.setImageTintList(android.content.res.ColorStateList.valueOf(headerInk));
            }
            if (headerKeepAliveBadgeText != null) {
                int badgeFill = TopHeaderAndCarAudioPolicy.notificationBadgeFillColor(dayHeader);
                headerKeepAliveBadgeText.setTextColor(TopHeaderAndCarAudioPolicy.notificationBadgeTextColor());
                headerKeepAliveBadgeText.setBackground(
                        ui.rounded(badgeFill, TopHeaderAndCarAudioPolicy.HEADER_NOTIFICATION_BADGE_RADIUS_DP));
            }
            Drawable pillSurface = ui.squircle(
                    pillFill, pillStroke, TopHeaderAndCarAudioPolicy.HEADER_NOTIFICATION_RADIUS_DP);
            Drawable pillMask = ui.squircle(
                    Color.WHITE, 0, TopHeaderAndCarAudioPolicy.HEADER_NOTIFICATION_RADIUS_DP);
            int ripple = photoScrim && activeHeaderPalette != null && !MiuixUiPrimitives.isDayPalette(activeHeaderPalette)
                    ? 0x33FFFFFF
                    : MiuixUiPrimitives.rippleFor(activeHeaderPalette);
            headerKeepAliveCapsule.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(ripple), pillSurface, pillMask));
        }
        if (headerSettingsButton != null) {
            headerSettingsButton.setImageTintList(android.content.res.ColorStateList.valueOf(headerInk));
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(pillFill);
            if (((pillStroke >>> 24) & 0xFF) > 0) {
                circle.setStroke(1, pillStroke);
            }
            GradientDrawable mask = new GradientDrawable();
            mask.setShape(GradientDrawable.OVAL);
            mask.setColor(Color.WHITE);
            int ripple = photoScrim && activeHeaderPalette != null && !MiuixUiPrimitives.isDayPalette(activeHeaderPalette)
                    ? 0x33FFFFFF
                    : MiuixUiPrimitives.rippleFor(activeHeaderPalette);
            headerSettingsButton.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(ripple), circle, mask));
        }
        if (headerBlurView != null) {
            if (showChrome && liveBlur) {
                if (headerBlurView.getVisibility() != View.VISIBLE) {
                    headerBlurView.setVisibility(View.VISIBLE);
                }
                headerBlurView.setAlpha(fraction);
            } else {
                headerBlurView.setAlpha(0f);
                if (headerBlurView.getVisibility() != View.INVISIBLE) {
                    headerBlurView.setVisibility(View.INVISIBLE);
                }
            }
        }
        if (headerTintView != null) {
            if (showChrome) {
                int chromeColor = MiuixUiPrimitives.glassChromeFill(activeHeaderPalette, glass, liveBlur);
                headerTintView.setBackgroundColor(chromeColor);
                if (headerTintView.getVisibility() != View.VISIBLE) {
                    headerTintView.setVisibility(View.VISIBLE);
                }
                headerTintView.setAlpha(fraction);
            } else {
                headerTintView.setAlpha(0f);
                if (headerTintView.getVisibility() != View.INVISIBLE) {
                    headerTintView.setVisibility(View.INVISIBLE);
                }
            }
        }
        boolean solidPage = isSolidSubpageOpen();
        boolean lightBars = MiuixUiPrimitives.shouldUseLightStatusBarIcons(
                activeHeaderPalette, solidPage, photoScrim, fraction);
        if (themeClock != null
                && getWindow().peekDecorView() != null
                && (lastAppliedHeaderLightBars == null || lastAppliedHeaderLightBars != lightBars)) {
            lastAppliedHeaderLightBars = lightBars;
            int rootBg = PhoneUiKit.surfaceColor(PhoneUiKit.BG, activeHeaderPalette);
            int barColor = Build.VERSION.SDK_INT >= 30 ? Color.TRANSPARENT
                    : (activeHeaderPalette != null ? rootBg : PhoneUiKit.BG);
            ThemeStyles.applySystemBars(getWindow(), barColor, lightBars);
        }
    }

    private TopHeaderAndCarAudioPolicy.HealthSummary computeKeepAliveHealthSummary() {
        boolean hasVehicle = !app.needsBrandSelection()
                && app.widgets != null
                && app.widgets.primary() != null;
        boolean wearActive = app.hasService() || app.wearServiceEnabled();
        boolean backgroundActive = hasVehicle || wearActive || app.wantsAnyKeyMonitoring();
        boolean batteryExempt = VendorKeepAlive.isIgnoringBatteryOptimizations(this);
        String officialName = app.brand.appName.isEmpty() ? app.brand.name : app.brand.appName;
        boolean officialRestricted = VendorKeepAlive.shouldShowOfficialAppBatteryHint(
                hasVehicle && (app.isArmed() || wearActive || app.wantsAnyKeyMonitoring()),
                app.isArmed() || wearActive || app.wantsAnyKeyMonitoring(),
                app.brand.readOnly(),
                VendorKeepAlive.isInstalledPackageBatteryRestricted(this, app.brand.packageName));
        boolean wearNotifBlocked = VendorKeepAlive.isWearNotificationBlocked(this, wearActive);
        boolean voiceMissing = (app.anyVehicleVoiceEnabled(ModuleRegistry.Voice.MI_HOME)
                || app.anyVehicleVoiceEnabled(ModuleRegistry.Voice.OPPO))
                && !MiHomeNotificationListener.hasAccess(this);
        boolean recentReclaim = !app.activeReclaimBanner().isEmpty();
        Set<String> ignoredKeys = TopHeaderAndCarAudioPolicy.loadIgnoredReminderKeys(homeDisplay);
        return TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                backgroundActive,
                batteryExempt,
                officialRestricted,
                officialName,
                app.brand.id,
                wearNotifBlocked,
                voiceMissing,
                recentReclaim,
                ignoredKeys);
    }

    private String currentKeepAliveReminderSubtitle() {
        TopHeaderAndCarAudioPolicy.HealthSummary summary = computeKeepAliveHealthSummary();
        int totalSaved = TopHeaderAndCarAudioPolicy.loadIgnoredReminderKeys(homeDisplay).size();
        return summary.formatSettingsReminderSubtitle(totalSaved);
    }

    private void syncReminderUiAfterIgnoreChange() {
        refreshTopHeaderKeepAliveCapsule();
        if (settingsController != null && settingsOpen) {
            settingsController.updateSettingsSummary();
        }
    }

    private void refreshTopHeaderKeepAliveCapsule() {
        refreshUrgentOfficialNoticeBanner();
        if (headerKeepAliveCapsule == null) return;
        TopHeaderAndCarAudioPolicy.HealthSummary summary = computeKeepAliveHealthSummary();
        List<OfficialNoticeCenter.Notice> activeNotices = activeMatchingOfficialNotices();
        int unreadNotices = OfficialNoticeCenter.countUnreadBadgeNotices(
                noticePrefs, activeNotices, System.currentTimeMillis());
        this.lastHeaderHealthSummary = summary;
        if (!TopHeaderAndCarAudioPolicy.isCombinedHeaderBellVisible(summary, unreadNotices)) {
            headerKeepAliveCapsule.setVisibility(View.GONE);
            return;
        }
        if (headerKeepAliveBadgeText != null) {
            String badge = TopHeaderAndCarAudioPolicy.combinedHeaderBadgeText(summary, unreadNotices);
            headerKeepAliveBadgeText.setText(badge);
            headerKeepAliveBadgeText.setVisibility(badge.isEmpty() ? View.GONE : View.VISIBLE);
        }
        String a11y = TopHeaderAndCarAudioPolicy.combinedHeaderAccessibilityLabel(summary, unreadNotices);
        headerKeepAliveCapsule.setContentDescription(a11y);
        headerKeepAliveCapsule.setTooltipText(a11y);
        headerKeepAliveCapsule.setVisibility(View.VISIBLE);
    }

    private void showKeepAliveHealthSheet() {
        showKeepAliveHealthSheet(false);
    }

    private void showKeepAliveHealthSheet(boolean fromSettings) {
        TopHeaderAndCarAudioPolicy.HealthSummary initialSummary = computeKeepAliveHealthSummary();
        Set<String> initialSavedIgnored = TopHeaderAndCarAudioPolicy.loadIgnoredReminderKeys(homeDisplay);
        List<OfficialNoticeCenter.Notice> initialBellNotices = fromSettings
                ? java.util.Collections.emptyList()
                : bellVisibleOfficialNotices();
        int initialUnreadNotices = fromSettings ? 0
                : OfficialNoticeCenter.countUnreadBadgeNotices(
                        noticePrefs, activeMatchingOfficialNotices(), System.currentTimeMillis());
        this.lastHeaderHealthSummary = initialSummary;
        if (!fromSettings && !initialSummary.visible() && initialUnreadNotices == 0 && initialBellNotices.isEmpty()) {
            refreshTopHeaderKeepAliveCapsule();
            toast("当前后台运行与权限状态全部正常");
            return;
        }


        ScrollView sheetScroll = new ScrollView(dialogs.context());
        sheetScroll.setVerticalScrollBarEnabled(false);
        LinearLayout box = ui.column();
        box.setPadding(dp(20), dp(8), dp(20), dp(14));
        sheetScroll.addView(box, new ScrollView.LayoutParams(-1, -2));

        final AlertDialog[] holder = new AlertDialog[1];
        final Runnable[] renderSheet = new Runnable[1];
        VendorKeepAlive.RomFamily rom = VendorKeepAlive.currentRomFamily();
        String officialName = app.brand.appName.isEmpty() ? app.brand.name : app.brand.appName;
        String officialPkg = app.brand.packageName;

        renderSheet[0] = () -> {
            box.removeAllViews();
            TopHeaderAndCarAudioPolicy.HealthSummary current = computeKeepAliveHealthSummary();
            Set<String> savedIgnored = TopHeaderAndCarAudioPolicy.loadIgnoredReminderKeys(homeDisplay);
            this.lastHeaderHealthSummary = current;

            if (!fromSettings) {
                List<OfficialNoticeCenter.Notice> bellNotices = bellVisibleOfficialNotices();
                if (!bellNotices.isEmpty()) {
                    appendOfficialNoticeCardsToSheet(box, bellNotices, holder, renderSheet[0]);
                }
            }

            if (!current.issues().isEmpty()) {
                ui.add(box, ui.text(
                        "检出以下后台权限或省电限制可能影响锁屏静默控车、无感钥匙或穿戴连接；如无需处理可点击「忽略」收起顶栏提醒：",
                        13, MUTED, false), 0);

                for (int i = 0; i < current.issues().size(); i++) {
                    TopHeaderAndCarAudioPolicy.HealthIssue issue = current.issues().get(i);
                    LinearLayout card = ui.column();
                    card.setPadding(dp(14), dp(12), dp(14), dp(12));
                    ui.bindSurface(card, PhoneUiKit.CONTROL, 16);

                    ui.add(card, ui.text(issue.title(), 15, INK, true), 0);
                    ui.add(card, ui.text(issue.subtitle(), 12, MUTED, false), 3);

                    LinearLayout actions = ui.row();
                    actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);

                    Button ignoreBtn = ui.button("忽略", () -> {
                        TopHeaderAndCarAudioPolicy.setReminderIgnored(homeDisplay, issue.ignoreKey(), true);
                        syncReminderUiAfterIgnoreChange();
                        TopHeaderAndCarAudioPolicy.HealthSummary next = computeKeepAliveHealthSummary();
                        if (!fromSettings && !next.visible()) {
                            if (holder[0] != null) holder[0].dismiss();
                            toast("已忽略提醒，可在「设置 → 后台运行」查看或恢复");
                        } else {
                            renderSheet[0].run();
                        }
                    }, true);
                    ignoreBtn.setSingleLine(true);
                    ignoreBtn.setTextSize(12.5f);
                    ignoreBtn.setMinHeight(dp(36));
                    ignoreBtn.setMinimumHeight(dp(36));
                    ignoreBtn.setPadding(dp(12), dp(4), dp(12), dp(4));
                    actions.addView(ignoreBtn, new LinearLayout.LayoutParams(-2, -2));

                    Button fixBtn = button(issue.actionLabel(), () -> {
                        if (holder[0] != null) holder[0].dismiss();
                        switch (issue.kind()) {
                            case HOST_BATTERY_RESTRICTED ->
                                    VendorKeepAlive.requestIgnoreBatteryOptimizations(this, this::toast);
                            case OFFICIAL_APP_BATTERY_RESTRICTED -> {
                                if (rom == VendorKeepAlive.RomFamily.XIAOMI_HYPEROS
                                        && officialPkg != null && !officialPkg.trim().isEmpty()) {
                                    VendorKeepAlive.openXiaomiPermissionsEditorForPackage(
                                            this, officialPkg, officialName, this::toast);
                                } else {
                                    VendorKeepAlive.openPackageApplicationDetails(
                                            this, officialPkg, officialName, this::toast);
                                }
                            }
                            case WEAR_NOTIFICATION_BLOCKED ->
                                    VendorKeepAlive.openAppNotificationSettings(this, this::toast);
                            case VOICE_NOTIFICATION_ACCESS_MISSING ->
                                    runtimeLogs.openNotificationAccess();
                            case RECENT_SYSTEM_RECLAIM ->
                                    runtimeLogs.showBatteryGuide();
                        }
                    });
                    fixBtn.setActivated(true);
                    fixBtn.setSingleLine(true);
                    fixBtn.setTextSize(12.5f);
                    fixBtn.setMinHeight(dp(36));
                    fixBtn.setMinimumHeight(dp(36));
                    fixBtn.setPadding(dp(13), dp(4), dp(13), dp(4));
                    LinearLayout.LayoutParams fixLp = new LinearLayout.LayoutParams(-2, -2);
                    fixLp.setMarginStart(dp(8));
                    actions.addView(fixBtn, fixLp);

                    ui.add(card, actions, 9);
                    ui.add(box, card, i == 0 ? 12 : 8);
                }
            } else if (fromSettings && current.ignoredIssues().isEmpty() && savedIgnored.isEmpty()) {
                ui.add(box, ui.text(
                        "当前没有待处理的后台运行提醒。可在下方随时核对省电策略、通知监听与系统权限：",
                        13, MUTED, false), 0);
            } else {
                ui.add(box, ui.text(
                        "当前没有待处理的顶栏提醒。下方为已忽略项目，可随时恢复提醒：",
                        13, MUTED, false), 0);
            }

            if (!current.ignoredIssues().isEmpty()) {
                LinearLayout ignoredHeader = ui.row();
                ignoredHeader.setGravity(Gravity.CENTER_VERTICAL);
                TextView ignoredTitle = ui.text(
                        "已忽略的提醒（" + current.ignoredCount() + "）", 13, MUTED, true);
                ignoredHeader.addView(ignoredTitle, new LinearLayout.LayoutParams(0, -2, 1f));
                if (current.ignoredCount() >= 2 || !savedIgnored.isEmpty()) {
                    TextView restoreAllPill = ui.actionCapsule("全部恢复", () -> {
                        TopHeaderAndCarAudioPolicy.clearAllIgnoredReminders(homeDisplay);
                        syncReminderUiAfterIgnoreChange();
                        renderSheet[0].run();
                    });
                    ignoredHeader.addView(restoreAllPill, new LinearLayout.LayoutParams(-2, -2));
                }
                ui.add(box, ignoredHeader, 14);

                for (int i = 0; i < current.ignoredIssues().size(); i++) {
                    TopHeaderAndCarAudioPolicy.HealthIssue ignoredIssue = current.ignoredIssues().get(i);
                    LinearLayout rowCard = ui.row();
                    rowCard.setGravity(Gravity.CENTER_VERTICAL);
                    rowCard.setPadding(dp(13), dp(10), dp(13), dp(10));
                    ui.bindSurface(rowCard, PhoneUiKit.PANEL, 14);

                    LinearLayout copy = ui.column();
                    ui.add(copy, ui.text(ignoredIssue.title(), 14, MUTED, true), 0);
                    ui.add(copy, ui.text("已忽略 · 不在顶栏显示角标", 11, MUTED, false), 2);
                    rowCard.addView(copy, new LinearLayout.LayoutParams(0, -2, 1f));

                    Button restoreBtn = ui.button("恢复", () -> {
                        TopHeaderAndCarAudioPolicy.setReminderIgnored(
                                homeDisplay, ignoredIssue.ignoreKey(), false);
                        syncReminderUiAfterIgnoreChange();
                        renderSheet[0].run();
                    }, true);
                    restoreBtn.setSingleLine(true);
                    restoreBtn.setTextSize(12f);
                    restoreBtn.setMinHeight(dp(34));
                    restoreBtn.setMinimumHeight(dp(34));
                    restoreBtn.setPadding(dp(11), dp(4), dp(11), dp(4));
                    LinearLayout.LayoutParams restoreLp = new LinearLayout.LayoutParams(-2, -2);
                    restoreLp.setMarginStart(dp(8));
                    rowCard.addView(restoreBtn, restoreLp);

                    ui.add(box, rowCard, 7);
                }
            } else if (!savedIgnored.isEmpty()) {
                LinearLayout ruleCard = ui.row();
                ruleCard.setGravity(Gravity.CENTER_VERTICAL);
                ruleCard.setPadding(dp(13), dp(10), dp(13), dp(10));
                ui.bindSurface(ruleCard, PhoneUiKit.PANEL, 14);
                TextView ruleLabel = ui.text(
                        "已保存 " + savedIgnored.size() + " 项历史忽略规则（当前对应权限均正常）",
                        12, MUTED, false);
                ruleCard.addView(ruleLabel, new LinearLayout.LayoutParams(0, -2, 1f));
                Button clearRulesBtn = ui.button("清空规则", () -> {
                    TopHeaderAndCarAudioPolicy.clearAllIgnoredReminders(homeDisplay);
                    syncReminderUiAfterIgnoreChange();
                    toast("已清空历史忽略规则");
                    renderSheet[0].run();
                }, true);
                clearRulesBtn.setSingleLine(true);
                clearRulesBtn.setTextSize(12f);
                clearRulesBtn.setMinHeight(dp(34));
                clearRulesBtn.setMinimumHeight(dp(34));
                clearRulesBtn.setPadding(dp(11), dp(4), dp(11), dp(4));
                LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(-2, -2);
                clearLp.setMarginStart(dp(8));
                ruleCard.addView(clearRulesBtn, clearLp);
                ui.add(box, ruleCard, 12);
            }

            if (fromSettings) {
                ui.add(box, ui.text("权限与后台快捷设置", 13, MUTED, true), 16);
                boolean exempt = VendorKeepAlive.isIgnoringBatteryOptimizations(this);
                appendKeepAliveHubToolCard(
                        box,
                        "省电策略与自启动",
                        SettingsPageController.formatBatteryGuideSubtitle(
                                exempt, rom, app.activeReclaimBanner()),
                        "去设置",
                        () -> {
                            if (holder[0] != null) holder[0].dismiss();
                            runtimeLogs.showBatteryGuide();
                        },
                        8);
                appendKeepAliveHubToolCard(
                        box,
                        "通知监听与受限解锁",
                        SettingsPageController.notificationAccessSubtitle(
                                MiHomeNotificationListener.hasAccess(this)),
                        "查看",
                        () -> {
                            if (holder[0] != null) holder[0].dismiss();
                            runtimeLogs.showNotificationKeepAliveGuide();
                        },
                        8);
                appendKeepAliveHubToolCard(
                        box,
                        "应用权限与系统信息",
                        "前往系统设置管理蓝牙、位置与通知权限",
                        "打开",
                        () -> {
                            if (holder[0] != null) holder[0].dismiss();
                            VendorKeepAlive.openApplicationDetails(this, this::toast);
                        },
                        8);
                appendKeepAliveHubToolCard(
                        box,
                        "新手激活与权限自检向导",
                        "返回首页重新展开激活与权限自检清单",
                        "展开",
                        () -> {
                            if (holder[0] != null) holder[0].dismiss();
                            reopenOnboardingChecklistToHome();
                        },
                        8);
            }
        };

        renderSheet[0].run();

        AlertDialog.Builder builder = dialogs.builder()
                .setTitle("后台运行与权限提醒")
                .setView(sheetScroll);
        if (fromSettings) {
            builder.setTitle(SettingsPageController.KEEP_ALIVE_HUB_ROW_TITLE);
        }
        if (!initialSummary.issues().isEmpty()) {
            builder.setNeutralButton("全部忽略", (d, w) -> {
                TopHeaderAndCarAudioPolicy.ignoreAllReminders(
                        homeDisplay, computeKeepAliveHealthSummary().issues());
                syncReminderUiAfterIgnoreChange();
                toast("已忽略全部当前提醒，可在「设置 → 后台运行」恢复");
            });
        } else if (!initialSavedIgnored.isEmpty()) {
            builder.setNeutralButton("恢复全部提醒", (d, w) -> {
                TopHeaderAndCarAudioPolicy.clearAllIgnoredReminders(homeDisplay);
                syncReminderUiAfterIgnoreChange();
                toast("已恢复全部后台运行提醒");
            });
        }
        if (!fromSettings) {
            builder.setPositiveButton("后台运行设置", (d, w) -> setSettingsOpen(true));
        }
        builder.setNegativeButton(fromSettings ? "完成" : "关闭", null);
        holder[0] = builder.show();
    }

    private void appendKeepAliveHubToolCard(LinearLayout parent,
                                            String title,
                                            String subtitle,
                                            String actionLabel,
                                            Runnable action,
                                            int topDp) {
        LinearLayout rowCard = ui.row();
        rowCard.setGravity(Gravity.CENTER_VERTICAL);
        rowCard.setPadding(dp(13), dp(11), dp(12), dp(11));
        ui.bindSurface(rowCard, PhoneUiKit.CONTROL, 15);

        LinearLayout copy = ui.column();
        ui.add(copy, ui.text(title, 14, INK, true), 0);
        if (subtitle != null && !subtitle.isEmpty()) {
            ui.add(copy, ui.text(subtitle, 12, MUTED, false), 2);
        }
        rowCard.addView(copy, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView pill = ui.actionCapsule(actionLabel, action);
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(-2, -2);
        pillLp.setMarginStart(dp(8));
        rowCard.addView(pill, pillLp);
        rowCard.setOnClickListener(v -> action.run());
        ui.add(parent, rowCard, topDp);
    }

    private void reopenOnboardingChecklistToHome() {
        setSettingsOpen(false);
        selectHomeTab(HomeLayoutMode.Tab.COCKPIT, true);
        if (onboardingSection != null) {
            onboardingSection.reopenFromSettings();
            updateScreen();
            if (homeScroll != null) homeScroll.post(() -> homeScroll.smoothScrollTo(0, 0));
        }
    }

    private void addHomeFeature(HomeFeature feature, View card) {
        homeFeaturePanels.put(feature, card);
        updateHomeFeature(feature);
    }

    private void updateHomeFeature(HomeFeature feature) {
        if (feature == HomeFeature.BLUETOOTH_KEY) {
            bluetoothKeySection.renderIfReady();
            syncDedicatedTabTopMargins();
            return;
        }
        View panel = homeFeaturePanels.get(feature);
        if (panel == null) return;
        boolean visible;
        if (homeLayoutMode == HomeLayoutMode.Mode.THREE_TAB) {
            HomeLayoutMode.Tab ownerTab = (feature == HomeFeature.WEARABLE || feature == HomeFeature.LOGS)
                    ? HomeLayoutMode.Tab.WEARABLE
                    : HomeLayoutMode.Tab.SEAMLESS;
            visible = HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                    ownerTab, feature, app.brand.readOnly());
        } else {
            visible = HomeLayoutMode.showsFeaturePanel(
                    homeLayoutMode,
                    activeHomeTab,
                    feature,
                    settingsController.showsHomeFeature(feature),
                    app.brand.readOnly());
        }
        panel.setVisibility(visible ? View.VISIBLE : View.GONE);
        syncDedicatedTabTopMargins();
    }

    private CockpitPullRefreshPolicy.Availability resolveCockpitPullAvailability() {
        boolean needsBrand = app.needsBrandSelection();
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        boolean hasBoundCard = card != null;
        boolean demoActive = !hasBoundCard && demoCockpit != null && demoCockpit.isInlineActive();
        boolean readOnly = app.brand != null && app.brand.readOnly();
        boolean manualRefreshSupported = hasBoundCard
                && !readOnly
                && (cockpitCard == null || cockpitCard.isManualRefreshSupported());
        boolean refreshSpinning = hasBoundCard && cockpitCard != null && cockpitCard.isRefreshSpinning();
        boolean controlBusy = externalControlBusy
                || (app.actions != null && app.actions.controlPause() != ActionRouter.ControlPause.NONE);
        return CockpitPullRefreshPolicy.resolveAvailability(
                needsBrand,
                readOnly,
                hasBoundCard,
                demoActive,
                manualRefreshSupported,
                refreshSpinning,
                controlBusy);
    }

    private void setSettingsOpen(boolean open) {
        if (open && homeScroll != null) {
            homeScroll.resetPullStateImmediate();
        }
        settingsOpen = open;
        updatePageVisibility();
        updateHomeFeature(HomeFeature.BLUETOOTH_KEY);
        updatePageBackCallback();
        if (open) {
            settingsController.updateSettingsSummary();
            settingsPage.requestApplyInsets();
        } else {
            refreshTopHeaderKeepAliveCapsule();
        }
        themeClock.refresh();
    }

    private void setLedgerOpen(boolean open) {
        if (open && homeScroll != null) {
            homeScroll.resetPullStateImmediate();
        }
        ledger.showPage(open);
        updatePageVisibility();
        updatePageBackCallback();
        themeClock.refresh();
    }

    private void onBrandCenterOpened() {
        if (homeScroll != null) {
            homeScroll.resetPullStateImmediate();
        }
        updatePageVisibility();
        updatePageBackCallback();
        themeClock.refresh();
    }

    private void onBrandCenterClosed() {
        pendingAddNewVehicleFromGarage = false;
        updatePageVisibility();
        updatePageBackCallback();
        if (settingsOpen) settingsController.updateSettingsSummary();
        themeClock.refresh();
        maybeShowFreeNotice();
    }

    private void updatePageVisibility() {
        boolean covered = ledger.pageOpen() || (brandCenter != null && brandCenter.pageOpen());
        int visiblePage = covered ? View.INVISIBLE : View.VISIBLE;
        settingsPage.setVisibility(settingsOpen ? visiblePage : View.GONE);
        homeRoot.setVisibility(settingsOpen ? View.GONE : visiblePage);
        if (!settingsOpen && !covered) {
            revealBottomNavBar(false);
        }
    }

    private void updatePageBackCallback() {
        if (Build.VERSION.SDK_INT < 33) return;
        boolean canCloseBrand = brandCenter != null && brandCenter.pageOpen() && !app.needsBrandSelection();
        boolean subpageOpen = canCloseBrand || ledger.pageOpen() || settingsOpen;
        boolean canBackToCockpit = HomeLayoutMode.shouldInterceptBackToCockpit(
                homeLayoutMode, activeHomeTab, subpageOpen);
        boolean nestedPage = subpageOpen || canBackToCockpit;
        if (nestedPage && pageBackCallback == null) {
            OnBackInvokedCallback callback = () -> {
                if (brandCenter != null && brandCenter.pageOpen() && !app.needsBrandSelection()) {
                    brandCenter.close();
                } else if (ledger.pageOpen()) {
                    setLedgerOpen(false);
                } else if (settingsOpen) {
                    setSettingsOpen(false);
                } else if (HomeLayoutMode.shouldInterceptBackToCockpit(homeLayoutMode, activeHomeTab, false)) {
                    selectHomeTab(HomeLayoutMode.Tab.COCKPIT, false, true);
                }
            };
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
            pageBackCallback = callback;
        } else if (!nestedPage && pageBackCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((OnBackInvokedCallback) pageBackCallback);
            pageBackCallback = null;
        }
    }

    private void refreshOnboardingChecklist(GalaxyWidgets.Card card, boolean needsConfig) {
        if (onboardingSection == null) return;
        VendorKeepAlive.RomFamily rom = VendorKeepAlive.currentRomFamily();
        boolean wearReady = app.hasService() || app.wearServiceEnabled()
                || AppUpdater.isVersion(app.installedWearVersion());
        boolean voiceReady = app.voiceEnabled() && MiHomeNotificationListener.hasAccess(this);
        boolean keyActive = app.wantsAnyKeyMonitoring();
        boolean dismissed = homeDisplay != null
                && homeDisplay.getBoolean(OnboardingChecklistController.KEY_ONBOARDING_DISMISSED, false);
        OnboardingChecklistController.ChecklistState state = OnboardingChecklistController.evaluate(
                app.needsBrandSelection(),
                app.brand.name,
                app.brand.readOnly(),
                card != null,
                needsConfig,
                app.isArmed(),
                VendorKeepAlive.isIgnoringBatteryOptimizations(this),
                rom,
                app.vendorKeepAliveConfirmed(rom),
                wearReady,
                voiceReady,
                keyActive,
                dismissed,
                onboardingSection.isForceShown());
        onboardingSection.refresh(state);
    }

    private void updateScreen() {
        wearableSection.refreshStatus();
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        VehicleIdentityAnchor.Evaluation antiCrossover = app.evaluateActiveAntiCrossover();
        String rawOfficialVehicleName = card == null ? "" : app.widgets.officialCardVehicleName();
        String officialVehicleName = antiCrossover.allowCacheWrite() ? rawOfficialVehicleName : "";
        String resolvedHeaderTitle = PhoneCockpitCard.resolveCockpitTitle(
                app.brand, app.vehicleName(), officialVehicleName);
        String capsuleTitle = TopHeaderAndCarAudioPolicy.formatTopGarageCapsuleTitle(
                app.needsBrandSelection(), resolvedHeaderTitle);
        vehicleNameText.setText(capsuleTitle);
        showBrandIcon(vehicleNameText, app.brand, 20);
        vehicleNameText.setContentDescription(
                TopHeaderAndCarAudioPolicy.formatTopGarageCapsuleAccessibilityLabel(
                        app.needsBrandSelection(), app.brand.name, resolvedHeaderTitle, app.boundVehicles().size()));
        refreshTopHeaderKeepAliveCapsule();
        settingsController.updateVehicleNameSetting(app.vehicleName());
        boolean prefersCockpit = PhoneCockpitCard.isNativeCockpitPreferred(homeDisplay);
        boolean rearStageAvailable = app.xiaomiRearCard() != null && app.xiaomiRearCard().shouldShowStageThirdPage();
        if (!rearStageAvailable) {
            viewingXiaomiRearCardPage = false;
        }
        if (card == null || !prefersCockpit) {
            viewingOfficialCardPage = false;
            if (card == null) viewingXiaomiRearCardPage = false;
        }
        boolean needsConfig = card != null && app.widgets.needsConfiguration(card);
        refreshOnboardingChecklist(card, needsConfig);
        boolean showsSetup = card != null && app.widgets.showsSetup(card);
        boolean showsUnavailable = card != null && app.widgets.showsUnavailable(card);
        boolean hasOfficialConfirm = app.actions.phoneConfirmationCard() != null;
        boolean autoRevealOfficial = card != null && PhoneCockpitCard.shouldAutoRevealOfficialWidget(
                prefersCockpit, needsConfig, showsSetup, showsUnavailable, hasOfficialConfirm);
        if (autoRevealOfficial) {
            viewingXiaomiRearCardPage = false;
        }
        if (lastAutoRevealOfficial && !autoRevealOfficial) {
            viewingOfficialCardPage = false;
        }
        lastAutoRevealOfficial = autoRevealOfficial;
        PhoneCockpitCard.StagePage targetStagePage;
        if (card == null || autoRevealOfficial || viewingOfficialCardPage) {
            targetStagePage = PhoneCockpitCard.StagePage.OFFICIAL_CARD;
        } else if (rearStageAvailable && viewingXiaomiRearCardPage) {
            targetStagePage = PhoneCockpitCard.StagePage.XIAOMI_REAR_CARD;
        } else {
            targetStagePage = PhoneCockpitCard.StagePage.NATIVE_COCKPIT;
        }
        boolean showCockpit = card != null && targetStagePage == PhoneCockpitCard.StagePage.NATIVE_COCKPIT;
        boolean showRearCard = card != null && targetStagePage == PhoneCockpitCard.StagePage.XIAOMI_REAR_CARD;
        List<PhoneCockpitCard.FleetCapsuleModel> fleetCapsules = app.compileFleetCapsules();
        if (vehicleGarage != null) {
            vehicleGarage.renderStandaloneFleetStrip(
                    fleetCapsules,
                    VehicleGarageController.shouldShowStandaloneFleetStrip(fleetCapsules.size(), showCockpit));
        }
        if (standaloneAntiCrossoverBanner != null) {
            boolean showStandaloneAnti = VehicleGarageController.shouldShowStandaloneAntiCrossoverBanner(
                    card != null, showCockpit, antiCrossover);
            standaloneAntiCrossoverBanner.setVisibility(showStandaloneAnti ? View.VISIBLE : View.GONE);
            if (showStandaloneAnti) {
                standaloneAntiCrossoverBanner.setText(
                        VehicleGarageController.formatStandaloneAntiCrossoverBanner(antiCrossover));
            }
        }
        Map<CarAction, BrandAdapter.Control> preResolvedControls = card == null ? Map.of() : app.widgets.resolve();
        boolean canConfigureCard = card != null && app.widgets.canConfigure(card);
        boolean hasMarkableLynk = card != null && hasMarkableLynkSlot();
        boolean needsCockpitSlotSetup = card != null && !app.brand.readOnly() && preResolvedControls.isEmpty();
        updateCockpitSwitcherBar(PhoneCockpitCard.resolveTopCalibrationBarState(
                card != null,
                prefersCockpit,
                autoRevealOfficial,
                showCockpit,
                showRearCard,
                hasOfficialConfirm,
                canConfigureCard,
                hasMarkableLynk,
                needsCockpitSlotSetup));
        updateRearDiscoveryBanner(card != null && !autoRevealOfficial, showRearCard);
        showWidget(card, targetStagePage, rearStageAvailable);
        boolean showReadOnlySummary = card != null && app.brand.readOnly() && !showCockpit;
        readOnlyStatus.setVisibility(showReadOnlySummary ? View.VISIBLE : View.GONE);
        if (showReadOnlySummary) updateReadOnlyStatus();
        DepartureGuard.Report report = app.smartAlerts().currentReport();
        departureCard.setVisibility(report == null ? View.GONE : View.VISIBLE);
        departureCard.setText(report == null ? "" : "智能离车守护　›\n" + report.brief() + "\n" + report.detail());
        String latest = card == null || app.brand.readOnly() ? "" : app.actions.recentControls(true);
        String compactRecent = CockpitControlBarPolicy.formatCompactRecentControlLabel(latest);
        int recentVis = compactRecent.isEmpty() ? View.GONE : View.VISIBLE;
        if (recentControlsHost != null) {
            recentControlsHost.setVisibility(recentVis);
        }
        recentControls.setVisibility(recentVis);
        recentControls.setText(compactRecent.replace("　›", ""));
        runtimeLogs.refreshWifiHintIfThresholdChanged();
        updateParkingCard();
        runtimeLogs.updateLogs();
        voiceSection.updateVoiceControls();
        if (nfcSection != null) nfcSection.refreshSummary();
        if (quickTilesSection != null) quickTilesSection.refreshTilesPanel();
        updateHomeFeature(HomeFeature.BLUETOOTH_KEY);
        controlPanel.setVisibility(card == null || app.brand.readOnly() ? View.GONE : View.VISIBLE);
        pendingDisabledOfficialPackage = false;
        if (card == null) {
            voiceSection.updateMiHomeCopyPage(null, Map.of());
            phoneConfirmation.setVisibility(View.GONE);
            pendingConfirmationBanner.setVisibility(View.GONE);
            if (officialUpgradeBanner != null) officialUpgradeBanner.setVisibility(View.GONE);
            boolean hasProvider = app.widgets != null && app.widgets.probe();
            String missingProviderHint = "";
            BrandConfig siblingSwitchTarget = null;
            String siblingSwitchLabel = "";
            if (!hasProvider && !app.needsBrandSelection()) {
                BrandPack.OfficialStatus extStatus = null;
                if (app.brand.external() && app.brand.pack != null) {
                    extStatus = app.brand.pack.officialState(getPackageManager()).status();
                }
                boolean currentPkgVisible = GalaxyWidgets.isOfficialPackageVisible(
                        getPackageManager(), app.brand.packageName);
                boolean currentPkgDisabled = currentPkgVisible
                        && extStatus != BrandPack.OfficialStatus.UNRECOGNIZED
                        && VendorKeepAlive.isPackageDisabled(getPackageManager(), app.brand.packageName);
                pendingDisabledOfficialPackage = currentPkgDisabled;
                BrandConfig sibling = WidgetConfigurationPolicy.siblingGeelyFamilyBrand(app.brand);
                boolean siblingVisible = sibling != null
                        && (GalaxyWidgets.isOfficialPackageVisible(getPackageManager(), sibling.packageName)
                                || GalaxyWidgets.hasInstalledWidgetProvider(this, sibling));
                VendorKeepAlive.RomFamily rom = VendorKeepAlive.currentRomFamily();
                WidgetConfigurationPolicy.MissingProviderGuidance guidance =
                        WidgetConfigurationPolicy.resolveMissingProviderGuidance(
                                app.brand, extStatus, currentPkgVisible, currentPkgDisabled, siblingVisible, rom);
                missingProviderHint = guidance.statusHint();
                siblingSwitchTarget = guidance.switchTarget();
                siblingSwitchLabel = guidance.switchButtonLabel();
                if (setupPermissionHelp != null) {
                    setupPermissionHelp.setText(WidgetConfigurationPolicy.missingProviderActionLabel(
                            rom, currentPkgDisabled, app.brand.appName));
                }
            }
            pendingSiblingSwitchTarget = siblingSwitchTarget;
            if (switchSiblingBrand != null) {
                if (!hasProvider && siblingSwitchTarget != null) {
                    switchSiblingBrand.setText(siblingSwitchLabel);
                    switchSiblingBrand.setVisibility(View.VISIBLE);
                } else {
                    switchSiblingBrand.setVisibility(View.GONE);
                }
            }
            if (setupPermissionHelp != null) {
                setupPermissionHelp.setVisibility(
                        !hasProvider && !app.needsBrandSelection() ? View.VISIBLE : View.GONE);
            }
            setupStatus.setText(app.needsBrandSelection() ? "请先选择车辆品牌"
                    : app.brand.readOnly() ? (hasProvider ? "添加后读取官方卡片车况。" : missingProviderHint)
                    : hasProvider ? "授权添加后，同步卡片车况和可识别的车控按钮。" : missingProviderHint);
            addWidget.setEnabled(hasProvider && pendingBind == NO_WIDGET);
            return;
        }
        Map<CarAction, BrandAdapter.Control> controls = preResolvedControls;
        boolean cockpitBusy = externalControlBusy || app.actions.controlPause() != ActionRouter.ControlPause.NONE;
        PhoneCockpitCard.Model cockpitModel = PhoneCockpitCard.compileModel(
                app.brand,
                app.vehicleName(),
                officialVehicleName,
                app.cockpitEffectiveReading(antiCrossover),
                app.wearDialSnapshot(),
                controls,
                app.isArmed(),
                cockpitBusy,
                app.actions.confirmations.switchStateCheckEnabled(),
                fleetCapsules,
                antiCrossover);
        if (pendingPostRecreateSwitchPrompt && resumed) {
            pendingPostRecreateSwitchPrompt = false;
            if (!antiCrossover.allowRemoteControl() && vehicleGarage != null) {
                homeRoot.post(() -> vehicleGarage.maybePromptAntiCrossoverOnSwitch());
            }
        }
        cockpitCard.render(app, cockpitModel, controls);
        if (xiaomiRearStagePage != null && rearStageAvailable) {
            xiaomiRearStagePage.render(app, cockpitModel);
        }
        voiceSection.updateMiHomeCopyPage(card, controls);
        updateBandControls(controls);
        String statusOverride = WidgetConfigurationPolicy.mappingStatusOverride(
                app.widgets.showsUnavailable(card),
                app.widgets.showsSetup(card),
                app.brand.recognizedIconsOnly(),
                app.widgets.needsConfiguration(card),
                app.brand.name,
                app.brand.appName);
        if (statusOverride.isEmpty() && card != null) {
            statusOverride = WidgetConfigurationPolicy.unsupportedLegacyCardStatus(
                    app.brand.id, app.widgets.layoutName(card));
        }
        if (!statusOverride.isEmpty()) {
            mappingStatus.setText(statusOverride);
            if (mappingFeedbackAction != null) {
                mappingFeedbackAction.setVisibility(View.GONE);
            }
        }
        updateOfficialUpgradeBanner();
    }

    private void updateOfficialUpgradeBanner() {
        if (officialUpgradeBanner == null) return;
        OfficialAppUpgradeDetector.UpgradeAlert alert = app.activeOfficialUpgradeAlert();
        if (alert == null || !alert.brandId().equals(app.brand.id)) {
            officialUpgradeBanner.setVisibility(View.GONE);
            return;
        }
        officialUpgradeBanner.setText(alert.bannerText());
        officialUpgradeBanner.setVisibility(View.VISIBLE);
    }

    private void openIncompleteRecognitionFeedback() {
        String prefill = pendingIncompleteRecognitionSummary;
        if (probeSandbox != null) {
            probeSandbox.openFeedback(FeedbackUploader.Category.CONTROL, prefill);
        } else {
            FeedbackDialog.show(this, app, dialogs, "", FeedbackUploader.Category.CONTROL, prefill, true);
        }
    }

    private void showOfficialUpgradeAlertDialog() {
        OfficialAppUpgradeDetector.UpgradeAlert alert = app.activeOfficialUpgradeAlert();
        if (alert == null) return;
        dialogs.builder()
                .setTitle("官方 App 升级兼容提示")
                .setMessage(alert.logDetail()
                        + "\n\n建议先点「打开官方 App」确认登录态并刷新桌面小组件；若卡片仍无法解析，可点「反馈异常快照」自动附带当前组件快照一键上报。")
                .setPositiveButton("反馈异常快照", (d, w) -> {
                    if (probeSandbox != null) {
                        probeSandbox.openFeedback(FeedbackUploader.Category.CONTROL, alert.logDetail());
                    }
                })
                .setNeutralButton("打开" + alert.appName(), (d, w) -> {
                    if (!OfficialAppUpgradeDetector.launchOfficialApp(this, app.brand.packageName)) {
                        toast("未找到可打开的" + alert.appName());
                    }
                })
                .setNegativeButton("不再提示此版本", (d, w) -> {
                    app.dismissOfficialUpgradeAlert(alert);
                    updateOfficialUpgradeBanner();
                })
                .show();
    }

    private void updateReadOnlyStatus() {
        var reading = app.widgets.read();
        if (reading.updatedAt() == 0) {
            readOnlyStatus.setText("已绑定 · 暂无车况，请在官方 App 登录、绑定车辆并刷新");
            return;
        }
        var lines = new ArrayList<String>();
        if (reading.totalKm() != null) {
            boolean pureFuel = reading.electricKm() == null && reading.fuelKm() == null
                    && reading.electricPercent() == null;
            lines.add((pureFuel ? "燃油续航 " : "综合续航 ") + reading.totalKm() + " km");
        }
        if (reading.electricKm() != null) lines.add("纯电续航 " + reading.electricKm() + " km");
        if (reading.fuelKm() != null) lines.add("燃油续航 " + reading.fuelKm() + " km");
        if (reading.electricPercent() != null) lines.add("电量 " + reading.electricPercent() + "%");
        if (reading.fuelPercent() != null) lines.add("油量 " + reading.fuelPercent() + "%");
        if (!reading.motion().isEmpty()) lines.add(reading.motion());
        lines.add("更新时间 " + reading.updatedLabel());
        readOnlyStatus.setText(String.join("\n", lines));
    }

    private void updateBandControls(Map<CarAction, BrandAdapter.Control> controls) {
        ControlAuthorizationPrompt.Target authTarget = app.authorizationTarget();
        boolean armed = authTarget.armed();
        boolean hasReady = controls.values().stream().anyMatch(BrandAdapter.Control::ready);
        boolean showingCockpit = cockpitStage != null && cockpitStage.isShowingCockpit();
        boolean strictRefreshStale = controls.isEmpty() && app.widgets != null && app.widgets.isStrictRefreshStale();
        String refreshTarget = showingCockpit ? "座舱卡片右上角刷新" : "下方「刷新车况」";
        List<String> displaySlots = app.widgets == null
                ? app.brand.slots
                : app.widgets.displayControlSlots(controls);
        boolean isLynk = app.brand == BrandConfig.LYNKCO;
        long lynkVerified = isLynk
                ? controls.values().stream().filter(control -> control.target() != null).count() : 0;
        GalaxyWidgets.Card card = authTarget.card();
        Set<String> droppedDuplicateLockSlots = (card != null && app.widgets != null)
                ? app.widgets.droppedDuplicateLockSlots(card)
                : Collections.emptySet();
        boolean duplicateLockIconsDropped = !droppedDuplicateLockSlots.isEmpty();
        int matchedDisplaySlots = countMatchedDisplaySlots(displaySlots, controls);
        String resolvedMappingText = "";
        List<String> recognized = new ArrayList<>();
        if (strictRefreshStale) {
            mappingStatus.setText("车况待刷新 · 超 10 分钟");
            lynkIconStatus.setVisibility(View.VISIBLE);
            lynkIconStatus.setText("已开启控车前强制刷新 · 请点击" + refreshTarget + "更新后再控车");
        } else {
            resolvedMappingText = isLynk
                    ? (lynkVerified < controls.size()
                            ? "已同步 " + lynkVerified + "/" + controls.size() + " 个功能"
                            : "已同步 " + controls.size() + " 个功能")
                    : "功能已同步 · " + controls.size() + "/" + displaySlots.size();
            mappingStatus.setText(resolvedMappingText);
            if (isLynk) {
                for (BrandAdapter.Control control : controls.values()) {
                    if (control.target() == null) continue;
                    LynkWidgetIcons.Kind icon = control.target().lynkIcon();
                    String item = icon != null ? icon.label()
                            : (!control.target().lockState().isEmpty() ? control.target().lockState() + "（已标记）" : "");
                    if (!item.isEmpty() && !recognized.contains(item)) recognized.add(item);
                }
            }
            if (app.brand.recognizedIconsOnly()) {
                for (String slot : displaySlots) {
                    recognized.add((recognized.size() + 1) + " "
                            + formatRecognizedSlotSummaryLabel(app.brand, slot, controls, droppedDuplicateLockSlots));
                }
            }
            lynkIconStatus.setVisibility(recognized.isEmpty() ? View.GONE : View.VISIBLE);
            if (!recognized.isEmpty()) lynkIconStatus.setText("自动识别 · " + String.join("、", recognized));
        }
        boolean hasSystemConfigure = card != null && app.widgets.hasSystemConfigure(card);
        boolean canConfigure = card != null && app.widgets.canConfigure(card);
        boolean needsConfig = card != null && app.widgets.needsConfiguration(card);
        boolean showsSetup = card != null && app.widgets.showsSetup(card);
        boolean showsUnavailableEarly = card != null && app.widgets.showsUnavailable(card);
        boolean layoutPending = card == null || app.widgets.isPrimaryLayoutPending();
        boolean cardLoading = card != null && app.widgets.effectiveCardLoading(card);
        boolean hasOfficialConfirm = app.widgets != null && app.widgets.hasOfficialConfirmation();
        String legacyCardHint = card != null
                ? WidgetConfigurationPolicy.unsupportedLegacyCardHint(
                        app.brand.id, app.widgets.layoutName(card), app.brand.appName)
                : "";
        int totalExpectedSlots = isLynk
                ? (controls.isEmpty() ? displaySlots.size() : controls.size())
                : displaySlots.size();
        int recognizedControlCount = isLynk ? (int) lynkVerified : controls.size();
        WidgetConfigurationPolicy.IncompleteRecognitionGuide recognitionGuide =
                WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                        card != null,
                        app.brand.readOnly(),
                        strictRefreshStale,
                        layoutPending,
                        showsUnavailableEarly,
                        showsSetup,
                        needsConfig,
                        !legacyCardHint.isEmpty(),
                        cardLoading,
                        hasOfficialConfirm,
                        isLynk,
                        recognizedControlCount,
                        matchedDisplaySlots,
                        totalExpectedSlots,
                        app.brand.name,
                        app.brand.appName,
                        resolvedMappingText,
                        recognized,
                        droppedDuplicateLockSlots);
        pendingIncompleteRecognitionSummary = recognitionGuide.prefillSummary();
        if (mappingFeedbackAction != null) {
            mappingFeedbackAction.setText(recognitionGuide.actionLabel().isEmpty()
                    ? WidgetConfigurationPolicy.INCOMPLETE_RECOGNITION_ACTION_LABEL
                    : recognitionGuide.actionLabel());
            mappingFeedbackAction.setVisibility(recognitionGuide.visible() ? View.VISIBLE : View.GONE);
        }
        boolean showRecognizedSlots = CockpitControlBarPolicy.shouldShowRecognizedSlotSummary(
                strictRefreshStale,
                recognitionGuide.visible(),
                duplicateLockIconsDropped,
                showingCockpit,
                !recognized.isEmpty());
        lynkIconStatus.setVisibility(showRecognizedSlots ? View.VISIBLE : View.GONE);
        String setupHint = !legacyCardHint.isEmpty()
                ? legacyCardHint
                : recognitionGuide.visible()
                        ? recognitionGuide.disarmedZeroReadyHint()
                        : WidgetConfigurationPolicy.setupHint(
                                needsConfig, showsSetup, duplicateLockIconsDropped, app.brand.appName);
        boolean anyWearableConfirmOn = controls.entrySet().stream()
                .anyMatch(entry -> entry.getValue().target() != null
                        && app.actions.confirmations.confirmationSettings(
                                entry.getKey(), entry.getValue().target()).wearable());
        LearnedExecutionStore.BrandSnapshot learnedFg = app.learnedForegroundSnapshot();
        boolean unnecessaryFgLaunch = app.brand.controls != null
                && !app.brand.controls.foregroundLaunch()
                && !app.brand.controls.hasActionLevelForegroundRules()
                && !learnedFg.requiresAnyForegroundJump()
                && !learnedFg.suspectQueuedBroadcast()
                && app.actions.confirmations.foregroundLaunchEnabled();
        String baseArmedHint = ControlPolicy.compactArmedControlSubtitle(unnecessaryFgLaunch);
        String armedHint = duplicateLockIconsDropped
                ? (unnecessaryFgLaunch
                        ? (baseArmedHint + "\n" + WidgetConfigurationPolicy.DUPLICATE_LOCK_ICONS_HINT)
                        : WidgetConfigurationPolicy.DUPLICATE_LOCK_ICONS_HINT)
                : baseArmedHint;
        String staleControlHint = "车况已超过 10 分钟 · 请先点击" + refreshTarget + "更新车况";
        boolean showsUnavailable = card != null && app.widgets.showsUnavailable(card);
        String rawDetailHint = armed ? armedHint
                : strictRefreshStale ? staleControlHint
                : showsUnavailable ? WidgetConfigurationPolicy.unavailableControlHint(hasSystemConfigure, app.brand.appName)
                : duplicateLockIconsDropped ? WidgetConfigurationPolicy.DUPLICATE_LOCK_ICONS_HINT
                : hasReady ? "点击右侧允许后，即可通过穿戴、语音与 NFC 控车" : setupHint;
        activeAuthTone = CockpitControlBarPolicy.resolveAuthVisualTone(
                armed, unnecessaryFgLaunch, strictRefreshStale, hasReady, duplicateLockIconsDropped);
        if (authStateTitle != null) {
            authStateTitle.setText(CockpitControlBarPolicy.resolveAuthMasterTitle(
                    armed, strictRefreshStale, showsUnavailable, hasReady));
        }
        if (authStateDot != null) {
            applyAuthStateDotStyle(authStateDot, activeHeaderPalette);
        }
        if (mappingStatus != null) {
            CharSequence mapText = mappingStatus.getText();
            mappingStatus.setVisibility(mapText == null || mapText.length() == 0 ? View.GONE : View.VISIBLE);
        }
        controlStatus.setVisibility(View.VISIBLE);
        controlStatus.setText(CockpitControlBarPolicy.resolveAuthMasterSubtitle(
                armed, unnecessaryFgLaunch, duplicateLockIconsDropped, rawDetailHint));
        boolean tappableOptimize = armed && unnecessaryFgLaunch;
        boolean tappableReconfigureLocks = !tappableOptimize && duplicateLockIconsDropped && canConfigure && card != null;
        controlStatus.setClickable(tappableOptimize || tappableReconfigureLocks);
        controlStatus.setOnClickListener(tappableOptimize
                ? v -> showControlConfirmationSettings()
                : (tappableReconfigureLocks ? v -> app.widgets.configure(this, card) : null));
        boolean idleForControl = !externalControlBusy && app.actions.controlPause() == ActionRouter.ControlPause.NONE;
        boolean showConfigure = CockpitControlBarPolicy.shouldShowInlinePrimaryConfigureButton(
                armed, needsConfig, hasReady, canConfigure);
        configureWidget.setVisibility(showConfigure ? View.VISIBLE : View.GONE);
        configureWidget.setActivated(needsConfig);
        configureWidget.setEnabled(idleForControl);

        boolean showExtRefresh = app.brand.externalControl() && !showingCockpit;
        boolean showExtControl = app.brand.externalControl() && armed && !showingCockpit;
        externalRefresh.setVisibility(showExtRefresh ? View.VISIBLE : View.GONE);
        externalRefresh.setEnabled(idleForControl);
        externalControl.setVisibility(showExtControl ? View.VISIBLE : View.GONE);
        externalControl.setEnabled(hasReady && idleForControl);
        if (externalControlRow != null) {
            externalControlRow.setVisibility((showExtRefresh || showExtControl) ? View.VISIBLE : View.GONE);
            if (externalRefresh.getLayoutParams() instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams extRefLp = (LinearLayout.LayoutParams) externalRefresh.getLayoutParams();
                int wantStart = showExtControl ? dp(6) : 0;
                if (extRefLp.getMarginStart() != wantStart) {
                    extRefLp.setMarginStart(wantStart);
                    externalRefresh.setLayoutParams(extRefLp);
                }
            }
        }
        rebindWidget.setVisibility(View.GONE);
        rebindWidget.setEnabled(idleForControl);
        if (!authTarget.equals(displayedAuthorization)) {
            liveControl.cancelPendingInputEvents();
            liveControl.setPressed(false);
            if (authorizationDialog != null) authorizationDialog.dismiss();
            displayedAuthorization = authTarget;
            ControlAuthorizationPrompt master = ControlAuthorizationPrompt.fromMaster(authTarget);
            liveControl.setOnClickListener(v -> {
                if (v == liveControl && v.isShown()) showAuthorizationPrompt(master);
            });
        }
        liveControl.setText(armed ? "关闭车控" : "允许车控");
        liveControl.setActivated(!armed);
        liveControl.setEnabled(armed || hasReady);
        applyAuthMasterPillStyle(liveControl, activeHeaderPalette);
        confirmationSettings.setEnabled(strictRefreshStale
                || controls.values().stream().anyMatch(control -> control.target() != null));
        if (widgetMoreBtn != null) {
            widgetMoreBtn.setEnabled(idleForControl && card != null);
        }
        boolean showLynkMark = app.brand == BrandConfig.LYNKCO && hasMarkableLynkSlot();
        lynkManualMark.setVisibility((showLynkMark && !armed) ? View.VISIBLE : View.GONE);
        voiceConfirmation.setVisibility(View.GONE);
        phoneConfirmation.setVisibility(View.GONE);
        boolean hasVoicePending = app.actions.confirmations.pendingMiHome() != null;
        boolean hasPhonePending = app.actions.phoneConfirmationCard() != null;
        if (hasVoicePending) {
            pendingConfirmationBanner.setText("待确认：米家语音操作 · 点击处理");
            pendingConfirmationBanner.setOnClickListener(v -> showVoiceConfirmation(null));
            pendingConfirmationBanner.setVisibility(View.VISIBLE);
        } else if (hasPhonePending) {
            pendingConfirmationBanner.setText("待确认：" + app.brand.name + "官方确认 · 点击处理");
            pendingConfirmationBanner.setOnClickListener(v -> showOfficialConfirmation());
            pendingConfirmationBanner.setVisibility(View.VISIBLE);
        } else {
            pendingConfirmationBanner.setVisibility(View.GONE);
        }
    }

    private void chooseExternalControl() {
        chooseExternalControl(() -> true, app.brand.name);
    }

    private void chooseExternalControl(BooleanSupplier sourceReady, String title) {
        if (!app.brand.externalControl() || !app.isArmed() || externalControlBusy || !sourceReady.getAsBoolean()) {
            toast("请先核对官方小组件并允许车控");
            return;
        }
        var brand = app.brand;
        boolean stateCheck = app.actions.confirmations.switchStateCheckEnabled();
        var controls = app.widgets.resolve().entrySet().stream()
                .filter(entry -> ActionRouter.isControlUsableWithStatePolicy(entry.getValue(), stateCheck))
                .collect(Collectors.toList());
        if (controls.isEmpty()) {
            toast("请刷新车况并核对小组件按钮");
            return;
        }
        String vehicle = brand.ownerButtons == null ? app.widgets.liVehicle() : brand.name + "官方小组件当前绑定车辆";
        var labels = controls.stream().map(entry -> entry.getValue().target().title()).toArray(String[]::new);
        dialogs.builder().setTitle(title).setItems(labels, (dialog, which) -> {
            var selected = controls.get(which);
            var target = selected.getValue().target();
            dialogs.builder().setTitle(target.title()).setMessage("车辆 · " + vehicle)
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确认", (confirm, button) -> {
                        externalControlBusy = true;
                        updateScreen();
                        app.actions.confirmExternalOnPhone(brand, selected.getKey(), selected.getValue(),
                                () -> controlScreenReady() && sourceReady.getAsBoolean()
                                        && (brand.ownerButtons != null || vehicle.equals(app.widgets.liVehicle())),
                                (state, note) -> {
                                    externalControlBusy = false;
                                    toast(note);
                                    updateScreen();
                                });
                    }).show();
        }).show();
    }

    private void openConfirmationSettingsFromAutomation() {
        if (app.needsBrandSelection() || app.brand.readOnly() || app.widgets == null) {
            toast("请先在首页绑定并刷新支持控车的官方小组件");
            return;
        }
        List<Map.Entry<CarAction, BrandAdapter.Control>> controls = new ArrayList<>(app.widgets.resolve().entrySet());
        controls.removeIf(entry -> entry.getValue().target() == null);
        if (controls.isEmpty()) {
            toast("请先绑定并刷新官方车控小组件后再配置分动作确认");
            return;
        }
        showControlConfirmationSettings();
    }

    private void showControlConfirmationSettings() {
        List<Map.Entry<CarAction, BrandAdapter.Control>> controls = new ArrayList<>(app.widgets.resolve().entrySet());
        controls.removeIf(entry -> entry.getValue().target() == null);
        if (controls.isEmpty()) return;
        boolean hasVoice = controls.stream().anyMatch(entry -> app.actions.hasVoiceCommand(entry.getKey(), entry.getValue().target()));
        int switchWidth = hasVoice ? dp(56) : dp(68);
        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout fields = column();
        fields.setPadding(dp(20), dp(4), dp(20), dp(10));
        scroll.addView(fields, new ScrollView.LayoutParams(-1, -2));

        List<ConfirmationDraft> drafts = new ArrayList<>();
        AlertDialog[] confirmationSheetRef = new AlertDialog[1];
        boolean showDisarmedBanner = ControlPolicy.shouldShowDisarmedConfirmationBanner(
                app.isArmed(), app.brand.readOnly());
        if (showDisarmedBanner) {
            PhoneUiKit.HealthStatusBanner disarmedAuthBanner = ui.healthStatusBanner(
                    PhoneUiKit.StatusTone.WARNING,
                    ControlPolicy.DISARMED_CONFIRMATION_BANNER_TEXT,
                    ControlPolicy.DISARMED_CONFIRMATION_BANNER_ACTION,
                    () -> {
                        if (confirmationSheetRef[0] != null && confirmationSheetRef[0].isShowing()) {
                            confirmationSheetRef[0].dismiss();
                        }
                        requestControlAuthorization();
                    });
            add(fields, disarmedAuthBanner.root, 0);
        }

        LinearLayout topIntroRow = row();
        TextView topIntroText = text(ControlPolicy.compactConfirmationTopHint(), 12, MUTED, false);
        topIntroRow.addView(topIntroText, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView topInfoBadge = ui.infoBadge("授权确认规则", () -> dialogs.builder()
                .setTitle("默认确认与通道规则")
                .setMessage(ControlPolicy.confirmationDialogTopHint()
                        + "\n\n• 米家确认开启后在手机通知或车控授权页确认（30 秒内有效）；"
                        + "\n• 若在 NFC 设置中开启「所有控车动作强制弹窗确认」，则优先执行全局确认。")
                .setPositiveButton("知道了", null)
                .show());
        LinearLayout.LayoutParams infoBadgeLp = new LinearLayout.LayoutParams(-2, -2);
        infoBadgeLp.setMarginStart(dp(6));
        topIntroRow.addView(topInfoBadge, infoBadgeLp);
        add(fields, topIntroRow, showDisarmedBanner ? 8 : 0);

        PhoneUiKit.HealthStatusBanner matrixRelayBanner = ui.healthStatusBanner(
                PhoneUiKit.StatusTone.INFO, "", "", null);
        matrixRelayBanner.root.setVisibility(View.GONE);
        add(fields, matrixRelayBanner.root, 6);

        LinearLayout heading = row();
        heading.addView(text("动作", 13, MUTED, true), new LinearLayout.LayoutParams(0, -2, 1));
        addConfirmationColumn(heading, hasVoice ? "穿戴" : "穿戴确认", switchWidth);
        if (hasVoice) addConfirmationColumn(heading, "米家", switchWidth);
        addConfirmationColumn(heading, hasVoice ? "NFC" : "NFC确认", switchWidth);
        add(fields, heading, 6);

        boolean harmonyNext = LockscreenExpectationAndSelfTest.isHarmonyNextContainer();
        for (var entry : controls) {
            CarAction action = entry.getKey();
            BrandAdapter.Target target = entry.getValue().target();
            String label = confirmationLabel(action, entry.getValue());
            String displayLabel = LockscreenExpectationAndSelfTest.decorateMatrixRowLabel(
                    app.brand, action, target, label, harmonyNext);
            ConfirmationCoordinator.Settings initial = app.actions.confirmations.confirmationSettings(action, target);
            LinearLayout line = row();
            line.addView(text(displayLabel, 15, INK, false), new LinearLayout.LayoutParams(0, -2, 1));
            Switch wearable = addConfirmationSwitch(line, label + "穿戴确认", initial.wearable(), switchWidth);
            Switch voice = null;
            if (app.actions.hasVoiceCommand(action, target)) {
                voice = addConfirmationSwitch(line, label + "米家确认", initial.voice(), switchWidth);
            } else if (hasVoice) {
                TextView unavailable = text("—", 13, MUTED, false);
                unavailable.setGravity(Gravity.CENTER);
                unavailable.setContentDescription(label + "不支持米家语音");
                line.addView(unavailable, new LinearLayout.LayoutParams(switchWidth, dp(46)));
            }
            Switch automation = addConfirmationSwitch(line, label + "NFC与外部自动化确认", initial.automation(), switchWidth);
            drafts.add(new ConfirmationDraft(action, target, initial, wearable, voice, automation));
            add(fields, line, 0);
        }

        Switch strictRefresh = null;
        if (app.brand.externalControl()) {
            boolean hasOwnerBtns = app.brand.ownerButtons != null;
            PhoneUiKit.CompactSwitchRow refreshSwitchRow = ui.compactSwitchRow(
                    "控车前强制刷新",
                    ControlPolicy.compactStrictRefreshSubtitle(),
                    app.actions.confirmations.strictRefreshEnabled(),
                    () -> dialogs.builder()
                            .setTitle("控车前强制刷新")
                            .setMessage(ControlPolicy.strictRefreshInfoDetail(hasOwnerBtns))
                            .setPositiveButton("知道了", null)
                            .show());
            strictRefresh = refreshSwitchRow.toggle;
            add(fields, refreshSwitchRow.root, 6);
        }

        Switch switchStateCheck = null;
        if (!app.brand.readOnly()) {
            PhoneUiKit.CompactSwitchRow stateSwitchRow = ui.compactSwitchRow(
                    "开关状态确认",
                    ControlPolicy.compactSwitchStateCheckSubtitle(),
                    app.actions.confirmations.switchStateCheckEnabled(),
                    () -> dialogs.builder()
                            .setTitle("开关状态确认")
                            .setMessage(ControlPolicy.switchStateCheckInfoDetail())
                            .setPositiveButton("知道了", null)
                            .show());
            switchStateCheck = stateSwitchRow.toggle;
            add(fields, stateSwitchRow.root, 4);
        }

        Switch foregroundLaunch = null;
        Runnable[] syncOverlayRef = new Runnable[1];
        if (app.brand.controls != null) {
            LearnedExecutionStore.BrandSnapshot learnedSheetFg = app.learnedForegroundSnapshot();
            boolean staticBrandFg = app.brand.controls.foregroundLaunch();
            boolean autoLearnedFg = learnedSheetFg.requiresAnyForegroundJump();
            boolean suspectQueuedFg = learnedSheetFg.suspectQueuedBroadcast();
            boolean effectiveGlobalFg = staticBrandFg || learnedSheetFg.requiresGlobalForeground();
            boolean hasFineFg = app.brand.controls.hasActionLevelForegroundRules()
                    || learnedSheetFg.hasActionSpecificLearnedRules();
            boolean initialFgChecked = app.actions.confirmations.foregroundLaunchEnabled();
            PhoneUiKit.CompactSwitchRow launchSwitchRow = ui.compactSwitchRow(
                    "允许跳转官方 App 执行",
                    ForegroundLaunchPolicy.compactSettingsSubtitle(
                            staticBrandFg, autoLearnedFg, suspectQueuedFg, initialFgChecked, app.brand.appName),
                    initialFgChecked,
                    () -> dialogs.builder()
                            .setTitle("允许跳转官方 App 执行")
                            .setMessage(ForegroundLaunchPolicy.settingsHint(
                                    staticBrandFg || autoLearnedFg, app.brand.appName))
                            .setPositiveButton("知道了", null)
                            .show());
            foregroundLaunch = launchSwitchRow.toggle;
            add(fields, launchSwitchRow.root, 4);

            PhoneUiKit.HealthStatusBanner overlayBanner = ui.healthStatusBanner(
                    PhoneUiKit.StatusTone.INFO, "", "", null);
            add(fields, overlayBanner.root, 4);

            Switch launchToggleRef = foregroundLaunch;
            boolean brandRequiresJump = effectiveGlobalFg || hasFineFg || suspectQueuedFg;
            Runnable syncOverlayRow = () -> {
                boolean fgChecked = launchToggleRef.isChecked();
                launchSwitchRow.setSubtitle(ForegroundLaunchPolicy.compactSettingsSubtitle(
                        staticBrandFg, autoLearnedFg, suspectQueuedFg, fgChecked, app.brand.appName));

                String relayCopy = harmonyNext
                        ? LockscreenExpectationAndSelfTest.BehaviorTier.HARMONY_NEXT_CONTAINER.description
                        : ForegroundLaunchPolicy.compactMatrixRelayBanner(
                                effectiveGlobalFg, hasFineFg || suspectQueuedFg, fgChecked, app.brand.appName);
                if (relayCopy.isEmpty()) {
                    matrixRelayBanner.root.setVisibility(View.GONE);
                } else {
                    PhoneUiKit.StatusTone relayTone = (effectiveGlobalFg && !fgChecked)
                            || (!effectiveGlobalFg && !hasFineFg && !suspectQueuedFg && fgChecked)
                            ? PhoneUiKit.StatusTone.WARNING
                            : PhoneUiKit.StatusTone.INFO;
                    matrixRelayBanner.update(relayTone, relayCopy, "", null);
                    matrixRelayBanner.root.setVisibility(View.VISIBLE);
                }

                boolean relevant = brandRequiresJump || fgChecked || app.actions.jump.enabled();
                boolean grantedNow = ForegroundLaunchPolicy.canDrawOverlays(this);
                overlayBanner.update(
                        grantedNow ? PhoneUiKit.StatusTone.READY : PhoneUiKit.StatusTone.WARNING,
                        ForegroundLaunchPolicy.compactOverlayStatusSummary(grantedNow, app.brand.appName),
                        ForegroundLaunchPolicy.compactOverlayActionLabel(grantedNow),
                        () -> ForegroundLaunchPolicy.openOverlayPermissionSettings(this, this::toast));
                overlayBanner.root.setVisibility(relevant ? View.VISIBLE : View.GONE);
                ForegroundLaunchPolicy.applyShizukuRelaySheetState(
                        brandRequiresJump,
                        fgChecked,
                        harmonyNext,
                        app.brand.appName,
                        app.actions.jump.prereqSnapshot(),
                        launchSwitchRow,
                        matrixRelayBanner);
            };
            syncOverlayRef[0] = syncOverlayRow;
            syncOverlayRow.run();
            foregroundLaunch.setOnCheckedChangeListener((buttonView, isChecked) -> syncOverlayRow.run());
        } else if (harmonyNext) {
            matrixRelayBanner.update(
                    PhoneUiKit.StatusTone.WARNING,
                    LockscreenExpectationAndSelfTest.BehaviorTier.HARMONY_NEXT_CONTAINER.description,
                    "",
                    null);
            matrixRelayBanner.root.setVisibility(View.VISIBLE);
        }

        Switch finalForegroundLaunch = foregroundLaunch;
        TextView[] shizukuRowSummaryRef = new TextView[1];
        TextView[] lockscreenRowSummaryRef = new TextView[1];
        Runnable refreshConfirmationSubRows = () -> {
            if (shizukuRowSummaryRef[0] != null) {
                shizukuRowSummaryRef[0].setText(TripSettings.currentSummary(app));
            }
            if (lockscreenRowSummaryRef[0] != null) {
                lockscreenRowSummaryRef[0].setText(LockscreenExpectationAndSelfTest.compactEntrySummary(
                        app.brand, app.actions.jump.enabled(), app.actions.jump.prereqSnapshot()));
            }
            if (syncOverlayRef[0] != null) syncOverlayRef[0].run();
            updateScreen();
        };
        shizukuRowSummaryRef[0] = ui.addSettingsRow(
                fields,
                TripSettings.DIALOG_TITLE,
                TripSettings.currentSummary(app),
                () -> new TripSettings(this, app, dialogs, ui).show(
                        finalForegroundLaunch == null
                                ? app.actions.confirmations::foregroundLaunchEnabled
                                : finalForegroundLaunch::isChecked,
                        enabled -> {
                            if (finalForegroundLaunch != null && Boolean.TRUE.equals(enabled)) {
                                finalForegroundLaunch.setChecked(true);
                            }
                        },
                        refreshConfirmationSubRows));

        if (app.brand.controls != null) {
            lockscreenRowSummaryRef[0] = ui.addSettingsRow(
                    fields,
                    "锁屏预期与 15 秒接力自测",
                    LockscreenExpectationAndSelfTest.compactEntrySummary(
                            app.brand, app.actions.jump.enabled(), app.actions.jump.prereqSnapshot()),
                    () -> LockscreenExpectationAndSelfTest.showSelfTestAndGuideDialog(
                            this, app, dialogs, ui,
                            quickTilesSection == null ? null : quickTilesSection::openQuickTilesPicker));
        }

        Switch finalStrictRefresh = strictRefresh;
        Switch finalSwitchStateCheck = switchStateCheck;
        confirmationSheetRef[0] = dialogs.builder().setTitle("授权确认").setView(scroll).setNegativeButton("取消", null)
                .setPositiveButton("保存", (dialog, which) -> saveConfirmationSettings(
                        drafts, finalStrictRefresh, finalSwitchStateCheck, finalForegroundLaunch)).show();
    }

    private String confirmationLabel(CarAction action, BrandAdapter.Control control) {
        BrandAdapter.Target target = control.target();
        if (app.brand != BrandConfig.LYNKCO) {
            return !control.slotLabel().isEmpty()
                    ? PhoneCockpitCard.expandPhoneControlSlotLabel(control.slotLabel(), target)
                    : app.brand.defaultActionLabel(action);
        }
        if (target.isLynkLock()) return "车锁";
        if (target.isLynkWindow()) return "车窗";
        String fullLabel = PhoneCockpitCard.expandPhoneControlSlotLabel(target.lynkShortLabel(), target);
        return fullLabel.isEmpty() ? action.label : fullLabel;
    }

    private void addConfirmationColumn(LinearLayout row, String label, int width) {
        TextView heading = text(label, 13, MUTED, true);
        heading.setGravity(Gravity.CENTER);
        heading.setAccessibilityHeading(true);
        row.addView(heading, new LinearLayout.LayoutParams(width, -2));
    }

    private Switch addConfirmationSwitch(LinearLayout row, String label, boolean checked, int width) {
        Switch toggle = styledSwitch(label);
        toggle.setChecked(checked);
        toggle.setMinWidth(dp(48));
        FrameLayout cell = new FrameLayout(this);
        cell.addView(toggle, new FrameLayout.LayoutParams(-2, -1, Gravity.CENTER));
        row.addView(cell, new LinearLayout.LayoutParams(width, dp(48)));
        return toggle;
    }

    private record ConfirmationDraft(CarAction action, BrandAdapter.Target target,
                                     ConfirmationCoordinator.Settings initial,
                                     Switch wearable, Switch voice, Switch automation) {}

    private void saveConfirmationSettings(List<ConfirmationDraft> drafts, Switch strictRefresh,
                                          Switch switchStateCheck, Switch foregroundLaunch) {
        List<ConfirmationCoordinator.Change> changes = new ArrayList<>();
        boolean enabledVoice = false;
        for (ConfirmationDraft draft : drafts) {
            boolean voice = draft.voice() == null ? draft.initial().voice() : draft.voice().isChecked();
            var settings = new ConfirmationCoordinator.Settings(
                    draft.wearable().isChecked(), voice, draft.automation().isChecked());
            if (settings.equals(draft.initial())) continue;
            changes.add(new ConfirmationCoordinator.Change(draft.action(), draft.target(), settings));
            enabledVoice |= voice && !draft.initial().voice();
        }
        boolean refreshChanged = strictRefresh != null
                && app.actions.confirmations.setStrictRefreshEnabled(strictRefresh.isChecked());
        boolean directionChanged = switchStateCheck != null
                && app.actions.confirmations.setSwitchStateCheckEnabled(switchStateCheck.isChecked());
        boolean launchChanged = foregroundLaunch != null
                && app.actions.confirmations.setForegroundLaunchEnabled(foregroundLaunch.isChecked());
        boolean saved = app.actions.confirmations.saveConfirmationSettings(changes);
        if (saved && foregroundLaunch != null && !foregroundLaunch.isChecked()
                && app.trip.enabled(TripPolicy.Feature.QUIET)) {
            app.trip.prefs.edit().putBoolean(app.trip.key(TripPolicy.Feature.QUIET.name()), false).apply();
            app.trip.reload();
        }
        boolean warnedMissingForegroundLaunch = saved
                && ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(
                        app.brand,
                        app.actions.jump.enabled(),
                        foregroundLaunch != null && foregroundLaunch.isChecked(),
                        app.learnedForegroundSnapshot());
        if (warnedMissingForegroundLaunch) {
            toast("提示：「允许跳转官方 App 执行」仍处于关闭状态，跳转类指令将被拦截");
        } else if (saved && ControlPolicy.shouldShowDisarmedConfirmationBanner(app.isArmed(), app.brand.readOnly())) {
            toast(ControlPolicy.DISARMED_CONFIRMATION_SAVED_HINT);
        }
        if ((refreshChanged || directionChanged || launchChanged) && changes.isEmpty() && saved) {
            List<String> notes = new ArrayList<>();
            if (refreshChanged) notes.add("控车前强制刷新已" + (strictRefresh.isChecked() ? "开启" : "关闭"));
            if (directionChanged) notes.add("开关状态确认已" + (switchStateCheck.isChecked() ? "开启" : "关闭"));
            if (launchChanged) notes.add("允许跳转官方 App 执行已" + (foregroundLaunch.isChecked() ? "开启" : "关闭"));
            app.note("授权确认设置已保存", String.join("，", notes), false);
        }
        if (saved && ForegroundLaunchPolicy.shouldPromptOverlayPermissionOnSave(
                launchChanged,
                foregroundLaunch != null && foregroundLaunch.isChecked(),
                ForegroundLaunchPolicy.canDrawOverlays(this))) {
            dialogs.builder()
                    .setTitle("开启后台自动跳转权限")
                    .setMessage(ForegroundLaunchPolicy.overlayPermissionPromptMessage(app.brand.appName))
                    .setPositiveButton("去开启",
                            (d, w) -> ForegroundLaunchPolicy.openOverlayPermissionSettings(this, this::toast))
                    .setNegativeButton("稍后", null)
                    .show();
        }
        if (saved && enabledVoice && Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, VOICE_NOTIFICATIONS_REQUEST);
        }
    }

    private void handleConfirmationIntent(Intent intent) {
        if (intent == null) return;
        if (SHOW_CONFIRMATION.equals(intent.getAction())) {
            intent.setAction(null);
            showOfficialConfirmation();
        } else if (resumed && SHOW_OPPO_CONFIRMATION.equals(intent.getAction())) {
            intent.setAction(null);
            showOppoConfirmation(intent.getData() == null ? null : intent.getData().getSchemeSpecificPart());
        } else if (SHOW_VOICE_CONFIRMATION.equals(intent.getAction())) {
            intent.setAction(null);
            if (intent.getData() != null) showVoiceConfirmation(intent.getData().getSchemeSpecificPart());
        } else if (SHOW_WEAR_SETUP.equals(intent.getAction())) {
            String guideToast = intent.getStringExtra(WearSetupGuide.EXTRA_IN_APP_TOAST);
            intent.setAction(null);
            WearSetupGuide.cancelNotification(this);
            if (ledger.pageOpen()) setLedgerOpen(false);
            setSettingsOpen(false);
            if (app.needsBrandSelection()) {
                if (brandCenter != null && !brandCenter.pageOpen()) brandCenter.show();
            } else {
                if (brandCenter != null && brandCenter.pageOpen()) brandCenter.close();
                if (homeLayoutMode == HomeLayoutMode.Mode.THREE_TAB) {
                    selectHomeTab(HomeLayoutMode.tabForDeepLink(HomeLayoutMode.DeepLinkTarget.COCKPIT_CONTROL), true);
                }
            }
            if (guideToast != null && !guideToast.isEmpty()) toast(guideToast);
        } else if (LauncherShortcuts.ACTION_SHORTCUT_LEDGER.equals(intent.getAction())) {
            intent.setAction(null);
            if (brandCenter != null && brandCenter.pageOpen() && !app.needsBrandSelection()) {
                brandCenter.close();
            }
            setSettingsOpen(false);
            setLedgerOpen(true);
        } else if (resumed && LauncherShortcuts.ACTION_SHORTCUT_REFRESH.equals(intent.getAction())) {
            intent.setAction(null);
            refreshCockpitReading();
        } else if (resumed && LauncherShortcuts.ACTION_SHORTCUT_CONTROL.equals(intent.getAction())) {
            String targetBrandId = intent.getStringExtra(LauncherShortcuts.EXTRA_BRAND_ID);
            String actionId = intent.getStringExtra(LauncherShortcuts.EXTRA_CAR_ACTION_ID);
            intent.setAction(null);
            triggerLauncherShortcutControl(targetBrandId, actionId);
        }
    }

    private void triggerLauncherShortcutControl(String targetBrandId, String actionId) {
        CarAction action = CarAction.fromId(actionId);
        if (action == null || app.needsBrandSelection() || app.widgets == null) return;
        if (targetBrandId != null && !targetBrandId.isEmpty() && !targetBrandId.equals(app.brand.id)) {
            toast("当前车辆品牌已切换，请重新长按图标选择操作");
            LauncherShortcuts.sync(this, app);
            return;
        }
        if (brandCenter != null && brandCenter.pageOpen()) brandCenter.close();
        if (ledger.pageOpen()) setLedgerOpen(false);
        setSettingsOpen(false);
        selectHomeTab(HomeLayoutMode.Tab.COCKPIT, false);

        Map<CarAction, BrandAdapter.Control> live = app.widgets.resolve();
        BrandAdapter.Control ctrl = live.get(action);
        boolean ready = ActionRouter.isControlUsableWithStatePolicy(
                ctrl, app.actions.confirmations.switchStateCheckEnabled());
        String fallbackLabel = ctrl != null && !ctrl.slotLabel().isEmpty()
                ? PhoneCockpitCard.expandPhoneControlSlotLabel(ctrl.slotLabel(), ctrl.target())
                : app.brand.defaultActionLabel(action);
        String blockedReason = ctrl == null ? "当前小组件未识别到「" + fallbackLabel + "」按钮" : ctrl.blockedReason();
        onCockpitTileClicked(new PhoneCockpitCard.TileModel(
                action,
                app.brand.canonicalControlAction(action),
                fallbackLabel,
                ready ? "待确认" : "不可用",
                ready,
                false,
                false,
                blockedReason));
    }

    private boolean controlScreenReady() {
        var keyguard = getSystemService(KeyguardManager.class);
        return resumed && !isFinishing() && !isDestroyed() && keyguard != null
                && !keyguard.isDeviceLocked() && !keyguard.isKeyguardLocked();
    }

    private void maybeShowFreeNotice() {
        boolean otherDialogShowing = (officialDialog != null && officialDialog.isShowing())
                || (appUpdater != null && appUpdater.isDialogShowing());
        boolean freeDialogShowing = freeNoticeDialog != null && freeNoticeDialog.isShowing();
        boolean covered = settingsOpen || ledger.pageOpen()
                || (brandCenter != null && brandCenter.pageOpen())
                || app.needsBrandSelection();
        if (freeDialogShowing || !AppNotices.shouldShowFreeNotice(
                AppNotices.hasSeenFreeNotice(noticePrefs),
                controlScreenReady(),
                otherDialogShowing,
                covered)) {
            return;
        }
        freeNoticeDialog = dialogs.builder()
                .setTitle(AppNotices.FREE_NOTICE_TITLE)
                .setView(LegalDocuments.buildMergedFreeNoticeView(this, dialogs))
                .setPositiveButton(AppNotices.FREE_NOTICE_CONFIRM,
                        (dialog, which) -> AppNotices.markFreeNoticeShown(noticePrefs))
                .setOnCancelListener(dialog -> AppNotices.markFreeNoticeShown(noticePrefs))
                .create();
        freeNoticeDialog.setOnDismissListener(dialog -> {
            freeNoticeDialog = null;
            maybeShowUrgentOfficialNoticePopup();
        });
        freeNoticeDialog.show();
    }

    private OfficialNoticeCenter.Audience buildCurrentNoticeAudience() {
        Set<String> boundBrands = new java.util.LinkedHashSet<>();
        if (!app.needsBrandSelection() && app.brand != null && app.brand.id != null) {
            boundBrands.add(app.brand.id.toLowerCase(java.util.Locale.ROOT));
        }
        if (app.vehicleProfiles() != null) {
            for (VehicleProfile profile : app.boundVehicles()) {
                if (profile != null && profile.brandId() != null && !profile.brandId().isEmpty()) {
                    boundBrands.add(profile.brandId().toLowerCase(java.util.Locale.ROOT));
                }
            }
        }
        Map<String, Long> officialVersions = new java.util.LinkedHashMap<>();
        android.content.pm.PackageManager pm = getPackageManager();
        for (BrandConfig cfg : BrandConfig.options()) {
            String bid = cfg.id.toLowerCase(java.util.Locale.ROOT);
            if (!boundBrands.contains(bid) || cfg.packageName == null || cfg.packageName.isEmpty()) continue;
            try {
                officialVersions.put(bid, pm.getPackageInfo(cfg.packageName, 0).getLongVersionCode());
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
            }
        }
        if (app.brand != null && app.brand.external() && app.brand.packageName != null) {
            String activeBid = app.brand.id.toLowerCase(java.util.Locale.ROOT);
            if (boundBrands.contains(activeBid) && !officialVersions.containsKey(activeBid)) {
                try {
                    officialVersions.put(activeBid, pm.getPackageInfo(app.brand.packageName, 0).getLongVersionCode());
                } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
                }
            }
        }
        Set<String> wearPlatforms = new java.util.LinkedHashSet<>();
        if (app.hasService() || app.wearServiceEnabled()) {
            wearPlatforms.add("wear_os");
            wearPlatforms.add("vela");
            wearPlatforms.add("vivo");
            wearPlatforms.add("zepp");
            wearPlatforms.add("huawei_lite");
            wearPlatforms.add("huawei_stage");
        }
        return new OfficialNoticeCenter.Audience(
                BuildConfig.VERSION_CODE, boundBrands, officialVersions, wearPlatforms);
    }

    private List<OfficialNoticeCenter.Notice> activeMatchingOfficialNotices() {
        OfficialNoticeCenter.Manifest manifest = OfficialNoticeCenter.loadCachedManifest(noticePrefs);
        if (manifest.notices().isEmpty()) return java.util.Collections.emptyList();
        return OfficialNoticeCenter.selectMatchingNotices(
                manifest, buildCurrentNoticeAudience(), System.currentTimeMillis());
    }

    private List<OfficialNoticeCenter.Notice> bellVisibleOfficialNotices() {
        List<OfficialNoticeCenter.Notice> all = activeMatchingOfficialNotices();
        if (all.isEmpty()) return java.util.Collections.emptyList();
        List<OfficialNoticeCenter.Notice> out = new ArrayList<>();
        for (OfficialNoticeCenter.Notice n : all) {
            if (n.level() != OfficialNoticeCenter.Level.P2 || n.badge()) {
                out.add(n);
            }
        }
        return out;
    }

    private String currentOfficialNoticesSubtitle() {
        List<OfficialNoticeCenter.Notice> active = activeMatchingOfficialNotices();
        int unread = OfficialNoticeCenter.countUnreadBadgeNotices(
                noticePrefs, active, System.currentTimeMillis());
        return OfficialNoticeCenter.formatSettingsRowSubtitle(noticePrefs, active.size(), unread);
    }

    private void refreshUrgentOfficialNoticeBanner() {
        if (urgentOfficialNoticeBanner == null) return;
        OfficialNoticeCenter.Notice urgent = OfficialNoticeCenter.selectActiveCockpitBannerNotice(
                noticePrefs, activeMatchingOfficialNotices());
        if (urgent == null) {
            urgentOfficialNoticeBanner.setVisibility(View.GONE);
            return;
        }
        urgentOfficialNoticeBanner.setText("紧急公告 · " + urgent.title() + "：" + urgent.summary());
        urgentOfficialNoticeBanner.setOnClickListener(v -> showSingleOfficialNoticeDialog(urgent, true));
        urgentOfficialNoticeBanner.setVisibility(View.VISIBLE);
    }

    private void maybeShowUrgentOfficialNoticePopup() {
        boolean otherDialogShowing = (officialDialog != null && officialDialog.isShowing())
                || (freeNoticeDialog != null && freeNoticeDialog.isShowing())
                || (urgentNoticePopupDialog != null && urgentNoticePopupDialog.isShowing())
                || (appUpdater != null && appUpdater.isDialogShowing());
        boolean covered = settingsOpen || ledger.pageOpen()
                || (brandCenter != null && brandCenter.pageOpen())
                || app.needsBrandSelection();
        boolean actionInFlight = externalControlBusy
                || (app.actions != null && (app.actions.hasPendingWidgetObservation()
                        || app.actions.phoneConfirmationCard() != null
                        || (app.actions.confirmations != null
                                && app.actions.confirmations.pendingMiHome() != null)));
        long nowMs = System.currentTimeMillis();
        OfficialNoticeCenter.Notice urgent = OfficialNoticeCenter.selectUrgentPopupNotice(
                noticePrefs,
                activeMatchingOfficialNotices(),
                nowMs,
                AppNotices.hasSeenFreeNotice(noticePrefs),
                controlScreenReady(),
                otherDialogShowing,
                covered,
                actionInFlight);
        if (urgent == null) return;

        AlertDialog.Builder builder = dialogs.builder()
                .setTitle("紧急公告 · " + urgent.title())
                .setMessage(urgent.body())
                .setPositiveButton("我知道了", (d, w) -> {
                    OfficialNoticeCenter.markUrgentPopupAcknowledged(noticePrefs, urgent, System.currentTimeMillis());
                    syncReminderUiAfterIgnoreChange();
                })
                .setOnCancelListener(d -> {
                    OfficialNoticeCenter.markUrgentPopupAcknowledged(noticePrefs, urgent, System.currentTimeMillis());
                    syncReminderUiAfterIgnoreChange();
                });
        if (!urgent.actionUrl().isEmpty()) {
            String btnLabel = urgent.actionLabel().isEmpty() ? "查看详情" : urgent.actionLabel();
            builder.setNeutralButton(btnLabel, (d, w) -> {
                OfficialNoticeCenter.markUrgentPopupAcknowledged(noticePrefs, urgent, System.currentTimeMillis());
                syncReminderUiAfterIgnoreChange();
                executeOfficialNoticeAction(urgent.actionUrl());
            });
        }
        urgentNoticePopupDialog = builder.create();
        urgentNoticePopupDialog.setOnDismissListener(d -> urgentNoticePopupDialog = null);
        urgentNoticePopupDialog.show();
    }

    private void showSingleOfficialNoticeDialog(
            OfficialNoticeCenter.Notice notice,
            boolean fromCockpitBanner) {
        OfficialNoticeCenter.markNoticeRead(noticePrefs, notice);
        syncReminderUiAfterIgnoreChange();
        AlertDialog.Builder builder = dialogs.builder()
                .setTitle(notice.level().badgeLabel + " · " + notice.title())
                .setMessage(notice.body()
                        + "\n\n有效期至：" + OfficialNoticeCenter.formatBeijingTime(notice.expiresAtMs()) + " (UTC+8)")
                .setNegativeButton("关闭", null);
        if (fromCockpitBanner) {
            builder.setNeutralButton("不再置顶提示", (d, w) -> {
                OfficialNoticeCenter.dismissCockpitBanner(noticePrefs, notice);
                syncReminderUiAfterIgnoreChange();
            });
        }
        if (!notice.actionUrl().isEmpty()) {
            String btnLabel = notice.actionLabel().isEmpty() ? "前往处理" : notice.actionLabel();
            builder.setPositiveButton(btnLabel, (d, w) -> executeOfficialNoticeAction(notice.actionUrl()));
        }
        builder.show();
    }

    private void appendOfficialNoticeCardsToSheet(
            LinearLayout box,
            List<OfficialNoticeCenter.Notice> notices,
            AlertDialog[] holder,
            Runnable rerender) {
        long firstSeenMs = OfficialNoticeCenter.ensureFirstInstallBaseline(
                noticePrefs, System.currentTimeMillis());
        LinearLayout headerRow = ui.row();
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView sectionTitle = ui.text("官方公告（" + notices.size() + "）", 13, INK, true);
        headerRow.addView(sectionTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        int unreadCount = OfficialNoticeCenter.countUnreadBadgeNotices(
                noticePrefs, notices, System.currentTimeMillis());
        if (unreadCount > 0) {
            TextView readAllPill = ui.actionCapsule("全部已读", () -> {
                OfficialNoticeCenter.markAllNoticesRead(noticePrefs, notices);
                syncReminderUiAfterIgnoreChange();
                if (rerender != null) rerender.run();
            });
            headerRow.addView(readAllPill, new LinearLayout.LayoutParams(-2, -2));
        }
        ui.add(box, headerRow, 0);

        for (int i = 0; i < notices.size(); i++) {
            OfficialNoticeCenter.Notice notice = notices.get(i);
            boolean unread = OfficialNoticeCenter.isNoticeUnread(noticePrefs, notice, firstSeenMs);
            LinearLayout card = ui.column();
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            ui.bindSurface(card, PhoneUiKit.CONTROL, 16);

            String titlePrefix = "[" + notice.level().badgeLabel + "] ";
            ui.add(card, ui.text(titlePrefix + notice.title(), 15, INK, true), 0);
            ui.add(card, ui.text(notice.summary(), 12, MUTED, false), 3);

            LinearLayout actions = ui.row();
            actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            if (unread) {
                Button markBtn = ui.button("已读", () -> {
                    OfficialNoticeCenter.markNoticeRead(noticePrefs, notice);
                    syncReminderUiAfterIgnoreChange();
                    if (rerender != null) rerender.run();
                }, true);
                markBtn.setSingleLine(true);
                markBtn.setTextSize(12f);
                markBtn.setMinHeight(dp(34));
                markBtn.setMinimumHeight(dp(34));
                markBtn.setPadding(dp(11), dp(4), dp(11), dp(4));
                actions.addView(markBtn, new LinearLayout.LayoutParams(-2, -2));
            }
            Button detailBtn = button("查看详情", () -> {
                if (holder != null && holder[0] != null) holder[0].dismiss();
                showSingleOfficialNoticeDialog(notice, false);
            });
            detailBtn.setActivated(true);
            detailBtn.setSingleLine(true);
            detailBtn.setTextSize(12f);
            detailBtn.setMinHeight(dp(34));
            detailBtn.setMinimumHeight(dp(34));
            detailBtn.setPadding(dp(12), dp(4), dp(12), dp(4));
            LinearLayout.LayoutParams detailLp = new LinearLayout.LayoutParams(-2, -2);
            detailLp.setMarginStart(dp(8));
            actions.addView(detailBtn, detailLp);

            ui.add(card, actions, 8);
            ui.add(box, card, i == 0 ? 8 : 7);
        }
    }

    private void showOfficialNoticesSheet() {
        ScrollView sheetScroll = new ScrollView(dialogs.context());
        sheetScroll.setVerticalScrollBarEnabled(false);
        LinearLayout box = ui.column();
        box.setPadding(dp(20), dp(8), dp(20), dp(14));
        sheetScroll.addView(box, new ScrollView.LayoutParams(-1, -2));

        final AlertDialog[] holder = new AlertDialog[1];
        final boolean[] syncing = new boolean[]{OfficialNoticeCenter.isSyncInFlight()};
        final Runnable[] render = new Runnable[1];
        render[0] = () -> {
            box.removeAllViews();
            List<OfficialNoticeCenter.Notice> notices = activeMatchingOfficialNotices();
            OfficialNoticeCenter.PanelViewModel vm =
                    OfficialNoticeCenter.buildPanelViewModel(noticePrefs, notices, syncing[0]);
            if (vm.kind() == OfficialNoticeCenter.PanelStateKind.HAS_NOTICES) {
                appendOfficialNoticeCardsToSheet(box, notices, holder, render[0]);
                ui.add(box, ui.text(vm.syncMetaLine(), 11, MUTED, false), 10);
            } else {
                LinearLayout statusCard = ui.column();
                statusCard.setPadding(dp(14), dp(12), dp(14), dp(12));
                ui.bindSurface(statusCard, PhoneUiKit.CONTROL, 16);
                ui.add(statusCard, ui.text(vm.headline(), 15, INK, true), 0);
                ui.add(statusCard, ui.text(vm.body(), 13, MUTED, false), 4);
                ui.add(statusCard, ui.text(vm.syncMetaLine(), 11, MUTED, false), 8);
                ui.add(box, statusCard, 4);
            }
            if (holder[0] != null && holder[0].isShowing()) {
                Button btn = holder[0].getButton(AlertDialog.BUTTON_NEUTRAL);
                if (btn != null) {
                    btn.setText(syncing[0] ? "刷新中…" : "刷新");
                    btn.setEnabled(!syncing[0]);
                }
            }
        };
        render[0].run();

        AlertDialog.Builder builder = dialogs.builder()
                .setTitle("消息与官方公告")
                .setView(sheetScroll)
                .setNeutralButton("刷新", null)
                .setPositiveButton("官网归档页", (d, w) -> executeOfficialNoticeAction("https://otrong.com/notices"))
                .setNegativeButton("关闭", null);
        holder[0] = builder.show();

        Button refreshBtn = holder[0].getButton(AlertDialog.BUTTON_NEUTRAL);
        if (refreshBtn != null) {
            refreshBtn.setText(syncing[0] ? "刷新中…" : "刷新");
            refreshBtn.setEnabled(!syncing[0]);
            refreshBtn.setOnClickListener(v ->
                    triggerOfficialNoticesSheetRefresh(holder, syncing, render[0], true));
        }

        List<OfficialNoticeCenter.Notice> initialNotices = activeMatchingOfficialNotices();
        if (OfficialNoticeCenter.shouldAutoRefreshOnPanelOpen(
                noticePrefs, initialNotices, System.currentTimeMillis())) {
            triggerOfficialNoticesSheetRefresh(holder, syncing, render[0], false);
        }
    }

    private void triggerOfficialNoticesSheetRefresh(
            AlertDialog[] holder,
            boolean[] syncing,
            Runnable render,
            boolean manualTap) {
        if (isFinishing() || isDestroyed()) return;
        syncing[0] = true;
        if (render != null) render.run();
        OfficialNoticeCenter.fetchInForeground(noticePrefs, true, result -> {
            if (isFinishing() || isDestroyed()) return;
            syncing[0] = OfficialNoticeCenter.isSyncInFlight();
            syncReminderUiAfterIgnoreChange();
            if (holder != null && holder[0] != null && holder[0].isShowing() && render != null) {
                render.run();
            }
            if (manualTap) {
                if (result.succeeded()) {
                    toast("已同步最新官方公告状态");
                } else {
                    String err = result.errorMessage();
                    toast(err == null || err.isEmpty()
                            ? "官方公告同步失败，请稍后重试"
                            : "公告同步失败：" + err);
                }
            }
        });
    }

    private void executeOfficialNoticeAction(String actionUrl) {
        if (actionUrl == null || actionUrl.isEmpty() || !OfficialNoticeCenter.isAllowedActionUrl(actionUrl)) {
            toast("链接未通过安全白名单校验");
            return;
        }
        switch (actionUrl) {
            case "pocket://brand-center" -> {
                setSettingsOpen(false);
                chooseBrand();
                return;
            }
            case "pocket://settings" -> {
                setSettingsOpen(true);
                return;
            }
            case "pocket://updates" -> {
                if (appUpdater != null) appUpdater.checkManually();
                return;
            }
            case "pocket://keepalive" -> {
                showKeepAliveHealthSheet(true);
                return;
            }
            case "pocket://notices" -> {
                showOfficialNoticesSheet();
                return;
            }
            case "pocket://feedback" -> {
                FeedbackDialog.show(this, app, dialogs, "", FeedbackUploader.Category.CONTROL, "", false);
                return;
            }
            default -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(actionUrl)));
                } catch (android.content.ActivityNotFoundException missing) {
                    toast("未找到可用的浏览器，请手动访问 " + actionUrl);
                }
            }
        }
    }

    private void showOppoConfirmation(String id) {
        voiceSection.showOppoConfirmation(id);
    }

    private void showVoiceConfirmation(String id) {
        voiceSection.showVoiceConfirmation(id);
    }

    private void showOfficialConfirmation() {
        if (officialDialog != null && officialDialog.isShowing()) return;
        GalaxyWidgets.Card card = app.actions.phoneConfirmationCard();
        WidgetTree.OfficialConfirmation prompt = card == null ? null : app.widgets.officialConfirmation(card);
        if (prompt == null) {
            toast("请打开" + app.brand.appName + "查看当前操作");
            return;
        }
        long revision = app.widgets.revision(card);
        officialDialog = dialogs.builder()
                .setTitle(prompt.title())
                .setMessage("由银河官方小组件请求确认。".replace("银河", app.brand.name))
                .setNeutralButton("返回", null)
                .setNegativeButton("取消", (dialog, which) -> app.actions.respondOnPhone(card, prompt, revision, false))
                .setPositiveButton("确认", (dialog, which) -> app.actions.respondOnPhone(card, prompt, revision, true))
                .show();
    }

    LinearLayout buildKeyPanelViews(GalaxyProximity proximity, Supplier<KeyCardContent> source) {
        return bluetoothKeySection.buildKeyPanelViews(proximity, source);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == XiaomiRearStagePageView.REAR_WEATHER_LOCATION_PERMISSION_REQUEST) {
            if (app.xiaomiRearCard() != null) {
                app.xiaomiRearCard().triggerWeatherRefreshNow();
            }
            updateScreen();
            return;
        }
        routePermissionResult(
                request,
                () -> bluetoothKeySection.onLocationPermissionResult(),
                () -> bluetoothKeySection.onProximityPermissionResult(permissions, grants),
                () -> wearableSection.onBlueOsPermissionResult(),
                () -> wearableSection.onBluetoothPermissionResult());
    }

    static boolean routePermissionResult(
            int request,
            Runnable onLocation,
            Runnable onGalaxyProximity,
            Runnable onBlueOsBluetooth,
            Runnable onWearBluetooth) {
        if (request == GalaxyUnlockProfileDialogs.LOCATION_REQUEST) {
            onLocation.run();
            return true;
        }
        if (request == GALAXY_PROXIMITY_REQUEST) {
            onGalaxyProximity.run();
            return true;
        }
        if (request == BLUEOS_BLUETOOTH_REQUEST) {
            onBlueOsBluetooth.run();
            return true;
        }
        if (request == BLUETOOTH_REQUEST) {
            onWearBluetooth.run();
            return true;
        }
        return false;
    }

    private void requestControlAuthorization() {
        if (app.brand.readOnly() || app.isArmed()) return;
        ControlAuthorizationPrompt.Target liveTarget = app.authorizationTarget();
        if (liveTarget.card() == null) {
            toast("请先绑定" + app.brand.name + "官方车控小组件");
            return;
        }
        if (ControlPolicy.needsDisplayedAuthorizationSync(displayedAuthorization, liveTarget)) {
            updateScreen();
            liveTarget = app.authorizationTarget();
        }
        if (displayedAuthorization != null && displayedAuthorization.equals(liveTarget)) {
            showAuthorizationPrompt(ControlAuthorizationPrompt.enableOnly(displayedAuthorization));
        }
    }

    private void showAuthorizationPrompt(ControlAuthorizationPrompt prompt) {
        if (authorizationDialog != null && !authorizationDialog.isShowing()) {
            authorizationDialog = null;
        }
        if (!resumed || isFinishing() || isDestroyed() || authorizationDialog != null
                || !prompt.applicableTo(app.authorizationTarget())) return;
        AlertDialog.Builder builder = dialogs.builder().setNegativeButton("取消", null);
        if (prompt.action() == ControlAuthorizationPrompt.Action.DISABLE) {
            builder
                    .setTitle(ControlPolicy.manualDisarmConfirmTitle())
                    .setMessage(ControlPolicy.manualDisarmConfirmMessage(app.brand.name))
                    .setPositiveButton("关闭车控", (dialog, which) -> confirmAuthorization(dialog, prompt));
        } else {
            boolean duplicateLocksDropped = app.widgets != null
                    && prompt.target() != null
                    && app.widgets.hasDroppedDuplicateLockIcons(prompt.target().card());
            String intro = ControlPolicy.enableControlDialogIntro(app.brand, duplicateLocksDropped);
            String disclaimerBrand = app.brand.external() ? app.brand.name : "吉利汽车";
            builder
                    .setTitle("允许车控")
                    .setMessage(intro
                            + "\n\n安全与免责提示：本工具为独立开源项目，与" + disclaimerBrand + "及小米无官方关联。远程控车存在通信与刷新延迟，车辆实际状态以" + app.brand.appName + " App 为准；"
                            + "请谨慎设置米家触发口令；如搭配穿戴设备使用，请开启锁屏密码，离车或非本人佩戴时及时关闭车控授权。")
                    .setPositiveButton("已知晓并允许", (dialog, which) -> confirmAuthorization(dialog, prompt));
        }
        AlertDialog shown = builder.show();
        authorizationDialog = shown;
        shown.setOnDismissListener(dialog -> {
            if (dialog == authorizationDialog) authorizationDialog = null;
        });
        Button positiveButton = shown.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positiveButton != null) {
            positiveButton.setOnClickListener(v -> {
                confirmAuthorization(shown, prompt);
                if (shown.isShowing()) {
                    shown.dismiss();
                }
            });
        }
    }

    private void confirmAuthorization(android.content.DialogInterface dialog, ControlAuthorizationPrompt prompt) {
        if (dialog != authorizationDialog || authorizationDialog == null || !authorizationDialog.isShowing()) return;
        if (!resumed || isFinishing() || isDestroyed()) return;
        if (!prompt.applicableTo(app.authorizationTarget())) {
            updateScreen();
            if (prompt.action() == ControlAuthorizationPrompt.Action.ENABLE && !app.isArmed()) {
                toast(ControlPolicy.STALE_AUTHORIZATION_RETRY_TOAST);
            }
            return;
        }
        if (prompt.action() == ControlAuthorizationPrompt.Action.DISABLE) {
            app.disarm(ControlPolicy.MANUAL_DISARM_REASON);
        } else {
            app.arm();
            if (!app.isArmed()) {
                toast(ControlPolicy.resolveArmBlockedToast(
                        app.brand == null ? "" : app.brand.name, app.lastResult()));
            }
        }
    }

    private void bindWidget() {
        try {
            app.disarm("绑定小组件");
            pendingBind = app.widgets.allocate(this);
            GalaxyWidgets.Card bound = pendingBind == NO_WIDGET && app.widgets != null
                    ? app.widgets.primary() : null;
            if (bound != null && WidgetConfigurationPolicy.shouldAutoConfigureOnBind(
                    true, app.widgets.hasSystemConfigure(bound))) {
                launchWidgetConfiguration();
            }
            updateScreen();
        } catch (RuntimeException unavailable) {
            VendorKeepAlive.RomFamily rom = VendorKeepAlive.currentRomFamily();
            if (rom == VendorKeepAlive.RomFamily.HUAWEI_EMUI) {
                dialogs.builder()
                        .setTitle("未能打开小组件授权页面")
                        .setMessage(VendorKeepAlive.widgetBindUnavailableGuideMessage(app.brand.appName, rom))
                        .setPositiveButton("打开应用信息",
                                (dialog, which) -> VendorKeepAlive.openApplicationDetails(this, this::toast))
                        .setNegativeButton("知道了", null)
                        .show();
            } else {
                toast("当前系统未能打开小组件授权页面");
            }
        }
    }

    private void openSetupPermissionOrHarmonyGuide() {
        if (pendingDisabledOfficialPackage && app.brand != null && !app.brand.packageName.isEmpty()) {
            VendorKeepAlive.openPackageApplicationDetails(
                    this, app.brand.packageName, app.brand.appName, this::toast);
            return;
        }
        VendorKeepAlive.RomFamily rom = VendorKeepAlive.currentRomFamily();
        if (rom == VendorKeepAlive.RomFamily.HUAWEI_EMUI) {
            dialogs.builder()
                    .setTitle("鸿蒙权限与小组件兼容说明")
                    .setMessage(WidgetConfigurationPolicy.harmonyMissingWidgetGuideMessage(app.brand.appName))
                    .setPositiveButton("打开应用信息",
                            (dialog, which) -> VendorKeepAlive.openApplicationDetails(this, this::toast))
                    .setNegativeButton("关闭", null)
                    .show();
            return;
        }
        VendorKeepAlive.openApplicationDetails(this, this::toast);
    }

    private void openWidgetConfiguration() {
        if (app.widgets == null) return;
        GalaxyWidgets.Card card = app.widgets.primary();
        if (card == null) {
            bindWidget();
            return;
        }
        if (app.isArmed()) {
            dialogs.builder()
                    .setTitle("配置" + app.brand.name + "小组件")
                    .setMessage("系统桌面上的小组件与口袋车控内绑定的小组件相互独立。重新配置此处卡片的车辆或按钮会先关闭当前车控授权，配置完成后请核对并重新开启。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("继续配置", (dialog, which) -> {
                        app.disarm("重新配置小组件");
                        launchWidgetConfiguration();
                    })
                    .show();
            return;
        }
        launchWidgetConfiguration();
    }

    private void launchWidgetConfiguration() {
        if (app.widgets == null) return;
        GalaxyWidgets.Card card = app.widgets.primary();
        if (card == null) return;
        app.disarm("打开小组件配置页");
        if (!app.widgets.configure(this, card)) {
            toast("未能打开" + app.brand.appName + "小组件配置页");
        }
        updateScreen();
    }

    private void confirmRebindWidget() {
        if (app.widgets == null) return;
        GalaxyWidgets.Card card = app.widgets.primary();
        if (card == null) {
            bindWidget();
            return;
        }
        dialogs.builder()
                .setTitle("重新绑定" + app.brand.name + "小组件")
                .setMessage((app.isArmed() ? "将关闭当前车控授权，" : "")
                        + "移除当前小组件卡片并重新添加" + app.brand.name + "官方小组件。")
                .setNegativeButton("取消", null)
                .setPositiveButton("重新绑定", (dialog, which) -> {
                    app.disarm("重新绑定小组件");
                    app.widgets.remove(card.id);
                    bindWidget();
                })
                .show();
    }

    void openProbeSandbox() {
        if (probeSandbox != null) probeSandbox.openProbeSandbox();
    }

    void openNewBrandAdaptationFlow() {
        if (probeSandbox != null) {
            probeSandbox.openFeedback(FeedbackUploader.Category.BRAND_ADAPT, "");
        }
    }

    void bindActiveBrandWidgetFromSettings() {
        setSettingsOpen(false);
        bindWidget();
    }

    @Override protected void onActivityResult(int request, int resultCode, Intent data) {
        super.onActivityResult(request, resultCode, data);
        routeActivityResult(
                request,
                () -> probeSandbox != null && probeSandbox.onActivityResult(request, resultCode, data),
                () -> wearableSection != null && wearableSection.onActivityResult(request, resultCode, data),
                () -> configBackup != null && configBackup.onActivityResult(request, resultCode, data),
                () -> ledger != null && ledger.onActivityResult(request, resultCode, data),
                () -> {
                    if (brandCenter != null) brandCenter.handleLocalImportResult(resultCode, data);
                    else if (app.needsBrandSelection()) chooseBrand();
                },
                () -> pendingBind != NO_WIDGET,
                () -> {
                    int id = pendingBind;
                    pendingBind = NO_WIDGET;
                    if (resultCode == RESULT_OK) {
                        if (!app.widgets.finishBind(id)) {
                            toast("小组件绑定未完成");
                        } else if (WidgetConfigurationPolicy.shouldAutoConfigureOnBind(
                                true, app.widgets.hasSystemConfigure(id))) {
                            launchWidgetConfiguration();
                        }
                    } else {
                        app.widgets.cancelBind(id);
                    }
                    updateScreen();
                },
                () -> {
                    if (app.widgets != null) app.widgets.onConfigureActivityResult(resultCode);
                    updateScreen();
                },
                () -> runtimeLogs.handleExportResult(resultCode, data));
    }

    static boolean routeActivityResult(
            int request,
            BooleanSupplier tryProbeSandbox,
            BooleanSupplier tryWearableSection,
            BooleanSupplier tryConfigBackup,
            BooleanSupplier tryLedger,
            Runnable onImportBrandPack,
            BooleanSupplier hasPendingWidgetBind,
            Runnable onWidgetBind,
            Runnable onWidgetConfigure,
            Runnable onExportDiagnostics) {
        if (tryProbeSandbox.getAsBoolean()) return true;
        if (tryWearableSection.getAsBoolean()) return true;
        if (tryConfigBackup.getAsBoolean()) return true;
        if (tryLedger.getAsBoolean()) return true;
        if (request == IMPORT_BRAND_PACK_REQUEST) {
            onImportBrandPack.run();
            return true;
        }
        if (request == GalaxyWidgets.BIND_REQUEST && hasPendingWidgetBind.getAsBoolean()) {
            onWidgetBind.run();
            return true;
        }
        if (request == GalaxyWidgets.CONFIGURE_REQUEST) {
            onWidgetConfigure.run();
            return true;
        }
        if (request == EXPORT_DIAGNOSTICS_REQUEST) {
            onExportDiagnostics.run();
            return true;
        }
        return false;
    }

    private LinearLayout buildCockpitSwitcherBar() {
        LinearLayout bar = row();

        cockpitAutoRevealTag = text("", 11, 0xffffbd69, true);
        cockpitAutoRevealTag.setSingleLine(true);
        cockpitAutoRevealTag.setPadding(dp(8), dp(3), dp(8), dp(3));
        themeStyles.bind(cockpitAutoRevealTag, (view, palette) -> styleCockpitCalibrationTag((TextView) view, palette));
        cockpitAutoRevealTag.setVisibility(View.GONE);
        bar.addView(cockpitAutoRevealTag, new LinearLayout.LayoutParams(-2, -2));

        View spacer = new View(this);
        bar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        cockpitConfigureBtn = buildCockpitModePill("配置原卡槽位", this::onCockpitCalibrationButtonClicked);
        cockpitConfigureBtn.setVisibility(View.GONE);
        bar.addView(cockpitConfigureBtn, new LinearLayout.LayoutParams(-2, dp(32)));
        return bar;
    }

    private void styleCockpitCalibrationTag(TextView view, ThemeStyles.Palette palette) {
        boolean day = palette == ThemeStyles.DAY;
        if (cockpitCalibrationAlertTone) {
            view.setBackground(rounded(day ? 0xffffe3bd : 0xff492810, 9));
            view.setTextColor(day ? 0xff8d4b13 : 0xffffbd69);
        } else {
            view.setBackground(rounded(day ? 0x160f2538 : 0x24ffffff, 9));
            view.setTextColor(PhoneUiKit.foreground(PhoneUiKit.MUTED, palette));
        }
    }

    private void onCockpitCalibrationButtonClicked() {
        if (hasMarkableLynkSlot() && (cockpitStage != null && cockpitStage.isShowingCockpit()
                || app.widgets == null || app.widgets.primary() == null
                || !app.widgets.canConfigure(app.widgets.primary()))) {
            showLynkManualMarkDialog();
            return;
        }
        openWidgetConfiguration();
    }

    private Button buildCockpitModePill(String title, Runnable clicked) {
        Button pill = button(title, clicked);
        pill.setTextSize(12f);
        pill.setMinHeight(dp(32));
        pill.setMinimumHeight(dp(32));
        pill.setPadding(dp(11), dp(3), dp(11), dp(3));
        return pill;
    }

    private void updateCockpitSwitcherBar(PhoneCockpitCard.TopCalibrationBarState state) {
        if (cockpitSwitcherBar == null) return;
        PhoneCockpitCard.TopCalibrationBarState active =
                state == null ? PhoneCockpitCard.TopCalibrationBarState.HIDDEN : state;
        if (!active.visible()) {
            cockpitSwitcherBar.setVisibility(View.GONE);
            return;
        }
        cockpitSwitcherBar.setVisibility(View.VISIBLE);
        if (cockpitAutoRevealTag != null) {
            if (active.showTag() && !active.tagText().isEmpty()) {
                cockpitCalibrationAlertTone = !"官方原厂卡片".equals(active.tagText());
                cockpitAutoRevealTag.setText(active.tagText());
                styleCockpitCalibrationTag(cockpitAutoRevealTag, activeHeaderPalette);
                cockpitAutoRevealTag.setVisibility(View.VISIBLE);
            } else {
                cockpitAutoRevealTag.setVisibility(View.GONE);
            }
        }
        if (cockpitConfigureBtn != null) {
            cockpitConfigureBtn.setVisibility(active.showConfigButton() ? View.VISIBLE : View.GONE);
            if (!active.configButtonLabel().isEmpty()) {
                cockpitConfigureBtn.setText(active.configButtonLabel());
            }
            boolean idleForConfig = !externalControlBusy && app.actions.controlPause() == ActionRouter.ControlPause.NONE;
            cockpitConfigureBtn.setEnabled(idleForConfig);
        }
    }

    private void selectCockpitStagePage(PhoneCockpitCard.StagePage page) {
        if (page == PhoneCockpitCard.StagePage.XIAOMI_REAR_CARD) {
            viewingXiaomiRearCardPage = true;
            viewingOfficialCardPage = false;
            updateScreen();
            return;
        }
        viewingXiaomiRearCardPage = false;
        selectCockpitMode(page == PhoneCockpitCard.StagePage.NATIVE_COCKPIT);
    }

    private void selectCockpitMode(boolean wantCockpit) {
        // Keep horizontal page peeking ephemeral in-session so swiping right to inspect the official
        // widget never turns off the persistent Settings native-cockpit master switch.
        if (wantCockpit) {
            viewingOfficialCardPage = false;
            if (!PhoneCockpitCard.isNativeCockpitPreferred(homeDisplay)) {
                PhoneCockpitCard.setNativeCockpitPreferred(homeDisplay, true);
                if (settingsController != null) settingsController.updateSettingsSummary();
            }
            if (app.widgets != null) {
                GalaxyWidgets.Card card = app.widgets.primary();
                if (card != null && PhoneCockpitCard.shouldAutoRevealOfficialWidget(
                        true,
                        app.widgets.needsConfiguration(card),
                        app.widgets.showsSetup(card),
                        app.widgets.showsUnavailable(card),
                        app.actions.phoneConfirmationCard() != null)) {
                    toast(WidgetConfigurationPolicy.cockpitAutoRevealToast(
                            app.widgets.showsUnavailable(card), app.brand.appName));
                }
            }
        } else {
            viewingOfficialCardPage = true;
        }
        updateScreen();
    }

    private void onFleetCapsuleTapped(PhoneCockpitCard.FleetCapsuleModel capsule) {
        if (capsule == null) return;
        if (capsule.active()) {
            showFleetVehicleManageDialog(capsule);
            return;
        }
        switchToFleetVehicle(capsule.vehicleId());
    }

    private void switchToFleetVehicle(String targetVehicleId) {
        if (targetVehicleId == null || targetVehicleId.isBlank()) return;
        if (externalControlBusy || app.actions.controlPause() != ActionRouter.ControlPause.NONE) {
            toast("正在执行车控或等待确认，请稍候切换座驾");
            return;
        }
        if (pendingBind != NO_WIDGET && app.widgets != null) {
            app.widgets.cancelBind(pendingBind);
            pendingBind = NO_WIDGET;
        }
        String previousBrandId = app.brand.id;
        viewingOfficialCardPage = false;
        viewingXiaomiRearCardPage = false;
        app.switchToVehicle(targetVehicleId);
        if (!previousBrandId.equals(app.brand.id)) {
            pendingPostRecreateSwitchPrompt = true;
            recreate();
        } else {
            shownWidget = null;
            updateScreen();
            if (settingsOpen) settingsController.updateSettingsSummary();
            if (vehicleGarage != null) {
                vehicleGarage.maybePromptAntiCrossoverOnSwitch();
            }
        }
    }

    private void showFleetVehicleManageDialog(PhoneCockpitCard.FleetCapsuleModel capsule) {
        if (capsule == null) return;
        List<String> labels = new ArrayList<>();
        List<Runnable> handlers = new ArrayList<>();
        if (!capsule.active()) {
            labels.add("设为当前车（切换至「" + capsule.displayName() + "」）");
            handlers.add(() -> switchToFleetVehicle(capsule.vehicleId()));
        }
        labels.add("编辑车辆档案（名称 / 主车 / 车图 / 组件）");
        handlers.add(() -> {
            if (vehicleGarage != null) vehicleGarage.showEditVehicleDialog(capsule.vehicleId());
            else promptRenameFleetVehicle(capsule);
        });
        if (capsule.primaryLocked()) {
            labels.add("解除主车锁定");
            handlers.add(() -> {
                app.setPrimaryLocked(capsule.vehicleId(), false);
                toast("已解除「" + capsule.displayName() + "」的主车锁定");
                updateScreen();
            });
        } else {
            labels.add("锁定为默认主车（抑制自动切车覆盖）");
            handlers.add(() -> {
                app.setPrimaryLocked(capsule.vehicleId(), true);
                toast("已锁定「" + capsule.displayName() + "」为默认主车");
                updateScreen();
            });
            if (!capsule.primaryDefault()) {
                labels.add("设为默认主车 ★");
                handlers.add(() -> {
                    app.setPrimaryDefaultVehicle(capsule.vehicleId());
                    toast("已将「" + capsule.displayName() + "」设为默认主车");
                    updateScreen();
                });
            }
        }
        List<VehicleProfile> allVehicles = app.boundVehicles();
        if (!allVehicles.isEmpty() && !allVehicles.get(0).vehicleId().equals(capsule.vehicleId())) {
            labels.add("前移胶囊排序");
            handlers.add(() -> {
                if (app.moveVehicleEarlier(capsule.vehicleId())) {
                    updateScreen();
                }
            });
        }
        BrandConfig capsuleBrand = app.findBrandConfigById(capsule.brandId());
        labels.add("同品牌再添一辆（" + capsuleBrand.name + "）");
        handlers.add(() -> confirmAddAdditionalSameBrandVehicle(capsuleBrand));
        labels.add("添加其他品牌车辆（汽车 / 两轮）");
        handlers.add(() -> {
            pendingAddNewVehicleFromGarage = true;
            chooseBrand();
        });
        labels.add("打开我的车库");
        handlers.add(() -> {
            if (vehicleGarage != null) vehicleGarage.showGarageManagerDialog();
        });
        if (allVehicles.size() >= 2) {
            labels.add("删除该车档案");
            handlers.add(() -> dialogs.builder()
                    .setTitle("删除「" + capsule.displayName() + "」档案？")
                    .setMessage("将从多车车库移除该车档案及专属小组件绑定，车库内其余车辆的品牌包与车控授权不受影响。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确认删除", (d, w) -> {
                        String beforeBrand = app.brand.id;
                        if (app.removeVehicleFromGarage(capsule.vehicleId())) {
                            toast("已删除「" + capsule.displayName() + "」");
                            if (!beforeBrand.equals(app.brand.id)) recreate();
                            else {
                                shownWidget = null;
                                updateScreen();
                            }
                        }
                    })
                    .show());
        }
        dialogs.builder()
                .setTitle(capsule.displayName() + " · " + capsule.categoryBadgeText() + "管理")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    if (which >= 0 && which < handlers.size()) {
                        handlers.get(which).run();
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void promptRenameFleetVehicle(PhoneCockpitCard.FleetCapsuleModel capsule) {
        android.widget.EditText input = new android.widget.EditText(dialogs.context());
        input.setSingleLine(true);
        input.setText(capsule.displayName());
        input.setSelection(input.getText().length());
        input.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(GarageApp.MAX_VEHICLE_NAME_LENGTH)});
        LinearLayout box = column();
        box.setPadding(dp(20), dp(8), dp(20), dp(4));
        box.addView(input, new LinearLayout.LayoutParams(-1, -2));
        dialogs.builder()
                .setTitle("修改座驾名称")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> {
                    app.renameVehicleById(capsule.vehicleId(), input.getText().toString());
                    updateScreen();
                })
                .show();
    }

    private void handleAntiCrossoverInteraction() {
        if (vehicleGarage != null) {
            vehicleGarage.showAntiCrossoverDialog(false);
            return;
        }
        VehicleIdentityAnchor.Evaluation eval = app.evaluateActiveAntiCrossover();
        if (eval.allowRemoteControl()) {
            updateScreen();
            return;
        }
        String appName = app.brand.appName;
        if (eval.verdict() == VehicleIdentityAnchor.VerdictKind.REQUIRE_SWITCH_CONFIRMATION) {
            dialogs.builder()
                    .setTitle("同品牌多车防串车确认")
                    .setMessage("当前同品牌多辆车共用全局跟随小组件且外观/车型特征一致。\n\n"
                            + "为防止误控另一辆车，请确认您已在「" + appName + "」切换至「" + app.vehicleName() + "」。")
                    .setPositiveButton("确认已切换至该车", (d, w) -> {
                        app.confirmTwinSwitchForActiveVehicle();
                        toast("已确认当前座驾，远控已解锁");
                        updateScreen();
                    })
                    .setNeutralButton("一键打开" + appName, (d, w) -> {
                        if (!OfficialAppUpgradeDetector.launchOfficialApp(this, app.brand.packageName)) {
                            toast("未找到可打开的" + appName);
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        dialogs.builder()
                .setTitle("防串车熔断保护")
                .setMessage(eval.userPrompt()
                        + "\n\n当前官方小组件停留在另一辆车，已自动冻结本车缓存写入并熔断远控按键；在「"
                        + appName + "」切回「" + app.vehicleName() + "」后将自动恢复。")
                .setPositiveButton("一键打开" + appName, (d, w) -> {
                    if (!OfficialAppUpgradeDetector.launchOfficialApp(this, app.brand.packageName)) {
                        toast("未找到可打开的" + appName);
                    }
                })
                .setNegativeButton("知道了", null)
                .show();
    }

    private void showWidgetMaintenanceMenu() {
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        if (card == null) {
            toast("请先绑定官方小组件");
            return;
        }
        boolean canConfigure = app.widgets.canConfigure(card);
        boolean showLynkMark = app.brand == BrandConfig.LYNKCO && hasMarkableLynkSlot();
        boolean hasRecent = !app.actions.recentControls(false).isEmpty();
        List<CockpitControlBarPolicy.MaintenanceItem> items =
                CockpitControlBarPolicy.buildMaintenanceMenuItems(canConfigure, showLynkMark, hasRecent, true);
        String[] labels = new String[items.size()];
        for (int i = 0; i < items.size(); i++) {
            labels[i] = items.get(i).title;
        }
        dialogs.builder()
                .setTitle(app.vehicleName() + " · 小组件与记录")
                .setItems(labels, (d, which) -> {
                    if (which < 0 || which >= items.size()) return;
                    switch (items.get(which)) {
                        case CONFIGURE_WIDGET -> openWidgetConfiguration();
                        case LYNK_MANUAL_MARK -> showLynkManualMarkDialog();
                        case RECENT_CONTROLS -> showRecentControls();
                        case EXPORT_SNAPSHOT -> {
                            if (probeSandbox != null) probeSandbox.openActiveBrandSnapshot();
                        }
                        case REBIND_WIDGET -> confirmRebindWidget();
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private ImageView buildCardHeaderAccentIcon(int drawableRes) {
        ImageView icon = new ImageView(this);
        icon.setImageResource(drawableRes);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        themeStyles.bind(icon, (target, palette) ->
                ((ImageView) target).setImageTintList(
                        ColorStateList.valueOf(PhoneUiKit.foreground(MINT, palette))));
        return icon;
    }

    private ImageView buildTrailingChevronIcon() {
        ImageView chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.ic_ledger_forward);
        chevron.setScaleType(ImageView.ScaleType.FIT_CENTER);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        themeStyles.bind(chevron, (target, palette) ->
                ((ImageView) target).setImageTintList(
                        ColorStateList.valueOf(PhoneUiKit.foreground(MUTED, palette))));
        return chevron;
    }

    private Button buildAuthMasterActionPill() {
        Button pill = new Button(this);
        pill.setText("允许车控");
        pill.setAllCaps(false);
        pill.setSingleLine(true);
        pill.setTextSize(13f);
        pill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pill.setMinWidth(0);
        pill.setMinimumWidth(0);
        pill.setMinHeight(dp(36));
        pill.setMinimumHeight(dp(36));
        pill.setPadding(dp(14), dp(5), dp(14), dp(5));
        pill.setStateListAnimator(null);
        pill.setElevation(0f);
        themeStyles.bind(pill, (target, palette) -> applyAuthMasterPillStyle((Button) target, palette));
        HandheldMotion.attachSpringPress(pill);
        return pill;
    }

    private void applyAuthMasterPillStyle(Button pill, ThemeStyles.Palette palette) {
        if (pill == null) return;
        boolean day = palette == ThemeStyles.DAY;
        boolean primaryCallout = pill.isActivated() && pill.isEnabled();
        int fill;
        int stroke = 0;
        int textColor;
        int ripple;
        if (!pill.isEnabled()) {
            fill = day ? 0x55DCE3EE : 0x22FFFFFF;
            textColor = PhoneUiKit.foreground(0xff81939a, palette);
            ripple = 0x18000000;
        } else if (primaryCallout) {
            fill = day ? MiuixUiPrimitives.HYPER_BLUE_DAY : MiuixUiPrimitives.HYPER_BLUE_DARK;
            textColor = Color.WHITE;
            ripple = 0x38FFFFFF;
        } else {
            fill = day ? 0xE6FFFFFF : 0x26FFFFFF;
            stroke = day ? 0x1411141C : 0x1EFFFFFF;
            textColor = PhoneUiKit.foreground(INK, palette);
            ripple = PhoneUiKit.rippleColor(palette);
        }
        pill.setTextColor(textColor);
        Drawable surface = ui.squircle(fill, stroke, 999);
        Drawable mask = ui.squircle(Color.WHITE, 0, 999);
        pill.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), surface, mask));
    }

    private void applyAuthStateDotStyle(View dot, ThemeStyles.Palette palette) {
        if (dot == null) return;
        boolean day = palette == ThemeStyles.DAY;
        int color;
        switch (activeAuthTone) {
            case ARMED:
                color = day ? 0xFF18B26B : 0xFF36D383;
                break;
            case WARNING:
                color = day ? 0xFFE58800 : 0xFFFFB74D;
                break;
            case DISARMED_READY:
                color = PhoneUiKit.foreground(MINT, palette);
                break;
            default:
                color = day ? 0xFF9DA7B8 : 0xFF6B778D;
                break;
        }
        GradientDrawable oval = new GradientDrawable();
        oval.setShape(GradientDrawable.OVAL);
        oval.setColor(color);
        dot.setBackground(oval);
    }

    private void updateParkingCard() {
        if (parkingCard == null) return;
        View cardRoot = parkingCardHost != null ? parkingCardHost : parkingCard;
        String owner = app.activeVehicleId();
        ParkingCard saved = ParkingCard.read(this, owner);
        boolean visible = !owner.isEmpty() && !app.needsBrandSelection();
        cardRoot.setVisibility(visible ? View.VISIBLE : View.GONE);
        View recentRoot = recentControlsHost != null ? recentControlsHost : recentControls;
        boolean sideBySide = visible && recentRoot != null && recentRoot.getVisibility() == View.VISIBLE;
        if (recentRoot != null && recentRoot.getLayoutParams() instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams recentLp = (LinearLayout.LayoutParams) recentRoot.getLayoutParams();
            int wantStart = visible ? dp(8) : 0;
            if (recentLp.getMarginStart() != wantStart) {
                recentLp.setMarginStart(wantStart);
                recentRoot.setLayoutParams(recentLp);
            }
        }
        String primaryTitle = CockpitControlBarPolicy.formatParkingPrimaryTitle(saved, sideBySide);
        long now = System.currentTimeMillis();
        String secondaryHint = Boolean.TRUE.equals(parkingNotificationsBlocked)
                && saved != null && saved.hasReminder() && saved.remindAt() > now
                ? "停车通知已关闭" : CockpitControlBarPolicy.formatParkingSecondaryHint(saved, sideBySide, now);
        parkingCard.removeCallbacks(parkingTick);
        if (resumed && visible && saved != null && saved.hasReminder()) {
            long delay = ParkingTimer.nextChange(saved.remindAt(), now);
            if (delay > 0) parkingCard.postDelayed(parkingTick, delay);
        }
        if (!primaryTitle.contentEquals(parkingCard.getText())) {
            parkingCard.setText(primaryTitle);
        }
        if (parkingCardSubtitle != null) {
            if (!secondaryHint.contentEquals(parkingCardSubtitle.getText())) {
                parkingCardSubtitle.setText(secondaryHint);
            }
            int subtitleTone = saved != null ? MINT : MUTED;
            themeStyles.bind(parkingCardSubtitle, (target, palette) ->
                    ((TextView) target).setTextColor(PhoneUiKit.foreground(subtitleTone, palette)));
        }
        if (parkingCardCopyBox != null) {
            int wantOrientation = sideBySide ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL;
            if (parkingCardCopyBox.getOrientation() != wantOrientation) {
                parkingCardCopyBox.setOrientation(wantOrientation);
                parkingCardCopyBox.setGravity(sideBySide
                        ? (Gravity.START | Gravity.CENTER_VERTICAL)
                        : Gravity.CENTER_VERTICAL);
                parkingCard.setLayoutParams(sideBySide
                        ? new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (parkingCardSubtitle != null) {
                    LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                            sideBySide ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                    subLp.topMargin = sideBySide ? dp(2) : 0;
                    subLp.setMarginStart(sideBySide ? 0 : dp(8));
                    parkingCardSubtitle.setLayoutParams(subLp);
                }
            }
        }
    }

    private void showRecentControls() {
        String vehicle = app.activeVehicleId();
        String history = app.actions.recentControls(false);
        if (history.isEmpty()) return;
        dialogs.builder().setTitle("最近车控 · " + app.vehicleName())
                .setMessage(history + "\n\n本次运行中最多展示本车最近 5 次记录。请以实际车况为准。")
                .setPositiveButton("刷新核对", (dialog, which) -> {
                    if (vehicle.equals(app.activeVehicleId())) refreshCockpitReading();
                    else toast("当前车辆已切换，请重新查看");
                })
                .setNegativeButton("关闭", null).show();
    }

    private void showDepartureGuard() {
        String owner = app.activeVehicleId();
        DepartureGuard.Report report = app.smartAlerts().currentReport();
        if (report == null) return;
        dialogs.builder().setTitle("智能离车守护 · " + app.vehicleName())
                .setMessage(report.brief() + "\n" + report.detail() + "\n\n检查结果来自官方小组件，请以实际车况为准。")
                .setPositiveButton("刷新核对", (dialog, which) -> {
                    if (owner.equals(app.activeVehicleId()) && app.smartAlerts().currentReport() != null) {
                        refreshCockpitReading();
                    } else toast("本轮守护已结束");
                })
                .setNeutralButton("守护设置", (dialog, which) ->
                        app.smartAlerts().showSettingsDialog(this, dialogs, ui, this::updateScreen))
                .setNegativeButton("关闭", null).show();
    }

    private void refreshOfficialCard() {
        String scope = PhoneCockpitCard.resolveVehicleScope(app);
        app.actions.refreshWithEvidence((state, note, evidence) -> {
            if (isFinishing() || isDestroyed() || !scope.equals(PhoneCockpitCard.resolveVehicleScope(app))) return;
            toast(switch (evidence) {
                case SAME_TIME -> PhoneCockpitCard.SAME_TIME_HINT;
                case NO_REPLY -> PhoneCockpitCard.NO_REPLY_HINT;
                case INCONCLUSIVE -> PhoneCockpitCard.REFRESH_UNCHANGED_TIMEOUT_HINT;
                case OTHER -> note;
            });
            updateScreen();
        });
    }

    private void refreshCockpitReading() {
        if (cockpitCard != null && cockpitCard.isRefreshSpinning()) {
            return;
        }
        if (externalControlBusy || app.actions.controlPause() != ActionRouter.ControlPause.NONE) {
            toast("正在执行车控或等待确认，请稍候");
            return;
        }
        if (cockpitCard != null && !cockpitCard.isManualRefreshSupported()) {
            toast(PhoneCockpitCard.AUTO_PUSH_NO_REFRESH_HINT);
            return;
        }
        PhoneCockpitCard.RefreshBaseline baseline = PhoneCockpitCard.captureRefreshBaseline(
                PhoneCockpitCard.resolveVehicleScope(app),
                app.currentVehicleReading(),
                app.resolveLiveControlsSnapshot(),
                PhoneCockpitCard.resolvePrimaryWidgetRevision(app));
        boolean pullInitiated = homeScroll != null && homeScroll.isPullRefreshCycleActive();
        if (cockpitCard != null) {
            cockpitCard.beginRefreshCycle(
                    baseline,
                    pullInitiated
                            ? CockpitPullRefreshPolicy.TriggerSource.PULL_GESTURE
                            : CockpitPullRefreshPolicy.TriggerSource.INLINE_CAPSULE);
        }
        PhoneCockpitCard origin = cockpitCard;
        app.actions.refreshWithEvidence((state, note, evidence) -> {
            if (isFinishing() || isDestroyed() || origin != cockpitCard) return;
            boolean suppressedByPull = cockpitCard != null
                    && cockpitCard.isInlineRefreshFeedbackSuppressed();
            boolean officialFailure = "blocked".equals(state) || "phone_confirm".equals(state);
            PhoneCockpitCard.RefreshState outcome = cockpitCard == null
                    ? PhoneCockpitCard.RefreshState.IDLE
                    : cockpitCard.completeRefreshCycle(app, baseline, state, officialFailure, evidence);
            if (outcome == PhoneCockpitCard.RefreshState.IDLE) return;
            updateScreen();
            if ("phone_confirm".equals(state) || ("blocked".equals(state) && note != null && !note.isEmpty())) {
                toast(note);
            } else {
                String hint = CockpitPullRefreshPolicy.feedbackToast(outcome, suppressedByPull);
                if (!hint.isEmpty()) toast(hint);
            }
        });
    }

    private void onCockpitTileClicked(PhoneCockpitCard.TileModel tile) {
        if (tile == null || app.brand.readOnly() || app.widgets == null) return;
        if (externalControlBusy || app.actions.controlPause() != ActionRouter.ControlPause.NONE) {
            toast("正在执行车控或等待确认，请稍候");
            return;
        }
        if (app.brand == BrandConfig.LYNKCO
                && tile.slotAction().id.startsWith("lynk_")
                && !tile.ready()
                && hasMarkableLynkSlot()) {
            showLynkManualMarkDialog();
            return;
        }
        Map<CarAction, BrandAdapter.Control> live = app.widgets.resolve();
        if (!app.isArmed()) {
            boolean anyReady = live.values().stream().anyMatch(BrandAdapter.Control::ready);
            if (anyReady) {
                requestControlAuthorization();
            } else {
                toast("请先配置" + app.brand.name + "官方小组件并开启允许车控");
            }
            return;
        }
        VehicleIdentityAnchor.Evaluation antiCrossover = app.evaluateActiveAntiCrossover();
        if (!antiCrossover.allowRemoteControl()) {
            handleAntiCrossoverInteraction();
            return;
        }
        BrandAdapter.Control selected = live.get(tile.slotAction());
        boolean stateCheck = app.actions.confirmations.switchStateCheckEnabled();
        boolean usable = selected != null && selected.target() != null
                && (selected.ready() || (!stateCheck && GarageApp.isDirectionUnknownBlock(selected)));
        if (!usable) {
            String blockedHint = PhoneCockpitCard.resolveBlockedTileClickHint(tile, selected, stateCheck);
            app.note("座舱车控未执行 · " + tile.label(), blockedHint, true);
            toast(blockedHint);
            return;
        }
        BrandConfig brand = app.brand;
        String rawLiVehicle = (brand.externalControl() && brand.ownerButtons == null) ? app.widgets.liVehicle() : "";
        String vehicleDisplay = !rawLiVehicle.isEmpty()
                ? rawLiVehicle
                : (app.vehicleName() + "（" + brand.name + "）");
        String targetTitle = selected.target().title();
        String dialogTitle = tile.label().equals(targetTitle) || targetTitle.isEmpty()
                ? tile.label()
                : (tile.label() + " · " + targetTitle);
        dialogs.builder()
                .setTitle(dialogTitle)
                .setMessage("车辆 · " + vehicleDisplay)
                .setNegativeButton("取消", null)
                .setPositiveButton("确认执行", (confirm, which) -> {
                    externalControlBusy = true;
                    updateScreen();
                    app.actions.confirmPhoneCockpitOnPhone(
                            brand,
                            tile.slotAction(),
                            selected,
                            () -> controlScreenReady()
                                    && (!brand.externalControl()
                                    || brand.ownerButtons != null
                                    || rawLiVehicle.equals(app.widgets.liVehicle())),
                            (state, note) -> {
                                externalControlBusy = false;
                                toast(note);
                                updateScreen();
                            });
                })
                .show();
    }

    private PhoneUiKit.HealthStatusBanner buildRearDiscoveryBanner() {
        PhoneUiKit.HealthStatusBanner banner = ui.healthStatusBanner(
                PhoneUiKit.StatusTone.READY,
                XiaomiRearScreenModel.formatRearDiscoveryBannerSummary(true),
                XiaomiRearScreenModel.formatRearDiscoveryBannerAction(true),
                this::openRearScreenConfigurationFromEntry);
        TextView closeBtn = text("×", 15, MUTED, true);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setMinWidth(dp(26));
        closeBtn.setMinimumWidth(dp(26));
        closeBtn.setMinHeight(dp(26));
        closeBtn.setMinimumHeight(dp(26));
        closeBtn.setContentDescription("关闭背屏引导提示");
        closeBtn.setOnClickListener(v -> {
            if (app.xiaomiRearCard() != null) {
                app.xiaomiRearCard().dismissDiscoveryBanner();
            }
            banner.root.setVisibility(View.GONE);
        });
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(dp(26), dp(26));
        closeLp.setMarginStart(dp(4));
        banner.root.addView(closeBtn, closeLp);
        return banner;
    }

    private void updateRearDiscoveryBanner(boolean canSwipeToStageThirdPage, boolean showingRearCard) {
        if (rearDiscoveryBanner == null) return;
        boolean visible = app.xiaomiRearCard() != null
                && app.xiaomiRearCard().shouldShowDiscoveryBanner(showingRearCard);
        if (!visible) {
            rearDiscoveryBanner.root.setVisibility(View.GONE);
            return;
        }
        rearDiscoveryBanner.update(
                PhoneUiKit.StatusTone.READY,
                XiaomiRearScreenModel.formatRearDiscoveryBannerSummary(canSwipeToStageThirdPage),
                XiaomiRearScreenModel.formatRearDiscoveryBannerAction(canSwipeToStageThirdPage),
                this::openRearScreenConfigurationFromEntry);
        rearDiscoveryBanner.root.setVisibility(View.VISIBLE);
    }

    private void openRearScreenConfigurationFromEntry() {
        if (app.xiaomiRearCard() == null || !app.xiaomiRearCard().isRearScreenSupported()) {
            return;
        }
        if (settingsOpen) {
            setSettingsOpen(false);
        }
        app.xiaomiRearCard().ensurePreviewPageEnabled();
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        boolean needsConfig = card != null && app.widgets.needsConfiguration(card);
        boolean showsSetup = card != null && app.widgets.showsSetup(card);
        boolean showsUnavailable = card != null && app.widgets.showsUnavailable(card);
        boolean hasOfficialConfirm = app.actions.phoneConfirmationCard() != null;
        boolean blockedByOfficialAutoReveal = card != null
                && PhoneCockpitCard.shouldAutoRevealOfficialWidget(
                        true, needsConfig, showsSetup, showsUnavailable, hasOfficialConfirm);
        if (card != null && !blockedByOfficialAutoReveal) {
            if (!PhoneCockpitCard.isNativeCockpitPreferred(homeDisplay)) {
                PhoneCockpitCard.setNativeCockpitPreferred(homeDisplay, true);
                if (settingsController != null) settingsController.updateSettingsSummary();
            }
            if (homeLayoutMode == HomeLayoutMode.Mode.THREE_TAB) {
                selectHomeTab(HomeLayoutMode.Tab.COCKPIT, false);
            }
            viewingOfficialCardPage = false;
            viewingXiaomiRearCardPage = true;
            updateScreen();
            if (cockpitStage != null) {
                cockpitStage.selectStagePageFromUser(PhoneCockpitCard.StagePage.XIAOMI_REAR_CARD);
            }
            if (homeScroll != null) {
                homeScroll.post(() -> homeScroll.smoothScrollTo(0, 0));
            }
            if (xiaomiRearStagePage != null) {
                xiaomiRearStagePage.postDelayed(xiaomiRearStagePage::pulseMasterSwitchHighlight, 180L);
            }
            return;
        }
        wearableSection.openWearDialStudio(() -> {
            updateScreen();
            if (settingsController != null) settingsController.updateSettingsSummary();
        }, WearDialStudioModel.EntrySource.REAR_CARD);
    }

    private void showWidget(
            GalaxyWidgets.Card card,
            PhoneCockpitCard.StagePage targetPage,
            boolean rearStageAvailable) {
        int targetHeight = dp(app.brand.heightDp);
        boolean rearFeatureActive = app.xiaomiRearCard() != null && app.xiaomiRearCard().isEnabled();
        cockpitStage.updateStageState(card != null, targetHeight, targetPage, rearStageAvailable, rearFeatureActive);
        boolean onOfficialCard = targetPage == PhoneCockpitCard.StagePage.OFFICIAL_CARD;
        lynkSample.setVisibility(card != null && onOfficialCard && app.brand == BrandConfig.LYNKCO
                ? View.VISIBLE : View.GONE);
        boolean showingDemo = demoCockpit != null && demoCockpit.syncHomeState(card != null);
        setupPanel.setVisibility(card == null && !showingDemo ? View.VISIBLE : View.GONE);
        if (card == shownWidget && (card == null || card.view.getParent() == widgetContainer)) return;
        widgetContainer.removeAllViews();
        shownWidget = card;
        if (card == null) return;
        if (card.view.getParent() instanceof ViewGroup parent) parent.removeView(card.view);
        widgetContainer.addView(card.view, new FrameLayout.LayoutParams(-1, -1));
    }

    private boolean hasMarkableLynkSlot() {
        if (app.widgets == null || app.brand != BrandConfig.LYNKCO) return false;
        GalaxyWidgets.Card card = app.widgets.primary();
        if (card == null) return false;
        for (WidgetTree.Button button : app.widgets.buttons(card)) {
            if (!button.role().isEmpty()) continue;
            GalaxyWidgets.Binding binding = card.binding(button);
            if (button.lynkIcon() == null || (binding != null && binding.mark() != null)) return true;
        }
        return false;
    }

    private void showLynkManualMarkDialog() {
        if (app.widgets == null || app.brand != BrandConfig.LYNKCO) return;
        GalaxyWidgets.Card card = app.widgets.primary();
        if (card == null) return;
        List<WidgetTree.Button> candidates = new ArrayList<>();
        List<String> slotTitles = new ArrayList<>();
        List<WidgetTree.Button> allControlButtons = new ArrayList<>();
        for (WidgetTree.Button button : app.widgets.buttons(card)) {
            if (button.role().isEmpty()) allControlButtons.add(button);
        }
        for (int i = 0; i < allControlButtons.size(); i++) {
            WidgetTree.Button button = allControlButtons.get(i);
            GalaxyWidgets.Binding binding = card.binding(button);
            if (button.lynkIcon() != null && (binding == null || binding.mark() == null)) continue;
            candidates.add(button);
            String current = binding != null && binding.mark() != null
                    ? "已标记：" + binding.mark().category() : "待验证";
            slotTitles.add("按钮 " + (i + 1) + "（" + current + "）");
        }
        if (candidates.isEmpty()) {
            toast("当前领克卡片按钮均已自动识别");
            return;
        }
        dialogs.builder().setTitle("选择要标记的领克按钮")
                .setItems(slotTitles.toArray(new String[0]), (d, index) -> {
                    WidgetTree.Button targetButton = candidates.get(index);
                    List<String> options = new ArrayList<>(LynkMark.CATEGORIES);
                    GalaxyWidgets.Binding existing = card.binding(targetButton);
                    boolean hasExisting = existing != null && existing.mark() != null;
                    if (hasExisting) options.add("清除手动标记");
                    dialogs.builder().setTitle(slotTitles.get(index))
                            .setItems(options.toArray(new String[0]), (d2, catIdx) -> {
                                if (hasExisting && catIdx == options.size() - 1) {
                                    if (app.widgets.bindButton(card, targetButton, "", "")) {
                                        toast("已清除手动标记");
                                        updateScreen();
                                    }
                                    return;
                                }
                                String category = options.get(catIdx);
                                CarAction slotAction = LynkWidgets.actionForSlot(targetButton.slot());
                                if (slotAction == null) return;
                                if ("锁".equals(category)) {
                                    String[] dirs = {"解锁（当前车辆已锁）", "上锁（当前车辆未锁）", "仅切换车锁（不指定方向）"};
                                    String[] codes = {"unlock", "lock", ""};
                                    dialogs.builder().setTitle("当前按钮点击后的方向")
                                            .setItems(dirs, (d3, dirIdx) -> applyLynkManualMark(
                                                    card, targetButton, slotAction, category, codes[dirIdx]))
                                            .show();
                                } else {
                                    applyLynkManualMark(card, targetButton, slotAction, category, "");
                                }
                            }).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void applyLynkManualMark(GalaxyWidgets.Card card, WidgetTree.Button button,
                                     CarAction slotAction, String category, String direction) {
        if (app.widgets.bindButton(card, button, slotAction.id, category + ":" + direction)) {
            toast("已标记为「" + ("锁".equals(category) ? "车锁" : category) + "」");
            updateScreen();
        } else {
            toast("卡片状态已变化，请重新标记");
        }
    }

    private void showLynkSample() {
        if (shownWidget == null || app.brand != BrandConfig.LYNKCO) return;
        try {
            var report = app.lynkSample(shownWidget);
            if (report == null) return;
            String text = report.toString(2);
            dialogs.builder().setTitle("领克卡片采样").setMessage(text)
                    .setNegativeButton("关闭", null)
                    .setPositiveButton("复制记录", (dialog, which) -> {
                        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
                        if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("领克卡片采样", text));
                    }).show();
        } catch (JSONException invalid) {
            toast("暂时无法生成领克卡片采样");
        }
    }

    int dp(int size) { return ui.dp(size); }

    void toast(String value) {
        app.note(value, "", false);
        if (!isFinishing() && !isDestroyed()) {
            Toast.makeText(this, value, Toast.LENGTH_SHORT).show();
        }
    }

    private LinearLayout column() { return ui.column(); }
    private LinearLayout row() { return ui.row(); }
    private LinearLayout panel() { return ui.panel(); }
    private void add(LinearLayout parent, View child, int top) { ui.add(parent, child, top); }
    private TextView text(String value, int size, int color, boolean strong) { return ui.text(value, size, color, strong); }
    private TextView photoText(String value, int size, int color, boolean strong) { return ui.photoText(value, size, color, strong); }
    private Button button(String title, Runnable clicked) { return ui.button(title, clicked); }
    private ImageButton addHeaderIcon(LinearLayout row, int icon, String label, Runnable clicked, boolean overPhoto) {
        return ui.addHeaderIcon(row, icon, label, clicked, overPhoto);
    }
    private Switch styledSwitch(String description) { return ui.styledSwitch(description); }
    private GradientDrawable rounded(int color, int radius) { return ui.rounded(color, radius); }

    static int countMatchedDisplaySlots(
            List<String> displaySlots,
            Map<CarAction, BrandAdapter.Control> controls) {
        if (displaySlots == null || controls == null) return 0;
        int matchedDisplaySlots = 0;
        for (String slot : displaySlots) {
            if (slot == null || slot.isEmpty()) continue;
            for (BrandAdapter.Control control : controls.values()) {
                if (control != null && slot.equals(control.effectiveSlot())) {
                    matchedDisplaySlots++;
                    break;
                }
            }
        }
        return matchedDisplaySlots;
    }

    static String formatRecognizedSlotSummaryLabel(
            BrandConfig brand,
            String slot,
            Map<CarAction, BrandAdapter.Control> controls) {
        return formatRecognizedSlotSummaryLabel(brand, slot, controls, Collections.emptySet());
    }

    static String formatRecognizedSlotSummaryLabel(
            BrandConfig brand,
            String slot,
            Map<CarAction, BrandAdapter.Control> controls,
            Set<String> droppedDuplicateLockSlots) {
        if (brand == null || slot == null || slot.isEmpty() || controls == null) {
            return "待识别";
        }
        for (Map.Entry<CarAction, BrandAdapter.Control> entry : controls.entrySet()) {
            BrandAdapter.Control control = entry.getValue();
            if (control == null) continue;
            String controlSlot = control.effectiveSlot();
            if (!controlSlot.isEmpty() && slot.equals(controlSlot)) {
                BrandAdapter.Target target = control.target();
                String slotLabel = control.slotLabel();
                String actionLabel = !slotLabel.isEmpty()
                        ? (target != null ? PhoneCockpitCard.expandPhoneControlSlotLabel(slotLabel, target) : slotLabel)
                        : brand.defaultActionLabel(entry.getKey());
                String suffix = control.ready()
                        ? ""
                        : ("loading".equals(control.slotState()) ? "（同步中）" : "（待确认）");
                return actionLabel + suffix;
            }
        }
        if (droppedDuplicateLockSlots != null && droppedDuplicateLockSlots.contains(slot)) {
            return WidgetConfigurationPolicy.DUPLICATE_LOCK_SLOT_SUMMARY_LABEL;
        }
        return "待识别";
    }
}
