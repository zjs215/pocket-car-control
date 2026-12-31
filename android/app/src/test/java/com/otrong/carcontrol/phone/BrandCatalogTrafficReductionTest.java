package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPOutputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Pure Java 8 regression tests for Hub #928 ESA traffic reduction:
 * <ul>
 *   <li>{@code BrandCatalog.fetch} gzip transport on {@code .json} catalog endpoints, HTTP
 *       {@code Content-Encoding: gzip} decompression, decompressed {@code maxBytes} bomb guard,
 *       and strict {@code Accept-Encoding: identity} binary protection for {@code .brandpack}
 *       and {@code .webp/.png} icons;</li>
 *   <li>{@code catalog.json} {@code ETag} persistence, {@code If-None-Match} HTTP 304 zero-body
 *       renewal, {@code 6h} local TTL short-circuit, and {@code forceRefresh} bypass;</li>
 *   <li>{@code BrandIcons} preview cache capacity ({@code >= MAX_BRANDS} to prevent 61-brand LRU
 *       thrashing), {@code BrandResourceCenter.download} preview/installed local deduplication,
 *       {@code BrandCenterUi} viewport-lazy preview loading, and {@code publish-cf-pages.ps1}
 *       {@code car.otrong.com/ocr/} mirror synchronization.</li>
 * </ul>
 */
public final class BrandCatalogTrafficReductionTest {

