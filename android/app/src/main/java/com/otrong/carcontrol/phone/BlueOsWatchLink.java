package com.otrong.carcontrol.phone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Application;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Android BLE GATT Central transport for vivo / iQOO BlueOS watches.
 *
 * <p>Coexists peacefully with vivo Health on Android's shared GATT client multiplexer by:
 * <ul>
 *   <li>Preferring whichever target address ({@code cachedBle} or {@code bound}) currently holds
 *       an active OS BLE GATT link so both apps multiplex onto the same physical LE ACL connection
 *       rather than fighting over a single-link watch peripheral via separate RPA addresses;</li>
 *   <li>Probing a previously confirmed shared mailbox before writing, without clearing the
 *       system service table. Initial discovery retains its existing refresh cooldown;</li>
 *   <li>Preserving the last verified BLE RPA across watch screen-off timeouts and supplying a
 *       non-empty wildcard {@link ScanFilter} when scanning with the phone screen off so Android
 *       8.1+ {@code ScanManager} never silences RPA discovery in the user's pocket;</li>
 *   <li>Slowing mailbox polling and widening ATT response timeouts when the watch enters screen-off
 *       standby so brief BlueOS JS freezes do not prematurely tear down the GATT session.</li>
 * </ul>
 */
final class BlueOsWatchLink implements WearTransport {
    static final String NODE_PREFIX = "blueos:";
    static final String PREF_ADDRESS = "blueOsWatchAddress";
    static final String PREF_NAME = "blueOsWatchName";
    static final String PREF_BLE_ADDRESS = "blueOsWatchBleAddress";

    static final long GATT_REFRESH_REDISCOVER_MS = 650L;
    static final long DIRECT_CONNECT_WATCHDOG_MS = 5_500L;
    static final long COEXIST_DIRECT_CONNECT_WATCHDOG_MS = 10_000L;
    static final long ACTIVE_SCAN_WINDOW_MS = 5_000L;
    static final long ACTIVE_SCAN_COOLDOWN_MS = 25_000L;
    static final long INTERACTIVE_UNCACHED_ACTIVE_SCAN_COOLDOWN_MS = 10_000L;
    static final long SCAN_THROTTLE_WINDOW_MS = 30_500L;
    static final int MAX_SCAN_STARTS_PER_WINDOW = 4;
    static final long SCAN_THROTTLE_RECOVERY_DELAY_MS = 30_500L;
    static final int SUSTAINED_UNOPENED_FAILURE_THRESHOLD = 4;
    static final long MAX_UNOPENED_RECONNECT_DELAY_MS = 30_000L;
    static final long SCAN_CONNECT_WATCHDOG_MS = 10_000L;
    static final long ACL_COEXIST_SETTLE_MS = 1_200L;
    static final long WATCH_BYE_RECONNECT_DELAY_MS = 3_500L;
    static final long RECENT_SESSION_WINDOW_MS = 120_000L;
    static final long RECENT_SESSION_MAX_RECONNECT_DELAY_MS = 3_500L;
    static final long MAX_ACTIVE_RECONNECT_DELAY_MS = 10_000L;
    static final long MAX_STANDBY_RECONNECT_DELAY_MS = 25_000L;
    static final long RECENT_GATT_REFRESH_COOLDOWN_MS = 8_000L;
    static final long ACTIVE_GATT_REFRESH_COOLDOWN_MS = 12_000L;
    static final long BACKGROUND_GATT_REFRESH_COOLDOWN_MS = 120_000L;
    static final long PASSIVE_BOUND_WAKE_COOLDOWN_MS = 6_000L;
    static final boolean DEFAULT_DYNAMIC_MTU_ENABLED = false;
    static final int REQUESTED_BLE_MTU = 247;
    static final long MTU_NEGOTIATION_TIMEOUT_MS = 800L;
    static final long FAST_LEGACY_MTU_FALLBACK_RETRY_MS = 350L;
    static final long ATT_TIMEOUT_MTU_FALLBACK_SETTLE_MS = 1_200L;
    static final int HANDSHAKE_STALL_PROMPT_THRESHOLD = 2;
    static final UUID CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    static final long FAST_POLL_MS = 260L;
    static final long IDLE_POLL_MS = 1_200L;
    static final long COEXIST_IDLE_POLL_MS = 2_000L;
    static final long STANDBY_POLL_MS = 3_200L;
    static final long WATCH_STANDBY_POLL_MS = 4_800L;
    static final long NOTIFY_KEEPALIVE_POLL_MS = 12_000L;
    static final long STANDBY_IDLE_THRESHOLD_MS = 30_000L;
    static final long FOREGROUND_ATT_TIMEOUT_MS = 10_000L;
    static final long STANDBY_ATT_TIMEOUT_MS = 14_000L;
    static final int GATT_INVALID_HANDLE = 0x01;
    static final int GATT_ATTRIBUTE_NOT_FOUND = 0x0A;
    static final long INITIAL_READ_SETTLE_MS = 80L;
    static final int MAX_TRANSIENT_ATT_RETRIES = 3;
    static final long ATT_BUSY_RETRY_BASE_MS = 450L;
    static final long CHUNK_WRITE_PACING_MS = 24L;

    private static final String TAG = "BlueOsWatchLink";
    private static final long FAST_WINDOW_MS = 8_000L;
    private static final long WAKE_COOLDOWN_MS = 1_500L;
    private static final long SERVICE_MISSING_COOLDOWN_MS = 2_500L;

    enum MissingServiceAction {
        REFRESH_AND_REDISCOVER,
        FAIL_SERVICE_MISSING
    }

    enum AttFailureAction {
        RETRY_BACKOFF,
        TEARDOWN_SESSION
    }

    enum ScanMatchKind {
        NONE,
        FOREGROUND_SERVICE,
        STANDBY_SERVICE,
        BOUND_ADDRESS_ONLY
    }

    record Candidate(String address, String name, boolean likelyBlueOs) {
        String displayLabel() {
            String suffix = address.length() >= 5 ? address.substring(address.length() - 5) : address;
            String base = (name == null || name.trim().isEmpty()) ? "蓝牙设备" : name.trim();
            return base + " (" + suffix + ")";
        }
    }

    enum OpKind { READ, WRITE }

    enum OutboundLane {
        INTERNAL,
        NORMAL,
        HELLO_REPLY,
        CONFIG_PUSH
    }

    // Shared by all fragments, including a retry requeued during coexistence backoff.
    static final class OutboundMessage {
        final OutboundLane lane;
        boolean started;

        OutboundMessage(OutboundLane lane) { this.lane = lane; }
    }

    record AttOp(OpKind kind, OutboundMessage message, byte[] payload, Runnable onComplete, Consumer<String> onError) {
        AttOp(OpKind kind, byte[] payload, Runnable onComplete, Consumer<String> onError) {
            this(kind, null, payload, onComplete, onError);
        }
    }

    interface TaskScheduler {
        void post(Runnable task);
        void postDelayed(Runnable task, long delayMs);
        void removeCallbacks(Runnable task);
        boolean isCurrentThread();
    }

    static final String WORKER_THREAD_NAME = "PocketCar-BlueOsBle";
    private static Handler sharedWorker;

    static synchronized Handler sharedWorkerHandler() {
        if (sharedWorker != null) {
            return sharedWorker;
        }
        try {
            HandlerThread thread = new HandlerThread(WORKER_THREAD_NAME);
            thread.setDaemon(true);
            thread.start();
            Looper looper = thread.getLooper();
            if (looper != null) {
                sharedWorker = new Handler(looper);
            }
        } catch (RuntimeException unmockedHostJvm) {
            // Host JVM unit tests without Android Looper use injected TaskScheduler.
        }
        return sharedWorker;
    }

    static TaskScheduler handlerScheduler(final Handler handler) {
        return new TaskScheduler() {
            @Override public void post(Runnable task) {
                if (task == null) return;
                if (handler != null) {
                    handler.post(task);
                } else {
                    task.run();
                }
            }

            @Override public void postDelayed(Runnable task, long delayMs) {
                if (task == null) return;
                if (handler != null) {
                    handler.postDelayed(task, delayMs);
                } else if (delayMs <= 0L) {
                    task.run();
                }
            }

            @Override public void removeCallbacks(Runnable task) {
                if (handler != null && task != null) {
                    handler.removeCallbacks(task);
                }
            }

            @Override public boolean isCurrentThread() {
                if (handler == null) return true;
                try {
                    Looper looper = handler.getLooper();
                    return looper != null && Looper.myLooper() == looper;
                } catch (RuntimeException unmockedHostJvm) {
                    return false;
                }
            }
        };
    }

    private record UnnamedProbeSelection(String address, int totalCandidates) {}

    private final Context context;
    private final SharedPreferences prefs;
    private final Handler workerHandler;
    private final TaskScheduler main;
    private final TaskScheduler uiScheduler;
    private final Receiver receiver;
    private final Consumer<String> onDisconnect;
    private final Runnable onChange;
    private final DiagnosticSink diagnostics;

    private final ArrayDeque<AttOp> attQueue = new ArrayDeque<>();
    private final ArrayDeque<Long> recentScanStartsMs = new ArrayDeque<>();
    private final BlueOsBleFrames.WatchRxAssembler rxAssembler = new BlueOsBleFrames.WatchRxAssembler();
    private final Runnable pollTask = this::pollMailbox;
    private final Runnable attTimeoutTask = this::onAttTimeout;
    private final Runnable attRetryTask = this::drainAttQueue;
    private final Runnable attPacingTask = this::drainAttQueue;
    private final Runnable autoRetryTask = this::connectTarget;
    private final Runnable activeScanTimeoutTask = this::onActiveConnectScanTimeout;
    private final Runnable deferredWakeScanTask = this::startWakeScanIfPermitted;

