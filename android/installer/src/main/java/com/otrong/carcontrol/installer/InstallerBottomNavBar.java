package com.otrong.carcontrol.installer;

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

/** Installer-specific appearance, update badges and accessible tabs for the two-page deck. */
final class InstallerBottomNavBar extends SlidingTabBar<InstallerActivity.WorkspaceTab> {
    static final int TAB_COUNT = InstallerTwoTabDeck.TAB_COUNT;
    private static final InstallerActivity.WorkspaceTab[] TABS = InstallerActivity.WorkspaceTab.values();
    static final BottomNavMotion MOTION = new BottomNavMotion(TABS.length, 0.08f, 0.06f);
    private final Paint.FontMetrics labelMetrics = new Paint.FontMetrics();

    private final InstallerUiKit uiKit;
    private final String phoneShortLabel;
    private final String wearShortLabel;
    private final String phoneAccessibilityBase;
    private final String wearAccessibilityBase;

    private final BackdropBlurView backdropBlurView;
    private final View chromeOverlayView;
    private final BottomNavGlass navGlass;
    private final LinearLayout tabsRow;
    private final Map<InstallerActivity.WorkspaceTab, LinearLayout> tabContainers =
            new EnumMap<>(InstallerActivity.WorkspaceTab.class);
    private final Map<InstallerActivity.WorkspaceTab, TextView> tabLabels =
            new EnumMap<>(InstallerActivity.WorkspaceTab.class);
    private final boolean[] badgeFlags = new boolean[TAB_COUNT];

    private final int outerCapsuleRadiusPx;
    private final int iconSizePx;
    private final int labelTopGapPx;
    private final float labelTextSizePx;
    private final float badgeRadiusPx;

    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cutoutPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final RectF scratchRect = new RectF();
    private final Path scratchPath = new Path();
    private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface regularLabelTypeface = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface boldLabelTypeface = Typeface.create("sans-serif-medium", Typeface.BOLD);

    private InstallerMiuixPrimitives.Palette activePalette;

    InstallerBottomNavBar(
            Context context,
            InstallerUiKit uiKit,
            String phoneShortLabel,
            String wearShortLabel,
            String phoneAccessibilityBase,
            String wearAccessibilityBase,
            Consumer<InstallerActivity.WorkspaceTab> onTabTapped,
            ScrubPositionListener onBarScrubPositionChanged,
            Consumer<InstallerActivity.WorkspaceTab> onTabScrubSettled) {
        super(context, TABS, MOTION, onTabTapped, onBarScrubPositionChanged, onTabScrubSettled);
        this.uiKit = Objects.requireNonNull(uiKit, "uiKit");
        this.phoneShortLabel = phoneShortLabel == null ? "手机" : phoneShortLabel;
        this.wearShortLabel = wearShortLabel == null ? "穿戴" : wearShortLabel;
        this.phoneAccessibilityBase = phoneAccessibilityBase == null ? this.phoneShortLabel : phoneAccessibilityBase;
        this.wearAccessibilityBase = wearAccessibilityBase == null ? this.wearShortLabel : wearAccessibilityBase;
        this.activePalette = uiKit.palette();
        // Concentric full-stadium outer bar radius: 24dp inner semicircle + 5dp padding = 29dp
        this.outerCapsuleRadiusPx = uiKit.dp(29);
        this.iconSizePx = uiKit.dp(20);
        this.labelTopGapPx = uiKit.dp(2);
        this.labelTextSizePx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 11.5f, context.getResources().getDisplayMetrics());
        this.badgeRadiusPx = uiKit.dpF(3.2f);

