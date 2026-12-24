package com.otrong.carcontrol.phone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;

/** A bounded foreground TEST. Addresses stay in memory for deduplication within one scan. */
final class GalaxyKeyScan {
    private static final long WINDOW_MS = 30_000;
    private static final int CANDIDATE_LIMIT = 64;
    private static final int DISPLAY_LIMIT = 5;

    private record Sample(int number, int rssi, long elapsedNanos) {}

    static boolean supported(Context context) {
        return context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE);
    }

    static String[] missingPermissions(Context context) {
        String[] required = Build.VERSION.SDK_INT >= 31
                ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT}
                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        return Arrays.stream(required)
                .filter(permission -> context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED)
                .toArray(String[]::new);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final BiConsumer<String, Boolean> update;
    private final Map<String, Sample> candidates = new LinkedHashMap<>();
    private final Runnable tick = this::publishProgress;
    private long startedNanos;
    private int packets;
    private BluetoothLeScanner scanner;
    private ScanCallback callback;

    GalaxyKeyScan(Context context, BiConsumer<String, Boolean> update) {
        this.context = context;
        this.update = update;
    }

    @SuppressLint("MissingPermission")
    void start() {
        if (callback != null) return;
        packets = 0;
        if (missingPermissions(context).length != 0) {
            finish("扫描权限不可用");
            return;
        }
        try {
            BluetoothManager manager = context.getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            scanner = adapter == null ? null : adapter.getBluetoothLeScanner();
            if (scanner == null) {
                finish("蓝牙未开启或扫描不可用");
                return;
            }
            startedNanos = SystemClock.elapsedRealtimeNanos();
            callback = new ScanCallback() {
                @Override public void onScanResult(int type, ScanResult result) {
                    if (callback == this) record(result);
                }

                @Override public void onScanFailed(int errorCode) {
                    if (callback == this) finish("扫描失败（系统错误 " + errorCode + "）");
                }
            };
            scanner.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build(), callback);
            publishProgress();
        } catch (SecurityException | IllegalStateException unavailable) {
            finish("扫描不可用，请核对蓝牙和系统权限");
        }
    }

    void stop() {
        if (callback != null) finish("扫描已停止");
    }

    @SuppressLint("MissingPermission")
    private void record(ScanResult result) {
        long at = result.getTimestampNanos();
        if (at < startedNanos || result.getDevice() == null) return;
        String address;
        try {
            address = result.getDevice().getAddress();
        } catch (SecurityException revoked) {
            finish("扫描权限已撤销");
            return;
        }
        Sample previous = candidates.get(address);
        if (previous != null && at <= previous.elapsedNanos()) return;
        if (previous == null && candidates.size() >= CANDIDATE_LIMIT) return;
        int number = previous == null ? candidates.size() + 1 : previous.number();
        candidates.put(address, new Sample(number, result.getRssi(), at));
        packets++;
    }

    private void publishProgress() {
        if (callback == null) return;
        if (missingPermissions(context).length != 0) {
            finish("扫描权限已撤销");
            return;
        }
        long elapsedMs = (SystemClock.elapsedRealtimeNanos() - startedNanos) / 1_000_000;
        if (elapsedMs >= WINDOW_MS) {
            finish("扫描完成");
            return;
        }
        update.accept(format("正在扫描 · 剩余 " + ((WINDOW_MS - elapsedMs + 999) / 1_000) + " 秒"), false);
        main.postDelayed(tick, 1_000);
    }

    @SuppressLint("MissingPermission")
    private void finish(String status) {
        main.removeCallbacks(tick);
        ScanCallback stopping = callback;
        callback = null;
        if (scanner != null && stopping != null) {
            try {
                scanner.stopScan(stopping);
            } catch (SecurityException | IllegalStateException unavailable) {
                // Revoking access or turning Bluetooth off also ends the system scan.
            }
        }
        scanner = null;
        String summary = format(status);
        candidates.clear();
        update.accept(summary, true);
    }

    private String format(String status) {
        long now = SystemClock.elapsedRealtimeNanos();
        StringBuilder output = new StringBuilder(status).append("\n观察到 ").append(candidates.size())
                .append(" 个匿名候选 · ").append(packets).append(" 条样本");
        candidates.values().stream().sorted(Comparator.comparingLong(Sample::elapsedNanos).reversed())
                .limit(DISPLAY_LIMIT).forEach(sample -> output.append("\n候选 ").append(sample.number())
                        .append(" · ").append(KeySetupAdvisor.shortMeterHint(sample.rssi()))
                        .append(" (").append(sample.rssi()).append(" dBm) · ")
                        .append(Math.max(0, now - sample.elapsedNanos()) / 1_000_000_000).append(" 秒前"));
        return output.toString();
    }
}
