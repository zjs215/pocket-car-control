package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.SystemClock;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Hardware-filtered BLE scanner for {@link GenericKeyService}, combining screen-off
 * {@link ScanFilter}s, UTF-8/GB18030 AD name decoding, sticky name caching, and adaptive
 * scan-mode power management.
 */
final class GenericKeyBroadcast {
    private static final long FAST_AFTER_SAMPLE_MS = 20_000L;

    private final Context context;
    private final GalaxyKeyScanHealthPolicy.StartBudget budget;
    private final GenericKeyAutomation key;
    private final GenericKeyAutomation.Run run;
    private final Runnable onUpgradeToFast;
    private final GenericKeyBroadcastParser.StickyNameCache nameCache = new GenericKeyBroadcastParser.StickyNameCache();
    private final VehicleBeaconVerifier scanTimestamps = new VehicleBeaconVerifier();

    private BluetoothLeScanner scanner;
    private ScanCallback scanCallback;
    private GenericKeyProfile activeFilterProfile;
    private boolean activeWideFallback;
    private boolean legacyOnlyFallback;
    private int currentScanMode = ScanSettings.SCAN_MODE_BALANCED;
    private final Object scanTiming = new Object();
    private final CabinPowerPolicy cabin;
    private boolean fast;
    private long retryAt;
    private long lastSeen = -1L;
    private long scanStartedAt = -1L;
    private long lastCallbackAt = -1L;
    private long lastRestartAt = -1L;
    private int consecutiveStaleRestarts;
    private String error = "";
    private GalaxyProximity.ScanState state = GalaxyProximity.ScanState.STOPPED;

    GenericKeyBroadcast(Context context,
                        GalaxyKeyScanHealthPolicy.StartBudget budget,
                        GenericKeyAutomation key,
                        GenericKeyAutomation.Run run,
                        Runnable onUpgradeToFast, CabinPowerPolicy cabin) {
        this.context = context;
        this.budget = budget;
        this.key = key;
        this.run = run;
        this.onUpgradeToFast = onUpgradeToFast;
        this.cabin = cabin;
    }

    GalaxyProximity.ScanState state() {
        return state;
    }

    String error() {
        return error;
    }

    boolean scanning() {
        return scanCallback != null;
    }

    void resetStaleRestarts() {
        consecutiveStaleRestarts = 0;
    }

    void onScreenOn(long now, boolean connectedRssiActive, boolean homeSuppressed) {
        if (connectedRssiActive || homeSuppressed) return;
        if (!GalaxyKeyScanHealthPolicy.shouldRecoverOnScreenOn(
                scanning(), now, scanStartedAt, lastCallbackAt)) {
            return;
        }
        if (!scanning()) {
            consecutiveStaleRestarts = 0;
            return;
        }
        lastRestartAt = now;
        consecutiveStaleRestarts++;
        stopScanning();
        state = GalaxyProximity.ScanState.RECOVERING;
    }

    void update(long now,
                boolean preparingWindow,
                boolean homeSuppressed,
                boolean screenInteractive,
                Consumer<CarTransport.Sample> samples) {
        update(now, preparingWindow, homeSuppressed, false, screenInteractive, samples);
    }

