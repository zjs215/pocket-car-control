package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.wear.WearDeviceClassifier;

import android.app.Application;
import android.appwidget.AppWidgetManager;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.otrong.carcontrol.appearance.ThemeConfig;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.appearance.WearThemeSync;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.Set;

public final class GarageApp extends Application {
    final OfficialKeyNotifications galaxyKeyNotifications = new OfficialKeyNotifications();
    final FeedbackDiagnosticProbes diagnosticProbes = new FeedbackDiagnosticProbes();
    static final String DEFAULT_VEHICLE_NAME = "我的座驾";
    private static final String TAG = "GarageApp";
    private static final DateTimeFormatter OFFICIAL_STATUS_TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm");
    private static final String ARMED_CARD_ID = "armedCardId";
    private static final String ARMED_BRAND = "armedBrand";
    private static final String ARMED_PACK_VERSION = "armedPackVersion";
    private static final String ARMED_PACK_SHA256 = "armedPackSha256";
    private static final String VEHICLE_NAME_KEY = "vehicleName";
    private static final String PHONE_THEME_KEY = "phoneTheme";
    private static final String PHONE_THEME_DEFAULT_MIGRATED = "phoneThemeSystemDefaultMigrated";
    private static final String HIDE_FROM_RECENTS_KEY = "hideFromRecents";
    private static final String COLOROS_KEEPALIVE_CONFIRMED_KEY = "colorOsKeepAliveConfirmed";
    private static final String QUICK_TILES_ENABLED_KEY = "quickTilesEnabled";
    private static final String WEARABLE_THEME_KEY = "wearableTheme";
    private static final String THEME_FOLLOW_KEY = "wearableThemeFollowToken";
    private static final String THEME_RETRY_KEY = "wearableThemeRetryToken";
    private static final String BAND_DISPLAY_REV = "bandDisplayRevision";
    private static final String BAND_DISPLAY_TWO_PAGE = "bandDisplayTwoPage";
    private static final String HAPTICS_ENABLED_KEY = "wearableHapticsEnabled";
    private static final String TRIGGER_MODE_KEY = "wearableTriggerMode";
    private static final String AUTO_EXIT_SECONDS_KEY = "wearableAutoExitSeconds";
    static final String TRIGGER_DIALOG = BandMessage.TRIGGER_DIALOG;
    static final String TRIGGER_LONG_PRESS = BandMessage.TRIGGER_LONG_PRESS;
    static final int DEFAULT_AUTO_EXIT_SECONDS = 10;
    static final int MIN_AUTO_EXIT_SECONDS = 10;
    static final int MAX_AUTO_EXIT_SECONDS = 60;
    static final int MAX_VEHICLE_NAME_LENGTH = 10;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService ioExecutor =
            java.util.concurrent.Executors.newFixedThreadPool(2, runnable -> {
                Thread thread = new Thread(runnable, "garage-io");
                thread.setDaemon(true);
                return thread;
            });

    java.util.concurrent.ExecutorService ioExecutor() {
        return ioExecutor;
    }
    static final long CROSS_VEHICLE_VOICE_READY_WAIT_MS = 2_500L;
    private record PendingCrossVehicleVoice(
            String targetVehicleId,
            VoiceIngress.Accepted accepted,
            Runnable timeoutCallback) {}
    private final VoiceIngress voiceIngress = new VoiceIngress(this::miHomeCustomRules);
    private PendingCrossVehicleVoice pendingCrossVehicleVoice;
    private int widgetGeneration;
    BrandConfig brand = BrandConfig.GALAXY;
    GalaxyWidgets widgets;
    WearLink link;
    ActionRouter actions;
    TripAssist trip;
    MiHomeVoiceStatus miHomeVoiceStatus;
    private MiHomeCustomCommands miHomeCustomCommands;
    private GalaxyProximity carKey;
    LynkKeyAutomation lynkKey;
    GenericKeyAutomation genericKey;
    private SharedPreferences prefs;
    final KeyJourneyHistory keyJourneys = new KeyJourneyHistory();
    final MultiVehicleKeyStandbyRouter multiVehicleKeyStandby = new MultiVehicleKeyStandbyRouter();
    private boolean standbyPausedForSession;
    private VehicleProfileStore vehicleProfiles;
    private WearDialConfig wearDialConfig;
    private CustomCarImageStore customCarImages;
    private CrashRecoveryStore crashRecovery;
    LearnedExecutionStore learnedExecution;
    private volatile OfficialAppUpgradeDetector.UpgradeAlert activeOfficialUpgradeAlert;
    private Boolean lastObservedVehiclePlugged;
    GalaxyWashMode washMode;
    private ModuleSettings modules;
    private Runnable observer;
    private Runnable keyTelemetryObserver;
    private final Runnable wearReplyUiUpdate = () -> {
        if (observer != null) observer.run();
    };
    private final Runnable keyTelemetryUiUpdate = this::deliverKeyTelemetryUiUpdate;
    private static final long STANDBY_SCAN_CACHE_TTL_MS = 3_000L;
    private List<MultiVehicleKeyStandbyRouter.StandbyCandidate> cachedAuxStandbyCandidates;
    private Set<String> cachedAuxFleetAudioAddresses;
    private long cachedAuxStandbyAtElapsedMs = -1L;
    private boolean screenVisible;
    private boolean serviceRunning;
    private boolean voiceListenerConnected;
    private String vehicleName = DEFAULT_VEHICLE_NAME;
    private ThemeConfig phoneTheme = ThemeConfig.CLASSIC_SYSTEM;
    private ThemeConfig wearableTheme = ThemeConfig.CLASSIC_SYSTEM;
    private String themeFollowToken = "";
    private String themeRetryToken = "";
    private ThemeAssetReplies themeAssetReplies;
    private final WearThemeSyncStatus themeSync = new WearThemeSyncStatus();
    private final Runnable expireThemeSync = this::expireThemeSyncDevices;
    private BandDisplay bandDisplay = BandDisplay.INITIAL;
    private boolean wearableHaptics = true;
    private String wearableTriggerMode = TRIGGER_DIALOG;
    private int wearableAutoExitSeconds = DEFAULT_AUTO_EXIT_SECONDS;
    // Invalidate open phone prompts even when authorization is revoked and restored on the same card.
    private long authorizationGeneration;

    private int armedCardId = AppWidgetManager.INVALID_APPWIDGET_ID;
    private final ControlPolicy.SetupGrace setupGrace = new ControlPolicy.SetupGrace(
            main::postDelayed, main::removeCallbacks, this::onSetupDisarmGraceExpired);
    record UiEvent(long time, String title, String detail, boolean warning) {}
    private final UiEventLog uiEvents = new UiEventLog(
            flush -> main.postDelayed(flush, 5_000), this::saveUiEvents);
    private String observedLink = "";
    private String observedBlock = "";
    private String observedWindowBlock = "";
    private static final long CAR_IMAGE_LOG_DEDUP_MS = 60_000L;
    private boolean loggedMissingCarImage;
    private String lastLoggedCarImageKey = "";
    private long lastLoggedCarImageAtMs;
    private String lastResult = "";
    private String oppoTestResult = "";
    private XiaomiRearCardController xiaomiRearCard;
    private PhoneWatchSelfUpdateCoordinator watchSelfUpdate;

    static boolean isPrimaryApplicationProcess(String packageName, String processName) {
        if (packageName == null || packageName.isEmpty()) return true;
        if (processName == null || processName.isEmpty()) return true;
        return packageName.equals(processName);
    }

    @Override public void onCreate() {
        super.onCreate();
        if (!isPrimaryApplicationProcess(getPackageName(), Application.getProcessName())) {
            return;
        }
        prefs = getSharedPreferences("garage", MODE_PRIVATE);
        learnedExecution = LearnedExecutionStore.fromSharedPreferences(prefs);
        crashRecovery = new CrashRecoveryStore(this);
        crashRecovery.installGlobalHandler(BuildConfig.VERSION_NAME, Build.VERSION.SDK_INT,
                () -> modules == null ? "" : modules.brand().id);
        wearDialConfig = new WearDialConfig(prefs);
        customCarImages = new CustomCarImageStore(this);
        washMode = new GalaxyWashMode(prefs);
        lynkKey = new LynkKeyAutomation(this, prefs);
        genericKey = new GenericKeyAutomation(this, prefs);
        modules = new ModuleSettings(prefs);
        brandPacks = new BrandPackStore(this);
        loadExternalBrands();
        vehicleProfiles = new VehicleProfileStore(prefs, lynkPlanPreferences(), genericPlanPreferences());
        long startupNowMs = System.currentTimeMillis();
        vehicleProfiles.migrateFromV1IfNeeded(brandOptions(), customCarImages, startupNowMs);
        vehicleProfiles.reconcileActiveBrand(modules, brandOptions(), startupNowMs);
        miHomeVoiceStatus = new MiHomeVoiceStatus(prefs);
        miHomeCustomCommands = new MiHomeCustomCommands(prefs);
        smartAlerts = new SmartVehicleAlerts(this, prefs, main);
        vehicleName = normalizeVehicleName(prefs.getString(VEHICLE_NAME_KEY, DEFAULT_VEHICLE_NAME));
        ThemeConfig savedWearableTheme = ThemeConfig.parse(prefs.getString(WEARABLE_THEME_KEY, ""));
        if (savedWearableTheme != null) wearableTheme = savedWearableTheme;
        themeFollowToken = prefs.getString(THEME_FOLLOW_KEY, "");
        themeRetryToken = prefs.getString(THEME_RETRY_KEY, "");
        if (!WearThemeSync.validToken(themeRetryToken)) themeRetryToken = "";
        if (wearableTheme.online() != null && !WearThemeSync.validToken(themeFollowToken)) {
            themeFollowToken = UUID.randomUUID().toString();
            prefs.edit().putString(THEME_FOLLOW_KEY, themeFollowToken).apply();
        }
        ThemeConfig savedPhoneTheme = ThemeConfig.parse(prefs.getString(PHONE_THEME_KEY, ""));
        if (!prefs.getBoolean(PHONE_THEME_DEFAULT_MIGRATED, false)) {
            // Older versions saved the classic phone theme with a preset schedule and hid its mode.
            if (ThemeConfig.CLASSIC.equals(savedPhoneTheme)) savedPhoneTheme = ThemeConfig.CLASSIC_SYSTEM;
            // Preserve a previously shared choice from versions with only a wearable theme key.
            if (!prefs.contains(PHONE_THEME_KEY)) savedPhoneTheme = savedWearableTheme;
            var edit = prefs.edit().putBoolean(PHONE_THEME_DEFAULT_MIGRATED, true);
            if (savedPhoneTheme != null) edit.putString(PHONE_THEME_KEY, savedPhoneTheme.encode());
            edit.apply();
        }
        if (savedPhoneTheme != null) phoneTheme = savedPhoneTheme;
        bandDisplay = new BandDisplay(prefs.getBoolean(BAND_DISPLAY_TWO_PAGE, false), prefs.getLong(BAND_DISPLAY_REV, 0));
        wearableHaptics = prefs.getBoolean(HAPTICS_ENABLED_KEY, true);
        ExternalAutomationManager.syncComponentEnabled(this, prefs);
        wearableTriggerMode = BandMessage.normalizeTrigger(prefs.getString(TRIGGER_MODE_KEY, TRIGGER_DIALOG));
        wearableAutoExitSeconds = normalizeAutoExitSeconds(prefs.getInt(AUTO_EXIT_SECONDS_KEY, DEFAULT_AUTO_EXIT_SECONDS));
        List<UiEvent> savedEvents = new ArrayList<>();
        try {
            JSONArray saved = new JSONArray(prefs.getString("uiEvents", "[]"));
            for (int i = Math.max(0, saved.length() - UiEventLog.LIMIT); i < saved.length(); i++) {
                JSONObject entry = saved.getJSONObject(i);
                savedEvents.add(new UiEvent(entry.getLong("time"), entry.getString("title"),
                        entry.optString("detail"), entry.optBoolean("warning")));
            }
        } catch (JSONException invalid) {
            savedEvents.clear();
        }
        brand = modules.brand();
        link = new WearLink(this, prefs, main, this::onBandMessage, this::onWearDisconnected, this::changed, this::note);
        boolean hasMiWearService = !XiaomiLink.resolveWearableServicePackage(getPackageManager()).isEmpty();
        boolean prunedObsoleteEvents = savedEvents.removeIf(event ->
                XiaomiLink.isObsoletePersistedWarning(event, link.deviceMode(), hasMiWearService));
        uiEvents.restore(savedEvents);
        if (prunedObsoleteEvents) saveUiEvents(savedEvents);
        ProcessExitDiagnostics.inspectOnStartup(this, prefs,
                (title, detail) -> appendEvent(title, detail, true));
        actions = new ActionRouter(this, prefs, main);
        trip = new TripAssist(this, main);
        watchSelfUpdate = new PhoneWatchSelfUpdateCoordinator(this, prefs, main,
                new PhoneWatchSelfUpdateCoordinator.Host() {
                    @Override public WearDeviceMode wearDeviceMode() { return GarageApp.this.wearDeviceMode(); }
                    @Override public WearVersionTracker.Snapshot wearVersionSnapshot() { return GarageApp.this.wearVersionSnapshot(); }
                    @Override public boolean isCarControlBusy() {
                        return actions == null || actions.busyForRelay();
                    }
                    @Override public void sendToWatchSpp(WearTransport.Session targetSession, String jsonFrame) {
                        if (targetSession == null || targetSession.transport() != ModuleRegistry.Wear.SPP) return;
                        link.send(targetSession, jsonFrame, () -> {
                            if (diagnosticProbes != null) {
                                diagnosticProbes.wearWireRing().recordOutbound(
                                        System.currentTimeMillis(), targetSession,
                                        BandMessage.WATCH_UPDATE_OFFER_TYPE, "watchApkOffer");
                            }
                        }, ignored -> {});
                    }
                    @Override public void broadcastToAllWatchSpp(String jsonFrame) {
                        link.broadcastToWatchSpp(jsonFrame);
                    }
                    @Override public void recordUiEvent(String title, String detail, boolean warning) {
                        appendEvent(title, detail, warning);
                    }
                    @Override public void onStateChanged() {
                        changed();
                    }
                });
        xiaomiRearCard = new XiaomiRearCardController(this, main);
        main.post(this::tryResumeWearCommunication);
        if (modules.hasBrand()) {
            widgets = createWidgets();
            restoreControlAuthorization();
            QuickTiles.syncComponentsEnabled(this);
            main.post(this::tryResumeKeyMonitoring);
        } else {
            QuickTiles.syncComponentsEnabled(this);
        }
        main.post(this::syncNotificationListener);
        main.post(() -> {
            if (crashRecovery != null) {
                crashRecovery.consumePendingStartupNotice(
                        prefs, System.currentTimeMillis(), (title, detail) -> note(title, detail, true));
            }
        });
        syncRestartReceiver();
        trip.reload();
        smartAlerts().syncManifestReceiver();
    }

    private GalaxyWidgets createWidgets() {
        int generation = ++widgetGeneration;
        var host = ModuleRegistry.openBrand(brand, this, prefs, main, id -> {
            if (generation == widgetGeneration) onWidgetChange(id);
        });
        host.setImmediateParsePolicy(() -> ControlPolicy.shouldParseWidgetImmediately(
                screenVisible,
                host.isConfiguring(),
                hasDeferredControlAuthorization() || hasTransientSetupAuthorizationHold(),
                link != null && link.hasActiveWearSessions(),
                QuickTiles.hasListeningTiles() || (xiaomiRearCard != null && xiaomiRearCard.isActive()),
                (actions != null && actions.hasPendingWidgetObservation()) || pendingCrossVehicleVoice != null));
        syncActiveVehicleWidgetSlotPolicy(host);
        host.setAntiCrossoverCacheWriteGate((card, reading) -> {
            VehicleProfile currentVeh = activeVehicleProfile();
            if (currentVeh == null || !brand.id.equals(currentVeh.brandId())) return true;
            VehicleIdentityAnchor.Evaluation eval = evaluateActiveAntiCrossover();
            if (eval.allowCacheWrite() && vehicleProfiles != null) {
                Map<CarAction, BrandAdapter.Control> ctrls;
                try {
                    ctrls = host.resolve();
                } catch (RuntimeException ignored) {
                    ctrls = Map.of();
                }
                vehicleProfiles.saveVehicleTelemetryCache(currentVeh.vehicleId(), reading, ctrls, true);
            }
            return eval.allowCacheWrite();
        });
        host.setStatusPushListener(push -> {
            if (generation != widgetGeneration) return;
            String reported = OFFICIAL_STATUS_TIME.format(Instant.ofEpochMilli(push.officialAt()).atZone(ZoneId.systemDefault()));
            appendEvent(new UiEvent(push.receivedAt(), "收到" + brand.name + "官方车况推送", "车况更新时间 " + reported, false));
        });
        host.setExecutionProbeListener(new GalaxyWidgets.ExecutionProbeListener() {
            @Override
            public void onStaticControlSlotsProbed(
                    Map<CarAction, ForegroundLaunchPolicy.ClickTargetKind> probedSlots,
                    boolean packageHasOnlyWidgetReceivers) {
                if (generation != widgetGeneration) return;
                onWidgetStaticSlotsProbed(probedSlots, packageHasOnlyWidgetReceivers);
            }

            @Override
            public void onRuntimeControlClickTargetObserved(
                    CarAction action,
                    ForegroundLaunchPolicy.ClickTargetKind clickKind) {
                if (generation != widgetGeneration) return;
                onWidgetRuntimeClickTargetObserved(action, clickKind);
            }
        });
        return host;
    }

    long installedOfficialVersionCode() {
        if (needsBrandSelection() || brand == null || brand.packageName == null || brand.packageName.isEmpty()) {
            return 0L;
        }
        OfficialAppUpgradeDetector.AppVersion installed =
                OfficialAppUpgradeDetector.queryInstalledVersion(this, brand.packageName);
        if (installed != null && installed.versionCode() > 0L) {
            return installed.versionCode();
        }
        return brand.pack == null ? 0L : brand.pack.officialVersion();
    }

    LearnedExecutionStore.BrandSnapshot learnedForegroundSnapshot() {
        if (learnedExecution == null || needsBrandSelection() || brand == null) {
            return LearnedExecutionStore.BrandSnapshot.EMPTY;
        }
        return learnedExecution.snapshot(brand, installedOfficialVersionCode());
    }

    private Set<CarAction> currentDeclaredControlActions() {
        if (brand == null || brand.controls == null) {
            return java.util.Collections.emptySet();
        }
        return brand.controls.actionLabels().keySet();
    }

    private void onWidgetStaticSlotsProbed(
            Map<CarAction, ForegroundLaunchPolicy.ClickTargetKind> probedSlots,
            boolean packageHasOnlyWidgetReceivers) {
        if (learnedExecution == null || needsBrandSelection() || brand == null || brand.controls == null) {
            return;
        }
        boolean updated = learnedExecution.recordStaticSlotProbe(
                brand.id,
                brand.packageName,
                installedOfficialVersionCode(),
                brand.controls.executionMode(),
                currentDeclaredControlActions(),
                probedSlots,
                packageHasOnlyWidgetReceivers);
        if (updated) {
            if (genericKey != null) {
                genericKey.recheckMonitoring();
            }
            changed();
        }
    }

    private void onWidgetRuntimeClickTargetObserved(
            CarAction action,
            ForegroundLaunchPolicy.ClickTargetKind clickKind) {
        if (learnedExecution == null || needsBrandSelection() || brand == null || brand.controls == null) {
            return;
        }
        boolean updated = learnedExecution.recordObservedRuntimeClick(
                brand.id,
                brand.packageName,
                installedOfficialVersionCode(),
                brand.controls.executionMode(),
                currentDeclaredControlActions(),
                action,
                clickKind);
        if (updated) {
            if (genericKey != null) {
                genericKey.recheckMonitoring();
            }
            changed();
        }
    }

    boolean recordHealthyBackgroundControlOutcome(CarAction action, boolean zeroFrameTimedOut) {
        if (learnedExecution == null || needsBrandSelection() || brand == null || brand.controls == null) {
            return false;
        }
        boolean updated = learnedExecution.recordHealthyBackgroundControlOutcome(
                brand.id,
                brand.packageName,
                installedOfficialVersionCode(),
                brand.controls.executionMode(),
                action,
                zeroFrameTimedOut);
        if (updated) {
            if (genericKey != null) {
                genericKey.recheckMonitoring();
            }
            changed();
        }
        return updated;
    }

    private BrandPackStore brandPacks;
    private List<BrandConfig> externalBrands = List.of();
    private volatile boolean updatingCurrentBrandPack;

    private void loadExternalBrands() {
        externalBrands = brandPacks.installed().stream()
                .map(pack -> pack.equals(brand.pack) ? brand : new BrandConfig(pack))
                .collect(java.util.stream.Collectors.toList());
        modules.setExternalBrands(externalBrands);
    }

    List<BrandConfig> brandOptions() {
        var options = new ArrayList<>(BrandConfig.options());
        options.addAll(externalBrands);
        return options;
    }

    BrandPack installedBrandPack(String id) {
        return brandPacks.installed(id);
    }

    BrandConfig importBrandPack(java.io.InputStream input) throws java.io.IOException {
        var installed = commitBrandPack(prepareBrandPack(input), null);
        return externalBrands.stream().filter(config -> config.id.equals(installed.id())).findFirst().orElseThrow();
    }

    BrandPackStore.Prepared prepareBrandPack(java.io.InputStream input) throws java.io.IOException {
        return brandPacks.prepare(input);
    }

    BrandPackStore.Prepared prepareLocalBrandPack(byte[] bytes) throws java.io.IOException {
        return BrandResourceCenter.prepareLocal(brandPacks, bytes);
    }

    BrandResourceCenter.OnlinePrepared prepareOnlineBrandPack(java.net.URL catalogUrl,
                                                              BrandCatalog.Entry entry)
            throws java.io.IOException, org.json.JSONException {
        return prepareOnlineBrandPack(catalogUrl, entry, () -> false);
    }

    BrandResourceCenter.OnlinePrepared prepareOnlineBrandPack(java.net.URL catalogUrl,
                                                              BrandCatalog.Entry entry,
                                                              java.util.function.BooleanSupplier cancelled)
            throws java.io.IOException, org.json.JSONException {
        return BrandResourceCenter.download(this, catalogUrl, entry, brandPacks, cancelled);
    }

    byte[] downloadInstalledBrandIcon(java.net.URL catalogUrl, BrandPack installedPack,
                                      java.util.function.BooleanSupplier cancelled) throws java.io.IOException {
        BrandPack onDisk = installedPack == null ? null : brandPacks.installed(installedPack.id());
        if (onDisk == null || !onDisk.equals(installedPack)) {
            throw new java.io.IOException("本机已安装适配包状态已变化，请刷新后重试");
        }
        return BrandResourceCenter.downloadInstalledIcon(catalogUrl, onDisk, cancelled);
    }

