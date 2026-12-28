package com.otrong.carcontrol.watch;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;

import com.otrong.carcontrol.protocol.WatchFraming;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

final class BluetoothPhoneClient {
    static final UUID SERVICE_UUID = UUID.fromString("9e7c3e5a-4b1d-4d6e-9f2a-8c3b1a7e5d01");
    static final UUID INSECURE_SERVICE_UUID = UUID.fromString("9e7c3e5a-4b1d-4d6e-9f2a-8c3b1a7e5d02");

    interface Listener {
        void onConnected(String deviceName);
        void onMessage(byte[] data);
        void onDisconnected(String reason);
        void onError(String message);
    }

    record PairedDevice(String address, String name, boolean phoneLikely, boolean peripheral) {
        PairedDevice(String address, String name, boolean phoneLikely) {
            this(address, name, phoneLikely, false);
        }
    }

    private final Context context;
    private final Handler main;
    private final Listener listener;

    private volatile boolean active;
    private volatile int generation;
    private volatile int sendGeneration;
    private volatile BluetoothSocket activeSocket;
    private volatile ExecutorService writer;
    private volatile String preferredAddress = "";
    private static final String LAST_PHONE = "lastSuccessfulPhone";
    private volatile String lastSuccessfulAddress;

    BluetoothPhoneClient(Context context, Handler main, Listener listener) {
        this.context = context;
        this.main = main;
        this.listener = listener;
        lastSuccessfulAddress = context.getSharedPreferences("watch_connection", Context.MODE_PRIVATE).getString(LAST_PHONE, "");
    }

    boolean hasPermission() {
        return Build.VERSION.SDK_INT < 31
                || context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                && context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED;
    }

    void setPreferredAddress(String address) {
        preferredAddress = address == null ? "" : address;
    }

    String preferredAddress() {
        return preferredAddress;
    }

