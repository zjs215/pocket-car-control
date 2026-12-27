package com.otrong.carcontrol.phone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHeadset;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Tracks an optional associated Car Infotainment/Audio Classic/Dual-Mode Bluetooth device
 * to suppress false in-cabin locking while connected and assist departure locking on
 * {@code ACTION_ACL_DISCONNECTED} when BLE beacons stop advertising.
 */
final class GenericKeyCarAudioMonitor {
    static final long DEPARTURE_DELAY_MS = 10_000L;
    static final long DEPARTURE_WINDOW_MS = 30_000L;
    static final long BLE_NEAR_FRESH_MS = 8_000L;
    static final long STABLE_IN_CABIN_CONNECTED_MS = 5_000L;
    static final long MIN_STANDALONE_DEPARTURE_CONNECTED_MS = 15_000L;

    enum DepartureDecision {
        NONE,
        WAIT_FOR_GRACE,
        HANDOFF_TO_BLE_NEAR,
        TRIGGER_DEPARTURE_LOCK
    }

    record BondedCandidate(String address, String name, boolean connected, boolean likelyCarAudio, int deviceType) {
        String displayLabel() {
            String title = (name == null || name.isBlank()) ? "已配对蓝牙设备" : name.trim();
            String tail = address.length() >= 5 ? address.substring(address.length() - 5) : address;
            StringBuilder tags = new StringBuilder();
            if (connected) tags.append("已连接 · ");
            if (likelyCarAudio) tags.append("车载音频 · ");
            tags.append("尾号 ").append(tail);
            return title + "（" + tags + "）";
        }
    }

    private Context boundContext;
    private Handler main;
    private String targetAddress = "";
    private Runnable onStateChanged;
    private BluetoothAdapter adapter;
    private BluetoothProfile a2dpProxy;
    private BluetoothProfile headsetProxy;
    private boolean a2dpProxyReady;
    private boolean headsetProxyReady;
    private BroadcastReceiver receiver;
    private boolean started;
    private boolean connected;
    private boolean aclActive;
    private long connectedSinceElapsedMs = -1L;
    private long verifiedProfileSinceMs = -1L;
    private long lastDisconnectedSessionDurationMs;
    private long disconnectedAtElapsedMs = -1L;

    static String bindingSectionNotice() {
        long sec = DEPARTURE_DELAY_MS / 1000L;
        return "手机连上车载蓝牙音乐/通话时自动抑制车内误锁；熄火断连约 " + sec
                + " 秒后（若钥匙信号已减弱或停发）会辅助触发自动锁车。提示：若平时熄火后下车拿东西、关好车门常超过 "
                + sec + " 秒，建议保持不关联（仅靠走远测距锁车），避免车门未关严时提前锁车报错。";
    }

    static String wizardStep2Notice() {
        long sec = DEPARTURE_DELAY_MS / 1000L;
        return "可选防误锁与断连补锁：连着车载音响时判定人在车内、绝不误锁；熄火断开车载蓝牙约 " + sec
                + " 秒后（若钥匙信号已减弱或停发）会辅助触发自动锁车。\n提示：若平时熄火后下车拿东西、关好车门常超过 "
                + sec + " 秒，建议点下方「暂不关联」（仅靠走远测距锁车），避免车门未关严时提前锁车报错。";
    }

    static String wizardStep3ActiveHint() {
        long sec = DEPARTURE_DELAY_MS / 1000L;
        return "已关联车载蓝牙：熄火断连约 " + sec + " 秒辅助锁车；若平时下车关门常超 " + sec
                + " 秒，建议取消关联以避免门未关拒锁。";
    }

    static boolean suppressesAutoLock(boolean carAudioConnected) {
        return carAudioConnected;
    }

