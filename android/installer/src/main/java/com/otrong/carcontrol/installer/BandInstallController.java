package com.otrong.carcontrol.installer;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Drives Vela smart-band Bluetooth discovery, log-claimed device binding, bond reset/pairing,
 * RFCOMM session authentication, idle keepalive probing, and RPK push installation.
 */
final class BandInstallController {
    private static final long BAND_IDLE_MS = 90_000;
    private static final long BAND_KEEP_ALIVE_MS = 800;

    interface Host {
        boolean isVisible();
        BundledPackages packages();
        InstallPackages installPackages();
        GitHubRelease.Updates updates();
        InstallPackages.LocalPackage bandLocalPackage();
        SharedPreferences deviceSettings();
        WearableProfile selectedWearable();
        String profileAddress(WearableProfile profile);
        void changeWearable(WearableProfile profile, String mac);
        void showWatchSettingsAndNotice();
        void showWearableChoices(String mac, boolean installAfter);
        void withBluetooth(boolean scan, Runnable action);
        void requestLogClaim(boolean installAfter);
        void requestLogImportDialog(boolean installAfter);
        void chooseRpkDestination();
        void openMiFitness();
        void showWearableInstallComplete(String message);
        void setStatus(String message);
        int packageLabelRes(InstallTarget target);
        int accentColor();
        int secondaryColor();
    }

    private record PreparedBand(BandSession session, InstallPackages.Selected selected) {}

    private static final class BandConnectionFailure extends IOException {
        BandConnectionFailure(IOException cause) {
            super("未建立手环蓝牙连接", cause);
        }
    }

    private static final class BondResetFailure extends InstallFailure {
        BondResetFailure(String message) {
            super(message);
        }
    }

    private final Activity activity;
    private final Handler main;
    private final BandDiagnostics bandDiagnostics;
    private final DiagnosticsExportController diagnostics;
    private final InstallerOperationRunner runner;
    private final Host host;
    private final Runnable checkBandConnection = this::checkBandConnection;

    private TextView bandTitleView;
    private TextView bandProductView;
    private TextView bandDeviceView;
    private TextView bandOnboardingView;
    private Button connectBandButton;
    private Button installBandButton;
    private LinearLayout bandActionsView;
    private LinearLayout bandSettingsView;
    private EditText addressInput;
    private EditText authKeyInput;
    private LinearLayout bandRecoveryView;
    private Button retryBandButton;
    private Button rescanBandButton;
    private Button bandBluetoothSettingsButton;

    private NearbyBandPicker nearbyBandPicker;
    private BandSession bandSession;
    private long bandIdleDeadline;
    private BluetoothDevice observedBand;
    private BandDiagnostics.Trace observedBandTrace = BandDiagnostics.Trace.OFF;
    private long observeBandUntil;

