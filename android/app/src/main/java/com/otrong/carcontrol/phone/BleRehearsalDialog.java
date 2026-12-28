package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Foreground-only, address-filtered observation. No connection, service or control handle. */
final class BleRehearsalDialog {
    static final String DIALOG_TITLE = "无感钥匙演练 · 只读";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final BleKeyRehearsal session;
    private final BooleanSupplier stillAllowed;
    private final Supplier<BleKeyRehearsal.Conditions> conditions;
    private final AlertDialog dialog;
    private BluetoothLeScanner scanner;
    private final Runnable update = this::tick;
    private final ScanCallback callback = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult result) {
            if (result == null) return;
            int rssi = result.getRssi();
            long at = result.getTimestampNanos() / 1_000_000L;
            main.post(() -> {
                if (!session.active()) return;
                if (!stillAllowed.getAsBoolean()) {
                    finish("监测或座驾状态已变化，演练结束");
                    return;
                }
                session.sample(rssi, at, SystemClock.elapsedRealtime(), conditions);
                if (!session.active()) finish("演练结束");
            });
        }
        @Override public void onScanFailed(int errorCode) {
            main.post(() -> finish("系统未能开始扫描，请稍后重试"));
        }
    };

    BleRehearsalDialog(ThemeDialogs dialogs, BleKeyRehearsal session, BooleanSupplier stillAllowed,
                       Supplier<BleKeyRehearsal.Conditions> conditions) {
        this.session = session;
        this.stillAllowed = stillAllowed;
        this.conditions = conditions;
        dialog = dialogs.builder().setTitle(DIALOG_TITLE)
                .setMessage(session.summary(SystemClock.elapsedRealtime()))
                .setPositiveButton("结束并回看", null).setNegativeButton("关闭", null).create();
        dialog.setOnDismissListener(ignored -> finish("已结束"));
    }

    @SuppressLint("MissingPermission")
    void show(Activity activity, String address) {
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> finish("已手动结束"));
        if (!GalaxyKeyAddresses.isValidAddress(address) || !stillAllowed.getAsBoolean()
                || GalaxyKeyScan.missingPermissions(activity).length > 0) {
            finish("请核对钥匙绑定、监测开关和蓝牙权限");
            return;
        }
        try {
            var manager = activity.getSystemService(BluetoothManager.class);
            var adapter = manager == null ? null : manager.getAdapter();
            scanner = adapter == null ? null : adapter.getBluetoothLeScanner();
            if (scanner == null) {
                finish("请打开手机蓝牙后重试");
                return;
            }
            ScanFilter filter = new ScanFilter.Builder().setDeviceAddress(address.toUpperCase(Locale.ROOT)).build();
            ScanSettings settings = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .setReportDelay(0).build();
            scanner.startScan(List.of(filter), settings, callback);
            tick();
        } catch (RuntimeException unavailable) {
            finish("无法读取钥匙广播，请检查蓝牙和附近设备权限");
        }
    }

    private void tick() {
        long now = SystemClock.elapsedRealtime();
        session.tick(now);
        if (!session.active() || !stillAllowed.getAsBoolean()) {
            finish("监测或座驾状态已变化，演练结束");
            return;
        }
        dialog.setMessage(session.summary(now));
        main.postDelayed(update, 500);
    }

    @SuppressLint("MissingPermission")
    private void finish(String reason) {
        session.stop(reason);
        main.removeCallbacks(update);
        if (scanner != null) {
            try { scanner.stopScan(callback); }
            catch (RuntimeException ignored) { /* Bluetooth may already be off. */ }
            scanner = null;
        }
        if (dialog.isShowing()) {
            dialog.setMessage(session.summary(SystemClock.elapsedRealtime()));
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        }
    }

    void dismiss() {
        finish("已退出演练");
        dialog.dismiss();
    }
}
