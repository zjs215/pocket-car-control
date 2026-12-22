package com.otrong.carcontrol.phone;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.LauncherIcons;
import com.otrong.carcontrol.appearance.OnlineTheme;
import com.otrong.carcontrol.appearance.ThemeArtwork;
import com.otrong.carcontrol.appearance.ThemeConfig;
import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeEditor;
import com.otrong.carcontrol.appearance.ThemeFiles;
import com.otrong.carcontrol.appearance.ThemeStyles;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Manages the Wearable home card, BandService communication lifecycle, Wear Installer companion
 * deep-link & handshake verification loop, phone & wearable appearance theme pickers,
 * launcher icon switcher, and day/night backdrop rendering.
 */
final class WearableSectionController {
    static final int PICK_CUSTOM_CAR_IMAGE_REQUEST = 4028;
    private final Activity activity;
    private final GarageApp app;
    private final ThemeDialogs dialogs;
    private final PhoneUiKit ui;
    private final int bluetoothRequestCode;
    private final int blueOsBluetoothRequestCode;
    private final Runnable refreshThemeClock;
    private final Runnable showBatteryGuide;
    private final Consumer<String> toast;
    private Runnable openOrDownloadInstaller = () -> {};
    private Supplier<String> latestWearVersionSupplier = () -> "";
    private boolean armZeppPairOnServiceStart;
    private WearInstallerLink.HandshakeSession handshakeSession;
    private boolean handshakeConfirmed;
    private Consumer<Uri> pendingCarImageCallback;

    private LinearLayout panelRoot;
    private TextView linkStatus;
    private TextView connectedDevices;
    private TextView handshakeBannerView;
    private Button deviceModeButton;
    private Button wearInstallerButton;
    private Button connection;
    private Button notificationKeepAliveHint;
    private Button batteryKeepAliveHint;
    private Button authorize;
    private Button blueOsWatchButton;
    private TextView blueOsWatchStatus;
    private Button zeppWatchButton;
    private TextView zeppWatchStatus;
    private View wearableThemeSection;
    private FrameLayout themePreview;
    private GradientDrawable themePreviewBackground;
    private ImageView themeImage;
    private View themePreviewShade;
    private TextView themeTitle;
    private TextView themeSummary;
    private TextView wearableThemeSyncStatus;
    private Button retryWearableTheme;
    private Button dialStudioButton;
    private Button triggerModeButton;
    private Button bandDisplayButton;
    private Button autoExitButton;
    private LinearLayout hapticsRow;
    private TextView hapticsSubtitle;
    private Switch hapticsToggle;

    WearableSectionController(Activity activity, GarageApp app, ThemeDialogs dialogs, PhoneUiKit ui,
                              int bluetoothRequestCode, int blueOsBluetoothRequestCode,
                              Runnable refreshThemeClock, Runnable showBatteryGuide, Consumer<String> toast) {
        this.activity = activity;
        this.app = app;
        this.dialogs = dialogs;
        this.ui = ui;
        this.bluetoothRequestCode = bluetoothRequestCode;
        this.blueOsBluetoothRequestCode = blueOsBluetoothRequestCode;
        this.refreshThemeClock = refreshThemeClock;
        this.showBatteryGuide = showBatteryGuide;
        this.toast = toast;
    }

    void bindInstallerActions(Runnable openOrDownloadInstaller, Supplier<String> latestWearVersionSupplier) {
        this.openOrDownloadInstaller = openOrDownloadInstaller == null ? () -> {} : openOrDownloadInstaller;
        this.latestWearVersionSupplier = latestWearVersionSupplier == null ? () -> "" : latestWearVersionSupplier;
    }

    LinearLayout panelView() {
        return panelRoot;
    }

