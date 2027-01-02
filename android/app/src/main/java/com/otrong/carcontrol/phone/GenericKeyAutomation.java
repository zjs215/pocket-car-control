package com.otrong.carcontrol.phone;

import android.bluetooth.le.ScanResult;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.Objects;

/**
 * Manages Generic Bluetooth Proximity Key configuration, widget identity verification,
 * and foreground-service lifecycle for eligible non-Galaxy / non-Lynk brands.
 */
final class GenericKeyAutomation {
    static final String KEY_ADDRESS = "genericKey.address";
    static final String KEY_NAME = "genericKey.name";
    static final String KEY_MATCH_MODE = "genericKey.matchMode";
    static final String KEY_SERVICE_UUID = "genericKey.serviceUuid";
    static final String KEY_MANUFACTURER_ID = "genericKey.manufacturerId";
    static final String KEY_CONFIRMED_ADDRESSES = "genericKey.confirmedAddresses";
    static final String KEY_CAR_AUDIO_ADDRESS = "genericKey.carAudioAddress";
    static final String KEY_CAR_AUDIO_NAME = "genericKey.carAudioName";
    static final String KEY_WIDGET_ID = "genericKey.widgetId";
    static final String KEY_WIDGET_SIGNATURE = "genericKey.widgetSignature";
    static final String KEY_UNLOCK = "genericKey.unlock";
    static final String KEY_LOCK = "genericKey.lock";
    static final String KEY_NEAR_QUICK_NOTICE = "genericKey.nearQuickNotice";
    static final String KEY_NOTICE_DISMISSED = "genericKey.noticeDismissed";
    static final String KEY_POCKET_UNLOCK = "genericKey.pocketUnlock";
    static final String KEY_PROBE_SENSITIVITY = "genericKey.probeSensitivity";
    static final String KEY_MONITORING = "genericKey.monitoring";
    static final String KEY_RESUME_ON_ARM = "genericKey.resumeOnArm";
    static final String KEY_RESUME_ON_FOREGROUND_UNBLOCK = "genericKey.resumeOnFgUnblock";
    static final String UNAUTHORIZED_PAUSED_STATUS = "车控授权已关闭，监测已暂停";
    static final String FOREGROUND_PAUSED_STATUS = "已开启跳转官方 App，后台无感监测已暂停";
    static final String PLAN_PREFS_NAME = "genericUnlockProfiles";
    static final String RUN_ID = "genericKeyRunId";

    record Run(long id, String brandId, boolean unlock, boolean lock, boolean quickNotice) {
        Run(long id, String brandId, boolean unlock, boolean lock) {
            this(id, brandId, unlock, lock, false);
        }

        boolean enabled(ControlDirection direction) {
            return direction == ControlDirection.UNLOCK ? unlock : direction == ControlDirection.LOCK && lock;
        }
    }

    static final long UNVERIFIED_CANDIDATE_TTL_MS = 15_000L;
    static final long UNVERIFIED_OBSERVER_THROTTLE_MS = 2_000L;

    record ReviewedWidget(int id, String signature) {}

    record UnverifiedCandidateHint(String address, String name, int rssi,
                                   boolean genericGeelyAuto, long seenAtElapsedMs) {}

    enum CardState {
        READY(""),
        UNAUTHORIZED("请先在首页绑定官方小组件并开启「允许车控」"),
        LOADING("等待顶部小组件加载车辆信息"),
        NEEDS_REVIEW("小组件车辆或官方 App 已变化，请重新保存钥匙绑定"),
        FOREGROUND_BLOCKED("当前已开启前台拉起官方 App，不支持后台无感解闭锁");

        final String hint;
        CardState(String hint) { this.hint = hint; }

        static CardState compare(ReviewedWidget top, int savedId, String savedSignature) {
            if (top == null || top.id() != savedId) return NEEDS_REVIEW;
            if (top.signature().isEmpty()) return LOADING;
            GalaxyWidgets.KeySignatureMatch match = GalaxyWidgets.evaluateKeySignature(
                    savedSignature, top.signature(), Set.of(), false, savedId);
            return match == GalaxyWidgets.KeySignatureMatch.MISMATCH ? NEEDS_REVIEW : READY;
        }
    }

    private final GarageApp app;
    private final SharedPreferences prefs;
    private final BleCarTransport transport = new BleCarTransport();
    private final GalaxyKeyWakePolicy.Backoff officialWakeBackoff = new GalaxyKeyWakePolicy.Backoff();
    private long lastOfficialWakeAtMs;
    private long lastVehicleBeaconAtMs;
    private GalaxyUnlockProfiles unlockProfiles;
    private Run run;
    private long nextId;
    private String status = "";
    interface OfficialFailureObserver {
        void onOfficialControlFailure(Run activeRun, ControlDirection direction, String failureToken);
    }

    private GalaxyProximity.Signal signal;
    private GalaxyProximity.ScanState scanState = GalaxyProximity.ScanState.STOPPED;
    private Runnable monitorObserver;
    private OfficialFailureObserver officialFailureObserver;
    private BooleanSupplier carAudioConnectedObserver;
    private Supplier<MultiVehicleKeyStandbyRouter.ActiveKeyBusyState> busyStateSupplier;
    private List<CarProximityEngine.TransitionEntry> connectedTransitions = List.of();
    private List<CarProximityEngine.TransitionEntry> broadcastTransitions = List.of();
    private UnverifiedCandidateHint lastUnverifiedCandidate;
    private long lastUnverifiedObserverNotifyAtMs = -1L;

    GenericKeyAutomation(GarageApp app, SharedPreferences prefs) {
        this.app = app;
        this.prefs = prefs;
    }

