package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class BrandDirectoryTest {
    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of)
                .filter(Files::isDirectory)
                .findFirst()
                .orElseThrow();
    }

    private static List<BrandCatalog.Entry> loadAllRepoCatalogEntries() throws Exception {
        Path dir = brandPacksDir();
        JSONObject active = new JSONObject(new String(
                Files.readAllBytes(dir.resolve("active-brands.json")), StandardCharsets.UTF_8));
        List<Path> ruleFiles = new ArrayList<>();
        JSONArray brands = active.getJSONArray("brands");
        for (int i = 0; i < brands.length(); i++) {
            Object item = brands.get(i);
            String id = item instanceof JSONObject obj ? obj.getString("id") : item.toString();
            ruleFiles.add(dir.resolve(id + ".json"));
        }
        JSONArray optional = active.optJSONArray("optionalBrands");
        if (optional != null) {
            for (int i = 0; i < optional.length(); i++) {
                ruleFiles.add(dir.resolve(optional.getString(i) + ".json"));
            }
        }

        List<BrandCatalog.Entry> entries = new ArrayList<>();
        for (Path ruleFile : ruleFiles) {
            JSONObject rules = new JSONObject(new String(Files.readAllBytes(ruleFile), StandardCharsets.UTF_8));
            BrandPack pack = BrandPack.parse(rules);
            String slug = pack.id().toLowerCase();
            int version = pack.version();
            entries.add(new BrandCatalog.Entry(
                    slug,
                    pack.name(),
                    version,
                    pack.minPhoneVersionCode(),
                    pack.officialVersionName(),
                    pack.officialVersion(),
                    slug + "/v" + version + "/" + slug + ".brandpack",
                    slug + "/v" + version + "/icon.webp",
                    BrandResourceCenter.deriveFeatures(pack),
                    "试用",
                    pack.packageName(),
                    pack.vehicleType(),
                    true,
                    pack.controls() != null && pack.controls().foregroundLaunch()));
        }
        return entries;
    }

    @Test
    public void allBuiltInAndRepoBrandPacksMapToConcreteAutomakerGroups() throws Exception {
        List<BrandConfig> builtIns = BrandConfig.options();
        List<BrandCatalog.Entry> catalog = loadAllRepoCatalogEntries();
        assertEquals(4, builtIns.size());
        assertTrue("Expected at least 41 brand packs in repo", catalog.size() >= 41);

        BrandDirectory.DirectoryView view = BrandDirectory.organize(
                builtIns,
                catalog,
                List.of(),
                BrandDirectory.SourceFilter.ALL,
                BrandDirectory.ALL_GROUPS,
                "");

        assertEquals(builtIns.size() + catalog.size(), view.matchedCount());
        assertEquals(builtIns.size() + catalog.size(), view.sourceTotalCount());
        assertEquals(BrandDirectory.ALL_GROUPS, view.effectiveGroupId());
        assertFalse(view.hasSearchQuery());

        Map<String, BrandDirectory.GroupedSection> sectionById = new LinkedHashMap<>();
        for (BrandDirectory.GroupedSection section : view.sections()) {
            assertNotEquals(
                    "Live brand unexpectedly fell into GROUP_OTHER: " + section,
                    BrandDirectory.GROUP_OTHER.id(),
                    section.group().id());
            sectionById.put(section.group().id(), section);
        }

        // Geely merges 4 built-in brands + online Volvo & Jiyue in deterministic order.
        BrandDirectory.GroupedSection geely = sectionById.get("geely");
        assertEquals(4, geely.builtInItems().size());
        assertEquals(
                List.of("galaxy", "lynkco", "geely", "zeekr"),
                geely.builtInItems().stream().map(BrandDirectory.Item::slug).toList());
        assertTrue(geely.externalItems().stream().map(BrandDirectory.Item::slug).collect(Collectors.toSet())
                .containsAll(Set.of("volvo", "jiyue")));

        assertTrue(sectionById.get("saic").totalCount() >= 7);
        assertEquals(6, sectionById.get("chery").totalCount());
        assertEquals(4, sectionById.get("changan").totalCount());
        assertEquals(6, sectionById.get("dongfeng").totalCount());
        assertEquals(3, sectionById.get("faw").totalCount());
        assertEquals(4, sectionById.get("gac").totalCount());
        assertEquals(2, sectionById.get("seres").totalCount());
        assertEquals(3, sectionById.get("nio").totalCount());
        assertEquals(2, sectionById.get("baic").totalCount());
        assertEquals(1, sectionById.get("gwm").totalCount());
        assertEquals(1, sectionById.get("byd").totalCount());
        assertTrue(sectionById.get("harmony").totalCount() >= 1);
        assertTrue(sectionById.get("two-wheel").totalCount() >= 1);

        // Two-wheel category tab filtering strictly isolates two-wheel items into GROUP_TWO_WHEEL
        List<BrandConfig> twoWheelBuiltIns = builtIns.stream()
                .filter(b -> BrandCenterUi.CategoryTab.TWO_WHEEL.matches(b.vehicleType()))
                .toList();
        List<BrandCatalog.Entry> twoWheelCatalog = catalog.stream()
                .filter(e -> BrandCenterUi.CategoryTab.TWO_WHEEL.matches(e.vehicleType()))
                .toList();
        BrandDirectory.DirectoryView twoWheelOnly = BrandDirectory.organize(
                twoWheelBuiltIns, twoWheelCatalog, List.of(),
                BrandDirectory.SourceFilter.ALL, BrandDirectory.ALL_GROUPS, "");
        assertEquals(1, twoWheelOnly.sections().size());
        assertEquals("two-wheel", twoWheelOnly.sections().get(0).group().id());
        assertTrue(twoWheelOnly.matchedCount() >= 1);
    }

    @Test
    public void searchSupportsSubBrandsJointVenturesPinyinPackagesAndMultiTokens() throws Exception {
        List<BrandConfig> builtIns = BrandConfig.options();
        List<BrandCatalog.Entry> catalog = loadAllRepoCatalogEntries();

        assertEquals(
                Set.of("fengyunxing"),
                searchSlugs(builtIns, catalog, "丰田"));
        assertEquals(
                Set.of("fengyunxing"),
                searchSlugs(builtIns, catalog, "com.yongyou"));
        assertEquals(Set.of("venucia"), searchSlugs(builtIns, catalog, "启辰"));
        assertEquals(Set.of("venucia"), searchSlugs(builtIns, catalog, "com.szlanyou.iov"));
        assertEquals(Set.of("venucia"), searchSlugs(builtIns, catalog, "VX6"));
        assertEquals(Set.of("nissan"), searchSlugs(builtIns, catalog, "东风日产"));
        assertEquals(
                Set.of("gwm"),
                searchSlugs(builtIns, catalog, "哈弗"));
        assertEquals(
                Set.of("gwm"),
                searchSlugs(builtIns, catalog, "坦克 300"));
        assertEquals(
                Set.of("baojun"),
                searchSlugs(builtIns, catalog, "宝骏"));
        assertEquals(
                Set.of("wuling", "baojun"),
                searchSlugs(builtIns, catalog, "上汽通用五菱"));
        assertEquals(
                Set.of("mg"),
                searchSlugs(builtIns, catalog, "名爵"));
        assertEquals(
                new java.util.HashSet<String>(java.util.Arrays.asList("aion", "hyptec")),
                searchSlugs(builtIns, catalog, "昊铂"));
        assertEquals(
                new java.util.HashSet<String>(java.util.Collections.singletonList("hyptec")),
                searchSlugs(builtIns, catalog, "com.aion.hyperapp"));
        assertEquals(
                new java.util.HashSet<String>(java.util.Arrays.asList("aito", "qiankun")),
                searchSlugs(builtIns, catalog, "问界"));
        assertEquals(
                new java.util.HashSet<String>(java.util.Collections.singletonList("aito")),
                searchSlugs(builtIns, catalog, "app.huawei.auto"));
        assertEquals(
                new java.util.HashSet<String>(java.util.Collections.singletonList("cyclone")),
                searchSlugs(builtIns, catalog, "赛科龙"));
        assertEquals(
                Set.of("svw", "fawvw", "vwanhui"),
                searchSlugs(builtIns, catalog, "大众"));
        assertEquals(
                Set.of("fawvw"),
                searchSlugs(builtIns, catalog, "一汽 大众"));
        assertEquals(
                Set.of("fawvw"),
                searchSlugs(builtIns, catalog, "一汽-大众"));
        assertEquals(
                Set.of("byd"),
                searchSlugs(builtIns, catalog, "BYD"));
        assertEquals(
                Set.of("nio", "onvo", "firefly"),
                searchSlugs(builtIns, catalog, "蔚来集团"));
        assertEquals(
                Set.of("galaxy", "lynkco"),
                searchSlugs(builtIns, catalog, "吉利 蓝牙钥匙"));
        assertTrue(searchSlugs(builtIns, catalog, "九号").contains("ninebot"));
        assertTrue(searchSlugs(builtIns, catalog, "两轮").contains("ninebot"));
        assertEquals(Set.of("bluelink"), searchSlugs(builtIns, catalog, "北京现代"));
        assertEquals(Set.of("bluelink"), searchSlugs(builtIns, catalog, "伊兰特"));
        assertEquals(Set.of("kia"), searchSlugs(builtIns, catalog, "悦达起亚"));
        assertEquals(Set.of("kia"), searchSlugs(builtIns, catalog, "EV5"));
        assertEquals(Set.of("bluelink", "kia"), searchSlugs(builtIns, catalog, "现代起亚"));
        assertEquals(Set.of("mazda"), searchSlugs(builtIns, catalog, "悦马星空"));
        assertEquals(Set.of("mazda"), searchSlugs(builtIns, catalog, "EZ-6"));
        assertEquals(Set.of("vwanhui"), searchSlugs(builtIns, catalog, "大众安徽"));
        assertEquals(Set.of("vwanhui"), searchSlugs(builtIns, catalog, "与众"));
        assertEquals(Set.of("feifan"), searchSlugs(builtIns, catalog, "飞凡"));
        assertEquals(Set.of("feifan"), searchSlugs(builtIns, catalog, "com.saicmotor.r"));
        assertEquals(Set.of("feifan"), searchSlugs(builtIns, catalog, "F7"));
        assertEquals(Set.of("fengshen"), searchSlugs(builtIns, catalog, "东风风神"));
        assertEquals(Set.of("fengshen"), searchSlugs(builtIns, catalog, "com.dfcyc.app.dffs"));
        assertEquals(Set.of("fengshen"), searchSlugs(builtIns, catalog, "皓瀚"));
        assertEquals(Set.of("roewe"), searchSlugs(builtIns, catalog, "荣威"));
    }

    @Test
    public void sourceFiltersLocalPacksAndGroupSelectionFallbackBehaveCleanly() throws Exception {
        List<BrandConfig> builtIns = BrandConfig.options();
        List<BrandCatalog.Entry> catalog = loadAllRepoCatalogEntries();

        BrandPack lixiangPack = BrandPackStore.verified(
                Files.readAllBytes(brandPacksDir().resolve("lixiang-v3.brandpack")));
        BrandConfig installedLixiang = new BrandConfig(lixiangPack);

        JSONObject customLocalJson = new JSONObject(
                new String(Files.readAllBytes(brandPacksDir().resolve("nio.json")), StandardCharsets.UTF_8));
        customLocalJson.put("id", "DENZA");
        customLocalJson.put("version", 1);
        customLocalJson.put("name", "腾势汽车");
        customLocalJson.put("package", "com.byd.denza");
        customLocalJson.getJSONObject("icon").put("path", "denza/v1/icon.webp");
        BrandConfig localOnlyDenza = new BrandConfig(BrandPack.parse(customLocalJson, "a".repeat(64)));

        // INSTALLED filter returns catalog-matched installed pack + local-only pack without duplicating catalog entry.
        BrandDirectory.DirectoryView installedView = BrandDirectory.organize(
                builtIns,
                catalog,
                List.of(installedLixiang, localOnlyDenza),
                BrandDirectory.SourceFilter.INSTALLED,
                BrandDirectory.ALL_GROUPS,
                "");
        assertEquals(2, installedView.matchedCount());
        Set<String> installedSlugs = installedView.sections().stream()
                .flatMap(section -> section.externalItems().stream())
                .map(BrandDirectory.Item::slug)
                .collect(Collectors.toSet());
        assertEquals(Set.of("lixiang", "denza"), installedSlugs);

        // Selecting a group filters sections down to that group while keeping chip bar intact.
        BrandDirectory.DirectoryView saicOnly = BrandDirectory.organize(
                builtIns,
                catalog,
                List.of(),
                BrandDirectory.SourceFilter.ALL,
                "saic",
                "");
        assertEquals("saic", saicOnly.effectiveGroupId());
        assertEquals(1, saicOnly.sections().size());
        assertTrue(saicOnly.matchedCount() >= 7);
        assertTrue(saicOnly.groupChips().size() >= 18);

        // When search query yields zero matches in the previously selected group, effectiveGroupId auto-resets to ALL.
        BrandDirectory.DirectoryView autoReset = BrandDirectory.organize(
                builtIns,
                catalog,
                List.of(),
                BrandDirectory.SourceFilter.ALL,
                "saic",
                "小米 SU7");
        assertEquals(BrandDirectory.ALL_GROUPS, autoReset.effectiveGroupId());
        assertEquals(1, autoReset.matchedCount());
        assertEquals("xiaomi", autoReset.sections().get(0).externalItems().get(0).slug());
    }

    @Test
    public void futureAndUnlistedPacksInferAutomakerOrFallbackToOther() {
        assertEquals(
                BrandDirectory.GROUP_HARMONY,
                BrandDirectory.resolveMeta("qiankun", "华为乾崑", "com.yinwang.automotive").group());
        assertEquals(
                BrandDirectory.GROUP_HONDA,
                BrandDirectory.resolveMeta("hondaconnect", "Honda CONNECT", "com.honda.hondaconnect").group());
        assertEquals(
                BrandDirectory.GROUP_HYUNDAI_KIA,
                BrandDirectory.resolveMeta("genesis_cn", "捷尼赛思", "com.ubivelox.genesis_c").group());
        assertEquals(
                BrandDirectory.GROUP_MAZDA,
                BrandDirectory.resolveMeta("cma_mazda", "长安马自达", "com.cma.yuemaxk").group());
        assertEquals(
                BrandDirectory.GROUP_TWO_WHEEL,
                BrandDirectory.resolveMeta("ninebot", "九号出行", "cn.ninebot.ninebot").group());
        assertEquals(
                BrandDirectory.GROUP_TWO_WHEEL,
                BrandDirectory.resolveMeta("custom_scooter", "神秘电摩", "com.scooter.app", VehicleType.TWO_WHEEL).group());
        assertEquals(
                BrandDirectory.GROUP_GEELY,
                BrandDirectory.resolveMeta("custom_lynkx", "领克海外版", "com.lynkco.global").group());
        assertEquals(
                BrandDirectory.GROUP_OTHER,
                BrandDirectory.resolveMeta("unknownbrand", "神秘新势力", "com.mystery.ev").group());
    }

    private static Set<String> searchSlugs(
            List<BrandConfig> builtIns,
            List<BrandCatalog.Entry> catalog,
            String query) {
        BrandDirectory.DirectoryView view = BrandDirectory.organize(
                builtIns,
                catalog,
                List.of(),
                BrandDirectory.SourceFilter.ALL,
                BrandDirectory.ALL_GROUPS,
                query);
        return view.sections().stream()
                .flatMap(section -> {
                    List<BrandDirectory.Item> all = new ArrayList<>(section.builtInItems());
                    all.addAll(section.externalItems());
                    return all.stream();
                })
                .map(BrandDirectory.Item::slug)
                .collect(Collectors.toSet());
    }

    @Test
    public void existingBrandLookupCoversBuiltInsInstalledPacksCachedCatalogAndAllPublishedOnlinePacksOffline() throws Exception {
        List<BrandConfig> builtIns = BrandConfig.options();
        List<BrandCatalog.Entry> repoCatalog = loadAllRepoCatalogEntries();

        // 1. Built-in 4 brands always resolve as BUILT_IN (ready on device).
        for (BrandConfig builtIn : builtIns) {
            BrandDirectory.ExistingBrandMatch match = BrandDirectory.findExistingBrandByPackage(
                    builtIn.packageName, builtIns, List.of(), List.of());
            assertNotNull("Built-in package must match: " + builtIn.packageName, match);
            assertEquals(BrandDirectory.ExistingMatchSource.BUILT_IN, match.source());
            assertTrue(match.isReadyOnDevice());
            assertEquals(" [已内置]", match.pickerBadgeTag());
        }

        // 2. Installed .brandpack takes precedence over cached catalog and published registry.
        BrandPack changanPack = BrandPackStore.verified(
                Files.readAllBytes(brandPacksDir().resolve("changan-v4.brandpack")));
        BrandConfig installedChangan = new BrandConfig(changanPack);
        BrandDirectory.ExistingBrandMatch installedMatch = BrandDirectory.findExistingBrandByPackage(
                "  COM.CHANGAN.UNI  ", builtIns, List.of(installedChangan), repoCatalog);
        assertNotNull(installedMatch);
        assertEquals(BrandDirectory.ExistingMatchSource.INSTALLED_PACK, installedMatch.source());
        assertEquals("changan", installedMatch.slug());
        assertTrue(installedMatch.isReadyOnDevice());
        assertEquals(" [已安装适配包]", installedMatch.pickerBadgeTag());

        // 3. Cached catalog matches uninstalled brand (including dynamic new catalog entries not in static map).
        BrandCatalog.Entry futureEntry = new BrandCatalog.Entry(
                "futureev", "未来汽车", 1, 175, "1.0.0", 100L,
                "futureev/v1/futureev.brandpack", "futureev/v1/icon.webp",
                List.of("车况", "车锁"), "试用", "com.futureev.mobile");
        BrandDirectory.ExistingBrandMatch cachedMatch = BrandDirectory.findExistingBrandByPackage(
                "com.futureev.mobile", builtIns, List.of(), List.of(futureEntry));
        assertNotNull(cachedMatch);
        assertEquals(BrandDirectory.ExistingMatchSource.CACHED_CATALOG, cachedMatch.source());
        assertEquals("futureev", cachedMatch.slug());
        assertEquals("未来汽车", cachedMatch.displayName());
        assertFalse(cachedMatch.isReadyOnDevice());
        assertEquals(" [已有在线适配包]", cachedMatch.pickerBadgeTag());

        // 4. Cold-offline fallback (cachedCatalog is empty due to Cloudflare timeout):
        // Every active brand pack in brand-packs/active-brands.json MUST resolve via PUBLISHED_REGISTRY.
        for (BrandCatalog.Entry entry : repoCatalog) {
            BrandDirectory.ExistingBrandMatch offlineMatch = BrandDirectory.findExistingBrandByPackage(
                    entry.androidPackage(), builtIns, List.of(), List.of());
            assertNotNull(
                    "Active repo brand pack missing from BrandDirectory KNOWN_PUBLISHED_PACKAGES: "
                            + entry.id() + " (" + entry.androidPackage() + ")",
                    offlineMatch);
            assertEquals(BrandDirectory.ExistingMatchSource.PUBLISHED_REGISTRY, offlineMatch.source());
            assertEquals(entry.id(), offlineMatch.slug());
            assertFalse(offlineMatch.isReadyOnDevice());
            assertNotEquals(BrandDirectory.GROUP_OTHER.id(), offlineMatch.group().id());
        }

        // 5. Genuinely unlisted packages return null so real new-brand requests are not blocked.
        assertNull(BrandDirectory.findExistingBrandByPackage(
                "com.unlisted.brandcar", builtIns, List.of(installedChangan), repoCatalog));
        assertNull(BrandDirectory.findExistingBrandByPackage("", builtIns, List.of(), repoCatalog));
        assertNull(BrandDirectory.findExistingBrandByPackage(null, builtIns, List.of(), repoCatalog));
    }

    @Test
    public void existingBrandFreeTextDetectionAndGuidanceCopyHandleEdgeCasesCleanly() {
        List<BrandConfig> builtIns = BrandConfig.options();

        // Embedded 3-segment & 2-segment official packages in unlisted feedback summary text.
        BrandDirectory.ExistingBrandMatch changanInText = BrandDirectory.findExistingBrandInText(
                "求适配长安引力域小组件，包名 com.changan.uni 谢谢！", builtIns, List.of(), List.of());
        assertNotNull(changanInText);
        assertEquals("changan", changanInText.slug());

        BrandDirectory.ExistingBrandMatch buickInText = BrandDirectory.findExistingBrandInText(
                "别克 iBuick（com.buick）麻烦收录", builtIns, List.of(), List.of());
        assertNotNull(buickInText);
        assertEquals("buick", buickInText.slug());

        BrandDirectory.ExistingBrandMatch toyotaInText = BrandDirectory.findExistingBrandInText(
                "一汽丰田丰云行 com.yongyou 桌面组件", builtIns, List.of(), List.of());
        assertNotNull(toyotaInText);
        assertEquals("fengyunxing", toyotaInText.slug());

        // Must NOT false-match longer unknown package sharing a 2-segment prefix.
        assertNull(BrandDirectory.findExistingBrandInText(
                "未收录测试包 com.buick.experimental", builtIns, List.of(), List.of()));
        assertNull(BrandDirectory.findExistingBrandInText(
                "申请适配某款新概念车 com.conceptcar.official", builtIns, List.of(), List.of()));

        // Guidance message copy checks:
        BrandDirectory.ExistingBrandMatch builtInMatch = BrandDirectory.findExistingBrandByPackage(
                "com.lynkco.customer", builtIns, List.of(), List.of());
        String builtInCopy = BrandDirectory.buildExistingBrandGuidanceMessage(builtInMatch);
        assertTrue(builtInCopy.contains("已内置"));
        assertTrue(builtInCopy.contains("品牌资源中心"));

        String onlineCopy = BrandDirectory.buildExistingBrandGuidanceMessage(changanInText);
        assertTrue(onlineCopy.contains("长安引力域"));
        assertTrue(onlineCopy.contains(BrandCatalog.QUARK_BRAND_PACK_FOLDER));
        assertTrue(onlineCopy.contains("changan"));
        assertTrue(onlineCopy.contains("导入本地 .brandpack"));
    }
}
