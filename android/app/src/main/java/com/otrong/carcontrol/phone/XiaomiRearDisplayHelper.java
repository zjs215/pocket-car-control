package com.otrong.carcontrol.phone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AppOpsManager;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;
import android.view.Display;

import java.lang.reflect.Method;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Hardware rear-display tracker and HyperOS environment readiness inspector for Xiaomi 17 Pro /
 * 18 Pro series rear-screen car control cards.
 */
final class XiaomiRearDisplayHelper implements DisplayManager.DisplayListener {

    private static final int MIUI_OP_AUTO_START = 10008;
    private static final Uri FOCUS_PROVIDER_URI = Uri.parse("content://miui.statusbar.notification.public");
    private static final ComponentName MIUI_AUTOSTART_COMPONENT = new ComponentName(
            "com.miui.securitycenter",
            "com.miui.permcenter.autostart.AutoStartManagementActivity");

    record EnvironmentHealth(
            boolean isXiaomiDevice,
            boolean hasHardwareRearDisplay,
            int rearDisplayId,
            boolean rearDisplayActive,
            boolean notificationsAllowed,
            Boolean focusAllowed,
            Boolean autostartAllowed,
            boolean batteryUnrestricted) {

        boolean allCriticalReady() {
            return notificationsAllowed
                    && !Boolean.FALSE.equals(focusAllowed)
                    && !Boolean.FALSE.equals(autostartAllowed)
                    && batteryUnrestricted;
        }

        String summaryLine() {
            StringBuilder sb = new StringBuilder();
            sb.append("通知 ").append(notificationsAllowed ? "✓" : "待开启");
            if (focusAllowed != null) {
                sb.append(" · 焦点 ").append(focusAllowed ? "✓" : "待开启");
            }
            if (autostartAllowed != null) {
                sb.append(" · 自启动 ").append(autostartAllowed ? "✓" : "待开启");
            }
            sb.append(" · 省电 ").append(batteryUnrestricted ? "无限制✓" : "待设无限制");
            return sb.toString();
        }
    }

