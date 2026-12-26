package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Strictly Java 8 compatible unit tests covering Car Ledger fuel grade pricing, peak/valley
 * electricity tariffs, vehicle battery/tank percentage-to-quantity/amount calculation,
 * multi-vehicle preference scoping, AppConfigBackup compatibility, and plug-in SOC auto-prefill.
 */
public final class LedgerPricingAndPlugSessionTest {

    @Test
    public void fuelGradePricingAndMultiVehicleCapacitiesPersistAndRoundTripThroughConfigBackup() throws Exception {
        EnumMap<LedgerPricing.FuelGrade, BigDecimal> prices =
                new EnumMap<LedgerPricing.FuelGrade, BigDecimal>(LedgerPricing.FuelGrade.class);
        prices.put(LedgerPricing.FuelGrade.GASOLINE_92, new BigDecimal("7.48"));
        prices.put(LedgerPricing.FuelGrade.GASOLINE_95, new BigDecimal("7.98"));
        prices.put(LedgerPricing.FuelGrade.DIESEL_0, new BigDecimal("7.12"));

        LedgerPricing.Config vehAConfig = new LedgerPricing.Config(
                LedgerPricing.FuelGrade.GASOLINE_95,
                prices,
                new BigDecimal("0.5680"),
                new BigDecimal("0.2880"),
                new BigDecimal("75.00"),
                new BigDecimal("55.0"));

        Map<String, Object> sharedPrefsBacking = new LinkedHashMap<String, Object>();
        sharedPrefsBacking.put("ledger", Boolean.TRUE);
        sharedPrefsBacking.putAll(LedgerPricing.toStringMap(vehAConfig, "veh_hybrid_a"));

        // Second pure-EV vehicle overrides battery to 101 kWh and clears fuel tank to null, sharing global prices
        LedgerPricing.Config vehBConfig = new LedgerPricing.Config(
                LedgerPricing.FuelGrade.GASOLINE_92,
                prices,
                new BigDecimal("0.568"),
                new BigDecimal("0.288"),
                new BigDecimal("101"),
                null);
        sharedPrefsBacking.putAll(LedgerPricing.toStringMap(vehBConfig, "veh_ev_b"));

        // Verify per-vehicle isolation of capacities & active grade while sharing regional unit prices
        LedgerPricing.Config loadedA = LedgerPricing.fromMap(sharedPrefsBacking, "veh_hybrid_a");
        assertEquals(LedgerPricing.FuelGrade.GASOLINE_95, loadedA.activeFuelGrade());
        assertEquals(new BigDecimal("7.98"), loadedA.activeFuelPrice());
        assertEquals(new BigDecimal("7.48"), loadedA.fuelPrice(LedgerPricing.FuelGrade.GASOLINE_92));
        assertEquals(new BigDecimal("0.568"), loadedA.peakElecPrice());
        assertEquals(new BigDecimal("0.288"), loadedA.valleyElecPrice());
        assertEquals(new BigDecimal("75"), loadedA.batteryCapacityKwh());
        assertEquals(new BigDecimal("55"), loadedA.fuelTankCapacityLiters());

        LedgerPricing.Config loadedB = LedgerPricing.fromMap(sharedPrefsBacking, "veh_ev_b");
        assertEquals(LedgerPricing.FuelGrade.GASOLINE_92, loadedB.activeFuelGrade());
        assertEquals(new BigDecimal("101"), loadedB.batteryCapacityKwh());
        assertNull("Pure EV explicit empty tank capacity must not inherit previous vehicle tank",
                loadedB.fuelTankCapacityLiters());
        assertEquals(new BigDecimal("0.288"), loadedB.valleyElecPrice());

        // Verify seamless round-trip inside AppConfigBackup homeDisplayPrefs
        byte[] backupBytes = AppConfigBackup.serializeBackup(
                1_766_800_000_000L,
                "1.0.0",
                239,
                Collections.<String, Object>singletonMap("brand", "GALAXY"),
                Collections.<String, Object>emptyMap(),
                Collections.<String, Object>emptyMap(),
                sharedPrefsBacking,
                Collections.<AppConfigBackup.BrandPackItem>emptyList(),
                Collections.<AppConfigBackup.CustomImageItem>emptyList());
        AppConfigBackup.ParsedBackup restored = AppConfigBackup.parseBackup(backupBytes);
        LedgerPricing.Config restoredA = LedgerPricing.fromMap(restored.homeDisplayPrefs(), "veh_hybrid_a");
        assertEquals(new BigDecimal("7.98"), restoredA.activeFuelPrice());
        assertEquals(new BigDecimal("75"), restoredA.batteryCapacityKwh());
        assertEquals(new BigDecimal("55"), restoredA.fuelTankCapacityLiters());
    }

