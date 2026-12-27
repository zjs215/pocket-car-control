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
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.util.List;

/**
 * Coordinates online release update checking, release notes display, self-update,
 * and Android PackageInstaller sessions for the companion phone APK.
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
        default void onTabUpdateBadgesChanged(boolean phoneHasUpdate, boolean wearHasUpdate) {}
        default InstallerMiuixPrimitives.Palette palette() { return InstallerMiuixPrimitives.paletteFor(false, true); }
    }

    private record PreparedPhone(int id, String source) {}

    private final Activity activity;
    private final Handler main;
    private final InstallerOperationRunner runner;
    private final Host host;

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
    private long lastReleaseCheck = -UPDATE_INTERVAL_MS;
    private int phoneSession = -1;
    private String phoneSource = "";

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
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            openInstallPermission(permissionRequestCode);
            return;
        }
        GitHubRelease.Release release = updates.forTarget(InstallTarget.PHONE);
        runner.runOperation("正在准备口袋车控", "未能准备口袋车控安装。请重试。", 65, false, operation -> {
            InstallPackages.Selected selected = host.installPackages().resolve(InstallTarget.PHONE, release, operation::report);
            AppUpdate.Installed installed = PhoneInstall.installedVersion(activity);
            if (installed != null && installed.code() > selected.versionCode()) {
                throw new InstallFailure("手机已装口袋车控 " + installed.label() + "（构建号 #" + installed.code()
                        + "）。本次安装包 v" + selected.version() + " 的构建号为 #" + selected.versionCode()
                        + "，Android 会阻止低构建号覆盖。");
            }
            operation.report("正在提交给安卓安装程序", -1);
            return new PreparedPhone(PhoneInstall.prepare(activity, selected.bytes()), selected.label());
        }, this::submitPhone, prepared -> PhoneInstall.abandon(activity, prepared.id()));
    }

    void updateInstaller(int selfPermissionRequestCode) {
        if (runner.isBusy() || phoneSession >= 0) return;
        GitHubRelease.Asset asset = latestInstaller;
        AppUpdate.Installed installed = PhoneInstall.selfVersion(activity);
        if (installed == null || AppUpdate.availableInstallerVersion(asset, installed.version()) == null) return;
        host.focusPhoneFeedback();
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            openInstallPermission(selfPermissionRequestCode);
            return;
        }
        runner.runOperation("正在下载安装助手新版", "安装助手更新失败。请检查网络或重试。", 90, false, operation -> {
            operation.report("正在下载安装助手 v" + asset.version(), -1);
            GitHubRelease.Download download = GitHubRelease.download(asset);
            operation.report("正在提交给安卓安装程序", -1);
            return new PreparedPhone(PhoneInstall.prepareSelf(activity, download.bytes()),
                    download.source() + " · v" + asset.version());
        }, this::submitPhone, prepared -> PhoneInstall.abandon(activity, prepared.id()));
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
        if (!host.isVisible()) {
            PhoneInstall.abandon(activity, prepared.id());
            host.setStatus("请回到助手，点「安装或更新」并确认系统提示。");
            return;
        }
        phoneSession = prepared.id();
        phoneSource = prepared.source();
        refreshPhoneVersion();
        try {
            PhoneInstall.commit(activity, phoneSession);
            host.setStatus(phoneSource + "\n等待安卓系统确认安装。");
        } catch (IOException | SecurityException | IllegalStateException failed) {
            PhoneInstall.abandon(activity, phoneSession);
            phoneSession = -1;
            refreshPhoneVersion();
            host.setStatus("安卓安装程序无法打开，请检查安装权限后重试。");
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
                    return;
                } catch (ActivityNotFoundException | SecurityException ignored) {
                }
            }
            PhoneInstall.abandon(activity, phoneSession);
        }
        phoneSession = -1;
        host.focusPhoneFeedback();
        refreshPhoneVersion();
        if (state == PackageInstaller.STATUS_SUCCESS) {
            host.deviceSettings().edit().putString("target", InstallTarget.PHONE.name()).apply();
            host.setStatus(phoneSource + "\n口袋车控已安装，可直接打开。");
            AppUpdate.Installed installed = PhoneInstall.installedVersion(activity);
            String installedVer = installed == null ? "" : installed.version();
            QuarkSoftPrompt.Trigger trigger = QuarkSoftPrompt.recordAndEvaluatePhoneInstall(
                    host.deviceSettings(), installedVer, System.currentTimeMillis());
            if (trigger != null) {
                host.onQuarkSoftPrompt(trigger);
            }
        } else if (state == PackageInstaller.STATUS_FAILURE_ABORTED) {
            host.setStatus("已取消口袋车控安装。");
        } else if (state == PackageInstaller.STATUS_FAILURE_CONFLICT) {
            host.setStatus("安卓系统报告应用冲突，请核对已装口袋车控的安装来源。");
        } else {
            host.setStatus("安卓系统未完成安装。请核对安装权限和系统提示后重试。");
        }
    }

    void checkForUpdates() {
        long now = SystemClock.elapsedRealtime();
        long interval = updates.isEmpty() ? 30_000 : UPDATE_INTERVAL_MS;
        if (host.packages() == null || checkingRelease || now - lastReleaseCheck < interval) return;
        checkingRelease = true;
        lastReleaseCheck = now;
        refreshUpdates();
        runner.versionWorker().execute(() -> {
            GitHubRelease.Updates result = GitHubRelease.latestUpdates();
            main.post(() -> {
                if (activity.isDestroyed()) return;
                updates = result;
                checkingRelease = false;
                refreshUpdates();
            });
            GitHubRelease.Asset installer = GitHubRelease.latestInstaller(result.companion());
            main.post(() -> {
                if (activity.isDestroyed() || lastReleaseCheck != now) return;
                latestInstaller = installer;
                refreshSelfUpdate();
            });
        });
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

        GitHubRelease.Release phoneOnlineRelease = updates.forTarget(InstallTarget.PHONE);
        GitHubRelease.Release wearOnlineRelease = updates.forTarget(activeWearableTarget());
        String summaryTag = formatOnlineReleaseSummaryTag(
                phoneOnlineRelease == null ? "" : phoneOnlineRelease.tag(),
                wearOnlineRelease == null ? "" : wearOnlineRelease.tag());
        boolean hasAnyNotes = (phoneOnlineRelease != null && !phoneOnlineRelease.body().isEmpty())
                || (wearOnlineRelease != null && !wearOnlineRelease.body().isEmpty());
        if (checkingRelease) {
            updateSourceView.setText(R.string.update_checking);
            updateSourceView.setTextColor(host.secondaryColor());
        } else if (!summaryTag.isEmpty()) {
            updateSourceView.setText(activity.getString(
                    hasAnyNotes ? R.string.update_checked_notes : R.string.update_checked,
                    summaryTag));
            updateSourceView.setTextColor(hasAnyNotes ? host.accentColor() : host.secondaryColor());
        } else if (lastReleaseCheck >= 0) {
            updateSourceView.setText(R.string.update_unavailable);
            updateSourceView.setTextColor(host.secondaryColor());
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

        applySectionBadge(phoneSectionBadge, R.string.target_phone, phoneHasUpdate);
        boolean wearHasUpdate = selectedWearable == null
                ? (bandHasUpdate || watchHasUpdate)
                : (selectedWearable.isAndroidWatchApk() ? watchHasUpdate : bandHasUpdate);
        for (TextView wearBadge : wearSectionBadges) {
            applySectionBadge(wearBadge, R.string.target_wearable, wearHasUpdate);
        }
        host.onTabUpdateBadgesChanged(phoneHasUpdate, wearHasUpdate);
        refreshSelfUpdate();
        refreshReleaseNotes(phoneResult, bandResult, watchResult);
    }

    private void applySectionBadge(TextView badge, int titleRes, boolean hasUpdate) {
        if (badge == null) return;
        String base = activity.getString(titleRes);
        badge.setText(hasUpdate ? activity.getString(R.string.update_tab, base) : base);
        badge.setTextColor(hasUpdate ? host.accentColor() : host.secondaryColor());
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
        String next = AppUpdate.availableInstallerVersion(latestInstaller, self == null ? "" : self.version());
        if (next == null || self == null) {
            selfUpdatePanel.setVisibility(View.GONE);
            return;
        }
        selfUpdateText.setText("发现安装助手新版 v" + next + "（当前 " + self.label() + "）· 点此更新");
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
        if (inlineNotes == null || inlineNotes.body().isEmpty()) {
            releaseNotesPanel.setVisibility(View.GONE);
            return;
        }
        releaseNotesTitle.setText(releaseNotesHeading(inlineNotes));
        releaseNotesBody.setText(inlineNotes.body());
        releaseNotesPanel.setVisibility(View.VISIBLE);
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
        return update != null && update.online() && update.comparison() != AppUpdate.Comparison.CURRENT;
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

    private void showReleaseNotesDialog(boolean includeAllChannels) {
        GitHubRelease.Release phoneRel = updates.forTarget(InstallTarget.PHONE);
        GitHubRelease.Release wearRel = updates.forTarget(activeWearableTarget());
        String dialogTitle;
        String dialogBody;
        if (!includeAllChannels && inlineNotes != null && !inlineNotes.body().isEmpty()) {
            dialogTitle = releaseNotesHeading(inlineNotes);
            dialogBody = inlineNotes.body();
        } else if (phoneRel != null && !phoneRel.body().isEmpty()
                && wearRel != null && !wearRel.body().isEmpty()
                && !phoneRel.tag().equalsIgnoreCase(wearRel.tag())) {
            dialogTitle = activity.getString(R.string.release_notes_title,
                    formatOnlineReleaseSummaryTag(phoneRel.tag(), wearRel.tag()));
            dialogBody = "【" + releaseNotesHeading(phoneRel) + "】\n" + phoneRel.body()
                    + "\n\n【" + releaseNotesHeading(wearRel) + "】\n" + wearRel.body();
        } else {
            GitHubRelease.Release single = (inlineNotes != null && !inlineNotes.body().isEmpty())
                    ? inlineNotes
                    : (phoneRel != null && !phoneRel.body().isEmpty() ? phoneRel : wearRel);
            if (single == null || single.body().isEmpty()) return;
            dialogTitle = releaseNotesHeading(single);
            dialogBody = single.body();
        }
        InstallerBottomSheet.create(activity, host.palette())
                .title(dialogTitle)
                .message(dialogBody)
                .selectableMessage(true)
                .primaryAction(android.R.string.ok, null)
                .show();
    }

    private AppUpdate showUpdate(BundledPackages packages, InstallTarget target, AppUpdate.Installed installed,
                                 TextView label, String installedLabel, InstallPackages.LocalPackage local) {
        BundledPackages.Package bundled = target.bundled(packages);
        AppUpdate update = AppUpdate.compare(bundled, updates.forTarget(target), target, installed);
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
        String available = activity.getString(update.online() ? R.string.update_online_version : R.string.update_local_version,
                update.available());
        boolean newer = update.comparison() == AppUpdate.Comparison.UPDATE;
        String detail = switch (update.comparison()) {
            case UPDATE -> activity.getString(R.string.update_available, available);
            case CURRENT -> activity.getString(R.string.update_current, available);
            case UNKNOWN -> activity.getString(R.string.update_package, available);
            case CODE_CONFLICT -> activity.getString(R.string.update_code_conflict, available,
                    installed.code(), bundled == null ? 0 : bundled.versionCode());
        };
        label.setTextColor(newer ? host.accentColor() : host.secondaryColor());
        label.setText(installedLabel.isEmpty() ? detail : installedLabel + "\n" + detail);
        return update;
    }
}
