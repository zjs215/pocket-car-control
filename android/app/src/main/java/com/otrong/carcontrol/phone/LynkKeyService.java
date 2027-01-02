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
import java.util.Objects;

/** Observes the enrolled BLE device and uses the reviewed top widget for automatic actions. */
public final class LynkKeyService extends Service {
    private static final String CHANNEL = "lynk_key_monitor";
    private static final String WINDOW = "com.otrong.carcontrol.phone.LYNK_KEY_WINDOW";
    private static final String STOP = "com.otrong.carcontrol.phone.LYNK_KEY_STOP";
    private static final int NOTICE_ID = 6108;

    private static final String CONNECTION = "connection";
    private static final GalaxyProximityPolicy.Tuning TUNING = GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final BleCarTransport transport = new BleCarTransport();
    private final ProximityMonitorRuntime runtime = new ProximityMonitorRuntime();
    private final Runnable tick = this::tick;
    private final GalaxyKeyScanHealthPolicy.StartBudget scanBudget = new GalaxyKeyScanHealthPolicy.StartBudget();
    private final KeyRangingWindow window = new KeyRangingWindow();
    private PendingIntent windowAlarm;
    private Instant scheduledWake;
    private LynkKeyBroadcast broadcast;
    private LynkOfficialWake officialWake;
    private final LynkWakeVisit wakeVisit = new LynkWakeVisit();
    private final KeyReconnectDiscovery reconnectDiscovery = new KeyReconnectDiscovery();
    private CarProximityEngine broadcastDistance;
    private long broadcastDistanceSampleAt = -1L;
    private long lastBroadcastUi = -1;
    private boolean screenOn = true;
    private long screenOffSinceMs;
    private long screenOnSinceMs;
    private boolean observingBtState;
    private final BroadcastReceiver btStateChanged = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) return;
            CarKeyConnections.invalidateCache();
            int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
            if (state == BluetoothAdapter.STATE_ON) {
                if (broadcast != null) broadcast.resetStaleRestarts();
                MiHomeNotificationListener.recoverIfNeeded(app);
            }
            if (state == BluetoothAdapter.STATE_OFF) {
                long offNow = SystemClock.elapsedRealtime();
                KeyRuntimeHistory.INSTANCE.paused(KeyRuntimeHistory.Pause.BLUETOOTH, offNow);
                if (engine != null) engine.onMonitoringPaused(offNow);
                if (broadcastDistance != null) broadcastDistance.onMonitoringPaused(offNow);
            }
            if (state == BluetoothAdapter.STATE_ON || state == BluetoothAdapter.STATE_OFF) scheduleNow();
        }
    };
    private long currentSessionId() {
        return run == null ? 0L : run.id();
    }

    private long effectiveKeyConnectedSinceMs() {
        long gattSince = connectedRssi != null ? connectedRssi.connectedSinceMs() : -1L;
        return Math.max(sameVehicleConnectedSinceMs, gattSince);
    }

    private void handleInteractiveWake(long eventNow, String wakeMarker, String wakeDetail) {
        if (!screenOn || screenOnSinceMs == 0L) screenOnSinceMs = eventNow;
        screenOn = true;
        if (engine != null) engine.clearPriorityRanging();
        screenOffSinceMs = 0L;
        long sid = currentSessionId();
        FeedbackDiagnosticProbes.recordBleLifecycle(app, "LYNK_KEY", sid, wakeMarker, wakeDetail);
        MiHomeNotificationListener.recoverIfNeeded(app);
        if (pocket != null) pocket.reset();
        if (engine != null) engine.updatePocketCover(-1L);
        if (broadcast != null) {
            long staleMs = broadcast.staleSilenceMs(eventNow);
            if (broadcast.onScreenOn(
                    eventNow,
                    sameVehicle && connectedRssi != null && connectedRssi.connected(),
                    runtime.arbiter.home())) {
                FeedbackDiagnosticProbes.recordBleLifecycle(app, "LYNK_KEY", sid,
                        FeedbackDiagnosticProbes.MARKER_SCREEN_ON_RECOVERY,
                        staleMs >= 0L ? ("silence=" + (staleMs / 1000L) + "s") : "not_scanning");
            }
        }
    }

    private boolean observingClock;
    private final BroadcastReceiver clockChanged = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            long sid = currentSessionId();
            if (Intent.ACTION_SCREEN_ON.equals(action)) {
                boolean locked = FeedbackDiagnosticProbes.isKeyguardLockedSafe(LynkKeyService.this);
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
                            app, "LYNK_KEY", sid, FeedbackDiagnosticProbes.MARKER_USER_PRESENT, "unlocked=true");
                }
            } else if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                long eventNow = SystemClock.elapsedRealtime();
                screenOn = false;
                screenOnSinceMs = 0L;
                if (screenOffSinceMs == 0L) screenOffSinceMs = eventNow;
                FeedbackDiagnosticProbes.recordBleLifecycle(
                        app, "LYNK_KEY", sid, FeedbackDiagnosticProbes.MARKER_SCREEN_OFF, "");
            } else if (PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED.equals(action)) {
                long eventNow = SystemClock.elapsedRealtime();
                PowerManager power = getSystemService(PowerManager.class);
                boolean idle = power != null && power.isDeviceIdleMode();
                FeedbackDiagnosticProbes.recordBleLifecycle(
                        app, "LYNK_KEY", sid,
                        idle ? FeedbackDiagnosticProbes.MARKER_DOZE_ENTER : FeedbackDiagnosticProbes.MARKER_DOZE_EXIT,
                        "screenOn=" + screenOn);
                if (!idle && broadcast != null) {
                    long staleMs = broadcast.staleSilenceMs(eventNow);
                    if (broadcast.onDozeExit(
                            eventNow,
                            false,
                            sameVehicle && connectedRssi != null && connectedRssi.connected(),
                            runtime.arbiter.home())) {
                        FeedbackDiagnosticProbes.recordBleLifecycle(app, "LYNK_KEY", sid,
                                FeedbackDiagnosticProbes.MARKER_DOZE_EXIT_RECOVERY,
                                staleMs >= 0L ? ("silence=" + (staleMs / 1000L) + "s") : "not_scanning");
                    }
                }
            } else {
                window.invalidate();
            }
            scheduleNow();
        }
    };
    private GarageApp app;
    private LynkKeyAutomation.Run run;
    private PocketDetector pocket;
    private GalaxyConnectedRssi connectedRssi;
    private CarProximityEngine engine;
    private GalaxyUnlockProfiles profiles;

    private final KeyLockRefreshCoordinator refreshCoordinator = new KeyLockRefreshCoordinator();
    private static final long QUICK_FEEDBACK_DURATION_MS = 4_000L;
    private static final long WASH_IDLE_TICK_MS = 10_000L;
    private static final String BEACON = "beacon";

    private final GalaxyLiveIsland liveIsland = new GalaxyLiveIsland(LynkKeyService.class, "领克");
    private GalaxyProximityPolicy quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
    private String quickNoticeSource = "";
    private String quickControlFeedback = "";
    private long quickControlFeedbackUntilMs;
    private long nextIslandControlAt;
    private long washPhase;
    private long washSampleFloor;

    private String lastAction = "";
    private boolean sameVehicle;
    private long sameVehicleConnectedSinceMs = -1L;
    private String waitingReason = "";
    private boolean wakeAllowed;
    private boolean manualOverride;
    private long manualDispatchSeq;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        app = (GarageApp) getApplication();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (intent != null && ProximityMonitorRuntime.isLiveIslandAction(intent.getAction())) {
            if (run == null || !app.lynkKey.current(run)) {
                if (run == null) stopSelfResult(startId);
                return START_NOT_STICKY;
            }
            if (GalaxyLiveIsland.isDepartureAction(intent.getAction())) {
                if (app.lynkKey.current(run) && app.lynkKey.nearQuickNoticeEnabled()) {
                    runtime.handleDepartureAction(app, engine, liveIsland, intent, run.id(),
                            () -> !isPhoneLocked() && run.lock() && app.lynkKey.cardState() == LynkKeyAutomation.CardState.READY
                                && app.lynkKey.verifiedAddress(run.address()),
                            () -> app.actions.executeLynkQuickNoticeControl(run, ControlDirection.LOCK, true));
                }
            } else if (GalaxyLiveIsland.DISMISS.equals(intent.getAction())) {
                if (liveIsland.dismiss(this, intent, run.id())) {
                    app.lynkKey.setNoticeDismissed(true);
                    hideQuickControlNotice();
                }
            } else if (GalaxyLiveIsland.WASH.equals(intent.getAction())) {
                long active = Math.max(0, app.washMode.state());
                if (app.lynkKey.nearQuickNoticeEnabled() && !isPhoneLocked()
                        && liveIsland.consumeWash(intent, run.id(), active)) {
                    ProximityMonitorRuntime.toggleWashMode(app.washMode);
                    scheduleNow();
                }
            } else {
                executeQuickIslandControl(intent);
            }
            return START_STICKY;
        }
        var selected = app.lynkKey.run();
        if (intent == null) {
            selected = app.lynkKey.restoreStickyRun();
            if (selected == null) {
                stopSelf(startId);
                return START_NOT_STICKY;
            }
            if (startMonitoring(selected)) tick();
            return START_STICKY;
        }
        long request = intent.getLongExtra(LynkKeyAutomation.RUN_ID, -1);
        boolean selectedValid = selected != null && app.lynkKey.current(selected);
        boolean matchesSelected = selectedValid && request == selected.id();
        switch (ProximityMonitorRuntime.classifyStartCommand(true, intent.getAction(), selectedValid, matchesSelected, STOP, WINDOW)) {
            case STOP_SELECTED -> {
                app.lynkKey.stop();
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
    private boolean startMonitoring(LynkKeyAutomation.Run selected) {
        boolean preserveManualOverride = run != null && run.address().equals(selected.address())
                && (manualOverride || manualDispatchSeq != app.actions.nonProximityDispatchSeq());
        endRanging();
        run = selected;
        if (!ProximityMonitorRuntime.startConnectedDeviceForeground(this, NOTICE_ID, notification())) {
            stop("系统未能启动领克钥匙监测");
            return false;
        }
        engine = new CarProximityEngine(TUNING);
        engine.trackJourney(app.keyJourneys.begin(app.activeVehicleId()));
        pocket = new PocketDetector(this, main, runtime.charging::charging, this::scheduleNow,
                () -> app.note("口袋补偿传感器降级", "1.5 秒内未收到接近传感器数据，继续普通测距", false));
        broadcastDistance = new CarProximityEngine(TUNING);
        long now = SystemClock.elapsedRealtime();
        engine.syncSettings(run.id(), now);
        broadcastDistance.syncSettings(run.id(), now);
        broadcast = new LynkKeyBroadcast(this, transport, scanBudget, app.lynkKey, selected, this::scheduleNow);
        broadcastDistanceSampleAt = -1L;
        runtime.resetSessionCarAudioState();
        lastBroadcastUi = -1;
        officialWake = new LynkOfficialWake(this, main, state -> {
            if (state == LynkOfficialWake.State.IDLE || !app.lynkKey.current(selected)) return;
            boolean problem = switch (state) {
                case UNAVAILABLE, BLOCKED, TIMEOUT, DISCONNECTED -> true;
                default -> false;
            };
            app.appendEvent("领克官方钥匙唤醒", state.label, problem);
            publishStatus(SystemClock.elapsedRealtime());
        });
        wakeAllowed = false;
        wakeVisit.reset();
        window.invalidate();
        windowAlarm = PendingIntent.getService(this, NOTICE_ID, new Intent(this, LynkKeyService.class)
                .setAction(WINDOW).putExtra(LynkKeyAutomation.RUN_ID, selected.id()),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        profiles = app.lynkKey.unlockProfiles();
        runtime.initLocation(this);
        sameVehicle = false;
        sameVehicleConnectedSinceMs = -1L;
        manualOverride = preserveManualOverride;
        manualDispatchSeq = app.actions.nonProximityDispatchSeq();
        lastAction = "";
        quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
        quickNoticeSource = "";
        quickControlFeedback = "";
        quickControlFeedbackUntilMs = 0L;
        nextIslandControlAt = 0L;
        washPhase = 0L;
        washSampleFloor = 0L;
        connectedRssi = new GalaxyConnectedRssi(this, main, selected.address(), (rssi, at) -> {
            if (app.lynkKey.current(selected) && run == selected) record(rssi, at);
        }, this::scheduleNow);
        PowerManager power = getSystemService(PowerManager.class);
        if (power != null) screenOn = power.isInteractive();
        screenOffSinceMs = screenOn ? 0L : now;
        screenOnSinceMs = screenOn ? now : 0L;
        runtime.initWakeLock(this, "PocketCar:LynkKeyRanging");
        try {
            ProximityMonitorRuntime.registerClockAndScreenReceiver(this, clockChanged);
            observingClock = true;
            ProximityMonitorRuntime.registerBluetoothStateReceiver(this, btStateChanged, main);
            observingBtState = true;
            runtime.startEnvironmentObservers(this, main, this::tick, () -> main.post(this::scheduleNow));
            app.lynkKey.setMonitorObserver(this::scheduleNow);
            app.lynkKey.setBusyStateSupplier(this::snapshotBusyState);
            transport.observeConnection(this, run.address(), connected -> {
                if (!app.lynkKey.current(selected) || runtime.environmentPaused()) return;
                if (!connected) loseConnection(SystemClock.elapsedRealtime());
                scheduleNow();
            });
        } catch (SecurityException | IllegalStateException unavailable) {
            stop("请检查附近设备权限后重新启动监测");
            return false;
        }
        return app.lynkKey.current(run);
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private Notification notification() {
        Intent stopIntent = new Intent(this, LynkKeyService.class)
                .setAction(STOP).putExtra(LynkKeyAutomation.RUN_ID, run.id());
        Intent washIntent = new Intent(this, LynkKeyService.class)
                .setAction(ProximityMonitorRuntime.ACTION_TOGGLE_WASH)
                .putExtra(LynkKeyAutomation.RUN_ID, run.id());
        long activeWash = app == null || app.washMode == null ? 0L : app.washMode.state();
        String body = ProximityMonitorRuntime.washNotificationBody(
                activeWash, "监测已核对的本车，通过首页顶部小组件控锁");
        return ProximityMonitorRuntime.buildMonitorNotification(
                this, CHANNEL, "领克钥匙息屏监测", true, NOTICE_ID,
                "领克钥匙息屏监测", body, stopIntent,
                washIntent, KeySetupAdvisor.washNotificationActionLabel(activeWash), true);
    }

    private void refreshMonitorNotification() {
        if (run == null) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.notify(NOTICE_ID, notification());
    }

    private void syncCarAudioMonitor(long now) {
        String target = app == null ? "" : app.lynkKey.carAudioAddress();
        runtime.syncCarAudio(this, main, target, this::scheduleNow, now);
    }

    private void scheduleNow() {
        if (officialWake != null && runtime.location() != null) syncWakeAvailability(chooseUnlockProfile(LocalDateTime.now()));
        main.removeCallbacks(tick);
        main.post(tick);
    }

    private void tick() {
        if (!app.lynkKey.current(run)) return;
        if (GalaxyKeyScan.missingPermissions(this).length != 0) {
            stop("附近设备权限已关闭，监测已停止");
            return;
        }
        var card = app.lynkKey.cardState();
        if (card == LynkKeyAutomation.CardState.NEEDS_REVIEW) {
            app.lynkKey.revokeWidget();
            return;
        }
        if (card == LynkKeyAutomation.CardState.UNAUTHORIZED) {
            app.lynkKey.pauseForUnauthorized();
            return;
        }
        if (!app.lynkKey.hasEnabledAction()) {
            stop("自动动作与近距离车锁通知已关闭");
            return;
        }
        long nowCheck = SystemClock.elapsedRealtime();
        long phase = app.washMode.state();
        if (phase != washPhase) {
            washPhase = phase;
            runtime.cabin.reset();
            refreshMonitorNotification();
            washSampleFloor = nowCheck;
            runtime.arbiter.reset();
            engine.suspendAutomation(nowCheck);
            broadcastDistance.suspendAutomation(nowCheck);
            runtime.clearCarAudioDeparture();
            refreshCoordinator.resetAll();
            if (officialWake != null) officialWake.cancel();
            wakeVisit.reset();
            reconnectDiscovery.clear();
            pocket.reset();
            releaseWake();
            runtime.stopLocation();
            quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
            quickNoticeSource = "";
            app.lynkKey.setNoticeDismissed(false);
            hideQuickControlNotice();
        }
        if (phase > 0) {
            evaluateWash(nowCheck, card);
            return;
        }
        runtime.syncLocationForegroundForSuppression(this, app, NOTICE_ID, this::notification,
                profiles != null && run != null && profiles.hasAnyEnabledPlaceRules(run.unlock(), run.lock()));
        var env = runtime.evaluateEnvironment(
                app,
                run.lock(),
                runtime.hasPendingCarAudioDeparture()
                        || (engine.observed() != null && engine.observed().direction() == ControlDirection.LOCK),
                nowCheck);
        engine.recordGate(env.outcome(), runtime.arbiter.home(), app.washMode.blocked());
        if (env.outcome() == ProximityMonitorRuntime.GateOutcome.PAUSED_CHARGING) {
            pauseForCharging(env);
            return;
        }
        if (env.homeChanged()) {
            engine.suspendAutomation(nowCheck);
            refreshCoordinator.resetAll();
            pocket.reset();
        }
        if (env.outcome() == ProximityMonitorRuntime.GateOutcome.PAUSED_NETWORK) {
            pauseForNetwork(env);
            return;
        }
        ZonedDateTime time = ZonedDateTime.now();
        window.update(time, run.unlock(), run.lock(), app.lynkKey.nearQuickNoticeEnabled(), profiles);
        if (!Objects.equals(scheduledWake, window.wake())) {
            scheduledWake = window.wake();
            var alarms = getSystemService(AlarmManager.class);
            if (scheduledWake == null) alarms.cancel(windowAlarm);
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, scheduledWake.toEpochMilli(), windowAlarm);
        }
        syncCarAudioMonitor(SystemClock.elapsedRealtime());
        advance();
        main.removeCallbacks(tick);
        if (!app.lynkKey.current(run)) return;
        long nowElapsed = SystemClock.elapsedRealtime();
        boolean passiveStandby = isPassiveStandby(time.toLocalDateTime());
        boolean connectedDwell = !passiveStandby && GalaxyKeyPowerSavePolicy.isScreenOffConnectedDwell(
                screenOn,
                sameVehicle && connectedRssi != null && connectedRssi.connected(),
                hasPendingProximityProposal(),
                runtime.carAudioConnected(),
                engine != null && engine.hasUnlockApproachTrend(nowElapsed),
                screenOffSinceMs,
                effectiveKeyConnectedSinceMs(),
                nowElapsed);
        boolean activeRanging = !runtime.arbiter.home() && !passiveStandby && (sameVehicle
                || runtime.carAudioConnected()
                || runtime.hasPendingCarAudioDeparture()
                || broadcastDistance.sampleFresh(nowElapsed));
        boolean awayIdle = isAwayIdle(nowElapsed);
        boolean interactiveAwayIdle = isInteractiveAwayIdle(nowElapsed);
        long delay = GalaxyKeyPowerSavePolicy.tickIntervalMs(
                activeRanging, awayIdle || interactiveAwayIdle || passiveStandby, runtime.arbiter.home(), connectedDwell);
        if (connectedDwell && activeRanging) delay = Math.min(delay, connectedRssi.currentPollIntervalMs());
        if (activeRanging && connectedRssi != null) delay = connectedRssi.nextPollDelay(nowElapsed, delay);
        boolean connRssiActive = sameVehicle && connectedRssi != null && connectedRssi.connected();
        long connPollMs = connectedRssi != null ? connectedRssi.currentPollIntervalMs() : -1L;
        long handshakeDelayMs = (sameVehicle && connectedRssi != null)
                ? connectedRssi.remainingNonPassiveHandshakeDelayMs(nowElapsed) : -1L;
        delay = GalaxyKeyPowerSavePolicy.clampHomeConnectedRangingDelayMs(
                delay, runtime.arbiter.home(), sameVehicle, connRssiActive, connPollMs, handshakeDelayMs);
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
        boolean lockVisitSettled = !sameVehicle && !runtime.carAudioConnected()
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
                sameVehicle && connectedRssi != null && connectedRssi.connected(),
                hasPendingProximityProposal(),
                broadcastDistanceSampleAt,
                screenOffSinceMs,
                nowElapsed);
    }

    private boolean isInteractiveAwayIdle(long nowElapsed) {
        boolean activeLink = sameVehicle
                || (connectedRssi != null && connectedRssi.connected())
                || boundPeerConnected()
                || runtime.carAudioConnected();
        return GalaxyKeyPowerSavePolicy.isInteractiveAwayIdle(
                screenOn,
                activeLink,
                hasPendingProximityProposal(),
                broadcastDistanceSampleAt,
                screenOnSinceMs,
                nowElapsed);
    }

    private void record(int rssi, long at) {
        if (automationBlockedByEnvironment() || !app.lynkKey.current(run) || !sameVehicle) return;
        var card = app.lynkKey.cardState();
        if (card != LynkKeyAutomation.CardState.READY && !awaitingSameCardRefresh(card)) return;
        long now = SystemClock.elapsedRealtime();
        if (app.washMode.active()) {
            recordWashSignal(CONNECTION, rssi, at, now);
            return;
        }
        if (!run.lock() && !app.lynkKey.nearQuickNoticeEnabled()
                && !profiles.canUnlockAt(LocalDateTime.now())) {
            return;
        }
        engine.syncUnlockSelection(profiles.selectionRevision());
        var time = LocalDateTime.now();
        var choice = chooseUnlockProfile(time);
        engine.selectPocketPlan(choice);
        if (choice == null && engine.upcoming() != null) engine.selectUnlockProfile(() -> null);
        var lockChoice = chooseLockProfile(engine, time, choice);
        engine.selectLockProfile(lockChoice);
        var sample = new CarTransport.Sample(run.address(), rssi, at, now, CONNECTION);
        if (engine.acceptsSample(sample) && app.lynkKey.verifiedAddress(run.address())) {
            if (choice != null) app.trip.sample("lynk/connection", rssi, choice.dbm(), at, now,
                    run.unlock() && !runtime.arbiter.blockUnlock() && !runtime.chargingPaused() && !runtime.cabin.saving());
            runtime.arbiter.sample(CONNECTION, rssi, choice == null ? GalaxyUnlockProfiles.DEFAULT_DBM : choice.dbm(), at, now);
        }
        if (engine.recordSample(sample, !runtime.arbiter.home() && lockChoice != null, choice != null, true, () -> choice)) {
            long sid = currentSessionId();
            FeedbackDiagnosticProbes.recordBlePostWakeSample(app, "LYNK_KEY", sid, CONNECTION, rssi);
            FeedbackDiagnosticProbes.recordBlePostWakeKeyConnected(
                    app, "LYNK_KEY", sid, FeedbackDiagnosticProbes.isKeyguardLockedSafe(this));
            if (!screenOn && connectedRssi != null && connectedRssi.connected()
                    && connectedRssi.recheckApproach(engine, now)) {
                scheduleNow();
            }
            runtime.observeVerifiedKeySample(engine, rssi, at);
            if (runtime.arbiter.home()) {
                if (lastBroadcastUi < 0 || now - lastBroadcastUi >= GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS) {
                    lastBroadcastUi = now;
                    publishStatus(now);
                }
                return;
            }
            receiveQuickNoticeSample(CONNECTION, rssi, at, now);
                if (window.phase() == KeyRangingWindow.Phase.ACTIVE && !manualOverride
                    && manualDispatchSeq == app.actions.nonProximityDispatchSeq()
                    && app.lynkKey.connectedForControl(run)) {
                engine.offerLateConnectionUnlock(sample, choice, () -> app.lynkKey.verifiedAddress(run.address()));
            }
            boolean watch = shouldWatchPocket(choice, now) && app.lynkKey.verifiedAddress(run.address());
            if (watch) engine.observePocketFar(broadcastDistance, choice, now);
            pocket.observe(watch, at, now, rssi > engine.farDbm());
            if (watch) engine.recordPocketApproach(pocket.coveredSince(), now);
            else engine.clearPocketApproach();
            if (broadcast.state() != GalaxyProximity.ScanState.CONNECTED) {
                broadcast.pause(GalaxyProximity.ScanState.CONNECTED);
                broadcastDistance.resetRanging(now);
            }
            if (!app.washMode.active()) {
                maybeConsumeStandbySeed(now);
            }
            evaluate(now);
        }
    }

    private void maybeConsumeStandbySeed(long now) {
        if (app == null || run == null) return;
        MultiVehicleKeyStandbyRouter.SeedHandoff seed =
                app.consumeStandbyKeySeed(app.activeVehicleId(), now);
        if (seed == null) return;
        for (MultiVehicleKeyStandbyRouter.SeedSample s : seed.samples()) {
            long at = Math.max(now - 1_500L, Math.min(s.atElapsedMs(), now));
            String addr = s.address().isEmpty() ? run.address() : s.address();
            recordBroadcast(new CarTransport.Sample(addr, s.rssi(), at, now, "ble_scan"));
        }
    }

    private MultiVehicleKeyStandbyRouter.ActiveKeyBusyState snapshotBusyState() {
        long now = SystemClock.elapsedRealtime();
        boolean inCabin = sameVehicle
                || (connectedRssi != null && connectedRssi.connected())
                || runtime.carAudioConnected();
        boolean lockOrCtrlBusy = (engine != null && engine.observed() != null)
                || runtime.hasPendingCarAudioDeparture()
                || refreshCoordinator.inFlight()
                || (app != null && app.actions != null
                        && app.actions.controlPause() != ActionRouter.ControlPause.NONE);
        boolean fresh = (engine != null && engine.sampleFresh(now))
                || (broadcastDistance != null && broadcastDistance.sampleFresh(now));
        int rssi = (engine != null && engine.sampleFresh(now)) ? engine.lastRssi()
                : ((broadcastDistance != null && broadcastDistance.sampleFresh(now))
                        ? broadcastDistance.lastRssi() : -127);
        int unlockDbm = profiles != null
                ? profiles.defaults().unlockDbm()
                : MultiVehicleKeyStandbyRouter.DEFAULT_UNLOCK_DBM;
        return new MultiVehicleKeyStandbyRouter.ActiveKeyBusyState(
                run != null, inCabin, lockOrCtrlBusy, fresh, rssi, unlockDbm);
    }

    private void recordBroadcast(CarTransport.Sample sample) {
        long now = SystemClock.elapsedRealtime();
        if (automationBlockedByEnvironment() || !app.lynkKey.current(run)
                || !app.lynkKey.matchesWidget() || sameVehicle && engine.sampleFresh(now)) return;
        if (app.washMode.active()) {
            broadcastDistanceSampleAt = sample.atElapsedMs();
            if (!runtime.cabin.saving()) broadcast.requestFastScan(sample.atElapsedMs());
            recordWashSignal(BEACON, sample.rssi(), sample.atElapsedMs(), now);
            return;
        }
        ZonedDateTime time = ZonedDateTime.now();
        window.update(time, run.unlock(), run.lock(), app.lynkKey.nearQuickNoticeEnabled(), profiles);
        if (window.phase() == KeyRangingWindow.Phase.PAUSED) return;
        var choice = chooseUnlockProfile(time.toLocalDateTime());
        broadcastDistance.syncUnlockSelection(profiles.selectionRevision());
        if (choice == null && broadcastDistance.upcoming() != null) broadcastDistance.selectUnlockProfile(() -> null);
        var lockChoice = chooseLockProfile(broadcastDistance, time.toLocalDateTime(), choice);
        broadcastDistance.selectLockProfile(lockChoice);
        // Keep passive observations separate from the engine that proposes vehicle actions.
        if (!broadcastDistance.recordSample(sample, lockChoice != null, choice != null, () -> choice)) return;
        if (run.address().equals(sample.address())) {
            engine.observeOwnBroadcast(sample.atElapsedMs());
            FeedbackDiagnosticProbes.recordBlePostWakeSample(
                    app, "LYNK_KEY", currentSessionId(), BEACON, sample.rssi());
        }
        broadcastDistanceSampleAt = sample.atElapsedMs();
        if (window.phase() == KeyRangingWindow.Phase.ACTIVE && run.address().equals(sample.address())
                && app.lynkKey.verifiedAddress(run.address())) {
            if (choice != null) app.trip.sample("lynk/beacon", sample.rssi(), choice.dbm(), sample.atElapsedMs(), now,
                    run.unlock() && !runtime.arbiter.blockUnlock() && !runtime.chargingPaused() && !runtime.cabin.saving());
            runtime.observeVerifiedKeySample(engine, sample.rssi(), sample.atElapsedMs());
            runtime.arbiter.sample("BEACON", sample.rssi(), choice == null ? GalaxyUnlockProfiles.DEFAULT_DBM : choice.dbm(),
                    sample.atElapsedMs(), now);
        }
        if (runtime.arbiter.home()) {
            if (lastBroadcastUi < 0 || now - lastBroadcastUi >= GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS) {
                lastBroadcastUi = now;
                publishStatus(now);
            }
            return;
        }
        receiveQuickNoticeSample(BEACON, sample.rssi(), sample.atElapsedMs(), now);
        if (!runtime.cabin.saving()) broadcast.requestFastScan(sample.atElapsedMs());
        engine.syncUnlockSelection(profiles.selectionRevision());
        if (window.phase() == KeyRangingWindow.Phase.ACTIVE && run.address().equals(sample.address())
                && app.lynkKey.verifiedAddress(run.address()) && !manualOverride
                && manualDispatchSeq == app.actions.nonProximityDispatchSeq()) {
            engine.recordLateConnectionBroadcast(broadcastDistance, sample, choice);
        }
        engine.selectPocketPlan(choice);
        pocket.observe(shouldWatchPocket(choice, now), sample.atElapsedMs(), now, sample.rssi() > engine.farDbm());
        maybeWake(sample, now, time, choice, false);
        if (lastBroadcastUi < 0 || now - lastBroadcastUi >= GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS) {
            lastBroadcastUi = now;
            publishStatus(now);
        }
    }

    private boolean syncWakeAvailability(GalaxyUnlockProfiles.Choice choice) {
        boolean next = !app.washMode.blocked() && !runtime.arbiter.blockUnlock() && !automationBlockedByEnvironment()
                && window.phase() == KeyRangingWindow.Phase.ACTIVE && choice != null
                && app.lynkKey.officialWakeEnabled()
                && !manualOverride && manualDispatchSeq == app.actions.nonProximityDispatchSeq();
        if (next != wakeAllowed) {
            wakeAllowed = next;
            officialWake.cancel();
            wakeVisit.reset();
            reconnectDiscovery.clear();
        }
        return next;
    }

    private void recordReconnectBroadcast(CarTransport.Sample sample) {
        if (!app.lynkKey.current(run) || !app.lynkKey.matchesWidget() || sameVehicle) return;
        var time = ZonedDateTime.now();
        window.update(time, run.unlock(), run.lock(), app.lynkKey.nearQuickNoticeEnabled(), profiles);
        var choice = chooseUnlockProfile(time.toLocalDateTime());
        if (!syncWakeAvailability(choice)) return;
        long now = SystemClock.elapsedRealtime();
        if (reconnectDiscovery.observe(sample.address(), sample.rssi(), sample.atElapsedMs(), now)) {
            maybeWake(sample, now, time, choice, true);
        }
    }

    private void maybeWake(CarTransport.Sample sample, long now, ZonedDateTime time,
                           GalaxyUnlockProfiles.Choice choice, boolean discoveredByName) {
        boolean allowWake = syncWakeAvailability(choice) && !runtime.carAudioConnected()
                && choice.activeAt(time.minus(now - sample.atElapsedMs(), java.time.temporal.ChronoUnit.MILLIS).toLocalDateTime());
        if (wakeVisit.observe(allowWake, sameVehicle || transport.aclConnected() || runtime.carAudioConnected(),
                sample.rssi(), sample.atElapsedMs(), now)
                && !boundPeerConnected() && !runtime.carAudioConnected() && !vehicleDriving()) {
            if (discoveredByName) app.appendEvent("领克钥匙断线恢复", "发现同名广播，尝试唤醒官方钥匙", false);
            officialWake.request();
        }
    }

    private void updateLocation() {
        runtime.syncLocationTracking(
                this, app, NOTICE_ID, this::notification, profiles,
                run.unlock(), run.lock(), false,
                sameVehicle || broadcastDistance.sampleFresh(SystemClock.elapsedRealtime()),
                runtime.arbiter.home(), true);
    }

    @SuppressLint("MissingPermission")
    private void advance() {
        long now = SystemClock.elapsedRealtime();
        boolean active = window.phase() == KeyRangingWindow.Phase.ACTIVE;
        boolean allowWake = syncWakeAvailability(chooseUnlockProfile(LocalDateTime.now()));
        var card = app.lynkKey.cardState();
        if (!active || card != LynkKeyAutomation.CardState.READY) runtime.cabin.interrupt();
        if (active && awaitingSameCardRefresh(card)) {
            if (!boundPeerConnected()) loseConnection(now);
            else if (connectedRssi.connected()) updateConnectedRssi(now, true);
            evaluate(now);
            return;
        }
        if (card != LynkKeyAutomation.CardState.READY || window.phase() == KeyRangingWindow.Phase.PAUSED) {
            pocket.reset();
            engine.clearPocketApproach();
            engine.cancelReconnectVisit();
            engine.onMonitoringPaused(now);
            broadcastDistance.onMonitoringPaused(now);
            app.lynkKey.clearObservation();
            officialWake.cancel();
            wakeVisit.reset();
            reconnectDiscovery.clear();
            if (sameVehicle || connectedRssi.measuring()) loseConnection(now);
            runtime.clearCarAudioDeparture();
            broadcast.pause(GalaxyProximity.ScanState.PAUSED);
            broadcastDistance.resetRanging(now);
            runtime.stopLocation();
            publishStatus(now);
            return;
        }
        if (!active) {
            pocket.reset();
            engine.clearPocketApproach();
            engine.cancelReconnectVisit();
            if (sameVehicle || connectedRssi.measuring()) loseConnection(now);
            runtime.clearCarAudioDeparture();
            reconnectDiscovery.clear();
            if (app.lynkKey.verifiedAddress(run.address())) {
                broadcast.update(now, true, runtime.arbiter.home(), isAwayIdle(now), false,
                        this::recordBroadcast, this::recordReconnectBroadcast);
            } else broadcast.pause(GalaxyProximity.ScanState.PAUSED);
            runtime.stopLocation();
            publishStatus(now);
            return;
        }
        var snapshot = CarKeyConnections.read(this);
        var match = app.lynkKey.checkAddress(snapshot, now);
        waitingReason = match == LynkKeyLink.Match.CHECKING_NAME ? "正在复核同名车机的连接"
                : app.lynkKey.candidate(snapshot).state().lynkHint();
        if (match == LynkKeyLink.Match.RESTORED) {
            var previousEngine = engine;
            var next = app.lynkKey.run();
            var visit = run.unlock() && next.unlock() && !manualOverride && manualDispatchSeq == app.actions.nonProximityDispatchSeq()
                    ? engine.returnForAddressChange(run.address(), next.address(), runtime.peerEncryption.verified(next.address())) : null;
            if (startMonitoring(next)) {
                engine.restoreAbsenceFrom(previousEngine);
                engine.syncUnlockSelection(profiles.selectionRevision());
                engine.restoreDisconnectedVisit(visit);
                main.post(tick);
            }
            return;
        }
        boolean verified = match == LynkKeyLink.Match.BOUND;
        if (sameVehicle && !verified) loseConnection(now);
        if (!sameVehicle && verified) {
            sameVehicleConnectedSinceMs = now;
            runtime.clearKeyDisconnect();
            broadcast.resetStaleRestarts();
            FeedbackDiagnosticProbes.recordBlePostWakeKeyConnected(
                    app, "LYNK_KEY", currentSessionId(), FeedbackDiagnosticProbes.isKeyguardLockedSafe(this));
            app.lynkKey.verifyCurrentOfficialPeer();
            var liveUnlock = chooseUnlockProfile(LocalDateTime.now());
            if (!manualOverride && manualDispatchSeq == app.actions.nonProximityDispatchSeq()
                    && liveUnlock != null && window.phase() == KeyRangingWindow.Phase.ACTIVE
                    && engine.activePolicy(ControlDirection.UNLOCK).visit() == GalaxyProximityPolicy.Visit.WAITING
                    && !engine.unlockPathChosenThisApproach()
                    && broadcastDistanceSampleAt >= 0 && now - broadcastDistanceSampleAt <= TUNING.gapRetainMs()
                    && broadcastDistance.activePolicy(ControlDirection.UNLOCK).visit() == GalaxyProximityPolicy.Visit.AWAY
                    && liveUnlock.equals(broadcastDistance.activePolicy(ControlDirection.UNLOCK).sensitivity())) {
                engine.armUnlockFromConfirmedFar(liveUnlock);
            }
            if (!isPassiveStandby(LocalDateTime.now())) keepAwakeForRanging(now);
        }
        sameVehicle = verified;
        prepareDeparture(now, snapshot.state() != CarKeyConnections.State.BLUETOOTH_OFF);
        runtime.updateCabinPower(now, engine, app.widgets, wall -> observeCurrentWidgetSnapshot(wall).lockEvidence(),
                snapshot.state() == CarKeyConnections.State.BLUETOOTH_OFF || runtime.hasKeyDisconnect()
                        || refreshCoordinator.inFlight() || app.washMode.blocked()
                        || manualDispatchSeq != app.actions.nonProximityDispatchSeq(),
                run.lock() || app.lynkKey.nearQuickNoticeEnabled() || engine.pocketUnlockDispatchWall() > 0L,
                engine.unlockedThisVisit());
        if (runtime.cabin.paused()) {
            connectedRssi.stop();
            broadcast.pause(GalaxyProximity.ScanState.PAUSED);
            engine.onSignalTick(now, true, broadcastDistanceSampleAt);
            pocket.reset();
            engine.clearPocketApproach();
            runtime.cancelInFlightLocationOnly();
            releaseWake();
            publishStatus(now);
            return;
        }
        boolean passiveStandby = isPassiveStandby(LocalDateTime.now());
        if (snapshot.state() == CarKeyConnections.State.BLUETOOTH_OFF) runtime.cabin.reset();
        if (runtime.cabin.takeRecoveryStart(now) && !runtime.arbiter.home() && !passiveStandby) {
            engine.resumeAfterCabin(now);
        }
        boolean discoverByName = !passiveStandby && !verified && (allowWake || app.lynkKey.canDiscoverBySavedName());
        if (!discoverByName) reconnectDiscovery.clear();
        if (verified && engine.sampleFresh(now)) broadcast.pause(GalaxyProximity.ScanState.CONNECTED);
        else if (snapshot.state() == CarKeyConnections.State.BLUETOOTH_OFF) broadcast.pause(GalaxyProximity.ScanState.PAUSED);
        else if (runtime.cabin.saving() && (discoverByName || app.lynkKey.verifiedAddress(run.address()))) {
            broadcast.update(now, true, false, true, discoverByName, this::recordBroadcast, this::recordReconnectBroadcast);
        } else if (discoverByName || app.lynkKey.verifiedAddress(run.address())) {
            boolean home = runtime.arbiter.home();
            if (!home && !passiveStandby && runtime.inDisconnectBurst(now)) {
                broadcast.triggerPostAudioDisconnectBurst(runtime.burstStart());
            } else if (!home && !passiveStandby && runtime.needsCabinScanRecovery(now)) {
                broadcast.requestFastScan(runtime.cabin.recoveryStartedAt());
            }
            boolean awayIdle = isAwayIdle(now) || passiveStandby;
            boolean interactiveAwayIdle = isInteractiveAwayIdle(now);
            LocalDateTime localNow = LocalDateTime.now();
            boolean connectedDwell = !passiveStandby && GalaxyKeyPowerSavePolicy.isScreenOffConnectedDwell(
                    screenOn,
                    sameVehicle && connectedRssi != null && connectedRssi.connected(),
                    hasPendingProximityProposal(),
                    runtime.carAudioConnected(),
                    engine.hasUnlockApproachTrend(now),
                    screenOffSinceMs,
                    effectiveKeyConnectedSinceMs(),
                    now);
            boolean autoUnlockActive = run.unlock() && !app.washMode.blocked() && profiles.canUnlockAt(localNow);
            boolean keepBalancedForUnlock = GalaxyKeyPowerSavePolicy.shouldKeepBalancedForScreenOffUnlock(
                    screenOn, home, passiveStandby, connectedDwell && !engine.hasWeakReturnEvidence(now), autoUnlockActive);
            broadcast.update(now, home || passiveStandby, home, awayIdle, keepBalancedForUnlock, discoverByName,
                    this::recordBroadcast, this::recordReconnectBroadcast);
            broadcast.checkHealth(now, sameVehicle && connectedRssi.connected(),
                    home, screenOn, false, interactiveAwayIdle);
        } else broadcast.pause(GalaxyProximity.ScanState.PAUSED);
        boolean btOff = snapshot.state() == CarKeyConnections.State.BLUETOOTH_OFF;
        boolean inVehiclePresence = !btOff && (sameVehicle || boundPeerConnected() || runtime.carAudioConnected());
        if (btOff) {
            engine.onMonitoringPaused(now);
            broadcastDistance.onMonitoringPaused(now);
        } else {
            engine.observeBoundLink(verified ? GalaxyKeyAcl.GattState.PRESENT : GalaxyKeyAcl.GattState.ABSENT, now);
            engine.onSignalTick(now, inVehiclePresence, broadcastDistanceSampleAt, System.currentTimeMillis(), !runtime.hasPendingCarAudioDeparture());
            if (app.lynkKey.noticeDismissed() && engine.currentlyAbsentForVisit(now)
                    && !inVehiclePresence
                    && !engine.sampleFresh(now) && !broadcastDistance.sampleFresh(now)) {
                app.lynkKey.setNoticeDismissed(false);
            }
            if (!runtime.hasPendingCarAudioDeparture() && engine.resetAfterSignalLoss(now, true, () -> boundPeerConnected() || runtime.carAudioConnected())) {
                broadcastDistance.suspendAutomation(now);
                broadcastDistanceSampleAt = -1L;
                refreshCoordinator.resetAll();
                runtime.clearKeyDisconnect();
                wakeVisit.reset();
                pocket.reset();
                quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
                quickNoticeSource = "";
                hideQuickControlNotice();
            }
        }
        updateLocation();
        if (passiveStandby) runtime.cancelInFlightLocationOnly();
        engine.syncUnlockSelection(profiles.selectionRevision());
        updateConnectedRssi(now, verified && !passiveStandby);
        evaluate(now);
    }

    @SuppressLint("MissingPermission")
    private void updateConnectedRssi(long now, boolean verified) {
        BluetoothManager bluetooth = getSystemService(BluetoothManager.class);
        boolean pending = hasPendingProximityProposal();
        boolean motion = engine.hasUnlockApproachTrend(now);
        boolean connectedDwell = GalaxyKeyPowerSavePolicy.isScreenOffConnectedDwell(
                screenOn,
                sameVehicle && connectedRssi != null && connectedRssi.connected(),
                pending,
                runtime.carAudioConnected(),
                motion,
                screenOffSinceMs,
                effectiveKeyConnectedSinceMs(),
                now);
        boolean guarded = connectedDwell && !runtime.arbiter.home() && engine.guardWeakReturn(now);
        long priorityInterval = runtime.lockedReturnIntervalMs(app, engine, now,
                connectedDwell && run.unlock() && verified
                        && profiles.canUnlockAt(LocalDateTime.now()));
        connectedRssi.setPollIntervalMs(priorityInterval > 0 ? priorityInterval
                : runtime.cabin.rssiInterval(now, runtime.arbiter.home() || connectedDwell, guarded),
                priorityInterval > 0 ? KeyRuntimeHistory.FastReason.LOCKED_RETURN
                        : KeyRuntimeHistory.fastReason(runtime.cabin.recovering(now), pending, motion, screenOn,
                        screenOffSinceMs, effectiveKeyConnectedSinceMs(), now));
        connectedRssi.update(bluetooth == null ? null : bluetooth.getAdapter(), now, verified,
                this::boundPeerConnected);
    }

    private boolean boundPeerConnected() {
        return transport.isConnected(this, run.address());
    }

    private boolean awaitingSameCardRefresh(LynkKeyAutomation.CardState card) {
        return sameVehicle && card == LynkKeyAutomation.CardState.LOADING && app.widgets.showingPrimaryRefresh();
    }

    private void loseConnection(long now) {
        if (sameVehicle) maybeArmDisconnectLockGrace(now);
        sameVehicle = false;
        sameVehicleConnectedSinceMs = -1L;
        pocket.reset();
        wakeVisit.reset();
        reconnectDiscovery.clear();
        refreshCoordinator.resetAll();
        engine.setAclConnected(false, now);
        engine.resetRangingAfterDisconnect(now);
        connectedRssi.stop();
        if (!runtime.hasPendingCarAudioDeparture()) releaseWake();
    }

    private void prepareDeparture(long now, boolean bluetoothAvailable) {
        LocalDateTime time = LocalDateTime.now();
        var plan = run.lock() ? chooseLockProfile(engine, time, chooseUnlockProfile(time)) : null;
        runtime.prepareDeparture(app, engine, plan, bluetoothAvailable && run.lock() && !manualOverride
                && manualDispatchSeq == app.actions.nonProximityDispatchSeq() && plan != null && !profiles.pausedByPlug(plan),
                now, "LYNK_KEY", currentSessionId());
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
            } else if (manualDir == ControlDirection.UNLOCK) {
                engine.onFreshUnlockedObserved();
            } else {
                engine.clearStationaryLockSuppression();
            }
            pocket.reset();
        }
        if (app.lynkKey.cardState() == LynkKeyAutomation.CardState.READY) {
            var snapshot = observeCurrentWidgetSnapshot(evalWall);
            if (snapshot.state() == KeyLockRefreshCoordinator.LockState.LOCKED) runtime.arbiter.observeLocked(snapshot.observedWallMs());
            if (runtime.arbiter.home()) {
                releaseWake();
                publishStatus(now);
                return;
            }
        }
        var displayPolicy = engine.activePolicy(run.lock() ? ControlDirection.LOCK : ControlDirection.UNLOCK);
        if (manualOverride && displayPolicy.visit() == GalaxyProximityPolicy.Visit.AWAY) manualOverride = false;
        if (!screenOn && choice != null && choice.pocketUnlock()
                && engine.isPocketSuppressed() && (engine.sampleFresh(now) || broadcastDistance.sampleFresh(now))) {
            FeedbackDiagnosticProbes.recordBleLifecycle(
                    app, "LYNK_KEY", currentSessionId(), FeedbackDiagnosticProbes.MARKER_POCKET_SUPPRESSED,
                    "rssi=" + (engine.sampleFresh(now) ? engine.lastRssi() : broadcastDistance.lastRssi()) + "dBm");
        }
        boolean watch = shouldWatchPocket(choice, now);
        pocket.update(watch, now);
        if (watch) engine.updatePocketCover(pocket.coveredSince());
        else engine.clearPocketApproach();
        if (engine.pocketUnlockDispatchWall() > 0L) {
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
            if (!runtime.cabin.saving() && !app.washMode.blocked() && !runtime.arbiter.blockUnlock()) {
                maybePreRefreshUnlockCard(now, time, app.lynkKey.cardState());
            }
            evaluateDepartureAssist(now);
            if (!app.lynkKey.current(run)) return;
        }
        if (engine.observed() != null || refreshCoordinator.inFlight()) runtime.cabin.interrupt();
        if (!isPassiveStandby(time)
                && ((sameVehicle && (connectedRssi.measuring() || engine.sampleFresh(now) || engine.observed() != null))
                        || refreshCoordinator.inFlight()
                        || runtime.cabin.recovering(now)
                        || runtime.hasPendingCarAudioDeparture())) {
            keepAwakeForRanging(now);
        } else {
            releaseWake();
        }
        publishStatus(now);
    }

    private void publishStatus(long now) {
        boolean connectedSample = sameVehicle && engine.sampleFresh(now);
        boolean fresh = connectedSample || broadcastDistance.sampleFresh(now);
        CarProximityEngine display = connectedSample ? engine : broadcastDistance;
        LocalDateTime time = LocalDateTime.now();
        boolean unlockInWindow = run.unlock() && !app.washMode.blocked() && profiles.canUnlockAt(time);
        var noticePolicy = noticeSignal(display, unlockInWindow, run.lock());
        var signal = fresh ? BluetoothKeyDisplay.signal(display, now, connectedSample, unlockInWindow,
                display.lockProfile() != null,
                noticePolicy.hasFreshSample(now) ? noticePolicy.signalBand() : null) : null;
        var choice = chooseUnlockProfile(time);
        String status;
        if (window.phase() == KeyRangingWindow.Phase.PAUSED) {
            status = window.wake() == null ? "暂无启用的解锁时段" : "等待下一解锁时段";
        } else if (window.phase() == KeyRangingWindow.Phase.PREPARING) {
            status = "解锁时段即将开始 · 正在提前扫描";
        } else if (awaitingSameCardRefresh(app.lynkKey.cardState())) {
            var pending = engine.observed();
            status = pending != null && pending.reconnectedReturn() ? "已确认靠近，等待官方锁态" : "等待领克小组件回传车况";
        } else if (sameVehicle && !app.lynkKey.verifiedAddress(run.address())) {
            status = "同名车机已恢复测距，请在「自动车锁方案 → 核对车机」核对新的地址";
        } else if (runtime.cabin.saving()) {
            status = runtime.cabin.status();
        } else if (run.lock() && runtime.carAudioConnected()) {
            status = ProximityMonitorRuntime.CAR_AUDIO_IN_CABIN_STATUS;
            if (fresh) {
                status += "\n" + BluetoothKeyDisplay.distanceStatus(display, now, false, unlockInWindow);
            }
        } else if (run.lock() && runtime.hasPendingCarAudioDeparture()) {
            status = runtime.pendingDepartureStatus();
        } else if (fresh) {
            status = BluetoothKeyDisplay.distanceStatus(display, now, run.lock(), unlockInWindow);
        } else if (sameVehicle) {
            status = "已核对本车，等待连接态距离信号";
        } else {
            String idleWait = screenOn ? "正在监测中，等待本车钥匙连接" : "息屏监测中，等待本车钥匙连接";
            status = app.lynkKey.cardState() == LynkKeyAutomation.CardState.LOADING
                    ? "等待顶部小组件加载车辆信息" : (waitingReason.isEmpty() ? idleWait : waitingReason);
        }
        if (app.washMode.blocked()) status = "洗车已结束 · 确认远离后恢复靠近解锁";
        else if (window.phase() == KeyRangingWindow.Phase.ACTIVE && !runtime.arbiter.status().isEmpty()) status = runtime.arbiter.status();
        String placeWifi = runtime.effectivePlaceWifiSsid();
        GalaxyUnlockProfiles.Point placePoint = runtime.effectivePlacePoint();
        String profile = BluetoothKeyDisplay.planMatchStatus(ControlDirection.UNLOCK, run.unlock(), profiles,
                choice, placePoint, placeWifi, runtime.location(), this, time);
        StringBuilder details = new StringBuilder(status).append("\n解锁方案 · ").append(profile);
        if (run.lock()) details.append("\n上锁方案 · ").append(BluetoothKeyDisplay.planMatchStatus(ControlDirection.LOCK,
                true, profiles, chooseLockProfile(display, time, choice), placePoint, placeWifi,
                runtime.location(), this, time));
        if (wakeAllowed && officialWake.state() != LynkOfficialWake.State.IDLE) {
            details.append("\n官方唤醒 · ").append(officialWake.state().label);
        }
        if (sameVehicle || fresh) details.append("\n蓝牙链路 · ")
                .append(sameVehicle ? "已检测到本车蓝牙连接" : "等待已核对的本车连接");
        String carAudioDetail = runtime.carAudioBindingDetailLine(app.lynkKey.carAudioAddress());
        if (!carAudioDetail.isEmpty()) details.append('\n').append(carAudioDetail);
        if (!fresh && sameVehicle && connectedRssi != null
                && connectedRssi.measuring() && !connectedRssi.connected()) {
            details.append("\n连接态测距 · ").append(connectedRssi.status());
        }
        if (!broadcast.error().isEmpty()) details.append('\n').append(broadcast.error());
        var effective = display.effectiveUnlockProfile();
        if (run.unlock() && effective != null && !effective.equals(choice)) {
            details.append("\n本轮使用 · ").append(BluetoothKeyDisplay.profileLabel(effective));
        }
        if (!lastAction.isEmpty()) details.append('\n').append(lastAction);
        if (choice != null && choice.pocketUnlock()) {
            details.append("\n口袋靠近解锁 · ").append(pocket.status(now));
        }
        updateQuickControlNotice(now, time, display, fresh, connectedSample, unlockInWindow);
        app.lynkKey.report(run, details.toString(), broadcast.state(), signal,
                engine.recentTransitions(), broadcastDistance.recentTransitions());
    }

    private void receiveQuickNoticeSample(String source, int rssi, long at, long now) {
        if (!Objects.equals(quickNoticeSource, source)) {
            if (washPhase == GalaxyWashMode.WAIT_FOR_EXIT) quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
            else quickNoticeRssi.changeSampleSource();
            quickNoticeSource = source;
        }
        quickNoticeRssi.receive(rssi, at, now);
        if (washPhase == GalaxyWashMode.WAIT_FOR_EXIT && at >= washSampleFloor && quickNoticeRssi.sustainedFarAt(now)) {
            app.washMode.departed();
            washPhase = 0L;
            scheduleNow();
        }
    }

    private void recordWashSignal(String source, int rssi, long at, long now) {
        if (washPhase <= 0 || at < washSampleFloor) return;
        if (BEACON.equals(source) && CONNECTION.equals(quickNoticeSource)
                && quickNoticeRssi.hasFreshSample(now)) {
            return;
        }
        if (!Objects.equals(quickNoticeSource, source)) {
            quickNoticeRssi = new GalaxyProximityPolicy(TUNING);
            quickNoticeSource = source;
        }
        var previous = quickNoticeRssi.signalBand();
        quickNoticeRssi.receive(rssi, at, now);
        if (previous != quickNoticeRssi.signalBand()) scheduleNow();
    }

    private void hideQuickControlNotice() {
        liveIsland.clear(this);
    }

    private boolean isPhoneLocked() {
        var keyguard = getSystemService(android.app.KeyguardManager.class);
        return !screenOn || keyguard == null || keyguard.isKeyguardLocked() || keyguard.isDeviceLocked();
    }

    private GalaxyProximityPolicy noticeSignal(CarProximityEngine display, boolean unlockInWindow, boolean lockOn) {
        return unlockInWindow && display.effectiveUnlockProfile() != null
                ? display.activePolicy(ControlDirection.UNLOCK)
                : lockOn ? display.activePolicy(ControlDirection.LOCK) : quickNoticeRssi;
    }

    private boolean currentNearSignal(long now) {
        boolean connectedSample = sameVehicle && engine.sampleFresh(now);
        CarProximityEngine display = connectedSample ? engine : broadcastDistance;
        boolean unlockInWindow = run != null && run.unlock() && !app.washMode.blocked()
                && profiles.canUnlockAt(LocalDateTime.now());
        var signal = app.washMode.active() ? quickNoticeRssi
                : noticeSignal(display, unlockInWindow, run != null && run.lock());
        return signal.hasFreshSample(now) && signal.signalBand() == GalaxyProximityPolicy.Band.NEAR;
    }

    private void updateQuickControlNotice(long now, LocalDateTime time, CarProximityEngine display,
                                          boolean hasSample, boolean connectedSample, boolean unlockInWindow) {
        var cardState = app.lynkKey.cardState();
        if (!app.lynkKey.nearQuickNoticeEnabled() || app.lynkKey.noticeDismissed()
                || runtime.chargingPaused() || runtime.environmentPaused()
                || (cardState != LynkKeyAutomation.CardState.READY
                    && !(runtime.departure() != null && awaitingSameCardRefresh(cardState)))
                || !app.lynkKey.verifiedAddress(run.address())) {
            hideQuickControlNotice();
            return;
        }
        if (liveIsland.updateDeparture(this, "领克", run.id(), runtime.departure())) return;
        GalaxyProximityPolicy signal = noticeSignal(display, unlockInWindow, run.lock());
        boolean fresh = hasSample && signal.hasFreshSample(now)
                && signal.signalBand() != null
                && signal.smoothedRssi() != Integer.MIN_VALUE;
        if (!fresh && (!sameVehicle || !profiles.hasActiveNoticePlan(
                run.unlock(), run.lock(), runtime.effectivePlacePoint(), runtime.effectivePlaceWifiSsid(), time))) {
            hideQuickControlNotice();
            return;
        }
        if (now >= quickControlFeedbackUntilMs) quickControlFeedback = "";
        var band = fresh ? signal.signalBand() : null;
        String body = fresh ? new GalaxyProximity.Signal(connectedSample || sameVehicle,
                display.lastRssi(), band).label() : "蓝牙已连接 · 等待测距";
        liveIsland.update(this, "领克", band, signal.smoothedRssi(), body,
                quickControlFeedback, true, run.id());
    }

    @SuppressLint("MissingPermission")
    private void evaluateWash(long now, LynkKeyAutomation.CardState card) {
        engine.recordGate(ProximityMonitorRuntime.GateOutcome.ACTIVE, false, true);
        var snapshot = CarKeyConnections.read(this);
        boolean btOn = snapshot.state() != CarKeyConnections.State.BLUETOOTH_OFF;
        boolean canRange = app.lynkKey.nearQuickNoticeEnabled() && !app.lynkKey.noticeDismissed()
                && !runtime.chargingPaused()
                && btOn
                && card == LynkKeyAutomation.CardState.READY
                && app.lynkKey.verifiedAddress(run.address());
        if (canRange) {
            var match = app.lynkKey.checkAddress(snapshot, now);
            sameVehicle = match == LynkKeyLink.Match.BOUND;
            if (sameVehicle && CONNECTION.equals(quickNoticeSource) && quickNoticeRssi.hasFreshSample(now)) {
                broadcast.pause(GalaxyProximity.ScanState.CONNECTED);
            } else {
                broadcast.update(now, false, false, false, this::recordBroadcast, this::recordReconnectBroadcast);
            }
            updateConnectedRssi(now, sameVehicle);
        } else {
            if (connectedRssi != null) connectedRssi.stop();
            broadcast.pause(GalaxyProximity.ScanState.PAUSED);
        }
        boolean fresh = canRange && quickNoticeRssi.hasFreshSample(now);
        String status = "洗车模式 · 自动解闭锁已暂停";
        app.lynkKey.report(run, status, GalaxyProximity.ScanState.PAUSED, null,
                engine.recentTransitions(), broadcastDistance.recentTransitions());
        if (app.lynkKey.nearQuickNoticeEnabled() && !app.lynkKey.noticeDismissed() && !runtime.chargingPaused()) {
            if (now >= quickControlFeedbackUntilMs) quickControlFeedback = "";
            liveIsland.update(this, "领克",
                    fresh ? quickNoticeRssi.signalBand() : null,
                    fresh ? quickNoticeRssi.smoothedRssi() : 0,
                    washPhase == GalaxyWashMode.MANUAL ? "自动解闭锁已暂停 · 手动恢复" : "自动解闭锁已暂停",
                    quickControlFeedback,
                    fresh && card == LynkKeyAutomation.CardState.READY,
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
        boolean hasFreshSample = (sameVehicle && engine.sampleFresh(now)) || broadcastDistance.sampleFresh(now);
        if (now < nextIslandControlAt || isPhoneLocked() || runtime.environmentPaused()
                || automationBlockedByEnvironment()
                || !app.lynkKey.current(run) || !app.lynkKey.nearQuickNoticeEnabled()
                || !app.lynkKey.verifiedAddress(run.address())
                || (!app.washMode.active() && !hasFreshSample)
                || !currentNearSignal(now)
                || app.lynkKey.cardState() != LynkKeyAutomation.CardState.READY) {
            hideQuickControlNotice();
            scheduleNow();
            return;
        }
        nextIslandControlAt = now + 2_000L;
        ActionRouter.DispatchResult result = app.actions.executeLynkQuickNoticeControl(run, direction);
        boolean warning = "blocked".equals(result.state()) || "unknown".equals(result.state());
        if (warning) {
            String label = direction == ControlDirection.UNLOCK ? "通知解锁" : "通知上锁";
            app.note(label, result.note(), true);
        }
        quickControlFeedback = result.note();
        quickControlFeedbackUntilMs = SystemClock.elapsedRealtime() + QUICK_FEEDBACK_DURATION_MS;
        scheduleNow();
    }

    private void evaluateProposal(GalaxyProximityPolicy.Proposal proposal, long now, long dispatchWall) {
        MiHomeNotificationListener.recoverIfNeeded(app);
        var card = app.lynkKey.cardState();
        if (awaitingSameCardRefresh(card)) {
            engine.setWaitingReason(proposal.reconnectedReturn() ? "已确认靠近，等待官方锁态" : "等待领克小组件同步车况");
            engine.markWaitingForLockReadback();
            return;
        }
        if (card != LynkKeyAutomation.CardState.READY) return;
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
        if (!sameVehicle || !app.lynkKey.verifiedAddress(run.address())) return;
        String action = actionLabel(proposal);
        if (vehicleDriving()) {
            refreshCoordinator.resetAll();
            String reason = "车辆显示行驶中，已跳过";
            engine.recordUnlockEnd(proposal, reason);
            engine.consumeProposal(proposal);
            reportAction(action, new ActionRouter.DispatchResult("blocked", reason));
            return;
        }
        LynkKeyAutomation.ProposalLinkDecision linkDecision = LynkKeyAutomation.evaluateProposalLink(
                direction,
                app.lynkKey.connectedForControl(run),
                app.lynkKey.readyForDisconnectLock(run));
        if (linkDecision == LynkKeyAutomation.ProposalLinkDecision.HANDOFF_DISCONNECT_LOCK) {
            loseConnection(now);
            evaluateDepartureAssist(now);
            return;
        }
        if (linkDecision == LynkKeyAutomation.ProposalLinkDecision.WAIT_FOR_LINK) {
            engine.setWaitingReason("等待系统复核本车蓝牙连接");
            return;
        }
        ProximityMonitorRuntime.WidgetSnapshot snapshot = observeCurrentWidgetSnapshot(dispatchWall);
        boolean currentWidgetLocked = snapshot.state() == KeyLockRefreshCoordinator.LockState.LOCKED
                || refreshCoordinator.preRefreshLockState() == KeyLockRefreshCoordinator.LockState.LOCKED;
        boolean immediateUnlock = GalaxyKeyLockDeliveryPolicy.allowImmediateUnlockWithoutStateCheck(
                app.actions.confirmations.switchStateCheckEnabled(), direction, false,
                currentWidgetLocked, engine.isInferredLocked(),
                refreshCoordinator.freshUnlockedDuringApproach(dispatchWall));
        if (!immediateUnlock && refreshCoordinator.shouldWaitWhileRefreshing(proposal, now)) {
            engine.setWaitingReason("正在主动刷新领克卡片车况");
            engine.markWaitingForLockReadback();
            return;
        }
        boolean allowStale = immediateUnlock || refreshCoordinator.canFallbackAfterRefresh(proposal, now);
        boolean widgetStaleAllowed = allowStale && refreshCoordinator.canFallbackToStaleState(
                direction, true, false, engine.isInferredLocked(), dispatchWall);
        boolean allowInferredStaleUnlock = widgetStaleAllowed && engine.isInferredLocked();
        if (direction == ControlDirection.UNLOCK
                && refreshCoordinator.freshUnlockedDuringApproach(dispatchWall)) {
            refreshCoordinator.resetAll();
            engine.recordUnlockEnd(proposal, "本次接近期间领克卡片已显示解锁");
            engine.consumeProposal(proposal);
            return;
        }
        var requestedRun = run;
        var requestedEngine = engine;
        LocalDateTime evalTime = LocalDateTime.now();
        long selectionRevision = profiles.selectionRevision();
        long dispatchSequence = app.actions.nonProximityDispatchSeq();
        long rangingRevision = engine.rangingRevision();
        long chargingSequence = runtime.chargingSuppressions();
        int departureDbm = proposal.pocketDeparture() ? engine.pocketDepartureDbm() : Integer.MIN_VALUE;
        boolean staleUnlockFallback = direction == ControlDirection.UNLOCK && widgetStaleAllowed
                && app.widgets instanceof LynkWidgets lynkWidgets
                && (allowInferredStaleUnlock || needsStaleUnlockFallback(lynkWidgets, proposal, dispatchWall, now));
        var result = app.actions.executeLynkAutoLock(requestedRun, direction,
                proposal.approachFallback() || proposal.pocketUnlock() || proposal.pocketResume() || proposal.lateConnection(),
                proposal.minimumLockObservedAt(dispatchWall, now),
                () -> eligible(proposal, now, direction != ControlDirection.LOCK)
                        && hasPocketDepartureEvidence(proposal, dispatchWall)
                        && engine.isProposalValid(direction, run.id(), now, proposal, evalTime),
                () -> {
                    long confirmNow = SystemClock.elapsedRealtime();
                    boolean sessionReady = app.lynkKey.current(requestedRun) && run == requestedRun
                            && engine == requestedEngine
                            && selectionRevision == profiles.selectionRevision()
                            && chargingSequence == runtime.chargingSuppressions()
                            && dispatchSequence == app.actions.nonProximityDispatchSeq();
                    if (direction != ControlDirection.LOCK) {
                        return sessionReady
                                && eligible(proposal, confirmNow, true)
                                && canConfirmProposal(proposal, rangingRevision, departureDbm, widgetStaleAllowed,
                                        allowInferredStaleUnlock);
                    }
                    boolean baseLockReady = sessionReady && eligibleBase(proposal);
                    boolean liveRangeReady = baseLockReady && sameVehicle && engine.sampleFresh(confirmNow)
                            && app.lynkKey.connectedForControl(requestedRun)
                            && canConfirmProposal(proposal, rangingRevision, departureDbm, widgetStaleAllowed,
                                    allowInferredStaleUnlock);
                    return LynkKeyAutomation.canConfirmAutoLockAfterFirstTap(
                            baseLockReady,
                            liveRangeReady,
                            engine.sampleFresh(confirmNow),
                            app.lynkKey.readyForDisconnectLock(requestedRun),
                            app.lynkKey.connectedForControl(requestedRun),
                            engine.activePolicy(ControlDirection.LOCK).signalBand());
                },
                widgetStaleAllowed, direction == ControlDirection.LOCK, allowInferredStaleUnlock);
        engine.recordDispatch(direction, result.state());
        if ("waiting".equals(result.state())) {
            engine.setWaitingReason(result.note());
            return;
        }
        if ("readback".equals(result.state())) {
            if (app.widgets instanceof LynkWidgets widgets && refreshCoordinator.rejectedExpiredFallback(
                    proposal, now, dispatchWall, widgets.cachedLockObservedAt(dispatchWall))) {
                engine.recordExpiredLockState();
            }
            if (direction == ControlDirection.UNLOCK && allowStale) {
                engine.setWaitingReason(refreshCoordinator.inFlight() ? "正在主动刷新领克卡片车况" : result.note());
                engine.markWaitingForLockReadback();
                return;
            }
            triggerProposalRefresh(requestedRun, proposal, now, snapshot);
            engine.setWaitingReason(proposal.reconnectedReturn() ? "已确认靠近，等待官方锁态" : result.note());
            engine.markWaitingForLockReadback();
            return;
        }
        refreshCoordinator.resetAll();
        boolean delivered = "dispatched".equals(result.state());
        if (delivered && staleUnlockFallback) {
            engine.recordStaleUnlockFallback(proposal);
            if (immediateUnlock) {
                app.appendEvent("免状态确认已直发解锁", "已关闭开关状态确认，按"
                        + (allowInferredStaleUnlock ? "离车推算闭锁" : "卡片当前「已锁」") + "状态即刻点按解锁", false);
            } else {
                app.appendEvent("刷新超时已降级解锁", "领克卡片刷新较慢，已按"
                        + (allowInferredStaleUnlock ? "离车推算闭锁" : "刷新前「已锁」") + "状态点按解锁", false);
            }
        }
        if (!delivered) engine.recordUnlockEnd(proposal, result.note());
        if (delivered && proposal.pocketUnlock()) {
            engine.markPocketUnlocked(proposal, SystemClock.elapsedRealtime(), dispatchWall, true);
            engine.onUnlockCompleted();
        } else {
            engine.consumeProposal(proposal);
            if (delivered && direction == ControlDirection.UNLOCK) {
                engine.markUnlocked();
                engine.onUnlockCompleted();
            }
        }
        if (direction == ControlDirection.LOCK && (delivered || "satisfied".equals(result.state()))) {
            long lockElapsed = SystemClock.elapsedRealtime();
            boolean hadCarAudioDeparture = runtime.hasPendingCarAudioDeparture() || runtime.carAudioConnected();
            if (engine.recordAutoLockOutcome(delivered, hadCarAudioDeparture, lockElapsed)) {
                runtime.arbiter.lockResult("satisfied".equals(result.state()), System.currentTimeMillis(), lockElapsed);
            }
            runtime.clearCarAudioDeparture();
        }
        boolean quietDuplicateSatisfied = direction == ControlDirection.LOCK
                && "satisfied".equals(result.state())
                && engine.consumeDuplicateSatisfiedLockLog();
        reportAction(action, result, quietDuplicateSatisfied);
        if ((proposal.pocketUnlock() || proposal.pocketResume() || proposal.pocketDeparture() || proposal.lateConnection())
                && "unknown".equals(result.state())) {
            app.lynkKey.clearMonitoringIntent();
            stop("自动控锁结果未知，请核对实车后重新开始监测");
        }
    }

    private void maybePreRefreshUnlockCard(long now, LocalDateTime time, LynkKeyAutomation.CardState card) {
        if (!sameVehicle || !app.lynkKey.verifiedAddress(run.address()) || manualOverride
                || manualDispatchSeq != app.actions.nonProximityDispatchSeq()) {
            return;
        }
        boolean unlockActive = run.unlock() && profiles.canUnlockAt(time) && window.phase() == KeyRangingWindow.Phase.ACTIVE;
        boolean quickNoticeApproaching = app.lynkKey.nearQuickNoticeEnabled()
                && !app.lynkKey.noticeDismissed()
                && quickNoticeRssi.hasFreshSample(now)
                && (quickNoticeRssi.signalBand() == GalaxyProximityPolicy.Band.NEAR || quickNoticeRssi.approachingNear(now));
        boolean signatureReady = card == LynkKeyAutomation.CardState.READY && app.widgets instanceof LynkWidgets;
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
        if (!((LynkWidgets) app.widgets).checkAutomaticLock(nowWall).needsRefresh()) return;
        ProximityMonitorRuntime.WidgetSnapshot snapshot = observeCurrentWidgetSnapshot(nowWall);
        boolean currentLocked = snapshot.state() == KeyLockRefreshCoordinator.LockState.LOCKED
                || refreshCoordinator.preRefreshLockState() == KeyLockRefreshCoordinator.LockState.LOCKED;
        if (!quickNoticeApproaching && GalaxyKeyLockDeliveryPolicy.allowImmediateUnlockWithoutStateCheck(
                app.actions.confirmations.switchStateCheckEnabled(), ControlDirection.UNLOCK, false,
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
            if (app.lynkKey.current(requestedRun) && run == requestedRun) scheduleNow();
        });
    }

    private static boolean needsStaleUnlockFallback(LynkWidgets widgets, GalaxyProximityPolicy.Proposal proposal,
                                                  long wall, long elapsed) {
        var strict = widgets.checkAutomaticLock(wall);
        if (strict.needsRefresh()) return true;
        return proposal.lateConnection() && strict.observedAt() < proposal.minimumLockObservedAt(wall, elapsed);
    }

    private void triggerProposalRefresh(LynkKeyAutomation.Run expectedRun, GalaxyProximityPolicy.Proposal proposal,
                                        long now, ProximityMonitorRuntime.WidgetSnapshot snapshot) {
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
                        && latest.state() == KeyLockRefreshCoordinator.LockState.LOCKED
                        && engine.observed() == null
                        && !runtime.hasPendingCarAudioDeparture()
                        && !runtime.carAudioConnected()) {
                    engine.onConfirmedWidgetAlreadyLocked(SystemClock.elapsedRealtime());
                }
            }
            refreshCoordinator.complete(token, satisfied);
            if (app.lynkKey.current(expectedRun) && run == expectedRun) scheduleNow();
        });
    }

    private void maybeArmDisconnectLockGrace(long now) {
        if (!run.lock() || manualOverride || !app.lynkKey.matchesWidget() || !app.lynkKey.verifiedAddress(run.address())
                || runtime.suppressesAutoLockForInCabinAudio()
                || vehicleDriving()) {
            return;
        }
        var time = LocalDateTime.now();
        var lockPlan = chooseLockProfile(engine, time, chooseUnlockProfile(time));
        runtime.armKeyDisconnect(app, engine, lockPlan, now);
    }

    private void evaluateDepartureAssist(long now) {
        PowerOffDepartureGuard guard = runtime.departure();
        if (guard == null) return;
        switch (runtime.evaluateDeparture(app, engine, now)) {
            case NONE, WAIT_FOR_GRACE, WAIT_WALK_AWAY, DEFERRED_DOOR_AJAR, ABANDON -> { return; }
            case HANDOFF_TO_BLE_NEAR -> {
                app.appendEvent("离车保护", "检测到领克钥匙仍在近场，交由近距远离测距接管上锁", false);
            }
            case TRIGGER_DEPARTURE_LOCK -> {
                var time = LocalDateTime.now();
                var lockPlan = chooseLockProfile(engine, time, chooseUnlockProfile(time));
                if (!run.lock() || manualOverride || lockPlan == null || !Objects.equals(lockPlan, guard.plan)
                        || (guard.gatt() && !app.lynkKey.readyForDisconnectLock(run)) || profiles.pausedByPlug(lockPlan)
                        || app.lynkKey.cardState() != LynkKeyAutomation.CardState.READY
                        || !app.lynkKey.verifiedAddress(run.address())
                        || vehicleDriving()
                        || !(app.lynkKey.readyForDisconnectLock(run) || app.lynkKey.connectedForControl(run))) {
                    runtime.clearCarAudioDeparture();
                    return;
                }
                if (runtime.carAudioRefreshInFlight()) return;
                var requestedRun = run;
                long selectionRevision = profiles.selectionRevision();
                long expectedManualSeq = app.actions.nonProximityDispatchSeq();
                var result = app.actions.executeLynkAutoLock(
                        requestedRun,
                        ControlDirection.LOCK,
                        false,
                        0L,
                        () -> runtime.canDispatchDeparture(app, guard)
                                && (!guard.gatt() || app.lynkKey.readyForDisconnectLock(run)) && !profiles.pausedByPlug(lockPlan)
                                && !app.washMode.active() && !automationBlockedByEnvironment()
                                && !runtime.arbiter.home()
                                && !runtime.suppressesAutoLockForInCabinAudio()
                                && app.lynkKey.current(requestedRun) && run == requestedRun
                                && !manualOverride && !vehicleDriving()
                                && (app.lynkKey.readyForDisconnectLock(requestedRun)
                                        || app.lynkKey.connectedForControl(requestedRun)),
                        () -> runtime.canDispatchDeparture(app, guard)
                                && (!guard.gatt() || app.lynkKey.readyForDisconnectLock(run)) && !profiles.pausedByPlug(lockPlan)
                                && !app.washMode.active() && !automationBlockedByEnvironment()
                                && !runtime.arbiter.home()
                                && !runtime.suppressesAutoLockForInCabinAudio()
                                && app.lynkKey.current(requestedRun) && run == requestedRun
                                && selectionRevision == profiles.selectionRevision()
                                && expectedManualSeq == app.actions.nonProximityDispatchSeq()
                                && !vehicleDriving()
                                && (app.lynkKey.readyForDisconnectLock(requestedRun)
                                        || app.lynkKey.connectedForControl(requestedRun)),
                        false,
                        true);
                if ("waiting".equals(result.state())) return;
                if ("readback".equals(result.state())) {
                    if (runtime.canStartCarAudioRefresh()) {
                        runtime.beginCarAudioRefresh();
                        app.actions.refresh((state, note) -> {
                            if (runtime.departure() != guard) return;
                            runtime.finishCarAudioRefresh();
                            if (app.lynkKey.current(requestedRun) && run == requestedRun) scheduleNow();
                        });
                    }
                    return;
                }
                runtime.finishDepartureDispatch(guard, result.state());
                if ("dispatched".equals(result.state()) || "satisfied".equals(result.state())) {
                    engine.suppressPocketVisit(SystemClock.elapsedRealtime());
                    runtime.arbiter.lockResult("satisfied".equals(result.state()),
                            System.currentTimeMillis(), SystemClock.elapsedRealtime());
                    engine.onLocalLockTriggered();
                }
                reportAction(guard.gatt() ? "离车断连上锁" : "车机蓝牙断连上锁", result);
            }
        }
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
                || profiles.pausedByPlug(choice)) return false;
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

    private boolean eligibleBase(GalaxyProximityPolicy.Proposal proposal) {
        ControlDirection direction = proposal.direction();
        return !app.washMode.active()
                && !automationBlockedByEnvironment()
                && !(direction == ControlDirection.LOCK && runtime.suppressesAutoLockForInCabinAudio())
                && !runtime.arbiter.home()
                && (direction == ControlDirection.LOCK || (!app.washMode.blocked() && !runtime.arbiter.blockUnlock()))
                && app.lynkKey.current(run) && run.enabled(direction) && !manualOverride
                && (!(proposal.pocketUnlock() || proposal.pocketResume() || proposal.lateConnection())
                        || manualDispatchSeq == app.actions.nonProximityDispatchSeq())
                && !vehicleDriving()
                && (direction == ControlDirection.LOCK ? lockChoiceStillMatches() : unlockChoiceStillMatches(proposal.pocketUnlock()));
    }

    private boolean eligible(GalaxyProximityPolicy.Proposal proposal, long nowElapsedMs, boolean requireLiveConnection) {
        if (!eligibleBase(proposal) || !sameVehicle || !engine.sampleFresh(nowElapsedMs)) return false;
        if (requireLiveConnection) return app.lynkKey.connectedForControl(run);
        return app.lynkKey.connectedForControl(run) || app.lynkKey.readyForDisconnectLock(run);
    }

    private boolean shouldWatchPocket(GalaxyUnlockProfiles.Choice choice, long now) {
        return !runtime.cabin.saving() && choice != null && choice.pocketUnlock() && window.phase() == KeyRangingWindow.Phase.ACTIVE && !manualOverride
                && manualDispatchSeq == app.actions.nonProximityDispatchSeq() && engine.pocketMonitoring(now);
    }

    private GalaxyKeyLockDeliveryPolicy.LockEvidence pocketLockEvidence(long nowWall) {
        return pocketLockEvidence(nowWall, null);
    }

    private GalaxyKeyLockDeliveryPolicy.LockEvidence pocketLockEvidence(long nowWall, ControlDirection allowStaleDirection) {
        if (!app.lynkKey.matchesWidget() || !(app.widgets instanceof LynkWidgets widgets)) {
            return GalaxyKeyLockDeliveryPolicy.LockEvidence.UNKNOWN;
        }
        var check = widgets.checkAutomaticLock(nowWall, allowStaleDirection);
        return check.locked() == null ? GalaxyKeyLockDeliveryPolicy.LockEvidence.UNKNOWN
                : new GalaxyKeyLockDeliveryPolicy.LockEvidence(true, check.locked(), check.observedAt());
    }

    private boolean hasPocketDepartureEvidence(GalaxyProximityPolicy.Proposal proposal, long wall) {
        if (!proposal.pocketDeparture()) return true;
        return manualDispatchSeq == app.actions.nonProximityDispatchSeq()
                && GalaxyKeyLockDeliveryPolicy.confirmsUnlockedAfter(
                        pocketLockEvidence(wall, null), engine.pocketUnlockDispatchWall(), wall);
    }

    private ProximityMonitorRuntime.WidgetSnapshot observeCurrentWidgetSnapshot(long nowWall) {
        if (!app.lynkKey.matchesWidget() || !(app.widgets instanceof LynkWidgets widgets)) {
            return ProximityMonitorRuntime.WidgetSnapshot.UNKNOWN;
        }
        var check = widgets.checkAutomaticLock(nowWall);
        KeyLockRefreshCoordinator.LockState freshState = KeyLockRefreshCoordinator.LockState.UNKNOWN;
        long freshAt = 0L;
        if (check.locked() != null && check.observedAt() > 0L) {
            freshState = check.locked()
                    ? KeyLockRefreshCoordinator.LockState.LOCKED
                    : KeyLockRefreshCoordinator.LockState.UNLOCKED;
            freshAt = check.observedAt();
        }
        var cachedLocked = widgets.checkAutomaticLock(nowWall, ControlDirection.UNLOCK, false);
        boolean hasCachedLocked = cachedLocked.target() != null
                && Boolean.TRUE.equals(cachedLocked.locked())
                && cachedLocked.observedAt() > 0L;
        return ProximityMonitorRuntime.reconcileWidgetLock(
                refreshCoordinator, engine, freshState, freshAt, widgets.liveLockEventAt(),
                hasCachedLocked, cachedLocked.observedAt());
    }

    private boolean canConfirmProposal(GalaxyProximityPolicy.Proposal proposal, long rangeRevision, int departureDbm,
                                       boolean allowStale, boolean allowInferredStaleUnlock) {
        if (proposal.pocketUnlock()) {
            return engine.canConfirmPocketUnlock(proposal, chooseUnlockProfile(LocalDateTime.now()),
                    pocket.coveredSince(), SystemClock.elapsedRealtime());
        }
        var policy = engine.activePolicy(proposal.direction());
        if (proposal.pocketResume() && engine.rangingRevision() != rangeRevision) return false;
        if (proposal.lateConnection()) {
            long wall = System.currentTimeMillis();
            boolean fallbackUnlock = allowStale && proposal.direction() == ControlDirection.UNLOCK;
            if (fallbackUnlock && allowInferredStaleUnlock) {
                if (engine.rangingRevision() != rangeRevision
                        || refreshCoordinator.freshUnlockedDuringApproach(wall)
                        || !(app.widgets instanceof LynkWidgets widgets)
                        || widgets.checkAutomaticLock(wall, ControlDirection.UNLOCK, true).target() == null) {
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
                || policy.smoothedRssi() > departureDbm)) return false;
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

    private void stop(String status) {
        endRanging();
        app.lynkKey.finished(run, status);
        stopSelf();
    }

    private void endRanging() {
        runtime.stopEnvironmentObservers(this);
        main.removeCallbacks(tick);
        if (pocket != null) pocket.reset();
        reconnectDiscovery.clear();
        if (app != null) {
            app.lynkKey.setMonitorObserver(null);
            app.lynkKey.setBusyStateSupplier(null);
        }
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
        runtime.stopCarAudio(this);
        if (officialWake != null) officialWake.cancel();
        runtime.resetLocationState();
        transport.stop(this);
        if (connectedRssi != null) connectedRssi.stop();
        refreshCoordinator.resetAll();
        runtime.clearCarAudioDeparture();
        washPhase = 0L;
        hideQuickControlNotice();
        releaseWake();
    }

    private void suspendLynkRangingForEnvironment(long now) {
        if (scheduledWake != null) getSystemService(AlarmManager.class).cancel(windowAlarm);
        scheduledWake = null;
        window.invalidate();
        pocket.reset();
        sameVehicle = false;
        sameVehicleConnectedSinceMs = -1L;
        wakeAllowed = false;
        wakeVisit.reset();
        officialWake.cancel();
        reconnectDiscovery.clear();
        app.lynkKey.clearObservation();
        refreshCoordinator.resetAll();
        runtime.clearCarAudioDeparture();
        connectedRssi.stop();
        broadcast.pause(GalaxyProximity.ScanState.PAUSED);
        releaseWake();
        runtime.stopLocation();
        engine.suspendAutomation(now);
        broadcastDistance.suspendAutomation(now);
        broadcastDistanceSampleAt = -1L;
        hideQuickControlNotice();
    }

    private void pauseForCharging(ProximityMonitorRuntime.GateEvaluation env) {
        if (!env.enteredPause()) return;
        suspendLynkRangingForEnvironment(SystemClock.elapsedRealtime());
        engine.recordChargingSuppression(runtime.charging.plug(), env.suppressionSequence());
        app.lynkKey.report(run, env.statusText(), GalaxyProximity.ScanState.PAUSED, null,
                engine.recentTransitions(), broadcastDistance.recentTransitions());
    }

    private boolean automationBlockedByEnvironment() {
        return runtime.automationBlockedByEnvironment(app);
    }

    private void pauseForNetwork(ProximityMonitorRuntime.GateEvaluation env) {
        if (env.enteredPause()) {
            suspendLynkRangingForEnvironment(SystemClock.elapsedRealtime());
            engine.recordNetworkSuppression(env.ssid(), env.suppressionSequence());
        }
        app.lynkKey.report(run, env.statusText(), GalaxyProximity.ScanState.PAUSED, null,
                engine.recentTransitions(), broadcastDistance.recentTransitions());
    }


    @Override public void onDestroy() {
        endRanging();
        if (app != null) app.lynkKey.finished(run, "领克钥匙监测已停止");
        super.onDestroy();
    }
}