    @Test
    public void fuelPercentageAndUnitPriceAutoCalculateLitersAndDiscountedAmount() {
        // 55 L tank: 18% -> 100% (+82%) = 45.1 L
        LedgerPricing.QuantityCalcResult qtyRes = LedgerPricing.computeQuantityFromPercent(
                "18", "100", new BigDecimal("55"), "油箱容积");
        assertTrue(qtyRes.valid());
        assertEquals(new BigDecimal("82"), qtyRes.deltaPercent());
        assertEquals(new BigDecimal("45.1"), qtyRes.quantity());
        assertNull(qtyRes.hint());

        // 45.1 L * 7.98 CNY/L = 359.898 -> 359.90 CNY; minus 20.00 discount = 339.90 CNY
        LedgerPricing.AutoCalcResult calc = LedgerPricing.computeFuelAmount(
                LedgerPricing.plain(qtyRes.quantity()), new BigDecimal("7.98"), "20");
        assertTrue(calc.active());
        assertEquals(35990L, calc.grossCents());
        assertEquals(33990L, calc.netCents());
        assertEquals("339.90", calc.formattedAmount());

        // Discount exceeding gross clamps safely at 0.00
        LedgerPricing.AutoCalcResult clamped = LedgerPricing.computeFuelAmount(
                "5", new BigDecimal("7.50"), "50");
        assertTrue(clamped.active());
        assertEquals(0L, clamped.netCents());
        assertEquals("0.00", clamped.formattedAmount());

        // Missing tank capacity surfaces actionable hint without crashing
        LedgerPricing.QuantityCalcResult missingCap = LedgerPricing.computeQuantityFromPercent(
                "20", "80", null, "油箱容积");
        assertFalse(missingCap.valid());
        assertNotNull(missingCap.hint());
        assertTrue(missingCap.hint().contains("油箱容积"));
    }

    @Test
    public void peakValleyElectricityAndBatteryPercentageChainAndSplitAccurately() {
        BigDecimal peakRate = new BigDecimal("0.568");
        BigDecimal valleyRate = new BigDecimal("0.288");
        BigDecimal batteryCap = new BigDecimal("75");

        // 1. Direct Peak + Valley kWh entry: 12.5 * 0.568 (7.10) + 38 * 0.288 (10.944) = 18.044 -> 18.04 CNY
        LedgerPricing.AutoCalcResult direct = LedgerPricing.computePeakValleyCharge(
                "12.5", "38", peakRate, valleyRate, "");
        assertTrue(direct.active());
        assertEquals(new BigDecimal("50.5"), direct.totalQuantity());
        assertEquals(1804L, direct.netCents());
        assertEquals("18.04", direct.formattedAmount());

        // 2. Percentage -> Total kWh -> Default Valley allocation -> Smart Peak/Valley remainder split
        // 75 kWh * (90% - 25%) = 75 * 65% = 48.75 kWh
        LedgerPricing.QuantityCalcResult pct = LedgerPricing.computeQuantityFromPercent(
                "25", "90", batteryCap, "电池度数");
        assertTrue(pct.valid());
        assertEquals(new BigDecimal("48.75"), pct.quantity());

        LedgerPricing.PeakValleySplit defaultSplit = LedgerPricing.allocatePercentTotalToPeakValley(
                pct.quantity(), "", "", peakRate, valleyRate, false, false);
        assertEquals("", defaultSplit.peakKwhText());
        assertEquals("48.75", defaultSplit.valleyKwhText());

        // User enters 10 kWh into Peak -> Valley automatically adjusts to 38.75 kWh
        LedgerPricing.PeakValleySplit adjusted = LedgerPricing.adjustRemainderForFixedTotal(
                pct.quantity(), "10", true);
        assertNotNull(adjusted);
        assertEquals("10", adjusted.peakKwhText());
        assertEquals("38.75", adjusted.valleyKwhText());

        // 10 * 0.568 (5.68) + 38.75 * 0.288 (11.16) = 16.84 CNY
        LedgerPricing.AutoCalcResult splitCalc = LedgerPricing.computePeakValleyCharge(
                adjusted.peakKwhText(), adjusted.valleyKwhText(), peakRate, valleyRate, "");
        assertTrue(splitCalc.active());
        assertEquals(new BigDecimal("48.75"), splitCalc.totalQuantity());
        assertEquals(1684L, splitCalc.netCents());
        assertEquals("16.84", splitCalc.formattedAmount());

        // 3. Guard against unconfigured peak tariff when peak kWh > 0 (never silently multiply by 0)
        LedgerPricing.AutoCalcResult missingPeak = LedgerPricing.computePeakValleyCharge(
                "10", "30", null, valleyRate, "");
        assertFalse(missingPeak.active());
        assertEquals(new BigDecimal("40"), missingPeak.totalQuantity());
        assertNotNull(missingPeak.warning());
        assertTrue(missingPeak.warning().contains("峰电单价"));
    }

