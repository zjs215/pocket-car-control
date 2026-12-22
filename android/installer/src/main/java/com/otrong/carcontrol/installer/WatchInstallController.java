package com.otrong.carcontrol.installer;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.SystemClock;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import java.io.IOException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Drives Android Watch two-stage wireless ADB setup (Stage 1 six-digit pairing and Stage 2
 * wireless connect & APK streaming install), mDNS endpoint auto-capture, and version probing.
 */
final class WatchInstallController {
    enum Stage {
        PAIR,
        CONNECT
    }

    interface Host {
        boolean isVisible();
        boolean isWatchSelected();
        BundledPackages packages();
        InstallPackages installPackages();
        GitHubRelease.Updates updates();
        InstallPackages.LocalPackage watchLocalPackage();
        SharedPreferences deviceSettings();
        void refreshUpdates();
        void setStatus(String message);
        void showWearableInstallComplete(InstallTarget installedTarget, String installedVersion, String message);
        int accentColor();
        int secondaryColor();
    }

    private record WatchInstallOutcome(AppUpdate.Installed version, String selectedVersion, String message) {}

    private final Activity activity;
    private final Handler main;
    private final InstallerOperationRunner runner;
    private final Host host;

    private RadioGroup stageTabsView;
    private RadioButton pairStageTabView;
    private RadioButton connectStageTabView;
    private LinearLayout pairStagePanel;
    private LinearLayout connectStagePanel;
    private TextView watchScanStatusView;
    private TextView watchEndpointSummaryView;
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

    private WatchDiscovery watchDiscovery;
    private String watchProbeEndpoint = "";
    private boolean watchReading;
    private boolean watchRead;
    private int watchProbeSequence;
    private long lastWatchProbe;
    private AppUpdate.Installed watchedVersion;

    WatchInstallController(Activity activity, Handler main, InstallerOperationRunner runner, Host host) {
        this.activity = activity;
        this.main = main;
        this.runner = runner;
        this.host = host;
    }

    static String formatEndpointKey(String ip, String port) {
        return (ip == null ? "" : ip.trim()) + "|" + (port == null ? "" : port.trim());
    }

    static Stage initialStage(boolean pairedBefore, String savedConnectPort) {
        if (pairedBefore) return Stage.CONNECT;
        if (savedConnectPort != null && !savedConnectPort.trim().isEmpty()) return Stage.CONNECT;
        return Stage.PAIR;
    }

    static boolean isValidPairingCode(String code) {
        return code != null && code.trim().matches("[0-9]{6}");
    }

    void bindViews(RadioGroup stageTabsView, RadioButton pairStageTabView, RadioButton connectStageTabView,
                   LinearLayout pairStagePanel, LinearLayout connectStagePanel,
                   TextView watchScanStatusView, TextView watchEndpointSummaryView,
                   LinearLayout watchManualSectionView, TextView watchManualHintView,
                   EditText watchIpInput, EditText watchPairPortInput,
                   EditText watchPairCodeInput, EditText watchConnectPortInput) {
        this.stageTabsView = stageTabsView;
        this.pairStageTabView = pairStageTabView;
        this.connectStageTabView = connectStageTabView;
        this.pairStagePanel = pairStagePanel;
        this.connectStagePanel = connectStagePanel;
        this.watchScanStatusView = watchScanStatusView;
        this.watchEndpointSummaryView = watchEndpointSummaryView;
        this.watchManualSectionView = watchManualSectionView;
        this.watchManualHintView = watchManualHintView;
        this.watchIpInput = watchIpInput;
        this.watchPairPortInput = watchPairPortInput;
        this.watchPairCodeInput = watchPairCodeInput;
        this.watchConnectPortInput = watchConnectPortInput;

        Stage initial = initialStage(
                host.deviceSettings().getBoolean("watchPaired", false),
                host.deviceSettings().getString("watchPort", ""));
        stageTabsView.setOnCheckedChangeListener((group, checkedId) -> {
            if (updatingStageTabs) return;
            setStage(checkedId == pairStageTabView.getId() ? Stage.PAIR : Stage.CONNECT);
        });
        setStage(initial);
    }

    Stage currentStage() {
        return currentStage;
    }

