package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.SystemClock;

import java.util.function.Consumer;

/** Ranges the reviewed address and forwards other named advertisements for reconnection only. */
final class LynkKeyBroadcast {
    private static final long FAST_AFTER_SAMPLE_MS = 20_000L;
    private static final String DIAG_ENGINE = "LYNK_KEY";
    private final Context context;
    private final BleCarTransport transport;
    private final GalaxyKeyScanHealthPolicy.StartBudget budget;
    private final LynkKeyAutomation key;
    private final LynkKeyAutomation.Run run;
    private final Runnable onUpgradeToFast;
    private long retryAt;
    private long lastSeen = -1;
    private long scanStartedAt = -1;
    private long lastCallbackAt = -1;
    private long lastRestartAt = -1;
    private int consecutiveStaleRestarts;
    private boolean fast;
    private int currentScanMode = ScanSettings.SCAN_MODE_BALANCED;
    private String reconnectName = "";
    private String scanAddress = "";
    private java.util.List<GenericKeyBroadcastParser.FilterSpec> activeAuxSpecs = java.util.Collections.emptyList();
    private boolean disableAuxFiltersFallback;
    private String error = "";
    private GalaxyProximity.ScanState state = GalaxyProximity.ScanState.STOPPED;

    LynkKeyBroadcast(Context context, BleCarTransport transport, GalaxyKeyScanHealthPolicy.StartBudget budget,
                     LynkKeyAutomation key, LynkKeyAutomation.Run run) {
        this(context, transport, budget, key, run, null);
    }

    LynkKeyBroadcast(Context context, BleCarTransport transport, GalaxyKeyScanHealthPolicy.StartBudget budget,
                     LynkKeyAutomation key, LynkKeyAutomation.Run run, Runnable onUpgradeToFast) {
        this.context = context;
        this.transport = transport;
        this.budget = budget;
        this.key = key;
        this.run = run;
        this.onUpgradeToFast = onUpgradeToFast;
    }

    GalaxyProximity.ScanState state() { return state; }
    String error() { return error; }

    long staleSilenceMs(long now) {
        long lastEvidence = Math.max(scanStartedAt, lastCallbackAt);
        return lastEvidence <= 0L || now < lastEvidence ? -1L : (now - lastEvidence);
    }

    void resetStaleRestarts() { consecutiveStaleRestarts = 0; }

    private long burstStart = -1L;

    /** Request a filtered pulse for the next update. Never synthesize a valid BLE observation. */
    void triggerPostAudioDisconnectBurst(long disconnectedAt) {
        burstStart = disconnectedAt;
    }

    boolean onScreenOn(long now, boolean connectedRssiActive, boolean homeSuppressed) {
        if (connectedRssiActive || homeSuppressed) return false;
        if (!GalaxyKeyScanHealthPolicy.shouldRecoverOnScreenOn(
                transport.scanning(), now, scanStartedAt, lastCallbackAt)) {
            return false;
        }
        if (!transport.scanning()) {
            consecutiveStaleRestarts = 0;
            return true;
        }
        lastRestartAt = now;
        consecutiveStaleRestarts++;
        transport.stopScanning();
        state = GalaxyProximity.ScanState.RECOVERING;
        return true;
    }

    boolean onDozeExit(long now, boolean deviceIdleMode, boolean connectedRssiActive, boolean homeSuppressed) {
        if (connectedRssiActive || homeSuppressed) return false;
        if (!GalaxyKeyScanHealthPolicy.shouldRecoverOnDozeExit(
                deviceIdleMode, transport.scanning(), now, scanStartedAt, lastCallbackAt)) {
            return false;
        }
        if (!transport.scanning()) {
            consecutiveStaleRestarts = 0;
            return true;
        }
        lastRestartAt = now;
        consecutiveStaleRestarts++;
        transport.stopScanning();
        state = GalaxyProximity.ScanState.RECOVERING;
        return true;
    }

