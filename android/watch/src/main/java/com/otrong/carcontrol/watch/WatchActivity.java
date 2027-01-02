package com.otrong.carcontrol.watch;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.DisplayMetrics;
import android.view.MotionEvent;

import com.otrong.carcontrol.appearance.ThemeClock;
import com.otrong.carcontrol.appearance.WearThemeSync;
import com.otrong.carcontrol.protocol.WatchFraming;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class WatchActivity extends Activity implements BluetoothPhoneClient.Listener {
    private static final String DEFAULT_VEHICLE_NAME = "我的座驾";
    private static final long STARTUP_WAIT_MS = 11_000;
    private static final long STARTUP_REFRESH_WAIT_MS = 14_000;
    private static final long STATUS_INTERVAL_MS = 12_000;
    private static final long CONTROL_STATUS_INTERVAL_MS = 1_500;
    private static final long PHONE_CONFIRM_INTERVAL_MS = 2_500;
    private static final long TOAST_DURATION_MS = 2_800;
    private static final long HELLO_TIMEOUT_MS = BuildConfig.WATCH_HELLO_TIMEOUT_MS;
    private static final long CONFIRM_TIMEOUT_MS = 13_000;
    private static final long FAILURE_PULSE_GAP_MS = 200;
    private static final int BT_PERMISSION_REQUEST = 41;
    private static final String PREFS_NAME = "watch_garage";
    private static final String SNAPSHOT_KEY = "vehicle-snapshot";
    private static final String EVENTS_KEY = "connection-events";
    private static final String HAPTICS_KEY = "control-haptics";
    private static final String TRIGGER_MODE_KEY = "control-trigger";
    private static final String TWO_PAGE_KEY = "watch-two-page";
    private static final String TEXT_SCALE_KEY = "watch-text-scale";
    private static final String PHONE_ADDR_KEY = "preferred-phone-address";
    private static final String THEME_ASSET = WatchThemeController.THEME_ASSET;

    private record PendingRequest(String id, String type, String action, String controlDirection, String command,
                                  String vehicleId) {}

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ConnectionEventLog events = new ConnectionEventLog(this::saveEvents);
    private final WatchRecovery recovery = new WatchRecovery();

    private BluetoothPhoneClient client;
    private SharedPreferences prefs;
    private Vibrator vibrator;
    private WatchAssetCache assetCache;
    private WatchThemeController themeController;
    private WatchDashboardViews views;
    private ThemeClock themeClock;
    private WatchSelfUpdater selfUpdater;

    private volatile boolean visible;
    private ParkingDisplay parkingCard;
    private boolean parkingVisible;
    private final Runnable parkingTick = () -> {
        if (!parkingVisible) return;
        updateParkingClock();
        renderMeta();
    };
    private boolean vehicleReady;
    private boolean vehicleReceived;
    private boolean vehicleWaitExpired;
    private boolean vehiclePickerOpen;
    private boolean pickerOpenedFromSettings;
    private String pickerFocusId = "";
    private boolean settingsOpen;
    private boolean gestureSettingsOverride;
    private boolean hapticsEnabled = true;
    private String triggerMode = WatchProtocol.TRIGGER_DIALOG;
    private boolean pendingLongPress;
    private boolean pendingFromShortcut;
    private WatchShortcuts.SafetyTier pendingShortcutSafety = WatchShortcuts.SafetyTier.HIGH_SENSITIVITY;
    private WatchShortcuts.ParsedRequest pendingShortcutRequest;
    private long pendingShortcutDeadlineMs;
    private boolean twoPageMode = true;
    private String screenFormFactor = "round";
    private String localTextScale = WatchProtocol.SCALE_AUTO;
    private Object backInvokedCallback;
    private boolean backCallbackRegistered;
    private boolean swipeTracking;
    private boolean swipeTriggered;
    private float swipeStartX;
    private float swipeStartY;
    private String singleRangeSummary = "";
    private boolean handshakeComplete;
    private boolean linked;
    private boolean hasReply;
    private boolean phoneConfirmation;
    private boolean controlPending;
    private boolean cachedVehicle;
    private boolean controlDirectionsSupported;
    private boolean switchStateCheck = true;
    private boolean lockUnlocked;

    private String mode = "";
    private String vehicleName = DEFAULT_VEHICLE_NAME;
    private String vehicleId = "";
    private String vehicleType = "car";
    private String vehicleGuard = "";
    private List<WatchProtocol.VehicleOption> vehicles = List.of();
    private String switchingVehicleId = "";
    private String brand = "GALAXY";
    private boolean brandControls;
    private boolean refreshBeforePrepare;
    private String externalBrandName = "";
    private String modeLabel = "待连接";
    private String motionLabel = "状态未知";
    private String updatedLabel = "等待车况";
    private String compatibilityNotice = "";
    private String controlNotice = "";
    private String confirmAction = "";
    private String confirmToken = "";
    private String confirmTitle = "";
    private String confirmIconAsset = "";
    private String storedSnapshot = "";

    private List<String> mapped = new ArrayList<>();
    private List<String> available = new ArrayList<>();
    private Map<String, String> controlDirections = new LinkedHashMap<>();
    private Set<String> tapActions = Set.of();
    private JSONObject lynkControlLabels;
    private JSONObject controlStates;
    private final Map<String, Long> slotLoadingSinceMs = new LinkedHashMap<>();
    private final Set<String> autoRefreshedLoadingActions = new java.util.HashSet<>();
    private JSONObject dialConfig;
    private JSONObject blockedControls = new JSONObject();
    private List<String> features;
    private PendingRequest pending;
    private long stoppedAt = -1;
    private final Runnable releaseSessionTask = new Runnable() {
        @Override public void run() {
            if (visible) return;
            if (selfUpdater != null && selfUpdater.isTransferInProgress() && !selfUpdater.waitingForPhone()) {
                main.postDelayed(this, 5_000L);
                return;
            }
            stopSession();
        }
    };
    private int sequence;
    private int reconnectAttempt;
    private boolean reconnectScheduled;
    private boolean receiptShowing;
    private boolean interruptedExecution;
    private boolean statusOnly;
    private String connectionError = "";

    private final Runnable pollTask = this::syncStatus;
    private final Runnable reconnectTask = () -> {
        reconnectScheduled = false;
        if (visible && client.hasPermission()) ensureBluetoothAndConnect();
    };
    private final Runnable toastTask = this::clearToast;
    private final Runnable requestTimeoutTask = this::onRequestTimeout;
    private final Runnable startupTimeoutTask = () -> {
        vehicleWaitExpired = true;
        renderScreens();
    };
    private final Runnable confirmTimeoutTask = this::onConfirmTimeout;
    private final Runnable secondPulseTask = this::vibrateShort;
    private final Runnable shortcutTimeoutTask = this::onShortcutWaitTimeout;

    private final WatchDashboardViews.Host dashboardHost = new WatchDashboardViews.Host() {
        @Override public void onRetryVehicle() { retryVehicle(); }
        @Override public void onTriggerRefresh() { triggerRefresh(); }
        @Override public void onRequestOpenPhone() { requestOpenPhone(); }
        @Override public void onSelectAction(String action, boolean fromLongPress) { selectAction(action, fromLongPress); }
        @Override public boolean isInteractionBlocked() { return isBusy() || !confirmTitle.isEmpty(); }
        @Override public boolean canChargeAction(String action) { return WatchActivity.this.canChargeAction(action); }
        @Override public void onLongPressShortTapHint() { showToast(WatchProtocol.LONG_PRESS_HINT_MESSAGE); }
        @Override public void onExecuteConfirmation() { executeConfirmation(); }
        @Override public void onCancelConfirmation() { cancelConfirmation(); }
        @Override public void onOpenThemeEditor() {
            themeController.openThemeEditor(WatchActivity.this, () -> themeClock.refresh(), () -> {
                if (pending == null) syncStatus();
            });
        }
        @Override public void onHapticsChanged(boolean enabled) {
            hapticsEnabled = enabled;
            prefs.edit().putString(HAPTICS_KEY, enabled ? "on" : "off").apply();
        }
        @Override public void onTwoPageChanged(boolean twoPage) {
            twoPageMode = twoPage;
            prefs.edit().putString(TWO_PAGE_KEY, twoPage ? "on" : "off").apply();
            views.setTwoPageMode(twoPage);
            renderAll();
        }
        @Override public void onSettingsOpenRequested() {
            if ((pending != null && !"hello".equals(pending.type())) || !confirmTitle.isEmpty()) return;
            views.cancelActiveHold();
            vehiclePickerOpen = false;
            pickerOpenedFromSettings = false;
            pickerFocusId = "";
            settingsOpen = true;
            renderScreens();
        }
        @Override public void onSettingsClosed() {
            settingsOpen = false;
            gestureSettingsOverride = false;
            renderScreens();
        }
        @Override public void onPhoneAddressSelected(String address) {
            client.setPreferredAddress(address);
            prefs.edit().putString(PHONE_ADDR_KEY, address).apply();
            client.disconnect("reconnect");
            reconnectAttempt = 0;
            ensureBluetoothAndConnect();
        }
        @Override public void onCrownHaptic(boolean pageSwitched) { vibrateCrown(pageSwitched); }
        @Override public void onPullTextChanged() { renderMeta(); }
        @Override public boolean canPullRefresh() {
            return visible && !isBusy() && !vehiclePickerOpen && !settingsOpen && !controlPending && confirmTitle.isEmpty();
        }
        @Override public void onNavigationStateChanged() { updateBackInvokedCallback(); }
        @Override public List<BluetoothPhoneClient.PairedDevice> bondedDevices() { return client.bondedDevices(); }
        @Override public String preferredPhoneAddress() { return client.preferredAddress(); }
        @Override public void onNoBondedDevices() { showToast("暂无已配对蓝牙设备"); }
        @Override public String localTextScaleOverride() { return localTextScale; }
        @Override public List<WatchProtocol.VehicleOption> availableVehicles() { return vehicles; }
        @Override public String activeVehicleId() { return vehicleId; }
        @Override public boolean canSwitchVehicles() {
            return linked && vehicles.size() >= 2 && supportsRequest(WatchProtocol.SWITCH_VEHICLE_FEATURE);
        }
        @Override public void onSwitchVehicleRequested(String targetVehicleId, String targetName) {
            requestSwitchVehicle(targetVehicleId, targetName);
        }
        @Override public void onCycleNextVehicleRequested() {
            WatchProtocol.VehicleOption next = WatchProtocol.nextCycleVehicle(vehicles, vehicleId);
            if (next != null) {
                requestSwitchVehicle(next.id(), next.name());
            }
        }
        @Override public void onOpenVehiclePickerRequested(int focusOffset) {
            openVehiclePicker(focusOffset, settingsOpen);
        }
        @Override public void onVehiclePickerClosed() {
            closeVehiclePicker();
        }
        @Override public void onStepVehiclePickerFocus(int stepDelta) {
            stepVehiclePickerFocus(stepDelta);
        }
        @Override public void onOpenSettingsFromPicker() {
            openSettingsFromGestureOrPicker();
        }
        @Override public void onLocalTextScaleChanged(String scaleToken) {
            localTextScale = WatchProtocol.normalizeLocalTextScale(scaleToken);
            prefs.edit().putString(TEXT_SCALE_KEY, localTextScale).apply();
        }
        @Override public WatchUpdateSession.Mode watchTransferMode() {
            return selfUpdater == null ? WatchUpdateSession.Mode.AUTO : selfUpdater.mode();
        }
        @Override public void onTransferModeChosen(WatchUpdateSession.Mode mode) {
            if (selfUpdater == null || selfUpdater.isTransferInProgress()) return;
            prefs.edit().putString("watchTransferMode", mode.name()).apply();
            selfUpdater.setMode(mode);
        }
        @Override public void onWatchUpdateActionClicked() {
            if (selfUpdater != null) selfUpdater.onPrimaryActionClicked();
        }
        @Override public WatchSelfUpdater.UiSnapshot watchUpdateSnapshot() {
            return selfUpdater == null ? null : selfUpdater.snapshot();
        }
    };

    private final WatchSelfUpdater.Host selfUpdaterHost = new WatchSelfUpdater.Host() {
        @Override public boolean isForegroundVisible() { return visible; }
        @Override public boolean isCarControlBusy() {
            return isBusy() || controlPending || phoneConfirmation || !confirmTitle.isEmpty()
                    || !switchingVehicleId.isEmpty() || !waitingUnlockToken.isEmpty()
                    || (views != null && views.activeHoldProgressPercent() > 0);
        }
        @Override public boolean isPhoneSppConnected() {
            return linked && handshakeComplete && client != null && client.isConnected();
        }
        @Override public boolean phoneSupportsBulkRelay() {
            return features != null && features.contains(WatchProtocol.WATCH_APK_RELAY_FEATURE);
        }
        @Override public String connectedPhoneAddress() {
            return client == null ? "" : client.connectedPeerAddress();
        }
        @Override public void sendJsonToPhone(JSONObject message) {
            if (client != null && client.isConnected()) {
                client.send(message.toString(), () -> {}, () -> true);
            }
        }
        @Override public void recordUpdateEvent(String event, String detail) {
            recordEvent(event, null, detail);
        }
        @Override public void onUpdateUiChanged() {
            if (views != null) views.renderWatchUpdateCard();
        }
        @Override public void showToast(String message) {
            WatchActivity.this.showToast(message);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        vibrator = getSystemService(Vibrator.class);
        hapticsEnabled = !"off".equals(prefs.getString(HAPTICS_KEY, "on"));
        triggerMode = WatchProtocol.normalizeTriggerMode(prefs.getString(TRIGGER_MODE_KEY, WatchProtocol.TRIGGER_DIALOG));
        twoPageMode = !"off".equals(prefs.getString(TWO_PAGE_KEY, "on"));
        localTextScale = WatchProtocol.normalizeLocalTextScale(prefs.getString(TEXT_SCALE_KEY, WatchProtocol.SCALE_AUTO));
        boolean roundScreen = getResources().getConfiguration().isScreenRound();
        DisplayMetrics dm = getResources().getDisplayMetrics();
        screenFormFactor = WatchProtocol.resolveScreenFormFactor(roundScreen, dm.widthPixels, dm.heightPixels);
        int controlColumns = WatchProtocol.controlColumns(roundScreen, dm.widthPixels, dm.heightPixels);
        boolean narrowScreen = !roundScreen && dm.heightPixels >= dm.widthPixels * 1.8f;
        int diameterPx = Math.min(dm.widthPixels, dm.heightPixels);
        WatchProtocol.WatchScale uiScale = new WatchProtocol.WatchScale(roundScreen, diameterPx, dm.density);
        loadEvents();

        client = new BluetoothPhoneClient(this, main, this);
        client.setPreferredAddress(prefs.getString(PHONE_ADDR_KEY, ""));

        themeController = new WatchThemeController(this, prefs);
        assetCache = new WatchAssetCache(this, prefs);
        selfUpdater = new WatchSelfUpdater(this, main, selfUpdaterHost);
        selfUpdater.setMode(WatchUpdateSession.Mode.restore(prefs.getString("watchTransferMode", "")));
        views = new WatchDashboardViews(this, themeController.themeStyles(), roundScreen, narrowScreen,
                controlColumns, uiScale, hapticsEnabled, twoPageMode, assetCache, dashboardHost);

        setContentView(views.buildUi());
        views.renderWatchUpdateCard();
        String justUpdated = WatchUpdateReceiver.consumeJustUpdatedVersion(prefs);
        if (!justUpdated.isEmpty()) {
            recordEvent("update_ok", null, "v" + justUpdated);
            showToast("✓ 已升级至 v" + justUpdated);
        }
        Thread sweepThread = new Thread(
                () -> WatchSelfInstaller.sweepOrphanSessionsAndCache(getApplicationContext(), BuildConfig.VERSION_CODE),
                "WatchUpdateSweep");
        sweepThread.setDaemon(true);
        sweepThread.start();
        themeClock = new ThemeClock(this, themeController::activeTheme,
                now -> themeController.renderTheme(this, now, views, WatchDashboardViews.BG, this::renderGrid));
        loadSnapshot();
        views.applyDial(dialConfig);
        assetCache.loadCachedControlIcons(brand);
        views.showCarBitmap(assetCache.loadCachedCarImage(brand, vehicleId));
        renderAll();
        handleShortcutRelayIntent(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShortcutRelayIntent(intent);
    }

    @Override protected void onStart() {
        super.onStart();
        main.removeCallbacks(releaseSessionTask);
        if (stoppedAt >= 0 && !WatchRecovery.withinGrace(stoppedAt, SystemClock.elapsedRealtime())) stopSession();
        stoppedAt = -1;
        visible = true;
        themeClock.start();
        if (!vehicleReady && compatibilityNotice.isEmpty()) waitForVehicle(STARTUP_WAIT_MS);
        reconnectAttempt = 0;
        connectionError = "";
        statusOnly = hasReply || interruptedExecution;
        if (interruptedExecution) {
            interruptedExecution = false;
            showExecutionReceipt("unknown", "", "");
        }
        updateBackInvokedCallback();
        ensureBluetoothAndConnect();
    }

    private void setParking(ParkingDisplay card) {
        if (java.util.Objects.equals(parkingCard, card)) return;
        parkingCard = card;
        updateParkingClock();
    }

    private void updateParkingClock() {
        main.removeCallbacks(parkingTick);
        long now = System.currentTimeMillis();
        views.setParking(parkingCard, now);
        long delay = parkingCard == null ? 0 : parkingCard.nextChangeMs(now);
        if (parkingVisible && delay > 0) main.postDelayed(parkingTick, delay);
    }

    @Override protected void onResume() {
        super.onResume();
        if (selfUpdater != null) selfUpdater.onHostResumed();
        parkingVisible = true;
        if (parkingCard != null) {
            updateParkingClock();
            renderMeta();
        }
    }

    @Override protected void onPause() {
        parkingVisible = false;
        main.removeCallbacks(parkingTick);
        super.onPause();
    }

    @Override protected void onStop() {
        visible = false;
        themeClock.stop();
        main.removeCallbacks(startupTimeoutTask);
        stoppedAt = SystemClock.elapsedRealtime();
        suspendSession();
        main.postDelayed(releaseSessionTask, WatchRecovery.GRACE_MS + 1);
        views.clearStartupAnimation();
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (selfUpdater != null) selfUpdater.onHostDestroyed();
        parkingVisible = false;
        main.removeCallbacks(parkingTick);
        main.removeCallbacks(releaseSessionTask);
        stopSession();
        unregisterBackInvokedCallback();
        super.onDestroy();
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        themeClock.refresh();
    }

    private void openVehiclePicker(int focusOffset, boolean fromSettings) {
        if (!dashboardHost.canSwitchVehicles() || !confirmTitle.isEmpty()) return;
        views.cancelActiveHold();
        pickerOpenedFromSettings = fromSettings;
        if (fromSettings) {
            settingsOpen = false;
        }
        WatchProtocol.VehicleOption target = WatchProtocol.resolveRelativeVehicle(
                vehicles, vehicleId, focusOffset == 0 ? 1 : focusOffset);
        pickerFocusId = target != null ? target.id() : "";
        vehiclePickerOpen = true;
        renderScreens();
    }

    private void closeVehiclePicker() {
        if (!vehiclePickerOpen && pickerFocusId.isEmpty()) return;
        vehiclePickerOpen = false;
        pickerFocusId = "";
        if (pickerOpenedFromSettings) {
            pickerOpenedFromSettings = false;
            settingsOpen = true;
        }
        renderScreens();
    }

    private void stepVehiclePickerFocus(int stepDelta) {
        if (!vehiclePickerOpen || vehicles.size() < 2) return;
        String baseId = !pickerFocusId.isEmpty() ? pickerFocusId : vehicleId;
        WatchProtocol.VehicleOption next = WatchProtocol.resolveRelativeVehicle(
                vehicles, baseId, stepDelta == 0 ? 1 : stepDelta);
        if (next != null && !next.id().equals(pickerFocusId)) {
            pickerFocusId = next.id();
            renderScreens();
        }
    }

    private void openSettingsFromGestureOrPicker() {
        if ((pending != null && !"hello".equals(pending.type())) || !confirmTitle.isEmpty()) return;
        views.cancelActiveHold();
        vehiclePickerOpen = false;
        pickerOpenedFromSettings = false;
        pickerFocusId = "";
        gestureSettingsOverride = true;
        settingsOpen = true;
        vibrateShort();
        renderScreens();
    }

    private boolean hasBackTarget() {
        return !waitingUnlockToken.isEmpty()
                || WatchProtocol.shouldInterceptBack(!confirmTitle.isEmpty(), vehiclePickerOpen, settingsOpen,
                        vehicleReady && views.useTwoPageShell(), views.currentPage());
    }

    private boolean handleBackNavigation() {
        if (!confirmTitle.isEmpty()) {
            cancelConfirmation();
            return true;
        }
        if (!waitingUnlockToken.isEmpty()) {
            cancelWaitingUnlockQueue();
            return true;
        }
        if (vehiclePickerOpen) {
            closeVehiclePicker();
            return true;
        }
        if (settingsOpen) {
            settingsOpen = false;
            gestureSettingsOverride = false;
            renderScreens();
            return true;
        }
        if (vehicleReady && views.useTwoPageShell() && views.currentPage() > 0) {
            views.setCurrentPage(0, true);
            updateBackInvokedCallback();
            return true;
        }
        return false;
    }

    private void updateBackInvokedCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        boolean needCallback = hasBackTarget();
        if (needCallback && !backCallbackRegistered) {
            android.window.OnBackInvokedCallback callback =
                    (android.window.OnBackInvokedCallback) backInvokedCallback;
            if (callback == null) {
                callback = this::handleBackNavigation;
                backInvokedCallback = callback;
            }
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
            backCallbackRegistered = true;
        } else if (!needCallback && backCallbackRegistered) {
            unregisterBackInvokedCallback();
        }
    }

    private void unregisterBackInvokedCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !backCallbackRegistered) return;
        android.window.OnBackInvokedCallback callback =
                (android.window.OnBackInvokedCallback) backInvokedCallback;
        if (callback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(callback);
        }
        backCallbackRegistered = false;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            swipeStartX = event.getX();
            swipeStartY = event.getY();
            swipeTriggered = false;
            swipeTracking = !views.isTouchOnSettingsSwitch(event);
        } else if (action == MotionEvent.ACTION_MOVE && swipeTracking && !swipeTriggered) {
            float dx = event.getX() - swipeStartX;
            float rawDy = event.getY() - swipeStartY;
            float dy = Math.abs(rawDy);
            if (!confirmTitle.isEmpty() || !waitingUnlockToken.isEmpty() || vehiclePickerOpen || settingsOpen) {
                if (dx > views.scalePx(42) && dx > dy * 1.6f) {
                    swipeTriggered = true;
                    swipeTracking = false;
                    dispatchCancelToSuper(event);
                    handleBackNavigation();
                    return true;
                }
            } else {
                boolean homeVisible = vehicleReady && views.isHomeShellVisible();
                int leftThreshold = Math.max(views.scalePx(48), Math.round(views.rootWidth() * 0.22f));
                if (dx < -leftThreshold && Math.abs(dx) > dy * 1.8f) {
                    WatchProtocol.HomeGestureAction leftAction = WatchProtocol.resolveHomeLeftSwipe(
                            homeVisible, !confirmTitle.isEmpty(), vehiclePickerOpen, settingsOpen,
                            isBusy(), controlPending, !switchingVehicleId.isEmpty(),
                            views.activeHoldProgressPercent(),
                            dashboardHost.canSwitchVehicles() && handshakeComplete);
                    if (leftAction != WatchProtocol.HomeGestureAction.NONE) {
                        swipeTriggered = true;
                        swipeTracking = false;
                        dispatchCancelToSuper(event);
                        views.cancelActiveHold();
                        if (leftAction == WatchProtocol.HomeGestureAction.OPEN_VEHICLE_PICKER_NEXT) {
                            vibrateShort();
                            openVehiclePicker(1, false);
                        } else if (leftAction == WatchProtocol.HomeGestureAction.OPEN_SETTINGS) {
                            openSettingsFromGestureOrPicker();
                        }
                        return true;
                    }
                }
                int vertThreshold = Math.max(views.scalePx(46), Math.round(views.rootHeight() * 0.20f));
                if (!views.useTwoPageShell() && dy > vertThreshold && dy > Math.abs(dx) * 1.7f) {
                    WatchProtocol.HomeGestureAction vertAction = WatchProtocol.resolveSinglePageVerticalSwipe(
                            homeVisible, views.useTwoPageShell(), !confirmTitle.isEmpty(),
                            vehiclePickerOpen, settingsOpen, isBusy(), controlPending,
                            !switchingVehicleId.isEmpty(), views.activeHoldProgressPercent(),
                            dashboardHost.canSwitchVehicles() && handshakeComplete, rawDy);
                    if (vertAction != WatchProtocol.HomeGestureAction.NONE) {
                        swipeTriggered = true;
                        swipeTracking = false;
                        dispatchCancelToSuper(event);
                        views.cancelActiveHold();
                        vibrateShort();
                        openVehiclePicker(
                                vertAction == WatchProtocol.HomeGestureAction.OPEN_VEHICLE_PICKER_PREV ? -1 : 1,
                                false);
                        return true;
                    }
                }
                WatchProtocol.EdgeRightSwipeOutcome rightOutcome = WatchProtocol.resolveHomeEdgeRightSwipe(
                        hasBackTarget(), swipeStartX, dx, dy, views.scalePx(36), views.scalePx(72));
                if (rightOutcome != WatchProtocol.EdgeRightSwipeOutcome.NONE) {
                    swipeTriggered = true;
                    swipeTracking = false;
                    dispatchCancelToSuper(event);
                    views.cancelActiveHold();
                    if (rightOutcome == WatchProtocol.EdgeRightSwipeOutcome.NAVIGATE_BACK) {
                        handleBackNavigation();
                    } else {
                        finish();
                    }
                    return true;
                }
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            boolean consumed = swipeTriggered;
            swipeTracking = false;
            swipeTriggered = false;
            if (consumed) return true;
        }
        return super.dispatchTouchEvent(event);
    }

    private void dispatchCancelToSuper(MotionEvent event) {
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
    }

    @Override public void onBackPressed() {
        if (handleBackNavigation()) return;
        super.onBackPressed();
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (views.handleCrownMotion(event)) {
            return true;
        }
        return super.dispatchGenericMotionEvent(event);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == BT_PERMISSION_REQUEST && client.hasPermission() && visible) {
            client.connect();
        }
    }

    private void ensureBluetoothAndConnect() {
        if (!visible) return;
        cancelReconnect();
        if (Build.VERSION.SDK_INT >= 31 && !client.hasPermission()) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN}, BT_PERMISSION_REQUEST);
            modeLabel = "待授权";
            renderMeta();
            return;
        }
        if (!client.isConnected()) {
            modeLabel = "连接中";
            renderMeta();
            client.connect();
        } else {
            syncStatus();
        }
    }

    private void suspendSession() {
        if (views != null) views.cancelActiveHold();
        client.cancelQueuedRequests();
        main.removeCallbacks(pollTask);
        cancelReconnect();
        clearToast();
        main.removeCallbacks(requestTimeoutTask);
        main.removeCallbacks(confirmTimeoutTask);
        main.removeCallbacks(secondPulseTask);
        clearConfirmationState();
        interruptedExecution |= pending != null && "execute".equals(pending.type());
        pending = null;
        pendingLongPress = false;
        pendingFromShortcut = false;
        pendingShortcutSafety = WatchShortcuts.SafetyTier.HIGH_SENSITIVITY;
        clearPendingShortcutRequest();
        assetCache.pauseImageSync();
        handshakeComplete = false;
        linked = false;
        recovery.statusReceived();
    }

    private void stopSession() {
        suspendSession();
        client.disconnect(null);
    }

    @Override public void onConnected(String deviceName) {
        if (!visible) return;
        cancelReconnect();
        connectionError = "";
        recordEvent("bt_connected", null, "SPP");
        handshakeComplete = false;
        sendRequest("hello", null, null, null);
    }

    @Override public void onMessage(byte[] data) {
        if (!visible) return;
        if (data.length > WatchFraming.MAX_FRAME_BYTES) {
            if (pending != null) recordEvent("drop", pending, "too_large");
            return;
        }
        try {
            JSONObject reply = new JSONObject(new String(data, StandardCharsets.UTF_8));
            if (WatchProtocol.isConfigPush(reply)) {
                String pushedBrand = reply.optString("brand");
                String pushedVid = reply.optString("vehicleId", "").trim();
                boolean vehicleSwitched = WatchProtocol.isVehicleSwitchPush(reply, brand, vehicleId);
                if (vehicleSwitched) {
                    if (views != null) views.cancelActiveHold();
                    if (pending != null && !"hello".equals(pending.type())) {
                        if ("control_icon".equals(pending.type())) assetCache.resetIconSync();
                        clearPending();
                    }
                    if (!pushedVid.isEmpty()) vehicleId = pushedVid;
                    applyVehicleSwitchReset(pushedBrand, reply.optString("brandName"));
                } else {
                    if (!pushedVid.isEmpty()) vehicleId = pushedVid;
                    if (!pushedBrand.isEmpty()) applyBrand(pushedBrand, reply.optString("brandName"));
                }
                boolean prevDay = themeController.isDay();
                WearThemeSync.Report prevThemeReport = themeController.themeSyncReport();
                if (reply.has("theme")) {
                    themeController.receiveTheme(reply, () -> themeClock.refresh());
                }
                boolean themeSyncChanged = !themeController.themeSyncReport().equals(prevThemeReport)
                        || themeController.isDay() != prevDay;
                receiveTriggerMode(reply);
                JSONObject nextDial = reply.optJSONObject("dial");
                boolean dialChanged = false;
                if (nextDial != null) {
                    long prevRev = dialConfig == null ? -1L : dialConfig.optLong("rev", -1L);
                    receiveDial(nextDial);
                    dialChanged = nextDial.optLong("rev", -1L) != prevRev;
                }
                if (reply.has("vehicleName")) {
                    String nextName = reply.optString("vehicleName").trim();
                    vehicleName = nextName.isEmpty() ? DEFAULT_VEHICLE_NAME : nextName;
                }
                if (vehicleSwitched) {
                    renderAll();
                    if (handshakeComplete) syncStatus();
                } else {
                    renderAll();
                    if ((dialChanged || themeSyncChanged) && linked && !isBusy() && confirmTitle.isEmpty()) {
                    if (pending != null && assetRequest(pending.type())) {
                        if (dialChanged || !THEME_ASSET.equals(pending.type()) || themeSyncChanged) {
                            if ("control_icon".equals(pending.type())) assetCache.resetIconSync();
                            clearPending();
                        }
                    }
                        syncStatus();
                    }
                }
                return;
            }
            if (WatchProtocol.isWatchUpdateOffer(reply)) {
                if (selfUpdater != null) selfUpdater.receivePhoneOffer(reply);
                return;
            }
            if (WatchProtocol.isCancelAck(reply)) {
                handleCancelAckReply(reply);
                return;
            }
            if (pending == null || !pending.id().equals(reply.optString("id"))) return;
            handleReply(pending, reply);
        } catch (JSONException ignored) {
        }
    }

    @Override public void onDisconnected(String reason) {
        if (!visible) return;
        disconnect(reason, "closed", pending);
    }

    @Override public void onError(String message) {
        if (!visible) return;
        modeLabel = "未连接";
        if ((vehicleReady || settingsOpen) && !message.equals(connectionError) && !receiptShowing) showToast(message);
        connectionError = message;
        renderAll();
        scheduleReconnect();
    }

    private void scheduleReconnect() {
        main.removeCallbacks(pollTask);
        if (!visible || reconnectScheduled || !client.hasPermission()) return;
        reconnectScheduled = true;
        long delay = WatchProtocol.reconnectDelayMillis(reconnectAttempt);
        reconnectAttempt = Math.min(5, reconnectAttempt + 1);
        main.postDelayed(reconnectTask, delay);
    }

    private void cancelReconnect() {
        main.removeCallbacks(reconnectTask);
        reconnectScheduled = false;
    }

    private void syncStatus() {
        if (!visible || !compatibilityNotice.isEmpty()) return;
        if (!client.isConnected()) {
            scheduleReconnect();
            return;
        }
        if (!handshakeComplete) {
            sendRequest("hello", null, null, null);
            return;
        }
        sendRequest("status", null, null, null);
    }

    private void schedulePoll() {
        main.removeCallbacks(pollTask);
        if (!visible || pending != null || !confirmTitle.isEmpty() || !compatibilityNotice.isEmpty()) return;
        boolean functionPending = controlStates != null
                && mapped.stream().anyMatch(action -> "loading".equals(controlStates.optString(action)));
        long delay = phoneConfirmation ? PHONE_CONFIRM_INTERVAL_MS
                : (controlPending || functionPending) ? CONTROL_STATUS_INTERVAL_MS : STATUS_INTERVAL_MS;
        main.postDelayed(pollTask, delay);
    }

    private static boolean assetRequest(String type) {
        return "car_image".equals(type) || "control_icon".equals(type) || THEME_ASSET.equals(type);
    }

    private boolean isBusy() {
        return pending != null && !"status".equals(pending.type()) && !assetRequest(pending.type());
    }

    private void waitForVehicle(long timeout) {
        vehicleReceived = false;
        vehicleWaitExpired = false;
        main.removeCallbacks(startupTimeoutTask);
        main.postDelayed(startupTimeoutTask, timeout);
        renderScreens();
    }

    private void retryVehicle() {
        if (isBusy() || !compatibilityNotice.isEmpty()) return;
        boolean refresh = handshakeComplete && client.isConnected() && supportsRequest("refresh") && !controlPending;
        waitForVehicle(refresh ? STARTUP_REFRESH_WAIT_MS : STARTUP_WAIT_MS);
        if (refresh) sendRequest("refresh", null, null, null);
        else if (handshakeComplete && client.isConnected()) syncStatus();
        else ensureBluetoothAndConnect();
    }

    private boolean canOpenPhoneSetup() {
        return linked && handshakeComplete && client.isConnected()
                && compatibilityNotice.isEmpty()
                && !(externalBrand() && !brandControls)
                && supportsRequest(WatchProtocol.OPEN_PHONE_FEATURE);
    }

    private void requestOpenPhone() {
        if (isBusy() || !confirmTitle.isEmpty() || !compatibilityNotice.isEmpty()) return;
        if (!linked || !handshakeComplete || !client.isConnected()) {
            views.showSetupGuideDialog();
            return;
        }
        if (!supportsRequest(WatchProtocol.OPEN_PHONE_FEATURE)) {
            showToast("请在手机打开「口袋车控」添加" + brandName() + "组件");
            triggerRefresh();
            return;
        }
        vibrateShort();
        sendRequest(WatchProtocol.OPEN_PHONE_FEATURE, null, null, null);
    }

    private void triggerRefresh() {
        if (isBusy() || !confirmTitle.isEmpty()) return;
        if (controlPending) {
            showToast(controlNotice.isEmpty() ? "正在同步车况" : controlNotice);
            syncStatus();
            return;
        }
        if (!client.isConnected()) {
            ensureBluetoothAndConnect();
            return;
        }
        assetCache.clearCarImageFailures();
        if (supportsRequest("refresh")) showToast("正在刷新车况…");
        sendRequest("refresh", null, null, null);
    }

    private void sendRequest(String type, String action, String token, String direction) {
        sendRequest(type, action, token, direction, "");
    }

    private void sendRequest(String type, String action, String token, String direction, String command) {
        if (!visible || !confirmTitle.isEmpty()) return;
        if (!"hello".equals(type) && !handshakeComplete) return;
        if (!supportsRequest(type)) {
            showToast("手机端不支持此功能，请更新到配套版本");
            if ("prepare".equals(type) || "execute".equals(type)) vibrateFailure();
            return;
        }
        if (pending != null && (isBusy() || "status".equals(type) || assetRequest(type))) return;
        if (pending != null && "control_icon".equals(pending.type())) assetCache.resetIconSync();
        clearPending();
        main.removeCallbacks(pollTask);

        String id = Long.toString(System.currentTimeMillis(), 36) + "_" + Long.toString(++sequence, 36);
        PendingRequest req = new PendingRequest(id, type, action, direction, command, vehicleId);
        pending = req;
        renderMeta();

        long timeout = "hello".equals(type) ? HELLO_TIMEOUT_MS
                : WatchProtocol.requestTimeout(type, refreshBeforePrepare);
        main.postDelayed(requestTimeoutTask, timeout);
        try {
            JSONObject request = "car_image".equals(type)
                    ? WatchProtocol.buildCarImageRequest(id, assetCache.imageSyncHash(), assetCache.imageSyncChunkCount())
                    : "control_icon".equals(type)
                    ? WatchProtocol.buildControlIconRequest(id, assetCache.iconSyncHash(), assetCache.iconSyncChunkCount())
                    : THEME_ASSET.equals(type) ? themeController.buildAssetRequest(id)
                    : (WatchProtocol.SWITCH_VEHICLE_FEATURE.equals(type) || WatchProtocol.CONFIRM_VEHICLE_SWITCH_FEATURE.equals(type))
                    ? WatchProtocol.buildVehicleSwitchRequest(id, type, token)
                    : "hello".equals(type)
                    ? WatchProtocol.buildHelloRequest(id, BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE, WatchSelfInstaller.canInstallPackages(this),
                            screenFormFactor)
                    : WatchProtocol.buildRequest(id, type, action, token, direction, BuildConfig.VERSION_NAME);
            if ("hello".equals(type) && selfUpdater != null) {
                request.getJSONObject("selfUpdate").put("transferMode", selfUpdater.mode().name());
            }
            if ("status".equals(type) && supportsRequest("control_icon")) {
                request.put("themeDay", themeController.isDay());
            }
            if ("status".equals(type) && features != null && features.contains(WearThemeSync.FEATURE)) {
                request.put(WearThemeSync.FIELD, themeController.themeSyncReport().json());
            }
            if ("prepare".equals(type)) request.put("brand", brand);
            if (("prepare".equals(type) || "execute".equals(type)) && !req.vehicleId().isEmpty()) {
                request.put("vehicleId", req.vehicleId());
            }
            if ("execute".equals(type) && features != null) {
                if (features.contains(WatchProtocol.COMPACT_EXECUTE_ACK)) {
                    request.put("compactAck", true);
                }
                if (features.contains(WatchProtocol.WAITING_UNLOCK_FEATURE)) {
                    request.put("supportsWaitingUnlock", true);
                }
            }
            recordEvent("send", req, "");
            client.send(request.toString(), () -> {
                if (pending != req) return;
                recordEvent("send_failed", req, "");
                if ("hello".equals(type)) finishHello(null);
                else if (THEME_ASSET.equals(type)) retryThemeChunk();
                else if (assetRequest(type)) failAssetSync(type);
                else disconnect("发送失败，请检查蓝牙连接", "send_failed", req);
            }, () -> visible);
        } catch (JSONException invalid) {
            clearPending();
        }
    }

    private void onRequestTimeout() {
        if (pending == null) return;
        PendingRequest req = pending;
        recordEvent("timeout", req, "");
        if ("hello".equals(req.type())) {
            finishHello(null);
        } else if (THEME_ASSET.equals(req.type())) {
            retryThemeChunk();
        } else if (assetRequest(req.type())) {
            failAssetSync(req.type());
        } else if (WatchProtocol.SWITCH_VEHICLE_FEATURE.equals(req.type())
                || WatchProtocol.CONFIRM_VEHICLE_SWITCH_FEATURE.equals(req.type())) {
            switchingVehicleId = "";
            clearPending();
            vibrateFailure();
            showToast("连接超时，未切换车辆");
            renderAll();
            schedulePoll();
        } else if (recovery.retryTimeout(req.type())) {
            clearPending();
            modeLabel = "同步中";
            renderMeta();
            syncStatus();
        } else {
            disconnect("手机回复超时，请检查连接", "timeout", req);
        }
    }

    private void clearPending() {
        main.removeCallbacks(requestTimeoutTask);
        pending = null;
        pendingLongPress = false;
        pendingFromShortcut = false;
        pendingShortcutSafety = WatchShortcuts.SafetyTier.HIGH_SENSITIVITY;
    }

    private void receiveTriggerMode(JSONObject message) {
        if (message == null || !message.has("trigger")) return;
        String raw = message.optString("trigger");
        if (!WatchProtocol.TRIGGER_DIALOG.equals(raw) && !WatchProtocol.TRIGGER_LONG_PRESS.equals(raw)) return;
        boolean changed = !raw.equals(triggerMode);
        triggerMode = raw;
        prefs.edit().putString(TRIGGER_MODE_KEY, raw).apply();
        if (changed) {
            if (views != null) views.cancelActiveHold();
            renderGrid();
        }
    }

    private void finishHello(JSONObject reply) {
        clearPending();
        if (reply != null) {
            JSONArray featArray = reply.optJSONArray("features");
            List<String> list = new ArrayList<>();
            if (featArray != null) {
                for (int i = 0; i < featArray.length(); i++) list.add(featArray.optString(i));
            }
            features = list;
            compatibilityNotice = WatchProtocol.compatibilityMessage(reply, BuildConfig.VERSION_NAME);
            if (!compatibilityNotice.isEmpty()) {
                clearPendingShortcutRequest();
                modeLabel = "版本不符";
                if (vehicleReady || settingsOpen) showToast(compatibilityNotice);
                renderAll();
                return;
            }
            themeController.receiveTheme(reply, () -> themeClock.refresh());
            receiveTriggerMode(reply);
            receiveDial(reply.optJSONObject("dial"));
        }
        handshakeComplete = true;
        if (selfUpdater != null) selfUpdater.onPhoneConnected();
        syncStatus();
    }

    private boolean supportsRequest(String type) {
        if ("status".equals(type) || "hello".equals(type)) return true;
        String feature = switch (type) {
            case "refresh" -> "refresh";
            case "prepare", "execute" -> "confirm";
            case "cancel" -> "cancel";
            case "control_icon" -> WatchProtocol.CONTROL_ICONS_FEATURE;
            case WatchProtocol.OPEN_PHONE_FEATURE -> WatchProtocol.OPEN_PHONE_FEATURE;
            case WatchProtocol.SWITCH_VEHICLE_FEATURE, WatchProtocol.CONFIRM_VEHICLE_SWITCH_FEATURE ->
                    WatchProtocol.SWITCH_VEHICLE_FEATURE;
            default -> type;
        };
        return features == null || features.contains(feature);
    }

    private void handleReply(PendingRequest request, JSONObject reply) {
        if (THEME_ASSET.equals(request.type())) {
            clearPending();
            try {
                if (themeController.acceptTransferChunk(reply, () -> themeClock.refresh())) {
                    reportThemeSoon();
                    return;
                }
                if (themeController.incrementAndCheckStatusSyncDue()) syncStatus();
                else continueAssetSync();
            } catch (IOException | IllegalArgumentException invalid) {
                failAssetSync(request.type());
            }
            return;
        }
        String err = reply.optString("error");
        if (reply.optInt("v") == WatchProtocol.PROTOCOL && "reply".equals(reply.optString("type")) && !err.isEmpty()) {
            String message = "too_large".equals(err) ? "手机回复超过 2048 B"
                    : "internal".equals(err) ? "手机端内部错误" : "手机返回未知错误";
            recordEvent("recv", request, err);
            disconnect(message, "reply_error", request);
            return;
        }
        if ("hello".equals(request.type())) {
            if ("hello-reply".equals(reply.optString("type")) && reply.has("v") && reply.has("protocol")) {
                recordEvent("recv", request, "hello-reply");
                String helloVid = reply.optString("vehicleId", "").trim();
                if (!helloVid.isEmpty()) {
                    boolean switched = !vehicleId.isEmpty() && !helloVid.equals(vehicleId);
                    vehicleId = helloVid;
                    if (switched) applyVehicleSwitchReset(reply.optString("brand"), reply.optString("brandName"));
                }
                if (reply.has("vehicleType")) {
                    vehicleType = "two_wheel".equals(reply.optString("vehicleType")) ? "two_wheel" : "car";
                }
                applyBrand(reply.optString("brand"), reply.optString("brandName"));
                finishHello(reply);
            }
            return;
        }
        if ("execute".equals(request.type()) && WatchProtocol.isExecuteAck(reply)) {
            recordEvent("recv", request, "execute_ack:" + reply.optString("status"));
            clearPending();
            clearConfirmationState();
            slotLoadingSinceMs.clear();
            autoRefreshedLoadingActions.clear();
            available.clear();
            controlPending = true;
            controlNotice = "";
            statusOnly = true;
            String status = reply.optString("status");
            if (WatchProtocol.WAITING_UNLOCK_FEATURE.equals(status)) {
                armWaitingUnlockCancel(
                        WatchProtocol.LOCKED_QUEUE_CANCEL_TOKEN,
                        reply.optLong("remainingMs", 0L),
                        reply.optLong("queueId", 0L));
            } else {
                clearWaitingUnlockCancel();
            }
            showExecutionReceipt(status, "unknown".equals(status) ? "" : reply.optString("message"), request.command());
            renderAll();
            syncStatus();
            return;
        }
        if ("car_image".equals(request.type())) {
            if (reply.optInt("v") != WatchProtocol.PROTOCOL || !"car_image_reply".equals(reply.optString("type"))) return;
            if (!assetCache.acceptCarImageChunk(reply.optString("hash"), reply.optInt("index", -1),
                    reply.optInt("total", 0), reply.optString("data"))) {
                recordEvent("car_img_fail", request, "bad_chunk");
                failAssetSync(request.type(), true);
                return;
            }
            clearPending();
            if (!assetCache.isCarImageSyncComplete()) {
                sendRequest("car_image", null, null, null);
                return;
            }
            WatchAssetCache.CompletedCarImage result = assetCache.finishCarImageSync(brand, vehicleId);
            if (result.bitmap() != null) {
                views.showCarBitmap(result.bitmap());
                recordEvent("car_img_ok", null, result.hash());
            } else {
                recordEvent("car_img_fail", null, result.errorDetail());
            }
            continueAssetSync();
            return;
        }
        if ("control_icon".equals(request.type())) {
            if (reply.optInt("v") != WatchProtocol.PROTOCOL || !"control_icon_reply".equals(reply.optString("type"))) return;
            if (!assetCache.acceptControlIconChunk(reply.optString("hash"), reply.optInt("index", -1),
                    reply.optInt("total", 0), reply.optString("data"))) {
                failAssetSync(request.type());
                return;
            }
            clearPending();
            if (!assetCache.isControlIconSyncComplete()) {
                sendRequest("control_icon", null, null, null);
                return;
            }
            WatchAssetCache.CompletedIcon completed = assetCache.finishControlIconSync(brand, mapped);
            if (completed.gridChanged()) renderGrid();
            if (!confirmTitle.isEmpty() && completed.bitmap() != null
                    && completed.hash().equals(assetCache.iconHashForAction(confirmAction))) {
                views.showSyncedConfirmIcon(completed.bitmap());
            }
            continueAssetSync();
            return;
        }
        if (reply.optInt("v") != WatchProtocol.PROTOCOL || !"reply".equals(reply.optString("type"))) return;
        String replyMode = reply.optString("mode");
        if (!"demo".equals(replyMode) && !"live".equals(replyMode)) return;

        String receipt = "execute".equals(request.type()) ? "execute_ack:" + reply.optString("status") : "";
        recordEvent("recv", request, receipt);
        reconnectAttempt = 0;
        String replyVid = reply.optString("vehicleId", "").trim();
        boolean sameBrandVidChanged = !replyVid.isEmpty() && !vehicleId.isEmpty() && !replyVid.equals(vehicleId);
        if (!replyVid.isEmpty()) vehicleId = replyVid;
        vehicleType = "two_wheel".equals(reply.optString("vehicleType")) ? "two_wheel" : "car";
        vehicleGuard = reply.optString("vehicleGuard", "").trim();
        vehicles = WatchProtocol.parseVehicles(reply.optJSONArray("vehicles"));
        switchingVehicleId = "";
        if (sameBrandVidChanged) {
            applyVehicleSwitchReset(reply.optString("brand"), reply.optString("brandName"));
        } else {
            applyBrand(reply.optString("brand"), reply.optString("brandName"));
        }
        WearThemeSync.Report previousThemeReport = themeController.themeSyncReport();
        themeController.receiveTheme(reply, () -> themeClock.refresh());
        receiveTriggerMode(reply);
        receiveDial(reply.optJSONObject("dial"));
        boolean firstReply = !linked || !mode.equals(replyMode);
        boolean wasLongPress = pendingLongPress;
        boolean wasFromShortcut = pendingFromShortcut;
        WatchShortcuts.SafetyTier shortcutSafety = pendingShortcutSafety;
        clearPending();
        if ("status".equals(request.type())) recovery.statusReceived();
        linked = true;
        hasReply = true;
        mode = replyMode;
        modeLabel = "demo".equals(mode) ? "演示" : "已连接";
        phoneConfirmation = reply.optBoolean("phoneConfirmation", false);
        String previousNotice = controlNotice;
        boolean wasControlPending = controlPending;
        controlNotice = reply.optString("controlNotice");
        blockedControls = reply.optJSONObject("blocked") != null ? reply.optJSONObject("blocked") : new JSONObject();
        controlPending = reply.optBoolean("controlPending", false) || phoneConfirmation;
        if (phoneConfirmation) controlNotice = "请在手机确认" + brandName() + "操作";

        List<String> replyAvailable = WatchProtocol.knownActions(reply.optJSONArray("available"));
        List<String> replyMapped = reply.has("mapped")
                ? WatchProtocol.knownActions(reply.optJSONArray("mapped"))
                : new ArrayList<>(replyAvailable);
        brandControls = reply.optBoolean("brandControls");
        refreshBeforePrepare = WatchProtocol.refreshBeforePrepare(reply);
        replyAvailable.removeIf(this::unsupportedBrandAction);
        replyMapped.removeIf(this::unsupportedBrandAction);
        int maxSlots = WatchProtocol.homeActions(brand, dialConfig);
        if (replyMapped.size() > maxSlots) {
            replyMapped = new ArrayList<>(replyMapped.subList(0, maxSlots));
        }
        boolean partialUpdate = controlPending && !firstReply && replyMapped.size() < mapped.size()
                && mapped.containsAll(replyMapped);
        if (!partialUpdate) mapped = replyMapped;
        if (sameBrandVidChanged || firstReply) {
            slotLoadingSinceMs.clear();
            autoRefreshedLoadingActions.clear();
        }
        lynkControlLabels = reply.optJSONObject("controlLabels");
        JSONObject rawControlStates = reply.optJSONObject("controlStates");
        long statusNowElapsed = SystemClock.elapsedRealtime();
        controlStates = WatchProtocol.normalizeStalledLoadingStates(
                rawControlStates,
                lynkControlLabels,
                mapped,
                controlPending || phoneConfirmation,
                slotLoadingSinceMs,
                statusNowElapsed,
                WatchProtocol.STALLED_SLOT_LOADING_TIMEOUT_MS);
        boolean autoRefreshStalledSlot = "status".equals(request.type())
                && "live".equals(mode)
                && supportsRequest("refresh")
                && WatchProtocol.shouldAutoRefreshStalledLoading(
                        rawControlStates,
                        mapped,
                        controlPending || phoneConfirmation,
                        slotLoadingSinceMs,
                        autoRefreshedLoadingActions,
                        statusNowElapsed,
                        WatchProtocol.AUTO_REFRESH_STALLED_LOADING_MS);

        switchStateCheck = reply.optBoolean("switchStateCheck", true);
        JSONObject reportedDirections = reply.optJSONObject("controlDirections");
        controlDirectionsSupported = reportedDirections != null;
        cachedVehicle = reply.optBoolean("vehicleCached", false);
        Map<String, String> directions = cachedVehicle
                ? Map.of()
                : WatchProtocol.readControlDirections(reportedDirections, reply.optString("lockState"));
        if (!controlPending || firstReply || cachedVehicle || reply.has("tapActions")) {
            Set<String> parsedTaps = WatchProtocol.readTapActions(reply.optJSONArray("tapActions"));
            parsedTaps.removeIf(this::unsupportedBrandAction);
            tapActions = cachedVehicle ? Set.of() : parsedTaps;
        }

        available = new ArrayList<>();
        if (!controlPending) {
            for (String action : replyAvailable) {
                if (mapped.contains(action) && !WatchProtocol.blocksControl(lynkControlLabels, controlStates, action)
                        && WatchProtocol.canExposeAction(mode, switchStateCheck, directions.containsKey(action),
                        WatchProtocol.needsDirection(action, controlDirectionsSupported, tapActions),
                        "lock".equals(action), cachedVehicle)) {
                    available.add(action);
                }
            }
        }
        if (controlPending && !firstReply && !cachedVehicle) {
            controlDirections.putAll(directions);
        } else {
            controlDirections = new LinkedHashMap<>(directions);
        }

        if (reply.has("vehicleName")) {
            String nextName = reply.optString("vehicleName").trim();
            vehicleName = nextName.isEmpty() ? DEFAULT_VEHICLE_NAME : nextName;
        }
        JSONObject vehicle = reply.optJSONObject("vehicle");
        ParkingDisplay parking = "live".equals(mode) ? ParkingDisplay.from(vehicle, replyVid) : null;
        setParking(parking);
        lockUnlocked = !cachedVehicle && WatchProtocol.isVehicleUnlocked(
                reply.optString("lockState"), vehicle == null ? "" : vehicle.optString("motion"));
        applyVehicle(vehicle, cachedVehicle);
        String departure = reply.optString("departureGuard").trim();
        if (!cachedVehicle && !departure.isEmpty()) motionLabel = departure;
        vehicleReceived = true;
        main.removeCallbacks(startupTimeoutTask);
        if ("live".equals(mode) && vehicle != null && (vehicle.optLong("updatedAt") > 0 || parking != null)) {
            try {
                JSONObject snapshot = new JSONObject(vehicle.toString());
                if (parking == null) snapshot.remove("parking");
                snapshot.put("brand", brand).put("brandName", externalBrandName)
                        .put("vehicleId", vehicleId).put("vehicleType", vehicleType);
                snapshot.put("mapped", new JSONArray(mapped));
                if (lynkControlLabels != null && lynkControlLabels.length() > 0) {
                    snapshot.put("controlLabels", lynkControlLabels);
                }
                if (dialConfig != null) {
                    snapshot.put("dial", dialConfig);
                }
                if ("LYNKCO".equals(brand)) {
                    snapshot.put("controlStates", controlStates == null ? new JSONObject() : controlStates);
                }
                snapshot.put("vehicleName", vehicleName);
                String text = snapshot.toString();
                if (!text.equals(storedSnapshot)) {
                    storedSnapshot = text;
                    prefs.edit().putString(SNAPSHOT_KEY, text).apply();
                }
            } catch (JSONException ignored) {
            }
        } else if ("live".equals(mode) && !storedSnapshot.isEmpty()
                && (externalBrand() || storedSnapshot.contains("\"parking\""))) {
            storedSnapshot = "";
            prefs.edit().remove(SNAPSHOT_KEY).apply();
        }

        String voiceAction = WatchProtocol.voiceAction(brand, reply.optString("voiceAction"));
        boolean allowVoice = !statusOnly;
        if ("status".equals(request.type()) && "live".equals(mode)
                && !waitingUnlockToken.isEmpty() && supportsRequest(WatchProtocol.CANCEL_ACK_FEATURE)) {
            long remMs = reply.optLong("lockedQueueRemainingMs", 0L);
            long qid = reply.optLong("lockedQueueId", 0L);
            if (remMs > 0L && (waitingUnlockQueueId <= 0L || qid <= 0L || qid == waitingUnlockQueueId)) {
                armWaitingUnlockCancel(waitingUnlockToken, remMs, qid > 0L ? qid : waitingUnlockQueueId);
            } else {
                clearWaitingUnlockCancel();
            }
        }
        if ("status".equals(request.type())) statusOnly = false;
        if ("status".equals(request.type()) && pendingShortcutRequest == null && allowVoice && !voiceAction.isEmpty()
                && available.contains(voiceAction) && confirmTitle.isEmpty()) {
            selectAction(voiceAction);
            return;
        }
        String status = reply.optString("status");
        String replyAction = reply.optString("action");
        String token = reply.optString("token");
        String message = reply.optString("message");
        boolean directionChanged = request.controlDirection() != null
                && !request.controlDirection().equals(directions.get(request.action()));
        boolean lynkTargetUnavailable = "prepare".equals(request.type()) && "LYNKCO".equals(brand)
                && !available.contains(request.action());

        if ("prepare".equals(request.type()) && "confirm".equals(status) && request.action().equals(replyAction)
                && (request.vehicleId().isEmpty() || request.vehicleId().equals(vehicleId))
                && !directionChanged && !lynkTargetUnavailable && token.length() == 36 && !message.isEmpty()) {
            clearToast();
            confirmAction = request.action();
            confirmToken = token;
            if (WatchShortcuts.shouldAutoExecutePrepare(reply.opt("confirmationRequired"),
                    wasLongPress, wasFromShortcut, phoneConfirmation, shortcutSafety)) {
                executeConfirmation(message, wasLongPress && !wasFromShortcut);
                return;
            }
            confirmIconAsset = WatchProtocol.iconAsset(request.action(), directions.get(request.action()),
                    WatchProtocol.lynkControlLabel(lynkControlLabels, controlStates, request.action()),
                    mapped.contains("unlock"));
            confirmTitle = message;
            main.removeCallbacks(confirmTimeoutTask);
            main.postDelayed(confirmTimeoutTask, CONFIRM_TIMEOUT_MS);
        } else if ("execute".equals(request.type()) && "live".equals(mode)) {
            if (WatchProtocol.WAITING_UNLOCK_FEATURE.equals(status)) {
                armWaitingUnlockCancel(
                        WatchProtocol.LOCKED_QUEUE_CANCEL_TOKEN,
                        reply.optLong("remainingMs", 0L),
                        reply.optLong("queueId", 0L));
            } else {
                clearWaitingUnlockCancel();
            }
            showExecutionReceipt(status, "unknown".equals(status) ? "" : message, request.command());
        } else if (!"status".equals(request.type())) {
            boolean dispatched = ("execute".equals(request.type()) && "dispatched".equals(status))
                    || (WatchProtocol.OPEN_PHONE_FEATURE.equals(request.type())
                    && ("opened".equals(status) || "notified".equals(status)))
                    || ((WatchProtocol.SWITCH_VEHICLE_FEATURE.equals(request.type())
                    || WatchProtocol.CONFIRM_VEHICLE_SWITCH_FEATURE.equals(request.type()))
                    && "ready".equals(status));
            String toastMessage = message;
            if (controlPending && (phoneConfirmation || !"dispatched".equals(status))) {
                toastMessage = controlNotice.isEmpty() ? "正在同步车况" : controlNotice;
            } else if ("confirm".equals(status) && (directionChanged || lynkTargetUnavailable)) {
                toastMessage = "按钮状态已变化，请重新选择";
            }
            showToast(toastMessage);
            if (dispatched) vibrateShort();
            else if ("prepare".equals(request.type()) || "execute".equals(request.type())) vibrateFailure();
        } else if ((!receiptShowing || phoneConfirmation)
                && (firstReply || !previousNotice.equals(controlNotice) || wasControlPending != controlPending)) {
            clearToast();
            if (!controlPending || phoneConfirmation) showToast(controlNotice);
        }
        renderAll();
        if (assetCache.syncActionIconMetadata(brand, mapped, reply.optJSONObject("actionIcons"))) {
            renderGrid();
        }
        if ("status".equals(request.type()) && pendingShortcutRequest != null && dispatchPendingShortcutIfReady()) {
            if (pending == null && confirmTitle.isEmpty()) {
                schedulePoll();
            }
            return;
        }
        boolean statusReply = "status".equals(request.type()) || "refresh".equals(request.type())
                || WatchProtocol.SWITCH_VEHICLE_FEATURE.equals(request.type())
                || WatchProtocol.CONFIRM_VEHICLE_SWITCH_FEATURE.equals(request.type());
        if (statusReply && !controlPending && confirmTitle.isEmpty()) {
            if (autoRefreshStalledSlot && !isBusy() && switchingVehicleId.isEmpty()) {
                sendRequest("refresh", null, null, null);
                return;
            }
            var report = themeController.themeSyncReport();
            if (features != null && features.contains(WearThemeSync.FEATURE)
                    && report.phase() != WearThemeSync.Phase.SYNCING && !report.equals(previousThemeReport)) {
                syncStatus();
                return;
            }
            themeController.resetChunksSinceStatus();
            String imgHash = reply.optString("carImageHash");
            int imgChunks = reply.optInt("carImageChunks", 0);
            if (reply.optBoolean("noCarImage") && imgHash.isEmpty()) {
                assetCache.clearCachedCarImageForVehicle(brand, vehicleId);
                views.showCarBitmap(null);
            } else if (supportsRequest("car_image")) {
                if (assetCache.offerCarImageSync(imgHash, imgChunks)) {
                    recordEvent("car_img_start", request, imgHash + "x" + imgChunks);
                }
            } else {
                assetCache.resetImageSync();
            }
            continueAssetSync();
            return;
        }
        schedulePoll();
    }

    private void onConfirmTimeout() {
        cancelConfirmation();
        showToast("确认已过期，请重新选择");
        vibrateFailure();
    }

    private boolean canChargeAction(String action) {
        if (action == null || action.isEmpty() || isBusy() || !switchingVehicleId.isEmpty()
                || WatchProtocol.GUARD_TIER3_CONFIRM.equals(vehicleGuard) || !confirmTitle.isEmpty()) return false;
        if (!linked || controlPending || !mapped.contains(action)) return false;
        if (WatchProtocol.blocksControl(lynkControlLabels, controlStates, action)) return false;
        if ("live".equals(mode) && !available.contains(action)) {
            if ((blockedControls != null && !blockedControls.optString(action).isEmpty())
                    || !controlNotice.isEmpty()) {
                return false;
            }
            if (action.startsWith("lynk_")
                    || (switchStateCheck && (WatchProtocol.needsDirection(action, controlDirectionsSupported, tapActions)
                    || ("lock".equals(action) && cachedVehicle)))) {
                return false;
            }
        }
        return true;
    }

    private void handleShortcutRelayIntent(Intent intent) {
        if (intent == null) return;
        String kind = intent.getStringExtra(WatchShortcuts.EXTRA_RELAY_KIND);
        String target = intent.getStringExtra(WatchShortcuts.EXTRA_RELAY_TARGET);
        boolean lockOnly = intent.getBooleanExtra(WatchShortcuts.EXTRA_RELAY_LOCK_ONLY, false);
        String token = intent.getStringExtra(WatchShortcuts.EXTRA_RELAY_TOKEN);
        intent.removeExtra(WatchShortcuts.EXTRA_RELAY_KIND);
        intent.removeExtra(WatchShortcuts.EXTRA_RELAY_TARGET);
        intent.removeExtra(WatchShortcuts.EXTRA_RELAY_LOCK_ONLY);
        intent.removeExtra(WatchShortcuts.EXTRA_RELAY_TOKEN);

        long now = SystemClock.elapsedRealtime();
        WatchShortcuts.ParsedRequest parsed = WatchShortcuts.consumeRelayIntent(
                kind, target, lockOnly, token, now);
        if (parsed == null) return;

        recordEvent("shortcut", null, parsed.kind() == WatchShortcuts.Kind.OPEN_CONTROLS
                ? WatchShortcuts.RELAY_KIND_OPEN_CONTROLS
                : (parsed.lockOnly() ? "lock_only" : parsed.targetAction()));
        focusControlsPageForShortcut();
        if (parsed.kind() == WatchShortcuts.Kind.OPEN_CONTROLS) {
            clearPendingShortcutRequest();
            return;
        }
        if (visible && (isBusy() || !confirmTitle.isEmpty() || !switchingVehicleId.isEmpty())) {
            clearPendingShortcutRequest();
            showToast("当前有车控操作进行中，请稍候");
            vibrateFailure();
            return;
        }
        pendingShortcutRequest = parsed;
        pendingShortcutDeadlineMs = now + WatchShortcuts.WAIT_CONNECTION_TIMEOUT_MS;
        main.removeCallbacks(shortcutTimeoutTask);
        main.postDelayed(shortcutTimeoutTask, WatchShortcuts.WAIT_CONNECTION_TIMEOUT_MS);

        if (visible && linked && handshakeComplete && client.isConnected()) {
            if (pending != null && "status".equals(pending.type())) {
                return;
            }
            dispatchPendingShortcutIfReady();
        } else if (visible) {
            ensureBluetoothAndConnect();
        }
    }

    private void focusControlsPageForShortcut() {
        if (views == null) return;
        if (confirmTitle.isEmpty() && !isBusy()) {
            boolean overlayClosed = vehiclePickerOpen || settingsOpen;
            vehiclePickerOpen = false;
            pickerOpenedFromSettings = false;
            pickerFocusId = "";
            settingsOpen = false;
            gestureSettingsOverride = false;
            if (overlayClosed) renderScreens();
        }
        if (views.useTwoPageShell()) {
            views.setCurrentPage(1, visible);
            updateBackInvokedCallback();
        }
    }

    private boolean dispatchPendingShortcutIfReady() {
        WatchShortcuts.ParsedRequest req = pendingShortcutRequest;
        if (req == null) return false;
        long now = SystemClock.elapsedRealtime();
        if (now > pendingShortcutDeadlineMs) {
            clearPendingShortcutRequest();
            return false;
        }
        if (!visible || !linked || !handshakeComplete || !client.isConnected()) {
            return false;
        }
        clearPendingShortcutRequest();
        focusControlsPageForShortcut();
        if (isBusy() || !confirmTitle.isEmpty() || !switchingVehicleId.isEmpty()) {
            showToast("当前有车控操作进行中，请稍候");
            vibrateFailure();
            return true;
        }
        WatchShortcuts.Resolution resolution = WatchShortcuts.resolveControlTarget(
                req, brand, mapped, controlDirections, tapActions, lynkControlLabels, controlStates);
        if (resolution.outcome() == WatchShortcuts.ResolutionOutcome.ALREADY_SATISFIED) {
            showToast(resolution.notice());
            vibrateShort();
            return true;
        }
        if (resolution.outcome() != WatchShortcuts.ResolutionOutcome.DISPATCH) {
            return false;
        }
        String targetAction = resolution.resolvedAction();
        selectAction(targetAction, false);
        if (pending != null && "prepare".equals(pending.type()) && targetAction.equals(pending.action())) {
            pendingFromShortcut = true;
            pendingShortcutSafety = resolution.safetyTier();
        }
        return true;
    }

    private void clearPendingShortcutRequest() {
        main.removeCallbacks(shortcutTimeoutTask);
        pendingShortcutRequest = null;
        pendingShortcutDeadlineMs = 0L;
    }

    private void onShortcutWaitTimeout() {
        if (pendingShortcutRequest == null) return;
        clearPendingShortcutRequest();
        if (visible && !linked) {
            showToast("连接手机超时，未执行快捷车控");
            vibrateFailure();
        }
    }

    private void selectAction(String action) {
        selectAction(action, false);
    }

    private void requestSwitchVehicle(String targetVehicleId, String targetName) {
        if (targetVehicleId == null || targetVehicleId.isEmpty() || isBusy() || !confirmTitle.isEmpty()) return;
        if (vehiclePickerOpen || settingsOpen) {
            vehiclePickerOpen = false;
            pickerOpenedFromSettings = false;
            pickerFocusId = "";
            settingsOpen = false;
            gestureSettingsOverride = false;
            renderScreens();
        }
        if (!linked || !handshakeComplete) {
            showToast("请先连接手机后切换车辆");
            vibrateFailure();
            return;
        }
        if (targetVehicleId.equals(vehicleId)) {
            showToast("当前已是「" + (targetName == null || targetName.isEmpty() ? vehicleName : targetName) + "」");
            return;
        }
        if (views != null) views.cancelActiveHold();
        switchingVehicleId = targetVehicleId;
        available.clear();
        renderGrid();
        vibrateShort();
        String label = (targetName == null || targetName.isEmpty()) ? "目标车辆" : targetName;
        showToast("正在切换至「" + label + "」…");
        sendRequest(WatchProtocol.SWITCH_VEHICLE_FEATURE, null, targetVehicleId, null);
        if (pending == null || !WatchProtocol.SWITCH_VEHICLE_FEATURE.equals(pending.type())) {
            switchingVehicleId = "";
        }
    }

    private static final String TIER3_CONFIRM_TOKEN = WatchProtocol.TIER3_CONFIRM_TOKEN;

    private void promptTier3SwitchConfirmation() {
        if (vehicleId.isEmpty() || isBusy()) return;
        clearToast();
        confirmAction = "lock";
        confirmToken = TIER3_CONFIRM_TOKEN;
        confirmIconAsset = "lock.png";
        confirmTitle = "确认官方App已切至「" + vehicleName + "」？";
        renderScreens();
    }

    private void selectAction(String action, boolean fromLongPress) {
        if (!switchingVehicleId.isEmpty()) {
            showToast("正在切换车辆，请稍候…");
            return;
        }
        if (isBusy() || !confirmTitle.isEmpty()) return;
        if (!linked) {
            showToast("请先连接手机");
            vibrateFailure();
            return;
        }
        if (WatchProtocol.GUARD_TIER3_CONFIRM.equals(vehicleGuard) && !vehicleId.isEmpty()) {
            promptTier3SwitchConfirmation();
            return;
        }
        if (controlPending) {
            showToast(controlNotice.isEmpty() ? "正在同步车况" : controlNotice);
            vibrateFailure();
            syncStatus();
            return;
        }
        if (!mapped.contains(action)) {
            showToast("请在手机核对" + brandName() + "小组件配置");
            vibrateFailure();
            return;
        }
        String slotHint = WatchProtocol.controlHint(controlStates, action);
        if (WatchProtocol.blocksControl(lynkControlLabels, controlStates, action)) {
            showToast(slotHint.isEmpty() ? WatchProtocol.LYNK_UNVERIFIED : slotHint);
            return;
        }
        if ("live".equals(mode) && !available.contains(action)) {
            String reason = blockedControls == null ? "" : blockedControls.optString(action);
            String explicitBlock = !reason.isEmpty() ? reason : controlNotice;
            if (!explicitBlock.isEmpty()) {
                showToast(explicitBlock);
                vibrateFailure();
                return;
            }
            if (action.startsWith("lynk_")
                    || (switchStateCheck && (WatchProtocol.needsDirection(action, controlDirectionsSupported, tapActions)
                    || ("lock".equals(action) && cachedVehicle)))) {
                String notice = (controlDirectionsSupported || "lock".equals(action))
                        ? "请刷新车况，核对按钮状态"
                        : "请更新手机端后使用此项车控";
                showToast(notice);
                vibrateFailure();
                return;
            }
        }
        clearToast();
        if (supportsRequest("prepare")) vibrateShort();
        sendRequest("prepare", action, null, controlDirections.get(action));
        if (pending != null && "prepare".equals(pending.type())) {
            pendingLongPress = fromLongPress;
        }
    }

    private void executeConfirmation() {
        executeConfirmation(confirmTitle, false);
    }

    private void executeConfirmation(String command, boolean skipPulse) {
        if (confirmToken.isEmpty()) return;
        if (TIER3_CONFIRM_TOKEN.equals(confirmToken)) {
            String targetVid = vehicleId;
            clearConfirmationState();
            if (!skipPulse) vibrateShort();
            renderScreens();
            if (!targetVid.isEmpty()) {
                showToast("正在确认切车…");
                sendRequest(WatchProtocol.CONFIRM_VEHICLE_SWITCH_FEATURE, null, targetVid, null);
            }
            return;
        }
        String action = confirmAction;
        String token = confirmToken;
        clearConfirmationState();
        if (!skipPulse) vibrateShort();
        showToast("demo".equals(mode) ? "正在执行演示…" : "正在发送「" + command + "」…");
        renderScreens();
        sendRequest("execute", action, token, null, command);
    }

    private void cancelConfirmation() {
        String token = confirmToken;
        clearConfirmationState();
        if (TIER3_CONFIRM_TOKEN.equals(token)) {
            renderScreens();
            return;
        }
        if (!token.isEmpty()) {
            showToast("已取消操作");
            if (visible && linked && client.isConnected() && supportsRequest("cancel")) {
                try {
                    String id = Long.toString(System.currentTimeMillis(), 36) + "_" + Long.toString(++sequence, 36);
                    String payload = WatchProtocol.buildRequest(id, "cancel", null, token, null, BuildConfig.VERSION_NAME).toString();
                    client.send(payload, () -> {}, () -> visible);
                } catch (JSONException ignored) {
                }
            }
        }
        renderScreens();
        schedulePoll();
    }

    private void clearConfirmationState() {
        main.removeCallbacks(confirmTimeoutTask);
        confirmAction = "";
        confirmToken = "";
        confirmTitle = "";
        confirmIconAsset = "";
    }

    private void disconnect(String message, String reason, PendingRequest request) {
        boolean hadPendingCancelAck = !pendingCancelAckId.isEmpty();
        clearPendingCancelAck();
        if (views != null) views.cancelActiveHold();
        recovery.statusReceived();
        boolean waitingForControl = pending != null && "execute".equals(pending.type());
        boolean controlInterrupted = !confirmTitle.isEmpty()
                || (request != null && ("prepare".equals(request.type()) || "execute".equals(request.type()) || "cancel".equals(request.type())));
        boolean replyError = "reply_error".equals(reason);
        if (!replyError) client.disconnect(null);
        recordEvent("disconnect", request, reason);
        clearPending();
        clearConfirmationState();
        assetCache.clearSessionQueues();
        handshakeComplete = false;
        features = null;
        compatibilityNotice = "";
        linked = false;
        phoneConfirmation = false;
        controlPending = false;
        cachedVehicle = false;
        lockUnlocked = false;
        blockedControls = new JSONObject();
        controlStates = null;
        statusOnly = true;
        switchStateCheck = true;
        controlDirectionsSupported = false;
        switchingVehicleId = "";
        vehiclePickerOpen = false;
        pickerOpenedFromSettings = false;
        pickerFocusId = "";
        controlDirections.clear();
        tapActions = Set.of();
        modeLabel = "demo".equals(mode) ? "演示离线" : "离线";
        available.clear();
        if (controlInterrupted && !waitingForControl) vibrateFailure();
        if (hadPendingCancelAck && visible) {
            vibrateFailure();
            showToast("取消未送达，请在手机核对");
            receiptShowing = true;
        } else if (waitingForControl) {
            showExecutionReceipt("unknown", replyError ? message : "", "");
        } else if ((vehicleReady || settingsOpen) && !receiptShowing && !reconnectScheduled && reconnectAttempt == 0) {
            showToast(message);
        }
        renderAll();
        if (replyError) schedulePoll();
        else scheduleReconnect();
    }

    private void receiveDial(JSONObject nextDial) {
        if (nextDial == null) return;
        dialConfig = nextDial;
        if (WatchProtocol.dialShowsSettings(nextDial)) {
            gestureSettingsOverride = false;
        } else if (!gestureSettingsOverride && settingsOpen && vehicleReady) {
            settingsOpen = false;
            renderScreens();
        }
        if ("off".equals(nextDial.optString("car"))) {
            assetCache.clearCachedCarImageForVehicle(brand, vehicleId);
            if (views != null) views.showCarBitmap(null);
        }
        if (views != null) {
            views.applyDial(dialConfig);
            renderGrid();
        }
    }

    private void applyVehicle(JSONObject vehicle, boolean cached) {
        boolean optionalStatusBrand = !"GALAXY".equals(brand) && !"GEELY".equals(brand);
        boolean twoWheel = "two_wheel".equals(vehicleType);
        WatchDashboardViews.VehicleDisplayResult result = views.applyVehicle(
                vehicle, cached, optionalStatusBrand, dialConfig, twoWheel);
        vehicleReady = result.vehicleReady();
        motionLabel = result.motionLabel();
        updatedLabel = result.updatedLabel();
        singleRangeSummary = result.singleRangeSummary();
    }

    private void continueAssetSync() {
        if (visible && linked && supportsRequest("control_icon") && assetCache.prepareNextControlIconSync()) {
            sendRequest("control_icon", null, null, null);
            return;
        }
        if (assetCache.hasRunnableCarImageSync()) {
            sendRequest("car_image", null, null, null);
        } else if (themeController.pendingTransfer() && supportsRequest(THEME_ASSET)) {
            sendRequest(THEME_ASSET, null, null, null);
        } else {
            schedulePoll();
        }
    }

    private void failAssetSync(String type) {
        failAssetSync(type, false);
    }

    private void failAssetSync(String type, boolean dropProgress) {
        clearPending();
        if ("car_image".equals(type)) assetCache.failCarImageSync(dropProgress);
        else if (THEME_ASSET.equals(type)) {
            themeController.failTransfer();
            reportThemeSoon();
            return;
        } else {
            assetCache.resetIconSync();
        }
        continueAssetSync();
    }

    private void retryThemeChunk() {
        clearPending();
        if (themeController.retryChunk()) syncStatus();
        else reportThemeSoon();
    }

    private void reportThemeSoon() {
        if (features != null && features.contains(WearThemeSync.FEATURE)) syncStatus();
        else continueAssetSync();
    }

    private boolean unsupportedBrandAction(String action) {
        return !WatchProtocol.isBrandActionSupported(brand, brandControls, action);
    }

    private boolean externalBrand() {
        return !List.of("GALAXY", "LYNKCO", "GEELY", "ZEEKR").contains(brand);
    }

    private static String normalizeBrand(String value) {
        return WatchProtocol.normalizeBrand(value);
    }

    private static String displayBrandName(String name) {
        return name.matches("[^\\p{C}]{1,24}") ? name : "车辆";
    }

    private String brandName() {
        return switch (brand) {
            case "LYNKCO" -> "领克";
            case "GEELY" -> "吉利汽车";
            case "ZEEKR" -> "极氪";
            case "GALAXY" -> "银河";
            default -> externalBrandName.isEmpty() ? "车辆" : externalBrandName;
        };
    }

    private void applyVehicleSwitchReset(String value, String name) {
        brand = normalizeBrand(value);
        externalBrandName = displayBrandName(name);
        clearConfirmationState();
        mapped = new ArrayList<>();
        available = new ArrayList<>();
        lockUnlocked = false;
        switchStateCheck = true;
        controlDirections = new LinkedHashMap<>();
        tapActions = Set.of();
        lynkControlLabels = null;
        controlStates = null;
        dialConfig = null;
        assetCache.resetForBrandSwitch();
        views.showCarBitmap(assetCache.loadCachedCarImage(brand, vehicleId));
        storedSnapshot = "";
        prefs.edit().putString(SNAPSHOT_KEY, "").apply();
        setParking(null);
        vehicleName = DEFAULT_VEHICLE_NAME;
        applyVehicle(null, true);
    }

    private void applyBrand(String value, String name) {
        String next = normalizeBrand(value);
        externalBrandName = displayBrandName(name);
        if (brand.equals(next)) return;
        applyVehicleSwitchReset(next, name);
    }

    private void loadSnapshot() {
        String raw = prefs.getString(SNAPSHOT_KEY, "");
        if (raw.isEmpty() || hasReply) return;
        try {
            JSONObject snapshot = new JSONObject(raw);
            ParkingDisplay parked = ParkingDisplay.from(snapshot, snapshot.optString("vehicleId", ""));
            if (snapshot.optLong("updatedAt") <= 0 && parked == null) return;
            setParking(parked);
            brand = normalizeBrand(snapshot.optString("brand"));
            vehicleId = snapshot.optString("vehicleId", "").trim();
            vehicleType = "two_wheel".equals(snapshot.optString("vehicleType")) ? "two_wheel" : "car";
            externalBrandName = displayBrandName(snapshot.optString("brandName"));
            dialConfig = snapshot.optJSONObject("dial");
            if ("LYNKCO".equals(brand)) {
                controlStates = snapshot.optJSONObject("controlStates");
                lynkControlLabels = controlStates == null ? null : snapshot.optJSONObject("controlLabels");
            } else {
                lynkControlLabels = snapshot.optJSONObject("controlLabels");
            }
            storedSnapshot = raw;
            String savedName = snapshot.optString("vehicleName").trim();
            if (!savedName.isEmpty()) vehicleName = savedName;
            lockUnlocked = WatchProtocol.isVehicleUnlocked(
                    snapshot.optString("lockState"), snapshot.optString("motion"));
            applyVehicle(snapshot, true);
            modeLabel = "离线缓存";
            mapped = WatchProtocol.knownActions(snapshot.optJSONArray("mapped"));
            int limit = WatchProtocol.homeActions(brand, dialConfig);
            if (mapped.size() > limit) {
                mapped = new ArrayList<>(mapped.subList(0, limit));
            }
        } catch (JSONException ignored) {
        }
    }

    private void loadEvents() {
        List<ConnectionEventLog.Entry> saved = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(prefs.getString(EVENTS_KEY, "[]"));
            for (int i = Math.max(0, array.length() - ConnectionEventLog.LIMIT); i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                saved.add(new ConnectionEventLog.Entry(item.getLong("ts"), item.getString("event"),
                        item.optString("id"), item.optString("type"), item.optString("detail")));
            }
        } catch (JSONException ignored) {
            saved.clear();
        }
        events.restore(saved);
    }

    private void recordEvent(String event, PendingRequest req, String detail) {
        events.append(new ConnectionEventLog.Entry(System.currentTimeMillis(), event,
                req == null ? "" : req.id(), req == null ? "" : req.type(), detail == null ? "" : detail));
        if (settingsOpen) views.renderDiagnostics(events.recent());
    }

    private void saveEvents(List<ConnectionEventLog.Entry> entries) {
        JSONArray array = new JSONArray();
        try {
            for (ConnectionEventLog.Entry entry : entries) {
                array.put(new JSONObject().put("ts", entry.ts()).put("event", entry.event())
                        .put("id", entry.id()).put("type", entry.type()).put("detail", entry.detail()));
            }
            prefs.edit().putString(EVENTS_KEY, array.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    private void showToast(String message) {
        if (!visible || message == null || message.isEmpty()) return;
        receiptShowing = false;
        main.removeCallbacks(toastTask);
        views.showToastView(message);
        main.postDelayed(toastTask, TOAST_DURATION_MS);
    }

    private void clearToast() {
        receiptShowing = false;
        main.removeCallbacks(toastTask);
        views.hideToastView();
    }

    private void showExecutionReceipt(String status, String message, String command) {
        String text = switch (status) {
            case "dispatched" -> WatchProtocol.dispatchedMessage(message, command);
            case "unknown" -> (message.isEmpty() ? "" : message + "，") + "结果待核对，请在" + brandName() + " App 查看";
            default -> message;
        };
        if (WatchProtocol.WAITING_UNLOCK_FEATURE.equals(status) && !text.isEmpty()) {
            text = text + "（按返回键可取消）";
        }
        showToast(text);
        receiptShowing = !text.isEmpty();
        if ("dispatched".equals(status) || WatchProtocol.WAITING_UNLOCK_FEATURE.equals(status)) vibrateShort();
        else vibrateFailure();
    }

    private String waitingUnlockToken = "";
    private long waitingUnlockQueueId = 0L;
    private String pendingCancelAckId = "";
    private final Runnable clearWaitingUnlockTask = () -> {
        waitingUnlockToken = "";
        waitingUnlockQueueId = 0L;
        updateBackInvokedCallback();
    };
    private final Runnable cancelAckTimeoutTask = () -> {
        if (pendingCancelAckId.isEmpty()) return;
        pendingCancelAckId = "";
        vibrateFailure();
        showToast("取消未送达，请在手机核对");
        receiptShowing = true;
    };

    private void clearPendingCancelAck() {
        main.removeCallbacks(cancelAckTimeoutTask);
        pendingCancelAckId = "";
    }

    private void handleCancelAckReply(JSONObject reply) {
        String id = reply.optString("id");
        if (pendingCancelAckId.isEmpty() || !pendingCancelAckId.equals(id)) return;
        clearPendingCancelAck();
        String status = reply.optString("status");
        String text = WatchProtocol.formatCancelAckToast(status, reply.optString("message"));
        if ("cancelled".equals(status)) {
            vibrateShort();
        } else {
            vibrateFailure();
        }
        showToast(text);
        receiptShowing = true;
        schedulePoll();
    }

    private void armWaitingUnlockCancel(String token, long remainingMs, long queueId) {
        main.removeCallbacks(clearWaitingUnlockTask);
        waitingUnlockToken = (token == null || token.length() != 36)
                ? WatchProtocol.LOCKED_QUEUE_CANCEL_TOKEN : token;
        waitingUnlockQueueId = Math.max(0L, queueId);
        main.postDelayed(clearWaitingUnlockTask, WatchProtocol.normalizeWaitingUnlockTtlMs(remainingMs));
        updateBackInvokedCallback();
    }

    private void clearWaitingUnlockCancel() {
        main.removeCallbacks(clearWaitingUnlockTask);
        waitingUnlockToken = "";
        waitingUnlockQueueId = 0L;
        updateBackInvokedCallback();
    }

    private void cancelWaitingUnlockQueue() {
        if (!pendingCancelAckId.isEmpty()) return;
        String token = waitingUnlockToken;
        clearWaitingUnlockCancel();
        if (token.isEmpty()) return;
        if (!visible || !linked || !client.isConnected() || !supportsRequest("cancel")) {
            vibrateFailure();
            showToast("取消未送达，请在手机核对");
            receiptShowing = true;
            return;
        }
        boolean expectsAck = supportsRequest(WatchProtocol.CANCEL_ACK_FEATURE);
        String id = Long.toString(System.currentTimeMillis(), 36) + "_" + Long.toString(++sequence, 36);
        try {
            String payload = WatchProtocol.buildCancelRequest(
                    id, token, expectsAck, BuildConfig.VERSION_NAME).toString();
            if (expectsAck) {
                pendingCancelAckId = id;
                showToast("正在取消…");
                receiptShowing = true;
                main.postDelayed(cancelAckTimeoutTask, WatchProtocol.CANCEL_ACK_TIMEOUT_MS);
                client.send(payload, () -> {}, () -> visible);
                return;
            }
            client.send(payload, () -> {}, () -> visible);
            vibrateShort();
            showToast("已发送取消请求，请在手机核对");
            receiptShowing = true;
        } catch (JSONException ignored) {
            clearPendingCancelAck();
            vibrateFailure();
            showToast("取消未送达，请在手机核对");
            receiptShowing = true;
        }
        schedulePoll();
    }

    private void vibrateShort() {
        if (!visible || !hapticsEnabled || vibrator == null || !vibrator.hasVibrator()) return;
        vibrator.vibrate(VibrationEffect.createOneShot(35, VibrationEffect.DEFAULT_AMPLITUDE));
    }

    private void vibrateCrown(boolean pageSwitched) {
        if (!visible || !hapticsEnabled || vibrator == null || !vibrator.hasVibrator()) return;
        if (Build.VERSION.SDK_INT >= 29) {
            vibrator.vibrate(VibrationEffect.createPredefined(
                    pageSwitched ? VibrationEffect.EFFECT_CLICK : VibrationEffect.EFFECT_TICK));
        } else {
            vibrator.vibrate(VibrationEffect.createOneShot(pageSwitched ? 28 : 14, pageSwitched ? 180 : 90));
        }
    }

    private void vibrateFailure() {
        if (!visible || !hapticsEnabled || vibrator == null || !vibrator.hasVibrator()) return;
        main.removeCallbacks(secondPulseTask);
        vibrateShort();
        main.postDelayed(secondPulseTask, FAILURE_PULSE_GAP_MS);
    }

    private void renderAll() {
        renderScreens();
        renderMeta();
        renderGrid();
        views.renderDiagnostics(events.recent());
    }

    private void renderScreens() {
        if (vehiclePickerOpen && !dashboardHost.canSwitchVehicles()) {
            vehiclePickerOpen = false;
            pickerOpenedFromSettings = false;
            pickerFocusId = "";
        }
        views.renderScreens(brand, new WatchDashboardViews.ScreenState(
                visible, vehiclePickerOpen, pickerFocusId, settingsOpen, vehicleReady, vehicleReceived,
                vehicleWaitExpired, linked, canOpenPhoneSetup(), brandName(),
                compatibilityNotice, connectionError, confirmTitle,
                WatchProtocol.resolveConfirmHint(confirmTitle, confirmToken),
                confirmAction, confirmIconAsset,
                themeController.currentVariant()), events.recent(), this::clearToast);
    }

    private void renderMeta() {
        boolean nonStatusPending = pending != null && !"hello".equals(pending.type())
                && !"status".equals(pending.type()) && !"car_image".equals(pending.type())
                && !"control_icon".equals(pending.type());
        views.renderMeta(new WatchDashboardViews.MetaState(
                vehicleName, updatedLabel, linked, recovery.syncing(), phoneConfirmation,
                controlPending, nonStatusPending, modeLabel, motionLabel, singleRangeSummary,
                themeController.isDay()));
    }

    private void renderGrid() {
        views.renderGrid(new WatchDashboardViews.GridState(
                brand, brandName(), externalBrand(), brandControls, linked, canOpenPhoneSetup(), phoneConfirmation,
                controlPending, lockUnlocked, compatibilityNotice, mapped, available,
                controlDirections, lynkControlLabels, controlStates,
                WatchProtocol.isLongPressTrigger(triggerMode), controlNotice, blockedControls));
    }
}
