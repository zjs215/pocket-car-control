package com.otrong.carcontrol.phone;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.Manifest;
import android.os.SystemClock;
import java.time.LocalDate;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Page 2 ({@code 背屏卡片}) hosted directly inside {@link PhoneCockpitCard.StageView} on the {@code 座舱}
 * tab alongside Page 0 ({@code 原生座舱}) and Page 1 ({@code 官方卡片}).
 *
 * <p>Provides a true-proportion (347:212) Xiaomi 17/18 Pro rear-glass Deco live mockup with
 * dual-camera EV/Fuel percentage neon rings, 1-tap registration into Xiaomi's native rear-screen
 * {@code "我的应用"} MAML card list, rear-camera {@code trustservice} face-authentication controls,
 * 4 quick-action slots, and background &amp; lens-ring selectors.
 */
final class XiaomiRearStagePageView extends LinearLayout {

    static final int REAR_WEATHER_LOCATION_PERMISSION_REQUEST =
            MainActivityRequestCodes.REAR_WEATHER_LOCATION_PERMISSION_REQUEST;

    private static final DateTimeFormatter CLOCK_FMT = DateTimeFormatter.ofPattern("H:mm");

    private final PhoneUiKit ui;
    private final ThemeDialogs dialogs;
    private final Consumer<String> toast;
    private final Runnable onOpenRearStudio;
    private final Runnable onConfigMutated;

    private final GradientDrawable cardSurfaceDrawable = new GradientDrawable();
    private final View statusDotView;
    private final GradientDrawable statusDotDrawable = new GradientDrawable();
    private final TextView hardwareBadgeView;
    private final RearDecoMockupView mockupView;
    private final TextView masterSubtitleView;
    private final LinearLayout masterRowView;
    private final GradientDrawable masterRowHighlightDrawable = new GradientDrawable();
    private ValueAnimator masterHighlightAnimator;
    private final Switch masterSwitch;
    private final Switch allowLockedSwitch;
    private final Switch doubleTapSwitch;
    private final TextView doubleTapLabelView;
    private final Switch buttonBgSwitch;
    private final Switch buttonLabelSwitch;
    private final Button carrierModeButton;
    private final Button confirmModeButton;
    private final Button installSystemCardButton;
    private final Button wakePresentationButton;
    private final LinearLayout autoCollapseRow;
    private final Switch autoCollapseSwitch;
    private final TextView faceAuthHintView;
    private final PhoneUiKit.SegmentedTabBar faceAuthSceneTabBar;
    private final LinearLayout lockFaceAuthRow;
    private final Button lockAuthModeButton;
    private final Button testFaceAuthButton;
    private final Button bgStyleButton;
    private final Button lensRingButton;
    private final PhoneUiKit.SegmentedTabBar envInfoTabBar;
    private final PhoneUiKit.HealthStatusBanner envWeatherHealthBanner;
    private final LinearLayout envLunarRow;
    private final Switch envLunarSwitch;
    private final List<Button> slotButtons = new ArrayList<>(XiaomiRearScreenModel.MAX_QUICK_SLOTS);
    private final TextView issueBannerView;
    private final GradientDrawable issueBannerDrawable = new GradientDrawable();
    private final TextView envSummaryView;
    private final LinearLayout envFixRow;
    private final LinearLayout guideHelperRow;

    private ThemeStyles.Palette activePalette = ThemeStyles.NIGHT;
    private GarageApp lastApp;
    private XiaomiRearDisplayHelper.IssueActionKind activeIssueAction = XiaomiRearDisplayHelper.IssueActionKind.NONE;
    private boolean syncingUi;