    LinearLayout buildWearablePanel() {
        LinearLayout bandPanel = ui.panel();
        panelRoot = bandPanel;
        ui.add(bandPanel, ui.text("穿戴设备", 18, PhoneUiKit.INK, true), 0);
        linkStatus = ui.text("", 14, PhoneUiKit.MUTED, false);
        ui.add(bandPanel, linkStatus, 4);
        connectedDevices = ui.text("", 14, PhoneUiKit.INK, false);
        connectedDevices.setLineSpacing(ui.dp(3), 1f);
        ui.add(bandPanel, connectedDevices, 4);
        handshakeBannerView = ui.text("", 13, PhoneUiKit.INK, false);
        handshakeBannerView.setLineSpacing(ui.dp(3), 1f);
        handshakeBannerView.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        handshakeBannerView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ui.themeStyles().bind(handshakeBannerView, (view, palette) -> styleHandshakeBanner((TextView) view, palette));
        handshakeBannerView.setOnClickListener(view -> {
            if (handshakeConfirmed) {
                handshakeSession = null;
                handshakeBannerView.setVisibility(View.GONE);
            } else if (!app.hasService()) {
                requestWearCommunication();
            }
        });
        handshakeBannerView.setVisibility(View.GONE);
        ui.add(bandPanel, handshakeBannerView, 8);
        deviceModeButton = ui.button("穿戴设备类型", this::chooseDeviceMode);
        ui.add(bandPanel, deviceModeButton, 12);
        wearInstallerButton = ui.button("打开安装助手 · 安装手表 / 手环端", () -> openOrDownloadInstaller.run());
        ui.add(bandPanel, wearInstallerButton, 8);
        connection = ui.button("启动通信", this::toggleService);
        ui.add(bandPanel, connection, 8);
        notificationKeepAliveHint = ui.button(VendorKeepAlive.FOREGROUND_NOTIFICATION_HINT_LABEL,
                () -> VendorKeepAlive.openAppNotificationSettings(activity, toast));
        notificationKeepAliveHint.setVisibility(View.GONE);
        ui.add(bandPanel, notificationKeepAliveHint, 8);
        batteryKeepAliveHint = ui.button(BATTERY_RESTRICTION_HINT_LABEL, showBatteryGuide);
        batteryKeepAliveHint.setVisibility(View.GONE);
        ui.add(bandPanel, batteryKeepAliveHint, 8);
        authorize = ui.button("授权小米设备通信", () -> app.link.authorize());
        ui.add(bandPanel, authorize, 8);
        blueOsWatchButton = ui.button("蓝河手表直连（vivo / iQOO）", this::openBlueOsWatchMenu);
        ui.add(bandPanel, blueOsWatchButton, 8);
        blueOsWatchStatus = ui.text("", 12, PhoneUiKit.MUTED, false);
        blueOsWatchStatus.setVisibility(View.GONE);
        ui.add(bandPanel, blueOsWatchStatus, 4);
        zeppWatchButton = ui.button("华米手表（Amazfit / Zepp）", this::openZeppWatchMenu);
        ui.add(bandPanel, zeppWatchButton, 8);
        zeppWatchStatus = ui.text("", 12, PhoneUiKit.MUTED, false);
        zeppWatchStatus.setVisibility(View.GONE);
        ui.add(bandPanel, zeppWatchStatus, 4);
        wearableThemeSection = buildWearableThemePreview();
        ui.add(bandPanel, wearableThemeSection, 8);
        dialStudioButton = ui.button("自定义穿戴表盘", this::openWearDialStudio);
        ui.add(bandPanel, dialStudioButton, 8);
        triggerModeButton = ui.button("车控触发方式", this::chooseTriggerMode);
        ui.add(bandPanel, triggerModeButton, 8);
        bandDisplayButton = ui.button("手环布局", this::chooseBandDisplay);
        ui.add(bandPanel, bandDisplayButton, 8);
        autoExitButton = ui.button("息屏自动退出", this::chooseAutoExitSeconds);
        ui.add(bandPanel, autoExitButton, 8);
        hapticsRow = ui.row();
        hapticsRow.setPadding(ui.dp(13), ui.dp(10), ui.dp(12), ui.dp(10));
        ui.bindSurface(hapticsRow, PhoneUiKit.CONTROL, 12);
        LinearLayout hapticsCopy = ui.column();
        hapticsCopy.addView(ui.text("车控震动", 14, PhoneUiKit.INK, false));
        hapticsSubtitle = ui.text(hapticsSubtitleLabel(WearDeviceMode.AUTO), 12, PhoneUiKit.MUTED, false);
        ui.add(hapticsCopy, hapticsSubtitle, 2);
        hapticsRow.addView(hapticsCopy, new LinearLayout.LayoutParams(0, -2, 1));
        hapticsToggle = ui.styledSwitch("手环车控震动");
        hapticsToggle.setOnCheckedChangeListener((button, checked) -> {
            if (checked != app.wearableHaptics()) app.setWearableHaptics(checked);
        });
        hapticsRow.addView(hapticsToggle);
        hapticsRow.setOnClickListener(view -> hapticsToggle.toggle());
        ui.add(bandPanel, hapticsRow, 8);
        return bandPanel;
    }

    private void styleHandshakeBanner(TextView view, ThemeStyles.Palette palette) {
        boolean day = palette == ThemeStyles.DAY;
        int bg;
        int border;
        int fg;
        if (handshakeConfirmed) {
            bg = day ? 0xffdcf5ec : 0xff163831;
            border = day ? 0xff369b7b : 0xff4ea98e;
            fg = day ? 0xff115e46 : PhoneUiKit.MINT;
        } else {
            bg = day ? 0xffffefcf : 0xff3d2a14;
            border = day ? 0xffc6882c : 0xff9e6f27;
            fg = day ? 0xff7a4708 : 0xffffcf86;
        }
        GradientDrawable box = ui.rounded(bg, 12);
        box.setStroke(ui.dp(1), border);
        view.setBackground(box);
        view.setTextColor(fg);
    }

    boolean handleInstallerReturnIntent(Intent intent) {
        if (intent == null || !intent.getBooleanExtra(WearInstallerLink.EXTRA_VERIFY_WEARABLE, false)) {
            return false;
        }
        intent.removeExtra(WearInstallerLink.EXTRA_VERIFY_WEARABLE);
        String targetHint = intent.getStringExtra(WearInstallerLink.EXTRA_INSTALLED_WEAR_TARGET);
        String installedVer = intent.getStringExtra(WearInstallerLink.EXTRA_INSTALLED_WEAR_VERSION);
        String deviceLabel = intent.getStringExtra(WearInstallerLink.EXTRA_INSTALLED_WEAR_DEVICE);
        WearDeviceMode currentMode = app.wearDeviceMode();
        WearDeviceMode reconciled = WearInstallerLink.reconcileModeAfterInstall(currentMode, targetHint);
        if (reconciled != currentMode) {
            app.setWearDeviceMode(reconciled);
        }
        handshakeSession = new WearInstallerLink.HandshakeSession(targetHint, installedVer, deviceLabel);
        handshakeConfirmed = false;
        if (!app.hasService()) {
            requestWearCommunication();
        }
        refreshStatus();
        return true;
    }

