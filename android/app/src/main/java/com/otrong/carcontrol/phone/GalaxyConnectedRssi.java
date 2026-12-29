package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Handler;
import android.os.SystemClock;

import java.util.function.BooleanSupplier;

/** Measures only the enrolled device. Android can resolve a paired LE identity across radio addresses. */
final class GalaxyConnectedRssi {
    private static final long READY_SETTLE_MS = 800L;
    private static final long CONNECT_TIMEOUT_MS = 3_500L;
    static final long PROBE_CONNECT_TIMEOUT_MS = 2_500L;
    private static final long READ_TIMEOUT_MS = 2_500L;
    private static final long RETRY_MS = 2_500L;
    static final long PROBE_RETRY_MS = 900L;
    static final long PROBE_PASSIVE_REARM_MS = 2_000L;
    static final long PROBE_AUTH_REJECT_COOLDOWN_MS = 10 * 60_000L;
    static final int GATT_AUTH_FAIL = 137;
    private static final long BOND_CHECK_TIMEOUT_MS = 8_000L;
    private static final int MAX_CONSECUTIVE_READ_FAILURES = 4;

    interface SampleListener { void sample(int rssi, long sampledAt); }

    private final Context context;
    private final Handler main;
    private final String address;
    private final SampleListener samples;
    private final Runnable onStateChanged;
    private final GalaxyKeyBondProbe bondProbe = new GalaxyKeyBondProbe();
    private BluetoothGatt gatt;
    private final Object rangeTiming = new Object();
    private final Object pollTiming = new Object();
    private final ConnectedRssiSchedule schedule = new ConnectedRssiSchedule();
    private boolean connected;
    private long connectedSinceMs = -1L;
    private boolean checkingOriginalBond;
    private long readySince = -1;
    private long connectAt;
    private long nextAttemptAt;
    private long requestedAt = -1;
    private int consecutiveReadFailures;
    private boolean probeMode;
    private boolean autoConnect;
    private long authRejectBackoffUntil = -1L;
    private String status = "尚未尝试连接态采样";

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt source, int status, int newState) {
            if (source != gatt) return;
            if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                long now = SystemClock.elapsedRealtime();
                if (checkingOriginalBond && !isOriginalBond(source)) {
                    retryLater(now, "原配对车机未通过核对");
                    notifyStateChanged();
                    return;
                }
                if (!connected || connectedSinceMs <= 0L) {
                    connectedSinceMs = now;
                }
                connected = true;
                schedule.reset();
                if (context instanceof android.app.Service) {
                    KeyRuntimeHistory.INSTANCE.change(rangeTiming, KeyRuntimeHistory.Mode.RANGE, now);
                    KeyRuntimeHistory.INSTANCE.ranging(pollTiming, schedule.interval(), schedule.reason(), now);
                }
                authRejectBackoffUntil = -1L;
                consecutiveReadFailures = 0;
                GalaxyConnectedRssi.this.status = "测距连接已打开，等待 RSSI";
                notifyStateChanged();
            } else {
                long now = SystemClock.elapsedRealtime();
                if (isAuthOrBondRejectedProbe(probeMode, status, safeBondState(source))) {
                    tripAuthRejectBackoff(now, "目标鉴权拒绝或未配对（" + status + "），暂停主动探测防系统弹窗");
                } else {
                    retryLater(now, "测距连接未建立或已断开（" + status + "）");
                }
                notifyStateChanged();
            }
        }

        @Override public void onReadRemoteRssi(BluetoothGatt source, int rssi, int status) {
            if (source != gatt || !connected || requestedAt < 0) return;
            long sampledAt = requestedAt;
            requestedAt = -1;
            long now = SystemClock.elapsedRealtime();
            if (now - sampledAt > READ_TIMEOUT_MS || status != BluetoothGatt.GATT_SUCCESS || rssi <= -127 || rssi >= 0) {
                recordReadFailure(now, "未收到有效 RSSI（" + status + "）");
                return;
            }
            consecutiveReadFailures = 0;
            if (!checkingOriginalBond || recoveredOriginalBond()) samples.sample(rssi, sampledAt);
        }
    };

    GalaxyConnectedRssi(Context context, Handler main, String address, SampleListener samples) {
        this(context, main, address, samples, null);
    }

    GalaxyConnectedRssi(Context context, Handler main, String address, SampleListener samples, Runnable onStateChanged) {
        this.context = context;
        this.main = main;
        this.address = address;
        this.samples = samples;
        this.onStateChanged = onStateChanged;
    }

    void setPollIntervalMs(long intervalMs) {
        setPollIntervalMs(intervalMs, KeyRuntimeHistory.FastReason.MOTION);
    }

    void setPollIntervalMs(long intervalMs, KeyRuntimeHistory.FastReason reason) {
        long now = SystemClock.elapsedRealtime();
        if (!schedule.configure(intervalMs, reason, now)) return;
        if (connected && context instanceof android.app.Service) {
            KeyRuntimeHistory.INSTANCE.ranging(pollTiming, schedule.interval(), reason, now);
        }
    }

    long currentPollIntervalMs() {
        return schedule.interval();
    }

    boolean recheckApproach(CarProximityEngine engine, long now) {
        if (!engine.shouldRecheckRanging(now, schedule.reason() == KeyRuntimeHistory.FastReason.LOCKED_RETURN)) {
            return false;
        }
        if (!schedule.beginApproach(now)) return false;
        setPollIntervalMs(GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS);
        return true;
    }

    long nextPollDelay(long now, long delay) {
        if (!connected) return delay;
        if (requestedAt >= 0 && schedule.interval() != ConnectedRssiSchedule.APPROACH_INTERVAL_MS) return delay;
        return schedule.nextDelay(now, delay);
    }

    /**
     * Proactive probing opens a bounded read-only LE link (HCI RSSI only; zero GATT service
     * discovery or characteristic reads) to a paired idle key when no external link exists.
     */
    void setProbeMode(boolean enabled) {
        if (probeMode != enabled && !enabled) {
            autoConnect = false;
        }
        probeMode = enabled;
    }

    boolean probeMode() { return probeMode; }

    /**
     * When enabled in {@code probeMode}, uses {@code autoConnect = true} so Android offloads the
     * bonded key's identity/IRK to the Bluetooth controller whitelist with zero CPU wake polling.
     * Switching modes while still connecting immediately re-opens GATT in the requested mode
     * without interrupting an already-established connection.
     */
    void setAutoConnect(boolean enabled) {
        boolean next = probeMode && enabled;
        if (autoConnect != next) {
            autoConnect = next;
            if (gatt != null && !connected) {
                close();
            }
            if (!next) {
                nextAttemptAt = 0L;
            }
        }
    }

    boolean autoConnect() { return autoConnect; }

    /**
     * Exposes remaining delay for {@code DIRECT_FAST} retry or direct-connect timeout so service
     * ticks align to {@link #PROBE_RETRY_MS} (900ms) / {@link #PROBE_CONNECT_TIMEOUT_MS} (2.5s).
     * Always returns {@code -1L} in {@code PASSIVE_STANDBY} ({@code autoConnect = true}).
     */
    long remainingRetryDelayMs(long nowElapsedMs) {
        if (!probeMode || autoConnect || connected) return -1L;
        if (gatt == null) {
            if (authRejectBackoffUntil > nowElapsedMs) return -1L;
            return nextAttemptAt > nowElapsedMs ? nextAttemptAt - nowElapsedMs : -1L;
        }
        long remainTimeout = (connectAt + PROBE_CONNECT_TIMEOUT_MS) - nowElapsedMs;
        return Math.max(250L, remainTimeout);
    }

    /**
     * Exposes remaining settle, retry, or connect-timeout delay for any non-passive
     * ({@code autoConnect == false}) GATT ranging handshake (both external-link ranging and
     * {@code DIRECT_FAST} probing). Always returns {@code -1L} in {@code PASSIVE_STANDBY}
     * ({@code autoConnect == true}) or once already connected.
     */
    long remainingNonPassiveHandshakeDelayMs(long nowElapsedMs) {
        if (autoConnect || connected) return -1L;
        if (gatt == null) {
            if (probeMode && authRejectBackoffUntil > nowElapsedMs) return -1L;
            if (!probeMode && readySince >= 0L && nowElapsedMs >= readySince
                    && (nowElapsedMs - readySince) < READY_SETTLE_MS) {
                return Math.max(250L, READY_SETTLE_MS - (nowElapsedMs - readySince));
            }
            return nextAttemptAt > nowElapsedMs ? Math.max(250L, nextAttemptAt - nowElapsedMs) : -1L;
        }
        long timeoutMs = probeMode ? PROBE_CONNECT_TIMEOUT_MS : CONNECT_TIMEOUT_MS;
        return Math.max(250L, (connectAt + timeoutMs) - nowElapsedMs);
    }

    boolean hasAuthRejectBackoff(long nowElapsedMs) {
        return probeMode && authRejectBackoffUntil > nowElapsedMs;
    }

    boolean connected() { return connected; }
    long connectedSinceMs() { return connected ? connectedSinceMs : -1L; }
    boolean measuring() { return gatt != null; }
    String status() { return status; }
    void observeRotationCandidate(String address, boolean matchesVehicleBeacon) {
        bondProbe.observe(address, matchesVehicleBeacon);
    }
    boolean hasRotationCandidate() { return bondProbe.present(); }
    boolean triedOriginalBond() { return bondProbe.attempted(); }
    boolean checkingOriginalBond() { return checkingOriginalBond && gatt != null; }
    boolean recoveredOriginalBond() { return checkingOriginalBond && connected && bondProbe.verified() && isOriginalBond(gatt); }

    void encryptionChanged(boolean enabled) {
        if (!checkingOriginalBond()) return;
        bondProbe.encryptionChanged(enabled);
        if (!enabled) stop();
    }

    @SuppressLint("MissingPermission")
    private boolean isOriginalBond(BluetoothGatt source) {
        if (source == null) return false;
        try {
            BluetoothDevice device = source.getDevice();
            return address.equalsIgnoreCase(device.getAddress()) && device.getBondState() == BluetoothDevice.BOND_BONDED;
        } catch (SecurityException | IllegalStateException unavailable) {
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    void update(BluetoothAdapter adapter, long now, boolean maySample, BooleanSupplier stillSameConnectedVehicle) {
        if (!maySample) {
            stop();
            return;
        }
        if (adapter == null) return;
        if (readySince < 0) readySince = now;
        if (gatt == null) {
            if (probeMode && authRejectBackoffUntil > now) return;
            long settleMs = probeMode ? 0L : READY_SETTLE_MS;
            if (now < nextAttemptAt || now - readySince < settleMs) return;
            boolean useAutoConnect = probeMode && autoConnect;
            long retryMs = !probeMode ? RETRY_MS : (useAutoConnect ? PROBE_PASSIVE_REARM_MS : PROBE_RETRY_MS);
            nextAttemptAt = now + retryMs;
            try {
                BluetoothDevice enrolled = adapter.getRemoteDevice(address);
                if (probeMode && enrolled.getBondState() != BluetoothDevice.BOND_BONDED) {
                    tripAuthRejectBackoff(now, "目标未处于系统已配对态，暂停主动探测防系统弹窗");
                    return;
                }
                checkingOriginalBond = !probeMode && !stillSameConnectedVehicle.getAsBoolean();
                if (checkingOriginalBond && (!bondProbe.claim(now) || enrolled.getBondState() != BluetoothDevice.BOND_BONDED)) {
                    checkingOriginalBond = false;
                    status = "待确认绑定地址在线";
                    return;
                }
                bondProbe.encryptionChanged(false);
                connectAt = now;
                gatt = enrolled.connectGatt(context, useAutoConnect, callback,
                        BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, main);
                status = gatt == null
                        ? "系统未打开测距连接"
                        : (useAutoConnect ? "等待静默钥匙靠近（芯片被动守候）" : "正在打开连接态测距");
            } catch (SecurityException | IllegalArgumentException | IllegalStateException unavailable) {
                retryLater(now, "系统拒绝打开测距连接");
            }
        } else if (!connected) {
            if (!(probeMode && autoConnect)) {
                long timeoutMs = probeMode ? PROBE_CONNECT_TIMEOUT_MS : CONNECT_TIMEOUT_MS;
                if (now - connectAt > timeoutMs) retryLater(now, "等待测距连接超时");
            }
        } else if (checkingOriginalBond && !bondProbe.verified()) {
            if (now - connectAt >= BOND_CHECK_TIMEOUT_MS) retryLater(now, "原车机加密连接未获系统确认");
        } else if (requestedAt >= 0) {
            if (now - requestedAt > READ_TIMEOUT_MS) {
                requestedAt = -1;
                recordReadFailure(now, "等待 RSSI 回调超时");
            }
        } else if (schedule.startReadIfDue(now)) {
            try {
                requestedAt = now;
                if (!gatt.readRemoteRssi()) {
                    requestedAt = -1;
                    recordReadFailure(now, "系统拒绝读取 RSSI");
                }
            } catch (SecurityException | IllegalStateException unavailable) {
                retryLater(now, "系统拒绝读取 RSSI");
            }
        }
    }

    private void recordReadFailure(long now, String reason) {
        consecutiveReadFailures++;
        if (checkingOriginalBond || consecutiveReadFailures >= MAX_CONSECUTIVE_READ_FAILURES) {
            retryLater(now, reason);
        } else {
            status = reason + "（保留连接重试 " + consecutiveReadFailures + "/" + MAX_CONSECUTIVE_READ_FAILURES + "）";
        }
    }

    private void notifyStateChanged() {
        if (onStateChanged != null) main.post(onStateChanged);
    }

    void stop() {
        readySince = -1;
        close();
        status = "尚未尝试连接态采样";
    }

    static boolean isAuthOrBondRejectedProbe(boolean probeMode, int gattStatus, int bondState) {
        if (!probeMode) return false;
        if (bondState != BluetoothDevice.BOND_BONDED) return true;
        // Note: status 8 (0x08) in onConnectionStateChange is HCI connection supervision timeout
        // on walk-away and MUST NOT be treated as an auth rejection.
        return gattStatus == BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION
                || gattStatus == BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION
                || gattStatus == GATT_AUTH_FAIL;
    }

    @SuppressLint("MissingPermission")
    private static int safeBondState(BluetoothGatt source) {
        if (source == null) return BluetoothDevice.BOND_BONDED;
        try {
            BluetoothDevice dev = source.getDevice();
            return dev == null ? BluetoothDevice.BOND_BONDED : dev.getBondState();
        } catch (SecurityException | IllegalStateException ignored) {
            return BluetoothDevice.BOND_BONDED;
        }
    }

    private void tripAuthRejectBackoff(long now, String reason) {
        authRejectBackoffUntil = now + PROBE_AUTH_REJECT_COOLDOWN_MS;
        nextAttemptAt = authRejectBackoffUntil;
        close();
        status = reason;
    }

    private void retryLater(long now, String reason) {
        boolean useAutoConnect = probeMode && autoConnect;
        long retryMs = !probeMode ? RETRY_MS : (useAutoConnect ? PROBE_PASSIVE_REARM_MS : PROBE_RETRY_MS);
        nextAttemptAt = now + retryMs;
        close();
        status = reason;
    }

    @SuppressLint("MissingPermission")
    private void close() {
        BluetoothGatt old = gatt;
        gatt = null;
        KeyRuntimeHistory.INSTANCE.stop(rangeTiming);
        KeyRuntimeHistory.INSTANCE.ranging(pollTiming, 0L, null, SystemClock.elapsedRealtime());
        connected = false;
        connectedSinceMs = -1L;
        checkingOriginalBond = false;
        bondProbe.encryptionChanged(false);
        requestedAt = -1;
        schedule.reset();
        consecutiveReadFailures = 0;
        if (old != null) {
            try {
                old.close();
            } catch (SecurityException | IllegalStateException unavailable) {
                // The OS can already have closed the client after permission or Bluetooth changes.
            }
        }
    }
}
