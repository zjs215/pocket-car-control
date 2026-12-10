package com.otrong.carcontrol.phone;

import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.window.OnBackInvokedDispatcher;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.UUID;
import java.util.function.Consumer;

final class LedgerEditor {
    interface Save {
        void submit(LedgerEntry entry, boolean edit, Runnable saved, Consumer<String> failed);
    }

    private final LedgerUi ui;
    private final LedgerEntry original;
    private final Save save;
    private final Dialog dialog;
    private final EnumMap<LedgerEntry.Category, Button> categories = new EnumMap<>(LedgerEntry.Category.class);
    private final TextView amountView;
    private final TextView errorView;
    private final EditText quantity, odometer, discount, note;
    private final LinearLayout sheet, fields, morePanel, fuelFlags, keypadPanel;
    private final CheckBox fullTank, lowFuel;
    private final Button todayChip, yesterdayChip, date, moreToggle, savedButton, nextButton;
    private UUID id;
    private LedgerEntry.Category category;
    private LocalDateTime when;
    private String amount;
    private boolean keypadChanged, dateChanged, categoryChanged, moreExpanded, saving;

    LedgerEditor(LedgerUi ui, LedgerEntry original, Save save, Runnable dismissed) {
        this.ui = ui;
        this.original = original;
        this.save = save;
        LocalDateTime now = LocalDateTime.now().withSecond(0).withNano(0);
        id = original == null ? UUID.randomUUID() : original.id();
        when = original == null ? now : original.when();
        category = original == null ? LedgerEntry.Category.FUEL : original.category();
        amount = original == null ? "" : LedgerEntry.amount(original.cents());
        Context context = ui.dialogs.context();
        dialog = new Dialog(context) {
            @SuppressWarnings("deprecation")
            @Override public void onBackPressed() { requestClose(); }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(ignored -> dismissed.run());

        sheet = ui.column();
        ui.background(sheet, 20);
        sheet.setPadding(ui.dp(14), ui.dp(6), ui.dp(14), ui.dp(10));
        sheet.setAccessibilityPaneTitle(original == null ? "记一笔" : "编辑账目");
        LinearLayout header = ui.row();
        TextView title = ui.heading(original == null ? "记一笔" : "编辑账目", 19);
        ui.weight(header, title, 0);
        header.addView(ui.button("关闭", LedgerUi.Action.NORMAL, this::requestClose));
        ui.add(sheet, header, 0);

        ScrollView scroll = new ScrollView(ui.activity);
        scroll.setFillViewport(false);
        fields = ui.column();
        fields.setFocusableInTouchMode(true);
        scroll.addView(fields, new ScrollView.LayoutParams(-1, -2));
        sheet.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));
        LinearLayout amountPanel = ui.panel(true);
        LinearLayout amountRow = ui.row();
        ui.weight(amountRow, ui.text("实付金额 · CNY（点击输金额）", 12, LedgerUi.Tone.MUTED, false), 0);
        amountView = ui.text("", 31, LedgerUi.Tone.ACCENT, true);
        amountRow.addView(amountView);
        ui.add(amountPanel, amountRow, 0);
        ui.clickable(amountPanel, 18, () -> showKeypad(true));
        ui.add(fields, amountPanel, 6);

        addCategories(fields);
        LinearLayout dateRow = ui.row();
        todayChip = ui.chip("今天", () -> setQuickDate(LocalDate.now()));
        yesterdayChip = ui.chip("昨天", () -> setQuickDate(LocalDate.now().minusDays(1)));
        date = ui.button(dateLabel(), LedgerUi.Action.NORMAL, this::pickWhen);
        date.setMinHeight(ui.dp(36));
        date.setMinimumHeight(ui.dp(36));
        date.setPadding(ui.dp(10), dp(4), ui.dp(10), dp(4));
        date.setGravity(Gravity.CENTER);
        dateRow.addView(todayChip);
        LinearLayout.LayoutParams yesterdayBounds = new LinearLayout.LayoutParams(-2, -2);
        yesterdayBounds.setMarginStart(ui.dp(5));
        dateRow.addView(yesterdayChip, yesterdayBounds);
        ui.weight(dateRow, date, 5);
        ui.add(fields, dateRow, 6);

