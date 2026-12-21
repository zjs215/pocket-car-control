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
import android.os.ParcelUuid;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Android BLE GATT Central transport for vivo / iQOO BlueOS watches.
 *
 * <p>Stays completely dormant unless a target BlueOS watch address is bound by the user. Once
 * connected, keeps the GATT link alive across standby with adaptive low-frequency polling, handles
 * persistent vivo Health OS BLE ACL links where peripheral BLE advertisements are suppressed by
 * driving capped periodic GATT probes alongside passive wake scans, refreshes poisoned Android
 * bonded GATT caches via {@code BluetoothGatt.refresh()}, caches resolved live BLE RPAs, and
 * auto-heals immediately on phone screen wake, app resume, or Bluetooth ACL reconnect.
 */
final class BlueOsWatchLink implements WearTransport {
    static final String NODE_PREFIX = "blueos:";
    static final String PREF_ADDRESS = "blueOsWatchAddress";
    static final String PREF_NAME = "blueOsWatchName";

    static final long GATT_REFRESH_REDISCOVER_MS = 650L;
    static final long DIRECT_CONNECT_WATCHDOG_MS = 6_500L;
    static final long ACTIVE_SCAN_WINDOW_MS = 5_000L;
    static final long SCAN_CONNECT_WATCHDOG_MS = 10_000L;
    static final long WATCH_BYE_RECONNECT_DELAY_MS = 3_500L;
    static final long MAX_ACTIVE_RECONNECT_DELAY_MS = 10_000L;
    static final long MAX_STANDBY_RECONNECT_DELAY_MS = 25_000L;
    static final long FAST_POLL_MS = 140L;
    static final long IDLE_POLL_MS = 1_100L;
    static final long STANDBY_POLL_MS = 2_500L;
    static final long STANDBY_IDLE_THRESHOLD_MS = 30_000L;

    private static final String TAG = "BlueOsWatchLink";
    private static final long ATT_TIMEOUT_MS = 4_000L;
    private static final long FAST_WINDOW_MS = 4_500L;
    private static final long WAKE_COOLDOWN_MS = 1_500L;
    private static final long SERVICE_MISSING_COOLDOWN_MS = 2_500L;

    enum MissingServiceAction {
        REFRESH_AND_REDISCOVER,
        FAIL_SERVICE_MISSING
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

    private enum OpKind { READ, WRITE }

    private record AttOp(OpKind kind, byte[] payload, Runnable onComplete, Consumer<String> onError) {}

    private final Context context;
    private final SharedPreferences prefs;
    private final Handler main;
    private final Receiver receiver;
    private final Consumer<String> onDisconnect;
    private final Runnable onChange;
    private final DiagnosticSink diagnostics;

    private final ArrayDeque<AttOp> attQueue = new ArrayDeque<>();
    private final BlueOsBleFrames.WatchRxAssembler rxAssembler = new BlueOsBleFrames.WatchRxAssembler();
    private final Runnable pollTask = this::pollMailbox;
    private final Runnable attTimeoutTask = this::onAttTimeout;
    private final Runnable autoRetryTask = this::connectTarget;
    private final Runnable activeScanTimeoutTask = this::onActiveConnectScanTimeout;

