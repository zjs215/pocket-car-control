package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

final class LedgerScreen {
    static final int FAB_SIZE_DP = 54;
    private static final int IMPORT_REQUEST = 4022;
    private static final int EXPORT_REQUEST = 4023;
    private static final DateTimeFormatter MONTH_TEXT = DateTimeFormatter.ofPattern("uuuu 年 M 月", Locale.ROOT);
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("M月d日", Locale.ROOT);
    private static final DateTimeFormatter EXPORT_STAMP = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss", Locale.ROOT);
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    private final LedgerUi ui;
    private final LedgerStore store;
    private final LinearLayout homePanel, homeEntries, page, filterChips;
    private final TextView homeTotal, homeCount, homeAllTotal, homeEmpty, monthTotal, monthCount, allTotal, monthStatus;
    private final Button monthSelector, importButton, exportButton;
    private final View floatingButton;
    private final EntriesAdapter adapter;
    private final LinearLayout distribution;
    private final TextView distributionLabel;
    private LedgerEditor editor;
    private YearMonth selectedMonth = YearMonth.now();
    private YearMonth readyMonth;
    private LedgerEntry.Category filter;
    private List<LedgerEntry> monthlyEntries = new ArrayList<>();
    private boolean enabled, pageOpen, destroyed;
    private int monthRequest;
    private int homeRequest;