    @Test
    public void keypadAndParserRulesValidateFourDecimalPricesCapacitiesAndBoundedPercentages() {
        // 4-decimal electricity tariff (e.g. 0.3075 CNY/kWh)
        String price = "";
        for (String k : Arrays.asList(".", "3", "0", "7", "5")) {
            price = LedgerPricing.applyUnitPriceKeypadKey(price, k);
        }
        assertEquals("0.3075", price);
        assertNull(LedgerPricing.applyUnitPriceKeypadKey(price, "9"));

        // Percentage slot blocks > 100% immediately
        assertEquals("98", LedgerPricing.applyPercentKeypadKey("9", "8"));
        assertNull(LedgerPricing.applyPercentKeypadKey("98", "5"));
        assertEquals("100", LedgerPricing.applyPercentKeypadKey("10", "0"));
        assertNull(LedgerPricing.applyPercentKeypadKey("100", "."));
        assertEquals("22.5", LedgerPricing.applyPercentKeypadKey("22.", "5"));

        try {
            LedgerPricing.parseOptionalUnitPrice("0", "峰电单价");
            fail("Zero unit price must be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("大于 0"));
        }
    }

    @Test
    public void plugSessionTrackerCapturesScheduledAndDelayedPlugSocRetainsUnplugPeakAndIsolatesVehicles() {
        ZoneId shanghai = ZoneId.of("Asia/Shanghai");
        long tPark = ZonedDateTime.of(2026, 12, 25, 19, 30, 0, 0, shanghai).toInstant().toEpochMilli();
        long tPlugScheduled = tPark + 5 * 60_000L;
        long tChargingMid = tPark + 4 * 3600_000L;
        long tFull = tPark + 9 * 3600_000L;
        long tUnplugMorning = tPark + 12 * 3600_000L;
        long tDroveToOffice = tUnplugMorning + 45 * 60_000L;

        // 1. Car parks unplugged at 22%
        LedgerChargeSessionTracker.VehicleSessionState state = LedgerChargeSessionTracker.VehicleSessionState.EMPTY;
        VehicleStatus parked = new VehicleStatus(400, 110, null, 22, null, "已上锁", tPark, "19:30");
        state = LedgerChargeSessionTracker.evaluateObservation(state, parked, false, tPark);
        assertNull(state.session());
        assertEquals(Integer.valueOf(22), state.lastUnpluggedPercent());

        // 2. Owner plugs in home charger for 22:00 scheduled valley charge ("预约充电"), even if widgetPlugged=false
        assertTrue(LedgerChargeSessionTracker.indicatesPlugOrCharging(false, "已上锁 · 预约充电"));
        VehicleStatus scheduled = new VehicleStatus(400, 110, null, 22, null, "已上锁 · 预约充电", tPlugScheduled, "19:35");
        state = LedgerChargeSessionTracker.evaluateObservation(state, scheduled, false, tPlugScheduled);
        assertNotNull(state.session());
        assertEquals(22, state.session().startPercent());
        assertNull(state.session().endPercent());
        assertTrue(state.session().currentlyPlugged());

        // 3. Overnight valley charging climbs to 58% -> 95%
        VehicleStatus mid = new VehicleStatus(400, 290, null, 58, null, "充电中", tChargingMid, "23:30");
        state = LedgerChargeSessionTracker.evaluateObservation(state, mid, true, tChargingMid);
        assertEquals(22, state.session().startPercent());
        assertEquals(Integer.valueOf(58), state.session().endPercent());

        VehicleStatus nearFull = new VehicleStatus(400, 475, null, 95, null, "充电中", tFull, "04:30");
        state = LedgerChargeSessionTracker.evaluateObservation(state, nearFull, true, tFull);
        assertEquals(Integer.valueOf(95), state.session().endPercent());

        // 4. Unplugged in the morning at 95%, then driven to the office (86%) before opening Car Ledger!
        VehicleStatus unplugged = new VehicleStatus(400, 475, null, 95, null, "已拔枪 · 已解锁", tUnplugMorning, "07:30");
        state = LedgerChargeSessionTracker.evaluateObservation(state, unplugged, false, tUnplugMorning);
        assertFalse(state.session().currentlyPlugged());
        assertEquals(22, state.session().startPercent());
        assertEquals(Integer.valueOf(95), state.session().endPercent());

        VehicleStatus atOffice = new VehicleStatus(400, 430, null, 86, null, "已上锁", tDroveToOffice, "08:15");
        state = LedgerChargeSessionTracker.evaluateObservation(state, atOffice, false, tDroveToOffice);

        // 5. Persistence round-trip + prefill resolution retains exact 22% -> 95% session
        String encoded = LedgerChargeSessionTracker.encodeState(state);
        LedgerChargeSessionTracker.VehicleSessionState decoded = LedgerChargeSessionTracker.decodeState(encoded);
        LedgerChargeSessionTracker.PrefillSuggestion suggestion =
                LedgerChargeSessionTracker.resolvePrefill(decoded, atOffice, tDroveToOffice, shanghai);
        assertNotNull(suggestion);
        assertEquals(22, suggestion.startPercent());
        assertEquals(Integer.valueOf(95), suggestion.endPercent());
        assertTrue(suggestion.bannerText().contains("22% 至 95%"));

        // 6. Delayed first widget refresh after fast-charging started (parked at 19% -> widget updates at 34% fast charge)
        LedgerChargeSessionTracker.VehicleSessionState delayed = LedgerChargeSessionTracker.VehicleSessionState.EMPTY;
        delayed = LedgerChargeSessionTracker.evaluateObservation(
                delayed, new VehicleStatus(300, 95, null, 19, null, "已上锁", tPark, "19:30"), false, tPark);
        long tTwentyMinLater = tPark + 20 * 60_000L;
        delayed = LedgerChargeSessionTracker.evaluateObservation(
                delayed, new VehicleStatus(300, 170, null, 34, null, "快充中", tTwentyMinLater, "19:50"), true, tTwentyMinLater);
        assertEquals("Pre-plug parked SOC (19%) within lookback window must be preserved as plug start",
                19, delayed.session().startPercent());
        assertEquals(Integer.valueOf(34), delayed.session().endPercent());

        // 7. Expired (> 48h) sessions are not auto-filled
        assertNull(LedgerChargeSessionTracker.resolvePrefill(
                decoded, atOffice, tUnplugMorning + LedgerChargeSessionTracker.MAX_PREFILL_AGE_MS + 60_000L, shanghai));
    }

    @Test
    public void peakValleyAndFuelGradeTagsRoundTripLosslesslyThroughLedgerNotesAndCsv() throws Exception {
        String chargeNote = LedgerAnalytics.composeChargeNote(
                false, true, true, new BigDecimal("11.500"), new BigDecimal("38.50"), "地库家充桩");
        assertEquals("[家充][充满][峰谷 11.5/38.5] 地库家充桩", chargeNote);

        LedgerAnalytics.ParsedChargeNote parsedCharge = LedgerAnalytics.parseChargeNote(chargeNote);
        assertFalse(parsedCharge.fastCharge());
        assertTrue(parsedCharge.homeCharge());
        assertTrue(parsedCharge.fullCharge());
        assertEquals(new BigDecimal("11.5"), parsedCharge.peakKwh());
        assertEquals(new BigDecimal("38.5"), parsedCharge.valleyKwh());
        assertEquals("地库家充桩", parsedCharge.cleanNote());
        assertEquals("峰 11.5 kWh · 谷 38.5 kWh", LedgerAnalytics.formatPeakValleySpec(parsedCharge));

        LedgerEntry chargeEntry = new LedgerEntry(
                UUID.randomUUID(),
                LocalDateTime.of(2026, 12, 26, 8, 15),
                LedgerEntry.Category.CHARGE,
                1762L,
                new BigDecimal("50"),
                new BigDecimal("21500"),
                null,
                chargeNote,
                false,
                false);
        assertEquals(Arrays.asList("家充", "峰谷电", "充满"), LedgerAnalytics.extractBadges(chargeEntry));
        assertEquals("地库家充桩", LedgerAnalytics.cleanDisplayNote(chargeEntry));

        String fuelNote = LedgerAnalytics.composeFuelNote(LedgerPricing.FuelGrade.GASOLINE_95, "中石化直营");
        assertEquals("[95#] 中石化直营", fuelNote);
        LedgerEntry fuelEntry = new LedgerEntry(
                UUID.randomUUID(),
                LocalDateTime.of(2026, 12, 26, 9, 30),
                LedgerEntry.Category.FUEL,
                33990L,
                new BigDecimal("45.1"),
                new BigDecimal("21980"),
                2000L,
                fuelNote,
                true,
                false);
        assertEquals(Arrays.asList("95#", "已加满"), LedgerAnalytics.extractBadges(fuelEntry));
        assertEquals("中石化直营", LedgerAnalytics.cleanDisplayNote(fuelEntry));

        ByteArrayOutputStream csvOut = new ByteArrayOutputStream();
        LedgerCsv.write(csvOut, Arrays.asList(chargeEntry, fuelEntry));
        LedgerCsv.Preview preview = LedgerCsv.preview(
                new ByteArrayInputStream(csvOut.toByteArray()), new HashSet<UUID>());
        assertEquals(2, preview.entries().size());
        assertEquals(chargeEntry, preview.entries().get(0));
        assertEquals(fuelEntry, preview.entries().get(1));
    }
}
