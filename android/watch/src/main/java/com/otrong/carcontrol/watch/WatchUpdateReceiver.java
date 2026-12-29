package com.otrong.carcontrol.watch;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;

/**
 * Handles {@link PackageInstaller} commit status callbacks (including {@code STATUS_PENDING_USER_ACTION}
 * under Wear OS 5 BAL rules) and {@link Intent#ACTION_MY_PACKAGE_REPLACED} post-upgrade cache hygiene.
 */
public final class WatchUpdateReceiver extends BroadcastReceiver {
    static final String ACTION_INSTALL_RESULT = "com.otrong.carcontrol.watch.INSTALL_RESULT";
    static final String EXTRA_TARGET_VERSION = "target_version";
    static final String EXTRA_TARGET_CODE = "target_code";

    static final String PREFS_NAME = "watch_garage";
    static final String KEY_JUST_UPDATED_VERSION = "self_update_just_updated_version";
    static final String KEY_JUST_UPDATED_CODE = "self_update_just_updated_code";
    static final String KEY_LAST_INSTALL_ERROR = "self_update_last_install_error";

    private static final String CHANNEL_ID = "watch_self_update";
    private static final int NOTIFICATION_ID_CONFIRM = 9104;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            handlePackageReplaced(context);
            return;
        }
        if (ACTION_INSTALL_RESULT.equals(action)) {
            handleInstallResult(context, intent);
        }
    }

    private void handlePackageReplaced(Context context) {
        long currentCode = BuildConfig.VERSION_CODE;
        String currentName = BuildConfig.VERSION_NAME;
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            currentCode = WatchSelfInstaller.getPackageVersionCode(info);
            if (info.versionName != null && !info.versionName.isEmpty()) {
                currentName = info.versionName;
            }
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        WatchSelfInstaller.sweepOrphanSessionsAndCache(context, currentCode);
        cancelConfirmNotification(context);
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .putString(KEY_JUST_UPDATED_VERSION, currentName)
                .putLong(KEY_JUST_UPDATED_CODE, currentCode)
                .remove(KEY_LAST_INSTALL_ERROR)
                .apply();
    }

    private void handleInstallResult(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String rawDetail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        String targetVer = intent.getStringExtra(EXTRA_TARGET_VERSION);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirmIntent = extractConfirmIntent(intent);
            if (confirmIntent == null) {
                WatchSelfUpdater.dispatchInstallCallbackFailure(context, "手表系统未返回安装确认页面");
                return;
            }
            confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (WatchSelfUpdater.tryLaunchForegroundConfirm(confirmIntent)) {
                return;
            }
            // Background Activity Launch (BAL) safe path on Android 14+ / Wear OS 5:
            // store pending confirmation intent for next wrist raise and post a tappable system notification.
            WatchSelfUpdater.cachePendingConfirmIntent(confirmIntent, targetVer);
            postConfirmNotificationBestEffort(context, confirmIntent, targetVer);
            return;
        }
        cancelConfirmNotification(context);
        if (status == PackageInstaller.STATUS_SUCCESS) {
            WatchSelfInstaller.sweepOrphanSessionsAndCache(context, BuildConfig.VERSION_CODE);
            WatchSelfUpdater.dispatchInstallCallbackSuccess(targetVer);
            return;
        }
        String friendly = describeInstallStatusFailure(status, rawDetail);
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LAST_INSTALL_ERROR, friendly)
                .apply();
        WatchSelfUpdater.dispatchInstallCallbackFailure(context, friendly);
    }

    @SuppressWarnings("deprecation")
    private static Intent extractConfirmIntent(Intent intent) {
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
        }
        return intent.getParcelableExtra(Intent.EXTRA_INTENT);
    }

    static String describeInstallStatusFailure(int status, String rawMessage) {
        String upper = rawMessage == null ? "" : rawMessage.toUpperCase(java.util.Locale.ROOT);
        if (upper.contains("VERSION_DOWNGRADE")) {
            return "安装取消：手表当前已安装更高构建号版本";
        }
        if (upper.contains("UPDATE_INCOMPATIBLE") || status == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE
                || status == PackageInstaller.STATUS_FAILURE_CONFLICT) {
            return "安装失败：签名证书与手表已装旧版不一致，请用安装助手重装一次";
        }
        if (status == PackageInstaller.STATUS_FAILURE_STORAGE || upper.contains("INSUFFICIENT_STORAGE")) {
            return "手表存储空间不足，请清理表盘或多余应用后重试";
        }
        if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
            return "已取消本次手表安装";
        }
        if (status == PackageInstaller.STATUS_FAILURE_BLOCKED || upper.contains("USER_RESTRICTED")) {
            return "手表系统安全策略拦截了安装，请在手表设置允许安装外部来源应用或用安装助手激活一次";
        }
        if (status == PackageInstaller.STATUS_FAILURE_INVALID) {
            return "安装包校验无效，请重新下载更新";
        }
        return "手表系统未完成覆盖安装（状态码 " + status + "）";
    }

    static String consumeJustUpdatedVersion(SharedPreferences prefs) {
        if (prefs == null) return "";
        String ver = prefs.getString(KEY_JUST_UPDATED_VERSION, "");
        if (ver == null || ver.isEmpty()) return "";
        prefs.edit()
                .remove(KEY_JUST_UPDATED_VERSION)
                .remove(KEY_JUST_UPDATED_CODE)
                .remove(KEY_LAST_INSTALL_ERROR)
                .apply();
        return ver;
    }

    private static void postConfirmNotificationBestEffort(Context context, Intent confirmIntent, String targetVer) {
        try {
            NotificationManager nm = context.getSystemService(NotificationManager.class);
            if (nm == null) return;
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "腕上车控版本更新", NotificationManager.IMPORTANCE_HIGH);
            nm.createNotificationChannel(channel);
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) {
                piFlags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent contentPi = PendingIntent.getActivity(
                    context, NOTIFICATION_ID_CONFIRM, confirmIntent, piFlags);
            String title = "点击完成腕上车控升级";
            String body = (targetVer == null || targetVer.isEmpty())
                    ? "新版本已校验就绪，轻点确认即可完成覆盖安装"
                    : "新版本 v" + targetVer + " 已校验就绪，轻点确认完成安装";
            Notification notification = new Notification.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setContentIntent(contentPi)
                    .setAutoCancel(true)
                    .build();
            nm.notify(NOTIFICATION_ID_CONFIRM, notification);
        } catch (RuntimeException ignored) {
        }
    }

    static void cancelConfirmNotification(Context context) {
        try {
            NotificationManager nm = context.getSystemService(NotificationManager.class);
            if (nm != null) nm.cancel(NOTIFICATION_ID_CONFIRM);
        } catch (RuntimeException ignored) {
        }
    }
}
