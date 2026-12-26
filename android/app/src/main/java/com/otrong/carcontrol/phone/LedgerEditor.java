package com.otrong.carcontrol.phone;

import android.app.Dialog;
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
import android.widget.ImageButton;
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
    private final EnumMap<LedgerEntry.Category, LedgerUi.CategoryTileView> categories =
            new EnumMap<>(LedgerEntry.Category.class);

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
    private String vehicleId;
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
        Button closeBtn = ui.mutedButton("取消", 0, this::requestClose);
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

        // 1. Borderless Neutral Tonal Hero Amount Pod (category badge accent + crisp INK display)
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
        amountView = ui.text("", 32f, LedgerUi.Tone.INK, true);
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
        quantitySlotLabel.setCompoundDrawablePadding(ui.dp(3.5f));
        quantitySlotLabel.setGravity(Gravity.CENTER_VERTICAL);
        quantitySlotValue = ui.text("可选", 14.5f, LedgerUi.Tone.INK, true);
        quantitySlotCard = buildSlotCard(quantitySlotLabel, quantitySlotValue, () -> focusKeypadSlot(KeypadSlot.QUANTITY));

        discountSlotLabel = ui.text("优惠立减 (¥)", 10.8f, LedgerUi.Tone.MUTED, false);
        discountSlotLabel.setCompoundDrawablePadding(ui.dp(3.5f));
        discountSlotLabel.setGravity(Gravity.CENTER_VERTICAL);
        discountSlotValue = ui.text("可选", 14.5f, LedgerUi.Tone.INK, true);
        discountSlotCard = buildSlotCard(discountSlotLabel, discountSlotValue, () -> focusKeypadSlot(KeypadSlot.DISCOUNT));

        ui.weight(slotRow, amountSlotCard, 0);
        ui.weight(slotRow, quantitySlotCard, 6);
        ui.weight(slotRow, discountSlotCard, 6);
        ui.add(fields, slotRow, 6);

        // 3. 5x2 Category Grid with Borderless 30dp Medallion Pedestals (CHARGE #1)
        addCategories(fields);

        // 4. Category-Specific Quick Scene Capsules (borderless single-line glass pills)
        chargeSceneRow = ui.row();
        fastChargeChip = ui.sceneCapsuleChip("快充/超充", R.drawable.ic_ledger_bolt, LedgerEntry.Category.CHARGE, () -> {
            fastCharge = !fastCharge;
            if (fastCharge) homeCharge = false;
            flagsChanged = true;
            syncSceneChips();
        });
        homeChargeChip = ui.sceneCapsuleChip("家充谷电", R.drawable.ic_ledger_home_plug, LedgerEntry.Category.CHARGE, () -> {
            homeCharge = !homeCharge;
            if (homeCharge) fastCharge = false;
            flagsChanged = true;
            syncSceneChips();
        });
        fullChargeChip = ui.sceneCapsuleChip("充至满电", R.drawable.ic_ledger_battery_full, LedgerEntry.Category.CHARGE, () -> {
            fullCharge = !fullCharge;
            flagsChanged = true;
            syncSceneChips();
        });
        ui.weight(chargeSceneRow, fastChargeChip, 0);
        ui.weight(chargeSceneRow, homeChargeChip, 5);
        ui.weight(chargeSceneRow, fullChargeChip, 5);
        ui.add(fields, chargeSceneRow, 6);

        fuelSceneRow = ui.row();
        fullTankChip = ui.sceneCapsuleChip("已加满", R.drawable.ic_ledger_gauge_full, LedgerEntry.Category.FUEL, () -> {
            fullTank = !fullTank;
            flagsChanged = true;
            syncSceneChips();
        });
        lowFuelChip = ui.sceneCapsuleChip("亮红灯", R.drawable.ic_ledger_low_fuel, LedgerEntry.Category.FUEL, () -> {
            lowFuel = !lowFuel;
            flagsChanged = true;
            syncSceneChips();
        });
        ui.weight(fuelSceneRow, fullTankChip, 0);
        ui.weight(fuelSceneRow, lowFuelChip, 6);
        ui.add(fields, fuelSceneRow, 6);

        // 5. Quick Date Bar (aligned with HyperOS Blue accent)
        LinearLayout dateRow = ui.row();
        todayChip = ui.chip("今天", () -> setQuickDate(LocalDate.now()));
        todayChip.setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(4));
        yesterdayChip = ui.chip("昨天", () -> setQuickDate(LocalDate.now().minusDays(1)));
        yesterdayChip.setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(4));
        dateButton = ui.button(dateLabel(), LedgerUi.Action.NORMAL, this::pickWhen);
        dateButton.setMinHeight(ui.dp(35));
        dateButton.setMinimumHeight(ui.dp(35));
        dateButton.setPadding(ui.dp(10.5f), ui.dp(4), ui.dp(9.5f), ui.dp(4));
        dateButton.setTextSize(12.2f);
        dateButton.setGravity(Gravity.CENTER);
        dateRow.addView(todayChip);
        LinearLayout.LayoutParams yesterdayBounds = new LinearLayout.LayoutParams(-2, -2);
        yesterdayBounds.setMarginStart(ui.dp(5));
        dateRow.addView(yesterdayChip, yesterdayBounds);
        ui.weight(dateRow, dateButton, 5);
        ui.add(fields, dateRow, 6);
        vehicleId = original == null ? LedgerVehicles.app(ui).activeVehicleId() : original.vehicleId();
        Button vehicle = ui.button("座驾 · " + LedgerVehicles.label(ui, vehicleId), LedgerUi.Action.QUIET, () -> {});
        vehicle.setOnClickListener(view -> {
            if (saving) return;
            LedgerVehicles.choose(ui, false, true, selected -> {
                vehicleId = selected;
                vehicle.setText("座驾 · " + LedgerVehicles.label(ui, vehicleId));
            });
        });
        ui.add(fields, vehicle, 6);

        // 6. Compact Odometer & Note Row (borderless frosted inputs; opens system keyboard only when tapped)
        LinearLayout extraInputs = ui.row();
        odometer = input("里程 km (选填)", original == null ? "" : LedgerEntry.decimal(original.odometer()), true);
        note = input("备注（如站点、电卡，选填）", initialCleanNote, false);
        LinearLayout.LayoutParams odoLp = new LinearLayout.LayoutParams(0, -2, 0.40f);
        extraInputs.addView(odometer, odoLp);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(0, -2, 0.60f);
        noteLp.setMarginStart(ui.dp(6));
        extraInputs.addView(note, noteLp);
        ui.add(fields, extraInputs, 6);

        // 7. Borderless Tonal Numeric Keypad with Muted Collapse & HyperOS Blue Slot Advance Pill
        keypadPanel = ui.column();
        LinearLayout keypadToolbar = ui.row();
        LinearLayout hideWrap = ui.row();
        Button hideKeypad = ui.mutedButton("收起键盘", R.drawable.ic_chevron_down, () -> showKeypad(false));
        hideKeypad.setMinHeight(ui.dp(32));
        hideKeypad.setMinimumHeight(ui.dp(32));
        hideKeypad.setTextSize(12f);
        hideWrap.addView(hideKeypad);
        ui.weight(keypadToolbar, hideWrap, 0);

        nextSlotButton = ui.button("下一项", LedgerUi.Action.QUIET, this::advanceKeypadSlot);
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
        label.setSingleLine(true);
        val.setSingleLine(true);
        ui.add(box, label, 0);
        ui.add(box, val, 2);
        ui.clickable(box, 16, click);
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
                    ? ("填" + (category == LedgerEntry.Category.CHARGE ? "充电量" : "加油量"))
                    : "填优惠";
        } else if (activeSlot == KeypadSlot.QUANTITY) {
            nextLabel = "填优惠";
        } else {
            nextLabel = "回实付";
        }
        nextSlotButton.setText(nextLabel);
    }

    private void styleHeroPodAndSlots(ThemeStyles.Palette rawPalette) {
        boolean day = MiuixUiPrimitives.isDayPalette(rawPalette);
        ThemeStyles.Palette colors = LedgerUi.colors(rawPalette);
        boolean glass = ui.isDrawerGlassEnabled();
        int catColor = category.colorForDay(day);
        int focusAccent = colors.accent();
        float density = ui.density();

        amountPod.setBackground(ui.squircle(
                LedgerUi.resolveDrawerFrostedFill(day, glass, colors.control()),
                20,
                0));
        amountView.setTextColor(amount.isEmpty() ? colors.muted() : colors.ink());

        styleSingleSlot(amountSlotCard, amountSlotLabel, amountSlotValue,
                0, activeSlot == KeypadSlot.AMOUNT, amount.isEmpty(), focusAccent, colors, day, glass, density);
        int qtyIcon = category == LedgerEntry.Category.CHARGE ? R.drawable.ic_ledger_bolt : R.drawable.ic_ledger_fuel;
        styleSingleSlot(quantitySlotCard, quantitySlotLabel, quantitySlotValue,
                qtyIcon, activeSlot == KeypadSlot.QUANTITY, quantityText.isEmpty(), focusAccent, colors, day, glass, density);
        styleSingleSlot(discountSlotCard, discountSlotLabel, discountSlotValue,
                R.drawable.ic_ledger_discount, activeSlot == KeypadSlot.DISCOUNT, discountText.isEmpty(),
                focusAccent, colors, day, glass, density);

        unitPriceBadge.setTextColor(catColor);
        unitPriceBadge.setBackground(LedgerUi.FrostedGlassPodDrawable.badge(
                catColor, day, glass, ui.dp(10), density));

        ui.styleDateQuickChip(todayChip, category, rawPalette);
        ui.styleDateQuickChip(yesterdayChip, category, rawPalette);
        ui.styleDateCapsuleButton(dateButton, category, rawPalette);
        ui.styleSlotAdvanceButton(nextSlotButton, category, rawPalette);
        ui.styleCategoryPrimaryButton(savedButton, category, rawPalette);
        ui.styleFrostedInput(odometer, category, rawPalette);
        ui.styleFrostedInput(note, category, rawPalette);
    }

    private void styleSingleSlot(
            LinearLayout card,
            TextView label,
            TextView value,
            int labelIconRes,
            boolean active,
            boolean empty,
            int focusColor,
            ThemeStyles.Palette colors,
            boolean day,
            boolean glass,
            float density) {
        if (active) {
            card.setBackground(LedgerUi.FrostedGlassPodDrawable.aurora(
                    focusColor, day, glass, true, ui.dp(16), density));
        } else {
            card.setBackground(ui.squircle(
                    LedgerUi.resolveDrawerFrostedFill(day, glass, colors.control()),
                    16,
                    LedgerUi.resolveDrawerFrostedStroke(day, glass, colors.border())));
        }
        int labelTint = active ? focusColor : colors.muted();
        label.setTextColor(labelTint);
        if (labelIconRes != 0) {
            Drawable icon = ui.activity.getDrawable(labelIconRes).mutate();
            int s = ui.dp(11.5f);
            icon.setBounds(0, 0, s, s);
            icon.setTint(active ? focusColor : colors.muted());
            label.setCompoundDrawablesRelative(icon, null, null, null);
        }
        value.setTextColor(empty ? (active ? focusColor : colors.muted()) : (active ? focusColor : colors.ink()));
    }

    private void addCategories(LinearLayout parent) {
        LedgerEntry.Category[] options = LedgerEntry.Category.values();
        for (int start = 0; start < options.length; start += 5) {
            LinearLayout line = ui.row();
            for (int index = start; index < Math.min(options.length, start + 5); index++) {
                LedgerEntry.Category value = options[index];
                LedgerUi.CategoryTileView tile = ui.categoryTile(value.shortLabel(), value, () -> {
                    if (category != value) {
                        sheet.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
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
                categories.put(value, tile);
                ui.weight(line, tile, index == start ? 0 : 5);
            }
            ui.add(parent, line, 6);
        }
    }

    private void updateCategory() {
        categories.forEach((type, tile) -> tile.setTileSelected(type == category));
        heroBadge.setCategory(category);
        heroCategoryTitle.setText(category.label);

        boolean hasQty = category.hasQuantity();
        quantitySlotCard.setVisibility(hasQty ? View.VISIBLE : View.GONE);
        if (hasQty) {
            String qLabel = category == LedgerEntry.Category.CHARGE ? "充电量 (kWh)" : "加油量 (L)";
            quantitySlotLabel.setText(qLabel);
        }
        chargeSceneRow.setVisibility(category == LedgerEntry.Category.CHARGE ? View.VISIBLE : View.GONE);
        fuelSceneRow.setVisibility(category == LedgerEntry.Category.FUEL ? View.VISIBLE : View.GONE);
        syncNextSlotButton();
        styleHeroPodAndSlots(ui.currentPalette());
    }

    private void syncSceneChips() {
        ThemeStyles.Palette palette = ui.currentPalette();
        setSceneChipActive(fastChargeChip, fastCharge, R.drawable.ic_ledger_bolt, LedgerEntry.Category.CHARGE, palette);
        setSceneChipActive(homeChargeChip, homeCharge, R.drawable.ic_ledger_home_plug, LedgerEntry.Category.CHARGE, palette);
        setSceneChipActive(fullChargeChip, fullCharge, R.drawable.ic_ledger_battery_full, LedgerEntry.Category.CHARGE, palette);
        setSceneChipActive(fullTankChip, fullTank, R.drawable.ic_ledger_gauge_full, LedgerEntry.Category.FUEL, palette);
        setSceneChipActive(lowFuelChip, lowFuel, R.drawable.ic_ledger_low_fuel, LedgerEntry.Category.FUEL, palette);
    }

    private void setSceneChipActive(
            Button chip,
            boolean active,
            int microIconRes,
            LedgerEntry.Category cat,
            ThemeStyles.Palette palette) {
        chip.setActivated(active);
        chip.setSelected(active);
        ui.styleSceneCapsule(chip, microIconRes, cat, palette);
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
        field.setMinimumHeight(ui.dp(42));
        field.setPadding(ui.dp(11), ui.dp(8), ui.dp(11), ui.dp(8));
        field.setTextSize(12.8f);
        field.setText(value);
        field.setOnFocusChangeListener((view, hasFocus) -> {
            if (hasFocus) showKeypad(false);
            ui.styleFrostedInput(field, category, ui.currentPalette());
        });
        return field;
    }

    private String dateLabel() {
        return when.format(LedgerEntry.DISPLAY_TIME);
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
        ThemeStyles.Palette palette = ui.currentPalette();
        ui.styleDateQuickChip(todayChip, category, palette);
        ui.styleDateQuickChip(yesterdayChip, category, palette);
    }

    private void pickWhen() {
        MiuixDateTimeSheet.showDateTimePicker(ui.dialogs, "选择记账时间", when, picked -> {
            when = picked;
            dateChanged = true;
            updateDateChips();
        });
    }

    private void addKeypad(LinearLayout parent) {
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", ".", "0", LedgerAnalytics.KEY_BACKSPACE};
        for (int start = 0; start < keys.length; start += 3) {
            LinearLayout line = ui.row();
            for (int index = start; index < start + 3; index++) {
                String key = keys[index];
                View keyView;
                if (LedgerAnalytics.KEY_BACKSPACE.equals(key)) {
                    ImageButton backspaceBtn = ui.crystalKeypadBackspaceButton(
                            "删除最后一位，长按清空当前项",
                            () -> {
                                sheet.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                                enter(LedgerAnalytics.KEY_BACKSPACE);
                            },
                            () -> {
                                sheet.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                                clearActiveSlot();
                            });
                    keyView = backspaceBtn;
                } else {
                    keyView = ui.crystalKeypadDigitButton(key, () -> {
                        sheet.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        enter(key);
                    });
                }
                ui.weight(line, keyView, index == start ? 0 : 5);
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
                    category == LedgerEntry.Category.FUEL && lowFuel, vehicleId);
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
            if (original == null || vehicleId.equals(original.vehicleId())) {
                dialog.dismiss();
                return;
            }
        }
        ui.dialogs.builder()
                .setTitle("放弃本次修改？")
                .setNegativeButton("继续填写", null)
                .setPositiveButton("放弃", (answer, button) -> dialog.dismiss())
                .show();
    }

    private static String value(EditText field) { return field.getText().toString(); }
}
