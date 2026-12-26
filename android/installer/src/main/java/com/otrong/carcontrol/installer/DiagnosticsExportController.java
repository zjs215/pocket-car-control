package com.otrong.carcontrol.installer;

import android.annotation.TargetApi;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import java.io.InputStream;
import java.io.OutputStream;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Handles Mi Fitness log folder/ZIP key extraction, automatic device model & MAC claiming,
 * cross-app resume folder re-scanning, one-tap Download/腕上车控 RPK export, and Vela diagnostics saving/sharing.
 */
final class DiagnosticsExportController {
    private static final String LOG_SETTINGS = "mi-fitness-log";
    private static final String LOG_FOLDER_URI = "folder";
    static final String RPK_DOWNLOAD_SUBDIR = "腕上车控";

    enum ClaimAction {
        NONE,
        KEEP_CURRENT,
        UPGRADE_PROFILE,
        AUTO_CLAIM,
        PROMPT_PICKER
    }

    record ClaimDecision(ClaimAction action, WearableLog.DeviceRecord primary,
                         List<WearableLog.DeviceRecord> candidates) {}

    private record LoadedLog(WearableLog.Keys keys, String folderSignature) implements AutoCloseable {
        @Override
        public void close() {
            if (keys != null) keys.close();
        }
    }

    interface Host {
        boolean isVisible();
        boolean hasActiveBandSession();
        BundledPackages packages();
        InstallPackages installPackages();
        GitHubRelease.Updates updates();
        WearableProfile selectedWearable();
        InstallTarget effectiveTarget(WearableProfile profile);
        InstallPackages.LocalPackage bandLocalPackage();
        String currentBandAddressText();
        void clearManualAuthKeyInput();
        void claimDeviceFromLog(WearableLog.DeviceRecord record, boolean updateAddress, boolean installAfter);
        void openMiFitness();
        void setStatus(String message);
        void showShareDiagnosticsAction(Runnable shareAction);
        void resumeBandInstallAfterLogImported();
        void onLogStateUpdated();
        int packageLabelRes(InstallTarget target);
        default boolean isWearableTabActive() { return true; }
        default InstallerMiuixPrimitives.Palette palette() { return InstallerMiuixPrimitives.paletteFor(false, true); }
    }

    private record SavedDiagnostics(Uri file, int status) {}

    private final Activity activity;
    private final Handler main;
    private final BandDiagnostics bandDiagnostics;
    private final InstallerOperationRunner runner;
    private final Host host;

    private Button folderButton;
    private TextView logStatusView;
    private Uri logFolder;
    private WearableLog.Keys importedKeys;
    private String lastAutoImportedSignature;
    private boolean checkingFolderOnResume;
    private boolean backgroundInitialScanInFlight;
    private boolean wentToExportLog;
    private boolean usingPickedZip;
    private boolean resumeBandInstallAfterLog;
    private InstallTarget pendingExport;
    private boolean pendingLocalExport;

    DiagnosticsExportController(Activity activity, Handler main, BandDiagnostics bandDiagnostics,
                                InstallerOperationRunner runner, Bundle savedState, Host host) {
        this.activity = activity;
        this.main = main;
        this.bandDiagnostics = bandDiagnostics;
        this.runner = runner;
        this.host = host;
        String savedFolder = activity.getSharedPreferences(LOG_SETTINGS, Context.MODE_PRIVATE)
                .getString(LOG_FOLDER_URI, "");
        if (!savedFolder.isEmpty()) logFolder = Uri.parse(savedFolder);
        if (savedState != null) {
            String export = savedState.getString("rpkExport");
            if (InstallTarget.BAND.name().equals(export)) pendingExport = InstallTarget.BAND;
            else if (InstallTarget.BAND_LITE.name().equals(export)) pendingExport = InstallTarget.BAND_LITE;
            pendingLocalExport = savedState.getBoolean("rpkExportLocal");
        }
    }

    static String formatDiagnosticsFilename(Instant instant, ZoneId zone) {
        String stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
                .withZone(zone).format(instant);
        return "vela-diagnostics-" + stamp + ".txt";
    }

