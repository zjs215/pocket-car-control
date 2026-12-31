package com.otrong.carcontrol.installer;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.util.List;

/**
 * Coordinates online release update checking (across {@code STABLE} and opt-in {@code PREVIEW}
 * tracks), channel switching with 28dp HyperOS informed-consent bottom sheet, release notes
 * display, self-update, Android PackageInstaller sessions for the companion phone APK, and
 * Quark Netdisk fallback guidance when download or installation times out.
 */
final class ReleaseUpdateController {
    private static final long UPDATE_INTERVAL_MS = 300_000;

    interface Host {
        boolean isVisible();
        BundledPackages packages();
        InstallPackages installPackages();
        SharedPreferences deviceSettings();
        WearableProfile selectedWearable();
        InstallTarget effectiveTarget(WearableProfile profile);
        String currentBandAddressText();
        InstallPackages.LocalPackage bandLocalPackage();
        InstallPackages.LocalPackage watchLocalPackage();
        WatchInstallController watchController();
        void focusPhoneFeedback();
        void setStatus(String message);
        void onPhoneReadinessUpdated(AppUpdate.Installed installedPhone, AppUpdate phoneUpdate);
        int dp(int size);
        int accentColor();
        int secondaryColor();
        default void onQuarkSoftPrompt(QuarkSoftPrompt.Trigger trigger) {}
        default void onOperationTimeoutQuarkGuide(QuarkSoftPrompt.TimeoutGuide guide, String statusMessage) {}
        default void onTabUpdateBadgesChanged(boolean phoneHasUpdate, boolean wearHasUpdate) {}
        default void onPhoneInstalled(UpdateChannel.Channel channel, String releaseTag) {}
        default InstallerUiKit uiKit() { return null; }
        default InstallerMiuixPrimitives.Palette palette() { return InstallerMiuixPrimitives.paletteFor(false, true); }
    }

    private record PreparedPhone(int id, String source, String releaseTag,
                                 boolean preview, boolean selfUpdate, int expectedVersionCode,
                                 boolean silentlyInstalled, String shizukuFallbackNote) {}

    private final Activity activity;
    private final Handler main;
    private final InstallerOperationRunner runner;
    private final Host host;
    private final Runnable phoneSessionWatchdog = this::onPhoneInstallSessionTimeout;

    private TextView updateSourceView;
    private LinearLayout selfUpdatePanel;
    private TextView selfUpdateText;
    private LinearLayout releaseNotesPanel;
    private TextView releaseNotesTitle;
    private TextView releaseNotesBody;
    private TextView phoneSectionBadge;
    private List<TextView> wearSectionBadges = List.of();
    private TextView phoneVersionView;
    private TextView phoneUpdateView;
    private Button installPhoneButton;
    private Button openPhoneButton;
    private TextView bandUpdateView;
    private Button resetBandPackageButton;
    private TextView watchUpdateView;
    private Button resetWatchPackageButton;

    private GitHubRelease.Updates updates = new GitHubRelease.Updates();
    private GitHubRelease.Release inlineNotes;
    private GitHubRelease.Asset latestInstaller;
    private boolean checkingRelease;
    private long checkGeneration;
    private long lastReleaseCheck = -UPDATE_INTERVAL_MS;
    private int phoneSession = -1;
    private String phoneSource = "";
    private String phoneReleaseTag = "";
    private boolean phonePreviewSession;
    private boolean phoneSelfSession;
    private int phoneExpectedCode;

