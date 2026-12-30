package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.BackdropBlurView;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class MiuixLayoutAndPrimitivesTest {

    @Test
    public void squircleGeometryClampsRadiusAndComputesG2ControlArm() {
        assertEquals(0f, SquircleDrawable.clampedCornerRadius(0f, 100f, 23f), 0.001f);
        assertEquals(0f, SquircleDrawable.clampedCornerRadius(200f, 100f, -5f), 0.001f);
        assertEquals(23f, SquircleDrawable.clampedCornerRadius(320f, 140f, 23f), 0.001f);
        // Pill clamping when requested radius exceeds half of shortest side
        assertEquals(24f, SquircleDrawable.clampedCornerRadius(200f, 48f, 30f), 0.001f);
        assertEquals(23f * 0.62f, SquircleDrawable.controlArmOffset(23f), 0.001f);

        assertEquals(0f, HandheldMotion.headerCollapseFraction(0, 112), 0.001f);
        assertEquals(0.5f, HandheldMotion.headerCollapseFraction(56, 112), 0.001f);
        assertEquals(1f, HandheldMotion.headerCollapseFraction(240, 112), 0.001f);
        assertEquals(1.0f, HandheldMotion.headerTitleScale(0f), 0.001f);
        assertEquals(0.95f, HandheldMotion.headerTitleScale(0.5f), 0.001f);
        assertEquals(0.90f, HandheldMotion.headerTitleScale(1f), 0.001f);
    }

    @Test
    public void paletteMapperAndDayDetectionUnifyPrimaryAndSecondaryScreens() {
        assertEquals(MiuixUiPrimitives.PALETTE_DARK, MiuixUiPrimitives.paletteFor(null));
        assertEquals(MiuixUiPrimitives.HYPER_BLUE_DARK, MiuixUiPrimitives.paletteFor(null).accent());

        assertEquals(MiuixUiPrimitives.PALETTE_LIGHT, MiuixUiPrimitives.paletteFor(ThemeStyles.DAY));
        assertEquals(MiuixUiPrimitives.HYPER_BLUE_DAY, MiuixUiPrimitives.paletteFor(ThemeStyles.DAY).accent());
        assertTrue(MiuixUiPrimitives.isDayPalette(ThemeStyles.DAY));
        assertTrue(MiuixUiPrimitives.isDayPalette(MiuixUiPrimitives.PALETTE_LIGHT));
        assertTrue(ThemeDialogs.isDayPalette(ThemeStyles.DAY));

        assertEquals(MiuixUiPrimitives.PALETTE_NIGHT_GLASS, MiuixUiPrimitives.paletteFor(ThemeStyles.NIGHT));
        assertEquals(MiuixUiPrimitives.HYPER_BLUE_NIGHT_GLASS, MiuixUiPrimitives.paletteFor(ThemeStyles.NIGHT).accent());
        assertFalse(MiuixUiPrimitives.isDayPalette(ThemeStyles.NIGHT));
        assertFalse(MiuixUiPrimitives.isDayPalette(null));

        assertEquals(23, MiuixUiPrimitives.upgradedCardRadiusDp(18));
        assertEquals(23, MiuixUiPrimitives.upgradedCardRadiusDp(20));
        assertEquals(20, MiuixUiPrimitives.upgradedCardRadiusDp(16));
        assertEquals(18, MiuixUiPrimitives.upgradedCardRadiusDp(14));
    }

    @Test
    public void frostedGlassTokensProvideTrueTranslucencyAndGracefulFallback() {
        assertTrue(MiuixUiPrimitives.isPhoneGlassEnabled(null));

        // Translucent frosted glass cards (< 215 alpha) when glass is enabled vs 255 opaque when disabled
        int nightGlassCard = MiuixUiPrimitives.glassCardFill(false, false, true);
        int dayGlassCard = MiuixUiPrimitives.glassCardFill(true, false, true);
        int nightSolidCard = MiuixUiPrimitives.glassCardFill(false, false, false);
        int daySolidCard = MiuixUiPrimitives.glassCardFill(true, false, false);

        assertTrue(((nightGlassCard >>> 24) & 0xFF) <= 185);
        assertTrue(((nightGlassCard >>> 24) & 0xFF) >= 145);
        assertTrue(((dayGlassCard >>> 24) & 0xFF) <= 210);
        assertTrue(((dayGlassCard >>> 24) & 0xFF) >= 175);
        assertEquals(255, (nightSolidCard >>> 24) & 0xFF);
        assertEquals(255, (daySolidCard >>> 24) & 0xFF);

        // Live hardware blur on API 31+ uses lower tint opacity than non-blur fallback
        int liveNavFill = MiuixUiPrimitives.glassChromeFill(ThemeStyles.NIGHT, true, true);
        int fallbackNavFill = MiuixUiPrimitives.glassChromeFill(ThemeStyles.NIGHT, true, false);
        assertTrue(((liveNavFill >>> 24) & 0xFF) < ((fallbackNavFill >>> 24) & 0xFF));

        // Bottom-sheet window glass surface resolution
        int blurredSheet = ThemeDialogs.resolveSheetSurfaceColor(0xFF161F33, false, true, true);
        int fallbackSheet = ThemeDialogs.resolveSheetSurfaceColor(0xFF161F33, false, true, false);
        int solidSheet = ThemeDialogs.resolveSheetSurfaceColor(0xFF161F33, false, false, true);
        assertTrue(((blurredSheet >>> 24) & 0xFF) < ((fallbackSheet >>> 24) & 0xFF));
        assertEquals(255, (solidSheet >>> 24) & 0xFF);
    }

    @Test
    public void threeTabHorizontalSwipeClampsOverscrollAndResolvesFlingAndDistanceCleanly() {
        assertEquals(0, HomeLayoutMode.tabIndex(HomeLayoutMode.Tab.COCKPIT));
        assertEquals(1, HomeLayoutMode.tabIndex(HomeLayoutMode.Tab.SEAMLESS));
        assertEquals(2, HomeLayoutMode.tabIndex(HomeLayoutMode.Tab.WEARABLE));
        assertEquals(HomeLayoutMode.Tab.COCKPIT, HomeLayoutMode.tabAt(-1));
        assertEquals(HomeLayoutMode.Tab.SEAMLESS, HomeLayoutMode.tabAt(1));
        assertEquals(HomeLayoutMode.Tab.WEARABLE, HomeLayoutMode.tabAt(5));

        // Pass-through within [0, 2] and damped rubber-band overscroll outside [0, 2]
        assertEquals(0.65f, HomeLayoutMode.clampDeckPosition(0.65f), 0.001f);
        assertEquals(1.45f, HomeLayoutMode.clampDeckPosition(1.45f), 0.001f);
        float leftOverscroll = HomeLayoutMode.clampDeckPosition(-0.50f);
        assertTrue(leftOverscroll < 0f && leftOverscroll >= -HomeLayoutMode.MAX_EDGE_OVERSCROLL);
        float rightOverscroll = HomeLayoutMode.clampDeckPosition(2.80f);
        assertTrue(rightOverscroll > 2f && rightOverscroll <= 2f + HomeLayoutMode.MAX_EDGE_OVERSCROLL);

        // Slow drag below threshold snaps back to start tab
        assertEquals(0, HomeLayoutMode.resolveSettleTabIndex(0, 0.18f, 0f, 400f));
        assertEquals(1, HomeLayoutMode.resolveSettleTabIndex(1, 0.82f, 0f, 400f));

        // Drag past 26% commits to adjacent tab
        assertEquals(1, HomeLayoutMode.resolveSettleTabIndex(0, 0.30f, 0f, 400f));
        assertEquals(2, HomeLayoutMode.resolveSettleTabIndex(1, 1.32f, 0f, 400f));
        assertEquals(1, HomeLayoutMode.resolveSettleTabIndex(2, 1.68f, 0f, 400f));
        assertEquals(0, HomeLayoutMode.resolveSettleTabIndex(1, 0.70f, 0f, 400f));

        // Fast fling advances/retreats even on short drag displacement, clamping at outer tabs
        assertEquals(1, HomeLayoutMode.resolveSettleTabIndex(0, 0.09f, -950f, 400f));
        assertEquals(2, HomeLayoutMode.resolveSettleTabIndex(1, 1.10f, -820f, 400f));
        assertEquals(2, HomeLayoutMode.resolveSettleTabIndex(2, 2.05f, -1200f, 400f));
        assertEquals(0, HomeLayoutMode.resolveSettleTabIndex(1, 0.91f, 920f, 400f));
        assertEquals(0, HomeLayoutMode.resolveSettleTabIndex(0, -0.05f, 1100f, 400f));

        // Header scroll Y interpolates smoothly across tabs during horizontal drag
        assertEquals(100, HomeLayoutMode.interpolateHeaderScrollY(100, 0, 200, 0f));
        assertEquals(50, HomeLayoutMode.interpolateHeaderScrollY(100, 0, 200, 0.5f));
        assertEquals(0, HomeLayoutMode.interpolateHeaderScrollY(100, 0, 200, 1.0f));
        assertEquals(100, HomeLayoutMode.interpolateHeaderScrollY(100, 0, 200, 1.5f));
        assertEquals(200, HomeLayoutMode.interpolateHeaderScrollY(100, 0, 200, 2.0f));
    }

    @Test
    public void layoutModeDefaultsToSchemeBThreeTabAndParsesClassicCleanly() {
        assertEquals(HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.parseMode(null));
        assertEquals(HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.parseMode(""));
        assertEquals(HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.parseMode("three_tab"));
        assertEquals(HomeLayoutMode.Mode.CLASSIC, HomeLayoutMode.parseMode("classic"));
        assertEquals(HomeLayoutMode.Mode.CLASSIC, HomeLayoutMode.parseMode(" CLASSIC "));

        assertEquals(HomeLayoutMode.Tab.COCKPIT, HomeLayoutMode.parseTab(null));
        assertEquals(HomeLayoutMode.Tab.SEAMLESS, HomeLayoutMode.parseTab("seamless"));
        assertEquals(HomeLayoutMode.Tab.WEARABLE, HomeLayoutMode.parseTab("wearable"));
    }

    @Test
    public void schemeBThreeTabKeepsCockpitGhostAliveAcrossSeamlessAndWearableTabs() {
        // Redline 1: On Cockpit tab or Classic mode, primary cockpit scroll is active in foreground.
        assertFalse(HomeLayoutMode.shouldGhostKeepAliveCockpitScroll(
                HomeLayoutMode.Mode.CLASSIC, HomeLayoutMode.Tab.SEAMLESS));
        assertFalse(HomeLayoutMode.shouldGhostKeepAliveCockpitScroll(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.COCKPIT));
        assertFalse(HomeLayoutMode.showsFeatureTabOverlay(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.COCKPIT));

        // On Seamless and Wearable tabs, primary cockpit scroll stays View.VISIBLE in ghost keep-alive mode.
        assertTrue(HomeLayoutMode.shouldGhostKeepAliveCockpitScroll(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.SEAMLESS));
        assertTrue(HomeLayoutMode.shouldGhostKeepAliveCockpitScroll(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.WEARABLE));
        assertTrue(HomeLayoutMode.showsFeatureTabOverlay(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.SEAMLESS));
        assertTrue(HomeLayoutMode.showsFeatureTabOverlay(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.WEARABLE));
    }

    @Test
    public void schemeBDistributesPanelsIntoCockpitSeamlessAndWearableWithCoLocatedLogs() {
        // Tab 1 (座舱): hides all 5 secondary feature cards so cockpit + auth bar stay crisp
        for (HomeFeature f : HomeFeature.values()) {
            assertFalse(HomeLayoutMode.showsFeaturePanel(
                    HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.COCKPIT, f, true, false));
        }

        // Tab 2 (无感): shows Bluetooth Key + Voice + NFC + Quick Tiles (even if unchecked in old single-page prefs)
        assertTrue(HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                HomeLayoutMode.Tab.SEAMLESS, HomeFeature.BLUETOOTH_KEY, false));
        assertTrue(HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                HomeLayoutMode.Tab.SEAMLESS, HomeFeature.VOICE, false));
        assertTrue(HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                HomeLayoutMode.Tab.SEAMLESS, HomeFeature.NFC_AUTOMATION, false));
        assertTrue(HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                HomeLayoutMode.Tab.SEAMLESS, HomeFeature.QUICK_TILES, false));
        assertFalse(HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                HomeLayoutMode.Tab.SEAMLESS, HomeFeature.WEARABLE, false));
        assertFalse(HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                HomeLayoutMode.Tab.SEAMLESS, HomeFeature.LOGS, false));

        // Read-only brands suppress Voice & Quick Tiles while preserving NFC card for vehicle refresh tags
        assertFalse(HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                HomeLayoutMode.Tab.SEAMLESS, HomeFeature.VOICE, true));
        assertFalse(HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                HomeLayoutMode.Tab.SEAMLESS, HomeFeature.QUICK_TILES, true));
        assertTrue(HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                HomeLayoutMode.Tab.SEAMLESS, HomeFeature.NFC_AUTOMATION, true));

        // Tab 3 (穿戴): shows Wearable 2x2 card + co-located Runtime Logs right below it!
        assertTrue(HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                HomeLayoutMode.Tab.WEARABLE, HomeFeature.WEARABLE, false));
        assertTrue(HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                HomeLayoutMode.Tab.WEARABLE, HomeFeature.LOGS, false));
        assertFalse(HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                HomeLayoutMode.Tab.WEARABLE, HomeFeature.BLUETOOTH_KEY, false));
        assertEquals(List.of(HomeFeature.WEARABLE, HomeFeature.LOGS),
                HomeLayoutMode.orderedFeaturesFor(
                        HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.WEARABLE, List.of()));
    }

    @Test
    public void classicSinglePageModePreservesUserCheckboxesAndCustomOrderingVerbatim() {
        assertFalse(HomeLayoutMode.showsBottomNavBar(HomeLayoutMode.Mode.CLASSIC));
        assertEquals(0, HomeLayoutMode.extraBottomScrollPaddingDp(HomeLayoutMode.Mode.CLASSIC));
        assertTrue(HomeLayoutMode.extraBottomScrollPaddingDp(HomeLayoutMode.Mode.THREE_TAB) >= 72);

        List<HomeFeature> customOrder = List.of(
                HomeFeature.WEARABLE,
                HomeFeature.LOGS,
                HomeFeature.BLUETOOTH_KEY,
                HomeFeature.VOICE,
                HomeFeature.QUICK_TILES);
        assertEquals(customOrder, HomeLayoutMode.orderedFeaturesFor(
                HomeLayoutMode.Mode.CLASSIC, HomeLayoutMode.Tab.WEARABLE, customOrder));

        assertTrue(HomeLayoutMode.showsFeaturePanel(
                HomeLayoutMode.Mode.CLASSIC, HomeLayoutMode.Tab.COCKPIT, HomeFeature.LOGS, true, false));
        assertFalse(HomeLayoutMode.showsFeaturePanel(
                HomeLayoutMode.Mode.CLASSIC, HomeLayoutMode.Tab.COCKPIT, HomeFeature.LOGS, false, false));
    }

    @Test
    public void deepLinkAndBackNavigationPoliciesRouteSmoothly() {
        assertEquals(HomeLayoutMode.Tab.SEAMLESS,
                HomeLayoutMode.tabForDeepLink(HomeLayoutMode.DeepLinkTarget.BLUETOOTH_KEY_NOTIFICATION));
        assertEquals(HomeLayoutMode.Tab.WEARABLE,
                HomeLayoutMode.tabForDeepLink(HomeLayoutMode.DeepLinkTarget.WEAR_INSTALLER_RETURN));
        assertEquals(HomeLayoutMode.Tab.WEARABLE,
                HomeLayoutMode.tabForDeepLink(HomeLayoutMode.DeepLinkTarget.ONBOARDING_WEAR_STEP));
        assertEquals(HomeLayoutMode.Tab.COCKPIT,
                HomeLayoutMode.tabForDeepLink(HomeLayoutMode.DeepLinkTarget.COCKPIT_CONTROL));

        // Back button returns from Seamless/Wearable to Cockpit when no subpage is open
        assertTrue(HomeLayoutMode.shouldInterceptBackToCockpit(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.SEAMLESS, false));
        assertTrue(HomeLayoutMode.shouldInterceptBackToCockpit(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.WEARABLE, false));
        assertFalse(HomeLayoutMode.shouldInterceptBackToCockpit(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.SEAMLESS, true));
        assertFalse(HomeLayoutMode.shouldInterceptBackToCockpit(
                HomeLayoutMode.Mode.THREE_TAB, HomeLayoutMode.Tab.COCKPIT, false));
        assertFalse(HomeLayoutMode.shouldInterceptBackToCockpit(
                HomeLayoutMode.Mode.CLASSIC, HomeLayoutMode.Tab.SEAMLESS, false));
    }

    @Test
    public void backdropDimensionResolverNeverExpandsWrapContentAtMostSpecToFullScreen() {
        // Android View.MeasureSpec constants: EXACTLY = 1 << 30, AT_MOST = 2 << 30, UNSPECIFIED = 0
        int unspec = 0;
        int exactly = 1 << 30;
        int atMost = 2 << 30;

        // Regression guard for P0 white-screen overlay bug: inside a WRAP_CONTENT FrameLayout,
        // MATCH_PARENT backdrop children receive AT_MOST(screenHeight) and must NEVER expand to 2400px!
        assertEquals(0, BackdropBlurView.resolveBackdropDimension(atMost, 2400, 0));
        assertEquals(24, BackdropBlurView.resolveBackdropDimension(atMost, 2400, 24));
        assertEquals(18, BackdropBlurView.resolveBackdropDimension(atMost, 18, 24));

        // AnchoredGlassBarHost passes MeasureSpec.EXACTLY(headerColumnHeight) (~186px), which fits 1:1
        assertEquals(186, BackdropBlurView.resolveBackdropDimension(exactly, 186, 0));
        assertEquals(1080, BackdropBlurView.resolveBackdropDimension(exactly, 1080, 0));
        assertEquals(0, BackdropBlurView.resolveBackdropDimension(unspec, 2400, 0));
    }

    @Test
    public void wearableThemeAnchoredTileNeverInflatesUnderAtMostViewportSpecYetHonorsRowUniformHeight() {
        int unspec = 0;
        int exactly = 1 << 30;
        int atMost = 2 << 30;

        // Regression guard for connected-wearable 2-tile bug: when ScrollView / LinearLayout passes
        // AT_MOST(1800px), themePreview must wrap its foreground copy height (~220px, >= minHeight 204px)
        // instead of letting MATCH_PARENT themePreviewShade expand to 1800px and clip Bento Row 2 & Logs!
        assertEquals(220, WearableSectionController.resolveAnchoredTileHeight(220, 204, atMost, 1800));
        assertEquals(204, WearableSectionController.resolveAnchoredTileHeight(160, 204, atMost, 1800));
        assertEquals(220, WearableSectionController.resolveAnchoredTileHeight(220, 204, unspec, 0));
        assertEquals(150, WearableSectionController.resolveAnchoredTileHeight(220, 204, atMost, 150));

        // When horizontal LinearLayout.forceUniformHeight equalizes Row 1 tiles to a taller sibling (248px),
        // MeasureSpec.EXACTLY(248) is still honored 1:1 so side-by-side tiles align cleanly.
        assertEquals(248, WearableSectionController.resolveAnchoredTileHeight(204, 204, exactly, 248));
    }

    @Test
    public void dayPhotoWallpaperHeaderTransitionsFromLightScrimInkToDarkGlassInkOnScroll() {
        // At scrollY = 0 over Day photo wallpaper scrim: crisp light text/icons & white status bar icons
        int topDayPhotoInk = MiuixUiPrimitives.headerForegroundColor(false, ThemeStyles.DAY, true, 0f);
        assertEquals(0xFFF5F8FC, topDayPhotoInk);
        assertFalse(MiuixUiPrimitives.shouldUseLightStatusBarIcons(ThemeStyles.DAY, false, true, 0f));

        // At scroll collapse = 1.0 over Day frosted-white header bar: transitions to dark Day ink & dark status bar icons
        int collapsedDayPhotoInk = MiuixUiPrimitives.headerForegroundColor(false, ThemeStyles.DAY, true, 1f);
        assertEquals(MiuixUiPrimitives.LIGHT_INK, collapsedDayPhotoInk);
        assertTrue(MiuixUiPrimitives.shouldUseLightStatusBarIcons(ThemeStyles.DAY, false, true, 0.5f));
        assertTrue(MiuixUiPrimitives.shouldUseLightStatusBarIcons(ThemeStyles.DAY, false, true, 1f));

        // Mid-scroll blends smoothly between light scrim ink and dark Day ink
        int midInk = MiuixUiPrimitives.headerForegroundColor(false, ThemeStyles.DAY, true, 0.5f);
        int midRed = (midInk >>> 16) & 0xFF;
        assertTrue(midRed > 40 && midRed < 220);

        // Capsule fill over Day photo wallpaper transitions from translucent white to subtle dark-slate tint
        int topPill = MiuixUiPrimitives.headerCapsuleFillColor(ThemeStyles.DAY, true, true, 0f);
        int collapsedPill = MiuixUiPrimitives.headerCapsuleFillColor(ThemeStyles.DAY, true, true, 1f);
        assertEquals(0x2AFFFFFF, topPill);
        assertEquals(0x14111827, collapsedPill);

        // Aurora Glass Day (!photoScrimActive) always uses dark ink and dark status bar icons
        assertEquals(MiuixUiPrimitives.LIGHT_INK,
                MiuixUiPrimitives.headerForegroundColor(false, ThemeStyles.DAY, false, 0f));
        assertTrue(MiuixUiPrimitives.shouldUseLightStatusBarIcons(ThemeStyles.DAY, false, false, 0f));

        // Night themes always keep light ink and light status bar icons
        assertEquals(0xFFF5F8FC,
                MiuixUiPrimitives.headerForegroundColor(false, ThemeStyles.NIGHT, true, 1f));
        assertFalse(MiuixUiPrimitives.shouldUseLightStatusBarIcons(ThemeStyles.NIGHT, false, true, 1f));
        assertFalse(MiuixUiPrimitives.shouldUseLightStatusBarIcons(ThemeStyles.NIGHT, true, false, 1f));
    }
}
