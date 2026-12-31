package com.otrong.carcontrol.phone;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.GradientLine;
import com.otrong.carcontrol.handheld.HandheldMotion;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Pure-Java hardware-accelerated Canvas charts for Car Ledger:
 * <ul>
 *     <li>{@link EnergyBarView}: borderless segmented category distribution bar</li>
 *     <li>{@link SixMonthTrendView}: 6-month interactive HyperOS Blue bar sparkline</li>
 * </ul>
 */
final class LedgerCharts {
    private LedgerCharts() {}

    static final class EnergyBarView extends View {
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF segRect = new RectF();
        private final List<Segment> segments = new ArrayList<>();
        private final boolean compact;
        private final Consumer<LedgerEntry.Category> onSegmentClick;

        private long total;
        private boolean hasDrawnSegments;
        private LedgerEntry.Category activeFilter;
        private boolean dayPalette;
        private float progress = 1f;
        private ValueAnimator animator;
        private float downX;

        // Draw and hit test the same geometry, even while the distribution is animating.
        private static final class Segment {
            final LedgerAnalytics.CategoryShare share;
            final GradientLine gradient = new GradientLine();
            float width;
            float left;
            float right;

            Segment(LedgerAnalytics.CategoryShare share) {
                this.share = share;
            }
        }

        EnergyBarView(Context context, ThemeStyles theme, boolean compact, Consumer<LedgerEntry.Category> onSegmentClick) {
            super(context);
            this.compact = compact;
            this.onSegmentClick = onSegmentClick;
            setClickable(onSegmentClick != null);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            theme.bind(this, (view, palette) -> {
                dayPalette = MiuixUiPrimitives.isDayPalette(palette);
                invalidate();
            });
        }