    @SuppressLint("MissingPermission")
    void update(long now,
                boolean preparingWindow,
                boolean homeSuppressed,
                boolean awayIdle,
                boolean screenInteractive,
                Consumer<CarTransport.Sample> samples) {
        GenericKeyProfile currentProfile = key.profile();
        if (!currentProfile.isValid()) {
            pause(GalaxyProximity.ScanState.PAUSED);
            error = "请先配置有效的蓝牙钥匙规则";
            return;
        }
        boolean allowWideForeground = screenInteractive && !currentProfile.hasScreenOffHardwareFilter();
        List<ScanFilter> filters = GenericKeyBroadcastParser.buildScanFilters(currentProfile, allowWideForeground);
        if (filters.isEmpty()) {
            stopScanning();
            state = GalaxyProximity.ScanState.PAUSED;
            error = "前缀模式尚未捕获广播特征，请亮屏靠近车辆一次以自动学习息屏过滤特征";
            return;
        }
        boolean wantFast = !preparingWindow && !homeSuppressed && lastSeen >= 0L && now - lastSeen <= FAST_AFTER_SAMPLE_MS;
        int desiredMode = GalaxyKeyPowerSavePolicy.desiredScanMode(wantFast, homeSuppressed, awayIdle);
        if (scanning()
                && desiredMode == currentScanMode
                && allowWideForeground == activeWideFallback
                && sameFilterSignature(activeFilterProfile, currentProfile)) {
            return;
        }
        if (now < Math.max(retryAt, budget.nextStartAt(now))) {
            if (!scanning()) {
                state = error.isEmpty() ? GalaxyProximity.ScanState.STARTING : GalaxyProximity.ScanState.RECOVERING;
            }
            return;
        }

        stopScanning();
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        BluetoothLeScanner leScanner = (adapter != null && adapter.isEnabled()) ? adapter.getBluetoothLeScanner() : null;
        if (leScanner == null) {
            failed(now, 0);
            return;
        }

        fast = wantFast;
        currentScanMode = desiredMode;
        activeFilterProfile = currentProfile;
        activeWideFallback = allowWideForeground;
        budget.started(now);

        ScanCallback callback = new ScanCallback() {
            @Override public void onScanResult(int callbackType, ScanResult result) {
                if (scanCallback != this || result == null || result.getDevice() == null || !key.current(run)) return;
                String seenAddress;
                try {
                    seenAddress = GenericKeyProfile.normalizeMac(result.getDevice().getAddress());
                } catch (SecurityException denied) {
                    stopScanning();
                    failed(SystemClock.elapsedRealtime(), 0);
                    return;
                }
                if (seenAddress.isEmpty()) return;
                long callbackElapsed = SystemClock.elapsedRealtime();
                lastCallbackAt = callbackElapsed;
                consecutiveStaleRestarts = 0;

                GenericKeyBroadcastParser.ParsedAd parsed = GenericKeyBroadcastParser.parseScanResult(result, nameCache);
                GenericKeyProfile liveProfile = key.profile();
                if (!liveProfile.matchesAdvertisement(seenAddress, parsed.name())) return;

                // Discovery-only Geely hints must not restart the official app during a trip.
                if (cabin.saving() && liveProfile.isGenericGeelyAutoRule()
                        && !liveProfile.isKnownKeyAddress(seenAddress)) return;

                long timestamp = result.getTimestampNanos();
                long at = timestamp / 1_000_000L;
                if (at <= 0L || at > callbackElapsed) at = callbackElapsed;
                if (timestamp > 0L && !scanTimestamps.newTimestamp(seenAddress, timestamp)) return;

                if (liveProfile.isGenericGeelyAutoRule() && !liveProfile.isKnownKeyAddress(seenAddress)) {
                    if (result.getRssi() >= GalaxyKeyWakePolicy.GENERIC_AUTO_WAKE_DBM && result.getRssi() < 0) {
                        accepted(at);
                        key.onUnverifiedGenericAutoDiscovery(run, result, callbackElapsed);
                    }
                    return;
                }

                if (!cabin.saving()) key.maybeWakeOfficialGeelyApp(run, result, false, callbackElapsed);
                key.maybeLearnBroadcastObservation(run, seenAddress, parsed.firstServiceUuid(), parsed.firstManufacturerId());
                samples.accept(new CarTransport.Sample(seenAddress, result.getRssi(), at, callbackElapsed, "ble_scan"));
            }

            @Override public void onBatchScanResults(List<ScanResult> results) {
                if (results != null) {
                    for (ScanResult item : results) onScanResult(0, item);
                }
            }

            @Override public void onScanFailed(int errorCode) {
                if (scanCallback != this) return;
                KeyRuntimeHistory.INSTANCE.paused(KeyRuntimeHistory.Pause.SCAN_ERROR, SystemClock.elapsedRealtime());
                if (!legacyOnlyFallback && errorCode == ScanCallback.SCAN_FAILED_FEATURE_UNSUPPORTED) {
                    legacyOnlyFallback = true;
                }
                stopScanning();
                failed(SystemClock.elapsedRealtime(), errorCode);
            }
        };

        try {
            this.scanner = leScanner;
            this.scanCallback = callback;
            startHardwareFilteredScan(adapter, leScanner, filters, desiredMode, callback);
            if (scanCallback == callback) KeyRuntimeHistory.INSTANCE.scan(scanTiming, desiredMode);
            scanStartedAt = now;
            error = "";
            state = fast ? GalaxyProximity.ScanState.FAST
                    : (desiredMode == ScanSettings.SCAN_MODE_LOW_POWER
                            ? GalaxyProximity.ScanState.LOW_POWER : GalaxyProximity.ScanState.BALANCED);
        } catch (IllegalStateException | SecurityException | IllegalArgumentException unavailable) {
            stopScanning();
            failed(now, 0);
        }
    }

