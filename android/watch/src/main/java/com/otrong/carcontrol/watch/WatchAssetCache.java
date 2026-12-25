package com.otrong.carcontrol.watch;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Manages bundled watch assets plus chunked car-artwork and control-icon downloads
 * with persistent SHA-256 metadata, multi-brand bounded LRU eviction, and resumable transfers.
 */
final class WatchAssetCache {
    static final int MAX_CONTROL_ICON_FILES = 24;
    static final int MAX_CAR_IMAGE_BRANDS = 4;
    static final int CAR_IMAGE_SYNC_RETRIES = 2;
    private static final String CAR_IMAGE_BRAND_KEY = "carImageBrand";
    private static final String CAR_IMAGE_HASH_KEY = "car-image-hash";
    private static final String CAR_IMAGE_FILE_KEY = "car-image-file";
    private static final String CAR_IMAGE_CACHE_KEY = "car-image-cache";
    private static final String CONTROL_ICON_CACHE_KEY = "control-icon-cache";

    record IconSyncTarget(String hash, int total) {}

    record CompletedIcon(String hash, Bitmap bitmap, boolean gridChanged) {}

    record CompletedCarImage(String hash, Bitmap bitmap, String errorDetail) {}

    record CachedCarEntry(String hash, String path) {}

    private final Context context;
    private final SharedPreferences prefs;
    private final Map<String, Bitmap> bundledAssets = new HashMap<>();

    private String carImageHash = "";
    private String failedCarImageHash = "";
    private String carImageFailureHash = "";
    private int carImageFailureCount;
    private String imageSyncHash = "";
    private int imageSyncTotal;
    private boolean imageSyncPaused;
    private final List<String> imageSyncChunks = new ArrayList<>();

    private final Map<String, String> controlIconHashes = new LinkedHashMap<>();
    private final Map<String, String> controlIconTargets = new LinkedHashMap<>();
    private final Map<String, String> controlIconFiles = new LinkedHashMap<>();
    private final List<String> controlIconOrder = new ArrayList<>();
    private final Map<String, Bitmap> controlIconBitmaps = new LinkedHashMap<>();
    private final List<String> failedControlIconHashes = new ArrayList<>();
    private final List<IconSyncTarget> iconSyncQueue = new ArrayList<>();
    private String iconSyncHash = "";
    private int iconSyncTotal;
    private final List<String> iconSyncChunks = new ArrayList<>();

    WatchAssetCache(Context context, SharedPreferences prefs) {
        this.context = context;
        this.prefs = prefs;
    }

    static boolean validChunk(String expectedHash, int expectedIndex, int expectedTotal,
                              String hash, int index, int total, String data) {
        return !expectedHash.isEmpty()
                && expectedHash.equals(hash)
                && index == expectedIndex
                && total > 0
                && total == expectedTotal
                && data != null
                && !data.isEmpty();
    }

    static String selectEvictionVictim(List<String> order, Collection<String> activeHashes) {
        if (order.isEmpty()) return null;
        for (String candidate : order) {
            if (!activeHashes.contains(candidate)) {
                return candidate;
            }
        }
        return order.get(0);
    }

    String carImageHash() {
        return carImageHash;
    }

    String imageSyncHash() {
        return imageSyncHash;
    }

    boolean hasRunnableCarImageSync() {
        return !imageSyncHash.isEmpty() && !imageSyncPaused;
    }

    int imageSyncChunkCount() {
        return imageSyncChunks.size();
    }

    String iconSyncHash() {
        return iconSyncHash;
    }

    int iconSyncChunkCount() {
        return iconSyncChunks.size();
    }

    String iconHashForAction(String action) {
        return action == null ? null : controlIconHashes.get(action);
    }

    void resetImageSync() {
        imageSyncHash = "";
        imageSyncTotal = 0;
        imageSyncPaused = false;
        imageSyncChunks.clear();
    }

    void pauseImageSync() {
        if (!imageSyncHash.isEmpty()) {
            imageSyncPaused = true;
        }
    }

