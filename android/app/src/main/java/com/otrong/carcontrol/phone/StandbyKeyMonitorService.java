package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import java.util.Collections;
import java.util.List;

/**
 * Lightweight zero-polling foreground BLE standby service active ONLY when the current active
 * cockpit vehicle has no running proximity key service of its own (e.g. switched to a two-wheel
 * electric scooter or an unmonitored secondary car) while one or more armed background four-wheel
 * vehicles in the garage have proximity key monitoring enabled.
 *
 * <p>Power & coexistence discipline:
 * <ul>
 *   <li>Runs zero periodic {@code Handler} ticks, zero {@code WakeLock}s, zero location providers,
 *       and zero GATT connection probes — relying strictly on controller-offloaded hardware
 *       {@link ScanFilter}s in {@link ScanSettings#SCAN_MODE_BALANCED}.</li>
 *   <li>Honors {@link ProximityMonitorRuntime}'s charging pause and Wi-Fi network suppression gates,
 *       halting BLE scanning completely while paused.</li>
 *   <li>Retires immediately ({@link #stopSelf()}) the moment an active-vehicle key service starts
 *       or the user switches back to the target vehicle.</li>
 * </ul>
 */
public final class StandbyKeyMonitorService extends Service {

    static final String CHANNEL = "standby_key_monitor";
    static final String ACTION_REFRESH = "com.otrong.carcontrol.phone.STANDBY_KEY_REFRESH";
    static final String ACTION_STOP = "com.otrong.carcontrol.phone.STANDBY_KEY_STOP";
    static final int NOTICE_ID = 6110;
    private static final long RETRY_DELAY_MS = 5_000L;

    private static volatile boolean runningInstance;

