package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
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
 * 覆盖按需离线 OCR 资源包在线清单解析、夸克网盘本地 .ocrpack 手动导入离线 ECDSA 公钥验签、
 * SHA-256 强校验、Android 14+ 只读 DEX/SO 加固、Zip-Slip 越界拦截、
 * 旧版 current/ 单槽位自动迁移及多版本 .ocrpack 并存/切换/单版删除/一键清理。
 */
public class ParkingOcrOnDemandTest {

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void officialPinnedPublicKeyMatchesUnifiedBrandPackSigningKeyId() {
        assertEquals(Collections.singletonList("50d365f3cdc03364"),
                ParkingOcrEngine.officialTrustedKeyIds());
    }

    @Test
    public void localManualImportVerifiesEcdsaSignatureAndRejectsUnsignedOrTamperedPacks() throws Exception {
        KeyPairGenerator keyGen = KeyPairGenerator.getInstance("EC");
        keyGen.initialize(256);
        KeyPair trustedPair = keyGen.generateKeyPair();
        String trustedKid = ParkingOcrEngine.keyIdFromSpkiDer(trustedPair.getPublic().getEncoded());
        Map<String, PublicKey> trustedMap = Collections.singletonMap(trustedKid, trustedPair.getPublic());

        KeyPair attackerPair = keyGen.generateKeyPair();
        String attackerKid = ParkingOcrEngine.keyIdFromSpkiDer(attackerPair.getPublic().getEncoded());

        byte[] dexBytes = fakePayload("DEX_BYTECODE_STUB_", 120);
        byte[] soBytes = fakePayload("ELF_ARM64_SO_", 200);
        byte[] modelBytes = fakePayload("NCNN_DET_MODEL_", 150);

        String dexSha = ParkingOcrEngine.sha256Hex(dexBytes);
        String nativeSha = ParkingOcrEngine.sha256Hex(
                ("libparking_rapidocr.so:" + ParkingOcrEngine.sha256Hex(soBytes) + "\n")
                        .getBytes(StandardCharsets.UTF_8));
        String modelsSha = ParkingOcrEngine.sha256Hex(
                ("ch_PP-OCRv3_det_infer.param:" + ParkingOcrEngine.sha256Hex(modelBytes) + "\n")
                        .getBytes(StandardCharsets.UTF_8));

        JSONObject signedPayload = new JSONObject()
                .put("schema", 1)
                .put("type", ParkingOcrEngine.SIGNED_PACK_TYPE)
                .put("engineId", "rapidocr-ncnn-zh")
                .put("version", "1.0.0")
                .put("minPhoneVersionCode", 242)
                .put("abi", "arm64-v8a")
                .put("entryClass", ParkingOcrEngine.DEFAULT_ENTRY_CLASS)
                .put("dexSha256", dexSha)
                .put("nativeSha256", nativeSha)
                .put("modelsSha256", modelsSha);

        byte[] validSigEnvelope = signEnvelope(trustedKid, trustedPair.getPrivate(), signedPayload);

        // 1. Valid ECDSA-signed .ocrpack imports cleanly from local stream (Quark Netdisk SAF flow)
        File rootDir = temp.newFolder("local-import-root");
        Map<String, byte[]> validZipEntries = new LinkedHashMap<String, byte[]>();
        validZipEntries.put(ParkingOcrEngine.FILE_SIGNED_MANIFEST, validSigEnvelope);
        validZipEntries.put("classes.dex", dexBytes);
        validZipEntries.put("lib/arm64-v8a/libparking_rapidocr.so", soBytes);
        validZipEntries.put("models/ch_PP-OCRv3_det_infer.param", modelBytes);
        byte[] validPackBytes = buildZipBytes(validZipEntries);

        ParkingOcrEngine.InstalledPack imported = ParkingOcrEngine.installLocalSignedPack(
                rootDir,
                new ByteArrayInputStream(validPackBytes),
                new String[]{"arm64-v8a"},
                242,
                trustedMap);
        assertNotNull(imported);
        assertEquals("1.0.0", imported.version);
        assertFalse("classes.dex must be hardened read-only", imported.dexFile().canWrite());
        assertFalse("native .so must be hardened read-only",
                new File(imported.nativeLibDir(), "libparking_rapidocr.so").canWrite());
        assertNotNull(ParkingOcrEngine.readInstalled(rootDir));

        // 2. Unsigned pack (missing ocr-manifest.sig) MUST be rejected during local manual import
        File unsignedRoot = temp.newFolder("unsigned-import-root");
        Map<String, byte[]> unsignedEntries = new LinkedHashMap<String, byte[]>(validZipEntries);
        unsignedEntries.remove(ParkingOcrEngine.FILE_SIGNED_MANIFEST);
        try {
            ParkingOcrEngine.installLocalSignedPack(
                    unsignedRoot,
                    new ByteArrayInputStream(buildZipBytes(unsignedEntries)),
                    new String[]{"arm64-v8a"},
                    242,
                    trustedMap);
            fail("Unsigned local .ocrpack must be rejected");
        } catch (ParkingOcrEngine.OcrEngineException expected) {
            assertEquals(ParkingOcrEngine.FailureKind.SIGNATURE_INVALID, expected.kind);
        }
        assertNull(ParkingOcrEngine.readInstalled(unsignedRoot));

        // 3. Attacker-signed pack MUST be rejected
        Map<String, byte[]> attackerEntries = new LinkedHashMap<String, byte[]>(validZipEntries);
        attackerEntries.put(
                ParkingOcrEngine.FILE_SIGNED_MANIFEST,
                signEnvelope(attackerKid, attackerPair.getPrivate(), signedPayload));
        try {
            ParkingOcrEngine.installLocalSignedPack(
                    unsignedRoot,
                    new ByteArrayInputStream(buildZipBytes(attackerEntries)),
                    new String[]{"arm64-v8a"},
                    242,
                    trustedMap);
            fail("Attacker-signed .ocrpack must be rejected");
        } catch (ParkingOcrEngine.OcrEngineException expected) {
            assertEquals(ParkingOcrEngine.FailureKind.SIGNATURE_INVALID, expected.kind);
        }

        // 4. Domain separation: a signed .brandpack payload (wrong type) MUST be rejected
        JSONObject brandLikePayload = new JSONObject(signedPayload.toString()).put("type", "brand-pack");
        Map<String, byte[]> wrongTypeEntries = new LinkedHashMap<String, byte[]>(validZipEntries);
        wrongTypeEntries.put(
                ParkingOcrEngine.FILE_SIGNED_MANIFEST,
                signEnvelope(trustedKid, trustedPair.getPrivate(), brandLikePayload));
        try {
            ParkingOcrEngine.installLocalSignedPack(
                    unsignedRoot,
                    new ByteArrayInputStream(buildZipBytes(wrongTypeEntries)),
                    new String[]{"arm64-v8a"},
                    242,
                    trustedMap);
            fail("Non-parking-ocr-pack envelope must be rejected");
        } catch (ParkingOcrEngine.OcrEngineException expected) {
            assertEquals(ParkingOcrEngine.FailureKind.SIGNATURE_INVALID, expected.kind);
        }

        // 5. Tampered model or DEX inside an otherwise validly signed pack MUST be rejected
        Map<String, byte[]> tamperedModelEntries = new LinkedHashMap<String, byte[]>(validZipEntries);
        tamperedModelEntries.put("models/ch_PP-OCRv3_det_infer.param", fakePayload("TAMPERED_MODEL_", 150));
        try {
            ParkingOcrEngine.installLocalSignedPack(
                    unsignedRoot,
                    new ByteArrayInputStream(buildZipBytes(tamperedModelEntries)),
                    new String[]{"arm64-v8a"},
                    242,
                    trustedMap);
            fail("Tampered model inside signed .ocrpack must be rejected");
        } catch (ParkingOcrEngine.OcrEngineException expected) {
            assertEquals(ParkingOcrEngine.FailureKind.SIGNATURE_INVALID, expected.kind);
        }

        // 6. Unauthorized extra file path inside signed pack MUST be rejected
        Map<String, byte[]> extraFileEntries = new LinkedHashMap<String, byte[]>(validZipEntries);
        extraFileEntries.put("unexpected/evil.sh", fakePayload("EXTRA_", 20));
        try {
            ParkingOcrEngine.installLocalSignedPack(
                    unsignedRoot,
                    new ByteArrayInputStream(buildZipBytes(extraFileEntries)),
                    new String[]{"arm64-v8a"},
                    242,
                    trustedMap);
            fail("Unauthorized file path inside .ocrpack must be rejected");
        } catch (ParkingOcrEngine.OcrEngineException expected) {
            assertEquals(ParkingOcrEngine.FailureKind.INTEGRITY_FAILED, expected.kind);
        }
    }

