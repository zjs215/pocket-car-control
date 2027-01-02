package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.os.Build;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.LauncherIcons;
import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.AnchoredGlassBarHost;
import com.otrong.carcontrol.handheld.BackdropBlurView;
import com.otrong.carcontrol.handheld.HandheldMotion;

import java.util.List;
import java.util.Map;

/**
 * Builds and synchronizes the secondary phone Settings screen, home-feature visibility/order,
 * consolidated background keep-alive & permissions hub, combined recents-hide & task-lock card,
 * and streamlined About section.
 */
final class SettingsPageController {
    private static final String HOME_FEATURE_ORDER = "order";
    private static final String HOME_LEDGER_VISIBLE = "ledger";
    static final String DEFAULT_LAUNCHER_ALIAS = "com.garage.bandcontrol.MainActivity";

    static final String KEEP_ALIVE_HUB_ROW_TITLE = "保活体检与权限设置";
    static final String RECENT_TASKS_CARD_TITLE = "从最近任务中隐藏";
    static final String RECENT_TASKS_LOCK_PILL_LABEL = "锁定教程";
    static final String FEEDBACK_HUB_ROW_TITLE = FeedbackDialog.HUB_DIALOG_TITLE;
    static final String REAR_SCREEN_SETTINGS_ROW_TITLE = "小米妙享 / 百变背屏";

    static List<LauncherIcons.Option> phoneLauncherIconOptions() {
        return LauncherIcons.phoneOptions(
                DEFAULT_LAUNCHER_ALIAS,
                R.mipmap.ic_launcher,
                R.mipmap.ic_launcher_scooter_purple,
                R.mipmap.ic_launcher_scooter_mint,
                R.mipmap.ic_launcher_mono,
                R.mipmap.ic_launcher_coral,
                R.mipmap.ic_launcher_cobalt);
    }

    interface Host {
        void closeSettings();
        void openVehicleGarage();
        String garageSettingsSubtitle();
        void chooseBrand();
        void showBrandIcon(TextView view, BrandConfig brand, int sizeDp);
        void openPhoneTheme();
        void openLauncherIcons(Runnable onChanged);
        void openLedger();
        void openConfigBackup();
        void setLedgerEnabled(boolean enabled);
        void updateLedgerSpacing();
        void onHomeFeatureToggled(HomeFeature feature, boolean checked);
        void onHomeLayoutModeChanged(HomeLayoutMode.Mode mode);
        void onPhoneGlassEffectChanged(boolean enabled);
        void bindWidget();
        void openWidgetConfiguration();
        void confirmRebindWidget();
        void updateScreen();
        void showBatteryGuide();
        void showLockGuide();
        void showNotificationKeepAliveGuide();
        String keepAliveReminderSubtitle();
        void openKeepAliveReminderManager();
        void reopenOnboardingChecklist();
        void openShizukuSettings();
        void openRuntimeLogs();
        void checkForUpdates();
        String officialNoticesSubtitle();
        void openOfficialNotices();
        boolean isRearScreenSupported();
        String rearScreenSettingsSubtitle();
        void openRearScreenSettings();
    }

    private final Activity activity;
    private final GarageApp app;
    private final SharedPreferences homeDisplay;
    private final ThemeDialogs dialogs;
    private final PhoneUiKit ui;
    private final WidgetProbeSandbox probeSandbox;
    private final Host host;

    private final List<HomeFeature> homeFeatureOrder;
    private TextView classicOrderTitleView;
    private ReorderableRows homeFeatureSettings;
    private LinearLayout homeFeaturesContainer;
    private Map<HomeFeature, View> homeFeaturePanels;

    private TextView garageManageSetting;
    private TextView brandSetting;
    private TextView vehicleNameSetting;
    private TextView widgetManageSetting;
    private TextView smartAlertsSetting;
    private TextView phoneThemeSetting;
    private TextView launcherIconSetting;
    private Switch nativeCockpitSwitch;
    private TextView rearScreenSetting;
    private Switch phoneGlassSwitch;
    private Button threeTabModeBtn;
    private Button classicModeBtn;
    private TextView layoutModeHintView;
    private Switch hideFromRecentsSwitch;
    private TextView keepAliveReminderSetting;
    private TextView lockGuideStatus;
    private TextView shizukuSetting;
    private TextView updateVersionStatus;
    private TextView officialNoticesSetting;
    private TextView myFeedbackSetting;
    private volatile boolean syncingFeedbackSummary;

