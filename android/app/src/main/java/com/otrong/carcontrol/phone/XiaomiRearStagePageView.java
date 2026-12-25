package com.otrong.carcontrol.phone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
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

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Page 2 ({@code 背屏卡片}) hosted directly inside {@link PhoneCockpitCard.StageView} on the {@code 座舱}
 * tab alongside Page 0 ({@code 原生座舱}) and Page 1 ({@code 官方卡片}).
 *
 * <p>Provides a true-proportion (347:212) Xiaomi 17/18 Pro rear-glass Deco live mockup with left
 * 105dp dual-lens camera island clearance, inline tap-to-assign 3 quick-action slots, master
 * persistent rear-card switch, double-tap anti-mistouch guard, background style selector, and
 * 1-tap HyperOS environment readiness pills.
 */
final class XiaomiRearStagePageView extends LinearLayout {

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
    private final TextView envSummaryView;
    private final LinearLayout envActionsRow;

    private ThemeStyles.Palette activePalette = ThemeStyles.NIGHT;
    private GarageApp lastApp;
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

        // 3. Master Switch + Background Style Pill Row
        LinearLayout masterRow = ui.row();
        masterRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout masterLabels = ui.column();
        masterLabels.addView(ui.text("常驻背屏车控卡", 14, PhoneUiKit.INK, true));
        masterLabels.addView(ui.text("免 Root / 免 Shizuku 嵌入原生背屏面板与息屏 AOD", 11, PhoneUiKit.MUTED, false));
        masterRow.addView(masterLabels, new LayoutParams(0, -2, 1f));

