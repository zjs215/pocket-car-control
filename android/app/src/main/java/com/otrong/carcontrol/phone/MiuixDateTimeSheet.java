package com.otrong.carcontrol.phone;

import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * Xiaomi HyperOS / MIUIX 28dp frosted-glass bottom-sheet date, time, and time-range wheel pickers,
 * replacing legacy system {@code DatePickerDialog} and {@code TimePickerDialog} popups,
 * plus shared translucent inner-card tokens for complex phone bottom-sheet drawers.
 */
final class MiuixDateTimeSheet {

    interface TimeRangeConsumer {
        void accept(int startMinuteOfDay, int endMinuteOfDay);
    }

    record TimeRangePreset(String label, int startMinuteOfDay, int endMinuteOfDay) {}

    private MiuixDateTimeSheet() {}

    static int clampMinuteOfDay(int minuteOfDay) {
        return ((minuteOfDay % 1440) + 1440) % 1440;
    }

    static String formatMinuteOfDay(int minuteOfDay) {
        int normalized = clampMinuteOfDay(minuteOfDay);
        return String.format(Locale.ROOT, "%02d:%02d", normalized / 60, normalized % 60);
    }

    static String formatRangeSummary(int startMinuteOfDay, int endMinuteOfDay) {
        int s = clampMinuteOfDay(startMinuteOfDay);
        int e = clampMinuteOfDay(endMinuteOfDay);
        if (s == e) {
            return "开始与结束时间不能相同";
        }
        int mins = ((e - s) % 1440 + 1440) % 1440;
        int hours = mins / 60;
        int remMins = mins % 60;
        String dur = remMins == 0
                ? (hours + " 小时")
                : (hours > 0 ? (hours + " 小时 " + remMins + " 分") : (remMins + " 分钟"));
        return LedgerPricing.formatTimeWindow(s, e) + " · 共 " + dur;
    }

    static int maxDaysInMonth(int year, int month1To12) {
        int safeMonth = Math.max(1, Math.min(12, month1To12));
        int safeYear = Math.max(1970, Math.min(2100, year));
        return YearMonth.of(safeYear, safeMonth).lengthOfMonth();
    }

    static int clampDayOfMonth(int year, int month1To12, int day) {
        return Math.max(1, Math.min(maxDaysInMonth(year, month1To12), day));
    }

    static int wrapWheelIndex(int index, int count) {
        if (count <= 0) return 0;
        return ((index % count) + count) % count;
    }

    static int clampWheelIndex(int index, int count) {
        if (count <= 0) return 0;
        return Math.max(0, Math.min(count - 1, index));
    }

    static int resolveDrawerInnerTileFill(ThemeDialogs dialogs) {
        ThemeStyles.Palette palette = dialogs.palette();
        return resolveDrawerInnerTileFill(
                MiuixUiPrimitives.isDayPalette(palette),
                dialogs.isMiuixGlassBlurEnabled(),
                palette.control());
    }

    static int resolveDrawerInnerTileFill(boolean dayPalette, boolean glassEnabled, int solidControlColor) {
        if (!glassEnabled) {
            return solidControlColor | 0xFF000000;
        }
        return dayPalette ? 0x8CEFF3FA : 0x6B222E47;
    }

    static int resolveDrawerInnerTileStroke(ThemeDialogs dialogs, boolean accentHighlight) {
        ThemeStyles.Palette palette = dialogs.palette();
        return resolveDrawerInnerTileStroke(
                MiuixUiPrimitives.isDayPalette(palette),
                dialogs.isMiuixGlassBlurEnabled(),
                accentHighlight,
                palette.accent(),
                palette.border());
    }

    static int resolveDrawerInnerTileStroke(
            boolean dayPalette,
            boolean glassEnabled,
            boolean accentHighlight,
            int accentColor,
            int solidBorderColor) {
        if (accentHighlight) {
            return accentColor;
        }
        if (!glassEnabled) {
            return solidBorderColor;
        }
        return dayPalette ? MiuixUiPrimitives.LIGHT_GLASS_STROKE : MiuixUiPrimitives.NIGHT_GLASS_STROKE;
    }

