package com.otrong.carcontrol.phone;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.BackdropBlurView;
import com.otrong.carcontrol.handheld.BottomNavGlass;
import com.otrong.carcontrol.handheld.BottomNavMotion;
import com.otrong.carcontrol.handheld.SlidingTabBar;
import com.otrong.carcontrol.handheld.SquircleDrawable;
import com.otrong.carcontrol.handheld.StadiumChromeDrawable;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/** Phone-specific appearance and accessible tabs for the three-page home deck. */
final class MiuixNavigationBar extends SlidingTabBar<HomeLayoutMode.Tab> {
    private static final HomeLayoutMode.Tab[] TABS = HomeLayoutMode.Tab.values();
    static final BottomNavMotion MOTION = new BottomNavMotion(TABS.length, 0.10f, 0.08f);
    private final Paint.FontMetrics labelMetrics = new Paint.FontMetrics();

    private final PhoneUiKit ui;
    private final BackdropBlurView backdropBlurView;
    private final View chromeOverlayView;
    private final BottomNavGlass navGlass;
    private final LinearLayout tabsRow;
    private final Map<HomeLayoutMode.Tab, LinearLayout> tabContainers =
            new EnumMap<>(HomeLayoutMode.Tab.class);
    private final Map<HomeLayoutMode.Tab, TextView> tabLabels =
            new EnumMap<>(HomeLayoutMode.Tab.class);

    private final int outerCapsuleRadiusPx;
    private final int iconSizePx;
    private final int labelTopGapPx;
    private final float labelTextSizePx;

    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cutoutPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final RectF scratchRect = new RectF();
    private final Path scratchPath = new Path();
    private final Typeface regularLabelTypeface = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface boldLabelTypeface = Typeface.create("sans-serif-medium", Typeface.BOLD);

    private ThemeStyles.Palette activePalette;

    MiuixNavigationBar(
            Context context,
            PhoneUiKit ui,
            Consumer<HomeLayoutMode.Tab> onTabSelected) {
        this(context, ui, onTabSelected, pos -> {}, onTabSelected);
    }

    MiuixNavigationBar(
            Context context,
            PhoneUiKit ui,
            Consumer<HomeLayoutMode.Tab> onTabTapped,
            ScrubPositionListener onBarScrubPositionChanged,
            Consumer<HomeLayoutMode.Tab> onTabScrubSettled) {
        super(context, TABS, MOTION, onTabTapped, onBarScrubPositionChanged, onTabScrubSettled);
        this.ui = Objects.requireNonNull(ui, "ui");
        // Concentric full-stadium outer bar radius: 24dp inner semicircle + 5dp padding = 29dp
        this.outerCapsuleRadiusPx = ui.dp(29);
        this.iconSizePx = ui.dp(20);
        this.labelTopGapPx = ui.dp(2);
        this.labelTextSizePx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 11.5f, context.getResources().getDisplayMetrics());

