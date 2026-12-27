package com.otrong.carcontrol.phone;

import android.app.Dialog;
import android.content.Context;
import android.os.Build;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;

import com.otrong.carcontrol.appearance.ThemeStyles;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * MIUIX 28dp floating frosted-glass bottom sheet unifying Car Ledger fuel/electricity unit prices,
 * vehicle battery/tank capacities, and CSV data backup/migration.
 *
 * <p>When opened from the Ledger page top-right settings button ({@code initialFocus == null}),
 * starts in single-screen overview mode showing all configured unit prices/capacities alongside
 * CSV import/export actions without pre-expanding the numeric keypad. Tapping any value slot
 * smoothly expands the built-in crystal numeric keypad (zero system IME bounce). When opened from
 * {@link LedgerEditor} ({@code initialFocus != null}), focuses the target slot with the keypad
 * immediately active.
 */
final class LedgerSettingsSheet {

    enum Slot {
        PEAK_ELEC,
        VALLEY_ELEC,
        BATTERY_KWH,
        FUEL_PRICE,
        FUEL_TANK_L
    }

    interface DataTransferActions {
        void onImportCsv();
        void onExportCsv();
        boolean isBusy();
    }

    static final class SheetViewState {
        private final boolean keypadVisible;
        private final boolean transferVisible;
        private final boolean saveVisible;
        private final boolean transferButtonsEnabled;
        private final String closeButtonLabel;
        private final String hintCopy;

        SheetViewState(
                boolean keypadVisible,
                boolean transferVisible,
                boolean saveVisible,
                boolean transferButtonsEnabled,
                String closeButtonLabel,
                String hintCopy) {
            this.keypadVisible = keypadVisible;
            this.transferVisible = transferVisible;
            this.saveVisible = saveVisible;
            this.transferButtonsEnabled = transferButtonsEnabled;
            this.closeButtonLabel = closeButtonLabel;
            this.hintCopy = hintCopy;
        }

        boolean keypadVisible() { return keypadVisible; }
        boolean transferVisible() { return transferVisible; }
        boolean saveVisible() { return saveVisible; }
        boolean transferButtonsEnabled() { return transferButtonsEnabled; }
        String closeButtonLabel() { return closeButtonLabel; }
        String hintCopy() { return hintCopy; }
    }

    static SheetViewState resolveViewState(
            Slot activeSlot,
            boolean hasUnsavedChanges,
            boolean hasTransferActions,
            boolean transferBusy) {
        boolean editing = activeSlot != null;
        boolean keypadVisible = editing;
        boolean transferVisible = hasTransferActions && !editing;
        boolean saveVisible = editing || hasUnsavedChanges;
        boolean transferEnabled = hasTransferActions && !transferBusy;
        String closeLabel = (editing || hasUnsavedChanges) ? "取消" : "关闭";
        String hint = editing
                ? "设置后记账可按峰谷电度数、加油升数或起始/结束百分比自动计算金额；各标号油价独立记忆。"
                : "轻点上方任一单价或容量卡片即可修改；各标号油价独立记忆，切换标号自动调取。";
        return new SheetViewState(
                keypadVisible,
                transferVisible,
                saveVisible,
                transferEnabled,
                closeLabel,
                hint);
    }

    private final LedgerUi ui;
    private final LedgerPricing.Config initialConfig;
    private final Consumer<LedgerPricing.Config> onSave;
    private final DataTransferActions transferActions;
    private final Dialog dialog;

    private final LinearLayout sheet;
    private final LinearLayout peakSlotCard, valleySlotCard, batterySlotCard, fuelPriceSlotCard, tankSlotCard;
    private final TextView peakSlotLabel, peakSlotValue;
    private final TextView valleySlotLabel, valleySlotValue;
    private final TextView batterySlotLabel, batterySlotValue;
    private final TextView fuelPriceSlotLabel, fuelPriceSlotValue;
    private final TextView tankSlotLabel, tankSlotValue;
    private final EnumMap<LedgerPricing.FuelGrade, Button> gradeButtons =
            new EnumMap<>(LedgerPricing.FuelGrade.class);
    private final TextView pricingHintView;
    private final LinearLayout keypadPanel;
    private final LinearLayout transferSection;
    private final Button cancelBtn, nextSlotButton, saveButton;
    private final Button importCsvButton, exportCsvButton;
    private final TextView errorView;