    void setStage(Stage stage) {
        this.currentStage = stage;
        if (stageTabsView != null && pairStageTabView != null && connectStageTabView != null) {
            int targetId = stage == Stage.PAIR ? pairStageTabView.getId() : connectStageTabView.getId();
            if (stageTabsView.getCheckedRadioButtonId() != targetId) {
                updatingStageTabs = true;
                stageTabsView.check(targetId);
                updatingStageTabs = false;
            }
        }
        if (pairStagePanel != null) {
            pairStagePanel.setVisibility(stage == Stage.PAIR ? View.VISIBLE : View.GONE);
        }
        if (connectStagePanel != null) {
            connectStagePanel.setVisibility(stage == Stage.CONNECT ? View.VISIBLE : View.GONE);
        }
        if (watchPairPortInput != null) {
            watchPairPortInput.setVisibility(stage == Stage.PAIR ? View.VISIBLE : View.GONE);
        }
        if (watchConnectPortInput != null) {
            watchConnectPortInput.setVisibility(stage == Stage.CONNECT ? View.VISIBLE : View.GONE);
        }
        if (watchManualHintView != null) {
            watchManualHintView.setText(stage == Stage.PAIR
                    ? R.string.watch_manual_pair_hint
                    : R.string.watch_manual_connect_hint);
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
            watchEndpointSummaryView.setText(R.string.watch_endpoint_waiting);
            watchEndpointSummaryView.setTextColor(host.secondaryColor());
        }
    }

    void onManualEndpointEdited() {
        connectEndpointAutoDiscovered = false;
        refreshEndpointSummary();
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
        if (watchDiscovery == null) {
            watchDiscovery = new WatchDiscovery(activity.getApplicationContext(), new WatchDiscovery.Listener() {
                @Override public void onEndpointFound(WatchDiscovery.Endpoint endpoint) {
                    onEndpointDiscovered(endpoint);
                }

                @Override public void onDiscoveryFailed() {
                    if (watchScanStatusView != null) {
                        watchScanStatusView.setText(R.string.watch_scan_failed);
                        watchScanStatusView.setTextColor(host.secondaryColor());
                    }
                }
            });
        }
        if (watchScanStatusView != null) {
            watchScanStatusView.setText(R.string.watch_scan_running);
            watchScanStatusView.setTextColor(host.secondaryColor());
        }
        watchDiscovery.start();
    }

    void rescan() {
        pairEndpointAutoDiscovered = false;
        if (watchDiscovery == null) {
            startDiscovery();
            return;
        }
        if (watchScanStatusView != null) {
            watchScanStatusView.setText(R.string.watch_scan_running);
            watchScanStatusView.setTextColor(host.secondaryColor());
        }
        watchDiscovery.restart();
    }

    void stopDiscovery() {
        if (watchDiscovery != null) watchDiscovery.stop();
    }