        quantity = input("加油量 (L)", original == null ? "" : LedgerEntry.decimal(original.quantity()), true);
        odometer = input("仪表里程 (km)", original == null ? "" : LedgerEntry.decimal(original.odometer()), true);
        discount = input("优惠金额", original == null || original.discountCents() == null ? ""
                : LedgerEntry.amount(original.discountCents()), true);
        note = input("备注（可选）", original == null ? "" : original.note(), false);
        ui.add(fields, note, 6);

        moreToggle = ui.button("", LedgerUi.Action.QUIET, () -> setMoreExpanded(!moreExpanded));
        moreToggle.setMinHeight(ui.dp(36));
        moreToggle.setMinimumHeight(ui.dp(36));
        moreToggle.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        ui.add(fields, moreToggle, 2);

        morePanel = ui.column();
        LinearLayout quantities = ui.row();
        ui.weight(quantities, quantity, 0);
        ui.weight(quantities, odometer, 5);
        ui.add(morePanel, quantities, 2);
        ui.add(morePanel, discount, 5);

        fuelFlags = ui.row();
        fullTank = check("已加满", original != null && original.fullTank());
        lowFuel = check("亮红灯", original != null && original.lowFuel());
        fuelFlags.addView(fullTank);
        fuelFlags.addView(lowFuel);
        ui.add(morePanel, fuelFlags, 0);
        ui.add(fields, morePanel, 0);

        keypadPanel = ui.column();
        addKeypad(keypadPanel);
        Button hideKeypad = ui.button("收起数字键盘", LedgerUi.Action.QUIET, () -> showKeypad(false));
        hideKeypad.setMinHeight(ui.dp(34));
        hideKeypad.setMinimumHeight(ui.dp(34));
        ui.add(keypadPanel, hideKeypad, 2);
        ui.add(fields, keypadPanel, 4);
        errorView = ui.text("", 13, LedgerUi.Tone.INK, false);
        errorView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        errorView.setVisibility(View.GONE);
        ui.add(sheet, errorView, 0);
        LinearLayout actions = ui.row();
        nextButton = ui.button("保存并继续", LedgerUi.Action.NORMAL, () -> persist(true));
        if (original == null) ui.weight(actions, nextButton, 0);
        savedButton = ui.button("保存", LedgerUi.Action.PRIMARY, () -> persist(false));
        ui.weight(actions, savedButton, original == null ? 6 : 0);
        ui.add(sheet, actions, 7);