    void clearCarImageFailures() {
        failedCarImageHash = "";
        carImageFailureHash = "";
        carImageFailureCount = 0;
    }

    void failCarImageSync(boolean dropProgress) {
        String failedHash = imageSyncHash;
        if (!failedHash.isEmpty()) {
            int count = failedHash.equals(carImageFailureHash) ? carImageFailureCount + 1 : 1;
            carImageFailureHash = failedHash;
            carImageFailureCount = count;
            if (count >= CAR_IMAGE_SYNC_RETRIES) {
                failedCarImageHash = failedHash;
                resetImageSync();
            } else if (dropProgress) {
                resetImageSync();
            } else {
                imageSyncPaused = true;
            }
        } else {
            resetImageSync();
        }
    }

    void resetIconSync() {
        iconSyncHash = "";
        iconSyncTotal = 0;
        iconSyncChunks.clear();
    }

    void clearSessionQueues() {
        pauseImageSync();
        resetIconSync();
        iconSyncQueue.clear();
    }

    void resetForBrandSwitch() {
        clearCarImageFailures();
        carImageHash = "";
        resetImageSync();
        resetIconSync();
        iconSyncQueue.clear();
        controlIconHashes.clear();
        controlIconTargets.clear();
        failedControlIconHashes.clear();
    }

    static LinkedHashMap<String, CachedCarEntry> parseCarImageIndex(String rawJson,
                                                                    String legacyBrand,
                                                                    String legacyHash,
                                                                    String legacyPath) {
        LinkedHashMap<String, CachedCarEntry> index = new LinkedHashMap<>();
        if (rawJson != null && !rawJson.isEmpty()) {
            try {
                JSONObject parsed = new JSONObject(rawJson);
                JSONObject entries = parsed.optJSONObject("entries");
                JSONArray order = parsed.optJSONArray("order");
                if (entries != null) {
                    if (order != null) {
                        for (int i = 0; i < order.length(); i++) {
                            String brand = order.optString(i);
                            putValidCarEntry(index, brand, entries.optJSONObject(brand));
                        }
                    }
                    var keys = entries.keys();
                    while (keys.hasNext()) {
                        String brand = keys.next();
                        if (!index.containsKey(brand)) {
                            putValidCarEntry(index, brand, entries.optJSONObject(brand));
                        }
                    }
                }
            } catch (JSONException ignored) {
            }
        }
        if (legacyBrand != null && !legacyBrand.isEmpty()
                && legacyHash != null && !legacyHash.isEmpty()
                && legacyPath != null && !legacyPath.isEmpty()
                && !index.containsKey(legacyBrand)) {
            index.put(legacyBrand, new CachedCarEntry(legacyHash, legacyPath));
        }
        return index;
    }

    private static void putValidCarEntry(LinkedHashMap<String, CachedCarEntry> index, String brand, JSONObject obj) {
        if (brand == null || brand.isEmpty() || obj == null) return;
        String hash = obj.optString("hash");
        String path = obj.optString("path");
        if (hash.isEmpty() || path.isEmpty()) return;
        index.remove(brand);
        index.put(brand, new CachedCarEntry(hash, path));
    }

    static List<String> recordBrandCarEntry(LinkedHashMap<String, CachedCarEntry> index,
                                            String brand,
                                            String hash,
                                            String path,
                                            int maxBrands) {
        List<String> stalePaths = new ArrayList<>();
        if (brand == null || brand.isEmpty() || hash == null || hash.isEmpty() || path == null || path.isEmpty()) {
            return stalePaths;
        }
        CachedCarEntry previous = index.remove(brand);
        if (previous != null && !previous.path().isEmpty()) {
            stalePaths.add(previous.path());
        }
        index.put(brand, new CachedCarEntry(hash, path));
        while (index.size() > maxBrands) {
            String oldestBrand = index.keySet().iterator().next();
            CachedCarEntry evicted = index.remove(oldestBrand);
            if (evicted != null && !evicted.path().isEmpty()) {
                stalePaths.add(evicted.path());
            }
        }
        Set<String> activePaths = new HashSet<>();
        for (CachedCarEntry entry : index.values()) {
            activePaths.add(entry.path());
        }
        List<String> unreferenced = new ArrayList<>();
        for (String candidate : stalePaths) {
            if (!activePaths.contains(candidate) && !unreferenced.contains(candidate)) {
                unreferenced.add(candidate);
            }
        }
        return unreferenced;
    }

