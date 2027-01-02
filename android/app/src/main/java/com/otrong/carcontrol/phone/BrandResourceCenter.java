package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.pm.PackageManager;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.ConcurrentHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/** Downloads, verifies, caches and commits remote brand resources. */
final class BrandResourceCenter {
    record OnlinePrepared(BrandCatalog.Entry entry, BrandPackStore.Prepared prepared, byte[] iconBytes) {}

    record PreviewPack(String id, String name, int version, int minPhoneVersionCode,
                       String officialVersionName, long officialVersion, String packageName,
                       BrandPack.BrandIcon icon, String payloadSha256, VehicleType vehicleType) {
        PreviewPack(String id, String name, int version, int minPhoneVersionCode,
                    String officialVersionName, long officialVersion, String packageName,
                    BrandPack.BrandIcon icon, String payloadSha256) {
            this(id, name, version, minPhoneVersionCode, officialVersionName,
                    officialVersion, packageName, icon, payloadSha256, VehicleType.CAR);
        }
    }

    enum ImportOperation {
        FIRST_IMPORT,
        UPDATE_CURRENT_BRAND,
        UPDATE_OTHER_BRAND,
        RESTORE_CATALOG_CURRENT,
        RESTORE_CATALOG_OTHER,
        REPAIR_ICON,
        ALREADY_INSTALLED,
        CONFLICT
    }

    enum OnlineActionKind {
        DOWNLOAD,
        UPDATE,
        USE,
        CURRENT,
        REPAIR_ICON,
        LEGACY_NEEDS_UPDATE,
        NEWER_INSTALLED,
        DOWNLOADING,
        REPAIRING,
        UPGRADE_PHONE
    }

    record OnlineCardPlan(OnlineActionKind primary, boolean showSecondaryUse, boolean primaryHighlight) {}

    record OperationPlan(ImportOperation operation, String targetBrandId, int targetVersion,
                         String targetPayloadSha256, int installedVersion, String installedPayloadSha256,
                         String currentBrandId, boolean brandSelected) {
        boolean actionable() {
            return operation == ImportOperation.FIRST_IMPORT
                    || operation == ImportOperation.UPDATE_CURRENT_BRAND
                    || operation == ImportOperation.UPDATE_OTHER_BRAND
                    || operation == ImportOperation.RESTORE_CATALOG_CURRENT
                    || operation == ImportOperation.RESTORE_CATALOG_OTHER
                    || operation == ImportOperation.REPAIR_ICON;
        }
    }

    enum TaskKind { DOWNLOAD_PACK, REPAIR_ICON, LOCAL_IMPORT }
    enum StartStatus { STARTED, DUPLICATE, BUSY }
    record StartResult(StartStatus status, TaskHandle task) {}

    static final class TaskHandle {
        private final int lifecycleId;
        private final int requestSeq;
        private final TaskKind kind;
        private final String brandId;
        private final int targetVersion;
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private final AtomicReference<Closeable> stream = new AtomicReference<>();

        TaskHandle(int lifecycleId, int requestSeq, TaskKind kind, String brandId, int targetVersion) {
            this.lifecycleId = lifecycleId;
            this.requestSeq = requestSeq;
            this.kind = kind;
            this.brandId = brandId == null ? "" : brandId;
            this.targetVersion = targetVersion;
        }

        int lifecycleId() { return lifecycleId; }
        int requestSeq() { return requestSeq; }
        TaskKind kind() { return kind; }
        String brandId() { return brandId; }
        int targetVersion() { return targetVersion; }
        boolean isCancelled() { return cancelled.get(); }

        boolean matchesTarget(TaskKind otherKind, String otherBrandId, int otherVersion) {
            String normalized = otherBrandId == null ? "" : otherBrandId;
            return kind == otherKind && brandId.equals(normalized) && targetVersion == otherVersion;
        }

        void attachCloseable(Closeable closeable) throws IOException {
            stream.set(closeable);
            if (cancelled.get()) {
                closeQuietly(stream.getAndSet(null));
                throw new java.io.InterruptedIOException("已取消读取");
            }
        }

        Closeable cancel() {
            cancelled.set(true);
            return stream.getAndSet(null);
        }

        static void closeQuietly(Closeable closeable) {
            if (closeable == null) return;
            try {
                closeable.close();
            } catch (IOException | RuntimeException ignored) {
            }
        }
    }

    /**
     * Separates catalog refresh numbering from pack/icon/local-import tasks and guards against
     * out-of-order responses, stale errors clearing newer tasks, and duplicate taps.
     */
    static final class TaskTracker {
        private int lifecycleId;
        private int catalogSeq;
        private int taskSeq;
        private TaskHandle activeTask;

        int lifecycleId() { return lifecycleId; }
        TaskHandle activeTask() { return activeTask; }
        boolean hasActiveTask() { return activeTask != null; }

        String downloadingBrandId() {
            return activeTask != null && (activeTask.kind() == TaskKind.DOWNLOAD_PACK
                    || activeTask.kind() == TaskKind.REPAIR_ICON) ? activeTask.brandId() : null;
        }

        boolean canRefreshCatalog(boolean catalogLoading) {
            return !catalogLoading && activeTask == null;
        }

        boolean canForceRefreshCatalog() {
            return activeTask == null;
        }

