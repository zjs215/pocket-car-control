package com.otrong.carcontrol.phone;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.util.function.Consumer;

public class MiHomeNotificationListener extends NotificationListenerService {
    static final long REBIND_COOLDOWN_MS = 15_000L;
    static final long RECOVERY_COOLDOWN_MS = 5 * 60_000L;
    static final long ESCALATE_TOGGLE_DELAY_MS = 1_200L;
    static final long COMPONENT_TOGGLE_DISABLE_MS = 450L;
    private static final long FORCE_RECOVER_SETTLE_MS = 750L;

    private static MiHomeNotificationListener bound;
    private static Handler mainHandler;
    private static long lastRebindMs = -1L;
    private static long lastRecoveryMs = -1L;
    private static boolean toggleInFlight;
    private static boolean escalationScheduled;
    private boolean readingGalaxyKey;

    private static Handler mainHandler() {
        if (mainHandler == null) mainHandler = new Handler(Looper.getMainLooper());
        return mainHandler;
    }

    private static ComponentName componentName(Context context) {
        return new ComponentName(context, com.garage.bandcontrol.MiHomeNotificationListener.class);
    }

    static boolean hasAccess(Context context) {
        var manager = context.getSystemService(NotificationManager.class);
        return manager != null && manager.isNotificationListenerAccessGranted(componentName(context));
    }

    static boolean needsEnableRepair(int componentEnabledState, boolean inFlight) {
        return !inFlight && componentEnabledState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
    }

