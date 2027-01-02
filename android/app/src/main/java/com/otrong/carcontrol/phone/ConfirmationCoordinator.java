package com.otrong.carcontrol.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.SystemClock;

import java.util.List;
import java.util.Map;

/** Owns the v1 wearable tickets and the phone confirmation lifecycle. */
final class ConfirmationCoordinator {
    private static final int MI_HOME_NOTICE = 3;
    private static final String MI_HOME_CHANNEL = "voice_control_confirmation";
    private static final long MI_HOME_TIMEOUT_MS = 30_000;
    private static final int OPPO_NOTICE = 4;
    private static final String OPPO_CHANNEL = "oppo_voice_trial";

    record Settings(boolean wearable, boolean voice, boolean automation) {
        Settings(boolean wearable, boolean voice) {
            this(wearable, voice, false);
        }
    }
    record Change(CarAction action, BrandAdapter.Target target, Settings settings) {}
    record VoiceConfirmation(String id, BrandConfig brand, CarAction action, String targetKey,
                             String title, LynkConfirmation toggle, long expiresAt) {}
    record OppoPage(String id, BrandConfig brand, long expiresAt) {}

    private final GarageApp app;
    private final SharedPreferences prefs;
    private final Handler main;
    private final Confirmation wearable = new Confirmation();
    private final Runnable miHomeTimeout = this::expireMiHome;
    private final Runnable oppoTimeout = this::expireOppo;
    private VoiceConfirmation miHome;
    private OppoPage oppoPage;

    ConfirmationCoordinator(GarageApp app, SharedPreferences prefs, Handler main) {
        this.app = app;
        this.prefs = prefs;
        this.main = main;
    }

    String prepare(WearTransport.Session session, CarAction action, BrandAdapter.Target target) {
        return wearable.prepare(session.confirmationKey(), action, target.key(), SystemClock.elapsedRealtime());
    }

    boolean consume(WearTransport.Session session, CarAction action, String token, String key) {
        return wearable.consume(session.confirmationKey(), action, token, key, SystemClock.elapsedRealtime());
    }

    void cancel(WearTransport.Session session, String token) {
        wearable.cancel(session.confirmationKey(), token);
    }

    void disconnect(WearTransport.Session session) {
        wearable.disconnect(session.confirmationKey());
    }

    void clearWearable() { wearable.clear(); }

    String currentWearableToken(WearTransport.Session session) {
        return wearable.currentToken(session.confirmationKey());
    }

    CarAction currentWearableAction(WearTransport.Session session) {
        return wearable.currentAction(session.confirmationKey());
    }

    String currentWearableTarget(WearTransport.Session session) {
        return wearable.currentTarget(session.confirmationKey());
    }

    static String confirmationKey(BrandConfig brand, CarAction action, BrandAdapter.Target target) {
        String key = "confirm." + brand.id + "." + action.id;
        if (brand != BrandConfig.LYNKCO) return key;
        String function = target.lockState();
        if (target.isLynkLock()) function = "车锁";
        else if (target.isLynkWindow()) function = "车窗";
        else if (target.isLynkTrunk()) function = "后备箱";
        else if (function.isEmpty()) {
            function = target.lynkIcon() == null ? target.fingerprint() : target.lynkIcon().category;
        }
        return key + "." + target.slot() + "." + function;
    }

    private String confirmationKey(CarAction action, BrandAdapter.Target target) {
        return confirmationKey(app.brand, action, target);
    }

    static boolean isStatelessQuickAction(CarAction action, BrandAdapter.Target target) {
        return isStatelessQuickAction(null, action, target);
    }

    static boolean isStatelessQuickAction(BrandConfig brand, CarAction action, BrandAdapter.Target target) {
        CarAction canonical = brand == null ? action : brand.canonicalControlAction(action);
        return canonical == CarAction.FIND || (target != null && target.isLynkFind());
    }

    static boolean defaultWearable(BrandConfig brand, CarAction action, BrandAdapter.Target target) {
        return !isStatelessQuickAction(brand, action, target);
    }

    static boolean defaultVoice(BrandConfig brand) {
        return false;
    }

