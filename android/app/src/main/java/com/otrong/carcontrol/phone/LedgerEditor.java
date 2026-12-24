package com.otrong.carcontrol.phone;

import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;

import com.otrong.carcontrol.appearance.ThemeStyles;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.UUID;
import java.util.function.Consumer;

final class LedgerEditor {
    interface Save {
        void submit(LedgerEntry entry, boolean edit, Runnable saved, Consumer<String> failed);
    }

    private enum KeypadSlot { AMOUNT, QUANTITY, DISCOUNT }

    private final LedgerUi ui;
    private final LedgerEntry original;
    private final Save save;
    private final Dialog dialog;
    private final EnumMap<LedgerEntry.Category, Button> categories = new EnumMap<>(LedgerEntry.Category.class);

    private final LinearLayout sheet, fields, amountPod, slotRow, chargeSceneRow, fuelSceneRow, keypadPanel;
    private final LedgerUi.CategoryBadge heroBadge;
    private final TextView heroCategoryTitle, unitPriceBadge, amountView, errorView;
    private final LinearLayout amountSlotCard, quantitySlotCard, discountSlotCard;
    private final TextView amountSlotLabel, amountSlotValue;
    private final TextView quantitySlotLabel, quantitySlotValue;
    private final TextView discountSlotLabel, discountSlotValue;
    private final Button nextSlotButton;

    private final Button fastChargeChip, homeChargeChip, fullChargeChip;
    private final Button fullTankChip, lowFuelChip;
    private final Button todayChip, yesterdayChip, dateButton, savedButton, nextButton;
    private final EditText odometer, note;

    private UUID id;
    private LedgerEntry.Category category;
    private LocalDateTime when;
    private String amount = "";
    private String quantityText = "";
    private String discountText = "";
    private KeypadSlot activeSlot = KeypadSlot.AMOUNT;

    private boolean fastCharge, homeCharge, fullCharge;
    private boolean fullTank, lowFuel;
    private final boolean initialFastCharge, initialHomeCharge, initialFullCharge;
    private final String initialCleanNote;

    private boolean slotChanged, dateChanged, categoryChanged, flagsChanged, saving;

