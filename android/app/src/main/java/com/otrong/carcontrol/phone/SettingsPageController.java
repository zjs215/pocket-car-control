package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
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

import java.util.List;
import java.util.Map;

/**
 * Builds and synchronizes the secondary phone Settings screen, home-feature visibility/order,
 * recents exclusion, custom vehicle name dialog, and widget/probe management menus.
 */
final class SettingsPageController {
    private static final String HOME_FEATURE_ORDER = "order";
    private static final String HOME_LEDGER_VISIBLE = "ledger";
    static final String DEFAULT_LAUNCHER_ALIAS = "com.garage.bandcontrol.MainActivity";

    interface Host {
        void closeSettings();
        void chooseBrand();
        void showBrandIcon(TextView view, BrandConfig brand, int sizeDp);
        void openPhoneTheme();
        void openLauncherIcons(Runnable onChanged);
        void openLedger();
        void setLedgerEnabled(boolean enabled);
        void updateLedgerSpacing();
        void onHomeFeatureToggled(HomeFeature feature, boolean checked);
        void bindWidget();
        void openWidgetConfiguration();
        void confirmRebindWidget();
        void updateScreen();
        void showBatteryGuide();
        void showLockGuide();
        void showNotificationKeepAliveGuide();
        void checkForUpdates();
    }

    private final Activity activity;
    private final GarageApp app;
    private final SharedPreferences homeDisplay;
    private final ThemeDialogs dialogs;
    private final PhoneUiKit ui;
    private final WidgetProbeSandbox probeSandbox;
    private final Host host;

    private final List<HomeFeature> homeFeatureOrder;
    private ReorderableRows homeFeatureSettings;
    private LinearLayout homeFeaturesContainer;
    private Map<HomeFeature, View> homeFeaturePanels;