        setElevation(uiKit.dp(12));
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
                context, uiKit.dp(14), outerCapsuleRadiusPx);
        addView(backdropBlurView, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        chromeOverlayView = new View(context);
        chromeOverlayView.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(chromeOverlayView, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        navGlass = new BottomNavGlass(this, backdropBlurView, uiKit.dp(14), lensGeometry, this::drawTabsContent);

        tabsRow = new LinearLayout(context);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabsRow.setGravity(Gravity.CENTER_VERTICAL);
        tabsRow.setPadding(innerPadPx, innerPadPx, innerPadPx, innerPadPx);
        tabsRow.setClipToPadding(false);
        tabsRow.setClipChildren(false);

        for (int i = 0; i < TABS.length; i++) {
            InstallerActivity.WorkspaceTab tab = TABS[i];
            LinearLayout cell = buildAccessibleTabCell(context, tab);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, cellHeightPx, 1f);
            if (i > 0) {
                lp.setMarginStart(cellGapPx);
            }
            tabsRow.addView(cell, lp);
            tabContainers.put(tab, cell);
        }
        addView(tabsRow, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Bind LAST so every child field referenced by the synchronous callback is initialized.
        uiKit.bind(this, (view, palette) -> {
            this.activePalette = palette;
            backdropBlurView.setBlurEnabled(palette.glassEnabled());
            applyBarChrome(palette);
            refreshAccessibilitySelection();
            syncLensVisuals();
        });
    }

    private InstallerMiuixPrimitives.Palette safePalette() {
        return activePalette != null ? activePalette : uiKit.palette();
    }

    private String labelForTab(InstallerActivity.WorkspaceTab tab) {
        return tab == InstallerActivity.WorkspaceTab.WEARABLE ? wearShortLabel : phoneShortLabel;
    }

    private String accessibilityDescriptionForTab(InstallerActivity.WorkspaceTab tab) {
        int idx = InstallerTwoTabDeck.tabIndex(tab);
        String base = tab == InstallerActivity.WorkspaceTab.WEARABLE
                ? wearAccessibilityBase : phoneAccessibilityBase;
        return badgeFlags[idx] ? (base + "，有可用更新") : base;
    }

    void setBackdropBlurSource(View sourceView) {
        backdropBlurView.setSourceView(sourceView);
        applyBarChrome(safePalette());
        syncLensVisuals();
    }

    @Override
    public void invalidateBackdropBlur() {
        if (getVisibility() != View.VISIBLE || isFullyScrollHidden()) return;
        if (backdropBlurView.isLiveBlurActive()) {
            backdropBlurView.invalidate();
        }
        navGlass.invalidateLens();
    }

    void setTabBadge(int index, boolean hasBadge) {
        if (index < 0 || index >= badgeFlags.length) return;
        if (badgeFlags[index] != hasBadge) {
            badgeFlags[index] = hasBadge;
            refreshAccessibilitySelection();
            syncLensVisuals();
        }
    }

    private LinearLayout buildAccessibleTabCell(Context context, InstallerActivity.WorkspaceTab tab) {
        LinearLayout cell = new LinearLayout(context);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setFocusable(true);
        cell.setClickable(false);
        cell.setContentDescription(accessibilityDescriptionForTab(tab));

        View iconSpacer = new View(context);
        iconSpacer.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        cell.addView(iconSpacer, new LinearLayout.LayoutParams(iconSizePx, iconSizePx));

        TextView labelView = new TextView(context);
        labelView.setText(labelForTab(tab));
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
                info.setClickable(isEnabled());
                if (isEnabled()) {
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
                }
            }

            @Override
            public boolean performAccessibilityAction(View host, int action, Bundle args) {
                if (action == AccessibilityNodeInfo.ACTION_CLICK && isEnabled()) {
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

    private void applyBarChrome(InstallerMiuixPrimitives.Palette palette) {
        boolean glass = palette.glassEnabled();
        boolean liveBlur = glass && backdropBlurView.isLiveBlurActive();
        int bg = palette.bg();
        backdropBlurView.setFallbackBaseColor(bg);
        backdropBlurView.setVisibility(liveBlur ? View.VISIBLE : View.INVISIBLE);
        boolean day = palette.day();
        setOutlineAmbientShadowColor(day ? 0x220F172A : 0x58000000);
        setOutlineSpotShadowColor(day ? 0x2C1E293B : 0x6B000000);

        int fill = InstallerMiuixPrimitives.glassChromeFill(day, glass, liveBlur);
        int stroke = InstallerMiuixPrimitives.glassChromeStroke(day, glass);
        float strokePx = ((stroke >>> 24) & 0xFF) == 0
                ? 0f
                : Math.max(1f, getResources().getDisplayMetrics().density * 0.7f);
        chromeOverlayView.setBackground(
                new StadiumChromeDrawable(fill, stroke, outerCapsuleRadiusPx, strokePx));
    }

    @Override
    protected void refreshAccessibilitySelection() {
        for (InstallerActivity.WorkspaceTab tab : TABS) {
            LinearLayout cell = tabContainers.get(tab);
            TextView label = tabLabels.get(tab);
            if (cell == null || label == null) continue;
            cell.setSelected(tab == selectedTab());
            cell.setContentDescription(accessibilityDescriptionForTab(tab));
            label.setTextColor(Color.TRANSPARENT);
        }
    }

    @Override
    protected void applyLensState(float lift) {
        InstallerMiuixPrimitives.Palette palette = safePalette();
        navGlass.sync(lift, palette.day(), palette.glassEnabled());
    }

    private void drawTabsContent(
            Canvas canvas,
            int barWidth,
            int barHeight,
            float offsetX,
            float offsetY,
            boolean activeStyle) {
        if (barWidth <= 0 || barHeight <= 0) return;
        InstallerMiuixPrimitives.Palette p = safePalette();
        int ink = activeStyle ? p.accent() : p.muted();
        int cutoutColor = BottomNavGlass.resolveActiveIconCutoutColor(p.day());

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

        for (int idx = 0; idx < TABS.length; idx++) {
            InstallerActivity.WorkspaceTab tab = TABS[idx];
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

            if (badgeFlags[idx]) {
                float bx = iconLeft + iconSizePx + badgeRadiusPx * 0.55f;
                float by = iconTop + badgeRadiusPx * 0.65f;
                badgePaint.setStyle(Paint.Style.FILL);
                badgePaint.setColor(cutoutColor);
                canvas.drawCircle(bx, by, badgeRadiusPx * 1.32f, badgePaint);
                badgePaint.setColor(p.accent());
                canvas.drawCircle(bx, by, badgeRadiusPx, badgePaint);
            }

            canvas.drawText(labelForTab(tab), cx, textBaseline, textPaint);
        }
    }

    private static void drawTabVectorIcon(
            Canvas canvas,
            InstallerActivity.WorkspaceTab tab,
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
        cutoutPaint.setStrokeWidth(stroke * 1.06f);
        cutoutPaint.setStrokeCap(Paint.Cap.ROUND);
        cutoutPaint.setStrokeJoin(Paint.Join.ROUND);

        if (tab == InstallerActivity.WorkspaceTab.PHONE) {
            if (activeFilled) {
                rect.set(w * 0.22f, h * 0.07f, w * 0.78f, h * 0.93f);
                float r = Math.min(w, h) * 0.15f;
                paint.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(rect, r, r, paint);
                canvas.drawLine(w * 0.42f, h * 0.19f, w * 0.58f, h * 0.19f, cutoutPaint);
                canvas.drawLine(w * 0.39f, h * 0.80f, w * 0.61f, h * 0.80f, cutoutPaint);
            } else {
                rect.set(w * 0.24f, h * 0.09f, w * 0.76f, h * 0.91f);
                float r = Math.min(w, h) * 0.14f;
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawRoundRect(rect, r, r, paint);
                canvas.drawLine(w * 0.43f, h * 0.20f, w * 0.57f, h * 0.20f, paint);
                canvas.drawLine(w * 0.40f, h * 0.79f, w * 0.60f, h * 0.79f, paint);
            }
        } else {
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
