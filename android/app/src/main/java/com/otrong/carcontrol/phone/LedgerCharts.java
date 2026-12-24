package com.otrong.carcontrol.phone;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import com.otrong.carcontrol.appearance.ThemeStyles;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Pure-Java hardware-accelerated Canvas charts for Car Ledger 2.0:
 * <ul>
 *     <li>{@link EnergyBarView}: interactive segmented neon pill distribution bar</li>
 *     <li>{@link SixMonthTrendView}: 6-month interactive aurora bar sparkline</li>
 * </ul>
 */
final class LedgerCharts {
    private LedgerCharts() {}

    static final class EnergyBarView extends View {
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF segRect = new RectF();
        private final List<SegmentHit> hits = new ArrayList<>();
        private final boolean compact;
        private final Consumer<LedgerEntry.Category> onSegmentClick;

        private List<LedgerAnalytics.CategoryShare> shares = List.of();
        private LedgerEntry.Category activeFilter;
        private boolean dayPalette;
        private float progress = 1f;
        private ValueAnimator animator;
        private float downX;

        private record SegmentHit(float left, float right, LedgerEntry.Category category) {}

        EnergyBarView(Context context, ThemeStyles theme, boolean compact, Consumer<LedgerEntry.Category> onSegmentClick) {
            super(context);
            this.compact = compact;
            this.onSegmentClick = onSegmentClick;
            setClickable(onSegmentClick != null);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            highlightPaint.setStyle(Paint.Style.STROKE);
            highlightPaint.setStrokeWidth(Math.max(1f, dp(0.9f)));
            theme.bind(this, (view, palette) -> {
                dayPalette = MiuixUiPrimitives.isDayPalette(palette);
                invalidate();
            });
        }

        void setData(List<LedgerAnalytics.CategoryShare> newShares, LedgerEntry.Category filter, boolean animate) {
            List<LedgerAnalytics.CategoryShare> positive = new ArrayList<>();
            if (newShares != null) {
                for (LedgerAnalytics.CategoryShare s : newShares) {
                    if (s.cents() > 0L) positive.add(s);
                }
            }
            this.shares = positive;
            this.activeFilter = filter;
            setVisibility(positive.isEmpty() ? GONE : VISIBLE);
            if (animator != null) {
                animator.cancel();
            }
            if (animate && !positive.isEmpty() && isAttachedToWindow()) {
                progress = 0.15f;
                animator = ValueAnimator.ofFloat(0.15f, 1f);
                animator.setDuration(300L);
                animator.setInterpolator(new DecelerateInterpolator(1.6f));
                animator.addUpdateListener(a -> {
                    progress = (float) a.getAnimatedValue();
                    invalidate();
                });
                animator.start();
            } else {
                progress = 1f;
                invalidate();
            }
        }