    @Test
    public void catalogFetchRequestsGzipDecompressesAndEnforcesMaxBytesOnUncompressedStream()
            throws Exception {
        byte[] plainJson = buildSyntheticCatalogJson(24).getBytes(StandardCharsets.UTF_8);
        byte[] gzippedJson = gzipBytes(plainJson);
        assertTrue("Gzipped catalog must be significantly smaller than plain JSON",
                gzippedJson.length < plainJson.length / 2);

        final AtomicReference<String> capturedAcceptEncoding = new AtomicReference<String>();
        final AtomicReference<String> capturedIfNoneMatch = new AtomicReference<String>();
        final AtomicReference<String> capturedCacheControl = new AtomicReference<String>();

        URL gzipCatalogUrl = mockHttpsOtrongUrl(
                "/brands/catalog.json",
                200,
                "gzip",
                "W/\"cat-etag-1\"",
                gzippedJson,
                gzippedJson.length,
                capturedAcceptEncoding,
                capturedIfNoneMatch,
                capturedCacheControl);

        BrandCatalog.ConditionalFetchResult res = BrandCatalog.fetchCatalogConditional(
                gzipCatalogUrl,
                BrandCatalog.MAX_BYTES,
                gzipCatalogUrl,
                () -> false,
                "W/\"prev-etag\"",
                false,
                null);
        assertEquals(200, res.statusCode());
        assertEquals("gzip", capturedAcceptEncoding.get());
        assertEquals("W/\"prev-etag\"", capturedIfNoneMatch.get());
        assertEquals("W/\"cat-etag-1\"", res.etag());
        assertArrayEquals(plainJson, res.body());
        assertEquals(24, BrandCatalog.parse(res.body()).size());

        // Stack-transparent decompression case: Content-Encoding already stripped (null) -> no double gunzip
        URL preDecodedUrl = mockHttpsOtrongUrl(
                "/brands/catalog.json",
                200,
                null,
                "\"plain-etag\"",
                plainJson,
                plainJson.length,
                capturedAcceptEncoding,
                capturedIfNoneMatch,
                capturedCacheControl);
        byte[] directBytes = BrandCatalog.fetch(preDecodedUrl, BrandCatalog.MAX_BYTES, preDecodedUrl);
        assertEquals("gzip", capturedAcceptEncoding.get());
        assertArrayEquals(plainJson, directBytes);

        // Gzip bomb guard: tiny compressed Content-Length (~300 B) expanding past maxBytes (4096 B) must abort!
        byte[] oversizedUncompressed = new byte[16 * 1024];
        for (int i = 0; i < oversizedUncompressed.length; i++) {
            oversizedUncompressed[i] = 'A';
        }
        byte[] compressedBomb = gzipBytes(oversizedUncompressed);
        assertTrue(compressedBomb.length < 512);

        URL bombUrl = mockHttpsOtrongUrl(
                "/brands/catalog.json",
                200,
                "gzip",
                "\"bomb\"",
                compressedBomb,
                compressedBomb.length,
                capturedAcceptEncoding,
                capturedIfNoneMatch,
                capturedCacheControl);
        try {
            BrandCatalog.fetch(bombUrl, 4096, bombUrl);
            fail("Expected IOException when decompressed gzip stream exceeds maxBytes");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("大小限制"));
        }
    }

    @Test
    public void binaryBrandPackAndIconFetchesForceIdentityAndNeverDecompressGzipMagicBytes()
            throws Exception {
        // Construct binary payload starting with GZIP magic header 0x1f 0x8b + arbitrary binary bytes
        byte[] trickyBinary = new byte[]{
                (byte) 0x1f, (byte) 0x8b, 0x08, 0x00, 0x52, 0x49, 0x46, 0x46, 0x57, 0x45, 0x42, 0x50
        };
        String[] binaryPaths = new String[]{
                "/brands/lixiang/v3/lixiang.brandpack",
                "/brands/lixiang/v3/icon.webp",
                "/brands/changan/v4/icon.png"
        };

        for (int i = 0; i < binaryPaths.length; i++) {
            String path = binaryPaths[i];
            final AtomicReference<String> capturedAcceptEncoding = new AtomicReference<String>();
            // Even if a broken proxy attached Content-Encoding: gzip to a binary path, shouldRequestGzip is false
            // so fetch() requests identity and returns raw bytes untouched.
            URL binaryUrl = mockHttpsOtrongUrl(
                    path,
                    200,
                    "gzip",
                    "\"bin-etag\"",
                    trickyBinary,
                    trickyBinary.length,
                    capturedAcceptEncoding,
                    new AtomicReference<String>(),
                    new AtomicReference<String>());
            assertFalse("Binary path must never request gzip: " + path,
                    BrandCatalog.shouldRequestGzip(binaryUrl));
            byte[] fetched = BrandCatalog.fetch(binaryUrl, BrandPackStore.MAX_BYTES, binaryUrl);
            assertEquals("identity", capturedAcceptEncoding.get());
            assertArrayEquals(trickyBinary, fetched);
        }
    }

    @Test
    public void catalogLoadPersistsEtagHonorsSixHourLocalTtlHandlesHttp304AndForceRefreshBypasses()
            throws Exception {
        assertEquals(6L * 60L * 60L * 1000L, BrandCatalog.CATALOG_TTL_MS);

        Path tempDir = Files.createTempDirectory("brand-catalog-ttl-etag-test");
        File cacheFile = tempDir.resolve("brand-catalog.json").toFile();

        final byte[] v1Bytes = buildSyntheticCatalogJson(3).getBytes(StandardCharsets.UTF_8);
        final byte[] v2Bytes = buildSyntheticCatalogJson(5).getBytes(StandardCharsets.UTF_8);
        final AtomicInteger networkCalls = new AtomicInteger(0);
        final AtomicReference<String> lastIfNoneMatch = new AtomicReference<String>("");
        final AtomicReference<Boolean> lastForceNoCache = new AtomicReference<Boolean>(Boolean.FALSE);

        long t0 = 1_767_140_000_000L;

        // 1. Cold start -> fetches HTTP 200, writes cacheFile + sidecar .meta.json (etag + verifiedAtMs)
        BrandCatalog.Snapshot first = BrandCatalog.loadWithConditionalFetcher(
                cacheFile,
                false,
                t0,
                new BrandCatalog.ConditionalCatalogFetcher() {
                    @Override
                    public BrandCatalog.ConditionalFetchResult fetch(String ifNoneMatch, boolean forceNoCache) {
                        networkCalls.incrementAndGet();
                        lastIfNoneMatch.set(ifNoneMatch);
                        lastForceNoCache.set(Boolean.valueOf(forceNoCache));
                        return new BrandCatalog.ConditionalFetchResult(200, v1Bytes, "W/\"etag-v1\"");
                    }
                });
        assertEquals(1, networkCalls.get());
        assertEquals("", lastIfNoneMatch.get());
        assertEquals(Boolean.FALSE, lastForceNoCache.get());
        assertTrue(first.online());
        assertFalse(first.fromCache());
        assertEquals(3, first.entries().size());
        assertEquals("W/\"etag-v1\"", BrandCatalog.readCacheMeta(cacheFile).etag());
        assertEquals(t0, BrandCatalog.readCacheMeta(cacheFile).verifiedAtMs());

        // 2. Within 6h TTL (t0 + 2h, forceRefresh=false) -> ZERO network calls!
        long t2h = t0 + 2L * 60L * 60L * 1000L;
        BrandCatalog.Snapshot ttlHit = BrandCatalog.loadWithConditionalFetcher(
                cacheFile,
                false,
                t2h,
                new BrandCatalog.ConditionalCatalogFetcher() {
                    @Override
                    public BrandCatalog.ConditionalFetchResult fetch(String ifNoneMatch, boolean forceNoCache) {
                        networkCalls.incrementAndGet();
                        throw new AssertionError("6h local TTL hit must not touch the network");
                    }
                });
        assertEquals(1, networkCalls.get());
        assertTrue(ttlHit.online());
        assertFalse(ttlHit.failed());
        assertTrue(ttlHit.fromCache());
        assertEquals(3, ttlHit.entries().size());
        assertEquals("", ttlHit.notice());

        // 3. Manual forceRefresh=true within 6h (t0 + 3h) -> bypasses TTL & omits If-None-Match
        long t3h = t0 + 3L * 60L * 60L * 1000L;
        BrandCatalog.Snapshot forced = BrandCatalog.loadWithConditionalFetcher(
                cacheFile,
                true,
                t3h,
                new BrandCatalog.ConditionalCatalogFetcher() {
                    @Override
                    public BrandCatalog.ConditionalFetchResult fetch(String ifNoneMatch, boolean forceNoCache) {
                        networkCalls.incrementAndGet();
                        lastIfNoneMatch.set(ifNoneMatch);
                        lastForceNoCache.set(Boolean.valueOf(forceNoCache));
                        return new BrandCatalog.ConditionalFetchResult(200, v2Bytes, "\"etag-v2\"");
                    }
                });
        assertEquals(2, networkCalls.get());
        assertEquals("", lastIfNoneMatch.get());
        assertEquals(Boolean.TRUE, lastForceNoCache.get());
        assertTrue(forced.online());
        assertFalse(forced.fromCache());
        assertEquals(5, forced.entries().size());
        assertEquals("\"etag-v2\"", BrandCatalog.readCacheMeta(cacheFile).etag());

        // 4. After 6h TTL expires (t3h + 6h + 1s, forceRefresh=false) -> sends If-None-Match: "etag-v2",
        //    receives HTTP 304 Not Modified (0 bytes), and renews 6h TTL!
        long tExpired = t3h + BrandCatalog.CATALOG_TTL_MS + 1000L;
        BrandCatalog.Snapshot notModified = BrandCatalog.loadWithConditionalFetcher(
                cacheFile,
                false,
                tExpired,
                new BrandCatalog.ConditionalCatalogFetcher() {
                    @Override
                    public BrandCatalog.ConditionalFetchResult fetch(String ifNoneMatch, boolean forceNoCache) {
                        networkCalls.incrementAndGet();
                        lastIfNoneMatch.set(ifNoneMatch);
                        lastForceNoCache.set(Boolean.valueOf(forceNoCache));
                        return new BrandCatalog.ConditionalFetchResult(304, new byte[0], "");
                    }
                });
        assertEquals(3, networkCalls.get());
        assertEquals("\"etag-v2\"", lastIfNoneMatch.get());
        assertEquals(Boolean.FALSE, lastForceNoCache.get());
        assertTrue(notModified.online());
        assertFalse(notModified.failed());
        assertTrue(notModified.fromCache());
        assertEquals(5, notModified.entries().size());
        assertEquals(tExpired, BrandCatalog.readCacheMeta(cacheFile).verifiedAtMs());
        assertEquals("\"etag-v2\"", BrandCatalog.readCacheMeta(cacheFile).etag());

        // Immediately 1 hour after 304 renewal -> TTL is fresh again, ZERO network calls!
        BrandCatalog.Snapshot post304TtlHit = BrandCatalog.loadWithConditionalFetcher(
                cacheFile,
                false,
                tExpired + 60L * 60L * 1000L,
                new BrandCatalog.ConditionalCatalogFetcher() {
                    @Override
                    public BrandCatalog.ConditionalFetchResult fetch(String ifNoneMatch, boolean forceNoCache) {
                        networkCalls.incrementAndGet();
                        throw new AssertionError("Renewed 6h TTL after 304 must not touch network");
                    }
                });
        assertEquals(3, networkCalls.get());
        assertTrue(post304TtlHit.online());
        assertEquals(5, post304TtlHit.entries().size());

        // 5. Network timeout after subsequent 6h expiry falls back to cached entries with offline notice
        long tLaterExpired = tExpired + BrandCatalog.CATALOG_TTL_MS + 5000L;
        BrandCatalog.Snapshot offlineFallback = BrandCatalog.loadWithConditionalFetcher(
                cacheFile,
                false,
                tLaterExpired,
                new BrandCatalog.ConditionalCatalogFetcher() {
                    @Override
                    public BrandCatalog.ConditionalFetchResult fetch(String ifNoneMatch, boolean forceNoCache)
                            throws IOException {
                        networkCalls.incrementAndGet();
                        throw new java.net.SocketTimeoutException("connect timed out");
                    }
                });
        assertEquals(4, networkCalls.get());
        assertFalse(offlineFallback.online());
        assertTrue(offlineFallback.failed());
        assertTrue(offlineFallback.fromCache());
        assertEquals(5, offlineFallback.entries().size());
        assertTrue(offlineFallback.notice().contains("当前显示本地缓存目录"));
    }

    @Test
    public void previewCacheCapacityPrevents61BrandThrashingAndDownloadDeduplicatesLocalBundles()
            throws Exception {
        // Must hold >= BrandCatalog.MAX_BRANDS (128) so 61+ online brands never thrash LRU cache on each open!
        assertTrue("PREVIEW_MAX_ENTRIES must be >= BrandCatalog.MAX_BRANDS (128)",
                BrandIcons.PREVIEW_MAX_ENTRIES >= BrandCatalog.MAX_BRANDS);
        assertTrue("PREVIEW_MAX_TOTAL_BYTES must be >= 4 MiB",
                BrandIcons.PREVIEW_MAX_TOTAL_BYTES >= 4 * 1024 * 1024);

        Path brandPacksDir = locateRepoFile("brand-packs").toPath();
        byte[] signedLixiang = Files.readAllBytes(brandPacksDir.resolve("lixiang-v3.brandpack"));
        BrandPack verifiedLixiang = BrandPackStore.verified(signedLixiang);
        byte[] lixiangIcon = Files.readAllBytes(brandPacksDir.resolve("assets/" + verifiedLixiang.icon().path()));

        BrandCatalog.Entry lixiangEntry = new BrandCatalog.Entry(
                "lixiang",
                verifiedLixiang.name(),
                verifiedLixiang.version(),
                verifiedLixiang.minPhoneVersionCode(),
                verifiedLixiang.officialVersionName(),
                verifiedLixiang.officialVersion(),
                "lixiang/v3/lixiang.brandpack",
                verifiedLixiang.icon().path(),
                BrandResourceCenter.deriveFeatures(verifiedLixiang),
                "试用",
                verifiedLixiang.packageName());

        Path previewDir = Files.createTempDirectory("brand-preview-dedup-test");
        Path iconsDir = Files.createTempDirectory("brand-icons-dedup-test");
        Path storeDir = Files.createTempDirectory("brand-store-dedup-test");
        BrandPackStore store = createMemoryBackedStore(storeDir.toFile());

        long nowMs = System.currentTimeMillis();
        File previewIconFile = BrandIcons.storePreview(
                previewDir.toFile(), lixiangEntry, signedLixiang, lixiangIcon, nowMs, BrandIcons::header);
        assertTrue(previewIconFile.isFile());

        // Create a catalogUrl whose URLStreamHandler fails if ANY HTTP connection is attempted!
        final AtomicInteger httpAttempts = new AtomicInteger(0);
        URL throwingCatalogUrl = new URL("https", "otrong.com", 443, "/brands/catalog.json",
                new URLStreamHandler() {
                    @Override
                    protected URLConnection openConnection(URL u) throws IOException {
                        httpAttempts.incrementAndGet();
                        throw new IOException("Unexpected network fetch for " + u);
                    }
                });

        // Case A: Preview bundle already cached & verified -> download() reuses local preview with ZERO HTTP requests!
        BrandResourceCenter.OnlinePrepared fromPreview = BrandResourceCenter.download(
                previewDir.toFile(),
                iconsDir.toFile(),
                throwingCatalogUrl,
                lixiangEntry,
                store,
                () -> false,
                BrandIcons::header);
        assertEquals(0, httpAttempts.get());
        assertFalse(fromPreview.prepared().alreadyInstalled());
        assertEquals("LIXIANG", fromPreview.prepared().pack().id());
        assertArrayEquals(lixiangIcon, fromPreview.iconBytes());

        // Commit pack + icon as installed, then wipe previewDir to prove installed-pack deduplication
        BrandPack committed = store.commit(fromPreview.prepared());
        BrandIcons.store(iconsDir.toFile(), committed, fromPreview.iconBytes(), BrandIcons::header);
        File[] previewFiles = previewDir.toFile().listFiles();
        if (previewFiles != null) {
            for (int i = 0; i < previewFiles.length; i++) {
                //noinspection ResultOfMethodCallIgnored
                previewFiles[i].delete();
            }
        }

        // Case B: Exact same version already installed -> download() short-circuits locally with ZERO HTTP requests!
        BrandResourceCenter.OnlinePrepared fromInstalled = BrandResourceCenter.download(
                previewDir.toFile(),
                iconsDir.toFile(),
                throwingCatalogUrl,
                lixiangEntry,
                store,
                () -> false,
                BrandIcons::header);
        assertEquals(0, httpAttempts.get());
        assertTrue(fromInstalled.prepared().alreadyInstalled());
        assertArrayEquals(lixiangIcon, fromInstalled.iconBytes());
    }

    @Test
    public void viewportLazyPreviewAndOcrCloudflareMirrorContractsStayEnforced() throws Exception {
        File uiFile = locateRepoFile("android/app/src/main/java/com/otrong/carcontrol/phone/BrandCenterUi.java");
        String uiSrc = new String(Files.readAllBytes(uiFile.toPath()), StandardCharsets.UTF_8);
        assertTrue("BrandCenterUi must defer preview logo fetches to visible viewport",
                uiSrc.contains("dispatchVisiblePreviewLogos()")
                        && uiSrc.contains("pendingPreviewSlots.add("));
        int fallbackCheckIdx = uiSrc.indexOf("Drawable fallback = officialIcon(pkg);");
        int pendingAddIdx = uiSrc.indexOf("pendingPreviewSlots.add(");
        assertTrue("Installed official App local icon must short-circuit before network preview queue",
                fallbackCheckIdx > 0 && pendingAddIdx > fallbackCheckIdx);

        File publishPs1 = locateRepoFile("scripts/publish-cf-pages.ps1");
        String psSrc = new String(Files.readAllBytes(publishPs1.toPath()), StandardCharsets.UTF_8);
        assertTrue("publish-cf-pages.ps1 must sync ocr/latest.json and .ocrpack into car.otrong.com bundle",
                psSrc.contains("$OcrSourceDir")
                        && psSrc.contains("\"$base/ocr/v$ocrVersion/$ocrPackName\"")
                        && psSrc.contains("/ocr/latest.json")
                        && psSrc.contains("/ocr/v:version/*.ocrpack"));

        File releaseCfYml = locateRepoFile(".github/workflows/release-cf.yml");
        String wfSrc = new String(Files.readAllBytes(releaseCfYml.toPath()), StandardCharsets.UTF_8);
        assertTrue("release-cf.yml must require OCR staging and sync ocr/latest.json",
                wfSrc.contains("OcrSourceDir = $ocrStageDir")
                        && wfSrc.contains("RequireOcr = $true")
                        && wfSrc.contains("artifacts/cf-pages/ocr/latest.json"));
    }

    private static String buildSyntheticCatalogJson(int brandCount) throws Exception {
        JSONArray brands = new JSONArray();
        for (int i = 1; i <= brandCount; i++) {
            String slug = "brand" + i;
            JSONObject item = new JSONObject()
                    .put("id", slug)
                    .put("name", "测试品牌" + i)
                    .put("version", 1)
                    .put("minPhoneVersionCode", 200)
                    .put("officialVersionName", "1.0." + i)
                    .put("officialVersion", 100 + i)
                    .put("package", slug + "/v1/" + slug + ".brandpack")
                    .put("icon", slug + "/v1/icon.webp")
                    .put("features", new JSONArray().put("车况").put("车锁"))
                    .put("status", "可用")
                    .put("androidPackage", "com.example." + slug);
            brands.put(item);
        }
        return new JSONObject()
                .put("schema", 1)
                .put("generatedAt", "2026-12-31T02:30:00Z")
                .put("brands", brands)
                .toString();
    }

    private static byte[] gzipBytes(byte[] raw) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        GZIPOutputStream gz = new GZIPOutputStream(out);
        try {
            gz.write(raw);
        } finally {
            gz.close();
        }
        return out.toByteArray();
    }

    private static URL mockHttpsOtrongUrl(
            final String path,
            final int statusCode,
            final String contentEncoding,
            final String etag,
            final byte[] responseBody,
            final long contentLength,
            final AtomicReference<String> capturedAcceptEncoding,
            final AtomicReference<String> capturedIfNoneMatch,
            final AtomicReference<String> capturedCacheControl) throws Exception {
        return new URL("https", "otrong.com", 443, path, new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL u) {
                return new HttpURLConnection(u) {
                    private final Map<String, String> reqHeaders = new HashMap<String, String>();

                    @Override
                    public void setRequestProperty(String key, String value) {
                        reqHeaders.put(key, value);
                    }

                    @Override
                    public String getRequestProperty(String key) {
                        return reqHeaders.get(key);
                    }

                    @Override
                    public void connect() {}

                    @Override
                    public int getResponseCode() {
                        capturedAcceptEncoding.set(reqHeaders.get("Accept-Encoding"));
                        capturedIfNoneMatch.set(reqHeaders.get("If-None-Match"));
                        capturedCacheControl.set(reqHeaders.get("Cache-Control"));
                        return statusCode;
                    }

                    @Override
                    public String getContentEncoding() {
                        return contentEncoding;
                    }

                    @Override
                    public String getHeaderField(String name) {
                        if ("ETag".equalsIgnoreCase(name)) return etag;
                        if ("Content-Encoding".equalsIgnoreCase(name)) return contentEncoding;
                        return null;
                    }

                    @Override
                    public long getContentLengthLong() {
                        return contentLength;
                    }

                    @Override
                    public InputStream getInputStream() {
                        return new ByteArrayInputStream(responseBody == null ? new byte[0] : responseBody);
                    }

                    @Override
                    public void disconnect() {}

                    @Override
                    public boolean usingProxy() {
                        return false;
                    }
                };
            }
        });
    }

    private static BrandPackStore createMemoryBackedStore(File dir) {
        final Map<File, byte[]> files = Collections.synchronizedMap(new HashMap<File, byte[]>());
        return new BrandPackStore(dir, new BrandPackStore.StoreIo() {
            @Override
            public byte[] read(File file) throws IOException {
                byte[] data = files.get(file);
                if (data != null) return data.clone();
                if (file.isFile()) return Files.readAllBytes(file.toPath());
                throw new IOException("Missing " + file);
            }

            @Override
            public void write(File file, byte[] bytes) throws IOException {
                files.put(file, bytes.clone());
                File parent = file.getParentFile();
                if (parent != null && !parent.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    parent.mkdirs();
                }
                Files.write(file.toPath(), bytes);
            }

            @Override
            public void warn(String message) {}
        });
    }

    private static File locateRepoFile(String relativeFromRepoRoot) {
        File[] candidates = new File[]{
                new File(relativeFromRepoRoot),
                new File("../" + relativeFromRepoRoot),
                new File("../../" + relativeFromRepoRoot)
        };
        for (int i = 0; i < candidates.length; i++) {
            if (candidates[i].exists()) return candidates[i];
        }
        throw new AssertionError("Cannot locate " + relativeFromRepoRoot + " from "
                + new File(".").getAbsolutePath());
    }
}
