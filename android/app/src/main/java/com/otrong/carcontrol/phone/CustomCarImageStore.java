package com.otrong.carcontrol.phone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Manages per-vehicle (and legacy per-brand) user-imported custom album car images
 * ({@code filesDir/custom_car_images/<vehicleId_or_brandId>.png}).
 *
 * <p>Architecture Redline: serves {@link CarImage.Packaged} strictly to {@code GarageApp.wireState()}
 * and {@code GarageApp.sendCarImageChunk()}, leaving {@code GalaxyWidgets.carImage()} completely untouched.
 */
final class CustomCarImageStore {
    static final String DIR_NAME = "custom_car_images";
    static final int MAX_DECODE_DIMENSION = 1280;

    private final File storeDir;
    private final Map<String, byte[]> customBytesCache = new HashMap<>();
    private final Map<String, CarImage.Packaged> customPackagedCache = new HashMap<>();
    private final Map<String, CarImage.Packaged> customLitePackagedCache = new HashMap<>();
    private final Map<String, CarImage.Packaged> customHeadlightCropCache = new HashMap<>();
    private final CarImage.Cache hashLookupCache = new CarImage.Cache(24);

    CustomCarImageStore(Context context) {
        this(new File(context.getFilesDir(), DIR_NAME));
    }

    CustomCarImageStore(File storeDir) {
        this.storeDir = Objects.requireNonNull(storeDir, "storeDir");
    }

    static String safeBrandId(String brandId) {
        if (brandId == null || brandId.trim().isEmpty()) return "GALAXY";
        String cleaned = brandId.trim().replaceAll("[^A-Za-z0-9_-]", "_");
        return cleaned.isEmpty() ? "GALAXY" : cleaned;
    }

    static String safeVehicleKey(String vehicleId, String fallbackBrandId) {
        if (vehicleId != null && !vehicleId.trim().isEmpty()) {
            String cleaned = vehicleId.trim().replaceAll("[^A-Za-z0-9_-]", "_");
            if (!cleaned.isEmpty()) return cleaned;
        }
        return safeBrandId(fallbackBrandId);
    }

    /**
     * Restricts legacy {@code <brandId>.png} fallback strictly to empty vehicle IDs or the
     * deterministically migrated v1 vehicle ({@code veh_<brandId>}) so a newly added 2nd vehicle
     * of the same brand never inherits Vehicle 1's legacy custom car artwork.
     */
    static boolean allowsLegacyBrandFallback(String vehicleId, String fallbackBrandId) {
        if (fallbackBrandId == null || fallbackBrandId.isBlank()) return false;
        if (vehicleId == null || vehicleId.isBlank()) return true;
        String trimmedVeh = vehicleId.trim();
        if (trimmedVeh.equalsIgnoreCase(fallbackBrandId.trim())) return true;
        return trimmedVeh.equals(VehicleProfile.deterministicMigratedId(fallbackBrandId));
    }

    File fileForBrand(String brandId) {
        return new File(storeDir, safeBrandId(brandId) + ".png");
    }

    File fileForVehicle(String vehicleId, String fallbackBrandId) {
        String vehKey = safeVehicleKey(vehicleId, fallbackBrandId);
        File vehFile = new File(storeDir, vehKey + ".png");
        if (vehFile.isFile()) return vehFile;
        if (allowsLegacyBrandFallback(vehicleId, fallbackBrandId)) {
            File brandFile = fileForBrand(fallbackBrandId);
            if (brandFile.isFile()) return brandFile;
        }
        return vehFile;
    }

    synchronized void copyBrandImageToVehicleIfAbsent(String brandId, String vehicleId) {
        if (vehicleId == null || vehicleId.isBlank()) return;
        String vehKey = safeVehicleKey(vehicleId, brandId);
        if (hasCustomImage(vehKey)) return;
        byte[] legacyBytes = readCustomPngBytes(brandId);
        if (legacyBytes != null && legacyBytes.length > 0) {
            try {
                saveCustomPngBytes(vehKey, legacyBytes);
            } catch (IOException ignored) {
            }
        }
    }

    synchronized boolean hasCustomImageForVehicle(String vehicleId, String fallbackBrandId) {
        String vehKey = safeVehicleKey(vehicleId, fallbackBrandId);
        if (hasCustomImage(vehKey)) return true;
        return allowsLegacyBrandFallback(vehicleId, fallbackBrandId) && hasCustomImage(fallbackBrandId);
    }

    synchronized byte[] readCustomPngBytesForVehicle(String vehicleId, String fallbackBrandId) {
        String vehKey = safeVehicleKey(vehicleId, fallbackBrandId);
        byte[] vehBytes = readCustomPngBytes(vehKey);
        if (vehBytes != null) return vehBytes;
        return allowsLegacyBrandFallback(vehicleId, fallbackBrandId)
                ? readCustomPngBytes(fallbackBrandId)
                : null;
    }

    synchronized boolean clearVehicleImage(String vehicleId) {
        if (vehicleId == null || vehicleId.isBlank()) return false;
        return clearCustomImage(vehicleId);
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
        customLitePackagedCache.remove(key);
        customHeadlightCropCache.remove(key);
        hashLookupCache.remember(packaged);
        return packaged;
    }