    private final BroadcastReceiver systemReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context ctx, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (action == null) return;
            main.post(() -> handleSystemBroadcast(action, intent));
        }
    };

    private final Application.ActivityLifecycleCallbacks activityCallbacks =
            new Application.ActivityLifecycleCallbacks() {
                @Override public void onActivityCreated(Activity a, Bundle b) {}
                @Override public void onActivityStarted(Activity a) {}
                @Override public void onActivityResumed(Activity a) {
                    main.post(BlueOsWatchLink.this::onHostInteractiveWake);
                }
                @Override public void onActivityPaused(Activity a) {}
                @Override public void onActivityStopped(Activity a) {}
                @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
                @Override public void onActivityDestroyed(Activity a) {}
            };

    private boolean active;
    private boolean receiversRegistered;
    private boolean lifecycleRegistered;
    private boolean screenInteractive = true;
    private int generation;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic mailbox;
    private AttOp inFlight;
    private boolean connected;
    private boolean gattCacheRefreshed;
    private boolean connectingViaScanDevice;
    private boolean activeConnectScanRunning;
    private boolean requireServiceSignalForPassiveWake;
    private int wakeScanMode = -1;
    private int nextReplyMsgId = 1;
    private long fastUntilMs;
    private long lastTrafficMs;
    private long wakeCooldownUntilMs;
    private int consecutiveConnectFailures;
    private String lastConnectedBleAddress = "";
    private String currentAttemptAddress = "";
    private Runnable connectWatchdogTask;
    private Runnable rediscoverTask;
    private BluetoothLeScanner activeScanner;
    private ScanCallback activeScanCallback;
    private String status = "";

    BlueOsWatchLink(Context context, Handler main, Receiver receiver,
                    Consumer<String> onDisconnect, Runnable onChange, DiagnosticSink diagnostics) {
        this.context = context;
        this.prefs = context.getSharedPreferences("garage", Context.MODE_PRIVATE);
        this.main = main;
        this.receiver = receiver;
        this.onDisconnect = onDisconnect;
        this.onChange = onChange;
        this.diagnostics = diagnostics;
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

    static MissingServiceAction decideMissingServiceAction(boolean alreadyRefreshedInSession, Object gattClient) {
        if (!alreadyRefreshedInSession && invokeGattRefresh(gattClient)) {
            return MissingServiceAction.REFRESH_AND_REDISCOVER;
        }
        return MissingServiceAction.FAIL_SERVICE_MISSING;
    }

    static boolean shouldEscalateToActiveRpaScan(boolean connectingViaScanDevice, boolean hasScanPermission) {
        return !connectingViaScanDevice && hasScanPermission;
    }

    static long nextIdlePollDelayMs(long nowMs, long fastUntilMs, long lastTrafficMs) {
        if (nowMs < fastUntilMs) return FAST_POLL_MS;
        if (lastTrafficMs > 0 && nowMs - lastTrafficMs >= STANDBY_IDLE_THRESHOLD_MS) {
            return STANDBY_POLL_MS;
        }
        return IDLE_POLL_MS;
    }

    static long computeReconnectDelayMs(int consecutiveFailures, boolean watchBye,
                                        boolean screenInteractive, boolean watchOsConnected) {
        if (watchBye) return WATCH_BYE_RECONNECT_DELAY_MS;
        int step = Math.max(0, Math.min(3, consecutiveFailures - 1));
        if (screenInteractive || watchOsConnected) {
            return Math.min(MAX_ACTIVE_RECONNECT_DELAY_MS, 2_500L * (1L << step));
        }
        return Math.min(MAX_STANDBY_RECONNECT_DELAY_MS, 4_000L * (1L << step));
    }

    static String resolveDirectConnectAddress(String boundTargetAddress, String lastConnectedBleAddress) {
        String cached = lastConnectedBleAddress == null ? "" : lastConnectedBleAddress.trim();
        if (!cached.isEmpty()) return cached;
        return boundTargetAddress == null ? "" : boundTargetAddress.trim();
    }

    static boolean matchesAclReconnectTrigger(String boundAddress, String lastConnectedAddress,
                                              String eventAddress, String eventDeviceName) {
        if (eventAddress != null && !eventAddress.trim().isEmpty()) {
            String trimmed = eventAddress.trim();
            if (boundAddress != null && boundAddress.trim().equalsIgnoreCase(trimmed)) return true;
            if (lastConnectedAddress != null && !lastConnectedAddress.trim().isEmpty()
                    && lastConnectedAddress.trim().equalsIgnoreCase(trimmed)) {
                return true;
            }
        }
        return BlueOsBleFrames.isLikelyBlueOsWatchName(eventDeviceName);
    }

    static ScanMatchKind classifyScanMatch(String boundAddress, String scannedAddress,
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
        if (boundAddress != null && !boundAddress.trim().isEmpty()
                && scannedAddress != null && boundAddress.trim().equalsIgnoreCase(scannedAddress.trim())) {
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

    String targetAddress() {
        return prefs.getString(PREF_ADDRESS, "").trim();
    }

    String targetName() {
        return prefs.getString(PREF_NAME, "").trim();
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
        return connected;
    }

    void bindTarget(String address, String name) {
        String cleanedAddress = address == null ? "" : address.trim();
        String cleanedName = name == null ? "" : name.trim();
        prefs.edit().putString(PREF_ADDRESS, cleanedAddress).putString(PREF_NAME, cleanedName).apply();
        lastConnectedBleAddress = "";
        currentAttemptAddress = "";
        requireServiceSignalForPassiveWake = false;
        consecutiveConnectFailures = 0;
        wakeCooldownUntilMs = 0L;
        if (active) {
            main.removeCallbacks(autoRetryTask);
            teardownGatt("rebind", true);
            if (!cleanedAddress.isEmpty()) connectTarget();
            else {
                stopBleScan();
                setStatus("");
            }
        } else {
            onChange.run();
        }
    }

    void clearTarget() {
        bindTarget("", "");
    }

    void reconnectNow() {
        if (!hasTarget()) return;
        requireServiceSignalForPassiveWake = false;
        consecutiveConnectFailures = 0;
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
        if (!connected || !hasTarget()) return List.of();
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
        if (active) return;
        active = true;
        generation++;
        screenInteractive = queryScreenInteractive();
        registerSystemObservers();
        requireServiceSignalForPassiveWake = false;
        consecutiveConnectFailures = 0;
        if (!hasTarget()) {
            setStatus("");
            return;
        }
        connectTarget();
    }

    @Override public void close() {
        if (!active) return;
        active = false;
        unregisterSystemObservers();
        stopBleScan();
        main.removeCallbacks(autoRetryTask);
        teardownGatt("service_stop", true);
        setStatus("");
    }

    @Override public void send(String node, String text, Consumer<String> onFailure) {
        String expectedNode = logicalNodeId(targetAddress());
        if (!active || !connected || gatt == null || mailbox == null || !expectedNode.equals(node)) {
            onFailure.accept("not_connected");
            return;
        }
        List<byte[]> packets;
        try {
            int replyId = nextReplyMsgId;
            nextReplyMsgId = nextReplyMsgId >= 255 ? 1 : nextReplyMsgId + 1;
            packets = BlueOsBleFrames.packetizePhoneMessage(replyId, text);
        } catch (IllegalArgumentException invalid) {
            onFailure.accept("invalid_payload");
            return;
        }
        markTraffic();
        boolean[] failed = {false};
        for (int i = 0; i < packets.size(); i++) {
            boolean last = i == packets.size() - 1;
            byte[] packet = packets.get(i);
            enqueueAtt(new AttOp(OpKind.WRITE, packet, () -> {
                if (last) schedulePoll(FAST_POLL_MS);
            }, reason -> {
                if (!failed[0]) {
                    failed[0] = true;
                    onFailure.accept(reason);
                }
            }));
        }
    }

    private void registerSystemObservers() {
        if (!receiversRegistered) {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
            filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    context.registerReceiver(systemReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    context.registerReceiver(systemReceiver, filter);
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
                    requireServiceSignalForPassiveWake = false;
                    wakeCooldownUntilMs = 0L;
                    connectTarget();
                } else if (state == BluetoothAdapter.STATE_OFF) {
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
                    if (device.getAddress() != null) addr = device.getAddress();
                    if (hasConnectPermission() && device.getName() != null) name = device.getName();
                } catch (SecurityException ignored) {
                }
                if (!matchesAclReconnectTrigger(targetAddress(), lastConnectedBleAddress, addr, name)) {
                    return;
                }
                consecutiveConnectFailures = 0;
                requireServiceSignalForPassiveWake = false;
                wakeCooldownUntilMs = 0L;
                if (gatt == null) {
                    logEvent("acl_wake_connect", false);
                    connectTarget();
                }
            }
            default -> {}
        }
    }

    private void onHostInteractiveWake() {
        if (!active) return;
        screenInteractive = true;
        refreshPassiveWakeScanMode();
        if (!hasTarget()) return;
        if (connected) {
            // Verify mailbox liveness right after waking from phone standby / Doze.
            schedulePoll(40L);
            return;
        }
        if (gatt == null && !activeConnectScanRunning) {
            consecutiveConnectFailures = 0;
            requireServiceSignalForPassiveWake = false;
            wakeCooldownUntilMs = 0L;
            connectTarget();
        }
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
        try {
            PowerManager pm = context.getSystemService(PowerManager.class);
            return pm == null || pm.isInteractive();
        } catch (RuntimeException ignored) {
            return true;
        }
    }

    @SuppressLint("MissingPermission")
    private boolean isTargetWatchOsConnected() {
        if (!hasTarget() || !hasConnectPermission()) return false;
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null) return false;
        List<String> addresses = new ArrayList<>(2);
        String bound = targetAddress();
        if (!bound.isEmpty()) addresses.add(bound);
        if (!lastConnectedBleAddress.isEmpty() && !lastConnectedBleAddress.equalsIgnoreCase(bound)) {
            addresses.add(lastConnectedBleAddress);
        }
        for (String addr : addresses) {
            try {
                BluetoothDevice device = adapter.getRemoteDevice(addr);
                if (device == null) continue;
                if (manager.getConnectionState(device, BluetoothProfile.GATT) == BluetoothProfile.STATE_CONNECTED
                        || manager.getConnectionState(device, BluetoothProfile.GATT_SERVER) == BluetoothProfile.STATE_CONNECTED) {
                    return true;
                }
                Method isConnected = BluetoothDevice.class.getMethod("isConnected");
                if (Boolean.TRUE.equals(isConnected.invoke(device))) {
                    return true;
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
            }
        }
        return false;
    }

    private void scheduleAutoRetry(boolean watchBye) {
        main.removeCallbacks(autoRetryTask);
        if (!active || !hasTarget() || connected || gatt != null) return;
        long delayMs = computeReconnectDelayMs(
                consecutiveConnectFailures,
                watchBye,
                screenInteractive,
                isTargetWatchOsConnected());
        main.postDelayed(autoRetryTask, delayMs);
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
        String bound = targetAddress();
        String dialAddress = resolveDirectConnectAddress(bound, lastConnectedBleAddress);
        BluetoothDevice device;
        try {
            device = adapter.getRemoteDevice(dialAddress);
        } catch (IllegalArgumentException badAddress) {
            if (!lastConnectedBleAddress.isEmpty()) {
                lastConnectedBleAddress = "";
                try {
                    dialAddress = bound;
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
        connectBluetoothDevice(device, false, "正在连接蓝河手表（请保持手表腕上车控在前台）");
    }

    @SuppressLint("MissingPermission")
    private void connectScannedDevice(BluetoothDevice scannedDevice) {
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
        logEvent("scan_device_connect", false);
        connectBluetoothDevice(scannedDevice, true, "已发现蓝河手表广播，正在建立连接…");
    }

    @SuppressLint("MissingPermission")
    private void connectBluetoothDevice(BluetoothDevice device, boolean viaScan, String connectingStatus) {
        stopBleScan();
        teardownGatt("reconnect_prepare", false);
        int sessionGen = ++generation;
        gattCacheRefreshed = false;
        connectingViaScanDevice = viaScan;
        setStatus(connectingStatus);
        try {
            gatt = device.connectGatt(context, false, createCallback(sessionGen), BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) {
                onSessionFailed(sessionGen, "gatt_null", "蓝河蓝牙连接建立失败", true);
                return;
            }
            if (viaScan) {
                armConnectWatchdog(sessionGen, SCAN_CONNECT_WATCHDOG_MS);
            } else if (hasScanPermission()) {
                armConnectWatchdog(sessionGen, DIRECT_CONNECT_WATCHDOG_MS);
            } else {
                armConnectWatchdog(sessionGen, SCAN_CONNECT_WATCHDOG_MS);
            }
        } catch (SecurityException denied) {
            setStatus("蓝河直连不可用：请允许附近设备权限");
            logEvent("permission_revoked", true);
        }
    }

    private void clearStaleCachedRpaOnDirectFailure() {
        String bound = targetAddress();
        if (!lastConnectedBleAddress.isEmpty()
                && !lastConnectedBleAddress.equalsIgnoreCase(bound)
                && lastConnectedBleAddress.equalsIgnoreCase(currentAttemptAddress)) {
            lastConnectedBleAddress = "";
        }
    }

    private void armConnectWatchdog(int sessionGen, long timeoutMs) {
        cancelConnectWatchdog();
        Runnable watchdog = () -> {
            connectWatchdogTask = null;
            if (!active || connected || generation != sessionGen || gatt == null) return;
            clearStaleCachedRpaOnDirectFailure();
            if (shouldEscalateToActiveRpaScan(connectingViaScanDevice, hasScanPermission())) {
                teardownGatt("direct_connect_watchdog", false);
                logEvent("direct_watchdog_scan", false);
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

    @SuppressLint("MissingPermission")
    private void scheduleServiceRediscovery(int sessionGen, BluetoothGatt client) {
        cancelRediscoverTask();
        Runnable task = () -> {
            rediscoverTask = null;
            if (!active || generation != sessionGen || client != gatt) return;
            try {
                if (!client.discoverServices()) {
                    handleServiceMissingFinal(sessionGen);
                }
            } catch (SecurityException denied) {
                onSessionFailed(sessionGen, "permission_revoked", "蓝河直连不可用：请允许附近设备权限", false);
            }
        };
        rediscoverTask = task;
        main.postDelayed(task, GATT_REFRESH_REDISCOVER_MS);
    }

    private void handleServiceMissingFinal(int sessionGen) {
        if (!active || generation != sessionGen) return;
        consecutiveConnectFailures++;
        requireServiceSignalForPassiveWake = true;
        wakeCooldownUntilMs = SystemClock.elapsedRealtime() + SERVICE_MISSING_COOLDOWN_MS;
        teardownGatt("service_missing", true);
        setStatus("未发现蓝河车控服务：请先在手表打开「腕上车控」（打开后自动连接）");
        logEvent("service_missing", true);
        startWakeScanIfPermitted();
        // Keep periodic GATT probing active alongside passive scan because vivo Health's persistent
        // OS BLE ACL link suppresses BLE peripheral advertising on paired BlueOS watches.
        scheduleAutoRetry(false);
    }

    private BluetoothGattCallback createCallback(int sessionGen) {
        return new BluetoothGattCallback() {
            @SuppressLint("MissingPermission")
            @Override public void onConnectionStateChange(BluetoothGatt client, int status, int newState) {
                main.post(() -> {
                    if (!active || generation != sessionGen || client != gatt) {
                        closeGattQuietly(client);
                        return;
                    }
                    cancelConnectWatchdog();
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        if (!connected) {
                            clearStaleCachedRpaOnDirectFailure();
                            if (shouldEscalateToActiveRpaScan(connectingViaScanDevice, hasScanPermission())) {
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
                        setStatus("蓝河手表已建立链路，正在发现服务…");
                        try {
                            if (!client.discoverServices()) {
                                onSessionFailed(sessionGen, "discover_rejected", "蓝河服务发现启动失败", true);
                            }
                        } catch (SecurityException denied) {
                            onSessionFailed(sessionGen, "permission_revoked", "蓝河直连不可用：请允许附近设备权限", false);
                        }
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        onSessionFailed(sessionGen, "peer_disconnected", "蓝河手表已断开，正在自动重连…", true);
                    }
                });
            }

            @Override public void onServicesDiscovered(BluetoothGatt client, int status) {
                main.post(() -> {
                    if (!active || generation != sessionGen || client != gatt) return;
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        onSessionFailed(sessionGen, "services_status_" + status, "蓝河手表服务读取失败", true);
                        return;
                    }
                    BluetoothGattService service = client.getService(BlueOsBleFrames.SERVICE_UUID);
                    BluetoothGattCharacteristic found = service == null
                            ? null : service.getCharacteristic(BlueOsBleFrames.MAILBOX_UUID);
                    if (found == null) {
                        if (decideMissingServiceAction(gattCacheRefreshed, client)
                                == MissingServiceAction.REFRESH_AND_REDISCOVER) {
                            gattCacheRefreshed = true;
                            setStatus("正在刷新蓝河蓝牙服务缓存…");
                            logEvent("gatt_cache_refresh", false);
                            scheduleServiceRediscovery(sessionGen, client);
                            return;
                        }
                        handleServiceMissingFinal(sessionGen);
                        return;
                    }
                    mailbox = found;
                    connected = true;
                    consecutiveConnectFailures = 0;
                    requireServiceSignalForPassiveWake = false;
                    try {
                        if (client.getDevice() != null && client.getDevice().getAddress() != null) {
                            lastConnectedBleAddress = client.getDevice().getAddress().trim();
                        }
                    } catch (RuntimeException ignored) {
                    }
                    rxAssembler.reset();
                    markTraffic();
                    setStatus("蓝河手表已连接");
                    logEvent("session_ready", false);
                    enqueueAtt(new AttOp(OpKind.WRITE, BlueOsBleFrames.buildPhoneResetFrame(),
                            () -> schedulePoll(40L), reason -> {}));
                });
            }

            @Override public void onCharacteristicRead(BluetoothGatt client,
                                                       BluetoothGattCharacteristic characteristic,
                                                       byte[] value,
                                                       int status) {
                handleReadCallback(sessionGen, client, value, status);
            }

            @SuppressWarnings("deprecation")
            @Override public void onCharacteristicRead(BluetoothGatt client,
                                                       BluetoothGattCharacteristic characteristic,
                                                       int status) {
                if (Build.VERSION.SDK_INT < 33) {
                    byte[] copy = characteristic.getValue();
                    handleReadCallback(sessionGen, client, copy == null ? null : copy.clone(), status);
                }
            }

            @Override public void onCharacteristicWrite(BluetoothGatt client,
                                                        BluetoothGattCharacteristic characteristic,
                                                        int status) {
                main.post(() -> {
                    if (!active || generation != sessionGen || client != gatt) return;
                    AttOp finished = completeInFlight();
                    if (finished == null) return;
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        finished.onError().accept("ble_write_" + status);
                        onSessionFailed(sessionGen, "write_status_" + status, "蓝河手表写入中断，正在自动重连…", true);
                        return;
                    }
                    finished.onComplete().run();
                    drainAttQueue();
                });
            }
        };
    }

    private void handleReadCallback(int sessionGen, BluetoothGatt client, byte[] rawValue, int status) {
        main.post(() -> {
            if (!active || generation != sessionGen || client != gatt) return;
            AttOp finished = completeInFlight();
            if (finished == null) return;
            if (status != BluetoothGatt.GATT_SUCCESS || rawValue == null) {
                finished.onError().accept("ble_read_" + status);
                onSessionFailed(sessionGen, "read_status_" + status, "蓝河手表读取中断，正在自动重连…", true);
                return;
            }
            finished.onComplete().run();
            handleIncomingPacket(sessionGen, rawValue);
            drainAttQueue();
        });
    }

    private void handleIncomingPacket(int sessionGen, byte[] rawValue) {
        BlueOsBleFrames.WatchRxAssembler.Step step = rxAssembler.onReadPacket(rawValue);
        switch (step.status()) {
            case BYE -> {
                consecutiveConnectFailures = 0;
                requireServiceSignalForPassiveWake = true;
                wakeCooldownUntilMs = SystemClock.elapsedRealtime() + WAKE_COOLDOWN_MS;
                teardownGatt("watch_bye", true);
                setStatus("蓝河手表待机中，正在保持自动重连…");
                logEvent("watch_exit", false);
                startWakeScanIfPermitted();
                // Older watch builds (<= 0.2.1) emit BYE on screen-off while keeping SERVICE_UUID
                // registered over an active OS BLE ACL link that suppresses BLE advertisements.
                // Re-probe gently after the watch finishes its BYE grace reset.
                scheduleAutoRetry(true);
            }
            case IDLE -> {
                long now = SystemClock.elapsedRealtime();
                schedulePoll(nextIdlePollDelayMs(now, fastUntilMs, lastTrafficMs));
            }
            case NEED_CHUNK -> {
                markTraffic();
                byte[] cursorFrame = BlueOsBleFrames.buildPhoneCursorFrame(step.msgId(), step.nextCursor());
                enqueueAtt(new AttOp(OpKind.WRITE, cursorFrame, this::enqueueImmediateRead, reason -> {}));
            }
            case COMPLETE -> {
                markTraffic();
                String node = logicalNodeId(targetAddress());
                byte[] doneFrame = BlueOsBleFrames.buildPhoneCursorFrame(step.msgId(), BlueOsBleFrames.CURSOR_DONE);
                byte[] payload = step.payload();
                enqueueAtt(new AttOp(OpKind.WRITE, doneFrame, () -> {
                    if (!active || generation != sessionGen) return;
                    setStatus("已收到手表消息");
                    receiver.onMessage(node, payload);
                    schedulePoll(FAST_POLL_MS);
                }, reason -> {}));
            }
            case CORRUPT -> {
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
        if (inFlight != null || attQueue.isEmpty() || !active || !connected || gatt == null || mailbox == null) return;
        AttOp next = attQueue.pollFirst();
        inFlight = next;
        main.removeCallbacks(attTimeoutTask);
        main.postDelayed(attTimeoutTask, ATT_TIMEOUT_MS);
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
            started = false;
        }
        if (!started) {
            main.removeCallbacks(attTimeoutTask);
            inFlight = null;
            next.onError().accept("att_dispatch_failed");
            onSessionFailed(generation, "att_dispatch_failed", "蓝河蓝牙指令发送失败，正在自动重连…", true);
        }
    }

    private AttOp completeInFlight() {
        main.removeCallbacks(attTimeoutTask);
        AttOp current = inFlight;
        inFlight = null;
        return current;
    }

    private void onAttTimeout() {
        if (!active || inFlight == null) return;
        AttOp timedOut = inFlight;
        inFlight = null;
        timedOut.onError().accept("att_timeout");
        onSessionFailed(generation, "att_timeout", "蓝河手表响应超时，正在自动重连…", true);
    }

    private void onSessionFailed(int sessionGen, String reasonCode, String nextStatus, boolean allowRetry) {
        if (generation != sessionGen) return;
        consecutiveConnectFailures++;
        teardownGatt(reasonCode, true);
        setStatus(nextStatus);
        startWakeScanIfPermitted();
        if (allowRetry && active && hasTarget()) {
            scheduleAutoRetry(false);
        }
    }

    @SuppressLint("MissingPermission")
    private void teardownGatt(String reasonCode, boolean notifyDisconnect) {
        main.removeCallbacks(pollTask);
        main.removeCallbacks(attTimeoutTask);
        cancelConnectWatchdog();
        cancelRediscoverTask();
        generation++;
        boolean wasConnected = connected;
        connected = false;
        gattCacheRefreshed = false;
        connectingViaScanDevice = false;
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
        closeGattQuietly(existing);
        if (wasConnected && notifyDisconnect) {
            String address = targetAddress();
            if (!address.isEmpty()) onDisconnect.accept(logicalNodeId(address));
        }
    }

    @SuppressLint("MissingPermission")
    private static void closeGattQuietly(BluetoothGatt client) {
        if (client == null) return;
        try {
            client.disconnect();
        } catch (RuntimeException ignored) {
        }
        try {
            client.close();
        } catch (RuntimeException ignored) {
        }
    }

    private List<ScanFilter> buildScanFilters(String boundAddress, boolean includeStandbyData) {
        List<ScanFilter> filters = new ArrayList<>(5);
        ParcelUuid serviceUuid = new ParcelUuid(BlueOsBleFrames.SERVICE_UUID);
        filters.add(new ScanFilter.Builder().setServiceUuid(serviceUuid).build());
        filters.add(new ScanFilter.Builder()
                .setServiceData(serviceUuid, BlueOsBleFrames.ADVERTISE_FOREGROUND_DATA.clone())
                .build());
        if (includeStandbyData) {
            filters.add(new ScanFilter.Builder()
                    .setServiceData(serviceUuid, BlueOsBleFrames.ADVERTISE_STANDBY_DATA.clone())
                    .build());
        }
        if (boundAddress != null && !boundAddress.isEmpty()) {
            try {
                filters.add(new ScanFilter.Builder().setDeviceAddress(boundAddress).build());
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (!lastConnectedBleAddress.isEmpty()
                && (boundAddress == null || !lastConnectedBleAddress.equalsIgnoreCase(boundAddress))) {
            try {
                filters.add(new ScanFilter.Builder().setDeviceAddress(lastConnectedBleAddress).build());
            } catch (IllegalArgumentException ignored) {
            }
        }
        return filters;
    }

    private ScanMatchKind evaluateScanResult(ScanResult result) {
        if (result == null || result.getDevice() == null) return ScanMatchKind.NONE;
        String scannedAddress = result.getDevice().getAddress();
        ScanRecord record = result.getScanRecord();
        List<UUID> uuids = null;
        byte[] serviceData = null;
        if (record != null) {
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
        return classifyScanMatch(targetAddress(), scannedAddress, uuids, serviceData);
    }

    @SuppressLint("MissingPermission")
    private void startActiveConnectScan() {
        main.removeCallbacks(autoRetryTask);
        main.removeCallbacks(activeScanTimeoutTask);
        if (!active || !hasTarget() || connected || gatt != null || !hasScanPermission()) return;
        stopBleScan();
        BluetoothAdapter adapter = adapter();
        if (adapter == null || !isAdapterEnabled(adapter)) return;
        BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) return;

        List<ScanFilter> filters = buildScanFilters(targetAddress(), true);
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build();
        ScanCallback callback = new ScanCallback() {
            @Override public void onScanResult(int callbackType, ScanResult result) {
                main.post(() -> {
                    if (!active || connected || gatt != null || !activeConnectScanRunning) return;
                    ScanMatchKind match = evaluateScanResult(result);
                    if (!shouldConnectOnScanMatch(match, true, requireServiceSignalForPassiveWake)) return;
                    consecutiveConnectFailures = 0;
                    connectScannedDevice(result.getDevice());
                });
            }
        };
        try {
            scanner.startScan(filters, settings, callback);
            activeScanner = scanner;
            activeScanCallback = callback;
            activeConnectScanRunning = true;
            wakeScanMode = ScanSettings.SCAN_MODE_LOW_LATENCY;
            setStatus("正在扫描蓝河手表广播（请保持手表腕上车控在前台）");
            main.postDelayed(activeScanTimeoutTask, ACTIVE_SCAN_WINDOW_MS);
        } catch (RuntimeException failed) {
            activeConnectScanRunning = false;
            startWakeScanIfPermitted();
            scheduleAutoRetry(false);
        }
    }

    private void onActiveConnectScanTimeout() {
        if (!active || !activeConnectScanRunning) return;
        stopBleScan();
        if (connected || gatt != null) return;
        consecutiveConnectFailures++;
        setStatus("等待蓝河手表打开腕上车控（打开表端后自动连接）");
        startWakeScanIfPermitted();
        if (hasTarget()) {
            scheduleAutoRetry(false);
        }
    }

    @SuppressLint("MissingPermission")
    private void startWakeScanIfPermitted() {
        if (!active || !hasTarget() || connected || gatt != null || activeScanner != null || !hasScanPermission()) {
            return;
        }
        BluetoothAdapter adapter = adapter();
        if (adapter == null || !isAdapterEnabled(adapter)) return;
        BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) return;
        int scanMode = desiredPassiveScanMode();
        List<ScanFilter> filters = buildScanFilters(targetAddress(), false);
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(scanMode)
                .build();
        ScanCallback callback = new ScanCallback() {
            @Override public void onScanResult(int callbackType, ScanResult result) {
                main.post(() -> {
                    if (!active || connected || gatt != null || activeConnectScanRunning) return;
                    if (SystemClock.elapsedRealtime() < wakeCooldownUntilMs) return;
                    ScanMatchKind match = evaluateScanResult(result);
                    if (!shouldConnectOnScanMatch(match, false, requireServiceSignalForPassiveWake)) return;
                    if (match == ScanMatchKind.BOUND_ADDRESS_ONLY) {
                        requireServiceSignalForPassiveWake = true;
                    }
                    consecutiveConnectFailures = 0;
                    connectScannedDevice(result.getDevice());
                });
            }
        };
        try {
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

    private void markTraffic() {
        long now = SystemClock.elapsedRealtime();
        lastTrafficMs = now;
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
        Log.i(TAG, "BlueOS: " + code);
        diagnostics.log("蓝河手表", code, warning);
    }

    private void setStatus(String next) {
        if (next.equals(status)) return;
        status = next;
        onChange.run();
    }
}
