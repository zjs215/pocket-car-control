package com.otrong.carcontrol.installer;

import android.content.res.Configuration;

import com.otrong.carcontrol.handheld.BottomNavMotion;
import com.otrong.carcontrol.handheld.BottomNavScrollHideTracker;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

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
    public void superellipseGeometryHeaderCollapseAndScrollInterpolationClampCleanly() {
        assertEquals(0f, SquircleDrawable.clampedCornerRadius(0f, 100f, 23f), 0.001f);
        assertEquals(20f, SquircleDrawable.clampedCornerRadius(40f, 120f, 28f), 0.001f);
        assertEquals(23f, SquircleDrawable.clampedCornerRadius(300f, 200f, 23f), 0.001f);
        assertEquals(23f * 0.62f, SquircleDrawable.controlArmOffset(23f), 0.001f);

        assertEquals(0f, HandheldMotion.headerCollapseFraction(-10, 64), 0.001f);
        assertEquals(0.5f, HandheldMotion.headerCollapseFraction(32, 64), 0.001f);
        assertEquals(1.0f, HandheldMotion.headerCollapseFraction(180, 64), 0.001f);
        assertEquals(1.0f, HandheldMotion.headerTitleScale(0f), 0.001f);
        assertEquals(0.95f, HandheldMotion.headerTitleScale(0.5f), 0.001f);
        assertEquals(0.90f, HandheldMotion.headerTitleScale(1.0f), 0.001f);

        assertEquals(20, InstallerMiuixPrimitives.interpolateScrollY(20, 120, 0f));
        assertEquals(70, InstallerMiuixPrimitives.interpolateScrollY(20, 120, 0.5f));
        assertEquals(120, InstallerMiuixPrimitives.interpolateScrollY(20, 120, 1f));
        assertEquals(0xFF000000, HandheldMotion.blendArgb(0xFF000000, 0xFFFFFFFF, 0f));
        assertEquals(0xFFFFFFFF, HandheldMotion.blendArgb(0xFF000000, 0xFFFFFFFF, 1f));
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
    public void twoTabSwipeDeckAndLiquidGlassBottomNavBarPhysicsMatchHyperOsRules() {
        // 1. 2-tab swipe deck clamping & fling/displacement settle rules
        assertEquals(0, InstallerTwoTabDeck.tabIndex(InstallerActivity.WorkspaceTab.PHONE));
        assertEquals(1, InstallerTwoTabDeck.tabIndex(InstallerActivity.WorkspaceTab.WEARABLE));
        assertEquals(InstallerActivity.WorkspaceTab.PHONE, InstallerTwoTabDeck.tabAt(0));
        assertEquals(InstallerActivity.WorkspaceTab.WEARABLE, InstallerTwoTabDeck.tabAt(1));
        assertEquals(0f, InstallerTwoTabDeck.clampDeckPosition(-0.4f), 0.001f);
        assertEquals(1f, InstallerTwoTabDeck.clampDeckPosition(1.5f), 0.001f);

        // Quick leftward fling (negative vx) switches from PHONE (0) to WEARABLE (1)
        assertEquals(1, InstallerTwoTabDeck.resolveSettleTabIndex(0, 0.12f, -680f, 300f));
        // Quick rightward fling (positive vx) switches from WEARABLE (1) back to PHONE (0)
        assertEquals(0, InstallerTwoTabDeck.resolveSettleTabIndex(1, 0.88f, 680f, 300f));
        // Displacement threshold (>= 0.36) switches without fling; short drag snaps back
        assertEquals(1, InstallerTwoTabDeck.resolveSettleTabIndex(0, 0.42f, 0f, 300f));
        assertEquals(0, InstallerTwoTabDeck.resolveSettleTabIndex(0, 0.20f, 0f, 300f));

        // 2. Bottom frosted-glass navigation bar geometry & PR #438 decoupled resting pill physics
        float cellW = InstallerBottomNavBar.MOTION.computeCellWidthPx(320, 10, 8);
        assertEquals(146f, cellW, 0.001f);
        assertEquals(InstallerActivity.WorkspaceTab.PHONE.ordinal(),
                InstallerBottomNavBar.MOTION.resolveTappedIndex(60f, 320, 10, 8, false));
        assertEquals(InstallerActivity.WorkspaceTab.WEARABLE.ordinal(),
                InstallerBottomNavBar.MOTION.resolveTappedIndex(260f, 320, 10, 8, false));
        assertEquals(1, InstallerBottomNavBar.MOTION.resolveTappedIndex(-1f, 320, 10, 8, true));
        assertEquals(0, InstallerBottomNavBar.MOTION.resolveTappedIndex(321f, 320, 10, 8, true));

        assertTrue(InstallerBottomNavBar.PRESS_HOLD_SCRUB_DELAY_MS >= 180L);
        assertFalse(BottomNavMotion.shouldEnterBarScrub(16f, 6f, 24));
        assertTrue(BottomNavMotion.shouldEnterBarScrub(26f, 6f, 24));
        assertEquals(1, InstallerBottomNavBar.MOTION.resolveReleaseSettleTabIndex(
                0, 1, 1, 0.22f, false, true, 2f, 146f, 0f));
        assertEquals(1, InstallerBottomNavBar.MOTION.resolveReleaseSettleTabIndex(
                0, 1, 1, 0.66f, true, false, 28f, 146f, -3.0f));
        assertEquals(1, InstallerBottomNavBar.MOTION.resolveReleaseSettleTabIndex(
                0, 0, 0, 0.30f, true, false, 48f, 146f, 3.2f));

        float[] swipe = new float[5];
        InstallerBottomNavBar.MOTION.computeLensBounds(swipe, 320, 116, 10, 8, 96, 0.5f, 0f,
                BottomNavMotion.computeDeckMotionStretch(0.5f), false);
        assertTrue(swipe[1] >= 10f && swipe[3] <= 106f);
        assertTrue(BottomNavMotion.computeDeckMotionStretch(0.5f) > 0.05f);
        assertEquals(0f, BottomNavMotion.computeDeckMotionStretch(0f), 0.0001f);
        assertTrue(BottomNavMotion.computeTapGlideStretch(0.5f, 1f) > 0.05f);

        // Hermite smoothstep cross-fade on press-hold/scrub droplet lens
        assertEquals(0f, BottomNavMotion.computeLensOverlayAlpha(0f), 0.0001f);
        assertEquals(0.5f, BottomNavMotion.computeLensOverlayAlpha(0.15f), 0.01f);
        assertEquals(1f, BottomNavMotion.computeLensOverlayAlpha(0.35f), 0.0001f);
        assertTrue(BottomNavMotion.shouldDrawRestingUnderlay(0.15f));
        assertFalse(BottomNavMotion.shouldDrawRestingUnderlay(0.5f));

        // Concentric full-stadium corner radius (radius == min(w, h) * 0.5f)
        float[] bounds = new float[5];
        InstallerBottomNavBar.MOTION.computeLensBounds(bounds, 320, 116, 10, 8, 96, 0f, 0f, 0f, false);
        assertEquals(48f, bounds[4], 0.01f);

        // 3-tier render fallback
        assertEquals(BottomNavMotion.TIER_AGSL_REFRACTION,
                BottomNavMotion.resolveLensRenderTier(34, true, true, true));
        assertEquals(BottomNavMotion.TIER_CLEAR_MAGNIFIED_DROPLET,
                BottomNavMotion.resolveLensRenderTier(31, true, true, false));
        assertEquals(BottomNavMotion.TIER_DUAL_CLIP_CAPSULE,
                BottomNavMotion.resolveLensRenderTier(29, true, true, false));
        assertEquals(BottomNavMotion.TIER_DUAL_CLIP_CAPSULE,
                BottomNavMotion.resolveLensRenderTier(34, false, true, true));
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

    @Test
    public void startupNeverTouchesSystemBarsBeforeSetContentViewAndWiresBottomGlassNav() throws IOException {
        assertFalse(InstallerMiuixPrimitives.canApplyWindowBarAppearance(false, true));
        assertFalse(InstallerMiuixPrimitives.canApplyWindowBarAppearance(true, false));
        assertTrue(InstallerMiuixPrimitives.canApplyWindowBarAppearance(true, true));

        Path primitivesPath = resolveInstallerFile(
                "src/main/java/com/otrong/carcontrol/installer/InstallerMiuixPrimitives.java");
        String primitivesSrc = readUtf8(primitivesPath);
        int applyMethodStart = primitivesSrc.indexOf("static void applySystemBarAppearance(");
        assertTrue("applySystemBarAppearance must exist", applyMethodStart >= 0);
        int peekDecorIdx = primitivesSrc.indexOf("window.peekDecorView() == null", applyMethodStart);
        int insetsControllerIdx = primitivesSrc.indexOf("window.getInsetsController()", applyMethodStart);
        assertTrue("applySystemBarAppearance must guard window.peekDecorView() == null before getInsetsController()",
                peekDecorIdx > applyMethodStart && insetsControllerIdx > peekDecorIdx);

        Path activityPath = resolveInstallerFile(
                "src/main/java/com/otrong/carcontrol/installer/InstallerActivity.java");
        String activitySrc = readUtf8(activityPath);

        int onCreateStart = activitySrc.indexOf("public void onCreate(Bundle savedState)");
        int onCreateEnd = activitySrc.indexOf("public void onConfigurationChanged(", onCreateStart);
        assertTrue("InstallerActivity.onCreate boundaries must exist", onCreateStart >= 0 && onCreateEnd > onCreateStart);
        String onCreateBody = activitySrc.substring(onCreateStart, onCreateEnd);
        assertFalse("onCreate must NOT call applySystemBarAppearance directly before createScreen()/setContentView",
                onCreateBody.contains("applySystemBarAppearance("));

        int createScreenStart = activitySrc.indexOf("private void createScreen()");
        int createScreenEnd = activitySrc.indexOf("private TextView createPinnedTopGlassBar(", createScreenStart);
        assertTrue("createScreen boundaries must exist", createScreenStart >= 0 && createScreenEnd > createScreenStart);
        String createScreenBody = activitySrc.substring(createScreenStart, createScreenEnd);
        int setContentIdx = createScreenBody.indexOf("setContentView(rootFrame);");
        int applyBarIdx = createScreenBody.indexOf("InstallerMiuixPrimitives.applySystemBarAppearance(");
        assertTrue("setContentView(rootFrame) must precede applySystemBarAppearance inside createScreen()",
                setContentIdx >= 0 && applyBarIdx > setContentIdx);

        assertTrue("topBlurView must sample dedicated sceneLayer",
                activitySrc.contains("topBlurView.setSourceView(sceneLayer);"));
        assertTrue("bottomBlurView must sample dedicated sceneLayer",
                activitySrc.contains("bottomBlurView.setSourceView(sceneLayer);"));
        assertTrue("bottomNavBar must sample dedicated sceneLayer for live frosted glass",
                activitySrc.contains("bottomNavBar.setBackdropBlurSource(sceneLayer);"));
        assertTrue("tabDeck must host 1:1 horizontal swipe pages inside sceneLayer",
                activitySrc.contains("sceneLayer.addView(tabDeck"));
        assertFalse("BackdropBlurView must never sample ScrollView directly",
                activitySrc.contains(".setSourceView(scroll)")
                        || activitySrc.contains(".setSourceView(phoneScroll)")
                        || activitySrc.contains(".setSourceView(wearScroll)"));
    }

    @Test
    public void originalPurpleAdaptiveLauncherIconIsPreservedUnmodified() throws IOException {
        Path adaptiveXmlPath = resolveInstallerFile("src/main/res/mipmap-anydpi-v26/ic_installer.xml");
        String adaptiveXml = readUtf8(adaptiveXmlPath);
        assertTrue("ic_installer.xml must use original installer_icon_violet_background",
                adaptiveXml.contains("@drawable/installer_icon_violet_background"));
        assertTrue("ic_installer.xml must use original installer_icon_violet_foreground",
                adaptiveXml.contains("@drawable/installer_icon_violet_foreground"));

        Path violetBg = resolveInstallerFile("src/main/res/drawable-nodpi/installer_icon_violet_background.png");
        Path violetFg = resolveInstallerFile("src/main/res/drawable-nodpi/installer_icon_violet_foreground.png");
        assertPngHeaderAndSize(violetBg, 12371);
        assertPngHeaderAndSize(violetFg, 4599);

        Path installerDir = resolveInstallerDir();
        assertFalse("Custom vector ic_installer_bg.xml must not override original icon",
                Files.exists(installerDir.resolve("src/main/res/drawable/ic_installer_bg.xml")));
        assertFalse("Custom vector ic_installer_fg.xml must not override original icon",
                Files.exists(installerDir.resolve("src/main/res/drawable/ic_installer_fg.xml")));
    }

    @Test
    public void silentStartupLogScanNeverLeavesStuckDockBannerAndInteractiveImportUpdatesCleanly() throws IOException {
        assertEquals("", DiagnosticsExportController.resolvePostImportDockStatus(true, "已匹配 AuthKey · 连接后可安装"));
        assertEquals("", DiagnosticsExportController.resolvePostImportDockStatus(false, null));
        assertEquals("已匹配 AuthKey · 连接后可安装",
                DiagnosticsExportController.resolvePostImportDockStatus(false, " 已匹配 AuthKey · 连接后可安装 "));

        Path diagPath = resolveInstallerFile(
                "src/main/java/com/otrong/carcontrol/installer/DiagnosticsExportController.java");
        String diagSrc = readUtf8(diagPath);
        int methodStart = diagSrc.indexOf("private void readResolvedFolderZip(");
        int methodEnd = diagSrc.indexOf("private void readLog(", methodStart);
        assertTrue("readResolvedFolderZip must exist", methodStart >= 0 && methodEnd > methodStart);
        String body = diagSrc.substring(methodStart, methodEnd);
        int silentBranchIdx = body.indexOf("if (initialSessionScan)");
        int runOpIdx = body.indexOf("runner.runOperation(\"正在读取最新运动健康日志\"");
        assertTrue("initialSessionScan must short-circuit into silent background pre-warm before runner.runOperation",
                silentBranchIdx >= 0 && runOpIdx > silentBranchIdx);
    }

    @Test
    public void bottomNavScrollHideTrackerAndDockCoordinatedDropFollowHyperOsRules() throws IOException {
        BottomNavScrollHideTracker tracker = BottomNavScrollHideTracker.forDensity(3.0f);
        int maxRange = 1100;

        // Top 24dp pin zone keeps bar visible; downward browse >= 28dp hides; upward scroll >= 16dp restores
        assertFalse(tracker.onScroll(60, maxRange, false));
        assertFalse(tracker.onScroll(140, maxRange, false));
        assertTrue(tracker.onScroll(162, maxRange, false));
        assertTrue("Bottom overscroll rebound must clamp cleanly without false reveal",
                tracker.onScroll(1180, maxRange, false));
        assertTrue(tracker.onScroll(1100, maxRange, false));
        assertFalse(tracker.onScroll(1045, maxRange, false));

        // Short unscrollable page (< 56dp) never deadlocks in hidden state
        assertFalse(tracker.onScroll(0, maxRange, false));
        assertTrue(tracker.onScroll(320, maxRange, false));
        assertFalse(tracker.onScroll(60, 100, false));

        // Cross-tab reveal + reanchor isolates scroll offsets
        assertTrue(tracker.onScroll(340, maxRange, false));
        assertTrue(tracker.reveal());
        tracker.reanchor(460, maxRange);
        assertFalse(tracker.onScroll(475, maxRange, false));
        assertTrue(tracker.onScroll(550, maxRange, false));
        assertFalse(tracker.onScroll(600, maxRange, true));

        assertEquals(174 + 72 + 48,
                BottomNavScrollHideTracker.computeFullHideTranslationPx(174, 174, 72, 48));

        String activitySrc = readUtf8(resolveInstallerFile(
                "src/main/java/com/otrong/carcontrol/installer/InstallerActivity.java"));
        String navSrc = readUtf8(resolveInstallerFile(
                "src/main/java/com/otrong/carcontrol/installer/InstallerBottomNavBar.java"))
                + readUtf8(resolveInstallerFile("../shared/src/handheld/java/com/otrong/carcontrol/handheld/SlidingTabBar.java"));
        assertTrue("SlidingTabBar must abort active touch interaction when disabled mid-gesture",
                navSrc.contains("public void setEnabled(boolean enabled)") && navSrc.contains("abortActiveTouchInteraction();"));
        assertTrue("InstallerActivity must isolate scroll hide tracking to activeTab",
                activitySrc.contains("if (sourceTab != activeTab) return;"));
        assertTrue("InstallerActivity must coordinate fixed bottom status dock drop with bottomNavBar hideFraction",
                activitySrc.contains("bottomDockHost.setTranslationY(hideFraction * dp(66));"));
        assertTrue("InstallerBottomNavBar must pass touches through when scroll-hidden",
                navSrc.contains("if (scrollHidden && hideFraction > 0.35f)"));
        assertTrue("InstallerBottomNavBar must skip backdrop blur invalidation when fully hidden off-screen",
                navSrc.contains("if (getVisibility() != View.VISIBLE || isFullyScrollHidden()) return;"));
    }

    @Test
    public void uiKitDeduplicatesPerViewBindingsInPlace() {
        Map<Object, String> store = new HashMap<Object, String>();
        Object pillKey = new Object();
        InstallerUiKit.putDeduplicatedBinding(store, pillKey, "WARNING");
        InstallerUiKit.putDeduplicatedBinding(store, pillKey, "ACCENT");
        InstallerUiKit.putDeduplicatedBinding(store, pillKey, "SUCCESS");
        assertEquals(1, store.size());
        assertEquals("SUCCESS", store.get(pillKey));
    }

    private static void assertPngHeaderAndSize(Path pngPath, int expectedSizeBytes) throws IOException {
        byte[] bytes = Files.readAllBytes(pngPath);
        assertEquals("Original icon PNG byte length must remain unmodified: " + pngPath,
                expectedSizeBytes, bytes.length);
        assertEquals((byte) 0x89, bytes[0]);
        assertEquals((byte) 'P', bytes[1]);
        assertEquals((byte) 'N', bytes[2]);
        assertEquals((byte) 'G', bytes[3]);
    }

    private static Path resolveInstallerDir() {
        String[] candidates = new String[]{
                ".",
                "installer",
                "android/installer",
                "../installer"
        };
        for (int i = 0; i < candidates.length; i++) {
            Path dir = Paths.get(candidates[i]);
            if (Files.exists(dir.resolve("src/main/AndroidManifest.xml"))
                    && Files.exists(dir.resolve("src/main/java/com/otrong/carcontrol/installer/InstallerActivity.java"))) {
                return dir;
            }
        }
        throw new AssertionError("Unable to locate android/installer module root from cwd="
                + Paths.get(".").toAbsolutePath());
    }

    private static Path resolveInstallerFile(String relativePath) {
        Path file = resolveInstallerDir().resolve(relativePath);
        assertTrue("Expected file to exist: " + file.toAbsolutePath(), Files.exists(file));
        return file;
    }

    private static String readUtf8(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }
}