    static String formatExportedRpkFilename(InstallTarget target, String version, String localName) {
        if (localName != null && !localName.trim().isEmpty()) {
            String cleaned = localName.trim().replaceAll("[\\\\/:*?\"<>|\\u0000-\\u001f]+", "_");
            return cleaned.toLowerCase(Locale.ROOT).endsWith(".rpk") ? cleaned : cleaned + ".rpk";
        }
        String asset = target != null && target.isRpk() ? target.asset : InstallTarget.BAND.asset;
        if (version == null || version.trim().isEmpty()) return asset;
        String cleanVer = version.trim().replaceAll("^[vV]", "")
                .replaceAll("[^0-9A-Za-z._-]+", "");
        if (cleanVer.isEmpty()) return asset;
        int dot = asset.lastIndexOf(".rpk");
        String stem = dot > 0 ? asset.substring(0, dot) : asset;
        return stem + "-v" + cleanVer + ".rpk";
    }

    static ClaimDecision decideLogClaim(WearableLog.Keys keys, String currentAddress,
                                        WearableProfile currentProfile, boolean autoRescan) {
        if (keys == null) return new ClaimDecision(ClaimAction.NONE, null, List.of());
        List<WearableLog.DeviceRecord> records = keys.devices();
        if (autoRescan && currentProfile != null && currentProfile.isAndroidWatchApk()) {
            return new ClaimDecision(ClaimAction.KEEP_CURRENT, null, records);
        }
        String selected = WearableLog.address(currentAddress == null ? "" : currentAddress);
        if (!selected.isEmpty()) {
            if (keys.hasAddress(selected)) {
                WearableLog.DeviceRecord matched = keys.device(selected);
                if (matched != null && matched.profile() != null && matched.profile() != currentProfile) {
                    return new ClaimDecision(ClaimAction.UPGRADE_PROFILE, matched, records);
                }
                return new ClaimDecision(ClaimAction.KEEP_CURRENT, matched, records);
            }
            if (keys.matches(selected)) {
                return new ClaimDecision(ClaimAction.KEEP_CURRENT, null, records);
            }
            if (!records.isEmpty()) {
                return new ClaimDecision(ClaimAction.PROMPT_PICKER,
                        records.size() == 1 ? records.get(0) : null, records);
            }
            return new ClaimDecision(ClaimAction.NONE, null, records);
        }
        if (records.size() == 1) {
            return new ClaimDecision(ClaimAction.AUTO_CLAIM, records.get(0), records);
        }
        if (records.size() > 1) {
            return new ClaimDecision(ClaimAction.PROMPT_PICKER, null, records);
        }
        return new ClaimDecision(ClaimAction.NONE, null, records);
    }

    static String formatLogDeviceOption(WearableLog.DeviceRecord record, String unnamedFallback,
                                        String profileLabel, String packageBadge) {
        String title = record.titleOrFallback(unnamedFallback);
        StringBuilder detail = new StringBuilder(record.address());
        if (profileLabel != null && !profileLabel.isEmpty()
                && !title.equalsIgnoreCase(profileLabel)
                && WearableProfile.fromBluetoothName(title) == null) {
            detail.append("  ·  ").append(profileLabel);
        }
        if (packageBadge != null && !packageBadge.isEmpty()) {
            detail.append("  ·  ").append(packageBadge);
        }
        return title + "\n" + detail;
    }

    void bindViews(Button folderButton, TextView logStatusView) {
        this.folderButton = folderButton;
        this.logStatusView = logStatusView;
    }

    boolean hasLogFolder() {
        return logFolder != null;
    }

    boolean canAutoReadLatestLogFolder() {
        return logFolder != null && !usingPickedZip;
    }

    void readLatestLogFolder(Runnable next) {
        if (logFolder != null) readLog(logFolder, true, false, false, next, null);
    }

    void promptOrReadLogForClaim(boolean installAfter, int folderRequestCode, int zipRequestCode) {
        if (runner.isBusy()) return;
        if (canAutoReadLatestLogFolder()) {
            Runnable next = installAfter ? host::resumeBandInstallAfterLogImported : null;
            readLog(logFolder, true, false, false, next, failure -> {
                if (failure instanceof InstallFailure && failure.getMessage() != null
                        && failure.getMessage().contains("没有 ZIP")) {
                    lastAutoImportedSignature = "";
                }
                showLogImportDialog(installAfter, folderRequestCode, zipRequestCode);
            });
            return;
        }
        showLogImportDialog(installAfter, folderRequestCode, zipRequestCode);
    }

