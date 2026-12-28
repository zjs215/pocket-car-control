package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public final class SplitNfcAndOfficialTileIconsTest {

    @Test
    public void seamlessSplitsNfcAndQuickTilesAndPreservesNfcOnReadOnlyBrands() {
        assertEquals(Arrays.asList(
                        HomeFeature.BLUETOOTH_KEY,
                        HomeFeature.VOICE,
                        HomeFeature.NFC_AUTOMATION,
                        HomeFeature.QUICK_TILES),
                HomeLayoutMode.orderedFeaturesFor(
                        HomeLayoutMode.Mode.THREE_TAB,
                        HomeLayoutMode.Tab.SEAMLESS,
                        Collections.<HomeFeature>emptyList()));

        assertEquals(Arrays.asList(
                        HomeFeature.BLUETOOTH_KEY,
                        HomeFeature.VOICE,
                        HomeFeature.NFC_AUTOMATION,
                        HomeFeature.QUICK_TILES,
                        HomeFeature.WEARABLE,
                        HomeFeature.LOGS),
                HomeLayoutMode.threeTabContainerOrder());

        // Controllable brand: all 4 Seamless cards visible
        assertTrue(HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                HomeLayoutMode.Tab.SEAMLESS, HomeFeature.NFC_AUTOMATION, false));
        assertTrue(HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                HomeLayoutMode.Tab.SEAMLESS, HomeFeature.QUICK_TILES, false));

        // Read-only brand: Quick Tiles & Voice hide, while NFC card stays visible for refresh tags
        assertFalse(HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                HomeLayoutMode.Tab.SEAMLESS, HomeFeature.QUICK_TILES, true));
        assertFalse(HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                HomeLayoutMode.Tab.SEAMLESS, HomeFeature.VOICE, true));
        assertTrue(HomeLayoutMode.showsFeaturePanelInDedicatedTab(
                HomeLayoutMode.Tab.SEAMLESS, HomeFeature.NFC_AUTOMATION, true));

        // Migrating v1.1.0 5-feature saved order inserts NFC_AUTOMATION directly before QUICK_TILES
        List<HomeFeature> migrated = HomeFeature.parseOrder(
                "bluetooth_key,voice,quick_tiles,wearable,logs");
        assertEquals(Arrays.asList(
                HomeFeature.BLUETOOTH_KEY,
                HomeFeature.VOICE,
                HomeFeature.NFC_AUTOMATION,
                HomeFeature.QUICK_TILES,
                HomeFeature.WEARABLE,
                HomeFeature.LOGS), migrated);
    }

    @Test
    public void nfcAndQuickTilesCardsFormatConciseStatusAndSubtitles() {
        assertTrue(NfcSectionController.cardStatusSummary(false, false, false).contains("默认关闭"));
        assertTrue(NfcSectionController.cardStatusSummary(false, false, true).contains("刷新车况"));
        assertTrue(NfcSectionController.cardStatusSummary(true, false, false).contains("碰一碰直发"));
        assertTrue(NfcSectionController.cardStatusSummary(true, true, false).contains("每次触发均需弹窗"));
        assertTrue(NfcSectionController.cardStatusSummary(true, false, true).contains("刷新车况"));

        assertEquals("下拉系统控制中心点按控车",
                QuickTilesSectionController.cardSubtitle(false, 0));
        assertEquals("请先在座舱绑定并刷新支持的官方小组件",
                QuickTilesSectionController.cardSubtitle(true, 0));
        assertEquals("点按功能直接添加到系统控制中心",
                QuickTilesSectionController.cardSubtitle(true, 4));
    }

    @Test
    public void transparentOfficialIconPreservesAlphaAndWhitensForeground() {
        int w = 24;
        int h = 24;
        int[] src = new int[w * h];
        // Draw a dark-blue official lock ring & body on transparent background
        for (int y = 6; y <= 18; y++) {
            for (int x = 6; x <= 17; x++) {
                boolean border = (y == 6 || y == 18 || x == 6 || x == 17);
                boolean keyhole = (x == 11 || x == 12) && (y >= 11 && y <= 14);
                if (border || keyhole) {
                    src[y * w + x] = 0xE01A3B6E;
                }
            }
        }
        // Soft anti-aliased edge pixel
        src[5 * w + 10] = 0x661A3B6E;

        int[] silhouette = QuickTileIcons.extractMonochromeSilhouettePixels(src, w, h);
        assertNotNull(silhouette);
        // Transparent exterior remains 0
        assertEquals(0, silhouette[0]);
        assertEquals(0, silhouette[12 * w + 9]);
        // Foreground stroke turns pure white while preserving alpha
        assertEquals(0xE0FFFFFF, silhouette[6 * w + 6]);
        assertEquals(0x66FFFFFF, silhouette[5 * w + 10]);

        int[] framed = QuickTileIcons.frameSilhouettePixels(
                silhouette, w, h, QuickTileIcons.TILE_CANVAS_SIDE_PX, QuickTileIcons.TILE_GLYPH_MAX_SPAN_PX);
        assertNotNull(framed);
        assertEquals(72 * 72, framed.length);
        // Outer 8px border around the 54x54 live area must remain completely transparent
        for (int x = 0; x < 72; x++) {
            assertEquals(0, framed[2 * 72 + x]);
            assertEquals(0, framed[69 * 72 + x]);
        }
    }

    @Test
    public void filledCircularBadgeKnocksOutSolidBackgroundAndExtractsInnerMotif() {
        int w = 40;
        int h = 40;
        int[] src = new int[w * h];
        double cx = 19.5;
        double cy = 19.5;
        // Solid blue circular button badge (radius 17) with white inner cross/snowflake glyph
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double dist = Math.hypot(x - cx, y - cy);
                if (dist <= 17.0) {
                    boolean innerGlyph = (Math.abs(x - 20) <= 1 && y >= 10 && y <= 29)
                            || (Math.abs(y - 20) <= 1 && x >= 10 && x <= 29);
                    src[y * w + x] = innerGlyph ? 0xFFFFFFFF : 0xFF256FF0;
                }
            }
        }

        int[] silhouette = QuickTileIcons.extractMonochromeSilhouettePixels(src, w, h);
        assertNotNull("Filled badge with contrasting glyph should extract clean silhouette", silhouette);
        // Badge background pixel inside the disk (e.g. (8, 20)) must be knocked out to transparent!
        assertEquals(0, silhouette[20 * w + 8]);
        assertEquals(0, silhouette[8 * w + 20]);
        // Inner white glyph pixel at center (20, 20) must survive as opaque white!
        int centerPx = silhouette[20 * w + 20];
        assertTrue(((centerPx >>> 24) & 0xFF) >= 220);
        assertEquals(0x00FFFFFF, centerPx & 0x00FFFFFF);
    }

    @Test
    public void featurelessSolidBlockFallsBackCleanlyToNull() {
        int w = 24;
        int h = 24;
        int[] solid = new int[w * h];
        Arrays.fill(solid, 0xFF334455);
        assertNull("Featureless solid block must return null so vector fallback is used",
                QuickTileIcons.extractMonochromeSilhouettePixels(solid, w, h));
    }

    @Test
    public void selectPackagedForTileResolvesDispatchAliasesAndBlocksUnverifiedLynkSlot() {
        CarImage.Packaged climatePkg = new CarImage.Packaged("hash_clim", Collections.singletonList("AAAA"));
        CarImage.Packaged lynkPkg = new CarImage.Packaged("hash_lynk", Collections.singletonList("BBBB"));
        Map<String, CarImage.Packaged> icons = new LinkedHashMap<String, CarImage.Packaged>();
        icons.put(CarAction.CLIMATE_TOGGLE.id, climatePkg);
        icons.put(CarAction.LYNK_KJCK.id, lynkPkg);

        BrandAdapter.Target dummyTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 1, 0L, "btn", "fp", "空调", "", null, null, 0L);
        BrandAdapter.Control readyCtrl = new BrandAdapter.Control(dummyTarget, "");
        QuickTiles.ResolvedTile climateResolved =
                new QuickTiles.ResolvedTile(CarAction.CLIMATE_TOGGLE, readyCtrl);
        assertSame(climatePkg,
                QuickTileIcons.selectPackagedForTile(CarAction.CLIMATE, climateResolved, icons));

        // Unverified Lynk slot ("待验证") must not expose raw unverified icon
        BrandAdapter.Control unverifiedLynk = new BrandAdapter.Control(
                dummyTarget, "", "", "待验证", null, false);
        QuickTiles.ResolvedTile lynkUnverifiedTile =
                new QuickTiles.ResolvedTile(CarAction.LYNK_KJCK, unverifiedLynk);
        assertNull(QuickTileIcons.selectPackagedForTile(CarAction.TRUNK, lynkUnverifiedTile, icons));

        // Verified Lynk slot exposes official icon
        BrandAdapter.Control verifiedLynk = new BrandAdapter.Control(
                dummyTarget, "", "", "后备箱", null, false);
        QuickTiles.ResolvedTile lynkVerifiedTile =
                new QuickTiles.ResolvedTile(CarAction.LYNK_KJCK, verifiedLynk);
        assertSame(lynkPkg,
                QuickTileIcons.selectPackagedForTile(CarAction.TRUNK, lynkVerifiedTile, icons));

        // Cache key separates locked vs unlocked presentation on CarAction.LOCK per vehicle
        assertEquals("veh_01_galaxy_lock_locked",
                QuickTileIcons.buildSlotCacheKey("veh_01", "GALAXY", CarAction.LOCK, false));
        assertEquals("veh_01_galaxy_lock_unlocked",
                QuickTileIcons.buildSlotCacheKey("veh_01", "GALAXY", CarAction.LOCK, true));
        assertEquals("veh_01_galaxy_climate",
                QuickTileIcons.buildSlotCacheKey("veh_01", "GALAXY", CarAction.CLIMATE, true));
    }

    @Test
    public void sourceGuardsPreserveOneTapQuickTileChipsAndSmokeAccessibilitySwitch() throws Exception {
        Path qtPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/QuickTilesSectionController.java",
                "src/main/java/com/otrong/carcontrol/phone/QuickTilesSectionController.java");
        String qtSrc = new String(Files.readAllBytes(qtPath), StandardCharsets.UTF_8);
        assertTrue(qtSrc.contains("styledSwitch(\"启用控制中心快捷开关\")"));
        assertTrue(qtSrc.contains("chip.setOnClickListener(v -> requestAddQuickTile(action))"));
        assertFalse(qtSrc.contains("NFC 碰一碰与外部自动化"));

        Path nfcPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/NfcSectionController.java",
                "src/main/java/com/otrong/carcontrol/phone/NfcSectionController.java");
        String nfcSrc = new String(Files.readAllBytes(nfcPath), StandardCharsets.UTF_8);
        assertTrue(nfcSrc.contains("写入 NFC 标签"));
        assertTrue(nfcSrc.contains("自动化与安全"));
    }

    private static Path resolveProjectFile(String fromRepoRoot, String fromModuleDir) {
        Path p1 = Paths.get(fromModuleDir);
        if (Files.isRegularFile(p1)) return p1;
        Path p2 = Paths.get("app", fromModuleDir);
        if (Files.isRegularFile(p2)) return p2;
        return Paths.get("..", fromRepoRoot);
    }
}
