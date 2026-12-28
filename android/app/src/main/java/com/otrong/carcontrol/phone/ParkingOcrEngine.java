package com.otrong.carcontrol.phone;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Build;

import dalvik.system.DexClassLoader;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;

/**
 * Self-hosted on-demand & local manual-import offline OCR resource pack manager (Scheme A).
 *
 * <p>Supports dual distribution channels for domestic GMS-free phones and multi-version
 * side-by-side storage ({@code packages/<engineId>/<version>/} + {@code active.json}, with
 * automatic migration from legacy {@code current/}):
 * <ul>
 *   <li><b>Online HTTPS Mirror</b>: {@code https://car.otrong.com/ocr/latest.json} (fallback {@code otrong.com})
 *       with size + SHA-256 verification (and optional embedded ECDSA signature verification).</li>
 *   <li><b>Quark Netdisk + Local SAF Manual Import</b>: imports user-selected {@code .ocrpack} via
 *       {@link android.content.Intent#ACTION_OPEN_DOCUMENT}, enforcing offline {@code SHA256withECDSA}
 *       public-key signature verification ({@code ocr-manifest.sig}, pinned to the official key
 *       {@code kid=50d365f3cdc03364} shared with {@code scripts/sign-brand-pack.ps1}) plus per-tree
 *       SHA-256 verification of {@code classes.dex}, {@code lib/arm64-v8a/*.so}, and {@code models/*}.</li>
 * </ul>
 */
final class ParkingOcrEngine {
    static final String PRIMARY_MANIFEST_URL = "https://car.otrong.com/ocr/latest.json";
    static final String FALLBACK_MANIFEST_URL = "https://otrong.com/ocr/latest.json";
    static final String DEFAULT_ENTRY_CLASS = "com.otrong.carcontrol.ocr.OcrPackEntry";
    static final String REQUIRED_ABI = "arm64-v8a";
    static final String SIGNED_PACK_TYPE = "parking-ocr-pack";
    static final String FILE_SIGNED_MANIFEST = "ocr-manifest.sig";
    static final String NOT_PUBLISHED_MESSAGE =
            "在线镜像暂未上架引擎包，您可从夸克网盘下载官方 .ocrpack 后点击「本地导入引擎」，或直接手动填写车位号。";

    interface ManifestTextFetcher {
        String fetch(String manifestUrl) throws IOException;
    }

    static final int MAX_MANIFEST_BYTES = 128 * 1024;
    static final int MAX_SIGNATURE_ENVELOPE_BYTES = 16 * 1024;
    /** Strictly under Cloudflare Pages 25 MiB per-file limit. */
    static final long MAX_PACK_BYTES = 24L * 1024L * 1024L;
    static final long MAX_UNPACKED_BYTES = 48L * 1024L * 1024L;
    static final int MAX_ARCHIVE_ENTRIES = 64;

    /**
     * Official unified EC P-256 public key (kid 50d365f3cdc03364, private half in repository secret).
     */
    private static final String OFFICIAL_SIGN_PUBLIC_KEY_B64 =
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEzyS2RH57vhtDdOAenxT0i+3PCY2TDMJwmww2JNePHmmZSxiJK7VBMzVW7pjoQxffRSiNiYtNSvSYpdoiKlMjOw==";

    private static final Map<String, PublicKey> OFFICIAL_TRUSTED_KEYS;

    static {
        try {
            KeyFactory factory = KeyFactory.getInstance("EC");
            byte[] spkiDer = Base64.getDecoder().decode(OFFICIAL_SIGN_PUBLIC_KEY_B64);
            String kid = keyIdFromSpkiDer(spkiDer);
            PublicKey pub = factory.generatePublic(new X509EncodedKeySpec(spkiDer));
            Map<String, PublicKey> map = new LinkedHashMap<String, PublicKey>();
            map.put(kid, pub);
            OFFICIAL_TRUSTED_KEYS = Collections.unmodifiableMap(map);
        } catch (GeneralSecurityException impossible) {
            throw new ExceptionInInitializerError(impossible);
        }
    }

    private static final String DIR_ROOT = "parking-ocr";
    private static final String DIR_CURRENT = "current";
    private static final String DIR_PACKAGES = "packages";
    private static final String FILE_ACTIVE_POINTER = "active.json";
    private static final String FILE_INSTALLED_META = "installed.json";
    private static final String FILE_CLASSES_DEX = "classes.dex";
    private static final int METADATA_TIMEOUT_SECONDS = 15;
    private static final int DOWNLOAD_TIMEOUT_SECONDS = 120;

    private static final Pattern ENGINE_ID_PATTERN = Pattern.compile("[a-z0-9][a-z0-9._-]{1,31}");
    private static final Pattern VERSION_PATTERN = Pattern.compile("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}");
    private static final Pattern ABI_PATTERN = Pattern.compile("[a-z0-9][a-z0-9_-]{1,23}");
    private static final Pattern CLASS_NAME_PATTERN =
            Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*(\\.[a-zA-Z_][a-zA-Z0-9_]*)+");

    private static final Comparator<InstalledPack> INSTALLED_PACK_COMPARATOR = new Comparator<InstalledPack>() {
        @Override
        public int compare(InstalledPack a, InstalledPack b) {
            int cmpVer = compareVersions(b.version, a.version);
            if (cmpVer != 0) return cmpVer;
            int cmpTime = Long.compare(b.installedAtMs, a.installedAtMs);
            if (cmpTime != 0) return cmpTime;
            return a.engineId.compareTo(b.engineId);
        }
    };

    private static final Object LOADER_LOCK = new Object();
    private static volatile CachedBridge cachedBridge;
    private static volatile ParkingOcrProvider customOverrideProvider;

    enum FailureKind {
        OFFLINE_OR_TIMEOUT,
        NOT_PUBLISHED_YET,
        UNSUPPORTED_ABI,
        PHONE_UPGRADE_REQUIRED,
        SIGNATURE_INVALID,
        INTEGRITY_FAILED,
        CANCELLED,
        OTHER
    }

    static final class OcrEngineException extends IOException {
        final FailureKind kind;

        OcrEngineException(FailureKind kind, String message) {
            super(message);
            this.kind = kind;
        }

        OcrEngineException(FailureKind kind, String message, Throwable cause) {
            super(message, cause);
            this.kind = kind;
        }
    }

    interface ProgressListener {
        void onStage(String statusText, int percent, long downloadedBytes, long totalBytes);
    }

    static final class ManifestSpec {
        final String engineId;
        final String version;
        final int minPhoneVersionCode;
        final String abi;
        final long size;
        final String sha256;
        final String downloadUrl;
        final String entryClass;

        ManifestSpec(String engineId,
                     String version,
                     int minPhoneVersionCode,
                     String abi,
                     long size,
                     String sha256,
                     String downloadUrl,
                     String entryClass) {
            this.engineId = engineId;
            this.version = version;
            this.minPhoneVersionCode = minPhoneVersionCode;
            this.abi = abi;
            this.size = size;
            this.sha256 = sha256;
            this.downloadUrl = downloadUrl;
            this.entryClass = entryClass;
        }
    }

    static final class SignedPackManifest {
        final String kid;
        final String engineId;
        final String version;
        final int minPhoneVersionCode;
        final String abi;
        final String entryClass;
        final String dexSha256;
        final String nativeSha256;
        final String modelsSha256;

        SignedPackManifest(String kid,
                           String engineId,
                           String version,
                           int minPhoneVersionCode,
                           String abi,
                           String entryClass,
                           String dexSha256,
                           String nativeSha256,
                           String modelsSha256) {
            this.kid = kid;
            this.engineId = engineId;
            this.version = version;
            this.minPhoneVersionCode = minPhoneVersionCode;
            this.abi = abi;
            this.entryClass = entryClass;
            this.dexSha256 = dexSha256;
            this.nativeSha256 = nativeSha256;
            this.modelsSha256 = modelsSha256;
        }
    }

    static final class InstalledPack {
        final String engineId;
        final String version;
        final String abi;
        final String packSha256;
        final String dexSha256;
        final String nativeSha256;
        final String modelsSha256;
        final String entryClass;
        final long installedBytes;
        final long installedAtMs;
        final File packDir;

        InstalledPack(String engineId,
                      String version,
                      String abi,
                      String packSha256,
                      String dexSha256,
                      String nativeSha256,
                      String modelsSha256,
                      String entryClass,
                      long installedBytes,
                      long installedAtMs,
                      File packDir) {
            this.engineId = engineId;
            this.version = version;
            this.abi = abi;
            this.packSha256 = packSha256;
            this.dexSha256 = dexSha256;
            this.nativeSha256 = nativeSha256;
            this.modelsSha256 = modelsSha256;
            this.entryClass = entryClass;
            this.installedBytes = installedBytes;
            this.installedAtMs = installedAtMs;
            this.packDir = packDir;
        }