    static boolean isRunning() {
        return runningInstance;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ProximityMonitorRuntime runtime = new ProximityMonitorRuntime();
    private final GalaxyKeyScanHealthPolicy.StartBudget scanBudget =
            new GalaxyKeyScanHealthPolicy.StartBudget();
    private final Runnable delayedRetry = this::refreshStandbyState;

    private GarageApp app;
    private boolean startedForeground;
    private boolean observingEnvironment;
    private boolean observingClock;
    private boolean observingBtState;

    private BluetoothLeScanner scanner;
    private ScanCallback scanCallback;
    private List<GenericKeyBroadcastParser.FilterSpec> activeSpecs = Collections.emptyList();
    private boolean compactFilterFallback;
    private boolean legacyOnlyFallback;
    private long scanStartedAtMs = -1L;
    private long lastCallbackAtMs = -1L;
    private long retryAtElapsedMs = 0L;
    private String lastNotificationBody = "";

    private final BroadcastReceiver btStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) return;
            int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
            if (state == BluetoothAdapter.STATE_OFF) {
                stopScanning();
                refreshStandbyState();
            } else if (state == BluetoothAdapter.STATE_ON) {
                retryAtElapsedMs = 0L;
                refreshStandbyState();
            }
        }
    };

    private final BroadcastReceiver screenAndDozeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            long now = SystemClock.elapsedRealtime();
            if (Intent.ACTION_SCREEN_ON.equals(action) || Intent.ACTION_USER_PRESENT.equals(action)) {
                if (!runtime.environmentPaused()
                        && GalaxyKeyScanHealthPolicy.shouldRecoverOnScreenOn(
                                scanCallback != null, now, scanStartedAtMs, lastCallbackAtMs)) {
                    stopScanning();
                }
                refreshStandbyState();
            } else if (PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED.equals(action)) {
                PowerManager pm = getSystemService(PowerManager.class);
                boolean idle = pm != null && pm.isDeviceIdleMode();
                if (!idle && !runtime.environmentPaused()
                        && GalaxyKeyScanHealthPolicy.shouldRecoverOnDozeExit(
                                false, scanCallback != null, now, scanStartedAtMs, lastCallbackAtMs)) {
                    stopScanning();
                }
                refreshStandbyState();
            }
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        app = (GarageApp) getApplication();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            stopAndRetire();
            return START_NOT_STICKY;
        }
        String action = intent == null ? "" : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            app.pauseStandbyMonitoringForSession();
            stopAndRetire();
            return START_NOT_STICKY;
        }

        if (!app.shouldRunStandbyKeyMonitorService()) {
            stopAndRetire();
            return START_NOT_STICKY;
        }

        List<MultiVehicleKeyStandbyRouter.StandbyCandidate> candidates =
                app.resolveStandbyKeyCandidates();
        if (!ensureForegroundStarted(candidates, "")) {
            stopAndRetire();
            return START_NOT_STICKY;
        }
        runningInstance = true;
        ensureObserversRegistered();
        refreshStandbyState();
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        teardownResources();
        super.onDestroy();
    }

    private boolean ensureForegroundStarted(
            List<MultiVehicleKeyStandbyRouter.StandbyCandidate> candidates,
            String pauseStatus) {
        Notification notice = buildNotification(candidates, pauseStatus);
        if (!startedForeground) {
            if (!ProximityMonitorRuntime.startConnectedDeviceForeground(this, NOTICE_ID, notice)) {
                return false;
            }
            startedForeground = true;
            return true;
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.notify(NOTICE_ID, notice);
        }
        return true;
    }

    private Notification buildNotification(
            List<MultiVehicleKeyStandbyRouter.StandbyCandidate> candidates,
            String pauseStatus) {
        String body = MultiVehicleKeyStandbyRouter.formatStandbyNotificationBody(candidates, pauseStatus);
        lastNotificationBody = body;
        Intent stopIntent = new Intent(this, StandbyKeyMonitorService.class).setAction(ACTION_STOP);
        return ProximityMonitorRuntime.buildMonitorNotification(
                this,
                CHANNEL,
                "多车无感钥匙后台待命",
                true,
                NOTICE_ID,
                "多车无感待命",
                body,
                stopIntent,
                true);
    }

    private void updateNotificationIfChanged(
            List<MultiVehicleKeyStandbyRouter.StandbyCandidate> candidates,
            String pauseStatus) {
        if (!startedForeground) return;
        String nextBody = MultiVehicleKeyStandbyRouter.formatStandbyNotificationBody(candidates, pauseStatus);
        if (nextBody.equals(lastNotificationBody)) return;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.notify(NOTICE_ID, buildNotification(candidates, pauseStatus));
        }
    }

    private void ensureObserversRegistered() {
        if (!observingEnvironment) {
            runtime.startEnvironmentObservers(
                    this,
                    main,
                    this::refreshStandbyState,
                    () -> main.post(this::refreshStandbyState));
            observingEnvironment = true;
        }
        if (!observingClock) {
            ProximityMonitorRuntime.registerClockAndScreenReceiver(this, screenAndDozeReceiver);
            observingClock = true;
        }
        if (!observingBtState) {
            ProximityMonitorRuntime.registerBluetoothStateReceiver(this, btStateReceiver, main);
            observingBtState = true;
        }
    }

    @SuppressLint("MissingPermission")
    private void refreshStandbyState() {
        main.removeCallbacks(delayedRetry);
        if (app == null || !app.shouldRunStandbyKeyMonitorService()) {
            stopAndRetire();
            return;
        }
        if (GalaxyKeyScan.missingPermissions(this).length != 0) {
            stopAndRetire();
            return;
        }

        List<MultiVehicleKeyStandbyRouter.StandbyCandidate> candidates =
                app.resolveStandbyKeyCandidates();
        int filterCap = compactFilterFallback
                ? Math.max(1, Math.min(candidates.size(), 4))
                : MultiVehicleKeyStandbyRouter.MAX_TOTAL_STANDBY_FILTERS;
        List<GenericKeyBroadcastParser.FilterSpec> desiredSpecs =
                MultiVehicleKeyStandbyRouter.buildMergedFilterSpecs(candidates, filterCap);
        if (desiredSpecs.isEmpty()) {
            stopAndRetire();
            return;
        }

        long now = SystemClock.elapsedRealtime();
        runtime.syncLocationForegroundForSuppression(
                this, app, NOTICE_ID, () -> buildNotification(candidates, ""));
        ProximityMonitorRuntime.GateEvaluation env =
                runtime.evaluateEnvironment(app, false, false, now);
        if (env.outcome() == ProximityMonitorRuntime.GateOutcome.PAUSED_CHARGING
                || env.outcome() == ProximityMonitorRuntime.GateOutcome.PAUSED_NETWORK
                || runtime.arbiter.home()) {
            stopScanning();
            String pauseNote = env.outcome() != ProximityMonitorRuntime.GateOutcome.ACTIVE
                    ? env.statusText()
                    : ProximityMonitorRuntime.networkPausedStatus(env.ssid());
            updateNotificationIfChanged(candidates, pauseNote);
            return;
        }

        BluetoothManager bm = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            stopScanning();
            updateNotificationIfChanged(candidates, "蓝牙未开启 · 待命已暂停");
            return;
        }

        updateNotificationIfChanged(candidates, "");
        if (scanCallback != null && desiredSpecs.equals(activeSpecs)) {
            return;
        }

        if (now < retryAtElapsedMs) {
            main.postDelayed(delayedRetry, Math.max(250L, retryAtElapsedMs - now));
            return;
        }
        long budgetDelay = Math.max(0L, scanBudget.nextStartAt(now) - now);
        if (budgetDelay > 0L) {
            main.postDelayed(delayedRetry, budgetDelay);
            return;
        }

        List<ScanFilter> filters = MultiVehicleKeyStandbyRouter.toAndroidScanFilters(desiredSpecs);
        if (filters.isEmpty()) {
            stopAndRetire();
            return;
        }

        stopScanning();
        BluetoothLeScanner leScanner = adapter.getBluetoothLeScanner();
        if (leScanner == null) {
            retryAtElapsedMs = now + RETRY_DELAY_MS;
            main.postDelayed(delayedRetry, RETRY_DELAY_MS);
            return;
        }

        ScanCallback cb = new ScanCallback() {
            @Override
            public void onScanResult(int callbackType, ScanResult result) {
                if (scanCallback != this || result == null || app == null) return;
                lastCallbackAtMs = SystemClock.elapsedRealtime();
                if (app.onAuxiliaryKeyScanResult(result)) {
                    stopAndRetire();
                }
            }

            @Override
            public void onBatchScanResults(List<ScanResult> results) {
                if (results == null) return;
                for (ScanResult item : results) {
                    if (scanCallback != this) break;
                    onScanResult(0, item);
                }
            }

            @Override
            public void onScanFailed(int errorCode) {
                if (scanCallback != this) return;
                if (errorCode == ScanCallback.SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES && !compactFilterFallback) {
                    compactFilterFallback = true;
                } else if (errorCode == ScanCallback.SCAN_FAILED_FEATURE_UNSUPPORTED && !legacyOnlyFallback) {
                    legacyOnlyFallback = true;
                }
                stopScanning();
                long failNow = SystemClock.elapsedRealtime();
                retryAtElapsedMs = failNow + RETRY_DELAY_MS;
                main.postDelayed(delayedRetry, RETRY_DELAY_MS);
            }
        };

        try {
            this.scanner = leScanner;
            this.scanCallback = cb;
            this.activeSpecs = desiredSpecs;
            scanBudget.started(now);
            startFilteredBalancedScan(adapter, leScanner, filters, cb);
            scanStartedAtMs = now;
            retryAtElapsedMs = 0L;
        } catch (SecurityException | IllegalStateException | IllegalArgumentException unavailable) {
            stopScanning();
            retryAtElapsedMs = now + RETRY_DELAY_MS;
            main.postDelayed(delayedRetry, RETRY_DELAY_MS);
        }
    }

    @SuppressLint("MissingPermission")
    private void startFilteredBalancedScan(
            BluetoothAdapter adapter,
            BluetoothLeScanner leScanner,
            List<ScanFilter> filters,
            ScanCallback cb) {
        if (!legacyOnlyFallback && supportsExtendedAdvertising(adapter)) {
            try {
                ScanSettings extended = new ScanSettings.Builder()
                        .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
                        .setReportDelay(0L)
                        .setLegacy(false)
                        .setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
                        .build();
                leScanner.startScan(filters, extended, cb);
                return;
            } catch (RuntimeException | LinkageError unsupported) {
                legacyOnlyFallback = true;
            }
        }
        ScanSettings legacy = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
                .setReportDelay(0L)
                .build();
        leScanner.startScan(filters, legacy, cb);
    }

    private static boolean supportsExtendedAdvertising(BluetoothAdapter adapter) {
        try {
            return adapter != null && adapter.isLeExtendedAdvertisingSupported();
        } catch (RuntimeException | LinkageError ignored) {
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    private void stopScanning() {
        ScanCallback stopping = scanCallback;
        scanCallback = null;
        activeSpecs = Collections.emptyList();
        if (scanner != null && stopping != null) {
            try {
                scanner.stopScan(stopping);
            } catch (SecurityException | IllegalStateException ignored) {
            }
        }
        scanner = null;
    }

    private void stopAndRetire() {
        teardownResources();
        if (startedForeground) {
            try {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } catch (RuntimeException ignored) {
            }
            startedForeground = false;
        }
        stopSelf();
    }

    private void teardownResources() {
        runningInstance = false;
        main.removeCallbacks(delayedRetry);
        stopScanning();
        if (observingEnvironment) {
            runtime.stopEnvironmentObservers(this);
            observingEnvironment = false;
        }
        if (observingClock) {
            try {
                unregisterReceiver(screenAndDozeReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            observingClock = false;
        }
        if (observingBtState) {
            try {
                unregisterReceiver(btStateReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            observingBtState = false;
        }
    }
}