        int beginNewPageSession(boolean cancelTasks) {
            if (cancelTasks) cancelActiveTask();
            return ++lifecycleId;
        }

        int nextCatalogRequest() {
            return ++catalogSeq;
        }

        boolean isCurrentCatalogRequest(int life, int seq) {
            return life == lifecycleId && seq == catalogSeq;
        }

        StartResult startTask(TaskKind kind, String brandId, int targetVersion) {
            if (activeTask != null) {
                if (activeTask.matchesTarget(kind, brandId, targetVersion)) {
                    return new StartResult(StartStatus.DUPLICATE, activeTask);
                }
                return new StartResult(StartStatus.BUSY, activeTask);
            }
            TaskHandle created = new TaskHandle(lifecycleId, ++taskSeq, kind, brandId, targetVersion);
            activeTask = created;
            return new StartResult(StartStatus.STARTED, created);
        }

        boolean finishIfCurrent(TaskHandle handle) {
            if (handle == null || activeTask != handle || handle.isCancelled() || handle.lifecycleId() != lifecycleId) {
                return false;
            }
            activeTask = null;
            return true;
        }

        boolean isStillCurrent(TaskHandle handle) {
            return handle != null && activeTask == handle && !handle.isCancelled() && handle.lifecycleId() == lifecycleId;
        }

        Closeable cancelActiveTask() {
            TaskHandle previous = activeTask;
            activeTask = null;
            return previous == null ? null : previous.cancel();
        }
    }

    private static final ConcurrentHashMap<String, Object> PREVIEW_FETCH_LOCKS = new ConcurrentHashMap<>();

    private BrandResourceCenter() {}

    static BrandPackStore.Prepared prepareLocal(BrandPackStore store, byte[] bytes) throws IOException {
        return store.prepare(bytes);
    }

    static OnlinePrepared download(Context context, URL catalogUrl, BrandCatalog.Entry entry,
                                   BrandPackStore store) throws IOException, JSONException {
        return download(context, catalogUrl, entry, store, () -> false);
    }

    static OnlinePrepared download(Context context, URL catalogUrl, BrandCatalog.Entry entry,
                                   BrandPackStore store, BooleanSupplier cancelled) throws IOException, JSONException {
        File previewDir = context == null ? null : BrandIcons.previewRoot(context);
        File iconsDir = context == null ? null : BrandIcons.installedRoot(context);
        return download(previewDir, iconsDir, catalogUrl, entry, store, cancelled, BrandIcons::inspect);
    }

    static OnlinePrepared download(File previewDir, File iconsDir, URL catalogUrl, BrandCatalog.Entry entry,
                                   BrandPackStore store, BooleanSupplier cancelled,
                                   BrandIcons.ImageVerifier verifier) throws IOException, JSONException {
        long nowMs = System.currentTimeMillis();
        // 1. Short-circuit if the exact same catalog version is already verified & installed locally.
        if (entry != null && store != null) {
            String upperId = entry.id().toUpperCase(Locale.ROOT);
            BrandPack existing = store.installed(upperId);
            if (existing != null && existing.hasVerifiedPayload() && existing.version() == entry.version()
                    && existing.icon() != null && entry.iconPath().equals(existing.icon().path())
                    && matchesCatalogQuietly(entry, existing)) {
                byte[] installedEnvelope = store.readInstalledEnvelope(upperId);
                if (installedEnvelope != null) {
                    BrandPackStore.Prepared prepared = store.prepare(installedEnvelope);
                    verifyCatalogMatch(entry, prepared.pack());
                    if (iconsDir != null) {
                        File verifiedIcon = BrandIcons.verifiedCached(iconsDir, existing, verifier);
                        if (verifiedIcon != null) {
                            byte[] localIconBytes = Files.readAllBytes(verifiedIcon.toPath());
                            if (BrandIcons.sha256(localIconBytes).equals(existing.icon().sha256())) {
                                return new OnlinePrepared(entry, prepared, localIconBytes);
                            }
                        }
                    }
                    BrandIcons.VerifiedPreviewBundle previewHit =
                            BrandIcons.readVerifiedPreviewBundle(previewDir, entry, nowMs, verifier);
                    if (previewHit != null && BrandIcons.sha256(previewHit.iconBytes()).equals(existing.icon().sha256())) {
                        return new OnlinePrepared(entry, prepared, previewHit.iconBytes());
                    }
                    byte[] repairedIcon = downloadInstalledIcon(catalogUrl, existing, cancelled, verifier);
                    return new OnlinePrepared(entry, prepared, repairedIcon);
                }
            }
        }

        // 2. Reuse already-verified preview bundle (.brandpack + icon) downloaded for Brand Center list preview.
        BrandIcons.VerifiedPreviewBundle cachedPreview =
                BrandIcons.readVerifiedPreviewBundle(previewDir, entry, nowMs, verifier);
        if (cachedPreview != null) {
            try {
                BrandPackStore.Prepared prepared = store.prepare(cachedPreview.envelope());
                BrandPack pack = prepared.pack();
                verifyCatalogMatch(entry, pack);
                if (pack.icon() != null && entry.iconPath().equals(pack.icon().path())
                        && BrandIcons.sha256(cachedPreview.iconBytes()).equals(pack.icon().sha256())) {
                    BrandIcons.ImageInfo info = verifier.verify(cachedPreview.iconBytes());
                    if (BrandIcons.extension(pack.icon().path()).equals(BrandIcons.extension(info.mimeType()))) {
                        return new OnlinePrepared(entry, prepared, cachedPreview.iconBytes());
                    }
                }
            } catch (IOException ignored) {
                // Fall back to fresh network download if local preview bundle does not satisfy store checks.
            }
        }

        // 3. Fresh network download + warm preview cache so subsequent list renders do not re-fetch.
        URL packUrl = entry.packageUrl(catalogUrl);
        byte[] envelope = BrandCatalog.fetch(packUrl, BrandPackStore.MAX_BYTES, catalogUrl, cancelled);
        BrandPackStore.Prepared prepared = store.prepare(envelope);
        BrandPack pack = prepared.pack();
        verifyCatalogMatch(entry, pack);
        if (pack.icon() == null) throw new IOException("适配包缺少图标摘要");
        if (!entry.iconPath().equals(pack.icon().path())) throw new IOException("目录图标路径与签名包不一致");
        final byte[] iconBytes;
        if (pack.hasInlineIcon() && pack.inlineIconBytes() != null) {
            iconBytes = pack.inlineIconBytes();
        } else {
            URL iconUrl = BrandCatalog.resolve(catalogUrl, pack.icon().path());
            iconBytes = BrandCatalog.fetch(iconUrl, BrandIcons.MAX_BYTES, catalogUrl, cancelled);
        }
        if (!BrandIcons.sha256(iconBytes).equals(pack.icon().sha256())) throw new IOException("图标摘要不匹配");
        BrandIcons.ImageInfo info = verifier.verify(iconBytes);
        if (!BrandIcons.extension(pack.icon().path()).equals(BrandIcons.extension(info.mimeType()))) {
            throw new IOException("图标真实格式与路径不一致");
        }
        if (previewDir != null) {
            try {
                BrandIcons.storePreview(previewDir, entry, envelope, iconBytes, nowMs, verifier);
            } catch (IOException ignored) {
            }
        }
        return new OnlinePrepared(entry, prepared, iconBytes);
    }