    /**
     * High-risk physical opening and propulsion actions default to requiring secondary phone
     * confirmation on NFC / external automation triggers, while routine tap actions (lock/unlock,
     * climate, defrost, find car, charge port, sentry) dispatch directly after token + keyguard checks.
     */
    static boolean isHighRiskAutomationAction(BrandConfig brand, CarAction action, BrandAdapter.Target target) {
        if (action == null) return true;
        if (brand == BrandConfig.LYNKCO
                || action == CarAction.LYNK_UNLOCK
                || action == CarAction.LYNK_WINDOW
                || action == CarAction.LYNK_KJCK
                || action == CarAction.LYNK_CCQK) {
            if (target == null) return true;
            return switch (target.category()) {
                case TRUNK, ENGINE, WINDOW, SUNROOF, OTHER -> true;
                default -> false;
            };
        }
        CarAction effective = brand == null ? action : brand.canonicalControlAction(action);
        return switch (effective) {
            case TRUNK, LI_FRUNK, LI_LEFT, LI_RIGHT, ENGINE, LI_REMOTE,
                    WINDOW_VENT, WINDOW_OPEN, WINDOW_TOGGLE, SUNROOF -> true;
            default -> false;
        };
    }

    static boolean defaultAutomation(BrandConfig brand, CarAction action, BrandAdapter.Target target) {
        return isHighRiskAutomationAction(brand, action, target);
    }

    static String strictRefreshKey(BrandConfig brand) {
        return "confirm." + brand.id + ".strict_refresh";
    }

    static boolean readStrictRefresh(SharedPreferences prefs, BrandConfig brand) {
        return prefs.getBoolean(strictRefreshKey(brand), false);
    }

    boolean strictRefreshEnabled() {
        return readStrictRefresh(prefs, app.brand);
    }

    boolean setStrictRefreshEnabled(boolean enabled) {
        if (strictRefreshEnabled() == enabled && prefs.contains(strictRefreshKey(app.brand))) return false;
        prefs.edit().putBoolean(strictRefreshKey(app.brand), enabled).apply();
        wearable.clear();
        clearMiHome();
        return true;
    }

    static String switchStateCheckKey(BrandConfig brand) {
        return "confirm." + brand.id + ".switch_state_check";
    }

    static String voiceDirectionCheckKey(BrandConfig brand) {
        return "confirm." + brand.id + ".voice_direction_check";
    }

    static boolean readSwitchStateCheck(SharedPreferences prefs, BrandConfig brand) {
        String key = switchStateCheckKey(brand);
        if (prefs.contains(key)) return prefs.getBoolean(key, true);
        return prefs.getBoolean(voiceDirectionCheckKey(brand), true);
    }

    boolean switchStateCheckEnabled() {
        return readSwitchStateCheck(prefs, app.brand);
    }

    boolean setSwitchStateCheckEnabled(boolean enabled) {
        String key = switchStateCheckKey(app.brand);
        if (switchStateCheckEnabled() == enabled && prefs.contains(key)) return false;
        prefs.edit().putBoolean(key, enabled).apply();
        wearable.clear();
        clearMiHome();
        return true;
    }

    boolean voiceDirectionCheckEnabled() {
        return switchStateCheckEnabled();
    }

    boolean setVoiceDirectionCheckEnabled(boolean enabled) {
        return setSwitchStateCheckEnabled(enabled);
    }

    static String foregroundLaunchKey(String brandId) {
        return "confirm." + brandId + ".foreground_launch";
    }

    static String foregroundLaunchKey(BrandConfig brand) {
        return foregroundLaunchKey(brand.id);
    }

    static boolean shouldResetForegroundLaunchOnPackUpgrade(BrandPack previousPack, BrandPack updatedPack) {
        if (previousPack == null || updatedPack == null || !previousPack.id().equals(updatedPack.id())) {
            return false;
        }
        boolean previousRequired = previousPack.controls() != null && previousPack.controls().foregroundLaunch();
        boolean updatedRequires = updatedPack.controls() != null && updatedPack.controls().foregroundLaunch();
        return previousRequired && !updatedRequires;
    }

    static boolean resetForegroundLaunchOnPackUpgrade(SharedPreferences prefs,
                                                      BrandPack previousPack,
                                                      BrandPack updatedPack) {
        if (prefs == null || !shouldResetForegroundLaunchOnPackUpgrade(previousPack, updatedPack)) {
            return false;
        }
        String key = foregroundLaunchKey(updatedPack.id());
        if (!prefs.getBoolean(key, false)) {
            return false;
        }
        prefs.edit().putBoolean(key, false).apply();
        return true;
    }

