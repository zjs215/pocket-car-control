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

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Hardware-filtered BLE scanner for {@link GenericKeyService}, combining screen-off
 * {@link ScanFilter}s, UTF-8/GB18030 AD name decoding, sticky name caching, runtime
 * identity verification, and adaptive scan-mode power management.
 */
final class GenericKeyBroadcast {
    private static final long FAST_AFTER_SAMPLE_MS = 20_000L;
    static final long RUNTIME_IDENTITY_PROBE_TTL_MS = 2_500L;
    private static final long LIVE_PROFILE_CACHE_TTL_MS = 400L;
    private static final String DIAG_ENGINE = "GENERIC_KEY";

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
    private List<String> activeBondedFallbackAddresses = Collections.emptyList();
    private List<GenericKeyBroadcastParser.FilterSpec> activeAuxFilterSpecs = Collections.emptyList();
    private boolean disableAuxFiltersFallback;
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
    private GenericKeyProfile cachedCallbackProfile;
    private long cachedCallbackProfileAtMs = -1L;
    private GenericKeyProfile cachedIdentityProbeProfile;
    private long lastIdentityProbeAtMs = -1L;
    private String cachedUniqueConnectedPeer = "";
    private List<String> cachedRuntimeBondedMatches = Collections.emptyList();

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

    private long burstStart = -1L;

    /** Request a filtered pulse for the next update. Never synthesize a valid BLE observation. */
    void triggerPostAudioDisconnectBurst(long disconnectedAt) {
        burstStart = disconnectedAt;
    }

    boolean scanning() {
        return scanCallback != null;
    }

    long staleSilenceMs(long now) {
        long lastEvidence = Math.max(scanStartedAt, lastCallbackAt);
        return lastEvidence <= 0L || now < lastEvidence ? -1L : (now - lastEvidence);
    }

    void resetStaleRestarts() {
        consecutiveStaleRestarts = 0;
    }

    boolean onScreenOn(long now, boolean connectedRssiActive, boolean homeSuppressed) {
        if (connectedRssiActive || homeSuppressed) return false;
        if (!GalaxyKeyScanHealthPolicy.shouldRecoverOnScreenOn(
                scanning(), now, scanStartedAt, lastCallbackAt)) {
            return false;
        }
        if (!scanning()) {
            consecutiveStaleRestarts = 0;
            return true;
        }
        lastRestartAt = now;
        consecutiveStaleRestarts++;
        stopScanning();
        state = GalaxyProximity.ScanState.RECOVERING;
        return true;
    }

    boolean onDozeExit(long now, boolean deviceIdleMode, boolean connectedRssiActive, boolean homeSuppressed) {
        if (connectedRssiActive || homeSuppressed) return false;
        if (!GalaxyKeyScanHealthPolicy.shouldRecoverOnDozeExit(
                deviceIdleMode, scanning(), now, scanStartedAt, lastCallbackAt)) {
            return false;
        }
        if (!scanning()) {
            consecutiveStaleRestarts = 0;
            return true;
        }
        lastRestartAt = now;
        consecutiveStaleRestarts++;
        stopScanning();
        state = GalaxyProximity.ScanState.RECOVERING;
        return true;
    }

    void update(long now,
                boolean preparingWindow,
                boolean homeSuppressed,
                boolean screenInteractive,
                Consumer<CarTransport.Sample> samples) {
        update(now, preparingWindow, homeSuppressed, false, false, screenInteractive, samples);
    }

    void update(long now,
                boolean preparingWindow,
                boolean homeSuppressed,
                boolean awayIdle,
                boolean screenInteractive,
                Consumer<CarTransport.Sample> samples) {
        update(now, preparingWindow, homeSuppressed, awayIdle, false, screenInteractive, samples);
    }