    LedgerEditor(
            LedgerUi ui,
            LedgerEntry original,
            LedgerEntry.Category preferredCategory,
            Save save,
            Runnable dismissed) {
        this.ui = ui;
        this.original = original;
        this.save = save;

        LocalDateTime now = LocalDateTime.now().withSecond(0).withNano(0);
        id = original == null ? UUID.randomUUID() : original.id();
        when = original == null ? now : original.when();
        category = original != null
                ? original.category()
                : (preferredCategory != null ? preferredCategory : LedgerEntry.Category.CHARGE);
        amount = original == null ? "" : LedgerEntry.amount(original.cents());
        quantityText = original == null ? "" : LedgerEntry.decimal(original.quantity());
        discountText = original == null || original.discountCents() == null
                ? "" : LedgerEntry.amount(original.discountCents());

        if (original != null && original.category() == LedgerEntry.Category.CHARGE) {
            LedgerAnalytics.ParsedChargeNote parsed = LedgerAnalytics.parseChargeNote(original.note());
            fastCharge = parsed.fastCharge();
            homeCharge = parsed.homeCharge();
            fullCharge = parsed.fullCharge();
            initialCleanNote = parsed.cleanNote();
        } else {
            initialCleanNote = original == null ? "" : original.note();
        }
        initialFastCharge = fastCharge;
        initialHomeCharge = homeCharge;
        initialFullCharge = fullCharge;
        fullTank = original != null && original.fullTank();
        lowFuel = original != null && original.lowFuel();

        Context context = ui.dialogs.context();
        dialog = new Dialog(context) {
            @SuppressWarnings("deprecation")
            @Override public void onBackPressed() { requestClose(); }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(ignored -> dismissed.run());

        sheet = ui.column();
        sheet.setPadding(ui.dp(15), ui.dp(4), ui.dp(15), ui.dp(13));
        sheet.setAccessibilityPaneTitle(original == null ? "记一笔" : "编辑账目");
        sheet.addView(ui.dragHandleArea(this::requestClose));

        LinearLayout header = ui.row();
        TextView title = ui.heading(original == null ? "记一笔" : "编辑账目", 19.5f);
        ui.weight(header, title, 0);
        Button closeBtn = ui.button("取消", LedgerUi.Action.QUIET, this::requestClose);
        closeBtn.setMinHeight(ui.dp(36));
        closeBtn.setMinimumHeight(ui.dp(36));
        header.addView(closeBtn);
        ui.add(sheet, header, 0);

        ScrollView scroll = new ScrollView(ui.activity);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        fields = ui.column();
        fields.setFocusableInTouchMode(true);
        scroll.addView(fields, new ScrollView.LayoutParams(-1, -2));
        sheet.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        // 1. Dynamic Hero Energy Amount Pod (tints dynamically with active category)
        amountPod = ui.column();
        amountPod.setPadding(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11));
        LinearLayout podTop = ui.row();
        heroBadge = ui.new CategoryBadge(6, 11);
        podTop.addView(heroBadge, new LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)));
        heroCategoryTitle = ui.text("", 13f, LedgerUi.Tone.INK, true);
        ui.weight(podTop, heroCategoryTitle, 8);
        unitPriceBadge = ui.microTag("", LedgerEntry.Category.CHARGE);
        unitPriceBadge.setVisibility(View.GONE);
        podTop.addView(unitPriceBadge);
        ui.add(amountPod, podTop, 0);

        LinearLayout podMain = ui.row();
        ui.weight(podMain, ui.text("实付金额 (CNY)", 11.5f, LedgerUi.Tone.MUTED, false), 0);
        amountView = ui.text("", 32f, LedgerUi.Tone.ACCENT, true);
        podMain.addView(amountView);
        ui.add(amountPod, podMain, 3);
        ui.clickable(amountPod, 20, () -> focusKeypadSlot(KeypadSlot.AMOUNT));
        ui.add(fields, amountPod, 6);

        // 2. 3-Slot Shared Keypad Focus Strip (Zero IME bounce for Amount / kWh or L / Discount)
        slotRow = ui.row();
        amountSlotLabel = ui.text("实付 (¥)", 10.8f, LedgerUi.Tone.MUTED, false);
        amountSlotValue = ui.text("0.00", 14.5f, LedgerUi.Tone.INK, true);
        amountSlotCard = buildSlotCard(amountSlotLabel, amountSlotValue, () -> focusKeypadSlot(KeypadSlot.AMOUNT));

        quantitySlotLabel = ui.text("充电量 (kWh)", 10.8f, LedgerUi.Tone.MUTED, false);
        quantitySlotValue = ui.text("可选", 14.5f, LedgerUi.Tone.INK, true);
        quantitySlotCard = buildSlotCard(quantitySlotLabel, quantitySlotValue, () -> focusKeypadSlot(KeypadSlot.QUANTITY));

        discountSlotLabel = ui.text("优惠立减 (¥)", 10.8f, LedgerUi.Tone.MUTED, false);
        discountSlotValue = ui.text("可选", 14.5f, LedgerUi.Tone.INK, true);
        discountSlotCard = buildSlotCard(discountSlotLabel, discountSlotValue, () -> focusKeypadSlot(KeypadSlot.DISCOUNT));

        ui.weight(slotRow, amountSlotCard, 0);
        ui.weight(slotRow, quantitySlotCard, 6);
        ui.weight(slotRow, discountSlotCard, 6);
        ui.add(fields, slotRow, 6);

        // 3. 5x2 Category Grid (CHARGE #1!)
        addCategories(fields);

        // 4. Category-Specific Quick Scene Capsules (Charge tags & Fuel tags)
        chargeSceneRow = ui.row();
        fastChargeChip = ui.categoryFilterChip("⚡ 快充/超充", LedgerEntry.Category.CHARGE, () -> {
            fastCharge = !fastCharge;
            if (fastCharge) homeCharge = false;
            flagsChanged = true;
            syncSceneChips();
        });
        homeChargeChip = ui.categoryFilterChip("🏠 家充谷电", LedgerEntry.Category.CHARGE, () -> {
            homeCharge = !homeCharge;
            if (homeCharge) fastCharge = false;
            flagsChanged = true;
            syncSceneChips();
        });
        fullChargeChip = ui.categoryFilterChip("🔋 充至满电", LedgerEntry.Category.CHARGE, () -> {
            fullCharge = !fullCharge;
            flagsChanged = true;
            syncSceneChips();
        });
        ui.weight(chargeSceneRow, fastChargeChip, 0);
        ui.weight(chargeSceneRow, homeChargeChip, 5);
        ui.weight(chargeSceneRow, fullChargeChip, 5);
        ui.add(fields, chargeSceneRow, 6);

        fuelSceneRow = ui.row();
        fullTankChip = ui.categoryFilterChip("⛽ 已加满", LedgerEntry.Category.FUEL, () -> {
            fullTank = !fullTank;
            flagsChanged = true;
            syncSceneChips();
        });
        lowFuelChip = ui.categoryFilterChip("🚨 亮红灯", LedgerEntry.Category.FUEL, () -> {
            lowFuel = !lowFuel;
            flagsChanged = true;
            syncSceneChips();
        });
        ui.weight(fuelSceneRow, fullTankChip, 0);
        ui.weight(fuelSceneRow, lowFuelChip, 6);
        ui.add(fields, fuelSceneRow, 6);

        // 5. Quick Date Bar
        LinearLayout dateRow = ui.row();
        todayChip = ui.chip("今天", () -> setQuickDate(LocalDate.now()));
        yesterdayChip = ui.chip("昨天", () -> setQuickDate(LocalDate.now().minusDays(1)));
        dateButton = ui.button(dateLabel(), LedgerUi.Action.NORMAL, this::pickWhen);
        dateButton.setMinHeight(ui.dp(35));
        dateButton.setMinimumHeight(ui.dp(35));
        dateButton.setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4));
        dateButton.setTextSize(12.5f);
        dateButton.setGravity(Gravity.CENTER);
        dateRow.addView(todayChip);
        LinearLayout.LayoutParams yesterdayBounds = new LinearLayout.LayoutParams(-2, -2);
        yesterdayBounds.setMarginStart(ui.dp(5));
        dateRow.addView(yesterdayChip, yesterdayBounds);
        ui.weight(dateRow, dateButton, 5);
        ui.add(fields, dateRow, 6);

        // 6. Compact Odometer & Note Row (opens system keyboard only when tapped)
        LinearLayout extraInputs = ui.row();
        odometer = input("里程 km (选填)", original == null ? "" : LedgerEntry.decimal(original.odometer()), true);
        note = input("备注（如站点、电卡，选填）", initialCleanNote, false);
        LinearLayout.LayoutParams odoLp = new LinearLayout.LayoutParams(0, -2, 0.40f);
        extraInputs.addView(odometer, odoLp);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(0, -2, 0.60f);
        noteLp.setMarginStart(ui.dp(6));
        extraInputs.addView(note, noteLp);
        ui.add(fields, extraInputs, 6);

        // 7. Ergonomic Built-in Numeric Keypad with Slot Advance Bar
        keypadPanel = ui.column();
        LinearLayout keypadToolbar = ui.row();
        Button hideKeypad = ui.button("收起键盘 ▾", LedgerUi.Action.QUIET, () -> showKeypad(false));
        hideKeypad.setMinHeight(ui.dp(32));
        hideKeypad.setMinimumHeight(ui.dp(32));
        hideKeypad.setTextSize(12f);
        ui.weight(keypadToolbar, hideKeypad, 0);

        nextSlotButton = ui.button("下一项 ⇥", LedgerUi.Action.QUIET, this::advanceKeypadSlot);
        nextSlotButton.setMinHeight(ui.dp(32));
        nextSlotButton.setMinimumHeight(ui.dp(32));
        nextSlotButton.setTextSize(12f);
        keypadToolbar.addView(nextSlotButton);
        ui.add(keypadPanel, keypadToolbar, 2);
        addKeypad(keypadPanel);
        ui.add(fields, keypadPanel, 4);

        errorView = ui.text("", 12.5f, LedgerUi.Tone.DANGER, true);
        errorView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        errorView.setVisibility(View.GONE);
        ui.add(sheet, errorView, 4);

        LinearLayout actions = ui.row();
        nextButton = ui.button("保存再记", LedgerUi.Action.NORMAL, () -> persist(true));
        if (original == null) ui.weight(actions, nextButton, 0);
        savedButton = ui.button("保存账目", LedgerUi.Action.PRIMARY, () -> persist(false));
        ui.weight(actions, savedButton, original == null ? 7 : 0);
        ui.add(sheet, actions, 7);

        dialog.setContentView(sheet);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }

        ui.theme.bind(amountPod, (v, palette) -> styleHeroPodAndSlots(palette));
        updateCategory();
        syncSceneChips();
        updateDateChips();
        updateSlotTexts();
        focusKeypadSlot(KeypadSlot.AMOUNT);
    }

    void show() {
        dialog.show();
        ui.decorateBottomSheet(dialog, sheet);
        Window window = dialog.getWindow();
        if (window != null && Build.VERSION.SDK_INT >= 33) {
            window.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::requestClose);
        }
    }

    void dismiss() { dialog.dismiss(); }

    private LinearLayout buildSlotCard(TextView label, TextView val, Runnable click) {
        LinearLayout box = ui.column();
        box.setPadding(ui.dp(10), ui.dp(7), ui.dp(10), ui.dp(7));
        val.setSingleLine(true);
        ui.add(box, label, 0);
        ui.add(box, val, 2);
        ui.clickable(box, 14, click);
        return box;
    }

    private void focusKeypadSlot(KeypadSlot slot) {
        if (slot == KeypadSlot.QUANTITY && !category.hasQuantity()) {
            slot = KeypadSlot.AMOUNT;
        }
        activeSlot = slot;
        odometer.clearFocus();
        note.clearFocus();
        showKeypad(true);
        syncNextSlotButton();
        styleHeroPodAndSlots(ui.currentPalette());
    }

    private void advanceKeypadSlot() {
        if (activeSlot == KeypadSlot.AMOUNT) {
            focusKeypadSlot(category.hasQuantity() ? KeypadSlot.QUANTITY : KeypadSlot.DISCOUNT);
        } else if (activeSlot == KeypadSlot.QUANTITY) {
            focusKeypadSlot(KeypadSlot.DISCOUNT);
        } else {
            focusKeypadSlot(KeypadSlot.AMOUNT);
        }
    }

    private void syncNextSlotButton() {
        String nextLabel;
        if (activeSlot == KeypadSlot.AMOUNT) {
            nextLabel = category.hasQuantity()
                    ? ("填" + (category == LedgerEntry.Category.CHARGE ? "充电量" : "加油量") + " ⇥")
                    : "填优惠 ⇥";
        } else if (activeSlot == KeypadSlot.QUANTITY) {
            nextLabel = "填优惠 ⇥";
        } else {
            nextLabel = "回实付 ⇥";
        }
        nextSlotButton.setText(nextLabel);
    }

    private void styleHeroPodAndSlots(ThemeStyles.Palette rawPalette) {
        boolean day = MiuixUiPrimitives.isDayPalette(rawPalette);
        ThemeStyles.Palette colors = LedgerUi.colors(rawPalette);
        int catColor = category.colorForDay(day);

        int podFill = LedgerUi.withAlpha(catColor, day ? 0x16 : 0x22);
        int podStroke = LedgerUi.withAlpha(catColor, activeSlot == KeypadSlot.AMOUNT ? (day ? 0x95 : 0xC2) : (day ? 0x42 : 0x58));
        amountPod.setBackground(ui.squircle(podFill, 21, podStroke));
        amountView.setTextColor(catColor);

        styleSingleSlot(amountSlotCard, amountSlotLabel, amountSlotValue,
                activeSlot == KeypadSlot.AMOUNT, amount.isEmpty(), catColor, colors, day);
        styleSingleSlot(quantitySlotCard, quantitySlotLabel, quantitySlotValue,
                activeSlot == KeypadSlot.QUANTITY, quantityText.isEmpty(), catColor, colors, day);
        styleSingleSlot(discountSlotCard, discountSlotLabel, discountSlotValue,
                activeSlot == KeypadSlot.DISCOUNT, discountText.isEmpty(), catColor, colors, day);

        unitPriceBadge.setTextColor(catColor);
        unitPriceBadge.setBackground(ui.squircle(
                LedgerUi.withAlpha(catColor, day ? 0x1F : 0x2E),
                10,
                LedgerUi.withAlpha(catColor, day ? 0x48 : 0x64)));
    }

    private void styleSingleSlot(
            LinearLayout card,
            TextView label,
            TextView value,
            boolean active,
            boolean empty,
            int catColor,
            ThemeStyles.Palette colors,
            boolean day) {
        int fill = active ? LedgerUi.withAlpha(catColor, day ? 0x18 : 0x26) : colors.control();
        int stroke = active ? LedgerUi.withAlpha(catColor, day ? 0x9A : 0xC8) : (day ? 0x14111827 : 0x1AFFFFFF);
        card.setBackground(ui.squircle(fill, 15, stroke));
        label.setTextColor(active ? catColor : colors.muted());
        value.setTextColor(empty ? colors.muted() : (active ? catColor : colors.ink()));
    }

    private void addCategories(LinearLayout parent) {
        LedgerEntry.Category[] options = LedgerEntry.Category.values();
        for (int start = 0; start < options.length; start += 5) {
            LinearLayout line = ui.row();
            for (int index = start; index < Math.min(options.length, start + 5); index++) {
                LedgerEntry.Category value = options[index];
                Button button = ui.categoryButton(value.shortLabel(), value, () -> {
                    if (category != value) {
                        categoryChanged = true;
                        if (category.hasQuantity()) {
                            quantityText = "";
                        }
                        category = value;
                        if (!category.hasQuantity() && activeSlot == KeypadSlot.QUANTITY) {
                            activeSlot = KeypadSlot.AMOUNT;
                        }
                        updateCategory();
                        updateSlotTexts();
                    }
                });
                categories.put(value, button);
                ui.weight(line, button, index == start ? 0 : 5);
            }
            ui.add(parent, line, 6);
        }
    }

    private void updateCategory() {
        categories.forEach((type, button) -> {
            button.setActivated(type == category);
            button.setSelected(type == category);
            button.setContentDescription(type.label + (type == category ? "，已选择" : ""));
        });
        heroBadge.setCategory(category);
        heroCategoryTitle.setText(category.label);

        boolean hasQty = category.hasQuantity();
        quantitySlotCard.setVisibility(hasQty ? View.VISIBLE : View.GONE);
        if (hasQty) {
            String qLabel = category == LedgerEntry.Category.CHARGE ? "⚡ 充电量 (kWh)" : "⛽ 加油量 (L)";
            quantitySlotLabel.setText(qLabel);
        }
        chargeSceneRow.setVisibility(category == LedgerEntry.Category.CHARGE ? View.VISIBLE : View.GONE);
        fuelSceneRow.setVisibility(category == LedgerEntry.Category.FUEL ? View.VISIBLE : View.GONE);
        syncNextSlotButton();
        styleHeroPodAndSlots(ui.currentPalette());
    }

    private void syncSceneChips() {
        setChipActive(fastChargeChip, fastCharge);
        setChipActive(homeChargeChip, homeCharge);
        setChipActive(fullChargeChip, fullCharge);
        setChipActive(fullTankChip, fullTank);
        setChipActive(lowFuelChip, lowFuel);
    }

    private static void setChipActive(Button chip, boolean active) {
        chip.setActivated(active);
        chip.setSelected(active);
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
                : InputType.TYPE_CLASS_TEXT);
        field.setMaxLines(1);
        field.setSingleLine(true);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(numeric ? 12 : LedgerEntry.MAX_NOTE - 24)});
        ui.dialogs.styleInput(field);
        field.setMinHeight(ui.dp(42));
        field.setPadding(ui.dp(11), ui.dp(8), ui.dp(11), ui.dp(8));
        field.setTextSize(12.8f);
        field.setText(value);
        field.setOnFocusChangeListener((view, hasFocus) -> {
            if (hasFocus) showKeypad(false);
        });
        return field;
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
        setChipActive(todayChip, isToday);
        setChipActive(yesterdayChip, isYesterday);
        dateButton.setText(dateLabel());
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

    private void addKeypad(LinearLayout parent) {
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", ".", "0", "⌫"};
        for (int start = 0; start < keys.length; start += 3) {
            LinearLayout line = ui.row();
            for (int index = start; index < start + 3; index++) {
                String key = keys[index];
                Button button = ui.button(key, LedgerUi.Action.NORMAL, () -> {
                    sheet.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    enter(key);
                });
                button.setMinHeight(ui.dp(43));
                button.setMinimumHeight(ui.dp(43));
                button.setTextSize(18.5f);
                if ("⌫".equals(key)) {
                    button.setContentDescription("删除最后一位，长按清空当前项");
                    button.setOnLongClickListener(view -> {
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        clearActiveSlot();
                        return true;
                    });
                }
                ui.weight(line, button, index == start ? 0 : 5);
            }
            ui.add(parent, line, 4);
        }
    }

    private void clearActiveSlot() {
        slotChanged = true;
        switch (activeSlot) {
            case AMOUNT -> amount = "";
            case QUANTITY -> quantityText = "";
            case DISCOUNT -> discountText = "";
        }
        updateSlotTexts();
    }

    private void enter(String key) {
        boolean threeDecimals = activeSlot == KeypadSlot.QUANTITY;
        String current = switch (activeSlot) {
            case AMOUNT -> amount;
            case QUANTITY -> quantityText;
            case DISCOUNT -> discountText;
        };
        String next = LedgerAnalytics.applyKeypadKey(current, key, threeDecimals);
        if (next == null) return;
        slotChanged = true;
        switch (activeSlot) {
            case AMOUNT -> amount = next;
            case QUANTITY -> quantityText = next;
            case DISCOUNT -> discountText = next;
        }
        updateSlotTexts();
        errorView.setVisibility(View.GONE);
    }

    private void updateSlotTexts() {
        String displayAmt = amount.isEmpty() ? "0.00" : amount;
        amountView.setText(ui.activity.getString(R.string.ledger_display_amount, displayAmt));
        amountView.setContentDescription("实付金额 " + amountView.getText());
        amountSlotValue.setText(amount.isEmpty() ? "0.00" : "¥" + amount);

        if (category.hasQuantity()) {
            quantitySlotValue.setText(quantityText.isEmpty()
                    ? "点此输入"
                    : quantityText + " " + category.unitLabel());
        }
        discountSlotValue.setText(discountText.isEmpty() ? "可选" : "¥" + discountText);

        String liveUnit = LedgerAnalytics.formatLiveUnitPrice(category, amount, quantityText);
        if (liveUnit != null) {
            unitPriceBadge.setText(liveUnit);
            unitPriceBadge.setVisibility(View.VISIBLE);
        } else {
            unitPriceBadge.setVisibility(View.GONE);
        }
        styleHeroPodAndSlots(ui.currentPalette());
    }

    private void persist(boolean keepOpen) {
        if (saving) return;
        LedgerEntry entry;
        try {
            String normalizedAmt = amount.endsWith(".") ? amount + "0" : amount;
            String normalizedQty = quantityText.endsWith(".") ? quantityText + "0" : quantityText;
            String normalizedDisc = discountText.endsWith(".") ? discountText + "0" : discountText;
            String finalNote = category == LedgerEntry.Category.CHARGE
                    ? LedgerAnalytics.composeChargeNote(fastCharge, homeCharge, fullCharge, value(note))
                    : value(note).trim();

            entry = new LedgerEntry(
                    id,
                    when,
                    category,
                    LedgerEntry.parseCents(normalizedAmt, "实付金额"),
                    category.hasQuantity() ? LedgerEntry.optionalDecimal(normalizedQty, "加油量或充电量") : null,
                    LedgerEntry.optionalDecimal(value(odometer), "仪表里程"),
                    LedgerEntry.optionalCents(normalizedDisc, "优惠金额"),
                    finalNote,
                    category == LedgerEntry.Category.FUEL && fullTank,
                    category == LedgerEntry.Category.FUEL && lowFuel);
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
            quantityText = "";
            discountText = "";
            odometer.setText("");
            note.setText("");
            fastCharge = homeCharge = fullCharge = false;
            fullTank = lowFuel = false;
            when = LocalDateTime.now().withSecond(0).withNano(0);
            slotChanged = dateChanged = categoryChanged = flagsChanged = false;
            syncSceneChips();
            updateDateChips();
            updateSlotTexts();
            focusKeypadSlot(KeypadSlot.AMOUNT);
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
        boolean changed = slotChanged || dateChanged || categoryChanged || flagsChanged || (original == null
                ? !amount.isEmpty() || !quantityText.isEmpty() || !discountText.isEmpty()
                        || !value(odometer).isEmpty() || !value(note).trim().isEmpty()
                : !value(odometer).equals(LedgerEntry.decimal(original.odometer()))
                        || !value(note).trim().equals(initialCleanNote)
                        || fastCharge != initialFastCharge
                        || homeCharge != initialHomeCharge
                        || fullCharge != initialFullCharge
                        || fullTank != original.fullTank()
                        || lowFuel != original.lowFuel());
        if (!changed) {
            dialog.dismiss();
        } else {
            ui.dialogs.builder()
                    .setTitle("放弃本次修改？")
                    .setNegativeButton("继续填写", null)
                    .setPositiveButton("放弃", (answer, button) -> dialog.dismiss())
                    .show();
        }
    }

    private static String value(EditText field) { return field.getText().toString(); }
}
