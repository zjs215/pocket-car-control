package com.otrong.carcontrol.installer;

import android.app.Activity;
import android.content.SharedPreferences;
import android.hardware.usb.UsbDevice;
import android.os.Handler;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Drives Android / Wear OS / ColorOS Watch / HarmonyOS 2-4 Watch APK installation across three adaptive tracks:
 * - Track A: USB OTG charging-cradle direct install + automatic {@code tcpip:5555} wireless activation (domestic OPPO Watch &amp; 4-pin Wear OS cradles)
 * - Track B: Dual-stack Wi-Fi / SoftAP mDNS auto-discovery (correlating both pairing &amp; connect ports per watch IP) + seamless 6-digit pairing-to-install continuation
 * - Track C: Fast /24 subnet port-5555 auto-scan &amp; Apache-2.0 {@code dadb} daemonless direct connect (HUAWEI WATCH 3/4, Wear OS 2, &amp; OTG-activated OPPO watches)
 */
final class WatchInstallController {
    private static final long AUTO_INSTALL_AFTER_PAIR_WINDOW_MS = 15_000L;
    private static final long NO_BROADCAST_GUIDANCE_DELAY_MS = 8_500L;

    enum Stage {
        PAIR,
        CONNECT
    }

    enum UsbPresentation {
        HIDDEN,
        COMPACT_IDLE,
        ELEVATED_PRIMARY
    }

    interface Host {
        boolean isVisible();
        boolean isWatchSelected();
        WearableProfile selectedWearable();
        BundledPackages packages();
        InstallPackages installPackages();
        GitHubRelease.Updates updates();
        InstallPackages.LocalPackage watchLocalPackage();
        SharedPreferences deviceSettings();
        void refreshUpdates();
        void setStatus(String message);
        void showWearableInstallComplete(InstallTarget installedTarget, String installedVersion, String message);
        default void onWatchVersionProbed(String installedVersion) {}
        int accentColor();
        int secondaryColor();
        default void onOperationTimeoutQuarkGuide(QuarkSoftPrompt.TimeoutGuide guide) {}
        default InstallerMiuixPrimitives.Palette palette() { return InstallerMiuixPrimitives.paletteFor(false, true); }
    }

    private record WatchInstallOutcome(AppUpdate.Installed version, String selectedVersion, String message) {}

    private final Activity activity;
    private final Handler main;
    private final InstallerOperationRunner runner;
    private final Host host;
    private final WatchUsbHelper usbHelper;

    private TextView watchTitleView;
    private TextView watchTipView;
    private LinearLayout usbCardView;
    private TextView usbStatusView;
    private Button usbInstallButton;
    private TextView wirelessDividerView;
    private Button expandWirelessButton;
    private LinearLayout wirelessWorkspaceView;
    private InstallerUiKit.SegmentedCapsuleBar stageTabsView;
    private boolean wirelessManuallyExpanded;
    private LinearLayout pairStagePanel;
    private LinearLayout connectStagePanel;
    private TextView connectStageGuideView;
    private TextView completeBoxBodyView;
    private TextView watchScanStatusView;
    private TextView watchEndpointSummaryView;
    private View topRescanButton;
    private View manualDisclosureView;
    private View bottomRescanButton;
    private LinearLayout watchManualSectionView;
    private TextView watchManualHintView;
    private EditText watchIpInput;
    private EditText watchPairPortInput;
    private EditText watchPairCodeInput;
    private EditText watchConnectPortInput;

    private Stage currentStage = Stage.PAIR;
    private boolean updatingStageTabs;
    private boolean pairEndpointAutoDiscovered;
    private boolean connectEndpointAutoDiscovered;
    private String discoveredPairIp = "";
    private int discoveredPairPort;
    private String discoveredConnectIp = "";
    private int discoveredConnectPort;
    private boolean anyEndpointDiscoveredThisCycle;
    private boolean prefilledLegacyPort;
    private boolean suppressingAutoPairTrigger;
    private boolean programmaticallyUpdatingEndpointInputs;
    private String pendingAutoInstallIp = "";
    private int pendingAutoInstallForbiddenPairPort;
    private long pendingAutoInstallDeadlineMs;

    private WatchDiscovery watchDiscovery;
    private WatchUsbHelper.Snapshot latestUsbSnapshot = new WatchUsbHelper.Snapshot(WatchUsbHelper.State.NONE, null, "");
    private String watchProbeEndpoint = "";
    private boolean watchReading;
    private boolean watchRead;
    private int watchProbeSequence;
    private long lastWatchProbe;
    private AppUpdate.Installed watchedVersion;

    private final Runnable apIsolationGuidanceTimer = new Runnable() {
        @Override
        public void run() {
            if (!host.isVisible() || !host.isWatchSelected() || runner.isBusy()) return;
            if (anyEndpointDiscoveredThisCycle) return;
            if (latestUsbSnapshot.state() != WatchUsbHelper.State.NONE) return;
            if (watchScanStatusView != null) {
                String baseHint = activity.getString(isLegacyDirectWatch()
                        ? R.string.watch_huawei_ap_isolation_hint
                        : R.string.watch_scan_ap_isolation_hint);
                boolean szRunning = InstallerShizukuBridge.isShizukuRunning();
                boolean szReady = szRunning && InstallerShizukuBridge.isShizukuReady();
                watchScanStatusView.setText(InstallerShizukuBridge.formatWatchHotspotGuidance(
                        baseHint, szRunning, szReady));
                if (szRunning) {
                    watchScanStatusView.setTextColor(host.accentColor());
                    watchScanStatusView.setOnClickListener(v -> triggerShizukuHotspotForWatch());
                } else {
                    clearScanStatusClickAction();
                    watchScanStatusView.setTextColor(host.secondaryColor());
                }
            }
        }
    };

    WatchInstallController(Activity activity, Handler main, InstallerOperationRunner runner, Host host) {
        this.activity = activity;
        this.main = main;
        this.runner = runner;
        this.host = host;
        this.usbHelper = new WatchUsbHelper(activity, this::onUsbStateChanged);
    }

    static String formatEndpointKey(String ip, String port) {
        return (ip == null ? "" : ip.trim()) + "|" + (port == null ? "" : port.trim());
    }

    static Stage initialStage(boolean pairedBefore, String savedConnectPort) {
        return initialStage(false, pairedBefore, savedConnectPort);
    }

    static Stage initialStage(boolean legacyDirectPort, boolean pairedBefore, String savedConnectPort) {
        if (legacyDirectPort) return Stage.CONNECT;
        if (pairedBefore) return Stage.CONNECT;
        if (savedConnectPort != null && !savedConnectPort.trim().isEmpty()) return Stage.CONNECT;
        return Stage.PAIR;
    }

    static String resolveInitialConnectPort(boolean legacyDirectPort, String currentPort, String savedPort) {
        String current = currentPort == null ? "" : currentPort.trim();
        if (!current.isEmpty()) return current;
        String saved = savedPort == null ? "" : savedPort.trim();
        if (!saved.isEmpty()) return saved;
        return legacyDirectPort ? Integer.toString(WatchAdb.LEGACY_ADB_PORT) : "";
    }

    static boolean isValidPairingCode(String code) {
        return code != null && code.trim().matches("[0-9]{6}");
    }

    static boolean shouldAutoTriggerPairOnSixDigits(String code, String ip, String pairPort, boolean busy) {
        if (busy || !isValidPairingCode(code)) return false;
        if (ip == null || ip.trim().isEmpty() || pairPort == null || pairPort.trim().isEmpty()) return false;
        try {
            WatchAdb.localIp(ip);
            WatchAdb.port(pairPort);
            return true;
        } catch (IOException | IllegalArgumentException invalid) {
            return false;
        }
    }

