package com.otrong.carcontrol.phone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import com.otrong.carcontrol.protocol.WatchFraming;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

final class BluetoothWatchLink implements WearTransport {
    static final String NODE_PREFIX = "bt:";
    static final String SERVICE_NAME = "GalaxyWatchControl";
    static final String COMPAT_SERVICE_NAME = "GalaxyWatchControlCompat";
    static final UUID SERVICE_UUID = UUID.fromString("9e7c3e5a-4b1d-4d6e-9f2a-8c3b1a7e5d01");
    /**
     * Secondary RFCOMM record for dual-mode watches (e.g. Wear OS / HyperOS watches paired via
     * BLE in Mi Fitness) where encrypted BR/EDR link-key upgrade fails on some phone stacks.
     * System bond state (BOND_BONDED) is still strictly enforced before accepting any session.
     */
    static final UUID INSECURE_SERVICE_UUID = UUID.fromString("9e7c3e5a-4b1d-4d6e-9f2a-8c3b1a7e5d02");
    private static final String TAG = "BluetoothWatchLink";

    private final Context context;
    private final Handler main;
    private final Receiver receiver;
    private final Consumer<String> onDisconnect;
    private final Runnable onChange;
    private final DiagnosticSink diagnostics;
    private final Runnable healthCheck = this::checkHealth;
    private final Map<String, ClientSession> sessions = new HashMap<>();
    private final Object bluetoothState = new Object();
    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context ignored, Intent intent) {
            String action = intent == null ? "" : intent.getAction();
            if (Intent.ACTION_USER_PRESENT.equals(action)
                    && secureListenerStable && compatListenerStable
                    && serverSocket != null && compatServerSocket != null
                    && acceptThread != null && acceptThread.isAlive()
                    && compatAcceptThread != null && compatAcceptThread.isAlive()) {
                return;
            }
            int adapterState = intent == null
                    ? BluetoothAdapter.ERROR
                    : intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
            long nowElapsed = SystemClock.elapsedRealtime();
            boolean shouldWake = true;
            synchronized (bluetoothState) {
                if (SppRecovery.shouldResetBackoffOnBroadcast(action, adapterState)) {
                    secureConsecutiveFailures = 0;
                    compatConsecutiveFailures = 0;
                    bluetoothState.notifyAll();
                } else if (Intent.ACTION_USER_PRESENT.equals(action)) {
                    int maxFailures = Math.max(secureConsecutiveFailures, compatConsecutiveFailures);
                    if (SppRecovery.shouldWakeBackoffOnUserPresent(
                            nowElapsed, lastUserPresentWakeElapsedMs, maxFailures)) {
                        lastUserPresentWakeElapsedMs = nowElapsed;
                        bluetoothState.notifyAll();
                    } else {
                        shouldWake = false;
                    }
                } else {
                    bluetoothState.notifyAll();
                }
            }
            if (active && shouldWake) {
                main.removeCallbacks(healthCheck);
                main.post(healthCheck);
            }
        }
    };

    private volatile boolean active;
    private volatile int generation;
    private volatile BluetoothServerSocket serverSocket;
    private volatile BluetoothServerSocket compatServerSocket;
    private volatile boolean secureListenerStable;
    private volatile boolean compatListenerStable;
    private int secureConsecutiveFailures;
    private int compatConsecutiveFailures;
    private long lastUserPresentWakeElapsedMs;
    private Thread acceptThread;
    private Thread compatAcceptThread;
    private String status = "";

    BluetoothWatchLink(Context context, Handler main, Receiver receiver,
                       Consumer<String> onDisconnect, Runnable onChange, DiagnosticSink diagnostics) {
        this.context = context;
        this.main = main;
        this.receiver = receiver;
        this.onDisconnect = onDisconnect;
        this.onChange = onChange;
        this.diagnostics = diagnostics;
    }

    @Override public String status() {
        return status;
    }

    boolean isConnected() {
        return !sessions.isEmpty();
    }

    @Override public List<String> connectedDevices() {
        List<String> devices = new ArrayList<>(sessions.size());
        for (ClientSession session : sessions.values()) devices.add(session.deviceLabel);
        devices.sort(String::compareTo);
        return devices;
    }

    @SuppressLint("MissingPermission")
    @Override public Availability probe() {
        if (!hasBluetoothPermission()) return Availability.MISSING_PERMISSION;
        BluetoothAdapter adapter = adapter();
        if (adapter == null) return Availability.MISSING_DEPENDENCY;
        try {
            return adapter.isEnabled() ? Availability.READY : Availability.UNAVAILABLE;
        } catch (SecurityException denied) {
            return Availability.MISSING_PERMISSION;
        }
    }

    private BluetoothAdapter adapter() {
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        return manager == null ? null : manager.getAdapter();
    }

    @Override public void connect() {
        if (active) return;
        BluetoothAdapter adapter = adapter();
        IntentFilter filter = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(stateReceiver, filter, Context.RECEIVER_EXPORTED);
        else context.registerReceiver(stateReceiver, filter);
        synchronized (bluetoothState) {
            secureConsecutiveFailures = 0;
            compatConsecutiveFailures = 0;
            lastUserPresentWakeElapsedMs = 0L;
        }
        secureListenerStable = false;
        compatListenerStable = false;
        active = true;
        int currentGeneration = ++generation;
        startListeners(adapter, currentGeneration);
        checkHealth();
    }

    private void startListeners(BluetoothAdapter adapter, int currentGeneration) {
        if (acceptThread == null || !acceptThread.isAlive()) {
            acceptThread = new Thread(() -> acceptLoop(adapter, currentGeneration, true), "GalaxyWatchAccept");
            acceptThread.setDaemon(true);
            acceptThread.start();
        }
        if (compatAcceptThread == null || !compatAcceptThread.isAlive()) {
            compatAcceptThread = new Thread(() -> acceptLoop(adapter, currentGeneration, false), "GalaxyWatchAcceptCompat");
            compatAcceptThread.setDaemon(true);
            compatAcceptThread.start();
        }
    }

    private void checkHealth() {
        main.removeCallbacks(healthCheck);
        if (!active) return;
        Availability availability = probe();
        boolean secureAlive = acceptThread != null && acceptThread.isAlive();
        boolean compatAlive = compatAcceptThread != null && compatAcceptThread.isAlive();
        SppRecovery.Decision decision = SppRecovery.decide(active,
                availability != Availability.MISSING_PERMISSION, availability == Availability.READY,
                secureAlive, compatAlive);
        if (decision == SppRecovery.Decision.WAIT_PERMISSION || decision == SppRecovery.Decision.WAIT_BLUETOOTH) {
            closeQuietly(serverSocket);
            closeQuietly(compatServerSocket);
            listenerUnavailable(generation, decision == SppRecovery.Decision.WAIT_PERMISSION
                    ? "请允许附近设备权限" : "请开启手机蓝牙", decision == SppRecovery.Decision.WAIT_PERMISSION
                    ? "permission_revoked" : "bluetooth_unavailable");
        } else if (decision == SppRecovery.Decision.RESTART) {
            int maxFailures;
            int streak;
            synchronized (bluetoothState) {
                maxFailures = Math.max(secureConsecutiveFailures, compatConsecutiveFailures);
                streak = SppRecovery.combinedDualListenerFailureStreak(
                        secureConsecutiveFailures, compatConsecutiveFailures, false);
            }
            if (!secureAlive && !compatAlive) {
                listenerUnavailable(generation,
                        streak > 0 ? SppRecovery.listenerFailedReason(streak) : "监听线程退出，正在恢复",
                        SppRecovery.listenerFailedDiagnosticCode(Math.max(1, streak)));
            }
            startListeners(adapter(), generation);
            main.postDelayed(healthCheck, Math.max(3_000L, SppRecovery.listenerRetryDelayMs(maxFailures)));
        }
    }

    private void listenerUnavailable(int requestGeneration, String reason, String code) {
        main.post(() -> {
            if (!active || generation != requestGeneration) return;
            String value = "蓝牙直连不可用：" + reason;
            if (!value.equals(status)) logReason(code);
            for (ClientSession session : new ArrayList<>(sessions.values())) {
                session.close();
                sessions.remove(session.node);
                onDisconnect.accept(session.node);
            }
            setStatus(value);
        });
    }

    private void logReason(String code) {
        // Fixed codes only: no node, address, device name or platform exception text.
        Log.i(TAG, "SPP: " + code);
        diagnostics.log("蓝牙直连", code, !"service_stop".equals(code));
    }

    @Override public void close() {
        if (!active) return;
        logReason("service_stop");
        active = false;
        secureListenerStable = false;
        compatListenerStable = false;
        main.removeCallbacks(healthCheck);
        generation++;
        synchronized (bluetoothState) {
            secureConsecutiveFailures = 0;
            compatConsecutiveFailures = 0;
            bluetoothState.notifyAll();
        }
        context.unregisterReceiver(stateReceiver);
        closeQuietly(serverSocket);
        closeQuietly(compatServerSocket);
        serverSocket = null;
        compatServerSocket = null;
        if (acceptThread != null) {
            acceptThread.interrupt();
            acceptThread = null;
        }
        if (compatAcceptThread != null) {
            compatAcceptThread.interrupt();
            compatAcceptThread = null;
        }
        for (ClientSession session : sessions.values()) {
            session.close();
            onDisconnect.accept(session.node);
        }
        sessions.clear();
        setStatus("");
    }

    @Override public void send(String node, String text, Consumer<String> onFailure) {
        ClientSession session = sessions.get(node);
        if (!active || session == null) {
            onFailure.accept("not_connected");
            return;
        }
        session.send(text, onFailure);
    }

    private boolean hasBluetoothPermission() {
        return Build.VERSION.SDK_INT < 31
                || context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressLint("MissingPermission")
    private void acceptLoop(BluetoothAdapter adapter, int requestGeneration, boolean secure) {
        try {
            acceptLoopInner(adapter, requestGeneration, secure);
        } finally {
            if (active && generation == requestGeneration) {
                int maxFailures;
                synchronized (bluetoothState) {
                    maxFailures = Math.max(secureConsecutiveFailures, compatConsecutiveFailures);
                }
                main.postDelayed(healthCheck, Math.max(3_000L, SppRecovery.listenerRetryDelayMs(maxFailures)));
            }
        }
    }

    @SuppressLint("MissingPermission")
    private void acceptLoopInner(BluetoothAdapter adapter, int requestGeneration, boolean secure) {
        while (active && generation == requestGeneration) {
            BluetoothServerSocket listener = null;
            try {
                if (!awaitBluetooth(adapter, requestGeneration)) return;
                listener = secure
                        ? adapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID)
                        : adapter.listenUsingInsecureRfcommWithServiceRecord(COMPAT_SERVICE_NAME, INSECURE_SERVICE_UUID);
                if (secure) {
                    serverSocket = listener;
                    secureListenerStable = false;
                } else {
                    compatServerSocket = listener;
                    compatListenerStable = false;
                }
                final BluetoothServerSocket boundListener = listener;
                int priorFailures;
                synchronized (bluetoothState) {
                    priorFailures = secure ? secureConsecutiveFailures : compatConsecutiveFailures;
                }
                if (priorFailures == 0) {
                    if (secure) secureListenerStable = true;
                    else compatListenerStable = true;
                    main.post(() -> {
                        if (!active || generation != requestGeneration) return;
                        boolean stillBound = secure ? serverSocket == boundListener : compatServerSocket == boundListener;
                        if (stillBound && sessions.isEmpty()) {
                            setStatus("等待手表连接（蓝牙直连）");
                        }
                    });
                } else {
                    // Wait until accept() remains open past the immediate rejection window on HarmonyOS / custom ROMs
                    // so rapid listen()->accept()->IOException cycles do not flip status or spam listener_failed logs.
                    main.postDelayed(() -> {
                        if (!active || generation != requestGeneration) return;
                        boolean stillBound = secure ? serverSocket == boundListener : compatServerSocket == boundListener;
                        if (!stillBound) return;
                        markListenerHealthy(secure);
                        if (sessions.isEmpty()) {
                            setStatus("等待手表连接（蓝牙直连）");
                        }
                    }, SppRecovery.LISTENER_STABLE_WINDOW_MS);
                }
                while (active && generation == requestGeneration) {
                    BluetoothSocket socket = listener.accept();
                    markListenerHealthy(secure);
                    try {
                        handleAcceptedSocket(socket, requestGeneration);
                    } catch (SecurityException denied) {
                        closeQuietly(socket);
                        throw denied;
                    }
                }
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                return;
            } catch (SecurityException denied) {
                if (active && generation == requestGeneration) {
                    int channelFailures;
                    int streak;
                    synchronized (bluetoothState) {
                        if (secure) channelFailures = ++secureConsecutiveFailures;
                        else channelFailures = ++compatConsecutiveFailures;
                        streak = recordDualStreakLocked();
                    }
                    listenerUnavailable(requestGeneration,
                            SppRecovery.permissionRevokedReason(streak),
                            "permission_revoked");
                    if (!awaitRetryBackoff(requestGeneration, SppRecovery.listenerRetryDelayMs(channelFailures))) {
                        return;
                    }
                }
            } catch (IOException io) {
                if (active && generation == requestGeneration) {
                    if (secure) secureListenerStable = false;
                    else compatListenerStable = false;
                    int channelFailures;
                    int streak;
                    synchronized (bluetoothState) {
                        if (secure) channelFailures = ++secureConsecutiveFailures;
                        else channelFailures = ++compatConsecutiveFailures;
                        streak = recordDualStreakLocked();
                    }
                    boolean otherHealthy = secure
                            ? (compatServerSocket != null && compatListenerStable)
                            : (serverSocket != null && secureListenerStable);
                    if (!otherHealthy) {
                        listenerUnavailable(requestGeneration,
                                SppRecovery.listenerFailedReason(streak),
                                SppRecovery.listenerFailedDiagnosticCode(streak));
                    }
                    if (!awaitRetryBackoff(requestGeneration, SppRecovery.listenerRetryDelayMs(channelFailures))) {
                        return;
                    }
                }
            } finally {
                closeQuietly(listener);
                if (secure && serverSocket == listener) {
                    serverSocket = null;
                    secureListenerStable = false;
                }
                if (!secure && compatServerSocket == listener) {
                    compatServerSocket = null;
                    compatListenerStable = false;
                }
            }
        }
    }

    private void markListenerHealthy(boolean secure) {
        if (secure) secureListenerStable = true;
        else compatListenerStable = true;
        synchronized (bluetoothState) {
            if (secure) secureConsecutiveFailures = 0;
            else compatConsecutiveFailures = 0;
        }
    }

    private int recordDualStreakLocked() {
        boolean bothThreadsActive = acceptThread != null && acceptThread.isAlive()
                && compatAcceptThread != null && compatAcceptThread.isAlive();
        return Math.max(1, SppRecovery.combinedDualListenerFailureStreak(
                secureConsecutiveFailures, compatConsecutiveFailures, bothThreadsActive));
    }

    private boolean awaitRetryBackoff(int requestGeneration, long delayMs) {
        if (delayMs <= 0L) return active && generation == requestGeneration;
        synchronized (bluetoothState) {
            if (!active || generation != requestGeneration) return false;
            try {
                bluetoothState.wait(delayMs);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                return false;
            }
            return active && generation == requestGeneration;
        }
    }

    @SuppressLint("MissingPermission")
    private boolean awaitBluetooth(BluetoothAdapter adapter, int requestGeneration) throws InterruptedException {
        synchronized (bluetoothState) {
            while (active && generation == requestGeneration) {
                boolean permission = hasBluetoothPermission();
                if (permission && adapter != null && adapter.isEnabled()) return true;
                listenerUnavailable(requestGeneration, permission ? "请开启手机蓝牙" : "请允许附近设备权限",
                        permission ? "bluetooth_unavailable" : "permission_revoked");
                bluetoothState.wait();
            }
        }
        return false;
    }

    @SuppressLint("MissingPermission")
    private void handleAcceptedSocket(BluetoothSocket socket, int requestGeneration) {
        if (!active || generation != requestGeneration) {
            closeQuietly(socket);
            return;
        }
        BluetoothDevice remote = socket.getRemoteDevice();
        if (remote == null || remote.getBondState() != BluetoothDevice.BOND_BONDED) {
            Log.w(TAG, "Rejected unbonded Bluetooth watch connection");
            closeQuietly(socket);
            main.post(() -> {
                if (!active || generation != requestGeneration) return;
                String notice = "蓝牙直连受阻：请先在手机系统蓝牙中完成手表配对";
                if (!notice.equals(status)) logReason("unbonded_rejected");
                if (sessions.isEmpty()) setStatus(notice);
            });
            return;
        }
        String address = remote.getAddress();
        String node = NODE_PREFIX + address;
        String name = "";
        try {
            name = remote.getName();
        } catch (SecurityException ignored) {
            // The Bluetooth name is optional metadata for an accepted connection.
        }
        String label = (name == null || name.trim().isEmpty()
                ? "手表 (" + address.substring(Math.max(0, address.length() - 5)) + ")" : name.trim()) + " · 蓝牙直连";
        main.post(() -> {
            if (!active || generation != requestGeneration) {
                closeQuietly(socket);
                return;
            }
            ClientSession session = new ClientSession(node, label, socket, requestGeneration);
            ClientSession previous = sessions.put(node, session);
            if (previous != null) {
                previous.close();
                onDisconnect.accept(node);
            }
            setStatus("手表已连接（蓝牙直连）");
            session.start();
        });
    }

    private void removeSession(String node, ClientSession session, int requestGeneration) {
        main.post(() -> {
            if (generation != requestGeneration || !sessions.remove(node, session)) return;
            onDisconnect.accept(node);
            setStatus(sessions.isEmpty() ? "等待手表重连（蓝牙直连）" : "手表已连接（蓝牙直连）");
        });
    }

    private void setStatus(String value) {
        if (value.equals(status)) return;
        status = value;
        onChange.run();
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (IOException ignored) {
        }
    }

    private final class ClientSession {
        private final String node;
        private final String deviceLabel;
        private final BluetoothSocket socket;
        private final int requestGeneration;
        private final ExecutorService writer = Executors.newSingleThreadExecutor();
        private volatile boolean closed;

        ClientSession(String node, String deviceLabel, BluetoothSocket socket, int requestGeneration) {
            this.node = node;
            this.deviceLabel = deviceLabel;
            this.socket = socket;
            this.requestGeneration = requestGeneration;
        }

        void start() {
            Thread reader = new Thread(this::readLoop, "GalaxyWatchRead");
            reader.setDaemon(true);
            reader.start();
        }

        void send(String text, Consumer<String> onFailure) {
            if (closed) {
                onFailure.accept("not_connected");
                return;
            }
            try {
                writer.execute(() -> {
                    if (closed) {
                        main.post(() -> onFailure.accept("not_connected"));
                        return;
                    }
                    try {
                        OutputStream output = socket.getOutputStream();
                        WatchFraming.writeFrame(output, text);
                    } catch (IOException | SecurityException failed) {
                        closeWithReason("write_failed");
                        removeSession(node, this, requestGeneration);
                        main.post(() -> onFailure.accept("bt_write_failed"));
                    }
                });
            } catch (RuntimeException rejected) {
                onFailure.accept("bt_queue_closed");
            }
        }

        private void readLoop() {
            String reason = "peer_closed";
            try {
                InputStream input = new BufferedInputStream(socket.getInputStream());
                while (!closed && active && generation == requestGeneration) {
                    byte[] frame = WatchFraming.readFrame(input);
                    if (frame == null) break;
                    main.post(() -> {
                        if (!active || generation != requestGeneration || closed || sessions.get(node) != this) return;
                        setStatus("已收到手表消息");
                        receiver.onMessage(node, frame);
                    });
                }
            } catch (IOException | SecurityException ignored) {
                reason = "read_failed";
            } finally {
                closeWithReason(reason);
                removeSession(node, this, requestGeneration);
            }
        }

        synchronized void closeWithReason(String reason) {
            if (closed) return;
            main.post(() -> logReason(reason));
            close();
        }

        synchronized void close() {
            if (closed) return;
            closed = true;
            closeQuietly(socket);
            writer.shutdownNow();
        }
    }
}
