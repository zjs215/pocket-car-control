package com.otrong.carcontrol.phone;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * Minimal read-only ContentProvider that exposes only verified downloaded APKs
 * ({@code pocket-car-control.apk} or {@code wrist-car-control-installer.apk})
 * under {@code cacheDir/updates/} to the Android package installer.
 */
public final class UpdateApkProvider extends ContentProvider {
    private static final String APK_MIME = "application/vnd.android.package-archive";
    private static final String CACHE_DIR_NAME = "updates";

    static File apkFile(Context context) {
        return apkFile(context, AppUpdater.PHONE_ASSET_NAME);
    }

    static File apkFile(Context context, String assetName) {
        if (!isAllowedAssetName(assetName)) {
            throw new IllegalArgumentException("Unsupported APK asset: " + assetName);
        }
        return new File(new File(context.getCacheDir(), CACHE_DIR_NAME), assetName);
    }

    static Uri apkUri() {
        return apkUri(AppUpdater.PHONE_ASSET_NAME);
    }

    static Uri apkUri(String assetName) {
        if (!isAllowedAssetName(assetName)) {
            throw new IllegalArgumentException("Unsupported APK asset: " + assetName);
        }
        return Uri.parse("content://" + AppUpdater.APK_PROVIDER_AUTHORITY + "/" + assetName);
    }

    static boolean isAllowedAssetName(String assetName) {
        return AppUpdater.PHONE_ASSET_NAME.equals(assetName)
                || AppUpdater.INSTALLER_ASSET_NAME.equals(assetName);
    }

    @Override public boolean onCreate() {
        return true;
    }

    @Override public String getType(Uri uri) {
        return requestedAssetName(uri) != null ? APK_MIME : null;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) {
        String assetName = requestedAssetName(uri);
        if (assetName == null || getContext() == null) return null;
        File file = resolveVerifiedFile(getContext(), assetName);
        if (file == null || !file.isFile()) return null;
        String[] cols = projection != null ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(cols, 1);
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String col : cols) {
            if (OpenableColumns.DISPLAY_NAME.equals(col)) row.add(file.getName());
            else if (OpenableColumns.SIZE.equals(col)) row.add(file.length());
            else row.add(null);
        }
        return cursor;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new SecurityException("Only read-only access is permitted");
        String assetName = requestedAssetName(uri);
        if (assetName == null || getContext() == null) throw new FileNotFoundException("Unknown update URI");
        File file = resolveVerifiedFile(getContext(), assetName);
        if (file == null || !file.isFile()) throw new FileNotFoundException("Verified APK not found");
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Read-only provider");
    }

    @Override public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider");
    }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider");
    }

    private static String requestedAssetName(Uri uri) {
        if (uri == null || !AppUpdater.APK_PROVIDER_AUTHORITY.equals(uri.getAuthority())) {
            return null;
        }
        String path = uri.getPath();
        if (path == null || !path.startsWith("/") || path.length() <= 1) return null;
        String candidate = path.substring(1);
        return isAllowedAssetName(candidate) ? candidate : null;
    }

    private static File resolveVerifiedFile(Context context, String assetName) {
        if (!isAllowedAssetName(assetName)) return null;
        try {
            File baseDir = new File(context.getCacheDir(), CACHE_DIR_NAME).getCanonicalFile();
            File target = new File(baseDir, assetName).getCanonicalFile();
            if (!baseDir.equals(target.getParentFile())) return null;
            return target;
        } catch (IOException ignored) {
            return null;
        }
    }
}
