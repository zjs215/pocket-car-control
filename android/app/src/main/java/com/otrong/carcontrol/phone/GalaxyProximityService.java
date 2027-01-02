package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import com.otrong.carcontrol.phone.GalaxyKeyAcl.GattState;
import com.otrong.carcontrol.phone.GalaxyProximity.ScanState;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.StringJoiner;

/** Keeps user-started distance monitoring active while the phone is locked. */
public final class GalaxyProximityService extends Service {
    static final String SESSION = "session";
    private static final String STOP = "com.otrong.carcontrol.phone.STOP_GALAXY_PROXIMITY";
    private static final String WINDOW_CHANGED = "com.otrong.carcontrol.phone.GALAXY_UNLOCK_WINDOW";
    private static final String CHANNEL = "galaxy_proximity";
    private static final int NOTICE_ID = 5;
    private static final long QUICK_FEEDBACK_DURATION_MS = 6_000L;
    private static final long TICK_MS = GalaxyKeyPowerSavePolicy.ACTIVE_TICK_INTERVAL_MS;
    private static final long IDLE_TICK_MS = GalaxyKeyPowerSavePolicy.IDLE_TICK_INTERVAL_MS;
    private static final long FAST_SCAN_IDLE_MS = 45_000;
    private static final long PINNED_SCAN_MODE_MS = 30_000;
    private static final long NOTICE_FALLBACK_MS = 30_000;