    void repairBrandIcon(BrandPack targetPack, byte[] iconBytes) throws java.io.IOException {
        BrandPack onDisk = targetPack == null ? null : brandPacks.installed(targetPack.id());
        if (onDisk == null || !onDisk.equals(targetPack)) {
            throw new java.io.IOException("本机已安装适配包状态已变化，请刷新后重试");
        }
        BrandResourceCenter.commitIconRepair(this, onDisk, iconBytes);
        changed();
    }

    BrandPack commitBrandPack(BrandPackStore.Prepared prepared, byte[] iconBytes) throws java.io.IOException {
        if (prepared == null || prepared.pack() == null || !prepared.pack().hasVerifiedPayload()) {
            throw new java.io.IOException("适配包未经签名校验");
        }
        BrandPack targetPack = prepared.pack();
        BrandPack previousPack = brand.pack;
        String selectedId = brand.id;
        boolean targetIsSelectedExternal = !needsBrandSelection() && brand.external() && targetPack.id().equals(selectedId);
        boolean ruleChanging = targetIsSelectedExternal && (previousPack == null
                || !targetPack.equals(previousPack)
                || !targetPack.payloadSha256().equals(previousPack.payloadSha256()));
        if (!ruleChanging) {
            BrandPack installed = BrandResourceCenter.commit(this, brandPacks, prepared, iconBytes);
            loadExternalBrands();
            return installed;
        }

        // Pause dispatch and revoke pending confirmations/tokens before replacing the current brand's rules.
        updatingCurrentBrandPack = true;
        actions.revoke();
        actions.onBrandChanged();
        clearPendingCrossVehicleVoice();
        voiceIngress.stop();
        miHomeVoiceStatus.cancelTest(brand);
        oppoTestResult = "";
        if (widgets != null) widgets.cancelRefresh("正在更新适配包，请重新读取车况");
        changed();

        final BrandPack installed;
        try {
            installed = BrandResourceCenter.commit(this, brandPacks, prepared, iconBytes);
        } catch (java.io.IOException | RuntimeException failure) {
            updatingCurrentBrandPack = false;
            reconcileExternalAuthorizationWithDisk(selectedId);
            throw failure;
        }

        try {
            disarm("更新当前品牌适配包");
        } finally {
            updatingCurrentBrandPack = false;
        }
        loadExternalBrands();
        BrandConfig updated = externalBrands.stream().filter(config -> config.id.equals(selectedId))
                .findFirst().orElse(null);
        if (updated == null) {
            lastResult = "适配包更新后状态异常，车控授权已关闭，请重新核对品牌";
            changed();
            throw new java.io.IOException("无法加载更新后的适配包");
        }
        applyUpdatedCurrentBrand(updated);
        return installed;
    }

    private void applyUpdatedCurrentBrand(BrandConfig updated) {
        lynkKey.stop();
        genericKey.stop();
        carKey = null;
        clearPendingCrossVehicleVoice();
        voiceIngress.stop();
        miHomeVoiceStatus.cancelTest(brand);
        oppoTestResult = "";
        modules.selectBrand(updated, true);
        if (widgets != null) {
            widgets.cancelRefresh("适配包已更新，请重新读取车况");
            widgets.setListening(false);
        }
        brand = updated;
        widgets = createWidgets();
        if (brand.external()) widgets.restore();
        actions.onBrandChanged();
        loggedMissingCarImage = false;
        lastLoggedCarImageKey = "";
        lastResult = "适配包已更新，请重新核对" + updated.name + "小组件并重新开启车控授权";
        syncNotificationListener();
        updateWidgetListening();
        pushWearableConfig();
        changed();
    }

    private void reconcileExternalAuthorizationWithDisk(String selectedId) {
        BrandPack diskPack = brandPacks.installed(selectedId);
        loadExternalBrands();
        if (diskPack == null || !diskPack.hasVerifiedPayload() || brand.pack == null
                || !diskPack.equals(brand.pack)
                || !diskPack.payloadSha256().equals(brand.pack.payloadSha256())) {
            disarm("品牌适配包校验未完成");
            BrandConfig diskConfig = externalBrands.stream().filter(config -> config.id.equals(selectedId))
                    .findFirst().orElse(null);
            if (diskConfig != null && diskConfig != brand) {
                if (widgets != null) {
                    widgets.cancelRefresh("适配包状态已重新核对，请重新读取车况");
                    widgets.setListening(false);
                }
                brand = diskConfig;
                widgets = createWidgets();
                widgets.restore();
                actions.onBrandChanged();
            }
            lastResult = "适配包更新未完成，车控授权已禁用，请核对" + brand.name + "小组件后重新开启车控授权";
            syncNotificationListener();
            updateWidgetListening();
            changed();
            return;
        }
        if (armedCardId != AppWidgetManager.INVALID_APPWIDGET_ID
                && !(isArmed() || hasDeferredControlAuthorization())) {
            disarm("品牌适配包写入异常");
            lastResult = "适配包写入失败，已关闭车控授权，请核对" + brand.name + "小组件后重新开启车控授权";
        }
        updateWidgetListening();
        changed();
    }

    boolean needsBrandSelection() { return !modules.hasBrand(); }

    boolean hasCarKey() { return !needsBrandSelection() && ModuleRegistry.CarKey.forBrand(brand) != null; }

    GalaxyProximity openCarKey() {
        ModuleRegistry.CarKey entry = needsBrandSelection() ? null : ModuleRegistry.CarKey.forBrand(brand);
        if (entry == null) return null;
        if (carKey == null) carKey = entry.open(this, prefs);
        return carKey;
    }

    GalaxyProximity loadedCarKey() { return carKey; }

    private SharedPreferences lynkPlanPreferences() {
        return getSharedPreferences("lynkUnlockProfiles", MODE_PRIVATE);
    }

    private SharedPreferences genericPlanPreferences() {
        return getSharedPreferences(GenericKeyAutomation.PLAN_PREFS_NAME, MODE_PRIVATE);
    }

    private void reloadBrandScopedPreferences() {
        vehicleName = normalizeVehicleName(prefs.getString(VEHICLE_NAME_KEY, DEFAULT_VEHICLE_NAME));
        if (!quickTilesEnabled()) {
            QuickTiles.setComponentsEnabled(this, false);
        }
    }

    boolean hasSavedBrandProfile(BrandConfig candidate) {
        return candidate != null && BrandProfileStore.hasSavedProfile(
                prefs, lynkPlanPreferences(), genericPlanPreferences(), candidate);
    }

    private void suspendCarKey() {
        pauseCarKeyForDisarm(false);
    }

    private void pauseCarKeyForDisarm(boolean preserveResumeOnArm) {
        if (carKey != null) {
            carKey.pauseForDisarm(preserveResumeOnArm);
        } else {
            GalaxyLiveIsland.cancel(this);
            ModuleRegistry.CarKey entry = ModuleRegistry.CarKey.forBrand(brand);
            if (entry == ModuleRegistry.CarKey.GALAXY) {
                GalaxyProximity.pauseSavedMonitoringForDisarm(prefs, preserveResumeOnArm, false);
            } else if (entry != null) {
                entry.suspendSavedMonitoring(prefs);
            } else {
                washMode.clear();
            }
        }
    }

    private void suspendCarKeyPreservingIntent() {
        if (carKey != null) {
            carKey.suspendPreservingIntent();
        } else {
            GalaxyLiveIsland.cancel(this);
            washMode.clear();
        }
    }

    static boolean shouldPreserveKeyResumeOnDisarm(String reason) {
        if (reason == null) return true;
        String trimmed = reason.trim();
        return !"从备份恢复配置".equals(trimmed)
                && !"移除当前车辆档案".equals(trimmed)
                && !"移除当前小组件".equals(trimmed);
    }

    BrandAdapter activeBrand() { return widgets; }

    VehicleProfileStore vehicleProfiles() {
        return vehicleProfiles;
    }

    String activeVehicleId() {
        VehicleProfile active = activeVehicleProfile();
        return active == null ? "" : active.vehicleId();
    }

    VehicleProfile activeVehicleProfile() {
        return vehicleProfiles == null ? null : vehicleProfiles.activeVehicle();
    }

    List<VehicleProfile> boundVehicles() {
        return vehicleProfiles == null ? List.of() : vehicleProfiles.listVehicles();
    }

    List<VehicleProfile> boundVehiclesForBrand(String brandId) {
        return vehicleProfiles == null ? List.of() : vehicleProfiles.listVehiclesForBrand(brandId);
    }

    void renameVehicleById(String targetVehicleId, String rawName) {
        if (vehicleProfiles == null || targetVehicleId == null || targetVehicleId.isBlank()) return;
        if (targetVehicleId.equals(activeVehicleId())) {
            setVehicleName(rawName);
            return;
        }
        VehicleProfile updated = vehicleProfiles.renameVehicle(targetVehicleId, rawName, System.currentTimeMillis());
        if (updated != null) {
            appendEvent("车辆名称已更新", updated.displayName(), false);
            changed();
        }
    }

    TopHeaderAndCarAudioPolicy.CarAudioBinding carAudioForVehicle(String targetVehicleId) {
        String resolvedId = (targetVehicleId == null || targetVehicleId.isBlank())
                ? activeVehicleId()
                : targetVehicleId.trim();
        if (resolvedId.isEmpty()) return TopHeaderAndCarAudioPolicy.CarAudioBinding.EMPTY;
        boolean isActive = resolvedId.equals(activeVehicleId());
        VehicleProfile target = vehicleProfiles == null ? null : vehicleProfiles.getVehicle(resolvedId);
        BrandConfig targetBrand = isActive
                ? brand
                : (target == null ? brand : findBrandConfigById(target.brandId()));
        return TopHeaderAndCarAudioPolicy.resolveForVehicle(prefs, resolvedId, targetBrand, isActive);
    }

    void saveCarAudioDepartureSettings(String vehicleId, GenericKeyCarAudioMonitor.DepartureMode mode,
                                       int delaySec) {
        if (!activeVehicleId().equals(vehicleId) || vehicleId.isBlank()) return;
        TopHeaderAndCarAudioPolicy.saveDepartureSettings(prefs, vehicleId, mode, delaySec);
        changed();
    }

    TopHeaderAndCarAudioPolicy.CarAudioBinding setUnifiedCarAudioForVehicle(
            String targetVehicleId,
            String rawAddress,
            String rawName) {
        String resolvedId = (targetVehicleId == null || targetVehicleId.isBlank())
                ? activeVehicleId()
                : targetVehicleId.trim();
        if (resolvedId.isEmpty()) return TopHeaderAndCarAudioPolicy.CarAudioBinding.EMPTY;
        boolean isActive = resolvedId.equals(activeVehicleId());
        VehicleProfile target = vehicleProfiles == null ? null : vehicleProfiles.getVehicle(resolvedId);
        BrandConfig targetBrand = isActive
                ? brand
                : (target == null ? brand : findBrandConfigById(target.brandId()));
        TopHeaderAndCarAudioPolicy.CarAudioBinding saved = TopHeaderAndCarAudioPolicy.writeForVehicle(
                prefs, resolvedId, targetBrand, isActive, rawAddress, rawName);
        if (isActive) {
            if (genericKey != null) genericKey.recheckMonitoring();
            if (smartAlerts != null) smartAlerts.syncManifestReceiver();
        } else {
            syncStandbyKeyMonitorService();
        }
        syncRestartReceiver();
        changed();
        return saved;
    }

    private Set<Integer> collectSiblingBoundWidgetIds(String targetBrandId, String excludeVehicleId) {
        if (vehicleProfiles == null || targetBrandId == null || targetBrandId.isBlank()) return Set.of();
        java.util.LinkedHashSet<Integer> ids = new java.util.LinkedHashSet<>();
        for (VehicleProfile p : vehicleProfiles.listVehiclesForBrand(targetBrandId)) {
            if (p.vehicleId().equals(excludeVehicleId)) continue;
            if (p.hasBoundWidget()) {
                ids.add(p.appWidgetId());
            }
        }
        return ids.isEmpty() ? Set.of() : Set.copyOf(ids);
    }

    private boolean isWidgetOwnedBySiblingVehicle(String targetBrandId, String currentVehicleId, int widgetId) {
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return false;
        return collectSiblingBoundWidgetIds(targetBrandId, currentVehicleId).contains(widgetId);
    }

    private void syncActiveVehicleWidgetSlotPolicy(GalaxyWidgets host) {
        if (host == null) return;
        VehicleProfile activeVeh = activeVehicleProfile();
        if (activeVeh == null || !brand.id.equals(activeVeh.brandId())) {
            host.setReservedSiblingCardIds(Set.of());
            host.setRequireExplicitPrimaryCard(false);
            return;
        }
        Set<Integer> siblingIds = collectSiblingBoundWidgetIds(brand.id, activeVeh.vehicleId());
        host.setReservedSiblingCardIds(siblingIds);
        if (activeVeh.hasBoundWidget()) {
            host.setPreferredPrimaryCardId(activeVeh.appWidgetId());
            host.setRequireExplicitPrimaryCard(true);
            host.setAllowAdditionalCardBind(false);
        } else if (!siblingIds.isEmpty()) {
            host.setPreferredPrimaryCardId(AppWidgetManager.INVALID_APPWIDGET_ID);
            host.setRequireExplicitPrimaryCard(true);
            host.setAllowAdditionalCardBind(true);
        } else {
            host.setPreferredPrimaryCardId(AppWidgetManager.INVALID_APPWIDGET_ID);
            host.setRequireExplicitPrimaryCard(false);
        }
    }

    void setPrimaryDefaultVehicle(String targetVehicleId) {
        if (vehicleProfiles == null || targetVehicleId == null || targetVehicleId.isBlank()) return;
        vehicleProfiles.setPrimaryDefaultVehicle(targetVehicleId, System.currentTimeMillis());
        VehicleProfile target = vehicleProfiles.getVehicle(targetVehicleId);
        if (target != null) {
            appendEvent("默认主车已更新", target.displayName(), false);
        }
        changed();
    }

    void setPrimaryLocked(String targetVehicleId, boolean locked) {
        if (vehicleProfiles == null || targetVehicleId == null || targetVehicleId.isBlank()) return;
        vehicleProfiles.setPrimaryLocked(targetVehicleId, locked, System.currentTimeMillis());
        VehicleProfile target = vehicleProfiles.getVehicle(targetVehicleId);
        if (target != null) {
            appendEvent(locked ? "已锁定默认主车" : "已解除主车锁定", target.displayName(), false);
        }
        changed();
    }

    boolean isPrimaryVehicleLocked() {
        return vehicleProfiles != null && vehicleProfiles.isPrimaryVehicleLocked();
    }

    VehicleProfile lockedPrimaryVehicle() {
        return vehicleProfiles == null ? null : vehicleProfiles.lockedPrimaryVehicle();
    }

    void setVehicleWearVisible(String targetVehicleId, boolean wearVisible) {
        if (vehicleProfiles == null || targetVehicleId == null || targetVehicleId.isBlank()) return;
        VehicleProfile updated = vehicleProfiles.setVehicleWearVisible(
                targetVehicleId, wearVisible, System.currentTimeMillis());
        if (updated != null) {
            appendEvent(wearVisible ? "已开启穿戴端选车显示" : "已隐藏穿戴端选车显示", updated.displayName(), false);
            pushWearableConfig();
            changed();
        }
    }

    boolean tryAutoSwitchToVehicle(String candidateVehicleId) {
        return tryAutoSwitchToVehicle(candidateVehicleId, false);
    }

    boolean tryAutoSwitchToVehicle(String candidateVehicleId, boolean carAudioConnected) {
        if (vehicleProfiles == null || candidateVehicleId == null || candidateVehicleId.isBlank()) return false;
        if (!vehicleProfiles.canAutoSwitchActiveVehicle(
                candidateVehicleId, System.currentTimeMillis(), carAudioConnected)) {
            return false;
        }
        if (candidateVehicleId.equals(activeVehicleId())) return true;
        return switchToVehicleInternal(candidateVehicleId, false) != null;
    }

    boolean moveVehicleOrder(String targetVehicleId, int delta) {
        if (vehicleProfiles == null || targetVehicleId == null || targetVehicleId.isBlank()) return false;
        if (!vehicleProfiles.moveVehicle(targetVehicleId, delta)) return false;
        changed();
        return true;
    }

    boolean moveVehicleEarlier(String targetVehicleId) {
        return moveVehicleOrder(targetVehicleId, -1);
    }

    boolean recalibrateActiveIdentityAnchor() {
        if (vehicleProfiles == null || widgets == null) return false;
        VehicleProfile active = activeVehicleProfile();
        GalaxyWidgets.Card card = widgets.primary();
        if (active == null || card == null) return false;
        boolean hasSysCfg = widgets.hasSystemConfigure(card);
        String liveName = widgets.officialCardVehicleName();
        String livePx = widgets.currentCanonicalCarKeyHash();
        VehicleIdentityAnchor nextAnchor = VehicleIdentityAnchor.capture(liveName, livePx, hasSysCfg);
        vehicleProfiles.recalibrateIdentityAnchor(active.vehicleId(), nextAnchor, System.currentTimeMillis());
        appendEvent("防串车锚点已重新校准", active.displayName() + " · " + nextAnchor.anchorSummary(), false);
        changed();
        return true;
    }

    private void detachBoundWidgetForRemovedVehicle(VehicleProfile target, boolean wasActive) {
        if (target == null || !target.hasBoundWidget()) return;
        int widgetId = target.appWidgetId();
        boolean sharedWithRemainingSibling = false;
        if (vehicleProfiles != null) {
            for (VehicleProfile sibling : vehicleProfiles.listVehiclesForBrand(target.brandId())) {
                if (!sibling.vehicleId().equals(target.vehicleId()) && sibling.appWidgetId() == widgetId) {
                    sharedWithRemainingSibling = true;
                    break;
                }
            }
        }
        if (wasActive && isArmed()) {
            disarm("移除当前车辆档案");
        }
        if (sharedWithRemainingSibling) {
            return;
        }
        if (widgets != null && brand.id.equals(target.brandId())) {
            widgets.remove(widgetId);
            return;
        }
        BrandConfig targetBrand = findBrandConfigById(target.brandId());
        prunePersistedWidgetId(prefs, targetBrand.cardsKey, widgetId);
        prefs.edit().remove("wear.lastVehicle.v1." + targetBrand.id + "." + widgetId).apply();
        try {
            new android.appwidget.AppWidgetHost(this, targetBrand.hostId).deleteAppWidgetId(widgetId);
        } catch (RuntimeException ignored) {
        }
    }

