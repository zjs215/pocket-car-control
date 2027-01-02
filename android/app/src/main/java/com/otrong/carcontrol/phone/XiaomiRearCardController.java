package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Xiaomi 17 Pro / 18 Pro zero-notification rear-screen car control coordinator.
 *
 * <p>Drives both zero-notification rear-screen carriers while retiring the legacy ongoing shade
 * notification ({@code 70588} is automatically cancelled on startup/upgrade):
 * <ul>
 *   <li>{@link XiaomiRearEnhancementPolicy.CarrierMode#SYSTEM_APP_CARD}: serves telemetry, dual-lens
 *       EV/Fuel neon ring bitmaps, vehicle showcase bitmaps, 4 pure-icon / micro-label quick slots,
 *       multi-vehicle switching, and rear-camera face-recognition state to Xiaomi's native
 *       {@code com.xiaomi.subscreencenter} MAML card engine through {@link XiaomiRearContentProvider};</li>
 *   <li>{@link XiaomiRearEnhancementPolicy.CarrierMode#WINDOW_OVERLAY}: renders and updates our
 *       pre-parked Shizuku rear-display {@link XiaomiRearHostActivity} with wake-direct or bottom
 *       swipe-up capsule presentation and inline face-recognition modal overlay.</li>
 * </ul>
 */
final class XiaomiRearCardController {

    static final int NOTIFICATION_ID = 70588;
    static final String CHANNEL_ID = "xiaomi_rear_cockpit_card_v2";
    static final String LEGACY_CHANNEL_ID = "xiaomi_rear_cockpit_card";

    private record SlotViewIds(
            int wrapId,
            int bgIdleId,
            int bgActiveId,
            int bgWarnId,
            int bgDimId,
            int dotActiveId,
            int dotWarnId,
            int iconId) {}

    private static final SlotViewIds[] SLOT_VIEW_IDS = {
            new SlotViewIds(
                    R.id.xiaomi_rear_slot0_wrap,
                    R.id.xiaomi_rear_slot0_bg_idle,
                    R.id.xiaomi_rear_slot0_bg_active,
                    R.id.xiaomi_rear_slot0_bg_warn,
                    R.id.xiaomi_rear_slot0_bg_dim,
                    R.id.xiaomi_rear_slot0_dot_active,
                    R.id.xiaomi_rear_slot0_dot_warn,
                    R.id.xiaomi_rear_slot0_icon),
            new SlotViewIds(
                    R.id.xiaomi_rear_slot1_wrap,
                    R.id.xiaomi_rear_slot1_bg_idle,
                    R.id.xiaomi_rear_slot1_bg_active,
                    R.id.xiaomi_rear_slot1_bg_warn,
                    R.id.xiaomi_rear_slot1_bg_dim,
                    R.id.xiaomi_rear_slot1_dot_active,
                    R.id.xiaomi_rear_slot1_dot_warn,
                    R.id.xiaomi_rear_slot1_icon),
            new SlotViewIds(
                    R.id.xiaomi_rear_slot2_wrap,
                    R.id.xiaomi_rear_slot2_bg_idle,
                    R.id.xiaomi_rear_slot2_bg_active,
                    R.id.xiaomi_rear_slot2_bg_warn,
                    R.id.xiaomi_rear_slot2_bg_dim,
                    R.id.xiaomi_rear_slot2_dot_active,
                    R.id.xiaomi_rear_slot2_dot_warn,
                    R.id.xiaomi_rear_slot2_icon),
            new SlotViewIds(
                    R.id.xiaomi_rear_slot3_wrap,
                    R.id.xiaomi_rear_slot3_bg_idle,
                    R.id.xiaomi_rear_slot3_bg_active,
                    R.id.xiaomi_rear_slot3_bg_warn,
                    R.id.xiaomi_rear_slot3_bg_dim,
                    R.id.xiaomi_rear_slot3_dot_active,
                    R.id.xiaomi_rear_slot3_dot_warn,
                    R.id.xiaomi_rear_slot3_icon)
    };

    private final GarageApp app;
    private final Handler main;
    private final SharedPreferences rearPrefs;
    private final XiaomiRearDisplayHelper displayHelper;
    private final XiaomiRearFaceAuthCoordinator faceAuthCoordinator;
    private final XiaomiRearWeatherRepository weatherRepository;
    private final XiaomiRearScreenModel.DoubleTapGate doubleTapGate = new XiaomiRearScreenModel.DoubleTapGate();
    private final XiaomiRearScreenModel.InlineVehiclePickerGate inlinePickerGate =
            new XiaomiRearScreenModel.InlineVehiclePickerGate();
    private final XiaomiRearScreenModel.TwinSwitchConfirmGate twinConfirmGate =
            new XiaomiRearScreenModel.TwinSwitchConfirmGate();
    private long lastRearVehicleSwitchElapsedMs = -1L;

    private static final long MAML_COLD_MAIN_SNAPSHOT_TIMEOUT_MS = 450L;

    private XiaomiRearScreenModel.CardSnapshotKey lastPushedMamlKey;
    private XiaomiRearScreenModel.CardSnapshotKey lastPostedKey;
    private volatile XiaomiRearContentProvider.MamlSnapshot publishedMamlSnapshot;
    private String lastDirectOverlaySignature = "";
    private boolean lastDirectOverlayRearInteractive;
    private boolean lastDirectOverlayDeviceLocked;
    private boolean notificationPosted;
    private boolean userSwipedShadeDismissed;
    private String dismissedForVehicleScope = "";
    private String transientFeedback = "";
    private String lastObservedEnvReadinessSignature = "";
    private String lastObservedDisplayMetricsSignature = "";
    private int nativeEnvCarouselStep;

    private String cachedThumbKey = "";
    private Bitmap cachedThumbBitmap;
    private int cachedDominantColor = 0xFF0D6EFD;
    private XiaomiRearScreenModel.BackgroundStyle cachedBgStyle;
    private int cachedBgSeedColor;
    private Bitmap cachedBgBitmap;

    private String cachedLensRingBitmapKey = "";
    private Bitmap cachedLensRingScreenOnBitmap;
    private Bitmap cachedLensRingAodBitmap;

    private String cachedMamlBgPngKey = "";
    private byte[] cachedMamlBgPng;
    private String cachedMamlRingsPngKey = "";
    private byte[] cachedMamlRingsPng;
    private byte[] cachedMamlAodRingsPng;
    private String cachedMamlCarPngKey = "";
    private byte[] cachedMamlCarPng;
    private String cachedMamlSlotIconsPngKey = "";
    private byte[][] cachedMamlSlotIconPngs = new byte[XiaomiRearScreenModel.MAX_QUICK_SLOTS][];

    private String cachedIconsScope = "";
    private final Map<String, String> cachedOfficialIconHashes = new LinkedHashMap<>();
    private final Map<String, Bitmap> cachedNightOfficialIconBitmaps = new LinkedHashMap<>();

    private List<PhoneCockpitCard.TileModel> lastResolvedSlots = List.of();
    private XiaomiRearOverlayController directOverlayController;
    private XiaomiRearEnhancementPolicy.ExecutionStage activeFeedbackStage =
            XiaomiRearEnhancementPolicy.ExecutionStage.IDLE;
    private String lastObservedTelemetryTimestamp = "";
    private boolean lastRearInteractiveObserved;
    private boolean unlockReceiverRegistered;
    private boolean notificationWithdrawnCleanly;

    private final BroadcastReceiver unlockAndScreenStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String act = intent.getAction();
            if (Intent.ACTION_USER_PRESENT.equals(act)) {
                faceAuthCoordinator.cancelActiveAuth(true);
                if (directOverlayController != null) {
                    directOverlayController.onDeviceUnlocked();
                }
                if (isEnabled()) {
                    syncNow(false);
                }
            } else if (Intent.ACTION_SCREEN_OFF.equals(act)) {
                if (!displayHelper.isRearDisplayInteractive()) {
                    faceAuthCoordinator.cancelActiveAuth(true);
                    if (directOverlayController != null) {
                        lastDirectOverlaySignature = "";
                        directOverlayController.onRearDisplayTurnedOff();
                    }
                }
            } else if (Intent.ACTION_DATE_CHANGED.equals(act)
                    || Intent.ACTION_TIME_CHANGED.equals(act)
                    || Intent.ACTION_TIMEZONE_CHANGED.equals(act)) {
                app.changed();
            }
        }
    };

    XiaomiRearOverlayController peekOverlayController() {
        return directOverlayController;
    }

    private long lastUnexpectedReparkAttemptElapsedMs = -1L;

    private void handleUnexpectedOverlayHostDetached() {
        if (!isEnabled() || isDeviceCurrentlyLocked()) return;
        if (!effectiveCarrierMode().usesDirectRearOverlay()) return;
        long now = SystemClock.elapsedRealtime();
        if (lastUnexpectedReparkAttemptElapsedMs > 0L
                && now - lastUnexpectedReparkAttemptElapsedMs < 5_000L) {
            return;
        }
        lastUnexpectedReparkAttemptElapsedMs = now;
        lastDirectOverlaySignature = "";
        syncNow(false);
    }

    private XiaomiRearOverlayController overlayController() {
        if (directOverlayController == null) {
            directOverlayController = new XiaomiRearOverlayController(
                    app,
                    this::triggerRearSlot,
                    this::triggerRearRefresh,
                    () -> syncNow(true),
                    this::handleUnexpectedOverlayHostDetached,
                    () -> triggerRearSwitchVehicle(false),
                    this::executeRearVehicleSwitch,
                    this::cancelRearFaceAuth,
                    this::retryRearFaceAuth,
                    this::triggerWeatherRefreshNow);
        }
        return directOverlayController;
    }

    private final Runnable clearDoubleTapRunnable = () -> {
        doubleTapGate.clear();
        syncNow(true);
    };

    private final Runnable clearInlinePickerRunnable = () -> {
        inlinePickerGate.clear();
        syncNow(true);
    };

    private final Runnable clearTwinConfirmRunnable = () -> {
        twinConfirmGate.clear();
        syncNow(true);
    };

    private final Runnable clearFeedbackRunnable = () -> {
        transientFeedback = "";
        activeFeedbackStage = XiaomiRearEnhancementPolicy.ExecutionStage.IDLE;
        syncNow(false);
    };

    XiaomiRearCardController(GarageApp app, Handler main) {
        this.app = app;
        this.main = main;
        this.rearPrefs = app.getSharedPreferences(XiaomiRearScreenModel.PREFS_NAME, Context.MODE_PRIVATE);
        this.faceAuthCoordinator = new XiaomiRearFaceAuthCoordinator(app, () -> {
            XiaomiRearContentProvider.notifyMamlChanged(app, XiaomiRearContentProvider.TARGET_FACE);
            if (isEnabled() && (effectiveCarrierMode().usesDirectRearOverlay()
                    || effectiveCarrierMode().requiresOngoingNotification())) {
                syncNow(true);
            }
        }, this::recordFaceAuthAudit);
        this.weatherRepository = new XiaomiRearWeatherRepository(app, this.rearPrefs, main, () -> {
            app.changed();
        });
        this.displayHelper = new XiaomiRearDisplayHelper(app, main, () -> {
            boolean nowInteractive = displayHelper().isRearDisplayInteractive();
            boolean freshlyWoke = nowInteractive && !lastRearInteractiveObserved;
            if (!nowInteractive) {
                lastRearInteractiveObserved = false;
                faceAuthCoordinator.cancelActiveAuth(true);
                if (directOverlayController != null) {
                    directOverlayController.onRearDisplayTurnedOff();
                }
            } else {
                lastRearInteractiveObserved = true;
            }
            if (!isEnabled()) return;
            String metricsSig = displayHelper().displayMetricsSignature();
            boolean metricsChanged = !lastObservedDisplayMetricsSignature.isEmpty()
                    && !metricsSig.equals(lastObservedDisplayMetricsSignature);
            lastObservedDisplayMetricsSignature = metricsSig;
            if (nowInteractive) {
                if (freshlyWoke) {
                    nativeEnvCarouselStep++;
                }
                weatherRepository.triggerImmediateRefreshIfEnabled();
            }
            if (metricsChanged || nowInteractive) {
                syncNow(metricsChanged);
            }
        });
        this.lastObservedDisplayMetricsSignature = this.displayHelper.displayMetricsSignature();
        if (this.displayHelper.isRearScreenSupportedDevice()) {
            XiaomiRearScreenModel.migrateLegacyPreviewPrefIfNeeded(this.rearPrefs, true);
            preserveExistingActiveNativeCardOnUpgradeIfNeeded();
            if (!effectiveCarrierMode().requiresOngoingNotification()) {
                withdrawNotificationOnly();
            } else {
                ensureNotificationChannel(app);
            }
            this.displayHelper.startListening();
            registerUnlockReceiverIfNeeded();
        } else {
            withdrawNotification();
        }
    }

    private void preserveExistingActiveNativeCardOnUpgradeIfNeeded() {
        if (rearPrefs.getBoolean(XiaomiRearScreenModel.KEY_ENABLED, false)
                && !rearPrefs.contains(XiaomiRearEnhancementPolicy.KEY_CARRIER_MODE)
                && !XiaomiRearAppCardInstaller.hasRegisteredSystemCard(rearPrefs)) {
            XiaomiRearEnhancementPolicy.saveCarrierMode(
                    rearPrefs, XiaomiRearEnhancementPolicy.CarrierMode.NATIVE_CARD);
        }
    }

    static String resolveActiveChannelId(Context context) {
        if (context == null) return CHANNEL_ID;
        try {
            NotificationManager nm = context.getSystemService(NotificationManager.class);
            if (nm == null) return CHANNEL_ID;
            if (nm.getNotificationChannel(CHANNEL_ID) != null) {
                return CHANNEL_ID;
            }
            if (nm.getNotificationChannel(LEGACY_CHANNEL_ID) != null) {
                return LEGACY_CHANNEL_ID;
            }
        } catch (RuntimeException ignored) {
        }
        return CHANNEL_ID;
    }

    static String ensureNotificationChannel(Context context) {
        if (context == null) return CHANNEL_ID;
        try {
            NotificationManager nm = context.getSystemService(NotificationManager.class);
            if (nm == null) return CHANNEL_ID;
            String targetId = resolveActiveChannelId(context);
            NotificationChannel existing = nm.getNotificationChannel(targetId);
            int importance = existing != null
                    ? existing.getImportance()
                    : NotificationManager.IMPORTANCE_DEFAULT;
            if (importance == NotificationManager.IMPORTANCE_NONE) {
                importance = NotificationManager.IMPORTANCE_DEFAULT;
            }
            NotificationChannel channel = new NotificationChannel(
                    targetId,
                    "小米背屏常驻车控卡",
                    importance);
            channel.setDescription("投递小米 17 / 18 Pro 系列背屏实时车况与快捷车控卡片（无声无震动）");
            channel.setSound(null, null);
            channel.enableVibration(false);
            channel.enableLights(false);
            channel.setShowBadge(false);
            channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(channel);
            return targetId;
        } catch (RuntimeException ignored) {
            return CHANNEL_ID;
        }
    }

    XiaomiRearDisplayHelper displayHelper() {
        return displayHelper;
    }

    SharedPreferences prefs() {
        return rearPrefs;
    }

    XiaomiRearFaceAuthCoordinator.FaceUiSnapshot currentFaceUiSnapshot() {
        return faceAuthCoordinator.currentUiSnapshot();
    }

    void cancelRearFaceAuth() {
        faceAuthCoordinator.cancelActiveAuth(true);
    }

    void retryRearFaceAuth() {
        faceAuthCoordinator.retryPendingAuth();
    }

    void startFaceAuthSelfTest(Consumer<String> toast) {
        faceAuthCoordinator.startSelfTest(toast);
    }

    boolean hasRegisteredSystemAppCard() {
        return XiaomiRearAppCardInstaller.hasRegisteredSystemCard(rearPrefs);
    }

    boolean needsSystemAppCardTemplateRefresh() {
        return XiaomiRearAppCardInstaller.needsSystemCardTemplateRefresh(rearPrefs);
    }

    String systemAppCardButtonLabel() {
        return XiaomiRearAppCardInstaller.formatInstallButtonLabel(rearPrefs);
    }

    boolean launchSystemAppCardInstaller(Context uiContext, Consumer<String> toast) {
        if (!isEnabled() && isRearScreenSupported()) {
            XiaomiRearScreenModel.saveEnabled(rearPrefs, true);
            displayHelper.startListening();
            registerUnlockReceiverIfNeeded();
            app.updateWidgetListening();
        }
        if (currentEnhancementOptions().carrierMode()
                != XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD) {
            XiaomiRearEnhancementPolicy.saveCarrierMode(
                    rearPrefs, XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD);
            withdrawNotificationOnly();
            if (directOverlayController != null) {
                directOverlayController.detachWindow();
            }
        }
        boolean ok = XiaomiRearAppCardInstaller.launchSystemCardRegistration(
                uiContext == null ? app : uiContext, rearPrefs, toast);
        if (ok) {
            syncNow(true);
            app.changed();
        }
        return ok;
    }

    String currentVehicleScope() {
        String brandId = app.brand == null ? "GALAXY" : app.brand.id;
        String vehId = app.activeVehicleId();
        return (vehId == null || vehId.isBlank()) ? brandId : (brandId + "#" + vehId);
    }

    boolean isRearScreenSupported() {
        return displayHelper.isRearScreenSupportedDevice();
    }

    XiaomiRearScreenModel.Config currentConfig() {
        return XiaomiRearScreenModel.loadConfig(rearPrefs, currentVehicleScope(), isRearScreenSupported());
    }

    boolean isEnabled() {
        return isRearScreenSupported() && rearPrefs.getBoolean(XiaomiRearScreenModel.KEY_ENABLED, false);
    }

    int switchableVehicleCount() {
        return XiaomiRearScreenModel.countSwitchableVehicles(
                app.boundVehicles(), app.activeVehicleId());
    }

    boolean hasMultipleSwitchableVehicles() {
        return switchableVehicleCount() >= 2;
    }

    List<XiaomiRearScreenModel.RearSwitchableVehicle> currentSwitchableVehicles(
            VehicleIdentityAnchor.Evaluation activeEval,
            VehicleStatus activeReading) {
        List<VehicleProfile> bound = app.boundVehicles();
        if (bound == null || bound.size() < 2) {
            return Collections.emptyList();
        }
        VehicleProfileStore store = app.vehicleProfiles();
        return XiaomiRearScreenModel.resolveSwitchableVehicles(
                bound,
                app.activeVehicleId(),
                app.vehicleName(),
                activeReading,
                activeEval,
                id -> store == null ? VehicleStatus.EMPTY : store.readCachedVehicleStatus(id),
                app::describeVehicleProtection);
    }

    boolean isActive() {
        return isEnabled()
                && ((app.widgets != null && app.widgets.primary() != null)
                        || hasMultipleSwitchableVehicles());
    }

    boolean isShadeDismissedWhileEnabled() {
        return isEnabled()
                && effectiveCarrierMode().requiresOngoingNotification()
                && userSwipedShadeDismissed
                && currentVehicleScope().equals(dismissedForVehicleScope);
    }

    boolean isNotificationCurrentlyActive() {
        try {
            NotificationManager nm = app.getSystemService(NotificationManager.class);
            if (nm == null) return notificationPosted;
            StatusBarNotification[] active = nm.getActiveNotifications();
            if (active != null) {
                for (StatusBarNotification sbn : active) {
                    if (sbn != null && sbn.getId() == NOTIFICATION_ID) {
                        return true;
                    }
                }
                return false;
            }
        } catch (RuntimeException ignored) {
        }
        return notificationPosted;
    }

    boolean shouldShowStageThirdPage() {
        boolean supported = isRearScreenSupported();
        if (!supported) return false;
        XiaomiRearScreenModel.Config cfg = currentConfig();
        return XiaomiRearScreenModel.shouldShowStageThirdPage(supported, cfg.previewPageEnabled());
    }

    boolean shouldShowStudioRearScope() {
        return XiaomiRearScreenModel.shouldShowStudioRearScope(isRearScreenSupported());
    }

    boolean shouldShowDiscoveryBanner(boolean currentlyViewingRearStagePage) {
        return XiaomiRearScreenModel.shouldShowRearDiscoveryBanner(
                isRearScreenSupported(),
                isEnabled(),
                XiaomiRearScreenModel.isRearDiscoveryBannerDismissed(rearPrefs),
                currentlyViewingRearStagePage);
    }

    void dismissDiscoveryBanner() {
        XiaomiRearScreenModel.dismissRearDiscoveryBanner(rearPrefs);
    }

    void ensurePreviewPageEnabled() {
        if (isRearScreenSupported() && !currentConfig().previewPageEnabled()) {
            XiaomiRearScreenModel.savePreviewPageEnabled(rearPrefs, true);
        }
    }

    String settingsSummarySubtitle() {
        return XiaomiRearScreenModel.formatSettingsRearScreenSubtitle(
                isEnabled(),
                currentEnhancementOptions().carrierMode(),
                hasRegisteredSystemAppCard());
    }

    void setEnabled(boolean enabled) {
        boolean effective = enabled && isRearScreenSupported();
        XiaomiRearScreenModel.saveEnabled(rearPrefs, effective);
        userSwipedShadeDismissed = false;
        doubleTapGate.clear();
        inlinePickerGate.clear();
        twinConfirmGate.clear();
        transientFeedback = "";
        if (effective) {
            if (effectiveCarrierMode().requiresOngoingNotification()) {
                ensureNotificationChannel(app);
            }
            displayHelper.startListening();
            registerUnlockReceiverIfNeeded();
            app.updateWidgetListening();
            lastPostedKey = null;
            notificationPosted = false;
            invalidatePublishedSnapshots();
            syncNow(true);
        } else {
            faceAuthCoordinator.clearPassAndCancelActive();
            withdrawNotification();
            XiaomiRearContentProvider.notifyMamlChanged(app, XiaomiRearContentProvider.TARGET_ALL);
        }
        app.changed();
    }

    void forceRepostNow() {
        userSwipedShadeDismissed = false;
        dismissedForVehicleScope = "";
        lastPostedKey = null;
        notificationPosted = false;
        invalidatePublishedSnapshots();
        try {
            NotificationManager nm = app.getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.cancel(NOTIFICATION_ID);
            }
        } catch (RuntimeException ignored) {
        }
        syncNow(true);
    }

    void refreshMamlCardNow() {
        invalidatePublishedSnapshots();
        if (!effectiveCarrierMode().requiresOngoingNotification()) {
            withdrawNotificationOnly();
        }
        syncNow(true);
    }

    void onHostResumed(Runnable onUiRefresh) {
        if (!shouldShowStudioRearScope() && !isEnabled()) return;
        weatherRepository.triggerImmediateRefreshIfEnabled();
        displayHelper.refreshFocusPermissionAsync(true, () -> {
            XiaomiRearDisplayHelper.EnvironmentHealth env = displayHelper.inspectEnvironment();
            String sig = env.notificationsAllowed()
                    + ":" + env.channelReady()
                    + ":" + env.focusAllowed()
                    + ":" + env.subScreenNotificationEnabled();
            boolean envChanged = !lastObservedEnvReadinessSignature.isEmpty()
                    && !sig.equals(lastObservedEnvReadinessSignature);
            lastObservedEnvReadinessSignature = sig;

            if (isEnabled() && !isShadeDismissedWhileEnabled()) {
                if (directOverlayController != null) {
                    directOverlayController.resetPlacementFailureState();
                }
                if (effectiveCarrierMode().requiresOngoingNotification()) {
                    boolean activeNow = isNotificationCurrentlyActive();
                    if (envChanged || !activeNow) {
                        forceRepostNow();
                    }
                } else {
                    syncNow(true);
                }
            }
            if (onUiRefresh != null) {
                onUiRefresh.run();
            }
        });
    }

    void setPreviewPageEnabled(boolean previewEnabled) {
        XiaomiRearScreenModel.savePreviewPageEnabled(rearPrefs, previewEnabled);
        if (previewEnabled) {
            displayHelper.startListening();
        }
        app.changed();
    }

    XiaomiRearEnvironmentModel.EnvironmentOptions currentEnvironmentOptions() {
        return XiaomiRearEnvironmentModel.loadOptions(rearPrefs);
    }

    XiaomiRearEnvironmentModel.EnvironmentDisplaySpec currentEnvironmentDisplaySpec(
            PhoneCockpitCard.Model cockpitModel) {
        return weatherRepository.currentDisplaySpec(currentEnvironmentOptions(), cockpitModel);
    }

    XiaomiRearEnvironmentModel.EnvironmentDisplaySpec previewEnvironmentDisplaySpec(
            XiaomiRearEnvironmentModel.RearEnvInfoMode draftMode,
            boolean draftShowLunar,
            PhoneCockpitCard.Model cockpitModel) {
        return weatherRepository.currentDisplaySpec(
                new XiaomiRearEnvironmentModel.EnvironmentOptions(draftMode, draftShowLunar),
                cockpitModel);
    }

    XiaomiRearEnvironmentModel.WeatherHealthDiagnosis currentWeatherHealthDiagnosis(
            XiaomiRearEnvironmentModel.RearEnvInfoMode mode) {
        return weatherRepository.currentHealthDiagnosis(mode);
    }

    boolean hasWeatherLocationPermission() {
        return weatherRepository.hasCoarseOrFineLocationPermission();
    }

    void triggerWeatherRefreshNow() {
        weatherRepository.triggerImmediateRefreshIfEnabled();
    }

    void cycleRearEnvCarousel() {
        nativeEnvCarouselStep++;
        lastPostedKey = null;
        syncNow(true);
    }

    void setEnvInfoMode(XiaomiRearEnvironmentModel.RearEnvInfoMode mode) {
        XiaomiRearEnvironmentModel.RearEnvInfoMode safe = mode == null
                ? XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEATHER : mode;
        XiaomiRearEnvironmentModel.saveEnvInfoMode(rearPrefs, safe);
        if (safe.includesWeather()) {
            weatherRepository.triggerImmediateRefreshIfEnabled();
        }
        invalidatePublishedSnapshots();
        lastPostedKey = null;
        syncNow(true);
        app.changed();
    }

    void setEnvShowLunar(boolean showLunar) {
        XiaomiRearEnvironmentModel.saveShowLunar(rearPrefs, showLunar);
        invalidatePublishedSnapshots();
        lastPostedKey = null;
        syncNow(true);
        app.changed();
    }

    void saveEnvironmentSettings(
            XiaomiRearEnvironmentModel.RearEnvInfoMode mode,
            boolean showLunar) {
        XiaomiRearEnvironmentModel.RearEnvInfoMode safe = mode == null
                ? XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEATHER : mode;
        XiaomiRearEnvironmentModel.saveEnvInfoMode(rearPrefs, safe);
        XiaomiRearEnvironmentModel.saveShowLunar(rearPrefs, showLunar);
        if (safe.includesWeather()) {
            weatherRepository.triggerImmediateRefreshIfEnabled();
        }
    }

    XiaomiRearEnhancementPolicy.EnhancementOptions currentEnhancementOptions() {
        return XiaomiRearEnhancementPolicy.loadOptions(rearPrefs);
    }

    XiaomiRearEnhancementPolicy.CarrierMode effectiveCarrierMode() {
        XiaomiRearEnhancementPolicy.CarrierMode requested = currentEnhancementOptions().carrierMode();
        boolean shizukuReady = XiaomiRearOverlayController.isShizukuReadyForRearHost();
        boolean hostFailed = directOverlayController != null
                && directOverlayController.isDirectHostFailedForCurrentWake();
        return XiaomiRearEnhancementPolicy.resolveEffectiveCarrierMode(
                requested, shizukuReady, hostFailed, hasRegisteredSystemAppCard());
    }

    boolean isDirectOverlayFallbackActive() {
        XiaomiRearEnhancementPolicy.CarrierMode requested = currentEnhancementOptions().carrierMode();
        boolean shizukuReady = XiaomiRearOverlayController.isShizukuReadyForRearHost();
        boolean hostFailed = directOverlayController != null
                && directOverlayController.isDirectHostFailedForCurrentWake();
        return XiaomiRearEnhancementPolicy.isDirectOverlayFallbackActive(requested, shizukuReady, hostFailed);
    }

    void setCarrierMode(XiaomiRearEnhancementPolicy.CarrierMode mode) {
        XiaomiRearEnhancementPolicy.CarrierMode safe = mode == null
                ? XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD : mode;
        XiaomiRearEnhancementPolicy.saveCarrierMode(rearPrefs, safe);
        userSwipedShadeDismissed = false;
        doubleTapGate.clear();
        faceAuthCoordinator.cancelActiveAuth(true);
        if (directOverlayController != null) {
            directOverlayController.resetPlacementFailureState();
        }
        if (safe.usesDirectRearOverlay() && XiaomiRearOverlayController.isShizukuReadyForRearHost()) {
            XiaomiRearOverlayController.tryAutoGrantOwnOverlayOpsViaShizuku(app);
            withdrawNotificationOnly();
        } else {
            if (directOverlayController != null) {
                directOverlayController.detachWindow();
            }
            if (!safe.requiresOngoingNotification()) {
                withdrawNotificationOnly();
            } else {
                ensureNotificationChannel(app);
            }
            lastPostedKey = null;
            notificationPosted = false;
        }
        invalidatePublishedSnapshots();
        syncNow(true);
        app.changed();
    }

    private void registerUnlockReceiverIfNeeded() {
        if (unlockReceiverRegistered) return;
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_USER_PRESENT);
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_DATE_CHANGED);
            filter.addAction(Intent.ACTION_TIME_CHANGED);
            filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(unlockAndScreenStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                app.registerReceiver(unlockAndScreenStateReceiver, filter);
            }
            unlockReceiverRegistered = true;
        } catch (RuntimeException ignored) {
        }
    }

    boolean isDeviceCurrentlyLocked() {
        KeyguardManager km = app.getSystemService(KeyguardManager.class);
        return km != null && (km.isKeyguardLocked() || km.isDeviceLocked());
    }

    void setWakePresentation(XiaomiRearEnhancementPolicy.WakePresentation mode) {
        XiaomiRearEnhancementPolicy.WakePresentation safe = mode == null
                ? XiaomiRearEnhancementPolicy.WakePresentation.EXPANDED : mode;
        XiaomiRearEnhancementPolicy.saveWakePresentation(rearPrefs, safe);
        if (directOverlayController != null) {
            directOverlayController.setWakePresentation(safe);
        }
        syncNow(true);
        app.changed();
    }

    void setConfirmMode(XiaomiRearEnhancementPolicy.ConfirmMode mode) {
        XiaomiRearEnhancementPolicy.ConfirmMode safe = mode == null
                ? XiaomiRearEnhancementPolicy.ConfirmMode.ALL_DOUBLE_TAP : mode;
        XiaomiRearEnhancementPolicy.saveConfirmMode(rearPrefs, safe);
        doubleTapGate.clear();
        syncNow(true);
    }

    void setFaceAuthScene(XiaomiRearEnhancementPolicy.RearFaceAuthScene scene) {
        XiaomiRearEnhancementPolicy.RearFaceAuthScene safe = scene == null
                ? XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY : scene;
        XiaomiRearEnhancementPolicy.saveFaceAuthScene(rearPrefs, safe);
        if (safe == XiaomiRearEnhancementPolicy.RearFaceAuthScene.OFF) {
            faceAuthCoordinator.clearPassAndCancelActive();
        } else if (safe == XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY
                && !isDeviceCurrentlyLocked()) {
            faceAuthCoordinator.cancelActiveAuth(true);
        }
        syncNow(true);
    }

    void setLockAuthMode(XiaomiRearEnhancementPolicy.RearLockAuthMode mode) {
        XiaomiRearEnhancementPolicy.RearLockAuthMode safe = mode == null
                ? XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE : mode;
        XiaomiRearEnhancementPolicy.saveLockAuthMode(rearPrefs, safe);
        if (safe == XiaomiRearEnhancementPolicy.RearLockAuthMode.DIRECT_NO_FACE) {
            faceAuthCoordinator.clearPassAndCancelActive();
        }
        syncNow(true);
    }

    void setShowButtonLabels(boolean showLabels) {
        XiaomiRearEnhancementPolicy.saveShowButtonLabels(rearPrefs, showLabels);
        syncNow(true);
    }

    void setAutoHealDismissed(boolean autoHeal) {
        XiaomiRearEnhancementPolicy.saveAutoHealDismissed(rearPrefs, autoHeal);
        syncNow(true);
    }

    void setQuietShadeNotice(boolean quietShade) {
        XiaomiRearEnhancementPolicy.saveQuietShadeNotice(rearPrefs, quietShade);
        lastPostedKey = null;
        syncNow(true);
    }

    void setAutoCollapseAfterVerified(boolean autoCollapse) {
        XiaomiRearEnhancementPolicy.saveAutoCollapseAfterVerified(rearPrefs, autoCollapse);
        if (!autoCollapse && directOverlayController != null) {
            directOverlayController.cancelPendingAutoCollapse();
        }
        syncNow(true);
    }

    void onExecutionObservationOutcome(
            XiaomiRearEnhancementPolicy.ExecutionStage stage,
            String actionLabel,
            String detail) {
        main.post(() -> {
            if (!isEnabled()) return;
            String msg = XiaomiRearEnhancementPolicy.formatCompactObservationOutcome(stage, actionLabel, detail);
            if (!msg.isEmpty()) {
                showStageFeedback(stage, msg);
            }
            XiaomiRearEnhancementPolicy.EnhancementOptions enh = currentEnhancementOptions();
            boolean currentlyCollapsed = directOverlayController != null
                    && directOverlayController.isCurrentlyCollapsed();
            if (directOverlayController != null
                    && XiaomiRearEnhancementPolicy.shouldScheduleAutoCollapseAfterVerified(
                            effectiveCarrierMode(),
                            enh.wakePresentation(),
                            enh.autoCollapseAfterVerified(),
                            stage,
                            currentlyCollapsed)) {
                directOverlayController.scheduleAutoCollapseAfterVerified(
                        XiaomiRearEnhancementPolicy.AUTO_COLLAPSE_AFTER_VERIFIED_DELAY_MS);
            }
        });
    }

    void setDoubleTapConfirm(boolean doubleTap) {
        XiaomiRearEnhancementPolicy.saveConfirmMode(
                rearPrefs,
                doubleTap
                        ? XiaomiRearEnhancementPolicy.ConfirmMode.ALL_DOUBLE_TAP
                        : XiaomiRearEnhancementPolicy.ConfirmMode.SINGLE_TAP);
        doubleTapGate.clear();
        syncNow(true);
    }

    void setAllowWhileLocked(boolean allowLocked) {
        XiaomiRearScreenModel.saveAllowWhileLocked(rearPrefs, allowLocked);
        if (!allowLocked) {
            XiaomiRearEnhancementPolicy.RearFaceAuthScene scene =
                    currentEnhancementOptions().faceAuthScene();
            if (scene != XiaomiRearEnhancementPolicy.RearFaceAuthScene.ALWAYS
                    || isDeviceCurrentlyLocked()) {
                faceAuthCoordinator.clearPassAndCancelActive();
            }
        }
        syncNow(true);
    }

    void setBackgroundStyle(XiaomiRearScreenModel.BackgroundStyle style) {
        XiaomiRearScreenModel.saveBackgroundStyle(rearPrefs, style);
        syncNow(true);
    }

    void setShowButtonBackground(boolean showButtonBackground) {
        XiaomiRearScreenModel.saveShowButtonBackground(rearPrefs, showButtonBackground);
        syncNow(true);
    }

    void setLensRingMode(XiaomiRearScreenModel.LensRingMode mode) {
        XiaomiRearScreenModel.saveLensRingMode(rearPrefs, mode);
        syncNow(true);
    }

    void setLensRingScale(XiaomiRearScreenModel.LensRingScale scale) {
        XiaomiRearScreenModel.saveLensRingScale(rearPrefs, scale);
        syncNow(true);
    }

    void setLensRingOffset(XiaomiRearScreenModel.LensRingOffset offset) {
        XiaomiRearScreenModel.saveLensRingOffset(rearPrefs, offset);
        syncNow(true);
    }

    XiaomiRearScreenModel.RearDeviceLensProfile detectedHardwareLensProfile() {
        return displayHelper.detectedHardwareLensProfile();
    }

    XiaomiRearScreenModel.LensProfileOverride lensProfileOverride() {
        return XiaomiRearScreenModel.loadLensProfileOverride(rearPrefs);
    }

    void setLensProfileOverride(XiaomiRearScreenModel.LensProfileOverride override) {
        XiaomiRearScreenModel.saveLensProfileOverride(rearPrefs, override);
        invalidatePublishedSnapshots();
        syncNow(true);
    }

    XiaomiRearScreenModel.LensFineTune lensFineTune() {
        return XiaomiRearScreenModel.loadLensFineTune(rearPrefs);
    }

    void setLensFineTune(XiaomiRearScreenModel.LensFineTune fineTune) {
        XiaomiRearScreenModel.saveLensFineTune(rearPrefs, fineTune);
        invalidatePublishedSnapshots();
        syncNow(true);
    }

    void resetLensCalibrationToHardwareDefault() {
        XiaomiRearScreenModel.saveLensProfileOverride(rearPrefs, XiaomiRearScreenModel.LensProfileOverride.AUTO);
        XiaomiRearScreenModel.saveLensFineTune(rearPrefs, XiaomiRearScreenModel.LensFineTune.ZERO);
        XiaomiRearScreenModel.saveLensRingScale(rearPrefs, XiaomiRearScreenModel.LensRingScale.STANDARD);
        XiaomiRearScreenModel.saveLensRingOffset(rearPrefs, XiaomiRearScreenModel.LensRingOffset.CENTER);
        invalidatePublishedSnapshots();
        syncNow(true);
    }

    void setPreferredSlots(List<CarAction> slots) {
        setPreferredSlotOptions(XiaomiRearScreenModel.RearSlotOption.fromActions(slots));
    }

    void setPreferredSlotOptions(List<XiaomiRearScreenModel.RearSlotOption> slotOptions) {
        XiaomiRearScreenModel.savePreferredSlotOptions(rearPrefs, currentVehicleScope(), slotOptions);
        doubleTapGate.clear();
        syncNow(true);
    }

    void applyStudioBatchSettings(
            boolean enabled,
            boolean previewPageEnabled,
            XiaomiRearEnhancementPolicy.CarrierMode carrierMode,
            XiaomiRearEnhancementPolicy.WakePresentation wakePresentation,
            XiaomiRearEnhancementPolicy.ConfirmMode confirmMode,
            XiaomiRearEnhancementPolicy.RearLockAuthMode lockAuthMode,
            boolean allowWhileLocked,
            XiaomiRearScreenModel.BackgroundStyle backgroundStyle,
            boolean showButtonBackground,
            boolean showButtonLabels,
            boolean quietShadeNotice,
            boolean autoCollapseAfterVerified,
            XiaomiRearScreenModel.LensRingMode lensRingMode,
            XiaomiRearScreenModel.LensRingScale lensRingScale,
            XiaomiRearScreenModel.LensRingOffset lensRingOffset,
            List<XiaomiRearScreenModel.RearSlotOption> preferredSlotOptions) {
        XiaomiRearEnhancementPolicy.RearFaceAuthScene inferredScene =
                lockAuthMode == XiaomiRearEnhancementPolicy.RearLockAuthMode.DIRECT_NO_FACE
                        ? XiaomiRearEnhancementPolicy.RearFaceAuthScene.OFF
                        : XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY;
        applyStudioBatchSettings(
                enabled,
                previewPageEnabled,
                carrierMode,
                wakePresentation,
                confirmMode,
                inferredScene,
                lockAuthMode,
                allowWhileLocked,
                backgroundStyle,
                showButtonBackground,
                showButtonLabels,
                quietShadeNotice,
                autoCollapseAfterVerified,
                lensRingMode,
                lensRingScale,
                lensRingOffset,
                preferredSlotOptions);
    }

    void applyStudioBatchSettings(
            boolean enabled,
            boolean previewPageEnabled,
            XiaomiRearEnhancementPolicy.CarrierMode carrierMode,
            XiaomiRearEnhancementPolicy.WakePresentation wakePresentation,
            XiaomiRearEnhancementPolicy.ConfirmMode confirmMode,
            XiaomiRearEnhancementPolicy.RearFaceAuthScene faceAuthScene,
            XiaomiRearEnhancementPolicy.RearLockAuthMode lockAuthMode,
            boolean allowWhileLocked,
            XiaomiRearScreenModel.BackgroundStyle backgroundStyle,
            boolean showButtonBackground,
            boolean showButtonLabels,
            boolean quietShadeNotice,
            boolean autoCollapseAfterVerified,
            XiaomiRearScreenModel.LensRingMode lensRingMode,
            XiaomiRearScreenModel.LensRingScale lensRingScale,
            XiaomiRearScreenModel.LensRingOffset lensRingOffset,
            List<XiaomiRearScreenModel.RearSlotOption> preferredSlotOptions) {
        boolean effectiveEnabled = enabled && isRearScreenSupported();
        XiaomiRearEnhancementPolicy.CarrierMode safeCarrier = carrierMode == null
                ? XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD : carrierMode;
        XiaomiRearEnhancementPolicy.WakePresentation safeWake = wakePresentation == null
                ? XiaomiRearEnhancementPolicy.WakePresentation.EXPANDED : wakePresentation;
        XiaomiRearEnhancementPolicy.ConfirmMode safeConfirm = confirmMode == null
                ? XiaomiRearEnhancementPolicy.ConfirmMode.ALL_DOUBLE_TAP : confirmMode;
        XiaomiRearEnhancementPolicy.RearFaceAuthScene safeFaceScene = faceAuthScene == null
                ? XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY : faceAuthScene;
        XiaomiRearEnhancementPolicy.RearLockAuthMode safeLockAuth = (lockAuthMode == null
                ? XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE : lockAuthMode)
                .normalizedActiveScope();

        XiaomiRearScreenModel.savePreviewPageEnabled(rearPrefs, previewPageEnabled);
        XiaomiRearEnhancementPolicy.saveWakePresentation(rearPrefs, safeWake);
        XiaomiRearEnhancementPolicy.saveCarrierMode(rearPrefs, safeCarrier);
        XiaomiRearEnhancementPolicy.saveConfirmMode(rearPrefs, safeConfirm);
        XiaomiRearEnhancementPolicy.saveLockAuthMode(rearPrefs, safeLockAuth);
        XiaomiRearEnhancementPolicy.saveFaceAuthScene(rearPrefs, safeFaceScene);
        XiaomiRearScreenModel.saveAllowWhileLocked(rearPrefs, allowWhileLocked);
        XiaomiRearScreenModel.saveBackgroundStyle(rearPrefs, backgroundStyle);
        XiaomiRearScreenModel.saveShowButtonBackground(rearPrefs, showButtonBackground);
        XiaomiRearEnhancementPolicy.saveShowButtonLabels(rearPrefs, showButtonLabels);
        XiaomiRearEnhancementPolicy.saveQuietShadeNotice(rearPrefs, quietShadeNotice);
        XiaomiRearEnhancementPolicy.saveAutoCollapseAfterVerified(rearPrefs, autoCollapseAfterVerified);
        XiaomiRearScreenModel.saveLensRingMode(rearPrefs, lensRingMode);
        XiaomiRearScreenModel.saveLensRingScale(rearPrefs, lensRingScale);
        XiaomiRearScreenModel.saveLensRingOffset(rearPrefs, lensRingOffset);
        XiaomiRearScreenModel.savePreferredSlotOptions(rearPrefs, currentVehicleScope(), preferredSlotOptions);
        XiaomiRearScreenModel.saveEnabled(rearPrefs, effectiveEnabled);

        userSwipedShadeDismissed = false;
        doubleTapGate.clear();
        inlinePickerGate.clear();
        twinConfirmGate.clear();
        faceAuthCoordinator.cancelActiveAuth(true);
        transientFeedback = "";
        if (directOverlayController != null) {
            directOverlayController.cancelPendingAutoCollapse();
            directOverlayController.closeVehiclePickerDrawer();
            directOverlayController.resetPlacementFailureState();
            directOverlayController.setWakePresentation(safeWake);
        }

        if (effectiveEnabled) {
            if (safeCarrier.requiresOngoingNotification()) {
                ensureNotificationChannel(app);
            } else {
                withdrawNotificationOnly();
            }
            displayHelper.startListening();
            registerUnlockReceiverIfNeeded();
            app.updateWidgetListening();
            if (safeCarrier.usesDirectRearOverlay() && XiaomiRearOverlayController.isShizukuReadyForRearHost()) {
                XiaomiRearOverlayController.tryAutoGrantOwnOverlayOpsViaShizuku(app);
                withdrawNotificationOnly();
            } else {
                if (directOverlayController != null) {
                    directOverlayController.detachWindow();
                }
                lastPostedKey = null;
                notificationPosted = false;
            }
            invalidatePublishedSnapshots();
            syncNow(true);
        } else {
            if (previewPageEnabled) {
                displayHelper.startListening();
            }
            withdrawNotification();
            XiaomiRearContentProvider.notifyMamlChanged(app, XiaomiRearContentProvider.TARGET_ALL);
        }
        app.changed();
    }

    void onAppStateChanged() {
        if (!isEnabled()) {
            withdrawNotification();
            return;
        }
        syncNow(false);
    }

    Bitmap currentPreviewCarBitmap(WearDialConfig.CarMode carMode) {
        return resolveScaledSoftwareCarThumbnail(carMode);
    }

    int currentPreviewAccentColor(WearDialConfig.CarMode carMode) {
        resolveScaledSoftwareCarThumbnail(carMode);
        return cachedDominantColor;
    }

    Map<String, Bitmap> currentPreviewOfficialControlIcons() {
        Map<CarAction, BrandAdapter.Control> controls = app.widgets == null ? Map.of() : app.widgets.resolve();
        boolean busy = app.actions != null && app.actions.controlPause() != ActionRouter.ControlPause.NONE;
        return resolveNightAdaptedOfficialControlIcons(controls, busy);
    }

    XiaomiRearScreenModel.LensRingsSpec currentLensRingsSpec(
            PhoneCockpitCard.Model cockpitModel,
            XiaomiRearScreenModel.LensRingMode mode) {
        VehicleIdentityAnchor.Evaluation antiCrossover = app.evaluateActiveAntiCrossover();
        VehicleStatus status = app.cockpitEffectiveReading(antiCrossover);
        VehicleType vt = app.brand == null ? VehicleType.CAR : app.brand.vehicleType();
        return XiaomiRearScreenModel.resolveLensRings(mode, vt, status, cockpitModel);
    }

    XiaomiRearScreenModel.LensGeometry currentLensGeometry(
            XiaomiRearScreenModel.LensRingScale scale,
            XiaomiRearScreenModel.LensRingOffset offset) {
        return displayHelper.resolveHardwareLensGeometry(
                scale,
                offset,
                XiaomiRearScreenModel.loadLensProfileOverride(rearPrefs),
                XiaomiRearScreenModel.loadLensFineTune(rearPrefs));
    }

    void handleMamlProviderAction(String op, int slotIndex) {
        if (op == null || op.isEmpty()) return;
        if ("aod_enter".equals(op)) {
            faceAuthCoordinator.cancelActiveAuth(true);
            return;
        }
        recordRearTapIngress("SYSTEM_APP_CARD", op, slotIndex);
        if ("face_cancel".equals(op)) {
            cancelRearFaceAuth();
            return;
        }
        if ("face_retry".equals(op)) {
            retryRearFaceAuth();
            return;
        }
        if (!isEnabled() && isRearScreenSupported()) {
            // User added the card directly in HyperOS rear-screen manager; auto-enable sync seamlessly
            XiaomiRearScreenModel.saveEnabled(rearPrefs, true);
            displayHelper.startListening();
            registerUnlockReceiverIfNeeded();
            app.updateWidgetListening();
        } else if (!isEnabled()) {
            recordRearTapIntercept("slot#" + slotIndex, "blocked", "背屏功能未开启或当前机型不支持", true);
        }
        if (!isEnabled()) return;
        switch (op) {
            case "refresh" -> triggerRearRefresh();
            case "switch_vehicle" -> triggerRearSwitchVehicle(true);
            case "cycle_env" -> cycleRearEnvCarousel();
            case "slot" -> {
                if (slotIndex >= 0 && slotIndex < XiaomiRearScreenModel.MAX_QUICK_SLOTS) {
                    triggerRearSlot(slotIndex);
                }
            }
            default -> {
            }
        }
    }

    void handleBroadcastIntent(Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (action == null) return;
        if (XiaomiRearActionReceiver.ACTION_DISMISSED.equals(action)) {
            notificationPosted = false;
            lastPostedKey = null;
            userSwipedShadeDismissed = true;
            dismissedForVehicleScope = currentVehicleScope();
            app.changed();
            return;
        }
        recordRearTapIngress("NATIVE_CARD", action, -1);
        if (!isEnabled()) {
            recordRearTapIntercept("native_broadcast", "blocked", "背屏开关已关闭，忽略原生通知卡点击", true);
            return;
        }
        if (XiaomiRearActionReceiver.ACTION_REFRESH.equals(action)) {
            triggerRearRefresh();
            return;
        }
        if (XiaomiRearActionReceiver.ACTION_SWITCH_VEHICLE.equals(action)) {
            triggerRearSwitchVehicle(true);
            return;
        }
        if (XiaomiRearActionReceiver.ACTION_CYCLE_ENV.equals(action)) {
            cycleRearEnvCarousel();
            return;
        }
        int slotIdx = switch (action) {
            case XiaomiRearActionReceiver.ACTION_SLOT_0 -> 0;
            case XiaomiRearActionReceiver.ACTION_SLOT_1 -> 1;
            case XiaomiRearActionReceiver.ACTION_SLOT_2 -> 2;
            case XiaomiRearActionReceiver.ACTION_SLOT_3 -> 3;
            default -> -1;
        };
        if (slotIdx >= 0) {
            triggerRearSlot(slotIdx);
        }
    }

    void triggerRearSwitchVehicle(boolean cardSurface) {
        doubleTapGate.clear();
        twinConfirmGate.clear();
        faceAuthCoordinator.cancelActiveAuth(true);
        main.removeCallbacks(clearDoubleTapRunnable);
        main.removeCallbacks(clearTwinConfirmRunnable);
        if (directOverlayController != null) {
            directOverlayController.cancelPendingAutoCollapse();
        }

        String scope = currentVehicleScope();
        long nowElapsed = SystemClock.elapsedRealtime();
        if (cardSurface && inlinePickerGate.isActive(scope, nowElapsed)) {
            inlinePickerGate.clear();
            main.removeCallbacks(clearInlinePickerRunnable);
            syncNow(true);
            return;
        }

        VehicleIdentityAnchor.Evaluation antiCrossover = app.evaluateActiveAntiCrossover();
        VehicleStatus reading = app.cockpitEffectiveReading(antiCrossover);
        List<XiaomiRearScreenModel.RearSwitchableVehicle> switchable =
                currentSwitchableVehicles(antiCrossover, reading);
        if (switchable.size() < 2) {
            showTransientFeedback("当前车库仅 1 辆可见座驾");
            return;
        }

        if (switchable.size() == 2) {
            XiaomiRearScreenModel.RearSwitchableVehicle nextTarget =
                    XiaomiRearScreenModel.resolveNextDirectSwitchTarget(switchable);
            if (nextTarget != null) {
                executeRearVehicleSwitch(nextTarget.vehicleId());
            }
            return;
        }

        if (!cardSurface) {
            overlayController().toggleVehiclePickerDrawer();
            return;
        }

        List<XiaomiRearScreenModel.NativePickerSlot> pickerSlots =
                XiaomiRearScreenModel.selectNativePickerCandidates(switchable);
        inlinePickerGate.open(scope, pickerSlots, nowElapsed);
        main.removeCallbacks(clearInlinePickerRunnable);
        main.postDelayed(
                clearInlinePickerRunnable,
                XiaomiRearScreenModel.INLINE_PICKER_WINDOW_MS + 60L);
        syncNow(true);
    }

    void executeRearVehicleSwitch(String targetVehicleId) {
        doubleTapGate.clear();
        twinConfirmGate.clear();
        inlinePickerGate.clear();
        faceAuthCoordinator.clearPassAndCancelActive();
        main.removeCallbacks(clearDoubleTapRunnable);
        main.removeCallbacks(clearTwinConfirmRunnable);
        main.removeCallbacks(clearInlinePickerRunnable);
        if (directOverlayController != null) {
            directOverlayController.cancelPendingAutoCollapse();
            directOverlayController.closeVehiclePickerDrawer();
        }
        if (targetVehicleId == null || targetVehicleId.trim().isEmpty()) {
            return;
        }
        String cleanTarget = targetVehicleId.trim();
        if (cleanTarget.equals(app.activeVehicleId())) {
            syncNow(true);
            return;
        }
        VehicleProfileStore.SwitchVehicleResult switched = app.switchToVehicle(cleanTarget);
        if (switched == null || switched.targetVehicle() == null) {
            showTransientFeedback("未找到该座驾，请在车库核对");
            return;
        }
        lastRearVehicleSwitchElapsedMs = SystemClock.elapsedRealtime();
        userSwipedShadeDismissed = false;
        dismissedForVehicleScope = "";
        String fullName = switched.targetVehicle().displayName();
        String shortName = WearVehicleSwitchProtocol.truncateWireName(fullName);
        app.appendEvent("背屏切换座驾", "已从背屏切换至「" + fullName + "」", false);

        VehicleIdentityAnchor.Evaluation postEval = app.evaluateActiveAntiCrossover();
        if (postEval.verdict() == VehicleIdentityAnchor.VerdictKind.REQUIRE_SWITCH_CONFIRMATION) {
            showStageFeedback(
                    XiaomiRearEnhancementPolicy.ExecutionStage.NEED_FLIP_UNLOCK,
                    "⇄ 已切至「" + shortName + "」· 双击按键确认");
        } else if (app.brand != null && !app.brand.readOnly() && !app.isArmed()) {
            showStageFeedback(
                    XiaomiRearEnhancementPolicy.ExecutionStage.IDLE,
                    "⇄ 已切至「" + shortName + "」· 未开启车控");
        } else {
            showStageFeedback(
                    XiaomiRearEnhancementPolicy.ExecutionStage.VERIFIED,
                    "⇄ 已切至「" + shortName + "」");
        }
    }

    private void recordRearTapIngress(String surface, String rawOp, int slotIndex) {
        String cleanOp = rawOp == null ? "" : rawOp;
        int lastDot = cleanOp.lastIndexOf('.');
        if (lastDot >= 0 && lastDot + 1 < cleanOp.length()) {
            cleanOp = cleanOp.substring(lastDot + 1);
        }
        String slotPart = slotIndex >= 0 ? ("#slot" + slotIndex) : "";
        android.util.Log.i("XiaomiRearCard", "tap_in surface=" + surface + " op=" + cleanOp + slotPart);
    }

    private void recordRearTapIntercept(String actionKey, String state, String reason, boolean warning) {
        String modeId = effectiveCarrierMode().id;
        String detail = "[" + modeId + "] " + (reason == null ? "" : reason);
        if (app.actions != null) {
            app.actions.recordRearScreenDiagnosticHistory(actionKey, state, detail);
        }
        app.appendEvent("背屏点击拦截", actionKey + " · " + detail, warning);
    }

    private void recordFaceAuthAudit(String stage, String detail) {
        String modeId = effectiveCarrierMode().id;
        String cleanDetail = "[" + modeId + "] " + (detail == null ? "" : detail);
        if ("face_failed".equals(stage) || "face_cancelled".equals(stage)) {
            if (app.actions != null) {
                app.actions.recordRearScreenDiagnosticHistory(stage, "blocked", cleanDetail);
            }
            app.appendEvent("背屏刷脸拦截", stage + " · " + cleanDetail, "face_failed".equals(stage));
        } else if ("face_passed".equals(stage)) {
            app.appendEvent("背屏刷脸通过", cleanDetail, false);
        }
    }

    private void triggerRearRefresh() {
        app.updateWidgetListening();
        doubleTapGate.clear();
        twinConfirmGate.clear();
        inlinePickerGate.clear();
        faceAuthCoordinator.cancelActiveAuth(true);
        main.removeCallbacks(clearDoubleTapRunnable);
        main.removeCallbacks(clearTwinConfirmRunnable);
        main.removeCallbacks(clearInlinePickerRunnable);
        if (app.widgets == null || app.widgets.primary() == null) {
            recordRearTapIntercept("refresh", "blocked", "未绑定官方小组件", true);
            showTransientFeedback("请先在主屏绑定官方小组件");
            return;
        }
        if (app.brand != null && app.brand.readOnly()) {
            recordRearTapIntercept("refresh", "blocked", "只读车况卡片不支持主动刷新", false);
            showTransientFeedback("当前品牌为只读车况卡片");
            return;
        }
        showTransientFeedback("正在请求刷新车况…");
        app.actions.refresh((state, note) -> {
            if ("refreshed".equals(state)) {
                showTransientFeedback(
                        WidgetReadBackJudge.PENDING_CONFIRM_PROMPT.equals(note)
                                ? WidgetReadBackJudge.PENDING_CONFIRM_PROMPT
                                : "车况已刷新");
            } else if (note != null && !note.trim().isEmpty()) {
                showTransientFeedback(note.trim());
            } else {
                showTransientFeedback("已触发刷新，请核对车况");
            }
        });
    }

    private void ensureResolvedSlotsFresh() {
        if (!this.lastResolvedSlots.isEmpty()) return;
        PhoneCockpitCard.Model model = compileCurrentCockpitModel();
        if (model == null) return;
        this.lastResolvedSlots = XiaomiRearScreenModel.resolveDisplaySlotOptions(
                app.brand,
                model,
                currentConfig().preferredSlotOptions(),
                hasMultipleSwitchableVehicles());
    }

    private void triggerRearSlot(int slotIndex) {
        app.updateWidgetListening();
        if (effectiveCarrierMode().usesDirectRearOverlay()) {
            recordRearTapIngress("WINDOW_OVERLAY", "slot", slotIndex);
        }
        long entryElapsed = SystemClock.elapsedRealtime();
        if (!effectiveCarrierMode().usesDirectRearOverlay()) {
            List<XiaomiRearScreenModel.NativePickerSlot> pickerSlots =
                    inlinePickerGate.activeSlots(currentVehicleScope(), entryElapsed);
            if (pickerSlots != null) {
                inlinePickerGate.clear();
                main.removeCallbacks(clearInlinePickerRunnable);
                if (slotIndex >= 0 && slotIndex < pickerSlots.size()) {
                    XiaomiRearScreenModel.NativePickerSlot picked = pickerSlots.get(slotIndex);
                    if (picked == null || picked.cancelSlot()) {
                        showTransientFeedback("已取消切换座驾");
                        return;
                    }
                    XiaomiRearScreenModel.RearSwitchableVehicle targetVeh = picked.vehicle();
                    if (targetVeh != null) {
                        if (targetVeh.active()) {
                            showTransientFeedback("当前已是「" + targetVeh.displayName() + "」");
                        } else {
                            executeRearVehicleSwitch(targetVeh.vehicleId());
                        }
                        return;
                    }
                }
                syncNow(true);
                return;
            }
        }

        ensureResolvedSlotsFresh();
        List<PhoneCockpitCard.TileModel> preResolved = this.lastResolvedSlots;
        if (preResolved != null
                && slotIndex >= 0
                && slotIndex < preResolved.size()
                && XiaomiRearScreenModel.isRefreshTile(preResolved.get(slotIndex))) {
            triggerRearRefresh();
            return;
        }
        if (preResolved != null
                && slotIndex >= 0
                && slotIndex < preResolved.size()
                && XiaomiRearScreenModel.isSwitchVehicleTile(preResolved.get(slotIndex))) {
            triggerRearSwitchVehicle(!effectiveCarrierMode().usesDirectRearOverlay());
            return;
        }
        if (XiaomiRearScreenModel.isWithinPostSwitchControlGuard(
                lastRearVehicleSwitchElapsedMs, entryElapsed)) {
            recordRearTapIntercept("slot#" + slotIndex, "blocked", "切车保护窗口内拦截", false);
            showTransientFeedback("座驾刚切换 · 请核对按键再点");
            return;
        }
        if (app.widgets == null || app.widgets.primary() == null || app.brand == null || app.brand.readOnly()) {
            recordRearTapIntercept("slot#" + slotIndex, "blocked", "未绑定可控车辆小组件", true);
            showTransientFeedback("当前未绑定可控车辆小组件");
            return;
        }
        if (!app.isArmed()) {
            recordRearTapIntercept("slot#" + slotIndex, "blocked", "未开启允许车控授权", true);
            showTransientFeedback("请翻转主屏开启「允许车控」");
            return;
        }
        VehicleIdentityAnchor.Evaluation antiCrossover = app.evaluateActiveAntiCrossover();
        if (!antiCrossover.allowRemoteControl()) {
            if (antiCrossover.verdict() == VehicleIdentityAnchor.VerdictKind.REQUIRE_SWITCH_CONFIRMATION) {
                XiaomiRearScreenModel.Config lockCfg = currentConfig();
                if (isDeviceCurrentlyLocked() && !lockCfg.allowWhileLocked()) {
                    recordRearTapIntercept("slot#" + slotIndex, "blocked", "锁屏保护: 同品牌切车确认需开启锁屏直控", true);
                    showStageFeedback(
                            XiaomiRearEnhancementPolicy.ExecutionStage.NEED_FLIP_UNLOCK,
                            "锁屏保护·请开启锁屏直控或翻转确认");
                    return;
                }
                XiaomiRearScreenModel.TapOutcome confirmTap =
                        twinConfirmGate.onConfirmTapped(currentVehicleScope(), entryElapsed);
                if (confirmTap == XiaomiRearScreenModel.TapOutcome.ARMED_WAIT_SECOND_TAP) {
                    main.removeCallbacks(clearTwinConfirmRunnable);
                    main.postDelayed(clearTwinConfirmRunnable, XiaomiRearScreenModel.DOUBLE_TAP_WINDOW_MS + 60L);
                    String appName = app.brand.appName == null ? "官方App" : app.brand.appName;
                    recordRearTapIntercept("slot#" + slotIndex, "confirm_wait", "同品牌切车首击待二次确认", false);
                    showTransientFeedback("确认" + appName + "已切至本车？再点一次确认");
                    return;
                }
                main.removeCallbacks(clearTwinConfirmRunnable);
                app.confirmTwinSwitchForActiveVehicle();
                String activeTitle = WearVehicleSwitchProtocol.truncateWireName(app.vehicleName());
                app.appendEvent("背屏确认同品牌切车", "已在背屏确认官方 App 切换至当前座驾", false);
                showStageFeedback(
                        XiaomiRearEnhancementPolicy.ExecutionStage.VERIFIED,
                        "✓ 已确认「" + activeTitle + "」，请点击控车");
                return;
            }
            recordRearTapIntercept("slot#" + slotIndex, "blocked", "异车防串车保护拦截", true);
            showTransientFeedback("异车防串车保护中 · 请在官方App切回本车");
            return;
        }

        XiaomiRearScreenModel.Config cfg = currentConfig();
        XiaomiRearEnhancementPolicy.EnhancementOptions enhOpts = currentEnhancementOptions();
        boolean deviceLocked = isDeviceCurrentlyLocked();
        if (deviceLocked && !cfg.allowWhileLocked()) {
            recordRearTapIntercept("slot#" + slotIndex, "blocked", "锁屏保护: 未开启锁屏直接控车", true);
            showStageFeedback(
                    XiaomiRearEnhancementPolicy.ExecutionStage.NEED_FLIP_UNLOCK,
                    "锁屏保护 · 请开启「锁屏直接控车」");
            return;
        }

        List<PhoneCockpitCard.TileModel> slots = this.lastResolvedSlots;
        if (slotIndex < 0 || slotIndex >= slots.size()) {
            recordRearTapIntercept("slot#" + slotIndex, "blocked", "槽位未映射车控功能", false);
            showTransientFeedback("该槽位暂未映射车控功能");
            return;
        }
        PhoneCockpitCard.TileModel tile = slots.get(slotIndex);
        if (tile == null || tile.slotAction() == null) {
            recordRearTapIntercept("slot#" + slotIndex, "blocked", "槽位动作为空", false);
            return;
        }

        Map<CarAction, BrandAdapter.Control> live = app.widgets.resolve();
        BrandAdapter.Control selected = live.get(tile.slotAction());
        boolean stateCheck = app.actions.confirmations.switchStateCheckEnabled();
        boolean usable = selected != null && selected.target() != null
                && (selected.ready() || (!stateCheck && GarageApp.isDirectionUnknownBlock(selected)));
        if (!usable) {
            boolean dirUnknown = GarageApp.isDirectionUnknownBlock(selected)
                    || (tile.blockedReason() != null && tile.blockedReason().contains("开关状态确认"));
            String reason = ControlPolicy.resolveRearBlockedFeedback(
                    tile.blockedReason(), dirUnknown, stateCheck);
            recordRearTapIntercept(tile.slotAction().id, "blocked", "槽位暂不可用: " + reason, true);
            showTransientFeedback(reason);
            return;
        }

        BrandConfig brand = app.brand;
        ControlDirection targetDir = selected.target().direction();
        String scope = currentVehicleScope();
        long nowElapsed = SystemClock.elapsedRealtime();

        boolean needsFaceNow = XiaomiRearEnhancementPolicy.requiresRearFaceAuth(
                deviceLocked,
                cfg.allowWhileLocked(),
                enhOpts.faceAuthScene(),
                enhOpts.lockAuthMode(),
                brand,
                tile.slotAction(),
                targetDir) && !faceAuthCoordinator.isPassValid(scope, nowElapsed);

        if (needsFaceNow) {
            doubleTapGate.clear();
            main.removeCallbacks(clearDoubleTapRunnable);
            app.actions.prewarmJumpForRearTap(tile.slotAction(), targetDir);
            faceAuthCoordinator.requestSlotFaceAuth(
                    slotIndex,
                    tile.label(),
                    scope,
                    () -> dispatchVerifiedRearControl(
                            brand, tile, selected, targetDir, cfg.allowWhileLocked(), deviceLocked, true));
            return;
        }

        boolean requireDoubleTap = XiaomiRearEnhancementPolicy.requiresDoubleTapForAction(
                enhOpts.confirmMode(), brand, tile.slotAction(), targetDir);
        XiaomiRearScreenModel.TapOutcome tapOutcome = doubleTapGate.onSlotTapped(
                tile.slotAction(), scope, requireDoubleTap, nowElapsed);
        if (tapOutcome == XiaomiRearScreenModel.TapOutcome.ARMED_WAIT_SECOND_TAP) {
            app.actions.prewarmJumpForRearTap(tile.slotAction(), targetDir);
            recordRearTapIntercept(tile.slotAction().id, "confirm_wait", "防误触首击已就绪，等待二次确认点击", false);
            main.removeCallbacks(clearDoubleTapRunnable);
            main.postDelayed(clearDoubleTapRunnable, XiaomiRearScreenModel.DOUBLE_TAP_WINDOW_MS + 60L);
            syncNow(true);
            return;
        }

        main.removeCallbacks(clearDoubleTapRunnable);
        boolean explicitlyVerified = requireDoubleTap || faceAuthCoordinator.isPassValid(scope, nowElapsed);
        dispatchVerifiedRearControl(
                brand, tile, selected, targetDir, cfg.allowWhileLocked(), deviceLocked, explicitlyVerified);
    }

    private void dispatchVerifiedRearControl(
            BrandConfig brand,
            PhoneCockpitCard.TileModel tile,
            BrandAdapter.Control selected,
            ControlDirection targetDir,
            boolean allowWhileLocked,
            boolean deviceLocked,
            boolean explicitlyConfirmedByDoubleTapOrFace) {
        String rawLiVehicle = (brand.externalControl() && brand.ownerButtons == null) ? app.widgets.liVehicle() : "";
        boolean fgSwitch = app.actions.confirmations.foregroundLaunchEnabled();
        LearnedExecutionStore.BrandSnapshot learnedFg = app.learnedForegroundSnapshot();
        ForegroundLaunchPolicy.ExecutionDecision execDec =
                ForegroundLaunchPolicy.resolveExecution(brand, tile.slotAction(), targetDir, fgSwitch, learnedFg);
        String appLabel = (brand.appName == null || brand.appName.isEmpty()) ? brand.name : brand.appName;
        String preFgBlock = ForegroundLaunchPolicy.prepareBlockedHint(
                brand,
                tile.slotAction(),
                targetDir,
                selected != null && selected.target() != null,
                fgSwitch,
                appLabel,
                false,
                app.actions.jump.prereqSnapshot(),
                learnedFg);
        if (preFgBlock.isEmpty()) {
            showStageFeedback(
                    execDec.declaredForeground()
                            ? XiaomiRearEnhancementPolicy.ExecutionStage.RELAYING
                            : XiaomiRearEnhancementPolicy.ExecutionStage.SENDING,
                    XiaomiRearEnhancementPolicy.formatCompactObservationOutcome(
                            execDec.declaredForeground() && deviceLocked
                                    ? XiaomiRearEnhancementPolicy.ExecutionStage.RELAYING
                                    : XiaomiRearEnhancementPolicy.ExecutionStage.SENDING,
                            tile.label(),
                            ""));
        }
        app.actions.confirmRearCockpitOnPhone(
                brand,
                tile.slotAction(),
                tile.label(),
                selected,
                allowWhileLocked,
                explicitlyConfirmedByDoubleTapOrFace,
                () -> app.isArmed()
                        && (!isDeviceCurrentlyLocked() || allowWhileLocked)
                        && (!brand.externalControl()
                                || brand.ownerButtons != null
                                || rawLiVehicle.equals(app.widgets.liVehicle())),
                (state, note) -> {
                    ShizukuJump.PrereqSnapshot snap = app.actions.jump.prereqSnapshot();
                    boolean autoLearnedFgBlocked = !fgSwitch
                            && XiaomiRearEnhancementPolicy.isAutoLearnedForegroundPromptNote(note);
                    if (autoLearnedFgBlocked) {
                        app.actions.clearRearObservationTracking(tile.slotAction());
                        app.appendEvent(
                                "背屏控车需开启跳转",
                                "[" + effectiveCarrierMode().id + "] " + tile.slotAction().id
                                        + " · 请在主屏开启「允许跳转官方 App 执行」",
                                true);
                    }
                    String msg = XiaomiRearEnhancementPolicy.formatCompactRearDispatchResult(
                            state,
                            note,
                            tile.label(),
                            execDec.declaredForeground(),
                            execDec.officialAppConfirm(),
                            fgSwitch,
                            snap);
                    XiaomiRearEnhancementPolicy.ExecutionStage nextStage =
                            XiaomiRearEnhancementPolicy.classifyRearDispatchStage(
                                    state,
                                    note,
                                    execDec.officialAppConfirm(),
                                    fgSwitch);
                    showStageFeedback(nextStage, msg);
                    app.changed();
                });
    }

    private void showStageFeedback(XiaomiRearEnhancementPolicy.ExecutionStage stage, String text) {
        this.activeFeedbackStage = stage == null ? XiaomiRearEnhancementPolicy.ExecutionStage.IDLE : stage;
        this.transientFeedback = text == null ? "" : text;
        main.removeCallbacks(clearFeedbackRunnable);
        if (!this.transientFeedback.isEmpty()) {
            main.postDelayed(
                    clearFeedbackRunnable,
                    XiaomiRearEnhancementPolicy.holdDurationForStage(this.activeFeedbackStage));
        }
        syncNow(true);
    }

    private void showTransientFeedback(String text) {
        showStageFeedback(XiaomiRearEnhancementPolicy.ExecutionStage.IDLE, text);
    }

    PhoneCockpitCard.Model compileCurrentCockpitModel() {
        return compileCurrentCockpitModel(app.widgets == null ? Map.of() : app.widgets.resolve());
    }

    private PhoneCockpitCard.Model compileCurrentCockpitModel(Map<CarAction, BrandAdapter.Control> controls) {
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        if (card == null) {
            if (!hasMultipleSwitchableVehicles()) {
                return null;
            }
            VehicleProfileStore store = app.vehicleProfiles();
            VehicleStatus cached = store == null
                    ? VehicleStatus.EMPTY
                    : store.readCachedVehicleStatus(app.activeVehicleId());
            String fallbackMetric = WearVehicleSwitchProtocol.compactMetric(
                    cached, app.brand == null ? VehicleType.CAR : app.brand.vehicleType());
            String heroNum = "--";
            String heroUnit = "";
            if (!fallbackMetric.isEmpty()) {
                int sp = fallbackMetric.indexOf(' ');
                if (sp > 0) {
                    heroNum = fallbackMetric.substring(0, sp).trim();
                    heroUnit = fallbackMetric.substring(sp + 1).trim();
                } else {
                    heroNum = fallbackMetric;
                }
            }
            return new PhoneCockpitCard.Model(
                    true,
                    app.vehicleName(),
                    "未绑定小组件 · 点车名切换座驾",
                    PhoneCockpitCard.StatusTone.NORMAL,
                    heroNum,
                    heroUnit,
                    "续航",
                    true,
                    WearDialConfig.CarMode.AUTO,
                    1.0f,
                    Collections.emptyList(),
                    "",
                    false,
                    false,
                    false,
                    Collections.singletonList(XiaomiRearScreenModel.createSwitchVehicleTile(true)),
                    app.brand == null ? VehicleType.CAR : app.brand.vehicleType(),
                    Collections.emptyList(),
                    "");
        }
        VehicleIdentityAnchor.Evaluation antiCrossover = app.evaluateActiveAntiCrossover();
        String rawOfficialName = app.widgets.officialCardVehicleName();
        String officialName = antiCrossover.allowCacheWrite() ? rawOfficialName : "";
        VehicleStatus reading = app.cockpitEffectiveReading(antiCrossover);
        Map<CarAction, BrandAdapter.Control> safeControls = controls == null ? Map.of() : controls;
        boolean busy = app.actions != null && app.actions.controlPause() != ActionRouter.ControlPause.NONE;
        boolean stateCheck = app.actions == null || app.actions.confirmations.switchStateCheckEnabled();
        return PhoneCockpitCard.compileModel(
                app.brand,
                app.vehicleName(),
                officialName,
                reading,
                app.wearDialSnapshot(),
                safeControls,
                app.isArmed(),
                busy,
                stateCheck,
                List.of(),
                antiCrossover);
    }

    private void invalidatePublishedSnapshots() {
        lastPushedMamlKey = null;
        publishedMamlSnapshot = null;
        lastDirectOverlaySignature = "";
    }

    /**
     * Returns an immutable, pre-rendered snapshot for {@link XiaomiRearContentProvider} queries from
     * {@code com.xiaomi.subscreencenter}'s MAML widget engine.
     *
     * <p>Confinement invariant: {@code AppWidgetHostView} traversal ({@code app.widgets.resolve()})
     * and bitmap/hash {@link LinkedHashMap} caches execute strictly on the UI main thread. Incoming
     * Binder queries return the latest {@code volatile} snapshot in O(1) without locking or touching
     * live Views, hopping onto {@code main} with a bounded timeout only on cold startup before the
     * first main-thread sync has completed.
     */
    XiaomiRearContentProvider.MamlSnapshot snapshotForMamlProvider() {
        XiaomiRearContentProvider.MamlSnapshot published = this.publishedMamlSnapshot;
        if (published != null) {
            return published;
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            XiaomiRearContentProvider.MamlSnapshot built = computeMamlSnapshotOnMainThread(null, null);
            this.publishedMamlSnapshot = built;
            return built;
        }
        final XiaomiRearContentProvider.MamlSnapshot[] holder = new XiaomiRearContentProvider.MamlSnapshot[1];
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicBoolean timedOut = new AtomicBoolean(false);
        boolean posted = main.post(() -> {
            XiaomiRearContentProvider.MamlSnapshot fresh = this.publishedMamlSnapshot;
            boolean newlyBuilt = false;
            try {
                if (fresh == null) {
                    fresh = computeMamlSnapshotOnMainThread(null, null);
                    this.publishedMamlSnapshot = fresh;
                    newlyBuilt = true;
                }
                holder[0] = fresh;
            } catch (RuntimeException ignored) {
                holder[0] = XiaomiRearContentProvider.MamlSnapshot.emptyFallback();
            } finally {
                latch.countDown();
            }
            if (newlyBuilt && timedOut.get()) {
                XiaomiRearContentProvider.notifyMamlChanged(app, XiaomiRearContentProvider.TARGET_ALL);
            }
        });
        if (posted) {
            try {
                if (latch.await(MAML_COLD_MAIN_SNAPSHOT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                        && holder[0] != null) {
                    return holder[0];
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            timedOut.set(true);
        }
        XiaomiRearContentProvider.MamlSnapshot late = this.publishedMamlSnapshot;
        return late != null ? late : XiaomiRearContentProvider.MamlSnapshot.emptyFallback();
    }

    private XiaomiRearContentProvider.MamlSnapshot computeMamlSnapshotOnMainThread(
            Map<CarAction, BrandAdapter.Control> preResolvedControls,
            PhoneCockpitCard.Model preCompiledModel) {
        if (!isEnabled()) {
            return XiaomiRearContentProvider.MamlSnapshot.emptyFallback();
        }
        if (preResolvedControls == null) {
            app.updateWidgetListening();
        }
        Map<CarAction, BrandAdapter.Control> liveControls = preResolvedControls != null
                ? preResolvedControls
                : (app.widgets == null ? Map.of() : app.widgets.resolve());
        PhoneCockpitCard.Model model = preCompiledModel != null
                ? preCompiledModel
                : compileCurrentCockpitModel(liveControls);
        if (model == null) {
            return XiaomiRearContentProvider.MamlSnapshot.emptyFallback();
        }

        VehicleIdentityAnchor.Evaluation activeAntiCrossover = app.evaluateActiveAntiCrossover();
        VehicleStatus rawReading = app.cockpitEffectiveReading(activeAntiCrossover);
        List<XiaomiRearScreenModel.RearSwitchableVehicle> switchableVehicles =
                currentSwitchableVehicles(activeAntiCrossover, rawReading);
        boolean multiSwitchable = switchableVehicles.size() >= 2;

        XiaomiRearScreenModel.Config cfg = currentConfig();
        XiaomiRearEnhancementPolicy.EnhancementOptions enhOpts = currentEnhancementOptions();
        List<PhoneCockpitCard.TileModel> slots = XiaomiRearScreenModel.resolveDisplaySlotOptions(
                app.brand, model, cfg.preferredSlotOptions(), multiSwitchable);
        this.lastResolvedSlots = slots;

        boolean controlBusy = app.actions != null && app.actions.controlPause() != ActionRouter.ControlPause.NONE;
        Map<String, Bitmap> officialIcons = resolveNightAdaptedOfficialControlIcons(liveControls, controlBusy);

        String scope = currentVehicleScope();
        long nowElapsed = SystemClock.elapsedRealtime();
        List<XiaomiRearScreenModel.NativePickerSlot> activePickerSlots = multiSwitchable
                ? inlinePickerGate.activeSlots(scope, nowElapsed)
                : null;
        boolean pickerActive = activePickerSlots != null && !activePickerSlots.isEmpty();
        boolean twinPending = twinConfirmGate.isPending(scope, nowElapsed);

        CarAction pendingConfirm = doubleTapGate.activePendingAction(scope, nowElapsed);
        String pendingLabel = "";
        if (pendingConfirm != null) {
            for (PhoneCockpitCard.TileModel s : slots) {
                if (s != null && s.slotAction() == pendingConfirm) {
                    pendingLabel = s.label();
                    break;
                }
            }
            if (pendingLabel.isEmpty()) pendingLabel = pendingConfirm.label;
        }

        String aodBaseTitle = XiaomiRearScreenModel.formatRearTitle(model);
        String screenOnTitle = XiaomiRearScreenModel.formatRearSwitchableTitle(
                model, switchableVehicles.size(), pickerActive);
        String heroLine = XiaomiRearScreenModel.formatRearHeroLine(model, rawReading);
        String subtitleLine = pickerActive
                ? "轻点下方座驾立即切换"
                : XiaomiRearScreenModel.formatRearSubtitle(model, rawReading, transientFeedback, pendingLabel);
        int subtitleArgb = XiaomiRearEnhancementPolicy.subtitleColorForStage(
                activeFeedbackStage, pendingConfirm != null || twinPending || pickerActive);
        String subtitleHex = String.format(Locale.US, "#%08X", subtitleArgb);
        XiaomiRearEnvironmentModel.EnvironmentDisplaySpec envSpec = currentEnvironmentDisplaySpec(model);
        String baseAodSub = XiaomiRearScreenModel.formatRearSubtitle(model, rawReading, "", "");
        String aodSubtitleLine = XiaomiRearEnvironmentModel.composeAodSubtitleWithEnvironment(envSpec, baseAodSub);
        String envWeatherColorHex = String.format(Locale.US, "#%08X", envSpec.weatherTextColorArgb());
        boolean modelArmed = model.armed() && !model.readOnly();
        boolean mamlCarouselLocked = XiaomiRearEnvironmentModel.isCarouselLockedToStatus(
                model,
                pendingConfirm != null || twinPending || controlBusy,
                transientFeedback,
                pickerActive,
                faceAuthCoordinator.currentUiSnapshot().isVisible());
        String mamlCompactedSubtitle = mamlCarouselLocked
                ? subtitleLine
                : XiaomiRearEnvironmentModel.compactSameDayTimestampForRear(subtitleLine, LocalDate.now());
        String mamlStateAnchor = XiaomiRearEnvironmentModel.extractStateAnchorPrefix(mamlCompactedSubtitle);
        String mamlAnchorPrefix = mamlStateAnchor.isEmpty() ? "" : (mamlStateAnchor + " · ");
        int mamlEnvModeCode = (mamlCarouselLocked || !envSpec.visible()) ? 0 : envSpec.mode().wireCode;
        String mamlEnvDateLine = (mamlEnvModeCode == 0 || envSpec.dateLine().isEmpty())
                ? ""
                : (mamlAnchorPrefix + envSpec.dateLine());
        String mamlEnvWeatherLine = (mamlEnvModeCode != XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEATHER.wireCode
                || !envSpec.hasWeatherLine())
                ? ""
                : (mamlAnchorPrefix + envSpec.weatherLine());

        Bitmap carThumb = model.showCarStage() ? resolveScaledSoftwareCarThumbnail(model.carMode()) : null;
        String curCarKey = carThumb == null ? "none" : cachedThumbKey;
        if (!curCarKey.equals(cachedMamlCarPngKey)) {
            cachedMamlCarPng = encodePngBytes(carThumb);
            cachedMamlCarPngKey = curCarKey;
        }

        String curBgKey = cfg.backgroundStyle().id + ":" + Integer.toHexString(cachedDominantColor);
        if (!curBgKey.equals(cachedMamlBgPngKey)) {
            Bitmap bgBmp = resolveBackgroundFrame(cfg.backgroundStyle(), cachedDominantColor);
            cachedMamlBgPng = encodePngBytes(bgBmp);
            cachedMamlBgPngKey = curBgKey;
        }

        XiaomiRearScreenModel.LensRingsSpec ringsSpec = currentLensRingsSpec(model, cfg.lensRingMode());
        XiaomiRearScreenModel.LensGeometry lensGeo = currentLensGeometry(cfg.lensRingScale(), cfg.lensRingOffset());
        String curRingsKey = ringsSpec.isVisible() ? (lensGeo.signature() + "|" + ringsSpec.signature()) : "off";
        if (!curRingsKey.equals(cachedMamlRingsPngKey)) {
            if (ringsSpec.isVisible()) {
                Bitmap onRings = resolveLensRingsBitmap(lensGeo, ringsSpec, false);
                Bitmap aodRings = resolveLensRingsBitmap(lensGeo, ringsSpec, true);
                cachedMamlRingsPng = encodePngBytes(onRings);
                cachedMamlAodRingsPng = encodePngBytes(aodRings != null ? aodRings : onRings);
            } else {
                cachedMamlRingsPng = null;
                cachedMamlAodRingsPng = null;
            }
            cachedMamlRingsPngKey = curRingsKey;
        }

        int[] slotVisible = new int[XiaomiRearScreenModel.MAX_QUICK_SLOTS];
        int[] slotState = new int[XiaomiRearScreenModel.MAX_QUICK_SLOTS];
        StringBuilder iconSig = new StringBuilder();
        iconSig.append(scope).append('|').append(enhOpts.showButtonLabels()).append('|').append(pickerActive).append('|');

        for (int i = 0; i < XiaomiRearScreenModel.MAX_QUICK_SLOTS; i++) {
            if (pickerActive) {
                XiaomiRearScreenModel.NativePickerSlot pSlot =
                        i < activePickerSlots.size() ? activePickerSlots.get(i) : null;
                if (pSlot == null) {
                    slotVisible[i] = 0;
                    slotState[i] = 3;
                    iconSig.append("none|");
                } else {
                    slotVisible[i] = 1;
                    slotState[i] = slotVisualStateToMamlCode(pSlot.visualState());
                    iconSig.append("pick:").append(pSlot.signature()).append('|');
                }
            } else {
                PhoneCockpitCard.TileModel tile = i < slots.size() ? slots.get(i) : null;
                if (tile == null) {
                    slotVisible[i] = 0;
                    slotState[i] = 3;
                    iconSig.append("none|");
                } else {
                    slotVisible[i] = 1;
                    boolean waitTap = pendingConfirm != null && tile.slotAction() == pendingConfirm;
                    XiaomiRearScreenModel.SlotVisualState st =
                            XiaomiRearScreenModel.resolveSlotVisualState(tile, modelArmed, waitTap);
                    slotState[i] = slotVisualStateToMamlCode(st);
                    String primaryId = tile.slotAction() == null ? "" : tile.slotAction().id;
                    String fallbackId = tile.iconAction() == null ? "" : tile.iconAction().id;
                    String iconHash = cachedOfficialIconHashes.getOrDefault(
                            primaryId, cachedOfficialIconHashes.getOrDefault(fallbackId, ""));
                    iconSig.append(XiaomiRearScreenModel.slotSignatureId(tile))
                            .append(':').append(st.name())
                            .append(':').append(tile.unlockedIcon())
                            .append(':').append(waitTap)
                            .append(':').append(iconHash)
                            .append('|');
                }
            }
        }

        String nextIconKey = iconSig.toString();
        if (!nextIconKey.equals(cachedMamlSlotIconsPngKey)) {
            byte[][] nextIcons = new byte[XiaomiRearScreenModel.MAX_QUICK_SLOTS][];
            for (int i = 0; i < XiaomiRearScreenModel.MAX_QUICK_SLOTS; i++) {
                if (slotVisible[i] == 0) continue;
                Bitmap iconBmp;
                if (pickerActive) {
                    XiaomiRearScreenModel.NativePickerSlot pSlot = activePickerSlots.get(i);
                    iconBmp = renderNativePickerSlotBitmap(pSlot);
                } else {
                    PhoneCockpitCard.TileModel tile = slots.get(i);
                    boolean waitTap = pendingConfirm != null && tile.slotAction() == pendingConfirm;
                    XiaomiRearScreenModel.SlotVisualState st =
                            XiaomiRearScreenModel.resolveSlotVisualState(tile, modelArmed, waitTap);
                    iconBmp = renderSlotIconBitmap(tile, officialIcons, st, enhOpts.showButtonLabels(), waitTap);
                }
                nextIcons[i] = encodePngBytes(iconBmp);
            }
            cachedMamlSlotIconPngs = nextIcons;
            cachedMamlSlotIconsPngKey = nextIconKey;
        }

        return new XiaomiRearContentProvider.MamlSnapshot(
                screenOnTitle,
                aodBaseTitle.isEmpty() ? "口袋车控" : aodBaseTitle,
                heroLine,
                mamlCompactedSubtitle,
                aodSubtitleLine,
                subtitleHex,
                multiSwitchable,
                modelArmed,
                controlBusy,
                cfg.showButtonBackground(),
                slotVisible,
                slotState,
                mamlEnvModeCode,
                mamlEnvDateLine,
                mamlEnvWeatherLine,
                envSpec.weatherCategory().wireCode,
                envWeatherColorHex,
                cachedMamlBgPng,
                cachedMamlRingsPng,
                cachedMamlAodRingsPng,
                cachedMamlCarPng,
                cachedMamlSlotIconPngs);
    }

    private static int slotVisualStateToMamlCode(XiaomiRearScreenModel.SlotVisualState st) {
        if (st == null) return 0;
        return switch (st) {
            case READY_IDLE -> 0;
            case ACTIVE -> 1;
            case CONFIRM_WAIT -> 2;
            case DISABLED -> 3;
        };
    }

    private static byte[] encodePngBytes(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) return null;
        ByteArrayOutputStream baos = new ByteArrayOutputStream(8192);
        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, baos)) {
            return null;
        }
        return baos.toByteArray();
    }

    @SuppressLint("MissingPermission")
    void syncNow(boolean forceUrgent) {
        if (!isEnabled()) {
            withdrawNotification();
            return;
        }
        XiaomiRearEnhancementPolicy.EnhancementOptions enhOpts = currentEnhancementOptions();
        XiaomiRearEnhancementPolicy.CarrierMode effectiveCarrier = effectiveCarrierMode();
        boolean useDirectOverlay = effectiveCarrier.usesDirectRearOverlay();
        boolean useOngoingNotification = effectiveCarrier.requiresOngoingNotification();
        if (useOngoingNotification && !XiaomiRearDisplayHelper.canPostNotifications(app)) {
            notificationPosted = false;
            lastPostedKey = null;
            return;
        }

        Map<CarAction, BrandAdapter.Control> liveControls = app.widgets == null ? Map.of() : app.widgets.resolve();
        PhoneCockpitCard.Model model = compileCurrentCockpitModel(liveControls);
        if (model == null) {
            withdrawNotification();
            return;
        }

        boolean nowRearInteractive = displayHelper.isRearDisplayInteractive();
        boolean rearJustWoke = !lastRearInteractiveObserved && nowRearInteractive;
        lastRearInteractiveObserved = nowRearInteractive;
        String curUpdated = model.updatedText() == null ? "" : model.updatedText();
        boolean telemetryAdvanced = !curUpdated.isEmpty()
                && !lastObservedTelemetryTimestamp.isEmpty()
                && !curUpdated.equals(lastObservedTelemetryTimestamp);
        lastObservedTelemetryTimestamp = curUpdated;

        boolean deviceLocked = isDeviceCurrentlyLocked();
        String scope = currentVehicleScope();

        if (useDirectOverlay) {
            withdrawNotificationOnly();
            renderAndSyncDirectOverlay(
                    model, liveControls, currentConfig(), enhOpts, nowRearInteractive, deviceLocked, scope, forceUrgent);
            return;
        }
        lastDirectOverlaySignature = "";
        if (directOverlayController != null && directOverlayController.isAttached()) {
            directOverlayController.detachWindow();
        }
        if (!useOngoingNotification) {
            withdrawNotificationOnly();
        } else if (userSwipedShadeDismissed) {
            if (XiaomiRearEnhancementPolicy.shouldAutoHealShadeDismissed(
                    effectiveCarrier, enhOpts.autoHealDismissed(), true, rearJustWoke, telemetryAdvanced)) {
                userSwipedShadeDismissed = false;
            } else if (scope.equals(dismissedForVehicleScope) && !forceUrgent) {
                return;
            } else {
                userSwipedShadeDismissed = false;
            }
        }

        VehicleIdentityAnchor.Evaluation activeAntiCrossover = app.evaluateActiveAntiCrossover();
        VehicleStatus rawReading = app.cockpitEffectiveReading(activeAntiCrossover);
        List<XiaomiRearScreenModel.RearSwitchableVehicle> switchableVehicles =
                currentSwitchableVehicles(activeAntiCrossover, rawReading);
        boolean multiSwitchable = switchableVehicles.size() >= 2;

        XiaomiRearScreenModel.Config cfg = currentConfig();
        List<PhoneCockpitCard.TileModel> slots = XiaomiRearScreenModel.resolveDisplaySlotOptions(
                app.brand, model, cfg.preferredSlotOptions(), multiSwitchable);
        this.lastResolvedSlots = slots;

        boolean controlBusy = app.actions != null && app.actions.controlPause() != ActionRouter.ControlPause.NONE;
        Map<String, Bitmap> officialIcons = resolveNightAdaptedOfficialControlIcons(liveControls, controlBusy);

        long syncElapsed = SystemClock.elapsedRealtime();
        List<XiaomiRearScreenModel.NativePickerSlot> activePickerSlots = multiSwitchable
                ? inlinePickerGate.activeSlots(scope, syncElapsed)
                : null;
        boolean pickerActive = activePickerSlots != null && !activePickerSlots.isEmpty();
        boolean twinPending = twinConfirmGate.isPending(scope, syncElapsed);
        CarAction pendingConfirm = doubleTapGate.activePendingAction(scope, syncElapsed);
        String pendingLabel = "";
        if (pendingConfirm != null) {
            for (PhoneCockpitCard.TileModel s : slots) {
                if (s != null && s.slotAction() == pendingConfirm) {
                    pendingLabel = s.label();
                    break;
                }
            }
            if (pendingLabel.isEmpty()) pendingLabel = pendingConfirm.label;
        }

        XiaomiRearFaceAuthCoordinator.FaceUiSnapshot faceSnap = faceAuthCoordinator.currentUiSnapshot();
        boolean faceModalVisible = faceSnap != null && faceSnap.isVisible();

        String aodBaseTitle = XiaomiRearScreenModel.formatRearTitle(model);
        String screenOnTitle = XiaomiRearScreenModel.formatRearSwitchableTitle(
                model, switchableVehicles.size(), pickerActive);
        String summaryTitle = aodBaseTitle.isEmpty() ? model.title() : aodBaseTitle;
        String heroLine = XiaomiRearScreenModel.formatRearHeroLine(model, rawReading);
        String subtitleLine;
        if (useOngoingNotification && faceModalVisible) {
            subtitleLine = faceSnap.hint().isEmpty()
                    ? faceSnap.title()
                    : (faceSnap.title() + " · " + faceSnap.hint());
        } else if (pickerActive) {
            subtitleLine = "轻点下方座驾立即切换";
        } else {
            subtitleLine = XiaomiRearScreenModel.formatRearSubtitle(model, rawReading, transientFeedback, pendingLabel);
        }
        boolean modelArmed = model.armed() && !model.readOnly();

        XiaomiRearScreenModel.RearPhysicalLayoutSpec layoutSpec = displayHelper.resolveRearPhysicalLayout();
        this.lastObservedDisplayMetricsSignature = displayHelper.displayMetricsSignature();
        XiaomiRearEnvironmentModel.EnvironmentDisplaySpec envSpec = currentEnvironmentDisplaySpec(model);
        boolean carouselLocked = XiaomiRearEnvironmentModel.isCarouselLockedToStatus(
                model,
                pendingConfirm != null || twinPending,
                transientFeedback,
                pickerActive,
                faceModalVisible);
        int baseSubtitleColor = (faceModalVisible || pendingConfirm != null || twinPending || pickerActive)
                ? 0xFFFFD166
                : 0xB8FFFFFF;
        List<XiaomiRearEnvironmentModel.CarouselFrame> nativeCarouselFrames =
                XiaomiRearEnvironmentModel.buildTopCarouselFrames(
                        subtitleLine,
                        envSpec,
                        LocalDate.now(),
                        carouselLocked,
                        baseSubtitleColor);
        XiaomiRearEnvironmentModel.CarouselFrame activeNativeFrame =
                XiaomiRearEnvironmentModel.selectCarouselFrame(
                        nativeCarouselFrames,
                        0L,
                        nativeEnvCarouselStep);
        boolean canManualCycleNativeEnv = nativeCarouselFrames.size() > 1;

        StringBuilder slotSig = new StringBuilder();
        slotSig.append("btnBg=").append(cfg.showButtonBackground()).append('|');
        slotSig.append("env=").append(envSpec.signature()).append('|');
        slotSig.append("cstep=").append(canManualCycleNativeEnv ? (nativeEnvCarouselStep % nativeCarouselFrames.size()) : 0).append('|');
        slotSig.append("layout=").append(this.lastObservedDisplayMetricsSignature).append('|');
        slotSig.append("fleet=").append(switchableVehicles.size()).append('|');
        slotSig.append("picker=").append(inlinePickerGate.signature(scope, syncElapsed)).append('|');
        for (PhoneCockpitCard.TileModel s : slots) {
            boolean waitTap = pendingConfirm != null && s.slotAction() == pendingConfirm;
            XiaomiRearScreenModel.SlotVisualState vState =
                    XiaomiRearScreenModel.resolveSlotVisualState(s, modelArmed, waitTap);
            String slotId = XiaomiRearScreenModel.slotSignatureId(s);
            String iconHash = "";
            if (!XiaomiRearScreenModel.isRefreshTile(s) && !XiaomiRearScreenModel.isSwitchVehicleTile(s)) {
                String primaryId = s.slotAction() == null ? "" : s.slotAction().id;
                String fallbackId = s.iconAction() == null ? "" : s.iconAction().id;
                iconHash = cachedOfficialIconHashes.getOrDefault(
                        primaryId, cachedOfficialIconHashes.getOrDefault(fallbackId, ""));
            }
            slotSig.append(slotId)
                    .append(':').append(vState.name())
                    .append(':').append(s.unlockedIcon())
                    .append(':').append(enhOpts.showButtonLabels())
                    .append(':').append(iconHash)
                    .append('|');
        }

        Bitmap carThumb = model.showCarStage() ? resolveScaledSoftwareCarThumbnail(model.carMode()) : null;
        String thumbKey = carThumb == null ? "none" : cachedThumbKey;
        XiaomiRearScreenModel.LensRingsSpec ringsSpec = currentLensRingsSpec(model, cfg.lensRingMode());
        XiaomiRearScreenModel.LensGeometry lensGeo = currentLensGeometry(cfg.lensRingScale(), cfg.lensRingOffset());
        String ringsKey = ringsSpec.isVisible() ? (lensGeo.signature() + "|" + ringsSpec.signature()) : "off";
        boolean interactiveUrgent = forceUrgent
                || faceModalVisible
                || pendingConfirm != null
                || twinPending
                || pickerActive
                || !transientFeedback.isEmpty();

        XiaomiRearScreenModel.CardSnapshotKey nextKey = new XiaomiRearScreenModel.CardSnapshotKey(
                scope,
                screenOnTitle,
                heroLine,
                subtitleLine,
                slotSig.toString(),
                thumbKey,
                cfg.backgroundStyle(),
                ringsKey,
                interactiveUrgent);

        if (lastPushedMamlKey == null
                || publishedMamlSnapshot == null
                || XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(
                        lastPushedMamlKey, nextKey, nowRearInteractive, deviceLocked)) {
            lastPushedMamlKey = nextKey;
            publishedMamlSnapshot = computeMamlSnapshotOnMainThread(liveControls, model);
            XiaomiRearContentProvider.notifyMamlChanged(app, XiaomiRearContentProvider.TARGET_ALL);
        }

        if (!useOngoingNotification) {
            return;
        }

        boolean needsCleanPayloadReset = !rearPrefs.getBoolean(
                XiaomiRearScreenModel.KEY_CLEAN_PAYLOAD_MIGRATED_V4, false)
                && (!deviceLocked || !notificationPosted);
        if (!needsCleanPayloadReset && notificationPosted && !XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(
                lastPostedKey, nextKey, nowRearInteractive, deviceLocked)) {
            return;
        }

        try {
            NotificationManager nm = app.getSystemService(NotificationManager.class);
            if (nm == null) return;
            String activeChannelId = ensureNotificationChannel(app);
            if (needsCleanPayloadReset) {
                try {
                    nm.cancel(NOTIFICATION_ID);
                } catch (RuntimeException ignored) {
                }
                rearPrefs.edit()
                        .putBoolean(XiaomiRearScreenModel.KEY_CLEAN_PAYLOAD_MIGRATED_V3, true)
                        .putBoolean(XiaomiRearScreenModel.KEY_CLEAN_PAYLOAD_MIGRATED_V4, true)
                        .apply();
            }

            Bitmap bgBitmap = resolveBackgroundFrame(cfg.backgroundStyle(), cachedDominantColor);
            Bitmap lensRingsScreenOn = resolveLensRingsBitmap(lensGeo, ringsSpec, false);
            Bitmap lensRingsAod = resolveLensRingsBitmap(lensGeo, ringsSpec, true);

            PendingIntent openApp = PendingIntent.getActivity(
                    app,
                    NOTIFICATION_ID,
                    new Intent(app, MainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

            PendingIntent piSlot0 = broadcastPendingIntent(XiaomiRearActionReceiver.ACTION_SLOT_0, 1);
            PendingIntent piSlot1 = broadcastPendingIntent(XiaomiRearActionReceiver.ACTION_SLOT_1, 2);
            PendingIntent piSlot2 = broadcastPendingIntent(XiaomiRearActionReceiver.ACTION_SLOT_2, 3);
            PendingIntent piRefresh = broadcastPendingIntent(XiaomiRearActionReceiver.ACTION_REFRESH, 4);
            PendingIntent piDismiss = broadcastPendingIntent(XiaomiRearActionReceiver.ACTION_DISMISSED, 5);
            PendingIntent piSlot3 = broadcastPendingIntent(XiaomiRearActionReceiver.ACTION_SLOT_3, 6);
            PendingIntent piSwitchVehicle = broadcastPendingIntent(XiaomiRearActionReceiver.ACTION_SWITCH_VEHICLE, 7);
            PendingIntent piCycleEnv = broadcastPendingIntent(XiaomiRearActionReceiver.ACTION_CYCLE_ENV, 8);

            List<Bitmap> renderedSlotIcons = new ArrayList<>(SLOT_VIEW_IDS.length);
            if (pickerActive) {
                for (int i = 0; i < SLOT_VIEW_IDS.length; i++) {
                    XiaomiRearScreenModel.NativePickerSlot pSlot =
                            i < activePickerSlots.size() ? activePickerSlots.get(i) : null;
                    renderedSlotIcons.add(pSlot == null ? null : renderNativePickerSlotBitmap(pSlot));
                }
            } else {
                for (int i = 0; i < SLOT_VIEW_IDS.length; i++) {
                    PhoneCockpitCard.TileModel tile = i < slots.size() ? slots.get(i) : null;
                    if (tile == null) {
                        renderedSlotIcons.add(null);
                    } else {
                        boolean waitTap = pendingConfirm != null && tile.slotAction() == pendingConfirm;
                        XiaomiRearScreenModel.SlotVisualState st =
                                XiaomiRearScreenModel.resolveSlotVisualState(tile, modelArmed, waitTap);
                        renderedSlotIcons.add(renderSlotIconBitmap(
                                tile, officialIcons, st, enhOpts.showButtonLabels(), waitTap));
                    }
                }
            }

            String displayNativeSubtitle = activeNativeFrame.plainFullText();
            int displayNativeSubtitleColor = (faceModalVisible || pendingConfirm != null || twinPending || pickerActive)
                    ? 0xFFFFD166
                    : activeNativeFrame.bodyColorArgb();
            RemoteViews rv = buildScreenOnRemoteViews(
                    screenOnTitle, heroLine, displayNativeSubtitle, displayNativeSubtitleColor,
                    canManualCycleNativeEnv, carThumb, bgBitmap, lensRingsScreenOn,
                    slots, activePickerSlots, renderedSlotIcons, modelArmed, cfg.showButtonBackground(),
                    pendingConfirm, multiSwitchable,
                    layoutSpec,
                    openApp, piSlot0, piSlot1, piSlot2, piSlot3, piRefresh, piSwitchVehicle, piCycleEnv);
            String baseAodSubtitle = (pickerActive || faceModalVisible || !transientFeedback.isEmpty())
                    ? XiaomiRearScreenModel.formatRearSubtitle(model, rawReading, "", "")
                    : subtitleLine;
            String aodSubtitle = XiaomiRearEnvironmentModel.composeAodSubtitleWithEnvironment(envSpec, baseAodSubtitle);
            RemoteViews rvAod = buildAodRemoteViews(
                    aodBaseTitle, heroLine, aodSubtitle, carThumb, lensRingsAod, layoutSpec);

            Bundle pics = new Bundle();
            if (carThumb != null) {
                pics.putParcelable(XiaomiRearScreenModel.PIC_KEY_COVER, Icon.createWithBitmap(carThumb));
            }
            Bundle actions = buildMirrorActionsBundle(
                    slots, renderedSlotIcons, piSlot0, piSlot1, piSlot2, piRefresh, piSwitchVehicle);

            Bundle rearExtras = new Bundle();
            rearExtras.putString(XiaomiRearScreenModel.EXTRA_REAR_PARAM, XiaomiRearScreenModel.buildRearParamJson());
            rearExtras.putParcelable(XiaomiRearScreenModel.EXTRA_REAR_RV, rv);
            rearExtras.putParcelable(XiaomiRearScreenModel.EXTRA_REAR_RV_AOD, rvAod);
            rearExtras.putBundle(XiaomiRearScreenModel.EXTRA_REAR_PICS, pics);
            rearExtras.putBundle(XiaomiRearScreenModel.EXTRA_REAR_ACTIONS, actions);

            Notification.Builder nb = new Notification.Builder(app, activeChannelId)
                    .setSmallIcon(R.drawable.ic_garage)
                    .setContentTitle(enhOpts.quietShadeNotice() ? summaryTitle : (summaryTitle + " · " + heroLine))
                    .setContentText(enhOpts.quietShadeNotice() ? heroLine : subtitleLine)
                    .setContentIntent(openApp)
                    .setDeleteIntent(piDismiss)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setGroup("xiaomi_rear_cockpit_resident")
                    .setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
                    .setShowWhen(false)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .addExtras(rearExtras);
            Notification notification = nb.build();

            nm.notify(NOTIFICATION_ID, notification);
            lastPostedKey = nextKey;
            notificationPosted = true;
            notificationWithdrawnCleanly = false;
        } catch (RuntimeException ignored) {
        }
    }

    private void renderAndSyncDirectOverlay(
            PhoneCockpitCard.Model model,
            Map<CarAction, BrandAdapter.Control> liveControls,
            XiaomiRearScreenModel.Config cfg,
            XiaomiRearEnhancementPolicy.EnhancementOptions enhOpts,
            boolean rearInteractive,
            boolean deviceLocked,
            String scope,
            boolean forceUrgent) {
        VehicleIdentityAnchor.Evaluation preAntiCrossover = app.evaluateActiveAntiCrossover();
        VehicleStatus preReading = app.cockpitEffectiveReading(preAntiCrossover);
        List<XiaomiRearScreenModel.RearSwitchableVehicle> switchableVehicles =
                currentSwitchableVehicles(preAntiCrossover, preReading);
        List<PhoneCockpitCard.TileModel> slots = XiaomiRearScreenModel.resolveDisplaySlotOptions(
                app.brand, model, cfg.preferredSlotOptions(), switchableVehicles.size() >= 2);
        this.lastResolvedSlots = slots;
        boolean hasHwRear = displayHelper.hasHardwareRearDisplay();
        boolean preParkAllowed = XiaomiRearEnhancementPolicy.shouldPreParkDirectRearHost(
                XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY,
                hasHwRear,
                XiaomiRearOverlayController.isShizukuReadyForRearHost(),
                deviceLocked);
        if (!hasHwRear) {
            lastDirectOverlaySignature = "";
            if (directOverlayController != null) {
                directOverlayController.detachWindow();
            }
            return;
        }
        if (!rearInteractive && !preParkAllowed) {
            lastDirectOverlaySignature = "";
            if (directOverlayController != null) {
                directOverlayController.onRearDisplayTurnedOff();
            }
            return;
        }
        boolean controlBusy = app.actions != null && app.actions.controlPause() != ActionRouter.ControlPause.NONE;
        Map<String, Bitmap> officialIcons = resolveNightAdaptedOfficialControlIcons(liveControls, controlBusy);
        CarAction pendingConfirm = doubleTapGate.activePendingAction(scope, SystemClock.elapsedRealtime());
        String pendingLabel = "";
        if (pendingConfirm != null) {
            for (PhoneCockpitCard.TileModel s : slots) {
                if (s != null && s.slotAction() == pendingConfirm) {
                    pendingLabel = s.label();
                    break;
                }
            }
            if (pendingLabel.isEmpty()) pendingLabel = pendingConfirm.label;
        }
        String title = XiaomiRearScreenModel.formatRearSwitchableTitle(
                model, switchableVehicles.size(), false);
        String heroLine = XiaomiRearScreenModel.formatRearHeroLine(model, preReading);
        String subtitleLine = XiaomiRearScreenModel.formatRearSubtitle(model, preReading, transientFeedback, pendingLabel);
        boolean twinPending = twinConfirmGate.isPending(scope, SystemClock.elapsedRealtime());
        int subtitleColor = XiaomiRearEnhancementPolicy.subtitleColorForStage(
                activeFeedbackStage, pendingConfirm != null || twinPending);
        boolean modelArmed = model.armed() && !model.readOnly();
        Bitmap carThumb = model.showCarStage() ? resolveScaledSoftwareCarThumbnail(model.carMode()) : null;
        XiaomiRearScreenModel.LensRingsSpec ringsSpec = currentLensRingsSpec(model, cfg.lensRingMode());
        XiaomiRearScreenModel.LensGeometry lensGeo = currentLensGeometry(cfg.lensRingScale(), cfg.lensRingOffset());
        XiaomiRearFaceAuthCoordinator.FaceUiSnapshot faceSnap = faceAuthCoordinator.currentUiSnapshot();
        XiaomiRearEnvironmentModel.EnvironmentDisplaySpec envSpec = currentEnvironmentDisplaySpec(model);
        int rearDisplayId = displayHelper.rearDisplayId();

        StringBuilder overlaySig = new StringBuilder(256);
        overlaySig.append(scope).append('|')
                .append(rearDisplayId).append('|')
                .append(enhOpts.wakePresentation().id).append('|')
                .append(title).append('|')
                .append(heroLine).append('|')
                .append(subtitleLine).append('|')
                .append(subtitleColor).append('|')
                .append(modelArmed).append('|')
                .append(cfg.showButtonBackground()).append('|')
                .append(enhOpts.showButtonLabels()).append('|')
                .append(cfg.backgroundStyle().id).append('|')
                .append(cachedDominantColor).append('|')
                .append(carThumb == null ? "none" : cachedThumbKey).append('|')
                .append(ringsSpec.isVisible() ? (lensGeo.signature() + "|" + ringsSpec.signature()) : "off").append('|')
                .append(envSpec.signature()).append('|')
                .append(faceSnap == null ? "idle" : (faceSnap.state() + ":" + faceSnap.title() + ":" + faceSnap.hint() + ":" + faceSnap.canRetry())).append('|');
        for (int i = 0; i < switchableVehicles.size(); i++) {
            XiaomiRearScreenModel.RearSwitchableVehicle v = switchableVehicles.get(i);
            overlaySig.append(v.vehicleId()).append(':').append(v.active()).append(':').append(v.compactMetric()).append(':').append(v.guardToken()).append(',');
        }
        overlaySig.append('|');
        for (int i = 0; i < XiaomiRearScreenModel.MAX_QUICK_SLOTS; i++) {
            PhoneCockpitCard.TileModel tile = i < slots.size() ? slots.get(i) : null;
            if (tile == null) {
                overlaySig.append("none|");
            } else {
                boolean waitTap = pendingConfirm != null && tile.slotAction() == pendingConfirm;
                XiaomiRearScreenModel.SlotVisualState st =
                        XiaomiRearScreenModel.resolveSlotVisualState(tile, modelArmed, waitTap);
                String primaryId = tile.slotAction() == null ? "" : tile.slotAction().id;
                String fallbackId = tile.iconAction() == null ? "" : tile.iconAction().id;
                String iconHash = cachedOfficialIconHashes.getOrDefault(
                        primaryId, cachedOfficialIconHashes.getOrDefault(fallbackId, ""));
                overlaySig.append(XiaomiRearScreenModel.slotSignatureId(tile))
                        .append(':').append(st.name())
                        .append(':').append(tile.unlockedIcon())
                        .append(':').append(waitTap)
                        .append(':').append(iconHash)
                        .append('|');
            }
        }
        String nextOverlaySig = overlaySig.toString();
        boolean parkedReady = directOverlayController != null && directOverlayController.isHostParkedOnRearDisplay();
        if (!forceUrgent
                && parkedReady
                && rearInteractive == lastDirectOverlayRearInteractive
                && deviceLocked == lastDirectOverlayDeviceLocked
                && nextOverlaySig.equals(lastDirectOverlaySignature)) {
            return;
        }
        if (!nextOverlaySig.equals(lastDirectOverlaySignature)) {
            publishedMamlSnapshot = null;
        }
        lastDirectOverlaySignature = nextOverlaySig;
        lastDirectOverlayRearInteractive = rearInteractive;
        lastDirectOverlayDeviceLocked = deviceLocked;

        List<Bitmap> renderedIcons = new ArrayList<>(XiaomiRearScreenModel.MAX_QUICK_SLOTS);
        for (int i = 0; i < XiaomiRearScreenModel.MAX_QUICK_SLOTS; i++) {
            PhoneCockpitCard.TileModel tile = i < slots.size() ? slots.get(i) : null;
            if (tile == null) {
                renderedIcons.add(null);
            } else {
                boolean waitTap = pendingConfirm != null && tile.slotAction() == pendingConfirm;
                XiaomiRearScreenModel.SlotVisualState st =
                        XiaomiRearScreenModel.resolveSlotVisualState(tile, modelArmed, waitTap);
                renderedIcons.add(renderSlotIconBitmap(tile, officialIcons, st, enhOpts.showButtonLabels(), waitTap));
            }
        }
        overlayController().syncOverlay(
                rearDisplayId,
                rearInteractive,
                deviceLocked,
                enhOpts.wakePresentation(),
                title,
                heroLine,
                subtitleLine,
                subtitleColor,
                carThumb,
                cfg.backgroundStyle(),
                cachedDominantColor,
                slots,
                renderedIcons,
                modelArmed,
                cfg.showButtonBackground(),
                pendingConfirm,
                lensGeo,
                ringsSpec,
                switchableVehicles,
                faceSnap,
                envSpec,
                XiaomiRearEnvironmentModel.isCarouselLockedToStatus(
                        model,
                        pendingConfirm != null || twinPending,
                        transientFeedback,
                        false,
                        faceSnap != null && faceSnap.isVisible()));
    }

    private void withdrawNotificationOnly() {
        boolean shouldCancel = notificationPosted || !notificationWithdrawnCleanly;
        notificationPosted = false;
        lastPostedKey = null;
        if (!shouldCancel) return;
        try {
            NotificationManager nm = app.getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.cancel(NOTIFICATION_ID);
                notificationWithdrawnCleanly = true;
            }
        } catch (RuntimeException ignored) {
        }
    }

    void withdrawNotification() {
        lastDirectOverlaySignature = "";
        publishedMamlSnapshot = XiaomiRearContentProvider.MamlSnapshot.emptyFallback();
        if (directOverlayController != null) {
            directOverlayController.detachWindow();
        }
        withdrawNotificationOnly();
    }

    private PendingIntent broadcastPendingIntent(String action, int offset) {
        Intent intent = new Intent(app, XiaomiRearActionReceiver.class)
                .setAction(action)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        return PendingIntent.getBroadcast(
                app,
                NOTIFICATION_ID + offset,
                intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private RemoteViews buildScreenOnRemoteViews(
            String title,
            String heroLine,
            String subtitleLine,
            int subtitleColorArgb,
            boolean canCycleEnv,
            Bitmap carThumb,
            Bitmap bgBitmap,
            Bitmap lensRingsBitmap,
            List<PhoneCockpitCard.TileModel> slots,
            List<XiaomiRearScreenModel.NativePickerSlot> activePickerSlots,
            List<Bitmap> renderedSlotIcons,
            boolean modelArmed,
            boolean showButtonBackground,
            CarAction pendingConfirm,
            boolean multiVehicleSwitchable,
            XiaomiRearScreenModel.RearPhysicalLayoutSpec layoutSpec,
            PendingIntent openApp,
            PendingIntent piSlot0,
            PendingIntent piSlot1,
            PendingIntent piSlot2,
            PendingIntent piSlot3,
            PendingIntent piRefresh,
            PendingIntent piSwitchVehicle,
            PendingIntent piCycleEnv) {
        XiaomiRearScreenModel.RearPhysicalLayoutSpec safeSpec = layoutSpec == null
                ? XiaomiRearScreenModel.resolveRearPhysicalLayout(
                        XiaomiRearScreenModel.DEFAULT_REAR_WIDTH_PX,
                        XiaomiRearScreenModel.DEFAULT_REAR_HEIGHT_PX)
                : layoutSpec;
        RemoteViews rv = new RemoteViews(app.getPackageName(), R.layout.xiaomi_rear_card);
        rv.setOnClickPendingIntent(R.id.xiaomi_rear_root, openApp);

        rv.setViewPadding(
                R.id.xiaomi_rear_content_panel,
                safeSpec.padStartPx(),
                safeSpec.padTopPx(),
                safeSpec.padEndPx(),
                safeSpec.padBottomPx());
        rv.setViewPadding(
                R.id.xiaomi_rear_refresh_btn,
                safeSpec.refreshBtnPadHPx(),
                safeSpec.refreshBtnPadVPx(),
                safeSpec.refreshBtnPadHPx(),
                safeSpec.refreshBtnPadVPx());

        rv.setTextViewText(R.id.xiaomi_rear_title, title);
        rv.setViewVisibility(R.id.xiaomi_rear_title, title.isEmpty() ? View.GONE : View.VISIBLE);
        rv.setTextViewTextSize(
                R.id.xiaomi_rear_title,
                TypedValue.COMPLEX_UNIT_PX,
                XiaomiRearScreenModel.recommendRearTitleTextSizePx(title, safeSpec));
        rv.setTextColor(
                R.id.xiaomi_rear_title,
                (activePickerSlots != null && !activePickerSlots.isEmpty()) ? 0xFF6EE7B7 : 0xCCFFFFFF);
        rv.setOnClickPendingIntent(
                R.id.xiaomi_rear_title,
                multiVehicleSwitchable ? piSwitchVehicle : openApp);

        rv.setTextViewText(R.id.xiaomi_rear_hero, heroLine);
        rv.setTextViewTextSize(
                R.id.xiaomi_rear_hero,
                TypedValue.COMPLEX_UNIT_PX,
                XiaomiRearScreenModel.recommendRearHeroTextSizePx(heroLine, safeSpec));

        rv.setTextViewText(R.id.xiaomi_rear_subtitle, subtitleLine);
        rv.setTextViewTextSize(
                R.id.xiaomi_rear_subtitle,
                TypedValue.COMPLEX_UNIT_PX,
                XiaomiRearScreenModel.recommendRearSubtitleTextSizePx(subtitleLine, safeSpec));
        rv.setTextColor(R.id.xiaomi_rear_subtitle, subtitleColorArgb);
        rv.setOnClickPendingIntent(
                R.id.xiaomi_rear_subtitle,
                (canCycleEnv && piCycleEnv != null) ? piCycleEnv : openApp);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            applyScreenOnPhysicalLayoutApi31(rv, safeSpec);
        }

        if (bgBitmap != null) {
            rv.setImageViewBitmap(R.id.xiaomi_rear_bg, bgBitmap);
            rv.setViewVisibility(R.id.xiaomi_rear_bg, View.VISIBLE);
        } else {
            rv.setViewVisibility(R.id.xiaomi_rear_bg, View.GONE);
        }

        if (lensRingsBitmap != null) {
            rv.setImageViewBitmap(R.id.xiaomi_rear_lens_rings, lensRingsBitmap);
            rv.setViewVisibility(R.id.xiaomi_rear_lens_rings, View.VISIBLE);
        } else {
            rv.setViewVisibility(R.id.xiaomi_rear_lens_rings, View.GONE);
        }

        if (carThumb != null) {
            rv.setImageViewBitmap(R.id.xiaomi_rear_car_image, carThumb);
            rv.setViewVisibility(R.id.xiaomi_rear_car_image, View.VISIBLE);
        } else {
            rv.setViewVisibility(R.id.xiaomi_rear_car_image, View.GONE);
        }

        PendingIntent[] slotIntents = {piSlot0, piSlot1, piSlot2, piSlot3};
        boolean pickerActive = activePickerSlots != null && !activePickerSlots.isEmpty();
        for (int i = 0; i < SLOT_VIEW_IDS.length; i++) {
            Bitmap iconBmp = i < renderedSlotIcons.size() ? renderedSlotIcons.get(i) : null;
            if (pickerActive) {
                XiaomiRearScreenModel.NativePickerSlot pSlot =
                        i < activePickerSlots.size() ? activePickerSlots.get(i) : null;
                bindPickerSlotView(
                        rv, pSlot, iconBmp, showButtonBackground, SLOT_VIEW_IDS[i], slotIntents[i]);
            } else {
                bindSlotView(
                        rv, i, slots, iconBmp, modelArmed, showButtonBackground,
                        pendingConfirm, SLOT_VIEW_IDS[i], slotIntents[i]);
            }
        }

        rv.setViewVisibility(R.id.xiaomi_rear_refresh_bg, showButtonBackground ? View.VISIBLE : View.GONE);
        rv.setOnClickPendingIntent(R.id.xiaomi_rear_refresh_btn, piRefresh);
        return rv;
    }

    private static void applyScreenOnPhysicalLayoutApi31(
            RemoteViews rv,
            XiaomiRearScreenModel.RearPhysicalLayoutSpec spec) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        int px = TypedValue.COMPLEX_UNIT_PX;

        rv.setViewLayoutHeight(R.id.xiaomi_rear_title, spec.titleHeightPx(), px);
        rv.setViewLayoutMargin(R.id.xiaomi_rear_title, RemoteViews.MARGIN_END, spec.clockMarginEndPx(), px);

        rv.setViewLayoutHeight(R.id.xiaomi_rear_hero, spec.heroHeightPx(), px);
        rv.setViewLayoutMargin(R.id.xiaomi_rear_hero, RemoteViews.MARGIN_TOP, spec.heroMarginTopPx(), px);
        rv.setViewLayoutMargin(R.id.xiaomi_rear_hero, RemoteViews.MARGIN_END, spec.clockMarginEndPx(), px);

        rv.setViewLayoutHeight(R.id.xiaomi_rear_status_row, spec.statusRowHeightPx(), px);
        rv.setViewLayoutMargin(R.id.xiaomi_rear_status_row, RemoteViews.MARGIN_TOP, spec.statusRowMarginTopPx(), px);

        rv.setViewLayoutWidth(R.id.xiaomi_rear_refresh_btn, spec.refreshBtnWidthPx(), px);
        rv.setViewLayoutHeight(R.id.xiaomi_rear_refresh_btn, spec.refreshBtnHeightPx(), px);
        rv.setViewLayoutMargin(R.id.xiaomi_rear_refresh_btn, RemoteViews.MARGIN_START, spec.refreshBtnMarginStartPx(), px);
        rv.setViewLayoutWidth(R.id.xiaomi_rear_refresh_bg, spec.refreshBgSidePx(), px);
        rv.setViewLayoutHeight(R.id.xiaomi_rear_refresh_bg, spec.refreshBgSidePx(), px);
        rv.setViewLayoutWidth(R.id.xiaomi_rear_refresh_icon, spec.refreshIconSidePx(), px);
        rv.setViewLayoutHeight(R.id.xiaomi_rear_refresh_icon, spec.refreshIconSidePx(), px);

        rv.setViewLayoutWidth(R.id.xiaomi_rear_car_image, spec.carWidthPx(), px);
        rv.setViewLayoutHeight(R.id.xiaomi_rear_car_image, spec.carHeightPx(), px);
        rv.setViewLayoutMargin(R.id.xiaomi_rear_car_image, RemoteViews.MARGIN_BOTTOM, spec.carMarginBottomPx(), px);

        rv.setViewLayoutHeight(R.id.xiaomi_rear_button_row, spec.buttonRowHeightPx(), px);
        float pillRadiusPx = spec.slotCornerRadiusPx();
        for (int i = 0; i < SLOT_VIEW_IDS.length; i++) {
            SlotViewIds ids = SLOT_VIEW_IDS[i];
            rv.setViewLayoutHeight(ids.wrapId(), spec.buttonRowHeightPx(), px);
            if (i > 0) {
                rv.setViewLayoutMargin(ids.wrapId(), RemoteViews.MARGIN_START, spec.slotGapPx(), px);
            }
            rv.setViewOutlinePreferredRadius(ids.wrapId(), pillRadiusPx, px);
            rv.setViewOutlinePreferredRadius(ids.bgIdleId(), pillRadiusPx, px);
            rv.setViewOutlinePreferredRadius(ids.bgActiveId(), pillRadiusPx, px);
            rv.setViewOutlinePreferredRadius(ids.bgWarnId(), pillRadiusPx, px);
            rv.setViewOutlinePreferredRadius(ids.bgDimId(), pillRadiusPx, px);

            rv.setViewLayoutWidth(ids.dotActiveId(), spec.slotDotSidePx(), px);
            rv.setViewLayoutHeight(ids.dotActiveId(), spec.slotDotSidePx(), px);
            rv.setViewLayoutMargin(ids.dotActiveId(), RemoteViews.MARGIN_TOP, spec.slotDotMarginTopPx(), px);
            rv.setViewLayoutMargin(ids.dotActiveId(), RemoteViews.MARGIN_END, spec.slotDotMarginEndPx(), px);

            rv.setViewLayoutWidth(ids.dotWarnId(), spec.slotDotSidePx(), px);
            rv.setViewLayoutHeight(ids.dotWarnId(), spec.slotDotSidePx(), px);
            rv.setViewLayoutMargin(ids.dotWarnId(), RemoteViews.MARGIN_TOP, spec.slotDotMarginTopPx(), px);
            rv.setViewLayoutMargin(ids.dotWarnId(), RemoteViews.MARGIN_END, spec.slotDotMarginEndPx(), px);

            rv.setViewLayoutWidth(ids.iconId(), spec.slotIconSidePx(), px);
            rv.setViewLayoutHeight(ids.iconId(), spec.slotIconSidePx(), px);
        }
    }

    private static void bindSlotView(
            RemoteViews rv,
            int index,
            List<PhoneCockpitCard.TileModel> slots,
            Bitmap iconBitmap,
            boolean modelArmed,
            boolean showButtonBackground,
            CarAction pendingConfirm,
            SlotViewIds ids,
            PendingIntent clickIntent) {
        if (slots == null || index >= slots.size() || slots.get(index) == null) {
            rv.setViewVisibility(ids.wrapId(), View.GONE);
            return;
        }
        PhoneCockpitCard.TileModel tile = slots.get(index);
        boolean waitingSecond = pendingConfirm != null && tile.slotAction() == pendingConfirm;
        XiaomiRearScreenModel.SlotVisualState state =
                XiaomiRearScreenModel.resolveSlotVisualState(tile, modelArmed, waitingSecond);

        rv.setViewVisibility(ids.wrapId(), View.VISIBLE);
        rv.setViewVisibility(ids.bgIdleId(),
                XiaomiRearScreenModel.shouldShowSlotBackgroundLayer(
                        XiaomiRearScreenModel.SlotVisualState.READY_IDLE, state, showButtonBackground)
                        ? View.VISIBLE : View.GONE);
        rv.setViewVisibility(ids.bgActiveId(),
                XiaomiRearScreenModel.shouldShowSlotBackgroundLayer(
                        XiaomiRearScreenModel.SlotVisualState.ACTIVE, state, showButtonBackground)
                        ? View.VISIBLE : View.GONE);
        rv.setViewVisibility(ids.bgWarnId(),
                XiaomiRearScreenModel.shouldShowSlotBackgroundLayer(
                        XiaomiRearScreenModel.SlotVisualState.CONFIRM_WAIT, state, showButtonBackground)
                        ? View.VISIBLE : View.GONE);
        rv.setViewVisibility(ids.bgDimId(),
                XiaomiRearScreenModel.shouldShowSlotBackgroundLayer(
                        XiaomiRearScreenModel.SlotVisualState.DISABLED, state, showButtonBackground)
                        ? View.VISIBLE : View.GONE);

        rv.setViewVisibility(ids.dotActiveId(),
                state == XiaomiRearScreenModel.SlotVisualState.ACTIVE ? View.VISIBLE : View.GONE);
        rv.setViewVisibility(ids.dotWarnId(),
                state == XiaomiRearScreenModel.SlotVisualState.CONFIRM_WAIT ? View.VISIBLE : View.GONE);

        if (iconBitmap != null) {
            rv.setImageViewBitmap(ids.iconId(), iconBitmap);
            rv.setViewVisibility(ids.iconId(), View.VISIBLE);
        } else {
            rv.setViewVisibility(ids.iconId(), View.GONE);
        }

        rv.setOnClickPendingIntent(ids.wrapId(), clickIntent);
    }

    private static void bindPickerSlotView(
            RemoteViews rv,
            XiaomiRearScreenModel.NativePickerSlot pickerSlot,
            Bitmap iconBitmap,
            boolean showButtonBackground,
            SlotViewIds ids,
            PendingIntent clickIntent) {
        if (pickerSlot == null) {
            rv.setViewVisibility(ids.wrapId(), View.GONE);
            return;
        }
        XiaomiRearScreenModel.SlotVisualState state = pickerSlot.visualState();
        rv.setViewVisibility(ids.wrapId(), View.VISIBLE);
        rv.setViewVisibility(ids.bgIdleId(),
                XiaomiRearScreenModel.shouldShowSlotBackgroundLayer(
                        XiaomiRearScreenModel.SlotVisualState.READY_IDLE, state, showButtonBackground)
                        ? View.VISIBLE : View.GONE);
        rv.setViewVisibility(ids.bgActiveId(),
                XiaomiRearScreenModel.shouldShowSlotBackgroundLayer(
                        XiaomiRearScreenModel.SlotVisualState.ACTIVE, state, showButtonBackground)
                        ? View.VISIBLE : View.GONE);
        rv.setViewVisibility(ids.bgWarnId(), View.GONE);
        rv.setViewVisibility(ids.bgDimId(), View.GONE);
        rv.setViewVisibility(ids.dotActiveId(),
                state == XiaomiRearScreenModel.SlotVisualState.ACTIVE ? View.VISIBLE : View.GONE);
        rv.setViewVisibility(ids.dotWarnId(), View.GONE);

        if (iconBitmap != null) {
            rv.setImageViewBitmap(ids.iconId(), iconBitmap);
            rv.setViewVisibility(ids.iconId(), View.VISIBLE);
        } else {
            rv.setViewVisibility(ids.iconId(), View.GONE);
        }
        rv.setOnClickPendingIntent(ids.wrapId(), clickIntent);
    }

    private RemoteViews buildAodRemoteViews(
            String title,
            String heroLine,
            String subtitleLine,
            Bitmap carThumb,
            Bitmap lensRingsAodBitmap,
            XiaomiRearScreenModel.RearPhysicalLayoutSpec layoutSpec) {
        XiaomiRearScreenModel.RearPhysicalLayoutSpec safeSpec = layoutSpec == null
                ? XiaomiRearScreenModel.resolveRearPhysicalLayout(
                        XiaomiRearScreenModel.DEFAULT_REAR_WIDTH_PX,
                        XiaomiRearScreenModel.DEFAULT_REAR_HEIGHT_PX)
                : layoutSpec;
        RemoteViews rvAod = new RemoteViews(app.getPackageName(), R.layout.xiaomi_rear_card_aod);
        rvAod.setViewPadding(
                R.id.xiaomi_rear_aod_content_panel,
                safeSpec.padStartPx(),
                0,
                safeSpec.padEndPx(),
                0);
        rvAod.setTextViewText(R.id.xiaomi_rear_title, title);
        rvAod.setViewVisibility(R.id.xiaomi_rear_title, title.isEmpty() ? View.GONE : View.VISIBLE);
        rvAod.setTextViewTextSize(
                R.id.xiaomi_rear_title,
                TypedValue.COMPLEX_UNIT_PX,
                XiaomiRearScreenModel.recommendRearAodTitleTextSizePx(title, safeSpec));

        rvAod.setTextViewText(R.id.xiaomi_rear_hero, heroLine);
        rvAod.setTextViewTextSize(
                R.id.xiaomi_rear_hero,
                TypedValue.COMPLEX_UNIT_PX,
                XiaomiRearScreenModel.recommendRearAodHeroTextSizePx(heroLine, safeSpec));

        rvAod.setTextViewText(R.id.xiaomi_rear_subtitle, subtitleLine);
        rvAod.setTextViewTextSize(
                R.id.xiaomi_rear_subtitle,
                TypedValue.COMPLEX_UNIT_PX,
                XiaomiRearScreenModel.recommendRearAodSubtitleTextSizePx(subtitleLine, safeSpec));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            applyAodPhysicalLayoutApi31(rvAod, safeSpec);
        }

        if (lensRingsAodBitmap != null) {
            rvAod.setImageViewBitmap(R.id.xiaomi_rear_lens_rings, lensRingsAodBitmap);
            rvAod.setViewVisibility(R.id.xiaomi_rear_lens_rings, View.VISIBLE);
        } else {
            rvAod.setViewVisibility(R.id.xiaomi_rear_lens_rings, View.GONE);
        }
        if (carThumb != null) {
            rvAod.setImageViewBitmap(R.id.xiaomi_rear_car_image, carThumb);
            rvAod.setViewVisibility(R.id.xiaomi_rear_car_image, View.VISIBLE);
        } else {
            rvAod.setViewVisibility(R.id.xiaomi_rear_car_image, View.GONE);
        }
        return rvAod;
    }

    private static void applyAodPhysicalLayoutApi31(
            RemoteViews rvAod,
            XiaomiRearScreenModel.RearPhysicalLayoutSpec spec) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        int px = TypedValue.COMPLEX_UNIT_PX;
        rvAod.setViewLayoutWidth(R.id.xiaomi_rear_car_image, spec.aodCarWidthPx(), px);
        rvAod.setViewLayoutHeight(R.id.xiaomi_rear_car_image, spec.aodCarHeightPx(), px);

        rvAod.setViewLayoutHeight(R.id.xiaomi_rear_title, spec.aodTitleHeightPx(), px);
        rvAod.setViewLayoutMargin(R.id.xiaomi_rear_title, RemoteViews.MARGIN_TOP, spec.aodTitleMarginTopPx(), px);

        rvAod.setViewLayoutHeight(R.id.xiaomi_rear_hero, spec.aodHeroHeightPx(), px);
        rvAod.setViewLayoutMargin(R.id.xiaomi_rear_hero, RemoteViews.MARGIN_TOP, spec.aodHeroMarginTopPx(), px);

        rvAod.setViewLayoutHeight(R.id.xiaomi_rear_subtitle, spec.aodSubtitleHeightPx(), px);
        rvAod.setViewLayoutMargin(R.id.xiaomi_rear_subtitle, RemoteViews.MARGIN_TOP, spec.aodSubtitleMarginTopPx(), px);
    }

    private Bundle buildMirrorActionsBundle(
            List<PhoneCockpitCard.TileModel> slots,
            List<Bitmap> renderedSlotIcons,
            PendingIntent pi0,
            PendingIntent pi1,
            PendingIntent pi2,
            PendingIntent piRefresh,
            PendingIntent piSwitchVehicle) {
        Bundle b = new Bundle();
        PendingIntent[] intents = {pi0, pi1, pi2};
        String[] keys = {
                XiaomiRearScreenModel.ACTION_KEY_PREV,
                XiaomiRearScreenModel.ACTION_KEY_MAIN,
                XiaomiRearScreenModel.ACTION_KEY_NEXT
        };
        for (int i = 0; i < keys.length; i++) {
            PhoneCockpitCard.TileModel tile = i < slots.size() ? slots.get(i) : null;
            boolean isRefresh = XiaomiRearScreenModel.isRefreshTile(tile);
            boolean isSwitchVehicle = XiaomiRearScreenModel.isSwitchVehicleTile(tile);
            Bitmap bmp = i < renderedSlotIcons.size() ? renderedSlotIcons.get(i) : null;
            PendingIntent pi;
            if (isSwitchVehicle) {
                pi = piSwitchVehicle;
            } else if (tile != null && !isRefresh) {
                pi = intents[i];
            } else {
                pi = piRefresh;
            }
            String label = tile != null ? XiaomiRearScreenModel.formatSlotButtonText(tile, false) : "刷新";
            Icon icon;
            if (bmp != null && !bmp.isRecycled()) {
                icon = Icon.createWithBitmap(bmp);
            } else if (isSwitchVehicle) {
                icon = Icon.createWithResource(app, R.drawable.ic_rear_switch_vehicle);
            } else if (tile != null && !isRefresh && (tile.iconAction() != null || tile.slotAction() != null)) {
                CarAction iconAct = tile.iconAction() != null ? tile.iconAction() : tile.slotAction();
                int res = tile.unlockedIcon() ? R.drawable.ic_tile_unlocked : QuickTiles.iconFor(iconAct);
                icon = Icon.createWithResource(app, res);
            } else {
                icon = Icon.createWithResource(app, R.drawable.ic_rear_refresh);
            }
            b.putParcelable(keys[i], new Notification.Action.Builder(icon, label, pi).build());
        }
        return b;
    }

    private Bitmap resolveLensRingsBitmap(
            XiaomiRearScreenModel.LensGeometry geo,
            XiaomiRearScreenModel.LensRingsSpec spec,
            boolean aodLowPower) {
        if (geo == null || spec == null || !spec.isVisible()) {
            return null;
        }
        if (aodLowPower && !spec.hasAnyProgress()) {
            return null;
        }
        String key = geo.signature() + "|" + spec.signature();
        if (key.equals(cachedLensRingBitmapKey)) {
            Bitmap hit = aodLowPower ? cachedLensRingAodBitmap : cachedLensRingScreenOnBitmap;
            if (hit != null && !hit.isRecycled()) {
                return hit;
            }
        } else {
            cachedLensRingBitmapKey = key;
            cachedLensRingScreenOnBitmap = null;
            cachedLensRingAodBitmap = null;
        }

        Bitmap rendered = renderLensRingsStripBitmap(
                XiaomiRearScreenModel.LENS_RING_BMP_W_PX,
                XiaomiRearScreenModel.LENS_RING_BMP_H_PX,
                geo,
                spec,
                aodLowPower);
        if (aodLowPower) {
            cachedLensRingAodBitmap = rendered;
        } else {
            cachedLensRingScreenOnBitmap = rendered;
        }
        return rendered;
    }

    /**
     * Renders the left 33.0% transparent overlay bitmap containing neon EV (top camera) and Fuel
     * (bottom camera) percentage rings aligned to physical display cutout coordinates.
     */
    static Bitmap renderLensRingsStripBitmap(
            int bmpW,
            int bmpH,
            XiaomiRearScreenModel.LensGeometry geo,
            XiaomiRearScreenModel.LensRingsSpec spec,
            boolean aodLowPower) {
        Bitmap bmp = Bitmap.createBitmap(Math.max(1, bmpW), Math.max(1, bmpH), Bitmap.Config.ARGB_8888);
        if (geo == null || spec == null || !spec.isVisible()) {
            return bmp;
        }
        Canvas canvas = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        RectF oval = new RectF();

        float stripRatio = XiaomiRearScreenModel.LENS_RING_STRIP_WIDTH_RATIO;
        float displayAspect = geo.displayAspect() > 0.5f
                ? geo.displayAspect()
                : XiaomiRearScreenModel.DEFAULT_REAR_DISPLAY_ASPECT;
        float topCx = (geo.topCxRatio() / stripRatio) * bmpW;
        float topCy = geo.topCyRatio() * bmpH;
        float botCx = (geo.botCxRatio() / stripRatio) * bmpW;
        float botCy = geo.botCyRatio() * bmpH;
        // Pre-compensate horizontal oval radius for fitXY / MAML stretching into (stripRatio * displayW) x displayH
        // so the rendered ring on 904x572, 912x596, and 976x596 rear screens is 100.0% circular.
        float ry = geo.ringRadiusHeightRatio() * bmpH;
        float rx = (geo.ringRadiusHeightRatio() / (stripRatio * displayAspect)) * bmpW;
        float coreStroke = Math.max(2.4f, bmpH * 0.0142f);

        drawLensRingOnCanvas(canvas, p, oval, topCx, topCy, rx, ry, coreStroke, spec.topRing(), aodLowPower);
        drawLensRingOnCanvas(canvas, p, oval, botCx, botCy, rx, ry, coreStroke, spec.bottomRing(), aodLowPower);
        return bmp;
    }

    /**
     * Shared neon lens-ring renderer used 1:1 across MAML provider bitmaps, Shizuku direct rear
     * overlay, Stage Page 3 {@link XiaomiRearStagePageView}, and Studio {@link WearDialStudioDialog}.
     */
    static void drawLensRingOnCanvas(
            Canvas canvas,
            Paint paint,
            RectF scratchOval,
            float cx,
            float cy,
            float radius,
            float coreStrokeWidth,
            XiaomiRearScreenModel.LensRingArc arc,
            boolean aodLowPower) {
        drawLensRingOnCanvas(canvas, paint, scratchOval, cx, cy, radius, radius, coreStrokeWidth, arc, aodLowPower);
    }

    static void drawLensRingOnCanvas(
            Canvas canvas,
            Paint paint,
            RectF scratchOval,
            float cx,
            float cy,
            float rx,
            float ry,
            float coreStrokeWidth,
            XiaomiRearScreenModel.LensRingArc arc,
            boolean aodLowPower) {
        if (arc == null || (!arc.showTrack() && !arc.hasProgress()) || rx <= 2f || ry <= 2f) {
            return;
        }
        scratchOval.set(cx - rx, cy - ry, cx + rx, cy + ry);
        paint.setShader(null);

        if (arc.showTrack()) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(coreStrokeWidth * 0.84f);
            paint.setColor(aodLowPower ? 0x12FFFFFF : 0x26FFFFFF);
            canvas.drawOval(scratchOval, paint);
        }

        if (!arc.hasProgress()) {
            return;
        }

        int pct = Math.max(0, Math.min(100, arc.percent()));
        if (pct <= 0) {
            return;
        }
        float sweepDeg = pct >= 100
                ? 360f
                : Math.min(346f, Math.max(10f, 360f * (pct / 100f)));

        int glowOuterColor;
        int glowMidColor;
        int coreStartColor;
        int coreEndColor;
        int tipCoreColor;

        switch (arc.theme()) {
            case ELECTRIC_CHARGING -> {
                glowOuterColor = 0x4500F5D4;
                glowMidColor = 0x8A14B8A6;
                coreStartColor = aodLowPower ? 0xCC2DD4BF : 0xFF67E8F9;
                coreEndColor = aodLowPower ? 0xCC10B981 : 0xFF00F5D4;
                tipCoreColor = 0xFFE6FFFA;
            }
            case FUEL_AMBER -> {
                glowOuterColor = 0x48F59E0B;
                glowMidColor = 0x8CF59E0B;
                coreStartColor = aodLowPower ? 0xCCFBBF24 : 0xFFFFE066;
                coreEndColor = aodLowPower ? 0xCCF59E0B : 0xFFFF9F1C;
                tipCoreColor = 0xFFFFFBEB;
            }
            case LOW_ALERT -> {
                glowOuterColor = 0x52FF4D6D;
                glowMidColor = 0x96FF4D6D;
                coreStartColor = aodLowPower ? 0xFFFB7185 : 0xFFFF8A5B;
                coreEndColor = aodLowPower ? 0xFFE11D48 : 0xFFFF3B5C;
                tipCoreColor = 0xFFFFF1F2;
            }
            default -> {
                glowOuterColor = 0x422DD4BF;
                glowMidColor = 0x8410B981;
                coreStartColor = aodLowPower ? 0xCC2DD4BF : 0xFF5EEAD4;
                coreEndColor = aodLowPower ? 0xCC10B981 : 0xFF2EE59D;
                tipCoreColor = 0xFFECFDF5;
            }
        }

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);

        if (!aodLowPower) {
            paint.setStrokeWidth(coreStrokeWidth * 2.08f);
            paint.setColor(glowOuterColor);
            canvas.drawArc(scratchOval, -90f, sweepDeg, false, paint);

            paint.setStrokeWidth(coreStrokeWidth * 1.46f);
            paint.setColor(glowMidColor);
            canvas.drawArc(scratchOval, -90f, sweepDeg, false, paint);
        }

        paint.setStrokeWidth(coreStrokeWidth);
        paint.setColor(0xFFFFFFFF);
        paint.setAlpha(255);
        paint.setShader(new LinearGradient(
                cx - rx, cy - ry, cx + rx, cy + ry,
                coreStartColor, coreEndColor, Shader.TileMode.CLAMP));
        canvas.drawArc(scratchOval, -90f, sweepDeg, false, paint);
        paint.setShader(null);

        if (!aodLowPower && pct < 100) {
            double endRad = Math.toRadians(-90.0 + sweepDeg);
            float tx = cx + (float) Math.cos(endRad) * rx;
            float ty = cy + (float) Math.sin(endRad) * ry;
            paint.setStyle(Paint.Style.FILL);
            if (arc.theme() == XiaomiRearScreenModel.LensRingTheme.ELECTRIC_CHARGING) {
                paint.setColor(0x6600F5D4);
                canvas.drawCircle(tx, ty, coreStrokeWidth * 1.25f, paint);
            }
            paint.setColor(tipCoreColor);
            canvas.drawCircle(tx, ty, coreStrokeWidth * 0.50f, paint);
        }
    }

    private Map<String, Bitmap> resolveNightAdaptedOfficialControlIcons(
            Map<CarAction, BrandAdapter.Control> liveControls,
            boolean controlBusy) {
        if (app.brand == null || app.brand.readOnly() || app.widgets == null) {
            cachedIconsScope = "";
            cachedOfficialIconHashes.clear();
            cachedNightOfficialIconBitmaps.clear();
            return Map.of();
        }
        String scope = currentVehicleScope();
        boolean sameScope = scope.equals(cachedIconsScope);
        if (!sameScope) {
            cachedOfficialIconHashes.clear();
            cachedNightOfficialIconBitmaps.clear();
            cachedIconsScope = scope;
        }

        Map<String, CarImage.Packaged> extracted = app.widgets.retainedDisplayControlIconsReuseTheme(
                (liveControls == null || liveControls.isEmpty()) ? app.widgets.resolve() : liveControls);
        Map<String, String> incomingHashes = new LinkedHashMap<>();
        for (Map.Entry<String, CarImage.Packaged> entry : extracted.entrySet()) {
            CarImage.Packaged pkg = entry.getValue();
            if (pkg != null && !pkg.hash().isEmpty() && !pkg.chunks().isEmpty()) {
                incomingHashes.put(entry.getKey(), pkg.hash());
            }
        }

        boolean refreshingOrBusy = controlBusy || app.widgets.isPrimaryCarImageRefreshing();
        Map<String, String> targetHashes = PhoneCockpitCard.mergeControlIconHashesForFrame(
                scope,
                false,
                cachedIconsScope,
                Boolean.FALSE,
                cachedOfficialIconHashes,
                incomingHashes,
                refreshingOrBusy);

        cachedOfficialIconHashes.keySet().retainAll(targetHashes.keySet());
        cachedNightOfficialIconBitmaps.keySet().retainAll(targetHashes.keySet());

        for (Map.Entry<String, String> entry : targetHashes.entrySet()) {
            String actionId = entry.getKey();
            String wantedHash = entry.getValue();
            Bitmap existing = cachedNightOfficialIconBitmaps.get(actionId);
            if (wantedHash.equals(cachedOfficialIconHashes.get(actionId))
                    && existing != null && !existing.isRecycled()) {
                continue;
            }
            CarImage.Packaged pkg = extracted.get(actionId);
            if (pkg == null) continue;
            Bitmap decoded = decodePackagedSoftwarePng(pkg);
            if (decoded != null) {
                Bitmap nightReady = ControlIcons.adaptContrast(decoded, false);
                if (nightReady.getConfig() != Bitmap.Config.ARGB_8888) {
                    nightReady = nightReady.copy(Bitmap.Config.ARGB_8888, false);
                }
                cachedOfficialIconHashes.put(actionId, wantedHash);
                cachedNightOfficialIconBitmaps.put(actionId, nightReady);
            }
        }
        return cachedNightOfficialIconBitmaps.isEmpty() ? Map.of() : Map.copyOf(cachedNightOfficialIconBitmaps);
    }

    private static Bitmap decodePackagedSoftwarePng(CarImage.Packaged packaged) {
        if (packaged == null || packaged.chunks().isEmpty()) return null;
        try {
            byte[] png = Base64.getDecoder().decode(String.join("", packaged.chunks()));
            if (png.length == 0) return null;
            Bitmap raw = BitmapFactory.decodeByteArray(png, 0, png.length);
            if (raw == null) return null;
            return raw.getConfig() == Bitmap.Config.HARDWARE
                    ? raw.copy(Bitmap.Config.ARGB_8888, false)
                    : raw;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    Bitmap renderSlotIconBitmap(
            PhoneCockpitCard.TileModel tile,
            Map<String, Bitmap> officialIcons,
            XiaomiRearScreenModel.SlotVisualState state) {
        boolean showLabels = currentEnhancementOptions().showButtonLabels();
        boolean waitingSecond = state == XiaomiRearScreenModel.SlotVisualState.CONFIRM_WAIT;
        return renderSlotIconBitmap(tile, officialIcons, state, showLabels, waitingSecond);
    }

    Bitmap renderSlotIconBitmap(
            PhoneCockpitCard.TileModel tile,
            Map<String, Bitmap> officialIcons,
            XiaomiRearScreenModel.SlotVisualState state,
            boolean showLabels,
            boolean waitingSecondTap) {
        int side = XiaomiRearScreenModel.SLOT_ICON_SIDE_PX;
        Bitmap out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        if (tile == null) return out;
        Canvas canvas = new Canvas(out);
        int alpha = state == XiaomiRearScreenModel.SlotVisualState.DISABLED ? 110 : 255;

        boolean isRefresh = XiaomiRearScreenModel.isRefreshTile(tile);
        boolean isSwitchVehicle = XiaomiRearScreenModel.isSwitchVehicleTile(tile);
        boolean isVirtualSlot = isRefresh || isSwitchVehicle;
        Bitmap official = (!isVirtualSlot && officialIcons != null && tile.slotAction() != null)
                ? officialIcons.get(tile.slotAction().id)
                : null;
        if (official == null && !isVirtualSlot && officialIcons != null && tile.iconAction() != null) {
            official = officialIcons.get(tile.iconAction().id);
        }
        boolean hasOfficial = official != null
                && !official.isRecycled()
                && official.getWidth() > 0
                && official.getHeight() > 0;

        float iconBoxTop = showLabels ? 1f : 0f;
        float iconBoxHeight = showLabels ? (side * 0.64f) : side;

        if (!isVirtualSlot && PhoneCockpitCard.shouldUseOfficialControlIcon(tile, hasOfficial)) {
            float avail = (showLabels ? iconBoxHeight : (side - 4f));
            float scale = Math.min(avail / official.getWidth(), avail / official.getHeight());
            float dw = official.getWidth() * scale;
            float dh = official.getHeight() * scale;
            float left = (side - dw) * 0.5f;
            float top = iconBoxTop + (iconBoxHeight - dh) * 0.5f;
            Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            bmpPaint.setAlpha(alpha);
            canvas.drawBitmap(official, null, new RectF(left, top, left + dw, top + dh), bmpPaint);
        } else {
            int fallbackRes;
            if (isRefresh) {
                fallbackRes = R.drawable.ic_rear_refresh;
            } else if (isSwitchVehicle) {
                fallbackRes = R.drawable.ic_rear_switch_vehicle;
            } else if (tile.unlockedIcon()) {
                fallbackRes = R.drawable.ic_tile_unlocked;
            } else {
                CarAction iconAct = tile.iconAction() == null ? tile.slotAction() : tile.iconAction();
                fallbackRes = iconAct == null ? R.drawable.ic_garage : QuickTiles.iconFor(iconAct);
            }
            Drawable d = app.getDrawable(fallbackRes);
            if (d != null) {
                Drawable copy = d.mutate();
                int tintRgb = state == XiaomiRearScreenModel.SlotVisualState.CONFIRM_WAIT ? 0xFFFFFBEB : 0xFFFFFFFF;
                copy.setColorFilter(new PorterDuffColorFilter(tintRgb, PorterDuff.Mode.SRC_IN));
                copy.setAlpha(alpha);
                if (showLabels) {
                    int iconSide = Math.round(iconBoxHeight - 2f);
                    int left = (side - iconSide) / 2;
                    int top = Math.round(iconBoxTop + 1f);
                    copy.setBounds(left, top, left + iconSide, top + iconSide);
                } else {
                    int inset = 5;
                    copy.setBounds(inset, inset, side - inset, side - inset);
                }
                copy.draw(canvas);
            }
        }

        if (showLabels) {
            boolean twoWheel = app.brand != null && app.brand.isTwoWheel();
            String micro = XiaomiRearEnhancementPolicy.formatMicroSlotLabel(tile, twoWheel, waitingSecondTap);
            if (!micro.isEmpty()) {
                Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
                tp.setFakeBoldText(true);
                tp.setColor(state == XiaomiRearScreenModel.SlotVisualState.CONFIRM_WAIT ? 0xFFFFE066 : 0xF2FFFFFF);
                tp.setAlpha(alpha);
                float textSize = 16.5f;
                tp.setTextSize(textSize);
                float maxW = side - 2f;
                while (textSize > 11.5f && tp.measureText(micro) > maxW) {
                    textSize -= 0.5f;
                    tp.setTextSize(textSize);
                }
                float tw = tp.measureText(micro);
                canvas.drawText(micro, (side - tw) * 0.5f, side - 3.5f, tp);
            }
        }
        return out;
    }

    Bitmap renderNativePickerSlotBitmap(XiaomiRearScreenModel.NativePickerSlot pickerSlot) {
        int side = XiaomiRearScreenModel.SLOT_ICON_SIDE_PX;
        Bitmap out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        if (pickerSlot == null) return out;
        Canvas canvas = new Canvas(out);
        boolean isCancel = pickerSlot.cancelSlot() || pickerSlot.vehicle() == null;
        boolean isActive = !isCancel && pickerSlot.vehicle().active();
        boolean isTwoWheel = !isCancel && pickerSlot.vehicle().isTwoWheel();

        int iconRes = isCancel
                ? R.drawable.ic_key_close
                : (isTwoWheel ? R.drawable.ic_rear_vehicle_scooter : R.drawable.ic_rear_vehicle_car);
        Drawable d = app.getDrawable(iconRes);
        float iconBoxHeight = side * 0.60f;
        if (d != null) {
            Drawable copy = d.mutate();
            int tint = isCancel ? 0xCCF8FAFC : (isActive ? 0xFF6EE7B7 : 0xFFFFFFFF);
            copy.setColorFilter(new PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN));
            int iconSide = Math.round(iconBoxHeight - 3f);
            int left = (side - iconSide) / 2;
            int top = 2;
            copy.setBounds(left, top, left + iconSide, top + iconSide);
            copy.draw(canvas);
        }

        String label = pickerSlot.label() == null ? "" : pickerSlot.label().trim();
        if (!label.isEmpty()) {
            Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
            tp.setFakeBoldText(true);
            tp.setColor(isCancel ? 0xCCF1F5F9 : (isActive ? 0xFFECFDF5 : 0xFFFFFFFF));
            float textSize = 15.5f;
            tp.setTextSize(textSize);
            float maxW = side - 2f;
            while (textSize > 10.5f && tp.measureText(label) > maxW) {
                textSize -= 0.5f;
                tp.setTextSize(textSize);
            }
            float tw = tp.measureText(label);
            canvas.drawText(label, (side - tw) * 0.5f, side - 4.0f, tp);
        }
        return out;
    }

    private Bitmap resolveScaledSoftwareCarThumbnail(WearDialConfig.CarMode carMode) {
        if (carMode == null || carMode.disablesCarImage()) return null;
        String brandId = app.brand == null ? "GALAXY" : app.brand.id;
        String vehicleId = app.activeVehicleId();
        String scope = currentVehicleScope();
        CustomCarImageStore store = app.customCarImages();

        byte[] pngBytes = null;
        String candidateKey = null;
        boolean isCustom = false;

        if (carMode == WearDialConfig.CarMode.CUSTOM && store != null
                && store.hasCustomImageForVehicle(vehicleId, brandId)) {
            File f = store.fileForVehicle(vehicleId, brandId);
            candidateKey = "custom:" + scope + ":" + f.lastModified() + ":" + f.length();
            if (candidateKey.equals(cachedThumbKey) && cachedThumbBitmap != null && !cachedThumbBitmap.isRecycled()) {
                return cachedThumbBitmap;
            }
            pngBytes = store.readCustomPngBytesForVehicle(vehicleId, brandId);
            isCustom = pngBytes != null && pngBytes.length > 0;
        }

        if (pngBytes == null || pngBytes.length == 0) {
            CarImage.Packaged official = app.cockpitOfficialCarImage();
            if (official != null) {
                candidateKey = "auto:" + scope + ":" + official.hash();
                if (candidateKey.equals(cachedThumbKey) && cachedThumbBitmap != null && !cachedThumbBitmap.isRecycled()) {
                    return cachedThumbBitmap;
                }
                pngBytes = app.officialWidgetCarPngBytes();
            }
        }

        if (pngBytes == null || pngBytes.length == 0) {
            return null;
        }

        Bitmap raw = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.length);
        if (raw == null || raw.getWidth() <= 0 || raw.getHeight() <= 0) return null;

        Bitmap software = raw.getConfig() == Bitmap.Config.HARDWARE
                ? raw.copy(Bitmap.Config.ARGB_8888, false)
                : raw;
        if (isCustom) {
            Bitmap trimmed = CarImage.trimTransparent(software, 4, 4);
            if (trimmed != null) {
                software = trimmed;
            }
        }

        float ratio = Math.min(
                XiaomiRearScreenModel.CAR_THUMB_MAX_W_PX / (float) software.getWidth(),
                XiaomiRearScreenModel.CAR_THUMB_MAX_H_PX / (float) software.getHeight());
        Bitmap scaled;
        if (ratio < 1f) {
            int tw = Math.max(1, Math.round(software.getWidth() * ratio));
            int th = Math.max(1, Math.round(software.getHeight() * ratio));
            scaled = Bitmap.createScaledBitmap(software, tw, th, true);
        } else if (software.getConfig() != Bitmap.Config.ARGB_8888) {
            scaled = software.copy(Bitmap.Config.ARGB_8888, false);
        } else {
            scaled = software;
        }

        cachedThumbKey = candidateKey;
        cachedThumbBitmap = scaled;
        cachedDominantColor = sampleVibrantColor(scaled);
        return scaled;
    }

    private Bitmap resolveBackgroundFrame(XiaomiRearScreenModel.BackgroundStyle style, int seedColor) {
        XiaomiRearScreenModel.BackgroundStyle effective = style == null
                ? XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW
                : style;
        if (effective == XiaomiRearScreenModel.BackgroundStyle.PURE_OLED) {
            return null;
        }
        int effectiveSeed = effective == XiaomiRearScreenModel.BackgroundStyle.CAR_PALETTE
                ? seedColor
                : 0xFF0D6EFD;
        if (cachedBgBitmap != null && !cachedBgBitmap.isRecycled()
                && cachedBgStyle == effective && cachedBgSeedColor == effectiveSeed) {
            return cachedBgBitmap;
        }
        Bitmap bmp = renderRearBackdropBitmap(
                XiaomiRearScreenModel.BG_FRAME_W_PX,
                XiaomiRearScreenModel.BG_FRAME_H_PX,
                effective,
                effectiveSeed);
        cachedBgStyle = effective;
        cachedBgSeedColor = effectiveSeed;
        cachedBgBitmap = bmp;
        return bmp;
    }

    static Bitmap renderRearBackdropBitmap(
            int w,
            int h,
            XiaomiRearScreenModel.BackgroundStyle style,
            int seedColor) {
        Bitmap bmp = Bitmap.createBitmap(Math.max(1, w), Math.max(1, h), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        if (style == XiaomiRearScreenModel.BackgroundStyle.PURE_OLED) {
            canvas.drawColor(0xFF05070B);
            return bmp;
        }
        int effectiveSeed = style == XiaomiRearScreenModel.BackgroundStyle.CAR_PALETTE
                ? seedColor
                : 0xFF0D6EFD;
        float[] hsv = new float[3];
        Color.colorToHSV(effectiveSeed, hsv);
        int topColor = Color.HSVToColor(new float[]{hsv[0], Math.min(0.60f, hsv[1]), 0.06f});
        int baseColor = Color.HSVToColor(new float[]{hsv[0], Math.min(0.68f, hsv[1]), 0.14f});

        Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        basePaint.setAlpha(255);
        basePaint.setShader(new LinearGradient(0, 0, 0, h, topColor, baseColor, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, basePaint);

        int glowMain = Color.HSVToColor(175, new float[]{hsv[0], Math.max(0.52f, hsv[1]), 0.70f});
        int glowAccent = Color.HSVToColor(140, new float[]{(hsv[0] + 44f) % 360f, 0.52f, 0.76f});

        Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        glowPaint.setAlpha(255);
        glowPaint.setShader(new RadialGradient(
                w * 0.45f, h * 1.04f, h * 0.90f,
                new int[]{glowMain, Color.TRANSPARENT},
                new float[]{0f, 1f},
                Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, glowPaint);

        glowPaint.setShader(new RadialGradient(
                w * 0.88f, h * 0.94f, h * 0.72f,
                new int[]{glowAccent, Color.TRANSPARENT},
                new float[]{0f, 1f},
                Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, glowPaint);
        return bmp;
    }

    static int sampleVibrantColor(Bitmap bmp) {
        if (bmp == null || bmp.getWidth() <= 0 || bmp.getHeight() <= 0) return 0xFF0D6EFD;
        int stepX = Math.max(1, bmp.getWidth() / 16);
        int stepY = Math.max(1, bmp.getHeight() / 12);
        float bestScore = -1f;
        int bestColor = 0xFF0D6EFD;
        float[] hsv = new float[3];
        long sumR = 0, sumG = 0, sumB = 0, opaqueCount = 0;

        for (int y = 0; y < bmp.getHeight(); y += stepY) {
            for (int x = 0; x < bmp.getWidth(); x += stepX) {
                int px = bmp.getPixel(x, y);
                if (Color.alpha(px) < 140) continue;
                opaqueCount++;
                sumR += Color.red(px);
                sumG += Color.green(px);
                sumB += Color.blue(px);
                Color.colorToHSV(px, hsv);
                if (hsv[1] >= 0.22f && hsv[2] >= 0.18f && hsv[2] <= 0.94f) {
                    float score = hsv[1] * (0.5f + 0.5f * hsv[2]);
                    if (score > bestScore) {
                        bestScore = score;
                        bestColor = px;
                    }
                }
            }
        }
        if (bestScore > 0f) return bestColor;
        if (opaqueCount > 0) {
            int avgLum = (int) ((sumR + sumG + sumB) / (3 * opaqueCount));
            return avgLum > 160 ? 0xFF3B82F6 : 0xFF1E40AF;
        }
        return 0xFF0D6EFD;
    }

    List<XiaomiRearScreenModel.RearSlotOption> selectableSlotOptionsForCurrentVehicle() {
        PhoneCockpitCard.Model model = compileCurrentCockpitModel();
        VehicleType vt = app.brand == null ? VehicleType.CAR : app.brand.vehicleType();
        return XiaomiRearScreenModel.buildSelectableSlotOptions(
                vt, model == null ? null : model.tiles(), hasMultipleSwitchableVehicles());
    }

    List<CarAction> selectableActionsForCurrentVehicle() {
        return XiaomiRearScreenModel.RearSlotOption.extractActions(selectableSlotOptionsForCurrentVehicle());
    }
}
