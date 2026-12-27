package com.otrong.carcontrol.phone;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.function.LongFunction;
import java.util.function.Supplier;

/**
 * Shared foreground-service runtime coordinator for BLE proximity key monitors
 * ({@link GalaxyProximityService}, {@link LynkKeyService}, and {@link GenericKeyService}).
 *
 * <p>Consolidates charging/Wi-Fi suppression gates, home proximity arbitration,
 * BLE peer encryption tracking, partial wake-lock renewal, Android 12+ foreground
 * location service promotion, widget lock-state reconciliation, and disconnect-lock
 * departure evidence checks without coupling brand-specific BLE protocols.
 */
final class ProximityMonitorRuntime {
    static final long RANGE_WAKE_MS = 20_000L;
    static final long WAKE_RENEW_MS = 8_000L;
    static final long DISCONNECT_LOCK_GRACE_MS = 12_000L;
    static final long DISCONNECT_NEAR_MAX_AGE_MS = 20_000L;
    static final long CAR_AUDIO_BLE_CORROBORATION_WINDOW_MS = 60_000L;
    static final String CHARGING_PAUSED_STATUS = "手机充电中 · 自动解闭锁已暂停";
    static final String CAR_AUDIO_IN_CABIN_STATUS = "车机蓝牙已连接 · 在车防误锁生效中";
    static final String CAR_AUDIO_DISCONNECTED_VERIFYING_STATUS = "车机蓝牙刚断开 · 正在确认离车补锁条件";
    static final String ACTION_TOGGLE_WASH = "com.otrong.carcontrol.phone.MONITOR_TOGGLE_WASH";

    enum GateOutcome { ACTIVE, PAUSED_CHARGING, PAUSED_NETWORK }

    record GateEvaluation(GateOutcome outcome, boolean enteredPause, boolean homeChanged,
                          String ssid, String statusText, long suppressionSequence) {}

    record WidgetSnapshot(KeyLockRefreshCoordinator.LockState state, long observedWallMs) {
        static final WidgetSnapshot UNKNOWN = new WidgetSnapshot(KeyLockRefreshCoordinator.LockState.UNKNOWN, 0L);

        GalaxyKeyLockDeliveryPolicy.LockEvidence lockEvidence() {
            return new GalaxyKeyLockDeliveryPolicy.LockEvidence(state != KeyLockRefreshCoordinator.LockState.UNKNOWN,
                    state == KeyLockRefreshCoordinator.LockState.LOCKED, observedWallMs);
        }
    }

    final ChargingGate charging = new ChargingGate();
    final NetworkSuppressionGate network = new NetworkSuppressionGate();
    final NetworkProximityArbiter arbiter = new NetworkProximityArbiter();
    final KeyPeerEncryption peerEncryption = new KeyPeerEncryption();
    final GenericKeyCarAudioMonitor carAudio = new GenericKeyCarAudioMonitor();
    final CabinPowerPolicy cabin = new CabinPowerPolicy();

    private String monitoredCarAudioAddress = "";
    private long lastBleNearAtElapsedMs = -1L;
    private boolean carAudioRefreshInFlight;
    private boolean carAudioRefreshFailed;
    private boolean carAudioDepartureLatched;

    private boolean chargingPaused;
    private long chargingSuppressions;
    private boolean networkPaused;
    private long networkSuppressions;

    private PowerManager.WakeLock rangingWake;
    private final Object wakeTiming = new Object();
    private long nextWakeRenewAtMs;

    private GalaxyUnlockLocation location;
    private GalaxyUnlockProfiles.Point stickyPluggedLocation;
    private boolean locationForeground;
    private boolean triedLocationForeground;

    boolean chargingPaused() { return chargingPaused; }
    boolean networkPaused() { return networkPaused; }
    boolean environmentPaused() { return chargingPaused || networkPaused; }
    long chargingSuppressions() { return chargingSuppressions; }
    long networkSuppressions() { return networkSuppressions; }

    static String networkPausedStatus(String ssid) {
        return "已连上「" + (ssid == null ? "" : ssid) + "」· 自动解闭锁已暂停";
    }

    void startEnvironmentObservers(Context context, Handler main,
                                   Runnable onChargingChange, Runnable onNetworkChange) {
        charging.start(context, onChargingChange);
        network.start(context, onNetworkChange);
        peerEncryption.start(context, main);
    }