    static AlertDialog showTimePicker(
            ThemeDialogs dialogs,
            String title,
            int initialMinuteOfDay,
            IntConsumer onConfirmed) {
        Context ctx = dialogs.context();
        ThemeStyles.Palette palette = dialogs.palette();
        float density = ctx.getResources().getDisplayMetrics().density;
        int normalized = clampMinuteOfDay(initialMinuteOfDay);
        final int[] state = new int[]{normalized / 60, normalized % 60};

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(density, 20), dp(density, 6), dp(density, 20), dp(density, 10));

        // 1. Live readout + quick step chips row
        LinearLayout topBar = new LinearLayout(ctx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        TextView readout = new TextView(ctx);
        readout.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f);
        readout.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        readout.setTextColor(palette.accent());
        readout.setText(formatMinuteOfDay(normalized));
        topBar.addView(readout, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        GlassWheelColumnView[] wheels = new GlassWheelColumnView[2];
        Runnable syncReadout = () -> readout.setText(formatMinuteOfDay(state[0] * 60 + state[1]));

        topBar.addView(makeQuickChip(ctx, dialogs, palette, density, "-15分", () -> {
            int next = clampMinuteOfDay(state[0] * 60 + state[1] - 15);
            state[0] = next / 60;
            state[1] = next % 60;
            wheels[0].setSelectedIndex(state[0], true);
            wheels[1].setSelectedIndex(state[1], true);
            syncReadout.run();
        }));
        LinearLayout.LayoutParams plusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plusLp.setMarginStart(dp(density, 6));
        topBar.addView(makeQuickChip(ctx, dialogs, palette, density, "+15分", () -> {
            int next = clampMinuteOfDay(state[0] * 60 + state[1] + 15);
            state[0] = next / 60;
            state[1] = next % 60;
            wheels[0].setSelectedIndex(state[0], true);
            wheels[1].setSelectedIndex(state[1], true);
            syncReadout.run();
        }), plusLp);
        LinearLayout.LayoutParams sharpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sharpLp.setMarginStart(dp(density, 6));
        topBar.addView(makeQuickChip(ctx, dialogs, palette, density, "整点", () -> {
            state[1] = 0;
            wheels[1].setSelectedIndex(0, true);
            syncReadout.run();
        }), sharpLp);
        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. Frosted-glass dual drum stage
        FrameLayout stage = buildWheelStage(ctx, dialogs, palette, density, 184);
        LinearLayout columns = new LinearLayout(ctx);
        columns.setOrientation(LinearLayout.HORIZONTAL);
        columns.setGravity(Gravity.CENTER);

        String[] hourLabels = buildRangeLabels(0, 23, "%02d 时");
        String[] minLabels = buildRangeLabels(0, 59, "%02d 分");
        wheels[0] = new GlassWheelColumnView(ctx, palette, hourLabels, state[0], true, idx -> {
            state[0] = idx;
            syncReadout.run();
        });
        wheels[1] = new GlassWheelColumnView(ctx, palette, minLabels, state[1], true, idx -> {
            state[1] = idx;
            syncReadout.run();
        });

        columns.addView(wheels[0], new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        columns.addView(wheels[1], new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        stage.addView(columns, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout.LayoutParams stageLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(density, 184));
        stageLp.topMargin = dp(density, 12);
        root.addView(stage, stageLp);

        return dialogs.builder()
                .setTitle(title)
                .setView(root)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                    if (onConfirmed != null) {
                        onConfirmed.accept(clampMinuteOfDay(state[0] * 60 + state[1]));
                    }
                })
                .show();
    }

    static AlertDialog showTimeRangePicker(
            ThemeDialogs dialogs,
            String title,
            int initialStartMinute,
            int initialEndMinute,
            TimeRangePreset[] presets,
            TimeRangeConsumer onConfirmed) {
        Context ctx = dialogs.context();
        ThemeStyles.Palette palette = dialogs.palette();
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        float density = ctx.getResources().getDisplayMetrics().density;
        int dangerColor = day ? 0xFFE03A56 : 0xFFFF7288;

        final int[] range = new int[]{
                clampMinuteOfDay(initialStartMinute),
                clampMinuteOfDay(initialEndMinute)
        };
        final int[] activeEndpoint = new int[]{0}; // 0 = start, 1 = end

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(density, 18), dp(density, 6), dp(density, 18), dp(density, 10));

