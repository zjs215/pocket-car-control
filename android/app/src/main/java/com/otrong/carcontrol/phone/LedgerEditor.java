package com.otrong.carcontrol.phone;

import android.app.Dialog;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

final class LedgerEditor {
    private static final DateTimeFormatter HM_FMT = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final MiuixDateTimeSheet.TimeRangePreset[] CHARGE_SPAN_PRESETS = {
            new MiuixDateTimeSheet.TimeRangePreset("20:30-01:30", 20 * 60 + 30, 60 + 30),
            new MiuixDateTimeSheet.TimeRangePreset("22:00-06:00", 22 * 60, 6 * 60),
            new MiuixDateTimeSheet.TimeRangePreset("18:30-23:30", 18 * 60 + 30, 23 * 60 + 30)
    };

    interface Save {
        void submit(LedgerEntry entry, boolean edit, Runnable saved, Consumer<String> failed);
    }

    interface OpenSettings {
        void open(
                LedgerPricing.FuelGrade preferredGrade,
                LedgerSettingsSheet.Slot initialSlot,
                Consumer<LedgerPricing.Config> onUpdated);
    }

    record EditorContext(
            LedgerPricing.Config pricing,
            VehicleStatus liveVehicleStatus,
            LedgerChargeSessionTracker.PrefillSuggestion plugSuggestion,
            Runnable markPlugSuggestionConsumed,
            OpenSettings openSettings) {
        static final EditorContext EMPTY = new EditorContext(
                LedgerPricing.Config.EMPTY, VehicleStatus.EMPTY, null, null, null);
    }

    private enum KeypadSlot {
        AMOUNT,
        QUANTITY,
        DISCOUNT,
        PEAK_KWH,
        VALLEY_KWH,
        CHARGE_START_PCT,
        CHARGE_END_PCT,
        FUEL_START_PCT,
        FUEL_END_PCT
    }

    private final LedgerUi ui;
    private final LedgerEntry original;
    private EditorContext editorContext;
    private final Save save;
    private final Dialog dialog;
    private final EnumMap<LedgerEntry.Category, LedgerUi.CategoryTileView> categories =
            new EnumMap<>(LedgerEntry.Category.class);
    private final EnumMap<LedgerPricing.FuelGrade, Button> fuelGradeChips =
            new EnumMap<>(LedgerPricing.FuelGrade.class);

    private final LinearLayout sheet, fields, amountPod, slotRow, chargeSceneRow, fuelSceneRow, keypadPanel;
    private final LinearLayout chargeCalcPanel, plugBannerRow, chargeScheduleRow, chargeScheduleCard, fuelCalcPanel;
    private final LedgerUi.CategoryBadge heroBadge;
    private final TextView heroCategoryTitle, unitPriceBadge, amountView, errorView;
    private final LinearLayout amountSlotCard, quantitySlotCard, discountSlotCard;
    private final TextView amountSlotLabel, amountSlotValue;
    private final TextView quantitySlotLabel, quantitySlotValue;
    private final TextView discountSlotLabel, discountSlotValue;

    private final TextView plugBannerTextView, chargeRateSummaryView, chargeCalcHintView;
    private final TextView chargeScheduleTextView, chargeScheduleActionTag;
    private final Button clearPlugBannerBtn, clearChargeSpanBtn, liveChargePctBtn, openChargeSettingsBtn;
    private final LinearLayout peakSlotCard, valleySlotCard, chargeStartPctCard, chargeEndPctCard;
    private final TextView peakSlotLabel, peakSlotValue, valleySlotLabel, valleySlotValue;
    private final TextView chargeStartPctLabel, chargeStartPctValue, chargeEndPctLabel, chargeEndPctValue;

    private final TextView fuelRateSummaryView, fuelCalcHintView;
    private final Button liveFuelPctBtn, openFuelSettingsBtn;
    private final LinearLayout fuelStartPctCard, fuelEndPctCard;
    private final TextView fuelStartPctLabel, fuelStartPctValue, fuelEndPctLabel, fuelEndPctValue;

    private final Button nextSlotButton;
    private final Button fastChargeChip, homeChargeChip, fullChargeChip;
    private final Button fullTankChip, lowFuelChip;
    private final Button todayChip, yesterdayChip, dateButton, savedButton, nextButton;
    private final EditText odometer, note;

    private LedgerPricing.Config pricing;
    private UUID id;
    private LedgerEntry.Category category;
    private LocalDateTime when;
    private String amount = "";
    private String quantityText = "";
    private String discountText = "";
    private String peakKwhText = "";
    private String valleyKwhText = "";
    private String chargeStartPctText = "";
    private String chargeEndPctText = "";
    private String fuelStartPctText = "";
    private String fuelEndPctText = "";
    private Integer chargeSpanStartMin;
    private Integer chargeSpanEndMin;
    private boolean peakValleyManualOverride;
    private LedgerPricing.FuelGrade selectedFuelGrade;
    private boolean fuelGradeExplicit;
    private KeypadSlot activeSlot = KeypadSlot.AMOUNT;

    private boolean amountAutoCalculated;
    private String autoCalcBadgeOverride;
    private boolean plugPrefillActive;
    private String activePlugBannerText = "";

    private boolean fastCharge, homeCharge, fullCharge;
    private boolean fullTank, lowFuel;
    private String vehicleId;
    private final boolean initialFastCharge, initialHomeCharge, initialFullCharge;
    private final String initialPeakKwhText, initialValleyKwhText;
    private final LedgerPricing.FuelGrade initialFuelGrade;
    private final String initialCleanNote;

    private boolean userTouched, saving;