    static OnlinePrepared downloadForCatalogRestore(Context context, URL catalogUrl,
                                                    BrandCatalog.Entry entry, BrandPack installedPack,
                                                    BooleanSupplier cancelled) throws IOException {
        File previewDir = context == null ? null : BrandIcons.previewRoot(context);
        return downloadForCatalogRestore(previewDir, catalogUrl, entry, installedPack, cancelled, BrandIcons::inspect);
    }

    static OnlinePrepared downloadForCatalogRestore(File previewDir, URL catalogUrl,
                                                    BrandCatalog.Entry entry, BrandPack installedPack,
                                                    BooleanSupplier cancelled,
                                                    BrandIcons.ImageVerifier verifier) throws IOException {
        if (entry == null) throw new IOException("目录条目为空");
        long nowMs = System.currentTimeMillis();
        BrandIcons.VerifiedPreviewBundle cachedPreview =
                BrandIcons.readVerifiedPreviewBundle(previewDir, entry, nowMs, verifier);
        if (cachedPreview != null) {
            BrandPackStore.Prepared prepared = BrandPackStore.prepareCatalogRestore(cachedPreview.envelope(), installedPack);
            BrandPack pack = prepared.pack();
            verifyCatalogMatch(entry, pack);
            if (pack.icon() != null && entry.iconPath().equals(pack.icon().path())
                    && BrandIcons.sha256(cachedPreview.iconBytes()).equals(pack.icon().sha256())) {
                BrandIcons.ImageInfo info = verifier.verify(cachedPreview.iconBytes());
                if (BrandIcons.extension(pack.icon().path()).equals(BrandIcons.extension(info.mimeType()))) {
                    return new OnlinePrepared(entry, prepared, cachedPreview.iconBytes());
                }
            }
        }
        URL packUrl = entry.packageUrl(catalogUrl);
        byte[] envelope = BrandCatalog.fetch(packUrl, BrandPackStore.MAX_BYTES, catalogUrl, cancelled);
        BrandPackStore.Prepared prepared = BrandPackStore.prepareCatalogRestore(envelope, installedPack);
        BrandPack pack = prepared.pack();
        verifyCatalogMatch(entry, pack);
        if (pack.icon() == null) throw new IOException("适配包缺少图标摘要");
        if (!entry.iconPath().equals(pack.icon().path())) throw new IOException("目录图标路径与签名包不一致");
        byte[] iconBytes = (pack.hasInlineIcon() && pack.inlineIconBytes() != null)
                ? pack.inlineIconBytes()
                : BrandCatalog.fetch(BrandCatalog.resolve(catalogUrl, pack.icon().path()),
                        BrandIcons.MAX_BYTES, catalogUrl, cancelled);
        if (!BrandIcons.sha256(iconBytes).equals(pack.icon().sha256())) throw new IOException("图标摘要不匹配");
        BrandIcons.ImageInfo info = verifier.verify(iconBytes);
        if (!BrandIcons.extension(pack.icon().path()).equals(BrandIcons.extension(info.mimeType()))) {
            throw new IOException("图标真实格式与路径不一致");
        }
        if (previewDir != null) {
            try {
                BrandIcons.storePreview(previewDir, entry, envelope, iconBytes, nowMs, verifier);
            } catch (IOException ignored) {
            }
        }
        return new OnlinePrepared(entry, prepared, iconBytes);
    }