    static void prunePersistedWidgetId(SharedPreferences prefs, String cardsKey, int targetWidgetId) {
        if (prefs == null || cardsKey == null || cardsKey.isBlank()
                || targetWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            return;
        }
        String raw = prefs.getString(cardsKey, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            JSONArray kept = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item != null && item.optInt("id", AppWidgetManager.INVALID_APPWIDGET_ID) != targetWidgetId) {
                    kept.put(item);
                }
            }
            prefs.edit().putString(cardsKey, kept.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    boolean removeVehicleFromGarage(String targetVehicleId) {
        if (vehicleProfiles == null || targetVehicleId == null || targetVehicleId.isBlank()) return false;
        List<VehicleProfile> all = vehicleProfiles.listVehicles();
        if (all.size() <= 1) return false;
        VehicleProfile target = vehicleProfiles.getVehicle(targetVehicleId);
        if (target == null) return false;

        String removedId = target.vehicleId();
        boolean wasActive = removedId.equals(activeVehicleId());
        detachBoundWidgetForRemovedVehicle(target, wasActive);
        boolean removed = vehicleProfiles.removeVehicle(removedId, customCarImages);
        if (!removed) return false;
        ParkingReminder.schedule(this, targetVehicleId, 0);
        ParkingCard.save(this, targetVehicleId, null);
        ParkingCard.prefs(this).edit().remove("offer." + targetVehicleId).apply();
        String nextActiveId = vehicleProfiles.activeVehicleId();
        appendEvent("已从车库移除座驾", target.displayName(), false);
        if (wasActive && !nextActiveId.isEmpty()) {
            switchToVehicleInternal(removedId, nextActiveId, true);
        } else {
            if (widgets != null) {
                syncActiveVehicleWidgetSlotPolicy(widgets);
            }
            changed();
        }
        return true;
    }

    boolean resetSingleVehicleInGarage(String targetVehicleId) {
        if (vehicleProfiles == null || targetVehicleId == null || targetVehicleId.isBlank()) return false;
        List<VehicleProfile> all = vehicleProfiles.listVehicles();
        if (all.size() != 1) return false;
        VehicleProfile only = vehicleProfiles.getVehicle(targetVehicleId);
        if (only == null) return false;
        detachBoundWidgetForRemovedVehicle(only, true);
        boolean removed = vehicleProfiles.removeVehicle(only.vehicleId(), customCarImages);
        if (!removed) return false;
        vehicleProfiles.ensureVehicleForBrand(brand, false, System.currentTimeMillis());
        if (widgets != null) {
            syncActiveVehicleWidgetSlotPolicy(widgets);
        }
        appendEvent("已重置车辆档案与小组件绑定", only.displayName(), false);
        changed();
        return true;
    }

    BrandConfig findBrandConfigById(String brandId) {
        if (brandId == null || brandId.isBlank()) return BrandConfig.GALAXY;
        for (BrandConfig option : brandOptions()) {
            if (option.id.equals(brandId)) return option;
        }
        return BrandConfig.fromId(brandId);
    }

    BrandConfig effectiveWireBrand() {
        return effectiveWireBrand(activeVehicleProfile());
    }

    private BrandConfig effectiveWireBrand(VehicleProfile active) {
        if (active != null && (brand == null || !brand.id.equals(active.brandId()))) {
            for (BrandConfig option : brandOptions()) {
                if (option.id.equals(active.brandId())) return option;
            }
        }
        return brand;
    }

    private VehicleProfileStore.Fleet currentFleet() {
        return vehicleProfiles == null ? VehicleProfileStore.Fleet.EMPTY : vehicleProfiles.fleet();
    }

    VehicleIdentityAnchor.Evaluation evaluateActiveAntiCrossover() {
        return evaluateActiveAntiCrossover(currentFleet());
    }

    private VehicleIdentityAnchor.Evaluation evaluateActiveAntiCrossover(VehicleProfileStore.Fleet fleet) {
        if (vehicleProfiles == null || widgets == null) {
            return new VehicleIdentityAnchor.Evaluation(
                    VehicleIdentityAnchor.Tier.GLOBAL_FOLLOWER_DISTINCT,
                    VehicleIdentityAnchor.VerdictKind.ALLOW,
                    true,
                    true,
                    "");
        }
        GalaxyWidgets.Card card = widgets.primary();
        boolean hasSysConfig = card != null && widgets.hasSystemConfigure(card);
        String liveName = card == null ? "" : widgets.officialCardVehicleName();
        String livePx = card == null ? "" : widgets.currentCanonicalCarKeyHash();
        Set<String> compatPx = card == null ? Set.of() : widgets.currentCompatibleCarKeyHashes();
        return vehicleProfiles.evaluateActiveAntiCrossover(
                fleet, fleet.active, brand, liveName, livePx, compatPx, hasSysConfig);
    }

    void confirmTwinSwitchForActiveVehicle() {
        if (vehicleProfiles != null) {
            String activeId = activeVehicleId();
            if (!activeId.isEmpty()) {
                vehicleProfiles.confirmTwinSwitchForSession(activeId);
                changed();
            }
        }
    }

    VehicleIdentityAnchor.ProtectionDescriptor describeVehicleProtection(VehicleProfile profile) {
        var fleet = currentFleet();
        boolean active = profile != null && profile.vehicleId().equals(fleet.activeId());
        return describeVehicleProtection(fleet, profile, active ? evaluateActiveAntiCrossover(fleet) : null);
    }

    private VehicleIdentityAnchor.ProtectionDescriptor describeVehicleProtection(
            VehicleProfileStore.Fleet fleet, VehicleProfile profile, VehicleIdentityAnchor.Evaluation activeEval) {
        if (vehicleProfiles == null || profile == null) {
            return VehicleIdentityAnchor.describeProtection(
                    profile, 0, 0, false, false, null, brand == null ? "官方 App" : brand.appName);
        }
        BrandConfig vBrand = findBrandConfigById(profile.brandId());
        boolean isActive = profile.vehicleId().equals(fleet.activeId());
        GalaxyWidgets.Card activeCard = (isActive && widgets != null) ? widgets.primary() : null;
        boolean hasSysCfg = (activeCard != null && widgets.hasSystemConfigure(activeCard))
                || profile.identityAnchor().systemConfigurable();
        return vehicleProfiles.describeVehicleProtection(fleet, profile, vBrand, hasSysCfg, isActive ? activeEval : null);
    }

    VehicleStatus cockpitEffectiveReading(VehicleIdentityAnchor.Evaluation antiCrossover) {
        return cockpitEffectiveReading(null, antiCrossover);
    }

    private VehicleStatus cockpitEffectiveReading(VehicleProfileStore.Fleet fleet,
                                                  VehicleIdentityAnchor.Evaluation antiCrossover) {
        if (widgets == null) return VehicleStatus.EMPTY;
        if (antiCrossover != null && !antiCrossover.allowCacheWrite() && vehicleProfiles != null) {
            return vehicleProfiles.readCachedVehicleStatus(fleet, fleet == null ? activeVehicleId() : fleet.activeId());
        }
        return widgets.read();
    }

    List<PhoneCockpitCard.FleetCapsuleModel> compileFleetCapsules() {
        var fleet = currentFleet();
        if (fleet.vehicles.size() < 2) return List.of();
        VehicleStatus live = widgets == null ? VehicleStatus.EMPTY : widgets.read();
        VehicleIdentityAnchor.Evaluation activeEval = evaluateActiveAntiCrossover(fleet);
        return PhoneCockpitCard.compileFleetCapsules(
                fleet.vehicles,
                fleet.activeId(),
                live,
                id -> vehicleProfiles.readCachedVehicleStatus(fleet, id),
                activeEval,
                v -> describeVehicleProtection(fleet, v, activeEval).shortBadge());
    }

    void selectBrand(BrandConfig selected) {
        if (selected == null) return;
        long nowMs = System.currentTimeMillis();
        if (widgets == null) {
            brand = selected;
            modules.selectBrand(selected, false);
            VehicleProfile targetVeh = vehicleProfiles == null
                    ? null
                    : vehicleProfiles.ensureVehicleForBrand(selected, false, nowMs);
            if (targetVeh != null) {
                boolean officialOk = !selected.external()
                        || (selected.pack != null && selected.pack.matchesInstalled(getPackageManager()));
                vehicleProfiles.switchVehicle(
                        targetVeh.vehicleId(), modules, null, selected, officialOk, "", nowMs);
            } else {
                clearControlAuthorization();
                BrandProfileStore.restoreSnapshot(prefs, lynkPlanPreferences(), genericPlanPreferences(), selected);
            }
            reloadBrandScopedPreferences();
            lynkKey.reloadPreservingIntent();
            genericKey.reloadPreservingIntent();
            widgets = createWidgets();
            widgets.restore();
            restoreControlAuthorization();
            OppoVoiceShortcut.sync(this, oppoEnabled());
            updateWidgetListening();
            syncNotificationListener();
            tryResumeKeyMonitoring();
            pushWearableConfig();
            changed();
            return;
        }
        if (brand == selected) return;
        VehicleProfile targetVeh = vehicleProfiles == null
                ? null
                : vehicleProfiles.ensureVehicleForBrand(selected, false, nowMs);
        if (targetVeh != null) {
            switchToVehicle(targetVeh.vehicleId());
            return;
        }
    }

    VehicleProfileStore.SwitchVehicleResult switchToVehicle(String targetVehicleId) {
        return switchToVehicleInternal(activeVehicleId(), targetVehicleId, true);
    }

    private VehicleProfileStore.SwitchVehicleResult switchToVehicleInternal(
            String targetVehicleId,
            boolean manualTrigger) {
        return switchToVehicleInternal(activeVehicleId(), targetVehicleId, manualTrigger);
    }

    private VehicleProfileStore.SwitchVehicleResult switchToVehicleInternal(
            String explicitOutgoingVehicleId,
            String targetVehicleId,
            boolean manualTrigger) {
        if (vehicleProfiles == null || targetVehicleId == null || targetVehicleId.isBlank()) return null;
        VehicleProfile target = vehicleProfiles.getVehicle(targetVehicleId);
        if (target == null) return null;
        boolean previouslyArmedInArchive = target.armed();
        BrandConfig selected = findBrandConfigById(target.brandId());
        long nowMs = System.currentTimeMillis();
        if (manualTrigger) {
            vehicleProfiles.recordManualVehicleSwitch(target.vehicleId(), nowMs);
            standbyPausedForSession = false;
            multiVehicleKeyStandby.resetRuntimeState();
        }
        BrandConfig previous = brand;

        actions.revoke();
        lynkKey.reloadPreservingIntent();
        genericKey.reloadPreservingIntent();
        suspendCarKeyPreservingIntent();
        carKey = null;
        clearPendingCrossVehicleVoice();
        voiceIngress.stop();
        miHomeVoiceStatus.cancelTest(previous);
        oppoTestResult = "";

        boolean officialMatched = !selected.external()
                || (selected.pack != null && selected.pack.matchesInstalled(getPackageManager()));
        VehicleProfileStore.SwitchVehicleResult switched = vehicleProfiles.switchVehicle(
                explicitOutgoingVehicleId, target.vehicleId(), modules, previous, selected, officialMatched, "", nowMs);

        if (widgets != null) {
            widgets.cancelRefresh("座驾已切换，正在同步车况");
            widgets.setListening(false);
        }
        brand = selected;
        reloadBrandScopedPreferences();
        lynkKey.reloadPreservingIntent();
        genericKey.reloadPreservingIntent();
        widgets = createWidgets();
        widgets.restore();
        restoreControlAuthorization();
        actions.onBrandChanged();
        if (smartAlerts != null) smartAlerts.onBrandChanged();
        loggedMissingCarImage = false;
        lastLoggedCarImageKey = "";
        String targetName = switched.targetVehicle().displayName();
        if (hasTransientSetupAuthorizationHold() || hasDeferredControlAuthorization()) {
            lastResult = "已切换至「" + targetName + "」，等待官方小组件就绪，暂不可车控";
        } else if (switched.restoredArmed() && isArmed()) {
            lastResult = "已切换至「" + targetName + "」，车控授权已自动恢复";
        } else if (previouslyArmedInArchive) {
            lastResult = "已切换至「" + targetName + "」（适配包规则或小组件已变更，请核对后重新开启允许车控）";
        } else if (!switched.targetVehicle().hasBoundWidget()) {
            lastResult = "已切换至「" + targetName + "」，请绑定对应官方小组件";
        } else {
            lastResult = "已切换至「" + targetName + "」";
        }
        appendEvent("座驾已切换至" + targetName, lastResult, false);
        OppoVoiceShortcut.sync(this, oppoEnabled());
        syncNotificationListener();
        updateWidgetListening();
        tryResumeKeyMonitoring();
        pushWearableConfig();
        changed();
        return switched;
    }

    VehicleProfile addNewVehicleForBrand(BrandConfig targetBrand, String customName) {
        return addNewVehicleForBrand(targetBrand, customName, false);
    }

    VehicleProfile addNewVehicleForBrand(BrandConfig targetBrand, String customName, boolean lockAsPrimary) {
        if (vehicleProfiles == null || targetBrand == null) return null;
        long nowMs = System.currentTimeMillis();
        VehicleProfile created = vehicleProfiles.createVehicle(
                targetBrand, customName, AppWidgetManager.INVALID_APPWIDGET_ID, lockAsPrimary, nowMs);
        if (lockAsPrimary) {
            vehicleProfiles.setPrimaryLocked(created.vehicleId(), true, nowMs);
            created = vehicleProfiles.getVehicle(created.vehicleId());
        }
        switchToVehicle(created.vehicleId());
        if (widgets != null) {
            syncActiveVehicleWidgetSlotPolicy(widgets);
            widgets.setAllowAdditionalCardBind(true);
            widgets.setPreferredPrimaryCardId(AppWidgetManager.INVALID_APPWIDGET_ID);
        }
        return created;
    }

    ControlAuthorizationPrompt.Target authorizationTarget() {
        GalaxyWidgets.Card card = widgets == null ? null : widgets.primary();
        return new ControlAuthorizationPrompt.Target(activeVehicleId(), brand, card, isArmed(), authorizationGeneration);
    }

    boolean isArmed() {
        GalaxyWidgets.Card card = widgets == null ? null : widgets.primary();
        return !brand.readOnly() && card != null && armedCardId == card.id
                && matchesControlAuthorization(card.id)
                && (!brand.recognizedIconsOnly() || !(widgets.showsSetup(card) || widgets.showsUnavailable(card)));
    }
    boolean hasService() { return serviceRunning; }
    boolean phoneVisible() { return screenVisible; }
    private long phoneForegroundRevision;
    long phoneForegroundRevision() { return phoneForegroundRevision; }
    String lastResult() { return lastResult; }
    boolean voiceEnabled() { return voiceEnabled(ModuleRegistry.Voice.MI_HOME); }
    boolean voiceEnabled(ModuleRegistry.Voice source) {
        return !brand.readOnly() && MiHomeVoice.supported(brand.namespace) && modules.voiceEnabled(source, brand);
    }
    boolean voiceListenerConnected() { return voiceListenerConnected; }
    String oppoTestResult() { return oppoTestResult; }
    String vehicleName() { return vehicleName; }
    private SmartVehicleAlerts smartAlerts;
    SmartVehicleAlerts smartAlerts() { return smartAlerts; }

    ThemeConfig phoneTheme() { return phoneTheme; }

    void setPhoneTheme(ThemeConfig theme) {
        if (phoneTheme.equals(theme)) return;
        phoneTheme = theme;
        prefs.edit().putString(PHONE_THEME_KEY, theme.encode()).apply();
    }

    boolean hideFromRecents() { return prefs.getBoolean(HIDE_FROM_RECENTS_KEY, false); }

    boolean quickTilesEnabled() { return prefs.getBoolean(QUICK_TILES_ENABLED_KEY, false); }

    void setQuickTilesEnabled(boolean enabled) {
        if (quickTilesEnabled() == enabled) return;
        prefs.edit().putBoolean(QUICK_TILES_ENABLED_KEY, enabled).apply();
        QuickTiles.setComponentsEnabled(this, enabled);
        changed();
    }

    boolean vehiclePluggedIn() {
        return widgets != null && widgets.vehiclePluggedIn();
    }

    boolean pauseKeyWhileCharging() { return prefs.getBoolean("bluetoothKey.pauseWhileCharging", true); }

    void setPauseKeyWhileCharging(boolean enabled) {
        prefs.edit().putBoolean("bluetoothKey.pauseWhileCharging", enabled).apply();
        if (carKey != null) carKey.recheckMonitoring();
        lynkKey.recheckMonitoring();
        genericKey.recheckMonitoring();
        notifyStandbyServiceRefresh();
    }

    boolean smartNetworkSuppression() {
        return networkSuppressionEnabled() && smartNetworkSelected();
    }

    boolean smartNetworkSelected() {
        return prefs.getBoolean("bluetoothKey.smartNetwork", false);
    }

    void setSmartNetworkSuppression(boolean enabled) {
        prefs.edit().putBoolean("bluetoothKey.smartNetwork", enabled).apply();
        if (carKey != null) carKey.recheckMonitoring();
        lynkKey.recheckMonitoring();
        genericKey.recheckMonitoring();
        notifyStandbyServiceRefresh();
        changed();
    }

    boolean networkSuppressionEnabled() { return prefs.getBoolean("bluetoothKey.networkSuppressionEnabled", false); }

    void setNetworkSuppressionEnabled(boolean enabled) {
        prefs.edit().putBoolean("bluetoothKey.networkSuppressionEnabled", enabled).apply();
        if (carKey != null) carKey.recheckMonitoring();
        lynkKey.recheckMonitoring();
        genericKey.recheckMonitoring();
        notifyStandbyServiceRefresh();
        changed();
    }

    List<String> networkSuppressionSsids() {
        return NetworkSuppressionGate.parseNetworks(prefs.getString("bluetoothKey.networkSuppressionSsids", ""));
    }

    int networkSuppressionMinDbm() {
        return NetworkSuppressionGate.clampThresholdDbm(
                prefs.getInt("bluetoothKey.networkSuppressionMinDbm", NetworkSuppressionGate.MIN_SUPPRESSION_RSSI_DBM));
    }

    void setNetworkSuppressionMinDbm(int dbm) {
        prefs.edit().putInt("bluetoothKey.networkSuppressionMinDbm",
                NetworkSuppressionGate.clampThresholdDbm(dbm)).apply();
        if (carKey != null) carKey.recheckMonitoring();
        lynkKey.recheckMonitoring();
        genericKey.recheckMonitoring();
        notifyStandbyServiceRefresh();
        changed();
    }

    void setNetworkSuppressionSsids(List<String> ssids) {
        prefs.edit().putString("bluetoothKey.networkSuppressionSsids", NetworkSuppressionGate.encodeNetworks(ssids)).apply();
        if (carKey != null) carKey.recheckMonitoring();
        lynkKey.recheckMonitoring();
        genericKey.recheckMonitoring();
        notifyStandbyServiceRefresh();
        changed();
    }

    boolean lockedApproachPriority() {
        return prefs.getBoolean("bluetoothKey.lockedApproachPriority", true);
    }

    void setLockedApproachPriority(boolean enabled) {
        prefs.edit().putBoolean("bluetoothKey.lockedApproachPriority", enabled).apply();
    }



    void setHideFromRecents(boolean hide) {
        if (hideFromRecents() == hide) return;
        prefs.edit().putBoolean(HIDE_FROM_RECENTS_KEY, hide).apply();
        changed();
    }

    boolean colorOsKeepAliveConfirmed() {
        return vendorKeepAliveConfirmed(VendorKeepAlive.RomFamily.COLOROS);
    }

    void setColorOsKeepAliveConfirmed(boolean confirmed) {
        setVendorKeepAliveConfirmed(VendorKeepAlive.RomFamily.COLOROS, confirmed);
    }

    boolean vendorKeepAliveConfirmed(VendorKeepAlive.RomFamily rom) {
        if (rom == null || !rom.requiresVendorChecklist()) return true;
        String key = rom == VendorKeepAlive.RomFamily.COLOROS
                ? COLOROS_KEEPALIVE_CONFIRMED_KEY
                : "vendorKeepAliveConfirmed." + rom.name();
        return prefs.getBoolean(key, false);
    }

    void setVendorKeepAliveConfirmed(VendorKeepAlive.RomFamily rom, boolean confirmed) {
        if (rom == null || !rom.requiresVendorChecklist()) return;
        if (vendorKeepAliveConfirmed(rom) == confirmed) return;
        String key = rom == VendorKeepAlive.RomFamily.COLOROS
                ? COLOROS_KEEPALIVE_CONFIRMED_KEY
                : "vendorKeepAliveConfirmed." + rom.name();
        prefs.edit().putBoolean(key, confirmed).apply();
        if (confirmed) ProcessExitDiagnostics.clearRecentReclaimHint(prefs);
        changed();
    }

    String activeReclaimBanner() {
        return ProcessExitDiagnostics.activeReclaimBanner(prefs, System.currentTimeMillis());
    }

    ThemeConfig wearableTheme() { return wearableTheme; }

    void setWearableTheme(ThemeConfig theme) {
        wearableTheme = theme;
        themeFollowToken = UUID.randomUUID().toString();
        themeRetryToken = "";
        prefs.edit().putString(WEARABLE_THEME_KEY, theme.encode())
                .putString(THEME_FOLLOW_KEY, themeFollowToken).remove(THEME_RETRY_KEY).apply();
        pushWearableConfig();
        changed();
    }

    WearThemeSyncStatus.Summary wearableThemeSync() {
        WearThemeSyncStatus.Summary onlineSummary = wearableTheme.online() == null
                ? new WearThemeSyncStatus.Summary("", false)
                : themeSync.summary(themeRetryToken.isEmpty() ? themeFollowToken : themeRetryToken);
        return WearThemeSyncStatus.resolveWearableThemeStatus(
                wearDeviceMode(),
                wearableTheme,
                link != null && link.isVelaLiteActive(),
                isBlueOsLiteActive(),
                onlineSummary);
    }

    void retryWearableTheme() {
        if (!wearableThemeSync().canRetry()) return;
        themeRetryToken = UUID.randomUUID().toString();
        prefs.edit().putString(THEME_RETRY_KEY, themeRetryToken).apply();
        pushWearableConfig();
        changed();
    }

    private void updateThemeSync(WearTransport.Session session, WearThemeSync.Report report, boolean forceNotify) {
        var before = wearableThemeSync();
        themeSync.observe(session, report, SystemClock.elapsedRealtime());
        scheduleThemeSyncExpiry();
        if (forceNotify || !before.equals(wearableThemeSync())) changed();
    }

    private void updateThemeSyncLite(WearTransport.Session session, boolean forceNotify) {
        var before = wearableThemeSync();
        themeSync.observeLite(session, SystemClock.elapsedRealtime());
        scheduleThemeSyncExpiry();
        if (forceNotify || !before.equals(wearableThemeSync())) changed();
    }

    private void scheduleThemeSyncExpiry() {
        main.removeCallbacks(expireThemeSync);
        long expiry = themeSync.nextExpiry();
        if (expiry > 0) main.postDelayed(expireThemeSync, Math.max(1, expiry - SystemClock.elapsedRealtime()));
    }

    private void expireThemeSyncDevices() {
        var before = wearableThemeSync();
        themeSync.expire(SystemClock.elapsedRealtime());
        scheduleThemeSyncExpiry();
        if (!before.equals(wearableThemeSync())) changed();
    }

    private JSONObject wearableThemeReply() throws JSONException {
        JSONObject theme = wearableTheme.forWearableSync(ThemeStyles.systemVariant(this)).json();
        if (!themeFollowToken.isEmpty()) theme.put(ThemeConfig.FOLLOW_TOKEN, themeFollowToken);
        if (!themeRetryToken.isEmpty()) theme.put(WearThemeSync.RETRY_TOKEN, themeRetryToken);
        return theme;
    }

    boolean isBlueOsLiteActive() {
        return link != null && link.isBlueOsLiteActive();
    }

    BandDisplay bandDisplay() { return bandDisplay; }

    void selectBandDisplay(boolean twoPage) {
        BandDisplay before = bandDisplay;
        saveBandDisplay(bandDisplay.select(twoPage));
        if (!before.equals(bandDisplay)) {
            pushWearableConfig();
        }
    }

    private void saveBandDisplay(BandDisplay next) {
        if (next.equals(bandDisplay)) return;
        bandDisplay = next;
        prefs.edit().putBoolean(BAND_DISPLAY_TWO_PAGE, next.twoPage()).putLong(BAND_DISPLAY_REV, next.revision()).apply();
        changed();
    }

    boolean wearableHaptics() { return wearableHaptics; }

    void setWearableHaptics(boolean enabled) {
        if (wearableHaptics == enabled) return;
        wearableHaptics = enabled;
        prefs.edit().putBoolean(HAPTICS_ENABLED_KEY, enabled).apply();
        pushWearableConfig();
        changed();
    }

    String wearableTriggerMode() { return wearableTriggerMode; }

    boolean wearableLongPress() { return TRIGGER_LONG_PRESS.equals(wearableTriggerMode); }

    void setWearableTriggerMode(String mode) {
        String next = BandMessage.normalizeTrigger(mode);
        if (wearableTriggerMode.equals(next)) return;
        wearableTriggerMode = next;
        prefs.edit().putString(TRIGGER_MODE_KEY, next).apply();
        appendEvent("穿戴触发方式已切换", TRIGGER_LONG_PRESS.equals(next) ? "长按触发" : "弹框确认", false);
        pushWearableConfig();
        changed();
    }

    WearDialConfig.Snapshot wearDialSnapshot() {
        return wearDialSnapshot(activeVehicleId());
    }

    WearDeviceClassifier.ScreenFormFactor wearDialBezelOverride() {
        return wearDialConfig == null
                ? WearDeviceClassifier.ScreenFormFactor.UNKNOWN
                : wearDialConfig.loadBezelOverride();
    }

    boolean saveWearDialBezelOverride(WearDeviceClassifier.ScreenFormFactor override) {
        return wearDialConfig != null && wearDialConfig.saveBezelOverride(override);
    }

    WearDeviceClassifier.ScreenFormFactor effectiveWearScreenFormFactor() {
        WearDialStudioModel.PreviewFrame frame = WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                wearDeviceMode(),
                connectedWearDevices(),
                wearRememberedOrLiveScreenForm(),
                wearFallbackDeviceModelHint(),
                wearDialBezelOverride().wireToken);
        return WearDeviceClassifier.ScreenFormFactor.fromWireToken(frame.wireToken());
    }

    private WearDialConfig.Snapshot wearDialSnapshot(String vehicleId) {
        return wearDialConfig == null
                ? WearDialConfig.Snapshot.DEFAULT
                : wearDialConfig.loadForVehicle(vehicleId, brand.id);
    }

    CustomCarImageStore customCarImages() {
        return customCarImages;
    }

    XiaomiRearCardController xiaomiRearCard() {
        return xiaomiRearCard;
    }

    CarImage.Packaged cockpitOfficialCarImage() {
        if (widgets == null) return null;
        VehicleIdentityAnchor.Evaluation eval = evaluateActiveAntiCrossover();
        if (eval.verdict() == VehicleIdentityAnchor.VerdictKind.FREEZE_MISMATCHED_VEHICLE) {
            return null;
        }
        return widgets.retainedDisplayCarImage();
    }

    Map<String, CarImage.Packaged> cockpitOfficialControlIcons(
            Map<CarAction, BrandAdapter.Control> controls, boolean themeDay) {
        if (widgets == null) return Map.of();
        Map<CarAction, BrandAdapter.Control> effective = (controls == null || controls.isEmpty())
                ? widgets.resolve() : controls;
        return widgets.retainedDisplayControlIcons(effective, themeDay);
    }