    static boolean readForegroundLaunch(SharedPreferences prefs, BrandConfig brand) {
        return prefs.getBoolean(foregroundLaunchKey(brand), ForegroundLaunchPolicy.defaultEnabled());
    }

    boolean foregroundLaunchEnabled() {
        return readForegroundLaunch(prefs, app.brand);
    }

    boolean setForegroundLaunchEnabled(boolean enabled) {
        String key = foregroundLaunchKey(app.brand);
        if (foregroundLaunchEnabled() == enabled && prefs.contains(key)) return false;
        prefs.edit().putBoolean(key, enabled).apply();
        wearable.clear();
        clearMiHome();
        if (app != null && app.genericKey != null) {
            app.genericKey.onForegroundLaunchPolicyChanged();
        }
        return true;
    }

    static Settings readConfirmationSettings(SharedPreferences prefs,
                                             BrandConfig brand,
                                             CarAction action,
                                             BrandAdapter.Target target) {
        String key = confirmationKey(brand, action, target);
        boolean defWear = defaultWearable(brand, action, target);
        boolean defVoice = defaultVoice(brand);
        boolean defAuto = defaultAutomation(brand, action, target);
        if (prefs == null) {
            return new Settings(defWear, defVoice, defAuto);
        }
        return new Settings(
                prefs.getBoolean(key + ".wearable", defWear),
                prefs.getBoolean(key + ".voice", defVoice),
                prefs.getBoolean(key + ".automation", defAuto));
    }

    Settings confirmationSettings(CarAction action, BrandAdapter.Target target) {
        return readConfirmationSettings(prefs, app.brand, action, target);
    }

    boolean saveConfirmationSettings(List<Change> changes) {
        if (changes.isEmpty()) return true;
        Map<CarAction, BrandAdapter.Control> current = app.widgets == null ? Map.of() : app.widgets.resolve();
        SharedPreferences.Editor editor = prefs.edit();
        for (Change change : changes) {
            BrandAdapter.Control control = current.get(change.action());
            if (control == null || control.target() == null || !control.target().key().equals(change.target().key())) {
                app.setResult("车控按钮已变化，请重新打开确认设置");
                return false;
            }
            String key = confirmationKey(change.action(), change.target());
            editor.putBoolean(key + ".wearable", change.settings().wearable())
                    .putBoolean(key + ".voice", change.settings().voice())
                    .putBoolean(key + ".automation", change.settings().automation());
        }
        editor.apply();
        wearable.clear();
        clearMiHome();
        app.note("车控确认设置已保存", "已更新 " + changes.size() + " 个动作", false);
        return true;
    }

    VoiceConfirmation pendingMiHome() {
        return miHome != null && miHome.brand() == app.brand
                && SystemClock.elapsedRealtime() < miHome.expiresAt() ? miHome : null;
    }

    VoiceConfirmation currentMiHome() { return miHome; }

    boolean hasPendingPhonePrompt() {
        return miHome != null || oppoPage != null;
    }