    void stopEnvironmentObservers(Context context) {
        charging.stop(context);
        network.stop(context);
        stopCarAudio(context);
        arbiter.reset();
        peerEncryption.stop(context);
        chargingPaused = false;
        chargingSuppressions = 0L;
        networkPaused = false;
        networkSuppressions = 0L;
        stickyPluggedLocation = null;
    }

    boolean carAudioConnected() { return carAudio.connected(); }

    boolean carAudioStableInCabin(long nowElapsedMs) {
        return carAudio.stableInCabinAt(nowElapsedMs);
    }

    boolean carAudioSustainedForDepartureAt(long nowElapsedMs) {
        return carAudio.connectedDurationAt(nowElapsedMs)
                >= GenericKeyCarAudioMonitor.MIN_STANDALONE_DEPARTURE_CONNECTED_MS;
    }

    void latchCarAudioDepartureAttempt() {
        carAudioDepartureLatched = true;
    }

    void rearmCarAudioDepartureLatch() {
        carAudioDepartureLatched = false;
    }

    boolean isCarAudioDepartureLatched() {
        return carAudioDepartureLatched;
    }

    boolean suppressesAutoLockForInCabinAudio() {
        return GenericKeyCarAudioMonitor.suppressesAutoLock(carAudio.connected());
    }

    boolean hasPendingCarAudioDeparture() {
        return carAudio.disconnectedAtElapsedMs() > 0L;
    }

    boolean carAudioRefreshInFlight() { return carAudioRefreshInFlight; }

    boolean canStartCarAudioRefresh() {
        return !carAudioRefreshInFlight && !carAudioRefreshFailed;
    }

    void beginCarAudioRefresh() { carAudioRefreshInFlight = true; }

    void finishCarAudioRefresh(boolean refreshed) {
        carAudioRefreshInFlight = false;
        carAudioRefreshFailed = !refreshed;
    }

    void resetSessionCarAudioState() {
        cabin.reset();
        lastBleNearAtElapsedMs = -1L;
        carAudioDepartureLatched = false;
        clearCarAudioDeparture();
    }

    void clearCarAudioDeparture() {
        carAudio.clearPendingDisconnect();
        carAudioRefreshInFlight = false;
        carAudioRefreshFailed = false;
    }

    void syncCarAudio(Context context, Handler main, String targetAddress,
                      Runnable onChanged, long nowElapsedMs) {
        String normalized = targetAddress == null ? "" : GenericKeyProfile.normalizeMac(targetAddress);
        if (!Objects.equals(monitoredCarAudioAddress, normalized)) {
            carAudio.stop(context);
            monitoredCarAudioAddress = normalized;
            resetSessionCarAudioState();
            if (!normalized.isEmpty()) {
                carAudio.start(context, main, normalized, onChanged);
            }
        }
        carAudio.pollNow(nowElapsedMs);
        cabin.observeAudio(carAudio.connected(), carAudio.verifiedProfileSinceMs(), nowElapsedMs);
    }

    void stopCarAudio(Context context) {
        carAudio.stop(context);
        monitoredCarAudioAddress = "";
        resetSessionCarAudioState();
    }

    void updateCabinPower(long now, CarProximityEngine engine, GalaxyWidgets widgets,
                          LongFunction<GalaxyKeyLockDeliveryPolicy.LockEvidence> readEvidence,
                          boolean busy, boolean needsDistance, boolean unlockedVisit) {
        if (!cabin.stable(now) || busy || engine.observed() != null || hasPendingCarAudioDeparture()
                || carAudioRefreshInFlight || arbiter.home() || environmentPaused()) {
            cabin.interrupt();
            return;
        }
        long wall = System.currentTimeMillis();
        long approach = engine.currentApproachStartedWallMs();
        boolean nearVisit = unlockedVisit && GenericKeyCarAudioMonitor.isBleNearRecently(lastBleNearAtElapsedMs, now);
        var evidence = CabinPowerPolicy.evidence(readEvidence.apply(wall), drivingReportAt(widgets, approach, wall),
                approach, wall, engine.isInferredLocked(), nearVisit);
        cabin.evaluate(now, needsDistance, evidence);
    }

