package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Coordinates automatic (throttled) and manual update checks for the phone companion
 * and paired wearable channel, combined phone + wearable update prompts, in-app download
 * and installation of {@code 车控安装助手}, deep-link handoff to its Wearable tab,
 * and Quark Netdisk / official website fallback links on download or install timeout.
 */
final class AppUpdateController {
    static final long INSTALLER_SYSTEM_INSTALL_TIMEOUT_MS = 45_000L;

    interface Host {
        boolean isScreenReady();
        boolean isOtherDialogShowing();
        boolean isCoveredByOverlay();
        WearDeviceMode wearDeviceMode();
        WearVersionTracker.Snapshot wearVersionSnapshot();
        default void syncInstallerWearStatus() {}
        default boolean isBlueOsLiteActive() { return false; }
        boolean isCompanionVehicleReady();
        String companionBrandName();
        void onLatestWearVersionKnown(String latestWearVersion);
        default boolean canDirectUpgradeAndroidWatch() { return false; }
        default String directUpgradeAndroidWatchLabel() { return "一键升级手表"; }
        default void triggerDirectUpgradeAndroidWatch() {}
    }

    private final Activity activity;
    private final ThemeDialogs dialogs;
    private final SharedPreferences prefs;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable installerSystemInstallWatchdog = this::onInstallerSystemInstallTimeout;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "app-updater");
        thread.setDaemon(true);
        return thread;
    });

    private AlertDialog activeDialog;
    private AlertDialog progressDialog;
    private boolean checking;
    private boolean downloading;
    private boolean waitingForInstallPermission;
    private boolean pendingIsInstallerApk;
    private AppUpdater.ReleaseInfo pendingInstallRelease;
    private boolean awaitingInstallerReturn;
    private long awaitingInstallerStartedElapsedMs;
    private AtomicBoolean activeCancel;

    AppUpdateController(Activity activity, ThemeDialogs dialogs, SharedPreferences prefs, Host host) {
        this.activity = activity;
        this.dialogs = dialogs;
        this.prefs = prefs;
        this.host = host;
    }

    boolean isDialogShowing() {
        return (activeDialog != null && activeDialog.isShowing())
                || (progressDialog != null && progressDialog.isShowing());
    }

    String cachedLatestWearVersion() {
        String ver = prefs == null ? "" : prefs.getString(AppUpdater.KEY_CACHED_LATEST_WEAR_VERSION, "");
        return AppUpdater.isVersion(ver) ? ver : "";
    }

    void maybeAutoCheck() {
        if (checking || downloading) return;
        long now = System.currentTimeMillis();
        String installedPhone = currentVersionName();
        if (!AppUpdater.shouldRunAutoCheck(
                AppUpdater.lastAutoCheck(prefs),
                now,
                AppUpdater.AUTO_CHECK_COOLDOWN_MS,
                AppUpdater.lastCheckedPhoneVersion(prefs),
                installedPhone)) {
            return;
        }
        AppUpdater.recordAutoCheck(prefs, now, installedPhone);
        startCheck(false);
    }

    void checkManually() {
        if (downloading) {
            Toast.makeText(activity, "正在下载安装包，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        if (checking) {
            Toast.makeText(activity, "正在检查更新，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        startCheck(true);
    }

    void openOrDownloadInstaller() {
        if (downloading) {
            Toast.makeText(activity, "正在下载安装包，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        WearAutoModeResolver.Peer detectedPeer = activity.getApplication() instanceof GarageApp gApp
                ? gApp.detectedInstallerPeer()
                : null;
        Intent launch = WearInstallerLink.buildInstallerLaunchIntent(
                activity.getPackageManager(),
                host.wearDeviceMode(),
                host.isCompanionVehicleReady(),
                host.companionBrandName(),
                detectedPeer);
        if (launch != null) {
            try {
                activity.startActivity(launch);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // Fall through to in-app download prompt.
            }
        }
        showActiveDialog(dialogs.builder()
                .setTitle("一键下载「车控安装助手」")
                .setMessage("车控安装助手可从小米运动健康日志自动识别穿戴型号，一键将「腕上车控」刷入手环或手表（支持手环 8 Pro–11 系列、REDMI Watch 5 / 6、小米 Watch S3–S5 / 5 / 6 及主流 Wear OS / 华为 WATCH 3·4）。\n\n是否立即在应用内下载并校验安装？（如在线下载较慢，也可直接跳转夸克网盘获取）")
                .setPositiveButton("立即下载安装", (d, w) -> fetchAndInstallInstallerApk())
                .setNeutralButton("夸克网盘下载", (d, w) -> openQuarkShare())
                .setNegativeButton("取消", null));
    }

    void continuePendingInstall() {
        if (awaitingInstallerReturn) {
            boolean installedNow = WearInstallerLink.isInstallerInstalled(activity.getPackageManager());
            if (installedNow) {
                clearAwaitingInstallerWatchdog();
                showActiveDialog(dialogs.builder()
                        .setTitle("车控安装助手已就绪")
                        .setMessage("安装助手已安装完成，现在即可打开穿戴安装向导为手环或手表刷入「腕上车控」。")
                        .setPositiveButton("打开穿戴安装向导", (d, w) -> openOrDownloadInstaller())
                        .setNegativeButton("稍后", null));
                return;
            }
            if (AppUpdater.hasSystemInstallTimedOut(
                    awaitingInstallerReturn,
                    false,
                    awaitingInstallerStartedElapsedMs,
                    SystemClock.elapsedRealtime(),
                    INSTALLER_SYSTEM_INSTALL_TIMEOUT_MS)) {
                clearAwaitingInstallerWatchdog();
                showInstallerSystemInstallTimeoutDialog();
                return;
            }
        }
        if (!waitingForInstallPermission) return;
        waitingForInstallPermission = false;
        boolean installerApk = pendingIsInstallerApk;
        AppUpdater.ReleaseInfo release = pendingInstallRelease;
        pendingInstallRelease = null;
        pendingIsInstallerApk = false;
        if (canInstallPackages()) {
            if (release != null) {
                startApkDownloadAndInstall(release, installerApk);
            } else if (installerApk) {
                fetchAndInstallInstallerApk();
            }
        } else {
            Toast.makeText(activity, "尚未开启允许安装未知应用权限，授权后可再次点击下载安装",
                    Toast.LENGTH_LONG).show();
        }
    }

    void onDestroy() {
        main.removeCallbacks(installerSystemInstallWatchdog);
        if (activeCancel != null) activeCancel.set(true);
        dismissActiveDialog();
        dismissProgressDialog();
        executor.shutdownNow();
    }

    private void clearAwaitingInstallerWatchdog() {
        main.removeCallbacks(installerSystemInstallWatchdog);
        awaitingInstallerReturn = false;
        awaitingInstallerStartedElapsedMs = 0L;
    }

    private void onInstallerSystemInstallTimeout() {
        if (activity.isFinishing() || activity.isDestroyed() || !awaitingInstallerReturn) return;
        if (WearInstallerLink.isInstallerInstalled(activity.getPackageManager())) {
            if (host.isScreenReady()) {
                continuePendingInstall();
            } else {
                main.removeCallbacks(installerSystemInstallWatchdog);
            }
            return;
        }
        if (!host.isScreenReady()) {
            // User is still inside system PackageInstaller UI; continuePendingInstall() will prompt Quark on return.
            return;
        }
        clearAwaitingInstallerWatchdog();
        showInstallerSystemInstallTimeoutDialog();
    }

    private void showInstallerSystemInstallTimeoutDialog() {
        showActiveDialog(dialogs.builder()
                .setTitle("安装助手安装超时")
                .setMessage(AppUpdater.formatInstallerSystemInstallTimeoutMessage())
                .setPositiveButton("跳转夸克网盘", (d, w) -> openQuarkShare())
                .setNeutralButton("重试下载安装", (d, w) -> fetchAndInstallInstallerApk())
                .setNegativeButton("关闭", null));
    }

    private void startCheck(boolean manual) {
        checking = true;
        host.syncInstallerWearStatus();
        WearDeviceMode wearMode = host.wearDeviceMode();
        boolean blueOsMode = wearMode.runsBlueOs();
        boolean preferVivoLite = blueOsMode && host.isBlueOsLiteActive();
        if (manual) {
            showActiveDialog(dialogs.builder()
                    .setTitle("检查更新")
                    .setMessage("正在连接更新服务器…")
                    .setCancelable(false));
        }
        executor.execute(() -> {
            AppUpdater.CheckResult result = AppUpdater.fetchLatest(blueOsMode, preferVivoLite);
            main.post(() -> {
                checking = false;
                if (activity.isFinishing() || activity.isDestroyed()) return;
                cacheLatestWearVersion(result);
                if (manual) {
                    dismissActiveDialog();
                    showManualCheckResult(result, wearMode);
                } else {
                    handleAutoCheckResult(result, wearMode);
                }
            });
        });
    }

    private void cacheLatestWearVersion(AppUpdater.CheckResult result) {
        if (result == null || result.wear() == null || !AppUpdater.isVersion(result.wear().version())) {
            return;
        }
        String wearVer = result.wear().version();
        if (prefs != null && !wearVer.equals(prefs.getString(AppUpdater.KEY_CACHED_LATEST_WEAR_VERSION, ""))) {
            prefs.edit().putString(AppUpdater.KEY_CACHED_LATEST_WEAR_VERSION, wearVer).apply();
        }
        host.onLatestWearVersionKnown(wearVer);
    }

    private void handleAutoCheckResult(AppUpdater.CheckResult result, WearDeviceMode wearMode) {
        host.syncInstallerWearStatus();
        boolean blueOsMode = wearMode.runsBlueOs();
        boolean externalWearMode = wearMode.runsZepp() || wearMode.runsHuawei();
        String installedPhone = currentVersionName();
        String skippedPhone = prefs.getString(AppUpdater.KEY_SKIPPED_PHONE_VERSION, "");
        WearVersionTracker.Snapshot wearSnap = host.wearVersionSnapshot();
        String effectiveWear = wearSnap.effectiveVersion();
        String skippedWear = prefs.getString(AppUpdater.KEY_SKIPPED_WEAR_VERSION, "");
        AppUpdater.ReleaseInfo wearRelease = externalWearMode ? null : (blueOsMode ? result.vivo() : result.wear());

        boolean otherDialog = host.isOtherDialogShowing() || isDialogShowing();
        boolean shouldPromptPhone = result.phone() != null && AppUpdater.shouldPromptPhoneUpdate(
                installedPhone,
                result.phone().version(),
                skippedPhone,
                false,
                host.isScreenReady(),
                otherDialog,
                host.isCoveredByOverlay());
        boolean shouldPromptWear = wearRelease != null && AppUpdater.shouldPromptWearUpdate(
                effectiveWear,
                wearRelease.version(),
                skippedWear,
                false,
                host.isScreenReady(),
                otherDialog,
                host.isCoveredByOverlay());

        if (shouldPromptPhone) {
            showPhoneUpdateDialog(
                    result.phone(),
                    shouldPromptWear ? wearRelease : null,
                    effectiveWear,
                    wearSnap.channelLabel(),
                    blueOsMode,
                    false);
            return;
        }

        if (shouldPromptWear) {
            showWearUpdateDialog(
                    wearRelease,
                    effectiveWear,
                    wearSnap.channelLabel(),
                    wearSnap.liveConnected(),
                    blueOsMode);
        }
    }

    private void showManualCheckResult(AppUpdater.CheckResult result, WearDeviceMode wearMode) {
        host.syncInstallerWearStatus();
        boolean blueOsMode = wearMode.runsBlueOs();
        boolean externalWearMode = wearMode.runsZepp() || wearMode.runsHuawei();
        String installedPhone = currentVersionName();
        WearVersionTracker.Snapshot wearSnap = host.wearVersionSnapshot();
        String effectiveWear = wearSnap.effectiveVersion();
        AppUpdater.ReleaseInfo phone = result.phone();
        AppUpdater.ReleaseInfo wear = externalWearMode ? null : (blueOsMode ? result.vivo() : result.wear());
        boolean phoneHasUpdate = phone != null && AppUpdater.isNewerVersion(installedPhone, phone.version());

        if (phoneHasUpdate) {
            showPhoneUpdateDialog(phone, wear, effectiveWear, wearSnap.channelLabel(), blueOsMode, true);
            return;
        }

        AppUpdater.ManualCheckDisplay display = AppUpdater.buildManualCheckDisplay(
                installedPhone, wearSnap, wearMode, result);
        boolean wearHasUpdate = wear != null
                && AppUpdater.isVersion(effectiveWear)
                && AppUpdater.isNewerVersion(effectiveWear, wear.version());

        AlertDialog.Builder builder = dialogs.builder()
                .setTitle(display.title())
                .setView(buildManualCheckView(display));
        if (blueOsMode) {
            if (wearHasUpdate || !AppUpdater.isVersion(effectiveWear)) {
                String positiveLabel = wear != null ? "下载蓝河安装包" : "前往官网";
                builder.setPositiveButton(positiveLabel, (d, w) -> triggerWearUpdateAction(wear, true));
                builder.setNegativeButton("关闭", null);
            } else {
                builder.setPositiveButton("知道了", null);
                if (wear != null) {
                    builder.setNegativeButton("重下安装包", (d, w) -> triggerWearUpdateAction(wear, true));
                }
            }
            builder.setNeutralButton("前往官网", (d, w) -> openUrl(AppUpdater.wearDownloadUrl(true)));
        } else if (externalWearMode) {
            builder.setPositiveButton("知道了", null);
            builder.setNeutralButton("前往官网", (d, w) -> openUrl(AppUpdater.wearDownloadUrl(false)));
        } else {
            boolean hasInstaller = WearInstallerLink.isInstallerInstalled(activity.getPackageManager());
            if (wearHasUpdate && host.canDirectUpgradeAndroidWatch()) {
                builder.setPositiveButton(host.directUpgradeAndroidWatchLabel(),
                        (d, w) -> host.triggerDirectUpgradeAndroidWatch());
                builder.setNegativeButton("关闭", null);
                builder.setNeutralButton(hasInstaller ? "打开安装助手" : "夸克网盘下载",
                        (d, w) -> {
                            if (hasInstaller) openOrDownloadInstaller();
                            else openQuarkShare();
                        });
            } else {
                if (wearHasUpdate) {
                    builder.setPositiveButton(hasInstaller ? "打开安装助手" : "下载安装助手",
                            (d, w) -> openOrDownloadInstaller());
                    builder.setNegativeButton("关闭", null);
                } else {
                    builder.setPositiveButton("知道了", null);
                    builder.setNegativeButton(hasInstaller ? "打开安装助手" : "安装穿戴端",
                            (d, w) -> openOrDownloadInstaller());
                }
                builder.setNeutralButton(AppUpdater.isTimeoutError(result.error()) ? "夸克网盘下载" : "前往官网",
                        (d, w) -> {
                            if (AppUpdater.isTimeoutError(result.error())) openQuarkShare();
                            else openUrl(AppUpdater.wearDownloadUrl(false));
                        });
            }
        }
        showActiveDialog(builder);
    }

    private void showPhoneUpdateDialog(AppUpdater.ReleaseInfo phoneRelease,
                                       AppUpdater.ReleaseInfo wearRelease,
                                       String installedWear,
                                       String wearLabel,
                                       boolean blueOsMode,
                                       boolean manual) {
        String installedPhone = currentVersionName();
        boolean wearHasUpdate = wearRelease != null
                && AppUpdater.isNewerVersion(installedWear, wearRelease.version());
        String title = AppUpdater.buildPhoneUpdateTitle(phoneRelease, installedWear, wearRelease);
        String header = wearHasUpdate
                ? ("手机端：v" + installedPhone + " → v" + phoneRelease.version()
                        + "  ·  " + wearLabel + "：v" + installedWear + " → v" + wearRelease.version())
                : ("当前版本：v" + installedPhone + "  →  最新版本：v" + phoneRelease.version());
        String fullMessage = AppUpdater.buildPhoneUpdateMessage(
                installedPhone, phoneRelease, wearLabel, installedWear, wearRelease, manual);
        int bodySplit = fullMessage.indexOf("\n\n");
        String notes = (!wearHasUpdate && bodySplit >= 0)
                ? fullMessage.substring(bodySplit + 2)
                : fullMessage;

        AlertDialog.Builder builder = dialogs.builder()
                .setTitle(title)
                .setView(buildUpdatePromptView(header, notes))
                .setPositiveButton(wearHasUpdate ? "立即更新手机端" : "立即更新",
                        (d, w) -> beginApkInstallFlow(phoneRelease, false))
                .setNegativeButton("稍后", null);

        if (manual && wearHasUpdate) {
            boolean hasInstaller = WearInstallerLink.isInstallerInstalled(activity.getPackageManager());
            builder.setNeutralButton(blueOsMode ? "下载蓝河安装包" : (hasInstaller ? "打开安装助手" : "下载安装助手"),
                    (d, w) -> triggerWearUpdateAction(wearRelease, blueOsMode));
        } else {
            builder.setNeutralButton("跳过此版本", (d, w) -> {
                AppUpdater.skipVersion(prefs, AppUpdater.KEY_SKIPPED_PHONE_VERSION, phoneRelease.version());
                Toast.makeText(activity, "已跳过 v" + phoneRelease.version() + "（可在设置中手动检查）",
                        Toast.LENGTH_SHORT).show();
            });
        }
        showActiveDialog(builder);
    }

    private void showWearUpdateDialog(AppUpdater.ReleaseInfo release,
                                      String installedWear,
                                      String wearLabel,
                                      boolean liveConnected,
                                      boolean blueOsMode) {
        String label = (wearLabel == null || wearLabel.isBlank())
                ? (blueOsMode ? "vivo / iQOO 蓝河手表" : "腕上车控")
                : wearLabel.trim();
        String header = "发现新版" + label + " " + release.tag();
        String notes = AppUpdater.buildWearUpdateMessage(
                wearLabel, installedWear, liveConnected, release, blueOsMode);
        boolean hasInstaller = WearInstallerLink.isInstallerInstalled(activity.getPackageManager());

        boolean directWatch = !blueOsMode && host.canDirectUpgradeAndroidWatch();
        AlertDialog.Builder builder = dialogs.builder()
                .setTitle(liveConnected ? "发现穿戴端新版本" : "发现穿戴端新版本（待连接确认）")
                .setView(buildUpdatePromptView(header, notes))
                .setPositiveButton(directWatch
                        ? host.directUpgradeAndroidWatchLabel()
                        : (blueOsMode ? "下载蓝河安装包" : (hasInstaller ? "打开安装助手" : "下载安装助手")),
                        (d, w) -> {
                            if (directWatch) host.triggerDirectUpgradeAndroidWatch();
                            else triggerWearUpdateAction(release, blueOsMode);
                        })
                .setNeutralButton((directWatch && hasInstaller) ? "打开安装助手" : "夸克网盘下载",
                        (d, w) -> {
                            if (directWatch && hasInstaller) openOrDownloadInstaller();
                            else openQuarkShare();
                        })
                .setNegativeButton(liveConnected ? "跳过此版本" : "已安装 / 暂不提醒", (d, w) ->
                        AppUpdater.skipVersion(prefs, AppUpdater.KEY_SKIPPED_WEAR_VERSION, release.version()));
        showActiveDialog(builder);
    }

    private void triggerWearUpdateAction(AppUpdater.ReleaseInfo wearRelease, boolean blueOsMode) {
        if (blueOsMode) {
            String url = (wearRelease != null && !wearRelease.downloadUrl().isEmpty())
                    ? wearRelease.downloadUrl()
                    : AppUpdater.wearDownloadUrl(true);
            openUrl(url);
        } else {
            openOrDownloadInstaller();
        }
    }

    private void fetchAndInstallInstallerApk() {
        if (downloading || checking) return;
        if (Build.VERSION.SDK_INT >= 26 && !canInstallPackages()) {
            pendingInstallRelease = null;
            pendingIsInstallerApk = true;
            waitingForInstallPermission = true;
            promptInstallPermission();
            return;
        }
        checking = true;
        showActiveDialog(dialogs.builder()
                .setTitle("准备下载车控安装助手")
                .setMessage("正在获取安装助手最新版本信息…")
                .setCancelable(false));
        executor.execute(() -> {
            AppUpdater.ReleaseInfo release = null;
            String error = null;
            boolean timedOut = false;
            try {
                release = AppUpdater.fetchLatestInstaller();
            } catch (IOException failed) {
                error = failed.getMessage() == null ? "未能获取安装助手版本信息" : failed.getMessage();
                timedOut = AppUpdater.isTimeoutException(failed) || AppUpdater.isTimeoutError(error);
            }
            final AppUpdater.ReleaseInfo resolved = release;
            final String finalError = error;
            final boolean finalTimedOut = timedOut;
            main.post(() -> {
                checking = false;
                dismissActiveDialog();
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (resolved == null) {
                    String msg = finalError == null ? "未能获取安装助手下载信息" : finalError;
                    showFailureDialog(msg, true, finalTimedOut || AppUpdater.isTimeoutError(msg));
                    return;
                }
                beginApkInstallFlow(resolved, true);
            });
        });
    }

    private void beginApkInstallFlow(AppUpdater.ReleaseInfo release, boolean installerApk) {
        if (Build.VERSION.SDK_INT >= 26 && !canInstallPackages()) {
            pendingInstallRelease = release;
            pendingIsInstallerApk = installerApk;
            waitingForInstallPermission = true;
            promptInstallPermission();
            return;
        }
        startApkDownloadAndInstall(release, installerApk);
    }

    private void promptInstallPermission() {
        showActiveDialog(dialogs.builder()
                .setTitle("需要安装权限")
                .setMessage("请在系统设置中允许口袋车控安装未知来源应用，授权完成后返回本应用即可自动继续下载并安装。")
                .setPositiveButton("前往授权", (d, w) -> openUnknownSourcesSettings())
                .setNegativeButton("取消", (d, w) -> {
                    waitingForInstallPermission = false;
                    pendingInstallRelease = null;
                    pendingIsInstallerApk = false;
                }));
    }

    private void startApkDownloadAndInstall(AppUpdater.ReleaseInfo release, boolean installerApk) {
        if (downloading) return;
        downloading = true;
        AtomicBoolean cancelled = new AtomicBoolean(false);
        activeCancel = cancelled;

        Context ctx = dialogs.context();
        ThemeStyles.Palette colors = dialogs.palette();
        int pad = dp(22);
        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, dp(10), pad, dp(10));

        TextView statusView = new TextView(ctx);
        statusView.setText("正在获取校验信息（SHA256SUMS.txt）…");
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        statusView.setTextColor(colors.ink());
        container.addView(statusView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ProgressBar progressBar = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(true);
        progressBar.setMax(100);
        ColorStateList accentTint = ColorStateList.valueOf(colors.accent());
        progressBar.setProgressTintList(accentTint);
        progressBar.setIndeterminateTintList(accentTint);
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barParams.topMargin = dp(12);
        container.addView(progressBar, barParams);

        String titlePrefix = installerApk ? "正在下载车控安装助手 v" : "正在下载 v";
        dismissProgressDialog();
        AlertDialog dialog = dialogs.builder()
                .setTitle(titlePrefix + release.version())
                .setView(container)
                .setCancelable(false)
                .setNegativeButton("取消", (d, w) -> {
                    cancelled.set(true);
                    Toast.makeText(activity, "已取消安装包下载", Toast.LENGTH_SHORT).show();
                })
                .create();
        progressDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (progressDialog == dialog) progressDialog = null;
        });
        dialog.show();
        dialogs.decorate(dialog);

        String assetName = installerApk ? AppUpdater.INSTALLER_ASSET_NAME : AppUpdater.PHONE_ASSET_NAME;
        File apkFile = UpdateApkProvider.apkFile(activity, assetName);
        long currentCode = currentVersionCode();
        String expectedPackage = activity.getPackageName();

        executor.execute(() -> {
            String error = null;
            boolean timedOut = false;
            try {
                AppUpdater.downloadAndVerifyPhoneApk(release, apkFile, (percent, downloaded, total) ->
                        main.post(() -> {
                            if (cancelled.get() || progressDialog == null || !progressDialog.isShowing()) return;
                            if (percent >= 0) {
                                progressBar.setIndeterminate(false);
                                progressBar.setProgress(percent);
                                statusView.setText(String.format(Locale.ROOT,
                                        "正在下载并校验… %d%%（%.2f / %.2f MB）",
                                        percent, downloaded / 1048576.0, total / 1048576.0));
                            } else {
                                progressBar.setIndeterminate(true);
                                statusView.setText(String.format(Locale.ROOT,
                                        "正在下载并校验… %.2f MB", downloaded / 1048576.0));
                            }
                        }), cancelled);
                if (!cancelled.get()) {
                    main.post(() -> {
                        if (progressDialog != null && progressDialog.isShowing()) {
                            progressBar.setIndeterminate(true);
                            statusView.setText("正在校验包名与签名兼容性…");
                        }
                    });
                    error = installerApk
                            ? AppUpdater.verifyInstallerApkPackageAndSignature(activity, apkFile)
                            : AppUpdater.verifyApkPackageAndSignature(activity, apkFile, expectedPackage, currentCode);
                }
            } catch (IOException failed) {
                error = failed.getMessage() == null ? "下载或校验失败" : failed.getMessage();
                timedOut = AppUpdater.isTimeoutException(failed) || AppUpdater.isTimeoutError(error);
            }

            final String finalError = error;
            final boolean finalTimedOut = timedOut;
            main.post(() -> {
                downloading = false;
                activeCancel = null;
                dismissProgressDialog();
                if (cancelled.get() || activity.isFinishing() || activity.isDestroyed()) return;
                if (finalError != null) {
                    if (apkFile.exists()) apkFile.delete();
                    showFailureDialog(finalError, installerApk, finalTimedOut || AppUpdater.isTimeoutError(finalError));
                    return;
                }
                launchSystemInstaller(assetName, installerApk);
            });
        });
    }

    private void launchSystemInstaller(String assetName, boolean installerApk) {
        Intent install = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(UpdateApkProvider.apkUri(assetName), "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            if (installerApk) {
                awaitingInstallerReturn = true;
                awaitingInstallerStartedElapsedMs = SystemClock.elapsedRealtime();
                main.removeCallbacks(installerSystemInstallWatchdog);
                main.postDelayed(installerSystemInstallWatchdog, INSTALLER_SYSTEM_INSTALL_TIMEOUT_MS);
            }
            activity.startActivity(install);
        } catch (ActivityNotFoundException | SecurityException failed) {
            if (installerApk) {
                clearAwaitingInstallerWatchdog();
            }
            showFailureDialog("未能拉起系统安装器，可前往夸克网盘保存安装包后手动点击安装。", installerApk, false);
        }
    }

    private void showFailureDialog(String reason, boolean installerApk, boolean timedOut) {
        showActiveDialog(dialogs.builder()
                .setTitle(AppUpdater.formatDownloadFailureTitle(installerApk, timedOut))
                .setMessage(AppUpdater.formatDownloadFailureMessage(reason, installerApk, timedOut))
                .setPositiveButton("跳转夸克网盘", (d, w) -> openQuarkShare())
                .setNeutralButton("前往官网", (d, w) -> openUrl(AppUpdater.OFFICIAL_SITE_URL))
                .setNegativeButton("关闭", null));
    }

    private void openUnknownSourcesSettings() {
        Intent intent = new Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.fromParts("package", activity.getPackageName(), null));
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException unavailable) {
            waitingForInstallPermission = false;
            pendingInstallRelease = null;
            pendingIsInstallerApk = false;
            Toast.makeText(activity, "请在系统设置中手动允许安装未知应用", Toast.LENGTH_LONG).show();
        }
    }

    private void openQuarkShare() {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(BrandCatalog.QUARK_SHARE_URL)));
        } catch (ActivityNotFoundException unavailable) {
            ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("口袋车控夸克网盘", BrandCatalog.QUARK_SHARE_URL));
            }
            Toast.makeText(activity, "未找到可用浏览器，已复制夸克网盘链接：" + BrandCatalog.QUARK_SHARE_URL,
                    Toast.LENGTH_LONG).show();
        }
    }

    private void openUrl(String url) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException unavailable) {
            Toast.makeText(activity, "未找到可用的浏览器，请手动访问 " + url, Toast.LENGTH_LONG).show();
        }
    }

    private boolean canInstallPackages() {
        return Build.VERSION.SDK_INT < 26 || activity.getPackageManager().canRequestPackageInstalls();
    }

    private String currentVersionName() {
        try {
            PackageInfo info = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            return info.versionName == null ? "" : info.versionName;
        } catch (PackageManager.NameNotFoundException ignored) {
            return "";
        }
    }

    private long currentVersionCode() {
        try {
            PackageInfo info = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            return info.getLongVersionCode();
        } catch (PackageManager.NameNotFoundException ignored) {
            return 0L;
        }
    }

    private ScrollView buildManualCheckView(AppUpdater.ManualCheckDisplay display) {
        Context ctx = dialogs.context();
        ThemeStyles.Palette colors = dialogs.palette();

        ScrollView scroll = new ScrollView(ctx);
        scroll.setClipToPadding(false);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(22), dp(6), dp(22), dp(12));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout statusCard = new LinearLayout(ctx);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setPadding(dp(14), dp(11), dp(14), dp(11));
        statusCard.setBackground(new MiuixUiPrimitives.SquircleDrawable(
                colors.control(), (colors.border() & 0x00ffffff) | 0x55000000, dp(15), Math.max(1f, dp(1))));

        addTextRow(statusCard, ctx, display.phoneStatusLine(), 14f, colors.ink(), true, 0);
        if (!display.errorLine().isEmpty()) {
            int errorColor = dialogs.isDay() ? 0xff9f3543 : 0xffffb1b8;
            addTextRow(statusCard, ctx, display.errorLine(), 13f, errorColor, false, 4);
        }
        addTextRow(statusCard, ctx, display.wearStatusLine(), 13f, colors.muted(), false, 4);
        root.addView(statusCard, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        for (AppUpdater.NotesSection section : display.sections()) {
            addTextRow(root, ctx, section.heading(), 13.5f, colors.accent(), true, 14);
            addTextRow(root, ctx, section.body(), 14f, colors.ink(), false, 6);
        }
        return scroll;
    }

    private ScrollView buildUpdatePromptView(String headerLine, String notesBody) {
        Context ctx = dialogs.context();
        ThemeStyles.Palette colors = dialogs.palette();

        ScrollView scroll = new ScrollView(ctx);
        scroll.setClipToPadding(false);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(22), dp(6), dp(22), dp(12));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addTextRow(root, ctx, headerLine, 14f, colors.accent(), true, 0);
        if (notesBody != null && !notesBody.isEmpty()) {
            addTextRow(root, ctx, notesBody, 14f, colors.ink(), false, 10);
        }
        return scroll;
    }

    private void addTextRow(LinearLayout parent,
                            Context ctx,
                            String text,
                            float sp,
                            int color,
                            boolean bold,
                            int topMarginDp) {
        TextView view = new TextView(ctx);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        if (bold) {
            view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }
        view.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (topMarginDp > 0) {
            params.topMargin = dp(topMarginDp);
        }
        parent.addView(view, params);
    }

    private void showActiveDialog(AlertDialog.Builder builder) {
        dismissActiveDialog();
        AlertDialog dialog = builder.create();
        activeDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) activeDialog = null;
        });
        dialog.show();
        dialogs.decorate(dialog);
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private void dismissActiveDialog() {
        if (activeDialog != null) {
            AlertDialog previous = activeDialog;
            activeDialog = null;
            previous.dismiss();
        }
    }

    private void dismissProgressDialog() {
        if (progressDialog != null) {
            AlertDialog previous = progressDialog;
            progressDialog = null;
            previous.dismiss();
        }
    }
}