    byte[] officialWidgetCarPngBytes() {
        CarImage.Packaged official = cockpitOfficialCarImage();
        if (official == null || official.chunks().isEmpty()) return null;
        try {
            return java.util.Base64.getDecoder().decode(String.join("", official.chunks()));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    boolean saveWearDialConfig(WearDialConfig.TextScale scale, WearDialConfig.BrandProfile profile) {
        return saveWearDialConfig(scale, profile, false);
    }

    boolean saveWearDialConfig(WearDialConfig.TextScale scale, WearDialConfig.BrandProfile profile, boolean forceRevisionBump) {
        if (wearDialConfig == null) return false;
        String activeVehId = activeVehicleId();
        WearDialConfig.Snapshot before = wearDialConfig.loadForVehicle(activeVehId, brand.id);
        WearDialConfig.Snapshot after = wearDialConfig.saveForVehicle(activeVehId, brand.id, scale, profile, forceRevisionBump);
        if (after.revision() != before.revision()) {
            String summary = after.isDefault()
                    ? "默认"
                    : after.buttonSummaryLabel().replace("自定义穿戴表盘 · ", "");
            appendEvent("穿戴表盘设置已更新", brand.name + " · " + summary, false);
            pushWearableConfig();
            changed();
            return true;
        }
        return false;
    }

    WearDialConfig.Snapshot resetWearDialConfig() {
        if (wearDialConfig == null) return WearDialConfig.Snapshot.DEFAULT;
        String activeVehId = activeVehicleId();
        WearDialConfig.Snapshot before = wearDialConfig.loadForVehicle(activeVehId, brand.id);
        WearDialConfig.Snapshot after = wearDialConfig.resetVehicleAndGlobal(activeVehId, brand.id);
        if (after.revision() != before.revision()) {
            appendEvent("穿戴表盘设置已恢复默认", brand.name, false);
            pushWearableConfig();
            changed();
        }
        return after;
    }

    List<CarAction> wearDialCandidateActions() {
        Map<CarAction, BrandAdapter.Control> live = widgets == null ? Map.of() : widgets.resolve();
        JSONObject saved = (!brand.external() && widgets != null) ? widgets.cachedWearReading(false) : null;
        JSONArray cachedMapped = saved == null ? null : saved.optJSONArray("mapped");
        return WearDialConfig.candidateActions(brand, live, cachedMapped, wearDialSnapshot().brandProfile());
    }

    List<CarAction> wearDialDefaultCandidateActions() {
        Map<CarAction, BrandAdapter.Control> live = widgets == null ? Map.of() : widgets.resolve();
        JSONObject saved = (!brand.external() && widgets != null) ? widgets.cachedWearReading(false) : null;
        JSONArray cachedMapped = saved == null ? null : saved.optJSONArray("mapped");
        return WearDialConfig.defaultCandidateActions(brand, live, cachedMapped);
    }

    Map<CarAction, BrandAdapter.Control> resolveLiveControlsSnapshot() {
        return widgets == null ? Map.of() : widgets.resolve();
    }

    String officialCardVehicleName() {
        return widgets == null ? "" : widgets.officialCardVehicleName();
    }

    List<String> connectedWearDevices() {
        return link == null ? List.of() : link.connectedDevices();
    }

    boolean hasActiveWearSession() {
        return link != null && link.hasActiveWearSessions();
    }

    VehicleStatus currentVehicleReading() {
        return widgets == null ? VehicleStatus.EMPTY : widgets.read();
    }

    void pushWearableConfigNow() {
        pushWearableConfig();
    }

    private void pushWearableConfig() {
        if (!serviceRunning || link == null || !link.hasConfirmedSessions() || needsBrandSelection()) return;
        try {
            BrandConfig wireBrand = effectiveWireBrand();
            WearDialConfig.Snapshot dial = wearDialSnapshot();
            JSONObject rawVehicle = widgets == null ? null : widgets.read().json();
            int slotBudget = WearDialConfig.maxAllowedSlots(wireBrand.id, dial.brandProfile());
            JSONObject dialJson = dial.toDialJson(
                    rawVehicle,
                    slotBudget,
                    wireBrand.vehicleType(),
                    wearDialBezelOverride(),
                    effectiveWearScreenFormFactor(),
                    wearRememberedOrLiveScreenForm());
            WearConfig config = new WearConfig(wearableTriggerMode, wearableHaptics, dialJson,
                    wireBrand.id, wireBrand.name, wearableThemeReply(), bandDisplay.json(),
                    activeVehicleId(), vehicleName);
            int fleetCount = diagnosticProbes == null || vehicleProfiles == null
                    ? 1 : Math.max(1, vehicleProfiles.listVehicles().size());
            link.broadcastConfig(config, deliveredSession -> {
                if (diagnosticProbes != null) {
                    diagnosticProbes.wearWireRing().recordOutbound(
                            System.currentTimeMillis(),
                            deliveredSession,
                            "config",
                            "brand=" + wireBrand.id + " fleet=" + fleetCount);
                }
            });
        } catch (JSONException ignored) {
        }
    }

    static int normalizeAutoExitSeconds(int seconds) {
        return seconds <= 0 ? 0 : Math.max(MIN_AUTO_EXIT_SECONDS, Math.min(MAX_AUTO_EXIT_SECONDS, seconds));
    }

    int wearableAutoExitSeconds() { return wearableAutoExitSeconds; }

    void setWearableAutoExitSeconds(int seconds) {
        int next = normalizeAutoExitSeconds(seconds);
        if (wearableAutoExitSeconds == next) return;
        wearableAutoExitSeconds = next;
        prefs.edit().putInt(AUTO_EXIT_SECONDS_KEY, next).apply();
        changed();
    }

    static String normalizeVehicleName(String raw) {
        if (raw == null) return DEFAULT_VEHICLE_NAME;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return DEFAULT_VEHICLE_NAME;
        return trimmed.codePointCount(0, trimmed.length()) > MAX_VEHICLE_NAME_LENGTH
                ? trimmed.substring(0, trimmed.offsetByCodePoints(0, MAX_VEHICLE_NAME_LENGTH)).trim()
                : trimmed;
    }

    void setVehicleName(String raw) {
        String next = normalizeVehicleName(raw);
        if (next.equals(vehicleName)) return;
        vehicleName = next;
        prefs.edit().putString(VEHICLE_NAME_KEY, next).apply();
        if (vehicleProfiles != null && !activeVehicleId().isEmpty()) {
            vehicleProfiles.renameVehicle(activeVehicleId(), next, System.currentTimeMillis());
        }
        appendEvent("车辆名称已更新", next, false);
        pushWearableConfig();
        changed();
    }

    List<UiEvent> uiEvents() { return uiEvents.snapshot(); }

    String exportDiagnostics() {
        String model = (Build.MANUFACTURER + " " + Build.MODEL).trim();
        GalaxyWidgets.Card card = widgets == null ? null : widgets.primary();
        boolean validReading = card != null && widgets.hasValidReading(card.id);
        String invalidReason = card != null && !validReading ? widgets.invalidReadingReason() : "";
        Map<CarAction, BrandAdapter.Control> resolvedControls =
                widgets == null ? java.util.Map.of() : widgets.resolve();
        java.util.Set<String> droppedDuplicateLockSlots =
                (widgets == null || card == null) ? java.util.Set.of() : widgets.droppedDuplicateLockSlots(card);
        String snapshot = WearDiagnostics.formatWidgetSnapshot(
                brand,
                card != null,
                validReading,
                invalidReason,
                isArmed(),
                resolvedControls,
                droppedDuplicateLockSlots);
        if (brand == BrandConfig.LYNKCO) snapshot += lynkKey.diagnostic();
        else if (genericKey.supportedForCurrentBrand()) snapshot += genericKey.diagnostic();
        GalaxyProximity key = loadedCarKey();
        WearVersionTracker.Snapshot wearSnap = wearVersionSnapshot();
        WearConnectionDiagnostics.RuntimeSnapshot wearRuntimeSnap =
                WearConnectionDiagnostics.collectRuntimeSnapshot(this, wearSnap);
        WearConnectionDiagnostics.Diagnosis wearConnDiag = WearConnectionDiagnostics.evaluate(
                wearDeviceMode(),
                serviceRunning,
                link.velaNodeResult(),
                link.status(),
                link.canAuthorize(),
                link.isAuthorizing(),
                wearRuntimeSnap);
        String wearPeerSection = WearDiagnostics.formatWearablePeerSection(
                wearDeviceMode(),
                wearSnap,
                link.connectedDevices(),
                wearableThemeSync().text(),
                link.hasBlueOsTarget(),
                link.blueOsStatus(),
                link.hasZeppTarget(),
                link.zeppStatus(),
                link.zeppListenerDiagnostic(),
                HuaweiWearEnvironment.inspect(this, prefs).summaryLine(),
                link.huaweiStatus(),
                WearConnectionDiagnostics.formatDiagnosticSection(
                        wearRuntimeSnap, wearConnDiag, link.autoResolution()));
        if (watchSelfUpdate != null) {
            wearPeerSection += watchSelfUpdate.diagnosticLine() + "\n";
        }
        long nowMs = System.currentTimeMillis();
        String crashSection = crashRecovery == null
                ? "" : crashRecovery.formatDiagnosticSection(nowMs);
        WearDiagnostics.ExtendedProbeSections extendedProbes = new WearDiagnostics.ExtendedProbeSections(
                FeedbackDiagnosticProbes.collectKeepAliveSection(this),
                FeedbackDiagnosticProbes.collectActiveConfigDigestSection(this),
                FeedbackDiagnosticProbes.collectTargetProviderCatalogSection(this, needsBrandSelection() ? null : brand),
                diagnosticProbes.controlTraces().formatSection(),
                FeedbackDiagnosticProbes.collectBleKeyBlackboxSection(this, nowMs),
                diagnosticProbes.wearWireRing().formatSection());
        return WearDiagnostics.formatSanitizedDiagnosticBundle(
                BuildConfig.VERSION_NAME,
                Build.VERSION.SDK_INT,
                model,
                link.diagnosticSummary(),
                serviceRunning,
                link.status(),
                link.canAuthorize(),
                link.isAuthorizing(),
                wearPeerSection,
                snapshot,
                extendedProbes,
                actions.recentDispatches(),
                brand == BrandConfig.LYNKCO ? lynkKey.recentTransitions()
                        : genericKey.supportedForCurrentBrand() ? genericKey.recentTransitions()
                        : key == null ? List.of() : key.recentTransitions(),
                uiEvents(),
                crashSection);
    }

    void clearUiEvents() {
        uiEvents.clear();
        changed();
    }

    void note(String title, String detail, boolean warning) {
        appendEvent(title, detail, warning);
        changed();
    }

    record BackupInventory(int installedPackCount, int customImageCount) {}
    record BackupRestoreSummary(String activeBrandName, int restoredPackCount, int restoredImageCount) {}

    BackupInventory inspectBackupInventory() {
        int packs = brandPacks == null ? 0 : brandPacks.installed().size();
        int images = customCarImages == null ? 0 : customCarImages.listCustomBrandIds().size();
        return new BackupInventory(packs, images);
    }

    byte[] exportConfigBackupBytes(SharedPreferences homeDisplayPrefs) throws java.io.IOException {
        if (vehicleProfiles != null && !needsBrandSelection() && activeVehicleProfile() != null) {
            vehicleProfiles.saveLiveSnapshotForVehicle(activeVehicleProfile(), brand, System.currentTimeMillis());
        }
        var packItems = new ArrayList<AppConfigBackup.BrandPackItem>();
        if (brandPacks != null) {
            for (BrandPack pack : brandPacks.installed()) {
                byte[] envelope = brandPacks.readInstalledEnvelope(pack.id());
                if (envelope != null && envelope.length > 0) {
                    packItems.add(new AppConfigBackup.BrandPackItem(pack.id(), envelope));
                }
            }
        }
        var imageItems = new ArrayList<AppConfigBackup.CustomImageItem>();
        if (customCarImages != null) {
            for (String brandId : customCarImages.listCustomBrandIds()) {
                byte[] png = customCarImages.readCustomPngBytes(brandId);
                if (png != null && png.length > 0) {
                    imageItems.add(new AppConfigBackup.CustomImageItem(brandId, png));
                }
            }
        }
        return AppConfigBackup.serializeBackup(
                System.currentTimeMillis(),
                BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE,
                AppConfigBackup.safeAll(prefs),
                AppConfigBackup.safeAll(lynkPlanPreferences()),
                AppConfigBackup.safeAll(genericPlanPreferences()),
                AppConfigBackup.safeAll(homeDisplayPrefs),
                packItems,
                imageItems);
    }

    BackupRestoreSummary importConfigBackupBytes(byte[] rawBytes, SharedPreferences homeDisplayPrefs)
            throws java.io.IOException {
        AppConfigBackup.ParsedBackup parsed = AppConfigBackup.parseBackup(rawBytes);

        // 1. Safely disarm and tear down active widget/key/voice sessions on this device.
        actions.revoke();
        disarm("从备份恢复配置");
        suspendCarKey();
        carKey = null;
        clearPendingCrossVehicleVoice();
        voiceIngress.stop();
        miHomeVoiceStatus.cancelTest(brand);
        oppoTestResult = "";
        if (widgets != null) {
            widgets.cancelRefresh("正在从备份恢复配置");
            widgets.setListening(false);
            int guard = 0;
            while (widgets.primary() != null && guard++ < 16) {
                widgets.remove(widgets.primary().id);
            }
        }

        // 2. Restore signed online .brandpack envelopes (skipping if local version is already >= incoming).
        int installedOrUpdatedPacks = 0;
        if (brandPacks != null) {
            for (AppConfigBackup.BrandPackItem item : parsed.brandPacks()) {
                BrandPack incoming = BrandPackStore.verified(item.envelopeBytes());
                BrandPack local = brandPacks.installed(incoming.id());
                if (local != null && local.version() >= incoming.version()) {
                    continue;
                }
                BrandResourceCenter.commit(this, brandPacks, brandPacks.prepare(item.envelopeBytes()), null);
                installedOrUpdatedPacks++;
            }
            loadExternalBrands();
        }

        // 3. Apply sanitized preference maps (forcing disarmed state & preserving local logs/pairing secrets).
        AppConfigBackup.applyRestoredSecondaryPrefs(lynkPlanPreferences(), parsed.lynkPlanPrefs());
        AppConfigBackup.applyRestoredSecondaryPrefs(genericPlanPreferences(), parsed.genericPlanPrefs());
        if (homeDisplayPrefs != null) {
            AppConfigBackup.applyRestoredSecondaryPrefs(homeDisplayPrefs, parsed.homeDisplayPrefs());
        }
        AppConfigBackup.applyRestoredGaragePrefs(prefs, parsed.garagePrefs());

        // 4. Restore custom cutout car images.
        int restoredImages = 0;
        if (customCarImages != null) {
            customCarImages.clearAllCustomImages();
            for (AppConfigBackup.CustomImageItem img : parsed.customImages()) {
                try {
                    customCarImages.saveCustomPngBytes(img.brandId(), img.pngBytes());
                    restoredImages++;
                } catch (java.io.IOException ignored) {
                    // Skip unpackageable images without failing the whole config restore.
                }
            }
        }

        // 5. Reload all in-memory fields cleanly.
        loadExternalBrands();
        if (vehicleProfiles != null) {
            long restoreNowMs = System.currentTimeMillis();
            vehicleProfiles.migrateFromV1IfNeeded(brandOptions(), customCarImages, restoreNowMs);
            vehicleProfiles.reconcileActiveBrand(modules, brandOptions(), restoreNowMs);
        }
        brand = modules.brand();
        reloadBrandScopedPreferences();
        ThemeConfig savedWearTheme = ThemeConfig.parse(prefs.getString(WEARABLE_THEME_KEY, ""));
        wearableTheme = savedWearTheme != null ? savedWearTheme : ThemeConfig.CLASSIC_SYSTEM;
        ThemeConfig savedPhoneTheme = ThemeConfig.parse(prefs.getString(PHONE_THEME_KEY, ""));
        phoneTheme = savedPhoneTheme != null ? savedPhoneTheme : ThemeConfig.CLASSIC_SYSTEM;
        bandDisplay = new BandDisplay(
                prefs.getBoolean(BAND_DISPLAY_TWO_PAGE, false),
                prefs.getLong(BAND_DISPLAY_REV, 0));
        wearableHaptics = prefs.getBoolean(HAPTICS_ENABLED_KEY, true);
        wearableTriggerMode = BandMessage.normalizeTrigger(prefs.getString(TRIGGER_MODE_KEY, TRIGGER_DIALOG));
        wearableAutoExitSeconds = normalizeAutoExitSeconds(
                prefs.getInt(AUTO_EXIT_SECONDS_KEY, DEFAULT_AUTO_EXIT_SECONDS));
        lynkKey.reload();
        genericKey.reload();
        widgets = modules.hasBrand() ? createWidgets() : null;
        actions.onBrandChanged();
        loggedMissingCarImage = false;
        lastLoggedCarImageKey = "";
        OppoVoiceShortcut.sync(this, oppoEnabled());
        syncNotificationListener();
        updateWidgetListening();
        pushWearableConfig();

        String activeLabel = modules.hasBrand() ? brand.name : "待选品牌";
        String detail = "当前座驾：" + activeLabel
                + " · 适配包 +" + installedOrUpdatedPacks
                + " · 自定义车图 " + restoredImages + " 张（车控默认未启用，请重新绑定本机小组件）";
        appendEvent("已恢复配置备份", detail, false);
        changed();
        return new BackupRestoreSummary(activeLabel, installedOrUpdatedPacks, restoredImages);
    }

    void appendEvent(String title, String detail, boolean warning) {
        appendEvent(new UiEvent(System.currentTimeMillis(), title, detail, warning));
    }

    private void appendEvent(UiEvent event) {
        uiEvents.append(event);
    }

    private void saveUiEvents(List<UiEvent> events) {
        JSONArray saved = new JSONArray();
        try {
            for (UiEvent entry : events) saved.put(new JSONObject().put("time", entry.time())
                    .put("title", entry.title()).put("detail", entry.detail()).put("warning", entry.warning()));
            prefs.edit().putString("uiEvents", saved.toString()).apply();
        } catch (JSONException invalid) {
            Log.w(TAG, "Unable to save UI events", invalid);
        }
    }

    private void clearPendingCrossVehicleVoice() {
        PendingCrossVehicleVoice pending = pendingCrossVehicleVoice;
        if (pending == null) return;
        pendingCrossVehicleVoice = null;
        main.removeCallbacks(pending.timeoutCallback());
    }

    private void tryDrainPendingCrossVehicleVoice(boolean forceOnTimeout) {
        PendingCrossVehicleVoice pending = pendingCrossVehicleVoice;
        if (pending == null) return;
        String currentActiveId = activeVehicleId();
        ModuleRegistry.Voice source = pending.accepted().proposal().source();
        if (!pending.targetVehicleId().equals(currentActiveId) || !voiceEnabled(source)) {
            clearPendingCrossVehicleVoice();
            return;
        }
        if (forceOnTimeout || actions.isVoiceControlImmediatelyReady(pending.accepted().proposal())) {
            clearPendingCrossVehicleVoice();
            actions.onVoiceProposal(pending.accepted());
        }
    }

    void setVoiceEnabled(boolean enabled) {
        if (voiceEnabled() == enabled) return;
        modules.setVoiceEnabled(ModuleRegistry.Voice.MI_HOME, brand, enabled);
        if (vehicleProfiles != null) {
            VehicleProfile active = activeVehicleProfile();
            if (active != null && brand.id.equals(active.brandId())) {
                vehicleProfiles.persistVehicleVoiceEnabled(
                        active.vehicleId(), brand, ModuleRegistry.Voice.MI_HOME, enabled);
            }
        }
        if (!enabled) {
            clearPendingCrossVehicleVoice();
            voiceIngress.stop(ModuleRegistry.Voice.MI_HOME);
            miHomeVoiceStatus.cancelTest(brand);
            actions.onMiHomeDisabled();
        }
        syncNotificationListener();
        appendEvent(enabled ? "语音直控已开启" : "语音直控已关闭", "米家语音 · " + vehicleName, false);
        updateWidgetListening();
        changed();
    }

    boolean miHomeAutoDismissNotification() {
        return modules == null || modules.miHomeAutoDismissNotification();
    }

    void setMiHomeAutoDismissNotification(boolean enabled) {
        if (modules == null || modules.miHomeAutoDismissNotification() == enabled) return;
        modules.setMiHomeAutoDismissNotification(enabled);
        appendEvent(enabled ? "米家通知自动清除已开启" : "米家通知自动清除已关闭",
                enabled ? "识别指令后自动清理米家通知" : "保留米家通知便于测试验证", false);
        changed();
    }

    boolean oppoEnabled() { return voiceEnabled(ModuleRegistry.Voice.OPPO); }

    void setOppoEnabled(boolean enabled) {
        if (oppoEnabled() == enabled || needsBrandSelection()) return;
        modules.setVoiceEnabled(ModuleRegistry.Voice.OPPO, brand, enabled);
        if (vehicleProfiles != null) {
            VehicleProfile active = activeVehicleProfile();
            if (active != null && brand.id.equals(active.brandId())) {
                vehicleProfiles.persistVehicleVoiceEnabled(
                        active.vehicleId(), brand, ModuleRegistry.Voice.OPPO, enabled);
            }
        }
        if (!enabled) {
            clearPendingCrossVehicleVoice();
            voiceIngress.stop(ModuleRegistry.Voice.OPPO);
            actions.confirmations.clearOppoPage();
            oppoTestResult = "";
        }
        syncNotificationListener();
        changed();
    }

    boolean anyVehicleVoiceEnabled(ModuleRegistry.Voice source) {
        if (source == null) return false;
        if (voiceEnabled(source)) return true;
        if (vehicleProfiles == null) return false;
        var fleet = currentFleet();
        String activeId = fleet.activeId();
        for (VehicleProfile v : fleet.vehicles) {
            if (v.vehicleId().equals(activeId)) continue;
            BrandConfig vBrand = findBrandConfigById(v.brandId());
            if (vehicleProfiles.isVehicleVoiceEnabled(v.vehicleId(), vBrand, source)) {
                return true;
            }
        }
        return false;
    }

    record BackgroundMiHomeSnapshot(
            List<VehicleProfile> online,
            List<VehicleProfile> voiceOnUnarmed,
            List<VehicleProfile> voiceOffEligible) {
        static final BackgroundMiHomeSnapshot EMPTY =
                new BackgroundMiHomeSnapshot(List.of(), List.of(), List.of());
    }

    BackgroundMiHomeSnapshot backgroundMiHomeFleetSnapshot() {
        if (vehicleProfiles == null) return BackgroundMiHomeSnapshot.EMPTY;
        var fleet = currentFleet();
        if (fleet.vehicles.size() < 2) return BackgroundMiHomeSnapshot.EMPTY;
        String activeId = fleet.activeId();
        List<VehicleProfile> online = new ArrayList<>();
        List<VehicleProfile> voiceOnUnarmed = new ArrayList<>();
        List<VehicleProfile> voiceOffEligible = new ArrayList<>();
        for (VehicleProfile v : fleet.vehicles) {
            if (v.vehicleId().equals(activeId)) continue;
            BrandConfig vBrand = findBrandConfigById(v.brandId());
            if (vBrand == null || vBrand.readOnly() || !MiHomeVoice.supported(vBrand.namespace)) {
                continue;
            }
            boolean voiceOn = vehicleProfiles.isVehicleVoiceEnabled(
                    v.vehicleId(), vBrand, ModuleRegistry.Voice.MI_HOME);
            if (voiceOn) {
                boolean officialOk = !vBrand.external()
                        || (vBrand.pack != null && vBrand.pack.matchesInstalled(getPackageManager()));
                boolean armedReady = v.hasBoundWidget()
                        && v.canRestoreArmedState(vBrand, v.appWidgetId(), "", officialOk);
                if (armedReady) {
                    online.add(v);
                } else {
                    voiceOnUnarmed.add(v);
                }
            } else {
                voiceOffEligible.add(v);
            }
        }
        return new BackgroundMiHomeSnapshot(
                List.copyOf(online),
                List.copyOf(voiceOnUnarmed),
                List.copyOf(voiceOffEligible));
    }

    List<VehicleProfile> backgroundMiHomeOnlineVehicles() {
        return backgroundMiHomeFleetSnapshot().online();
    }

    static boolean shouldNeedNotificationListener(boolean voiceEnabled, boolean oppoEnabled,
                                                  boolean wearServiceEnabled,
                                                  boolean usesGalaxyKeyNotifications,
                                                  boolean lynkKeyRunning) {
        return voiceEnabled || oppoEnabled || wearServiceEnabled
                || usesGalaxyKeyNotifications || lynkKeyRunning;
    }

    boolean needsNotificationListener() {
        return shouldNeedNotificationListener(
                anyVehicleVoiceEnabled(ModuleRegistry.Voice.MI_HOME),
                anyVehicleVoiceEnabled(ModuleRegistry.Voice.OPPO),
                wearServiceEnabled(),
                usesGalaxyKeyNotifications(),
                lynkKey.run() != null);
    }

    boolean usesGalaxyKeyNotifications() {
        return carKey != null && carKey.running()
                && (carKey.hasEnabledAction() || carKey.canUseOfficialNotifications());
    }

    void syncNotificationListener() {
        MiHomeNotificationListener.syncBinding(this);
        syncRestartReceiver();
    }

    void setVoiceListenerConnected(boolean connected) {
        if (voiceListenerConnected == connected) return;
        voiceListenerConnected = connected;
        if (!connected) {
            clearPendingCrossVehicleVoice();
            voiceIngress.stop();
            actions.confirmations.clearMiHome();
            actions.confirmations.clearOppoPage();
        }
        boolean anyOppo = anyVehicleVoiceEnabled(ModuleRegistry.Voice.OPPO);
        boolean anyMiHome = anyVehicleVoiceEnabled(ModuleRegistry.Voice.MI_HOME);
        String source = anyOppo && !anyMiHome ? "小布语音试点" : "米家语音";
        appendEvent(connected ? "通知监听已连接" : "通知监听已断开", source, !connected);
        updateWidgetListening();
        changed();
    }

    boolean listensForVoice(String packageName) {
        ModuleRegistry.Voice source = ModuleRegistry.Voice.fromPackage(packageName);
        return source != null && voiceListenerConnected && anyVehicleVoiceEnabled(source);
    }

    private List<MultiVehicleVoiceRouter.VehicleCandidate> buildVoiceRoutingCandidates(
            ModuleRegistry.Voice source) {
        var fleet = currentFleet();
        if (fleet.vehicles.isEmpty()) {
            if (needsBrandSelection()) return List.of();
            boolean hasCard = widgets != null && widgets.primary() != null;
            boolean liveArmed = isArmed() || hasDeferredControlAuthorization() || hasTransientSetupAuthorizationHold();
            return List.of(new MultiVehicleVoiceRouter.VehicleCandidate(
                    "",
                    vehicleName,
                    brand,
                    true,
                    liveArmed,
                    hasCard,
                    voiceEnabled(source),
                    miHomeCustomRules()));
        }
        String activeId = fleet.activeId();
        List<MultiVehicleVoiceRouter.VehicleCandidate> candidates = new ArrayList<>(fleet.vehicles.size());
        for (VehicleProfile v : fleet.vehicles) {
            boolean isActive = v.vehicleId().equals(activeId);
            BrandConfig vBrand = isActive ? brand : findBrandConfigById(v.brandId());
            boolean voiceOn = isActive
                    ? voiceEnabled(source)
                    : vehicleProfiles.isVehicleVoiceEnabled(v.vehicleId(), vBrand, source);
            boolean bound;
            boolean armed;
            if (isActive) {
                bound = (widgets != null && widgets.primary() != null) || v.hasBoundWidget();
                armed = isArmed() || hasDeferredControlAuthorization() || hasTransientSetupAuthorizationHold();
            } else {
                bound = v.hasBoundWidget();
                boolean officialOk = !vBrand.external()
                        || (vBrand.pack != null && vBrand.pack.matchesInstalled(getPackageManager()));
                armed = v.canRestoreArmedState(vBrand, v.appWidgetId(), "", officialOk);
            }
            MiHomeCustomCommands.Rules rules = miHomeCustomRulesForVehicle(
                    v, vBrand, fleet.brandCount(v));
            candidates.add(new MultiVehicleVoiceRouter.VehicleCandidate(
                    v.vehicleId(),
                    isActive ? vehicleName : v.displayName(),
                    vBrand,
                    isActive,
                    armed,
                    bound,
                    voiceOn,
                    rules));
        }
        return candidates;
    }

    boolean onVoiceNotification(VoiceAdapter.Notice notice) {
        if (notice == null) return false;
        ModuleRegistry.Voice source = ModuleRegistry.Voice.fromPackage(notice.sourcePackage());
        if (source == null || !voiceListenerConnected || !MiHomeNotificationListener.hasAccess(this)) {
            return false;
        }
        if (source != ModuleRegistry.Voice.MI_HOME && !source.isInstalled(this)) {
            return false;
        }
        long nowMs = System.currentTimeMillis();
        long elapsedMs = SystemClock.elapsedRealtime();
        List<MultiVehicleVoiceRouter.VehicleCandidate> candidates = buildVoiceRoutingCandidates(source);
        MultiVehicleVoiceRouter.RouteDecision decision =
                MultiVehicleVoiceRouter.route(candidates, notice, nowMs);

        return switch (decision.verdict()) {
            case IGNORED -> false;
            case DISPATCH_ACTIVE -> {
                VoiceIngress.Accepted accepted = voiceIngress.admitMatchedProposal(
                        decision.target().vehicleId(), notice, decision.proposal(), nowMs, elapsedMs);
                yield accepted != null && actions.onVoiceProposal(accepted);
            }
            case RECORD_BACKGROUND_TEST -> {
                VoiceIngress.Accepted accepted = voiceIngress.admitMatchedProposal(
                        decision.target().vehicleId(), notice, decision.proposal(), nowMs, elapsedMs);
                if (accepted == null) yield false;
                BrandConfig targetBrand = decision.target().brand();
                MiHomeVoiceStatus.TestEntry entry = miHomeVoiceStatus.recordTest(
                        targetBrand, decision.proposal().postedAt(), nowMs);
                String testEntry = entry == null ? "" : " · 测试入口「" + entry.label + "」";
                appendEvent("米家测试通过",
                        "「" + decision.target().displayName() + "」(" + targetBrand.name
                                + ") · 已收到后台 TEST" + testEntry + " · " + decision.proposal().matchedField(),
                        false);
                changed();
                yield true;
            }
            case BLOCKED_BACKGROUND_UNARMED -> {
                VoiceIngress.Accepted accepted = voiceIngress.admitMatchedProposal(
                        decision.target().vehicleId(), notice, decision.proposal(), nowMs, elapsedMs);
                if (accepted == null) yield false;
                BrandConfig targetBrand = decision.target().brand();
                miHomeVoiceStatus.recordControl(
                        targetBrand,
                        nowMs,
                        decision.proposal().label() + " · 已拦截 · " + decision.blockReason());
                lastResult = "米家语音" + decision.proposal().label() + " · " + decision.blockReason();
                appendEvent("后台座驾语音未授权", decision.blockReason(), true);
                changed();
                yield true;
            }
            case BLOCKED_AMBIGUOUS_MULTI_VEHICLE -> {
                VoiceIngress.Accepted accepted = voiceIngress.admitMatchedProposal(
                        "__ambiguous__", notice, decision.proposal(), nowMs, elapsedMs);
                if (accepted == null) yield false;
                lastResult = "米家语音已拦截 · " + decision.blockReason();
                appendEvent("多车米家指令冲突拦截", decision.blockReason(), true);
                changed();
                yield true;
            }
            case SWITCH_AND_DISPATCH -> {
                String targetId = decision.target().vehicleId();
                VoiceIngress.Accepted accepted = voiceIngress.admitMatchedProposal(
                        targetId, notice, decision.proposal(), nowMs, elapsedMs);
                if (accepted == null) yield false;
                appendEvent("多车语音自动切车",
                        "匹配后台座驾「" + decision.target().displayName() + "」指令「"
                                + decision.proposal().label() + "」，已自动切换座驾",
                        false);
                switchToVehicle(targetId);
                if (actions.isVoiceControlImmediatelyReady(accepted.proposal())) {
                    yield actions.onVoiceProposal(accepted);
                }
                boolean mayAwaitInitialWidgetFrame = widgets != null
                        && (isArmed() || hasDeferredControlAuthorization() || hasTransientSetupAuthorizationHold());
                if (!mayAwaitInitialWidgetFrame) {
                    yield actions.onVoiceProposal(accepted);
                }
                Runnable timeout = () -> tryDrainPendingCrossVehicleVoice(true);
                pendingCrossVehicleVoice = new PendingCrossVehicleVoice(targetId, accepted, timeout);
                main.postDelayed(timeout, CROSS_VEHICLE_VOICE_READY_WAIT_MS);
                yield true;
            }
        };
    }

    private boolean canReceiveVoice(ModuleRegistry.Voice source, BrandConfig current) {
        return voiceListenerConnected && modules.voiceEnabled(source, current)
                && MiHomeNotificationListener.hasAccess(this)
                && (source == ModuleRegistry.Voice.MI_HOME || source.isInstalled(this));
    }

    boolean miHomeReady() { return canReceiveVoice(ModuleRegistry.Voice.MI_HOME, brand); }

    private static boolean allowLegacyBrandMiHomeFallback(VehicleProfile profile, int sameBrandCount) {
        if (profile == null || sameBrandCount <= 1) return true;
        return profile.vehicleId().equals(VehicleProfile.deterministicMigratedId(profile.brandId()));
    }

    private MiHomeCustomCommands.Rules miHomeCustomRulesForVehicle(
            VehicleProfile profile,
            BrandConfig targetBrand,
            int sameBrandCount) {
        if (miHomeCustomCommands == null || targetBrand == null) {
            return MiHomeCustomCommands.Rules.DEFAULT;
        }
        if (profile == null) {
            return miHomeCustomCommands.load(targetBrand.id);
        }
        return miHomeCustomCommands.loadForVehicle(
                profile.vehicleId(),
                targetBrand.id,
                allowLegacyBrandMiHomeFallback(profile, sameBrandCount));
    }

    MiHomeCustomCommands.Rules miHomeCustomRules() {
        var fleet = currentFleet();
        if (fleet.active != null && brand.id.equals(fleet.active.brandId())) {
            return miHomeCustomRulesForVehicle(fleet.active, brand, fleet.brandCount(fleet.active));
        }
        return miHomeCustomRules(brand);
    }

    MiHomeCustomCommands.Rules miHomeCustomRules(BrandConfig targetBrand) {
        if (miHomeCustomCommands == null || targetBrand == null) {
            return MiHomeCustomCommands.Rules.DEFAULT;
        }
        var fleet = currentFleet();
        if (fleet.active != null && targetBrand.id.equals(fleet.active.brandId())) {
            return miHomeCustomRulesForVehicle(fleet.active, targetBrand, fleet.brandCount(fleet.active));
        }
        return miHomeCustomCommands.load(targetBrand.id);
    }

    private List<MiHomeCustomCommands.SiblingRuleEntry> buildSiblingMiHomeRuleEntries(
            VehicleProfileStore.Fleet fleet,
            String excludeVehicleId) {
        if (fleet == null || fleet.vehicles.size() < 2) return List.of();
        List<MiHomeCustomCommands.SiblingRuleEntry> out = new ArrayList<>();
        for (VehicleProfile v : fleet.vehicles) {
            if (v.vehicleId().equals(excludeVehicleId)) continue;
            BrandConfig vBrand = findBrandConfigById(v.brandId());
            MiHomeCustomCommands.Rules rules = miHomeCustomRulesForVehicle(
                    v, vBrand, fleet.brandCount(v));
            out.add(new MiHomeCustomCommands.SiblingRuleEntry(
                    v.vehicleId(), v.displayName(), vBrand, rules));
        }
        return out;
    }

    String miHomeCommandCode(MiHomeVoice.Command command) {
        return miHomeCustomRules().effectiveCode(brand.namespace, command);
    }

    MiHomeCustomCommands.ValidationResult saveMiHomeCustomPrefix(String rawPrefix) {
        if (miHomeCustomCommands == null) {
            return MiHomeCustomCommands.ValidationResult.fail("存储未就绪");
        }
        var fleet = currentFleet();
        VehicleProfile active = (fleet.active != null && brand.id.equals(fleet.active.brandId()))
                ? fleet.active : null;
        int sameBrandCount = active == null ? 1 : fleet.brandCount(active);
        String activeId = active == null ? "" : active.vehicleId();

        MiHomeCustomCommands.Rules current = miHomeCustomRules();
        MiHomeCustomCommands.ValidationResult check =
                MiHomeCustomCommands.validatePrefix(brand, current, rawPrefix);
        if (!check.valid()) return check;
        MiHomeCustomCommands.Rules next = current.withPrefix(check.normalized());
        MiHomeCustomCommands.ValidationResult siblingCheck =
                MiHomeCustomCommands.validateNoSiblingConflict(
                        activeId, brand, next, buildSiblingMiHomeRuleEntries(fleet, activeId));
        if (!siblingCheck.valid()) return siblingCheck;

        if (!next.equals(current)) {
            miHomeCustomCommands.saveForVehicle(activeId, brand.id, next, sameBrandCount <= 1);
            String detail = check.normalized().isEmpty()
                    ? ("恢复默认前缀 " + brand.namespace)
                    : ("专属前缀「" + check.normalized() + "」");
            appendEvent("米家指令前缀已更新", vehicleName + " · " + detail, false);
            changed();
        }
        return check;
    }

    MiHomeCustomCommands.ValidationResult saveMiHomeCommandOverride(
            MiHomeVoice.Command command,
            String rawOverride) {
        if (miHomeCustomCommands == null) {
            return MiHomeCustomCommands.ValidationResult.fail("存储未就绪");
        }
        var fleet = currentFleet();
        VehicleProfile active = (fleet.active != null && brand.id.equals(fleet.active.brandId()))
                ? fleet.active : null;
        int sameBrandCount = active == null ? 1 : fleet.brandCount(active);
        String activeId = active == null ? "" : active.vehicleId();

        MiHomeCustomCommands.Rules current = miHomeCustomRules();
        MiHomeCustomCommands.ValidationResult check =
                MiHomeCustomCommands.validateCommandOverride(brand, current, command, rawOverride);
        if (!check.valid()) return check;
        MiHomeCustomCommands.Rules next = current.withCommandOverride(command, check.normalized());
        MiHomeCustomCommands.ValidationResult siblingCheck =
                MiHomeCustomCommands.validateNoSiblingConflict(
                        activeId, brand, next, buildSiblingMiHomeRuleEntries(fleet, activeId));
        if (!siblingCheck.valid()) return siblingCheck;

        if (!next.equals(current)) {
            miHomeCustomCommands.saveForVehicle(activeId, brand.id, next, sameBrandCount <= 1);
            String label = MiHomeVoice.commandLabel(brand.namespace, command);
            String detail = check.normalized().isEmpty()
                    ? (label + " 已恢复跟随前缀")
                    : (label + " 已设为自定义通知内容");
            appendEvent("米家自定义指令已更新", vehicleName + " · " + detail, false);
            changed();
        }
        return check;
    }

    void resetAllMiHomeCustomCommands() {
        if (miHomeCustomCommands == null) return;
        var fleet = currentFleet();
        VehicleProfile active = (fleet.active != null && brand.id.equals(fleet.active.brandId()))
                ? fleet.active : null;
        int sameBrandCount = active == null ? 1 : fleet.brandCount(active);
        String activeId = active == null ? "" : active.vehicleId();

        MiHomeCustomCommands.Rules current = miHomeCustomRules();
        if (current.isDefault()) return;
        miHomeCustomCommands.resetForVehicle(activeId, brand.id, sameBrandCount <= 1);
        appendEvent("米家自定义指令已恢复默认", vehicleName + " · " + brand.namespace, false);
        changed();
    }

    void startMiHomeTest(MiHomeVoiceStatus.TestEntry entry) {
        miHomeVoiceStatus.startTest(brand, entry, System.currentTimeMillis());
        changed();
    }

    void recordVoiceTest(VoiceAdapter.Proposal proposal) {
        String field = proposal.matchedField();
        if (proposal.source() == ModuleRegistry.Voice.OPPO) {
            oppoTestResult = "已收到测试通知（" + field + "）";
            appendEvent("小布通知测试通过", "已收到测试通知 · " + field, false);
        } else {
            MiHomeVoiceStatus.TestEntry entry = miHomeVoiceStatus.recordTest(brand,
                    proposal.postedAt(), System.currentTimeMillis());
            String testEntry = entry == null ? "" : " · 测试入口「" + entry.label + "」";
            appendEvent("米家测试通过", brand.name + " · 已收到 TEST" + testEntry + " · " + field, false);
        }
        changed();
    }

    void reportMiHomeControl(String action, MiHomeVoiceStatus.ControlStage stage, String detail) {
        String outcome = stage.label + (detail.isEmpty() ? "" : " · " + detail);
        miHomeVoiceStatus.recordControl(brand, System.currentTimeMillis(), action + " · " + outcome);
        lastResult = "米家语音" + action + " · " + outcome;
        appendEvent(stage.label, "米家语音" + action + (detail.isEmpty() ? "" : " · " + detail), stage.warning);
        changed();
    }

    void setScreen(boolean visible, Runnable observer) {
        setScreen(visible, observer, null);
    }

    void setScreen(boolean visible, Runnable observer, Runnable keyTelemetryObserver) {
        boolean opening = visible && !screenVisible;
        if (opening) phoneForegroundRevision++;
        screenVisible = visible;
        this.observer = observer;
        this.keyTelemetryObserver = visible ? keyTelemetryObserver : null;
        if (!visible) {
            main.removeCallbacks(keyTelemetryUiUpdate);
        }
        if (opening) {
            link.onHostUiForeground();
            link.discoverVela();
            link.recheckZeppLoopback();
        }
        updateWidgetListening();
        if (visible && widgets != null && widgets.flushDirtyReadings()) {
            GalaxyWidgets.Card current = widgets.primary();
            if (current != null) onWidgetChange(current.id);
        }
        if (visible && carKey != null) carKey.recheckMonitoring();
        if (opening && lynkKey.run() != null) lynkKey.recheckMonitoring();
        if (opening && genericKey.run() != null) genericKey.recheckMonitoring();
        if (visible) {
            tryResumeWearCommunication();
            tryResumeKeyMonitoring();
        }
    }

    void tryResumeWearCommunication() {
        boolean permission = Build.VERSION.SDK_INT < 31 || checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        if (!SppRecovery.resumeService(wearServiceEnabled(), serviceRunning, permission)) {
            if (wearServiceEnabled() && !permission) note("穿戴通信待恢复", "请允许附近设备权限后打开 App", true);
            return;
        }
        try {
            startForegroundService(new android.content.Intent(this, BandService.class));
        } catch (RuntimeException restricted) {
            note("穿戴通信待恢复", "系统限制后台启动，请打开 App 恢复通信", true);
        }
    }

    WearDeviceMode wearDeviceMode() { return link.deviceMode(); }

    WearAutoModeResolver.SelectionPolicy wearSelectionPolicy() { return link.selectionPolicy(); }

    WearAutoModeResolver.Resolution wearAutoResolution() { return link.autoResolution(); }

    void refreshWearAutoDetection() { link.refreshAutoResolution(true); }

    String wearRememberedOrLiveScreenForm() { return link.rememberedOrLiveScreenForm(); }

    String wearFallbackDeviceModelHint() { return link.fallbackDeviceModelHint(); }

    WearAutoModeResolver.Peer detectedInstallerPeer() { return link.detectedInstallerPeer(); }

    WearVersionTracker.Snapshot wearVersionSnapshot() { return link.wearVersionSnapshot(); }

    PhoneWatchSelfUpdateCoordinator.PhoneUiState watchSelfUpdateUiState() {
        return watchSelfUpdate == null
                ? PhoneWatchSelfUpdateCoordinator.buildPhoneUiState(
                        false, false, false, false, false,
                        PhoneWatchSelfUpdateCoordinator.RelayPhase.IDLE, 0, null, "")
                : watchSelfUpdate.uiState();
    }

    void triggerOneTapWatchUpgrade() {
        if (watchSelfUpdate != null) watchSelfUpdate.triggerOneTapWatchUpgrade();
    }

    void maybeRefreshWatchSelfUpdateCache() {
        if (watchSelfUpdate != null) watchSelfUpdate.maybeRefreshInBackground();
    }

    String installedWearVersion() { return link.wearVersionSnapshot().version(); }

    boolean recordPendingWearInstall(ModuleRegistry.Wear transport,
                                     String version,
                                     boolean lite,
                                     String deviceLabel,
                                     long installedAtMs) {
        boolean changed = link.recordPendingWearInstall(transport, version, lite, deviceLabel, installedAtMs);
        if (changed) changed();
        return changed;
    }

    boolean syncInstallerWearStatus() {
        WearInstallerLink.InstallerWearStatus status = WearInstallerLink.queryInstallerWearStatus(this);
        if (status == null) return false;
        return recordPendingWearInstall(
                status.transport(),
                status.version(),
                status.lite(),
                status.deviceLabel(),
                status.installedAtMs());
    }

    void setWearAutoDetectPolicy() {
        if (link.selectionPolicy() == WearAutoModeResolver.SelectionPolicy.AUTO_DETECT) {
            link.refreshAutoResolution(true);
            changed();
            return;
        }
        appendEvent("穿戴设备类型已切换", "自动识别（推荐）", false);
        link.setAutoDetectPolicy(screenVisible);
        changed();
    }

    void claimWearAutoAmbiguousMode(WearDeviceMode preferredMode) {
        if (preferredMode == null) return;
        appendEvent("穿戴自动识别已选定", preferredMode.shortLabel, false);
        link.claimAutoAmbiguousMode(preferredMode, screenVisible);
        changed();
    }

    void dismissWearSwitchSuggestion(String dismissKey) {
        link.dismissManualSwitchSuggestion(dismissKey);
        changed();
    }

    void setWearDeviceMode(WearDeviceMode mode) {
        WearDeviceMode target = mode == null ? WearDeviceMode.AUTO : mode;
        if (target == WearDeviceMode.AUTO) {
            setWearAutoDetectPolicy();
            return;
        }
        if (link.selectionPolicy() == WearAutoModeResolver.SelectionPolicy.MANUAL_LOCKED
                && target == link.deviceMode()) {
            return;
        }
        appendEvent("穿戴设备类型已锁定", target.shortLabel, false);
        link.setDeviceMode(target, screenVisible);
        changed();
    }

    boolean wearServiceEnabled() { return modules.wearEnabled(); }

    void setWearServiceEnabled(boolean enabled) {
        boolean changed = modules.wearEnabled() != enabled;
        modules.setWearEnabled(enabled);
        if (changed) syncNotificationListener();
        else syncRestartReceiver();
    }

    static final long REPEAT_HELLO_UI_REFRESH_THROTTLE_MS = 15_000L;
    private WearTransport.Session lastHelloUiRefreshSession;
    private long lastHelloUiRefreshElapsedMs = -1L;

    static boolean shouldRefreshUiOnWearHello(
            boolean versionChanged,
            ModuleRegistry.Wear transport,
            WearTransport.Session previousHelloSession,
            WearTransport.Session currentSession,
            long lastUiRefreshElapsedMs,
            long nowElapsedMs) {
        if (versionChanged) return true;
        if (transport != ModuleRegistry.Wear.VELA && transport != ModuleRegistry.Wear.SPP) {
            return false;
        }
        if (previousHelloSession == null || !previousHelloSession.equals(currentSession)) {
            return true;
        }
        return lastUiRefreshElapsedMs < 0L
                || nowElapsedMs < lastUiRefreshElapsedMs
                || (nowElapsedMs - lastUiRefreshElapsedMs) >= REPEAT_HELLO_UI_REFRESH_THROTTLE_MS;
    }

    private void onWearDisconnected(WearTransport.Session session) {
        if (session != null && session.equals(lastHelloUiRefreshSession)) {
            lastHelloUiRefreshSession = null;
            lastHelloUiRefreshElapsedMs = -1L;
        }
        diagnosticProbes.wearWireRing().recordInbound(
                System.currentTimeMillis(), session, "disconnect", "穿戴会话断开");
        if (watchSelfUpdate != null) watchSelfUpdate.onWatchSppDisconnected(session);
        actions.disconnect(session);
        link.sessions().onDisconnected(session);
        link.refreshAutoResolution(false);
        if (themeSync.disconnected(session)) {
            scheduleThemeSyncExpiry();
            if (!wearableTheme.isClassic()) changed();
        }
    }

    void setService(boolean running) {
        if (serviceRunning == running) return;
        serviceRunning = running;
        if (running) {
            link.start(screenVisible);
        } else {
            if (widgets != null) widgets.cancelRefresh("穿戴通信已停止");
            actions.finishControlObservation();
            if (watchSelfUpdate != null) watchSelfUpdate.stop();
            link.stop();
        }
        syncNotificationListener();
        updateWidgetListening();
        changed();
    }

    void setServiceRunning(boolean running) {
        if (serviceRunning == running) return;
        serviceRunning = running;
    }

    boolean wantsAnyKeyMonitoring() {
        return (carKey != null && (carKey.running() || carKey.wantsMonitoring()))
                || lynkKey.run() != null || lynkKey.wantsMonitoring()
                || genericKey.run() != null || genericKey.wantsMonitoring();
    }

    private void syncRestartReceiver() {
        KeyMonitorRestartReceiver.syncEnabled(this,
                KeyMonitorRestartReceiver.shouldEnable(
                        wearServiceEnabled(),
                        wantsAnyKeyMonitoring() || hasAnyStandbyKeyCandidate(),
                        needsNotificationListener()));
    }

    void updateWidgetListening() {
        syncRestartReceiver();
        if (widgets == null) return;
        // A background cold start can have no other listener. Keep receiving the recovery frame
        // only for the bounded wait, even when voice, watch and key monitoring are all off.
        if (setupGrace.pending()) {
            widgets.setListening(true);
            return;
        }
        boolean armed = isArmed() || hasDeferredControlAuthorization();
        boolean keyMonitoringRunning = wantsAnyKeyMonitoring();
        boolean activeSurfaceConsumer = QuickTiles.hasListeningTiles()
                || (xiaomiRearCard != null && xiaomiRearCard.isActive());
        widgets.setListening(ControlPolicy.shouldListenWidgets(
                screenVisible, serviceRunning, voiceEnabled() && voiceListenerConnected,
                keyMonitoringRunning, armed, widgets.isConfiguring(), activeSurfaceConsumer));
    }

    void galaxyProximityChanged() {
        syncNotificationListener();
        updateWidgetListening();
        syncStandbyKeyMonitorService();
        changed();
    }

    private ControlPolicy.AuthorizationRecord savedAuthorization() {
        return new ControlPolicy.AuthorizationRecord(
                prefs.getString(ARMED_BRAND, ""),
                prefs.getInt(ARMED_CARD_ID, AppWidgetManager.INVALID_APPWIDGET_ID),
                prefs.getInt(ARMED_PACK_VERSION, ControlPolicy.AuthorizationRecord.NO_PACK_VERSION),
                prefs.getString(ARMED_PACK_SHA256, ""));
    }

    private boolean matchesControlAuthorization(int candidateCardId) {
        boolean officialMatched = !brand.external()
                || (brand.pack != null && brand.pack.matchesInstalled(getPackageManager()));
        return savedAuthorization().matches(brand.id, brand.external(), brand.pack,
                candidateCardId, officialMatched, updatingCurrentBrandPack);
    }

    private void clearSavedAuthorization() {
        prefs.edit().remove(ARMED_CARD_ID).remove(ARMED_BRAND)
                .remove(ARMED_PACK_VERSION).remove(ARMED_PACK_SHA256).apply();
    }

    private void clearControlAuthorization() {
        setupGrace.clear();
        authorizationGeneration++;
        armedCardId = AppWidgetManager.INVALID_APPWIDGET_ID;
        clearSavedAuthorization();
    }

    boolean hasDeferredControlAuthorization() {
        return armedCardId != AppWidgetManager.INVALID_APPWIDGET_ID
                && widgets != null && widgets.primary() == null
                && matchesControlAuthorization(armedCardId)
                && widgets.hasPersistedCard(armedCardId);
    }

    private boolean isBoundAuthorizedCardInTransientSetup() {
        if (brand.readOnly() || armedCardId == AppWidgetManager.INVALID_APPWIDGET_ID || widgets == null) {
            return false;
        }
        GalaxyWidgets.Card card = widgets.primary();
        return card != null
                && card.id == armedCardId
                && matchesControlAuthorization(card.id)
                && brand.recognizedIconsOnly()
                && (widgets.showsSetup(card) || widgets.showsUnavailable(card));
    }

    boolean hasTransientSetupAuthorizationHold() {
        return setupGrace.holding(SystemClock.elapsedRealtime()) && isBoundAuthorizedCardInTransientSetup();
    }

    private void onSetupDisarmGraceExpired() {
        if (armedCardId != AppWidgetManager.INVALID_APPWIDGET_ID
                && !isArmed()
                && !hasDeferredControlAuthorization()) {
            disarm("小组件持续处于未登录或未就绪态超 30 秒");
        } else {
            updateWidgetListening();
        }
    }

    private ControlPolicy.DisarmDecision evaluateWidgetAuthorization() {
        return setupGrace.evaluate(
                armedCardId != AppWidgetManager.INVALID_APPWIDGET_ID,
                isArmed(),
                hasDeferredControlAuthorization(),
                isBoundAuthorizedCardInTransientSetup(),
                SystemClock.elapsedRealtime());
    }

    void tryResumeKeyMonitoring() {
        if (widgets == null || needsBrandSelection()) {
            syncStandbyKeyMonitorService();
            return;
        }
        if (widgets.primary() == null && armedCardId != AppWidgetManager.INVALID_APPWIDGET_ID
                && matchesControlAuthorization(armedCardId)
                && widgets.hasPersistedCard(armedCardId)) {
            widgets.restore();
        }
        if (isArmed()) {
            if (brand == BrandConfig.LYNKCO) {
                lynkKey.resumeMonitoring();
            } else if (hasCarKey()) {
                GalaxyProximity key = openCarKey();
                if (key != null) key.resumeMonitoring();
            } else if (genericKey.supportedForCurrentBrand()) {
                genericKey.resumeMonitoring();
            }
        }
        syncStandbyKeyMonitorService();
    }

    boolean isActiveVehicleKeyServiceRunning() {
        return (carKey != null && carKey.running())
                || (lynkKey != null && lynkKey.run() != null)
                || (genericKey != null && genericKey.run() != null);
    }

    List<MultiVehicleKeyStandbyRouter.StandbyCandidate> resolveStandbyKeyCandidates() {
        if (vehicleProfiles == null || prefs == null) return List.of();
        boolean shizukuOn = actions != null && actions.jump != null && actions.jump.enabled();
        boolean activeFollowerMatched = evaluateActiveAntiCrossover().verdict()
                == VehicleIdentityAnchor.VerdictKind.ALLOW;
        return MultiVehicleKeyStandbyRouter.resolveStandbyCandidates(
                prefs, vehicleProfiles, this::findBrandConfigById, shizukuOn, activeFollowerMatched);
    }

    boolean hasAnyStandbyKeyCandidate() {
        return !resolveStandbyKeyCandidates().isEmpty();
    }

    boolean shouldRunStandbyKeyMonitorService() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || standbyPausedForSession
                || isActiveVehicleKeyServiceRunning()
                || GalaxyKeyScan.missingPermissions(this).length != 0) {
            return false;
        }
        if (vehicleProfiles != null && vehicleProfiles.isPrimaryVehicleLocked()) {
            return false;
        }
        List<MultiVehicleKeyStandbyRouter.StandbyCandidate> candidates = resolveStandbyKeyCandidates();
        return !MultiVehicleKeyStandbyRouter.buildMergedFilterSpecs(
                candidates, MultiVehicleKeyStandbyRouter.MAX_TOTAL_STANDBY_FILTERS).isEmpty();
    }