    private static long drivingReportAt(GalaxyWidgets widgets, long approach, long wall) {
        var card = widgets == null ? null : widgets.primary();
        if (card == null) return 0L;
        var status = widgets.read();
        if (!CabinPowerPolicy.freshForApproach(status.updatedAt(), approach, wall)
                || !CabinPowerPolicy.reportsDriving(status.motion())) return 0L;
        return widgets.freshLockObservedAt(card, wall);
    }

    void observeBleNearForCarAudio(int rssi, int farDbm, long sampleAtElapsedMs) {
        if (rssi > farDbm + 3) {
            lastBleNearAtElapsedMs = Math.max(lastBleNearAtElapsedMs, sampleAtElapsedMs);
            carAudioDepartureLatched = false;
        }
    }

    /**
     * Silently suppresses LOCK proposals while associated Car Audio Classic Bluetooth is connected,
     * clearing any BLE disconnect-lock grace while preserving the proposal inside {@code lockPolicy}
     * up to its {@code requestAgeMs} window so an imminent audio disconnect can lock without delay.
     */
    GalaxyProximityPolicy.Proposal filterProposalForInCabinAudio(GalaxyProximityPolicy.Proposal proposal,
                                                                 Runnable clearBleDisconnectGrace) {
        if (proposal != null && proposal.direction() == ControlDirection.LOCK
                && suppressesAutoLockForInCabinAudio()) {
            if (clearBleDisconnectGrace != null) clearBleDisconnectGrace.run();
            return null;
        }
        return proposal;
    }

    /**
     * Determines whether departure locking after a Car Audio Bluetooth disconnect can safely be
     * handed off to BLE proximity ranging instead of firing {@code TRIGGER_DEPARTURE_LOCK}.
     *
     * <p>Handing off to BLE is safe only when:
     * <ol>
     *   <li>BLE is currently in a state capable of proposing future departure locks
     *       ({@code bleCanProposeDepartureLock} — e.g. active bound GATT link on Galaxy/Lynk, or
     *       active scan/GATT ranging on Generic),</li>
     *   <li>a near-vehicle BLE reading was observed within {@code BLE_NEAR_FRESH_MS},</li>
     *   <li>{@code lockPolicy} is actively armed in {@link GalaxyProximityPolicy.Visit#NEAR}
     *       (preventing stranded handoffs when mid-drive pocket shielding shifted visit to AWAY), and</li>
     *   <li>BLE is not already in {@link GalaxyProximityPolicy.Band#FAR}.</li>
     * </ol>
     */
    static boolean canBleTakeOverCarAudioDeparture(boolean bleCanProposeDepartureLock,
                                                   long lastBleNearAtElapsedMs,
                                                   long nowElapsedMs,
                                                   boolean sampleFresh,
                                                   GalaxyProximityPolicy.Visit lockVisit,
                                                   GalaxyProximityPolicy.Band lockBand) {
        if (!bleCanProposeDepartureLock
                || !GenericKeyCarAudioMonitor.isBleNearRecently(lastBleNearAtElapsedMs, nowElapsedMs)
                || lockVisit != GalaxyProximityPolicy.Visit.NEAR) {
            return false;
        }
        return !sampleFresh || lockBand != GalaxyProximityPolicy.Band.FAR;
    }

    static boolean isCorroboratedCarAudioDeparture(long disconnectedAtElapsedMs,
                                                   long nowElapsedMs,
                                                   long sessionDurationMs,
                                                   long lastBleNearAtElapsedMs,
                                                   boolean departureLatched,
                                                   boolean engineInferredLocked) {
        if (disconnectedAtElapsedMs <= 0L || departureLatched) {
            return false;
        }
        boolean recentBleNear = lastBleNearAtElapsedMs > 0L
                && nowElapsedMs >= lastBleNearAtElapsedMs
                && (lastBleNearAtElapsedMs >= disconnectedAtElapsedMs
                    || (disconnectedAtElapsedMs - lastBleNearAtElapsedMs) <= CAR_AUDIO_BLE_CORROBORATION_WINDOW_MS);
        if (recentBleNear) {
            return true;
        }
        return !engineInferredLocked
                && sessionDurationMs >= GenericKeyCarAudioMonitor.MIN_STANDALONE_DEPARTURE_CONNECTED_MS;
    }

