package com.otrong.carcontrol.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.PowerManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Supplier;

/**
 * Shared foreground-service runtime coordinator for BLE proximity key monitors
 * ({@link GalaxyProximityService} and {@link LynkKeyService}).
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
    static final String CHARGING_PAUSED_STATUS = "充电中 · 自动解闭锁已暂停";

    enum GateOutcome { ACTIVE, PAUSED_CHARGING, PAUSED_NETWORK }

    record GateEvaluation(GateOutcome outcome, boolean enteredPause, boolean homeChanged,
                          String ssid, String statusText, long suppressionSequence) {}

    record WidgetSnapshot(KeyLockRefreshCoordinator.LockState state, long observedWallMs) {
        static final WidgetSnapshot UNKNOWN = new WidgetSnapshot(KeyLockRefreshCoordinator.LockState.UNKNOWN, 0L);
    }

    final ChargingGate charging = new ChargingGate();
    final NetworkSuppressionGate network = new NetworkSuppressionGate();
    final NetworkProximityArbiter arbiter = new NetworkProximityArbiter();
    final KeyPeerEncryption peerEncryption = new KeyPeerEncryption();

    private boolean chargingPaused;
    private long chargingSuppressions;
    private boolean networkPaused;
    private long networkSuppressions;

    private PowerManager.WakeLock rangingWake;
    private long nextWakeRenewAtMs;

    private GalaxyUnlockLocation location;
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
        arbiter.reset();
        peerEncryption.stop(context);
        chargingPaused = false;
        chargingSuppressions = 0L;
        networkPaused = false;
        networkSuppressions = 0L;
    }

    boolean strictNetworkPause(GarageApp app) {
        return strictNetworkPause(app.smartNetworkSuppression(), app.networkSuppressionEnabled(),
                app.networkSuppressionSsids(), app.networkSuppressionMinDbm());
    }

    boolean strictNetworkPause(boolean smartSuppression, boolean networkSuppressionEnabled,
                               List<String> ssids, int minDbm) {
        return !smartSuppression && network.blocksAutomation(networkSuppressionEnabled, ssids, minDbm);
    }

    boolean automationBlockedByEnvironment(GarageApp app) {
        return charging.blocksAutomation(app.pauseKeyWhileCharging()) || strictNetworkPause(app);
    }

    boolean syncWashEnvironmentState(GarageApp app) {
        chargingPaused = charging.blocksAutomation(app.pauseKeyWhileCharging());
        networkPaused = strictNetworkPause(app);
        return !chargingPaused && !networkPaused;
    }

    GateEvaluation evaluateEnvironment(GarageApp app, boolean lockEnabled, boolean lockInProgress, long nowElapsedMs) {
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
        if (shouldHold) {
            if (shouldRenewWake(rangingWake.isHeld(), nowElapsedMs, nextWakeRenewAtMs)) {
                rangingWake.acquire(RANGE_WAKE_MS);
                nextWakeRenewAtMs = nowElapsedMs + WAKE_RENEW_MS;
            }
        } else {
            releaseWakeLock();
        }
    }

    void releaseWakeLock() {
        nextWakeRenewAtMs = 0L;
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

    void stopLocation() {
        if (location != null) location.stop();
    }

    void resetLocationState() {
        stopLocation();
        locationForeground = false;
        triedLocationForeground = false;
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
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !(unlockPlaces || lockPlaces)
                || !GalaxyUnlockLocation.allowed(service)) {
            location.stop();
            triedLocationForeground = false;
            return;
        }
        if (!locationForeground) {
            if (!app.phoneVisible()) {
                triedLocationForeground = false;
                return;
            }
            if (triedLocationForeground) return;
            triedLocationForeground = true;
            try {
                service.startForeground(noticeId, notificationSupplier.get(),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                                | ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
                locationForeground = true;
            } catch (SecurityException | IllegalStateException unavailable) {
                return;
            }
        }
        LocalDateTime time = LocalDateTime.now();
        boolean activePlaces = (unlockPlaces && (preparingUnlockWindow || profiles.hasActivePlaces(time, ControlDirection.UNLOCK)))
                || (lockPlaces && profiles.hasActivePlaces(time, ControlDirection.LOCK));
        if (!activePlaces) {
            location.stop();
        } else if (hasRecentSignal) {
            location.startIfAvailable();
        } else if (stopWhenSignalIdle) {
            location.stop();
        }
    }

    static Notification buildMonitorNotification(Context context, String channelId, String channelName,
                                                 boolean createChannel, int noticeId, String title,
                                                 String contentText, Intent stopIntent, boolean quietOnce) {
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
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(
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
        boolean pendingLock = engine.observed() != null && engine.observed().direction() == ControlDirection.LOCK;
        boolean recentNear = lockPolicy.lastNearAt() >= 0L
                && nowElapsedMs - lockPolicy.lastNearAt() <= DISCONNECT_NEAR_MAX_AGE_MS;
        int smoothed = lockPolicy.smoothedRssi();
        boolean leavingSignal = lockPolicy.signalBand() == GalaxyProximityPolicy.Band.FAR
                || (smoothed != Integer.MIN_VALUE && smoothed <= engine.farDbm() + 6);
        return pendingLock || (recentNear && leavingSignal);
    }

    static boolean isVehicleDriving(GalaxyWidgets widgets, long nowWallMs, boolean checkUpperBound) {
        var card = widgets == null ? null : widgets.primary();
        if (card == null) return false;
        long observedAt = widgets.freshLockObservedAt(card, nowWallMs);
        if (observedAt <= 0L || (checkUpperBound && observedAt > nowWallMs)) return false;
        return widgets.read().motion().contains("行驶");
    }
}