    LedgerEditor(
            LedgerUi ui,
            LedgerEntry original,
            LedgerEntry.Category preferredCategory,
            java.util.function.Function<String, EditorContext> contextForVehicle,
            Save save,
            Runnable dismissed) {
        this.ui = ui;
        this.original = original;
        vehicleId = original == null ? LedgerVehicles.app(ui).activeVehicleId() : original.vehicleId();
        this.editorContext = contextForVehicle.apply(vehicleId);
        this.pricing = this.editorContext.pricing() == null
                ? LedgerPricing.Config.EMPTY
                : this.editorContext.pricing();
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
        selectedFuelGrade = pricing.activeFuelGrade();

        if (original != null && original.category() == LedgerEntry.Category.CHARGE) {
            LedgerAnalytics.ParsedChargeNote parsed = LedgerAnalytics.parseChargeNote(original.note());
            fastCharge = parsed.fastCharge();
            homeCharge = parsed.homeCharge();
            fullCharge = parsed.fullCharge();
            peakKwhText = parsed.peakKwh() == null ? "" : LedgerPricing.plain(parsed.peakKwh());
            valleyKwhText = parsed.valleyKwh() == null ? "" : LedgerPricing.plain(parsed.valleyKwh());
            peakValleyManualOverride = !peakKwhText.isEmpty() || !valleyKwhText.isEmpty();
            initialCleanNote = parsed.cleanNote();
        } else if (original != null && original.category() == LedgerEntry.Category.FUEL) {
            LedgerAnalytics.ParsedFuelNote parsedFuel = LedgerAnalytics.parseFuelNote(original.note());
            if (parsedFuel.fuelGrade() != null) {
                selectedFuelGrade = parsedFuel.fuelGrade();
                fuelGradeExplicit = true;
            }
            initialCleanNote = parsedFuel.fuelGrade() != null ? parsedFuel.cleanNote() : original.note();
        } else {
            initialCleanNote = original == null ? "" : original.note();
        }
        initialFastCharge = fastCharge;
        initialHomeCharge = homeCharge;
        initialFullCharge = fullCharge;
        initialPeakKwhText = peakKwhText;
        initialValleyKwhText = valleyKwhText;
        initialFuelGrade = selectedFuelGrade;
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
        if (editorContext.openSettings() != null) {
            Button settingsBtn = ui.mutedButton("账本设置", 0, this::openSettingsFromHeader);
            settingsBtn.setMinHeight(ui.dp(36));
            settingsBtn.setMinimumHeight(ui.dp(36));
            header.addView(settingsBtn);
        }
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

        // 1. Borderless Neutral Tonal Hero Amount Pod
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

        // 2. 3-Slot Shared Keypad Focus Strip (Amount / kWh or L / Discount)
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

        // 2B. Charge Peak/Valley Time-of-Use & Battery Percentage Auto-Calculation Panel
        chargeCalcPanel = ui.column();
        plugBannerRow = ui.row();
        plugBannerRow.setPadding(ui.dp(11), ui.dp(6), ui.dp(8), ui.dp(6));
        plugBannerRow.setVisibility(View.GONE);
        plugBannerTextView = ui.text("", 11.4f, LedgerUi.Tone.CHARGE, true);
        ui.weight(plugBannerRow, plugBannerTextView, 0);
        clearPlugBannerBtn = ui.mutedButton("清除", 0, this::clearPlugPrefill);
        clearPlugBannerBtn.setMinHeight(ui.dp(26));
        clearPlugBannerBtn.setMinimumHeight(ui.dp(26));
        clearPlugBannerBtn.setPadding(ui.dp(7), ui.dp(1), ui.dp(7), ui.dp(1));
        clearPlugBannerBtn.setTextSize(11f);
        plugBannerRow.addView(clearPlugBannerBtn);
        ui.add(chargeCalcPanel, plugBannerRow, 0);

        LinearLayout chargeCalcHeader = ui.row();
        chargeRateSummaryView = ui.text("", 11.1f, LedgerUi.Tone.MUTED, false);
        chargeRateSummaryView.setSingleLine(true);
        chargeRateSummaryView.setEllipsize(TextUtils.TruncateAt.END);
        ui.weight(chargeCalcHeader, chargeRateSummaryView, 0);
        liveChargePctBtn = ui.mutedButton("", 0, this::applyLiveBatteryPercent);
        liveChargePctBtn.setMinHeight(ui.dp(28));
        liveChargePctBtn.setMinimumHeight(ui.dp(28));
        liveChargePctBtn.setPadding(ui.dp(7), ui.dp(1), ui.dp(7), ui.dp(1));
        liveChargePctBtn.setTextSize(11.1f);
        liveChargePctBtn.setVisibility(View.GONE);
        chargeCalcHeader.addView(liveChargePctBtn);

        openChargeSettingsBtn = ui.button("单价与时段", LedgerUi.Action.QUIET, () -> openSettingsSheet(
                null,
                !pricing.hasAnyElecPrice() ? LedgerSettingsSheet.Slot.PEAK_ELEC : LedgerSettingsSheet.Slot.BATTERY_KWH));
        openChargeSettingsBtn.setMinHeight(ui.dp(28));
        openChargeSettingsBtn.setMinimumHeight(ui.dp(28));
        openChargeSettingsBtn.setPadding(ui.dp(7), ui.dp(1), ui.dp(4), ui.dp(1));
        openChargeSettingsBtn.setTextSize(11.3f);
        if (editorContext.openSettings() == null) openChargeSettingsBtn.setVisibility(View.GONE);
        chargeCalcHeader.addView(openChargeSettingsBtn);
        ui.add(chargeCalcPanel, chargeCalcHeader, 2);

        chargeScheduleRow = ui.row();
        chargeScheduleCard = ui.row();
        chargeScheduleCard.setPadding(ui.dp(10), ui.dp(6), ui.dp(8), ui.dp(6));
        chargeScheduleTextView = ui.text("", 11.3f, LedgerUi.Tone.INK, false);
        chargeScheduleTextView.setSingleLine(true);
        chargeScheduleTextView.setEllipsize(TextUtils.TruncateAt.END);
        ui.weight(chargeScheduleCard, chargeScheduleTextView, 0);
        chargeScheduleActionTag = ui.microTag("设充电时段", LedgerEntry.Category.CHARGE);
        LinearLayout.LayoutParams actTagLp = new LinearLayout.LayoutParams(-2, -2);
        actTagLp.setMarginStart(ui.dp(6));
        chargeScheduleCard.addView(chargeScheduleActionTag, actTagLp);
        ui.clickable(chargeScheduleCard, 14, this::pickChargeTimeSpan);
        ui.weight(chargeScheduleRow, chargeScheduleCard, 0);

        clearChargeSpanBtn = ui.mutedButton("按记账时间", 0, this::clearChargeTimeSpan);
        clearChargeSpanBtn.setMinHeight(ui.dp(28));
        clearChargeSpanBtn.setMinimumHeight(ui.dp(28));
        clearChargeSpanBtn.setPadding(ui.dp(7), ui.dp(1), ui.dp(7), ui.dp(1));
        clearChargeSpanBtn.setTextSize(11f);
        clearChargeSpanBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams clearSpanLp = new LinearLayout.LayoutParams(-2, -2);
        clearSpanLp.setMarginStart(ui.dp(4));
        chargeScheduleRow.addView(clearChargeSpanBtn, clearSpanLp);
        ui.add(chargeCalcPanel, chargeScheduleRow, 4);

        LinearLayout peakValleyRow = ui.row();
        peakSlotLabel = ui.text("峰电 (kWh)", 10.6f, LedgerUi.Tone.MUTED, false);
        peakSlotLabel.setCompoundDrawablePadding(ui.dp(3.5f));
        peakSlotLabel.setGravity(Gravity.CENTER_VERTICAL);
        peakSlotValue = ui.text("可选", 13.8f, LedgerUi.Tone.INK, true);
        peakSlotCard = buildSlotCard(peakSlotLabel, peakSlotValue, () -> focusKeypadSlot(KeypadSlot.PEAK_KWH));

        valleySlotLabel = ui.text("谷电 (kWh)", 10.6f, LedgerUi.Tone.MUTED, false);
        valleySlotLabel.setCompoundDrawablePadding(ui.dp(3.5f));
        valleySlotLabel.setGravity(Gravity.CENTER_VERTICAL);
        valleySlotValue = ui.text("可选", 13.8f, LedgerUi.Tone.INK, true);
        valleySlotCard = buildSlotCard(valleySlotLabel, valleySlotValue, () -> focusKeypadSlot(KeypadSlot.VALLEY_KWH));

        ui.weight(peakValleyRow, peakSlotCard, 0);
        ui.weight(peakValleyRow, valleySlotCard, 6);
        ui.add(chargeCalcPanel, peakValleyRow, 5);

        LinearLayout chargePctRow = ui.row();
        chargeStartPctLabel = ui.text("起始电量 (%)", 10.6f, LedgerUi.Tone.MUTED, false);
        chargeStartPctValue = ui.text("可选", 13.8f, LedgerUi.Tone.INK, true);
        chargeStartPctCard = buildSlotCard(chargeStartPctLabel, chargeStartPctValue,
                () -> focusKeypadSlot(KeypadSlot.CHARGE_START_PCT));

        chargeEndPctLabel = ui.text("结束电量 (%)", 10.6f, LedgerUi.Tone.MUTED, false);
        chargeEndPctValue = ui.text("可选", 13.8f, LedgerUi.Tone.INK, true);
        chargeEndPctCard = buildSlotCard(chargeEndPctLabel, chargeEndPctValue,
                () -> focusKeypadSlot(KeypadSlot.CHARGE_END_PCT));

        ui.weight(chargePctRow, chargeStartPctCard, 0);
        ui.weight(chargePctRow, chargeEndPctCard, 6);
        ui.add(chargeCalcPanel, chargePctRow, 5);

        chargeCalcHintView = ui.text("", 11.1f, LedgerUi.Tone.ACCENT, false);
        chargeCalcHintView.setVisibility(View.GONE);
        ui.add(chargeCalcPanel, chargeCalcHintView, 4);
        ui.add(fields, chargeCalcPanel, 5);

        // 2C. Fuel Grade, Unit Price & Tank Percentage Auto-Calculation Panel
        fuelCalcPanel = ui.column();
        LinearLayout fuelCalcHeader = ui.row();
        fuelRateSummaryView = ui.text("", 11.1f, LedgerUi.Tone.MUTED, false);
        fuelRateSummaryView.setSingleLine(true);
        ui.weight(fuelCalcHeader, fuelRateSummaryView, 0);

        liveFuelPctBtn = ui.mutedButton("", 0, this::applyLiveFuelPercent);
        liveFuelPctBtn.setMinHeight(ui.dp(28));
        liveFuelPctBtn.setMinimumHeight(ui.dp(28));
        liveFuelPctBtn.setPadding(ui.dp(7), ui.dp(1), ui.dp(7), ui.dp(1));
        liveFuelPctBtn.setTextSize(11.1f);
        liveFuelPctBtn.setVisibility(View.GONE);
        fuelCalcHeader.addView(liveFuelPctBtn);

        openFuelSettingsBtn = ui.button("油价与油箱", LedgerUi.Action.QUIET, () -> openSettingsSheet(
                selectedFuelGrade,
                !pricing.hasFuelPrice(selectedFuelGrade)
                        ? LedgerSettingsSheet.Slot.FUEL_PRICE
                        : LedgerSettingsSheet.Slot.FUEL_TANK_L));
        openFuelSettingsBtn.setMinHeight(ui.dp(28));
        openFuelSettingsBtn.setMinimumHeight(ui.dp(28));
        openFuelSettingsBtn.setPadding(ui.dp(7), ui.dp(1), ui.dp(4), ui.dp(1));
        openFuelSettingsBtn.setTextSize(11.3f);
        if (editorContext.openSettings() == null) openFuelSettingsBtn.setVisibility(View.GONE);
        fuelCalcHeader.addView(openFuelSettingsBtn);
        ui.add(fuelCalcPanel, fuelCalcHeader, 2);

        LinearLayout fuelGradeRow = ui.row();
        LedgerPricing.FuelGrade[] allGrades = LedgerPricing.FuelGrade.values();
        for (int i = 0; i < allGrades.length; i++) {
            LedgerPricing.FuelGrade g = allGrades[i];
            Button chip = ui.sceneCapsuleChip(g.shortLabel, 0, LedgerEntry.Category.FUEL, () -> selectFuelGrade(g));
            fuelGradeChips.put(g, chip);
            ui.weight(fuelGradeRow, chip, i == 0 ? 0 : 5);
        }
        ui.add(fuelCalcPanel, fuelGradeRow, 3);

        LinearLayout fuelPctRow = ui.row();
        fuelStartPctLabel = ui.text("加油前 (%)", 10.6f, LedgerUi.Tone.MUTED, false);
        fuelStartPctValue = ui.text("可选", 13.8f, LedgerUi.Tone.INK, true);
        fuelStartPctCard = buildSlotCard(fuelStartPctLabel, fuelStartPctValue,
                () -> focusKeypadSlot(KeypadSlot.FUEL_START_PCT));

        fuelEndPctLabel = ui.text("加油后 (%)", 10.6f, LedgerUi.Tone.MUTED, false);
        fuelEndPctValue = ui.text("可选", 13.8f, LedgerUi.Tone.INK, true);
        fuelEndPctCard = buildSlotCard(fuelEndPctLabel, fuelEndPctValue,
                () -> focusKeypadSlot(KeypadSlot.FUEL_END_PCT));

        ui.weight(fuelPctRow, fuelStartPctCard, 0);
        ui.weight(fuelPctRow, fuelEndPctCard, 6);
        ui.add(fuelCalcPanel, fuelPctRow, 5);

        fuelCalcHintView = ui.text("", 11.1f, LedgerUi.Tone.ACCENT, false);
        fuelCalcHintView.setVisibility(View.GONE);
        ui.add(fuelCalcPanel, fuelCalcHintView, 4);
        ui.add(fields, fuelCalcPanel, 5);

        // 3. 5x2 Category Grid with Borderless 30dp Medallion Pedestals (CHARGE #1)
        addCategories(fields);

        // 4. Category-Specific Quick Scene Capsules
        chargeSceneRow = ui.row();
        fastChargeChip = ui.sceneCapsuleChip("快充/超充", R.drawable.ic_ledger_bolt, LedgerEntry.Category.CHARGE, () -> {
            fastCharge = !fastCharge;
            if (fastCharge) {
                homeCharge = false;
                chargeSpanStartMin = null;
                chargeSpanEndMin = null;
                peakValleyManualOverride = false;
                peakKwhText = "";
                valleyKwhText = "";
                if (amountAutoCalculated) {
                    amount = "";
                    amountAutoCalculated = false;
                    autoCalcBadgeOverride = null;
                }
            } else if (canAutoOverwriteAmount()) {
                recalculateChargeScheduleDriven();
            }
            userTouched = true;
            syncSceneChips();
            updateSlotTexts();
        });
        homeChargeChip = ui.sceneCapsuleChip("家充谷电", R.drawable.ic_ledger_home_plug, LedgerEntry.Category.CHARGE, () -> {
            homeCharge = !homeCharge;
            if (homeCharge) {
                fastCharge = false;
                peakValleyManualOverride = false;
                onHomeValleyActivated();
            } else if (!peakValleyManualOverride && canAutoOverwriteAmount()) {
                recalculateChargeScheduleDriven();
            }
            userTouched = true;
            syncSceneChips();
            updateSlotTexts();
        });
        fullChargeChip = ui.sceneCapsuleChip("充至满电", R.drawable.ic_ledger_battery_full, LedgerEntry.Category.CHARGE, () -> {
            fullCharge = !fullCharge;
            userTouched = true;
            if (fullCharge && !chargeStartPctText.isEmpty() && chargeEndPctText.isEmpty()) {
                chargeEndPctText = "100";
                recalculateFromChargePercentage();
            }
            syncSceneChips();
            updateSlotTexts();
        });
        ui.weight(chargeSceneRow, fastChargeChip, 0);
        ui.weight(chargeSceneRow, homeChargeChip, 5);
        ui.weight(chargeSceneRow, fullChargeChip, 5);
        ui.add(fields, chargeSceneRow, 6);

        fuelSceneRow = ui.row();
        fullTankChip = ui.sceneCapsuleChip("已加满", R.drawable.ic_ledger_gauge_full, LedgerEntry.Category.FUEL, () -> {
            fullTank = !fullTank;
            userTouched = true;
            if (fullTank && !fuelStartPctText.isEmpty() && fuelEndPctText.isEmpty()) {
                fuelEndPctText = "100";
                recalculateFromFuelPercentage();
            }
            syncSceneChips();
            updateSlotTexts();
        });
        lowFuelChip = ui.sceneCapsuleChip("亮红灯", R.drawable.ic_ledger_low_fuel, LedgerEntry.Category.FUEL, () -> {
            lowFuel = !lowFuel;
            userTouched = true;
            syncSceneChips();
        });
        ui.weight(fuelSceneRow, fullTankChip, 0);
        ui.weight(fuelSceneRow, lowFuelChip, 6);
        ui.add(fields, fuelSceneRow, 6);

        // 5. Quick Date Bar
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
        Button vehicle = ui.button("座驾 · " + LedgerVehicles.label(ui, vehicleId), LedgerUi.Action.QUIET, () -> {});
        vehicle.setOnClickListener(view -> {
            if (saving) return;
            LedgerVehicles.choose(ui, false, true, selected -> {
                if (saving || selected.equals(vehicleId)) return;
                String manual = amountAutoCalculated ? "" : amount;
                boolean derived = !chargeStartPctText.isEmpty() || !fuelStartPctText.isEmpty();
                if (derived) quantityText = peakKwhText = valleyKwhText = "";
                chargeStartPctText = chargeEndPctText = fuelStartPctText = fuelEndPctText = "";
                chargeSpanStartMin = chargeSpanEndMin = null;
                peakValleyManualOverride = false;
                activePlugBannerText = "";
                plugPrefillActive = amountAutoCalculated = false;
                autoCalcBadgeOverride = null;
                amount = manual;
                vehicleId = selected;
                editorContext = contextForVehicle.apply(selected);
                pricing = editorContext.pricing() == null ? LedgerPricing.Config.EMPTY : editorContext.pricing();
                if (!fuelGradeExplicit) selectedFuelGrade = pricing.activeFuelGrade();
                if (category == LedgerEntry.Category.CHARGE && editorContext.plugSuggestion() != null
                        && quantityText.isEmpty() && peakKwhText.isEmpty() && valleyKwhText.isEmpty() && manual.isEmpty()) {
                    applyInitialPlugSuggestion(editorContext.plugSuggestion());
                } else if (manual.isEmpty()) {
                    recalculateAfterPricingConfigUpdate();
                }
                userTouched = true;
                updateSlotTexts();
                syncSceneChips();
                vehicle.setText("座驾 · " + LedgerVehicles.label(ui, vehicleId));
            });
        });
        ui.add(fields, vehicle, 6);

        // 6. Compact Odometer & Note Row
        LinearLayout extraInputs = ui.row();
        odometer = input("里程 km (选填)", original == null ? "" : LedgerEntry.decimal(original.odometer()), true);
        note = input("备注（如站点、电卡，选填）", initialCleanNote, false);
        LinearLayout.LayoutParams odoLp = new LinearLayout.LayoutParams(0, -2, 0.40f);
        extraInputs.addView(odometer, odoLp);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(0, -2, 0.60f);
        noteLp.setMarginStart(ui.dp(6));
        extraInputs.addView(note, noteLp);
        ui.add(fields, extraInputs, 6);

        // 7. Borderless Tonal Numeric Keypad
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

        // Apply automatic plug-in SOC pre-fill for new charging records when available
        if (original == null && category == LedgerEntry.Category.CHARGE && editorContext.plugSuggestion() != null) {
            applyInitialPlugSuggestion(editorContext.plugSuggestion());
        }

        ui.theme.bind(amountPod, (v, palette) -> styleHeroPodAndSlots(palette));
        updateCategory();
        syncSceneChips();
        updateDateChips();
        updateSlotTexts();
        focusKeypadSlot(resolveDefaultInitialSlot());
    }

