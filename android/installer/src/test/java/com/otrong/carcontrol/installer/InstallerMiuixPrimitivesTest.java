package com.otrong.carcontrol.installer;

import android.content.res.Configuration;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public final class InstallerMiuixPrimitivesTest {

    @Test
    public void themeModeParsingAndCyclingCoversSystemDayAndNight() {
        assertEquals(InstallerMiuixPrimitives.ThemeMode.SYSTEM,
                InstallerMiuixPrimitives.ThemeMode.fromKey(null));
        assertEquals(InstallerMiuixPrimitives.ThemeMode.SYSTEM,
                InstallerMiuixPrimitives.ThemeMode.fromKey("unknown"));
        assertEquals(InstallerMiuixPrimitives.ThemeMode.DAY,
                InstallerMiuixPrimitives.ThemeMode.fromKey(" day "));
        assertEquals(InstallerMiuixPrimitives.ThemeMode.NIGHT,
                InstallerMiuixPrimitives.ThemeMode.fromKey("NIGHT"));

        assertEquals(InstallerMiuixPrimitives.ThemeMode.DAY,
                InstallerMiuixPrimitives.nextThemeMode(InstallerMiuixPrimitives.ThemeMode.SYSTEM));
        assertEquals(InstallerMiuixPrimitives.ThemeMode.NIGHT,
                InstallerMiuixPrimitives.nextThemeMode(InstallerMiuixPrimitives.ThemeMode.DAY));
        assertEquals(InstallerMiuixPrimitives.ThemeMode.SYSTEM,
                InstallerMiuixPrimitives.nextThemeMode(InstallerMiuixPrimitives.ThemeMode.NIGHT));

        assertTrue(InstallerMiuixPrimitives.resolveIsDay(
                InstallerMiuixPrimitives.ThemeMode.DAY, Configuration.UI_MODE_NIGHT_YES));
        assertFalse(InstallerMiuixPrimitives.resolveIsDay(
                InstallerMiuixPrimitives.ThemeMode.NIGHT, Configuration.UI_MODE_NIGHT_NO));
        assertTrue(InstallerMiuixPrimitives.resolveIsDay(
                InstallerMiuixPrimitives.ThemeMode.SYSTEM, Configuration.UI_MODE_NIGHT_NO));
        assertFalse(InstallerMiuixPrimitives.resolveIsDay(
                InstallerMiuixPrimitives.ThemeMode.SYSTEM, Configuration.UI_MODE_NIGHT_YES));
    }

    @Test
    public void paletteEnforcesHyperBlueAccentsAndZeroNestedInnerTileBorders() {
        InstallerMiuixPrimitives.Palette dayGlass = InstallerMiuixPrimitives.paletteFor(true, true);
        InstallerMiuixPrimitives.Palette daySolid = InstallerMiuixPrimitives.paletteFor(true, false);
        InstallerMiuixPrimitives.Palette nightGlass = InstallerMiuixPrimitives.paletteFor(false, true);
        InstallerMiuixPrimitives.Palette nightSolid = InstallerMiuixPrimitives.paletteFor(false, false);

        assertEquals(InstallerMiuixPrimitives.HYPER_BLUE_DAY, dayGlass.accent());
        assertEquals(InstallerMiuixPrimitives.HYPER_BLUE_NIGHT_GLASS, nightGlass.accent());
        assertEquals(InstallerMiuixPrimitives.HYPER_BLUE_DARK, nightSolid.accent());

        // PR #442 tonal elevation: inner tiles strictly have zero stroke across all theme permutations
        assertEquals(0, dayGlass.innerTileStroke());
        assertEquals(0, daySolid.innerTileStroke());
        assertEquals(0, nightGlass.innerTileStroke());
        assertEquals(0, nightSolid.innerTileStroke());

        // Outer cards receive specular glass rim only when frosted glass is enabled
        assertNotEquals(0, dayGlass.outerCardStroke());
        assertNotEquals(0, nightGlass.outerCardStroke());
        assertEquals(0, daySolid.outerCardStroke());
        assertEquals(0, nightSolid.outerCardStroke());
    }

    @Test
    public void superellipseGeometryAndHeaderCollapseScaleClampCleanly() {
        assertEquals(0f, InstallerMiuixPrimitives.clampedCornerRadius(0f, 100f, 23f), 0.001f);
        assertEquals(20f, InstallerMiuixPrimitives.clampedCornerRadius(40f, 120f, 28f), 0.001f);
        assertEquals(23f, InstallerMiuixPrimitives.clampedCornerRadius(300f, 200f, 23f), 0.001f);
        assertEquals(23f * 0.62f, InstallerMiuixPrimitives.controlArmOffset(23f), 0.001f);

        assertEquals(0f, InstallerMiuixPrimitives.headerCollapseFraction(-10, 64), 0.001f);
        assertEquals(0.5f, InstallerMiuixPrimitives.headerCollapseFraction(32, 64), 0.001f);
        assertEquals(1.0f, InstallerMiuixPrimitives.headerCollapseFraction(180, 64), 0.001f);
        assertEquals(1.0f, InstallerMiuixPrimitives.headerTitleScale(0f), 0.001f);
        assertEquals(0.95f, InstallerMiuixPrimitives.headerTitleScale(0.5f), 0.001f);
        assertEquals(0.90f, InstallerMiuixPrimitives.headerTitleScale(1.0f), 0.001f);
    }

    @Test
    public void bottomSheetSurfaceAndSixDigitPinSanitizerBehaveDeterministically() {
        int dayBlur = InstallerBottomSheet.resolveSheetSurfaceColor(true, true, true);
        int dayFallback = InstallerBottomSheet.resolveSheetSurfaceColor(true, true, false);
        int nightSolid = InstallerBottomSheet.resolveSheetSurfaceColor(false, false, true);

        assertTrue(((dayBlur >>> 24) & 0xFF) < ((dayFallback >>> 24) & 0xFF));
        assertEquals(0xFF, (nightSolid >>> 24) & 0xFF);

        assertEquals("048291", InstallerUiKit.sanitizePinDigits(" 04-82a9199 "));
        assertEquals("", InstallerUiKit.sanitizePinDigits(null));
        assertEquals(-1, InstallerUiKit.activePinSlotIndex(2, false));
        assertEquals(0, InstallerUiKit.activePinSlotIndex(0, true));
        assertEquals(3, InstallerUiKit.activePinSlotIndex(3, true));
        assertEquals(5, InstallerUiKit.activePinSlotIndex(6, true));
    }

    @Test
    public void twoTabWorkspaceRoutingAndFourQuadrantCatalogFilterMatchRelayRules() {
        // Explicit deep links take priority
        assertEquals(InstallerActivity.WorkspaceTab.WEARABLE,
                InstallerActivity.resolveInitialWorkspaceTab(CompanionBridge.TargetTab.WEARABLE, false, true));
        assertEquals(InstallerActivity.WorkspaceTab.PHONE,
                InstallerActivity.resolveInitialWorkspaceTab(CompanionBridge.TargetTab.PHONE, true, false));

        // Default launcher entry routes to Phone when missing or outdated, Wearable when phone is current
        assertEquals(InstallerActivity.WorkspaceTab.PHONE,
                InstallerActivity.resolveInitialWorkspaceTab(CompanionBridge.TargetTab.DEFAULT, false, false));
        assertEquals(InstallerActivity.WorkspaceTab.PHONE,
                InstallerActivity.resolveInitialWorkspaceTab(CompanionBridge.TargetTab.DEFAULT, true, true));
        assertEquals(InstallerActivity.WorkspaceTab.WEARABLE,
                InstallerActivity.resolveInitialWorkspaceTab(CompanionBridge.TargetTab.DEFAULT, true, false));

        // Four-quadrant catalog filters
        assertTrue(WearableCatalog.isGroupVisible(
                WearableCatalog.EcosystemFilter.ALL, WearableCatalog.CatalogGroup.CAT_A));
        assertTrue(WearableCatalog.isGroupVisible(
                WearableCatalog.EcosystemFilter.ALL, WearableCatalog.CatalogGroup.CAT_B));
        assertFalse(WearableCatalog.isGroupVisible(
                WearableCatalog.EcosystemFilter.XIAOMI_VELA, WearableCatalog.CatalogGroup.CAT_A));
        assertTrue(WearableCatalog.isGroupVisible(
                WearableCatalog.EcosystemFilter.XIAOMI_VELA, WearableCatalog.CatalogGroup.CAT_B));
        assertTrue(WearableCatalog.isGroupVisible(
                WearableCatalog.EcosystemFilter.XIAOMI_VELA, WearableCatalog.CatalogGroup.CAT_C));
        assertTrue(WearableCatalog.isGroupVisible(
                WearableCatalog.EcosystemFilter.SMART_WATCH_APK, WearableCatalog.CatalogGroup.CAT_A));
        assertFalse(WearableCatalog.isGroupVisible(
                WearableCatalog.EcosystemFilter.SMART_WATCH_APK, WearableCatalog.CatalogGroup.CAT_B));
        assertTrue(WearableCatalog.isGroupVisible(
                WearableCatalog.EcosystemFilter.OTHER_AND_TRIAGE, WearableCatalog.CatalogGroup.OTHER_TRIAGE));
        assertFalse(WearableCatalog.isGroupVisible(
                WearableCatalog.EcosystemFilter.OTHER_AND_TRIAGE, WearableCatalog.CatalogGroup.CAT_C));
    }

    @Test
    public void watchUsbHardwareReactivePresentationElevatesCradleAndFoldsWirelessCleanly() {
        assertEquals(WatchInstallController.UsbPresentation.HIDDEN,
                WatchInstallController.resolveUsbPresentation(
                        WearableProfile.HUAWEI_WATCH_3_4, WatchUsbHelper.State.NONE));
        assertEquals(WatchInstallController.UsbPresentation.COMPACT_IDLE,
                WatchInstallController.resolveUsbPresentation(
                        WearableProfile.OPPO_ONEPLUS_WATCH, WatchUsbHelper.State.NONE));
        assertEquals(WatchInstallController.UsbPresentation.COMPACT_IDLE,
                WatchInstallController.resolveUsbPresentation(
                        WearableProfile.WATCH_5, WatchUsbHelper.State.NONE));

        assertEquals(WatchInstallController.UsbPresentation.ELEVATED_PRIMARY,
                WatchInstallController.resolveUsbPresentation(
                        WearableProfile.OPPO_ONEPLUS_WATCH, WatchUsbHelper.State.ADB_READY));
        assertEquals(WatchInstallController.UsbPresentation.ELEVATED_PRIMARY,
                WatchInstallController.resolveUsbPresentation(
                        WearableProfile.HUAWEI_WATCH_3_4, WatchUsbHelper.State.ATTACHED_NO_ADB));

        assertTrue(WatchInstallController.shouldAutoCollapseWirelessSection(
                WatchInstallController.UsbPresentation.ELEVATED_PRIMARY, false));
        assertFalse(WatchInstallController.shouldAutoCollapseWirelessSection(
                WatchInstallController.UsbPresentation.ELEVATED_PRIMARY, true));
        assertFalse(WatchInstallController.shouldAutoCollapseWirelessSection(
                WatchInstallController.UsbPresentation.COMPACT_IDLE, false));
    }

    @Test
    public void nearbyBandPickerFormatsSignalBadgeAndUnnamedFallbackCleanly() {
        assertEquals("已配对 · -54 dBm", NearbyBandPicker.formatSignalBadge(-54, true));
        assertEquals("已配对", NearbyBandPicker.formatSignalBadge(Short.MIN_VALUE, true));
        assertEquals("-68 dBm", NearbyBandPicker.formatSignalBadge(-68, false));
        assertEquals("", NearbyBandPicker.formatSignalBadge(0, false));

        NearbyBandPicker.Entry unnamed = new NearbyBandPicker.Entry("A2:10:20:30:40:01", "", true, -60);
        assertEquals("未广播名称的设备", unnamed.displayTitle());
        assertEquals("未广播名称的设备\nA2:10:20:30:40:01  ·  已配对", unnamed.label());
    }
}
