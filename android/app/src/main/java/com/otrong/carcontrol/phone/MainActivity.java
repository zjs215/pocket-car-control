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
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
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

import org.json.JSONException;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public final class MainActivity extends Activity {
    static final String SHOW_CONFIRMATION = "com.garage.bandcontrol.SHOW_CONFIRMATION";
    static final String SHOW_VOICE_CONFIRMATION = "com.garage.bandcontrol.SHOW_VOICE_CONFIRMATION";
    static final String SHOW_OPPO_CONFIRMATION = "com.otrong.carcontrol.phone.SHOW_OPPO_CONFIRMATION";
    private static final int INK = PhoneUiKit.INK;
    private static final int MUTED = PhoneUiKit.MUTED;
    private static final int MINT = PhoneUiKit.MINT;
    private static final int BLUETOOTH_REQUEST = 73;
    private static final int VOICE_NOTIFICATIONS_REQUEST = 74;
    private static final int GALAXY_PROXIMITY_REQUEST = 76;
    private static final int BLUEOS_BLUETOOTH_REQUEST = 77;
    private static final String BIND_ID = "pendingWidgetId";
    private static final String SETTINGS_OPEN = "settingsOpen";
    private static final int NO_WIDGET = AppWidgetManager.INVALID_APPWIDGET_ID;
    private static final int IMPORT_BRAND_PACK_REQUEST = 4024;
    private static final int EXPORT_DIAGNOSTICS_REQUEST = 4021;

    enum KeyStep {
        CARD("待添加卡片", "添加官方卡片"),
        AUTHORIZATION("待授权", "允许车控"),
        KEY("待绑定", "绑定蓝牙钥匙"),
        LOADING("正在读取车卡", ""),
        READY("未监测", "启用监测"),
        MONITORING("监测中", "停止监测"),
        INACTIVE("当前品牌未使用蓝牙钥匙", ""),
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
    private QuickTilesSectionController quickTilesSection;
    private VoiceSectionController voiceSection;
    private WearableSectionController wearableSection;
    private BluetoothKeyPanelController bluetoothKeySection;
    private SettingsPageController settingsController;
    private SharedPreferences homeDisplay;
    private SharedPreferences noticePrefs;
    private LinearLayout homeFeatures;
    private final Map<HomeFeature, View> homeFeaturePanels = new EnumMap<>(HomeFeature.class);
    private int pendingBind = NO_WIDGET;
    private GalaxyWidgets.Card shownWidget;
    private PhoneCockpitCard.KeepAliveWidgetContainer widgetContainer;
    private PhoneCockpitCard.StageView cockpitStage;
    private PhoneCockpitCard cockpitCard;
    private LinearLayout cockpitSwitcherBar;
    private Button cockpitModeNativeBtn;
    private Button cockpitModeOfficialBtn;
    private TextView cockpitAutoRevealTag;
    private Button lynkSample;
    private LinearLayout setupPanel;
    private TextView vehicleNameText;
    private TextView homeBrand;
    private View settingsPage;
    private boolean settingsOpen;
    private LedgerScreen ledger;
    private Runnable ledgerSpacing;
    private Object pageBackCallback;
    private TextView setupStatus;
    private TextView readOnlyStatus;
    private TextView controlStatus;
    private TextView pendingConfirmationBanner;
    private LinearLayout controlPanel;
    private TextView mappingStatus;
    private TextView lynkIconStatus;
    private boolean resumed;
    private Button addWidget;
    private Button configureWidget;
    private Button rebindWidget;
    private Button liveControl;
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
    private final ThemeStyles themeStyles = new ThemeStyles();
    private final ThemeDialogs dialogs = new ThemeDialogs(this, themeStyles);
    private FrameLayout homeRoot;
    private ImageView homeBackdrop;
    private View homeFade;
    private View navigationShade;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        app = (GarageApp) getApplication();
        homeDisplay = getSharedPreferences("home_display", MODE_PRIVATE);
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
                now -> wearableSection.renderThemes(now, homeRoot, homeBackdrop, homeFade, navigationShade,
                        settingsController.phoneThemeSettingView(), settingsOpen || ledger.pageOpen()));
        if (state != null && state.getBoolean(SETTINGS_OPEN)) setSettingsOpen(true);
        if (ledger.restoreState(state)) setLedgerOpen(true);
        boolean restoredBrandCenter = brandCenter.restoreState(state);
        if ((restoredBrandCenter || app.needsBrandSelection()) && !BrandCenterUi.hasImportLink(getIntent())) {
            chooseBrand();
        }
    }

    private void initControllers() {
        runtimeLogs = new RuntimeLogSectionController(this, app, dialogs, ui,
                EXPORT_DIAGNOSTICS_REQUEST, () -> resumed, this::toast);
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
                return settingsController.showsHomeFeature(HomeFeature.BLUETOOTH_KEY);
            }
            @Override public boolean canConnectBluetooth() { return wearableSection.canConnectBluetooth(); }
            @Override public void bindWidget() { MainActivity.this.bindWidget(); }
            @Override public void toggleControl() { MainActivity.this.toggleControl(); }
            @Override public void openNotificationAccess() { runtimeLogs.openNotificationAccess(); }
            @Override public void toast(String message) { MainActivity.this.toast(message); }
        });
        settingsController = new SettingsPageController(this, app, homeDisplay, dialogs, ui,
                probeSandbox, new SettingsPageController.Host() {
            @Override public void closeSettings() { setSettingsOpen(false); }
            @Override public void chooseBrand() { MainActivity.this.chooseBrand(); }
            @Override public void showBrandIcon(TextView view, BrandConfig brand, int sizeDp) {
                MainActivity.this.showBrandIcon(view, brand, sizeDp);
            }
            @Override public void openPhoneTheme() { wearableSection.openPhoneTheme(); }
            @Override public void openLauncherIcons(Runnable onChanged) { wearableSection.openLauncherIcons(onChanged); }
            @Override public void openLedger() { setLedgerOpen(true); }
            @Override public void setLedgerEnabled(boolean enabled) { ledger.setEnabled(enabled); }
            @Override public void updateLedgerSpacing() {
                if (ledgerSpacing != null) ledgerSpacing.run();
            }
            @Override public void onHomeFeatureToggled(HomeFeature feature, boolean checked) {
                if (feature == HomeFeature.BLUETOOTH_KEY) bluetoothKeySection.setVisitingFromNotification(false);
                updateHomeFeature(feature);
            }
            @Override public void bindWidget() { MainActivity.this.bindWidget(); }
            @Override public void openWidgetConfiguration() { MainActivity.this.openWidgetConfiguration(); }
            @Override public void confirmRebindWidget() { MainActivity.this.confirmRebindWidget(); }
            @Override public void updateScreen() { MainActivity.this.updateScreen(); }
            @Override public void showBatteryGuide() { runtimeLogs.showBatteryGuide(); }
            @Override public void showLockGuide() { runtimeLogs.showLockGuide(); }
            @Override public void showNotificationKeepAliveGuide() { runtimeLogs.showNotificationKeepAliveGuide(); }
            @Override public void checkForUpdates() {
                if (appUpdater != null) appUpdater.checkManually();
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
                    @Override public boolean isCompanionVehicleReady() {
                        return !app.needsBrandSelection() && app.widgets != null && app.widgets.primary() != null;
                    }
                    @Override public String companionBrandName() {
                        return app.needsBrandSelection() ? "" : app.brand.name;
                    }
                    @Override public void onLatestWearVersionKnown(String latestWearVersion) {
                        wearableSection.refreshStatus();
                    }
                });
        wearableSection.bindInstallerActions(
                appUpdater::openOrDownloadInstaller,
                appUpdater::cachedLatestWearVersion);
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

    void confirmBrandChange(BrandConfig selected) {
        boolean targetHasSaved = app.hasSavedBrandProfile(selected);
        dialogs.builder().setTitle("切换到" + selected.name + "？")
                .setMessage(BrandProfileStore.switchDialogMessage(app.brand, selected, targetHasSaved))
                .setNegativeButton("取消", null)
                .setPositiveButton("切换品牌", (dialog, which) -> selectBrand(selected))
                .show();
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
        app.setScreen(true, this::updateScreen);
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
        updateHomeFeature(HomeFeature.BLUETOOTH_KEY);
        app.syncNotificationListener();
        showBrandIcon(homeBrand, app.brand, 22);
        settingsController.updateSettingsSummary();
        settingsController.applyRecentTaskVisibility(app.hideFromRecents());
        voiceSection.updateVoiceControls();
        voiceSection.refreshCopyPageIfOpen();
        OppoVoiceShortcut.sync(this, app.oppoEnabled());
        Intent entry = getIntent();
        if (entry != null && GalaxyLiveIsland.OPEN.equals(entry.getAction())) {
            entry.setAction(null);
            if (app.brand == BrandConfig.GALAXY || app.brand == BrandConfig.LYNKCO || app.genericKey.supportedForCurrentBrand()) {
                bluetoothKeySection.setVisitingFromNotification(true);
                updateHomeFeature(HomeFeature.BLUETOOTH_KEY);
                if (brandCenter != null && brandCenter.pageOpen() && !app.needsBrandSelection()) {
                    brandCenter.close();
                }
                if (ledger.pageOpen()) setLedgerOpen(false);
                setSettingsOpen(false);
                LinearLayout keyPanel = bluetoothKeySection.panelView();
                if (keyPanel != null) {
                    keyPanel.post(() -> keyPanel.requestRectangleOnScreen(
                            new Rect(0, 0, keyPanel.getWidth(), dp(96)), true));
                }
            }
        }
        handleConfirmationIntent(entry);
        handleWearInstallerReturn(entry);
        if (brandCenter != null && entry != null) brandCenter.handleDeepLink(entry);
        if (app.wearServiceEnabled() && !app.hasService()) app.tryResumeWearCommunication();
        app.tryResumeKeyMonitoring();
        bluetoothKeySection.continuePendingPermissionAction();
        bluetoothKeySection.resumePendingKeyBindings();
        maybeShowFreeNotice();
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
        if (!settingsController.showsHomeFeature(HomeFeature.WEARABLE)) {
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
        app.setScreen(false, null);
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (appUpdater != null) {
            appUpdater.onDestroy();
            appUpdater = null;
        }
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
        else super.onBackPressed();
    }

    private View buildScreen() {
        homeRoot = new FrameLayout(this);
        homeBackdrop = new ImageView(this);
        homeBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        homeBackdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        homeRoot.addView(homeBackdrop, new FrameLayout.LayoutParams(-1, -1));
        homeFade = new View(this);
        homeFade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        homeRoot.addView(homeFade, new FrameLayout.LayoutParams(-1, dp(248), Gravity.TOP));
        LinearLayout layout = column();
        homeRoot.addView(layout, new FrameLayout.LayoutParams(-1, -1));
        navigationShade = new View(this);
        navigationShade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        homeRoot.addView(navigationShade, new FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        layout.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout screen = column();
        int horizontal = dp(GalaxyWidgets.screenPaddingDp(this));
        View ledgerButton = ledger.floatingButton();
        int ledgerButtonSize = dp(LedgerScreen.FAB_SIZE_DP);
        FrameLayout.LayoutParams ledgerButtonBounds = new FrameLayout.LayoutParams(ledgerButtonSize, ledgerButtonSize,
                Gravity.END | Gravity.BOTTOM);
        ledgerButtonBounds.setMarginEnd(horizontal);
        ledgerButtonBounds.bottomMargin = dp(14);
        homeRoot.addView(ledgerButton, ledgerButtonBounds);
        Runnable updateLedgerSpacing = () -> {
            int navigation = navigationShade.getLayoutParams().height;
            screen.setPadding(horizontal, dp(14), horizontal,
                    dp(settingsController.showsHomeLedger() ? 84 : 24) + navigation);
        };
        ledgerSpacing = updateLedgerSpacing;
        updateLedgerSpacing.run();
        if (Build.VERSION.SDK_INT >= 30) {
            layout.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bounds = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                layout.setPadding(bounds.left, bounds.top, bounds.right, 0);
                ViewGroup.LayoutParams shade = navigationShade.getLayoutParams();
                if (shade.height != bounds.bottom) {
                    shade.height = bounds.bottom;
                    navigationShade.setLayoutParams(shade);
                }
                int endInset = layout.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? bounds.left : bounds.right;
                int end = horizontal + endInset;
                int bottom = dp(14) + bounds.bottom;
                if (ledgerButtonBounds.getMarginEnd() != end || ledgerButtonBounds.bottomMargin != bottom) {
                    ledgerButtonBounds.setMarginEnd(end);
                    ledgerButtonBounds.bottomMargin = bottom;
                    ledgerButton.setLayoutParams(ledgerButtonBounds);
                }
                updateLedgerSpacing.run();
                return insets;
            });
        }
        scroll.addView(screen, new ScrollView.LayoutParams(-1, -2));
        LinearLayout vehicleHeader = row();
        vehicleNameText = photoText(app.vehicleName(), 19, INK, true);
        vehicleNameText.setSingleLine(true);
        vehicleNameText.setEllipsize(TextUtils.TruncateAt.END);
        vehicleNameText.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        vehicleHeader.addView(vehicleNameText, new LinearLayout.LayoutParams(0, dp(48), 1));
        String brandLabel = app.brand == BrandConfig.GEELY ? "吉利" : app.brand.name;
        homeBrand = photoText(brandLabel, 14, MUTED, false);
        homeBrand.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        homeBrand.setSingleLine(true);
        homeBrand.setPaddingRelative(dp(10), 0, dp(8), 0);
        homeBrand.setContentDescription("车辆品牌：" + app.brand.name + "，点击切换");
        homeBrand.setFocusable(true);
        Drawable brandChevron = getDrawable(R.drawable.ic_chevron_down);
        if (brandChevron != null) {
            Drawable trailing = brandChevron.mutate();
            trailing.setBounds(0, 0, dp(14), dp(14));
            homeBrand.setCompoundDrawablesRelative(null, null, trailing, null);
            themeStyles.bind(homeBrand, (view, palette) ->
                    trailing.setTint(palette == null ? MUTED : 0xfff3f8fc));
        }
        themeStyles.bind(homeBrand, (view, palette) -> ui.applyButtonBackground(view, palette, true));
        homeBrand.setOnClickListener(view -> chooseBrand());
        LinearLayout.LayoutParams brandBounds = new LinearLayout.LayoutParams(-2, dp(48));
        brandBounds.setMarginStart(dp(6));
        vehicleHeader.addView(homeBrand, brandBounds);

        addHeaderIcon(vehicleHeader, R.drawable.ic_settings, "设置", () -> setSettingsOpen(true), true);
        add(screen, vehicleHeader, 0);

        cockpitSwitcherBar = buildCockpitSwitcherBar();
        cockpitSwitcherBar.setVisibility(View.GONE);
        add(screen, cockpitSwitcherBar, 8);

        widgetContainer = new PhoneCockpitCard.KeepAliveWidgetContainer(this, dp(20));
        cockpitCard = new PhoneCockpitCard(
                this,
                ui,
                this::refreshCockpitReading,
                () -> wearableSection.openWearDialStudio(this::updateScreen),
                this::toggleControl,
                this::onCockpitTileClicked);
        cockpitStage = new PhoneCockpitCard.StageView(this, widgetContainer, cockpitCard, dp(app.brand.heightDp));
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
        add(screen, setupPanel, 18);
        add(screen, ledger.homePanel(), 12);
        ledger.setEnabled(settingsController.showsHomeLedger());

        controlPanel = panel();
        LinearLayout controlHeader = row();
        controlHeader.addView(text("车控授权", 18, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        mappingStatus = text("", 13, MINT, true);
        controlHeader.addView(mappingStatus);
        add(controlPanel, controlHeader, 0);

        lynkIconStatus = text("", 13, MUTED, false);
        lynkIconStatus.setVisibility(View.GONE);
        add(controlPanel, lynkIconStatus, 4);

        controlStatus = text("", 14, MUTED, false);
        add(controlPanel, controlStatus, 4);
        configureWidget = button("配置小组件", this::openWidgetConfiguration);
        configureWidget.setVisibility(View.GONE);
        add(controlPanel, configureWidget, 12);
        liveControl = button("允许车控", this::toggleControl);
        add(controlPanel, liveControl, 8);
        confirmationSettings = button("授权确认", this::showControlConfirmationSettings);
        add(controlPanel, confirmationSettings, 8);
        lynkManualMark = button("手动标记待验证按钮", this::showLynkManualMarkDialog);
        lynkManualMark.setVisibility(View.GONE);
        add(controlPanel, lynkManualMark, 8);
        voiceConfirmation = button("确认米家语音操作", () -> showVoiceConfirmation(null));
        voiceConfirmation.setActivated(true);
        add(controlPanel, voiceConfirmation, 8);
        phoneConfirmation = button("处理银河官方确认".replace("银河", app.brand.name), this::showOfficialConfirmation);
        phoneConfirmation.setActivated(true);
        add(controlPanel, phoneConfirmation, 8);
        externalControl = button("在手机控车", this::chooseExternalControl);
        externalControl.setVisibility(View.GONE);
        add(controlPanel, externalControl, 8);
        externalRefresh = button("刷新车况", () -> app.actions.refresh((state, note) -> {
            toast(note);
            updateScreen();
        }));
        externalRefresh.setVisibility(View.GONE);
        add(controlPanel, externalRefresh, 8);
        rebindWidget = button("重新绑定小组件", this::confirmRebindWidget);
        rebindWidget.setVisibility(View.GONE);
        add(controlPanel, rebindWidget, 8);
        add(screen, controlPanel, 14);

        homeFeatures = column();
        add(screen, homeFeatures, 0);
        addHomeFeature(HomeFeature.BLUETOOTH_KEY, bluetoothKeySection.buildBluetoothKeyPanel());
        addHomeFeature(HomeFeature.QUICK_TILES, quickTilesSection.buildPanel());
        addHomeFeature(HomeFeature.VOICE, voiceSection.buildVoicePanel());
        addHomeFeature(HomeFeature.WEARABLE, wearableSection.buildWearablePanel());
        addHomeFeature(HomeFeature.LOGS, runtimeLogs.buildLogsPanel());
        for (HomeFeature feature : settingsController.homeFeatureOrder()) {
            add(homeFeatures, homeFeaturePanels.get(feature), 12);
        }
        settingsController.bindHomeFeatures(homeFeatures, homeFeaturePanels);

        return homeRoot;
    }

    private void addHomeFeature(HomeFeature feature, View card) {
        homeFeaturePanels.put(feature, card);
        updateHomeFeature(feature);
    }

    private void updateHomeFeature(HomeFeature feature) {
        if (feature == HomeFeature.BLUETOOTH_KEY) {
            bluetoothKeySection.renderIfReady();
            return;
        }
        View panel = homeFeaturePanels.get(feature);
        if (panel == null) return;
        boolean controlFeature = feature == HomeFeature.QUICK_TILES || feature == HomeFeature.VOICE;
        panel.setVisibility(settingsController.showsHomeFeature(feature)
                && !(app.brand.readOnly() && controlFeature) ? View.VISIBLE : View.GONE);
    }

    private void setSettingsOpen(boolean open) {
        settingsOpen = open;
        updatePageVisibility();
        updateHomeFeature(HomeFeature.BLUETOOTH_KEY);
        updatePageBackCallback();
        if (open) {
            settingsController.updateSettingsSummary();
            settingsPage.requestApplyInsets();
        }
        themeClock.refresh();
    }

    private void setLedgerOpen(boolean open) {
        ledger.showPage(open);
        updatePageVisibility();
        updatePageBackCallback();
        themeClock.refresh();
    }

    private void onBrandCenterOpened() {
        updatePageVisibility();
        updatePageBackCallback();
        themeClock.refresh();
    }

    private void onBrandCenterClosed() {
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
    }

    private void updatePageBackCallback() {
        if (Build.VERSION.SDK_INT < 33) return;
        boolean canCloseBrand = brandCenter != null && brandCenter.pageOpen() && !app.needsBrandSelection();
        boolean nestedPage = canCloseBrand || ledger.pageOpen() || settingsOpen;
        if (nestedPage && pageBackCallback == null) {
            OnBackInvokedCallback callback = () -> {
                if (brandCenter != null && brandCenter.pageOpen() && !app.needsBrandSelection()) {
                    brandCenter.close();
                } else if (ledger.pageOpen()) {
                    setLedgerOpen(false);
                } else if (settingsOpen) {
                    setSettingsOpen(false);
                }
            };
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
            pageBackCallback = callback;
        } else if (!nestedPage && pageBackCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((OnBackInvokedCallback) pageBackCallback);
            pageBackCallback = null;
        }
    }

    private void updateScreen() {
        wearableSection.refreshStatus();
        vehicleNameText.setText(app.vehicleName());
        settingsController.updateVehicleNameSetting(app.vehicleName());
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        boolean prefersCockpit = PhoneCockpitCard.isNativeCockpitPreferred(homeDisplay);
        boolean needsConfig = card != null && app.widgets.needsConfiguration(card);
        boolean showsSetup = card != null && app.widgets.showsSetup(card);
        boolean showsUnavailable = card != null && app.widgets.showsUnavailable(card);
        boolean hasOfficialConfirm = app.actions.phoneConfirmationCard() != null;
        boolean autoRevealOfficial = card != null && PhoneCockpitCard.shouldAutoRevealOfficialWidget(
                prefersCockpit, needsConfig, showsSetup, showsUnavailable, hasOfficialConfirm);
        boolean showCockpit = card != null && !autoRevealOfficial;
        updateCockpitSwitcherBar(card != null, prefersCockpit, autoRevealOfficial, showCockpit, hasOfficialConfirm);
        showWidget(card, showCockpit);
        boolean showReadOnlySummary = card != null && app.brand.readOnly() && !showCockpit;
        readOnlyStatus.setVisibility(showReadOnlySummary ? View.VISIBLE : View.GONE);
        if (showReadOnlySummary) updateReadOnlyStatus();
        runtimeLogs.refreshWifiHintIfThresholdChanged();
        runtimeLogs.updateLogs();
        voiceSection.updateVoiceControls();
        updateHomeFeature(HomeFeature.BLUETOOTH_KEY);
        controlPanel.setVisibility(card == null || app.brand.readOnly() ? View.GONE : View.VISIBLE);
        if (card == null) {
            voiceSection.updateMiHomeCopyPage(null, Map.of());
            phoneConfirmation.setVisibility(View.GONE);
            pendingConfirmationBanner.setVisibility(View.GONE);
            boolean hasProvider = app.widgets != null && app.widgets.probe();
            String missingProviderHint = "请先安装并登录" + app.brand.appName + " App。";
            if (!hasProvider && app.brand.external() && app.brand.pack != null) {
                BrandPack.OfficialState state = app.brand.pack.officialState(getPackageManager());
                if (state.status() == BrandPack.OfficialStatus.UNRECOGNIZED) {
                    missingProviderHint = "检测到签名不符的应用，请安装官方正版" + app.brand.appName + " App。";
                } else if (state.trusted()) {
                    missingProviderHint = "未在当前" + app.brand.appName + " App 中发现对应桌面小组件。";
                }
            }
            setupStatus.setText(app.needsBrandSelection() ? "请先选择车辆品牌"
                    : app.brand.readOnly() ? (hasProvider ? "添加后读取官方卡片车况。" : missingProviderHint)
                    : hasProvider ? "授权添加后，同步卡片车况和可识别的车控按钮。" : missingProviderHint);
            addWidget.setEnabled(hasProvider && pendingBind == NO_WIDGET);
            return;
        }
        Map<CarAction, BrandAdapter.Control> controls = app.widgets.resolve();
        if (showCockpit) {
            boolean cockpitBusy = externalControlBusy || app.actions.controlPause() != ActionRouter.ControlPause.NONE;
            PhoneCockpitCard.Model cockpitModel = PhoneCockpitCard.compileModel(
                    app.brand,
                    app.vehicleName(),
                    app.widgets.read(),
                    app.wearDialSnapshot(),
                    controls,
                    app.isArmed(),
                    cockpitBusy,
                    app.actions.confirmations.switchStateCheckEnabled());
            cockpitCard.render(app, cockpitModel, controls);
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
        if (!statusOverride.isEmpty()) {
            mappingStatus.setText(statusOverride);
        }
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
        boolean armed = app.isArmed();
        boolean hasReady = controls.values().stream().anyMatch(BrandAdapter.Control::ready);
        boolean showingCockpit = cockpitStage != null && cockpitStage.isShowingCockpit();
        boolean strictRefreshStale = controls.isEmpty() && app.widgets != null && app.widgets.isStrictRefreshStale();
        String refreshTarget = showingCockpit ? "座舱卡片右上角刷新" : "下方「刷新车况」";
        if (strictRefreshStale) {
            mappingStatus.setText("车况待刷新 · 超 10 分钟");
            lynkIconStatus.setVisibility(View.VISIBLE);
            lynkIconStatus.setText("已开启控车前强制刷新 · 请点击" + refreshTarget + "更新后再控车");
        } else {
            long lynkVerified = app.brand == BrandConfig.LYNKCO
                    ? controls.values().stream().filter(control -> control.target() != null).count() : 0;
            mappingStatus.setText(app.brand == BrandConfig.LYNKCO
                    ? (lynkVerified < controls.size()
                            ? "已同步 " + lynkVerified + "/" + controls.size() + " 个功能"
                            : "已同步 " + controls.size() + " 个功能")
                    : "功能已同步 · " + controls.size() + "/" + app.brand.slots.size());
            List<String> recognized = new ArrayList<>();
            if (app.brand == BrandConfig.LYNKCO) {
                for (BrandAdapter.Control control : controls.values()) {
                    if (control.target() == null) continue;
                    LynkWidgetIcons.Kind icon = control.target().lynkIcon();
                    String item = icon != null ? icon.label()
                            : (!control.target().lockState().isEmpty() ? control.target().lockState() + "（已标记）" : "");
                    if (!item.isEmpty() && !recognized.contains(item)) recognized.add(item);
                }
            }
            if (app.brand.recognizedIconsOnly()) {
                for (String slot : app.brand.slots) {
                    String label = "待识别";
                    for (var entry : controls.entrySet()) {
                        var target = entry.getValue().target();
                        if (target != null && slot.equals(target.slot())) {
                            String actionLabel = app.brand.controls != null && app.brand.controls.isIconButtons()
                                    ? app.brand.controls.actionLabels().getOrDefault(entry.getKey(), entry.getKey().label)
                                    : entry.getKey().label;
                            label = actionLabel + (entry.getValue().ready() ? "" : "（待确认）");
                            break;
                        }
                    }
                    recognized.add((recognized.size() + 1) + " " + label);
                }
            }
            lynkIconStatus.setVisibility(recognized.isEmpty() ? View.GONE : View.VISIBLE);
            if (!recognized.isEmpty()) lynkIconStatus.setText("自动识别 · " + String.join("、", recognized));
        }
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        boolean hasSystemConfigure = card != null && app.widgets.hasSystemConfigure(card);
        boolean canConfigure = card != null && app.widgets.canConfigure(card);
        boolean needsConfig = card != null && app.widgets.needsConfiguration(card);
        String setupHint = WidgetConfigurationPolicy.setupHint(needsConfig, app.brand.appName);
        String armedHint = !app.brand.externalControl() ? "车控已授权 · 可用米家语音或穿戴端控车"
                : "车控已授权 · 按授权确认设置执行（默认均需确认）";
        String staleControlHint = "车况已超过 10 分钟 · 请先点击" + refreshTarget + "更新车况";
        boolean compactControl = armed
                && app.actions.confirmations.pendingMiHome() == null
                && app.actions.phoneConfirmationCard() == null;
        controlStatus.setVisibility(compactControl ? View.GONE : View.VISIBLE);
        controlStatus.setText(armed ? armedHint
                : strictRefreshStale ? staleControlHint
                : hasReady ? "车控未授权 · 点击下方允许后即可控车" : setupHint);
        boolean idleForControl = !externalControlBusy && app.actions.controlPause() == ActionRouter.ControlPause.NONE;
        boolean showConfigure = WidgetConfigurationPolicy.showsConfigureButton(
                armed, hasReady, hasSystemConfigure, canConfigure);
        configureWidget.setVisibility(showConfigure ? View.VISIBLE : View.GONE);
        configureWidget.setActivated(needsConfig);
        configureWidget.setEnabled(idleForControl);
        LinearLayout.LayoutParams liveBounds = (LinearLayout.LayoutParams) liveControl.getLayoutParams();
        int desiredTop = dp(showConfigure ? 8 : 12);
        if (liveBounds != null && liveBounds.topMargin != desiredTop) {
            liveBounds.topMargin = desiredTop;
            liveControl.setLayoutParams(liveBounds);
        }
        externalRefresh.setVisibility(app.brand.externalControl() && !showingCockpit ? View.VISIBLE : View.GONE);
        externalRefresh.setEnabled(idleForControl);
        externalControl.setVisibility(app.brand.externalControl() && armed && !showingCockpit ? View.VISIBLE : View.GONE);
        externalControl.setEnabled(hasReady && idleForControl);
        rebindWidget.setVisibility(WidgetConfigurationPolicy.showsRebindButton(armed, hasReady) ? View.VISIBLE : View.GONE);
        rebindWidget.setEnabled(idleForControl);
        liveControl.setText(armed ? "关闭车控" : "允许车控");
        liveControl.setActivated(!armed);
        liveControl.setEnabled(armed || hasReady);
        confirmationSettings.setEnabled(strictRefreshStale
                || controls.values().stream().anyMatch(control -> control.target() != null));
        boolean showLynkMark = app.brand == BrandConfig.LYNKCO && hasMarkableLynkSlot();
        lynkManualMark.setVisibility(showLynkMark ? View.VISIBLE : View.GONE);
        voiceConfirmation.setVisibility(app.actions.confirmations.pendingMiHome() != null ? View.VISIBLE : View.GONE);
        phoneConfirmation.setVisibility(app.actions.phoneConfirmationCard() != null ? View.VISIBLE : View.GONE);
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
        var controls = app.widgets.resolve().entrySet().stream().filter(entry -> entry.getValue().ready()).collect(Collectors.toList());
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

    private void showControlConfirmationSettings() {
        List<Map.Entry<CarAction, BrandAdapter.Control>> controls = new ArrayList<>(app.widgets.resolve().entrySet());
        controls.removeIf(entry -> entry.getValue().target() == null);
        if (controls.isEmpty()) return;
        boolean hasVoice = controls.stream().anyMatch(entry -> app.actions.hasVoiceCommand(entry.getKey(), entry.getValue().target()));
        int switchWidth = dp(70);
        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout fields = column();
        fields.setPadding(dp(20), 0, dp(20), dp(10));
        scroll.addView(fields, new ScrollView.LayoutParams(-1, -2));
        LinearLayout heading = row();
        heading.addView(text("动作", 13, MUTED, true), new LinearLayout.LayoutParams(0, -2, 1));
        addConfirmationColumn(heading, "穿戴确认", switchWidth);
        if (hasVoice) addConfirmationColumn(heading, "米家确认", switchWidth);
        add(fields, heading, 0);

        List<ConfirmationDraft> drafts = new ArrayList<>();
        for (var entry : controls) {
            CarAction action = entry.getKey();
            BrandAdapter.Target target = entry.getValue().target();
            String label = confirmationLabel(action, target);
            ConfirmationCoordinator.Settings initial = app.actions.confirmations.confirmationSettings(action, target);
            LinearLayout line = row();
            line.addView(text(label, 15, INK, false), new LinearLayout.LayoutParams(0, -2, 1));
            Switch wearable = addConfirmationSwitch(line, label + "穿戴确认", initial.wearable(), switchWidth);
            Switch voice = null;
            if (app.actions.hasVoiceCommand(action, target)) {
                voice = addConfirmationSwitch(line, label + "米家确认", initial.voice(), switchWidth);
            } else if (hasVoice) {
                TextView unavailable = text("—", 13, MUTED, false);
                unavailable.setGravity(Gravity.CENTER);
                unavailable.setContentDescription(label + "不支持米家语音");
                line.addView(unavailable, new LinearLayout.LayoutParams(switchWidth, dp(48)));
            }
            drafts.add(new ConfirmationDraft(action, target, initial, wearable, voice));
            add(fields, line, 0);
        }
        Switch strictRefresh = null;
        if (app.brand.externalControl()) {
            LinearLayout refreshRow = row();
            refreshRow.addView(text("控车前强制刷新", 15, INK, false), new LinearLayout.LayoutParams(0, -2, 1));
            strictRefresh = addConfirmationSwitch(refreshRow, "控车前强制刷新",
                    app.actions.confirmations.strictRefreshEnabled(), switchWidth);
            add(fields, refreshRow, 8);
            String refreshHint = app.brand.ownerButtons != null
                    ? "默认关闭（与银河一致即点即发、不因超 10 分钟未刷新隐藏按钮）；开启后仅在最近 10 分钟内有新车况时允许控车。"
                    : "默认关闭（与银河一致即点即发、不卡 10 分钟车况时效）；开启后控车前先尝试刷新小组件（10 分钟内有效车况可在超时后兜底放行）。";
            add(fields, text(refreshHint, 13, MUTED, false), 2);
        }
        Switch switchStateCheck = null;
        if (!app.brand.readOnly()) {
            LinearLayout directionRow = row();
            directionRow.addView(text("开关状态确认", 15, INK, false), new LinearLayout.LayoutParams(0, -2, 1));
            switchStateCheck = addConfirmationSwitch(directionRow, "开关状态确认",
                    app.actions.confirmations.switchStateCheckEnabled(), switchWidth);
            add(fields, directionRow, 8);
            add(fields, text("覆盖米家语音、快捷磁贴、手表/手环与蓝牙钥匙：关闭后不因方向缺失或车况滞后拦截/等待刷新（蓝牙钥匙在独立解锁、卡片已处待解锁或确认离车后免等待直解）。",
                    13, MUTED, false), 2);
        }
        Switch foregroundLaunch = null;
        if (app.brand.controls != null) {
            LinearLayout launchRow = row();
            launchRow.addView(text("允许跳转官方 App 执行", 15, INK, false), new LinearLayout.LayoutParams(0, -2, 1));
            foregroundLaunch = addConfirmationSwitch(launchRow, "允许跳转官方 App 执行",
                    app.actions.confirmations.foregroundLaunchEnabled(), switchWidth);
            add(fields, launchRow, 8);
            add(fields, text(ForegroundLaunchPolicy.settingsHint(
                    app.brand.controls.foregroundLaunch(), app.brand.appName),
                    13, MUTED, false), 2);
            boolean overlayGranted = ForegroundLaunchPolicy.canDrawOverlays(this);
            TextView overlayStatus = text(
                    ForegroundLaunchPolicy.overlayPermissionStatusCopy(overlayGranted, app.brand.appName),
                    13, MUTED, false);
            add(fields, overlayStatus, 4);
            Button overlayButton = button("去开启悬浮窗 / 后台弹出界面权限",
                    () -> ForegroundLaunchPolicy.openOverlayPermissionSettings(this, this::toast));
            add(fields, overlayButton, 6);
            Switch launchToggleRef = foregroundLaunch;
            boolean brandRequiresJump = app.brand.controls.foregroundLaunch();
            Runnable syncOverlayRow = () -> {
                boolean relevant = brandRequiresJump || launchToggleRef.isChecked();
                boolean grantedNow = ForegroundLaunchPolicy.canDrawOverlays(this);
                overlayStatus.setText(ForegroundLaunchPolicy.overlayPermissionStatusCopy(grantedNow, app.brand.appName));
                overlayStatus.setVisibility(relevant ? View.VISIBLE : View.GONE);
                overlayButton.setVisibility(relevant && !grantedNow ? View.VISIBLE : View.GONE);
            };
            syncOverlayRow.run();
            foregroundLaunch.setOnCheckedChangeListener((buttonView, isChecked) -> syncOverlayRow.run());
        }
        Switch finalStrictRefresh = strictRefresh;
        Switch finalSwitchStateCheck = switchStateCheck;
        Switch finalForegroundLaunch = foregroundLaunch;
        Button seamlessAll = button("一键设为无感直控（免二次确认 / 免强制刷新）", () -> {
            for (ConfirmationDraft draft : drafts) {
                draft.wearable().setChecked(false);
                if (draft.voice() != null) draft.voice().setChecked(false);
            }
            if (finalStrictRefresh != null) finalStrictRefresh.setChecked(false);
            toast("已全部切为无感直控，点「保存」生效");
        });
        add(fields, seamlessAll, 8);
        if (app.brand.ownerButtons != null) {
            add(fields, text("默认免米家语音确认、免控车前强制刷新，寻车免穿戴确认；关闭其余穿戴确认后可一键直发，请核对官方小组件当前绑定车辆和按钮动作（车窗按钮执行切换）。",
                    13, MUTED, false), 4);
        } else if (app.brand.controls != null) {
            boolean iconButtons = app.brand.controls.isIconButtons();
            add(fields, text("默认免米家语音确认、免控车前强制刷新，指令将直接转交"
                    + app.brand.appName + "小组件执行（是否先刷新车况及核对开关状态，按上方开关执行）。"
                    + (iconButtons ? "" : "理想车锁、车窗、尾门和授权驾驶会在 3 秒内自动完成官方卡片第二次点击校验。"),
                    13, MUTED, false), 4);
        }
        if (hasVoice) add(fields, text("米家语音默认直控；如需二次确认可开启对应动作的米家确认（在手机通知或车控授权中确认，30 秒内有效）。",
                13, MUTED, false), 4);
        dialogs.builder().setTitle("授权确认").setView(scroll).setNegativeButton("取消", null)
                .setPositiveButton("保存", (dialog, which) -> saveConfirmationSettings(
                        drafts, finalStrictRefresh, finalSwitchStateCheck, finalForegroundLaunch)).show();
    }

    private String confirmationLabel(CarAction action, BrandAdapter.Target target) {
        if (app.brand != BrandConfig.LYNKCO) return action.label;
        if (target.isLynkLock()) return "车锁";
        if (target.isLynkWindow()) return "车窗";
        String label = target.lynkShortLabel();
        return label.isEmpty() ? action.label : label;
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
                                     ConfirmationCoordinator.Settings initial, Switch wearable, Switch voice) {}

    private void saveConfirmationSettings(List<ConfirmationDraft> drafts, Switch strictRefresh,
                                          Switch switchStateCheck, Switch foregroundLaunch) {
        List<ConfirmationCoordinator.Change> changes = new ArrayList<>();
        boolean enabledVoice = false;
        for (ConfirmationDraft draft : drafts) {
            boolean voice = draft.voice() == null ? draft.initial().voice() : draft.voice().isChecked();
            var settings = new ConfirmationCoordinator.Settings(draft.wearable().isChecked(), voice);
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
        }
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
                .setMessage(AppNotices.FREE_NOTICE_MESSAGE)
                .setPositiveButton(AppNotices.FREE_NOTICE_CONFIRM,
                        (dialog, which) -> AppNotices.markFreeNoticeShown(noticePrefs))
                .setOnCancelListener(dialog -> AppNotices.markFreeNoticeShown(noticePrefs))
                .create();
        freeNoticeDialog.setOnDismissListener(dialog -> freeNoticeDialog = null);
        freeNoticeDialog.show();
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
        if (request == GalaxyUnlockProfileDialogs.LOCATION_REQUEST) {
            bluetoothKeySection.onLocationPermissionResult();
            return;
        }
        if (request == GALAXY_PROXIMITY_REQUEST) {
            bluetoothKeySection.onProximityPermissionResult(permissions, grants);
            return;
        }
        if (request == BLUEOS_BLUETOOTH_REQUEST) {
            wearableSection.onBlueOsPermissionResult();
            return;
        }
        if (request == BLUETOOTH_REQUEST) {
            wearableSection.onBluetoothPermissionResult();
        }
    }

    private void toggleControl() {
        if (app.isArmed()) {
            app.disarm();
            return;
        }
        String intro = app.brand.ownerButtons != null
                ? "请确认官方小组件当前绑定车辆。穿戴和米家语音默认均需确认，可在「授权确认」中按动作及校验策略调整。"
                : app.brand.controls != null
                ? "请确认官方小组件选中目标车辆。穿戴和米家语音默认均需确认，可在「授权确认」中按动作及校验策略调整"
                        + (app.brand.controls.isIconButtons() ? "。" : "，授权驾驶可能启动车辆。")
                : "请确认当前卡片选中目标车辆，且映射按钮与" + app.brand.name + "小组件配置一致。穿戴和米家语音会按各动作的授权确认选项触发对应的官方按钮。"
                        + (app.brand == BrandConfig.LYNKCO ? "领克语音无需穿戴设备。切换车锁、车窗或后备箱会点击对应的官方按钮，由车主判断当前状态。与本次动作匹配的官方弹窗可由伴侣提交。" : "");
        String disclaimerBrand = app.brand.external() ? app.brand.name : "吉利汽车";
        dialogs.builder()
                .setTitle("允许车控")
                .setMessage(intro
                        + "\n\n安全与免责提示：本工具为独立开源项目，与" + disclaimerBrand + "及小米无官方关联。远程控车存在通信与刷新延迟，车辆实际状态以" + app.brand.appName + " App 为准；"
                        + "请谨慎设置米家触发口令；如搭配穿戴设备使用，请开启锁屏密码，离车或非本人佩戴时及时关闭车控授权。")
                .setNegativeButton("取消", null)
                .setPositiveButton("已知晓并允许", (dialog, which) -> app.arm())
                .show();
    }

    private void bindWidget() {
        try {
            app.disarm();
            pendingBind = app.widgets.allocate(this);
            GalaxyWidgets.Card bound = pendingBind == NO_WIDGET && app.widgets != null
                    ? app.widgets.primary() : null;
            if (bound != null && WidgetConfigurationPolicy.shouldAutoConfigureOnBind(
                    true, app.widgets.hasSystemConfigure(bound))) {
                launchWidgetConfiguration();
            }
            updateScreen();
        } catch (RuntimeException unavailable) {
            toast("当前系统未能打开小组件授权页面");
        }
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
                    .setMessage("重新配置小组件会先关闭当前车控授权，配置完成后请核对车辆与按钮并重新开启。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("继续配置", (dialog, which) -> {
                        app.disarm();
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
        app.disarm();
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
                    app.disarm();
                    app.widgets.remove(card.id);
                    bindWidget();
                })
                .show();
    }

    void openProbeSandbox() {
        if (probeSandbox != null) probeSandbox.openProbeSandbox();
    }

    void bindActiveBrandWidgetFromSettings() {
        setSettingsOpen(false);
        bindWidget();
    }

    @Override protected void onActivityResult(int request, int resultCode, Intent data) {
        super.onActivityResult(request, resultCode, data);
        if (probeSandbox != null && probeSandbox.onActivityResult(request, resultCode, data)) return;
        if (wearableSection != null && wearableSection.onActivityResult(request, resultCode, data)) return;
        if (ledger.onActivityResult(request, resultCode, data)) return;
        if (request == IMPORT_BRAND_PACK_REQUEST) {
            if (brandCenter != null) brandCenter.handleLocalImportResult(resultCode, data);
            else if (app.needsBrandSelection()) chooseBrand();
        } else if (request == GalaxyWidgets.BIND_REQUEST && pendingBind != NO_WIDGET) {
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
        } else if (request == GalaxyWidgets.CONFIGURE_REQUEST) {
            if (app.widgets != null) app.widgets.onConfigureActivityResult(resultCode);
            updateScreen();
        } else if (request == EXPORT_DIAGNOSTICS_REQUEST) {
            runtimeLogs.handleExportResult(resultCode, data);
        }
    }

    private LinearLayout buildCockpitSwitcherBar() {
        LinearLayout bar = row();
        cockpitModeNativeBtn = buildCockpitModePill("原生座舱", () -> selectCockpitMode(true));
        bar.addView(cockpitModeNativeBtn, new LinearLayout.LayoutParams(-2, dp(32)));

        cockpitModeOfficialBtn = buildCockpitModePill("官方原卡", () -> selectCockpitMode(false));
        LinearLayout.LayoutParams officialLp = new LinearLayout.LayoutParams(-2, dp(32));
        officialLp.setMarginStart(dp(6));
        bar.addView(cockpitModeOfficialBtn, officialLp);

        cockpitAutoRevealTag = text("", 11, 0xffffbd69, true);
        cockpitAutoRevealTag.setSingleLine(true);
        cockpitAutoRevealTag.setPadding(dp(7), dp(3), dp(7), dp(3));
        themeStyles.bind(cockpitAutoRevealTag, (view, palette) -> {
            boolean day = palette == ThemeStyles.DAY;
            view.setBackground(rounded(day ? 0xffffe3bd : 0xff492810, 9));
            ((TextView) view).setTextColor(day ? 0xff8d4b13 : 0xffffbd69);
        });
        cockpitAutoRevealTag.setVisibility(View.GONE);
        LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(-2, -2);
        tagLp.setMarginStart(dp(6));
        bar.addView(cockpitAutoRevealTag, tagLp);

        View spacer = new View(this);
        bar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        Button customizeBtn = buildCockpitModePill("定制外观",
                () -> wearableSection.openWearDialStudio(this::updateScreen));
        bar.addView(customizeBtn, new LinearLayout.LayoutParams(-2, dp(32)));
        return bar;
    }

    private Button buildCockpitModePill(String title, Runnable clicked) {
        Button pill = button(title, clicked);
        pill.setTextSize(12f);
        pill.setMinHeight(dp(32));
        pill.setMinimumHeight(dp(32));
        pill.setPadding(dp(11), dp(3), dp(11), dp(3));
        return pill;
    }

    private void updateCockpitSwitcherBar(
            boolean hasCard,
            boolean prefersCockpit,
            boolean autoRevealOfficial,
            boolean showingCockpit,
            boolean hasOfficialConfirm) {
        if (cockpitSwitcherBar == null) return;
        cockpitSwitcherBar.setVisibility(hasCard ? View.VISIBLE : View.GONE);
        if (!hasCard) return;
        cockpitModeNativeBtn.setActivated(showingCockpit);
        cockpitModeOfficialBtn.setActivated(!showingCockpit);
        if (prefersCockpit && autoRevealOfficial) {
            cockpitAutoRevealTag.setText(hasOfficialConfirm ? "待确认原卡" : "待配置原卡");
            cockpitAutoRevealTag.setVisibility(View.VISIBLE);
        } else {
            cockpitAutoRevealTag.setVisibility(View.GONE);
        }
    }

    private void selectCockpitMode(boolean wantCockpit) {
        PhoneCockpitCard.setNativeCockpitPreferred(homeDisplay, wantCockpit);
        if (wantCockpit && app.widgets != null) {
            GalaxyWidgets.Card card = app.widgets.primary();
            if (card != null && PhoneCockpitCard.shouldAutoRevealOfficialWidget(
                    true,
                    app.widgets.needsConfiguration(card),
                    app.widgets.showsSetup(card),
                    app.widgets.showsUnavailable(card),
                    app.actions.phoneConfirmationCard() != null)) {
                toast("请先在下方官方小组件完成登录、选车或确认操作，就绪后自动切回原生座舱");
            }
        }
        updateScreen();
    }

    private void refreshCockpitReading() {
        if (externalControlBusy || app.actions.controlPause() != ActionRouter.ControlPause.NONE) {
            toast("正在执行车控或等待确认，请稍候");
            return;
        }
        app.actions.refresh((state, note) -> {
            toast(note);
            updateScreen();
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
                toggleControl();
            } else {
                toast("请先配置" + app.brand.name + "官方小组件并开启允许车控");
            }
            return;
        }
        BrandAdapter.Control selected = live.get(tile.slotAction());
        boolean stateCheck = app.actions.confirmations.switchStateCheckEnabled();
        boolean usable = selected != null && selected.target() != null
                && (selected.ready() || (!stateCheck && GarageApp.isDirectionUnknownBlock(selected)));
        if (!usable) {
            toast(tile.blockedReason().isEmpty() ? "该车控按钮当前不可用，请刷新车况" : tile.blockedReason());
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

    private void showWidget(GalaxyWidgets.Card card, boolean showCockpit) {
        int targetHeight = dp(app.brand.heightDp);
        cockpitStage.updateStageState(card != null, targetHeight, showCockpit);
        lynkSample.setVisibility(card != null && !showCockpit && app.brand == BrandConfig.LYNKCO
                ? View.VISIBLE : View.GONE);
        setupPanel.setVisibility(card == null ? View.VISIBLE : View.GONE);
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
}