    @Test
    public void legacySingleSlotCurrentDirectoryMigratesAutomaticallyToMultiVersionLayout() throws Exception {
        File rootDir = temp.newFolder("legacy-migration-root");
        File legacyCurrent = new File(rootDir, "current");
        File legacyLibDir = new File(new File(legacyCurrent, "lib"), "arm64-v8a");
        File legacyModelsDir = new File(legacyCurrent, "models");
        assertTrue(legacyLibDir.mkdirs());
        assertTrue(legacyModelsDir.mkdirs());

        byte[] dexBytes = fakePayload("LEGACY_DEX_", 80);
        byte[] soBytes = fakePayload("LEGACY_SO_", 120);
        byte[] modelBytes = fakePayload("LEGACY_MODEL_", 100);

        File dexFile = new File(legacyCurrent, "classes.dex");
        File soFile = new File(legacyLibDir, "libparking_rapidocr.so");
        File modelFile = new File(legacyModelsDir, "ch_PP-OCRv3_det_infer.param");
        writeBytes(dexFile, dexBytes);
        writeBytes(soFile, soBytes);
        writeBytes(modelFile, modelBytes);

        JSONObject legacyMeta = new JSONObject()
                .put("schema", 1)
                .put("engineId", "rapidocr-ncnn-zh")
                .put("version", "1.0.0")
                .put("abi", "arm64-v8a")
                .put("packSha256", ParkingOcrEngine.sha256Hex(fakePayload("LEGACY_ARCHIVE_", 10)))
                .put("dexSha256", ParkingOcrEngine.sha256Hex(dexFile))
                .put("nativeSha256", ParkingOcrEngine.computeTreeManifestSha256(legacyLibDir))
                .put("modelsSha256", ParkingOcrEngine.computeTreeManifestSha256(legacyModelsDir))
                .put("entryClass", ParkingOcrEngine.DEFAULT_ENTRY_CLASS)
                .put("installedAtMs", 1700000000000L);
        writeBytes(new File(legacyCurrent, "installed.json"),
                legacyMeta.toString().getBytes(StandardCharsets.UTF_8));

        ParkingOcrEngine.InstalledPack migrated = ParkingOcrEngine.readInstalled(rootDir);
        assertNotNull("Legacy current/ pack should migrate seamlessly", migrated);
        assertEquals("rapidocr-ncnn-zh", migrated.engineId);
        assertEquals("1.0.0", migrated.version);
        assertFalse("Legacy current/ directory must be moved away after migration", legacyCurrent.exists());
        assertTrue("Migrated slot directory must exist under packages/<engineId>/<version>",
                ParkingOcrEngine.slotDir(rootDir, "rapidocr-ncnn-zh", "1.0.0").isDirectory());
        assertTrue("active.json pointer must be written on migration",
                new File(rootDir, "active.json").isFile());

        // Installing a new version after migration preserves 1.0.0 side-by-side
        KeyPairGenerator keyGen = KeyPairGenerator.getInstance("EC");
        keyGen.initialize(256);
        KeyPair trustedPair = keyGen.generateKeyPair();
        String trustedKid = ParkingOcrEngine.keyIdFromSpkiDer(trustedPair.getPublic().getEncoded());
        Map<String, PublicKey> trustedMap = Collections.singletonMap(trustedKid, trustedPair.getPublic());

        byte[] v110Pack = buildSignedPackBytes(
                trustedKid, trustedPair.getPrivate(), "rapidocr-ncnn-zh", "1.1.0", "V110_");
        ParkingOcrEngine.InstalledPack v110 = ParkingOcrEngine.installLocalSignedPack(
                rootDir,
                new ByteArrayInputStream(v110Pack),
                new String[]{"arm64-v8a"},
                242,
                trustedMap);
        assertEquals("1.1.0", v110.version);

        List<ParkingOcrEngine.InstalledPack> all = ParkingOcrEngine.listInstalled(rootDir);
        assertEquals(2, all.size());
        assertEquals("1.1.0", all.get(0).version);
        assertEquals("1.0.0", all.get(1).version);
    }