    private final Context appContext;
    private final DisplayManager displayManager;
    private final Handler mainHandler;
    private final Runnable onRearDisplayStateChanged;
    private final ExecutorService probeExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "xiaomi-rear-env");
        t.setDaemon(true);
        return t;
    });

    private volatile int matchedRearDisplayId = -1;
    private volatile int lastDisplayState = Display.STATE_UNKNOWN;
    private volatile Boolean cachedFocusAllowed;
    private volatile long lastFocusProbeWallMs;
    private boolean registered;

    XiaomiRearDisplayHelper(Context context, Handler mainHandler, Runnable onRearDisplayStateChanged) {
        this.appContext = context.getApplicationContext();
        this.displayManager = this.appContext.getSystemService(DisplayManager.class);
        this.mainHandler = mainHandler == null ? new Handler(Looper.getMainLooper()) : mainHandler;
        this.onRearDisplayStateChanged = onRearDisplayStateChanged == null ? () -> {} : onRearDisplayStateChanged;
        refreshMatchedDisplay();
    }

    void startListening() {
        if (registered || displayManager == null) return;
        registered = true;
        displayManager.registerDisplayListener(this, mainHandler);
        refreshMatchedDisplay();
        refreshFocusPermissionAsync(null);
    }

    void stopListening() {
        if (!registered || displayManager == null) return;
        registered = false;
        displayManager.unregisterDisplayListener(this);
    }

    boolean hasHardwareRearDisplay() {
        refreshMatchedDisplay();
        return matchedRearDisplayId > Display.DEFAULT_DISPLAY;
    }

    int rearDisplayId() {
        return matchedRearDisplayId;
    }

    /**
     * Returns {@code true} when the rear display is actively lit ({@code STATE_ON}) or when no
     * rear display is present (fail-open for preview testing). Returns {@code false} in OFF/DOZE.
     */
    boolean isRearDisplayInteractive() {
        int id = matchedRearDisplayId;
        if (id <= Display.DEFAULT_DISPLAY || displayManager == null) return true;
        Display d = displayManager.getDisplay(id);
        if (d == null) return false;
        lastDisplayState = d.getState();
        return XiaomiRearScreenModel.isRearDisplayStateInteractive(lastDisplayState);
    }

    private void refreshMatchedDisplay() {
        if (displayManager == null) {
            matchedRearDisplayId = -1;
            return;
        }
        Display def = displayManager.getDisplay(Display.DEFAULT_DISPLAY);
        String defName = def == null ? null : def.getName();
        int foundId = -1;
        int foundState = Display.STATE_UNKNOWN;
        Display[] all = displayManager.getDisplays();
        if (all != null) {
            for (Display d : all) {
                if (d != null && XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                        d.getDisplayId(), d.getName(), d.getFlags(), defName)) {
                    foundId = d.getDisplayId();
                    foundState = d.getState();
                    break;
                }
            }
        }
        matchedRearDisplayId = foundId;
        lastDisplayState = foundState;
    }

    @Override
    public void onDisplayAdded(int displayId) {
        refreshMatchedDisplay();
        onRearDisplayStateChanged.run();
    }

    @Override
    public void onDisplayRemoved(int displayId) {
        refreshMatchedDisplay();
        onRearDisplayStateChanged.run();
    }

    @Override
    public void onDisplayChanged(int displayId) {
        if (displayId != matchedRearDisplayId && matchedRearDisplayId != -1) return;
        boolean prevActive = XiaomiRearScreenModel.isRearDisplayStateInteractive(lastDisplayState);
        refreshMatchedDisplay();
        boolean nowActive = XiaomiRearScreenModel.isRearDisplayStateInteractive(lastDisplayState);
        if (prevActive != nowActive) {
            onRearDisplayStateChanged.run();
        }
    }

    void refreshFocusPermissionAsync(Runnable onCompleteMain) {
        long now = System.currentTimeMillis();
        if (now - lastFocusProbeWallMs < 3_000L && cachedFocusAllowed != null) {
            if (onCompleteMain != null) mainHandler.post(onCompleteMain);
            return;
        }
        lastFocusProbeWallMs = now;
        probeExecutor.execute(() -> {
            Boolean result = queryMiuiCanShowFocus(appContext);
            cachedFocusAllowed = result;
            if (onCompleteMain != null) {
                mainHandler.post(onCompleteMain);
            }
        });
    }

    EnvironmentHealth inspectEnvironment() {
        boolean xiaomi = XiaomiRearScreenModel.isXiaomiManufacturer(Build.MANUFACTURER, Build.BRAND);
        boolean hasRear = hasHardwareRearDisplay();
        boolean rearActive = isRearDisplayInteractive();
        boolean notifOk = canPostNotifications(appContext);
        Boolean autostart = xiaomi ? queryMiuiAutostartAllowed(appContext) : null;
        boolean batteryFree = isIgnoringBatteryOptimizations(appContext);
        return new EnvironmentHealth(
                xiaomi,
                hasRear,
                matchedRearDisplayId,
                rearActive,
                notifOk,
                cachedFocusAllowed,
                autostart,
                batteryFree);
    }

    static boolean canPostNotifications(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        return nm != null && nm.areNotificationsEnabled();
    }

    static boolean isIgnoringBatteryOptimizations(Context context) {
        if (context == null) return false;
        PowerManager pm = context.getSystemService(PowerManager.class);
        return pm != null && pm.isIgnoringBatteryOptimizations(context.getPackageName());
    }

    private static Boolean queryMiuiCanShowFocus(Context context) {
        try {
            Bundle args = new Bundle();
            args.putString("package", context.getPackageName());
            Bundle reply = context.getContentResolver().call(
                    FOCUS_PROVIDER_URI, "canShowFocus", null, args);
            if (reply != null && reply.containsKey("canShowFocus")) {
                return reply.getBoolean("canShowFocus");
            }
        } catch (RuntimeException ignored) {
            // Non-HyperOS or provider absent.
        }
        return null;
    }

    private static Boolean queryMiuiAutostartAllowed(Context context) {
        try {
            AppOpsManager ops = context.getSystemService(AppOpsManager.class);
            if (ops == null) return null;
            Method checkOp = AppOpsManager.class.getMethod(
                    "checkOpNoThrow", int.class, int.class, String.class);
            Object mode = checkOp.invoke(ops, MIUI_OP_AUTO_START, Process.myUid(), context.getPackageName());
            if (mode instanceof Integer code) {
                return code == AppOpsManager.MODE_ALLOWED;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Hidden API restricted on some ROM builds; fail gracefully.
        }
        return null;
    }

    static void openNotificationSettings(Context context) {
        if (context == null) return;
        Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!tryStart(context, intent)) {
            openAppDetails(context);
        }
    }

    static void openAutostartSettings(Context context) {
        if (context == null) return;
        Intent miui = new Intent()
                .setComponent(MIUI_AUTOSTART_COMPONENT)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!tryStart(context, miui)) {
            openAppDetails(context);
        }
    }

    @SuppressLint("BatteryLife")
    static void openBatterySettings(Context context) {
        if (context == null) return;
        if (!isIgnoringBatteryOptimizations(context)) {
            Intent req = new Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.fromParts("package", context.getPackageName(), null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (tryStart(context, req)) return;
        }
        openAppDetails(context);
    }

    static void openAppDetails(Context context) {
        if (context == null) return;
        Intent details = new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.getPackageName(), null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        tryStart(context, details);
    }

    private static boolean tryStart(Context context, Intent intent) {
        try {
            context.startActivity(intent);
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }
}