    static void ensureComponentEnabled(Context context) {
        if (context == null || toggleInFlight) return;
        ComponentName component = componentName(context);
        try {
            PackageManager pm = context.getPackageManager();
            if (needsEnableRepair(pm.getComponentEnabledSetting(component), toggleInFlight)) {
                pm.setComponentEnabledSetting(component,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
            }
        } catch (RuntimeException ignored) {
        }
    }

    static void syncBinding(GarageApp app) {
        ensureComponentEnabled(app);
        MiHomeNotificationListener current = bound;
        if (current != null) {
            current.syncGalaxyKey();
            return;
        }
        recoverIfNeeded(app);
    }

    static void recoverIfNeeded(GarageApp app) {
        ensureComponentEnabled(app);
        if (bound != null || toggleInFlight || !app.needsNotificationListener()) return;
        if (!hasAccess(app)) {
            ShizukuPermissionHealer.tryHealNotificationListenerAccess(app);
            if (!hasAccess(app)) return;
        }
        long now = SystemClock.elapsedRealtime();
        ComponentName component = componentName(app);
        if (canRebind(now, lastRebindMs)) {
            lastRebindMs = now;
            try {
                requestRebind(component);
                app.appendEvent("通知监听恢复", "已请求系统重新绑定", false);
            } catch (RuntimeException unavailable) {
                app.appendEvent("通知监听恢复", "系统未接受恢复请求", true);
            }
        }
        scheduleToggleEscalation(app);
    }

    static void forceRecover(GarageApp app, Runnable onFinished) {
        ensureComponentEnabled(app);
        if (bound != null || !hasAccess(app)) {
            if (onFinished != null) onFinished.run();
            return;
        }
        if (toggleInFlight) {
            if (onFinished != null) {
                mainHandler().postDelayed(onFinished, COMPONENT_TOGGLE_DISABLE_MS + FORCE_RECOVER_SETTLE_MS);
            }
            return;
        }
        startAsyncComponentToggle(app, SystemClock.elapsedRealtime(), () -> {
            if (onFinished != null) mainHandler().postDelayed(onFinished, FORCE_RECOVER_SETTLE_MS);
        });
    }

    static boolean canRebind(long nowElapsedMs, long lastAttemptElapsedMs) {
        return lastAttemptElapsedMs < 0L || nowElapsedMs - lastAttemptElapsedMs >= REBIND_COOLDOWN_MS;
    }

    static boolean canRecover(long nowElapsedMs, long lastAttemptElapsedMs) {
        return lastAttemptElapsedMs < 0L || nowElapsedMs - lastAttemptElapsedMs >= RECOVERY_COOLDOWN_MS;
    }

    private static void scheduleToggleEscalation(GarageApp app) {
        if (escalationScheduled || !canRecover(SystemClock.elapsedRealtime(), lastRecoveryMs)) return;
        escalationScheduled = true;
        mainHandler().postDelayed(() -> {
            escalationScheduled = false;
            long now = SystemClock.elapsedRealtime();
            if (bound != null || toggleInFlight || !app.needsNotificationListener() || !hasAccess(app)
                    || !canRecover(now, lastRecoveryMs)) return;
            startAsyncComponentToggle(app, now, null);
        }, ESCALATE_TOGGLE_DELAY_MS);
    }

    static boolean runToggleSequence(boolean alreadyInFlight,
                                     Runnable disableStep,
                                     Consumer<Runnable> postDelayedEnable,
                                     Runnable enableAndRebindStep) {
        if (alreadyInFlight) return false;
        disableStep.run();
        postDelayedEnable.accept(enableAndRebindStep);
        return true;
    }

    private static void startAsyncComponentToggle(GarageApp app, long nowElapsedMs, Runnable onFinished) {
        ComponentName component = componentName(app);
        PackageManager pm = app.getPackageManager();
        try {
            boolean started = runToggleSequence(toggleInFlight, () -> {
                lastRecoveryMs = nowElapsedMs;
                lastRebindMs = nowElapsedMs;
                pm.setComponentEnabledSetting(component,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
                toggleInFlight = true;
            }, enableStep -> mainHandler().postDelayed(enableStep, COMPONENT_TOGGLE_DISABLE_MS), () -> {
                try {
                    pm.setComponentEnabledSetting(component,
                            PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
                    toggleInFlight = false;
                    if (bound == null && app.needsNotificationListener() && hasAccess(app)) {
                        requestRebind(component);
                    }
                    app.appendEvent("通知监听恢复", "已重新启用监听组件", false);
                } catch (RuntimeException unavailable) {
                    toggleInFlight = false;
                    app.appendEvent("通知监听恢复", "系统未接受恢复请求", true);
                }
                if (onFinished != null) onFinished.run();
            });
            if (!started && onFinished != null) onFinished.run();
        } catch (RuntimeException unavailable) {
            toggleInFlight = false;
            app.appendEvent("通知监听恢复", "系统未接受恢复请求", true);
            if (onFinished != null) onFinished.run();
        }
    }

    @Override public void onListenerConnected() {
        bound = this;
        app().setVoiceListenerConnected(true);
        app().tryResumeWearCommunication();
        syncGalaxyKey();
    }

    private void syncGalaxyKey() {
        boolean needed = app().usesGalaxyKeyNotifications();
        if (readingGalaxyKey == needed) return;
        readingGalaxyKey = needed;
        if (needed) refreshGalaxyKeyNotifications();
        else app().galaxyKeyNotifications.clear();
    }

    static void refreshGalaxyKeyNotifications() {
        MiHomeNotificationListener current = bound;
        if (current == null || !current.readingGalaxyKey || !current.app().usesGalaxyKeyNotifications()) return;
        current.refreshKeyNotifications(current.app().galaxyKeyNotifications);
    }

    /** Optional identity evidence from an already enabled listener. Does not dispatch notification actions. */
    static boolean identifiesCurrentKeyPeer(BrandConfig brand, String address) {
        MiHomeNotificationListener listener = bound;
        if (listener == null || !listener.app().voiceListenerConnected() || listener.app().brand != brand) return false;
        var notices = new OfficialKeyNotifications(brand.packageName);
        listener.refreshKeyNotifications(notices);
        return notices.identifies(address, System.currentTimeMillis());
    }

    private void refreshKeyNotifications(OfficialKeyNotifications notices) {
        try {
            StatusBarNotification[] active = getActiveNotifications();
            notices.clear();
            if (active != null) {
                for (StatusBarNotification notice : active) notices.update(this, notice);
            }
        } catch (SecurityException | IllegalStateException unavailable) {
            notices.clear();
        }
    }

    @Override public void onListenerDisconnected() {
        clearBinding();
        recoverIfNeeded(app());
    }

    @Override public void onDestroy() {
        clearBinding();
        super.onDestroy();
    }

    private void clearBinding() {
        if (bound != this) return;
        bound = null;
        readingGalaxyKey = false;
        app().galaxyKeyNotifications.clear();
        app().setVoiceListenerConnected(false);
    }

    static boolean shouldDismissHandledMiHomeNotification(boolean handled,
                                                          String sourcePackage,
                                                          boolean clearable,
                                                          boolean autoDismissEnabled) {
        return handled && autoDismissEnabled && clearable && MiHomeVoice.isSource(sourcePackage);
    }

    @Override public void onNotificationPosted(StatusBarNotification posted) {
        if (bound != this) return;
        GarageApp app = app();
        String source = posted.getPackageName();
        if (BrandConfig.LYNKCO.packageName.equals(source) && app.brand == BrandConfig.LYNKCO) {
            app.lynkKey.verifyCurrentOfficialPeer();
            return;
        }
        String activeKeyNoticePkg = app.galaxyKeyNotifications.rule().packageName();
        if (!activeKeyNoticePkg.isEmpty() && activeKeyNoticePkg.equals(source)) {
            if (readingGalaxyKey && app.usesGalaxyKeyNotifications()) {
                boolean wasReady = app.galaxyKeyNotifications.ready();
                app.galaxyKeyNotifications.update(this, posted);
                GalaxyProximity key = app.loadedCarKey();
                if (key != null && app.galaxyKeyNotifications.ready()
                        && (!wasReady || key.isWaitingForAddressConfirmation())) {
                    key.recheckMonitoring();
                }
            }
            return;
        }
        if (!app.listensForVoice(source)) return;
        if (OppoVoiceAdapter.PACKAGE.equals(source) && Build.VERSION.SDK_INT >= 29
                && (!source.equals(posted.getOpPkg()) || !ModuleRegistry.Voice.OPPO.matchesUid(this, posted.getUid()))) return;
        Notification notification = posted.getNotification();
        Bundle extras = notification.extras;
        if (extras == null || (notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        boolean handled = app.onVoiceNotification(new VoiceAdapter.Notice(source, posted.getKey(), posted.getPostTime(),
                extras.getCharSequence(Notification.EXTRA_TEXT), extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
                extras.getCharSequence(Notification.EXTRA_TITLE)));
        if (shouldDismissHandledMiHomeNotification(handled, source, posted.isClearable(),
                app.miHomeAutoDismissNotification())) {
            dismissHandledMiHomeNotification(posted);
        }
    }

    private void dismissHandledMiHomeNotification(StatusBarNotification posted) {
        String key = posted.getKey();
        try {
            StatusBarNotification[] active = getActiveNotifications(new String[]{key});
            // A replacement can reuse the same key while the command is being handled.
            if (active != null && active.length == 1 && active[0].getPostTime() == posted.getPostTime()) {
                cancelNotification(key);
            }
        } catch (SecurityException | IllegalStateException unavailable) {
            Log.w("MiHomeNotification", "Unable to dismiss processed Mi Home notification", unavailable);
        }
    }

    @Override public void onNotificationRemoved(StatusBarNotification removed) {
        if (bound != this) return;
        String source = removed.getPackageName();
        String activeKeyNoticePkg = app().galaxyKeyNotifications.rule().packageName();
        if (readingGalaxyKey && !activeKeyNoticePkg.isEmpty() && activeKeyNoticePkg.equals(source)) {
            app().galaxyKeyNotifications.remove(removed.getKey());
        }
    }

    private GarageApp app() { return (GarageApp) getApplication(); }
}