    GenericKeyCarAudioMonitor.DepartureDecision evaluateCarAudioDeparture(boolean lockEnabled,
                                                                          boolean manualOverride,
                                                                          CarProximityEngine engine,
                                                                          boolean bleCanProposeDepartureLock,
                                                                          long nowElapsedMs) {
        long disconnectedAt = carAudio.disconnectedAtElapsedMs();
        if (disconnectedAt <= 0L) return GenericKeyCarAudioMonitor.DepartureDecision.NONE;
        if (!isCorroboratedCarAudioDeparture(
                disconnectedAt,
                nowElapsedMs,
                carAudio.lastDisconnectedSessionDurationMs(),
                lastBleNearAtElapsedMs,
                carAudioDepartureLatched,
                engine != null && engine.isInferredLocked())) {
            return GenericKeyCarAudioMonitor.DepartureDecision.NONE;
        }
        var lockPolicy = engine.activePolicy(ControlDirection.LOCK);
        boolean bleTakeover = canBleTakeOverCarAudioDeparture(
                bleCanProposeDepartureLock,
                lastBleNearAtElapsedMs,
                nowElapsedMs,
                engine.sampleFresh(nowElapsedMs),
                lockPolicy.visit(),
                lockPolicy.signalBand());
        return GenericKeyCarAudioMonitor.evaluateDeparture(
                lockEnabled && !manualOverride && !arbiter.home(),
                carAudio.connected(),
                disconnectedAt,
                nowElapsedMs,
                bleTakeover);
    }

    String carAudioBindingDetailLine(String configuredCarAudioAddress) {
        if (configuredCarAudioAddress == null || configuredCarAudioAddress.isEmpty()) return "";
        return "关联车机 · " + (carAudio.connected() ? "已连接（防车内误锁）" : "未连接");
    }

    boolean strictNetworkPause(GarageApp app) {
        return strictNetworkPause(app.smartNetworkSuppression(), app.networkSuppressionEnabled(),
                app.networkSuppressionSsids(), app.networkSuppressionMinDbm());
    }

    boolean strictNetworkPause(boolean smartSuppression, boolean networkSuppressionEnabled,
                               List<String> ssids, int minDbm) {
        return !smartSuppression && network.blocksAutomation(networkSuppressionEnabled, ssids, minDbm);
    }

    private void refreshNetworkIfNeeded(GarageApp app) {
        if (app != null && app.networkSuppressionEnabled()
                && (app.phoneVisible() || !network.snapshot().hasSsid())) {
            network.refresh(app);
        }
    }

    boolean automationBlockedByEnvironment(GarageApp app) {
        refreshNetworkIfNeeded(app);
        return charging.blocksAutomation(app.pauseKeyWhileCharging()) || strictNetworkPause(app);
    }

    boolean syncWashEnvironmentState(GarageApp app) {
        refreshNetworkIfNeeded(app);
        chargingPaused = charging.blocksAutomation(app.pauseKeyWhileCharging());
        networkPaused = strictNetworkPause(app);
        return !chargingPaused && !networkPaused;
    }

    GateEvaluation evaluateEnvironment(GarageApp app, boolean lockEnabled, boolean lockInProgress, long nowElapsedMs) {
        refreshNetworkIfNeeded(app);
        return evaluateEnvironment(
                app.pauseKeyWhileCharging(),
                app.smartNetworkSuppression(),
                app.networkSuppressionEnabled(),
                app.networkSuppressionSsids(),
                app.networkSuppressionMinDbm(),
                lockEnabled,
                lockInProgress,
                nowElapsedMs);
    }

