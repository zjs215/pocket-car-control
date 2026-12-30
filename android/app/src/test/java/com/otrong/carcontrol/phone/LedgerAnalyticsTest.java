package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.HandheldMotion;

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
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LedgerAnalyticsTest {

    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    @Test
    public void chargeIsFirstCategoryAndRefinedHyperOsSemanticColorsStayBalancedAndOpaque() {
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

        // Verify overly fluorescent neon greens were replaced by calm HyperOS semantic greens
        assertNotEquals(0xFF1AE5A1, LedgerEntry.Category.CHARGE.colorForDay(false));
        assertNotEquals(0xFF9AE630, LedgerEntry.Category.SERVICE.colorForDay(false));
        assertEquals(0xFF2CC98D, LedgerEntry.Category.CHARGE.colorForDay(false));
        assertEquals(0xFF129A66, LedgerEntry.Category.CHARGE.colorForDay(true));

        // Global primary CTA / FAB jewel gradient aligns with MIUIX HyperOS Blue rather than green
        int[] dayBlueJewel = LedgerUi.resolveAccentJewelGradient(true);
        int[] nightBlueJewel = LedgerUi.resolveAccentJewelGradient(false);
        assertEquals(MiuixUiPrimitives.HYPER_BLUE_DAY, dayBlueJewel[1]);
        assertEquals(MiuixUiPrimitives.HYPER_BLUE_NIGHT_GLASS, nightBlueJewel[0]);

        for (LedgerEntry.Category cat : all) {
            assertEquals(0xFF, cat.colorForDay(false) >>> 24);
            assertEquals(0xFF, cat.colorForDay(true) >>> 24);
            int[] dayJewel = LedgerUi.resolveCategoryJewelGradient(cat, true);
            int[] nightJewel = LedgerUi.resolveCategoryJewelGradient(cat, false);
            assertEquals(2, dayJewel.length);
            assertEquals(2, nightJewel.length);
            assertEquals(0xFF, dayJewel[0] >>> 24);
            assertEquals(0xFF, dayJewel[1] >>> 24);
            assertEquals(0xFF, nightJewel[0] >>> 24);
            assertEquals(0xFF, nightJewel[1] >>> 24);
            assertNotEquals(dayJewel[0], dayJewel[1]);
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
    public void categorySharesAccountForTheWholeMonthWithoutInflatingSmallExpenses() {
        var equal = LedgerAnalytics.computeCategoryShares(List.of(
                expense(LedgerEntry.Category.PARKING, 1000),
                expense(LedgerEntry.Category.FUEL, 1000),
                expense(LedgerEntry.Category.CHARGE, 1000)));
        assertEquals(100, equal.stream().mapToInt(LedgerAnalytics.CategoryShare::percent).sum());
        assertEquals(LedgerEntry.Category.CHARGE, equal.get(0).category());
        assertEquals(34, equal.get(0).percent());
        assertEquals(33, equal.get(1).percent());
        assertEquals(33, equal.get(2).percent());

        var skewed = LedgerAnalytics.analyzeMonth(List.of(
                expense(LedgerEntry.Category.PARKING, 1),
                expense(LedgerEntry.Category.INSURANCE, 99999),
                expense(LedgerEntry.Category.WASH, 0)), 0).shares();
        assertEquals(100, skewed.stream().mapToInt(LedgerAnalytics.CategoryShare::percent).sum());
        assertEquals(1L, skewed.get(1).cents());
        assertEquals(0, skewed.get(1).percent());
        assertEquals(0, skewed.get(2).percent());
        assertEquals(">99%", skewed.get(0).percentLabel(100000));
        assertEquals("<1%", skewed.get(1).percentLabel(100000));
        assertEquals("0%", skewed.get(2).percentLabel(100000));
        assertTrue(LedgerAnalytics.computeCategoryShares(List.of()).isEmpty());
        var zero = LedgerAnalytics.computeCategoryShares(List.of(expense(LedgerEntry.Category.WASH, 0)));
        assertEquals("0%", zero.get(0).percentLabel(0));
        var one = LedgerAnalytics.computeCategoryShares(List.of(expense(LedgerEntry.Category.TOLL, 5)));
        assertEquals("100%", one.get(0).percentLabel(5));
    }

    @Test
    public void categorySubtotalIncludesRowsBeyondTheFirstTimelinePageAndKeepsZeroCostEntries() {
        List<LedgerEntry> entries = new java.util.ArrayList<>();
        for (int i = 0; i < 125; i++) entries.add(expense(LedgerEntry.Category.PARKING, 123));
        entries.add(expense(LedgerEntry.Category.PARKING, 0));
        entries.add(expense(LedgerEntry.Category.CHARGE, 15375));
        var month = LedgerAnalytics.analyzeMonth(entries, 0);
        assertEquals(30750L, month.totalCents());
        assertEquals(new LedgerAnalytics.CategoryShare(LedgerEntry.Category.PARKING, 15375L, 126, 50),
                month.shares().get(1));
    }

    @Test
    public void categoryComparisonDistinguishesNoHistoryFromFreeParking() {
        assertEquals("上月无记录", LedgerAnalytics.categoryComparison(1230, 1, 0, 0));
        assertEquals("比上月多花 ¥ 12.30 · 笔数相同", LedgerAnalytics.categoryComparison(1230, 1, 0, 1));
        assertEquals("实付与上月持平 · 多 1 笔", LedgerAnalytics.categoryComparison(0, 2, 0, 1));
        assertEquals("上月 2 笔 · ¥ 50.00", LedgerAnalytics.categoryComparison(0, 0, 5000, 2));
        assertEquals("", LedgerAnalytics.categoryComparison(0, 0, 0, 0));
    }

    @Test
    public void categoryComparisonUsesCentsAndCountsIndependently() {
        assertEquals("比上月多花 ¥ 16.80 · 多 2 笔", LedgerAnalytics.categoryComparison(6680, 4, 5000, 2));
        assertEquals("比上月少花 ¥ 0.01 · 多 1 笔", LedgerAnalytics.categoryComparison(1999, 3, 2000, 2));
        assertEquals("比上月少花 ¥ 0.01 · 少 2 笔",
                LedgerAnalytics.categoryComparison(4_000_000_000L, 50, 4_000_000_001L, 52));
        assertEquals("实付和笔数都与上月持平", LedgerAnalytics.categoryComparison(1800, 1, 1800, 1));
    }

    @Test
    public void expandingTheTimelineDoesNotChangeTheLastVisibleDaysTotal() {
        var newest = new LedgerEntry(UUID.randomUUID(), LocalDateTime.of(2026, 12, 2, 9, 0),
                LedgerEntry.Category.PARKING, 100L, null, null, null, "", false, false);
        var older = new LedgerEntry(UUID.randomUUID(), LocalDateTime.of(2026, 11, 30, 9, 0),
                LedgerEntry.Category.PARKING, 2500L, null, null, null, "", false, false);
        var entries = new java.util.ArrayList<LedgerEntry>();
        entries.add(newest);
        for (int i = 0; i < 125; i++) entries.add(expense(LedgerEntry.Category.PARKING, 123));
        entries.add(older);
        LocalDate today = newest.when().toLocalDate();
        var preview = LedgerAnalytics.timelineDays(entries, today, 120);
        assertEquals(2, preview.size());
        assertEquals(125, preview.get(1).count());
        assertEquals(119, preview.get(1).entries().size());
        assertEquals(15375L, preview.get(1).dayCents());
        var full = LedgerAnalytics.timelineDays(entries, today, entries.size());
        assertEquals(3, full.size());
        assertEquals(125, full.get(1).entries().size());
        assertEquals(full.get(1).dayCents(), preview.get(1).dayCents());
        assertEquals(List.of(preview.get(0)), LedgerAnalytics.timelineDays(entries, today, 1));
        assertTrue(LedgerAnalytics.timelineDays(List.of(), today, 120).isEmpty());
    }

    @Test
    public void percentageRemainderGoesToTheLargestFractionRegardlessOfInputOrder() {
        var a = expense(LedgerEntry.Category.PARKING, 1);
        var b = expense(LedgerEntry.Category.FUEL, 2);
        var c = expense(LedgerEntry.Category.CHARGE, 3);
        var shares = LedgerAnalytics.computeCategoryShares(List.of(a, b, c));
        assertEquals(50, shares.get(0).percent());
        assertEquals(33, shares.get(1).percent());
        assertEquals(17, shares.get(2).percent());
        assertEquals(shares, LedgerAnalytics.computeCategoryShares(List.of(c, a, b)));
    }

    private static LedgerEntry expense(LedgerEntry.Category category, long cents) {
        return new LedgerEntry(UUID.randomUUID(), LocalDateTime.of(2026, 12, 1, 9, 0),
                category, cents, null, null, null, "", false, false);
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

        // 2-decimal currency slot vs 3-decimal kWh slot, supporting semantic KEY_BACKSPACE & legacy symbol
        assertEquals("0.", LedgerAnalytics.applyKeypadKey("", ".", false));
        assertEquals("42.58", LedgerAnalytics.applyKeypadKey("42.5", "8", false));
        assertNull(LedgerAnalytics.applyKeypadKey("42.58", "9", false));
        assertEquals("42.589", LedgerAnalytics.applyKeypadKey("42.58", "9", true));
        assertNull(LedgerAnalytics.applyKeypadKey("42.589", "1", true));
        assertEquals("42.58", LedgerAnalytics.applyKeypadKey("42.589", LedgerAnalytics.KEY_BACKSPACE, true));
        assertEquals("42.58", LedgerAnalytics.applyKeypadKey("42.589", "⌫", true));
    }

    @Test
    public void allTwentyThreeLedgerVectorIconsParseCleanlyWithValidDuotonePaths() throws Exception {
        String[] iconFiles = {
                // 13 redrawn/refined category & chrome icons
                "ic_ledger_charge.xml", "ic_ledger_fuel.xml", "ic_ledger_parking.xml",
                "ic_ledger_wash.xml", "ic_ledger_toll.xml", "ic_ledger_service.xml",
                "ic_ledger_repair.xml", "ic_ledger_insurance.xml", "ic_ledger_inspection.xml",
                "ic_ledger_other.xml", "ic_ledger_wallet.xml", "ic_ledger_add.xml",
                "ic_ledger_back.xml",
                // 10 new monochrome translucent micro-icons replacing Emojis & fragile glyphs
                "ic_ledger_bolt.xml", "ic_ledger_home_plug.xml", "ic_ledger_battery_full.xml",
                "ic_ledger_gauge_full.xml", "ic_ledger_low_fuel.xml", "ic_ledger_discount.xml",
                "ic_ledger_backspace.xml", "ic_ledger_calendar.xml", "ic_ledger_arrow_next.xml",
                "ic_ledger_forward.xml", "ic_ledger_settings.xml"
        };
        assertEquals(24, iconFiles.length);

        Path dir = resolveAppPath("src/main/res/drawable");
        var dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        for (String file : iconFiles) {
            Path p = dir.resolve(file);
            assertTrue("Missing drawable: " + file, Files.exists(p));
            try (var in = Files.newInputStream(p)) {
                var doc = dbf.newDocumentBuilder().parse(in);
                var vector = doc.getDocumentElement();
                assertEquals("vector", vector.getTagName());
                assertEquals("24", vector.getAttributeNS(ANDROID_NS, "viewportWidth"));
                assertEquals("24", vector.getAttributeNS(ANDROID_NS, "viewportHeight"));

                var paths = doc.getElementsByTagName("path");
                assertTrue(file + " should contain duotone + stroke vector paths", paths.getLength() >= 2);
                boolean hasTranslucentInnerLayer = false;
                boolean hasRoundStrokeLayer = false;
                for (int i = 0; i < paths.getLength(); i++) {
                    var attrs = paths.item(i).getAttributes();
                    var pathAttr = attrs.getNamedItemNS(ANDROID_NS, "pathData");
                    assertNotNull(file + " path missing pathData", pathAttr);
                    String data = pathAttr.getNodeValue().trim();
                    assertFalse(file + " has empty pathData", data.isEmpty());
                    assertTrue(file + " pathData must start with M/m",
                            data.startsWith("M") || data.startsWith("m"));

                    var fillAlphaAttr = attrs.getNamedItemNS(ANDROID_NS, "fillAlpha");
                    if (fillAlphaAttr != null) {
                        float alpha = Float.parseFloat(fillAlphaAttr.getNodeValue());
                        if (alpha >= 0.135f && alpha <= 0.165f) {
                            hasTranslucentInnerLayer = true;
                        }
                    }
                    var strokeWidthAttr = attrs.getNamedItemNS(ANDROID_NS, "strokeWidth");
                    if (strokeWidthAttr != null) {
                        float sw = Float.parseFloat(strokeWidthAttr.getNodeValue());
                        var cap = attrs.getNamedItemNS(ANDROID_NS, "strokeLineCap");
                        var join = attrs.getNamedItemNS(ANDROID_NS, "strokeLineJoin");
                        if (sw >= 1.70f && sw <= 2.0f
                                && cap != null && "round".equals(cap.getNodeValue())
                                && join != null && "round".equals(join.getNodeValue())) {
                            hasRoundStrokeLayer = true;
                        }
                    }
                }
                assertTrue(file + " should include 14%~16% translucent inner layer", hasTranslucentInnerLayer);
                assertTrue(file + " should include rounded stroke outline", hasRoundStrokeLayer);
            }
        }
    }

    @Test
    public void innerSurfacesAreBorderlessWhileOuterCardsAlignWithMiuixNeutralGlass() {
        // 1. Inner tiles, buttons, chips, inputs, and keypad keys are strictly borderless (0 stroke)
        // in both glass and flat modes, relying on HyperOS tonal contrast
        assertEquals(MiuixUiPrimitives.LIGHT_TILE, LedgerUi.resolveDrawerFrostedFill(true, true, 0xFFEFF2F7));
        assertEquals(MiuixUiPrimitives.NIGHT_GLASS_TILE, LedgerUi.resolveDrawerFrostedFill(false, true, 0xFF222E47));
        assertEquals(0xFFEFF2F7, LedgerUi.resolveDrawerFrostedFill(true, false, 0xFFEFF2F7));
        assertEquals(0xFF222E47, LedgerUi.resolveDrawerFrostedFill(false, false, 0xFF222E47));

        assertEquals(0, LedgerUi.resolveDrawerFrostedStroke(true, true, MiuixUiPrimitives.LIGHT_BORDER));
        assertEquals(0, LedgerUi.resolveDrawerFrostedStroke(false, true, MiuixUiPrimitives.DARK_BORDER));
        assertEquals(0, LedgerUi.resolveDrawerFrostedStroke(true, false, MiuixUiPrimitives.LIGHT_BORDER));
        assertEquals(0, LedgerUi.resolveDrawerFrostedStroke(false, false, MiuixUiPrimitives.DARK_BORDER));

        assertEquals(0, LedgerUi.resolveCrystalKeyStroke(true, true, MiuixUiPrimitives.LIGHT_BORDER));
        assertEquals(0, LedgerUi.resolveCrystalKeyStroke(false, true, MiuixUiPrimitives.DARK_BORDER));
        assertEquals(0, LedgerUi.resolveCrystalKeyStroke(true, false, MiuixUiPrimitives.LIGHT_BORDER));
        assertTrue((LedgerUi.resolveCrystalKeyFill(true, true, 0xFFEFF2F7) >>> 24) < 0xFF);
        assertEquals(0xFF, LedgerUi.resolveCrystalKeyFill(true, false, 0xFFEFF2F7) >>> 24);

        // 2. Nested home summary inset block matches PhoneCockpitCard inner tile fill with zero border
        assertEquals(MiuixUiPrimitives.glassTileFill(true, false, true), LedgerUi.resolveInsetTileFill(true, true));
        assertEquals(MiuixUiPrimitives.glassTileFill(false, false, true), LedgerUi.resolveInsetTileFill(false, true));
        assertEquals(MiuixUiPrimitives.glassTileFill(true, false, false), LedgerUi.resolveInsetTileFill(true, false));

        // 3. Badges, jewels, and unemphasized pods are borderless; emphasized focus uses soft low-alpha tint rim
        assertEquals(0f, LedgerUi.resolvePodStrokeWidthPx(false, false, 3f), 0.001f);
        assertEquals(0f, LedgerUi.resolvePodStrokeWidthPx(false, true, 3f), 0.001f);
        assertEquals(0f, LedgerUi.resolvePodStrokeWidthPx(true, false, 3f), 0.001f);
        assertTrue(LedgerUi.resolvePodStrokeWidthPx(true, true, 3f) > 0f);
        int dayFocusRim = LedgerUi.resolveFocusStrokeColor(MiuixUiPrimitives.HYPER_BLUE_DAY, true);
        int nightFocusRim = LedgerUi.resolveFocusStrokeColor(MiuixUiPrimitives.HYPER_BLUE_NIGHT_GLASS, false);
        assertEquals(MiuixUiPrimitives.HYPER_BLUE_DAY & 0x00FFFFFF, dayFocusRim & 0x00FFFFFF);
        assertTrue(((dayFocusRim >>> 24) & 0xFF) <= 0x40);
        assertTrue(((nightFocusRim >>> 24) & 0xFF) <= 0x44);

        // 4. Outer cards & bottom sheets use pure neutral MIUIX glassCardFill (zero green tinting on highlight)
        assertEquals(MiuixUiPrimitives.glassCardFill(true, false, true),
                LedgerUi.resolvePanelFill(true, true, true, false));
        assertEquals(MiuixUiPrimitives.glassCardFill(false, false, true),
                LedgerUi.resolvePanelFill(false, true, true, false));
        assertEquals(MiuixUiPrimitives.glassCardFill(false, false, false),
                LedgerUi.resolvePanelFill(false, true, false, false));

        assertEquals(MiuixUiPrimitives.LIGHT_GLASS_STROKE, LedgerUi.resolveBottomSheetStroke(true, true));
        assertEquals(MiuixUiPrimitives.NIGHT_GLASS_STROKE, LedgerUi.resolveBottomSheetStroke(false, true));
        assertEquals(0, LedgerUi.resolveBottomSheetStroke(true, false));
        assertEquals(0, LedgerUi.resolveBottomSheetStroke(false, false));

        assertEquals(MiuixUiPrimitives.LIGHT_GLASS_STROKE, LedgerUi.resolvePanelStroke(true, false, true, false));
        assertEquals(MiuixUiPrimitives.NIGHT_GLASS_STROKE, LedgerUi.resolvePanelStroke(false, true, true, false));
        assertEquals(0, LedgerUi.resolvePanelStroke(true, true, false, false));

        int muted = MiuixUiPrimitives.LIGHT_MUTED;
        int chargeTint = LedgerEntry.Category.CHARGE.colorForDay(true);
        int softBlended = LedgerUi.resolveUnselectedCategoryIconTint(muted, chargeTint, true);
        assertNotEquals(muted, softBlended);
        assertNotEquals(chargeTint, softBlended);
        assertEquals(0xFF, softBlended >>> 24);
    }

    @Test
    public void ledgerEditorAndScreenContainZeroResidualEmojisOrFragileGlyphs() throws Exception {
        String[] forbiddenTokens = {
                "⚡", "⛽", "🏠", "🔋", "🚨", "🏷",
                "⌫", "⇥", "▾", "‹", "›"
        };
        Path javaDir = resolveAppPath("src/main/java/com/otrong/carcontrol/phone");
        for (String sourceFile : new String[]{
                "LedgerEditor.java", "LedgerScreen.java", "LedgerUi.java",
                "LedgerPricing.java", "LedgerSettingsSheet.java", "LedgerChargeSessionTracker.java"}) {
            String source = readUtf8(javaDir.resolve(sourceFile));
            for (String token : forbiddenTokens) {
                assertFalse(sourceFile + " must not contain Emoji/glyph: " + token, source.contains(token));
            }
        }
        String stringsXml = readUtf8(resolveAppPath("src/main/res/values/strings.xml"));
        for (String token : forbiddenTokens) {
            assertFalse("strings.xml must not contain Emoji/glyph: " + token, stringsXml.contains(token));
        }
    }

    @Test
    public void ledgerHeaderRemainsTransparentAtTopAndUsesLightBaseInDayMode() {
        assertEquals(0f, HandheldMotion.headerCollapseFraction(0, 144), 0.0001f);
        assertEquals(0.5f, HandheldMotion.headerCollapseFraction(72, 144), 0.0001f);
        assertEquals(1f, HandheldMotion.headerCollapseFraction(200, 144), 0.0001f);

        int dayFallback = LedgerUi.colors(ThemeStyles.DAY).background();
        int nightFallback = LedgerUi.colors(ThemeStyles.NIGHT).background();
        assertEquals(MiuixUiPrimitives.LIGHT_BG, dayFallback);
        assertEquals(MiuixUiPrimitives.NIGHT_GLASS_BG, nightFallback);
        assertTrue((MiuixUiPrimitives.glassChromeFill(
                ThemeStyles.DAY, true, true) & 0x00FFFFFF) == 0x00F5F8FE);
    }

    private static String readUtf8(Path path) throws Exception {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static Path resolveAppPath(String relativeFromAppModule) {
        Path p = Path.of(relativeFromAppModule);
        if (Files.exists(p)) {
            return p;
        }
        return Path.of("android/app").resolve(relativeFromAppModule);
    }
}
