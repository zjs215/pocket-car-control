package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class LayoutStreamlineBatch1Test {

    @Test
    public void bluetoothKeyHidesDuplicateBottomStartStopButtonOnceBoundAndSyncsSwitchAccessibility() {
        // Unbound / setup steps must show the primary onboarding button
        assertTrue(BluetoothKeyPanelController.shouldShowPrimaryActionButton(
                MainActivity.KeyStep.CARD, false, false));
        assertTrue(BluetoothKeyPanelController.shouldShowPrimaryActionButton(
                MainActivity.KeyStep.AUTHORIZATION, false, false));
        assertTrue(BluetoothKeyPanelController.shouldShowPrimaryActionButton(
                MainActivity.KeyStep.KEY, false, false));

        // Bound states (READY / MONITORING) rely solely on top-right masterSwitch unless official app is missing
        assertFalse(BluetoothKeyPanelController.shouldShowPrimaryActionButton(
                MainActivity.KeyStep.READY, false, false));
        assertFalse(BluetoothKeyPanelController.shouldShowPrimaryActionButton(
                MainActivity.KeyStep.MONITORING, false, false));
        assertTrue(BluetoothKeyPanelController.shouldShowPrimaryActionButton(
                MainActivity.KeyStep.READY, true, false));
        assertTrue(BluetoothKeyPanelController.shouldShowPrimaryActionButton(
                MainActivity.KeyStep.KEY, false, true));

        // Master switch accessibility description tracks start/stop action for screen readers & KeyPanelSmoke
        assertEquals("启用无感钥匙监测",
                BluetoothKeyPanelController.masterSwitchContentDescription(false, false));
        assertEquals("启用监测",
                BluetoothKeyPanelController.masterSwitchContentDescription(true, false));
        assertEquals("停止监测",
                BluetoothKeyPanelController.masterSwitchContentDescription(true, true));

        // Compact 3-pill labels & bound-only utility row
        assertEquals("靠近解锁 · 开",
                BluetoothKeyPanelController.quickActionPillLabel("靠近解锁", true));
        assertEquals("离开上锁 · 关",
                BluetoothKeyPanelController.quickActionPillLabel("离开上锁", false));
        assertFalse(BluetoothKeyPanelController.shouldShowUtilityFooter(false));
        assertTrue(BluetoothKeyPanelController.shouldShowUtilityFooter(true));
    }

    @Test
    public void voiceAndQuickTilesPromoteNfcAndHideHealthyNotificationAccessCta() {
        assertEquals("nfc_automation", HomeFeature.NFC_AUTOMATION.key);
        assertEquals("NFC 碰一碰", HomeFeature.NFC_AUTOMATION.label);
        assertEquals("NFC 碰一碰", NfcSectionController.CARD_TITLE);
        assertEquals("quick_tiles", HomeFeature.QUICK_TILES.key);
        assertEquals("快捷开关", HomeFeature.QUICK_TILES.label);
        assertEquals("快捷开关", QuickTilesSectionController.CARD_TITLE);

        // Voice panel hides top-level Notification Access button when granted and healthy
        assertFalse(VoiceSectionController.shouldShowTopLevelNotificationAccessButton(true, false, false));
        assertTrue(VoiceSectionController.shouldShowTopLevelNotificationAccessButton(false, false, false));
        assertTrue(VoiceSectionController.shouldShowTopLevelNotificationAccessButton(true, true, false));
        assertTrue(VoiceSectionController.shouldShowTopLevelNotificationAccessButton(true, false, true));
    }

    @Test
    public void wearableAndSettingsPreserveLedgerFabAndCoLocatedLogsWhileTrimmingRedundantRows() throws Exception {
        // Explicit user layout constraints:
        // 1. Cockpit bottom-right Ledger FAB stays preserved
        assertTrue(HomeLayoutMode.showsLedgerFloatingButton(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.COCKPIT, true));
        // 2. Runtime Logs remain co-located at the bottom of Wearable tab
        assertEquals(Arrays.asList(HomeFeature.WEARABLE, HomeFeature.LOGS),
                HomeLayoutMode.orderedFeaturesFor(
                        HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.WEARABLE, Collections.<HomeFeature>emptyList()));

        // Settings page hides Classic-only 5-module checkbox/drag-order list while in 3-Tab mode
        assertFalse(SettingsPageController.shouldShowClassicModuleOrderSettings(HomeLayoutMode.Mode.THREE_TAB));
        assertTrue(SettingsPageController.shouldShowClassicModuleOrderSettings(HomeLayoutMode.Mode.CLASSIC));

        // Source guard: Wearable top-level card removes duplicate wearSettingsStrip outside Bento grid
        // while keeping "穿戴端显示设置按钮" inside openInteractionSettingsDialog()
        Path wearCtrlPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/WearableSectionController.java",
                "src/main/java/com/otrong/carcontrol/phone/WearableSectionController.java");
        String wearSrc = new String(Files.readAllBytes(wearCtrlPath), StandardCharsets.UTF_8);
        assertFalse(wearSrc.contains("wearSettingsStrip"));
        assertTrue(wearSrc.contains("穿戴端显示设置按钮"));
    }

    private static Path resolveProjectFile(String fromRepoRoot, String fromModuleDir) {
        Path p1 = Paths.get(fromModuleDir);
        if (Files.isRegularFile(p1)) return p1;
        Path p2 = Paths.get("app", fromModuleDir);
        if (Files.isRegularFile(p2)) return p2;
        return Paths.get("..", fromRepoRoot);
    }
}