    GateEvaluation evaluateEnvironment(boolean pauseWhileCharging, boolean smartSuppression,
                                       boolean networkSuppressionEnabled, List<String> configuredSsids,
                                       int minDbm, boolean lockEnabled, boolean lockInProgress,
                                       long nowElapsedMs) {
        if (charging.blocksAutomation(pauseWhileCharging)) {
            arbiter.reset();
            networkPaused = false;
            boolean entered = !chargingPaused;
            chargingPaused = true;
            long sequence = entered ? ++chargingSuppressions : chargingSuppressions;
            if (entered) KeyRuntimeHistory.INSTANCE.paused(KeyRuntimeHistory.Pause.CHARGING, nowElapsedMs);
            return new GateEvaluation(GateOutcome.PAUSED_CHARGING, entered, false, "", CHARGING_PAUSED_STATUS, sequence);
        }
        chargingPaused = false;
        List<String> smartNetworks = smartSuppression && configuredSsids != null ? configuredSsids : List.of();
        boolean smart = !smartNetworks.isEmpty();
        var wifi = network.snapshot();
        boolean wasHome = arbiter.home();
        arbiter.update(smart, wifi, smart && NetworkSuppressionGate.matchesNetwork(wifi.ssid(), smartNetworks),
                lockEnabled, lockInProgress, nowElapsedMs, minDbm);
        boolean homeChanged = wasHome != arbiter.home();
        if (strictNetworkPause(smartSuppression, networkSuppressionEnabled, configuredSsids, minDbm)) {
            String ssid = network.connectedSsid();
            boolean entered = !networkPaused;
            networkPaused = true;
            long sequence = entered ? ++networkSuppressions : networkSuppressions;
            if (entered) KeyRuntimeHistory.INSTANCE.paused(KeyRuntimeHistory.Pause.NETWORK, nowElapsedMs);
            return new GateEvaluation(GateOutcome.PAUSED_NETWORK, entered, homeChanged, ssid,
                    networkPausedStatus(ssid), sequence);
        }
        networkPaused = false;
        return new GateEvaluation(GateOutcome.ACTIVE, false, homeChanged, "", "", 0L);
    }