        // 1. Start / End selectable endpoint cards
        LinearLayout endpointsRow = new LinearLayout(ctx);
        endpointsRow.setOrientation(LinearLayout.HORIZONTAL);
        endpointsRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView startLabel = new TextView(ctx);
        startLabel.setText("开始时间");
        startLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        TextView startValue = new TextView(ctx);
        startValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        startValue.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        LinearLayout startCard = buildEndpointCard(ctx, density, startLabel, startValue);

        TextView arrowSep = new TextView(ctx);
        arrowSep.setText("—");
        arrowSep.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        arrowSep.setTextColor(palette.muted());
        arrowSep.setPadding(dp(density, 8), 0, dp(density, 8), 0);

        TextView endLabel = new TextView(ctx);
        endLabel.setText("结束时间");
        endLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        TextView endValue = new TextView(ctx);
        endValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        endValue.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        LinearLayout endCard = buildEndpointCard(ctx, density, endLabel, endValue);

        endpointsRow.addView(startCard, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        endpointsRow.addView(arrowSep);
        endpointsRow.addView(endCard, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(endpointsRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. Live span & duration summary readout
        TextView summaryView = new TextView(ctx);
        summaryView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        summaryView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sumLp.topMargin = dp(density, 8);
        root.addView(summaryView, sumLp);

        GlassWheelColumnView[] wheels = new GlassWheelColumnView[2];
        Runnable syncUi = () -> {
            startValue.setText(formatMinuteOfDay(range[0]));
            endValue.setText(formatMinuteOfDay(range[1]));
            styleEndpointCard(dialogs, palette, density, startCard, startLabel, startValue, activeEndpoint[0] == 0);
            styleEndpointCard(dialogs, palette, density, endCard, endLabel, endValue, activeEndpoint[0] == 1);
            boolean invalid = range[0] == range[1];
            summaryView.setText(formatRangeSummary(range[0], range[1]));
            summaryView.setTextColor(invalid ? dangerColor : palette.accent());
        };

        Runnable switchToStart = () -> {
            activeEndpoint[0] = 0;
            wheels[0].setSelectedIndex(range[0] / 60, true);
            wheels[1].setSelectedIndex(range[0] % 60, true);
            syncUi.run();
        };
        Runnable switchToEnd = () -> {
            activeEndpoint[0] = 1;
            wheels[0].setSelectedIndex(range[1] / 60, true);
            wheels[1].setSelectedIndex(range[1] % 60, true);
            syncUi.run();
        };

        startCard.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            switchToStart.run();
        });
        endCard.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            switchToEnd.run();
        });

        // 3. Presets + sharp-hour quick strip
        HorizontalScrollView chipScroll = new HorizontalScrollView(ctx);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(ctx);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setGravity(Gravity.CENTER_VERTICAL);

        if (presets != null) {
            for (TimeRangePreset preset : presets) {
                if (preset == null) continue;
                TextView chip = makeQuickChip(ctx, dialogs, palette, density, preset.label(), () -> {
                    range[0] = clampMinuteOfDay(preset.startMinuteOfDay());
                    range[1] = clampMinuteOfDay(preset.endMinuteOfDay());
                    int cur = range[activeEndpoint[0]];
                    wheels[0].setSelectedIndex(cur / 60, true);
                    wheels[1].setSelectedIndex(cur % 60, true);
                    syncUi.run();
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (chipRow.getChildCount() > 0) lp.setMarginStart(dp(density, 6));
                chipRow.addView(chip, lp);
            }
        }

        TextView sharpChip = makeQuickChip(ctx, dialogs, palette, density, "整点", () -> {
            int idx = activeEndpoint[0];
            range[idx] = (range[idx] / 60) * 60;
            wheels[1].setSelectedIndex(0, true);
            syncUi.run();
        });
        LinearLayout.LayoutParams sharpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (chipRow.getChildCount() > 0) sharpLp.setMarginStart(dp(density, 6));
        chipRow.addView(sharpChip, sharpLp);

        chipScroll.addView(chipRow, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams chipScrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipScrollLp.topMargin = dp(density, 8);
        root.addView(chipScroll, chipScrollLp);

        // 4. Frosted-glass dual drum stage
        FrameLayout stage = buildWheelStage(ctx, dialogs, palette, density, 176);
        LinearLayout columns = new LinearLayout(ctx);
        columns.setOrientation(LinearLayout.HORIZONTAL);
        columns.setGravity(Gravity.CENTER);

        String[] hourLabels = buildRangeLabels(0, 23, "%02d 时");
        String[] minLabels = buildRangeLabels(0, 59, "%02d 分");
        wheels[0] = new GlassWheelColumnView(ctx, palette, hourLabels, range[0] / 60, true, hourIdx -> {
            int idx = activeEndpoint[0];
            range[idx] = hourIdx * 60 + (range[idx] % 60);
            syncUi.run();
        });
        wheels[1] = new GlassWheelColumnView(ctx, palette, minLabels, range[0] % 60, true, minIdx -> {
            int idx = activeEndpoint[0];
            range[idx] = (range[idx] / 60) * 60 + minIdx;
            syncUi.run();
        });

        columns.addView(wheels[0], new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        columns.addView(wheels[1], new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        stage.addView(columns, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout.LayoutParams stageLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(density, 176));
        stageLp.topMargin = dp(density, 10);
        root.addView(stage, stageLp);

        syncUi.run();

        AlertDialog dialog = dialogs.builder()
                .setTitle(title)
                .setView(root)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", null)
                .show();
        Button confirmButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (confirmButton != null) {
            confirmButton.setOnClickListener(v -> {
                if (range[0] == range[1]) {
                    v.performHapticFeedback(HapticFeedbackConstants.REJECT);
                    syncUi.run();
                    return;
                }
                dialog.dismiss();
                if (onConfirmed != null) {
                    onConfirmed.accept(clampMinuteOfDay(range[0]), clampMinuteOfDay(range[1]));
                }
            });
        }
        return dialog;
    }

    private static LinearLayout buildEndpointCard(
            Context ctx,
            float density,
            TextView label,
            TextView value) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(density, 12), dp(density, 7), dp(density, 12), dp(density, 7));
        card.setClickable(true);
        card.setFocusable(true);
        card.addView(label);
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vLp.topMargin = dp(density, 2);
        card.addView(value, vLp);
        MiuixUiPrimitives.attachSpringPress(card);
        return card;
    }

    private static void styleEndpointCard(
            ThemeDialogs dialogs,
            ThemeStyles.Palette palette,
            float density,
            LinearLayout card,
            TextView label,
            TextView value,
            boolean selected) {
        int fill = resolveDrawerInnerTileFill(dialogs);
        int stroke = resolveDrawerInnerTileStroke(dialogs, selected);
        float strokePx = stroke == 0 ? 0f : Math.max(1f, density * (selected ? 1.15f : 0.65f));
        MiuixUiPrimitives.SquircleDrawable base =
                new MiuixUiPrimitives.SquircleDrawable(fill, stroke, dp(density, 14), strokePx);
        MiuixUiPrimitives.SquircleDrawable mask =
                new MiuixUiPrimitives.SquircleDrawable(Color.WHITE, 0, dp(density, 14), 0f);
        card.setBackground(new RippleDrawable(
                ColorStateList.valueOf(MiuixUiPrimitives.rippleFor(palette)), base, mask));
        label.setTextColor(selected ? palette.accent() : palette.muted());
        value.setTextColor(selected ? palette.accent() : palette.ink());
    }

    static AlertDialog showDateTimePicker(
            ThemeDialogs dialogs,
            String title,
            LocalDateTime initial,
            Consumer<LocalDateTime> onConfirmed) {
        Context ctx = dialogs.context();
        ThemeStyles.Palette palette = dialogs.palette();
        float density = ctx.getResources().getDisplayMetrics().density;
        LocalDateTime seed = initial != null ? initial : LocalDateTime.now();
        int currentYear = LocalDate.now().getYear();
        int minYear = Math.min(seed.getYear(), currentYear - 10);
        int maxYear = Math.max(seed.getYear(), currentYear + 2);
        int yearCount = maxYear - minYear + 1;

        final int[] state = new int[]{
                seed.getYear(),
                seed.getMonthValue(),
                seed.getDayOfMonth(),
                seed.getHour(),
                seed.getMinute()
        };

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(density, 18), dp(density, 6), dp(density, 18), dp(density, 10));

        LinearLayout topBar = new LinearLayout(ctx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        TextView readout = new TextView(ctx);
        readout.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        readout.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        readout.setTextColor(palette.accent());
        topBar.addView(readout, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        GlassWheelColumnView[] wheels = new GlassWheelColumnView[5];
        Runnable syncReadout = () -> {
            state[2] = clampDayOfMonth(state[0], state[1], state[2]);
            readout.setText(String.format(Locale.ROOT, "%04d-%02d-%02d %02d:%02d",
                    state[0], state[1], state[2], state[3], state[4]));
        };
        Runnable refreshDayColumn = () -> {
            int maxDay = maxDaysInMonth(state[0], state[1]);
            state[2] = Math.min(state[2], maxDay);
            if (wheels[2] != null) {
                wheels[2].setItems(buildRangeLabels(1, maxDay, "%02d日"), state[2] - 1);
            }
            syncReadout.run();
        };

        Consumer<LocalDateTime> applyPreset = preset -> {
            int clampedYear = Math.max(minYear, Math.min(maxYear, preset.getYear()));
            state[0] = clampedYear;
            state[1] = preset.getMonthValue();
            state[2] = preset.getDayOfMonth();
            state[3] = preset.getHour();
            state[4] = preset.getMinute();
            wheels[0].setSelectedIndex(state[0] - minYear, true);
            wheels[1].setSelectedIndex(state[1] - 1, true);
            wheels[2].setItems(buildRangeLabels(1, maxDaysInMonth(state[0], state[1]), "%02d日"), state[2] - 1);
            wheels[3].setSelectedIndex(state[3], true);
            wheels[4].setSelectedIndex(state[4], true);
            syncReadout.run();
        };

        topBar.addView(makeQuickChip(ctx, dialogs, palette, density, "今天", () -> {
            LocalDate today = LocalDate.now();
            applyPreset.accept(LocalDateTime.of(today.getYear(), today.getMonthValue(),
                    today.getDayOfMonth(), state[3], state[4]));
        }));
        LinearLayout.LayoutParams yestLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        yestLp.setMarginStart(dp(density, 5));
        topBar.addView(makeQuickChip(ctx, dialogs, palette, density, "昨天", () -> {
            LocalDate yest = LocalDate.now().minusDays(1);
            applyPreset.accept(LocalDateTime.of(yest.getYear(), yest.getMonthValue(),
                    yest.getDayOfMonth(), state[3], state[4]));
        }), yestLp);
        LinearLayout.LayoutParams nowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nowLp.setMarginStart(dp(density, 5));
        topBar.addView(makeQuickChip(ctx, dialogs, palette, density, "此刻",
                () -> applyPreset.accept(LocalDateTime.now())), nowLp);

        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout stage = buildWheelStage(ctx, dialogs, palette, density, 192);
        LinearLayout columns = new LinearLayout(ctx);
        columns.setOrientation(LinearLayout.HORIZONTAL);
        columns.setGravity(Gravity.CENTER);

        String[] yearLabels = new String[yearCount];
        for (int i = 0; i < yearCount; i++) {
            yearLabels[i] = (minYear + i) + "年";
        }
        String[] monthLabels = buildRangeLabels(1, 12, "%02d月");
        String[] dayLabels = buildRangeLabels(1, maxDaysInMonth(state[0], state[1]), "%02d日");
        String[] hourLabels = buildRangeLabels(0, 23, "%02d时");
        String[] minLabels = buildRangeLabels(0, 59, "%02d分");

        final int baseMinYear = minYear;
        wheels[0] = new GlassWheelColumnView(ctx, palette, yearLabels, state[0] - minYear, false, idx -> {
            state[0] = baseMinYear + idx;
            refreshDayColumn.run();
        });
        wheels[1] = new GlassWheelColumnView(ctx, palette, monthLabels, state[1] - 1, true, idx -> {
            state[1] = idx + 1;
            refreshDayColumn.run();
        });
        wheels[2] = new GlassWheelColumnView(ctx, palette, dayLabels, state[2] - 1, true, idx -> {
            state[2] = idx + 1;
            syncReadout.run();
        });
        wheels[3] = new GlassWheelColumnView(ctx, palette, hourLabels, state[3], true, idx -> {
            state[3] = idx;
            syncReadout.run();
        });
        wheels[4] = new GlassWheelColumnView(ctx, palette, minLabels, state[4], true, idx -> {
            state[4] = idx;
            syncReadout.run();
        });

        wheels[0].setTextSizesSp(14.5f, 12.5f);
        wheels[1].setTextSizesSp(14.5f, 12.5f);
        wheels[2].setTextSizesSp(14.5f, 12.5f);
        wheels[3].setTextSizesSp(14.5f, 12.5f);
        wheels[4].setTextSizesSp(14.5f, 12.5f);

        columns.addView(wheels[0], new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.28f));
        columns.addView(wheels[1], new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.95f));
        columns.addView(wheels[2], new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.95f));
        columns.addView(wheels[3], new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.95f));
        columns.addView(wheels[4], new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.95f));
        stage.addView(columns, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout.LayoutParams stageLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(density, 192));
        stageLp.topMargin = dp(density, 12);
        root.addView(stage, stageLp);

        syncReadout.run();

        return dialogs.builder()
                .setTitle(title)
                .setView(root)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                    if (onConfirmed != null) {
                        int safeDay = clampDayOfMonth(state[0], state[1], state[2]);
                        onConfirmed.accept(LocalDateTime.of(
                                state[0], state[1], safeDay, state[3], state[4]));
                    }
                })
                .show();
    }

    private static FrameLayout buildWheelStage(
            Context ctx,
            ThemeDialogs dialogs,
            ThemeStyles.Palette palette,
            float density,
            int heightDp) {
        FrameLayout stage = new FrameLayout(ctx);
        int fill = resolveDrawerInnerTileFill(dialogs);
        int stroke = resolveDrawerInnerTileStroke(dialogs, false);
        float strokePx = stroke == 0 ? 0f : Math.max(1f, density * 0.65f);
        stage.setBackground(new MiuixUiPrimitives.SquircleDrawable(
                fill, stroke, dp(density, 18), strokePx));
        stage.setPadding(dp(density, 6), dp(density, 6), dp(density, 6), dp(density, 6));

        // Glowing center selection lens bar
        View lens = new View(ctx);
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        int lensFill = day ? 0x1F256FF0 : 0x2E599CFF;
        int lensStroke = (palette.accent() & 0x00FFFFFF) | (day ? 0x52000000 : 0x66000000);
        lens.setBackground(new MiuixUiPrimitives.SquircleDrawable(
                lensFill, lensStroke, dp(density, 13), Math.max(1f, density * 0.8f)));
        FrameLayout.LayoutParams lensLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(density, 40), Gravity.CENTER_VERTICAL);
        lensLp.leftMargin = dp(density, 4);
        lensLp.rightMargin = dp(density, 4);
        stage.addView(lens, lensLp);
        return stage;
    }

    private static TextView makeQuickChip(
            Context ctx,
            ThemeDialogs dialogs,
            ThemeStyles.Palette palette,
            float density,
            String label,
            Runnable onClick) {
        TextView chip = new TextView(ctx);
        chip.setText(label);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        chip.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        chip.setTextColor(palette.ink());
        chip.setGravity(Gravity.CENTER);
        chip.setMinHeight(dp(density, 32));
        chip.setPadding(dp(density, 10), dp(density, 5), dp(density, 10), dp(density, 5));
        int fill = resolveDrawerInnerTileFill(dialogs);
        int stroke = resolveDrawerInnerTileStroke(dialogs, false);
        float strokePx = stroke == 0 ? 0f : Math.max(1f, density * 0.65f);
        MiuixUiPrimitives.SquircleDrawable base =
                new MiuixUiPrimitives.SquircleDrawable(fill, stroke, dp(density, 11), strokePx);
        MiuixUiPrimitives.SquircleDrawable mask =
                new MiuixUiPrimitives.SquircleDrawable(Color.WHITE, 0, dp(density, 11), 0f);
        chip.setBackground(new RippleDrawable(
                ColorStateList.valueOf(MiuixUiPrimitives.rippleFor(palette)), base, mask));
        MiuixUiPrimitives.attachSpringPress(chip);
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            onClick.run();
        });
        return chip;
    }

    private static String[] buildRangeLabels(int startInclusive, int endInclusive, String fmt) {
        int len = Math.max(1, endInclusive - startInclusive + 1);
        String[] out = new String[len];
        for (int i = 0; i < len; i++) {
            out[i] = String.format(Locale.ROOT, fmt, startInclusive + i);
        }
        return out;
    }

    private static int dp(float density, float value) {
        return Math.round(value * density);
    }

    /**
     * Pure-Canvas tactile drum wheel column with drag, fling momentum, slot snapping, tap-to-step,
     * and {@link HapticFeedbackConstants#CLOCK_TICK} tick detents.
     */
    private static final class GlassWheelColumnView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ThemeStyles.Palette palette;
        private final boolean cyclic;
        private final IntConsumer onSelectedChanged;
        private final float density;
        private final float rowHeightPx;
        private final int touchSlop;
        private final int minFlingVelocity;
        private final int maxFlingVelocity;

        private String[] items;
        private float scrollPosition;
        private int lastTickIndex;
        private float selectedSp = 17f;
        private float neighborSp = 14f;

        private float downY;
        private float lastY;
        private boolean dragging;
        private VelocityTracker velocityTracker;
        private ValueAnimator settleAnimator;

        GlassWheelColumnView(
                Context context,
                ThemeStyles.Palette palette,
                String[] items,
                int initialIndex,
                boolean cyclic,
                IntConsumer onSelectedChanged) {
            super(context);
            this.palette = palette;
            this.items = items == null || items.length == 0 ? new String[]{"--"} : items;
            this.cyclic = cyclic && this.items.length > 2;
            this.onSelectedChanged = onSelectedChanged;
            this.density = context.getResources().getDisplayMetrics().density;
            this.rowHeightPx = 38f * density;
            ViewConfiguration vc = ViewConfiguration.get(context);
            this.touchSlop = vc.getScaledTouchSlop();
            this.minFlingVelocity = vc.getScaledMinimumFlingVelocity();
            this.maxFlingVelocity = vc.getScaledMaximumFlingVelocity();
            int safeInit = clampWheelIndex(initialIndex, this.items.length);
            this.scrollPosition = safeInit;
            this.lastTickIndex = safeInit;
            setClickable(true);
        }

        void setTextSizesSp(float selectedSp, float neighborSp) {
            this.selectedSp = selectedSp;
            this.neighborSp = neighborSp;
            invalidate();
        }

        void setItems(String[] nextItems, int nextSelectedIndex) {
            cancelAnimator();
            this.items = nextItems == null || nextItems.length == 0 ? new String[]{"--"} : nextItems;
            int clamped = clampWheelIndex(nextSelectedIndex, this.items.length);
            this.scrollPosition = clamped;
            this.lastTickIndex = clamped;
            invalidate();
        }

        void setSelectedIndex(int targetIndex, boolean animate) {
            cancelAnimator();
            int clamped = clampWheelIndex(targetIndex, items.length);
            if (!animate) {
                scrollPosition = clamped;
                lastTickIndex = clamped;
                invalidate();
                return;
            }
            animateToPosition(clamped, 180L);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0 || items.length == 0) return;

            float centerY = h / 2f;
            float centerX = w / 2f;
            int baseSlot = (int) Math.floor(scrollPosition);
            float frac = scrollPosition - baseSlot;

            paint.setTextAlign(Paint.Align.CENTER);
            float scaledDensity = getResources().getDisplayMetrics().scaledDensity;

            for (int offset = -3; offset <= 4; offset++) {
                int rawSlot = baseSlot + offset;
                int itemIdx;
                if (cyclic) {
                    itemIdx = wrapWheelIndex(rawSlot, items.length);
                } else {
                    if (rawSlot < 0 || rawSlot >= items.length) continue;
                    itemIdx = rawSlot;
                }
                float deltaSlots = offset - frac;
                float dist = Math.abs(deltaSlots);
                if (dist > 2.6f) continue;

                float y = centerY + deltaSlots * rowHeightPx;
                float focus = Math.max(0f, 1f - Math.min(1f, dist));
                float textSp = neighborSp + (selectedSp - neighborSp) * focus;
                paint.setTextSize(textSp * scaledDensity);
                paint.setTypeface(dist < 0.45f ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);

                int baseColor = dist < 0.45f ? palette.ink() : palette.muted();
                float fade = Math.max(0.18f, 1f - (dist / 2.65f) * 0.82f);
                int baseAlpha = (baseColor >>> 24) & 0xFF;
                int finalAlpha = Math.max(0, Math.min(255, Math.round(baseAlpha * fade)));
                paint.setColor((baseColor & 0x00FFFFFF) | (finalAlpha << 24));

                Paint.FontMetrics fm = paint.getFontMetrics();
                float baseline = y - (fm.ascent + fm.descent) / 2f;
                canvas.drawText(items[itemIdx], centerX, baseline, paint);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (velocityTracker == null) {
                velocityTracker = VelocityTracker.obtain();
            }
            velocityTracker.addMovement(event);

            switch (action) {
                case MotionEvent.ACTION_DOWN -> {
                    cancelAnimator();
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    downY = event.getY();
                    lastY = downY;
                    dragging = false;
                    return true;
                }
                case MotionEvent.ACTION_MOVE -> {
                    float y = event.getY();
                    if (!dragging && Math.abs(y - downY) > touchSlop) {
                        dragging = true;
                    }
                    if (dragging) {
                        float dy = y - lastY;
                        updateScrollPosition(scrollPosition - dy / rowHeightPx, true);
                    }
                    lastY = y;
                    return true;
                }
                case MotionEvent.ACTION_UP -> {
                    velocityTracker.computeCurrentVelocity(1000, maxFlingVelocity);
                    float vy = velocityTracker.getYVelocity();
                    recycleVelocity();
                    if (!dragging) {
                        float tapDelta = event.getY() - (getHeight() / 2f);
                        if (Math.abs(tapDelta) > rowHeightPx * 0.45f) {
                            int step = tapDelta > 0 ? 1 : -1;
                            animateToPosition(Math.round(scrollPosition) + step, 165L);
                        } else {
                            snapToNearestSlot();
                        }
                    } else if (Math.abs(vy) >= minFlingVelocity) {
                        float projectedSlots = -vy / (rowHeightPx * 3.8f);
                        float boundedSlots = Math.max(-12f, Math.min(12f, projectedSlots));
                        int targetSlot = Math.round(scrollPosition + boundedSlots);
                        animateToPosition(targetSlot, 280L);
                    } else {
                        snapToNearestSlot();
                    }
                    dragging = false;
                    return true;
                }
                case MotionEvent.ACTION_CANCEL -> {
                    recycleVelocity();
                    dragging = false;
                    snapToNearestSlot();
                    return true;
                }
                default -> {
                    return super.onTouchEvent(event);
                }
            }
        }

        private void snapToNearestSlot() {
            animateToPosition(Math.round(scrollPosition), 160L);
        }

        private void animateToPosition(int targetSlot, long durationMs) {
            cancelAnimator();
            float clampedTarget = cyclic
                    ? targetSlot
                    : clampWheelIndex(targetSlot, items.length);
            float start = scrollPosition;
            if (Math.abs(clampedTarget - start) < 0.001f) {
                updateScrollPosition(clampedTarget, true);
                return;
            }
            settleAnimator = ValueAnimator.ofFloat(start, clampedTarget);
            settleAnimator.setDuration(durationMs);
            settleAnimator.setInterpolator(new DecelerateInterpolator(1.8f));
            settleAnimator.addUpdateListener(anim ->
                    updateScrollPosition((Float) anim.getAnimatedValue(), true));
            settleAnimator.start();
        }

        private void updateScrollPosition(float next, boolean emitHapticAndCallback) {
            if (!cyclic) {
                next = Math.max(0f, Math.min(Math.max(0, items.length - 1), next));
            }
            scrollPosition = next;
            int logicalIdx = cyclic
                    ? wrapWheelIndex(Math.round(scrollPosition), items.length)
                    : clampWheelIndex(Math.round(scrollPosition), items.length);
            if (logicalIdx != lastTickIndex) {
                lastTickIndex = logicalIdx;
                if (emitHapticAndCallback) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    if (onSelectedChanged != null) {
                        onSelectedChanged.accept(logicalIdx);
                    }
                }
            }
            invalidate();
        }

        private void cancelAnimator() {
            if (settleAnimator != null) {
                settleAnimator.cancel();
                settleAnimator = null;
            }
        }

        private void recycleVelocity() {
            if (velocityTracker != null) {
                velocityTracker.recycle();
                velocityTracker = null;
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            cancelAnimator();
            recycleVelocity();
            super.onDetachedFromWindow();
        }
    }
}