        File dexFile() {
            return new File(packDir, FILE_CLASSES_DEX);
        }

        File nativeLibDir() {
            return new File(new File(packDir, "lib"), abi);
        }

        File modelsDir() {
            File sub = new File(packDir, "models");
            return sub.isDirectory() ? sub : packDir;
        }

        boolean matchesSlot(String targetEngineId, String targetVersion) {
            return engineId.equals(targetEngineId) && version.equals(targetVersion);
        }

        boolean sameSlot(InstalledPack other) {
            return other != null && matchesSlot(other.engineId, other.version);
        }
    }

    private static final class ActivePointer {
        final String engineId;
        final String version;

        ActivePointer(String engineId, String version) {
            this.engineId = engineId;
            this.version = version;
        }
    }

    private static final class CachedBridge {
        final String key;
        final DexClassLoader loader;
        final Method recognizeMethod;

        CachedBridge(String key, DexClassLoader loader, Method recognizeMethod) {
            this.key = key;
            this.loader = loader;
            this.recognizeMethod = recognizeMethod;
        }
    }

    static final class MissingEngineException extends IOException {}

    static boolean needsReadinessCheck(ParkingOcrProvider provider) {
        // The on-demand provider verifies the actual bytes just before execution.
        return provider != DEFAULT_ON_DEMAND_PROVIDER;
    }

    private static final ParkingOcrProvider DEFAULT_ON_DEMAND_PROVIDER = new ParkingOcrProvider() {
        @Override
        public String id() {
            return "on-demand-ocrpack";
        }

        @Override
        public boolean isReady(Context context) {
            return context != null && readInstalled(context) != null;
        }

        @Override
        public String recognizeText(Context context, Bitmap bitmap) throws Exception {
            if (context == null || bitmap == null) {
                throw new OcrEngineException(FailureKind.OTHER, "识别输入无效");
            }
            InstalledPack installed = readInstalled(context);
            if (installed == null) {
                throw new MissingEngineException();
            }
            Method method = resolveBridgeMethod(context.getApplicationContext(), installed);
            Object raw = method.invoke(null, context.getApplicationContext(), installed.modelsDir(), bitmap);
            return raw == null ? "" : raw.toString();
        }
    };

    private ParkingOcrEngine() {}

    static List<String> officialTrustedKeyIds() {
        return Collections.unmodifiableList(new ArrayList<String>(OFFICIAL_TRUSTED_KEYS.keySet()));
    }

    static String keyIdFromSpkiDer(byte[] spkiDer) {
        return sha256Hex(spkiDer).substring(0, 16);
    }

    static ParkingOcrProvider activeProvider() {
        ParkingOcrProvider override = customOverrideProvider;
        return override != null ? override : DEFAULT_ON_DEMAND_PROVIDER;
    }

    static void setCustomOverrideProviderForTesting(ParkingOcrProvider provider) {
        customOverrideProvider = provider;
    }

    static boolean isReady(Context context) {
        return activeProvider().isReady(context);
    }

    static File engineRoot(Context context) {
        return new File(context.getNoBackupFilesDir(), DIR_ROOT);
    }

    static File slotDir(File rootDir, String engineId, String version) {
        return new File(new File(new File(rootDir, DIR_PACKAGES), engineId), version);
    }

    /** Display only. Execution always verifies the selected slot again immediately before loading. */
    record Inventory(List<InstalledPack> packs, InstalledPack active) {}

    static Inventory inventory(File rootDir) {
        List<InstalledPack> packs = listInstalled(rootDir);
        if (packs.isEmpty()) return new Inventory(packs, null);
        ActivePointer pointer = readActivePointer(rootDir);
        if (pointer != null && slotDir(rootDir, pointer.engineId, pointer.version).exists()) {
            for (InstalledPack pack : packs) {
                if (pack.matchesSlot(pointer.engineId, pointer.version)) return new Inventory(packs, pack);
            }
            // An existing but invalid active slot must not silently switch to another version.
            return new Inventory(packs, null);
        }
        return new Inventory(packs, selectFallback(rootDir, packs));
    }

    static boolean readyForDisplay(Context context, Inventory inventory) {
        ParkingOcrProvider override = customOverrideProvider;
        return override == null ? inventory.active() != null : override.isReady(context);
    }

    static InstalledPack readInstalled(Context context) {
        if (context == null) return null;
        return readInstalled(engineRoot(context));
    }

    static InstalledPack readInstalled(File rootDir) {
        if (rootDir == null || !rootDir.isDirectory()) return null;
        migrateLegacyCurrentIfNeeded(rootDir);

        ActivePointer pointer = readActivePointer(rootDir);
        if (pointer != null) {
            File pointedDir = slotDir(rootDir, pointer.engineId, pointer.version);
            if (pointedDir.exists()) {
                InstalledPack active = readVerifiedSlotDir(pointedDir);
                if (active != null && active.matchesSlot(pointer.engineId, pointer.version)) {
                    return active;
                }
                return null;
            }
        }

        return selectFallback(rootDir, listInstalled(rootDir));
    }

    private static InstalledPack selectFallback(File rootDir, List<InstalledPack> installed) {
        if (installed.isEmpty()) {
            return null;
        }
        InstalledPack fallback = installed.get(0);
        writeActivePointerQuietly(rootDir, fallback.engineId, fallback.version);
        return fallback;
    }

    static List<InstalledPack> listInstalled(Context context) {
        if (context == null) return Collections.emptyList();
        return listInstalled(engineRoot(context));
    }

    static List<InstalledPack> listInstalled(File rootDir) {
        if (rootDir == null || !rootDir.isDirectory()) return Collections.emptyList();
        migrateLegacyCurrentIfNeeded(rootDir);

        File packagesDir = new File(rootDir, DIR_PACKAGES);
        if (!packagesDir.isDirectory()) {
            return Collections.emptyList();
        }
        File[] engineDirs = packagesDir.listFiles();
        if (engineDirs == null || engineDirs.length == 0) {
            return Collections.emptyList();
        }

        List<InstalledPack> result = new ArrayList<InstalledPack>();
        for (File engineDir : engineDirs) {
            if (!engineDir.isDirectory()) continue;
            String dirEngineId = engineDir.getName();
            if (!ENGINE_ID_PATTERN.matcher(dirEngineId).matches()) continue;

            File[] versionDirs = engineDir.listFiles();
            if (versionDirs == null) continue;
            for (File versionDir : versionDirs) {
                if (!versionDir.isDirectory()) continue;
                String dirVersion = versionDir.getName();
                if (!VERSION_PATTERN.matcher(dirVersion).matches()) continue;

                InstalledPack verified = readVerifiedSlotDir(versionDir);
                if (verified != null && verified.matchesSlot(dirEngineId, dirVersion)) {
                    result.add(verified);
                }
            }
        }
        Collections.sort(result, INSTALLED_PACK_COMPARATOR);
        return Collections.unmodifiableList(result);
    }

    static InstalledPack setActiveVersion(Context context, String engineId, String version)
            throws OcrEngineException {
        if (context == null) {
            throw new OcrEngineException(FailureKind.OTHER, "应用上下文不可用");
        }
        return setActiveVersion(engineRoot(context), engineId, version);
    }

