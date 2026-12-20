package com.otrong.carcontrol.phone;

import android.Manifest;
import android.annotation.SuppressLint;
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
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Android BLE GATT Central transport for vivo / iQOO BlueOS watches.
 *
 * <p>Stays completely dormant unless a target BlueOS watch address is bound by the user, and
 * releases the GATT link immediately when the watch page exits ({@code 0xBF} BYE) or idles out so
 * BlueOS 3.0 firmware never stalls on a long-lived idle BLE connection.
 */
final class BlueOsWatchLink implements WearTransport {
    static final String NODE_PREFIX = "blueos:";
    static final String PREF_ADDRESS = "blueOsWatchAddress";
    static final String PREF_NAME = "blueOsWatchName";

    private static final String TAG = "BlueOsWatchLink";
    private static final long ATT_TIMEOUT_MS = 4_000L;
    private static final long FAST_POLL_MS = 140L;
    private static final long IDLE_POLL_MS = 1_100L;
    private static final long FAST_WINDOW_MS = 4_500L;
    private static final long SESSION_IDLE_RELEASE_MS = 90_000L;
    private static final long WAKE_COOLDOWN_MS = 6_000L;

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

    private boolean active;
    private int generation;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic mailbox;
    private AttOp inFlight;
    private boolean connected;
    private int nextReplyMsgId = 1;
    private long fastUntilMs;
    private long lastTrafficMs;
    private long wakeCooldownUntilMs;
    private int consecutiveConnectFailures;
    private boolean awaitingManualReconnect;
    private BluetoothLeScanner activeScanner;
    private ScanCallback wakeScanCallback;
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
        awaitingManualReconnect = false;
        consecutiveConnectFailures = 0;
        if (active) {
            teardownGatt("rebind", true);
            if (!cleanedAddress.isEmpty()) connectTarget();
            else {
                stopWakeScan();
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
        awaitingManualReconnect = false;
        consecutiveConnectFailures = 0;
        wakeCooldownUntilMs = 0L;
        if (!active) return;
        stopWakeScan();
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
        awaitingManualReconnect = false;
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
        stopWakeScan();
        main.removeCallbacks(autoRetryTask);
        teardownGatt("service_stop", true);
        setStatus("");
    }

    @Override public void send(String node, String text, Consumer<String> onFailure) {
        String expectedNode = NODE_PREFIX + targetAddress();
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

    @SuppressLint("MissingPermission")
    private void connectTarget() {
        main.removeCallbacks(autoRetryTask);
        if (!active || !hasTarget()) return;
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
        BluetoothDevice device;
        try {
            device = adapter.getRemoteDevice(targetAddress());
        } catch (IllegalArgumentException badAddress) {
            setStatus("蓝河手表地址无效，请重新绑定");
            return;
        }
        stopWakeScan();
        teardownGatt("reconnect_prepare", false);
        int sessionGen = ++generation;
        setStatus("正在连接蓝河手表（请保持手表腕上车控在前台）");
        try {
            gatt = device.connectGatt(context, false, createCallback(sessionGen), BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) {
                onSessionFailed(sessionGen, "gatt_null", "蓝河蓝牙连接建立失败", true);
            }
        } catch (SecurityException denied) {
            setStatus("蓝河直连不可用：请允许附近设备权限");
            logEvent("permission_revoked", true);
        }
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
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        onSessionFailed(sessionGen, "conn_status_" + status,
                                "等待蓝河手表打开腕上车控", consecutiveConnectFailures < 3);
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
                        onSessionFailed(sessionGen, "peer_disconnected", "蓝河手表已断开（打开表端后自动或手动重连）", true);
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
                        // Do NOT auto-hammer discoverServices when the watch app is not open.
                        awaitingManualReconnect = true;
                        teardownGatt("service_missing", true);
                        setStatus("未发现蓝河车控服务：请先在手表打开「腕上车控」再点重连（若已打开仍未发现，请在系统蓝牙取消并重新配对手表）");
                        logEvent("service_missing", true);
                        startWakeScanIfPermitted();
                        return;
                    }
                    mailbox = found;
                    connected = true;
                    consecutiveConnectFailures = 0;
                    awaitingManualReconnect = false;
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
                        onSessionFailed(sessionGen, "write_status_" + status, "蓝河手表写入中断，正在等待重连", true);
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
                onSessionFailed(sessionGen, "read_status_" + status, "蓝河手表读取中断，正在等待重连", true);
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
                wakeCooldownUntilMs = SystemClock.elapsedRealtime() + WAKE_COOLDOWN_MS;
                teardownGatt("watch_bye", true);
                setStatus("蓝河手表已退出应用（抬腕打开后自动或点重连）");
                logEvent("watch_exit", false);
                startWakeScanIfPermitted();
            }
            case IDLE -> {
                long now = SystemClock.elapsedRealtime();
                if (now - lastTrafficMs >= SESSION_IDLE_RELEASE_MS) {
                    wakeCooldownUntilMs = now + WAKE_COOLDOWN_MS;
                    teardownGatt("idle_release", true);
                    setStatus("蓝河手表空闲省电断开（打开表端后自动或点重连）");
                    startWakeScanIfPermitted();
                    return;
                }
                schedulePoll(now < fastUntilMs ? FAST_POLL_MS : IDLE_POLL_MS);
            }
            case NEED_CHUNK -> {
                markTraffic();
                byte[] cursorFrame = BlueOsBleFrames.buildPhoneCursorFrame(step.msgId(), step.nextCursor());
                enqueueAtt(new AttOp(OpKind.WRITE, cursorFrame, this::enqueueImmediateRead, reason -> {}));
            }
            case COMPLETE -> {
                markTraffic();
                String node = NODE_PREFIX + targetAddress();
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
            onSessionFailed(generation, "att_dispatch_failed", "蓝河蓝牙指令发送失败，等待重连", true);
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
        onSessionFailed(generation, "att_timeout", "蓝河手表响应超时，已释放连接", true);
    }

    private void onSessionFailed(int sessionGen, String reasonCode, String nextStatus, boolean allowRetry) {
        if (generation != sessionGen) return;
        consecutiveConnectFailures++;
        teardownGatt(reasonCode, true);
        setStatus(nextStatus);
        startWakeScanIfPermitted();
        if (allowRetry && !awaitingManualReconnect && active && hasTarget() && consecutiveConnectFailures <= 4) {
            long backoffMs = Math.min(24_000L, 2_500L * (1L << Math.min(3, consecutiveConnectFailures - 1)));
            main.removeCallbacks(autoRetryTask);
            main.postDelayed(autoRetryTask, backoffMs);
        }
    }

    @SuppressLint("MissingPermission")
    private void teardownGatt(String reasonCode, boolean notifyDisconnect) {
        main.removeCallbacks(pollTask);
        main.removeCallbacks(attTimeoutTask);
        generation++;
        boolean wasConnected = connected;
        connected = false;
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
            if (!address.isEmpty()) onDisconnect.accept(NODE_PREFIX + address);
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

    @SuppressLint("MissingPermission")
    private void startWakeScanIfPermitted() {
        if (!active || !hasTarget() || activeScanner != null || !hasScanPermission()) return;
        BluetoothAdapter adapter = adapter();
        if (adapter == null || !isAdapterEnabled(adapter)) return;
        BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) return;
        String boundAddress = targetAddress();
        ScanFilter filter;
        try {
            filter = new ScanFilter.Builder().setDeviceAddress(boundAddress).build();
        } catch (IllegalArgumentException invalid) {
            return;
        }
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
                .build();
        ScanCallback callback = new ScanCallback() {
            @Override public void onScanResult(int callbackType, ScanResult result) {
                main.post(() -> {
                    if (!active || connected || gatt != null) return;
                    if (SystemClock.elapsedRealtime() < wakeCooldownUntilMs) return;
                    awaitingManualReconnect = false;
                    consecutiveConnectFailures = 0;
                    connectTarget();
                });
            }
        };
        try {
            scanner.startScan(List.of(filter), settings, callback);
            activeScanner = scanner;
            wakeScanCallback = callback;
        } catch (RuntimeException ignored) {
        }
    }

    @SuppressLint("MissingPermission")
    private void stopWakeScan() {
        BluetoothLeScanner scanner = activeScanner;
        ScanCallback callback = wakeScanCallback;
        activeScanner = null;
        wakeScanCallback = null;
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