        void setActiveFilter(LedgerEntry.Category filter) {
            if (this.activeFilter != filter) {
                this.activeFilter = filter;
                invalidate();
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getSize(widthMeasureSpec);
            int desiredHeight = dp(compact ? 7.5f : 14f);
            setMeasuredDimension(width, resolveSize(desiredHeight, heightMeasureSpec));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            hits.clear();
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0 || shares.isEmpty()) return;

            float baseInset = compact ? 0f : dp(1.5f);
            float trackTop = baseInset;
            float trackBottom = h - baseInset;
            float radius = (trackBottom - trackTop) / 2f;

            trackPaint.setColor(dayPalette ? 0x12111827 : 0x1AFFFFFF);
            segRect.set(0f, trackTop, w, trackBottom);
            canvas.drawRoundRect(segRect, radius, radius, trackPaint);

            long total = 0L;
            for (LedgerAnalytics.CategoryShare s : shares) {
                total += s.cents();
            }
            if (total <= 0L) return;

            int n = shares.size();
            float gap = n > 1 ? dp(compact ? 2.5f : 3.5f) : 0f;
            float available = Math.max(1f, (w - gap * (n - 1)) * progress);
            float minSegWidth = Math.min(dp(compact ? 8f : 14f), available / n);

            float[] rawWidths = new float[n];
            float sumWidths = 0f;
            for (int i = 0; i < n; i++) {
                float wSeg = Math.max(minSegWidth, available * (shares.get(i).cents() / (float) total));
                rawWidths[i] = wSeg;
                sumWidths += wSeg;
            }
            float scale = sumWidths > 0f ? available / sumWidths : 1f;

            float cursor = 0f;
            for (int i = 0; i < n; i++) {
                LedgerAnalytics.CategoryShare share = shares.get(i);
                float segW = rawWidths[i] * scale;
                float left = cursor;
                float right = Math.min(w, left + segW);

                boolean focused = activeFilter == null || activeFilter == share.category();
                boolean boosted = !compact && activeFilter != null && activeFilter == share.category();
                float top = boosted ? 0f : trackTop;
                float bottom = boosted ? h : trackBottom;
                float segR = (bottom - top) / 2f;

                int baseColor = share.category().colorForDay(dayPalette);
                int alpha = focused ? 255 : (dayPalette ? 78 : 68);
                int startColor = applyAlpha(MiuixUiPrimitives.blendArgb(baseColor, Color.WHITE, dayPalette ? 0.10f : 0.18f), alpha);
                int endColor = applyAlpha(baseColor, alpha);

                barPaint.setShader(new LinearGradient(left, top, right, bottom, startColor, endColor, Shader.TileMode.CLAMP));
                segRect.set(left, top, right, bottom);
                canvas.drawRoundRect(segRect, segR, segR, barPaint);

                if (focused && (right - left) > dp(6f)) {
                    highlightPaint.setColor(dayPalette ? 0x36FFFFFF : 0x48FFFFFF);
                    float inset = highlightPaint.getStrokeWidth() / 2f;
                    segRect.inset(inset, inset);
                    canvas.drawRoundRect(segRect, Math.max(0f, segR - inset), Math.max(0f, segR - inset), highlightPaint);
                }

                hits.add(new SegmentHit(left, right, share.category()));
                cursor = right + gap;
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (onSegmentClick == null || shares.isEmpty()) {
                return super.onTouchEvent(event);
            }
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = event.getX();
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                if (Math.abs(event.getX() - downX) <= dp(18f)) {
                    performClick();
                    LedgerEntry.Category target = findHit(event.getX());
                    if (target != null) {
                        onSegmentClick.accept(target);
                    }
                }
                return true;
            }
            return super.onTouchEvent(event);
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }

        private LedgerEntry.Category findHit(float x) {
            for (SegmentHit hit : hits) {
                if (x >= hit.left() - dp(3f) && x <= hit.right() + dp(3f)) {
                    return hit.category();
                }
            }
            return null;
        }

        private int dp(float v) {
            return Math.round(v * getResources().getDisplayMetrics().density);
        }
    }

    static final class SixMonthTrendView extends View {
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF barRect = new RectF();
        private final Consumer<YearMonth> onMonthClick;

        private List<LedgerAnalytics.MonthPoint> points = List.of();
        private YearMonth selectedMonth = YearMonth.now();
        private ThemeStyles.Palette resolvedPalette = MiuixUiPrimitives.PALETTE_NIGHT_GLASS;
        private boolean dayPalette;
        private float progress = 1f;
        private ValueAnimator animator;
        private float downX;

        SixMonthTrendView(Context context, ThemeStyles theme, Consumer<YearMonth> onMonthClick) {
            super(context);
            this.onMonthClick = onMonthClick;
            setClickable(onMonthClick != null);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            labelPaint.setTextAlign(Paint.Align.CENTER);
            valuePaint.setTextAlign(Paint.Align.CENTER);
            theme.bind(this, (view, palette) -> {
                dayPalette = MiuixUiPrimitives.isDayPalette(palette);
                resolvedPalette = MiuixUiPrimitives.paletteFor(palette);
                invalidate();
            });
        }