    private static boolean matchesCatalogQuietly(BrandCatalog.Entry entry, BrandPack pack) {
        try {
            verifyCatalogMatch(entry, pack);
            return true;
        } catch (IOException mismatch) {
            return false;
        }
    }

    static byte[] downloadInstalledIcon(URL catalogUrl, BrandPack installedPack, BooleanSupplier cancelled)
            throws IOException {
        return downloadInstalledIcon(catalogUrl, installedPack, cancelled, BrandIcons::inspect);
    }

    static byte[] downloadInstalledIcon(URL catalogUrl, BrandPack installedPack, BooleanSupplier cancelled,
                                        BrandIcons.ImageVerifier verifier) throws IOException {
        if (installedPack == null || !installedPack.hasVerifiedPayload()) {
            throw new IOException("未找到本机已验签的适配包");
        }
        if (installedPack.icon() == null) {
            throw new IOException("当前适配包缺少图标摘要，请更新适配包");
        }
        if (installedPack.hasInlineIcon() && installedPack.inlineIconBytes() != null) {
            byte[] inlineBytes = installedPack.inlineIconBytes();
            verifier.verify(inlineBytes);
            return inlineBytes;
        }
        URL iconUrl = BrandCatalog.resolve(catalogUrl, installedPack.icon().path());
        byte[] iconBytes = BrandCatalog.fetch(iconUrl, BrandIcons.MAX_BYTES, catalogUrl, cancelled);
        if (!BrandIcons.sha256(iconBytes).equals(installedPack.icon().sha256())) {
            throw new IOException("图标摘要不匹配");
        }
        BrandIcons.ImageInfo info = verifier.verify(iconBytes);
        if (!BrandIcons.extension(installedPack.icon().path()).equals(BrandIcons.extension(info.mimeType()))) {
            throw new IOException("图标真实格式与路径不一致");
        }
        return iconBytes;
    }

    static File commitIconRepair(Context context, BrandPack installedPack, byte[] iconBytes) throws IOException {
        if (installedPack == null || !installedPack.hasVerifiedPayload()) {
            throw new IOException("未找到本机已验签的适配包");
        }
        if (installedPack.icon() == null) {
            throw new IOException("当前适配包缺少图标摘要，请更新适配包");
        }
        return BrandIcons.store(context, installedPack, iconBytes);
    }

    static PreviewPack verifyPreviewPack(byte[] envelope, BrandCatalog.Entry entry) throws IOException {
        if (entry == null) throw new IOException("目录条目为空");
        BrandPackStore.VerifiedPayload verified = BrandPackStore.verifyEnvelope(envelope);
        try {
            JSONObject value = new JSONObject(new String(verified.payload(), StandardCharsets.UTF_8));
            int schema = value.optInt("schema", 0);
            if (schema != 2 && schema != 3) {
                throw new IOException("预览适配包需要 schema 2 或 schema 3");
            }
            int version = value.getInt("version");
            long officialVersion = value.getLong("officialVersion");
            int minPhone = schema == 3 && (!value.has("minPhoneVersionCode") || value.isNull("minPhoneVersionCode"))
                    ? 0
                    : value.getInt("minPhoneVersionCode");
            if (version < 1 || officialVersion < 1 || (schema == 2 && minPhone < 1) || minPhone < 0) {
                throw new IOException("预览适配包版本字段无效");
            }
            String id = BrandPack.field(value, "id", "[A-Z][A-Z0-9_]{1,23}");
            if (BrandPack.reservedId(id)) throw new IOException("品牌标识已占用");
            String name = BrandPack.field(value, "name", "[^\\p{C}]{1,24}");
            String packageName = BrandPack.field(value, "packageName", "[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");
            String officialVersionName = BrandPack.field(value, "officialVersionName", "[0-9A-Za-z][0-9A-Za-z._-]{0,23}");
            VehicleType packType = VehicleType.CAR;
            if (value.has("vehicle_type") && !value.isNull("vehicle_type")) {
                Object rawType = value.get("vehicle_type");
                if (!(rawType instanceof String s) || s.trim().isEmpty()) {
                    throw new IOException("预览适配包品类字段无效");
                }
                VehicleType parsedType = VehicleType.parseStrictOrDefault(s);
                if (parsedType == null) throw new IOException("预览适配包品类字段无效");
                packType = parsedType;
            }
            String prefix = id.toLowerCase(Locale.ROOT) + "/v" + version + "/";
            final BrandPack.BrandIcon icon;
            if (value.has("icon") && !value.isNull("icon")) {
                icon = BrandPack.BrandIcon.parse(value.getJSONObject("icon"), prefix);
            } else if (schema == 3 && value.has("iconInline") && !value.isNull("iconInline")) {
                BrandPackDsl.InlineIcon inline = BrandPackDsl.InlineIcon.parse(value.getString("iconInline"), "iconInline");
                icon = inline.toSyntheticBrandIcon(id, version, false);
            } else {
                throw new JSONException("缺少字段 icon");
            }
            if (!entry.id().equals(id.toLowerCase(Locale.ROOT))
                    || entry.version() != version
                    || entry.officialVersion() != officialVersion
                    || entry.minPhoneVersionCode() != minPhone
                    || !entry.officialVersionName().equals(officialVersionName)
                    || entry.vehicleType() != packType) {
                throw new IOException("目录记录与验签后的品牌信息不一致");
            }
            if (entry.androidPackage() != null && !entry.androidPackage().equals(packageName)) {
                throw new IOException("目录记录的官方应用包名不一致");
            }
            if (!entry.iconPath().equals(icon.path())) {
                throw new IOException("目录图标路径与签名包不一致");
            }
            return new PreviewPack(id, name, version, minPhone, officialVersionName,
                    officialVersion, packageName, icon, verified.sha256(), packType);
        } catch (JSONException invalid) {
            String detail = invalid.getMessage();
            throw new IOException(detail == null || detail.isBlank() ? "预览适配包格式无效" : detail, invalid);
        }
    }