    @Test
    public void multiVersionCoexistenceSupportsSwitchingSingleDeleteFallbackAndTotalClear() throws Exception {
        KeyPairGenerator keyGen = KeyPairGenerator.getInstance("EC");
        keyGen.initialize(256);
        KeyPair trustedPair = keyGen.generateKeyPair();
        String trustedKid = ParkingOcrEngine.keyIdFromSpkiDer(trustedPair.getPublic().getEncoded());
        Map<String, PublicKey> trustedMap = Collections.singletonMap(trustedKid, trustedPair.getPublic());

        File rootDir = temp.newFolder("multi-version-root");

        for (String ver : new String[]{"1.0.0", "1.2.0", "1.10.0"}) {
            byte[] packBytes = buildSignedPackBytes(
                    trustedKid, trustedPair.getPrivate(), "rapidocr-ncnn-zh", ver, "VER_" + ver + "_");
            ParkingOcrEngine.InstalledPack installed = ParkingOcrEngine.installLocalSignedPack(
                    rootDir,
                    new ByteArrayInputStream(packBytes),
                    new String[]{"arm64-v8a"},
                    242,
                    trustedMap);
            assertEquals(ver, installed.version);
        }

        // Semantic version descending order: 1.10.0 > 1.2.0 > 1.0.0
        var inventory = ParkingOcrEngine.inventory(rootDir);
        List<ParkingOcrEngine.InstalledPack> installedList = inventory.packs();
        assertTrue(inventory.active() == installedList.get(0));
        assertEquals(3, installedList.size());
        assertEquals("1.10.0", installedList.get(0).version);
        assertEquals("1.2.0", installedList.get(1).version);
        assertEquals("1.0.0", installedList.get(2).version);
        assertEquals("1.10.0", ParkingOcrEngine.readInstalled(rootDir).version);

        long expectedTotal = installedList.get(0).installedBytes
                + installedList.get(1).installedBytes
                + installedList.get(2).installedBytes;
        assertEquals(expectedTotal, ParkingOcrEngine.totalInstalledBytes(installedList));

        // Switch active version back to 1.0.0 while keeping 1.10.0 and 1.2.0 installed
        ParkingOcrEngine.InstalledPack switched =
                ParkingOcrEngine.setActiveVersion(rootDir, "rapidocr-ncnn-zh", "1.0.0");
        assertEquals("1.0.0", switched.version);
        assertEquals("1.0.0", ParkingOcrEngine.readInstalled(rootDir).version);
        assertEquals(3, ParkingOcrEngine.listInstalled(rootDir).size());
        var selected = ParkingOcrEngine.inventory(rootDir);
        assertTrue(selected.active() == selected.packs().get(2));

        // Delete non-active version 1.2.0 -> active remains 1.0.0
        long freedMiddle = ParkingOcrEngine.deleteVersion(rootDir, "rapidocr-ncnn-zh", "1.2.0");
        assertTrue(freedMiddle > 0L);
        assertEquals("1.0.0", ParkingOcrEngine.readInstalled(rootDir).version);
        assertEquals(2, ParkingOcrEngine.listInstalled(rootDir).size());

        // Switch active to 1.10.0, then delete active 1.10.0 -> auto-fallback to 1.0.0
        ParkingOcrEngine.setActiveVersion(rootDir, "rapidocr-ncnn-zh", "1.10.0");
        assertEquals("1.10.0", ParkingOcrEngine.readInstalled(rootDir).version);
        long freedActive = ParkingOcrEngine.deleteVersion(rootDir, "rapidocr-ncnn-zh", "1.10.0");
        assertTrue(freedActive > 0L);
        ParkingOcrEngine.InstalledPack autoFallback = ParkingOcrEngine.readInstalled(rootDir);
        assertNotNull("Deleting active version must auto-fallback to remaining version", autoFallback);
        assertEquals("1.0.0", autoFallback.version);
        assertEquals(1, ParkingOcrEngine.listInstalled(rootDir).size());

        // Reject switching to a non-existent version while preserving current active version
        try {
            ParkingOcrEngine.setActiveVersion(rootDir, "rapidocr-ncnn-zh", "9.9.9");
            fail("Switching to missing version must fail");
        } catch (ParkingOcrEngine.OcrEngineException expected) {
            assertEquals(ParkingOcrEngine.FailureKind.INTEGRITY_FAILED, expected.kind);
        }
        assertEquals("1.0.0", ParkingOcrEngine.readInstalled(rootDir).version);

        // Delete final remaining version -> clean empty state
        long freedLast = ParkingOcrEngine.deleteVersion(rootDir, "rapidocr-ncnn-zh", "1.0.0");
        assertTrue(freedLast > 0L);
        assertTrue(ParkingOcrEngine.listInstalled(rootDir).isEmpty());
        assertNull(ParkingOcrEngine.readInstalled(rootDir));
        assertFalse(new File(rootDir, "active.json").exists());
    }