    LedgerScreen(Activity activity, ThemeStyles styles, ThemeDialogs dialogs, Runnable open, Runnable close) {
        ui = new LedgerUi(activity, styles, dialogs);
        store = new LedgerStore(activity);
        floatingButton = ui.addButton("记一笔", FAB_SIZE_DP, () -> openEditor(null));
        floatingButton.setElevation(ui.dp(5));
        floatingButton.setVisibility(View.GONE);

        homePanel = ui.panel(false);
        LinearLayout header = ui.row();
        header.addView(ui.walletIcon(), new LinearLayout.LayoutParams(ui.dp(21), ui.dp(21)));
        ui.weight(header, ui.heading("用车账本", 18), 7);
        header.addView(ui.button("查看账本 ›", LedgerUi.Action.QUIET, open));
        ui.add(homePanel, header, 0);
        homeTotal = ui.text("—", 29, LedgerUi.Tone.ACCENT, true);
        homeCount = ui.text("", 12, LedgerUi.Tone.MUTED, false);
        LinearLayout overview = ui.row();
        LinearLayout overviewLabel = ui.column();
        ui.add(overviewLabel, ui.text("本月实付", 12, LedgerUi.Tone.MUTED, false), 0);
        ui.add(overviewLabel, homeCount, 2);
        ui.weight(overview, overviewLabel, 0);
        overview.addView(homeTotal);
        LinearLayout summaryTile = ui.panel(true);
        ui.add(summaryTile, overview, 0);
        homeAllTotal = ui.text("—", 13, LedgerUi.Tone.INK, true);
        LinearLayout allOverview = ui.row();
        ui.weight(allOverview, ui.text("累计实付", 12, LedgerUi.Tone.MUTED, false), 0);
        allOverview.addView(homeAllTotal);
        ui.add(summaryTile, allOverview, 6);
        ui.clickable(summaryTile, 18, open);
        ui.add(homePanel, summaryTile, 0);
        homeEntries = ui.column();
        ui.add(homePanel, homeEntries, 7);
        homeEmpty = ui.text("正在加载账目…", 13, LedgerUi.Tone.MUTED, false);
        ui.add(homePanel, homeEmpty, 4);
        homePanel.setVisibility(View.GONE);

        page = ui.column();
        page.setPadding(ui.dp(14), ui.dp(6), ui.dp(14), 0);
        page.setVisibility(View.GONE);
        page.setClickable(true);
        page.setAccessibilityPaneTitle("用车账本");
        ui.background(page, 0);
        FrameLayout toolbar = new FrameLayout(activity);
        toolbar.addView(ui.button("返回", LedgerUi.Action.NORMAL, close), new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));
        toolbar.addView(ui.heading("用车账本", 21), new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        View addEntry = ui.addButton("记一笔", 48, () -> openEditor(null));
        toolbar.addView(addEntry, new FrameLayout.LayoutParams(ui.dp(48), ui.dp(48), Gravity.END | Gravity.CENTER_VERTICAL));
        ui.add(page, toolbar, 2);

        ListView list = new ListView(activity);
        list.setDivider(null);
        list.setClipToPadding(false);
        LinearLayout listHeader = ui.column();
        LinearLayout summary = ui.panel(true);
        LinearLayout monthRow = ui.row();
        monthRow.addView(ui.compactButton("‹", "上个月", () -> shiftMonth(-1)));
        monthSelector = ui.button("", LedgerUi.Action.QUIET, this::chooseMonth);
        monthSelector.setGravity(Gravity.CENTER);
        ui.weight(monthRow, monthSelector, 4);
        LinearLayout.LayoutParams nextBounds = new LinearLayout.LayoutParams(-2, -2);
        nextBounds.setMarginStart(ui.dp(4));
        monthRow.addView(ui.compactButton("›", "下个月", () -> shiftMonth(1)), nextBounds);
        ui.add(summary, monthRow, 0);
        monthTotal = ui.text("—", 32, LedgerUi.Tone.ACCENT, true);
        monthCount = ui.text("", 13, LedgerUi.Tone.MUTED, false);
        addTotal(summary, "实付合计", monthTotal, monthCount);
        distribution = ui.row();
        distribution.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ui.add(summary, distribution, 6);
        distributionLabel = ui.text("", 12, LedgerUi.Tone.MUTED, false);
        ui.add(summary, distributionLabel, 5);
        renderDistribution(new ArrayList<>());
        allTotal = ui.text("—", 14, LedgerUi.Tone.INK, true);
        LinearLayout allSummaryRow = ui.row();
        ui.weight(allSummaryRow, ui.text("累计总计", 12, LedgerUi.Tone.MUTED, false), 0);
        allSummaryRow.addView(allTotal);
        ui.add(summary, allSummaryRow, 8);
        ui.add(listHeader, summary, 4);
        ui.add(listHeader, ui.heading("账目明细", 16), 8);
        HorizontalScrollView chipScroll = new HorizontalScrollView(activity);
        chipScroll.setHorizontalScrollBarEnabled(false);
        filterChips = ui.row();
        chipScroll.addView(filterChips, new HorizontalScrollView.LayoutParams(-2, -2));
        ui.add(listHeader, chipScroll, 6);
        monthStatus = ui.text("正在加载账目…", 14, LedgerUi.Tone.MUTED, false);
        ui.add(listHeader, monthStatus, 4);
        list.addHeaderView(listHeader, null, false);
        LinearLayout transfer = ui.panel(false);
        ui.add(transfer, ui.heading("导入与导出", 16), 0);
        LinearLayout actions = ui.row();
        importButton = ui.button("导入 CSV", LedgerUi.Action.NORMAL, () -> pickCsv(false));
        exportButton = ui.button("导出全部 CSV", LedgerUi.Action.NORMAL, () -> pickCsv(true));
        ui.weight(actions, importButton, 0);
        ui.weight(actions, exportButton, 7);
        ui.add(transfer, actions, 5);
        ui.add(transfer, ui.text("导入时先预览新增、重复和异常记录", 12, LedgerUi.Tone.MUTED, false), 5);
        LinearLayout listFooter = ui.column();
        listFooter.setPadding(0, 0, 0, ui.dp(18));
        ui.add(listFooter, transfer, 10);
        list.addFooterView(listFooter, null, false);

        adapter = new EntriesAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, itemId) -> {
            Object item = parent.getItemAtPosition(position);
            if (item instanceof LedgerEntry entry) chooseEntryAction(entry);
        });
        page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        if (Build.VERSION.SDK_INT >= 30) {
            page.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bounds = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                page.setPadding(ui.dp(14) + bounds.left, ui.dp(6) + bounds.top, ui.dp(14) + bounds.right, bounds.bottom);
                return insets;
            });
        }
        updateMonthSelector();
        renderFilterChips();
    }

    View homePanel() { return homePanel; }
    View floatingButton() { return floatingButton; }
    View page() { return page; }
    boolean pageOpen() { return pageOpen; }

    void setEnabled(boolean show) {
        enabled = show;
        homePanel.setVisibility(show ? View.VISIBLE : View.GONE);
        floatingButton.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) refreshHome();
    }

    void showPage(boolean show) {
        pageOpen = show;
        page.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            page.requestApplyInsets();
            refreshMonth();
        }
    }

    void refresh() {
        refreshHome();
        if (pageOpen) refreshMonth();
    }

    void saveState(Bundle state) {
        state.putBoolean("ledgerOpen", pageOpen);
        state.putString("ledgerMonth", selectedMonth.toString());
        if (filter != null) state.putString("ledgerFilter", filter.name());
    }

    boolean restoreState(Bundle state) {
        if (state == null) return false;
        String month = state.getString("ledgerMonth");
        if (month != null) selectedMonth = YearMonth.parse(month);
        String savedFilter = state.getString("ledgerFilter");
        if (savedFilter != null) filter = LedgerEntry.Category.valueOf(savedFilter);
        updateMonthSelector();
        renderFilterChips();
        return state.getBoolean("ledgerOpen");
    }

    void destroy() {
        destroyed = true;
        if (editor != null) editor.dismiss();
        WORK.execute(store::close);
    }

    private void addTotal(LinearLayout panel, String label, TextView total, TextView count) {
        ui.add(panel, ui.text(label, 12, LedgerUi.Tone.MUTED, false), 7);
        LinearLayout figures = ui.row();
        ui.weight(figures, total, 0);
        figures.addView(count);
        ui.add(panel, figures, 1);
    }

    private void refreshHome() {
        if (!enabled) return;
        int request = ++homeRequest;
        run(() -> store.summary(YearMonth.now()), summary -> {
            if (request != homeRequest || !enabled) return;
            homeTotal.setText(money(summary.cents()));
            homeCount.setText(ui.activity.getString(R.string.ledger_display_count, summary.count()));
            homeAllTotal.setText(money(summary.allCents()) + " · "
                    + ui.activity.getString(R.string.ledger_display_count, summary.allCount()));
            homeEntries.removeAllViews();
            for (LedgerEntry entry : summary.recent()) {
                if (homeEntries.getChildCount() > 0) ui.divider(homeEntries);
                TransactionRow row = new TransactionRow(false);
                row.bind(entry);
                ui.clickable(row.root, 12, () -> chooseEntryAction(entry));
                ui.add(homeEntries, row.root, 0);
            }
            homeEmpty.setText("还没有账目，点右下角「＋」记一笔");
            homeEmpty.setVisibility(summary.recent().isEmpty() ? View.VISIBLE : View.GONE);
        }, message -> {
            if (request == homeRequest) {
                homeEmpty.setText(message);
                homeEmpty.setVisibility(View.VISIBLE);
            }
        }, "暂时无法读取账本");
    }

    private void refreshMonth() {
        YearMonth target = selectedMonth;
        int request = ++monthRequest;
        if (!target.equals(readyMonth)) {
            monthlyEntries = new ArrayList<>();
            adapter.replace(monthlyEntries);
            monthTotal.setText("—");
            monthCount.setText("");
            renderDistribution(monthlyEntries);
            renderFilterChips();
            monthStatus.setText("正在加载账目…");
            monthStatus.setVisibility(View.VISIBLE);
        }
        run(() -> store.monthSummary(target), summary -> {
            if (request != monthRequest) return;
            List<LedgerEntry> entries = summary.entries();
            monthlyEntries = entries;
            readyMonth = target;
            long total = 0;
            for (LedgerEntry entry : entries) total += entry.cents();
            monthTotal.setText(money(total));
            monthCount.setText(ui.activity.getString(R.string.ledger_display_count, entries.size()));
            allTotal.setText(money(summary.all().cents()) + " · "
                    + ui.activity.getString(R.string.ledger_display_count, summary.all().count()));
            renderDistribution(entries);
            renderFilterChips();
            showFiltered();
        }, message -> {
            if (request == monthRequest) {
                monthStatus.setText(message);
                monthStatus.setVisibility(View.VISIBLE);
            }
        }, "暂时无法读取账本");
    }

    private void renderDistribution(List<LedgerEntry> entries) {
        EnumMap<LedgerEntry.Category, Long> amounts = new EnumMap<>(LedgerEntry.Category.class);
        long totalCents = 0;
        for (LedgerEntry entry : entries) {
            if (entry.cents() > 0) {
                amounts.merge(entry.category(), entry.cents(), Long::sum);
                totalCents += entry.cents();
            }
        }
        final long grandTotal = totalCents;
        distribution.removeAllViews();
        distribution.setVisibility(amounts.isEmpty() ? View.GONE : View.VISIBLE);
        distributionLabel.setVisibility(amounts.isEmpty() ? View.GONE : View.VISIBLE);
        List<String> labels = new ArrayList<>();
        amounts.forEach((category, cents) -> {
            View segment = new View(ui.activity);
            segment.setBackgroundColor(category.barColor);
            segment.setOnClickListener(view -> toggleFilter(category));
            LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(0, ui.dp(8), cents);
            if (distribution.getChildCount() > 0) bounds.setMarginStart(ui.dp(3));
            distribution.addView(segment, bounds);
            int percent = grandTotal > 0 ? Math.max(1, Math.round(cents * 100f / grandTotal)) : 0;
            labels.add(category.label + " " + percent + "%");
        });
        distributionLabel.setText(String.join(" · ", labels));
    }
    private void showFiltered() {
        if (!selectedMonth.equals(readyMonth)) return;
        List<LedgerEntry> visible = new ArrayList<>();
        for (LedgerEntry entry : monthlyEntries) if (filter == null || entry.category() == filter) visible.add(entry);
        adapter.replace(visible);
        monthStatus.setText(filter == null ? "这个月还没有账目" : "这个分类还没有账目");
        monthStatus.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void chooseMonth() {
        run(store::months, months -> {
            if (!pageOpen) return;
            YearMonth current = YearMonth.now();
            if (!months.contains(current)) months.add(current);
            months.sort((first, second) -> second.compareTo(first));
            String[] labels = new String[months.size()];
            for (int index = 0; index < months.size(); index++) labels[index] = months.get(index).format(MONTH_TEXT);
            ui.dialogs.builder().setTitle("选择月份").setSingleChoiceItems(labels, months.indexOf(selectedMonth), (dialog, which) -> {
                selectedMonth = months.get(which);
                updateMonthSelector();
                refreshMonth();
                dialog.dismiss();
            }).setNegativeButton("取消", null).show();
        }, this::toast, "暂时无法读取账本");
    }

    private void shiftMonth(int delta) {
        selectedMonth = selectedMonth.plusMonths(delta);
        updateMonthSelector();
        refreshMonth();
    }

    private void updateMonthSelector() { monthSelector.setText(ui.activity.getString(R.string.ledger_select_month, selectedMonth.format(MONTH_TEXT))); }

    private void toggleFilter(LedgerEntry.Category target) {
        filter = (filter == target) ? null : target;
        renderFilterChips();
        showFiltered();
    }

    private void renderFilterChips() {
        filterChips.removeAllViews();
        EnumMap<LedgerEntry.Category, Integer> counts = new EnumMap<>(LedgerEntry.Category.class);
        for (LedgerEntry entry : monthlyEntries) {
            counts.merge(entry.category(), 1, Integer::sum);
        }
        addFilterChip("全部", filter == null, () -> {
            if (filter != null) {
                filter = null;
                renderFilterChips();
                showFiltered();
            }
        });
        for (LedgerEntry.Category category : LedgerEntry.Category.values()) {
            int count = counts.getOrDefault(category, 0);
            if (count == 0 && filter != category) continue;
            String label = count > 0 ? category.label + " " + count : category.label;
            addFilterChip(label, filter == category, () -> toggleFilter(category));
        }
    }

    private void addFilterChip(String label, boolean active, Runnable click) {
        Button chip = ui.chip(label, click);
        chip.setActivated(active);
        chip.setSelected(active);
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(-2, -2);
        if (filterChips.getChildCount() > 0) bounds.setMarginStart(ui.dp(6));
        filterChips.addView(chip, bounds);
    }

    private void openEditor(LedgerEntry entry) {
        if (editor != null) return;
        editor = new LedgerEditor(ui, entry, (record, edit, saved, failed) ->
                run(() -> {
                    store.save(record, edit);
                    return record;
                }, added -> {
                    saved.run();
                    if (pageOpen) {
                        selectedMonth = YearMonth.from(added.when());
                        updateMonthSelector();
                        if (filter != null && filter != added.category()) {
                            filter = null;
                            renderFilterChips();
                        }
                    }
                    refresh();
                    toast("已保存账目");
                }, failed, "账目保存失败，请重试"), () -> editor = null);
        editor.show();
    }

    private void chooseEntryAction(LedgerEntry entry) {
        ui.dialogs.builder().setTitle(entry.category().label + "  " + money(entry.cents()))
                .setMessage(details(entry)).setNegativeButton("关闭", null)
                .setNeutralButton("删除", (dialog, which) -> confirmDelete(entry))
                .setPositiveButton("编辑", (dialog, which) -> openEditor(entry)).show();
    }

    private String details(LedgerEntry entry) {
        StringBuilder detail = new StringBuilder(entry.when().format(LedgerEntry.DISPLAY_TIME));
        if (entry.quantity() != null) detail.append('\n').append(LedgerEntry.decimal(entry.quantity()))
                .append(entry.category() == LedgerEntry.Category.CHARGE ? " kWh" : " L");
        if (entry.odometer() != null) detail.append("\n仪表里程 ").append(LedgerEntry.decimal(entry.odometer())).append(" km");
        if (entry.discountCents() != null) detail.append("\n优惠金额 ").append(money(entry.discountCents()));
        if (entry.fullTank()) detail.append("\n已加满");
        if (entry.lowFuel()) detail.append("\n亮红灯");
        if (!entry.note().isEmpty()) detail.append("\n备注 ").append(entry.note());
        return detail.toString();
    }

    private void confirmDelete(LedgerEntry entry) {
        ui.dialogs.builder().setTitle("删除这笔账目？")
                .setMessage(entry.when().format(LedgerEntry.DISPLAY_TIME) + "  " + entry.category().label + "  " + money(entry.cents()))
                .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, which) ->
                        run(() -> store.delete(entry.id()), removed -> {
                            refresh();
                            toast(removed ? "已删除账目" : "这笔账目已删除");
                        }, this::toast, "删除失败，请重试")).show();
    }

    private void pickCsv(boolean export) {
        Intent intent = new Intent(export ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(export ? "text/csv" : "*/*");
        if (export) intent.putExtra(Intent.EXTRA_TITLE, "用车账本-" + LocalDateTime.now().format(EXPORT_STAMP) + ".csv");
        else intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/csv", "text/comma-separated-values", "text/plain",
                "application/csv", "application/vnd.ms-excel", "application/octet-stream"});
        try {
            setTransferBusy(true);
            ui.activity.startActivityForResult(intent, export ? EXPORT_REQUEST : IMPORT_REQUEST);
        } catch (ActivityNotFoundException unavailable) {
            setTransferBusy(false);
            toast("当前设备没有可用的文件选择器");
        }
    }

    boolean onActivityResult(int request, int result, Intent data) {
        if (request != IMPORT_REQUEST && request != EXPORT_REQUEST) return false;
        Uri uri = result == Activity.RESULT_OK && data != null ? data.getData() : null;
        if (uri == null) setTransferBusy(false);
        else if (request == IMPORT_REQUEST) readCsv(uri);
        else writeCsv(uri);
        return true;
    }

    private void readCsv(Uri uri) {
        setTransferBusy(true);
        run(() -> {
            try (var input = ui.activity.getContentResolver().openInputStream(uri)) {
                if (input == null) throw new IOException("无法打开文件");
                return LedgerCsv.preview(input, store.ids());
            } catch (CharacterCodingException error) {
                throw new IOException("请使用 UTF-8 编码的 CSV 文件");
            }
        }, this::showPreview, message -> {
            setTransferBusy(false);
            ui.dialogs.builder().setTitle("无法导入 CSV").setMessage(message).setPositiveButton("确定", null).show();
        }, "无法读取文件，请重新选择");
    }

    private void writeCsv(Uri uri) {
        setTransferBusy(true);
        run(() -> {
            List<LedgerEntry> records = store.all();
            try (var output = ui.activity.getContentResolver().openOutputStream(uri, "wt")) {
                if (output == null) throw new IOException();
                LedgerCsv.write(output, records);
            }
            return records.size();
        }, count -> {
            setTransferBusy(false);
            toast("已导出 " + count + " 笔账目");
        }, message -> {
            setTransferBusy(false);
            toast(message);
        }, "导出失败，请重试");
    }

    private void showPreview(LedgerCsv.Preview preview) {
        setTransferBusy(false);
        String counts = "新增 " + preview.entries().size() + " 笔  |  重复 " + preview.duplicates()
                + " 笔  |  异常 " + preview.issues().size() + " 行";
        var dialog = ui.dialogs.builder().setTitle("导入预览")
                .setMessage(counts + "\n\n确认后合并新增账目，跳过重复与异常记录。")
                .setNegativeButton(preview.entries().isEmpty() ? "关闭" : "取消", null);
        if (!preview.issues().isEmpty()) dialog.setNeutralButton("查看异常", (alert, button) -> showIssues(preview));
        if (!preview.entries().isEmpty()) dialog.setPositiveButton("确认合并", (alert, button) -> merge(preview));
        dialog.show();
    }

    private void showIssues(LedgerCsv.Preview preview) {
        String[] labels = new String[preview.issues().size()];
        for (int i = 0; i < labels.length; i++) {
            LedgerCsv.Issue issue = preview.issues().get(i);
            labels[i] = "第 " + issue.line() + " 行  " + safeMessage(issue.reason(), "格式无效");
        }
        ui.dialogs.builder().setTitle("导入异常").setItems(labels, null)
                .setPositiveButton("返回预览", (dialog, which) -> showPreview(preview)).show();
    }

    private void merge(LedgerCsv.Preview preview) {
        setTransferBusy(true);
        run(() -> store.merge(preview.entries()), count -> {
            setTransferBusy(false);
            refresh();
            int duplicates = preview.duplicates() + preview.entries().size() - count;
            toast("已导入 " + count + " 笔，跳过 " + duplicates + " 笔重复记录");
        }, message -> {
            setTransferBusy(false);
            toast(message);
        }, "合并失败，账目未写入");
    }

    private void setTransferBusy(boolean busy) {
        importButton.setEnabled(!busy);
        exportButton.setEnabled(!busy);
    }

    private <T> void run(Callable<T> work, Consumer<T> success, Consumer<String> failure, String errorText) {
        if (destroyed) return;
        WORK.execute(() -> {
            try {
                T result = work.call();
                ui.activity.runOnUiThread(() -> { if (!destroyed) success.accept(result); });
            } catch (Exception error) {
                String message = error instanceof IOException && errorText.equals("无法读取文件，请重新选择")
                        ? safeMessage(error.getMessage(), errorText) : errorText;
                ui.activity.runOnUiThread(() -> { if (!destroyed) failure.accept(message); });
            }
        });
    }

    private static String safeMessage(String message, String fallback) {
        if (message == null || message.trim().isEmpty()) return fallback;
        return message.length() <= 100 ? message : message.substring(0, 100) + "…";
    }

    private void toast(String value) { Toast.makeText(ui.activity, value, Toast.LENGTH_SHORT).show(); }

    private String money(long cents) { return ui.activity.getString(R.string.ledger_display_amount, LedgerEntry.amount(cents)); }

    private final class TransactionRow {
        final LinearLayout root;
        final TextView title, date, amount;
        final LedgerUi.CategoryBadge badge;
        final boolean detailed;

        TransactionRow(boolean detailed) {
            this.detailed = detailed;
            root = ui.row();
            root.setMinimumHeight(ui.dp(detailed ? 57 : 44));
            if (detailed) root.setPadding(ui.dp(9), ui.dp(4), ui.dp(9), ui.dp(4));
            badge = ui.new CategoryBadge(detailed ? 7 : 6);
            int badgeSize = ui.dp(detailed ? 34 : 29);
            root.addView(badge, new LinearLayout.LayoutParams(badgeSize, badgeSize));
            LinearLayout copy = detailed ? ui.column() : ui.row();
            title = ui.text("", 14, LedgerUi.Tone.INK, true);
            date = ui.text("", 12, LedgerUi.Tone.MUTED, false);
            if (detailed) {
                date.setMaxLines(1);
                date.setEllipsize(TextUtils.TruncateAt.END);
                ui.add(copy, title, 0);
                ui.add(copy, date, 2);
            } else {
                copy.addView(title);
                date.setPadding(ui.dp(8), 0, 0, 0);
                copy.addView(date);
            }
            ui.weight(root, copy, 9);
            amount = ui.text("", 15, LedgerUi.Tone.INK, true);
            root.addView(amount);
            root.setTag(this);
        }

        void bind(LedgerEntry entry) {
            badge.setCategory(entry.category());
            title.setText(entry.category().label);
            String label = entry.when().format(SHORT_DATE);
            if (detailed) {
                List<String> parts = new ArrayList<>();
                parts.add(entry.when().format(LedgerEntry.DISPLAY_TIME));
                if (entry.quantity() != null) parts.add(LedgerEntry.decimal(entry.quantity())
                        + (entry.category() == LedgerEntry.Category.CHARGE ? " kWh" : " L"));
                if (entry.discountCents() != null) parts.add("优惠" + money(entry.discountCents()));
                if (entry.fullTank()) parts.add("已加满");
                if (entry.lowFuel()) parts.add("亮红灯");
                if (!entry.note().isEmpty()) parts.add(entry.note());
                label = String.join(" · ", parts);
            }
            date.setText(label);
            amount.setText(money(entry.cents()));
        }
    }

    private final class EntriesAdapter extends BaseAdapter {
        private List<LedgerEntry> entries = new ArrayList<>();
        void replace(List<LedgerEntry> rows) { entries = rows; notifyDataSetChanged(); }
        @Override public int getCount() { return entries.size(); }
        @Override public LedgerEntry getItem(int position) { return entries.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View convert, ViewGroup parent) {
            TransactionRow row = convert == null ? new TransactionRow(true) : (TransactionRow) convert.getTag();
            row.bind(getItem(position));
            return row.root;
        }
    }
}
