package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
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

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Objects;

/**
 * Foreground BLE proximity key monitor for eligible non-Galaxy / non-Lynk brands,
 * combining hardware-filtered BLE ranging, optional GATT connected RSSI, and optional
 * associated Car Infotainment/Audio Bluetooth in-car mislock suppression & departure assist.
 */
public final class GenericKeyService extends Service {
    private static final String CHANNEL = "generic_key_monitor";
    private static final String WINDOW = "com.otrong.carcontrol.phone.GENERIC_KEY_WINDOW";
    static final String STOP = "com.otrong.carcontrol.phone.GENERIC_KEY_STOP";
    private static final int NOTICE_ID = 6109;

    private static final String SOURCE_BLE_SCAN = "ble_scan";
    private static final String SOURCE_CONNECTION = "connection";
    private static final long BLE_PREFERRED_OVER_GATT_MS = 3_000L;
    private static final GalaxyProximityPolicy.Tuning TUNING = GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final BleCarTransport transport = new BleCarTransport();
    private final ProximityMonitorRuntime runtime = new ProximityMonitorRuntime();
    private final Runnable tick = this::tick;
    private final GalaxyKeyScanHealthPolicy.StartBudget scanBudget = new GalaxyKeyScanHealthPolicy.StartBudget();
    private final KeyRangingWindow window = new KeyRangingWindow();
    private final KeyLockRefreshCoordinator refreshCoordinator = new KeyLockRefreshCoordinator();
    private final GenericKeyProbePolicy probePolicy = new GenericKeyProbePolicy();
    private final SeparateButtonLockGuard separateLockGuard = new SeparateButtonLockGuard();

    private PendingIntent windowAlarm;
    private Instant scheduledWake;
    private GenericKeyBroadcast broadcast;
    private GalaxyConnectedRssi connectedRssi;
    static final long BONDED_PROBE_TARGET_CACHE_TTL_MS = 2_500L;
    private String connectedRssiAddress = "";
    private GenericKeyProfile cachedBondedProbeProfile;
    private String cachedBondedProbeTarget = "";
    private long cachedBondedProbeAtMs = -1L;

    static boolean shouldRefreshBondedProbeTarget(
            GenericKeyProfile cachedProfile,
            GenericKeyProfile currentProfile,
            long cachedAtElapsedMs,
            long nowElapsedMs) {
        if (currentProfile == null || !currentProfile.isValid()) return false;
        if (cachedProfile == null || !cachedProfile.equals(currentProfile) || cachedAtElapsedMs <= 0L) {
            return true;
        }
        return nowElapsedMs < cachedAtElapsedMs
                || (nowElapsedMs - cachedAtElapsedMs) >= BONDED_PROBE_TARGET_CACHE_TTL_MS;
    }

    private void invalidateBondedProbeTargetCache() {
        cachedBondedProbeProfile = null;
        cachedBondedProbeTarget = "";
        cachedBondedProbeAtMs = -1L;
    }

    private String resolveCachedBondedProbeTarget(
            BluetoothAdapter btAdapter, GenericKeyProfile currentProfile, long nowElapsedMs) {
        if (currentProfile == null || !currentProfile.isValid() || btAdapter == null || !btAdapter.isEnabled()) {
            invalidateBondedProbeTargetCache();
            return "";
        }
        if (shouldRefreshBondedProbeTarget(
                cachedBondedProbeProfile, currentProfile, cachedBondedProbeAtMs, nowElapsedMs)) {
            cachedBondedProbeTarget = GenericKeyProbePolicy.resolveBondedTargetAddress(btAdapter, currentProfile);
            cachedBondedProbeProfile = currentProfile;
            cachedBondedProbeAtMs = nowElapsedMs;
        }
        return cachedBondedProbeTarget;
    }
    private String observedAclAddress = "";
    private String activeSampleSource = SOURCE_BLE_SCAN;

    private GarageApp app;
    private GenericKeyAutomation.Run run;
    private PocketDetector pocket;
    private CarProximityEngine engine;
    private GalaxyUnlockProfiles profiles;

    private long lastBroadcastSampleAt = -1L;
    private long lastUiPublishAt = -1L;
    private boolean screenOn = true;
    private long screenOffSinceMs;
    private long screenOnSinceMs;
    private boolean gattConnected;
    private long gattConnectedSinceMs = -1L;
    private boolean lastCarAudioConnected;
    private boolean lastHomeSuppressed;


    private static final long QUICK_FEEDBACK_DURATION_MS = 4_000L;
    private static final long WASH_IDLE_TICK_MS = 10_000L;

    private final GalaxyLiveIsland liveIsland = new GalaxyLiveIsland(GenericKeyService.class, "通用");
    private GalaxyProximityPolicy quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
    private String quickControlFeedback = "";
    private long quickControlFeedbackUntilMs;
    private long nextIslandControlAt;
    private long washPhase;
    private long washSampleFloor;

    private String lastAction = "";
    private boolean manualOverride;
    private long manualDispatchSeq;

