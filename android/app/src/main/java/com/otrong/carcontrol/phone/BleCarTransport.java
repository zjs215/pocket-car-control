package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Default BLE + ACL implementation of {@link CarTransport} filtered to a single bound address. */
final class BleCarTransport implements CarTransport {
    private final Object scanTiming = new Object();
    private BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private ScanCallback scanCallback;
    static final long CONNECTION_CACHE_TTL_MS = 350L;
    private BroadcastReceiver aclReceiver;
    private boolean aclConnected;
    private volatile String cachedConnAddress = "";
    private volatile long cachedConnAtElapsedMs = -1L;
    private volatile boolean cachedConnState;
    private final VehicleBeaconVerifier scanTimestamps = new VehicleBeaconVerifier();

    private static long safeElapsedRealtime() {
        try {
            return SystemClock.elapsedRealtime();
        } catch (Throwable unitTestEnv) {
            return 0L;
        }
    }

    static boolean shouldReuseConnectionCheck(
            String cachedAddress, long cachedAtElapsedMs, String queryAddress, long nowElapsedMs) {
        return cachedAddress != null
                && !cachedAddress.isEmpty()
                && queryAddress != null
                && cachedAddress.equalsIgnoreCase(queryAddress)
                && cachedAtElapsedMs > 0L
                && nowElapsedMs >= cachedAtElapsedMs
                && (nowElapsedMs - cachedAtElapsedMs) < CONNECTION_CACHE_TTL_MS;
    }

    void invalidateConnectionCache() {
        cachedConnAddress = "";
        cachedConnAtElapsedMs = -1L;
        cachedConnState = false;
    }