    @Test public void inventoryDoesNotReplaceAnExistingCorruptActiveSlot() throws Exception {
        KeyPairGenerator keyGen = KeyPairGenerator.getInstance("EC");
        keyGen.initialize(256);
        KeyPair pair = keyGen.generateKeyPair();
        String kid = ParkingOcrEngine.keyIdFromSpkiDer(pair.getPublic().getEncoded());
        File root = temp.newFolder("inventory");
        assertTrue(ParkingOcrEngine.inventory(root).packs().isEmpty());
        for (String version : new String[]{"1.0.0", "2.0.0"}) {
            byte[] bytes = buildSignedPackBytes(kid, pair.getPrivate(), "rapidocr-ncnn-zh", version, version);
            ParkingOcrEngine.installLocalSignedPack(root, new ByteArrayInputStream(bytes),
                    new String[]{"arm64-v8a"}, 242, Collections.singletonMap(kid, pair.getPublic()));
        }
        var initial = ParkingOcrEngine.inventory(root);
        File dex = initial.active().dexFile();
        assertTrue(dex.setWritable(true));
        try (FileOutputStream out = new FileOutputStream(dex)) {
            out.write(0);
        }
        var damaged = ParkingOcrEngine.inventory(root);
        assertEquals(1, damaged.packs().size());
        assertNull(damaged.active());
        assertNull(ParkingOcrEngine.readInstalled(root));
        File slot = ParkingOcrEngine.slotDir(root, "rapidocr-ncnn-zh", "2.0.0");
        assertTrue(slot.renameTo(new File(root, "moved")));
        assertEquals("1.0.0", ParkingOcrEngine.inventory(root).active().version);
        assertEquals("1.0.0", ParkingOcrEngine.readInstalled(root).version);
    }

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