    private boolean observingBtState;
    private final BroadcastReceiver btStateChanged = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) return;
            CarKeyConnections.invalidateCache();
            invalidateBondedProbeTargetCache();
            int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
            if (state == BluetoothAdapter.STATE_ON) {
                if (broadcast != null) broadcast.resetStaleRestarts();
                MiHomeNotificationListener.recoverIfNeeded(app);
            }
            if (state == BluetoothAdapter.STATE_OFF) {
                long offNow = SystemClock.elapsedRealtime();
                KeyRuntimeHistory.INSTANCE.paused(KeyRuntimeHistory.Pause.BLUETOOTH, offNow);
                if (engine != null) engine.onMonitoringPaused(offNow);
            }
            if (state == BluetoothAdapter.STATE_ON || state == BluetoothAdapter.STATE_OFF) scheduleNow();
        }
    };

    private long currentSessionId() {
        return run == null ? 0L : run.id();
    }

    private long effectiveKeyConnectedSinceMs() {
        long gattSince = connectedRssi != null ? connectedRssi.connectedSinceMs() : -1L;
        return Math.max(gattConnectedSinceMs, gattSince);
    }

    private void handleInteractiveWake(long eventNow, String wakeMarker, String wakeDetail) {
        if (!screenOn || screenOnSinceMs == 0L) screenOnSinceMs = eventNow;
        screenOn = true;
        if (engine != null) engine.clearPriorityRanging();
        screenOffSinceMs = 0L;
        long sid = currentSessionId();
        FeedbackDiagnosticProbes.recordBleLifecycle(app, "GENERIC_KEY", sid, wakeMarker, wakeDetail);
        MiHomeNotificationListener.recoverIfNeeded(app);
        if (pocket != null) pocket.reset();
        if (engine != null) engine.updatePocketCover(-1L);
        if (broadcast != null) {
            long staleMs = broadcast.staleSilenceMs(eventNow);
            if (broadcast.onScreenOn(
                    eventNow,
                    connectedRssi != null && connectedRssi.connected(),
                    runtime.arbiter.home())) {
                FeedbackDiagnosticProbes.recordBleLifecycle(app, "GENERIC_KEY", sid,
                        FeedbackDiagnosticProbes.MARKER_SCREEN_ON_RECOVERY,
                        staleMs >= 0L ? ("silence=" + (staleMs / 1000L) + "s") : "not_scanning");
            }
        }
        probePolicy.resetBackoff();
    }

    private boolean observingClock;
    private final BroadcastReceiver clockChanged = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            long sid = currentSessionId();
            if (Intent.ACTION_SCREEN_ON.equals(action)) {
                boolean locked = FeedbackDiagnosticProbes.isKeyguardLockedSafe(GenericKeyService.this);
                handleInteractiveWake(
                        SystemClock.elapsedRealtime(),
                        FeedbackDiagnosticProbes.MARKER_SCREEN_ON,
                        "locked=" + locked);
            } else if (Intent.ACTION_USER_PRESENT.equals(action)) {
                if (!screenOn) {
                    handleInteractiveWake(
                            SystemClock.elapsedRealtime(),
                            FeedbackDiagnosticProbes.MARKER_USER_PRESENT,
                            "unlocked=true");
                } else {
                    FeedbackDiagnosticProbes.recordBleLifecycle(
                            app, "GENERIC_KEY", sid, FeedbackDiagnosticProbes.MARKER_USER_PRESENT, "unlocked=true");
                    probePolicy.resetBackoff();
                }
            } else if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                long eventNow = SystemClock.elapsedRealtime();
                screenOn = false;
                screenOnSinceMs = 0L;
                if (screenOffSinceMs == 0L) screenOffSinceMs = eventNow;
                FeedbackDiagnosticProbes.recordBleLifecycle(
                        app, "GENERIC_KEY", sid, FeedbackDiagnosticProbes.MARKER_SCREEN_OFF, "");
            } else if (PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED.equals(action)) {
                long eventNow = SystemClock.elapsedRealtime();
                PowerManager power = getSystemService(PowerManager.class);
                boolean idle = power != null && power.isDeviceIdleMode();
                FeedbackDiagnosticProbes.recordBleLifecycle(
                        app, "GENERIC_KEY", sid,
                        idle ? FeedbackDiagnosticProbes.MARKER_DOZE_ENTER : FeedbackDiagnosticProbes.MARKER_DOZE_EXIT,
                        "screenOn=" + screenOn);
                if (!idle) {
                    if (broadcast != null) {
                        long staleMs = broadcast.staleSilenceMs(eventNow);
                        if (broadcast.onDozeExit(
                                eventNow,
                                false,
                                connectedRssi != null && connectedRssi.connected(),
                                runtime.arbiter.home())) {
                            FeedbackDiagnosticProbes.recordBleLifecycle(app, "GENERIC_KEY", sid,
                                    FeedbackDiagnosticProbes.MARKER_DOZE_EXIT_RECOVERY,
                                    staleMs >= 0L ? ("silence=" + (staleMs / 1000L) + "s") : "not_scanning");
                        }
                    }
                    probePolicy.onDozeExit(
                            eventNow,
                            app != null && app.genericKey != null
                                    ? app.genericKey.probeSensitivity()
                                    : probePolicy.sensitivity());
                }
            } else {
                window.invalidate();
            }
            scheduleNow();
        }
    };

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        app = (GarageApp) getApplication();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (intent != null && ProximityMonitorRuntime.isLiveIslandAction(intent.getAction())) {
            if (run == null || !app.genericKey.current(run)) {
                if (run == null) stopSelfResult(startId);
                return START_NOT_STICKY;
            }
            if (GalaxyLiveIsland.isDepartureAction(intent.getAction())) {
                if (app.genericKey.current(run) && app.genericKey.nearQuickNoticeEnabled()) {
                    runtime.handleDepartureAction(app, engine, liveIsland, intent, run.id(),
                            () -> !isPhoneLocked() && run.lock() && app.genericKey.cardState() == GenericKeyAutomation.CardState.READY,
                            () -> app.actions.executeGenericQuickNoticeControl(run, ControlDirection.LOCK, true));
                }
            } else if (GalaxyLiveIsland.DISMISS.equals(intent.getAction())) {
                if (liveIsland.dismiss(this, intent, run.id())) {
                    app.genericKey.setNoticeDismissed(true);
                    hideQuickControlNotice();
                }
            } else if (GalaxyLiveIsland.WASH.equals(intent.getAction())) {
                long active = Math.max(0, app.washMode.state());
                if (app.genericKey.nearQuickNoticeEnabled() && !isPhoneLocked()
                        && liveIsland.consumeWash(intent, run.id(), active)) {
                    ProximityMonitorRuntime.toggleWashMode(app.washMode);
                    scheduleNow();
                }
            } else {
                executeQuickIslandControl(intent);
            }
            return START_STICKY;
        }
        var selected = app.genericKey.run();
        if (intent == null) {
            selected = app.genericKey.restoreStickyRun();
            if (selected == null) {
                stopSelf(startId);
                return START_NOT_STICKY;
            }
            if (startMonitoring(selected)) tick();
            return START_STICKY;
        }
        long request = intent.getLongExtra(GenericKeyAutomation.RUN_ID, -1L);
        boolean selectedValid = selected != null && app.genericKey.current(selected);
        boolean matchesSelected = selectedValid && request == selected.id();
        switch (ProximityMonitorRuntime.classifyStartCommand(true, intent.getAction(), selectedValid, matchesSelected, STOP, WINDOW)) {
            case STOP_SELECTED -> {
                app.genericKey.stop();
                return START_NOT_STICKY;
            }
            case STOP_SELF_IF_IDLE -> {
                if (run == null) stopSelf(startId);
                return START_NOT_STICKY;
            }
            case TOGGLE_WASH -> {
                if (run == selected) {
                    ProximityMonitorRuntime.toggleWashMode(app.washMode);
                    refreshMonitorNotification();
                    app.changed();
                    scheduleNow();
                    return START_STICKY;
                }
            }
            case EVALUATE_WINDOW -> {
                if (run == selected) {
                    scheduleNow();
                    return START_STICKY;
                }
            }
            default -> {
                if (run == selected) return START_STICKY;
            }
        }
        if (startMonitoring(selected)) tick();
        return START_STICKY;
    }

    @android.annotation.TargetApi(Build.VERSION_CODES.S)
    private boolean startMonitoring(GenericKeyAutomation.Run selected) {
        boolean preserveManualOverride = run != null && run.brandId().equals(selected.brandId())
                && (manualOverride || manualDispatchSeq != app.actions.nonProximityDispatchSeq());
        endRanging();
        run = selected;
        if (!ProximityMonitorRuntime.startConnectedDeviceForeground(this, NOTICE_ID, notification())) {
            stop("系统未能启动无感钥匙监测");
            return false;
        }
        engine = new CarProximityEngine(TUNING);
        engine.trackJourney(app.keyJourneys.begin(app.activeVehicleId()));
        pocket = new PocketDetector(this, main, runtime.charging::charging, this::scheduleNow,
                () -> app.note("口袋补偿传感器降级", "1.5 秒内未收到接近传感器数据，继续普通测距", false));
        long now = SystemClock.elapsedRealtime();
        engine.syncSettings(run.id(), now);
        broadcast = new GenericKeyBroadcast(this, scanBudget, app.genericKey, selected, this::scheduleNow, runtime.cabin);
        lastBroadcastSampleAt = -1L;
        probePolicy.reset();
        separateLockGuard.reset();
        runtime.resetSessionCarAudioState();
        lastUiPublishAt = -1L;
        activeSampleSource = SOURCE_BLE_SCAN;
        gattConnected = false;
        gattConnectedSinceMs = -1L;
        lastCarAudioConnected = false;
        lastHomeSuppressed = false;
        window.invalidate();
        windowAlarm = PendingIntent.getService(this, NOTICE_ID, new Intent(this, GenericKeyService.class)
                .setAction(WINDOW).putExtra(GenericKeyAutomation.RUN_ID, selected.id()),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        profiles = app.genericKey.unlockProfiles();
        runtime.initLocation(this);
        manualOverride = preserveManualOverride;
        manualDispatchSeq = app.actions.nonProximityDispatchSeq();
        lastAction = "";
        quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
        quickControlFeedback = "";
        quickControlFeedbackUntilMs = 0L;
        nextIslandControlAt = 0L;
        washPhase = 0L;
        washSampleFloor = 0L;
        PowerManager power = getSystemService(PowerManager.class);
        if (power != null) screenOn = power.isInteractive();
        screenOffSinceMs = screenOn ? 0L : now;
        screenOnSinceMs = screenOn ? now : 0L;
        runtime.initWakeLock(this, "PocketCar:GenericKeyRanging");
        try {
            ProximityMonitorRuntime.registerClockAndScreenReceiver(this, clockChanged);
            observingClock = true;
            ProximityMonitorRuntime.registerBluetoothStateReceiver(this, btStateChanged, main);
            observingBtState = true;

            runtime.startEnvironmentObservers(this, main, this::tick, () -> main.post(this::scheduleNow));
            app.genericKey.setMonitorObserver(this::scheduleNow);
            app.genericKey.setOfficialFailureObserver(this::onOfficialControlFailure);
            app.genericKey.setCarAudioConnectedObserver(runtime::carAudioConnected);
            app.genericKey.setBusyStateSupplier(this::snapshotBusyState);
            syncAuxiliaryMonitors(now);
        } catch (SecurityException | IllegalStateException unavailable) {
            stop("请检查附近设备权限后重新启动监测");
            return false;
        }
        return app.genericKey.current(run);
    }

    private void syncAuxiliaryMonitors(long nowElapsedMs) {
        GenericKeyProfile profile = app.genericKey.profile();
        runtime.syncCarAudio(this, main, profile.carAudioAddress(), this::scheduleNow, nowElapsedMs);
        String keyAddr = profile.activeScanAddress();
        if (!Objects.equals(observedAclAddress, keyAddr)) {
            if (!observedAclAddress.isEmpty() && !keyAddr.isEmpty() && engine != null) {
                engine.migrateReconnectAddress(keyAddr);
            }
            transport.stop(this);
            observedAclAddress = keyAddr;
            if (!keyAddr.isEmpty()) {
                var expectedRun = run;
                transport.observeConnection(this, keyAddr, connected -> {
                    if (!app.genericKey.current(expectedRun) || runtime.environmentPaused()) return;
                    long eventNow = SystemClock.elapsedRealtime();
                    if (!connected && !isSelfProbeOwnedLink(keyAddr, eventNow)) {
                        onGattDisconnected(eventNow);
                    }
                    scheduleNow();
                });
            }
        }
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    private Notification notification() {
        Intent stopIntent = new Intent(this, GenericKeyService.class)
                .setAction(STOP).putExtra(GenericKeyAutomation.RUN_ID, run.id());
        Intent washIntent = new Intent(this, GenericKeyService.class)
                .setAction(ProximityMonitorRuntime.ACTION_TOGGLE_WASH)
                .putExtra(GenericKeyAutomation.RUN_ID, run.id());
        String brandName = app == null || app.brand == null ? "通用" : app.brand.name;
        long activeWash = app == null || app.washMode == null ? 0L : app.washMode.state();
        String body = ProximityMonitorRuntime.washNotificationBody(
                activeWash, "监测已绑定的无感钥匙，通过官方小组件自动解闭锁");
        return ProximityMonitorRuntime.buildMonitorNotification(
                this, CHANNEL, "无感钥匙息屏监测", true, NOTICE_ID,
                brandName + "无感钥匙监测", body, stopIntent,
                washIntent, KeySetupAdvisor.washNotificationActionLabel(activeWash), true);
    }

    private void refreshMonitorNotification() {
        if (run == null) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.notify(NOTICE_ID, notification());
    }

    private void scheduleNow() {
        main.removeCallbacks(tick);
        main.post(tick);
    }

    private boolean automationBlockedByEnvironment() {
        return runtime.automationBlockedByEnvironment(app);
    }

    private void tick() {
        if (!app.genericKey.current(run)) return;
        if (GalaxyKeyScan.missingPermissions(this).length != 0) {
            stop("附近设备权限已关闭，监测已停止");
            return;
        }
        var card = app.genericKey.cardState();
        if (card == GenericKeyAutomation.CardState.NEEDS_REVIEW) {
            app.genericKey.revokeWidget();
            return;
        }
        if (card == GenericKeyAutomation.CardState.FOREGROUND_BLOCKED) {
            app.genericKey.pauseForForegroundBlocked();
            return;
        }
        if (card == GenericKeyAutomation.CardState.UNAUTHORIZED) {
            app.genericKey.pauseForUnauthorized();
            return;
        }
        if (!app.genericKey.hasEnabledAction()) {
            stop("自动动作与近距离车锁通知已关闭");
            return;
        }
        long nowCheck = SystemClock.elapsedRealtime();
        syncAuxiliaryMonitors(nowCheck);

        long phase = app.washMode.state();
        if (phase != washPhase) {
            washPhase = phase;
            runtime.cabin.reset();
            refreshMonitorNotification();
            washSampleFloor = nowCheck;
            runtime.arbiter.reset();
            engine.suspendAutomation(nowCheck);
            runtime.clearCarAudioDeparture();
            refreshCoordinator.resetAll();
            pocket.reset();
            releaseWake();
            runtime.stopLocation();
            quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
            app.genericKey.setNoticeDismissed(false);
            hideQuickControlNotice();
        }
        if (phase > 0) {
            evaluateWash(nowCheck, card);
            return;
        }

        boolean lockPending = runtime.hasPendingCarAudioDeparture()
                || (engine.observed() != null && engine.observed().direction() == ControlDirection.LOCK);
        runtime.syncLocationForegroundForSuppression(this, app, NOTICE_ID, this::notification,
                profiles != null && run != null && profiles.hasAnyEnabledPlaceRules(run.unlock(), run.lock()));
        var env = runtime.evaluateEnvironment(app, run.lock(), lockPending, nowCheck);
        engine.recordGate(env.outcome(), runtime.arbiter.home(), app.washMode.blocked());
        if (env.outcome() == ProximityMonitorRuntime.GateOutcome.PAUSED_CHARGING) {
            pauseForEnvironment(env, true);
            return;
        }
        if (env.homeChanged()) {
            engine.suspendAutomation(nowCheck);
            refreshCoordinator.resetAll();
            pocket.reset();
        }
        if (env.outcome() == ProximityMonitorRuntime.GateOutcome.PAUSED_NETWORK) {
            pauseForEnvironment(env, false);
            return;
        }

        ZonedDateTime time = ZonedDateTime.now();
        window.update(time, run.unlock(), run.lock(), app.genericKey.nearQuickNoticeEnabled(), profiles);
        if (!Objects.equals(scheduledWake, window.wake())) {
            scheduledWake = window.wake();
            var alarms = getSystemService(AlarmManager.class);
            if (alarms != null) {
                if (scheduledWake == null) alarms.cancel(windowAlarm);
                else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, scheduledWake.toEpochMilli(), windowAlarm);
            }
        }

        advance();
        main.removeCallbacks(tick);
        if (!app.genericKey.current(run)) return;
        long nowElapsed = SystemClock.elapsedRealtime();
        boolean passiveStandby = isPassiveStandby(time.toLocalDateTime());
        boolean connectedRssiLive = connectedRssi != null && connectedRssi.connected()
                && (gattConnected || connectedRssi.probeMode());
        boolean connectedDwell = !passiveStandby && GalaxyKeyPowerSavePolicy.isScreenOffConnectedDwell(
                screenOn,
                connectedRssiLive,
                hasPendingProximityProposal(),
                runtime.carAudioConnected(),
                engine != null && engine.hasUnlockApproachTrend(nowElapsed),
                screenOffSinceMs,
                effectiveKeyConnectedSinceMs(),
                nowElapsed);
        boolean activeRanging = !runtime.arbiter.home() && !passiveStandby && (gattConnected
                || runtime.carAudioConnected()
                || runtime.hasPendingCarAudioDeparture()
                || engine.sampleFresh(nowElapsed));
        boolean awayIdle = isAwayIdle(nowElapsed);
        boolean interactiveAwayIdle = isInteractiveAwayIdle(nowElapsed);
        long delay = GalaxyKeyPowerSavePolicy.tickIntervalMs(
                activeRanging, awayIdle || interactiveAwayIdle || passiveStandby, runtime.arbiter.home(), connectedDwell);
        if (connectedDwell && activeRanging) delay = Math.min(delay, connectedRssi.currentPollIntervalMs());
        if (activeRanging && connectedRssi != null) delay = connectedRssi.nextPollDelay(nowElapsed, delay);
        boolean probeConnected = connectedRssi != null && connectedRssi.probeMode() && connectedRssi.connected();
        long rssiRetryDelayMs = (connectedRssi != null && connectedRssi.probeMode() && !connectedRssi.autoConnect())
                ? connectedRssi.remainingRetryDelayMs(nowElapsed) : -1L;
        delay = probePolicy.clampTickDelayMs(delay, probeConnected, nowElapsed, rssiRetryDelayMs);
        boolean connRssiActive = connectedRssi != null && connectedRssi.connected();
        long connPollMs = connectedRssi != null ? connectedRssi.currentPollIntervalMs() : -1L;
        long handshakeDelayMs = (connectedRssi != null && !connectedRssi.autoConnect())
                ? connectedRssi.remainingNonPassiveHandshakeDelayMs(nowElapsed) : -1L;
        delay = GalaxyKeyPowerSavePolicy.clampHomeConnectedRangingDelayMs(
                delay, runtime.arbiter.home(), gattConnected, connRssiActive, connPollMs, handshakeDelayMs);
        if (window.phase() == KeyRangingWindow.Phase.ACTIVE && !runtime.arbiter.home() && !passiveStandby) {
            delay = runtime.cabin.tickDelay(nowElapsed, delay, connectedRssi != null && connectedRssi.measuring());
        }
        main.postDelayed(tick, window.nextDelay(time.toInstant(), delay));
    }

    private boolean hasPendingProximityProposal() {
        return (engine != null && engine.observed() != null)
                || runtime.hasPendingCarAudioDeparture();
    }

    private boolean isPassiveStandby(LocalDateTime localTime) {
        if (runtime.arbiter.home() || profiles == null || run == null) return false;
        boolean unlockActive = run.unlock() && profiles.canUnlockAt(localTime);
        boolean lockActive = run.lock();
        String placeWifi = runtime.effectivePlaceWifiSsid();
        GalaxyUnlockProfiles.Point placePoint = runtime.effectivePlacePoint();
        boolean allPausedByPlug = profiles.allEnabledPlansPausedByPlug(
                unlockActive, lockActive, runtime.effectivePlugPauseLocation(app.vehiclePluggedIn()), placeWifi, localTime);
        boolean lockVisitSettled = !gattConnected && !runtime.carAudioConnected()
                && (engine == null || engine.activePolicy(ControlDirection.LOCK).visit() != GalaxyProximityPolicy.Visit.NEAR);
        boolean suppressedAtPlace = !runtime.carAudioConnected()
                && profiles.allEnabledPlansSuppressedAtPlace(
                        unlockActive, lockActive, lockVisitSettled, placePoint, placeWifi,
                        runtime.placeLatch.isLatched(), localTime);
        return GalaxyKeyPowerSavePolicy.isPassiveStandby(
                screenOn, hasPendingProximityProposal(), unlockActive || lockActive, allPausedByPlug, suppressedAtPlace);
    }

    private boolean isAwayIdle(long nowElapsed) {
        return GalaxyKeyPowerSavePolicy.isAwayIdle(
                screenOn,
                gattConnected && connectedRssi != null && connectedRssi.connected(),
                hasPendingProximityProposal(),
                lastBroadcastSampleAt,
                screenOffSinceMs,
                nowElapsed);
    }

    private boolean isInteractiveAwayIdle(long nowElapsed) {
        boolean activeLink = gattConnected
                || (connectedRssi != null && connectedRssi.connected())
                || runtime.carAudioConnected();
        return GalaxyKeyPowerSavePolicy.isInteractiveAwayIdle(
                screenOn,
                activeLink,
                hasPendingProximityProposal(),
                lastBroadcastSampleAt,
                screenOnSinceMs,
                nowElapsed);
    }

    @SuppressLint("MissingPermission")
    private void advance() {
        long now = SystemClock.elapsedRealtime();
        boolean active = window.phase() == KeyRangingWindow.Phase.ACTIVE;
        var card = app.genericKey.cardState();
        if (!active || card != GenericKeyAutomation.CardState.READY) runtime.cabin.interrupt();
        if (active && awaitingSameCardRefresh(card)) {
            evaluate(now);
            return;
        }
        if (card != GenericKeyAutomation.CardState.READY || window.phase() == KeyRangingWindow.Phase.PAUSED) {
            runtime.clearCarAudioDeparture();
            pocket.reset();
            engine.clearPocketApproach();
            engine.cancelReconnectVisit();
            engine.onMonitoringPaused(now);
            stopConnectedRssi();
            broadcast.pause(GalaxyProximity.ScanState.PAUSED);
            runtime.stopLocation();
            publishStatus(now);
            return;
        }
        if (!active) {
            runtime.clearCarAudioDeparture();
            pocket.reset();
            engine.clearPocketApproach();
            engine.cancelReconnectVisit();
            stopConnectedRssi();
            broadcast.update(now, true, runtime.arbiter.home(), isAwayIdle(now), screenOn, this::recordBroadcast);
            runtime.stopLocation();
            publishStatus(now);
            return;
        }

        boolean nowCarAudio = runtime.carAudioConnected();
        if (lastCarAudioConnected && !nowCarAudio) {
            probePolicy.resetBackoff();
        }
        lastCarAudioConnected = nowCarAudio;

        boolean home = runtime.arbiter.home();
        if (lastHomeSuppressed && !home) {
            probePolicy.resetBackoff();
        }
        lastHomeSuppressed = home;

        String rawGattAddress = app.genericKey.connectedGattKeyAddress();
        String liveGattAddress = filterExternalGattAddress(rawGattAddress, now);
        boolean nowGattConnected = !liveGattAddress.isEmpty();
        if (gattConnected && !nowGattConnected) {
            onGattDisconnected(now);
        } else if (!gattConnected && nowGattConnected) {
            gattConnectedSinceMs = now;
            runtime.clearKeyDisconnect();
            runtime.rearmCarAudioDepartureLatch();
            broadcast.resetStaleRestarts();
            FeedbackDiagnosticProbes.recordBlePostWakeKeyConnected(
                    app, "GENERIC_KEY", currentSessionId(), FeedbackDiagnosticProbes.isKeyguardLockedSafe(this));
            keepAwakeForRanging(now);
        }
        gattConnected = nowGattConnected;

        BluetoothManager btManager = getSystemService(BluetoothManager.class);
        BluetoothAdapter btAdapter = btManager == null ? null : btManager.getAdapter();
        boolean btOff = btAdapter == null || !btAdapter.isEnabled();
        prepareDeparture(now, !btOff);
        boolean stateful = app.genericKey.lockMode() == GenericKeyEligibility.LockMode.STATEFUL_SINGLE;
        runtime.updateCabinPower(now, engine, app.widgets,
                wall -> stateful ? observeCurrentWidgetSnapshot(wall).lockEvidence()
                        : GalaxyKeyLockDeliveryPolicy.LockEvidence.UNKNOWN,
                btOff || runtime.hasKeyDisconnect() || refreshCoordinator.inFlight()
                        || app.washMode.blocked() || manualDispatchSeq != app.actions.nonProximityDispatchSeq(),
                run.lock() || app.genericKey.nearQuickNoticeEnabled() || engine.pocketUnlockDispatchWall() > 0L,
                stateful ? engine.unlockedThisVisit()
                        : separateLockGuard.state() == SeparateButtonLockGuard.State.UNLOCKED);
        if (runtime.cabin.paused()) {
            stopConnectedRssi();
            broadcast.pause(GalaxyProximity.ScanState.PAUSED);
            engine.onSignalTick(now, true, lastBroadcastSampleAt);
            pocket.reset();
            engine.clearPocketApproach();
            runtime.cancelInFlightLocationOnly();
            releaseWake();
            publishStatus(now);
            return;
        }

        LocalDateTime localNow = LocalDateTime.now();
        boolean passiveStandby = isPassiveStandby(localNow);
        if (btOff) {
            runtime.cabin.reset();
            broadcast.pause(GalaxyProximity.ScanState.PAUSED);
            stopConnectedRssi();
        } else if (passiveStandby) {
            stopConnectedRssi();
            broadcast.update(now, true, false, true, false, false, this::recordBroadcast);
        } else {
            if (runtime.cabin.takeRecoveryStart(now) && !home) {
                engine.resumeAfterCabin(now);
                if (run.lock() && !nowCarAudio && !gattConnected) {
                    probePolicy.startDepartureWindow(now, app.genericKey.probeSensitivity());
                }
            }
            boolean connectedRssiFresh = gattConnected && connectedRssi != null && connectedRssi.connected()
                    && SOURCE_CONNECTION.equals(activeSampleSource) && engine.sampleFresh(now);
            if (connectedRssiFresh) {
                broadcast.pause(GalaxyProximity.ScanState.CONNECTED);
            } else if (runtime.cabin.saving()) {
                broadcast.update(now, true, false, true, screenOn, this::recordBroadcast);
            } else {
                boolean powerSave = app.genericKey.probeSensitivity() == GenericKeyProbePolicy.Sensitivity.POWER_SAVE;
                if (!home && !powerSave && runtime.inDisconnectBurst(now)) {
                    broadcast.triggerPostAudioDisconnectBurst(runtime.burstStart());
                } else if (!home && !powerSave && runtime.needsCabinScanRecovery(now)) {
                    broadcast.requestFastScan(runtime.cabin.recoveryStartedAt());
                }
                boolean awayIdle = isAwayIdle(now);
                boolean interactiveAwayIdle = isInteractiveAwayIdle(now);
                boolean connectedRssiLive = connectedRssi != null && connectedRssi.connected()
                        && (gattConnected || connectedRssi.probeMode());
                boolean connectedDwell = GalaxyKeyPowerSavePolicy.isScreenOffConnectedDwell(
                        screenOn,
                        connectedRssiLive,
                        hasPendingProximityProposal(),
                        runtime.carAudioConnected(),
                        engine.hasUnlockApproachTrend(now),
                        screenOffSinceMs,
                        effectiveKeyConnectedSinceMs(),
                        now);
                boolean autoUnlockActive = run.unlock() && !app.washMode.blocked() && profiles.canUnlockAt(localNow);
                boolean keepBalancedForUnlock = GalaxyKeyPowerSavePolicy.shouldKeepBalancedForScreenOffUnlock(
                        screenOn, home, false, connectedDwell && !engine.hasWeakReturnEvidence(now), autoUnlockActive);
                broadcast.update(now, home, home, awayIdle, keepBalancedForUnlock, screenOn, this::recordBroadcast);
                broadcast.checkHealth(now, connectedRssi != null && connectedRssi.connected(),
                        home, screenOn, false, interactiveAwayIdle);
            }
            updateConnectedRssi(btAdapter, now, liveGattAddress, run.unlock() && profiles.canUnlockAt(localNow));
        }

        boolean inVehiclePresence = !btOff && (gattConnected || runtime.carAudioStableInCabin(now));
        if (btOff) {
            engine.onMonitoringPaused(now);
        } else {
            engine.observeBoundLink(gattConnected ? GalaxyKeyAcl.GattState.PRESENT : GalaxyKeyAcl.GattState.ABSENT, now);
            engine.onSignalTick(now, inVehiclePresence, lastBroadcastSampleAt, System.currentTimeMillis(), !runtime.hasPendingCarAudioDeparture());
            if (app.genericKey.noticeDismissed() && engine.currentlyAbsentForVisit(now)
                    && !inVehiclePresence && !engine.sampleFresh(now)) {
                app.genericKey.setNoticeDismissed(false);
            }
            if (!runtime.hasPendingCarAudioDeparture() && engine.resetAfterSignalLoss(now, true, () -> inVehiclePresence)) {
                lastBroadcastSampleAt = -1L;
                refreshCoordinator.resetAll();
                runtime.clearKeyDisconnect();
                pocket.reset();
                quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
                hideQuickControlNotice();
            }
        }

        runtime.syncLocationTracking(
                this, app, NOTICE_ID, this::notification, profiles,
                run.unlock(), run.lock(), false,
                inVehiclePresence || engine.sampleFresh(now),
                home, true);
        if (passiveStandby) {
            runtime.cancelInFlightLocationOnly();
        }
        engine.syncUnlockSelection(profiles.selectionRevision());
        if (!btOff && !passiveStandby && !app.washMode.active()) {
            maybeConsumeStandbySeed(now);
        }
        evaluate(now);
    }

    private void maybeConsumeStandbySeed(long now) {
        if (app == null || engine == null) return;
        MultiVehicleKeyStandbyRouter.SeedHandoff seed =
                app.consumeStandbyKeySeed(app.activeVehicleId(), now);
        if (seed == null) return;
        for (MultiVehicleKeyStandbyRouter.SeedSample s : seed.samples()) {
            long at = Math.max(now - 1_500L, Math.min(s.atElapsedMs(), now));
            recordBroadcast(new CarTransport.Sample(s.address(), s.rssi(), at, now, SOURCE_BLE_SCAN));
        }
    }

    private MultiVehicleKeyStandbyRouter.ActiveKeyBusyState snapshotBusyState() {
        long now = SystemClock.elapsedRealtime();
        boolean inCabin = gattConnected
                || (connectedRssi != null && connectedRssi.connected() && !connectedRssi.probeMode())
                || runtime.carAudioConnected();
        boolean lockOrCtrlBusy = hasPendingProximityProposal()
                || refreshCoordinator.inFlight()
                || (app != null && app.actions != null
                        && app.actions.controlPause() != ActionRouter.ControlPause.NONE);
        boolean fresh = engine != null && engine.sampleFresh(now);
        int rssi = fresh ? engine.lastRssi() : -127;
        int unlockDbm = profiles != null
                ? profiles.defaults().unlockDbm()
                : MultiVehicleKeyStandbyRouter.DEFAULT_UNLOCK_DBM;
        return new MultiVehicleKeyStandbyRouter.ActiveKeyBusyState(
                run != null, inCabin, lockOrCtrlBusy, fresh, rssi, unlockDbm);
    }

    private boolean isSelfProbeOwnedLink(String address, long nowElapsedMs) {
        return probePolicy.isSelfProbeOwnedAddress(
                address,
                connectedRssi != null && connectedRssi.probeMode(),
                connectedRssiAddress,
                nowElapsedMs);
    }

    private String filterExternalGattAddress(String rawGattAddress, long nowElapsedMs) {
        return probePolicy.filterExternalGattAddress(
                rawGattAddress,
                connectedRssi != null && connectedRssi.probeMode(),
                connectedRssiAddress,
                nowElapsedMs);
    }

    private void updateConnectedRssi(BluetoothAdapter btAdapter, long now, String externalGattAddress,
                                     boolean unlockActive) {
        boolean bleRecentlySeen = lastBroadcastSampleAt >= 0L && (now - lastBroadcastSampleAt) <= BLE_PREFERRED_OVER_GATT_MS;
        boolean probing = externalGattAddress.isEmpty();
        String target = externalGattAddress;
        boolean passiveAutoConnect = false;
        if (probing && runtime.cabin.saving()) {
            stopConnectedRssi();
            return;
        }
        if (probing) {
            boolean probeConnected = connectedRssi != null && connectedRssi.probeMode() && connectedRssi.connected();
            boolean transactionBusy = engine.observed() != null
                    || refreshCoordinator.inFlight()
                    || runtime.hasPendingCarAudioDeparture();
            boolean useLockPolicy = run.lock() && !runtime.arbiter.home();
            var primaryPolicy = engine.activePolicy(useLockPolicy ? ControlDirection.LOCK : ControlDirection.UNLOCK);
            boolean settledAway = !transactionBusy && (primaryPolicy.visit() == GalaxyProximityPolicy.Visit.AWAY
                    || ((engine.isInferredLocked() || runtime.arbiter.home())
                            && primaryPolicy.signalBand() == GalaxyProximityPolicy.Band.FAR));
            boolean settledNear = !transactionBusy && engine.unlockConsumedForVisit()
                    && primaryPolicy.signalBand() == GalaxyProximityPolicy.Band.NEAR;
            String bondedTarget = resolveCachedBondedProbeTarget(btAdapter, app.genericKey.profile(), now);
            GenericKeyProbePolicy.Decision decision = probePolicy.evaluate(
                    now,
                    runtime.arbiter.home(),
                    runtime.carAudioConnected(),
                    bleRecentlySeen,
                    screenOn,
                    bondedTarget,
                    probeConnected,
                    transactionBusy,
                    settledAway,
                    settledNear,
                    app.genericKey.probeSensitivity());
            if (!decision.shouldProbe()) {
                if (connectedRssi != null && connectedRssi.probeMode()) {
                    stopConnectedRssi();
                }
                return;
            }
            target = decision.targetAddress();
            passiveAutoConnect = decision.passiveAutoConnect();
            if (passiveAutoConnect && probePolicy.isBroadcastObserved() && !screenOn) {
                FeedbackDiagnosticProbes.recordBleLifecycle(
                        app, "GENERIC_KEY", currentSessionId(),
                        FeedbackDiagnosticProbes.MARKER_PROBE_PASSIVE_FALLBACK, "autoConnect=true");
            }
        } else {
            probePolicy.onExternalGattActive(now);
            if (bleRecentlySeen) {
                return;
            }
        }
        String activeTarget = target;
        if (connectedRssi == null || !activeTarget.equalsIgnoreCase(connectedRssiAddress)) {
            stopConnectedRssi();
            connectedRssiAddress = activeTarget;
            var expectedRun = run;
            connectedRssi = new GalaxyConnectedRssi(this, main, activeTarget, (rssi, at) -> {
                if (app.genericKey.current(expectedRun) && run == expectedRun) {
                    recordConnectedRssi(activeTarget, rssi, at);
                }
            }, this::scheduleNow);
        }
        connectedRssi.setProbeMode(probing);
        connectedRssi.setAutoConnect(passiveAutoConnect);
        boolean connectedRssiLive = connectedRssi != null && connectedRssi.connected()
                && (gattConnected || connectedRssi.probeMode());
        boolean pending = hasPendingProximityProposal();
        boolean motion = engine.hasUnlockApproachTrend(now);
        boolean connectedDwell = GalaxyKeyPowerSavePolicy.isScreenOffConnectedDwell(
                screenOn,
                connectedRssiLive,
                pending,
                runtime.carAudioConnected(),
                motion,
                screenOffSinceMs,
                effectiveKeyConnectedSinceMs(),
                now);
        boolean sustainedNearInCar = runtime.carAudioConnected()
                || (engine.unlockConsumedForVisit()
                        && engine.activePolicy(run.lock() ? ControlDirection.LOCK : ControlDirection.UNLOCK).signalBand()
                                == GalaxyProximityPolicy.Band.NEAR);
        boolean guarded = connectedDwell && !runtime.arbiter.home() && !sustainedNearInCar && engine.guardWeakReturn(now);
        long priorityInterval = runtime.lockedReturnIntervalMs(app, engine, now,
                connectedDwell && unlockActive && (!sustainedNearInCar || engine.trackingPriorityExit()));
        connectedRssi.setPollIntervalMs(priorityInterval > 0 ? priorityInterval
                : runtime.cabin.rssiInterval(now, runtime.arbiter.home() || connectedDwell || sustainedNearInCar, guarded),
                priorityInterval > 0 ? KeyRuntimeHistory.FastReason.LOCKED_RETURN
                        : KeyRuntimeHistory.fastReason(runtime.cabin.recovering(now), pending, motion, screenOn,
                        screenOffSinceMs, effectiveKeyConnectedSinceMs(), now));
        connectedRssi.update(btAdapter, now, true, () -> transport.isConnected(this, activeTarget));
    }

    private void stopConnectedRssi() {
        if (connectedRssi != null) {
            if (connectedRssi.probeMode()) {
                probePolicy.onProbeClosed(connectedRssiAddress, SystemClock.elapsedRealtime());
            }
            connectedRssi.stop();
            connectedRssi = null;
        }
        connectedRssiAddress = "";
    }

    private void recordBroadcast(CarTransport.Sample sample) {
        long now = SystemClock.elapsedRealtime();
        if (automationBlockedByEnvironment() || !app.genericKey.current(run)) return;
        var card = app.genericKey.cardState();
        if (card != GenericKeyAutomation.CardState.READY && !awaitingSameCardRefresh(card)) return;
        if (app.washMode.active()) {
            lastBroadcastSampleAt = sample.atElapsedMs();
            probePolicy.onBroadcastSample(now);
            broadcast.accepted(sample.atElapsedMs());
            recordWashSignal(SOURCE_BLE_SCAN, sample.rssi(), sample.atElapsedMs(), now);
            return;
        }
        ZonedDateTime time = ZonedDateTime.now();
        window.update(time, run.unlock(), run.lock(), app.genericKey.nearQuickNoticeEnabled(), profiles);
        if (window.phase() == KeyRangingWindow.Phase.PAUSED) return;

        lastBroadcastSampleAt = sample.atElapsedMs();
        probePolicy.onBroadcastSample(now);
        engine.observeOwnBroadcast(sample.atElapsedMs());
        broadcast.accepted(sample.atElapsedMs());

        if (!SOURCE_BLE_SCAN.equals(activeSampleSource)) {
            activeSampleSource = SOURCE_BLE_SCAN;
            engine.changeSampleSource();
            if (washPhase == GalaxyWashMode.WAIT_FOR_EXIT) quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
            else quickNoticeRssi.changeSampleSource();
        }
        ingestSample(sample, now, time.toLocalDateTime(), "BEACON");
        if (lastUiPublishAt < 0L || now - lastUiPublishAt >= GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS) {
            lastUiPublishAt = now;
            publishStatus(now);
        }
    }

    private void recordConnectedRssi(String address, int rssi, long at) {
        long now = SystemClock.elapsedRealtime();
        if (automationBlockedByEnvironment() || !app.genericKey.current(run)) return;
        probePolicy.onConnectedRssiSample(now);
        var card = app.genericKey.cardState();
        if (card != GenericKeyAutomation.CardState.READY && !awaitingSameCardRefresh(card)) return;
        if (app.washMode.active()) {
            recordWashSignal(SOURCE_CONNECTION, rssi, at, now);
            return;
        }
        if (!SOURCE_CONNECTION.equals(activeSampleSource)) {
            activeSampleSource = SOURCE_CONNECTION;
            engine.changeSampleSource();
            if (washPhase == GalaxyWashMode.WAIT_FOR_EXIT) quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
            else quickNoticeRssi.changeSampleSource();
        }
        CarTransport.Sample sample = new CarTransport.Sample(address, rssi, at, now, SOURCE_CONNECTION);
        ingestSample(sample, now, LocalDateTime.now(), SOURCE_CONNECTION);
    }

    private void recordWashSignal(String source, int rssi, long at, long now) {
        if (washPhase <= 0 || at < washSampleFloor) return;
        if (SOURCE_BLE_SCAN.equals(source) && SOURCE_CONNECTION.equals(activeSampleSource)
                && quickNoticeRssi.hasFreshSample(now)) {
            return;
        }
        if (!Objects.equals(activeSampleSource, source)) {
            quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
            activeSampleSource = source;
        }
        var previous = quickNoticeRssi.signalBand();
        quickNoticeRssi.receive(rssi, at, now);
        if (previous != quickNoticeRssi.signalBand()) scheduleNow();
    }

    private void ingestSample(CarTransport.Sample sample, long now, LocalDateTime time, String arbiterSource) {
        engine.syncUnlockSelection(profiles.selectionRevision());
        var choice = chooseUnlockProfile(time);
        engine.selectPocketPlan(choice);
        if (choice == null && engine.upcoming() != null) engine.selectUnlockProfile(() -> null);
        var lockChoice = chooseLockProfile(engine, time, choice);
        engine.selectLockProfile(lockChoice);

        if (engine.acceptsSample(sample)) {
            runtime.arbiter.sample(arbiterSource, sample.rssi(),
                    choice == null ? GalaxyUnlockProfiles.DEFAULT_DBM : choice.dbm(), sample.atElapsedMs(), now);
        }
        boolean allowLockTracking = !runtime.arbiter.home() && lockChoice != null;
        if (engine.recordSample(sample, allowLockTracking, choice != null, true, () -> choice)) {
            if (choice != null) app.trip.sample("generic/" + arbiterSource, sample.rssi(), choice.dbm(),
                    sample.atElapsedMs(), now, run.unlock() && !runtime.arbiter.blockUnlock()
                            && !runtime.chargingPaused() && !runtime.cabin.saving());
            long sid = currentSessionId();
            FeedbackDiagnosticProbes.recordBlePostWakeSample(
                    app, "GENERIC_KEY", sid, arbiterSource, sample.rssi());
            if (SOURCE_CONNECTION.equals(arbiterSource)) {
                FeedbackDiagnosticProbes.recordBlePostWakeKeyConnected(
                        app, "GENERIC_KEY", sid, FeedbackDiagnosticProbes.isKeyguardLockedSafe(this));
            }
            if (!screenOn && connectedRssi != null && connectedRssi.connected()
                    && connectedRssi.recheckApproach(engine, now)) {
                scheduleNow();
            }
            runtime.observeVerifiedKeySample(engine, sample.rssi(), sample.atElapsedMs());
            if (sample.rssi() > engine.farDbm() + 3) {
                probePolicy.onApproachSignalObserved();
                if (app.genericKey.lockMode() == GenericKeyEligibility.LockMode.SEPARATE_BUTTONS
                        && engine.activePolicy(ControlDirection.LOCK).signalBand() == GalaxyProximityPolicy.Band.NEAR) {
                    separateLockGuard.observeNearVehiclePresence(runtime.carAudioSustainedForDepartureAt(now));
                }
            }
            if (runtime.arbiter.home()) {
                if (lastUiPublishAt < 0L || now - lastUiPublishAt >= GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS) {
                    lastUiPublishAt = now;
                    publishStatus(now);
                }
                return;
            }
            quickNoticeRssi.receive(sample.rssi(), sample.atElapsedMs(), now);
            if (washPhase == GalaxyWashMode.WAIT_FOR_EXIT
                    && sample.atElapsedMs() >= washSampleFloor
                    && quickNoticeRssi.sustainedFarAt(now)) {
                app.washMode.departed();
                washPhase = 0L;
                scheduleNow();
            }
            if ("BEACON".equals(arbiterSource)) {
                engine.recordLateConnectionBroadcast(engine, sample, choice);
            } else if (SOURCE_CONNECTION.equals(arbiterSource) && gattConnected) {
                engine.offerLateConnectionUnlock(sample, choice, () -> gattConnected);
            }
            boolean watch = shouldWatchPocket(choice, now);
            pocket.observe(watch, sample.atElapsedMs(), now, sample.rssi() > engine.farDbm());
            if (watch) engine.recordPocketApproach(pocket.coveredSince(), now);
            else engine.clearPocketApproach();
            evaluate(now);
        }
    }

    private void onGattDisconnected(long now) {
        if (gattConnected && !runtime.carAudioConnected()) {
            maybeArmGattDisconnectLockGrace(now);
        }
        gattConnected = false;
        gattConnectedSinceMs = -1L;
        pocket.reset();
        refreshCoordinator.resetAll();
        engine.setAclConnected(false, now);
        engine.resetRangingAfterDisconnect(now);
        stopConnectedRssi();
        if (!runtime.hasPendingCarAudioDeparture()) {
            releaseWake();
        }
    }

    private boolean awaitingSameCardRefresh(GenericKeyAutomation.CardState card) {
        return card == GenericKeyAutomation.CardState.LOADING
                && app.widgets != null && app.widgets.showingPrimaryRefresh();
    }

    private void prepareDeparture(long now, boolean bluetoothAvailable) {
        LocalDateTime time = LocalDateTime.now();
        var plan = run.lock() ? chooseLockProfile(engine, time, chooseUnlockProfile(time)) : null;
        runtime.prepareDeparture(app, engine, plan, bluetoothAvailable && run.lock() && !manualOverride
                && manualDispatchSeq == app.actions.nonProximityDispatchSeq() && plan != null && !profiles.pausedByPlug(plan),
                now, "GENERIC_KEY", currentSessionId());
    }

    private void evaluate(long now) {
        if (runtime.arbiter.home()) {
            releaseWake();
            publishStatus(now);
            return;
        }
        long evalWall = System.currentTimeMillis();
        var time = LocalDateTime.now();
        var choice = chooseUnlockProfile(time);
        engine.selectPocketPlan(choice);
        engine.selectLockProfile(chooseLockProfile(engine, time, choice));

        if (manualDispatchSeq != app.actions.nonProximityDispatchSeq()) {
            manualDispatchSeq = app.actions.nonProximityDispatchSeq();
            manualOverride = true;
            runtime.clearCarAudioDeparture();
            ControlDirection manualLockDir = app.actions.lastNonProximityLockDirection();
            if (manualLockDir == ControlDirection.UNLOCK) runtime.rearmCarAudioDepartureLatch();
            else if (manualLockDir == ControlDirection.LOCK) runtime.latchCarAudioDepartureAttempt();
            refreshCoordinator.resetAll();
            var inProgress = engine.observed();
            if (inProgress != null) engine.recordUnlockEnd(inProgress, "其他车控操作已中断本轮解锁");
            engine.consumeProposal(ControlDirection.UNLOCK);
            engine.consumeProposal(ControlDirection.LOCK);
            engine.suppressPocketVisit(now);
            ControlDirection manualDir = app.actions.lastNonProximityLockDirection();
            if (manualDir == ControlDirection.LOCK) {
                runtime.arbiter.locked();
                engine.onLocalLockTriggered();
                separateLockGuard.onManualControl(ControlDirection.LOCK);
            } else if (manualDir == ControlDirection.UNLOCK) {
                engine.markUnlocked();
                separateLockGuard.onManualControl(ControlDirection.UNLOCK);
            } else {
                engine.clearStationaryLockSuppression();
            }
            pocket.reset();
        }
        SeparateButtonLockGuard.State prevSeparateState = separateLockGuard.state();
        separateLockGuard.observeConfirmedAbsence(engine.isInferredLocked());
        if (prevSeparateState != SeparateButtonLockGuard.State.LOCKED
                && separateLockGuard.state() == SeparateButtonLockGuard.State.LOCKED
                && app.widgets != null && app.widgets.primary() != null && app.actions != null) {
            app.actions.observeProximityInferredLocked(
                    app.widgets.primary().id,
                    app.widgets.primaryRevision(),
                    app.widgets.read() == null ? "" : app.widgets.read().motion(),
                    evalWall);
        }

        boolean statefulLockMode = app.genericKey.lockMode() == GenericKeyEligibility.LockMode.STATEFUL_SINGLE;
        if (statefulLockMode && app.genericKey.cardState() == GenericKeyAutomation.CardState.READY) {
            var snapshot = observeCurrentWidgetSnapshot(evalWall);
            if (snapshot.state() == KeyLockRefreshCoordinator.LockState.LOCKED) {
                runtime.arbiter.observeLocked(snapshot.observedWallMs());
            }
            if (runtime.arbiter.home()) {
                releaseWake();
                publishStatus(now);
                return;
            }
        }

        var displayPolicy = engine.activePolicy(run.lock() ? ControlDirection.LOCK : ControlDirection.UNLOCK);
        if (manualOverride && displayPolicy.visit() == GalaxyProximityPolicy.Visit.AWAY) {
            manualOverride = false;
        }

        if (!screenOn && choice != null && choice.pocketUnlock()
                && engine.isPocketSuppressed() && engine.sampleFresh(now)) {
            FeedbackDiagnosticProbes.recordBleLifecycle(
                    app, "GENERIC_KEY", currentSessionId(),
                    FeedbackDiagnosticProbes.MARKER_POCKET_SUPPRESSED,
                    "rssi=" + engine.lastRssi() + "dBm");
        }
        boolean watch = shouldWatchPocket(choice, now);
        pocket.update(watch, now);
        if (watch) engine.updatePocketCover(pocket.coveredSince());
        else engine.clearPocketApproach();
        if (statefulLockMode && engine.pocketUnlockDispatchWall() > 0L) {
            engine.updatePocketDepartureEvidence(pocketLockEvidence(evalWall), evalWall);
        }

        var proposal = engine.nextProposal(now);
        if ((app.washMode.blocked() || runtime.arbiter.blockUnlock())
                && proposal != null && proposal.direction() == ControlDirection.UNLOCK) {
            proposal = null;
        }
        proposal = runtime.filterProposalForInCabinAudio(proposal, runtime::clearKeyDisconnect);

        var previous = engine.observed();
        String ended = engine.observeProposal(proposal, now);
        if (previous != null && !ended.isEmpty()) {
            reportAction(actionLabel(previous), new ActionRouter.DispatchResult("blocked", ended));
        }

        if (proposal != null) {
            evaluateProposal(proposal, now, evalWall);
        } else {
            refreshCoordinator.clearProposalOnly();
            if (!runtime.cabin.saving() && statefulLockMode && !app.washMode.blocked() && !runtime.arbiter.blockUnlock()) {
                maybePreRefreshUnlockCard(now, time, app.genericKey.cardState());
            }
            evaluateDepartureAssist(now);
            if (!app.genericKey.current(run)) return;
        }

        if (engine.observed() != null || refreshCoordinator.inFlight()) runtime.cabin.interrupt();
        if (!isPassiveStandby(time)
                && (engine.sampleFresh(now)
                        || engine.observed() != null
                        || refreshCoordinator.inFlight()
                        || (gattConnected && connectedRssi != null && connectedRssi.measuring())
                        || (connectedRssi != null && connectedRssi.probeMode() && probePolicy.hasActiveWindow(now))
                        || runtime.cabin.recovering(now)
                || probePolicy.hasPendingNearYield(now)
                        || runtime.hasPendingCarAudioDeparture())) {
            keepAwakeForRanging(now);
        } else {
            releaseWake();
        }
        publishStatus(now);
    }

    private void evaluateProposal(GalaxyProximityPolicy.Proposal proposal, long now, long dispatchWall) {
        MiHomeNotificationListener.recoverIfNeeded(app);
        var card = app.genericKey.cardState();
        if (awaitingSameCardRefresh(card)) {
            engine.setWaitingReason("等待" + app.brand.name + "小组件同步车况");
            engine.markWaitingForLockReadback();
            return;
        }
        if (card != GenericKeyAutomation.CardState.READY) return;
        ControlDirection direction = proposal.direction();
        if (direction == ControlDirection.LOCK && runtime.suppressesAutoLockForInCabinAudio()) {
            refreshCoordinator.resetAll();
            return;
        }
        if (manualOverride || (direction == ControlDirection.LOCK ? !lockChoiceStillMatches()
                : engine.blocksUnlockProposal(proposal) || !unlockChoiceStillMatches(proposal.pocketUnlock()))) {
            refreshCoordinator.resetAll();
            if (!engine.blocksUnlockProposal(proposal)) {
                engine.recordUnlockEnd(proposal, manualOverride ? "其他车控操作已中断本轮解锁" : "当前解锁方案已变化");
            }
            engine.consumeProposal(proposal);
            return;
        }
        String action = actionLabel(proposal);
        if (vehicleDriving()) {
            refreshCoordinator.resetAll();
            String reason = "车辆显示行驶中，已跳过";
            engine.recordUnlockEnd(proposal, reason);
            engine.consumeProposal(proposal);
            reportAction(action, new ActionRouter.DispatchResult("blocked", reason));
            return;
        }

        boolean stateful = app.genericKey.lockMode() == GenericKeyEligibility.LockMode.STATEFUL_SINGLE;
        if (!stateful && direction == ControlDirection.LOCK) {
            SeparateButtonLockGuard.LockGate lockGate = separateLockGuard.evaluateLock(
                    engine.isInferredLocked(),
                    run.unlock() && chooseUnlockProfile(LocalDateTime.now()) != null,
                    dispatchWall);
            if (lockGate == SeparateButtonLockGuard.LockGate.WAIT_POST_UNLOCK_STABILIZE) {
                engine.setWaitingReason("刚完成靠近解锁，等待近车信号稳定");
                return;
            }
            if (lockGate != SeparateButtonLockGuard.LockGate.ALLOW) {
                refreshCoordinator.resetAll();
                engine.consumeProposal(proposal);
                return;
            }
        }
        if (!stateful && direction == ControlDirection.UNLOCK) {
            SeparateButtonLockGuard.UnlockGate gate = separateLockGuard.evaluateUnlock(
                    engine.isInferredLocked(),
                    runtime.carAudioConnected(),
                    run.lock() && lockChoiceStillMatches(),
                    dispatchWall);
            if (gate == SeparateButtonLockGuard.UnlockGate.SKIP_ALREADY_UNLOCKED_IN_CABIN) {
                refreshCoordinator.resetAll();
                engine.recordUnlockEnd(proposal, "车载蓝牙已连接且车辆已解锁，已跳过重复解锁");
                engine.consumeProposal(proposal);
                return;
            }
            if (gate == SeparateButtonLockGuard.UnlockGate.SKIP_ALREADY_UNLOCKED) {
                refreshCoordinator.resetAll();
                engine.recordUnlockEnd(proposal, "本轮解锁后尚未闭锁，已跳过重复解锁");
                engine.consumeProposal(proposal);
                return;
            }
            if (gate == SeparateButtonLockGuard.UnlockGate.WAIT_POST_LOCK_STABILIZE) {
                engine.setWaitingReason("刚完成离开上锁，等待离车信号稳定");
                return;
            }
        }
        ProximityMonitorRuntime.WidgetSnapshot snapshot = stateful
                ? observeCurrentWidgetSnapshot(dispatchWall)
                : ProximityMonitorRuntime.WidgetSnapshot.UNKNOWN;
        boolean currentWidgetLocked = snapshot.state() == KeyLockRefreshCoordinator.LockState.LOCKED
                || refreshCoordinator.preRefreshLockState() == KeyLockRefreshCoordinator.LockState.LOCKED;
        boolean immediateUnlock = stateful && GalaxyKeyLockDeliveryPolicy.allowImmediateUnlockWithoutStateCheck(
                app.actions.confirmations.switchStateCheckEnabled(), direction, false,
                currentWidgetLocked, engine.isInferredLocked(),
                refreshCoordinator.freshUnlockedDuringApproach(dispatchWall));
        if (stateful && !immediateUnlock && refreshCoordinator.shouldWaitWhileRefreshing(proposal, now)) {
            engine.setWaitingReason("正在主动刷新" + app.brand.name + "卡片车况");
            engine.markWaitingForLockReadback();
            return;
        }
        boolean allowStale = stateful
                && (immediateUnlock || refreshCoordinator.canFallbackAfterRefresh(proposal, now));
        boolean widgetStaleAllowed = stateful && allowStale && refreshCoordinator.canFallbackToStaleState(
                direction, true, false, engine.isInferredLocked(), dispatchWall);
        boolean allowInferredStaleUnlock = widgetStaleAllowed && engine.isInferredLocked();
        if (stateful && direction == ControlDirection.UNLOCK
                && refreshCoordinator.freshUnlockedDuringApproach(dispatchWall)) {
            refreshCoordinator.resetAll();
            engine.recordUnlockEnd(proposal, "本次接近期间小组件已显示解锁");
            engine.consumeProposal(proposal);
            return;
        }

        var requestedRun = run;
        var requestedEngine = engine;
        long selectionRevision = profiles.selectionRevision();
        long dispatchSequence = app.actions.nonProximityDispatchSeq();
        long rangingRevision = engine.rangingRevision();
        long chargingSequence = runtime.chargingSuppressions();
        int departureDbm = proposal.pocketDeparture() ? engine.pocketDepartureDbm() : Integer.MIN_VALUE;
        boolean staleUnlockFallback = stateful && direction == ControlDirection.UNLOCK && widgetStaleAllowed
                && (allowInferredStaleUnlock || needsStaleUnlockFallback(proposal, dispatchWall, now));

        LocalDateTime evalTime = LocalDateTime.now();
        var result = app.actions.executeGenericAutoLock(
                requestedRun,
                direction,
                stateful && (proposal.approachFallback() || proposal.pocketUnlock() || proposal.pocketResume() || proposal.lateConnection()),
                stateful ? proposal.minimumLockObservedAt(dispatchWall, now) : 0L,
                () -> eligible(proposal, now) && hasPocketDepartureEvidence(proposal, stateful, dispatchWall)
                        && engine.isProposalValid(direction, run.id(), now, proposal, evalTime),
                () -> app.genericKey.current(requestedRun) && run == requestedRun && engine == requestedEngine
                        && selectionRevision == profiles.selectionRevision()
                        && chargingSequence == runtime.chargingSuppressions()
                        && dispatchSequence == app.actions.nonProximityDispatchSeq()
                        && eligible(proposal, SystemClock.elapsedRealtime())
                        && canConfirmProposal(proposal, rangingRevision, departureDbm, widgetStaleAllowed,
                                allowInferredStaleUnlock, stateful),
                widgetStaleAllowed,
                false,
                allowInferredStaleUnlock);

        engine.recordDispatch(direction, result.state());
        if ("waiting".equals(result.state())) {
            engine.setWaitingReason(result.note());
            return;
        }
        if ("readback".equals(result.state())) {
            if (stateful && app.widgets != null && refreshCoordinator.rejectedExpiredFallback(
                    proposal, now, dispatchWall, app.widgets.cachedLockObservedAt(dispatchWall))) {
                engine.recordExpiredLockState();
            }
            if (stateful && direction == ControlDirection.UNLOCK && allowStale) {
                engine.setWaitingReason(refreshCoordinator.inFlight()
                        ? "正在主动刷新" + app.brand.name + "卡片车况" : result.note());
                engine.markWaitingForLockReadback();
                return;
            }
            triggerProposalRefresh(requestedRun, proposal, now, snapshot);
            engine.setWaitingReason(result.note());
            engine.markWaitingForLockReadback();
            return;
        }

        refreshCoordinator.resetAll();
        boolean delivered = "dispatched".equals(result.state());
        if (delivered && staleUnlockFallback) {
            engine.recordStaleUnlockFallback(proposal);
            if (immediateUnlock) {
                app.appendEvent("免状态确认已直发解锁", app.brand.name + "已关闭开关状态确认，按"
                        + (allowInferredStaleUnlock ? "离车推算闭锁" : "卡片当前「已锁」") + "状态即刻点按解锁", false);
            } else {
                app.appendEvent("刷新超时已降级解锁", app.brand.name + "卡片刷新较慢，已按"
                        + (allowInferredStaleUnlock ? "离车推算闭锁" : "刷新前「已锁」") + "状态点按解锁", false);
            }
        }
        if (!delivered) engine.recordUnlockEnd(proposal, result.note());
        if (delivered && proposal.pocketUnlock()) {
            long unlockedAt = SystemClock.elapsedRealtime();
            engine.markPocketUnlocked(proposal, unlockedAt, dispatchWall, stateful);
            engine.onUnlockCompleted();
            runtime.rearmCarAudioDepartureLatch();
            if (!stateful) separateLockGuard.onAutoUnlockDispatched(dispatchWall);
            if (connectedRssi != null && connectedRssi.probeMode() && connectedRssi.connected()) {
                probePolicy.requestPostUnlockYield(unlockedAt);
            }
        } else {
            engine.consumeProposal(proposal);
            if (direction == ControlDirection.UNLOCK && (delivered || "satisfied".equals(result.state()))) {
                runtime.rearmCarAudioDepartureLatch();
                if (delivered) {
                    engine.markUnlocked();
                    engine.onUnlockCompleted();
                    if (connectedRssi != null && connectedRssi.probeMode() && connectedRssi.connected()) {
                        probePolicy.requestPostUnlockYield(SystemClock.elapsedRealtime());
                    }
                }
                if (!stateful) separateLockGuard.onAutoUnlockDispatched(dispatchWall);
            }
        }
        if (direction == ControlDirection.LOCK && (delivered || "satisfied".equals(result.state()))) {
            long lockWall = System.currentTimeMillis();
            long lockElapsed = SystemClock.elapsedRealtime();
            boolean hadCarAudioDeparture = runtime.hasPendingCarAudioDeparture() || runtime.carAudioConnected();
            if (engine.recordAutoLockOutcome(delivered, hadCarAudioDeparture, lockElapsed)) {
                runtime.arbiter.lockResult("satisfied".equals(result.state()), lockWall, lockElapsed);
                runtime.latchCarAudioDepartureAttempt();
            }
            if (!stateful) separateLockGuard.onAutoLockDispatched(lockWall, delivered);
            runtime.clearCarAudioDeparture();
        }
        boolean quietDuplicateSatisfied = direction == ControlDirection.LOCK
                && "satisfied".equals(result.state())
                && engine.consumeDuplicateSatisfiedLockLog();
        reportAction(action, result, quietDuplicateSatisfied);
        if ((proposal.pocketUnlock() || proposal.pocketResume() || proposal.pocketDeparture() || proposal.lateConnection())
                && "unknown".equals(result.state())) {
            app.genericKey.clearMonitoringIntent();
            stop("自动控锁结果未知，请核对实车后重新开始监测");
        }
    }

    private void maybePreRefreshUnlockCard(long now, LocalDateTime time, GenericKeyAutomation.CardState card) {
        if (manualOverride || manualDispatchSeq != app.actions.nonProximityDispatchSeq() || app.widgets == null) {
            return;
        }
        boolean unlockActive = run.unlock() && profiles.canUnlockAt(time) && window.phase() == KeyRangingWindow.Phase.ACTIVE;
        boolean quickNoticeApproaching = app.genericKey.nearQuickNoticeEnabled()
                && !app.genericKey.noticeDismissed()
                && quickNoticeRssi.hasFreshSample(now)
                && (quickNoticeRssi.signalBand() == GalaxyProximityPolicy.Band.NEAR || quickNoticeRssi.approachingNear(now));
        boolean signatureReady = card == GenericKeyAutomation.CardState.READY;
        boolean controlReady = app.actions.controlPause() == ActionRouter.ControlPause.NONE && !vehicleDriving();
        if (!GalaxyKeyLockDeliveryPolicy.canStartPreRefresh(
                unlockActive || quickNoticeApproaching,
                unlockActive && engine.unlockPathChosenThisApproach(),
                signatureReady, controlReady,
                engine.shouldPreRefreshForUnlock(now) || quickNoticeApproaching,
                refreshCoordinator.inFlight(), refreshCoordinator.lastPreRefreshStartedAtMs(), now)) {
            return;
        }
        long nowWall = System.currentTimeMillis();
        if (!app.widgets.checkGenericAutomaticLock(nowWall, ControlDirection.UNLOCK, null, false).needsRefresh()) {
            return;
        }
        ProximityMonitorRuntime.WidgetSnapshot snapshot = observeCurrentWidgetSnapshot(nowWall);
        boolean stateful = app.genericKey.lockMode() == GenericKeyEligibility.LockMode.STATEFUL_SINGLE;
        boolean currentLocked = snapshot.state() == KeyLockRefreshCoordinator.LockState.LOCKED
                || refreshCoordinator.preRefreshLockState() == KeyLockRefreshCoordinator.LockState.LOCKED;
        if (!quickNoticeApproaching && GalaxyKeyLockDeliveryPolicy.allowImmediateUnlockWithoutStateCheck(
                app.actions.confirmations.switchStateCheckEnabled(), ControlDirection.UNLOCK, !stateful,
                currentLocked, engine.isInferredLocked(), refreshCoordinator.freshUnlockedDuringApproach(nowWall))) {
            return;
        }
        var requestedRun = run;
        long token = refreshCoordinator.startPreRefresh(
                now, engine.currentApproachStartedWallMs(), snapshot.state(), snapshot.observedWallMs());
        app.actions.refresh((state, note) -> {
            var latest = observeCurrentWidgetSnapshot(System.currentTimeMillis());
            refreshCoordinator.complete(token, ProximityMonitorRuntime.refreshSatisfiedUnlockReadback(
                    state, latest.state(), latest.observedWallMs(), engine.currentApproachStartedWallMs()));
            if (app.genericKey.current(requestedRun) && run == requestedRun) scheduleNow();
        });
    }

    private boolean needsStaleUnlockFallback(GalaxyProximityPolicy.Proposal proposal, long wall, long elapsed) {
        if (app.widgets == null) return false;
        var strict = app.widgets.checkGenericAutomaticLock(wall, ControlDirection.UNLOCK, null, false);
        if (strict.needsRefresh()) return true;
        return proposal.lateConnection() && strict.observedAt() < proposal.minimumLockObservedAt(wall, elapsed);
    }

    private void triggerProposalRefresh(GenericKeyAutomation.Run expectedRun,
                                        GalaxyProximityPolicy.Proposal proposal,
                                        long now,
                                        ProximityMonitorRuntime.WidgetSnapshot snapshot) {
        long token = refreshCoordinator.startOrAdoptProposalRefresh(
                proposal, now, engine.currentApproachStartedWallMs(), snapshot.state(), snapshot.observedWallMs());
        if (token == 0L) return;
        app.actions.refresh((state, note) -> {
            boolean satisfied = "refreshed".equals(state);
            if (satisfied) {
                var latest = observeCurrentWidgetSnapshot(System.currentTimeMillis());
                if (proposal.direction() == ControlDirection.UNLOCK) {
                    satisfied = ProximityMonitorRuntime.refreshSatisfiedUnlockReadback(
                            state, latest.state(), latest.observedWallMs(), engine.currentApproachStartedWallMs());
                } else if (proposal.direction() == ControlDirection.LOCK
                        && app.genericKey.lockMode() == GenericKeyEligibility.LockMode.STATEFUL_SINGLE
                        && latest.state() == KeyLockRefreshCoordinator.LockState.LOCKED
                        && engine.observed() == null
                        && !runtime.hasPendingCarAudioDeparture()
                        && !runtime.carAudioConnected()) {
                    engine.onConfirmedWidgetAlreadyLocked(SystemClock.elapsedRealtime());
                }
            }
            refreshCoordinator.complete(token, satisfied);
            if (app.genericKey.current(expectedRun) && run == expectedRun) scheduleNow();
        });
    }

    private void maybeArmGattDisconnectLockGrace(long now) {
        if (!run.lock() || manualOverride || !app.genericKey.matchesWidget() || vehicleDriving()
                || runtime.suppressesAutoLockForInCabinAudio()) {
            return;
        }
        var time = LocalDateTime.now();
        var lockPlan = chooseLockProfile(engine, time, chooseUnlockProfile(time));
        runtime.armKeyDisconnect(app, engine, lockPlan, now);
        if (lockPlan != null && app.actions != null) {
            app.actions.prewarmProximityJumpIfNeeded();
        }
    }

    private void evaluateDepartureAssist(long now) {
        PowerOffDepartureGuard guard = runtime.departure();
        if (guard == null) return;
        if (run.lock() && app.actions != null) {
            app.actions.prewarmProximityJumpIfNeeded();
        }
        switch (runtime.evaluateDeparture(app, engine, now)) {
            case NONE, WAIT_FOR_GRACE, WAIT_WALK_AWAY, DEFERRED_DOOR_AJAR, ABANDON -> { return; }
            case HANDOFF_TO_BLE_NEAR -> {
                app.appendEvent("离车保护", "检测到无感钥匙仍在近场，交由近距远离测距接管上锁", false);
            }
            case TRIGGER_DEPARTURE_LOCK -> {
                var time = LocalDateTime.now();
                var lockPlan = chooseLockProfile(engine, time, chooseUnlockProfile(time));
                if (!run.lock() || manualOverride || lockPlan == null || !Objects.equals(lockPlan, guard.plan)
                        || (guard.gatt() && gattConnected) || profiles.pausedByPlug(lockPlan)
                        || app.genericKey.cardState() != GenericKeyAutomation.CardState.READY
                        || vehicleDriving()) {
                    runtime.clearCarAudioDeparture();
                    return;
                }
                if (app.genericKey.lockMode() == GenericKeyEligibility.LockMode.SEPARATE_BUTTONS) {
                    SeparateButtonLockGuard.LockGate lockGate = separateLockGuard.evaluateLock(
                            engine.isInferredLocked(),
                            run.unlock() && chooseUnlockProfile(time) != null,
                            System.currentTimeMillis());
                    if (lockGate == SeparateButtonLockGuard.LockGate.WAIT_POST_UNLOCK_STABILIZE) return;
                    if (lockGate != SeparateButtonLockGuard.LockGate.ALLOW) {
                        runtime.latchCarAudioDepartureAttempt();
                        runtime.clearCarAudioDeparture();
                        return;
                    }
                }
                if (runtime.carAudioRefreshInFlight()) return;
                var requestedRun = run;
                long selectionRevision = profiles.selectionRevision();
                long expectedManualSeq = app.actions.nonProximityDispatchSeq();
                var result = app.actions.executeGenericAutoLock(
                        requestedRun,
                        ControlDirection.LOCK,
                        false,
                        0L,
                        () -> runtime.canDispatchDeparture(app, guard)
                                && (!guard.gatt() || !gattConnected) && !profiles.pausedByPlug(lockPlan)
                                && !automationBlockedByEnvironment()
                                && !runtime.suppressesAutoLockForInCabinAudio()
                                && app.genericKey.current(requestedRun) && run == requestedRun
                                && !manualOverride && !vehicleDriving(),
                        () -> runtime.canDispatchDeparture(app, guard)
                                && (!guard.gatt() || !gattConnected) && !profiles.pausedByPlug(lockPlan)
                                && !automationBlockedByEnvironment()
                                && !runtime.suppressesAutoLockForInCabinAudio()
                                && app.genericKey.current(requestedRun) && run == requestedRun
                                && selectionRevision == profiles.selectionRevision()
                                && expectedManualSeq == app.actions.nonProximityDispatchSeq()
                                && !vehicleDriving(),
                        false,
                        true,
                        false);
                if ("waiting".equals(result.state())) return;
                if ("readback".equals(result.state())) {
                    if (runtime.canStartCarAudioRefresh()) {
                        runtime.beginCarAudioRefresh();
                        app.actions.refresh((state, note) -> {
                            if (runtime.departure() != guard) return;
                            runtime.finishCarAudioRefresh();
                            if (app.genericKey.current(requestedRun) && run == requestedRun) scheduleNow();
                        });
                    }
                    return;
                }
                runtime.finishDepartureDispatch(guard, result.state());
                if ("dispatched".equals(result.state()) || "satisfied".equals(result.state())) {
                    long lockWall = System.currentTimeMillis();
                    engine.suppressPocketVisit(SystemClock.elapsedRealtime());
                    runtime.arbiter.lockResult("satisfied".equals(result.state()),
                            lockWall, SystemClock.elapsedRealtime());
                    engine.onLocalLockTriggered();
                    if (app.genericKey.lockMode() == GenericKeyEligibility.LockMode.SEPARATE_BUTTONS) {
                        separateLockGuard.onAutoLockDispatched(lockWall, "dispatched".equals(result.state()));
                    }
                }
                reportAction(guard.gatt() ? "离车断连上锁" : "车机蓝牙断连上锁", result);
            }
        }
    }

    private void publishStatus(long now) {
        boolean fresh = engine.sampleFresh(now);
        boolean connectedSample = fresh && SOURCE_CONNECTION.equals(activeSampleSource)
                && (gattConnected || (connectedRssi != null && connectedRssi.connected()));
        LocalDateTime time = LocalDateTime.now();
        boolean unlockInWindow = run.unlock() && !app.washMode.blocked() && profiles.canUnlockAt(time);
        var noticePolicy = noticeSignal(unlockInWindow, run.lock());
        var signal = fresh ? BluetoothKeyDisplay.signal(engine, now, connectedSample || gattConnected,
                unlockInWindow, engine.lockProfile() != null,
                noticePolicy.hasFreshSample(now) ? noticePolicy.signalBand() : null) : null;
        var choice = chooseUnlockProfile(time);
        String status;
        if (window.phase() == KeyRangingWindow.Phase.PAUSED) {
            status = window.wake() == null ? "暂无启用的解锁时段" : "等待下一解锁时段";
        } else if (window.phase() == KeyRangingWindow.Phase.PREPARING) {
            status = "解锁时段即将开始 · 正在提前扫描";
        } else if (awaitingSameCardRefresh(app.genericKey.cardState())) {
            status = "等待" + app.brand.name + "小组件回传车况";
        } else if (runtime.cabin.saving()) {
            status = runtime.cabin.status();
        } else if (runtime.carAudioConnected()) {
            status = ProximityMonitorRuntime.CAR_AUDIO_IN_CABIN_STATUS;
            if (fresh) {
                status += "\n" + BluetoothKeyDisplay.distanceStatus(engine, now, false, unlockInWindow);
            }
        } else if (runtime.hasPendingCarAudioDeparture()) {
            status = runtime.pendingDepartureStatus();
        } else if (fresh) {
            status = BluetoothKeyDisplay.distanceStatus(engine, now, run.lock(), unlockInWindow);
        } else if (gattConnected) {
            status = "无感钥匙已连接，等待距离信号";
        } else if (app.genericKey.cardState() == GenericKeyAutomation.CardState.LOADING) {
            status = "等待顶部小组件加载车辆信息";
        } else {
            GenericKeyAutomation.UnverifiedCandidateHint candidateHint =
                    app.genericKey.recentUnverifiedCandidate(now);
            status = candidateHint != null
                    ? GenericKeyAutomation.formatUnverifiedCandidateStatus(candidateHint)
                    : (screenOn ? "正在监测中，等待无感钥匙信号" : "息屏监测中，等待无感钥匙信号");
        }
        if (app.washMode.blocked()) {
            status = "洗车已结束 · 确认远离后恢复靠近解锁";
        } else if (window.phase() == KeyRangingWindow.Phase.ACTIVE && !runtime.arbiter.status().isEmpty()) {
            status = runtime.arbiter.status();
        }
        String shizukuStandby = app.genericKey.shizukuRuntimeStandbyHint();
        if (!shizukuStandby.isEmpty()) {
            status = shizukuStandby + (status == null || status.isEmpty() ? "" : "\n" + status);
        }
        String placeWifi = runtime.effectivePlaceWifiSsid();
        GalaxyUnlockProfiles.Point placePoint = runtime.effectivePlacePoint();
        String profile = BluetoothKeyDisplay.planMatchStatus(ControlDirection.UNLOCK, run.unlock(), profiles,
                choice, placePoint, placeWifi, runtime.location(), this, time);
        StringBuilder details = new StringBuilder(status).append("\n解锁方案 · ").append(profile);
        if (run.lock()) {
            details.append("\n上锁方案 · ").append(BluetoothKeyDisplay.planMatchStatus(ControlDirection.LOCK,
                    true, profiles, chooseLockProfile(engine, time, choice), placePoint, placeWifi,
                    runtime.location(), this, time));
        }
        String carAudioDetail = runtime.carAudioBindingDetailLine(app.genericKey.profile().carAudioAddress());
        if (!carAudioDetail.isEmpty()) details.append('\n').append(carAudioDetail);
        if (!fresh && connectedRssi != null
                && ((connectedRssi.measuring() && !connectedRssi.connected())
                        || connectedRssi.hasAuthRejectBackoff(now))) {
            details.append("\n连接态测距 · ").append(connectedRssi.status());
        }
        if (!broadcast.error().isEmpty()) {
            details.append('\n').append(broadcast.error());
        }
        var effective = engine.effectiveUnlockProfile();
        if (run.unlock() && effective != null && !effective.equals(choice)) {
            details.append("\n本轮使用 · ").append(BluetoothKeyDisplay.profileLabel(effective));
        }
        if (!lastAction.isEmpty()) {
            details.append('\n').append(lastAction);
        }
        if (choice != null && choice.pocketUnlock()) {
            details.append("\n口袋靠近解锁 · ").append(pocket.status(now));
        }
        updateQuickControlNotice(now, time, unlockInWindow);
        app.genericKey.report(run, details.toString(), broadcast.state(), signal,
                List.of(), engine.recentTransitions());
    }

    private String currentBrandLabel() {
        return app == null || app.brand == null ? "通用" : app.brand.name;
    }

    private void hideQuickControlNotice() {
        liveIsland.clear(this);
    }

    private boolean isPhoneLocked() {
        var keyguard = getSystemService(android.app.KeyguardManager.class);
        return !screenOn || keyguard == null || keyguard.isKeyguardLocked() || keyguard.isDeviceLocked();
    }

    private GalaxyProximityPolicy noticeSignal(boolean unlockInWindow, boolean lockOn) {
        return unlockInWindow && engine.effectiveUnlockProfile() != null
                ? engine.activePolicy(ControlDirection.UNLOCK)
                : lockOn ? engine.activePolicy(ControlDirection.LOCK) : quickNoticeRssi;
    }

    private boolean currentNearSignal(long now) {
        boolean unlockInWindow = run != null && run.unlock() && !app.washMode.blocked()
                && profiles.canUnlockAt(LocalDateTime.now());
        var signal = app.washMode.active() ? quickNoticeRssi
                : noticeSignal(unlockInWindow, run != null && run.lock());
        return signal.hasFreshSample(now) && signal.signalBand() == GalaxyProximityPolicy.Band.NEAR;
    }

    private void updateQuickControlNotice(long now, LocalDateTime time, boolean unlockInWindow) {
        var cardState = app.genericKey.cardState();
        if (!app.genericKey.nearQuickNoticeEnabled() || app.genericKey.noticeDismissed()
                || runtime.chargingPaused() || runtime.environmentPaused()
                || (cardState != GenericKeyAutomation.CardState.READY
                    && !(runtime.departure() != null && awaitingSameCardRefresh(cardState)))) {
            hideQuickControlNotice();
            return;
        }
        if (liveIsland.updateDeparture(this, currentBrandLabel(), run.id(), runtime.departure())) return;
        GalaxyProximityPolicy signal = noticeSignal(unlockInWindow, run.lock());
        boolean fresh = engine.sampleFresh(now) && signal.hasFreshSample(now)
                && signal.signalBand() != null
                && signal.smoothedRssi() != Integer.MIN_VALUE;
        if (!fresh && (!gattConnected || !profiles.hasActiveNoticePlan(
                run.unlock(), run.lock(), runtime.effectivePlacePoint(), runtime.effectivePlaceWifiSsid(), time))) {
            hideQuickControlNotice();
            return;
        }
        if (now >= quickControlFeedbackUntilMs) quickControlFeedback = "";
        var band = fresh ? signal.signalBand() : null;
        boolean connectedSample = fresh && SOURCE_CONNECTION.equals(activeSampleSource)
                && (gattConnected || (connectedRssi != null && connectedRssi.connected()));
        String body = fresh ? new GalaxyProximity.Signal(connectedSample || gattConnected,
                engine.lastRssi(), band).label() : "蓝牙已连接 · 等待测距";
        liveIsland.update(this, currentBrandLabel(), band, signal.smoothedRssi(), body,
                quickControlFeedback, true, run.id());
    }

    @SuppressLint("MissingPermission")
    private void evaluateWash(long now, GenericKeyAutomation.CardState card) {
        engine.recordGate(ProximityMonitorRuntime.GateOutcome.ACTIVE, false, true);
        BluetoothManager btManager = getSystemService(BluetoothManager.class);
        BluetoothAdapter btAdapter = btManager == null ? null : btManager.getAdapter();
        boolean canRange = app.genericKey.nearQuickNoticeEnabled() && !app.genericKey.noticeDismissed()
                && !runtime.chargingPaused()
                && btAdapter != null && btAdapter.isEnabled()
                && card == GenericKeyAutomation.CardState.READY;
        if (canRange) {
            String liveGattAddress = filterExternalGattAddress(app.genericKey.connectedGattKeyAddress(), now);
            gattConnected = !liveGattAddress.isEmpty();
            boolean connectedFresh = gattConnected && connectedRssi != null && connectedRssi.connected()
                    && SOURCE_CONNECTION.equals(activeSampleSource) && quickNoticeRssi.hasFreshSample(now);
            if (connectedFresh) {
                broadcast.pause(GalaxyProximity.ScanState.CONNECTED);
            } else {
                broadcast.update(now, false, false, screenOn, this::recordBroadcast);
            }
            updateConnectedRssi(btAdapter, now, liveGattAddress, false);
        } else {
            broadcast.pause(GalaxyProximity.ScanState.PAUSED);
            stopConnectedRssi();
        }
        boolean fresh = canRange && quickNoticeRssi.hasFreshSample(now);
        String status = "洗车模式 · 自动解闭锁已暂停";
        app.genericKey.report(run, status, GalaxyProximity.ScanState.PAUSED, null,
                List.of(), engine.recentTransitions());
        if (app.genericKey.nearQuickNoticeEnabled() && !app.genericKey.noticeDismissed() && !runtime.chargingPaused()) {
            if (now >= quickControlFeedbackUntilMs) quickControlFeedback = "";
            liveIsland.update(this, currentBrandLabel(),
                    fresh ? quickNoticeRssi.signalBand() : null,
                    fresh ? quickNoticeRssi.smoothedRssi() : 0,
                    washPhase == GalaxyWashMode.MANUAL ? "自动解闭锁已暂停 · 手动恢复" : "自动解闭锁已暂停",
                    quickControlFeedback,
                    fresh && card == GenericKeyAutomation.CardState.READY,
                    run.id(),
                    Math.max(0, washPhase));
        } else {
            hideQuickControlNotice();
        }
        long delay = washPhase != GalaxyWashMode.MANUAL
                ? Math.min(WASH_IDLE_TICK_MS, Math.max(1L, washPhase - System.currentTimeMillis()))
                : WASH_IDLE_TICK_MS;
        main.removeCallbacks(tick);
        main.postDelayed(tick, delay);
    }

    private void executeQuickIslandControl(Intent intent) {
        long now = SystemClock.elapsedRealtime();
        if (run == null) return;
        ControlDirection direction = liveIsland.consume(intent, run.id());
        if (direction == null) return;
        if (now < nextIslandControlAt || isPhoneLocked() || runtime.environmentPaused()
                || automationBlockedByEnvironment()
                || !app.genericKey.current(run) || !app.genericKey.nearQuickNoticeEnabled()
                || (!app.washMode.active() && !engine.sampleFresh(now))
                || !currentNearSignal(now)
                || app.genericKey.cardState() != GenericKeyAutomation.CardState.READY) {
            hideQuickControlNotice();
            scheduleNow();
            return;
        }
        nextIslandControlAt = now + 2_000L;
        ActionRouter.DispatchResult result = app.actions.executeGenericQuickNoticeControl(run, direction);
        boolean warning = "blocked".equals(result.state()) || "unknown".equals(result.state());
        if (warning) {
            String label = direction == ControlDirection.UNLOCK ? "通知解锁" : "通知上锁";
            app.note(label, result.note(), true);
        }
        quickControlFeedback = result.note();
        quickControlFeedbackUntilMs = SystemClock.elapsedRealtime() + QUICK_FEEDBACK_DURATION_MS;
        scheduleNow();
    }

    private boolean unlockChoiceStillMatches(boolean pocketUnlock) {
        var now = LocalDateTime.now();
        if (pocketUnlock) {
            return window.phase() == KeyRangingWindow.Phase.ACTIVE
                    && engine.unlockSelectionRevision() == profiles.selectionRevision()
                    && engine.matchesPocketApproach(chooseUnlockProfile(now), pocket.coveredSince());
        }
        var choice = engine.activePolicy(ControlDirection.UNLOCK).sensitivity();
        var current = profiles.choose(runtime.effectivePlacePoint(), runtime.effectivePlaceWifiSsid(), now);
        if (engine.unlockSelectionRevision() != profiles.selectionRevision() || current == null
                || profiles.pausedByPlug(choice)) {
            return false;
        }
        if (choice.activeAt(now) && Objects.equals(choice, current)) return true;
        return choice.fallback() && !current.fallback() && current.activeAt(now)
                && engine.smoothedRssi(ControlDirection.UNLOCK) >= current.dbm()
                && engine.activePolicy(ControlDirection.UNLOCK).medianRssi() >= current.dbm();
    }

    private GalaxyUnlockProfiles.Choice chooseUnlockProfile(LocalDateTime time) {
        return run.unlock()
                ? profiles.choose(runtime.effectivePlacePoint(), runtime.effectivePlaceWifiSsid(), time)
                : null;
    }

    private GalaxyUnlockProfiles.Choice chooseLockProfile(CarProximityEngine distance, LocalDateTime time,
                                                         GalaxyUnlockProfiles.Choice unlock) {
        if (!run.lock()) return null;
        return profiles.chooseLock(runtime.effectivePlacePoint(), runtime.effectivePlaceWifiSsid(), time, unlock,
                unlock == null ? null : distance.effectiveUnlockProfile());
    }

    private boolean lockChoiceStillMatches() {
        var time = LocalDateTime.now();
        var choice = engine.lockProfile();
        return choice != null && choice.equals(chooseLockProfile(engine, time, chooseUnlockProfile(time)));
    }

    private boolean eligible(GalaxyProximityPolicy.Proposal proposal, long nowElapsedMs) {
        ControlDirection direction = proposal.direction();
        return !app.washMode.active()
                && !automationBlockedByEnvironment()
                && !runtime.arbiter.home()
                && (direction == ControlDirection.LOCK || (!app.washMode.blocked() && !runtime.arbiter.blockUnlock()))
                && (direction != ControlDirection.LOCK || !runtime.suppressesAutoLockForInCabinAudio())
                && app.genericKey.current(run) && run.enabled(direction) && !manualOverride
                && (!(proposal.pocketUnlock() || proposal.pocketResume() || proposal.lateConnection())
                        || manualDispatchSeq == app.actions.nonProximityDispatchSeq())
                && engine.sampleFresh(nowElapsedMs) && !vehicleDriving()
                && (direction == ControlDirection.LOCK ? lockChoiceStillMatches() : unlockChoiceStillMatches(proposal.pocketUnlock()));
    }

    private boolean shouldWatchPocket(GalaxyUnlockProfiles.Choice choice, long now) {
        return !runtime.cabin.saving() && choice != null && choice.pocketUnlock() && window.phase() == KeyRangingWindow.Phase.ACTIVE
                && !manualOverride && manualDispatchSeq == app.actions.nonProximityDispatchSeq()
                && engine.pocketMonitoring(now);
    }

    private GalaxyKeyLockDeliveryPolicy.LockEvidence pocketLockEvidence(long nowWall) {
        return pocketLockEvidence(nowWall, null);
    }

    private GalaxyKeyLockDeliveryPolicy.LockEvidence pocketLockEvidence(long nowWall, ControlDirection allowStaleDirection) {
        if (!app.genericKey.matchesWidget() || app.widgets == null) {
            return GalaxyKeyLockDeliveryPolicy.LockEvidence.UNKNOWN;
        }
        var check = app.widgets.checkGenericAutomaticLock(nowWall, null, allowStaleDirection, false);
        return check.locked() == null ? GalaxyKeyLockDeliveryPolicy.LockEvidence.UNKNOWN
                : new GalaxyKeyLockDeliveryPolicy.LockEvidence(true, check.locked(), check.observedAt());
    }

    private boolean hasPocketDepartureEvidence(GalaxyProximityPolicy.Proposal proposal, boolean stateful, long wall) {
        if (!proposal.pocketDeparture()) return true;
        if (!stateful) return manualDispatchSeq == app.actions.nonProximityDispatchSeq();
        return manualDispatchSeq == app.actions.nonProximityDispatchSeq()
                && GalaxyKeyLockDeliveryPolicy.confirmsUnlockedAfter(
                        pocketLockEvidence(wall, null), engine.pocketUnlockDispatchWall(), wall);
    }

    private ProximityMonitorRuntime.WidgetSnapshot observeCurrentWidgetSnapshot(long nowWall) {
        if (!app.genericKey.matchesWidget() || app.widgets == null) {
            return ProximityMonitorRuntime.WidgetSnapshot.UNKNOWN;
        }
        var check = app.widgets.checkGenericAutomaticLock(nowWall, null, null, false);
        KeyLockRefreshCoordinator.LockState freshState = KeyLockRefreshCoordinator.LockState.UNKNOWN;
        long freshAt = 0L;
        if (check.locked() != null && check.observedAt() > 0L) {
            freshState = check.locked()
                    ? KeyLockRefreshCoordinator.LockState.LOCKED
                    : KeyLockRefreshCoordinator.LockState.UNLOCKED;
            freshAt = check.observedAt();
        }
        var cachedLocked = app.widgets.checkGenericAutomaticLock(nowWall, ControlDirection.UNLOCK, ControlDirection.UNLOCK, false);
        boolean hasCachedLocked = cachedLocked.target() != null
                && Boolean.TRUE.equals(cachedLocked.locked())
                && cachedLocked.observedAt() > 0L;
        return ProximityMonitorRuntime.reconcileWidgetLock(
                refreshCoordinator, engine, freshState, freshAt, app.widgets.liveLockEventAt(),
                hasCachedLocked, cachedLocked.observedAt());
    }

    private boolean canConfirmProposal(GalaxyProximityPolicy.Proposal proposal,
                                       long rangeRevision,
                                       int departureDbm,
                                       boolean allowStale,
                                       boolean allowInferredStaleUnlock,
                                       boolean stateful) {
        if (proposal.pocketUnlock()) {
            return engine.canConfirmPocketUnlock(proposal, chooseUnlockProfile(LocalDateTime.now()),
                    pocket.coveredSince(), SystemClock.elapsedRealtime());
        }
        var policy = engine.activePolicy(proposal.direction());
        if (proposal.pocketResume() && engine.rangingRevision() != rangeRevision) return false;
        if (stateful && proposal.lateConnection()) {
            long wall = System.currentTimeMillis();
            boolean fallbackUnlock = allowStale && proposal.direction() == ControlDirection.UNLOCK;
            if (fallbackUnlock && allowInferredStaleUnlock) {
                if (engine.rangingRevision() != rangeRevision
                        || refreshCoordinator.freshUnlockedDuringApproach(wall)
                        || app.widgets == null
                        || app.widgets.checkGenericAutomaticLock(wall, ControlDirection.UNLOCK, ControlDirection.UNLOCK, true).target() == null) {
                    return false;
                }
            } else {
                var evidence = pocketLockEvidence(wall, fallbackUnlock ? ControlDirection.UNLOCK : null);
                if (engine.rangingRevision() != rangeRevision || !evidence.known() || !evidence.locked()) return false;
                if (!fallbackUnlock && evidence.observedWallMs() < proposal.minimumLockObservedAt(wall, SystemClock.elapsedRealtime())) {
                    return false;
                }
            }
        }
        if (proposal.pocketDeparture() && (engine.rangingRevision() != rangeRevision
                || policy.smoothedRssi() > departureDbm)) {
            return false;
        }
        return policy.signalBand() == (proposal.direction() == ControlDirection.UNLOCK
                ? GalaxyProximityPolicy.Band.NEAR : GalaxyProximityPolicy.Band.FAR);
    }

    private boolean vehicleDriving() {
        return ProximityMonitorRuntime.isVehicleDriving(app.widgets, System.currentTimeMillis(), true);
    }

    private void reportAction(String action, ActionRouter.DispatchResult result) {
        reportAction(action, result, false);
    }

    private void reportAction(String action, ActionRouter.DispatchResult result, boolean quietLog) {
        lastAction = action + " · " + result.note();
        if (!quietLog) {
            app.appendEvent(action, result.note(),
                    !("dispatched".equals(result.state()) || "satisfied".equals(result.state())));
        }
    }

    private static String actionLabel(GalaxyProximityPolicy.Proposal proposal) {
        return proposal.direction() == ControlDirection.LOCK ? "离开上锁"
                : proposal.lateConnection() ? "到车补解锁" : "靠近解锁";
    }

    private void keepAwakeForRanging(long now) {
        runtime.updateWakeLock(true, now);
    }

    private void releaseWake() {
        runtime.releaseWakeLock();
    }

    private void pauseForEnvironment(ProximityMonitorRuntime.GateEvaluation env, boolean chargingPause) {
        long now = SystemClock.elapsedRealtime();
        if (env.enteredPause()) {
            if (chargingPause) engine.recordChargingSuppression(runtime.charging.plug(), env.suppressionSequence());
            else engine.recordNetworkSuppression(env.ssid(), env.suppressionSequence());
            engine.suspendAutomation(now);
            refreshCoordinator.resetAll();
            runtime.clearCarAudioDeparture();
            if (pocket != null) pocket.reset();
            stopConnectedRssi();
            if (broadcast != null) broadcast.pause(GalaxyProximity.ScanState.PAUSED);
            runtime.stopLocation();
            releaseWake();
        }
        hideQuickControlNotice();
        app.genericKey.report(run, env.statusText(), GalaxyProximity.ScanState.PAUSED, null,
                List.of(), engine.recentTransitions());
    }

    private void stop(String status) {
        endRanging();
        app.genericKey.finished(run, status);
        stopSelf();
    }

    private void onOfficialControlFailure(GenericKeyAutomation.Run targetRun,
                                          ControlDirection direction,
                                          String failureToken) {
        if (!app.genericKey.current(targetRun) || run != targetRun || engine == null) return;
        manualDispatchSeq = app.actions.nonProximityDispatchSeq();
        if (direction == ControlDirection.LOCK) {
            engine.onLocalLockFailed();
            runtime.arbiter.lockFailed();
            runtime.latchCarAudioDepartureAttempt();
        } else if (direction == ControlDirection.UNLOCK) {
            engine.onLocalUnlockFailed();
        }
        separateLockGuard.onOfficialControlFailure(direction, System.currentTimeMillis());
        scheduleNow();
    }

    private void endRanging() {
        runtime.stopEnvironmentObservers(this);
        main.removeCallbacks(tick);
        if (pocket != null) pocket.reset();
        if (app != null && app.genericKey != null) {
            app.genericKey.setMonitorObserver(null);
            app.genericKey.setOfficialFailureObserver(null);
            app.genericKey.setCarAudioConnectedObserver(null);
            app.genericKey.setBusyStateSupplier(null);
        }
        separateLockGuard.reset();
        windowAlarm = ProximityMonitorRuntime.cancelWindowAlarm(this, windowAlarm);
        scheduledWake = null;
        if (observingClock) {
            ProximityMonitorRuntime.safeUnregisterReceiver(this, clockChanged);
            observingClock = false;
        }
        if (observingBtState) {
            ProximityMonitorRuntime.safeUnregisterReceiver(this, btStateChanged);
            observingBtState = false;
        }
        transport.stop(this);
        observedAclAddress = "";
        stopConnectedRssi();
        probePolicy.reset();
        if (broadcast != null) broadcast.pause(GalaxyProximity.ScanState.STOPPED);
        runtime.resetLocationState();
        refreshCoordinator.resetAll();
        runtime.clearKeyDisconnect();
        gattConnected = false;
        gattConnectedSinceMs = -1L;
        washPhase = 0L;
        hideQuickControlNotice();
        releaseWake();
    }

    @Override public void onDestroy() {
        endRanging();
        if (app != null && app.genericKey != null) app.genericKey.finished(run, "无感钥匙监测已停止");
        super.onDestroy();
    }
}