        dialog.setContentView(sheet);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setGravity(Gravity.BOTTOM);
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setDimAmount(.58f);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        boolean hasExtra = original != null && (original.quantity() != null || original.odometer() != null
                || original.discountCents() != null || original.fullTank() || original.lowFuel());
        setMoreExpanded(hasExtra);
        updateCategory();
        updateDateChips();
        updateAmount();
        showKeypad(true);
    }

    void show() {
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(ui.dp(Math.min(520, ui.activity.getResources().getConfiguration().screenWidthDp)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            if (Build.VERSION.SDK_INT >= 33) {
                window.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                        OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::requestClose);
            }
        }
    }

    void dismiss() { dialog.dismiss(); }

    private void addCategories(LinearLayout fields) {
        LedgerEntry.Category[] options = LedgerEntry.Category.values();
        for (int start = 0; start < options.length; start += 5) {
            LinearLayout line = ui.row();
            for (int index = start; index < start + 5; index++) {
                LedgerEntry.Category value = options[index];
                String label = value == LedgerEntry.Category.TOLL ? "高速" : value.label;
                Button button = ui.categoryButton(label, value, () -> {
                    categoryChanged |= category != value;
                    if (category.hasQuantity() && category != value) quantity.setText("");
                    category = value;
                    updateCategory();
                });
                categories.put(value, button);
                ui.weight(line, button, index == start ? 0 : 4);
            }
            ui.add(fields, line, 5);
        }
    }

    private void updateCategory() {
        categories.forEach((type, button) -> {
            button.setActivated(type == category);
            button.setSelected(type == category);
            button.setContentDescription(type.label + (type == category ? "，已选择" : ""));
        });
        String quantityLabel = category == LedgerEntry.Category.CHARGE ? "充电量 (kWh)" : "加油量 (L)";
        quantity.setHint(quantityLabel);
        quantity.setContentDescription(quantityLabel);
        quantity.setVisibility(category.hasQuantity() ? View.VISIBLE : View.GONE);
        fuelFlags.setVisibility(category == LedgerEntry.Category.FUEL ? View.VISIBLE : View.GONE);
        updateMoreToggleLabel();
    }

    private void setMoreExpanded(boolean expanded) {
        moreExpanded = expanded;
        morePanel.setVisibility(expanded ? View.VISIBLE : View.GONE);
        updateMoreToggleLabel();
    }

    private void updateMoreToggleLabel() {
        String detail = category == LedgerEntry.Category.FUEL ? "加油量/里程/优惠"
                : category == LedgerEntry.Category.CHARGE ? "充电量/里程/优惠" : "里程/优惠";
        moreToggle.setText((moreExpanded ? "收起更多（" : "展开更多（") + detail + (moreExpanded ? "）▴" : "）▾"));
    }

    private void showKeypad(boolean visible) {
        keypadPanel.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible) {
            fields.requestFocus();
            InputMethodManager imm = (InputMethodManager) ui.activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && sheet.getWindowToken() != null) {
                imm.hideSoftInputFromWindow(sheet.getWindowToken(), 0);
            }
        }
    }

    private EditText input(String label, String value, boolean numeric) {
        EditText field = new EditText(ui.dialogs.context());
        field.setHint(label);
        field.setContentDescription(label);
        field.setInputType(numeric ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        field.setMaxLines(numeric ? 1 : 3);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(numeric ? 16 : LedgerEntry.MAX_NOTE)});
        ui.dialogs.styleInput(field);
        field.setTextSize(13);
        field.setText(value);
        field.setOnFocusChangeListener((view, hasFocus) -> {
            if (hasFocus) showKeypad(false);
        });
        return field;
    }

    private int dp(float value) { return ui.dp(value); }

    private CheckBox check(String label, boolean initial) {
        CheckBox box = new CheckBox(ui.dialogs.context());
        box.setText(label);
        box.setMinHeight(ui.dp(42));
        box.setChecked(initial);
        return box;
    }

    private String dateLabel() {
        return when.format(LedgerEntry.DISPLAY_TIME) + " ▾";
    }

    private void setQuickDate(LocalDate target) {
        when = LocalDateTime.of(target, when.toLocalTime());
        dateChanged = true;
        updateDateChips();
    }

    private void updateDateChips() {
        LocalDate today = LocalDate.now();
        LocalDate selected = when.toLocalDate();
        boolean isToday = selected.equals(today);
        boolean isYesterday = selected.equals(today.minusDays(1));
        todayChip.setActivated(isToday);
        todayChip.setSelected(isToday);
        yesterdayChip.setActivated(isYesterday);
        yesterdayChip.setSelected(isYesterday);
        date.setText(dateLabel());
    }

    private void pickWhen() {
        new DatePickerDialog(ui.dialogs.context(), (picker, year, month, day) ->
                new TimePickerDialog(ui.dialogs.context(), (time, hour, minute) -> {
                    when = LocalDateTime.of(year, month + 1, day, hour, minute);
                    dateChanged = true;
                    updateDateChips();
                }, when.getHour(), when.getMinute(), true).show(),
                when.getYear(), when.getMonthValue() - 1, when.getDayOfMonth()).show();
    }

    private void addKeypad(LinearLayout fields) {
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", ".", "0", "⌫"};
        for (int start = 0; start < keys.length; start += 3) {
            LinearLayout line = ui.row();
            for (int index = start; index < start + 3; index++) {
                String key = keys[index];
                Button button = ui.button(key, LedgerUi.Action.NORMAL, () -> enter(key));
                button.setTextSize(19);
                if ("⌫".equals(key)) {
                    button.setContentDescription("删除最后一位，长按清空金额");
                    button.setOnLongClickListener(view -> {
                        keypadChanged = true;
                        amount = "";
                        updateAmount();
                        return true;
                    });
                }
                ui.weight(line, button, index == start ? 0 : 5);
            }
            ui.add(fields, line, 4);
        }
    }

    private void enter(String key) {
        String next = "⌫".equals(key) ? amount.substring(0, Math.max(0, amount.length() - 1))
                : ".".equals(key) && amount.isEmpty() ? "0." : amount + key;
        next = next.replaceFirst("^0+(?=[0-9])", "");
        if (!next.matches("[0-9]{0,6}(\\.[0-9]{0,2})?")) return;
        keypadChanged = true;
        amount = next;
        updateAmount();
        errorView.setVisibility(View.GONE);
    }

    private void updateAmount() {
        amountView.setText(ui.activity.getString(R.string.ledger_display_amount, amount.isEmpty() ? "0.00" : amount));
        amountView.setContentDescription("实付金额 " + amountView.getText());
    }

    private void persist(boolean keepOpen) {
        if (saving) return;
        LedgerEntry entry;
        try {
            entry = new LedgerEntry(id, when, category, LedgerEntry.parseCents(amount.endsWith(".") ? amount + "0" : amount, "实付金额"),
                    category.hasQuantity() ? LedgerEntry.optionalDecimal(value(quantity), "加油量或充电量") : null,
                    LedgerEntry.optionalDecimal(value(odometer), "仪表里程"), LedgerEntry.optionalCents(value(discount), "优惠金额"), value(note),
                    category == LedgerEntry.Category.FUEL && fullTank.isChecked(),
                    category == LedgerEntry.Category.FUEL && lowFuel.isChecked());
        } catch (IllegalArgumentException error) {
            showError(error.getMessage());
            return;
        }
        setSaving(true);
        save.submit(entry, original != null, () -> {
            if (!dialog.isShowing()) return;
            if (!keepOpen) {
                dialog.dismiss();
                return;
            }
            setSaving(false);
            id = UUID.randomUUID();
            amount = "";
            quantity.setText("");
            odometer.setText("");
            discount.setText("");
            note.setText("");
            fullTank.setChecked(false);
            lowFuel.setChecked(false);
            when = LocalDateTime.now().withSecond(0).withNano(0);
            keypadChanged = dateChanged = categoryChanged = false;
            updateDateChips();
            updateAmount();
            showKeypad(true);
        }, problem -> {
            setSaving(false);
            showError(problem);
        });
    }

    private void setSaving(boolean busy) {
        saving = busy;
        nextButton.setEnabled(!busy);
        savedButton.setEnabled(!busy);
        errorView.setVisibility(View.GONE);
    }

    private void showError(String message) {
        errorView.setText(message);
        errorView.setVisibility(View.VISIBLE);
    }

    private void requestClose() {
        if (saving) return;
        boolean changed = keypadChanged || dateChanged || categoryChanged || (original == null
                ? !value(quantity).isEmpty() || !value(odometer).isEmpty() || !value(discount).isEmpty() || !value(note).isEmpty()
                        || fullTank.isChecked() || lowFuel.isChecked()
                : !value(quantity).equals(LedgerEntry.decimal(original.quantity()))
                        || !value(odometer).equals(LedgerEntry.decimal(original.odometer()))
                        || !value(discount).equals(original.discountCents() == null ? "" : LedgerEntry.amount(original.discountCents()))
                        || !value(note).equals(original.note()) || fullTank.isChecked() != original.fullTank()
                        || lowFuel.isChecked() != original.lowFuel());
        if (!changed) dialog.dismiss();
        else ui.dialogs.builder().setTitle("放弃本次修改？").setNegativeButton("继续填写", null)
                .setPositiveButton("放弃", (answer, button) -> dialog.dismiss()).show();
    }

    private static String value(EditText field) { return field.getText().toString(); }
}
