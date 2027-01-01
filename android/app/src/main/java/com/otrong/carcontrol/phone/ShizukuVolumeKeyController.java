package com.otrong.carcontrol.phone;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;

/**
 * Shizuku 2.0 (F6) pocket screen-off physical volume-down blind car-control coordinator.
 *
 * <p>Combines a zero-idle-power Shizuku {@code :volkey} {@link VolumeKeyMonitorService} subscription
 * (active <b>only</b> while screen is OFF and the BLE proximity key recently observed the car in
 * near-zone) with an 8-gate safety fence:
 * <ol>
 *   <li>Explicitly opted in by user ({@link #isEnabled(Context)}).</li>
 *   <li>Phone screen is strictly OFF ({@code !PowerManager.isInteractive()}).</li>
 *   <li>No music/media playback and no active or ringing phone call.</li>
 *   <li>Active BLE proximity key observed near-zone signal within {@link #NEAR_ZONE_MAX_AGE_MS}.</li>
 *   <li>Not connected to in-cabin car audio and vehicle is not driving.</li>
 *   <li>Not suppressed by charging gate, home Wi-Fi, or car-wash pause mode.</li>
 *   <li>{@link ActionRouter} is armed and idle.</li>
 *   <li>{@link #COOLDOWN_MS} (5 s) elapsed since last blind-control trigger.</li>
 * </ol>
 */
final class ShizukuVolumeKeyController {
    static final String PREFS_NAME = "garage";
    static final String KEY_ENABLED = "shizuku.screenOffVolumeControl.enabled";
    static final String KEY_DOUBLE_ACTION = "shizuku.screenOffVolumeControl.doubleAction";
    static final String KEY_TRIPLE_ACTION = "shizuku.screenOffVolumeControl.tripleAction";
    static final String SETTINGS_ROW_TITLE = "揣兜熄屏音量键盲操";

    static final long MIN_DEBOUNCE_GAP_MS = 45L;
    static final long MAX_INTER_PRESS_GAP_MS = 400L;
    static final long SETTLE_DELAY_MS = 400L;
    static final long NEAR_ZONE_MAX_AGE_MS = 25_000L;
    static final long IDLE_UNBIND_TIMEOUT_MS = 60_000L;
    static final long COOLDOWN_MS = 5_000L;

    enum Gesture {
        NONE,
        DOUBLE_PRESS,
        TRIPLE_PRESS
    }

    /**
     * Unified action choices shared symmetrically by both 2-press and 3-press volume-down blind gestures.
     */
    enum BlindAction {
        UNLOCK("unlock", "解锁车辆", "解锁"),
        LOCK("lock", "闭锁车辆", "锁车"),
        TRUNK("trunk", "开启后备箱", "开后备箱"),
        NONE("none", "已停用", "已停用");

        static final BlindAction[] DOUBLE_PICKER_OPTIONS = new BlindAction[]{UNLOCK, LOCK, TRUNK, NONE};
        static final BlindAction[] TRIPLE_PICKER_OPTIONS = new BlindAction[]{LOCK, UNLOCK, TRUNK, NONE};

        final String id;
        final String label;
        final String shortVerb;

        BlindAction(String id, String label, String shortVerb) {
            this.id = id;
            this.label = label;
            this.shortVerb = shortVerb;
        }

        String chipLabel() {
            return label + " ▾";
        }

        String pickerOptionLabel(BlindAction defaultAction, String disableLabel) {
            if (this == NONE) {
                return (disableLabel == null || disableLabel.isEmpty()) ? label : disableLabel;
            }
            return this == defaultAction ? (label + "（默认）") : label;
        }

        static BlindAction fromId(String raw, BlindAction fallback) {
            BlindAction safeFallback = fallback == null ? UNLOCK : fallback;
            if (raw == null) return safeFallback;
            String trimmed = raw.trim();
            for (BlindAction item : values()) {
                if (item.id.equalsIgnoreCase(trimmed)) {
                    return item;
                }
            }
            return safeFallback;
        }
    }