    synchronized boolean clearCustomImage(String brandId) {
        String key = safeBrandId(brandId);
        customBytesCache.remove(key);
        customPackagedCache.remove(key);
        customLitePackagedCache.remove(key);
        customHeadlightCropCache.remove(key);
        File file = fileForBrand(key);
        return file.exists() && file.delete();
    }

    synchronized java.util.List<String> listCustomBrandIds() {
        File[] files = storeDir.listFiles((dir, name) -> name.endsWith(".png") && !name.endsWith(".png.tmp"));
        if (files == null || files.length == 0) return java.util.List.of();
        var ids = new java.util.ArrayList<String>(files.length);
        for (File file : files) {
            if (file.isFile() && file.length() > 0) {
                String name = file.getName();
                ids.add(name.substring(0, name.length() - 4));
            }
        }
        java.util.Collections.sort(ids);
        return java.util.List.copyOf(ids);
    }

    synchronized void clearAllCustomImages() {
        customBytesCache.clear();
        customPackagedCache.clear();
        customLitePackagedCache.clear();
        customHeadlightCropCache.clear();
        File[] files = storeDir.listFiles((dir, name) -> name.endsWith(".png") || name.endsWith(".png.tmp"));
        if (files != null) {
            for (File file : files) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
    }

    synchronized CarImage.Packaged packagedForMode(String brandId, WearDialConfig.CarMode mode) {
        if (mode != WearDialConfig.CarMode.CUSTOM) return null;
        String key = safeBrandId(brandId);
        if (!customPackagedCache.containsKey(key)) {
            readCustomPngBytes(key);
        }
        return customPackagedCache.get(key);
    }

    synchronized CarImage.Packaged packagedForVehicleMode(
            String vehicleId, String fallbackBrandId, WearDialConfig.CarMode mode) {
        return packagedForVehicleMode(vehicleId, fallbackBrandId, mode, false);
    }

    synchronized CarImage.Packaged packagedForVehicleMode(
            String vehicleId, String fallbackBrandId, WearDialConfig.CarMode mode, boolean velaLiteSession) {
        if (mode != WearDialConfig.CarMode.CUSTOM) return null;
        String vehKey = safeVehicleKey(vehicleId, fallbackBrandId);
        CarImage.Packaged standard = packagedForMode(vehKey, mode);
        String resolvedKey = vehKey;
        if (standard == null && allowsLegacyBrandFallback(vehicleId, fallbackBrandId)) {
            standard = packagedForMode(fallbackBrandId, mode);
            resolvedKey = safeBrandId(fallbackBrandId);
        }
        if (!velaLiteSession || standard == null) return standard;
        if (standard.chunks().size() <= CarImage.LITE_TARGET_CHUNKS) return standard;
        if (customLitePackagedCache.containsKey(resolvedKey)) {
            return CarImage.resolveWearCarImage(standard, customLitePackagedCache.get(resolvedKey), true);
        }
        byte[] pngBytes = readCustomPngBytes(resolvedKey);
        CarImage.Packaged lite = CarImage.packageLiteFromPngBytes(pngBytes);
        customLitePackagedCache.put(resolvedKey, lite);
        if (lite != null) hashLookupCache.remember(lite);
        return CarImage.resolveWearCarImage(standard, lite, true);
    }

    synchronized CarImage.Packaged headlightCropForVehicleMode(
            String vehicleId, String fallbackBrandId, WearDialConfig.CarMode mode) {
        if (mode != WearDialConfig.CarMode.CUSTOM) return null;
        String vehKey = safeVehicleKey(vehicleId, fallbackBrandId);
        CarImage.Packaged standard = packagedForMode(vehKey, mode);
        String resolvedKey = vehKey;
        if (standard == null && allowsLegacyBrandFallback(vehicleId, fallbackBrandId)) {
            standard = packagedForMode(fallbackBrandId, mode);
            resolvedKey = safeBrandId(fallbackBrandId);
        }
        if (standard == null) return null;
        if (customHeadlightCropCache.containsKey(resolvedKey)) {
            return customHeadlightCropCache.get(resolvedKey);
        }
        byte[] pngBytes = readCustomPngBytes(resolvedKey);
        CarImage.Packaged cropped = CarImage.packageCapsuleHeadlightFromPngBytes(pngBytes);
        customHeadlightCropCache.put(resolvedKey, cropped);
        if (cropped != null) hashLookupCache.remember(cropped);
        return cropped;
    }

    synchronized CarImage.Packaged packagedByHash(String brandId, WearDialConfig.CarMode activeMode, String hash) {
        return packagedByHashForVehicle("", brandId, activeMode, hash);
    }

    synchronized CarImage.Packaged packagedByHashForVehicle(
            String vehicleId, String fallbackBrandId, WearDialConfig.CarMode activeMode, String hash) {
        if (hash == null || hash.isEmpty()) return null;
        CarImage.Packaged fromCache = hashLookupCache.get(hash);
        if (fromCache != null) return fromCache;
        CarImage.Packaged active = packagedForVehicleMode(vehicleId, fallbackBrandId, activeMode);
        if (active != null && hash.equals(active.hash())) return active;
        CarImage.Packaged custom = packagedForVehicleMode(vehicleId, fallbackBrandId, WearDialConfig.CarMode.CUSTOM);
        if (custom != null && hash.equals(custom.hash())) return custom;
        return null;
    }

    synchronized byte[] previewPngBytes(String brandId, WearDialConfig.CarMode mode) {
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
}
