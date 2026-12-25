package com.otrong.carcontrol.installer;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;

import java.util.Collection;
import java.util.function.Consumer;

import io.github.muntashirakon.adb.android.AdbUsb;

/**
 * Monitors USB OTG charging-cradle connections and requests Android USB Host permission for direct
 * cable-based Watch APK installation (eliminating third-party OTG ADB apps on domestic OPPO watches).
 */
final class WatchUsbHelper {
    static final String ACTION_USB_PERMISSION = "com.otrong.carcontrol.installer.USB_PERMISSION";

    enum State {
        NONE,
        ATTACHED_NO_ADB,
        ADB_READY
    }

    record Snapshot(State state, UsbDevice adbDevice, String deviceLabel) {}

    interface Listener {
        void onUsbStateChanged(Snapshot snapshot);
    }

    private final Activity activity;
    private final UsbManager usbManager;
    private final Listener listener;
    private boolean registered;
    private String pendingDeviceName;
    private Consumer<UsbDevice> pendingGranted;
    private Runnable pendingDenied;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)
                    || UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                notifySnapshot();
                return;
            }
            if (ACTION_USB_PERMISSION.equals(action)) {
                UsbDevice device = extractDevice(intent);
                boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                        || (device != null && usbManager != null && usbManager.hasPermission(device));
                Consumer<UsbDevice> ok = pendingGranted;
                Runnable denied = pendingDenied;
                String expected = pendingDeviceName;
                if (device != null && expected != null && !expected.equals(device.getDeviceName())) {
                    return;
                }
                pendingGranted = null;
                pendingDenied = null;
                pendingDeviceName = null;
                notifySnapshot();
                if (granted && device != null && ok != null) {
                    ok.accept(device);
                } else if (denied != null) {
                    denied.run();
                }
            }
        }
    };

    WatchUsbHelper(Activity activity, Listener listener) {
        this.activity = activity;
        this.usbManager = (UsbManager) activity.getSystemService(Context.USB_SERVICE);
        this.listener = listener;
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    void start() {
        if (registered || usbManager == null) {
            notifySnapshot();
            return;
        }
        IntentFilter filter = new IntentFilter();
        filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        filter.addAction(ACTION_USB_PERMISSION);
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            activity.registerReceiver(receiver, filter);
        }
        registered = true;
        notifySnapshot();
    }

    void stop() {
        pendingGranted = null;
        pendingDenied = null;
        pendingDeviceName = null;
        if (!registered) return;
        registered = false;
        try {
            activity.unregisterReceiver(receiver);
        } catch (IllegalArgumentException ignored) {
        }
    }

    Snapshot currentSnapshot() {
        if (usbManager == null) return new Snapshot(State.NONE, null, "");
        try {
            return inspectDevices(usbManager.getDeviceList().values());
        } catch (RuntimeException unavailable) {
            return new Snapshot(State.NONE, null, "");
        }
    }

    void notifySnapshot() {
        listener.onUsbStateChanged(currentSnapshot());
    }

    void withPermittedDevice(Consumer<UsbDevice> onGranted, Runnable onDenied, Runnable onMissing) {
        Snapshot snapshot = currentSnapshot();
        if (snapshot.state() != State.ADB_READY || snapshot.adbDevice() == null || usbManager == null) {
            if (onMissing != null) onMissing.run();
            return;
        }
        UsbDevice target = snapshot.adbDevice();
        if (usbManager.hasPermission(target)) {
            onGranted.accept(target);
            return;
        }
        pendingDeviceName = target.getDeviceName();
        pendingGranted = onGranted;
        pendingDenied = onDenied;
        Intent permIntent = new Intent(ACTION_USB_PERMISSION).setPackage(activity.getPackageName());
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        PendingIntent pi = PendingIntent.getBroadcast(activity, 0, permIntent, flags);
        usbManager.requestPermission(target, pi);
    }

    static Snapshot inspectDevices(Collection<UsbDevice> devices) {
        if (devices == null || devices.isEmpty()) {
            return new Snapshot(State.NONE, null, "");
        }
        UsbDevice nonAdbCandidate = null;
        for (UsbDevice device : devices) {
            if (device == null) continue;
            if (AdbUsb.isAdbDevice(device)) {
                return new Snapshot(State.ADB_READY, device, formatDeviceLabel(device));
            }
            if (device.getDeviceClass() != UsbConstants.USB_CLASS_HUB && nonAdbCandidate == null) {
                nonAdbCandidate = device;
            }
        }
        if (nonAdbCandidate != null) {
            return new Snapshot(State.ATTACHED_NO_ADB, null, formatDeviceLabel(nonAdbCandidate));
        }
        return new Snapshot(State.NONE, null, "");
    }

    static String formatDeviceLabel(UsbDevice device) {
        if (device == null) return "";
        String product = safeTrim(device.getProductName());
        String manufacturer = safeTrim(device.getManufacturerName());
        if (!product.isEmpty()) {
            if (!manufacturer.isEmpty() && !product.toLowerCase().startsWith(manufacturer.toLowerCase())) {
                return manufacturer + " " + product;
            }
            return product;
        }
        if (!manufacturer.isEmpty()) return manufacturer;
        return String.format("USB %04x:%04x", device.getVendorId(), device.getProductId());
    }

    private static String safeTrim(String text) {
        return text == null ? "" : text.trim();
    }

    @SuppressWarnings("deprecation")
    private static UsbDevice extractDevice(Intent intent) {
        return Build.VERSION.SDK_INT >= 33
                ? intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice.class)
                : intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
    }
}