    @SuppressLint("MissingPermission")
    void update(long now,
                boolean preparingWindow,
                boolean homeSuppressed,
                boolean awayIdle,
                boolean keepBalancedForScreenOffUnlock,
                boolean screenInteractive,
                Consumer<CarTransport.Sample> samples) {
        GenericKeyProfile currentProfile = key.profile();
        cachedCallbackProfile = currentProfile;
        cachedCallbackProfileAtMs = now;
        if (!currentProfile.isValid()) {
            pause(GalaxyProximity.ScanState.PAUSED);
            error = "请先配置有效的无感钥匙规则";
            return;
        }
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        List<String> allBondedMatches = currentProfile.hasScreenOffHardwareFilter()
                ? Collections.emptyList()
                : GenericKeyProbePolicy.resolveBondedMatchingAddresses(adapter, currentProfile);
        String uniqueBondedFallback = GenericKeyProbePolicy.selectUniqueBondedFallbackAddress(
                currentProfile, allBondedMatches);
        List<String> bondedFallbackAddresses = uniqueBondedFallback.isEmpty()
                ? Collections.emptyList()
                : Collections.singletonList(uniqueBondedFallback);
        boolean allowWideForeground = screenInteractive
                && !currentProfile.hasScreenOffHardwareFilter()
                && bondedFallbackAddresses.isEmpty();
        List<ScanFilter> primaryFilters = GenericKeyBroadcastParser.buildScanFilters(
                currentProfile, allowWideForeground, bondedFallbackAddresses);
        List<GenericKeyBroadcastParser.FilterSpec> auxSpecs =
                (allowWideForeground || disableAuxFiltersFallback)
                        ? Collections.emptyList()
                        : key.auxiliaryStandbyFilterSpecs();
        List<ScanFilter> filters = primaryFilters.isEmpty()
                ? primaryFilters
                : MultiVehicleKeyStandbyRouter.appendAuxiliaryScanFilters(
                        primaryFilters, MultiVehicleKeyStandbyRouter.toAndroidScanFilters(auxSpecs));
        if (filters.isEmpty()) {
            stopScanning();
            state = GalaxyProximity.ScanState.PAUSED;
            error = allBondedMatches.size() >= 2
                    ? "检测到多个同前缀已配对设备，请在钥匙配置中点选确认本车以启用息屏扫描"
                    : "前缀模式尚未锁定本车特征，请在车旁打开官方 App 连接一次或在钥匙配置中点选绑定本车";
            recordLifecycle(FeedbackDiagnosticProbes.MARKER_SCREEN_OFF_NO_HW_FILTER,
                    "mode=" + currentProfile.matchMode().id + ", name=" + currentProfile.keyName()
                            + (allBondedMatches.size() >= 2 ? ", ambiguousBonded=" + allBondedMatches.size() : ""));
            return;
        }
        if (!bondedFallbackAddresses.isEmpty()) {
            recordLifecycle(FeedbackDiagnosticProbes.MARKER_BONDED_HW_FILTER_FALLBACK,
                    "count=1");
        }
        boolean burst = burstStart >= 0 && now >= burstStart
                && now - burstStart < GenericKeyCarAudioMonitor.POST_DISCONNECT_BURST_MS && !allowWideForeground
                && key.probeSensitivity() != GenericKeyProbePolicy.Sensitivity.POWER_SAVE;
        burstStart = -1L;
        boolean wantFast = !preparingWindow && !homeSuppressed
                && (burst || (lastSeen >= 0L && now - lastSeen <= FAST_AFTER_SAMPLE_MS));
        int desiredMode = GalaxyKeyPowerSavePolicy.desiredScanMode(
                wantFast, homeSuppressed, awayIdle, keepBalancedForScreenOffUnlock);
        if (scanning()
                && desiredMode == currentScanMode
                && allowWideForeground == activeWideFallback
                && Objects.equals(activeBondedFallbackAddresses, bondedFallbackAddresses)
                && Objects.equals(activeAuxFilterSpecs, auxSpecs)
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
        BluetoothLeScanner leScanner = (adapter != null && adapter.isEnabled()) ? adapter.getBluetoothLeScanner() : null;
        if (leScanner == null) {
            failed(now, 0);
            return;
        }

        fast = wantFast;
        currentScanMode = desiredMode;
        activeFilterProfile = currentProfile;
        activeBondedFallbackAddresses = bondedFallbackAddresses;
        activeAuxFilterSpecs = auxSpecs;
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
                GenericKeyProfile liveProfile = resolveCallbackProfile(callbackElapsed);
                if (!liveProfile.matchesAdvertisement(seenAddress, parsed.name())) {
                    key.forwardAuxiliaryAdvertisement(result);
                    return;
                }
                if (liveProfile.isGenericGeelyAutoRule() && !liveProfile.isKnownKeyAddress(seenAddress)) {
                    key.forwardAuxiliaryAdvertisement(result);
                }

                // Discovery-only Geely hints must not restart the official app during a trip.
                if (cabin.saving() && liveProfile.isGenericGeelyAutoRule()
                        && !liveProfile.isKnownKeyAddress(seenAddress)) return;

                long timestamp = result.getTimestampNanos();
                long at = timestamp / 1_000_000L;
                if (at <= 0L || at > callbackElapsed) at = callbackElapsed;
                if (timestamp > 0L && !scanTimestamps.newTimestamp(seenAddress, timestamp)) return;

                boolean needsRuntimeIdentityCheck = !liveProfile.isKnownKeyAddress(seenAddress);
                String uniqueConnectedPeer = "";
                List<String> runtimeBondedMatches = Collections.emptyList();
                if (needsRuntimeIdentityCheck) {
                    if (shouldRefreshRuntimeIdentityCache(
                            lastIdentityProbeAtMs,
                            callbackElapsed,
                            sameFilterSignature(cachedIdentityProbeProfile, liveProfile))) {
                        cachedUniqueConnectedPeer = key.peekUniqueConnectedMatchingPeer();
                        cachedRuntimeBondedMatches = cachedUniqueConnectedPeer.isEmpty()
                                ? GenericKeyProbePolicy.resolveBondedMatchingAddresses(adapter, liveProfile)
                                : Collections.emptyList();
                        cachedIdentityProbeProfile = liveProfile;
                        lastIdentityProbeAtMs = callbackElapsed;
                    }
                    uniqueConnectedPeer = cachedUniqueConnectedPeer;
                    runtimeBondedMatches = cachedRuntimeBondedMatches;
                }
                GenericKeyProbePolicy.RuntimeAdIdentity adIdentity =
                        GenericKeyProbePolicy.evaluateRuntimeAdvertisementIdentity(
                                liveProfile, seenAddress, parsed.name(), uniqueConnectedPeer, runtimeBondedMatches);
                if (adIdentity == GenericKeyProbePolicy.RuntimeAdIdentity.REJECTED) {
                    return;
                }
                if (adIdentity == GenericKeyProbePolicy.RuntimeAdIdentity.DISCOVERY_ONLY) {
                    if (liveProfile.isGenericGeelyAutoRule()) {
                        if (result.getRssi() >= GalaxyKeyWakePolicy.GENERIC_AUTO_WAKE_DBM && result.getRssi() < 0) {
                            accepted(at);
                            key.onUnverifiedGenericAutoDiscovery(run, result, seenAddress, parsed.name(), callbackElapsed);
                        }
                    } else if (result.getRssi() > -127 && result.getRssi() < 0) {
                        // Unconfirmed prefix/ambiguous beacons cannot feed ranging samples and must
                        // not pin the scanner in 20s SCAN_MODE_LOW_LATENCY ("快速扫描").
                        key.onUnverifiedCandidateDiscovery(run, result, seenAddress, parsed.name(), false, callbackElapsed);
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
                if (!disableAuxFiltersFallback
                        && errorCode == ScanCallback.SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES
                        && !activeAuxFilterSpecs.isEmpty()) {
                    disableAuxFiltersFallback = true;
                }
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
            if (desiredMode == ScanSettings.SCAN_MODE_LOW_POWER) {
                recordLifecycle(FeedbackDiagnosticProbes.MARKER_LOW_POWER_BACKOFF,
                        homeSuppressed ? "reason=home_wifi" : "reason=standby_or_lock_only");
            } else if (awayIdle && keepBalancedForScreenOffUnlock) {
                recordLifecycle(FeedbackDiagnosticProbes.MARKER_BALANCED_AWAY_KEEP,
                        "tick=15s, scan=BALANCED");
            }
        } catch (IllegalStateException | SecurityException | IllegalArgumentException unavailable) {
            stopScanning();
            failed(now, 0);
        }
    }

    private void recordLifecycle(String marker, String detail) {
        Context appCtx = context == null ? null : context.getApplicationContext();
        if (appCtx instanceof GarageApp garageApp) {
            FeedbackDiagnosticProbes.recordBleLifecycle(
                    garageApp, DIAG_ENGINE, run == null ? 0L : run.id(), marker, detail);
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

    static boolean shouldRefreshRuntimeIdentityCache(
            long lastProbeAtElapsedMs,
            long nowElapsedMs,
            boolean sameProfileSignature) {
        return !sameProfileSignature
                || lastProbeAtElapsedMs < 0L
                || nowElapsedMs < lastProbeAtElapsedMs
                || (nowElapsedMs - lastProbeAtElapsedMs) >= RUNTIME_IDENTITY_PROBE_TTL_MS;
    }

    private GenericKeyProfile resolveCallbackProfile(long nowElapsedMs) {
        if (cachedCallbackProfile != null
                && cachedCallbackProfileAtMs >= 0L
                && nowElapsedMs >= cachedCallbackProfileAtMs
                && (nowElapsedMs - cachedCallbackProfileAtMs) < LIVE_PROFILE_CACHE_TTL_MS) {
            return cachedCallbackProfile;
        }
        GenericKeyProfile fresh = key.profile();
        cachedCallbackProfile = fresh;
        cachedCallbackProfileAtMs = nowElapsedMs;
        return fresh;
    }

    private void invalidateCallbackCaches() {
        cachedCallbackProfile = null;
        cachedCallbackProfileAtMs = -1L;
        cachedIdentityProbeProfile = null;
        lastIdentityProbeAtMs = -1L;
        cachedUniqueConnectedPeer = "";
        cachedRuntimeBondedMatches = Collections.emptyList();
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
        burstStart = -1L;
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
        activeBondedFallbackAddresses = Collections.emptyList();
        activeWideFallback = false;
        invalidateCallbackCaches();
        if (oldScanner != null && old != null) {
            try {
                oldScanner.stopScan(old);
            } catch (SecurityException | IllegalStateException ignored) {
            }
        }
        scanTimestamps.clear();
    }
}