    static boolean resolveLiveAudioConnection(boolean adapterEnabled,
                                              boolean a2dpProxyReady,
                                              boolean headsetProxyReady,
                                              boolean profileProxyConnected,
                                              boolean fallbackAclConnected) {
        if (!adapterEnabled) return false;
        if (profileProxyConnected) return true;
        if (a2dpProxyReady && headsetProxyReady) {
            // Once both Classic audio profile proxies (A2DP + HFP) are bound and neither reports
            // STATE_CONNECTED, ignore raw ACL / BLE GATT pulses on dual-mode car controllers.
            return false;
        }
        return fallbackAclConnected;
    }

    static boolean isBleNearRecently(long lastBleNearAtElapsedMs, long nowElapsedMs) {
        return lastBleNearAtElapsedMs > 0L
                && nowElapsedMs >= lastBleNearAtElapsedMs
                && (nowElapsedMs - lastBleNearAtElapsedMs) <= BLE_NEAR_FRESH_MS;
    }

    static DepartureDecision evaluateDeparture(boolean lockEnabled,
                                               boolean carAudioConnected,
                                               long disconnectedAtElapsedMs,
                                               long nowElapsedMs,
                                               boolean bleFreshNear) {
        if (!lockEnabled || carAudioConnected || disconnectedAtElapsedMs <= 0L) {
            return DepartureDecision.NONE;
        }
        long elapsed = nowElapsedMs - disconnectedAtElapsedMs;
        if (elapsed < 0L || elapsed > DEPARTURE_WINDOW_MS) {
            return DepartureDecision.NONE;
        }
        if (elapsed < DEPARTURE_DELAY_MS) {
            return DepartureDecision.WAIT_FOR_GRACE;
        }
        return bleFreshNear ? DepartureDecision.HANDOFF_TO_BLE_NEAR : DepartureDecision.TRIGGER_DEPARTURE_LOCK;
    }

    boolean connected() {
        return connected;
    }

    boolean stableInCabinAt(long nowElapsedMs) {
        return connected
                && connectedSinceElapsedMs > 0L
                && nowElapsedMs >= connectedSinceElapsedMs
                && (nowElapsedMs - connectedSinceElapsedMs) >= STABLE_IN_CABIN_CONNECTED_MS;
    }

    long connectedDurationAt(long nowElapsedMs) {
        return (connected && connectedSinceElapsedMs > 0L && nowElapsedMs >= connectedSinceElapsedMs)
                ? (nowElapsedMs - connectedSinceElapsedMs) : 0L;
    }

    long lastDisconnectedSessionDurationMs() {
        return lastDisconnectedSessionDurationMs;
    }

    long disconnectedAtElapsedMs() {
        return disconnectedAtElapsedMs;
    }

    void clearPendingDisconnect() {
        disconnectedAtElapsedMs = -1L;
        lastDisconnectedSessionDurationMs = 0L;
    }