    private static final GalaxyProximityPolicy.Tuning TUNING = GalaxyProximityPolicy.Tuning.VEHICLE_TUNED;
    private static final DateTimeFormatter RESTORE_TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter RESTORE_DATE_TIME = DateTimeFormatter.ofPattern("M月d日 HH:mm");
    private static final String SCANNING_NOTICE = "正在监测已绑定的无感钥匙";
    private static final long DEFERRED_WAKE_FAILURE_DELAY_MS = 2_500L;
    static final String WAKE_BLOCKED_REASON =
            "系统未允许启动官方钥匙服务（请将「吉利银河」省电设为无限制并开启自启动）";
    static final String WAKE_UNAVAILABLE_REASON = "官方 App 未提供可用的唤醒入口";
    private static final GalaxyKeyScanHealthPolicy.StartBudget SCAN_START_BUDGET =
            new GalaxyKeyScanHealthPolicy.StartBudget();
    private final GalaxyKeyScanHealthPolicy.DiscoveryBoost discoveryBoost =
            new GalaxyKeyScanHealthPolicy.DiscoveryBoost();
    private boolean hardwareScanFilterFallback;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::evaluate;
    private final CarProximityEngine engine = new CarProximityEngine(TUNING);
    private final ProximityMonitorRuntime runtime = new ProximityMonitorRuntime();
    private final GalaxyUnlockPreScan preScan = new GalaxyUnlockPreScan();
    private final KeyReconnectDiscovery reconnectDiscovery = new KeyReconnectDiscovery();
    private final VehicleBeaconVerifier vehicleBeacons = new VehicleBeaconVerifier();
    private final GalaxyKeyWakePolicy.Backoff wakeBackoff = new GalaxyKeyWakePolicy.Backoff();
    private Runnable pendingWakeFailureNote;
    private final BroadcastReceiver keyLinkReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { onKeyLinkChanged(intent); }
    };
    private final BroadcastReceiver windowReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (Intent.ACTION_TIME_CHANGED.equals(action) || Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
                windowRevision = -1;
                preScan.clear();
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                onScreenStateChanged(true);
            } else if (Intent.ACTION_USER_PRESENT.equals(action)) {
                onUserPresent();
            } else if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                onScreenStateChanged(false);
            } else if (PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED.equals(action)) {
                onDeviceIdleModeChanged();
            } else if (intent.getData() != null
                    && BrandConfig.GALAXY.packageName.equals(intent.getData().getSchemeSpecificPart())) {
                wakeBackoff.reset();
                lastWakeAttemptAtMs = 0L;
                lastVehicleScanResult = null;
                unbindOfficialKeyKeepAlive();
            }
            requestEvaluation();
        }
    };
    private GarageApp app;
    private GalaxyProximity proximity;
    private PocketDetector pocket;
    private long pocketManualSequence;
    private GalaxyProximity.Binding selected;
    private long session;
    private long lastEvaluatedAt;
    private BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private ScanCallback callback;
    private String scanReconnectName = "";
    private boolean bondFromAdvertisement;
    private boolean fastScan;
    private int currentScanMode = ScanSettings.SCAN_MODE_BALANCED;
    private final Object scanTiming = new Object();
    private boolean scanModePinned;
    private long scanModePinnedUntilMs;
    private long fastScanUntil;
    private GalaxyConnectedRssi connectedRssi;
    private GalaxyKeyAcl keyAcl;
    private boolean keyLinkRegistered;
    private boolean windowReceiverRegistered;
    private PendingIntent windowAlarm;
    private Instant nextWindowChange;
    private Instant nextWindowWake;
    private long windowRevision = -1;
    private String notificationText = SCANNING_NOTICE;
    private enum SampleSource { BROADCAST, CONNECTION }
    private SampleSource sampleSource;

    private long nextWaitingLinkCheckAt;
    private long nextNoticeRefreshAt;
    private String waitingLink = "等待绑定车机连接";
    private boolean waitingForOfficialLink;
    private boolean screenOn = true;
    private long screenOffSinceMs;
    private long screenOnSinceMs;
    private boolean waitingLinkImmediateRecheck;
    private long scanStartedAtMs;
    private long lastScanCallbackAtMs;
    private long lastAcceptedBroadcastAtMs;
    private long lastConnectedSampleAtMs;
    private long lastHomeStatusPublishAtMs = -1L;
    private long lastScanRestartAtMs;
    private int consecutiveStaleRestarts;
    private long scanRetryAtMs;
    private int scanErrorCode;
    private GalaxyKeyScanHealthPolicy.Action scanRecovery = GalaxyKeyScanHealthPolicy.Action.NONE;
    private long lastVehicleActivityAtMs;
    private long lastWakeAttemptAtMs;
    private long wakeForegroundRevision = -1L;
    private long lastWakeFailureNoteAt = -1L;
    private ScanResult lastVehicleScanResult;
    private long connectedNearSinceMs;
    private final KeyLockRefreshCoordinator refreshCoordinator = new KeyLockRefreshCoordinator();

    private GalaxyKeyLockDeliveryPolicy.PendingRetry pendingLockRetry;
    private GalaxyUnlockProfiles.Choice pendingLockRetryPlan;
    private long lastUnlockDispatchedWallMs;
    private long lastWidgetLockReadAtMs;
    private long lastWidgetLockRevision = -1L;
    private ControlDirection cachedWidgetDirection;
    private long cachedWidgetObservedWallMs;
    private long lastSignatureRevision = -1L;
    private String lastSignatureProviderIdentity;
    private GalaxyProximity.SignatureState cachedSignatureState = GalaxyProximity.SignatureState.LOADING;
    private boolean confirmedSignatureThisBinding;
    private GalaxyProximityPolicy quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
    private String quickControlFeedback = "";
    private long quickControlFeedbackUntilMs;
    private final GalaxyLiveIsland liveIsland = new GalaxyLiveIsland();
    private long washPhase;
    private long washSampleFloor;
    private boolean foregroundChannelCreated;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        app = (GarageApp) getApplication();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && ProximityMonitorRuntime.isLiveIslandAction(intent.getAction())) {
            if (session == 0) {
                stopSelfResult(startId);
                return START_NOT_STICKY;
            }
            if (GalaxyLiveIsland.isDepartureAction(intent.getAction())) {
                if (proximity != null && proximity.current(session) && proximity.nearQuickNoticeEnabled()) {
                    runtime.handleDepartureAction(app, engine, liveIsland, intent, session,
                            () -> !isPhoneLocked() && proximity.enabled(ControlDirection.LOCK) && selected != null && selected == proximity.binding()
                                && signatureState() == GalaxyProximity.SignatureState.MATCHED,
                            () -> app.actions.executeGalaxyQuickNoticeControl(selected, ControlDirection.LOCK, true));
                }
            } else if (GalaxyLiveIsland.DISMISS.equals(intent.getAction())) {
                if (proximity != null && proximity.current(session) && liveIsland.dismiss(this, intent, session)) {
                    proximity.setNoticeDismissed(true);
                    hideQuickControlNotice();
                }
            } else if (GalaxyLiveIsland.WASH.equals(intent.getAction())) {
                long active = Math.max(0, app.washMode.state());
                if (proximity != null && proximity.current(session) && proximity.nearQuickNoticeEnabled()
                        && !isPhoneLocked() && liveIsland.consumeWash(intent, session, active)) {
                    ProximityMonitorRuntime.toggleWashMode(app.washMode);
                    evaluate();
                }
            } else executeQuickIslandControl(intent);
            return START_STICKY;
        }
        GalaxyProximity loaded = app.loadedCarKey();
        if (loaded == null) loaded = app.openCarKey();
        if (intent == null) {
            if (loaded == null || loaded.restoreStickySession() == 0L) {
                stopSelf(startId);
                return START_NOT_STICKY;
            }
        }
        long requested = intent == null ? loaded.sessionId() : intent.getLongExtra(SESSION, 0);
        boolean loadedValid = loaded != null && loaded.current(requested);
        if (intent != null) {
            switch (ProximityMonitorRuntime.classifyStartCommand(true, intent.getAction(), loadedValid, loadedValid, STOP, WINDOW_CHANGED)) {
                case STOP_SELECTED -> {
                    loaded.stop();
                    return START_NOT_STICKY;
                }
                case STOP_SELF_IF_IDLE -> {
                    if (session == 0) stopSelfResult(startId);
                    return START_NOT_STICKY;
                }
                case TOGGLE_WASH -> {
                    if (session == requested) {
                        ProximityMonitorRuntime.toggleWashMode(app.washMode);
                        getSystemService(NotificationManager.class).notify(NOTICE_ID, notification());
                        app.galaxyProximityChanged();
                        requestEvaluation();
                    }
                    return START_STICKY;
                }
                case EVALUATE_WINDOW -> {
                    if (session == requested) requestEvaluation();
                    return START_STICKY;
                }
                default -> {
                    if (session == requested) return START_STICKY;
                }
            }
        } else if (!loadedValid) {
            if (session == 0) stopSelfResult(startId);
            return START_NOT_STICKY;
        } else if (session == requested) {
            return START_STICKY;
        }
        stopScan();
        proximity = loaded;
        session = requested;
        runtime.initWakeLock(this, "PocketCar:GalaxyKeyRanging");
        pocket = new PocketDetector(this, main, runtime.charging::charging, this::requestEvaluation,
                () -> Log.d("GarageApp", "Pocket proximity sensor fallback to regular ranging"));
        pocketManualSequence = app.actions.nonProximityDispatchSeq();
        nextNoticeRefreshAt = 0;
        runtime.initLocation(this);
        selectRangingTarget(proximity.binding(), false);
        notificationText = SCANNING_NOTICE;
        if (!ProximityMonitorRuntime.startConnectedDeviceForeground(this, NOTICE_ID, notification())) {
            stopWithReason("系统未能启动前台蓝牙监测");
            return START_NOT_STICKY;
        }
        if (!proximity.matchesAuthorizedCard(selected) || !proximity.hasEnabledAction()) {
            stopWithReason("车辆授权或自动动作设置已关闭", true);
            return START_NOT_STICKY;
        } else {
            registerKeyLinkReceiver();
            registerWindowReceiver();
            runtime.startEnvironmentObservers(this, main, this::evaluate, this::requestEvaluation);
            proximity.setMonitoringObserver(this::requestEvaluation);
            proximity.setBusyStateSupplier(this::snapshotBusyState);
            evaluate();
        }
        return START_STICKY;
    }

    private void selectRangingTarget(GalaxyProximity.Binding target, boolean verifiedAddressChange) {
        stopRanging();
        discoveryBoost.clearWindow();
        engine.cancelPocketDeparture();
        boolean sameCard = selected != null && selected.cardId() == target.cardId()
                && selected.cardSignature().equals(target.cardSignature());
        if (!sameCard) {
            runtime.resetSessionCarAudioState();
            runtime.arbiter.reset();
            confirmedSignatureThisBinding = false;
            refreshCoordinator.clearSnapshot();
        }
        if (selected != null && !sameCard) engine.reset();
        if (!sameCard) engine.trackJourney(app.keyJourneys.begin(app.activeVehicleId()));
        lastVehicleScanResult = null;
        lastVehicleActivityAtMs = 0L;
        lastUnlockDispatchedWallMs = 0L;
        lastWidgetLockReadAtMs = 0L;
        lastWidgetLockRevision = -1L;
        cachedWidgetDirection = null;
        cachedWidgetObservedWallMs = 0L;
        lastSignatureRevision = -1L;
        lastSignatureProviderIdentity = null;
        cachedSignatureState = GalaxyProximity.SignatureState.LOADING;
        unbindOfficialKeyKeepAlive();
        long now = SystemClock.elapsedRealtime();
        if (verifiedAddressChange && sameCard && !selected.address().equals(target.address())
                && runtime.peerEncryption.verified(target.address())) {
            var visit = engine.returnForAddressChange(selected.address(), target.address(), true);
            engine.resetRangingForAddressChange(proximity.revision(), now, target.address());
            engine.restoreDisconnectedVisit(visit);
        } else if (sameCard) {
            engine.resetRangingForAddressChange(proximity.revision(), now, target.address());
        } else {
            engine.resetRanging(now);
        }
        selected = target;
        keyAcl = new GalaxyKeyAcl(target.address());
        runtime.clearKeyDisconnect();
        connectedRssi = new GalaxyConnectedRssi(this, main, target.address(), (rssi, at) -> {
            if (selected == null || !proximity.sameBoundPeerAndCard(target)
                    || !selected.address().equalsIgnoreCase(target.address())
                    || selected.cardId() != target.cardId()
                    || !proximity.current(session)) return;
            if (keyAcl.disconnected() && connectedRssi.recoveredOriginalBond()) {
                keyAcl.observe(target.address(), true, at);
            }
            if (allowsConnectedRssi()) recordSample(SampleSource.CONNECTION, rssi, at);
        }, this::requestEvaluation);
        waitingLink = "等待绑定车机连接";
        waitingForOfficialLink = false;
    }

    private void registerKeyLinkReceiver() {
        IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        try {
            // This permission applies to the sender. Only the system Bluetooth service supplies link evidence.
            String senderPermission = android.Manifest.permission.BLUETOOTH_PRIVILEGED;
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(keyLinkReceiver, filter, senderPermission, main, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(keyLinkReceiver, filter, senderPermission, main);
            }
            keyLinkRegistered = true;
            if (Build.VERSION.SDK_INT >= 36) {
                registerReceiver(keyLinkReceiver, new IntentFilter(BluetoothDevice.ACTION_ENCRYPTION_CHANGE),
                        senderPermission, main, Context.RECEIVER_EXPORTED);
            }
        } catch (SecurityException | IllegalArgumentException unavailable) {
            // The system GATT profile remains an independent source.
        }
    }

    private void registerWindowReceiver() {
        PowerManager power = getSystemService(PowerManager.class);
        screenOn = power == null || power.isInteractive();
        long initElapsed = SystemClock.elapsedRealtime();
        screenOffSinceMs = screenOn ? 0L : initElapsed;
        screenOnSinceMs = screenOn ? initElapsed : 0L;
        IntentFilter filter = new IntentFilter(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        filter.addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(windowReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(windowReceiver, filter);
        windowReceiverRegistered = true;
        var packageFilter = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        packageFilter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        packageFilter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        packageFilter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        packageFilter.addDataScheme("package");
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(windowReceiver, packageFilter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(windowReceiver, packageFilter);
        windowAlarm = PendingIntent.getService(this, NOTICE_ID,
                new Intent(this, GalaxyProximityService.class).setAction(WINDOW_CHANGED).putExtra(SESSION, session),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private GalaxyProximity.SignatureState signatureState() {
        if (app.widgets == null) return GalaxyProximity.SignatureState.CHANGED;
        long currentRevision = app.widgets.primaryRevision();
        String providerIdentity = app.widgets.providerIdentity();
        if (currentRevision != lastSignatureRevision
                || !Objects.equals(providerIdentity, lastSignatureProviderIdentity)
                || cachedSignatureState == GalaxyProximity.SignatureState.LOADING) {
            lastSignatureRevision = currentRevision;
            lastSignatureProviderIdentity = providerIdentity;
            cachedSignatureState = proximity.cardSignatureState(selected, providerIdentity);
            adoptMigratedBindingIfSamePeer();
        }
        if (cachedSignatureState == GalaxyProximity.SignatureState.MATCHED) {
            confirmedSignatureThisBinding = true;
        } else if (cachedSignatureState == GalaxyProximity.SignatureState.CHANGED) {
            confirmedSignatureThisBinding = false;
        }
        return cachedSignatureState;
    }

    private boolean hasWakeAuthorization(LocalDateTime localNow) {
        if (proximity == null || app.washMode.blocked() || runtime.arbiter.blockUnlock()
                || automationBlockedByEnvironment()
                || !proximity.current(session)
                || selected != proximity.binding()
                || !canMonitorUnlock(localNow)
                || !proximity.officialWakeEnabled()
                || !proximity.matchesAuthorizedCard(selected)) {
            return false;
        }
        GalaxyUnlockProfiles.Choice liveChoice = proximity.unlockProfiles()
                .choose(runtime.effectivePlacePoint(), runtime.effectivePlaceWifiSsid(), localNow);
        return liveChoice != null && liveChoice.activeAt(localNow);
    }

    private boolean canWakeOfficialKey(LocalDateTime localNow) {
        if (app.phoneForegroundRevision() != wakeForegroundRevision) {
            wakeForegroundRevision = app.phoneForegroundRevision();
            wakeBackoff.reset();
        }
        return callback != null && !runtime.carAudioConnected()
                && wakeBackoff.ready(SystemClock.elapsedRealtime())
                && !engine.unlockPathChosenThisApproach() && hasWakeAuthorization(localNow);
    }

    static String wakeFailureReason(GalaxyKeyWakePolicy.Result result) {
        return result == GalaxyKeyWakePolicy.Result.BLOCKED
                ? WAKE_BLOCKED_REASON : WAKE_UNAVAILABLE_REASON;
    }

    private void cancelPendingWakeFailureNote() {
        if (pendingWakeFailureNote != null) {
            main.removeCallbacks(pendingWakeFailureNote);
            pendingWakeFailureNote = null;
        }
    }

    private void unbindOfficialKeyKeepAlive() {
        cancelPendingWakeFailureNote();
        GalaxyKeyBridge.unbindKeepAlive(this);
    }

    private boolean hasActiveOrRecentKeyConnection(long now) {
        return hasLiveKeyLink()
                || (keyAcl != null && !keyAcl.disconnected() && keyAcl.recentlyConnected(now));
    }

    private void wakeOfficialKey(ScanResult result, long now) {
        if (!wakeBackoff.ready(now) || !proximity.matchesCardSignature(selected)) return;
        cancelPendingWakeFailureNote();
        lastWakeAttemptAtMs = now;
        boolean available = GalaxyKeyBridge.officialAppAvailable(this, BrandConfig.GALAXY.packageName);
        if (!wakeBackoff.canAttempt(available, now)) {
            wakeBackoff.record(now, GalaxyKeyWakePolicy.Result.UNAVAILABLE);
            noteWakeFailure(now, "官方 App 未安装、未启用或被系统暂停");
            return;
        }
        final long attemptAtMs = now;
        var attempt = GalaxyKeyBridge.wakeOfficialService(
                this, BrandConfig.GALAXY.packageName, proximity.savedDeviceName(), result,
                started -> main.post(() -> {
                    cancelPendingWakeFailureNote();
                    if (proximity == null || !proximity.current(session)) return;
                    if (started) {
                        wakeBackoff.reset();
                        app.note("已唤醒吉利银河钥匙", "继续保持本车测距，等待靠近解锁或官方自动解锁", false);
                    } else if (!hasActiveOrRecentKeyConnection(SystemClock.elapsedRealtime())) {
                        noteWakeFailure(attemptAtMs, wakeFailureReason(GalaxyKeyWakePolicy.Result.BLOCKED));
                    }
                }));
        wakeBackoff.record(now, attempt.result());
        if (attempt.started()) {
            app.note("已唤醒吉利银河钥匙", "继续保持本车测距，等待靠近解锁或官方自动解锁", false);
        } else if (attempt.deferredPending()) {
            String deferredReason = wakeFailureReason(attempt.result());
            Runnable timeoutNote = () -> {
                pendingWakeFailureNote = null;
                if (proximity == null || !proximity.current(session)) return;
                if (hasActiveOrRecentKeyConnection(SystemClock.elapsedRealtime())) return;
                noteWakeFailure(attemptAtMs, deferredReason);
            };
            pendingWakeFailureNote = timeoutNote;
            main.postDelayed(timeoutNote, DEFERRED_WAKE_FAILURE_DELAY_MS);
        } else {
            noteWakeFailure(now, wakeFailureReason(attempt.result()));
        }
    }

    private void noteWakeFailure(long now, String reason) {
        if (lastWakeFailureNoteAt >= 0L && now - lastWakeFailureNoteAt < GalaxyKeyWakePolicy.FAILURE_COOLDOWN_MS) return;
        lastWakeFailureNoteAt = now;
        app.note("银河钥匙唤醒暂缓", reason, false);
    }

    private long effectiveKeyConnectedSinceMs() {
        long aclAt = keyAcl != null ? keyAcl.connectedAt() : -1L;
        long gattAt = connectedRssi != null ? connectedRssi.connectedSinceMs() : -1L;
        return Math.max(aclAt, gattAt);
    }

    private void onDeviceIdleModeChanged() {
        long now = SystemClock.elapsedRealtime();
        PowerManager power = getSystemService(PowerManager.class);
        boolean idle = power != null && power.isDeviceIdleMode();
        FeedbackDiagnosticProbes.recordBleLifecycle(
                app, "GALAXY_KEY", session,
                idle ? FeedbackDiagnosticProbes.MARKER_DOZE_ENTER : FeedbackDiagnosticProbes.MARKER_DOZE_EXIT,
                "screenOn=" + screenOn);
        if (!idle && proximity != null && proximity.current(session)
                && !runtime.arbiter.home()
                && (connectedRssi == null || !connectedRssi.connected())
                && GalaxyKeyScanHealthPolicy.shouldRecoverOnDozeExit(
                        false, callback != null, now, scanStartedAtMs, lastScanCallbackAtMs)) {
            long lastEvidence = Math.max(scanStartedAtMs, lastScanCallbackAtMs);
            FeedbackDiagnosticProbes.recordBleLifecycle(
                    app, "GALAXY_KEY", session, FeedbackDiagnosticProbes.MARKER_DOZE_EXIT_RECOVERY,
                    callback == null ? "not_scanning"
                            : ("silence=" + (Math.max(0L, now - lastEvidence) / 1000L) + "s"));
            if (callback == null) {
                consecutiveStaleRestarts = 0;
            } else if (scanRecovery == GalaxyKeyScanHealthPolicy.Action.NONE) {
                scanRecovery = GalaxyKeyScanHealthPolicy.Action.RESTART;
            }
        }
    }

    private void onUserPresent() {
        engine.clearPriorityRanging();
        long now = SystemClock.elapsedRealtime();
        boolean wasInteractive = screenOn;
        screenOn = true;
        screenOffSinceMs = 0L;
        if (!wasInteractive || screenOnSinceMs == 0L) screenOnSinceMs = now;
        FeedbackDiagnosticProbes.recordBleLifecycle(
                app, "GALAXY_KEY", session, FeedbackDiagnosticProbes.MARKER_USER_PRESENT, "unlocked=true");
        if (pocket != null) pocket.reset();
        engine.updatePocketCover(-1L);
        if (!wasInteractive && proximity != null && proximity.current(session)) {
            recoverInteractiveWakeLocked(now);
        }
    }

    private void onScreenStateChanged(boolean interactive) {
        long now = SystemClock.elapsedRealtime();
        boolean wasInteractive = screenOn;
        screenOn = interactive;
        if (interactive) engine.clearPriorityRanging();
        if (!interactive) {
            screenOnSinceMs = 0L;
            if (screenOffSinceMs == 0L) screenOffSinceMs = now;
            FeedbackDiagnosticProbes.recordBleLifecycle(
                    app, "GALAXY_KEY", session, FeedbackDiagnosticProbes.MARKER_SCREEN_OFF, "");
            if (proximity != null && proximity.current(session)) requestEvaluation();
            return;
        }
        screenOffSinceMs = 0L;
        if (!wasInteractive || screenOnSinceMs == 0L) screenOnSinceMs = now;
        boolean locked = FeedbackDiagnosticProbes.isKeyguardLockedSafe(this);
        FeedbackDiagnosticProbes.recordBleLifecycle(
                app, "GALAXY_KEY", session, FeedbackDiagnosticProbes.MARKER_SCREEN_ON, "locked=" + locked);
        if (pocket != null) pocket.reset();
        engine.updatePocketCover(-1L);
        if (proximity == null || !proximity.current(session)) return;
        recoverInteractiveWakeLocked(now);
    }

    private void recoverInteractiveWakeLocked(long now) {
        MiHomeNotificationListener.recoverIfNeeded(app);
        if (!runtime.arbiter.home()
                && (connectedRssi == null || !connectedRssi.connected())
                && GalaxyKeyScanHealthPolicy.shouldRecoverOnScreenOn(
                        callback != null, now, scanStartedAtMs, lastScanCallbackAtMs)) {
            long lastEvidence = Math.max(scanStartedAtMs, lastScanCallbackAtMs);
            FeedbackDiagnosticProbes.recordBleLifecycle(
                    app, "GALAXY_KEY", session, FeedbackDiagnosticProbes.MARKER_SCREEN_ON_RECOVERY,
                    callback == null ? "not_scanning"
                            : ("silence=" + (Math.max(0L, now - lastEvidence) / 1000L) + "s"));
            if (callback == null) {
                consecutiveStaleRestarts = 0;
            } else if (scanRecovery == GalaxyKeyScanHealthPolicy.Action.NONE) {
                scanRecovery = GalaxyKeyScanHealthPolicy.Action.RESTART;
            }
        }
        if (canWakeOfficialKey(LocalDateTime.now())
                && GalaxyKeyWakePolicy.shouldWakeOnScreenOn(
                        callback != null,
                        hasLiveKeyLink(),
                        keyAcl != null && !keyAcl.disconnected() && keyAcl.recentlyConnected(now),
                        lastVehicleActivityAtMs, lastWakeAttemptAtMs, now)
                && lastVehicleScanResult != null) {
            wakeOfficialKey(lastVehicleScanResult, now);
        }
        requestEvaluation();
    }

    private void requestEvaluation() {
        main.removeCallbacks(tick);
        main.post(tick);
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private void onKeyLinkChanged(Intent intent) {
        if (proximity == null || !proximity.current(session) || keyAcl == null || selected != proximity.binding()) return;
        if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) {
            proximity.invalidateConnectionCache();
            int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
            if (state == BluetoothAdapter.STATE_OFF) pocket.reset();
            if (state == BluetoothAdapter.STATE_ON) {
                consecutiveStaleRestarts = 0;
                MiHomeNotificationListener.recoverIfNeeded(app);
            }
            if (state == BluetoothAdapter.STATE_OFF) {
                long offNow = SystemClock.elapsedRealtime();
                KeyRuntimeHistory.INSTANCE.paused(KeyRuntimeHistory.Pause.BLUETOOTH, offNow);
                engine.onMonitoringPaused(offNow);
            }
            if (state == BluetoothAdapter.STATE_ON || state == BluetoothAdapter.STATE_OFF) requestEvaluation();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT,
                BluetoothDevice.TRANSPORT_AUTO) == BluetoothDevice.TRANSPORT_BREDR) return;
        BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        if (device == null) return;
        if (Build.VERSION.SDK_INT >= 36 && BluetoothDevice.ACTION_ENCRYPTION_CHANGE.equals(intent.getAction())) {
            if (callback == null || !selected.address().equals(device.getAddress())
                    || intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT, -1) != BluetoothDevice.TRANSPORT_LE) return;
            boolean success = intent.getIntExtra(BluetoothDevice.EXTRA_ENCRYPTION_STATUS, -1) == 0;
            boolean enabled = intent.getBooleanExtra(BluetoothDevice.EXTRA_ENCRYPTION_ENABLED, false);
            boolean encrypted = success && enabled
                    && intent.getIntExtra(BluetoothDevice.EXTRA_ENCRYPTION_ALGORITHM, -1) == BluetoothDevice.ENCRYPTION_ALGORITHM_AES;
            connectedRssi.encryptionChanged(encrypted);
            if (!encrypted) {
                pocket.reset();
                long now = SystemClock.elapsedRealtime();
                if (success && intent.hasExtra(BluetoothDevice.EXTRA_ENCRYPTION_ENABLED) && !enabled) engine.resetRangingWindow(now);
                else engine.resetRanging(now);
                preScan.clear();
                sampleSource = null;
                lastConnectedSampleAtMs = 0L;
            }
            requestEvaluation();
            return;
        }
        boolean connected = BluetoothDevice.ACTION_ACL_CONNECTED.equals(intent.getAction());
        if (!connected && !BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(intent.getAction())) return;
        proximity.invalidateConnectionCache();
        try {
            long now = SystemClock.elapsedRealtime();
            if (!keyAcl.observe(device.getAddress(), connected, now)) {
                String peerName = device.getName();
                boolean unnamedAutoCandidate = (peerName == null || peerName.isBlank())
                        && (proximity.savedDeviceName().isBlank()
                                || GalaxyKeyPeer.isGenericGeelyAutoName(proximity.savedDeviceName()));
                if (connected && !sampleFresh(now)
                        && CarKeyConnections.isGattCompatibleType(device.getType())
                        && (GalaxyKeyPeer.isRecognizedGalaxyVehicleName(peerName)
                                || reconnectDiscovery.tracksAddress(device.getAddress(), now)
                                || unnamedAutoCandidate)) {
                    nextWaitingLinkCheckAt = 0;
                    if (callback != null) requestEvaluation();
                }
                return;
            }
            if (connected) {
                consecutiveStaleRestarts = 0;
                runtime.clearKeyDisconnect();
                FeedbackDiagnosticProbes.recordBlePostWakeKeyConnected(
                        app, "GALAXY_KEY", session, FeedbackDiagnosticProbes.isKeyguardLockedSafe(this));
            } else {
                maybeArmDisconnectLockGrace(now);
            }
            engine.setAclConnected(connected, now);
            if (!connected) {
                pocket.reset();
                connectedRssi.stop();
                reconnectDiscovery.clear();
                refreshCoordinator.resetAll();
                engine.resetRangingAfterDisconnect(now);
                preScan.clear();
                sampleSource = null;
                lastConnectedSampleAtMs = 0L;
            }
            nextWaitingLinkCheckAt = 0;
            if (callback != null) requestEvaluation();
        } catch (SecurityException revoked) {
            // The normal monitoring tick handles revoked Bluetooth permission.
        }
    }

    private Notification notification() {
        boolean createChannel = !foregroundChannelCreated;
        foregroundChannelCreated = true;
        Intent stopIntent = new Intent(this, GalaxyProximityService.class).setAction(STOP).putExtra(SESSION, session);
        Intent washIntent = new Intent(this, GalaxyProximityService.class)
                .setAction(ProximityMonitorRuntime.ACTION_TOGGLE_WASH)
                .putExtra(SESSION, session);
        long activeWash = app == null || app.washMode == null ? 0L : app.washMode.state();
        return ProximityMonitorRuntime.buildMonitorNotification(
                this, CHANNEL, "银河自动车锁监测", createChannel, NOTICE_ID,
                "银河无感钥匙监测", notificationText, stopIntent,
                washIntent, KeySetupAdvisor.washNotificationActionLabel(activeWash), true);
    }
    private void hideQuickControlNotice() {
        liveIsland.clear(this);
        quickControlFeedback = "";
        quickControlFeedbackUntilMs = 0L;
    }

    private GalaxyProximityPolicy noticeSignal(boolean unlock, boolean lock) {
        return unlock && engine.effectiveUnlockProfile() != null
                ? engine.activePolicy(ControlDirection.UNLOCK)
                : lock ? engine.activePolicy(ControlDirection.LOCK) : quickNoticeRssi;
    }

    private void updateQuickControlNotice(boolean unlock, boolean lock, GalaxyProximity.SignatureState cardState) {
        if (!proximity.nearQuickNoticeEnabled() || proximity.noticeDismissed() || runtime.chargingPaused() || selected == null
                || cardState == GalaxyProximity.SignatureState.CHANGED || !proximity.matchesAuthorizedCard(selected)) {
            hideQuickControlNotice();
            return;
        }
        if (liveIsland.updateDeparture(this, "银河", session, runtime.departure())) return;
        GalaxyProximityPolicy signal = noticeSignal(unlock, lock);
        boolean fresh = sampleFresh(lastEvaluatedAt) && signal.hasFreshSample(lastEvaluatedAt)
                && signal.signalBand() != null
                && signal.smoothedRssi() != Integer.MIN_VALUE;
        // A live link alone is not a reason to post a waiting notice. Fresh readings
        // still support manual controls independently of automatic lock settings.
        if (!fresh && (!hasLiveKeyLink() || !proximity.unlockProfiles().hasActiveNoticePlan(
                unlock, lock, runtime.effectivePlacePoint(), runtime.effectivePlaceWifiSsid(), LocalDateTime.now()))) {
            hideQuickControlNotice();
            return;
        }
        if (lastEvaluatedAt >= quickControlFeedbackUntilMs) quickControlFeedback = "";
        var band = fresh ? signal.signalBand() : null;
        String body = fresh ? new GalaxyProximity.Signal(sampleSource == SampleSource.CONNECTION,
                engine.lastRssi(), band).label() : "蓝牙已连接 · 等待测距";
        liveIsland.update(this, band, signal.smoothedRssi(), body, quickControlFeedback,
                cardState == GalaxyProximity.SignatureState.MATCHED, session);
    }

    private boolean isPhoneLocked() {
        var keyguard = getSystemService(android.app.KeyguardManager.class);
        return !screenOn || keyguard == null || keyguard.isKeyguardLocked() || keyguard.isDeviceLocked();
    }

    private boolean currentNearSignal(long now) {
        var signal = app.washMode.active() ? quickNoticeRssi
                : noticeSignal(canMonitorUnlock(LocalDateTime.now()), proximity.enabled(ControlDirection.LOCK));
        return signal.hasFreshSample(now) && signal.signalBand() == GalaxyProximityPolicy.Band.NEAR;
    }

    private long nextIslandControlAt;

    private void executeQuickIslandControl(Intent intent) {
        long now = SystemClock.elapsedRealtime();
        ControlDirection direction = liveIsland.consume(intent, session);
        if (direction == null) return;
        if (now < nextIslandControlAt || isPhoneLocked() || runtime.environmentPaused()
                || automationBlockedByEnvironment() || proximity == null
                || !proximity.current(session) || !proximity.nearQuickNoticeEnabled()
                || selected == null || selected != proximity.binding() || (!app.washMode.active() && !sampleFresh(now))
                || !currentNearSignal(now)
                || signatureState() != GalaxyProximity.SignatureState.MATCHED) {
            hideQuickControlNotice();
            requestEvaluation();
            return;
        }
        nextIslandControlAt = now + 2000L;
        ActionRouter.DispatchResult result = app.actions.executeGalaxyQuickNoticeControl(
                selected, direction);
        boolean warning = "blocked".equals(result.state()) || "unknown".equals(result.state());
        if (warning) {
            String label = direction == ControlDirection.UNLOCK ? "通知解锁" : "通知上锁";
            app.note(label, result.note(), true);
        }
        quickControlFeedback = result.note();
        quickControlFeedbackUntilMs = SystemClock.elapsedRealtime() + QUICK_FEEDBACK_DURATION_MS;
        requestEvaluation();
    }


    private boolean scanNeedsStart(boolean fast, String reconnectName) {
        return scanNeedsStart(fast, false, false, false, reconnectName);
    }

    private boolean scanNeedsStart(boolean fast, boolean homeSuppressed, boolean awayIdle, String reconnectName) {
        return scanNeedsStart(fast, homeSuppressed, awayIdle, false, reconnectName);
    }

    private boolean scanNeedsStart(boolean fast, boolean homeSuppressed, boolean awayIdle,
                                   boolean keepBalancedForScreenOffUnlock, String reconnectName) {
        int desiredMode = GalaxyKeyPowerSavePolicy.desiredScanMode(
                fast, homeSuppressed, awayIdle, keepBalancedForScreenOffUnlock);
        return callback == null || desiredMode != currentScanMode || !scanReconnectName.equals(reconnectName)
                || scanRecovery != GalaxyKeyScanHealthPolicy.Action.NONE;
    }

    private long nextScanStartAt(long now) {
        return Math.max(scanRetryAtMs, SCAN_START_BUDGET.nextStartAt(now));
    }

    private void startScanMode(boolean fast, String reconnectName, long now) {
        startScanMode(fast, false, false, false, reconnectName, now);
    }

    private void startScanMode(boolean fast, boolean homeSuppressed, boolean awayIdle, String reconnectName, long now) {
        startScanMode(fast, homeSuppressed, awayIdle, false, reconnectName, now);
    }

    @SuppressLint("MissingPermission")
    private void startScanMode(boolean fast, boolean homeSuppressed, boolean awayIdle,
                               boolean keepBalancedForScreenOffUnlock, String reconnectName, long now) {
        int desiredMode = GalaxyKeyPowerSavePolicy.desiredScanMode(
                fast, homeSuppressed, awayIdle, keepBalancedForScreenOffUnlock);
        boolean previousFast = fastScan;
        int previousMode = currentScanMode;
        boolean switching = callback != null && desiredMode != previousMode
                && scanRecovery == GalaxyKeyScanHealthPolicy.Action.NONE;
        stopActiveScan();
        if (scanRecovery != GalaxyKeyScanHealthPolicy.Action.NONE) {
            lastScanRestartAtMs = now;
            consecutiveStaleRestarts++;
            if (scanRecovery == GalaxyKeyScanHealthPolicy.Action.HARD_RESET) {
                scanner = null;
                adapter = null;
            }
            scanRecovery = GalaxyKeyScanHealthPolicy.Action.NONE;
        }
        try {
            if (scanner == null) {
                if (adapter == null) {
                    BluetoothManager manager = getSystemService(BluetoothManager.class);
                    adapter = manager == null ? null : manager.getAdapter();
                }
                scanner = adapter == null ? null : adapter.getBluetoothLeScanner();
            }
            if (scanner == null) {
                scheduleScanRecovery(ScanCallback.SCAN_FAILED_INTERNAL_ERROR, switching, previousFast, previousMode);
                return;
            }
            ScanCallback attempt = new ScanCallback() {
                @Override public void onScanResult(int type, ScanResult result) {
                    if (callback != this || !proximity.current(session)) return;
                    record(result);
                }

                @Override public void onScanFailed(int errorCode) {
                    if (callback != this || !proximity.current(session)) return;
                    if (errorCode == ScanCallback.SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES
                            && !hardwareScanFilterFallback && !scanReconnectName.isEmpty()) {
                        hardwareScanFilterFallback = true;
                    }
                    scheduleScanRecovery(errorCode, switching, previousFast, previousMode);
                    requestEvaluation();
                }
            };
            ScanSettings settings = new ScanSettings.Builder().setScanMode(desiredMode).build();
            long startedAt = SystemClock.elapsedRealtime();
            boolean firstStart = scanStartedAtMs == 0L;
            callback = attempt;
            fastScan = desiredMode == ScanSettings.SCAN_MODE_LOW_LATENCY;
            currentScanMode = desiredMode;
            scanReconnectName = reconnectName;
            scanStartedAtMs = startedAt;
            scanRetryAtMs = 0L;
            scanErrorCode = 0;
            SCAN_START_BUDGET.started(startedAt);
            java.util.List<android.bluetooth.le.ScanFilter> baseGalaxyFilters =
                    BleCarTransport.galaxyScanFilters(selected.address(), reconnectName, !hardwareScanFilterFallback);
            java.util.List<android.bluetooth.le.ScanFilter> mergedGalaxyFilters = hardwareScanFilterFallback || app == null
                    ? baseGalaxyFilters
                    : MultiVehicleKeyStandbyRouter.appendAuxiliaryScanFilters(
                            baseGalaxyFilters, app.auxiliaryStandbyScanFilters());
            scanner.startScan(mergedGalaxyFilters, settings, attempt);
            if (callback == attempt) {
                KeyRuntimeHistory.INSTANCE.scan(scanTiming, desiredMode);
                if (desiredMode == ScanSettings.SCAN_MODE_LOW_POWER) {
                    FeedbackDiagnosticProbes.recordBleLifecycle(
                            app, "GALAXY_KEY", session, FeedbackDiagnosticProbes.MARKER_LOW_POWER_BACKOFF,
                            homeSuppressed ? "reason=home_wifi" : "reason=standby_or_lock_only");
                } else if (awayIdle && keepBalancedForScreenOffUnlock) {
                    FeedbackDiagnosticProbes.recordBleLifecycle(
                            app, "GALAXY_KEY", session, FeedbackDiagnosticProbes.MARKER_BALANCED_AWAY_KEEP,
                            "tick=15s, scan=BALANCED");
                }
            }
            if (firstStart && callback == attempt) {
                app.note("银河自动车锁监测已启动", "等待已绑定钥匙的蓝牙样本", false);
            }
        } catch (SecurityException unavailable) {
            if (GalaxyKeyScan.missingPermissions(this).length != 0) {
                stopWithReason("附近设备权限已撤销");
            } else if (adapter == null || !adapter.isEnabled()) {
                pauseForBluetoothOff(ZonedDateTime.now());
            } else {
                scheduleScanRecovery(ScanCallback.SCAN_FAILED_INTERNAL_ERROR, switching, previousFast, previousMode);
            }
        } catch (IllegalStateException | IllegalArgumentException unavailable) {
            scheduleScanRecovery(ScanCallback.SCAN_FAILED_INTERNAL_ERROR, switching, previousFast, previousMode);
        }
    }

    private void scheduleScanRecovery(int errorCode, boolean switching, boolean previousFast, int previousMode) {
        KeyRuntimeHistory.INSTANCE.paused(KeyRuntimeHistory.Pause.SCAN_ERROR, SystemClock.elapsedRealtime());
        stopActiveScan();
        if (switching) {
            scanModePinned = true;
            scanModePinnedUntilMs = SystemClock.elapsedRealtime() + PINNED_SCAN_MODE_MS;
            fastScan = previousFast;
            currentScanMode = previousMode;
        } else {
            scanModePinned = false;
            scanModePinnedUntilMs = 0L;
        }
        if (GalaxyKeyScanHealthPolicy.requiresHardReset(errorCode)) {
            scanner = null;
            adapter = null;
        }
        scanErrorCode = errorCode;
        scanRetryAtMs = SystemClock.elapsedRealtime() + GalaxyKeyScanHealthPolicy.retryDelayMs(errorCode);
    }

    private void evaluateScanHealth(boolean forceInteractive, boolean interactiveAwayBackoff, long now) {
        boolean connectionRanging = connectedRssi != null && connectedRssi.connected();
        if (connectionRanging) {
            scanRecovery = GalaxyKeyScanHealthPolicy.Action.NONE;
            return;
        }
        GalaxyKeyScanHealthPolicy.Action action = GalaxyKeyScanHealthPolicy.evaluate(
                callback != null, false, runtime.arbiter.home(),
                screenOn, forceInteractive, interactiveAwayBackoff, now,
                scanStartedAtMs, lastScanCallbackAtMs, lastScanRestartAtMs,
                consecutiveStaleRestarts);
        if (scanRecovery == GalaxyKeyScanHealthPolicy.Action.NONE || action == GalaxyKeyScanHealthPolicy.Action.HARD_RESET) {
            scanRecovery = action;
        }
    }

    @SuppressLint("MissingPermission")
    private void stopActiveScan() {
        KeyRuntimeHistory.INSTANCE.stop(scanTiming);
        ScanCallback old = callback;
        callback = null;
        if (scanner == null || old == null) return;
        try {
            scanner.stopScan(old);
        } catch (SecurityException | IllegalStateException unavailable) {
            // Permission revocation and Bluetooth shutdown also retire the system scan.
        }
    }

    @SuppressLint("MissingPermission")
    private void record(ScanResult result) {
        try {
            if (result == null || result.getDevice() == null || automationBlockedByEnvironment()) return;
            String address = result.getDevice().getAddress();
            long now = SystemClock.elapsedRealtime();
            long sampledAtMs = result.getTimestampNanos() / 1_000_000L;
            if (sampledAtMs <= 0L || sampledAtMs > now
                    || (now - sampledAtMs) > TUNING.sampleAgeMs() || result.getRssi() <= -127 || result.getRssi() >= 0) {
                return;
            }
            boolean bound = selected.address().equals(address);
            var evaluation = BleCarTransport.evaluateGalaxyBeacon(vehicleBeacons, result, address, proximity.savedDeviceName(), bound);
            if (evaluation.verdict() == VehicleBeaconVerifier.Verdict.CACHED) return;
            lastScanCallbackAtMs = now;
            consecutiveStaleRestarts = 0;
            scanRecovery = GalaxyKeyScanHealthPolicy.Action.NONE;
            if (engine.recordBeaconDecision(evaluation, bound, result.getRssi(), now)) {
                Log.d("GalaxyProximity", "beacon " + (bound ? "bound" : "unbound")
                        + " reason=" + evaluation.reason()
                        + " verdict=" + evaluation.verdict()
                        + " rssi=" + result.getRssi());
            }
            if (app.washMode.active() && !bound) return;
            if (evaluation.verdict() == VehicleBeaconVerifier.Verdict.DISCOVERY_HINT) {
                onDiscoveryHint(result, address, sampledAtMs, now);
                return;
            }
            if (evaluation.verdict() != VehicleBeaconVerifier.Verdict.MATCHED) {
                if (!bound && app != null) app.onAuxiliaryKeyScanResult(result);
                return;
            }
            if (!bound) {
                recordReconnectAdvertisement(result, address, sampledAtMs, now);
                return;
            }
            discoveryBoost.clearWindow();
            if (result.getScanRecord() != null && proximity.conflictsWithBoundName(result.getScanRecord().getDeviceName())) {
                engine.resetRanging(SystemClock.elapsedRealtime());
                pocket.reset();
                preScan.clear();
                sampleSource = null;
                return;
            }
            if (app.washMode.active()) {
                recordWashSignal(SampleSource.BROADCAST, result.getRssi(), sampledAtMs, now);
                return;
            }
            engine.observeOwnBroadcast(sampledAtMs);
            Instant wallNow = Instant.now();
            var sample = new CarTransport.Sample(selected.address(), result.getRssi(), sampledAtMs, now,
                    SampleSource.BROADCAST.name());
            if (preScan.samplePrecedesWindow(wallNow, sample)) {
                syncSettings();
                if (engine.acceptsSample(sample)) preScan.record(wallNow, sample);
                return;
            }
            long previousActivity = lastVehicleActivityAtMs;
            lastVehicleActivityAtMs = now;
            lastVehicleScanResult = result;
            if (canWakeOfficialKey(LocalDateTime.now())
                    && GalaxyKeyWakePolicy.shouldWakeOnBeacon(
                            hasLiveKeyLink(),
                            keyAcl != null && !keyAcl.disconnected() && keyAcl.recentlyConnected(now),
                            result.getRssi(), previousActivity, lastWakeAttemptAtMs, now)) {
                wakeOfficialKey(result, now);
            }
            recordSample(SampleSource.BROADCAST, result.getRssi(), sampledAtMs);
        } catch (SecurityException revoked) {
            stopWithReason("附近设备权限已撤销");
        }
    }

    private void onDiscoveryHint(ScanResult result, String address, long at, long now) {
        boolean waitingForOwnSignal = !sampleFresh(now) && !hasLiveKeyLink()
                && (connectedRssi == null || !connectedRssi.connected());
        if (!runtime.cabin.saving() && discoveryBoost.onDiscoveryHint(now, waitingForOwnSignal, fastScan || scanModePinned)) {
            requestEvaluation();
        }
        if (selected != null && !selected.address().equalsIgnoreCase(address)) {
            recordGenericAutoReconnectAdvertisement(result, address, at, now);
        }
    }

    private void recordGenericAutoReconnectAdvertisement(ScanResult result, String address, long at, long now) {
        String savedName = proximity.savedDeviceName();
        if (!savedName.isBlank() && !GalaxyKeyPeer.isGenericGeelyAutoName(savedName)) return;
        if (keyAcl.recentlyConnected(now) || signatureState() != GalaxyProximity.SignatureState.MATCHED) return;
        int rssi = result.getRssi();
        if (rssi < GalaxyKeyWakePolicy.GENERIC_AUTO_WAKE_DBM || rssi >= 0) return;
        if (!hasLiveKeyLink()) {
            lastVehicleActivityAtMs = now;
            lastVehicleScanResult = result;
            if (canWakeOfficialKey(LocalDateTime.now())
                    && GalaxyKeyWakePolicy.shouldWakeOnGenericAutoBeacon(
                            false, false, rssi, lastWakeAttemptAtMs, now)) {
                wakeOfficialKey(result, now);
            }
        }
        String previousCandidate = reconnectDiscovery.candidate(now);
        if (reconnectDiscovery.observeGenericAuto(address, rssi, at, now) && !address.equals(previousCandidate)) {
            nextWaitingLinkCheckAt = 0;
            requestEvaluation();
        }
    }

    private void recordReconnectAdvertisement(ScanResult result, String address, long at, long now) {
        if (keyAcl.recentlyConnected(now) || signatureState() != GalaxyProximity.SignatureState.MATCHED
                || (!canWakeOfficialKey(LocalDateTime.now())
                        && !GalaxyKeyPeer.hasRotatableGalaxyName(proximity.savedDeviceName()))) {
            return;
        }
        if (!hasLiveKeyLink()) {
            long previousActivity = lastVehicleActivityAtMs;
            lastVehicleActivityAtMs = now;
            lastVehicleScanResult = result;
            if (canWakeOfficialKey(LocalDateTime.now())
                    && GalaxyKeyWakePolicy.shouldWakeOnBeacon(
                            false, false, result.getRssi(), previousActivity, lastWakeAttemptAtMs, now)) {
                wakeOfficialKey(result, now);
            }
        }
        String previousCandidate = reconnectDiscovery.candidate(now);
        boolean waitingForOwnSignal = !sampleFresh(now)
                && (connectedRssi == null || !connectedRssi.connected());
        if (!runtime.cabin.saving() && discoveryBoost.onMatchedReconnect(now, waitingForOwnSignal, !previousCandidate.isEmpty(),
                fastScan || scanModePinned)) {
            requestEvaluation();
        }
        if (reconnectDiscovery.observe(address, result.getRssi(), at, now) && !address.equals(previousCandidate)) {
            nextWaitingLinkCheckAt = 0;
            requestEvaluation();
        }
    }

    private void recordSample(SampleSource source, int rssi, long at) {
        if (automationBlockedByEnvironment()
                || selected != proximity.binding() || (source == SampleSource.BROADCAST && callback == null)) return;
        if (app.washMode.active()) {
            recordWashSignal(source, rssi, at, SystemClock.elapsedRealtime());
            return;
        }
        boolean lock = proximity.enabled(ControlDirection.LOCK);
        boolean unlock = canMonitorUnlock(LocalDateTime.now());
        if (!lock && !unlock && !proximity.nearQuickNoticeEnabled()) {
            evaluate();
            return;
        }
        syncSettings();
        long now = SystemClock.elapsedRealtime();
        var sample = new CarTransport.Sample(selected.address(), rssi, at, now, source.name());
        Instant wallNow = Instant.now();
        if (!engine.acceptsSample(sample) || preScan.samplePrecedesWindow(wallNow, sample)) return;
        if (source == SampleSource.BROADCAST) {
            lastAcceptedBroadcastAtMs = at;
            // After sleep the first beacon can arrive before the next connection-list poll.
            if (engine.wakeMayBeAbandoned(at) && hasLiveKeyLink()) {
                engine.observeBoundLink(GattState.PRESENT, at);
            }
        } else {
            lastConnectedSampleAtMs = at;
            engine.observeBoundLink(GattState.PRESENT, at);
        }
        if (source == SampleSource.BROADCAST && sampleSource == SampleSource.CONNECTION && sampleFresh(now)
                && connectedRssi.connected() && allowsConnectedRssi()) return;
        boolean firstSample = !sampleFresh(now);
        if (sampleSource != source) {
            cancelLockRetry();
            if (sampleFresh(now)) {
                engine.changeSampleSource();
            } else {
                resetDistanceEvidence();
            }
            sampleSource = source;
            if (washPhase == GalaxyWashMode.WAIT_FOR_EXIT) quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
        }
        if (firstSample && !runtime.arbiter.home()) updateLocation(now, true);
        if (firstSample) {
            cancelLockRetry();
        }
        var preScanProfile = unlock ? preScan.takeFarEvidence(wallNow, now, this::chooseUnlockProfile) : null;
        if (preScanProfile != null) engine.armUnlockFromConfirmedFar(preScanProfile);
        var lockChoice = chooseLockProfile(LocalDateTime.now());
        engine.selectLockProfile(lockChoice);
        var liveUnlock = unlock ? chooseUnlockProfile() : null;
        runtime.arbiter.sample(source.name(), rssi, liveUnlock == null ? GalaxyUnlockProfiles.DEFAULT_DBM : liveUnlock.dbm(), at, now);
        if (!engine.recordSample(sample, !runtime.arbiter.home() && lockChoice != null, unlock, source == SampleSource.CONNECTION,
                automationBlockedByEnvironment(), () -> liveUnlock)) return;
        if (liveUnlock != null) app.trip.sample("galaxy/" + source.name(), rssi, liveUnlock.dbm(), at, now,
                unlock && !runtime.arbiter.blockUnlock() && !runtime.chargingPaused() && !runtime.cabin.saving());
        FeedbackDiagnosticProbes.recordBlePostWakeSample(
                app, "GALAXY_KEY", session, source.name(), rssi);
        if (source == SampleSource.CONNECTION) {
            FeedbackDiagnosticProbes.recordBlePostWakeKeyConnected(
                    app, "GALAXY_KEY", session, FeedbackDiagnosticProbes.isKeyguardLockedSafe(this));
        }
        boolean approachReaccelerated = false;
        if (!screenOn && connectedRssi != null && connectedRssi.connected()
                && connectedRssi.recheckApproach(engine, now)) {
            approachReaccelerated = true;
        }
        runtime.observeVerifiedKeySample(engine, rssi, at);
        if (runtime.arbiter.home()) {
            if (firstSample || lastHomeStatusPublishAtMs < 0L
                    || now - lastHomeStatusPublishAtMs >= GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS) {
                lastHomeStatusPublishAtMs = now;
                showStatus(runtime.arbiter.status());
            }
            return;
        }
        quickNoticeRssi.receive(rssi, at, now);
        if (washPhase == GalaxyWashMode.WAIT_FOR_EXIT && at >= washSampleFloor && quickNoticeRssi.sustainedFarAt(now)) {
            app.washMode.departed();
            washPhase = 0;
        lastHomeStatusPublishAtMs = -1L;
            requestEvaluation();
        }
        if (source == SampleSource.BROADCAST) {
            engine.recordLateConnectionBroadcast(engine, sample, liveUnlock);
        } else if (hasLiveKeyLink()) {
            engine.offerLateConnectionUnlock(sample, liveUnlock, this::verifiedReturnPeer);
        }
        var pocketChoice = currentPocketChoice();
        engine.selectPocketPlan(pocketChoice);
        boolean watch = shouldWatchPocket(pocketChoice, now);
        boolean verified = watch && source == SampleSource.CONNECTION && hasLiveKeyLink();
        pocket.observe(watch && (source == SampleSource.BROADCAST || verified), at, now, rssi > engine.farDbm());
        if (verified) engine.recordPocketApproach(pocket.coveredSince(), now);
        else engine.clearPocketApproach();
        if (source == SampleSource.BROADCAST && !runtime.cabin.saving()) fastScanUntil = now + FAST_SCAN_IDLE_MS;
        if (pendingLockRetry != null && (!sampleFresh(now)
                || !engine.inDepartureFarRun()
                || rssi > engine.farDbm()
                || engine.activePolicy(ControlDirection.LOCK).signalBand() != GalaxyProximityPolicy.Band.FAR)) {
            cancelLockRetry();
        }
        GalaxyProximityPolicy.Proposal proposal = engine.nextProposal(now);
        if (firstSample || approachReaccelerated
                || proposal != null && (proposal != engine.observed() || now - lastEvaluatedAt >= TICK_MS)) evaluate();
    }

    private boolean sampleFresh(long now) {
        return engine.sampleFresh(now);
    }

    private void syncSettings() {
        long sequence = app.actions.nonProximityDispatchSeq();
        if (pocketManualSequence != sequence) {
            pocketManualSequence = sequence;
            runtime.clearCarAudioDeparture();
            engine.stopWaitingForOfficialLock();
            engine.suppressPocketVisit(SystemClock.elapsedRealtime());
            ControlDirection manualDir = app.actions.lastNonProximityLockDirection();
            if (manualDir == ControlDirection.LOCK) {
                runtime.arbiter.locked();
                engine.onLocalLockTriggered();
            } else if (manualDir == ControlDirection.UNLOCK) {
                engine.onFreshUnlockedObserved();
            } else {
                engine.clearStationaryLockSuppression();
            }
        }
        if (engine.revision() != proximity.revision()) {
            engine.syncSettings(proximity.revision(), SystemClock.elapsedRealtime());
            preScan.clear();
            sampleSource = null;
            cancelLockRetry();
            nextWaitingLinkCheckAt = 0;
        }
        long revision = proximity.unlockProfiles().selectionRevision();
        if (engine.unlockSelectionRevision() != revision) preScan.clear();
        engine.syncUnlockSelection(revision);
    }

    private void syncCarAudioMonitor(long now) {
        String target = proximity == null ? "" : proximity.carAudioAddress();
        runtime.syncCarAudio(this, main, target, this::requestEvaluation, now);
    }

    private void resetDistanceEvidence() {
        engine.resetDistanceEvidence();
        sampleSource = null;
        cancelLockRetry();
    }

    private void updateLocation(long now) {
        updateLocation(now, sampleFresh(now));
    }

    private void updateLocation(long now, boolean freshSample) {
        updateLocation(now, freshSample, false);
    }

    private void updateLocation(long now, boolean freshSample, boolean preparingWindow) {
        runtime.syncLocationTracking(
                this, app, NOTICE_ID, this::notification, proximity.unlockProfiles(),
                proximity.enabled(ControlDirection.UNLOCK), proximity.enabled(ControlDirection.LOCK),
                preparingWindow, freshSample || keyAcl.recentlyConnected(now), false, false);
    }

    private GalaxyUnlockProfiles.Choice chooseUnlockProfile() {
        return chooseUnlockProfile(LocalDateTime.now());
    }

    private GalaxyUnlockProfiles.Choice chooseUnlockProfile(LocalDateTime now) {
        return proximity.enabled(ControlDirection.UNLOCK)
                ? proximity.unlockProfiles().choose(runtime.effectivePlacePoint(), runtime.effectivePlaceWifiSsid(), now)
                : null;
    }

    private GalaxyUnlockProfiles.Choice chooseLockProfile(LocalDateTime now) {
        if (!proximity.enabled(ControlDirection.LOCK)) return null;
        var profiles = proximity.unlockProfiles();
        var point = runtime.effectivePlacePoint();
        String wifi = runtime.effectivePlaceWifiSsid();
        var unlock = proximity.enabled(ControlDirection.UNLOCK) ? profiles.choose(point, wifi, now) : null;
        var activeUnlock = unlock == null ? null : engine.effectiveUnlockProfile();
        return profiles.chooseLock(point, wifi, now, unlock, activeUnlock);
    }

    private boolean canDispatchLock() {
        var choice = engine.lockProfile();
        return choice != null && choice.equals(chooseLockProfile(LocalDateTime.now()));
    }

    private boolean canMonitorUnlock(LocalDateTime now) {
        return proximity.enabled(ControlDirection.UNLOCK) && proximity.unlockProfiles().canUnlockAt(now);
    }

    private boolean canDispatchUnlock(GalaxyUnlockProfiles.Choice choice, LocalDateTime now) {
        GalaxyUnlockProfiles.Choice current = chooseUnlockProfile(now);
        if (choice == null || current == null || proximity.unlockProfiles().pausedByPlug(choice)) return false;
        if (choice.equals(current)) return true;
        return choice.fallback() && !current.fallback() && current.activeAt(now)
                && engine.smoothedRssi(ControlDirection.UNLOCK) >= current.dbm()
                && engine.activePolicy(ControlDirection.UNLOCK).medianRssi() >= current.dbm();
    }

    private boolean shouldWatchPocket(GalaxyUnlockProfiles.Choice choice, long now) {
        return !runtime.cabin.saving() && choice != null && pendingLockRetry == null && engine.pocketMonitoring(now)
                && signatureState() != GalaxyProximity.SignatureState.CHANGED;
    }

    private GalaxyUnlockProfiles.Choice currentPocketChoice() {
        if (!canMonitorUnlock(LocalDateTime.now())) return null;
        var choice = chooseUnlockProfile();
        return choice != null && choice.pocketUnlock() ? choice : null;
    }

    private boolean pocketUnlockRangeValid() {
        return app.actions.nonProximityDispatchSeq() == pocketManualSequence && pendingLockRetry == null
                && sampleSource == SampleSource.CONNECTION && hasLiveKeyLink()
                && engine.matchesPocketApproach(currentPocketChoice(), pocket.coveredSince());
    }

    private void updateWindowAlarm(ZonedDateTime now, boolean timedScanning, boolean unlock) {
        Instant current = now.toInstant();
        if (timedScanning) {
            GalaxyUnlockProfiles profiles = proximity.unlockProfiles();
            if (windowRevision != profiles.selectionRevision()
                    || nextWindowChange != null && !nextWindowChange.isAfter(current)) {
                windowRevision = profiles.selectionRevision();
                nextWindowChange = profiles.nextWindowChange(now);
            }
        } else {
            windowRevision = -1;
            nextWindowChange = null;
        }
        Instant wake = nextWindowChange;
        if (!unlock && wake != null && current.isBefore(GalaxyUnlockPreScan.scanStart(wake))) {
            wake = GalaxyUnlockPreScan.scanStart(wake);
        }
        if (Objects.equals(wake, nextWindowWake)) return;
        nextWindowWake = wake;
        AlarmManager alarms = getSystemService(AlarmManager.class);
        if (wake == null) alarms.cancel(windowAlarm);
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wake.toEpochMilli(), windowAlarm);
    }

    private void scheduleEvaluation(ZonedDateTime now, long delay) {
        if (nextWindowWake != null) {
            long untilChange = Duration.between(now.toInstant(), nextWindowWake).toMillis();
            delay = Math.min(delay, Math.max(1, untilChange));
        }
        if (delay < Long.MAX_VALUE) main.postDelayed(tick, delay);
    }

    private void scanBeforeWindow(ZonedDateTime now) {
        pocket.reset();
        engine.clearPocketApproach();
        clearNamedReconnect();
        if (preScan.start(nextWindowChange)) {
            connectedRssi.stop();
            engine.resetRanging(lastEvaluatedAt);
            sampleSource = null;
            cancelLockRetry();
            fastScanUntil = 0L;
            scanModePinned = false;
            lastVehicleScanResult = null;
            lastVehicleActivityAtMs = 0L;
            unbindOfficialKeyKeepAlive();
            runtime.stopLocation();
        }
        long elapsed = SystemClock.elapsedRealtime();
        boolean preWindowHome = runtime.arbiter.home();
        boolean preWindowAwayIdle = GalaxyKeyPowerSavePolicy.isAwayIdle(
                screenOn, false, false, lastVehicleActivityAtMs, screenOffSinceMs, elapsed);
        if (scanNeedsStart(false, preWindowHome, preWindowAwayIdle, "") && nextScanStartAt(elapsed) <= elapsed) {
            startScanMode(false, preWindowHome, preWindowAwayIdle, "", elapsed);
        }
        if (preScan.hasFreshFarSignal(elapsed)) updateLocation(elapsed, true, true);
        String status = callback == null ? "正在准备时段扫描" : "解锁时段即将开始 · 正在提前扫描";
        updateScanNotice(status);
        showStatus(status);
        long delay = scanNeedsStart(false, preWindowHome, preWindowAwayIdle, "")
                ? Math.max(1L, nextScanStartAt(elapsed) - elapsed) : IDLE_TICK_MS;
        scheduleEvaluation(now, Math.min(IDLE_TICK_MS, delay));
    }

    private void pauseRanging(ZonedDateTime now) {
        hideQuickControlNotice();
        proximity.clearAddressObservation();
        stopRanging();
        engine.resetRanging(lastEvaluatedAt);
        engine.onMonitoringPaused(lastEvaluatedAt);
        lastVehicleScanResult = null;
        lastVehicleActivityAtMs = 0L;
        unbindOfficialKeyKeepAlive();
        updateLocation(lastEvaluatedAt, false);
        String status = "暂无启用的解锁时段";
        if (nextWindowChange != null) {
            ZonedDateTime resume = nextWindowChange.atZone(now.getZone());
            DateTimeFormatter format = resume.toLocalDate().equals(now.toLocalDate()) ? RESTORE_TIME : RESTORE_DATE_TIME;
            status = "等待 " + resume.format(format) + " 解锁时段";
        }
        updateScanNotice("蓝牙扫描已暂停 · " + status);
        String profile = BluetoothKeyDisplay.planMatchStatus(ControlDirection.UNLOCK, proximity.enabled(ControlDirection.UNLOCK),
                proximity.unlockProfiles(), engine.upcoming(), runtime.effectivePlacePoint(), runtime.effectivePlaceWifiSsid(),
                runtime.location(), this, now.toLocalDateTime());
        proximity.showStatus(session, status, "", ScanState.PAUSED, profile, null);
        scheduleEvaluation(now, Long.MAX_VALUE);
    }

    private void pauseForBluetoothOff(ZonedDateTime now) {
        hideQuickControlNotice();
        proximity.clearAddressObservation();
        stopRanging();
        engine.resetRanging(lastEvaluatedAt);
        engine.onMonitoringPaused(lastEvaluatedAt);
        lastVehicleScanResult = null;
        lastVehicleActivityAtMs = 0L;
        unbindOfficialKeyKeepAlive();
        updateLocation(lastEvaluatedAt, false);
        updateScanNotice("手机蓝牙已关闭 · 开启后自动恢复");
        String profile = BluetoothKeyDisplay.planMatchStatus(ControlDirection.UNLOCK, proximity.enabled(ControlDirection.UNLOCK),
                proximity.unlockProfiles(), engine.upcoming(), runtime.effectivePlacePoint(), runtime.effectivePlaceWifiSsid(),
                runtime.location(), this, now.toLocalDateTime());
        proximity.showStatus(session, "手机蓝牙已关闭 · 开启后自动恢复", "", ScanState.PAUSED, profile, null);
        scheduleEvaluation(now, Long.MAX_VALUE);
    }

    // Manual notification eligibility and exit evidence only. No automatic proposals.
    private void recordWashSignal(SampleSource source, int rssi, long at, long now) {
        if (washPhase <= 0 || at < washSampleFloor || selected != proximity.binding()) return;
        if (source == SampleSource.BROADCAST && sampleSource == SampleSource.CONNECTION
                && quickNoticeRssi.hasFreshSample(now)) return;
        if (sampleSource != source) {
            quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
            sampleSource = source;
        }
        var previous = quickNoticeRssi.signalBand();
        quickNoticeRssi.receive(rssi, at, now);
        if (previous != quickNoticeRssi.signalBand()) requestEvaluation();
    }

    @SuppressLint("MissingPermission")
    private void adoptMigratedBindingIfSamePeer() {
        GalaxyProximity.Binding latest = proximity == null ? null : proximity.binding();
        if (selected != null && latest != null && selected != latest
                && selected.cardId() == latest.cardId()
                && selected.address().equalsIgnoreCase(latest.address())) {
            selected = latest;
        }
    }

    private void evaluateWash() {
        engine.recordGate(ProximityMonitorRuntime.GateOutcome.ACTIVE, false, true);
        adoptMigratedBindingIfSamePeer();
        if (selected != proximity.binding()) selectRangingTarget(proximity.binding(), false);
        var card = signatureState();
        if (card == GalaxyProximity.SignatureState.CHANGED) {
            stopWithReason("车辆图或官方 App 版本已变化，请重新核对绑定", true);
            return;
        }
        boolean envReady = runtime.syncWashEnvironmentState(app);
        if (adapter == null) {
            var manager = getSystemService(BluetoothManager.class);
            adapter = manager == null ? null : manager.getAdapter();
        }
        boolean canRange = envReady && adapter != null && adapter.isEnabled();
        if (canRange) {
            long elapsed = lastEvaluatedAt;
            if (scanNeedsStart(false, "") && nextScanStartAt(elapsed) <= elapsed) startScanMode(false, "", elapsed);
            if (!proximity.current(session)) return;
            if (adapter != null) {
                connectedRssi.setPollIntervalMs(GalaxyKeyPowerSavePolicy.DRIVING_CONNECTED_RSSI_INTERVAL_MS);
                connectedRssi.update(adapter, elapsed, allowsConnectedRssi(),
                        () -> !keyAcl.disconnected() && proximity.hasConnectedKey(selected.address()));
            }
        } else if (callback != null || connectedRssi.measuring()) {
            stopRanging();
        }
        boolean fresh = canRange && quickNoticeRssi.hasFreshSample(lastEvaluatedAt);
        String status = "洗车模式 · 自动解闭锁已暂停";
        updateScanNotice(status);
        proximity.showStatus(session, status, "", ScanState.PAUSED, "", null);
        if (proximity.nearQuickNoticeEnabled() && !proximity.noticeDismissed()) {
            if (lastEvaluatedAt >= quickControlFeedbackUntilMs) quickControlFeedback = "";
            liveIsland.update(this, fresh ? quickNoticeRssi.signalBand() : null,
                    fresh ? quickNoticeRssi.smoothedRssi() : 0,
                    washPhase == GalaxyWashMode.MANUAL ? "自动解闭锁已暂停 · 手动恢复" : "自动解闭锁已暂停",
                    quickControlFeedback, fresh && card == GalaxyProximity.SignatureState.MATCHED,
                    session, Math.max(0, washPhase));
        } else hideQuickControlNotice();
        long delay = washPhase != GalaxyWashMode.MANUAL
                ? Math.min(IDLE_TICK_MS, Math.max(1L, washPhase - System.currentTimeMillis())) : IDLE_TICK_MS;
        main.postDelayed(tick, delay);
    }

    private void updateScanNotice(String text) {
        if (notificationText.equals(text)) return;
        notificationText = text;
        getSystemService(NotificationManager.class).notify(NOTICE_ID, notification());
    }

    @SuppressLint("MissingPermission")
    private void evaluate() {
        main.removeCallbacks(tick);
        lastEvaluatedAt = SystemClock.elapsedRealtime();
        if (!proximity.current(session) || !proximity.matchesAuthorizedCard(proximity.binding()) || !proximity.hasEnabledAction()) {
            stopWithReason("车辆授权或自动动作设置已关闭", true);
            return;
        }
        if (GalaxyKeyScan.missingPermissions(this).length != 0) {
            stopWithReason("附近设备权限已撤销");
            return;
        }
        ZonedDateTime now = ZonedDateTime.now();
        long phase = app.washMode.state();
        if (phase != washPhase) {
            washPhase = phase;
            runtime.cabin.reset();
            getSystemService(NotificationManager.class).notify(NOTICE_ID, notification());
            washSampleFloor = lastEvaluatedAt;
            runtime.arbiter.reset();
            engine.suspendAutomation(lastEvaluatedAt);
            lastUnlockDispatchedWallMs = 0L;
            lastVehicleScanResult = null;
            lastVehicleActivityAtMs = 0L;
            unbindOfficialKeyKeepAlive();
            preScan.clear();
            runtime.clearCarAudioDeparture();
            cancelLockRetry();
            refreshCoordinator.resetAll();
            pocket.reset();
            releaseWakeLock();
            runtime.stopLocation();
            quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
            sampleSource = null;
            fastScanUntil = 0;
            scanModePinned = false;
            lastConnectedSampleAtMs = 0;
            proximity.setNoticeDismissed(false);
            hideQuickControlNotice();
        }
        if (phase > 0) {
            try {
                evaluateWash();
            } catch (SecurityException revoked) {
                stopWithReason("附近设备权限已撤销");
            }
            return;
        }
        runtime.syncLocationForegroundForSuppression(this, app, NOTICE_ID, this::notification,
                proximity.unlockProfiles().hasAnyEnabledPlaceRules(
                        proximity.enabled(ControlDirection.UNLOCK), proximity.enabled(ControlDirection.LOCK)));
        var env = runtime.evaluateEnvironment(
                app,
                proximity.enabled(ControlDirection.LOCK),
                pendingLockRetry != null
                        || runtime.hasPendingCarAudioDeparture()
                        || (engine.observed() != null && engine.observed().direction() == ControlDirection.LOCK),
                SystemClock.elapsedRealtime());
        engine.recordGate(env.outcome(), runtime.arbiter.home(), app.washMode.blocked());
        if (env.outcome() == ProximityMonitorRuntime.GateOutcome.PAUSED_CHARGING) {
            pauseForCharging(env);
            return;
        }
        if (env.homeChanged()) {
            engine.suspendAutomation(SystemClock.elapsedRealtime());
            refreshCoordinator.resetAll();
            pocket.reset();
        }
        if (env.outcome() == ProximityMonitorRuntime.GateOutcome.PAUSED_NETWORK) {
            pauseForNetwork(env);
            return;
        }
        try {
            if (adapter == null) {
                BluetoothManager manager = getSystemService(BluetoothManager.class);
                adapter = manager == null ? null : manager.getAdapter();
            }
            if (adapter == null || !adapter.isEnabled()) {
                runtime.cabin.reset();
                pauseForBluetoothOff(now);
                return;
            }
        } catch (SecurityException revoked) {
            stopWithReason("附近设备权限已撤销");
            return;
        }
        syncSettings();
        syncCarAudioMonitor(lastEvaluatedAt);
        boolean lock = proximity.enabled(ControlDirection.LOCK);
        boolean unlock = canMonitorUnlock(now.toLocalDateTime());
        boolean quickNotice = proximity.nearQuickNoticeEnabled();
        updateWindowAlarm(now, !lock && proximity.enabled(ControlDirection.UNLOCK), unlock);
        boolean preparingWindow = !unlock && GalaxyUnlockPreScan.active(now.toInstant(), nextWindowChange);
        if (!lock) runtime.clearCarAudioDeparture();
        if (!lock && !unlock && !preparingWindow && !quickNotice) {
            pauseRanging(now);
            return;
        }
        adoptMigratedBindingIfSamePeer();
        if (selected != proximity.binding()) selectRangingTarget(proximity.binding(), false);
        GalaxyProximity.SignatureState cardState = signatureState();
        if (cardState == GalaxyProximity.SignatureState.MATCHED && !app.washMode.active()) {
            maybeConsumeStandbySeed(lastEvaluatedAt);
        }
        if (cardState == GalaxyProximity.SignatureState.CHANGED) {
            stopWithReason("车辆图或官方 App 版本已变化，请重新核对绑定", true);
            return;
        }
        if (preparingWindow) {
            updateQuickControlNotice(unlock, lock, cardState);
            scanBeforeWindow(now);
            return;
        }
        boolean nameRecoveryAllowed = cardState == GalaxyProximity.SignatureState.MATCHED
                && hasWakeAuthorization(now.toLocalDateTime());
        boolean rotatableNameDiscovery = cardState == GalaxyProximity.SignatureState.MATCHED
                && GalaxyKeyPeer.hasRotatableGalaxyName(proximity.savedDeviceName());
        if (!nameRecoveryAllowed) {
            if (!rotatableNameDiscovery) reconnectDiscovery.clear();
            unbindOfficialKeyKeepAlive();
            lastVehicleScanResult = null;
        }
        if ((!sampleFresh(lastEvaluatedAt) || keyAcl.disconnected()) && lastEvaluatedAt >= nextWaitingLinkCheckAt) {
            checkConnectedKey(unlock, nameRecoveryAllowed, nameRecoveryAllowed || rotatableNameDiscovery);
        }
        var departurePlan = lock ? chooseLockProfile(now.toLocalDateTime()) : null;
        runtime.prepareDeparture(app, engine, departurePlan,
                lock && app.isArmed() && departurePlan != null && !proximity.unlockProfiles().pausedByPlug(departurePlan),
                lastEvaluatedAt, "GALAXY_KEY", session);
        if (runtime.inDisconnectBurst(lastEvaluatedAt)) cancelLockRetry();
        long evalWall = System.currentTimeMillis();
        if (runtime.cabin.takeRecoveryStart(lastEvaluatedAt)) engine.resumeAfterCabin(lastEvaluatedAt);
        boolean inVehiclePresence = hasLiveKeyLink() || keyAcl.recentlyConnected(lastEvaluatedAt)
                || runtime.carAudioConnected();
        engine.onSignalTick(lastEvaluatedAt, inVehiclePresence, lastAcceptedBroadcastAtMs, evalWall, !runtime.hasPendingCarAudioDeparture());
        if (proximity.noticeDismissed() && engine.currentlyAbsentForVisit(lastEvaluatedAt)
                && !inVehiclePresence && callback != null && !sampleFresh(lastEvaluatedAt)) {
            proximity.setNoticeDismissed(false);
        }
        if (!runtime.hasPendingCarAudioDeparture() && engine.resetAfterSignalLoss(lastEvaluatedAt,
                () -> hasLiveKeyLink() || runtime.carAudioConnected())) {
            runtime.clearKeyDisconnect();
            cancelLockRetry();
            refreshCoordinator.resetAll();
            sampleSource = null;
            lastUnlockDispatchedWallMs = 0L;
            cachedWidgetDirection = null;
            cachedWidgetObservedWallMs = 0L;
            lastWidgetLockReadAtMs = 0L;
            lastVehicleScanResult = null;
            pocket.reset();
            quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
            hideQuickControlNotice();
        }
        if (sampleFresh(lastEvaluatedAt) && hasLiveKeyLink()) {
            discoveryBoost.clearWindow();
        }
        boolean pendingProximityWork = engine.observed() != null
                || pendingLockRetry != null
                || runtime.hasPendingCarAudioDeparture();
        boolean matched = cardState == GalaxyProximity.SignatureState.MATCHED;
        runtime.updateCabinPower(lastEvaluatedAt, engine, app.widgets,
                wall -> readLockEvidence(wall, lastEvaluatedAt, matched),
                !matched || pendingProximityWork || refreshCoordinator.inFlight() || app.washMode.blocked(),
                lock || quickNotice || engine.pocketUnlockDispatchWall() > 0L, engine.unlockedThisVisit());
        boolean recoveringCabin = runtime.cabin.recovering(lastEvaluatedAt);
        if (runtime.cabin.saving()) {
            discoveryBoost.clearWindow();
            fastScanUntil = 0L;
            scanModePinned = false;
            if (runtime.cabin.paused()) {
                // Keep the audio receiver and visit alive. stopRanging() also clears departure state.
                stopActiveScan();
                connectedRssi.stop();
                pocket.reset();
                engine.clearPocketApproach();
                runtime.cancelInFlightLocationOnly();
                releaseWakeLock();
                hideQuickControlNotice();
                updateScanNotice(runtime.cabin.status());
                showStatus(runtime.cabin.status());
                scheduleEvaluation(now, runtime.cabin.tickDelay(lastEvaluatedAt, TICK_MS, false));
                return;
            }
        } else if (recoveringCabin) {
            scanModePinned = false;
        }
        boolean discoveryBoostActive = discoveryBoost.active(lastEvaluatedAt);
        boolean activeLinkOrAudio = hasLiveKeyLink()
                || connectedRssi.connected()
                || keyAcl.recentlyConnected(lastEvaluatedAt)
                || runtime.carAudioConnected();
        boolean awayIdle = !recoveringCabin && !discoveryBoostActive && GalaxyKeyPowerSavePolicy.isAwayIdle(
                screenOn, connectedRssi.connected(),
                pendingProximityWork,
                lastVehicleActivityAtMs, screenOffSinceMs, lastEvaluatedAt);
        boolean interactiveAwayIdle = !recoveringCabin && !discoveryBoostActive && GalaxyKeyPowerSavePolicy.isInteractiveAwayIdle(
                screenOn, activeLinkOrAudio,
                pendingProximityWork,
                lastVehicleActivityAtMs, screenOnSinceMs, lastEvaluatedAt);
        if (!runtime.cabin.saving()) evaluateScanHealth(false, interactiveAwayIdle, lastEvaluatedAt);
        if (awayIdle || interactiveAwayIdle || scanRecovery != GalaxyKeyScanHealthPolicy.Action.NONE
                || (scanModePinned && lastEvaluatedAt >= scanModePinnedUntilMs)) {
            scanModePinned = false;
            scanModePinnedUntilMs = 0L;
        }
        boolean homeSuppressed = runtime.arbiter.home();
        if (!homeSuppressed) {
            updateLocation(lastEvaluatedAt);
        }
        LocalDateTime evalLocalNow = now.toLocalDateTime();
        String placeWifi = runtime.effectivePlaceWifiSsid();
        GalaxyUnlockProfiles.Point placePoint = runtime.effectivePlacePoint();
        boolean allPlansPausedByPlug = proximity.unlockProfiles().allEnabledPlansPausedByPlug(
                unlock, lock, runtime.effectivePlugPauseLocation(app.vehiclePluggedIn()), placeWifi, evalLocalNow);
        boolean lockVisitSettled = !inVehiclePresence
                && (engine.activePolicy(ControlDirection.LOCK).visit() != GalaxyProximityPolicy.Visit.NEAR);
        boolean allPlansSuppressedAtPlace = !runtime.carAudioConnected()
                && proximity.unlockProfiles().allEnabledPlansSuppressedAtPlace(
                        unlock, lock, lockVisitSettled, placePoint, placeWifi,
                        runtime.placeLatch.isLatched(), evalLocalNow);
        String placeSuppressionNote = proximity.unlockProfiles().placeSuppressionStatus(
                unlock, lock, placePoint, placeWifi, evalLocalNow);
        boolean passiveStandby = !homeSuppressed && GalaxyKeyPowerSavePolicy.isPassiveStandby(
                screenOn, pendingProximityWork, unlock || lock, allPlansPausedByPlug, allPlansSuppressedAtPlace);
        boolean motion = engine.hasUnlockApproachTrend(lastEvaluatedAt);
        boolean connectedDwell = runtime.cabin.saving() || !recoveringCabin && !homeSuppressed && !passiveStandby
                && GalaxyKeyPowerSavePolicy.isScreenOffConnectedDwell(
                        screenOn,
                        connectedRssi.connected(),
                        pendingProximityWork,
                        runtime.carAudioConnected(),
                        motion,
                        screenOffSinceMs,
                        effectiveKeyConnectedSinceMs(),
                        lastEvaluatedAt);
        boolean weakReturn = connectedDwell && !runtime.cabin.saving() && engine.guardWeakReturn(lastEvaluatedAt);
        // Supplemental connected reads must not restart the advertisement scanner.
        boolean lowPowerDwell = connectedDwell && !(weakReturn && engine.hasWeakReturnEvidence(lastEvaluatedAt));
        boolean keepBalancedForUnlock = GalaxyKeyPowerSavePolicy.shouldKeepBalancedForScreenOffUnlock(
                screenOn, homeSuppressed, passiveStandby, lowPowerDwell, unlock && !app.washMode.blocked());
        boolean lowPowerScan = (awayIdle && !keepBalancedForUnlock) || passiveStandby || lowPowerDwell;
        boolean desiredFast = !homeSuppressed && !passiveStandby && (runtime.inDisconnectBurst(lastEvaluatedAt)
                || (scanModePinned ? fastScan : runtime.needsCabinScanRecovery(lastEvaluatedAt) || discoveryBoostActive
                || !lowPowerScan && lastEvaluatedAt < fastScanUntil));
        String reconnectName = !passiveStandby && (nameRecoveryAllowed || rotatableNameDiscovery)
                && !keyAcl.recentlyConnected(lastEvaluatedAt)
                && !connectedRssi.connected() ? proximity.savedDeviceName() : "";
        long scanNow = SystemClock.elapsedRealtime();
        if (scanNeedsStart(desiredFast, homeSuppressed, awayIdle || passiveStandby || lowPowerDwell,
                keepBalancedForUnlock, reconnectName) && nextScanStartAt(scanNow) <= scanNow) {
            startScanMode(desiredFast, homeSuppressed, awayIdle || passiveStandby || lowPowerDwell,
                    keepBalancedForUnlock, reconnectName, scanNow);
        }
        if (!proximity.current(session)) return;
        if (adapter == null) {
            hideQuickControlNotice();
            String recovering = scanErrorCode == 0 ? "等待扫描启动预算" : "蓝牙扫描恢复中（错误 " + scanErrorCode + "）";
            showStatus(recovering);
            updateScanNotice(recovering);
            scanNow = SystemClock.elapsedRealtime();
            scheduleEvaluation(now, Math.max(1L, nextScanStartAt(scanNow) - scanNow));
            return;
        }
        String scanNotice = !lock && !unlock && quickNotice ? "正在监测近距离车锁通知"
                : (lock && !unlock ? "仅监测离开上锁" : SCANNING_NOTICE);
        if (runtime.cabin.saving()) scanNotice = runtime.cabin.status();
        updateScanNotice(app.washMode.blocked() ? "洗车已结束 · 确认远离后恢复靠近解锁"
                : runtime.arbiter.status().isEmpty() ? scanNotice : runtime.arbiter.status());
        if ((unlock || lock || hasNotificationRoute(now.toLocalDateTime())) && app.voiceListenerConnected()
                && lastEvaluatedAt >= nextNoticeRefreshAt && !app.galaxyKeyNotifications.ready()
                && (sampleFresh(lastEvaluatedAt) || keyAcl.recentlyConnected(lastEvaluatedAt) || waitingForOfficialLink)) {
            nextNoticeRefreshAt = lastEvaluatedAt + NOTICE_FALLBACK_MS;
            MiHomeNotificationListener.refreshGalaxyKeyNotifications();
        }
        boolean maySampleConnection = !passiveStandby && allowsConnectedRssi();
        if (sampleSource == SampleSource.CONNECTION && !maySampleConnection) {
            resetDistanceEvidence();
            lastConnectedSampleAtMs = 0L;
        }
        boolean inCarNear = (lock && engine.activePolicy(ControlDirection.LOCK).signalBand() == GalaxyProximityPolicy.Band.NEAR)
                || (unlock && engine.activePolicy(ControlDirection.UNLOCK).signalBand() == GalaxyProximityPolicy.Band.NEAR);
        if (connectedRssi.connected() && inCarNear) {
            if (connectedNearSinceMs == 0L) connectedNearSinceMs = lastEvaluatedAt;
        } else {
            connectedNearSinceMs = 0L;
        }
        boolean sustainedNearInCar = connectedNearSinceMs > 0L
                && lastEvaluatedAt - connectedNearSinceMs >= GalaxyKeyPowerSavePolicy.DRIVING_NEAR_DWELL_MS;
        long priorityInterval = runtime.lockedReturnIntervalMs(app, engine, lastEvaluatedAt,
                unlock && connectedDwell && (!sustainedNearInCar || engine.trackingPriorityExit()) && maySampleConnection);
        connectedRssi.setPollIntervalMs(priorityInterval > 0 ? priorityInterval
                : runtime.cabin.rssiInterval(lastEvaluatedAt, sustainedNearInCar || runtime.arbiter.home()
                        || connectedDwell, weakReturn && !sustainedNearInCar),
                priorityInterval > 0 ? KeyRuntimeHistory.FastReason.LOCKED_RETURN
                        : KeyRuntimeHistory.fastReason(recoveringCabin, pendingProximityWork, motion, screenOn,
                        screenOffSinceMs, effectiveKeyConnectedSinceMs(), lastEvaluatedAt));
        boolean mayCheckBond = !passiveStandby
                && (connectedRssi.hasRotationCandidate() || connectedRssi.checkingOriginalBond())
                && (bondFromAdvertisement || !notificationRequiredForRanging() || app.galaxyKeyNotifications.ready());
        boolean wasMeasuring = connectedRssi.measuring();
        connectedRssi.update(adapter, lastEvaluatedAt, maySampleConnection || mayCheckBond,
                () -> !keyAcl.disconnected() && (keyAcl.recentlyConnected(lastEvaluatedAt) || proximity.hasConnectedKey(selected.address())));
        if (bondFromAdvertisement && !wasMeasuring && connectedRssi.checkingOriginalBond()) {
            app.note("银河钥匙断线恢复", "发现同名广播，尝试恢复原配对连接", false);
        }
        if (homeSuppressed) {
            hideQuickControlNotice();
            runtime.stopLocation();
            updateWakeLock(false, false, lastEvaluatedAt);
            updateScanNotice(runtime.arbiter.status());
            showStatus(runtime.arbiter.status());
            boolean liveLink = hasLiveKeyLink();
            boolean connActive = connectedRssi != null && connectedRssi.connected();
            long connPollMs = connectedRssi != null ? connectedRssi.currentPollIntervalMs() : -1L;
            long handshakeDelayMs = (connectedRssi != null && connectedRssi.measuring())
                    ? connectedRssi.remainingNonPassiveHandshakeDelayMs(lastEvaluatedAt) : -1L;
            long homeDelay = GalaxyKeyPowerSavePolicy.clampHomeConnectedRangingDelayMs(
                    GalaxyKeyPowerSavePolicy.HOME_TICK_INTERVAL_MS, true,
                    liveLink, connActive, connPollMs, handshakeDelayMs);
            scheduleEvaluation(now, homeDelay);
            return;
        }
        if (passiveStandby) {
            if (allPlansSuppressedAtPlace) {
                unbindOfficialKeyKeepAlive();
                hideQuickControlNotice();
            }
            runtime.cancelInFlightLocationOnly();
            pocket.update(false, lastEvaluatedAt);
            engine.clearPocketApproach();
            if (proximity.enabled(ControlDirection.UNLOCK)) engine.selectUnlockProfile(this::chooseUnlockProfile);
            engine.selectLockProfile(chooseLockProfile(evalLocalNow));
            updateWakeLock(false, false, lastEvaluatedAt);
            if (!placeSuppressionNote.isEmpty() && allPlansSuppressedAtPlace) {
                updateScanNotice(placeSuppressionNote);
            }
            showStatus(BluetoothKeyDisplay.distanceStatus(engine, lastEvaluatedAt, lock, unlock, placeSuppressionNote));
            scheduleEvaluation(now, GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS);
            return;
        }
        if (proximity.enabled(ControlDirection.UNLOCK)) engine.selectUnlockProfile(this::chooseUnlockProfile);
        engine.selectLockProfile(chooseLockProfile(now.toLocalDateTime()));
        var pocketChoice = currentPocketChoice();
        engine.selectPocketPlan(pocketChoice);
        if (!screenOn && pocketChoice != null && pocketChoice.pocketUnlock()
                && engine.isPocketSuppressed() && sampleFresh(lastEvaluatedAt)) {
            FeedbackDiagnosticProbes.recordBleLifecycle(
                    app, "GALAXY_KEY", session, FeedbackDiagnosticProbes.MARKER_POCKET_SUPPRESSED,
                    "rssi=" + engine.lastRssi() + "dBm");
        }
        boolean watch = shouldWatchPocket(pocketChoice, lastEvaluatedAt);
        pocket.update(watch, lastEvaluatedAt);
        if (watch) engine.updatePocketCover(pocket.coveredSince());
        else engine.clearPocketApproach();
        long nowWall = System.currentTimeMillis();
        if (app.voiceListenerConnected()
                && app.galaxyKeyNotifications.identifies(selected.address(), nowWall)
                && app.galaxyKeyNotifications.isExplicitlyUnlocked()) {
            long noticePostedAt = app.galaxyKeyNotifications.postedAt();
            if (!GalaxyKeyLockDeliveryPolicy.isStaleNotification(noticePostedAt, nowWall)
                    && (engine.lastConfirmedLockedWallMs() <= 0L
                            || noticePostedAt > engine.lastConfirmedLockedWallMs())) {
                engine.onFreshUnlockedObserved();
            }
        }
        if (cardState == GalaxyProximity.SignatureState.MATCHED) {
            var snapshot = observeCurrentWidgetSnapshot(nowWall);
            if (snapshot.state() == KeyLockRefreshCoordinator.LockState.LOCKED) runtime.arbiter.observeLocked(snapshot.observedWallMs());
            if (runtime.arbiter.home() && pendingLockRetry == null) {
                requestEvaluation();
                return;
            }
        }
        boolean needRelockCheck = unlock && engine.unlockedThisVisit()
                && engine.activePolicy(ControlDirection.UNLOCK).visit() == GalaxyProximityPolicy.Visit.NEAR
                && lastUnlockDispatchedWallMs > 0L;
        boolean needPocketDepartureCheck = engine.pocketUnlockDispatchWall() > 0L;
        if (pendingLockRetry != null || needRelockCheck || needPocketDepartureCheck) {
            GalaxyKeyLockDeliveryPolicy.LockEvidence lockEvidence = readLockEvidence(nowWall, lastEvaluatedAt,
                    cardState == GalaxyProximity.SignatureState.MATCHED);
            if (needPocketDepartureCheck) engine.updatePocketDepartureEvidence(lockEvidence, nowWall);
            if (pendingLockRetry != null) {
                evaluatePendingLockRetry(pendingLockRetry, lockEvidence, cardState);
                if (!proximity.current(session)) return;
            }
            if (needRelockCheck && lockEvidence.known() && lockEvidence.locked()) {
                engine.tryRelockRecovery(true, lockEvidence.observedWallMs(), lastUnlockDispatchedWallMs,
                        nowWall, lastEvaluatedAt);
            }
        }
        GalaxyProximityPolicy.Proposal proposal = engine.nextProposal(lastEvaluatedAt);
        if ((app.washMode.blocked() || runtime.arbiter.blockUnlock()) && proposal != null && proposal.direction() == ControlDirection.UNLOCK) proposal = null;
        proposal = runtime.filterProposalForInCabinAudio(proposal, runtime::clearKeyDisconnect);
        GalaxyProximityPolicy.Proposal previous = engine.observed();
        String cancelled = engine.observeProposal(proposal, lastEvaluatedAt);
        if (previous != null && !cancelled.isEmpty()) {
            app.note(actionLabel(previous.direction()) + "未发出", cancelled, true);
        }
        if (proposal == null) {
            if (engine.observed() == null) refreshCoordinator.clearProposalOnly();
            if (!runtime.cabin.saving() && !app.washMode.blocked() && !runtime.arbiter.blockUnlock()) {
                maybePreRefreshUnlockCard(unlock, cardState, lastEvaluatedAt);
            }
            evaluateDepartureAssist(lastEvaluatedAt, lock, cardState);
            if (!proximity.current(session)) return;
            if (runtime.hasKeyDisconnect()) {
                showStatus(runtime.pendingDepartureStatus());
            } else if (runtime.cabin.saving()) {
                showStatus(runtime.cabin.status());
            } else if (lock && runtime.suppressesAutoLockForInCabinAudio()) {
                showStatus(ProximityMonitorRuntime.CAR_AUDIO_IN_CABIN_STATUS);
            } else if (lock && runtime.hasPendingCarAudioDeparture()) {
                showStatus(runtime.pendingDepartureStatus());
            } else {
                showStatus(BluetoothKeyDisplay.distanceStatus(engine, lastEvaluatedAt, lock, unlock));
            }
        } else if (cardState == GalaxyProximity.SignatureState.LOADING
                && !(proposal.direction() == ControlDirection.UNLOCK
                        && (app.actions.canDirectUnlockViaNotification(selected)
                                || confirmedSignatureThisBinding))) {
            waitFor(proposal.direction(), proposal.reconnectedReturn() ? "已确认靠近，等待官方锁态" : "等待官方卡片同步车况");
            engine.markWaitingForLockReadback();
        } else if (!proximity.enabled(proposal.direction())
                || !GalaxyCapabilityPack.INSTANCE.supportsProximity(CarAction.LOCK, proposal.direction())) {
            engine.recordUnlockEnd(proposal, "解锁动作已关闭或当前车控入口不可用");
            engine.consumeProposal(proposal);
        } else {
            evaluateProposal(proposal, cardState);
        }
        if (proximity.current(session)) {
            updateQuickControlNotice(unlock, lock, cardState);
            if (proposal != null || refreshCoordinator.inFlight() || pendingLockRetry != null) runtime.cabin.interrupt();
            boolean activeRanging = recoveringCabin || sampleFresh(lastEvaluatedAt) || connectedRssi.measuring()
                    || keyAcl.recentlyConnected(lastEvaluatedAt)
                    || runtime.carAudioConnected() || runtime.hasPendingCarAudioDeparture();
            updateWakeLock(activeRanging && !awayIdle,
                    proposal != null || refreshCoordinator.inFlight()
                            || runtime.hasPendingCarAudioDeparture(),
                    lastEvaluatedAt);
            boolean awayBackedOff = awayIdle || interactiveAwayIdle;
            long delay = runtime.hasPendingCarAudioDeparture()
                    ? Math.min(TICK_MS, 500L)
                    : GalaxyKeyPowerSavePolicy.tickIntervalMs(activeRanging, awayBackedOff, false, connectedDwell);
            if ((weakReturn || priorityInterval > 0) && activeRanging) {
                delay = Math.min(delay, connectedRssi.currentPollIntervalMs());
            }
            if (activeRanging) delay = connectedRssi.nextPollDelay(lastEvaluatedAt, delay);
            delay = runtime.cabin.tickDelay(lastEvaluatedAt, delay, connectedRssi.measuring());
            if (!runtime.cabin.saving() && !sampleFresh(lastEvaluatedAt)
                    && nextWaitingLinkCheckAt > lastEvaluatedAt
                    && (!awayBackedOff || waitingLinkImmediateRecheck)) {
                delay = Math.min(delay, Math.max(1L, nextWaitingLinkCheckAt - lastEvaluatedAt));
            }
            if (discoveryBoostActive) {
                delay = Math.min(delay, Math.max(1L, discoveryBoost.boostUntilMs() - lastEvaluatedAt));
            }
            if (scanNeedsStart(desiredFast, homeSuppressed, lowPowerScan, reconnectName)) {
                scanNow = SystemClock.elapsedRealtime();
                delay = Math.min(delay, Math.max(1L, nextScanStartAt(scanNow) - scanNow));
            }
            scheduleEvaluation(now, delay);
        }
    }

    private void checkConnectedKey(boolean unlock, boolean bondProbeAllowed, boolean nameDiscoveryAllowed) {
        String discoveredNamed = nameDiscoveryAllowed ? reconnectDiscovery.candidate(lastEvaluatedAt) : "";
        GalaxyProximity.AddressCheck check = proximity.checkConnectedAddress(selected, lastEvaluatedAt,
                hasNotificationRoute(LocalDateTime.now()), discoveredNamed);
        if (selected != proximity.binding()) {
            selectRangingTarget(proximity.binding(), unlock);
            syncSettings();
        }
        waitingLink = check.detail();
        waitingForOfficialLink = check.waitingForOfficial();
        waitingLinkImmediateRecheck = check.checkingName() || !discoveredNamed.isEmpty();
        nextWaitingLinkCheckAt = lastEvaluatedAt
                + (waitingLinkImmediateRecheck ? KeyAddressObservation.RECHECK_MS : 5_000L);
        if (!connectedRssi.checkingOriginalBond()) {
            engine.observeBoundLink(keyAcl.observeGatt(check.boundLink(), lastEvaluatedAt), lastEvaluatedAt);
        } else if (bondFromAdvertisement) {
            // A GATT connection to the original address still needs the system's encryption confirmation.
            return;
        } else if (check.candidateForBondCheck().isEmpty() && check.boundLink() != GattState.PRESENT) {
            connectedRssi.stop();
        }
        String candidate = check.candidateForBondCheck();
        bondFromAdvertisement = false;
        if ((bondProbeAllowed || nameDiscoveryAllowed) && check.boundLink() == GattState.ABSENT) {
            String named = reconnectDiscovery.candidate(lastEvaluatedAt);
            if (!named.isEmpty() && bondProbeAllowed
                    && (candidate.isEmpty() || candidate.equals(named))
                    && proximity.hasSystemBond(selected.address())) {
                candidate = named;
                bondFromAdvertisement = true;
                waitingLink = "发现同名广播，正在核对原配对连接";
            } else if (!named.isEmpty() && candidate.isEmpty() && check.waitingForOfficial()) {
                waitingLink = "发现本车广播，等待官方钥匙连接";
            }
        }
        connectedRssi.observeRotationCandidate(candidate, !candidate.isEmpty() && candidate.equals(discoveredNamed));
    }

    private void clearNamedReconnect() {
        reconnectDiscovery.clear();
        if (bondFromAdvertisement) {
            bondFromAdvertisement = false;
            connectedRssi.stop();
            connectedRssi.observeRotationCandidate("", false);
            nextWaitingLinkCheckAt = 0;
        }
    }

    private void evaluateProposal(GalaxyProximityPolicy.Proposal proposal, GalaxyProximity.SignatureState cardState) {
        if (hasNotificationRoute(LocalDateTime.now()) || app.voiceListenerConnected()) {
            MiHomeNotificationListener.recoverIfNeeded(app);
        }
        ControlDirection direction = proposal.direction();
        GalaxyProximityPolicy policy = engine.activePolicy(direction);
        if (direction == ControlDirection.UNLOCK && engine.blocksUnlockProposal(proposal)) {
            refreshCoordinator.resetAll();
            engine.consumeProposal(proposal);
            if (engine.officialWakeChosen()) {
                app.note("靠近自动解锁已交给官方钥匙", "本轮已唤醒官方钥匙，请等待官方自动解锁或核对实车", false);
                showStatus("本轮已唤醒官方钥匙，等待实车或下次远离");
            } else {
                showStatus("本轮已派发解锁，等待确认离开");
            }
            return;
        }
        if (direction == ControlDirection.LOCK ? !canDispatchLock()
                : proposal.pocketUnlock() ? !pocketUnlockRangeValid()
                : !canDispatchUnlock(policy.sensitivity(), LocalDateTime.now())) {
            refreshCoordinator.resetAll();
            engine.recordUnlockEnd(proposal, "当前地点、时段或距离方案已变化");
            engine.consumeProposal(proposal);
            app.note(actionLabel(direction) + "未点按", "当前地点、时段或距离方案已变化", false);
            return;
        }
        if (!hasLiveKeyLink() && !(direction == ControlDirection.LOCK && canDispatchDisconnectedLock())) {
            waitFor(direction, "等待系统复核已绑定车机的蓝牙连接");
            return;
        }
        long wall = System.currentTimeMillis();
        boolean switchStateCheck = app.actions.confirmations.switchStateCheckEnabled();
        boolean directNotifUnlock = direction == ControlDirection.UNLOCK
                && app.actions.canDirectUnlockViaNotification(selected);
        ProximityMonitorRuntime.WidgetSnapshot snapshot = observeCurrentWidgetSnapshot(wall);
        boolean rawNotifUnlocked = app.voiceListenerConnected()
                && app.galaxyKeyNotifications.identifies(selected.address(), wall)
                && app.galaxyKeyNotifications.isExplicitlyUnlocked();
        boolean notifExplicitlyUnlocked = rawNotifUnlocked
                && (switchStateCheck || !engine.isInferredLocked());
        boolean currentWidgetLocked = snapshot.state() == KeyLockRefreshCoordinator.LockState.LOCKED
                || refreshCoordinator.preRefreshLockState() == KeyLockRefreshCoordinator.LockState.LOCKED;
        boolean immediateUnlock = !directNotifUnlock
                && GalaxyKeyLockDeliveryPolicy.allowImmediateUnlockWithoutStateCheck(
                        switchStateCheck, direction, false,
                        currentWidgetLocked, engine.isInferredLocked(),
                        refreshCoordinator.freshUnlockedDuringApproach(wall) || notifExplicitlyUnlocked);
        if (!directNotifUnlock && !immediateUnlock
                && refreshCoordinator.shouldWaitWhileRefreshing(proposal, lastEvaluatedAt)) {
            waitFor(direction, "正在主动刷新官方卡片车况");
            engine.markWaitingForLockReadback();
            return;
        }
        boolean allowStale = !directNotifUnlock
                && (immediateUnlock || refreshCoordinator.canFallbackAfterRefresh(proposal, lastEvaluatedAt));
        boolean widgetStaleAllowed = allowStale && refreshCoordinator.canFallbackToStaleState(
                direction, true,
                notifExplicitlyUnlocked, engine.isInferredLocked(), wall);
        boolean allowInferredStaleUnlock = widgetStaleAllowed && engine.isInferredLocked();
        var choice = direction == ControlDirection.LOCK ? engine.lockProfile()
                : proposal.pocketUnlock() ? currentPocketChoice() : policy.sensitivity();
        boolean preferNotification = choice != null && choice.preferNotification()
                && !proposal.approachFallback() && !proposal.pocketResume();
        ActionRouter.ProximityLockCheck check = app.actions.checkGalaxyProximityLock(
                selected, direction, preferNotification, widgetStaleAllowed, allowInferredStaleUnlock);
        if (!directNotifUnlock && check.needsRefresh() && refreshCoordinator.rejectedExpiredFallback(
                proposal, lastEvaluatedAt, wall, app.widgets.cachedLockObservedAt(wall))) {
            engine.recordExpiredLockState();
        }
        if (!directNotifUnlock && direction == ControlDirection.UNLOCK
                && (refreshCoordinator.freshUnlockedDuringApproach(wall) || notifExplicitlyUnlocked)) {
            refreshCoordinator.resetAll();
            engine.recordUnlockEnd(proposal, "本次接近期间官方车况已显示解锁");
            engine.consumeProposal(proposal);
            app.note("靠近自动解锁已跳过", "官方车况已明确显示车辆处于解锁状态", false);
            return;
        }
        boolean needsLockReading = false;
        boolean strictReadbackMissing = false;
        boolean cardMatched = cardState == GalaxyProximity.SignatureState.MATCHED;
        if (!directNotifUnlock && (proposal.pocketUnlock() || proposal.pocketResume() || proposal.lateConnection())) {
            var evidence = readLockEvidence(wall, lastEvaluatedAt, cardMatched);
            long minimum = proposal.minimumLockObservedAt(wall, lastEvaluatedAt);
            boolean conflict = evidence.conflict();
            boolean genuineUnlocked = evidence.known() && !evidence.locked()
                    && (!allowInferredStaleUnlock
                            && (evidence.observedWallMs() >= minimum
                                    || (widgetStaleAllowed && evidence.observedWallMs() >= engine.currentApproachStartedWallMs())));
            if (conflict || genuineUnlocked) {
                String reason = conflict ? "官方车锁状态有冲突" : "官方车况显示车辆已解锁";
                refreshCoordinator.resetAll();
                engine.recordUnlockEnd(proposal, reason);
                engine.consumeProposal(proposal);
                app.note(proposal.lateConnection() ? "补解锁已取消" : "口袋靠近解锁已取消", reason, false);
                return;
            }
            strictReadbackMissing = !evidence.known() || evidence.observedWallMs() < minimum;
            needsLockReading = !widgetStaleAllowed && strictReadbackMissing;
        }
        if (!directNotifUnlock && (check.needsRefresh() || needsLockReading)) {
            if (direction == ControlDirection.UNLOCK && allowStale) {
                waitFor(direction, refreshCoordinator.inFlight() ? "正在主动刷新官方卡片车况" : check.reason());
                engine.markWaitingForLockReadback();
                return;
            }
            triggerProposalRefresh(proposal, snapshot);
            waitFor(direction, proposal.reconnectedReturn() ? "已确认靠近，等待官方锁态" : "等待官方卡片同步有效车况");
            engine.markWaitingForLockReadback();
            return;
        }
        boolean usedStaleUnlockFallback = !directNotifUnlock && direction == ControlDirection.UNLOCK
                && widgetStaleAllowed
                && ((check.notice() == null && check.widget() != null
                        && app.widgets.freshLockObservedAt(app.widgets.primary(), System.currentTimeMillis()) <= 0L)
                || strictReadbackMissing
                || allowInferredStaleUnlock);
        long preDispatchWallMs = System.currentTimeMillis();
        int departureDbm = proposal.pocketDeparture() ? engine.pocketDepartureDbm() : Integer.MAX_VALUE;
        ActionRouter.DispatchResult result = !check.ready()
                ? new ActionRouter.DispatchResult("blocked", check.reason())
                : app.actions.executeGalaxyProximityLock(selected, direction, preferNotification,
                        () -> hasLiveKeyLink() || (direction == ControlDirection.LOCK && canDispatchDisconnectedLock()),
                        () -> !app.washMode.active() && !automationBlockedByEnvironment()
                                && !(direction == ControlDirection.LOCK && runtime.suppressesAutoLockForInCabinAudio())
                                && !runtime.arbiter.home() && (direction == ControlDirection.LOCK || !app.washMode.blocked() && !runtime.arbiter.blockUnlock())
                                && supplementalDispatchEvidence(proposal, widgetStaleAllowed, directNotifUnlock,
                                        allowInferredStaleUnlock, notifExplicitlyUnlocked)
                                && engine.isProposalValid(direction, proximity.revision(),
                                lastEvaluatedAt, proposal, LocalDateTime.now())
                         && (direction == ControlDirection.LOCK ? canDispatchLock() : engine.unlockSelectionRevision()
                                == proximity.unlockProfiles().selectionRevision()
                                 && (proposal.pocketUnlock() ? pocketUnlockRangeValid() : canDispatchUnlock(policy.sensitivity(), LocalDateTime.now()))),
                        widgetStaleAllowed, allowInferredStaleUnlock);
        refreshCoordinator.resetAll();
        engine.recordDispatch(direction, result.state());
        long postDispatchElapsedMs = SystemClock.elapsedRealtime();
        boolean delivered = "dispatched".equals(result.state());
        if (delivered && usedStaleUnlockFallback) {
            engine.recordStaleUnlockFallback(proposal);
            if (immediateUnlock) {
                app.note("免状态确认已直发解锁", "已关闭开关状态确认，按"
                        + (allowInferredStaleUnlock ? "离车推算闭锁" : "卡片当前「已锁」") + "状态即刻点按解锁", false);
            } else {
                app.note("刷新超时已降级解锁", "官方卡片刷新较慢，已按"
                        + (allowInferredStaleUnlock ? "离车推算闭锁" : "刷新前「已锁」") + "状态点按解锁", false);
            }
        }
        if (delivered && proposal.pocketUnlock()) {
            engine.markPocketUnlocked(proposal, postDispatchElapsedMs, preDispatchWallMs, false);
            pocket.reset();
        } else {
            engine.consumeProposal(proposal);
        }
        long noticePostedAt = app.actions.consumeLastNotificationLockPostedAt();
        if (direction == ControlDirection.LOCK && (delivered || "satisfied".equals(result.state()))) {
            boolean hadCarAudioDeparture = runtime.hasPendingCarAudioDeparture() || runtime.carAudioConnected();
            runtime.clearCarAudioDeparture();
            if (engine.recordAutoLockOutcome(delivered, hadCarAudioDeparture, postDispatchElapsedMs)) {
                runtime.arbiter.lockResult("satisfied".equals(result.state()), System.currentTimeMillis(), SystemClock.elapsedRealtime());
            }
        }
        if (delivered) {
            if (direction == ControlDirection.UNLOCK) {
                lastUnlockDispatchedWallMs = System.currentTimeMillis();
                if (!proposal.pocketUnlock()) engine.markUnlocked();
                engine.onUnlockCompleted();
                cancelLockRetry();
            } else if (direction == ControlDirection.LOCK && noticePostedAt >= 0L) {
                long nowWall = System.currentTimeMillis();
                boolean stale = GalaxyKeyLockDeliveryPolicy.isStaleNotification(noticePostedAt, nowWall);
                GalaxyKeyLockDeliveryPolicy.LockEvidence evidence = readLockEvidence(nowWall, postDispatchElapsedMs, cardMatched);
                boolean lockedAfter = evidence.known() && evidence.locked() && evidence.observedWallMs() > preDispatchWallMs;
                if (!evidence.conflict() && GalaxyKeyLockDeliveryPolicy.shouldScheduleRetry(direction, true, stale,
                        proximity.enabled(ControlDirection.LOCK), lockedAfter)) {
                    pendingLockRetry = new GalaxyKeyLockDeliveryPolicy.PendingRetry(
                            postDispatchElapsedMs, preDispatchWallMs, app.actions.nonProximityDispatchSeq(), departureDbm);
                    pendingLockRetryPlan = choice;
                    engine.beginDepartureFarRun();
                }
            }
        } else if (direction == ControlDirection.UNLOCK) {
            engine.recordUnlockEnd(proposal, result.note());
            cancelLockRetry();
        }
        boolean quietDuplicateSatisfied = direction == ControlDirection.LOCK
                && "satisfied".equals(result.state())
                && engine.consumeDuplicateSatisfiedLockLog();
        finishDispatchOutcome(proposal.lateConnection() ? "到车补解锁" : actionLabel(direction),
                result, quietDuplicateSatisfied);
    }

    private void maybePreRefreshUnlockCard(boolean unlock, GalaxyProximity.SignatureState cardState, long nowElapsedMs) {
        var choice = chooseUnlockProfile();
        boolean approaching = engine.shouldPreRefreshForUnlock(nowElapsedMs);
        boolean signatureReady = cardState == GalaxyProximity.SignatureState.MATCHED
                || (cardState == GalaxyProximity.SignatureState.LOADING && confirmedSignatureThisBinding);
        if (!GalaxyKeyLockDeliveryPolicy.canStartPreRefresh(
                unlock, engine.unlockPathChosenThisApproach(),
                signatureReady && !app.actions.canDirectUnlockViaNotification(selected),
                app.actions.controlPause() == ActionRouter.ControlPause.NONE,
                approaching, refreshCoordinator.inFlight(),
                refreshCoordinator.lastPreRefreshStartedAtMs(), nowElapsedMs)) {
            return;
        }
        ActionRouter.ProximityLockCheck check = app.actions.checkGalaxyProximityLock(
                selected, ControlDirection.UNLOCK, prefersNotification(choice), false);
        if (!check.needsRefresh()) return;
        long nowWall = System.currentTimeMillis();
        ProximityMonitorRuntime.WidgetSnapshot snapshot = observeCurrentWidgetSnapshot(nowWall);
        boolean currentLocked = snapshot.state() == KeyLockRefreshCoordinator.LockState.LOCKED
                || refreshCoordinator.preRefreshLockState() == KeyLockRefreshCoordinator.LockState.LOCKED;
        if (GalaxyKeyLockDeliveryPolicy.allowImmediateUnlockWithoutStateCheck(
                app.actions.confirmations.switchStateCheckEnabled(), ControlDirection.UNLOCK, false,
                currentLocked, engine.isInferredLocked(), refreshCoordinator.freshUnlockedDuringApproach(nowWall))) {
            return;
        }
        long token = refreshCoordinator.startPreRefresh(
                nowElapsedMs, engine.currentApproachStartedWallMs(), snapshot.state(), snapshot.observedWallMs());
        app.actions.refresh((state, note) -> {
            lastWidgetLockReadAtMs = 0L;
            var latest = observeCurrentWidgetSnapshot(System.currentTimeMillis());
            refreshCoordinator.complete(token, ProximityMonitorRuntime.refreshSatisfiedUnlockReadback(
                    state, latest.state(), latest.observedWallMs(), engine.currentApproachStartedWallMs()));
            if (proximity != null && proximity.current(session)) requestEvaluation();
        });
    }

    private void triggerProposalRefresh(GalaxyProximityPolicy.Proposal proposal, ProximityMonitorRuntime.WidgetSnapshot snapshot) {
        long token = refreshCoordinator.startOrAdoptProposalRefresh(
                proposal, lastEvaluatedAt, engine.currentApproachStartedWallMs(),
                snapshot.state(), snapshot.observedWallMs());
        if (token == 0L) return;
        app.actions.refresh((state, note) -> {
            lastWidgetLockReadAtMs = 0L;
            boolean satisfied = "refreshed".equals(state);
            if (satisfied) {
                var latest = observeCurrentWidgetSnapshot(System.currentTimeMillis());
                if (proposal.direction() == ControlDirection.UNLOCK) {
                    satisfied = ProximityMonitorRuntime.refreshSatisfiedUnlockReadback(
                            state, latest.state(), latest.observedWallMs(), engine.currentApproachStartedWallMs());
                } else if (proposal.direction() == ControlDirection.LOCK
                        && latest.state() == KeyLockRefreshCoordinator.LockState.LOCKED
                        && engine.observed() == null
                        && !runtime.hasPendingCarAudioDeparture()
                        && !runtime.carAudioConnected()) {
                    engine.onConfirmedWidgetAlreadyLocked(SystemClock.elapsedRealtime());
                }
            }
            refreshCoordinator.complete(token, satisfied);
            if (proximity != null && proximity.current(session)) requestEvaluation();
        });
    }

    private void maybeArmDisconnectLockGrace(long now) {
        if (app.washMode.active()) return;
        if (proximity == null || !proximity.enabled(ControlDirection.LOCK) || !app.isArmed()
                || runtime.suppressesAutoLockForInCabinAudio()) return;
        if (ProximityMonitorRuntime.isVehicleDriving(app.widgets, System.currentTimeMillis(), false)) {
            return;
        }
        var lockPlan = chooseLockProfile(LocalDateTime.now());
        runtime.armKeyDisconnect(app, engine, lockPlan, now);
    }

    private void evaluateDepartureAssist(long now, boolean lockEnabled,
                                                 GalaxyProximity.SignatureState cardState) {
        PowerOffDepartureGuard guard = runtime.departure();
        if (guard == null) return;
        switch (runtime.evaluateDeparture(app, engine, now)) {
            case NONE, WAIT_FOR_GRACE, WAIT_WALK_AWAY, DEFERRED_DOOR_AJAR, ABANDON -> { return; }
            case HANDOFF_TO_BLE_NEAR -> {
                app.note("离车保护", "检测到银河钥匙仍在近场，交由近距远离测距接管上锁", false);
            }
            case TRIGGER_DEPARTURE_LOCK -> {
                var lockPlan = chooseLockProfile(LocalDateTime.now());
                if (!lockEnabled || lockPlan == null || !Objects.equals(lockPlan, guard.plan)
                        || (guard.gatt() && !keyAcl.disconnected()) || proximity == null || !proximity.current(session)
                        || proximity.unlockProfiles().pausedByPlug(lockPlan)
                        || cardState == GalaxyProximity.SignatureState.CHANGED
                        || proximity.hasConflictingVehicle(selected, false)
                        || ProximityMonitorRuntime.isVehicleDriving(app.widgets, System.currentTimeMillis(), false)) {
                    runtime.clearCarAudioDeparture();
                    return;
                }
                if (cardState != GalaxyProximity.SignatureState.MATCHED
                        || app.actions.controlPause() != ActionRouter.ControlPause.NONE
                        || runtime.carAudioRefreshInFlight()) {
                    return;
                }
                boolean preferNotification = lockPlan.preferNotification();
                ActionRouter.ProximityLockCheck check = app.actions.checkGalaxyProximityLock(
                        selected, ControlDirection.LOCK, preferNotification);
                if (check.needsRefresh()) {
                    if (runtime.canStartCarAudioRefresh()) {
                        runtime.beginCarAudioRefresh();
                        app.actions.refresh((state, note) -> {
                            if (runtime.departure() != guard) return;
                            runtime.finishCarAudioRefresh();
                            lastWidgetLockReadAtMs = 0L;
                            if (proximity != null && proximity.current(session)) requestEvaluation();
                        });
                    }
                    return;
                }
                if (!check.ready()) {
                    runtime.clearCarAudioDeparture();
                    finishDispatchOutcome(guard.gatt() ? "离车断连上锁" : "车机蓝牙断连自动上锁",
                            new ActionRouter.DispatchResult("blocked", check.reason()));
                    return;
                }
                long expectedManualSeq = app.actions.nonProximityDispatchSeq();
                ActionRouter.DispatchResult result = app.actions.executeGalaxyProximityLock(
                        selected,
                        ControlDirection.LOCK,
                        preferNotification,
                        () -> proximity != null && proximity.running()
                                && proximity.matchesAuthorizedCard(selected)
                                && !proximity.hasConflictingVehicle(selected, false),
                        () -> runtime.canDispatchDeparture(app, guard)
                                && (!guard.gatt() || keyAcl.disconnected())
                                && !ProximityMonitorRuntime.isVehicleDriving(app.widgets, System.currentTimeMillis(), false)
                                && !app.washMode.active() && !automationBlockedByEnvironment()
                                && !runtime.arbiter.home()
                                && !runtime.suppressesAutoLockForInCabinAudio()
                                && !proximity.unlockProfiles().pausedByPlug(lockPlan)
                                && expectedManualSeq == app.actions.nonProximityDispatchSeq());
                if ("waiting".equals(result.state())) return;
                runtime.finishDepartureDispatch(guard, result.state());
                app.actions.consumeLastNotificationLockPostedAt();
                if ("dispatched".equals(result.state()) || "satisfied".equals(result.state())) {
                    engine.suppressPocketVisit(SystemClock.elapsedRealtime());
                    runtime.arbiter.lockResult("satisfied".equals(result.state()),
                            System.currentTimeMillis(), SystemClock.elapsedRealtime());
                    engine.onLocalLockTriggered();
                }
                finishDispatchOutcome(guard.gatt() ? "离车断连上锁" : "车机蓝牙断连自动上锁", result);
            }
        }
    }

    private void updateWakeLock(boolean activeRanging, boolean waiting, long now) {
        runtime.updateWakeLock(activeRanging || waiting, now);
    }

    private void releaseWakeLock() {
        runtime.releaseWakeLock();
    }

    private boolean supplementalDispatchEvidence(GalaxyProximityPolicy.Proposal proposal, boolean allowStale,
                                                 boolean directNotifUnlock, boolean allowInferredStaleUnlock,
                                                 boolean notifExplicitlyUnlocked) {
        if (!proposal.pocketUnlock() && !proposal.pocketResume() && !proposal.pocketDeparture()
                && !proposal.lateConnection()) return true;
        long now = SystemClock.elapsedRealtime();
        long wall = System.currentTimeMillis();
        GalaxyProximity.SignatureState state = signatureState();
        boolean validSignature = state == GalaxyProximity.SignatureState.MATCHED
                || (state == GalaxyProximity.SignatureState.LOADING
                        && (directNotifUnlock || confirmedSignatureThisBinding));
        if (app.actions.nonProximityDispatchSeq() != pocketManualSequence || !validSignature) return false;
        if (ProximityMonitorRuntime.isVehicleDriving(app.widgets, wall, false)) return false;
        if (proposal.reconnectedReturn() && !verifiedReturnPeer()) return false;
        boolean cardMatched = state == GalaxyProximity.SignatureState.MATCHED;
        var evidence = readLockEvidence(wall, now, cardMatched);
        if (directNotifUnlock) {
            return (proposal.lateConnection() || proposal.pocketResume())
                    ? sampleSource == SampleSource.CONNECTION
                    : proposal.pocketDeparture()
                            ? GalaxyKeyLockDeliveryPolicy.confirmsUnlockedAfter(evidence, engine.pocketUnlockDispatchWall(), wall)
                            : pocketUnlockRangeValid();
        }
        if (proposal.pocketDeparture()) {
            return GalaxyKeyLockDeliveryPolicy.confirmsUnlockedAfter(evidence, engine.pocketUnlockDispatchWall(), wall);
        }
        if (evidence.conflict() || notifExplicitlyUnlocked || refreshCoordinator.freshUnlockedDuringApproach(wall)) {
            return false;
        }
        if (!allowInferredStaleUnlock && evidence.known() && !evidence.locked()) return false;
        if (allowStale && proposal.direction() == ControlDirection.UNLOCK) {
            var cached = app.widgets.checkGalaxyPhoneLock(wall, ControlDirection.UNLOCK, allowInferredStaleUnlock);
            boolean recentlyLocked = allowInferredStaleUnlock
                    || (evidence.known() && evidence.locked()
                            && KeyLockRefreshCoordinator.canFallbackToStaleState(
                                    ControlDirection.UNLOCK, true, wall, evidence.observedWallMs()))
                    || (cached.target() != null && (cached.target().direction() == ControlDirection.UNLOCK
                            || allowInferredStaleUnlock));
            if (!recentlyLocked) return false;
            return (proposal.lateConnection() || proposal.pocketResume())
                    ? sampleSource == SampleSource.CONNECTION
                    : pocketUnlockRangeValid();
        }
        boolean confirmedLocked = evidence.known() && evidence.locked();
        if (proposal.lateConnection() || proposal.pocketResume()) {
            return sampleSource == SampleSource.CONNECTION && confirmedLocked
                    && evidence.observedWallMs() >= proposal.minimumLockObservedAt(wall, now);
        }
        return pocketUnlockRangeValid() && confirmedLocked;
    }

    private ProximityMonitorRuntime.WidgetSnapshot observeCurrentWidgetSnapshot(long nowWall) {
        if (app.widgets == null || signatureState() == GalaxyProximity.SignatureState.CHANGED) {
            return ProximityMonitorRuntime.WidgetSnapshot.UNKNOWN;
        }
        KeyLockRefreshCoordinator.LockState freshState = KeyLockRefreshCoordinator.LockState.UNKNOWN;
        long freshAt = 0L;
        if (signatureState() == GalaxyProximity.SignatureState.MATCHED) {
            GalaxyWidgets.PhoneLockCheck check = app.widgets.checkGalaxyPhoneLock(nowWall, null, false);
            if (check.target() != null && check.observedAtWallMs() > 0L) {
                freshState = check.target().direction() == ControlDirection.UNLOCK
                        ? KeyLockRefreshCoordinator.LockState.LOCKED
                        : KeyLockRefreshCoordinator.LockState.UNLOCKED;
                freshAt = check.observedAtWallMs();
            }
        }
        GalaxyWidgets.PhoneLockCheck cachedLocked = app.widgets.checkGalaxyPhoneLock(nowWall, ControlDirection.UNLOCK, false);
        boolean hasCachedLocked = cachedLocked.target() != null
                && cachedLocked.target().direction() == ControlDirection.UNLOCK
                && cachedLocked.observedAtWallMs() > 0L;
        return ProximityMonitorRuntime.reconcileWidgetLock(
                refreshCoordinator, engine, freshState, freshAt, app.widgets.liveLockEventAt(),
                hasCachedLocked, cachedLocked.observedAtWallMs());
    }



    private boolean verifiedReturnPeer() {
        return connectedRssi.recoveredOriginalBond() || proximity.verifiedReturnPeer(selected, SystemClock.elapsedRealtime());
    }

    private void finishDispatchOutcome(String title, ActionRouter.DispatchResult result) {
        finishDispatchOutcome(title, result, false);
    }

    private void finishDispatchOutcome(String title, ActionRouter.DispatchResult result, boolean quietLog) {
        String note = switch (result.state()) {
            case "dispatched" -> result.note();
            case "blocked" -> "未点按 · " + result.note();
            default -> result.note();
        };
        if (!quietLog) {
            app.note(title, note, "blocked".equals(result.state()) || "unknown".equals(result.state()));
        }
        showStatus(note);
        if ("unknown".equals(result.state())) stopWithReason("点按结果未知，请核对实车后重新开始监测", true);
    }

    private GalaxyKeyLockDeliveryPolicy.LockEvidence readLockEvidence(long nowWallMs, long nowElapsedMs,
                                                                      boolean cardMatched) {
        if (cardMatched && app.widgets != null) {
            long currentRevision = app.widgets.primaryRevision();
            if (currentRevision != lastWidgetLockRevision || lastWidgetLockReadAtMs <= 0L
                    || nowElapsedMs - lastWidgetLockReadAtMs >= 5_000L) {
                lastWidgetLockReadAtMs = nowElapsedMs;
                lastWidgetLockRevision = currentRevision;
                GalaxyWidgets.PhoneLockCheck check = app.widgets.checkGalaxyPhoneLock(nowWallMs);
                if (check.target() != null && check.observedAtWallMs() > 0L) {
                    cachedWidgetDirection = check.target().direction();
                    cachedWidgetObservedWallMs = check.observedAtWallMs();
                } else {
                    cachedWidgetDirection = null;
                    cachedWidgetObservedWallMs = 0L;
                }
            }
        } else {
            lastWidgetLockReadAtMs = 0L;
        }
        boolean widgetValid = cardMatched && cachedWidgetDirection != null
                && cachedWidgetObservedWallMs > 0L
                && nowWallMs >= cachedWidgetObservedWallMs
                && (nowWallMs - cachedWidgetObservedWallMs) <= GalaxyKeyLockDeliveryPolicy.MAX_CONFIRMED_LOCK_AGE_MS;
        GalaxyKeyLockDeliveryPolicy.LockEvidence widgetEvidence = widgetValid
                ? new GalaxyKeyLockDeliveryPolicy.LockEvidence(
                        true, cachedWidgetDirection == ControlDirection.UNLOCK, cachedWidgetObservedWallMs)
                : GalaxyKeyLockDeliveryPolicy.LockEvidence.UNKNOWN;

        Boolean noticeLock = app.galaxyKeyNotifications.identifies(selected.address(), nowWallMs)
                ? app.galaxyKeyNotifications.explicitLockState() : null;
        long noticePostedAt = noticeLock != null ? app.galaxyKeyNotifications.postedAt() : 0L;
        GalaxyKeyLockDeliveryPolicy.LockEvidence noticeEvidence = noticeLock != null && noticePostedAt > 0L
                ? new GalaxyKeyLockDeliveryPolicy.LockEvidence(true, noticeLock, noticePostedAt)
                : GalaxyKeyLockDeliveryPolicy.LockEvidence.UNKNOWN;

        return GalaxyKeyLockDeliveryPolicy.resolveLockEvidence(noticeEvidence, widgetEvidence);
    }

    private void evaluatePendingLockRetry(GalaxyKeyLockDeliveryPolicy.PendingRetry retry,
                                           GalaxyKeyLockDeliveryPolicy.LockEvidence evidence,
                                          GalaxyProximity.SignatureState cardState) {
        long now = SystemClock.elapsedRealtime();
        long elapsed = now - retry.sentAtMs;
        if (elapsed > GalaxyKeyLockDeliveryPolicy.MAX_RETRY_WINDOW_MS || evidence.conflict()) {
            cancelLockRetry();
            return;
        }
        boolean lockedAfterLock = evidence.known() && evidence.locked() && evidence.observedWallMs() > retry.sentWallMs;
        boolean inFarBand = engine.activePolicy(ControlDirection.LOCK).signalBand() == GalaxyProximityPolicy.Band.FAR;
        boolean inSameDepartureRun = engine.inDepartureFarRun();
        boolean manualIntervened = app.actions.nonProximityDispatchSeq() != retry.manualDispatchSeq;
        boolean fresh = sampleFresh(now);
        int rawRssi = engine.lastRssi();
        int farDbm = Math.min(engine.farDbm(), retry.departureLimitDbm);
        if (GalaxyKeyLockDeliveryPolicy.shouldCancelRetry(
                fresh, rawRssi, farDbm, inFarBand, lockedAfterLock, manualIntervened) || !inSameDepartureRun) {
            cancelLockRetry();
            return;
        }
        if (engine.smoothedRssi(ControlDirection.LOCK) > retry.departureLimitDbm) {
            cancelLockRetry();
            return;
        }
        boolean enabled = canDispatchLock() && Objects.equals(engine.lockProfile(), pendingLockRetryPlan);
        boolean connected = hasLiveKeyLink();
        if (!enabled || !connected) {
            cancelLockRetry();
            return;
        }
        if (cardState != GalaxyProximity.SignatureState.MATCHED
                || app.actions.controlPause() != ActionRouter.ControlPause.NONE) return;
        boolean unlockedAfterLock = GalaxyKeyLockDeliveryPolicy.confirmsUnlockedAfter(
                evidence, retry.sentWallMs, System.currentTimeMillis());
        if (GalaxyKeyLockDeliveryPolicy.canRetryNow(
                false, enabled, connected, fresh, rawRssi, engine.smoothedRssi(ControlDirection.LOCK),
                farDbm, inFarBand, inSameDepartureRun, unlockedAfterLock, manualIntervened, elapsed)) {
            ActionRouter.DispatchResult result = app.actions.retryGalaxyProximityLock(selected, pendingLockRetryPlan.preferNotification(), () -> {
                if (app.washMode.active() || automationBlockedByEnvironment()
                        || !proximity.current(session) || !hasLiveKeyLink() || !canDispatchLock()
                        || !Objects.equals(engine.lockProfile(), pendingLockRetryPlan)) return false;
                long dispatchAt = SystemClock.elapsedRealtime();
                return dispatchAt - retry.sentAtMs <= GalaxyKeyLockDeliveryPolicy.MAX_RETRY_WINDOW_MS
                        && sampleFresh(dispatchAt) && engine.inDepartureFarRun();
            });
            if ("waiting".equals(result.state())) {
                lastWidgetLockReadAtMs = 0L;
                return;
            }
            cancelLockRetry();
            app.actions.consumeLastNotificationLockPostedAt();
            finishDispatchOutcome("离开自动上锁复核", result);
        }
    }

    private void cancelLockRetry() {
        pendingLockRetry = null;
        pendingLockRetryPlan = null;
        engine.clearDepartureFarRun();
    }

    private void waitFor(ControlDirection direction, String reason) {
        engine.setWaitingReason(reason);
        showStatus(actionLabel(direction) + " · " + reason);
    }

    private static boolean prefersNotification(GalaxyUnlockProfiles.Choice choice) {
        return choice != null && choice.preferNotification();
    }

    private boolean hasNotificationRoute(LocalDateTime now) {
        return prefersNotification(chooseUnlockProfile(now)) || prefersNotification(chooseLockProfile(now));
    }

    private boolean notificationRequiredForRanging() {
        LocalDateTime now = LocalDateTime.now();
        var unlock = chooseUnlockProfile(now);
        var lock = chooseLockProfile(now);
        return (unlock != null || lock != null)
                && (unlock == null || unlock.preferNotification()) && (lock == null || lock.preferNotification());
    }

    private boolean allowsConnectedRssi() {
        return keyAcl.allowsConnectedRssi(false, false);
    }

    private boolean canDispatchDisconnectedLock() {
        return proximity != null && proximity.current(session)
                && selected != null && selected == proximity.binding()
                && proximity.matchesAuthorizedCard(selected)
                && (connectedRssi == null || !connectedRssi.checkingOriginalBond())
                && !proximity.hasConflictingVehicle(selected, false)
                && !proximity.hasConnectedKey(selected.address());
    }

    private boolean hasLiveKeyLink() {
        if (keyAcl.disconnected() || selected != proximity.binding()) return false;
        boolean recovered = sampleSource == SampleSource.CONNECTION && sampleFresh(SystemClock.elapsedRealtime())
                && connectedRssi.recoveredOriginalBond();
        if (connectedRssi.checkingOriginalBond() && !recovered) return false;
        if (proximity.hasConflictingVehicle(selected, recovered)) return false;
        return proximity.hasConnectedKey(selected.address())
                || sampleSource == SampleSource.CONNECTION && connectedRssi.connected()
                && allowsConnectedRssi() && sampleFresh(SystemClock.elapsedRealtime());
    }

    private String waitingForSamples() {
        boolean failedProbe = connectedRssi.hasRotationCandidate() && connectedRssi.triedOriginalBond() && !connectedRssi.measuring();
        String linkText = failedProbe
                ? (waitingLink.contains("正在自动") ? "原配对连接未恢复，正在尝试自动确认信号"
                        : "原配对连接未恢复，请在「自动车锁方案」中核对车机")
                : waitingLink;
        String details = "蓝牙链路 · " + linkText;
        if (!hasNotificationRoute(LocalDateTime.now()) && !proximity.enabled(ControlDirection.UNLOCK)) return details;
        String notice = app.voiceListenerConnected() ? app.galaxyKeyNotifications.status()
                : MiHomeNotificationListener.hasAccess(this) ? "口袋车控通知监听未连接"
                : hasNotificationRoute(LocalDateTime.now()) ? "请开启口袋车控通知使用权"
                : "建议开启通知使用权（本地0秒直解）";
        return details + "\n官方通知 · " + notice;
    }

    private void showStatus(String status) {
        long now = SystemClock.elapsedRealtime();
        LocalDateTime localTime = LocalDateTime.now();
        boolean fresh = sampleFresh(now);
        boolean connectedSample = sampleSource == SampleSource.CONNECTION;
        StringJoiner details = new StringJoiner("\n");
        if (!fresh && !runtime.cabin.paused()) details.add(waitingForSamples());
        if (!fresh && callback != null) {
            if (lastScanCallbackAtMs == 0L || lastScanCallbackAtMs < scanStartedAtMs
                    || now - lastScanCallbackAtMs >= GalaxyKeyScanHealthPolicy.STALE_CALLBACK_MS) {
                details.add(connectedRssi.connected()
                        ? "官方钥匙已直连车机 · 连接态测距正常"
                        : "附近暂未搜到本车蓝牙广播（远离车辆或官方钥匙已占满连接）");
            } else if (!recentSignal(lastAcceptedBroadcastAtMs, now)) {
                details.add(discoveryBoost.active(now)
                        ? "扫描已收到通用车机广播，正在快扫确认本车身份"
                        : "扫描有回调，等待本车有效样本");
            }
        }
        if (connectedRssi.measuring() && !recentSignal(lastConnectedSampleAtMs, now)) {
            details.add(connectedRssi.connected() ? "车机已连接，等待测距样本" : "连接态测距 · " + connectedRssi.status());
        }
        String profile = BluetoothKeyDisplay.planMatchStatus(ControlDirection.UNLOCK, proximity.enabled(ControlDirection.UNLOCK),
                proximity.unlockProfiles(), engine.upcoming(), runtime.effectivePlacePoint(), runtime.effectivePlaceWifiSsid(),
                runtime.location(), this, localTime);
        if (proximity.enabled(ControlDirection.LOCK)) details.add("上锁方案 · "
                + BluetoothKeyDisplay.planMatchStatus(ControlDirection.LOCK, true, proximity.unlockProfiles(),
                engine.lockProfile(), runtime.effectivePlacePoint(), runtime.effectivePlaceWifiSsid(),
                runtime.location(), this, localTime));
        String carAudioDetail = runtime.carAudioBindingDetailLine(proximity.carAudioAddress());
        if (!carAudioDetail.isEmpty()) details.add(carAudioDetail);
        if (runtime.location().locating() && !"正在定位".equals(profile)) details.add("正在定位");
        if (currentPocketChoice() != null) {
            details.add("口袋靠近解锁 · " + pocket.status(now));
        }
        GalaxyUnlockProfiles.Choice effective = engine.effectiveUnlockProfile();
        if (effective != null && !effective.equals(engine.upcoming())) details.add("本轮使用 · " + BluetoothKeyDisplay.profileLabel(effective));
        var signal = BluetoothKeyDisplay.signal(engine, now, connectedSample, canMonitorUnlock(localTime),
                engine.lockProfile() != null);
        proximity.updateTransitions(session, engine.recentTransitions());
        ScanState state = runtime.cabin.paused() ? ScanState.PAUSED : callback != null
                ? (fastScan ? ScanState.FAST
                        : (currentScanMode == ScanSettings.SCAN_MODE_LOW_POWER ? ScanState.LOW_POWER : ScanState.BALANCED))
                : scanErrorCode != 0 || scanStartedAtMs != 0L ? ScanState.RECOVERING : ScanState.STARTING;
        proximity.showStatus(session, status, details.toString(), state, profile, signal);
    }

    private static boolean recentSignal(long at, long now) {
        return at > 0L && now >= at && now - at <= TUNING.sampleAgeMs();
    }

    private static String actionLabel(ControlDirection direction) {
        return direction == ControlDirection.UNLOCK ? "靠近自动解锁" : "离开自动上锁";
    }

    private void stopWithReason(String reason) {
        stopWithReason(reason, false);
    }

    private void stopWithReason(String reason, boolean clearIntent) {
        stopScan();
        if (proximity != null && proximity.current(session)) {
            if (clearIntent) proximity.stopBySafety(session, reason);
            else proximity.ended(session, reason);
            app.note("银河自动车锁监测已停止", reason, true);
        }
        stopSelf();
    }

    private void stopScan() {
        washPhase = 0;
        wakeBackoff.reset();
        vehicleBeacons.clear();
        discoveryBoost.reset();
        runtime.stopEnvironmentObservers(this);
        main.removeCallbacks(tick);
        if (proximity != null) {
            proximity.setMonitoringObserver(null);
            proximity.setBusyStateSupplier(null);
        }
        if (windowReceiverRegistered) {
            ProximityMonitorRuntime.safeUnregisterReceiver(this, windowReceiver);
            windowReceiverRegistered = false;
        }
        if (windowAlarm != null) {
            windowAlarm.cancel();
            windowAlarm = ProximityMonitorRuntime.cancelWindowAlarm(this, windowAlarm);
        }
        nextWindowChange = null;
        nextWindowWake = null;
        windowRevision = -1;
        if (keyLinkRegistered) {
            ProximityMonitorRuntime.safeUnregisterReceiver(this, keyLinkReceiver);
            keyLinkRegistered = false;
        }
        stopRanging();
        hideQuickControlNotice();
        runtime.stopCarAudio(this);
        unbindOfficialKeyKeepAlive();
        lastVehicleScanResult = null;
        if (proximity != null) proximity.updateTransitions(session, engine.recentTransitions());
        engine.reset();
        adapter = null;
    }

    private void suspendForEnvironmentPause() {
        hideQuickControlNotice();
        stopRanging();
        engine.suspendAutomation(lastEvaluatedAt);
        lastVehicleScanResult = null;
        lastVehicleActivityAtMs = 0L;
        unbindOfficialKeyKeepAlive();
        if (windowAlarm != null) getSystemService(AlarmManager.class).cancel(windowAlarm);
        nextWindowWake = null;
        windowRevision = -1L;
    }

    private void pauseForCharging(ProximityMonitorRuntime.GateEvaluation env) {
        if (env.enteredPause()) {
            suspendForEnvironmentPause();
            engine.recordChargingSuppression(runtime.charging.plug(), env.suppressionSequence());
            proximity.updateTransitions(session, engine.recentTransitions());
        }
        updateScanNotice(env.statusText());
        proximity.showStatus(session, env.statusText(), "", ScanState.PAUSED, "", null);
    }

    private boolean automationBlockedByEnvironment() {
        return runtime.automationBlockedByEnvironment(app);
    }

    private void pauseForNetwork(ProximityMonitorRuntime.GateEvaluation env) {
        if (env.enteredPause()) {
            suspendForEnvironmentPause();
            engine.recordNetworkSuppression(env.ssid(), env.suppressionSequence());
            proximity.updateTransitions(session, engine.recentTransitions());
        }
        updateScanNotice(env.statusText());
        proximity.showStatus(session, env.statusText(), "", ScanState.PAUSED, "", null);
    }


    private void stopRanging() {
        runtime.cabin.interrupt();
        hideQuickControlNotice();
        if (pocket != null) pocket.reset();
        discoveryBoost.clearWindow();
        engine.clearPocketApproach();
        preScan.clear();
        clearNamedReconnect();
        if (connectedRssi != null) {
            connectedRssi.observeRotationCandidate("", false);
            connectedRssi.stop();
        }
        runtime.stopLocation();
        stopActiveScan();
        scanReconnectName = "";
        sampleSource = null;
        fastScan = false;
        currentScanMode = ScanSettings.SCAN_MODE_BALANCED;
        scanModePinned = false;
        fastScanUntil = 0L;
        scanStartedAtMs = 0L;
        lastScanCallbackAtMs = 0L;
        lastAcceptedBroadcastAtMs = 0L;
        lastConnectedSampleAtMs = 0L;
        lastScanRestartAtMs = 0L;
        consecutiveStaleRestarts = 0;
        scanRetryAtMs = 0L;
        scanErrorCode = 0;
        scanRecovery = GalaxyKeyScanHealthPolicy.Action.NONE;
        connectedNearSinceMs = 0L;
        cancelLockRetry();
        refreshCoordinator.resetAll();
        runtime.clearCarAudioDeparture();
        releaseWakeLock();
        nextWaitingLinkCheckAt = 0;
        waitingLinkImmediateRecheck = false;
        scanner = null;
        quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
    }

    @Override public void onDestroy() {
        hideQuickControlNotice();
        stopScan();
        if (proximity != null) proximity.ended(session, "监测已停止");
        super.onDestroy();
    }

    private void maybeConsumeStandbySeed(long now) {
        if (app == null || selected == null) return;
        MultiVehicleKeyStandbyRouter.SeedHandoff seed =
                app.consumeStandbyKeySeed(app.activeVehicleId(), now);
        if (seed == null) return;
        if (seed.lastRawScanResult() != null) {
            record(seed.lastRawScanResult());
            return;
        }
        for (MultiVehicleKeyStandbyRouter.SeedSample s : seed.samples()) {
            long at = Math.max(now - 1_500L, Math.min(s.atElapsedMs(), now));
            recordSample(SampleSource.BROADCAST, s.rssi(), at);
        }
    }

    private MultiVehicleKeyStandbyRouter.ActiveKeyBusyState snapshotBusyState() {
        long now = SystemClock.elapsedRealtime();
        boolean inCabin = hasLiveKeyLink()
                || (keyAcl != null && !keyAcl.disconnected() && keyAcl.recentlyConnected(now))
                || runtime.carAudioConnected();
        boolean lockOrCtrlBusy = pendingLockRetry != null
                || (engine.observed() != null)
                || runtime.hasPendingCarAudioDeparture()
                || refreshCoordinator.inFlight()
                || (app != null && app.actions != null
                        && app.actions.controlPause() != ActionRouter.ControlPause.NONE);
        boolean fresh = sampleFresh(now);
        int rssi = fresh ? engine.lastRssi() : -127;
        int unlockDbm = (proximity != null && proximity.unlockProfiles() != null)
                ? proximity.unlockProfiles().defaults().unlockDbm()
                : MultiVehicleKeyStandbyRouter.DEFAULT_UNLOCK_DBM;
        return new MultiVehicleKeyStandbyRouter.ActiveKeyBusyState(
                proximity != null && proximity.running(), inCabin, lockOrCtrlBusy, fresh, rssi, unlockDbm);
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
