package com.otrong.carcontrol.phone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Manages built-in vehicle silhouettes ({@code sedan}, {@code suv}, {@code mpv}, {@code sport})
 * and per-brand user-imported custom album car images ({@code filesDir/custom_car_images/<brandId>.png}).
 *
 * <p>Architecture Redline: serves {@link CarImage.Packaged} strictly to {@code GarageApp.wireState()}
 * and {@code GarageApp.sendCarImageChunk()}, leaving {@code GalaxyWidgets.carImage()} completely untouched.
 */
final class CustomCarImageStore {
    static final String DIR_NAME = "custom_car_images";
    static final int MAX_DECODE_DIMENSION = 1280;

    private final File storeDir;
    private final Function<String, byte[]> assetLoader;
    private final Map<WearDialConfig.CarMode, byte[]> silhouetteBytesCache =
            new EnumMap<>(WearDialConfig.CarMode.class);
    private final Map<WearDialConfig.CarMode, CarImage.Packaged> silhouettePackagedCache =
            new EnumMap<>(WearDialConfig.CarMode.class);
    private final Map<String, byte[]> customBytesCache = new HashMap<>();
    private final Map<String, CarImage.Packaged> customPackagedCache = new HashMap<>();
    private final CarImage.Cache hashLookupCache = new CarImage.Cache(16);

    CustomCarImageStore(Context context) {
        this(new File(context.getFilesDir(), DIR_NAME), path -> readAssetBytes(context, path));
    }

    CustomCarImageStore(File storeDir, Function<String, byte[]> assetLoader) {
        this.storeDir = Objects.requireNonNull(storeDir, "storeDir");
        this.assetLoader = Objects.requireNonNull(assetLoader, "assetLoader");
    }

    static String safeBrandId(String brandId) {
        if (brandId == null || brandId.trim().isEmpty()) return "GALAXY";
        String cleaned = brandId.trim().replaceAll("[^A-Za-z0-9_-]", "_");
        return cleaned.isEmpty() ? "GALAXY" : cleaned;
    }

    File fileForBrand(String brandId) {
        return new File(storeDir, safeBrandId(brandId) + ".png");
    }

    synchronized boolean hasCustomImage(String brandId) {
        String key = safeBrandId(brandId);
        if (customBytesCache.containsKey(key)) return true;
        File file = fileForBrand(key);
        return file.isFile() && file.length() > 0;
    }

    synchronized byte[] readCustomPngBytes(String brandId) {
        String key = safeBrandId(brandId);
        byte[] cached = customBytesCache.get(key);
        if (cached != null) return cached;
        File file = fileForBrand(key);
        if (!file.isFile()) return null;
        try {
            byte[] bytes = Files.readAllBytes(file.toPath());
            if (bytes.length == 0) return null;
            CarImage.Packaged packaged = CarImage.packagePng(bytes);
            if (packaged == null) return null;
            customBytesCache.put(key, bytes);
            customPackagedCache.put(key, packaged);
            hashLookupCache.remember(packaged);
            return bytes;
        } catch (IOException ignored) {
            return null;
        }
    }

