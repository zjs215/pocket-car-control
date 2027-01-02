package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class BrandCenterTest {
    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static JSONObject rules(String slug) throws Exception {
        return new JSONObject(new String(Files.readAllBytes(brandPacks().resolve(slug + ".json")), StandardCharsets.UTF_8));
    }

    @Test public void schema2PacksExposeResourcesAndKeepLegacyPacksReadable() throws Exception {
        List<String> slugs = List.of("lixiang", "deepal", "changan", "gwm", "nio", "onvo", "leapmotor", "voyah", "byd",
                "chery", "avatr", "xpeng", "mg", "xiaomi", "qiyuan", "volvo", "roewe", "firefly", "zhiji", "hongqi",
                "icar", "yipai", "arcfox", "aion", "trumpchi", "svw", "jiyue", "wuling", "jetour",
                "mercedes", "buick", "exeed", "nissan", "neta", "cheryqq", "landian", "fengyunxing", "fawvw", "baic",
                "forthing", "bestune", "qiankun", "ninebot", "yadea", "baojun", "hondaconnect", "tailg", "niu",
                "bluelink", "kia", "mazda", "jinjian", "onstar", "vwanhui");
        int[] versions = {3, 4, 4, 3, 2, 1, 2, 1, 3, 2, 2, 2, 1, 1, 1, 1, 2, 1, 1, 1, 1, 1, 2, 2, 2, 1, 4, 3, 2, 2, 2, 1, 1, 1, 1, 1, 2, 3, 1, 1, 2, 1, 2, 1, 1, 2, 1, 1, 1, 1, 1, 1, 1, 1};
        for (int i = 0; i < slugs.size(); i++) {
            String slug = slugs.get(i);
            Path signed = brandPacks().resolve(slug + "-v" + versions[i] + ".brandpack");
            byte[] signedBytes = Files.readAllBytes(signed);
            byte[] rawPayload = java.util.Base64.getDecoder().decode(
                    new JSONObject(new String(signedBytes, StandardCharsets.UTF_8)).getString("payload"));
            String expectedPayloadSha256 = BrandIcons.sha256(rawPayload);
            assertFalse(expectedPayloadSha256.equals(BrandIcons.sha256(signedBytes)));
            JSONObject rules = rules(slug);
            assertEquals(2, rules.getInt("schema"));
            assertEquals(versions[i], rules.getInt("version"));
            assertTrue(rules.getInt("minPhoneVersionCode") >= 175 && rules.getInt("minPhoneVersionCode") <= BuildConfig.VERSION_CODE);
            assertFalse(BrandPack.parse(rules).hasVerifiedPayload());
            BrandPack pack = BrandPack.parse(rules, expectedPayloadSha256);
            assertTrue(pack.hasVerifiedPayload());
            assertNotNull(pack.icon());
            assertEquals(slug + "/v" + versions[i] + "/icon.webp", pack.icon().path());
            assertFalse(pack.officialVersionName().isBlank());
            assertNull(pack.darkIcon());
            assertFalse(pack.changeNotes().isBlank());
            BrandPack verifiedPack = BrandPackStore.verified(signedBytes);
            assertEquals(pack, verifiedPack);
            assertEquals(expectedPayloadSha256, verifiedPack.payloadSha256());
            byte[] iconBytes = Files.readAllBytes(brandPacks().resolve("assets/" + pack.icon().path()));
            assertTrue(iconBytes.length > 0 && iconBytes.length <= BrandIcons.MAX_BYTES);
            assertEquals(pack.icon().sha256(), BrandIcons.sha256(iconBytes));
            BrandIcons.ImageInfo info = BrandIcons.header(iconBytes);
            assertEquals("image/webp", info.mimeType());
            assertEquals(256, info.width());
            assertEquals(256, info.height());
        }
        for (String legacy : List.of("lixiang", "deepal-v2", "changan")) {
            BrandPack pack = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve(legacy + ".brandpack")));
            assertTrue(pack.hasVerifiedPayload());
            assertEquals(0, pack.minPhoneVersionCode());
            assertNull(pack.icon());
        }
        verifySchema2Pack("venucia", 1);
        verifySchema2Pack("feifan", 1);
        verifySchema2Pack("fengshen", 2);
        verifySchema2Pack("sundirohonda", 1);
        verifySchema2Pack("hyptec", 1);
        verifySchema2Pack("cyclone", 1);
        verifySchema2Pack("aito", 1);
    }

    private static void verifySchema2Pack(String slug, int expectedVersion) throws Exception {
        Path signed = brandPacks().resolve(slug + "-v" + expectedVersion + ".brandpack");
        byte[] signedBytes = Files.readAllBytes(signed);
        byte[] rawPayload = java.util.Base64.getDecoder().decode(
                new JSONObject(new String(signedBytes, StandardCharsets.UTF_8)).getString("payload"));
        String expectedPayloadSha256 = BrandIcons.sha256(rawPayload);
        assertFalse(expectedPayloadSha256.equals(BrandIcons.sha256(signedBytes)));
        JSONObject rules = rules(slug);
        assertEquals(2, rules.getInt("schema"));
        assertEquals(expectedVersion, rules.getInt("version"));
        assertTrue(rules.getInt("minPhoneVersionCode") >= 175 && rules.getInt("minPhoneVersionCode") <= BuildConfig.VERSION_CODE);
        BrandPack pack = BrandPack.parse(rules, expectedPayloadSha256);
        BrandPack verifiedPack = BrandPackStore.verified(signedBytes);
        assertEquals(pack, verifiedPack);
        byte[] iconBytes = Files.readAllBytes(brandPacks().resolve("assets/" + pack.icon().path()));
        assertTrue(iconBytes.length > 0 && iconBytes.length <= BrandIcons.MAX_BYTES);
        assertEquals(pack.icon().sha256(), BrandIcons.sha256(iconBytes));
        BrandIcons.ImageInfo info = BrandIcons.header(iconBytes);
        assertEquals("image/webp", info.mimeType());
        assertEquals(256, info.width());
        assertEquals(256, info.height());
    }

    @Test public void schema2RejectsFuturePhoneVersionsAndSchema1Extensions() throws Exception {
        JSONObject future = new JSONObject(rules("lixiang").toString());
        future.put("minPhoneVersionCode", BuildConfig.VERSION_CODE + 1);
        JSONException futureError = assertThrows(JSONException.class, () -> BrandPack.parse(future));
        assertEquals("请先升级口袋车控", futureError.getMessage());

        byte[] envelope = Files.readAllBytes(brandPacks().resolve("lixiang.brandpack"));
        byte[] payload = java.util.Base64.getDecoder().decode(new JSONObject(new String(envelope, StandardCharsets.UTF_8)).getString("payload"));
        JSONObject legacy = new JSONObject(new String(payload, StandardCharsets.UTF_8));
        legacy.put("icon", rules("lixiang").getJSONObject("icon"));
        assertThrows(JSONException.class, () -> BrandPack.parse(legacy));

        JSONObject traversal = new JSONObject(rules("lixiang").toString());
        traversal.put("version", 99);
        JSONObject icon = new JSONObject(traversal.getJSONObject("icon").toString());
        icon.put("path", "lixiang/v99/../evil.webp");
        traversal.put("icon", icon);
        assertThrows(JSONException.class, () -> BrandPack.parse(traversal));
    }

    @Test public void catalogParsingAndSignedMetadataChecksAreStrict() throws Exception {
        JSONObject root = syntheticCatalog();
        List<BrandCatalog.Entry> entries = BrandCatalog.parse(root.toString().getBytes(StandardCharsets.UTF_8));
        assertEquals(33, entries.size());
        for (int i = 0; i < entries.size(); i++) {
            BrandCatalog.Entry entry = entries.get(i);
            BrandPack pack = BrandPack.parse(rules(entry.id()));
            BrandResourceCenter.verifyCatalogMatch(entry, pack);
        }
        BrandCatalog.Entry lixiang = entries.get(0);
        BrandPack lixiangPack = BrandPack.parse(rules("lixiang"));
        BrandCatalog.Entry wrongVersion = new BrandCatalog.Entry(lixiang.id(), lixiang.name(), 99,
                lixiang.minPhoneVersionCode(), lixiang.officialVersionName(), lixiang.officialVersion(),
                "lixiang/v99/lixiang.brandpack", "lixiang/v99/icon.webp", lixiang.features(), lixiang.status(),
                lixiang.androidPackage());
        IOException mismatch = assertThrows(IOException.class,
                () -> BrandResourceCenter.verifyCatalogMatch(wrongVersion, lixiangPack));
        assertTrue(mismatch.getMessage().contains("不一致"));

        JSONObject unknown = syntheticCatalog();
        unknown.put("unexpected", true);
        assertThrows(IOException.class,
                () -> BrandCatalog.parse(unknown.toString().getBytes(StandardCharsets.UTF_8)));

        JSONObject traversal = syntheticCatalog();
        traversal.getJSONArray("brands").getJSONObject(0).put("package", "lixiang/v3/../evil.brandpack");
        assertThrows(IOException.class,
                () -> BrandCatalog.parse(traversal.toString().getBytes(StandardCharsets.UTF_8)));

        JSONObject duplicate = syntheticCatalog();
        JSONObject first = duplicate.getJSONArray("brands").getJSONObject(0);
        duplicate.getJSONArray("brands").put(new JSONObject(first.toString()));
        assertThrows(IOException.class,
                () -> BrandCatalog.parse(duplicate.toString().getBytes(StandardCharsets.UTF_8)));
    }

    private static JSONObject syntheticCatalog() throws Exception {
        JSONObject root = new JSONObject();
        root.put("schema", 1);
        JSONArray brands = new JSONArray();
        for (String slug : List.of("lixiang", "deepal", "changan", "gwm", "nio", "onvo", "leapmotor", "voyah", "byd",
                "chery", "avatr", "xpeng", "mg", "xiaomi", "qiyuan", "volvo", "roewe", "firefly", "zhiji", "hongqi",
                "icar", "yipai", "arcfox", "aion", "trumpchi", "svw", "jiyue", "wuling", "jetour",
                "mercedes", "buick", "exeed", "nissan")) {
            JSONObject rules = rules(slug);
            JSONObject entry = new JSONObject();
            int version = rules.getInt("version");
            entry.put("id", slug);
            entry.put("name", rules.getString("name"));
            entry.put("version", version);
            entry.put("minPhoneVersionCode", rules.getInt("minPhoneVersionCode"));
            entry.put("officialVersionName", rules.getString("officialVersionName"));
            entry.put("officialVersion", rules.getLong("officialVersion"));
            entry.put("package", slug + "/v" + version + "/" + slug + ".brandpack");
            entry.put("icon", rules.getJSONObject("icon").getString("path"));
            entry.put("features", new JSONArray().put("车况").put("语音"));
            entry.put("status", "试用");
            entry.put("androidPackage", rules.getString("packageName"));
            brands.put(entry);
        }
        root.put("brands", brands);
        return root;
    }

    @Test public void iconValidationRejectsAnimationsScriptsAndOversizedHeaders() throws Exception {
        byte[] webp = Files.readAllBytes(brandPacks().resolve("assets/lixiang/v3/icon.webp"));
        assertEquals("image/webp", BrandIcons.header(webp).mimeType());
        assertThrows(IOException.class, () -> BrandIcons.header("<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IOException.class, () -> BrandIcons.header(new byte[BrandIcons.MAX_BYTES + 1]));

        ByteArrayOutputStream animated = new ByteArrayOutputStream();
        animated.write("RIFF".getBytes(StandardCharsets.US_ASCII));
        animated.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(30).array());
        animated.write("WEBP".getBytes(StandardCharsets.US_ASCII));
        animated.write("VP8X".getBytes(StandardCharsets.US_ASCII));
        animated.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(10).array());
        animated.write(new byte[]{0x02, 0, 0, 0, (byte) 255, 0, 0, (byte) 255, 0, 0});
        IOException animatedError = assertThrows(IOException.class, () -> BrandIcons.header(animated.toByteArray()));
        assertTrue(animatedError.getMessage().contains("动画"));

        ByteArrayOutputStream oversized = new ByteArrayOutputStream();
        oversized.write("RIFF".getBytes(StandardCharsets.US_ASCII));
        oversized.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(22).array());
        oversized.write("WEBP".getBytes(StandardCharsets.US_ASCII));
        oversized.write("VP8X".getBytes(StandardCharsets.US_ASCII));
        oversized.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(10).array());
        oversized.write(new byte[]{0, 0, 0, 0, (byte) 0x04, 0x02, 0, (byte) 0x04, 0x02, 0});
        assertTrue(assertThrows(IOException.class, () -> BrandIcons.header(oversized.toByteArray()))
                .getMessage().contains("尺寸"));
    }

    @Test public void importLinksOnlyAcceptStrictOtrongBrandUrls() {
        String view = "android.intent.action.VIEW";
        assertEquals("lixiang", BrandCenterUi.importBrandIdFromUrl(view, "https://otrong.com/import/brand/lixiang"));
        assertEquals("deepal", BrandCenterUi.importBrandIdFromUrl(view, "https://otrong.com:443/import/brand/deepal"));
        assertNull(BrandCenterUi.importBrandIdFromUrl(view, "http://otrong.com/import/brand/lixiang"));
        assertNull(BrandCenterUi.importBrandIdFromUrl(view, "https://evil.example/import/brand/lixiang"));
        assertNull(BrandCenterUi.importBrandIdFromUrl(view, "https://otrong.com/import/brand/LIXIANG"));
        assertNull(BrandCenterUi.importBrandIdFromUrl(view, "https://otrong.com/import/brand/lixiang?x=1"));
        assertNull(BrandCenterUi.importBrandIdFromUrl(view, "https://otrong.com/import/brand/lixiang/extra"));
        assertNull(BrandCenterUi.importBrandIdFromUrl(view, "https://otrong.com/import/brand/%6c%69xiang"));
        assertNull(BrandCenterUi.importBrandIdFromUrl("android.intent.action.SEND", "https://otrong.com/import/brand/lixiang"));
    }

    @Test public void deepalAndChanganExposeBrandSpecificVoiceCommands() throws Exception {
        BrandConfig deepal = new BrandConfig(BrandPack.parse(rules("deepal")));
        BrandConfig changan = new BrandConfig(BrandPack.parse(rules("changan")));
        assertEquals(BrandConfig.DEEPAL_NAMESPACE, deepal.namespace);
        assertEquals(BrandConfig.CHANGAN_NAMESPACE, changan.namespace);
        assertTrue(BrandConfig.knownVoiceNamespace(deepal.namespace));
        assertTrue(BrandConfig.knownVoiceNamespace(changan.namespace));
        assertTrue(MiHomeVoice.supported(deepal.namespace));
        assertTrue(MiHomeVoice.supported(changan.namespace));
        assertEquals(9, MiHomeVoice.commands(deepal.namespace).length);
        assertEquals(5, MiHomeVoice.commands(changan.namespace).length);

        VoiceAdapter.Proposal deepalUnlock = proposal(deepal, "DEEPAL_EXTERNAL:UNLOCK");
        assertNotNull(deepalUnlock);
        assertEquals(CarAction.LOCK, deepalUnlock.action());
        assertEquals(ControlDirection.UNLOCK, deepalUnlock.direction());
        VoiceAdapter.Proposal deepalWindow = proposal(deepal, "DEEPAL_EXTERNAL:WINDOW_TOGGLE");
        assertNotNull(deepalWindow);
        assertEquals(CarAction.WINDOW_OPEN, deepalWindow.action());
        assertNull(deepalWindow.direction());
        assertEquals(ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL,
                ActionRouter.classifyVoice(deepalWindow, deepal));

        VoiceAdapter.Proposal changanLock = proposal(changan, "CHANGAN_EXTERNAL:LOCK");
        assertEquals(CarAction.LOCK, changanLock.action());
        assertEquals(ControlDirection.LOCK, changanLock.direction());
        VoiceAdapter.Proposal changanUnlock = proposal(changan, "CHANGAN_EXTERNAL:UNLOCK");
        assertNotNull(changanUnlock);
        assertEquals(CarAction.UNLOCK, changanUnlock.action());
        assertNull(changanUnlock.direction());
        VoiceAdapter.Proposal changanClimate = proposal(changan, "CHANGAN_EXTERNAL:CLIMATE_TOGGLE");
        assertNotNull(changanClimate);
        assertEquals(CarAction.CLIMATE_TOGGLE, changanClimate.action());
        assertNull(changanClimate.direction());
        assertEquals(ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL,
                ActionRouter.classifyVoice(changanUnlock, changan));
        assertNull(proposal(changan, "CHANGAN_EXTERNAL:CLIMATE"));
        assertNull(proposal(changan, "DEEPAL_EXTERNAL:TEST"));
        assertNull(MiHomeVoice.match("CHANGAN_EXTERNAL", "DEEPAL_EXTERNAL:TEST", null, null));
    }

    private static VoiceAdapter.Proposal proposal(BrandConfig brand, String code) {
        return new MiHomeVoice().parse(brand,
                new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, code, 60_000, code, null, null));
    }

    private static BrandPackStore memoryBackedStore(Path dir, java.util.concurrent.atomic.AtomicBoolean failWrites) {
        return new BrandPackStore(dir.toFile(), new BrandPackStore.StoreIo() {
            @Override public byte[] read(java.io.File file) throws IOException {
                return Files.readAllBytes(file.toPath());
            }

            @Override public void write(java.io.File file, byte[] bytes) throws IOException {
                if (failWrites != null && failWrites.get()) {
                    throw new IOException("模拟写盘失败");
                }
                Files.write(file.toPath(), bytes);
            }

            @Override public void warn(String message) {}
        });
    }

    @Test public void externalAuthorizationBindsToPayloadDigestAcrossInterruptionsAndWriteFailures() throws Exception {
        Path tempDir = Files.createTempDirectory("brand-pack-auth-test");
        var failWrites = new java.util.concurrent.atomic.AtomicBoolean(false);
        BrandPackStore store = memoryBackedStore(tempDir, failWrites);

        byte[] deepalV2Bytes = Files.readAllBytes(brandPacks().resolve("deepal-v2.brandpack"));
        byte[] deepalV3Bytes = Files.readAllBytes(brandPacks().resolve("deepal-v4.brandpack"));
        byte[] changanV1Bytes = Files.readAllBytes(brandPacks().resolve("changan.brandpack"));
        byte[] changanV2Bytes = Files.readAllBytes(brandPacks().resolve("changan-v2.brandpack"));

        BrandPack installedV2 = store.commit(store.prepare(deepalV2Bytes));
        int cardId = 42;
        ControlPolicy.AuthorizationRecord v2Auth =
                ControlPolicy.AuthorizationRecord.forBrand(installedV2.id(), cardId, true, installedV2);

        // 1. Interruption BEFORE pack replacement: disk still has v2, normal/deferred restart keeps v2 auth.
        BrandPack diskBefore = store.installed("DEEPAL");
        assertEquals(installedV2, diskBefore);
        assertTrue(v2Auth.matches("DEEPAL", true, diskBefore, cardId, true, false));
        assertFalse(v2Auth.matches("DEEPAL", true, diskBefore, cardId, true, true));

        // Updating a NON-CURRENT brand (CHANGAN v1 -> v2) must not affect current brand DEEPAL v2 authorization.
        store.commit(store.prepare(changanV1Bytes));
        store.commit(store.prepare(changanV2Bytes));
        assertTrue(v2Auth.matches("DEEPAL", true, store.installed("DEEPAL"), cardId, true, false));

        // Write failure during DEEPAL v2 -> v3 preserves old pack on disk and reconciles with disk rules.
        BrandPackStore.Prepared preparedV3 = store.prepare(deepalV3Bytes);
        failWrites.set(true);
        assertThrows(IOException.class, () -> store.commit(preparedV3));
        assertEquals(installedV2, store.installed("DEEPAL"));
        assertTrue(v2Auth.matches("DEEPAL", true, store.installed("DEEPAL"), cardId, true, false));

        // 2. Interruption AFTER pack replacement on disk, BEFORE disarm persistence:
        // Restart loads v3 from disk while saved prefs still hold v2 authorization -> MUST reject!
        failWrites.set(false);
        BrandPack installedV3 = store.commit(preparedV3);
        BrandPack diskAfterReplace = store.installed("DEEPAL");
        assertEquals(installedV3, diskAfterReplace);
        assertFalse(installedV2.payloadSha256().equals(installedV3.payloadSha256()));
        assertFalse(v2Auth.matches("DEEPAL", true, diskAfterReplace, cardId, true, false));

        // 3. Interruption AFTER disarm persistence: empty authorization stays disarmed, until user re-arms v3.
        ControlPolicy.AuthorizationRecord disarmed = new ControlPolicy.AuthorizationRecord(
                "", android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID,
                ControlPolicy.AuthorizationRecord.NO_PACK_VERSION, "");
        assertFalse(disarmed.matches("DEEPAL", true, diskAfterReplace, cardId, true, false));
        ControlPolicy.AuthorizationRecord v3Auth =
                ControlPolicy.AuthorizationRecord.forBrand(installedV3.id(), cardId, true, installedV3);
        assertTrue(v3Auth.matches("DEEPAL", true, diskAfterReplace, cardId, true, false));
        assertFalse(v3Auth.matches("DEEPAL", true, diskAfterReplace, cardId, false, false));
        BrandPack sameVersionDifferentDigest = BrandPack.parse(rules("deepal"), "0".repeat(64));
        assertEquals(diskAfterReplace.version(), sameVersionDifferentDigest.version());
        assertFalse(v3Auth.matches("DEEPAL", true, sameVersionDifferentDigest, cardId, true, false));

        // Legacy external authorization missing digest must not auto-authorize external rules, while built-in keeps original rule.
        ControlPolicy.AuthorizationRecord legacyNoDigest = new ControlPolicy.AuthorizationRecord(
                "DEEPAL", cardId, ControlPolicy.AuthorizationRecord.NO_PACK_VERSION, "");
        assertFalse(legacyNoDigest.matches("DEEPAL", true, diskAfterReplace, cardId, true, false));
        ControlPolicy.AuthorizationRecord builtIn =
                ControlPolicy.AuthorizationRecord.forBrand("GALAXY", cardId, false, null);
        assertTrue(builtIn.matches("GALAXY", false, null, cardId, true, false));
    }

    @Test public void taskTrackerSeparatesCatalogRefreshFromDownloadsAndRejectsStaleCallbacks() {
        BrandResourceCenter.TaskTracker tracker = new BrandResourceCenter.TaskTracker();
        int initialLife = tracker.beginNewPageSession(true);
        int catalogReq1 = tracker.nextCatalogRequest();
        assertTrue(tracker.isCurrentCatalogRequest(initialLife, catalogReq1));
        assertTrue(tracker.canRefreshCatalog(false));

        BrandResourceCenter.StartResult lixiangStart = tracker.startTask(
                BrandResourceCenter.TaskKind.DOWNLOAD_PACK, "lixiang", 3);
        assertEquals(BrandResourceCenter.StartStatus.STARTED, lixiangStart.status());
        assertFalse(tracker.canRefreshCatalog(false));
        assertEquals("lixiang", tracker.downloadingBrandId());
        assertEquals(BrandResourceCenter.StartStatus.DUPLICATE,
                tracker.startTask(BrandResourceCenter.TaskKind.DOWNLOAD_PACK, "lixiang", 3).status());
        assertEquals(BrandResourceCenter.StartStatus.BUSY,
                tracker.startTask(BrandResourceCenter.TaskKind.DOWNLOAD_PACK, "changan", 2).status());

        int catalogReq2 = tracker.nextCatalogRequest();
        assertFalse(tracker.isCurrentCatalogRequest(initialLife, catalogReq1));
        assertTrue(tracker.isCurrentCatalogRequest(initialLife, catalogReq2));
        assertTrue(tracker.isStillCurrent(lixiangStart.task()));

        tracker.beginNewPageSession(true);
        assertTrue(lixiangStart.task().isCancelled());
        BrandResourceCenter.StartResult changanStart = tracker.startTask(
                BrandResourceCenter.TaskKind.DOWNLOAD_PACK, "changan", 2);
        assertEquals(BrandResourceCenter.StartStatus.STARTED, changanStart.status());
        assertEquals("changan", tracker.downloadingBrandId());

        assertFalse(tracker.finishIfCurrent(lixiangStart.task()));
        assertEquals("changan", tracker.downloadingBrandId());
        assertTrue(tracker.isStillCurrent(changanStart.task()));

        assertTrue(tracker.finishIfCurrent(changanStart.task()));
        assertNull(tracker.downloadingBrandId());
        assertTrue(tracker.canRefreshCatalog(false));
        assertFalse(tracker.finishIfCurrent(changanStart.task()));
    }

    @Test public void sameVersionIconRepairUsesVerifiedPackDigestAndRejectsLegacyWithoutDigest() throws Exception {
        Path iconsRoot = Files.createTempDirectory("brand-icons-repair-test");
        BrandPack lixiangV3 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("lixiang-v3.brandpack")));
        byte[] validIcon = Files.readAllBytes(brandPacks().resolve("assets/" + lixiangV3.icon().path()));

        assertNull(BrandIcons.verifiedCached(iconsRoot.toFile(), lixiangV3, BrandIcons::header));

        byte[] tampered = validIcon.clone();
        tampered[tampered.length - 1] ^= 1;
        assertThrows(IOException.class, () -> BrandIcons.store(iconsRoot.toFile(), lixiangV3, tampered, BrandIcons::header));
        assertNull(BrandIcons.verifiedCached(iconsRoot.toFile(), lixiangV3, BrandIcons::header));

        java.io.File stored = BrandIcons.store(iconsRoot.toFile(), lixiangV3, validIcon, BrandIcons::header);
        assertNotNull(stored);
        assertEquals(stored, BrandIcons.verifiedCached(iconsRoot.toFile(), lixiangV3, BrandIcons::header));

        Files.write(stored.toPath(), tampered);
        assertNull(BrandIcons.verifiedCached(iconsRoot.toFile(), lixiangV3, BrandIcons::header));

        BrandPack legacyLixiang = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("lixiang.brandpack")));
        assertNull(legacyLixiang.icon());
        IOException noDigest = assertThrows(IOException.class, () -> BrandResourceCenter.downloadInstalledIcon(
                new java.net.URL("https://otrong.com/brands/catalog.json"), legacyLixiang, () -> false, BrandIcons::header));
        assertTrue(noDigest.getMessage().contains("缺少图标摘要"));
    }

    @Test public void previewIconsVerifySignedMetadataReuseOfflineAndEvictByAgeAndCapacity() throws Exception {
        Path previewDir = Files.createTempDirectory("brand-preview-cache-test");
        Path packStoreDir = Files.createTempDirectory("brand-pack-isolated-test");
        BrandPackStore store = memoryBackedStore(packStoreDir, null);
        List<BrandCatalog.Entry> entries = BrandCatalog.parse(syntheticCatalog().toString().getBytes(StandardCharsets.UTF_8));
        long now = 1_700_000_000_000L;

        for (int i = 0; i < entries.size(); i++) {
            BrandCatalog.Entry entry = entries.get(i);
            byte[] signedEnvelope = Files.readAllBytes(brandPacks().resolve(entry.id() + "-v" + entry.version() + ".brandpack"));
            BrandResourceCenter.PreviewPack preview = BrandResourceCenter.verifyPreviewPack(signedEnvelope, entry);
            assertEquals(entry.id().toUpperCase(java.util.Locale.ROOT), preview.id());
            byte[] iconBytes = Files.readAllBytes(brandPacks().resolve("assets/" + preview.icon().path()));
            java.io.File cachedFile = BrandIcons.storePreview(
                    previewDir.toFile(), entry, signedEnvelope, iconBytes, now + i * 1000L, BrandIcons::header);
            assertTrue(cachedFile.isFile());
            java.io.File offlineHit = BrandResourceCenter.loadOrFetchPreviewIcon(
                    previewDir.toFile(), new java.net.URL("https://otrong.com/brands/catalog.json"),
                    entry, false, now + 20_000L, () -> false, BrandIcons::header);
            assertEquals(cachedFile, offlineHit);
        }
        assertTrue(store.installed().isEmpty());

        BrandCatalog.Entry first = entries.get(0);
        java.io.File firstCached = BrandIcons.verifiedPreviewCached(previewDir.toFile(), first, now + 5_000L, BrandIcons::header);
        assertNotNull(firstCached);
        byte[] corrupted = Files.readAllBytes(firstCached.toPath());
        corrupted[corrupted.length - 1] ^= 1;
        Files.write(firstCached.toPath(), corrupted);
        assertNull(BrandIcons.verifiedPreviewCached(previewDir.toFile(), first, now + 5_000L, BrandIcons::header));

        BrandCatalog.Entry second = entries.get(1);
        assertNotNull(BrandIcons.verifiedPreviewCached(previewDir.toFile(), second, now + 5_000L, BrandIcons::header));
        assertNull(BrandIcons.verifiedPreviewCached(
                previewDir.toFile(), second, now + BrandIcons.PREVIEW_MAX_AGE_MS + 10_000L, BrandIcons::header));
    }

    @Test public void operationClassificationConfirmationCopyAndDerivedFeaturesFollowVerifiedPack() throws Exception {
        BrandPack deepalV2 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("deepal-v2.brandpack")));
        BrandPack deepalV3 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("deepal-v3.brandpack")));
        BrandPack lixiangV3 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("lixiang-v3.brandpack")));

        var firstPlan = BrandResourceCenter.classifyOperation(deepalV3, false, null, true, "GALAXY");
        assertEquals(BrandResourceCenter.ImportOperation.FIRST_IMPORT, firstPlan.operation());
        assertEquals("导入后不会自动切换品牌或开启车控。", BrandResourceCenter.confirmationNotice(firstPlan.operation()));

        var updateCurrent = BrandResourceCenter.classifyOperation(deepalV3, false, deepalV2, true, "DEEPAL");
        assertEquals(BrandResourceCenter.ImportOperation.UPDATE_CURRENT_BRAND, updateCurrent.operation());
        assertEquals("更新后将保留兼容的小组件绑定，原车控授权失效。请核对车辆后重新开启车控。",
                BrandResourceCenter.confirmationNotice(updateCurrent.operation()));

        var updateOther = BrandResourceCenter.classifyOperation(deepalV3, false, deepalV2, true, "LIXIANG");
        assertEquals(BrandResourceCenter.ImportOperation.UPDATE_OTHER_BRAND, updateOther.operation());
        assertEquals("仅更新该品牌适配包，当前品牌和车控授权不变。",
                BrandResourceCenter.confirmationNotice(updateOther.operation()));
        assertFalse(updateCurrent.equals(updateOther));

        var repairPlan = BrandResourceCenter.classifyOperation(deepalV3, true, deepalV3, true, "DEEPAL");
        assertEquals(BrandResourceCenter.ImportOperation.REPAIR_ICON, repairPlan.operation());
        assertEquals("仅修复品牌图标，不改变绑定和车控授权。",
                BrandResourceCenter.confirmationNotice(repairPlan.operation()));

        String comparison = BrandResourceCenter.officialComparisonMessage(
                deepalV3, new BrandPack.OfficialState(BrandPack.OfficialStatus.MATCHED, 1918, "1.10.6"),
                deepalV2, new BrandPack.OfficialState(BrandPack.OfficialStatus.VERSION_MISMATCH, 1918, "1.10.6"));
        assertTrue(comparison.contains("目标规则（v3）"));
        assertTrue(comparison.contains("已安装规则（v2）"));

        List<String> lixiangFeatures = BrandResourceCenter.deriveFeatures(lixiangV3);
        assertEquals(List.of("车况", "车锁", "寻车", "空调", "尾门", "车窗", "极速制冷", "极速制热",
                "除雪除冰", "授权驾驶", "前备厢", "左侧滑门", "右侧滑门", "方向盘加热", "语音", "快捷磁贴"),
                lixiangFeatures);

        assertEquals(List.of("车况", "车锁", "空调", "寻车", "切换车窗", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(deepalV3));
        BrandPack deepalV4 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("deepal-v4.brandpack")));
        assertEquals(List.of("车况", "车锁", "空调", "后备箱", "寻车", "切换车窗", "哨兵模式", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(deepalV4));

        BrandPack changanV2 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("changan-v2.brandpack")));
        assertEquals(List.of("车况", "闭锁", "解锁", "空调", "寻车/鸣笛", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(changanV2));
        BrandPack changanV4 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("changan-v4.brandpack")));
        assertEquals(List.of("车况", "闭锁", "解锁", "空调", "寻车/鸣笛", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(changanV4));

        BrandPack gwmV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("gwm-v1.brandpack")));
        assertEquals(List.of("车况", "闭锁", "解锁", "空调", "切换车窗", "寻车", "尾门", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(gwmV1));
        BrandPack gwmV3 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("gwm-v3.brandpack")));
        assertEquals(java.util.Arrays.asList("车况", ForegroundLaunchPolicy.FEATURE_TAG, "闭锁", "解锁", "空调", "切换车窗", "寻车", "尾门", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(gwmV3));

        BrandPack nioV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("nio-v1.brandpack")));
        assertEquals(List.of("车况", "车锁", "空调", "尾门", "车窗", "寻车", "一键除雪", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(nioV1));
        BrandPack nioV2 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("nio-v2.brandpack")));
        assertEquals(List.of("车况", ForegroundLaunchPolicy.FEATURE_TAG, "车锁", "空调", "尾门", "车窗", "寻车", "一键除雪", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(nioV2));

        BrandPack onvoV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("onvo-v1.brandpack")));
        assertEquals(List.of("车况", "车锁", "空调", "后备箱", "车窗", "寻车", "车辆守卫", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(onvoV1));

        BrandPack leapmotorV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("leapmotor-v1.brandpack")));
        assertEquals(List.of("车况", "解锁", "闭锁", "空调", "后备箱", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(leapmotorV1));
        BrandPack leapmotorV2 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("leapmotor-v2.brandpack")));
        assertEquals(List.of("车况", ForegroundLaunchPolicy.FEATURE_TAG, "解锁", "闭锁", "空调", "后备箱", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(leapmotorV2));

        BrandPack voyahV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("voyah-v1.brandpack")));
        assertEquals(List.of("车况", "车锁", "车窗", "寻车", "空调", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(voyahV1));

        BrandPack bydV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("byd-v1.brandpack")));
        assertEquals(List.of("车况", "解锁", "闭锁", "空调", "后备箱", "关窗", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(bydV1));
        BrandPack bydV2 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("byd-v2.brandpack")));
        assertEquals(List.of("车况", "解锁", "闭锁", "空调", "熄火", "后备箱", "关窗", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(bydV2));
        BrandPack bydV3 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("byd-v3.brandpack")));
        assertEquals(List.of("车况", "解锁", "闭锁", "空调", "熄火", "后备箱", "关窗", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(bydV3));

        BrandPack cheryV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("chery-v1.brandpack")));
        assertEquals(List.of("车况", "车锁", "空调", "发动机", "后备箱", "车窗", "天窗", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(cheryV1));
        BrandPack cheryV2 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("chery-v2.brandpack")));
        assertEquals(List.of("车况", ForegroundLaunchPolicy.FEATURE_TAG, "车锁", "空调", "发动机", "后备箱", "车窗", "天窗", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(cheryV2));

        BrandPack avatrV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("avatr-v1.brandpack")));
        assertEquals(List.of("车况", "车锁", "空调", "车窗", "后备箱", "前备厢", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(avatrV1));
        BrandPack avatrV2 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("avatr-v2.brandpack")));
        assertEquals(List.of("车况", "车锁", "空调", "车窗", "后备箱", "前备厢", "充电口盖", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(avatrV2));

        BrandPack xpengV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("xpeng-v1.brandpack")));
        assertEquals(List.of("车况", "车锁", "空调", "极速降温", "极速升温", "智能除味", "车窗", "后备箱", "哨兵模式", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(xpengV1));
        BrandPack xpengV2 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("xpeng-v2.brandpack")));
        assertEquals(java.util.Arrays.asList("车况", "车锁", "空调", "极速降温", "极速升温", "智能除味", "车窗", "后备箱", "哨兵模式", "钥匙启动", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(xpengV2));

        BrandPack mgV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("mg-v1.brandpack")));
        assertEquals(List.of("车况", "车锁", "空调", "后备箱", "车窗", "方向盘加热", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(mgV1));

        BrandPack xiaomiV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("xiaomi-v1.brandpack")));
        assertEquals(List.of("车况", "车锁", "空调", "后备箱", "前备厢", "除霜", "哨兵模式", "车窗通风", "车窗", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(xiaomiV1));

        BrandPack qiyuanV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("qiyuan-v1.brandpack")));
        assertEquals(List.of("车况", "车锁", "空调", "寻车", "车窗", "后备箱", "天窗", "除霜除雾", "空气净化", "极速降温", "极速升温", "哨塔模式", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(qiyuanV1));

        BrandPack volvoV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("volvo-v1.brandpack")));
        assertEquals(List.of("车况", "闭锁", "解锁", "发动机", "空调", "空气净化", "车辆位置", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(volvoV1));

        BrandPack roeweV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("roewe-v1.brandpack")));
        assertEquals(List.of("车况", "车锁", "空调", "后备箱", "车窗", "方向盘加热", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(roeweV1));
        BrandPack roeweV2 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("roewe-v2.brandpack")));
        assertEquals(List.of("车况", ForegroundLaunchPolicy.FEATURE_TAG, "车锁", "空调", "后备箱", "车窗", "方向盘加热", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(roeweV2));

        BrandPack hongqiV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("hongqi-v1.brandpack")));
        assertEquals(List.of("车况", "车锁", "空调", "发动机", "车窗", "后备箱", "天窗", "充电口盖", "哨兵模式", "授权驾驶", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(hongqiV1));

        BrandPack icarV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("icar-v1.brandpack")));
        assertEquals(List.of("车况", "车锁", "空调", "后备箱", "车窗", "天窗", "发动机", "快速降温", "快速升温", "除霜", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(icarV1));

        BrandPack yipaiV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("yipai-v1.brandpack")));
        assertEquals(List.of("车况", "车锁", "后备箱", "空调", "车窗", "遮阳帘", "远程启动", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(yipaiV1));

        BrandPack aionV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("aion-v1.brandpack")));
        assertEquals(java.util.Arrays.asList("车况", "车锁", "空调", "车窗", "透气模式", "后备箱", "天窗", "远程启动", "一键备车", "杀毒净化", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(aionV1));
        BrandPack aionV2 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("aion-v2.brandpack")));
        assertEquals(java.util.Arrays.asList("车况", ForegroundLaunchPolicy.FEATURE_TAG, "车锁", "空调", "车窗", "透气模式", "后备箱", "天窗", "远程启动", "一键备车", "杀毒净化", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(aionV2));

        BrandPack trumpchiV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("trumpchi-v1.brandpack")));
        assertEquals(List.of("车况", "解锁", "上锁", "空调", "发动机", "后备箱", "车窗", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(trumpchiV1));

        BrandPack trumpchiV2 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("trumpchi-v2.brandpack")));
        assertEquals(java.util.Arrays.asList("车况", "解锁", "上锁", "空调", "发动机", "后备箱", "车窗", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(trumpchiV2));

        BrandPack mercedesV2 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("mercedes-v2.brandpack")));
        assertEquals(java.util.Arrays.asList("车况", ForegroundLaunchPolicy.FEATURE_TAG, "车锁", "空调", "辅助加热",
                "发动机", "车窗", "天窗", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(mercedesV2));

        BrandPack svwV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("svw-v1.brandpack")));
        assertEquals(List.of("车况", "车锁", "空调", "发动机", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(svwV1));

        BrandPack fawvwV2 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("fawvw-v2.brandpack")));
        assertEquals(java.util.Arrays.asList("车况", "车锁", "空调", "尾箱", "通风", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(fawvwV2));
        BrandPack fawvwV3 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("fawvw-v3.brandpack")));
        assertEquals(java.util.Arrays.asList("车况", ForegroundLaunchPolicy.FEATURE_TAG, "车锁", "空调", "尾箱", "通风", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(fawvwV3));

        BrandPack jiyueV3 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("jiyue-v3.brandpack")));
        assertEquals(java.util.Arrays.asList("车况", "车锁", "尾门", "鸣笛寻车", "充电口盖", "车窗透气", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(jiyueV3));

        BrandPack jiyueV4 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("jiyue-v4.brandpack")));
        assertEquals(java.util.Arrays.asList("车况", "车锁", "空调", "尾门", "鸣笛寻车", "充电口盖", "车窗透气", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(jiyueV4));

        BrandPack wulingV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("wuling-v3.brandpack")));
        assertEquals(List.of("车况", ForegroundLaunchPolicy.FEATURE_TAG, "车锁", "空调", "后备箱", "车窗", "天窗",
                "远程启动", "热车", "清凉模式", "双闪鸣笛", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(wulingV1));

        BrandPack jetourV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("jetour-v1.brandpack")));
        assertEquals(List.of("车况", "车锁", "空调", "发动机", "车窗", "天窗", "寻车", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(jetourV1));

        JSONObject readOnlyJson = new JSONObject(rules("lixiang").toString());
        readOnlyJson.remove("controls");
        BrandPack readOnlyPack = BrandPack.parse(readOnlyJson);
        assertEquals(List.of("车况"), BrandResourceCenter.deriveFeatures(readOnlyPack));
    }

    @Test public void cancellableBoundedReaderHandlesSlowCancelledEmptyOversizedAndTamperedStreams() throws Exception {
        IOException emptyError = assertThrows(IOException.class,
                () -> BrandPackStore.readBounded(new java.io.ByteArrayInputStream(new byte[0])));
        assertTrue(emptyError.getMessage().contains("为空"));

        IOException oversizedError = assertThrows(IOException.class,
                () -> BrandPackStore.readBounded(new java.io.ByteArrayInputStream(new byte[BrandPackStore.MAX_BYTES + 1])));
        assertTrue(oversizedError.getMessage().contains("大小限制"));

        byte[] validSigned = Files.readAllBytes(brandPacks().resolve("changan-v2.brandpack"));
        JSONObject tamperedJson = new JSONObject(new String(validSigned, StandardCharsets.UTF_8));
        tamperedJson.put("payload", java.util.Base64.getEncoder().encodeToString("{}".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IOException.class,
                () -> BrandPackStore.verified(tamperedJson.toString().getBytes(StandardCharsets.UTF_8)));

        var streamClosed = new java.util.concurrent.atomic.AtomicBoolean(false);
        BrandResourceCenter.TaskHandle handle = new BrandResourceCenter.TaskHandle(
                1, 1, BrandResourceCenter.TaskKind.LOCAL_IMPORT, "", 0);
        java.io.InputStream slowStream = new java.io.InputStream() {
            private int count;

            @Override public int read(byte[] b, int off, int len) throws IOException {
                if (count++ == 0) {
                    b[off] = '{';
                    BrandResourceCenter.TaskHandle.closeQuietly(handle.cancel());
                    return 1;
                }
                return -1;
            }

            @Override public int read() { return -1; }

            @Override public void close() {
                streamClosed.set(true);
            }
        };
        handle.attachCloseable(slowStream);
        assertThrows(java.io.InterruptedIOException.class,
                () -> BrandPackStore.readBounded(slowStream, handle::isCancelled));
        assertTrue(handle.isCancelled());
        assertTrue(streamClosed.get());
    }

    @Test public void onlineCardsAllowDirectDownloadWithoutOfficialAppPrecheck() throws Exception {
        List<BrandCatalog.Entry> entries = BrandCatalog.parse(syntheticCatalog().toString().getBytes(StandardCharsets.UTF_8));
        BrandCatalog.Entry lixiangEntry = entries.get(0);
        BrandCatalog.Entry deepalEntry = entries.get(1);
        BrandPack lixiangV3 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("lixiang-v3.brandpack")));
        BrandPack deepalV2 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("deepal-v2.brandpack")));
        BrandPack deepalV3 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("deepal-v3.brandpack")));
        BrandPack legacyLixiang = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("lixiang.brandpack")));

        // Uninstalled brand resolves directly to highlighted DOWNLOAD with no official-App check.
        var directDownload = BrandResourceCenter.resolveOnlineCard(
                lixiangEntry, BuildConfig.VERSION_CODE, null, false, false, null);
        assertEquals(BrandResourceCenter.OnlineActionKind.DOWNLOAD, directDownload.primary());
        assertTrue(directDownload.primaryHighlight());
        assertFalse(directDownload.showSecondaryUse());

        // Older installed version resolves to UPDATE and keeps secondary switch option for non-current brand.
        var updateOther = BrandResourceCenter.resolveOnlineCard(
                deepalEntry, BuildConfig.VERSION_CODE, deepalV2, false, false, null);
        assertEquals(BrandResourceCenter.OnlineActionKind.UPDATE, updateOther.primary());
        assertTrue(updateOther.primaryHighlight());
        assertTrue(updateOther.showSecondaryUse());

        var updateCurrent = BrandResourceCenter.resolveOnlineCard(
                deepalEntry, BuildConfig.VERSION_CODE, deepalV2, false, true, null);
        assertEquals(BrandResourceCenter.OnlineActionKind.UPDATE, updateCurrent.primary());
        assertFalse(updateCurrent.showSecondaryUse());

        // Same version installed resolves to USE / CURRENT / REPAIR_ICON without checking official App.
        var readyToUse = BrandResourceCenter.resolveOnlineCard(
                lixiangEntry, BuildConfig.VERSION_CODE, lixiangV3, true, false, null);
        assertEquals(BrandResourceCenter.OnlineActionKind.USE, readyToUse.primary());
        assertFalse(readyToUse.primaryHighlight());

        var activeCurrent = BrandResourceCenter.resolveOnlineCard(
                lixiangEntry, BuildConfig.VERSION_CODE, lixiangV3, true, true, null);
        assertEquals(BrandResourceCenter.OnlineActionKind.CURRENT, activeCurrent.primary());

        var needsIcon = BrandResourceCenter.resolveOnlineCard(
                lixiangEntry, BuildConfig.VERSION_CODE, lixiangV3, false, false, null);
        assertEquals(BrandResourceCenter.OnlineActionKind.REPAIR_ICON, needsIcon.primary());
        assertTrue(needsIcon.showSecondaryUse());

        // Legacy schema-1 pack at same version flags missing icon digest.
        BrandCatalog.Entry legacySameVersion = new BrandCatalog.Entry(
                "lixiang", "理想汽车", legacyLixiang.version(), 1, "8.28.3",
                legacyLixiang.officialVersion(), "lixiang/v2/lixiang.brandpack",
                "lixiang/v2/icon.webp", List.of("车况"), "试用", legacyLixiang.packageName());
        var legacyPlan = BrandResourceCenter.resolveOnlineCard(
                legacySameVersion, BuildConfig.VERSION_CODE, legacyLixiang, false, false, null);
        assertEquals(BrandResourceCenter.OnlineActionKind.LEGACY_NEEDS_UPDATE, legacyPlan.primary());

        // Newer local pack and future phone requirement states.
        BrandCatalog.Entry olderOnline = new BrandCatalog.Entry(
                "deepal", "深蓝汽车", 2, BuildConfig.VERSION_CODE, "1.10.6",
                deepalV3.officialVersion(), "deepal/v2/deepal.brandpack",
                "deepal/v2/icon.webp", List.of("车况"), "试用", deepalV3.packageName());
        var newerLocal = BrandResourceCenter.resolveOnlineCard(
                olderOnline, BuildConfig.VERSION_CODE, deepalV3, true, false, null);
        assertEquals(BrandResourceCenter.OnlineActionKind.NEWER_INSTALLED, newerLocal.primary());
        assertTrue(newerLocal.showSecondaryUse());

        var futurePhone = BrandResourceCenter.resolveOnlineCard(
                deepalEntry, deepalEntry.minPhoneVersionCode() - 1, deepalV2, false, false, null);
        assertEquals(BrandResourceCenter.OnlineActionKind.UPGRADE_PHONE, futurePhone.primary());
        assertTrue(futurePhone.showSecondaryUse());

        // Active task states.
        var downloadingTask = new BrandResourceCenter.TaskHandle(
                1, 1, BrandResourceCenter.TaskKind.DOWNLOAD_PACK, "lixiang", 3);
        assertEquals(BrandResourceCenter.OnlineActionKind.DOWNLOADING,
                BrandResourceCenter.resolveOnlineCard(
                        lixiangEntry, BuildConfig.VERSION_CODE, null, false, false, downloadingTask).primary());

        // Direct in-app taps auto-commit non-disruptive operations, while active-brand updates and external links confirm.
        assertTrue(BrandResourceCenter.shouldAutoCommitDirectDownload(
                false, BrandResourceCenter.ImportOperation.FIRST_IMPORT));
        assertTrue(BrandResourceCenter.shouldAutoCommitDirectDownload(
                false, BrandResourceCenter.ImportOperation.UPDATE_OTHER_BRAND));
        assertTrue(BrandResourceCenter.shouldAutoCommitDirectDownload(
                false, BrandResourceCenter.ImportOperation.REPAIR_ICON));
        assertFalse(BrandResourceCenter.shouldAutoCommitDirectDownload(
                false, BrandResourceCenter.ImportOperation.UPDATE_CURRENT_BRAND));
        assertFalse(BrandResourceCenter.shouldAutoCommitDirectDownload(
                true, BrandResourceCenter.ImportOperation.FIRST_IMPORT));
        assertFalse(BrandResourceCenter.shouldAutoCommitDirectDownload(
                true, BrandResourceCenter.ImportOperation.UPDATE_OTHER_BRAND));
    }

    @Test public void officialAppVerificationEnforcesCertificateWithoutHardVersionLock() throws Exception {
        BrandPack lixiangV3 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("lixiang-v3.brandpack")));
        long sampleCode = lixiangV3.officialVersion();

        // Missing package -> NOT_INSTALLED, not trusted.
        BrandPack.OfficialState missing = lixiangV3.evaluateOfficialState(false, false, 0, "");
        assertEquals(BrandPack.OfficialStatus.NOT_INSTALLED, missing.status());
        assertFalse(missing.trusted());

        // Forged/repackaged app with wrong signing certificate (even at exact versionCode) -> UNRECOGNIZED, not trusted.
        BrandPack.OfficialState badCert = lixiangV3.evaluateOfficialState(true, false, sampleCode, "8.28.3");
        assertEquals(BrandPack.OfficialStatus.UNRECOGNIZED, badCert.status());
        assertFalse(badCert.trusted());

        // Genuine vendor-signed app at exact sample versionCode -> MATCHED, trusted.
        BrandPack.OfficialState exact = lixiangV3.evaluateOfficialState(true, true, sampleCode, "8.28.3");
        assertEquals(BrandPack.OfficialStatus.MATCHED, exact.status());
        assertTrue(exact.trusted());

        // Genuine vendor-signed app at newer or older versionCode -> trusted (no hard version lock).
        BrandPack.OfficialState newer = lixiangV3.evaluateOfficialState(true, true, sampleCode + 85, "8.32.0");
        assertEquals(BrandPack.OfficialStatus.VERSION_MISMATCH, newer.status());
        assertTrue(newer.trusted());
        assertTrue(BrandResourceCenter.officialMessage(lixiangV3, newer).contains("不限制版本"));

        BrandPack.OfficialState older = lixiangV3.evaluateOfficialState(true, true, sampleCode - 20, "8.27.1");
        assertEquals(BrandPack.OfficialStatus.VERSION_MISMATCH, older.status());
        assertTrue(older.trusted());
    }

    @Test public void envelopeKeyIdPinningAndVerificationCacheIsolatePayloads() throws Exception {
        List<String> kids = BrandPackStore.trustedKeyIds();
        assertEquals(10, kids.size());
        String key0Kid = kids.get(0);
        String key4Kid = kids.get(4);

        byte[] rawLixiang = Files.readAllBytes(brandPacks().resolve("lixiang-v3.brandpack"));
        JSONObject baseEnvelope = new JSONObject(new String(rawLixiang, StandardCharsets.UTF_8));

        // 1. Matching kid verifies via O(1) pinned key lookup and yields identical pack & digest.
        JSONObject withValidKid = new JSONObject(baseEnvelope.toString()).put("kid", key0Kid);
        BrandPack baseline = BrandPackStore.verified(rawLixiang);
        BrandPack pinnedPack = BrandPackStore.verified(withValidKid.toString().getBytes(StandardCharsets.UTF_8));
        assertEquals(baseline, pinnedPack);
        assertEquals(baseline.payloadSha256(), pinnedPack.payloadSha256());

        // 2. Mismatched trusted kid (Key[4] on a Key[0]-signed payload) must NOT fall back to Key[0].
        JSONObject withWrongTrustedKid = new JSONObject(baseEnvelope.toString()).put("kid", key4Kid);
        assertThrows(IOException.class,
                () -> BrandPackStore.verifyEnvelope(withWrongTrustedKid.toString().getBytes(StandardCharsets.UTF_8)));

        // 3. Unknown or malformed kid and unexpected outer envelope fields are rejected.
        JSONObject withUnknownKid = new JSONObject(baseEnvelope.toString()).put("kid", "ffffffffffffffff");
        assertThrows(IOException.class,
                () -> BrandPackStore.verifyEnvelope(withUnknownKid.toString().getBytes(StandardCharsets.UTF_8)));
        JSONObject withMalformedKid = new JSONObject(baseEnvelope.toString()).put("kid", "NOT_HEX");
        assertThrows(IOException.class,
                () -> BrandPackStore.verifyEnvelope(withMalformedKid.toString().getBytes(StandardCharsets.UTF_8)));
        JSONObject withExtraField = new JSONObject(baseEnvelope.toString()).put("extra", "unexpected");
        assertThrows(IOException.class,
                () -> BrandPackStore.verifyEnvelope(withExtraField.toString().getBytes(StandardCharsets.UTF_8)));

        // 4. Cached envelope returns defensive byte[] copy so caller mutation cannot poison subsequent reads.
        byte[] validEnvelopeBytes = withValidKid.toString().getBytes(StandardCharsets.UTF_8);
        BrandPackStore.VerifiedPayload first = BrandPackStore.verifyEnvelope(validEnvelopeBytes);
        first.payload()[0] ^= 0x7f;
        BrandPackStore.VerifiedPayload second = BrandPackStore.verifyEnvelope(validEnvelopeBytes);
        assertEquals(baseline.payloadSha256(), BrandIcons.sha256(second.payload()));

        // 5. Same-length byte tampering changes SHA-256 cache key and fails verification.
        byte[] tamperedSig = validEnvelopeBytes.clone();
        int sigIdx = new String(tamperedSig, StandardCharsets.UTF_8).indexOf(baseEnvelope.getString("signature").substring(4, 12));
        tamperedSig[sigIdx] = (byte) (tamperedSig[sigIdx] == 'A' ? 'B' : 'A');
        assertThrows(IOException.class, () -> BrandPackStore.verifyEnvelope(tamperedSig));
    }

    @Test public void baicPackSupportsSeparateLockButtonsSecondPrecisionAndVoice() throws Exception {
        byte[] signed = Files.readAllBytes(brandPacks().resolve("baic-v1.brandpack"));
        BrandPack pack = BrandPackStore.verified(signed);
        assertEquals("BAIC", pack.id());
        assertEquals("北京越野", pack.name());
        assertEquals("cn.com.beijingauto.offroad", pack.packageName());
        assertEquals("com.baic.bjcarcontrol.widget.BJCarWidgetProvider", pack.provider());
        assertEquals(10300L, pack.officialVersion());
        assertFalse(pack.controls().foregroundLaunch());
        assertFalse(pack.controls().minutePrecision());

        BrandConfig brand = new BrandConfig(pack);
        assertEquals(BrandConfig.BAIC_NAMESPACE, brand.namespace);
        assertEquals(GenericKeyEligibility.LockMode.SEPARATE_BUTTONS, GenericKeyEligibility.lockMode(brand));
        assertTrue(MiHomeVoice.usesDedicatedUnlockButton(brand));
        assertEquals(CarAction.UNLOCK, MiHomeVoice.action(brand, MiHomeVoice.Command.UNLOCK));
        assertNull(MiHomeVoice.requiredDirection(brand, MiHomeVoice.Command.UNLOCK));
        assertEquals(CarAction.LOCK, MiHomeVoice.action(brand, MiHomeVoice.Command.LOCK));
        assertEquals(ControlDirection.LOCK, MiHomeVoice.requiredDirection(brand, MiHomeVoice.Command.LOCK));
        assertFalse(MiHomeVoice.enabled(BrandConfig.BAIC_NAMESPACE, MiHomeVoice.Command.LOCK_TOGGLE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.BAIC_NAMESPACE, MiHomeVoice.Command.CLIMATE_OPEN));
        assertTrue(MiHomeVoice.enabled(BrandConfig.BAIC_NAMESPACE, MiHomeVoice.Command.CLIMATE_CLOSE));
        assertTrue(MiHomeVoice.enabled(BrandConfig.BAIC_NAMESPACE, MiHomeVoice.Command.FIND));

        java.time.ZoneId zone = java.time.ZoneId.of("Asia/Shanghai");
        long now = java.time.ZonedDateTime.of(2026, 12, 23, 21, 30, 0, 0, zone).toInstant().toEpochMilli();
        java.util.Map<String, String> texts = java.util.Map.of(
                "tv_title", "我的爱车",
                "tv_autonomie", "300",
                "tv_km_total", "总里程：10000km",
                "tv_update_time", "更新于2026-12-23 21:25:18");
        VehicleStatus status = pack.read(
                k -> texts.getOrDefault(k, ""),
                v -> "layout_content".equals(v),
                bars -> null,
                now, zone, true);
        assertEquals(Integer.valueOf(300), status.totalKm());
        assertEquals(java.time.ZonedDateTime.of(2026, 12, 23, 21, 25, 18, 0, zone).toInstant().toEpochMilli(),
                status.updatedAt());

        VehicleStatus blockedByPlaceholder = pack.read(
                k -> texts.getOrDefault(k, ""),
                v -> "layout_placeholder".equals(v) || "layout_content".equals(v),
                bars -> null,
                now, zone, true);
        assertEquals(VehicleStatus.EMPTY, blockedByPlaceholder);
    }

    @Test public void catalogFallbackDescribesCloudflareTimeoutsCachesOfflineAndSupportsForceRefresh() throws Exception {
        assertEquals("https://pan.quark.cn/s/d3dd8ef1cf7a", BrandCatalog.QUARK_SHARE_URL);
        assertEquals("在线品牌适配包", BrandCatalog.QUARK_BRAND_PACK_FOLDER);

        assertTrue(BrandCatalog.describeNetworkFailure(new java.net.SocketTimeoutException("connect timed out"))
                .contains("连接官网目录超时"));
        assertTrue(BrandCatalog.describeNetworkFailure(new java.net.UnknownHostException("otrong.com"))
                .contains("无法解析官网域名"));
        assertTrue(BrandCatalog.describeNetworkFailure(new java.net.ConnectException("Connection refused"))
                .contains("无法连接官网节点"));
        assertTrue(BrandCatalog.describeNetworkFailure(new javax.net.ssl.SSLException("SSL handshake timed out"))
                .contains("安全连接握手超时"));
        assertEquals("官网边缘节点响应超时（HTTP 522）",
                BrandCatalog.describeNetworkFailure(new IOException("下载失败（HTTP 522）")));
        assertEquals("网络不可用", BrandCatalog.describeNetworkFailure(new IOException("")));

        Path tempDir = Files.createTempDirectory("brand-catalog-fallback-test");
        java.io.File cacheFile = tempDir.resolve("brand-catalog.json").toFile();

        // 1. First-time Cloudflare timeout with no local cache -> explicit failure notice & empty entries.
        var observedForceFlag = new java.util.concurrent.atomic.AtomicBoolean(true);
        BrandCatalog.Snapshot coldTimeout = BrandCatalog.loadWithFetcher(cacheFile, false, forceNoCache -> {
            observedForceFlag.set(forceNoCache);
            throw new java.net.SocketTimeoutException("Read timed out");
        });
        assertFalse(observedForceFlag.get());
        assertFalse(coldTimeout.online());
        assertTrue(coldTimeout.failed());
        assertFalse(coldTimeout.fromCache());
        assertTrue(coldTimeout.entries().isEmpty());
        assertTrue(coldTimeout.notice().contains("无法拉取在线品牌目录"));
        assertTrue(coldTimeout.failureReason().contains("连接官网目录超时"));

        // 2. Manual force refresh passes forceNoCache=true and populates local cache when network recovers.
        byte[] validCatalogBytes = syntheticCatalog().toString().getBytes(StandardCharsets.UTF_8);
        BrandCatalog.Snapshot recovered = BrandCatalog.loadWithFetcher(cacheFile, true, forceNoCache -> {
            observedForceFlag.set(forceNoCache);
            return validCatalogBytes;
        });
        assertTrue(observedForceFlag.get());
        assertTrue(recovered.online());
        assertFalse(recovered.failed());
        assertFalse(recovered.fromCache());
        assertEquals(33, recovered.entries().size());
        assertEquals("", recovered.notice());
        assertEquals(33, BrandCatalog.readCachedEntries(cacheFile).size());

        // 3. Subsequent Cloudflare HTTP 522 timeout falls back to valid local cache with clear notice.
        BrandCatalog.Snapshot cachedFallback = BrandCatalog.loadWithFetcher(cacheFile, false, forceNoCache -> {
            throw new IOException("下载失败（HTTP 522）");
        });
        assertFalse(cachedFallback.online());
        assertTrue(cachedFallback.failed());
        assertTrue(cachedFallback.fromCache());
        assertEquals(33, cachedFallback.entries().size());
        assertTrue(cachedFallback.notice().contains("当前显示本地缓存目录"));
        assertTrue(cachedFallback.notice().contains("HTTP 522"));

        // 4. Corrupt cache file is safely ignored instead of crashing fallback.
        Files.write(cacheFile.toPath(), "{broken-json".getBytes(StandardCharsets.UTF_8));
        assertTrue(BrandCatalog.readCachedEntries(cacheFile).isEmpty());
        BrandCatalog.Snapshot corruptFallback = BrandCatalog.loadWithFetcher(cacheFile, true, forceNoCache -> {
            throw new java.net.SocketTimeoutException("connect timed out");
        });
        assertFalse(corruptFallback.online());
        assertFalse(corruptFallback.fromCache());
        assertTrue(corruptFallback.entries().isEmpty());
    }

    @Test public void taskTrackerAllowsManualForceRefreshDuringHangingCatalogLoadButBlocksDuringPackTasks() {
        BrandResourceCenter.TaskTracker tracker = new BrandResourceCenter.TaskTracker();
        tracker.beginNewPageSession(true);

        // While initial auto-load is hanging on Cloudflare timeout (catalogLoading == true),
        // normal auto-refresh is suppressed, but manual force refresh remains enabled.
        assertFalse(tracker.canRefreshCatalog(true));
        assertTrue(tracker.canForceRefreshCatalog());

        // While a pack download or local .brandpack import task is running, force refresh is blocked.
        BrandResourceCenter.StartResult importTask = tracker.startTask(
                BrandResourceCenter.TaskKind.LOCAL_IMPORT, "", 0);
        assertEquals(BrandResourceCenter.StartStatus.STARTED, importTask.status());
        assertFalse(tracker.canForceRefreshCatalog());

        assertTrue(tracker.finishIfCurrent(importTask.task()));
        assertTrue(tracker.canForceRefreshCatalog());
    }
}
