package com.otrong.carcontrol.phone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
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
 * <p>Provides a true-proportion (347:212) Xiaomi 17/18 Pro rear-glass Deco live mockup with left
 * 105dp dual-lens camera island clearance, enlarged vehicle showcase, official widget control icons
 * &amp; active states, inline tap-to-assign 3 quick-action slots, double-tap anti-mistouch guard,
 * background style selector, proactive Xiaomi 17 Pro / HyperOS blocker alert strip, and 1-tap
 * system rear-screen settings &amp; troubleshooting checklist.
 */
final class XiaomiRearStagePageView extends LinearLayout {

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
    private final Switch masterSwitch;
    private final Switch doubleTapSwitch;
    private final Button bgStyleButton;
    private final List<Button> slotButtons = new ArrayList<>(3);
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
        cardSurfaceDrawable.setCornerRadius(ui.dp(22));
        setBackground(cardSurfaceDrawable);

        // 1. Top Header Row (status dot + title + hardware badge + studio button)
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
        mockupView = new RearDecoMockupView(context, this::promptSlotPicker);
        LayoutParams mockupLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        mockupLp.topMargin = ui.dp(10);
        addView(mockupView, mockupLp);

        // 3. Master Switch Row
        LinearLayout masterRow = ui.row();
        masterRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout masterLabels = ui.column();
        masterLabels.addView(ui.text("常驻背屏车控卡", 14, PhoneUiKit.INK, true));
        masterLabels.addView(ui.text("联动原生背屏卡片与息屏显示，锁屏反扣即可查看车况与控车", 11, PhoneUiKit.MUTED, false));
        masterRow.addView(masterLabels, new LayoutParams(0, -2, 1f));

