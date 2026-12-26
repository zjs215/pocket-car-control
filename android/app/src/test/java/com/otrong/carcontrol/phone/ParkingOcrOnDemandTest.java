package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 纯 Java 8 单元测试（禁用 Java 9+ API 与 Robolectric）：
 * 覆盖按需离线 OCR 资源包清单解析、域名白名单、SHA-256 强校验、Android 14+ 只读 DEX/SO 加固、
 * Zip-Slip 越界拦截、缓存卸载清理与地库离线/404 降级文案。
 */
public class ParkingOcrOnDemandTest {

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void manifestParsingSelectsMatchingArm64AbiAndEnforcesTrustedHttpsHosts() throws Exception {
        String validSha = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90";
        JSONObject manifest = new JSONObject()
                .put("schema", 1)
                .put("engineId", "rapidocr-ncnn-zh")
                .put("version", "1.0.0")
                .put("minPhoneVersionCode", 242)
                .put("abi", "arm64-v8a")
                .put("size", 7864320L)
                .put("sha256", "sha256:" + validSha.toUpperCase())
                .put("downloadUrl", "https://car.otrong.com/ocr/v1.0.0/parking-ocr-arm64-v8a.ocrpack");

        ParkingOcrEngine.ManifestSpec spec = ParkingOcrEngine.parseManifest(
                manifest.toString(), new String[]{"arm64-v8a", "armeabi-v7a"}, 242);
        assertEquals("rapidocr-ncnn-zh", spec.engineId);
        assertEquals("1.0.0", spec.version);
        assertEquals("arm64-v8a", spec.abi);
        assertEquals(7864320L, spec.size);
        assertEquals(validSha, spec.sha256);
        assertEquals(ParkingOcrEngine.DEFAULT_ENTRY_CLASS, spec.entryClass);

        // 32-bit-only device rejects arm64-v8a pack with UNSUPPORTED_ABI
        try {
            ParkingOcrEngine.parseManifest(manifest.toString(), new String[]{"armeabi-v7a"}, 242);
            fail("Expected UNSUPPORTED_ABI for 32-bit-only device");
        } catch (ParkingOcrEngine.OcrEngineException expected) {
            assertEquals(ParkingOcrEngine.FailureKind.UNSUPPORTED_ABI, expected.kind);
        }

        // Older phone versionCode rejects pack requiring newer client
        try {
            ParkingOcrEngine.parseManifest(manifest.toString(), new String[]{"arm64-v8a"}, 241);
            fail("Expected PHONE_UPGRADE_REQUIRED");
        } catch (ParkingOcrEngine.OcrEngineException expected) {
            assertEquals(ParkingOcrEngine.FailureKind.PHONE_UPGRADE_REQUIRED, expected.kind);
        }

        // Oversized pack (>= 25 MiB Cloudflare Pages limit) must be rejected
        JSONObject oversized = new JSONObject(manifest.toString()).put("size", 25L * 1024L * 1024L);
        try {
            ParkingOcrEngine.parseManifest(oversized.toString(), new String[]{"arm64-v8a"}, 242);
            fail("Expected oversized pack to fail");
        } catch (ParkingOcrEngine.OcrEngineException expected) {
            assertEquals(ParkingOcrEngine.FailureKind.INTEGRITY_FAILED, expected.kind);
        }

        // Untrusted host or plain HTTP must be rejected
        for (String badUrl : new String[]{
                "http://car.otrong.com/ocr/v1.0.0/pack.ocrpack",
                "https://evil.example.com/ocr/pack.ocrpack",
                "https://car.otrong.com:8443/ocr/pack.ocrpack",
                "https://user:pass@car.otrong.com/ocr/pack.ocrpack"
        }) {
            JSONObject untrusted = new JSONObject(manifest.toString()).put("downloadUrl", badUrl);
            try {
                ParkingOcrEngine.parseManifest(untrusted.toString(), new String[]{"arm64-v8a"}, 242);
                fail("Expected untrusted URL rejection: " + badUrl);
            } catch (ParkingOcrEngine.OcrEngineException expected) {
                assertEquals(ParkingOcrEngine.FailureKind.INTEGRITY_FAILED, expected.kind);
            }
        }
    }