    static File loadOrFetchPreviewIcon(Context context, URL catalogUrl, BrandCatalog.Entry entry,
                                       boolean allowNetwork, BooleanSupplier cancelled) {
        return loadOrFetchPreviewIcon(BrandIcons.previewRoot(context), catalogUrl, entry, allowNetwork,
                System.currentTimeMillis(), cancelled, BrandIcons::inspect);
    }

    static File loadOrFetchPreviewIcon(File previewDir, URL catalogUrl, BrandCatalog.Entry entry,
                                       boolean allowNetwork, long nowMs, BooleanSupplier cancelled,
                                       BrandIcons.ImageVerifier verifier) {
        File cached = BrandIcons.verifiedPreviewCached(previewDir, entry, nowMs, verifier);
        if (cached != null || !allowNetwork || entry == null) return cached;
        String lockKey = entry.id() + "@v" + entry.version();
        Object lock = PREVIEW_FETCH_LOCKS.computeIfAbsent(lockKey, k -> new Object());
        try {
            synchronized (lock) {
                File rechecked = BrandIcons.verifiedPreviewCached(previewDir, entry, nowMs, verifier);
                if (rechecked != null) return rechecked;
                URL packUrl = entry.packageUrl(catalogUrl);
                byte[] envelope = BrandCatalog.fetch(packUrl, BrandPackStore.MAX_BYTES, catalogUrl, cancelled);
                PreviewPack preview = verifyPreviewPack(envelope, entry);
                BrandPack parsedPack = null;
                try {
                    parsedPack = BrandPackStore.verified(envelope);
                } catch (IOException ignored) {
                }
                final byte[] iconBytes;
                if (parsedPack != null && parsedPack.hasInlineIcon() && parsedPack.inlineIconBytes() != null) {
                    iconBytes = parsedPack.inlineIconBytes();
                } else {
                    URL iconUrl = BrandCatalog.resolve(catalogUrl, preview.icon().path());
                    iconBytes = BrandCatalog.fetch(iconUrl, BrandIcons.MAX_BYTES, catalogUrl, cancelled);
                }
                return BrandIcons.storePreview(previewDir, entry, envelope, iconBytes, nowMs, verifier);
            }
        } catch (IOException ignored) {
            return null;
        } finally {
            PREVIEW_FETCH_LOCKS.remove(lockKey, lock);
        }
    }

    static void verifyCatalogMatch(BrandCatalog.Entry entry, BrandPack pack) throws IOException {
        String expectedId = pack.id().toLowerCase(Locale.ROOT);
        if (!entry.id().equals(expectedId) || entry.version() != pack.version()
                || entry.officialVersion() != pack.officialVersion()
                || entry.minPhoneVersionCode() != pack.minPhoneVersionCode()
                || !entry.officialVersionName().equals(pack.officialVersionName())) {
            throw new IOException("目录记录与验签后的品牌信息不一致");
        }
        if (entry.vehicleType() != pack.vehicleType()) {
            throw new IOException("目录记录的车辆品类不一致");
        }
        if (entry.androidPackage() != null && !entry.androidPackage().equals(pack.packageName())) {
            throw new IOException("目录记录的官方应用包名不一致");
        }
    }