        try {
            ParkingOcrEngine.parseManifest(manifest.toString(), new String[]{"armeabi-v7a"}, 242);
            fail("Expected UNSUPPORTED_ABI for 32-bit-only device");
        } catch (ParkingOcrEngine.OcrEngineException expected) {
            assertEquals(ParkingOcrEngine.FailureKind.UNSUPPORTED_ABI, expected.kind);
        }

        try {
            ParkingOcrEngine.parseManifest(manifest.toString(), new String[]{"arm64-v8a"}, 241);
            fail("Expected PHONE_UPGRADE_REQUIRED");
        } catch (ParkingOcrEngine.OcrEngineException expected) {
            assertEquals(ParkingOcrEngine.FailureKind.PHONE_UPGRADE_REQUIRED, expected.kind);
        }

        JSONObject oversized = new JSONObject(manifest.toString()).put("size", 25L * 1024L * 1024L);
        try {
            ParkingOcrEngine.parseManifest(oversized.toString(), new String[]{"arm64-v8a"}, 242);
            fail("Expected oversized pack to fail");
        } catch (ParkingOcrEngine.OcrEngineException expected) {
            assertEquals(ParkingOcrEngine.FailureKind.INTEGRITY_FAILED, expected.kind);
        }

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
        entries.put("lib/arm64-v8a/libparking_rapidocr.so", fakePayload("ELF_ARM64_SO_", 200));
        entries.put("models/ch_PP-OCRv3_det_infer.param", fakePayload("NCNN_DET_MODEL_", 150));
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

        ParkingOcrEngine.InstalledPack installed =
                ParkingOcrEngine.installVerifiedPack(rootDir, validSpec, archive);
        assertNotNull(installed);
        assertEquals("1.0.0", installed.version);
        assertTrue(installed.dexFile().isFile());
        assertFalse("classes.dex must be read-only for Android 14+ DexClassLoader",
                installed.dexFile().canWrite());
        File soFile = new File(installed.nativeLibDir(), "libparking_rapidocr.so");
        assertTrue(soFile.isFile());
        assertFalse("native .so must be hardened read-only", soFile.canWrite());
        assertTrue(new File(installed.modelsDir(), "ch_PP-OCRv3_det_infer.param").isFile());