    void initWakeLock(Context context, String wakeTag) {
        PowerManager power = context.getSystemService(PowerManager.class);
        if (power != null && rangingWake == null) {
            rangingWake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, wakeTag);
            rangingWake.setReferenceCounted(false);
        }
    }

    static boolean shouldRenewWake(boolean held, long nowElapsedMs, long nextWakeRenewAtMs) {
        return !held || nowElapsedMs >= nextWakeRenewAtMs;
    }

    void updateWakeLock(boolean shouldHold, long nowElapsedMs) {
        if (rangingWake == null) return;
        if (shouldHold && !cabin.saving()) {
            if (shouldRenewWake(rangingWake.isHeld(), nowElapsedMs, nextWakeRenewAtMs)) {
                rangingWake.acquire(RANGE_WAKE_MS);
                KeyRuntimeHistory.INSTANCE.wake(wakeTiming, nowElapsedMs, RANGE_WAKE_MS);
                nextWakeRenewAtMs = nowElapsedMs + WAKE_RENEW_MS;
            }
        } else {
            releaseWakeLock();
        }
    }

    void releaseWakeLock() {
        if (nextWakeRenewAtMs != 0L) {
            KeyRuntimeHistory.INSTANCE.wake(wakeTiming, SystemClock.elapsedRealtime(), 0L);
            nextWakeRenewAtMs = 0L;
        }
        if (rangingWake != null && rangingWake.isHeld()) {
            rangingWake.release();
        }
    }

    void initLocation(Context context) {
        location = new GalaxyUnlockLocation(context);
        locationForeground = false;
        triedLocationForeground = false;
    }

    GalaxyUnlockLocation location() {
        return location;
    }

    void cancelInFlightLocationOnly() {
        if (location != null) location.cancelInFlight();
    }

    GalaxyUnlockProfiles.Point effectivePlugPauseLocation(boolean vehiclePlugged) {
        GalaxyUnlockProfiles.Point live = location == null ? null : location.current();
        if (!vehiclePlugged) {
            stickyPluggedLocation = null;
            return live;
        }
        if (live != null) {
            stickyPluggedLocation = live;
            return live;
        }
        return stickyPluggedLocation;
    }

    void stopLocation() {
        if (location != null) location.stop();
    }

    void resetLocationState() {
        stopLocation();
        stickyPluggedLocation = null;
        locationForeground = false;
        triedLocationForeground = false;
    }

    /**
     * Promotes the foreground service bitmask to include {@code FOREGROUND_SERVICE_TYPE_LOCATION}
     * while the app UI is visible when Wi-Fi suppression is configured (without activating GPS
     * providers), so Android 11+ continues delivering unredacted Wi-Fi SSIDs after screen-off
     * even when {@code evaluateEnvironment} returns early into {@code PAUSED_NETWORK} or {@code HOME}.
     */
    void syncLocationForegroundForSuppression(Service service,
                                              GarageApp app,
                                              int noticeId,
                                              Supplier<Notification> notificationSupplier) {
        if (service == null || app == null || !app.networkSuppressionEnabled()
                || app.networkSuppressionSsids().isEmpty()) {
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !GalaxyUnlockLocation.allowed(service)) {
            return;
        }
        ensureLocationForegroundIfVisible(service, app, noticeId, notificationSupplier);
    }

    private boolean ensureLocationForegroundIfVisible(Service service,
                                                      GarageApp app,
                                                      int noticeId,
                                                      Supplier<Notification> notificationSupplier) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false;
        if (locationForeground) return true;
        if (app == null || !app.phoneVisible()) {
            triedLocationForeground = false;
            return false;
        }
        if (triedLocationForeground) return false;
        triedLocationForeground = true;
        try {
            service.startForeground(noticeId, notificationSupplier.get(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                            | ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            locationForeground = true;
            return true;
        } catch (SecurityException | IllegalStateException unavailable) {
            return false;
        }
    }

    void syncLocationTracking(Service service, GarageApp app, int noticeId,
                              Supplier<Notification> notificationSupplier,
                              GalaxyUnlockProfiles profiles, boolean unlockEnabled, boolean lockEnabled,
                              boolean preparingUnlockWindow, boolean hasRecentSignal,
                              boolean suppressForHome, boolean stopWhenSignalIdle) {
        if (location == null) return;
        if (suppressForHome) {
            location.stop();
            return;
        }
        boolean unlockPlaces = unlockEnabled && profiles.hasEnabledPlaces(ControlDirection.UNLOCK);
        boolean lockPlaces = lockEnabled && profiles.hasEnabledPlaces(ControlDirection.LOCK);
        if (cabin.saving() && !lockPlaces) {
            location.cancelInFlight();
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !(unlockPlaces || lockPlaces)
                || !GalaxyUnlockLocation.allowed(service)) {
            location.stop();
            if (app == null || !app.networkSuppressionEnabled() || app.networkSuppressionSsids().isEmpty()) {
                triedLocationForeground = false;
            }
            return;
        }
        if (!ensureLocationForegroundIfVisible(service, app, noticeId, notificationSupplier)) {
            return;
        }
        LocalDateTime time = LocalDateTime.now();
        boolean activePlaces = (unlockPlaces && (preparingUnlockWindow || profiles.hasActivePlaces(time, ControlDirection.UNLOCK)))
                || (lockPlaces && profiles.hasActivePlaces(time, ControlDirection.LOCK));
        if (!activePlaces) {
            location.stop();
        } else if (hasRecentSignal || (lockPlaces && cabin.recovering(SystemClock.elapsedRealtime()))) {
            location.startIfAvailable();
        } else if (stopWhenSignalIdle) {
            location.stop();
        }
    }

    static Notification buildMonitorNotification(Context context, String channelId, String channelName,
                                                 boolean createChannel, int noticeId, String title,
                                                 String contentText, Intent stopIntent, boolean quietOnce) {
        return buildMonitorNotification(context, channelId, channelName, createChannel, noticeId,
                title, contentText, stopIntent, null, "", quietOnce);
    }

    static Notification buildMonitorNotification(Context context, String channelId, String channelName,
                                                 boolean createChannel, int noticeId, String title,
                                                 String contentText, Intent stopIntent,
                                                 Intent washIntent, String washActionLabel,
                                                 boolean quietOnce) {
        if (createChannel) {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(
                        new NotificationChannel(channelId, channelName, NotificationManager.IMPORTANCE_LOW));
            }
        }
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent stop = PendingIntent.getService(context, noticeId, stopIntent, flags);
        PendingIntent open = GalaxyLiveIsland.openKeyPanel(context, noticeId);
        Notification.Builder builder = new Notification.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_garage)
                .setContentTitle(title)
                .setContentText(contentText)
                .setContentIntent(open)
                .setOngoing(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE);
        if (washIntent != null && washActionLabel != null && !washActionLabel.isEmpty()) {
            PendingIntent wash = PendingIntent.getService(context, noticeId + 50, washIntent, flags);
            builder.addAction(new Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_garage), washActionLabel, wash).build());
        }
        builder.addAction(new Notification.Action.Builder(
                Icon.createWithResource(context, R.drawable.ic_garage), "停止监测", stop).build());
        if (quietOnce) {
            builder.setShowWhen(false).setOnlyAlertOnce(true);
        }
        return builder.build();
    }

    static WidgetSnapshot reconcileWidgetLock(KeyLockRefreshCoordinator refreshCoordinator,
                                              CarProximityEngine engine,
                                              KeyLockRefreshCoordinator.LockState freshState,
                                              long freshObservedWallMs,
                                              boolean cachedLockedAvailable,
                                              long cachedLockedObservedWallMs) {
        return reconcileWidgetLock(refreshCoordinator, engine, freshState, freshObservedWallMs, 0L,
                cachedLockedAvailable, cachedLockedObservedWallMs);
    }

    static WidgetSnapshot reconcileWidgetLock(KeyLockRefreshCoordinator refreshCoordinator,
                                              CarProximityEngine engine,
                                              KeyLockRefreshCoordinator.LockState freshState,
                                              long freshObservedWallMs,
                                              long liveLockEventWallMs,
                                              boolean cachedLockedAvailable,
                                              long cachedLockedObservedWallMs) {
        if (freshState != null && freshState != KeyLockRefreshCoordinator.LockState.UNKNOWN && freshObservedWallMs > 0L) {
            long effectiveWallMs = freshState == KeyLockRefreshCoordinator.LockState.UNLOCKED && liveLockEventWallMs > 0L
                    ? Math.min(freshObservedWallMs, liveLockEventWallMs)
                    : freshObservedWallMs;
            refreshCoordinator.observeWidgetSnapshot(freshState, effectiveWallMs);
            if (freshState == KeyLockRefreshCoordinator.LockState.UNLOCKED
                    && engine.currentApproachStartedWallMs() > 0L
                    && effectiveWallMs >= engine.currentApproachStartedWallMs()) {
                engine.onFreshUnlockedObserved();
            }
            return new WidgetSnapshot(freshState, effectiveWallMs);
        }
        if (cachedLockedAvailable && cachedLockedObservedWallMs > 0L) {
            refreshCoordinator.observeWidgetSnapshot(KeyLockRefreshCoordinator.LockState.LOCKED, cachedLockedObservedWallMs);
            return new WidgetSnapshot(KeyLockRefreshCoordinator.LockState.LOCKED, cachedLockedObservedWallMs);
        }
        return new WidgetSnapshot(refreshCoordinator.preRefreshLockState(), refreshCoordinator.preRefreshLockStateAtMs());
    }

    /**
     * Checks whether a completed widget refresh delivered a genuinely post-approach lock reading,
     * rather than re-displaying an unchanged pre-approach UNLOCKED cache.
     */
    static boolean refreshSatisfiedUnlockReadback(String refreshState,
                                                  KeyLockRefreshCoordinator.LockState currentState,
                                                  long effectiveStateWallMs,
                                                  long approachStartedWallMs) {
        if (!"refreshed".equals(refreshState)) return false;
        if (currentState == KeyLockRefreshCoordinator.LockState.UNLOCKED
                && approachStartedWallMs > 0L
                && effectiveStateWallMs > 0L
                && effectiveStateWallMs < approachStartedWallMs) {
            return false;
        }
        return true;
    }

    boolean hasDisconnectLockSignal(CarProximityEngine engine, long nowElapsedMs) {
        if (arbiter.home()) return false;
        var lockPolicy = engine.activePolicy(ControlDirection.LOCK);
        var queued = lockPolicy.pending(nowElapsedMs);
        boolean pendingLock = (engine.observed() != null && engine.observed().direction() == ControlDirection.LOCK)
                || (queued != null && queued.direction() == ControlDirection.LOCK);
        boolean recentNear = (lockPolicy.lastNearAt() >= 0L
                        && nowElapsedMs - lockPolicy.lastNearAt() <= DISCONNECT_NEAR_MAX_AGE_MS)
                || (lockPolicy.visit() == GalaxyProximityPolicy.Visit.NEAR && engine.sampleFresh(nowElapsedMs));
        int smoothed = lockPolicy.smoothedRssi();
        boolean leavingSignal = lockPolicy.signalBand() == GalaxyProximityPolicy.Band.FAR
                || (smoothed != Integer.MIN_VALUE && smoothed <= engine.farDbm() + 6);
        return pendingLock || (recentNear && leavingSignal);
    }

    static final String WASH_PAUSED_NOTIFICATION_BODY = "洗车暂停中 · 自动解闭锁已暂停";

    enum StartCommand {
        LIVE_ISLAND,
        STICKY_RESTORE,
        STOP_SELECTED,
        STOP_SELF_IF_IDLE,
        TOGGLE_WASH,
        EVALUATE_WINDOW,
        START_OR_KEEP
    }

    static boolean isLiveIslandAction(String action) {
        return GalaxyLiveIsland.CONTROL.equals(action)
                || GalaxyLiveIsland.WASH.equals(action)
                || GalaxyLiveIsland.DISMISS.equals(action);
    }

    static StartCommand classifyStartCommand(boolean hasIntent,
                                             String action,
                                             boolean selectedValid,
                                             boolean requestMatchesSelected,
                                             String stopAction,
                                             String windowAction) {
        if (!hasIntent) return StartCommand.STICKY_RESTORE;
        if (isLiveIslandAction(action)) return StartCommand.LIVE_ISLAND;
        if (stopAction != null && stopAction.equals(action)) {
            return selectedValid && requestMatchesSelected ? StartCommand.STOP_SELECTED : StartCommand.STOP_SELF_IF_IDLE;
        }
        if (!selectedValid || !requestMatchesSelected) return StartCommand.STOP_SELF_IF_IDLE;
        if (ACTION_TOGGLE_WASH.equals(action)) return StartCommand.TOGGLE_WASH;
        if (windowAction != null && windowAction.equals(action)) return StartCommand.EVALUATE_WINDOW;
        return StartCommand.START_OR_KEEP;
    }

    static boolean toggleWashMode(GalaxyWashMode washMode) {
        if (washMode == null) return false;
        if (washMode.state() > 0L) washMode.resume();
        else washMode.start();
        return true;
    }

    static String washNotificationBody(long activeWash, String defaultBody) {
        return activeWash > 0L ? WASH_PAUSED_NOTIFICATION_BODY : defaultBody;
    }

    @android.annotation.TargetApi(Build.VERSION_CODES.S)
    static boolean startConnectedDeviceForeground(Service service, int noticeId, Notification notification) {
        try {
            service.startForeground(noticeId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            return true;
        } catch (SecurityException | IllegalStateException unavailable) {
            return false;
        }
    }

    static void registerClockAndScreenReceiver(Context context, BroadcastReceiver receiver) {
        var filter = new IntentFilter(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        filter.addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            context.registerReceiver(receiver, filter);
        }
    }

    static void registerBluetoothStateReceiver(Context context, BroadcastReceiver receiver, Handler handler) {
        var filter = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        String senderPermission = android.Manifest.permission.BLUETOOTH_PRIVILEGED;
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, senderPermission, handler, Context.RECEIVER_EXPORTED);
        } else {
            context.registerReceiver(receiver, filter, senderPermission, handler);
        }
    }

    static void safeUnregisterReceiver(Context context, BroadcastReceiver receiver) {
        if (context == null || receiver == null) return;
        try {
            context.unregisterReceiver(receiver);
        } catch (IllegalArgumentException ignored) {
        }
    }

    static PendingIntent cancelWindowAlarm(Context context, PendingIntent alarm) {
        if (alarm != null && context != null) {
            AlarmManager alarms = context.getSystemService(AlarmManager.class);
            if (alarms != null) alarms.cancel(alarm);
        }
        return null;
    }

    static boolean isVehicleDriving(GalaxyWidgets widgets, long nowWallMs, boolean checkUpperBound) {
        var card = widgets == null ? null : widgets.primary();
        if (card == null) return false;
        long observedAt = widgets.freshLockObservedAt(card, nowWallMs);
        if (observedAt <= 0L || (checkUpperBound && observedAt > nowWallMs)) return false;
        return widgets.read().motion().contains("行驶");
    }
}