    void invalidateAuxiliaryStandbyScanCache() {
        cachedAuxStandbyCandidates = null;
        cachedAuxFleetAudioAddresses = null;
        cachedAuxStandbyAtElapsedMs = -1L;
    }

    void syncStandbyKeyMonitorService() {
        invalidateAuxiliaryStandbyScanCache();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        syncRestartReceiver();
        if (!shouldRunStandbyKeyMonitorService()) {
            if (StandbyKeyMonitorService.isRunning()) {
                try {
                    stopService(new android.content.Intent(this, StandbyKeyMonitorService.class));
                } catch (RuntimeException ignored) {
                }
            }
            return;
        }
        try {
            startForegroundService(new android.content.Intent(this, StandbyKeyMonitorService.class)
                    .setAction(StandbyKeyMonitorService.ACTION_REFRESH));
        } catch (RuntimeException restricted) {
            // Will auto-resume on next foreground visibility, boot, or Bluetooth state recovery.
        }
    }

    private void notifyStandbyServiceRefresh() {
        if (StandbyKeyMonitorService.isRunning()) {
            syncStandbyKeyMonitorService();
        }
    }

    void pauseStandbyMonitoringForSession() {
        standbyPausedForSession = true;
        multiVehicleKeyStandby.resetRuntimeState();
        appendEvent("后台多车无感待命已暂停", "切换座驾或重新开启无感钥匙监测后自动恢复", false);
        changed();
    }

