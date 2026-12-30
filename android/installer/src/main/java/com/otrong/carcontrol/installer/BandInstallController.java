package com.otrong.carcontrol.installer;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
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
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Drives Vela & Xiaomi SPP V1/V2 smart-band Bluetooth discovery, log-claimed device binding,
 * direct-bonded SPP V1 fast connect with bond-reset fallback, 4-step wizard state, and RPK push installation.
 */
final class BandInstallController {
    private static final long BAND_IDLE_MS = 90_000;
    private static final long BAND_KEEP_ALIVE_MS = 800;

    enum RejectAction {
        NONE,
        SWITCH_LITE_AND_RETRY,
        RESTORE_FULL_AND_RETRY,
        RETRY_INSTALL,
        RESELECT_MODEL,
        EXPORT_RPK
    }

    record RejectionRecoveryPlan(
            int primaryLabelRes,
            RejectAction primaryAction,
            int secondaryLabelRes,
            RejectAction secondaryAction,
            boolean showAstroBoxGuide) {}

    interface Host {
        boolean isVisible();
        String appVersion();
        BundledPackages packages();
        InstallPackages installPackages();
        GitHubRelease.Updates updates();
        InstallPackages.LocalPackage bandLocalPackage();
        SharedPreferences deviceSettings();
        WearableProfile selectedWearable();
        InstallTarget effectiveTarget(WearableProfile profile);
        String profileAddress(WearableProfile profile);
        void changeWearable(WearableProfile profile, String mac);
        void switchCurrentProfileToLite();
        void restoreCurrentProfileToFull();
        void openWearableCatalog();
        void showWatchSettingsAndNotice();
        void showWearableChoices(String mac, boolean installAfter);
        void withBluetooth(boolean scan, Runnable action);
        void requestLogClaim(boolean installAfter);
        void requestLogImportDialog(boolean installAfter);
        void exportRpkToDownloadsOrChoose();
        void openMiFitness();
        void showWearableInstallComplete(InstallTarget installedTarget, String installedVersion, String message);
        void onWearablePackageSent(InstallTarget installedTarget, String installedVersion);
        void setStatus(String message);
        int packageLabelRes(InstallTarget target);
        int accentColor();
        int secondaryColor();
        default void openBandAdvancedTools() {}
        default void onOperationTimeoutQuarkGuide(QuarkSoftPrompt.TimeoutGuide guide) {}
        default InstallerMiuixPrimitives.Palette palette() { return InstallerMiuixPrimitives.paletteFor(false, true); }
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
    private InstallerUiKit.WizardStepperView wizardStepperView;
    private LinearLayout wizardKeyBoxView;
    private LinearLayout wizardCompleteBoxView;
    private LinearLayout astroBoxPanelView;
    private TextView astroGuideView;
    private Button copyTroubleshootingButton;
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
    private String lastCompletedInstallMac = "";
    private String lastRejectedMessage = "";
    private String lastAttemptedPkgVersion = "";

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
            case BAND_8_PRO, WATCH_H1 -> R.string.band_pair_onboarding_v1_spp;
            case BAND_9_PRO -> R.string.band_pair_onboarding_pro_band;
            case STRAIGHT_BAND -> R.string.band_pair_onboarding_straight_band;
            case WATCH_S3, WATCH_S4, WATCH_S5, REDMI_WATCH_5, REDMI_WATCH_6, VELA_WATCH -> R.string.band_pair_onboarding_vela_watch;
            default -> R.string.band_pair_onboarding;
        };
    }

    static RejectionRecoveryPlan planRejectionRecovery(BandProtocol.InstallRejected rejected,
                                                       InstallTarget attemptedTarget,
                                                       boolean isLocal) {
        return planRejectionRecovery(rejected, attemptedTarget, attemptedTarget, isLocal);
    }

    static RejectionRecoveryPlan planRejectionRecovery(BandProtocol.InstallRejected rejected,
                                                       InstallTarget attemptedTarget,
                                                       InstallTarget profileDefaultTarget,
                                                       boolean isLocal) {
        if (rejected != null && rejected.isLowStorage()) {
            if (!isLocal && attemptedTarget == InstallTarget.BAND) {
                if (rejected.installedQuickAppCount() >= BandProtocol.QUICK_APP_SLOT_SUSPECT_THRESHOLD) {
                    return new RejectionRecoveryPlan(
                            R.string.reject_uninstall_quickapps_retry, RejectAction.RETRY_INSTALL,
                            R.string.reject_switch_lite_retry, RejectAction.SWITCH_LITE_AND_RETRY,
                            false);
                }
                return new RejectionRecoveryPlan(
                        R.string.reject_switch_lite_retry, RejectAction.SWITCH_LITE_AND_RETRY,
                        R.string.reject_clean_retry, RejectAction.RETRY_INSTALL,
                        false);
            }
            if (!isLocal && attemptedTarget == InstallTarget.BAND_LITE
                    && profileDefaultTarget == InstallTarget.BAND) {
                return new RejectionRecoveryPlan(
                        R.string.reject_restore_full_retry, RejectAction.RESTORE_FULL_AND_RETRY,
                        R.string.reject_uninstall_quickapps_retry, RejectAction.RETRY_INSTALL,
                        false);
            }
            return new RejectionRecoveryPlan(
                    R.string.reject_uninstall_quickapps_retry, RejectAction.RETRY_INSTALL,
                    0, RejectAction.NONE,
                    false);
        }
        if (rejected != null && rejected.isPrepareRejection()) {
            return switch (rejected.deviceCode()) {
                case BandMessages.PREPARE_OP_NOT_SUPPORT -> new RejectionRecoveryPlan(
                        R.string.reject_reselect_model, RejectAction.RESELECT_MODEL,
                        0, RejectAction.NONE,
                        false);
                case BandMessages.PREPARE_DOWNGRADE -> new RejectionRecoveryPlan(
                        R.string.reject_retry_after_uninstall, RejectAction.RETRY_INSTALL,
                        R.string.reject_save_short, RejectAction.EXPORT_RPK,
                        true);
                case BandMessages.PREPARE_BUSY,
                     BandMessages.PREPARE_DUPLICATED,
                     BandMessages.PREPARE_LOW_BATTERY,
                     BandMessages.PREPARE_EXCEED_QUANTITY_LIMIT,
                     BandMessages.PREPARE_NETWORK_ERROR -> new RejectionRecoveryPlan(
                        R.string.reject_retry_install, RejectAction.RETRY_INSTALL,
                        0, RejectAction.NONE,
                        false);
                default -> new RejectionRecoveryPlan(
                        R.string.reject_save_short, RejectAction.EXPORT_RPK,
                        R.string.reject_retry_install, RejectAction.RETRY_INSTALL,
                        true);
            };
        }
        return new RejectionRecoveryPlan(
                R.string.reject_save_short, RejectAction.EXPORT_RPK,
                R.string.reject_retry_install, RejectAction.RETRY_INSTALL,
                true);
    }

    void bindViews(TextView bandTitleView, TextView bandProductView, TextView bandDeviceView,
                   TextView bandOnboardingView, InstallerUiKit.WizardStepperView wizardStepperView,
                   LinearLayout wizardKeyBoxView, LinearLayout wizardCompleteBoxView,
                   LinearLayout astroBoxPanelView, TextView astroGuideView,
                   Button copyTroubleshootingButton,
                   Button connectBandButton, Button installBandButton,
                   LinearLayout bandActionsView, LinearLayout bandSettingsView,
                   EditText addressInput, EditText authKeyInput,
                   LinearLayout bandRecoveryView, Button retryBandButton,
                   Button rescanBandButton, Button bandBluetoothSettingsButton) {
        this.bandTitleView = bandTitleView;
        this.bandProductView = bandProductView;
        this.bandDeviceView = bandDeviceView;
        this.bandOnboardingView = bandOnboardingView;
        this.wizardStepperView = wizardStepperView;
        this.wizardKeyBoxView = wizardKeyBoxView;
        this.wizardCompleteBoxView = wizardCompleteBoxView;
        this.astroBoxPanelView = astroBoxPanelView;
        this.astroGuideView = astroGuideView;
        this.copyTroubleshootingButton = copyTroubleshootingButton;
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
        if (this.copyTroubleshootingButton != null) {
            this.copyTroubleshootingButton.setOnClickListener(v -> copyTroubleshootingSummary());
        }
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
        nearbyBandPicker = new NearbyBandPicker(activity, host.palette(), adapter, selected, diagnostics::hasMatchingLogAddress,
                entry -> selectWearable(entry.name(), entry.address(), installAfter),
                () -> host.withBluetooth(false, () -> pickBand(installAfter)));
        nearbyBandPicker.show();
    }

    void claimLogDevice(WearableLog.DeviceRecord record, boolean updateAddress, boolean installAfter) {
        if (record == null) return;
        WearableProfile.UnsupportedInfo unsupported =
                WearableProfile.classifyUnsupported(record.displayName(), record.model());
        if (unsupported != null) {
            String title = record.titleOrFallback("该设备");
            host.setStatus(activity.getString(R.string.band_rtos_unsupported,
                    title, unsupported.reason(), unsupported.alternatives()));
            return;
        }
        String mac = record.address();
        WearableProfile profile = record.profile();
        if (profile != null && profile.isAndroidWatchApk()) {
            host.changeWearable(profile, null);
            host.showWatchSettingsAndNotice();
            if (profile.usesLegacyDirectAdbPort()) {
                host.setStatus(activity.getString(R.string.watch_detected_huawei_notice));
            } else if (profile.isOppoOnePlusWatch()) {
                host.setStatus(activity.getString(R.string.watch_detected_oppo_notice,
                        activity.getString(profile.label)));
            } else {
                host.setStatus(activity.getString(R.string.band_log_watch_claimed));
            }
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
        WearableProfile.UnsupportedInfo unsupported = WearableProfile.classifyUnsupported(name, "");
        if (unsupported != null) {
            host.setStatus(activity.getString(R.string.band_rtos_unsupported,
                    name == null || name.isEmpty() ? mac : name,
                    unsupported.reason(), unsupported.alternatives()));
            return;
        }
        WearableProfile model = WearableProfile.fromBluetoothName(name);
        if (model != null && model.isAndroidWatchApk()) {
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
        lastCompletedInstallMac = "";
        SharedPreferences.Editor editor = host.deviceSettings().edit()
                .putString("bandProfile:" + mac, profile.name());
        if (!mac.isEmpty()) {
            editor.putString("bandAddress:" + profile.name(), mac);
        }
        editor.apply();
        host.changeWearable(profile, mac);
        if (installAfter) prepareBand(true);
        else host.setStatus("已选定设备。点「安装或更新」开始。");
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
        InstallerBottomSheet sheet = InstallerBottomSheet.create(activity, host.palette())
                .title(R.string.band_device)
                .primaryAction(R.string.band_claim_from_log, () -> host.requestLogClaim(installAfter))
                .tonalAction(R.string.band_nearby, () -> host.withBluetooth(true, () -> searchBand(installAfter)))
                .secondaryAction(android.R.string.cancel, null);
        if (names.isEmpty()) {
            sheet.message(R.string.band_paired_empty);
        } else {
            sheet.stringChoices(names.toArray(new String[0]), index -> {
                if (allDevices != null && index == devices.size()) {
                    showPairedPicker(allDevices, null, installAfter);
                    return;
                }
                BluetoothDevice device = devices.get(index);
                selectWearable(device.getName(), device.getAddress(), installAfter);
            });
        }
        sheet.show();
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
        lastCompletedInstallMac = "";
        refreshButtons();
        if (bandSession != null && bandSession.isOpen()) {
            BandSession session = bandSession;
            InstallTarget target = host.effectiveTarget(host.selectedWearable());
            GitHubRelease.Release release = host.updates().forTarget(target);
            InstallPackages.LocalPackage local = host.bandLocalPackage();
            bandIdleDeadline = SystemClock.elapsedRealtime() + BAND_IDLE_MS;
            runner.runOperationOn(runner.versionWorker(), "正在准备穿戴安装包", 75, false,
                    operation -> host.installPackages().resolve(target, release, local, operation::report), selected -> {
                        if (bandSession == session && session.isOpen()) {
                            installBand(selected, false);
                        } else if (host.isVisible()) {
                            closeSession();
                            showRecoveryActions("准备安装包时设备已断开，请重新连接后继续。", true, false);
                        }
                    }, ignored -> {}, failure -> {
                        host.setStatus(InstallerOperationRunner.failureMessage(failure, "未能准备穿戴安装包，请重试。"));
                        QuarkSoftPrompt.TimeoutGuide guide = QuarkSoftPrompt.evaluateTimeoutGuide(
                                QuarkSoftPrompt.TimeoutScope.WEAR_BAND_RPK, false, "正在下载", failure);
                        if (guide != null) host.onOperationTimeoutQuarkGuide(guide);
                    }, lastStage -> {
                        QuarkSoftPrompt.TimeoutGuide guide = QuarkSoftPrompt.evaluateTimeoutGuide(
                                QuarkSoftPrompt.TimeoutScope.WEAR_BAND_RPK, true,
                                lastStage == null || lastStage.isEmpty() ? "正在下载" : lastStage, null);
                        host.setStatus(guide != null ? guide.statusFallback() : "准备穿戴安装包超时，请重试。");
                        if (guide != null) host.onOperationTimeoutQuarkGuide(guide);
                    });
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
        host.requestLogImportDialog(installAfter);
    }

    void showMiFitnessGuide() {
        InstallerBottomSheet.create(activity, host.palette())
                .title(R.string.band_health_help)
                .message(R.string.band_log_guide)
                .primaryAction(R.string.open_health, () -> {
                    diagnostics.markWentToExportLog();
                    host.openMiFitness();
                })
                .secondaryAction(android.R.string.cancel, null)
                .show();
    }

    void showBandPairSettings() {
        InstallerBottomSheet.create(activity, host.palette())
                .title(R.string.band_pair_settings)
                .message(R.string.band_pair_guide)
                .primaryAction(R.string.band_open_bluetooth_settings, this::openBluetoothSettings)
                .secondaryAction(android.R.string.cancel, null)
                .show();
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
        lastAttemptedPkgVersion = selected.isLocal() ? "本地包" : "v" + selected.version();
        session.keepAliveEnabled = false;
        bandSession = null;
        main.removeCallbacks(checkBandConnection);
        InstallTarget target = host.effectiveTarget(host.selectedWearable());
        String sessionAddress = session.address;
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
                BandProtocol.Result result = session.protocol.install(
                        selected.bytes(), packageName, selected.versionCode(), operation::report);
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
            lastCompletedInstallMac = sessionAddress;
            refreshButtons();
            String label = (selected.isLocal() ? selected.label()
                    : activity.getString(host.packageLabelRes(target)) + " · " + selected.label()) + "\n";
            String installedVer = selected.isLocal() ? "" : selected.version();
            if (result == BandProtocol.Result.CONFIRMED) {
                host.showWearableInstallComplete(target, installedVer, label + activity.getString(
                        selected.isLocal() ? R.string.band_local_confirmed : R.string.band_confirmed));
            } else {
                host.onWearablePackageSent(target, installedVer);
                host.setStatus(label + activity.getString(R.string.band_sent));
            }
        }, ignored -> {}, failure -> {
            if (failure instanceof BandProtocol.InstallRejected rejected) {
                String msg = rejected.isLowStorage()
                        ? BandProtocol.refineLowStorageRejectionMessage(rejected, target == InstallTarget.BAND_LITE)
                        : InstallerOperationRunner.failureMessage(rejected, "手环拒绝安装。");
                WearableProfile current = host.selectedWearable();
                if (!rejected.isPrepareRejection() && current != null && current.hasQuickAppLimit()) {
                    msg = msg + "\n" + activity.getString(R.string.quickapp_limit_fail_hint);
                }
                InstallTarget defaultTarget = current != null ? current.target : target;
                showInstallRejected(rejected, msg, target, defaultTarget, selected.isLocal());
            } else {
                showRecoveryActions(InstallerOperationRunner.failureMessage(failure,
                        "认证后安装中断，请重新连接后再试。"), true, false);
                QuarkSoftPrompt.TimeoutGuide guide = evaluateBandTimeoutGuide(failure, "", true);
                if (guide != null) host.onOperationTimeoutQuarkGuide(guide);
            }
        }, lastStage -> {
            QuarkSoftPrompt.TimeoutGuide guide = QuarkSoftPrompt.evaluateTimeoutGuide(
                    QuarkSoftPrompt.TimeoutScope.WEAR_BAND_RPK, true, lastStage, null);
            showRecoveryActions(guide != null ? guide.statusFallback()
                    : "穿戴安装超时。请先在穿戴设备上查看安装状态。", true, false);
            if (guide != null) host.onOperationTimeoutQuarkGuide(guide);
        });
    }

    @SuppressLint("MissingPermission")
    private void connectBand(boolean readLatest, boolean installAfter) {
        if (host.packages() == null || runner.isBusy() || bandSession != null) return;
        BandDiagnostics.Trace trace = bandDiagnostics.begin();
        trace.event("connect.request", "one_tap", installAfter);
        String manual = authKeyText().trim();
        BluetoothAdapter adapter = bluetooth();
        if (adapter == null) {
            trace.event("connect.adapter_unavailable");
            return;
        }
        String mac = WearableLog.address(addressText());
        if (mac.isEmpty()) {
            trace.event("connect.address_needed");
            host.openBandAdvancedTools();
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
        WearableProfile.UnsupportedInfo unsupported = WearableProfile.classifyUnsupported(device.getName(), "");
        if (unsupported != null) {
            trace.event("connect.rtos_unsupported");
            host.setStatus(activity.getString(R.string.band_rtos_unsupported,
                    device.getName() == null ? mac : device.getName(),
                    unsupported.reason(), unsupported.alternatives()));
            return;
        }
        WearableProfile detected = WearableProfile.fromBluetoothName(device.getName());
        if (detected != null && detected.isAndroidWatchApk()) {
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
        List<byte[]> candidateKeys;
        try {
            candidateKeys = manual.isEmpty() && diagnostics.hasImportedKeys()
                    ? diagnostics.copyImportedKeys(mac)
                    : Collections.singletonList(BandProtocol.parseKey(manual));
        } catch (IllegalArgumentException invalid) {
            trace.event("connect.key_unavailable", "manual", !manual.isEmpty());
            if (manual.isEmpty()) requestBandLog(installAfter);
            else {
                host.openBandAdvancedTools();
                authKeyInput.setError(invalid.getMessage());
            }
            return;
        }
        if (candidateKeys.isEmpty()) {
            trace.event("connect.key_unmatched");
            host.setStatus(activity.getString(R.string.band_log_no_match));
            requestBandLog(installAfter);
            return;
        }
        WearableProfile profile = host.selectedWearable();
        InstallTarget target = host.effectiveTarget(profile);
        GitHubRelease.Release release = host.updates().forTarget(target);
        InstallPackages.LocalPackage local = host.bandLocalPackage();
        int bondState = device.getBondState();
        observedBand = device;
        observedBandTrace = trace;
        observeBandUntil = SystemClock.elapsedRealtime() + TimeUnit.MINUTES.toMillis(4);
        trace.event("connect.parameters", "profile", profile, "prefers_v1", profile != null && profile.prefersV1Spp(),
                "bond", bondState, "manual_key", !manual.isEmpty(), "candidates", candidateKeys.size());
        runner.runOperation(activity.getString(R.string.band_connect), installAfter ? 210 : 150, false,
                operation -> {
                    operation.setBandTrace(trace);
                    try {
                        InstallPackages.Selected selected = installAfter
                                ? host.installPackages().resolve(target, release, local, operation::report) : null;
                        if (selected != null) {
                            lastAttemptedPkgVersion = selected.isLocal() ? "本地包" : "v" + selected.version();
                        }
                        if ((Build.VERSION.SDK_INT < 31 || activity.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)
                                == PackageManager.PERMISSION_GRANTED) && adapter.isDiscovering()) {
                            adapter.cancelDiscovery();
                        }
                        return new PreparedBand(openBand(device, mac, candidateKeys, profile, operation, trace), selected);
                    } catch (Exception failure) {
                        trace.failure("connect.operation_failed", failure);
                        throw failure;
                    } finally {
                        for (byte[] candidate : candidateKeys) {
                            if (candidate != null) Arrays.fill(candidate, (byte) 0);
                        }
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
                    QuarkSoftPrompt.TimeoutGuide guide = evaluateBandTimeoutGuide(failure, "", installAfter);
                    if (guide != null && (installAfter || guide.kind() == QuarkSoftPrompt.TimeoutKind.DOWNLOAD_TIMEOUT)) {
                        host.onOperationTimeoutQuarkGuide(guide);
                    }
                }, lastStage -> {
                    QuarkSoftPrompt.TimeoutGuide guide = QuarkSoftPrompt.evaluateTimeoutGuide(
                            QuarkSoftPrompt.TimeoutScope.WEAR_BAND_RPK, true, lastStage, null);
                    showRecoveryActions(guide != null ? guide.statusFallback()
                            : "连接穿戴设备超时，请重试。", installAfter, false);
                    if (guide != null && (installAfter || guide.kind() == QuarkSoftPrompt.TimeoutKind.DOWNLOAD_TIMEOUT)) {
                        host.onOperationTimeoutQuarkGuide(guide);
                    }
                });
    }

    static QuarkSoftPrompt.TimeoutGuide evaluateBandTimeoutGuide(Throwable failure,
                                                                 String stageHint,
                                                                 boolean installIntent) {
        QuarkSoftPrompt.TimeoutGuide direct = QuarkSoftPrompt.evaluateTimeoutGuide(
                QuarkSoftPrompt.TimeoutScope.WEAR_BAND_RPK, false, stageHint, failure);
        if (direct != null) return direct;
        if (!installIntent || failure == null) return null;
        String msg = failure.getMessage() == null ? "" : failure.getMessage();
        if (msg.contains("旧蓝牙配对尚未释放") || msg.contains("系统蓝牙配对未完成")) {
            return QuarkSoftPrompt.buildTimeoutGuide(
                    QuarkSoftPrompt.TimeoutKind.INSTALL_TIMEOUT,
                    QuarkSoftPrompt.TimeoutScope.WEAR_BAND_RPK);
        }
        return null;
    }

    private void showRecoveryActions(String message, boolean installAfter, boolean offerBluetoothSettings) {
        lastRejectedMessage = message;
        host.setStatus(message);
        if (astroBoxPanelView != null) astroBoxPanelView.setVisibility(View.GONE);
        if (astroGuideView != null) astroGuideView.setVisibility(View.VISIBLE);
        retryBandButton.setText(R.string.band_retry);
        retryBandButton.setVisibility(View.VISIBLE);
        rescanBandButton.setText(R.string.band_nearby);
        rescanBandButton.setVisibility(View.VISIBLE);
        bandBluetoothSettingsButton.setVisibility(offerBluetoothSettings ? View.VISIBLE : View.GONE);
        retryBandButton.setOnClickListener(view -> prepareBand(installAfter));
        rescanBandButton.setOnClickListener(view -> host.withBluetooth(true, () -> searchBand(installAfter)));
        bandRecoveryView.setVisibility(View.VISIBLE);
        bandActionsView.setVisibility(View.GONE);
    }

    private void showInstallRejected(BandProtocol.InstallRejected rejected,
                                     String message,
                                     InstallTarget attemptedTarget,
                                     InstallTarget profileDefaultTarget,
                                     boolean isLocal) {
        lastRejectedMessage = message;
        host.setStatus(message);
        RejectionRecoveryPlan plan = planRejectionRecovery(
                rejected, attemptedTarget, profileDefaultTarget, isLocal);
        bindRejectionButton(retryBandButton, plan.primaryLabelRes(), plan.primaryAction());
        bindRejectionButton(rescanBandButton, plan.secondaryLabelRes(), plan.secondaryAction());
        bandBluetoothSettingsButton.setVisibility(View.GONE);
        if (astroGuideView != null) {
            astroGuideView.setVisibility(plan.showAstroBoxGuide() ? View.VISIBLE : View.GONE);
        }
        if (astroBoxPanelView != null) astroBoxPanelView.setVisibility(View.VISIBLE);
        bandRecoveryView.setVisibility(View.VISIBLE);
        bandActionsView.setVisibility(View.GONE);
    }

    private void bindRejectionButton(Button button, int labelRes, RejectAction action) {
        if (action == RejectAction.NONE || labelRes == 0) {
            button.setVisibility(View.GONE);
            button.setOnClickListener(null);
            return;
        }
        button.setText(labelRes);
        button.setVisibility(View.VISIBLE);
        button.setOnClickListener(view -> {
            switch (action) {
                case SWITCH_LITE_AND_RETRY -> {
                    host.switchCurrentProfileToLite();
                    prepareBand(false, true);
                }
                case RESTORE_FULL_AND_RETRY -> {
                    host.restoreCurrentProfileToFull();
                    prepareBand(false, true);
                }
                case RETRY_INSTALL -> prepareBand(true);
                case RESELECT_MODEL -> host.openWearableCatalog();
                case EXPORT_RPK -> host.exportRpkToDownloadsOrChoose();
                default -> {}
            }
        });
    }

    private void copyTroubleshootingSummary() {
        WearableProfile profile = host.selectedWearable();
        String profileLabel = profile == null ? "" : activity.getString(profile.label);
        String variant = profile == null ? "RPK" : activity.getString(host.packageLabelRes(host.effectiveTarget(profile)));
        String summary = BandWizard.formatTroubleshootingSummary(
                host.appVersion(),
                profileLabel,
                variant,
                lastAttemptedPkgVersion,
                Build.MANUFACTURER,
                Build.MODEL,
                Build.VERSION.SDK_INT,
                lastRejectedMessage,
                Instant.now(),
                ZoneId.systemDefault());
        ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("腕上车控安装求助摘要", summary));
            host.setStatus(activity.getString(R.string.reject_summary_copied) + "\n\n" + summary);
            if (astroBoxPanelView != null) astroBoxPanelView.setVisibility(View.VISIBLE);
            bandRecoveryView.setVisibility(View.VISIBLE);
        }
    }

    @SuppressLint("MissingPermission")
    private BandSession openBand(BluetoothDevice device, String mac, List<byte[]> candidateKeys, WearableProfile profile,
                                 InstallerOperationRunner.Operation operation, BandDiagnostics.Trace trace)
            throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        boolean prefersV1 = profile != null && profile.prefersV1Spp();

        // First-generation SPP V1 devices (Band 8 Pro / Watch H1) accept standard SPP RFCOMM
        // directly over their existing Classic Bluetooth bond once Mi Fitness releases the socket.
        if (prefersV1 && device.getBondState() == BluetoothDevice.BOND_BONDED) {
            trace.event("v1.direct_bonded_try");
            operation.report("正在通过已配对蓝牙直连穿戴设备", -1);
            BandSession directCandidate = tryConnectAndAuth(device, mac, candidateKeys, profile, false, operation, trace, true);
            if (directCandidate != null) {
                trace.event("v1.direct_bonded_ok");
                return directCandidate;
            }
            trace.event("v1.direct_bonded_fallback_reset");
        }

        if (device.getBondState() != BluetoothDevice.BOND_NONE) resetBond(device, operation, trace);
        trace.event("pairing.begin", "bond", device.getBondState());
        awaitPairing(device, operation, trace);
        trace.event("pairing.end", "bond", device.getBondState());
        return tryConnectAndAuth(device, mac, candidateKeys, profile, !prefersV1, operation, trace, false);
    }

    private BandSession tryConnectAndAuth(BluetoothDevice device, String mac, List<byte[]> candidateKeys,
                                          WearableProfile profile, boolean preferDirectChannel,
                                          InstallerOperationRunner.Operation operation,
                                          BandDiagnostics.Trace trace, boolean swallowLinkErrors)
            throws Exception {
        BluetoothSocket socket = null;
        BandSession candidate = null;
        boolean authenticated = false;
        try {
            try {
                if (!swallowLinkErrors) {
                    operation.report("配对成功，正在连接穿戴设备", -1);
                }
                BandRfcomm.Connected connected = BandRfcomm.open(device, preferDirectChannel, null,
                        runner.deadlines(), operation::attach, trace);
                socket = connected.socket();
                candidate = new BandSession(mac, socket, connected.route(), connected.directRejected(),
                        profile, trace);
            } catch (IOException failed) {
                if (swallowLinkErrors) {
                    trace.failure("v1.direct_bonded_socket_failed", failed);
                    return null;
                }
                throw new BandConnectionFailure(failed);
            }
            operation.report(candidateKeys.size() > 1 ? "正在自动匹配手环 AuthKey" : "正在认证手环", -1);
            candidate.protocol.authenticate(candidateKeys, Build.VERSION.SDK_INT, Build.MODEL);
            authenticated = true;
            return candidate;
        } catch (InterruptedException interrupted) {
            throw interrupted;
        } catch (InstallFailure authFailure) {
            if (swallowLinkErrors && (authFailure.getCause() instanceof IOException)) {
                trace.failure("v1.direct_bonded_auth_io_failed", authFailure);
                return null;
            }
            throw authFailure;
        } catch (IOException ioFailure) {
            if (swallowLinkErrors) {
                trace.failure("v1.direct_bonded_io_failed", ioFailure);
                return null;
            }
            throw ioFailure;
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
            host.setStatus("连接已断开。请回到助手后重新连接。");
            return;
        }
        bandSession = session;
        session.keepAliveEnabled = profile == WearableProfile.BAND_10_PRO
                && session.protocol.activeMode() == BandWire.Mode.V2;
        bandIdleDeadline = SystemClock.elapsedRealtime() + BAND_IDLE_MS;
        if (profile != null) {
            host.deviceSettings().edit().putString("bandAddress:" + profile.name(), session.address)
                    .putString("bandProfile:" + session.address, profile.name()).apply();
        }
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
        if (expired) host.setStatus("空闲连接已释放。下次安装时会自动重新连接。");
        else showRecoveryActions("设备连接已断开，请重新连接。", false, false);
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
                activity.getString(host.packageLabelRes(host.effectiveTarget(profile)))));
        bandDeviceView.setText(bandSession != null ? activity.getString(R.string.band_connected, mac)
                : known ? activity.getString(R.string.band_remembered, mac)
                : !mac.isEmpty() ? activity.getString(R.string.band_selected, mac)
                : activity.getString(R.string.band_unselected));
        bandDeviceView.setTextColor(bandSession != null ? host.accentColor() : host.secondaryColor());
        bandOnboardingView.setText(onboardingTextRes(profile));
        bandOnboardingView.setVisibility(bandSession == null ? View.VISIBLE : View.GONE);
        installBandButton.setText(mac.isEmpty() ? R.string.band_find_install : R.string.install_or_update);

        boolean manualKeyReady = authKeyText().trim().matches("(?i)(?:0x)?[0-9a-f]{32}");
        boolean hasAuthKey = !mac.isEmpty() && (manualKeyReady || diagnostics.hasUsableKeyFor(mac) || bandSession != null);
        boolean installCompleted = !mac.isEmpty() && mac.equals(lastCompletedInstallMac);
        BandWizard.Step step = BandWizard.currentStep(
                !mac.isEmpty(),
                hasAuthKey,
                diagnostics.canAutoReadLatestLogFolder(),
                installCompleted);
        if (wizardStepperView != null) {
            String summary = BandWizard.formatWizardBarText(
                    step,
                    activity.getString(R.string.wizard_step_1),
                    activity.getString(R.string.wizard_step_2),
                    activity.getString(R.string.wizard_step_3),
                    activity.getString(R.string.wizard_step_4));
            wizardStepperView.setStep(step, summary);
        }
        if (wizardKeyBoxView != null) {
            wizardKeyBoxView.setVisibility(step == BandWizard.Step.IMPORT_KEY ? View.VISIBLE : View.GONE);
        }
        if (wizardCompleteBoxView != null) {
            wizardCompleteBoxView.setVisibility(installCompleted ? View.VISIBLE : View.GONE);
        }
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
