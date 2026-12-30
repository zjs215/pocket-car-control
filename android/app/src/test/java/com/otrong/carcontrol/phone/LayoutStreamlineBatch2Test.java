package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class LayoutStreamlineBatch2Test {

    @Test
    public void cockpitControlBarHidesRedundantSlotSummaryInFullReadyNativeCockpit() {
        // Full 4/4 recognition on Native Cockpit: hide duplicate "自动识别 · 1 车锁..." summary
        assertFalse(CockpitControlBarPolicy.shouldShowRecognizedSlotSummary(
                false, false, true, true));
        // Empty recognized items: hidden
        assertFalse(CockpitControlBarPolicy.shouldShowRecognizedSlotSummary(
                false, false, false, false));

        // Incomplete recognition (e.g. 2/4), official card page, or 10-min strict refresh stale: shown
        assertTrue(CockpitControlBarPolicy.shouldShowRecognizedSlotSummary(
                false, true, true, true));
        assertTrue(CockpitControlBarPolicy.shouldShowRecognizedSlotSummary(
                false, false, false, true));
        assertTrue(CockpitControlBarPolicy.shouldShowRecognizedSlotSummary(
                true, false, true, false));
    }

    @Test
    public void cockpitControlBarCollapsesRoutineArmedProseAndFoldsMaintenanceIntoMoreMenu() {
        // Armed without accidental foregroundLaunch stays single-row compact; disarmed or fg warning expands
        assertFalse(CockpitControlBarPolicy.shouldShowInlineControlHint(true, false));
        assertTrue(CockpitControlBarPolicy.shouldShowInlineControlHint(true, true));
        assertTrue(CockpitControlBarPolicy.shouldShowInlineControlHint(false, false));

        // Primary inline Configure button surfaces only when disarmed and blocked on setup / 0 ready
        assertTrue(CockpitControlBarPolicy.shouldShowInlinePrimaryConfigureButton(false, true, false, true));
        assertTrue(CockpitControlBarPolicy.shouldShowInlinePrimaryConfigureButton(false, false, false, true));
        assertFalse(CockpitControlBarPolicy.shouldShowInlinePrimaryConfigureButton(false, false, true, true));
        assertFalse(CockpitControlBarPolicy.shouldShowInlinePrimaryConfigureButton(true, false, true, true));
        assertFalse(CockpitControlBarPolicy.shouldShowInlinePrimaryConfigureButton(false, true, false, false));

        // Maintenance menu adapts dynamically to capability flags
        List<CockpitControlBarPolicy.MaintenanceItem> fullMenu =
                CockpitControlBarPolicy.buildMaintenanceMenuItems(true, true, true, true);
        assertEquals(Arrays.asList(
                CockpitControlBarPolicy.MaintenanceItem.CONFIGURE_WIDGET,
                CockpitControlBarPolicy.MaintenanceItem.LYNK_MANUAL_MARK,
                CockpitControlBarPolicy.MaintenanceItem.RECENT_CONTROLS,
                CockpitControlBarPolicy.MaintenanceItem.EXPORT_SNAPSHOT,
                CockpitControlBarPolicy.MaintenanceItem.REBIND_WIDGET), fullMenu);

        List<CockpitControlBarPolicy.MaintenanceItem> minimalMenu =
                CockpitControlBarPolicy.buildMaintenanceMenuItems(false, false, false, true);
        assertEquals(Arrays.asList(
                CockpitControlBarPolicy.MaintenanceItem.EXPORT_SNAPSHOT,
                CockpitControlBarPolicy.MaintenanceItem.REBIND_WIDGET), minimalMenu);
    }

    @Test
    public void quickStripFormatsSymmetricTwoColumnAndFullWidthParkingAndRecentLabels() {
        assertEquals("停车记忆卡　·　拍照或手填车位　›",
                CockpitControlBarPolicy.formatCompactParkingLabel(null, false));
        assertEquals("停车记忆　›\n拍照或手填车位",
                CockpitControlBarPolicy.formatCompactParkingLabel(null, true));

        ParkingCard saved = new ParkingCard("B2", "C", "058", "", 1700000000000L, 0L);
        String expectedTime = saved.time();
        assertTrue(CockpitControlBarPolicy.formatCompactParkingLabel(saved, true).startsWith("停车 "));
        assertTrue(CockpitControlBarPolicy.formatCompactParkingLabel(saved, true).contains("\n" + expectedTime));
        assertTrue(CockpitControlBarPolicy.formatCompactParkingLabel(saved, false).contains(expectedTime + " 记录"));

        assertEquals("", CockpitControlBarPolicy.formatCompactRecentControlLabel(""));
        assertEquals("", CockpitControlBarPolicy.formatCompactRecentControlLabel("   "));
        assertEquals("最近车控　›\n14:32 已派发解锁",
                CockpitControlBarPolicy.formatCompactRecentControlLabel("14:32 已派发解锁"));
    }

    @Test
    public void onboardingChecklistAutoCollapsesOnceBrandAndWidgetControlAreReady() {
        // Fresh user (0/4 or 1/4 without armed widget): expanded by default
        assertFalse(OnboardingChecklistController.shouldAutoCollapseSteps(false, false, false, null));
        assertFalse(OnboardingChecklistController.shouldAutoCollapseSteps(true, false, false, null));

        // Bound & armed car owner (steps 1 & 2 done): auto-collapses into 1-line progress header
        assertTrue(OnboardingChecklistController.shouldAutoCollapseSteps(true, true, false, null));

        // Reopened from Settings or explicitly expanded by user tap: stays expanded
        assertFalse(OnboardingChecklistController.shouldAutoCollapseSteps(true, true, true, null));
        assertFalse(OnboardingChecklistController.shouldAutoCollapseSteps(true, true, false, Boolean.TRUE));
        assertTrue(OnboardingChecklistController.shouldAutoCollapseSteps(true, false, false, Boolean.FALSE));
    }

    @Test
    public void cockpitPreservesKeepAliveRedlineAndLedgerFabWhileCompactingHomeLedgerTimeline() throws Exception {
        Path mainPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/MainActivity.java",
                "src/main/java/com/otrong/carcontrol/phone/MainActivity.java");
        String mainSrc = new String(Files.readAllBytes(mainPath), StandardCharsets.UTF_8);

        // Redline 1 & user habit constraint: KeepAliveWidgetContainer and bottom-right Ledger FAB stay intact
        assertTrue(mainSrc.contains("new PhoneCockpitCard.KeepAliveWidgetContainer("));
        assertTrue(mainSrc.contains("View ledgerButton = ledger.floatingButton();"));
        assertTrue(mainSrc.contains("homeRoot.addView(ledgerButton, ledgerButtonBounds);"));
        assertTrue(mainSrc.contains("CockpitControlBarPolicy.MORE_MENU_BUTTON_LABEL"));

        Path ledgerPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/LedgerScreen.java",
                "src/main/java/com/otrong/carcontrol/phone/LedgerScreen.java");
        String ledgerSrc = new String(Files.readAllBytes(ledgerPath), StandardCharsets.UTF_8);
        assertTrue(ledgerSrc.contains("ui.add(homePanel, summaryTile,"));
        assertFalse(ledgerSrc.contains("homeEntries"));
        assertFalse(ledgerSrc.contains("ui.add(homePanel, timelineContainer,"));
    }

    private static Path resolveProjectFile(String fromRepoRoot, String fromModuleDir) {
        Path p1 = Paths.get(fromModuleDir);
        if (Files.isRegularFile(p1)) return p1;
        Path p2 = Paths.get("app", fromModuleDir);
        if (Files.isRegularFile(p2)) return p2;
        return Paths.get("..", fromRepoRoot);
    }
}