    void requestMiHome(String id, CarAction action, BrandAdapter.Target target, String title,
                       LynkConfirmation toggle) {
        miHome = new VoiceConfirmation(id, app.brand, action, target.key(), title, toggle,
                SystemClock.elapsedRealtime() + MI_HOME_TIMEOUT_MS);
        main.postDelayed(miHomeTimeout, MI_HOME_TIMEOUT_MS);
        NotificationManager manager = app.getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled()) return;
        manager.createNotificationChannel(new NotificationChannel(MI_HOME_CHANNEL, "米家语音车控确认",
                NotificationManager.IMPORTANCE_HIGH));
        Intent open = new Intent(app, MainActivity.class).setAction(MainActivity.SHOW_VOICE_CONFIRMATION)
                .setData(Uri.fromParts("carcontrol-voice", id, null))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent intent = PendingIntent.getActivity(app, MI_HOME_NOTICE, open, PendingIntent.FLAG_IMMUTABLE);
        manager.notify(MI_HOME_NOTICE, new Notification.Builder(app, MI_HOME_CHANNEL)
                .setSmallIcon(R.drawable.ic_garage).setContentTitle("确认米家语音操作")
                .setContentText(app.brand.name + " · " + title).setContentIntent(intent)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(GalaxyLiveIsland.buildLockscreenPublicSummary(
                        app, MI_HOME_CHANNEL, R.drawable.ic_garage,
                        "确认米家语音操作", "请解锁打开手机完成语音车控确认", intent))
                .setAutoCancel(true)
                .setTimeoutAfter(MI_HOME_TIMEOUT_MS).build());
    }

    void clearMiHome() {
        if (miHome == null) return;
        miHome = null;
        main.removeCallbacks(miHomeTimeout);
        app.getSystemService(NotificationManager.class).cancel(MI_HOME_NOTICE);
    }

    private void expireMiHome() {
        VoiceConfirmation expired = miHome;
        clearMiHome();
        if (expired != null) {
            app.reportMiHomeControl(expired.title(), MiHomeVoiceStatus.ControlStage.BLOCKED, "米家语音确认已超时");
        }
    }

    OppoPage pendingOppoPage() {
        return oppoPage != null && oppoPage.brand() == app.brand && SystemClock.elapsedRealtime() < oppoPage.expiresAt()
                ? oppoPage : null;
    }

    void requestOppoPage(String id, long postedAt) {
        long remaining = VoiceIngress.MAX_AGE_MS - (System.currentTimeMillis() - postedAt);
        if (remaining <= 0) return;
        clearOppoPage();
        oppoPage = new OppoPage(id, app.brand, SystemClock.elapsedRealtime() + remaining);
        main.postDelayed(oppoTimeout, remaining);
        NotificationManager manager = app.getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled()) return;
        manager.createNotificationChannel(new NotificationChannel(OPPO_CHANNEL, "小布语音试点", NotificationManager.IMPORTANCE_DEFAULT));
        Intent show = new Intent(app, MainActivity.class).setAction(MainActivity.SHOW_OPPO_CONFIRMATION)
                .setData(Uri.fromParts("carcontrol-oppo", id, null))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open = PendingIntent.getActivity(app, OPPO_NOTICE, show, PendingIntent.FLAG_IMMUTABLE);
        try {
            manager.notify(OPPO_NOTICE, new Notification.Builder(app, OPPO_CHANNEL)
                    .setSmallIcon(R.drawable.ic_garage).setContentTitle("小布语音试点")
                    .setContentText("点按打开手机确认页").setContentIntent(open)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setPublicVersion(GalaxyLiveIsland.buildLockscreenPublicSummary(
                            app, OPPO_CHANNEL, R.drawable.ic_garage,
                            "小布语音试点", "点按打开手机确认页", open))
                    .setAutoCancel(true)
                    .setTimeoutAfter(remaining).build());
        } catch (SecurityException denied) {
            // The in-app entry remains available if notification permission is revoked.
        }
    }

    void clearOppoPage() {
        if (oppoPage == null) return;
        oppoPage = null;
        main.removeCallbacks(oppoTimeout);
        app.getSystemService(NotificationManager.class).cancel(OPPO_NOTICE);
    }

    void acknowledgeOppoPage(OppoPage shown) {
        if (shown != pendingOppoPage()) return;
        clearOppoPage();
        app.changed();
    }

    private void expireOppo() {
        clearOppoPage();
        app.changed();
    }

    static String highRiskLockscreenModeKey(BrandConfig brand) {
        return "confirm." + brand.id + ".high_risk_lockscreen_mode";
    }

    static LockedActionQueue.HighRiskMode readHighRiskLockscreenMode(SharedPreferences prefs, BrandConfig brand) {
        if (prefs == null || brand == null) {
            return LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK;
        }
        return LockedActionQueue.HighRiskMode.fromId(
                prefs.getString(highRiskLockscreenModeKey(brand),
                        LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK.id));
    }

    LockedActionQueue.HighRiskMode highRiskLockscreenMode() {
        return readHighRiskLockscreenMode(prefs, app.brand);
    }

    boolean setHighRiskLockscreenMode(LockedActionQueue.HighRiskMode mode) {
        LockedActionQueue.HighRiskMode resolved = mode == null
                ? LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK : mode;
        String key = highRiskLockscreenModeKey(app.brand);
        if (highRiskLockscreenMode() == resolved && prefs.contains(key)) return false;
        prefs.edit().putString(key, resolved.id).apply();
        wearable.clear();
        clearMiHome();
        return true;
    }
}