    private boolean canAutoOverwriteAmount() {
        return amount.isEmpty() || amountAutoCalculated;
    }

    private boolean hasChargeTimeSpan() {
        return chargeSpanStartMin != null
                && chargeSpanEndMin != null
                && !chargeSpanStartMin.equals(chargeSpanEndMin);
    }

    private void pickChargeTimeSpan() {
        sheet.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        int initStart;
        int initEnd;
        if (hasChargeTimeSpan()) {
            initStart = chargeSpanStartMin;
            initEnd = chargeSpanEndMin;
        } else if (plugPrefillActive
                && editorContext.plugSuggestion() != null
                && editorContext.plugSuggestion().pluggedAtMs() > 0L) {
            LocalTime plugLocal = Instant.ofEpochMilli(editorContext.plugSuggestion().pluggedAtMs())
                    .atZone(ZoneId.systemDefault())
                    .toLocalTime();
            initStart = plugLocal.getHour() * 60 + plugLocal.getMinute();
            initEnd = when.getHour() * 60 + when.getMinute();
            if (initStart == initEnd) {
                initEnd = MiuixDateTimeSheet.clampMinuteOfDay(initStart + 240);
            }
        } else {
            initEnd = when.getHour() * 60 + when.getMinute();
            initStart = MiuixDateTimeSheet.clampMinuteOfDay(initEnd - 180);
        }

        MiuixDateTimeSheet.showTimeRangePicker(
                ui.dialogs,
                "本次充电起止时段（跨峰谷自动拆分算费）",
                initStart,
                initEnd,
                CHARGE_SPAN_PRESETS,
                (pickedStart, pickedEnd) -> {
                    chargeSpanStartMin = pickedStart;
                    chargeSpanEndMin = pickedEnd;
                    fastCharge = false;
                    peakValleyManualOverride = false;
                    userTouched = true;
                    if (canAutoOverwriteAmount()) {
                        recalculateChargeScheduleDriven();
                    }
                    syncSceneChips();
                    updateSlotTexts();
                });
    }