    @SuppressLint("MissingPermission")
    List<PairedDevice> bondedDevices() {
        List<PairedDevice> list = new ArrayList<>();
        if (!hasPermission()) return list;
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null) return list;
        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        if (bonded == null) return list;
        for (BluetoothDevice device : bonded) {
            BluetoothClass btClass = device.getBluetoothClass();
            boolean hasBtClass = btClass != null;
            int major = hasBtClass ? btClass.getMajorDeviceClass() : 0;
            String rawName = device.getName();
            String displayName = rawName == null || rawName.isEmpty() ? device.getAddress() : rawName;
            boolean phone = PhoneCandidates.isPhoneLikely(major, hasBtClass, rawName);
            boolean peripheral = PhoneCandidates.isPeripheralMajor(major, hasBtClass);
            list.add(new PairedDevice(device.getAddress(), displayName, phone, peripheral));
        }
        return orderedDevices(list, "", false);
    }

    private List<PairedDevice> orderedDevices(List<PairedDevice> list, String manual, boolean forConnect) {
        List<PhoneCandidates.Device> paired = new ArrayList<>(list.size());
        for (PairedDevice d : list) {
            paired.add(new PhoneCandidates.Device(d.address(), d.name(), d.phoneLikely(), d.peripheral()));
        }
        List<PhoneCandidates.Device> ordered = forConnect
                ? PhoneCandidates.connectOrder(paired, manual, lastSuccessfulAddress)
                : PhoneCandidates.order(paired, manual, lastSuccessfulAddress);
        list.clear();
        for (PhoneCandidates.Device d : ordered) {
            list.add(new PairedDevice(d.address(), d.name(), d.phoneLikely(), d.peripheral()));
        }
        return list;
    }

    boolean isConnected() {
        BluetoothSocket socket = activeSocket;
        return active && writer != null && socket != null && socket.isConnected();
    }

    String connectedPeerAddress() {
        BluetoothSocket socket = activeSocket;
        if (active && socket != null && socket.isConnected() && socket.getRemoteDevice() != null) {
            return socket.getRemoteDevice().getAddress();
        }
        return lastSuccessfulAddress == null ? "" : lastSuccessfulAddress;
    }

    void connect() {
        if (active) return;
        if (!hasPermission()) {
            listener.onError("请在手表设置中允许附近设备权限");
            return;
        }
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            listener.onError("请先开启手表蓝牙");
            return;
        }
        active = true;
        int requestGeneration = ++generation;
        Thread connectThread = new Thread(() -> connectAndRead(adapter, requestGeneration), "WatchPhoneConnect");
        connectThread.setDaemon(true);
        connectThread.start();
    }

    void disconnect(String reason) {
        active = false;
        generation++;
        closeSession();
        if (reason != null && !reason.isEmpty()) {
            listener.onDisconnected(reason);
        }
    }

    void cancelQueuedRequests() { sendGeneration++; }

    void send(String text, Runnable onFail, BooleanSupplier allowed) {
        int requestGeneration = generation;
        int requestSendGeneration = sendGeneration;
        ExecutorService currentWriter = writer;
        BluetoothSocket socket = activeSocket;
        if (!active || socket == null || currentWriter == null) {
            main.post(onFail);
            return;
        }
        try {
            currentWriter.execute(() -> {
                if (!active || generation != requestGeneration || !WatchRecovery.canSend(allowed.getAsBoolean(), requestSendGeneration, sendGeneration)) return;
                try {
                    OutputStream out = socket.getOutputStream();
                    WatchFraming.writeFrame(out, text);
                } catch (IOException | SecurityException failed) {
                    main.post(() -> {
                        if (active && generation == requestGeneration) {
                            disconnect("蓝牙连接已断开");
                            onFail.run();
                        }
                    });
                }
            });
        } catch (RuntimeException rejected) {
            main.post(onFail);
        }
    }

    @SuppressLint("MissingPermission")
    private void connectAndRead(BluetoothAdapter adapter, int requestGeneration) {
        List<PairedDevice> rawBonded;
        try {
            rawBonded = bondedDevices();
        } catch (SecurityException revoked) {
            rawBonded = List.of();
        }
        if (rawBonded.isEmpty()) {
            main.post(() -> {
                if (active && generation == requestGeneration) {
                    active = false;
                    listener.onError("请先与手机完成蓝牙配对");
                }
            });
            return;
        }
        List<PairedDevice> candidates = orderedDevices(new ArrayList<>(rawBonded), preferredAddress, true);
        if (candidates.isEmpty()) {
            reportDisconnected(requestGeneration, "指定的手机未在手表已配对列表中，请在设置中重新选择");
            return;
        }
        BluetoothSocket connected = null;
        String connectedName = "";
        for (PairedDevice candidate : candidates) {
            if (!active || generation != requestGeneration) return;
            BluetoothDevice device;
            try {
                device = adapter.getRemoteDevice(candidate.address());
            } catch (IllegalArgumentException invalidAddress) {
                continue;
            }
            connected = tryConnectSocket(adapter, device, SERVICE_UUID, true, requestGeneration);
            if (connected == null && active && generation == requestGeneration) {
                connected = tryConnectSocket(adapter, device, INSECURE_SERVICE_UUID, false, requestGeneration);
            }
            if (connected != null) {
                connectedName = candidate.name();
                lastSuccessfulAddress = candidate.address();
                context.getSharedPreferences("watch_connection", Context.MODE_PRIVATE).edit()
                        .putString(LAST_PHONE, lastSuccessfulAddress).apply();
                break;
            }
        }
        if (connected == null) {
            reportDisconnected(requestGeneration, "请检查手机端「口袋车控」通信服务");
            return;
        }
        synchronized (this) {
            if (!active || generation != requestGeneration) {
                closeQuietly(connected);
                return;
            }
            writer = Executors.newSingleThreadExecutor();
        }
        String finalName = connectedName;
        main.post(() -> {
            if (active && generation == requestGeneration) {
                listener.onConnected(finalName);
            }
        });
        try {
            InputStream input = new BufferedInputStream(connected.getInputStream());
            while (active && generation == requestGeneration) {
                byte[] frame = WatchFraming.readFrame(input);
                if (frame == null) break;
                main.post(() -> {
                    if (active && generation == requestGeneration) {
                        listener.onMessage(frame);
                    }
                });
            }
        } catch (IOException | SecurityException ignored) {
        } finally {
            reportDisconnected(requestGeneration, "手机连接已断开");
        }
    }

    @SuppressLint("MissingPermission")
    private BluetoothSocket tryConnectSocket(BluetoothAdapter adapter, BluetoothDevice device,
                                             UUID uuid, boolean secure, int requestGeneration) {
        BluetoothSocket socket = null;
        try {
            socket = secure
                    ? device.createRfcommSocketToServiceRecord(uuid)
                    : device.createInsecureRfcommSocketToServiceRecord(uuid);
            synchronized (this) {
                if (!active || generation != requestGeneration) {
                    closeQuietly(socket);
                    return null;
                }
                activeSocket = socket;
            }
            adapter.cancelDiscovery();
            socket.connect();
            return socket;
        } catch (IOException | SecurityException failed) {
            closeQuietly(socket);
            return null;
        }
    }

    private void reportDisconnected(int requestGeneration, String reason) {
        main.post(() -> {
            if (active && generation == requestGeneration) disconnect(reason);
        });
    }

    private synchronized void closeSession() {
        closeQuietly(activeSocket);
        activeSocket = null;
        if (writer != null) {
            writer.shutdownNow();
            writer = null;
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (IOException ignored) {
        }
    }
}
