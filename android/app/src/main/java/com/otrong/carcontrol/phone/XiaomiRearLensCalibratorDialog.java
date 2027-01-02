package com.otrong.carcontrol.phone;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Interactive dual-camera lens-ring alignment &amp; model-profile calibration sheet for Xiaomi 17
 * Pro / 17 Pro Max (raised metallic bezel) and Xiaomi 18 Pro / 18 Pro Max (flush under-glass lens)
 * rear displays.
 *
 * <p>Every adjustment pushes live to {@link XiaomiRearCardController} so the physical rear screen
 * (MAML system app card, native notification card, or Shizuku direct overlay) and front-screen
 * previews update in real time while the user inspects alignment on the back of the phone.
 */
final class XiaomiRearLensCalibratorDialog {

    private XiaomiRearLensCalibratorDialog() {}

    static void show(
            Context context,
            PhoneUiKit ui,
            ThemeDialogs dialogs,
            Consumer<String> toast,
            XiaomiRearCardController ctrl,
            Runnable onMutated) {
        if (context == null || ui == null || dialogs == null || ctrl == null) return;
        Consumer<String> safeToast = toast == null ? msg -> {} : toast;
        Runnable notifyMutated = () -> {
            if (onMutated != null) {
                onMutated.run();
            }
        };

        if (ctrl.currentConfig().lensRingMode() == XiaomiRearScreenModel.LensRingMode.OFF) {
            ctrl.setLensRingMode(XiaomiRearScreenModel.LensRingMode.AUTO);
            notifyMutated.run();
            safeToast.accept("已自动开启镜头光环以便实时观察对位效果");
        }

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        LinearLayout root = ui.column();
        int padH = ui.dp(16);
        int padV = ui.dp(10);
        root.setPadding(padH, padV, padH, padV);

        // 1. Hardware recognition & live dual-lens alignment preview card
        LinearLayout statusCard = ui.column();
        statusCard.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        ui.bindSurface(statusCard, PhoneUiKit.CONTROL, 14);

        TextView hwTitleTv = ui.text("", 12, PhoneUiKit.INK, true);
        statusCard.addView(hwTitleTv);

        TextView hwSubTv = ui.text(
                "调整时背屏已实时同步，可直接翻转手机对照真机镜头边缘微调（兼容镜头贴膜）",
                11,
                PhoneUiKit.MUTED,
                false);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = ui.dp(3);
        statusCard.addView(hwSubTv, subLp);

        LiveLensCalibrationPreview previewView = new LiveLensCalibrationPreview(context);
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(118));
        prevLp.topMargin = ui.dp(8);
        statusCard.addView(previewView, prevLp);

        root.addView(statusCard, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // 2. Model Baseline Selector (Auto / 17 Pro / 17 Pro Max / 18 Pro / 18 Pro Max)
        TextView profileHeaderTv = ui.text("机型镜头基准档案", 12, PhoneUiKit.INK, true);
        LinearLayout.LayoutParams phLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        phLp.topMargin = ui.dp(11);
        root.addView(profileHeaderTv, phLp);

        List<Button> profileButtons = new ArrayList<>();
        XiaomiRearScreenModel.LensProfileOverride[] allProfiles =
                XiaomiRearScreenModel.LensProfileOverride.values();
        Runnable[] refreshRef = new Runnable[1];

        LinearLayout profileRow1 = ui.row();
        profileRow1.setGravity(Gravity.CENTER_VERTICAL);
        Button autoBtn = makeCompactPill(ui, "自动匹配机型", () -> {
            ctrl.setLensProfileOverride(XiaomiRearScreenModel.LensProfileOverride.AUTO);
            notifyMutated.run();
            if (refreshRef[0] != null) refreshRef[0].run();
        });
        profileRow1.addView(autoBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(31)));
        profileButtons.add(autoBtn);
        LinearLayout.LayoutParams pr1Lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pr1Lp.topMargin = ui.dp(5);
        root.addView(profileRow1, pr1Lp);