    private void clearChargeTimeSpan() {
        if (!hasChargeTimeSpan()) return;
        sheet.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        chargeSpanStartMin = null;
        chargeSpanEndMin = null;
        peakValleyManualOverride = false;
        userTouched = true;
        if (canAutoOverwriteAmount()) {
            recalculateChargeScheduleDriven();
        }
        updateSlotTexts();
    }

    private KeypadSlot resolveDefaultInitialSlot() {
        if (original != null) {
            return KeypadSlot.AMOUNT;
        }
        if (category == LedgerEntry.Category.CHARGE && plugPrefillActive && chargeEndPctText.isEmpty()) {
            return KeypadSlot.CHARGE_END_PCT;
        }
        if (category == LedgerEntry.Category.FUEL && pricing.hasFuelPrice(selectedFuelGrade) && amount.isEmpty()) {
            return KeypadSlot.QUANTITY;
        }
        return KeypadSlot.AMOUNT;
    }

    private void applyInitialPlugSuggestion(LedgerChargeSessionTracker.PrefillSuggestion suggestion) {
        plugPrefillActive = true;
        activePlugBannerText = suggestion.bannerText();
        chargeStartPctText = String.valueOf(suggestion.startPercent());
        if (suggestion.endPercent() != null && suggestion.endPercent() > suggestion.startPercent()) {
            chargeEndPctText = String.valueOf(suggestion.endPercent());
            if (suggestion.endPercent() == 100) {
                fullCharge = true;
            }
            recalculateFromChargePercentage();
        }
    }

    private void clearPlugPrefill() {
        sheet.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        plugPrefillActive = false;
        activePlugBannerText = "";
        chargeStartPctText = "";
        chargeEndPctText = "";
        chargeSpanStartMin = null;
        chargeSpanEndMin = null;
        peakValleyManualOverride = false;
        peakKwhText = "";
        valleyKwhText = "";
        quantityText = "";
        if (amountAutoCalculated) {
            amount = "";
            amountAutoCalculated = false;
            autoCalcBadgeOverride = null;
        }
        updateSlotTexts();
    }

    private void applyLiveBatteryPercent() {
        VehicleStatus st = editorContext.liveVehicleStatus();
        if (st == null || st.electricPercent() == null) return;
        int soc = st.electricPercent();
        if (soc < 0 || soc > 100) return;
        sheet.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        userTouched = true;

        BigDecimal start = LedgerPricing.parsePositiveQuantityLenient(chargeStartPctText);
        boolean startValidZero = "0".equals(chargeStartPctText.trim());
        if (activeSlot == KeypadSlot.CHARGE_START_PCT
                || (chargeStartPctText.isEmpty() && activeSlot != KeypadSlot.CHARGE_END_PCT)) {
            chargeStartPctText = String.valueOf(soc);
            focusKeypadSlot(KeypadSlot.CHARGE_END_PCT);
        } else if ((start != null && BigDecimal.valueOf(soc).compareTo(start) > 0) || startValidZero) {
            chargeEndPctText = String.valueOf(soc);
            if (soc == 100) fullCharge = true;
        } else {
            chargeEndPctText = String.valueOf(soc);
        }
        recalculateFromChargePercentage();
        syncSceneChips();
        updateSlotTexts();
    }

    private void applyLiveFuelPercent() {
        VehicleStatus st = editorContext.liveVehicleStatus();
        if (st == null || st.fuelPercent() == null) return;
        int pct = st.fuelPercent();
        if (pct < 0 || pct > 100) return;
        sheet.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        userTouched = true;

        if (activeSlot == KeypadSlot.FUEL_START_PCT
                || (fuelStartPctText.isEmpty() && activeSlot != KeypadSlot.FUEL_END_PCT)) {
            fuelStartPctText = String.valueOf(pct);
            focusKeypadSlot(KeypadSlot.FUEL_END_PCT);
        } else {
            fuelEndPctText = String.valueOf(pct);
            if (pct == 100) fullTank = true;
        }
        recalculateFromFuelPercentage();
        syncSceneChips();
        updateSlotTexts();
    }

    private void openSettingsFromHeader() {
        if (category == LedgerEntry.Category.FUEL) {
            openSettingsSheet(selectedFuelGrade, LedgerSettingsSheet.Slot.FUEL_PRICE);
        } else {
            openSettingsSheet(null, LedgerSettingsSheet.Slot.PEAK_ELEC);
        }
    }

    private void openSettingsSheet(LedgerPricing.FuelGrade preferredGrade, LedgerSettingsSheet.Slot initialSlot) {
        if (editorContext.openSettings() == null) return;
        editorContext.openSettings().open(preferredGrade, initialSlot, updated -> {
            this.pricing = updated == null ? LedgerPricing.Config.EMPTY : updated;
            if (!fuelGradeExplicit) {
                selectedFuelGrade = this.pricing.activeFuelGrade();
            }
            recalculateAfterPricingConfigUpdate();
            syncSceneChips();
            updateSlotTexts();
        });
    }