        void setTrend(List<LedgerAnalytics.MonthPoint> trendPoints, YearMonth selected, boolean animate) {
            this.points = trendPoints == null ? List.of() : List.copyOf(trendPoints);
            this.selectedMonth = selected;
            setVisibility(this.points.isEmpty() ? GONE : VISIBLE);
            if (animator != null) {
                animator.cancel();
            }
            if (animate && !this.points.isEmpty() && isAttachedToWindow()) {
                progress = 0.2f;
                animator = ValueAnimator.ofFloat(0.2f, 1f);
                animator.setDuration(320L);
                animator.setInterpolator(new DecelerateInterpolator(1.5f));
                animator.addUpdateListener(a -> {
                    progress = (float) a.getAnimatedValue();
                    invalidate();
                });
                animator.start();
            } else {
                progress = 1f;
                invalidate();
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getSize(widthMeasureSpec);
            int desiredHeight = dp(86f);
            setMeasuredDimension(width, resolveSize(desiredHeight, heightMeasureSpec));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            int n = points.size();
            if (w <= 0 || h <= 0 || n == 0) return;

            long maxCents = 0L;
            for (LedgerAnalytics.MonthPoint p : points) {
                if (p.cents() > maxCents) maxCents = p.cents();
            }

            float topLabelSpace = dp(17f);
            float bottomLabelSpace = dp(19f);
            float chartTop = topLabelSpace;
            float chartBottom = h - bottomLabelSpace;
            float maxBarH = Math.max(dp(12f), chartBottom - chartTop);
            float minNonZeroH = dp(8f);
            float emptyH = dp(3.5f);

            float slotW = w / (float) n;
            float barW = Math.min(dp(26f), slotW * 0.50f);
            float barRadius = Math.min(dp(7f), barW / 2f);

            labelPaint.setTextSize(sp(10.5f));
            valuePaint.setTextSize(sp(10f));

            int chargeAccent = LedgerEntry.Category.CHARGE.colorForDay(dayPalette);
            int hyperAccent = resolvedPalette.accent();

            for (int i = 0; i < n; i++) {
                LedgerAnalytics.MonthPoint pt = points.get(i);
                boolean active = pt.month().equals(selectedMonth);
                float cx = slotW * (i + 0.5f);

                float barH;
                if (pt.cents() <= 0L || maxCents <= 0L) {
                    barH = emptyH;
                } else {
                    float ratio = pt.cents() / (float) maxCents;
                    barH = minNonZeroH + (maxBarH - minNonZeroH) * ratio * progress;
                }
                float top = chartBottom - barH;
                float left = cx - barW / 2f;
                float right = cx + barW / 2f;
                barRect.set(left, top, right, chartBottom);

                if (active) {
                    glowPaint.setColor(applyAlpha(chargeAccent, dayPalette ? 28 : 42));
                    RectF halo = new RectF(left - dp(2.5f), Math.max(0f, top - dp(2.5f)), right + dp(2.5f), chartBottom + dp(1.5f));
                    canvas.drawRoundRect(halo, barRadius + dp(2f), barRadius + dp(2f), glowPaint);

                    int topCol = pt.cents() > 0L ? chargeAccent : applyAlpha(hyperAccent, 130);
                    int botCol = pt.cents() > 0L ? hyperAccent : applyAlpha(hyperAccent, 90);
                    barPaint.setShader(new LinearGradient(cx, top, cx, chartBottom, topCol, botCol, Shader.TileMode.CLAMP));
                } else {
                    barPaint.setShader(null);
                    if (pt.cents() > 0L) {
                        barPaint.setColor(dayPalette ? 0x30256FF0 : 0x3D599CFF);
                    } else {
                        barPaint.setColor(dayPalette ? 0x16111827 : 0x1FFFFFFF);
                    }
                }
                canvas.drawRoundRect(barRect, barRadius, barRadius, barPaint);

                if (pt.cents() > 0L || active) {
                    valuePaint.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                    valuePaint.setColor(active ? chargeAccent : resolvedPalette.muted());
                    String valText = pt.cents() > 0L ? LedgerAnalytics.formatCompactYuan(pt.cents()) : "¥0";
                    canvas.drawText(valText, cx, Math.max(dp(11f), top - dp(4.5f)), valuePaint);
                }

                labelPaint.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                labelPaint.setColor(active ? resolvedPalette.ink() : resolvedPalette.muted());
                String mLabel = pt.month().getMonthValue() + "月";
                canvas.drawText(mLabel, cx, h - dp(4f), labelPaint);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (onMonthClick == null || points.isEmpty()) {
                return super.onTouchEvent(event);
            }
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = event.getX();
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                if (Math.abs(event.getX() - downX) <= dp(18f)) {
                    performClick();
                    int w = getWidth();
                    if (w > 0) {
                        int idx = Math.max(0, Math.min(points.size() - 1, (int) (event.getX() / (w / (float) points.size()))));
                        onMonthClick.accept(points.get(idx).month());
                    }
                }
                return true;
            }
            return super.onTouchEvent(event);
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }

        private int dp(float v) {
            return Math.round(v * getResources().getDisplayMetrics().density);
        }

        private float sp(float v) {
            return v * getResources().getDisplayMetrics().scaledDensity;
        }
    }

    private static int applyAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, alpha)) << 24);
    }
}