    void clearStandbySessionPause() {
        standbyPausedForSession = false;
    }

    List<GenericKeyBroadcastParser.FilterSpec> auxiliaryStandbyFilterSpecsForActiveScan() {
        if (vehicleProfiles != null && vehicleProfiles.isPrimaryVehicleLocked()) {
            return List.of();
        }
        List<MultiVehicleKeyStandbyRouter.StandbyCandidate> candidates = resolveStandbyKeyCandidates();
        if (candidates.isEmpty()) return List.of();
        return MultiVehicleKeyStandbyRouter.buildMergedFilterSpecs(candidates, 4);
    }

    List<android.bluetooth.le.ScanFilter> auxiliaryStandbyScanFilters() {
        return MultiVehicleKeyStandbyRouter.toAndroidScanFilters(auxiliaryStandbyFilterSpecsForActiveScan());
    }

    MultiVehicleKeyStandbyRouter.ActiveKeyBusyState currentActiveKeyBusyState() {
        if (carKey != null && carKey.running()) {
            MultiVehicleKeyStandbyRouter.ActiveKeyBusyState s = carKey.activeBusyState();
            if (s != null) return s;
        }
        if (lynkKey != null && lynkKey.run() != null) {
            MultiVehicleKeyStandbyRouter.ActiveKeyBusyState s = lynkKey.activeBusyState();
            if (s != null) return s;
        }
        if (genericKey != null && genericKey.run() != null) {
            MultiVehicleKeyStandbyRouter.ActiveKeyBusyState s = genericKey.activeBusyState();
            if (s != null) return s;
        }
        boolean ctrlBusy = actions != null && actions.controlPause() != ActionRouter.ControlPause.NONE;
        return new MultiVehicleKeyStandbyRouter.ActiveKeyBusyState(
                false, false, ctrlBusy, false, -127, MultiVehicleKeyStandbyRouter.DEFAULT_UNLOCK_DBM);
    }

    MultiVehicleKeyStandbyRouter.SeedHandoff consumeStandbyKeySeed(String vehicleId, long nowElapsedMs) {
        return multiVehicleKeyStandby.consumeSeedForVehicle(vehicleId, nowElapsedMs);
    }