    private final BroadcastReceiver phoneInstallResults = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (PhoneInstall.resultAction(context).equals(intent.getAction())
                    && phoneSession >= 0 && intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) == phoneSession) {
                onPhoneInstallResult(intent);
            }
        }
    };

    ReleaseUpdateController(Activity activity, Handler main, InstallerOperationRunner runner, Host host) {
        this.activity = activity;
        this.main = main;
        this.runner = runner;
        this.host = host;
    }

    void bindViews(TextView updateSourceView, LinearLayout selfUpdatePanel, TextView selfUpdateText,
                   LinearLayout releaseNotesPanel, TextView releaseNotesTitle, TextView releaseNotesBody,
                   TextView phoneSectionBadge, List<TextView> wearSectionBadges,
                   TextView phoneVersionView, TextView phoneUpdateView,
                   Button installPhoneButton, Button openPhoneButton,
                   TextView bandUpdateView, Button resetBandPackageButton,
                   TextView watchUpdateView, Button resetWatchPackageButton) {
        this.updateSourceView = updateSourceView;
        this.selfUpdatePanel = selfUpdatePanel;
        this.selfUpdateText = selfUpdateText;
        this.releaseNotesPanel = releaseNotesPanel;
        this.releaseNotesTitle = releaseNotesTitle;
        this.releaseNotesBody = releaseNotesBody;
        this.phoneSectionBadge = phoneSectionBadge;
        this.wearSectionBadges = wearSectionBadges == null ? List.of() : List.copyOf(wearSectionBadges);
        this.phoneVersionView = phoneVersionView;
        this.phoneUpdateView = phoneUpdateView;
        this.installPhoneButton = installPhoneButton;
        this.openPhoneButton = openPhoneButton;
        this.bandUpdateView = bandUpdateView;
        this.resetBandPackageButton = resetBandPackageButton;
        this.watchUpdateView = watchUpdateView;
        this.resetWatchPackageButton = resetWatchPackageButton;
    }

    GitHubRelease.Updates updates() {
        return updates;
    }

    UpdateChannel.Channel activeChannel() {
        return UpdateChannel.load(host.deviceSettings());
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    void registerPhoneResults() {
        IntentFilter filter = new IntentFilter(PhoneInstall.resultAction(activity));
        String permission = activity.getPackageName() + ".PHONE_INSTALL_STATUS";
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(phoneInstallResults, filter, permission, null, Context.RECEIVER_NOT_EXPORTED);
        } else {
            activity.registerReceiver(phoneInstallResults, filter, permission, null);
        }
    }

    void unregisterPhoneResults() {
        main.removeCallbacks(phoneSessionWatchdog);
        activity.unregisterReceiver(phoneInstallResults);
    }

    void refreshPhoneVersion() {
        refreshUpdates();
        if (installPhoneButton != null) {
            installPhoneButton.setEnabled(!runner.isBusy() && host.packages() != null && phoneSession < 0);
        }
    }

    void installPhone(int permissionRequestCode) {
        if (runner.isBusy() || host.packages() == null || phoneSession >= 0) return;
        host.focusPhoneFeedback();
        boolean shizukuReadyAtStart = InstallerShizukuBridge.isShizukuReady();
        if (!shizukuReadyAtStart && !activity.getPackageManager().canRequestPackageInstalls()) {
            InstallerShizukuBridge.requestPermissionIfNeeded();
            openInstallPermission(permissionRequestCode);
            return;
        }
        GitHubRelease.Release release = updates.forTarget(InstallTarget.PHONE);
        runner.runOperation("正在准备口袋车控", 65, false, operation -> {
            InstallPackages.Selected selected = host.installPackages().resolve(InstallTarget.PHONE, release, operation::report);
            AppUpdate.Installed installed = PhoneInstall.installedVersion(activity);
            if (installed != null && installed.code() > selected.versionCode()) {
                throw new InstallFailure("手机已装口袋车控 " + installed.label() + "（构建号 #" + installed.code()
                        + "）。本次安装包 v" + selected.version() + " 的构建号为 #" + selected.versionCode()
                        + "，Android 会阻止低构建号覆盖。");
            }
            String shizukuFallbackNote = "";
            if (InstallerShizukuBridge.isShizukuReady()) {
                operation.report("正在通过 Shizuku 静默安装口袋车控", -1);
                InstallerShizukuBridge.SilentInstallResult silent =
                        InstallerShizukuBridge.trySilentInstallApk(
                                activity,
                                InstallTarget.PHONE.packageName,
                                selected.versionCode(),
                                selected.bytes());
                if (silent.succeeded()) {
                    return new PreparedPhone(
                            -2,
                            selected.label() + " · Shizuku 静默秒装",
                            selected.releaseTag(),
                            selected.preview(),
                            false,
                            selected.versionCode(),
                            true,
                            "");
                }
                shizukuFallbackNote = silent.fallbackNotice();
                if (!activity.getPackageManager().canRequestPackageInstalls()) {
                    throw new InstallFailure(shizukuFallbackNote.isEmpty()
                            ? "Shizuku 静默安装未放行，请先允许安装助手安装未知应用后重试。"
                            : shizukuFallbackNote);
                }
            }
            operation.report("正在提交给安卓安装程序", -1);
            return new PreparedPhone(
                    PhoneInstall.prepare(activity, selected.bytes()),
                    selected.label(),
                    selected.releaseTag(),
                    selected.preview(),
                    false,
                    selected.versionCode(),
                    false,
                    shizukuFallbackNote);
        }, this::submitPhone, prepared -> {
            if (!prepared.silentlyInstalled() && prepared.id() >= 0) {
                PhoneInstall.abandon(activity, prepared.id());
            }
        },
                failure -> handleReleaseOperationFailure(
                        QuarkSoftPrompt.TimeoutScope.PHONE_APP, failure, "未能准备口袋车控安装。请重试。"),
                lastStage -> handleReleaseOperationTimeout(
                        QuarkSoftPrompt.TimeoutScope.PHONE_APP, lastStage));
    }

    void updateInstaller(int selfPermissionRequestCode) {
        if (runner.isBusy() || phoneSession >= 0) return;
        GitHubRelease.Asset asset = latestInstaller;
        AppUpdate.Installed installed = PhoneInstall.selfVersion(activity);
        if (installed == null || AppUpdate.availableInstallerVersion(asset, installed) == null) return;
        host.focusPhoneFeedback();
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            openInstallPermission(selfPermissionRequestCode);
            return;
        }
        runner.runOperation("正在下载安装助手新版", 90, false, operation -> {
            operation.report("正在下载安装助手 v" + asset.displayVersion(), -1);
            GitHubRelease.Download download = GitHubRelease.download(asset);
            operation.report("正在提交给安卓安装程序", -1);
            return new PreparedPhone(
                    PhoneInstall.prepareSelf(activity, download.bytes()),
                    download.source() + " · v" + asset.displayVersion(),
                    asset.tag(),
                    asset.isPreview(),
                    true,
                    asset.versionCode(),
                    false,
                    "");
        }, this::submitPhone, prepared -> PhoneInstall.abandon(activity, prepared.id()),
                failure -> handleReleaseOperationFailure(
                        QuarkSoftPrompt.TimeoutScope.INSTALLER_SELF, failure, "安装助手更新失败。请检查网络或重试。"),
                lastStage -> handleReleaseOperationTimeout(
                        QuarkSoftPrompt.TimeoutScope.INSTALLER_SELF, lastStage));
    }

    private void handleReleaseOperationFailure(QuarkSoftPrompt.TimeoutScope scope,
                                               Exception failure,
                                               String fallbackMessage) {
        String message = InstallerOperationRunner.failureMessage(failure, fallbackMessage);
        QuarkSoftPrompt.TimeoutGuide guide = QuarkSoftPrompt.evaluateTimeoutGuide(scope, false, "", failure);
        if (guide != null) {
            host.onOperationTimeoutQuarkGuide(guide, message);
        } else {
            host.setStatus(message);
        }
    }

    private void handleReleaseOperationTimeout(QuarkSoftPrompt.TimeoutScope scope, String lastStage) {
        QuarkSoftPrompt.TimeoutGuide guide = QuarkSoftPrompt.evaluateTimeoutGuide(scope, true, lastStage, null);
        if (guide != null) {
            host.onOperationTimeoutQuarkGuide(guide, guide.statusFallback());
        } else {
            host.setStatus("下载或安装响应超时，请稍后重试。");
        }
    }

    @SuppressWarnings("deprecation")
    private void openInstallPermission(int request) {
        host.focusPhoneFeedback();
        host.setStatus("首次请在安卓设置中允许此助手安装应用。");
        Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.fromParts("package", activity.getPackageName(), null));
        try {
            activity.startActivityForResult(settings, request);
        } catch (ActivityNotFoundException unavailable) {
            host.setStatus("请在系统设置中允许此助手安装未知应用，再回来安装。");
        }
    }

    private void submitPhone(PreparedPhone prepared) {
        host.focusPhoneFeedback();
        if (prepared.silentlyInstalled()) {
            clearPendingPhoneSessionState();
            refreshPhoneVersion();
            if (prepared.selfUpdate()) {
                host.setStatus(prepared.source() + "\n车控安装助手已更新。");
            } else {
                finalizeSuccessfulPhoneCompanionInstall(
                        prepared.source(),
                        prepared.preview(),
                        prepared.releaseTag() == null ? "" : prepared.releaseTag());
            }
            return;
        }
        if (!host.isVisible()) {
            PhoneInstall.abandon(activity, prepared.id());
            host.setStatus("请回到助手，点「安装或更新」并确认系统提示。");
            return;
        }
        phoneSession = prepared.id();
        phoneSource = prepared.source();
        phoneReleaseTag = prepared.releaseTag() == null ? "" : prepared.releaseTag();
        phonePreviewSession = prepared.preview();
        phoneSelfSession = prepared.selfUpdate();
        phoneExpectedCode = prepared.expectedVersionCode();
        refreshPhoneVersion();
        try {
            PhoneInstall.commit(activity, phoneSession);
            String note = prepared.shizukuFallbackNote() == null ? "" : prepared.shizukuFallbackNote().trim();
            String waitLine = note.isEmpty()
                    ? (phoneSource + "\n等待安卓系统确认安装。")
                    : (phoneSource + "\n" + note + "\n等待安卓系统确认安装。");
            host.setStatus(waitLine);
            schedulePhoneSessionWatchdog();
        } catch (IOException | SecurityException | IllegalStateException failed) {
            main.removeCallbacks(phoneSessionWatchdog);
            PhoneInstall.abandon(activity, phoneSession);
            clearPendingPhoneSessionState();
            refreshPhoneVersion();
            host.setStatus("安卓安装程序无法打开，请检查安装权限后重试。");
        }
    }

    private void schedulePhoneSessionWatchdog() {
        main.removeCallbacks(phoneSessionWatchdog);
        main.postDelayed(phoneSessionWatchdog, QuarkSoftPrompt.PHONE_INSTALL_SESSION_TIMEOUT_MS);
    }

    private void clearPendingPhoneSessionState() {
        phoneSession = -1;
        phoneReleaseTag = "";
        phonePreviewSession = false;
        phoneSelfSession = false;
        phoneExpectedCode = 0;
    }

    void reconcilePendingPhoneSessionOnResume() {
        if (phoneSession < 0) return;
        if (checkAndFinalizeIfAlreadyInstalled()) {
            return;
        }
    }

    private boolean checkAndFinalizeIfAlreadyInstalled() {
        if (phoneSession < 0 || phoneExpectedCode <= 0) return false;
        AppUpdate.Installed installed = phoneSelfSession
                ? PhoneInstall.selfVersion(activity)
                : PhoneInstall.installedVersion(activity);
        if (installed != null && installed.code() >= phoneExpectedCode) {
            main.removeCallbacks(phoneSessionWatchdog);
            String finishedTag = phoneReleaseTag;
            boolean finishedPreview = phonePreviewSession;
            boolean finishedSelf = phoneSelfSession;
            String finishedSource = phoneSource;
            clearPendingPhoneSessionState();
            refreshPhoneVersion();
            if (!finishedSelf) {
                finalizeSuccessfulPhoneCompanionInstall(finishedSource, finishedPreview, finishedTag);
            } else {
                host.setStatus(finishedSource + "\n车控安装助手已完成更新。");
            }
            return true;
        }
        return false;
    }

    private void onPhoneInstallSessionTimeout() {
        if (activity.isDestroyed() || phoneSession < 0) return;
        if (checkAndFinalizeIfAlreadyInstalled()) {
            return;
        }
        boolean wasSelf = phoneSelfSession;
        int abandonedId = phoneSession;
        clearPendingPhoneSessionState();
        PhoneInstall.abandon(activity, abandonedId);
        host.focusPhoneFeedback();
        refreshPhoneVersion();
        QuarkSoftPrompt.TimeoutScope scope = wasSelf
                ? QuarkSoftPrompt.TimeoutScope.INSTALLER_SELF
                : QuarkSoftPrompt.TimeoutScope.PHONE_APP;
        QuarkSoftPrompt.TimeoutGuide guide = QuarkSoftPrompt.buildTimeoutGuide(
                QuarkSoftPrompt.TimeoutKind.INSTALL_TIMEOUT, scope);
        if (guide != null) {
            host.onOperationTimeoutQuarkGuide(guide, guide.statusFallback());
        }
    }

    private void finalizeSuccessfulPhoneCompanionInstall(String sourceLabel,
                                                         boolean finishedPreview,
                                                         String finishedTag) {
        host.deviceSettings().edit().putString("target", InstallTarget.PHONE.name()).apply();
        host.onPhoneInstalled(
                finishedPreview ? UpdateChannel.Channel.PREVIEW : UpdateChannel.Channel.STABLE,
                finishedTag);
        host.setStatus(sourceLabel + "\n口袋车控已安装，可直接打开。");
        AppUpdate.Installed installed = PhoneInstall.installedVersion(activity);
        String installedVer = installed == null ? "" : installed.version();
        QuarkSoftPrompt.Trigger trigger = QuarkSoftPrompt.recordAndEvaluatePhoneInstall(
                host.deviceSettings(), installedVer, System.currentTimeMillis());
        if (trigger != null) {
            host.onQuarkSoftPrompt(trigger);
        }
    }

    @SuppressWarnings("deprecation")
    private void onPhoneInstallResult(Intent result) {
        int state = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (state == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = Build.VERSION.SDK_INT >= 33
                    ? result.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class)
                    : result.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null && host.isVisible()) {
                try {
                    activity.startActivity(confirm);
                    schedulePhoneSessionWatchdog();
                    return;
                } catch (ActivityNotFoundException | SecurityException ignored) {
                }
            }
            PhoneInstall.abandon(activity, phoneSession);
        }
        main.removeCallbacks(phoneSessionWatchdog);
        String finishedSource = phoneSource;
        String finishedTag = phoneReleaseTag;
        boolean finishedPreview = phonePreviewSession;
        boolean finishedSelf = phoneSelfSession;
        clearPendingPhoneSessionState();
        host.focusPhoneFeedback();
        refreshPhoneVersion();
        if (state == PackageInstaller.STATUS_SUCCESS) {
            if (finishedSelf) {
                host.setStatus(finishedSource + "\n车控安装助手已更新。");
            } else {
                finalizeSuccessfulPhoneCompanionInstall(finishedSource, finishedPreview, finishedTag);
            }
        } else if (state == PackageInstaller.STATUS_FAILURE_ABORTED) {
            host.setStatus(finishedSelf ? "已取消安装助手更新。" : "已取消口袋车控安装。");
        } else if (state == PackageInstaller.STATUS_FAILURE_CONFLICT) {
            host.setStatus("安卓系统报告应用冲突，请核对已装应用的安装来源。");
        } else {
            String extraMsg = result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            if (QuarkSoftPrompt.isTimeoutMessage(extraMsg)) {
                QuarkSoftPrompt.TimeoutScope scope = finishedSelf
                        ? QuarkSoftPrompt.TimeoutScope.INSTALLER_SELF
                        : QuarkSoftPrompt.TimeoutScope.PHONE_APP;
                QuarkSoftPrompt.TimeoutGuide guide = QuarkSoftPrompt.buildTimeoutGuide(
                        QuarkSoftPrompt.TimeoutKind.INSTALL_TIMEOUT, scope);
                if (guide != null) {
                    host.onOperationTimeoutQuarkGuide(guide, guide.statusFallback());
                    return;
                }
            }
            host.setStatus("安卓系统未完成安装。请核对安装权限和系统提示后重试。");
        }
    }

    void checkForUpdates() {
        checkForUpdates(false);
    }

    void checkForUpdates(boolean force) {
        long now = SystemClock.elapsedRealtime();
        long interval = updates.isEmpty() ? 30_000 : UPDATE_INTERVAL_MS;
        if (host.packages() == null) return;
        if (!force && (checkingRelease || now - lastReleaseCheck < interval)) return;

        checkingRelease = true;
        lastReleaseCheck = now;
        final long generation = ++checkGeneration;
        final UpdateChannel.Channel requestedChannel = activeChannel();
        final int selfCode = selfInstallerCode();
        refreshUpdates();

        runner.versionWorker().execute(() -> {
            GitHubRelease.Updates result = GitHubRelease.latestUpdates(requestedChannel, selfCode);
            main.post(() -> {
                if (activity.isDestroyed() || generation != checkGeneration) return;
                updates = result;
                checkingRelease = false;
                refreshUpdates();
            });
            GitHubRelease.Asset installer = GitHubRelease.latestInstaller(
                    result.companion(), requestedChannel, selfCode);
            main.post(() -> {
                if (activity.isDestroyed() || generation != checkGeneration) return;
                latestInstaller = installer;
                refreshSelfUpdate();
            });
        });
    }

    private int selfInstallerCode() {
        AppUpdate.Installed self = PhoneInstall.selfVersion(activity);
        if (self == null || self.code() <= 0) return 0;
        return (int) Math.min(Integer.MAX_VALUE, self.code());
    }

    void refreshUpdates() {
        if (phoneVersionView == null) return;
        AppUpdate.Installed phone = PhoneInstall.installedVersion(activity);
        phoneVersionView.setText(phone == null ? activity.getString(R.string.phone_not_installed)
                : activity.getString(R.string.phone_installed, phone.label()));
        openPhoneButton.setVisibility(phone == null ? View.GONE : View.VISIBLE);
        BundledPackages packages = host.packages();
        if (packages == null) {
            host.onPhoneReadinessUpdated(phone, null);
            return;
        }

        UpdateChannel.Channel channel = activeChannel();
        boolean previewMode = channel.isPreview();
        GitHubRelease.Release phoneOnlineRelease = updates.forTarget(InstallTarget.PHONE);
        GitHubRelease.Release wearOnlineRelease = updates.forTarget(activeWearableTarget());
        String summaryTag = formatOnlineReleaseSummaryTag(
                phoneOnlineRelease == null ? "" : phoneOnlineRelease.tag(),
                wearOnlineRelease == null ? "" : wearOnlineRelease.tag());
        boolean hasAnyNotes = (phoneOnlineRelease != null && !phoneOnlineRelease.body().isEmpty())
                || (wearOnlineRelease != null && !wearOnlineRelease.body().isEmpty());

        if (checkingRelease) {
            updateSourceView.setText(previewMode ? R.string.update_checking_preview : R.string.update_checking);
            updateSourceView.setTextColor(previewMode ? host.palette().warning() : host.secondaryColor());
        } else if (!summaryTag.isEmpty()) {
            if (previewMode) {
                updateSourceView.setText(activity.getString(
                        updates.hasAnyPreviewRelease()
                                ? R.string.update_preview_active
                                : R.string.update_preview_fallback_stable,
                        summaryTag));
                updateSourceView.setTextColor(host.palette().warning());
            } else {
                updateSourceView.setText(activity.getString(
                        hasAnyNotes ? R.string.update_checked_notes : R.string.update_checked,
                        summaryTag));
                updateSourceView.setTextColor(hasAnyNotes ? host.accentColor() : host.secondaryColor());
            }
        } else if (lastReleaseCheck >= 0) {
            updateSourceView.setText(previewMode ? R.string.update_preview_unavailable : R.string.update_unavailable);
            updateSourceView.setTextColor(previewMode ? host.palette().warning() : host.secondaryColor());
        }

        WearableProfile selectedWearable = host.selectedWearable();
        InstallTarget rpk = selectedWearable != null && selectedWearable.target.isRpk()
                ? host.effectiveTarget(selectedWearable) : InstallTarget.BAND;
        BundledPackages.Package bundledRpk = rpk.bundled(packages);
        String mac = WearableLog.address(host.currentBandAddressText());
        int code = host.deviceSettings().getInt("bandVersion:" + mac, 0);
        String bandVersion = host.deviceSettings().getString("bandVersionName:" + mac, "");
        if (bandVersion.isEmpty() && code == bundledRpk.versionCode()) bandVersion = bundledRpk.version();
        AppUpdate.Installed band = code > 0 ? new AppUpdate.Installed(bandVersion, code) : null;

        WatchInstallController watchController = host.watchController();
        boolean matchesWatch = watchController.matchesProbedEndpoint();
        AppUpdate.Installed watch = matchesWatch && watchController.isWatchRead() ? watchController.watchedVersion() : null;

        AppUpdate phoneResult = showUpdate(packages, InstallTarget.PHONE, phone, phoneUpdateView, "", null);
        syncPhoneInstallButtonLabel(phoneOnlineRelease, phoneResult);
        host.onPhoneReadinessUpdated(phone, phoneResult);
        boolean phoneHasUpdate = phoneResult.comparison() == AppUpdate.Comparison.UPDATE;
        InstallPackages.LocalPackage bandPackage = host.bandLocalPackage();
        AppUpdate bandResult = showUpdate(packages, rpk, band, bandUpdateView,
                band == null ? activity.getString(R.string.band_version_unknown)
                        : activity.getString(R.string.band_version_known, band.label()),
                bandPackage);
        boolean bandHasUpdate = bandPackage == null && bandResult.comparison() == AppUpdate.Comparison.UPDATE;
        resetBandPackageButton.setVisibility(bandPackage == null ? View.GONE : View.VISIBLE);

        String watchStatus;
        if (matchesWatch && watchController.isWatchReading()) watchStatus = activity.getString(R.string.watch_version_reading);
        else if (watch != null) watchStatus = activity.getString(R.string.watch_version_known, watch.label());
        else if (matchesWatch && watchController.isWatchRead()) watchStatus = activity.getString(R.string.watch_version_missing);
        else watchStatus = activity.getString(R.string.watch_version_unknown);
        InstallPackages.LocalPackage watchPackage = host.watchLocalPackage();
        AppUpdate watchResult = showUpdate(packages, InstallTarget.WATCH, watch, watchUpdateView, watchStatus, watchPackage);
        boolean watchHasUpdate = watchPackage == null && watchResult.comparison() == AppUpdate.Comparison.UPDATE;
        resetWatchPackageButton.setVisibility(watchPackage == null ? View.GONE : View.VISIBLE);

        applySectionBadge(phoneSectionBadge, R.string.target_phone, phoneHasUpdate, phoneResult.preview());
        boolean wearHasUpdate = selectedWearable == null
                ? (bandHasUpdate || watchHasUpdate)
                : (selectedWearable.isAndroidWatchApk() ? watchHasUpdate : bandHasUpdate);
        boolean wearPreview = selectedWearable == null
                ? (bandResult.preview() || watchResult.preview())
                : (selectedWearable.isAndroidWatchApk() ? watchResult.preview() : bandResult.preview());
        for (TextView wearBadge : wearSectionBadges) {
            applySectionBadge(wearBadge, R.string.target_wearable, wearHasUpdate, wearPreview);
        }
        host.onTabUpdateBadgesChanged(phoneHasUpdate, wearHasUpdate);
        refreshSelfUpdate();
        refreshReleaseNotes(phoneResult, bandResult, watchResult);
    }

    private void syncPhoneInstallButtonLabel(GitHubRelease.Release phoneRelease, AppUpdate phoneResult) {
        if (installPhoneButton == null) return;
        if (phoneRelease != null && phoneRelease.isPreview()
                && phoneResult != null
                && (phoneResult.comparison() == AppUpdate.Comparison.UPDATE
                    || phoneResult.comparison() == AppUpdate.Comparison.UNKNOWN)) {
            installPhoneButton.setText(activity.getString(
                    R.string.install_preview_version,
                    phoneRelease.version(),
                    phoneRelease.badgeOrDefault()));
        } else {
            installPhoneButton.setText(R.string.install_or_update);
        }
    }

    private void applySectionBadge(TextView badge, int titleRes, boolean hasUpdate, boolean isPreview) {
        if (badge == null) return;
        String base = activity.getString(titleRes);
        badge.setText(hasUpdate ? activity.getString(R.string.update_tab, base) : base);
        int activeColor = isPreview ? host.palette().warning() : host.accentColor();
        badge.setTextColor(hasUpdate ? activeColor : host.secondaryColor());
    }

    static String formatOnlineReleaseSummaryTag(String phoneTag, String wearTag) {
        String p = phoneTag == null ? "" : phoneTag.trim();
        String w = wearTag == null ? "" : wearTag.trim();
        if (p.isEmpty()) return w;
        if (w.isEmpty() || p.equalsIgnoreCase(w)) return p;
        return p + " / " + w;
    }

    private void refreshSelfUpdate() {
        if (selfUpdatePanel == null || selfUpdateText == null) return;
        AppUpdate.Installed self = PhoneInstall.selfVersion(activity);
        String next = AppUpdate.availableInstallerVersion(latestInstaller, self);
        if (next == null || self == null) {
            selfUpdatePanel.setVisibility(View.GONE);
            return;
        }
        String prefix = (latestInstaller != null && latestInstaller.isPreview())
                ? "发现安装助手预览版 v"
                : "发现安装助手新版 v";
        selfUpdateText.setText(prefix + next + "（当前 " + self.label() + "）· 点此更新");
        selfUpdatePanel.setVisibility(View.VISIBLE);
    }

    private void refreshReleaseNotes(AppUpdate phoneResult, AppUpdate bandResult, AppUpdate watchResult) {
        if (releaseNotesPanel == null) return;
        InstallTarget target = selectStackedReleaseNotesTarget(
                host.selectedWearable(),
                activeWearableTarget(),
                hasOnlineUpdate(phoneResult),
                hasOnlineUpdate(bandResult),
                hasOnlineUpdate(watchResult));
        AppUpdate update = switch (target) {
            case PHONE -> phoneResult;
            case WATCH -> watchResult;
            default -> bandResult;
        };
        GitHubRelease.Release release = updates.forTarget(target);
        inlineNotes = hasOnlineUpdate(update) ? release : null;
        if (inlineNotes == null || (inlineNotes.body().isEmpty() && inlineNotes.knownRisks().isEmpty())) {
            releaseNotesPanel.setVisibility(View.GONE);
            return;
        }
        releaseNotesTitle.setText(releaseNotesHeading(inlineNotes));
        releaseNotesTitle.setTextColor(inlineNotes.isPreview() ? host.palette().warning() : host.accentColor());
        releaseNotesBody.setText(composeReleaseNotesBody(inlineNotes));
        releaseNotesPanel.setVisibility(View.VISIBLE);
    }

    private String composeReleaseNotesBody(GitHubRelease.Release release) {
        if (release == null) return "";
        if (release.isPreview() && !release.knownRisks().isEmpty()) {
            String riskHeader = activity.getString(R.string.preview_known_risks_prefix, release.knownRisks());
            if (release.body().isEmpty()) return riskHeader;
            return riskHeader + "\n\n" + release.body();
        }
        return release.body();
    }

    static InstallTarget selectStackedReleaseNotesTarget(WearableProfile selectedWearable,
                                                         InstallTarget effectiveWearTarget,
                                                         boolean phoneOnlineUpdate,
                                                         boolean bandOnlineUpdate,
                                                         boolean watchOnlineUpdate) {
        if (phoneOnlineUpdate) {
            return InstallTarget.PHONE;
        }
        InstallTarget wearCandidate = effectiveWearTarget == null ? InstallTarget.BAND : effectiveWearTarget;
        return selectReleaseNotesTarget(wearCandidate, selectedWearable, bandOnlineUpdate, watchOnlineUpdate);
    }

    static InstallTarget selectReleaseNotesTarget(InstallTarget visibleTarget, WearableProfile selectedWearable,
                                                  boolean bandOnlineUpdate, boolean watchOnlineUpdate) {
        if (visibleTarget == InstallTarget.BAND && selectedWearable == null
                && !bandOnlineUpdate && watchOnlineUpdate) {
            return InstallTarget.WATCH;
        }
        return visibleTarget;
    }

    private InstallTarget activeWearableTarget() {
        WearableProfile selected = host.selectedWearable();
        return selected == null ? InstallTarget.BAND : host.effectiveTarget(selected);
    }

    static boolean hasOnlineUpdate(AppUpdate update) {
        return update != null && update.online()
                && update.comparison() != AppUpdate.Comparison.CURRENT
                && update.comparison() != AppUpdate.Comparison.AHEAD_PREVIEW;
    }

    private String releaseNotesHeading(GitHubRelease.Release release) {
        String base = activity.getString(R.string.release_notes_title, release.tag());
        return formatReleaseNotesHeading(base, release.tag(), release.name());
    }

    static String formatReleaseNotesHeading(String baseTitle, String tag, String name) {
        if (name != null && !name.isEmpty() && !name.equalsIgnoreCase(tag)) {
            return baseTitle + " · " + name;
        }
        return baseTitle;
    }

    void showReleaseNotesDialog() {
        showReleaseNotesDialog(false);
    }

    void showAllReleaseNotesDialog() {
        showReleaseNotesDialog(true);
    }

    private void showReleaseNotesDialog(boolean includeChannelSwitcher) {
        GitHubRelease.Release phoneRel = updates.forTarget(InstallTarget.PHONE);
        GitHubRelease.Release wearRel = updates.forTarget(activeWearableTarget());
        String dialogTitle;
        String dialogBody;
        if (!includeChannelSwitcher && inlineNotes != null
                && (!inlineNotes.body().isEmpty() || !inlineNotes.knownRisks().isEmpty())) {
            dialogTitle = releaseNotesHeading(inlineNotes);
            dialogBody = composeReleaseNotesBody(inlineNotes);
        } else if (phoneRel != null && !composeReleaseNotesBody(phoneRel).isEmpty()
                && wearRel != null && !composeReleaseNotesBody(wearRel).isEmpty()
                && !phoneRel.tag().equalsIgnoreCase(wearRel.tag())) {
            dialogTitle = includeChannelSwitcher
                    ? activity.getString(R.string.channel_dialog_title)
                    : activity.getString(R.string.release_notes_title,
                            formatOnlineReleaseSummaryTag(phoneRel.tag(), wearRel.tag()));
            dialogBody = "【" + releaseNotesHeading(phoneRel) + "】\n" + composeReleaseNotesBody(phoneRel)
                    + "\n\n【" + releaseNotesHeading(wearRel) + "】\n" + composeReleaseNotesBody(wearRel);
        } else {
            GitHubRelease.Release single = (!includeChannelSwitcher && inlineNotes != null
                    && !composeReleaseNotesBody(inlineNotes).isEmpty())
                    ? inlineNotes
                    : (phoneRel != null && !composeReleaseNotesBody(phoneRel).isEmpty() ? phoneRel : wearRel);
            if (single == null || composeReleaseNotesBody(single).isEmpty()) {
                if (!includeChannelSwitcher) return;
                dialogTitle = activity.getString(R.string.channel_dialog_title);
                dialogBody = activity.getString(R.string.channel_notes_empty);
            } else {
                dialogTitle = includeChannelSwitcher
                        ? activity.getString(R.string.channel_dialog_title)
                        : releaseNotesHeading(single);
                dialogBody = "【" + releaseNotesHeading(single) + "】\n" + composeReleaseNotesBody(single);
            }
        }

        InstallerUiKit kit = host.uiKit();
        if (!includeChannelSwitcher || kit == null) {
            InstallerBottomSheet.create(activity, host.palette())
                    .title(dialogTitle)
                    .message(dialogBody)
                    .selectableMessage(true)
                    .primaryAction(android.R.string.ok, null)
                    .show();
            return;
        }

        InstallerBottomSheet.Handle[] sheetRef = new InstallerBottomSheet.Handle[1];
        LinearLayout custom = kit.column();
        UpdateChannel.Channel current = activeChannel();

        InstallerUiKit.SegmentedCapsuleBar channelBar = kit.new SegmentedCapsuleBar(
                activity,
                new CharSequence[]{
                        activity.getString(R.string.channel_tab_stable),
                        activity.getString(R.string.channel_tab_preview)
                },
                false);
        channelBar.select(current.isPreview() ? 1 : 0, false);
        kit.add(custom, channelBar, 0);

        TextView channelHint = kit.mutedText(
                activity.getString(current.isPreview() ? R.string.channel_hint_preview : R.string.channel_hint_stable),
                12.5f);
        kit.add(custom, channelHint, 8);

        if (!TextUtils.isEmpty(dialogBody)) {
            LinearLayout notesBox = kit.insetTile();
            TextView notesText = kit.mutedText(dialogBody, 13.5f);
            notesText.setTextIsSelectable(true);
            kit.add(notesBox, notesText, 0);
            kit.add(custom, notesBox, 12);
        }

        channelBar.setOnTabSelectedListener(index -> {
            UpdateChannel.Channel target = index == 1
                    ? UpdateChannel.Channel.PREVIEW
                    : UpdateChannel.Channel.STABLE;
            if (target == activeChannel()) return;
            if (target == UpdateChannel.Channel.PREVIEW) {
                if (sheetRef[0] != null) sheetRef[0].dismiss();
                showPreviewConsentSheet();
            } else {
                applyChannelSelection(UpdateChannel.Channel.STABLE);
                if (sheetRef[0] != null) sheetRef[0].dismiss();
            }
        });

        sheetRef[0] = InstallerBottomSheet.create(activity, host.palette())
                .title(dialogTitle)
                .customView(custom, true)
                .primaryAction(android.R.string.ok, null)
                .show();
    }

    private void showPreviewConsentSheet() {
        InstallerBottomSheet.create(activity, host.palette())
                .title(R.string.channel_consent_title)
                .message(R.string.channel_consent_body)
                .primaryAction(R.string.channel_consent_confirm,
                        () -> applyChannelSelection(UpdateChannel.Channel.PREVIEW))
                .secondaryAction(R.string.channel_consent_cancel, null)
                .show();
    }

    private void applyChannelSelection(UpdateChannel.Channel next) {
        UpdateChannel.save(host.deviceSettings(), next, System.currentTimeMillis());
        host.setStatus(activity.getString(next.isPreview()
                ? R.string.channel_switched_preview
                : R.string.channel_switched_stable));
        checkForUpdates(true);
    }

    private AppUpdate showUpdate(BundledPackages packages, InstallTarget target, AppUpdate.Installed installed,
                                 TextView label, String installedLabel, InstallPackages.LocalPackage local) {
        BundledPackages.Package bundled = target.bundled(packages);
        UpdateChannel.Channel channel = activeChannel();
        boolean hasHistory = UpdateChannel.hasPreviewHistory(host.deviceSettings());
        AppUpdate update = AppUpdate.compare(
                bundled, updates.forTarget(target), target, installed, channel, hasHistory);
        if (local != null) {
            String detail = activity.getString(R.string.local_package_selected, installedLabel,
                    local.selected().label(), local.name());
            label.setTextColor(host.accentColor());
            label.setText(detail);
            return update;
        }
        if (bundled == null && !update.online() && update.available().isEmpty()) {
            String detail = activity.getString(R.string.update_online_only_unavailable);
            label.setTextColor(host.secondaryColor());
            label.setText(installedLabel.isEmpty() ? detail : installedLabel + "\n" + detail);
            return update;
        }
        int onlineFormatRes = update.preview()
                ? R.string.update_online_preview_version
                : R.string.update_online_version;
        String available = activity.getString(
                update.online() ? onlineFormatRes : R.string.update_local_version,
                update.displayVersion());
        boolean newer = update.comparison() == AppUpdate.Comparison.UPDATE;
        String detail = switch (update.comparison()) {
            case UPDATE -> activity.getString(R.string.update_available, available);
            case CURRENT -> activity.getString(R.string.update_current, available);
            case UNKNOWN -> activity.getString(R.string.update_package, available);
            case CODE_CONFLICT -> activity.getString(R.string.update_code_conflict, available,
                    installed.code(), update.availableCode() > 0
                            ? update.availableCode()
                            : (bundled == null ? 0 : bundled.versionCode()));
            case AHEAD_PREVIEW -> activity.getString(R.string.update_ahead_preview,
                    installed == null ? "" : installed.label(),
                    installed == null ? 0L : installed.code(),
                    available);
        };
        int highlightColor = update.preview() ? host.palette().warning() : host.accentColor();
        label.setTextColor(newer ? highlightColor : host.secondaryColor());
        label.setText(installedLabel.isEmpty() ? detail : installedLabel + "\n" + detail);
        return update;
    }
}