    @SuppressLint("MissingPermission")
    private void startHardwareFilteredScan(BluetoothAdapter adapter,
                                           BluetoothLeScanner leScanner,
                                           List<ScanFilter> filters,
                                           int desiredMode,
                                           ScanCallback callback) {
        if (!legacyOnlyFallback && supportsExtendedAdvertisingScan(adapter)) {
            try {
                ScanSettings extended = new ScanSettings.Builder()
                        .setScanMode(desiredMode)
                        .setReportDelay(0L)
                        .setLegacy(false)
                        .setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
                        .build();
                leScanner.startScan(filters, extended, callback);
                return;
            } catch (RuntimeException | LinkageError unsupported) {
                legacyOnlyFallback = true;
            }
        }
        ScanSettings legacy = new ScanSettings.Builder()
                .setScanMode(desiredMode)
                .setReportDelay(0L)
                .build();
        leScanner.startScan(filters, legacy, callback);
    }

    private static boolean supportsExtendedAdvertisingScan(BluetoothAdapter adapter) {
        try {
            return adapter != null && adapter.isLeExtendedAdvertisingSupported();
        } catch (RuntimeException | LinkageError ignored) {
            return false;
        }
    }

    private static boolean sameFilterSignature(GenericKeyProfile a, GenericKeyProfile b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        return Objects.equals(a.knownKeyAddresses(), b.knownKeyAddresses())
                && Objects.equals(a.keyName(), b.keyName())
                && a.matchMode() == b.matchMode()
                && Objects.equals(a.serviceUuid(), b.serviceUuid())
                && a.manufacturerId() == b.manufacturerId();
    }

    void checkHealth(long now, boolean connectedRssiActive, boolean homeSuppressed,
                     boolean interactive, boolean forceInteractive) {
        checkHealth(now, connectedRssiActive, homeSuppressed, interactive, forceInteractive, false);
    }

    void checkHealth(long now, boolean connectedRssiActive, boolean homeSuppressed,
                     boolean interactive, boolean forceInteractive, boolean interactiveAwayBackoff) {
        var action = GalaxyKeyScanHealthPolicy.evaluate(scanning(), connectedRssiActive,
                homeSuppressed, interactive, forceInteractive, interactiveAwayBackoff,
                now, scanStartedAt, lastCallbackAt, lastRestartAt,
                consecutiveStaleRestarts);
        if (action == GalaxyKeyScanHealthPolicy.Action.NONE) return;
        lastRestartAt = now;
        consecutiveStaleRestarts++;
        stopScanning();
        state = GalaxyProximity.ScanState.RECOVERING;
    }

    void accepted(long at) {
        if (!cabin.saving()) requestFastScan(at);
    }

    // Priority timer only. This does not feed distance samples or vehicle presence to the engine.
    void requestFastScan(long at) {
        if (at <= lastSeen) return;
        lastSeen = at;
        if (!fast && onUpgradeToFast != null) onUpgradeToFast.run();
    }

    private void failed(long now, int code) {
        retryAt = now + GalaxyKeyScanHealthPolicy.retryDelayMs(code);
        if (GalaxyKeyScanHealthPolicy.requiresHardReset(code)) stopScanning();
        error = code == 0 ? "扫描暂不可用，等待蓝牙恢复" : "扫描失败（系统错误 " + code + "），等待重试";
        state = GalaxyProximity.ScanState.RECOVERING;
    }

    void pause(GalaxyProximity.ScanState reason) {
        stopScanning();
        state = reason;
        lastSeen = -1L;
        error = "";
    }

    @SuppressLint("MissingPermission")
    void stopScanning() {
        KeyRuntimeHistory.INSTANCE.stop(scanTiming);
        ScanCallback old = scanCallback;
        BluetoothLeScanner oldScanner = scanner;
        scanCallback = null;
        scanner = null;
        activeFilterProfile = null;
        activeWideFallback = false;
        if (oldScanner != null && old != null) {
            try {
                oldScanner.stopScan(old);
            } catch (SecurityException | IllegalStateException ignored) {
            }
        }
        scanTimestamps.clear();
    }
}
