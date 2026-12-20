package com.otrong.carcontrol.phone;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.StatusBarManager;
import android.appwidget.AppWidgetManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.ViewOutlineProvider;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CheckedTextView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Switch;
import android.widget.Toast;
import com.otrong.carcontrol.appearance.OnlineTheme;
import com.otrong.carcontrol.appearance.ThemeArtwork;
import com.otrong.carcontrol.appearance.ThemeFiles;
import com.otrong.carcontrol.appearance.LauncherIcons;
import com.otrong.carcontrol.appearance.ThemeClock;
import com.otrong.carcontrol.appearance.ThemeConfig;
import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeEditor;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.phone.MiHomeVoiceStatus.TestEntry;

import java.text.SimpleDateFormat;
import java.time.ZonedDateTime;
import java.util.Date;
import java.util.Locale;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

public final class MainActivity extends Activity {
    static final String SHOW_CONFIRMATION = "com.garage.bandcontrol.SHOW_CONFIRMATION";
    static final String SHOW_VOICE_CONFIRMATION = "com.garage.bandcontrol.SHOW_VOICE_CONFIRMATION";
    static final String SHOW_OPPO_CONFIRMATION = "com.otrong.carcontrol.phone.SHOW_OPPO_CONFIRMATION";
    private static final int BG = Color.rgb(16, 22, 27);
    private static final int PANEL = Color.rgb(25, 35, 43);
    private static final int CONTROL = Color.rgb(35, 49, 59);
    private static final int PRIMARY_CONTROL = Color.rgb(32, 61, 56);
    private static final int INK = Color.rgb(239, 246, 247);
    private static final int MUTED = Color.rgb(164, 183, 189);
    private static final int MINT = Color.rgb(154, 232, 206);
    private static final int BLUETOOTH_REQUEST = 73;
    private static final int VOICE_NOTIFICATIONS_REQUEST = 74;
    private static final int GALAXY_PROXIMITY_REQUEST = 76;
    private static final long VOICE_LISTENER_CONNECT_TIMEOUT_MS = 3_000;
    private static final long GALAXY_KEY_RETURN_TIMEOUT_MS = 120_000;
    private static final long GALAXY_KEY_RECHECK_DELAY_MS = 800;
    private static final String BIND_ID = "pendingWidgetId";
    private static final String SETTINGS_OPEN = "settingsOpen";
    private static final String HOME_FEATURE_ORDER = "order";
    private static final String HOME_LEDGER_VISIBLE = "ledger";
    private static final String GALAXY_KEY_INFO_COLLAPSED = "galaxyKeyInfoCollapsed";
    private static final String LYNK_KEY_INFO_COLLAPSED = "lynkKeyInfoCollapsed";
    private static final String DEFAULT_LAUNCHER_ALIAS = "com.garage.bandcontrol.MainActivity";
    private static final int NO_WIDGET = AppWidgetManager.INVALID_APPWIDGET_ID;
    private static final int IMPORT_BRAND_PACK_REQUEST = 4024;
    private static final int EXPORT_DIAGNOSTICS_REQUEST = 4021;
    private static final int LOG_VIEW_HEIGHT_DP = 220;
    private static final int[][] BUTTON_STATES = {{-android.R.attr.state_enabled}, {android.R.attr.state_activated}, {}};

    private enum HomeFeature {
        BLUETOOTH_KEY("bluetooth_key", "蓝牙钥匙"),
        QUICK_TILES("quick_tiles", "控制中心快捷开关"),
        VOICE("voice", "语音助手"),
        WEARABLE("wearable", "穿戴设备"),
        LOGS("logs", "运行日志");

        final String key;
        final String label;

