package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Strictly Java 8 compatible unit tests verifying customizable Peak/Valley electricity
 * Time-of-Use (TOU) schedule definitions, optional midday second valley segment,
 * persistence & AppConfigBackup round-trip, point-in-time tariff selection, and cross-boundary
 * charging time-span proportional kWh splitting and automatic amount calculation.
 */
public final class LedgerPeakValleyScheduleTest {

    @Test
    public void customPeakValleySchedulesClassifyBoundaryMinutesFormatCleanlyAndPersistThroughBackup()
            throws Exception {
        // 1. Default schedule: Valley 22:00 - next day 08:00, Peak 08:00 - 22:00
        LedgerPricing.Config defaults = LedgerPricing.Config.EMPTY;
        assertEquals(22 * 60, defaults.valleyStartMinute());
        assertEquals(8 * 60, defaults.valleyEndMinute());
        assertFalse(defaults.hasCustomValleySchedule());
        assertEquals("22:00 - 次日08:00", defaults.formatValleyWindow());
        assertEquals("08:00 - 22:00", defaults.formatPeakWindow());

        assertFalse(defaults.isValleyMinute(21 * 60 + 59));
        assertTrue(defaults.isValleyMinute(22 * 60));
        assertTrue(defaults.isValleyMinute(0));
        assertTrue(defaults.isValleyMinute(7 * 60 + 59));
        assertFalse(defaults.isValleyMinute(8 * 60));
        assertFalse(defaults.isValleyMinute(14 * 60 + 30));

        // 2. Same-day early-morning valley 00:00 - 08:00 -> Peak formats naturally as 08:00 - 24:00
        EnumMap<LedgerPricing.FuelGrade, BigDecimal> emptyFuel =
                new EnumMap<LedgerPricing.FuelGrade, BigDecimal>(LedgerPricing.FuelGrade.class);
        LedgerPricing.Config shenzhenSchedule = new LedgerPricing.Config(
                LedgerPricing.FuelGrade.GASOLINE_92,
                emptyFuel,
                new BigDecimal("0.68"),
                new BigDecimal("0.32"),
                new BigDecimal("80"),
                null,
                0,
                8 * 60);
        assertTrue(shenzhenSchedule.hasCustomValleySchedule());
        assertEquals("00:00 - 08:00", shenzhenSchedule.formatValleyWindow());
        assertEquals("08:00 - 24:00", shenzhenSchedule.formatPeakWindow());
        assertTrue(shenzhenSchedule.isValleyMinute(0));
        assertTrue(shenzhenSchedule.isValleyMinute(7 * 60 + 59));
        assertFalse(shenzhenSchedule.isValleyMinute(8 * 60));
        assertFalse(shenzhenSchedule.isValleyMinute(23 * 60 + 59));

        // 3. Overnight + midday dual-valley schedule (e.g. 23:00-07:00 + 11:00-13:00)
        LedgerPricing.Config dualValley = new LedgerPricing.Config(
                LedgerPricing.FuelGrade.GASOLINE_92,
                emptyFuel,
                new BigDecimal("0.588"),
                new BigDecimal("0.298"),
                new BigDecimal("75"),
                null,
                23 * 60,
                7 * 60,
                Integer.valueOf(11 * 60),
                Integer.valueOf(13 * 60));
        assertTrue(dualValley.hasExtraValleyWindow());
        assertEquals("23:00-次日07:00 / 11:00-13:00", dualValley.formatValleyWindow());
        assertEquals("07:00 - 11:00 / 13:00 - 23:00", dualValley.formatPeakWindow());
        assertFalse(dualValley.isValleyTime(LocalDateTime.of(2026, 12, 27, 10, 59)));
        assertTrue(dualValley.isValleyTime(LocalDateTime.of(2026, 12, 27, 11, 0)));
        assertTrue(dualValley.isValleyTime(LocalDateTime.of(2026, 12, 27, 12, 59)));
        assertFalse(dualValley.isValleyTime(LocalDateTime.of(2026, 12, 27, 13, 0)));
        assertTrue(dualValley.isValleyTime(LocalDateTime.of(2026, 12, 27, 23, 15)));

        // 4. Persistence & AppConfigBackup lossless round-trip
        Map<String, Object> prefsMap = new LinkedHashMap<String, Object>();
        prefsMap.putAll(LedgerPricing.toStringMap(dualValley, "veh_ev_main"));
        byte[] backup = AppConfigBackup.serializeBackup(
                1_766_900_000_000L,
                "1.0.8",
                247,
                Collections.<String, Object>singletonMap("brand", "XIAOMI"),
                Collections.<String, Object>emptyMap(),
                Collections.<String, Object>emptyMap(),
                prefsMap,
                Collections.<AppConfigBackup.BrandPackItem>emptyList(),
                Collections.<AppConfigBackup.CustomImageItem>emptyList());
        AppConfigBackup.ParsedBackup parsed = AppConfigBackup.parseBackup(backup);
        LedgerPricing.Config restored = LedgerPricing.fromMap(parsed.homeDisplayPrefs(), "veh_ev_main");
        assertEquals(23 * 60, restored.valleyStartMinute());
        assertEquals(7 * 60, restored.valleyEndMinute());
        assertEquals(Integer.valueOf(11 * 60), restored.extraValleyStartMinute());
        assertEquals(Integer.valueOf(13 * 60), restored.extraValleyEndMinute());
        assertEquals(new BigDecimal("0.588"), restored.peakElecPrice());
        assertEquals(new BigDecimal("0.298"), restored.valleyElecPrice());
        assertEquals(new BigDecimal("75"), restored.batteryCapacityKwh());

        // 5. Validation rejects degenerate 0-length schedule windows
        try {
            LedgerPricing.validateSchedule(22 * 60, 22 * 60, null, null);
            fail("Identical valley start and end minutes must be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("不能相同"));
        }
        try {
            LedgerPricing.validateSchedule(22 * 60, 8 * 60, Integer.valueOf(720), Integer.valueOf(720));
            fail("Identical extra valley start and end minutes must be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("不能相同"));
        }
    }

    @Test
    public void pointInTimeScheduleAutomaticallySelectsPeakOrValleyTariffAndComputesAmount() {
        EnumMap<LedgerPricing.FuelGrade, BigDecimal> emptyFuel =
                new EnumMap<LedgerPricing.FuelGrade, BigDecimal>(LedgerPricing.FuelGrade.class);
        // Valley: 23:00 - 07:00 (0.30 CNY/kWh), Peak: 07:00 - 23:00 (0.60 CNY/kWh), Battery: 75 kWh
        LedgerPricing.Config config = new LedgerPricing.Config(
                LedgerPricing.FuelGrade.GASOLINE_92,
                emptyFuel,
                new BigDecimal("0.60"),
                new BigDecimal("0.30"),
                new BigDecimal("75"),
                null,
                23 * 60,
                7 * 60);

        // 20% -> 80% on 75 kWh battery = 45 kWh
        LedgerPricing.QuantityCalcResult qty = LedgerPricing.computeQuantityFromPercent(
                "20", "80", config.batteryCapacityKwh(), "电池度数");
        assertTrue(qty.valid());
        assertEquals(new BigDecimal("45"), qty.quantity());

        // 1. Afternoon 15:20 falls in Peak (07:00 - 23:00) -> 45 * 0.60 = 27.00 CNY
        LedgerPricing.ScheduleChargeCalcResult afternoonPeak = LedgerPricing.calculateScheduledCharge(
                qty.quantity(),
                config,
                LocalDateTime.of(2026, 12, 27, 15, 20),
                null,
                null,
                false,
                false,
                "");
        assertEquals("45", afternoonPeak.split().peakKwhText());
        assertEquals("", afternoonPeak.split().valleyKwhText());
        assertTrue(afternoonPeak.calc().active());
        assertEquals("27.00", afternoonPeak.calc().formattedAmount());
        assertEquals("峰电时段算费", afternoonPeak.badgePrefix());

        // 2. Late-evening 22:30 falls in Peak for 23:00-07:00 schedule (unlike default 22:00!)
        LedgerPricing.ScheduleChargeCalcResult pre23Peak = LedgerPricing.calculateScheduledCharge(
                new BigDecimal("40"),
                config,
                LocalDateTime.of(2026, 12, 27, 22, 30),
                null,
                null,
                false,
                false,
                "");
        assertEquals("40", pre23Peak.split().peakKwhText());
        assertEquals("24.00", pre23Peak.calc().formattedAmount());

        // 3. Night 23:15 falls in Valley (23:00 - 07:00) -> 40 * 0.30 = 12.00 CNY
        LedgerPricing.ScheduleChargeCalcResult nightValley = LedgerPricing.calculateScheduledCharge(
                new BigDecimal("40"),
                config,
                LocalDateTime.of(2026, 12, 27, 23, 15),
                null,
                null,
                false,
                false,
                "");
        assertEquals("", nightValley.split().peakKwhText());
        assertEquals("40", nightValley.split().valleyKwhText());
        assertTrue(nightValley.calc().active());
        assertEquals("12.00", nightValley.calc().formattedAmount());
        assertEquals("谷电时段算费", nightValley.badgePrefix());

        // 4. Morning 08:30 post-unplug logging with "家充谷电" capsule active -> forces Valley rate (45 * 0.30 = 13.50)
        LedgerPricing.ScheduleChargeCalcResult homeValleyMorningLog = LedgerPricing.calculateScheduledCharge(
                qty.quantity(),
                config,
                LocalDateTime.of(2026, 12, 27, 8, 30),
                null,
                null,
                false,
                true,
                "");
        assertEquals("", homeValleyMorningLog.split().peakKwhText());
        assertEquals("45", homeValleyMorningLog.split().valleyKwhText());
        assertEquals("13.50", homeValleyMorningLog.calc().formattedAmount());
        assertEquals("家充谷电算费", homeValleyMorningLog.badgePrefix());

        // 5. Fast-charge capsule disables home Peak/Valley auto-split
        LedgerPricing.ScheduleChargeCalcResult fastCharge = LedgerPricing.calculateScheduledCharge(
                qty.quantity(),
                config,
                LocalDateTime.of(2026, 12, 27, 23, 30),
                null,
                null,
                true,
                false,
                "");
        assertEquals("", fastCharge.split().peakKwhText());
        assertEquals("", fastCharge.split().valleyKwhText());
        assertFalse(fastCharge.calc().active());
    }

    @Test
    public void crossBoundaryChargingTimeSpanSplitsKwhProportionallyWithoutRoundingDriftAndCalculatesAmount() {
        EnumMap<LedgerPricing.FuelGrade, BigDecimal> emptyFuel =
                new EnumMap<LedgerPricing.FuelGrade, BigDecimal>(LedgerPricing.FuelGrade.class);
        // Valley: 22:00 - 08:00 (0.30 CNY/kWh), Peak: 08:00 - 22:00 (0.60 CNY/kWh)
        LedgerPricing.Config config = new LedgerPricing.Config(
                LedgerPricing.FuelGrade.GASOLINE_92,
                emptyFuel,
                new BigDecimal("0.60"),
                new BigDecimal("0.30"),
                new BigDecimal("70"),
                null,
                22 * 60,
                8 * 60);

        // 1. Charge 35 kWh from 20:30 (1230) to 01:30 (90):
        //    300 mins total = 90 mins Peak (30% -> 10.5 kWh) + 210 mins Valley (70% -> 24.5 kWh)
        //    Gross = 10.5 * 0.60 (6.30) + 24.5 * 0.30 (7.35) = 13.65 CNY; minus 2.00 discount = 11.65 CNY
        LedgerPricing.ScheduleChargeCalcResult crossMidnight = LedgerPricing.calculateScheduledCharge(
                new BigDecimal("35"),
                config,
                LocalDateTime.of(2026, 12, 27, 1, 30),
                Integer.valueOf(20 * 60 + 30),
                Integer.valueOf(60 + 30),
                false,
                false,
                "2");
        assertEquals(300, crossMidnight.overlap().totalMinutes());
        assertEquals(90, crossMidnight.overlap().peakMinutes());
        assertEquals(210, crossMidnight.overlap().valleyMinutes());
        assertEquals("峰 1.5h / 谷 3.5h", crossMidnight.overlap().formatBreakdownCompact());
        assertEquals("10.5", crossMidnight.split().peakKwhText());
        assertEquals("24.5", crossMidnight.split().valleyKwhText());
        assertTrue(crossMidnight.calc().active());
        assertEquals(1365L, crossMidnight.calc().grossCents());
        assertEquals(1165L, crossMidnight.calc().netCents());
        assertEquals("11.65", crossMidnight.calc().formattedAmount());
        assertEquals("跨峰谷时段算费", crossMidnight.badgePrefix());

        // 2. Non-terminating 1/3 vs 2/3 split (50 kWh across 21:00 ~ 00:00 = 60m Peak / 120m Valley):
        //    16.667 + 33.333 must sum strictly to 50 kWh with zero drift
        LedgerPricing.ScheduleChargeCalcResult thirdSplit = LedgerPricing.calculateScheduledCharge(
                new BigDecimal("50"),
                config,
                LocalDateTime.of(2026, 12, 27, 0, 0),
                Integer.valueOf(21 * 60),
                Integer.valueOf(0),
                false,
                false,
                "");
        assertEquals("16.667", thirdSplit.split().peakKwhText());
        assertEquals("33.333", thirdSplit.split().valleyKwhText());
        assertEquals(new BigDecimal("50"), thirdSplit.calc().totalQuantity());
        // 16.667 * 0.60 (10.0002) + 33.333 * 0.30 (9.9999) = 20.0001 -> 20.00 CNY
        assertEquals("20.00", thirdSplit.calc().formattedAmount());

        // 3. Multi-day DateTime overlap (26 hours starting 21:00 -> 1 full day [14h Peak + 10h Valley] + 1h Peak + 1h Valley)
        LedgerPricing.TimeWindowOverlap multiDay = LedgerPricing.computeDateTimeOverlap(
                LocalDateTime.of(2026, 12, 26, 21, 0),
                LocalDateTime.of(2026, 12, 27, 23, 0),
                config);
        assertEquals(26 * 60, multiDay.totalMinutes());
        assertEquals(15 * 60, multiDay.peakMinutes());
        assertEquals(11 * 60, multiDay.valleyMinutes());

        // 4. TimeRange picker readout formatting
        assertEquals("22:00 - 次日08:00 · 共 10 小时",
                MiuixDateTimeSheet.formatRangeSummary(22 * 60, 8 * 60));
        assertEquals("20:30 - 次日01:30 · 共 5 小时",
                MiuixDateTimeSheet.formatRangeSummary(20 * 60 + 30, 60 + 30));
        assertEquals("开始与结束时间不能相同",
                MiuixDateTimeSheet.formatRangeSummary(480, 480));
        assertEquals(Integer.valueOf(0), LedgerPricing.parseMinuteOfDayOptional("24:00"));
        assertEquals(Integer.valueOf(22 * 60 + 30), LedgerPricing.parseMinuteOfDayOptional("22:30"));
        assertNull(LedgerPricing.parseMinuteOfDayOptional("25:00"));
    }

    @Test
    public void settingsSheetAndEditorInitializeScheduleViewsBeforeThemeBind() throws Exception {
        Path sheetPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/LedgerSettingsSheet.java",
                "src/main/java/com/otrong/carcontrol/phone/LedgerSettingsSheet.java");
        String sheetSrc = new String(Files.readAllBytes(sheetPath), StandardCharsets.UTF_8);
        int sheetBind = sheetSrc.indexOf("ui.theme.bind(sheet,");
        assertTrue(sheetBind > 0);
        assertTrue(sheetSrc.indexOf("peakWindowCard =") < sheetBind);
        assertTrue(sheetSrc.indexOf("valleyWindowCard =") < sheetBind);
        assertTrue(sheetSrc.indexOf("extraValleyCard =") < sheetBind);
        assertTrue(sheetSrc.contains("MiuixDateTimeSheet.showTimeRangePicker"));

        Path editorPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/LedgerEditor.java",
                "src/main/java/com/otrong/carcontrol/phone/LedgerEditor.java");
        String editorSrc = new String(Files.readAllBytes(editorPath), StandardCharsets.UTF_8);
        int editorBind = editorSrc.indexOf("ui.theme.bind(amountPod,");
        assertTrue(editorBind > 0);
        assertTrue(editorSrc.indexOf("chargeScheduleCard =") < editorBind);
        assertTrue(editorSrc.indexOf("chargeScheduleTextView =") < editorBind);
        assertTrue(editorSrc.indexOf("chargeScheduleActionTag =") < editorBind);
        assertTrue(editorSrc.contains("MiuixDateTimeSheet.showTimeRangePicker"));
    }

    private static Path resolveProjectFile(String fromRepoRoot, String fromModuleDir) {
        Path p1 = Paths.get(fromModuleDir);
        if (Files.isRegularFile(p1)) return p1;
        Path p2 = Paths.get("app", fromModuleDir);
        if (Files.isRegularFile(p2)) return p2;
        return Paths.get("..", fromRepoRoot);
    }
}