    private LinkedHashMap<String, CachedCarEntry> readCarImageIndex() {
        return parseCarImageIndex(
                prefs.getString(CAR_IMAGE_CACHE_KEY, ""),
                prefs.getString(CAR_IMAGE_BRAND_KEY, ""),
                prefs.getString(CAR_IMAGE_HASH_KEY, ""),
                prefs.getString(CAR_IMAGE_FILE_KEY, ""));
    }

    private void writeCarImageIndex(LinkedHashMap<String, CachedCarEntry> index) {
        SharedPreferences.Editor editor = prefs.edit();
        if (index.isEmpty()) {
            editor.remove(CAR_IMAGE_CACHE_KEY)
                    .remove(CAR_IMAGE_BRAND_KEY)
                    .remove(CAR_IMAGE_HASH_KEY)
                    .remove(CAR_IMAGE_FILE_KEY)
                    .apply();
            return;
        }
        try {
            JSONObject entriesObj = new JSONObject();
            JSONArray orderArr = new JSONArray();
            String latestBrand = "";
            CachedCarEntry latestEntry = null;
            for (Map.Entry<String, CachedCarEntry> item : index.entrySet()) {
                latestBrand = item.getKey();
                latestEntry = item.getValue();
                orderArr.put(latestBrand);
                entriesObj.put(latestBrand, new JSONObject()
                        .put("hash", latestEntry.hash())
                        .put("path", latestEntry.path()));
            }
            editor.putString(CAR_IMAGE_CACHE_KEY, new JSONObject()
                    .put("entries", entriesObj)
                    .put("order", orderArr)
                    .toString());
            if (latestEntry != null) {
                editor.putString(CAR_IMAGE_BRAND_KEY, latestBrand)
                        .putString(CAR_IMAGE_HASH_KEY, latestEntry.hash())
                        .putString(CAR_IMAGE_FILE_KEY, latestEntry.path());
            }
            editor.apply();
        } catch (JSONException ignored) {
        }
    }

    static String carCacheKey(String brand, String vehicleId) {
        String safeBrand = (brand == null || brand.isEmpty()) ? "GALAXY" : brand;
        String safeVid = vehicleId == null ? "" : vehicleId.trim();
        return safeVid.isEmpty() ? safeBrand : (safeBrand + "#" + safeVid);
    }

    boolean clearCachedCarImageForVehicle(String brand, String vehicleId) {
        boolean cleared = clearCachedCarImageForBrand(carCacheKey(brand, vehicleId));
        if (vehicleId != null && !vehicleId.trim().isEmpty()) {
            cleared = clearCachedCarImageForBrand(brand) || cleared;
        }
        return cleared;
    }

    boolean clearCachedCarImageForBrand(String brand) {
        resetImageSync();
        boolean cleared = !carImageHash.isEmpty();
        carImageHash = "";
        clearCarImageFailures();
        if (brand == null || brand.isEmpty()) return cleared;
        LinkedHashMap<String, CachedCarEntry> index = readCarImageIndex();
        CachedCarEntry removed = index.remove(brand);
        if (removed != null) {
            boolean stillReferenced = index.values().stream().anyMatch(entry -> removed.path().equals(entry.path()));
            if (!stillReferenced && !removed.path().isEmpty()) {
                //noinspection ResultOfMethodCallIgnored
                new File(removed.path()).delete();
            }
            writeCarImageIndex(index);
            cleared = true;
        }
        return cleared;
    }