    XiaomiRearStagePageView(
            Context context,
            PhoneUiKit ui,
            ThemeDialogs dialogs,
            Consumer<String> toast,
            Runnable onOpenRearStudio,
            Runnable onConfigMutated) {
        super(context);
        this.ui = ui;
        this.dialogs = dialogs;
        this.toast = toast == null ? msg -> {} : toast;
        this.onOpenRearStudio = onOpenRearStudio == null ? () -> {} : onOpenRearStudio;
        this.onConfigMutated = onConfigMutated == null ? () -> {} : onConfigMutated;

        setOrientation(VERTICAL);
        int padH = ui.dp(16);
        int padV = ui.dp(14);
        setPadding(padH, padV, padH, padV);
        cardSurfaceDrawable.setCornerRadius(ui.dp(24));
        setBackground(cardSurfaceDrawable);

        // 1. Top Header Row
        LinearLayout headerRow = ui.row();
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        statusDotView = new View(context);
        statusDotDrawable.setShape(GradientDrawable.OVAL);
        statusDotView.setBackground(statusDotDrawable);
        headerRow.addView(statusDotView, new LayoutParams(ui.dp(8), ui.dp(8)));

        TextView titleView = ui.text("小米妙享 / 百变背屏", 15, PhoneUiKit.INK, true);
        LayoutParams titleLp = new LayoutParams(-2, -2);
        titleLp.setMarginStart(ui.dp(8));
        headerRow.addView(titleView, titleLp);

        hardwareBadgeView = ui.text("", 11, PhoneUiKit.MINT, true);
        hardwareBadgeView.setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2));
        LayoutParams badgeLp = new LayoutParams(-2, -2);
        badgeLp.setMarginStart(ui.dp(8));
        headerRow.addView(hardwareBadgeView, badgeLp);

        View spacer = new View(context);
        headerRow.addView(spacer, new LayoutParams(0, 1, 1f));

        Button studioBtn = ui.button("定制 ⬡", this.onOpenRearStudio);
        studioBtn.setTextSize(12f);
        studioBtn.setMinHeight(ui.dp(30));
        studioBtn.setMinimumHeight(ui.dp(30));
        studioBtn.setPadding(ui.dp(10), ui.dp(2), ui.dp(10), ui.dp(2));
        headerRow.addView(studioBtn, new LayoutParams(-2, ui.dp(30)));
        addView(headerRow, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // 2. Proportional 347:212 Xiaomi 17/18 Pro Rear Deco Live Preview Canvas
        mockupView = new RearDecoMockupView(
                context,
                this::promptSlotPicker,
                this::triggerPreviewRefresh,
                this::cycleLensRingMode,
                this::promptPreviewVehicleSwitch);
        LayoutParams mockupLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        mockupLp.topMargin = ui.dp(10);
        addView(mockupView, mockupLp);

        // 3. Master Switch Row
        LinearLayout masterRow = ui.row();
        this.masterRowView = masterRow;
        masterRow.setGravity(Gravity.CENTER_VERTICAL);
        masterRowHighlightDrawable.setCornerRadius(ui.dp(14));
        masterRowHighlightDrawable.setColor(Color.TRANSPARENT);
        masterRow.setBackground(masterRowHighlightDrawable);
        LinearLayout masterLabels = ui.column();
        masterLabels.addView(ui.text("小米背屏车控", 14, PhoneUiKit.INK, true));
        masterSubtitleView = ui.text("添加至系统背屏「我的应用」卡片列表，主屏不常驻通知，联动息屏显示", 11, PhoneUiKit.MUTED, false);
        masterLabels.addView(masterSubtitleView);
        masterRow.addView(masterLabels, new LayoutParams(0, -2, 1f));

        masterSwitch = ui.styledSwitch("开启背屏车控");
        masterSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (syncingUi || lastApp == null || lastApp.xiaomiRearCard() == null) return;
            XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
            ctrl.setEnabled(checked);
            this.onConfigMutated.run();
            if (checked) {
                XiaomiRearEnhancementPolicy.EnhancementOptions opts = ctrl.currentEnhancementOptions();
                if (opts.carrierMode().usesDirectRearOverlay()) {
                    ensureDirectHostShizukuReadyOrPrompt();
                } else if (opts.carrierMode().requiresOngoingNotification()) {
                    XiaomiRearDisplayHelper.EnvironmentHealth env = ctrl.displayHelper().inspectEnvironment();
                    if (!env.notificationsAllowed()) {
                        this.toast.accept("请先允许通知权限以投递原生背屏车控卡片");
                        XiaomiRearDisplayHelper.openNotificationSettings(getContext());
                    } else if (env.hasDetectedRearBlocker()
                            || ((env.isXiaomiDevice() || env.hasHardwareRearDisplay())
                                    && !XiaomiRearScreenModel.hasShownSetupGuideOnce(ctrl.prefs()))) {
                        XiaomiRearScreenModel.saveSetupGuideShownOnce(ctrl.prefs(), true);
                        openTroubleshootingGuide();
                    }
                } else if (!ctrl.hasRegisteredSystemAppCard()) {
                    XiaomiRearDisplayHelper.EnvironmentHealth env = ctrl.displayHelper().inspectEnvironment();
                    if (env.isXiaomiDevice() || env.hasHardwareRearDisplay()) {
                        ctrl.launchSystemAppCardInstaller(getContext(), this.toast);
                    }
                }
            }
        });
        masterRow.addView(masterSwitch, new LayoutParams(-2, -2));
        LayoutParams masterLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        masterLp.topMargin = ui.dp(11);
        addView(masterRow, masterLp);

        // 3B. User-Selectable Carrier Mode & Anti-Mistouch Confirm Tier Capsules
        LinearLayout modePillsRow = ui.row();
        modePillsRow.setGravity(Gravity.CENTER_VERTICAL);

        carrierModeButton = ui.button("模式 · 系统应用卡", () -> {
            if (lastApp == null || lastApp.xiaomiRearCard() == null) return;
            XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
            XiaomiRearEnhancementPolicy.CarrierMode next =
                    ctrl.currentEnhancementOptions().carrierMode().next();
            ctrl.setCarrierMode(next);
            this.onConfigMutated.run();
            if (next.usesDirectRearOverlay()) {
                if (ensureDirectHostShizukuReadyOrPrompt()) {
                    this.toast.accept("已切换为无通知直显（Shizuku 副屏宿主已就绪，主屏不常驻通知）");
                }
            } else if (next.requiresOngoingNotification()) {
                this.toast.accept("已切换为原生卡片模式（常驻通知投递，兼容过渡保留）");
            } else {
                this.toast.accept("已切换为系统应用卡模式（主屏零常驻通知，点下方按钮可加入背屏「我的应用」）");
            }
        });
        carrierModeButton.setTextSize(11.3f);
        carrierModeButton.setSingleLine(true);
        carrierModeButton.setEllipsize(TextUtils.TruncateAt.END);
        carrierModeButton.setMinHeight(ui.dp(32));
        carrierModeButton.setMinimumHeight(ui.dp(32));
        carrierModeButton.setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2));
        modePillsRow.addView(carrierModeButton, new LayoutParams(0, ui.dp(32), 1f));

        confirmModeButton = ui.button("防误触 · 全部双击", () -> {
            if (lastApp == null || lastApp.xiaomiRearCard() == null) return;
            XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
            XiaomiRearEnhancementPolicy.ConfirmMode next =
                    ctrl.currentEnhancementOptions().confirmMode().next();
            ctrl.setConfirmMode(next);
            this.onConfigMutated.run();
            this.toast.accept("防误触模式：" + next.subtitle);
        });
        confirmModeButton.setTextSize(11.3f);
        confirmModeButton.setSingleLine(true);
        confirmModeButton.setEllipsize(TextUtils.TruncateAt.END);
        confirmModeButton.setMinHeight(ui.dp(32));
        confirmModeButton.setMinimumHeight(ui.dp(32));
        confirmModeButton.setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2));
        LayoutParams confirmLp = new LayoutParams(0, ui.dp(32), 1f);
        confirmLp.setMarginStart(ui.dp(6));
        modePillsRow.addView(confirmModeButton, confirmLp);

        LayoutParams modeRowLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        modeRowLp.topMargin = ui.dp(8);
        addView(modePillsRow, modeRowLp);

        // 3C. 1-Tap System App-Card Registration Capsule (visible in SYSTEM_APP_CARD mode)
        installSystemCardButton = ui.button("＋ 添加至背屏「我的应用」", () -> {
            if (lastApp == null || lastApp.xiaomiRearCard() == null) return;
            lastApp.xiaomiRearCard().launchSystemAppCardInstaller(getContext(), this.toast);
            this.onConfigMutated.run();
        });
        installSystemCardButton.setTextSize(11.5f);
        installSystemCardButton.setSingleLine(true);
        installSystemCardButton.setEllipsize(TextUtils.TruncateAt.END);
        installSystemCardButton.setMinHeight(ui.dp(34));
        installSystemCardButton.setMinimumHeight(ui.dp(34));
        installSystemCardButton.setPadding(ui.dp(10), ui.dp(2), ui.dp(10), ui.dp(2));
        LayoutParams installCardLp = new LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(34));
        installCardLp.topMargin = ui.dp(6);
        addView(installSystemCardButton, installCardLp);

        // 3D. Wake Presentation Capsule (visible in WINDOW_OVERLAY mode)
        wakePresentationButton = ui.button("点亮呼出 · 点亮直显", () -> {
            if (lastApp == null || lastApp.xiaomiRearCard() == null) return;
            XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
            XiaomiRearEnhancementPolicy.WakePresentation next =
                    ctrl.currentEnhancementOptions().wakePresentation().next();
            ctrl.setWakePresentation(next);
            this.onConfigMutated.run();
            this.toast.accept(next.subtitle);
        });
        wakePresentationButton.setTextSize(11.3f);
        wakePresentationButton.setSingleLine(true);
        wakePresentationButton.setEllipsize(TextUtils.TruncateAt.END);
        wakePresentationButton.setMinHeight(ui.dp(32));
        wakePresentationButton.setMinimumHeight(ui.dp(32));
        wakePresentationButton.setPadding(ui.dp(10), ui.dp(2), ui.dp(10), ui.dp(2));
        wakePresentationButton.setVisibility(View.GONE);
        LayoutParams wakeBtnLp = new LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(32));
        wakeBtnLp.topMargin = ui.dp(6);
        addView(wakePresentationButton, wakeBtnLp);

        autoCollapseRow = ui.row();
        autoCollapseRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView autoCollapseLabel = ui.text("控车完成后自动收起回灵动条（2.5 秒无触控）", 12, PhoneUiKit.INK, false);
        autoCollapseLabel.setTextSize(12.2f);
        autoCollapseLabel.setSingleLine(true);
        autoCollapseLabel.setEllipsize(TextUtils.TruncateAt.END);
        autoCollapseRow.addView(autoCollapseLabel, new LayoutParams(0, -2, 1f));
        autoCollapseSwitch = ui.styledSwitch("控车完成后自动收起");
        autoCollapseSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (syncingUi || lastApp == null || lastApp.xiaomiRearCard() == null) return;
            lastApp.xiaomiRearCard().setAutoCollapseAfterVerified(checked);
            this.onConfigMutated.run();
        });
        autoCollapseRow.addView(autoCollapseSwitch, new LayoutParams(-2, -2));
        autoCollapseRow.setVisibility(View.GONE);
        LayoutParams autoCollapseLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        autoCollapseLp.topMargin = ui.dp(5);
        addView(autoCollapseRow, autoCollapseLp);

        // 4A. Lockscreen Direct Rear Control Switch + Progressive Rear Face-Recognition Section
        LinearLayout lockDirectRow = ui.row();
        lockDirectRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView lockDirectLabel = ui.text("锁屏直接控车（免翻转解锁主屏）", 12, PhoneUiKit.INK, false);
        lockDirectLabel.setTextSize(12.5f);
        lockDirectLabel.setSingleLine(true);
        lockDirectLabel.setEllipsize(TextUtils.TruncateAt.END);
        lockDirectRow.addView(lockDirectLabel, new LayoutParams(0, -2, 1f));

        allowLockedSwitch = ui.styledSwitch("锁屏直接控车");
        allowLockedSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (syncingUi || lastApp == null || lastApp.xiaomiRearCard() == null) return;
            lastApp.xiaomiRearCard().setAllowWhileLocked(checked);
            this.onConfigMutated.run();
        });
        lockDirectRow.addView(allowLockedSwitch, new LayoutParams(-2, -2));
        LayoutParams lockDirectLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lockDirectLp.topMargin = ui.dp(7);
        addView(lockDirectRow, lockDirectLp);

        LinearLayout faceSectionHeader = ui.column();
        TextView faceTitleTv = ui.text("背屏面部识别", 12, PhoneUiKit.INK, true);
        faceTitleTv.setTextSize(12.5f);
        faceSectionHeader.addView(faceTitleTv);
        faceAuthHintView = ui.text("仅主屏锁定时验证 · 解锁/尾门/车窗/启动需验证", 11, PhoneUiKit.MUTED, false);
        faceAuthHintView.setSingleLine(true);
        faceAuthHintView.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams faceHintLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        faceHintLp.topMargin = ui.dp(2);
        faceSectionHeader.addView(faceAuthHintView, faceHintLp);
        LayoutParams faceHeaderLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        faceHeaderLp.topMargin = ui.dp(8);
        addView(faceSectionHeader, faceHeaderLp);

        XiaomiRearEnhancementPolicy.RearFaceAuthScene[] sceneOptions =
                XiaomiRearEnhancementPolicy.RearFaceAuthScene.values();
        String[] sceneLabels = new String[sceneOptions.length];
        for (int i = 0; i < sceneOptions.length; i++) {
            sceneLabels[i] = sceneOptions[i].label;
        }
        faceAuthSceneTabBar = ui.segmentedTabBar(
                sceneLabels,
                XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY.ordinal(),
                selectedIdx -> {
                    if (syncingUi || lastApp == null || lastApp.xiaomiRearCard() == null) return;
                    XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
                    XiaomiRearEnhancementPolicy.RearFaceAuthScene[] allScenes =
                            XiaomiRearEnhancementPolicy.RearFaceAuthScene.values();
                    if (selectedIdx < 0 || selectedIdx >= allScenes.length) return;
                    XiaomiRearEnhancementPolicy.RearFaceAuthScene picked = allScenes[selectedIdx];
                    ctrl.setFaceAuthScene(picked);
                    this.onConfigMutated.run();
                    if (picked == XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY
                            && !ctrl.currentConfig().allowWhileLocked()) {
                        this.toast.accept("仅锁屏验证需同时开启上方「锁屏直接控车」后生效");
                    } else {
                        this.toast.accept(picked.subtitle);
                    }
                });
        LayoutParams sceneBarLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        sceneBarLp.topMargin = ui.dp(5);
        addView(faceAuthSceneTabBar.root, sceneBarLp);

        lockFaceAuthRow = ui.row();
        lockFaceAuthRow.setGravity(Gravity.CENTER_VERTICAL);
        lockAuthModeButton = ui.button("范围 · 仅高风险动作", () -> {
            if (lastApp == null || lastApp.xiaomiRearCard() == null) return;
            XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
            XiaomiRearEnhancementPolicy.RearLockAuthMode next =
                    ctrl.currentEnhancementOptions().lockAuthMode().nextActiveScope();
            ctrl.setLockAuthMode(next);
            this.onConfigMutated.run();
            this.toast.accept(next.subtitle);
        });
        lockAuthModeButton.setTextSize(11.1f);
        lockAuthModeButton.setSingleLine(true);
        lockAuthModeButton.setEllipsize(TextUtils.TruncateAt.END);
        lockAuthModeButton.setMinHeight(ui.dp(30));
        lockAuthModeButton.setMinimumHeight(ui.dp(30));
        lockAuthModeButton.setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2));
        lockFaceAuthRow.addView(lockAuthModeButton, new LayoutParams(0, ui.dp(30), 1.25f));

        testFaceAuthButton = ui.button("测试面部识别", () -> {
            if (lastApp == null || lastApp.xiaomiRearCard() == null) return;
            lastApp.xiaomiRearCard().startFaceAuthSelfTest(this.toast);
        });
        testFaceAuthButton.setTextSize(11.1f);
        testFaceAuthButton.setSingleLine(true);
        testFaceAuthButton.setEllipsize(TextUtils.TruncateAt.END);
        testFaceAuthButton.setMinHeight(ui.dp(30));
        testFaceAuthButton.setMinimumHeight(ui.dp(30));
        testFaceAuthButton.setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2));
        LayoutParams testFaceLp = new LayoutParams(0, ui.dp(30), 0.75f);
        testFaceLp.setMarginStart(ui.dp(6));
        lockFaceAuthRow.addView(testFaceAuthButton, testFaceLp);
        LayoutParams faceRowLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        faceRowLp.topMargin = ui.dp(5);
        addView(lockFaceAuthRow, faceRowLp);

        // 4. Double-Tap Anti-Mistouch Switch Row
        LinearLayout safetyRow = ui.row();
        safetyRow.setGravity(Gravity.CENTER_VERTICAL);
        doubleTapLabelView = ui.text("双击防误触（3.5 秒二次确认）", 12, PhoneUiKit.INK, false);
        doubleTapLabelView.setTextSize(12.5f);
        doubleTapLabelView.setSingleLine(true);
        doubleTapLabelView.setEllipsize(TextUtils.TruncateAt.END);
        safetyRow.addView(doubleTapLabelView, new LayoutParams(0, -2, 1f));

        doubleTapSwitch = ui.styledSwitch("双击防误触");
        doubleTapSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (syncingUi || lastApp == null || lastApp.xiaomiRearCard() == null) return;
            lastApp.xiaomiRearCard().setDoubleTapConfirm(checked);
            this.onConfigMutated.run();
        });
        safetyRow.addView(doubleTapSwitch, new LayoutParams(-2, -2));
        LayoutParams safetyLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        safetyLp.topMargin = ui.dp(5);
        addView(safetyRow, safetyLp);

        // 4B. Button Background Visibility Switch Row
        LinearLayout buttonBgRow = ui.row();
        buttonBgRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView btnBgLabel = ui.text("显示按钮背景（关闭后仅保留纯图标）", 12, PhoneUiKit.INK, false);
        btnBgLabel.setTextSize(12.5f);
        btnBgLabel.setSingleLine(true);
        btnBgLabel.setEllipsize(TextUtils.TruncateAt.END);
        buttonBgRow.addView(btnBgLabel, new LayoutParams(0, -2, 1f));

        buttonBgSwitch = ui.styledSwitch("显示按钮背景");
        buttonBgSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (syncingUi || lastApp == null || lastApp.xiaomiRearCard() == null) return;
            lastApp.xiaomiRearCard().setShowButtonBackground(checked);
            this.onConfigMutated.run();
        });
        buttonBgRow.addView(buttonBgSwitch, new LayoutParams(-2, -2));
        LayoutParams btnBgLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        btnBgLp.topMargin = ui.dp(5);
        addView(buttonBgRow, btnBgLp);

        // 4C. Button 2-Char Micro-Label Switch Row
        LinearLayout buttonLabelRow = ui.row();
        buttonLabelRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView btnLblText = ui.text("显示按钮 2 字短标签（关闭后保持纯图标）", 12, PhoneUiKit.INK, false);
        btnLblText.setTextSize(12.5f);
        btnLblText.setSingleLine(true);
        btnLblText.setEllipsize(TextUtils.TruncateAt.END);
        buttonLabelRow.addView(btnLblText, new LayoutParams(0, -2, 1f));

        buttonLabelSwitch = ui.styledSwitch("显示按钮短标签");
        buttonLabelSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (syncingUi || lastApp == null || lastApp.xiaomiRearCard() == null) return;
            lastApp.xiaomiRearCard().setShowButtonLabels(checked);
            this.onConfigMutated.run();
        });
        buttonLabelRow.addView(buttonLabelSwitch, new LayoutParams(-2, -2));
        LayoutParams btnLblLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        btnLblLp.topMargin = ui.dp(5);
        addView(buttonLabelRow, btnLblLp);

        // 5. Symmetrical 2-Column Visual Capsules
        LinearLayout visualPillsRow = ui.row();
        visualPillsRow.setGravity(Gravity.CENTER_VERTICAL);

        bgStyleButton = ui.button("底色 · 澎湃流光", () -> {
            if (lastApp == null || lastApp.xiaomiRearCard() == null) return;
            XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
            XiaomiRearScreenModel.BackgroundStyle next = ctrl.currentConfig().backgroundStyle().next();
            ctrl.setBackgroundStyle(next);
            this.onConfigMutated.run();
        });
        bgStyleButton.setTextSize(11.3f);
        bgStyleButton.setSingleLine(true);
        bgStyleButton.setEllipsize(TextUtils.TruncateAt.END);
        bgStyleButton.setMinHeight(ui.dp(32));
        bgStyleButton.setMinimumHeight(ui.dp(32));
        bgStyleButton.setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2));
        visualPillsRow.addView(bgStyleButton, new LayoutParams(0, ui.dp(32), 1f));

        lensRingButton = ui.button("镜头环 · 智能油电", this::cycleLensRingMode);
        lensRingButton.setTextSize(11.3f);
        lensRingButton.setSingleLine(true);
        lensRingButton.setEllipsize(TextUtils.TruncateAt.END);
        lensRingButton.setMinHeight(ui.dp(32));
        lensRingButton.setMinimumHeight(ui.dp(32));
        lensRingButton.setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2));
        LayoutParams ringBtnLp = new LayoutParams(0, ui.dp(32), 1.08f);
        ringBtnLp.setMarginStart(ui.dp(5));
        visualPillsRow.addView(lensRingButton, ringBtnLp);

        Button lensCalibrateBtn = ui.button("镜圈对位", this::openLensCalibratorDialog);
        lensCalibrateBtn.setTextSize(11.1f);
        lensCalibrateBtn.setSingleLine(true);
        lensCalibrateBtn.setEllipsize(TextUtils.TruncateAt.END);
        lensCalibrateBtn.setMinHeight(ui.dp(32));
        lensCalibrateBtn.setMinimumHeight(ui.dp(32));
        lensCalibrateBtn.setPadding(ui.dp(6), ui.dp(2), ui.dp(6), ui.dp(2));
        LayoutParams calBtnLp = new LayoutParams(0, ui.dp(32), 0.78f);
        calBtnLp.setMarginStart(ui.dp(5));
        visualPillsRow.addView(lensCalibrateBtn, calBtnLp);

        LayoutParams visualRowLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        visualRowLp.topMargin = ui.dp(7);
        addView(visualPillsRow, visualRowLp);

        // 5B. Date / Weekday / Lunar / Live Weather Progressive Controls (Top Carousel + Clock Capsule Linkage)
        TextView envHeaderTv = ui.text("背屏日期与天气（顶部轮换 · 不压车图）", 12, PhoneUiKit.INK, true);
        envHeaderTv.setTextSize(12.2f);
        LayoutParams envHeaderLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        envHeaderLp.topMargin = ui.dp(8);
        addView(envHeaderTv, envHeaderLp);

        XiaomiRearEnvironmentModel.RearEnvInfoMode[] envModes =
                XiaomiRearEnvironmentModel.RearEnvInfoMode.values();
        String[] envLabels = new String[envModes.length];
        for (int i = 0; i < envModes.length; i++) {
            envLabels[i] = envModes[i].label;
        }
        envInfoTabBar = ui.segmentedTabBar(
                envLabels,
                XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEATHER.ordinal(),
                selectedIdx -> {
                    if (syncingUi || lastApp == null || lastApp.xiaomiRearCard() == null) return;
                    XiaomiRearEnvironmentModel.RearEnvInfoMode[] allModes =
                            XiaomiRearEnvironmentModel.RearEnvInfoMode.values();
                    if (selectedIdx < 0 || selectedIdx >= allModes.length) return;
                    XiaomiRearEnvironmentModel.RearEnvInfoMode picked = allModes[selectedIdx];
                    lastApp.xiaomiRearCard().setEnvInfoMode(picked);
                    this.onConfigMutated.run();
                    this.toast.accept(picked.subtitle);
                });
        LayoutParams envBarLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        envBarLp.topMargin = ui.dp(5);
        addView(envInfoTabBar.root, envBarLp);

        envWeatherHealthBanner = ui.healthStatusBanner(
                PhoneUiKit.StatusTone.INFO,
                "实时天气同步中…",
                "刷新",
                this::handleWeatherHealthBannerAction);
        LayoutParams envWxBannerLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        envWxBannerLp.topMargin = ui.dp(5);
        envWeatherHealthBanner.root.setVisibility(View.GONE);
        addView(envWeatherHealthBanner.root, envWxBannerLp);

        envLunarRow = ui.row();
        envLunarRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView envLunarLbl = ui.text("同时显示农历（如 腊月廿四）", 12, PhoneUiKit.INK, false);
        envLunarLbl.setTextSize(12.0f);
        envLunarLbl.setSingleLine(true);
        envLunarLbl.setEllipsize(TextUtils.TruncateAt.END);
        envLunarRow.addView(envLunarLbl, new LayoutParams(0, -2, 1f));
        envLunarSwitch = ui.styledSwitch("显示农历");
        envLunarSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (syncingUi || lastApp == null || lastApp.xiaomiRearCard() == null) return;
            lastApp.xiaomiRearCard().setEnvShowLunar(checked);
            this.onConfigMutated.run();
        });
        envLunarRow.addView(envLunarSwitch, new LayoutParams(-2, -2));
        LayoutParams envLunarLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        envLunarLp.topMargin = ui.dp(4);
        addView(envLunarRow, envLunarLp);

        // 6. 4-Slot Quick Action Assignment Pills
        LinearLayout slotsRow = ui.row();
        slotsRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < XiaomiRearScreenModel.MAX_QUICK_SLOTS; i++) {
            final int slotIdx = i;
            Button pill = ui.button((i + 1) + " · 未设", () -> promptSlotPicker(slotIdx));
            pill.setTextSize(11f);
            pill.setSingleLine(true);
            pill.setEllipsize(TextUtils.TruncateAt.END);
            pill.setMinHeight(ui.dp(32));
            pill.setMinimumHeight(ui.dp(32));
            pill.setPadding(ui.dp(4), ui.dp(2), ui.dp(4), ui.dp(2));
            LayoutParams lp = new LayoutParams(0, ui.dp(32), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(5));
            slotsRow.addView(pill, lp);
            slotButtons.add(pill);
        }
        LayoutParams slotsLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        slotsLp.topMargin = ui.dp(6);
        addView(slotsRow, slotsLp);

        // 7. Contextual Blocker / Setup Alert Strip
        issueBannerDrawable.setCornerRadius(ui.dp(12));
        issueBannerView = ui.text("", 12, 0xFFF59E0B, true);
        issueBannerView.setPadding(ui.dp(11), ui.dp(8), ui.dp(11), ui.dp(8));
        issueBannerView.setBackground(issueBannerDrawable);
        issueBannerView.setClickable(true);
        issueBannerView.setFocusable(true);
        issueBannerView.setOnClickListener(v -> handleIssueBannerTap());
        issueBannerView.setVisibility(View.GONE);
        LayoutParams issueLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        issueLp.topMargin = ui.dp(8);
        addView(issueBannerView, issueLp);

        // 8. HyperOS Environment Health Summary + Background Keep-Alive Shortcuts + Setup Guide Bar
        envSummaryView = ui.text("", 11, PhoneUiKit.MUTED, false);
        LayoutParams envSumLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        envSumLp.topMargin = ui.dp(7);
        addView(envSummaryView, envSumLp);

        envFixRow = ui.row();
        envFixRow.setGravity(Gravity.CENTER_VERTICAL);
        Button chBtn = compactEnvButton("渠道/焦点", () -> XiaomiRearDisplayHelper.openRearChannelSettings(getContext(), this.toast));
        Button autoBtn = compactEnvButton("自启动", () -> XiaomiRearDisplayHelper.openAutostartSettings(getContext()));
        Button battBtn = compactEnvButton("无限制省电", () -> XiaomiRearDisplayHelper.openBatterySettings(getContext()));
        envFixRow.addView(chBtn, new LayoutParams(0, ui.dp(28), 1f));
        LayoutParams autoLp = new LayoutParams(0, ui.dp(28), 1f);
        autoLp.setMarginStart(ui.dp(6));
        envFixRow.addView(autoBtn, autoLp);
        LayoutParams battLp = new LayoutParams(0, ui.dp(28), 1f);
        battLp.setMarginStart(ui.dp(6));
        envFixRow.addView(battBtn, battLp);

        LayoutParams envFixLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        envFixLp.topMargin = ui.dp(5);
        addView(envFixRow, envFixLp);

        guideHelperRow = ui.row();
        guideHelperRow.setGravity(Gravity.CENTER_VERTICAL);
        Button sysRearBtn = compactEnvButton("系统背屏设置", () -> {
            XiaomiRearEnhancementPolicy.CarrierMode eff = (lastApp != null && lastApp.xiaomiRearCard() != null)
                    ? lastApp.xiaomiRearCard().effectiveCarrierMode()
                    : XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD;
            XiaomiRearDisplayHelper.openSubScreenSettings(getContext(), eff, this.toast);
        });
        Button syncBtn = compactEnvButton("同步数据", this::triggerManualSync);
        Button guideBtn = compactEnvButton("添加与刷脸引导 ›", this::openTroubleshootingGuide);
        guideHelperRow.addView(sysRearBtn, new LayoutParams(0, ui.dp(28), 1f));
        LayoutParams rpLp = new LayoutParams(0, ui.dp(28), 0.78f);
        rpLp.setMarginStart(ui.dp(6));
        guideHelperRow.addView(syncBtn, rpLp);
        LayoutParams gdLp = new LayoutParams(0, ui.dp(28), 1.32f);
        gdLp.setMarginStart(ui.dp(6));
        guideHelperRow.addView(guideBtn, gdLp);

        LayoutParams guideRowLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        guideRowLp.topMargin = ui.dp(6);
        addView(guideHelperRow, guideRowLp);

        ui.themeStyles().bind(this, (view, palette) -> {
            this.activePalette = palette;
            applyPalette(palette);
        });
    }

    private void cycleLensRingMode() {
        if (lastApp == null || lastApp.xiaomiRearCard() == null) return;
        XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
        XiaomiRearScreenModel.LensRingMode next = ctrl.currentConfig().lensRingMode().next();
        ctrl.setLensRingMode(next);
        this.onConfigMutated.run();
    }

    private void openLensCalibratorDialog() {
        if (lastApp == null || lastApp.xiaomiRearCard() == null || dialogs == null) return;
        XiaomiRearLensCalibratorDialog.show(
                getContext(),
                ui,
                dialogs,
                toast,
                lastApp.xiaomiRearCard(),
                this.onConfigMutated);
    }

    private Button compactEnvButton(String label, Runnable action) {
        Button b = ui.button(label, action);
        b.setTextSize(10.8f);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setMinHeight(ui.dp(28));
        b.setMinimumHeight(ui.dp(28));
        b.setPadding(ui.dp(6), 0, ui.dp(6), 0);
        return b;
    }

    private void triggerPreviewRefresh() {
        if (lastApp == null || lastApp.actions == null) return;
        if (lastApp.widgets == null || lastApp.widgets.primary() == null) {
            toast.accept("请先在主屏绑定官方小组件");
            return;
        }
        toast.accept("正在刷新车况…");
        lastApp.actions.refresh((state, note) -> {
            if ("refreshed".equals(state)) {
                toast.accept("车况已刷新");
            } else if (note != null && !note.trim().isEmpty()) {
                toast.accept(note.trim());
            }
            onConfigMutated.run();
        });
    }

    private void triggerManualSync() {
        if (lastApp == null || lastApp.xiaomiRearCard() == null) return;
        XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
        if (!ctrl.isEnabled()) {
            ctrl.setEnabled(true);
        } else if (ctrl.effectiveCarrierMode().usesDirectRearOverlay()) {
            if (ctrl.peekOverlayController() != null) {
                ctrl.peekOverlayController().resetPlacementFailureState();
            }
            ctrl.syncNow(true);
        } else if (ctrl.effectiveCarrierMode().requiresOngoingNotification()) {
            ctrl.forceRepostNow();
        } else {
            ctrl.refreshMamlCardNow();
        }
        onConfigMutated.run();
        if (ctrl.effectiveCarrierMode().usesDirectRearOverlay()) {
            toast.accept("已刷新并预驻留副屏直显宿主，按电源键锁屏后点亮背屏即可使用");
        } else if (ctrl.effectiveCarrierMode().requiresOngoingNotification()) {
            toast.accept("已重新推送原生背屏车控卡，请按电源键锁屏后反扣手机查看");
        } else {
            toast.accept("已向背屏应用卡同步最新车况与按键图标");
        }
    }

    private void openTroubleshootingGuide() {
        if (lastApp == null || lastApp.xiaomiRearCard() == null) return;
        XiaomiRearDisplayHelper.showSetupAndTroubleshootingDialog(
                getContext(),
                ui,
                dialogs,
                toast,
                lastApp.xiaomiRearCard(),
                onConfigMutated);
    }

    private boolean shizukuFallbackBannerActive;
    private boolean directHostBlockedBannerActive;

    private boolean ensureDirectHostShizukuReadyOrPrompt() {
        Context ctx = getContext();
        if (XiaomiRearOverlayController.isShizukuReadyForRearHost()) {
            XiaomiRearOverlayController.tryAutoGrantOwnOverlayOpsViaShizuku(ctx);
            return true;
        }
        boolean reg = lastApp != null && lastApp.xiaomiRearCard() != null && lastApp.xiaomiRearCard().hasRegisteredSystemAppCard();
        toast.accept("无通知直显需 Shizuku 运行并授权 · 未就绪前已自动回退" + (reg ? "「系统应用卡」通道" : "「原生卡片」保底显示"));
        promptShizukuSetup(ctx);
        return false;
    }

    private void promptShizukuSetup(Context ctx) {
        if (ctx == null) return;
        if (lastApp != null && lastApp.actions != null && ctx instanceof Activity act) {
            lastApp.actions.jump.request(act, toast, false);
            return;
        }
        try {
            Intent manager = ctx.getPackageManager().getLaunchIntentForPackage(ShizukuJump.MANAGER);
            if (manager != null) {
                manager.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(manager);
                return;
            }
            Intent guide = new Intent(Intent.ACTION_VIEW, Uri.parse(ShizukuJump.GUIDE))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(guide);
        } catch (RuntimeException ignored) {
        }
    }

    private void handleIssueBannerTap() {
        if (directHostBlockedBannerActive) {
            openTroubleshootingGuide();
            return;
        }
        if (shizukuFallbackBannerActive) {
            promptShizukuSetup(getContext());
            return;
        }
        switch (activeIssueAction) {
            case INSTALL_SYSTEM_APP_CARD -> {
                if (lastApp != null && lastApp.xiaomiRearCard() != null) {
                    lastApp.xiaomiRearCard().launchSystemAppCardInstaller(getContext(), toast);
                    onConfigMutated.run();
                }
            }
            case REPOST_CARD -> triggerManualSync();
            case OPEN_APP_NOTIFICATIONS -> XiaomiRearDisplayHelper.openNotificationSettings(getContext());
            case OPEN_CHANNEL_SETTINGS -> XiaomiRearDisplayHelper.openRearChannelSettings(getContext(), toast);
            case OPEN_SUBSCREEN_SETTINGS -> XiaomiRearDisplayHelper.openSubScreenSettings(getContext(), toast);
            case OPEN_TROUBLESHOOTING_GUIDE, NONE -> openTroubleshootingGuide();
        }
    }

    private void applyPalette(ThemeStyles.Palette palette) {
        boolean day = palette == ThemeStyles.DAY;
        cardSurfaceDrawable.setColor(day ? 0xFFFFFFFF : 0xFF131B26);
        cardSurfaceDrawable.setStroke(0, 0);
        issueBannerDrawable.setColor(day ? 0x16D97706 : 0x24F59E0B);
        issueBannerDrawable.setStroke(0, 0);
        issueBannerView.setTextColor(day ? 0xFF92400E : 0xFFFDE68A);
        mockupView.invalidate();
    }

    void render(GarageApp app, PhoneCockpitCard.Model cockpitModel) {
        this.lastApp = app;
        if (app == null || app.xiaomiRearCard() == null) return;
        XiaomiRearCardController ctrl = app.xiaomiRearCard();
        XiaomiRearScreenModel.Config cfg = ctrl.currentConfig();
        XiaomiRearEnhancementPolicy.EnhancementOptions enhOpts = ctrl.currentEnhancementOptions();
        XiaomiRearDisplayHelper.EnvironmentHealth env = ctrl.displayHelper().inspectEnvironment();
        boolean shadeDismissed = ctrl.isShadeDismissedWhileEnabled();
        boolean systemCardRegistered = ctrl.hasRegisteredSystemAppCard();

        syncingUi = true;
        try {
            masterSwitch.setChecked(cfg.enabled());
            allowLockedSwitch.setChecked(cfg.allowWhileLocked());
            doubleTapSwitch.setChecked(enhOpts.confirmMode() != XiaomiRearEnhancementPolicy.ConfirmMode.SINGLE_TAP);
            buttonBgSwitch.setChecked(cfg.showButtonBackground());
            buttonLabelSwitch.setChecked(enhOpts.showButtonLabels());
            autoCollapseSwitch.setChecked(enhOpts.autoCollapseAfterVerified());
            faceAuthSceneTabBar.select(enhOpts.faceAuthScene().ordinal(), false);
        } finally {
            syncingUi = false;
        }
        masterSubtitleView.setText(enhOpts.carrierMode().subtitle);
        carrierModeButton.setText("模式 · " + enhOpts.carrierMode().label);
        confirmModeButton.setText("防误触 · " + enhOpts.confirmMode().label);
        faceAuthHintView.setText(XiaomiRearEnhancementPolicy.formatFaceAuthStatusHint(
                enhOpts.faceAuthScene(), enhOpts.lockAuthMode(), cfg.allowWhileLocked()));
        lockAuthModeButton.setText("范围 · " + enhOpts.lockAuthMode().normalizedActiveScope().label);
        lockFaceAuthRow.setVisibility(enhOpts.faceAuthScene().isEnabled() ? View.VISIBLE : View.GONE);

        boolean showWakeBtn = enhOpts.carrierMode().usesDirectRearOverlay();
        boolean showSystemCardBtn = enhOpts.carrierMode().usesSystemAppCard();
        installSystemCardButton.setVisibility(showSystemCardBtn ? View.VISIBLE : View.GONE);
        installSystemCardButton.setText((systemCardRegistered ? "↻ " : "＋ ")
                + ctrl.systemAppCardButtonLabel() + "（主屏零常驻通知）");
        wakePresentationButton.setVisibility(showWakeBtn ? View.VISIBLE : View.GONE);
        boolean showAutoCollapse = showWakeBtn
                && enhOpts.wakePresentation() == XiaomiRearEnhancementPolicy.WakePresentation.SWIPE_UP_HANDLE;
        autoCollapseRow.setVisibility(showAutoCollapse ? View.VISIBLE : View.GONE);
        wakePresentationButton.setText(
                enhOpts.wakePresentation() == XiaomiRearEnhancementPolicy.WakePresentation.SWIPE_UP_HANDLE
                        ? "点亮呼出 · 底部上滑（类应用卡，不挡时钟与原生卡片）"
                        : "点亮呼出 · 点亮直显（点亮直接展开车控，可下滑收起）");
        doubleTapLabelView.setText(
                enhOpts.confirmMode() == XiaomiRearEnhancementPolicy.ConfirmMode.HIGH_RISK_ONLY
                        ? "双击防误触（当前：仅高风险动作双击）"
                        : "双击防误触（3.5 秒二次确认）");

        boolean day = activePalette == ThemeStyles.DAY;
        statusDotDrawable.setColor(cfg.enabled()
                ? (day ? 0xFF0F766E : 0xFF2DD4BF)
                : (day ? 0xFF94A3B8 : 0xFF64748B));

        if (env.hasHardwareRearDisplay()) {
            hardwareBadgeView.setText("已识别背屏 #" + env.rearDisplayId());
            hardwareBadgeView.setBackground(ui.rounded(day ? 0x1F0F766E : 0x332DD4BF, 8));
            hardwareBadgeView.setTextColor(day ? 0xFF0F766E : 0xFF5EEAD4);
        } else {
            hardwareBadgeView.setText("预览模式");
            hardwareBadgeView.setBackground(ui.rounded(day ? 0x160D6EFD : 0x2E3B82F6, 8));
            hardwareBadgeView.setTextColor(day ? 0xFF084298 : 0xFF93C5FD);
        }

        bgStyleButton.setText("底色 · " + cfg.backgroundStyle().label);
        lensRingButton.setText("镜头环 · " + cfg.lensRingMode().label);
        XiaomiRearEnvironmentModel.EnvironmentOptions envOpts = ctrl.currentEnvironmentOptions();
        syncingUi = true;
        try {
            envInfoTabBar.select(envOpts.mode().ordinal(), false);
            envLunarSwitch.setChecked(envOpts.showLunar());
        } finally {
            syncingUi = false;
        }
        envLunarRow.setVisibility(envOpts.mode().isEnabled() ? View.VISIBLE : View.GONE);

        XiaomiRearEnvironmentModel.WeatherHealthDiagnosis wxDiag =
                ctrl.currentWeatherHealthDiagnosis(envOpts.mode());
        if (wxDiag != null && wxDiag.isVisible()) {
            PhoneUiKit.StatusTone tone;
            if (wxDiag.state() == XiaomiRearEnvironmentModel.WeatherHealthState.READY) {
                tone = PhoneUiKit.StatusTone.READY;
            } else if (wxDiag.state() == XiaomiRearEnvironmentModel.WeatherHealthState.NEEDS_LOCATION_PERMISSION) {
                tone = PhoneUiKit.StatusTone.WARNING;
            } else {
                tone = PhoneUiKit.StatusTone.INFO;
            }
            envWeatherHealthBanner.update(
                    tone,
                    wxDiag.summaryText(),
                    wxDiag.actionLabel(),
                    this::handleWeatherHealthBannerAction);
            envWeatherHealthBanner.root.setVisibility(View.VISIBLE);
        } else {
            envWeatherHealthBanner.root.setVisibility(View.GONE);
        }

        int switchableCount = ctrl.switchableVehicleCount();
        boolean multiSwitchable = switchableCount >= 2;
        List<PhoneCockpitCard.TileModel> resolvedSlots = XiaomiRearScreenModel.resolveDisplaySlotOptions(
                app.brand, cockpitModel, cfg.preferredSlotOptions(), multiSwitchable);
        for (int i = 0; i < slotButtons.size(); i++) {
            Button btn = slotButtons.get(i);
            PhoneCockpitCard.TileModel mappedTile = i < resolvedSlots.size() ? resolvedSlots.get(i) : null;
            btn.setText(XiaomiRearScreenModel.formatCompactSlotPillLabel(i, mappedTile));
            btn.setEnabled(mappedTile != null || multiSwitchable || (cockpitModel != null && !cockpitModel.readOnly()));
        }

        shizukuFallbackBannerActive = false;
        if (enhOpts.carrierMode().usesDirectRearOverlay()) {
            ShizukuJump.PrereqSnapshot shizukuSnap = app.actions == null
                    ? null : app.actions.jump.prereqSnapshot();
            boolean hostFailed = ctrl.peekOverlayController() != null
                    && ctrl.peekOverlayController().isDirectHostFailedForCurrentWake();
            if (ctrl.isDirectOverlayFallbackActive()) {
                String fallbackBanner = XiaomiRearEnhancementPolicy.formatDirectHostFallbackBanner(
                        shizukuSnap, hostFailed, systemCardRegistered);
                activeIssueAction = hostFailed
                        ? XiaomiRearDisplayHelper.IssueActionKind.OPEN_TROUBLESHOOTING_GUIDE
                        : XiaomiRearDisplayHelper.IssueActionKind.NONE;
                shizukuFallbackBannerActive = !hostFailed;
                issueBannerView.setText(fallbackBanner);
                issueBannerView.setVisibility(View.VISIBLE);
                envSummaryView.setText(systemCardRegistered
                        ? ("自动回退系统应用卡通道："
                                + env.systemCardSummaryLine(true, enhOpts.faceAuthScene(), enhOpts.lockAuthMode()))
                        : ("自动回退保底中（原生卡片）：" + env.summaryLine()));
            } else {
                issueBannerView.setVisibility(View.GONE);
                boolean hostParked = ctrl.peekOverlayController() != null
                        && ctrl.peekOverlayController().isHostParkedOnRearDisplay();
                String autoText = showAutoCollapse && enhOpts.autoCollapseAfterVerified() ? " · 自动收起✓" : "";
                envSummaryView.setText("无通知直显体检："
                        + (hostParked ? "副屏栈已预驻留 ✓" : "Shizuku 副屏宿主 ✓")
                        + " · 呼出 " + enhOpts.wakePresentation().label
                        + " · " + XiaomiRearEnhancementPolicy.formatFaceAuthSummaryChip(enhOpts.faceAuthScene(), enhOpts.lockAuthMode())
                        + autoText
                        + " · 省电 " + (env.batteryUnrestricted() ? "无限制✓" : "待设无限制"));
            }
        } else if (enhOpts.carrierMode().requiresOngoingNotification()) {
            String issueText = env.primaryIssueBanner(cfg.enabled(), shadeDismissed);
            activeIssueAction = env.primaryIssueAction(cfg.enabled(), shadeDismissed);
            if (!issueText.isEmpty()) {
                issueBannerView.setText(issueText);
                issueBannerView.setVisibility(View.VISIBLE);
            } else {
                issueBannerView.setVisibility(View.GONE);
            }
            envSummaryView.setText("澎湃环境体检：" + env.summaryLine());
        } else {
            String issueText = env.primarySystemCardIssueBanner(cfg.enabled(), systemCardRegistered);
            activeIssueAction = env.primarySystemCardIssueAction(cfg.enabled(), systemCardRegistered);
            if (!issueText.isEmpty()) {
                issueBannerView.setText(issueText);
                issueBannerView.setVisibility(View.VISIBLE);
            } else {
                issueBannerView.setVisibility(View.GONE);
            }
            envSummaryView.setText("运行体检："
                    + env.systemCardSummaryLine(systemCardRegistered, enhOpts.faceAuthScene(), enhOpts.lockAuthMode()));
        }
        boolean needsNotifFix = enhOpts.carrierMode().requiresOngoingNotification()
                && (!env.notificationsAllowed() || !env.channelReady() || Boolean.FALSE.equals(env.focusAllowed()));
        boolean needsKeepAliveFix = Boolean.FALSE.equals(env.autostartAllowed()) || !env.batteryUnrestricted();
        if (envFixRow.getChildCount() >= 1) {
            envFixRow.getChildAt(0).setVisibility(
                    enhOpts.carrierMode().requiresOngoingNotification() ? View.VISIBLE : View.GONE);
        }
        envFixRow.setVisibility((needsNotifFix || needsKeepAliveFix) ? View.VISIBLE : View.GONE);
        guideHelperRow.setVisibility(View.VISIBLE);

        Bitmap carBmp = cockpitModel != null && cockpitModel.showCarStage()
                ? ctrl.currentPreviewCarBitmap(cockpitModel.carMode())
                : null;
        int accent = ctrl.currentPreviewAccentColor(
                cockpitModel == null ? WearDialConfig.CarMode.AUTO : cockpitModel.carMode());
        Map<String, Bitmap> officialIcons = ctrl.currentPreviewOfficialControlIcons();
        boolean modelArmed = cockpitModel == null || (cockpitModel.armed() && !cockpitModel.readOnly());
        List<Bitmap> slotIconBitmaps = new ArrayList<>(XiaomiRearScreenModel.MAX_QUICK_SLOTS);
        for (int i = 0; i < XiaomiRearScreenModel.MAX_QUICK_SLOTS; i++) {
            PhoneCockpitCard.TileModel t = i < resolvedSlots.size() ? resolvedSlots.get(i) : null;
            if (t == null) {
                slotIconBitmaps.add(null);
            } else {
                XiaomiRearScreenModel.SlotVisualState st =
                        XiaomiRearScreenModel.resolveSlotVisualState(t, modelArmed, false);
                slotIconBitmaps.add(ctrl.renderSlotIconBitmap(t, officialIcons, st));
            }
        }
        XiaomiRearScreenModel.LensRingsSpec ringsSpec = ctrl.currentLensRingsSpec(cockpitModel, cfg.lensRingMode());
        XiaomiRearScreenModel.LensGeometry lensGeo = ctrl.currentLensGeometry(cfg.lensRingScale(), cfg.lensRingOffset());
        VehicleStatus rawReading = app.cockpitEffectiveReading(app.evaluateActiveAntiCrossover());
        mockupView.updatePreview(
                XiaomiRearScreenModel.formatRearSwitchableTitle(cockpitModel, switchableCount, false),
                XiaomiRearScreenModel.formatRearHeroLine(cockpitModel, rawReading),
                XiaomiRearScreenModel.formatRearSubtitle(cockpitModel, rawReading, "", ""),
                carBmp,
                cfg.backgroundStyle(),
                accent,
                resolvedSlots,
                slotIconBitmaps,
                modelArmed,
                cfg.showButtonBackground(),
                enhOpts.showButtonLabels(),
                multiSwitchable,
                lensGeo,
                ringsSpec,
                ctrl.currentEnvironmentDisplaySpec(cockpitModel));
    }

    private void handleWeatherHealthBannerAction() {
        if (lastApp == null || lastApp.xiaomiRearCard() == null) return;
        XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
        XiaomiRearEnvironmentModel.EnvironmentOptions envOpts = ctrl.currentEnvironmentOptions();
        XiaomiRearEnvironmentModel.WeatherHealthDiagnosis diag =
                ctrl.currentWeatherHealthDiagnosis(envOpts.mode());
        if (diag != null
                && diag.state() == XiaomiRearEnvironmentModel.WeatherHealthState.NEEDS_LOCATION_PERMISSION) {
            Context ctx = getContext();
            if (ctx instanceof Activity activity) {
                activity.requestPermissions(
                        new String[]{Manifest.permission.ACCESS_COARSE_LOCATION},
                        REAR_WEATHER_LOCATION_PERMISSION_REQUEST);
                return;
            }
        }
        ctrl.triggerWeatherRefreshNow();
        this.toast.accept("正在刷新实时天气…");
        postDelayed(this.onConfigMutated, 900L);
    }

    private void promptPreviewVehicleSwitch() {
        if (lastApp == null || lastApp.xiaomiRearCard() == null) return;
        XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
        VehicleIdentityAnchor.Evaluation eval = lastApp.evaluateActiveAntiCrossover();
        VehicleStatus reading = lastApp.cockpitEffectiveReading(eval);
        List<XiaomiRearScreenModel.RearSwitchableVehicle> switchable =
                ctrl.currentSwitchableVehicles(eval, reading);
        if (switchable.size() < 2) {
            return;
        }
        if (switchable.size() == 2) {
            XiaomiRearScreenModel.RearSwitchableVehicle next =
                    XiaomiRearScreenModel.resolveNextDirectSwitchTarget(switchable);
            if (next != null) {
                ctrl.executeRearVehicleSwitch(next.vehicleId());
                toast.accept("已切换当前座驾至「" + next.displayName() + "」");
                onConfigMutated.run();
            }
            return;
        }
        if (dialogs == null) return;
        String[] items = new String[switchable.size()];
        for (int i = 0; i < switchable.size(); i++) {
            XiaomiRearScreenModel.RearSwitchableVehicle v = switchable.get(i);
            String metric = v.compactMetric().isEmpty() ? "" : (" · " + v.compactMetric());
            items[i] = (v.active() ? "● " : "○ ") + v.displayName() + metric;
        }
        dialogs.builder()
                .setTitle("切换当前座驾（背屏同步联动）")
                .setItems(items, (d, which) -> {
                    XiaomiRearScreenModel.RearSwitchableVehicle picked = switchable.get(which);
                    if (picked != null && !picked.active()) {
                        ctrl.executeRearVehicleSwitch(picked.vehicleId());
                        toast.accept("已切换当前座驾至「" + picked.displayName() + "」");
                        onConfigMutated.run();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void promptSlotPicker(int slotIndex) {
        if (lastApp == null || lastApp.xiaomiRearCard() == null || dialogs == null) return;
        XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
        boolean multiSwitchable = ctrl.hasMultipleSwitchableVehicles();
        if (lastApp.brand != null && lastApp.brand.readOnly() && !multiSwitchable) return;
        List<XiaomiRearScreenModel.RearSlotOption> candidates = ctrl.selectableSlotOptionsForCurrentVehicle();
        if (candidates.isEmpty()) {
            toast.accept("当前小组件暂无可分配的车控按键");
            return;
        }
        Map<CarAction, BrandAdapter.Control> liveControls =
                lastApp.widgets == null ? java.util.Collections.emptyMap() : lastApp.widgets.resolve();
        String[] labels = new String[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            labels[i] = XiaomiRearScreenModel.resolveSlotOptionPickerLabel(
                    lastApp.brand, candidates.get(i), liveControls);
        }
        dialogs.builder()
                .setTitle("选择背屏快捷槽位 " + (slotIndex + 1))
                .setItems(labels, (d, which) -> {
                    XiaomiRearScreenModel.RearSlotOption picked = candidates.get(which);
                    PhoneCockpitCard.Model model = ctrl.compileCurrentCockpitModel();
                    List<PhoneCockpitCard.TileModel> current = XiaomiRearScreenModel.resolveDisplaySlotOptions(
                            lastApp.brand, model, ctrl.currentConfig().preferredSlotOptions(), multiSwitchable);
                    List<XiaomiRearScreenModel.RearSlotOption> nextOrder =
                            XiaomiRearScreenModel.assignSlotAtIndex(current, slotIndex, picked, candidates);
                    ctrl.setPreferredSlotOptions(nextOrder);
                    onConfigMutated.run();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    void pulseMasterSwitchHighlight() {
        if (masterRowView == null) return;
        if (masterHighlightAnimator != null) {
            masterHighlightAnimator.cancel();
        }
        int padH = ui.dp(8);
        int padV = ui.dp(6);
        masterRowView.setPadding(padH, padV, padH, padV);
        int mint = PhoneUiKit.foreground(PhoneUiKit.MINT, activePalette);
        ValueAnimator anim = ValueAnimator.ofFloat(1f, 0f);
        anim.setDuration(1200L);
        anim.addUpdateListener(a -> {
            float f = (Float) a.getAnimatedValue();
            int fillAlpha = Math.round(44f * f);
            int strokeAlpha = Math.round(170f * f);
            int fillColor = (fillAlpha << 24) | (mint & 0x00FFFFFF);
            int strokeColor = (strokeAlpha << 24) | (mint & 0x00FFFFFF);
            masterRowHighlightDrawable.setColor(fillColor);
            masterRowHighlightDrawable.setStroke(Math.max(1, ui.dp(1)), strokeColor);
            if (f <= 0.01f) {
                masterRowView.setPadding(0, 0, 0, 0);
                masterRowHighlightDrawable.setColor(Color.TRANSPARENT);
                masterRowHighlightDrawable.setStroke(0, Color.TRANSPARENT);
            }
        });
        masterHighlightAnimator = anim;
        anim.start();
    }

    private static final class RearDecoMockupView extends View {
        private static final Typeface BOLD_TYPEFACE = Typeface.create(Typeface.DEFAULT, Typeface.BOLD);
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Drawable refreshIcon;
        private final VerticalGradient activeSlotGradient = new VerticalGradient();
        private final VerticalGradient idleSlotGradient = new VerticalGradient();
        private int clockMinute = -1;
        private String clockText;
        private final RectF outerRect = new RectF();
        private final RectF clockPillRect = new RectF();
        private final RectF carDstRect = new RectF();
        private final RectF subtitleCycleHitRect = new RectF();
        private final RectF floatingEnvHitRect = new RectF();
        private final RectF iconDstRect = new RectF();
        private final RectF ringOvalRect = new RectF();
        private final RectF lensCutoutHitRect = new RectF();
        private final RectF refreshHitRect = new RectF();
        private final RectF titleSwitchHitRect = new RectF();
        private final RectF[] slotHitRects = {new RectF(), new RectF(), new RectF(), new RectF()};
        private final Matrix shaderMatrix = new Matrix();
        private final Consumer<Integer> onSlotTapped;
        private final Runnable onRefreshTapped;
        private final Runnable onLensAreaTapped;
        private final Runnable onTitleTapped;

        private String title = "口袋车控";
        private String hero = "-- km";
        private String subtitle = "轻点下方槽位可自定义背屏快捷键";
        private Bitmap carBitmap;
        private XiaomiRearScreenModel.BackgroundStyle bgStyle = XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW;
        private int accentColor = 0xFF0D6EFD;
        private List<PhoneCockpitCard.TileModel> slots = List.of();
        private List<Bitmap> slotIcons = List.of();
        private boolean modelArmed = true;
        private boolean showButtonBackground = true;
        private boolean showButtonLabels = false;
        private boolean multiVehicleSwitchable = false;
        private XiaomiRearScreenModel.LensGeometry lensGeo =
                XiaomiRearScreenModel.LensGeometry.baseline(
                        XiaomiRearScreenModel.LensRingScale.STANDARD,
                        XiaomiRearScreenModel.LensRingOffset.CENTER);
        private XiaomiRearScreenModel.LensRingsSpec ringsSpec = XiaomiRearScreenModel.LensRingsSpec.OFF;
        private XiaomiRearEnvironmentModel.EnvironmentDisplaySpec envSpec =
                XiaomiRearEnvironmentModel.EnvironmentDisplaySpec.HIDDEN;
        private int manualCarouselOffset;
        private long carouselBaseElapsedMs = SystemClock.elapsedRealtime();
        private boolean floatingEnvOpen;
        private boolean previewTickerArmed;
        private final Runnable previewCarouselTickRunnable = new Runnable() {
            @Override public void run() {
                previewTickerArmed = false;
                if (isAttachedToWindow()
                        && getWindowVisibility() == View.VISIBLE
                        && getVisibility() == View.VISIBLE
                        && envSpec != null
                        && envSpec.visible()) {
                    invalidate();
                    armPreviewTickerIfNeeded();
                }
            }
        };
        private final Runnable previewFloatingDismissRunnable = new Runnable() {
            @Override public void run() {
                if (floatingEnvOpen) {
                    floatingEnvOpen = false;
                    invalidate();
                }
            }
        };

        private XiaomiRearScreenModel.BackgroundStyle cachedBackdropStyle;
        private int cachedBackdropSeed;
        private Bitmap cachedBackdropBmp;
        private BitmapShader cachedBackdropShader;

        RearDecoMockupView(
                Context context,
                Consumer<Integer> onSlotTapped,
                Runnable onRefreshTapped,
                Runnable onLensAreaTapped,
                Runnable onTitleTapped) {
            super(context);
            Drawable icon = context.getDrawable(R.drawable.ic_rear_refresh);
            refreshIcon = icon == null ? null : icon.mutate();
            if (refreshIcon != null) {
                refreshIcon.setColorFilter(new PorterDuffColorFilter(0xE6FFFFFF, PorterDuff.Mode.SRC_IN));
            }
            this.onSlotTapped = onSlotTapped == null ? idx -> {} : onSlotTapped;
            this.onRefreshTapped = onRefreshTapped == null ? () -> {} : onRefreshTapped;
            this.onLensAreaTapped = onLensAreaTapped == null ? () -> {} : onLensAreaTapped;
            this.onTitleTapped = onTitleTapped == null ? () -> {} : onTitleTapped;
            setClickable(true);
            setContentDescription("小米 17/18 Pro 背屏卡片实时比例预览，轻点镜头切油电光环，轻点图标改背屏按键");
        }

        void updatePreview(
                String title,
                String hero,
                String subtitle,
                Bitmap carBitmap,
                XiaomiRearScreenModel.BackgroundStyle bgStyle,
                int accentColor,
                List<PhoneCockpitCard.TileModel> slots,
                List<Bitmap> slotIcons,
                boolean modelArmed,
                boolean showButtonBackground,
                boolean showButtonLabels,
                boolean multiVehicleSwitchable,
                XiaomiRearScreenModel.LensGeometry lensGeo,
                XiaomiRearScreenModel.LensRingsSpec ringsSpec,
                XiaomiRearEnvironmentModel.EnvironmentDisplaySpec envSpec) {
            this.title = title == null ? "" : title;
            this.hero = hero == null ? "--" : hero;
            this.subtitle = subtitle == null ? "" : subtitle;
            this.carBitmap = carBitmap;
            this.bgStyle = bgStyle == null ? XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW : bgStyle;
            this.accentColor = accentColor;
            this.slots = slots == null ? List.of() : slots;
            this.slotIcons = slotIcons == null ? List.of() : slotIcons;
            this.modelArmed = modelArmed;
            this.showButtonBackground = showButtonBackground;
            this.showButtonLabels = showButtonLabels;
            this.multiVehicleSwitchable = multiVehicleSwitchable;
            this.lensGeo = lensGeo == null
                    ? XiaomiRearScreenModel.LensGeometry.baseline(
                            XiaomiRearScreenModel.LensRingScale.STANDARD,
                            XiaomiRearScreenModel.LensRingOffset.CENTER)
                    : lensGeo;
            this.ringsSpec = ringsSpec == null ? XiaomiRearScreenModel.LensRingsSpec.OFF : ringsSpec;
            this.envSpec = envSpec == null ? XiaomiRearEnvironmentModel.EnvironmentDisplaySpec.HIDDEN : envSpec;
            if (!this.envSpec.visible()) {
                this.floatingEnvOpen = false;
                removeCallbacks(previewFloatingDismissRunnable);
            }
            armPreviewTickerIfNeeded();
            invalidate();
        }

        private void armPreviewTickerIfNeeded() {
            if (!isAttachedToWindow()
                    || getWindowVisibility() != View.VISIBLE
                    || getVisibility() != View.VISIBLE
                    || envSpec == null
                    || !envSpec.visible()) {
                removeCallbacks(previewCarouselTickRunnable);
                previewTickerArmed = false;
                return;
            }
            if (!previewTickerArmed) {
                previewTickerArmed = true;
                postDelayed(previewCarouselTickRunnable, XiaomiRearEnvironmentModel.CAROUSEL_ROTATION_INTERVAL_MS);
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            carouselBaseElapsedMs = SystemClock.elapsedRealtime();
            armPreviewTickerIfNeeded();
        }

        @Override
        protected void onDetachedFromWindow() {
            removeCallbacks(previewCarouselTickRunnable);
            removeCallbacks(previewFloatingDismissRunnable);
            previewTickerArmed = false;
            floatingEnvOpen = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility == View.VISIBLE) {
                armPreviewTickerIfNeeded();
            } else {
                removeCallbacks(previewCarouselTickRunnable);
                removeCallbacks(previewFloatingDismissRunnable);
                previewTickerArmed = false;
                floatingEnvOpen = false;
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec);
            float hwAspect = (lensGeo != null && lensGeo.displayAspect() > 0.5f)
                    ? lensGeo.displayAspect()
                    : XiaomiRearScreenModel.DEFAULT_REAR_DISPLAY_ASPECT;
            int targetH = Math.max(1, Math.round(w / hwAspect));
            setMeasuredDimension(w, targetH);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                float x = event.getX();
                float y = event.getY();
                if (floatingEnvOpen && !floatingEnvHitRect.isEmpty() && floatingEnvHitRect.contains(x, y)) {
                    performClick();
                    floatingEnvOpen = false;
                    removeCallbacks(previewFloatingDismissRunnable);
                    invalidate();
                    return true;
                }
                if (envSpec != null && envSpec.visible()
                        && !clockPillRect.isEmpty() && clockPillRect.contains(x, y)) {
                    performClick();
                    floatingEnvOpen = !floatingEnvOpen;
                    removeCallbacks(previewFloatingDismissRunnable);
                    if (floatingEnvOpen) {
                        postDelayed(previewFloatingDismissRunnable, XiaomiRearEnvironmentModel.FLOATING_DETAIL_DURATION_MS);
                    }
                    invalidate();
                    return true;
                }
                if (multiVehicleSwitchable && !titleSwitchHitRect.isEmpty() && titleSwitchHitRect.contains(x, y)) {
                    performClick();
                    onTitleTapped.run();
                    return true;
                }
                if (!refreshHitRect.isEmpty() && refreshHitRect.contains(x, y)) {
                    performClick();
                    onRefreshTapped.run();
                    return true;
                }
                if (!subtitleCycleHitRect.isEmpty() && subtitleCycleHitRect.contains(x, y)) {
                    performClick();
                    manualCarouselOffset++;
                    carouselBaseElapsedMs = SystemClock.elapsedRealtime();
                    removeCallbacks(previewCarouselTickRunnable);
                    previewTickerArmed = false;
                    armPreviewTickerIfNeeded();
                    invalidate();
                    return true;
                }
                for (int i = 0; i < slotHitRects.length; i++) {
                    if (!slotHitRects[i].isEmpty() && slotHitRects[i].contains(x, y)) {
                        performClick();
                        onSlotTapped.accept(i);
                        return true;
                    }
                }
                if (!lensCutoutHitRect.isEmpty() && lensCutoutHitRect.contains(x, y)) {
                    performClick();
                    onLensAreaTapped.run();
                    return true;
                }
            }
            return super.onTouchEvent(event);
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }

        private boolean hasTitle() {
            return title != null && !title.isEmpty();
        }

        private Bitmap ensureBackdropBitmap() {
            int seed = bgStyle == XiaomiRearScreenModel.BackgroundStyle.CAR_PALETTE ? accentColor : 0xFF0D6EFD;
            if (cachedBackdropBmp != null && !cachedBackdropBmp.isRecycled()
                    && cachedBackdropStyle == bgStyle && cachedBackdropSeed == seed) {
                return cachedBackdropBmp;
            }
            cachedBackdropBmp = XiaomiRearCardController.renderRearBackdropBitmap(
                    XiaomiRearScreenModel.BG_FRAME_W_PX,
                    XiaomiRearScreenModel.BG_FRAME_H_PX,
                    bgStyle,
                    seed);
            cachedBackdropShader = cachedBackdropBmp == null || cachedBackdropBmp.isRecycled() ? null
                    : new BitmapShader(cachedBackdropBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            cachedBackdropStyle = bgStyle;
            cachedBackdropSeed = seed;
            return cachedBackdropBmp;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;
            float d = getResources().getDisplayMetrics().density;

            float corner = 20f * d;
            outerRect.set(0.5f * d, 0.5f * d, w - 0.5f * d, h - 0.5f * d);
            float ow = outerRect.width();
            float oh = outerRect.height();

            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF070C14);
            paint.setAlpha(255);
            canvas.drawRoundRect(outerRect, corner, corner, paint);

            Bitmap backdrop = ensureBackdropBitmap();
            if (backdrop != null && !backdrop.isRecycled()) {
                shaderMatrix.reset();
                shaderMatrix.setScale(ow / backdrop.getWidth(), oh / backdrop.getHeight());
                shaderMatrix.postTranslate(outerRect.left, outerRect.top);
                cachedBackdropShader.setLocalMatrix(shaderMatrix);
                paint.setColor(0xFFFFFFFF);
                paint.setAlpha(255);
                paint.setShader(cachedBackdropShader);
                canvas.drawRoundRect(outerRect, corner, corner, paint);
                paint.setShader(null);
            }

            float cutoutRight = outerRect.left + ow
                    * (XiaomiRearScreenModel.REAR_CUTOUT_LEFT_DP / XiaomiRearScreenModel.REAR_TOTAL_WIDTH_DP);
            lensCutoutHitRect.set(outerRect.left, outerRect.top, cutoutRight, outerRect.bottom);

            float topCx = outerRect.left + ow * lensGeo.topCxRatio();
            float topCy = outerRect.top + oh * lensGeo.topCyRatio();
            float botCx = outerRect.left + ow * lensGeo.botCxRatio();
            float botCy = outerRect.top + oh * lensGeo.botCyRatio();
            float ringR = oh * lensGeo.ringRadiusHeightRatio();
            float physicalLensR = ringR * 0.935f;
            float ringStroke = Math.max(2.2f * d, oh * 0.0142f);

            drawCameraLens(canvas, topCx, topCy, physicalLensR, d);
            drawCameraLens(canvas, botCx, botCy, physicalLensR, d);

            if (ringsSpec != null && ringsSpec.isVisible()) {
                XiaomiRearCardController.drawLensRingOnCanvas(
                        canvas, paint, ringOvalRect, topCx, topCy, ringR, ringStroke, ringsSpec.topRing(), false);
                XiaomiRearCardController.drawLensRingOnCanvas(
                        canvas, paint, ringOvalRect, botCx, botCy, ringR, ringStroke, ringsSpec.bottomRing(), false);
            }

            // Right 242/347 Safe Car Control Area
            float pad = 10.5f * d;
            float safeLeft = cutoutRight + pad;
            float safeRight = outerRect.right - pad;
            float safeTop = outerRect.top + 9.5f * d;
            float safeBottom = outerRect.bottom - 9f * d;
            float btnH = Math.min(37f * d, h * 0.228f);
            float btnTop = safeBottom - btnH;

            float previewSafeW = Math.max(60f * d, safeRight - safeLeft);
            boolean inlineClockWx = XiaomiRearEnvironmentRenderer.shouldShowInlineWeatherInClockPill(
                    envSpec, previewSafeW, title, hero, d);
            float clockW = XiaomiRearEnvironmentRenderer.recommendClockPillWidth(
                    envSpec, previewSafeW, title, hero, 38f * d, d);
            float clockH = 15.5f * d;
            float clockTop = safeTop + (hasTitle() ? 7.5f * d : 1.5f * d);
            clockPillRect.set(safeRight - clockW, clockTop, safeRight, clockTop + clockH);
            LocalTime now = LocalTime.now();
            int minute = now.toSecondOfDay() / 60;
            if (minute != clockMinute) {
                clockText = now.format(CLOCK_FMT);
                clockMinute = minute;
            }
            XiaomiRearEnvironmentRenderer.drawLinkedClockPill(
                    canvas, paint, textPaint, clockPillRect, clockText, envSpec,
                    inlineClockWx, clockW, floatingEnvOpen ? 0x46FFFFFF : 0x36FFFFFF, d);

            boolean hasTitle = hasTitle();

            carDstRect.setEmpty();
            float stageBottom = btnTop - 3.5f * d;
            if (carBitmap != null && !carBitmap.isRecycled()) {
                float stageTop = safeTop + (hasTitle ? 38f * d : 26f * d);
                float maxCarW = (safeRight - safeLeft)
                        * XiaomiRearEnvironmentRenderer.recommendedMaxCarWidthRatio(envSpec);
                float maxCarH = Math.max(30f * d, stageBottom - stageTop);
                float scale = Math.min(maxCarW / carBitmap.getWidth(), maxCarH / carBitmap.getHeight());
                float cw = carBitmap.getWidth() * scale;
                float ch = carBitmap.getHeight() * scale;
                carDstRect.set(safeRight - cw, stageBottom - ch, safeRight, stageBottom);
                bmpPaint.setAlpha(255);
                canvas.drawBitmap(carBitmap, null, carDstRect, bmpPaint);
            }

            float clockSafeW = Math.max(40f * d, clockPillRect.left - safeLeft - 6f * d);
            float fullAvailW = Math.max(60f * d, safeRight - safeLeft);

            titleSwitchHitRect.setEmpty();
            float heroBaselineY;
            float subBaselineY;
            if (hasTitle) {
                textPaint.setTypeface(BOLD_TYPEFACE);
                textPaint.setTextSize(11.2f * d);
                String drawnTitle = ellipsize(title, textPaint, clockSafeW);
                if (multiVehicleSwitchable) {
                    float pillW = Math.min(clockSafeW, textPaint.measureText(drawnTitle) + 9f * d);
                    RectF titlePill = new RectF(
                            safeLeft - 2.5f * d,
                            safeTop - 1.5f * d,
                            safeLeft + pillW - 2.5f * d,
                            safeTop + 15.0f * d);
                    paint.setShader(null);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(0x20FFFFFF);
                    canvas.drawRoundRect(titlePill, 8f * d, 8f * d, paint);
                    textPaint.setColor(0xEEFFFFFF);
                    canvas.drawText(drawnTitle, safeLeft + 2.0f * d, safeTop + 11.2f * d, textPaint);
                    titleSwitchHitRect.set(
                            safeLeft - 4f * d,
                            safeTop - 4f * d,
                            Math.min(safeLeft + clockSafeW, titlePill.right + 5f * d),
                            safeTop + 18f * d);
                } else {
                    textPaint.setColor(0xCCFFFFFF);
                    canvas.drawText(drawnTitle, safeLeft, safeTop + 11.2f * d, textPaint);
                }
                heroBaselineY = safeTop + 30.5f * d;
                subBaselineY = safeTop + 45f * d;
            } else {
                heroBaselineY = safeTop + 17.5f * d;
                subBaselineY = safeTop + 33f * d;
            }

            drawAutoSizedText(
                    canvas, hero, safeLeft, heroBaselineY,
                    clockSafeW,
                    16.2f * d, 10.5f * d, true, 0xFFFFFFFF);

            float refreshR = 8.8f * d;
            float subMaxW = Math.max(48f * d, fullAvailW - refreshR * 2f - 8f * d);
            boolean previewCarouselLocked = !modelArmed;
            List<XiaomiRearEnvironmentModel.CarouselFrame> previewFrames =
                    XiaomiRearEnvironmentModel.buildTopCarouselFrames(
                            subtitle, envSpec, LocalDate.now(), previewCarouselLocked, 0xB8FFFFFF);
            long previewElapsed = Math.max(0L, SystemClock.elapsedRealtime() - carouselBaseElapsedMs);
            XiaomiRearEnvironmentModel.CarouselFrame activePreviewFrame =
                    XiaomiRearEnvironmentModel.selectCarouselFrame(
                            previewFrames, previewElapsed, manualCarouselOffset);
            float subDrawnW = XiaomiRearEnvironmentRenderer.drawCarouselSubtitleLine(
                    canvas, paint, textPaint, activePreviewFrame, safeLeft, subBaselineY,
                    subMaxW, 10f * d, 8.5f * d, false, 0xB8FFFFFF, d);

            float refCx = Math.min(safeRight - refreshR, safeLeft + subDrawnW + 5.5f * d + refreshR);
            float refCy = subBaselineY - 3.4f * d;
            refreshHitRect.set(refCx - refreshR - 4f * d, refCy - refreshR - 4f * d,
                    refCx + refreshR + 4f * d, refCy + refreshR + 4f * d);
            subtitleCycleHitRect.setEmpty();
            if (previewFrames.size() > 1) {
                float cycleRight = Math.max(safeLeft + 28f * d, refreshHitRect.left - 1f * d);
                subtitleCycleHitRect.set(safeLeft - 2f * d, subBaselineY - 13f * d, cycleRight, subBaselineY + 5f * d);
                armPreviewTickerIfNeeded();
            }
            if (showButtonBackground) {
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x24FFFFFF);
                canvas.drawCircle(refCx, refCy, refreshR, paint);
            }

            if (refreshIcon != null) {
                int half = Math.round(5.6f * d);
                int cx = Math.round(refCx);
                int cy = Math.round(refCy);
                refreshIcon.setBounds(cx - half, cy - half, cx + half, cy + half);
                refreshIcon.draw(canvas);
            }

            floatingEnvHitRect.setEmpty();
            if (floatingEnvOpen && envSpec != null && envSpec.visible()) {
                XiaomiRearEnvironmentRenderer.drawFloatingEnvDetailBanner(
                        canvas, paint, textPaint, floatingEnvHitRect, envSpec,
                        safeLeft, subBaselineY + 6.0f * d, fullAvailW, d);
            }

            for (RectF r : slotHitRects) r.setEmpty();
            int slotCount = XiaomiRearScreenModel.MAX_QUICK_SLOTS;
            float gap = 5.2f * d;
            float slotW = ((safeRight - safeLeft) - gap * (slotCount - 1)) / slotCount;
            float btnRadius = 13.5f * d;

            for (int i = 0; i < slotCount; i++) {
                float l = safeLeft + i * (slotW + gap);
                slotHitRects[i].set(l, btnTop, l + slotW, safeBottom);
                PhoneCockpitCard.TileModel tile = i < slots.size() ? slots.get(i) : null;
                XiaomiRearScreenModel.SlotVisualState state =
                        XiaomiRearScreenModel.resolveSlotVisualState(tile, modelArmed, false);

                if (showButtonBackground) {
                    paint.setShader(null);
                    paint.setStyle(Paint.Style.FILL);
                    if (state == XiaomiRearScreenModel.SlotVisualState.DISABLED) {
                        paint.setColor(0x12FFFFFF);
                    } else {
                        paint.setColor(Color.WHITE);
                        paint.setShader(state == XiaomiRearScreenModel.SlotVisualState.ACTIVE
                                ? activeSlotGradient.forSpan(btnTop, safeBottom, 0xEC2B86FF, 0xD9105BE0)
                                : idleSlotGradient.forSpan(btnTop, safeBottom, 0x29FFFFFF, 0x1BFFFFFF));
                    }
                    canvas.drawRoundRect(slotHitRects[i], btnRadius, btnRadius, paint);
                    paint.setShader(null);
                }

                if (state == XiaomiRearScreenModel.SlotVisualState.ACTIVE) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(0xFF6EE7B7);
                    canvas.drawCircle(slotHitRects[i].right - 5.5f * d, slotHitRects[i].top + 5.5f * d, 2.0f * d, paint);
                }

                Bitmap slotIcon = i < slotIcons.size() ? slotIcons.get(i) : null;
                if (slotIcon != null && !slotIcon.isRecycled()) {
                    float iconSide = showButtonLabels
                            ? Math.min(27.5f * d, btnH * 0.78f)
                            : Math.min(19.5f * d, btnH * 0.54f);
                    float ix = slotHitRects[i].centerX() - iconSide * 0.5f;
                    float iy = slotHitRects[i].centerY() - iconSide * 0.5f;
                    iconDstRect.set(ix, iy, ix + iconSide, iy + iconSide);
                    bmpPaint.setAlpha(255);
                    canvas.drawBitmap(slotIcon, null, iconDstRect, bmpPaint);
                } else {
                    drawCenteredAutoText(
                            canvas, "+", slotHitRects[i].centerX(),
                            slotHitRects[i].centerY() + 4f * d, slotW - 4f * d, 13f * d, 10f * d, 0x66FFFFFF);
                }
            }
        }

        private float drawAutoSizedText(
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
            textPaint.setTypeface(bold ? BOLD_TYPEFACE : Typeface.DEFAULT);
            textPaint.setColor(color);
            float size = maxSizePx;
            textPaint.setTextSize(size);
            while (size > minSizePx && textPaint.measureText(text) > maxWidth) {
                size -= 0.75f;
                textPaint.setTextSize(Math.max(minSizePx, size));
            }
            String drawn = ellipsize(text, textPaint, maxWidth);
            canvas.drawText(drawn, x, baselineY, textPaint);
            return textPaint.measureText(drawn);
        }

        private void drawCenteredAutoText(
                Canvas canvas,
                String text,
                float centerX,
                float baselineY,
                float maxWidth,
                float maxSizePx,
                float minSizePx,
                int color) {
            if (text == null || text.isEmpty()) return;
            textPaint.setTypeface(BOLD_TYPEFACE);
            textPaint.setColor(color);
            float size = maxSizePx;
            textPaint.setTextSize(size);
            while (size > minSizePx && textPaint.measureText(text) > maxWidth) {
                size -= 0.5f;
                textPaint.setTextSize(Math.max(minSizePx, size));
            }
            String clipped = ellipsize(text, textPaint, maxWidth);
            float tw = textPaint.measureText(clipped);
            canvas.drawText(clipped, centerX - tw * 0.5f, baselineY, textPaint);
        }

        private void drawCameraLens(Canvas canvas, float cx, float cy, float r, float d) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF06090F);
            canvas.drawCircle(cx, cy, r, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.2f * d);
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

        private static String ellipsize(String text, TextPaint paint, float maxWidth) {
            if (text == null || text.isEmpty() || maxWidth <= 0f) return "";
            if (paint.measureText(text) <= maxWidth) return text;
            CharSequence clipped = TextUtils.ellipsize(text, paint, maxWidth,
                    TextUtils.TruncateAt.END);
            return clipped.toString();
        }
    }
}