    private final BroadcastReceiver systemReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context ctx, Intent intent) {
            if (intent == null) return;
            dispatchSystemBroadcast(intent.getAction(), intent);
        }
    };

    private final Application.ActivityLifecycleCallbacks activityCallbacks =
            new Application.ActivityLifecycleCallbacks() {
                @Override public void onActivityCreated(Activity a, Bundle b) {}
                @Override public void onActivityStarted(Activity a) {}
                @Override public void onActivityResumed(Activity a) {
                    runOnWorker(BlueOsWatchLink.this::onHostUiForeground);
                }
                @Override public void onActivityPaused(Activity a) {}
                @Override public void onActivityStopped(Activity a) {}
                @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
                @Override public void onActivityDestroyed(Activity a) {}
            };

    private volatile boolean wantActive;
    private volatile boolean sessionOpenSnapshot;
    private volatile String activeSessionNodeSnapshot = "";
    private volatile String confirmedNodeSnapshot = "";
    private boolean active;
    private boolean receiversRegistered;
    private boolean lifecycleRegistered;
    private boolean screenInteractive = true;
    private int generation;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic mailbox;
    private AttOp inFlight;
    private boolean connected; // ATT mailbox is open. UI and application sends require isConnected().
    private boolean watchInStandby;
    private boolean gattCacheRefreshed;
    private boolean connectingViaScanDevice;
    private boolean currentAttemptTargetBleConnected;
    private boolean activeConnectScanRunning;
    private boolean requireServiceSignalForPassiveWake;
    private int wakeScanMode = -1;
    private int nextReplyMsgId = 1;
    private long fastUntilMs;
    private long lastTrafficMs;
    private long lastSessionConnectedMs;
    private long lastGattCacheRefreshMs;
    private long lastActiveScanEndMs;
    private long wakeCooldownUntilMs;
    private long passiveBoundWakeBlockedUntilMs;
    private int consecutiveConnectFailures;
    private int consecutiveHandshakeStalls;
    private int consecutiveAttFailures;
    private String lastConnectedBleAddress = "";
    private String lastConfirmedBleAddress = "";
    private BlueOsBleFrames.CursorFrame interruptedCursor;
    private String currentAttemptAddress = "";
    private Runnable connectWatchdogTask;
    private Runnable rediscoverTask;
    private BlueOsHandshake handshake;
    private volatile boolean peerConfirmedDynamicMtu;
    private boolean dynamicMtuDisabledForTarget;
    private boolean sessionAttemptedDynamicMtu;
    private boolean sessionReceivedValidWatchFrame;
    private boolean sessionResetWriteCompleted;
    private boolean mailboxNotifyActive;
    private BluetoothLeScanner activeScanner;
    private ScanCallback activeScanCallback;
    private final Map<String, Long> unnamedPeerProbeCooldownUntilMs = new HashMap<>();
    private volatile String status = "";
    private int consecutiveServiceMissing;
    private boolean loggedUnnamedCoexistPeer;
    private boolean probingUnverifiedUnnamedPeer;
    private int currentUnnamedCandidateCount;
    private int unnamedProbeRoundRobinCursor;
    private int consecutiveUnnamedProbeMisses;
    private long lastUnnamedPeerRefreshMs;
    private long lastForegroundWakeMs;

    BlueOsWatchLink(Context context, Handler uiMain, Receiver receiver,
                    Consumer<String> onDisconnect, Runnable onChange, DiagnosticSink diagnostics) {
        this(
                context,
                context == null ? null : context.getSharedPreferences("garage", Context.MODE_PRIVATE),
                context == null ? null : sharedWorkerHandler(),
                handlerScheduler(context == null ? uiMain : sharedWorkerHandler()),
                handlerScheduler(uiMain),
                receiver,
                onDisconnect,
                onChange,
                diagnostics);
    }

    BlueOsWatchLink(Context context,
                    SharedPreferences prefs,
                    Handler workerHandler,
                    TaskScheduler workerScheduler,
                    TaskScheduler uiScheduler,
                    Receiver receiver,
                    Consumer<String> onDisconnect,
                    Runnable onChange,
                    DiagnosticSink diagnostics) {
        this.context = context;
        this.prefs = prefs;
        this.workerHandler = workerHandler;
        this.main = workerScheduler;
        this.uiScheduler = uiScheduler;
        this.receiver = receiver;
        this.onDisconnect = onDisconnect;
        this.onChange = onChange;
        this.diagnostics = diagnostics;
    }

    private void runOnWorker(Runnable task) {
        if (task == null) return;
        if (main.isCurrentThread()) {
            task.run();
        } else {
            main.post(task);
        }
    }

    private void dispatchToUi(Runnable task) {
        if (task == null) return;
        if (uiScheduler == null || uiScheduler.isCurrentThread()) {
            task.run();
        } else {
            uiScheduler.post(task);
        }
    }

    void dispatchSystemBroadcast(String action, Intent intent) {
        if (action == null || action.isEmpty()) return;
        main.post(() -> handleSystemBroadcast(action, intent));
    }

    static String logicalNodeId(String boundTargetAddress) {
        return NODE_PREFIX + (boundTargetAddress == null ? "" : boundTargetAddress.trim());
    }

    static boolean invokeGattRefresh(Object gattClient) {
        if (gattClient == null) return false;
        try {
            Method refresh = gattClient.getClass().getMethod("refresh");
            Object result = refresh.invoke(gattClient);
            return !(result instanceof Boolean b) || b;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return false;
        }
    }

    static MissingServiceAction decideMissingServiceAction(boolean alreadyRefreshed, Object gattClient) {
        if (!alreadyRefreshed && invokeGattRefresh(gattClient)) {
            return MissingServiceAction.REFRESH_AND_REDISCOVER;
        }
        return MissingServiceAction.FAIL_SERVICE_MISSING;
    }

    static long gattRefreshCooldownMs(boolean recentSession, boolean screenInteractive) {
        if (recentSession) return RECENT_GATT_REFRESH_COOLDOWN_MS;
        if (screenInteractive) return ACTIVE_GATT_REFRESH_COOLDOWN_MS;
        return BACKGROUND_GATT_REFRESH_COOLDOWN_MS;
    }

    static boolean isGattRefreshOnCooldown(long nowMs,
                                           long lastRefreshMs,
                                           boolean recentSession,
                                           boolean screenInteractive) {
        if (lastRefreshMs <= 0L) return false;
        long elapsed = nowMs - lastRefreshMs;
        return elapsed >= 0L && elapsed < gattRefreshCooldownMs(recentSession, screenInteractive);
    }

    static boolean isWithinRecentSessionWindow(long nowMs, long lastSessionConnectedMs) {
        return lastSessionConnectedMs > 0L
                && nowMs >= lastSessionConnectedMs
                && (nowMs - lastSessionConnectedMs) <= RECENT_SESSION_WINDOW_MS;
    }

    static boolean isPassiveBoundWakeSuppressed(boolean requireServiceSignalForPassiveWake,
                                                long nowMs,
                                                long passiveBoundWakeBlockedUntilMs) {
        if (!requireServiceSignalForPassiveWake) return false;
        if (passiveBoundWakeBlockedUntilMs <= 0L) return true;
        return nowMs < passiveBoundWakeBlockedUntilMs;
    }

    static boolean activeScanRequiresNonEmptyFilter(boolean screenInteractive) {
        // Android 8.1+ ScanManager blocks scan delivery when the phone screen is off unless a
        // non-empty ScanFilter list is supplied.
        return !screenInteractive;
    }

    static long attOperationTimeoutMs(boolean watchStandby) {
        return watchStandby ? STANDBY_ATT_TIMEOUT_MS : FOREGROUND_ATT_TIMEOUT_MS;
    }

    static boolean shouldEscalateToActiveRpaScan(boolean connectingViaScanDevice, boolean hasScanPermission) {
        return shouldEscalateToActiveRpaScan(connectingViaScanDevice, hasScanPermission, false);
    }

    static boolean shouldEscalateToActiveRpaScan(boolean connectingViaScanDevice,
                                                 boolean hasScanPermission,
                                                 boolean targetBleGattConnected) {
        // When vivo Health already holds an active OS BLE GATT connection to the target device,
        // the watch's single-link BLE peripheral suppresses air advertisements. Aborting direct
        // connectGatt() to run a 5s BLE scan would always miss and steal radio time.
        return !connectingViaScanDevice && !targetBleGattConnected && hasScanPermission;
    }

    static long activeScanCooldownMs(boolean screenInteractive, boolean hasCachedBleAddress) {
        return (screenInteractive && !hasCachedBleAddress)
                ? INTERACTIVE_UNCACHED_ACTIVE_SCAN_COOLDOWN_MS
                : ACTIVE_SCAN_COOLDOWN_MS;
    }

    static boolean isActiveScanOnCooldown(long nowMs, long lastActiveScanEndMs) {
        return isActiveScanOnCooldown(nowMs, lastActiveScanEndMs, false, true);
    }

    static boolean isActiveScanOnCooldown(long nowMs,
                                          long lastActiveScanEndMs,
                                          boolean screenInteractive,
                                          boolean hasCachedBleAddress) {
        long cooldownMs = activeScanCooldownMs(screenInteractive, hasCachedBleAddress);
        return lastActiveScanEndMs > 0L
                && nowMs >= lastActiveScanEndMs
                && (nowMs - lastActiveScanEndMs) < cooldownMs;
    }

    static boolean canStartBleScan(long nowMs, Iterable<Long> recentStartsMs) {
        return computeScanBudgetWaitMs(nowMs, recentStartsMs) == 0L;
    }

    static long computeScanBudgetWaitMs(long nowMs, Iterable<Long> recentStartsMs) {
        if (recentStartsMs == null) return 0L;
        long oldestInWindow = Long.MAX_VALUE;
        int count = 0;
        for (Long startedAt : recentStartsMs) {
            if (startedAt != null && nowMs >= startedAt && (nowMs - startedAt) < SCAN_THROTTLE_WINDOW_MS) {
                count++;
                if (startedAt < oldestInWindow) {
                    oldestInWindow = startedAt;
                }
            }
        }
        if (count < MAX_SCAN_STARTS_PER_WINDOW || oldestInWindow == Long.MAX_VALUE) {
            return 0L;
        }
        return Math.max(500L, (oldestInWindow + SCAN_THROTTLE_WINDOW_MS) - nowMs);
    }

    static boolean shouldEscalateToActiveRpaScan(boolean connectingViaScanDevice,
                                                 boolean hasScanPermission,
                                                 boolean targetBleGattConnected,
                                                 long nowMs,
                                                 long lastActiveScanEndMs,
                                                 boolean scanBudgetAvailable) {
        return shouldEscalateToActiveRpaScan(
                connectingViaScanDevice, hasScanPermission, targetBleGattConnected,
                nowMs, lastActiveScanEndMs, scanBudgetAvailable, false, true);
    }

    static boolean shouldEscalateToActiveRpaScan(boolean connectingViaScanDevice,
                                                 boolean hasScanPermission,
                                                 boolean targetBleGattConnected,
                                                 long nowMs,
                                                 long lastActiveScanEndMs,
                                                 boolean scanBudgetAvailable,
                                                 boolean screenInteractive,
                                                 boolean hasCachedBleAddress) {
        if (!shouldEscalateToActiveRpaScan(connectingViaScanDevice, hasScanPermission, targetBleGattConnected)) {
            return false;
        }
        return scanBudgetAvailable
                && !isActiveScanOnCooldown(nowMs, lastActiveScanEndMs, screenInteractive, hasCachedBleAddress);
    }

    static boolean shouldKeepPassiveWakeScanDuringDirectConnect(boolean viaScan,
                                                                boolean passiveWakeScanRunning,
                                                                boolean willEscalateToActiveScan) {
        return !viaScan && passiveWakeScanRunning && !willEscalateToActiveScan;
    }

    static final int STALE_CACHED_BLE_DEMOTE_FAILURE_THRESHOLD = 2;
    static final int STALE_CACHED_BLE_EVICT_FAILURE_THRESHOLD = 3;

    static boolean shouldTreatCachedBleRpaAsStale(String cachedBleAddress,
                                                  String boundAddress,
                                                  boolean cachedBleGattConnected,
                                                  boolean boundBleGattConnected,
                                                  int consecutiveFailures) {
        String cached = cachedBleAddress == null ? "" : cachedBleAddress.trim();
        if (cached.isEmpty() || cachedBleGattConnected || boundBleGattConnected) {
            return false;
        }
        String bound = boundAddress == null ? "" : boundAddress.trim();
        if (!bound.isEmpty() && cached.equalsIgnoreCase(bound)) {
            return false;
        }
        return consecutiveFailures >= STALE_CACHED_BLE_DEMOTE_FAILURE_THRESHOLD;
    }

    static boolean shouldEvictStaleCachedBleRpa(String cachedBleAddress,
                                                String boundAddress,
                                                boolean cachedBleGattConnected,
                                                boolean boundBleGattConnected,
                                                int consecutiveFailures) {
        return consecutiveFailures >= STALE_CACHED_BLE_EVICT_FAILURE_THRESHOLD
                && shouldTreatCachedBleRpaAsStale(
                        cachedBleAddress, boundAddress,
                        cachedBleGattConnected, boundBleGattConnected, consecutiveFailures);
    }

    static boolean shouldPreferImmediateActiveScanOverStaleDirectConnect(int consecutiveFailures,
                                                                         boolean boundBleGattConnected,
                                                                         boolean cachedBleGattConnected,
                                                                         boolean canEscalateToActiveScan) {
        return consecutiveFailures >= STALE_CACHED_BLE_DEMOTE_FAILURE_THRESHOLD
                && !boundBleGattConnected
                && !cachedBleGattConnected
                && canEscalateToActiveScan;
    }

    static boolean isFreshRotatedRpaNameWake(ScanMatchKind match,
                                             String boundAddress,
                                             String cachedBleAddress,
                                             String scannedAddress) {
        if (match != ScanMatchKind.BOUND_ADDRESS_ONLY) return false;
        String scanned = scannedAddress == null ? "" : scannedAddress.trim();
        if (scanned.isEmpty()) return false;
        String bound = boundAddress == null ? "" : boundAddress.trim();
        if (!bound.isEmpty() && bound.equalsIgnoreCase(scanned)) return false;
        String cached = cachedBleAddress == null ? "" : cachedBleAddress.trim();
        if (!cached.isEmpty() && cached.equalsIgnoreCase(scanned)) return false;
        return true;
    }

    static boolean shouldResetRetryOnInteractiveWake(boolean wasScreenInteractive,
                                                     boolean gattIdle,
                                                     boolean activeConnectScanRunning,
                                                     boolean passiveWakeScanRunning) {
        if (!gattIdle || activeConnectScanRunning) return false;
        return !wasScreenInteractive || !passiveWakeScanRunning;
    }

    static String directConnectPrompt(boolean targetBleConnected, int consecutiveFailures) {
        if (targetBleConnected) {
            return "正在复用系统蓝牙连接蓝河手表…";
        }
        if (consecutiveFailures >= 1) {
            return "等待蓝河手表打开腕上车控（打开表端后自动连接）";
        }
        return "正在连接蓝河手表（请保持手表腕上车控在前台）";
    }

    static long directConnectWatchdogMs(boolean hasScanPermission, boolean targetBleGattConnected) {
        if (targetBleGattConnected || !hasScanPermission) {
            return COEXIST_DIRECT_CONNECT_WATCHDOG_MS;
        }
        return DIRECT_CONNECT_WATCHDOG_MS;
    }

    static boolean isRetryableAttStatus(int gattStatus) {
        return switch (gattStatus) {
            case GATT_INVALID_HANDLE,
                 GATT_ATTRIBUTE_NOT_FOUND,
                 BluetoothGatt.GATT_READ_NOT_PERMITTED,
                 BluetoothGatt.GATT_WRITE_NOT_PERMITTED,
                 BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION,
                 BluetoothGatt.GATT_INSUFFICIENT_AUTHORIZATION,
                 BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION,
                 BluetoothGatt.GATT_INVALID_OFFSET,
                 BluetoothGatt.GATT_INVALID_ATTRIBUTE_LENGTH,
                 BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED -> false;
            default -> true;
        };
    }

    static boolean isInvalidHandleFailureReason(String failureReasonCode) {
        if (failureReasonCode == null || failureReasonCode.isEmpty()) return false;
        return "write_status_1".equals(failureReasonCode)
                || "read_status_1".equals(failureReasonCode)
                || "write_status_10".equals(failureReasonCode)
                || "read_status_10".equals(failureReasonCode);
    }

    static OutboundLane classifyOutboundLane(String text) {
        if (text == null || text.isEmpty()) return OutboundLane.NORMAL;
        if (text.contains("\"type\":\"hello-reply\"")) return OutboundLane.HELLO_REPLY;
        if (text.contains("\"type\":\"config\"")) return OutboundLane.CONFIG_PUSH;
        return OutboundLane.NORMAL;
    }

    static boolean shouldEvictQueuedOutboundLane(OutboundLane queuedLane, OutboundLane incomingLane) {
        if (queuedLane == null || incomingLane == null) return false;
        if (incomingLane == OutboundLane.HELLO_REPLY) {
            return queuedLane == OutboundLane.HELLO_REPLY || queuedLane == OutboundLane.CONFIG_PUSH;
        }
        if (incomingLane == OutboundLane.CONFIG_PUSH) {
            return queuedLane == OutboundLane.CONFIG_PUSH;
        }
        return false;
    }

    static boolean shouldResetServiceMissingOnScanConnect(ScanMatchKind match) {
        return match == ScanMatchKind.FOREGROUND_SERVICE;
    }

    static long computePassiveBoundWakeCooldownMs(int consecutiveServiceMissing, boolean screenInteractive) {
        if (consecutiveServiceMissing <= 0) {
            return PASSIVE_BOUND_WAKE_COOLDOWN_MS;
        }
        if (consecutiveServiceMissing == 1) {
            return BlueOsCoexistencePolicy.COEXIST_SECOND_SERVICE_MISSING_DELAY_MS;
        }
        if (consecutiveServiceMissing == 2) {
            return BlueOsCoexistencePolicy.COEXIST_THIRD_SERVICE_MISSING_DELAY_MS;
        }
        return screenInteractive
                ? BlueOsCoexistencePolicy.COEXIST_INTERACTIVE_MAX_SERVICE_MISSING_DELAY_MS
                : BlueOsCoexistencePolicy.COEXIST_BACKGROUND_MAX_SERVICE_MISSING_DELAY_MS;
    }

    static boolean shouldPreemptInFlightConnectOnWakeScan(BlueOsHandshake handshake,
                                                          boolean connectingViaScanDevice,
                                                          boolean currentAttemptTargetBleConnected,
                                                          ScanMatchKind match,
                                                          String currentAttemptAddress,
                                                          String scannedAddress) {
        if (handshake == null || !handshake.awaitingConnection() || connectingViaScanDevice || match == null) return false;
        if (match == ScanMatchKind.FOREGROUND_SERVICE) return true;
        if (match == ScanMatchKind.BOUND_ADDRESS_ONLY && !currentAttemptTargetBleConnected) {
            String scanned = scannedAddress == null ? "" : scannedAddress.trim();
            String current = currentAttemptAddress == null ? "" : currentAttemptAddress.trim();
            return !scanned.isEmpty() && !scanned.equalsIgnoreCase(current);
        }
        return false;
    }

    static AttFailureAction decideAttFailureAction(int consecutiveFailuresAfterIncrement,
                                                   boolean sessionStillConnected,
                                                   boolean retryableStatus) {
        if (sessionStillConnected
                && retryableStatus
                && consecutiveFailuresAfterIncrement > 0
                && consecutiveFailuresAfterIncrement <= MAX_TRANSIENT_ATT_RETRIES) {
            return AttFailureAction.RETRY_BACKOFF;
        }
        return AttFailureAction.TEARDOWN_SESSION;
    }

    static long computeAttRetryDelayMs(int consecutiveFailures) {
        int step = Math.max(0, Math.min(2, consecutiveFailures - 1));
        return ATT_BUSY_RETRY_BASE_MS * (1L << step);
    }

    static long nextWritePacingDelayMs(boolean finishedWasWrite, boolean nextIsWrite) {
        return (finishedWasWrite && nextIsWrite) ? CHUNK_WRITE_PACING_MS : 0L;
    }

    static long nextIdlePollDelayMs(long nowMs, long fastUntilMs, long lastTrafficMs) {
        return nextIdlePollDelayMs(nowMs, fastUntilMs, lastTrafficMs, false);
    }

    static long nextIdlePollDelayMs(long nowMs, long fastUntilMs, long lastTrafficMs, boolean watchStandby) {
        return nextIdlePollDelayMs(nowMs, fastUntilMs, lastTrafficMs, watchStandby, false, false);
    }

    static long nextIdlePollDelayMs(long nowMs,
                                    long fastUntilMs,
                                    long lastTrafficMs,
                                    boolean watchStandby,
                                    boolean sharedLinkCoexisting,
                                    boolean notifyActive) {
        if (notifyActive) return NOTIFY_KEEPALIVE_POLL_MS;
        if (watchStandby) return WATCH_STANDBY_POLL_MS;
        if (nowMs < fastUntilMs) return FAST_POLL_MS;
        if (lastTrafficMs > 0 && nowMs - lastTrafficMs >= STANDBY_IDLE_THRESHOLD_MS) {
            return STANDBY_POLL_MS;
        }
        return sharedLinkCoexisting ? COEXIST_IDLE_POLL_MS : IDLE_POLL_MS;
    }

    static int resolveEffectiveTxAttBytes(int negotiatedLinkAttBytes, boolean peerConfirmedDynamicMtu) {
        return peerConfirmedDynamicMtu
                ? BlueOsBleFrames.clampMaxAttBytes(negotiatedLinkAttBytes)
                : BlueOsBleFrames.MAX_ATT_BYTES;
    }

    static boolean shouldAttemptDynamicMtu(boolean dynamicMtuDisabledForTarget) {
        return shouldAttemptDynamicMtu(DEFAULT_DYNAMIC_MTU_ENABLED, dynamicMtuDisabledForTarget);
    }

    static boolean shouldAttemptDynamicMtu(boolean dynamicMtuEnabled, boolean dynamicMtuDisabledForTarget) {
        return dynamicMtuEnabled && !dynamicMtuDisabledForTarget;
    }

    static boolean shouldFallbackToLegacy20BMtu(boolean sessionAttemptedDynamicMtu,
                                                boolean sessionReceivedValidWatchFrame,
                                                String failureReasonCode) {
        if (!sessionAttemptedDynamicMtu || sessionReceivedValidWatchFrame) {
            return false;
        }
        if (failureReasonCode == null || failureReasonCode.isEmpty()) {
            return false;
        }
        return "mtu_negotiation_timeout".equals(failureReasonCode)
                || "att_timeout".equals(failureReasonCode)
                || "att_dispatch_failed".equals(failureReasonCode)
                || "peer_disconnected".equals(failureReasonCode)
                || failureReasonCode.startsWith("write_status_")
                || failureReasonCode.startsWith("read_status_");
    }

    static long legacyMtuFallbackRetryDelayMs(String failureReasonCode) {
        return "att_timeout".equals(failureReasonCode)
                ? ATT_TIMEOUT_MTU_FALLBACK_SETTLE_MS
                : FAST_LEGACY_MTU_FALLBACK_RETRY_MS;
    }

    static boolean shouldRefreshCachedServiceAfterHandshakeStall(int consecutiveHandshakeStalls,
                                                                 boolean alreadyRefreshedInThisAttempt,
                                                                 boolean gattRefreshOnCooldown) {
        // Cap stale-handle BluetoothGatt.refresh() to AT MOST ONCE per continuous pre-frame stall
        // streak so vivo Health's shared OS GATT table is never wiped every 12-20s in a timeout loop.
        return consecutiveHandshakeStalls == 1 && !alreadyRefreshedInThisAttempt && !gattRefreshOnCooldown;
    }

    static boolean shouldSuppressPassiveBoundWakeAfterFailure(boolean sessionReceivedValidWatchFrame,
                                                              String failureReasonCode) {
        if (failureReasonCode == null) return false;
        if (isInvalidHandleFailureReason(failureReasonCode)) return true;
        if (sessionReceivedValidWatchFrame) return false;
        return "att_timeout".equals(failureReasonCode)
                || "service_discovery_timeout".equals(failureReasonCode);
    }

    static long computeHandshakeStallWakeCooldownMs(int consecutiveHandshakeStalls, boolean screenInteractive) {
        if (consecutiveHandshakeStalls <= 0) return WAKE_COOLDOWN_MS;
        if (consecutiveHandshakeStalls == 1) return 4_000L;
        if (consecutiveHandshakeStalls == 2) return 10_000L;
        if (consecutiveHandshakeStalls == 3) return 20_000L;
        return screenInteractive ? 30_000L : 45_000L;
    }

    static boolean shouldResetConnectFailuresOnScanMatch(ScanMatchKind match) {
        return shouldResetConnectFailuresOnScanMatch(match, 0);
    }

    static boolean shouldResetConnectFailuresOnScanMatch(ScanMatchKind match, int consecutiveHandshakeStalls) {
        return consecutiveHandshakeStalls <= 0 && match == ScanMatchKind.FOREGROUND_SERVICE;
    }

    static String classifyAttTimeoutCode(boolean isWriteOp,
                                         boolean sessionResetWriteCompleted,
                                         boolean sessionReceivedValidWatchFrame) {
        if (!sessionReceivedValidWatchFrame) {
            if (isWriteOp && !sessionResetWriteCompleted) {
                return "att_timeout_reset_write";
            }
            if (!isWriteOp) {
                return "att_timeout_initial_read";
            }
        }
        return isWriteOp ? "att_timeout_write" : "att_timeout_read";
    }

    static String resolveSessionFailureStatus(String defaultStatus,
                                              String failureReasonCode,
                                              int consecutiveHandshakeStallsAfterFailure) {
        if ("att_timeout".equals(failureReasonCode)
                && consecutiveHandshakeStallsAfterFailure >= HANDSHAKE_STALL_PROMPT_THRESHOLD) {
            return "蓝河握手超时，请保持 vivo 运动健康在线，在手表前台打开「腕上车控」并点刷新连接状态";
        }
        return defaultStatus;
    }

    static long computeReconnectDelayMs(int consecutiveFailures, boolean watchBye,
                                        boolean screenInteractive, boolean watchOsConnected) {
        return computeReconnectDelayMs(consecutiveFailures, watchBye, screenInteractive, watchOsConnected, false);
    }

    static long computeReconnectDelayMs(int consecutiveFailures, boolean watchBye,
                                        boolean screenInteractive, boolean watchOsConnected,
                                        boolean recentSession) {
        if (watchBye) return WATCH_BYE_RECONNECT_DELAY_MS;
        int step = Math.max(0, Math.min(3, consecutiveFailures - 1));
        long delay = (screenInteractive || watchOsConnected || recentSession)
                ? Math.min(MAX_ACTIVE_RECONNECT_DELAY_MS, 2_500L * (1L << step))
                : Math.min(MAX_STANDBY_RECONNECT_DELAY_MS, 4_000L * (1L << step));
        if (recentSession) {
            return Math.min(RECENT_SESSION_MAX_RECONNECT_DELAY_MS, delay);
        }
        return delay;
    }

    static long computeReconnectDelayMs(int consecutiveFailures, boolean watchBye,
                                        boolean screenInteractive, boolean watchOsConnected,
                                        boolean recentSession, boolean targetBleGattConnected) {
        if (!watchBye && !recentSession && !targetBleGattConnected
                && consecutiveFailures >= SUSTAINED_UNOPENED_FAILURE_THRESHOLD) {
            int extraStep = Math.min(1, consecutiveFailures - SUSTAINED_UNOPENED_FAILURE_THRESHOLD);
            return Math.min(MAX_UNOPENED_RECONNECT_DELAY_MS, 20_000L + extraStep * 10_000L);
        }
        return computeReconnectDelayMs(
                consecutiveFailures, watchBye, screenInteractive, watchOsConnected, recentSession);
    }

    static String resolveDirectConnectAddress(String boundTargetAddress, String cachedBleAddress) {
        return selectPreferredDirectAddress(boundTargetAddress, cachedBleAddress, false, false, 0);
    }

    static String selectPreferredDirectAddress(String boundTargetAddress,
                                               String cachedBleAddress,
                                               boolean boundBleGattConnected,
                                               boolean cachedBleGattConnected) {
        return selectPreferredDirectAddress(
                boundTargetAddress, cachedBleAddress, boundBleGattConnected, cachedBleGattConnected, 0);
    }

    static String selectPreferredDirectAddress(String boundTargetAddress,
                                               String cachedBleAddress,
                                               boolean boundBleGattConnected,
                                               boolean cachedBleGattConnected,
                                               int consecutiveFailures) {
        String bound = boundTargetAddress == null ? "" : boundTargetAddress.trim();
        String cached = cachedBleAddress == null ? "" : cachedBleAddress.trim();
        // Always converge onto whichever address vivo Health / Android currently holds an active
        // BLE GATT link on so both apps share one physical LE ACL link via GATT client multiplexing.
        if (cachedBleGattConnected && !cached.isEmpty()) return cached;
        if (boundBleGattConnected && !bound.isEmpty()) return bound;
        if (!cached.isEmpty()) {
            // Preserve the last verified BLE RPA across watch screen-off sleep timeouts instead of
            // deleting it on the first missed connect; periodically probe bound every 3rd retry in
            // case a single-mode BLE watch reverted to its static identity address.
            if (!bound.isEmpty() && !cached.equalsIgnoreCase(bound)
                    && consecutiveFailures > 0 && consecutiveFailures % 3 == 0) {
                return bound;
            }
            return cached;
        }
        return bound;
    }

    private static final java.util.regex.Pattern BLE_TRANSPORT_SUFFIX_PATTERN =
            java.util.regex.Pattern.compile("(?i)^(.+?)[\\s_-]+(?:ble|le)$");
    private static final java.util.regex.Pattern WATCH_TRAILING_HEX_TAG_PATTERN =
            java.util.regex.Pattern.compile("(?i)^(.{9,}?)[\\s_-]+([0-9a-f]{3,6})$");
    private static final java.util.regex.Pattern GT_MODEL_COMPACT_PATTERN =
            java.util.regex.Pattern.compile("(?i)\\b(gt)(\\d+)\\b");
    private static final java.util.regex.Pattern GT_MODEL_SPACED_PATTERN =
            java.util.regex.Pattern.compile("(?i)\\b(gt)\\s+(\\d+)\\b");

    private record WatchNameParts(String compactStem, String suffixTag) {}

    private static WatchNameParts splitWatchNameParts(String rawName) {
        String cleaned = rawName == null ? "" : rawName.trim();
        java.util.regex.Matcher bleSuffix = BLE_TRANSPORT_SUFFIX_PATTERN.matcher(cleaned);
        if (bleSuffix.matches()) {
            cleaned = bleSuffix.group(1).trim();
        }
        String suffix = "";
        java.util.regex.Matcher tagMatcher = WATCH_TRAILING_HEX_TAG_PATTERN.matcher(cleaned);
        if (tagMatcher.matches() && BlueOsBleFrames.isLikelyBlueOsWatchName(tagMatcher.group(1))) {
            cleaned = tagMatcher.group(1).trim();
            suffix = tagMatcher.group(2).trim().toLowerCase(Locale.ROOT);
        }
        String compact = cleaned.toLowerCase(Locale.ROOT).replaceAll("[\\s_-]+", "");
        return new WatchNameParts(compact, suffix);
    }

    static boolean matchesBoundWatchName(String boundName, String scannedName) {
        if (boundName == null || scannedName == null) return false;
        String bound = boundName.trim();
        String scanned = scannedName.trim();
        if (bound.isEmpty() || scanned.isEmpty()) return false;
        if (bound.equalsIgnoreCase(scanned)) return true;
        // Legacy BLE ADV_IND (31 bytes) can truncate long device names such as "vivo WATCH 6 C5F".
        String boundLower = bound.toLowerCase(Locale.ROOT);
        String scannedLower = scanned.toLowerCase(Locale.ROOT);
        int minLen = Math.min(boundLower.length(), scannedLower.length());
        if (minLen >= 12 && BlueOsBleFrames.isLikelyBlueOsWatchName(scanned)
                && (boundLower.startsWith(scannedLower) || scannedLower.startsWith(boundLower))) {
            return true;
        }
        // Normalize spacing/hyphen variations across Classic BT and BLE RPA advertisements
        // (e.g. "vivo WATCH GT2 737" <-> "vivo WATCH GT 2" / "vivo WATCH GT2-BLE" / 10-char "vivo WATCH"),
        // while strictly rejecting distinct explicit trailing watch suffixes (e.g. C5F vs 999).
        if (!BlueOsBleFrames.isLikelyBlueOsWatchName(bound)
                || !BlueOsBleFrames.isLikelyBlueOsWatchName(scanned)) {
            return false;
        }
        WatchNameParts boundParts = splitWatchNameParts(bound);
        WatchNameParts scannedParts = splitWatchNameParts(scanned);
        if (!boundParts.suffixTag().isEmpty()
                && !scannedParts.suffixTag().isEmpty()
                && !boundParts.suffixTag().equals(scannedParts.suffixTag())) {
            return false;
        }
        String bStem = boundParts.compactStem();
        String sStem = scannedParts.compactStem();
        if (bStem.isEmpty() || sStem.isEmpty()) return false;
        if (bStem.equals(sStem)) return true;
        // Allow truncated advertisement prefix only when the shorter side has no conflicting model digit
        // (e.g. 10-char "vivowatch" prefix of "vivowatchgt2", but NOT "vivowatch5" vs "vivowatch6").
        int stemMin = Math.min(bStem.length(), sStem.length());
        if (stemMin >= 9 && (bStem.startsWith(sStem) || sStem.startsWith(bStem))) {
            String shorter = bStem.length() <= sStem.length() ? bStem : sStem;
            char lastChar = shorter.charAt(shorter.length() - 1);
            return !Character.isDigit(lastChar);
        }
        return false;
    }

    static boolean matchesAclReconnectTrigger(String boundAddress, String cachedBleAddress,
                                              String eventAddress, String eventDeviceName) {
        if (eventAddress != null && !eventAddress.trim().isEmpty()) {
            String trimmed = eventAddress.trim();
            if (boundAddress != null && boundAddress.trim().equalsIgnoreCase(trimmed)) return true;
            if (cachedBleAddress != null && !cachedBleAddress.trim().isEmpty()
                    && cachedBleAddress.trim().equalsIgnoreCase(trimmed)) {
                return true;
            }
        }
        return BlueOsBleFrames.isLikelyBlueOsWatchName(eventDeviceName);
    }

    static ScanMatchKind classifyScanMatch(String boundAddress, String scannedAddress,
                                           List<UUID> serviceUuids, byte[] serviceData) {
        return classifyScanMatch(boundAddress, "", "", scannedAddress, "", serviceUuids, serviceData);
    }

    static ScanMatchKind classifyScanMatch(String boundAddress, String cachedBleAddress, String boundName,
                                           String scannedAddress, String scannedName,
                                           List<UUID> serviceUuids, byte[] serviceData) {
        boolean hasStandbyData = serviceData != null
                && Arrays.equals(serviceData, BlueOsBleFrames.ADVERTISE_STANDBY_DATA);
        boolean hasForegroundData = serviceData != null
                && Arrays.equals(serviceData, BlueOsBleFrames.ADVERTISE_FOREGROUND_DATA);
        boolean hasServiceUuid = serviceUuids != null && serviceUuids.contains(BlueOsBleFrames.SERVICE_UUID);
        if (hasForegroundData || (hasServiceUuid && !hasStandbyData)) {
            return ScanMatchKind.FOREGROUND_SERVICE;
        }
        if (hasStandbyData) {
            return ScanMatchKind.STANDBY_SERVICE;
        }
        if (scannedAddress != null && !scannedAddress.trim().isEmpty()) {
            String trimmed = scannedAddress.trim();
            if (boundAddress != null && !boundAddress.trim().isEmpty()
                    && boundAddress.trim().equalsIgnoreCase(trimmed)) {
                return ScanMatchKind.BOUND_ADDRESS_ONLY;
            }
            if (cachedBleAddress != null && !cachedBleAddress.trim().isEmpty()
                    && cachedBleAddress.trim().equalsIgnoreCase(trimmed)) {
                return ScanMatchKind.BOUND_ADDRESS_ONLY;
            }
        }
        // BlueOS 3 firmware on vivo WATCH 6 / iQOO WATCH GT omits custom 128-bit SERVICE_UUIDs from
        // over-the-air BLE advertisement packets while advertising the watch name over a separate BLE RPA.
        if (matchesBoundWatchName(boundName, scannedName)) {
            return ScanMatchKind.BOUND_ADDRESS_ONLY;
        }
        return ScanMatchKind.NONE;
    }

    static boolean shouldConnectOnScanMatch(ScanMatchKind match, boolean activeConnectScan,
                                            boolean requireServiceSignalForPassiveWake) {
        if (match == null || match == ScanMatchKind.NONE) return false;
        if (activeConnectScan) return true;
        return switch (match) {
            case FOREGROUND_SERVICE -> true;
            case STANDBY_SERVICE -> false;
            case BOUND_ADDRESS_ONLY -> !requireServiceSignalForPassiveWake;
            case NONE -> false;
        };
    }

    @SuppressLint("MissingPermission")
    static List<Candidate> bondedCandidates(Context context) {
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null) return List.of();
        if (Build.VERSION.SDK_INT >= 31
                && context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            return List.of();
        }
        Set<BluetoothDevice> bonded;
        try {
            bonded = adapter.getBondedDevices();
        } catch (SecurityException denied) {
            return List.of();
        }
        if (bonded == null || bonded.isEmpty()) return List.of();
        List<Candidate> out = new ArrayList<>(bonded.size());
        for (BluetoothDevice device : bonded) {
            if (device == null || device.getAddress() == null) continue;
            String name = "";
            try {
                if (device.getName() != null) name = device.getName().trim();
            } catch (SecurityException ignored) {
            }
            out.add(new Candidate(device.getAddress(), name, BlueOsBleFrames.isLikelyBlueOsWatchName(name)));
        }
        out.sort(Comparator.comparing(Candidate::likelyBlueOs).reversed()
                .thenComparing(c -> c.name().isEmpty() ? "\uffff" : c.name())
                .thenComparing(Candidate::address));
        return List.copyOf(out);
    }

    static List<Candidate> filterLikelyBlueOsCandidates(List<Candidate> candidates) {
        if (candidates == null || candidates.isEmpty()) return List.of();
        List<Candidate> out = new ArrayList<>();
        for (Candidate item : candidates) {
            if (item != null && item.likelyBlueOs() && item.address() != null && !item.address().trim().isEmpty()) {
                out.add(item);
            }
        }
        return List.copyOf(out);
    }

    static List<Candidate> likelyBondedBlueOsCandidates(Context context) {
        return filterLikelyBlueOsCandidates(bondedCandidates(context));
    }

    static String shortenedBleAdvWatchName(String boundName) {
        if (boundName == null) return "";
        String trimmed = boundName.trim();
        if (trimmed.length() < 12) return "";
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(?i)^(.{10,}?)[\\s_-]+[0-9a-f]{2,6}$")
                .matcher(trimmed);
        if (!matcher.matches()) return "";
        String base = matcher.group(1).trim();
        if (base.length() >= 10
                && !base.equalsIgnoreCase(trimmed)
                && BlueOsBleFrames.isLikelyBlueOsWatchName(base)) {
            return base;
        }
        return "";
    }

    static String alternateSpacingWatchModelName(String modelName) {
        if (modelName == null) return "";
        String trimmed = modelName.trim();
        if (trimmed.isEmpty() || !BlueOsBleFrames.isLikelyBlueOsWatchName(trimmed)) return "";
        java.util.regex.Matcher compact = GT_MODEL_COMPACT_PATTERN.matcher(trimmed);
        if (compact.find()) {
            return compact.replaceFirst("$1 $2");
        }
        java.util.regex.Matcher spaced = GT_MODEL_SPACED_PATTERN.matcher(trimmed);
        if (spaced.find()) {
            return spaced.replaceFirst("$1$2");
        }
        return "";
    }

    String targetAddress() {
        return prefs == null ? "" : prefs.getString(PREF_ADDRESS, "").trim();
    }

    String targetName() {
        return prefs == null ? "" : prefs.getString(PREF_NAME, "").trim();
    }

    private String savedBleAddress() {
        return prefs == null ? "" : prefs.getString(PREF_BLE_ADDRESS, "").trim();
    }

    private String effectiveCachedBleAddress() {
        return !lastConnectedBleAddress.isEmpty() ? lastConnectedBleAddress : savedBleAddress();
    }

    boolean hasTarget() {
        return !targetAddress().isEmpty();
    }

    String targetSummary() {
        String address = targetAddress();
        if (address.isEmpty()) return "未绑定";
        String name = targetName();
        String suffix = address.length() >= 5 ? address.substring(address.length() - 5) : address;
        return (name.isEmpty() ? "蓝河手表" : name) + " (" + suffix + ")";
    }

    boolean isConnected() {
        if (main.isCurrentThread()) {
            return active && connected && handshake != null && handshake.applicationConfirmed();
        }
        String activeNode = activeSessionNodeSnapshot;
        return wantActive
                && sessionOpenSnapshot
                && !activeNode.isEmpty()
                && activeNode.equals(confirmedNodeSnapshot);
    }

    boolean isDynamicMtuConfirmed() {
        if (main.isCurrentThread()) {
            return peerConfirmedDynamicMtu
                    && handshake != null
                    && handshake.attBytes() > BlueOsBleFrames.MAX_ATT_BYTES;
        }
        return sessionOpenSnapshot && peerConfirmedDynamicMtu;
    }

    void confirmApplication(String node) {
        if (node == null || node.isEmpty()) return;
        if (sessionOpenSnapshot && node.equals(activeSessionNodeSnapshot)) {
            confirmedNodeSnapshot = node;
        }
        runOnWorker(() -> confirmApplicationOnWorker(node));
    }

    private void confirmApplicationOnWorker(String node) {
        if (!connected || handshake == null || !handshake.confirmApplication(node)) return;
        confirmedNodeSnapshot = handshake.node();
        lastConfirmedBleAddress = currentAttemptAddress;
        setStatus(handshake.applicationStatus());
        logEvent("app_message_confirmed", false);
    }

    void bindTarget(String address, String name) {
        String cleanedAddress = address == null ? "" : address.trim();
        String cleanedName = name == null ? "" : name.trim();
        if (prefs != null) {
            prefs.edit()
                    .putString(PREF_ADDRESS, cleanedAddress)
                    .putString(PREF_NAME, cleanedName)
                    .remove(PREF_BLE_ADDRESS)
                    .apply();
        }
        confirmedNodeSnapshot = "";
        if (cleanedAddress.isEmpty()) {
            sessionOpenSnapshot = false;
            activeSessionNodeSnapshot = "";
            peerConfirmedDynamicMtu = false;
            status = "";
        }
        runOnWorker(() -> bindTargetOnWorker(cleanedAddress));
    }

    private void bindTargetOnWorker(String cleanedAddress) {
        lastConnectedBleAddress = "";
        lastConfirmedBleAddress = "";
        interruptedCursor = null;
        currentAttemptAddress = "";
        dynamicMtuDisabledForTarget = false;
        lastGattCacheRefreshMs = 0L;
        lastActiveScanEndMs = 0L;
        lastSessionConnectedMs = 0L;
        requireServiceSignalForPassiveWake = false;
        passiveBoundWakeBlockedUntilMs = 0L;
        consecutiveConnectFailures = 0;
        consecutiveHandshakeStalls = 0;
        consecutiveServiceMissing = 0;
        consecutiveUnnamedProbeMisses = 0;
        loggedUnnamedCoexistPeer = false;
        unnamedPeerProbeCooldownUntilMs.clear();
        lastUnnamedPeerRefreshMs = 0L;
        lastForegroundWakeMs = 0L;
        consecutiveAttFailures = 0;
        wakeCooldownUntilMs = 0L;
        if (active) {
            main.removeCallbacks(autoRetryTask);
            teardownGatt("rebind", true);
            if (!cleanedAddress.isEmpty()) connectTarget();
            else {
                stopBleScan();
                setStatus("");
            }
        } else if (onChange != null) {
            dispatchToUi(onChange);
        }
    }

    void clearTarget() {
        bindTarget("", "");
    }

    void reconnectNow() {
        if (!hasTarget()) return;
        runOnWorker(this::reconnectNowOnWorker);
    }

    private void reconnectNowOnWorker() {
        if (!hasTarget()) return;
        lastGattCacheRefreshMs = 0L;
        lastActiveScanEndMs = 0L;
        requireServiceSignalForPassiveWake = false;
        passiveBoundWakeBlockedUntilMs = 0L;
        consecutiveConnectFailures = 0;
        consecutiveHandshakeStalls = 0;
        consecutiveServiceMissing = 0;
        consecutiveUnnamedProbeMisses = 0;
        loggedUnnamedCoexistPeer = false;
        unnamedPeerProbeCooldownUntilMs.clear();
        lastUnnamedPeerRefreshMs = 0L;
        lastForegroundWakeMs = 0L;
        consecutiveAttFailures = 0;
        wakeCooldownUntilMs = 0L;
        if (!active) return;
        main.removeCallbacks(autoRetryTask);
        stopBleScan();
        teardownGatt("manual_reconnect", true);
        connectTarget();
    }

    @Override public String status() {
        return status;
    }

    @Override public List<String> connectedDevices() {
        if (!isConnected() || !hasTarget()) return List.of();
        return List.of(targetSummary() + " · 蓝河 BLE");
    }

    @SuppressLint("MissingPermission")
    @Override public Availability probe() {
        if (!hasTarget()) return Availability.READY;
        if (!hasConnectPermission()) return Availability.MISSING_PERMISSION;
        BluetoothAdapter adapter = adapter();
        if (adapter == null) return Availability.MISSING_DEPENDENCY;
        try {
            return adapter.isEnabled() ? Availability.READY : Availability.UNAVAILABLE;
        } catch (SecurityException denied) {
            return Availability.MISSING_PERMISSION;
        }
    }

    @Override public void connect() {
        wantActive = true;
        runOnWorker(this::connectOnWorker);
    }

    private void connectOnWorker() {
        if (!wantActive || active) return;
        active = true;
        generation++;
        lastConnectedBleAddress = savedBleAddress();
        screenInteractive = queryScreenInteractive();
        registerSystemObservers();
        lastGattCacheRefreshMs = 0L;
        lastActiveScanEndMs = 0L;
        requireServiceSignalForPassiveWake = false;
        passiveBoundWakeBlockedUntilMs = 0L;
        consecutiveConnectFailures = 0;
        consecutiveHandshakeStalls = 0;
        consecutiveServiceMissing = 0;
        consecutiveUnnamedProbeMisses = 0;
        loggedUnnamedCoexistPeer = false;
        unnamedPeerProbeCooldownUntilMs.clear();
        lastUnnamedPeerRefreshMs = 0L;
        lastForegroundWakeMs = 0L;
        consecutiveAttFailures = 0;
        if (!hasTarget()) {
            setStatus("");
            return;
        }
        connectTarget();
    }

    @Override public void close() {
        wantActive = false;
        sessionOpenSnapshot = false;
        activeSessionNodeSnapshot = "";
        confirmedNodeSnapshot = "";
        peerConfirmedDynamicMtu = false;
        status = "";
        runOnWorker(this::closeOnWorker);
    }

    private void closeOnWorker() {
        if (!active) return;
        active = false;
        lastConfirmedBleAddress = "";
        unregisterSystemObservers();
        stopBleScan();
        main.removeCallbacks(autoRetryTask);
        main.removeCallbacks(deferredWakeScanTask);
        teardownGatt("service_stop", true);
        setStatus("");
    }

    @Override public void send(String node, String text, Consumer<String> onFailure) {
        send(node, text, null, onFailure);
    }

    @Override public void send(String node, String text, Runnable onComplete, Consumer<String> onFailure) {
        Runnable uiComplete = onComplete == null ? null : () -> dispatchToUi(onComplete);
        Consumer<String> uiFailure = reason -> {
            if (onFailure != null) {
                dispatchToUi(() -> onFailure.accept(reason));
            }
        };
        if (!wantActive) {
            uiFailure.accept("not_connected");
            return;
        }
        runOnWorker(() -> sendOnWorker(node, text, uiComplete, uiFailure));
    }

    private void sendOnWorker(String node, String text, Runnable onComplete, Consumer<String> onFailure) {
        if (!active || !isConnected() || gatt == null || mailbox == null || !handshake.node().equals(node)) {
            onFailure.accept("not_connected");
            return;
        }
        OutboundLane lane = classifyOutboundLane(text);
        List<byte[]> packets;
        try {
            int replyId = nextReplyMsgId;
            nextReplyMsgId = nextReplyMsgId >= 255 ? 1 : nextReplyMsgId + 1;
            packets = BlueOsBleFrames.packetizePhoneMessage(replyId, text,
                    resolveEffectiveTxAttBytes(handshake.attBytes(), peerConfirmedDynamicMtu));
        } catch (IllegalArgumentException invalid) {
            onFailure.accept("invalid_payload");
            return;
        }
        if (evictSupersededOutboundOps(attQueue, lane)) {
            logEvent(lane == OutboundLane.HELLO_REPLY
                    ? "hello_reply_superseded"
                    : "config_push_superseded", false);
        }
        OutboundMessage message = new OutboundMessage(lane);
        watchInStandby = false;
        markTraffic();
        boolean[] failed = {false};
        for (int i = 0; i < packets.size(); i++) {
            boolean last = i == packets.size() - 1;
            byte[] packet = packets.get(i);
            enqueueAtt(new AttOp(OpKind.WRITE, message, packet, () -> {
                if (last) {
                    if (lane == OutboundLane.HELLO_REPLY) {
                        logEvent("hello_reply_delivered", false);
                    }
                    if (onComplete != null) {
                        onComplete.run();
                    }
                    if (!enqueuePriorityReadBeforeQueuedWrites()) {
                        schedulePoll(FAST_POLL_MS);
                    }
                }
            }, reason -> {
                if (!failed[0]) {
                    failed[0] = true;
                    onFailure.accept(reason);
                }
            }));
        }
    }

    static boolean evictSupersededOutboundOps(ArrayDeque<AttOp> queue, OutboundLane lane) {
        if (lane != OutboundLane.HELLO_REPLY && lane != OutboundLane.CONFIG_PUSH) return false;
        return queue.removeIf(op -> op.message() != null && !op.message().started
                && shouldEvictQueuedOutboundLane(op.message().lane, lane));
    }

    static AttOp takeNextAtt(ArrayDeque<AttOp> queue) {
        AttOp next = queue.removeFirst();
        if (next.message() != null) next.message().started = true;
        return next;
    }

    private boolean enqueuePriorityReadBeforeQueuedWrites() {
        if (!active || !connected || gatt == null || mailbox == null || attQueue.isEmpty()) {
            return false;
        }
        AttOp head = attQueue.peekFirst();
        if (head == null || head.kind() == OpKind.READ) {
            return false;
        }
        // Interleave one fast READ between completed outbound messages when additional config/reply
        // chunks remain queued so an inbound watch hello/status/prepare is never starved.
        attQueue.addFirst(new AttOp(OpKind.READ, null, () -> {}, reason -> {}));
        return true;
    }

    private void registerSystemObservers() {
        if (context == null) return;
        if (!receiversRegistered) {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
            filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    if (workerHandler != null) {
                        context.registerReceiver(
                                systemReceiver, filter, null, workerHandler, Context.RECEIVER_NOT_EXPORTED);
                    } else {
                        context.registerReceiver(systemReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
                    }
                } else {
                    if (workerHandler != null) {
                        context.registerReceiver(systemReceiver, filter, null, workerHandler);
                    } else {
                        context.registerReceiver(systemReceiver, filter);
                    }
                }
                receiversRegistered = true;
            } catch (RuntimeException ignored) {
            }
        }
        if (!lifecycleRegistered && context.getApplicationContext() instanceof Application app) {
            try {
                app.registerActivityLifecycleCallbacks(activityCallbacks);
                lifecycleRegistered = true;
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void unregisterSystemObservers() {
        if (receiversRegistered) {
            receiversRegistered = false;
            try {
                context.unregisterReceiver(systemReceiver);
            } catch (RuntimeException ignored) {
            }
        }
        if (lifecycleRegistered && context.getApplicationContext() instanceof Application app) {
            lifecycleRegistered = false;
            try {
                app.unregisterActivityLifecycleCallbacks(activityCallbacks);
            } catch (RuntimeException ignored) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private void handleSystemBroadcast(String action, Intent intent) {
        if (!active) return;
        switch (action) {
            case Intent.ACTION_SCREEN_OFF -> {
                screenInteractive = false;
                refreshPassiveWakeScanMode();
            }
            case Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> onHostInteractiveWake();
            case BluetoothAdapter.ACTION_STATE_CHANGED -> {
                int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
                if (state == BluetoothAdapter.STATE_ON && hasTarget() && !connected && gatt == null) {
                    consecutiveConnectFailures = 0;
                    consecutiveHandshakeStalls = 0;
                    consecutiveServiceMissing = 0;
                    consecutiveUnnamedProbeMisses = 0;
                    loggedUnnamedCoexistPeer = false;
                    unnamedPeerProbeCooldownUntilMs.clear();
                    lastUnnamedPeerRefreshMs = 0L;
                    lastGattCacheRefreshMs = 0L;
                    lastActiveScanEndMs = 0L;
                    recentScanStartsMs.clear();
                    requireServiceSignalForPassiveWake = false;
                    passiveBoundWakeBlockedUntilMs = 0L;
                    wakeCooldownUntilMs = 0L;
                    connectTarget();
                } else if (state == BluetoothAdapter.STATE_OFF) {
                    lastConfirmedBleAddress = "";
                    stopBleScan();
                    main.removeCallbacks(autoRetryTask);
                    teardownGatt("bluetooth_off", true);
                    setStatus("蓝河直连不可用：请开启手机蓝牙");
                }
            }
            case BluetoothDevice.ACTION_ACL_CONNECTED -> {
                if (!hasTarget() || connected) return;
                BluetoothDevice device = Build.VERSION.SDK_INT >= 33
                        ? intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class)
                        : intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (device == null) return;
                String addr = "";
                String name = "";
                try {
                    if (device.getAddress() != null) addr = device.getAddress().trim();
                    if (hasConnectPermission() && device.getName() != null) name = device.getName().trim();
                } catch (SecurityException ignored) {
                }
                if (!matchesAclReconnectTrigger(targetAddress(), effectiveCachedBleAddress(), addr, name)) {
                    return;
                }
                // If vivo Health just brought up BLE GATT on this peer address, record it and
                // yield 1.2s without scanning so vivo Health finishes its initial MTU/auth burst
                // before Pocket Car Control attaches its shared GATT client.
                if (!addr.isEmpty() && isAddressBleGattConnected(addr) && !addr.equalsIgnoreCase(targetAddress())) {
                    lastConnectedBleAddress = addr;
                    prefs.edit().putString(PREF_BLE_ADDRESS, addr).apply();
                }
                consecutiveConnectFailures = 0;
                consecutiveHandshakeStalls = 0;
                consecutiveServiceMissing = 0;
                consecutiveUnnamedProbeMisses = 0;
                loggedUnnamedCoexistPeer = false;
                unnamedPeerProbeCooldownUntilMs.clear();
                lastGattCacheRefreshMs = 0L;
                lastActiveScanEndMs = 0L;
                requireServiceSignalForPassiveWake = false;
                passiveBoundWakeBlockedUntilMs = 0L;
                wakeCooldownUntilMs = 0L;
                if (gatt == null) {
                    stopBleScan();
                    main.removeCallbacks(autoRetryTask);
                    logEvent("acl_wake_connect", false);
                    main.postDelayed(autoRetryTask, ACL_COEXIST_SETTLE_MS);
                }
            }
            default -> {}
        }
    }

    void onHostUiForeground() {
        if (!active) return;
        screenInteractive = true;
        if (!hasTarget()) return;
        if (connected) {
            schedulePoll(40L);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (BlueOsCoexistencePolicy.shouldTriggerForegroundEntryWake(
                active, hasTarget(), connected, gatt != null, activeConnectScanRunning,
                now, lastForegroundWakeMs)) {
            lastForegroundWakeMs = now;
            consecutiveConnectFailures = 0;
            consecutiveHandshakeStalls = 0;
            consecutiveServiceMissing = 0;
            consecutiveUnnamedProbeMisses = 0;
            loggedUnnamedCoexistPeer = false;
            lastGattCacheRefreshMs = 0L;
            lastUnnamedPeerRefreshMs = 0L;
            lastActiveScanEndMs = 0L;
            unnamedPeerProbeCooldownUntilMs.clear();
            requireServiceSignalForPassiveWake = false;
            passiveBoundWakeBlockedUntilMs = 0L;
            wakeCooldownUntilMs = 0L;
            logEvent("host_ui_foreground_wake", false);
            connectTarget();
            return;
        }
        refreshPassiveWakeScanMode();
    }

    private void onHostInteractiveWake() {
        if (!active) return;
        boolean wasInteractive = screenInteractive;
        screenInteractive = true;
        if (!hasTarget()) return;
        if (connected) {
            schedulePoll(40L);
            return;
        }
        boolean passiveWakeRunning = activeScanner != null && !activeConnectScanRunning;
        if (shouldResetRetryOnInteractiveWake(
                wasInteractive, gatt == null, activeConnectScanRunning, passiveWakeRunning)) {
            consecutiveConnectFailures = 0;
            consecutiveHandshakeStalls = 0;
            consecutiveServiceMissing = 0;
            consecutiveUnnamedProbeMisses = 0;
            unnamedPeerProbeCooldownUntilMs.clear();
            lastGattCacheRefreshMs = 0L;
            lastActiveScanEndMs = 0L;
            requireServiceSignalForPassiveWake = false;
            passiveBoundWakeBlockedUntilMs = 0L;
            wakeCooldownUntilMs = 0L;
            connectTarget();
            return;
        }
        refreshPassiveWakeScanMode();
    }

    private void refreshPassiveWakeScanMode() {
        if (activeScanner == null || activeConnectScanRunning || connected || gatt != null) return;
        int desiredMode = desiredPassiveScanMode();
        if (wakeScanMode != desiredMode) {
            stopBleScan();
            startWakeScanIfPermitted();
        }
    }

    private int desiredPassiveScanMode() {
        return screenInteractive ? ScanSettings.SCAN_MODE_BALANCED : ScanSettings.SCAN_MODE_LOW_POWER;
    }

    private boolean queryScreenInteractive() {
        if (context == null) return true;
        try {
            PowerManager pm = context.getSystemService(PowerManager.class);
            return pm == null || pm.isInteractive();
        } catch (RuntimeException ignored) {
            return true;
        }
    }

    @SuppressLint("MissingPermission")
    private boolean isAddressBleGattConnected(String address) {
        if (address == null || address.trim().isEmpty() || !hasConnectPermission()) return false;
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null) return false;
        try {
            BluetoothDevice device = adapter.getRemoteDevice(address.trim());
            if (device == null) return false;
            return manager.getConnectionState(device, BluetoothProfile.GATT) == BluetoothProfile.STATE_CONNECTED
                    || manager.getConnectionState(device, BluetoothProfile.GATT_SERVER) == BluetoothProfile.STATE_CONNECTED;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    private List<BlueOsCoexistencePolicy.ConnectedBlePeer> listConnectedGattPeers(BluetoothManager manager) {
        if (manager == null) return List.of();
        List<BluetoothDevice> devices = new ArrayList<>();
        try {
            devices.addAll(manager.getConnectedDevices(BluetoothProfile.GATT));
        } catch (RuntimeException ignored) {
        }
        try {
            devices.addAll(manager.getConnectedDevices(BluetoothProfile.GATT_SERVER));
        } catch (RuntimeException ignored) {
        }
        if (devices.isEmpty()) return List.of();
        List<BlueOsCoexistencePolicy.ConnectedBlePeer> peers = new ArrayList<>(devices.size());
        for (BluetoothDevice device : devices) {
            if (device == null || device.getAddress() == null) continue;
            String peerName = "";
            boolean lowEnergy = true;
            try {
                if (device.getName() != null) peerName = device.getName().trim();
                lowEnergy = device.getType() != BluetoothDevice.DEVICE_TYPE_CLASSIC;
            } catch (RuntimeException ignored) {
            }
            peers.add(new BlueOsCoexistencePolicy.ConnectedBlePeer(device.getAddress(), peerName, lowEnergy));
        }
        return peers;
    }

    @SuppressLint("MissingPermission")
    private String findConnectedWatchBleAddress() {
        if (!hasTarget() || !hasConnectPermission()) return "";
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        if (manager == null) return "";
        String bound = targetAddress();
        String cachedBle = effectiveCachedBleAddress();
        if (!cachedBle.isEmpty() && isAddressBleGattConnected(cachedBle)) {
            return cachedBle;
        }
        if (!bound.isEmpty() && isAddressBleGattConnected(bound)) {
            return bound;
        }
        List<BlueOsCoexistencePolicy.ConnectedBlePeer> peers = listConnectedGattPeers(manager);
        if (peers.isEmpty()) return "";
        String resolved = BlueOsCoexistencePolicy.resolveConnectedBlePeerAddress(bound, cachedBle, targetName(), peers);
        if (resolved.isEmpty() && !loggedUnnamedCoexistPeer) {
            boolean hasUnnamedLePeer = false;
            for (BlueOsCoexistencePolicy.ConnectedBlePeer peer : peers) {
                if (peer.lowEnergy() && (peer.name() == null || peer.name().isEmpty())) {
                    hasUnnamedLePeer = true;
                    break;
                }
            }
            if (hasUnnamedLePeer) {
                loggedUnnamedCoexistPeer = true;
                logEvent("coexist_le_peer_unnamed", false);
            }
        }
        return resolved;
    }

    @SuppressLint("MissingPermission")
    private UnnamedProbeSelection pickUnnamedConnectedBleProbeCandidate(long nowMs) {
        if (!hasTarget() || !hasConnectPermission()) return new UnnamedProbeSelection("", 0);
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (manager == null || adapter == null) return new UnnamedProbeSelection("", 0);
        List<BlueOsCoexistencePolicy.ConnectedBlePeer> peers = listConnectedGattPeers(manager);
        if (peers.isEmpty()) return new UnnamedProbeSelection("", 0);
        String bound = targetAddress();
        String cachedBle = effectiveCachedBleAddress();
        String boundName = targetName();
        Set<String> excludedMacs = new LinkedHashSet<>(
                BlueOsCoexistencePolicy.extractExcludedMacAddressesFromPreferences(prefs.getAll()));
        try {
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded != null) {
                for (BluetoothDevice bondedDev : bonded) {
                    if (bondedDev == null || bondedDev.getAddress() == null) continue;
                    String addr = bondedDev.getAddress().trim();
                    if (addr.isEmpty() || addr.equalsIgnoreCase(bound)) continue;
                    String devName = bondedDev.getName() == null ? "" : bondedDev.getName().trim();
                    if (!matchesBoundWatchName(boundName, devName)) {
                        excludedMacs.add(addr.toUpperCase(Locale.ROOT));
                    }
                }
            }
        } catch (RuntimeException ignored) {
        }
        List<String> candidates = BlueOsCoexistencePolicy.collectUnnamedConnectedBleCandidates(
                bound, cachedBle, boundName, peers, excludedMacs);
        if (candidates.isEmpty()) return new UnnamedProbeSelection("", 0);
        String chosen = BlueOsCoexistencePolicy.selectUnnamedBleProbeCandidate(
                candidates, unnamedPeerProbeCooldownUntilMs, nowMs, unnamedProbeRoundRobinCursor);
        return new UnnamedProbeSelection(chosen, candidates.size());
    }

    @SuppressLint("MissingPermission")
    private boolean isTargetWatchOsConnected() {
        return !findConnectedWatchBleAddress().isEmpty();
    }

    private void scheduleAutoRetry(boolean watchBye) {
        main.removeCallbacks(autoRetryTask);
        if (!active || !hasTarget() || connected || gatt != null) return;
        long now = SystemClock.elapsedRealtime();
        String bound = targetAddress();
        String cachedBle = effectiveCachedBleAddress();
        boolean bleConnected = isAddressBleGattConnected(bound)
                || (!cachedBle.isEmpty() && isAddressBleGattConnected(cachedBle));
        long delayMs = computeReconnectDelayMs(
                consecutiveConnectFailures,
                watchBye,
                screenInteractive,
                isTargetWatchOsConnected(),
                isWithinRecentSessionWindow(now, lastSessionConnectedMs),
                bleConnected);
        if (!watchBye && consecutiveHandshakeStalls > 0) {
            delayMs = Math.max(delayMs,
                    computeHandshakeStallWakeCooldownMs(consecutiveHandshakeStalls, screenInteractive));
        }
        main.postDelayed(autoRetryTask, delayMs);
    }

    private void scheduleAutoRetryWithDelay(long delayMs) {
        main.removeCallbacks(autoRetryTask);
        if (!active || !hasTarget() || connected || gatt != null) return;
        main.postDelayed(autoRetryTask, Math.max(500L, delayMs));
    }

    @SuppressLint("MissingPermission")
    private void connectTarget() {
        main.removeCallbacks(autoRetryTask);
        if (!active || !hasTarget() || connected) return;
        if (!hasConnectPermission()) {
            setStatus("蓝河直连不可用：请允许附近设备权限");
            logEvent("permission_missing", true);
            return;
        }
        BluetoothAdapter adapter = adapter();
        if (adapter == null || !isAdapterEnabled(adapter)) {
            setStatus("蓝河直连不可用：请开启手机蓝牙");
            logEvent("bluetooth_off", true);
            return;
        }
        if (consecutiveConnectFailures == 0) {
            consecutiveServiceMissing = 0;
        }
        String bound = targetAddress();
        String liveBlePeer = findConnectedWatchBleAddress();
        if (!liveBlePeer.isEmpty() && !liveBlePeer.equalsIgnoreCase(bound)
                && !liveBlePeer.equalsIgnoreCase(lastConnectedBleAddress)) {
            lastConnectedBleAddress = liveBlePeer;
            prefs.edit().putString(PREF_BLE_ADDRESS, liveBlePeer).apply();
        }
        String cachedBle = effectiveCachedBleAddress();
        boolean boundBleConnected = (!liveBlePeer.isEmpty() && liveBlePeer.equalsIgnoreCase(bound))
                || isAddressBleGattConnected(bound);
        boolean cachedBleConnected = !cachedBle.isEmpty()
                && ((!liveBlePeer.isEmpty() && liveBlePeer.equalsIgnoreCase(cachedBle))
                        || isAddressBleGattConnected(cachedBle));
        if (shouldEvictStaleCachedBleRpa(
                cachedBle, bound, cachedBleConnected, boundBleConnected, consecutiveConnectFailures)) {
            lastConnectedBleAddress = "";
            prefs.edit().remove(PREF_BLE_ADDRESS).apply();
            cachedBle = "";
            logEvent("evict_stale_ble_rpa", false);
        }
        if (!boundBleConnected && !cachedBleConnected) {
            long probeNow = SystemClock.elapsedRealtime();
            UnnamedProbeSelection unnamedProbe = pickUnnamedConnectedBleProbeCandidate(probeNow);
            if (!unnamedProbe.address().isEmpty()) {
                try {
                    BluetoothDevice unnamedDevice = adapter.getRemoteDevice(unnamedProbe.address());
                    if (unnamedDevice != null) {
                        currentAttemptAddress = unnamedProbe.address();
                        connectBluetoothDevice(unnamedDevice, false, true, true,
                                unnamedProbe.totalCandidates(), "正在探测系统已连接蓝河通道…");
                        return;
                    }
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        if (!boundBleConnected && !cachedBleConnected) {
            long scanNow = SystemClock.elapsedRealtime();
            boolean staleCached = shouldTreatCachedBleRpaAsStale(
                    cachedBle, bound, false, false, consecutiveConnectFailures);
            boolean hasFreshCached = !cachedBle.isEmpty() && !staleCached;
            boolean canEscalateNow = shouldEscalateToActiveRpaScan(
                    false,
                    hasScanPermission(),
                    false,
                    scanNow,
                    lastActiveScanEndMs,
                    canStartBleScan(scanNow, recentScanStartsMs),
                    screenInteractive,
                    hasFreshCached);
            if (shouldPreferImmediateActiveScanOverStaleDirectConnect(
                    consecutiveConnectFailures, false, false, canEscalateNow)) {
                startActiveConnectScan();
                return;
            }
        }
        String dialAddress = selectPreferredDirectAddress(
                bound, cachedBle, boundBleConnected, cachedBleConnected, consecutiveConnectFailures);
        boolean dialBleConnected = dialAddress.equalsIgnoreCase(bound)
                ? boundBleConnected : cachedBleConnected;
        BluetoothDevice device;
        try {
            device = adapter.getRemoteDevice(dialAddress);
        } catch (IllegalArgumentException badAddress) {
            if (!cachedBle.isEmpty()) {
                lastConnectedBleAddress = "";
                prefs.edit().remove(PREF_BLE_ADDRESS).apply();
                try {
                    dialAddress = bound;
                    dialBleConnected = boundBleConnected;
                    device = adapter.getRemoteDevice(bound);
                } catch (IllegalArgumentException stillBad) {
                    setStatus("蓝河手表地址无效，请重新绑定");
                    return;
                }
            } else {
                setStatus("蓝河手表地址无效，请重新绑定");
                return;
            }
        }
        currentAttemptAddress = dialAddress;
        String prompt = directConnectPrompt(dialBleConnected, consecutiveConnectFailures);
        connectBluetoothDevice(device, false, dialBleConnected, prompt);
    }

    @SuppressLint("MissingPermission")
    private void connectScannedDevice(BluetoothDevice scannedDevice, ScanMatchKind match) {
        main.removeCallbacks(autoRetryTask);
        if (!active || !hasTarget() || scannedDevice == null) return;
        if (!hasConnectPermission()) {
            setStatus("蓝河直连不可用：请允许附近设备权限");
            logEvent("permission_missing", true);
            return;
        }
        BluetoothAdapter adapter = adapter();
        if (adapter == null || !isAdapterEnabled(adapter)) {
            setStatus("蓝河直连不可用：请开启手机蓝牙");
            logEvent("bluetooth_off", true);
            return;
        }
        String addr = "";
        try {
            if (scannedDevice.getAddress() != null) addr = scannedDevice.getAddress().trim();
        } catch (RuntimeException ignored) {
        }
        currentAttemptAddress = addr;
        // Only reset service_missing streak & GATT refresh cooldown when an explicit FOREGROUND_SERVICE
        // advertisement proves 腕上车控 is active; passive BOUND_ADDRESS_ONLY beacons while the watch app
        // is closed must preserve coexistence backoff so vivo Health's GATT cache is never wiped in a loop.
        if (shouldResetServiceMissingOnScanConnect(match)) {
            lastGattCacheRefreshMs = 0L;
            consecutiveServiceMissing = 0;
        }
        consecutiveUnnamedProbeMisses = 0;
        logEvent("scan_device_connect", false);
        connectBluetoothDevice(scannedDevice, true, isAddressBleGattConnected(addr),
                "已发现蓝河手表广播，正在建立连接…");
    }

    @SuppressLint("MissingPermission")
    private void connectBluetoothDevice(BluetoothDevice device,
                                        boolean viaScan,
                                        boolean targetBleConnected,
                                        String connectingStatus) {
        connectBluetoothDevice(device, viaScan, targetBleConnected, false, 0, connectingStatus);
    }

    @SuppressLint("MissingPermission")
    private void connectBluetoothDevice(BluetoothDevice device,
                                        boolean viaScan,
                                        boolean targetBleConnected,
                                        boolean unnamedProbe,
                                        int unnamedCandidateCount,
                                        String connectingStatus) {
        long now = SystemClock.elapsedRealtime();
        boolean passiveWakeRunning = activeScanner != null && !activeConnectScanRunning;
        String activeCachedBle = effectiveCachedBleAddress();
        boolean hasFreshCachedBle = !activeCachedBle.isEmpty()
                && !shouldTreatCachedBleRpaAsStale(
                        activeCachedBle, targetAddress(), targetBleConnected, false, consecutiveConnectFailures);
        boolean willEscalate = shouldEscalateToActiveRpaScan(
                viaScan,
                hasScanPermission(),
                targetBleConnected,
                now,
                lastActiveScanEndMs,
                canStartBleScan(now, recentScanStartsMs),
                screenInteractive,
                hasFreshCachedBle);
        if (!shouldKeepPassiveWakeScanDuringDirectConnect(viaScan, passiveWakeRunning, willEscalate)) {
            stopBleScan();
        }
        teardownGatt("reconnect_prepare", false);
        int sessionGen = ++generation;
        probingUnverifiedUnnamedPeer = unnamedProbe;
        currentUnnamedCandidateCount = unnamedProbe ? unnamedCandidateCount : 0;
        gattCacheRefreshed = false;
        handshake = new BlueOsHandshake(logicalNodeId(targetAddress()), main::postDelayed, main::removeCallbacks);
        sessionAttemptedDynamicMtu = false;
        sessionReceivedValidWatchFrame = false;
        sessionResetWriteCompleted = false;
        mailboxNotifyActive = false;
        connectingViaScanDevice = viaScan;
        currentAttemptTargetBleConnected = targetBleConnected;
        setStatus(connectingStatus);
        try {
            gatt = workerHandler != null
                    ? device.connectGatt(
                            context,
                            false,
                            createCallback(sessionGen),
                            BluetoothDevice.TRANSPORT_LE,
                            BluetoothDevice.PHY_LE_1M_MASK,
                            workerHandler)
                    : device.connectGatt(context, false, createCallback(sessionGen), BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) {
                if (unnamedProbe) {
                    recordUnnamedProbeCooldown(currentAttemptAddress, SystemClock.elapsedRealtime());
                    probingUnverifiedUnnamedPeer = false;
                    currentUnnamedCandidateCount = 0;
                    main.post(this::connectTarget);
                    return;
                }
                onSessionFailed(sessionGen, "gatt_null", "蓝河蓝牙连接建立失败", true);
                return;
            }
            if (viaScan) {
                armConnectWatchdog(sessionGen, SCAN_CONNECT_WATCHDOG_MS);
            } else {
                armConnectWatchdog(sessionGen,
                        directConnectWatchdogMs(hasScanPermission(), targetBleConnected));
            }
        } catch (SecurityException denied) {
            setStatus("蓝河直连不可用：请允许附近设备权限");
            logEvent("permission_revoked", true);
        }
    }

    private void armConnectWatchdog(int sessionGen, long timeoutMs) {
        cancelConnectWatchdog();
        Runnable watchdog = () -> {
            connectWatchdogTask = null;
            if (!active || connected || generation != sessionGen || gatt == null) return;
            if (probingUnverifiedUnnamedPeer) {
                handleUnnamedProbeMiss(sessionGen, "unnamed_probe_timeout");
                return;
            }
            boolean liveBleNow = currentAttemptTargetBleConnected
                    || isAddressBleGattConnected(currentAttemptAddress);
            long now = SystemClock.elapsedRealtime();
            String wdCachedBle = effectiveCachedBleAddress();
            boolean wdFreshCachedBle = !wdCachedBle.isEmpty()
                    && !shouldTreatCachedBleRpaAsStale(
                            wdCachedBle, targetAddress(), liveBleNow, false, consecutiveConnectFailures);
            if (shouldEscalateToActiveRpaScan(
                    connectingViaScanDevice,
                    hasScanPermission(),
                    liveBleNow,
                    now,
                    lastActiveScanEndMs,
                    canStartBleScan(now, recentScanStartsMs),
                    screenInteractive,
                    wdFreshCachedBle)) {
                boolean initialAttempt = consecutiveConnectFailures == 0;
                teardownGatt("direct_connect_watchdog", false);
                if (initialAttempt) {
                    logEvent("direct_watchdog_scan", false);
                }
                startActiveConnectScan();
                return;
            }
            onSessionFailed(sessionGen, "scan_connect_timeout",
                    "等待蓝河手表打开腕上车控（打开后自动连接）", true);
        };
        connectWatchdogTask = watchdog;
        main.postDelayed(watchdog, timeoutMs);
    }

    private void cancelConnectWatchdog() {
        if (connectWatchdogTask != null) {
            main.removeCallbacks(connectWatchdogTask);
            connectWatchdogTask = null;
        }
    }

    private void cancelRediscoverTask() {
        if (rediscoverTask != null) {
            main.removeCallbacks(rediscoverTask);
            rediscoverTask = null;
        }
    }

    private boolean isConfirmedSharedPeer() {
        return BlueOsCoexistencePolicy.isConfirmedSharedPeer(currentAttemptTargetBleConnected,
                probingUnverifiedUnnamedPeer, currentAttemptAddress, lastConfirmedBleAddress);
    }

    // Android can still return the old mailbox after the BlueOS page exits. Refreshing at
    // that point caches an empty table for every client sharing the vivo Health connection.
    @SuppressLint("MissingPermission")
    private void probeSharedMailbox(int sessionGen, BluetoothGatt client, BluetoothGattCharacteristic found) {
        if (!handshake.beginMailboxProbe(() -> handleServiceMissingFinal(sessionGen))) return;
        mailbox = found;
        try {
            if (!client.readCharacteristic(found)) handleServiceMissingFinal(sessionGen);
        } catch (SecurityException denied) {
            onSessionFailed(sessionGen, "permission_revoked", "蓝河直连不可用：请允许附近设备权限", false);
        }
    }

    private boolean handlePendingServiceChange(int sessionGen, BluetoothGatt client) {
        if (!handshake.serviceChangePending()) return false;
        mailbox = null;
        if (handshake.takeServiceRediscovery()) {
            logEvent("shared_service_changed", false);
            scheduleServiceRediscovery(sessionGen, client);
        } else {
            handleServiceMissingFinal(sessionGen);
        }
        return true;
    }

    private void activateMailboxSession(BluetoothGatt client, BluetoothGattCharacteristic found) {
        mailbox = found;
        connected = true;
        activeSessionNodeSnapshot = handshake.node();
        sessionOpenSnapshot = true;
        watchInStandby = false;
        consecutiveAttFailures = 0;
        consecutiveServiceMissing = 0;
        rxAssembler.reset();
        armFastPollWindow();
        enableOptionalMailboxNotifications(client, found);
        setStatus(handshake.applicationStatus());
        logEvent("session_ready", false);
        enqueueAtt(new AttOp(OpKind.WRITE, BlueOsBleFrames.buildPhoneResetFrame(handshake.attBytes()),
                () -> {
                    sessionResetWriteCompleted = true;
                    interruptedCursor = null;
                    logEvent("reset_write_ok", false);
                    schedulePoll(INITIAL_READ_SETTLE_MS);
                }, reason -> {}));
    }

    @SuppressLint("MissingPermission")
    private void beginServiceDiscovery(int sessionGen, BluetoothGatt client, boolean rediscovery) {
        if (!active || generation != sessionGen || client != gatt) return;
        if (!handshake.beginDiscovery(rediscovery, () -> {
            if (!active || generation != sessionGen || client != gatt) return;
            if (probingUnverifiedUnnamedPeer) {
                handleUnnamedProbeMiss(sessionGen, "unnamed_discovery_timeout");
                return;
            }
            logEvent("service_discovery_timeout", true);
            onSessionFailed(sessionGen, "service_discovery_timeout", "蓝河服务发现超时，正在自动重连…", true);
        })) return;
        cancelConnectWatchdog();
        setStatus("蓝河手表已建立链路，正在发现服务…");
        try {
            if (!client.discoverServices()) {
                if (probingUnverifiedUnnamedPeer) {
                    handleUnnamedProbeMiss(sessionGen, rediscovery ? "unnamed_rediscover_rejected" : "unnamed_discover_rejected");
                } else if (rediscovery) {
                    handleServiceMissingFinal(sessionGen);
                } else {
                    onSessionFailed(sessionGen, "discover_rejected", "蓝河服务发现启动失败", true);
                }
            }
        } catch (SecurityException denied) {
            onSessionFailed(sessionGen, "permission_revoked", "蓝河直连不可用：请允许附近设备权限", false);
        }
    }

    private void scheduleServiceRediscovery(int sessionGen, BluetoothGatt client) {
        cancelRediscoverTask();
        rediscoverTask = () -> {
            rediscoverTask = null;
            beginServiceDiscovery(sessionGen, client, true);
        };
        main.postDelayed(rediscoverTask, GATT_REFRESH_REDISCOVER_MS);
    }

    private void recordUnnamedProbeCooldown(String address, long nowMs) {
        String upper = address == null ? "" : address.trim().toUpperCase(Locale.ROOT);
        if (!upper.isEmpty()) {
            if (unnamedPeerProbeCooldownUntilMs.size() >= 16) {
                unnamedPeerProbeCooldownUntilMs.entrySet().removeIf(
                        entry -> entry.getValue() == null || nowMs >= entry.getValue().longValue());
            }
            unnamedPeerProbeCooldownUntilMs.put(
                    upper, nowMs + BlueOsCoexistencePolicy.unnamedPeerProbeCooldownMs(screenInteractive));
        }
        unnamedProbeRoundRobinCursor++;
        consecutiveUnnamedProbeMisses++;
    }

    private void handleUnnamedProbeMiss(int sessionGen, String reasonCode) {
        if (!active || generation != sessionGen || !probingUnverifiedUnnamedPeer) return;
        recordUnnamedProbeCooldown(currentAttemptAddress, SystemClock.elapsedRealtime());
        teardownGatt(reasonCode, false);
        if (active && hasTarget() && !connected && gatt == null) {
            connectTarget();
        }
    }

    private void handleServiceMissingFinal(int sessionGen) {
        handleServiceMissingFinal(sessionGen, false);
    }

    private void handleServiceMissingFinal(int sessionGen, boolean staleSharedTable) {
        if (!active || generation != sessionGen) return;
        consecutiveConnectFailures++;
        consecutiveServiceMissing++;
        long now = SystemClock.elapsedRealtime();
        boolean sharedBleLive = currentAttemptTargetBleConnected || !findConnectedWatchBleAddress().isEmpty();
        requireServiceSignalForPassiveWake = true;
        passiveBoundWakeBlockedUntilMs = now + computePassiveBoundWakeCooldownMs(
                consecutiveServiceMissing, screenInteractive);
        wakeCooldownUntilMs = now + SERVICE_MISSING_COOLDOWN_MS;
        // A stale table can race Android's Service Changed indication. Listen only during
        // the existing wake cooldown, then release our client before the scheduled retry.
        boolean listening = staleSharedTable && handshake.awaitServiceChange(SERVICE_MISSING_COOLDOWN_MS, () -> {
            if (!active || generation != sessionGen) return;
            teardownGatt("service_missing", true);
            startWakeScanIfPermitted();
        });
        if (!listening) teardownGatt("service_missing", true);
        setStatus("未发现蓝河车控服务：请先在手表打开「腕上车控」（打开后自动连接）");
        if (consecutiveServiceMissing == 1) {
            logEvent("service_missing", true);
        }
        if (!listening) startWakeScanIfPermitted();
        if (sharedBleLive) {
            main.removeCallbacks(autoRetryTask);
            if (active && hasTarget() && !connected && (gatt == null || listening)) {
                long delayMs = BlueOsCoexistencePolicy.computeCoexistServiceMissingDelayMs(
                        consecutiveServiceMissing,
                        screenInteractive,
                        isWithinRecentSessionWindow(now, lastSessionConnectedMs));
                main.postDelayed(autoRetryTask, delayMs);
            }
        } else {
            scheduleAutoRetry(false);
        }
    }

    private BluetoothGattCallback createCallback(int sessionGen) {
        return new BluetoothGattCallback() {
            @SuppressLint("MissingPermission")
            @Override public void onConnectionStateChange(BluetoothGatt client, int status, int newState) {
                main.post(() -> {
                    if (!active || generation != sessionGen || client != gatt) {
                        closeGattQuietly(client, false);
                        return;
                    }
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        if (probingUnverifiedUnnamedPeer && !connected) {
                            handleUnnamedProbeMiss(sessionGen, "unnamed_conn_status_" + status);
                            return;
                        }
                        if (!connected) {
                            boolean liveBleNow = currentAttemptTargetBleConnected
                                    || isAddressBleGattConnected(currentAttemptAddress);
                            long now = SystemClock.elapsedRealtime();
                            String errCachedBle = effectiveCachedBleAddress();
                            boolean errFreshCachedBle = !errCachedBle.isEmpty()
                                    && !shouldTreatCachedBleRpaAsStale(
                                            errCachedBle, targetAddress(), liveBleNow, false, consecutiveConnectFailures);
                            if (shouldEscalateToActiveRpaScan(
                                    connectingViaScanDevice,
                                    hasScanPermission(),
                                    liveBleNow,
                                    now,
                                    lastActiveScanEndMs,
                                    canStartBleScan(now, recentScanStartsMs),
                                    screenInteractive,
                                    errFreshCachedBle)) {
                                teardownGatt("conn_status_" + status, false);
                                logEvent("conn_fallback_scan_" + status, false);
                                startActiveConnectScan();
                                return;
                            }
                        }
                        onSessionFailed(sessionGen, "conn_status_" + status,
                                "等待蓝河手表打开腕上车控（打开后自动连接）", true);
                        return;
                    }
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        // Discover services FIRST without sending ATT_EXCHANGE_MTU_REQ so idle
                        // service_missing checks while 腕上车控 is closed never inject ATT requests
                        // onto vivo Health's shared LE ACL link.
                        beginServiceDiscovery(sessionGen, client, false);
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        if (probingUnverifiedUnnamedPeer && !connected) {
                            handleUnnamedProbeMiss(sessionGen, "unnamed_disconnected");
                            return;
                        }
                        onSessionFailed(sessionGen, "peer_disconnected", "蓝河手表已断开，正在自动重连…", true);
                    }
                });
            }

            @Override public void onServiceChanged(BluetoothGatt client) {
                main.post(() -> {
                    if (active && generation == sessionGen && client == gatt && isConfirmedSharedPeer()
                            && handshake.serviceChanged()) {
                        main.removeCallbacks(autoRetryTask);
                        handlePendingServiceChange(sessionGen, client);
                    }
                });
            }

            @SuppressLint("MissingPermission")
            @Override public void onServicesDiscovered(BluetoothGatt client, int status) {
                main.post(() -> {
                    if (!active || generation != sessionGen || client != gatt || !handshake.servicesDiscovered()) return;
                    if (handlePendingServiceChange(sessionGen, client)) return;
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        if (probingUnverifiedUnnamedPeer) {
                            handleUnnamedProbeMiss(sessionGen, "unnamed_services_status_" + status);
                            return;
                        }
                        onSessionFailed(sessionGen, "services_status_" + status, "蓝河手表服务读取失败", true);
                        return;
                    }
                    BluetoothGattService service = client.getService(BlueOsBleFrames.SERVICE_UUID);
                    BluetoothGattCharacteristic found = service == null
                            ? null : service.getCharacteristic(BlueOsBleFrames.MAILBOX_UUID);
                    if (isConfirmedSharedPeer()) {
                        if (found == null) handleServiceMissingFinal(sessionGen, true);
                        else probeSharedMailbox(sessionGen, client, found);
                        return;
                    }
                    if (found == null) {
                        long now = SystemClock.elapsedRealtime();
                        if (probingUnverifiedUnnamedPeer) {
                            boolean allowUnnamedRefresh = BlueOsCoexistencePolicy.shouldAllowUnnamedPeerGattRefresh(
                                    gattCacheRefreshed,
                                    currentUnnamedCandidateCount,
                                    BlueOsCoexistencePolicy.isUnnamedPeerRefreshOnCooldown(now, lastUnnamedPeerRefreshMs),
                                    screenInteractive,
                                    consecutiveUnnamedProbeMisses);
                            if (allowUnnamedRefresh
                                    && decideMissingServiceAction(false, client)
                                            == MissingServiceAction.REFRESH_AND_REDISCOVER) {
                                gattCacheRefreshed = true;
                                lastUnnamedPeerRefreshMs = now;
                                setStatus("正在刷新系统蓝牙服务缓存…");
                                logEvent("unnamed_rpa_cache_refresh", false);
                                scheduleServiceRediscovery(sessionGen, client);
                                return;
                            }
                            handleUnnamedProbeMiss(sessionGen, "unnamed_service_absent");
                            return;
                        }
                        // Throttle BluetoothGatt.refresh() via a cooldown window rather than a
                        // permanent latch: if the watch app exited on screen-off and Android cached
                        // a service-less GATT table, re-entering the watch app must be able to
                        // refresh once the cooldown expires without spamming vivo Health.
                        boolean recentSession = isWithinRecentSessionWindow(now, lastSessionConnectedMs);
                        boolean refreshBlocked = !BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(
                                gattCacheRefreshed,
                                consecutiveServiceMissing,
                                isGattRefreshOnCooldown(now, lastGattCacheRefreshMs, recentSession, screenInteractive),
                                screenInteractive);
                        if (decideMissingServiceAction(refreshBlocked, client)
                                == MissingServiceAction.REFRESH_AND_REDISCOVER) {
                            gattCacheRefreshed = true;
                            lastGattCacheRefreshMs = now;
                            setStatus("正在刷新蓝河蓝牙服务缓存…");
                            logEvent("gatt_cache_refresh", false);
                            scheduleServiceRediscovery(sessionGen, client);
                            return;
                        }
                        handleServiceMissingFinal(sessionGen);
                        return;
                    }
                    long discoveredNow = SystemClock.elapsedRealtime();
                    boolean recentVerifiedSession = isWithinRecentSessionWindow(discoveredNow, lastSessionConnectedMs);
                    boolean refreshOnCooldown = isGattRefreshOnCooldown(
                            discoveredNow, lastGattCacheRefreshMs, recentVerifiedSession, screenInteractive);
                    if (!probingUnverifiedUnnamedPeer
                            && shouldRefreshCachedServiceAfterHandshakeStall(
                                    consecutiveHandshakeStalls, gattCacheRefreshed, refreshOnCooldown)
                            && invokeGattRefresh(client)) {
                        gattCacheRefreshed = true;
                        lastGattCacheRefreshMs = discoveredNow;
                        setStatus("正在刷新蓝河蓝牙服务缓存…");
                        logEvent("gatt_stale_handle_refresh", false);
                        scheduleServiceRediscovery(sessionGen, client);
                        return;
                    }
                    boolean claimedUnnamedPeer = probingUnverifiedUnnamedPeer;
                    probingUnverifiedUnnamedPeer = false;
                    currentUnnamedCandidateCount = 0;
                    mailbox = found;
                    try {
                        if (client.getDevice() != null && client.getDevice().getAddress() != null) {
                            String liveAddr = client.getDevice().getAddress().trim();
                            if (!liveAddr.isEmpty()) {
                                lastConnectedBleAddress = liveAddr;
                                if (liveAddr.equalsIgnoreCase(targetAddress())) {
                                    prefs.edit().remove(PREF_BLE_ADDRESS).apply();
                                } else {
                                    prefs.edit().putString(PREF_BLE_ADDRESS, liveAddr).apply();
                                }
                            }
                        }
                    } catch (RuntimeException ignored) {
                    }
                    if (claimedUnnamedPeer) {
                        logEvent("unnamed_rpa_claimed", false);
                    }
                    // Negotiate larger MTU ONLY after confirming 腕上车控's MAILBOX_UUID is online
                    // and only while the target watch has not required legacy 20B compatibility fallback
                    // (e.g. vivo WATCH GT RTOS BLE stacks where ATT_EXCHANGE_MTU_REQ or >20B ATT stalls).
                    boolean mtuStarted = false;
                    if (shouldAttemptDynamicMtu(dynamicMtuDisabledForTarget)) {
                        setStatus("蓝河手表服务已就绪，正在协商高速通道…");
                        try {
                            mtuStarted = client.requestMtu(REQUESTED_BLE_MTU);
                        } catch (RuntimeException ignored) {
                        }
                    }
                    if (mtuStarted) {
                        sessionAttemptedDynamicMtu = true;
                        handshake.awaitMtu(() -> {
                            if (!active || generation != sessionGen || client != gatt) return;
                            // Do NOT write resetFrame onto a BluetoothGatt whose native ATT bearer still has
                            // an unanswered ATT_EXCHANGE_MTU_REQ (which locks native ATT for 30s and triggers
                            // 10s att_timeout). Lock legacy 20B mode and immediately reconnect cleanly.
                            dynamicMtuDisabledForTarget = true;
                            consecutiveConnectFailures = 0;
                            logEvent("mtu_timeout_fallback_20b", false);
                            teardownGatt("mtu_negotiation_timeout", false);
                            setStatus("正在切换蓝河兼容通道连接…");
                            if (active && hasTarget()) {
                                main.removeCallbacks(autoRetryTask);
                                main.postDelayed(autoRetryTask, FAST_LEGACY_MTU_FALLBACK_RETRY_MS);
                            }
                        });
                    } else if (handshake.activate(false, 0)) {
                        activateMailboxSession(client, found);
                    }
                });
            }

            @Override public void onMtuChanged(BluetoothGatt client, int mtu, int status) {
                main.post(() -> {
                    if (!active || generation != sessionGen || client != gatt || mailbox == null) return;
                    if (handshake.activate(true, status == BluetoothGatt.GATT_SUCCESS ? mtu : 0)) {
                        activateMailboxSession(client, mailbox);
                    }
                });
            }

            @Override public void onDescriptorWrite(BluetoothGatt client,
                                                    BluetoothGattDescriptor descriptor,
                                                    int status) {
                main.post(() -> {
                    if (!active || generation != sessionGen || client != gatt || descriptor == null) return;
                    if (CCCD_UUID.equals(descriptor.getUuid()) && status == BluetoothGatt.GATT_SUCCESS) {
                        mailboxNotifyActive = true;
                        logEvent("notify_subscribed", false);
                    }
                });
            }

            @Override public void onCharacteristicChanged(BluetoothGatt client,
                                                          BluetoothGattCharacteristic characteristic,
                                                          byte[] value) {
                handleNotifiedCallback(sessionGen, client, characteristic, value);
            }

            @SuppressWarnings("deprecation")
            @Override public void onCharacteristicChanged(BluetoothGatt client,
                                                          BluetoothGattCharacteristic characteristic) {
                if (Build.VERSION.SDK_INT < 33 && characteristic != null) {
                    byte[] copy = characteristic.getValue();
                    handleNotifiedCallback(sessionGen, client, characteristic, copy == null ? null : copy.clone());
                }
            }

            @Override public void onCharacteristicRead(BluetoothGatt client,
                                                       BluetoothGattCharacteristic characteristic,
                                                       byte[] value,
                                                       int status) {
                handleReadCallback(sessionGen, client, characteristic, value, status);
            }

            @SuppressWarnings("deprecation")
            @Override public void onCharacteristicRead(BluetoothGatt client,
                                                       BluetoothGattCharacteristic characteristic,
                                                       int status) {
                if (Build.VERSION.SDK_INT < 33 && characteristic != null) {
                    byte[] copy = characteristic.getValue();
                    handleReadCallback(sessionGen, client, characteristic, copy == null ? null : copy.clone(), status);
                }
            }

            @Override public void onCharacteristicWrite(BluetoothGatt client,
                                                        BluetoothGattCharacteristic characteristic,
                                                        int status) {
                main.post(() -> {
                    if (!active || generation != sessionGen || client != gatt) return;
                    AttOp finished = completeInFlight(OpKind.WRITE, characteristic);
                    if (finished == null) return;
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        if (retryTransientAttFailure(finished, isRetryableAttStatus(status))) {
                            return;
                        }
                        finished.onError().accept("ble_write_" + status);
                        onSessionFailed(sessionGen, "write_status_" + status, "蓝河手表写入中断，正在自动重连…", true);
                        return;
                    }
                    consecutiveAttFailures = 0;
                    handshake.recordWriteSuccess(finished.payload());
                    finished.onComplete().run();
                    AttOp upcoming = attQueue.peekFirst();
                    long pacingMs = nextWritePacingDelayMs(
                            finished.kind() == OpKind.WRITE,
                            upcoming != null && upcoming.kind() == OpKind.WRITE);
                    if (pacingMs > 0L) {
                        main.removeCallbacks(attPacingTask);
                        main.postDelayed(attPacingTask, pacingMs);
                    } else {
                        drainAttQueue();
                    }
                });
            }
        };
    }

    @SuppressLint({"MissingPermission", "Deprecation"})
    @SuppressWarnings("deprecation")
    private void enableOptionalMailboxNotifications(BluetoothGatt client, BluetoothGattCharacteristic found) {
        if (client == null || found == null) return;
        if ((found.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) == 0) return;
        BluetoothGattDescriptor cccd = found.getDescriptor(CCCD_UUID);
        if (cccd == null) return;
        try {
            if (!client.setCharacteristicNotification(found, true)) return;
            if (Build.VERSION.SDK_INT >= 33) {
                client.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            } else {
                cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                client.writeDescriptor(cccd);
            }
        } catch (RuntimeException ignored) {
        }
    }

    private void handleNotifiedCallback(int sessionGen,
                                        BluetoothGatt client,
                                        BluetoothGattCharacteristic characteristic,
                                        byte[] rawValue) {
        if (characteristic == null || !BlueOsBleFrames.MAILBOX_UUID.equals(characteristic.getUuid())) return;
        if (rawValue == null || rawValue.length == 0) return;
        main.post(() -> {
            if (!active || !connected || generation != sessionGen || client != gatt) return;
            mailboxNotifyActive = true;
            handleIncomingPacket(sessionGen, rawValue);
        });
    }

    private void handleReadCallback(int sessionGen, BluetoothGatt client, BluetoothGattCharacteristic characteristic,
                                    byte[] rawValue, int status) {
        main.post(() -> {
            if (!active || generation != sessionGen || client != gatt) return;
            if (characteristic != null && characteristic == mailbox && handshake.finishMailboxProbe()) {
                if (handlePendingServiceChange(sessionGen, client)) return;
                if (status != BluetoothGatt.GATT_SUCCESS
                        || !BlueOsBleFrames.isLiveMailboxResponse(rawValue, interruptedCursor)) {
                    handleServiceMissingFinal(sessionGen,
                            status == GATT_INVALID_HANDLE || status == GATT_ATTRIBUTE_NOT_FOUND);
                } else if (handshake.activate(false, 0)) {
                    activateMailboxSession(client, characteristic);
                }
                return;
            }
            AttOp finished = completeInFlight(OpKind.READ, characteristic);
            if (finished == null) return;
            if (status != BluetoothGatt.GATT_SUCCESS || rawValue == null) {
                boolean retryable = status == BluetoothGatt.GATT_SUCCESS || isRetryableAttStatus(status);
                if (retryTransientAttFailure(finished, retryable)) {
                    return;
                }
                finished.onError().accept("ble_read_" + status);
                onSessionFailed(sessionGen, "read_status_" + status, "蓝河手表读取中断，正在自动重连…", true);
                return;
            }
            consecutiveAttFailures = 0;
            finished.onComplete().run();
            handleIncomingPacket(sessionGen, rawValue);
            drainAttQueue();
        });
    }

    private boolean retryTransientAttFailure(AttOp failedOp, boolean retryableStatus) {
        int count = ++consecutiveAttFailures;
        boolean sessionLive = active && connected && gatt != null && mailbox != null;
        if (decideAttFailureAction(count, sessionLive, retryableStatus) != AttFailureAction.RETRY_BACKOFF) {
            return false;
        }
        // Avoid piling duplicate idle READ ops when a fresher op is already queued; preserve WRITEs
        // and chunk-continuation READs at the head of attQueue in exact FIFO order.
        if (failedOp.kind() == OpKind.WRITE || attQueue.isEmpty()) {
            attQueue.addFirst(failedOp);
        }
        main.removeCallbacks(attRetryTask);
        main.postDelayed(attRetryTask, computeAttRetryDelayMs(count));
        if (count == 1) {
            logEvent("att_coexist_backoff", false);
        }
        return true;
    }

    private void handleIncomingPacket(int sessionGen, byte[] rawValue) {
        BlueOsBleFrames.WatchRxAssembler.Step step = rxAssembler.onReadPacket(rawValue);
        if (step.status() != BlueOsBleFrames.WatchRxAssembler.Status.INVALID
                && step.status() != BlueOsBleFrames.WatchRxAssembler.Status.CORRUPT) {
            if (!sessionReceivedValidWatchFrame) {
                sessionReceivedValidWatchFrame = true;
                logEvent("first_watch_frame_" + step.status().name().toLowerCase(Locale.ROOT), false);
                consecutiveConnectFailures = 0;
                consecutiveHandshakeStalls = 0;
                lastGattCacheRefreshMs = 0L;
                lastActiveScanEndMs = 0L;
                requireServiceSignalForPassiveWake = false;
                passiveBoundWakeBlockedUntilMs = 0L;
                consecutiveUnnamedProbeMisses = 0;
                unnamedPeerProbeCooldownUntilMs.clear();
                loggedUnnamedCoexistPeer = false;
            }
            lastSessionConnectedMs = SystemClock.elapsedRealtime();
        }
        if (step.watchMtuNegotiated()
                && handshake.attBytes() > BlueOsBleFrames.MAX_ATT_BYTES
                && !peerConfirmedDynamicMtu) {
            peerConfirmedDynamicMtu = true;
            logEvent("mtu_upgraded_" + handshake.attBytes(), false);
        }
        switch (step.status()) {
            case BYE -> {
                consecutiveConnectFailures = 0;
                long now = SystemClock.elapsedRealtime();
                requireServiceSignalForPassiveWake = true;
                passiveBoundWakeBlockedUntilMs = now + PASSIVE_BOUND_WAKE_COOLDOWN_MS;
                wakeCooldownUntilMs = now + WAKE_COOLDOWN_MS;
                teardownGatt("watch_bye", true);
                setStatus("蓝河手表待机中，正在保持自动重连…");
                logEvent("watch_exit", false);
                startWakeScanIfPermitted();
                scheduleAutoRetry(true);
            }
            case IDLE -> {
                long now = SystemClock.elapsedRealtime();
                watchInStandby = step.watchStandby();
                lastSessionConnectedMs = now;
                schedulePoll(nextIdlePollDelayMs(
                        now,
                        fastUntilMs,
                        lastTrafficMs,
                        watchInStandby,
                        currentAttemptTargetBleConnected,
                        mailboxNotifyActive));
            }
            case NEED_CHUNK -> {
                watchInStandby = false;
                markTraffic();
                interruptedCursor = new BlueOsBleFrames.CursorFrame(step.msgId(), step.nextCursor());
                byte[] cursorFrame = BlueOsBleFrames.buildPhoneCursorFrame(step.msgId(), step.nextCursor());
                enqueueAtt(new AttOp(OpKind.WRITE, cursorFrame,
                        () -> main.postDelayed(() -> {
                            if (active && generation == sessionGen) enqueueImmediateRead();
                        }, BlueOsCoexistencePolicy.CURSOR_READ_PACING_MS),
                        reason -> {}));
            }
            case COMPLETE -> {
                watchInStandby = false;
                markTraffic();
                String node = handshake.node();
                byte[] doneFrame = BlueOsBleFrames.buildPhoneCursorFrame(step.msgId(), BlueOsBleFrames.CURSOR_DONE);
                byte[] payload = step.payload();
                enqueueAtt(new AttOp(OpKind.WRITE, doneFrame, () -> {
                    if (!active || generation != sessionGen) return;
                    interruptedCursor = null;
                    if (receiver != null) {
                        dispatchToUi(() -> receiver.onMessage(node, payload));
                    }
                    schedulePoll(FAST_POLL_MS);
                }, reason -> {}));
            }
            case CORRUPT -> {
                watchInStandby = false;
                logEvent("rx_crc_error", true);
                byte[] dropFrame = BlueOsBleFrames.buildPhoneCursorFrame(step.msgId(), BlueOsBleFrames.CURSOR_DONE);
                enqueueAtt(new AttOp(OpKind.WRITE, dropFrame, () -> schedulePoll(FAST_POLL_MS), reason -> {}));
            }
            case INVALID -> schedulePoll(IDLE_POLL_MS);
        }
    }

    private void enqueueImmediateRead() {
        enqueueAtt(new AttOp(OpKind.READ, null, () -> {}, reason -> {}));
    }

    private void pollMailbox() {
        main.removeCallbacks(pollTask);
        if (!active || !connected || gatt == null || mailbox == null) return;
        if (inFlight != null || !attQueue.isEmpty()) return;
        enqueueImmediateRead();
    }

    private void schedulePoll(long delayMs) {
        main.removeCallbacks(pollTask);
        if (!active || !connected) return;
        main.postDelayed(pollTask, delayMs);
    }

    private void enqueueAtt(AttOp op) {
        if (!active || !connected || gatt == null || mailbox == null) {
            op.onError().accept("not_connected");
            return;
        }
        attQueue.addLast(op);
        drainAttQueue();
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private void drainAttQueue() {
        main.removeCallbacks(attRetryTask);
        main.removeCallbacks(attPacingTask);
        if (inFlight != null || attQueue.isEmpty() || !active || !connected || gatt == null || mailbox == null) return;
        AttOp next = takeNextAtt(attQueue);
        inFlight = next;
        main.removeCallbacks(attTimeoutTask);
        main.postDelayed(attTimeoutTask, attOperationTimeoutMs(watchInStandby));
        boolean started;
        try {
            if (next.kind() == OpKind.READ) {
                started = gatt.readCharacteristic(mailbox);
            } else if (Build.VERSION.SDK_INT >= 33) {
                int code = gatt.writeCharacteristic(
                        mailbox, next.payload(), BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                started = code == BluetoothStatusCodes.SUCCESS;
            } else {
                mailbox.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                mailbox.setValue(next.payload());
                started = gatt.writeCharacteristic(mailbox);
            }
        } catch (SecurityException denied) {
            main.removeCallbacks(attTimeoutTask);
            inFlight = null;
            next.onError().accept("permission_revoked");
            onSessionFailed(generation, "permission_revoked", "蓝河直连不可用：请允许附近设备权限", false);
            return;
        }
        if (!started) {
            main.removeCallbacks(attTimeoutTask);
            inFlight = null;
            if (retryTransientAttFailure(next, true)) {
                return;
            }
            next.onError().accept("att_dispatch_failed");
            onSessionFailed(generation, "att_dispatch_failed", "蓝河蓝牙指令发送失败，正在自动重连…", true);
        }
    }

    static boolean matchesAttCallback(OpKind pending, OpKind callback, UUID uuid) {
        return pending != null && pending == callback && BlueOsBleFrames.MAILBOX_UUID.equals(uuid);
    }

    private AttOp completeInFlight(OpKind kind, BluetoothGattCharacteristic characteristic) {
        if (inFlight == null || characteristic == null
                || !matchesAttCallback(inFlight.kind(), kind, characteristic.getUuid())) return null;
        main.removeCallbacks(attTimeoutTask);
        AttOp current = inFlight;
        inFlight = null;
        return current;
    }

    private void onAttTimeout() {
        if (!active || inFlight == null) return;
        // Once an ATT call is in-flight inside Android BluetoothGatt, mDeviceBusy stays locked
        // until a native GATT callback arrives or the client closes, so re-dispatching on the
        // same BluetoothGatt instance always returns false. Tear down cleanly after the extended
        // timeout window and immediately enter fast auto-reconnect.
        AttOp timedOut = inFlight;
        int sessionGen = generation;
        boolean firstLargeWrite = handshake.firstLargeWriteStalled(timedOut.payload());
        String timeoutCode = classifyAttTimeoutCode(
                timedOut.kind() == OpKind.WRITE,
                sessionResetWriteCompleted,
                sessionReceivedValidWatchFrame);
        inFlight = null;
        timedOut.onError().accept("att_timeout");
        logEvent(timeoutCode, true);
        // Fail the original send. Only the next connection changes framing, never replay the queue.
        onSessionFailed(sessionGen, "att_timeout", "蓝河手表响应超时，正在自动重连…", true, firstLargeWrite);
    }

    private void onSessionFailed(int sessionGen, String reasonCode, String nextStatus, boolean allowRetry) {
        onSessionFailed(sessionGen, reasonCode, nextStatus, allowRetry, false);
    }

    private void onSessionFailed(int sessionGen, String reasonCode, String nextStatus, boolean allowRetry,
                                 boolean firstLargeWriteStalled) {
        if (generation != sessionGen) return;
        boolean wasActivatedSession = connected;
        boolean hadVerifiedWatchFrame = sessionReceivedValidWatchFrame;
        boolean triggerLegacyMtuFallback = !dynamicMtuDisabledForTarget
                && (firstLargeWriteStalled || shouldFallbackToLegacy20BMtu(
                        sessionAttemptedDynamicMtu, hadVerifiedWatchFrame, reasonCode));
        if (triggerLegacyMtuFallback) {
            dynamicMtuDisabledForTarget = true;
            consecutiveConnectFailures = 0;
            logEvent("mtu_att_fallback_20b", false);
        } else {
            consecutiveConnectFailures++;
            if (wasActivatedSession && !hadVerifiedWatchFrame) {
                consecutiveHandshakeStalls++;
            }
            if (shouldSuppressPassiveBoundWakeAfterFailure(hadVerifiedWatchFrame, reasonCode)) {
                long failNow = SystemClock.elapsedRealtime();
                requireServiceSignalForPassiveWake = true;
                passiveBoundWakeBlockedUntilMs = failNow + PASSIVE_BOUND_WAKE_COOLDOWN_MS;
                wakeCooldownUntilMs = failNow + computeHandshakeStallWakeCooldownMs(
                        consecutiveHandshakeStalls, screenInteractive);
            }
        }
        String resolvedStatus = triggerLegacyMtuFallback
                ? "正在切换蓝河兼容通道重连…"
                : resolveSessionFailureStatus(nextStatus, reasonCode, consecutiveHandshakeStalls);
        teardownGatt(reasonCode, true);
        setStatus(resolvedStatus);
        startWakeScanIfPermitted();
        if (allowRetry && active && hasTarget()) {
            if (triggerLegacyMtuFallback) {
                main.removeCallbacks(autoRetryTask);
                main.postDelayed(autoRetryTask, legacyMtuFallbackRetryDelayMs(reasonCode));
            } else {
                scheduleAutoRetry(false);
            }
        }
    }

    @SuppressLint("MissingPermission")
    private void teardownGatt(String reasonCode, boolean notifyDisconnect) {
        main.removeCallbacks(pollTask);
        main.removeCallbacks(attTimeoutTask);
        main.removeCallbacks(attRetryTask);
        main.removeCallbacks(attPacingTask);
        cancelConnectWatchdog();
        cancelRediscoverTask();
        // Binding preferences can already point at a different watch during rebind/clear.
        String previousNode = handshake == null ? null : handshake.node();
        if (handshake != null) handshake.close();
        handshake = null;
        sessionOpenSnapshot = false;
        activeSessionNodeSnapshot = "";
        confirmedNodeSnapshot = "";
        peerConfirmedDynamicMtu = false;
        mailboxNotifyActive = false;
        generation++;
        boolean wasConnected = connected;
        if (wasConnected && sessionReceivedValidWatchFrame) {
            lastSessionConnectedMs = SystemClock.elapsedRealtime();
        }
        connected = false;
        sessionResetWriteCompleted = false;
        watchInStandby = false;
        gattCacheRefreshed = false;
        probingUnverifiedUnnamedPeer = false;
        currentUnnamedCandidateCount = 0;
        connectingViaScanDevice = false;
        boolean sharedLink = currentAttemptTargetBleConnected;
        currentAttemptTargetBleConnected = false;
        consecutiveAttFailures = 0;
        mailbox = null;
        rxAssembler.reset();
        if (inFlight != null) {
            AttOp aborted = inFlight;
            inFlight = null;
            aborted.onError().accept(reasonCode);
        }
        while (!attQueue.isEmpty()) {
            attQueue.pollFirst().onError().accept(reasonCode);
        }
        BluetoothGatt existing = gatt;
        gatt = null;
        // On an existing system link unregister only this client. Health and notifications
        // can outlive many BlueOS page sessions on the same connection.
        closeGattQuietly(existing, !sharedLink);
        if (wasConnected && notifyDisconnect && previousNode != null && onDisconnect != null) {
            dispatchToUi(() -> onDisconnect.accept(previousNode));
        }
    }

    @SuppressLint("MissingPermission")
    private static void closeGattQuietly(BluetoothGatt client, boolean disconnect) {
        if (client == null) return;
        if (disconnect) {
            try {
                client.disconnect();
            } catch (RuntimeException ignored) {
            }
        }
        try {
            client.close();
        } catch (RuntimeException ignored) {
        }
    }

    enum WakeFilterKind {
        SERVICE_UUID,
        SERVICE_DATA,
        DEVICE_ADDRESS,
        DEVICE_NAME
    }

    record WakeFilterSpec(WakeFilterKind kind, UUID serviceUuid, byte[] serviceData, String value) {
        boolean isWildcard() {
            return kind == null
                    || (serviceUuid == null
                    && (serviceData == null || serviceData.length == 0)
                    && (value == null || value.isEmpty()));
        }
    }

    static List<WakeFilterSpec> buildWakeScanFilterSpecs(String boundAddress,
                                                         String cachedBleAddress,
                                                         String boundName) {
        List<WakeFilterSpec> specs = new ArrayList<>(6);
        specs.add(new WakeFilterSpec(WakeFilterKind.SERVICE_UUID, BlueOsBleFrames.SERVICE_UUID, null, ""));
        specs.add(new WakeFilterSpec(
                WakeFilterKind.SERVICE_DATA,
                BlueOsBleFrames.SERVICE_UUID,
                BlueOsBleFrames.ADVERTISE_FOREGROUND_DATA.clone(),
                ""));
        String normalizedBound = boundAddress == null ? "" : boundAddress.trim();
        if (!normalizedBound.isEmpty()) {
            specs.add(new WakeFilterSpec(WakeFilterKind.DEVICE_ADDRESS, null, null, normalizedBound));
        }
        String normalizedCached = cachedBleAddress == null ? "" : cachedBleAddress.trim();
        if (!normalizedCached.isEmpty() && !normalizedCached.equalsIgnoreCase(normalizedBound)) {
            specs.add(new WakeFilterSpec(WakeFilterKind.DEVICE_ADDRESS, null, null, normalizedCached));
        }
        String normalizedName = boundName == null ? "" : boundName.trim();
        if (!normalizedName.isEmpty()) {
            specs.add(new WakeFilterSpec(WakeFilterKind.DEVICE_NAME, null, null, normalizedName));
        }
        return List.copyOf(specs);
    }

    static List<WakeFilterSpec> resolveActiveConnectScanFilterSpecs(boolean screenInteractive,
                                                                    String boundAddress,
                                                                    String cachedBleAddress,
                                                                    String boundName) {
        if (!activeScanRequiresNonEmptyFilter(screenInteractive)) {
            return null;
        }
        return buildWakeScanFilterSpecs(boundAddress, cachedBleAddress, boundName);
    }

    private static void addUniqueDeviceNameFilterSpec(List<WakeFilterSpec> specs, String candidateName) {
        if (candidateName == null) return;
        String trimmed = candidateName.trim();
        if (trimmed.isEmpty()) return;
        for (WakeFilterSpec existing : specs) {
            if (existing.kind() == WakeFilterKind.DEVICE_NAME
                    && existing.value() != null
                    && existing.value().equalsIgnoreCase(trimmed)) {
                return;
            }
        }
        specs.add(new WakeFilterSpec(WakeFilterKind.DEVICE_NAME, null, null, trimmed));
    }

    private static String truncatedBrandPrefixWatchName(String rawName) {
        if (rawName == null) return "";
        String trimmed = rawName.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("vivo watch") && trimmed.length() > 10) {
            return trimmed.substring(0, 10);
        }
        if (lower.startsWith("iqoo watch") && trimmed.length() > 10) {
            return trimmed.substring(0, 10);
        }
        return "";
    }

    static List<WakeFilterSpec> buildExtendedWakeScanFilterSpecs(String boundAddress,
                                                                 String cachedBleAddress,
                                                                 String boundName) {
        List<WakeFilterSpec> base = buildWakeScanFilterSpecs(boundAddress, cachedBleAddress, boundName);
        String normalizedBound = boundName == null ? "" : boundName.trim();
        String shortened = shortenedBleAdvWatchName(boundName);
        String altFull = alternateSpacingWatchModelName(normalizedBound);
        String altShort = alternateSpacingWatchModelName(!shortened.isEmpty() ? shortened : boundName);
        // Keep -BLE and 10-char prefix ("vivo WATCH" / "iQOO WATCH") hardware ScanFilters active even
        // after Session 1 caches an initial BLE RPA: when vivo Health is restricted (gatt=false) and
        // the user re-enters 腕上车控 a 2nd time, BlueOS rotates to a new BLE RPA whose 31-byte ADV
        // omits custom 128-bit SERVICE_UUIDs and relies on dual-mode BLE name filters to wake!
        boolean dualModeWatch = BlueOsBleFrames.isLikelyBlueOsWatchName(normalizedBound);
        if (shortened.isEmpty() && altFull.isEmpty() && altShort.isEmpty() && !dualModeWatch) {
            return base;
        }
        List<WakeFilterSpec> extended = new ArrayList<>(base.size() + 6);
        extended.addAll(base);
        addUniqueDeviceNameFilterSpec(extended, shortened);
        addUniqueDeviceNameFilterSpec(extended, altShort);
        addUniqueDeviceNameFilterSpec(extended, altFull);
        if (dualModeWatch) {
            String stem = !shortened.isEmpty() ? shortened : normalizedBound;
            if (!stem.toLowerCase(Locale.ROOT).endsWith("-ble")
                    && !stem.toLowerCase(Locale.ROOT).endsWith("_ble")
                    && !stem.toLowerCase(Locale.ROOT).endsWith(" ble")) {
                addUniqueDeviceNameFilterSpec(extended, stem + "-BLE");
            }
            if (!altShort.isEmpty()
                    && !altShort.toLowerCase(Locale.ROOT).endsWith("-ble")) {
                addUniqueDeviceNameFilterSpec(extended, altShort + "-BLE");
            }
            addUniqueDeviceNameFilterSpec(extended, truncatedBrandPrefixWatchName(normalizedBound));
        }
        return extended.size() == base.size() ? base : List.copyOf(extended);
    }

    private List<ScanFilter> buildWakeScanFilters(String boundAddress, String boundName) {
        List<WakeFilterSpec> specs = buildExtendedWakeScanFilterSpecs(
                boundAddress, effectiveCachedBleAddress(), boundName);
        List<ScanFilter> filters = new ArrayList<>(specs.size());
        for (WakeFilterSpec spec : specs) {
            switch (spec.kind()) {
                case SERVICE_UUID -> filters.add(
                        new ScanFilter.Builder().setServiceUuid(new ParcelUuid(spec.serviceUuid())).build());
                case SERVICE_DATA -> filters.add(
                        new ScanFilter.Builder()
                                .setServiceData(new ParcelUuid(spec.serviceUuid()), spec.serviceData().clone())
                                .build());
                case DEVICE_ADDRESS -> {
                    try {
                        filters.add(new ScanFilter.Builder().setDeviceAddress(spec.value()).build());
                    } catch (IllegalArgumentException ignored) {
                    }
                }
                case DEVICE_NAME -> filters.add(
                        new ScanFilter.Builder().setDeviceName(spec.value()).build());
            }
        }
        return filters;
    }

    @SuppressLint("MissingPermission")
    private ScanMatchKind evaluateScanResult(ScanResult result) {
        if (result == null || result.getDevice() == null) return ScanMatchKind.NONE;
        String scannedAddress = result.getDevice().getAddress();
        String scannedName = "";
        ScanRecord record = result.getScanRecord();
        List<UUID> uuids = null;
        byte[] serviceData = null;
        if (record != null) {
            if (record.getDeviceName() != null) {
                scannedName = record.getDeviceName().trim();
            }
            ParcelUuid targetUuid = new ParcelUuid(BlueOsBleFrames.SERVICE_UUID);
            serviceData = record.getServiceData(targetUuid);
            List<ParcelUuid> parcelUuids = record.getServiceUuids();
            if (parcelUuids != null && !parcelUuids.isEmpty()) {
                uuids = new ArrayList<>(parcelUuids.size());
                for (ParcelUuid item : parcelUuids) {
                    if (item != null && item.getUuid() != null) uuids.add(item.getUuid());
                }
            }
        }
        if (scannedName.isEmpty() && hasConnectPermission()) {
            try {
                if (result.getDevice().getName() != null) {
                    scannedName = result.getDevice().getName().trim();
                }
            } catch (SecurityException ignored) {
            }
        }
        return classifyScanMatch(
                targetAddress(),
                effectiveCachedBleAddress(),
                targetName(),
                scannedAddress,
                scannedName,
                uuids,
                serviceData);
    }

    private void recordBleScanStart(long nowMs) {
        while (!recentScanStartsMs.isEmpty()) {
            Long head = recentScanStartsMs.peekFirst();
            if (head == null || nowMs < head || (nowMs - head) >= SCAN_THROTTLE_WINDOW_MS) {
                recentScanStartsMs.pollFirst();
            } else {
                break;
            }
        }
        recentScanStartsMs.addLast(nowMs);
    }

    @SuppressLint("MissingPermission")
    private BluetoothLeScanner availableScanner() {
        try {
            BluetoothAdapter adapter = adapter();
            return adapter == null || !isAdapterEnabled(adapter) ? null : adapter.getBluetoothLeScanner();
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private void activeScanUnavailable(String reason) {
        // The direct-connect watchdog already closed GATT and cancelled the old retry.
        // A missing scanner must not leave this binding with no scheduled work.
        lastActiveScanEndMs = SystemClock.elapsedRealtime();
        if (++consecutiveConnectFailures == 1) logEvent(reason, true);
        setStatus(hasScanPermission() ? "蓝河扫描暂不可用，等待重新直连" : "请允许附近设备权限以扫描蓝河手表");
        scheduleAutoRetry(false);
    }

    @SuppressLint("MissingPermission")
    private void startActiveConnectScan() {
        main.removeCallbacks(autoRetryTask);
        main.removeCallbacks(activeScanTimeoutTask);
        if (!active || !hasTarget() || connected || gatt != null) return;
        if (!hasScanPermission()) {
            activeScanUnavailable("scan_permission_missing");
            return;
        }
        long now = SystemClock.elapsedRealtime();
        long waitMs = computeScanBudgetWaitMs(now, recentScanStartsMs);
        if (waitMs > 0L) {
            setStatus("等待蓝河手表打开腕上车控（打开表端后自动连接）");
            scheduleAutoRetryWithDelay(waitMs);
            return;
        }
        stopBleScan();
        BluetoothLeScanner scanner = availableScanner();
        if (scanner == null) {
            activeScanUnavailable("active_scan_unavailable");
            return;
        }

        // Run the brief 5s active connect scan unfiltered only while the phone screen is interactive;
        // when screen is off, enforce targeted hardware ScanFilters so unrelated nearby BLE packets
        // never bypass controller filtering and wake the host CPU.
        List<ScanFilter> activeFilters = activeScanRequiresNonEmptyFilter(screenInteractive)
                ? buildWakeScanFilters(targetAddress(), targetName())
                : null;
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build();
        ScanCallback callback = new ScanCallback() {
            @Override public void onScanResult(int callbackType, ScanResult result) {
                main.post(() -> {
                    if (activeScanCallback != this || !active || connected || gatt != null || !activeConnectScanRunning) return;
                    ScanMatchKind match = evaluateScanResult(result);
                    if (!shouldConnectOnScanMatch(match, true, requireServiceSignalForPassiveWake)) return;
                    lastActiveScanEndMs = SystemClock.elapsedRealtime();
                    if (shouldResetConnectFailuresOnScanMatch(match, consecutiveHandshakeStalls)) {
                        consecutiveConnectFailures = 0;
                        consecutiveHandshakeStalls = 0;
                    }
                    connectScannedDevice(result.getDevice(), match);
                });
            }

            @Override public void onScanFailed(int errorCode) {
                main.post(() -> {
                    if (activeScanCallback != this) return;
                    main.removeCallbacks(activeScanTimeoutTask);
                    activeScanner = null;
                    activeScanCallback = null;
                    activeConnectScanRunning = false;
                    wakeScanMode = -1;
                    lastActiveScanEndMs = SystemClock.elapsedRealtime();
                    consecutiveConnectFailures++;
                    logEvent("scan_failed_" + errorCode, true);
                    setStatus("等待蓝河手表打开腕上车控（打开表端后自动连接）");
                    if (errorCode == ScanCallback.SCAN_FAILED_SCANNING_TOO_FREQUENTLY) {
                        scheduleAutoRetryWithDelay(SCAN_THROTTLE_RECOVERY_DELAY_MS);
                    } else {
                        startWakeScanIfPermitted();
                        scheduleAutoRetry(false);
                    }
                });
            }
        };
        try {
            recordBleScanStart(SystemClock.elapsedRealtime());
            scanner.startScan(activeFilters, settings, callback);
            activeScanner = scanner;
            activeScanCallback = callback;
            activeConnectScanRunning = true;
            wakeScanMode = ScanSettings.SCAN_MODE_LOW_LATENCY;
            if (consecutiveConnectFailures == 0) {
                setStatus("正在扫描蓝河手表广播（请保持手表腕上车控在前台）");
            } else {
                setStatus("等待蓝河手表打开腕上车控（打开表端后自动连接）");
            }
            main.postDelayed(activeScanTimeoutTask, ACTIVE_SCAN_WINDOW_MS);
        } catch (RuntimeException failed) {
            activeConnectScanRunning = false;
            activeScanUnavailable("active_scan_start_failed");
        }
    }

    private void onActiveConnectScanTimeout() {
        if (!active || !activeConnectScanRunning) return;
        lastActiveScanEndMs = SystemClock.elapsedRealtime();
        stopBleScan();
        if (connected || gatt != null) return;
        consecutiveConnectFailures++;
        if (consecutiveConnectFailures == 1) logEvent("active_scan_no_match", false);
        setStatus("等待蓝河手表打开腕上车控（打开表端后自动连接）");
        startWakeScanIfPermitted();
        if (hasTarget()) {
            scheduleAutoRetry(false);
        }
    }

    @SuppressLint("MissingPermission")
    private void startWakeScanIfPermitted() {
        main.removeCallbacks(deferredWakeScanTask);
        if (!active || !hasTarget() || connected || gatt != null || activeScanner != null
                || !hasScanPermission()) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        long waitMs = computeScanBudgetWaitMs(now, recentScanStartsMs);
        if (waitMs > 0L) {
            main.postDelayed(deferredWakeScanTask, waitMs);
            return;
        }
        BluetoothLeScanner scanner = availableScanner();
        if (scanner == null) return;
        int scanMode = desiredPassiveScanMode();
        List<ScanFilter> filters = buildWakeScanFilters(targetAddress(), targetName());
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(scanMode)
                .build();
        ScanCallback callback = new ScanCallback() {
            @Override public void onScanResult(int callbackType, ScanResult result) {
                main.post(() -> {
                    if (activeScanCallback != this || !active || connected || activeConnectScanRunning) return;
                    long cbNow = SystemClock.elapsedRealtime();
                    if (cbNow < wakeCooldownUntilMs) return;
                    boolean suppressBoundOnly = isPassiveBoundWakeSuppressed(
                            requireServiceSignalForPassiveWake, cbNow, passiveBoundWakeBlockedUntilMs);
                    if (!suppressBoundOnly && requireServiceSignalForPassiveWake) {
                        requireServiceSignalForPassiveWake = false;
                    }
                    ScanMatchKind match = evaluateScanResult(result);
                    String scannedAddr = result != null && result.getDevice() != null
                            ? result.getDevice().getAddress() : "";
                    boolean effectiveSuppressBoundOnly = suppressBoundOnly
                            && !isFreshRotatedRpaNameWake(
                                    match, targetAddress(), effectiveCachedBleAddress(), scannedAddr);
                    if (!shouldConnectOnScanMatch(match, false, effectiveSuppressBoundOnly)) return;
                    if (gatt != null && !shouldPreemptInFlightConnectOnWakeScan(
                            handshake,
                            connectingViaScanDevice,
                            currentAttemptTargetBleConnected,
                            match,
                            currentAttemptAddress,
                            scannedAddr)) {
                        return;
                    }
                    if (match == ScanMatchKind.BOUND_ADDRESS_ONLY) {
                        requireServiceSignalForPassiveWake = true;
                        passiveBoundWakeBlockedUntilMs = cbNow + computePassiveBoundWakeCooldownMs(
                                consecutiveServiceMissing, screenInteractive);
                    } else if (shouldResetConnectFailuresOnScanMatch(match, consecutiveHandshakeStalls)) {
                        consecutiveConnectFailures = 0;
                        consecutiveHandshakeStalls = 0;
                    }
                    connectScannedDevice(result.getDevice(), match);
                });
            }

            @Override public void onScanFailed(int errorCode) {
                main.post(() -> {
                    if (activeScanCallback != this) return;
                    activeScanner = null;
                    activeScanCallback = null;
                    activeConnectScanRunning = false;
                    wakeScanMode = -1;
                    logEvent("wake_scan_failed_" + errorCode,
                            errorCode == ScanCallback.SCAN_FAILED_SCANNING_TOO_FREQUENTLY);
                    if (errorCode == ScanCallback.SCAN_FAILED_SCANNING_TOO_FREQUENTLY) {
                        main.removeCallbacks(deferredWakeScanTask);
                        main.postDelayed(deferredWakeScanTask, SCAN_THROTTLE_RECOVERY_DELAY_MS);
                    }
                });
            }
        };
        try {
            recordBleScanStart(SystemClock.elapsedRealtime());
            scanner.startScan(filters, settings, callback);
            activeScanner = scanner;
            activeScanCallback = callback;
            activeConnectScanRunning = false;
            wakeScanMode = scanMode;
        } catch (RuntimeException ignored) {
        }
    }

    @SuppressLint("MissingPermission")
    private void stopBleScan() {
        main.removeCallbacks(activeScanTimeoutTask);
        main.removeCallbacks(deferredWakeScanTask);
        BluetoothLeScanner scanner = activeScanner;
        ScanCallback callback = activeScanCallback;
        activeScanner = null;
        activeScanCallback = null;
        activeConnectScanRunning = false;
        wakeScanMode = -1;
        if (scanner != null && callback != null) {
            try {
                scanner.stopScan(callback);
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void armFastPollWindow() {
        long now = SystemClock.elapsedRealtime();
        lastTrafficMs = now;
        fastUntilMs = now + FAST_WINDOW_MS;
    }

    private void markTraffic() {
        long now = SystemClock.elapsedRealtime();
        lastTrafficMs = now;
        lastSessionConnectedMs = now;
        fastUntilMs = now + FAST_WINDOW_MS;
    }

    private BluetoothAdapter adapter() {
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        return manager == null ? null : manager.getAdapter();
    }

    @SuppressLint("MissingPermission")
    private static boolean isAdapterEnabled(BluetoothAdapter adapter) {
        try {
            return adapter.isEnabled();
        } catch (SecurityException denied) {
            return false;
        }
    }

    private boolean hasConnectPermission() {
        return Build.VERSION.SDK_INT < 31
                || context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasScanPermission() {
        if (Build.VERSION.SDK_INT >= 31) {
            return context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED;
        }
        return context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void logEvent(String code, boolean warning) {
        // Fixed event codes only: never record raw Bluetooth MAC addresses or device names.
        if (context != null) {
            Log.i(TAG, "BlueOS: " + code);
        }
        if (diagnostics != null) {
            dispatchToUi(() -> diagnostics.log("蓝河手表", code, warning));
        }
    }

    private void setStatus(String next) {
        String safe = next == null ? "" : next;
        if (safe.equals(status)) return;
        status = safe;
        if (onChange != null) {
            dispatchToUi(onChange);
        }
    }
}
