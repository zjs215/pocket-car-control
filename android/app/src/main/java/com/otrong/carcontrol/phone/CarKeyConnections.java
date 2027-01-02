package com.otrong.carcontrol.phone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** A single system snapshot used for enrollment, reconnection and the final dispatch check. */
record CarKeyConnections(State state, List<GalaxyKeyPeer> peers) {
    enum State {
        READY(""),
        PERMISSION_REQUIRED("请授予附近设备权限后重新检测。"),
        BLUETOOTH_OFF("手机蓝牙已关闭。开启后重新检测。"),
        UNAVAILABLE("暂时无法读取 Android 蓝牙连接。请重新检测。"),
        NO_GATT_CONNECTION("Android 暂未报告已连接的蓝牙设备。如果银河已显示钥匙连接，请重新检测。"),
        NO_RECOGNIZED_VEHICLE("Android 有蓝牙连接，但暂未识别到吉利车机。请核对目标车钥匙连接后重新检测。"),
        MULTIPLE_VEHICLES("检测到多台吉利车机，请仅连接目标车钥匙后重新检测。"),
        NO_USABLE_ADDRESS("Android 有蓝牙连接，但未提供可用的设备地址。");

        final String detail;
        State(String detail) { this.detail = detail; }

        String lynkHint() {
            return switch (this) {
                case NO_GATT_CONNECTION -> "等待领克钥匙连接。";
                case NO_RECOGNIZED_VEHICLE -> "已读取蓝牙连接，未找到 Lynk&CoVehicle 或 GeelyVehicle 开头的领克蓝牙钥匙。";
                case MULTIPLE_VEHICLES -> "检测到多台领克车机，等待唯一的本车连接。";
                default -> detail;
            };
        }

        boolean canOpenOfficialApp() {
            return this == NO_GATT_CONNECTION || this == NO_RECOGNIZED_VEHICLE || this == NO_USABLE_ADDRESS;
        }
    }

    record Candidate(State state, GalaxyKeyPeer peer) {}

    CarKeyConnections(State state) { this(state, List.of()); }

    boolean includes(String address) {
        return address != null && peers.stream().anyMatch(peer -> peer.address().equalsIgnoreCase(address));
    }

    Candidate candidate(GalaxyKeyPeer.Names names) {
        if (state != State.READY) return new Candidate(state, null);
        var vehicles = names.candidates(peers);
        return switch (vehicles.size()) {
            case 0 -> new Candidate(State.NO_RECOGNIZED_VEHICLE, null);
            case 1 -> new Candidate(State.READY, vehicles.get(0));
            default -> new Candidate(State.MULTIPLE_VEHICLES, null);
        };
    }

    static final long SNAPSHOT_CACHE_TTL_MS = 350L;

    private record CachedSnapshot(CarKeyConnections snapshot, long readAtElapsedMs) {}

    private static final class SnapshotCacheHolder {
        static volatile CachedSnapshot last;
    }

    private static long safeElapsedRealtime() {
        try {
            return SystemClock.elapsedRealtime();
        } catch (Throwable unitTestEnv) {
            return 0L;
        }
    }

    static boolean shouldReuseCachedSnapshot(CarKeyConnections cached, long cachedAtElapsedMs, long nowElapsedMs) {
        return cached != null
                && cachedAtElapsedMs > 0L
                && nowElapsedMs >= cachedAtElapsedMs
                && (nowElapsedMs - cachedAtElapsedMs) < SNAPSHOT_CACHE_TTL_MS;
    }

    static void invalidateCache() {
        SnapshotCacheHolder.last = null;
    }

    static CarKeyConnections read(Context context) {
        CachedSnapshot cached = SnapshotCacheHolder.last;
        long now = safeElapsedRealtime();
        if (cached != null && shouldReuseCachedSnapshot(cached.snapshot(), cached.readAtElapsedMs(), now)) {
            return cached.snapshot();
        }
        return readFresh(context);
    }

    static CarKeyConnections readFresh(Context context) {
        CarKeyConnections fresh = readUncached(context);
        long now = safeElapsedRealtime();
        if (now > 0L) {
            SnapshotCacheHolder.last = new CachedSnapshot(fresh, now);
        } else {
            SnapshotCacheHolder.last = null;
        }
        return fresh;
    }

