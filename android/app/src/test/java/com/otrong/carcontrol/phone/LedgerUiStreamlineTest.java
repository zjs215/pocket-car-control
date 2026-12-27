package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Strictly Java 8 compatible unit tests verifying Car Ledger UI & interaction streamlining:
 * symmetrical 40dp top bar with unified R.drawable.ic_settings, bottom-right thumb-zone FAB on the
 * full Ledger page, removal of the two permanent bottom management cards from the timeline scroll,
 * and on-demand keypad + CSV backup consolidation inside LedgerSettingsSheet.
 */
public final class LedgerUiStreamlineTest {

    @Test
    public void settingsSheetStartsInCompactOverviewFromHeaderAndExpandsKeypadOnDemand() {
        // 1. Opened from Ledger top-right settings icon: compact single-screen overview + CSV backup visible
        LedgerSettingsSheet.SheetViewState overview = LedgerSettingsSheet.resolveViewState(
                null, false, true, false);
        assertFalse(overview.keypadVisible());
        assertTrue(overview.transferVisible());
        assertFalse(overview.saveVisible());
        assertTrue(overview.transferButtonsEnabled());
        assertEquals("关闭", overview.closeButtonLabel());
        assertTrue(overview.hintCopy().contains("轻点上方任一单价或容量卡片"));

        // 2. Tapping any price/capacity slot expands crystal keypad & save CTA while hiding CSV transfer block
        LedgerSettingsSheet.SheetViewState editing = LedgerSettingsSheet.resolveViewState(
                LedgerSettingsSheet.Slot.PEAK_ELEC, false, true, false);
        assertTrue(editing.keypadVisible());
        assertFalse(editing.transferVisible());
        assertTrue(editing.saveVisible());
        assertEquals("取消", editing.closeButtonLabel());

        // 3. Collapsing keypad after modifying a price restores CSV transfer view while keeping Save CTA visible
        LedgerSettingsSheet.SheetViewState collapsedDirty = LedgerSettingsSheet.resolveViewState(
                null, true, true, false);
        assertFalse(collapsedDirty.keypadVisible());
        assertTrue(collapsedDirty.transferVisible());
        assertTrue(collapsedDirty.saveVisible());
        assertEquals("取消", collapsedDirty.closeButtonLabel());

        // 4. Busy CSV operation disables import/export buttons
        LedgerSettingsSheet.SheetViewState busyTransfer = LedgerSettingsSheet.resolveViewState(
                null, false, true, true);
        assertFalse(busyTransfer.transferButtonsEnabled());

        // 5. Opened mid-entry from LedgerEditor (hasTransferActions = false): keypad active, no CSV section
        LedgerSettingsSheet.SheetViewState fromEditor = LedgerSettingsSheet.resolveViewState(
                LedgerSettingsSheet.Slot.FUEL_PRICE, false, false, false);
        assertTrue(fromEditor.keypadVisible());
        assertFalse(fromEditor.transferVisible());
        assertTrue(fromEditor.saveVisible());
        assertEquals("取消", fromEditor.closeButtonLabel());
    }

    @Test
    public void settingsVehicleScopePrefersSelectedFilteredVehicleThenActiveVehicleThenBrand() {
        assertEquals("veh_second", LedgerScreen.resolveSettingsVehicleScope("veh_second", "veh_primary", "galaxy"));
        assertEquals("veh_primary", LedgerScreen.resolveSettingsVehicleScope(null, "veh_primary", "galaxy"));
        assertEquals("veh_primary", LedgerScreen.resolveSettingsVehicleScope("", "veh_primary", "galaxy"));
        assertEquals("galaxy", LedgerScreen.resolveSettingsVehicleScope(null, "", "galaxy"));
        assertEquals("", LedgerScreen.resolveSettingsVehicleScope(null, null, null));
    }

    @Test
    public void ledgerScreenUsesSymmetricalHeaderThumbFabAndConsolidatesPermanentBottomCards() throws Exception {
        assertEquals(40, LedgerScreen.HEADER_ICON_BUTTON_SIZE_DP);
        assertEquals(54, LedgerScreen.FAB_SIZE_DP);
        assertTrue(LedgerScreen.PAGE_SCROLL_BOTTOM_PADDING_DP >= 88);

        Path screenPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/LedgerScreen.java",
                "src/main/java/com/otrong/carcontrol/phone/LedgerScreen.java");
        String screenSrc = new String(Files.readAllBytes(screenPath), StandardCharsets.UTF_8);

        // Symmetrical top bar with unified clean R.drawable.ic_settings and no cramped topAddPill
        assertTrue(screenSrc.contains("R.drawable.ic_settings, \"账本设置\""));
        assertFalse(screenSrc.contains("topAddPill"));
        assertTrue(screenSrc.contains("pageFloatingButton = ui.addButton(\"记一笔\", FAB_SIZE_DP"));
        assertTrue(screenSrc.contains("page.addView(pageFloatingButton, pageFabBounds);"));

        // Permanent bottom management cards removed from main timeline scroll
        assertFalse(screenSrc.contains("油电单价与车辆容量"));
        assertFalse(screenSrc.contains("ui.heading(\"数据备份与迁移\""));

        // Consolidated into LedgerSettingsSheet
        Path sheetPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/LedgerSettingsSheet.java",
                "src/main/java/com/otrong/carcontrol/phone/LedgerSettingsSheet.java");
        String sheetSrc = new String(Files.readAllBytes(sheetPath), StandardCharsets.UTF_8);
        assertTrue(sheetSrc.contains("数据备份与迁移"));
        assertTrue(sheetSrc.contains("导入 CSV"));
        assertTrue(sheetSrc.contains("导出全部 CSV"));
        assertTrue(sheetSrc.contains("收起键盘"));
    }

    private static Path resolveProjectFile(String fromRepoRoot, String fromModuleDir) {
        Path p1 = Paths.get(fromModuleDir);
        if (Files.isRegularFile(p1)) return p1;
        Path p2 = Paths.get("app", fromModuleDir);
        if (Files.isRegularFile(p2)) return p2;
        return Paths.get("..", fromRepoRoot);
    }
}