        soFile.setWritable(true);
        FileOutputStream corrupt = new FileOutputStream(soFile);
        try {
            corrupt.write("TAMPERED".getBytes(StandardCharsets.UTF_8));
        } finally {
            corrupt.close();
        }
        assertNull(ParkingOcrEngine.inventory(rootDir).active());
        assertNull("Tampered native library must fail integrity re-verification",
                ParkingOcrEngine.readInstalled(rootDir));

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
    public void failureClassificationProvidesGarageAndQuarkImportGuidance() {
        assertEquals(ParkingOcrEngine.FailureKind.OFFLINE_OR_TIMEOUT,
                ParkingOcrEngine.classifyFailure(new UnknownHostException("car.otrong.com")));
        assertEquals(ParkingOcrEngine.FailureKind.OFFLINE_OR_TIMEOUT,
                ParkingOcrEngine.classifyFailure(new SocketTimeoutException("Read timed out")));
        assertTrue(ParkingOcrEngine.describeFailure(new UnknownHostException("car.otrong.com"))
                .contains(".ocrpack"));

        IOException notPublished = new IOException("下载服务器返回 HTTP 404");
        assertEquals(ParkingOcrEngine.FailureKind.NOT_PUBLISHED_YET,
                ParkingOcrEngine.classifyFailure(notPublished));
        assertTrue(ParkingOcrEngine.describeFailure(notPublished).contains("夸克网盘"));

        ParkingOcrEngine.OcrEngineException cancelled = new ParkingOcrEngine.OcrEngineException(
                ParkingOcrEngine.FailureKind.CANCELLED, "");
        assertTrue(ParkingOcrEngine.describeFailure(cancelled).contains("已取消下载"));
        assertEquals("7.5 MB", ParkingOcrEngine.formatSizeMb((long) (7.5 * 1024 * 1024)));
    }

    private static byte[] buildSignedPackBytes(String kid,
                                               PrivateKey privateKey,
                                               String engineId,
                                               String version,
                                               String seedPrefix) throws Exception {
        byte[] dexBytes = fakePayload(seedPrefix + "DEX_", 110);
        byte[] soBytes = fakePayload(seedPrefix + "SO_", 180);
        byte[] modelBytes = fakePayload(seedPrefix + "MODEL_", 140);

        String dexSha = ParkingOcrEngine.sha256Hex(dexBytes);
        String nativeSha = ParkingOcrEngine.sha256Hex(
                ("libparking_rapidocr.so:" + ParkingOcrEngine.sha256Hex(soBytes) + "\n")
                        .getBytes(StandardCharsets.UTF_8));
        String modelsSha = ParkingOcrEngine.sha256Hex(
                ("ch_PP-OCRv3_det_infer.param:" + ParkingOcrEngine.sha256Hex(modelBytes) + "\n")
                        .getBytes(StandardCharsets.UTF_8));

        JSONObject payload = new JSONObject()
                .put("schema", 1)
                .put("type", ParkingOcrEngine.SIGNED_PACK_TYPE)
                .put("engineId", engineId)
                .put("version", version)
                .put("minPhoneVersionCode", 242)
                .put("abi", "arm64-v8a")
                .put("entryClass", ParkingOcrEngine.DEFAULT_ENTRY_CLASS)
                .put("dexSha256", dexSha)
                .put("nativeSha256", nativeSha)
                .put("modelsSha256", modelsSha);

        Map<String, byte[]> entries = new LinkedHashMap<String, byte[]>();
        entries.put(ParkingOcrEngine.FILE_SIGNED_MANIFEST, signEnvelope(kid, privateKey, payload));
        entries.put("classes.dex", dexBytes);
        entries.put("lib/arm64-v8a/libparking_rapidocr.so", soBytes);
        entries.put("models/ch_PP-OCRv3_det_infer.param", modelBytes);
        return buildZipBytes(entries);
    }

    private static byte[] signEnvelope(String kid, PrivateKey privateKey, JSONObject payloadJson)
            throws Exception {
        byte[] payloadBytes = payloadJson.toString().getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(privateKey);
        signer.update(payloadBytes);
        byte[] sigBytes = signer.sign();

        Base64.Encoder encoder = Base64.getEncoder();
        JSONObject envelope = new JSONObject()
                .put("kid", kid)
                .put("payload", encoder.encodeToString(payloadBytes))
                .put("signature", encoder.encodeToString(sigBytes));
        return envelope.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] fakePayload(String prefix, int repeats) {
        StringBuilder sb = new StringBuilder(prefix.length() * repeats);
        for (int i = 0; i < repeats; i++) {
            sb.append(prefix);
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void writeBytes(File target, byte[] data) throws IOException {
        FileOutputStream fos = new FileOutputStream(target);
        try {
            fos.write(data);
        } finally {
            fos.close();
        }
    }

    private static byte[] buildZipBytes(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ZipOutputStream zip = new ZipOutputStream(out);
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
        return out.toByteArray();
    }

    private static void writeZip(File out, Map<String, byte[]> entries) throws IOException {
        writeBytes(out, buildZipBytes(entries));
    }
}