    private View buildWearableThemePreview() {
        themePreview = new FrameLayout(activity);
        themePreviewBackground = ui.rounded(PhoneUiKit.CONTROL, 14);
        themePreview.setBackground(themePreviewBackground);
        themePreview.setClipToOutline(true);
        themeImage = new ImageView(activity);
        themeImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        themeImage.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        themePreview.addView(themeImage, new FrameLayout.LayoutParams(-1, ui.dp(92)));
        themePreviewShade = new View(activity);
        themePreviewShade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        themePreview.addView(themePreviewShade, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout copy = ui.column();
        copy.setGravity(Gravity.CENTER_VERTICAL);
        copy.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        themeTitle = ui.text("穿戴主题", 16, PhoneUiKit.INK, true);
        copy.addView(themeTitle);
        themeSummary = ui.text("经典", 13, PhoneUiKit.MUTED, false);
        themeSummary.setMaxLines(1);
        themeSummary.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(copy, themeSummary, 3);
        themePreview.addView(copy, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
        themePreview.setMinimumHeight(ui.dp(92));
        themePreview.setOnClickListener(view -> openWearableTheme());
        LinearLayout section = ui.column();
        ui.add(section, themePreview, 0);
        wearableThemeSyncStatus = ui.text("", 13, PhoneUiKit.MUTED, false);
        wearableThemeSyncStatus.setVisibility(View.GONE);
        wearableThemeSyncStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ui.add(section, wearableThemeSyncStatus, 6);
        retryWearableTheme = ui.button("重试同步", app::retryWearableTheme);
        retryWearableTheme.setVisibility(View.GONE);
        ui.add(section, retryWearableTheme, 6);
        return section;
    }

    void refreshStatus() {
        if (armZeppPairOnServiceStart && app.hasService()) {
            armZeppPairOnServiceStart = false;
            app.link.armZeppQuickPairWindow();
        }
        WearDeviceMode mode = app.wearDeviceMode();
        deviceModeButton.setText(WearDeviceMode.buttonLabel(mode));

        String installedWear = app.installedWearVersion();
        if (wearInstallerButton != null) {
            boolean showInstallerEntry = WearInstallerLink.supportsInstallerHelper(mode);
            wearInstallerButton.setVisibility(showInstallerEntry ? View.VISIBLE : View.GONE);
            if (showInstallerEntry) {
                boolean hasInstaller = WearInstallerLink.isInstallerInstalled(activity.getPackageManager());
                String latestWear = latestWearVersionSupplier.get();
                wearInstallerButton.setText(WearInstallerLink.buttonLabel(hasInstaller, installedWear, latestWear));
                wearInstallerButton.setActivated(WearInstallerLink.hasWearUpdate(installedWear, latestWear));
            }
        }

        var sync = app.wearableThemeSync();
        if (!sync.text().contentEquals(wearableThemeSyncStatus.getText())) {
            wearableThemeSyncStatus.setText(sync.text());
        }
        wearableThemeSection.setVisibility(mode.showsThemePreview() ? View.VISIBLE : View.GONE);
        if (mode.showsThemePreview() && !sync.text().isEmpty()) {
            wearableThemeSyncStatus.setVisibility(View.VISIBLE);
        } else {
            wearableThemeSyncStatus.setVisibility(View.GONE);
        }
        retryWearableTheme.setVisibility(mode.showsThemePreview() && sync.canRetry() ? View.VISIBLE : View.GONE);
        if (dialStudioButton != null) {
            WearDialConfig.Snapshot dialSnap = app.wearDialSnapshot();
            dialStudioButton.setText(dialSnap.buttonSummaryLabel());
            dialStudioButton.setActivated(!dialSnap.isDefault());
        }
        triggerModeButton.setText(triggerModeButtonLabel(app.wearableLongPress()));

        boolean showVelaControls = mode.showsVelaBandControls();
        bandDisplayButton.setText((mode.usesWatchLayoutTerminology() ? "穿戴布局 · " : "手环布局 · ")
                + (app.bandDisplay().twoPage() ? "双屏" : "单屏"));
        bandDisplayButton.setVisibility(showVelaControls ? View.VISIBLE : View.GONE);
        int autoExit = app.wearableAutoExitSeconds();
        autoExitButton.setText("息屏自动退出 · " + (autoExit <= 0 ? "关闭" : autoExit + " 秒"));
        autoExitButton.setVisibility(mode.showsAutoExitControl() ? View.VISIBLE : View.GONE);
        if (hapticsSubtitle != null) {
            hapticsSubtitle.setText(hapticsSubtitleLabel(mode));
        }
        hapticsToggle.setChecked(app.wearableHaptics());
        hapticsRow.setVisibility(showVelaControls ? View.VISIBLE : View.GONE);

        String link = app.link.status();
        String compact = WearDiagnostics.compactLinkStatus(link, app.hasService());
        linkStatus.setText(compact);
        List<String> devices = app.link.connectedDevices();
        connectedDevices.setText(String.join("\n", devices));
        connectedDevices.setVisibility(devices.isEmpty() ? View.GONE : View.VISIBLE);

        if (handshakeBannerView != null) {
            WearInstallerLink.HandshakeBanner banner = WearInstallerLink.evaluateHandshakeBanner(
                    handshakeSession, app.hasService(), devices, installedWear);
            if (banner == null) {
                handshakeBannerView.setVisibility(View.GONE);
            } else {
                boolean changedState = handshakeConfirmed != banner.confirmed();
                handshakeConfirmed = banner.confirmed();
                handshakeBannerView.setText(banner.message());
                if (changedState) {
                    styleHandshakeBanner(handshakeBannerView,
                            ThemeStyles.forVariant(app.phoneTheme().activeVariant(
                                    ZonedDateTime.now(), ThemeStyles.systemVariant(activity))));
                }
                handshakeBannerView.setVisibility(View.VISIBLE);
            }
        }

        connection.setText(app.hasService() ? "停止通信" : "启动通信");
        connection.setActivated(!app.hasService());
        boolean wearActive = app.hasService() || app.wearServiceEnabled();
        notificationKeepAliveHint.setVisibility(
                VendorKeepAlive.isWearNotificationBlocked(activity, wearActive)
                        ? View.VISIBLE : View.GONE);
        boolean batteryExempt = VendorKeepAlive.isIgnoringBatteryOptimizations(activity);
        String keepAliveLabel = VendorKeepAlive.wearableKeepAliveHintLabel(
                app.hasService(), batteryExempt,
                VendorKeepAlive.isColorOsFamily(), app.colorOsKeepAliveConfirmed());
        if (!keepAliveLabel.isEmpty()) {
            batteryKeepAliveHint.setText(keepAliveLabel);
            batteryKeepAliveHint.setVisibility(View.VISIBLE);
        } else {
            batteryKeepAliveHint.setVisibility(View.GONE);
        }
        boolean showAuthorize = mode.runsVela() && (app.link.canAuthorize() || app.link.isAuthorizing());
        authorize.setVisibility(showAuthorize ? View.VISIBLE : View.GONE);
        authorize.setEnabled(app.link.canAuthorize());
        authorize.setText(app.link.isAuthorizing() ? "正在等待小米运动健康授权…" : "授权小米设备通信");
        updateBlueOsWatchUi(mode);
        updateZeppWatchUi(mode);
    }

    private void chooseDeviceMode() {
        WearDeviceMode[] modes = WearDeviceMode.values();
        WearDeviceMode current = app.wearDeviceMode();
        int selected = 0;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i] == current) {
                selected = i;
                break;
            }
        }
        dialogs.builder().setTitle("选择穿戴设备类型")
                .setSingleChoiceItems(WearDeviceMode.dialogChoiceLabels(), selected, (dialog, which) -> {
                    WearDeviceMode chosen = modes[which];
                    app.setWearDeviceMode(chosen);
                    dialog.dismiss();
                    if (chosen == WearDeviceMode.BLUEOS && !app.link.hasBlueOsTarget()) {
                        openBlueOsWatchMenu();
                    } else if (chosen == WearDeviceMode.ZEPP_OS && !app.link.hasZeppTarget()) {
                        openZeppWatchMenu();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void updateBlueOsWatchUi(WearDeviceMode mode) {
        if (blueOsWatchButton == null || blueOsWatchStatus == null) return;
        if (!mode.showsBlueOsControls()) {
            blueOsWatchButton.setVisibility(View.GONE);
            blueOsWatchStatus.setVisibility(View.GONE);
            return;
        }
        blueOsWatchButton.setVisibility(View.VISIBLE);
        boolean bound = app.link.hasBlueOsTarget();
        blueOsWatchButton.setText(bound
                ? "蓝河手表 · " + app.link.blueOsTargetSummary()
                : "选择要连接的蓝河手表");
        String statusText = app.link.blueOsStatus();
        blueOsWatchStatus.setText(statusText);
        boolean distinctStatus = bound && !statusText.isEmpty() && (linkStatus == null || !statusText.contentEquals(linkStatus.getText()));
        blueOsWatchStatus.setVisibility(distinctStatus ? View.VISIBLE : View.GONE);
    }

    private void updateZeppWatchUi(WearDeviceMode mode) {
        if (zeppWatchButton == null || zeppWatchStatus == null) return;
        if (!mode.showsZeppControls()) {
            zeppWatchButton.setVisibility(View.GONE);
            zeppWatchStatus.setVisibility(View.GONE);
            return;
        }
        zeppWatchButton.setVisibility(View.VISIBLE);
        boolean pending = app.link.hasPendingZeppPair();
        boolean paired = app.link.hasZeppTarget();
        if (pending) {
            zeppWatchButton.setText("确认绑定华米手表 · " + app.link.pendingZeppPairDeviceName());
            zeppWatchButton.setActivated(true);
        } else if (paired) {
            zeppWatchButton.setText("华米手表 · " + app.link.zeppTargetSummary());
            zeppWatchButton.setActivated(false);
        } else if (app.link.isZeppQuickPairArmed()) {
            zeppWatchButton.setText("华米手表 · 配对窗口已开启（90 秒）");
            zeppWatchButton.setActivated(true);
        } else {
            zeppWatchButton.setText("配对华米手表（Amazfit / Zepp）");
            zeppWatchButton.setActivated(false);
        }
        String statusText = app.link.zeppStatus();
        zeppWatchStatus.setText(statusText);
        boolean distinctStatus = (paired || pending) && !statusText.isEmpty()
                && (linkStatus == null || !statusText.contentEquals(linkStatus.getText()));
        zeppWatchStatus.setVisibility(distinctStatus ? View.VISIBLE : View.GONE);
    }

    private void openZeppWatchMenu() {
        if (app.link.hasPendingZeppPair()) {
            String deviceName = app.link.pendingZeppPairDeviceName();
            dialogs.builder()
                    .setTitle("允许绑定华米手表？")
                    .setMessage("检测到「" + deviceName + "」正在通过 Zepp App 请求连接口袋车控。\n\n允许后将生成本机专属加密令牌，手表打开小程序即可秒连控车。")
                    .setPositiveButton("允许绑定", (d, w) -> {
                        if (app.link.approveZeppPair()) {
                            toast.accept("已允许绑定 " + deviceName);
                        }
                    })
                    .setNegativeButton("拒绝", (d, w) -> {
                        if (app.link.denyZeppPair()) {
                            toast.accept("已拒绝绑定请求");
                        }
                    })
                    .show();
            return;
        }
        if (!app.link.hasZeppTarget()) {
            String[] actions = {
                    "开启 90 秒免确认配对（推荐）",
                    "查看华米手表安装与连接说明"
            };
            dialogs.builder()
                    .setTitle("配对华米手表（Zepp OS）")
                    .setItems(actions, (d, which) -> {
                        if (which == 0) {
                            startZeppQuickPair();
                        } else if (which == 1) {
                            showZeppInstallGuide();
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        String[] actions = {
                app.hasService() ? "重新开启 90 秒配对（更换或重绑手表）" : "启动穿戴通信",
                "查看华米手表安装与保活说明",
                "解除绑定"
        };
        dialogs.builder()
                .setTitle("华米手表 · " + app.link.zeppTargetSummary())
                .setItems(actions, (d, which) -> {
                    if (which == 0) {
                        if (app.hasService()) startZeppQuickPair();
                        else requestWearCommunication();
                    } else if (which == 1) {
                        showZeppInstallGuide();
                    } else if (which == 2) {
                        app.link.clearZeppWatch();
                        toast.accept("已解除华米手表绑定");
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void startZeppQuickPair() {
        if (app.hasService()) {
            app.link.armZeppQuickPairWindow();
            toast.accept("已开启 90 秒配对窗口，请在手表打开「口袋车控」");
        } else {
            armZeppPairOnServiceStart = true;
            toast.accept("正在启动通信并开启 90 秒配对窗口…");
            requestWearCommunication();
        }
    }

    private void showZeppInstallGuide() {
        dialogs.builder()
                .setTitle("华米手表（Zepp OS）连接说明")
                .setMessage("1. 安装表端小程序：\n"
                        + "   • 应用商店版：在手机「Zepp」App 应用商店搜索安装「口袋车控」；\n"
                        + "   • 扫码内测版：在 Zepp App「我的 → 设置 → 关于」连点 Zepp 图标 7 次开启开发者模式，进入「小程序 → 开发者模式 → 扫码」安装。\n\n"
                        + "2. 配对与日常使用：\n"
                        + "   • 保持手机端「Zepp」App 与「口袋车控」穿戴通信后台运行（建议将两款 App 电池策略均设为「无限制」）；\n"
                        + "   • 点击「开启 90 秒免确认配对」，再在手表上打开「口袋车控」即可自动完成一次性令牌绑定，后续抬腕打开即秒连。")
                .setPositiveButton("开启 90 秒配对", (d, w) -> startZeppQuickPair())
                .setNegativeButton("知道了", null)
                .show();
    }

    private void openBlueOsWatchMenu() {
        if (!canConnectBluetooth()) {
            requestBlueOsBluetoothPermissions();
            return;
        }
        if (!app.link.hasBlueOsTarget()) {
            showBlueOsWatchPicker();
            return;
        }
        String[] actions = {
                app.hasService() ? "立即重连手表（请先在表端打开腕上车控）" : "启动通信并连接手表",
                "更换绑定的手表",
                "解除绑定"
        };
        dialogs.builder()
                .setTitle("蓝河手表 · " + app.link.blueOsTargetSummary())
                .setItems(actions, (dialog, which) -> {
                    if (which == 0) {
                        if (app.hasService()) {
                            if (Build.VERSION.SDK_INT >= 31 && !canScanBluetooth()) {
                                activity.requestPermissions(
                                        new String[]{Manifest.permission.BLUETOOTH_SCAN}, bluetoothRequestCode);
                            }
                            app.link.reconnectBlueOsWatch();
                        } else {
                            requestWearCommunication();
                        }
                    } else if (which == 1) {
                        showBlueOsWatchPicker();
                    } else if (which == 2) {
                        app.link.clearBlueOsWatch();
                        toast.accept("已解除蓝河手表绑定");
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void requestBlueOsBluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            List<String> needed = new ArrayList<>();
            if (activity.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
            if (activity.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_SCAN);
            }
            if (!needed.isEmpty()) {
                activity.requestPermissions(needed.toArray(new String[0]), blueOsBluetoothRequestCode);
                return;
            }
        }
        showBlueOsWatchPicker();
    }

    void onBlueOsPermissionResult() {
        if (canConnectBluetooth()) showBlueOsWatchPicker();
        else toast.accept("请在系统设置里允许附近设备权限");
    }

    private void showBlueOsWatchPicker() {
        List<BlueOsWatchLink.Candidate> candidates = BlueOsWatchLink.bondedCandidates(activity);
        if (candidates.isEmpty()) {
            dialogs.builder()
                    .setTitle("蓝河手表直连（vivo / iQOO）")
                    .setMessage("未检测到已配对的蓝牙设备。请先在系统蓝牙或「vivo 运动健康」中完成手表配对，并用 OrbitV 将蓝河版「腕上车控」RPK 安装到手表后再回来选择。")
                    .setPositiveButton("知道了", null)
                    .show();
            return;
        }
        String[] labels = new String[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            BlueOsWatchLink.Candidate item = candidates.get(i);
            labels[i] = (item.likelyBlueOs() ? "★ " : "") + item.displayLabel();
        }
        dialogs.builder()
                .setTitle("选择已配对的蓝河手表")
                .setItems(labels, (dialog, index) -> {
                    BlueOsWatchLink.Candidate chosen = candidates.get(index);
                    app.link.bindBlueOsWatch(chosen.address(), chosen.name());
                    toast.accept("已绑定 " + chosen.displayLabel() + "，请先在手表打开「腕上车控」");
                    if (!app.hasService()) requestWearCommunication();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    void toggleService() {
        if (app.hasService()) {
            armZeppPairOnServiceStart = false;
            app.setWearServiceEnabled(false);
            activity.stopService(new Intent(activity, BandService.class));
            return;
        }
        requestWearCommunication();
    }

    static List<String> requiredWearCommunicationPermissions(
            int sdkInt,
            boolean hasBluetoothConnect,
            boolean hasBluetoothScan,
            boolean needsBlueOsScan,
            boolean shouldAskNotifications) {
        List<String> permissions = new ArrayList<>(3);
        if (sdkInt >= 31 && !hasBluetoothConnect) {
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (sdkInt >= 31 && needsBlueOsScan && !hasBluetoothScan) {
            permissions.add(Manifest.permission.BLUETOOTH_SCAN);
        }
        if (sdkInt >= 33 && shouldAskNotifications) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        return List.copyOf(permissions);
    }

    private void requestWearCommunication() {
        boolean needsBlueOsScan = app.wearDeviceMode().runsBlueOs() || app.link.hasBlueOsTarget();
        boolean shouldAskNotifications = Build.VERSION.SDK_INT >= 33
                && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
                && !activity.getPreferences(Context.MODE_PRIVATE).getBoolean("askedNotifications", false);
        if (shouldAskNotifications) {
            activity.getPreferences(Context.MODE_PRIVATE).edit().putBoolean("askedNotifications", true).apply();
        }
        List<String> permissions = requiredWearCommunicationPermissions(
                Build.VERSION.SDK_INT,
                canConnectBluetooth(),
                canScanBluetooth(),
                needsBlueOsScan,
                shouldAskNotifications);
        if (permissions.isEmpty()) startBandService();
        else activity.requestPermissions(permissions.toArray(new String[0]), bluetoothRequestCode);
    }

    void onBluetoothPermissionResult() {
        if (!canConnectBluetooth()) {
            armZeppPairOnServiceStart = false;
            toast.accept("请在系统设置里允许连接附近设备");
            return;
        }
        if (app.hasService()) {
            if (app.wearDeviceMode().runsBlueOs() || app.link.hasBlueOsTarget()) {
                app.link.reconnectBlueOsWatch();
            }
            return;
        }
        startBandService();
    }

    boolean canConnectBluetooth() {
        return Build.VERSION.SDK_INT < 31
                || activity.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }

    boolean canScanBluetooth() {
        return Build.VERSION.SDK_INT < 31
                || activity.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void startBandService() {
        try {
            activity.startForegroundService(new Intent(activity, BandService.class));
        } catch (RuntimeException unavailable) {
            armZeppPairOnServiceStart = false;
            app.note("穿戴通信待恢复", "系统未能启动通信，请检查附近设备权限后重新打开 App", true);
            toast.accept("系统未能启动手环通信");
        }
    }

    void openPhoneTheme() {
        openThemeEditor(false);
    }

    void openLauncherIcons(Runnable onChanged) {
        LauncherIcons.show(activity, dialogs, SettingsPageController.DEFAULT_LAUNCHER_ALIAS,
                R.mipmap.ic_launcher, R.mipmap.ic_launcher_mono, R.mipmap.ic_launcher_coral, R.mipmap.ic_launcher_cobalt,
                onChanged);
    }

    void openWearableTheme() {
        openThemeEditor(true);
    }

    void openWearDialStudio() {
        openWearDialStudio(null);
    }

    void openWearDialStudio(Runnable afterSaved) {
        WearDialStudioDialog.show(activity, app, dialogs, ui, toast, () -> {
            refreshStatus();
            if (afterSaved != null) afterSaved.run();
        }, this::launchCustomCarImagePicker);
    }

    private void launchCustomCarImagePicker(Consumer<Uri> callback) {
        this.pendingCarImageCallback = callback;
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("image/*");
            activity.startActivityForResult(intent, PICK_CUSTOM_CAR_IMAGE_REQUEST);
        } catch (Exception fallback) {
            try {
                Intent getContent = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*");
                activity.startActivityForResult(getContent, PICK_CUSTOM_CAR_IMAGE_REQUEST);
            } catch (Exception unavailable) {
                pendingCarImageCallback = null;
                toast.accept("当前系统未找到可用的图片选择器");
            }
        }
    }

    boolean onActivityResult(int request, int resultCode, Intent data) {
        if (request != PICK_CUSTOM_CAR_IMAGE_REQUEST) return false;
        Consumer<Uri> callback = pendingCarImageCallback;
        pendingCarImageCallback = null;
        if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null && callback != null) {
            callback.accept(data.getData());
        }
        return true;
    }

    private void openThemeEditor(boolean wearable) {
        app.ioExecutor().execute(() -> {
            var downloaded = new OnlineThemes(activity).downloaded();
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                var current = wearable ? app.wearableTheme() : app.phoneTheme();
                ThemeEditor.showOnPhone(activity, ui.themeStyles(), current, downloaded,
                        wearable ? "穿戴主题" : "手机主题", wearable,
                        () -> openOnlineThemes(wearable), theme -> {
                            if (wearable) app.setWearableTheme(theme);
                            else app.setPhoneTheme(theme);
                            refreshThemeClock.run();
                        });
            });
        });
    }

    private void openOnlineThemes(boolean wearable) {
        var current = wearable ? app.wearableTheme() : app.phoneTheme();
        Runnable back = wearable ? this::openWearableTheme : this::openPhoneTheme;
        new OnlineThemePicker(activity, dialogs).open(wearable, current.online(), back, (selection, syncWearable) -> {
            if (!wearable) app.setPhoneTheme(app.phoneTheme().withOnline(selection));
            if (syncWearable) app.setWearableTheme(app.wearableTheme().withOnline(selection));
            refreshThemeClock.run();
        });
    }

    static final String BATTERY_RESTRICTION_HINT_LABEL = "省电策略受限（锁屏易冻结蓝牙）· 设为无限制";

    static boolean shouldShowBatteryOptimizationHint(boolean serviceRunning, boolean batteryOptimizationExempt) {
        return serviceRunning && !batteryOptimizationExempt;
    }

    static String triggerModeButtonLabel(boolean longPress) {
        return "车控触发方式 · " + (longPress ? "长按触发" : "弹框确认");
    }

    static String hapticsSubtitleLabel(WearDeviceMode mode) {
        if (mode == WearDeviceMode.BLUEOS) {
            return "蓝河手表确认、执行与异常提示时短震";
        }
        if (mode == WearDeviceMode.ZEPP_OS) {
            return "华米手表确认、执行与异常提示时短震";
        }
        return "轻量版手环确认、执行与异常提示时短震";
    }

    private void chooseTriggerMode() {
        int selected = app.wearableLongPress() ? 1 : 0;
        dialogs.builder().setTitle("车控触发方式")
                .setSingleChoiceItems(new String[]{
                        "弹框确认 · 点击按钮后按需弹出二次确认框",
                        "长按触发 · 按住按钮蓄力直接执行，免穿戴确认框"
                }, selected, (dialog, which) -> {
                    app.setWearableTriggerMode(which == 1 ? GarageApp.TRIGGER_LONG_PRESS : GarageApp.TRIGGER_DIALOG);
                    dialog.dismiss();
                }).setNegativeButton("取消", null).show();
    }

    private void chooseBandDisplay() {
        int selected = app.bandDisplay().twoPage() ? 1 : 0;
        String title = app.wearDeviceMode().usesWatchLayoutTerminology() ? "穿戴布局" : "手环布局";
        dialogs.builder().setTitle(title)
                .setSingleChoiceItems(new String[]{"单屏 · 车况与车控上下滚动", "双屏 · 车况与车控分开展示"}, selected,
                        (dialog, which) -> {
                            app.selectBandDisplay(which == 1);
                            dialog.dismiss();
                        }).setNegativeButton("取消", null).show();
    }

    private void chooseAutoExitSeconds() {
        int current = app.wearableAutoExitSeconds();
        final int[] selectedSeconds = {current > 0 ? current : GarageApp.DEFAULT_AUTO_EXIT_SECONDS};
        LinearLayout content = ui.column();
        content.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(8));

        LinearLayout toggleRow = ui.row();
        toggleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView toggleLabel = ui.text("启用息屏自动退出", 15, PhoneUiKit.INK, false);
        toggleRow.addView(toggleLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch enabledSwitch = ui.styledSwitch("启用息屏自动退出");
        enabledSwitch.setChecked(current > 0);
        toggleRow.addView(enabledSwitch);
        content.addView(toggleRow);

        TextView summary = ui.text("", 14, PhoneUiKit.MUTED, false);
        ui.add(content, summary, 12);

        SeekBar seekBar = new SeekBar(activity);
        seekBar.setContentDescription("息屏自动退出时长");
        seekBar.setMax(GarageApp.MAX_AUTO_EXIT_SECONDS - GarageApp.MIN_AUTO_EXIT_SECONDS);
        seekBar.setProgress(selectedSeconds[0] - GarageApp.MIN_AUTO_EXIT_SECONDS);
        seekBar.setEnabled(enabledSwitch.isChecked());
        ui.add(content, seekBar, 10);

        LinearLayout bounds = ui.row();
        TextView minLabel = ui.text(GarageApp.MIN_AUTO_EXIT_SECONDS + " 秒", 12, PhoneUiKit.MUTED, false);
        TextView maxLabel = ui.text(GarageApp.MAX_AUTO_EXIT_SECONDS + " 秒", 12, PhoneUiKit.MUTED, false);
        maxLabel.setGravity(Gravity.END);
        bounds.addView(minLabel, new LinearLayout.LayoutParams(0, -2, 1));
        bounds.addView(maxLabel, new LinearLayout.LayoutParams(0, -2, 1));
        ui.add(content, bounds, 4);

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

    void renderThemes(ZonedDateTime now, FrameLayout homeRoot, ImageView homeBackdrop,
                      View homeFade, View navigationShade, TextView phoneThemeSetting, boolean solidPage) {
        ThemeConfig.Variant system = ThemeStyles.systemVariant(activity);
        ThemeStyles.Palette phonePalette = renderPhoneTheme(now, system, homeRoot, homeBackdrop,
                homeFade, navigationShade, phoneThemeSetting, solidPage);
        renderWearableThemePreview(now, system, phonePalette);
    }

    private ThemeStyles.Palette renderPhoneTheme(ZonedDateTime now, ThemeConfig.Variant system,
                                                 FrameLayout homeRoot, ImageView homeBackdrop,
                                                 View homeFade, View navigationShade,
                                                 TextView phoneThemeSetting, boolean solidPage) {
        ThemeConfig config = app.phoneTheme();
        ThemeConfig.Variant active = config.activeVariant(now, system);
        boolean day = active == ThemeConfig.Variant.DAY;
        int shade = day ? 0x00000000 : 0x180d1626;
        boolean themed = config.online() == null
                ? ThemeArtwork.show(homeBackdrop, config.asset(active), shade, 1)
                : ThemeArtwork.show(homeBackdrop,
                ThemeFiles.asset(activity, config.online(), OnlineTheme.Asset.phone(active)), shade, 1);
        ThemeStyles.Palette palette = themed ? ThemeStyles.forVariant(active) : null;
        ui.themeStyles().apply(palette);
        homeRoot.setBackgroundColor(themed ? palette.background() : PhoneUiKit.BG);
        if (themed) {
            homeFade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x990d1724, 0x730d1724, 0x000d1724}));
            navigationShade.setBackgroundColor(0xb00d1724);
        } else {
            homeFade.setBackground(null);
            navigationShade.setBackgroundColor(PhoneUiKit.BG);
        }
        if (phoneThemeSetting != null) {
            phoneThemeSetting.setText(config.summary(active, ThemeConfig.SYSTEM_LABEL));
        }
        int barColor = Build.VERSION.SDK_INT >= 30 ? Color.TRANSPARENT
                : solidPage && themed ? palette.background() : PhoneUiKit.BG;
        ThemeStyles.applySystemBars(activity.getWindow(), barColor, solidPage && palette == ThemeStyles.DAY);
        return palette;
    }

    private void renderWearableThemePreview(ZonedDateTime now, ThemeConfig.Variant system,
                                            ThemeStyles.Palette phonePalette) {
        ThemeConfig config = app.wearableTheme();
        ThemeConfig.Variant active = config.activeVariant(now, system);
        boolean previewHasArtwork = config.online() == null
                ? ThemeArtwork.show(themeImage, config.wearableAsset(active), 0)
                : ThemeArtwork.show(themeImage,
                ThemeFiles.asset(activity, config.online(), OnlineTheme.Asset.watch(active)), 0, 2);
        boolean classic = config.isClassic();
        ThemeStyles.Palette previewPalette = classic ? ThemeStyles.forVariant(active) : phonePalette;
        themePreviewBackground.setColor(classic
                ? previewPalette.background()
                : PhoneUiKit.surfaceColor(PhoneUiKit.CONTROL, previewPalette));
        themePreviewShade.setBackground(previewHasArtwork
                ? new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xc40d1724, 0x880d1724, 0x1a0d1724})
                : null);
        themeTitle.setTextColor(previewHasArtwork ? 0xfff3f8fc : PhoneUiKit.foreground(PhoneUiKit.INK, previewPalette));
        themeSummary.setTextColor(previewHasArtwork ? 0xfff3f8fc : PhoneUiKit.foreground(PhoneUiKit.MUTED, previewPalette));
        String summary = config.wearableSummary(active);
        themeSummary.setText(summary);
        themePreview.setContentDescription("穿戴主题，" + summary);
    }
}