    void update(long now, boolean preparingWindow, boolean discoverByName, Consumer<CarTransport.Sample> samples,
                Consumer<CarTransport.Sample> reconnectSamples) {
        update(now, preparingWindow, false, false, false, discoverByName, samples, reconnectSamples);
    }

    void update(long now, boolean preparingWindow, boolean homeSuppressed, boolean discoverByName,
                Consumer<CarTransport.Sample> samples, Consumer<CarTransport.Sample> reconnectSamples) {
        update(now, preparingWindow, homeSuppressed, false, false, discoverByName, samples, reconnectSamples);
    }

    void update(long now, boolean preparingWindow, boolean homeSuppressed, boolean awayIdle,
                boolean discoverByName, Consumer<CarTransport.Sample> samples,
                Consumer<CarTransport.Sample> reconnectSamples) {
        update(now, preparingWindow, homeSuppressed, awayIdle, false, discoverByName, samples, reconnectSamples);
    }

    @SuppressLint("MissingPermission")
    void update(long now, boolean preparingWindow, boolean homeSuppressed, boolean awayIdle,
                boolean keepBalancedForScreenOffUnlock,
                boolean discoverByName, Consumer<CarTransport.Sample> samples,
                Consumer<CarTransport.Sample> reconnectSamples) {
        boolean burst = burstStart >= 0 && now >= burstStart
                && now - burstStart < GenericKeyCarAudioMonitor.POST_DISCONNECT_BURST_MS;
        burstStart = -1L;
        boolean wantFast = !preparingWindow && !homeSuppressed
                && (burst || (lastSeen >= 0L && now - lastSeen <= FAST_AFTER_SAMPLE_MS));
        int desiredMode = GalaxyKeyPowerSavePolicy.desiredScanMode(
                wantFast, homeSuppressed, awayIdle, keepBalancedForScreenOffUnlock);
        String nameFilter = discoverByName ? key.savedName() : "";
        String reviewedAddress = key.reviewedScanAddress(run);
        java.util.List<GenericKeyBroadcastParser.FilterSpec> auxSpecs = disableAuxFiltersFallback
                ? java.util.Collections.emptyList()
                : key.auxiliaryStandbyFilterSpecs();
        if (transport.scanning() && desiredMode == currentScanMode && nameFilter.equals(reconnectName)
                && scanAddress.equals(reviewedAddress)
                && java.util.Objects.equals(auxSpecs, activeAuxSpecs)) return;
        if (now < Math.max(retryAt, budget.nextStartAt(now))) {
            if (!transport.scanning()) state = error.isEmpty() ? GalaxyProximity.ScanState.STARTING : GalaxyProximity.ScanState.RECOVERING;
            return;
        }
        fast = wantFast;
        currentScanMode = desiredMode;
        reconnectName = nameFilter;
        scanAddress = reviewedAddress;
        activeAuxSpecs = auxSpecs;
        budget.started(now);
        try {
            transport.startScanning(context, reviewedAddress, nameFilter,
                    MultiVehicleKeyStandbyRouter.toAndroidScanFilters(auxSpecs),
                    desiredMode,
                    (ad, sample) -> {
                        if (!key.current(run)) return;
                        lastCallbackAt = SystemClock.elapsedRealtime();
                        consecutiveStaleRestarts = 0;
                        String advertised = BleCarTransport.advertisedName(ad);
                        String name = advertised;
                        if (reviewedAddress.equals(sample.address()) && (name == null || name.isEmpty())) {
                            try {
                                name = ad.getDevice().getName();
                            } catch (SecurityException denied) {
                                return;
                            }
                        }
                        if (key.matchesBroadcast(run, sample.address(), name)) samples.accept(sample);
                        else if (KeyReconnectDiscovery.matchesName(nameFilter, advertised)
                                || !nameFilter.isEmpty()
                                && LynkKeyLink.matchesAdvertisement(reviewedAddress, nameFilter, key.pickerMatchMode(), sample.address(), name)) {
                            reconnectSamples.accept(sample);
                        } else {
                            key.forwardAuxiliaryAdvertisement(ad);
                        }
                    },
                    key::forwardAuxiliaryAdvertisement,
                    code -> {
                        if (!disableAuxFiltersFallback
                                && code == android.bluetooth.le.ScanCallback.SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES
                                && !activeAuxSpecs.isEmpty()) {
                            disableAuxFiltersFallback = true;
                        }
                        failed(SystemClock.elapsedRealtime(), code);
                    });
            scanStartedAt = now;
            error = "";
            state = fast ? GalaxyProximity.ScanState.FAST
                    : (desiredMode == ScanSettings.SCAN_MODE_LOW_POWER
                            ? GalaxyProximity.ScanState.LOW_POWER : GalaxyProximity.ScanState.BALANCED);
            Context appCtx = context == null ? null : context.getApplicationContext();
            if (appCtx instanceof GarageApp garageApp) {
                long sessionId = run == null ? 0L : run.id();
                if (desiredMode == ScanSettings.SCAN_MODE_LOW_POWER) {
                    FeedbackDiagnosticProbes.recordBleLifecycle(garageApp, DIAG_ENGINE, sessionId,
                            FeedbackDiagnosticProbes.MARKER_LOW_POWER_BACKOFF,
                            homeSuppressed ? "reason=home_wifi" : "reason=standby_or_lock_only");
                } else if (awayIdle && keepBalancedForScreenOffUnlock) {
                    FeedbackDiagnosticProbes.recordBleLifecycle(garageApp, DIAG_ENGINE, sessionId,
                            FeedbackDiagnosticProbes.MARKER_BALANCED_AWAY_KEEP,
                            "tick=15s, scan=BALANCED");
                }
            }
        } catch (IllegalStateException | SecurityException | IllegalArgumentException unavailable) {
            failed(now, 0);
        }
    }