    private LedgerPricing.FuelGrade activeGrade;
    private final EnumMap<LedgerPricing.FuelGrade, String> fuelPriceTexts =
            new EnumMap<>(LedgerPricing.FuelGrade.class);
    private String peakText;
    private String valleyText;
    private String batteryText;
    private String tankText;
    private Slot activeSlot;
    private boolean transferBusy;

    LedgerSettingsSheet(
            LedgerUi ui,
            LedgerPricing.Config config,
            String vehicleDisplayName,
            LedgerPricing.FuelGrade preferredFuelGrade,
            Slot initialFocus,
            Consumer<LedgerPricing.Config> onSave,
            Runnable onDismissed) {
        this(ui, config, vehicleDisplayName, preferredFuelGrade, initialFocus, null, onSave, onDismissed);
    }

    LedgerSettingsSheet(
            LedgerUi ui,
            LedgerPricing.Config config,
            String vehicleDisplayName,
            LedgerPricing.FuelGrade preferredFuelGrade,
            Slot initialFocus,
            DataTransferActions transferActions,
            Consumer<LedgerPricing.Config> onSave,
            Runnable onDismissed) {
        this.ui = ui;
        this.initialConfig = config == null ? LedgerPricing.Config.EMPTY : config;
        this.transferActions = transferActions;
        this.transferBusy = transferActions != null && transferActions.isBusy();
        this.onSave = onSave;

        this.activeGrade = preferredFuelGrade != null ? preferredFuelGrade : this.initialConfig.activeFuelGrade();
        for (LedgerPricing.FuelGrade g : LedgerPricing.FuelGrade.values()) {
            BigDecimal p = this.initialConfig.fuelPrice(g);
            fuelPriceTexts.put(g, p == null ? "" : LedgerPricing.plain(p));
        }
        this.peakText = this.initialConfig.peakElecPrice() == null
                ? "" : LedgerPricing.plain(this.initialConfig.peakElecPrice());
        this.valleyText = this.initialConfig.valleyElecPrice() == null
                ? "" : LedgerPricing.plain(this.initialConfig.valleyElecPrice());
        this.batteryText = this.initialConfig.batteryCapacityKwh() == null
                ? "" : LedgerPricing.plain(this.initialConfig.batteryCapacityKwh());
        this.tankText = this.initialConfig.fuelTankCapacityLiters() == null
                ? "" : LedgerPricing.plain(this.initialConfig.fuelTankCapacityLiters());
        this.activeSlot = initialFocus != null
                ? initialFocus
                : (transferActions == null ? Slot.PEAK_ELEC : null);

        Context context = ui.dialogs.context();
        dialog = new Dialog(context) {
            @SuppressWarnings("deprecation")
            @Override public void onBackPressed() { requestClose(); }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);
        dialog.setOnDismissListener(ignored -> {
            if (onDismissed != null) onDismissed.run();
        });

        sheet = ui.column();
        sheet.setPadding(ui.dp(15), ui.dp(4), ui.dp(15), ui.dp(14));
        sheet.setAccessibilityPaneTitle("账本设置");
        sheet.addView(ui.dragHandleArea(this::requestClose));

        LinearLayout header = ui.row();
        LinearLayout titleWrap = ui.row();
        titleWrap.addView(ui.heading("账本设置", 19.5f));
        if (vehicleDisplayName != null && !vehicleDisplayName.trim().isEmpty()) {
            TextView vehTag = ui.microTag(vehicleDisplayName.trim(), null);
            LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(-2, -2);
            tagLp.setMarginStart(ui.dp(7));
            titleWrap.addView(vehTag, tagLp);
        }
        ui.weight(header, titleWrap, 0);
        cancelBtn = ui.mutedButton("关闭", 0, this::requestClose);
        cancelBtn.setMinHeight(ui.dp(36));
        cancelBtn.setMinimumHeight(ui.dp(36));
        header.addView(cancelBtn);
        ui.add(sheet, header, 0);

        ScrollView scroll = new ScrollView(ui.activity);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout fields = ui.column();
        scroll.addView(fields, new ScrollView.LayoutParams(-1, -2));
        sheet.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Section 1: Charge Peak/Valley Tariffs & Vehicle Battery Capacity
        LinearLayout chargeHeader = ui.row();
        LedgerUi.CategoryBadge chargeBadge = ui.new CategoryBadge(5, 9);
        chargeBadge.setCategory(LedgerEntry.Category.CHARGE);
        chargeHeader.addView(chargeBadge, new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)));
        ui.weight(chargeHeader, ui.text("峰谷电价与电池度数", 13.3f, LedgerUi.Tone.INK, true), 7);
        chargeHeader.addView(ui.microTag("插枪自动记起始%", LedgerEntry.Category.CHARGE));
        ui.add(fields, chargeHeader, 6);

        LinearLayout chargeSlots = ui.row();
        peakSlotLabel = ui.text("峰电 (元/度)", 10.6f, LedgerUi.Tone.MUTED, false);
        peakSlotValue = ui.text("未设置", 14.0f, LedgerUi.Tone.INK, true);
        peakSlotCard = buildSlotCard(peakSlotLabel, peakSlotValue, () -> focusSlot(Slot.PEAK_ELEC));

        valleySlotLabel = ui.text("谷电 (元/度)", 10.6f, LedgerUi.Tone.MUTED, false);
        valleySlotValue = ui.text("未设置", 14.0f, LedgerUi.Tone.INK, true);
        valleySlotCard = buildSlotCard(valleySlotLabel, valleySlotValue, () -> focusSlot(Slot.VALLEY_ELEC));

        batterySlotLabel = ui.text("电池 (kWh)", 10.6f, LedgerUi.Tone.MUTED, false);
        batterySlotValue = ui.text("未设置", 14.0f, LedgerUi.Tone.INK, true);
        batterySlotCard = buildSlotCard(batterySlotLabel, batterySlotValue, () -> focusSlot(Slot.BATTERY_KWH));

        ui.weight(chargeSlots, peakSlotCard, 0);
        ui.weight(chargeSlots, valleySlotCard, 6);
        ui.weight(chargeSlots, batterySlotCard, 6);
        ui.add(fields, chargeSlots, 6);

        // Section 2: Fuel Grade, Unit Price & Fuel Tank Capacity
        LinearLayout fuelHeader = ui.row();
        LedgerUi.CategoryBadge fuelBadge = ui.new CategoryBadge(5, 9);
        fuelBadge.setCategory(LedgerEntry.Category.FUEL);
        fuelHeader.addView(fuelBadge, new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)));
        ui.weight(fuelHeader, ui.text("当前燃油类型、油价与油箱", 13.3f, LedgerUi.Tone.INK, true), 7);
        ui.add(fields, fuelHeader, 10);

        LinearLayout gradeRow = ui.row();
        LedgerPricing.FuelGrade[] grades = LedgerPricing.FuelGrade.values();
        for (int i = 0; i < grades.length; i++) {
            LedgerPricing.FuelGrade g = grades[i];
            Button chip = ui.sceneCapsuleChip(g.shortLabel, 0, LedgerEntry.Category.FUEL, () -> selectGrade(g));
            gradeButtons.put(g, chip);
            ui.weight(gradeRow, chip, i == 0 ? 0 : 5);
        }
        ui.add(fields, gradeRow, 6);

        LinearLayout fuelSlots = ui.row();
        fuelPriceSlotLabel = ui.text("92# 油价 (元/L)", 10.6f, LedgerUi.Tone.MUTED, false);
        fuelPriceSlotValue = ui.text("未设置", 14.0f, LedgerUi.Tone.INK, true);
        fuelPriceSlotCard = buildSlotCard(fuelPriceSlotLabel, fuelPriceSlotValue, () -> focusSlot(Slot.FUEL_PRICE));

        tankSlotLabel = ui.text("油箱容积 (L)", 10.6f, LedgerUi.Tone.MUTED, false);
        tankSlotValue = ui.text("未设置", 14.0f, LedgerUi.Tone.INK, true);
        tankSlotCard = buildSlotCard(tankSlotLabel, tankSlotValue, () -> focusSlot(Slot.FUEL_TANK_L));

        ui.weight(fuelSlots, fuelPriceSlotCard, 0);
        ui.weight(fuelSlots, tankSlotCard, 6);
        ui.add(fields, fuelSlots, 6);

        pricingHintView = ui.text("", 11.1f, LedgerUi.Tone.MUTED, false);
        ui.add(fields, pricingHintView, 6);

        // Section 3: Crystal Numeric Keypad (shown on-demand when a slot is focused)
        keypadPanel = ui.column();
        LinearLayout keypadToolbar = ui.row();
        LinearLayout clearWrap = ui.row();
        Button clearSlotBtn = ui.mutedButton("清空当前项", 0, this::clearCurrentSlot);
        clearSlotBtn.setMinHeight(ui.dp(32));
        clearSlotBtn.setMinimumHeight(ui.dp(32));
        clearSlotBtn.setTextSize(12f);
        clearWrap.addView(clearSlotBtn);
        ui.weight(keypadToolbar, clearWrap, 0);

        if (transferActions != null) {
            Button collapseBtn = ui.mutedButton("收起键盘", 0, this::collapseKeypad);
            collapseBtn.setMinHeight(ui.dp(32));
            collapseBtn.setMinimumHeight(ui.dp(32));
            collapseBtn.setTextSize(12f);
            LinearLayout.LayoutParams collapseLp = new LinearLayout.LayoutParams(-2, -2);
            collapseLp.setMarginEnd(ui.dp(4));
            keypadToolbar.addView(collapseBtn, collapseLp);
        }

        nextSlotButton = ui.button("下一项", LedgerUi.Action.QUIET, this::advanceSlot);
        nextSlotButton.setMinHeight(ui.dp(32));
        nextSlotButton.setMinimumHeight(ui.dp(32));
        nextSlotButton.setTextSize(12f);
        keypadToolbar.addView(nextSlotButton);
        ui.add(keypadPanel, keypadToolbar, 2);
        addKeypad(keypadPanel);
        ui.add(fields, keypadPanel, 4);

        // Section 4: CSV Data Backup & Migration (consolidated from main page bottom card)
        transferSection = ui.column();
        if (transferActions != null) {
            LinearLayout transferHeader = ui.row();
            transferHeader.addView(ui.walletIcon(), new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));
            ui.weight(transferHeader, ui.text("数据备份与迁移", 13.3f, LedgerUi.Tone.INK, true), 7);
            transferHeader.addView(ui.microTag("本地加密沙盒", null));
            ui.add(transferSection, transferHeader, 0);

            LinearLayout transferActionsRow = ui.row();
            importCsvButton = ui.button("导入 CSV", LedgerUi.Action.NORMAL, () -> triggerDataTransfer(false));
            importCsvButton.setMinHeight(ui.dp(43));
            importCsvButton.setMinimumHeight(ui.dp(43));
            exportCsvButton = ui.button("导出全部 CSV", LedgerUi.Action.NORMAL, () -> triggerDataTransfer(true));
            exportCsvButton.setMinHeight(ui.dp(43));
            exportCsvButton.setMinimumHeight(ui.dp(43));
            ui.weight(transferActionsRow, importCsvButton, 0);
            ui.weight(transferActionsRow, exportCsvButton, 6);
            ui.add(transferSection, transferActionsRow, 7);

            ui.add(transferSection, ui.text(
                    "导入时自动预览新增、重复与异常行；导出包含全部车型与分类明细。",
                    11.1f, LedgerUi.Tone.MUTED, false), 5);
        } else {
            importCsvButton = null;
            exportCsvButton = null;
            transferSection.setVisibility(View.GONE);
        }
        ui.add(fields, transferSection, 12);

        errorView = ui.text("", 12.3f, LedgerUi.Tone.DANGER, true);
        errorView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        errorView.setVisibility(View.GONE);
        ui.add(sheet, errorView, 4);

        saveButton = ui.button("保存设置", LedgerUi.Action.PRIMARY, this::commitSave);
        ui.add(sheet, saveButton, 7);

        dialog.setContentView(sheet);

        ui.theme.bind(sheet, (v, palette) -> applyStyles(palette));
        refreshTextsAndStyles();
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

    void dismiss() {
        if (dialog.isShowing()) {
            dialog.dismiss();
        }
    }

    void setTransferBusy(boolean busy) {
        this.transferBusy = busy;
        if (importCsvButton != null && exportCsvButton != null) {
            boolean enabled = !busy;
            importCsvButton.setEnabled(enabled);
            exportCsvButton.setEnabled(enabled);
        }
    }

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

    private void selectGrade(LedgerPricing.FuelGrade grade) {
        if (activeGrade != grade) {
            sheet.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            activeGrade = grade;
        }
        activeSlot = Slot.FUEL_PRICE;
        errorView.setVisibility(View.GONE);
        refreshTextsAndStyles();
    }

    private void clearCurrentSlot() {
        if (activeSlot == null) return;
        sheet.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        setActiveSlotText("");
        errorView.setVisibility(View.GONE);
        refreshTextsAndStyles();
    }

    private void focusSlot(Slot slot) {
        sheet.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        if (activeSlot == slot && transferActions != null) {
            activeSlot = null;
        } else {
            activeSlot = slot;
        }
        errorView.setVisibility(View.GONE);
        refreshTextsAndStyles();
    }

    private void collapseKeypad() {
        if (activeSlot == null) return;
        sheet.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        activeSlot = null;
        errorView.setVisibility(View.GONE);
        refreshTextsAndStyles();
    }

    private void advanceSlot() {
        sheet.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        if (activeSlot == null) {
            activeSlot = Slot.PEAK_ELEC;
        } else {
            activeSlot = switch (activeSlot) {
                case PEAK_ELEC -> Slot.VALLEY_ELEC;
                case VALLEY_ELEC -> Slot.BATTERY_KWH;
                case BATTERY_KWH -> Slot.FUEL_PRICE;
                case FUEL_PRICE -> Slot.FUEL_TANK_L;
                case FUEL_TANK_L -> Slot.PEAK_ELEC;
            };
        }
        errorView.setVisibility(View.GONE);
        refreshTextsAndStyles();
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
                                enterKey(LedgerAnalytics.KEY_BACKSPACE);
                            },
                            () -> {
                                sheet.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                                clearCurrentSlot();
                            });
                    keyView = backspaceBtn;
                } else {
                    keyView = ui.crystalKeypadDigitButton(key, () -> {
                        sheet.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        enterKey(key);
                    });
                }
                ui.weight(line, keyView, index == start ? 0 : 5);
            }
            ui.add(parent, line, 4);
        }
    }

    private String getActiveSlotText() {
        if (activeSlot == null) return "";
        return switch (activeSlot) {
            case PEAK_ELEC -> peakText;
            case VALLEY_ELEC -> valleyText;
            case BATTERY_KWH -> batteryText;
            case FUEL_PRICE -> fuelPriceTexts.getOrDefault(activeGrade, "");
            case FUEL_TANK_L -> tankText;
        };
    }

    private void setActiveSlotText(String value) {
        if (activeSlot == null) return;
        String safe = value == null ? "" : value;
        switch (activeSlot) {
            case PEAK_ELEC -> peakText = safe;
            case VALLEY_ELEC -> valleyText = safe;
            case BATTERY_KWH -> batteryText = safe;
            case FUEL_PRICE -> fuelPriceTexts.put(activeGrade, safe);
            case FUEL_TANK_L -> tankText = safe;
        }
    }

    private void enterKey(String key) {
        if (activeSlot == null) return;
        String current = getActiveSlotText();
        boolean isCapacity = activeSlot == Slot.BATTERY_KWH || activeSlot == Slot.FUEL_TANK_L;
        String next = isCapacity
                ? LedgerPricing.applyCapacityKeypadKey(current, key)
                : LedgerPricing.applyUnitPriceKeypadKey(current, key);
        if (next == null) {
            return;
        }
        setActiveSlotText(next);
        errorView.setVisibility(View.GONE);
        refreshTextsAndStyles();
    }

    private void refreshTextsAndStyles() {
        peakSlotValue.setText(peakText.isEmpty() ? "未设置" : "¥" + peakText);
        valleySlotValue.setText(valleyText.isEmpty() ? "未设置" : "¥" + valleyText);
        batterySlotValue.setText(batteryText.isEmpty() ? "未设置" : batteryText + " kWh");

        fuelPriceSlotLabel.setText(activeGrade.shortLabel + " 油价 (元/L)");
        String fp = fuelPriceTexts.getOrDefault(activeGrade, "");
        fuelPriceSlotValue.setText(fp.isEmpty() ? "未设置" : "¥" + fp);
        tankSlotValue.setText(tankText.isEmpty() ? "未设置" : tankText + " L");

        String nextLabel = activeSlot == null ? "下一项" : switch (activeSlot) {
            case PEAK_ELEC -> "填谷电价";
            case VALLEY_ELEC -> "填电池度数";
            case BATTERY_KWH -> "填油价";
            case FUEL_PRICE -> "填油箱容积";
            case FUEL_TANK_L -> "回峰电价";
        };
        nextSlotButton.setText(nextLabel);

        for (Map.Entry<LedgerPricing.FuelGrade, Button> e : gradeButtons.entrySet()) {
            LedgerPricing.FuelGrade g = e.getKey();
            Button btn = e.getValue();
            boolean sel = g == activeGrade;
            String savedP = fuelPriceTexts.getOrDefault(g, "");
            btn.setText(!savedP.isEmpty() && !sel ? (g.shortLabel + "·" + savedP) : g.shortLabel);
            btn.setActivated(sel);
            btn.setSelected(sel);
        }

        SheetViewState viewState = resolveViewState(
                activeSlot,
                hasUnsavedChanges(),
                transferActions != null,
                transferBusy || (transferActions != null && transferActions.isBusy()));
        cancelBtn.setText(viewState.closeButtonLabel());
        pricingHintView.setText(viewState.hintCopy());
        keypadPanel.setVisibility(viewState.keypadVisible() ? View.VISIBLE : View.GONE);
        transferSection.setVisibility(viewState.transferVisible() ? View.VISIBLE : View.GONE);
        saveButton.setVisibility(viewState.saveVisible() ? View.VISIBLE : View.GONE);
        if (importCsvButton != null && exportCsvButton != null) {
            importCsvButton.setEnabled(viewState.transferButtonsEnabled());
            exportCsvButton.setEnabled(viewState.transferButtonsEnabled());
        }

        applyStyles(ui.currentPalette());
    }

    private void applyStyles(ThemeStyles.Palette rawPalette) {
        boolean day = MiuixUiPrimitives.isDayPalette(rawPalette);
        ThemeStyles.Palette colors = LedgerUi.colors(rawPalette);
        boolean glass = ui.isDrawerGlassEnabled();
        int focusAccent = colors.accent();
        float density = ui.density();

        styleSlot(peakSlotCard, peakSlotLabel, peakSlotValue,
                activeSlot == Slot.PEAK_ELEC, peakText.isEmpty(), focusAccent, colors, day, glass, density);
        styleSlot(valleySlotCard, valleySlotLabel, valleySlotValue,
                activeSlot == Slot.VALLEY_ELEC, valleyText.isEmpty(), focusAccent, colors, day, glass, density);
        styleSlot(batterySlotCard, batterySlotLabel, batterySlotValue,
                activeSlot == Slot.BATTERY_KWH, batteryText.isEmpty(), focusAccent, colors, day, glass, density);
        styleSlot(fuelPriceSlotCard, fuelPriceSlotLabel, fuelPriceSlotValue,
                activeSlot == Slot.FUEL_PRICE, fuelPriceTexts.getOrDefault(activeGrade, "").isEmpty(),
                focusAccent, colors, day, glass, density);
        styleSlot(tankSlotCard, tankSlotLabel, tankSlotValue,
                activeSlot == Slot.FUEL_TANK_L, tankText.isEmpty(), focusAccent, colors, day, glass, density);

        for (Button btn : gradeButtons.values()) {
            ui.styleSceneCapsule(btn, 0, LedgerEntry.Category.FUEL, rawPalette);
        }
        ui.styleSlotAdvanceButton(nextSlotButton, null, rawPalette);
        ui.styleCategoryPrimaryButton(saveButton, null, rawPalette);
    }

    private void styleSlot(
            LinearLayout card,
            TextView label,
            TextView value,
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
        label.setTextColor(active ? focusColor : colors.muted());
        value.setTextColor(empty ? (active ? focusColor : colors.muted()) : (active ? focusColor : colors.ink()));
        value.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    }

    private void triggerDataTransfer(boolean export) {
        if (transferActions == null || transferBusy || transferActions.isBusy()) {
            return;
        }
        Runnable runTransfer = () -> {
            dialog.dismiss();
            if (export) {
                transferActions.onExportCsv();
            } else {
                transferActions.onImportCsv();
            }
        };
        if (!hasUnsavedChanges()) {
            runTransfer.run();
            return;
        }
        ui.dialogs.builder()
                .setTitle("先保存已修改的账本设置？")
                .setPositiveButton("保存并继续", (d, w) -> {
                    if (commitSave()) {
                        if (export) {
                            transferActions.onExportCsv();
                        } else {
                            transferActions.onImportCsv();
                        }
                    }
                })
                .setNeutralButton("放弃修改", (d, w) -> runTransfer.run())
                .setNegativeButton("返回", null)
                .show();
    }

    private boolean commitSave() {
        LedgerPricing.Config updated;
        try {
            BigDecimal peak = LedgerPricing.parseOptionalUnitPrice(peakText, "峰电单价");
            BigDecimal valley = LedgerPricing.parseOptionalUnitPrice(valleyText, "谷电单价");
            BigDecimal battery = LedgerPricing.parseOptionalCapacity(batteryText, "电池度数");
            BigDecimal tank = LedgerPricing.parseOptionalCapacity(tankText, "油箱容积");

            EnumMap<LedgerPricing.FuelGrade, BigDecimal> prices = new EnumMap<>(LedgerPricing.FuelGrade.class);
            for (LedgerPricing.FuelGrade g : LedgerPricing.FuelGrade.values()) {
                BigDecimal p = LedgerPricing.parseOptionalUnitPrice(
                        fuelPriceTexts.get(g), g.shortLabel + " 油价");
                if (p != null) {
                    prices.put(g, p);
                }
            }
            updated = new LedgerPricing.Config(activeGrade, prices, peak, valley, battery, tank);
        } catch (IllegalArgumentException invalid) {
            errorView.setText(invalid.getMessage());
            errorView.setVisibility(View.VISIBLE);
            return false;
        }
        if (onSave != null) {
            onSave.accept(updated);
        }
        dialog.dismiss();
        return true;
    }

    private boolean hasUnsavedChanges() {
        if (activeGrade != initialConfig.activeFuelGrade()) return true;
        if (!Objects.equals(peakText,
                initialConfig.peakElecPrice() == null ? "" : LedgerPricing.plain(initialConfig.peakElecPrice()))) {
            return true;
        }
        if (!Objects.equals(valleyText,
                initialConfig.valleyElecPrice() == null ? "" : LedgerPricing.plain(initialConfig.valleyElecPrice()))) {
            return true;
        }
        if (!Objects.equals(batteryText,
                initialConfig.batteryCapacityKwh() == null ? "" : LedgerPricing.plain(initialConfig.batteryCapacityKwh()))) {
            return true;
        }
        if (!Objects.equals(tankText,
                initialConfig.fuelTankCapacityLiters() == null ? "" : LedgerPricing.plain(initialConfig.fuelTankCapacityLiters()))) {
            return true;
        }
        for (LedgerPricing.FuelGrade g : LedgerPricing.FuelGrade.values()) {
            String init = initialConfig.fuelPrice(g) == null ? "" : LedgerPricing.plain(initialConfig.fuelPrice(g));
            if (!Objects.equals(fuelPriceTexts.getOrDefault(g, ""), init)) {
                return true;
            }
        }
        return false;
    }

    private void requestClose() {
        if (!hasUnsavedChanges()) {
            dialog.dismiss();
            return;
        }
        ui.dialogs.builder()
                .setTitle("放弃未保存的账本设置？")
                .setNegativeButton("继续设置", null)
                .setPositiveButton("放弃", (d, w) -> dialog.dismiss())
                .show();
    }
}