        setElevation(ui.dp(12));
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                int w = view.getWidth();
                int h = view.getHeight();
                if (w <= 0 || h <= 0) {
                    outline.setRect(0, 0, 0, 0);
                    return;
                }
                float cr = SquircleDrawable.clampedCornerRadius(w, h, outerCapsuleRadiusPx);
                outline.setRoundRect(0, 0, w, h, cr);
            }
        });
        setClipToOutline(false);
        setClipChildren(false);
        setClipToPadding(false);

        backdropBlurView = new BackdropBlurView(
                context, ui.dp(14), outerCapsuleRadiusPx);
        addView(backdropBlurView, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        chromeOverlayView = new View(context);
        chromeOverlayView.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(chromeOverlayView, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        navGlass = new BottomNavGlass(this, backdropBlurView, ui.dp(14), lensGeometry, this::drawTabsContent);

        tabsRow = new LinearLayout(context);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabsRow.setGravity(Gravity.CENTER_VERTICAL);
        tabsRow.setPadding(innerPadPx, innerPadPx, innerPadPx, innerPadPx);
        tabsRow.setClipToPadding(false);
        tabsRow.setClipChildren(false);

        for (HomeLayoutMode.Tab tab : TABS) {
            LinearLayout cell = buildAccessibleTabCell(context, tab);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, cellHeightPx, 1f);
            if (tab != HomeLayoutMode.Tab.COCKPIT) {
                lp.setMarginStart(cellGapPx);
            }
            tabsRow.addView(cell, lp);
            tabContainers.put(tab, cell);
        }
        addView(tabsRow, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        ui.themeStyles().bind(this, (view, palette) -> {
            this.activePalette = palette;
            backdropBlurView.setBlurEnabled(ui.isGlassEffectEnabled());
            applyBarChrome(palette);
            refreshAccessibilitySelection();
            syncLensVisuals();
        });
    }

    void setBackdropBlurSource(View sourceView) {
        backdropBlurView.setSourceView(sourceView);
        applyBarChrome(activePalette);
        syncLensVisuals();
    }

    void setGlassBlurEnabled(boolean enabled) {
        backdropBlurView.setBlurEnabled(enabled);
        applyBarChrome(activePalette);
        syncLensVisuals();
    }

    void setBackdropFallbackColor(int color) {
        backdropBlurView.setFallbackBaseColor(color);
        navGlass.invalidateLens();
    }

    @Override
    public void invalidateBackdropBlur() {
        if (getVisibility() != View.VISIBLE || isFullyScrollHidden()) return;
        if (backdropBlurView.isLiveBlurActive()) {
            backdropBlurView.invalidate();
        }
        navGlass.invalidateLens();
    }

    private LinearLayout buildAccessibleTabCell(Context context, HomeLayoutMode.Tab tab) {
        LinearLayout cell = new LinearLayout(context);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setFocusable(true);
        cell.setClickable(false);
        cell.setContentDescription(tab.label + "栏目");

        View iconSpacer = new View(context);
        iconSpacer.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        cell.addView(iconSpacer, new LinearLayout.LayoutParams(iconSizePx, iconSizePx));

        TextView labelView = new TextView(context);
        labelView.setText(tab.label);
        labelView.setTextSize(11.5f);
        labelView.setSingleLine(true);
        labelView.setGravity(Gravity.CENTER);
        labelView.setTextColor(Color.TRANSPARENT);
        labelView.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        labelLp.topMargin = labelTopGapPx;
        cell.addView(labelView, labelLp);
        tabLabels.put(tab, labelView);

        cell.setAccessibilityDelegate(new AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClickable(true);
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
            }

            @Override
            public boolean performAccessibilityAction(View host, int action, Bundle args) {
                if (action == AccessibilityNodeInfo.ACTION_CLICK) {
                    selectFromAccessibility(tab);
                    return true;
                }
                return super.performAccessibilityAction(host, action, args);
            }
        });
        return cell;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        navGlass.measureLens(getMeasuredWidth(), getMeasuredHeight());
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        navGlass.layoutLens(right - left, bottom - top);
    }

    private void applyBarChrome(ThemeStyles.Palette palette) {
        boolean glass = ui.isGlassEffectEnabled();
        boolean liveBlur = glass && backdropBlurView.isLiveBlurActive();
        int bg = PhoneUiKit.surfaceColor(PhoneUiKit.BG, palette);
        backdropBlurView.setFallbackBaseColor(bg);
        backdropBlurView.setVisibility(liveBlur ? View.VISIBLE : View.INVISIBLE);
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        setOutlineAmbientShadowColor(day ? 0x220F172A : 0x58000000);
        setOutlineSpotShadowColor(day ? 0x2C1E293B : 0x6B000000);

        int fill = MiuixUiPrimitives.glassChromeFill(palette, glass, liveBlur);
        int stroke = MiuixUiPrimitives.glassChromeStroke(palette, glass);
        float strokePx = ((stroke >>> 24) & 0xFF) == 0
                ? 0f
                : Math.max(1f, getResources().getDisplayMetrics().density * 0.7f);
        chromeOverlayView.setBackground(
                new StadiumChromeDrawable(fill, stroke, outerCapsuleRadiusPx, strokePx));
    }

    @Override
    protected void refreshAccessibilitySelection() {
        for (HomeLayoutMode.Tab tab : TABS) {
            LinearLayout cell = tabContainers.get(tab);
            TextView label = tabLabels.get(tab);
            if (cell == null || label == null) continue;
            cell.setSelected(tab == selectedTab());
            label.setTextColor(Color.TRANSPARENT);
        }
    }

    @Override
    protected void applyLensState(float lift) {
        navGlass.sync(lift, MiuixUiPrimitives.isDayPalette(activePalette), ui.isGlassEffectEnabled());
    }

    private void drawTabsContent(
            Canvas canvas,
            int barWidth,
            int barHeight,
            float offsetX,
            float offsetY,
            boolean activeStyle) {
        if (barWidth <= 0 || barHeight <= 0) return;
        int ink = PhoneUiKit.foreground(activeStyle ? PhoneUiKit.MINT : PhoneUiKit.MUTED, activePalette);
        int cutoutColor = BottomNavGlass.resolveActiveIconCutoutColor(MiuixUiPrimitives.isDayPalette(activePalette));

        textPaint.setTextSize(labelTextSizePx);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(activeStyle ? boldLabelTypeface : regularLabelTypeface);
        textPaint.setColor(ink);

        textPaint.getFontMetrics(labelMetrics);
        float textHeight = labelMetrics.descent - labelMetrics.ascent;
        float blockHeight = iconSizePx + labelTopGapPx + textHeight;
        float blockTop = offsetY + (barHeight - blockHeight) * 0.5f;
        float iconTop = blockTop;
        float textBaseline = blockTop + iconSizePx + labelTopGapPx - labelMetrics.ascent;

        float cellW = MOTION.computeCellWidthPx(barWidth, innerPadPx, cellGapPx);
        float step = cellW + cellGapPx;
        boolean rtl = isRtl();

        for (HomeLayoutMode.Tab tab : TABS) {
            int idx = tab.ordinal();
            float ltrCx = innerPadPx + cellW * 0.5f + idx * step;
            float cx = offsetX + (rtl ? (barWidth - ltrCx) : ltrCx);
            float iconLeft = cx - iconSizePx * 0.5f;

            int save = canvas.save();
            canvas.translate(iconLeft, iconTop);
            drawTabVectorIcon(
                    canvas,
                    tab,
                    iconSizePx,
                    iconSizePx,
                    activeStyle,
                    ink,
                    cutoutColor,
                    iconPaint,
                    cutoutPaint,
                    scratchRect,
                    scratchPath);
            canvas.restoreToCount(save);

            canvas.drawText(tab.label, cx, textBaseline, textPaint);
        }
    }

    private static void drawTabVectorIcon(
            Canvas canvas,
            HomeLayoutMode.Tab tab,
            float w,
            float h,
            boolean activeFilled,
            int inkColor,
            int cutoutColor,
            Paint paint,
            Paint cutoutPaint,
            RectF rect,
            Path path) {
        float stroke = Math.max(1.8f, Math.min(w, h) * 0.095f);
        paint.setColor(inkColor);
        paint.setStrokeWidth(stroke);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);

        cutoutPaint.setColor(cutoutColor);
        cutoutPaint.setStyle(Paint.Style.STROKE);
        cutoutPaint.setStrokeWidth(stroke * 1.08f);
        cutoutPaint.setStrokeCap(Paint.Cap.ROUND);
        cutoutPaint.setStrokeJoin(Paint.Join.ROUND);

        switch (tab) {
            case COCKPIT -> {
                if (activeFilled) {
                    float padX = w * 0.11f;
                    float padY = h * 0.15f;
                    rect.set(padX, padY, w - padX, h - padY);
                    float r = Math.min(w, h) * 0.20f;
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawRoundRect(rect, r, r, paint);
                    canvas.drawLine(w * 0.27f, h * 0.62f, w * 0.50f, h * 0.62f, cutoutPaint);
                    canvas.drawLine(w * 0.61f, h * 0.39f, w * 0.73f, h * 0.39f, cutoutPaint);
                } else {
                    float padX = w * 0.13f;
                    float padY = h * 0.17f;
                    rect.set(padX, padY, w - padX, h - padY);
                    float r = Math.min(w, h) * 0.18f;
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawRoundRect(rect, r, r, paint);
                    canvas.drawLine(w * 0.29f, h * 0.62f, w * 0.49f, h * 0.62f, paint);
                    canvas.drawLine(w * 0.63f, h * 0.39f, w * 0.72f, h * 0.39f, paint);
                }
            }
            case SEAMLESS -> {
                if (activeFilled) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor((inkColor & 0x00FFFFFF) | 0x42000000);
                    rect.set(w * 0.10f, h * 0.20f, w * 0.90f, h * 1.00f);
                    canvas.drawArc(rect, 205f, 130f, true, paint);

                    paint.setColor(inkColor);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(stroke * 1.24f);
                    rect.set(w * 0.11f, h * 0.21f, w * 0.89f, h * 0.99f);
                    canvas.drawArc(rect, 205f, 130f, false, paint);
                    rect.set(w * 0.27f, h * 0.38f, w * 0.73f, h * 0.84f);
                    canvas.drawArc(rect, 208f, 124f, false, paint);

                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(w * 0.5f, h * 0.68f, stroke * 1.55f, paint);
                } else {
                    paint.setStyle(Paint.Style.STROKE);
                    rect.set(w * 0.12f, h * 0.22f, w * 0.88f, h * 0.98f);
                    canvas.drawArc(rect, 205f, 130f, false, paint);
                    rect.set(w * 0.27f, h * 0.38f, w * 0.73f, h * 0.84f);
                    canvas.drawArc(rect, 208f, 124f, false, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(w * 0.5f, h * 0.68f, stroke * 1.15f, paint);
                }
            }
            case WEARABLE -> {
                float cx = w * 0.5f;
                float cy = h * 0.5f;
                if (activeFilled) {
                    float dialR = Math.min(w, h) * 0.275f;
                    paint.setStyle(Paint.Style.FILL);
                    path.reset();
                    path.moveTo(w * 0.35f, cy - dialR * 0.80f);
                    path.lineTo(w * 0.39f, h * 0.10f);
                    path.lineTo(w * 0.61f, h * 0.10f);
                    path.lineTo(w * 0.65f, cy - dialR * 0.80f);
                    path.close();
                    canvas.drawPath(path, paint);

                    path.reset();
                    path.moveTo(w * 0.35f, cy + dialR * 0.80f);
                    path.lineTo(w * 0.39f, h * 0.90f);
                    path.lineTo(w * 0.61f, h * 0.90f);
                    path.lineTo(w * 0.65f, cy + dialR * 0.80f);
                    path.close();
                    canvas.drawPath(path, paint);

                    canvas.drawCircle(cx, cy, dialR, paint);
                    cutoutPaint.setStrokeWidth(stroke * 0.98f);
                    canvas.drawLine(cx, cy - dialR * 0.46f, cx, cy, cutoutPaint);
                    canvas.drawLine(cx, cy, cx + dialR * 0.40f, cy, cutoutPaint);
                } else {
                    float dialR = Math.min(w, h) * 0.25f;
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawCircle(cx, cy, dialR, paint);
                    path.reset();
                    path.moveTo(w * 0.38f, cy - dialR * 0.92f);
                    path.lineTo(w * 0.41f, h * 0.13f);
                    path.lineTo(w * 0.59f, h * 0.13f);
                    path.lineTo(w * 0.62f, cy - dialR * 0.92f);
                    path.moveTo(w * 0.38f, cy + dialR * 0.92f);
                    path.lineTo(w * 0.41f, h * 0.87f);
                    path.lineTo(w * 0.59f, h * 0.87f);
                    path.lineTo(w * 0.62f, cy + dialR * 0.92f);
                    canvas.drawPath(path, paint);
                }
            }
        }
    }
}