        masterSwitch = ui.styledSwitch("常驻背屏车控卡");
        masterSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (syncingUi || lastApp == null || lastApp.xiaomiRearCard() == null) return;
            XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
            if (checked && !XiaomiRearDisplayHelper.canPostNotifications(getContext())) {
                this.toast.accept("请先允许通知权限以投递背屏车控卡片");
                XiaomiRearDisplayHelper.openNotificationSettings(getContext());
            }
            ctrl.setEnabled(checked);
            this.onConfigMutated.run();
        });
        masterRow.addView(masterSwitch, new LayoutParams(-2, -2));
        LayoutParams masterLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        masterLp.topMargin = ui.dp(11);
        addView(masterRow, masterLp);

        // 4. Double-Tap Anti-Mistouch + Background Style Selector Row
        LinearLayout safetyRow = ui.row();
        safetyRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView dtLabel = ui.text("防误触双击确认（3.5 秒内二次点按）", 12, PhoneUiKit.INK, false);
        safetyRow.addView(dtLabel, new LayoutParams(0, -2, 1f));

        doubleTapSwitch = ui.styledSwitch("防误触双击确认");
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

        // 6. HyperOS Environment Health Summary + Quick Fix Shortcuts
        envSummaryView = ui.text("", 11, PhoneUiKit.MUTED, false);
        LayoutParams envSumLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        envSumLp.topMargin = ui.dp(8);
        addView(envSummaryView, envSumLp);

        envActionsRow = ui.row();
        envActionsRow.setGravity(Gravity.CENTER_VERTICAL);
        Button notifBtn = compactEnvButton("通知/焦点", () -> XiaomiRearDisplayHelper.openNotificationSettings(getContext()));
        Button autoBtn = compactEnvButton("自启动", () -> XiaomiRearDisplayHelper.openAutostartSettings(getContext()));
        Button battBtn = compactEnvButton("无限制省电", () -> XiaomiRearDisplayHelper.openBatterySettings(getContext()));
        envActionsRow.addView(notifBtn, new LayoutParams(0, ui.dp(28), 1f));
        LayoutParams autoLp = new LayoutParams(0, ui.dp(28), 1f);
        autoLp.setMarginStart(ui.dp(6));
        envActionsRow.addView(autoBtn, autoLp);
        LayoutParams battLp = new LayoutParams(0, ui.dp(28), 1f);
        battLp.setMarginStart(ui.dp(6));
        envActionsRow.addView(battBtn, battLp);

        LayoutParams envActLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        envActLp.topMargin = ui.dp(5);
        addView(envActionsRow, envActLp);

        ui.themeStyles().bind(this, (view, palette) -> {
            this.activePalette = palette;
            applyPalette(palette);
        });
    }

    private Button compactEnvButton(String label, Runnable action) {
        Button b = ui.button(label, action);
        b.setTextSize(11f);
        b.setMinHeight(ui.dp(28));
        b.setMinimumHeight(ui.dp(28));
        b.setPadding(ui.dp(6), 0, ui.dp(6), 0);
        return b;
    }

    private void applyPalette(ThemeStyles.Palette palette) {
        boolean day = palette == ThemeStyles.DAY;
        cardSurfaceDrawable.setColor(day ? 0xFFF7FAFF : 0xFF121A26);
        cardSurfaceDrawable.setStroke(ui.dp(1), day ? 0x180F2538 : 0x22FFFFFF);
        mockupView.invalidate();
    }

    void render(GarageApp app, PhoneCockpitCard.Model cockpitModel) {
        this.lastApp = app;
        if (app == null || app.xiaomiRearCard() == null) return;
        XiaomiRearCardController ctrl = app.xiaomiRearCard();
        XiaomiRearScreenModel.Config cfg = ctrl.currentConfig();
        XiaomiRearDisplayHelper.EnvironmentHealth env = ctrl.displayHelper().inspectEnvironment();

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
                btn.setText("槽" + (i + 1) + " · " + resolvedSlots.get(i).label());
                btn.setEnabled(true);
            } else {
                btn.setText("槽" + (i + 1) + " · 未映射");
                btn.setEnabled(cockpitModel != null && !cockpitModel.readOnly());
            }
        }

        envSummaryView.setText("澎湃环境体检：" + env.summaryLine());
        envActionsRow.setVisibility(env.allCriticalReady() ? View.GONE : View.VISIBLE);

        Bitmap carBmp = cockpitModel != null && cockpitModel.showCarStage()
                ? ctrl.currentPreviewCarBitmap(cockpitModel.carMode())
                : null;
        int accent = ctrl.currentPreviewAccentColor(
                cockpitModel == null ? WearDialConfig.CarMode.AUTO : cockpitModel.carMode());
        mockupView.updatePreview(
                cockpitModel == null ? "等待绑定车辆" : cockpitModel.title(),
                XiaomiRearScreenModel.formatRearHeroLine(cockpitModel),
                XiaomiRearScreenModel.formatRearSubtitle(cockpitModel, "", ""),
                carBmp,
                cfg.backgroundStyle(),
                accent,
                resolvedSlots);
    }

    private void promptSlotPicker(int slotIndex) {
        if (lastApp == null || lastApp.xiaomiRearCard() == null || dialogs == null) return;
        XiaomiRearCardController ctrl = lastApp.xiaomiRearCard();
        List<CarAction> candidates = ctrl.selectableActionsForCurrentVehicle();
        if (candidates.isEmpty()) {
            toast.accept("当前小组件暂无可分配的车控按键");
            return;
        }
        String[] labels = new String[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            CarAction a = candidates.get(i);
            labels[i] = lastApp.brand != null && lastApp.brand.isTwoWheel()
                    ? VehicleType.TWO_WHEEL.sanitizeActionLabel(a, a.label)
                    : a.label;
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
     * left 105dp dual-camera rings + flash dot, right 242dp live car control card with tappable slots.
     */
    private static final class RearDecoMockupView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF outerRect = new RectF();
        private final RectF screenRect = new RectF();
        private final RectF carDstRect = new RectF();
        private final RectF[] slotHitRects = {new RectF(), new RectF(), new RectF()};
        private final Consumer<Integer> onSlotTapped;

        private String title = "口袋车控";
        private String hero = "-- km";
        private String subtitle = "轻点下方槽位可自定义背屏快捷键";
        private Bitmap carBitmap;
        private XiaomiRearScreenModel.BackgroundStyle bgStyle = XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW;
        private int accentColor = 0xFF0D6EFD;
        private List<PhoneCockpitCard.TileModel> slots = List.of();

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
                List<PhoneCockpitCard.TileModel> slots) {
            this.title = title == null ? "" : title;
            this.hero = hero == null ? "--" : hero;
            this.subtitle = subtitle == null ? "" : subtitle;
            this.carBitmap = carBitmap;
            this.bgStyle = bgStyle == null ? XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW : bgStyle;
            this.accentColor = accentColor;
            this.slots = slots == null ? List.of() : slots;
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec);
            int targetH = Math.max(1, Math.round(w * (XiaomiRearScreenModel.REAR_TOTAL_HEIGHT_DP
                    / XiaomiRearScreenModel.REAR_TOTAL_WIDTH_DP) * 0.86f));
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

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;
            float d = getResources().getDisplayMetrics().density;

            float corner = 18f * d;
            outerRect.set(1f * d, 1f * d, w - 1f * d, h - 1f * d);

            // 1. Deco Glass Shell & Background Style
            int seed = bgStyle == XiaomiRearScreenModel.BackgroundStyle.CAR_PALETTE ? accentColor : 0xFF0D6EFD;
            float[] hsv = new float[3];
            Color.colorToHSV(seed, hsv);
            if (bgStyle == XiaomiRearScreenModel.BackgroundStyle.PURE_OLED) {
                paint.setShader(null);
                paint.setColor(0xFF05070B);
            } else {
                int c0 = Color.HSVToColor(new float[]{hsv[0], Math.min(0.65f, hsv[1]), 0.11f});
                int c1 = Color.HSVToColor(new float[]{hsv[0], Math.min(0.75f, hsv[1]), 0.28f});
                paint.setShader(new LinearGradient(
                        outerRect.left, outerRect.top, outerRect.right, outerRect.bottom,
                        c0, c1, Shader.TileMode.CLAMP));
            }
            paint.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(outerRect, corner, corner, paint);
            paint.setShader(null);

            // Subtle metallic Deco rim
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.2f * d);
            paint.setColor(0x38FFFFFF);
            canvas.drawRoundRect(outerRect, corner, corner, paint);

            // 2. Left 105/347 Dual-Camera Cutout Zone
            float cutoutRight = outerRect.left + outerRect.width()
                    * (XiaomiRearScreenModel.REAR_CUTOUT_LEFT_DP / XiaomiRearScreenModel.REAR_TOTAL_WIDTH_DP);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x66000000);
            screenRect.set(outerRect.left, outerRect.top, cutoutRight, outerRect.bottom);
            canvas.drawRoundRect(screenRect, corner, corner, paint);

            float lensCx = outerRect.left + (cutoutRight - outerRect.left) * 0.46f;
            float lensR = Math.min((cutoutRight - outerRect.left) * 0.27f, h * 0.19f);
            drawCameraLens(canvas, lensCx, outerRect.top + h * 0.30f, lensR, d);
            drawCameraLens(canvas, lensCx, outerRect.top + h * 0.70f, lensR, d);

            // Flash pill to the right of lenses inside cutout
            float flashCx = lensCx + lensR * 1.42f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x55FDE68A);
            canvas.drawCircle(flashCx, outerRect.centerY(), 3.2f * d, paint);

            // Divider line marking the 105dp safe zone start
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1f * d);
            paint.setColor(0x22FFFFFF);
            canvas.drawLine(cutoutRight, outerRect.top + 8f * d, cutoutRight, outerRect.bottom - 8f * d, paint);

            // 3. Right 242/347 Safe Car Control Area
            float pad = 11f * d;
            float safeLeft = cutoutRight + pad;
            float safeRight = outerRect.right - pad;
            float safeTop = outerRect.top + pad;
            float safeBottom = outerRect.bottom - pad;
            float btnH = Math.min(34f * d, h * 0.24f);
            float contentBottom = safeBottom - btnH - 7f * d;

            // Car thumbnail on top-right of safe area
            float textMaxRight = safeRight;
            if (carBitmap != null && !carBitmap.isRecycled()) {
                float maxCarW = (safeRight - safeLeft) * 0.36f;
                float maxCarH = Math.max(24f * d, contentBottom - safeTop);
                float scale = Math.min(maxCarW / carBitmap.getWidth(), maxCarH / carBitmap.getHeight());
                float cw = carBitmap.getWidth() * scale;
                float ch = carBitmap.getHeight() * scale;
                float cy = safeTop + (contentBottom - safeTop - ch) * 0.5f;
                carDstRect.set(safeRight - cw, cy, safeRight, cy + ch);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xFFFFFFFF);
                canvas.drawBitmap(carBitmap, null, carDstRect, paint);
                textMaxRight = carDstRect.left - 6f * d;
            }

            float availTextW = Math.max(40f * d, textMaxRight - safeLeft);
            textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            textPaint.setTextSize(12.5f * d);
            textPaint.setColor(0xE6FFFFFF);
            canvas.drawText(ellipsize(title, textPaint, availTextW), safeLeft, safeTop + 13f * d, textPaint);

            textPaint.setTextSize(19.5f * d);
            textPaint.setColor(0xFFFFFFFF);
            canvas.drawText(ellipsize(hero, textPaint, availTextW), safeLeft, safeTop + 37f * d, textPaint);

            textPaint.setTypeface(Typeface.DEFAULT);
            textPaint.setTextSize(10.5f * d);
            textPaint.setColor(0xB3FFFFFF);
            canvas.drawText(ellipsize(subtitle, textPaint, availTextW), safeLeft, safeTop + 54f * d, textPaint);

            // 4. Bottom 3 Tappable Quick-Action Capsules + Refresh Capsule
            for (RectF r : slotHitRects) r.setEmpty();
            float refreshW = btnH;
            float gap = 5f * d;
            float slotsTotalW = (safeRight - safeLeft) - refreshW - gap;
            float slotW = (slotsTotalW - gap * 2f) / 3f;
            float btnTop = safeBottom - btnH;

            for (int i = 0; i < 3; i++) {
                float l = safeLeft + i * (slotW + gap);
                slotHitRects[i].set(l, btnTop, l + slotW, safeBottom);
                PhoneCockpitCard.TileModel tile = i < slots.size() ? slots.get(i) : null;
                boolean active = tile != null && tile.active();
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(active ? 0xCC0D6EFD : 0x30FFFFFF);
                canvas.drawRoundRect(slotHitRects[i], 10f * d, 10f * d, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1f * d);
                paint.setColor(active ? 0x7793C5FD : 0x26FFFFFF);
                canvas.drawRoundRect(slotHitRects[i], 10f * d, 10f * d, paint);

                String btnLabel = tile == null
                        ? ("+槽" + (i + 1))
                        : XiaomiRearScreenModel.formatSlotButtonText(tile, false);
                textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
                textPaint.setTextSize(10.5f * d);
                textPaint.setColor(tile != null && tile.ready() ? 0xF5FFFFFF : 0x88FFFFFF);
                String clipped = ellipsize(btnLabel, textPaint, slotW - 6f * d);
                float tw = textPaint.measureText(clipped);
                float tx = slotHitRects[i].centerX() - tw / 2f;
                float ty = slotHitRects[i].centerY() - (textPaint.descent() + textPaint.ascent()) / 2f;
                canvas.drawText(clipped, tx, ty, textPaint);
            }

            // Refresh capsule on far right
            screenRect.set(safeRight - refreshW, btnTop, safeRight, safeBottom);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x30FFFFFF);
            canvas.drawRoundRect(screenRect, 10f * d, 10f * d, paint);
            textPaint.setTextSize(12f * d);
            textPaint.setColor(0xE6FFFFFF);
            String refGlyph = "↻";
            float rw = textPaint.measureText(refGlyph);
            canvas.drawText(
                    refGlyph,
                    screenRect.centerX() - rw / 2f,
                    screenRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f,
                    textPaint);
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