    SettingsPageController(Activity activity, GarageApp app, SharedPreferences homeDisplay,
                           ThemeDialogs dialogs, PhoneUiKit ui, WidgetProbeSandbox probeSandbox, Host host) {
        this.activity = activity;
        this.app = app;
        this.homeDisplay = homeDisplay;
        this.dialogs = dialogs;
        this.ui = ui;
        this.probeSandbox = probeSandbox;
        this.host = host;
        this.homeFeatureOrder = HomeFeature.parseOrder(homeDisplay.getString(HOME_FEATURE_ORDER, ""));
    }

    List<HomeFeature> homeFeatureOrder() {
        return homeFeatureOrder;
    }

    TextView phoneThemeSettingView() {
        return phoneThemeSetting;
    }

    void bindHomeFeatures(LinearLayout container, Map<HomeFeature, View> panels) {
        this.homeFeaturesContainer = container;
        this.homeFeaturePanels = panels;
    }

    boolean showsHomeLedger() {
        return showsHomeLedger(homeDisplay);
    }

    static boolean showsHomeLedger(SharedPreferences homeDisplay) {
        return homeDisplay.getBoolean(HOME_LEDGER_VISIBLE, false);
    }

    boolean showsHomeFeature(HomeFeature feature) {
        return resolveClassicFeatureChecked(homeDisplay, feature);
    }

    static boolean resolveClassicFeatureChecked(SharedPreferences homeDisplay, HomeFeature feature) {
        if (feature == null) return false;
        if (homeDisplay == null) return true;
        if (feature == HomeFeature.NFC_AUTOMATION && !homeDisplay.contains(HomeFeature.NFC_AUTOMATION.key)) {
            return homeDisplay.getBoolean(HomeFeature.QUICK_TILES.key, true);
        }
        return homeDisplay.getBoolean(feature.key, true);
    }

    View buildSettingsScreen() {
        FrameLayout page = new FrameLayout(activity);
        page.setClickable(true);
        page.setAccessibilityPaneTitle("设置");
        int horizontal = ui.dp(GalaxyWidgets.screenPaddingDp(activity));

        FrameLayout sceneLayer = new FrameLayout(activity);
        ui.bindSurface(sceneLayer, PhoneUiKit.BG, 0);

        ScrollView scroll = new ScrollView(activity);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout fields = ui.column();
        fields.setPadding(horizontal, ui.dp(74), horizontal, ui.dp(24));
        scroll.addView(fields, new ScrollView.LayoutParams(-1, -2));
        sceneLayer.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        page.addView(sceneLayer, new FrameLayout.LayoutParams(-1, -1));

        AnchoredGlassBarHost headerGlassHost =
                new AnchoredGlassBarHost(activity);
        BackdropBlurView topBlurView =
                new BackdropBlurView(activity, ui.dp(22), 0f);
        topBlurView.setSourceView(sceneLayer);
        topBlurView.setAlpha(0f);
        topBlurView.setVisibility(View.INVISIBLE);
        headerGlassHost.addView(topBlurView, new FrameLayout.LayoutParams(-1, -1));

        View topChromeOverlay = new View(activity);
        topChromeOverlay.setAlpha(0f);
        topChromeOverlay.setVisibility(View.INVISIBLE);
        topChromeOverlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        headerGlassHost.addView(topChromeOverlay, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout headerColumn = ui.column();
        FrameLayout header = new FrameLayout(activity);
        header.setPadding(horizontal, ui.dp(10), horizontal, ui.dp(10));
        header.addView(ui.button("返回", host::closeSettings),
                new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));
        TextView title = ui.text("设置", 21, PhoneUiKit.INK, true);
        title.setAccessibilityHeading(true);
        header.addView(title, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        headerColumn.addView(header, new LinearLayout.LayoutParams(-1, -2));

        View headerDivider = new View(activity);
        headerDivider.setAlpha(0f);
        headerDivider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        headerColumn.addView(headerDivider, new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(1))));