    /**
     * Resolves online catalog card actions directly from catalog/installed version metadata without
     * gating downloads or updates on whether the official brand App is installed on the phone.
     */
    static OnlineCardPlan resolveOnlineCard(BrandCatalog.Entry entry, int phoneVersionCode,
                                            BrandPack installedPack, boolean iconVerified,
                                            boolean currentBrand, TaskHandle activeTask) {
        boolean compatible = entry.minPhoneVersionCode() <= phoneVersionCode;
        boolean currentSame = installedPack != null && installedPack.version() == entry.version();
        boolean newerInstalled = installedPack != null && installedPack.version() > entry.version();
        boolean hasInstalledIconDigest = installedPack != null && installedPack.icon() != null;
        boolean needsSameVersionIconRepair = currentSame && hasInstalledIconDigest && !iconVerified;
        boolean legacyMissingIconDigest = currentSame && !hasInstalledIconDigest;
        boolean activeForBrand = activeTask != null
                && (activeTask.kind() == TaskKind.DOWNLOAD_PACK || activeTask.kind() == TaskKind.REPAIR_ICON)
                && entry.id().equals(activeTask.brandId());

        if (!compatible) {
            return new OnlineCardPlan(OnlineActionKind.UPGRADE_PHONE,
                    installedPack != null && !currentBrand, false);
        }
        if (newerInstalled) {
            return new OnlineCardPlan(OnlineActionKind.NEWER_INSTALLED, !currentBrand, false);
        }
        if (activeForBrand) {
            OnlineActionKind running = activeTask.kind() == TaskKind.REPAIR_ICON
                    ? OnlineActionKind.REPAIRING : OnlineActionKind.DOWNLOADING;
            return new OnlineCardPlan(running, false, false);
        }
        if (needsSameVersionIconRepair) {
            return new OnlineCardPlan(OnlineActionKind.REPAIR_ICON, !currentBrand, false);
        }
        if (legacyMissingIconDigest) {
            return new OnlineCardPlan(OnlineActionKind.LEGACY_NEEDS_UPDATE, !currentBrand, false);
        }
        if (currentSame && currentBrand) {
            return new OnlineCardPlan(OnlineActionKind.CURRENT, false, false);
        }
        if (currentSame) {
            return new OnlineCardPlan(OnlineActionKind.USE, false, false);
        }
        if (installedPack != null) {
            return new OnlineCardPlan(OnlineActionKind.UPDATE, !currentBrand, true);
        }
        return new OnlineCardPlan(OnlineActionKind.DOWNLOAD, false, true);
    }

    static String incompatibleUpgradePrompt(BrandCatalog.Entry entry) {
        if (entry != null && entry.isTwoWheel()) {
            return "请升级至新版口袋车控后添加两轮电动车（最低构建号 " + entry.minPhoneVersionCode() + "）";
        }
        int minCode = entry == null ? 0 : entry.minPhoneVersionCode();
        return "需要升级口袋车控（最低构建号 " + minCode + "）";
    }

    /**
     * Direct taps inside the in-app Brand Center can commit new packs, non-active brand updates,
     * and icon repairs immediately after signature verification, whereas external App Links, local
     * file imports, and active-brand updates (which reset car-control authorization) confirm first.
     */
    static boolean shouldAutoCommitDirectDownload(boolean confirmRequired, ImportOperation operation) {
        return !confirmRequired && (operation == ImportOperation.FIRST_IMPORT
                || operation == ImportOperation.UPDATE_OTHER_BRAND
                || operation == ImportOperation.REPAIR_ICON);
    }

    static String targetOfficialLabel(String officialVersionName, long officialVersion) {
        return officialVersionName == null || officialVersionName.isBlank()
                ? String.valueOf(officialVersion)
                : officialVersionName + "（" + officialVersion + "）";
    }

    static OperationPlan classifyOperation(BrandPack targetPack, boolean iconRepairOnly,
                                           BrandPack installedPack, boolean brandSelected, String currentBrandId) {
        return classifyOperation(targetPack, iconRepairOnly, false, installedPack, brandSelected, currentBrandId);
    }

    static OperationPlan classifyOperation(BrandPack targetPack, boolean iconRepairOnly, boolean allowCatalogRestore,
                                           BrandPack installedPack, boolean brandSelected, String currentBrandId) {
        String normalizedCurrent = brandSelected && currentBrandId != null ? currentBrandId : "";
        if (targetPack == null || !targetPack.hasVerifiedPayload()) {
            return new OperationPlan(ImportOperation.CONFLICT, "", 0, "", 0, "", normalizedCurrent, brandSelected);
        }
        int installedVersion = installedPack == null ? 0 : installedPack.version();
        String installedDigest = installedPack == null ? "" : installedPack.payloadSha256();
        if (iconRepairOnly) {
            boolean matchesInstalled = installedPack != null
                    && targetPack.id().equals(installedPack.id())
                    && targetPack.version() == installedPack.version()
                    && Objects.equals(targetPack.payloadSha256(), installedPack.payloadSha256())
                    && targetPack.icon() != null;
            return new OperationPlan(matchesInstalled ? ImportOperation.REPAIR_ICON : ImportOperation.CONFLICT,
                    targetPack.id(), targetPack.version(), targetPack.payloadSha256(),
                    installedVersion, installedDigest, normalizedCurrent, brandSelected);
        }
        if (installedPack == null) {
            return new OperationPlan(ImportOperation.FIRST_IMPORT,
                    targetPack.id(), targetPack.version(), targetPack.payloadSha256(),
                    0, "", normalizedCurrent, brandSelected);
        }
        if (targetPack.version() < installedPack.version()) {
            if (!allowCatalogRestore || !BrandPackStore.hasCompatibleOfficialIdentity(installedPack, targetPack)) {
                return new OperationPlan(ImportOperation.CONFLICT,
                        targetPack.id(), targetPack.version(), targetPack.payloadSha256(),
                        installedVersion, installedDigest, normalizedCurrent, brandSelected);
            }
            boolean restoresCurrent = brandSelected && targetPack.id().equals(normalizedCurrent);
            return new OperationPlan(
                    restoresCurrent ? ImportOperation.RESTORE_CATALOG_CURRENT : ImportOperation.RESTORE_CATALOG_OTHER,
                    targetPack.id(), targetPack.version(), targetPack.payloadSha256(),
                    installedVersion, installedDigest, normalizedCurrent, brandSelected);
        }
        if (targetPack.version() == installedPack.version()) {
            if (targetPack.equals(installedPack)) {
                return new OperationPlan(ImportOperation.ALREADY_INSTALLED,
                        targetPack.id(), targetPack.version(), targetPack.payloadSha256(),
                        installedVersion, installedDigest, normalizedCurrent, brandSelected);
            }
            if (allowCatalogRestore && BrandPackStore.hasCompatibleOfficialIdentity(installedPack, targetPack)) {
                boolean restoresCurrent = brandSelected && targetPack.id().equals(normalizedCurrent);
                return new OperationPlan(
                        restoresCurrent ? ImportOperation.RESTORE_CATALOG_CURRENT : ImportOperation.RESTORE_CATALOG_OTHER,
                        targetPack.id(), targetPack.version(), targetPack.payloadSha256(),
                        installedVersion, installedDigest, normalizedCurrent, brandSelected);
            }
            return new OperationPlan(ImportOperation.CONFLICT,
                    targetPack.id(), targetPack.version(), targetPack.payloadSha256(),
                    installedVersion, installedDigest, normalizedCurrent, brandSelected);
        }
        if (!BrandPackStore.hasCompatibleOfficialIdentity(installedPack, targetPack)) {
            return new OperationPlan(ImportOperation.CONFLICT,
                    targetPack.id(), targetPack.version(), targetPack.payloadSha256(),
                    installedVersion, installedDigest, normalizedCurrent, brandSelected);
        }
        boolean updatesCurrent = brandSelected && targetPack.id().equals(normalizedCurrent);
        return new OperationPlan(updatesCurrent ? ImportOperation.UPDATE_CURRENT_BRAND : ImportOperation.UPDATE_OTHER_BRAND,
                targetPack.id(), targetPack.version(), targetPack.payloadSha256(),
                installedVersion, installedDigest, normalizedCurrent, brandSelected);
    }