        void setData(List<LedgerAnalytics.CategoryShare> newShares, LedgerEntry.Category filter, boolean animate) {
            hasDrawnSegments = false;
            segments.clear();
            total = 0L;
            if (newShares != null) {
                for (LedgerAnalytics.CategoryShare share : newShares) {
                    if (share.cents() <= 0L) continue;
                    total += share.cents();
                    segments.add(new Segment(share));
                }
            }
            this.activeFilter = filter;
            setVisibility(segments.isEmpty() ? GONE : VISIBLE);
            if (animator != null) {
                animator.cancel();
            }
            if (animate && !segments.isEmpty() && isAttachedToWindow()) {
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
            int desiredHeight = dp(compact ? 7.5f : 13f);
            setMeasuredDimension(width, resolveSize(desiredHeight, heightMeasureSpec));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            hasDrawnSegments = false;
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0 || segments.isEmpty()) return;

            float baseInset = compact ? 0f : dp(1.5f);
            float trackTop = baseInset;
            float trackBottom = h - baseInset;
            float radius = (trackBottom - trackTop) / 2f;

            trackPaint.setColor(dayPalette ? 0x10111827 : 0x16FFFFFF);
            segRect.set(0f, trackTop, w, trackBottom);
            canvas.drawRoundRect(segRect, radius, radius, trackPaint);

            if (total <= 0L) return;

            int n = segments.size();
            float gap = n > 1 ? dp(compact ? 2.5f : 3.5f) : 0f;
            float available = Math.max(1f, (w - gap * (n - 1)) * progress);
            float minSegWidth = Math.min(dp(compact ? 8f : 14f), available / n);

            float sumWidths = 0f;
            for (int i = 0; i < n; i++) {
                Segment segment = segments.get(i);
                segment.width = Math.max(minSegWidth, available * (segment.share.cents() / (float) total));
                sumWidths += segment.width;
            }
            float scale = sumWidths > 0f ? available / sumWidths : 1f;

            float cursor = 0f;
            for (int i = 0; i < n; i++) {
                Segment segment = segments.get(i);
                LedgerAnalytics.CategoryShare share = segment.share;
                float segW = segment.width * scale;
                float left = cursor;
                float right = Math.min(w, left + segW);

                boolean focused = activeFilter == null || activeFilter == share.category();
                boolean boosted = !compact && activeFilter != null && activeFilter == share.category();
                float top = boosted ? 0f : trackTop;
                float bottom = boosted ? h : trackBottom;
                float segR = (bottom - top) / 2f;

                int baseColor = share.category().colorForDay(dayPalette);
                int alpha = focused ? 255 : (dayPalette ? 76 : 68);
                int startColor = applyAlpha(HandheldMotion.blendArgb(baseColor, Color.WHITE, dayPalette ? 0.08f : 0.14f), alpha);
                int endColor = applyAlpha(baseColor, alpha);

                barPaint.setShader(segment.gradient.between(left, top, right, bottom, startColor, endColor));
                segRect.set(left, top, right, bottom);
                canvas.drawRoundRect(segRect, segR, segR, barPaint);

                segment.left = left;
                segment.right = right;
                cursor = right + gap;
            }
            hasDrawnSegments = true;
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (onSegmentClick == null || segments.isEmpty()) {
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
            if (!hasDrawnSegments) return null;
            int margin = dp(3f);
            for (Segment hit : segments) {
                if (x >= hit.left - margin && x <= hit.right + margin) {
                    return hit.share.category();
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
        private final Consumer<YearMonth> onMonthClick;

        private record MonthBar(YearMonth month, long cents, String amount, String label) {
            MonthBar(LedgerAnalytics.MonthPoint point) {
                this(point.month(), point.cents(), LedgerAnalytics.formatCompactYuan(point.cents()),
                        point.month().getMonthValue() + "月");
            }
        }

        private final List<MonthBar> points = new ArrayList<>();
        private final VerticalGradient activeGradient = new VerticalGradient();
        private long maxCents;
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
            points.clear();
            maxCents = 0L;
            if (trendPoints != null) {
                for (LedgerAnalytics.MonthPoint point : trendPoints) {
                    points.add(new MonthBar(point));
                    maxCents = Math.max(maxCents, point.cents());
                }
            }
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

            float chartTop = dp(17f);
            float chartBottom = h - dp(19f);
            float labelBaseline = h - dp(4f);
            float valueMinBaseline = dp(11f);
            float valueGap = dp(4.5f);
            float maxBarH = Math.max(dp(12f), chartBottom - chartTop);
            float minNonZeroH = dp(8f);
            float emptyH = dp(3.5f);

            float slotW = w / (float) n;
            float barW = Math.min(dp(26f), slotW * 0.50f);
            float barRadius = Math.min(dp(7f), barW / 2f);

            labelPaint.setTextSize(sp(10.5f));
            valuePaint.setTextSize(sp(10f));

            int hyperAccent = resolvedPalette.accent();
            int activeTopAccent = HandheldMotion.blendArgb(hyperAccent, Color.WHITE, dayPalette ? 0.18f : 0.14f);

            for (int i = 0; i < n; i++) {
                MonthBar pt = points.get(i);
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

                if (active) {
                    glowPaint.setColor(applyAlpha(hyperAccent, dayPalette ? 22 : 34));
                    float edge = dp(2.2f);
                    float haloRadius = barRadius + dp(2f);
                    canvas.drawRoundRect(left - edge, Math.max(0f, top - edge), right + edge,
                            chartBottom + dp(1.2f), haloRadius, haloRadius, glowPaint);

                    int topCol = pt.cents() > 0L ? activeTopAccent : applyAlpha(hyperAccent, 130);
                    int botCol = pt.cents() > 0L ? hyperAccent : applyAlpha(hyperAccent, 90);
                    barPaint.setShader(activeGradient.forSpan(top, chartBottom, topCol, botCol));
                } else {
                    barPaint.setShader(null);
                    if (pt.cents() > 0L) {
                        barPaint.setColor(dayPalette ? 0x2A256FF0 : 0x36599CFF);
                    } else {
                        barPaint.setColor(dayPalette ? 0x14111827 : 0x1AFFFFFF);
                    }
                }
                canvas.drawRoundRect(left, top, right, chartBottom, barRadius, barRadius, barPaint);

                if (pt.cents() > 0L || active) {
                    valuePaint.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                    valuePaint.setColor(active ? hyperAccent : resolvedPalette.muted());
                    canvas.drawText(pt.amount(), cx, Math.max(valueMinBaseline, top - valueGap), valuePaint);
                }

                labelPaint.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                labelPaint.setColor(active ? resolvedPalette.ink() : resolvedPalette.muted());
                canvas.drawText(pt.label(), cx, labelBaseline, labelPaint);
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