    private TextView brandSetting;
    private TextView vehicleNameSetting;
    private TextView widgetManageSetting;
    private TextView phoneThemeSetting;
    private TextView launcherIconSetting;
    private Switch nativeCockpitSwitch;
    private Switch hideFromRecentsSwitch;
    private TextView batteryStatus;
    private TextView lockGuideStatus;
    private TextView updateVersionStatus;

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
        return homeDisplay.getBoolean(HOME_LEDGER_VISIBLE, false);
    }

    boolean showsHomeFeature(HomeFeature feature) {
        return homeDisplay.getBoolean(feature.key, true);
    }

    View buildSettingsScreen() {
        LinearLayout page = ui.column();
        page.setAccessibilityPaneTitle("设置");
        ui.bindSurface(page, PhoneUiKit.BG, 0);
        int horizontal = ui.dp(GalaxyWidgets.screenPaddingDp(activity));
        page.setPadding(horizontal, ui.dp(14), horizontal, 0);

        FrameLayout header = new FrameLayout(activity);
        header.addView(ui.button("返回", host::closeSettings),
                new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));
        TextView title = ui.text("设置", 22, PhoneUiKit.INK, true);
        title.setAccessibilityHeading(true);
        header.addView(title, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        ui.add(page, header, 0);

        ScrollView scroll = new ScrollView(activity);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout fields = ui.column();
        fields.setPadding(0, ui.dp(16), 0, ui.dp(24));
        scroll.addView(fields, new ScrollView.LayoutParams(-1, -2));
        if (Build.VERSION.SDK_INT >= 30) {
            page.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bounds = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                page.setPadding(horizontal + bounds.left, ui.dp(14) + bounds.top, horizontal + bounds.right, 0);
                fields.setPadding(0, ui.dp(16), 0, ui.dp(24) + bounds.bottom);
                return insets;
            });
        }

        ui.add(fields, ui.text(activity.getString(R.string.current_app_version, BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE), 13, PhoneUiKit.MUTED, false), 0);
        LinearLayout vehicle = ui.addSettingsGroup(fields, "车辆", 12);
        brandSetting = ui.addSettingsRow(vehicle, "车辆品牌", app.brand.name, host::chooseBrand);
        vehicleNameSetting = ui.addSettingsRow(vehicle, "车辆名称", app.vehicleName(), this::editVehicleName);
        widgetManageSetting = ui.addSettingsRow(vehicle, "官方小组件", "", this::showWidgetManagement);
        ui.addSettingsRow(vehicle, "适配快照与探测沙盒", "导出零隐私结构快照或采样未收录品牌", this::showSnapshotAndSandboxMenu);

        LinearLayout appearance = ui.addSettingsGroup(fields, "外观", 12);
        phoneThemeSetting = ui.addSettingsRow(appearance, "手机主题", "", host::openPhoneTheme);
        launcherIconSetting = ui.addSettingsRow(appearance, "桌面图标", "",
                () -> host.openLauncherIcons(this::refreshLauncherIconTitle));

        LinearLayout homeDisplayGroup = ui.addSettingsGroup(fields, "首页功能展示", 12);
        ui.add(homeDisplayGroup, buildNativeCockpitDisplaySetting(), 5);
        ui.add(homeDisplayGroup, buildLedgerDisplaySetting(), 8);
        ui.add(homeDisplayGroup, ui.text("按住右侧把手拖动下方功能排序", 13, PhoneUiKit.MUTED, false), 8);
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
        ui.addSettingsRow(data, "账本管理", "查看记录、导入或导出", host::openLedger);

        LinearLayout background = ui.addSettingsGroup(fields, "后台运行", 12);
        ui.add(background, buildHideFromRecentsSetting(), 8);
        batteryStatus = ui.addSettingsRow(background, "省电策略设置", "", host::showBatteryGuide);
        lockGuideStatus = ui.addSettingsRow(background, "应用锁定引导", "", host::showLockGuide);
        ui.addSettingsRow(background, "通知监听保活", "后台回收或通知读取失效时检查", host::showNotificationKeepAliveGuide);

        LinearLayout about = ui.addSettingsGroup(fields, AppNotices.SUPPORT_GROUP_TITLE, 12);
        updateVersionStatus = ui.addSettingsRow(about, "检查更新", currentVersionSubtitle(),
                host::checkForUpdates);
        ui.addSettingsRow(about, AppNotices.SUPPORT_ROW_TITLE, AppNotices.SUPPORT_ROW_SUBTITLE,
                this::showSupportDialog);
        return page;
    }

    private View buildNativeCockpitDisplaySetting() {
        LinearLayout item = ui.row();
        ui.bindSurface(item, PhoneUiKit.PANEL, 10);
        LinearLayout labels = ui.column();
        ui.add(labels, ui.text("原生座舱卡片", 15, PhoneUiKit.INK, true), 0);
        ui.add(labels, ui.text("首页使用穿戴同款高清座舱展示车况与控车，支持一键切回官方原卡", 12, PhoneUiKit.MUTED, false), 3);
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
        ui.add(labels, ui.text("在车况下方显示摘要，同时开启悬浮记账按钮", 12, PhoneUiKit.MUTED, false), 3);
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
        LinearLayout item = ui.column();
        item.setPaddingRelative(ui.dp(10), 0, ui.dp(10), ui.dp(10));
        ui.bindSurface(item, PhoneUiKit.CONTROL, 12);
        hideFromRecentsSwitch = ui.styledSwitch("从最近任务中隐藏");
        hideFromRecentsSwitch.setText("从最近任务中隐藏");
        hideFromRecentsSwitch.setTextSize(15);
        hideFromRecentsSwitch.setMinimumHeight(ui.dp(48));
        ui.themeStyles().bind(hideFromRecentsSwitch,
                (view, palette) -> ((Switch) view).setTextColor(PhoneUiKit.foreground(PhoneUiKit.INK, palette)));
        if (nativeCockpitSwitch != null) {
            nativeCockpitSwitch.setChecked(PhoneCockpitCard.isNativeCockpitPreferred(homeDisplay));
        }
        hideFromRecentsSwitch.setChecked(app.hideFromRecents());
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
        ui.add(item, hideFromRecentsSwitch, 0);
        ui.add(item, ui.text(VendorKeepAlive.hideFromRecentsSummary(VendorKeepAlive.isColorOsFamily()),
                13, PhoneUiKit.MUTED, false), 0);
        return item;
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
                homeFeaturesContainer.bringChildToFront(homeFeaturePanels.get(item));
            }
        }
        homeDisplay.edit().putString(HOME_FEATURE_ORDER, HomeFeature.serializeOrder(homeFeatureOrder)).apply();
    }

    void updateVehicleNameSetting(String name) {
        if (vehicleNameSetting != null) vehicleNameSetting.setText(name);
    }

    void refreshLauncherIconTitle() {
        if (launcherIconSetting != null) {
            launcherIconSetting.setText(LauncherIcons.currentTitle(activity, DEFAULT_LAUNCHER_ALIAS));
        }
    }

    void updateSettingsSummary() {
        host.showBrandIcon(brandSetting, app.brand, 20);
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        widgetManageSetting.setText(app.needsBrandSelection() ? "请先选择车辆品牌"
                : card == null ? "未添加"
                : app.widgets.needsConfiguration(card) ? "待配置"
                : app.widgets.canConfigure(card) ? "配置或重新绑定" : "重新绑定");
        refreshLauncherIconTitle();
        boolean exempt = VendorKeepAlive.isIgnoringBatteryOptimizations(activity);
        batteryStatus.setText(VendorKeepAlive.batterySettingsSubtitle(
                exempt, VendorKeepAlive.isColorOsFamily()));
        hideFromRecentsSwitch.setChecked(app.hideFromRecents());
        updateLockGuideStatus();
        if (updateVersionStatus != null) {
            updateVersionStatus.setText(currentVersionSubtitle());
        }
    }

    private void updateLockGuideStatus() {
        lockGuideStatus.setText(VendorKeepAlive.lockGuideSubtitle(
                app.hideFromRecents(), VendorKeepAlive.isColorOsFamily()));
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
        LinearLayout container = ui.column();
        container.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(4));
        container.addView(input);
        dialogs.builder()
                .setTitle("自定义车辆名称")
                .setView(container)
                .setNeutralButton("恢复默认", (dialog, which) -> app.setVehicleName(""))
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (dialog, which) -> app.setVehicleName(input.getText().toString()))
                .show();
    }

    private void showWidgetManagement() {
        if (app.needsBrandSelection()) {
            host.chooseBrand();
            return;
        }
        if (app.widgets == null) return;
        GalaxyWidgets.Card card = app.widgets.primary();
        if (card == null) {
            host.closeSettings();
            host.bindWidget();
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
                        host.closeSettings();
                        host.openWidgetConfiguration();
                    } else if (index == 1) {
                        host.closeSettings();
                        host.confirmRebindWidget();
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
                                    host.closeSettings();
                                    host.updateScreen();
                                })
                                .show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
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

    private String currentVersionSubtitle() {
        String wearVersion = app.installedWearVersion();
        if (AppUpdater.isVersion(wearVersion)) {
            return "当前手机 v" + BuildConfig.VERSION_NAME + " · 穿戴 v" + wearVersion;
        }
        return "当前版本 v" + BuildConfig.VERSION_NAME;
    }

    private void showSupportDialog() {
        dialogs.builder()
                .setTitle(AppNotices.SUPPORT_DIALOG_TITLE)
                .setMessage(AppNotices.SUPPORT_DIALOG_MESSAGE)
                .setNegativeButton(AppNotices.SUPPORT_DIALOG_CANCEL, null)
                .setPositiveButton(AppNotices.SUPPORT_DIALOG_CONFIRM,
                        (dialog, which) -> openSupportPage())
                .show();
    }

    private void openSupportPage() {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(AppNotices.SUPPORT_URL)));
        } catch (ActivityNotFoundException unavailable) {
            Toast.makeText(activity, AppNotices.SUPPORT_OPEN_FAILED_TOAST, Toast.LENGTH_LONG).show();
        }
    }
}