    @SuppressLint("MissingPermission")
    void start(Context context, Handler handler, String carAudioAddress, Runnable onChanged) {
        stop(context);
        String normalized = GenericKeyProfile.normalizeMac(carAudioAddress);
        if (context == null || handler == null || normalized.isEmpty() || !canConnectBluetooth(context)) {
            return;
        }
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter btAdapter = manager == null ? null : manager.getAdapter();
        if (btAdapter == null) return;

        this.boundContext = context.getApplicationContext();
        this.main = handler;
        this.targetAddress = normalized;
        this.onStateChanged = onChanged;
        this.adapter = btAdapter;
        this.started = true;
        this.a2dpProxyReady = false;
        this.headsetProxyReady = false;
        this.connectedSinceElapsedMs = -1L;
        this.lastDisconnectedSessionDurationMs = 0L;
        this.disconnectedAtElapsedMs = -1L;

        long startNow = SystemClock.elapsedRealtime();
        BluetoothDevice initialDevice = safeRemoteDevice(btAdapter, normalized);
        this.aclActive = queryDeviceConnectedFallback(manager, initialDevice);
        this.connected = this.aclActive;
        if (this.connected) {
            this.connectedSinceElapsedMs = startNow;
        }

        BluetoothProfile.ServiceListener proxyListener = new BluetoothProfile.ServiceListener() {
            @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
                handler.post(() -> {
                    if (!started || btAdapter != adapter) {
                        closeProxyQuietly(btAdapter, profile, proxy);
                        return;
                    }
                    if (profile == BluetoothProfile.A2DP) {
                        a2dpProxy = proxy;
                        a2dpProxyReady = true;
                    } else if (profile == BluetoothProfile.HEADSET) {
                        headsetProxy = proxy;
                        headsetProxyReady = true;
                    }
                    recomputeConnectionState(SystemClock.elapsedRealtime(), true);
                });
            }

            @Override public void onServiceDisconnected(int profile) {
                handler.post(() -> {
                    if (!started) return;
                    if (profile == BluetoothProfile.A2DP) {
                        a2dpProxy = null;
                        a2dpProxyReady = false;
                    } else if (profile == BluetoothProfile.HEADSET) {
                        headsetProxy = null;
                        headsetProxyReady = false;
                    }
                    recomputeConnectionState(SystemClock.elapsedRealtime(), true);
                });
            }
        };
        try {
            btAdapter.getProfileProxy(boundContext, proxyListener, BluetoothProfile.A2DP);
            btAdapter.getProfileProxy(boundContext, proxyListener, BluetoothProfile.HEADSET);
        } catch (RuntimeException ignored) {
            // Some builds restrict profile proxies; ACL + device state still operate.
        }

        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        filter.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
        filter.addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED);
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                if (receiver != this || !started || intent == null) return;
                String action = intent.getAction();
                if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)) {
                    int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
                    if (state != BluetoothAdapter.STATE_ON) {
                        aclActive = false;
                        updateConnected(false, SystemClock.elapsedRealtime(), true);
                        clearPendingDisconnect();
                    }
                    return;
                }
                BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (device == null) return;
                String addr;
                try {
                    addr = GenericKeyProfile.normalizeMac(device.getAddress());
                } catch (SecurityException denied) {
                    return;
                }
                if (!targetAddress.equals(addr)) return;
                long now = SystemClock.elapsedRealtime();
                if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
                    aclActive = true;
                    recomputeConnectionState(now, true);
                } else if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)) {
                    aclActive = false;
                    recomputeConnectionState(now, true);
                } else if (BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED.equals(action)
                        || BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED.equals(action)) {
                    int state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED);
                    if (state == BluetoothProfile.STATE_CONNECTED) {
                        aclActive = true;
                        updateConnected(true, now, true);
                    } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                        recomputeConnectionState(now, true);
                    }
                }
            }
        };
        if (Build.VERSION.SDK_INT >= 33) {
            boundContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            boundContext.registerReceiver(receiver, filter);
        }
    }

    // Only a matching A2DP or HFP proxy may lower discovery power. A dual-mode key's
    // ACL/GATT connection alone can already be present while approaching a locked car.
    long verifiedProfileSinceMs() { return verifiedProfileSinceMs; }

    void pollNow(long nowElapsedMs) {
        if (!started) return;
        recomputeConnectionState(nowElapsedMs, true);
    }

    @SuppressLint("MissingPermission")
    private void recomputeConnectionState(long nowElapsedMs, boolean notify) {
        if (!started || adapter == null || boundContext == null) return;
        boolean proxyUp = false;
        boolean live;
        boolean available = false;
        try {
            available = canConnectBluetooth(boundContext) && adapter.isEnabled();
            if (!available) {
                aclActive = false;
                live = false;
            } else {
                BluetoothManager manager = boundContext.getSystemService(BluetoothManager.class);
                BluetoothDevice device = safeRemoteDevice(adapter, targetAddress);
                proxyUp = isProfileProxyConnected();
                boolean deviceUp = queryDeviceConnectedFallback(manager, device);
                if (!proxyUp && !deviceUp) aclActive = false;
                live = resolveLiveAudioConnection(
                        true, a2dpProxyReady, headsetProxyReady, proxyUp, aclActive || deviceUp);
            }
        } catch (RuntimeException unavailable) {
            available = false;
            live = false;
        }
        boolean profileLost = verifiedProfileSinceMs >= 0L && !proxyUp;
        if (proxyUp && verifiedProfileSinceMs < 0L) verifiedProfileSinceMs = nowElapsedMs;
        if (!proxyUp) verifiedProfileSinceMs = -1L;
        updateConnected(live, nowElapsedMs, notify);
        if (!available) clearPendingDisconnect();
        // A fallback ACL may still be up when the last audio profile goes away.
        if (profileLost && live && notify && main != null && onStateChanged != null) {
            main.post(onStateChanged);
        }
    }

    @SuppressLint("MissingPermission")
    private boolean isProfileProxyConnected() {
        return matchesConnectedProxy(a2dpProxy, targetAddress)
                || matchesConnectedProxy(headsetProxy, targetAddress);
    }

    @SuppressLint("MissingPermission")
    private static boolean matchesConnectedProxy(BluetoothProfile proxy, String address) {
        if (proxy == null || address.isEmpty()) return false;
        try {
            for (BluetoothDevice dev : proxy.getConnectedDevices()) {
                if (dev != null && address.equals(GenericKeyProfile.normalizeMac(dev.getAddress()))) {
                    return true;
                }
            }
        } catch (RuntimeException ignored) {
        }
        return false;
    }

    private void updateConnected(boolean nextConnected, long nowElapsedMs, boolean notify) {
        boolean wasConnected = this.connected;
        this.connected = nextConnected;
        if (!nextConnected) verifiedProfileSinceMs = -1L;
        if (nextConnected) {
            if (!wasConnected) {
                this.connectedSinceElapsedMs = nowElapsedMs > 0L ? nowElapsedMs : -1L;
            }
            this.disconnectedAtElapsedMs = -1L;
            this.lastDisconnectedSessionDurationMs = 0L;
        } else if (wasConnected && nowElapsedMs > 0L) {
            this.lastDisconnectedSessionDurationMs =
                    (connectedSinceElapsedMs > 0L && nowElapsedMs >= connectedSinceElapsedMs)
                            ? (nowElapsedMs - connectedSinceElapsedMs) : 0L;
            this.connectedSinceElapsedMs = -1L;
            this.disconnectedAtElapsedMs = nowElapsedMs;
        } else {
            this.connectedSinceElapsedMs = -1L;
        }
        if (notify && wasConnected != nextConnected && onStateChanged != null && main != null) {
            main.post(onStateChanged);
        }
    }

    void stop(Context context) {
        started = false;
        Context unregisterCtx = boundContext != null ? boundContext : context;
        if (receiver != null && unregisterCtx != null) {
            try {
                unregisterCtx.unregisterReceiver(receiver);
            } catch (IllegalArgumentException ignored) {
            }
        }
        receiver = null;
        if (adapter != null) {
            closeProxyQuietly(adapter, BluetoothProfile.A2DP, a2dpProxy);
            closeProxyQuietly(adapter, BluetoothProfile.HEADSET, headsetProxy);
        }
        a2dpProxy = null;
        headsetProxy = null;
        a2dpProxyReady = false;
        headsetProxyReady = false;
        adapter = null;
        boundContext = null;
        main = null;
        onStateChanged = null;
        targetAddress = "";
        verifiedProfileSinceMs = -1L;
        connected = false;
        aclActive = false;
        connectedSinceElapsedMs = -1L;
        lastDisconnectedSessionDurationMs = 0L;
        disconnectedAtElapsedMs = -1L;
    }

    private static void closeProxyQuietly(BluetoothAdapter btAdapter, int profile, BluetoothProfile proxy) {
        if (btAdapter == null || proxy == null) return;
        try {
            btAdapter.closeProfileProxy(profile, proxy);
        } catch (RuntimeException ignored) {
        }
    }

    private static BluetoothDevice safeRemoteDevice(BluetoothAdapter btAdapter, String address) {
        if (btAdapter == null || address.isEmpty()) return null;
        try {
            return btAdapter.getRemoteDevice(address);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    static boolean canConnectBluetooth(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    static boolean isReflectiveAclConnected(BluetoothDevice device) {
        if (device == null) return false;
        try {
            Method method = BluetoothDevice.class.getMethod("isConnected");
            Object value = method.invoke(device);
            return value instanceof Boolean isConn && isConn;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    static boolean queryDeviceConnectedFallback(BluetoothManager manager, BluetoothDevice device) {
        if (device == null) return false;
        try {
            if (device.getType() == BluetoothDevice.DEVICE_TYPE_LE) return false;
        } catch (RuntimeException ignored) {
        }
        return isReflectiveAclConnected(device);
    }

    @SuppressLint("MissingPermission")
    static List<BondedCandidate> listBondedCarAudioCandidates(Context context) {
        if (!canConnectBluetooth(context)) return List.of();
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter btAdapter = manager == null ? null : manager.getAdapter();
        if (btAdapter == null || !btAdapter.isEnabled()) return List.of();
        List<BondedCandidate> list = new ArrayList<>();
        try {
            var bonded = btAdapter.getBondedDevices();
            if (bonded == null) return List.of();
            for (BluetoothDevice device : bonded) {
                if (device == null) continue;
                String addr = GenericKeyProfile.normalizeMac(device.getAddress());
                if (addr.isEmpty()) continue;
                int type = device.getType();
                // Pure BLE-only keys are not car audio head-units; keep Classic, Dual, and Unknown.
                if (type == BluetoothDevice.DEVICE_TYPE_LE) continue;
                BluetoothClass btClass = device.getBluetoothClass();
                if (isLikelyWearableOrPeripheral(btClass)) continue;
                boolean likelyCar = isLikelyCarAudioClass(btClass, device.getName());
                boolean isConn = queryDeviceConnectedFallback(manager, device);
                String name = device.getName() == null ? "" : device.getName().trim();
                list.add(new BondedCandidate(addr, name, isConn, likelyCar, type));
            }
        } catch (SecurityException | IllegalStateException unavailable) {
            return List.of();
        }
        list.sort(Comparator
                .comparing(BondedCandidate::connected).reversed()
                .thenComparing(BondedCandidate::likelyCarAudio, Comparator.reverseOrder())
                .thenComparing(c -> c.name().isEmpty())
                .thenComparing(BondedCandidate::name, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(list);
    }

    static boolean isLikelyWearableOrPeripheral(BluetoothClass btClass) {
        if (btClass == null) return false;
        int major = btClass.getMajorDeviceClass();
        return major == BluetoothClass.Device.Major.WEARABLE
                || major == BluetoothClass.Device.Major.PERIPHERAL
                || major == BluetoothClass.Device.Major.IMAGING
                || major == BluetoothClass.Device.Major.TOY
                || major == BluetoothClass.Device.Major.HEALTH;
    }

    private static boolean isLikelyCarAudioClass(BluetoothClass btClass, String name) {
        if (btClass != null) {
            int deviceClass = btClass.getDeviceClass();
            if (deviceClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO
                    || deviceClass == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE) {
                return true;
            }
        }
        if (name == null || name.isBlank()) return false;
        String upper = name.toUpperCase();
        return upper.contains("CAR") || upper.contains("AUTO") || upper.contains("VEHICLE")
                || upper.contains("ZEEKR") || upper.contains("GEELY") || upper.contains("BYD")
                || upper.contains("NIO") || upper.contains("XIAOMI") || upper.contains("XPENG")
                || upper.contains("DEEPAL") || upper.contains("LIXIANG") || upper.contains("LI ")
                || upper.contains("VOLVO") || upper.contains("CHANGAN") || upper.contains("HONGQI")
                || upper.contains("AVATR") || upper.contains("VOYAH") || upper.contains("MG")
                || upper.contains("LYNK") || upper.contains("GALAXY")
                || upper.contains("领克") || upper.contains("银河");
    }
}