    boolean offerCarImageSync(String imgHash, int imgChunks) {
        if (imgHash == null || imgHash.isEmpty() || imgChunks <= 0
                || imgHash.equals(carImageHash) || imgHash.equals(failedCarImageHash)) {
            resetImageSync();
            return false;
        }
        if (!imgHash.equals(imageSyncHash) || imgChunks != imageSyncTotal) {
            imageSyncHash = imgHash;
            imageSyncTotal = imgChunks;
            imageSyncPaused = false;
            imageSyncChunks.clear();
            return true;
        }
        if (imageSyncPaused) {
            imageSyncPaused = false;
        }
        return false;
    }

    boolean acceptCarImageChunk(String hash, int index, int total, String data) {
        if (!validChunk(imageSyncHash, imageSyncChunks.size(), imageSyncTotal, hash, index, total, data)) {
            return false;
        }
        imageSyncChunks.add(data);
        carImageFailureHash = "";
        carImageFailureCount = 0;
        return true;
    }

    boolean isCarImageSyncComplete() {
        return imageSyncTotal > 0 && imageSyncChunks.size() >= imageSyncTotal;
    }

    CompletedCarImage finishCarImageSync(String brand) {
        return finishCarImageSync(brand, "");
    }

    CompletedCarImage finishCarImageSync(String brand, String vehicleId) {
        String completedHash = imageSyncHash;
        String joined = String.join("", imageSyncChunks);
        resetImageSync();
        try {
            byte[] png = Base64.decode(joined, Base64.DEFAULT);
            Bitmap bitmap = BitmapFactory.decodeByteArray(png, 0, png.length);
            if (bitmap == null) {
                failedCarImageHash = completedHash;
                return new CompletedCarImage(completedHash, null, "decode_null");
            }
            File target = new File(context.getFilesDir(), "car_" + completedHash + ".png");
            try (FileOutputStream out = new FileOutputStream(target)) {
                out.write(png);
            }
            String cacheKey = carCacheKey(brand, vehicleId);
            LinkedHashMap<String, CachedCarEntry> index = readCarImageIndex();
            List<String> stalePaths = recordBrandCarEntry(
                    index, cacheKey, completedHash, target.getAbsolutePath(), MAX_CAR_IMAGE_BRANDS);
            for (String stalePath : stalePaths) {
                //noinspection ResultOfMethodCallIgnored
                new File(stalePath).delete();
            }
            writeCarImageIndex(index);
            carImageHash = completedHash;
            clearCarImageFailures();
            return new CompletedCarImage(completedHash, bitmap, null);
        } catch (IllegalArgumentException | IOException failed) {
            failedCarImageHash = completedHash;
            return new CompletedCarImage(completedHash, null, failed.getClass().getSimpleName());
        }
    }

    static boolean matchesCachedBrand(String activeBrand, String cachedBrand) {
        return activeBrand != null && !activeBrand.isEmpty() && activeBrand.equals(cachedBrand);
    }

    Bitmap loadCachedCarImage(String brand) {
        return loadCachedCarImage(brand, "");
    }