    private void recalculateAfterPricingConfigUpdate() {
        if (category == LedgerEntry.Category.CHARGE) {
            if (!chargeStartPctText.isEmpty() && !chargeEndPctText.isEmpty()) {
                recalculateFromChargePercentage();
            } else if (!peakValleyManualOverride && !quantityText.isEmpty() && canAutoOverwriteAmount()) {
                recalculateChargeFromQuantity();
            } else if (!peakKwhText.isEmpty() || !valleyKwhText.isEmpty()) {
                if (!peakValleyManualOverride && canAutoOverwriteAmount()) {
                    recalculateChargeScheduleDriven();
                } else {
                    recalculateFromPeakValley();
                }
            }
        } else if (category == LedgerEntry.Category.FUEL) {
            if (!fuelStartPctText.isEmpty() && !fuelEndPctText.isEmpty()) {
                recalculateFromFuelPercentage();
            } else if (!quantityText.isEmpty() && (original == null || amountAutoCalculated || amount.isEmpty())) {
                recalculateFuelAmountFromQuantity();
            }
        }
    }

    private void recalculateChargeScheduleDriven() {
        if (!chargeStartPctText.isEmpty() && !chargeEndPctText.isEmpty() && pricing.hasBatteryCapacity()) {
            recalculateFromChargePercentage();
            return;
        }
        if (!quantityText.isEmpty()) {
            recalculateChargeFromQuantity();
            return;
        }
        BigDecimal existingPeak = LedgerPricing.parseNonNegativeQuantityLenient(peakKwhText);
        BigDecimal existingValley = LedgerPricing.parseNonNegativeQuantityLenient(valleyKwhText);
        BigDecimal sum = (existingPeak == null ? BigDecimal.ZERO : existingPeak)
                .add(existingValley == null ? BigDecimal.ZERO : existingValley);
        if (sum.signum() > 0) {
            quantityText = LedgerPricing.plain(sum);
            recalculateChargeFromQuantity();
        }
    }

    private void selectFuelGrade(LedgerPricing.FuelGrade grade) {
        if (selectedFuelGrade != grade || !fuelGradeExplicit) {
            sheet.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            selectedFuelGrade = grade;
            fuelGradeExplicit = true;
            userTouched = true;
            if (!quantityText.isEmpty() && (original == null || amountAutoCalculated || amount.isEmpty())) {
                recalculateFuelAmountFromQuantity();
            }
            updateSlotTexts();
        }
    }