    void checkHealth(long now, boolean connectedRssiActive, boolean interactive, boolean forceInteractive) {
        checkHealth(now, connectedRssiActive, false, interactive, forceInteractive, false);
    }

    void checkHealth(long now, boolean connectedRssiActive, boolean homeSuppressed,
                     boolean interactive, boolean forceInteractive) {
        checkHealth(now, connectedRssiActive, homeSuppressed, interactive, forceInteractive, false);
    }

    void checkHealth(long now, boolean connectedRssiActive, boolean homeSuppressed,
                     boolean interactive, boolean forceInteractive, boolean interactiveAwayBackoff) {
        var action = GalaxyKeyScanHealthPolicy.evaluate(transport.scanning(), connectedRssiActive,
                homeSuppressed, interactive, forceInteractive, interactiveAwayBackoff,
                now, scanStartedAt, lastCallbackAt, lastRestartAt,
                consecutiveStaleRestarts);
        if (action == GalaxyKeyScanHealthPolicy.Action.NONE) return;
        lastRestartAt = now;
        consecutiveStaleRestarts++;
        transport.stopScanning();
        state = GalaxyProximity.ScanState.RECOVERING;
    }

    // Priority timer only. This does not feed distance samples or vehicle presence to the engine.
    void requestFastScan(long at) {
        if (at <= lastSeen) return;
        lastSeen = at;
        if (!fast && onUpgradeToFast != null) onUpgradeToFast.run();
    }

    private void failed(long now, int code) {
        retryAt = now + GalaxyKeyScanHealthPolicy.retryDelayMs(code);
        if (GalaxyKeyScanHealthPolicy.requiresHardReset(code)) transport.stopScanning();
        error = code == 0 ? "扫描暂不可用，等待蓝牙恢复" : "扫描失败（系统错误 " + code + "），等待重试";
        state = GalaxyProximity.ScanState.RECOVERING;
    }

    void pause(GalaxyProximity.ScanState reason) {
        burstStart = -1L;
        transport.stopScanning();
        state = reason;
        lastSeen = -1;
        error = "";
    }
}