        headerGlassHost.addView(headerColumn, new FrameLayout.LayoutParams(-1, -2));
        headerGlassHost.setAnchorContentView(headerColumn);
        page.addView(headerGlassHost, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        final ThemeStyles.Palette[] activeHeaderPalette = new ThemeStyles.Palette[1];
        final int[] insetsBounds = new int[4];
        Runnable syncHeader = () -> {
            float fraction = HandheldMotion.headerCollapseFraction(
                    scroll.getScrollY(), Math.max(1, ui.dp(48)));
            boolean showChrome = fraction > 0.005f;
            boolean glass = ui.isGlassEffectEnabled();
            topBlurView.setBlurEnabled(glass);
            boolean liveBlur = glass && topBlurView.isLiveBlurActive();
            topChromeOverlay.setBackgroundColor(
                    MiuixUiPrimitives.glassChromeFill(activeHeaderPalette[0], glass, liveBlur));

            float scale = 1.0f - 0.05f * fraction;
            if (title.getWidth() > 0) {
                title.setPivotX(title.getWidth() / 2f);
                title.setPivotY(title.getHeight() / 2f);
            }
            title.setScaleX(scale);
            title.setScaleY(scale);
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
        };

        Runnable syncFieldsPadding = () -> {
            int measuredHeader = headerColumn.getHeight();
            int topPad = (measuredHeader > 0 ? measuredHeader : (ui.dp(62) + insetsBounds[1])) + ui.dp(10);
            fields.setPadding(
                    horizontal + insetsBounds[0],
                    topPad,
                    horizontal + insetsBounds[2],
                    ui.dp(24) + insetsBounds[3]);
        };

        headerColumn.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if ((b - t) != (ob - ot)) {
                syncFieldsPadding.run();
            }
        });
        scroll.setOnScrollChangeListener((v, sx, sy, osx, osy) -> syncHeader.run());

        ui.themeStyles().bind(headerGlassHost, (target, palette) -> {
            activeHeaderPalette[0] = palette;
            topBlurView.setFallbackBaseColor(PhoneUiKit.surfaceColor(PhoneUiKit.BG, palette));
            headerDivider.setBackgroundColor(MiuixUiPrimitives.headerHairlineDividerColor(palette));
            syncHeader.run();
        });

        if (Build.VERSION.SDK_INT >= 30) {
            page.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bounds = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                insetsBounds[0] = bounds.left;
                insetsBounds[1] = bounds.top;
                insetsBounds[2] = bounds.right;
                insetsBounds[3] = bounds.bottom;
                header.setPadding(
                        horizontal + bounds.left,
                        ui.dp(10) + bounds.top,
                        horizontal + bounds.right,
                        ui.dp(10));
                syncFieldsPadding.run();
                return insets;
            });
        }

        LinearLayout vehicle = ui.addSettingsGroup(fields, "车辆", 0);
        garageManageSetting = ui.addSettingsRow(vehicle, "我的车库与车辆档案",
                host.garageSettingsSubtitle(), host::openVehicleGarage);
        smartAlertsSetting = ui.addSettingsRow(vehicle, "智能离车守护", "",
                () -> app.smartAlerts().showSettingsDialog(activity, dialogs, ui, this::updateSettingsSummary));
        brandSetting = ui.addSettingsRow(vehicle, "品牌中心与适配沙盒",
                app.brand.name + " · 在线包更新、新品牌申请与探测", this::showSnapshotAndSandboxMenu);

        LinearLayout appearance = ui.addSettingsGroup(fields, "外观", 12);
        phoneThemeSetting = ui.addSettingsRow(appearance, "手机主题", "", host::openPhoneTheme);
        ui.add(appearance, buildPhoneGlassEffectSetting(), 8);
        launcherIconSetting = ui.addSettingsRow(appearance, "桌面图标", "",
                () -> host.openLauncherIcons(this::refreshLauncherIconTitle));

        LinearLayout homeDisplayGroup = ui.addSettingsGroup(fields, "首页功能展示", 12);
        ui.add(homeDisplayGroup, buildHomeLayoutModeSetting(), 8);
        ui.add(homeDisplayGroup, buildNativeCockpitDisplaySetting(), 8);
        if (host.isRearScreenSupported()) {
            rearScreenSetting = ui.addSettingsRow(
                    homeDisplayGroup,
                    REAR_SCREEN_SETTINGS_ROW_TITLE,
                    host.rearScreenSettingsSubtitle(),
                    host::openRearScreenSettings);
        }
        ui.add(homeDisplayGroup, buildLedgerDisplaySetting(), 8);
        ui.addSettingsRow(homeDisplayGroup, "虚拟演示座驾", "免绑车体验高清座舱、模拟车况与控车反馈",
                () -> DemoCockpitController.showPreviewDialog(activity, app, dialogs, ui, null));
        classicOrderTitleView = ui.text("经典直屏模块显示与拖拽排序", 13, PhoneUiKit.MUTED, false);
        ui.add(homeDisplayGroup, classicOrderTitleView, 10);
        homeFeatureSettings = new ReorderableRows(activity, scroll, this::moveHomeFeature);
        ui.add(homeDisplayGroup, homeFeatureSettings, 6);
        for (HomeFeature feature : homeFeatureOrder) {
            LinearLayout item = ui.row();
            ui.bindSurface(item, PhoneUiKit.PANEL, 10);
            CheckBox option = new CheckBox(activity);
            option.setText(feature.label);
            option.setTextSize(15);
            option.setMinimumHeight(ui.dp(48));
            option.setCompoundDrawablePadding(ui.dp(6));
            option.setChecked(showsHomeFeature(feature));
            ui.themeStyles().bind(option, (view, palette) -> {
                CheckBox check = (CheckBox) view;
                check.setTextColor(PhoneUiKit.foreground(PhoneUiKit.INK, palette));
                check.setButtonTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}},
                        new int[]{PhoneUiKit.foreground(PhoneUiKit.MINT, palette),
                                PhoneUiKit.foreground(PhoneUiKit.MUTED, palette)}));
            });
            option.setOnCheckedChangeListener((view, checked) -> {
                homeDisplay.edit().putBoolean(feature.key, checked).apply();
                host.onHomeFeatureToggled(feature, checked);
            });
            item.addView(option, new LinearLayout.LayoutParams(0, -2, 1));
            ImageButton handle = ui.addHeaderIcon(item, R.drawable.ic_drag_handle, "调整" + feature.label + "顺序",
                    () -> chooseHomeFeaturePosition(feature));
            ui.themeStyles().bind(handle, (view, palette) -> view.setBackground(null));
            handle.setFocusable(true);
            homeFeatureSettings.bindHandle(item, handle);
            ui.add(homeFeatureSettings, item, 0);
        }

        LinearLayout data = ui.addSettingsGroup(fields, "数据管理", 12);
        ui.addSettingsRow(data, "配置备份与迁移", "备份或恢复品牌、表盘、钥匙方案与车图",
                host::openConfigBackup);
        ui.addSettingsRow(data, "账本管理", "查看记录、导入或导出", host::openLedger);

        LinearLayout background = ui.addSettingsGroup(fields, "后台运行", 12);
        keepAliveReminderSetting = ui.addSettingsRow(background, KEEP_ALIVE_HUB_ROW_TITLE,
                currentKeepAliveHubSubtitle(), host::openKeepAliveReminderManager);
        ui.add(background, buildHideFromRecentsSetting(), 8);
        shizukuSetting = ui.addSettingsRow(background, TripSettings.DIALOG_TITLE,
                TripSettings.currentSummary(app), host::openShizukuSettings);
        ui.addSettingsRow(background, "运行日志", "查看实时车控、蓝牙与穿戴通信事件记录",
                host::openRuntimeLogs);

        syncClassicModuleOrderVisibility(HomeLayoutMode.fromPreferences(homeDisplay));

        LinearLayout about = ui.addSettingsGroup(fields, AppNotices.SUPPORT_GROUP_TITLE, 12);
        updateVersionStatus = ui.addSettingsRow(about, "检查更新", currentVersionSubtitle(),
                host::checkForUpdates);
        officialNoticesSetting = ui.addSettingsRow(about, "消息与公告", host.officialNoticesSubtitle(),
                host::openOfficialNotices);
        myFeedbackSetting = ui.addSettingsRow(about, FEEDBACK_HUB_ROW_TITLE, currentMyFeedbackSubtitle(),
                this::showFeedbackHubDialog);
        ui.addSettingsRow(about, SocialFollowHub.COMBINED_SETTINGS_ROW_TITLE,
                SocialFollowHub.COMBINED_SETTINGS_ROW_SUBTITLE,
                () -> SocialFollowHub.show(activity, dialogs));
        ui.addSettingsRow(about, LegalDocuments.HUB_ROW_TITLE, LegalDocuments.HUB_ROW_SUBTITLE,
                () -> LegalDocuments.showHub(activity, dialogs));
        return page;
    }

    private View buildPhoneGlassEffectSetting() {
        LinearLayout item = ui.row();
        ui.bindSurface(item, PhoneUiKit.CONTROL, 15);
        LinearLayout labels = ui.column();
        ui.add(labels, ui.text("澎湃毛玻璃效果", 15, PhoneUiKit.INK, true), 0);
        ui.add(labels, ui.text("半透磨砂卡片，顶底栏与弹窗实时背景模糊", 12, PhoneUiKit.MUTED, false), 3);
        labels.setPadding(ui.dp(12), ui.dp(9), ui.dp(8), ui.dp(9));
        item.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        phoneGlassSwitch = ui.styledSwitch("澎湃毛玻璃效果");
        phoneGlassSwitch.setMinimumHeight(ui.dp(48));
        phoneGlassSwitch.setPaddingRelative(0, 0, ui.dp(10), 0);
        phoneGlassSwitch.setChecked(MiuixUiPrimitives.isPhoneGlassEnabled(homeDisplay));
        phoneGlassSwitch.setOnCheckedChangeListener((view, checked) -> {
            if (MiuixUiPrimitives.isPhoneGlassEnabled(homeDisplay) == checked) return;
            MiuixUiPrimitives.setPhoneGlassEnabled(homeDisplay, checked);
            host.onPhoneGlassEffectChanged(checked);
        });
        labels.setOnClickListener(view -> phoneGlassSwitch.toggle());
        item.addView(phoneGlassSwitch, new LinearLayout.LayoutParams(-2, -2));
        return item;
    }

    private View buildHomeLayoutModeSetting() {
        LinearLayout card = ui.column();
        card.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(11));
        ui.bindSurface(card, PhoneUiKit.CONTROL, 15);
        ui.add(card, ui.text("首页布局模式", 15, PhoneUiKit.INK, true), 0);
        layoutModeHintView = ui.text("", 12, PhoneUiKit.MUTED, false);
        ui.add(card, layoutModeHintView, 3);

        LinearLayout segRow = ui.row();
        threeTabModeBtn = ui.button(layoutModeButtonLabel(HomeLayoutMode.Mode.THREE_TAB),
                () -> selectLayoutMode(HomeLayoutMode.Mode.THREE_TAB));
        classicModeBtn = ui.button(layoutModeButtonLabel(HomeLayoutMode.Mode.CLASSIC),
                () -> selectLayoutMode(HomeLayoutMode.Mode.CLASSIC));
        threeTabModeBtn.setSingleLine(true);
        classicModeBtn.setSingleLine(true);
        threeTabModeBtn.setTextSize(13f);
        classicModeBtn.setTextSize(13f);
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, -2, 1f);
        lp1.setMarginEnd(ui.dp(6));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, -2, 1f);
        segRow.addView(threeTabModeBtn, lp1);
        segRow.addView(classicModeBtn, lp2);
        ui.add(card, segRow, 9);
        refreshLayoutModeButtons();
        return card;
    }

    private void selectLayoutMode(HomeLayoutMode.Mode mode) {
        if (HomeLayoutMode.fromPreferences(homeDisplay) == mode) return;
        HomeLayoutMode.saveMode(homeDisplay, mode);
        refreshLayoutModeButtons();
        host.onHomeLayoutModeChanged(mode);
    }

    static boolean shouldShowClassicModuleOrderSettings(HomeLayoutMode.Mode mode) {
        return mode == HomeLayoutMode.Mode.CLASSIC;
    }

    private void syncClassicModuleOrderVisibility(HomeLayoutMode.Mode active) {
        int vis = shouldShowClassicModuleOrderSettings(active) ? View.VISIBLE : View.GONE;
        if (classicOrderTitleView != null) classicOrderTitleView.setVisibility(vis);
        if (homeFeatureSettings != null) homeFeatureSettings.setVisibility(vis);
    }

    void refreshLayoutModeButtons() {
        HomeLayoutMode.Mode active = HomeLayoutMode.fromPreferences(homeDisplay);
        boolean threeTab = active == HomeLayoutMode.Mode.THREE_TAB;
        if (threeTabModeBtn != null) threeTabModeBtn.setActivated(threeTab);
        if (classicModeBtn != null) classicModeBtn.setActivated(!threeTab);
        if (layoutModeHintView != null) {
            layoutModeHintView.setText(layoutModeHint(active));
        }
        syncClassicModuleOrderVisibility(active);
    }

    private View buildNativeCockpitDisplaySetting() {
        LinearLayout item = ui.row();
        ui.bindSurface(item, PhoneUiKit.PANEL, 10);
        LinearLayout labels = ui.column();
        ui.add(labels, ui.text("原生座舱卡片", 15, PhoneUiKit.INK, true), 0);
        ui.add(labels, ui.text("默认展示高清座舱，左右滑动切换官方原卡", 12, PhoneUiKit.MUTED, false), 3);
        labels.setPadding(ui.dp(8), ui.dp(5), ui.dp(6), ui.dp(5));
        item.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        nativeCockpitSwitch = ui.styledSwitch("原生座舱卡片");
        nativeCockpitSwitch.setMinimumHeight(ui.dp(48));
        nativeCockpitSwitch.setChecked(PhoneCockpitCard.isNativeCockpitPreferred(homeDisplay));
        nativeCockpitSwitch.setOnCheckedChangeListener((view, checked) -> {
            if (PhoneCockpitCard.isNativeCockpitPreferred(homeDisplay) == checked) return;
            PhoneCockpitCard.setNativeCockpitPreferred(homeDisplay, checked);
            host.updateScreen();
        });
        labels.setOnClickListener(view -> nativeCockpitSwitch.toggle());
        item.addView(nativeCockpitSwitch, new LinearLayout.LayoutParams(-2, -2));
        return item;
    }

    private View buildLedgerDisplaySetting() {
        LinearLayout item = ui.row();
        ui.bindSurface(item, PhoneUiKit.PANEL, 10);
        LinearLayout labels = ui.column();
        ui.add(labels, ui.text("用车账本", 15, PhoneUiKit.INK, true), 0);
        ui.add(labels, ui.text("在车况下方显示账本摘要与记账按钮", 12, PhoneUiKit.MUTED, false), 3);
        labels.setPadding(ui.dp(8), ui.dp(5), ui.dp(6), ui.dp(5));
        item.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        Switch option = ui.styledSwitch("用车账本");
        option.setMinimumHeight(ui.dp(48));
        option.setChecked(showsHomeLedger());
        option.setOnCheckedChangeListener((view, checked) -> {
            homeDisplay.edit().putBoolean(HOME_LEDGER_VISIBLE, checked).apply();
            host.setLedgerEnabled(checked);
            host.updateLedgerSpacing();
        });
        labels.setOnClickListener(view -> option.toggle());
        item.addView(option, new LinearLayout.LayoutParams(-2, -2));
        return item;
    }

    private View buildHideFromRecentsSetting() {
        LinearLayout card = ui.column();
        ui.bindSurface(card, PhoneUiKit.CONTROL, 15);

        LinearLayout topRow = ui.row();
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout labels = ui.column();
        ui.add(labels, ui.text(RECENT_TASKS_CARD_TITLE, 15, PhoneUiKit.INK, true), 0);
        ui.add(labels, ui.text(VendorKeepAlive.hideFromRecentsSummary(VendorKeepAlive.isColorOsFamily()),
                12, PhoneUiKit.MUTED, false), 3);
        labels.setPadding(ui.dp(12), ui.dp(9), ui.dp(8), ui.dp(8));
        topRow.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));

        hideFromRecentsSwitch = ui.styledSwitch(RECENT_TASKS_CARD_TITLE);
        hideFromRecentsSwitch.setMinimumHeight(ui.dp(48));
        hideFromRecentsSwitch.setPaddingRelative(0, 0, ui.dp(10), 0);
        if (nativeCockpitSwitch != null) {
            nativeCockpitSwitch.setChecked(PhoneCockpitCard.isNativeCockpitPreferred(homeDisplay));
        }
        hideFromRecentsSwitch.setChecked(app.hideFromRecents());

        lockGuideStatus = ui.text("", 12, PhoneUiKit.MUTED, false);

        hideFromRecentsSwitch.setOnCheckedChangeListener((button, hide) -> {
            if (app.hideFromRecents() == hide) return;
            app.setHideFromRecents(hide);
            applyRecentTaskVisibility(hide);
            updateLockGuideStatus();
            if (hide && VendorKeepAlive.isColorOsFamily()) {
                Toast.makeText(activity, VendorKeepAlive.COLOROS_RECENTS_HIDE_WARNING_TOAST,
                        Toast.LENGTH_LONG).show();
            }
        });
        labels.setOnClickListener(view -> hideFromRecentsSwitch.toggle());
        topRow.addView(hideFromRecentsSwitch, new LinearLayout.LayoutParams(-2, -2));
        card.addView(topRow, new LinearLayout.LayoutParams(-1, -2));

        View divider = new View(activity);
        divider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ui.themeStyles().bind(divider,
                (v, palette) -> v.setBackgroundColor(MiuixUiPrimitives.headerHairlineDividerColor(palette)));
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(1)));
        divLp.setMarginStart(ui.dp(12));
        divLp.setMarginEnd(ui.dp(12));
        card.addView(divider, divLp);

        LinearLayout lockRow = ui.row();
        lockRow.setGravity(Gravity.CENTER_VERTICAL);
        lockRow.setPaddingRelative(ui.dp(12), ui.dp(8), ui.dp(10), ui.dp(9));
        lockRow.addView(lockGuideStatus, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView lockPill = ui.actionCapsule(RECENT_TASKS_LOCK_PILL_LABEL, host::showLockGuide);
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(-2, -2);
        pillLp.setMarginStart(ui.dp(8));
        lockRow.addView(lockPill, pillLp);
        lockRow.setOnClickListener(view -> host.showLockGuide());
        card.addView(lockRow, new LinearLayout.LayoutParams(-1, -2));

        updateLockGuideStatus();
        return card;
    }

    void applyRecentTaskVisibility(boolean hide) {
        VendorKeepAlive.applyRecentTaskVisibility(activity, hide);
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
        for (HomeFeature item : homeFeatureOrder) {
            if (homeFeaturesContainer != null && homeFeaturePanels != null) {
                View panel = homeFeaturePanels.get(item);
                if (panel != null && panel.getParent() == homeFeaturesContainer) {
                    homeFeaturesContainer.bringChildToFront(panel);
                }
            }
        }
        homeDisplay.edit().putString(HOME_FEATURE_ORDER, HomeFeature.serializeOrder(homeFeatureOrder)).apply();
    }

    void updateVehicleNameSetting(String name) {
        if (vehicleNameSetting != null) vehicleNameSetting.setText(name);
    }

    void refreshLauncherIconTitle() {
        if (launcherIconSetting != null) {
            launcherIconSetting.setText(LauncherIcons.currentTitle(activity, phoneLauncherIconOptions()));
        }
    }

    void updateSettingsSummary() {
        refreshLayoutModeButtons();
        if (rearScreenSetting != null) {
            rearScreenSetting.setText(host.rearScreenSettingsSubtitle());
        }
        if (phoneGlassSwitch != null) {
            phoneGlassSwitch.setChecked(MiuixUiPrimitives.isPhoneGlassEnabled(homeDisplay));
        }
        if (garageManageSetting != null) {
            garageManageSetting.setText(host.garageSettingsSubtitle());
        }
        if (brandSetting != null) {
            brandSetting.setText(app.brand.name + " · 在线包更新、新品牌申请与探测");
            host.showBrandIcon(brandSetting, app.brand, 20);
        }
        if (vehicleNameSetting != null) {
            vehicleNameSetting.setText(app.vehicleName());
        }
        if (smartAlertsSetting != null && app.smartAlerts() != null) {
            smartAlertsSetting.setText(app.smartAlerts().settingsSubtitle());
        }
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        if (widgetManageSetting != null) {
            widgetManageSetting.setText(app.needsBrandSelection() ? "请先选择车辆品牌"
                    : card == null ? "未添加"
                    : app.widgets.needsConfiguration(card) ? "待配置"
                    : app.widgets.canConfigure(card) ? "配置或重新绑定" : "重新绑定");
        }
        refreshLauncherIconTitle();
        if (keepAliveReminderSetting != null) {
            keepAliveReminderSetting.setText(currentKeepAliveHubSubtitle());
        }
        if (hideFromRecentsSwitch != null) {
            hideFromRecentsSwitch.setChecked(app.hideFromRecents());
        }
        updateLockGuideStatus();
        if (shizukuSetting != null) {
            shizukuSetting.setText(TripSettings.currentSummary(app));
        }
        if (updateVersionStatus != null) {
            updateVersionStatus.setText(currentVersionSubtitle());
        }
        if (officialNoticesSetting != null) {
            officialNoticesSetting.setText(host.officialNoticesSubtitle());
        }
        refreshMyFeedbackSummary();
        maybePollFeedbackRepliesInBackground();
    }

    private String currentKeepAliveHubSubtitle() {
        boolean exempt = VendorKeepAlive.isIgnoringBatteryOptimizations(activity);
        return formatKeepAliveHubSubtitle(
                host.keepAliveReminderSubtitle(), exempt, app.activeReclaimBanner());
    }

    static String formatBatteryGuideSubtitle(boolean exempt,
                                             VendorKeepAlive.RomFamily rom,
                                             String reclaimBanner) {
        String baseBattery = VendorKeepAlive.batterySettingsSubtitle(exempt, rom);
        String reclaim = reclaimBanner == null ? "" : reclaimBanner.trim();
        return reclaim.isEmpty() ? baseBattery : (baseBattery + " · 近期曾被系统回收");
    }

    static String formatKeepAliveHubSubtitle(String reminderSubtitle,
                                             boolean batteryExempt,
                                             String reclaimBanner) {
        String cleanReminder = reminderSubtitle == null ? "" : reminderSubtitle.trim();
        boolean hasReclaim = reclaimBanner != null && !reclaimBanner.trim().isEmpty();
        boolean defaultHealthy = cleanReminder.isEmpty()
                || "当前后台运行与权限状态正常".equals(cleanReminder);
        if (!defaultHealthy) {
            if (hasReclaim && !cleanReminder.contains("回收")) {
                return cleanReminder + " · 近期曾被回收";
            }
            return cleanReminder;
        }
        if (hasReclaim) {
            return "近期曾被系统回收 · 管理省电自启动、通知监听与后台运行提醒";
        }
        if (!batteryExempt) {
            return "省电策略待设为无限制 · 管理后台运行提醒与系统权限";
        }
        return "保活已就绪 · 省电自启动、通知监听与后台运行提醒";
    }

    private void updateLockGuideStatus() {
        if (lockGuideStatus != null) {
            lockGuideStatus.setText(VendorKeepAlive.lockGuideSubtitle(
                    app.hideFromRecents(), VendorKeepAlive.currentRomFamily()));
        }
    }

    private void showSnapshotAndSandboxMenu() {
        String brandCenterLabel = "品牌中心（切换品牌 / 更新在线适配包）";
        if (probeSandbox == null) {
            host.chooseBrand();
            return;
        }
        boolean hasActiveBrand = !app.needsBrandSelection() && app.widgets != null && app.widgets.primary() != null;
        String activeLabel = hasActiveBrand
                ? "导出" + app.brand.name + "当前小组件快照"
                : "导出当前品牌小组件快照（需先绑定）";
        String adaptFlowLabel = "申请新车适配";
        String sandboxLabel = probeSandbox.hasActiveProbeWidget()
                ? "未收录品牌探测沙盒（进行中）"
                : "未收录品牌探测沙盒";
        dialogs.builder()
                .setTitle("品牌中心与适配沙盒")
                .setItems(new String[]{brandCenterLabel, activeLabel, adaptFlowLabel, sandboxLabel}, (dialog, which) -> {
                    if (which == 0) host.chooseBrand();
                    else if (which == 1) probeSandbox.openActiveBrandSnapshot();
                    else if (which == 2) probeSandbox.openFeedback(FeedbackUploader.Category.BRAND_ADAPT, "");
                    else probeSandbox.openProbeSandbox();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    static String layoutModeButtonLabel(HomeLayoutMode.Mode mode) {
        HomeLayoutMode.Mode resolved = mode == null ? HomeLayoutMode.Mode.THREE_TAB : mode;
        return resolved.shortTitle;
    }

    static String layoutModeHint(HomeLayoutMode.Mode mode) {
        return mode == HomeLayoutMode.Mode.CLASSIC
                ? "单页纵向滚动，按下方勾选与顺序展示模块"
                : "左右滑动或点按底栏切换「座舱 · 无感 · 穿戴」";
    }

    static String notificationAccessSubtitle(boolean hasAccess) {
        return hasAccess
                ? "已开启 · 异常时可重新绑定"
                : "未开启 · 含受限设置解锁引导";
    }

    static String formatVersionSubtitle(String phoneVersion, WearVersionTracker.Snapshot wear) {
        if (wear != null) {
            String effectiveWear = wear.effectiveVersion();
            if (wear.hasPendingInstall() && effectiveWear.equals(wear.pendingInstalledVersion())) {
                return "手机 v" + phoneVersion + " · 穿戴 v" + effectiveWear + "（待打开同步）";
            }
            if (AppUpdater.isVersion(wear.version())) {
                return "手机 v" + phoneVersion + " · 穿戴 v" + wear.version();
            }
        }
        return "当前 v" + phoneVersion;
    }

    private String currentVersionSubtitle() {
        return formatVersionSubtitle(BuildConfig.VERSION_NAME, app.wearVersionSnapshot());
    }

    static String formatFeedbackHubSubtitle(List<FeedbackHistoryStore.Entry> entries) {
        if (entries == null || entries.isEmpty()) {
            return "提交控车异常、功能建议或查看开发者回复";
        }
        int unread = FeedbackHistoryStore.countUnread(entries);
        if (unread > 0) {
            return "有 " + unread + " 条新回复或进度更新 · 点击查看";
        }
        return "我的反馈 " + entries.size() + " 条（最新：" + entries.get(0).status() + "）· 提交异常或适配";
    }

    private String currentMyFeedbackSubtitle() {
        return formatFeedbackHubSubtitle(FeedbackHistoryStore.load(activity));
    }

    private void refreshMyFeedbackSummary() {
        if (myFeedbackSetting != null) {
            myFeedbackSetting.setText(currentMyFeedbackSubtitle());
        }
    }

    private void maybePollFeedbackRepliesInBackground() {
        long nowMs = System.currentTimeMillis();
        if (syncingFeedbackSummary || !FeedbackHistoryStore.shouldAutoRefresh(activity, nowMs)) {
            return;
        }
        List<FeedbackHistoryStore.Entry> entries = FeedbackHistoryStore.load(activity);
        if (!FeedbackHistoryStore.hasRemoteQueryableEntries(entries)) {
            return;
        }
        syncingFeedbackSummary = true;
        Thread worker = new Thread(() -> {
            FeedbackUploader.StatusQueryResult res = FeedbackUploader.fetchStatuses(entries);
            activity.runOnUiThread(() -> {
                syncingFeedbackSummary = false;
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (res.success()) {
                    FeedbackHistoryStore.applyRemoteStatuses(
                            activity, res.items(), System.currentTimeMillis());
                    refreshMyFeedbackSummary();
                }
            });
        }, "pcc-settings-feedback-poll");
        worker.setDaemon(true);
        worker.start();
    }

    private void showFeedbackHubDialog() {
        FeedbackDialog.Host feedbackHost = probeSandbox == null ? null : probeSandbox.feedbackHost();
        FeedbackDialog.showHub(
                activity, app, dialogs, feedbackHost, null, this::refreshMyFeedbackSummary);
    }
}