    enum TripleAction {
        LOCK("lock", "闭锁车辆（默认）", "闭锁车辆", "三击锁车", BlindAction.LOCK),
        TRUNK("trunk", "开启后备箱", "开启后备箱", "三击开后备箱", BlindAction.TRUNK),
        NONE("none", "停用三击（仅双击解锁）", "停用三击", "仅双击解锁", BlindAction.NONE);

        final String id;
        final String label;
        final String shortPillLabel;
        final String summaryBadge;
        final BlindAction blindAction;

        TripleAction(String id, String label, String shortPillLabel, String summaryBadge, BlindAction blindAction) {
            this.id = id;
            this.label = label;
            this.shortPillLabel = shortPillLabel;
            this.summaryBadge = summaryBadge;
            this.blindAction = blindAction;
        }

        BlindAction toBlindAction() {
            return blindAction;
        }

        static TripleAction fromId(String raw) {
            if (raw == null) return LOCK;
            String trimmed = raw.trim();
            for (TripleAction item : values()) {
                if (item.id.equalsIgnoreCase(trimmed)) {
                    return item;
                }
            }
            return LOCK;
        }

        TripleAction next() {
            TripleAction[] all = values();
            return all[(ordinal() + 1) % all.length];
        }
    }

    /** Verdict returned by the 8-gate safety fence before dispatching a blind control. */
    static final class GateVerdict {
        final boolean allowed;
        final String reason;

        private GateVerdict(boolean allowed, String reason) {
            this.allowed = allowed;
            this.reason = reason == null ? "" : reason;
        }

        static GateVerdict allow() {
            return new GateVerdict(true, "ok");
        }

        static GateVerdict reject(String reason) {
            return new GateVerdict(false, reason);
        }
    }

    /**
     * Pure Java 8 multi-press gesture accumulator with dual-node bounce deduplication
     * ({@code < 45ms}) and pocket-mash rejection ({@code >= 4} presses -> {@link Gesture#NONE}).
     */
    static final class GestureAccumulator {
        private int pressCount;
        private long lastPressAtMs = -1L;

        /**
         * Records a raw {@code KEY_VOLUMEDOWN} down edge. Returns {@code true} if accepted as a
         * distinct physical press (scheduling/extending the settle timer), or {@code false} if
         * debounced as a simultaneous multi-node bounce.
         */
        synchronized boolean onKeyDown(long eventElapsedMs) {
            if (lastPressAtMs >= 0L && eventElapsedMs >= lastPressAtMs
                    && eventElapsedMs - lastPressAtMs < MIN_DEBOUNCE_GAP_MS) {
                return false;
            }
            if (lastPressAtMs < 0L || eventElapsedMs < lastPressAtMs
                    || eventElapsedMs - lastPressAtMs > MAX_INTER_PRESS_GAP_MS) {
                pressCount = 1;
            } else {
                pressCount++;
            }
            lastPressAtMs = eventElapsedMs;
            return true;
        }

        synchronized Gesture settleIfReady(long nowElapsedMs) {
            if (pressCount <= 0 || lastPressAtMs < 0L) {
                reset();
                return Gesture.NONE;
            }
            if (nowElapsedMs >= lastPressAtMs && nowElapsedMs - lastPressAtMs < SETTLE_DELAY_MS) {
                return Gesture.NONE;
            }
            int finalCount = pressCount;
            reset();
            if (finalCount == 2) return Gesture.DOUBLE_PRESS;
            if (finalCount == 3) return Gesture.TRIPLE_PRESS;
            return Gesture.NONE;
        }

        synchronized int currentCount() {
            return pressCount;
        }

        synchronized void reset() {
            pressCount = 0;
            lastPressAtMs = -1L;
        }
    }

