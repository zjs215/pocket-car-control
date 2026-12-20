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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Manages bundled watch assets plus chunked car-artwork and control-icon downloads
 * with persistent SHA-256 metadata and bounded LRU file eviction.
 */
final class WatchAssetCache {
    static final int MAX_CONTROL_ICON_FILES = 24;
    private static final String CAR_IMAGE_BRAND_KEY = "carImageBrand";
    private static final String CAR_IMAGE_HASH_KEY = "car-image-hash";
    private static final String CAR_IMAGE_FILE_KEY = "car-image-file";
    private static final String CONTROL_ICON_CACHE_KEY = "control-icon-cache";

    record IconSyncTarget(String hash, int total) {}

    record CompletedIcon(String hash, Bitmap bitmap, boolean gridChanged) {}

    record CompletedCarImage(String hash, Bitmap bitmap, String errorDetail) {}

    private final Context context;
    private final SharedPreferences prefs;
    private final Map<String, Bitmap> bundledAssets = new HashMap<>();

    private String carImageHash = "";
    private String failedCarImageHash = "";
    private String imageSyncHash = "";
    private int imageSyncTotal;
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
        imageSyncChunks.clear();
    }

    void resetIconSync() {
        iconSyncHash = "";
        iconSyncTotal = 0;
        iconSyncChunks.clear();
    }

    void clearSessionQueues() {
        resetImageSync();
        resetIconSync();
        iconSyncQueue.clear();
    }

    void resetForBrandSwitch() {
        failedCarImageHash = "";
        carImageHash = "";
        clearSessionQueues();
        controlIconHashes.clear();
        controlIconTargets.clear();
        failedControlIconHashes.clear();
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
            imageSyncChunks.clear();
            return true;
        }
        return false;
    }

    boolean acceptCarImageChunk(String hash, int index, int total, String data) {
        if (!validChunk(imageSyncHash, imageSyncChunks.size(), imageSyncTotal, hash, index, total, data)) {
            return false;
        }
        imageSyncChunks.add(data);
        return true;
    }

    boolean isCarImageSyncComplete() {
        return imageSyncTotal > 0 && imageSyncChunks.size() >= imageSyncTotal;
    }

    CompletedCarImage finishCarImageSync(String brand) {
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
            String previousPath = prefs.getString(CAR_IMAGE_FILE_KEY, "");
            if (!previousPath.isEmpty() && !previousPath.equals(target.getAbsolutePath())) {
                //noinspection ResultOfMethodCallIgnored
                new File(previousPath).delete();
            }
            prefs.edit()
                    .putString(CAR_IMAGE_BRAND_KEY, brand)
                    .putString(CAR_IMAGE_HASH_KEY, completedHash)
                    .putString(CAR_IMAGE_FILE_KEY, target.getAbsolutePath())
                    .apply();
            carImageHash = completedHash;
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
        if (!matchesCachedBrand(brand, prefs.getString(CAR_IMAGE_BRAND_KEY, "GALAXY"))) return null;
        String hash = prefs.getString(CAR_IMAGE_HASH_KEY, "");
        String path = prefs.getString(CAR_IMAGE_FILE_KEY, "");
        if (hash.isEmpty() || path.isEmpty()) return null;
        File file = new File(path);
        if (!file.isFile()) return null;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath());
        if (bitmap != null) {
            carImageHash = hash;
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