    @Test
    public void multiPackageManifestPicksCompatibleEntry() throws Exception {
        String sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        JSONArray packages = new JSONArray()
                .put(new JSONObject()
                        .put("engineId", "rapidocr-ncnn-zh")
                        .put("version", "2.0.0")
                        .put("minPhoneVersionCode", 999)
                        .put("abi", "arm64-v8a")
                        .put("size", 4096L)
                        .put("sha256", sha)
                        .put("downloadUrl", "https://car.otrong.com/ocr/v2.0.0/pack.ocrpack"))
                .put(new JSONObject()
                        .put("engineId", "rapidocr-ncnn-zh")
                        .put("version", "1.0.0")
                        .put("minPhoneVersionCode", 242)
                        .put("abi", "arm64-v8a")
                        .put("size", 4096L)
                        .put("sha256", sha)
                        .put("downloadUrl", "https://otrong.com/ocr/v1.0.0/pack.ocrpack"));
        JSONObject root = new JSONObject().put("schema", 1).put("packages", packages);

        ParkingOcrEngine.ManifestSpec selected = ParkingOcrEngine.parseManifest(
                root.toString(), new String[]{"arm64-v8a"}, 242);
        assertEquals("1.0.0", selected.version);
        assertEquals("https://otrong.com/ocr/v1.0.0/pack.ocrpack", selected.downloadUrl);
    }

    @Test
    public void installVerifiesSha256HardensReadOnlyDexAndDetectsPostInstallTampering() throws Exception {
        File rootDir = temp.newFolder("parking-ocr-root");
        File archive = new File(temp.getRoot(), "sample.ocrpack");

        Map<String, byte[]> entries = new LinkedHashMap<String, byte[]>();
        entries.put("classes.dex", fakePayload("DEX_BYTECODE_STUB_", 120));
        entries.put("lib/arm64-v8a/librapidocr.so", fakePayload("ELF_ARM64_SO_", 200));
        entries.put("models/ch_PP-OCRv4_det.param", fakePayload("NCNN_DET_MODEL_", 150));
        writeZip(archive, entries);

        String actualSha = ParkingOcrEngine.sha256Hex(archive);
        ParkingOcrEngine.ManifestSpec validSpec = new ParkingOcrEngine.ManifestSpec(
                "rapidocr-ncnn-zh",
                "1.0.0",
                242,
                "arm64-v8a",
                archive.length(),
                actualSha,
                "https://car.otrong.com/ocr/v1.0.0/sample.ocrpack",
                ParkingOcrEngine.DEFAULT_ENTRY_CLASS);

        // Wrong SHA-256 must fail and leave no installed state
        ParkingOcrEngine.ManifestSpec wrongShaSpec = new ParkingOcrEngine.ManifestSpec(
                "rapidocr-ncnn-zh",
                "1.0.0",
                242,
                "arm64-v8a",
                archive.length(),
                "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff",
                "https://car.otrong.com/ocr/v1.0.0/sample.ocrpack",
                ParkingOcrEngine.DEFAULT_ENTRY_CLASS);
        try {
            ParkingOcrEngine.installVerifiedPack(rootDir, wrongShaSpec, archive);
            fail("Expected SHA-256 mismatch to be rejected");
        } catch (ParkingOcrEngine.OcrEngineException expected) {
            assertEquals(ParkingOcrEngine.FailureKind.INTEGRITY_FAILED, expected.kind);
        }
        assertNull(ParkingOcrEngine.readInstalled(rootDir));

        // Matching SHA-256 installs cleanly and marks classes.dex & .so read-only (Android 14+ targetSdk 35 W^X)
        ParkingOcrEngine.InstalledPack installed =
                ParkingOcrEngine.installVerifiedPack(rootDir, validSpec, archive);
        assertNotNull(installed);
        assertEquals("1.0.0", installed.version);
        assertTrue(installed.dexFile().isFile());
        assertFalse("classes.dex must be read-only for Android 14+ DexClassLoader",
                installed.dexFile().canWrite());
        File soFile = new File(installed.nativeLibDir(), "librapidocr.so");
        assertTrue(soFile.isFile());
        assertFalse("native .so must be hardened read-only", soFile.canWrite());
        assertTrue(new File(installed.modelsDir(), "ch_PP-OCRv4_det.param").isFile());

        // Post-install tampering of native .so or classes.dex invalidates readInstalled()
        soFile.setWritable(true);
        FileOutputStream corrupt = new FileOutputStream(soFile);
        try {
            corrupt.write("TAMPERED".getBytes(StandardCharsets.UTF_8));
        } finally {
            corrupt.close();
        }
        assertNull("Tampered native library must fail integrity re-verification",
                ParkingOcrEngine.readInstalled(rootDir));

        // Re-install and test cache cleanup
        ParkingOcrEngine.InstalledPack reinstalled =
                ParkingOcrEngine.installVerifiedPack(rootDir, validSpec, archive);
        assertNotNull(reinstalled);
        assertTrue(reinstalled.installedBytes > 0L);

        long freed = ParkingOcrEngine.clearCache(rootDir);
        assertTrue("clearCache should report freed bytes", freed >= reinstalled.installedBytes);
        assertFalse(rootDir.exists());
        assertNull(ParkingOcrEngine.readInstalled(rootDir));
    }