    void showLogImportDialog(boolean installAfter, int folderRequestCode, int zipRequestCode) {
        if (activity.isFinishing()) return;
        InstallerBottomSheet.create(activity, host.palette())
                .title(R.string.band_log_title)
                .message(R.string.band_log_guide)
                .primaryAction(R.string.band_select_log_folder,
                        () -> requestLogPicker(true, installAfter, folderRequestCode))
                .tonalAction(R.string.band_import_zip,
                        () -> requestLogPicker(false, installAfter, zipRequestCode))
                .secondaryAction(R.string.band_go_export, () -> {
                    wentToExportLog = true;
                    host.openMiFitness();
                })
                .show();
    }

    static String resolvePostImportDockStatus(boolean initialSessionScan, CharSequence logSummary) {
        if (initialSessionScan || logSummary == null) {
            return "";
        }
        return logSummary.toString().trim();
    }

    void markWentToExportLog() {
        this.wentToExportLog = true;
    }

    boolean isReturningFromLogExport() {
        return wentToExportLog;
    }

    void checkLatestLogFolderOnResume() {
        boolean returnedFromExport = wentToExportLog;
        wentToExportLog = false;
        if (returnedFromExport && !canAutoReadLatestLogFolder() && !hasImportedKeys()) {
            host.setStatus(activity.getString(R.string.band_log_returned_hint));
            return;
        }
        if (!canAutoReadLatestLogFolder() || checkingFolderOnResume || backgroundInitialScanInFlight
                || runner.isBusy() || host.hasActiveBandSession()) {
            return;
        }
        checkingFolderOnResume = true;
        Uri folder = logFolder;
        runner.versionWorker().execute(() -> {
            LogDocuments.ZipDocument latest = null;
            Exception probeError = null;
            try {
                latest = LogDocuments.latestZipDocument(activity.getContentResolver(), folder);
            } catch (Exception unavailable) {
                probeError = unavailable;
            }
            LogDocuments.ZipDocument found = latest;
            Exception failed = probeError;
            main.post(() -> {
                checkingFolderOnResume = false;
                if (activity.isDestroyed() || !host.isVisible() || !folder.equals(logFolder) || usingPickedZip) {
                    return;
                }
                if (failed != null) {
                    if (lastAutoImportedSignature == null && failed.getMessage() != null
                            && failed.getMessage().contains("没有 ZIP")) {
                        lastAutoImportedSignature = "";
                    }
                    return;
                }
                if (found == null || found.signature().equals(lastAutoImportedSignature)) return;
                if (runner.isBusy() || host.hasActiveBandSession()) return;
                boolean initialSessionScan = lastAutoImportedSignature == null && !returnedFromExport;
                readResolvedFolderZip(found, initialSessionScan);
            });
        });
    }

    boolean hasMatchingLogAddress(String mac) {
        return importedKeys != null && importedKeys.hasAddress(mac);
    }

    boolean hasUsableKeyFor(String mac) {
        return importedKeys != null && importedKeys.matches(mac);
    }

    boolean hasImportedKeys() {
        return importedKeys != null;
    }

    byte[] copyImportedKey(String mac) {
        return importedKeys == null ? null : importedKeys.copyFor(mac);
    }

    List<byte[]> copyImportedKeys(String mac) {
        return importedKeys == null ? List.of() : importedKeys.copyCandidatesFor(mac);
    }

    void saveInstanceState(Bundle state) {
        if (pendingExport != null) state.putString("rpkExport", pendingExport.name());
        if (pendingLocalExport) state.putBoolean("rpkExportLocal", true);
    }

    void close() {
        if (importedKeys != null) importedKeys.close();
    }

    void requestLogPicker(boolean chooseFolder, boolean resumeInstallAfter, int requestCode) {
        this.resumeBandInstallAfterLog = resumeInstallAfter;
        chooseLog(chooseFolder, requestCode);
    }