    private static final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "PocketCar-ShizukuVolKey");
        t.setDaemon(true);
        return t;
    });
    private static final GestureAccumulator accumulator = new GestureAccumulator();
    private static Handler mainHandler;

    private static Handler mainHandler() {
        if (mainHandler == null) {
            mainHandler = new Handler(Looper.getMainLooper());
        }
        return mainHandler;
    }

    private static volatile GarageApp boundApp;
    private static volatile ProximityMonitorRuntime activeRuntime;
    private static volatile long lastNearBleElapsedMs = -1L;
    private static volatile long lastTriggeredElapsedMs = -1L;
    private static volatile boolean screenReceiverRegistered;
    private static volatile Link activeLink;
    private static volatile boolean watchingRemote;

    private static final Runnable settleTask = new Runnable() {
        @Override
        public void run() {
            onSettleTimerFired();
        }
    };

    private static final Runnable idleUnbindTask = new Runnable() {
        @Override
        public void run() {
            long now = SystemClock.elapsedRealtime();
            if (lastNearBleElapsedMs < 0L || now - lastNearBleElapsedMs > IDLE_UNBIND_TIMEOUT_MS) {
                stopAndUnbindAsync();
            }
        }
    };

    private static BroadcastReceiver screenReceiver;

    static void dispatchScreenBroadcastAction(String action, Runnable asyncSyncHook) {
        if (Intent.ACTION_SCREEN_ON.equals(action)) {
            accumulator.reset();
            if (mainHandler != null) mainHandler.removeCallbacks(settleTask);
            if (asyncSyncHook != null) {
                io.execute(asyncSyncHook);
            } else {
                stopAndUnbindAsync();
            }
        } else if (Intent.ACTION_SCREEN_OFF.equals(action)) {
            accumulator.reset();
            if (asyncSyncHook != null) {
                io.execute(asyncSyncHook);
            } else {
                syncSubscriptionState();
            }
        }
    }

    private static BroadcastReceiver screenReceiver() {
        if (screenReceiver == null) {
            screenReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (intent == null) return;
                    dispatchScreenBroadcastAction(intent.getAction(), null);
                }
            };
        }
        return screenReceiver;
    }

    private ShizukuVolumeKeyController() {}

    enum ReadinessState {
        SHIZUKU_NOT_RUNNING("待启动 Shizuku", "请先打开 Shizuku 应用启动服务，随后即可一键授权启用。", "打开 Shizuku"),
        SHIZUKU_PERMISSION_NEEDED("待授权 Shizuku", "Shizuku 已在后台运行，点击右侧按钮允许授权即可。", "一键授权"),
        CONTROL_NOT_ARMED("待开启允许车控", "Shizuku 已授权；请在首页「车控授权」开启允许车控。", ""),
        KEY_MONITORING_OFF("待开启无感钥匙监测", "Shizuku 已授权；开启无感钥匙监测后，走到车旁才激活盲操围栏。", ""),
        READY("环境已就绪", "熄屏走到爱车旁自动激活监听，离开车辆自动休眠零耗电。", "");

        final String badgeTitle;
        final String detailText;
        final String actionLabel;

        ReadinessState(String badgeTitle, String detailText, String actionLabel) {
            this.badgeTitle = badgeTitle;
            this.detailText = detailText;
            this.actionLabel = actionLabel;
        }
    }

    static ReadinessState resolveReadinessState(boolean shizukuBinderAlive,
                                                boolean shizukuGranted,
                                                boolean controlArmed,
                                                boolean keyMonitoringActive) {
        if (!shizukuBinderAlive) return ReadinessState.SHIZUKU_NOT_RUNNING;
        if (!shizukuGranted) return ReadinessState.SHIZUKU_PERMISSION_NEEDED;
        if (!controlArmed) return ReadinessState.CONTROL_NOT_ARMED;
        if (!keyMonitoringActive) return ReadinessState.KEY_MONITORING_OFF;
        return ReadinessState.READY;
    }

    static String formatSettingsRowSubtitle(boolean featureEnabled,
                                            boolean shizukuReady,
                                            boolean monitoringActive,
                                            TripleAction tripleAction) {
        TripleAction safeTriple = tripleAction == null ? TripleAction.LOCK : tripleAction;
        return formatSettingsRowSubtitle(
                featureEnabled,
                shizukuReady,
                monitoringActive,
                BlindAction.UNLOCK,
                safeTriple.toBlindAction());
    }

    static String formatSettingsRowSubtitle(boolean featureEnabled,
                                            boolean shizukuReady,
                                            boolean monitoringActive,
                                            BlindAction doubleAction,
                                            BlindAction tripleAction) {
        if (!featureEnabled) {
            return shizukuReady
                    ? "未开启 · 近场熄屏双击解锁、三击锁车或开后备箱"
                    : "未开启 · 需授权 Shizuku，近场熄屏按音量下键控车";
        }
        if (!shizukuReady) {
            return "待授权 Shizuku · 启动并授权后近场自动生效";
        }
        BlindAction safeDouble = doubleAction == null ? BlindAction.UNLOCK : doubleAction;
        BlindAction safeTriple = tripleAction == null ? BlindAction.LOCK : tripleAction;
        if (safeDouble == BlindAction.NONE && safeTriple == BlindAction.NONE) {
            return "已开启 · 双击与三击均已停用";
        }
        String gestureSummary = formatGesturePairSummary(safeDouble, safeTriple);
        if (!monitoringActive) {
            return "已开启（待开无感钥匙监测） · " + gestureSummary;
        }
        return "已就绪 · 熄屏近场 " + gestureSummary;
    }

    static String formatGesturePairSummary(BlindAction doubleAction, BlindAction tripleAction) {
        BlindAction d = doubleAction == null ? BlindAction.UNLOCK : doubleAction;
        BlindAction t = tripleAction == null ? BlindAction.LOCK : tripleAction;
        if (d == BlindAction.NONE && t == BlindAction.NONE) {
            return "双击与三击均已停用";
        }
        if (t == BlindAction.NONE) {
            return "仅双击" + d.shortVerb + "（三击已停用）";
        }
        if (d == BlindAction.NONE) {
            return "仅三击" + t.shortVerb + "（双击已停用）";
        }
        return "双击" + d.shortVerb + " / 三击" + t.shortVerb;
    }

    static boolean isShizukuBinderAlive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean isShizukuReady() {
        try {
            return Shizuku.pingBinder()
                    && !Shizuku.isPreV11()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean isEnabled(Context context) {
        if (context == null) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getBoolean(KEY_ENABLED, false);
    }

    static void setEnabled(Context context, boolean enabled) {
        if (context == null) return;
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ENABLED, enabled)
                .apply();
        if (!enabled) {
            accumulator.reset();
            if (mainHandler != null) mainHandler.removeCallbacks(settleTask);
            stopAndUnbindAsync();
        } else {
            syncSubscriptionState();
        }
    }

    static BlindAction getDoubleBlindAction(Context context) {
        if (context == null) return BlindAction.UNLOCK;
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return BlindAction.fromId(prefs.getString(KEY_DOUBLE_ACTION, BlindAction.UNLOCK.id), BlindAction.UNLOCK);
    }

    static void setDoubleBlindAction(Context context, BlindAction action) {
        if (context == null) return;
        BlindAction safe = action == null ? BlindAction.UNLOCK : action;
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_DOUBLE_ACTION, safe.id)
                .apply();
    }

    static BlindAction getTripleBlindAction(Context context) {
        if (context == null) return BlindAction.LOCK;
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return BlindAction.fromId(prefs.getString(KEY_TRIPLE_ACTION, BlindAction.LOCK.id), BlindAction.LOCK);
    }

    static void setTripleBlindAction(Context context, BlindAction action) {
        if (context == null) return;
        BlindAction safe = action == null ? BlindAction.LOCK : action;
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_TRIPLE_ACTION, safe.id)
                .apply();
    }

    static TripleAction getTripleAction(Context context) {
        if (context == null) return TripleAction.LOCK;
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return TripleAction.fromId(prefs.getString(KEY_TRIPLE_ACTION, TripleAction.LOCK.id));
    }

    static void setTripleAction(Context context, TripleAction action) {
        if (context == null) return;
        TripleAction safe = action == null ? TripleAction.LOCK : action;
        setTripleBlindAction(context, safe.toBlindAction());
    }

    static String appendPreferencesSummaryIfEnabled(String baseSummary, boolean volumeControlEnabled) {
        String base = baseSummary == null ? "" : baseSummary.trim();
        if (!volumeControlEnabled) {
            return base;
        }
        return base.isEmpty() ? "熄屏音量键盲操" : (base + " · 熄屏音量键盲操");
    }

    /**
     * Pure Java 8 8-gate safety fence evaluation.
     */
    static GateVerdict evaluateExecutionGate(boolean featureEnabled,
                                             boolean screenInteractive,
                                             boolean musicOrCallActive,
                                             long lastNearBleAtElapsedMs,
                                             long lastTriggeredAtElapsedMs,
                                             long nowElapsedMs,
                                             boolean inCabinOrDriving,
                                             boolean envOrWashSuppressed,
                                             boolean armedAndIdle) {
        if (!featureEnabled) return GateVerdict.reject("disabled");
        if (screenInteractive) return GateVerdict.reject("screen_on");
        if (musicOrCallActive) return GateVerdict.reject("audio_or_call_active");
        boolean nearFresh = lastNearBleAtElapsedMs > 0L
                && nowElapsedMs >= lastNearBleAtElapsedMs
                && (nowElapsedMs - lastNearBleAtElapsedMs) <= NEAR_ZONE_MAX_AGE_MS;
        if (!nearFresh) return GateVerdict.reject("not_in_ble_near_zone");
        if (inCabinOrDriving) return GateVerdict.reject("in_cabin_or_driving");
        if (envOrWashSuppressed) return GateVerdict.reject("env_or_wash_suppressed");
        if (!armedAndIdle) return GateVerdict.reject("not_armed_or_busy");
        if (lastTriggeredAtElapsedMs > 0L
                && nowElapsedMs >= lastTriggeredAtElapsedMs
                && (nowElapsedMs - lastTriggeredAtElapsedMs) < COOLDOWN_MS) {
            return GateVerdict.reject("cooldown");
        }
        return GateVerdict.allow();
    }

    static void onRuntimeStarted(Context context, ProximityMonitorRuntime runtime) {
        if (context == null || runtime == null) return;
        Context appCtx = context.getApplicationContext();
        if (!(appCtx instanceof GarageApp)) return;
        boundApp = (GarageApp) appCtx;
        activeRuntime = runtime;
        ensureScreenReceiverRegistered((GarageApp) appCtx);
        syncSubscriptionState();
    }

    static void onRuntimeStopped(ProximityMonitorRuntime runtime) {
        if (activeRuntime != runtime) return;
        activeRuntime = null;
        lastNearBleElapsedMs = -1L;
        accumulator.reset();
        if (mainHandler != null) mainHandler.removeCallbacks(settleTask);
        if (mainHandler != null) mainHandler.removeCallbacks(idleUnbindTask);
        unregisterScreenReceiverSafe();
        stopAndUnbindAsync();
    }

    static void onNearBleSample(ProximityMonitorRuntime runtime, int rssi, int farDbm, long sampleElapsedMs) {
        if (runtime == null || activeRuntime != runtime) return;
        if (rssi > farDbm + 3) {
            lastNearBleElapsedMs = Math.max(lastNearBleElapsedMs, sampleElapsedMs);
            if (mainHandler != null) mainHandler.removeCallbacks(idleUnbindTask);
            mainHandler().postDelayed(idleUnbindTask, IDLE_UNBIND_TIMEOUT_MS);
            syncSubscriptionState();
        }
    }

    private static void ensureScreenReceiverRegistered(GarageApp app) {
        if (screenReceiverRegistered || app == null) return;
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            Handler bgHandler = BlueOsWatchLink.sharedWorkerHandler();
            if (Build.VERSION.SDK_INT >= 33) {
                if (bgHandler != null) {
                    app.registerReceiver(screenReceiver(), filter, null, bgHandler, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    app.registerReceiver(screenReceiver(), filter, Context.RECEIVER_NOT_EXPORTED);
                }
            } else {
                if (bgHandler != null) {
                    app.registerReceiver(screenReceiver(), filter, null, bgHandler);
                } else {
                    app.registerReceiver(screenReceiver(), filter);
                }
            }
            screenReceiverRegistered = true;
        } catch (Throwable ignored) {
        }
    }

    private static void unregisterScreenReceiverSafe() {
        GarageApp app = boundApp;
        if (!screenReceiverRegistered || app == null) return;
        screenReceiverRegistered = false;
        try {
            if (screenReceiver != null) app.unregisterReceiver(screenReceiver);
        } catch (Throwable ignored) {
        }
    }

    private static void syncSubscriptionState() {
        final GarageApp app = boundApp;
        final ProximityMonitorRuntime runtime = activeRuntime;
        if (app == null || runtime == null) {
            stopAndUnbindAsync();
            return;
        }
        io.execute(new Runnable() {
            @Override
            public void run() {
                ProximityMonitorRuntime currentRuntime = activeRuntime;
                if (boundApp != app || currentRuntime == null || currentRuntime != runtime
                        || !isEnabled(app) || !isShizukuReady() || isScreenInteractive(app)) {
                    unbindOnIoThread();
                    return;
                }
                long now = SystemClock.elapsedRealtime();
                boolean nearRecently = lastNearBleElapsedMs > 0L
                        && now >= lastNearBleElapsedMs
                        && (now - lastNearBleElapsedMs) <= IDLE_UNBIND_TIMEOUT_MS;
                if (!nearRecently || currentRuntime.environmentPaused() || currentRuntime.arbiter.home()
                        || (app.washMode != null && app.washMode.blocked())) {
                    unbindOnIoThread();
                    return;
                }
                bindOnIoThread(app);
            }
        });
    }

    private static final class Link implements ServiceConnection {
        final CountDownLatch connected = new CountDownLatch(1);
        final Shizuku.UserServiceArgs args;
        volatile IVolumeKeyMonitor api;

        Link(GarageApp app) {
            this.args = new Shizuku.UserServiceArgs(
                    new ComponentName(app, VolumeKeyMonitorService.class))
                    .daemon(false)
                    .processNameSuffix("volkey")
                    .tag("pcc-volkey")
                    .version(BuildConfig.VERSION_CODE);
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            api = IVolumeKeyMonitor.Stub.asInterface(binder);
            connected.countDown();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            api = null;
            watchingRemote = false;
            connected.countDown();
        }
    }

    private static IVolumeKeyCallback remoteCallback;

    private static IVolumeKeyCallback remoteCallback() {
        if (remoteCallback == null) {
            remoteCallback = new IVolumeKeyCallback.Stub() {
                @Override
                public void onVolumeDownPressed(long eventElapsedMs) {
                    long now = SystemClock.elapsedRealtime();
                    long effectiveTs = eventElapsedMs > 0L ? eventElapsedMs : now;
                    if (accumulator.onKeyDown(effectiveTs)) {
                        if (mainHandler != null) mainHandler.removeCallbacks(settleTask);
                        mainHandler().postDelayed(settleTask, SETTLE_DELAY_MS + 15L);
                    }
                }
            };
        }
        return remoteCallback;
    }

    private static void bindOnIoThread(final GarageApp app) {
        if (watchingRemote) return;
        try {
            if (!isEnabled(app) || !isShizukuReady() || isScreenInteractive(app) || activeRuntime == null) {
                return;
            }
            Link link = activeLink;
            if (link == null || link.api == null || !link.api.asBinder().pingBinder()) {
                unbindOnIoThread();
                link = new Link(app);
                activeLink = link;
                Shizuku.bindUserService(link.args, link);
                if (!link.connected.await(3_000L, TimeUnit.MILLISECONDS) || link.api == null) {
                    unbindOnIoThread();
                    return;
                }
            }
            if (!watchingRemote && link.api != null) {
                watchingRemote = link.api.startWatching(remoteCallback());
            }
        } catch (Throwable ignored) {
            watchingRemote = false;
        }
    }

    private static void stopAndUnbindAsync() {
        io.execute(new Runnable() {
            @Override
            public void run() {
                unbindOnIoThread();
            }
        });
    }

    private static void unbindOnIoThread() {
        watchingRemote = false;
        Link link = activeLink;
        activeLink = null;
        if (link == null) return;
        try {
            if (link.api != null && link.api.asBinder().pingBinder()) {
                link.api.stopWatching();
            }
        } catch (Throwable ignored) {
        }
        try {
            Shizuku.unbindUserService(link.args, link, true);
        } catch (Throwable ignored) {
        }
    }

    private static void onSettleTimerFired() {
        long now = SystemClock.elapsedRealtime();
        Gesture gesture = accumulator.settleIfReady(now);
        if (gesture == Gesture.NONE) return;

        GarageApp app = boundApp;
        ProximityMonitorRuntime runtime = activeRuntime;
        if (app == null || runtime == null) return;

        BlindAction targetAction = gesture == Gesture.DOUBLE_PRESS
                ? getDoubleBlindAction(app)
                : (gesture == Gesture.TRIPLE_PRESS ? getTripleBlindAction(app) : BlindAction.NONE);
        if (targetAction == null || targetAction == BlindAction.NONE) {
            return;
        }

        boolean screenOn = isScreenInteractive(app);
        boolean audioBusy = isMusicOrCallActive(app);
        boolean inCabinOrDriving = runtime.carAudioConnected()
                || runtime.hasPendingCarAudioDeparture()
                || ProximityMonitorRuntime.isVehicleDriving(app.widgets, System.currentTimeMillis(), false);
        boolean envSuppressed = runtime.environmentPaused()
                || runtime.arbiter.home()
                || (app.washMode != null && app.washMode.blocked());
        boolean armedAndIdle = app.isArmed()
                && app.actions != null
                && app.actions.controlPause() == ActionRouter.ControlPause.NONE;

        GateVerdict gate = evaluateExecutionGate(
                isEnabled(app),
                screenOn,
                audioBusy,
                lastNearBleElapsedMs,
                lastTriggeredElapsedMs,
                now,
                inCabinOrDriving,
                envSuppressed,
                armedAndIdle);
        if (!gate.allowed) {
            return;
        }

        lastTriggeredElapsedMs = now;
        boolean triplePulse = (gesture == Gesture.TRIPLE_PRESS);
        String gesturePrefix = triplePulse ? "三击音量下键" : "双击音量下键";
        if (targetAction == BlindAction.UNLOCK) {
            ActionRouter.DispatchResult res = dispatchProximityDirection(app, ControlDirection.UNLOCK);
            if (isDispatchedOrSatisfied(res)) {
                playBlindHapticReceipt(app, triplePulse);
                app.appendEvent("熄屏音量键盲操", gesturePrefix + "已触发近场解锁（" + res.note() + "）", false);
            }
        } else if (targetAction == BlindAction.LOCK) {
            ActionRouter.DispatchResult res = dispatchProximityDirection(app, ControlDirection.LOCK);
            if (isDispatchedOrSatisfied(res)) {
                playBlindHapticReceipt(app, triplePulse);
                app.appendEvent("熄屏音量键盲操", gesturePrefix + "已触发近场闭锁（" + res.note() + "）", false);
            }
        } else if (targetAction == BlindAction.TRUNK) {
            ActionRouter.DispatchResult res = dispatchTrunkIfMapped(app);
            if (isDispatchedOrSatisfied(res)) {
                playBlindHapticReceipt(app, triplePulse);
                app.appendEvent("熄屏音量键盲操", gesturePrefix + "已触发后备箱控制（" + res.note() + "）", false);
            }
        }
    }

    private static ActionRouter.DispatchResult dispatchProximityDirection(GarageApp app, ControlDirection dir) {
        if (app.brand == BrandConfig.LYNKCO && app.lynkKey != null && app.lynkKey.run() != null) {
            return app.actions.executeLynkQuickNoticeControl(app.lynkKey.run(), dir);
        }
        GalaxyProximity gp = app.loadedCarKey();
        if (gp != null && gp.running() && gp.binding() != null) {
            return app.actions.executeGalaxyQuickNoticeControl(gp.binding(), dir);
        }
        if (app.genericKey != null && app.genericKey.run() != null) {
            return app.actions.executeGenericQuickNoticeControl(app.genericKey.run(), dir);
        }
        return new ActionRouter.DispatchResult("unavailable", "无感钥匙未处于监测状态");
    }

    private static ActionRouter.DispatchResult dispatchTrunkIfMapped(GarageApp app) {
        if (app.widgets == null || app.brand == null || app.brand.externalControl()) {
            return new ActionRouter.DispatchResult("unavailable", "当前车型后备箱不支持免确认熄屏盲操");
        }
        Map<CarAction, BrandAdapter.Control> raw = app.activeBrand().resolve();
        Map<CarAction, QuickTiles.ResolvedTile> tiles = QuickTiles.resolveTiles(app.brand, raw);
        QuickTiles.ResolvedTile resolved = tiles.get(CarAction.TRUNK);
        if (resolved == null || resolved.control() == null || resolved.control().target() == null) {
            return new ActionRouter.DispatchResult("unavailable", "当前小组件未映射后备箱按键");
        }
        boolean switchStateCheck = app.actions.confirmations.switchStateCheckEnabled();
        QuickSettingsTilePolicy.Presentation view = QuickSettingsTilePolicy.evaluate(
                app.brand, CarAction.TRUNK, app.isArmed(), resolved.control(), switchStateCheck);
        if (view.state() == QuickSettingsTilePolicy.TileState.UNAVAILABLE || view.requiresUnlock()) {
            return new ActionRouter.DispatchResult("blocked", "后备箱已开启解锁确认保护，熄屏不盲发");
        }
        QuickSettingsTilePolicy.Request req = new QuickSettingsTilePolicy.Request(
                resolved.dispatchAction(),
                resolved.control().target(),
                SystemClock.elapsedRealtime());
        return app.actions.executeQuickTileControl(resolved.dispatchAction(), req);
    }

    private static boolean isDispatchedOrSatisfied(ActionRouter.DispatchResult res) {
        if (res == null) return false;
        String st = res.state();
        return "dispatched".equals(st) || "satisfied".equals(st);
    }

    private static boolean isScreenInteractive(Context context) {
        try {
            PowerManager pm = context.getSystemService(PowerManager.class);
            return pm != null && pm.isInteractive();
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static boolean isMusicOrCallActive(Context context) {
        try {
            AudioManager am = context.getSystemService(AudioManager.class);
            if (am == null) return false;
            return am.isMusicActive() || am.getMode() != AudioManager.MODE_NORMAL;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private static void playBlindHapticReceipt(Context context, boolean triplePulse) {
        try {
            Vibrator vib = context.getSystemService(Vibrator.class);
            if (vib == null || !vib.hasVibrator()) return;
            long[] timings = triplePulse
                    ? new long[]{0L, 45L, 55L, 45L, 55L, 45L}
                    : new long[]{0L, 55L, 70L, 55L};
            if (Build.VERSION.SDK_INT >= 26) {
                vib.vibrate(VibrationEffect.createWaveform(timings, -1));
            } else {
                vib.vibrate(timings, -1);
            }
        } catch (Throwable ignored) {
        }
    }
}