    @android.annotation.SuppressLint("MissingPermission")
    void onBluetoothAclConnectedForKeyStandby(android.bluetooth.BluetoothDevice device) {
        if (device == null) return;
        String address;
        try {
            address = GenericKeyProfile.normalizeMac(device.getAddress());
        } catch (SecurityException denied) {
            return;
        }
        if (address.isEmpty()) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(() -> handleCarAudioStandbyConnectedOnMain(address));
            return;
        }
        handleCarAudioStandbyConnectedOnMain(address);
    }

    private void handleCarAudioStandbyConnectedOnMain(String normalizedAddress) {
        if (vehicleProfiles == null) return;
        List<MultiVehicleKeyStandbyRouter.StandbyCandidate> candidates = resolveStandbyKeyCandidates();
        if (candidates.isEmpty()) return;
        long nowElapsed = SystemClock.elapsedRealtime();
        long nowWall = System.currentTimeMillis();
        MultiVehicleKeyStandbyRouter.RouteDecision decision =
                multiVehicleKeyStandby.evaluateCarAudioConnected(
                        normalizedAddress,
                        candidates,
                        currentActiveKeyBusyState(),
                        (candId, audio) -> vehicleProfiles.canAutoSwitchActiveVehicle(candId, nowWall, audio),
                        nowElapsed);
        if (!decision.shouldSwitch()) return;
        String targetId = decision.target().vehicleId();
        standbyPausedForSession = false;
        multiVehicleKeyStandby.markAutoSwitchCompleted(targetId, null, nowElapsed);
        if (tryAutoSwitchToVehicle(targetId, true)) {
            appendEvent("多车无感自动归位", decision.detail(), false);
            changed();
        }
    }

    boolean onAuxiliaryKeyScanResult(android.bluetooth.le.ScanResult result) {
        if (result == null || vehicleProfiles == null) return false;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(() -> onAuxiliaryKeyScanResult(result));
            return false;
        }
        if (vehicleProfiles.listVehicles().size() < 2) return false;
        long nowElapsed = SystemClock.elapsedRealtime();
        List<MultiVehicleKeyStandbyRouter.StandbyCandidate> candidates = cachedAuxStandbyCandidates;
        Set<String> fleetAudio = cachedAuxFleetAudioAddresses;
        if (candidates == null
                || fleetAudio == null
                || cachedAuxStandbyAtElapsedMs < 0L
                || nowElapsed < cachedAuxStandbyAtElapsedMs
                || (nowElapsed - cachedAuxStandbyAtElapsedMs) >= STANDBY_SCAN_CACHE_TTL_MS) {
            candidates = resolveStandbyKeyCandidates();
            fleetAudio = candidates.isEmpty()
                    ? Set.of()
                    : MultiVehicleKeyStandbyRouter.collectAllFleetCarAudioAddresses(
                            prefs, vehicleProfiles, this::findBrandConfigById);
            cachedAuxStandbyCandidates = candidates;
            cachedAuxFleetAudioAddresses = fleetAudio;
            cachedAuxStandbyAtElapsedMs = nowElapsed;
        }
        if (candidates.isEmpty()) return false;
        long nowWall = System.currentTimeMillis();
        MultiVehicleKeyStandbyRouter.ObservedAdFrame frame =
                multiVehicleKeyStandby.parseScanResult(result, nowElapsed);
        if (frame == null) return false;
        MultiVehicleKeyStandbyRouter.RouteDecision decision =
                multiVehicleKeyStandby.evaluateBleFrame(
                        frame,
                        candidates,
                        fleetAudio,
                        currentActiveKeyBusyState(),
                        (candId, audio) -> vehicleProfiles.canAutoSwitchActiveVehicle(candId, nowWall, audio),
                        nowElapsed);
        if (decision.prewarmShizuku() && actions != null && actions.jump != null) {
            actions.jump.prewarmForProximityApproach();
        }
        if (!decision.shouldSwitch()) return false;
        String targetId = decision.target().vehicleId();
        multiVehicleKeyStandby.markAutoSwitchCompleted(targetId, decision.seedHandoff(), nowElapsed);
        if (tryAutoSwitchToVehicle(targetId, false)) {
            appendEvent("多车无感自动归位", decision.detail(), false);
            changed();
            return true;
        }
        multiVehicleKeyStandby.consumeSeedForVehicle(targetId, nowElapsed);
        return false;
    }

    private void restoreControlAuthorization() {
        // A previous vehicle's deadline must never revoke this binding.
        setupGrace.clear();
        widgets.restore();
        ControlPolicy.AuthorizationRecord saved = savedAuthorization();
        authorizationGeneration++;
        armedCardId = saved.cardId();
        if (armedCardId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            if (prefs.contains(ARMED_BRAND) || prefs.contains(ARMED_PACK_VERSION) || prefs.contains(ARMED_PACK_SHA256)) {
                clearSavedAuthorization();
            }
            updateWidgetListening();
            return;
        }
        boolean sameBrand = brand.id.equals(saved.brandId());
        if (sameBrand && evaluateWidgetAuthorization() != ControlPolicy.DisarmDecision.DISARM_NOW) {
            updateWidgetListening();
            return;
        }
        boolean externalRuleRequiresReauth = sameBrand && brand.external();
        disarm(externalRuleRequiresReauth ? "外置品牌适配规则变更需重新核对" : "启动核对小组件授权未满足条件");
        if (externalRuleRequiresReauth) {
            lastResult = "适配规则已变更或缺少规则摘要，已保留" + brand.name + "小组件绑定，请核对车辆后重新开启车控授权";
        }
    }

    void arm() {
        if (brand.readOnly() || updatingCurrentBrandPack) return;
        if (brand.external() && (brand.pack == null || !brand.pack.hasVerifiedPayload()
                || !brand.pack.matchesInstalled(getPackageManager()))) {
            setResult("请先核对" + brand.name + "官方 App 与适配包状态");
            return;
        }
        GalaxyWidgets.Card card = widgets == null ? null : widgets.primary();
        boolean hasReady = card != null && widgets.resolve().values().stream()
                .anyMatch(BrandAdapter.Control::ready);
        if (ControlPolicy.canArm(card != null, hasReady)) {
            setupGrace.clear();
            ControlPolicy.AuthorizationRecord record = ControlPolicy.AuthorizationRecord.forBrand(
                    brand.id, card.id, brand.external(), brand.pack);
            authorizationGeneration++;
            armedCardId = card.id;
            var edit = prefs.edit().putInt(ARMED_CARD_ID, record.cardId()).putString(ARMED_BRAND, record.brandId());
            if (brand.external()) {
                edit.putInt(ARMED_PACK_VERSION, record.packVersion())
                        .putString(ARMED_PACK_SHA256, record.packSha256());
            } else {
                edit.remove(ARMED_PACK_VERSION).remove(ARMED_PACK_SHA256);
            }
            String liveModelText = widgets.officialCardVehicleName();
            String livePx = widgets.currentCanonicalCarKeyHash();
            boolean hasSysCfg = widgets.hasSystemConfigure(card);
            String liveSig = widgets.providerIdentity() != null && !livePx.isEmpty()
                    ? (widgets.providerIdentity() + ":" + livePx)
                    : livePx;
            if (!liveSig.isEmpty()) {
                edit.putString("armedCardSignature", liveSig);
            }
            edit.apply();
            boolean resumedDeferredKey = false;
            if (brand == BrandConfig.LYNKCO) {
                resumedDeferredKey = lynkKey.restoreDeferredMonitoringOnArm();
            } else if (hasCarKey()) {
                GalaxyProximity key = openCarKey();
                if (key != null) resumedDeferredKey = key.restoreDeferredMonitoringOnArm();
            } else if (genericKey.supportedForCurrentBrand()) {
                resumedDeferredKey = genericKey.restoreDeferredMonitoringOnArm();
            }
            if (vehicleProfiles != null) {
                VehicleIdentityAnchor capturedAnchor = VehicleIdentityAnchor.capture(
                        liveModelText, livePx, hasSysCfg);
                vehicleProfiles.updateActiveAuthorization(
                        brand, card.id, true, liveSig, capturedAnchor, System.currentTimeMillis());
            }
            appendEvent("车控授权已开启", "当前" + brand.name + "中号卡片", false);
            updateWidgetListening();
            if (resumedDeferredKey) {
                tryResumeKeyMonitoring();
            }
            changed();
        } else {
            setResult("请先核对" + brand.name + "卡片按钮和车况");
        }
    }

    void disarm() {
        disarm("");
    }

    void disarm(String reason) {
        clearPendingCrossVehicleVoice();
        boolean preserveKeyResume = shouldPreserveKeyResumeOnDisarm(reason);
        actions.revoke();
        if (brand == BrandConfig.LYNKCO) lynkKey.pauseForDisarm(preserveKeyResume);
        if (genericKey.supportedForCurrentBrand()) genericKey.pauseForDisarm(preserveKeyResume);
        boolean hadSaved = armedCardId != AppWidgetManager.INVALID_APPWIDGET_ID
                || prefs.contains(ARMED_CARD_ID) || prefs.contains(ARMED_BRAND)
                || prefs.contains(ARMED_PACK_VERSION) || prefs.contains(ARMED_PACK_SHA256);
        if (!hadSaved) {
            pauseCarKeyForDisarm(preserveKeyResume);
            return;
        }
        int currentWidgetId = widgets != null && widgets.primary() != null
                ? widgets.primary().id
                : AppWidgetManager.INVALID_APPWIDGET_ID;
        clearControlAuthorization();
        pauseCarKeyForDisarm(preserveKeyResume);
        if (vehicleProfiles != null && !updatingCurrentBrandPack) {
            vehicleProfiles.updateActiveAuthorization(
                    brand, currentWidgetId, false, "", null, System.currentTimeMillis());
        }
        String detail = ControlPolicy.formatDisarmEventDetail(reason);
        appendEvent("车控授权已关闭", detail, false);
        updateWidgetListening();
        changed();
    }

    void refreshOnPhone() {
        ActionRouter.ControlPause pause = actions.controlPause();
        if (pause == ActionRouter.ControlPause.DISPATCH || pause == ActionRouter.ControlPause.WIDGET_UPDATE) return;
        actions.refresh((state, note) -> setResult(note));
    }

    private void scheduleWearReplyUiUpdate() {
        if (observer == null) return;
        // Coalesce synchronous request/submission updates and keep UI code out of reply encoding.
        main.removeCallbacks(wearReplyUiUpdate);
        main.post(wearReplyUiUpdate);
    }

    /**
     * Lightweight main-thread UI refresh strictly for high-frequency proximity BLE RSSI / ranging
     * status updates. Coalesces rapid scan frames when the phone UI is visible and performs zero
     * background widget tree traversals, QuickTile component syncs, or rear-screen IPC broadcasts
     * when the Activity is stopped.
     */
    private void deliverKeyTelemetryUiUpdate() {
        if (!screenVisible) return;
        if (keyTelemetryObserver != null) {
            keyTelemetryObserver.run();
        } else if (observer != null) {
            observer.run();
        }
    }

    void keyTelemetryChanged() {
        if (!screenVisible || (keyTelemetryObserver == null && observer == null)) return;
        main.removeCallbacks(keyTelemetryUiUpdate);
        main.post(keyTelemetryUiUpdate);
    }

    void changed() {
        invalidateAuxiliaryStandbyScanCache();
        main.removeCallbacks(keyTelemetryUiUpdate);
        if (link != null && !observedLink.equals(link.status())) {
            observedLink = link.status();
            appendEvent("手环通信", observedLink, WearDiagnostics.isWarningStatus(observedLink));
        }
        boolean rearActive = xiaomiRearCard != null && xiaomiRearCard.isActive();
        if (widgets != null && (screenVisible || QuickTiles.hasListeningTiles() || rearActive || !widgets.hasDirtyPrimaryReading())) {
            Map<CarAction, BrandAdapter.Control> current = widgets.resolve();
            BrandAdapter.Control lock = current.get(CarAction.LOCK);
            String block = isArmed() && lock != null && !isTransientBlock(lock) ? lock.blockedReason() : "";
            observedBlock = recordObservedBlock("车锁暂不可用", block, observedBlock);

            String windowBlock = "";
            if (isArmed()) {
                for (Map.Entry<CarAction, BrandAdapter.Control> entry : current.entrySet()) {
                    BrandAdapter.Control item = entry.getValue();
                    if (entry.getKey().isWindow() && !item.blockedReason().isEmpty() && !isTransientBlock(item)) {
                        windowBlock = entry.getKey().label + ": " + item.blockedReason();
                        break;
                    }
                }
            }
            observedWindowBlock = recordObservedBlock("车窗暂不可用", windowBlock, observedWindowBlock);
        }
        if (quickTilesEnabled()) {
            QuickTileIcons.syncActiveVehicleTileIcons(this);
        }
        QuickTiles.syncComponentsEnabled(this);
        QuickTiles.refreshListening();
        if (xiaomiRearCard != null) xiaomiRearCard.onAppStateChanged();
        if (smartAlerts != null) smartAlerts.onAppStateChanged();
        if (observer != null) observer.run();
    }

    private static boolean isTransientBlock(BrandAdapter.Control control) {
        return ControlPolicy.isTransientWidgetBlock(control.slotState(), control.blockedReason());
    }

    private String recordObservedBlock(String title, String block, String previous) {
        if (!block.equals(previous) && !block.isEmpty()) {
            appendEvent(title, block + " · 车辆状态「" + widgets.read().motion() + "」", true);
        }
        return block;
    }

    private void onWidgetChange(int id) {
        if (widgets != null && widgets.primary() == null
                && armedCardId != AppWidgetManager.INVALID_APPWIDGET_ID && widgets.hasPersistedCard(armedCardId)) {
            widgets.restore();
        }
        if (vehicleProfiles != null && widgets != null && widgets.primary() != null) {
            VehicleProfile curVeh = activeVehicleProfile();
            GalaxyWidgets.Card prim = widgets.primary();
            if (curVeh != null && brand.id.equals(curVeh.brandId())
                    && curVeh.appWidgetId() != prim.id
                    && !isWidgetOwnedBySiblingVehicle(brand.id, curVeh.vehicleId(), prim.id)) {
                vehicleProfiles.updateActiveAuthorization(
                        brand, prim.id, isArmed(), prefs.getString("armedCardSignature", ""),
                        null, System.currentTimeMillis());
                syncActiveVehicleWidgetSlotPolicy(widgets);
            }
        }
        boolean wasWaiting = setupGrace.pending();
        ControlPolicy.DisarmDecision decision = evaluateWidgetAuthorization();
        if (decision == ControlPolicy.DisarmDecision.DISARM_NOW) {
            disarm("小组件已移除或持续未就绪");
        } else if (wasWaiting != setupGrace.pending()) {
            updateWidgetListening();
        }
        if (lynkKey.run() != null && lynkKey.cardState() == LynkKeyAutomation.CardState.NEEDS_REVIEW) lynkKey.revokeWidget();
        if (genericKey.run() != null && genericKey.cardState() == GenericKeyAutomation.CardState.NEEDS_REVIEW) genericKey.revokeWidget();
        if (lynkKey.run() != null && lynkKey.cardState() == LynkKeyAutomation.CardState.READY) lynkKey.recheckMonitoring();
        if (genericKey.run() != null && genericKey.cardState() == GenericKeyAutomation.CardState.READY) genericKey.recheckMonitoring();
        evaluateOfficialAppUpgradeHealth();
        actions.onWidgetChange(id);
        tryDrainPendingCrossVehicleVoice(false);
        boolean nowPlugged = vehiclePluggedIn();
        if (lastObservedVehiclePlugged == null || lastObservedVehiclePlugged != nowPlugged) {
            lastObservedVehiclePlugged = nowPlugged;
            if (carKey != null) carKey.recheckMonitoring();
            if (lynkKey.run() != null) lynkKey.recheckMonitoring();
            if (genericKey.run() != null) genericKey.recheckMonitoring();
        }
        LedgerChargeSessionTracker.observeFromApp(
                this, cockpitEffectiveReading(evaluateActiveAntiCrossover()), nowPlugged, System.currentTimeMillis());
        tryResumeKeyMonitoring();
        changed();
    }

    OfficialAppUpgradeDetector.UpgradeAlert activeOfficialUpgradeAlert() {
        return activeOfficialUpgradeAlert;
    }

    void dismissOfficialUpgradeAlert(OfficialAppUpgradeDetector.UpgradeAlert alert) {
        if (alert == null) return;
        OfficialAppUpgradeDetector.dismissAlertForVersion(prefs, alert.brandId(), alert.currentVersionCode());
        activeOfficialUpgradeAlert = null;
        changed();
    }

    private void evaluateOfficialAppUpgradeHealth() {
        if (needsBrandSelection() || widgets == null) {
            activeOfficialUpgradeAlert = null;
            return;
        }
        GalaxyWidgets.Card card = widgets.primary();
        OfficialAppUpgradeDetector.AppVersion installed =
                OfficialAppUpgradeDetector.queryInstalledVersion(this, brand.packageName);
        if (card == null || installed == null) {
            activeOfficialUpgradeAlert = null;
            return;
        }
        boolean setupOrConfig = widgets.isConfiguring()
                || widgets.showsSetup(card)
                || widgets.needsConfiguration(card);
        boolean loading = widgets.isPrimaryCarImageRefreshing();
        boolean validReading = widgets.hasValidReading(card.id);
        int controlCount = widgets.resolve().size();
        OfficialAppUpgradeDetector.UpgradeAlert alert = OfficialAppUpgradeDetector.evaluateObservation(
                prefs,
                brand,
                installed,
                true,
                setupOrConfig,
                loading,
                validReading,
                controlCount);
        activeOfficialUpgradeAlert = alert;
        if (alert != null && alert.newlyTriggeredLog()) {
            appendEvent("检测到" + brand.appName + "升级后小组件解析异常", alert.logDetail(), true);
        }
    }

    void setResult(String value) {
        lastResult = value;
        boolean warning = value.contains("失败") || value.contains("未知") || value.contains("超时")
                || value.contains("请") || value.contains("不可") || value.contains("失效");
        String message = value.replace("已发送命令", "指令已发送");
        int separator = message.indexOf(" · ");
        if (separator > 0) appendEvent(message.substring(separator + 3), message.substring(0, separator), warning);
        else appendEvent(message, "", warning);
        changed();
    }

    static String formatFailureResultText(String title, String detail) {
        String safeTitle = title == null ? "" : title;
        String safeDetail = detail == null ? "" : detail;
        return safeDetail.isEmpty() ? safeTitle : (safeTitle + " · " + safeDetail);
    }

    static UiEvent buildFailureUiEvent(long timeMs, String title, String detail) {
        return new UiEvent(timeMs, title == null ? "" : title, detail == null ? "" : detail, true);
    }

    void setFailureResult(String title, String detail) {
        lastResult = formatFailureResultText(title, detail);
        appendEvent(buildFailureUiEvent(System.currentTimeMillis(), title, detail));
        changed();
    }

    private void onBandMessage(WearTransport.Session session, byte[] data) {
        if (!link.isCurrent(session)) return;
        try {
            BandMessage request = BandMessage.decode(data);
            if (request == null) return;
            if (BandMessage.WATCH_UPDATE_REQUEST_TYPE.equals(request.type())) {
                link.confirm(session);
                String modeDetail = request.watchUpdateRequest() == null
                        ? "" : ("mode=" + request.watchUpdateRequest().mode());
                diagnosticProbes.wearWireRing().recordInbound(
                        System.currentTimeMillis(), session, request.type(), modeDetail);
                if (watchSelfUpdate != null) {
                    watchSelfUpdate.onWatchUpdateRequest(session, request.watchUpdateRequest());
                }
                return;
            }
            if (BandMessage.WATCH_UPDATE_PROGRESS_TYPE.equals(request.type())) {
                link.confirm(session);
                String prgDetail = request.watchUpdateProgress() == null
                        ? "" : (request.watchUpdateProgress().state() + " " + request.watchUpdateProgress().percent() + "%");
                diagnosticProbes.wearWireRing().recordInbound(
                        System.currentTimeMillis(), session, request.type(), prgDetail);
                if (watchSelfUpdate != null) {
                    watchSelfUpdate.onWatchUpdateProgress(session, request.watchUpdateProgress());
                }
                return;
            }
            if (widgets == null) return;
            link.confirm(session);
            if (!"car_image".equals(request.type())
                    && !"control_icon".equals(request.type())
                    && !BandMessage.THEME_ASSET_FEATURE.equals(request.type())) {
                String reqDetail = "hello".equals(request.type())
                        ? ("ver=" + request.bandApp() + " lite=" + request.lite())
                        : (request.action() != null ? ("action=" + request.action().id)
                                : (!request.vehicleId().isEmpty() ? "vehicleSwitch" : ""));
                diagnosticProbes.wearWireRing().recordInbound(
                        System.currentTimeMillis(), session, request.type(), reqDetail);
            }
            Log.i(TAG, "event=request_received" + ActionRouter.requestFields(request));
            switch (request.type()) {
                case "hello" -> {
                    long helloNowMs = System.currentTimeMillis();
                    boolean versionChanged = WearVersionTracker.recordHello(
                            WearVersionTracker.prefsStore(prefs),
                            session.transport(),
                            request.bandApp(),
                            request.lite(),
                            request.screenForm(),
                            helloNowMs);
                    link.sessions().recordHello(session, request.bandApp(), request.lite(), helloNowMs);
                    link.sessions().recordScreenForm(session, request.screenForm());
                    link.refreshAutoResolution(false);
                    long helloElapsedMs = SystemClock.elapsedRealtime();
                    if (session.transport() == ModuleRegistry.Wear.BLUEOS_BLE && link.sessions().isLiteSession(session)) {
                        updateThemeSyncLite(session, versionChanged);
                    } else if (shouldRefreshUiOnWearHello(
                            versionChanged,
                            session.transport(),
                            lastHelloUiRefreshSession,
                            session,
                            lastHelloUiRefreshElapsedMs,
                            helloElapsedMs)) {
                        lastHelloUiRefreshSession = session;
                        lastHelloUiRefreshElapsedMs = helloElapsedMs;
                        changed();
                    }
                    BrandConfig helloBrand = effectiveWireBrand();
                    sendReply(session, request.id(), () -> {
                        if (diagnosticProbes != null) {
                            diagnosticProbes.wearWireRing().recordOutbound(
                                    System.currentTimeMillis(), session, "hello-reply",
                                    "ver=" + BuildConfig.VERSION_NAME + " brand=" + helloBrand.id);
                        }
                    }, () -> buildHelloReply(session, request.id(), helloBrand));
                    if (session.transport() == ModuleRegistry.Wear.SPP && watchSelfUpdate != null) {
                        watchSelfUpdate.onWatchSppHello(session, request);
                    }
                }
                case "status" -> {
                    KeyRuntimeHistory.INSTANCE.statusRequested(SystemClock.elapsedRealtime());
                    if (link.sessions().recordStatusRequest(session)) changed();
                    if (session.transport() == ModuleRegistry.Wear.VELA) {
                        WearSessionRegistry.StatusLiteDecision decision =
                                link.sessions().resolveStatusLiteMode(session, request.themeSync() != null);
                        if (decision.isLiteSession()) {
                            boolean liteMarked = WearVersionTracker.markVelaLite(
                                    WearVersionTracker.prefsStore(prefs), true);
                            updateThemeSyncLite(session, liteMarked);
                        } else {
                            boolean liteCleared = false;
                            if (decision.transition() == WearSessionRegistry.LiteTransition.CLEAR_LITE) {
                                liteCleared = WearVersionTracker.markVelaLite(
                                        WearVersionTracker.prefsStore(prefs), false);
                            }
                            updateThemeSync(session, request.themeSync(), liteCleared);
                        }
                    } else if (WearLink.supportsCapability(session.transport(), WearTransport.Capability.THEME_SYNC)) {
                        updateThemeSync(session, request.themeSync(), false);
                    }
                    link.sessions().recordThemeDay(session, request.themeDay());
                    if (WearLink.supportsCapability(session.transport(), WearTransport.Capability.BAND_DISPLAY)) {
                        saveBandDisplay(bandDisplay.accept(request.bandDisplay()));
                    }
                    reply(session, request, "ready", brand.readOnly() && widgets.read().updatedAt() == 0
                            ? "暂无官方车况，请在手机打开官方 App" : "已读取手机车况");
                }
                case "refresh" -> {
                    GalaxyWidgets host = widgets;
                    var card = host.primary();
                    boolean[] completed = {false};
                    actions.refreshWithEvidence((state, note, evidence) -> {
                        completed[0] = true;
                        if (host == widgets && host.primary() == card && link.isCurrent(session)) {
                            reply(session, request, state, note, evidence);
                        }
                    });
                    if (!completed[0]) host.supportWearRefresh(() -> widgets == host && link.isCurrent(session)
                            && actions.controlPause() == ActionRouter.ControlPause.NONE);
                }
                case "prepare", "execute" -> {
                    if (brand.readOnly()) reply(session, request, "blocked", "当前品牌仅支持读取车况");
                    else if ("prepare".equals(request.type())) actions.prepare(session, request);
                    else actions.execute(session, request);
                }
                case "cancel" -> handleWearCancelRequest(session, request);
                case "car_image" -> sendCarImageChunk(session, request);
                case "control_icon" -> sendControlIconChunk(session, request);
                case BandMessage.THEME_ASSET_FEATURE -> sendThemeAssetChunk(session, request);
                case BandMessage.OPEN_PHONE_FEATURE -> handleWearOpenPhoneRequest(session, request);
                case BandMessage.SWITCH_VEHICLE_FEATURE -> handleWearSwitchVehicleRequest(session, request);
                case BandMessage.CONFIRM_VEHICLE_SWITCH_FEATURE -> handleWearConfirmVehicleSwitchRequest(session, request);
            }
        } catch (JSONException invalid) {
            Log.w(TAG, "Invalid band message");
        }
    }

    private void handleWearCancelRequest(WearTransport.Session session, BandMessage request) {
        LockedActionQueue.CancelOutcome outcome = actions.cancelFromWear(session, request);
        if (outcome != null && request.wantsCancelAck()) {
            String status = outcome.wearReplyStatus();
            String msg = outcome.wearReplyMessage();
            sendReply(session, request.id(),
                    () -> {
                        if (diagnosticProbes != null) {
                            diagnosticProbes.wearWireRing().recordOutbound(
                                    System.currentTimeMillis(), session, "cancel_ack:" + status, "req=cancel · " + msg);
                        }
                    },
                    () -> BandMessage.cancelAck(request.id(), status, msg, outcome.queueId()));
        }
    }

    private void handleWearSwitchVehicleRequest(WearTransport.Session session, BandMessage request) {
        if (vehicleProfiles == null) {
            reply(session, request, "blocked", "车库尚未就绪");
            return;
        }
        String targetId = request.vehicleId();
        VehicleProfile target = vehicleProfiles.getVehicle(targetId);
        if (target == null) {
            reply(session, request, "blocked", "未找到该车辆，请在手机我的车库核对");
            return;
        }
        if (!target.vehicleId().equals(activeVehicleId())) {
            switchToVehicle(target.vehicleId());
            appendEvent("穿戴端切换座驾", "已从穿戴端切换至「" + target.displayName() + "」", false);
        } else {
            vehicleProfiles.recordManualVehicleSwitch(target.vehicleId(), System.currentTimeMillis());
        }
        String readyNote = brand.readOnly() && widgets.read().updatedAt() == 0
                ? "暂无官方车况，请在手机打开官方 App"
                : ("已切换至" + target.displayName());
        reply(session, request, "ready", readyNote);
    }

    private void handleWearConfirmVehicleSwitchRequest(WearTransport.Session session, BandMessage request) {
        String activeId = activeVehicleId();
        if (vehicleProfiles == null || activeId.isEmpty() || !activeId.equals(request.vehicleId())) {
            reply(session, request, "blocked", "当前座驾已变化，请重新核对");
            return;
        }
        confirmTwinSwitchForActiveVehicle();
        appendEvent("穿戴端确认同品牌切车", "已确认官方 App 切换至「" + vehicleName + "」", false);
        reply(session, request, "ready", "已确认切换至" + vehicleName);
    }

    private void handleWearOpenPhoneRequest(WearTransport.Session session, BandMessage request) {
        GalaxyWidgets.Card card = widgets == null ? null : widgets.primary();
        boolean hasBoundCard = card != null;
        boolean cardNeedsConfig = hasBoundCard
                && (widgets.isConfiguring() || widgets.showsSetup(card) || widgets.needsConfiguration(card));
        boolean readOnlyNoData = brand.readOnly() && widgets.read().updatedAt() == 0;
        WearSetupGuide.Prompt prompt = WearSetupGuide.resolvePrompt(
                needsBrandSelection(),
                brand.name,
                hasBoundCard,
                cardNeedsConfig,
                readOnlyNoData,
                screenVisible,
                WearSetupGuide.areNotificationsEnabled(this));
        WearSetupGuide.deliverToPhone(this, screenVisible, prompt);
        appendEvent("穿戴端请求手机设置", prompt.notificationTitle() + " · " + prompt.wearReplyMessage(), false);
        reply(session, request, prompt.status(), prompt.wearReplyMessage());
    }

    void reply(WearTransport.Session session, BandMessage request, String state, String note) {
        reply(session, request, state, note, GalaxyWidgets.RefreshEvidence.OTHER);
    }

    static boolean warnOnWearRefresh(String state, GalaxyWidgets.RefreshEvidence evidence) {
        return !"refreshed".equals(state)
                && !("cached".equals(state) && evidence == GalaxyWidgets.RefreshEvidence.SAME_TIME);
    }

    private void reply(WearTransport.Session session, BandMessage request, String state, String note,
                       GalaxyWidgets.RefreshEvidence evidence) {
        boolean statusReply = "status".equals(request.type()) && "ready".equals(state);
        Runnable recordDelivered = !statusReply
                ? () -> {
                    if (diagnosticProbes != null) {
                        String outDetail = "req=" + request.type()
                                + (request.action() == null ? "" : ("/" + request.action().id))
                                + (note == null || note.isEmpty() ? "" : (" · " + note));
                        diagnosticProbes.wearWireRing().recordOutbound(
                                System.currentTimeMillis(), session, state, outDetail);
                    }
                }
                : null;
        if ("prepare".equals(request.type()) && !"confirm".equals(state)) {
            note("操作暂不可用", brand.defaultActionLabel(request.action()) + " · " + note, true);
        }
        if ("refresh".equals(request.type())) {
            note(note, "穿戴刷新", warnOnWearRefresh(state, evidence));
        }
        ActionRouter.LockedQueueWireSnapshot queueSnap =
                BandMessage.WAITING_UNLOCK_FEATURE.equals(state) && actions != null
                        ? actions.activeLockedQueueSnapshot() : null;
        long remMs = queueSnap == null ? 0L : queueSnap.remainingMs();
        long qId = queueSnap == null ? 0L : queueSnap.queueId();
        if ("execute".equals(request.type()) && request.compactAck()) {
            sendReply(session, request.id(), recordDelivered,
                    () -> BandMessage.executeAck(request.id(), state, note, remMs, qId));
        } else {
            var attempt = statusReply
                    ? link.sessions().statusReplies.begin(session, this::scheduleWearReplyUiUpdate) : null;
            sendReply(session, request.id(), recordDelivered, attempt, withState(session, () -> {
                JSONObject r = BandMessage.reply(request.id(), state, note);
                if (remMs > 0L) {
                    r.put("remainingMs", remMs);
                    if (qId > 0L) r.put("queueId", qId);
                }
                return r;
            }));
        }
    }

    private JSONObject buildHelloReply(WearTransport.Session session, String id, BrandConfig brand)
            throws JSONException {
        ModuleRegistry.Wear transport = session.transport();
        boolean blueOs = transport == ModuleRegistry.Wear.BLUEOS_BLE;
        boolean lite = blueOs && link.sessions().isLiteSession(session);
        boolean compact = blueOs && !link.isBlueOsDynamicMtuActive();
        JSONObject hello = BandMessage.helloReply(id, BuildConfig.VERSION_NAME)
                .put("brand", brand.id).put("brandName", brand.name);
        if (!compact) {
            WearDialConfig.Snapshot dial = wearDialSnapshot();
            hello.put("vehicleType", brand.vehicleType().id)
                    .put("haptics", wearableHaptics)
                    .put("trigger", wearableTriggerMode)
                    .put("theme", lite ? null : wearableThemeReply())
                    .put("dial", dial.toDialJson(
                            null,
                            WearDialConfig.maxAllowedSlots(brand.id, dial.brandProfile()),
                            brand.vehicleType(),
                            wearDialBezelOverride(),
                            effectiveWearScreenFormFactor(),
                            wearRememberedOrLiveScreenForm()));
        }
        String vehicleId = activeVehicleId();
        if (!vehicleId.isEmpty()) hello.put("vehicleId", vehicleId);

        if (compact) {
            applyBlueOsHelloFields(hello, null, null, lite);
            return compactBlueOsHelloReplyFor20B(hello);
        }
        if (blueOs || transport == ModuleRegistry.Wear.ZEPP_LOOPBACK) {
            return applyBlueOsHelloFields(hello, WearConfig.sanitizeBlueOsTheme(hello.optJSONObject("theme")),
                    bandDisplay.json(), lite);
        }
        if (transport == ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE) {
            return applyHuaweiHelloFields(hello, hello.optJSONObject("theme"), bandDisplay.json());
        }
        if (transport == ModuleRegistry.Wear.VELA) {
            hello.put("bandDisplay", bandDisplay.json()).put("autoExitSeconds", wearableAutoExitSeconds);
        }
        JSONArray features = hello.getJSONArray("features");
        features.put(BandMessage.COMPACT_EXECUTE_ACK).put(WearThemeSync.FEATURE)
                .put(BandMessage.WAITING_UNLOCK_FEATURE).put(BandMessage.CANCEL_ACK_FEATURE)
                .put(BandMessage.SWITCH_VEHICLE_FEATURE);
        if (transport == ModuleRegistry.Wear.SPP) features.put(BandMessage.WATCH_APK_RELAY_FEATURE);
        return hello;
    }

    private void sendThemeAssetChunk(WearTransport.Session session, BandMessage request) {
        if (themeAssetReplies == null) themeAssetReplies = new ThemeAssetReplies(this);
        if (session.transport() == ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE) {
            ThemeAssetReplies.RawAsset raw = themeAssetReplies.loadRawVelaAsset(request, wearableTheme.online());
            var reqAsset = request.themeAsset();
            String fileName = (raw == null || reqAsset == null)
                    ? ""
                    : HuaweiWearConfig.onlineThemeFileName(reqAsset.id(), reqAsset.version(), raw.day());
            boolean queued = raw != null && !fileName.isEmpty()
                    && link.enqueueHuaweiFile(session, fileName, raw.bytes(), null);
            String text = BandMessage.encodeReply(request.id(),
                    () -> queued
                            ? BandMessage.themeAssetReply(request.id(), raw.sha256(), raw.bytes().length, 0, 1, "")
                                    .put("fileTransfer", true)
                                    .put("fileName", fileName)
                            : BandMessage.themeAssetReply(request.id(), "", 0, 0, 0, ""),
                    error -> Log.e(TAG, "event=huawei_theme_asset_reply_failed", error)).text();
            link.send(session, text, failure -> Log.i(TAG, "event=huawei_theme_asset_send_failed"));
            return;
        }
        boolean vela = session.transport() == ModuleRegistry.Wear.VELA;
        String text = BandMessage.encodeReply(request.id(),
                () -> themeAssetReplies.reply(request, wearableTheme.online(), vela),
                error -> Log.e(TAG, "event=theme_asset_reply_failed", error)).text();
        link.send(session, text, failure -> Log.i(TAG, "event=theme_asset_send_failed"));
    }

    static boolean shouldLogCarImageSyncStart(String previousKey, long previousAtMs, String nextKey, long nowMs) {
        return nextKey != null && !nextKey.isEmpty()
                && (!nextKey.equals(previousKey) || nowMs - previousAtMs >= CAR_IMAGE_LOG_DEDUP_MS);
    }

    private void sendCarImageChunk(WearTransport.Session session, BandMessage request) {
        WearDialConfig.Snapshot dialSnap = wearDialSnapshot();
        WearDialConfig.CarMode carMode = dialSnap.brandProfile().carMode();
        if (carMode.disablesCarImage()) {
            sendPackagedChunk(session, request, null, false);
            return;
        }
        CarImage.Packaged override = customCarImages == null
                ? null : customCarImages.packagedByHashForVehicle(activeVehicleId(), brand.id, carMode, request.imageHash());
        CarImage.Packaged image = override != null ? override : widgets.carImage(request.imageHash());
        if (request.imageIndex() == 0 && image != null) {
            long now = System.currentTimeMillis();
            String logKey = session.transport().name() + ":" + brand.id + ":" + image.hash();
            if (shouldLogCarImageSyncStart(lastLoggedCarImageKey, lastLoggedCarImageAtMs, logKey, now)) {
                lastLoggedCarImageKey = logKey;
                lastLoggedCarImageAtMs = now;
                String kind = override != null ? "自定义相册车图" : "官方卡片车图";
                appendEvent("同步车辆图片", "向穿戴端发送" + kind + "（" + image.chunks().size() + " 片）", false);
            }
        }
        if (session.transport() == ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE) {
            String hash = request.imageHash();
            byte[] pngBytes = (image != null && image.hash().equals(hash))
                    ? CarImage.decodePackagedBytes(image)
                    : null;
            String fileName = pngBytes == null ? "" : HuaweiWearConfig.carImageFileName(hash);
            boolean queued = pngBytes != null && !fileName.isEmpty()
                    && link.enqueueHuaweiFile(session, fileName, pngBytes, null);
            String text = BandMessage.encodeReply(request.id(),
                    () -> queued
                            ? BandMessage.carImageReply(request.id(), hash, 0, 1, "")
                                    .put("fileTransfer", true)
                                    .put("fileName", fileName)
                            : BandMessage.carImageReply(request.id(), hash, 0, 0, ""),
                    error -> Log.e(TAG, "event=huawei_car_image_reply_failed", error)).text();
            link.send(session, text, reason -> Log.i(TAG, "event=huawei_car_image_send_failed reason=" + reason));
            return;
        }
        sendPackagedChunk(session, request, image, false);
    }

    private void sendControlIconChunk(WearTransport.Session session, BandMessage request) {
        sendPackagedChunk(session, request, widgets.controlIcon(request.imageHash()), true);
    }

    private void sendPackagedChunk(WearTransport.Session session, BandMessage request, CarImage.Packaged packaged, boolean controlIcon) {
        String hash = request.imageHash();
        int index = request.imageIndex();
        String label = controlIcon ? "control_icon" : "car_image";
        String text = BandMessage.encodeReply(request.id(), () -> {
            if (packaged == null || !packaged.hash().equals(hash) || index < 0 || index >= packaged.chunks().size()) {
                return controlIcon ? BandMessage.controlIconReply(request.id(), hash, index, 0, "")
                        : BandMessage.carImageReply(request.id(), hash, index, 0, "");
            }
            return controlIcon
                    ? BandMessage.controlIconReply(request.id(), hash, index, packaged.chunks().size(), packaged.chunks().get(index))
                    : BandMessage.carImageReply(request.id(), hash, index, packaged.chunks().size(), packaged.chunks().get(index));
        }, error -> Log.e(TAG, "event=" + label + "_reply_failed id=" + request.id(), error)).text();
        link.send(session, text, reason -> Log.i(TAG, "event=" + label + "_send_failed id=" + request.id() + " reason=" + reason));
    }

    void send(WearTransport.Session session, String id, BandMessage.ReplyBuilder builder) {
        sendReply(session, id, withState(session, builder));
    }

    private BandMessage.ReplyBuilder withState(WearTransport.Session session, BandMessage.ReplyBuilder builder) {
        ModuleRegistry.Wear transport = session.transport();
        boolean blueOs = transport == ModuleRegistry.Wear.BLUEOS_BLE;
        Boolean themeDay = link.sessions().themeDayFor(session);
        return () -> {
            JSONObject base = builder.build();
            boolean huawei = transport == ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE;
            if ((blueOs || huawei) && isBlueOsCompactConfirmReply(base)) return base;
            boolean lite = (blueOs || transport == ModuleRegistry.Wear.VELA) && link.sessions().isLiteSession(session);
            JSONObject response = wireState(base, themeDay, transport, lite);
            if (transport == ModuleRegistry.Wear.VELA) {
                response.put("bandDisplay", bandDisplay.json()).put("autoExitSeconds", wearableAutoExitSeconds);
            } else if (huawei) {
                applyHuaweiStateFields(response, bandDisplay.json());
            } else if (blueOs || transport == ModuleRegistry.Wear.ZEPP_LOOPBACK) {
                JSONObject stateTheme = WearConfig.sanitizeBlueOsTheme(response.optJSONObject("theme"));
                if (blueOs) stateTheme = link.sessions().filterUnchangedBlueOsStateTheme(session, stateTheme);
                applyBlueOsStateFields(response, stateTheme, bandDisplay.json());
            }
            return response;
        };
    }

    private void sendReply(WearTransport.Session session, String id, BandMessage.ReplyBuilder builder) {
        sendReply(session, id, null, builder);
    }

    private void sendReply(WearTransport.Session session, String id, Runnable onDelivered,
                           BandMessage.ReplyBuilder builder) {
        sendReply(session, id, onDelivered, null, builder);
    }

    private void sendReply(WearTransport.Session session, String id, Runnable onDelivered,
                           WearStatusReplies.Attempt attempt, BandMessage.ReplyBuilder builder) {
        BandMessage.EncodedFrame frame = BandMessage.encodeReply(id, builder,
                error -> Log.e(TAG, "event=reply_state_failed id=" + id, error),
                attempt == null ? () -> {} : attempt::failed);
        link.sendFrame(session, frame,
                attempt == null ? onDelivered : attempt::submitted,
                reason -> {
                    if (attempt != null) attempt.failed();
                    Log.i(TAG, "event=reply_send_failed id=" + id + " reason=" + reason);
                    diagnosticProbes.wearWireRing().recordOutbound(
                            System.currentTimeMillis(), session, "send_failed", "id=" + id + " · " + reason);
                    note("手环回复发送失败", "请求 " + id + " · " + reason, true);
                });
    }

    JSONObject wireState(JSONObject response, Boolean themeDay) throws JSONException {
        return wireState(response, themeDay, ModuleRegistry.Wear.SPP, false);
    }

    private JSONObject wireState(JSONObject response, Boolean themeDay, ModuleRegistry.Wear transport,
                                 boolean lite) throws JSONException {
        boolean includeRasterAssets = transport == ModuleRegistry.Wear.SPP
                || transport == ModuleRegistry.Wear.VELA
                || transport == ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE;
        boolean velaLiteSession = transport == ModuleRegistry.Wear.VELA && lite;
        var fleet = currentFleet();
        BrandConfig wireBrand = effectiveWireBrand(fleet.active);
        JSONArray available = new JSONArray();
        VehicleIdentityAnchor.Evaluation antiCrossover = evaluateActiveAntiCrossover(fleet);
        VehicleStatus effectiveReading = cockpitEffectiveReading(fleet, antiCrossover);
        String activeVehId = fleet.activeId();
        response.put("mode", "live")
                .put("vehicleName", vehicleName)
                .put("vehicleType", wireBrand.vehicleType().id)
                .put("haptics", wearableHaptics)
                .put("trigger", wearableTriggerMode)
                .put("theme", transport == ModuleRegistry.Wear.BLUEOS_BLE && lite ? null : wearableThemeReply())
                .put("brand", wireBrand.id).put("brandName", wireBrand.name).put("available", available).put("vehicle", BrandPack.adaptTwoWheelWireVehicleJson(wireBrand, effectiveReading));
        DepartureGuard.Report departure = smartAlerts == null ? null : smartAlerts.currentReport();
        if (departure != null && !departure.wrist().isEmpty() && antiCrossover.allowCacheWrite()) {
            response.put("departureGuard", departure.wrist());
        }
        if (!activeVehId.isEmpty()) {
            response.put("vehicleId", activeVehId);
            ParkingCard parking = ParkingCard.read(this, activeVehId);
            if (parking != null) response.getJSONObject("vehicle").put("parking", parking.wire());
        }
        String activeGuard = WearVehicleSwitchProtocol.guardToken(antiCrossover);
        if (!activeGuard.isEmpty()) {
            response.put("vehicleGuard", activeGuard);
        }
        if (vehicleProfiles != null) {
            JSONArray wireVehicles = WearVehicleSwitchProtocol.buildWireVehiclesArray(
                    fleet.vehicles,
                    activeVehId,
                    effectiveReading,
                    antiCrossover,
                    id -> vehicleProfiles.readCachedVehicleStatus(fleet, id),
                    v -> describeVehicleProtection(fleet, v, antiCrossover));
            if (wireVehicles != null) {
                response.put("vehicles", wireVehicles);
            }
        }

        ActionRouter.LockedQueueWireSnapshot activeLocked = actions.activeLockedQueueSnapshot();
        if (activeLocked != null && activeLocked.remainingMs() > 0L) {
            response.put("lockedQueueId", activeLocked.queueId())
                    .put("lockedQueueRemainingMs", activeLocked.remainingMs());
        }
        boolean switchStateCheck = actions.confirmations.switchStateCheckEnabled();
        if (!switchStateCheck) response.put("switchStateCheck", false);
        if (brand.external()) response.put("brandControls", !brand.readOnly())
                .put("refreshBeforePrepare", brand.controls != null && actions.confirmations.strictRefreshEnabled());
        WearDialConfig.Snapshot dialSnapshot = wearDialSnapshot(activeVehId);
        CarImage.Packaged overrideCarImage = !includeRasterAssets || customCarImages == null || dialSnapshot == null ? null
                : customCarImages.packagedForVehicleMode(activeVehId, wireBrand.id,
                        dialSnapshot.brandProfile().carMode(), velaLiteSession);
        boolean wantsHeadlightCrop = includeRasterAssets
                && dialSnapshot != null
                && dialSnapshot.brandProfile().hasHeadlightCropEnabled()
                && !dialSnapshot.brandProfile().carMode().disablesCarImage();
        CarImage.Packaged headlightCropCarImage = null;
        if (wantsHeadlightCrop) {
            if (overrideCarImage != null && customCarImages != null) {
                headlightCropCarImage = customCarImages.headlightCropForVehicleMode(
                        activeVehId, wireBrand.id, dialSnapshot.brandProfile().carMode());
            } else if (antiCrossover.allowCacheWrite() && widgets != null) {
                headlightCropCarImage = widgets.headlightCropForWear();
            }
        }
        boolean cardDisablesCar = includeRasterAssets && widgets != null && widgets.currentCardDisablesCarImage();
        if (brand.readOnly()) {
            response.put("mapped", new JSONArray())
                    .put("controlNotice", "当前品牌仅支持读取车况");
            return WearDialConfig.applyToWireReply(
                    brand, dialSnapshot, response, cardDisablesCar, overrideCarImage, headlightCropCarImage,
                    wearDialBezelOverride(), effectiveWearScreenFormFactor(), wearRememberedOrLiveScreenForm());
        }
        ActionRouter.ControlPause pause = actions.wearControlPause();
        String status = response.optString("status");
        if (!brand.external() && antiCrossover.allowCacheWrite() && pause == ActionRouter.ControlPause.NONE && ("ready".equals(status) || "cached".equals(status))) {
            JSONObject saved = widgets.cachedWearReading("cached".equals(status));
            if (saved != null) {
                return WearDialConfig.applyToWireReply(
                        brand, dialSnapshot, WearVehicleCache.apply(response, saved), cardDisablesCar, overrideCarImage, headlightCropCarImage,
                        wearDialBezelOverride(), effectiveWearScreenFormFactor(), wearRememberedOrLiveScreenForm());
            }
            if (widgets.wearRefreshTimedOut() && widgets.read().updatedAt() == 0) {
                response.put("status", "cached").put("message", "暂无手机缓存，请打开官方 App 刷新")
                        .put("mapped", new JSONArray()).put("vehicleCached", true)
                        .put("controlNotice", "请在手机刷新官方卡片");
                return WearDialConfig.applyToWireReply(
                        brand, dialSnapshot, response, cardDisablesCar, overrideCarImage, headlightCropCarImage,
                        wearDialBezelOverride(), effectiveWearScreenFormFactor(), wearRememberedOrLiveScreenForm());
            }
        }
        String initialNotice = actions.liveControlNotice(pause, true);
        Map<CarAction, BrandAdapter.Control> controls = widgets.resolve();
        Set<CarAction> busy = EnumSet.noneOf(CarAction.class);
        if (initialNotice.isEmpty()) {
            for (var entry : controls.entrySet()) {
                if (actions.wearFunctionPending(entry.getKey(), entry.getValue())) busy.add(entry.getKey());
            }
        }
        boolean dialDisablesCar = dialSnapshot != null && dialSnapshot.brandProfile().carMode().disablesCarImage();
        Map<String, CarImage.Packaged> icons = includeRasterAssets
                ? widgets.controlIcons(controls, themeDay)
                : Map.of();
        CarImage.Packaged wearCarImage = (includeRasterAssets && !dialDisablesCar
                && overrideCarImage == null && antiCrossover.allowCacheWrite())
                ? widgets.carImageForWear(velaLiteSession)
                : null;
        boolean hasFullCarImage = includeRasterAssets && velaLiteSession && wearCarImage == null
                && widgets.carImage() != null;
        boolean hasUpdatedReading = includeRasterAssets && widgets.read().updatedAt() > 0;
        boolean hasRetainedDisplay = includeRasterAssets && widgets.retainedDisplayCarImage() != null;
        boolean primaryRefreshing = includeRasterAssets && widgets.isPrimaryCarImageRefreshing();

        WearWireState.CarImageLogDecision logDecision = WearWireState.populateLiveControlsAndAssets(
                response,
                available,
                new WearWireState.LiveControlsInput(
                        brand,
                        controls,
                        busy,
                        initialNotice,
                        widgets.isStrictRefreshStale(),
                        switchStateCheck,
                        pause,
                        widgets.showsLastReading(),
                        includeRasterAssets,
                        velaLiteSession,
                        antiCrossover.allowCacheWrite(),
                        dialDisablesCar,
                        cardDisablesCar,
                        icons,
                        overrideCarImage,
                        wearCarImage,
                        hasFullCarImage,
                        hasUpdatedReading,
                        hasRetainedDisplay,
                        primaryRefreshing,
                        loggedMissingCarImage,
                        actions != null && actions.confirmations.foregroundLaunchEnabled(),
                        actions != null && actions.jump != null ? actions.jump.prereqSnapshot() : null,
                        learnedForegroundSnapshot()));
        loggedMissingCarImage = logDecision.nextLoggedMissingCarImage();
        if (logDecision.emitMissingEvent()) {
            appendEvent("未提取到官方车辆图", "穿戴端将自动切换为无车图数字仪表布局", true);
        }
        return WearDialConfig.applyToWireReply(
                brand, dialSnapshot, response, cardDisablesCar, overrideCarImage, headlightCropCarImage,
                wearDialBezelOverride(), effectiveWearScreenFormFactor(), wearRememberedOrLiveScreenForm());
    }

    JSONObject lynkSample(GalaxyWidgets.Card card) throws JSONException {
        if (widgets == null) return null;
        GalaxyWidgets.LynkSample sample = widgets.lynkSample(card);
        if (sample == null) return null;
        JSONObject report = sample.details();
        putControlDisplay(report, sample.controls(), true, Set.of(), true);
        ActionRouter.ControlPause pause = actions.controlPause();
        return report.put("phoneConfirmation", pause == ActionRouter.ControlPause.PHONE_CONFIRM)
                .put("controlPending", pause != ActionRouter.ControlPause.NONE);
    }

    static JSONObject applyBlueOsHelloFields(JSONObject hello, JSONObject sanitizedTheme, JSONObject bandDisplayJson)
            throws JSONException {
        return WearWireState.applyBlueOsHelloFields(hello, sanitizedTheme, bandDisplayJson, false);
    }

    static JSONObject applyBlueOsHelloFields(
            JSONObject hello,
            JSONObject sanitizedTheme,
            JSONObject bandDisplayJson,
            boolean liteSession) throws JSONException {
        return WearWireState.applyBlueOsHelloFields(hello, sanitizedTheme, bandDisplayJson, liteSession);
    }

    static JSONObject compactBlueOsHelloReplyFor20B(JSONObject hello) {
        return WearWireState.compactBlueOsHelloReplyFor20B(hello);
    }

    static boolean isBlueOsCompactConfirmReply(JSONObject reply) {
        return WearWireState.isBlueOsCompactConfirmReply(reply);
    }

    static JSONObject applyHuaweiHelloFields(JSONObject hello, JSONObject fullTheme, JSONObject bandDisplayJson)
            throws JSONException {
        hello.remove("autoExitSeconds");
        JSONArray features = new JSONArray()
                .put("confirm")
                .put("cancel")
                .put("refresh")
                .put("car_image")
                .put(ThemeConfig.FEATURE)
                .put(BandDisplay.FEATURE)
                .put(BandMessage.THEME_ASSET_FEATURE)
                .put(BandMessage.OPEN_PHONE_FEATURE)
                .put(BandMessage.COMPACT_EXECUTE_ACK)
                .put(WearThemeSync.FEATURE)
                .put(BandMessage.WAITING_UNLOCK_FEATURE)
                .put(BandMessage.CANCEL_ACK_FEATURE)
                .put(BandMessage.SWITCH_VEHICLE_FEATURE);
        hello.put("features", features);
        if (fullTheme != null) hello.put("theme", fullTheme);
        else hello.remove("theme");
        hello.put("bandDisplay", bandDisplayJson);
        return hello;
    }

    static JSONObject applyHuaweiStateFields(JSONObject response, JSONObject bandDisplayJson)
            throws JSONException {
        response.remove("actionIcons");
        response.remove("autoExitSeconds");
        response.remove("mode");
        if ("ready".equals(response.optString("status"))
                && "已读取手机车况".equals(response.optString("message"))) {
            response.remove("message");
        }
        WearVehicleSwitchProtocol.compactVehiclesForBle(response);
        response.put("bandDisplay", bandDisplayJson);
        return response;
    }

    static JSONObject applyBlueOsStateFields(JSONObject response, JSONObject sanitizedTheme, JSONObject bandDisplayJson)
            throws JSONException {
        return WearWireState.applyBlueOsStateFields(response, sanitizedTheme, bandDisplayJson);
    }

    static boolean isDirectionUnknownBlock(BrandAdapter.Control control) {
        return WearWireState.isDirectionUnknownBlock(control);
    }

    private static void putControlDisplay(JSONObject response, Map<CarAction, BrandAdapter.Control> controls,
                                          boolean lynk, Set<CarAction> busy, boolean switchStateCheck) throws JSONException {
        WearWireState.putControlDisplay(response, null, controls, lynk, busy, switchStateCheck);
    }

    static void putControlDisplay(JSONObject response, BrandConfig brand,
                                  Map<CarAction, BrandAdapter.Control> controls,
                                  boolean lynk, Set<CarAction> busy, boolean switchStateCheck) throws JSONException {
        WearWireState.putControlDisplay(response, brand, controls, lynk, busy, switchStateCheck);
    }
}