    static String confirmationNotice(ImportOperation operation) {
        return switch (operation) {
            case FIRST_IMPORT -> "导入后不会自动切换品牌或开启车控。";
            case UPDATE_CURRENT_BRAND -> "更新后将保留兼容的小组件绑定，原车控授权失效。请核对车辆后重新开启车控。";
            case UPDATE_OTHER_BRAND -> "仅更新该品牌适配包，当前品牌和车控授权不变。";
            case RESTORE_CATALOG_CURRENT -> "将覆盖本地测试包并恢复官网目录正式版本，原车控授权失效。请核对车辆后重新开启车控。";
            case RESTORE_CATALOG_OTHER -> "将覆盖该品牌本地测试包并恢复官网目录正式版本，当前品牌和车控授权不变。";
            case REPAIR_ICON -> "仅修复品牌图标，不改变绑定和车控授权。";
            case ALREADY_INSTALLED, CONFLICT -> "";
        };
    }

    static String confirmationButtonLabel(ImportOperation operation) {
        return switch (operation) {
            case FIRST_IMPORT -> "确认导入";
            case UPDATE_CURRENT_BRAND, UPDATE_OTHER_BRAND -> "确认更新";
            case RESTORE_CATALOG_CURRENT, RESTORE_CATALOG_OTHER -> "恢复正式版";
            case REPAIR_ICON -> "修复图标";
            case ALREADY_INSTALLED, CONFLICT -> "关闭";
        };
    }

    static List<String> deriveFeatures(BrandPack pack) {
        if (pack == null) return List.of();
        VehicleType type = pack.vehicleType();
        List<String> features = new ArrayList<>();
        features.add("车况");
        if (pack.controls() != null && pack.controls().foregroundLaunch()) {
            features.add(ForegroundLaunchPolicy.FEATURE_TAG);
        }
        if (pack.controls() != null) {
            if (pack.controls().actionLabels() != null && !pack.controls().actionLabels().isEmpty()) {
                for (var entry : pack.controls().actionLabels().entrySet()) {
                    if (!type.allowsAction(entry.getKey())) continue;
                    String label = type.sanitizeActionLabel(entry.getKey(), entry.getValue());
                    if (!label.isBlank() && !features.contains(label)) features.add(label);
                }
            } else if (pack.controls().labels() != null) {
                for (var entry : pack.controls().labels().entrySet()) {
                    if (!type.allowsAction(entry.getValue())) continue;
                    String label = type.sanitizeActionLabel(entry.getValue(), entry.getKey());
                    if (!label.isBlank() && !features.contains(label)) features.add(label);
                }
            }
        } else if (pack.ownerButtons() != null && !type.isTwoWheel()) {
            for (String label : pack.ownerButtons().featureLabels()) {
                if (!features.contains(label)) features.add(label);
            }
        }
        boolean hasControls = pack.controls() != null || pack.ownerButtons() != null;
        if (hasControls && MiHomeVoice.supported(pack.id() + "_EXTERNAL") && !features.contains("语音")) {
            features.add("语音");
        }
        boolean hasQuickTileAction = (pack.ownerButtons() != null && pack.ownerButtons().hasQuickTileAction())
                || (pack.controls() != null && pack.ownerButtons() == null
                        && ((pack.controls().actionLabels() != null
                                && pack.controls().actionLabels().keySet().stream()
                                        .filter(type::allowsAction)
                                        .anyMatch(a -> a == CarAction.UNLOCK || QuickTiles.supportedActions().contains(a)))
                        || (pack.controls().labels() != null
                                && pack.controls().labels().values().stream()
                                        .filter(type::allowsAction)
                                        .anyMatch(a -> a == CarAction.UNLOCK || QuickTiles.supportedActions().contains(a)))));
        if (hasQuickTileAction && !features.contains("快捷磁贴")) {
            features.add("快捷磁贴");
        }
        return List.copyOf(features);
    }

