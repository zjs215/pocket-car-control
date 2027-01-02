package com.otrong.carcontrol.phone;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.SharedPreferences;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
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
    static final int PICK_CUSTOM_CAR_IMAGE_REQUEST = MainActivityRequestCodes.PICK_CUSTOM_CAR_IMAGE_REQUEST;
    private static final int[] AUTO_EXIT_PRESETS = {15, 30, 45, 60};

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
    private boolean syncingServiceSwitch;
    private int linkStatusBaseColor = PhoneUiKit.MUTED;
    private ThemeStyles.Palette activePhonePalette;
    private Runnable activeDialogRefresh;
    private WearConnectionPanel activeConnectionPanel;

    private LinearLayout panelRoot;
    private TextView linkStatus;
    private Switch serviceSwitch;
    private TextView connectedDevices;
    private TextView handshakeBannerView;
    private LinearLayout manualSwitchSuggestionCard;
    private TextView manualSwitchSuggestionText;
    private Button manualSwitchAcceptBtn;
    private Button manualSwitchAutoBtn;
    private Button manualSwitchDismissBtn;
    private TextView unsupportedDeviceNoticeView;
    private LinearLayout firstConnectGuideCard;
    private TextView firstConnectGuideTitle;
    private TextView firstConnectGuideSteps;
    private TextView firstConnectGuideHint;
    private boolean firstConnectGuideBlueOsHighlight;
    private Button wearInstallerButton;
    private Button connection;
    private Button notificationKeepAliveHint;
    private Button batteryKeepAliveHint;
    private Button officialAppKeepAliveHint;
    private Button authorize;
    private Button blueOsWatchButton;
    private TextView blueOsWatchStatus;
    private Button zeppWatchButton;
    private TextView zeppWatchStatus;
    private Button huaweiWatchButton;
    private TextView huaweiWatchStatus;

    private LinearLayout bentoRow1;
    private FrameLayout themePreview;
    private GradientDrawable themePreviewBackground;
    private ImageView themeImage;
    private View themePreviewShade;
    private TextView themeTitle;
    private TextView themeChevron;
    private TextView themeSummary;
    private TextView wearableThemeSyncStatus;
    private Button retryWearableTheme;

    private LinearLayout dialStudioTile;
    private TextView dialStudioTitle;
    private TextView dialStudioSummary;

    private LinearLayout interactionTile;
    private TextView interactionTileTitle;
    private TextView interactionTileSummary;

    private LinearLayout deviceTile;
    private TextView deviceTileTitle;
    private TextView deviceTileSummary;
    private boolean deviceTileHighlighted;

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

        // 1. Compact Header + Master Communication Switch
        LinearLayout headerRow = ui.row();
        LinearLayout headerCopy = ui.column();
        headerCopy.addView(ui.text("穿戴设备", 18, PhoneUiKit.INK, true));
        linkStatus = ui.text("", 13, PhoneUiKit.MUTED, false);
        ui.themeStyles().bind(linkStatus, (target, palette) ->
                ((TextView) target).setTextColor(PhoneUiKit.foreground(linkStatusBaseColor, palette)));
        ui.add(headerCopy, linkStatus, 3);
        headerRow.addView(headerCopy, new LinearLayout.LayoutParams(0, -2, 1f));

        serviceSwitch = ui.styledSwitch("启用穿戴通信");
        serviceSwitch.setMinimumHeight(ui.dp(48));
        serviceSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (syncingServiceSwitch || checked == app.hasService()) return;
            if (checked) {
                syncingServiceSwitch = true;
                button.setChecked(false);
                syncingServiceSwitch = false;
                requestWearCommunication();
            } else {
                toggleService();
            }
        });
        headerRow.addView(serviceSwitch, new LinearLayout.LayoutParams(-2, ui.dp(48)));
        ui.add(bandPanel, headerRow, 0);

        connectedDevices = ui.text("", 13, PhoneUiKit.INK, false);
        connectedDevices.setLineSpacing(ui.dp(2), 1f);
        ui.add(bandPanel, connectedDevices, 3);

        // 2. Contextual Onboarding / Exception Banners (0dp height in healthy connected state)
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

        manualSwitchSuggestionCard = ui.column();
        manualSwitchSuggestionCard.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        ui.bindSurface(manualSwitchSuggestionCard, PhoneUiKit.CONTROL, 12);
        manualSwitchSuggestionText = ui.text("", 12, PhoneUiKit.INK, false);
        manualSwitchSuggestionText.setLineSpacing(ui.dp(2), 1f);
        manualSwitchSuggestionCard.addView(manualSwitchSuggestionText);
        LinearLayout suggestionActions = ui.row();
        manualSwitchAcceptBtn = buildSegmentPill("");
        manualSwitchAutoBtn = buildSegmentPill("恢复自动识别");
        manualSwitchDismissBtn = buildSegmentPill("忽略");
        suggestionActions.addView(manualSwitchAcceptBtn, new LinearLayout.LayoutParams(0, ui.dp(34), 1.3f));
        LinearLayout.LayoutParams autoBtnLp = new LinearLayout.LayoutParams(0, ui.dp(34), 1.1f);
        autoBtnLp.setMarginStart(ui.dp(6));
        suggestionActions.addView(manualSwitchAutoBtn, autoBtnLp);
        LinearLayout.LayoutParams dismissBtnLp = new LinearLayout.LayoutParams(0, ui.dp(34), 0.7f);
        dismissBtnLp.setMarginStart(ui.dp(6));
        suggestionActions.addView(manualSwitchDismissBtn, dismissBtnLp);
        ui.add(manualSwitchSuggestionCard, suggestionActions, 8);
        manualSwitchSuggestionCard.setVisibility(View.GONE);
        ui.add(bandPanel, manualSwitchSuggestionCard, 8);

        unsupportedDeviceNoticeView = ui.text("", 12, PhoneUiKit.MUTED, false);
        unsupportedDeviceNoticeView.setLineSpacing(ui.dp(3), 1f);
        unsupportedDeviceNoticeView.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        ui.bindSurface(unsupportedDeviceNoticeView, PhoneUiKit.CONTROL, 12);
        unsupportedDeviceNoticeView.setVisibility(View.GONE);
        ui.add(bandPanel, unsupportedDeviceNoticeView, 8);

        firstConnectGuideCard = ui.column();
        firstConnectGuideCard.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        firstConnectGuideCard.setFocusable(true);
        firstConnectGuideCard.setOnClickListener(view -> openDeviceManagementDialog());
        firstConnectGuideTitle = ui.text("", 13, PhoneUiKit.MINT, true);
        firstConnectGuideCard.addView(firstConnectGuideTitle);
        firstConnectGuideSteps = ui.text("", 12, PhoneUiKit.INK, false);
        firstConnectGuideSteps.setLineSpacing(ui.dp(3), 1f);
        ui.add(firstConnectGuideCard, firstConnectGuideSteps, 5);
        LinearLayout guideFooter = ui.row();
        guideFooter.setGravity(Gravity.CENTER_VERTICAL);
        firstConnectGuideHint = ui.text("", 12, PhoneUiKit.MINT, true);
        guideFooter.addView(firstConnectGuideHint, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView guideChevron = ui.text("›", 16, PhoneUiKit.MINT, false);
        guideChevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        guideFooter.addView(guideChevron);
        ui.add(firstConnectGuideCard, guideFooter, 6);
        ui.themeStyles().bind(firstConnectGuideCard, (view, palette) -> styleFirstConnectGuideCard(palette));
        firstConnectGuideCard.setVisibility(View.GONE);
        ui.add(bandPanel, firstConnectGuideCard, 8);

        connection = ui.button("启动通信", this::toggleService);
        ui.add(bandPanel, connection, 10);

        authorize = ui.button("授权小米设备通信", () -> app.link.authorize());
        authorize.setVisibility(View.GONE);
        ui.add(bandPanel, authorize, 8);

        blueOsWatchButton = ui.button("选择要连接的蓝河手表", this::openBlueOsWatchMenu);
        blueOsWatchButton.setVisibility(View.GONE);
        ui.add(bandPanel, blueOsWatchButton, 8);
        blueOsWatchStatus = ui.text("", 12, PhoneUiKit.MUTED, false);
        blueOsWatchStatus.setVisibility(View.GONE);
        ui.add(bandPanel, blueOsWatchStatus, 4);

        zeppWatchButton = ui.button("配对华米手表（Amazfit / Zepp）", this::openZeppWatchMenu);
        zeppWatchButton.setVisibility(View.GONE);
        ui.add(bandPanel, zeppWatchButton, 8);
        zeppWatchStatus = ui.text("", 12, PhoneUiKit.MUTED, false);
        zeppWatchStatus.setVisibility(View.GONE);
        ui.add(bandPanel, zeppWatchStatus, 4);

        huaweiWatchButton = ui.button("配置华为运动手表（GT / FIT）", this::openHuaweiWatchMenu);
        huaweiWatchButton.setVisibility(View.GONE);
        ui.add(bandPanel, huaweiWatchButton, 8);
        huaweiWatchStatus = ui.text("", 12, PhoneUiKit.MUTED, false);
        huaweiWatchStatus.setVisibility(View.GONE);
        ui.add(bandPanel, huaweiWatchStatus, 4);

        wearInstallerButton = ui.button("打开安装助手 · 安装手表 / 手环端", this::handleTopLevelWearUpdateOrInstallerClick);
        wearInstallerButton.setVisibility(View.GONE);
        ui.add(bandPanel, wearInstallerButton, 8);

        notificationKeepAliveHint = ui.button(VendorKeepAlive.FOREGROUND_NOTIFICATION_HINT_LABEL,
                () -> VendorKeepAlive.openAppNotificationSettings(activity, toast));
        notificationKeepAliveHint.setVisibility(View.GONE);
        ui.add(bandPanel, notificationKeepAliveHint, 8);

        batteryKeepAliveHint = ui.button(BATTERY_RESTRICTION_HINT_LABEL, showBatteryGuide);
        batteryKeepAliveHint.setVisibility(View.GONE);
        ui.add(bandPanel, batteryKeepAliveHint, 8);

        officialAppKeepAliveHint = ui.button("", this::showOfficialAppKeepAliveGuide);
        officialAppKeepAliveHint.setVisibility(View.GONE);
        ui.add(bandPanel, officialAppKeepAliveHint, 8);

        // 3. Streamlined 2x2 Bento Grid (Theme + Dial Studio / Interaction + Device Management)
        bentoRow1 = ui.row();
        bentoRow1.setBaselineAligned(false);
        View themeTile = buildWearableThemeTile();
        bentoRow1.addView(themeTile, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        dialStudioTile = buildBentoTile("表盘定制", "默认车图与按键", this::openWearDialStudio, true);
        dialStudioTitle = (TextView) ((LinearLayout) dialStudioTile.getChildAt(0)).getChildAt(0);
        dialStudioSummary = (TextView) dialStudioTile.getChildAt(1);
        LinearLayout.LayoutParams rightTileLp1 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        rightTileLp1.setMarginStart(ui.dp(8));
        bentoRow1.addView(dialStudioTile, rightTileLp1);
        ui.add(bandPanel, bentoRow1, 12);

        wearableThemeSyncStatus = ui.text("", 12, PhoneUiKit.MUTED, false);
        wearableThemeSyncStatus.setVisibility(View.GONE);
        wearableThemeSyncStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ui.add(bandPanel, wearableThemeSyncStatus, 6);
        retryWearableTheme = ui.button("重试主题同步", app::retryWearableTheme);
        retryWearableTheme.setVisibility(View.GONE);
        ui.add(bandPanel, retryWearableTheme, 6);

        LinearLayout bentoRow2 = ui.row();
        bentoRow2.setBaselineAligned(false);
        interactionTile = buildBentoTile("操控与显示", "", this::onInteractionTileClicked, false);
        interactionTileTitle = (TextView) ((LinearLayout) interactionTile.getChildAt(0)).getChildAt(0);
        interactionTileSummary = (TextView) interactionTile.getChildAt(1);
        bentoRow2.addView(interactionTile, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        deviceTile = buildBentoTile("设备与连接", "", this::openDeviceManagementDialog, false);
        deviceTileTitle = (TextView) ((LinearLayout) deviceTile.getChildAt(0)).getChildAt(0);
        deviceTileSummary = (TextView) deviceTile.getChildAt(1);
        ui.themeStyles().bind(deviceTileSummary, (target, palette) ->
                ((TextView) target).setTextColor(PhoneUiKit.foreground(
                        deviceTileHighlighted ? PhoneUiKit.MINT : PhoneUiKit.MUTED, palette)));
        LinearLayout.LayoutParams rightTileLp2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        rightTileLp2.setMarginStart(ui.dp(8));
        bentoRow2.addView(deviceTile, rightTileLp2);
        ui.add(bandPanel, bentoRow2, 8);

        return bandPanel;
    }

    static int resolveAnchoredTileHeight(int contentHeight, int minHeight, int specMode, int specSize) {
        int desired = Math.max(Math.max(0, minHeight), Math.max(0, contentHeight));
        if (specMode == View.MeasureSpec.EXACTLY) {
            return Math.max(0, specSize);
        }
        if (specMode == View.MeasureSpec.AT_MOST) {
            return Math.min(desired, Math.max(0, specSize));
        }
        return desired;
    }

    /**
     * Content-anchored bento tile FrameLayout whose intrinsic height is determined strictly by its
     * foreground text column ({@code anchorContentView}) while keeping {@link android.view.ViewOutlineProvider#BACKGROUND}
     * rounded-corner clipping intact. Prevents {@code MATCH_PARENT} backdrop views ({@code themePreviewShade}
     * via {@link View#getDefaultSize} under {@code AT_MOST} or full-res wallpaper bitmaps) from inflating
     * Row 1 to viewport height and pushing Row 2 / Runtime Logs out of bounds.
     */
    private static final class ContentAnchoredTileFrame extends FrameLayout {
        private View anchorContentView;

        ContentAnchoredTileFrame(Context context) {
            super(context);
        }

        void setAnchorContentView(View anchorContentView) {
            this.anchorContentView = anchorContentView;
            requestLayout();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            View anchor = anchorContentView;
            if (anchor == null || anchor.getParent() != this || anchor.getVisibility() == GONE) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
                return;
            }
            measureChildWithMargins(anchor, widthMeasureSpec, 0, heightMeasureSpec, 0);
            LayoutParams anchorLp = (LayoutParams) anchor.getLayoutParams();
            int contentW = Math.max(getSuggestedMinimumWidth(),
                    anchor.getMeasuredWidth() + anchorLp.leftMargin + anchorLp.rightMargin
                            + getPaddingLeft() + getPaddingRight());
            int contentH = anchor.getMeasuredHeight() + anchorLp.topMargin + anchorLp.bottomMargin
                    + getPaddingTop() + getPaddingBottom();

            int resolvedW = resolveSize(contentW, widthMeasureSpec);
            int resolvedH = resolveAnchoredTileHeight(
                    contentH,
                    getSuggestedMinimumHeight(),
                    MeasureSpec.getMode(heightMeasureSpec),
                    MeasureSpec.getSize(heightMeasureSpec));
            int exactW = Math.max(0, resolvedW - getPaddingLeft() - getPaddingRight());
            int exactH = Math.max(0, resolvedH - getPaddingTop() - getPaddingBottom());
            int childWSpec = MeasureSpec.makeMeasureSpec(exactW, MeasureSpec.EXACTLY);
            int childHSpec = MeasureSpec.makeMeasureSpec(exactH, MeasureSpec.EXACTLY);

            for (int i = 0, count = getChildCount(); i < count; i++) {
                View child = getChildAt(i);
                if (child == anchor || child.getVisibility() == GONE) continue;
                child.measure(childWSpec, childHSpec);
            }
            setMeasuredDimension(resolvedW, resolvedH);
        }
    }

    private View buildWearableThemeTile() {
        ContentAnchoredTileFrame frame = new ContentAnchoredTileFrame(activity);
        themePreview = frame;
        themePreviewBackground = ui.rounded(PhoneUiKit.CONTROL, 14);
        themePreview.setBackground(themePreviewBackground);
        themePreview.setClipToOutline(true);
        themePreview.setMinimumHeight(ui.dp(68));
        themePreview.setFocusable(true);

        themeImage = new ImageView(activity);
        themeImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        themeImage.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        themePreview.addView(themeImage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        themePreviewShade = new View(activity);
        themePreviewShade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        themePreview.addView(themePreviewShade, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout copy = ui.column();
        copy.setGravity(Gravity.CENTER_VERTICAL);
        copy.setMinimumHeight(ui.dp(68));
        copy.setPaddingRelative(ui.dp(12), ui.dp(10), ui.dp(10), ui.dp(10));

        LinearLayout topRow = ui.row();
        themeTitle = ui.text("穿戴主题", 14, PhoneUiKit.INK, true);
        themeTitle.setMaxLines(1);
        themeTitle.setEllipsize(TextUtils.TruncateAt.END);
        topRow.addView(themeTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        themeChevron = ui.text("›", 17, PhoneUiKit.MUTED, false);
        themeChevron.setPaddingRelative(ui.dp(4), 0, 0, 0);
        themeChevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        topRow.addView(themeChevron);
        copy.addView(topRow);

        themeSummary = ui.text("经典", 12, PhoneUiKit.MUTED, false);
        themeSummary.setMaxLines(2);
        themeSummary.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(copy, themeSummary, 3);

        themePreview.addView(copy, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL));
        frame.setAnchorContentView(copy);
        themePreview.setOnClickListener(view -> openWearableTheme());
        return themePreview;
    }

    private LinearLayout buildBentoTile(String titleText, String initialSummary, Runnable onClick, boolean accentWhenActivated) {
        LinearLayout tile = ui.column();
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setMinimumHeight(ui.dp(68));
        tile.setPaddingRelative(ui.dp(12), ui.dp(10), ui.dp(10), ui.dp(10));
        tile.setFocusable(true);
        ui.themeStyles().bind(tile, (view, palette) -> applyBentoTileBackground(view, palette));

        LinearLayout topRow = ui.row();
        TextView title = ui.text(titleText, 14, PhoneUiKit.INK, true);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        if (accentWhenActivated) {
            ui.themeStyles().bind(title, (target, palette) -> ((TextView) target).setTextColor(
                    new ColorStateList(PhoneUiKit.BUTTON_STATES, new int[]{
                            PhoneUiKit.foreground(0xff81939a, palette),
                            PhoneUiKit.foreground(PhoneUiKit.MINT, palette),
                            PhoneUiKit.foreground(PhoneUiKit.INK, palette)})));
        }
        topRow.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView chevron = ui.text("›", 17, PhoneUiKit.MUTED, false);
        chevron.setPaddingRelative(ui.dp(4), 0, 0, 0);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        topRow.addView(chevron);
        tile.addView(topRow);

        TextView summary = ui.text(initialSummary, 12, PhoneUiKit.MUTED, false);
        summary.setMaxLines(2);
        summary.setEllipsize(TextUtils.TruncateAt.END);
        if (accentWhenActivated) {
            ui.themeStyles().bind(summary, (target, palette) -> ((TextView) target).setTextColor(
                    new ColorStateList(PhoneUiKit.BUTTON_STATES, new int[]{
                            PhoneUiKit.foreground(PhoneUiKit.MUTED, palette),
                            PhoneUiKit.foreground(PhoneUiKit.MINT, palette),
                            PhoneUiKit.foreground(PhoneUiKit.MUTED, palette)})));
        }
        ui.add(tile, summary, 3);
        tile.setOnClickListener(view -> onClick.run());
        return tile;
    }

    private void applyBentoTileBackground(View view, ThemeStyles.Palette palette) {
        int ripple = (PhoneUiKit.foreground(PhoneUiKit.MINT, palette) & 0x00ffffff) | 0x29000000;
        int control = PhoneUiKit.surfaceColor(PhoneUiKit.CONTROL, palette);
        GradientDrawable surface = ui.rounded(control, 14);
        surface.setColor(new ColorStateList(PhoneUiKit.BUTTON_STATES,
                new int[]{control, PhoneUiKit.surfaceColor(PhoneUiKit.PRIMARY_CONTROL, palette), control}));
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), surface, null));
    }

    private void handleTopLevelWearUpdateOrInstallerClick() {
        PhoneWatchSelfUpdateCoordinator.PhoneUiState directWatch = app.watchSelfUpdateUiState();
        if (directWatch.shouldShowDirectWatchUpdateCta()) {
            if (directWatch.needsInstallerAppopsOnce) {
                openOrDownloadInstaller.run();
                return;
            }
            if (!app.hasService()) {
                requestWearCommunication();
            }
            app.triggerOneTapWatchUpgrade();
            if (!directWatch.detailLine.isEmpty()) {
                toast.accept(directWatch.detailLine);
            }
            return;
        }
        openOrDownloadInstaller.run();
    }

    private void onInteractionTileClicked() {
        openInteractionSettingsDialog();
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

    private void styleFirstConnectGuideCard(ThemeStyles.Palette palette) {
        if (firstConnectGuideCard == null) return;
        boolean day = palette == ThemeStyles.DAY;
        int bg;
        int border;
        int accent;
        if (firstConnectGuideBlueOsHighlight) {
            bg = day ? 0xffdcf5ec : 0xff163831;
            border = day ? 0xff369b7b : 0xff4ea98e;
            accent = day ? 0xff115e46 : PhoneUiKit.MINT;
        } else {
            bg = PhoneUiKit.surfaceColor(PhoneUiKit.CONTROL, palette);
            border = day ? 0xff9ec5dc : 0xff2f5268;
            accent = PhoneUiKit.foreground(PhoneUiKit.MINT, palette);
        }
        GradientDrawable box = ui.rounded(bg, 12);
        box.setStroke(ui.dp(1), border);
        firstConnectGuideCard.setBackground(box);
        if (firstConnectGuideTitle != null) {
            firstConnectGuideTitle.setTextColor(accent);
        }
        if (firstConnectGuideSteps != null) {
            firstConnectGuideSteps.setTextColor(PhoneUiKit.foreground(PhoneUiKit.INK, palette));
        }
        if (firstConnectGuideHint != null) {
            firstConnectGuideHint.setTextColor(accent);
        }
    }

    boolean handleInstallerReturnIntent(Intent intent) {
        if (intent == null || !intent.getBooleanExtra(WearInstallerLink.EXTRA_VERIFY_WEARABLE, false)) {
            return false;
        }
        intent.removeExtra(WearInstallerLink.EXTRA_VERIFY_WEARABLE);
        String targetHint = intent.getStringExtra(WearInstallerLink.EXTRA_INSTALLED_WEAR_TARGET);
        String installedVer = intent.getStringExtra(WearInstallerLink.EXTRA_INSTALLED_WEAR_VERSION);
        String deviceLabel = intent.getStringExtra(WearInstallerLink.EXTRA_INSTALLED_WEAR_DEVICE);
        boolean installedLite = intent.getBooleanExtra(WearInstallerLink.EXTRA_INSTALLED_WEAR_LITE, false);
        long installedAtMs = intent.getLongExtra(WearInstallerLink.EXTRA_INSTALLED_WEAR_AT_MS, 0L);
        app.recordPendingWearInstall(
                WearInstallerLink.transportForTargetHint(targetHint),
                installedVer,
                installedLite,
                deviceLabel,
                installedAtMs);
        if (app.wearSelectionPolicy() == WearAutoModeResolver.SelectionPolicy.AUTO_DETECT) {
            app.refreshWearAutoDetection();
        } else {
            WearDeviceMode currentMode = app.wearDeviceMode();
            WearDeviceMode reconciled = WearInstallerLink.reconcileModeAfterInstall(currentMode, targetHint);
            if (reconciled != currentMode) {
                app.setWearDeviceMode(reconciled);
            }
        }
        long now = System.currentTimeMillis();
        handshakeSession = new WearInstallerLink.HandshakeSession(targetHint, installedVer, deviceLabel,
                installedAtMs > 0 && installedAtMs <= now ? installedAtMs : now, installedLite);
        handshakeConfirmed = false;
        if (!app.hasService()) {
            requestWearCommunication();
        }
        refreshStatus();
        return true;
    }

    void onHostResumed() {
        if (activeConnectionPanel != null) activeConnectionPanel.onHostResumed();
    }

    void refreshStatus() {
        if (armZeppPairOnServiceStart && app.hasService()) {
            armZeppPairOnServiceStart = false;
            app.link.armZeppQuickPairWindow();
        }
        WearDeviceMode mode = app.wearDeviceMode();
        boolean serviceRunning = app.hasService();
        WearVersionTracker.Snapshot wearSnap = app.wearVersionSnapshot();
        String installedWear = wearSnap.version();
        String latestWear = latestWearVersionSupplier.get();
        List<String> devices = app.link.connectedDevices();
        boolean hasConnectedDevice = !devices.isEmpty();

        if (serviceSwitch != null) {
            syncingServiceSwitch = true;
            serviceSwitch.setChecked(serviceRunning);
            syncingServiceSwitch = false;
        }

        String rawLink = app.link.status();
        String compactStatus = WearDiagnostics.compactLinkStatus(rawLink, serviceRunning);
        String headerStatus = WearableCardModel.headerStatusText(rawLink, serviceRunning, installedWear);
        linkStatus.setText(headerStatus);
        int nextColor = WearableCardModel.isConnectedLinkStatus(rawLink, serviceRunning)
                ? PhoneUiKit.MINT
                : (WearDiagnostics.isWarningStatus(compactStatus) ? 0xffffbd69 : PhoneUiKit.MUTED);
        if (nextColor != linkStatusBaseColor) {
            linkStatusBaseColor = nextColor;
            ThemeStyles.Palette activePalette = currentPhonePalette();
            linkStatus.setTextColor(PhoneUiKit.foreground(linkStatusBaseColor, activePalette));
        }

        connectedDevices.setText(String.join("\n", devices));
        connectedDevices.setVisibility(hasConnectedDevice ? View.VISIBLE : View.GONE);

        if (handshakeBannerView != null) {
            WearInstallerLink.HandshakeBanner banner = WearInstallerLink.evaluateHandshakeBanner(
                    handshakeSession, serviceRunning, app.link.sessions(), android.os.SystemClock.elapsedRealtime());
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

        boolean handshakeBannerShown = handshakeBannerView != null
                && handshakeBannerView.getVisibility() == View.VISIBLE;
        boolean showPrimaryStart = WearableCardModel.shouldShowPrimaryStartCta(
                serviceRunning, handshakeBannerShown);
        connection.setText("启动通信");
        connection.setActivated(true);
        connection.setVisibility(showPrimaryStart ? View.VISIBLE : View.GONE);

        boolean showAuthorize = (mode.runsVela() || mode.runsHuawei())
                && (app.link.canAuthorize() || app.link.isAuthorizing());
        authorize.setVisibility(showAuthorize ? View.VISIBLE : View.GONE);
        authorize.setEnabled(app.link.canAuthorize());
        if (mode.runsHuawei()) {
            authorize.setText(app.link.isAuthorizing()
                    ? "正在拉起华为运动健康授权…"
                    : "授权华为穿戴通信");
        } else {
            authorize.setText(app.link.isAuthorizing()
                    ? "正在等待小米运动健康授权…"
                    : "授权小米设备通信");
        }

        updateBlueOsWatchUi(mode, serviceRunning, hasConnectedDevice);
        updateZeppWatchUi(mode);
        updateHuaweiWatchUi(mode, serviceRunning, hasConnectedDevice);

        if (wearInstallerButton != null) {
            PhoneWatchSelfUpdateCoordinator.PhoneUiState directWatchUpdate = app.watchSelfUpdateUiState();
            if (directWatchUpdate.shouldShowDirectWatchUpdateCta()) {
                wearInstallerButton.setVisibility(View.VISIBLE);
                wearInstallerButton.setText(directWatchUpdate.primaryButtonLabel);
                wearInstallerButton.setActivated(true);
                wearInstallerButton.setEnabled(!directWatchUpdate.isBusy());
            } else {
                wearInstallerButton.setEnabled(true);
                boolean showInstallerCta = WearableCardModel.shouldShowTopLevelInstallerCta(
                        mode, wearSnap, latestWear, hasConnectedDevice);
                wearInstallerButton.setVisibility(showInstallerCta ? View.VISIBLE : View.GONE);
                if (showInstallerCta) {
                    boolean hasInstaller = WearInstallerLink.isInstallerInstalled(activity.getPackageManager());
                    wearInstallerButton.setText(WearInstallerLink.buttonLabel(hasInstaller, wearSnap, latestWear));
                    wearInstallerButton.setActivated(
                            WearInstallerLink.hasWearUpdate(wearSnap.effectiveVersion(), latestWear));
                }
            }
        }

        boolean wearActive = serviceRunning || app.wearServiceEnabled();
        boolean suppressCardBanners = TopHeaderAndCarAudioPolicy.shouldSuppressCardLevelDuplicateBatteryBanners();
        notificationKeepAliveHint.setVisibility(
                (!suppressCardBanners && VendorKeepAlive.isWearNotificationBlocked(activity, wearActive))
                        ? View.VISIBLE : View.GONE);
        boolean batteryExempt = VendorKeepAlive.isIgnoringBatteryOptimizations(activity);
        VendorKeepAlive.RomFamily currentRom = VendorKeepAlive.currentRomFamily();
        String keepAliveLabel = suppressCardBanners ? "" : VendorKeepAlive.wearableKeepAliveHintLabel(
                serviceRunning, batteryExempt,
                currentRom, app.vendorKeepAliveConfirmed(currentRom));
        if (!keepAliveLabel.isEmpty()) {
            batteryKeepAliveHint.setText(keepAliveLabel);
            batteryKeepAliveHint.setVisibility(View.VISIBLE);
        } else {
            batteryKeepAliveHint.setVisibility(View.GONE);
        }
        String officialAppName = app.brand.appName.isEmpty() ? app.brand.name : app.brand.appName;
        boolean showOfficialHint = !suppressCardBanners && VendorKeepAlive.shouldShowOfficialAppBatteryHint(
                wearActive,
                app.isArmed(),
                app.brand.readOnly(),
                VendorKeepAlive.isInstalledPackageBatteryRestricted(activity, app.brand.packageName));
        if (showOfficialHint) {
            officialAppKeepAliveHint.setText(VendorKeepAlive.officialAppBatteryRestrictedHintLabel(officialAppName));
            officialAppKeepAliveHint.setVisibility(View.VISIBLE);
        } else {
            officialAppKeepAliveHint.setVisibility(View.GONE);
        }

        // Bento Row 1: Theme + Dial Studio
        var sync = app.wearableThemeSync();
        if (!sync.text().contentEquals(wearableThemeSyncStatus.getText())) {
            wearableThemeSyncStatus.setText(sync.text());
        }
        if (themePreview != null) {
            themePreview.setVisibility(mode.showsThemePreview() ? View.VISIBLE : View.GONE);
        }
        wearableThemeSyncStatus.setVisibility(
                mode.showsThemePreview() && !sync.text().isEmpty() ? View.VISIBLE : View.GONE);
        retryWearableTheme.setVisibility(
                mode.showsThemePreview() && sync.canRetry() ? View.VISIBLE : View.GONE);

        if (dialStudioTile != null) {
            WearDialConfig.Snapshot dialSnap = app.wearDialSnapshot();
            boolean customized = !dialSnap.isDefault();
            String dialSummary = WearableCardModel.dialTileSummary(dialSnap);
            dialStudioSummary.setText(dialSummary);
            dialStudioTile.setActivated(customized);
            dialStudioTitle.setActivated(customized);
            dialStudioSummary.setActivated(customized);
            dialStudioTile.setContentDescription("表盘定制，" + dialSummary);
        }

        // Bento Row 2: Interaction & Display + Device & Connection
        if (interactionTile != null) {
            String interTitle = WearableCardModel.interactionTileTitle(mode);
            String interSummary = WearableCardModel.interactionTileSummary(
                    mode,
                    app.wearableLongPress(),
                    app.bandDisplay().twoPage(),
                    app.wearableAutoExitSeconds(),
                    app.wearableHaptics());
            interactionTileTitle.setText(interTitle);
            interactionTileSummary.setText(interSummary);
            interactionTile.setContentDescription(interTitle + "，" + interSummary);
        }

        WearAutoModeResolver.Resolution autoRes = app.wearAutoResolution();
        if (manualSwitchSuggestionCard != null) {
            WearAutoModeResolver.SwitchSuggestion suggestion = autoRes == null ? null : autoRes.switchSuggestion();
            if (suggestion == null) {
                manualSwitchSuggestionCard.setVisibility(View.GONE);
            } else {
                manualSwitchSuggestionText.setText(WearableCardModel.formatManualSwitchSuggestionText(suggestion));
                manualSwitchAcceptBtn.setText("切换至" + suggestion.suggestedMode().shortLabel);
                styleSegmentPill(manualSwitchAcceptBtn, true);
                styleSegmentPill(manualSwitchAutoBtn, false);
                styleSegmentPill(manualSwitchDismissBtn, false);
                manualSwitchAcceptBtn.setOnClickListener(v -> {
                    if (suggestion.suggestedMode() == WearDeviceMode.BLUEOS
                            && !suggestion.peerAddress().isEmpty()
                            && !app.link.hasBlueOsTarget()) {
                        app.link.bindBlueOsWatch(suggestion.peerAddress(), suggestion.peerName());
                    }
                    app.setWearDeviceMode(suggestion.suggestedMode());
                });
                manualSwitchAutoBtn.setOnClickListener(v -> app.setWearAutoDetectPolicy());
                manualSwitchDismissBtn.setOnClickListener(v -> app.dismissWearSwitchSuggestion(suggestion.dismissKey()));
                manualSwitchSuggestionCard.setVisibility(View.VISIBLE);
            }
        }

        boolean showUnsupportedNotice = !hasConnectedDevice
                && autoRes != null
                && autoRes.isAutoDetect()
                && autoRes.unsupportedOnlyPeer() != null
                && !AppUpdater.isVersion(wearSnap.effectiveVersion());
        if (unsupportedDeviceNoticeView != null) {
            if (showUnsupportedNotice) {
                unsupportedDeviceNoticeView.setText(
                        WearableCardModel.formatUnsupportedPeerNotice(autoRes.unsupportedOnlyPeer()));
                unsupportedDeviceNoticeView.setVisibility(View.VISIBLE);
            } else {
                unsupportedDeviceNoticeView.setVisibility(View.GONE);
            }
        }

        boolean blueOsBoundForCard = app.link.hasBlueOsTarget();
        boolean zeppBoundForCard = app.link.hasZeppTarget();
        String detectedBlueOsName = (mode == WearDeviceMode.AUTO && !blueOsBoundForCard && !hasConnectedDevice)
                ? detectedPairedBlueOsSummary() : "";
        boolean detectedUnboundBlueOs = !detectedBlueOsName.isEmpty();
        boolean handshakeVisible = handshakeBannerView != null
                && handshakeBannerView.getVisibility() == View.VISIBLE;
        WearableCardModel.FirstConnectGuide guide = showUnsupportedNotice
                ? null
                : WearableCardModel.resolveFirstConnectGuide(
                        mode,
                        hasConnectedDevice,
                        handshakeVisible,
                        wearSnap.effectiveVersion(),
                        blueOsBoundForCard,
                        zeppBoundForCard,
                        detectedBlueOsName);
        if (firstConnectGuideCard != null) {
            if (guide == null) {
                firstConnectGuideCard.setVisibility(View.GONE);
            } else {
                firstConnectGuideBlueOsHighlight = guide.highlightBlueOsBanner();
                firstConnectGuideTitle.setText(guide.title());
                firstConnectGuideSteps.setText(String.join("\n", guide.steps()));
                firstConnectGuideHint.setText(guide.actionHint());
                styleFirstConnectGuideCard(currentPhonePalette());
                firstConnectGuideCard.setContentDescription(
                        guide.title() + "，" + String.join("，", guide.steps()) + "，" + guide.actionHint());
                firstConnectGuideCard.setVisibility(View.VISIBLE);
            }
        }

        if (deviceTile != null) {
            boolean zeppPending = app.link.hasPendingZeppPair();
            HuaweiWearEnvironment.Snapshot hwEnv = mode.showsHuaweiControls()
                    ? HuaweiWearEnvironment.inspect(activity, garagePrefs())
                    : null;
            boolean hwHealthOk = hwEnv == null || hwEnv.healthInstalled();
            boolean hwCertOk = hwEnv == null || hwEnv.watchCertConfigured();
            String devSummary = WearableCardModel.autoAwareDeviceTileSummary(
                    autoRes,
                    mode,
                    wearSnap,
                    latestWear,
                    blueOsBoundForCard,
                    blueOsBoundForCard ? app.link.blueOsTargetSummary() : "",
                    zeppBoundForCard,
                    zeppBoundForCard ? app.link.zeppTargetSummary() : "",
                    detectedUnboundBlueOs,
                    hwHealthOk,
                    hwCertOk,
                    mode.showsHuaweiControls() ? app.link.huaweiTargetSummary() : "");
            boolean highlighted = guide != null || WearableCardModel.isDeviceTileHighlighted(
                    mode, wearSnap, latestWear, blueOsBoundForCard, zeppBoundForCard, zeppPending,
                    detectedUnboundBlueOs, hwHealthOk, hwCertOk);
            deviceTileSummary.setText(devSummary);
            deviceTile.setActivated(highlighted);
            if (highlighted != deviceTileHighlighted) {
                deviceTileHighlighted = highlighted;
                deviceTileSummary.setTextColor(PhoneUiKit.foreground(
                        highlighted ? PhoneUiKit.MINT : PhoneUiKit.MUTED, currentPhonePalette()));
            }
            deviceTile.setContentDescription("设备与连接，" + devSummary);
        }

        if (activeDialogRefresh != null) {
            activeDialogRefresh.run();
        }
    }

    private ThemeStyles.Palette currentPhonePalette() {
        if (activePhonePalette != null) return activePhonePalette;
        ThemeConfig config = app.phoneTheme();
        boolean glass = MiuixUiPrimitives.isPhoneGlassEnabled(
                activity.getSharedPreferences("home_display", Context.MODE_PRIVATE));
        ThemeConfig.Variant system = ThemeStyles.systemVariant(activity);
        ThemeConfig.Variant active = config.activeVariant(ZonedDateTime.now(), system);
        if (config.isClassic() && config.online() == null && !glass) {
            return active == ThemeConfig.Variant.DAY ? ThemeStyles.DAY : null;
        }
        return ThemeStyles.forVariant(active);
    }

    private void openInteractionSettingsDialog() {
        Context dialogCtx = dialogs.context();
        ScrollView scroll = new ScrollView(dialogCtx);
        LinearLayout root = ui.column();
        root.setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(8));
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));

        WearDeviceMode mode = app.wearDeviceMode();

        // 1. Trigger Mode Card (Segmented 2-pill toggle)
        LinearLayout triggerCard = buildDialogSectionCard();
        triggerCard.addView(ui.text("车控触发方式", 14, PhoneUiKit.INK, true));
        TextView triggerHint = ui.text("", 12, PhoneUiKit.MUTED, false);
        ui.add(triggerCard, triggerHint, 3);
        LinearLayout triggerSegment = ui.row();
        Button dialogModeBtn = buildSegmentPill("弹框确认");
        Button longPressModeBtn = buildSegmentPill("长按触发");
        triggerSegment.addView(dialogModeBtn, new LinearLayout.LayoutParams(0, ui.dp(38), 1f));
        LinearLayout.LayoutParams lpRightSeg = new LinearLayout.LayoutParams(0, ui.dp(38), 1f);
        lpRightSeg.setMarginStart(ui.dp(8));
        triggerSegment.addView(longPressModeBtn, lpRightSeg);
        ui.add(triggerCard, triggerSegment, 8);
        ui.add(root, triggerCard, 0);

        Runnable syncTriggerUi = () -> {
            boolean longPress = app.wearableLongPress();
            styleSegmentPill(dialogModeBtn, !longPress);
            styleSegmentPill(longPressModeBtn, longPress);
            triggerHint.setText(ControlPolicy.wearTriggerModeHint(longPress));
        };
        dialogModeBtn.setOnClickListener(v -> {
            app.setWearableTriggerMode(GarageApp.TRIGGER_DIALOG);
            syncTriggerUi.run();
        });
        longPressModeBtn.setOnClickListener(v -> {
            app.setWearableTriggerMode(GarageApp.TRIGGER_LONG_PRESS);
            syncTriggerUi.run();
        });
        syncTriggerUi.run();

        // 2. Band / Watch Page Layout & Haptics
        final Runnable[] syncVelaUi = {() -> {}};
        if (mode.showsVelaBandControls()) {
            LinearLayout layoutCard = buildDialogSectionCard();
            String layoutTitle = mode.usesWatchLayoutTerminology() ? "穿戴页面布局" : "手环页面布局";
            layoutCard.addView(ui.text(layoutTitle, 14, PhoneUiKit.INK, true));
            TextView layoutHint = ui.text("", 12, PhoneUiKit.MUTED, false);
            ui.add(layoutCard, layoutHint, 3);
            LinearLayout layoutSegment = ui.row();
            Button singlePageBtn = buildSegmentPill("单屏滚动");
            Button dualPageBtn = buildSegmentPill("双屏分页");
            layoutSegment.addView(singlePageBtn, new LinearLayout.LayoutParams(0, ui.dp(38), 1f));
            LinearLayout.LayoutParams dualSegLp = new LinearLayout.LayoutParams(0, ui.dp(38), 1f);
            dualSegLp.setMarginStart(ui.dp(8));
            layoutSegment.addView(dualPageBtn, dualSegLp);
            ui.add(layoutCard, layoutSegment, 8);
            ui.add(root, layoutCard, 8);

            LinearLayout hapticsCard = buildDialogSectionCard();
            LinearLayout hapticsRow = ui.row();
            LinearLayout hapticsCopy = ui.column();
            hapticsCopy.addView(ui.text("车控震动反馈", 14, PhoneUiKit.INK, true));
            TextView hapticsDesc = ui.text(hapticsSubtitleLabel(mode), 12, PhoneUiKit.MUTED, false);
            ui.add(hapticsCopy, hapticsDesc, 3);
            hapticsRow.addView(hapticsCopy, new LinearLayout.LayoutParams(0, -2, 1f));
            Switch hapticsSwitch = ui.styledSwitch("手环车控震动");
            hapticsSwitch.setChecked(app.wearableHaptics());
            hapticsRow.addView(hapticsSwitch);
            hapticsCard.addView(hapticsRow);
            hapticsCard.setOnClickListener(v -> hapticsSwitch.toggle());
            ui.add(root, hapticsCard, 8);

            final boolean[] syncingHaptics = {false};
            hapticsSwitch.setOnCheckedChangeListener((btn, checked) -> {
                if (syncingHaptics[0]) return;
                if (checked != app.wearableHaptics()) {
                    app.setWearableHaptics(checked);
                }
            });

            Runnable updateLayoutAndHaptics = () -> {
                boolean twoPage = app.bandDisplay().twoPage();
                styleSegmentPill(singlePageBtn, !twoPage);
                styleSegmentPill(dualPageBtn, twoPage);
                layoutHint.setText(twoPage
                        ? "车况与车控独立分页展示，信息更清爽"
                        : "车况与车控同屏上下滚动浏览");
                syncingHaptics[0] = true;
                hapticsSwitch.setChecked(app.wearableHaptics());
                syncingHaptics[0] = false;
            };
            singlePageBtn.setOnClickListener(v -> {
                app.selectBandDisplay(false);
                updateLayoutAndHaptics.run();
            });
            dualPageBtn.setOnClickListener(v -> {
                app.selectBandDisplay(true);
                updateLayoutAndHaptics.run();
            });
            updateLayoutAndHaptics.run();
            syncVelaUi[0] = updateLayoutAndHaptics;
        }

        // 3. Auto-Exit on Screen Off (Vela / Auto)
        final Runnable[] flushPendingAutoExit = {() -> {}};
        if (mode.showsAutoExitControl()) {
            int current = app.wearableAutoExitSeconds();
            final int[] selectedSeconds = {current > 0 ? current : GarageApp.DEFAULT_AUTO_EXIT_SECONDS};
            final boolean[] enabledState = {current > 0};

            LinearLayout autoExitCard = buildDialogSectionCard();
            LinearLayout topRow = ui.row();
            topRow.addView(ui.text("息屏自动退出", 14, PhoneUiKit.INK, true),
                    new LinearLayout.LayoutParams(0, -2, 1f));
            TextView valueBadge = ui.text("", 13, PhoneUiKit.MINT, true);
            valueBadge.setPaddingRelative(0, 0, ui.dp(8), 0);
            topRow.addView(valueBadge);
            Switch enabledSwitch = ui.styledSwitch("启用息屏自动退出");
            enabledSwitch.setChecked(enabledState[0]);
            topRow.addView(enabledSwitch);
            autoExitCard.addView(topRow);

            TextView summary = ui.text("", 12, PhoneUiKit.MUTED, false);
            ui.add(autoExitCard, summary, 4);

            LinearLayout presetsRow = ui.row();
            Button[] presetBtns = new Button[AUTO_EXIT_PRESETS.length];
            for (int i = 0; i < AUTO_EXIT_PRESETS.length; i++) {
                int sec = AUTO_EXIT_PRESETS[i];
                Button pill = buildSegmentPill(sec + "秒");
                LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(0, ui.dp(34), 1f);
                if (i > 0) pillLp.setMarginStart(ui.dp(6));
                presetsRow.addView(pill, pillLp);
                presetBtns[i] = pill;
            }
            ui.add(autoExitCard, presetsRow, 8);

            SeekBar seekBar = new SeekBar(activity);
            seekBar.setContentDescription("息屏自动退出时长");
            seekBar.setMax(GarageApp.MAX_AUTO_EXIT_SECONDS - GarageApp.MIN_AUTO_EXIT_SECONDS);
            seekBar.setProgress(selectedSeconds[0] - GarageApp.MIN_AUTO_EXIT_SECONDS);
            seekBar.setEnabled(enabledState[0]);
            ui.add(autoExitCard, seekBar, 8);

            LinearLayout bounds = ui.row();
            bounds.addView(ui.text(GarageApp.MIN_AUTO_EXIT_SECONDS + " 秒", 11, PhoneUiKit.MUTED, false),
                    new LinearLayout.LayoutParams(0, -2, 1f));
            TextView maxLabel = ui.text(GarageApp.MAX_AUTO_EXIT_SECONDS + " 秒", 11, PhoneUiKit.MUTED, false);
            maxLabel.setGravity(Gravity.END);
            bounds.addView(maxLabel, new LinearLayout.LayoutParams(0, -2, 1f));
            ui.add(autoExitCard, bounds, 2);
            ui.add(root, autoExitCard, 8);

            Runnable refreshAutoExitPreview = () -> {
                ThemeStyles.Palette palette = currentPhonePalette();
                if (enabledState[0]) {
                    valueBadge.setText(selectedSeconds[0] + " 秒");
                    valueBadge.setTextColor(PhoneUiKit.foreground(PhoneUiKit.MINT, palette));
                    summary.setText("Vela 息屏后 " + selectedSeconds[0] + " 秒自动返回表盘。完整版可在表端单独关闭。");
                } else {
                    valueBadge.setText("已关闭");
                    valueBadge.setTextColor(PhoneUiKit.foreground(PhoneUiKit.MUTED, palette));
                    summary.setText("Lite 已关闭自动退出。完整版可在表端单独关闭。");
                }
                for (int i = 0; i < AUTO_EXIT_PRESETS.length; i++) {
                    styleSegmentPill(presetBtns[i], enabledState[0] && selectedSeconds[0] == AUTO_EXIT_PRESETS[i]);
                }
            };
            Runnable commitAutoExit = () -> {
                int target = enabledState[0] ? selectedSeconds[0] : 0;
                if (target != app.wearableAutoExitSeconds()) {
                    app.setWearableAutoExitSeconds(target);
                }
            };
            flushPendingAutoExit[0] = commitAutoExit;
            refreshAutoExitPreview.run();

            final boolean[] syncingAutoSwitch = {false};
            enabledSwitch.setOnCheckedChangeListener((btn, checked) -> {
                if (syncingAutoSwitch[0]) return;
                enabledState[0] = checked;
                seekBar.setEnabled(checked);
                refreshAutoExitPreview.run();
                commitAutoExit.run();
            });
            for (int i = 0; i < AUTO_EXIT_PRESETS.length; i++) {
                int sec = AUTO_EXIT_PRESETS[i];
                presetBtns[i].setOnClickListener(v -> {
                    selectedSeconds[0] = sec;
                    if (!enabledState[0]) {
                        enabledState[0] = true;
                        syncingAutoSwitch[0] = true;
                        enabledSwitch.setChecked(true);
                        syncingAutoSwitch[0] = false;
                        seekBar.setEnabled(true);
                    }
                    seekBar.setProgress(sec - GarageApp.MIN_AUTO_EXIT_SECONDS);
                    refreshAutoExitPreview.run();
                    commitAutoExit.run();
                });
            }
            seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    selectedSeconds[0] = GarageApp.MIN_AUTO_EXIT_SECONDS + progress;
                    refreshAutoExitPreview.run();
                }
                @Override public void onStartTrackingTouch(SeekBar bar) {}
                @Override public void onStopTrackingTouch(SeekBar bar) {
                    commitAutoExit.run();
                }
            });
        }

        // Wear Settings Entry Toggle (All Wearable Platforms)
        LinearLayout wearSettingsBtnCard = buildDialogSectionCard();
        LinearLayout wearSettingsBtnRow = ui.row();
        LinearLayout wearSettingsBtnCopy = ui.column();
        wearSettingsBtnCopy.addView(ui.text("穿戴端显示设置按钮", 14, PhoneUiKit.INK, true));
        TextView wearSettingsBtnDesc = ui.text(
                "在手表/手环首页保留「设置」齿轮或胶囊入口；关闭后界面更简洁，仍可在手机端随时开启",
                12, PhoneUiKit.MUTED, false);
        ui.add(wearSettingsBtnCopy, wearSettingsBtnDesc, 3);
        wearSettingsBtnRow.addView(wearSettingsBtnCopy, new LinearLayout.LayoutParams(0, -2, 1f));
        Switch wearSettingsBtnSwitch = ui.styledSwitch("穿戴端显示设置按钮");
        wearSettingsBtnSwitch.setChecked(app.wearDialSnapshot().brandProfile().showSettings());
        wearSettingsBtnRow.addView(wearSettingsBtnSwitch);
        wearSettingsBtnCard.addView(wearSettingsBtnRow);
        wearSettingsBtnCard.setOnClickListener(v -> wearSettingsBtnSwitch.toggle());
        ui.add(root, wearSettingsBtnCard, 8);

        final boolean[] syncingWearSettingsBtn = {false};
        wearSettingsBtnSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (syncingWearSettingsBtn[0]) return;
            WearDialConfig.Snapshot snap = app.wearDialSnapshot();
            if (checked != snap.brandProfile().showSettings()) {
                app.saveWearDialConfig(snap.textScale(), snap.brandProfile().withShowSettings(checked));
            }
        });
        Runnable syncWearSettingsBtnUi = () -> {
            syncingWearSettingsBtn[0] = true;
            wearSettingsBtnSwitch.setChecked(app.wearDialSnapshot().brandProfile().showSettings());
            syncingWearSettingsBtn[0] = false;
        };

        Runnable dialogSync = () -> {
            syncTriggerUi.run();
            syncVelaUi[0].run();
            syncWearSettingsBtnUi.run();
        };
        activeDialogRefresh = dialogSync;

        AlertDialog dialog = dialogs.builder()
                .setTitle("操控与显示")
                .setView(scroll)
                .setPositiveButton("完成", null)
                .show();
        dialog.setOnDismissListener(d -> {
            if (activeDialogRefresh == dialogSync) activeDialogRefresh = null;
            flushPendingAutoExit[0].run();
            refreshStatus();
        });
    }

    private void openDeviceManagementDialog() {
        Context dialogCtx = dialogs.context();
        ScrollView scroll = new ScrollView(dialogCtx);
        LinearLayout root = ui.column();
        root.setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(8));
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));

        final AlertDialog[] holder = new AlertDialog[1];

        TextView pathHint = ui.text(WearableCardModel.DEVICE_AND_CONNECTION_BREADCRUMB, 12, PhoneUiKit.MINT, true);
        pathHint.setPadding(ui.dp(4), 0, ui.dp(4), 0);
        ui.add(root, pathHint, 0);

        // 1. Live Connection & Service Card
        LinearLayout connCard = buildDialogSectionCard();
        WearConnectionPanel connectionPanel = new WearConnectionPanel(activity, app, ui, connCard,
                toast, this::toggleService);
        ui.add(root, connCard, 8);

        // 2. Wearable Device Mode Card (Auto-Detect Transparent Status + Multi-Device Disambiguation)
        LinearLayout modeCard = buildDialogSectionCard();
        modeCard.addView(ui.text("穿戴设备类型", 14, PhoneUiKit.INK, true));
        TextView modeSummaryText = ui.text("", 12, PhoneUiKit.MUTED, false);
        modeSummaryText.setLineSpacing(ui.dp(2), 1f);
        ui.add(modeCard, modeSummaryText, 4);
        LinearLayout multiDeviceClaimBox = ui.column();
        multiDeviceClaimBox.setVisibility(View.GONE);
        ui.add(modeCard, multiDeviceClaimBox, 6);
        Button changeModeBtn = ui.button("", this::chooseDeviceMode);
        ui.add(modeCard, changeModeBtn, 8);
        ui.add(root, modeCard, 8);

        // 3. Installer & One-Tap Watch Upgrade Card (Vela / Android Watch / Auto)
        LinearLayout installerCard = buildDialogSectionCard();
        installerCard.addView(ui.text("腕上车控表端安装与升级", 14, PhoneUiKit.INK, true));
        TextView installerDesc = ui.text("", 12, PhoneUiKit.MUTED, false);
        ui.add(installerCard, installerDesc, 4);
        Button directWatchUpgradeBtn = ui.button("", () -> {
            PhoneWatchSelfUpdateCoordinator.PhoneUiState state = app.watchSelfUpdateUiState();
            if (state.needsInstallerAppopsOnce) {
                if (holder[0] != null) holder[0].dismiss();
                openOrDownloadInstaller.run();
                return;
            }
            if (!app.hasService()) requestWearCommunication();
            app.triggerOneTapWatchUpgrade();
        });
        directWatchUpgradeBtn.setVisibility(View.GONE);
        ui.add(installerCard, directWatchUpgradeBtn, 8);
        Button openInstallerBtn = ui.button("", () -> {
            if (holder[0] != null) holder[0].dismiss();
            openOrDownloadInstaller.run();
        });
        ui.add(installerCard, openInstallerBtn, 8);
        ui.add(root, installerCard, 8);

        // 4. Channel-Specific Pairing Card (BlueOS / Zepp OS)
        LinearLayout channelCard = buildDialogSectionCard();
        TextView channelTitle = ui.text("", 14, PhoneUiKit.INK, true);
        channelCard.addView(channelTitle);
        TextView channelDesc = ui.text("", 12, PhoneUiKit.MUTED, false);
        ui.add(channelCard, channelDesc, 4);
        Button channelPrimaryBtn = ui.button("", () -> {
            WearDeviceMode current = app.wearDeviceMode();
            if (current.showsBlueOsControls()) {
                openBlueOsWatchMenu();
            } else if (current.showsZeppControls()) {
                openZeppWatchMenu();
            } else if (current.showsHuaweiControls()) {
                openHuaweiWatchMenu();
            }
        });
        ui.add(channelCard, channelPrimaryBtn, 8);
        ui.add(root, channelCard, 8);

        // 5. Keep-Alive Health Card
        LinearLayout keepAliveCard = buildDialogSectionCard();
        keepAliveCard.addView(ui.text("后台连接保活", 14, PhoneUiKit.INK, true));
        TextView keepAliveDesc = ui.text("", 12, PhoneUiKit.MUTED, false);
        ui.add(keepAliveCard, keepAliveDesc, 4);
        Button batteryGuideBtn = ui.button("查看后台保活与省电设置", () -> {
            if (holder[0] != null) holder[0].dismiss();
            showBatteryGuide.run();
        });
        ui.add(keepAliveCard, batteryGuideBtn, 8);
        Button notifBtn = ui.button(VendorKeepAlive.FOREGROUND_NOTIFICATION_HINT_LABEL,
                () -> VendorKeepAlive.openAppNotificationSettings(activity, toast));
        ui.add(keepAliveCard, notifBtn, 8);
        Button officialAppBtn = ui.button("", () -> {
            if (holder[0] != null) holder[0].dismiss();
            showOfficialAppKeepAliveGuide();
        });
        officialAppBtn.setVisibility(View.GONE);
        ui.add(keepAliveCard, officialAppBtn, 8);
        ui.add(root, keepAliveCard, 8);

        Runnable syncModal = () -> {
            WearDeviceMode mode = app.wearDeviceMode();
            boolean running = app.hasService();
            WearVersionTracker.Snapshot wearSnap = app.wearVersionSnapshot();
            String installedWear = wearSnap.version();
            String effectiveWear = wearSnap.effectiveVersion();
            String latestWear = latestWearVersionSupplier.get();
            connectionPanel.sync();

            WearAutoModeResolver.Resolution modalRes = app.wearAutoResolution();
            modeSummaryText.setText(WearableCardModel.modeCardSummary(modalRes, mode));
            changeModeBtn.setText(WearableCardModel.modeButtonLabel(modalRes, mode));
            multiDeviceClaimBox.removeAllViews();
            if (modalRes != null && modalRes.isAutoDetect() && modalRes.hasMultiEcosystemAmbiguity()) {
                multiDeviceClaimBox.addView(ui.text("检测到多台穿戴设备，点选当前主力设备（免后台来回抢连）：", 12, PhoneUiKit.MINT, true));
                for (WearDeviceMode candMode : modalRes.ambiguousModes()) {
                    String devName = modalRes.ambiguousModeDeviceNames().get(candMode);
                    String btnLabel = (devName == null || devName.isEmpty())
                            ? ("使用 " + candMode.shortLabel)
                            : ("使用 " + devName + "（" + candMode.shortLabel + "）");
                    Button claimBtn = buildSegmentPill(btnLabel);
                    styleSegmentPill(claimBtn, candMode == mode);
                    claimBtn.setOnClickListener(v -> app.claimWearAutoAmbiguousMode(candMode));
                    ui.add(multiDeviceClaimBox, claimBtn, 5);
                }
                multiDeviceClaimBox.setVisibility(View.VISIBLE);
            } else {
                multiDeviceClaimBox.setVisibility(View.GONE);
            }

            boolean showInstaller = WearInstallerLink.supportsInstallerHelper(mode);
            installerCard.setVisibility(showInstaller ? View.VISIBLE : View.GONE);
            if (showInstaller) {
                boolean hasInstaller = WearInstallerLink.isInstallerInstalled(activity.getPackageManager());
                PhoneWatchSelfUpdateCoordinator.PhoneUiState directWatch = app.watchSelfUpdateUiState();
                if (directWatch.shouldShowDirectWatchUpdateCta()) {
                    directWatchUpgradeBtn.setVisibility(View.VISIBLE);
                    directWatchUpgradeBtn.setText(directWatch.primaryButtonLabel);
                    directWatchUpgradeBtn.setActivated(true);
                    directWatchUpgradeBtn.setEnabled(!directWatch.isBusy());
                    installerDesc.setText(directWatch.detailLine.isEmpty()
                            ? ("已记录表端版本：v" + effectiveWear + " · 支持蓝牙直传免无线调试升级")
                            : directWatch.detailLine);
                    openInstallerBtn.setText(hasInstaller ? "打开车控安装助手（备用升级 / 重装）" : "下载车控安装助手（备用）");
                    openInstallerBtn.setActivated(false);
                } else {
                    directWatchUpgradeBtn.setVisibility(View.GONE);
                    boolean hasUpdate = WearInstallerLink.hasWearUpdate(effectiveWear, latestWear);
                    if (wearSnap.hasPendingInstall() && effectiveWear.equals(wearSnap.pendingInstalledVersion())) {
                        installerDesc.setText("安装助手已刷入表端 v" + effectiveWear
                                + "（在穿戴设备上打开一次「腕上车控」即可完成连接同步）");
                    } else if (AppUpdater.isVersion(installedWear)) {
                        installerDesc.setText("已记录表端版本：v" + installedWear.trim()
                                + (hasUpdate ? "（检测到新版本 v" + latestWear.trim() + "）" : "，可随时重装或切换穿戴端"));
                    } else {
                        installerDesc.setText("首次使用或更换手表 / 手环时，可通过车控安装助手一键刷入表端安装包");
                    }
                    openInstallerBtn.setText(WearInstallerLink.buttonLabel(hasInstaller, wearSnap, latestWear));
                    openInstallerBtn.setActivated(hasUpdate);
                }
            }

            if (mode.showsBlueOsControls()) {
                channelCard.setVisibility(View.VISIBLE);
                channelTitle.setText("蓝河手表直连（vivo / iQOO）");
                boolean bound = app.link.hasBlueOsTarget();
                String status = app.link.blueOsStatus();
                channelDesc.setText(WearableCardModel.blueOsChannelDescription(
                        bound, app.link.blueOsTargetSummary(), status));
                channelPrimaryBtn.setText(WearableCardModel.blueOsPrimaryButtonLabel(bound));
                channelPrimaryBtn.setActivated(!bound);
            } else if (mode.showsZeppControls()) {
                channelCard.setVisibility(View.VISIBLE);
                channelTitle.setText("华米手表（Amazfit / Zepp）");
                boolean pending = app.link.hasPendingZeppPair();
                boolean paired = app.link.hasZeppTarget();
                String status = app.link.zeppStatus();
                if (pending) {
                    channelDesc.setText("检测到「" + app.link.pendingZeppPairDeviceName() + "」正在请求绑定");
                    channelPrimaryBtn.setText("确认绑定华米手表");
                    channelPrimaryBtn.setActivated(true);
                } else if (paired) {
                    channelDesc.setText("已配对：" + app.link.zeppTargetSummary() + (status.isEmpty() ? "" : "\n" + status));
                    channelPrimaryBtn.setText("管理华米手表（重绑 / 说明 / 解绑）");
                    channelPrimaryBtn.setActivated(false);
                } else {
                    channelDesc.setText(status.startsWith("华米本地通信不可用：")
                            ? status
                            : app.link.isZeppQuickPairArmed()
                            ? "90 秒免确认配对窗口已开启，请在手表打开「口袋车控」"
                            : "保持手机端 Zepp App 运行，开启 90 秒配对后抬腕打开即自动绑定");
                    channelPrimaryBtn.setText("配对华米手表 / 查看安装说明");
                    channelPrimaryBtn.setActivated(true);
                }
            } else if (mode.showsHuaweiControls()) {
                channelCard.setVisibility(View.VISIBLE);
                channelTitle.setText("华为运动手表（GT / FIT · Wear Engine）");
                HuaweiWearEnvironment.Snapshot hwEnv = HuaweiWearEnvironment.inspect(activity, garagePrefs());
                String hwTarget = app.link.huaweiTargetSummary();
                String hwStatus = app.link.huaweiStatus();
                channelDesc.setText((hwTarget.isEmpty() ? "" : ("当前手表：" + hwTarget + "\n"))
                        + hwEnv.summaryLine()
                        + (hwStatus.isEmpty() ? "" : ("\n" + hwStatus)));
                channelPrimaryBtn.setText("环境检测 / 证书指纹 / 安装向导");
                channelPrimaryBtn.setActivated(hwEnv.hasBlockingDependencyMissing() || !hwEnv.watchCertConfigured());
            } else {
                channelCard.setVisibility(View.GONE);
            }

            boolean batteryExempt = VendorKeepAlive.isIgnoringBatteryOptimizations(activity);
            boolean notifBlocked = VendorKeepAlive.isWearNotificationBlocked(
                    activity, running || app.wearServiceEnabled());
            keepAliveDesc.setText(batteryExempt
                    ? "后台省电策略已设为无限制，锁屏抬腕可稳定保持蓝牙通信。"
                    : "当前省电策略可能限制锁屏后台蓝牙，建议将电池策略设为「无限制」。");
            batteryGuideBtn.setActivated(!batteryExempt);
            notifBtn.setVisibility(notifBlocked ? View.VISIBLE : View.GONE);
            String modalOfficialName = app.brand.appName.isEmpty() ? app.brand.name : app.brand.appName;
            boolean modalOfficialRestricted = VendorKeepAlive.shouldShowOfficialAppBatteryHint(
                    running || app.wearServiceEnabled(),
                    app.isArmed(),
                    app.brand.readOnly(),
                    VendorKeepAlive.isInstalledPackageBatteryRestricted(activity, app.brand.packageName));
            if (modalOfficialRestricted) {
                officialAppBtn.setText(VendorKeepAlive.officialAppBatteryRestrictedHintLabel(modalOfficialName));
                officialAppBtn.setActivated(true);
                officialAppBtn.setVisibility(View.VISIBLE);
            } else {
                officialAppBtn.setVisibility(View.GONE);
            }
        };
        syncModal.run();
        activeDialogRefresh = syncModal;
        activeConnectionPanel = connectionPanel;

        AlertDialog dialog = dialogs.builder()
                .setTitle("设备与连接")
                .setView(scroll)
                .setPositiveButton("完成", null)
                .show();
        holder[0] = dialog;
        dialog.setOnDismissListener(d -> {
            connectionPanel.close();
            if (activeConnectionPanel == connectionPanel) activeConnectionPanel = null;
            if (activeDialogRefresh == syncModal) activeDialogRefresh = null;
        });
    }

    private void showOfficialAppKeepAliveGuide() {
        String officialAppName = app.brand.appName.isEmpty() ? app.brand.name : app.brand.appName;
        String pkg = app.brand.packageName;
        VendorKeepAlive.RomFamily rom = VendorKeepAlive.currentRomFamily();
        AlertDialog.Builder builder = dialogs.builder()
                .setTitle("「" + officialAppName + "」锁屏后台权限")
                .setMessage(VendorKeepAlive.officialAppKeepAliveGuideMessage(officialAppName, rom))
                .setNegativeButton("返回", null)
                .setPositiveButton("打开「" + officialAppName + "」应用信息",
                        (dialog, which) -> VendorKeepAlive.openPackageApplicationDetails(
                                activity, pkg, officialAppName, toast));
        if (rom == VendorKeepAlive.RomFamily.XIAOMI_HYPEROS && pkg != null && !pkg.trim().isEmpty()) {
            builder.setNeutralButton("澎湃权限设置",
                    (dialog, which) -> VendorKeepAlive.openXiaomiPermissionsEditorForPackage(
                            activity, pkg, officialAppName, toast));
        } else {
            builder.setNeutralButton("电池优化列表",
                    (dialog, which) -> VendorKeepAlive.openBatteryOptimizationSettings(activity, toast));
        }
        builder.show();
    }

    private LinearLayout buildDialogSectionCard() {
        LinearLayout card = ui.column();
        card.setPadding(ui.dp(13), ui.dp(11), ui.dp(13), ui.dp(11));
        ui.bindSurface(card, PhoneUiKit.CONTROL, 13);
        return card;
    }

    private Button buildSegmentPill(String label) {
        Button pill = new Button(activity);
        pill.setText(label);
        pill.setAllCaps(false);
        pill.setTextSize(13);
        pill.setMinHeight(0);
        pill.setMinimumHeight(0);
        pill.setMinWidth(0);
        pill.setMinimumWidth(0);
        pill.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
        pill.setStateListAnimator(null);
        pill.setElevation(0f);
        return pill;
    }

    private void styleSegmentPill(Button pill, boolean selected) {
        ThemeStyles.Palette palette = currentPhonePalette();
        boolean day = palette == ThemeStyles.DAY;
        int bg = selected
                ? PhoneUiKit.surfaceColor(PhoneUiKit.PRIMARY_CONTROL, palette)
                : (day ? 0xffe4ecf2 : 0xff18232c);
        GradientDrawable shape = ui.rounded(bg, 10);
        if (selected) {
            shape.setStroke(ui.dp(1), PhoneUiKit.foreground(PhoneUiKit.MINT, palette));
        }
        pill.setBackground(shape);
        pill.setTextColor(PhoneUiKit.foreground(selected ? PhoneUiKit.MINT : PhoneUiKit.MUTED, palette));
        pill.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
    }

    private void chooseDeviceMode() {
        WearDeviceMode[] lockModes = WearAutoModeResolver.policyChoiceModes();
        int selected = 0;
        if (app.wearSelectionPolicy() == WearAutoModeResolver.SelectionPolicy.MANUAL_LOCKED) {
            WearDeviceMode current = app.wearDeviceMode();
            for (int i = 1; i < lockModes.length; i++) {
                if (lockModes[i] == current) {
                    selected = i;
                    break;
                }
            }
        }
        dialogs.builder().setTitle("选择穿戴设备类型")
                .setSingleChoiceItems(WearAutoModeResolver.policyChoiceLabels(), selected, (dialog, which) -> {
                    dialog.dismiss();
                    if (which <= 0) {
                        app.setWearAutoDetectPolicy();
                        return;
                    }
                    WearDeviceMode chosen = lockModes[which];
                    app.setWearDeviceMode(chosen);
                    if (chosen == WearDeviceMode.BLUEOS && !app.link.hasBlueOsTarget()) {
                        openBlueOsWatchMenu();
                    } else if (chosen == WearDeviceMode.ZEPP_OS && !app.link.hasZeppTarget()) {
                        openZeppWatchMenu();
                    } else if (chosen == WearDeviceMode.HUAWEI) {
                        HuaweiWearEnvironment.Snapshot hwEnv = HuaweiWearEnvironment.inspect(activity, garagePrefs());
                        if (hwEnv.hasBlockingDependencyMissing() || !hwEnv.watchCertConfigured()) {
                            openHuaweiWatchMenu();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private String detectedPairedBlueOsSummary() {
        List<BlueOsWatchLink.Candidate> likely = BlueOsWatchLink.likelyBondedBlueOsCandidates(activity);
        if (likely.isEmpty()) return "";
        if (likely.size() == 1) {
            String rawName = likely.get(0).name();
            return (rawName == null || rawName.trim().isEmpty()) ? likely.get(0).displayLabel() : rawName.trim();
        }
        return likely.size() + " 台已配对蓝河手表";
    }

    private void updateBlueOsWatchUi(WearDeviceMode mode, boolean serviceRunning, boolean hasConnectedDevice) {
        if (blueOsWatchButton == null || blueOsWatchStatus == null) return;
        boolean bound = app.link.hasBlueOsTarget();
        String detectedSummary = (mode == WearDeviceMode.AUTO && !bound && !hasConnectedDevice)
                ? detectedPairedBlueOsSummary() : "";
        boolean showTopCta = WearableCardModel.shouldShowTopLevelBlueOsCta(
                mode, bound, serviceRunning, hasConnectedDevice, detectedSummary);
        if (!showTopCta) {
            blueOsWatchButton.setVisibility(View.GONE);
            blueOsWatchStatus.setVisibility(View.GONE);
            return;
        }
        blueOsWatchButton.setVisibility(View.VISIBLE);
        blueOsWatchButton.setText(WearableCardModel.topLevelBlueOsButtonText(
                mode, bound, bound ? app.link.blueOsTargetSummary() : "", detectedSummary));
        blueOsWatchButton.setActivated(!bound);
        String statusText = app.link.blueOsStatus();
        blueOsWatchStatus.setText(statusText);
        boolean distinctStatus = bound && !statusText.isEmpty()
                && (linkStatus == null || !statusText.contentEquals(linkStatus.getText()));
        blueOsWatchStatus.setVisibility(distinctStatus ? View.VISIBLE : View.GONE);
    }

    private void updateZeppWatchUi(WearDeviceMode mode) {
        if (zeppWatchButton == null || zeppWatchStatus == null) return;
        boolean pending = app.link.hasPendingZeppPair();
        boolean paired = app.link.hasZeppTarget();
        boolean quickArmed = app.link.isZeppQuickPairArmed();
        boolean showTopCta = WearableCardModel.shouldShowTopLevelZeppCta(mode, pending, quickArmed, paired);
        if (!showTopCta) {
            zeppWatchButton.setVisibility(View.GONE);
            zeppWatchStatus.setVisibility(View.GONE);
            return;
        }
        zeppWatchButton.setVisibility(View.VISIBLE);
        if (pending) {
            zeppWatchButton.setText("确认绑定华米手表 · " + app.link.pendingZeppPairDeviceName());
            zeppWatchButton.setActivated(true);
        } else if (quickArmed) {
            zeppWatchButton.setText("华米手表 · 配对窗口已开启（90 秒）");
            zeppWatchButton.setActivated(true);
        } else {
            zeppWatchButton.setText("配对华米手表（Amazfit / Zepp）");
            zeppWatchButton.setActivated(true);
        }
        String statusText = app.link.zeppStatus();
        zeppWatchStatus.setText(statusText);
        boolean distinctStatus = (paired || pending || statusText.startsWith("华米本地通信不可用：")) && !statusText.isEmpty()
                && (linkStatus == null || !statusText.contentEquals(linkStatus.getText()));
        zeppWatchStatus.setVisibility(distinctStatus ? View.VISIBLE : View.GONE);
    }

    private SharedPreferences garagePrefs() {
        return activity.getSharedPreferences("garage_prefs", Context.MODE_PRIVATE);
    }

    private void updateHuaweiWatchUi(WearDeviceMode mode, boolean serviceRunning, boolean hasConnectedDevice) {
        if (huaweiWatchButton == null || huaweiWatchStatus == null) return;
        if (!mode.showsHuaweiControls()) {
            huaweiWatchButton.setVisibility(View.GONE);
            huaweiWatchStatus.setVisibility(View.GONE);
            return;
        }
        HuaweiWearEnvironment.Snapshot env = HuaweiWearEnvironment.inspect(activity, garagePrefs());
        boolean showTopCta = WearableCardModel.shouldShowTopLevelHuaweiCta(
                mode, env.healthInstalled(), env.watchCertConfigured(), serviceRunning, hasConnectedDevice);
        if (!showTopCta) {
            huaweiWatchButton.setVisibility(View.GONE);
            huaweiWatchStatus.setVisibility(View.GONE);
            return;
        }
        huaweiWatchButton.setVisibility(View.VISIBLE);
        if (!env.healthInstalled()) {
            huaweiWatchButton.setText("华为手表 · 请先安装华为运动健康");
            huaweiWatchButton.setActivated(true);
        } else if (!env.huaweiRom() && !env.hmsCoreInstalled()) {
            huaweiWatchButton.setText("华为手表 · 请补充安装 HMS Core");
            huaweiWatchButton.setActivated(true);
        } else if (!env.watchCertConfigured()) {
            huaweiWatchButton.setText("华为手表 · 配置表端证书指纹 / 安装向导");
            huaweiWatchButton.setActivated(true);
        } else {
            String target = app.link.huaweiTargetSummary();
            huaweiWatchButton.setText(target.isEmpty()
                    ? "华为运动手表 · 环境检测与连接管理"
                    : ("华为手表 · " + target));
            huaweiWatchButton.setActivated(false);
        }
        String statusText = app.link.huaweiStatus();
        huaweiWatchStatus.setText(statusText);
        boolean distinctStatus = !statusText.isEmpty()
                && (linkStatus == null || !statusText.contentEquals(linkStatus.getText()));
        huaweiWatchStatus.setVisibility(distinctStatus ? View.VISIBLE : View.GONE);
    }

    private void openHuaweiWatchMenu() {
        HuaweiWearEnvironment.Snapshot env = HuaweiWearEnvironment.inspect(activity, garagePrefs());
        boolean authorized = app.link.isHuaweiPermissionGranted();
        String report = env.checklistReport(authorized, app.link.huaweiStatus());

        List<String> items = new ArrayList<>(6);
        List<Runnable> actions = new ArrayList<>(6);

        if (!env.healthInstalled()) {
            items.add("安装华为运动健康（官方应用市场）");
            actions.add(() -> HuaweiWearEnvironment.openMarketForPackage(
                    activity, HuaweiWearConfig.HUAWEI_HEALTH_PACKAGE, "华为运动健康", toast));
        } else {
            items.add("打开华为运动健康（检查手表蓝牙连接）");
            actions.add(() -> HuaweiWearEnvironment.openHuaweiHealthAppOrMarket(activity, toast));
        }

        if (!env.huaweiRom() && !env.hmsCoreInstalled()) {
            items.add("安装 HMS Core（非华为手机必装）");
            actions.add(() -> HuaweiWearEnvironment.openMarketForPackage(
                    activity, HuaweiWearConfig.HMS_CORE_PACKAGE, "HMS Core", toast));
        }

        items.add(env.romFamily() == VendorKeepAlive.RomFamily.XIAOMI_HYPEROS
                ? "开启运动健康澎湃后台弹出界面与自启动"
                : "设置华为运动健康后台自启动与无限制省电");
        actions.add(() -> HuaweiWearEnvironment.openHuaweiHealthPermissionsSettings(activity, toast));

        if (app.hasService() && app.link.canAuthorize()) {
            items.add("立即拉起华为运动健康设备权限授权");
            actions.add(() -> app.link.authorize());
        } else {
            items.add(app.hasService() ? "立即重新扫描并连接华为手表" : "启动穿戴通信服务");
            actions.add(() -> {
                if (app.hasService()) {
                    app.link.reconnectHuaweiWatch();
                    toast.accept("正在重新检测华为运动健康中的手表…");
                } else {
                    requestWearCommunication();
                }
            });
        }

        SharedPreferences peerPrefs = garagePrefs();
        if (HuaweiWearConfig.hasLiteIdentity(peerPrefs)) {
            boolean lite = HuaweiWearConfig.isUsingLitePeerIdentity(peerPrefs);
            items.add(lite ? "当前使用公钥 · 切换至 SHA-256" : "当前使用 SHA-256 · 切换至公钥");
            actions.add(() -> {
                peerPrefs.edit().putString(HuaweiWearConfig.PREF_PEER_MODE, lite ? "sha" : "lite").apply();
                if (app.hasService()) app.link.reconnectHuaweiWatch();
                toast.accept(lite ? "已切换至 SHA-256" : "已切换至公钥");
            });
        }
        items.add("测试手机向手表发送消息");
        actions.add(() -> {
            if (app.hasService()) app.link.probeHuaweiWatch(toast::accept);
            else toast.accept("请先启动穿戴通信服务");
        });

        items.add("配置表端 .hap 对端凭据（公钥 / AppID / SHA-256，当前：" + env.watchCertShort() + "）");
        actions.add(this::openHuaweiWatchCertDialog);

        items.add("查看表端安装说明与手机端双签名指纹");
        actions.add(this::showHuaweiInstallAndCertGuide);

        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout body = ui.column();
        body.setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(8));
        TextView reportView = ui.text(report, 13, PhoneUiKit.INK, false);
        reportView.setLineSpacing(ui.dp(3), 1f);
        body.addView(reportView);
        List<Button> actionButtons = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            Button btn = ui.button(items.get(i), () -> {});
            ui.add(body, btn, i == 0 ? 12 : 8);
            actionButtons.add(btn);
        }
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));

        AlertDialog dialog = dialogs.builder()
                .setTitle("华为运动手表（GT / FIT）连接向导")
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .show();
        for (int i = 0; i < actionButtons.size(); i++) {
            final Runnable act = actions.get(i);
            actionButtons.get(i).setOnClickListener(v -> {
                dialog.dismiss();
                act.run();
            });
        }
    }

    private void openHuaweiWatchCertDialog() {
        SharedPreferences prefs = garagePrefs();
        String lastName = prefs.getString(HuaweiWearConfig.PREF_LAST_DEVICE_NAME, "");
        String lastModel = prefs.getString(HuaweiWearConfig.PREF_LAST_DEVICE_MODEL, "");
        String current = HuaweiWearConfig.peerIdentityForDevice(prefs, lastName, lastModel);
        LinearLayout box = ui.column();
        box.setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(4));
        TextView hint = ui.text(
                "支持直接粘贴手表端 " + HuaweiWearConfig.watchPackageName() + " (.hap) 的对端凭据：\n"
                        + "• WATCH 5 / 6+（Stage）：粘贴 .p7b 描述文件（JSON / Base64）或 bm dump 输出的 appIdentifier 数字串；\n"
                        + "• WATCH GT / FIT（轻鸿蒙）：粘贴 .cer 公开证书（PEM / Base64）、公钥 Peer ID 或 64 位 SHA-256；留空恢复内置默认值。",
                12, PhoneUiKit.MUTED, false);
        hint.setLineSpacing(ui.dp(2), 1f);
        box.addView(hint);

        EditText input = new EditText(dialogs.context());
        input.setHint("粘贴 appIdentifier / .p7b、.cer 证书、公钥 Peer ID 或 64 位 SHA-256");
        input.setText(current);
        input.setTextSize(13);
        input.setSingleLine(false);
        input.setMaxLines(4);
        ui.add(box, input, 10);

        AlertDialog dialog = dialogs.builder()
                .setTitle("表端 .hap 对端凭据（公钥 / AppID / SHA-256）")
                .setView(box)
                .setPositiveButton("保存并重连", null)
                .setNeutralButton("清空自定义", (d, w) -> {
                    HuaweiWearConfig.saveWatchCertFingerprintOverride(prefs, "");
                    app.link.reconnectHuaweiWatch();
                    refreshStatus();
                    toast.accept("已恢复默认表端证书配置");
                })
                .setNegativeButton("取消", null)
                .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String raw = input.getText() == null ? "" : input.getText().toString().trim();
            if (!raw.isEmpty() && !HuaweiWearConfig.isValidWatchCertInput(raw)) {
                toast.accept("格式有误：请粘贴有效的 appIdentifier/.p7b、P-256 .cer 证书、公钥 Peer ID 或 64 位 SHA-256");
                return;
            }
            HuaweiWearConfig.saveWatchCertFingerprintOverride(prefs, raw);
            dialog.dismiss();
            app.link.reconnectHuaweiWatch();
            refreshStatus();
            toast.accept(raw.isEmpty() ? "已恢复默认配置" : "已保存表端对端凭据并重新握手");
        });
    }

    private void showHuaweiInstallAndCertGuide() {
        String message = HuaweiWearEnvironment.HUAWEI_WATCH_INSTALL_GUIDE
                + "\n\nAGC 登记参考（AppID " + HuaweiWearConfig.appId() + "）：\n"
                + "• 手机端 v3 签名 SHA-256：\n" + HuaweiWearConfig.PHONE_CERT_SHA256_V3 + "\n"
                + "• 手机端旧版兼容 SHA-256：\n" + HuaweiWearConfig.PHONE_CERT_SHA256_LEGACY;
        dialogs.builder()
                .setTitle("华为运动手表安装与证书说明")
                .setMessage(message)
                .setPositiveButton("知道了", null)
                .setNeutralButton("复制手机 v3 指纹", (d, w) -> {
                    ClipboardManager cm = activity.getSystemService(ClipboardManager.class);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText(
                                "PocketCarControl Phone v3 SHA-256",
                                HuaweiWearConfig.PHONE_CERT_SHA256_V3));
                        toast.accept("已复制手机端 v3 证书 SHA-256 指纹");
                    }
                })
                .show();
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
            toast.accept(app.link.isZeppListenerHealthy()
                    ? "已开启 90 秒配对窗口，请在手表打开「口袋车控」"
                    : app.link.zeppStatus());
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
        if (app.wearDeviceMode() == WearDeviceMode.AUTO && !app.link.hasBlueOsTarget()) {
            if (!canConnectBluetooth()) {
                app.setWearDeviceMode(WearDeviceMode.BLUEOS);
                requestBlueOsBluetoothPermissions();
                return;
            }
            List<BlueOsWatchLink.Candidate> likely = BlueOsWatchLink.likelyBondedBlueOsCandidates(activity);
            app.setWearDeviceMode(WearDeviceMode.BLUEOS);
            if (likely.size() == 1) {
                BlueOsWatchLink.Candidate chosen = likely.get(0);
                app.link.bindBlueOsWatch(chosen.address(), chosen.name());
                toast.accept("已切换为蓝河手表模式并绑定 " + chosen.displayLabel() + "，请在手表打开「腕上车控」");
                if (!app.hasService()) {
                    requestWearCommunication();
                } else if (Build.VERSION.SDK_INT >= 31 && !canScanBluetooth()) {
                    activity.requestPermissions(
                            new String[]{Manifest.permission.BLUETOOTH_SCAN}, bluetoothRequestCode);
                }
                return;
            }
            showBlueOsWatchPicker();
            return;
        }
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
                "下载蓝河手表安装包（标准版 / Lite）与安装说明",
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
                        showBlueOsInstallGuide();
                    } else if (which == 2) {
                        showBlueOsWatchPicker();
                    } else if (which == 3) {
                        app.link.clearBlueOsWatch();
                        toast.accept("已解除蓝河手表绑定");
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void showBlueOsInstallGuide() {
        dialogs.builder()
                .setTitle("vivo / iQOO 蓝河手表安装说明")
                .setMessage(WearableCardModel.BLUEOS_INSTALL_GUIDE_MESSAGE)
                .setPositiveButton("前往官网下载", (d, w) -> openBlueOsDownloadPage())
                .setNegativeButton("知道了", null)
                .show();
    }

    private void openBlueOsDownloadPage() {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdater.wearDownloadUrl(true))));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            toast.accept("无法打开浏览器，请访问 otrong.com 下载蓝河手表 RPK");
        }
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
                    .setMessage("未检测到已配对的蓝牙设备。请先在系统蓝牙或「vivo 运动健康」中完成手表配对，并用 OrbitV 将蓝河版「腕上车控」RPK（标准版 / Lite）安装到手表后再回来选择。")
                    .setPositiveButton("安装说明 / 下载 RPK", (d, w) -> showBlueOsInstallGuide())
                    .setNegativeButton("知道了", null)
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
                    if (WearConnectionDiagnostics.suggestVelaInsteadOfBlueOs(chosen.name())) {
                        dialogs.builder()
                                .setTitle("这块表可能使用小米运动健康")
                                .setMessage("小米和 REDMI 的 Vela 设备通过小米运动健康通信。切换后，请在手表上打开「腕上车控」。")
                                .setPositiveButton("切换到小米通道", (d, w) -> {
                                    app.setWearDeviceMode(WearDeviceMode.XIAOMI_VELA);
                                    if (!app.hasService()) requestWearCommunication();
                                })
                                .setNeutralButton("仍按蓝河绑定", (d, w) -> bindBlueOsCandidate(chosen))
                                .setNegativeButton("取消", null)
                                .show();
                    } else {
                        bindBlueOsCandidate(chosen);
                    }
                })
                .setNeutralButton("安装说明 / 下载 RPK", (d, w) -> showBlueOsInstallGuide())
                .setNegativeButton("取消", null)
                .show();
    }

    private void bindBlueOsCandidate(BlueOsWatchLink.Candidate chosen) {
        app.link.bindBlueOsWatch(chosen.address(), chosen.name());
        toast.accept("已绑定 " + chosen.displayLabel() + "，请先在手表打开「腕上车控」");
        if (!app.hasService()) requestWearCommunication();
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

    void requestWearCommunication() {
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
        app.refreshWearAutoDetection();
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
        LauncherIcons.show(activity, dialogs, SettingsPageController.phoneLauncherIconOptions(), onChanged);
    }

    void openWearableTheme() {
        openThemeEditor(true);
    }

    void openWearDialStudio() {
        openWearDialStudio(null, WearDialStudioModel.EntrySource.WEARABLE);
    }

    void openWearDialStudio(Runnable afterSaved) {
        WearDialStudioModel.EntrySource source = afterSaved == null
                ? WearDialStudioModel.EntrySource.WEARABLE
                : WearDialStudioModel.EntrySource.COCKPIT;
        openWearDialStudio(afterSaved, source);
    }

    void openWearDialStudio(Runnable afterSaved, WearDialStudioModel.EntrySource entrySource) {
        WearDialStudioDialog.show(activity, app, dialogs, ui, toast, () -> {
            refreshStatus();
            if (afterSaved != null) afterSaved.run();
        }, this::launchCustomCarImagePicker, entrySource);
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
        return dispatchCustomCarImageResult(
                request,
                resultCode,
                () -> data != null ? data.getData() : null);
    }

    boolean dispatchCustomCarImageResult(int request, int resultCode, Supplier<Uri> uriExtractor) {
        if (request != PICK_CUSTOM_CAR_IMAGE_REQUEST) return false;
        Consumer<Uri> callback = pendingCarImageCallback;
        pendingCarImageCallback = null;
        if (callback == null) return false;
        if (resultCode == Activity.RESULT_OK && uriExtractor != null) {
            Uri picked = uriExtractor.get();
            if (picked != null) {
                callback.accept(picked);
            }
        }
        return true;
    }

    void setPendingCarImageCallbackForTest(Consumer<Uri> callback) {
        this.pendingCarImageCallback = callback;
    }

    boolean hasPendingCarImageCallback() {
        return pendingCarImageCallback != null;
    }

    private void openThemeEditor(boolean wearable) {
        app.ioExecutor().execute(() -> {
            var downloaded = new OnlineThemes(activity).downloaded();
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                var current = wearable ? app.wearableTheme() : app.phoneTheme();
                boolean supportsOnline = !wearable || app.wearDeviceMode().supportsOnlineWearableThemes();
                ThemeEditor.showOnPhone(activity, ui.themeStyles(), dialogs,
                        (pickerTitle, initialMin, onPicked) ->
                                MiuixDateTimeSheet.showTimePicker(dialogs, pickerTitle, initialMin, onPicked),
                        current,
                        supportsOnline ? downloaded : java.util.List.of(),
                        wearable ? "穿戴主题" : "手机主题", wearable,
                        supportsOnline ? () -> openOnlineThemes(wearable) : null, theme -> {
                            if (wearable) app.setWearableTheme(theme);
                            else app.setPhoneTheme(theme);
                            refreshThemeClock.run();
                        });
            });
        });
    }

    private void openOnlineThemes(boolean wearable) {
        if (wearable && !app.wearDeviceMode().supportsOnlineWearableThemes()) return;
        var current = wearable ? app.wearableTheme() : app.phoneTheme();
        Runnable back = wearable ? this::openWearableTheme : this::openPhoneTheme;
        boolean allowWearableSync = app.wearDeviceMode().supportsOnlineWearableThemes();
        new OnlineThemePicker(activity, dialogs, allowWearableSync).open(wearable, current.online(), back, (selection, syncWearable) -> {
            if (!wearable) app.setPhoneTheme(app.phoneTheme().withOnline(selection));
            if (syncWearable && app.wearDeviceMode().supportsOnlineWearableThemes()) {
                app.setWearableTheme(app.wearableTheme().withOnline(selection));
            }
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
        if (mode == WearDeviceMode.HUAWEI) {
            return "华为手表确认、执行与异常提示时短震";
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
        boolean glassEnabled = MiuixUiPrimitives.isPhoneGlassEnabled(
                activity.getSharedPreferences("home_display", Context.MODE_PRIVATE));
        dialogs.setMiuixGlassBlurEnabled(glassEnabled);

        int shade = day ? 0x00000000 : 0x180d1626;
        boolean hasPhotoWallpaper = false;
        if (config.online() != null) {
            hasPhotoWallpaper = ThemeArtwork.show(homeBackdrop,
                    ThemeFiles.asset(activity, config.online(), OnlineTheme.Asset.phone(active)), shade, 1);
        } else if (!config.isClassic()) {
            hasPhotoWallpaper = ThemeArtwork.show(homeBackdrop, config.asset(active), shade, 1);
        }

        boolean auroraGlassActive = !hasPhotoWallpaper && glassEnabled;
        if (!hasPhotoWallpaper) {
            homeBackdrop.setColorFilter(null);
            if (auroraGlassActive) {
                String auroraTag = day ? "miuix:aurora:day" : "miuix:aurora:night";
                if (!auroraTag.equals(homeBackdrop.getTag())) {
                    homeBackdrop.setImageDrawable(MiuixUiPrimitives.auroraBackdrop(day));
                    homeBackdrop.setTag(auroraTag);
                }
            } else {
                homeBackdrop.setTag(null);
                homeBackdrop.setImageDrawable(null);
            }
        }

        ThemeStyles.Palette palette = (hasPhotoWallpaper || auroraGlassActive)
                ? ThemeStyles.forVariant(active)
                : (day ? ThemeStyles.DAY : null);
        activePhonePalette = palette;

        boolean backdropChanged = ui.updateBackdropState(glassEnabled, hasPhotoWallpaper);
        ui.themeStyles().apply(palette);
        if (backdropChanged) {
            ui.themeStyles().reapply();
        }

        int rootBg = PhoneUiKit.surfaceColor(PhoneUiKit.BG, palette);
        homeRoot.setBackgroundColor(rootBg);
        if (hasPhotoWallpaper) {
            homeFade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x990d1724, 0x730d1724, 0x000d1724}));
            navigationShade.setBackgroundColor(0xb00d1724);
        } else {
            homeFade.setBackground(null);
            navigationShade.setBackgroundColor(auroraGlassActive
                    ? (day ? 0x33E5EEF9 : 0x55050811)
                    : rootBg);
        }
        if (phoneThemeSetting != null) {
            if (config.isClassic() && glassEnabled) {
                String modeSource = switch (config.mode()) {
                    case SCHEDULE -> "定时";
                    case FIXED -> "固定";
                    case SYSTEM -> ThemeConfig.SYSTEM_LABEL;
                };
                phoneThemeSetting.setText("澎湃玻璃 · " + active.title + " · " + modeSource);
            } else {
                phoneThemeSetting.setText(config.summary(active, ThemeConfig.SYSTEM_LABEL));
            }
        }
        boolean lightBars = MiuixUiPrimitives.shouldUseLightStatusBarIcons(
                palette, solidPage, hasPhotoWallpaper, 0f);
        int barColor = Build.VERSION.SDK_INT >= 30 ? Color.TRANSPARENT
                : (palette != null ? rootBg : PhoneUiKit.BG);
        ThemeStyles.applySystemBars(activity.getWindow(), barColor, lightBars);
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
                new int[]{0xcc0d1724, 0x940d1724, 0x330d1724})
                : null);
        int titleColor = previewHasArtwork ? 0xfff3f8fc : PhoneUiKit.foreground(PhoneUiKit.INK, previewPalette);
        int subColor = previewHasArtwork ? 0xe0f3f8fc : PhoneUiKit.foreground(PhoneUiKit.MUTED, previewPalette);
        themeTitle.setTextColor(titleColor);
        themeSummary.setTextColor(subColor);
        if (themeChevron != null) {
            themeChevron.setTextColor(subColor);
        }
        String summary = config.wearableSummary(active);
        themeSummary.setText(summary);
        themePreview.setContentDescription("穿戴主题，" + summary);
    }
}