        HomeFeature(String key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    private GarageApp app;
    private BrandCenterUi brandCenter;
    private WidgetProbeSandbox probeSandbox;
    private SharedPreferences homeDisplay;
    private List<HomeFeature> homeFeatureOrder;
    private LinearLayout homeFeatures;
    private ReorderableRows homeFeatureSettings;
    private final Map<HomeFeature, View> homeFeaturePanels = new EnumMap<>(HomeFeature.class);
    private int pendingBind = NO_WIDGET;
    private GalaxyWidgets.Card shownWidget;
    private FrameLayout widgetContainer;
    private Button lynkSample;
    private LinearLayout setupPanel;
    private TextView vehicleNameText;
    private TextView homeBrand;
    private View settingsPage;
    private boolean settingsOpen;
    private LedgerScreen ledger;
    private Runnable ledgerSpacing;
    private TextView brandSetting;
    private TextView vehicleNameSetting;
    private TextView widgetManageSetting;
    private TextView phoneThemeSetting;
    private TextView launcherIconSetting;
    private Object pageBackCallback;
    private Switch hideFromRecentsSwitch;
    private TextView lockGuideStatus;
    private TextView setupStatus;
    private TextView readOnlyStatus;
    private TextView controlStatus;
    private TextView linkStatus;
    private TextView connectedDevices;
    private ScrollView logScroll;
    private LinearLayout logRows;
    private final NetworkSuppressionGate screenWifi = new NetworkSuppressionGate();
    private int shownWifiThreshold;
    private TextView weakWifiAction;
    private TextView weakWifiBanner;
    private TextView pendingConfirmationBanner;
    private String renderedLogs = "";
    private LinearLayout controlPanel;
    private TextView mappingStatus;
    private TextView lynkIconStatus;
    private TextView batteryStatus;
    private TextView voiceStatus;
    private TextView voiceNotificationWarning;
    private Button voiceNotificationAccess;
    private Button voiceSetup;
    private MiHomeCopyPage miHomeCopyPage;
    private final Runnable refreshVoiceTest = this::updateMiHomeVoiceStatus;

    private record MiHomeCopyPage(BrandConfig brand, AlertDialog dialog, TextView summary,
                                  List<MiHomeCommandList.Row> rows, ArrayAdapter<MiHomeCommandList.Row> adapter) {}
    private final Runnable checkVoiceListener = this::updateMiHomeVoiceStatus;
    private long voiceListenerConnectDeadline;
    private LinearLayout keyPanel;
    private boolean visitingKeyFromNotification;
    private Runnable renderKeyPanel;
    private boolean renderingKeySwitches;
    private record LynkBindingReview(String previous, LynkKeyAutomation.ReviewedWidget card,
                                     LynkKeyAutomation.Run run, long expiresAt) {}
    private LynkBindingReview pendingLynkReturn;
    private GalaxyKeyBindingReturn pendingGalaxyKeyReturn;
    private GalaxyUnlockProfileDialogs unlockProfileDialogs;
    private Runnable afterGalaxyPermissions;
    private boolean galaxyPermissionsGranted;
    private boolean resumed;
    private Button oppoTrial;
    private Button oppoConfirmation;
    private Button connection;
    private Button authorize;
    private Button addWidget;
    private Button configureWidget;
    private Button rebindWidget;
    private Button liveControl;
    private Button phoneConfirmation;
    private Button externalControl;
    private Button externalRefresh;
    private boolean externalControlBusy;
    private Switch voiceToggle;
    private AlertDialog officialDialog;
    private AlertDialog voiceConfirmationDialog;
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
    private FrameLayout themePreview;
    private TextView wearableThemeSyncStatus;
    private Button retryWearableTheme;
    private GradientDrawable themePreviewBackground;
    private ImageView themeImage;
    private View themePreviewShade;
    private TextView themeTitle;
    private TextView themeSummary;
    private Button bandDisplayButton;
    private Button autoExitButton;
    private Switch hapticsToggle;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        app = (GarageApp) getApplication();
        homeDisplay = getSharedPreferences("home_display", MODE_PRIVATE);
        homeFeatureOrder = readHomeFeatureOrder();
        if (state != null) {
            pendingBind = state.getInt(BIND_ID, NO_WIDGET);
            if (app.widgets != null) app.widgets.restoreConfigureState(state);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().setStatusBarContrastEnforced(false);
            getWindow().setNavigationBarContrastEnforced(false);
        }
        ledger = new LedgerScreen(this, themeStyles, dialogs, () -> setLedgerOpen(true), () -> setLedgerOpen(false));
        brandCenter = new BrandCenterUi(this, app, themeStyles, dialogs,
                this::onBrandCenterOpened, this::onBrandCenterClosed);
        probeSandbox = new WidgetProbeSandbox(this, app, dialogs);
        FrameLayout content = new FrameLayout(this);
        content.addView(buildScreen());
        settingsPage = buildSettingsScreen();
        settingsPage.setVisibility(View.GONE);
        content.addView(settingsPage, new FrameLayout.LayoutParams(-1, -1));
        content.addView(ledger.page(), new FrameLayout.LayoutParams(-1, -1));
        content.addView(brandCenter.page(), new FrameLayout.LayoutParams(-1, -1));
        setContentView(content);
        themeClock = new ThemeClock(this, List.of(app::phoneTheme, app::wearableTheme), this::renderThemes);
        if (state != null && state.getBoolean(SETTINGS_OPEN)) setSettingsOpen(true);
        if (ledger.restoreState(state)) setLedgerOpen(true);
        boolean restoredBrandCenter = brandCenter.restoreState(state);
        if ((restoredBrandCenter || app.needsBrandSelection()) && !BrandCenterUi.hasImportLink(getIntent())) {
            chooseBrand();
        }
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
            java.io.File cached = BrandIcons.verifiedCached(this, brand.pack);
            if (cached != null) {
                android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeFile(cached.getAbsolutePath());
                if (bitmap != null) return new android.graphics.drawable.BitmapDrawable(getResources(), bitmap);
            }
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
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(size, size,
                android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(bitmap);
        android.graphics.Paint background = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        background.setColor(android.graphics.Color.rgb(42, 52, 64));
        float radius = size * 0.22f;
        canvas.drawRoundRect(0, 0, size, size, radius, radius, background);
        android.graphics.Paint text = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        text.setColor(android.graphics.Color.WHITE);
        text.setTextAlign(android.graphics.Paint.Align.CENTER);
        text.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        text.setTextSize(size * 0.46f);
        String initial = name == null || name.isBlank() ? "车" : name.substring(0, 1);
        android.graphics.Paint.FontMetrics metrics = text.getFontMetrics();
        canvas.drawText(initial, size / 2f, size / 2f - (metrics.ascent + metrics.descent) / 2f, text);
        return new android.graphics.drawable.BitmapDrawable(getResources(), bitmap);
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
        screenWifi.start(this, () -> runOnUiThread(this::refreshWifiHint));
        refreshWifiHint();
        ledger.refresh();
        updateHomeFeature(HomeFeature.BLUETOOTH_KEY);
        app.syncNotificationListener();
        showBrandIcon(homeBrand, app.brand, 22);
        updateSettingsSummary();
        applyRecentTaskVisibility(app.hideFromRecents());
        updateVoiceControls();
        if (miHomeCopyPage != null) {
            updateMiHomeCopyPage(app.widgets.primary(), app.widgets.resolve());
        }
        OppoVoiceShortcut.sync(this, app.oppoEnabled());
        Intent entry = getIntent();
        if (entry != null && GalaxyLiveIsland.OPEN.equals(entry.getAction())) {
            entry.setAction(null);
            if (app.brand == BrandConfig.GALAXY || app.brand == BrandConfig.LYNKCO) {
                visitingKeyFromNotification = true;
                updateHomeFeature(HomeFeature.BLUETOOTH_KEY);
                if (brandCenter != null && brandCenter.pageOpen() && !app.needsBrandSelection()) {
                    brandCenter.close();
                }
                if (ledger.pageOpen()) setLedgerOpen(false);
                setSettingsOpen(false);
                keyPanel.post(() -> keyPanel.requestRectangleOnScreen(
                        new Rect(0, 0, keyPanel.getWidth(), dp(96)), true));
            }
        }
        handleConfirmationIntent(entry);
        if (brandCenter != null && entry != null) brandCenter.handleDeepLink(entry);
        if (app.wearServiceEnabled() && !app.hasService()) app.tryResumeWearCommunication();
        app.tryResumeKeyMonitoring();
        continueGalaxyPermissionAction();
        resumeGalaxyKeyBinding();
        resumeLynkKeyBinding();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleConfirmationIntent(intent);
        if (brandCenter != null) brandCenter.handleDeepLink(intent);
    }

    @Override protected void onPause() {
        resumed = false;
        if (app.widgets != null) app.widgets.onHostPaused();
        if (probeSandbox != null) probeSandbox.onHostPaused();
        screenWifi.stop(this);
        resetVoiceListenerCheck();
        super.onPause();
    }

    @Override protected void onStop() {
        visitingKeyFromNotification = false;
        themeClock.stop();
        voiceStatus.removeCallbacks(refreshVoiceTest);
        app.setScreen(false, null);
        super.onStop();
    }

    @Override protected void onDestroy() {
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
                    dp(showsHomeLedger() ? 84 : 24) + navigation);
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
        themeStyles.bind(homeBrand, (view, palette) -> applyButtonBackground(view, palette, true));
        homeBrand.setOnClickListener(view -> chooseBrand());
        LinearLayout.LayoutParams brandBounds = new LinearLayout.LayoutParams(-2, dp(48));
        brandBounds.setMarginStart(dp(6));
        vehicleHeader.addView(homeBrand, brandBounds);

        addHeaderIcon(vehicleHeader, R.drawable.ic_settings, "设置", () -> setSettingsOpen(true), true);
        add(screen, vehicleHeader, 0);

        widgetContainer = new FrameLayout(this);
        widgetContainer.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(20));
            }
        });
        widgetContainer.setClipToOutline(true);
        LinearLayout.LayoutParams widgetBounds = new LinearLayout.LayoutParams(-1, dp(app.brand.heightDp));
        widgetBounds.topMargin = dp(10);
        screen.addView(widgetContainer, widgetBounds);
        readOnlyStatus = text("", 16, INK, false);
        readOnlyStatus.setVisibility(View.GONE);
        add(screen, readOnlyStatus, 12);

        weakWifiBanner = text("当前 Wi-Fi 弱或不可用 · 点击切换网络", 13, INK, false);
        weakWifiBanner.setPadding(dp(12), dp(9), dp(12), dp(9));
        bindSurface(weakWifiBanner, CONTROL, 12);
        weakWifiBanner.setOnClickListener(view -> openWifiPanel());
        weakWifiBanner.setVisibility(View.GONE);
        add(screen, weakWifiBanner, 8);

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
        ledger.setEnabled(showsHomeLedger());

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
        keyPanel = buildBluetoothKeyPanel();
        addHomeFeature(HomeFeature.BLUETOOTH_KEY, keyPanel);
        addHomeFeature(HomeFeature.QUICK_TILES, buildQuickTilesPanel());

        LinearLayout voicePanel = panel();
        LinearLayout voiceHeader = row();
        voiceHeader.addView(text("语音助手", 18, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        voiceToggle = styledSwitch("米家语音");
        voiceToggle.setOnCheckedChangeListener((button, checked) -> {
            if (checked != app.voiceEnabled()) app.setVoiceEnabled(checked);
        });
        voiceHeader.addView(voiceToggle);
        add(voicePanel, voiceHeader, 0);
        voiceStatus = text("", 13, MUTED, false);
        add(voicePanel, voiceStatus, 4);
        voiceNotificationWarning = text("", 14, 0xffffbd69, true);
        themeStyles.bind(voiceNotificationWarning, (view, palette) ->
                view.setBackground(rounded(palette == ThemeStyles.DAY ? 0xffffe0b3 : 0xff492810, 10)));
        voiceNotificationWarning.setPadding(dp(12), dp(10), dp(12), dp(10));
        voiceNotificationWarning.setVisibility(View.GONE);
        voiceNotificationWarning.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(voicePanel, voiceNotificationWarning, 8);
        LinearLayout voiceActions = row();
        voiceNotificationAccess = button("通知使用权", this::openNotificationAccess);
        voiceActions.addView(voiceNotificationAccess, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams accessBounds = new LinearLayout.LayoutParams(0, -2, 1);
        accessBounds.setMarginStart(dp(8));
        voiceSetup = button("配置与测试", this::showVoiceSetup);
        voiceActions.addView(voiceSetup, accessBounds);
        add(voicePanel, voiceActions, 10);
        oppoTrial = button("小布语音试点", this::showOppoTrial);
        add(voicePanel, oppoTrial, 10);
        oppoConfirmation = button("查看小布确认请求", () -> showOppoConfirmation(null));
        add(voicePanel, oppoConfirmation, 8);
        addHomeFeature(HomeFeature.VOICE, voicePanel);

        LinearLayout bandPanel = panel();
        add(bandPanel, text("穿戴设备", 18, INK, true), 0);
        linkStatus = text("", 14, MUTED, false);
        add(bandPanel, linkStatus, 4);
        connectedDevices = text("", 14, INK, false);
        connectedDevices.setLineSpacing(dp(3), 1f);
        add(bandPanel, connectedDevices, 4);
        connection = button("启动通信", this::toggleService);
        add(bandPanel, connection, 12);
        authorize = button("授权小米设备通信", () -> app.link.authorize());
        add(bandPanel, authorize, 8);
        add(bandPanel, buildWearableThemePreview(), 8);
        bandDisplayButton = button("手环布局", this::chooseBandDisplay);
        add(bandPanel, bandDisplayButton, 8);
        autoExitButton = button("息屏自动退出", this::chooseAutoExitSeconds);
        add(bandPanel, autoExitButton, 8);
        LinearLayout hapticsRow = row();
        hapticsRow.setPadding(dp(13), dp(10), dp(12), dp(10));
        bindSurface(hapticsRow, CONTROL, 12);
        LinearLayout hapticsCopy = column();
        hapticsCopy.addView(text("车控震动", 14, INK, false));
        add(hapticsCopy, text("轻量版手环确认、执行与异常提示时短震", 12, MUTED, false), 2);
        hapticsRow.addView(hapticsCopy, new LinearLayout.LayoutParams(0, -2, 1));
        hapticsToggle = styledSwitch("手环车控震动");
        hapticsToggle.setOnCheckedChangeListener((button, checked) -> {
            if (checked != app.wearableHaptics()) app.setWearableHaptics(checked);
        });
        hapticsRow.addView(hapticsToggle);
        hapticsRow.setOnClickListener(view -> hapticsToggle.toggle());
        add(bandPanel, hapticsRow, 8);
        addHomeFeature(HomeFeature.WEARABLE, bandPanel);

        LinearLayout logs = panel();
        LinearLayout logHeader = row();
        logHeader.addView(text("运行日志", 17, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        weakWifiAction = text("切网", 13, MINT, false);
        weakWifiAction.setPadding(dp(12), dp(10), dp(12), dp(10));
        weakWifiAction.setVisibility(View.GONE);
        weakWifiAction.setOnClickListener(view -> openWifiPanel());
        logHeader.addView(weakWifiAction);
        TextView exportLogs = text("导出", 13, MINT, false);
        exportLogs.setPadding(dp(12), dp(10), dp(12), dp(10));
        exportLogs.setOnClickListener(view -> exportDiagnosticsFile());
        logHeader.addView(exportLogs);
        TextView copyLogs = text("复制", 13, MINT, false);
        copyLogs.setPadding(dp(12), dp(10), dp(12), dp(10));
        copyLogs.setOnClickListener(view -> copyDiagnostics());
        logHeader.addView(copyLogs);
        TextView clear = text("清空", 13, MINT, false);
        clear.setPadding(dp(12), dp(10), 0, dp(10));
        clear.setOnClickListener(view -> app.clearUiEvents());
        logHeader.addView(clear);
        add(logs, logHeader, 0);
        logScroll = new ScrollView(this) {
            @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
                if (canScrollVertically(1) || canScrollVertically(-1)) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                return super.onInterceptTouchEvent(ev);
            }

            @Override public boolean onTouchEvent(MotionEvent ev) {
                if (canScrollVertically(1) || canScrollVertically(-1)) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                int action = ev.getActionMasked();
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
                return super.onTouchEvent(ev);
            }
        };
        logScroll.setFillViewport(true);
        logScroll.setVerticalScrollBarEnabled(true);
        logScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        bindSurface(logScroll, BG, 12);
        logScroll.setClipToOutline(true);
        logRows = column();
        logRows.setPadding(dp(8), dp(8), dp(8), dp(8));
        logRows.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        logScroll.addView(logRows, new ScrollView.LayoutParams(-1, -2));
        LinearLayout.LayoutParams logBounds = new LinearLayout.LayoutParams(-1, dp(LOG_VIEW_HEIGHT_DP));
        logBounds.topMargin = dp(6);
        logs.addView(logScroll, logBounds);
        addHomeFeature(HomeFeature.LOGS, logs);
        for (HomeFeature feature : homeFeatureOrder) add(homeFeatures, homeFeaturePanels.get(feature), 12);

        return homeRoot;
    }

    private View buildSettingsScreen() {
        LinearLayout page = column();
        page.setAccessibilityPaneTitle("设置");
        bindSurface(page, BG, 0);
        int horizontal = dp(GalaxyWidgets.screenPaddingDp(this));
        page.setPadding(horizontal, dp(14), horizontal, 0);

        FrameLayout header = new FrameLayout(this);
        header.addView(button("返回", () -> setSettingsOpen(false)),
                new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));
        TextView title = text("设置", 22, INK, true);
        title.setAccessibilityHeading(true);
        header.addView(title, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        add(page, header, 0);

        ScrollView scroll = new ScrollView(this);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout fields = column();
        fields.setPadding(0, dp(16), 0, dp(24));
        scroll.addView(fields, new ScrollView.LayoutParams(-1, -2));
        if (Build.VERSION.SDK_INT >= 30) {
            page.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bounds = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                page.setPadding(horizontal + bounds.left, dp(14) + bounds.top, horizontal + bounds.right, 0);
                fields.setPadding(0, dp(16), 0, dp(24) + bounds.bottom);
                return insets;
            });
        }

        add(fields, text(getString(R.string.current_app_version, BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE), 13, MUTED, false), 0);
        LinearLayout vehicle = addSettingsGroup(fields, "车辆", 12);
        brandSetting = addSettingsRow(vehicle, "车辆品牌", app.brand.name, this::chooseBrand);
        vehicleNameSetting = addSettingsRow(vehicle, "车辆名称", app.vehicleName(), this::editVehicleName);
        widgetManageSetting = addSettingsRow(vehicle, "官方小组件", "", this::showWidgetManagement);
        addSettingsRow(vehicle, "适配快照与探测沙盒", "导出零隐私结构快照或采样未收录品牌", this::showSnapshotAndSandboxMenu);

        LinearLayout appearance = addSettingsGroup(fields, "外观", 12);
        phoneThemeSetting = addSettingsRow(appearance, "手机主题", "", this::openPhoneTheme);
        launcherIconSetting = addSettingsRow(appearance, "桌面图标", "", this::openLauncherIcons);

        LinearLayout homeDisplayGroup = addSettingsGroup(fields, "首页功能展示", 12);
        add(homeDisplayGroup, buildLedgerDisplaySetting(), 5);
        add(homeDisplayGroup, text("按住右侧把手拖动下方功能排序", 13, MUTED, false), 8);
        homeFeatureSettings = new ReorderableRows(this, scroll, this::moveHomeFeature);
        add(homeDisplayGroup, homeFeatureSettings, 6);
        for (HomeFeature feature : homeFeatureOrder) {
            LinearLayout item = row();
            bindSurface(item, PANEL, 10);
            CheckBox option = new CheckBox(this);
            option.setText(feature.label);
            option.setTextSize(15);
            option.setMinimumHeight(dp(48));
            option.setCompoundDrawablePadding(dp(6));
            option.setChecked(showsHomeFeature(feature));
            themeStyles.bind(option, (view, palette) -> {
                CheckBox check = (CheckBox) view;
                check.setTextColor(foreground(INK, palette));
                check.setButtonTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}},
                        new int[]{foreground(MINT, palette), foreground(MUTED, palette)}));
            });
            option.setOnCheckedChangeListener((view, checked) -> setHomeFeature(feature, checked));
            item.addView(option, new LinearLayout.LayoutParams(0, -2, 1));
            ImageButton handle = addHeaderIcon(item, R.drawable.ic_drag_handle, "调整" + feature.label + "顺序",
                    () -> chooseHomeFeaturePosition(feature));
            themeStyles.bind(handle, (view, palette) -> view.setBackground(null));
            handle.setFocusable(true);
            homeFeatureSettings.bindHandle(item, handle);
            add(homeFeatureSettings, item, 0);
        }

        LinearLayout data = addSettingsGroup(fields, "数据管理", 12);
        addSettingsRow(data, "账本管理", "查看记录、导入或导出", () -> setLedgerOpen(true));

        LinearLayout background = addSettingsGroup(fields, "后台运行", 12);
        add(background, buildHideFromRecentsSetting(), 8);
        batteryStatus = addSettingsRow(background, "省电策略设置", "", this::showBatteryGuide);
        lockGuideStatus = addSettingsRow(background, "应用锁定引导", "", this::showLockGuide);
        addSettingsRow(background, "通知监听保活", "后台回收或通知读取失效时检查", this::showNotificationKeepAliveGuide);
        return page;
    }

    private View buildLedgerDisplaySetting() {
        LinearLayout item = row();
        bindSurface(item, PANEL, 10);
        LinearLayout labels = column();
        add(labels, text("用车账本", 15, INK, true), 0);
        add(labels, text("在车况下方显示摘要，同时开启悬浮记账按钮", 12, MUTED, false), 3);
        labels.setPadding(dp(8), dp(5), dp(6), dp(5));
        item.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        Switch option = styledSwitch("用车账本");
        option.setMinimumHeight(dp(48));
        option.setChecked(showsHomeLedger());
        option.setOnCheckedChangeListener((view, checked) -> {
            homeDisplay.edit().putBoolean(HOME_LEDGER_VISIBLE, checked).apply();
            ledger.setEnabled(checked);
            ledgerSpacing.run();
        });
        labels.setOnClickListener(view -> option.toggle());
        item.addView(option, new LinearLayout.LayoutParams(-2, -2));
        return item;
    }

    private boolean showsHomeLedger() {
        return homeDisplay.getBoolean(HOME_LEDGER_VISIBLE, false);
    }

    private boolean showsHomeFeature(HomeFeature feature) {
        return homeDisplay.getBoolean(feature.key, true);
    }

    private void setHomeFeature(HomeFeature feature, boolean checked) {
        if (feature == HomeFeature.BLUETOOTH_KEY) visitingKeyFromNotification = false;
        homeDisplay.edit().putBoolean(feature.key, checked).apply();
        updateHomeFeature(feature);
    }

    private List<HomeFeature> readHomeFeatureOrder() {
        List<HomeFeature> order = new ArrayList<>();
        HomeFeature[] defaults = HomeFeature.values();
        List<String> keys = Arrays.asList(homeDisplay.getString(HOME_FEATURE_ORDER, "").split(","));
        for (String key : keys) {
            for (HomeFeature feature : defaults) {
                if (feature.key.equals(key) && !order.contains(feature)) order.add(feature);
            }
        }
        for (HomeFeature feature : defaults) {
            if (order.contains(feature)) continue;
            if (feature == HomeFeature.QUICK_TILES && order.contains(HomeFeature.BLUETOOTH_KEY)) {
                order.add(order.indexOf(HomeFeature.BLUETOOTH_KEY) + 1, feature);
            } else order.add(feature);
        }
        return order;
    }

    private void chooseHomeFeaturePosition(HomeFeature feature) {
        String[] positions = new String[homeFeatureOrder.size()];
        for (int i = 0; i < positions.length; i++) positions[i] = "第 " + (i + 1) + " 位";
        int from = homeFeatureOrder.indexOf(feature);
        dialogs.builder().setTitle("调整" + feature.label + "顺序")
                .setSingleChoiceItems(positions, from, (dialog, to) -> {
                    moveHomeFeature(from, to);
                    dialog.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void moveHomeFeature(int from, int to) {
        if (from == to) return;
        View row = homeFeatureSettings.getChildAt(from);
        homeFeatureSettings.removeViewAt(from);
        homeFeatureSettings.addView(row, to);
        homeFeatureOrder.add(to, homeFeatureOrder.remove(from));
        List<String> keys = new ArrayList<>();
        for (HomeFeature item : homeFeatureOrder) {
            keys.add(item.key);
            homeFeatures.bringChildToFront(homeFeaturePanels.get(item));
        }
        homeDisplay.edit().putString(HOME_FEATURE_ORDER, String.join(",", keys)).apply();
    }

    private void addHomeFeature(HomeFeature feature, View card) {
        homeFeaturePanels.put(feature, card);
        updateHomeFeature(feature);
    }

    private void updateHomeFeature(HomeFeature feature) {
        if (feature == HomeFeature.BLUETOOTH_KEY) {
            if (renderKeyPanel != null) renderKeyPanel.run();
            return;
        }
        boolean controlFeature = feature == HomeFeature.QUICK_TILES || feature == HomeFeature.VOICE;
        homeFeaturePanels.get(feature).setVisibility(showsHomeFeature(feature)
                && !(app.brand.readOnly() && controlFeature) ? View.VISIBLE : View.GONE);
    }

    private LinearLayout addSettingsGroup(LinearLayout parent, String label, int top) {
        LinearLayout group = panel();
        TextView heading = text(label, 17, INK, true);
        heading.setAccessibilityHeading(true);
        add(group, heading, 0);
        add(parent, group, top);
        return group;
    }

    private TextView addSettingsRow(LinearLayout parent, String label, String summary, Runnable open) {
        LinearLayout item = row();
        item.setMinimumHeight(dp(48));
        item.setPaddingRelative(dp(10), dp(8), dp(10), dp(8));
        themeStyles.bind(item, (view, palette) -> applyButtonBackground(view, palette, false));
        LinearLayout copy = column();
        TextView title = text(label, 15, INK, false);
        title.setGravity(Gravity.START | Gravity.TOP);
        add(copy, title, 0);
        item.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        TextView detail = text(summary, 13, MUTED, false);
        detail.setGravity(Gravity.START | Gravity.TOP);
        add(copy, detail, 2);
        TextView chevron = text("›", 22, MUTED, false);
        chevron.setPaddingRelative(dp(8), 0, 0, 0);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        item.addView(chevron);
        item.setFocusable(true);
        item.setOnClickListener(view -> open.run());
        add(parent, item, 8);
        return detail;
    }

    private View buildHideFromRecentsSetting() {
        LinearLayout item = column();
        item.setPaddingRelative(dp(10), 0, dp(10), dp(10));
        bindSurface(item, CONTROL, 12);
        hideFromRecentsSwitch = styledSwitch("从最近任务中隐藏");
        hideFromRecentsSwitch.setText("从最近任务中隐藏");
        hideFromRecentsSwitch.setTextSize(15);
        hideFromRecentsSwitch.setMinimumHeight(dp(48));
        themeStyles.bind(hideFromRecentsSwitch, (view, palette) -> ((Switch) view).setTextColor(foreground(INK, palette)));
        hideFromRecentsSwitch.setChecked(app.hideFromRecents());
        hideFromRecentsSwitch.setOnCheckedChangeListener((button, hide) -> {
            if (app.hideFromRecents() == hide) return;
            app.setHideFromRecents(hide);
            applyRecentTaskVisibility(hide);
            updateLockGuideStatus();
        });
        add(item, hideFromRecentsSwitch, 0);
        add(item, text("开启后，回到桌面再查看最近任务时会隐藏口袋车控卡片。仍可通过桌面图标打开应用。", 13, MUTED, false), 0);
        return item;
    }

    private void applyRecentTaskVisibility(boolean hide) {
        ActivityManager activityManager = getSystemService(ActivityManager.class);
        for (ActivityManager.AppTask task : activityManager.getAppTasks()) {
            try {
                task.setExcludeFromRecents(hide);
            } catch (IllegalArgumentException removed) {
                // The launcher or system may remove a task while its list is being applied.
                Log.d("MainActivity", "Recent task already removed", removed);
            }
        }
    }

    private void setSettingsOpen(boolean open) {
        settingsOpen = open;
        updatePageVisibility();
        updateHomeFeature(HomeFeature.BLUETOOTH_KEY);
        updatePageBackCallback();
        if (open) {
            updateSettingsSummary();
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
        if (settingsOpen) updateSettingsSummary();
        themeClock.refresh();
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

    private void updateSettingsSummary() {
        showBrandIcon(brandSetting, app.brand, 20);
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        widgetManageSetting.setText(app.needsBrandSelection() ? "请先选择车辆品牌"
                : card == null ? "未添加"
                : app.widgets.needsConfiguration(card) ? "待配置"
                : app.widgets.canConfigure(card) ? "配置或重新绑定" : "重新绑定");
        launcherIconSetting.setText(LauncherIcons.currentTitle(this, DEFAULT_LAUNCHER_ALIAS));
        PowerManager power = getSystemService(PowerManager.class);
        boolean exempt = power.isIgnoringBatteryOptimizations(getPackageName());
        batteryStatus.setText(exempt ? "Android 电池优化已豁免" : "Android 电池优化未豁免");
        hideFromRecentsSwitch.setChecked(app.hideFromRecents());
        updateLockGuideStatus();
    }

    private void updateLockGuideStatus() {
        lockGuideStatus.setText(app.hideFromRecents() ? "请先关闭隐藏" : "在最近任务中锁定应用");
    }

    private View buildWearableThemePreview() {
        themePreview = new FrameLayout(this);
        themePreviewBackground = rounded(CONTROL, 14);
        themePreview.setBackground(themePreviewBackground);
        themePreview.setClipToOutline(true);
        themeImage = new ImageView(this);
        themeImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        themeImage.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        themePreview.addView(themeImage, new FrameLayout.LayoutParams(-1, dp(92)));
        themePreviewShade = new View(this);
        themePreviewShade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        themePreview.addView(themePreviewShade, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout copy = column();
        copy.setGravity(Gravity.CENTER_VERTICAL);
        copy.setPadding(dp(14), dp(12), dp(14), dp(12));
        themeTitle = text("穿戴主题", 16, INK, true);
        copy.addView(themeTitle);
        themeSummary = text("经典", 13, MUTED, false);
        themeSummary.setMaxLines(1);
        themeSummary.setEllipsize(TextUtils.TruncateAt.END);
        add(copy, themeSummary, 3);
        themePreview.addView(copy, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
        themePreview.setMinimumHeight(dp(92));
        themePreview.setOnClickListener(view -> openWearableTheme());
        LinearLayout section = column();
        add(section, themePreview, 0);
        wearableThemeSyncStatus = text("", 13, MUTED, false);
        wearableThemeSyncStatus.setVisibility(View.GONE);
        wearableThemeSyncStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(section, wearableThemeSyncStatus, 6);
        retryWearableTheme = button("重试同步", app::retryWearableTheme);
        retryWearableTheme.setVisibility(View.GONE);
        add(section, retryWearableTheme, 6);
        return section;
    }

    private void openPhoneTheme() {
        openThemeEditor(false);
    }

    private void openLauncherIcons() {
        LauncherIcons.show(this, dialogs, DEFAULT_LAUNCHER_ALIAS,
                R.mipmap.ic_launcher, R.mipmap.ic_launcher_mono, R.mipmap.ic_launcher_coral, R.mipmap.ic_launcher_cobalt,
                () -> launcherIconSetting.setText(LauncherIcons.currentTitle(this, DEFAULT_LAUNCHER_ALIAS)));
    }

    private void openWearableTheme() {
        openThemeEditor(true);
    }

    private void openThemeEditor(boolean wearable) {
        new Thread(() -> {
            var downloaded = new OnlineThemes(this).downloaded();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                var current = wearable ? app.wearableTheme() : app.phoneTheme();
                ThemeEditor.showOnPhone(this, themeStyles, current, downloaded, wearable ? "穿戴主题" : "手机主题",
                        wearable, () -> openOnlineThemes(wearable), theme -> {
                            if (wearable) app.setWearableTheme(theme);
                            else app.setPhoneTheme(theme);
                            themeClock.refresh();
                        });
            });
        }, "downloaded-themes").start();
    }

    private void openOnlineThemes(boolean wearable) {
        var current = wearable ? app.wearableTheme() : app.phoneTheme();
        Runnable back = wearable ? this::openWearableTheme : this::openPhoneTheme;
        new OnlineThemePicker(this, dialogs).open(wearable, current.online(), back, (selection, syncWearable) -> {
            if (!wearable) app.setPhoneTheme(app.phoneTheme().withOnline(selection));
            if (syncWearable) app.setWearableTheme(app.wearableTheme().withOnline(selection));
            themeClock.refresh();
        });
    }

    private void chooseBandDisplay() {
        int selected = app.bandDisplay().twoPage() ? 1 : 0;
        dialogs.builder().setTitle("手环布局")
                .setSingleChoiceItems(new String[]{"单屏 · 车况与车控上下滚动", "双屏 · 车况与车控分开展示"}, selected,
                        (dialog, which) -> {
                            app.selectBandDisplay(which == 1);
                            dialog.dismiss();
                        }).setNegativeButton("取消", null).show();
    }

    private void chooseAutoExitSeconds() {
        int current = app.wearableAutoExitSeconds();
        final int[] selectedSeconds = {current > 0 ? current : GarageApp.DEFAULT_AUTO_EXIT_SECONDS};
        LinearLayout content = column();
        content.setPadding(dp(20), dp(12), dp(20), dp(8));

        LinearLayout toggleRow = row();
        toggleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView toggleLabel = text("启用息屏自动退出", 15, INK, false);
        toggleRow.addView(toggleLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch enabledSwitch = styledSwitch("启用息屏自动退出");
        enabledSwitch.setChecked(current > 0);
        toggleRow.addView(enabledSwitch);
        content.addView(toggleRow);

        TextView summary = text("", 14, MUTED, false);
        add(content, summary, 12);

        SeekBar seekBar = new SeekBar(this);
        seekBar.setContentDescription("息屏自动退出时长");
        seekBar.setMax(GarageApp.MAX_AUTO_EXIT_SECONDS - GarageApp.MIN_AUTO_EXIT_SECONDS);
        seekBar.setProgress(selectedSeconds[0] - GarageApp.MIN_AUTO_EXIT_SECONDS);
        seekBar.setEnabled(enabledSwitch.isChecked());
        add(content, seekBar, 10);

        LinearLayout bounds = row();
        TextView minLabel = text(GarageApp.MIN_AUTO_EXIT_SECONDS + " 秒", 12, MUTED, false);
        TextView maxLabel = text(GarageApp.MAX_AUTO_EXIT_SECONDS + " 秒", 12, MUTED, false);
        maxLabel.setGravity(Gravity.END);
        bounds.addView(minLabel, new LinearLayout.LayoutParams(0, -2, 1));
        bounds.addView(maxLabel, new LinearLayout.LayoutParams(0, -2, 1));
        add(content, bounds, 4);

        Runnable refreshSummary = () -> {
            if (enabledSwitch.isChecked()) {
                summary.setText("Vela 息屏后 " + selectedSeconds[0] + " 秒返回表盘。完整版可在表端关闭。");
            } else {
                summary.setText("Lite 已关闭自动退出。完整版可在表端关闭。");
            }
        };
        refreshSummary.run();

        enabledSwitch.setOnCheckedChangeListener((buttonView, checked) -> {
            seekBar.setEnabled(checked);
            refreshSummary.run();
        });
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                selectedSeconds[0] = GarageApp.MIN_AUTO_EXIT_SECONDS + progress;
                refreshSummary.run();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });

        dialogs.builder().setTitle("息屏自动退出")
                .setView(content)
                .setPositiveButton("确定", (dialog, which) -> app.setWearableAutoExitSeconds(
                        enabledSwitch.isChecked() ? selectedSeconds[0] : 0))
                .setNegativeButton("取消", null)
                .show();
    }

    private void renderThemes(ZonedDateTime now) {
        ThemeConfig.Variant system = ThemeStyles.systemVariant(this);
        ThemeStyles.Palette phonePalette = renderPhoneTheme(now, system);
        renderWearableThemePreview(now, system, phonePalette);
    }

    private ThemeStyles.Palette renderPhoneTheme(ZonedDateTime now, ThemeConfig.Variant system) {
        ThemeConfig config = app.phoneTheme();
        ThemeConfig.Variant active = config.activeVariant(now, system);
        boolean day = active == ThemeConfig.Variant.DAY;
        int shade = day ? 0x00000000 : 0x180d1626;
        boolean themed = config.online() == null
                ? ThemeArtwork.show(homeBackdrop, config.asset(active), shade, 1)
                : ThemeArtwork.show(homeBackdrop, ThemeFiles.asset(this, config.online(), OnlineTheme.Asset.phone(active)), shade, 1);
        ThemeStyles.Palette palette = themed ? ThemeStyles.forVariant(active) : null;
        themeStyles.apply(palette);
        homeRoot.setBackgroundColor(themed ? palette.background() : BG);
        if (themed) {
            homeFade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x990d1724, 0x730d1724, 0x000d1724}));
            navigationShade.setBackgroundColor(0xb00d1724);
        } else {
            homeFade.setBackground(null);
            navigationShade.setBackgroundColor(BG);
        }
        phoneThemeSetting.setText(config.summary(active, ThemeConfig.SYSTEM_LABEL));
        boolean solidPage = settingsOpen || ledger.pageOpen();
        int barColor = Build.VERSION.SDK_INT >= 30 ? Color.TRANSPARENT
                : solidPage && themed ? palette.background() : BG;
        ThemeStyles.applySystemBars(getWindow(), barColor, solidPage && palette == ThemeStyles.DAY);
        return palette;
    }

    private void renderWearableThemePreview(ZonedDateTime now, ThemeConfig.Variant system, ThemeStyles.Palette phonePalette) {
        ThemeConfig config = app.wearableTheme();
        ThemeConfig.Variant active = config.activeVariant(now, system);
        boolean previewHasArtwork = config.online() == null
                ? ThemeArtwork.show(themeImage, config.wearableAsset(active), 0)
                : ThemeArtwork.show(themeImage, ThemeFiles.asset(this, config.online(), OnlineTheme.Asset.watch(active)), 0, 2);
        boolean classic = config.isClassic();
        ThemeStyles.Palette previewPalette = classic ? ThemeStyles.forVariant(active) : phonePalette;
        themePreviewBackground.setColor(classic ? previewPalette.background() : surfaceColor(CONTROL, previewPalette));
        themePreviewShade.setBackground(previewHasArtwork
                ? new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xc40d1724, 0x880d1724, 0x1a0d1724})
                : null);
        themeTitle.setTextColor(previewHasArtwork ? 0xfff3f8fc : foreground(INK, previewPalette));
        themeSummary.setTextColor(previewHasArtwork ? 0xfff3f8fc : foreground(MUTED, previewPalette));
        String summary = config.wearableSummary(active);
        themeSummary.setText(summary);
        themePreview.setContentDescription("穿戴主题，" + summary);
    }

    private void updateScreen() {
        var sync = app.wearableThemeSync();
        if (!sync.text().contentEquals(wearableThemeSyncStatus.getText())) wearableThemeSyncStatus.setText(sync.text());
        wearableThemeSyncStatus.setVisibility(sync.text().isEmpty() ? View.GONE : View.VISIBLE);
        retryWearableTheme.setVisibility(sync.canRetry() ? View.VISIBLE : View.GONE);
        vehicleNameText.setText(app.vehicleName());
        vehicleNameSetting.setText(app.vehicleName());
        bandDisplayButton.setText("手环布局 · " + (app.bandDisplay().twoPage() ? "双屏" : "单屏"));
        int autoExit = app.wearableAutoExitSeconds();
        autoExitButton.setText("息屏自动退出 · " + (autoExit <= 0 ? "关闭" : autoExit + " 秒"));
        hapticsToggle.setChecked(app.wearableHaptics());
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        showWidget(card);
        boolean showReadOnlySummary = card != null && app.brand.readOnly();
        readOnlyStatus.setVisibility(showReadOnlySummary ? View.VISIBLE : View.GONE);
        if (showReadOnlySummary) updateReadOnlyStatus();
        String link = app.link.status();
        String compact = WearDiagnostics.compactLinkStatus(link, app.hasService());
        linkStatus.setText(compact);
        List<String> devices = app.link.connectedDevices();
        connectedDevices.setText(String.join("\n", devices));
        connectedDevices.setVisibility(devices.isEmpty() ? View.GONE : View.VISIBLE);
        connection.setText(app.hasService() ? "停止通信" : "启动通信");
        connection.setActivated(!app.hasService());
        boolean showAuthorize = app.link.canAuthorize() || app.link.isAuthorizing();
        authorize.setVisibility(showAuthorize ? View.VISIBLE : View.GONE);
        authorize.setEnabled(app.link.canAuthorize());
        authorize.setText(app.link.isAuthorizing() ? "正在等待小米运动健康授权…" : "授权小米设备通信");
        if (shownWifiThreshold != app.networkSuppressionMinDbm()) refreshWifiHint();
        updateLogs();
        updateVoiceControls();
        updateHomeFeature(HomeFeature.BLUETOOTH_KEY);
        controlPanel.setVisibility(card == null || app.brand.readOnly() ? View.GONE : View.VISIBLE);
        if (card == null) {
            updateMiHomeCopyPage(null, Map.of());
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
        updateMiHomeCopyPage(card, controls);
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
        var lines = new java.util.ArrayList<String>();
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

    private void updateVoiceControls() {
        voiceToggle.setChecked(app.voiceEnabled());
        voiceToggle.setEnabled(!app.brand.readOnly());
        voiceSetup.setEnabled(!app.needsBrandSelection() && !app.brand.readOnly());
        updateMiHomeVoiceStatus();
        boolean oppoAvailable = ModuleRegistry.Voice.OPPO.isInstalled(this);
        oppoTrial.setVisibility(oppoAvailable && !app.brand.readOnly() ? View.VISIBLE : View.GONE);
        oppoTrial.setEnabled(!app.needsBrandSelection());
        oppoConfirmation.setVisibility(oppoAvailable && app.oppoEnabled() && app.actions.confirmations.pendingOppoPage() != null
                ? View.VISIBLE : View.GONE);
    }

    private void updateMiHomeVoiceStatus() {
        voiceStatus.removeCallbacks(refreshVoiceTest);
        boolean enabled = app.voiceEnabled();
        boolean hasAccess = MiHomeNotificationListener.hasAccess(this);
        boolean connected = app.voiceListenerConnected();
        if (!resumed || !enabled || !hasAccess || connected) {
            resetVoiceListenerCheck();
        } else if (voiceListenerConnectDeadline == 0L) {
            voiceListenerConnectDeadline = SystemClock.uptimeMillis() + VOICE_LISTENER_CONNECT_TIMEOUT_MS;
            voiceStatus.postDelayed(checkVoiceListener, VOICE_LISTENER_CONNECT_TIMEOUT_MS);
        }
        boolean needsRecovery = voiceListenerCheckTimedOut();
        voiceNotificationAccess.setText(!hasAccess ? "授予通知使用权" : needsRecovery ? "修复通知读取" : "通知使用权");
        String warning = !enabled ? "" : !hasAccess ? "米家语音已暂停\n请授予口袋车控通知使用权。"
                : needsRecovery ? "通知读取已失效 · 米家语音已暂停\n点「修复通知读取」，在系统设置关闭后重新开启口袋车控的通知使用权。" : "";
        if (!warning.contentEquals(voiceNotificationWarning.getText())) voiceNotificationWarning.setText(warning);
        voiceNotificationWarning.setVisibility(warning.isEmpty() ? View.GONE : View.VISIBLE);
        StringBuilder status = new StringBuilder(enabled ? "米家语音开关已开启" : "米家语音已关闭");
        if (enabled && warning.isEmpty()) {
            status.append(connected ? " · 监听已连接" : " · 正在连接通知监听");
        }
        if (app.needsBrandSelection()) {
            voiceStatus.setText(status);
            return;
        }
        var attempt = app.miHomeVoiceStatus.testAttempt(app.brand);
        if (attempt != null) {
            long remaining = attempt.timeRemaining(System.currentTimeMillis());
            status.append("\n").append(attempt.entry().label)
                    .append(remaining > 0 ? " · 等待 TEST" : " · 本次测试超时");
            if (remaining > 0) voiceStatus.postDelayed(refreshVoiceTest, remaining);
        }
        var control = app.miHomeVoiceStatus.lastControl(app.brand);
        if (control != null) {
            SimpleDateFormat format = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault());
            status.append("\n最近车控 · ").append(format.format(new Date(control.time())))
                    .append(" · ").append(control.detail());
        }
        voiceStatus.setText(status);
    }

    private void resetVoiceListenerCheck() {
        if (voiceListenerConnectDeadline == 0L) return;
        voiceStatus.removeCallbacks(checkVoiceListener);
        voiceListenerConnectDeadline = 0L;
    }

    private boolean voiceListenerCheckTimedOut() {
        return voiceListenerConnectDeadline != 0L && SystemClock.uptimeMillis() >= voiceListenerConnectDeadline;
    }

    private void refreshWifiHint() {
        if (!resumed) return;
        shownWifiThreshold = app.networkSuppressionMinDbm();
        boolean weak = !NetworkSuppressionGate.weakWifiHint(this, shownWifiThreshold).isEmpty();
        weakWifiAction.setVisibility(weak ? View.VISIBLE : View.GONE);
        weakWifiBanner.setVisibility(weak ? View.VISIBLE : View.GONE);
    }

    private void updateLogs() {
        List<GarageApp.UiEvent> events = app.uiEvents();
        String signature = events.toString();
        if (signature.equals(renderedLogs)) return;
        renderedLogs = signature;
        int previousScrollY = logScroll.getScrollY();
        boolean atTop = previousScrollY <= dp(4);
        logRows.removeAllViews();
        if (events.isEmpty()) {
            logScroll.scrollTo(0, 0);
            add(logRows, text("暂无记录", 14, MUTED, false), 8);
            return;
        }
        SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        for (int i = events.size() - 1; i >= 0; i--) {
            GarageApp.UiEvent event = events.get(i);
            boolean latest = i == events.size() - 1;
            int color = event.warning() ? 0xffffbd69 : latest ? MINT : INK;
            LinearLayout item = column();
            item.setPadding(dp(10), dp(9), dp(10), dp(9));
            if (latest) bindSurface(item, event.warning() ? 0xff3a3028 : PRIMARY_CONTROL, 10);
            LinearLayout heading = row();
            TextView title = text("•  " + event.title(), 14, color, latest);
            heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            TextView stamp = text(time.format(new Date(event.time())), 11, MUTED, false);
            stamp.setPadding(dp(8), 0, 0, 0);
            heading.addView(stamp);
            add(item, heading, 0);
            if (!event.detail().isEmpty()) add(item, text(event.detail(), 12, MUTED, false), 3);
            add(logRows, item, latest ? 0 : 3);
        }
        if (atTop) {
            logScroll.scrollTo(0, 0);
        } else {
            logScroll.post(() -> logScroll.scrollTo(0, previousScrollY));
        }
    }

    private void editVehicleName() {
        EditText input = new EditText(dialogs.context());
        dialogs.styleInput(input);
        input.setSingleLine(true);
        input.setHint("最多 " + GarageApp.MAX_VEHICLE_NAME_LENGTH + " 个字符");
        input.setFilters(new InputFilter[]{(source, start, end, dest, dstart, dend) -> {
            if (start == end) return null;
            int retained = Character.codePointCount(dest, 0, dstart)
                    + Character.codePointCount(dest, dend, dest.length());
            int available = GarageApp.MAX_VEHICLE_NAME_LENGTH - retained;
            if (available <= 0) return "";
            if (Character.codePointCount(source, start, end) <= available) return null;
            return source.subSequence(start, Character.offsetByCodePoints(source, start, available));
        }});
        input.setText(app.vehicleName());
        input.setSelection(input.getText().length());
        LinearLayout container = column();
        container.setPadding(dp(24), dp(8), dp(24), dp(4));
        container.addView(input);
        dialogs.builder()
                .setTitle("自定义车辆名称")
                .setView(container)
                .setNeutralButton("恢复默认", (dialog, which) -> app.setVehicleName(""))
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (dialog, which) -> app.setVehicleName(input.getText().toString()))
                .show();
    }

    private void copyDiagnostics() {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null) {
            toast("无法访问剪贴板");
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("口袋车控脱敏诊断包", app.exportDiagnostics()));
        toast("已复制脱敏诊断包");
    }

    private void exportDiagnosticsFile() {
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
                .format(new java.util.Date());
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, "pocket-car-control-diagnostics-" + stamp + ".txt");
        try {
            startActivityForResult(create, EXPORT_DIAGNOSTICS_REQUEST);
        } catch (ActivityNotFoundException unavailable) {
            copyDiagnostics();
            toast("当前系统不支持文件导出，已复制到剪贴板");
        }
    }

    private void openNotificationAccess() {
        try {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        } catch (ActivityNotFoundException unavailable) {
            toast("请在系统设置中搜索通知使用权");
        }
    }

    private void showOppoTrial() {
        if (app.needsBrandSelection()) return;
        BrandConfig selected = app.brand;
        boolean enabled = app.oppoEnabled();
        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout content = column();
        content.setPadding(dp(24), dp(4), dp(24), dp(12));
        scroll.addView(content);
        String state = enabled ? "已为" + selected.name + "启用" : "当前品牌未启用";
        add(content, text(state + " · 连接测试与手机确认页", 15, INK, true), 0);
        if (enabled) {
            String dependency = !ModuleRegistry.Voice.OPPO.isInstalled(this) ? "未检测到小布指令应用"
                    : !MiHomeNotificationListener.hasAccess(this) ? "待授权通知使用权"
                    : app.voiceListenerConnected() ? "通知监听已连接" : "正在连接通知服务";
            add(content, text(dependency, 14, MUTED, false), 6);
            add(content, text("如系统支持发送固定文本通知，请把对应指令码完整填入通知字段。"
                    + "支持应用捷径的桌面也可打开确认页。", 14, MUTED, false), 6);
            if (!app.oppoTestResult().isEmpty()) add(content, text(app.oppoTestResult(), 14, INK, false), 6);
            add(content, button("通知使用权", this::openNotificationAccess), 10);
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                add(content, button("允许确认提醒", () -> {
                    if (app.oppoEnabled()) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                            VOICE_NOTIFICATIONS_REQUEST);
                }), 6);
            }
            add(content, button("复制 TEST 指令码", () -> copyOppoCommand(selected, OppoVoiceAdapter.TEST)), 6);
            add(content, button("复制确认页指令码", () -> copyOppoCommand(selected, OppoVoiceAdapter.OPEN_CONFIRMATION)), 6);
        }
        AlertDialog.Builder dialog = dialogs.builder().setTitle("小布语音试点").setView(scroll)
                .setNegativeButton("关闭", null)
                .setPositiveButton(enabled ? "停用" : "为当前品牌启用", (ignored, which) -> {
                    if (app.brand != selected) return;
                    app.setOppoEnabled(!enabled);
                    OppoVoiceShortcut.sync(this, app.oppoEnabled());
                    showOppoTrial();
                });
        if (enabled) dialog.setNeutralButton("打开确认页", (ignored, which) -> showOppoConfirmation(null));
        dialog.show();
    }

    private void copyOppoCommand(BrandConfig selected, String action) {
        if (selected != app.brand || !app.oppoEnabled()) return;
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null) return;
        clipboard.setPrimaryClip(ClipData.newPlainText("小布指令码", selected.namespace + ":" + action));
        toast("已复制指令码");
    }

    private void showOppoConfirmation(String id) {
        android.app.KeyguardManager keyguard = getSystemService(android.app.KeyguardManager.class);
        if (!app.oppoEnabled() || keyguard == null || keyguard.isDeviceLocked()) return;
        ConfirmationCoordinator.OppoPage pending = app.actions.confirmations.pendingOppoPage();
        boolean requested = pending != null && (id == null || id.equals(pending.id()));
        if (app.brand.controls != null) {
            if (id != null && !requested) {
                toast("小布确认请求已失效");
                return;
            }
            if (requested) app.actions.confirmations.acknowledgeOppoPage(pending);
            chooseExternalControl(() -> app.oppoEnabled(), "小布 · 选择车控操作");
            return;
        }
        dialogs.builder().setTitle("车控确认页")
                .setMessage(app.brand.name + " · " + (requested ? "已收到小布的确认页请求。" : "请核对当前车辆品牌。")
                        + "\n如需操作车辆，请在品牌官方 App 完成。")
                .setPositiveButton("完成核对", (dialog, which) -> {
                    if (requested) app.actions.confirmations.acknowledgeOppoPage(pending);
                }).show();
    }

    private void showVoiceSetup() {
        if (app.needsBrandSelection()) return;
        TestEntry[] entries = TestEntry.values();
        String[] choices = {"复制米家指令码", "米家手动测试", "手机按键锁屏测试", "穿戴小爱锁屏测试"};
        dialogs.builder().setTitle("米家语音配置与测试").setItems(choices, (dialog, index) -> {
            if (index == 0) showVoiceCommands();
            else showMiHomeTestGuide(entries[index - 1]);
        }).setNegativeButton("关闭", null).show();
    }

    private void showMiHomeTestGuide(TestEntry entry) {
        String steps = switch (entry) {
            case MANUAL -> "开始后切到米家，手动点一次「车控测试」场景。";
            case PHONE -> "先在手机系统设置开启按键唤醒小爱。开始后锁屏，用系统设置的按键唤起小爱，再说「执行车控测试」。";
            case WEARABLE -> "确认手环或手表已连接手机。开始后锁住手机，在穿戴设备上唤起小爱，再说「执行车控测试」。";
        };
        dialogs.builder().setTitle(entry.label + "测试")
                .setMessage("先在米家准备名为「车控测试」的手动场景，手机通知内容填入 "
                        + app.brand.namespace + ":TEST。\n\n" + steps
                        + "\n\n请在 3 分钟内仅用此次选定的入口触发，再回到这里查看时间或超时状态。TEST 只测试通知接收。")
                .setNegativeButton("返回", (dialog, which) -> showVoiceSetup())
                .setPositiveButton("开始测试", (dialog, which) -> {
                    if (!MiHomeNotificationListener.hasAccess(this)) {
                        toast("请先为口袋车控授予通知使用权");
                        openNotificationAccess();
                    } else if (!app.voiceEnabled()) {
                        toast("请先打开米家语音开关");
                    } else if (!app.miHomeReady()) {
                        app.syncNotificationListener();
                        updateMiHomeVoiceStatus();
                        toast(voiceListenerCheckTimedOut() ? "请在语音助手点「重新授权」后再试" : "正在连接通知监听，请稍后再试");
                    } else {
                        app.startMiHomeTest(entry);
                    }
                }).show();
    }

    private void showVoiceCommands() {
        BrandConfig brand = app.brand;
        AlertDialog.Builder builder = dialogs.builder();
        ListView list = new ListView(builder.getContext());
        LinearLayout header = column();
        header.setPadding(dp(24), dp(8), dp(24), dp(12));
        add(header, text("米家语音仅支持当前官方小组件已配置的功能。"
                + "请在" + brand.appName + " App 的小组件配置中添加功能，返回后点「刷新配置」。",
                15, INK, false), 0);
        TextView summary = text("", 15, MUTED, false);
        add(header, summary, 10);
        list.addHeaderView(header, null, false);
        List<MiHomeCommandList.Row> rows = new ArrayList<>();
        ArrayAdapter<MiHomeCommandList.Row> adapter =
                new ArrayAdapter<>(builder.getContext(), android.R.layout.simple_list_item_1, rows);
        list.setAdapter(adapter);
        AlertDialog dialog = builder
                .setTitle(brand.name + " · 复制米家指令码")
                .setView(list)
                .setNegativeButton("返回", (ignored, which) -> showVoiceSetup())
                .setPositiveButton("刷新配置", null)
                .show();
        MiHomeCopyPage page = new MiHomeCopyPage(brand, dialog, summary, rows, adapter);
        miHomeCopyPage = page;
        dialog.setOnDismissListener(ignored -> {
            if (miHomeCopyPage == page) miHomeCopyPage = null;
        });
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (brand != app.brand
                    || !(parent.getItemAtPosition(position) instanceof MiHomeCommandList.Row command)) return;
            dialog.dismiss();
            showMiHomeSetupGuide(command.code());
        });
        updateMiHomeCopyPage(app.widgets.primary(), app.widgets.resolve());
        Button refresh = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        refresh.setOnClickListener(view -> {
            if (miHomeCopyPage != page || brand != app.brand) return;
            refresh.setEnabled(false);
            app.actions.refresh((state, note) -> {
                if (miHomeCopyPage != page || brand != app.brand) return;
                updateMiHomeCopyPage(app.widgets.primary(), app.widgets.resolve());
                refresh.setEnabled(true);
                if (!"refreshed".equals(state)) toast(note);
            });
        });
    }

    private void updateMiHomeCopyPage(GalaxyWidgets.Card card, Map<CarAction, BrandAdapter.Control> controls) {
        MiHomeCopyPage page = miHomeCopyPage;
        if (page == null) return;
        if (page.brand() != app.brand) {
            page.dialog().dismiss();
            return;
        }
        boolean readable = card != null && app.widgets.canReadControlConfiguration(card);
        Set<String> slots = readable ? app.widgets.visibleControlSlots(card) : Set.of();
        MiHomeCommandList.Snapshot snapshot = MiHomeCommandList.read(
                app.brand, card == null ? NO_WIDGET : card.id, readable, slots, controls);
        String functions = String.join("、", snapshot.functions());
        String summary = switch (snapshot.state()) {
            case UNBOUND -> "尚未绑定" + app.brand.name + "官方小组件。";
            case UNREADABLE -> "暂时无法读取当前小组件配置，请刷新后重试。";
            case PARTIAL -> functions.isEmpty() ? "当前小组件的功能暂时无法识别，请在官方 App 核对。"
                    : "已识别的功能：" + functions + "\n部分按钮暂时无法识别，请在官方 App 核对。";
            case READABLE -> functions.isEmpty() ? "当前小组件未配置车控功能。" : "已配置的功能：" + functions;
        };
        if (!summary.contentEquals(page.summary().getText())) page.summary().setText(summary);
        if (snapshot.rows().equals(page.rows())) return;
        page.rows().clear();
        page.rows().addAll(snapshot.rows());
        page.adapter().notifyDataSetChanged();
    }

    private void showMiHomeSetupGuide(String code) {
        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout content = column();
        content.setPadding(dp(24), dp(2), dp(24), dp(12));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));

        TextView command = text(code, 16, INK, true);
        command.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        add(content, command, 0);
        String sceneName = code.endsWith(":TEST") ? "将测试场景命名为「车控测试」。"
                : "把手动控制名称设为要对小爱说的口令。";
        TextView steps = text("1. 在米家进入「智能」，点「＋」新建手动控制。\n"
                + "2. 点「添加执行动作」，选择「通知」（手机通知）。\n"
                + "3. 将指令码粘贴到通知内容。\n"
                + "4. " + sceneName + "然后保存。", 15, MUTED, false);
        steps.setLineSpacing(dp(4), 1f);
        add(content, steps, 10);
        add(content, text("米家示例 · 银河解锁", 13, MUTED, true), 14);
        add(content, miHomeSceneExample(), 6);

        dialogs.builder().setTitle("在米家添加手动控制").setView(scroll)
                .setNegativeButton("取消", (dialog, which) -> showVoiceCommands())
                .setPositiveButton("复制并打开米家", (dialog, which) -> copyVoiceCommandAndOpenMiHome(code))
                .show();
    }

    private View miHomeSceneExample() {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 2;
        Bitmap screenshot = BitmapFactory.decodeResource(getResources(), R.drawable.mihome_manual_control_example, options);
        // Frame the scene name and notification action, excluding the status bar and blank space.
        Rect source = new Rect(0, 150, screenshot.getWidth(), 725);
        View example = new View(this) {
            private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
            private final Rect destination = new Rect();

            @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int width = MeasureSpec.getSize(widthMeasureSpec);
                setMeasuredDimension(width, Math.round((float) width * source.height() / source.width()));
            }

            @Override protected void onDraw(Canvas canvas) {
                destination.set(0, 0, getWidth(), getHeight());
                canvas.drawBitmap(screenshot, source, destination, paint);
            }
        };
        example.setContentDescription("米家手动控制示例，场景名为打开车门，动作是发送手机通知");
        example.setBackground(rounded(Color.WHITE, 12));
        example.setClipToOutline(true);
        return example;
    }

    private void copyVoiceCommandAndOpenMiHome(String code) {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null) {
            Toast.makeText(this, "无法访问剪贴板", Toast.LENGTH_SHORT).show();
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("米家指令码", code));
        Intent launch = getPackageManager().getLaunchIntentForPackage(MiHomeVoice.PACKAGE);
        if (launch == null) {
            Toast.makeText(this, "指令码已复制，请安装或启用米家", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(launch);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(this, "指令码已复制，请手动打开米家", Toast.LENGTH_SHORT).show();
        }
    }

    private void updateBandControls(Map<CarAction, BrandAdapter.Control> controls) {
        boolean armed = app.isArmed();
        boolean hasReady = controls.values().stream().anyMatch(BrandAdapter.Control::ready);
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
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        boolean hasSystemConfigure = card != null && app.widgets.hasSystemConfigure(card);
        boolean canConfigure = card != null && app.widgets.canConfigure(card);
        boolean needsConfig = card != null && app.widgets.needsConfiguration(card);
        String setupHint = WidgetConfigurationPolicy.setupHint(needsConfig, app.brand.appName);
        String armedHint = !app.brand.externalControl() ? "车控已授权 · 可用米家语音或穿戴端控车"
                : "车控已授权 · 按授权确认设置执行（默认均需确认）";
        boolean compactControl = armed
                && app.actions.confirmations.pendingMiHome() == null
                && app.actions.phoneConfirmationCard() == null;
        controlStatus.setVisibility(compactControl ? View.GONE : View.VISIBLE);
        controlStatus.setText(armed ? armedHint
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
        externalRefresh.setVisibility(app.brand.externalControl() ? View.VISIBLE : View.GONE);
        externalRefresh.setEnabled(idleForControl);
        externalControl.setVisibility(app.brand.externalControl() && armed ? View.VISIBLE : View.GONE);
        externalControl.setEnabled(hasReady && idleForControl);
        rebindWidget.setVisibility(WidgetConfigurationPolicy.showsRebindButton(armed, hasReady) ? View.VISIBLE : View.GONE);
        rebindWidget.setEnabled(idleForControl);
        liveControl.setText(armed ? "关闭车控" : "允许车控");
        liveControl.setActivated(!armed);
        liveControl.setEnabled(armed || hasReady);
        confirmationSettings.setEnabled(controls.values().stream().anyMatch(control -> control.target() != null));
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
        var controls = app.widgets.resolve().entrySet().stream().filter(entry -> entry.getValue().ready()).collect(java.util.stream.Collectors.toList());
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
        if (app.brand.controls != null) {
            LinearLayout refreshRow = row();
            refreshRow.addView(text("控车前强制刷新", 15, INK, false), new LinearLayout.LayoutParams(0, -2, 1));
            strictRefresh = addConfirmationSwitch(refreshRow, "控车前强制刷新",
                    app.actions.confirmations.strictRefreshEnabled(), switchWidth);
            add(fields, refreshRow, 8);
            add(fields, text("开启后控车前先尝试刷新小组件（10 分钟内有效车况可在超时后自动兜底放行）；关闭后跳过等待直接下发。",
                    13, MUTED, false), 2);
        }
        Switch switchStateCheck = null;
        if (hasVoice || app.brand.controls != null) {
            LinearLayout directionRow = row();
            directionRow.addView(text("开关状态确认", 15, INK, false), new LinearLayout.LayoutParams(0, -2, 1));
            switchStateCheck = addConfirmationSwitch(directionRow, "开关状态确认",
                    app.actions.confirmations.switchStateCheckEnabled(), switchWidth);
            add(fields, directionRow, 8);
            add(fields, text("覆盖米家语音与手表/手环：关闭后不因方向缺失或状态滞后拦截按钮（适用于状态未及时刷新或习惯自行判断车况）。",
                    13, MUTED, false), 2);
        }
        if (app.brand.ownerButtons != null) {
            add(fields, text("外置品牌默认开启穿戴与米家确认；关闭后可直控，请核对官方小组件当前绑定车辆和按钮动作（车窗按钮执行切换）。",
                    13, MUTED, false), 4);
        } else if (app.brand.controls != null) {
            boolean iconButtons = app.brand.controls.isIconButtons();
            add(fields, text("外置品牌默认开启穿戴与米家确认；关闭后可直控，指令将转交"
                    + app.brand.appName + "小组件执行（是否先刷新车况及核对开关状态，按上方开关执行）。"
                    + (iconButtons ? "" : "理想车锁、车窗、尾门和授权驾驶会在 3 秒内自动完成官方卡片第二次点击校验。"),
                    13, MUTED, false), 4);
        }
        if (hasVoice) add(fields, text("关闭对应动作的米家确认，即可设为语音直控。开启后可在手机通知或车控授权中确认，30 秒内有效。",
                13, MUTED, false), 4);
        Switch finalStrictRefresh = strictRefresh;
        Switch finalSwitchStateCheck = switchStateCheck;
        dialogs.builder().setTitle("授权确认").setView(scroll).setNegativeButton("取消", null)
                .setPositiveButton("保存", (dialog, which) -> saveConfirmationSettings(drafts, finalStrictRefresh, finalSwitchStateCheck)).show();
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

    private void saveConfirmationSettings(List<ConfirmationDraft> drafts, Switch strictRefresh, Switch switchStateCheck) {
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
        boolean saved = app.actions.confirmations.saveConfirmationSettings(changes);
        if ((refreshChanged || directionChanged) && changes.isEmpty() && saved) {
            List<String> notes = new ArrayList<>();
            if (refreshChanged) notes.add("控车前强制刷新已" + (strictRefresh.isChecked() ? "开启" : "关闭"));
            if (directionChanged) notes.add("开关状态确认已" + (switchStateCheck.isChecked() ? "开启" : "关闭"));
            app.note("授权确认设置已保存", String.join("，", notes), false);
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
        var keyguard = getSystemService(android.app.KeyguardManager.class);
        return resumed && !isFinishing() && !isDestroyed() && keyguard != null
                && !keyguard.isDeviceLocked() && !keyguard.isKeyguardLocked();
    }

    private void showVoiceConfirmation(String id) {
        ConfirmationCoordinator.VoiceConfirmation pending = app.actions.confirmations.pendingMiHome();
        if (pending == null || (id != null && !id.equals(pending.id()))) {
            Toast.makeText(this, "米家语音确认已失效", Toast.LENGTH_SHORT).show();
            return;
        }
        if (voiceConfirmationDialog != null) voiceConfirmationDialog.dismiss();
        String vehicle = app.brand.controls == null ? "" : app.widgets.liVehicle();
        voiceConfirmationDialog = dialogs.builder().setTitle("确认米家语音操作")
                .setMessage(app.brand.name + (vehicle.isEmpty() ? "" : " · " + vehicle) + " · " + pending.title())
                .setNegativeButton("取消指令", (dialog, which) -> app.actions.respondToVoiceConfirmation(pending, false, this::controlScreenReady))
                .setPositiveButton("确认执行", (dialog, which) -> app.actions.respondToVoiceConfirmation(pending, true, this::controlScreenReady))
                .show();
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

    private void showBatteryGuide() {
        dialogs.builder()
                .setTitle("省电策略设置")
                .setMessage("在「口袋车控」的应用信息中，打开「电池用量」或「省电策略」，选择「无限制」。"
                        + "如果系统提供的是「允许后台活动」，请开启它。"
                        + "\n\n小米手机也可从「省电与电池 → 应用智能省电」为口袋车控选择「无限制」。"
                        + "\n\n使用 Android 电池优化列表时，选中口袋车控并设为「不优化」。")
                .setNegativeButton("返回", null)
                .setNeutralButton("电池优化列表", (dialog, which) -> openBatteryOptimizationSettings())
                .setPositiveButton("打开应用信息", (dialog, which) -> openApplicationSettings())
                .show();
    }

    private void showNotificationKeepAliveGuide() {
        dialogs.builder().setTitle("通知监听保活")
                .setMessage("在通知使用权中授予口袋车控读取权限。若已经开启但仍提示读取失效，可关闭后重新开启。"
                        + "\n\n澎湃 OS、OriginOS、ColorOS 和 MagicOS 的入口会随型号变化。"
                        + "在系统设置搜索「自启动」「应用启动管理」或「允许后台活动」，允许口袋车控后台运行。"
                        + "再在应用信息的电池设置选择「无限制」或同类选项。")
                .setNegativeButton("返回", null)
                .setNeutralButton("打开应用信息", (dialog, which) -> openApplicationSettings())
                .setPositiveButton("通知使用权", (dialog, which) -> openNotificationAccess())
                .show();
    }

    private void showLockGuide() {
        if (app.hideFromRecents()) {
            dialogs.builder().setTitle("应用锁定引导")
                    .setMessage("请先关闭「从最近任务中隐藏」，再打开最近任务并锁定口袋车控的卡片。")
                    .setPositiveButton("知道了", null)
                    .show();
            return;
        }
        dialogs.builder()
                .setTitle("应用锁定引导")
                .setMessage("打开最近任务，找到「口袋车控」。长按卡片或打开卡片菜单，选择「锁定」或锁形图标。"
                        + "\n\n部分小米手机可在「手机管家 → 设置 → 优化加速 → 锁定任务」中开启。"
                        + "锁定后，一键清理时会保留这个任务。入口随手机系统而异。")
                .setPositiveButton("知道了", null)
                .show();
    }

    private void openBatteryOptimizationSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (ActivityNotFoundException unavailable) {
            openApplicationSettings();
        }
    }

    private void openApplicationSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
        } catch (ActivityNotFoundException unavailable) {
            toast("请在系统设置中搜索口袋车控");
        }
    }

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

    private KeyStep keyStep(GalaxyProximity galaxy) {
        boolean lynk = galaxy == null;
        if (lynk ? app.brand != BrandConfig.LYNKCO : app.loadedCarKey() != galaxy) return KeyStep.INACTIVE;
        if (lynk ? !app.lynkKey.supported() : !GalaxyProximity.supported()) return KeyStep.UNSUPPORTED;
        if (lynk ? app.lynkKey.run() != null : galaxy.running()) return KeyStep.MONITORING;
        if (app.widgets == null || app.widgets.primary() == null) return KeyStep.CARD;
        if (!app.isArmed()) return KeyStep.AUTHORIZATION;
        if (!lynk) return galaxy.matchesAuthorizedCard(galaxy.binding()) ? KeyStep.READY : KeyStep.KEY;
        var card = app.lynkKey.cardState();
        if (card == LynkKeyAutomation.CardState.LOADING) return KeyStep.LOADING;
        return app.lynkKey.addressReviewed() && card == LynkKeyAutomation.CardState.READY ? KeyStep.READY : KeyStep.KEY;
    }

    private void runKeyAction(GalaxyProximity galaxy) {
        if (!resumed || !keyPanel.isShown()) return;
        switch (keyStep(galaxy)) {
            case CARD -> {
                if (pendingBind != NO_WIDGET) return;
                if (app.widgets != null && app.widgets.probe()) bindWidget();
                else if (galaxy == null) openLynkApp();
                else openGalaxyApp();
            }
            case AUTHORIZATION -> toggleControl();
            case KEY -> {
                if (galaxy == null) learnLynkVehicle();
                else chooseGalaxyProximityKey(galaxy);
            }
            case READY -> startKeyMonitoring(galaxy);
            case MONITORING -> confirmStopKeyMonitoring(galaxy);
            case INACTIVE, UNSUPPORTED, LOADING -> { }
        }
    }

    private void startKeyMonitoring(GalaxyProximity galaxy) {
        if (!resumed || !keyPanel.isShown() || keyStep(galaxy) != KeyStep.READY) return;
        if (galaxy != null) {
            if (galaxy.hasEnabledAction() && hasGalaxyProximityPermissions(() -> startKeyMonitoring(galaxy))) {
                Toast.makeText(this, galaxy.start(this), Toast.LENGTH_SHORT).show();
            }
            return;
        }
        var key = app.lynkKey;
        if (!key.unlock() && !key.lock()) return;
        String address = key.address();
        var card = key.topCard();
        List<String> missing = new ArrayList<>(java.util.Arrays.asList(GalaxyKeyScan.missingPermissions(this)));
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!requestKeyPermissions(missing.toArray(new String[0]), () -> {
            if (address.equals(key.address()) && card != null && card.equals(key.topCard())) startKeyMonitoring(null);
        })) return;
        String message = key.start();
        Toast.makeText(this, message.isEmpty() ? "正在启动监测" : message, Toast.LENGTH_SHORT).show();
    }

    private void confirmStopKeyMonitoring(GalaxyProximity galaxy) {
        long session = galaxy == null ? 0 : galaxy.sessionId();
        var lynkRun = galaxy == null ? app.lynkKey.run() : null;
        dialogs.builder().setTitle("停止监测？")
                .setMessage("靠近自动解锁和离开自动上锁会暂停。钥匙档案和设置会保留，可随时点「启用监测」。")
                .setNegativeButton("取消", null)
                .setPositiveButton("停止监测", (dialog, which) -> {
                    if (!resumed || !keyPanel.isShown()) return;
                    if (galaxy == null && app.lynkKey.current(lynkRun)) app.lynkKey.stop();
                    else if (galaxy != null && app.loadedCarKey() == galaxy && galaxy.current(session)) galaxy.stop();
                }).show();
    }

    private boolean openLynkApp() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(BrandConfig.LYNKCO.packageName);
        if (launch != null) {
            try {
                startActivity(launch);
                return true;
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                // The app may have changed since lookup.
            }
        }
        toast("请安装并打开中国版领克 App");
        return false;
    }

    private void learnLynkVehicle() {
        var key = app.lynkKey;
        pendingLynkReturn = null;
        if (app.brand != BrandConfig.LYNKCO || !resumed || !keyPanel.isShown()) return;
        if (!hasGalaxyProximityPermissions(this::learnLynkVehicle)) return;
        var card = key.topCard();
        if (card == null) {
            toast("请先在首页授权顶部领克小组件，等待车辆信息加载");
            return;
        }
        if (key.run() == null) key.clearObservation();
        checkLynkVehicle(new LynkBindingReview(key.address(), card, key.run(),
                SystemClock.elapsedRealtime() + GALAXY_KEY_RETURN_TIMEOUT_MS));
    }

    private boolean currentLynkReview(LynkBindingReview review) {
        var key = app.lynkKey;
        return resumed && keyPanel.isShown() && app.brand == BrandConfig.LYNKCO && key.run() == review.run()
                && SystemClock.elapsedRealtime() <= review.expiresAt() && review.previous().equals(key.address())
                && review.card().equals(key.topCard());
    }

    private void resumeLynkKeyBinding() {
        var review = pendingLynkReturn;
        if (review == null) return;
        keyPanel.postDelayed(() -> {
            if (pendingLynkReturn == review && resumed) {
                pendingLynkReturn = null;
                if (currentLynkReview(review)) checkLynkVehicle(review);
            }
        }, GALAXY_KEY_RECHECK_DELAY_MS);
    }

    private void checkLynkVehicle(LynkBindingReview review) {
        if (!currentLynkReview(review)) return;
        var key = app.lynkKey;
        var snapshot = CarKeyConnections.read(this);
        var candidate = key.candidate(snapshot);
        var peer = candidate.peer();
        if (peer == null) {
            var help = dialogs.builder().setTitle(review.previous().isEmpty() ? "绑定蓝牙钥匙" : "核对车机").setMessage(candidate.state().lynkHint())
                    .setNegativeButton("返回", null)
                    .setPositiveButton("重新检测", (dialog, which) -> checkLynkVehicle(review));
            if (candidate.state().canOpenOfficialApp()) {
                help.setMessage(candidate.state().lynkHint() + "\n请在领克 App 连接本车钥匙，返回后会自动检测。")
                        .setNeutralButton("打开领克 App", (dialog, which) -> {
                            if (currentLynkReview(review) && openLynkApp()) pendingLynkReturn = review;
                        });
            }
            help.show();
            return;
        }
        if (review.run() == null && !review.previous().isEmpty() && !review.previous().equals(peer.address())) {
            var match = key.checkAddress(snapshot, SystemClock.elapsedRealtime());
            if (match == LynkKeyLink.Match.RESTORED) {
                app.changed();
                if (key.verifiedAddress(peer.address())) toast(key.status());
                else checkLynkVehicle(new LynkBindingReview(key.address(), review.card(), null, review.expiresAt()));
                return;
            }
            if (match == LynkKeyLink.Match.CHECKING_NAME) {
                pendingLynkReturn = review;
                keyPanel.postDelayed(() -> {
                    if (pendingLynkReturn == review) {
                        pendingLynkReturn = null;
                        checkLynkVehicle(review);
                    }
                }, KeyAddressObservation.RECHECK_MS);
                return;
            }
        }
        if (review.previous().equals(peer.address()) && key.verifiedAddress(peer.address())
                && key.matchesReviewedName(peer) && key.matchesWidget()) {
            dialogs.builder().setTitle("车机地址一致")
                    .setMessage("当前连接「" + peer.label() + "」与已绑定的车机一致。")
                    .setNegativeButton("关闭", null).show();
            return;
        }
        boolean sameCard = key.matchesWidget();
        boolean keep = sameCard && key.matchesReviewedName(peer) && (review.previous().equals(peer.address())
                || !snapshot.includes(review.previous()));
        var confirm = dialogs.builder().setTitle("确认是同一辆车")
                .setMessage(peer.label() + "\n请核对首页顶部的领克小组件属于这辆车。"
                        + (review.run() == null ? "" : "\n确认绑定后监测会暂停。"))
                .setNegativeButton("取消", null)
                .setPositiveButton(keep ? "确认同车" : "确认绑定", (dialog, which) -> saveLynkVehicle(review, peer, keep));
        if (keep && !review.previous().equals(peer.address())) {
            confirm.setNeutralButton("更换车辆", (dialog, which) -> saveLynkVehicle(review, peer, false));
        }
        confirm.show();
    }

    private void saveLynkVehicle(LynkBindingReview review, GalaxyKeyPeer peer, boolean keepSettings) {
        if (!currentLynkReview(review) || !app.lynkKey.bind(review.previous(), peer, review.card(), keepSettings, review.run())) {
            toast("设备、车卡或授权已变化，请重新识别本车");
        }
        updateHomeFeature(HomeFeature.BLUETOOTH_KEY);
    }

    private LinearLayout buildBluetoothKeyPanel() {
        boolean lynk = app.brand == BrandConfig.LYNKCO;
        GalaxyProximity proximity = lynk ? null : app.openCarKey();
        if (!lynk && proximity == null) {
            renderKeyPanel = null;
            LinearLayout card = panel();
            card.setVisibility(View.GONE);
            return card;
        }
        return buildKeyPanelViews(proximity, () -> keyCardContent(proximity));
    }

    record KeyCardContent(KeyStep step, String identity, String detail, GalaxyProximity.ScanState scan,
                          GalaxyProximity.Signal signal, boolean missingOfficialApp,
                          boolean unlock, boolean lock, boolean quickNotice) {}

    private KeyCardContent keyCardContent(GalaxyProximity proximity) {
        boolean lynk = proximity == null;
        KeyStep step = keyStep(proximity);
        boolean bound = step == KeyStep.READY || step == KeyStep.MONITORING;
        boolean missingOfficialApp = step == KeyStep.CARD && (app.widgets == null || !app.widgets.probe());
        boolean unlockOn = lynk ? app.lynkKey.unlock() : proximity.enabled(ControlDirection.UNLOCK);
        boolean lockOn = lynk ? app.lynkKey.lock() : proximity.enabled(ControlDirection.LOCK);
        boolean quickNoticeOn = !lynk && proximity.nearQuickNoticeEnabled();
        String currentStatus = lynk ? app.lynkKey.status() : proximity.status();
        String detail = switch (step) {
            case READY -> !unlockOn && !lockOn && !quickNoticeOn ? "开启要使用的自动动作或近距离车锁通知后即可启用监测。"
                    : "监测已暂停".equals(currentStatus) ? "" : currentStatus;
            case MONITORING -> lynk ? currentStatus : proximity.monitoringSummary();
            case UNSUPPORTED -> "自动监测需要支持低功耗蓝牙的 Android 12 或更新版本手机。";
            case LOADING -> "等待顶部小组件加载车辆信息";
            case AUTHORIZATION -> {
                boolean hasSavedKey = lynk ? app.lynkKey.addressReviewed() : proximity.binding() != null;
                if (!hasSavedKey) yield "";
                String savedLabel = lynk ? app.lynkKey.savedKeyLabel() : proximity.savedKeyLabel();
                yield "已保留蓝牙钥匙配置" + (savedLabel.isEmpty() ? "" : "（" + savedLabel + "）")
                        + "，当前默认未启用；请先开启「允许车控」，再手动启用监测。";
            }
            case KEY -> lynk && !app.lynkKey.address().isEmpty() ? "请核对本车与首页顶部小组件" : "";
            default -> "";
        };
        var scan = lynk ? app.lynkKey.scanState() : proximity.scanState();
        return new KeyCardContent(step, bound ? (lynk ? app.lynkKey.savedKeyLabel() : proximity.savedKeyLabel()) : "",
                detail, scan, lynk ? app.lynkKey.signal() : proximity.signal(), missingOfficialApp,
                unlockOn, lockOn, quickNoticeOn);
    }

    LinearLayout buildKeyPanelViews(GalaxyProximity proximity, java.util.function.Supplier<KeyCardContent> source) {
        boolean lynk = proximity == null;
        LinearLayout card = panel();
        String collapseKey = lynk ? LYNK_KEY_INFO_COLLAPSED : GALAXY_KEY_INFO_COLLAPSED;
        LinearLayout header = row();
        LinearLayout heading = column();
        TextView title = text("蓝牙钥匙", 18, INK, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        add(heading, title, 0);
        TextView state = text("", 12, MUTED, false);
        state.setSingleLine(true);
        state.setEllipsize(TextUtils.TruncateAt.END);
        themeStyles.bind(state, (view, palette) -> {
            ((TextView) view).setTextColor(new ColorStateList(BUTTON_STATES, new int[]{
                    foreground(MUTED, palette), foreground(MINT, palette), foreground(MUTED, palette)}));
        });
        add(heading, state, 1);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));

        TextView status = text("", 14, MUTED, false);
        status.setLineSpacing(dp(4), 1f);
        ScrollView information = new ScrollView(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                super.onMeasure(widthSpec, heightSpec);
                var lines = status.getLayout();
                int visibleLines = 4;
                if (status.getVisibility() == View.VISIBLE && lines != null && lines.getLineCount() > visibleLines) {
                    int hiddenHeight = lines.getHeight() - lines.getLineTop(visibleLines);
                    int viewport = getChildAt(0).getMeasuredHeight() - hiddenHeight + getPaddingTop() + getPaddingBottom();
                    setMeasuredDimension(getMeasuredWidth(), Math.min(getMeasuredHeight(), viewport));
                }
            }
        };
        information.setNestedScrollingEnabled(true);
        information.setScrollbarFadingEnabled(false);
        information.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        ImageButton disclosure = addHeaderIcon(header, R.drawable.ic_chevron_down, "收起蓝牙钥匙信息", () -> {
            boolean collapsed = homeDisplay.getBoolean(collapseKey, false);
            homeDisplay.edit().putBoolean(collapseKey, !collapsed).apply();
            information.scrollTo(0, 0);
            renderKeyPanel.run();
        });
        add(card, header, 0);

        TextView signal = text("", 13, MUTED, true);
        signal.setSingleLine(true);
        signal.setEllipsize(TextUtils.TruncateAt.END);
        signal.setFontFeatureSettings("tnum");
        themeStyles.bind(signal, (view, palette) -> ((TextView) view).setTextColor(new ColorStateList(BUTTON_STATES,
                new int[]{foreground(MUTED, palette), foreground(INK, palette), foreground(MUTED, palette)})));
        add(card, signal, 3);

        LinearLayout informationContent = column();
        TextView keyIdentity = text("", 13, MUTED, false);
        keyIdentity.setSingleLine(true);
        keyIdentity.setEllipsize(TextUtils.TruncateAt.END);
        add(informationContent, keyIdentity, 0);
        add(informationContent, status, 6);
        information.addView(informationContent, new ScrollView.LayoutParams(-1, -2));
        add(card, information, 4);
        LinearLayout switches = column();
        switches.setPadding(dp(12), dp(2), dp(12), dp(2));
        bindSurface(switches, CONTROL, 14);
        addSettingsRow(switches, "自动车锁方案", "地点、时段和控锁设置", () -> showUnlockProfiles(proximity));
        Switch unlock = addProximitySwitch(switches, "靠近自动解锁", proximity, ControlDirection.UNLOCK);
        View divider = new View(this);
        themeStyles.bind(divider, (view, palette) -> view.setBackgroundColor(
                palette == null ? 0x254fd0b7 : (palette.border() & 0x00ffffff) | 0x65000000));
        switches.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
        Switch lock = addProximitySwitch(switches, "离开自动上锁", proximity, ControlDirection.LOCK);
        Switch quickNotice = null;
        if (!lynk) {
            View divider2 = new View(this);
            themeStyles.bind(divider2, (view, palette) -> view.setBackgroundColor(
                    palette == null ? 0x254fd0b7 : (palette.border() & 0x00ffffff) | 0x65000000));
            switches.addView(divider2, new LinearLayout.LayoutParams(-1, dp(1)));
            quickNotice = addNearQuickNoticeSwitch(switches, proximity);
        }
        Switch finalQuickNotice = quickNotice;
        add(card, switches, 10);
        LinearLayout.LayoutParams switchesBounds = (LinearLayout.LayoutParams) switches.getLayoutParams();

        Button next = button("", () -> runKeyAction(proximity));
        add(card, next, 10);
        Button configure = button("自动车锁方案", () -> showUnlockProfiles(proximity), true);
        add(card, configure, 4);

        renderKeyPanel = () -> {
            if (!visitingKeyFromNotification && !showsHomeFeature(HomeFeature.BLUETOOTH_KEY)) {
                card.setVisibility(View.GONE);
                return;
            }
            KeyCardContent content = source.get();
            KeyStep step = content.step();
            if (step == KeyStep.INACTIVE) {
                card.setVisibility(View.GONE);
                return;
            }
            card.setVisibility(View.VISIBLE);
            boolean bound = step == KeyStep.READY || step == KeyStep.MONITORING;
            boolean monitoring = step == KeyStep.MONITORING;
            var scan = content.scan();
            var reading = content.signal();
            boolean unlockOn = content.unlock();
            boolean lockOn = content.lock();
            boolean quickNoticeOn = content.quickNotice();
            String detail = content.detail();
            boolean missingOfficialApp = content.missingOfficialApp();
            state.setActivated(scan.scanning() || monitoring);
            updateKeyText(state, keyPanelStateLabel(step, monitoring, scan, detail));
            signal.setVisibility(monitoring && (scan.scanning() || reading != null) ? View.VISIBLE : View.GONE);
            signal.setActivated(reading != null);
            updateKeyText(signal, reading == null ? "车机信号 · 等待测距" : reading.label());
            boolean collapsed = bound && homeDisplay.getBoolean(collapseKey, false);
            disclosure.setVisibility(bound ? View.VISIBLE : View.GONE);
            disclosure.setRotation(collapsed ? 0f : 180f);
            String disclosureLabel = collapsed ? "展开蓝牙钥匙信息" : "收起蓝牙钥匙信息";
            if (!TextUtils.equals(disclosure.getContentDescription(), disclosureLabel)) {
                disclosure.setContentDescription(disclosureLabel);
                disclosure.setTooltipText(disclosureLabel);
            }
            information.setVisibility(!collapsed && (bound || !detail.isEmpty()) ? View.VISIBLE : View.GONE);
            keyIdentity.setVisibility(bound ? View.VISIBLE : View.GONE);
            if (bound) updateKeyText(keyIdentity, content.identity());
            updateKeyText(status, detail);
            status.setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);
            updateKeyText(next, missingOfficialApp ? (lynk ? "打开领克 App" : "打开银河 App") : step.action);
            next.setActivated(step != KeyStep.MONITORING);
            boolean showAction = missingOfficialApp || step == KeyStep.KEY || bound;
            next.setVisibility(showAction ? View.VISIBLE : View.GONE);
            next.setEnabled((step != KeyStep.READY || unlockOn || lockOn || quickNoticeOn)
                    && (step != KeyStep.CARD || pendingBind == NO_WIDGET));
            configure.setVisibility(!bound && step != KeyStep.UNSUPPORTED ? View.VISIBLE : View.GONE);
            switches.setVisibility(bound ? View.VISIBLE : View.GONE);
            int switchesTopMargin = dp(collapsed ? 6 : 10);
            if (switchesBounds.topMargin != switchesTopMargin) {
                switchesBounds.topMargin = switchesTopMargin;
                switches.setLayoutParams(switchesBounds);
            }
            renderingKeySwitches = true;
            try {
                unlock.setChecked(bound && unlockOn);
                lock.setChecked(bound && lockOn);
                if (finalQuickNotice != null) finalQuickNotice.setChecked(bound && quickNoticeOn);
            } finally {
                renderingKeySwitches = false;
            }
        };
        renderKeyPanel.run();
        return card;
    }

    private static String keyPanelStateLabel(KeyStep step, boolean monitoring,
                                             GalaxyProximity.ScanState scan, String detail) {
        if (!monitoring) return step.title;
        if (scan == GalaxyProximity.ScanState.PAUSED && detail != null && !detail.isEmpty()) {
            String firstLine = detail.split("\\R", 2)[0].trim();
            int sep = firstLine.indexOf(" · ");
            String reason = sep > 0 ? firstLine.substring(0, sep).trim() : firstLine;
            if (!reason.isEmpty()) return "已暂停 · " + reason;
        }
        return "监测中 · " + scan.label;
    }

    private static void updateKeyText(TextView view, String next) {
        if (!TextUtils.equals(view.getText(), next)) view.setText(next);
    }

    private void showUnlockProfiles(GalaxyProximity proximity) {
        KeyStep step = keyStep(proximity);
        if (step == KeyStep.INACTIVE || step == KeyStep.UNSUPPORTED) return;
        boolean bound = step == KeyStep.READY || step == KeyStep.MONITORING;
        if (proximity != null) {
            unlockProfileDialogs = new GalaxyUnlockProfileDialogs(this, dialogs, proximity.unlockProfiles(),
                    () -> {
                        proximity.recheckMonitoring();
                        app.galaxyProximityChanged();
                    }, true, bound ? () -> chooseGalaxyProximityKey(proximity) : null,
                    this::openNotificationAccess, proximity::officialWakeEnabled, proximity::setOfficialWakeEnabled);
        } else {
            unlockProfileDialogs = new GalaxyUnlockProfileDialogs(this, dialogs, app.lynkKey.unlockProfiles(),
                    app.lynkKey::recheckMonitoring, false, bound ? this::learnLynkVehicle : null, this::openLynkApp,
                    app.lynkKey::officialWakeEnabled, app.lynkKey::setOfficialWakeEnabled);
        }
        unlockProfileDialogs.show();
    }

    private LinearLayout buildQuickTilesPanel() {
        LinearLayout card = panel();
        LinearLayout header = row();
        header.addView(text("控制中心快捷开关", 18, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        Switch option = styledSwitch("启用控制中心快捷开关");
        option.setChecked(app.quickTilesEnabled());
        header.addView(option, new LinearLayout.LayoutParams(-2, dp(48)));
        add(card, header, 0);
        add(card, text("使用官方小组件已映射的功能，操作前需解锁手机。", 13, MUTED, false), 2);
        LinearLayout picker = column();
        addSettingsRow(picker, "添加快捷开关", "选择要放入系统控制中心的功能", this::openQuickTilesPicker);
        add(card, picker, 0);
        picker.setVisibility(option.isChecked() ? View.VISIBLE : View.GONE);
        option.setOnCheckedChangeListener((view, checked) -> {
            app.setQuickTilesEnabled(checked);
            picker.setVisibility(checked ? View.VISIBLE : View.GONE);
        });
        return card;
    }

    private void openQuickTilesPicker() {
        if (!app.quickTilesEnabled()) {
            Toast.makeText(this, "请先启用控制中心快捷开关", Toast.LENGTH_SHORT).show();
            return;
        }

        Map<CarAction, BrandAdapter.Control> resolved = app.widgets == null
                ? Map.of() : QuickTiles.resolveControls(app.brand, app.widgets.resolve());
        List<CarAction> actions = new ArrayList<>();
        for (CarAction action : QuickTiles.supportedActions()) {
            BrandAdapter.Control mapped = resolved.get(action);
            if (mapped != null && mapped.target() != null) actions.add(action);
        }
        if (actions.isEmpty()) {
            Toast.makeText(this, "当前没有可添加的功能，请先绑定并刷新支持的官方小组件", Toast.LENGTH_LONG).show();
            return;
        }
        LinearLayout entries = column();
        ScrollView scroll = new ScrollView(dialogs.context());
        scroll.addView(entries);
        for (CarAction action : actions) {
            BrandAdapter.Control control = resolved.get(action);
            LinearLayout item = row();
            item.setMinimumHeight(dp(56));
            item.setPaddingRelative(dp(20), dp(6), dp(20), dp(6));
            ImageView icon = new ImageView(this);
            icon.setImageIcon(QuickTiles.displayIcon(app, action, control));
            themeStyles.bind(icon, (view, palette) -> ((ImageView) view).setColorFilter(foreground(MINT, palette)));
            item.addView(icon, new LinearLayout.LayoutParams(dp(26), dp(26)));
            String displayName = QuickTiles.pickerLabel(app.brand, action, control);
            String label = displayName + (control.ready() ? "" : " · " + control.blockedReason());
            TextView title = text(label, 15, INK, false);
            title.setPaddingRelative(dp(14), 0, 0, 0);
            item.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            item.setFocusable(true);
            add(entries, item, 0);
        }
        AlertDialog picker = dialogs.builder().setTitle("添加快捷开关").setView(scroll)
                .setNegativeButton("关闭", null).show();
        for (int i = 0; i < actions.size(); i++) {
            CarAction action = actions.get(i);
            entries.getChildAt(i).setOnClickListener(v -> {
                picker.dismiss();
                requestAddQuickTile(action);
            });
        }
    }

    private void requestAddQuickTile(CarAction action) {
        ComponentName component = QuickTiles.componentFor(this, action);
        if (component == null || !app.quickTilesEnabled()) return;
        var current = app.widgets == null ? null
                : QuickTiles.resolveControl(app.brand, app.widgets.resolve(), action);
        if (current == null || current.target() == null) {
            Toast.makeText(this, "卡片映射已变化，请重新选择功能", Toast.LENGTH_SHORT).show();
            return;
        }
        String tileLabel = QuickTiles.pickerLabel(app.brand, action, current);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            StatusBarManager statusBar = getSystemService(StatusBarManager.class);
            if (statusBar != null) try {
                statusBar.requestAddTileService(
                        component,
                        tileLabel,
                        QuickTiles.displayIcon(app, action, current),
                        getMainExecutor(),
                        resultCode -> {
                            String message = switch (resultCode) {
                                case StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                                        "已将「" + tileLabel + "」添加到控制中心";
                                case StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                                        "控制中心已存在「" + tileLabel + "」";
                                default -> "请下拉控制中心点「编辑」添加「" + tileLabel + "」";
                            };
                            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
                        });
                return;
            } catch (RuntimeException unavailable) {
                // Some vendor control centers only support adding tiles manually.
            }
        }
        dialogs.builder().setTitle("添加「" + action.label + "」")
                .setMessage("请下拉系统控制中心，点击「编辑」后将「" + action.label + "」拖入快捷开关栏。")
                .setPositiveButton("知道了", null)
                .show();
    }
    private Switch addProximitySwitch(LinearLayout content, String label, GalaxyProximity proximity, ControlDirection direction) {
        LinearLayout line = row();
        line.addView(text(label, 15, INK, false), new LinearLayout.LayoutParams(0, -2, 1));
        Switch toggle = styledSwitch(label);
        toggle.setOnCheckedChangeListener((button, checked) -> {
            if (renderingKeySwitches) return;
            if (proximity == null && app.brand == BrandConfig.LYNKCO) app.lynkKey.setEnabled(direction, checked);
            else if (proximity != null && app.loadedCarKey() == proximity) proximity.setEnabled(direction, checked);
        });
        line.addView(toggle, new LinearLayout.LayoutParams(-2, dp(48)));
        add(content, line, 0);
        return toggle;
    }

    private Switch addNearQuickNoticeSwitch(LinearLayout content, GalaxyProximity proximity) {
        LinearLayout line = row();
        line.addView(text("近距离车锁通知", 15, INK, false), new LinearLayout.LayoutParams(0, -2, 1));
        Switch toggle = styledSwitch("近距离车锁通知");
        toggle.setOnCheckedChangeListener((button, checked) -> {
            if (renderingKeySwitches) return;
            if (proximity != null && app.loadedCarKey() == proximity) {
                proximity.setNearQuickNoticeEnabled(checked);
            }
        });
        line.addView(toggle, new LinearLayout.LayoutParams(-2, dp(48)));
        add(content, line, 0);
        add(content, text("蓝牙范围内持续显示，靠近后展开通知可上锁、解锁。操作前需要解锁手机。"
                + (Build.VERSION.SDK_INT >= 36 ? "支持实况通知。" : ""), 12, MUTED, false), 2);
        return toggle;
    }

    private boolean hasGalaxyProximityPermissions(Runnable continueAction) {
        return requestKeyPermissions(keyPermissionsMissing(), continueAction);
    }

    private boolean requestKeyPermissions(String[] missing, Runnable continueAction) {
        if (missing.length == 0) return true;
        afterGalaxyPermissions = continueAction;
        galaxyPermissionsGranted = false;
        requestPermissions(missing, GALAXY_PROXIMITY_REQUEST);
        return false;
    }

    private String[] keyPermissionsMissing() {
        if (app.brand == BrandConfig.LYNKCO && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return canConnectBluetooth() ? new String[0] : new String[]{Manifest.permission.BLUETOOTH_CONNECT};
        }
        return GalaxyKeyScan.missingPermissions(this);
    }

    private void continueGalaxyPermissionAction() {
        if (!resumed || !galaxyPermissionsGranted || afterGalaxyPermissions == null) return;
        Runnable action = afterGalaxyPermissions;
        afterGalaxyPermissions = null;
        galaxyPermissionsGranted = false;
        action.run();
    }

    private record GalaxyKeyBindingReview(GalaxyProximity proximity, GalaxyProximity.Binding previousBinding,
                                          int cardId, String signature) {}

    private record GalaxyKeyBindingReturn(GalaxyKeyBindingReview review, long expiresAt) {}

    private void chooseGalaxyProximityKey(GalaxyProximity proximity) {
        if (!resumed || !keyPanel.isShown() || app.loadedCarKey() != proximity) return;
        pendingGalaxyKeyReturn = null;
        if (!app.isArmed()) {
            Toast.makeText(this, "请先核对银河官方卡片并开启允许车控", Toast.LENGTH_LONG).show();
            return;
        }
        int cardId = app.widgets.primary().id;
        String signature = app.widgets.galaxyKeyCardSignature();
        if (signature.isEmpty()) {
            Toast.makeText(this, "请刷新能显示车辆图的银河官方卡片", Toast.LENGTH_LONG).show();
            return;
        }
        checkGalaxyKeyBinding(new GalaxyKeyBindingReview(proximity, proximity.binding(), cardId, signature));
    }

    private boolean isCurrentGalaxyKeyReview(GalaxyKeyBindingReview review) {
        return resumed && keyPanel.isShown() && app.loadedCarKey() == review.proximity()
                && review.proximity().binding() == review.previousBinding() && app.isArmed()
                && app.widgets.primary().id == review.cardId()
                && app.widgets.galaxyKeyCardSignature().equals(review.signature());
    }

    private void checkGalaxyKeyBinding(GalaxyKeyBindingReview review) {
        checkGalaxyKeyBinding(review, false);
    }

    private void checkGalaxyKeyBinding(GalaxyKeyBindingReview review, boolean retriedNameCheck) {
        if (!isCurrentGalaxyKeyReview(review)) {
            if (!retriedNameCheck && resumed && keyPanel.isShown()) toast("车辆卡片或授权已变化，请重新核对绑定");
            return;
        }
        if (!hasGalaxyProximityPermissions(() -> checkGalaxyKeyBinding(review, retriedNameCheck))) return;
        GalaxyProximity proximity = review.proximity();
        CarKeyConnections.Candidate candidate = proximity.findKeyCandidate();
        if (candidate.peer() != null) {
            if (proximity.isSameNamedNewAddress(review.previousBinding(), candidate.peer())) {
                GalaxyProximity.AddressCheck check = proximity.checkConnectedAddress(review.previousBinding(), SystemClock.elapsedRealtime(),
                        proximity.canUseOfficialNotifications());
                if (proximity.binding() != review.previousBinding()) {
                    proximity.recheckMonitoring();
                    Toast.makeText(this, check.detail(), Toast.LENGTH_SHORT).show();
                    return;
                }
                if (check.checkingName() && !retriedNameCheck) {
                    keyPanel.postDelayed(() -> checkGalaxyKeyBinding(review, true), KeyAddressObservation.RECHECK_MS);
                    return;
                }
            }
            confirmGalaxyKeyBinding(review, candidate.peer());
            return;
        }
        String guide = candidate.state().detail
                + (candidate.state().canOpenOfficialApp()
                ? "\n\n首次连接建议：\n1. 点「打开银河 App」靠近车辆等待钥匙显示已连接；\n2. 返回本页面后会自动复检并完成身份绑定。"
                : "");
        AlertDialog.Builder help = dialogs.builder().setTitle("首次连接引导 · 暂无法绑定钥匙")
                .setMessage(guide)
                .setNegativeButton("返回", null)
                .setPositiveButton("重新检测", (dialog, which) -> checkGalaxyKeyBinding(review));
        if (candidate.state().canOpenOfficialApp()) {
            help.setNeutralButton("打开银河 App", (dialog, which) -> {
                if (isCurrentGalaxyKeyReview(review) && openGalaxyApp()) {
                    pendingGalaxyKeyReturn = new GalaxyKeyBindingReturn(review,
                            SystemClock.elapsedRealtime() + GALAXY_KEY_RETURN_TIMEOUT_MS);
                }
            });
        }
        help.show();
    }

    private void confirmGalaxyKeyBinding(GalaxyKeyBindingReview review, GalaxyKeyPeer key) {
        GalaxyProximity proximity = review.proximity();
        if (proximity.canUpdateAddress(review.previousBinding(), key)) {
            boolean changed = !review.previousBinding().address().equals(key.address());
            String message = changed
                    ? "已保存：" + proximity.savedKeyLabel() + "\n当前连接：" + key.label()
                            + "\n\n请核对当前连接是否属于小组件中的这辆车。确认同车后会保留已有开关和自动车锁方案。"
                    : "当前连接「" + key.label() + "」与已保存的车机地址一致。";
            AlertDialog.Builder check = dialogs.builder().setTitle(changed ? "核对新的车机地址" : "车机地址一致")
                    .setMessage(message).setNegativeButton("返回", null)
                    .setNeutralButton("更换车辆", (dialog, which) -> confirmNewGalaxyKeyBinding(review, key));
            if (changed) check.setPositiveButton("确认同车", (dialog, which) -> {
                String result = isCurrentGalaxyKeyReview(review) ? proximity.confirmAddress(review.previousBinding(), key)
                        : "车辆卡片或授权已变化，请重新核对";
                Toast.makeText(this, result, Toast.LENGTH_LONG).show();
            });
            check.show();
            return;
        }
        confirmNewGalaxyKeyBinding(review, key);
    }

    private void confirmNewGalaxyKeyBinding(GalaxyKeyBindingReview review, GalaxyKeyPeer key) {
        dialogs.builder().setTitle("确认是同一辆车")
                .setMessage("请确认「" + key.label() + "」对应当前银河小组件里的车辆。"
                        + "无法确认设备归属时请取消。试测期间请保持当前账号下的单车配置。"
                        + (review.previousBinding() != null ? "更换车辆后清除原车地址，并关闭两个自动动作。" : ""))
                .setNegativeButton("取消", null).setPositiveButton("确认绑定", (dialog, which) -> {
                    if (isCurrentGalaxyKeyReview(review)) {
                        Toast.makeText(this, review.proximity().bind(key, review.cardId(), review.signature()),
                                Toast.LENGTH_LONG).show();
                    } else {
                        toast("车辆卡片或授权已变化，请重新核对绑定");
                    }
                }).show();
    }

    private void resumeGalaxyKeyBinding() {
        GalaxyKeyBindingReturn request = pendingGalaxyKeyReturn;
        if (request == null) return;
        keyPanel.postDelayed(() -> {
            if (!resumed || pendingGalaxyKeyReturn != request) return;
            pendingGalaxyKeyReturn = null;
            if (SystemClock.elapsedRealtime() <= request.expiresAt() && isCurrentGalaxyKeyReview(request.review())) {
                checkGalaxyKeyBinding(request.review());
            }
        }, GALAXY_KEY_RECHECK_DELAY_MS);
    }

    private boolean openGalaxyApp() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(BrandConfig.GALAXY.packageName);
        if (launch != null) {
            try {
                startActivity(launch);
                return true;
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                // Show the same guidance if the app was changed after the lookup.
            }
        }
        Toast.makeText(this, "请在手机打开银河官方 App", Toast.LENGTH_SHORT).show();
        return false;
    }

    private void toggleService() {
        if (app.hasService()) {
            app.setWearServiceEnabled(false);
            stopService(new Intent(this, BandService.class));
            return;
        }
        requestWearCommunication();
    }

    private void requestWearCommunication() {
        List<String> permissions = new ArrayList<>();
        if (!canConnectBluetooth()) {
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !getPreferences(MODE_PRIVATE).getBoolean("askedNotifications", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("askedNotifications", true).apply();
            permissions.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (permissions.isEmpty()) startBandService();
        else requestPermissions(permissions.toArray(new String[0]), BLUETOOTH_REQUEST);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == GalaxyUnlockProfileDialogs.LOCATION_REQUEST) {
            if (unlockProfileDialogs != null) unlockProfileDialogs.locationPermissionResult();
            return;
        }
        if (request == GALAXY_PROXIMITY_REQUEST) {
            galaxyPermissionsGranted = grants.length > 0 && java.util.Arrays.stream(grants)
                    .allMatch(grant -> grant == PackageManager.PERMISSION_GRANTED) && keyPermissionsMissing().length == 0;
            if (galaxyPermissionsGranted) continueGalaxyPermissionAction();
            else {
                afterGalaxyPermissions = null;
                String notice = Build.VERSION.SDK_INT >= 31 ? "请在系统设置中授予附近设备权限"
                        : "请在系统设置中授予蓝牙检测所需的位置权限";
                if (java.util.Arrays.asList(permissions).contains(Manifest.permission.POST_NOTIFICATIONS)
                        && GalaxyKeyScan.missingPermissions(this).length == 0) notice = "请允许显示监测通知后再启用监测";
                Toast.makeText(this, notice, Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (request != BLUETOOTH_REQUEST) return;
        if (!canConnectBluetooth()) {
            toast("请在系统设置里允许连接附近设备");
            return;
        }
        startBandService();
    }

    private boolean canConnectBluetooth() {
        return Build.VERSION.SDK_INT < 31
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private void startBandService() {
        try {
            startForegroundService(new Intent(this, BandService.class));
        } catch (RuntimeException unavailable) {
            app.note("穿戴通信待恢复", "系统未能启动通信，请检查附近设备权限后重新打开 App", true);
            toast("系统未能启动手环通信");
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

    private void showWidgetManagement() {
        if (app.needsBrandSelection()) {
            chooseBrand();
            return;
        }
        if (app.widgets == null) return;
        GalaxyWidgets.Card card = app.widgets.primary();
        if (card == null) {
            setSettingsOpen(false);
            bindWidget();
            return;
        }
        boolean canConfig = app.widgets.canConfigure(card);
        String[] actions = canConfig
                ? new String[]{"配置小组件", "重新绑定小组件", "导出适配诊断快照", "移除当前小组件"}
                : new String[]{"重新绑定小组件", "导出适配诊断快照", "移除当前小组件"};
        dialogs.builder()
                .setTitle(app.brand.name + "官方小组件")
                .setItems(actions, (dialog, which) -> {
                    int index = canConfig ? which : which + 1;
                    if (index == 0) {
                        setSettingsOpen(false);
                        openWidgetConfiguration();
                    } else if (index == 1) {
                        setSettingsOpen(false);
                        confirmRebindWidget();
                    } else if (index == 2) {
                        if (probeSandbox != null) probeSandbox.openActiveBrandSnapshot();
                    } else {
                        dialogs.builder()
                                .setTitle("移除" + app.brand.name + "小组件")
                                .setMessage((app.isArmed() ? "将关闭当前车控授权，并" : "将")
                                        + "从口袋车控移除当前小组件卡片。")
                                .setNegativeButton("取消", null)
                                .setPositiveButton("移除", (confirm, button) -> {
                                    app.disarm();
                                    app.widgets.remove(card.id);
                                    setSettingsOpen(false);
                                    updateScreen();
                                })
                                .show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    void openProbeSandbox() {
        if (probeSandbox != null) probeSandbox.openProbeSandbox();
    }

    void bindActiveBrandWidgetFromSettings() {
        setSettingsOpen(false);
        bindWidget();
    }

    private void showSnapshotAndSandboxMenu() {
        if (probeSandbox == null) return;
        boolean hasActiveBrand = !app.needsBrandSelection() && app.widgets != null && app.widgets.primary() != null;
        String activeLabel = hasActiveBrand
                ? "导出" + app.brand.name + "当前小组件快照"
                : "导出当前品牌小组件快照（需先绑定）";
        String sandboxLabel = probeSandbox.hasActiveProbeWidget()
                ? "未收录品牌探测沙盒（进行中）"
                : "未收录品牌探测沙盒（只读挂载采样）";
        dialogs.builder()
                .setTitle("适配快照与探测沙盒")
                .setItems(new String[]{activeLabel, sandboxLabel}, (dialog, which) -> {
                    if (which == 0) probeSandbox.openActiveBrandSnapshot();
                    else probeSandbox.openProbeSandbox();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    @Override protected void onActivityResult(int request, int resultCode, Intent data) {
        super.onActivityResult(request, resultCode, data);
        if (probeSandbox != null && probeSandbox.onActivityResult(request, resultCode, data)) return;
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
        } else if (request == EXPORT_DIAGNOSTICS_REQUEST && resultCode == RESULT_OK && data != null && data.getData() != null) {
            try (java.io.OutputStream out = getContentResolver().openOutputStream(data.getData())) {
                if (out == null) throw new java.io.IOException("Output stream unavailable");
                out.write(app.exportDiagnostics().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                toast("已导出脱敏诊断包");
            } catch (java.io.IOException failed) {
                toast("导出失败：" + failed.getMessage());
            }
        }
    }

    private void showWidget(GalaxyWidgets.Card card) {
        ViewGroup.LayoutParams bounds = widgetContainer.getLayoutParams();
        int targetHeight = dp(app.brand.heightDp);
        if (bounds != null && bounds.height != targetHeight) {
            bounds.height = targetHeight;
            widgetContainer.setLayoutParams(bounds);
        }
        widgetContainer.setVisibility(card == null ? View.GONE : View.VISIBLE);
        lynkSample.setVisibility(card != null && app.brand == BrandConfig.LYNKCO ? View.VISIBLE : View.GONE);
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
        } catch (org.json.JSONException invalid) {
            toast("暂时无法生成领克卡片采样");
        }
    }

    int dp(int size) { return Math.round(getResources().getDisplayMetrics().density * size); }
    private void openWifiPanel() {
        Intent intent = Build.VERSION.SDK_INT >= 29
                ? new Intent(android.provider.Settings.Panel.ACTION_WIFI)
                : new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS);
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(this, "无法打开系统 Wi-Fi 面板", Toast.LENGTH_SHORT).show();
        }
    }

    void toast(String value) {
        app.note(value, "", false);
        if (!isFinishing() && !isDestroyed()) {
            Toast.makeText(this, value, Toast.LENGTH_SHORT).show();
        }
    }

    private LinearLayout column() {
        LinearLayout value = new LinearLayout(this);
        value.setOrientation(LinearLayout.VERTICAL);
        return value;
    }

    private LinearLayout row() {
        LinearLayout value = new LinearLayout(this);
        value.setGravity(Gravity.CENTER_VERTICAL);
        return value;
    }

    private LinearLayout panel() {
        LinearLayout value = column();
        value.setPadding(dp(16), dp(14), dp(16), dp(16));
        bindSurface(value, PANEL, 18);
        return value;
    }

    private void add(LinearLayout parent, View child, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        parent.addView(child, params);
    }

    private TextView text(String value, int size, int color, boolean strong) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        themeStyles.bind(view, (target, palette) -> ((TextView) target).setTextColor(foreground(color, palette)));
        if (strong) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private TextView photoText(String value, int size, int color, boolean strong) {
        TextView view = text(value, size, color, strong);
        themeStyles.bind(view, (target, palette) -> ((TextView) target).setTextColor(
                palette == null ? color : color == MINT ? 0xffb5f1df : 0xfff3f8fc));
        return view;
    }

    private Button button(String title, Runnable clicked) {
        return button(title, clicked, false);
    }

    private ImageButton addHeaderIcon(LinearLayout row, int icon, String label, Runnable clicked) {
        return addHeaderIcon(row, icon, label, clicked, false);
    }

    private ImageButton addHeaderIcon(LinearLayout row, int icon, String label, Runnable clicked, boolean overPhoto) {
        ImageButton button = new ImageButton(this);
        button.setContentDescription(label);
        button.setTooltipText(label);
        button.setImageResource(icon);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setPadding(0, 0, 0, 0);
        button.setStateListAnimator(null);
        button.setElevation(0f);
        themeStyles.bind(button, (view, palette) -> {
            int tint = overPhoto && palette != null ? 0xfff3f8fc : foreground(INK, palette);
            ((ImageButton) view).setImageTintList(ColorStateList.valueOf(tint));
            applyButtonBackground(view, palette, true);
        });
        button.setOnClickListener(view -> clicked.run());
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(dp(48), dp(48));
        bounds.setMarginStart(dp(6));
        row.addView(button, bounds);
        return button;
    }

    private Button button(String title, Runnable clicked, boolean quiet) {
        Button button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextSize(quiet ? 13 : 14);
        button.setMinHeight(dp(46));
        button.setMinimumHeight(dp(46));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        int horizontal = dp(quiet ? 8 : 13);
        button.setPadding(horizontal, dp(6), horizontal, dp(6));
        button.setStateListAnimator(null);
        button.setElevation(0f);
        themeStyles.bind(button, (target, palette) -> {
            if (quiet) ((Button) target).setTextColor(palette == ThemeStyles.DAY ? palette.ink()
                    : palette == null ? MUTED : 0xffdce6ed);
            else ((Button) target).setTextColor(new ColorStateList(BUTTON_STATES, new int[]{
                    foreground(0xff81939a, palette), foreground(MINT, palette), foreground(INK, palette)}));
            applyButtonBackground(target, palette, quiet);
        });
        button.setOnClickListener(view -> clicked.run());
        return button;
    }

    private void applyButtonBackground(View view, ThemeStyles.Palette palette, boolean quiet) {
        int ripple = quiet && palette != ThemeStyles.DAY ? 0x25ffffff
                : (foreground(MINT, palette) & 0x00ffffff) | 0x29000000;
        if (quiet) {
            view.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), null, rounded(Color.WHITE, 12)));
            return;
        }
        int control = surfaceColor(CONTROL, palette);
        GradientDrawable surface = rounded(control, 12);
        surface.setColor(new ColorStateList(BUTTON_STATES, new int[]{control, surfaceColor(PRIMARY_CONTROL, palette), control}));
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), surface, null));
    }

    private void bindSurface(View view, int color, int radius) {
        themeStyles.bind(view, (target, palette) -> target.setBackground(rounded(surfaceColor(color, palette), radius)));
    }

    private Switch styledSwitch(String description) {
        Switch toggle = new Switch(this);
        toggle.setContentDescription(description);
        themeStyles.bind(toggle, (view, palette) -> ((Switch) view).setThumbTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{foreground(MINT, palette), foreground(MUTED, palette)})));
        return toggle;
    }

    private static int foreground(int color, ThemeStyles.Palette palette) {
        if (palette == null) return color;
        if (color == MINT) return palette.accent();
        if (color == MUTED || color == 0xff81939a) return palette.muted();
        if (color == 0xffffbd69) return palette == ThemeStyles.DAY ? 0xff8d4b13 : color;
        return palette.ink();
    }

    private static int surfaceColor(int color, ThemeStyles.Palette palette) {
        if (palette == null) return color;
        if (color == BG) return palette.background();
        if (color == PANEL) return palette == ThemeStyles.DAY ? 0xe6f5f9fc : 0xe6132132;
        if (color == PRIMARY_CONTROL) return palette.primary();
        if (color == 0xff3a3028) return palette == ThemeStyles.DAY ? 0xfff6e7d6 : color;
        return palette.control();
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

}
