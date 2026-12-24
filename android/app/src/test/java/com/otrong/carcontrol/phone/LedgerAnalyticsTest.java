package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LedgerAnalyticsTest {

    @Test
    public void chargeIsFirstCategoryAndTopRowCoversHighFrequencyDailyExpenses() {
        LedgerEntry.Category[] all = LedgerEntry.Category.values();
        assertEquals(10, all.length);
        assertEquals(LedgerEntry.Category.CHARGE, all[0]);
        assertArrayEquals(
                new LedgerEntry.Category[]{
                        LedgerEntry.Category.CHARGE,
                        LedgerEntry.Category.FUEL,
                        LedgerEntry.Category.PARKING,
                        LedgerEntry.Category.WASH,
                        LedgerEntry.Category.TOLL,
                        LedgerEntry.Category.SERVICE,
                        LedgerEntry.Category.REPAIR,
                        LedgerEntry.Category.INSURANCE,
                        LedgerEntry.Category.INSPECTION,
                        LedgerEntry.Category.OTHER
                },
                all);

        assertEquals(LedgerEntry.Category.CHARGE, LedgerEntry.Category.fromLabel("快充"));
        assertEquals(LedgerEntry.Category.CHARGE, LedgerEntry.Category.fromLabel("超充"));
        assertEquals(LedgerEntry.Category.CHARGE, LedgerEntry.Category.fromLabel("电费"));
        assertEquals(LedgerEntry.Category.TOLL, LedgerEntry.Category.fromLabel("ETC"));
        for (LedgerEntry.Category cat : all) {
            assertTrue((cat.colorForDay(false) >>> 24) == 0xFF);
            assertTrue((cat.colorForDay(true) >>> 24) == 0xFF);
        }
    }

    @Test
    public void unitPriceFormatsLiveAndPersistedEnergyCostsSafely() {
        assertEquals("¥0.85/度", LedgerAnalytics.formatEntryUnitPrice(
                LedgerEntry.Category.CHARGE, 4250L, new BigDecimal("50")));
        assertEquals("¥7.62/L", LedgerAnalytics.formatEntryUnitPrice(
                LedgerEntry.Category.FUEL, 30480L, new BigDecimal("40.0")));
        assertNull(LedgerAnalytics.formatEntryUnitPrice(
                LedgerEntry.Category.CHARGE, 4250L, BigDecimal.ZERO));
        assertNull(LedgerAnalytics.formatEntryUnitPrice(
                LedgerEntry.Category.PARKING, 1500L, null));

        assertEquals("≈ ¥0.88 / kWh", LedgerAnalytics.formatLiveUnitPrice(
                LedgerEntry.Category.CHARGE, "42.24", "48"));
        assertEquals("≈ ¥7.50 / L", LedgerAnalytics.formatLiveUnitPrice(
                LedgerEntry.Category.FUEL, "300.", "40."));
        assertNull(LedgerAnalytics.formatLiveUnitPrice(LedgerEntry.Category.CHARGE, "", "45"));
        assertNull(LedgerAnalytics.formatLiveUnitPrice(LedgerEntry.Category.CHARGE, "45", "0"));
        assertNull(LedgerAnalytics.formatLiveUnitPrice(LedgerEntry.Category.CHARGE, ".", "10"));
    }

    @Test
    public void monthlyTelemetryComputesWeightedAverageKwhPriceMomDeltaAndSortedShares() {
        List<LedgerEntry> entries = List.of(
                new LedgerEntry(UUID.randomUUID(), LocalDateTime.of(2026, 12, 23, 14, 20),
                        LedgerEntry.Category.CHARGE, 3600L, new BigDecimal("40.0"), null, 400L,
                        "[超充][充满] 特来电", false, false),
                new LedgerEntry(UUID.randomUUID(), LocalDateTime.of(2026, 12, 20, 22, 10),
                        LedgerEntry.Category.CHARGE, 1500L, new BigDecimal("30.0"), null, null,
                        "[家充] 地库谷电", false, false),
                // Charge record without quantity should not skew kWh unit price denominator
                new LedgerEntry(UUID.randomUUID(), LocalDateTime.of(2026, 12, 18, 9, 0),
                        LedgerEntry.Category.CHARGE, 1000L, null, null, null,
                        "应急补电", false, false),
                new LedgerEntry(UUID.randomUUID(), LocalDateTime.of(2026, 12, 15, 18, 30),
                        LedgerEntry.Category.PARKING, 6100L, null, null, 200L,
                        "商场月卡", false, false)
        );

        // Total = 3600 + 1500 + 1000 + 6100 = 12200; CHARGE = 6100, PARKING = 6100 (tie -> CHARGE wins by ordinal 0)
        // Weighted kWh price = (36.00 + 15.00) / (40 + 30) = 51 / 70 = 0.72857 -> ¥0.73/度
        LedgerAnalytics.MonthlyTelemetry telemetry = LedgerAnalytics.analyzeMonth(entries, 20000L);
        assertEquals(12200L, telemetry.totalCents());
        assertEquals(4, telemetry.totalCount());
        assertEquals(600L, telemetry.totalDiscountCents());
        assertEquals(0, telemetry.chargeKwh().compareTo(new BigDecimal("70")));
        assertEquals(3, telemetry.chargeCount());
        assertEquals("¥0.73/度", telemetry.avgChargePrice());
        assertEquals(Integer.valueOf(-39), telemetry.momDeltaPercent());

        assertEquals(2, telemetry.shares().size());
        assertEquals(LedgerEntry.Category.CHARGE, telemetry.shares().get(0).category());
        assertEquals(50, telemetry.shares().get(0).percent());
        assertEquals(LedgerEntry.Category.PARKING, telemetry.shares().get(1).category());
        assertEquals(50, telemetry.shares().get(1).percent());
    }

    @Test
    public void chargeSceneTagsRoundTripLosslesslyThroughNoteAndCsv() throws Exception {
        String composed = LedgerAnalytics.composeChargeNote(true, false, true, "星充 4 号桩");
        assertEquals("[超充][充满] 星充 4 号桩", composed);

        LedgerAnalytics.ParsedChargeNote parsed = LedgerAnalytics.parseChargeNote(composed);
        assertTrue(parsed.fastCharge());
        assertFalse(parsed.homeCharge());
        assertTrue(parsed.fullCharge());
        assertEquals("星充 4 号桩", parsed.cleanNote());

        LedgerEntry entry = new LedgerEntry(
                UUID.randomUUID(),
                LocalDateTime.of(2026, 12, 23, 16, 0),
                LedgerEntry.Category.CHARGE,
                4280L,
                new BigDecimal("48.635"),
                new BigDecimal("18520"),
                520L,
                composed,
                false,
                false);

        assertEquals(List.of("超充", "充满"), LedgerAnalytics.extractBadges(entry));
        assertEquals("星充 4 号桩", LedgerAnalytics.cleanDisplayNote(entry));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        LedgerCsv.write(out, List.of(entry));
        LedgerCsv.Preview preview = LedgerCsv.preview(
                new ByteArrayInputStream(out.toByteArray()), new HashSet<>());
        assertEquals(1, preview.entries().size());
        assertEquals(entry, preview.entries().get(0));
    }

    @Test
    public void dayTimelineGroupingAndMultiSlotKeypadRulesWorkAccurately() {
        LocalDate today = LocalDate.of(2026, 12, 23);
        List<LedgerEntry> entries = List.of(
                new LedgerEntry(UUID.randomUUID(), LocalDateTime.of(2026, 12, 23, 19, 0),
                        LedgerEntry.Category.CHARGE, 3200L, new BigDecimal("40"), null, null, "", false, false),
                new LedgerEntry(UUID.randomUUID(), LocalDateTime.of(2026, 12, 23, 9, 0),
                        LedgerEntry.Category.PARKING, 1000L, null, null, null, "", false, false),
                new LedgerEntry(UUID.randomUUID(), LocalDateTime.of(2026, 12, 22, 18, 0),
                        LedgerEntry.Category.WASH, 2500L, null, null, null, "", false, false)
        );
        List<LedgerAnalytics.DayGroup> groups = LedgerAnalytics.groupByDay(entries, today);
        assertEquals(2, groups.size());
        assertEquals("12月23日 · 今天", groups.get(0).headerLabel());
        assertEquals(4200L, groups.get(0).dayCents());
        assertEquals(2, groups.get(0).count());
        assertEquals("12月22日 · 昨天", groups.get(1).headerLabel());

        // 2-decimal currency slot vs 3-decimal kWh slot
        assertEquals("0.", LedgerAnalytics.applyKeypadKey("", ".", false));
        assertEquals("42.58", LedgerAnalytics.applyKeypadKey("42.5", "8", false));
        assertNull(LedgerAnalytics.applyKeypadKey("42.58", "9", false));
        assertEquals("42.589", LedgerAnalytics.applyKeypadKey("42.58", "9", true));
        assertNull(LedgerAnalytics.applyKeypadKey("42.589", "1", true));
        assertEquals("42.58", LedgerAnalytics.applyKeypadKey("42.589", "⌫", true));
    }

    @Test
    public void allRefinedLedgerVectorIconsParseCleanlyWithValidPaths() throws Exception {
        String[] iconFiles = {
                "ic_ledger_charge.xml", "ic_ledger_fuel.xml", "ic_ledger_parking.xml",
                "ic_ledger_wash.xml", "ic_ledger_toll.xml", "ic_ledger_service.xml",
                "ic_ledger_repair.xml", "ic_ledger_insurance.xml", "ic_ledger_inspection.xml",
                "ic_ledger_other.xml", "ic_ledger_wallet.xml", "ic_ledger_add.xml",
                "ic_ledger_back.xml"
        };
        Path dir = Path.of("src/main/res/drawable");
        if (!Files.exists(dir)) {
            dir = Path.of("android/app/src/main/res/drawable");
        }
        var dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        for (String file : iconFiles) {
            Path p = dir.resolve(file);
            assertTrue("Missing drawable: " + file, Files.exists(p));
            try (var in = Files.newInputStream(p)) {
                var doc = dbf.newDocumentBuilder().parse(in);
                var paths = doc.getElementsByTagName("path");
                assertTrue(file + " should contain vector paths", paths.getLength() >= 1);
                for (int i = 0; i < paths.getLength(); i++) {
                    String data = paths.item(i).getAttributes()
                            .getNamedItemNS("http://schemas.android.com/apk/res/android", "pathData")
                            .getNodeValue();
                    assertNotNull(data);
                    assertFalse(file + " has empty pathData", data.trim().isEmpty());
                }
            }
        }
    }

    @Test
    public void ledgerHeaderRemainsTransparentAtTopAndUsesLightBaseInDayMode() {
        assertEquals(0f, MiuixUiPrimitives.headerCollapseFraction(0, 144), 0.0001f);
        assertEquals(0.5f, MiuixUiPrimitives.headerCollapseFraction(72, 144), 0.0001f);
        assertEquals(1f, MiuixUiPrimitives.headerCollapseFraction(200, 144), 0.0001f);

        int dayFallback = LedgerUi.colors(com.otrong.carcontrol.appearance.ThemeStyles.DAY).background();
        int nightFallback = LedgerUi.colors(com.otrong.carcontrol.appearance.ThemeStyles.NIGHT).background();
        assertEquals(MiuixUiPrimitives.LIGHT_BG, dayFallback);
        assertEquals(MiuixUiPrimitives.NIGHT_GLASS_BG, nightFallback);
        assertTrue((MiuixUiPrimitives.glassChromeFill(
                com.otrong.carcontrol.appearance.ThemeStyles.DAY, true, true) & 0x00FFFFFF) == 0x00F5F8FE);
    }
}