    @Test
    public void installBlocksZipSlipTraversalAndMissingClassesDex() throws Exception {
        File rootDir = temp.newFolder("zip-slip-root");
        File escapeTarget = new File(rootDir.getParentFile(), "escaped.txt");
        if (escapeTarget.exists()) escapeTarget.delete();

        File maliciousZip = new File(temp.getRoot(), "zipslip.ocrpack");
        Map<String, byte[]> badEntries = new LinkedHashMap<String, byte[]>();
        badEntries.put("classes.dex", fakePayload("DEX_", 300));
        badEntries.put("../escaped.txt", "evil".getBytes(StandardCharsets.UTF_8));
        writeZip(maliciousZip, badEntries);

        ParkingOcrEngine.ManifestSpec badSpec = new ParkingOcrEngine.ManifestSpec(
                "rapidocr-ncnn-zh",
                "1.0.0",
                242,
                "arm64-v8a",
                maliciousZip.length(),
                ParkingOcrEngine.sha256Hex(maliciousZip),
                "https://car.otrong.com/ocr/v1.0.0/zipslip.ocrpack",
                ParkingOcrEngine.DEFAULT_ENTRY_CLASS);
        try {
            ParkingOcrEngine.installVerifiedPack(rootDir, badSpec, maliciousZip);
            fail("Expected Zip-Slip entry to be rejected");
        } catch (ParkingOcrEngine.OcrEngineException expected) {
            assertEquals(ParkingOcrEngine.FailureKind.INTEGRITY_FAILED, expected.kind);
        }
        assertFalse(escapeTarget.exists());
        assertNull(ParkingOcrEngine.readInstalled(rootDir));

        // Pack without classes.dex must also be rejected
        File noDexZip = new File(temp.getRoot(), "nodex.ocrpack");
        Map<String, byte[]> modelOnly = new LinkedHashMap<String, byte[]>();
        modelOnly.put("models/only.bin", fakePayload("MODEL_ONLY_", 200));
        writeZip(noDexZip, modelOnly);

        ParkingOcrEngine.ManifestSpec noDexSpec = new ParkingOcrEngine.ManifestSpec(
                "rapidocr-ncnn-zh",
                "1.0.0",
                242,
                "arm64-v8a",
                noDexZip.length(),
                ParkingOcrEngine.sha256Hex(noDexZip),
                "https://car.otrong.com/ocr/v1.0.0/nodex.ocrpack",
                ParkingOcrEngine.DEFAULT_ENTRY_CLASS);
        try {
            ParkingOcrEngine.installVerifiedPack(rootDir, noDexSpec, noDexZip);
            fail("Expected pack missing classes.dex to be rejected");
        } catch (ParkingOcrEngine.OcrEngineException expected) {
            assertEquals(ParkingOcrEngine.FailureKind.INTEGRITY_FAILED, expected.kind);
        }
    }

    @Test
    public void failureClassificationProvidesGarageFriendlyGuidance() {
        assertEquals(ParkingOcrEngine.FailureKind.OFFLINE_OR_TIMEOUT,
                ParkingOcrEngine.classifyFailure(new UnknownHostException("car.otrong.com")));
        assertEquals(ParkingOcrEngine.FailureKind.OFFLINE_OR_TIMEOUT,
                ParkingOcrEngine.classifyFailure(new SocketTimeoutException("Read timed out")));
        assertTrue(ParkingOcrEngine.describeFailure(new UnknownHostException("car.otrong.com"))
                .contains("地库信号较弱"));

        IOException notPublished = new IOException("下载服务器返回 HTTP 404");
        assertEquals(ParkingOcrEngine.FailureKind.NOT_PUBLISHED_YET,
                ParkingOcrEngine.classifyFailure(notPublished));
        assertTrue(ParkingOcrEngine.describeFailure(notPublished).contains("准备上架"));

        ParkingOcrEngine.OcrEngineException cancelled = new ParkingOcrEngine.OcrEngineException(
                ParkingOcrEngine.FailureKind.CANCELLED, "");
        assertTrue(ParkingOcrEngine.describeFailure(cancelled).contains("已取消下载"));
        assertEquals("7.5 MB", ParkingOcrEngine.formatSizeMb((long) (7.5 * 1024 * 1024)));
    }

    private static byte[] fakePayload(String prefix, int repeats) {
        StringBuilder sb = new StringBuilder(prefix.length() * repeats);
        for (int i = 0; i < repeats; i++) {
            sb.append(prefix);
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void writeZip(File out, Map<String, byte[]> entries) throws IOException {
        ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(out));
        try {
            for (Map.Entry<String, byte[]> item : entries.entrySet()) {
                ZipEntry entry = new ZipEntry(item.getKey());
                zip.putNextEntry(entry);
                zip.write(item.getValue());
                zip.closeEntry();
            }
        } finally {
            zip.close();
        }
    }
}