    private void onEndpointDiscovered(WatchDiscovery.Endpoint endpoint) {
        if (!host.isVisible() || !host.isWatchSelected()) return;
        if (!endpoint.ip().equals(watchIpInput.getText().toString().trim())) {
            watchIpInput.setText(endpoint.ip());
        }
        String portText = Integer.toString(endpoint.port());
        if (endpoint.pairing()) {
            pairEndpointAutoDiscovered = true;
            if (!portText.equals(watchPairPortInput.getText().toString().trim())) {
                watchPairPortInput.setText(portText);
            }
            if (currentStage != Stage.PAIR) {
                setStage(Stage.PAIR);
            }
            watchScanStatusView.setText(activity.getString(R.string.watch_scan_found_pair, endpoint.ip(), endpoint.port()));
            watchScanStatusView.setTextColor(host.accentColor());
            if (watchPairCodeInput.getText().toString().trim().isEmpty()) {
                watchPairCodeInput.requestFocus();
            }
        } else {
            if (!portText.equals(watchConnectPortInput.getText().toString().trim())) {
                watchConnectPortInput.setText(portText);
            }
            connectEndpointAutoDiscovered = true;
            refreshEndpointSummary();
            if (currentStage == Stage.PAIR) {
                if (!pairEndpointAutoDiscovered) {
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

    void pairWatch() {
        if (runner.isBusy()) return;
        String code = watchPairCodeInput.getText().toString().trim();
        if (!isValidPairingCode(code)) {
            watchPairCodeInput.setError("请输入手表显示的 6 位数字配对码");
            watchPairCodeInput.requestFocus();
            return;
        }
        final String ip;
        final int port;
        try {
            ip = WatchAdb.localIp(watchIpInput.getText().toString());
            port = WatchAdb.port(watchPairPortInput.getText().toString());
        } catch (IOException | IllegalArgumentException invalid) {
            revealManualInputs(Stage.PAIR);
            boolean missingEndpoint = watchIpInput.getText().toString().trim().isEmpty()
                    || watchPairPortInput.getText().toString().trim().isEmpty();
            host.setStatus(missingEndpoint
                    ? activity.getString(R.string.watch_missing_pair_endpoint)
                    : invalid.getMessage());
            return;
        }
        watchPairCodeInput.setText("");
        runner.runOperation("正在与手表配对", 40, false,
                operation -> {
                    try (WatchAdb adb = new WatchAdb(activity.getApplicationContext())) {
                        operation.attach(adb);
                        if (!adb.pair(ip, port, code)) {
                            throw new InstallFailure("手表拒绝配对，请在手表重新点开「使用配对码配对设备」后重试。");
                        }
                        return ip;
                    }
                },
                pairedIp -> {
                    pairEndpointAutoDiscovered = false;
                    host.deviceSettings().edit()
                            .putBoolean("watchPaired", true)
                            .putString("watchIp", pairedIp)
                            .apply();
                    if (watchManualSectionView != null) {
                        watchManualSectionView.setVisibility(View.GONE);
                    }
                    setStage(Stage.CONNECT);
                    rescan();
                    host.setStatus(activity.getString(R.string.watch_paired));
                    if (!watchConnectPortInput.getText().toString().trim().isEmpty()) {
                        probeDiscoveredConnectEndpoint();
                    }
                },
                ignored -> {},
                failure -> host.setStatus(InstallerOperationRunner.failureMessage(failure,
                        "配对失败。请确认手表上的配对码弹窗仍保持亮屏，核对端口与 6 位配对码后重试。")));
    }

    void installWatch() {
        if (host.packages() == null || runner.isBusy()) return;
        final String ip;
        final int port;
        try {
            ip = WatchAdb.localIp(watchIpInput.getText().toString());
            port = WatchAdb.port(watchConnectPortInput.getText().toString());
        } catch (IOException | IllegalArgumentException invalid) {
            revealManualInputs(Stage.CONNECT);
            boolean missingEndpoint = watchIpInput.getText().toString().trim().isEmpty()
                    || watchConnectPortInput.getText().toString().trim().isEmpty();
            host.setStatus(missingEndpoint
                    ? activity.getString(R.string.watch_missing_connect_endpoint)
                    : invalid.getMessage());
            return;
        }
        String endpoint = watchEndpoint();
        GitHubRelease.Release release = host.updates().forTarget(InstallTarget.WATCH);
        InstallPackages.LocalPackage local = host.watchLocalPackage();
        watchProbeSequence++;
        watchReading = false;
        runner.runOperation("正在准备手表 APK", 140, false,
                operation -> {
                    InstallPackages.Selected selected = host.installPackages().resolve(
                            InstallTarget.WATCH, release, local, operation::report);
                    try (WatchAdb adb = new WatchAdb(activity.getApplicationContext())) {
                        operation.attach(adb);
                        WatchAdb.Result result = adb.install(ip, port, selected.bytes(), selected.versionCode(),
                                operation::report);
                        host.deviceSettings().edit()
                                .putString("target", InstallTarget.WATCH.name())
                                .putBoolean("watchPaired", true)
                                .putString("watchIp", ip)
                                .putString("watchPort", Integer.toString(port))
                                .apply();
                        String model = result.model().isEmpty() || result.model().length() > 48
                                ? activity.getString(R.string.watch_5) : result.model();
                        AppUpdate.Installed version = result.versionChecked()
                                ? new AppUpdate.Installed(selected.version(), selected.versionCode()) : null;
                        String message = selected.label() + "\n" + (result.versionChecked()
                                ? activity.getString(R.string.watch_confirmed, model)
                                : activity.getString(R.string.watch_accepted));
                        return new WatchInstallOutcome(version, selected.isLocal() ? "" : selected.version(), message);
                    }
                }, outcome -> {
                    if (watchManualSectionView != null) {
                        watchManualSectionView.setVisibility(View.GONE);
                    }
                    acceptWatchVersion(endpoint, outcome.version() != null, outcome.version());
                    host.showWearableInstallComplete(InstallTarget.WATCH, outcome.selectedVersion(), outcome.message());
                }, ignored -> {}, failure -> {
                    revealManualInputs(Stage.CONNECT);
                    host.setStatus(InstallerOperationRunner.failureMessage(failure,
                            activity.getString(R.string.watch_connect_failed_guide)));
                });
    }

    private void revealManualInputs(Stage stage) {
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
        if (!manual) {
            String endpoint = watchEndpoint();
            String lastIp = host.deviceSettings().getString("watchIp", "");
            String lastPort = host.deviceSettings().getString("watchPort", "");
            if (lastIp.isEmpty() || lastPort.isEmpty() || !endpoint.equals(formatEndpointKey(lastIp, lastPort))) return;
            if (endpoint.equals(watchProbeEndpoint) && SystemClock.elapsedRealtime() - lastWatchProbe < 30_000) return;
        }
        probeWatchInternal(manual);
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
        host.refreshUpdates();
    }
}
