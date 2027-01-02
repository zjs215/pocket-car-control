package com.otrong.carcontrol.installer;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.otrong.carcontrol.handheld.AnchoredGlassBarHost;
import com.otrong.carcontrol.handheld.BackdropBlurView;
import com.otrong.carcontrol.handheld.BottomNavScrollHideTracker;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;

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
    private static final String[] HEALTH_PACKAGES = {"com.mi.health", "com.xiaomi.wearable"};

    enum WorkspaceTab {
        PHONE,
        WEARABLE
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private InstallerUiKit uiKit;
    private InstallerOperationRunner runner;
    private DiagnosticsExportController diagnosticsController;
    private WatchInstallController watchController;
    private ReleaseUpdateController releaseController;
    private BandInstallController bandController;

    private String appVersion = "";
    private BundledPackages packages;
    private InstallPackages installPackages;
    private FrameLayout rootFrame;
    private FrameLayout sceneLayer;
    private InstallerTwoTabDeck tabDeck;
    private ScrollView phoneScroll;
    private ScrollView wearScroll;
    private LinearLayout phonePageContent;
    private LinearLayout wearPageContent;
    private AnchoredGlassBarHost topGlassHost;
    private BackdropBlurView topBlurView;
    private LinearLayout topHeaderContent;
    private TextView headerTitleView;
    private TextView headerReadinessPill;
    private TextView headerThemeButton;
    private InstallerBottomNavBar bottomNavBar;
    private BottomNavScrollHideTracker navScrollHideTracker;
    private AnchoredGlassBarHost bottomDockHost;
    private BackdropBlurView bottomBlurView;

    private WorkspaceTab activeTab = WorkspaceTab.PHONE;
    private boolean userManuallySwitchedTab;
    private boolean initialAutoTabApplied;
    private boolean screenInitializationComplete;
    private int insetLeft;
    private int insetTop;
    private int insetRight;
    private int insetBottom;
    private int imeBottom;

    private WearableProfile selectedWearable;
    private WearableProfile catalogPreviousWearable;
    private boolean showingCatalog;
    private boolean userOpenedCatalogManually;
    private String autoMatchedBannerLabel = "";
    private WearableCatalog.Views catalogViews;
    private LinearLayout bandAutoMatchBanner;
    private TextView bandAutoMatchText;
    private LinearLayout watchAutoMatchBanner;
    private TextView watchAutoMatchText;
    private InstallTarget pendingLocalPackage;
    private InstallPackages.LocalPackage bandPackage;
    private InstallPackages.LocalPackage watchPackage;

    private Boolean companionVehicleReadyHint;
    private String companionBrandHint = "";
    private String lastInstalledWearVersion = "";
    private long lastInstalledWearAtMs;
    private TextView phoneCompanionHint;
    private LinearLayout watchCompleteBox;

    private LinearLayout phoneWorkspace;
    private LinearLayout wearWorkspace;
    private LinearLayout phonePanel;
    private LinearLayout wearPanel;
    private LinearLayout wearEmpty;
    private LinearLayout bandPanel;
    private LinearLayout watchPanel;
    private LinearLayout feedback;
    private LinearLayout bandRecovery;
    private LinearLayout bandActions;
    private LinearLayout bandSettings;
    private InstallerBottomSheet.Handle bandAdvancedSheetHandle;
    private LinearLayout watchManualSection;
    private EditText address;
    private EditText authKey;
    private EditText watchConnectPort;
    private TextView transferNodesView;
    private LinearLayout statusRow;
    private TextView status;
    private TextView dismissStatusButton;
    private InstallerUiKit.HyperProgressBar progress;
    private Button cancel;
    private Button shareDiagnosticsButton;
    private Button quarkFallbackButton;
    private InstallerBottomSheet.Handle timeoutQuarkSheetHandle;
    private Button bandVariantSwitchButton;
    private LinearLayout quarkSoftCard;
    private TextView quarkSoftTitle;
    private LinearLayout wearQuarkSoftCard;
    private TextView wearQuarkSoftTitle;
    private String quarkSoftSrc = QuarkSoftPrompt.SRC_SHARE;
    private Runnable afterPermission;
    private boolean visible;

    /**
     * Resolves initial 2-tab workspace landing:
     * - Explicit deep-link {@code WEARABLE} or {@code PHONE} always wins.
     * - Default launcher entry lands on {@code PHONE} when phone companion is missing or outdated,
     *   and jumps directly to {@code WEARABLE} when the phone app is already installed and current.
     */
    static WorkspaceTab resolveInitialWorkspaceTab(CompanionBridge.TargetTab launchTarget,
                                                   boolean phoneInstalled,
                                                   boolean phoneUpdateAvailable) {
        if (launchTarget == CompanionBridge.TargetTab.WEARABLE) {
            return WorkspaceTab.WEARABLE;
        }
        if (launchTarget == CompanionBridge.TargetTab.PHONE) {
            return WorkspaceTab.PHONE;
        }
        if (!phoneInstalled || phoneUpdateAvailable) {
            return WorkspaceTab.PHONE;
        }
        return WorkspaceTab.WEARABLE;
    }

    @Override
    public void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                getWindow().setDecorFitsSystemWindows(false);
                getWindow().setStatusBarContrastEnforced(false);
                getWindow().setNavigationBarContrastEnforced(false);
            } catch (Throwable ignored) {
            }
        }
        uiKit = new InstallerUiKit(this, deviceSettings());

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
            userOpenedCatalogManually = savedState.getBoolean("userOpenedCatalogManually", false);
            autoMatchedBannerLabel = savedState.getString("autoMatchedBannerLabel", "");
            String savedTab = savedState.getString("workspaceTab");
            if (WorkspaceTab.WEARABLE.name().equals(savedTab)) {
                activeTab = WorkspaceTab.WEARABLE;
            } else if (WorkspaceTab.PHONE.name().equals(savedTab)) {
                activeTab = WorkspaceTab.PHONE;
            }
            userManuallySwitchedTab = savedState.getBoolean("userManuallySwitchedTab", false);
            initialAutoTabApplied = savedState.getBoolean("initialAutoTabApplied", false);
            if (savedState.containsKey("companionReadyHint")) {
                companionVehicleReadyHint = savedState.getBoolean("companionReadyHint");
            }
            companionBrandHint = savedState.getString("companionBrandHint", "");
            lastInstalledWearVersion = savedState.getString("lastInstalledWearVersion", "");
            lastInstalledWearAtMs = savedState.getLong("lastInstalledWearAtMs", 0L);
        }
        try {
            packages = new BundledPackages(getAssets());
            installPackages = new InstallPackages(getApplicationContext(), packages);
        } catch (IOException ignored) {
        }

        initControllers(bandDiagnostics, savedState);
        createScreen();
        screenInitializationComplete = true;
        applyCompanionLaunchIntent(getIntent(), savedState == null);
        releaseController.registerPhoneResults();
        bandController.registerLinkEvents();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (uiKit != null) {
            uiKit.refreshTheme();
        }
    }

    private void initControllers(BandDiagnostics bandDiagnostics, Bundle savedState) {
        runner = new InstallerOperationRunner(new InstallerOperationRunner.UiHost() {
            @Override public void hideSoftKeyboard() {
                InputMethodManager imm = getSystemService(InputMethodManager.class);
                if (imm != null && rootFrame != null) {
                    imm.hideSoftInputFromWindow(rootFrame.getWindowToken(), 0);
                }
            }
            @Override public void onBusyChanged(boolean busy) { setBusy(busy); }
            @Override public void onStatus(String message) { setStatus(message); }
            @Override public void onProgress(String stage, int percent) {
                setStatus(stage);
                updateTransferNodes(stage);
                progress.setProgressPercent(percent);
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
                    @Override public boolean hasActiveBandSession() {
                        return bandController != null && bandController.hasOpenSession();
                    }
                    @Override public BundledPackages packages() { return packages; }
                    @Override public InstallPackages installPackages() { return installPackages; }
                    @Override public GitHubRelease.Updates updates() { return releaseController.updates(); }
                    @Override public WearableProfile selectedWearable() { return selectedWearable; }
                    @Override public InstallTarget effectiveTarget(WearableProfile profile) { return InstallerActivity.this.effectiveTarget(profile); }
                    @Override public InstallPackages.LocalPackage bandLocalPackage() { return bandPackage; }
                    @Override public String currentBandAddressText() { return address == null ? "" : value(address); }
                    @Override public void clearManualAuthKeyInput() { if (authKey != null) authKey.setText(""); }
                    @Override public void claimDeviceFromLog(WearableLog.DeviceRecord record,
                                                             boolean updateAddress, boolean installAfter) {
                        autoMatchedBannerLabel = "";
                        userOpenedCatalogManually = false;
                        switchWorkspaceTab(WorkspaceTab.WEARABLE, false);
                        bandController.claimLogDevice(record, updateAddress, installAfter);
                    }
                    @Override public void openMiFitness() {
                        launch(HEALTH_PACKAGES, getString(R.string.health_unavailable));
                    }
                    @Override public void setStatus(String message) {
                        InstallerActivity.this.setStatus(message);
                    }
                    @Override public void showShareDiagnosticsAction(Runnable shareAction) {
                        shareDiagnosticsButton.setOnClickListener(view -> shareAction.run());
                        shareDiagnosticsButton.setVisibility(View.VISIBLE);
                        syncBottomDockVisibility();
                    }
                    @Override public void resumeBandInstallAfterLogImported() {
                        switchWorkspaceTab(WorkspaceTab.WEARABLE, false);
                        bandController.prepareBand(false, true);
                    }
                    @Override public void onLogStateUpdated() {
                        if (bandController != null) bandController.refreshButtons();
                    }
                    @Override public int packageLabelRes(InstallTarget target) { return packageLabel(target); }
                    @Override public boolean isWearableTabActive() { return activeTab == WorkspaceTab.WEARABLE; }
                    @Override public InstallerMiuixPrimitives.Palette palette() { return uiKit.palette(); }
                });

        watchController = new WatchInstallController(this, main, runner, new WatchInstallController.Host() {
            @Override public boolean isVisible() { return visible; }
            @Override public boolean isWatchSelected() {
                return activeTab == WorkspaceTab.WEARABLE
                        && !showingCatalog
                        && selectedWearable != null
                        && selectedWearable.isAndroidWatchApk();
            }
            @Override public WearableProfile selectedWearable() { return selectedWearable; }
            @Override public BundledPackages packages() { return packages; }
            @Override public InstallPackages installPackages() { return installPackages; }
            @Override public GitHubRelease.Updates updates() { return releaseController.updates(); }
            @Override public InstallPackages.LocalPackage watchLocalPackage() { return watchPackage; }
            @Override public SharedPreferences deviceSettings() { return InstallerActivity.this.deviceSettings(); }
            @Override public void refreshUpdates() { releaseController.refreshUpdates(); }
            @Override public void setStatus(String message) {
                InstallerActivity.this.setStatus(message);
            }
            @Override public void showWearableInstallComplete(InstallTarget installedTarget,
                                                              String installedVersion, String message) {
                InstallerActivity.this.showWearableInstallComplete(installedTarget, installedVersion, message);
            }
            @Override public void onWatchVersionProbed(String installedVersion) {
                persistWearableInstallStatus(InstallTarget.WATCH, installedVersion);
            }
            @Override public int accentColor() { return uiKit.palette().accent(); }
            @Override public int secondaryColor() { return uiKit.palette().muted(); }
            @Override public void onOperationTimeoutQuarkGuide(QuarkSoftPrompt.TimeoutGuide guide) {
                presentTimeoutQuarkGuide(guide, null);
            }
            @Override public InstallerMiuixPrimitives.Palette palette() { return uiKit.palette(); }
        });

        releaseController = new ReleaseUpdateController(this, main, runner, new ReleaseUpdateController.Host() {
            @Override public boolean isVisible() { return visible; }
            @Override public BundledPackages packages() { return packages; }
            @Override public InstallPackages installPackages() { return installPackages; }
            @Override public SharedPreferences deviceSettings() { return InstallerActivity.this.deviceSettings(); }
            @Override public WearableProfile selectedWearable() { return selectedWearable; }
            @Override public InstallTarget effectiveTarget(WearableProfile profile) { return InstallerActivity.this.effectiveTarget(profile); }
            @Override public String currentBandAddressText() { return address == null ? "" : value(address); }
            @Override public InstallPackages.LocalPackage bandLocalPackage() { return bandPackage; }
            @Override public InstallPackages.LocalPackage watchLocalPackage() { return watchPackage; }
            @Override public WatchInstallController watchController() { return watchController; }
            @Override public void focusPhoneFeedback() {}
            @Override public void setStatus(String message) {
                InstallerActivity.this.setStatus(message);
            }
            @Override public void onPhoneReadinessUpdated(AppUpdate.Installed installedPhone, AppUpdate phoneUpdate) {
                InstallerActivity.this.updateCompanionReadiness(installedPhone, phoneUpdate);
            }
            @Override public int dp(int size) { return uiKit.dp(size); }
            @Override public int accentColor() { return uiKit.palette().accent(); }
            @Override public int secondaryColor() { return uiKit.palette().muted(); }
            @Override public void onQuarkSoftPrompt(QuarkSoftPrompt.Trigger trigger) {
                showQuarkSoftPrompt(trigger);
            }
            @Override public void onOperationTimeoutQuarkGuide(QuarkSoftPrompt.TimeoutGuide guide, String statusMessage) {
                presentTimeoutQuarkGuide(guide, statusMessage);
            }
            @Override public void onTabUpdateBadgesChanged(boolean phoneHasUpdate, boolean wearHasUpdate) {
                if (bottomNavBar != null) {
                    bottomNavBar.setTabBadge(0, phoneHasUpdate);
                    bottomNavBar.setTabBadge(1, wearHasUpdate);
                }
            }
            @Override public void onPhoneInstalled(UpdateChannel.Channel channel, String releaseTag) {
                WearInstallStatusStore.recordPhoneInstall(
                        WearInstallStatusStore.prefsStore(
                                getSharedPreferences(WearInstallStatusStore.PREFS_NAME, MODE_PRIVATE)),
                        channel,
                        releaseTag,
                        System.currentTimeMillis());
            }
            @Override public InstallerUiKit uiKit() { return uiKit; }
            @Override public InstallerMiuixPrimitives.Palette palette() { return uiKit.palette(); }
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
                    @Override public InstallTarget effectiveTarget(WearableProfile profile) { return InstallerActivity.this.effectiveTarget(profile); }
                    @Override public String profileAddress(WearableProfile profile) {
                        return InstallerActivity.this.profileAddress(profile);
                    }
                    @Override public void changeWearable(WearableProfile profile, String mac) {
                        InstallerActivity.this.changeWearable(profile, mac);
                    }
                    @Override public void switchCurrentProfileToLite() {
                        InstallerActivity.this.setBandVariant(InstallTarget.BAND_LITE);
                    }
                    @Override public void restoreCurrentProfileToFull() {
                        InstallerActivity.this.setBandVariant(InstallTarget.BAND);
                    }
                    @Override public void openWearableCatalog() {
                        InstallerActivity.this.openDeviceCatalogForSwitch();
                    }
                    @Override public void showWatchSettingsAndNotice() {
                        switchWorkspaceTab(WorkspaceTab.WEARABLE, false);
                        showWatchNoticeForSelectedProfile();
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
                    @Override public void openMiFitness() {
                        launch(HEALTH_PACKAGES, getString(R.string.health_unavailable));
                    }
                    @Override public void showWearableInstallComplete(InstallTarget installedTarget,
                                                                      String installedVersion, String message) {
                        InstallerActivity.this.showWearableInstallComplete(installedTarget, installedVersion, message);
                    }
                    @Override public void onWearablePackageSent(InstallTarget installedTarget, String installedVersion) {
                        persistWearableInstallStatus(installedTarget, installedVersion);
                    }
                    @Override public void setStatus(String message) {
                        InstallerActivity.this.setStatus(message);
                    }
                    @Override public int packageLabelRes(InstallTarget target) { return packageLabel(target); }
                    @Override public int accentColor() { return uiKit.palette().accent(); }
                    @Override public int secondaryColor() { return uiKit.palette().muted(); }
                    @Override public void openBandAdvancedTools() {
                        InstallerActivity.this.openBandAdvancedToolsSheet();
                    }
                    @Override public void onOperationTimeoutQuarkGuide(QuarkSoftPrompt.TimeoutGuide guide) {
                        presentTimeoutQuarkGuide(guide, null);
                    }
                    @Override public InstallerMiuixPrimitives.Palette palette() { return uiKit.palette(); }
                });
    }

    private void createScreen() {
        rootFrame = new FrameLayout(this);
        rootFrame.setClipChildren(false);
        rootFrame.setClipToPadding(false);
        rootFrame.setFocusableInTouchMode(true);
        uiKit.bind(rootFrame, (v, p) -> v.setBackgroundColor(p.bg()));

        // Dedicated sceneLayer holds Aurora backdrop + 2-tab horizontal swipe deck (sibling of top/bottom
        // glass chrome hosts, matching MainActivity / LedgerScreen / BrandCenterUi for zero-recursion blur).
        sceneLayer = new FrameLayout(this);
        uiKit.bind(sceneLayer, (v, p) -> {
            if (p.glassEnabled()) {
                v.setBackground(InstallerMiuixPrimitives.auroraBackdrop(p.day()));
            } else {
                v.setBackgroundColor(p.bg());
            }
        });

        phoneScroll = new ScrollView(this);
        phoneScroll.setFillViewport(true);
        phoneScroll.setClipToPadding(false);
        phoneScroll.setVerticalScrollBarEnabled(false);

        phonePageContent = uiKit.column();
        phonePageContent.setPadding(dp(16), dp(10), dp(16), dp(24));
        phoneScroll.addView(phonePageContent, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        wearScroll = new ScrollView(this);
        wearScroll.setFillViewport(true);
        wearScroll.setClipToPadding(false);
        wearScroll.setVerticalScrollBarEnabled(false);
        wearScroll.setVisibility(View.GONE);

        wearPageContent = uiKit.column();
        wearPageContent.setPadding(dp(16), dp(10), dp(16), dp(24));
        wearScroll.addView(wearPageContent, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tabDeck = new InstallerTwoTabDeck(
                this,
                phoneScroll,
                wearScroll,
                this::onTabDeckPositionChanged,
                this::onUserSwipedToWorkspaceTab);
        sceneLayer.addView(tabDeck, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        rootFrame.addView(sceneLayer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Pinned Collapsing Frosted-Glass Top Bar (Title + Readiness Pill + Theme Button + optional self-update)
        LinearLayout selfUpdatePanel = uiKit.tonalBanner(InstallerUiKit.PillTone.ACCENT, true);
        TextView selfUpdateText = uiKit.accentText("", 13.5f, true);
        uiKit.add(selfUpdatePanel, selfUpdateText, 0);
        selfUpdatePanel.setOnClickListener(view -> releaseController.updateInstaller(REQUEST_SELF_INSTALL_PERMISSION));
        selfUpdatePanel.setVisibility(View.GONE);
        TextView updateSource = createPinnedTopGlassBar(selfUpdatePanel);

        LinearLayout releaseNotesPanel = uiKit.outerCard();
        TextView releaseNotesTitle = uiKit.accentText("", 14f, true);
        uiKit.add(releaseNotesPanel, releaseNotesTitle, 0);
        TextView releaseNotesBody = uiKit.mutedText("", 13f);
        releaseNotesBody.setMaxLines(5);
        releaseNotesBody.setEllipsize(TextUtils.TruncateAt.END);
        uiKit.add(releaseNotesPanel, releaseNotesBody, 5);
        TextView releaseNotesMore = uiKit.accentText(getString(R.string.release_notes_more), 12.5f, true);
        uiKit.add(releaseNotesPanel, releaseNotesMore, 6);
        releaseNotesPanel.setClickable(true);
        releaseNotesPanel.setFocusable(true);
        HandheldMotion.attachSpringPress(releaseNotesPanel);
        releaseNotesPanel.setOnClickListener(view -> releaseController.showReleaseNotesDialog());
        releaseNotesPanel.setVisibility(View.GONE);
        uiKit.add(phonePageContent, releaseNotesPanel, 6);

        // Two distinct workspace pages inside the 1:1 swipe deck: Phone App vs Wearable Setup
        phoneWorkspace = uiKit.column();
        wearWorkspace = uiKit.column();
        phonePanel = uiKit.outerCard();
        wearPanel = uiKit.column();
        wearEmpty = uiKit.outerCard();
        bandPanel = uiKit.outerCard();
        watchPanel = uiKit.outerCard();

        uiKit.add(phoneWorkspace, phonePanel, 0);
        uiKit.add(wearWorkspace, wearPanel, 0);
        uiKit.add(wearPanel, wearEmpty, 0);
        uiKit.add(wearPanel, bandPanel, 0);
        uiKit.add(wearPanel, watchPanel, 0);

        uiKit.add(phonePageContent, phoneWorkspace, 8);
        uiKit.add(wearPageContent, wearWorkspace, 8);

        // Fixed Bottom Frosted-Glass Status & Recovery Dock (floats above bottomNavBar when active)
        BandDockRefs dockRefs = createFixedBottomStatusDock();
        // Floating HyperOS Liquid-Glass 2-Tab Bottom Navigation Bar (手机 · 穿戴)
        createFloatingBottomNavBar();

        PhoneViews phoneViews = createPhoneControls();
        TextView wearCatalogBadge = createWearPicker();
        BandViews bandViews = createBandControls(
                dockRefs.astroBoxPanel(),
                dockRefs.astroGuide(),
                dockRefs.copyTroubleshooting(),
                dockRefs.retryBand(),
                dockRefs.rescanBand(),
                dockRefs.bandBluetoothSettings());
        WatchViews watchViews = createWatchControls();

        createQuarkSoftFooter(phonePageContent, wearPageContent);

        setContentView(rootFrame);
        InstallerMiuixPrimitives.applySystemBarAppearance(this, uiKit.palette());
        applyInsetsAndDynamicPadding();
        updateScrollViewportPadding();
        attachCollapsingHeaderScroll();

        releaseController.bindViews(updateSource, selfUpdatePanel, selfUpdateText,
                releaseNotesPanel, releaseNotesTitle, releaseNotesBody,
                phoneViews.sectionBadge(),
                List.of(wearCatalogBadge, bandViews.sectionBadge(), watchViews.sectionBadge()),
                phoneViews.phoneVersion(), phoneViews.phoneUpdate(),
                phoneViews.installPhoneButton(), phoneViews.openPhoneButton(),
                bandViews.bandUpdate(), bandViews.resetBandPackage(),
                watchViews.watchUpdate(), watchViews.resetWatchPackage());

        uiKit.addPaletteListener(p -> {
            if (headerThemeButton != null) {
                headerThemeButton.setText(InstallerUiKit.themeModeGlyph(uiKit.themeMode(), p.day()));
            }
            if (releaseController != null) releaseController.refreshUpdates();
            if (bandController != null) bandController.refreshButtons();
            if (watchController != null && selectedWearable != null && selectedWearable.isAndroidWatchApk()) {
                watchController.applySelectedProfile();
            }
        });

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
        } else if (selectedWearable != null && selectedWearable.isAndroidWatchApk()) {
            watchController.applySelectedProfile();
        }
        refreshWearableSection();
        if (packages == null) {
            switchWorkspaceTab(WorkspaceTab.PHONE, false);
            setStatus(getString(R.string.asset_error));
        }
        releaseController.refreshUpdates();
        syncWorkspaceTabVisibility(false);
        rootFrame.requestFocus();
    }

    private TextView createPinnedTopGlassBar(LinearLayout selfUpdatePanel) {
        topGlassHost = new AnchoredGlassBarHost(this);
        topBlurView = new BackdropBlurView(this, dp(20), 0f);
        topBlurView.setSourceView(sceneLayer);
        topGlassHost.addView(topBlurView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View glassTintOverlay = new View(this);
        topGlassHost.addView(glassTintOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View bottomHairline = new View(this);
        FrameLayout.LayoutParams hairlineLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(uiKit.dpF(0.7f))));
        hairlineLp.gravity = Gravity.BOTTOM;
        topGlassHost.addView(bottomHairline, hairlineLp);

        uiKit.bind(glassTintOverlay, (v, p) -> {
            topBlurView.setBlurEnabled(p.glassEnabled());
            topBlurView.setFallbackBaseColor(p.bg());
            v.setBackgroundColor(InstallerMiuixPrimitives.glassChromeFill(
                    p.day(), p.glassEnabled(), topBlurView.isLiveBlurActive()));
            bottomHairline.setBackgroundColor(InstallerMiuixPrimitives.headerHairlineDividerColor(p.day()));
        });

        topHeaderContent = uiKit.column();
        topHeaderContent.setPadding(dp(16), dp(10), dp(16), dp(10));

        LinearLayout titleRow = uiKit.row();
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_installer);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        icon.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                int w = view.getWidth();
                int h = view.getHeight();
                if (w <= 0 || h <= 0) {
                    outline.setRect(0, 0, 0, 0);
                    return;
                }
                float cr = SquircleDrawable.clampedCornerRadius(w, h, dp(10));
                outline.setRoundRect(0, 0, w, h, cr);
            }
        });
        icon.setClipToOutline(true);
        titleRow.addView(icon, new LinearLayout.LayoutParams(dp(36), dp(36)));

        LinearLayout headingCol = uiKit.column();
        LinearLayout.LayoutParams headingLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        headingLp.setMarginStart(dp(10));
        headingLp.setMarginEnd(dp(8));
        headerTitleView = uiKit.heading(R.string.app_name, 20.5f);
        headerTitleView.setPivotX(0f);
        headerTitleView.setPivotY(dp(12));
        headingCol.addView(headerTitleView);

        TextView updateSource = uiKit.mutedText(getString(R.string.source_summary), 11.5f);
        updateSource.setSingleLine(true);
        updateSource.setEllipsize(TextUtils.TruncateAt.END);
        updateSource.setOnClickListener(v -> releaseController.showAllReleaseNotesDialog());
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(2);
        headingCol.addView(updateSource, subLp);
        titleRow.addView(headingCol, headingLp);

        headerReadinessPill = uiKit.pillBadge(getString(R.string.header_readiness_missing), InstallerUiKit.PillTone.WARNING);
        headerReadinessPill.setClickable(true);
        headerReadinessPill.setFocusable(true);
        HandheldMotion.attachSpringPress(headerReadinessPill);
        headerReadinessPill.setOnClickListener(v -> switchWorkspaceTab(WorkspaceTab.PHONE, true));
        titleRow.addView(headerReadinessPill, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        headerThemeButton = uiKit.headerCircleButton(
                InstallerUiKit.themeModeGlyph(uiKit.themeMode(), uiKit.palette().day()),
                getString(R.string.theme_mode_toggle_desc),
                () -> {
                    InstallerMiuixPrimitives.ThemeMode next = uiKit.cycleThemeMode();
                    int modeLabelRes = switch (next) {
                        case DAY -> R.string.theme_label_day;
                        case NIGHT -> R.string.theme_label_night;
                        default -> R.string.theme_label_system;
                    };
                    if (!runner.isBusy()) {
                        setStatus(getString(R.string.theme_switched_status, getString(modeLabelRes)));
                    }
                });
        LinearLayout.LayoutParams themeLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        themeLp.setMarginStart(dp(8));
        titleRow.addView(headerThemeButton, themeLp);
        topHeaderContent.addView(titleRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (selfUpdatePanel != null) {
            uiKit.add(topHeaderContent, selfUpdatePanel, 8);
        }

        topGlassHost.addView(topHeaderContent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        topGlassHost.setAnchorContentView(topHeaderContent);

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.gravity = Gravity.TOP;
        rootFrame.addView(topGlassHost, topLp);
        topGlassHost.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if ((b - t) != (ob - ot)) {
                updateScrollViewportPadding();
            }
        });
        return updateSource;
    }

    private record BandDockRefs(LinearLayout astroBoxPanel, TextView astroGuide,
                                Button copyTroubleshooting, Button retryBand,
                                Button rescanBand, Button bandBluetoothSettings) {}

    private BandDockRefs createFixedBottomStatusDock() {
        bottomDockHost = new AnchoredGlassBarHost(this);
        bottomBlurView = new BackdropBlurView(this, dp(20), dp(22));
        bottomBlurView.setSourceView(sceneLayer);
        bottomDockHost.addView(bottomBlurView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View dockSurfaceOverlay = new View(this);
        bottomDockHost.addView(dockSurfaceOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        uiKit.bind(dockSurfaceOverlay, (v, p) -> {
            bottomBlurView.setBlurEnabled(p.glassEnabled());
            bottomBlurView.setFallbackBaseColor(p.bg());
            int fill = p.day()
                    ? (bottomBlurView.isLiveBlurActive() ? 0xCCFFFFFF : 0xF5FFFFFF)
                    : (bottomBlurView.isLiveBlurActive() ? 0xBF152036 : 0xF2161E31);
            int stroke = InstallerMiuixPrimitives.glassChromeStroke(p.day(), p.glassEnabled());
            float strokePx = stroke == 0 ? 0f : Math.max(1f, uiKit.dpF(0.7f));
            v.setBackground(new SquircleDrawable(fill, stroke, dp(22), strokePx));
        });

        feedback = uiKit.column();
        feedback.setPadding(dp(15), dp(13), dp(15), dp(13));

        progress = new InstallerUiKit.HyperProgressBar(this);
        progress.setVisibility(View.GONE);
        uiKit.bind(progress, (v, p) -> ((InstallerUiKit.HyperProgressBar) v).setColors(p.tile(), p.accent()));
        LinearLayout.LayoutParams progLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
        feedback.addView(progress, progLp);

        transferNodesView = uiKit.accentText("", 12f, true);
        transferNodesView.setVisibility(View.GONE);
        uiKit.add(feedback, transferNodesView, 6);

        statusRow = uiKit.row();
        statusRow.setVisibility(View.GONE);
        status = uiKit.inkText("", 13.8f, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusRow.addView(status, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        dismissStatusButton = uiKit.mutedText("✕", 14f);
        dismissStatusButton.setGravity(Gravity.CENTER);
        dismissStatusButton.setContentDescription(getString(android.R.string.cancel));
        dismissStatusButton.setClickable(true);
        dismissStatusButton.setFocusable(true);
        HandheldMotion.attachSpringPress(dismissStatusButton);
        dismissStatusButton.setOnClickListener(v -> {
            if (runner != null && !runner.isBusy()) {
                setStatus("");
            }
        });
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(dp(28), dp(28));
        closeLp.setMarginStart(dp(6));
        statusRow.addView(dismissStatusButton, closeLp);
        uiKit.add(feedback, statusRow, 4);

        cancel = uiKit.tonalButton(R.string.stop, false, () -> runner.stopCurrent(false));
        cancel.setVisibility(View.GONE);
        uiKit.add(feedback, cancel, 8);

        shareDiagnosticsButton = uiKit.primaryButton(R.string.band_share_diagnostics, () -> {});
        shareDiagnosticsButton.setVisibility(View.GONE);
        uiKit.add(feedback, shareDiagnosticsButton, 8);

        quarkFallbackButton = uiKit.primaryButton(R.string.quark_timeout_dock_action, this::openQuarkDirectFallback);
        quarkFallbackButton.setVisibility(View.GONE);
        uiKit.add(feedback, quarkFallbackButton, 8);

        bandRecovery = uiKit.column();
        LinearLayout recoveryActions = uiKit.row();
        Button retryBand = uiKit.tonalButton(R.string.band_retry, true, () -> {});
        Button rescanBand = uiKit.secondaryButton(R.string.band_nearby, () -> {});
        uiKit.addEqualButton(recoveryActions, retryBand);
        uiKit.addEqualButton(recoveryActions, rescanBand);
        uiKit.add(bandRecovery, recoveryActions, 0);

        LinearLayout astroBoxPanel = uiKit.column();
        astroBoxPanel.setVisibility(View.GONE);
        TextView astroGuide = uiKit.mutedText(getString(R.string.reject_astrobox_guide), 12.5f);
        astroGuide.setPadding(dp(11), dp(9), dp(11), dp(9));
        uiKit.bind(astroGuide, (v, p) -> v.setBackground(
                new SquircleDrawable(p.tile(), 0, dp(13), 0f)));
        uiKit.add(astroBoxPanel, astroGuide, 8);
        Button copyTroubleshooting = uiKit.tonalButton(R.string.reject_copy_summary, true, () -> {});
        uiKit.add(astroBoxPanel, copyTroubleshooting, 6);
        uiKit.add(bandRecovery, astroBoxPanel, 0);

        Button bandBluetoothSettings = uiKit.secondaryButton(
                R.string.band_open_bluetooth_settings, bandController::openBluetoothSettings);
        bandBluetoothSettings.setVisibility(View.GONE);
        uiKit.add(bandRecovery, bandBluetoothSettings, 6);
        uiKit.add(bandRecovery, uiKit.secondaryButton(R.string.band_export_diagnostics, () ->
                diagnosticsController.chooseDiagnosticsDestination(REQUEST_EXPORT_DIAGNOSTICS)), 6);
        bandRecovery.setVisibility(View.GONE);
        uiKit.add(feedback, bandRecovery, 8);

        bottomDockHost.addView(feedback, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bottomDockHost.setAnchorContentView(feedback);
        bottomDockHost.setVisibility(View.GONE);

        FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dockLp.gravity = Gravity.BOTTOM;
        dockLp.leftMargin = dp(16);
        dockLp.rightMargin = dp(16);
        dockLp.bottomMargin = dp(76);
        rootFrame.addView(bottomDockHost, dockLp);
        bottomDockHost.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if ((b - t) != (ob - ot)) {
                updateScrollViewportPadding();
            }
        });
        return new BandDockRefs(astroBoxPanel, astroGuide, copyTroubleshooting,
                retryBand, rescanBand, bandBluetoothSettings);
    }

    private void createFloatingBottomNavBar() {
        bottomNavBar = new InstallerBottomNavBar(
                this,
                uiKit,
                getString(R.string.bottom_nav_phone),
                getString(R.string.bottom_nav_wearable),
                getString(R.string.nav_tab_phone),
                getString(R.string.nav_tab_wearable),
                tab -> switchWorkspaceTab(tab, true, true),
                this::onNavBarScrubPositionChanged,
                this::onNavBarScrubSettled);
        bottomNavBar.setBackdropBlurSource(sceneLayer);
        bottomNavBar.setOnHideFractionChangedListener(fraction -> syncBottomDockScrollOffset());
        navScrollHideTracker = BottomNavScrollHideTracker.forDensity(
                getResources().getDisplayMetrics().density);
        FrameLayout.LayoutParams navLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(58), Gravity.BOTTOM);
        navLp.leftMargin = dp(18);
        navLp.rightMargin = dp(18);
        navLp.bottomMargin = dp(10);
        rootFrame.addView(bottomNavBar, navLp);
    }

    private void attachCollapsingHeaderScroll() {
        if (phoneScroll != null) {
            phoneScroll.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
                onWorkspaceVerticalScroll(WorkspaceTab.PHONE, phoneScroll, scrollY);
                syncCollapsingHeaderAndGlass();
            });
        }
        if (wearScroll != null) {
            wearScroll.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
                onWorkspaceVerticalScroll(WorkspaceTab.WEARABLE, wearScroll, scrollY);
                syncCollapsingHeaderAndGlass();
            });
        }
    }

    private ScrollView activeWorkspaceScroller() {
        return activeTab == WorkspaceTab.WEARABLE ? wearScroll : phoneScroll;
    }

    private int resolveBottomNavHideTranslationPx() {
        if (bottomNavBar == null) return 0;
        int bottomMargin = dp(10);
        if (bottomNavBar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams mlp) {
            bottomMargin = Math.max(0, mlp.bottomMargin);
        }
        return BottomNavScrollHideTracker.computeFullHideTranslationPx(
                bottomNavBar.getHeight(), dp(58), bottomMargin, dp(16));
    }

    private boolean isTouchExplorationActive() {
        AccessibilityManager am = (AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
        return am != null && am.isEnabled() && am.isTouchExplorationEnabled();
    }

    private boolean isImeOpen() {
        return imeBottom > insetBottom + dp(44);
    }

    private void syncBottomDockScrollOffset() {
        if (bottomDockHost == null) return;
        if (isImeOpen() || bottomNavBar == null || bottomNavBar.getVisibility() != View.VISIBLE) {
            bottomDockHost.setTranslationY(0f);
            return;
        }
        float hideFraction = bottomNavBar.hideFraction();
        bottomDockHost.setTranslationY(hideFraction * dp(66));
        if (bottomBlurView != null
                && bottomDockHost.getVisibility() == View.VISIBLE
                && bottomBlurView.isLiveBlurActive()) {
            bottomBlurView.invalidate();
        }
    }

    private void onWorkspaceVerticalScroll(
            WorkspaceTab sourceTab, ScrollView scroller, int scrollY) {
        if (navScrollHideTracker == null || bottomNavBar == null) return;
        if (sourceTab != activeTab) return;
        boolean deckSwiping = tabDeck != null
                && Math.abs(tabDeck.currentPosition() - InstallerTwoTabDeck.tabIndex(activeTab)) > 0.02f;
        boolean suppress = isImeOpen()
                || deckSwiping
                || bottomNavBar.isUserInteracting()
                || isTouchExplorationActive();
        int maxRange = BottomNavScrollHideTracker.computeMaxScrollRangePx(scroller);
        boolean shouldHide = navScrollHideTracker.onScroll(scrollY, maxRange, suppress);
        bottomNavBar.setScrollHidden(shouldHide, true, resolveBottomNavHideTranslationPx());
    }

    private void revealBottomNavBar(boolean animate) {
        if (navScrollHideTracker != null) {
            navScrollHideTracker.reveal();
            ScrollView activeScroller = activeWorkspaceScroller();
            if (activeScroller != null) {
                navScrollHideTracker.reanchor(
                        activeScroller.getScrollY(),
                        BottomNavScrollHideTracker.computeMaxScrollRangePx(activeScroller));
            }
        }
        if (bottomNavBar != null) {
            bottomNavBar.setScrollHidden(
                    false,
                    animate && !isImeOpen(),
                    resolveBottomNavHideTranslationPx());
        }
        syncBottomDockScrollOffset();
    }

    private void syncCollapsingHeaderAndGlass() {
        int pY = phoneScroll != null ? phoneScroll.getScrollY() : 0;
        int wY = wearScroll != null ? wearScroll.getScrollY() : 0;
        float pos = tabDeck != null ? tabDeck.currentPosition() : InstallerTwoTabDeck.tabIndex(activeTab);
        int effectiveScrollY = InstallerMiuixPrimitives.interpolateScrollY(pY, wY, pos);
        float fraction = HandheldMotion.headerCollapseFraction(effectiveScrollY, dp(56));
        float scale = HandheldMotion.headerTitleScale(fraction);
        if (headerTitleView != null) {
            headerTitleView.setScaleX(scale);
            headerTitleView.setScaleY(scale);
        }
        invalidateGlassChrome();
    }

    private void invalidateGlassChrome() {
        if (topBlurView != null && topBlurView.isLiveBlurActive()) {
            topBlurView.invalidate();
        }
        if (bottomBlurView != null && bottomDockHost != null
                && bottomDockHost.getVisibility() == View.VISIBLE
                && bottomBlurView.isLiveBlurActive()) {
            bottomBlurView.invalidate();
        }
        if (bottomNavBar != null) {
            bottomNavBar.invalidateBackdropBlur();
        }
    }

    private void onTabDeckPositionChanged(float position) {
        if (bottomNavBar != null) {
            bottomNavBar.setScrollPosition(position);
            if (bottomNavBar.isScrollHidden()
                    && Math.abs(position - InstallerTwoTabDeck.tabIndex(activeTab)) > 0.04f) {
                revealBottomNavBar(true);
            }
        }
        syncCollapsingHeaderAndGlass();
    }

    private void onNavBarScrubPositionChanged(float lensPosition) {
        if (tabDeck != null) {
            tabDeck.syncFromNavigationBarScrub(lensPosition);
        }
        WorkspaceTab nearest = InstallerTwoTabDeck.tabAt(
                Math.round(InstallerTwoTabDeck.clampDeckPosition(lensPosition)));
        if (activeTab != nearest) {
            activeTab = nearest;
        }
        userManuallySwitchedTab = true;
        initialAutoTabApplied = true;
    }

    private void onNavBarScrubSettled(WorkspaceTab settledTab) {
        WorkspaceTab target = settledTab == null ? WorkspaceTab.PHONE : settledTab;
        if (tabDeck != null) {
            tabDeck.setTab(target, false);
        }
        onUserSwipedToWorkspaceTab(target);
    }

    private void clearTransientDockStatusOnTabSwitch() {
        if (runner != null && runner.isBusy()) return;
        boolean hasRecovery = bandRecovery != null && bandRecovery.getVisibility() == View.VISIBLE;
        boolean hasShare = shareDiagnosticsButton != null && shareDiagnosticsButton.getVisibility() == View.VISIBLE;
        boolean hasQuarkFallback = quarkFallbackButton != null && quarkFallbackButton.getVisibility() == View.VISIBLE;
        if (!hasRecovery && !hasShare && !hasQuarkFallback && status != null && !TextUtils.isEmpty(status.getText())) {
            setStatus("");
        }
    }

    private void onUserSwipedToWorkspaceTab(WorkspaceTab settledTab) {
        WorkspaceTab target = settledTab == null ? WorkspaceTab.PHONE : settledTab;
        boolean changed = activeTab != target;
        userManuallySwitchedTab = true;
        initialAutoTabApplied = true;
        activeTab = target;
        if (changed) {
            clearTransientDockStatusOnTabSwitch();
        }
        if (bottomNavBar != null) {
            bottomNavBar.setSelectedTab(target);
        }
        revealBottomNavBar(true);
        syncActiveWorkspaceSideEffects();
        syncCollapsingHeaderAndGlass();
    }

    private void switchWorkspaceTab(WorkspaceTab tab, boolean fromUser) {
        switchWorkspaceTab(tab, fromUser, fromUser);
    }

    private void switchWorkspaceTab(WorkspaceTab tab, boolean fromUser, boolean animate) {
        if (tab == null) return;
        boolean changed = activeTab != tab;
        if (fromUser) {
            userManuallySwitchedTab = true;
            initialAutoTabApplied = true;
            if (changed) {
                clearTransientDockStatusOnTabSwitch();
            }
        }
        activeTab = tab;
        syncWorkspaceTabVisibility(animate);
        syncActiveWorkspaceSideEffects();
    }

    private void syncActiveWorkspaceSideEffects() {
        boolean watchActive = activeTab == WorkspaceTab.WEARABLE
                && !showingCatalog
                && selectedWearable != null
                && selectedWearable.isAndroidWatchApk();
        if (watchActive && visible) {
            watchController.startDiscovery();
            watchController.probeWatch(false);
        } else {
            watchController.stopDiscovery();
            if (activeTab == WorkspaceTab.WEARABLE && visible) {
                diagnosticsController.checkLatestLogFolderOnResume();
            }
        }
    }

    private void syncWorkspaceTabVisibility(boolean animate) {
        if (bottomNavBar != null) {
            bottomNavBar.setSelectedTab(activeTab);
        }
        boolean shouldAnimate = animate && screenInitializationComplete && visible;
        if (tabDeck != null) {
            tabDeck.setTab(activeTab, shouldAnimate);
        }
        revealBottomNavBar(shouldAnimate);
        syncCollapsingHeaderAndGlass();
    }

    private void syncBottomDockVisibility() {
        if (bottomDockHost == null) return;
        boolean busy = runner != null && runner.isBusy();
        if (dismissStatusButton != null) {
            dismissStatusButton.setVisibility(busy ? View.GONE : View.VISIBLE);
        }
        boolean hasStatus = statusRow != null && statusRow.getVisibility() == View.VISIBLE
                && status != null && !TextUtils.isEmpty(status.getText());
        boolean hasRecovery = bandRecovery != null && bandRecovery.getVisibility() == View.VISIBLE;
        boolean hasShare = shareDiagnosticsButton != null && shareDiagnosticsButton.getVisibility() == View.VISIBLE;
        boolean hasQuarkFallback = quarkFallbackButton != null && quarkFallbackButton.getVisibility() == View.VISIBLE;
        int nextVis = (busy || hasStatus || hasRecovery || hasShare || hasQuarkFallback) ? View.VISIBLE : View.GONE;
        if (bottomDockHost.getVisibility() != nextVis) {
            bottomDockHost.setVisibility(nextVis);
            updateScrollViewportPadding();
        }
    }

    private void updateTransferNodes(String stage) {
        if (transferNodesView == null) return;
        boolean bandActive = activeTab == WorkspaceTab.WEARABLE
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

    private record PhoneViews(TextView sectionBadge, TextView phoneVersion, TextView phoneUpdate,
                              Button installPhoneButton, Button openPhoneButton) {}

    private record BandViews(TextView sectionBadge, TextView bandUpdate, Button resetBandPackage) {}

    private record WatchViews(TextView sectionBadge, TextView watchUpdate, Button resetWatchPackage) {}

    private TextView sectionBadge(int labelRes) {
        TextView view = uiKit.mutedText(getString(labelRes), 12f);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private PhoneViews createPhoneControls() {
        LinearLayout topRow = uiKit.row();
        TextView phoneBadge = sectionBadge(R.string.target_phone);
        topRow.addView(phoneBadge, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        topRow.addView(uiKit.pillBadge(getString(R.string.phone_standalone_badge), InstallerUiKit.PillTone.ACCENT));
        uiKit.add(phonePanel, topRow, 0);

        uiKit.add(phonePanel, uiKit.heading(R.string.phone_product, 22.5f), 4);

        LinearLayout statusTile = uiKit.insetTile();
        TextView phoneVersion = uiKit.accentText("", 14.5f, true);
        uiKit.add(statusTile, phoneVersion, 0);
        phoneCompanionHint = uiKit.accentText("", 13f, false);
        phoneCompanionHint.setVisibility(View.GONE);
        uiKit.add(statusTile, phoneCompanionHint, 3);
        TextView phoneUpdate = uiKit.mutedText("", 13.5f);
        uiKit.add(statusTile, phoneUpdate, 4);
        uiKit.add(phonePanel, statusTile, 10);

        Button installPhoneButton = uiKit.primaryButton(R.string.install_or_update,
                () -> releaseController.installPhone(REQUEST_INSTALL_PERMISSION));
        installPhoneButton.setEnabled(packages != null);
        uiKit.add(phonePanel, installPhoneButton, 12);

        Button openPhoneButton = uiKit.secondaryButton(R.string.open_companion,
                () -> launch(new String[]{InstallTarget.PHONE.packageName}, "请先安装口袋车控。"));
        uiKit.add(phonePanel, openPhoneButton, 8);

        uiKit.add(phonePanel, uiKit.mutedText(getString(R.string.phone_guide), 13.5f), 12);

        Button relayToWearable = uiKit.tonalButton(R.string.phone_relay_to_wearable, true,
                () -> switchWorkspaceTab(WorkspaceTab.WEARABLE, true));
        uiKit.add(phonePanel, relayToWearable, 12);

        return new PhoneViews(phoneBadge, phoneVersion, phoneUpdate, installPhoneButton, openPhoneButton);
    }

    private TextView createWearPicker() {
        TextView wearBadge = sectionBadge(R.string.target_wearable);
        uiKit.add(wearEmpty, wearBadge, 0);
        catalogViews = WearableCatalog.build(this, uiKit, wearEmpty, new WearableCatalog.Host() {
            @Override public WearableProfile currentSelectedWearable() {
                return showingCatalog ? catalogPreviousWearable : selectedWearable;
            }
            @Override public InstallTarget effectiveTarget(WearableProfile profile) {
                return InstallerActivity.this.effectiveTarget(profile);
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
                userOpenedCatalogManually = false;
                autoMatchedBannerLabel = "";
                changeWearable(profile, profile.target.isRpk() && !endpointDetail.isEmpty() ? endpointDetail : null);
            }
            @Override public void onClaimFromLog() {
                diagnosticsController.promptOrReadLogForClaim(false, REQUEST_LOG_FOLDER, REQUEST_LOG_ZIP);
            }
            @Override public void onPickPairedBluetooth() {
                autoMatchedBannerLabel = "";
                withBluetooth(false, () -> bandController.pickBand(false));
            }
            @Override public void onSearchNearbyBluetooth() {
                autoMatchedBannerLabel = "";
                withBluetooth(true, () -> bandController.searchBand(false));
            }
            @Override public void onSelectCatalogProfile(WearableProfile profile) {
                showingCatalog = false;
                catalogPreviousWearable = null;
                userOpenedCatalogManually = false;
                autoMatchedBannerLabel = "";
                changeWearable(profile, null);
            }
            @Override public void onRequestAutoDetectPermission() {
                withBluetooth(false, InstallerActivity.this::handleInteractiveBluetoothAutoDetect);
            }
            @Override public void onSelectAutoDetectedCandidate(InstallerAutoDetector.MatchedCandidate candidate) {
                if (candidate == null) return;
                applyDetectedCandidate(
                        candidate,
                        InstallerAutoDetector.formatBluetoothAutoMatchBanner(
                                candidate.displayLabel(getString(candidate.profile().label))),
                        true,
                        true);
            }
            @Override public void onAutoDetectTriagePrimaryAction(InstallerAutoDetector.TriageNotice notice) {
                if (notice != null
                        && isPhoneCompanionInstalled()
                        && (notice.kind() == InstallerAutoDetector.TriageKind.BLUEOS_NO_INSTALLER_NEEDED
                        || notice.kind() == InstallerAutoDetector.TriageKind.ZEPP_USE_ZEPP_APP
                        || notice.kind() == InstallerAutoDetector.TriageKind.HUAWEI_LITE_USE_HEALTH_HAP
                        || notice.kind() == InstallerAutoDetector.TriageKind.HUAWEI_STAGE_USE_HDC_HAP)) {
                    launch(new String[]{InstallTarget.PHONE.packageName}, "请先安装口袋车控。");
                    return;
                }
                switchWorkspaceTab(WorkspaceTab.PHONE, true);
            }
            @Override public boolean isPhoneCompanionInstalled() {
                return PhoneInstall.installedVersion(InstallerActivity.this) != null;
            }
        });
        return wearBadge;
    }

    private BandViews createBandControls(LinearLayout astroBoxPanel, TextView astroGuide, Button copyTroubleshooting,
                                         Button retryBand, Button rescanBand, Button bandBluetoothSettings) {
        TextView bandBadge = sectionBadge(R.string.target_wearable);
        uiKit.add(bandPanel, bandBadge, 0);
        TextView bandTitle = uiKit.heading(R.string.manual_full, 22f);
        uiKit.add(bandPanel, wearableHeading(bandTitle), 4);

        bandAutoMatchBanner = uiKit.tonalBanner(InstallerUiKit.PillTone.ACCENT, true);
        bandAutoMatchText = uiKit.accentText("", 12.8f, true);
        uiKit.add(bandAutoMatchBanner, bandAutoMatchText, 0);
        bandAutoMatchBanner.setOnClickListener(v -> openDeviceCatalogForSwitch());
        bandAutoMatchBanner.setVisibility(View.GONE);
        uiKit.add(bandPanel, bandAutoMatchBanner, 8);

        LinearLayout productRow = uiKit.row();
        TextView bandProduct = uiKit.mutedText("", 13.5f);
        productRow.addView(bandProduct, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bandVariantSwitchButton = uiKit.compactPillButton(
                getString(R.string.variant_pill_to_lite), true, this::toggleBandVariant);
        LinearLayout.LayoutParams varLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        varLp.setMarginStart(dp(8));
        productRow.addView(bandVariantSwitchButton, varLp);
        uiKit.add(bandPanel, productRow, 4);

        InstallerUiKit.WizardStepperView wizardStepper = uiKit.new WizardStepperView(
                this,
                getString(R.string.wizard_step_1),
                getString(R.string.wizard_step_2),
                getString(R.string.wizard_step_3),
                getString(R.string.wizard_step_4));
        uiKit.add(bandPanel, wizardStepper, 10);

        LinearLayout deviceStatusTile = uiKit.insetTile();
        TextView bandDevice = uiKit.mutedText("", 14f);
        uiKit.add(deviceStatusTile, bandDevice, 0);
        TextView bandUpdate = uiKit.mutedText("", 13.5f);
        uiKit.add(deviceStatusTile, bandUpdate, 4);
        Button resetBandPackage = uiKit.tonalButton(R.string.reset_local_package, true, () -> clearLocalPackage(true));
        resetBandPackage.setVisibility(View.GONE);
        uiKit.add(deviceStatusTile, resetBandPackage, 8);
        uiKit.add(bandPanel, deviceStatusTile, 10);

        LinearLayout wizardKeyBox = uiKit.tonalBanner(InstallerUiKit.PillTone.WARNING, false);
        uiKit.add(wizardKeyBox, uiKit.inkText(getString(R.string.wizard_step2_need_key), 13f, false), 0);
        Button importKeyQuick = uiKit.tonalButton(R.string.wizard_step2_action, true,
                () -> diagnosticsController.promptOrReadLogForClaim(false, REQUEST_LOG_FOLDER, REQUEST_LOG_ZIP));
        uiKit.add(wizardKeyBox, importKeyQuick, 8);
        wizardKeyBox.setVisibility(View.GONE);
        uiKit.add(bandPanel, wizardKeyBox, 8);

        Button installBandButton = uiKit.primaryButton(R.string.install_or_update,
                () -> bandController.startBandInstall());
        uiKit.add(bandPanel, installBandButton, 12);

        LinearLayout wizardCompleteBox = uiKit.tonalBanner(InstallerUiKit.PillTone.SUCCESS, false);
        TextView completeTitle = uiKit.accentText(getString(R.string.wizard_step4_title), 14f, true);
        uiKit.add(wizardCompleteBox, completeTitle, 0);
        uiKit.add(wizardCompleteBox, uiKit.mutedText(getString(R.string.wizard_step4_body), 13f), 4);
        LinearLayout completeActions = uiKit.row();
        uiKit.addEqualButton(completeActions, uiKit.secondaryButton(R.string.open_health,
                () -> launch(HEALTH_PACKAGES, getString(R.string.health_unavailable))));
        uiKit.addEqualButton(completeActions, uiKit.tonalButton(R.string.verify_in_companion, true,
                () -> openCompanionForWearVerification(
                        selectedWearable != null ? effectiveTarget(selectedWearable) : InstallTarget.BAND,
                        lastInstalledWearVersion)));
        uiKit.add(wizardCompleteBox, completeActions, 8);
        wizardCompleteBox.setVisibility(View.GONE);
        uiKit.add(bandPanel, wizardCompleteBox, 8);

        bandActions = uiKit.row();
        uiKit.addEqualButton(bandActions, uiKit.secondaryButton(R.string.band_paired_devices,
                () -> {
                    autoMatchedBannerLabel = "";
                    withBluetooth(false, () -> bandController.pickBand(false));
                }));
        Button connectBandButton = uiKit.secondaryButton(R.string.band_connect,
                () -> bandController.toggleConnection());
        uiKit.addEqualButton(bandActions, connectBandButton);
        uiKit.add(bandPanel, bandActions, 8);

        TextView bandOnboarding = uiKit.mutedText(getString(R.string.band_pair_onboarding), 13f);
        bandOnboarding.setPadding(dp(13), dp(11), dp(13), dp(11));
        uiKit.bind(bandOnboarding, (v, p) -> v.setBackground(
                new SquircleDrawable(p.tile(), 0, dp(15), 0f)));
        uiKit.add(bandPanel, bandOnboarding, 8);

        Button openAdvancedButton = uiKit.secondaryButton(
                R.string.band_advanced_tools_entry, this::openBandAdvancedToolsSheet);
        openAdvancedButton.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        uiKit.add(bandPanel, openAdvancedButton, 10);

        // Reusable content view hosted inside the 28dp Band Advanced Tools bottom sheet
        bandSettings = uiKit.column();
        uiKit.add(bandSettings, uiKit.mutedText(getString(R.string.band_guide), 13f), 0);

        LinearLayout logRow = uiKit.row();
        Button folderButton = uiKit.tonalButton(diagnosticsController.hasLogFolder()
                        ? R.string.band_change_log_folder : R.string.band_select_log_folder,
                true, () -> {
                    dismissBandAdvancedToolsSheet();
                    diagnosticsController.chooseLog(true, REQUEST_LOG_FOLDER);
                });
        Button zipButton = uiKit.secondaryButton(R.string.band_import_log, () -> {
            dismissBandAdvancedToolsSheet();
            diagnosticsController.chooseLog(false, REQUEST_LOG_ZIP);
        });
        uiKit.addEqualButton(logRow, folderButton);
        uiKit.addEqualButton(logRow, zipButton);
        uiKit.add(bandSettings, logRow, 8);

        TextView logStatus = uiKit.accentText("", 13f, false);
        logStatus.setVisibility(View.GONE);
        logStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        uiKit.add(bandSettings, logStatus, 6);
        diagnosticsController.bindViews(folderButton, logStatus);

        address = uiKit.styledInput(R.string.band_address, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        uiKit.add(bandSettings, address, 8);
        authKey = uiKit.styledInput(R.string.band_auth_key, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        authKey.setSaveEnabled(false);
        authKey.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        uiKit.add(bandSettings, authKey, 6);

        LinearLayout pkgRow = uiKit.row();
        uiKit.addEqualButton(pkgRow, uiKit.secondaryButton(R.string.choose_local_rpk, () -> {
            dismissBandAdvancedToolsSheet();
            chooseLocalPackage(effectiveTarget(selectedWearable));
        }));
        uiKit.addEqualButton(pkgRow, uiKit.secondaryButton(R.string.band_export, () -> {
            dismissBandAdvancedToolsSheet();
            diagnosticsController.exportRpkToDownloadsOrChoose(REQUEST_EXPORT_RPK);
        }));
        uiKit.add(bandSettings, pkgRow, 10);

        LinearLayout btToolsRow = uiKit.row();
        uiKit.addEqualButton(btToolsRow, uiKit.secondaryButton(R.string.band_nearby, () -> {
            dismissBandAdvancedToolsSheet();
            autoMatchedBannerLabel = "";
            withBluetooth(true, () -> bandController.searchBand(false));
        }));
        uiKit.addEqualButton(btToolsRow, uiKit.secondaryButton(R.string.band_pair_settings, () -> {
            dismissBandAdvancedToolsSheet();
            bandController.showBandPairSettings();
        }));
        uiKit.add(bandSettings, btToolsRow, 6);

        LinearLayout diagRow = uiKit.row();
        uiKit.addEqualButton(diagRow, uiKit.secondaryButton(R.string.band_health_help, () -> {
            dismissBandAdvancedToolsSheet();
            bandController.showMiFitnessGuide();
        }));
        uiKit.addEqualButton(diagRow, uiKit.secondaryButton(R.string.band_export_diagnostics, () -> {
            dismissBandAdvancedToolsSheet();
            diagnosticsController.chooseDiagnosticsDestination(REQUEST_EXPORT_DIAGNOSTICS);
        }));
        uiKit.add(bandSettings, diagRow, 6);

        uiKit.add(bandSettings, uiKit.secondaryButton(R.string.channel_switch_entry, () -> {
            dismissBandAdvancedToolsSheet();
            releaseController.showAllReleaseNotesDialog();
        }), 6);

        bandController.bindViews(bandTitle, bandProduct, bandDevice, bandOnboarding,
                wizardStepper, wizardKeyBox, wizardCompleteBox, astroBoxPanel, astroGuide, copyTroubleshooting,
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
        return new BandViews(bandBadge, bandUpdate, resetBandPackage);
    }

    private void openBandAdvancedToolsSheet() {
        if (isFinishing() || isDestroyed() || bandSettings == null) return;
        if (bandAdvancedSheetHandle != null && bandAdvancedSheetHandle.isShowing()) {
            return;
        }
        bandAdvancedSheetHandle = InstallerBottomSheet.create(this, uiKit.palette())
                .title(R.string.band_advanced_tools_title)
                .customView(bandSettings, true)
                .secondaryAction(android.R.string.ok, null)
                .show();
    }

    private void dismissBandAdvancedToolsSheet() {
        if (bandAdvancedSheetHandle != null) {
            bandAdvancedSheetHandle.dismiss();
        }
    }

    private void showWatchComplianceSheet() {
        if (isFinishing() || isDestroyed()) return;
        InstallerBottomSheet.create(this, uiKit.palette())
                .title(R.string.watch_compliance_title)
                .message(WatchTransportCompliance.complianceDisclosureSummary())
                .secondaryAction(android.R.string.ok, null)
                .show();
    }

    private WatchViews createWatchControls() {
        TextView watchBadge = sectionBadge(R.string.target_wearable);
        uiKit.add(watchPanel, watchBadge, 0);
        TextView watchTitle = uiKit.heading(R.string.watch_5, 22f);
        uiKit.add(watchPanel, wearableHeading(watchTitle), 4);

        watchAutoMatchBanner = uiKit.tonalBanner(InstallerUiKit.PillTone.ACCENT, true);
        watchAutoMatchText = uiKit.accentText("", 12.8f, true);
        uiKit.add(watchAutoMatchBanner, watchAutoMatchText, 0);
        watchAutoMatchBanner.setOnClickListener(v -> openDeviceCatalogForSwitch());
        watchAutoMatchBanner.setVisibility(View.GONE);
        uiKit.add(watchPanel, watchAutoMatchBanner, 8);

        uiKit.add(watchPanel, uiKit.mutedText(getString(R.string.watch_product), 13.5f), 4);

        LinearLayout watchStatusTile = uiKit.insetTile();
        TextView watchUpdate = uiKit.mutedText("", 13.5f);
        uiKit.add(watchStatusTile, watchUpdate, 0);
        Button resetWatchPackage = uiKit.tonalButton(R.string.reset_local_package, true, () -> clearLocalPackage(false));
        resetWatchPackage.setVisibility(View.GONE);
        uiKit.add(watchStatusTile, resetWatchPackage, 8);
        uiKit.add(watchPanel, watchStatusTile, 8);

        LinearLayout hotspotTip = uiKit.insetTile();
        TextView watchTipText = uiKit.mutedText(getString(R.string.watch_hotspot_tip), 13f);
        uiKit.add(hotspotTip, watchTipText, 0);
        uiKit.add(watchPanel, hotspotTip, 8);

        // Track A: USB OTG cradle card (compact idle line when NONE, auto-elevated primary CTA when attached)
        LinearLayout usbCard = uiKit.tonalBanner(InstallerUiKit.PillTone.ACCENT, false);
        TextView usbTitle = uiKit.accentText(getString(R.string.watch_usb_card_title), 13.8f, true);
        uiKit.add(usbCard, usbTitle, 0);
        TextView usbStatusText = uiKit.mutedText(getString(R.string.watch_usb_compact_idle), 12.8f);
        uiKit.add(usbCard, usbStatusText, 4);
        Button usbInstallButton = uiKit.primaryButton(R.string.watch_usb_install_action,
                () -> watchController.installWatchViaUsb());
        usbInstallButton.setEnabled(packages != null);
        usbInstallButton.setVisibility(View.GONE);
        uiKit.add(usbCard, usbInstallButton, 8);
        uiKit.add(watchPanel, usbCard, 10);

        Button expandWirelessButton = uiKit.secondaryButton(R.string.watch_wireless_collapsed_toggle, null);
        expandWirelessButton.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        expandWirelessButton.setVisibility(View.GONE);
        uiKit.add(watchPanel, expandWirelessButton, 8);

        TextView wirelessDivider = uiKit.mutedText(getString(R.string.watch_usb_wireless_divider), 12.5f);
        wirelessDivider.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        uiKit.add(watchPanel, wirelessDivider, 12);

        // Wireless ADB Workspace (auto-folded when USB OTG cradle is attached)
        LinearLayout wirelessWorkspace = uiKit.column();
        InstallerUiKit.SegmentedCapsuleBar watchStages = uiKit.new SegmentedCapsuleBar(
                this,
                new CharSequence[]{
                        getText(R.string.watch_stage_pair_tab),
                        getText(R.string.watch_stage_connect_tab)
                },
                false);
        uiKit.add(wirelessWorkspace, watchStages, 8);

        TextView watchScanStatus = uiKit.mutedText(getString(R.string.watch_scan_idle), 13f);
        watchScanStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        uiKit.add(wirelessWorkspace, watchScanStatus, 10);

        // Stage 1: 6-slot independent superellipse PIN input + automatic pairing-to-install continuation
        LinearLayout pairStagePanel = uiKit.column();
        uiKit.add(pairStagePanel, uiKit.mutedText(getString(R.string.watch_pair_stage_guide), 13.5f), 8);
        EditText watchPairCode = new EditText(this);
        watchPairCode.setId(View.generateViewId());
        watchPairCode.setContentDescription(getString(R.string.watch_pair_code));
        InstallerUiKit.SixDigitPinInput sixDigitPin = uiKit.new SixDigitPinInput(this, watchPairCode);
        uiKit.add(pairStagePanel, sixDigitPin, 10);

        Button pairButton = uiKit.primaryButton(R.string.watch_pair_action,
                () -> watchController.pairWatch());
        uiKit.add(pairStagePanel, pairButton, 12);
        Button skipToConnect = uiKit.tonalButton(R.string.watch_skip_to_connect, true,
                () -> watchController.setStage(WatchInstallController.Stage.CONNECT));
        uiKit.add(pairStagePanel, skipToConnect, 6);
        uiKit.add(wirelessWorkspace, pairStagePanel, 0);

        // Stage 2: One-tap wireless connect & Watch APK push
        LinearLayout connectStagePanel = uiKit.column();
        TextView watchConnectGuide = uiKit.mutedText(getString(R.string.watch_connect_stage_guide), 13.5f);
        uiKit.add(connectStagePanel, watchConnectGuide, 8);
        TextView watchEndpointSummary = uiKit.mutedText(getString(R.string.watch_endpoint_waiting), 13f);
        uiKit.add(connectStagePanel, watchEndpointSummary, 8);
        Button install = uiKit.primaryButton(R.string.install_or_update,
                () -> watchController.installWatch());
        install.setEnabled(packages != null);
        uiKit.add(connectStagePanel, install, 12);

        watchCompleteBox = uiKit.tonalBanner(InstallerUiKit.PillTone.SUCCESS, false);
        TextView watchCompleteTitle = uiKit.accentText(getString(R.string.watch_complete_box_title), 14f, true);
        uiKit.add(watchCompleteBox, watchCompleteTitle, 0);
        TextView watchCompleteBody = uiKit.mutedText(getString(R.string.watch_complete_box_body), 13f);
        uiKit.add(watchCompleteBox, watchCompleteBody, 4);
        Button verifyWatchInCompanion = uiKit.tonalButton(R.string.verify_in_companion, true,
                () -> openCompanionForWearVerification(InstallTarget.WATCH, lastInstalledWearVersion));
        uiKit.add(watchCompleteBox, verifyWatchInCompanion, 8);
        watchCompleteBox.setVisibility(View.GONE);
        uiKit.add(connectStagePanel, watchCompleteBox, 8);

        LinearLayout watchActions = uiKit.row();
        uiKit.addEqualButton(watchActions, uiKit.secondaryButton(R.string.watch_read_version,
                () -> watchController.probeWatch(true)));
        Button topRescanButton = uiKit.secondaryButton(R.string.watch_scan,
                () -> watchController.rescan());
        uiKit.addEqualButton(watchActions, topRescanButton);
        uiKit.add(connectStagePanel, watchActions, 8);
        Button grantSelfUpdateButton = uiKit.secondaryButton(
                R.string.watch_grant_self_update_action,
                () -> watchController.grantSelfUpdatePermission());
        uiKit.add(connectStagePanel, grantSelfUpdateButton, 8);
        uiKit.add(wirelessWorkspace, connectStagePanel, 0);

        watchManualSection = uiKit.column();
        Button manualDisclosure = disclosure(R.string.watch_manual_setup, watchManualSection);
        uiKit.add(wirelessWorkspace, manualDisclosure, 8);
        uiKit.add(wirelessWorkspace, watchManualSection, 8);
        TextView watchManualHint = uiKit.mutedText(getString(R.string.watch_manual_pair_hint), 13f);
        uiKit.add(watchManualSection, watchManualHint, 0);
        int singleLine = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        EditText watchIp = uiKit.styledInput(R.string.watch_host, singleLine);
        watchIp.setText(deviceSettings().getString("watchIp", ""));
        uiKit.add(watchManualSection, watchIp, 6);
        EditText watchPairPort = uiKit.styledInput(R.string.watch_pair_port, InputType.TYPE_CLASS_NUMBER);
        uiKit.add(watchManualSection, watchPairPort, 6);
        watchConnectPort = uiKit.styledInput(R.string.watch_port, InputType.TYPE_CLASS_NUMBER);
        watchConnectPort.setText(deviceSettings().getString("watchPort", ""));
        uiKit.add(watchManualSection, watchConnectPort, 6);
        LinearLayout manualBottomRow = uiKit.row();
        Button bottomRescanButton = uiKit.secondaryButton(R.string.watch_scan,
                () -> watchController.rescan());
        uiKit.addEqualButton(manualBottomRow, bottomRescanButton);
        uiKit.addEqualButton(manualBottomRow, uiKit.secondaryButton(R.string.choose_local_watch_apk,
                () -> chooseLocalPackage(InstallTarget.WATCH)));
        uiKit.add(watchManualSection, manualBottomRow, 8);
        watchManualSection.setVisibility(View.GONE);

        Button complianceDisclosure = uiKit.secondaryButton(
                R.string.watch_compliance_entry, this::showWatchComplianceSheet);
        complianceDisclosure.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        uiKit.add(wirelessWorkspace, complianceDisclosure, 8);

        uiKit.add(watchPanel, wirelessWorkspace, 0);

        watchController.bindViews(watchTitle, watchTipText,
                usbCard, usbStatusText, usbInstallButton,
                wirelessDivider, expandWirelessButton, wirelessWorkspace,
                watchCompleteBody,
                watchStages,
                pairStagePanel, connectStagePanel, watchConnectGuide,
                watchScanStatus, watchEndpointSummary,
                topRescanButton, manualDisclosure, bottomRescanButton,
                watchManualSection, watchManualHint,
                watchIp, watchPairPort, watchPairCode, watchConnectPort);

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
        return new WatchViews(watchBadge, watchUpdate, resetWatchPackage);
    }

    private void refreshWearableSection() {
        boolean band = !showingCatalog && selectedWearable != null && selectedWearable.target.isRpk();
        boolean watch = !showingCatalog && selectedWearable != null && selectedWearable.isAndroidWatchApk();
        if (!band) bandController.closeSession();
        wearEmpty.setVisibility(band || watch ? View.GONE : View.VISIBLE);
        bandPanel.setVisibility(band ? View.VISIBLE : View.GONE);
        watchPanel.setVisibility(watch ? View.VISIBLE : View.GONE);
        refreshAutoMatchedBanners(band, watch);
        if (catalogViews != null && !band && !watch) {
            catalogViews.refreshResumeCard();
        }
        if (packages != null && !runner.isBusy()) setStatus("");
        refreshBandVariantButton();
        bandController.refreshButtons();
        if (watch) {
            watchController.applySelectedProfile();
        }
        releaseController.refreshUpdates();
        if (watch && activeTab == WorkspaceTab.WEARABLE) {
            if (visible) {
                watchController.startDiscovery();
            } else {
                watchController.stopDiscovery();
            }
            watchController.probeWatch(false);
        } else {
            watchController.stopDiscovery();
        }
        if (!watch && activeTab == WorkspaceTab.WEARABLE && visible) {
            diagnosticsController.checkLatestLogFolderOnResume();
        }
    }

    private void refreshAutoMatchedBanners(boolean bandVisible, boolean watchVisible) {
        boolean hasBanner = autoMatchedBannerLabel != null && !autoMatchedBannerLabel.trim().isEmpty();
        if (bandAutoMatchBanner != null && bandAutoMatchText != null) {
            if (bandVisible && hasBanner) {
                bandAutoMatchText.setText(autoMatchedBannerLabel);
                bandAutoMatchBanner.setVisibility(View.VISIBLE);
            } else {
                bandAutoMatchBanner.setVisibility(View.GONE);
            }
        }
        if (watchAutoMatchBanner != null && watchAutoMatchText != null) {
            if (watchVisible && hasBanner) {
                watchAutoMatchText.setText(autoMatchedBannerLabel);
                watchAutoMatchBanner.setVisibility(View.VISIBLE);
            } else {
                watchAutoMatchBanner.setVisibility(View.GONE);
            }
        }
    }

    private void showWatchNoticeForSelectedProfile() {
        if (selectedWearable != null && selectedWearable.usesLegacyDirectAdbPort()) {
            setStatus(getString(R.string.watch_detected_huawei_notice));
        } else if (selectedWearable != null && selectedWearable.isOppoOnePlusWatch()) {
            setStatus(getString(R.string.watch_detected_oppo_notice,
                    getString(selectedWearable.label)));
        } else {
            String label = selectedWearable != null
                    ? getString(selectedWearable.label)
                    : getString(R.string.watch_5);
            setStatus(getString(R.string.watch_detected_adb_notice, label));
        }
    }

    private void applyDetectedCandidate(InstallerAutoDetector.MatchedCandidate candidate,
                                        String bannerLabel,
                                        boolean switchToWearableTab,
                                        boolean showInteractiveNotice) {
        if (candidate == null || candidate.profile() == null) return;
        WearableProfile profile = candidate.profile();
        String mac = candidate.address();
        userOpenedCatalogManually = false;
        showingCatalog = false;
        catalogPreviousWearable = null;
        autoMatchedBannerLabel = bannerLabel == null ? "" : bannerLabel;

        SharedPreferences.Editor editor = deviceSettings().edit().putString("wearTarget", profile.name());
        if (profile.target.isRpk() && !mac.isEmpty()) {
            editor.putString("bandProfile:" + mac, profile.name());
            editor.putString("bandAddress:" + profile.name(), mac);
        }
        editor.apply();

        boolean changed = selectedWearable != profile;
        if (changed) {
            bandController.closeSession();
        }
        selectedWearable = profile;
        if (profile.target.isRpk()) {
            if (!mac.isEmpty()) {
                address.setText(mac);
            } else if (changed) {
                address.setText(profileAddress(profile));
            }
        } else if (profile.isAndroidWatchApk()) {
            watchController.applySelectedProfile();
        }
        if (switchToWearableTab) {
            switchWorkspaceTab(WorkspaceTab.WEARABLE, false);
        }
        refreshWearableSection();
        if (showInteractiveNotice) {
            if (profile.isAndroidWatchApk()) {
                showWatchNoticeForSelectedProfile();
            } else {
                setStatus("已选定设备。点「安装或更新」开始。");
            }
        }
    }

    private InstallerAutoDetector.Resolution refreshAutoDetectionCatalogAndMaybePreselect(
            boolean allowAutoPreselect,
            boolean switchToWearableOnPreselect) {
        boolean phoneInstalled = PhoneInstall.installedVersion(this) != null;
        InstallerAutoDetector.Resolution resolution = InstallerAutoDetector.inspectSystemBluetooth(
                this, deviceSettings(), phoneInstalled);
        if (catalogViews != null) {
            catalogViews.updateAutoDetectResolution(resolution);
        }
        if (allowAutoPreselect
                && resolution.kind() == InstallerAutoDetector.ResolutionKind.SINGLE_MATCH
                && resolution.primaryMatch() != null) {
            InstallerAutoDetector.MatchedCandidate matched = resolution.primaryMatch();
            String banner = InstallerAutoDetector.formatBluetoothAutoMatchBanner(
                    matched.displayLabel(getString(matched.profile().label)));
            applyDetectedCandidate(matched, banner, switchToWearableOnPreselect, false);
        }
        return resolution;
    }

    private void handleInteractiveBluetoothAutoDetect() {
        InstallerAutoDetector.Resolution resolution =
                refreshAutoDetectionCatalogAndMaybePreselect(true, true);
        if (resolution.kind() == InstallerAutoDetector.ResolutionKind.SINGLE_MATCH
                && resolution.primaryMatch() != null) {
            if (resolution.primaryMatch().profile().isAndroidWatchApk()) {
                showWatchNoticeForSelectedProfile();
            } else {
                setStatus("已自动匹配穿戴设备。点「安装或更新」开始。");
            }
        } else if (resolution.kind() == InstallerAutoDetector.ResolutionKind.MULTIPLE_MATCHES) {
            setStatus("检测到 " + resolution.candidates().size() + " 台已配对穿戴设备，请点选上方卡片继续。");
        } else if (resolution.kind() == InstallerAutoDetector.ResolutionKind.TRIAGE_ONLY
                && resolution.triageNotice() != null) {
            setStatus(resolution.triageNotice().headline());
        } else if (resolution.permissionState() == InstallerAutoDetector.PermissionState.BLUETOOTH_DISABLED) {
            setStatus("请先在手机系统设置里开启蓝牙后再试。");
        } else {
            setStatus("系统已配对蓝牙中暂未识别到穿戴设备，可从下方列表选择或从运动健康日志认领。");
        }
    }

    private void openDeviceCatalogForSwitch() {
        catalogPreviousWearable = selectedWearable;
        showingCatalog = true;
        userOpenedCatalogManually = true;
        refreshAutoDetectionCatalogAndMaybePreselect(false, false);
        switchWorkspaceTab(WorkspaceTab.WEARABLE, true);
        refreshWearableSection();
        if (wearScroll != null) {
            wearScroll.post(() -> wearScroll.smoothScrollTo(0, 0));
        }
    }

    private void showWearableChoices(String mac, boolean installAfter) {
        if (mac == null) {
            openDeviceCatalogForSwitch();
            return;
        }
        List<WearableCatalog.ModelChoice> models = WearableCatalog.unrecognizedDeviceModelChoices();
        List<InstallerBottomSheet.ChoiceItem> items = new ArrayList<>(models.size());
        for (WearableCatalog.ModelChoice choice : models) {
            String badge = getString(packageLabel(choice.profile().target));
            items.add(new InstallerBottomSheet.ChoiceItem(
                    getString(choice.titleRes()),
                    getString(choice.subtitleRes()),
                    badge,
                    false));
        }
        InstallerBottomSheet.create(this, uiKit.palette())
                .title(R.string.wearable_unknown)
                .choices(items, index -> {
                    WearableProfile profile = models.get(index).profile();
                    showingCatalog = false;
                    catalogPreviousWearable = null;
                    userOpenedCatalogManually = false;
                    autoMatchedBannerLabel = "";
                    switchWorkspaceTab(WorkspaceTab.WEARABLE, false);
                    if (profile.target.isRpk()) {
                        bandController.selectBand(profile, mac, installAfter);
                    } else {
                        changeWearable(profile, null);
                    }
                })
                .secondaryAction(android.R.string.cancel, null)
                .show();
    }

    private void changeWearable(WearableProfile profile, String mac) {
        showingCatalog = false;
        catalogPreviousWearable = null;
        userOpenedCatalogManually = false;
        switchWorkspaceTab(WorkspaceTab.WEARABLE, false);
        boolean changed = selectedWearable != profile;
        if (changed) bandController.closeSession();
        selectedWearable = profile;
        deviceSettings().edit().putString("wearTarget", profile.name()).apply();
        if (profile.target.isRpk()) {
            if (mac != null) address.setText(mac);
            else if (changed) address.setText(profileAddress(profile));
        } else if (profile.isAndroidWatchApk()) {
            watchController.applySelectedProfile();
        }
        refreshWearableSection();
    }

    private String profileAddress(WearableProfile profile) {
        return deviceSettings().getString("bandAddress:" + profile.name(), "");
    }

    private InstallTarget effectiveTarget(WearableProfile profile) {
        if (profile == null) return InstallTarget.BAND;
        String overrideName = deviceSettings().getString("bandVariantOverride:" + profile.name(), "");
        InstallTarget override = null;
        if (InstallTarget.BAND.name().equals(overrideName)) override = InstallTarget.BAND;
        else if (InstallTarget.BAND_LITE.name().equals(overrideName)) override = InstallTarget.BAND_LITE;
        return profile.resolveTarget(override);
    }

    private void toggleBandVariant() {
        if (selectedWearable == null || !selectedWearable.target.isRpk() || runner.isBusy()) return;
        InstallTarget current = effectiveTarget(selectedWearable);
        setBandVariant(current == InstallTarget.BAND ? InstallTarget.BAND_LITE : InstallTarget.BAND);
    }

    private void setBandVariant(InstallTarget next) {
        if (selectedWearable == null || !selectedWearable.target.isRpk() || next == null || !next.isRpk()) return;
        SharedPreferences.Editor editor = deviceSettings().edit();
        if (next == selectedWearable.target) {
            editor.remove("bandVariantOverride:" + selectedWearable.name());
        } else {
            editor.putString("bandVariantOverride:" + selectedWearable.name(), next.name());
        }
        editor.apply();
        refreshBandVariantButton();
        bandController.refreshButtons();
        releaseController.refreshUpdates();
    }

    private void refreshBandVariantButton() {
        if (bandVariantSwitchButton == null) return;
        if (selectedWearable == null || !selectedWearable.target.isRpk()) {
            bandVariantSwitchButton.setVisibility(View.GONE);
            return;
        }
        InstallTarget current = effectiveTarget(selectedWearable);
        boolean isCategoryB = selectedWearable.category == WearableProfile.Category.VELA_FULL_DEFAULT;
        if (isCategoryB) {
            bandVariantSwitchButton.setText(current == InstallTarget.BAND
                    ? R.string.variant_pill_to_lite : R.string.variant_pill_restore_full);
            bandVariantSwitchButton.setContentDescription(getString(current == InstallTarget.BAND
                    ? R.string.variant_switch_to_lite : R.string.variant_restore_full));
        } else {
            bandVariantSwitchButton.setText(current == InstallTarget.BAND_LITE
                    ? R.string.variant_pill_to_full : R.string.variant_pill_restore_lite);
            bandVariantSwitchButton.setContentDescription(getString(current == InstallTarget.BAND_LITE
                    ? R.string.variant_switch_to_full_adv : R.string.variant_restore_lite));
        }
        bandVariantSwitchButton.setVisibility(View.VISIBLE);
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
            switchWorkspaceTab(WorkspaceTab.PHONE, false);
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
            switchWorkspaceTab(WorkspaceTab.WEARABLE, false);
            diagnosticsController.onLogPickerResult(request == REQUEST_LOG_FOLDER, result, data);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        diagnosticsController.saveInstanceState(state);
        if (pendingLocalPackage != null) state.putString("localPackageTarget", pendingLocalPackage.name());
        state.putBoolean("showingCatalog", showingCatalog);
        state.putBoolean("userOpenedCatalogManually", userOpenedCatalogManually);
        state.putString("autoMatchedBannerLabel", autoMatchedBannerLabel);
        state.putString("workspaceTab", activeTab.name());
        state.putBoolean("userManuallySwitchedTab", userManuallySwitchedTab);
        state.putBoolean("initialAutoTabApplied", initialAutoTabApplied);
        if (companionVehicleReadyHint != null) {
            state.putBoolean("companionReadyHint", companionVehicleReadyHint);
        }
        state.putString("companionBrandHint", companionBrandHint);
        state.putString("lastInstalledWearVersion", lastInstalledWearVersion);
        state.putLong("lastInstalledWearAtMs", lastInstalledWearAtMs);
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
            refreshAutoDetectionCatalogAndMaybePreselect(false, false);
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

    private void updateCompanionReadiness(AppUpdate.Installed installedPhone, AppUpdate phoneUpdate) {
        CompanionBridge.PhoneReadiness readiness = CompanionBridge.evaluatePhoneReadiness(
                installedPhone, phoneUpdate, companionVehicleReadyHint, companionBrandHint);
        if (headerReadinessPill != null) {
            switch (readiness.state()) {
                case MISSING -> {
                    headerReadinessPill.setText(R.string.header_readiness_missing);
                    uiKit.applyPillTone(headerReadinessPill, InstallerUiKit.PillTone.WARNING);
                }
                case UPDATE_AVAILABLE -> {
                    headerReadinessPill.setText(getString(R.string.header_readiness_update, readiness.availableVersion()));
                    uiKit.applyPillTone(headerReadinessPill, InstallerUiKit.PillTone.ACCENT);
                }
                case NEEDS_VEHICLE_SETUP -> {
                    headerReadinessPill.setText(R.string.header_readiness_setup);
                    uiKit.applyPillTone(headerReadinessPill, InstallerUiKit.PillTone.WARNING);
                }
                case READY -> {
                    headerReadinessPill.setText(R.string.header_readiness_ready);
                    uiKit.applyPillTone(headerReadinessPill, InstallerUiKit.PillTone.SUCCESS);
                }
            }
        }
        if (screenInitializationComplete && !initialAutoTabApplied && !userManuallySwitchedTab && packages != null) {
            initialAutoTabApplied = true;
            boolean phoneInstalled = installedPhone != null;
            boolean phoneHasUpdate = phoneUpdate != null && phoneUpdate.comparison() == AppUpdate.Comparison.UPDATE;
            WorkspaceTab smart = resolveInitialWorkspaceTab(
                    CompanionBridge.TargetTab.DEFAULT, phoneInstalled, phoneHasUpdate);
            if (smart != activeTab) {
                switchWorkspaceTab(smart, false);
            }
        }
        if (phoneCompanionHint == null) return;
        switch (readiness.state()) {
            case NEEDS_VEHICLE_SETUP -> {
                phoneCompanionHint.setText(R.string.companion_phone_setup_vehicle);
                phoneCompanionHint.setVisibility(View.VISIBLE);
            }
            case READY -> {
                if (readiness.brandLabel().isEmpty()) {
                    phoneCompanionHint.setVisibility(View.GONE);
                } else {
                    phoneCompanionHint.setText(getString(R.string.companion_phone_ready_brand, readiness.brandLabel()));
                    phoneCompanionHint.setVisibility(View.VISIBLE);
                }
            }
            default -> phoneCompanionHint.setVisibility(View.GONE);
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
                initialAutoTabApplied = true;
                WearableProfile explicitDetected = WearableProfile.known(req.detectedProfileKey());
                if (explicitDetected != null) {
                    InstallerAutoDetector.MatchedCandidate deepLinked =
                            new InstallerAutoDetector.MatchedCandidate(
                                    explicitDetected,
                                    req.detectedBtAddress(),
                                    req.detectedBtName(),
                                    getString(explicitDetected.label),
                                    true);
                    String banner = InstallerAutoDetector.formatCompanionDeepLinkBanner(
                            req.detectedBtName(), getString(explicitDetected.label));
                    refreshAutoDetectionCatalogAndMaybePreselect(false, false);
                    applyDetectedCandidate(deepLinked, banner, true, false);
                } else {
                    WearableProfile targetProfile = CompanionBridge.resolveProfileForLaunch(
                            req, selectedWearable, findRememberedRpkProfile());
                    if (targetProfile != null && targetProfile.isAndroidWatchApk()) {
                        refreshAutoDetectionCatalogAndMaybePreselect(false, false);
                        changeWearable(targetProfile, null);
                    } else if (targetProfile != null) {
                        refreshAutoDetectionCatalogAndMaybePreselect(false, false);
                        if (targetProfile != selectedWearable) {
                            bandController.closeSession();
                            selectedWearable = targetProfile;
                            showingCatalog = false;
                            if (targetProfile.target.isRpk()) {
                                address.setText(profileAddress(targetProfile));
                            }
                        }
                        switchWorkspaceTab(WorkspaceTab.WEARABLE, false);
                        refreshWearableSection();
                    } else {
                        InstallerAutoDetector.Resolution autoRes =
                                refreshAutoDetectionCatalogAndMaybePreselect(true, true);
                        if (autoRes.kind() != InstallerAutoDetector.ResolutionKind.SINGLE_MATCH) {
                            showingCatalog = true;
                            switchWorkspaceTab(WorkspaceTab.WEARABLE, false);
                            refreshWearableSection();
                        }
                    }
                }
            } else if (req.targetTab() == CompanionBridge.TargetTab.PHONE) {
                initialAutoTabApplied = true;
                refreshAutoDetectionCatalogAndMaybePreselect(
                        selectedWearable == null && !showingCatalog && !userOpenedCatalogManually,
                        false);
                switchWorkspaceTab(WorkspaceTab.PHONE, false);
            } else {
                AppUpdate.Installed phone = PhoneInstall.installedVersion(this);
                boolean hasUpdate = false;
                if (packages != null) {
                    AppUpdate cmp = AppUpdate.compare(
                            InstallTarget.PHONE.bundled(packages),
                            releaseController.updates().forTarget(InstallTarget.PHONE),
                            InstallTarget.PHONE,
                            phone);
                    hasUpdate = cmp.comparison() == AppUpdate.Comparison.UPDATE;
                }
                WorkspaceTab resolved = resolveInitialWorkspaceTab(req.targetTab(), phone != null, hasUpdate);
                initialAutoTabApplied = true;
                refreshAutoDetectionCatalogAndMaybePreselect(
                        selectedWearable == null && !showingCatalog && !userOpenedCatalogManually,
                        false);
                switchWorkspaceTab(resolved, false);
            }
        } else {
            refreshAutoDetectionCatalogAndMaybePreselect(false, false);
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

    private GitHubRelease.Release matchedOnlineWearRelease(InstallTarget installedTarget, String cleanVersion) {
        if (installedTarget == null || installedTarget == InstallTarget.PHONE || cleanVersion.isEmpty()) {
            return null;
        }
        boolean localOverride = installedTarget == InstallTarget.WATCH
                ? (watchPackage != null)
                : (bandPackage != null);
        if (localOverride || releaseController == null) {
            return null;
        }
        GitHubRelease.Release rel = releaseController.updates().forTarget(installedTarget);
        if (rel != null && cleanVersion.equals(rel.version())) {
            return rel;
        }
        return null;
    }

    private void persistWearableInstallStatus(InstallTarget installedTarget, String installedVersion) {
        lastInstalledWearVersion = installedVersion == null ? "" : installedVersion.trim();
        long nowMs = System.currentTimeMillis();
        String deviceLabel = selectedWearable != null
                ? getString(selectedWearable.label)
                : getString(R.string.wearable_product);
        GitHubRelease.Release matched = matchedOnlineWearRelease(installedTarget, lastInstalledWearVersion);
        UpdateChannel.Channel installChannel = (matched != null && matched.isPreview())
                ? UpdateChannel.Channel.PREVIEW
                : UpdateChannel.Channel.STABLE;
        String releaseTag = matched == null ? "" : matched.tag();
        if (WearInstallStatusStore.recordInstall(
                WearInstallStatusStore.prefsStore(
                        getSharedPreferences(WearInstallStatusStore.PREFS_NAME, MODE_PRIVATE)),
                installedTarget,
                lastInstalledWearVersion,
                deviceLabel,
                nowMs,
                installChannel,
                releaseTag)) {
            lastInstalledWearAtMs = nowMs;
        }
    }

    private void openCompanionForWearVerification(InstallTarget installedTarget, String installedVersion) {
        String deviceLabel = selectedWearable != null
                ? getString(selectedWearable.label)
                : getString(R.string.wearable_product);
        String cleanVersion = installedVersion == null ? "" : installedVersion.trim();
        GitHubRelease.Release matched = matchedOnlineWearRelease(installedTarget, cleanVersion);
        UpdateChannel.Channel installChannel = (matched != null && matched.isPreview())
                ? UpdateChannel.Channel.PREVIEW
                : UpdateChannel.Channel.STABLE;
        String releaseTag = matched == null ? "" : matched.tag();
        Intent verify = CompanionBridge.buildVerifyWearableIntent(
                getPackageManager(),
                InstallTarget.PHONE.packageName,
                installedTarget,
                installedVersion,
                deviceLabel,
                lastInstalledWearAtMs,
                installChannel,
                releaseTag);
        if (verify != null) {
            try {
                startActivity(verify);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // Fall through to phone workspace install guidance.
            }
        }
        switchWorkspaceTab(WorkspaceTab.PHONE, false);
        setStatus("手机尚未安装口袋车控，请先在此页点击「安装或更新」安装手机主应用。");
    }

    private void showWearableInstallComplete(InstallTarget installedTarget,
                                             String installedVersion,
                                             String statusMessage) {
        persistWearableInstallStatus(installedTarget, installedVersion);
        if (installedTarget == InstallTarget.WATCH && watchCompleteBox != null) {
            watchCompleteBox.setVisibility(View.VISIBLE);
        }
        setStatus(statusMessage);
        if (isFinishing()) return;
        if (installedTarget == InstallTarget.WATCH) {
            InstallerBottomSheet.create(this, uiKit.palette())
                    .title(R.string.wearable_install_complete)
                    .message(R.string.watch_install_connection_guide)
                    .primaryAction(R.string.verify_in_companion,
                            () -> openCompanionForWearVerification(InstallTarget.WATCH, lastInstalledWearVersion))
                    .secondaryAction(R.string.wearable_open_health_later, null)
                    .show();
            return;
        }
        InstallerBottomSheet.create(this, uiKit.palette())
                .title(R.string.wearable_install_complete)
                .message(R.string.wearable_install_connection_guide)
                .primaryAction(R.string.open_health, () -> launch(HEALTH_PACKAGES,
                        statusMessage + "\n" + getString(R.string.health_unavailable)))
                .tonalAction(R.string.verify_in_companion,
                        () -> openCompanionForWearVerification(installedTarget, lastInstalledWearVersion))
                .secondaryAction(R.string.wearable_open_health_later, null)
                .show();
    }

    private void createQuarkSoftFooter(LinearLayout phoneParent, LinearLayout wearParent) {
        quarkSoftCard = buildSingleQuarkSoftCard(true);
        uiKit.add(phoneParent, quarkSoftCard, 12);
        addShareToFriendsLink(phoneParent);

        wearQuarkSoftCard = buildSingleQuarkSoftCard(false);
        uiKit.add(wearParent, wearQuarkSoftCard, 12);
        addShareToFriendsLink(wearParent);
    }

    private LinearLayout buildSingleQuarkSoftCard(boolean primaryPhoneTab) {
        LinearLayout card = uiKit.outerCard();
        card.setVisibility(View.GONE);
        TextView titleView = uiKit.accentText("", 14f, true);
        if (primaryPhoneTab) {
            quarkSoftTitle = titleView;
        } else {
            wearQuarkSoftTitle = titleView;
        }
        uiKit.add(card, titleView, 0);
        uiKit.add(card, uiKit.mutedText(QuarkSoftPrompt.BODY_COPY, 12.5f), 4);
        LinearLayout actions = uiKit.row();
        Button openQuark = uiKit.tonalButton("保存全套包", true, () -> openQuarkUrl(quarkSoftSrc));
        Button dismiss = uiKit.secondaryButton("关闭不再打扰", () -> {
            QuarkSoftPrompt.dismissForever(deviceSettings());
            if (quarkSoftCard != null) quarkSoftCard.setVisibility(View.GONE);
            if (wearQuarkSoftCard != null) wearQuarkSoftCard.setVisibility(View.GONE);
        });
        uiKit.addEqualButton(actions, openQuark);
        uiKit.addEqualButton(actions, dismiss);
        uiKit.add(card, actions, 8);
        return card;
    }

    private void addShareToFriendsLink(LinearLayout parent) {
        TextView shareLink = uiKit.mutedText("分享给车友 · 夸克全套包 ↗", 13f);
        shareLink.setGravity(Gravity.CENTER_HORIZONTAL);
        shareLink.setPadding(dp(8), dp(10), dp(8), dp(10));
        shareLink.setOnClickListener(view -> shareQuarkToFriends());
        uiKit.add(parent, shareLink, 6);
    }

    private void showQuarkSoftPrompt(QuarkSoftPrompt.Trigger trigger) {
        if (trigger == null) return;
        quarkSoftSrc = trigger.src;
        if (quarkSoftCard != null && quarkSoftTitle != null) {
            quarkSoftTitle.setText(trigger.headline);
            quarkSoftCard.setVisibility(View.VISIBLE);
        }
        if (wearQuarkSoftCard != null && wearQuarkSoftTitle != null) {
            wearQuarkSoftTitle.setText(trigger.headline);
            wearQuarkSoftCard.setVisibility(View.VISIBLE);
        }
    }

    private void openQuarkUrl(String src) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse(QuarkSoftPrompt.urlForSource(src))));
        } catch (RuntimeException ignored) {
            setStatus("未找到可打开链接的浏览器，请访问 " + QuarkSoftPrompt.urlForSource(src));
        }
    }

    private void openQuarkDirectFallback() {
        String url = QuarkSoftPrompt.directRescueUrl();
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (RuntimeException unavailable) {
            ClipboardManager clipboard = getSystemService(ClipboardManager.class);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("口袋车控夸克网盘", url));
            }
            setStatus("未找到可用浏览器，已复制夸克网盘链接：" + url);
        }
    }

    private void dismissTimeoutQuarkSheet() {
        if (timeoutQuarkSheetHandle != null) {
            timeoutQuarkSheetHandle.dismiss();
            timeoutQuarkSheetHandle = null;
        }
    }

    private void presentTimeoutQuarkGuide(QuarkSoftPrompt.TimeoutGuide guide, String optionalStatusMessage) {
        if (guide == null) return;
        if (optionalStatusMessage != null) {
            setStatus(optionalStatusMessage);
        }
        if (quarkFallbackButton != null) {
            quarkFallbackButton.setVisibility(View.VISIBLE);
            syncBottomDockVisibility();
        }
        if (!visible || isFinishing() || isDestroyed()) return;
        dismissTimeoutQuarkSheet();
        InstallerBottomSheet sheet = InstallerBottomSheet.create(this, uiKit.palette())
                .title(guide.sheetTitle())
                .message(guide.sheetMessage())
                .primaryAction(R.string.quark_timeout_sheet_primary, this::openQuarkDirectFallback);
        if (guide.offerChooseLocalPackage()) {
            boolean watchApk = guide.scope() == QuarkSoftPrompt.TimeoutScope.WEAR_WATCH_APK;
            int localRes = watchApk ? R.string.choose_local_watch_apk : R.string.choose_local_rpk;
            sheet.tonalAction(localRes, () -> chooseLocalPackage(
                    watchApk ? InstallTarget.WATCH : effectiveTarget(selectedWearable)));
        }
        sheet.secondaryAction(R.string.quark_timeout_sheet_later, null);
        timeoutQuarkSheetHandle = sheet.show();
    }

    private void shareQuarkToFriends() {
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT, QuarkSoftPrompt.shareText());
        try {
            startActivity(Intent.createChooser(share, "分享给车友"));
        } catch (RuntimeException ignored) {
            setStatus(QuarkSoftPrompt.shareText());
        }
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
        releaseController.reconcilePendingPhoneSessionOnResume();
        releaseController.refreshPhoneVersion();
        releaseController.checkForUpdates();
        refreshAutoDetectionCatalogAndMaybePreselect(
                selectedWearable == null && !userOpenedCatalogManually,
                false);
        if (activeTab == WorkspaceTab.WEARABLE
                && !showingCatalog
                && selectedWearable != null
                && selectedWearable.isAndroidWatchApk()) {
            watchController.startDiscovery();
        } else if (activeTab == WorkspaceTab.WEARABLE || diagnosticsController.isReturningFromLogExport()) {
            diagnosticsController.checkLatestLogFolderOnResume();
        }
        watchController.probeWatch(false);
    }

    @Override
    protected void onStop() {
        visible = false;
        dismissTimeoutQuarkSheet();
        dismissBandAdvancedToolsSheet();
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
        setEnabled(phoneWorkspace, !busy);
        setEnabled(wearWorkspace, !busy);
        if (tabDeck != null) tabDeck.setSwipeEnabled(!busy);
        if (bottomNavBar != null) bottomNavBar.setEnabled(!busy);
        bandController.refreshButtons();
        releaseController.refreshPhoneVersion();
        progress.setProgressPercent(-1);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (!busy && transferNodesView != null) transferNodesView.setVisibility(View.GONE);
        cancel.setEnabled(busy);
        cancel.setVisibility(busy ? View.VISIBLE : View.GONE);
        syncBottomDockVisibility();
        if (busy) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private static void setEnabled(View view, boolean enabled) {
        if (view == null) return;
        view.setEnabled(enabled);
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) setEnabled(group.getChildAt(i), enabled);
        }
    }

    private void setStatus(String message) {
        String safe = message == null ? "" : message;
        status.setText(safe);
        int vis = safe.isEmpty() ? View.GONE : View.VISIBLE;
        status.setVisibility(vis);
        if (statusRow != null) {
            statusRow.setVisibility(vis);
        }
        bandRecovery.setVisibility(View.GONE);
        shareDiagnosticsButton.setVisibility(View.GONE);
        if (quarkFallbackButton != null) quarkFallbackButton.setVisibility(View.GONE);
        if (bandActions != null) bandActions.setVisibility(View.VISIBLE);
        syncBottomDockVisibility();
    }

    private void applyInsetsAndDynamicPadding() {
        if (Build.VERSION.SDK_INT < 30) {
            return;
        }
        rootFrame.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
            insetLeft = bars.left;
            insetTop = bars.top;
            insetRight = bars.right;
            insetBottom = bars.bottom;
            imeBottom = ime.bottom;
            boolean imeOpen = imeBottom > insetBottom + dp(44);

            if (topHeaderContent != null) {
                topHeaderContent.setPadding(
                        dp(16) + insetLeft,
                        dp(10) + insetTop,
                        dp(16) + insetRight,
                        dp(10));
            }
            if (bottomNavBar != null) {
                bottomNavBar.setVisibility(imeOpen ? View.GONE : View.VISIBLE);
                FrameLayout.LayoutParams navLp = (FrameLayout.LayoutParams) bottomNavBar.getLayoutParams();
                int navSideL = dp(18) + insetLeft;
                int navSideR = dp(18) + insetRight;
                int navBot = dp(10) + insetBottom;
                if (navLp.leftMargin != navSideL || navLp.rightMargin != navSideR || navLp.bottomMargin != navBot) {
                    navLp.leftMargin = navSideL;
                    navLp.rightMargin = navSideR;
                    navLp.bottomMargin = navBot;
                    bottomNavBar.setLayoutParams(navLp);
                }
                if (imeOpen) {
                    revealBottomNavBar(false);
                } else {
                    bottomNavBar.refreshHideTranslationPx(resolveBottomNavHideTranslationPx());
                }
            }
            if (bottomDockHost != null) {
                FrameLayout.LayoutParams dockLp = (FrameLayout.LayoutParams) bottomDockHost.getLayoutParams();
                dockLp.leftMargin = dp(16) + insetLeft;
                dockLp.rightMargin = dp(16) + insetRight;
                dockLp.bottomMargin = imeOpen ? (dp(10) + imeBottom) : (dp(76) + insetBottom);
                bottomDockHost.setLayoutParams(dockLp);
                syncBottomDockScrollOffset();
            }
            updateScrollViewportPadding();
            return insets;
        });
    }

    private void updateScrollViewportPadding() {
        int headerH = (topGlassHost != null && topGlassHost.getHeight() > 0)
                ? topGlassHost.getHeight()
                : (insetTop + dp(62));
        boolean imeOpen = imeBottom > insetBottom + dp(44);
        int navClearance = imeOpen ? 0 : dp(78);
        int dockClearance = (bottomDockHost != null && bottomDockHost.getVisibility() == View.VISIBLE)
                ? (bottomDockHost.getHeight() > 0 ? bottomDockHost.getHeight() + dp(14) : dp(112))
                : 0;
        int bottomPad = Math.max(insetBottom, imeBottom) + navClearance + dockClearance + dp(14);
        if (phoneScroll != null) {
            phoneScroll.setPadding(insetLeft, headerH + dp(4), insetRight, bottomPad);
        }
        if (wearScroll != null) {
            wearScroll.setPadding(insetLeft, headerH + dp(4), insetRight, bottomPad);
        }
    }

    private Button disclosure(int label, View details) {
        Button toggle = uiKit.secondaryButton(
                getString(R.string.disclosure, getString(label)),
                () -> details.setVisibility(details.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        toggle.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        return toggle;
    }

    private LinearLayout wearableHeading(TextView title) {
        LinearLayout row = uiKit.row();
        row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button change = uiKit.compactPillButton(getString(R.string.wearable_change), false, this::openDeviceCatalogForSwitch);
        change.setContentDescription(getString(R.string.wearable_choose));
        LinearLayout.LayoutParams changeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        changeLp.setMarginStart(dp(8));
        row.addView(change, changeLp);
        return row;
    }

    private int dp(int size) {
        return uiKit.dp(size);
    }

    private static String value(EditText input) {
        return input.getText().toString();
    }
}