    /**
     * Verifies whether a connect port already filled in the form belongs to the just-paired watch IP
     * (preventing a stale port remembered from an earlier Wi-Fi network from causing a false failure).
     */
    static boolean canAutoContinueWithKnownConnectPort(String pairedIp, int pairPort,
                                                       String discoveredConnectIp,
                                                       String connectPortText,
                                                       boolean manuallyEnteredForCurrentIp) {
        if (pairedIp == null || pairedIp.trim().isEmpty()) return false;
        if (connectPortText == null || connectPortText.trim().isEmpty()) return false;
        int connectPort;
        try {
            connectPort = WatchAdb.port(connectPortText);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        if (connectPort == pairPort) return false;
        if (pairedIp.trim().equals(discoveredConnectIp == null ? "" : discoveredConnectIp.trim())) {
            return true;
        }
        return manuallyEnteredForCurrentIp;
    }

    static int resolveWatchTipRes(WearableProfile profile) {
        if (profile == WearableProfile.HUAWEI_WATCH_3_4) return R.string.watch_huawei_tip;
        if (profile == WearableProfile.OPPO_ONEPLUS_WATCH) return R.string.watch_oppo_tip;
        if (profile == WearableProfile.SAMSUNG_GALAXY_WATCH) return R.string.watch_samsung_tip;
        if (profile == WearableProfile.TICWATCH_WEAR_OS) return R.string.watch_ticwatch_tip;
        return R.string.watch_hotspot_tip;
    }

    static int resolveCompleteBoxBodyRes(WearableProfile profile) {
        return profile == WearableProfile.OPPO_ONEPLUS_WATCH
                ? R.string.watch_oppo_complete_box_body
                : R.string.watch_complete_box_body;
    }

    static UsbPresentation resolveUsbPresentation(WearableProfile profile, WatchUsbHelper.State usbState) {
        WatchUsbHelper.State state = usbState == null ? WatchUsbHelper.State.NONE : usbState;
        if (state == WatchUsbHelper.State.ADB_READY || state == WatchUsbHelper.State.ATTACHED_NO_ADB) {
            return UsbPresentation.ELEVATED_PRIMARY;
        }
        if (profile != null && profile.usesWirelessOnlyCharging()) {
            return UsbPresentation.HIDDEN;
        }
        return UsbPresentation.COMPACT_IDLE;
    }

    static boolean shouldAutoCollapseWirelessSection(UsbPresentation presentation, boolean manuallyExpanded) {
        return presentation == UsbPresentation.ELEVATED_PRIMARY && !manuallyExpanded;
    }

    private boolean isLegacyDirectWatch() {
        WearableProfile selected = host.selectedWearable();
        return selected != null && selected.usesLegacyDirectAdbPort();
    }

    void bindViews(TextView watchTitleView, TextView watchTipView,
                   LinearLayout usbCardView, TextView usbStatusView, Button usbInstallButton,
                   TextView wirelessDividerView, Button expandWirelessButton, LinearLayout wirelessWorkspaceView,
                   TextView completeBoxBodyView,
                   InstallerUiKit.SegmentedCapsuleBar stageTabsView,
                   LinearLayout pairStagePanel, LinearLayout connectStagePanel, TextView connectStageGuideView,
                   TextView watchScanStatusView, TextView watchEndpointSummaryView,
                   View topRescanButton, View manualDisclosureView, View bottomRescanButton,
                   LinearLayout watchManualSectionView, TextView watchManualHintView,
                   EditText watchIpInput, EditText watchPairPortInput,
                   EditText watchPairCodeInput, EditText watchConnectPortInput) {
        this.watchTitleView = watchTitleView;
        this.watchTipView = watchTipView;
        this.usbCardView = usbCardView;
        this.usbStatusView = usbStatusView;
        this.usbInstallButton = usbInstallButton;
        this.wirelessDividerView = wirelessDividerView;
        this.expandWirelessButton = expandWirelessButton;
        this.wirelessWorkspaceView = wirelessWorkspaceView;
        this.completeBoxBodyView = completeBoxBodyView;
        this.stageTabsView = stageTabsView;
        this.pairStagePanel = pairStagePanel;
        this.connectStagePanel = connectStagePanel;
        this.connectStageGuideView = connectStageGuideView;
        this.watchScanStatusView = watchScanStatusView;
        this.watchEndpointSummaryView = watchEndpointSummaryView;
        this.topRescanButton = topRescanButton;
        this.manualDisclosureView = manualDisclosureView;
        this.bottomRescanButton = bottomRescanButton;
        this.watchManualSectionView = watchManualSectionView;
        this.watchManualHintView = watchManualHintView;
        this.watchIpInput = watchIpInput;
        this.watchPairPortInput = watchPairPortInput;
        this.watchPairCodeInput = watchPairCodeInput;
        this.watchConnectPortInput = watchConnectPortInput;

        if (this.expandWirelessButton != null) {
            this.expandWirelessButton.setOnClickListener(v -> {
                wirelessManuallyExpanded = true;
                refreshUsbCardViews();
            });
        }
        stageTabsView.setOnTabSelectedListener(idx -> {
            if (updatingStageTabs) return;
            setStage(idx == 0 ? Stage.PAIR : Stage.CONNECT);
        });
        watchPairCodeInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (suppressingAutoPairTrigger || currentStage != Stage.PAIR) return;
                String code = s == null ? "" : s.toString().trim();
                String ip = watchIpInput == null ? "" : watchIpInput.getText().toString();
                String pairPort = watchPairPortInput == null ? "" : watchPairPortInput.getText().toString();
                if (shouldAutoTriggerPairOnSixDigits(code, ip, pairPort, runner.isBusy())) {
                    host.setStatus(activity.getString(R.string.watch_auto_pairing_and_installing));
                    pairWatch(true);
                }
            }
        });
        applySelectedProfile();
    }

    void applySelectedProfile() {
        WearableProfile profile = host.selectedWearable();
        boolean legacy = profile != null && profile.usesLegacyDirectAdbPort();
        if (watchTitleView != null) {
            watchTitleView.setText(profile != null && profile.isAndroidWatchApk()
                    ? profile.label : R.string.watch_5);
        }
        if (watchTipView != null) {
            watchTipView.setText(resolveWatchTipRes(profile));
        }
        if (completeBoxBodyView != null) {
            completeBoxBodyView.setText(resolveCompleteBoxBodyRes(profile));
        }
        if (connectStageGuideView != null) {
            connectStageGuideView.setText(legacy
                    ? R.string.watch_huawei_connect_guide
                    : R.string.watch_connect_stage_guide);
        }
        if (stageTabsView != null) {
            stageTabsView.setVisibility(legacy ? View.GONE : View.VISIBLE);
        }
        if (topRescanButton != null) {
            topRescanButton.setVisibility(View.VISIBLE);
        }
        if (bottomRescanButton != null) {
            bottomRescanButton.setVisibility(View.VISIBLE);
        }
        if (manualDisclosureView != null) {
            manualDisclosureView.setVisibility(legacy ? View.GONE : View.VISIBLE);
        }

        String savedPort = host.deviceSettings().getString("watchPort", "").trim();
        if (watchConnectPortInput != null) {
            String currentPort = watchConnectPortInput.getText().toString().trim();
            if (legacy) {
                String resolved = resolveInitialConnectPort(true, currentPort, savedPort);
                if (!resolved.equals(currentPort)) {
                    prefilledLegacyPort = savedPort.isEmpty();
                    setInputProgrammatically(watchConnectPortInput, resolved);
                }
            } else if (prefilledLegacyPort && savedPort.isEmpty()
                    && Integer.toString(WatchAdb.LEGACY_ADB_PORT).equals(currentPort)) {
                prefilledLegacyPort = false;
                setInputProgrammatically(watchConnectPortInput, "");
            }
        }

        if (watchManualSectionView != null) {
            watchManualSectionView.setVisibility(legacy ? View.VISIBLE : View.GONE);
        }
        if (watchScanStatusView != null) {
            if (legacy) {
                watchScanStatusView.setText(R.string.watch_huawei_direct_status);
                watchScanStatusView.setTextColor(host.accentColor());
            } else {
                watchScanStatusView.setText(R.string.watch_scan_idle);
                watchScanStatusView.setTextColor(host.secondaryColor());
            }
        }

        refreshUsbCardViews();
        Stage initial = initialStage(
                legacy,
                host.deviceSettings().getBoolean("watchPaired", false),
                savedPort);
        setStage(initial);
    }

    private void onUsbStateChanged(WatchUsbHelper.Snapshot snapshot) {
        this.latestUsbSnapshot = snapshot == null
                ? new WatchUsbHelper.Snapshot(WatchUsbHelper.State.NONE, null, "")
                : snapshot;
        if (this.latestUsbSnapshot.state() == WatchUsbHelper.State.NONE) {
            this.wirelessManuallyExpanded = false;
        }
        refreshUsbCardViews();
    }

    private void refreshUsbCardViews() {
        if (usbCardView == null || usbStatusView == null) return;
        WearableProfile profile = host.selectedWearable();
        UsbPresentation mode = resolveUsbPresentation(profile, latestUsbSnapshot.state());
        boolean collapseWireless = shouldAutoCollapseWirelessSection(mode, wirelessManuallyExpanded);

        if (wirelessWorkspaceView != null) {
            wirelessWorkspaceView.setVisibility(collapseWireless ? View.GONE : View.VISIBLE);
        }
        if (expandWirelessButton != null) {
            expandWirelessButton.setVisibility(collapseWireless ? View.VISIBLE : View.GONE);
        }
        if (wirelessDividerView != null) {
            wirelessDividerView.setVisibility(mode != UsbPresentation.HIDDEN && !collapseWireless
                    ? View.VISIBLE : View.GONE);
        }

        if (mode == UsbPresentation.HIDDEN) {
            usbCardView.setVisibility(View.GONE);
            return;
        }
        usbCardView.setVisibility(View.VISIBLE);

        switch (latestUsbSnapshot.state()) {
            case ADB_READY -> {
                String label = latestUsbSnapshot.deviceLabel().isEmpty() ? "ADB Watch" : latestUsbSnapshot.deviceLabel();
                usbStatusView.setText(activity.getString(R.string.watch_usb_status_ready, label));
                usbStatusView.setTextColor(host.accentColor());
                if (usbInstallButton != null) {
                    usbInstallButton.setVisibility(View.VISIBLE);
                    usbInstallButton.setEnabled(host.packages() != null && !runner.isBusy());
                }
            }
            case ATTACHED_NO_ADB -> {
                usbStatusView.setText(R.string.watch_usb_status_non_adb);
                usbStatusView.setTextColor(host.accentColor());
                if (usbInstallButton != null) {
                    usbInstallButton.setVisibility(View.VISIBLE);
                    usbInstallButton.setEnabled(host.packages() != null && !runner.isBusy());
                }
            }
            default -> {
                usbStatusView.setText(R.string.watch_usb_compact_idle);
                usbStatusView.setTextColor(host.secondaryColor());
                if (usbInstallButton != null) {
                    usbInstallButton.setVisibility(View.GONE);
                }
            }
        }
    }

    Stage currentStage() {
        return currentStage;
    }

    void setStage(Stage stage) {
        Stage effective = isLegacyDirectWatch() ? Stage.CONNECT : stage;
        this.currentStage = effective;
        if (stageTabsView != null) {
            int targetIdx = effective == Stage.PAIR ? 0 : 1;
            if (stageTabsView.selectedIndex() != targetIdx) {
                updatingStageTabs = true;
                stageTabsView.select(targetIdx, false);
                updatingStageTabs = false;
            }
        }
        if (pairStagePanel != null) {
            pairStagePanel.setVisibility(effective == Stage.PAIR ? View.VISIBLE : View.GONE);
        }
        if (connectStagePanel != null) {
            connectStagePanel.setVisibility(effective == Stage.CONNECT ? View.VISIBLE : View.GONE);
        }
        if (watchPairPortInput != null) {
            watchPairPortInput.setVisibility(effective == Stage.PAIR ? View.VISIBLE : View.GONE);
        }
        if (watchConnectPortInput != null) {
            watchConnectPortInput.setVisibility(effective == Stage.CONNECT ? View.VISIBLE : View.GONE);
        }
        if (watchManualHintView != null) {
            if (isLegacyDirectWatch()) {
                watchManualHintView.setText(R.string.watch_huawei_manual_hint);
            } else {
                watchManualHintView.setText(effective == Stage.PAIR
                        ? R.string.watch_manual_pair_hint
                        : R.string.watch_manual_connect_hint);
            }
        }
        refreshEndpointSummary();
    }

    void refreshEndpointSummary() {
        if (watchEndpointSummaryView == null || watchIpInput == null || watchConnectPortInput == null) return;
        String ip = watchIpInput.getText().toString().trim();
        String port = watchConnectPortInput.getText().toString().trim();
        if (!ip.isEmpty() && !port.isEmpty()) {
            watchEndpointSummaryView.setText(activity.getString(
                    connectEndpointAutoDiscovered ? R.string.watch_endpoint_ready : R.string.watch_endpoint_saved,
                    ip, port));
            watchEndpointSummaryView.setTextColor(
                    connectEndpointAutoDiscovered ? host.accentColor() : host.secondaryColor());
        } else {
            watchEndpointSummaryView.setText(isLegacyDirectWatch()
                    ? R.string.watch_huawei_endpoint_waiting
                    : R.string.watch_endpoint_waiting);
            watchEndpointSummaryView.setTextColor(host.secondaryColor());
        }
    }

    void onManualEndpointEdited() {
        if (programmaticallyUpdatingEndpointInputs) return;
        connectEndpointAutoDiscovered = false;
        discoveredConnectIp = "";
        discoveredConnectPort = 0;
        prefilledLegacyPort = false;
        refreshEndpointSummary();
    }

    private void setInputProgrammatically(EditText input, String value) {
        if (input == null) return;
        String next = value == null ? "" : value;
        if (next.equals(input.getText().toString())) return;
        programmaticallyUpdatingEndpointInputs = true;
        try {
            input.setText(next);
        } finally {
            programmaticallyUpdatingEndpointInputs = false;
        }
    }

    String watchEndpoint() {
        if (watchIpInput == null || watchConnectPortInput == null) return "|";
        return formatEndpointKey(watchIpInput.getText().toString(), watchConnectPortInput.getText().toString());
    }

    boolean matchesProbedEndpoint() {
        return watchEndpoint().equals(watchProbeEndpoint);
    }

    boolean isWatchReading() {
        return watchReading;
    }

    boolean isWatchRead() {
        return watchRead;
    }

    AppUpdate.Installed watchedVersion() {
        return watchedVersion;
    }

    private boolean isWatchPairedBefore() {
        return host.deviceSettings().getBoolean("watchPaired", false)
                || !host.deviceSettings().getString("watchPort", "").isEmpty();
    }

    void startDiscovery() {
        usbHelper.start();
        boolean legacyOnly = isLegacyDirectWatch();
        if (watchDiscovery == null) {
            watchDiscovery = new WatchDiscovery(activity.getApplicationContext(), new WatchDiscovery.Listener() {
                @Override public void onEndpointFound(WatchDiscovery.Endpoint endpoint) {
                    onEndpointDiscovered(endpoint);
                }

                @Override public void onPairingServiceLost(String serviceName) {
                    if (!host.isVisible() || !host.isWatchSelected()) return;
                    pairEndpointAutoDiscovered = false;
                    discoveredPairIp = "";
                    discoveredPairPort = 0;
                }

                @Override public void onDiscoveryFailed() {
                    main.removeCallbacks(apIsolationGuidanceTimer);
                    if (watchScanStatusView != null) {
                        watchScanStatusView.setText(R.string.watch_scan_failed);
                        watchScanStatusView.setTextColor(host.secondaryColor());
                    }
                }
            });
        }
        anyEndpointDiscoveredThisCycle = false;
        if (watchScanStatusView != null) {
            clearScanStatusClickAction();
            watchScanStatusView.setText(legacyOnly ? R.string.watch_huawei_direct_status : R.string.watch_scan_running);
            watchScanStatusView.setTextColor(legacyOnly ? host.accentColor() : host.secondaryColor());
        }
        scheduleApIsolationGuidanceTimer();
        watchDiscovery.start(!legacyOnly, true);
    }

    void rescan() {
        usbHelper.notifySnapshot();
        pairEndpointAutoDiscovered = false;
        discoveredPairIp = "";
        discoveredPairPort = 0;
        anyEndpointDiscoveredThisCycle = false;
        boolean legacyOnly = isLegacyDirectWatch();
        if (watchDiscovery == null) {
            startDiscovery();
            return;
        }
        if (watchScanStatusView != null) {
            clearScanStatusClickAction();
            watchScanStatusView.setText(legacyOnly ? R.string.watch_huawei_direct_status : R.string.watch_scan_running);
            watchScanStatusView.setTextColor(legacyOnly ? host.accentColor() : host.secondaryColor());
        }
        scheduleApIsolationGuidanceTimer();
        watchDiscovery.restart(!legacyOnly, true);
    }

    void stopDiscovery() {
        main.removeCallbacks(apIsolationGuidanceTimer);
        usbHelper.stop();
        if (watchDiscovery != null) watchDiscovery.stop();
    }

    private void clearScanStatusClickAction() {
        if (watchScanStatusView != null) {
            watchScanStatusView.setOnClickListener(null);
            watchScanStatusView.setClickable(false);
        }
    }

    private void triggerShizukuHotspotForWatch() {
        if (runner.isBusy()) return;
        if (!InstallerShizukuBridge.isShizukuReady()) {
            if (InstallerShizukuBridge.requestPermissionIfNeeded()) {
                host.setStatus("请在弹出的 Shizuku 授权框点击允许，随后再点一次即可一键开启手机热点。");
            } else {
                InstallerShizukuBridge.openSystemHotspotSettings(activity);
            }
            return;
        }
        runner.runOperation("正在通过 Shizuku 开启手机热点", 12, false,
                op -> Boolean.valueOf(InstallerShizukuBridge.tryStartWifiHotspotViaShizuku()),
                started -> {
                    if (Boolean.TRUE.equals(started)) {
                        host.setStatus("已开启手机个人热点：请将手表 WLAN 连接至此手机热点并打开无线调试，正在自动重新扫描…");
                        main.postDelayed(this::rescan, 1500L);
                    } else {
                        host.setStatus("当前系统限制后台直开热点，已为你打开系统热点设置；开启后手表连入即可自动发现。");
                        InstallerShizukuBridge.openSystemHotspotSettings(activity);
                    }
                },
                ignored -> {},
                err -> {
                    host.setStatus("已为你打开系统个人热点设置页；开启后将手表连入即可自动发现。");
                    InstallerShizukuBridge.openSystemHotspotSettings(activity);
                });
    }

    private void scheduleApIsolationGuidanceTimer() {
        main.removeCallbacks(apIsolationGuidanceTimer);
        main.postDelayed(apIsolationGuidanceTimer, NO_BROADCAST_GUIDANCE_DELAY_MS);
    }

    private void onEndpointDiscovered(WatchDiscovery.Endpoint endpoint) {
        if (!host.isVisible() || !host.isWatchSelected()) return;
        boolean legacyDirect = isLegacyDirectWatch();
        if (legacyDirect && endpoint.port() != WatchAdb.LEGACY_ADB_PORT) return;

        anyEndpointDiscoveredThisCycle = true;
        main.removeCallbacks(apIsolationGuidanceTimer);
        clearScanStatusClickAction();

        String previousIp = watchIpInput.getText().toString().trim();
        if (!endpoint.ip().equals(previousIp)) {
            setInputProgrammatically(watchIpInput, endpoint.ip());
            // Clear stale cross-host connect port from an older Wi-Fi network unless it also came from this IP.
            if (!endpoint.ip().equals(discoveredConnectIp) && !legacyDirect && endpoint.pairing()) {
                connectEndpointAutoDiscovered = false;
                setInputProgrammatically(watchConnectPortInput, "");
            }
        }
        String portText = Integer.toString(endpoint.port());
        if (endpoint.pairing()) {
            pairEndpointAutoDiscovered = true;
            discoveredPairIp = endpoint.ip();
            discoveredPairPort = endpoint.port();
            setInputProgrammatically(watchPairPortInput, portText);
            if (currentStage != Stage.PAIR) {
                setStage(Stage.PAIR);
            }
            if (endpoint.ip().equals(discoveredConnectIp) && discoveredConnectPort > 0
                    && discoveredConnectPort != endpoint.port()) {
                watchScanStatusView.setText(activity.getString(
                        R.string.watch_scan_found_pair_and_connect,
                        endpoint.ip(), endpoint.port(), discoveredConnectPort));
            } else {
                watchScanStatusView.setText(activity.getString(
                        R.string.watch_scan_found_pair, endpoint.ip(), endpoint.port()));
            }
            watchScanStatusView.setTextColor(host.accentColor());
            String existingCode = watchPairCodeInput.getText().toString().trim();
            if (existingCode.isEmpty()) {
                watchPairCodeInput.requestFocus();
            } else if (shouldAutoTriggerPairOnSixDigits(existingCode, endpoint.ip(), portText, runner.isBusy())) {
                pairWatch(true);
            }
        } else {
            discoveredConnectIp = endpoint.ip();
            discoveredConnectPort = endpoint.port();
            connectEndpointAutoDiscovered = true;
            setInputProgrammatically(watchConnectPortInput, portText);
            refreshEndpointSummary();

            if (endpoint.port() == WatchAdb.LEGACY_ADB_PORT) {
                // Discovering port 5555 means HarmonyOS 2-4, Wear OS 2, or an OTG-activated OPPO Watch:
                // jump directly to CONNECT stage so the user can install in 1 tap via dadb without 6-digit pairing.
                if (currentStage != Stage.CONNECT && !pairEndpointAutoDiscovered) {
                    setStage(Stage.CONNECT);
                }
                watchScanStatusView.setText(activity.getString(R.string.watch_scan_found_legacy_5555, endpoint.ip()));
                watchScanStatusView.setTextColor(host.accentColor());
                return;
            }

            if (shouldAutoContinuePendingInstall(endpoint)) {
                clearPendingAutoInstall();
                watchScanStatusView.setText(activity.getString(
                        R.string.watch_scan_found_connect, endpoint.ip(), endpoint.port()));
                watchScanStatusView.setTextColor(host.accentColor());
                installWatch(false);
                return;
            }

            if (currentStage == Stage.PAIR) {
                if (pairEndpointAutoDiscovered && endpoint.ip().equals(discoveredPairIp) && discoveredPairPort > 0) {
                    watchScanStatusView.setText(activity.getString(
                            R.string.watch_scan_found_pair_and_connect,
                            endpoint.ip(), discoveredPairPort, endpoint.port()));
                    watchScanStatusView.setTextColor(host.accentColor());
                } else if (!pairEndpointAutoDiscovered) {
                    watchScanStatusView.setText(activity.getString(
                            R.string.watch_scan_found_host_need_pair_dialog, endpoint.ip()));
                    watchScanStatusView.setTextColor(host.accentColor());
                }
            } else {
                watchScanStatusView.setText(activity.getString(
                        R.string.watch_scan_found_connect, endpoint.ip(), endpoint.port()));
                watchScanStatusView.setTextColor(host.accentColor());
                if (isWatchPairedBefore()) {
                    probeDiscoveredConnectEndpoint();
                }
            }
        }
    }

    private boolean shouldAutoContinuePendingInstall(WatchDiscovery.Endpoint endpoint) {
        if (endpoint == null || endpoint.pairing() || runner.isBusy()) return false;
        if (pendingAutoInstallIp.isEmpty() || SystemClock.elapsedRealtime() > pendingAutoInstallDeadlineMs) {
            clearPendingAutoInstall();
            return false;
        }
        return pendingAutoInstallIp.equals(endpoint.ip())
                && endpoint.port() != pendingAutoInstallForbiddenPairPort;
    }

    private void clearPendingAutoInstall() {
        pendingAutoInstallIp = "";
        pendingAutoInstallForbiddenPairPort = 0;
        pendingAutoInstallDeadlineMs = 0;
    }

    void pairWatch() {
        pairWatch(true);
    }

    void pairWatch(boolean autoInstallAfterPair) {
        if (runner.isBusy()) return;
        String rawCode = watchPairCodeInput.getText().toString().trim();
        if (!isValidPairingCode(rawCode)) {
            watchPairCodeInput.setError("请输入手表显示的 6 位数字配对码");
            watchPairCodeInput.requestFocus();
            return;
        }
        final String ip;
        final int pairPort;
        try {
            ip = WatchAdb.localIp(watchIpInput.getText().toString());
            pairPort = WatchAdb.port(watchPairPortInput.getText().toString());
        } catch (IOException | IllegalArgumentException invalid) {
            revealManualInputs(Stage.PAIR);
            boolean missingEndpoint = watchIpInput.getText().toString().trim().isEmpty()
                    || watchPairPortInput.getText().toString().trim().isEmpty();
            host.setStatus(missingEndpoint
                    ? activity.getString(R.string.watch_missing_pair_endpoint)
                    : invalid.getMessage());
            return;
        }
        final char[] pinChars = rawCode.toCharArray();
        suppressingAutoPairTrigger = true;
        watchPairCodeInput.setText("");
        suppressingAutoPairTrigger = false;

        String savedIpBeforePair = host.deviceSettings().getString("watchIp", "").trim();
        boolean manuallyEnteredForSameIp = !connectEndpointAutoDiscovered
                && !savedIpBeforePair.equals(ip);

        runner.runOperation("正在与手表安全配对", 40, false,
                operation -> {
                    try (WatchAdb adb = new WatchAdb(activity.getApplicationContext())) {
                        operation.attach(adb);
                        if (!adb.pairWithPin(ip, pairPort, pinChars)) {
                            throw new InstallFailure("手表拒绝配对：请确认配对前已临时关闭手表蓝牙保持 WLAN 在线，重新点开「使用配对码配对设备」后重试。");
                        }
                        return ip;
                    } finally {
                        WatchTransportCompliance.wipeSecret(pinChars);
                    }
                },
                pairedIp -> {
                    pairEndpointAutoDiscovered = false;
                    discoveredPairIp = "";
                    discoveredPairPort = 0;
                    host.deviceSettings().edit()
                            .putBoolean("watchPaired", true)
                            .putString("watchIp", pairedIp)
                            .apply();
                    if (watchManualSectionView != null) {
                        watchManualSectionView.setVisibility(View.GONE);
                    }
                    setStage(Stage.CONNECT);

                    String knownConnectPort = watchConnectPortInput == null
                            ? "" : watchConnectPortInput.getText().toString().trim();
                    boolean validDistinctConnectPort = canAutoContinueWithKnownConnectPort(
                            pairedIp, pairPort, discoveredConnectIp, knownConnectPort, manuallyEnteredForSameIp);
                    if (!validDistinctConnectPort && !knownConnectPort.isEmpty() && !pairedIp.equals(discoveredConnectIp)) {
                        setInputProgrammatically(watchConnectPortInput, "");
                        refreshEndpointSummary();
                    }

                    if (autoInstallAfterPair && validDistinctConnectPort && host.packages() != null) {
                        clearPendingAutoInstall();
                        installWatch(false);
                        return;
                    }
                    if (autoInstallAfterPair && host.packages() != null) {
                        pendingAutoInstallIp = pairedIp;
                        pendingAutoInstallForbiddenPairPort = pairPort;
                        pendingAutoInstallDeadlineMs = SystemClock.elapsedRealtime() + AUTO_INSTALL_AFTER_PAIR_WINDOW_MS;
                    }
                    rescan();
                    host.setStatus(activity.getString(R.string.watch_paired));
                    if (validDistinctConnectPort) {
                        probeDiscoveredConnectEndpoint();
                    }
                },
                ignored -> WatchTransportCompliance.wipeSecret(pinChars),
                failure -> {
                    WatchTransportCompliance.wipeSecret(pinChars);
                    String safeFailure = WatchTransportCompliance.scrubSensitiveText(
                            InstallerOperationRunner.failureMessage(failure,
                                    "配对失败：请确认 1. 配对前已临时关闭手表蓝牙保持 WLAN 在线；2. 手表配对码弹窗仍保持亮屏；3. 若遇公共 Wi-Fi AP 隔离请切换手机个人热点。"));
                    host.setStatus(safeFailure);
                    QuarkSoftPrompt.TimeoutGuide guide = QuarkSoftPrompt.evaluateTimeoutGuide(
                            QuarkSoftPrompt.TimeoutScope.WEAR_WATCH_APK, false, "", failure);
                    if (guide != null && autoInstallAfterPair) {
                        host.onOperationTimeoutQuarkGuide(guide);
                    }
                },
                lastStage -> {
                    WatchTransportCompliance.wipeSecret(pinChars);
                    QuarkSoftPrompt.TimeoutGuide guide = QuarkSoftPrompt.evaluateTimeoutGuide(
                            QuarkSoftPrompt.TimeoutScope.WEAR_WATCH_APK, true, lastStage, null);
                    host.setStatus(guide != null ? guide.statusFallback() : "手表配对等待超时，请确认手表亮屏后重试。");
                    if (guide != null && autoInstallAfterPair) {
                        host.onOperationTimeoutQuarkGuide(guide);
                    }
                });
    }

    void installWatchViaUsb() {
        installWatchViaUsb(false);
    }

    private void installWatchViaUsb(boolean uninstallExistingFirst) {
        if (host.packages() == null || runner.isBusy()) return;
        usbHelper.notifySnapshot();
        usbHelper.withPermittedDevice(
                usbDevice -> runUsbInstallOperation(usbDevice, uninstallExistingFirst),
                () -> host.setStatus("未获得手机 USB 访问授权：请在系统弹窗中点击「确定」允许车控安装助手访问充电底座。"),
                () -> {
                    WatchUsbHelper.Snapshot snap = usbHelper.currentSnapshot();
                    if (snap.state() == WatchUsbHelper.State.ATTACHED_NO_ADB) {
                        host.setStatus(activity.getString(R.string.watch_usb_status_non_adb));
                    } else {
                        host.setStatus("未检测到手表 USB 调试连接：请把手表放上原装 4 触点数据充电底座插到本手机口，开启手表「开发者选项 → USB 调试」并将手表 USB 用途设为「传输文件」。");
                    }
                });
    }

    private void runUsbInstallOperation(UsbDevice usbDevice, boolean uninstallExistingFirst) {
        if (host.packages() == null || runner.isBusy()) return;
        performGentleHaptic();
        clearPendingAutoInstall();
        GitHubRelease.Release release = host.updates().forTarget(InstallTarget.WATCH);
        InstallPackages.LocalPackage local = host.watchLocalPackage();
        WearableProfile selectedProfile = host.selectedWearable();
        int fallbackLabelRes = selectedProfile != null && selectedProfile.isAndroidWatchApk()
                ? selectedProfile.label : R.string.oppo_oneplus_watch;
        watchProbeSequence++;
        watchReading = false;
        runner.runOperation("正在准备 USB 底座直装手表 APK", 140, false,
                operation -> {
                    InstallPackages.Selected selected = host.installPackages().resolve(
                            InstallTarget.WATCH, release, local, operation::report);
                    try (WatchAdb adb = new WatchAdb(activity.getApplicationContext())) {
                        operation.attach(adb);
                        WatchAdb.UsbResult result = adb.installViaUsb(
                                activity.getApplicationContext(), usbDevice, uninstallExistingFirst,
                                selected.bytes(), selected.versionCode(), operation::report);
                        SharedPreferences.Editor editor = host.deviceSettings().edit()
                                .putString("target", InstallTarget.WATCH.name())
                                .putBoolean("watchPaired", true);
                        if (result.tcpip5555Enabled()) {
                            editor.putString("watchPort", Integer.toString(WatchAdb.LEGACY_ADB_PORT));
                            if (!result.watchWifiIp().isEmpty()) {
                                editor.putString("watchIp", result.watchWifiIp());
                            }
                        }
                        editor.apply();

                        String model = result.model().isEmpty() || result.model().length() > 48
                                ? activity.getString(fallbackLabelRes) : result.model();
                        AppUpdate.Installed version = result.versionChecked()
                                ? new AppUpdate.Installed(selected.version(), selected.versionCode()) : null;
                        String ipNote = result.watchWifiIp().isEmpty() ? "" : "（" + result.watchWifiIp() + ":5555）";
                        String detail = result.tcpip5555Enabled()
                                ? activity.getString(R.string.watch_confirmed_usb_tcpip, model, ipNote)
                                : (result.versionChecked()
                                ? activity.getString(R.string.watch_confirmed, model)
                                : activity.getString(R.string.watch_accepted));
                        String message = appendSelfUpdateGrantNote(
                                selected.label() + "\n" + detail,
                                result.selfUpdatePermissionGranted());
                        return new WatchInstallOutcome(version, selected.isLocal() ? "" : selected.version(), message);
                    }
                },
                outcome -> {
                    String savedIp = host.deviceSettings().getString("watchIp", "").trim();
                    String savedPort = host.deviceSettings().getString("watchPort", "").trim();
                    if (!savedIp.isEmpty()) setInputProgrammatically(watchIpInput, savedIp);
                    if (!savedPort.isEmpty()) setInputProgrammatically(watchConnectPortInput, savedPort);
                    refreshEndpointSummary();
                    acceptWatchVersion(watchEndpoint(), outcome.version() != null, outcome.version());
                    host.showWearableInstallComplete(InstallTarget.WATCH, outcome.selectedVersion(), outcome.message());
                },
                ignored -> {},
                failure -> {
                    if (!uninstallExistingFirst && failure instanceof InstallFailure inf && inf.isSignatureConflict()) {
                        promptSignatureConflictReinstall(() -> installWatchViaUsb(true));
                        return;
                    }
                    host.setStatus(WatchTransportCompliance.scrubSensitiveText(
                            InstallerOperationRunner.failureMessage(failure,
                                    "USB 底座安装未完成：请确认手表处于全智能模式、已开启「开发者选项 → USB 调试」、手表 USB 用途选为「传输文件」，并在手表弹窗中勾选「始终允许」。")));
                    QuarkSoftPrompt.TimeoutGuide guide = QuarkSoftPrompt.evaluateTimeoutGuide(
                            QuarkSoftPrompt.TimeoutScope.WEAR_WATCH_APK, false, "", failure);
                    if (guide != null) host.onOperationTimeoutQuarkGuide(guide);
                },
                lastStage -> {
                    QuarkSoftPrompt.TimeoutGuide guide = QuarkSoftPrompt.evaluateTimeoutGuide(
                            QuarkSoftPrompt.TimeoutScope.WEAR_WATCH_APK, true, lastStage, null);
                    host.setStatus(guide != null ? guide.statusFallback() : "USB 底座安装手表 APK 超时。");
                    if (guide != null) host.onOperationTimeoutQuarkGuide(guide);
                });
    }

    void installWatch() {
        installWatch(false);
    }

    private void installWatch(boolean uninstallExistingFirst) {
        if (host.packages() == null || runner.isBusy()) return;
        clearPendingAutoInstall();
        final String ip;
        final int port;
        boolean legacySelected = isLegacyDirectWatch();
        try {
            ip = WatchAdb.localIp(watchIpInput.getText().toString());
            port = WatchAdb.port(watchConnectPortInput.getText().toString());
        } catch (IOException | IllegalArgumentException invalid) {
            revealManualInputs(Stage.CONNECT);
            boolean missingEndpoint = watchIpInput.getText().toString().trim().isEmpty()
                    || watchConnectPortInput.getText().toString().trim().isEmpty();
            host.setStatus(missingEndpoint
                    ? activity.getString(legacySelected
                            ? R.string.watch_huawei_missing_endpoint
                            : R.string.watch_missing_connect_endpoint)
                    : invalid.getMessage());
            return;
        }
        boolean legacyPrompt = legacySelected || port == WatchAdb.LEGACY_ADB_PORT;
        if (legacyPrompt) {
            performGentleHaptic();
        }
        String endpoint = watchEndpoint();
        GitHubRelease.Release release = host.updates().forTarget(InstallTarget.WATCH);
        InstallPackages.LocalPackage local = host.watchLocalPackage();
        WearableProfile selectedProfile = host.selectedWearable();
        int fallbackLabelRes = selectedProfile != null && selectedProfile.isAndroidWatchApk()
                ? selectedProfile.label : R.string.watch_5;
        watchProbeSequence++;
        watchReading = false;
        runner.runOperation("正在准备手表 APK", 140, false,
                operation -> {
                    InstallPackages.Selected selected = host.installPackages().resolve(
                            InstallTarget.WATCH, release, local, operation::report);
                    try (WatchAdb adb = new WatchAdb(activity.getApplicationContext())) {
                        operation.attach(adb);
                        WatchAdb.Result result = adb.install(ip, port, legacyPrompt, uninstallExistingFirst,
                                selected.bytes(), selected.versionCode(), operation::report);
                        host.deviceSettings().edit()
                                .putString("target", InstallTarget.WATCH.name())
                                .putBoolean("watchPaired", true)
                                .putString("watchIp", ip)
                                .putString("watchPort", Integer.toString(port))
                                .apply();
                        String model = result.model().isEmpty() || result.model().length() > 48
                                ? activity.getString(fallbackLabelRes) : result.model();
                        AppUpdate.Installed version = result.versionChecked()
                                ? new AppUpdate.Installed(selected.version(), selected.versionCode()) : null;
                        String message = appendSelfUpdateGrantNote(
                                selected.label() + "\n" + (result.versionChecked()
                                        ? activity.getString(R.string.watch_confirmed, model)
                                        : activity.getString(R.string.watch_accepted)),
                                result.selfUpdatePermissionGranted());
                        return new WatchInstallOutcome(version, selected.isLocal() ? "" : selected.version(), message);
                    }
                }, outcome -> {
                    if (watchManualSectionView != null && !legacySelected) {
                        watchManualSectionView.setVisibility(View.GONE);
                    }
                    acceptWatchVersion(endpoint, outcome.version() != null, outcome.version());
                    host.showWearableInstallComplete(InstallTarget.WATCH, outcome.selectedVersion(), outcome.message());
                }, ignored -> {}, failure -> {
                    if (!uninstallExistingFirst && failure instanceof InstallFailure inf && inf.isSignatureConflict()) {
                        promptSignatureConflictReinstall(() -> installWatch(true));
                        return;
                    }
                    revealManualInputs(Stage.CONNECT);
                    host.setStatus(WatchTransportCompliance.scrubSensitiveText(
                            InstallerOperationRunner.failureMessage(failure,
                                    activity.getString(legacyPrompt
                                            ? R.string.watch_huawei_connect_failed_guide
                                            : R.string.watch_connect_failed_guide))));
                    QuarkSoftPrompt.TimeoutGuide guide = QuarkSoftPrompt.evaluateTimeoutGuide(
                            QuarkSoftPrompt.TimeoutScope.WEAR_WATCH_APK, false, "", failure);
                    if (guide != null) host.onOperationTimeoutQuarkGuide(guide);
                },
                lastStage -> {
                    revealManualInputs(Stage.CONNECT);
                    QuarkSoftPrompt.TimeoutGuide guide = QuarkSoftPrompt.evaluateTimeoutGuide(
                            QuarkSoftPrompt.TimeoutScope.WEAR_WATCH_APK, true, lastStage, null);
                    host.setStatus(guide != null ? guide.statusFallback() : "无线安装手表 APK 超时。");
                    if (guide != null) host.onOperationTimeoutQuarkGuide(guide);
                });
    }

    static String appendSelfUpdateGrantNote(String baseMessage, boolean granted) {
        String clean = baseMessage == null ? "" : baseMessage;
        if (!granted) return clean;
        return clean + "\n✓ 已同步开启表端应用内自更新权限（后续升级免无线调试）";
    }

    static String describeSelfUpdateGrantResult(String fallbackModel, WatchAdb.SelfUpdateGrantResult result) {
        String safeFallback = fallbackModel == null || fallbackModel.trim().isEmpty() ? "智能手表" : fallbackModel.trim();
        if (result == null) {
            return "未能确认手表自更新权限状态，请重试。";
        }
        String rawModel = result.model() == null ? "" : result.model().trim();
        String model = rawModel.isEmpty() || rawModel.length() > 48 ? safeFallback : rawModel;
        AppUpdate.Installed inst = result.installed();
        String verLabel = inst == null || inst.version().isEmpty()
                ? (inst == null ? "" : "#" + inst.code())
                : "v" + inst.version() + " (#" + inst.code() + ")";
        return switch (result.status()) {
            case GRANTED -> "✓ 已为 " + model + (verLabel.isEmpty() ? "" : " · " + verLabel)
                    + " 激活表端应用内自更新权限！后续升级可直接在手机「口袋车控 → 穿戴」或手表设置内一键完成，无需再开无线调试。";
            case APP_NOT_INSTALLED -> model + " 尚未安装腕上车控：请直接点击上方「安装或更新」（安装过程中会自动为您开启自更新权限）。";
            case OLD_WATCH_APK_MISSING_PERMISSION -> model + " 当前已装版本"
                    + (verLabel.isEmpty() ? "" : "（" + verLabel + "）")
                    + "暂未包含应用内自更新模块：请点击上方「安装或更新」刷入支持自更新的新版手表包，刷入时将自动激活权限。";
            case ROM_RESTRICTED -> model + " 固件未放行 appops 自动授权：如手表升级时提示未知来源限制，请在手表「设置 → 安全 / 开发者选项」开启允许安装外部来源应用。";
        };
    }

    void grantSelfUpdatePermission() {
        if (runner.isBusy()) return;
        if (latestUsbSnapshot.state() == WatchUsbHelper.State.ADB_READY) {
            usbHelper.withPermittedDevice(
                    this::runUsbGrantSelfUpdateOperation,
                    () -> host.setStatus("未获得手机 USB 访问授权：请在系统弹窗中点击「确定」允许访问充电底座。"),
                    this::runWirelessGrantSelfUpdateOperation);
            return;
        }
        runWirelessGrantSelfUpdateOperation();
    }

    private void runUsbGrantSelfUpdateOperation(UsbDevice usbDevice) {
        if (runner.isBusy()) return;
        performGentleHaptic();
        WearableProfile selectedProfile = host.selectedWearable();
        String fallbackModel = activity.getString(selectedProfile != null && selectedProfile.isAndroidWatchApk()
                ? selectedProfile.label : R.string.oppo_oneplus_watch);
        runner.runOperation("正在通过 USB 底座激活手表自更新权限", 35, false,
                operation -> {
                    try (WatchAdb adb = new WatchAdb(activity.getApplicationContext())) {
                        operation.attach(adb);
                        return adb.grantSelfUpdatePermissionViaUsb(
                                activity.getApplicationContext(), usbDevice, operation::report);
                    }
                },
                result -> {
                    if (result.installed() != null) {
                        acceptWatchVersion(watchEndpoint(), true, result.installed());
                    }
                    host.setStatus(describeSelfUpdateGrantResult(fallbackModel, result));
                },
                ignored -> {},
                failure -> host.setStatus(WatchTransportCompliance.scrubSensitiveText(
                        InstallerOperationRunner.failureMessage(failure,
                                "通过 USB 底座激活自更新权限未完成：请确认手表已开启 USB 调试且勾选「始终允许」。"))));
    }

    private void runWirelessGrantSelfUpdateOperation() {
        if (runner.isBusy()) return;
        final String ip;
        final int port;
        boolean legacySelected = isLegacyDirectWatch();
        try {
            ip = WatchAdb.localIp(watchIpInput.getText().toString());
            port = WatchAdb.port(watchConnectPortInput.getText().toString());
        } catch (IOException | IllegalArgumentException invalid) {
            revealManualInputs(Stage.CONNECT);
            boolean missingEndpoint = watchIpInput.getText().toString().trim().isEmpty()
                    || watchConnectPortInput.getText().toString().trim().isEmpty();
            host.setStatus(missingEndpoint
                    ? activity.getString(legacySelected
                            ? R.string.watch_huawei_missing_endpoint
                            : R.string.watch_missing_connect_endpoint)
                    : invalid.getMessage());
            return;
        }
        boolean legacyPrompt = legacySelected || port == WatchAdb.LEGACY_ADB_PORT;
        if (legacyPrompt) performGentleHaptic();
        String endpoint = watchEndpoint();
        WearableProfile selectedProfile = host.selectedWearable();
        String fallbackModel = activity.getString(selectedProfile != null && selectedProfile.isAndroidWatchApk()
                ? selectedProfile.label : R.string.watch_5);
        runner.runOperation("正在激活手表应用内自更新权限", 35, false,
                operation -> {
                    try (WatchAdb adb = new WatchAdb(activity.getApplicationContext())) {
                        operation.attach(adb);
                        WatchAdb.SelfUpdateGrantResult result = adb.grantSelfUpdatePermission(
                                ip, port, legacyPrompt, operation::report);
                        host.deviceSettings().edit()
                                .putBoolean("watchPaired", true)
                                .putString("watchIp", ip)
                                .putString("watchPort", Integer.toString(port))
                                .apply();
                        return result;
                    }
                },
                result -> {
                    if (result.installed() != null) {
                        acceptWatchVersion(endpoint, true, result.installed());
                    }
                    host.setStatus(describeSelfUpdateGrantResult(fallbackModel, result));
                },
                ignored -> {},
                failure -> {
                    revealManualInputs(Stage.CONNECT);
                    host.setStatus(WatchTransportCompliance.scrubSensitiveText(
                            InstallerOperationRunner.failureMessage(failure,
                                    activity.getString(legacyPrompt
                                            ? R.string.watch_huawei_connect_failed_guide
                                            : R.string.watch_connect_failed_guide))));
                });
    }

    private void promptSignatureConflictReinstall(Runnable onConfirmUninstallAndReinstall) {
        host.setStatus("检测到手表已有不同签名的旧版腕上车控，确认卸载旧版后可一键重装。");
        if (activity.isFinishing() || activity.isDestroyed()) return;
        InstallerBottomSheet.create(activity, host.palette())
                .title(R.string.watch_signature_conflict_title)
                .message(R.string.watch_signature_conflict_body)
                .primaryAction(R.string.watch_uninstall_and_reinstall, onConfirmUninstallAndReinstall)
                .secondaryAction(android.R.string.cancel, null)
                .show();
    }

    private void performGentleHaptic() {
        View target = watchTitleView != null ? watchTitleView : activity.getWindow().getDecorView();
        if (target != null) {
            target.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        }
    }

    private void revealManualInputs(Stage stage) {
        wirelessManuallyExpanded = true;
        refreshUsbCardViews();
        if (currentStage != stage) setStage(stage);
        if (watchManualSectionView != null) {
            watchManualSectionView.setVisibility(View.VISIBLE);
        }
        if (watchIpInput != null && watchIpInput.getText().toString().trim().isEmpty()) {
            watchIpInput.requestFocus();
        } else if (stage == Stage.PAIR && watchPairPortInput != null
                && watchPairPortInput.getText().toString().trim().isEmpty()) {
            watchPairPortInput.requestFocus();
        } else if (stage == Stage.CONNECT && watchConnectPortInput != null
                && watchConnectPortInput.getText().toString().trim().isEmpty()) {
            watchConnectPortInput.requestFocus();
        }
    }

    private void probeDiscoveredConnectEndpoint() {
        String endpoint = watchEndpoint();
        if (endpoint.equals(watchProbeEndpoint) && SystemClock.elapsedRealtime() - lastWatchProbe < 30_000) {
            return;
        }
        probeWatchInternal(false);
    }

    void probeWatch(boolean manual) {
        if (manual && latestUsbSnapshot.state() == WatchUsbHelper.State.ADB_READY) {
            probeWatchViaUsb();
            return;
        }
        if (!manual) {
            String endpoint = watchEndpoint();
            String lastIp = host.deviceSettings().getString("watchIp", "");
            String lastPort = host.deviceSettings().getString("watchPort", "");
            if (lastIp.isEmpty() || lastPort.isEmpty() || !endpoint.equals(formatEndpointKey(lastIp, lastPort))) return;
            if (endpoint.equals(watchProbeEndpoint) && SystemClock.elapsedRealtime() - lastWatchProbe < 30_000) return;
        }
        probeWatchInternal(manual);
    }

    private void probeWatchViaUsb() {
        if (!host.isVisible() || runner.isBusy() || watchReading) return;
        usbHelper.withPermittedDevice(
                usbDevice -> {
                    int sequence = ++watchProbeSequence;
                    String endpoint = watchEndpoint();
                    watchProbeEndpoint = endpoint;
                    watchReading = true;
                    watchRead = false;
                    watchedVersion = null;
                    host.refreshUpdates();
                    runner.versionWorker().execute(() -> {
                        AppUpdate.Installed installed = null;
                        boolean read = false;
                        try (WatchAdb adb = new WatchAdb(activity.getApplicationContext())) {
                            ScheduledFuture<?> timeout = runner.deadlines().schedule(() -> {
                                try {
                                    adb.close();
                                } catch (IOException ignored) {
                                }
                            }, 25, TimeUnit.SECONDS);
                            try {
                                installed = adb.readInstalledViaUsb(activity.getApplicationContext(), usbDevice);
                                read = true;
                            } finally {
                                timeout.cancel(false);
                            }
                        } catch (Exception ignored) {
                        }
                        AppUpdate.Installed result = installed;
                        boolean verified = read;
                        main.post(() -> {
                            if (!activity.isDestroyed() && sequence == watchProbeSequence) {
                                acceptWatchVersion(endpoint, verified, result);
                            }
                        });
                    });
                },
                () -> host.setStatus("未授予 USB 权限，无法通过底座读取手表已装版本。"),
                () -> probeWatchInternal(true));
    }

    private void probeWatchInternal(boolean manual) {
        if (!host.isVisible() || runner.isBusy() || watchReading) return;
        String endpoint = watchEndpoint();
        final String ip;
        final int port;
        try {
            ip = WatchAdb.localIp(watchIpInput.getText().toString());
            port = WatchAdb.port(watchConnectPortInput.getText().toString());
        } catch (IOException | IllegalArgumentException invalid) {
            if (manual) {
                revealManualInputs(Stage.CONNECT);
                host.setStatus(invalid.getMessage());
            }
            return;
        }

        int sequence = ++watchProbeSequence;
        watchProbeEndpoint = endpoint;
        watchReading = true;
        watchRead = false;
        watchedVersion = null;
        host.refreshUpdates();
        runner.versionWorker().execute(() -> {
            AppUpdate.Installed installed = null;
            boolean read = false;
            try (WatchAdb adb = new WatchAdb(activity.getApplicationContext())) {
                ScheduledFuture<?> timeout = runner.deadlines().schedule(() -> {
                    try {
                        adb.close();
                    } catch (IOException ignored) {
                    }
                }, 10, TimeUnit.SECONDS);
                try {
                    installed = adb.readInstalled(ip, port);
                    read = true;
                } finally {
                    timeout.cancel(false);
                }
            } catch (Exception ignored) {
            }
            AppUpdate.Installed result = installed;
            boolean verified = read;
            main.post(() -> {
                if (!activity.isDestroyed() && sequence == watchProbeSequence) {
                    acceptWatchVersion(endpoint, verified, result);
                }
            });
        });
    }

    private void acceptWatchVersion(String endpoint, boolean read, AppUpdate.Installed version) {
        watchProbeEndpoint = endpoint;
        lastWatchProbe = SystemClock.elapsedRealtime();
        watchReading = false;
        watchRead = read;
        watchedVersion = version;
        if (read && version != null && GitHubRelease.isVersion(version.version())) {
            host.onWatchVersionProbed(version.version());
        }
        host.refreshUpdates();
    }
}