    @SuppressWarnings("deprecation")
    void chooseLog(boolean chooseFolder, int requestCode) {
        Intent picker = new Intent(chooseFolder ? Intent.ACTION_OPEN_DOCUMENT_TREE : Intent.ACTION_OPEN_DOCUMENT);
        picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        picker.putExtra(DocumentsContract.EXTRA_INITIAL_URI, LogDocuments.INITIAL_FOLDER);
        if (chooseFolder) {
            picker.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        } else {
            picker.addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            picker.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                    "application/zip", "application/x-zip-compressed", "application/octet-stream"});
        }
        try {
            activity.startActivityForResult(picker, requestCode);
        } catch (ActivityNotFoundException unavailable) {
            resumeBandInstallAfterLog = false;
            host.setStatus("手机上没有可用的系统文件选择器。");
        }
    }

    void onLogPickerResult(boolean folder, int resultCode, Intent data) {
        boolean continueInstall = resumeBandInstallAfterLog;
        resumeBandInstallAfterLog = false;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (folder) {
            try {
                activity.getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException | IllegalArgumentException denied) {
                host.setStatus("系统未授予持续访问权限。可以直接选择日志 ZIP 导入。");
                return;
            }
            Uri previous = logFolder;
            logFolder = uri;
            lastAutoImportedSignature = null;
            activity.getSharedPreferences(LOG_SETTINGS, Context.MODE_PRIVATE)
                    .edit().putString(LOG_FOLDER_URI, uri.toString()).apply();
            if (folderButton != null) folderButton.setText(R.string.band_change_log_folder);
            if (previous != null && !previous.equals(uri)) {
                try {
                    activity.getContentResolver().releasePersistableUriPermission(previous, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (SecurityException ignored) {
                }
            }
            usingPickedZip = false;
            host.onLogStateUpdated();
        }
        readLog(uri, folder, false, false, continueInstall ? host::resumeBandInstallAfterLogImported : null, failure -> {
            if (folder && failure instanceof InstallFailure && failure.getMessage() != null
                    && failure.getMessage().contains("没有 ZIP")) {
                lastAutoImportedSignature = "";
            }
            host.setStatus(InstallerOperationRunner.failureMessage(failure,
                    "无法读取日志，请重新选择运动健康导出的 ZIP。"));
        });
    }

    private void readResolvedFolderZip(LogDocuments.ZipDocument zipDocument, boolean initialSessionScan) {
        if (initialSessionScan) {
            // Passive startup/tab pre-warm: parse quietly in background without locking UI or popping bottom dock.
            if (backgroundInitialScanInFlight) return;
            backgroundInitialScanInFlight = true;
            Uri targetFolder = logFolder;
            runner.versionWorker().execute(() -> {
                LoadedLog parsed = null;
                try (InputStream stream = activity.getContentResolver().openInputStream(zipDocument.uri())) {
                    if (stream != null) {
                        parsed = new LoadedLog(WearableLog.read(stream), zipDocument.signature());
                    }
                } catch (Exception ignored) {
                }
                LoadedLog loaded = parsed;
                main.post(() -> {
                    backgroundInitialScanInFlight = false;
                    if (loaded == null) return;
                    if (activity.isDestroyed() || !host.isVisible() || usingPickedZip
                            || (targetFolder != null && !targetFolder.equals(logFolder))
                            || runner.isBusy() || host.hasActiveBandSession()) {
                        loaded.close();
                        return;
                    }
                    applyImportedLog(loaded, true, true, true, null);
                });
            });
            return;
        }
        runner.runOperation("正在读取最新运动健康日志", 60, true,
                operation -> {
                    try (InputStream stream = activity.getContentResolver().openInputStream(zipDocument.uri())) {
                        if (stream == null) throw new InstallFailure("无法打开日志 ZIP，请重新选择文件。");
                        operation.attach(stream);
                        return new LoadedLog(WearableLog.read(stream), zipDocument.signature());
                    }
                },
                loaded -> applyImportedLog(loaded, true, true, false, null),
                LoadedLog::close,
                failure -> host.setStatus(InstallerOperationRunner.failureMessage(failure,
                        "无法读取最新日志 ZIP，请在助手里重新选择。")));
    }

    private void readLog(Uri source, boolean folder, boolean autoRescan, boolean initialSessionScan,
                         Runnable next, java.util.function.Consumer<Exception> customFailure) {
        runner.runOperation("正在读取小米运动健康日志", 60, true,
                operation -> {
                    LogDocuments.ZipDocument doc = folder
                            ? LogDocuments.latestZipDocument(activity.getContentResolver(), source)
                            : null;
                    Uri file = doc != null ? doc.uri() : source;
                    try (InputStream stream = activity.getContentResolver().openInputStream(file)) {
                        if (stream == null) throw new InstallFailure("无法打开日志 ZIP，请重新选择文件。");
                        operation.attach(stream);
                        return new LoadedLog(WearableLog.read(stream), doc != null ? doc.signature() : null);
                    }
                },
                loaded -> applyImportedLog(loaded, folder, autoRescan, initialSessionScan, next),
                LoadedLog::close,
                failure -> {
                    if (customFailure != null) {
                        customFailure.accept(failure);
                    } else {
                        host.setStatus(InstallerOperationRunner.failureMessage(failure,
                                "无法读取日志，请重新选择运动健康导出的 ZIP。"));
                    }
                });
    }

    private void applyImportedLog(LoadedLog loaded, boolean folder, boolean autoRescan,
                                  boolean initialSessionScan, Runnable next) {
        if (importedKeys != null) importedKeys.close();
        importedKeys = loaded.keys();
        usingPickedZip = !folder;
        if (loaded.folderSignature() != null) {
            lastAutoImportedSignature = loaded.folderSignature();
        }
        host.clearManualAuthKeyInput();
        host.onLogStateUpdated();
        ClaimDecision decision = decideLogClaim(importedKeys, host.currentBandAddressText(),
                host.selectedWearable(), autoRescan);
        boolean installAfter = next != null;

        if (initialSessionScan && !host.isWearableTabActive()) {
            refreshLogStatus();
            return;
        }

        switch (decision.action()) {
            case UPGRADE_PROFILE -> {
                host.claimDeviceFromLog(decision.primary(), false, false);
                refreshLogStatus();
                if (next != null) {
                    next.run();
                } else {
                    host.setStatus(resolvePostImportDockStatus(
                            initialSessionScan, logStatusView == null ? null : logStatusView.getText()));
                }
            }
            case AUTO_CLAIM -> {
                host.claimDeviceFromLog(decision.primary(), true, installAfter);
                refreshLogStatus();
                if (!installAfter) {
                    host.setStatus(resolvePostImportDockStatus(
                            initialSessionScan, logStatusView == null ? null : logStatusView.getText()));
                }
            }
            case PROMPT_PICKER -> {
                refreshLogStatus();
                boolean hasSelectedMac = !WearableLog.address(host.currentBandAddressText()).isEmpty();
                if (initialSessionScan && hasSelectedMac) {
                    if (!runner.isBusy()) host.setStatus("");
                    return;
                }
                if (host.isVisible() && !activity.isFinishing()) {
                    host.setStatus("");
                    showLogDevicePicker(decision.candidates(), hasSelectedMac, installAfter);
                } else {
                    host.setStatus(resolvePostImportDockStatus(
                            initialSessionScan, logStatusView == null ? null : logStatusView.getText()));
                }
            }
            case KEEP_CURRENT, NONE -> {
                refreshLogStatus();
                if (next != null) {
                    next.run();
                } else {
                    host.setStatus(resolvePostImportDockStatus(
                            initialSessionScan, logStatusView == null ? null : logStatusView.getText()));
                }
            }
        }
    }

    private void showLogDevicePicker(List<WearableLog.DeviceRecord> candidates,
                                     boolean switchingFromCurrent, boolean installAfter) {
        String unnamed = activity.getString(R.string.band_log_unnamed_device);
        String[] labels = new String[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            WearableLog.DeviceRecord item = candidates.get(i);
            WearableProfile profile = item.profile();
            String profileLabel = profile == null ? "" : activity.getString(profile.label);
            String packageBadge = profile == null ? "" : activity.getString(host.packageLabelRes(profile.target));
            labels[i] = formatLogDeviceOption(item, unnamed, profileLabel, packageBadge);
        }
        InstallerBottomSheet.create(activity, host.palette())
                .title(switchingFromCurrent ? R.string.band_log_switch_title : R.string.band_log_picker_title)
                .stringChoices(labels, index -> {
                    host.claimDeviceFromLog(candidates.get(index), true, installAfter);
                    refreshLogStatus();
                })
                .secondaryAction(android.R.string.cancel, () -> {
                    if (logStatusView != null) host.setStatus(logStatusView.getText().toString());
                })
                .show();
    }

    void refreshLogStatus() {
        if (logStatusView == null) return;
        if (importedKeys == null) {
            logStatusView.setVisibility(View.GONE);
            return;
        }
        String selected = WearableLog.address(host.currentBandAddressText());
        if (selected.isEmpty() && importedKeys.deviceCount() > 1) {
            logStatusView.setText(activity.getString(R.string.band_log_select_multiple, importedKeys.deviceCount()));
        } else if (selected.isEmpty() && importedKeys.hasMultipleUnboundKeys()) {
            logStatusView.setText(activity.getString(
                    R.string.band_log_select_device_multi_unbound, importedKeys.unboundCount()));
        } else if (!selected.isEmpty() && !importedKeys.hasAddress(selected) && importedKeys.hasMultipleUnboundKeys()) {
            logStatusView.setText(activity.getString(
                    R.string.band_log_multi_unbound, importedKeys.unboundCount()));
        } else {
            logStatusView.setText(selected.isEmpty() ? R.string.band_log_select_device
                    : importedKeys.hasAddress(selected) ? R.string.band_match_log
                    : importedKeys.matches(selected) ? R.string.band_log_unbound : R.string.band_log_no_match);
        }
        logStatusView.setVisibility(View.VISIBLE);
    }

    void exportRpkToDownloadsOrChoose(int requestCode) {
        WearableProfile selected = host.selectedWearable();
        if (host.packages() == null || runner.isBusy() || selected == null || !selected.target.isRpk()) return;
        if (Build.VERSION.SDK_INT >= 29) {
            saveRpkDirectToDownloads(host.effectiveTarget(selected), host.bandLocalPackage());
            return;
        }
        chooseRpkDestination(requestCode);
    }

    @TargetApi(29)
    private void saveRpkDirectToDownloads(InstallTarget target, InstallPackages.LocalPackage local) {
        if (host.packages() == null) return;
        GitHubRelease.Release release = host.updates().forTarget(target);
        runner.start("正在保存 RPK 到下载目录", "保存失败，请检查手机存储空间后重试。", 75, operation -> {
            InstallPackages.Selected selected = host.installPackages().resolve(target, release, local, operation::report);
            String filename = formatExportedRpkFilename(
                    target,
                    selected.isLocal() ? "" : selected.version(),
                    selected.isLocal() ? selected.label() : null);
            String relativeDir = Environment.DIRECTORY_DOWNLOADS + "/" + RPK_DOWNLOAD_SUBDIR;
            ContentValues metadata = new ContentValues();
            metadata.put(MediaStore.MediaColumns.DISPLAY_NAME, filename);
            metadata.put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream");
            metadata.put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir);
            metadata.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri downloads = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            Uri file = activity.getContentResolver().insert(downloads, metadata);
            if (file == null) throw new InstallFailure("无法在下载目录创建 RPK 文件。");
            boolean saved = false;
            try {
                try (OutputStream output = activity.getContentResolver().openOutputStream(file, "wt")) {
                    if (output == null) throw new InstallFailure("无法写入 RPK 文件。");
                    operation.attach(output);
                    output.write(selected.bytes());
                }
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                ContentValues finished = new ContentValues();
                finished.put(MediaStore.MediaColumns.IS_PENDING, 0);
                saved = activity.getContentResolver().update(file, finished, null, null) == 1;
                if (!saved) throw new InstallFailure("RPK 写入后无法发布到下载目录。");
                return activity.getString(R.string.reject_saved_downloads,
                        "Download/" + RPK_DOWNLOAD_SUBDIR + "/" + filename);
            } finally {
                if (!saved) {
                    try {
                        activity.getContentResolver().delete(file, null, null);
                    } catch (RuntimeException ignored) {
                    }
                }
            }
        });
    }

    @SuppressWarnings("deprecation")
    void chooseRpkDestination(int requestCode) {
        WearableProfile selected = host.selectedWearable();
        if (host.packages() == null || runner.isBusy() || selected == null || !selected.target.isRpk()) return;
        pendingExport = host.effectiveTarget(selected);
        pendingLocalExport = host.bandLocalPackage() != null;
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, pendingExport.asset);
        try {
            activity.startActivityForResult(create, requestCode);
        } catch (ActivityNotFoundException unavailable) {
            pendingExport = null;
            pendingLocalExport = false;
            host.setStatus("手机上没有可用的系统文件选择器。");
        }
    }

    void onExportRpkResult(int resultCode, Intent data) {
        InstallTarget target = pendingExport;
        boolean local = pendingLocalExport;
        pendingExport = null;
        pendingLocalExport = false;
        if (target != null && resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
            InstallPackages.LocalPackage bandPkg = host.bandLocalPackage();
            if (local && bandPkg == null) {
                host.setStatus("本地 RPK 选择已失效，请重新选择文件再保存。");
            } else {
                saveRpk(target, data.getData(), local ? bandPkg : null);
            }
        }
    }

    private void saveRpk(InstallTarget target, Uri destination, InstallPackages.LocalPackage local) {
        if (host.packages() == null) return;
        GitHubRelease.Release release = host.updates().forTarget(target);
        runner.start("正在准备 RPK", "保存失败，请检查所选目录后重试。", 75, operation -> {
            InstallPackages.Selected selected = host.installPackages().resolve(target, release, local, operation::report);
            try (OutputStream output = activity.getContentResolver().openOutputStream(destination, "wt")) {
                if (output == null) throw new InstallFailure("无法写入所选文件。");
                operation.attach(output);
                output.write(selected.bytes());
            }
            return "已保存 " + activity.getString(host.packageLabelRes(target)) + " · " + selected.label()
                    + "\n可在 AstroBox 中选择这个文件安装。";
        });
    }

    @SuppressWarnings("deprecation")
    void chooseDiagnosticsDestination(int requestCode) {
        if (runner.isBusy()) return;
        if (!bandDiagnostics.hasEvents()) {
            host.setStatus(activity.getString(R.string.band_diagnostics_empty));
            return;
        }
        if (Build.VERSION.SDK_INT >= 29) {
            saveBandDiagnostics(null);
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain").putExtra(Intent.EXTRA_TITLE, diagnosticsFilename());
        try {
            activity.startActivityForResult(intent, requestCode);
        } catch (ActivityNotFoundException unavailable) {
            host.setStatus("手机上没有可用的系统文件选择器。");
        }
    }

    void onExportDiagnosticsResult(int resultCode, Intent data) {
        if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
            saveBandDiagnostics(data.getData());
        }
    }

    private static String diagnosticsFilename() {
        return formatDiagnosticsFilename(Instant.now(), ZoneId.systemDefault());
    }

    private void saveBandDiagnostics(Uri destination) {
        runner.runOperation("正在保存诊断日志", "诊断日志保存失败，请检查手机存储空间后重试。", 30, false, operation -> {
            byte[] log = bandDiagnostics.snapshot();
            if (destination == null && Build.VERSION.SDK_INT >= 29) {
                return new SavedDiagnostics(saveDiagnosticsToDownloads(log, operation), R.string.band_diagnostics_downloaded);
            }
            writeDiagnostics(destination, log, operation);
            return new SavedDiagnostics(destination, R.string.band_diagnostics_saved);
        }, this::showSavedDiagnostics, ignored -> {});
    }

    private void showSavedDiagnostics(SavedDiagnostics result) {
        host.setStatus(activity.getString(result.status()));
        host.showShareDiagnosticsAction(() -> shareDiagnostics(result.file()));
    }

    private void shareDiagnostics(Uri file) {
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_STREAM, file)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        share.setClipData(ClipData.newRawUri("Vela diagnostics", file));
        try {
            activity.startActivity(Intent.createChooser(share, activity.getString(R.string.band_share_diagnostics)));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            host.setStatus(activity.getString(R.string.band_share_unavailable));
            host.showShareDiagnosticsAction(() -> shareDiagnostics(file));
        }
    }

    @TargetApi(29)
    private Uri saveDiagnosticsToDownloads(byte[] log, InstallerOperationRunner.Operation operation) throws Exception {
        ContentValues metadata = new ContentValues();
        metadata.put(MediaStore.MediaColumns.DISPLAY_NAME, diagnosticsFilename());
        metadata.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
        metadata.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
        metadata.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri downloads = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        Uri file = activity.getContentResolver().insert(downloads, metadata);
        if (file == null) throw new InstallFailure("无法在下载目录创建诊断文件。");
        boolean saved = false;
        try {
            writeDiagnostics(file, log, operation);
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            ContentValues finished = new ContentValues();
            finished.put(MediaStore.MediaColumns.IS_PENDING, 0);
            saved = activity.getContentResolver().update(file, finished, null, null) == 1;
            if (!saved) throw new InstallFailure("诊断文件写入后无法发布到下载目录。");
            return file;
        } finally {
            if (!saved) {
                try {
                    activity.getContentResolver().delete(file, null, null);
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private void writeDiagnostics(Uri destination, byte[] log, InstallerOperationRunner.Operation operation) throws Exception {
        try (OutputStream output = activity.getContentResolver().openOutputStream(destination, "wt")) {
            if (output == null) throw new InstallFailure("无法写入诊断文件。");
            operation.attach(output);
            output.write(log);
        }
    }
}
