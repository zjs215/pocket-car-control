package com.otrong.carcontrol.installer;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class InstallerActivity extends Activity {
    private static final int REQUEST_BLUETOOTH = 1;
    private static final int REQUEST_LOG_ZIP = 2;
    private static final int REQUEST_LOG_FOLDER = 3;
    private static final int REQUEST_INSTALL_PERMISSION = 4;
    private static final int REQUEST_EXPORT_RPK = 5;
    private static final int REQUEST_EXPORT_DIAGNOSTICS = 6;
    private static final int REQUEST_SELF_INSTALL_PERMISSION = 7;
    private static final int REQUEST_LOCAL_PACKAGE = 8;
    private static final String DEVICE_SETTINGS = "installer-devices";
    private static final int COLOR_BACKGROUND = 0xff111817;
    private static final int COLOR_SURFACE = 0xff202b29;
    private static final int COLOR_INSET = 0xff172321;
    private static final int COLOR_BORDER = 0xff3a514b;
    private static final int COLOR_TEXT = 0xfff1faf7;
    private static final int COLOR_SECONDARY = 0xffbcceca;
    private static final int COLOR_ACCENT = 0xff75dcc2;
    private static final String[] HEALTH_PACKAGES = {"com.mi.health", "com.xiaomi.wearable"};

    private final Handler main = new Handler(Looper.getMainLooper());
    private InstallerOperationRunner runner;
    private DiagnosticsExportController diagnosticsController;
    private WatchInstallController watchController;
    private ReleaseUpdateController releaseController;
    private BandInstallController bandController;

    private String appVersion = "";
    private BundledPackages packages;
    private InstallPackages installPackages;
    private ScrollView scroll;
    private LinearLayout content;
    private RadioGroup targets;
    private RadioButton phoneTarget;
    private RadioButton wearTarget;
    private WearableProfile selectedWearable;
    private WearableProfile catalogPreviousWearable;
    private boolean showingCatalog;
    private WearableCatalog.Views catalogViews;
    private InstallTarget pendingLocalPackage;
    private InstallPackages.LocalPackage bandPackage;
    private InstallPackages.LocalPackage watchPackage;

    private Boolean companionVehicleReadyHint;
    private String companionBrandHint = "";
    private String lastInstalledWearVersion = "";
    private LinearLayout companionReadinessCard;
    private TextView companionReadinessTitle;
    private TextView companionReadinessBody;
    private Button companionReadinessInstallButton;
    private LinearLayout watchCompleteBox;

    private LinearLayout phonePanel;
    private LinearLayout wearPanel;
    private LinearLayout wearEmpty;
    private LinearLayout bandPanel;
    private LinearLayout watchPanel;
    private LinearLayout phoneFeedback;
    private LinearLayout wearFeedback;
    private LinearLayout bandFeedback;
    private LinearLayout watchFeedback;
    private LinearLayout feedback;
    private LinearLayout bandRecovery;
    private LinearLayout bandActions;
    private LinearLayout bandSettings;
    private LinearLayout watchManualSection;
    private EditText address;
    private EditText authKey;
    private EditText watchConnectPort;
    private TextView transferNodesView;
    private TextView status;
    private ProgressBar progress;
    private Button cancel;
    private Button shareDiagnosticsButton;
    private Runnable afterPermission;
    private boolean visible;

    @Override
    public void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        try {
            appVersion = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        BandDiagnostics bandDiagnostics = new BandDiagnostics(getNoBackupFilesDir(), appVersion,
                Build.VERSION.SDK_INT, Build.MANUFACTURER, Build.MODEL);
        if (savedState != null) {
            String localTarget = savedState.getString("localPackageTarget");
            if (localTarget != null) pendingLocalPackage = InstallTarget.valueOf(localTarget);
            showingCatalog = savedState.getBoolean("showingCatalog", false);
            if (savedState.containsKey("companionReadyHint")) {
                companionVehicleReadyHint = savedState.getBoolean("companionReadyHint");
            }
            companionBrandHint = savedState.getString("companionBrandHint", "");
            lastInstalledWearVersion = savedState.getString("lastInstalledWearVersion", "");
        }
        try {
            packages = new BundledPackages(getAssets());
            installPackages = new InstallPackages(getApplicationContext(), packages);
        } catch (IOException ignored) {
        }

        initControllers(bandDiagnostics, savedState);
        createScreen();
        applyCompanionLaunchIntent(getIntent(), savedState == null);
        releaseController.registerPhoneResults();
        bandController.registerLinkEvents();
    }

    private void initControllers(BandDiagnostics bandDiagnostics, Bundle savedState) {
        runner = new InstallerOperationRunner(new InstallerOperationRunner.UiHost() {
            @Override public void hideSoftKeyboard() {
                getSystemService(InputMethodManager.class).hideSoftInputFromWindow(content.getWindowToken(), 0);
            }
            @Override public void onBusyChanged(boolean busy) { setBusy(busy); }
            @Override public void onStatus(String message) { setStatus(message); }
            @Override public void onProgress(String stage, int percent) {
                setStatus(stage);
                updateTransferNodes(stage);
                progress.setIndeterminate(percent < 0);
                if (percent >= 0) progress.setProgress(percent);
            }
            @Override public void onStopping(String message) {
                cancel.setEnabled(false);
                setStatus(message);
            }
            @Override public boolean isActivityDestroyed() { return isDestroyed(); }
            @Override public void runOnUi(Runnable task) { runOnUiThread(task); }
        });

        diagnosticsController = new DiagnosticsExportController(this, main, bandDiagnostics, runner, savedState,
                new DiagnosticsExportController.Host() {
                    @Override public boolean isVisible() { return visible; }
                    @Override public boolean isWearableTabChecked() {
                        return targets != null && wearTarget != null
                                && targets.getCheckedRadioButtonId() == wearTarget.getId();
                    }
                    @Override public boolean hasActiveBandSession() {
                        return bandController != null && bandController.hasOpenSession();
                    }
                    @Override public BundledPackages packages() { return packages; }
                    @Override public InstallPackages installPackages() { return installPackages; }
                    @Override public GitHubRelease.Updates updates() { return releaseController.updates(); }
                    @Override public WearableProfile selectedWearable() { return selectedWearable; }
                    @Override public InstallPackages.LocalPackage bandLocalPackage() { return bandPackage; }
                    @Override public String currentBandAddressText() { return address == null ? "" : value(address); }
                    @Override public void clearManualAuthKeyInput() { if (authKey != null) authKey.setText(""); }
                    @Override public void claimDeviceFromLog(WearableLog.DeviceRecord record,
                                                             boolean updateAddress, boolean installAfter) {
                        bandController.claimLogDevice(record, updateAddress, installAfter);
                    }
                    @Override public void openMiFitness() {
                        launch(HEALTH_PACKAGES, getString(R.string.health_unavailable));
                    }
                    @Override public void setStatus(String message) { InstallerActivity.this.setStatus(message); }
                    @Override public void showShareDiagnosticsAction(Runnable shareAction) {
                        shareDiagnosticsButton.setOnClickListener(view -> shareAction.run());
                        shareDiagnosticsButton.setVisibility(View.VISIBLE);
                        shareDiagnosticsButton.post(() -> {
                            if (shareDiagnosticsButton.isShown()) {
                                shareDiagnosticsButton.requestRectangleOnScreen(new Rect(0, 0,
                                        shareDiagnosticsButton.getWidth(), shareDiagnosticsButton.getHeight()), false);
                            }
                        });
                    }
                    @Override public void resumeBandInstallAfterLogImported() { bandController.prepareBand(false, true); }
                    @Override public void onLogStateUpdated() {
                        if (bandController != null) bandController.refreshButtons();
                    }
                    @Override public int packageLabelRes(InstallTarget target) { return packageLabel(target); }
                });

        watchController = new WatchInstallController(this, main, runner, new WatchInstallController.Host() {
            @Override public boolean isVisible() { return visible; }
            @Override public boolean isWatchSelected() {
                return !showingCatalog && selectedWearable == WearableProfile.WATCH_5;
            }
            @Override public BundledPackages packages() { return packages; }
            @Override public InstallPackages installPackages() { return installPackages; }
            @Override public GitHubRelease.Updates updates() { return releaseController.updates(); }
            @Override public InstallPackages.LocalPackage watchLocalPackage() { return watchPackage; }
            @Override public SharedPreferences deviceSettings() { return InstallerActivity.this.deviceSettings(); }
            @Override public void refreshUpdates() { releaseController.refreshUpdates(); }
            @Override public void setStatus(String message) { InstallerActivity.this.setStatus(message); }
            @Override public void showWearableInstallComplete(InstallTarget installedTarget,
                                                              String installedVersion, String message) {
                InstallerActivity.this.showWearableInstallComplete(installedTarget, installedVersion, message);
            }
            @Override public int accentColor() { return COLOR_ACCENT; }
            @Override public int secondaryColor() { return COLOR_SECONDARY; }
        });

        releaseController = new ReleaseUpdateController(this, main, runner, new ReleaseUpdateController.Host() {
            @Override public boolean isVisible() { return visible; }
            @Override public BundledPackages packages() { return packages; }
            @Override public InstallPackages installPackages() { return installPackages; }
            @Override public SharedPreferences deviceSettings() { return InstallerActivity.this.deviceSettings(); }
            @Override public WearableProfile selectedWearable() { return selectedWearable; }
            @Override public boolean isWearableTabChecked() {
                return targets != null && wearTarget != null && targets.getCheckedRadioButtonId() == wearTarget.getId();
            }
            @Override public String currentBandAddressText() { return address == null ? "" : value(address); }
            @Override public InstallPackages.LocalPackage bandLocalPackage() { return bandPackage; }
            @Override public InstallPackages.LocalPackage watchLocalPackage() { return watchPackage; }
            @Override public WatchInstallController watchController() { return watchController; }
            @Override public void setStatus(String message) { InstallerActivity.this.setStatus(message); }
            @Override public void onPhoneReadinessUpdated(AppUpdate.Installed installedPhone, AppUpdate phoneUpdate) {
                InstallerActivity.this.updateCompanionReadiness(installedPhone, phoneUpdate);
            }
            @Override public int dp(int size) { return InstallerActivity.this.dp(size); }
            @Override public int accentColor() { return COLOR_ACCENT; }
            @Override public int secondaryColor() { return COLOR_SECONDARY; }
        });

        bandController = new BandInstallController(this, main, bandDiagnostics, diagnosticsController, runner,
                new BandInstallController.Host() {
                    @Override public boolean isVisible() { return visible; }
                    @Override public String appVersion() { return appVersion; }
                    @Override public BundledPackages packages() { return packages; }
                    @Override public InstallPackages installPackages() { return installPackages; }
                    @Override public GitHubRelease.Updates updates() { return releaseController.updates(); }
                    @Override public InstallPackages.LocalPackage bandLocalPackage() { return bandPackage; }
                    @Override public SharedPreferences deviceSettings() { return InstallerActivity.this.deviceSettings(); }
                    @Override public WearableProfile selectedWearable() { return selectedWearable; }
                    @Override public String profileAddress(WearableProfile profile) {
                        return InstallerActivity.this.profileAddress(profile);
                    }
                    @Override public void changeWearable(WearableProfile profile, String mac) {
                        InstallerActivity.this.changeWearable(profile, mac);
                    }
                    @Override public void showWatchSettingsAndNotice() {
                        setStatus("识别到小米 Watch 5 / 6。按下方两步引导开启手表无线调试即可安装。");
                    }
                    @Override public void showWearableChoices(String mac, boolean installAfter) {
                        InstallerActivity.this.showWearableChoices(mac, installAfter);
                    }
                    @Override public void withBluetooth(boolean scan, Runnable action) {
                        InstallerActivity.this.withBluetooth(scan, action);
                    }
                    @Override public void requestLogClaim(boolean installAfter) {
                        diagnosticsController.promptOrReadLogForClaim(installAfter, REQUEST_LOG_FOLDER, REQUEST_LOG_ZIP);
                    }
                    @Override public void requestLogImportDialog(boolean installAfter) {
                        diagnosticsController.showLogImportDialog(installAfter, REQUEST_LOG_FOLDER, REQUEST_LOG_ZIP);
                    }
                    @Override public void exportRpkToDownloadsOrChoose() {
                        diagnosticsController.exportRpkToDownloadsOrChoose(REQUEST_EXPORT_RPK);
                    }
                    @Override public void openMiFitness() { launch(HEALTH_PACKAGES, getString(R.string.health_unavailable)); }
                    @Override public void showWearableInstallComplete(InstallTarget installedTarget,
                                                                      String installedVersion, String message) {
                        InstallerActivity.this.showWearableInstallComplete(installedTarget, installedVersion, message);
                    }
                    @Override public void onWearablePackageSent(InstallTarget installedTarget, String installedVersion) {
                        lastInstalledWearVersion = installedVersion == null ? "" : installedVersion;
                    }
                    @Override public void setStatus(String message) { InstallerActivity.this.setStatus(message); }
                    @Override public int packageLabelRes(InstallTarget target) { return packageLabel(target); }
                    @Override public int accentColor() { return COLOR_ACCENT; }
                    @Override public int secondaryColor() { return COLOR_SECONDARY; }
                });
    }

    private void createScreen() {
        scroll = new ScrollView(this);
        scroll.setBackgroundColor(COLOR_BACKGROUND);
        scroll.setFillViewport(true);
        content = column();
        content.setPadding(dp(20), dp(22), dp(20), dp(24));
        content.setFocusableInTouchMode(true);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        applyInsets();
        setContentView(scroll);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_installer);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(icon, new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout heading = column();
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(0, -2, 1);
        headingParams.setMarginStart(dp(10));
        header.addView(heading, headingParams);
        TextView title = text(getString(R.string.app_name), 25, COLOR_TEXT);
        title.setTypeface(null, Typeface.BOLD);
        add(heading, title, 0);
        TextView updateSource = text(getString(R.string.source_summary), 12, COLOR_SECONDARY);
        updateSource.setOnClickListener(view -> releaseController.showReleaseNotesDialog());
        add(heading, updateSource, 5);
        add(content, header, 0);

        LinearLayout selfUpdatePanel = inset();
        GradientDrawable selfUpdateBackground = rounded(COLOR_INSET, 14);
        selfUpdateBackground.setStroke(dp(1), COLOR_ACCENT);
        selfUpdatePanel.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2275dcc2), selfUpdateBackground, null));
        TextView selfUpdateText = text("", 14, COLOR_ACCENT);
        selfUpdateText.setTypeface(null, Typeface.BOLD);
        add(selfUpdatePanel, selfUpdateText, 0);
        selfUpdatePanel.setOnClickListener(view -> releaseController.updateInstaller(REQUEST_SELF_INSTALL_PERMISSION));
        selfUpdatePanel.setVisibility(View.GONE);
        add(content, selfUpdatePanel, 12);

        targets = new RadioGroup(this);
        targets.setOrientation(RadioGroup.HORIZONTAL);
        targets.setBackground(rounded(COLOR_SURFACE, 15));
        targets.setPadding(dp(4), dp(4), dp(4), dp(4));
        phoneTarget = radio(R.string.target_phone);
        wearTarget = radio(R.string.target_wearable);
        for (RadioButton target : new RadioButton[]{phoneTarget, wearTarget}) {
            targets.addView(target, new RadioGroup.LayoutParams(0, dp(44), 1));
        }
        add(content, targets, 20);

        LinearLayout releaseNotesPanel = inset();
        GradientDrawable notesBackground = rounded(COLOR_INSET, 14);
        notesBackground.setStroke(dp(1), COLOR_BORDER);
        releaseNotesPanel.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2275dcc2), notesBackground, null));
        TextView releaseNotesTitle = text("", 14, COLOR_ACCENT);
        releaseNotesTitle.setTypeface(null, Typeface.BOLD);
        add(releaseNotesPanel, releaseNotesTitle, 0);
        TextView releaseNotesBody = text("", 13, COLOR_SECONDARY);
        releaseNotesBody.setMaxLines(6);
        releaseNotesBody.setEllipsize(TextUtils.TruncateAt.END);
        add(releaseNotesPanel, releaseNotesBody, 4);
        TextView releaseNotesMore = text(getString(R.string.release_notes_more), 12, COLOR_ACCENT);
        add(releaseNotesPanel, releaseNotesMore, 6);
        releaseNotesPanel.setOnClickListener(view -> releaseController.showReleaseNotesDialog());
        releaseNotesPanel.setVisibility(View.GONE);
        add(content, releaseNotesPanel, 12);

        phonePanel = card();
        wearPanel = column();
        wearEmpty = card();
        bandPanel = card();
        watchPanel = card();
        add(content, phonePanel, 12);
        add(content, wearPanel, 12);
        createCompanionReadinessCard();
        add(wearPanel, companionReadinessCard, 0);
        add(wearPanel, wearEmpty, 10);
        add(wearPanel, bandPanel, 10);
        add(wearPanel, watchPanel, 10);

        feedback = inset();
        feedback.setVisibility(View.GONE);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        add(feedback, progress, 0);
        transferNodesView = text("", 12, COLOR_ACCENT);
        transferNodesView.setVisibility(View.GONE);
        add(feedback, transferNodesView, 4);
        status = text("", 15, COLOR_SECONDARY);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setVisibility(View.GONE);
        add(feedback, status, 4);
        cancel = button(R.string.stop, false, () -> runner.stopCurrent(false));
        cancel.setVisibility(View.GONE);
        add(feedback, cancel, 4);
        shareDiagnosticsButton = button(R.string.band_share_diagnostics, true, () -> {});
        shareDiagnosticsButton.setVisibility(View.GONE);
        add(feedback, shareDiagnosticsButton, 8);

        bandRecovery = column();
        LinearLayout recoveryActions = new LinearLayout(this);
        Button retryBand = button(R.string.band_retry, false, () -> {});
        Button rescanBand = button(R.string.band_nearby, false, () -> {});
        addAction(recoveryActions, retryBand);
        addAction(recoveryActions, rescanBand);
        add(bandRecovery, recoveryActions, 0);

        LinearLayout astroBoxPanel = column();
        astroBoxPanel.setVisibility(View.GONE);
        TextView astroGuide = text(getString(R.string.reject_astrobox_guide), 13, COLOR_SECONDARY);
        astroGuide.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable astroBg = rounded(COLOR_SURFACE, 10);
        astroBg.setStroke(dp(1), COLOR_BORDER);
        astroGuide.setBackground(astroBg);
        add(astroBoxPanel, astroGuide, 8);
        Button copyTroubleshooting = button(R.string.reject_copy_summary, false, () -> {});
        GradientDrawable copyOutline = rounded(COLOR_INSET, 12);
        copyOutline.setStroke(dp(1), COLOR_BORDER);
        copyTroubleshooting.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2275dcc2), copyOutline, null));
        add(astroBoxPanel, copyTroubleshooting, 6);
        add(bandRecovery, astroBoxPanel, 0);

        Button bandBluetoothSettings = button(R.string.band_open_bluetooth_settings, false,
                bandController::openBluetoothSettings);
        bandBluetoothSettings.setVisibility(View.GONE);
        add(bandRecovery, bandBluetoothSettings, 6);
        add(bandRecovery, button(R.string.band_export_diagnostics, false,
                () -> diagnosticsController.chooseDiagnosticsDestination(REQUEST_EXPORT_DIAGNOSTICS)), 4);
        bandRecovery.setVisibility(View.GONE);
        add(feedback, bandRecovery, 6);

        PhoneViews phoneViews = createPhoneControls();
        createWearPicker();
        BandViews bandViews = createBandControls(astroBoxPanel, copyTroubleshooting,
                retryBand, rescanBand, bandBluetoothSettings);
        WatchViews watchViews = createWatchControls();

        releaseController.bindViews(updateSource, selfUpdatePanel, selfUpdateText,
                releaseNotesPanel, releaseNotesTitle, releaseNotesBody,
                phoneTarget, wearTarget, phoneViews.phoneVersion(), phoneViews.phoneUpdate(),
                phoneViews.installPhoneButton(), phoneViews.openPhoneButton(),
                bandViews.bandUpdate(), bandViews.resetBandPackage(),
                watchViews.watchUpdate(), watchViews.resetWatchPackage());

        String previous = deviceSettings().getString("target", InstallTarget.PHONE.name());
        String wearChoice = deviceSettings().getString("wearTarget", previous);
        selectedWearable = WearableProfile.known(wearChoice);
        if (selectedWearable == null) {
            if (wearChoice.equals(InstallTarget.WATCH.name())) selectedWearable = WearableProfile.WATCH_5;
            else if (wearChoice.equals(InstallTarget.BAND.name())) {
                selectedWearable = !profileAddress(WearableProfile.BAND_10_PRO).isEmpty()
                        ? WearableProfile.BAND_10_PRO : WearableProfile.MANUAL_FULL;
            } else if (!value(watchConnectPort).isEmpty()) selectedWearable = WearableProfile.WATCH_5;
        }
        if (selectedWearable != null && selectedWearable.target.isRpk()) {
            address.setText(profileAddress(selectedWearable));
        }
        targets.setOnCheckedChangeListener((group, id) -> showTarget());
        boolean showWearable = pendingLocalPackage != null || !previous.equals(InstallTarget.PHONE.name());
        targets.check(showWearable ? wearTarget.getId() : phoneTarget.getId());
        if (packages == null) setStatus(getString(R.string.asset_error));
        releaseController.refreshUpdates();
        content.requestFocus();
    }

    private void updateTransferNodes(String stage) {
        if (transferNodesView == null) return;
        boolean bandActive = targets != null && wearTarget != null
                && targets.getCheckedRadioButtonId() == wearTarget.getId()
                && !showingCatalog
                && selectedWearable != null
                && selectedWearable.target.isRpk();
        if (!bandActive || !runner.isBusy()) {
            transferNodesView.setVisibility(View.GONE);
            return;
        }
        BandWizard.TransferNode node = BandWizard.classifyProgressStage(stage);
        if (node == BandWizard.TransferNode.IDLE) {
            transferNodesView.setVisibility(View.GONE);
            return;
        }
        transferNodesView.setText(BandWizard.formatTransferNodesText(
                node,
                getString(R.string.wizard_transfer_1),
                getString(R.string.wizard_transfer_2),
                getString(R.string.wizard_transfer_3),
                getString(R.string.wizard_transfer_4)));
        transferNodesView.setVisibility(View.VISIBLE);
    }

    private record PhoneViews(TextView phoneVersion, TextView phoneUpdate,
                              Button installPhoneButton, Button openPhoneButton) {}

    private record BandViews(TextView bandUpdate, Button resetBandPackage) {}

    private record WatchViews(TextView watchUpdate, Button resetWatchPackage) {}

    private PhoneViews createPhoneControls() {
        add(phonePanel, heading(R.string.phone_product), 0);
        TextView phoneVersion = text("", 14, COLOR_ACCENT);
        add(phonePanel, phoneVersion, 6);
        TextView phoneUpdate = text("", 14, COLOR_SECONDARY);
        add(phonePanel, phoneUpdate, 4);
        Button installPhoneButton = button(R.string.install_or_update, true,
                () -> releaseController.installPhone(REQUEST_INSTALL_PERMISSION));
        installPhoneButton.setEnabled(packages != null);
        add(phonePanel, installPhoneButton, 12);
        phoneFeedback = column();
        add(phonePanel, phoneFeedback, 0);
        add(phonePanel, text(getString(R.string.phone_guide), 14, COLOR_SECONDARY), 10);
        Button openPhoneButton = button(R.string.open_companion, false,
                () -> launch(new String[]{InstallTarget.PHONE.packageName}, "请先安装口袋车控。"));
        add(phonePanel, openPhoneButton, 4);
        return new PhoneViews(phoneVersion, phoneUpdate, installPhoneButton, openPhoneButton);
    }

    private void createWearPicker() {
        wearFeedback = column();
        catalogViews = WearableCatalog.build(this, wearEmpty, wearFeedback, new WearableCatalog.Host() {
            @Override public WearableProfile currentSelectedWearable() {
                return showingCatalog ? catalogPreviousWearable : selectedWearable;
            }
            @Override public String currentBandAddressText() {
                return address == null ? "" : value(address);
            }
            @Override public SharedPreferences deviceSettings() {
                return InstallerActivity.this.deviceSettings();
            }
            @Override public void onResumeCurrentOrSaved(WearableProfile profile, String endpointDetail,
                                                         boolean activeInSession) {
                showingCatalog = false;
                catalogPreviousWearable = null;
                changeWearable(profile, profile.target.isRpk() && !endpointDetail.isEmpty() ? endpointDetail : null);
            }
            @Override public void onClaimFromLog() {
                diagnosticsController.promptOrReadLogForClaim(false, REQUEST_LOG_FOLDER, REQUEST_LOG_ZIP);
            }
            @Override public void onPickPairedBluetooth() {
                withBluetooth(false, () -> bandController.pickBand(false));
            }
            @Override public void onSearchNearbyBluetooth() {
                withBluetooth(true, () -> bandController.searchBand(false));
            }
            @Override public void onSelectCatalogProfile(WearableProfile profile) {
                showingCatalog = false;
                catalogPreviousWearable = null;
                changeWearable(profile, null);
            }
            @Override public int dp(int value) { return InstallerActivity.this.dp(value); }
            @Override public int insetColor() { return COLOR_INSET; }
            @Override public int borderColor() { return COLOR_BORDER; }
            @Override public int textColor() { return COLOR_TEXT; }
            @Override public int secondaryColor() { return COLOR_SECONDARY; }
            @Override public int accentColor() { return COLOR_ACCENT; }
            @Override public int backgroundColor() { return COLOR_BACKGROUND; }
        });
    }

    private BandViews createBandControls(LinearLayout astroBoxPanel, Button copyTroubleshooting,
                                         Button retryBand, Button rescanBand, Button bandBluetoothSettings) {
        TextView bandTitle = heading(R.string.manual_full);
        add(bandPanel, wearableHeading(bandTitle), 0);
        TextView bandProduct = text("", 14, COLOR_SECONDARY);
        add(bandPanel, bandProduct, 5);
        TextView bandDevice = text("", 14, COLOR_SECONDARY);
        add(bandPanel, bandDevice, 6);
        TextView bandUpdate = text("", 14, COLOR_SECONDARY);
        add(bandPanel, bandUpdate, 4);

        // 4-step wizard progress bar
        TextView wizardBar = text("", 12, COLOR_ACCENT);
        wizardBar.setPadding(dp(11), dp(8), dp(11), dp(8));
        GradientDrawable wizardBg = rounded(COLOR_INSET, 10);
        wizardBg.setStroke(dp(1), COLOR_BORDER);
        wizardBar.setBackground(wizardBg);
        add(bandPanel, wizardBar, 10);

        // Step 2 inline helper when MAC is selected but AuthKey is not yet matched
        LinearLayout wizardKeyBox = inset();
        GradientDrawable keyBoxBg = rounded(COLOR_INSET, 12);
        keyBoxBg.setStroke(dp(1), COLOR_BORDER);
        wizardKeyBox.setBackground(keyBoxBg);
        add(wizardKeyBox, text(getString(R.string.wizard_step2_need_key), 13, COLOR_SECONDARY), 0);
        Button importKeyQuick = button(R.string.wizard_step2_action, false,
                () -> diagnosticsController.promptOrReadLogForClaim(false, REQUEST_LOG_FOLDER, REQUEST_LOG_ZIP));
        GradientDrawable importKeyOutline = rounded(COLOR_SURFACE, 10);
        importKeyOutline.setStroke(dp(1), COLOR_ACCENT);
        importKeyQuick.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2275dcc2), importKeyOutline, null));
        importKeyQuick.setTextColor(COLOR_ACCENT);
        add(wizardKeyBox, importKeyQuick, 8);
        wizardKeyBox.setVisibility(View.GONE);
        add(bandPanel, wizardKeyBox, 8);

        Button installBandButton = button(R.string.install_or_update, true, bandController::startBandInstall);
        add(bandPanel, installBandButton, 12);

        // Step 4 persistent verification card after RPK installation completes
        LinearLayout wizardCompleteBox = inset();
        GradientDrawable completeBg = rounded(COLOR_INSET, 12);
        completeBg.setStroke(dp(1), COLOR_ACCENT);
        wizardCompleteBox.setBackground(completeBg);
        TextView completeTitle = text(getString(R.string.wizard_step4_title), 14, COLOR_ACCENT);
        completeTitle.setTypeface(null, Typeface.BOLD);
        add(wizardCompleteBox, completeTitle, 0);
        add(wizardCompleteBox, text(getString(R.string.wizard_step4_body), 13, COLOR_SECONDARY), 4);
        LinearLayout completeActions = new LinearLayout(this);
        addAction(completeActions, button(R.string.open_health, false,
                () -> launch(HEALTH_PACKAGES, getString(R.string.health_unavailable))));
        addAction(completeActions, button(R.string.verify_in_companion, false,
                () -> openCompanionForWearVerification(
                        selectedWearable != null ? selectedWearable.target : InstallTarget.BAND,
                        lastInstalledWearVersion)));
        add(wizardCompleteBox, completeActions, 8);
        wizardCompleteBox.setVisibility(View.GONE);
        add(bandPanel, wizardCompleteBox, 8);

        add(bandPanel, button(R.string.choose_local_rpk, false,
                () -> chooseLocalPackage(selectedWearable.target)), 4);
        Button resetBandPackage = button(R.string.reset_local_package, false, () -> clearLocalPackage(true));
        resetBandPackage.setVisibility(View.GONE);
        add(bandPanel, resetBandPackage, 2);
        bandFeedback = column();
        add(bandPanel, bandFeedback, 0);
        bandActions = new LinearLayout(this);
        addAction(bandActions, button(R.string.band_paired_devices, false,
                () -> withBluetooth(false, () -> bandController.pickBand(false))));
        Button connectBandButton = button(R.string.band_connect, false, bandController::toggleConnection);
        addAction(bandActions, connectBandButton);
        add(bandPanel, bandActions, 5);
        TextView bandOnboarding = text(getString(R.string.band_pair_onboarding), 14, COLOR_SECONDARY);
        bandOnboarding.setBackground(rounded(COLOR_INSET, 12));
        bandOnboarding.setPadding(dp(12), dp(10), dp(12), dp(10));
        add(bandPanel, bandOnboarding, 6);
        bandSettings = column();
        add(bandPanel, disclosure(R.string.band_setup, bandSettings), 4);
        add(bandPanel, bandSettings, 8);
        add(bandSettings, text(getString(R.string.band_guide), 15, COLOR_SECONDARY), 0);
        add(bandSettings, button(R.string.band_health_help, false, bandController::showMiFitnessGuide), 6);
        Button folderButton = button(diagnosticsController.hasLogFolder()
                        ? R.string.band_change_log_folder : R.string.band_select_log_folder,
                false, () -> diagnosticsController.chooseLog(true, REQUEST_LOG_FOLDER));
        add(bandSettings, folderButton, 8);
        add(bandSettings, button(R.string.band_import_log, false,
                () -> diagnosticsController.chooseLog(false, REQUEST_LOG_ZIP)), 2);
        add(bandSettings, button(R.string.band_export, false,
                () -> diagnosticsController.exportRpkToDownloadsOrChoose(REQUEST_EXPORT_RPK)), 2);
        add(bandSettings, button(R.string.band_export_diagnostics, false,
                () -> diagnosticsController.chooseDiagnosticsDestination(REQUEST_EXPORT_DIAGNOSTICS)), 2);
        add(bandSettings, button(R.string.band_nearby, false,
                () -> withBluetooth(true, () -> bandController.searchBand(false))), 2);
        add(bandSettings, button(R.string.band_pair_settings, false, bandController::showBandPairSettings), 2);
        address = input(R.string.band_address, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        add(bandSettings, address, 4);
        TextView logStatus = text("", 14, COLOR_ACCENT);
        logStatus.setVisibility(View.GONE);
        logStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(bandSettings, logStatus, 4);
        diagnosticsController.bindViews(folderButton, logStatus);
        authKey = input(R.string.band_auth_key, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        authKey.setSaveEnabled(false);
        authKey.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        add(bandSettings, authKey, 4);
        bandSettings.setVisibility(View.GONE);

        bandController.bindViews(bandTitle, bandProduct, bandDevice, bandOnboarding,
                wizardBar, wizardKeyBox, wizardCompleteBox, astroBoxPanel, copyTroubleshooting,
                connectBandButton, installBandButton, bandActions, bandSettings,
                address, authKey, bandRecovery, retryBand, rescanBand, bandBluetoothSettings);

        address.addTextChangedListener(new TextWatcher() {
            private String previousAddress;

            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {
                previousAddress = WearableLog.address(text.toString());
            }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                String nextAddress = WearableLog.address(text.toString());
                if (!previousAddress.isEmpty() && !previousAddress.equals(nextAddress)) authKey.setText("");
                if (bandController.hasOpenSession() && !bandController.activeSessionAddress().equals(nextAddress)) {
                    bandController.closeSession();
                    setStatus("设备已切换，请连接当前选定的设备。");
                }
                diagnosticsController.refreshLogStatus();
                bandController.refreshButtons();
                releaseController.refreshUpdates();
                if (catalogViews != null) catalogViews.refreshResumeCard();
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        authKey.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                bandController.refreshButtons();
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        bandController.refreshButtons();
        return new BandViews(bandUpdate, resetBandPackage);
    }

    private WatchViews createWatchControls() {
        add(watchPanel, wearableHeading(R.string.watch_5), 0);
        add(watchPanel, text(getString(R.string.watch_product), 14, COLOR_SECONDARY), 5);
        TextView watchUpdate = text("", 14, COLOR_SECONDARY);
        add(watchPanel, watchUpdate, 4);

        LinearLayout hotspotTip = inset();
        GradientDrawable tipBg = rounded(COLOR_INSET, 12);
        tipBg.setStroke(dp(1), COLOR_BORDER);
        hotspotTip.setBackground(tipBg);
        add(hotspotTip, text(getString(R.string.watch_hotspot_tip), 13, COLOR_SECONDARY), 0);
        add(watchPanel, hotspotTip, 10);

        RadioGroup watchStages = new RadioGroup(this);
        watchStages.setOrientation(RadioGroup.HORIZONTAL);
        watchStages.setBackground(rounded(COLOR_INSET, 13));
        watchStages.setPadding(dp(3), dp(3), dp(3), dp(3));
        RadioButton pairStageTab = radio(R.string.watch_stage_pair_tab);
        RadioButton connectStageTab = radio(R.string.watch_stage_connect_tab);
        pairStageTab.setTextSize(14);
        connectStageTab.setTextSize(14);
        watchStages.addView(pairStageTab, new RadioGroup.LayoutParams(0, dp(40), 1));
        watchStages.addView(connectStageTab, new RadioGroup.LayoutParams(0, dp(40), 1));
        add(watchPanel, watchStages, 12);

        TextView watchScanStatus = text(getString(R.string.watch_scan_idle), 13, COLOR_SECONDARY);
        watchScanStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(watchPanel, watchScanStatus, 10);

        // Stage 1: Six-digit pairing only (IP & pairing port hidden behind mDNS + collapsed fallback)
        LinearLayout pairStagePanel = column();
        add(pairStagePanel, text(getString(R.string.watch_pair_stage_guide), 14, COLOR_SECONDARY), 8);
        EditText watchPairCode = input(R.string.watch_pair_code, InputType.TYPE_CLASS_NUMBER);
        watchPairCode.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        watchPairCode.setTextSize(18);
        watchPairCode.setSaveEnabled(false);
        watchPairCode.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        add(pairStagePanel, watchPairCode, 10);
        Button pairButton = button(R.string.watch_pair_action, true, watchController::pairWatch);
        add(pairStagePanel, pairButton, 10);
        Button skipToConnect = button(R.string.watch_skip_to_connect, false,
                () -> watchController.setStage(WatchInstallController.Stage.CONNECT));
        skipToConnect.setTextColor(COLOR_ACCENT);
        add(pairStagePanel, skipToConnect, 4);
        add(watchPanel, pairStagePanel, 0);

        // Stage 2: One-tap wireless connect & APK install
        LinearLayout connectStagePanel = column();
        add(connectStagePanel, text(getString(R.string.watch_connect_stage_guide), 14, COLOR_SECONDARY), 8);
        TextView watchEndpointSummary = text(getString(R.string.watch_endpoint_waiting), 13, COLOR_SECONDARY);
        add(connectStagePanel, watchEndpointSummary, 8);
        Button install = button(R.string.install_or_update, true, watchController::installWatch);
        install.setEnabled(packages != null);
        add(connectStagePanel, install, 12);

        watchCompleteBox = inset();
        GradientDrawable watchCompleteBg = rounded(COLOR_INSET, 12);
        watchCompleteBg.setStroke(dp(1), COLOR_ACCENT);
        watchCompleteBox.setBackground(watchCompleteBg);
        TextView watchCompleteTitle = text(getString(R.string.watch_complete_box_title), 14, COLOR_ACCENT);
        watchCompleteTitle.setTypeface(null, Typeface.BOLD);
        add(watchCompleteBox, watchCompleteTitle, 0);
        add(watchCompleteBox, text(getString(R.string.watch_complete_box_body), 13, COLOR_SECONDARY), 4);
        Button verifyWatchInCompanion = button(R.string.verify_in_companion, false,
                () -> openCompanionForWearVerification(InstallTarget.WATCH, lastInstalledWearVersion));
        GradientDrawable verifyWatchOutline = rounded(COLOR_SURFACE, 10);
        verifyWatchOutline.setStroke(dp(1), COLOR_ACCENT);
        verifyWatchInCompanion.setBackground(
                new RippleDrawable(ColorStateList.valueOf(0x2275dcc2), verifyWatchOutline, null));
        verifyWatchInCompanion.setTextColor(COLOR_ACCENT);
        add(watchCompleteBox, verifyWatchInCompanion, 8);
        watchCompleteBox.setVisibility(View.GONE);
        add(connectStagePanel, watchCompleteBox, 8);
        LinearLayout watchActions = new LinearLayout(this);
        addAction(watchActions, button(R.string.watch_read_version, false, () -> watchController.probeWatch(true)));
        addAction(watchActions, button(R.string.watch_scan, false, watchController::rescan));
        add(connectStagePanel, watchActions, 6);
        add(connectStagePanel, button(R.string.choose_local_watch_apk, false,
                () -> chooseLocalPackage(InstallTarget.WATCH)), 4);
        Button resetWatchPackage = button(R.string.reset_local_package, false, () -> clearLocalPackage(false));
        resetWatchPackage.setVisibility(View.GONE);
        add(connectStagePanel, resetWatchPackage, 2);
        add(watchPanel, connectStagePanel, 0);

        watchFeedback = column();
        add(watchPanel, watchFeedback, 0);

        // Collapsed manual IP & stage-specific single port fallback
        watchManualSection = column();
        add(watchPanel, disclosure(R.string.watch_manual_setup, watchManualSection), 6);
        add(watchPanel, watchManualSection, 6);
        TextView watchManualHint = text(getString(R.string.watch_manual_pair_hint), 13, COLOR_SECONDARY);
        add(watchManualSection, watchManualHint, 0);
        int singleLine = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        EditText watchIp = input(R.string.watch_host, singleLine);
        watchIp.setText(deviceSettings().getString("watchIp", ""));
        add(watchManualSection, watchIp, 6);
        EditText watchPairPort = input(R.string.watch_pair_port, InputType.TYPE_CLASS_NUMBER);
        add(watchManualSection, watchPairPort, 4);
        watchConnectPort = input(R.string.watch_port, InputType.TYPE_CLASS_NUMBER);
        watchConnectPort.setText(deviceSettings().getString("watchPort", ""));
        add(watchManualSection, watchConnectPort, 4);
        add(watchManualSection, button(R.string.watch_scan, false, watchController::rescan), 6);
        watchManualSection.setVisibility(View.GONE);

        watchController.bindViews(watchStages, pairStageTab, connectStageTab,
                pairStagePanel, connectStagePanel, watchScanStatus, watchEndpointSummary,
                watchManualSection, watchManualHint, watchIp, watchPairPort, watchPairCode, watchConnectPort);

        TextWatcher endpointListener = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                if (watchIp.hasFocus() || watchConnectPort.hasFocus()) {
                    watchController.onManualEndpointEdited();
                } else {
                    watchController.refreshEndpointSummary();
                }
                releaseController.refreshUpdates();
                if (catalogViews != null) catalogViews.refreshResumeCard();
            }
            @Override public void afterTextChanged(Editable text) {}
        };
        watchIp.addTextChangedListener(endpointListener);
        watchConnectPort.addTextChangedListener(endpointListener);
        return new WatchViews(watchUpdate, resetWatchPackage);
    }

    private void showTarget() {
        boolean wearable = targets.getCheckedRadioButtonId() == wearTarget.getId();
        boolean band = wearable && !showingCatalog && selectedWearable != null && selectedWearable.target.isRpk();
        boolean watch = wearable && !showingCatalog && selectedWearable == WearableProfile.WATCH_5;
        if (!band) bandController.closeSession();
        phonePanel.setVisibility(wearable ? View.GONE : View.VISIBLE);
        wearPanel.setVisibility(wearable ? View.VISIBLE : View.GONE);
        wearEmpty.setVisibility(band || watch ? View.GONE : View.VISIBLE);
        bandPanel.setVisibility(band ? View.VISIBLE : View.GONE);
        watchPanel.setVisibility(watch ? View.VISIBLE : View.GONE);
        if (catalogViews != null && wearable && !band && !watch) {
            catalogViews.refreshResumeCard();
        }
        if (feedback.getParent() instanceof LinearLayout previous) previous.removeView(feedback);
        LinearLayout destination = band ? bandFeedback : watch ? watchFeedback : wearable ? wearFeedback : phoneFeedback;
        add(destination, feedback, 10);
        if (packages != null) setStatus("");
        bandController.refreshButtons();
        releaseController.refreshUpdates();
        if (watch) {
            if (visible) watchController.startDiscovery();
            watchController.probeWatch(false);
        } else {
            watchController.stopDiscovery();
        }
        if (wearable && !watch && visible) {
            diagnosticsController.checkLatestLogFolderOnResume();
        }
    }

    private void openDeviceCatalogForSwitch() {
        catalogPreviousWearable = selectedWearable;
        showingCatalog = true;
        showTarget();
        scroll.post(() -> scroll.smoothScrollTo(0, 0));
    }

    private void showWearableChoices(String mac, boolean installAfter) {
        if (mac == null) {
            openDeviceCatalogForSwitch();
            return;
        }
        List<WearableCatalog.ModelChoice> models = WearableCatalog.unrecognizedDeviceModelChoices();
        String[] entries = new String[models.size()];
        for (int i = 0; i < models.size(); i++) {
            entries[i] = getString(models.get(i).titleRes());
        }
        var choices = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, entries) {
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                WearableCatalog.ModelChoice choice = models.get(position);
                LinearLayout item = column();
                item.setPadding(dp(24), dp(10), dp(24), dp(10));
                InstallerActivity.this.add(item, text(entries[position], 16, COLOR_ACCENT), 0);
                InstallerActivity.this.add(item, text(getString(choice.subtitleRes()), 13, COLOR_SECONDARY), 3);
                return item;
            }
        };
        new AlertDialog.Builder(this).setTitle(R.string.wearable_unknown)
                .setAdapter(choices, (dialog, index) -> {
                    WearableProfile profile = models.get(index).profile();
                    showingCatalog = false;
                    catalogPreviousWearable = null;
                    if (profile.target.isRpk()) {
                        bandController.selectBand(profile, mac, installAfter);
                    } else {
                        changeWearable(profile, null);
                    }
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void changeWearable(WearableProfile profile, String mac) {
        showingCatalog = false;
        catalogPreviousWearable = null;
        boolean changed = selectedWearable != profile;
        if (changed) bandController.closeSession();
        selectedWearable = profile;
        deviceSettings().edit().putString("wearTarget", profile.name()).apply();
        if (profile.target.isRpk()) {
            if (mac != null) address.setText(mac);
            else if (changed) address.setText(profileAddress(profile));
        }
        if (targets.getCheckedRadioButtonId() == wearTarget.getId()) showTarget();
        else targets.check(wearTarget.getId());
    }

    private String profileAddress(WearableProfile profile) {
        return deviceSettings().getString("bandAddress:" + profile.name(), "");
    }

    private static int packageLabel(InstallTarget target) {
        return switch (target) {
            case BAND_LITE -> R.string.lite_rpk;
            case BAND -> R.string.full_rpk;
            default -> R.string.watch_apk;
        };
    }

    private SharedPreferences deviceSettings() {
        return getSharedPreferences(DEVICE_SETTINGS, MODE_PRIVATE);
    }

    @SuppressWarnings("deprecation")
    private void chooseLocalPackage(InstallTarget target) {
        if (installPackages == null || runner.isBusy()) return;
        pendingLocalPackage = target;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(picker, REQUEST_LOCAL_PACKAGE);
        } catch (ActivityNotFoundException unavailable) {
            pendingLocalPackage = null;
            setStatus("手机上没有可用的系统文件选择器。");
        }
    }

    private void loadLocalPackage(InstallTarget target, Uri uri) {
        if (installPackages == null) return;
        runner.runOperation(getString(R.string.reading_local_package), "无法读取所选文件，请重新选择。", 35, false,
                operation -> {
                    String name = target.asset;
                    try (Cursor metadata = getContentResolver().query(uri,
                            new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                        if (metadata != null && metadata.moveToFirst()) {
                            int column = metadata.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                            if (column >= 0 && !metadata.isNull(column)) name = metadata.getString(column);
                        }
                    }
                    try (InputStream input = getContentResolver().openInputStream(uri)) {
                        if (input == null) throw new InstallFailure("无法读取所选文件，请重新选择。");
                        operation.attach(input);
                        return installPackages.readLocal(name, input);
                    }
                }, local -> {
                    if (target.isRpk()) bandPackage = local;
                    else watchPackage = local;
                    releaseController.refreshUpdates();
                    setStatus("");
                }, ignored -> {});
    }

    private void clearLocalPackage(boolean band) {
        if (band) bandPackage = null;
        else watchPackage = null;
        releaseController.refreshUpdates();
        setStatus("");
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REQUEST_LOCAL_PACKAGE) {
            InstallTarget target = pendingLocalPackage;
            pendingLocalPackage = null;
            if (target != null && result == RESULT_OK && data != null && data.getData() != null) {
                loadLocalPackage(target, data.getData());
            }
            return;
        }
        if (request == REQUEST_EXPORT_DIAGNOSTICS) {
            diagnosticsController.onExportDiagnosticsResult(result, data);
            return;
        }
        if (request == REQUEST_EXPORT_RPK) {
            diagnosticsController.onExportRpkResult(result, data);
            return;
        }
        if (request == REQUEST_INSTALL_PERMISSION || request == REQUEST_SELF_INSTALL_PERMISSION) {
            if (!getPackageManager().canRequestPackageInstalls()) {
                setStatus("允许助手安装应用后，再点「安装或更新」。");
            } else if (request == REQUEST_SELF_INSTALL_PERMISSION) {
                releaseController.updateInstaller(REQUEST_SELF_INSTALL_PERMISSION);
            } else {
                releaseController.installPhone(REQUEST_INSTALL_PERMISSION);
            }
            return;
        }
        if (request == REQUEST_LOG_ZIP || request == REQUEST_LOG_FOLDER) {
            diagnosticsController.onLogPickerResult(request == REQUEST_LOG_FOLDER, result, data);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        diagnosticsController.saveInstanceState(state);
        if (pendingLocalPackage != null) state.putString("localPackageTarget", pendingLocalPackage.name());
        state.putBoolean("showingCatalog", showingCatalog);
        if (companionVehicleReadyHint != null) {
            state.putBoolean("companionReadyHint", companionVehicleReadyHint);
        }
        state.putString("companionBrandHint", companionBrandHint);
        state.putString("lastInstalledWearVersion", lastInstalledWearVersion);
        super.onSaveInstanceState(state);
    }

    private void withBluetooth(boolean scan, Runnable action) {
        List<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
            if (scan && checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.BLUETOOTH_SCAN);
            }
        } else if (scan && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (!missing.isEmpty()) {
            afterPermission = action;
            requestPermissions(missing.toArray(new String[0]), REQUEST_BLUETOOTH);
            return;
        }
        action.run();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != REQUEST_BLUETOOTH) return;
        Runnable action = afterPermission;
        afterPermission = null;
        if (results.length > 0 && Arrays.stream(results).allMatch(grant -> grant == PackageManager.PERMISSION_GRANTED)
                && action != null) {
            action.run();
        } else {
            setStatus(Build.VERSION.SDK_INT >= 31 ? "请在系统设置中允许「附近设备」权限后重试。"
                    : "此安卓版本需要位置权限才能搜索蓝牙设备。");
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyCompanionLaunchIntent(intent, true);
    }

    private void createCompanionReadinessCard() {
        companionReadinessCard = inset();
        companionReadinessTitle = text("", 13, COLOR_ACCENT);
        companionReadinessTitle.setTypeface(null, Typeface.BOLD);
        add(companionReadinessCard, companionReadinessTitle, 0);
        companionReadinessBody = text("", 13, COLOR_SECONDARY);
        companionReadinessBody.setVisibility(View.GONE);
        add(companionReadinessCard, companionReadinessBody, 4);
        companionReadinessInstallButton = button(R.string.companion_step0_install_action, false,
                () -> releaseController.installPhone(REQUEST_INSTALL_PERMISSION));
        GradientDrawable btnOutline = rounded(COLOR_SURFACE, 10);
        btnOutline.setStroke(dp(1), COLOR_ACCENT);
        companionReadinessInstallButton.setBackground(
                new RippleDrawable(ColorStateList.valueOf(0x2275dcc2), btnOutline, null));
        companionReadinessInstallButton.setTextColor(COLOR_ACCENT);
        companionReadinessInstallButton.setVisibility(View.GONE);
        add(companionReadinessCard, companionReadinessInstallButton, 8);
    }

    private void updateCompanionReadiness(AppUpdate.Installed installedPhone, AppUpdate phoneUpdate) {
        if (companionReadinessCard == null) return;
        CompanionBridge.PhoneReadiness readiness = CompanionBridge.evaluatePhoneReadiness(
                installedPhone, phoneUpdate, companionVehicleReadyHint, companionBrandHint);
        GradientDrawable bg = rounded(COLOR_INSET, 12);
        companionReadinessCard.setOnClickListener(null);
        companionReadinessCard.setClickable(false);
        switch (readiness.state()) {
            case MISSING -> {
                bg.setStroke(dp(1), 0xffc6882c);
                companionReadinessCard.setBackground(bg);
                companionReadinessTitle.setTextColor(0xffffcf86);
                companionReadinessTitle.setText(R.string.companion_step0_missing_title);
                companionReadinessBody.setText(R.string.companion_step0_missing_body);
                companionReadinessBody.setVisibility(View.VISIBLE);
                companionReadinessInstallButton.setVisibility(View.VISIBLE);
                companionReadinessInstallButton.setEnabled(!runner.isBusy() && packages != null);
            }
            case UPDATE_AVAILABLE -> {
                bg.setStroke(dp(1), COLOR_ACCENT);
                companionReadinessCard.setBackground(
                        new RippleDrawable(ColorStateList.valueOf(0x2275dcc2), bg, null));
                companionReadinessTitle.setTextColor(COLOR_ACCENT);
                companionReadinessTitle.setText(getString(
                        R.string.companion_step0_update, readiness.installedLabel(), readiness.availableVersion()));
                companionReadinessBody.setVisibility(View.GONE);
                companionReadinessInstallButton.setVisibility(View.GONE);
                companionReadinessCard.setOnClickListener(v -> {
                    if (!runner.isBusy()) targets.check(phoneTarget.getId());
                });
            }
            case NEEDS_VEHICLE_SETUP -> {
                bg.setStroke(dp(1), COLOR_BORDER);
                companionReadinessCard.setBackground(bg);
                companionReadinessTitle.setTextColor(COLOR_ACCENT);
                companionReadinessTitle.setText(getString(
                        R.string.companion_step0_setup_vehicle, readiness.installedLabel()));
                companionReadinessBody.setVisibility(View.GONE);
                companionReadinessInstallButton.setVisibility(View.GONE);
            }
            case READY -> {
                bg.setStroke(dp(1), COLOR_BORDER);
                companionReadinessCard.setBackground(bg);
                companionReadinessTitle.setTextColor(COLOR_ACCENT);
                companionReadinessTitle.setText(readiness.brandLabel().isEmpty()
                        ? getString(R.string.companion_step0_ready, readiness.installedLabel())
                        : getString(R.string.companion_step0_ready_brand,
                                readiness.installedLabel(), readiness.brandLabel()));
                companionReadinessBody.setVisibility(View.GONE);
                companionReadinessInstallButton.setVisibility(View.GONE);
            }
        }
    }

    private void applyCompanionLaunchIntent(Intent intent, boolean applyNavigation) {
        CompanionBridge.LaunchRequest req = CompanionBridge.parseLaunchIntent(intent);
        if (req.companionReady() != null) {
            companionVehicleReadyHint = req.companionReady();
        }
        if (!req.companionBrand().isEmpty()) {
            companionBrandHint = req.companionBrand();
        }
        CompanionBridge.consumeLaunchExtras(intent);
        if (applyNavigation && !runner.isBusy()) {
            if (req.targetTab() == CompanionBridge.TargetTab.WEARABLE) {
                WearableProfile targetProfile = CompanionBridge.resolveProfileForHint(
                        req.wearModeHint(), selectedWearable, findRememberedRpkProfile());
                if (targetProfile == WearableProfile.WATCH_5) {
                    changeWearable(WearableProfile.WATCH_5, null);
                } else {
                    if (targetProfile != selectedWearable) {
                        bandController.closeSession();
                        selectedWearable = targetProfile;
                        showingCatalog = (targetProfile == null);
                        if (targetProfile != null && targetProfile.target.isRpk()) {
                            address.setText(profileAddress(targetProfile));
                        }
                    }
                    if (targets.getCheckedRadioButtonId() == wearTarget.getId()) showTarget();
                    else targets.check(wearTarget.getId());
                }
            } else if (req.targetTab() == CompanionBridge.TargetTab.PHONE) {
                targets.check(phoneTarget.getId());
            }
        }
        releaseController.refreshUpdates();
    }

    private WearableProfile findRememberedRpkProfile() {
        for (WearableProfile candidate : WearableProfile.values()) {
            if (candidate.target.isRpk() && !WearableLog.address(profileAddress(candidate)).isEmpty()) {
                return candidate;
            }
        }
        return null;
    }

    private void openCompanionForWearVerification(InstallTarget installedTarget, String installedVersion) {
        String deviceLabel = selectedWearable != null
                ? getString(selectedWearable.label)
                : getString(R.string.wearable_product);
        Intent verify = CompanionBridge.buildVerifyWearableIntent(
                getPackageManager(),
                InstallTarget.PHONE.packageName,
                installedTarget,
                installedVersion,
                deviceLabel);
        if (verify != null) {
            try {
                startActivity(verify);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // Fall through to phone tab install guidance.
            }
        }
        targets.check(phoneTarget.getId());
        setStatus("手机尚未安装口袋车控，请先点下方「安装或更新」安装手机主应用。");
    }

    private void showWearableInstallComplete(InstallTarget installedTarget,
                                             String installedVersion,
                                             String statusMessage) {
        lastInstalledWearVersion = installedVersion == null ? "" : installedVersion;
        if (installedTarget == InstallTarget.WATCH && watchCompleteBox != null) {
            watchCompleteBox.setVisibility(View.VISIBLE);
        }
        setStatus(statusMessage);
        if (isFinishing()) return;
        if (installedTarget == InstallTarget.WATCH) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.wearable_install_complete)
                    .setMessage(R.string.watch_install_connection_guide)
                    .setPositiveButton(R.string.verify_in_companion,
                            (dialog, which) -> openCompanionForWearVerification(InstallTarget.WATCH, lastInstalledWearVersion))
                    .setNegativeButton(R.string.wearable_open_health_later, null)
                    .show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.wearable_install_complete)
                .setMessage(R.string.wearable_install_connection_guide)
                .setPositiveButton(R.string.open_health, (dialog, which) -> launch(HEALTH_PACKAGES,
                        statusMessage + "\n" + getString(R.string.health_unavailable)))
                .setNeutralButton(R.string.verify_in_companion,
                        (dialog, which) -> openCompanionForWearVerification(installedTarget, lastInstalledWearVersion))
                .setNegativeButton(R.string.wearable_open_health_later, null)
                .show();
    }

    private void launch(String[] names, String missing) {
        for (String name : names) {
            Intent activity = getPackageManager().getLaunchIntentForPackage(name);
            if (activity != null) {
                startActivity(activity);
                return;
            }
        }
        setStatus(missing);
    }

    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
        releaseController.refreshPhoneVersion();
        releaseController.checkForUpdates();
        if (targets.getCheckedRadioButtonId() == wearTarget.getId()
                && !showingCatalog
                && selectedWearable == WearableProfile.WATCH_5) {
            watchController.startDiscovery();
        } else {
            diagnosticsController.checkLatestLogFolderOnResume();
        }
        watchController.probeWatch(false);
    }

    @Override
    protected void onStop() {
        visible = false;
        watchController.stopDiscovery();
        bandController.onActivityStopped();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        watchController.stopDiscovery();
        releaseController.unregisterPhoneResults();
        bandController.unregisterLinkEvents();
        bandController.closeSession();
        diagnosticsController.close();
        runner.shutdown();
        super.onDestroy();
    }

    private void setBusy(boolean busy) {
        setEnabled(targets, !busy);
        setEnabled(phonePanel, !busy);
        setEnabled(wearPanel, !busy);
        bandController.refreshButtons();
        releaseController.refreshPhoneVersion();
        progress.setIndeterminate(true);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (!busy && transferNodesView != null) transferNodesView.setVisibility(View.GONE);
        cancel.setEnabled(busy);
        cancel.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (busy) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private static void setEnabled(View view, boolean enabled) {
        view.setEnabled(enabled);
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) setEnabled(group.getChildAt(i), enabled);
        }
    }

    private void setStatus(String message) {
        status.setText(message);
        status.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        bandRecovery.setVisibility(View.GONE);
        shareDiagnosticsButton.setVisibility(View.GONE);
        if (bandActions != null) bandActions.setVisibility(View.VISIBLE);
        feedback.setVisibility(message.isEmpty() && !runner.isBusy() ? View.GONE : View.VISIBLE);
    }

    @SuppressWarnings("deprecation")
    private void applyInsets() {
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets safe = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private LinearLayout card() {
        LinearLayout card = column();
        GradientDrawable background = rounded(COLOR_SURFACE, 20);
        background.setStroke(dp(1), COLOR_BORDER);
        card.setBackground(background);
        card.setPadding(dp(18), dp(18), dp(18), dp(14));
        return card;
    }

    private LinearLayout inset() {
        LinearLayout view = column();
        view.setPadding(dp(12), dp(10), dp(12), dp(10));
        view.setBackground(rounded(COLOR_INSET, 12));
        return view;
    }

    private void addAction(LinearLayout row, Button action) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        if (row.getChildCount() != 0) params.setMarginStart(dp(6));
        GradientDrawable outline = rounded(COLOR_INSET, 12);
        outline.setStroke(dp(1), COLOR_BORDER);
        action.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2275dcc2), outline, null));
        row.addView(action, params);
    }

    private Button disclosure(int label, View details) {
        Button toggle = button(label, false,
                () -> details.setVisibility(details.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        toggle.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        toggle.setPadding(dp(12), 0, dp(12), 0);
        toggle.setText(getString(R.string.disclosure, getString(label)));
        return toggle;
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private void add(LinearLayout parent, View view, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(margin);
        parent.addView(view, params);
    }

    private RadioButton radio(int label) {
        RadioButton target = new RadioButton(this);
        target.setId(View.generateViewId());
        target.setText(label);
        target.setTextSize(15);
        int[][] states = {{android.R.attr.state_checked}, {}};
        target.setTextColor(new ColorStateList(states, new int[]{COLOR_BACKGROUND, COLOR_SECONDARY}));
        android.graphics.drawable.StateListDrawable background = new android.graphics.drawable.StateListDrawable();
        background.addState(states[0], rounded(COLOR_ACCENT, 11));
        background.addState(states[1], rounded(Color.TRANSPARENT, 11));
        target.setBackground(background);
        target.setButtonDrawable(null);
        target.setGravity(Gravity.CENTER);
        return target;
    }

    private TextView heading(int label) {
        TextView view = text(getString(label), 23, COLOR_TEXT);
        view.setTypeface(null, Typeface.BOLD);
        view.setAccessibilityHeading(true);
        return view;
    }

    private LinearLayout wearableHeading(int label) {
        return wearableHeading(heading(label));
    }

    private LinearLayout wearableHeading(TextView title) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button change = button(R.string.wearable_change, false, this::openDeviceCatalogForSwitch);
        change.setContentDescription(getString(R.string.wearable_choose));
        change.setPadding(dp(8), 0, dp(8), 0);
        change.setMinWidth(0);
        change.setMinimumWidth(0);
        row.addView(change, new LinearLayout.LayoutParams(-2, -2));
        return row;
    }

    private TextView text(String label, int size, int color) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextColor(color);
        view.setTextSize(size);
        return view;
    }

    private EditText input(int hint, int inputType) {
        EditText view = new EditText(this);
        view.setId(View.generateViewId());
        view.setSingleLine(true);
        view.setTextSize(16);
        view.setHint(hint);
        view.setInputType(inputType);
        return view;
    }

    private Button button(int label, boolean primary, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setElevation(0);
        button.setStateListAnimator(null);
        if (primary) {
            int[][] states = {{-android.R.attr.state_enabled}, {}};
            android.graphics.drawable.StateListDrawable fill = new android.graphics.drawable.StateListDrawable();
            fill.addState(states[0], rounded(0xff354b46, 14));
            fill.addState(states[1], rounded(COLOR_ACCENT, 14));
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x26000000), fill, null));
            button.setTextColor(new ColorStateList(states, new int[]{COLOR_SECONDARY, COLOR_BACKGROUND}));
            button.setTypeface(null, Typeface.BOLD);
        } else {
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2275dcc2), null,
                    rounded(Color.WHITE, 12)));
            button.setTextColor(COLOR_TEXT);
        }
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    private static String value(EditText input) {
        return input.getText().toString();
    }
}