    Bitmap loadCachedCarImage(String brand, String vehicleId) {
        if (brand == null || brand.isEmpty()) return null;
        LinkedHashMap<String, CachedCarEntry> index = readCarImageIndex();
        String key = carCacheKey(brand, vehicleId);
        CachedCarEntry entry = index.get(key);
        if (entry == null && !key.equals(brand)) {
            boolean hasVehicleScopedSibling = false;
            String prefix = brand + "#";
            for (String existingKey : index.keySet()) {
                if (existingKey != null && existingKey.startsWith(prefix)) {
                    hasVehicleScopedSibling = true;
                    break;
                }
            }
            if (!hasVehicleScopedSibling) {
                entry = index.get(brand);
            }
        }
        if (entry == null) return null;
        File file = new File(entry.path());
        if (!file.isFile()) {
            index.remove(key);
            writeCarImageIndex(index);
            return null;
        }
        Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath());
        if (bitmap != null) {
            carImageHash = entry.hash();
        }
        return bitmap;
    }

    void loadCachedControlIcons(String brand) {
        String raw = prefs.getString(CONTROL_ICON_CACHE_KEY, "");
        if (raw.isEmpty()) return;
        try {
            JSONObject saved = new JSONObject(raw);
            JSONObject filesObj = saved.optJSONObject("files");
            JSONArray orderArr = saved.optJSONArray("order");
            if (filesObj != null) {
                if (orderArr != null) {
                    for (int i = 0; i < orderArr.length(); i++) {
                        String hash = orderArr.optString(i);
                        String path = filesObj.optString(hash);
                        if (!hash.isEmpty() && !path.isEmpty() && new File(path).isFile()
                                && !controlIconFiles.containsKey(hash)) {
                            controlIconFiles.put(hash, path);
                            controlIconOrder.add(hash);
                        }
                    }
                }
                var keys = filesObj.keys();
                while (keys.hasNext()) {
                    String hash = keys.next();
                    String path = filesObj.optString(hash);
                    if (!hash.isEmpty() && !path.isEmpty() && new File(path).isFile()
                            && !controlIconFiles.containsKey(hash)) {
                        controlIconFiles.put(hash, path);
                        controlIconOrder.add(hash);
                    }
                }
            }
            if (brand.equals(saved.optString("brand", "GALAXY"))) {
                JSONObject actionsObj = saved.optJSONObject("actions");
                if (actionsObj != null) {
                    var actionKeys = actionsObj.keys();
                    while (actionKeys.hasNext()) {
                        String action = actionKeys.next();
                        String hash = actionsObj.optString(action);
                        if (!hash.isEmpty() && controlIconFiles.containsKey(hash)) {
                            controlIconHashes.put(action, hash);
                        }
                    }
                }
            }
        } catch (JSONException ignored) {
        }
    }

    private void persistControlIconCache(String brand) {
        try {
            JSONObject filesObj = new JSONObject();
            JSONArray orderArr = new JSONArray();
            for (String hash : controlIconOrder) {
                String path = controlIconFiles.get(hash);
                if (path != null && !path.isEmpty()) {
                    filesObj.put(hash, path);
                    orderArr.put(hash);
                }
            }
            JSONObject actionsObj = new JSONObject();
            for (Map.Entry<String, String> entry : controlIconHashes.entrySet()) {
                if (controlIconFiles.containsKey(entry.getValue())) {
                    actionsObj.put(entry.getKey(), entry.getValue());
                }
            }
            prefs.edit().putString(CONTROL_ICON_CACHE_KEY, new JSONObject()
                    .put("brand", brand)
                    .put("actions", actionsObj)
                    .put("files", filesObj)
                    .put("order", orderArr)
                    .toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    boolean syncActionIconMetadata(String brand, List<String> mapped, JSONObject rawIcons) {
        if (rawIcons == null) return false;
        iconSyncQueue.clear();
        List<String> seenHashes = new ArrayList<>();
        boolean changed = false;
        for (String action : mapped) {
            JSONArray entry = rawIcons.optJSONArray(action);
            if (entry == null || entry.length() < 2) continue;
            String hash = entry.optString(0);
            int total = entry.optInt(1, 0);
            if (hash.isEmpty() || total <= 0) continue;
            controlIconTargets.put(action, hash);
            String cachedPath = controlIconFiles.get(hash);
            if (cachedPath != null && new File(cachedPath).isFile()) {
                if (!hash.equals(controlIconHashes.get(action))) {
                    controlIconHashes.put(action, hash);
                    changed = true;
                }
            } else if (!failedControlIconHashes.contains(hash) && !seenHashes.contains(hash)) {
                seenHashes.add(hash);
                iconSyncQueue.add(new IconSyncTarget(hash, total));
            }
        }
        if (changed) {
            persistControlIconCache(brand);
        }
        return changed;
    }

    boolean prepareNextControlIconSync() {
        if (!iconSyncHash.isEmpty()) return false;
        while (!iconSyncQueue.isEmpty()) {
            IconSyncTarget next = iconSyncQueue.remove(0);
            if (next.hash().isEmpty() || controlIconFiles.containsKey(next.hash())
                    || failedControlIconHashes.contains(next.hash())) {
                continue;
            }
            iconSyncHash = next.hash();
            iconSyncTotal = next.total();
            iconSyncChunks.clear();
            return true;
        }
        return false;
    }

    boolean acceptControlIconChunk(String hash, int index, int total, String data) {
        if (!validChunk(iconSyncHash, iconSyncChunks.size(), iconSyncTotal, hash, index, total, data)) {
            return false;
        }
        iconSyncChunks.add(data);
        return true;
    }

    boolean isControlIconSyncComplete() {
        return iconSyncTotal > 0 && iconSyncChunks.size() >= iconSyncTotal;
    }

    CompletedIcon finishControlIconSync(String brand, List<String> mapped) {
        String completedHash = iconSyncHash;
        String joined = String.join("", iconSyncChunks);
        resetIconSync();
        try {
            byte[] png = Base64.decode(joined, Base64.DEFAULT);
            Bitmap bitmap = BitmapFactory.decodeByteArray(png, 0, png.length);
            if (bitmap == null) {
                failedControlIconHashes.add(completedHash);
                return new CompletedIcon(completedHash, null, false);
            }
            File target = new File(context.getFilesDir(), "cicon_" + completedHash + ".png");
            try (FileOutputStream out = new FileOutputStream(target)) {
                out.write(png);
            }
            controlIconBitmaps.put(completedHash, bitmap);
            controlIconFiles.put(completedHash, target.getAbsolutePath());
            controlIconOrder.remove(completedHash);
            controlIconOrder.add(completedHash);
            while (controlIconOrder.size() > MAX_CONTROL_ICON_FILES) {
                String victim = selectEvictionVictim(controlIconOrder, controlIconHashes.values());
                if (victim == null) break;
                controlIconOrder.remove(victim);
                String oldPath = controlIconFiles.remove(victim);
                controlIconBitmaps.remove(victim);
                if (oldPath != null && !oldPath.isEmpty()) {
                    //noinspection ResultOfMethodCallIgnored
                    new File(oldPath).delete();
                }
            }
            boolean changed = false;
            for (String action : mapped) {
                if (completedHash.equals(controlIconTargets.get(action))) {
                    controlIconHashes.put(action, completedHash);
                    changed = true;
                }
            }
            persistControlIconCache(brand);
            return new CompletedIcon(completedHash, bitmap, changed);
        } catch (IllegalArgumentException | IOException failed) {
            failedControlIconHashes.add(completedHash);
            return new CompletedIcon(completedHash, null, false);
        }
    }

    Bitmap controlIconBitmap(String brand, String action) {
        if (action == null || action.isEmpty()) return null;
        String hash = controlIconHashes.get(action);
        if (hash == null || hash.isEmpty()) return null;
        Bitmap cached = controlIconBitmaps.get(hash);
        if (cached != null && !cached.isRecycled()) return cached;
        String path = controlIconFiles.get(hash);
        if (path == null || path.isEmpty()) return null;
        File file = new File(path);
        if (!file.isFile()) {
            controlIconFiles.remove(hash);
            controlIconOrder.remove(hash);
            controlIconHashes.remove(action);
            persistControlIconCache(brand);
            return null;
        }
        Bitmap decoded = BitmapFactory.decodeFile(file.getAbsolutePath());
        if (decoded != null) controlIconBitmaps.put(hash, decoded);
        return decoded;
    }

    Bitmap assetBitmap(String name) {
        if (name == null || name.isEmpty()) return null;
        Bitmap cached = bundledAssets.get(name);
        if (cached != null) return cached;
        try (InputStream stream = context.getAssets().open(name)) {
            Bitmap bitmap = BitmapFactory.decodeStream(stream);
            if (bitmap != null) bundledAssets.put(name, bitmap);
            return bitmap;
        } catch (IOException ignored) {
            return null;
        }
    }
}