    @SuppressLint("MissingPermission")
    private static CarKeyConnections readUncached(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return new CarKeyConnections(State.UNAVAILABLE);
        if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            return new CarKeyConnections(State.PERMISSION_REQUIRED);
        }
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        if (manager == null) return new CarKeyConnections(State.UNAVAILABLE);
        try {
            BluetoothAdapter adapter = manager.getAdapter();
            if (adapter == null) return new CarKeyConnections(State.UNAVAILABLE);
            if (!adapter.isEnabled()) return new CarKeyConnections(State.BLUETOOTH_OFF);
            List<BluetoothDevice> devices = new ArrayList<>(manager.getConnectedDevices(BluetoothProfile.GATT));
            try {
                devices.addAll(manager.getConnectedDevices(BluetoothProfile.GATT_SERVER));
            } catch (SecurityException denied) {
                if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) throw denied;
                // Keep the readable client list when this ROM restricts just the server profile.
            } catch (IllegalArgumentException | IllegalStateException unsupportedServerProfile) {
                // Some phones only expose GATT client connections.
            }
            List<GalaxyKeyPeer> gattPeers = new ArrayList<>();
            Set<String> gattAddresses = new LinkedHashSet<>();
            for (BluetoothDevice device : devices) {
                if (device != null && BluetoothAdapter.checkBluetoothAddress(device.getAddress())) {
                    String norm = GenericKeyProfile.normalizeMac(device.getAddress());
                    if (!norm.isEmpty()) gattAddresses.add(norm);
                    gattPeers.add(new GalaxyKeyPeer(device.getAddress(), device.getName(),
                            isGattCompatibleType(device.getType())));
                }
            }
            List<GalaxyKeyPeer> bondedOsHeldPeers = new ArrayList<>();
            try {
                var bonded = adapter.getBondedDevices();
                if (bonded != null) {
                    for (BluetoothDevice bondedDev : bonded) {
                        if (bondedDev == null || !BluetoothAdapter.checkBluetoothAddress(bondedDev.getAddress())) {
                            continue;
                        }
                        String normBonded = GenericKeyProfile.normalizeMac(bondedDev.getAddress());
                        if (!normBonded.isEmpty() && gattAddresses.contains(normBonded)) {
                            continue;
                        }
                        int type = bondedDev.getType();
                        BluetoothClass btClass = bondedDev.getBluetoothClass();
                        int major = btClass == null ? BluetoothClass.Device.Major.UNCATEGORIZED : btClass.getMajorDeviceClass();
                        if (!isEligibleBondedOsHeldLePeer(bondedDev.getBondState(), type, major)) {
                            continue;
                        }
                        if (BleCarTransport.isOsHeldBondedLeConnected(manager, bondedDev, type, major)) {
                            bondedOsHeldPeers.add(new GalaxyKeyPeer(bondedDev.getAddress(), bondedDev.getName(), true));
                        }
                    }
                }
            } catch (SecurityException | IllegalStateException ignored) {
                // Keep GATT snapshot if bonded device inspection is restricted by the OS.
            }
            if (devices.isEmpty() && bondedOsHeldPeers.isEmpty()) {
                return new CarKeyConnections(State.NO_GATT_CONNECTION);
            }
            List<GalaxyKeyPeer> peers = mergeConnectedPeers(gattPeers, bondedOsHeldPeers);
            return peers.isEmpty() ? new CarKeyConnections(State.NO_USABLE_ADDRESS) : new CarKeyConnections(State.READY, peers);
        } catch (SecurityException denied) {
            return new CarKeyConnections(State.PERMISSION_REQUIRED);
        } catch (IllegalArgumentException | IllegalStateException unavailable) {
            return new CarKeyConnections(State.UNAVAILABLE);
        }
    }

    static List<GalaxyKeyPeer> mergeConnectedPeers(List<GalaxyKeyPeer> gattPeers,
                                                   List<GalaxyKeyPeer> bondedOsHeldPeers) {
        List<GalaxyKeyPeer> merged = new ArrayList<>();
        Set<String> seenAddresses = new LinkedHashSet<>();
        if (gattPeers != null) {
            for (GalaxyKeyPeer peer : gattPeers) {
                if (peer == null) continue;
                String norm = GenericKeyProfile.normalizeMac(peer.address());
                if (norm.isEmpty() || !seenAddresses.add(norm)) continue;
                merged.add(peer);
            }
        }
        if (bondedOsHeldPeers != null) {
            for (GalaxyKeyPeer peer : bondedOsHeldPeers) {
                if (peer == null) continue;
                String norm = GenericKeyProfile.normalizeMac(peer.address());
                if (norm.isEmpty() || !seenAddresses.add(norm)) continue;
                merged.add(peer);
            }
        }
        return List.copyOf(merged);
    }

    /**
     * Admits bonded pure-BLE keys ({@link BluetoothDevice#DEVICE_TYPE_LE}) and BLE HID car keys
     * ({@link BluetoothClass.Device.Major#PERIPHERAL}) held open by the OS input/LE stack where
     * {@code getConnectedDevices(GATT)} returns empty, while strictly excluding Classic/Dual-mode
     * infotainment audio head units, headsets, wearables, phones, and computers.
     */
    static boolean isEligibleBondedOsHeldLePeer(int bondState, int deviceType, int majorDeviceClass) {
        if (bondState != BluetoothDevice.BOND_BONDED || !isGattCompatibleType(deviceType)) {
            return false;
        }
        if (majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO
                || majorDeviceClass == BluetoothClass.Device.Major.WEARABLE
                || majorDeviceClass == BluetoothClass.Device.Major.COMPUTER
                || majorDeviceClass == BluetoothClass.Device.Major.PHONE
                || majorDeviceClass == BluetoothClass.Device.Major.IMAGING
                || majorDeviceClass == BluetoothClass.Device.Major.TOY
                || majorDeviceClass == BluetoothClass.Device.Major.HEALTH) {
            return false;
        }
        return deviceType == BluetoothDevice.DEVICE_TYPE_LE
                || majorDeviceClass == BluetoothClass.Device.Major.PERIPHERAL;
    }

    /** Any peer returned by GATT / GATT_SERVER profiles is connectable over LE unless explicitly classic-only. */
    static boolean isGattCompatibleType(int deviceType) {
        return deviceType != BluetoothDevice.DEVICE_TYPE_CLASSIC;
    }
}