    static InstalledPack setActiveVersion(File rootDir, String engineId, String version)
            throws OcrEngineException {
        String cleanEngine = engineId == null ? "" : engineId.trim();
        String cleanVersion = version == null ? "" : version.trim();
        if (rootDir == null
                || !ENGINE_ID_PATTERN.matcher(cleanEngine).matches()
                || !VERSION_PATTERN.matcher(cleanVersion).matches()) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "目标引擎版本参数无效");
        }
        migrateLegacyCurrentIfNeeded(rootDir);

        File targetDir = slotDir(rootDir, cleanEngine, cleanVersion);
        InstalledPack verified = readVerifiedSlotDir(targetDir);
        if (verified == null || !verified.matchesSlot(cleanEngine, cleanVersion)) {
            throw new OcrEngineException(
                    FailureKind.INTEGRITY_FAILED,
                    "目标离线识别引擎版本不存在或完整性校验未通过");
        }
        synchronized (LOADER_LOCK) {
            cachedBridge = null;
            try {
                writeActivePointer(rootDir, cleanEngine, cleanVersion);
            } catch (IOException io) {
                throw new OcrEngineException(FailureKind.OTHER, "写入激活引擎版本指针失败", io);
            }
        }
        return verified;
    }

    static long deleteVersion(Context context, String engineId, String version) {
        if (context == null) return 0L;
        return deleteVersion(engineRoot(context), engineId, version);
    }

    static long deleteVersion(File rootDir, String engineId, String version) {
        if (rootDir == null || !rootDir.isDirectory() || engineId == null || version == null) {
            return 0L;
        }
        String cleanEngine = engineId.trim();
        String cleanVersion = version.trim();
        if (!ENGINE_ID_PATTERN.matcher(cleanEngine).matches()
                || !VERSION_PATTERN.matcher(cleanVersion).matches()) {
            return 0L;
        }
        migrateLegacyCurrentIfNeeded(rootDir);

        synchronized (LOADER_LOCK) {
            File targetDir = slotDir(rootDir, cleanEngine, cleanVersion);
            if (!targetDir.exists()) {
                return 0L;
            }
            long freed = directoryBytes(targetDir);
            cachedBridge = null;
            deleteRecursively(targetDir);

            File engineDir = targetDir.getParentFile();
            deleteIfEmptyDirectory(engineDir);
            File packagesDir = new File(rootDir, DIR_PACKAGES);
            deleteIfEmptyDirectory(packagesDir);

            ActivePointer pointer = readActivePointer(rootDir);
            if (pointer == null
                    || (cleanEngine.equals(pointer.engineId) && cleanVersion.equals(pointer.version))
                    || !slotDir(rootDir, pointer.engineId, pointer.version).isDirectory()) {
                List<InstalledPack> remaining = listInstalled(rootDir);
                if (!remaining.isEmpty()) {
                    InstalledPack fallback = remaining.get(0);
                    writeActivePointerQuietly(rootDir, fallback.engineId, fallback.version);
                } else {
                    deleteRecursively(new File(rootDir, FILE_ACTIVE_POINTER));
                }
            }
            return freed;
        }
    }

    static long totalInstalledBytes(List<InstalledPack> packs) {
        if (packs == null || packs.isEmpty()) return 0L;
        long total = 0L;
        for (InstalledPack pack : packs) {
            if (pack != null && pack.installedBytes > 0L) {
                total += pack.installedBytes;
            }
        }
        return total;
    }

    static int compareVersions(String left, String right) {
        if (left == null && right == null) return 0;
        if (left == null) return -1;
        if (right == null) return 1;
        String[] lp = left.trim().split("\\.");
        String[] rp = right.trim().split("\\.");
        int len = Math.max(lp.length, rp.length);
        for (int i = 0; i < len; i++) {
            int lv = i < lp.length ? parseVersionSegment(lp[i]) : 0;
            int rv = i < rp.length ? parseVersionSegment(rp[i]) : 0;
            if (lv != rv) {
                return Integer.compare(lv, rv);
            }
        }
        return 0;
    }

    private static int parseVersionSegment(String raw) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static void migrateLegacyCurrentIfNeeded(File rootDir) {
        if (rootDir == null || !rootDir.isDirectory()) return;
        File legacyDir = new File(rootDir, DIR_CURRENT);
        if (!legacyDir.exists()) return;

        synchronized (LOADER_LOCK) {
            if (!legacyDir.exists()) return;
            InstalledPack legacy = readVerifiedSlotDir(legacyDir);
            if (legacy == null) {
                return;
            }
            File targetDir = slotDir(rootDir, legacy.engineId, legacy.version);
            File parentDir = targetDir.getParentFile();
            if (parentDir != null && !parentDir.isDirectory() && !parentDir.mkdirs()) {
                return;
            }
            if (targetDir.exists()) {
                InstalledPack existing = readVerifiedSlotDir(targetDir);
                if (existing != null && existing.matchesSlot(legacy.engineId, legacy.version)) {
                    deleteRecursively(legacyDir);
                } else {
                    deleteRecursively(targetDir);
                    if (!legacyDir.renameTo(targetDir)) {
                        return;
                    }
                }
            } else if (!legacyDir.renameTo(targetDir)) {
                return;
            }
            cachedBridge = null;
            ActivePointer pointer = readActivePointer(rootDir);
            if (pointer == null || !slotDir(rootDir, pointer.engineId, pointer.version).isDirectory()) {
                writeActivePointerQuietly(rootDir, legacy.engineId, legacy.version);
            }
        }
    }

    private static InstalledPack readVerifiedSlotDir(File slotDir) {
        if (slotDir == null || !slotDir.isDirectory()) return null;
        File metaFile = new File(slotDir, FILE_INSTALLED_META);
        File dexFile = new File(slotDir, FILE_CLASSES_DEX);
        if (!metaFile.isFile() || !dexFile.isFile() || metaFile.length() > MAX_MANIFEST_BYTES) {
            return null;
        }
        try {
            JSONObject meta = new JSONObject(readUtf8File(metaFile, MAX_MANIFEST_BYTES));
            String engineId = meta.optString("engineId", "").trim();
            String version = meta.optString("version", "").trim();
            String abi = meta.optString("abi", "").trim();
            String packSha256 = normalizeSha256(meta.optString("packSha256", ""));
            String dexSha256 = normalizeSha256(meta.optString("dexSha256", ""));
            String nativeSha256 = normalizeSha256(meta.optString("nativeSha256", ""));
            String modelsSha256 = normalizeSha256(meta.optString("modelsSha256", ""));
            String entryClass = meta.optString("entryClass", DEFAULT_ENTRY_CLASS).trim();
            long installedAtMs = meta.optLong("installedAtMs", 0L);

            if (!ENGINE_ID_PATTERN.matcher(engineId).matches()
                    || !VERSION_PATTERN.matcher(version).matches()
                    || !ABI_PATTERN.matcher(abi).matches()
                    || packSha256.isEmpty()
                    || dexSha256.isEmpty()
                    || nativeSha256.isEmpty()
                    || modelsSha256.isEmpty()
                    || !CLASS_NAME_PATTERN.matcher(entryClass).matches()) {
                return null;
            }
            // Android 14+ (targetSdk >= 34) requires dynamically loaded DEX and native libs to be read-only.
            hardenExtractedFilesReadOnly(slotDir);
            String actualDexSha = sha256Hex(dexFile);
            if (!verifySha256(actualDexSha, dexSha256)) {
                return null;
            }
            String actualNativeSha = computeTreeManifestSha256(new File(new File(slotDir, "lib"), abi));
            if (!verifySha256(actualNativeSha, nativeSha256)) {
                return null;
            }
            String actualModelsSha = computeTreeManifestSha256(new File(slotDir, "models"));
            if (!verifySha256(actualModelsSha, modelsSha256)) {
                return null;
            }
            long bytes = directoryBytes(slotDir);
            return new InstalledPack(
                    engineId, version, abi, packSha256, dexSha256, nativeSha256, modelsSha256,
                    entryClass, bytes, installedAtMs, slotDir);
        } catch (IOException | JSONException corrupted) {
            return null;
        }
    }

    private static ActivePointer readActivePointer(File rootDir) {
        if (rootDir == null) return null;
        File activeFile = new File(rootDir, FILE_ACTIVE_POINTER);
        if (!activeFile.isFile() || activeFile.length() == 0L || activeFile.length() > MAX_MANIFEST_BYTES) {
            return null;
        }
        try {
            JSONObject obj = new JSONObject(readUtf8File(activeFile, MAX_MANIFEST_BYTES));
            String engineId = obj.optString("engineId", "").trim();
            String version = obj.optString("version", "").trim();
            if (!ENGINE_ID_PATTERN.matcher(engineId).matches()
                    || !VERSION_PATTERN.matcher(version).matches()) {
                return null;
            }
            return new ActivePointer(engineId, version);
        } catch (IOException | JSONException malformed) {
            return null;
        }
    }

    private static void writeActivePointer(File rootDir, String engineId, String version) throws IOException {
        if (!rootDir.exists() && !rootDir.mkdirs()) {
            throw new IOException("无法创建离线引擎根目录");
        }
        JSONObject obj = new JSONObject();
        try {
            obj.put("schema", 1);
            obj.put("engineId", engineId);
            obj.put("version", version);
            obj.put("updatedAtMs", System.currentTimeMillis());
        } catch (JSONException impossible) {
            throw new IOException("构建激活指针 JSON 失败", impossible);
        }
        File activeFile = new File(rootDir, FILE_ACTIVE_POINTER);
        File tmpFile = new File(rootDir, FILE_ACTIVE_POINTER + ".tmp");
        writeUtf8File(tmpFile, obj.toString());
        if (!tmpFile.renameTo(activeFile)) {
            if (activeFile.exists()) {
                activeFile.delete();
            }
            if (!tmpFile.renameTo(activeFile)) {
                writeUtf8File(activeFile, obj.toString());
                tmpFile.delete();
            }
        }
    }

    private static void writeActivePointerQuietly(File rootDir, String engineId, String version) {
        try {
            writeActivePointer(rootDir, engineId, version);
        } catch (IOException ignored) {
            // Best-effort pointer healing during read/migration.
        }
    }

    private static void deleteIfEmptyDirectory(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] children = dir.listFiles();
        if (children != null && children.length == 0) {
            dir.delete();
        }
    }

    static long clearCache(Context context) {
        if (context == null) return 0L;
        return clearCache(engineRoot(context));
    }

    static long clearCache(File rootDir) {
        synchronized (LOADER_LOCK) {
            cachedBridge = null;
        }
        if (rootDir == null || !rootDir.exists()) return 0L;
        long bytes = directoryBytes(rootDir);
        deleteRecursively(rootDir);
        return bytes;
    }

    static boolean supportsAbi(String[] deviceAbis, String targetAbi) {
        if (deviceAbis == null || targetAbi == null || targetAbi.isEmpty()) return false;
        for (String abi : deviceAbis) {
            if (targetAbi.equals(abi)) return true;
        }
        return false;
    }

    static boolean supportsArm64(String[] deviceAbis) {
        return supportsAbi(deviceAbis, REQUIRED_ABI);
    }

    /**
     * Imports a user-selected {@code .ocrpack} stream (e.g. downloaded from Quark Netdisk via SAF),
     * enforcing offline ECDSA signature verification against the pinned official public key.
     */
    static InstalledPack importLocalSignedPack(Context context, InputStream input) throws OcrEngineException {
        if (context == null) {
            throw new OcrEngineException(FailureKind.OTHER, "应用上下文不可用");
        }
        return installLocalSignedPack(
                engineRoot(context),
                input,
                Build.SUPPORTED_ABIS,
                BuildConfig.VERSION_CODE,
                OFFICIAL_TRUSTED_KEYS);
    }

    static InstalledPack installLocalSignedPack(File rootDir,
                                                InputStream input,
                                                String[] deviceAbis,
                                                int currentPhoneVersionCode,
                                                Map<String, PublicKey> trustedKeys) throws OcrEngineException {
        if (rootDir == null || input == null) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "未读取到有效的引擎包文件");
        }
        if (!rootDir.exists() && !rootDir.mkdirs()) {
            throw new OcrEngineException(FailureKind.OTHER, "无法创建离线识别引擎私有目录");
        }
        File tempArchive = new File(rootDir, "import-" + System.nanoTime() + ".ocrpack.part");
        try {
            copyBoundedStreamToFile(input, tempArchive, MAX_PACK_BYTES);
            if (tempArchive.length() < 512L) {
                throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "所选文件过小或不是有效的 .ocrpack 引擎包");
            }
            String packSha = sha256Hex(tempArchive);
            return extractAndActivatePack(
                    rootDir,
                    tempArchive,
                    packSha,
                    null,
                    true,
                    deviceAbis,
                    currentPhoneVersionCode,
                    trustedKeys == null ? OFFICIAL_TRUSTED_KEYS : trustedKeys);
        } catch (OcrEngineException known) {
            throw known;
        } catch (IOException io) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "读取本地引擎包文件失败", io);
        } finally {
            if (tempArchive.exists()) {
                tempArchive.delete();
            }
        }
    }

    static SignedPackManifest verifySignedPackManifest(byte[] envelopeBytes,
                                                       Map<String, PublicKey> trustedKeys)
            throws OcrEngineException {
        if (envelopeBytes == null || envelopeBytes.length == 0
                || envelopeBytes.length > MAX_SIGNATURE_ENVELOPE_BYTES) {
            throw new OcrEngineException(
                    FailureKind.SIGNATURE_INVALID,
                    "引擎包缺少有效的官方数字签名信封（请确认选择了官方签发的 .ocrpack 文件）");
        }
        Map<String, PublicKey> keys = trustedKeys == null ? OFFICIAL_TRUSTED_KEYS : trustedKeys;
        try {
            JSONObject envelope = new JSONObject(new String(envelopeBytes, StandardCharsets.UTF_8));
            Iterator<String> fields = envelope.keys();
            while (fields.hasNext()) {
                String field = fields.next();
                if (!"kid".equals(field) && !"payload".equals(field) && !"signature".equals(field)) {
                    throw new OcrEngineException(FailureKind.SIGNATURE_INVALID, "引擎包签名信封结构无效");
                }
            }
            String kid = envelope.optString("kid", "").trim();
            String encodedPayload = envelope.optString("payload", "").trim();
            String encodedSig = envelope.optString("signature", "").trim();
            if (!kid.matches("[0-9a-f]{16}") || encodedPayload.isEmpty() || encodedSig.isEmpty()) {
                throw new OcrEngineException(FailureKind.SIGNATURE_INVALID, "引擎包签名字段缺失或格式无效");
            }
            PublicKey pubKey = keys.get(kid);
            if (pubKey == null) {
                throw new OcrEngineException(FailureKind.SIGNATURE_INVALID, "引擎包签名密钥不受信任（非官方签发包）");
            }
            Base64.Decoder decoder = Base64.getDecoder();
            byte[] payloadBytes = decoder.decode(encodedPayload);
            byte[] sigBytes = decoder.decode(encodedSig);
            if (payloadBytes.length == 0 || !verifyEcdsaSha256(pubKey, payloadBytes, sigBytes)) {
                throw new OcrEngineException(FailureKind.SIGNATURE_INVALID, "引擎包官方数字签名校验未通过");
            }

            JSONObject payload = new JSONObject(new String(payloadBytes, StandardCharsets.UTF_8));
            if (payload.optInt("schema", -1) != 1) {
                throw new OcrEngineException(FailureKind.PHONE_UPGRADE_REQUIRED, "不支持的签名引擎包格式版本");
            }
            if (!SIGNED_PACK_TYPE.equals(payload.optString("type", ""))) {
                throw new OcrEngineException(
                        FailureKind.SIGNATURE_INVALID,
                        "所选文件不是车位离线识别引擎包（请勿混用 .brandpack 品牌包）");
            }
            String engineId = payload.optString("engineId", "").trim();
            String version = payload.optString("version", "").trim();
            int minPhone = payload.optInt("minPhoneVersionCode", 1);
            String abi = payload.optString("abi", REQUIRED_ABI).trim();
            String entryClass = payload.optString("entryClass", DEFAULT_ENTRY_CLASS).trim();
            String dexSha = normalizeSha256(payload.optString("dexSha256", ""));
            String nativeSha = normalizeSha256(payload.optString("nativeSha256", ""));
            String modelsSha = normalizeSha256(payload.optString("modelsSha256", ""));

            if (!ENGINE_ID_PATTERN.matcher(engineId).matches()
                    || !VERSION_PATTERN.matcher(version).matches()
                    || minPhone < 1
                    || !ABI_PATTERN.matcher(abi).matches()
                    || !CLASS_NAME_PATTERN.matcher(entryClass).matches()
                    || dexSha.isEmpty()
                    || nativeSha.isEmpty()
                    || modelsSha.isEmpty()) {
                throw new OcrEngineException(FailureKind.SIGNATURE_INVALID, "引擎包签名载荷缺少必要完整性摘要");
            }
            return new SignedPackManifest(
                    kid, engineId, version, minPhone, abi, entryClass, dexSha, nativeSha, modelsSha);
        } catch (OcrEngineException known) {
            throw known;
        } catch (JSONException | IllegalArgumentException malformed) {
            throw new OcrEngineException(FailureKind.SIGNATURE_INVALID, "引擎包签名解析失败", malformed);
        }
    }

    private static boolean verifyEcdsaSha256(PublicKey key, byte[] payload, byte[] sigBytes) {
        try {
            Signature sig = Signature.getInstance("SHA256withECDSA");
            sig.initVerify(key);
            sig.update(payload);
            return sig.verify(sigBytes);
        } catch (GeneralSecurityException invalid) {
            return false;
        }
    }

    static boolean isHtmlContentType(String contentType) {
        return contentType != null && contentType.toLowerCase(Locale.ROOT).contains("text/html");
    }

    static boolean looksLikeHtmlDocument(String text) {
        if (text == null) return false;
        int start = 0;
        int len = text.length();
        if (len > 0 && text.charAt(0) == '\uFEFF') {
            start = 1;
        }
        while (start < len && Character.isWhitespace(text.charAt(start))) {
            start++;
        }
        if (start >= len || text.charAt(start) != '<') {
            return false;
        }
        String head = text.substring(start, Math.min(len, start + 64)).toLowerCase(Locale.ROOT);
        return head.startsWith("<!doctype html")
                || head.startsWith("<html")
                || head.startsWith("<head")
                || head.startsWith("<body");
    }

    static ManifestSpec parseManifest(String jsonText,
                                      String[] deviceAbis,
                                      int currentPhoneVersionCode) throws OcrEngineException {
        if (jsonText == null || jsonText.trim().isEmpty()) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "离线识别引擎清单为空");
        }
        if (looksLikeHtmlDocument(jsonText)) {
            throw new OcrEngineException(FailureKind.NOT_PUBLISHED_YET, NOT_PUBLISHED_MESSAGE);
        }
        try {
            JSONObject root = new JSONObject(jsonText);
            int schema = root.optInt("schema", -1);
            if (schema != 1) {
                throw new OcrEngineException(FailureKind.PHONE_UPGRADE_REQUIRED, "不支持的识别引擎清单版本");
            }
            List<JSONObject> candidates = new ArrayList<JSONObject>();
            JSONArray packages = root.optJSONArray("packages");
            if (packages != null && packages.length() > 0) {
                if (packages.length() > 16) {
                    throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "引擎清单条目过多");
                }
                for (int i = 0; i < packages.length(); i++) {
                    JSONObject item = packages.optJSONObject(i);
                    if (item != null) candidates.add(item);
                }
            } else {
                candidates.add(root);
            }

            boolean sawAbiMismatch = false;
            boolean sawVersionTooNew = false;
            for (JSONObject item : candidates) {
                ManifestSpec spec = parseSingleSpec(root, item);
                if (!supportsAbi(deviceAbis, spec.abi)) {
                    sawAbiMismatch = true;
                    continue;
                }
                if (spec.minPhoneVersionCode > currentPhoneVersionCode) {
                    sawVersionTooNew = true;
                    continue;
                }
                return spec;
            }
            if (sawVersionTooNew) {
                throw new OcrEngineException(
                        FailureKind.PHONE_UPGRADE_REQUIRED,
                        "当前口袋车控版本较旧，请先更新应用后再下载离线识别引擎。");
            }
            if (sawAbiMismatch) {
                throw new OcrEngineException(
                        FailureKind.UNSUPPORTED_ABI,
                        "当前设备架构不支持离线识别引擎（需 64 位 arm64-v8a），请手动输入车位号。");
            }
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "未找到可用的离线识别引擎条目");
        } catch (JSONException badJson) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "离线识别引擎清单格式无效", badJson);
        }
    }

    private static ManifestSpec parseSingleSpec(JSONObject root, JSONObject item) throws OcrEngineException {
        String engineId = item.optString("engineId", root.optString("engineId", "")).trim();
        String version = item.optString("version", root.optString("version", "")).trim();
        int minPhone = item.optInt("minPhoneVersionCode", root.optInt("minPhoneVersionCode", 1));
        String abi = item.optString("abi", REQUIRED_ABI).trim();
        long size = item.optLong("size", -1L);
        String sha256 = normalizeSha256(item.optString("sha256", ""));
        String downloadUrl = item.optString("downloadUrl", "").trim();
        String entryClass = item.optString(
                "entryClass", root.optString("entryClass", DEFAULT_ENTRY_CLASS)).trim();

        if (!ENGINE_ID_PATTERN.matcher(engineId).matches()) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "识别引擎标识无效");
        }
        if (!VERSION_PATTERN.matcher(version).matches() || minPhone < 1) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "识别引擎版本号无效");
        }
        if (!ABI_PATTERN.matcher(abi).matches()) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "识别引擎架构字段无效");
        }
        if (size < 1024L || size > MAX_PACK_BYTES) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "识别引擎包大小超出安全范围");
        }
        if (sha256.isEmpty()) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "识别引擎缺少有效 SHA-256 摘要");
        }
        if (!CLASS_NAME_PATTERN.matcher(entryClass).matches()) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "识别引擎入口类名无效");
        }
        validateTrustedHttpsUrl(downloadUrl);
        return new ManifestSpec(engineId, version, minPhone, abi, size, sha256, downloadUrl, entryClass);
    }

    static InstalledPack downloadAndInstall(Context context,
                                            ProgressListener progress,
                                            AtomicBoolean cancelled) throws IOException {
        String[] abis = Build.SUPPORTED_ABIS;
        if (!supportsArm64(abis)) {
            throw new OcrEngineException(
                    FailureKind.UNSUPPORTED_ABI,
                    "当前设备架构不支持离线识别引擎（需 64 位 arm64-v8a），请手动输入车位号。");
        }
        checkCancelled(cancelled);
        if (progress != null) {
            progress.onStage("正在获取离线识别引擎清单…", -1, 0L, 0L);
        }
        File rootDir = engineRoot(context);
        migrateLegacyCurrentIfNeeded(rootDir);
        List<String> mirrors = Arrays.asList(PRIMARY_MANIFEST_URL, FALLBACK_MANIFEST_URL);
        IOException lastFailure = null;

        for (int i = 0; i < mirrors.size(); i++) {
            String manifestUrl = mirrors.get(i);
            try {
                String manifestJson = new String(
                        httpGetBytes(manifestUrl, MAX_MANIFEST_BYTES, METADATA_TIMEOUT_SECONDS, cancelled),
                        StandardCharsets.UTF_8);
                ManifestSpec spec = parseManifest(manifestJson, abis, BuildConfig.VERSION_CODE);

                InstalledPack existingSlot = readVerifiedSlotDir(slotDir(rootDir, spec.engineId, spec.version));
                if (existingSlot != null && verifySha256(existingSlot.packSha256, spec.sha256)) {
                    return setActiveVersion(rootDir, spec.engineId, spec.version);
                }
                if (!rootDir.exists() && !rootDir.mkdirs()) {
                    throw new OcrEngineException(FailureKind.OTHER, "无法创建离线识别引擎私有目录");
                }
                File tempArchive = new File(rootDir, "download-" + System.nanoTime() + ".ocrpack.part");
                try {
                    downloadToFile(spec.downloadUrl, tempArchive, spec.size, progress, cancelled);
                    checkCancelled(cancelled);
                    if (progress != null) {
                        progress.onStage("正在校验 SHA-256 并初始化离线引擎…", 100, spec.size, spec.size);
                    }
                    return installVerifiedPack(rootDir, spec, tempArchive);
                } finally {
                    if (tempArchive.exists()) {
                        tempArchive.delete();
                    }
                }
            } catch (OcrEngineException known) {
                if (known.kind == FailureKind.CANCELLED || known.kind == FailureKind.UNSUPPORTED_ABI) {
                    throw known;
                }
                lastFailure = selectPreferredFailure(lastFailure, known);
            } catch (IOException io) {
                lastFailure = selectPreferredFailure(lastFailure, io);
            }
        }
        if (lastFailure != null) {
            throw lastFailure;
        }
        throw new OcrEngineException(FailureKind.NOT_PUBLISHED_YET, NOT_PUBLISHED_MESSAGE);
    }

    static InstalledPack installVerifiedPack(File rootDir,
                                             ManifestSpec spec,
                                             File archiveFile) throws OcrEngineException {
        if (rootDir == null || spec == null || archiveFile == null || !archiveFile.isFile()) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "下载的引擎包文件不存在");
        }
        if (archiveFile.length() != spec.size) {
            throw new OcrEngineException(
                    FailureKind.INTEGRITY_FAILED,
                    "引擎包大小校验失败（预期 " + spec.size + " 字节，实际 " + archiveFile.length() + " 字节）");
        }
        String actualArchiveSha;
        try {
            actualArchiveSha = sha256Hex(archiveFile);
        } catch (IOException io) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "读取引擎包校验摘要失败", io);
        }
        if (!verifySha256(actualArchiveSha, spec.sha256)) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "引擎包 SHA-256 校验未通过");
        }
        return extractAndActivatePack(
                rootDir,
                archiveFile,
                spec.sha256,
                spec,
                false,
                new String[]{spec.abi},
                Integer.MAX_VALUE,
                OFFICIAL_TRUSTED_KEYS);
    }

    private static InstalledPack extractAndActivatePack(File rootDir,
                                                        File archiveFile,
                                                        String verifiedArchiveSha,
                                                        ManifestSpec onlineSpec,
                                                        boolean requireSignature,
                                                        String[] deviceAbis,
                                                        int currentPhoneVersionCode,
                                                        Map<String, PublicKey> trustedKeys)
            throws OcrEngineException {
        if (!rootDir.exists() && !rootDir.mkdirs()) {
            throw new OcrEngineException(FailureKind.OTHER, "无法创建引擎存储目录");
        }
        migrateLegacyCurrentIfNeeded(rootDir);

        File stageDir = new File(rootDir, "stage-" + System.nanoTime());
        if (!stageDir.mkdirs()) {
            throw new OcrEngineException(FailureKind.OTHER, "无法创建引擎解压暂存目录");
        }

        boolean installedOk = false;
        try {
            List<String> extractedFiles = unpackVerifiedArchive(archiveFile, stageDir);
            File dexFile = new File(stageDir, FILE_CLASSES_DEX);
            if (!dexFile.isFile() || dexFile.length() == 0L) {
                throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "引擎包缺少核心 classes.dex 组件");
            }
            hardenExtractedFilesReadOnly(stageDir);
            String actualDexSha = sha256Hex(dexFile);

            File sigFile = new File(stageDir, FILE_SIGNED_MANIFEST);
            String engineId;
            String version;
            String abi;
            String entryClass;
            String actualNativeSha;
            String actualModelsSha;

            if (requireSignature || sigFile.isFile()) {
                if (!sigFile.isFile()) {
                    throw new OcrEngineException(
                            FailureKind.SIGNATURE_INVALID,
                            "本地导入失败：引擎包缺少官方数字签名（ocr-manifest.sig），仅允许导入官方签发的 .ocrpack");
                }
                if (sigFile.length() > MAX_SIGNATURE_ENVELOPE_BYTES) {
                    throw new OcrEngineException(FailureKind.SIGNATURE_INVALID, "引擎包签名文件超出大小上限");
                }
                byte[] sigBytes = readRawBytes(sigFile, MAX_SIGNATURE_ENVELOPE_BYTES);
                SignedPackManifest signed = verifySignedPackManifest(sigBytes, trustedKeys);
                if (!supportsAbi(deviceAbis, signed.abi)) {
                    throw new OcrEngineException(
                            FailureKind.UNSUPPORTED_ABI,
                            "当前设备架构不支持该引擎包（需 " + signed.abi + "），请手动输入车位号。");
                }
                if (signed.minPhoneVersionCode > currentPhoneVersionCode) {
                    throw new OcrEngineException(
                            FailureKind.PHONE_UPGRADE_REQUIRED,
                            "当前口袋车控版本较旧，请先升级应用后再导入该引擎包。");
                }
                validateStrictExtractedPaths(extractedFiles, signed.abi);

                actualNativeSha = computeTreeManifestSha256(new File(new File(stageDir, "lib"), signed.abi));
                actualModelsSha = computeTreeManifestSha256(new File(stageDir, "models"));
                if (!verifySha256(actualDexSha, signed.dexSha256)
                        || !verifySha256(actualNativeSha, signed.nativeSha256)
                        || !verifySha256(actualModelsSha, signed.modelsSha256)) {
                    throw new OcrEngineException(
                            FailureKind.SIGNATURE_INVALID,
                            "引擎包内部组件与官方签名摘要不一致（文件已损坏或被篡改），已阻止导入");
                }
                engineId = signed.engineId;
                version = signed.version;
                abi = signed.abi;
                entryClass = signed.entryClass;
            } else {
                validateStrictExtractedPaths(extractedFiles, onlineSpec.abi);
                engineId = onlineSpec.engineId;
                version = onlineSpec.version;
                abi = onlineSpec.abi;
                entryClass = onlineSpec.entryClass;
                actualNativeSha = computeTreeManifestSha256(new File(new File(stageDir, "lib"), abi));
                actualModelsSha = computeTreeManifestSha256(new File(stageDir, "models"));
            }

            long nowMs = System.currentTimeMillis();
            JSONObject meta = new JSONObject();
            meta.put("schema", 1);
            meta.put("engineId", engineId);
            meta.put("version", version);
            meta.put("abi", abi);
            meta.put("packSha256", verifiedArchiveSha);
            meta.put("dexSha256", actualDexSha);
            meta.put("nativeSha256", actualNativeSha);
            meta.put("modelsSha256", actualModelsSha);
            meta.put("entryClass", entryClass);
            meta.put("installedAtMs", nowMs);
            writeUtf8File(new File(stageDir, FILE_INSTALLED_META), meta.toString());

            File targetSlot = slotDir(rootDir, engineId, version);
            File engineParent = targetSlot.getParentFile();
            if (engineParent != null && !engineParent.isDirectory() && !engineParent.mkdirs()) {
                throw new OcrEngineException(FailureKind.OTHER, "无法创建引擎版本目录");
            }
            File backupDir = new File(rootDir, "backup-" + System.nanoTime());
            synchronized (LOADER_LOCK) {
                cachedBridge = null;
                if (targetSlot.exists() && !targetSlot.renameTo(backupDir)) {
                    deleteRecursively(targetSlot);
                }
                if (!stageDir.renameTo(targetSlot)) {
                    if (backupDir.exists()) backupDir.renameTo(targetSlot);
                    throw new OcrEngineException(FailureKind.OTHER, "落盘离线识别引擎版本目录失败");
                }
                if (backupDir.exists()) {
                    deleteRecursively(backupDir);
                }
                writeActivePointer(rootDir, engineId, version);
            }
            installedOk = true;
            InstalledPack verified = readInstalled(rootDir);
            if (verified == null || !verified.matchesSlot(engineId, version)) {
                throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "引擎落盘后复核未通过");
            }
            return verified;
        } catch (OcrEngineException known) {
            throw known;
        } catch (IOException | JSONException failure) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "解压并初始化离线识别引擎失败", failure);
        } finally {
            if (!installedOk && stageDir.exists()) {
                deleteRecursively(stageDir);
            }
        }
    }

    private static void validateStrictExtractedPaths(List<String> relativeFiles, String allowedAbi)
            throws OcrEngineException {
        String allowedLibPrefix = "lib/" + allowedAbi + "/";
        for (String path : relativeFiles) {
            if (FILE_CLASSES_DEX.equals(path) || FILE_SIGNED_MANIFEST.equals(path)) {
                continue;
            }
            if (path.startsWith(allowedLibPrefix)
                    && path.endsWith(".so")
                    && path.indexOf('/', allowedLibPrefix.length()) == -1) {
                continue;
            }
            if (path.startsWith("models/")
                    && !path.endsWith(".dex")
                    && !path.endsWith(".so")
                    && !path.endsWith(".apk")
                    && !path.endsWith(".jar")) {
                continue;
            }
            throw new OcrEngineException(
                    FailureKind.INTEGRITY_FAILED,
                    "引擎包包含未授权的文件路径：" + path);
        }
    }

    /**
     * Deterministic tree digest: sorts all regular files under {@code root} by relative forward-slash
     * path and hashes {@code "<relPath>:<fileSha256>\n"} lines in UTF-8. Empty or absent directory
     * yields SHA-256 of empty bytes ({@code e3b0c442...}).
     */
    static String computeTreeManifestSha256(File root) throws IOException {
        List<String> relPaths = new ArrayList<String>();
        if (root != null && root.isDirectory()) {
            collectRelativeFiles(root, "", relPaths);
            Collections.sort(relPaths);
        }
        StringBuilder lines = new StringBuilder();
        for (String rel : relPaths) {
            File file = new File(root, rel.replace('/', File.separatorChar));
            lines.append(rel).append(':').append(sha256Hex(file)).append('\n');
        }
        return sha256Hex(lines.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void collectRelativeFiles(File dir, String prefix, List<String> out) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            String rel = prefix.isEmpty() ? child.getName() : (prefix + "/" + child.getName());
            if (child.isDirectory()) {
                collectRelativeFiles(child, rel, out);
            } else if (child.isFile()) {
                out.add(rel);
            }
        }
    }

    private static List<String> unpackVerifiedArchive(File archiveFile, File stageDir) throws IOException {
        String stageCanonicalPrefix = stageDir.getCanonicalPath() + File.separator;
        int entryCount = 0;
        long totalBytes = 0L;
        byte[] buffer = new byte[16 * 1024];
        List<String> extractedFiles = new ArrayList<String>();

        ZipInputStream zip = new ZipInputStream(new FileInputStream(archiveFile));
        try {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entryCount++;
                if (entryCount > MAX_ARCHIVE_ENTRIES) {
                    throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "引擎包文件条目超出上限");
                }
                String rawName = entry.getName();
                validateArchiveEntryName(rawName);
                File target = new File(stageDir, rawName);
                String targetCanonical = target.getCanonicalPath();
                if (!targetCanonical.startsWith(stageCanonicalPrefix)) {
                    throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "检测到非法路径越界条目");
                }
                if (entry.isDirectory()) {
                    if (!target.isDirectory() && !target.mkdirs()) {
                        throw new IOException("无法创建子目录 " + rawName);
                    }
                    zip.closeEntry();
                    continue;
                }
                File parent = target.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("无法创建父目录 " + rawName);
                }
                FileOutputStream out = new FileOutputStream(target);
                try {
                    int n;
                    while ((n = zip.read(buffer)) != -1) {
                        totalBytes += n;
                        if (totalBytes > MAX_UNPACKED_BYTES) {
                            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "引擎包解压体积超出安全上限");
                        }
                        out.write(buffer, 0, n);
                    }
                } finally {
                    out.close();
                }
                extractedFiles.add(rawName);
                zip.closeEntry();
            }
        } finally {
            zip.close();
        }
        if (extractedFiles.isEmpty()) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "引擎压缩包为空");
        }
        return extractedFiles;
    }

    private static void validateArchiveEntryName(String name) throws OcrEngineException {
        if (name == null || name.isEmpty() || name.length() > 160) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "引擎包条目名称无效");
        }
        if (name.startsWith("/") || name.startsWith("\\") || name.contains("\\") || name.contains("..")) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "引擎包包含非法相对路径");
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "引擎包条目含控制字符");
            }
        }
    }

    private static void hardenExtractedFilesReadOnly(File dir) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isDirectory()) {
                hardenExtractedFilesReadOnly(child);
            } else if (child.getName().endsWith(".dex") || child.getName().endsWith(".so")) {
                child.setReadOnly();
            }
        }
    }

    private static Method resolveBridgeMethod(Context appContext, InstalledPack installed) throws Exception {
        String key = installed.engineId + ":" + installed.version + ":"
                + installed.packDir.getAbsolutePath() + ":" + installed.dexSha256 + ":"
                + installed.nativeSha256 + ":" + installed.modelsSha256 + ":" + installed.entryClass;
        synchronized (LOADER_LOCK) {
            CachedBridge current = cachedBridge;
            if (current != null && key.equals(current.key)) {
                return current.recognizeMethod;
            }
            File dexFile = installed.dexFile();
            dexFile.setReadOnly();
            if (dexFile.canWrite()) {
                throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "引擎 DEX 未处于只读保护态，已拒绝加载");
            }
            File libDir = installed.nativeLibDir();
            String libPath = libDir.isDirectory() ? libDir.getAbsolutePath() : null;
            DexClassLoader loader = new DexClassLoader(
                    dexFile.getAbsolutePath(),
                    null,
                    libPath,
                    appContext.getClassLoader());
            Class<?> clazz = Class.forName(installed.entryClass, true, loader);
            Method method = clazz.getMethod("recognize", Context.class, File.class, Bitmap.class);
            cachedBridge = new CachedBridge(key, loader, method);
            return method;
        }
    }

    private static void copyBoundedStreamToFile(InputStream input, File target, long maxBytes)
            throws IOException {
        FileOutputStream out = new FileOutputStream(target);
        try {
            byte[] buffer = new byte[16 * 1024];
            long total = 0L;
            int n;
            while ((n = input.read(buffer)) != -1) {
                total += n;
                if (total > maxBytes) {
                    throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "所选引擎包超出 24 MB 安全上限");
                }
                out.write(buffer, 0, n);
            }
        } finally {
            out.close();
        }
    }

    static ManifestSpec resolveManifestWithFallback(ManifestTextFetcher fetcher,
                                                    List<String> candidateUrls,
                                                    String[] deviceAbis,
                                                    int currentPhoneVersionCode) throws IOException {
        if (fetcher == null || candidateUrls == null || candidateUrls.isEmpty()) {
            throw new OcrEngineException(FailureKind.NOT_PUBLISHED_YET, NOT_PUBLISHED_MESSAGE);
        }
        IOException lastFailure = null;
        for (int i = 0; i < candidateUrls.size(); i++) {
            String url = candidateUrls.get(i);
            try {
                String text = fetcher.fetch(url);
                return parseManifest(text, deviceAbis, currentPhoneVersionCode);
            } catch (OcrEngineException known) {
                if (known.kind == FailureKind.CANCELLED || known.kind == FailureKind.UNSUPPORTED_ABI) {
                    throw known;
                }
                lastFailure = selectPreferredFailure(lastFailure, known);
            } catch (IOException io) {
                lastFailure = selectPreferredFailure(lastFailure, io);
            }
        }
        if (lastFailure != null) {
            throw lastFailure;
        }
        throw new OcrEngineException(FailureKind.NOT_PUBLISHED_YET, NOT_PUBLISHED_MESSAGE);
    }

    private static IOException selectPreferredFailure(IOException previous, IOException latest) {
        if (previous == null) return latest;
        if (latest == null) return previous;
        FailureKind prevKind = classifyFailure(previous);
        FailureKind nextKind = classifyFailure(latest);
        if (prevKind == FailureKind.NOT_PUBLISHED_YET && nextKind != FailureKind.NOT_PUBLISHED_YET) {
            return latest;
        }
        return previous;
    }

    private static byte[] httpGetBytes(String source,
                                       int maxSize,
                                       int timeoutSeconds,
                                       AtomicBoolean cancelled) throws IOException {
        URL url = validateTrustedHttpsUrl(source);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        for (int redirect = 0; redirect < 4; redirect++) {
            validateTrustedHttpsUrl(url);
            HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(20_000);
            connection.setRequestProperty("User-Agent", "Pocket-Car-Control-Android");
            try {
                checkDeadline(deadline, cancelled);
                int status = connection.getResponseCode();
                if (isRedirect(status)) {
                    String location = connection.getHeaderField("Location");
                    if (location == null || location.isEmpty()) {
                        throw new IOException("重定向地址缺失");
                    }
                    url = new URL(url, location);
                    continue;
                }
                if (status == 404) {
                    throw new OcrEngineException(
                            FailureKind.NOT_PUBLISHED_YET,
                            "在线镜像暂未上架引擎包，您可从夸克网盘下载官方 .ocrpack 后点击「本地导入引擎」，或直接手动填写车位号。");
                }
                if (status != 200) {
                    throw new IOException("服务器返回 HTTP " + status);
                }
                if (isHtmlContentType(connection.getContentType())) {
                    throw new OcrEngineException(FailureKind.NOT_PUBLISHED_YET, NOT_PUBLISHED_MESSAGE);
                }
                InputStream input = connection.getInputStream();
                try {
                    ByteArrayOutputStream output = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        checkDeadline(deadline, cancelled);
                        if (count > maxSize - output.size()) {
                            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "引擎清单超出大小限制");
                        }
                        output.write(buffer, 0, count);
                    }
                    return output.toByteArray();
                } finally {
                    input.close();
                }
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("重定向次数过多");
    }

    private static void downloadToFile(String source,
                                       File target,
                                       long expectedSize,
                                       ProgressListener progress,
                                       AtomicBoolean cancelled) throws IOException {
        URL url = validateTrustedHttpsUrl(source);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(DOWNLOAD_TIMEOUT_SECONDS);
        for (int redirect = 0; redirect < 4; redirect++) {
            validateTrustedHttpsUrl(url);
            HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(12_000);
            connection.setReadTimeout(30_000);
            connection.setRequestProperty("User-Agent", "Pocket-Car-Control-Android");
            try {
                checkDeadline(deadline, cancelled);
                int status = connection.getResponseCode();
                if (isRedirect(status)) {
                    String location = connection.getHeaderField("Location");
                    if (location == null || location.isEmpty()) {
                        throw new IOException("下载地址缺失");
                    }
                    url = new URL(url, location);
                    continue;
                }
                if (status == 404) {
                    throw new OcrEngineException(
                            FailureKind.NOT_PUBLISHED_YET,
                            "在线镜像暂未上架引擎包，您可从夸克网盘下载官方 .ocrpack 后点击「本地导入引擎」，或直接手动填写车位号。");
                }
                if (status != 200) {
                    throw new IOException("下载服务器返回 HTTP " + status);
                }
                if (isHtmlContentType(connection.getContentType())) {
                    throw new OcrEngineException(FailureKind.NOT_PUBLISHED_YET, NOT_PUBLISHED_MESSAGE);
                }
                long contentLength = connection.getContentLengthLong();
                long total = expectedSize > 0L ? expectedSize : Math.max(0L, contentLength);
                long downloaded = 0L;
                int lastPercent = -1;
                InputStream input = connection.getInputStream();
                try {
                    FileOutputStream output = new FileOutputStream(target);
                    try {
                        byte[] buffer = new byte[16 * 1024];
                        int count;
                        while ((count = input.read(buffer)) != -1) {
                            checkDeadline(deadline, cancelled);
                            if (downloaded + count > MAX_PACK_BYTES) {
                                throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "下载文件超出安全大小上限");
                            }
                            output.write(buffer, 0, count);
                            downloaded += count;
                            if (progress != null) {
                                int percent = total > 0L ? (int) Math.min(100L, (downloaded * 100L) / total) : -1;
                                if (percent != lastPercent || percent == 100) {
                                    lastPercent = percent;
                                    String label = total > 0L
                                            ? "正在下载离线识别引擎… " + percent + "%（"
                                                    + formatSizeMb(downloaded) + " / " + formatSizeMb(total) + "）"
                                            : "正在下载离线识别引擎… " + formatSizeMb(downloaded);
                                    progress.onStage(label, percent, downloaded, total);
                                }
                            }
                        }
                    } finally {
                        output.close();
                    }
                } finally {
                    input.close();
                }
                return;
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("下载跳转次数过多");
    }

    static URL validateTrustedHttpsUrl(String rawUrl) throws OcrEngineException {
        if (rawUrl == null || rawUrl.trim().isEmpty()) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "引擎下载地址为空");
        }
        try {
            return validateTrustedHttpsUrl(new URL(rawUrl.trim()));
        } catch (OcrEngineException known) {
            throw known;
        } catch (IOException malformed) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "引擎下载地址格式无效", malformed);
        }
    }

    static URL validateTrustedHttpsUrl(URL url) throws OcrEngineException {
        if (url == null
                || !"https".equalsIgnoreCase(url.getProtocol())
                || url.getUserInfo() != null
                || (url.getPort() != -1 && url.getPort() != 443)
                || !isTrustedHost(url.getHost())) {
            throw new OcrEngineException(FailureKind.INTEGRITY_FAILED, "识别引擎下载地址不受信任");
        }
        return url;
    }

    static boolean isTrustedHost(String host) {
        if (host == null) return false;
        String lower = host.trim().toLowerCase(Locale.ROOT);
        return "car.otrong.com".equals(lower)
                || "otrong.com".equals(lower)
                || "github.com".equals(lower)
                || "objects.githubusercontent.com".equals(lower)
                || "release-assets.githubusercontent.com".equals(lower);
    }

    static FailureKind classifyFailure(Throwable failure) {
        if (failure instanceof OcrEngineException) {
            return ((OcrEngineException) failure).kind;
        }
        if (failure instanceof InterruptedException) {
            return FailureKind.CANCELLED;
        }
        if (failure instanceof SocketTimeoutException
                || failure instanceof UnknownHostException
                || failure instanceof ConnectException
                || failure instanceof SSLException) {
            return FailureKind.OFFLINE_OR_TIMEOUT;
        }
        String msg = failure == null || failure.getMessage() == null
                ? "" : failure.getMessage().toLowerCase(Locale.ROOT);
        if (msg.contains("timeout") || msg.contains("timed out")
                || msg.contains("unable to resolve host")
                || msg.contains("network is unreachable")
                || msg.contains("failed to connect")
                || msg.contains("connection refused")
                || msg.contains("connection reset")) {
            return FailureKind.OFFLINE_OR_TIMEOUT;
        }
        if (msg.contains("http 404")) {
            return FailureKind.NOT_PUBLISHED_YET;
        }
        return FailureKind.OTHER;
    }

    static String describeFailure(Throwable failure) {
        FailureKind kind = classifyFailure(failure);
        if (failure instanceof OcrEngineException) {
            String custom = failure.getMessage();
            if (custom != null && !custom.trim().isEmpty()) {
                return custom.trim();
            }
        }
        switch (kind) {
            case CANCELLED:
                return "已取消下载离线识别引擎，您可直接手动填写车位号。";
            case NOT_PUBLISHED_YET:
                return "在线镜像暂未上架引擎包，您可从夸克网盘下载官方 .ocrpack 后点击「本地导入引擎」，或直接手动填写车位号。";
            case UNSUPPORTED_ABI:
                return "当前设备架构不支持离线识别引擎（需 64 位 arm64-v8a），请手动输入车位号。";
            case PHONE_UPGRADE_REQUIRED:
                return "当前口袋车控版本较旧，请先更新应用后再使用该离线识别引擎。";
            case SIGNATURE_INVALID:
                return "引擎包官方数字签名校验未通过，仅允许导入官方签发的 .ocrpack 文件。";
            case INTEGRITY_FAILED:
                return "离线识别引擎包完整性校验未通过，已清理临时文件，请重新获取或手动输入车位号。";
            case OFFLINE_OR_TIMEOUT:
                return "当前网络不可用（地库信号较弱），您可先手动填写车位号，或导入已下载到本机的 .ocrpack 引擎包。";
            default:
                String detail = failure == null || failure.getMessage() == null ? "" : failure.getMessage().trim();
                return detail.isEmpty()
                        ? "暂无法准备离线识别引擎，请重试、本地导入或手动输入车位号。"
                        : "离线识别引擎准备失败（" + detail + "），请重试、本地导入或手动输入车位号。";
        }
    }

    static String formatSizeMb(long bytes) {
        if (bytes <= 0L) return "0.0 MB";
        double mb = bytes / (1024.0 * 1024.0);
        return String.format(Locale.ROOT, "%.1f MB", mb);
    }

    static String normalizeSha256(String raw) {
        if (raw == null) return "";
        String cleaned = raw.trim().toLowerCase(Locale.ROOT);
        if (cleaned.startsWith("sha256:")) {
            cleaned = cleaned.substring("sha256:".length()).trim();
        }
        return cleaned.matches("[0-9a-f]{64}") ? cleaned : "";
    }

    static boolean verifySha256(String actualHex, String expectedHex) {
        String actual = normalizeSha256(actualHex);
        String expected = normalizeSha256(expectedHex);
        if (actual.isEmpty() || expected.isEmpty()) return false;
        return MessageDigest.isEqual(
                actual.getBytes(StandardCharsets.US_ASCII),
                expected.getBytes(StandardCharsets.US_ASCII));
    }

    static String sha256Hex(byte[] data) {
        try {
            return toHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    static String sha256Hex(File file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            FileInputStream input = new FileInputStream(file);
            try {
                byte[] buffer = new byte[16 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    digest.update(buffer, 0, count);
                }
            } finally {
                input.close();
            }
            return toHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private static String toHex(byte[] bytes) {
        char[] digits = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = digits[v >>> 4];
            out[i * 2 + 1] = digits[v & 0x0F];
        }
        return new String(out);
    }

    private static boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private static void checkCancelled(AtomicBoolean cancelled) throws OcrEngineException {
        if ((cancelled != null && cancelled.get()) || Thread.currentThread().isInterrupted()) {
            throw new OcrEngineException(FailureKind.CANCELLED, "已取消下载离线识别引擎，您可直接手动填写车位号。");
        }
    }

    private static void checkDeadline(long deadline, AtomicBoolean cancelled) throws IOException {
        checkCancelled(cancelled);
        if (System.nanoTime() - deadline >= 0L) {
            throw new SocketTimeoutException("连接离线识别引擎镜像超时");
        }
    }

    static long directoryBytes(File file) {
        if (file == null || !file.exists()) return 0L;
        if (file.isFile()) return file.length();
        long sum = 0L;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                sum += directoryBytes(child);
            }
        }
        return sum;
    }

    private static void deleteRecursively(File target) {
        if (target == null || !target.exists()) return;
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        if (!target.delete()) {
            target.setWritable(true);
            target.delete();
        }
    }

    private static byte[] readRawBytes(File file, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FileInputStream in = new FileInputStream(file);
        try {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (n > maxBytes - out.size()) {
                    throw new IOException("文件超过大小上限");
                }
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return out.toByteArray();
    }

    private static String readUtf8File(File file, int maxBytes) throws IOException {
        return new String(readRawBytes(file, maxBytes), StandardCharsets.UTF_8);
    }

    private static void writeUtf8File(File file, String text) throws IOException {
        FileOutputStream out = new FileOutputStream(file);
        try {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } finally {
            out.close();
        }
    }

    static List<String> trustedHostsForTesting() {
        List<String> hosts = new ArrayList<String>();
        hosts.add("car.otrong.com");
        hosts.add("otrong.com");
        hosts.add("github.com");
        hosts.add("objects.githubusercontent.com");
        hosts.add("release-assets.githubusercontent.com");
        return Collections.unmodifiableList(hosts);
    }
}