    private void onHomeValleyActivated() {
        if (!chargeStartPctText.isEmpty() && !chargeEndPctText.isEmpty() && pricing.hasBatteryCapacity()) {
            recalculateFromChargePercentage();
            return;
        }
        if (!quantityText.isEmpty() && canAutoOverwriteAmount()) {
            recalculateChargeFromQuantity();
            return;
        }
        if (peakKwhText.isEmpty() && valleyKwhText.isEmpty() && pricing.hasValleyElecPrice()) {
            focusKeypadSlot(KeypadSlot.VALLEY_KWH);
        }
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
        if ((slot == KeypadSlot.PEAK_KWH
                || slot == KeypadSlot.VALLEY_KWH
                || slot == KeypadSlot.CHARGE_START_PCT
                || slot == KeypadSlot.CHARGE_END_PCT)
                && category != LedgerEntry.Category.CHARGE) {
            slot = KeypadSlot.AMOUNT;
        }
        if ((slot == KeypadSlot.FUEL_START_PCT || slot == KeypadSlot.FUEL_END_PCT)
                && category != LedgerEntry.Category.FUEL) {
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
        switch (activeSlot) {
            case CHARGE_START_PCT -> focusKeypadSlot(KeypadSlot.CHARGE_END_PCT);
            case CHARGE_END_PCT -> focusKeypadSlot(KeypadSlot.PEAK_KWH);
            case PEAK_KWH -> focusKeypadSlot(KeypadSlot.VALLEY_KWH);
            case VALLEY_KWH -> focusKeypadSlot(KeypadSlot.DISCOUNT);
            case FUEL_START_PCT -> focusKeypadSlot(KeypadSlot.FUEL_END_PCT);
            case FUEL_END_PCT -> focusKeypadSlot(KeypadSlot.DISCOUNT);
            case AMOUNT -> focusKeypadSlot(category.hasQuantity() ? KeypadSlot.QUANTITY : KeypadSlot.DISCOUNT);
            case QUANTITY -> focusKeypadSlot(KeypadSlot.DISCOUNT);
            case DISCOUNT -> focusKeypadSlot(KeypadSlot.AMOUNT);
        }
    }

    private void syncNextSlotButton() {
        String nextLabel = switch (activeSlot) {
            case CHARGE_START_PCT -> "填结束%";
            case CHARGE_END_PCT -> "填峰电";
            case PEAK_KWH -> "填谷电";
            case VALLEY_KWH -> "填优惠";
            case FUEL_START_PCT -> "填加油后%";
            case FUEL_END_PCT -> "填优惠";
            case AMOUNT -> category.hasQuantity()
                    ? ("填" + (category == LedgerEntry.Category.CHARGE ? "充电量" : "加油量"))
                    : "填优惠";
            case QUANTITY -> "填优惠";
            case DISCOUNT -> "回实付";
        };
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

        int chargeColor = LedgerEntry.Category.CHARGE.colorForDay(day);
        plugBannerRow.setBackground(LedgerUi.FrostedGlassPodDrawable.aurora(
                chargeColor, day, glass, false, ui.dp(14), density));

        boolean spanActive = hasChargeTimeSpan() && !fastCharge;
        if (spanActive) {
            chargeScheduleCard.setBackground(LedgerUi.FrostedGlassPodDrawable.aurora(
                    chargeColor, day, glass, true, ui.dp(14), density));
            chargeScheduleTextView.setTextColor(chargeColor);
        } else {
            chargeScheduleCard.setBackground(ui.squircle(
                    LedgerUi.resolveDrawerFrostedFill(day, glass, colors.control()),
                    14,
                    LedgerUi.resolveDrawerFrostedStroke(day, glass, colors.border())));
            chargeScheduleTextView.setTextColor(fastCharge ? colors.muted() : colors.ink());
        }

        styleSingleSlot(amountSlotCard, amountSlotLabel, amountSlotValue,
                0, activeSlot == KeypadSlot.AMOUNT, amount.isEmpty(), focusAccent, colors, day, glass, density);
        int qtyIcon = category == LedgerEntry.Category.CHARGE ? R.drawable.ic_ledger_bolt : R.drawable.ic_ledger_fuel;
        styleSingleSlot(quantitySlotCard, quantitySlotLabel, quantitySlotValue,
                qtyIcon, activeSlot == KeypadSlot.QUANTITY, quantityText.isEmpty(), focusAccent, colors, day, glass, density);
        styleSingleSlot(discountSlotCard, discountSlotLabel, discountSlotValue,
                R.drawable.ic_ledger_discount, activeSlot == KeypadSlot.DISCOUNT, discountText.isEmpty(),
                focusAccent, colors, day, glass, density);

        styleSingleSlot(peakSlotCard, peakSlotLabel, peakSlotValue,
                R.drawable.ic_ledger_bolt, activeSlot == KeypadSlot.PEAK_KWH, peakKwhText.isEmpty(),
                focusAccent, colors, day, glass, density);
        styleSingleSlot(valleySlotCard, valleySlotLabel, valleySlotValue,
                R.drawable.ic_ledger_home_plug, activeSlot == KeypadSlot.VALLEY_KWH, valleyKwhText.isEmpty(),
                focusAccent, colors, day, glass, density);
        styleSingleSlot(chargeStartPctCard, chargeStartPctLabel, chargeStartPctValue,
                0, activeSlot == KeypadSlot.CHARGE_START_PCT, chargeStartPctText.isEmpty(),
                focusAccent, colors, day, glass, density);
        styleSingleSlot(chargeEndPctCard, chargeEndPctLabel, chargeEndPctValue,
                0, activeSlot == KeypadSlot.CHARGE_END_PCT, chargeEndPctText.isEmpty(),
                focusAccent, colors, day, glass, density);

        styleSingleSlot(fuelStartPctCard, fuelStartPctLabel, fuelStartPctValue,
                0, activeSlot == KeypadSlot.FUEL_START_PCT, fuelStartPctText.isEmpty(),
                focusAccent, colors, day, glass, density);
        styleSingleSlot(fuelEndPctCard, fuelEndPctLabel, fuelEndPctValue,
                0, activeSlot == KeypadSlot.FUEL_END_PCT, fuelEndPctText.isEmpty(),
                focusAccent, colors, day, glass, density);

        for (Map.Entry<LedgerPricing.FuelGrade, Button> e : fuelGradeChips.entrySet()) {
            Button btn = e.getValue();
            boolean sel = e.getKey() == selectedFuelGrade;
            btn.setActivated(sel);
            btn.setSelected(sel);
            ui.styleSceneCapsule(btn, 0, LedgerEntry.Category.FUEL, rawPalette);
        }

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
                        userTouched = true;
                        if (category.hasQuantity()) {
                            quantityText = "";
                            peakKwhText = "";
                            valleyKwhText = "";
                            chargeStartPctText = "";
                            chargeEndPctText = "";
                            chargeSpanStartMin = null;
                            chargeSpanEndMin = null;
                            peakValleyManualOverride = false;
                            fuelStartPctText = "";
                            fuelEndPctText = "";
                            if (amountAutoCalculated) {
                                amount = "";
                                amountAutoCalculated = false;
                                autoCalcBadgeOverride = null;
                            }
                        }
                        category = value;
                        if (category == LedgerEntry.Category.FUEL
                                && original == null
                                && amount.isEmpty()
                                && pricing.hasFuelPrice(selectedFuelGrade)) {
                            activeSlot = KeypadSlot.QUANTITY;
                        } else if (!isSlotValidForCategory(activeSlot)) {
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

    private boolean isSlotValidForCategory(KeypadSlot slot) {
        return switch (slot) {
            case AMOUNT, DISCOUNT -> true;
            case QUANTITY -> category.hasQuantity();
            case PEAK_KWH, VALLEY_KWH, CHARGE_START_PCT, CHARGE_END_PCT -> category == LedgerEntry.Category.CHARGE;
            case FUEL_START_PCT, FUEL_END_PCT -> category == LedgerEntry.Category.FUEL;
        };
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
        boolean isCharge = category == LedgerEntry.Category.CHARGE;
        boolean isFuel = category == LedgerEntry.Category.FUEL;
        chargeCalcPanel.setVisibility(isCharge ? View.VISIBLE : View.GONE);
        fuelCalcPanel.setVisibility(isFuel ? View.VISIBLE : View.GONE);
        chargeSceneRow.setVisibility(isCharge ? View.VISIBLE : View.GONE);
        fuelSceneRow.setVisibility(isFuel ? View.VISIBLE : View.GONE);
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
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(numeric ? 12 : LedgerEntry.MAX_NOTE - 48)});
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
        userTouched = true;
        updateDateChips();
        updateSlotTexts();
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
            userTouched = true;
            if (category == LedgerEntry.Category.CHARGE
                    && !hasChargeTimeSpan()
                    && !peakValleyManualOverride
                    && canAutoOverwriteAmount()) {
                recalculateChargeScheduleDriven();
            }
            updateDateChips();
            updateSlotTexts();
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
        userTouched = true;
        applySlotMutation(activeSlot, "");
        updateSlotTexts();
    }

    private void enter(String key) {
        String current = switch (activeSlot) {
            case AMOUNT -> amount;
            case QUANTITY -> quantityText;
            case DISCOUNT -> discountText;
            case PEAK_KWH -> peakKwhText;
            case VALLEY_KWH -> valleyKwhText;
            case CHARGE_START_PCT -> chargeStartPctText;
            case CHARGE_END_PCT -> chargeEndPctText;
            case FUEL_START_PCT -> fuelStartPctText;
            case FUEL_END_PCT -> fuelEndPctText;
        };
        boolean isPercent = activeSlot == KeypadSlot.CHARGE_START_PCT
                || activeSlot == KeypadSlot.CHARGE_END_PCT
                || activeSlot == KeypadSlot.FUEL_START_PCT
                || activeSlot == KeypadSlot.FUEL_END_PCT;
        boolean threeDecimals = activeSlot == KeypadSlot.QUANTITY
                || activeSlot == KeypadSlot.PEAK_KWH
                || activeSlot == KeypadSlot.VALLEY_KWH;
        String next = isPercent
                ? LedgerPricing.applyPercentKeypadKey(current, key)
                : LedgerAnalytics.applyKeypadKey(current, key, threeDecimals);
        if (next == null) return;
        userTouched = true;
        applySlotMutation(activeSlot, next);
        updateSlotTexts();
        errorView.setVisibility(View.GONE);
    }

    private void applySlotMutation(KeypadSlot slot, String next) {
        switch (slot) {
            case AMOUNT -> {
                amount = next;
                amountAutoCalculated = false;
                autoCalcBadgeOverride = null;
            }
            case QUANTITY -> {
                quantityText = next;
                if (category == LedgerEntry.Category.CHARGE) {
                    chargeStartPctText = "";
                    chargeEndPctText = "";
                    peakValleyManualOverride = false;
                    if (next.trim().isEmpty()) {
                        peakKwhText = "";
                        valleyKwhText = "";
                        if (amountAutoCalculated) {
                            amount = "";
                            amountAutoCalculated = false;
                            autoCalcBadgeOverride = null;
                        }
                    } else if (!fastCharge && canAutoOverwriteAmount() && pricing.hasAnyElecPrice()) {
                        recalculateChargeFromQuantity();
                    } else {
                        peakKwhText = "";
                        valleyKwhText = "";
                        autoCalcBadgeOverride = null;
                    }
                } else if (category == LedgerEntry.Category.FUEL) {
                    fuelStartPctText = "";
                    fuelEndPctText = "";
                    recalculateFuelAmountFromQuantity();
                }
            }
            case DISCOUNT -> {
                discountText = next;
                if (amountAutoCalculated) {
                    if (category == LedgerEntry.Category.FUEL) {
                        recalculateFuelAmountFromQuantity();
                    } else if (category == LedgerEntry.Category.CHARGE) {
                        recalculateFromPeakValley();
                    }
                }
            }
            case PEAK_KWH -> {
                peakKwhText = next;
                fastCharge = false;
                chargeSpanStartMin = null;
                chargeSpanEndMin = null;
                peakValleyManualOverride = !peakKwhText.isEmpty() || !valleyKwhText.isEmpty();
                syncSceneChips();
                reconcilePeakValleyEdit(true);
            }
            case VALLEY_KWH -> {
                valleyKwhText = next;
                fastCharge = false;
                chargeSpanStartMin = null;
                chargeSpanEndMin = null;
                peakValleyManualOverride = !peakKwhText.isEmpty() || !valleyKwhText.isEmpty();
                syncSceneChips();
                reconcilePeakValleyEdit(false);
            }
            case CHARGE_START_PCT -> {
                chargeStartPctText = next;
                recalculateFromChargePercentage();
            }
            case CHARGE_END_PCT -> {
                chargeEndPctText = next;
                if ("100".equals(next)) {
                    fullCharge = true;
                    syncSceneChips();
                }
                recalculateFromChargePercentage();
            }
            case FUEL_START_PCT -> {
                fuelStartPctText = next;
                recalculateFromFuelPercentage();
            }
            case FUEL_END_PCT -> {
                fuelEndPctText = next;
                if ("100".equals(next)) {
                    fullTank = true;
                    syncSceneChips();
                }
                recalculateFromFuelPercentage();
            }
        }
    }

    private void recalculateChargeFromQuantity() {
        BigDecimal totalKwh = LedgerPricing.parsePositiveQuantityLenient(quantityText);
        if (totalKwh == null) {
            peakKwhText = "";
            valleyKwhText = "";
            if (amountAutoCalculated) {
                amount = "";
                amountAutoCalculated = false;
                autoCalcBadgeOverride = null;
            }
            return;
        }
        LedgerPricing.ScheduleChargeCalcResult scheduled = LedgerPricing.calculateScheduledCharge(
                totalKwh,
                pricing,
                when,
                chargeSpanStartMin,
                chargeSpanEndMin,
                fastCharge,
                homeCharge,
                discountText);
        peakKwhText = scheduled.split().peakKwhText();
        valleyKwhText = scheduled.split().valleyKwhText();
        applyScheduledChargeCalcResult(scheduled);
    }

    private void reconcilePeakValleyEdit(boolean editedPeak) {
        LedgerPricing.QuantityCalcResult pctRes = LedgerPricing.computeQuantityFromPercent(
                chargeStartPctText, chargeEndPctText, pricing.batteryCapacityKwh(), "电池度数");
        if (pctRes.valid() && pctRes.quantity() != null) {
            LedgerPricing.PeakValleySplit split = LedgerPricing.adjustRemainderForFixedTotal(
                    pctRes.quantity(), editedPeak ? peakKwhText : valleyKwhText, editedPeak);
            if (split != null) {
                peakKwhText = split.peakKwhText();
                valleyKwhText = split.valleyKwhText();
                recalculateFromPeakValley();
                return;
            }
            chargeStartPctText = "";
            chargeEndPctText = "";
        }
        recalculateFromPeakValley();
    }

    private void recalculateFromChargePercentage() {
        LedgerPricing.QuantityCalcResult res = LedgerPricing.computeQuantityFromPercent(
                chargeStartPctText, chargeEndPctText, pricing.batteryCapacityKwh(), "电池度数");
        if (!res.valid() || res.quantity() == null) {
            if (chargeStartPctText.isEmpty() || chargeEndPctText.isEmpty()) {
                if (amountAutoCalculated) {
                    peakKwhText = "";
                    valleyKwhText = "";
                    quantityText = "";
                    amount = "";
                    amountAutoCalculated = false;
                    autoCalcBadgeOverride = null;
                }
            }
            return;
        }
        quantityText = LedgerPricing.plain(res.quantity());
        if (fastCharge) {
            peakKwhText = "";
            valleyKwhText = "";
            autoCalcBadgeOverride = null;
            return;
        }
        if (peakValleyManualOverride && !hasChargeTimeSpan() && !homeCharge) {
            LedgerPricing.PeakValleySplit preserved = LedgerPricing.allocatePercentTotalToPeakValley(
                    res.quantity(),
                    peakKwhText,
                    valleyKwhText,
                    pricing.peakElecPrice(),
                    pricing.valleyElecPrice(),
                    false,
                    false);
            peakKwhText = preserved.peakKwhText();
            valleyKwhText = preserved.valleyKwhText();
            if (!peakKwhText.isEmpty() || !valleyKwhText.isEmpty()) {
                recalculateFromPeakValley();
            }
            return;
        }
        LedgerPricing.ScheduleChargeCalcResult scheduled = LedgerPricing.calculateScheduledCharge(
                res.quantity(),
                pricing,
                when,
                chargeSpanStartMin,
                chargeSpanEndMin,
                false,
                homeCharge,
                discountText);
        peakKwhText = scheduled.split().peakKwhText();
        valleyKwhText = scheduled.split().valleyKwhText();
        applyScheduledChargeCalcResult(scheduled);
    }

    private void applyScheduledChargeCalcResult(LedgerPricing.ScheduleChargeCalcResult scheduled) {
        LedgerPricing.AutoCalcResult calc = scheduled.calc();
        if (calc.active()) {
            amount = calc.formattedAmount();
            amountAutoCalculated = true;
            String liveUnit = LedgerAnalytics.formatLiveUnitPrice(LedgerEntry.Category.CHARGE, amount, quantityText);
            String prefix = scheduled.badgePrefix();
            autoCalcBadgeOverride = liveUnit != null ? (prefix + " · " + liveUnit) : prefix;
        } else if (amountAutoCalculated) {
            amount = "";
            amountAutoCalculated = false;
            autoCalcBadgeOverride = null;
        }
    }

    private void recalculateFromPeakValley() {
        LedgerPricing.AutoCalcResult calc = LedgerPricing.computePeakValleyCharge(
                peakKwhText,
                valleyKwhText,
                pricing.peakElecPrice(),
                pricing.valleyElecPrice(),
                discountText);
        if (calc.totalQuantity() != null && calc.totalQuantity().signum() > 0) {
            if (activeSlot != KeypadSlot.QUANTITY) {
                quantityText = LedgerPricing.plain(calc.totalQuantity());
            }
        } else if (peakKwhText.isEmpty() && valleyKwhText.isEmpty()) {
            if (chargeStartPctText.isEmpty() && chargeEndPctText.isEmpty() && activeSlot != KeypadSlot.QUANTITY) {
                quantityText = "";
            }
            if (amountAutoCalculated) {
                amount = "";
                amountAutoCalculated = false;
                autoCalcBadgeOverride = null;
            }
            return;
        }
        if (calc.active()) {
            amount = calc.formattedAmount();
            amountAutoCalculated = true;
            String liveUnit = LedgerAnalytics.formatLiveUnitPrice(LedgerEntry.Category.CHARGE, amount, quantityText);
            boolean both = !peakKwhText.isEmpty() && !valleyKwhText.isEmpty();
            String prefix = both
                    ? (hasChargeTimeSpan() ? "跨峰谷时段算费" : "峰谷算费")
                    : (!valleyKwhText.isEmpty() ? "谷电算费" : "峰电算费");
            autoCalcBadgeOverride = liveUnit != null ? (prefix + " · " + liveUnit) : prefix;
        } else if (amountAutoCalculated) {
            amount = "";
            amountAutoCalculated = false;
            autoCalcBadgeOverride = null;
        }
    }

    private void recalculateFromFuelPercentage() {
        LedgerPricing.QuantityCalcResult res = LedgerPricing.computeQuantityFromPercent(
                fuelStartPctText, fuelEndPctText, pricing.fuelTankCapacityLiters(), "油箱容积");
        if (!res.valid() || res.quantity() == null) {
            if ((fuelStartPctText.isEmpty() || fuelEndPctText.isEmpty()) && amountAutoCalculated) {
                quantityText = "";
                amount = "";
                amountAutoCalculated = false;
                autoCalcBadgeOverride = null;
            }
            return;
        }
        quantityText = LedgerPricing.plain(res.quantity());
        recalculateFuelAmountFromQuantity();
    }

    private void recalculateFuelAmountFromQuantity() {
        BigDecimal price = pricing.fuelPrice(selectedFuelGrade);
        if (price == null || price.signum() <= 0) {
            if (amountAutoCalculated) {
                amount = "";
                amountAutoCalculated = false;
            }
            autoCalcBadgeOverride = null;
            return;
        }
        if (quantityText.trim().isEmpty()) {
            if (amountAutoCalculated) {
                amount = "";
                amountAutoCalculated = false;
                autoCalcBadgeOverride = null;
            }
            return;
        }
        LedgerPricing.AutoCalcResult calc = LedgerPricing.computeFuelAmount(quantityText, price, discountText);
        if (calc.active()) {
            amount = calc.formattedAmount();
            amountAutoCalculated = true;
            fuelGradeExplicit = true;
            autoCalcBadgeOverride = selectedFuelGrade.shortLabel + " · ¥" + LedgerPricing.plain(price) + "/L 自动算费";
        }
    }

    private String formatChargeScheduleStripText() {
        if (fastCharge) {
            return "快充/超充模式 · 不按家充峰谷时段拆算";
        }
        if (hasChargeTimeSpan()) {
            LedgerPricing.TimeWindowOverlap overlap =
                    LedgerPricing.computeWindowOverlap(chargeSpanStartMin, chargeSpanEndMin, pricing);
            return "充电 " + LedgerPricing.formatTimeWindowCompact(chargeSpanStartMin, chargeSpanEndMin)
                    + " · " + overlap.formatBreakdownCompact();
        }
        if (homeCharge) {
            return "家充谷电 · 谷时 " + pricing.formatValleyWindowCompact();
        }
        String hm = when.format(HM_FMT);
        if (pricing.isValleyTime(when)) {
            return "按 " + hm + " 谷电时段 (" + pricing.formatValleyWindowCompact() + ")";
        }
        return "按 " + hm + " 峰电时段 (" + pricing.formatPeakWindowCompact() + ")";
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

        // Charge auto-calc panel texts
        if (plugPrefillActive && !activePlugBannerText.isEmpty()) {
            plugBannerTextView.setText(activePlugBannerText);
            plugBannerRow.setVisibility(View.VISIBLE);
        } else {
            plugBannerRow.setVisibility(View.GONE);
        }

        chargeRateSummaryView.setText(pricing.formatChargeSummary());
        chargeScheduleTextView.setText(formatChargeScheduleStripText());
        boolean spanActive = hasChargeTimeSpan() && !fastCharge;
        chargeScheduleActionTag.setText(spanActive ? "改时段" : "设充电时段");
        clearChargeSpanBtn.setVisibility(spanActive ? View.VISIBLE : View.GONE);

        VehicleStatus live = editorContext.liveVehicleStatus();
        if (!plugPrefillActive && live != null && live.electricPercent() != null
                && live.electricPercent() >= 0 && live.electricPercent() <= 100) {
            liveChargePctBtn.setText("当前 " + live.electricPercent() + "%");
            liveChargePctBtn.setVisibility(View.VISIBLE);
        } else {
            liveChargePctBtn.setVisibility(View.GONE);
        }

        peakSlotLabel.setText(pricing.hasPeakElecPrice()
                ? ("峰电 (¥" + LedgerPricing.plain(pricing.peakElecPrice()) + ")")
                : "峰电 (kWh)");
        valleySlotLabel.setText(pricing.hasValleyElecPrice()
                ? ("谷电 (¥" + LedgerPricing.plain(pricing.valleyElecPrice()) + ")")
                : "谷电 (kWh)");
        peakSlotValue.setText(peakKwhText.isEmpty() ? "可选" : peakKwhText + " kWh");
        valleySlotValue.setText(valleyKwhText.isEmpty() ? "可选" : valleyKwhText + " kWh");
        chargeStartPctValue.setText(chargeStartPctText.isEmpty() ? "可选" : chargeStartPctText + "%");
        chargeEndPctValue.setText(chargeEndPctText.isEmpty() ? "可选" : chargeEndPctText + "%");

        String chargeHint = resolveChargeInlineHint();
        if (chargeHint != null) {
            chargeCalcHintView.setText(chargeHint);
            chargeCalcHintView.setVisibility(View.VISIBLE);
        } else {
            chargeCalcHintView.setVisibility(View.GONE);
        }

        // Fuel auto-calc panel texts
        BigDecimal selFuelPrice = pricing.fuelPrice(selectedFuelGrade);
        String fuelSummary = selectedFuelGrade.shortLabel
                + (selFuelPrice != null ? (" ¥" + LedgerPricing.plain(selFuelPrice) + "/L") : " 油价未设")
                + (pricing.hasFuelTankCapacity()
                        ? (" · 油箱 " + LedgerPricing.plain(pricing.fuelTankCapacityLiters()) + " L")
                        : " · 油箱未设");
        fuelRateSummaryView.setText(fuelSummary);
        if (live != null && live.fuelPercent() != null
                && live.fuelPercent() >= 0 && live.fuelPercent() <= 100) {
            liveFuelPctBtn.setText("当前 " + live.fuelPercent() + "%");
            liveFuelPctBtn.setVisibility(View.VISIBLE);
        } else {
            liveFuelPctBtn.setVisibility(View.GONE);
        }
        for (Map.Entry<LedgerPricing.FuelGrade, Button> e : fuelGradeChips.entrySet()) {
            LedgerPricing.FuelGrade g = e.getKey();
            BigDecimal gp = pricing.fuelPrice(g);
            e.getValue().setText(gp != null ? (g.shortLabel + "·" + LedgerPricing.plain(gp)) : g.shortLabel);
        }
        fuelStartPctValue.setText(fuelStartPctText.isEmpty() ? "可选" : fuelStartPctText + "%");
        fuelEndPctValue.setText(fuelEndPctText.isEmpty() ? "可选" : fuelEndPctText + "%");

        String fuelHint = resolveFuelInlineHint();
        if (fuelHint != null) {
            fuelCalcHintView.setText(fuelHint);
            fuelCalcHintView.setVisibility(View.VISIBLE);
        } else {
            fuelCalcHintView.setVisibility(View.GONE);
        }

        String badgeText = amountAutoCalculated && autoCalcBadgeOverride != null
                ? autoCalcBadgeOverride
                : LedgerAnalytics.formatLiveUnitPrice(category, amount, quantityText);
        if (badgeText != null) {
            unitPriceBadge.setText(badgeText);
            unitPriceBadge.setVisibility(View.VISIBLE);
        } else {
            unitPriceBadge.setVisibility(View.GONE);
        }
        styleHeroPodAndSlots(ui.currentPalette());
    }

    private String resolveChargeInlineHint() {
        if (!chargeStartPctText.isEmpty() && !chargeEndPctText.isEmpty()) {
            LedgerPricing.QuantityCalcResult pctRes = LedgerPricing.computeQuantityFromPercent(
                    chargeStartPctText, chargeEndPctText, pricing.batteryCapacityKwh(), "电池度数");
            if (pctRes.hint() != null) {
                return pctRes.hint();
            }
        }
        if (!peakKwhText.isEmpty() || !valleyKwhText.isEmpty()) {
            LedgerPricing.AutoCalcResult pvRes = LedgerPricing.computePeakValleyCharge(
                    peakKwhText, valleyKwhText, pricing.peakElecPrice(), pricing.valleyElecPrice(), discountText);
            if (pvRes.warning() != null) {
                return pvRes.warning();
            }
        }
        return null;
    }

    private String resolveFuelInlineHint() {
        if (!fuelStartPctText.isEmpty() && !fuelEndPctText.isEmpty()) {
            LedgerPricing.QuantityCalcResult pctRes = LedgerPricing.computeQuantityFromPercent(
                    fuelStartPctText, fuelEndPctText, pricing.fuelTankCapacityLiters(), "油箱容积");
            if (pctRes.hint() != null) {
                return pctRes.hint();
            }
        }
        return null;
    }

    private void persist(boolean keepOpen) {
        if (saving) return;
        LedgerEntry entry;
        Runnable consume = category == LedgerEntry.Category.CHARGE && plugPrefillActive
                ? editorContext.markPlugSuggestionConsumed() : null;
        try {
            String normalizedAmt = amount.endsWith(".") ? amount + "0" : amount;
            String normalizedQty = quantityText.endsWith(".") ? quantityText + "0" : quantityText;
            String normalizedDisc = discountText.endsWith(".") ? discountText + "0" : discountText;
            String finalNote;
            if (category == LedgerEntry.Category.CHARGE) {
                BigDecimal peakVal = LedgerPricing.parsePositiveQuantityLenient(peakKwhText);
                BigDecimal valleyVal = LedgerPricing.parsePositiveQuantityLenient(valleyKwhText);
                finalNote = LedgerAnalytics.composeChargeNote(
                        fastCharge, homeCharge, fullCharge, peakVal, valleyVal, value(note));
            } else if (category == LedgerEntry.Category.FUEL) {
                boolean recordGrade = fuelGradeExplicit || pricing.hasFuelPrice(selectedFuelGrade);
                finalNote = LedgerAnalytics.composeFuelNote(recordGrade ? selectedFuelGrade : null, value(note));
            } else {
                finalNote = value(note).trim();
            }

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
            if (consume != null) consume.run();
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
            peakKwhText = "";
            valleyKwhText = "";
            chargeStartPctText = "";
            chargeEndPctText = "";
            chargeSpanStartMin = null;
            chargeSpanEndMin = null;
            peakValleyManualOverride = false;
            fuelStartPctText = "";
            fuelEndPctText = "";
            amountAutoCalculated = false;
            autoCalcBadgeOverride = null;
            plugPrefillActive = false;
            activePlugBannerText = "";
            odometer.setText("");
            note.setText("");
            fastCharge = homeCharge = fullCharge = false;
            fullTank = lowFuel = false;
            fuelGradeExplicit = false;
            selectedFuelGrade = pricing.activeFuelGrade();
            when = LocalDateTime.now().withSecond(0).withNano(0);
            userTouched = false;
            syncSceneChips();
            updateDateChips();
            updateSlotTexts();
            focusKeypadSlot(resolveDefaultInitialSlot());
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
        boolean changed;
        if (original == null) {
            changed = userTouched
                    || !value(odometer).isEmpty()
                    || !value(note).trim().isEmpty();
        } else {
            changed = userTouched
                    || !value(odometer).equals(LedgerEntry.decimal(original.odometer()))
                    || !value(note).trim().equals(initialCleanNote)
                    || fastCharge != initialFastCharge
                    || homeCharge != initialHomeCharge
                    || fullCharge != initialFullCharge
                    || !Objects.equals(peakKwhText, initialPeakKwhText)
                    || !Objects.equals(valleyKwhText, initialValleyKwhText)
                    || (category == LedgerEntry.Category.FUEL && fuelGradeExplicit && selectedFuelGrade != initialFuelGrade)
                    || fullTank != original.fullTank()
                    || lowFuel != original.lowFuel();
        }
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