    private final BroadcastReceiver bandLinkEvents = new BroadcastReceiver() {
        @Override
        @SuppressWarnings("deprecation")
        public void onReceive(Context context, Intent intent) {
            if (observedBand == null || SystemClock.elapsedRealtime() > observeBandUntil) return;
            BluetoothDevice device = Build.VERSION.SDK_INT >= 33
                    ? intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class)
                    : intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            if (!observedBand.equals(device)) return;
            String action = intent.getAction();
            if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(action)) {
                observedBandTrace.event("system.bond_changed",
                        "old", intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, -1),
                        "new", intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1));
            } else {
                int transport = Build.VERSION.SDK_INT >= 33
                        ? intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT, -1) : -1;
                observedBandTrace.event(BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)
                        ? "system.acl_connected" : "system.acl_disconnected", "transport", transport);
            }
        }
    };

    BandInstallController(Activity activity, Handler main, BandDiagnostics bandDiagnostics,
                          DiagnosticsExportController diagnostics, InstallerOperationRunner runner, Host host) {
        this.activity = activity;
        this.main = main;
        this.bandDiagnostics = bandDiagnostics;
        this.diagnostics = diagnostics;
        this.runner = runner;
        this.host = host;
    }

    static int onboardingTextRes(WearableProfile profile) {
        if (profile == null) return R.string.band_pair_onboarding;
        return switch (profile) {
            case BAND_10_PRO -> R.string.band_pair_onboarding_10_pro;
            case BAND_8_PRO, BAND_9_PRO -> R.string.band_pair_onboarding_pro_band;
            case STRAIGHT_BAND -> R.string.band_pair_onboarding_straight_band;
            case WATCH_S4, VELA_WATCH -> R.string.band_pair_onboarding_vela_watch;
            default -> R.string.band_pair_onboarding;
        };
    }

    void bindViews(TextView bandTitleView, TextView bandProductView, TextView bandDeviceView,
                   TextView bandOnboardingView, Button connectBandButton, Button installBandButton,
                   LinearLayout bandActionsView, LinearLayout bandSettingsView,
                   EditText addressInput, EditText authKeyInput,
                   LinearLayout bandRecoveryView, Button retryBandButton,
                   Button rescanBandButton, Button bandBluetoothSettingsButton) {
        this.bandTitleView = bandTitleView;
        this.bandProductView = bandProductView;
        this.bandDeviceView = bandDeviceView;
        this.bandOnboardingView = bandOnboardingView;
        this.connectBandButton = connectBandButton;
        this.installBandButton = installBandButton;
        this.bandActionsView = bandActionsView;
        this.bandSettingsView = bandSettingsView;
        this.addressInput = addressInput;
        this.authKeyInput = authKeyInput;
        this.bandRecoveryView = bandRecoveryView;
        this.retryBandButton = retryBandButton;
        this.rescanBandButton = rescanBandButton;
        this.bandBluetoothSettingsButton = bandBluetoothSettingsButton;
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    void registerLinkEvents() {
        IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(bandLinkEvents, filter, Context.RECEIVER_EXPORTED);
        } else {
            activity.registerReceiver(bandLinkEvents, filter);
        }
    }

    void unregisterLinkEvents() {
        activity.unregisterReceiver(bandLinkEvents);
    }

    boolean hasOpenSession() {
        return bandSession != null;
    }

    String activeSessionAddress() {
        return bandSession == null ? "" : bandSession.address;
    }

    void onActivityStopped() {
        if (bandSession != null) bandSession.trace.event("session.activity_stopped");
        closeSession();
        if (nearbyBandPicker != null) {
            nearbyBandPicker.close();
            nearbyBandPicker = null;
        }
    }

    void toggleConnection() {
        if (bandSession != null) {
            closeSession();
            host.setStatus("已断开手环。");
        } else {
            prepareBand(false);
        }
    }

    void searchBand(boolean installAfter) {
        BluetoothAdapter adapter = bluetooth();
        if (adapter == null) return;
        if (Build.VERSION.SDK_INT <= 30) {
            LocationManager location = activity.getSystemService(LocationManager.class);
            if (location != null && !location.isLocationEnabled()) {
                host.setStatus("请打开手机的位置开关，再搜索附近的手环。");
                return;
            }
        }
        closeSession();
        if (nearbyBandPicker != null) nearbyBandPicker.close();
        String selected = WearableLog.address(addressText());
        nearbyBandPicker = new NearbyBandPicker(activity, adapter, selected, diagnostics::hasMatchingLogAddress,
                entry -> selectWearable(entry.name(), entry.address(), installAfter),
                () -> host.withBluetooth(false, () -> pickBand(installAfter)));
        nearbyBandPicker.show();
    }

    void claimLogDevice(WearableLog.DeviceRecord record, boolean updateAddress, boolean installAfter) {
        if (record == null) return;
        String mac = record.address();
        WearableProfile profile = record.profile();
        if (profile == WearableProfile.WATCH_5) {
            host.changeWearable(WearableProfile.WATCH_5, null);
            host.showWatchSettingsAndNotice();
            host.setStatus(activity.getString(R.string.band_log_watch_claimed));
            return;
        }
        if (profile == null && !mac.isEmpty()) {
            profile = WearableProfile.known(host.deviceSettings().getString("bandProfile:" + mac, ""));
        }
        if (profile != null && profile.target.isRpk()) {
            SharedPreferences.Editor editor = host.deviceSettings().edit()
                    .putString("bandProfile:" + mac, profile.name());
            if (!mac.isEmpty()) {
                editor.putString("bandAddress:" + profile.name(), mac);
            }
            editor.apply();
            host.changeWearable(profile, updateAddress ? mac : null);
            if (installAfter) {
                prepareBand(false, true);
            } else {
                String title = record.displayName().isEmpty()
                        ? activity.getString(profile.label)
                        : record.displayName();
                host.setStatus(activity.getString(R.string.band_log_claimed, title, mac));
            }
            return;
        }
        if (updateAddress && addressInput != null && !mac.isEmpty()) {
            addressInput.setText(mac);
        }
        host.showWearableChoices(mac, installAfter);
    }

    void selectWearable(String name, String mac, boolean installAfter) {
        WearableProfile model = WearableProfile.fromBluetoothName(name);
        if (model == WearableProfile.WATCH_5) {
            host.changeWearable(model, null);
            host.showWatchSettingsAndNotice();
            return;
        }
        if (model == null) model = WearableProfile.known(host.deviceSettings().getString("bandProfile:" + mac, ""));
        WearableProfile selectedWearable = host.selectedWearable();
        if (model == null && mac.equalsIgnoreCase(addressText()) && selectedWearable != null
                && selectedWearable.target.isRpk() && mac.equalsIgnoreCase(host.profileAddress(selectedWearable))) {
            model = selectedWearable;
        }
        if (model != null && model.target.isRpk()) {
            selectBand(model, mac, installAfter);
            return;
        }
        host.showWearableChoices(mac, installAfter);
    }

    void selectBand(WearableProfile profile, String mac, boolean installAfter) {
        SharedPreferences.Editor editor = host.deviceSettings().edit()
                .putString("bandProfile:" + mac, profile.name());
        if (!mac.isEmpty()) {
            editor.putString("bandAddress:" + profile.name(), mac);
        }
        editor.apply();
        host.changeWearable(profile, mac);
        if (installAfter) prepareBand(true);
        else host.setStatus("已选定手环。点「安装或更新」开始。");
    }

    @SuppressLint("MissingPermission")
    private BluetoothAdapter bluetooth() {
        BluetoothManager manager = activity.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null) {
            host.setStatus("手机没有可用的蓝牙适配器。");
            return null;
        }
        if (!adapter.isEnabled()) {
            host.setStatus("请先在手机系统设置里开启蓝牙。");
            return null;
        }
        return adapter;
    }

    @SuppressLint("MissingPermission")
    void pickBand(boolean installAfter) {
        BluetoothAdapter adapter = bluetooth();
        if (adapter == null) return;
        List<BluetoothDevice> allPaired = new ArrayList<>(adapter.getBondedDevices());
        allPaired.removeIf(device -> WearableProfile.isVehicleBluetooth(device, null));
        allPaired.sort(Comparator.comparing(BandInstallController::deviceLabel));
        List<BluetoothDevice> filtered = new ArrayList<>();
        for (BluetoothDevice device : allPaired) {
            String mac = WearableLog.address(device.getAddress());
            boolean remembered = !mac.isEmpty()
                    && WearableProfile.known(host.deviceSettings().getString("bandProfile:" + mac, "")) != null;
            if (remembered || diagnostics.hasMatchingLogAddress(mac)
                    || WearableProfile.isLikelyXiaomiWearable(device.getName())) {
                filtered.add(device);
            }
        }
        showPairedPicker(filtered, filtered.size() < allPaired.size() ? allPaired : null, installAfter);
    }

    @SuppressLint("MissingPermission")
    private void showPairedPicker(List<BluetoothDevice> devices, List<BluetoothDevice> allDevices, boolean installAfter) {
        List<String> names = new ArrayList<>();
        for (BluetoothDevice device : devices) names.add(deviceLabel(device));
        if (allDevices != null) names.add(activity.getString(R.string.band_paired_show_other));
        AlertDialog.Builder picker = new AlertDialog.Builder(activity).setTitle(R.string.band_device)
                .setPositiveButton(R.string.band_claim_from_log,
                        (dialog, which) -> host.requestLogClaim(installAfter))
                .setNeutralButton(R.string.band_nearby,
                        (dialog, which) -> host.withBluetooth(true, () -> searchBand(installAfter)))
                .setNegativeButton(android.R.string.cancel, null);
        if (names.isEmpty()) {
            picker.setMessage(R.string.band_paired_empty);
        } else {
            picker.setItems(names.toArray(new String[0]), (dialog, index) -> {
                if (allDevices != null && index == devices.size()) {
                    showPairedPicker(allDevices, null, installAfter);
                    return;
                }
                BluetoothDevice device = devices.get(index);
                selectWearable(device.getName(), device.getAddress(), installAfter);
            });
        }
        picker.show();
    }

    @SuppressLint("MissingPermission")
    static String deviceLabel(BluetoothDevice device) {
        String name = device.getName();
        return formatDeviceLabel(name, device.getAddress());
    }

    static String formatDeviceLabel(String name, String address) {
        return name == null || name.isEmpty() ? address : name + "\n" + address;
    }

    void startBandInstall() {
        if (runner.isBusy() || host.packages() == null) return;
        if (bandSession != null && bandSession.isOpen()) {
            BandSession session = bandSession;
            InstallTarget target = host.selectedWearable().target;
            GitHubRelease.Release release = host.updates().forTarget(target);
            InstallPackages.LocalPackage local = host.bandLocalPackage();
            bandIdleDeadline = SystemClock.elapsedRealtime() + BAND_IDLE_MS;
            runner.runOperationOn(runner.versionWorker(), "正在准备穿戴安装包", 75, false,
                    operation -> host.installPackages().resolve(target, release, local, operation::report), selected -> {
                        if (bandSession == session && session.isOpen()) {
                            installBand(selected, false);
                        } else if (host.isVisible()) {
                            closeSession();
                            showRecoveryActions("准备安装包时设备已断开，请重新配对后继续。", true, false);
                        }
                    }, ignored -> {}, failure -> host.setStatus(
                            InstallerOperationRunner.failureMessage(failure, "未能准备穿戴安装包，请重试。")));
            return;
        }
        closeSession();
        prepareBand(true);
    }

    void prepareBand(boolean installAfter) {
        prepareBand(true, installAfter);
    }

    void prepareBand(boolean readLatest, boolean installAfter) {
        if (runner.isBusy() || host.packages() == null) return;
        String mac = WearableLog.address(addressText());
        if (mac.isEmpty()) {
            if (diagnostics.hasImportedKeys() || diagnostics.canAutoReadLatestLogFolder()) {
                host.requestLogClaim(installAfter);
            } else {
                host.withBluetooth(false, () -> pickBand(installAfter));
            }
            return;
        }
        WearableProfile fromAddress = WearableProfile.known(host.deviceSettings().getString("bandProfile:" + mac, ""));
        if (fromAddress != null && fromAddress.target.isRpk() && fromAddress != host.selectedWearable()) {
            host.changeWearable(fromAddress, mac);
        }
        host.withBluetooth(false, () -> connectBand(readLatest, installAfter));
    }

    private void requestBandLog(boolean installAfter) {
        if (bandSettingsView != null) bandSettingsView.setVisibility(View.VISIBLE);
        host.requestLogImportDialog(installAfter);
    }

    void showMiFitnessGuide() {
        new AlertDialog.Builder(activity).setTitle(R.string.band_health_help).setMessage(R.string.band_log_guide)
                .setPositiveButton(R.string.open_health, (dialog, which) -> {
                    diagnostics.markWentToExportLog();
                    host.openMiFitness();
                })
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    void showBandPairSettings() {
        new AlertDialog.Builder(activity).setTitle(R.string.band_pair_settings).setMessage(R.string.band_pair_guide)
                .setPositiveButton(R.string.band_open_bluetooth_settings, (dialog, which) -> openBluetoothSettings())
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    void openBluetoothSettings() {
        try {
            activity.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        } catch (ActivityNotFoundException unavailable) {
            host.setStatus("请在手机的系统设置中打开蓝牙设置。");
        }
    }

    private void installBand(InstallPackages.Selected selected, boolean oneTap) {
        BandSession session = bandSession;
        if (runner.isBusy() || host.packages() == null) return;
        if (session == null || !session.isOpen()) {
            closeSession();
            host.setStatus("请先连接手环。");
            return;
        }
        session.keepAliveEnabled = false;
        bandSession = null;
        main.removeCallbacks(checkBandConnection);
        InstallTarget target = host.selectedWearable().target;
        runner.runOperation("正在初始化穿戴安装", 180, false, operation -> {
            operation.setBandTrace(session.trace);
            try (session) {
                session.trace.event("install.request", "target", target, "one_tap", oneTap);
                operation.attach(session.socket);
                session.trace.event("install.package", "version_code", selected.versionCode(),
                        "bytes", selected.bytes().length, "source", selected.source());
                String installedKey = "bandVersion:" + session.address;
                String installedNameKey = "bandVersionName:" + session.address;
                int lastConfirmed = host.deviceSettings().getInt(installedKey, 0);
                if (!selected.isLocal() && selected.versionCode() < lastConfirmed) {
                    throw new InstallFailure("该设备上次确认安装的构建号为 #" + lastConfirmed + "。本次安装包 v"
                            + selected.version() + " 的构建号为 #" + selected.versionCode() + "，低于上次记录。");
                }
                String packageName = host.installPackages().rpkPackageName(selected);
                BandProtocol.Result result = session.protocol.install(selected.bytes(), packageName, operation::report);
                session.trace.event("install.finished", "result", result);
                SharedPreferences.Editor settings = host.deviceSettings().edit().putString("target", InstallTarget.BAND.name());
                if (result == BandProtocol.Result.CONFIRMED) {
                    if (selected.isLocal() && InstallTarget.BAND.packageName.equals(packageName)) {
                        settings.remove(installedKey).remove(installedNameKey);
                    } else if (!selected.isLocal()) {
                        settings.putInt(installedKey, selected.versionCode())
                                .putString(installedNameKey, selected.version());
                    }
                }
                settings.apply();
                return result;
            } catch (Exception failure) {
                session.trace.failure("install.operation_failed", failure);
                throw failure;
            }
        }, result -> {
            String label = (selected.isLocal() ? selected.label()
                    : activity.getString(host.packageLabelRes(target)) + " · " + selected.label()) + "\n";
            if (result == BandProtocol.Result.CONFIRMED) {
                host.showWearableInstallComplete(label + activity.getString(
                        selected.isLocal() ? R.string.band_local_confirmed : R.string.band_confirmed));
            } else {
                host.setStatus(label + activity.getString(R.string.band_sent));
            }
        }, ignored -> {}, failure -> {
            if (failure instanceof BandProtocol.InstallRejected) {
                showInstallRejected(InstallerOperationRunner.failureMessage(failure, "手环拒绝安装。"));
            } else {
                showRecoveryActions(InstallerOperationRunner.failureMessage(failure,
                        "认证后安装中断，请重新配对后再试。"), true, false);
            }
        });
    }

    @SuppressLint("MissingPermission")
    private void connectBand(boolean readLatest, boolean installAfter) {
        if (host.packages() == null || runner.isBusy() || bandSession != null) return;
        BandDiagnostics.Trace trace = bandDiagnostics.begin();
        trace.event("connect.request", "one_tap", installAfter, "force_repair", true);
        String manual = authKeyText().trim();
        BluetoothAdapter adapter = bluetooth();
        if (adapter == null) {
            trace.event("connect.adapter_unavailable");
            return;
        }
        String mac = WearableLog.address(addressText());
        if (mac.isEmpty()) {
            trace.event("connect.address_needed");
            addressInput.setError("请输入有效的手环蓝牙地址");
            return;
        }
        BluetoothDevice device = adapter.getRemoteDevice(mac);
        if (WearableProfile.isVehicleBluetooth(device, null)) {
            trace.event("connect.vehicle_excluded");
            SharedPreferences.Editor settings = host.deviceSettings().edit().remove("bandProfile:" + mac);
            WearableProfile selectedWearable = host.selectedWearable();
            if (selectedWearable != null && mac.equals(WearableLog.address(host.profileAddress(selectedWearable)))) {
                settings.remove("bandAddress:" + selectedWearable.name());
            }
            settings.apply();
            addressInput.setText("");
            host.setStatus(activity.getString(R.string.band_vehicle_excluded));
            return;
        }
        WearableProfile detected = WearableProfile.fromBluetoothName(device.getName());
        if (detected == WearableProfile.WATCH_5) {
            selectWearable(device.getName(), mac, installAfter);
            return;
        }
        if (detected != null && detected != host.selectedWearable()) {
            host.deviceSettings().edit().putString("bandProfile:" + mac, detected.name()).apply();
            host.changeWearable(detected, mac);
        }
        if (readLatest && manual.isEmpty() && diagnostics.canAutoReadLatestLogFolder()) {
            diagnostics.readLatestLogFolder(() -> prepareBand(false, installAfter));
            return;
        }
        byte[] key;
        try {
            key = manual.isEmpty() && diagnostics.hasImportedKeys()
                    ? diagnostics.copyImportedKey(mac)
                    : BandProtocol.parseKey(manual);
        } catch (IllegalArgumentException invalid) {
            trace.event("connect.key_unavailable", "manual", !manual.isEmpty());
            if (manual.isEmpty()) requestBandLog(installAfter);
            else {
                bandSettingsView.setVisibility(View.VISIBLE);
                authKeyInput.setError(invalid.getMessage());
            }
            return;
        }
        if (key == null) {
            trace.event("connect.key_unmatched");
            host.setStatus(activity.getString(R.string.band_log_no_match));
            requestBandLog(installAfter);
            return;
        }
        WearableProfile profile = host.selectedWearable();
        InstallTarget target = profile.target;
        GitHubRelease.Release release = host.updates().forTarget(target);
        InstallPackages.LocalPackage local = host.bandLocalPackage();
        int bondState = device.getBondState();
        observedBand = device;
        observedBandTrace = trace;
        observeBandUntil = SystemClock.elapsedRealtime() + TimeUnit.MINUTES.toMillis(4);
        trace.event("connect.parameters", "profile", profile, "bond", bondState, "manual_key", !manual.isEmpty());
        runner.runOperation(activity.getString(R.string.band_connect), installAfter ? 210 : 150, false,
                operation -> {
                    operation.setBandTrace(trace);
                    try {
                        InstallPackages.Selected selected = installAfter
                                ? host.installPackages().resolve(target, release, local, operation::report) : null;
                        if ((Build.VERSION.SDK_INT < 31 || activity.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)
                                == PackageManager.PERMISSION_GRANTED) && adapter.isDiscovering()) {
                            adapter.cancelDiscovery();
                        }
                        return new PreparedBand(openBand(device, mac, key, operation, trace), selected);
                    } catch (Exception failure) {
                        trace.failure("connect.operation_failed", failure);
                        throw failure;
                    } finally {
                        Arrays.fill(key, (byte) 0);
                    }
                }, prepared -> {
                    BandSession session = prepared.session();
                    connectedBand(profile, session);
                    if (installAfter && bandSession == session) installBand(prepared.selected(), true);
                }, prepared -> prepared.session().close(), failure -> {
                    String message = failure instanceof BandConnectionFailure
                            ? activity.getString(R.string.band_connect_failed) + "\n" + activity.getString(R.string.band_retry_guide)
                            : InstallerOperationRunner.failureMessage(failure, "设备会话建立失败，请核对蓝牙状态和 AuthKey。");
                    showRecoveryActions(message, installAfter, failure instanceof BondResetFailure);
                });
    }

    private void showRecoveryActions(String message, boolean installAfter, boolean offerBluetoothSettings) {
        host.setStatus(message);
        retryBandButton.setText(R.string.band_retry);
        retryBandButton.setVisibility(View.VISIBLE);
        rescanBandButton.setVisibility(View.VISIBLE);
        bandBluetoothSettingsButton.setVisibility(offerBluetoothSettings ? View.VISIBLE : View.GONE);
        retryBandButton.setOnClickListener(view -> prepareBand(installAfter));
        rescanBandButton.setOnClickListener(view -> host.withBluetooth(true, () -> searchBand(installAfter)));
        bandRecoveryView.setVisibility(View.VISIBLE);
        bandActionsView.setVisibility(View.GONE);
    }

    private void showInstallRejected(String message) {
        host.setStatus(message);
        retryBandButton.setText(R.string.band_export);
        retryBandButton.setVisibility(View.VISIBLE);
        retryBandButton.setOnClickListener(view -> host.chooseRpkDestination());
        rescanBandButton.setVisibility(View.GONE);
        bandBluetoothSettingsButton.setVisibility(View.GONE);
        bandRecoveryView.setVisibility(View.VISIBLE);
        bandActionsView.setVisibility(View.GONE);
    }

    @SuppressLint("MissingPermission")
    private BandSession openBand(BluetoothDevice device, String mac, byte[] key,
                                 InstallerOperationRunner.Operation operation, BandDiagnostics.Trace trace)
            throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        if (device.getBondState() != BluetoothDevice.BOND_NONE) resetBond(device, operation, trace);
        trace.event("pairing.begin", "bond", device.getBondState());
        awaitPairing(device, operation, trace);
        trace.event("pairing.end", "bond", device.getBondState());
        BluetoothSocket socket = null;
        BandSession candidate = null;
        boolean authenticated = false;
        try {
            try {
                operation.report("配对成功，正在连接穿戴设备", -1);
                BandRfcomm.Connected connected = BandRfcomm.open(device, true, null, runner.deadlines(),
                        operation::attach, trace);
                socket = connected.socket();
                candidate = new BandSession(mac, socket, connected.route(), connected.directRejected(), trace);
            } catch (IOException failed) {
                throw new BandConnectionFailure(failed);
            }
            operation.report("正在认证手环", -1);
            candidate.protocol.authenticate(key, Build.VERSION.SDK_INT, Build.MODEL);
            authenticated = true;
            return candidate;
        } finally {
            if (!authenticated) {
                if (candidate != null) candidate.close();
                else if (socket != null) {
                    try {
                        socket.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        }
    }

    private void connectedBand(WearableProfile profile, BandSession session) {
        if (!host.isVisible() || !session.isOpen()) {
            session.trace.event("session.unavailable_after_auth", "foreground", host.isVisible(),
                    "open", session.isOpen(), "ms_since_auth", session.protocol.timeSinceAuth());
            session.close();
            host.setStatus("连接已断开。请回到助手后重新配对并连接。");
            return;
        }
        bandSession = session;
        session.keepAliveEnabled = profile == WearableProfile.BAND_10_PRO;
        bandIdleDeadline = SystemClock.elapsedRealtime() + BAND_IDLE_MS;
        host.deviceSettings().edit().putString("bandAddress:" + profile.name(), session.address)
                .putString("bandProfile:" + session.address, profile.name()).apply();
        authKeyInput.setText("");
        refreshButtons();
        host.setStatus("穿戴设备已连接并完成认证，可以安装。");
        main.postDelayed(checkBandConnection, session.keepAliveEnabled ? BAND_KEEP_ALIVE_MS : 1000);
    }

    private void checkBandConnection() {
        BandSession session = bandSession;
        if (session == null) return;
        boolean open = session.isOpen();
        if (!open || SystemClock.elapsedRealtime() >= bandIdleDeadline) {
            endIdleBandSession(session, open);
            return;
        }
        if (session.keepAliveEnabled && !session.keepAlivePending) probeBandSession(session);
        main.postDelayed(checkBandConnection, session.keepAliveEnabled ? BAND_KEEP_ALIVE_MS : 1000);
    }

    private void probeBandSession(BandSession session) {
        session.keepAlivePending = true;
        runner.worker().execute(() -> {
            boolean failed = false;
            try {
                if (session.keepAliveEnabled && session.isOpen()) session.protocol.keepSessionAlive();
            } catch (Exception failure) {
                failed = true;
            } finally {
                boolean lost = failed;
                main.post(() -> {
                    session.keepAlivePending = false;
                    if (lost && bandSession == session) endIdleBandSession(session, false);
                });
            }
        });
    }

    private void endIdleBandSession(BandSession session, boolean expired) {
        session.trace.event(expired ? "session.idle_expired" : "session.idle_link_lost",
                "ms_since_auth", session.protocol.timeSinceAuth(), "socket_connected", session.socket.isConnected(),
                "route", session.route, "direct_rejected", session.directRejected);
        closeSession();
        if (runner.isBusy()) return;
        if (expired) host.setStatus("空闲连接已释放。下次安装时会重新配对。");
        else showRecoveryActions("设备连接已断开，请重新配对并连接。", false, false);
    }

    void closeSession() {
        main.removeCallbacks(checkBandConnection);
        BandSession connected = bandSession;
        bandSession = null;
        if (connected != null) connected.close();
        refreshButtons();
    }

    void refreshButtons() {
        if (connectBandButton == null || installBandButton == null) return;
        boolean ready = !runner.isBusy() && host.packages() != null;
        connectBandButton.setText(bandSession == null ? R.string.band_connect : R.string.band_disconnect);
        connectBandButton.setEnabled(ready);
        installBandButton.setEnabled(ready);
        String mac = WearableLog.address(addressText());
        WearableProfile selectedWearable = host.selectedWearable();
        WearableProfile profile = selectedWearable != null && selectedWearable.target.isRpk()
                ? selectedWearable : WearableProfile.MANUAL_FULL;
        boolean known = !mac.isEmpty() && mac.equals(host.profileAddress(profile));
        bandTitleView.setText(profile.label);
        bandProductView.setText(activity.getString(R.string.band_product,
                activity.getString(host.packageLabelRes(profile.target))));
        bandDeviceView.setText(bandSession != null ? activity.getString(R.string.band_connected, mac)
                : known ? activity.getString(R.string.band_remembered, mac)
                : !mac.isEmpty() ? activity.getString(R.string.band_selected, mac)
                : activity.getString(R.string.band_unselected));
        bandDeviceView.setTextColor(bandSession != null ? host.accentColor() : host.secondaryColor());
        bandOnboardingView.setText(onboardingTextRes(profile));
        bandOnboardingView.setVisibility(bandSession == null ? View.VISIBLE : View.GONE);
        installBandButton.setText(mac.isEmpty() ? R.string.band_find_install : R.string.install_or_update);
    }

    private String addressText() {
        return addressInput == null ? "" : addressInput.getText().toString();
    }

    private String authKeyText() {
        return authKeyInput == null ? "" : authKeyInput.getText().toString();
    }

    @SuppressLint("MissingPermission")
    private static void resetBond(BluetoothDevice device, InstallerOperationRunner.Operation operation,
                                  BandDiagnostics.Trace trace)
            throws InterruptedException, InstallFailure {
        operation.report("正在断开旧连接并重置蓝牙配对", -1);
        trace.event("pairing.reset_begin", "bond", device.getBondState());
        if (!BandRfcomm.removeBond(device, trace) && device.getBondState() != BluetoothDevice.BOND_NONE) {
            throw new BondResetFailure("系统未允许自动取消旧配对。请在蓝牙设置中取消这台设备的配对，再返回重试。");
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (device.getBondState() == BluetoothDevice.BOND_NONE) {
                Thread.sleep(300);
                trace.event("pairing.reset_done");
                return;
            }
            Thread.sleep(150);
        }
        trace.event("pairing.reset_timeout", "bond", device.getBondState());
        throw new BondResetFailure("旧蓝牙配对尚未释放。请在蓝牙设置中取消这台设备的配对，再返回重试。");
    }

    @SuppressLint("MissingPermission")
    private static void awaitPairing(BluetoothDevice device, InstallerOperationRunner.Operation operation,
                                     BandDiagnostics.Trace trace)
            throws InterruptedException, InstallFailure {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        if (device.getBondState() != BluetoothDevice.BOND_NONE) {
            throw new BondResetFailure("旧蓝牙配对已恢复。请断开正在连接设备的其他应用，或在蓝牙设置中取消配对后重试。");
        }
        operation.report("如有提示，请在手机和穿戴设备上确认蓝牙配对。", -1);
        if (!BandRfcomm.createClassicBond(device, trace)) {
            throw new InstallFailure("未能发起系统蓝牙配对。请在穿戴设备上打开蓝牙配对页面，保持亮屏后重试。");
        }
        boolean bonding = false;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
        while (System.nanoTime() < deadline) {
            int state = device.getBondState();
            if (state == BluetoothDevice.BOND_BONDED) return;
            if (state == BluetoothDevice.BOND_NONE && bonding) break;
            bonding |= state == BluetoothDevice.BOND_BONDING;
            Thread.sleep(250);
        }
        throw new InstallFailure("系统蓝牙配对未完成。请打开穿戴设备的蓝牙配对页面，并按手机和穿戴设备的提示确认。");
    }
}
