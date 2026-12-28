package com.otrong.carcontrol.installer;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;

/**
 * Read-only IPC endpoint allowing {@code com.otrong.carcontrol.phone} to query the latest
 * wearable and phone package channel/version flashed by {@code 车控安装助手}.
 */
public final class WearInstallStatusProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (!WearInstallStatusStore.METHOD_GET_LAST_WEAR_INSTALL.equals(method)) {
            return null;
        }
        Context context = getContext();
        if (context == null) return null;

        String callingPkg = getCallingPackage();
        String[] uidPackages = context.getPackageManager().getPackagesForUid(Binder.getCallingUid());
        if (!WearInstallStatusStore.isAuthorizedCaller(
                context.getPackageName(),
                InstallTarget.PHONE.packageName,
                callingPkg,
                uidPackages)) {
            return null;
        }

        WearInstallStatusStore.Store store = WearInstallStatusStore.prefsStore(
                context.getSharedPreferences(WearInstallStatusStore.PREFS_NAME, Context.MODE_PRIVATE));
        WearInstallStatusStore.Record record = WearInstallStatusStore.read(store);
        WearInstallStatusStore.PhoneRecord phoneRecord = WearInstallStatusStore.readPhoneInstall(store);
        Bundle result = new Bundle();
        if (record != null) {
            result.putString(WearInstallStatusStore.KEY_VERSION, record.version());
            result.putString(WearInstallStatusStore.KEY_TARGET, record.targetHint());
            result.putBoolean(WearInstallStatusStore.KEY_LITE, record.lite());
            result.putString(WearInstallStatusStore.KEY_DEVICE_LABEL, record.deviceLabel());
            result.putLong(WearInstallStatusStore.KEY_INSTALLED_AT_MS, record.installedAtMs());
            result.putString(WearInstallStatusStore.KEY_CHANNEL, record.channel());
            if (!record.releaseTag().isEmpty()) {
                result.putString(WearInstallStatusStore.KEY_RELEASE_TAG, record.releaseTag());
            }
        }
        if (phoneRecord != null) {
            result.putString(WearInstallStatusStore.KEY_PHONE_CHANNEL, phoneRecord.channel());
            if (!phoneRecord.releaseTag().isEmpty()) {
                result.putString(WearInstallStatusStore.KEY_PHONE_RELEASE_TAG, phoneRecord.releaseTag());
            }
            if (phoneRecord.installedAtMs() > 0) {
                result.putLong(WearInstallStatusStore.KEY_PHONE_INSTALLED_AT_MS, phoneRecord.installedAtMs());
            }
        }
        return result;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