    synchronized CarImage.Packaged saveCustomPngBytes(String brandId, byte[] pngBytes) throws IOException {
        if (pngBytes == null || pngBytes.length == 0) {
            throw new IOException("Empty custom car image bytes");
        }
        CarImage.Packaged packaged = CarImage.packagePng(pngBytes);
        if (packaged == null) {
            throw new IOException("Custom car image exceeds wearable chunk budget");
        }
        if (!storeDir.exists() && !storeDir.mkdirs()) {
            throw new IOException("Unable to create custom car image directory");
        }
        String key = safeBrandId(brandId);
        File target = fileForBrand(key);
        File temp = new File(storeDir, key + ".png.tmp");
        Files.write(temp.toPath(), pngBytes);
        Files.move(temp.toPath(), target.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        byte[] copy = pngBytes.clone();
        customBytesCache.put(key, copy);
        customPackagedCache.put(key, packaged);
        hashLookupCache.remember(packaged);
        return packaged;
    }

    synchronized boolean clearCustomImage(String brandId) {
        String key = safeBrandId(brandId);
        customBytesCache.remove(key);
        customPackagedCache.remove(key);
        File file = fileForBrand(key);
        return file.exists() && file.delete();
    }

    synchronized byte[] silhouettePngBytes(WearDialConfig.CarMode mode) {
        if (mode == null || !mode.isBuiltinSilhouette()) return null;
        byte[] cached = silhouetteBytesCache.get(mode);
        if (cached != null) return cached;
        String assetPath = mode.silhouetteAssetPath();
        if (assetPath == null) return null;
        byte[] loaded = assetLoader.apply(assetPath);
        if (loaded == null || loaded.length == 0) return null;
        CarImage.Packaged packaged = CarImage.packagePng(loaded);
        if (packaged == null) return null;
        silhouetteBytesCache.put(mode, loaded);
        silhouettePackagedCache.put(mode, packaged);
        hashLookupCache.remember(packaged);
        return loaded;
    }

    synchronized CarImage.Packaged packagedForMode(String brandId, WearDialConfig.CarMode mode) {
        if (mode == null) return null;
        if (mode.isBuiltinSilhouette()) {
            if (!silhouettePackagedCache.containsKey(mode)) {
                silhouettePngBytes(mode);
            }
            return silhouettePackagedCache.get(mode);
        }
        if (mode == WearDialConfig.CarMode.CUSTOM) {
            String key = safeBrandId(brandId);
            if (!customPackagedCache.containsKey(key)) {
                readCustomPngBytes(key);
            }
            return customPackagedCache.get(key);
        }
        return null;
    }

    synchronized CarImage.Packaged packagedByHash(String brandId, WearDialConfig.CarMode activeMode, String hash) {
        if (hash == null || hash.isEmpty()) return null;
        CarImage.Packaged fromCache = hashLookupCache.get(hash);
        if (fromCache != null) return fromCache;
        CarImage.Packaged active = packagedForMode(brandId, activeMode);
        if (active != null && hash.equals(active.hash())) return active;
        CarImage.Packaged custom = packagedForMode(brandId, WearDialConfig.CarMode.CUSTOM);
        if (custom != null && hash.equals(custom.hash())) return custom;
        for (WearDialConfig.CarMode candidate : WearDialConfig.CarMode.values()) {
            if (!candidate.isBuiltinSilhouette()) continue;
            CarImage.Packaged silhouette = packagedForMode(brandId, candidate);
            if (silhouette != null && hash.equals(silhouette.hash())) return silhouette;
        }
        return null;
    }

    synchronized byte[] previewPngBytes(String brandId, WearDialConfig.CarMode mode) {
        if (mode == null || mode.disablesCarImage()) return null;
        if (mode.isBuiltinSilhouette()) return silhouettePngBytes(mode);
        if (mode == WearDialConfig.CarMode.CUSTOM) return readCustomPngBytes(brandId);
        return null;
    }

    static CarImage.CustomImportResult decodeAndNormalizeUri(Context context, Uri uri) throws IOException {
        if (context == null || uri == null) return null;
        int exifOrientation = ExifInterface.ORIENTATION_NORMAL;
        try (InputStream exifStream = context.getContentResolver().openInputStream(uri)) {
            if (exifStream != null) {
                ExifInterface exif = new ExifInterface(exifStream);
                exifOrientation = exif.getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            }
        } catch (Exception ignored) {
            // Non-JPEG formats (PNG/WebP) may not carry EXIF headers.
        }

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream boundsStream = context.getContentResolver().openInputStream(uri)) {
            if (boundsStream == null) return null;
            BitmapFactory.decodeStream(boundsStream, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

        int sampleSize = 1;
        while ((bounds.outWidth / sampleSize) > MAX_DECODE_DIMENSION
                || (bounds.outHeight / sampleSize) > MAX_DECODE_DIMENSION) {
            sampleSize *= 2;
        }

        BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
        decodeOpts.inSampleSize = sampleSize;
        decodeOpts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded;
        try (InputStream imageStream = context.getContentResolver().openInputStream(uri)) {
            if (imageStream == null) return null;
            decoded = BitmapFactory.decodeStream(imageStream, null, decodeOpts);
        }
        if (decoded == null) return null;

        Bitmap oriented = applyExifOrientation(decoded, exifOrientation);
        if (oriented != decoded) decoded.recycle();
        try {
            Bitmap argb = oriented.getConfig() == Bitmap.Config.ARGB_8888
                    ? oriented
                    : oriented.copy(Bitmap.Config.ARGB_8888, false);
            try {
                return CarImage.normalizeCustomBitmapToPng(argb);
            } finally {
                if (argb != oriented && argb != null) argb.recycle();
            }
        } finally {
            oriented.recycle();
        }
    }

    private static Bitmap applyExifOrientation(Bitmap bitmap, int orientation) {
        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f);
            case ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f);
            case ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f);
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f);
            case ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f);
            default -> {
                return bitmap;
            }
        }
        Bitmap transformed = Bitmap.createBitmap(
                bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
        return transformed != null ? transformed : bitmap;
    }

    private static byte[] readAssetBytes(Context context, String assetPath) {
        try (InputStream in = context.getAssets().open(assetPath)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (IOException ignored) {
            return null;
        }
    }
}