    static BrandPack commit(Context context, BrandPackStore store, BrandPackStore.Prepared prepared,
                            byte[] iconBytes) throws IOException {
        File iconFile = null;
        boolean created = false;
        byte[] effectiveIconBytes = iconBytes;
        if (effectiveIconBytes == null && prepared != null && prepared.pack() != null && prepared.pack().hasInlineIcon()) {
            effectiveIconBytes = prepared.pack().inlineIconBytes();
        }
        if (effectiveIconBytes != null && context != null) {
            File previous = BrandIcons.cached(context, prepared.pack());
            boolean existed = previous != null && previous.isFile();
            iconFile = BrandIcons.store(context, prepared.pack(), effectiveIconBytes);
            created = !existed;
        }
        try {
            BrandPack previous = store.installed(prepared.pack().id());
            BrandPack installed = store.commit(prepared);
            if (context != null) {
                ConfirmationCoordinator.resetForegroundLaunchOnPackUpgrade(
                        context.getSharedPreferences("garage", Context.MODE_PRIVATE), previous, installed);
            }
            BrandIcons.cleanup(context, store.installed());
            return installed;
        } catch (IOException failure) {
            if (created && iconFile != null) iconFile.delete();
            throw failure;
        }
    }

    static BrandPack.OfficialState targetOfficialState(Context context, BrandCatalog.Entry entry, BrandPack installedPack) {
        PackageManager packages = context.getPackageManager();
        if (installedPack != null && installedPack.version() == entry.version()) {
            return installedPack.officialState(packages);
        }
        if (entry.androidPackage() == null) {
            return new BrandPack.OfficialState(BrandPack.OfficialStatus.UNRECOGNIZED, 0, "");
        }
        try {
            var info = packages.getPackageInfo(entry.androidPackage(), 0);
            long installed = info.getLongVersionCode();
            String name = info.versionName == null ? "" : info.versionName;
            if (installedPack != null && entry.androidPackage().equals(installedPack.packageName())
                    && !packages.hasSigningCertificate(entry.androidPackage(),
                            decodeHex(installedPack.certificate()), PackageManager.CERT_INPUT_SHA256)) {
                return new BrandPack.OfficialState(BrandPack.OfficialStatus.UNRECOGNIZED, installed, name);
            }
            if (installed != entry.officialVersion()) {
                return new BrandPack.OfficialState(BrandPack.OfficialStatus.VERSION_MISMATCH, installed, name);
            }
            return new BrandPack.OfficialState(BrandPack.OfficialStatus.MATCHED, installed, name);
        } catch (PackageManager.NameNotFoundException missing) {
            return new BrandPack.OfficialState(BrandPack.OfficialStatus.NOT_INSTALLED, 0, "");
        }
    }

    private static byte[] decodeHex(String hex) {
        byte[] bytes = new byte[hex.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return bytes;
    }

    static BrandPack.OfficialState catalogOfficialState(Context context, BrandCatalog.Entry entry) {
        return targetOfficialState(context, entry, null);
    }

    static String officialVersionLabel(BrandPack pack) {
        return targetOfficialLabel(pack.officialVersionName(), pack.officialVersion());
    }

    static String officialShortStatus(BrandPack.OfficialState state) {
        return switch (state.status()) {
            case MATCHED -> "官方签名已验证";
            case NOT_INSTALLED -> "未安装";
            case VERSION_MISMATCH -> "官方签名已验证（当前 " + state.installedVersion() + "）";
            case UNRECOGNIZED -> "应用签名无法识别";
        };
    }

    static String officialComparisonMessage(BrandPack targetPack, BrandPack.OfficialState targetState,
                                            BrandPack installedPack, BrandPack.OfficialState installedState) {
        String targetMessage = officialMessage(targetPack, targetState);
        if (installedPack == null || installedState == null || installedPack.version() >= targetPack.version()) {
            return targetMessage;
        }
        return "目标规则（v" + targetPack.version() + "）：" + targetMessage
                + "\n已安装规则（v" + installedPack.version() + "）：参考官方样本 "
                + officialVersionLabel(installedPack) + " · " + officialShortStatus(installedState);
    }

    static String officialMessage(BrandPack pack, BrandPack.OfficialState state) {
        String versionLabel = officialVersionLabel(pack);
        return switch (state.status()) {
            case MATCHED -> "已安装正版官方 App " + versionLabel;
            case NOT_INSTALLED -> "未安装官方 App（" + pack.packageName() + "，参考样本 " + versionLabel + "）";
            case VERSION_MISMATCH -> "已安装正版官方 App " + (state.installedVersionName().isBlank()
                    ? String.valueOf(state.installedVersion()) : state.installedVersionName())
                    + "（" + state.installedVersion() + "，参考样本 " + versionLabel + "，不限制版本）";
            case UNRECOGNIZED -> "无法识别官方 App：包名 " + pack.packageName() + " 的签名证书与官方不一致";
        };
    }
}