        LinearLayout profileRow2 = ui.row();
        profileRow2.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 1; i < allProfiles.length; i++) {
            XiaomiRearScreenModel.LensProfileOverride ov = allProfiles[i];
            Button btn = makeCompactPill(ui, ov.label, () -> {
                ctrl.setLensProfileOverride(ov);
                notifyMutated.run();
                if (refreshRef[0] != null) refreshRef[0].run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(31), 1f);
            if (i > 1) lp.setMarginStart(ui.dp(5));
            profileRow2.addView(btn, lp);
            profileButtons.add(btn);
        }
        LinearLayout.LayoutParams pr2Lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pr2Lp.topMargin = ui.dp(5);
        root.addView(profileRow2, pr2Lp);

        // 3. 4-Axis Pixel Fine-Tune Steppers (Radius, Horizontal X, Vertical Y, Inter-Lens Span)
        TextView fineHeaderTv = ui.text("像素级精调（步进约 1.5~2 px）", 12, PhoneUiKit.INK, true);
        LinearLayout.LayoutParams fhLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fhLp.topMargin = ui.dp(11);
        root.addView(fineHeaderTv, fhLp);

        TextView radiusValueTv = ui.text("", 11, PhoneUiKit.MINT, true);
        root.addView(buildStepperRow(
                ui,
                "环径大小",
                "缩圈 -",
                "扩圈 +",
                radiusValueTv,
                () -> {
                    XiaomiRearScreenModel.LensFineTune cur = ctrl.lensFineTune();
                    ctrl.setLensFineTune(cur.withDrSteps(cur.drSteps() - 1));
                    notifyMutated.run();
                    if (refreshRef[0] != null) refreshRef[0].run();
                },
                () -> {
                    XiaomiRearScreenModel.LensFineTune cur = ctrl.lensFineTune();
                    ctrl.setLensFineTune(cur.withDrSteps(cur.drSteps() + 1));
                    notifyMutated.run();
                    if (refreshRef[0] != null) refreshRef[0].run();
                }), topMarginParams(ui, 6));

        TextView dxValueTv = ui.text("", 11, PhoneUiKit.MINT, true);
        root.addView(buildStepperRow(
                ui,
                "左右位置",
                "← 左移",
                "右移 →",
                dxValueTv,
                () -> {
                    XiaomiRearScreenModel.LensFineTune cur = ctrl.lensFineTune();
                    ctrl.setLensFineTune(cur.withDxSteps(cur.dxSteps() - 1));
                    notifyMutated.run();
                    if (refreshRef[0] != null) refreshRef[0].run();
                },
                () -> {
                    XiaomiRearScreenModel.LensFineTune cur = ctrl.lensFineTune();
                    ctrl.setLensFineTune(cur.withDxSteps(cur.dxSteps() + 1));
                    notifyMutated.run();
                    if (refreshRef[0] != null) refreshRef[0].run();
                }), topMarginParams(ui, 5));

        TextView dyValueTv = ui.text("", 11, PhoneUiKit.MINT, true);
        root.addView(buildStepperRow(
                ui,
                "上下位置",
                "↑ 上移",
                "下移 ↓",
                dyValueTv,
                () -> {
                    XiaomiRearScreenModel.LensFineTune cur = ctrl.lensFineTune();
                    ctrl.setLensFineTune(cur.withDySteps(cur.dySteps() - 1));
                    notifyMutated.run();
                    if (refreshRef[0] != null) refreshRef[0].run();
                },
                () -> {
                    XiaomiRearScreenModel.LensFineTune cur = ctrl.lensFineTune();
                    ctrl.setLensFineTune(cur.withDySteps(cur.dySteps() + 1));
                    notifyMutated.run();
                    if (refreshRef[0] != null) refreshRef[0].run();
                }), topMarginParams(ui, 5));

        TextView spanValueTv = ui.text("", 11, PhoneUiKit.MINT, true);
        root.addView(buildStepperRow(
                ui,
                "双摄间距",
                "靠拢 -",
                "拉开 +",
                spanValueTv,
                () -> {
                    XiaomiRearScreenModel.LensFineTune cur = ctrl.lensFineTune();
                    ctrl.setLensFineTune(cur.withSpanSteps(cur.spanSteps() - 1));
                    notifyMutated.run();
                    if (refreshRef[0] != null) refreshRef[0].run();
                },
                () -> {
                    XiaomiRearScreenModel.LensFineTune cur = ctrl.lensFineTune();
                    ctrl.setLensFineTune(cur.withSpanSteps(cur.spanSteps() + 1));
                    notifyMutated.run();
                    if (refreshRef[0] != null) refreshRef[0].run();
                }), topMarginParams(ui, 5));

        Button resetBtn = makeCompactPill(ui, "恢复当前机型默认对位", () -> {
            ctrl.resetLensCalibrationToHardwareDefault();
            notifyMutated.run();
            if (refreshRef[0] != null) refreshRef[0].run();
            safeToast.accept("已恢复当前机型的默认镜头光环对位");
        });
        LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(33));
        resetLp.topMargin = ui.dp(10);
        root.addView(resetBtn, resetLp);

        refreshRef[0] = () -> {
            XiaomiRearScreenModel.RearDeviceLensProfile detected = ctrl.detectedHardwareLensProfile();
            XiaomiRearScreenModel.LensProfileOverride override = ctrl.lensProfileOverride();
            XiaomiRearScreenModel.RearDeviceLensProfile effective = override.resolveEffective(detected);
            XiaomiRearScreenModel.Config cfg = ctrl.currentConfig();
            XiaomiRearScreenModel.LensFineTune fine = ctrl.lensFineTune();
            XiaomiRearScreenModel.LensGeometry geo = ctrl.currentLensGeometry(
                    cfg.lensRingScale(), cfg.lensRingOffset());

            int dispW = ctrl.displayHelper().rearDisplayWidthPx();
            int dispH = ctrl.displayHelper().rearDisplayHeightPx();
            if (dispW <= 0 || dispH <= 0) {
                dispW = effective.nativeWidthPx;
                dispH = effective.nativeHeightPx;
            }
            String decoKind = effective.flushUnderGlassLens ? "纯平内嵌双摄" : "外凸金属镜圈";
            hwTitleTv.setText("生效基准：" + effective.displayName + "（" + dispW + "×" + dispH + " · " + decoKind + "）");
            autoBtn.setText("自动匹配（" + detected.displayName + "）");

            for (int i = 0; i < allProfiles.length && i < profileButtons.size(); i++) {
                profileButtons.get(i).setActivated(allProfiles[i] == override);
            }

            float drPx = fine.drSteps() * XiaomiRearScreenModel.LensFineTune.STEP_DR_H_RATIO * dispH;
            float dxPx = fine.dxSteps() * XiaomiRearScreenModel.LensFineTune.STEP_DX_W_RATIO * dispW;
            float dyPx = fine.dySteps() * XiaomiRearScreenModel.LensFineTune.STEP_DY_H_RATIO * dispH;
            float spanPx = fine.spanSteps() * XiaomiRearScreenModel.LensFineTune.STEP_SPAN_H_RATIO * 2f * dispH;

            radiusValueTv.setText(formatSignedPx(fine.drSteps(), drPx));
            dxValueTv.setText(formatSignedPx(fine.dxSteps(), dxPx));
            dyValueTv.setText(formatSignedPx(fine.dySteps(), dyPx));
            spanValueTv.setText(formatSignedPx(fine.spanSteps(), spanPx));

            previewView.bind(geo, effective.flushUnderGlassLens);
        };
        refreshRef[0].run();

        scroll.addView(root);
        dialogs.builder()
                .setTitle("背屏双摄镜头环精准对位")
                .setView(scroll)
                .setNegativeButton("完成", null)
                .show();
    }

    private static String formatSignedPx(int steps, float px) {
        if (steps == 0) return "默认 0 px";
        return String.format(java.util.Locale.ROOT, "%+d 档 (%+.1f px)", steps, px);
    }

    private static LinearLayout.LayoutParams topMarginParams(PhoneUiKit ui, int dpTop) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = ui.dp(dpTop);
        return lp;
    }

    private static Button makeCompactPill(PhoneUiKit ui, String title, Runnable action) {
        Button b = ui.button(title, action);
        b.setTextSize(11f);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setMinHeight(ui.dp(30));
        b.setMinimumHeight(ui.dp(30));
        b.setPadding(ui.dp(6), 0, ui.dp(6), 0);
        return b;
    }

    private static LinearLayout buildStepperRow(
            PhoneUiKit ui,
            String title,
            String minusLabel,
            String plusLabel,
            TextView valueTv,
            Runnable onMinus,
            Runnable onPlus) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView labelTv = ui.text(title, 12, PhoneUiKit.INK, false);
        labelTv.setSingleLine(true);
        row.addView(labelTv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.85f));

        valueTv.setGravity(Gravity.CENTER);
        valueTv.setSingleLine(true);
        row.addView(valueTv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.05f));

        Button minusBtn = makeCompactPill(ui, minusLabel, onMinus);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, ui.dp(30), 0.78f);
        mLp.setMarginStart(ui.dp(4));
        row.addView(minusBtn, mLp);

        Button plusBtn = makeCompactPill(ui, plusLabel, onPlus);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, ui.dp(30), 0.78f);
        pLp.setMarginStart(ui.dp(5));
        row.addView(plusBtn, pLp);

        return row;
    }

    private static final class LiveLensCalibrationPreview extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final RectF decoRect = new RectF();
        private final RectF ringOval = new RectF();
        private XiaomiRearScreenModel.LensGeometry lensGeo =
                XiaomiRearScreenModel.LensGeometry.baseline(
                        XiaomiRearScreenModel.LensRingScale.STANDARD,
                        XiaomiRearScreenModel.LensRingOffset.CENTER);
        private boolean flushUnderGlass;

        private static final XiaomiRearScreenModel.LensRingArc DEMO_TOP_ARC =
                new XiaomiRearScreenModel.LensRingArc(
                        true, true, 82, XiaomiRearScreenModel.LensRingTheme.ELECTRIC_MINT);
        private static final XiaomiRearScreenModel.LensRingArc DEMO_BOT_ARC =
                new XiaomiRearScreenModel.LensRingArc(
                        true, true, 68, XiaomiRearScreenModel.LensRingTheme.FUEL_AMBER);

        LiveLensCalibrationPreview(Context context) {
            super(context);
        }

        void bind(XiaomiRearScreenModel.LensGeometry geo, boolean flushLens) {
            if (geo != null) {
                this.lensGeo = geo;
            }
            this.flushUnderGlass = flushLens;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;
            float d = getResources().getDisplayMetrics().density;

            float aspect = lensGeo.displayAspect() > 0.5f
                    ? lensGeo.displayAspect()
                    : XiaomiRearScreenModel.DEFAULT_REAR_DISPLAY_ASPECT;
            float decoH = h - 4f * d;
            float decoW = decoH * aspect;
            if (decoW > w - 8f * d) {
                decoW = w - 8f * d;
                decoH = decoW / aspect;
            }
            float left = (w - decoW) * 0.5f;
            float top = (h - decoH) * 0.5f;
            decoRect.set(left, top, left + decoW, top + decoH);
            float corner = 13f * d;

            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(
                    decoRect.left, decoRect.top, decoRect.right, decoRect.bottom,
                    0xFF0A1628, 0xFF07101D, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(decoRect, corner, corner, paint);
            paint.setShader(null);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, 0.9f * d));
            paint.setColor(0x2EFFFFFF);
            canvas.drawRoundRect(decoRect, corner, corner, paint);

            // Safe zone divider guide line (30.3% cutout boundary)
            float safeX = decoRect.left + decoRect.width() * 0.303f;
            paint.setColor(0x1EFFFFFF);
            canvas.drawLine(safeX, decoRect.top + 6f * d, safeX, decoRect.bottom - 6f * d, paint);

            float ow = decoRect.width();
            float oh = decoRect.height();
            float topCx = decoRect.left + ow * lensGeo.topCxRatio();
            float topCy = decoRect.top + oh * lensGeo.topCyRatio();
            float botCx = decoRect.left + ow * lensGeo.botCxRatio();
            float botCy = decoRect.top + oh * lensGeo.botCyRatio();
            float ringR = oh * lensGeo.ringRadiusHeightRatio();
            float holeR = flushUnderGlass ? (oh * 0.1862f) : (oh * 0.2155f);
            float stroke = Math.max(2.0f * d, oh * 0.015f);

            drawSimulatedLensHole(canvas, topCx, topCy, holeR, d);
            drawSimulatedLensHole(canvas, botCx, botCy, holeR, d);

            XiaomiRearCardController.drawLensRingOnCanvas(
                    canvas, paint, ringOval, topCx, topCy, ringR, stroke, DEMO_TOP_ARC, false);
            XiaomiRearCardController.drawLensRingOnCanvas(
                    canvas, paint, ringOval, botCx, botCy, ringR, stroke, DEMO_BOT_ARC, false);

            // Crosshair center ticks for visual concentricity reference
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, 0.8f * d));
            paint.setColor(0x55FFFFFF);
            float cross = 3.2f * d;
            canvas.drawLine(topCx - cross, topCy, topCx + cross, topCy, paint);
            canvas.drawLine(topCx, topCy - cross, topCx, topCy + cross, paint);
            canvas.drawLine(botCx - cross, botCy, botCx + cross, botCy, paint);
            canvas.drawLine(botCx, botCy - cross, botCx, botCy + cross, paint);
        }

        private void drawSimulatedLensHole(Canvas canvas, float cx, float cy, float r, float d) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF030508);
            canvas.drawCircle(cx, cy, r, paint);

            if (!flushUnderGlass) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1.2f, 1.3f * d));
                paint.setColor(0x44B8C4D4);
                canvas.drawCircle(cx, cy, r * 0.96f, paint);
            }

            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new RadialGradient(
                    cx - r * 0.18f, cy - r * 0.18f, Math.max(2f, r * 0.55f),
                    0x334A78B8, 0x00030508, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, r * 0.46f, paint);
            paint.setShader(null);
        }
    }
}