    @Override public boolean supported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
    }

    @SuppressLint("MissingPermission")
    @Override public List<Peer> connectedPeers(Context context) {
        List<Peer> result = new ArrayList<>();
        if (!supported() || GalaxyKeyScan.missingPermissions(context).length != 0) return result;
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        if (manager == null) return result;
        try {
            for (BluetoothDevice device : manager.getConnectedDevices(BluetoothProfile.GATT)) {
                if (device.getBondState() != BluetoothDevice.BOND_BONDED) continue;
                String address = device.getAddress();
                if (!BluetoothAdapter.checkBluetoothAddress(address)) continue;
                String name = device.getName();
                String label = name == null || name.trim().isEmpty() ? "未命名的已配对设备" : name;
                result.add(new Peer(address, label + " · 尾号 " + address.substring(address.length() - 5)));
            }
        } catch (SecurityException | IllegalStateException unavailable) {
            result.clear();
        }
        return result;
    }

    @SuppressLint("MissingPermission")
    @Override public boolean isConnected(Context context, String address) {
        if (!BluetoothAdapter.checkBluetoothAddress(address)) return false;
        long now = safeElapsedRealtime();
        if (shouldReuseConnectionCheck(cachedConnAddress, cachedConnAtElapsedMs, address, now)) {
            return cachedConnState;
        }
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        if (manager == null) return false;
        try {
            BluetoothAdapter current = manager.getAdapter();
            if (current == null || !current.isEnabled()) return false;
            BluetoothDevice device = current.getRemoteDevice(address);
            boolean connected = isLowEnergyDeviceConnected(manager, device);
            if (now > 0L) {
                cachedConnAddress = address;
                cachedConnAtElapsedMs = now;
                cachedConnState = connected;
            }
            return connected;
        } catch (SecurityException | IllegalArgumentException | IllegalStateException unavailable) {
            return false;
        }
    }

    /**
     * Checks whether a BLE or BLE-HID car key currently holds an active LE link to the phone.
     *
     * <p>Many paired BLE car keys (especially BLE HID 0x1812 keys) are held open by the OS input
     * subsystem rather than an app-level {@link BluetoothProfile#GATT} client, causing them to stop
     * advertising while {@code getConnectedDevices(GATT)} returns empty. Falling back to reflective
     * {@code BluetoothDevice.isConnected()} for non-audio LE/HID devices lets discovery and
     * {@link GalaxyConnectedRssi} see the live connection immediately.
     */
    @SuppressLint("MissingPermission")
    static boolean isLowEnergyDeviceConnected(BluetoothManager manager, BluetoothDevice device) {
        if (device == null) return false;
        if (manager != null) {
            if (profileConnected(manager, device, BluetoothProfile.GATT)
                    || profileConnected(manager, device, BluetoothProfile.GATT_SERVER)) {
                return true;
            }
        }
        try {
            int type = device.getType();
            BluetoothClass btClass = device.getBluetoothClass();
            int major = btClass == null ? -1 : btClass.getMajorDeviceClass();
            if (isEligibleForLowEnergyAclFallback(type, major)) {
                return GenericKeyCarAudioMonitor.isReflectiveAclConnected(device);
            }
        } catch (SecurityException | IllegalStateException ignored) {
        }
        return false;
    }

    static boolean isEligibleForLowEnergyAclFallback(int deviceType, int majorDeviceClass) {
        if (deviceType == BluetoothDevice.DEVICE_TYPE_LE) {
            return true;
        }
        if (majorDeviceClass == BluetoothClass.Device.Major.PERIPHERAL) {
            return true;
        }
        if (deviceType == BluetoothDevice.DEVICE_TYPE_CLASSIC) {
            return false;
        }
        return majorDeviceClass != BluetoothClass.Device.Major.AUDIO_VIDEO
                && majorDeviceClass != BluetoothClass.Device.Major.WEARABLE
                && majorDeviceClass != BluetoothClass.Device.Major.COMPUTER
                && majorDeviceClass != BluetoothClass.Device.Major.PHONE
                && majorDeviceClass != BluetoothClass.Device.Major.IMAGING
                && majorDeviceClass != BluetoothClass.Device.Major.TOY
                && majorDeviceClass != BluetoothClass.Device.Major.HEALTH;
    }

    /**
     * Fast path for {@link CarKeyConnections} after {@code getConnectedDevices(GATT/GATT_SERVER)}
     * has already been enumerated: avoids repeating two {@code getConnectedDevices} list copies for
     * every bonded LE/HID device on the phone.
     */
    @SuppressLint("MissingPermission")
    static boolean isOsHeldBondedLeConnected(
            BluetoothManager manager, BluetoothDevice device, int preReadType, int preReadMajorClass) {
        if (device == null) return false;
        if (manager != null) {
            try {
                if (manager.getConnectionState(device, BluetoothProfile.GATT) == BluetoothProfile.STATE_CONNECTED
                        || manager.getConnectionState(device, BluetoothProfile.GATT_SERVER) == BluetoothProfile.STATE_CONNECTED) {
                    return true;
                }
            } catch (SecurityException | IllegalArgumentException | IllegalStateException ignored) {
            }
        }
        if (isEligibleForLowEnergyAclFallback(preReadType, preReadMajorClass)) {
            return GenericKeyCarAudioMonitor.isReflectiveAclConnected(device);
        }
        return false;
    }

    @SuppressLint("MissingPermission")
    private static boolean profileConnected(BluetoothManager manager, BluetoothDevice device, int profile) {
        try {
            if (manager.getConnectionState(device, profile) == BluetoothProfile.STATE_CONNECTED) return true;
        } catch (SecurityException | IllegalArgumentException | IllegalStateException unavailable) {
            // Some phones expose only the connected device list for this profile.
        }
        try {
            return manager.getConnectedDevices(profile).contains(device);
        } catch (SecurityException | IllegalArgumentException | IllegalStateException unavailable) {
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    @Override public void start(Context context, String address, Listener listener) {
        stop(context);
        if (GalaxyKeyScan.missingPermissions(context).length != 0) {
            listener.onError("缺少附近设备权限");
            return;
        }
        try {
            observeConnection(context, address, connected -> listener.onAclStateChanged(address, connected));
            startScanning(context, address, ScanSettings.SCAN_MODE_LOW_LATENCY, (ad, sample) -> {
                listener.onAdvertisement(ad, sample);
                listener.onSample(sample);
            }, code -> listener.onError("蓝牙扫描失败（系统错误 " + code + "）"));
        } catch (SecurityException | IllegalStateException | IllegalArgumentException unavailable) {
            stop(context);
            listener.onError("蓝牙扫描不可用，请核对权限和蓝牙状态");
        }
    }

    void startScanning(Context context, String address, int mode, BiConsumer<ScanResult, Sample> samples, IntConsumer error) {
        startScanning(context, address, "", mode, samples, error);
    }

    /** Filtered scans let Android deliver results with the display off. */
    void startScanning(Context context, String address, String reconnectName, int mode,
                       BiConsumer<ScanResult, Sample> samples, IntConsumer error) {
        startScanning(context, address, reconnectName, List.of(), mode, samples, null, error);
    }

    @SuppressLint("MissingPermission")
    void startScanning(Context context, String address, String reconnectName,
                       List<ScanFilter> auxiliaryFilters, int mode,
                       BiConsumer<ScanResult, Sample> samples,
                       Consumer<ScanResult> unmatchedAuxiliary,
                       IntConsumer error) {
        stopScanning();
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        adapter = manager == null ? null : manager.getAdapter();
        scanner = adapter == null ? null : adapter.getBluetoothLeScanner();
        if (scanner == null) throw new IllegalStateException("Bluetooth scanner unavailable");
        scanCallback = new ScanCallback() {
            @Override public void onScanResult(int type, ScanResult result) {
                if (scanCallback != this || result == null || result.getDevice() == null) return;
                String seen;
                try {
                    seen = result.getDevice().getAddress();
                } catch (SecurityException denied) {
                    stopScanning();
                    error.accept(0);
                    return;
                }
                if (!address.equalsIgnoreCase(seen)
                        && !KeyReconnectDiscovery.matchesName(reconnectName, advertisedName(result))) {
                    if (unmatchedAuxiliary != null) unmatchedAuxiliary.accept(result);
                    return;
                }
                long timestamp = result.getTimestampNanos();
                long at = timestamp / 1_000_000;
                long now = SystemClock.elapsedRealtime();
                if (at > now || !scanTimestamps.newTimestamp(seen, timestamp)) return;
                samples.accept(result, new Sample(seen, result.getRssi(), at, now, "ble_scan"));
            }

            @Override public void onBatchScanResults(List<ScanResult> results) {
                if (results != null) for (var result : results) onScanResult(0, result);
            }

            @Override public void onScanFailed(int code) {
                if (scanCallback != this) return;
                KeyRuntimeHistory.INSTANCE.paused(KeyRuntimeHistory.Pause.SCAN_ERROR, SystemClock.elapsedRealtime());
                stopScanning();
                error.accept(code);
            }
        };
        var settings = new ScanSettings.Builder().setScanMode(mode).setReportDelay(0).build();
        try {
            List<ScanFilter> mergedFilters = MultiVehicleKeyStandbyRouter.appendAuxiliaryScanFilters(
                    scanFilters(address, reconnectName), auxiliaryFilters);
            scanner.startScan(mergedFilters, settings, scanCallback);
            if (scanCallback != null) KeyRuntimeHistory.INSTANCE.scan(scanTiming, mode);
        } catch (RuntimeException failed) {
            stopScanning();
            throw failed;
        }
    }

    static List<ScanFilter> scanFilters(String address, String reconnectName) {
        var bound = new ScanFilter.Builder().setDeviceAddress(address).build();
        if (reconnectName == null || reconnectName.isBlank()) return List.of(bound);
        String trimmed = reconnectName.trim();
        if (GalaxyKeyPeer.isGenericGeelyAutoName(trimmed)) {
            return List.of(
                    bound,
                    new ScanFilter.Builder().setDeviceName("GeelyAuto").build(),
                    new ScanFilter.Builder().setDeviceName("Geely_Auto").build());
        }
        return List.of(bound, new ScanFilter.Builder().setDeviceName(trimmed).build());
    }

    /**
     * Adds generic Geely names and manufacturer VIN-tail filters alongside full-name discovery so
     * Android keeps delivering rotatable-MAC primary frames while the screen is off.
     */
    static List<ScanFilter> galaxyScanFilters(String address, String reconnectName, boolean extendedFilters) {
        var bound = new ScanFilter.Builder().setDeviceAddress(address).build();
        if (reconnectName == null || reconnectName.isBlank()) return List.of(bound);
        String trimmedName = reconnectName.trim();
        List<ScanFilter> filters = new ArrayList<>();
        filters.add(bound);
        if (GalaxyKeyPeer.isGenericGeelyAutoName(trimmedName)) {
            // Starwish / Panda alternate between Geely_Auto (BLE advertisement) and GeelyAuto (GATT).
            // Always keep both spellings active even under hardware filter fallback (only 3 rules total).
            filters.add(new ScanFilter.Builder().setDeviceName("GeelyAuto").build());
            filters.add(new ScanFilter.Builder().setDeviceName("Geely_Auto").build());
            return List.copyOf(filters);
        }
        filters.add(new ScanFilter.Builder().setDeviceName(trimmedName).build());
        if (!extendedFilters) return List.copyOf(filters);
        filters.add(new ScanFilter.Builder().setDeviceName("GeelyAuto").build());
        filters.add(new ScanFilter.Builder().setDeviceName("Geely_Auto").build());
        byte[] data = galaxyManufacturerTailData(trimmedName);
        if (data != null) {
            byte[] mask = galaxyManufacturerTailMask();
            filters.add(new ScanFilter.Builder().setManufacturerData(VehicleBeaconVerifier.GEELY, data, mask).build());
            filters.add(new ScanFilter.Builder().setManufacturerData(VehicleBeaconVerifier.COMPAT, data, mask).build());
            filters.add(new ScanFilter.Builder().setManufacturerData(VehicleBeaconVerifier.LEGACY, data, mask).build());
        }
        return List.copyOf(filters);
    }

    static byte[] galaxyManufacturerTailData(String savedName) {
        String tail2 = VehicleBeaconVerifier.vinTail2(savedName);
        if (tail2.length() != 2) return null;
        return new byte[]{0, 0, 0, 0, (byte) tail2.charAt(0), (byte) tail2.charAt(1)};
    }

    static byte[] galaxyManufacturerTailMask() {
        return new byte[]{0, 0, 0, 0, (byte) 0xFF, (byte) 0xFF};
    }

    static String advertisedName(ScanResult result) {
        return result.getScanRecord() == null ? null : result.getScanRecord().getDeviceName();
    }

    static VehicleBeaconVerifier.Evaluation evaluateGalaxyBeacon(VehicleBeaconVerifier verifier, ScanResult result,
                                                                 String address, String boundName, boolean bound) {
        var record = result.getScanRecord();
        return verifier.evaluateGalaxy(address, result.getTimestampNanos(), boundName, advertisedName(result), bound,
                record == null ? null : record.getManufacturerSpecificData(VehicleBeaconVerifier.GEELY),
                record == null ? null : record.getManufacturerSpecificData(VehicleBeaconVerifier.COMPAT),
                record == null ? null : record.getManufacturerSpecificData(VehicleBeaconVerifier.LEGACY));
    }

    static VehicleBeaconVerifier.Verdict verifyGalaxyBeacon(VehicleBeaconVerifier verifier, ScanResult result,
                                                            String address, String boundName, boolean bound) {
        return evaluateGalaxyBeacon(verifier, result, address, boundName, bound).verdict();
    }

    boolean scanning() { return scanCallback != null; }

    void observeConnection(Context context, String address, Consumer<Boolean> onConnection) {
        aclConnected = isConnected(context, address);
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        aclReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                if (aclReceiver != this || intent == null) return;
                BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (device == null || !address.equalsIgnoreCase(device.getAddress())) return;
                String action = intent.getAction();
                if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
                    invalidateConnectionCache();
                    CarKeyConnections.invalidateCache();
                    aclConnected = true;
                    onConnection.accept(true);
                } else if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)) {
                    invalidateConnectionCache();
                    CarKeyConnections.invalidateCache();
                    aclConnected = false;
                    onConnection.accept(false);
                }
            }
        };
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(aclReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            context.registerReceiver(aclReceiver, filter);
        }
    }

    boolean aclConnected() { return aclConnected; }

    @SuppressLint("MissingPermission")
    @Override public void stop(Context context) {
        if (aclReceiver != null) {
            try {
                context.unregisterReceiver(aclReceiver);
            } catch (IllegalArgumentException ignored) {
                // Already unregistered.
            }
            aclReceiver = null;
        }
        stopScanning();
        invalidateConnectionCache();
        aclConnected = false;
        scanTimestamps.clear();
    }

    @SuppressLint("MissingPermission")
    void stopScanning() {
        KeyRuntimeHistory.INSTANCE.stop(scanTiming);
        ScanCallback old = scanCallback;
        scanCallback = null;
        if (scanner != null && old != null) {
            try {
                scanner.stopScan(old);
            } catch (SecurityException | IllegalStateException unavailable) {
                // Revoking permissions or turning off Bluetooth ends the scan too.
            }
        }
        scanner = null;
        adapter = null;
    }
}