        masterSwitch = ui.styledSwitch("常驻背屏车控卡");
        masterSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (syncingUi || lastApp == null || lastApp.xiaomiRearCard() == null) return;
            XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
            ctrl.setEnabled(checked);
            this.onConfigMutated.run();
            if (checked) {
                XiaomiRearDisplayHelper.EnvironmentHealth env = ctrl.displayHelper().inspectEnvironment();
                if (!env.notificationsAllowed()) {
                    this.toast.accept("请先允许通知权限以投递背屏车控卡片");
                    XiaomiRearDisplayHelper.openNotificationSettings(getContext());
                } else if (env.hasDetectedRearBlocker()
                        || ((env.isXiaomiDevice() || env.hasHardwareRearDisplay())
                                && !XiaomiRearScreenModel.hasShownSetupGuideOnce(ctrl.prefs()))) {
                    XiaomiRearScreenModel.saveSetupGuideShownOnce(ctrl.prefs(), true);
                    openTroubleshootingGuide();
                }
            }
        });
        masterRow.addView(masterSwitch, new LayoutParams(-2, -2));
        LayoutParams masterLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        masterLp.topMargin = ui.dp(11);
        addView(masterRow, masterLp);

        // 4. Double-Tap Anti-Mistouch + Background Style Selector Row (single-line, zero wrap)
        LinearLayout safetyRow = ui.row();
        safetyRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView dtLabel = ui.text("双击防误触（3.5 秒二次确认）", 12, PhoneUiKit.INK, false);
        dtLabel.setSingleLine(true);
        dtLabel.setEllipsize(TextUtils.TruncateAt.END);
        safetyRow.addView(dtLabel, new LayoutParams(0, -2, 1f));

        doubleTapSwitch = ui.styledSwitch("双击防误触");
        doubleTapSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (syncingUi || lastApp == null || lastApp.xiaomiRearCard() == null) return;
            lastApp.xiaomiRearCard().setDoubleTapConfirm(checked);
            this.onConfigMutated.run();
        });
        safetyRow.addView(doubleTapSwitch, new LayoutParams(-2, -2));

        bgStyleButton = ui.button("风格 · 澎湃流光", () -> {
            if (lastApp == null || lastApp.xiaomiRearCard() == null) return;
            XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
            XiaomiRearScreenModel.BackgroundStyle next = ctrl.currentConfig().backgroundStyle().next();
            ctrl.setBackgroundStyle(next);
            this.onConfigMutated.run();
        });
        bgStyleButton.setTextSize(11.5f);
        bgStyleButton.setMinHeight(ui.dp(30));
        bgStyleButton.setMinimumHeight(ui.dp(30));
        bgStyleButton.setPadding(ui.dp(10), ui.dp(2), ui.dp(10), ui.dp(2));
        LayoutParams bgBtnLp = new LayoutParams(-2, ui.dp(30));
        bgBtnLp.setMarginStart(ui.dp(8));
        safetyRow.addView(bgStyleButton, bgBtnLp);

        LayoutParams safetyLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        safetyLp.topMargin = ui.dp(7);
        addView(safetyRow, safetyLp);

        // 5. 3-Slot Quick Action Assignment Pills
        LinearLayout slotsRow = ui.row();
        slotsRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < XiaomiRearScreenModel.MAX_QUICK_SLOTS; i++) {
            final int slotIdx = i;
            Button pill = ui.button("槽位 " + (i + 1), () -> promptSlotPicker(slotIdx));
            pill.setTextSize(11.5f);
            pill.setSingleLine(true);
            pill.setEllipsize(TextUtils.TruncateAt.END);
            pill.setMinHeight(ui.dp(32));
            pill.setMinimumHeight(ui.dp(32));
            pill.setPadding(ui.dp(6), ui.dp(2), ui.dp(6), ui.dp(2));
            LayoutParams lp = new LayoutParams(0, ui.dp(32), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            slotsRow.addView(pill, lp);
            slotButtons.add(pill);
        }
        LayoutParams slotsLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        slotsLp.topMargin = ui.dp(8);
        addView(slotsRow, slotsLp);

        // 6. Contextual Blocker / 17 Pro Alert Strip (tappable)
        issueBannerDrawable.setCornerRadius(ui.dp(10));
        issueBannerView = ui.text("", 12, 0xFFF59E0B, true);
        issueBannerView.setPadding(ui.dp(10), ui.dp(7), ui.dp(10), ui.dp(7));
        issueBannerView.setBackground(issueBannerDrawable);
        issueBannerView.setClickable(true);
        issueBannerView.setFocusable(true);
        issueBannerView.setOnClickListener(v -> handleIssueBannerTap());
        issueBannerView.setVisibility(View.GONE);
        LayoutParams issueLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        issueLp.topMargin = ui.dp(8);
        addView(issueBannerView, issueLp);

        // 7. HyperOS Environment Health Summary + Quick Fix Shortcuts + Always-Available Troubleshooting Bar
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
        Button sysRearBtn = compactEnvButton("系统背屏设置", () ->
                XiaomiRearDisplayHelper.openSubScreenSettings(getContext(), this.toast));
        Button repostBtn = compactEnvButton("重推卡片", this::triggerManualRepost);
        Button guideBtn = compactEnvButton("只显示时钟？排查 ›", this::openTroubleshootingGuide);
        guideHelperRow.addView(sysRearBtn, new LayoutParams(0, ui.dp(28), 1f));
        LayoutParams rpLp = new LayoutParams(0, ui.dp(28), 0.78f);
        rpLp.setMarginStart(ui.dp(6));
        guideHelperRow.addView(repostBtn, rpLp);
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

    private void triggerManualRepost() {
        if (lastApp == null || lastApp.xiaomiRearCard() == null) return;
        XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
        if (!ctrl.isEnabled()) {
            ctrl.setEnabled(true);
        } else {
            ctrl.forceRepostNow();
        }
        onConfigMutated.run();
        toast.accept("已重新推送背屏车控卡，请按电源键锁屏后反扣手机查看");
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

    private void handleIssueBannerTap() {
        switch (activeIssueAction) {
            case REPOST_CARD -> triggerManualRepost();
            case OPEN_APP_NOTIFICATIONS -> XiaomiRearDisplayHelper.openNotificationSettings(getContext());
            case OPEN_CHANNEL_SETTINGS -> XiaomiRearDisplayHelper.openRearChannelSettings(getContext(), toast);
            case OPEN_SUBSCREEN_SETTINGS -> XiaomiRearDisplayHelper.openSubScreenSettings(getContext(), toast);
            case OPEN_TROUBLESHOOTING_GUIDE, NONE -> openTroubleshootingGuide();
        }
    }

    private void applyPalette(ThemeStyles.Palette palette) {
        boolean day = palette == ThemeStyles.DAY;
        cardSurfaceDrawable.setColor(day ? 0xFFF7FAFF : 0xFF121A26);
        cardSurfaceDrawable.setStroke(ui.dp(1), day ? 0x180F2538 : 0x22FFFFFF);
        issueBannerDrawable.setColor(day ? 0x1CD97706 : 0x2EF59E0B);
        issueBannerDrawable.setStroke(ui.dp(1), day ? 0x45D97706 : 0x55FBBF24);
        issueBannerView.setTextColor(day ? 0xFF92400E : 0xFFFDE68A);
        mockupView.invalidate();
    }

    void render(GarageApp app, PhoneCockpitCard.Model cockpitModel) {
        this.lastApp = app;
        if (app == null || app.xiaomiRearCard() == null) return;
        XiaomiRearCardController ctrl = app.xiaomiRearCard();
        XiaomiRearScreenModel.Config cfg = ctrl.currentConfig();
        XiaomiRearDisplayHelper.EnvironmentHealth env = ctrl.displayHelper().inspectEnvironment();
        boolean shadeDismissed = ctrl.isShadeDismissedWhileEnabled();

        syncingUi = true;
        try {
            masterSwitch.setChecked(cfg.enabled());
            doubleTapSwitch.setChecked(cfg.doubleTapConfirm());
        } finally {
            syncingUi = false;
        }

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

        bgStyleButton.setText("风格 · " + cfg.backgroundStyle().label);

        List<PhoneCockpitCard.TileModel> resolvedSlots = XiaomiRearScreenModel.resolveDisplaySlots(
                app.brand, cockpitModel, cfg.preferredSlots());
        for (int i = 0; i < slotButtons.size(); i++) {
            Button btn = slotButtons.get(i);
            if (i < resolvedSlots.size()) {
                btn.setText("槽" + (i + 1) + " · " + XiaomiRearScreenModel.formatSlotAssignmentTitle(resolvedSlots.get(i)));
                btn.setEnabled(true);
            } else {
                btn.setText("槽" + (i + 1) + " · 未映射");
                btn.setEnabled(cockpitModel != null && !cockpitModel.readOnly());
            }
        }

        String issueText = env.primaryIssueBanner(cfg.enabled(), shadeDismissed);
        activeIssueAction = env.primaryIssueAction(cfg.enabled(), shadeDismissed);
        if (!issueText.isEmpty()) {
            issueBannerView.setText(issueText);
            issueBannerView.setVisibility(View.VISIBLE);
        } else {
            issueBannerView.setVisibility(View.GONE);
        }

        envSummaryView.setText("澎湃环境体检：" + env.summaryLine());
        boolean needsPermissionFixRow = !env.notificationsAllowed()
                || !env.channelReady()
                || Boolean.FALSE.equals(env.focusAllowed())
                || Boolean.FALSE.equals(env.autostartAllowed())
                || !env.batteryUnrestricted();
        envFixRow.setVisibility(needsPermissionFixRow ? View.VISIBLE : View.GONE);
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
        mockupView.updatePreview(
                XiaomiRearScreenModel.formatRearTitle(cockpitModel),
                XiaomiRearScreenModel.formatRearHeroLine(cockpitModel),
                XiaomiRearScreenModel.formatRearSubtitle(cockpitModel, "", ""),
                carBmp,
                cfg.backgroundStyle(),
                accent,
                resolvedSlots,
                slotIconBitmaps,
                modelArmed);
    }

    private void promptSlotPicker(int slotIndex) {
        if (lastApp == null || lastApp.xiaomiRearCard() == null || dialogs == null) return;
        XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
        List<CarAction> candidates = ctrl.selectableActionsForCurrentVehicle();
        if (candidates.isEmpty()) {
            toast.accept("当前小组件暂无可分配的车控按键");
            return;
        }
        java.util.Map<CarAction, BrandAdapter.Control> liveControls =
                lastApp.widgets == null ? java.util.Collections.emptyMap() : lastApp.widgets.resolve();
        String[] labels = new String[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            CarAction a = candidates.get(i);
            labels[i] = WearDialStudioModel.resolveBaseActionLabel(lastApp.brand, a, liveControls);
        }
        dialogs.builder()
                .setTitle("选择背屏快捷槽位 " + (slotIndex + 1))
                .setItems(labels, (d, which) -> {
                    CarAction picked = candidates.get(which);
                    PhoneCockpitCard.Model model = ctrl.compileCurrentCockpitModel();
                    List<PhoneCockpitCard.TileModel> current = XiaomiRearScreenModel.resolveDisplaySlots(
                            lastApp.brand, model, ctrl.currentConfig().preferredSlots());
                    List<CarAction> nextOrder = new ArrayList<>();
                    for (int i = 0; i < XiaomiRearScreenModel.MAX_QUICK_SLOTS; i++) {
                        if (i == slotIndex) {
                            nextOrder.add(picked);
                        } else if (i < current.size() && current.get(i).slotAction() != picked) {
                            nextOrder.add(current.get(i).slotAction());
                        }
                    }
                    for (CarAction cand : candidates) {
                        if (nextOrder.size() >= XiaomiRearScreenModel.MAX_QUICK_SLOTS) break;
                        if (!nextOrder.contains(cand)) nextOrder.add(cand);
                    }
                    ctrl.setPreferredSlots(nextOrder);
                    onConfigMutated.run();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * Custom canvas drawing a faithful 347:212 Xiaomi 17/18 Pro rear Deco glass module:
     * left 105dp dual-camera rings + flash dot, right 242dp live car control card with full-width
     * non-folding telemetry, enlarged vehicle showcase, and official-icon + state squircles.
     */
    private static final class RearDecoMockupView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF outerRect = new RectF();
        private final RectF screenRect = new RectF();
        private final RectF clockPillRect = new RectF();
        private final RectF carDstRect = new RectF();
        private final RectF iconDstRect = new RectF();
        private final RectF[] slotHitRects = {new RectF(), new RectF(), new RectF()};
        private final Matrix shaderMatrix = new Matrix();
        private final Consumer<Integer> onSlotTapped;

        private String title = "口袋车控";
        private String hero = "-- km";
        private String subtitle = "轻点下方槽位可自定义背屏快捷键";
        private Bitmap carBitmap;
        private XiaomiRearScreenModel.BackgroundStyle bgStyle = XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW;
        private int accentColor = 0xFF0D6EFD;
        private List<PhoneCockpitCard.TileModel> slots = List.of();
        private List<Bitmap> slotIcons = List.of();
        private boolean modelArmed = true;

        private XiaomiRearScreenModel.BackgroundStyle cachedBackdropStyle;
        private int cachedBackdropSeed;
        private Bitmap cachedBackdropBmp;

        RearDecoMockupView(Context context, Consumer<Integer> onSlotTapped) {
            super(context);
            this.onSlotTapped = onSlotTapped == null ? idx -> {} : onSlotTapped;
            setClickable(true);
            setContentDescription("小米 17/18 Pro 背屏卡片实时比例预览，轻点槽位可修改背屏按键");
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
                boolean modelArmed) {
            this.title = title == null ? "" : title;
            this.hero = hero == null ? "--" : hero;
            this.subtitle = subtitle == null ? "" : subtitle;
            this.carBitmap = carBitmap;
            this.bgStyle = bgStyle == null ? XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW : bgStyle;
            this.accentColor = accentColor;
            this.slots = slots == null ? List.of() : slots;
            this.slotIcons = slotIcons == null ? List.of() : slotIcons;
            this.modelArmed = modelArmed;
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec);
            int targetH = Math.max(1, Math.round(w * (XiaomiRearScreenModel.REAR_TOTAL_HEIGHT_DP
                    / XiaomiRearScreenModel.REAR_TOTAL_WIDTH_DP) * 0.90f));
            setMeasuredDimension(w, targetH);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                float x = event.getX();
                float y = event.getY();
                for (int i = 0; i < slotHitRects.length; i++) {
                    if (!slotHitRects[i].isEmpty() && slotHitRects[i].contains(x, y)) {
                        performClick();
                        onSlotTapped.accept(i);
                        return true;
                    }
                }
            }
            return super.onTouchEvent(event);
        }

        @Override
        public boolean performClick() {
            return super.performClick();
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

            float corner = 18f * d;
            outerRect.set(1f * d, 1f * d, w - 1f * d, h - 1f * d);

            // 1. Always-opaque dark OLED Deco Shell + true radial glow backdrop (never washed out in Day theme)
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF070C14);
            paint.setAlpha(255);
            canvas.drawRoundRect(outerRect, corner, corner, paint);

            Bitmap backdrop = ensureBackdropBitmap();
            if (backdrop != null && !backdrop.isRecycled()) {
                BitmapShader bs = new BitmapShader(backdrop, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                shaderMatrix.reset();
                shaderMatrix.setScale(
                        outerRect.width() / backdrop.getWidth(),
                        outerRect.height() / backdrop.getHeight());
                shaderMatrix.postTranslate(outerRect.left, outerRect.top);
                bs.setLocalMatrix(shaderMatrix);
                paint.setColor(0xFFFFFFFF);
                paint.setAlpha(255);
                paint.setShader(bs);
                canvas.drawRoundRect(outerRect, corner, corner, paint);
                paint.setShader(null);
            }

            // Subtle metallic Deco rim
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.2f * d);
            paint.setColor(0x3DFFFFFF);
            canvas.drawRoundRect(outerRect, corner, corner, paint);

            // 2. Left 105/347 Dual-Camera Cutout Zone
            float cutoutRight = outerRect.left + outerRect.width()
                    * (XiaomiRearScreenModel.REAR_CUTOUT_LEFT_DP / XiaomiRearScreenModel.REAR_TOTAL_WIDTH_DP);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x6B000000);
            screenRect.set(outerRect.left, outerRect.top, cutoutRight, outerRect.bottom);
            canvas.drawRoundRect(screenRect, corner, corner, paint);

            float lensCx = outerRect.left + (cutoutRight - outerRect.left) * 0.46f;
            float lensR = Math.min((cutoutRight - outerRect.left) * 0.27f, h * 0.19f);
            drawCameraLens(canvas, lensCx, outerRect.top + h * 0.30f, lensR, d);
            drawCameraLens(canvas, lensCx, outerRect.top + h * 0.70f, lensR, d);

            float flashCx = lensCx + lensR * 1.42f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x55FDE68A);
            canvas.drawCircle(flashCx, outerRect.centerY(), 3.0f * d, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1f * d);
            paint.setColor(0x22FFFFFF);
            canvas.drawLine(cutoutRight, outerRect.top + 8f * d, cutoutRight, outerRect.bottom - 8f * d, paint);

            // 3. Right 242/347 Safe Car Control Area (matching xiaomi_rear_card.xml RelativeLayout)
            float pad = 10f * d;
            float safeLeft = cutoutRight + pad;
            float safeRight = outerRect.right - pad;
            float safeTop = outerRect.top + 9f * d;
            float safeBottom = outerRect.bottom - 9f * d;
            float btnH = Math.min(40f * d, h * 0.245f);
            float btnTop = safeBottom - btnH;

            // Simulated Xiaomi system clock pill at top-right (matching real rear display)
            float clockW = 38f * d;
            float clockH = 16f * d;
            clockPillRect.set(safeRight - clockW, safeTop, safeRight, safeTop + clockH);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x40FFFFFF);
            canvas.drawRoundRect(clockPillRect, clockH * 0.5f, clockH * 0.5f, paint);
            textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            textPaint.setTextSize(9.2f * d);
            textPaint.setColor(0xD9FFFFFF);
            String nowText = LocalTime.now().format(CLOCK_FMT);
            float cwText = textPaint.measureText(nowText);
            canvas.drawText(
                    nowText,
                    clockPillRect.centerX() - cwText * 0.5f,
                    clockPillRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f,
                    textPaint);

            // Enlarged Vehicle Showcase (68% of safe width, anchored above button dock)
            if (carBitmap != null && !carBitmap.isRecycled()) {
                float stageTop = safeTop + 42f * d;
                float stageBottom = btnTop - 3f * d;
                float maxCarW = (safeRight - safeLeft) * 0.70f;
                float maxCarH = Math.max(30f * d, stageBottom - stageTop);
                float scale = Math.min(maxCarW / carBitmap.getWidth(), maxCarH / carBitmap.getHeight());
                float cw = carBitmap.getWidth() * scale;
                float ch = carBitmap.getHeight() * scale;
                carDstRect.set(safeRight - cw, stageBottom - ch, safeRight, stageBottom);
                bmpPaint.setAlpha(255);
                canvas.drawBitmap(carBitmap, null, carDstRect, bmpPaint);
            }

            // Full-width Top Telemetry Stack (title clears clock pill; hero & subtitle span full width without folding)
            float titleAvailW = Math.max(40f * d, clockPillRect.left - safeLeft - 6f * d);
            float fullAvailW = Math.max(60f * d, safeRight - safeLeft);

            if (!title.isEmpty()) {
                textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
                textPaint.setTextSize(11.5f * d);
                textPaint.setColor(0xE6FFFFFF);
                canvas.drawText(ellipsize(title, textPaint, titleAvailW), safeLeft, safeTop + 11.5f * d, textPaint);
            }

            drawAutoSizedText(canvas, hero, safeLeft, safeTop + 31f * d, fullAvailW, 17.5f * d, 12.5f * d, true, 0xFFFFFFFF);
            drawAutoSizedText(canvas, subtitle, safeLeft, safeTop + 45f * d, fullAvailW, 10f * d, 8.5f * d, false, 0xB8FFFFFF);

            // 4. Bottom 3 Official-Icon + State Squircles + 1 Refresh Squircle
            for (RectF r : slotHitRects) r.setEmpty();
            float refreshW = btnH * 0.96f;
            float gap = 4.5f * d;
            float slotsTotalW = (safeRight - safeLeft) - refreshW - gap;
            float slotW = (slotsTotalW - gap * 2f) / 3f;
            float btnRadius = 11f * d;

            for (int i = 0; i < 3; i++) {
                float l = safeLeft + i * (slotW + gap);
                slotHitRects[i].set(l, btnTop, l + slotW, safeBottom);
                PhoneCockpitCard.TileModel tile = i < slots.size() ? slots.get(i) : null;
                XiaomiRearScreenModel.SlotVisualState state =
                        XiaomiRearScreenModel.resolveSlotVisualState(tile, modelArmed, false);

                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                if (state == XiaomiRearScreenModel.SlotVisualState.ACTIVE) {
                    paint.setColor(0xFFFFFFFF);
                    paint.setAlpha(255);
                    paint.setShader(new LinearGradient(
                            l, btnTop, l, safeBottom, 0xE81E78FF, 0xD90D5BDD, Shader.TileMode.CLAMP));
                } else if (state == XiaomiRearScreenModel.SlotVisualState.DISABLED) {
                    paint.setColor(0x18FFFFFF);
                } else {
                    paint.setColor(0x30FFFFFF);
                }
                canvas.drawRoundRect(slotHitRects[i], btnRadius, btnRadius, paint);
                paint.setShader(null);

                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1f * d);
                paint.setColor(state == XiaomiRearScreenModel.SlotVisualState.ACTIVE
                        ? 0x8C93C5FD
                        : (state == XiaomiRearScreenModel.SlotVisualState.DISABLED ? 0x16FFFFFF : 0x33FFFFFF));
                canvas.drawRoundRect(slotHitRects[i], btnRadius, btnRadius, paint);

                if (state == XiaomiRearScreenModel.SlotVisualState.ACTIVE) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(0xFF6EE7B7);
                    canvas.drawCircle(slotHitRects[i].right - 5.5f * d, slotHitRects[i].top + 5.5f * d, 2.1f * d, paint);
                }

                Bitmap slotIcon = i < slotIcons.size() ? slotIcons.get(i) : null;
                String btnLabel = tile == null
                        ? ("+槽" + (i + 1))
                        : XiaomiRearScreenModel.formatSlotButtonText(tile, false);

                if (slotIcon != null && !slotIcon.isRecycled()) {
                    float iconSide = Math.min(17.5f * d, btnH * 0.44f);
                    float ix = slotHitRects[i].centerX() - iconSide * 0.5f;
                    float iy = slotHitRects[i].top + 3.5f * d;
                    iconDstRect.set(ix, iy, ix + iconSide, iy + iconSide);
                    bmpPaint.setAlpha(255);
                    canvas.drawBitmap(slotIcon, null, iconDstRect, bmpPaint);

                    int lblColor = state == XiaomiRearScreenModel.SlotVisualState.ACTIVE
                            ? 0xFFFFFFFF
                            : (state == XiaomiRearScreenModel.SlotVisualState.DISABLED ? 0x73FFFFFF : 0xF2FFFFFF);
                    drawCenteredAutoText(
                            canvas, btnLabel, slotHitRects[i].centerX(),
                            slotHitRects[i].bottom - 4.5f * d, slotW - 4f * d, 8.8f * d, 7.2f * d, lblColor);
                } else {
                    drawCenteredAutoText(
                            canvas, btnLabel, slotHitRects[i].centerX(),
                            slotHitRects[i].centerY() + 3f * d, slotW - 4f * d, 9.5f * d, 7.5f * d, 0x88FFFFFF);
                }
            }

            // Refresh squircle on far right
            screenRect.set(safeRight - refreshW, btnTop, safeRight, safeBottom);
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x30FFFFFF);
            canvas.drawRoundRect(screenRect, btnRadius, btnRadius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1f * d);
            paint.setColor(0x33FFFFFF);
            canvas.drawRoundRect(screenRect, btnRadius, btnRadius, paint);

            Drawable refDrawable = getContext().getDrawable(R.drawable.ic_rear_refresh);
            if (refDrawable != null) {
                Drawable copy = refDrawable.mutate();
                copy.setColorFilter(new PorterDuffColorFilter(0xEBFFFFFF, PorterDuff.Mode.SRC_IN));
                int half = Math.round(8.5f * d);
                int cx = Math.round(screenRect.centerX());
                int cy = Math.round(screenRect.centerY());
                copy.setBounds(cx - half, cy - half, cx + half, cy + half);
                copy.draw(canvas);
            }
        }

        private void drawAutoSizedText(
                Canvas canvas,
                String text,
                float x,
                float baselineY,
                float maxWidth,
                float maxSizePx,
                float minSizePx,
                boolean bold,
                int color) {
            if (text == null || text.isEmpty()) return;
            textPaint.setTypeface(bold ? Typeface.create(Typeface.DEFAULT, Typeface.BOLD) : Typeface.DEFAULT);
            textPaint.setColor(color);
            float size = maxSizePx;
            textPaint.setTextSize(size);
            while (size > minSizePx && textPaint.measureText(text) > maxWidth) {
                size -= 0.75f;
                textPaint.setTextSize(Math.max(minSizePx, size));
            }
            canvas.drawText(ellipsize(text, textPaint, maxWidth), x, baselineY, textPaint);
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
            textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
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
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF0A0F18);
            canvas.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.6f * d);
            paint.setColor(0x4D94A3B8);
            canvas.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF172554);
            canvas.drawCircle(cx, cy, r * 0.44f, paint);
            paint.setColor(0x6693C5FD);
            canvas.drawCircle(cx - r * 0.14f, cy - r * 0.14f, r * 0.13f, paint);
        }

        private static String ellipsize(String text, Paint paint, float maxWidth) {
            if (text == null || text.isEmpty() || maxWidth <= 0f) return "";
            if (paint.measureText(text) <= maxWidth) return text;
            CharSequence clipped = TextUtils.ellipsize(text, new android.text.TextPaint(paint), maxWidth,
                    TextUtils.TruncateAt.END);
            return clipped.toString();
        }
    }
}