    boolean supported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && GalaxyKeyScan.supported(app);
    }

    boolean supportedForCurrentBrand() {
        return !app.needsBrandSelection()
                && GenericKeyEligibility.supportsBrand(app.brand, true, app.learnedForegroundSnapshot());
    }

    boolean requiresShizukuRelay() {
        return !app.needsBrandSelection()
                && GenericKeyEligibility.requiresShizukuRelay(app.brand, app.learnedForegroundSnapshot());
    }

    boolean isShizukuRelayLiveReady() {
        if (!requiresShizukuRelay()) return true;
        if (app.actions == null) return false;
        return GenericKeyEligibility.isShizukuRelayLiveReady(
                app.actions.confirmations.foregroundLaunchEnabled(),
                app.actions.jump.enabled(),
                app.actions.jump.prereqSnapshot());
    }

    boolean blockedByForegroundLaunch() {
        LearnedExecutionStore.BrandSnapshot learned = app.learnedForegroundSnapshot();
        if (app.actions == null) {
            return GenericKeyEligibility.blockedByForegroundLaunch(app.brand, false, learned);
        }
        boolean fgEnabled = app.actions.confirmations.foregroundLaunchEnabled();
        boolean jumpEnabled = app.actions.jump.enabled();
        ShizukuJump.PrereqSnapshot snap = GenericKeyEligibility.requiresShizukuRelay(app.brand, learned)
                ? app.actions.jump.prereqSnapshot() : null;
        return GenericKeyEligibility.blockedByForegroundLaunch(
                app.brand, fgEnabled, jumpEnabled, snap, profileConfigured(), learned);
    }

    String shizukuRuntimeStandbyHint() {
        if (!requiresShizukuRelay() || app.actions == null) return "";
        return GenericKeyEligibility.shizukuRuntimeStandbyHint(
                app.brand,
                app.actions.confirmations.foregroundLaunchEnabled(),
                app.actions.jump.enabled(),
                app.actions.jump.prereqSnapshot(),
                app.learnedForegroundSnapshot());
    }

    String foregroundBlockGuidance() {
        if (!requiresShizukuRelay() || app.actions == null) {
            return CardState.FOREGROUND_BLOCKED.hint;
        }
        return GenericKeyEligibility.formatShizukuRelaySetupGuidance(
                app.brand,
                app.actions.confirmations.foregroundLaunchEnabled(),
                app.actions.jump.enabled(),
                app.actions.jump.prereqSnapshot(),
                profileConfigured(),
                savedKeyLabel());
    }

    boolean needsShizukuRelayWatch() {
        return requiresShizukuRelay()
                && (run != null
                        || prefs.getBoolean(KEY_MONITORING, false)
                        || profileConfigured());
    }

    void onShizukuConnectionChanged() {
        if (!requiresShizukuRelay()) return;
        if (!blockedByForegroundLaunch()) {
            if (FOREGROUND_PAUSED_STATUS.equals(status)) {
                status = "";
            }
            CardState card = cardState();
            boolean eligible = supported()
                    && profileConfigured()
                    && hasEnabledAction()
                    && (card == CardState.READY || card == CardState.LOADING)
                    && GalaxyKeyScan.missingPermissions(app).length == 0;
            consumeDeferredMonitoringOnForegroundUnblock(prefs, eligible);
        }
        if (run == null && wantsMonitoring()) {
            resumeMonitoring();
        } else {
            recheckMonitoring();
        }
    }

    void setCarAudioConnectedObserver(BooleanSupplier observer) {
        carAudioConnectedObserver = observer;
    }

    boolean isCarAudioConnectedNow() {
        BooleanSupplier obs = carAudioConnectedObserver;
        return obs != null && obs.getAsBoolean();
    }

    GenericKeyEligibility.LockMode lockMode() {
        GenericKeyEligibility.LockMode base = GenericKeyEligibility.widgetLockMode(app.brand);
        if (base == GenericKeyEligibility.LockMode.STATEFUL_SINGLE
                && app.widgets != null && app.widgets.usesSeparateLockControls()) {
            return GenericKeyEligibility.LockMode.SEPARATE_BUTTONS;
        }
        return base;
    }

    Run run() { return run; }
    boolean unlock() { return prefs.getBoolean(KEY_UNLOCK, false); }

    GenericKeyProbePolicy.Sensitivity probeSensitivity() {
        return GenericKeyProbePolicy.Sensitivity.fromId(
                prefs.getString(KEY_PROBE_SENSITIVITY, GenericKeyProbePolicy.Sensitivity.AUTO.id));
    }

    void setProbeSensitivity(GenericKeyProbePolicy.Sensitivity sensitivity) {
        GenericKeyProbePolicy.Sensitivity target = sensitivity == null
                ? GenericKeyProbePolicy.Sensitivity.AUTO : sensitivity;
        if (probeSensitivity() == target) return;
        prefs.edit().putString(KEY_PROBE_SENSITIVITY, target.id).apply();
        recheckMonitoring();
    }
    boolean lock() { return prefs.getBoolean(KEY_LOCK, false); }

    boolean nearQuickNoticeEnabled() {
        return supported() && supportedForCurrentBrand() && !blockedByForegroundLaunch()
                && profileConfigured() && prefs.getBoolean(KEY_NEAR_QUICK_NOTICE, false);
    }

    boolean hasEnabledAction() {
        return unlock() || lock() || nearQuickNoticeEnabled();
    }

    boolean noticeDismissed() {
        return prefs.getBoolean(KEY_NOTICE_DISMISSED, false);
    }

    void setNoticeDismissed(boolean dismissed) {
        if (dismissed) prefs.edit().putBoolean(KEY_NOTICE_DISMISSED, true).apply();
        else prefs.edit().remove(KEY_NOTICE_DISMISSED).apply();
    }

    String status() { return status; }
    GalaxyProximity.Signal signal() { return signal; }
    GalaxyProximity.ScanState scanState() { return scanState; }

    void setMonitorObserver(Runnable observer) {
        monitorObserver = observer;
    }

    void setOfficialFailureObserver(OfficialFailureObserver observer) {
        officialFailureObserver = observer;
    }

    void notifyOfficialControlFailure(Run targetRun, ControlDirection direction, String failureToken) {
        if (targetRun != null && current(targetRun) && officialFailureObserver != null) {
            officialFailureObserver.onOfficialControlFailure(targetRun, direction, failureToken);
        }
    }

    void recheckMonitoring() {
        if (run != null && monitorObserver != null) monitorObserver.run();
        app.changed();
    }

    GenericKeyProfile profile() {
        return readProfile(prefs);
    }

    static GenericKeyProfile readProfile(SharedPreferences source) {
        if (source == null) return GenericKeyProfile.EMPTY;
        String address = source.getString(KEY_ADDRESS, "");
        String name = source.getString(KEY_NAME, "");
        String modeId = source.getString(KEY_MATCH_MODE, GenericKeyProfile.MatchMode.EXACT_NAME.id);
        String uuid = source.getString(KEY_SERVICE_UUID, "");
        int mfgId = source.getInt(KEY_MANUFACTURER_ID, GenericKeyProfile.NO_MANUFACTURER_ID);
        String confirmed = source.getString(KEY_CONFIRMED_ADDRESSES, "");
        String carAudioAddr = GenericKeyProfile.normalizeMac(source.getString(KEY_CAR_AUDIO_ADDRESS, ""));
        String carAudioName = source.getString(KEY_CAR_AUDIO_NAME, "");
        if (carAudioAddr.isEmpty()) {
            TopHeaderAndCarAudioPolicy.CarAudioBinding inherited =
                    TopHeaderAndCarAudioPolicy.resolveInheritedForActiveVehicle(source, null);
            carAudioAddr = inherited.address();
            carAudioName = inherited.name();
        }
        return new GenericKeyProfile(
                address,
                name,
                GenericKeyProfile.MatchMode.fromId(modeId),
                uuid,
                mfgId,
                confirmed,
                carAudioAddr,
                carAudioName);
    }

    static void writeProfile(SharedPreferences.Editor editor, GenericKeyProfile profile) {
        GenericKeyProfile clean = profile == null ? GenericKeyProfile.EMPTY : profile;
        editor.putString(KEY_ADDRESS, clean.address())
                .putString(KEY_NAME, clean.keyName())
                .putString(KEY_MATCH_MODE, clean.matchMode().id)
                .putString(KEY_SERVICE_UUID, clean.serviceUuid())
                .putInt(KEY_MANUFACTURER_ID, clean.manufacturerId())
                .putString(KEY_CONFIRMED_ADDRESSES, clean.confirmedAddresses())
                .putString(KEY_CAR_AUDIO_ADDRESS, clean.carAudioAddress())
                .putString(KEY_CAR_AUDIO_NAME, clean.carAudioName());
    }

    boolean profileConfigured() {
        return profile().isValid();
    }

    String savedKeyLabel() {
        return profile().summaryLabel();
    }

    void maybeLearnBroadcastObservation(Run activeRun, String seenAddress, String seenUuid, int seenMfgId) {
        if (!current(activeRun)) return;
        GenericKeyProfile before = profile();
        if (!before.isValid()) return;
        GenericKeyProfile updated = before.withLearnedObservation(seenAddress, seenUuid, seenMfgId);
        if (!updated.equals(before)) {
            SharedPreferences.Editor editor = prefs.edit();
            writeProfile(editor, updated);
            editor.apply();
            if (monitorObserver != null) monitorObserver.run();
        }
    }

    static String selectUniqueConnectedMatchingPeer(GenericKeyProfile current,
                                                    CarKeyConnections snapshot,
                                                    Predicate<String> isAddressConnected) {
        if (current == null || !current.isValid()) return "";
        for (String addr : current.knownKeyAddresses()) {
            if (current.isCarAudioAddress(addr)) continue;
            if ((snapshot != null && snapshot.includes(addr))
                    || (isAddressConnected != null && isAddressConnected.test(addr))) {
                return addr;
            }
        }
        if (!current.hasNameRule() || snapshot == null || snapshot.state() != CarKeyConnections.State.READY
                || snapshot.peers() == null) {
            return "";
        }
        String uniqueMatch = "";
        Set<String> seen = new LinkedHashSet<>();
        for (GalaxyKeyPeer peer : snapshot.peers()) {
            if (peer == null || !peer.lowEnergy() || peer.name().isEmpty()) continue;
            if (!GenericKeyProfile.isValidMac(peer.address()) || !current.matchesName(peer.name())) continue;
            String norm = GenericKeyProfile.normalizeMac(peer.address());
            if (norm.isEmpty() || current.isCarAudioAddress(norm)) continue;
            if (seen.add(norm)) {
                if (!uniqueMatch.isEmpty()) return "";
                uniqueMatch = norm;
            }
        }
        return uniqueMatch;
    }

    String peekUniqueConnectedMatchingPeer() {
        GenericKeyProfile current = profile();
        if (!current.isValid()) return "";
        CarKeyConnections snapshot = current.hasNameRule() ? CarKeyConnections.read(app) : null;
        return selectUniqueConnectedMatchingPeer(
                current, snapshot, addr -> transport.isConnected(app, addr));
    }

    boolean isGattKeyConnected() {
        GenericKeyProfile current = profile();
        for (String addr : current.knownKeyAddresses()) {
            if (!current.isCarAudioAddress(addr) && transport.isConnected(app, addr)) return true;
        }
        if (!current.hasNameRule()) return false;
        return !selectUniqueConnectedMatchingPeer(current, CarKeyConnections.read(app), null).isEmpty();
    }

    String connectedGattKeyAddress() {
        GenericKeyProfile current = profile();
        CarKeyConnections snapshot = current.hasNameRule() ? CarKeyConnections.read(app) : null;
        String matched = selectUniqueConnectedMatchingPeer(
                current, snapshot, addr -> transport.isConnected(app, addr));
        if (!matched.isEmpty() && run != null && !matched.equalsIgnoreCase(current.address())) {
            GenericKeyProfile promoted = current.withVerifiedConnectedAddress(matched);
            if (!promoted.equals(current)) {
                SharedPreferences.Editor editor = prefs.edit();
                writeProfile(editor, promoted);
                editor.apply();
            }
        }
        return matched;
    }

    void maybeWakeOfficialGeelyApp(Run activeRun, ScanResult result, boolean genericAutoHintOnly, long nowElapsedMs) {
        if (!current(activeRun) || result == null || app.brand != BrandConfig.GEELY) return;
        if (app.washMode != null && app.washMode.blocked()) return;
        if (!unlock() || cardState() != CardState.READY || isGattKeyConnected()) return;
        int rssi = result.getRssi();
        boolean shouldWake = genericAutoHintOnly
                ? GalaxyKeyWakePolicy.shouldWakeOnGenericAutoBeacon(
                        false, false, rssi, lastOfficialWakeAtMs, nowElapsedMs)
                : GalaxyKeyWakePolicy.shouldWakeOnBeacon(
                        false, false, rssi, lastVehicleBeaconAtMs, lastOfficialWakeAtMs, nowElapsedMs);
        if (!genericAutoHintOnly || rssi >= GalaxyKeyWakePolicy.GENERIC_AUTO_WAKE_DBM) {
            lastVehicleBeaconAtMs = nowElapsedMs;
        }
        if (!shouldWake || !officialWakeBackoff.ready(nowElapsedMs)) return;
        lastOfficialWakeAtMs = nowElapsedMs;
        String pkg = BrandConfig.GEELY.packageName;
        if (!officialWakeBackoff.canAttempt(GalaxyKeyBridge.officialAppAvailable(app, pkg), nowElapsedMs)) {
            officialWakeBackoff.record(nowElapsedMs, GalaxyKeyWakePolicy.Result.UNAVAILABLE);
            return;
        }
        var attempt = GalaxyKeyBridge.wakeOfficialService(
                app, pkg, profile().keyName(), result,
                started -> {
                    if (started) officialWakeBackoff.reset();
                });
        officialWakeBackoff.record(nowElapsedMs, attempt.result());
    }

    void onUnverifiedCandidateDiscovery(Run activeRun, ScanResult result, boolean genericGeelyAutoRule, long nowElapsedMs) {
        String addr = "";
        String name = "";
        if (result != null && result.getDevice() != null) {
            try {
                addr = GenericKeyProfile.normalizeMac(result.getDevice().getAddress());
                name = GenericKeyBroadcastParser.cleanDecodedName(result.getDevice().getName());
            } catch (SecurityException ignored) {
            }
        }
        onUnverifiedCandidateDiscovery(activeRun, result, addr, name, genericGeelyAutoRule, nowElapsedMs);
    }

    void onUnverifiedCandidateDiscovery(Run activeRun,
                                        ScanResult result,
                                        String seenAddress,
                                        String resolvedName,
                                        boolean genericGeelyAutoRule,
                                        long nowElapsedMs) {
        if (!current(activeRun)) return;
        String normAddr = GenericKeyProfile.normalizeMac(seenAddress);
        String cleanName = GenericKeyBroadcastParser.cleanDecodedName(resolvedName);
        int rssi = result != null ? result.getRssi() : -127;
        UnverifiedCandidateHint prev = lastUnverifiedCandidate;
        if (!normAddr.isEmpty() && rssi > -127 && rssi < 0) {
            lastUnverifiedCandidate = new UnverifiedCandidateHint(
                    normAddr, cleanName, rssi, genericGeelyAutoRule, nowElapsedMs);
        }
        if (genericGeelyAutoRule && result != null) {
            maybeWakeOfficialGeelyApp(activeRun, result, true, nowElapsedMs);
        }
        if (monitorObserver != null
                && shouldNotifyUnverifiedCandidateObserver(lastUnverifiedObserverNotifyAtMs, nowElapsedMs)) {
            lastUnverifiedObserverNotifyAtMs = nowElapsedMs;
            monitorObserver.run();
        }
    }

    static boolean shouldNotifyUnverifiedCandidateObserver(long lastNotifyAtElapsedMs, long nowElapsedMs) {
        return lastNotifyAtElapsedMs < 0L
                || nowElapsedMs < lastNotifyAtElapsedMs
                || (nowElapsedMs - lastNotifyAtElapsedMs) >= UNVERIFIED_OBSERVER_THROTTLE_MS;
    }

    void onUnverifiedGenericAutoDiscovery(Run activeRun, ScanResult result, String seenAddress, String resolvedName, long nowElapsedMs) {
        onUnverifiedCandidateDiscovery(activeRun, result, seenAddress, resolvedName, true, nowElapsedMs);
    }

    void onUnverifiedGenericAutoDiscovery(Run activeRun, ScanResult result, long nowElapsedMs) {
        onUnverifiedCandidateDiscovery(activeRun, result, true, nowElapsedMs);
    }

    UnverifiedCandidateHint recentUnverifiedCandidate(long nowElapsedMs) {
        UnverifiedCandidateHint hint = lastUnverifiedCandidate;
        if (hint == null || nowElapsedMs < hint.seenAtElapsedMs()
                || (nowElapsedMs - hint.seenAtElapsedMs()) > UNVERIFIED_CANDIDATE_TTL_MS) {
            return null;
        }
        GenericKeyProfile current = profile();
        if (!current.isValid() || current.isCarAudioAddress(hint.address())
                || current.isKnownKeyAddress(hint.address())) {
            return null;
        }
        return hint;
    }

    static String formatUnverifiedCandidateStatus(UnverifiedCandidateHint hint) {
        if (hint == null) return "";
        String tail = hint.address() != null && hint.address().length() >= 5
                ? "尾号 " + hint.address().substring(hint.address().length() - 5)
                : "未知地址";
        String title = (hint.name() != null && !hint.name().isEmpty())
                ? hint.name() + " · " + tail
                : tail;
        String rssiSuffix = (hint.rssi() > -127 && hint.rssi() < 0) ? " · " + hint.rssi() + " dBm" : "";
        if (hint.genericGeelyAuto()) {
            return "已发现同名候选广播（" + title + rssiSuffix + "），请打开吉利 App 连接一次以确认本车";
        }
        return "已发现匹配规则的未确认设备（" + title + rssiSuffix + "），请打开官方 App 连接或在钥匙配置中点选绑定";
    }

    private void clearUnverifiedCandidateHint() {
        lastUnverifiedCandidate = null;
        lastUnverifiedObserverNotifyAtMs = -1L;
    }

    SharedPreferences planPreferences() {
        return app.getSharedPreferences(PLAN_PREFS_NAME, Context.MODE_PRIVATE);
    }

    GalaxyUnlockProfiles unlockProfiles() {
        if (unlockProfiles == null) {
            unlockProfiles = new GalaxyUnlockProfiles(planPreferences(), prefs.getInt(KEY_POCKET_UNLOCK, 0),
                    false, app::vehiclePluggedIn);
        }
        return unlockProfiles;
    }

    ReviewedWidget topCard() {
        if (!supportedForCurrentBrand() || !app.isArmed() || app.widgets == null) return null;
        var card = app.widgets.primary();
        String signature = app.widgets.genericKeyCardSignature();
        return card == null || signature.isEmpty() ? null : new ReviewedWidget(card.id, signature);
    }

    CardState cardState() {
        if (!supportedForCurrentBrand() || app.widgets == null) return CardState.UNAUTHORIZED;
        if (blockedByForegroundLaunch()) return CardState.FOREGROUND_BLOCKED;
        var card = app.widgets.primary();
        if (card == null) {
            int savedId = prefs.getInt(KEY_WIDGET_ID, -1);
            return app.hasDeferredControlAuthorization() && savedId >= 0 && app.widgets.hasPersistedCard(savedId)
                    ? CardState.LOADING : CardState.UNAUTHORIZED;
        }
        int savedId = prefs.getInt(KEY_WIDGET_ID, -1);
        if (!app.isArmed()) {
            return (card.id == savedId && app.hasTransientSetupAuthorizationHold())
                    ? CardState.LOADING : CardState.UNAUTHORIZED;
        }
        if (card.id != savedId) return CardState.NEEDS_REVIEW;
        String liveSig = app.widgets.genericKeyCardSignature();
        if (liveSig.isEmpty()) return CardState.LOADING;
        String savedSig = prefs.getString(KEY_WIDGET_SIGNATURE, "");
        GalaxyWidgets.KeySignatureMatch match = app.widgets.evaluatePrimaryKeySignature(savedSig, liveSig);
        if (match == GalaxyWidgets.KeySignatureMatch.EXACT) {
            if (CardState.NEEDS_REVIEW.hint.equals(status)) status = "";
            return CardState.READY;
        }
        if (match != GalaxyWidgets.KeySignatureMatch.MIGRATABLE
                && GalaxyWidgets.canAutoMigrateSingleGarageCarArtwork(
                        savedSig,
                        liveSig,
                        GalaxyWidgets.canAutoHealSingleVehicleCarImageSignature(app),
                        app.widgets.hasRecognizedKeyLockControl())) {
            match = GalaxyWidgets.KeySignatureMatch.MIGRATABLE;
        }
        if (match == GalaxyWidgets.KeySignatureMatch.MIGRATABLE) {
            if (!GalaxyWidgets.sameSignatureVersion(savedSig, liveSig) && app.widgets.isLoadingPrimaryCard()) {
                return CardState.LOADING;
            }
            boolean versionChanged = !GalaxyWidgets.sameSignatureVersion(savedSig, liveSig);
            prefs.edit().putString(KEY_WIDGET_SIGNATURE, liveSig).apply();
            if (CardState.NEEDS_REVIEW.hint.equals(status)) status = "";
            if (versionChanged) {
                app.appendEvent(app.brand.name + "钥匙签名已自动同步", "检测到官方 App 版本更新，核对同车与车锁正常后已无感更新绑定", false);
            }
            return CardState.READY;
        }
        if (GalaxyWidgets.hasDistinctVehicleImageSignatureTokens(savedSig, liveSig)
                && GalaxyWidgets.canAutoHealSingleVehicleCarImageSignature(app)
                && app.widgets.isAnyControlOrPrimaryCardLoading()) {
            return CardState.LOADING;
        }
        if (!GalaxyWidgets.sameSignatureVersion(savedSig, liveSig) && app.widgets.isAnyControlOrPrimaryCardLoading()) {
            return CardState.LOADING;
        }
        return CardState.NEEDS_REVIEW;
    }

    boolean matchesWidget() {
        return cardState() == CardState.READY;
    }

    List<CarProximityEngine.TransitionEntry> recentTransitions() {
        var all = new ArrayList<CarProximityEngine.TransitionEntry>();
        appendTransitions(all, connectedTransitions, "连接态");
        appendTransitions(all, broadcastTransitions, "广播测距");
        all.sort(Comparator.comparingLong(CarProximityEngine.TransitionEntry::timeMs));
        return List.copyOf(all.subList(Math.max(0, all.size() - CarProximityEngine.TRANSITION_LIMIT), all.size()));
    }

    private static void appendTransitions(List<CarProximityEngine.TransitionEntry> out,
                                          List<CarProximityEngine.TransitionEntry> entries, String source) {
        for (var entry : entries) {
            out.add(new CarProximityEngine.TransitionEntry(
                    entry.timeMs(), entry.fromState(), entry.toState(), source + " · " + entry.detail()));
        }
    }

    String diagnostic() {
        GenericKeyProfile current = profile();
        return "通用蓝牙钥匙(" + app.brand.name + "): 规则有效=" + current.isValid()
                + " | 匹配模式=" + current.matchMode().id
                + " | 息屏硬件过滤=" + current.hasScreenOffHardwareFilter()
                + " | 探测灵敏度=" + probeSensitivity().id
                + " | 关联车机蓝牙=" + current.hasCarAudio()
                + " | GATT在线=" + isGattKeyConnected()
                + " | 车卡核对=" + cardState().name()
                + " | 近距实况通知=" + nearQuickNoticeEnabled()
                + " | 已启动监测=" + (run != null)
                + " | 扫描=" + scanState.label
                + " | 信号=" + (signal == null ? "暂无有效样本" : signal.label()) + "\n";
    }

    void clearMonitoringIntent() {
        prefs.edit()
                .remove(KEY_MONITORING)
                .remove(KEY_RESUME_ON_ARM)
                .remove(KEY_RESUME_ON_FOREGROUND_UNBLOCK)
                .apply();
    }

    void reload() {
        stop();
        clearUnverifiedCandidateHint();
        unlockProfiles = null;
        status = "";
        signal = null;
        connectedTransitions = List.of();
        broadcastTransitions = List.of();
    }

    void reloadPreservingIntent() {
        if (app.washMode != null) app.washMode.clear();
        stop("座驾已切换，监测已挂起");
        clearUnverifiedCandidateHint();
        unlockProfiles = null;
        status = "";
        signal = null;
        connectedTransitions = List.of();
        broadcastTransitions = List.of();
    }

    void pauseForUnauthorized() {
        pauseForDisarm(false);
    }

    static boolean pauseSavedMonitoringForForegroundBlock(SharedPreferences prefs, boolean currentlyRunning) {
        if (prefs == null) return false;
        boolean wasMonitoring = currentlyRunning
                || prefs.getBoolean(KEY_MONITORING, false)
                || prefs.getBoolean(KEY_RESUME_ON_FOREGROUND_UNBLOCK, false);
        SharedPreferences.Editor editor = prefs.edit().remove(KEY_MONITORING);
        if (wasMonitoring) {
            editor.putBoolean(KEY_RESUME_ON_FOREGROUND_UNBLOCK, true);
        } else {
            editor.remove(KEY_RESUME_ON_FOREGROUND_UNBLOCK);
        }
        editor.apply();
        return wasMonitoring;
    }

    static boolean consumeDeferredMonitoringOnForegroundUnblock(SharedPreferences prefs, boolean eligibleToResume) {
        if (prefs == null || !prefs.getBoolean(KEY_RESUME_ON_FOREGROUND_UNBLOCK, false)) {
            return false;
        }
        SharedPreferences.Editor editor = prefs.edit().remove(KEY_RESUME_ON_FOREGROUND_UNBLOCK);
        if (!eligibleToResume) {
            editor.apply();
            return false;
        }
        editor.putBoolean(KEY_MONITORING, true).apply();
        return true;
    }

    void pauseForForegroundBlocked() {
        pauseSavedMonitoringForForegroundBlock(prefs, run != null);
        GalaxyLiveIsland.cancel(app);
        if (run != null) {
            stop(FOREGROUND_PAUSED_STATUS);
        } else {
            if (UNAUTHORIZED_PAUSED_STATUS.equals(status)) {
                status = FOREGROUND_PAUSED_STATUS;
            }
            app.changed();
        }
    }

    boolean onForegroundLaunchPolicyChanged() {
        if (!supportedForCurrentBrand()) return false;
        if (blockedByForegroundLaunch()) {
            pauseForForegroundBlocked();
            return false;
        }
        if (FOREGROUND_PAUSED_STATUS.equals(status)
                || (app.isArmed() && UNAUTHORIZED_PAUSED_STATUS.equals(status))) {
            status = "";
        }
        CardState card = cardState();
        boolean eligible = supported()
                && profileConfigured()
                && hasEnabledAction()
                && (card == CardState.READY || card == CardState.LOADING)
                && GalaxyKeyScan.missingPermissions(app).length == 0;
        if (consumeDeferredMonitoringOnForegroundUnblock(prefs, eligible)) {
            if (run != null) return true;
            return resumeMonitoring();
        }
        app.changed();
        return run != null;
    }

    void pauseForDisarm(boolean preserveResumeOnArm) {
        boolean wasMonitoring = run != null
                || prefs.getBoolean(KEY_MONITORING, false)
                || prefs.getBoolean(KEY_RESUME_ON_ARM, false)
                || prefs.getBoolean(KEY_RESUME_ON_FOREGROUND_UNBLOCK, false);
        SharedPreferences.Editor editor = prefs.edit()
                .remove(KEY_MONITORING)
                .remove(KEY_RESUME_ON_FOREGROUND_UNBLOCK);
        if (preserveResumeOnArm && wasMonitoring) {
            editor.putBoolean(KEY_RESUME_ON_ARM, true);
        } else {
            editor.remove(KEY_RESUME_ON_ARM);
        }
        editor.apply();
        GalaxyLiveIsland.cancel(app);
        stop(UNAUTHORIZED_PAUSED_STATUS);
    }

    boolean restoreDeferredMonitoringOnArm() {
        if (!prefs.getBoolean(KEY_RESUME_ON_ARM, false)) return false;
        prefs.edit().remove(KEY_RESUME_ON_ARM).apply();
        if (!supported() || !supportedForCurrentBrand()
                || !profileConfigured() || !hasEnabledAction()) {
            return false;
        }
        if (blockedByForegroundLaunch()) {
            prefs.edit().putBoolean(KEY_RESUME_ON_FOREGROUND_UNBLOCK, true).apply();
            return false;
        }
        if (cardState() != CardState.READY) {
            return false;
        }
        prefs.edit().putBoolean(KEY_MONITORING, true).apply();
        return true;
    }

    void revokeWidget() {
        prefs.edit()
                .remove(KEY_WIDGET_ID)
                .remove(KEY_WIDGET_SIGNATURE)
                .remove(KEY_MONITORING)
                .remove(KEY_RESUME_ON_ARM)
                .remove(KEY_RESUME_ON_FOREGROUND_UNBLOCK)
                .remove(KEY_NEAR_QUICK_NOTICE)
                .remove(KEY_NOTICE_DISMISSED)
                .remove(KEY_POCKET_UNLOCK)
                .apply();
        if (app.washMode != null) app.washMode.clear();
        GalaxyLiveIsland.cancel(app);
        unlockProfiles().clearPocketUnlock();
        stop("顶部小组件或授权已变化，请重新保存钥匙绑定");
    }

    boolean bind(GenericKeyProfile updatedProfile, ReviewedWidget reviewed, boolean keepActionToggles) {
        if (!supportedForCurrentBrand() || blockedByForegroundLaunch() || !app.phoneVisible()
                || updatedProfile == null || !updatedProfile.isValid()
                || reviewed == null || !Objects.equals(reviewed, topCard())) {
            return false;
        }
        if (run != null) {
            clearMonitoringIntent();
            stop("重新配置无感钥匙，监测已暂停");
        }
        SharedPreferences.Editor editor = prefs.edit();
        writeProfile(editor, updatedProfile);
        editor.putInt(KEY_WIDGET_ID, reviewed.id())
                .putString(KEY_WIDGET_SIGNATURE, reviewed.signature())
                .remove(KEY_RESUME_ON_ARM)
                .remove(KEY_RESUME_ON_FOREGROUND_UNBLOCK)
                .remove(KEY_NOTICE_DISMISSED);
        if (!keepActionToggles) {
            editor.putBoolean(KEY_UNLOCK, true)
                    .putBoolean(KEY_LOCK, true)
                    .putBoolean(KEY_NEAR_QUICK_NOTICE, false)
                    .remove(KEY_POCKET_UNLOCK);
            if (app.washMode != null) app.washMode.clear();
        }
        editor.apply();
        TopHeaderAndCarAudioPolicy.syncFromBrandKeySave(
                prefs, app.activeVehicleId(), app.brand, updatedProfile.carAudioAddress(), updatedProfile.carAudioName());
        GalaxyLiveIsland.cancel(app);
        if (!keepActionToggles) {
            unlockProfiles().clearPocketUnlock();
        }
        clearUnverifiedCandidateHint();
        status = updatedProfile.hasScreenOffHardwareFilter()
                ? "已保存无感钥匙与当前车卡绑定"
                : "已保存前缀规则；请在车旁打开官方 App 连接一次或在钥匙配置中点选绑定本车设备";
        if (app.trip != null) app.trip.syncShizukuObservers();
        app.changed();
        return true;
    }

    void setEnabled(ControlDirection direction, boolean enabled) {
        if (!supportedForCurrentBrand() || !profileConfigured()) return;
        String key = switch (direction) {
            case UNLOCK -> KEY_UNLOCK;
            case LOCK -> KEY_LOCK;
            default -> null;
        };
        if (key == null || prefs.getBoolean(key, false) == enabled) return;
        prefs.edit().putBoolean(key, enabled).apply();
        if (run == null) app.changed();
        else if (!hasEnabledAction()) stop();
        else beginRun(true);
    }

    void setNearQuickNoticeEnabled(boolean enabled) {
        if (!supportedForCurrentBrand() || !profileConfigured()) return;
        if (prefs.getBoolean(KEY_NEAR_QUICK_NOTICE, false) == enabled) return;
        prefs.edit().putBoolean(KEY_NEAR_QUICK_NOTICE, enabled)
                .remove(KEY_NOTICE_DISMISSED)
                .apply();
        if (!enabled) GalaxyLiveIsland.cancel(app);
        if (run == null) app.changed();
        else if (!hasEnabledAction()) stop();
        else beginRun(true);
    }

    String start() {
        if (!supported() || !app.phoneVisible() || !supportedForCurrentBrand()) {
            return "请在当前品牌无感钥匙卡片开启监测";
        }
        if (blockedByForegroundLaunch()) {
            return foregroundBlockGuidance();
        }
        if (requiresShizukuRelay() && !isShizukuRelayLiveReady()) {
            String standby = shizukuRuntimeStandbyHint();
            return standby.isEmpty() ? "请先启动并授权 Shizuku 后再开启无感钥匙监测" : standby;
        }
        if (!profileConfigured()) {
            return "请先配置并绑定无感钥匙";
        }
        if (!hasEnabledAction()) {
            return "请先开启至少一项自动动作或近距离车锁通知";
        }
        CardState card = cardState();
        if (card != CardState.READY) {
            if (card == CardState.UNAUTHORIZED && app.widgets != null && app.widgets.primary() != null) {
                return "车控授权已关闭，请先在首页开启「允许车控」";
            }
            return card.hint;
        }
        if (GalaxyKeyScan.missingPermissions(app).length != 0) {
            return "请授予附近设备权限后启动监测";
        }
        if (run != null) return "";
        return beginRun(true);
    }

    boolean wantsMonitoring() {
        if (!supported() || !supportedForCurrentBrand() || blockedByForegroundLaunch()
                || !profileConfigured() || !hasEnabledAction()
                || !prefs.getBoolean(KEY_MONITORING, false)
                || GalaxyKeyScan.missingPermissions(app).length != 0) {
            return false;
        }
        CardState card = cardState();
        return card == CardState.READY || card == CardState.LOADING;
    }

    boolean resumeMonitoring() {
        if (run != null || !wantsMonitoring()) return false;
        return beginRun(false).isEmpty();
    }

    Run restoreStickyRun() {
        if (run != null) return run;
        if (!wantsMonitoring()) return null;
        scanState = GalaxyProximity.ScanState.STARTING;
        signal = null;
        connectedTransitions = List.of();
        broadcastTransitions = List.of();
        Run selected = new Run(++nextId, app.brand.id, unlock(), lock(), nearQuickNoticeEnabled());
        run = selected;
        status = "正在恢复息屏监测";
        app.updateWidgetListening();
        app.changed();
        return selected;
    }

    void setBusyStateSupplier(Supplier<MultiVehicleKeyStandbyRouter.ActiveKeyBusyState> supplier) {
        this.busyStateSupplier = supplier;
    }

    MultiVehicleKeyStandbyRouter.ActiveKeyBusyState activeBusyState() {
        Supplier<MultiVehicleKeyStandbyRouter.ActiveKeyBusyState> s = busyStateSupplier;
        if (run == null || s == null) return null;
        return s.get();
    }

    List<GenericKeyBroadcastParser.FilterSpec> auxiliaryStandbyFilterSpecs() {
        return app == null ? List.of() : app.auxiliaryStandbyFilterSpecsForActiveScan();
    }

    void forwardAuxiliaryAdvertisement(ScanResult result) {
        if (app != null && result != null) {
            app.onAuxiliaryKeyScanResult(result);
        }
    }

    private String beginRun(boolean clearIntentOnError) {
        if (clearIntentOnError && app != null) app.clearStandbySessionPause();
        boolean replacing = run != null;
        scanState = GalaxyProximity.ScanState.STARTING;
        signal = null;
        connectedTransitions = List.of();
        broadcastTransitions = List.of();
        prefs.edit().remove(KEY_NOTICE_DISMISSED).apply();
        Run selected = new Run(++nextId, app.brand.id, unlock(), lock(), nearQuickNoticeEnabled());
        run = selected;
        prefs.edit()
                .putBoolean(KEY_MONITORING, true)
                .remove(KEY_RESUME_ON_ARM)
                .remove(KEY_RESUME_ON_FOREGROUND_UNBLOCK)
                .apply();
        status = clearIntentOnError ? "正在启动息屏监测" : "正在自动恢复监测";
        try {
            app.startForegroundService(new Intent(app, GenericKeyService.class).putExtra(RUN_ID, selected.id()));
            if (app.trip != null) app.trip.syncShizukuObservers();
            app.syncStandbyKeyMonitorService();
            app.updateWidgetListening();
            app.changed();
            return "";
        } catch (IllegalStateException | SecurityException unavailable) {
            if (clearIntentOnError) clearMonitoringIntent();
            finished(selected, clearIntentOnError ? "系统未能启动无感钥匙监测" : "等待系统允许恢复无感钥匙监测");
            if (replacing) app.stopService(new Intent(app, GenericKeyService.class));
            return status;
        }
    }

    void stop() {
        clearMonitoringIntent();
        if (app.washMode != null) app.washMode.clear();
        stop("监测已暂停");
    }

    private void stop(String reason) {
        GalaxyLiveIsland.cancel(app);
        if (run == null) return;
        finished(run, reason);
        app.stopService(new Intent(app, GenericKeyService.class));
    }

    boolean current(Run selected) {
        return selected != null
                && selected == run
                && supportedForCurrentBrand()
                && app.brand.id.equals(selected.brandId());
    }

    void report(Run selected, String message, GalaxyProximity.ScanState scan, GalaxyProximity.Signal reading,
                List<CarProximityEngine.TransitionEntry> control, List<CarProximityEngine.TransitionEntry> broadcast) {
        if (!current(selected)) return;
        if (reading != null && app != null) {
            app.diagnosticProbes.bleRssiRing().recordSample(
                    System.currentTimeMillis(),
                    "GENERIC",
                    scan == null ? "" : scan.label,
                    reading.connected(),
                    reading.dbm(),
                    reading.band() == null ? "" : reading.band().label);
        }
        connectedTransitions = control;
        broadcastTransitions = broadcast;
        if (status.equals(message) && Objects.equals(signal, reading) && scanState == scan) return;
        scanState = scan;
        status = message;
        signal = reading;
        app.keyTelemetryChanged();
    }

    void finished(Run selected, String message) {
        if (selected == null || run != selected) return;
        run = null;
        signal = null;
        scanState = GalaxyProximity.ScanState.STOPPED;
        status = message;
        clearUnverifiedCandidateHint();
        officialWakeBackoff.reset();
        lastOfficialWakeAtMs = 0L;
        lastVehicleBeaconAtMs = 0L;
        if (app.brand == BrandConfig.GEELY) {
            GalaxyKeyBridge.unbindKeepAlive(app);
        }
        GalaxyLiveIsland.cancel(app);
        if (app.trip != null) app.trip.syncShizukuObservers();
        app.updateWidgetListening();
        app.changed();
    }
}
