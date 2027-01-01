package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** Owns the reviewed vehicle and the explicitly started monitoring session. */
final class LynkKeyAutomation {
    private static final String ADDRESS = "lynkKeyAddress";
    private static final String UNLOCK = "lynkKeyAutoUnlock";
    private static final String LOCK = "lynkKeyAutoLock";
    static final String NEAR_QUICK_NOTICE = "lynkKeyNearQuickNotice";
    static final String NOTICE_DISMISSED = "lynkKeyNoticeDismissed";
    private static final String WAKE = "lynkKeySharedAllowWake";
    private static final String LEGACY_WAKE = "lynkReviewedKeyAllowWake";
    private static final String POCKET_UNLOCK = "lynkKeyPocketUnlock";
    // Reuse the 0.5.29 top-card review so an upgrade does not require another widget binding.
    private static final String WIDGET_ID = "lynkKeyWidgetId";
    private static final String WIDGET_SIGNATURE = "lynkKeyWidgetSignature";
    private static final String CONFIRMED_ADDRESSES = "lynkKeyConfirmedAddresses";
    static final String CAR_AUDIO_ADDRESS = "lynkKeyCarAudioAddress";
    static final String CAR_AUDIO_NAME = "lynkKeyCarAudioName";
    private static final String REVIEWED_NAME = "lynkReviewedPeerName";
    static final String MATCH_MODE = "lynkKeyMatchMode";
    private static final String REVIEWED_HISTORY = "lynkOwnerReviewedAddressesV2";
    private static final String MONITORING = "lynkKeyMonitoringEnabled";
    static final String RESUME_ON_ARM = "lynkKeyResumeOnArm";
    static final String RUN_ID = "lynkKeyRunId";

    record Run(long id, String address, boolean unlock, boolean lock, boolean quickNotice) {
        Run(long id, String address, boolean unlock, boolean lock) {
            this(id, address, unlock, lock, false);
        }

        boolean enabled(ControlDirection direction) {
            return direction == ControlDirection.UNLOCK ? unlock : direction == ControlDirection.LOCK && lock;
        }
    }

    record ReviewedWidget(int id, String signature) {}

    record PickerMapping(String address, String deviceName, String carAudioAddress, String carAudioName) {
        boolean valid() { return GenericKeyProfile.isValidMac(address); }
        boolean hasCarAudio() { return !carAudioAddress.isEmpty(); }
    }

    enum CardState {
        READY(""), UNAUTHORIZED("请在首页绑定顶部领克小组件并开启车控授权"),
        LOADING("等待顶部小组件加载车辆信息"), NEEDS_REVIEW("请核对本车与首页顶部小组件");
        final String hint;
        CardState(String hint) { this.hint = hint; }

        static CardState compare(ReviewedWidget top, int savedId, String savedSignature) {
            if (top.id() != savedId) return NEEDS_REVIEW;
            if (top.signature().isEmpty()) return LOADING;
            return GalaxyWidgets.sameAppVersionAndCarImage(savedSignature, top.signature()) ? READY : NEEDS_REVIEW;
        }
    }

    private final GarageApp app;
    private final SharedPreferences prefs;
    private final LynkKeyLink link = new LynkKeyLink();
    private final BleCarTransport transport = new BleCarTransport();
    private GalaxyUnlockProfiles unlockProfiles;
    private Run run;
    private long nextId;
    private String status = "";
    private GalaxyProximity.Signal signal;
    private GalaxyProximity.ScanState scanState = GalaxyProximity.ScanState.STOPPED;
    private Runnable monitorObserver;
    private Supplier<MultiVehicleKeyStandbyRouter.ActiveKeyBusyState> busyStateSupplier;
    private List<CarProximityEngine.TransitionEntry> connectedTransitions = List.of();
    private List<CarProximityEngine.TransitionEntry> broadcastTransitions = List.of();

    LynkKeyAutomation(GarageApp app, SharedPreferences prefs) {
        this.app = app;
        this.prefs = prefs;
    }

    boolean supported() { return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && GalaxyKeyScan.supported(app); }
    Run run() { return run; }
    String address() { return prefs.getString(ADDRESS, ""); }
    boolean unlock() { return prefs.getBoolean(UNLOCK, false); }
    boolean lock() { return prefs.getBoolean(LOCK, false); }

    boolean nearQuickNoticeEnabled() {
        return supported() && app.brand == BrandConfig.LYNKCO && addressReviewed()
                && prefs.getBoolean(NEAR_QUICK_NOTICE, false);
    }

    boolean hasEnabledAction() {
        return unlock() || lock() || nearQuickNoticeEnabled();
    }

    boolean noticeDismissed() {
        return prefs.getBoolean(NOTICE_DISMISSED, false);
    }

    void setNoticeDismissed(boolean dismissed) {
        if (dismissed) prefs.edit().putBoolean(NOTICE_DISMISSED, true).apply();
        else prefs.edit().remove(NOTICE_DISMISSED).apply();
    }

    String status() { return status; }
    GalaxyProximity.Signal signal() { return signal; }
    GalaxyProximity.ScanState scanState() { return scanState; }
    void setMonitorObserver(Runnable observer) { monitorObserver = observer; }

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

    void forwardAuxiliaryAdvertisement(android.bluetooth.le.ScanResult result) {
        if (app != null && result != null) {
            app.onAuxiliaryKeyScanResult(result);
        }
    }
    void recheckMonitoring() {
        if (run != null && monitorObserver != null) monitorObserver.run();
        app.changed();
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
        for (var entry : entries) out.add(new CarProximityEngine.TransitionEntry(entry.timeMs(),
                entry.fromState(), entry.toState(), source + " · " + entry.detail()));
    }

    String savedKeyLabel() {
        String active = address();
        if (!GenericKeyProfile.isValidMac(active)) return "";
        String name = savedName();
        String base = (name.isEmpty() ? "车机" : name) + " · 地址尾号 " + active.substring(active.length() - 5);
        String audioAddr = carAudioAddress();
        if (audioAddr.isEmpty()) return base;
        String audioName = carAudioName();
        String audioLabel = audioName.isEmpty() ? ("尾号 " + audioAddr.substring(audioAddr.length() - 5)) : audioName;
        return base + " · 关联车机 " + audioLabel;
    }

    String carAudioAddress() {
        String direct = GenericKeyProfile.normalizeMac(prefs.getString(CAR_AUDIO_ADDRESS, ""));
        if (!direct.isEmpty()) return direct;
        return TopHeaderAndCarAudioPolicy.resolveInheritedForActiveVehicle(prefs, BrandConfig.LYNKCO).address();
    }

    String carAudioName() {
        String directAddr = GenericKeyProfile.normalizeMac(prefs.getString(CAR_AUDIO_ADDRESS, ""));
        if (!directAddr.isEmpty()) {
            String raw = prefs.getString(CAR_AUDIO_NAME, "");
            return raw == null ? "" : raw.trim();
        }
        return TopHeaderAndCarAudioPolicy.resolveInheritedForActiveVehicle(prefs, BrandConfig.LYNKCO).name();
    }

    enum ProposalLinkDecision {
        PROCEED,
        HANDOFF_DISCONNECT_LOCK,
        WAIT_FOR_LINK
    }

    static boolean shouldSuppressAutoLock(boolean carAudioConnected) {
        return GenericKeyCarAudioMonitor.suppressesAutoLock(carAudioConnected);
    }

    static ProposalLinkDecision evaluateProposalLink(ControlDirection direction,
                                                     boolean connectedForControl,
                                                     boolean readyForDisconnectLock) {
        if (connectedForControl) return ProposalLinkDecision.PROCEED;
        if (direction == ControlDirection.LOCK && readyForDisconnectLock) {
            return ProposalLinkDecision.HANDOFF_DISCONNECT_LOCK;
        }
        return ProposalLinkDecision.WAIT_FOR_LINK;
    }

    /**
     * Evaluates whether a Lynk secondary widget confirmation overlay ("确认上锁车辆？") may be
     * submitted after the initial lock tap was already dispatched from a verified FAR proposal.
     *
     * <p>If the owner keeps walking out of BLE range between the first tap and the confirmation
     * dialog (either dropping the GATT connection with {@code readyForDisconnectLock} or ceasing
     * new RSSI reads while still nominally connected), confirmation should proceed rather than
     * aborting departure lock — whereas a fresh reading showing movement back into MIDDLE/NEAR
     * aborts confirmation safely.
     */
    static boolean canConfirmAutoLockAfterFirstTap(boolean baseSessionAndEnvironmentReady,
                                                   boolean liveConnectedRangeReady,
                                                   boolean sampleFresh,
                                                   boolean readyForDisconnectLock,
                                                   boolean connectedForControl,
                                                   GalaxyProximityPolicy.Band currentLockBand) {
        if (!baseSessionAndEnvironmentReady) return false;
        if (liveConnectedRangeReady) return true;
        if (sampleFresh || currentLockBand == GalaxyProximityPolicy.Band.NEAR) return false;
        return readyForDisconnectLock || connectedForControl;
    }

    static GenericKeyProfile.MatchMode defaultPickerMatchMode(String savedName, String savedAddress) {
        String cleanName = savedName == null ? "" : savedName.trim();
        String normAddr = GenericKeyProfile.normalizeMac(savedAddress);
        if (cleanName.isEmpty() && !normAddr.isEmpty()) return GenericKeyProfile.MatchMode.ADDRESS_ONLY;
        return GenericKeyProfile.MatchMode.EXACT_NAME;
    }

    static GenericKeyProfile.MatchMode readPickerMatchMode(SharedPreferences prefs) {
        if (prefs == null) return null;
        String raw = prefs.getString(MATCH_MODE, "");
        return raw == null || raw.isBlank() ? null : GenericKeyProfile.MatchMode.fromId(raw);
    }

    GenericKeyProfile.MatchMode pickerMatchMode() {
        return readPickerMatchMode(prefs);
    }

    GenericKeyProfile.MatchMode pickerOrDefaultMatchMode() {
        GenericKeyProfile.MatchMode explicit = pickerMatchMode();
        return explicit != null ? explicit : defaultPickerMatchMode(savedName(), address());
    }

    static GenericKeyProfile toPickerProfile(SharedPreferences prefs) {
        if (prefs == null) return GenericKeyProfile.EMPTY;
        String addr = GenericKeyProfile.normalizeMac(prefs.getString(ADDRESS, ""));
        String name = prefs.getString(REVIEWED_NAME, "");
        String history = prefs.getString(REVIEWED_HISTORY, "");
        String audioAddr = GenericKeyProfile.normalizeMac(prefs.getString(CAR_AUDIO_ADDRESS, ""));
        String audioName = prefs.getString(CAR_AUDIO_NAME, "");
        if (audioAddr.isEmpty()) {
            TopHeaderAndCarAudioPolicy.CarAudioBinding inherited =
                    TopHeaderAndCarAudioPolicy.resolveInheritedForActiveVehicle(prefs, BrandConfig.LYNKCO);
            audioAddr = inherited.address();
            audioName = inherited.name();
        }
        GenericKeyProfile.MatchMode explicit = readPickerMatchMode(prefs);
        GenericKeyProfile.MatchMode mode = explicit != null ? explicit : defaultPickerMatchMode(name, addr);
        return new GenericKeyProfile(
                addr,
                name,
                mode,
                "",
                GenericKeyProfile.NO_MANUFACTURER_ID,
                history,
                audioAddr,
                audioName);
    }

    GenericKeyProfile toPickerProfile() {
        return toPickerProfile(prefs);
    }

    static PickerMapping mapFromPickerProfile(GenericKeyProfile profile) {
        if (profile == null) return new PickerMapping("", "", "", "");
        String addr = profile.activeScanAddress();
        String deviceName = profile.matchMode() == GenericKeyProfile.MatchMode.ADDRESS_ONLY ? "" : profile.keyName();
        return new PickerMapping(addr, deviceName, profile.carAudioAddress(), profile.carAudioName());
    }

    static GalaxyKeyAddresses readReviewedAddresses(SharedPreferences prefs) {
        if (prefs == null) return new GalaxyKeyAddresses("", "");
        return LynkKeyLink.reviewedAddresses(
                prefs.getString(REVIEWED_NAME, ""),
                readPickerMatchMode(prefs),
                prefs.getString(REVIEWED_HISTORY, ""));
    }

    static boolean isAddressReviewed(SharedPreferences prefs) {
        return prefs != null
                && GenericKeyProfile.isValidMac(prefs.getString(ADDRESS, ""))
                && !readReviewedAddresses(prefs).encode().isEmpty();
    }

    private GalaxyKeyAddresses reviewedAddresses() {
        return readReviewedAddresses(prefs);
    }

    boolean addressReviewed() {
        return isAddressReviewed(prefs);
    }
    boolean verifiedAddress(String address) { return reviewedAddresses().contains(address); }
    String savedName() { return prefs.getString(REVIEWED_NAME, ""); }
    boolean canDiscoverBySavedName() { return LynkKeyLink.canDiscoverByName(savedName(), pickerMatchMode()); }

    String reviewedScanAddress(Run selected) {
        var addresses = reviewedAddresses();
        return addresses.contains(selected.address()) ? selected.address() : addresses.mostRecent();
    }

    CarKeyConnections.Candidate candidate(CarKeyConnections snapshot) {
        String name = savedName();
        GenericKeyProfile.MatchMode mode = pickerMatchMode();
        if (!name.isEmpty() || mode != null) {
            if (LynkKeyLink.isRecognizedFullKeyName(name)) {
                return snapshot.candidate(LynkKeyLink.namesFamilyFor(name));
            }
            var matched = LynkKeyLink.matchingPeer(snapshot, address(), name, mode);
            if (matched != null) return new CarKeyConnections.Candidate(CarKeyConnections.State.READY, matched);
            if (snapshot.state() != CarKeyConnections.State.READY) {
                return new CarKeyConnections.Candidate(snapshot.state(), null);
            }
        }
        var lynk = snapshot.candidate(GalaxyKeyPeer.Names.LYNK);
        if (lynk.state() != CarKeyConnections.State.NO_RECOGNIZED_VEHICLE) return lynk;
        return snapshot.candidate(GalaxyKeyPeer.Names.GALAXY);
    }

    LynkKeyLink.Match checkAddress(CarKeyConnections snapshot, long now) {
        if (!addressReviewed() || !matchesWidget()) {
            link.clear();
            return LynkKeyLink.Match.OFFLINE;
        }
        String active = address();
        String name = savedName();
        var mode = pickerMatchMode();
        var reviewed = reviewedAddresses();
        var match = link.observe(snapshot, new GalaxyKeyPeer(active, name, true), mode, reviewed,
                () -> transport.isConnected(app, active), now);
        var peer = LynkKeyLink.matchingPeer(snapshot, active, name, mode);
        if (match == LynkKeyLink.Match.RESTORED && peer != null) {
            boolean previouslyReviewed = reviewed.contains(peer.address());
            if (previouslyReviewed || LynkKeyLink.canDiscoverByName(name, mode)) {
                reviewed = new GalaxyKeyAddresses(peer.address(), reviewed.encode());
            }
            prefs.edit().putString(REVIEWED_HISTORY, reviewed.encode()).putString(ADDRESS, peer.address()).apply();
            link.clear();
            signal = null;
            if (run != null) run = new Run(++nextId, peer.address(), run.unlock(), run.lock(), run.quickNotice());
            status = previouslyReviewed ? "已恢复核对过的车机连接" : "已自动核对并恢复同名车机地址";
            verifyCurrentOfficialPeer();
        }
        return match;
    }

    void verifyCurrentOfficialPeer() {
        String active = address();
        if ((!app.phoneVisible() && run == null) || active.isEmpty() || !addressReviewed() || verifiedAddress(active)
                || !matchesWidget() || !MiHomeNotificationListener.identifiesCurrentKeyPeer(BrandConfig.LYNKCO, active)) return;
        // A connected notice with no device, another address or a conflicting live car cannot vouch for a rotation.
        if (!LynkKeyLink.matchesConnectedPeer(CarKeyConnections.read(app), active, savedName(), pickerMatchMode())) return;
        var history = new GalaxyKeyAddresses(active, reviewedAddresses().encode());
        prefs.edit().putString(REVIEWED_HISTORY, history.encode()).apply();
        status = "领克钥匙已核对新的本车地址";
        app.changed();
    }

    void clearObservation() { link.clear(); }

    boolean matchesReviewedName(GalaxyKeyPeer peer) {
        if (!addressReviewed() || peer == null || !peer.lowEnergy()) return false;
        String name = savedName();
        if (LynkKeyLink.isRecognizedFullKeyName(name)) {
            return LynkKeyLink.namesFamilyFor(name).fullMatch(name, peer);
        }
        GenericKeyProfile.MatchMode mode = pickerMatchMode();
        if (mode == GenericKeyProfile.MatchMode.ADDRESS_ONLY) {
            return peer.address().equalsIgnoreCase(address());
        }
        if (mode == GenericKeyProfile.MatchMode.NAME_PREFIX) {
            String clean = name.trim();
            return clean.length() >= 2 && peer.name().regionMatches(true, 0, clean, 0, clean.length());
        }
        return !name.isBlank() && peer.name().equalsIgnoreCase(name.trim());
    }

    String diagnostic() {
        var snapshot = CarKeyConnections.read(app);
        int count = LynkKeyLink.namesFamilyFor(savedName()).candidates(snapshot.peers()).size();
        long le = snapshot.peers().stream().filter(GalaxyKeyPeer::lowEnergy).map(GalaxyKeyPeer::address).distinct().count();
        long named = snapshot.peers().stream().filter(peer -> peer.lowEnergy() && !peer.name().isEmpty())
                .map(GalaxyKeyPeer::address).distinct().count();
        return "领克钥匙连接: " + candidate(snapshot).state().name() + " | 低功耗连接: " + le
                + " | 可读名称: " + named + " | 名称匹配: " + count
                + " | 绑定地址在线: " + snapshot.includes(address()) + " | 本车地址已核对: " + verifiedAddress(address())
                + " | 近距实况通知: " + nearQuickNoticeEnabled()
                + " | 已启动监测: " + (run != null) + " | 扫描: " + scanState.label
                + " | 信号: " + (signal == null ? "暂无有效样本" : signal.label()) + "\n";
    }

    boolean matchesBroadcast(Run selected, String address, String observedName) {
        return current(selected) && verifiedAddress(address)
                && LynkKeyLink.matchesAdvertisement(selected.address(), savedName(), pickerMatchMode(), address, observedName);
    }

    boolean connectedForControl(Run selected) {
        return current(selected) && matchesWidget() && LynkKeyLink.canControl(CarKeyConnections.read(app),
                selected.address(), savedName(), pickerMatchMode(), reviewedAddresses());
    }

    boolean readyForDisconnectLock(Run selected) {
        if (!current(selected) || !matchesWidget() || !verifiedAddress(selected.address())) return false;
        return isSnapshotDisconnectedForLock(CarKeyConnections.read(app), selected.address(), savedName(), pickerMatchMode());
    }

    static boolean isSnapshotDisconnectedForLock(CarKeyConnections snapshot, String boundAddress,
                                                 String savedName, GenericKeyProfile.MatchMode pickerMode) {
        if (snapshot == null) return false;
        if (snapshot.state() == CarKeyConnections.State.NO_GATT_CONNECTION) return true;
        if (snapshot.state() != CarKeyConnections.State.READY) return false;
        if (snapshot.includes(boundAddress)) return false;
        if (LynkKeyLink.matchingPeer(snapshot, boundAddress, savedName, pickerMode) != null) return false;
        if (LynkKeyLink.isRecognizedFullKeyName(savedName)) {
            return snapshot.candidate(LynkKeyLink.namesFamilyFor(savedName)).state()
                    == CarKeyConnections.State.NO_RECOGNIZED_VEHICLE;
        }
        return true;
    }

    boolean officialWakeEnabled() {
        return GalaxyUnlockProfiles.sharedOfficialWake(prefs, planPreferences(), WAKE, LEGACY_WAKE);
    }

    void setOfficialWakeEnabled(boolean enabled) {
        if (app.brand != BrandConfig.LYNKCO || !addressReviewed() || officialWakeEnabled() == enabled) return;
        prefs.edit().putBoolean(WAKE, enabled).apply();
        recheckMonitoring();
    }

    private SharedPreferences planPreferences() {
        return app.getSharedPreferences("lynkUnlockProfiles", Context.MODE_PRIVATE);
    }

    GalaxyUnlockProfiles unlockProfiles() {
        if (unlockProfiles == null) {
            unlockProfiles = new GalaxyUnlockProfiles(planPreferences(), prefs.getInt(POCKET_UNLOCK, 0),
                    false, app::vehiclePluggedIn);
        }
        return unlockProfiles;
    }

    ReviewedWidget topCard() {
        if (app.brand != BrandConfig.LYNKCO || !app.isArmed()) return null;
        var card = app.widgets.primary();
        String signature = app.widgets.keyCardSignature(app.widgets.providerIdentity());
        return card == null || signature.isEmpty() ? null : new ReviewedWidget(card.id, signature);
    }

    CardState cardState() {
        if (app.brand != BrandConfig.LYNKCO || app.widgets == null) return CardState.UNAUTHORIZED;
        var card = app.widgets.primary();
        if (card == null) {
            int savedId = prefs.getInt(WIDGET_ID, -1);
            return app.hasDeferredControlAuthorization() && savedId >= 0 && app.widgets.hasPersistedCard(savedId)
                    ? CardState.LOADING : CardState.UNAUTHORIZED;
        }
        int savedId = prefs.getInt(WIDGET_ID, -1);
        if (!app.isArmed()) {
            return (card.id == savedId && app.hasTransientSetupAuthorizationHold())
                    ? CardState.LOADING : CardState.UNAUTHORIZED;
        }
        if (card.id != savedId) return CardState.NEEDS_REVIEW;
        String liveSig = app.widgets.keyCardSignature(app.widgets.providerIdentity());
        if (liveSig.isEmpty()) return CardState.LOADING;
        String savedSig = prefs.getString(WIDGET_SIGNATURE, "");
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
            prefs.edit().putString(WIDGET_SIGNATURE, liveSig).apply();
            if (CardState.NEEDS_REVIEW.hint.equals(status)) status = "";
            if (versionChanged) {
                app.appendEvent("领克钥匙签名已自动同步", "检测到官方 App 版本更新，核对同车与车锁正常后已无感更新绑定", false);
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

    boolean matchesWidget() { return cardState() == CardState.READY; }

    void clearMonitoringIntent() {
        prefs.edit().remove(MONITORING).remove(RESUME_ON_ARM).apply();
    }

    void reload() {
        stop();
        unlockProfiles = null;
        link.clear();
        status = "";
        signal = null;
        connectedTransitions = List.of();
        broadcastTransitions = List.of();
    }

    void reloadPreservingIntent() {
        if (app.washMode != null) app.washMode.clear();
        link.clear();
        stop("座驾已切换，监测已挂起");
        unlockProfiles = null;
        status = "";
        signal = null;
        connectedTransitions = List.of();
        broadcastTransitions = List.of();
    }

    void pauseForUnauthorized() {
        pauseForDisarm(false);
    }

    void pauseForDisarm(boolean preserveResumeOnArm) {
        link.clear();
        boolean wasMonitoring = run != null
                || prefs.getBoolean(MONITORING, false)
                || prefs.getBoolean(RESUME_ON_ARM, false);
        SharedPreferences.Editor editor = prefs.edit().remove(MONITORING);
        if (preserveResumeOnArm && wasMonitoring) {
            editor.putBoolean(RESUME_ON_ARM, true);
        } else {
            editor.remove(RESUME_ON_ARM);
        }
        editor.apply();
        GalaxyLiveIsland.cancel(app);
        stop("车控授权已关闭，监测已暂停");
    }

    boolean restoreDeferredMonitoringOnArm() {
        if (!prefs.getBoolean(RESUME_ON_ARM, false)) return false;
        prefs.edit().remove(RESUME_ON_ARM).apply();
        if (!supported() || app.brand != BrandConfig.LYNKCO || address().isEmpty()
                || !hasEnabledAction() || cardState() != CardState.READY) {
            return false;
        }
        prefs.edit().putBoolean(MONITORING, true).apply();
        return true;
    }

    void revokeWidget() {
        link.clear();
        prefs.edit().remove(WIDGET_ID).remove(WIDGET_SIGNATURE).remove(MONITORING).remove(RESUME_ON_ARM)
                .remove(NEAR_QUICK_NOTICE).remove(NOTICE_DISMISSED)
                .putBoolean(WAKE, false).remove(POCKET_UNLOCK).apply();
        if (app.washMode != null) app.washMode.clear();
        GalaxyLiveIsland.cancel(app);
        unlockProfiles().clearPocketUnlock();
        stop("顶部小组件或授权已变化，请重新核对本车");
    }

    boolean bind(String previous, GalaxyKeyPeer peer, ReviewedWidget reviewed, boolean keepSettings, Run reviewedRun) {
        if (app.brand != BrandConfig.LYNKCO || run != reviewedRun || !app.phoneVisible() || reviewed == null
                || !previous.equals(address()) || !Objects.equals(reviewed, topCard())) return false;
        var snapshot = CarKeyConnections.read(app);
        if (!peer.equals(candidate(snapshot).peer())) return false;
        if (keepSettings && (!matchesWidget() || !matchesReviewedName(peer) || !previous.equals(peer.address())
                && (snapshot.includes(previous) || transport.isConnected(app, previous)))) return false;
        if (run != null) stop("重新绑定车机，监测已暂停");
        var history = new GalaxyKeyAddresses(peer.address(), keepSettings ? reviewedAddresses().encode() : "");
        var editor = prefs.edit().putString(ADDRESS, peer.address()).putString(REVIEWED_NAME, peer.name())
                .remove(MATCH_MODE)
                .putString(REVIEWED_HISTORY, history.encode()).remove(CONFIRMED_ADDRESSES)
                .putInt(WIDGET_ID, reviewed.id()).putString(WIDGET_SIGNATURE, reviewed.signature())
                .remove(NOTICE_DISMISSED);
        if (!keepSettings) {
            editor.remove(UNLOCK).remove(LOCK).putBoolean(NEAR_QUICK_NOTICE, false)
                    .putBoolean(WAKE, false).remove(POCKET_UNLOCK);
            if (app.washMode != null) app.washMode.clear();
        }
        editor.apply();
        GalaxyLiveIsland.cancel(app);
        if (!keepSettings) unlockProfiles().clearPocketUnlock();
        link.clear();
        status = "已核对本车和顶部小组件";
        app.changed();
        return true;
    }

    String bindFromPicker(GenericKeyProfile draft, ReviewedWidget reviewed, boolean keepSettings, Run reviewedRun) {
        if (app.brand != BrandConfig.LYNKCO || run != reviewedRun || !app.phoneVisible()) {
            return "车辆授权或运行状态已变化，请重试";
        }
        if (reviewed == null || !Objects.equals(reviewed, topCard())) {
            return "顶部领克小组件已变化，请重试";
        }
        PickerMapping mapped = mapFromPickerProfile(draft);
        if (!mapped.valid()) {
            return "领克专有测距引擎需要有效的蓝牙 MAC 地址，请先点选扫描到的设备或手动填写 MAC";
        }
        String previous = address();
        boolean sameUniqueNamedVehicle = !mapped.deviceName().isEmpty()
                && KeySetupAdvisor.hasUniqueVehicleKeyIdentity(BrandConfig.LYNKCO, mapped.deviceName())
                && mapped.deviceName().equalsIgnoreCase(savedName());
        boolean sameVehicle = keepSettings && matchesWidget()
                && (previous.equalsIgnoreCase(mapped.address()) || sameUniqueNamedVehicle)
                && (savedName().isEmpty() || savedName().equalsIgnoreCase(mapped.deviceName()));
        if (run != null) stop("重新绑定车机，监测已暂停");
        String pickerConfirmed = (draft != null
                && draft.matchMode() != GenericKeyProfile.MatchMode.ADDRESS_ONLY
                && KeySetupAdvisor.hasUniqueVehicleKeyIdentity(BrandConfig.LYNKCO, mapped.deviceName()))
                ? draft.confirmedAddresses() : "";
        String prevReviewed = sameVehicle ? reviewedAddresses().encode() : "";
        String combinedHistory = pickerConfirmed.isEmpty() ? prevReviewed
                : (prevReviewed.isEmpty() ? pickerConfirmed : pickerConfirmed + "," + prevReviewed);
        var history = new GalaxyKeyAddresses(mapped.address(), combinedHistory);
        var editor = prefs.edit()
                .putString(ADDRESS, mapped.address())
                .putString(REVIEWED_NAME, mapped.deviceName())
                .putString(MATCH_MODE, draft.matchMode().id)
                .putString(REVIEWED_HISTORY, history.encode())
                .remove(CONFIRMED_ADDRESSES)
                .putInt(WIDGET_ID, reviewed.id())
                .putString(WIDGET_SIGNATURE, reviewed.signature())
                .putString(CAR_AUDIO_ADDRESS, mapped.carAudioAddress())
                .putString(CAR_AUDIO_NAME, mapped.carAudioName())
                .remove(NOTICE_DISMISSED);
        if (!sameVehicle) {
            editor.remove(UNLOCK).remove(LOCK).putBoolean(NEAR_QUICK_NOTICE, false)
                    .putBoolean(WAKE, false).remove(POCKET_UNLOCK);
            if (app.washMode != null) app.washMode.clear();
        }
        editor.apply();
        TopHeaderAndCarAudioPolicy.syncFromBrandKeySave(
                prefs, app.activeVehicleId(), BrandConfig.LYNKCO, mapped.carAudioAddress(), mapped.carAudioName());
        GalaxyLiveIsland.cancel(app);
        if (!sameVehicle) unlockProfiles().clearPocketUnlock();
        link.clear();
        status = sameVehicle ? "已更新领克钥匙配置，保留原有开关" : "已核对本车和顶部小组件";
        app.changed();
        return status;
    }

    void setEnabled(ControlDirection direction, boolean enabled) {
        if (app.brand != BrandConfig.LYNKCO || !addressReviewed()) return;
        String preference = switch (direction) {
            case UNLOCK -> UNLOCK;
            case LOCK -> LOCK;
            default -> null;
        };
        if (preference == null || prefs.getBoolean(preference, false) == enabled) return;
        prefs.edit().putBoolean(preference, enabled).apply();
        if (run == null) app.changed();
        else if (!hasEnabledAction()) stop();
        else beginRun(true);
    }

    void setNearQuickNoticeEnabled(boolean enabled) {
        if (app.brand != BrandConfig.LYNKCO || !addressReviewed()) return;
        if (prefs.getBoolean(NEAR_QUICK_NOTICE, false) == enabled) return;
        prefs.edit().putBoolean(NEAR_QUICK_NOTICE, enabled)
                .remove(NOTICE_DISMISSED)
                .apply();
        if (!enabled) GalaxyLiveIsland.cancel(app);
        if (run == null) app.changed();
        else if (!hasEnabledAction()) stop();
        else beginRun(true);
    }

    String start() {
        if (!supported() || !app.phoneVisible() || app.brand != BrandConfig.LYNKCO) return "请在领克无感钥匙页开启监测";
        if (!addressReviewed()) return "请先完成本车识别";
        if (!hasEnabledAction()) return "请先开启至少一项自动动作或近距离车锁通知";
        CardState card = cardState();
        if (card != CardState.READY) return card.hint;
        if (GalaxyKeyScan.missingPermissions(app).length != 0) {
            return "请授予附近设备权限后启动监测";
        }
        if (run != null) return "";
        return beginRun(true);
    }

    boolean wantsMonitoring() {
        if (!supported() || !addressReviewed() || !hasEnabledAction()
                || !prefs.getBoolean(MONITORING, false)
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
        link.clear();
        scanState = GalaxyProximity.ScanState.STARTING;
        signal = null;
        connectedTransitions = List.of();
        broadcastTransitions = List.of();
        Run selected = new Run(++nextId, address(), unlock(), lock(), nearQuickNoticeEnabled());
        run = selected;
        status = "正在恢复息屏监测";
        app.updateWidgetListening();
        app.changed();
        return selected;
    }

    private String beginRun(boolean clearIntentOnError) {
        if (clearIntentOnError && app != null) app.clearStandbySessionPause();
        boolean replacing = run != null;
        link.clear();
        scanState = GalaxyProximity.ScanState.STARTING;
        signal = null;
        connectedTransitions = List.of();
        broadcastTransitions = List.of();
        prefs.edit().remove(NOTICE_DISMISSED).apply();
        Run selected = new Run(++nextId, address(), unlock(), lock(), nearQuickNoticeEnabled());
        run = selected;
        prefs.edit().putBoolean(MONITORING, true).remove(RESUME_ON_ARM).apply();
        status = clearIntentOnError ? "正在启动息屏监测" : "正在自动恢复监测";
        try {
            app.startForegroundService(new Intent(app, LynkKeyService.class).putExtra(RUN_ID, selected.id()));
            app.syncStandbyKeyMonitorService();
            app.updateWidgetListening();
            app.changed();
            return "";
        } catch (IllegalStateException | SecurityException unavailable) {
            if (clearIntentOnError) clearMonitoringIntent();
            finished(selected, clearIntentOnError ? "系统未能启动领克钥匙监测" : "等待系统允许恢复领克监测");
            if (replacing) app.stopService(new Intent(app, LynkKeyService.class));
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
        app.stopService(new Intent(app, LynkKeyService.class));
    }

    boolean current(Run selected) { return selected != null && selected == run && app.brand == BrandConfig.LYNKCO; }

    void report(Run selected, String message, GalaxyProximity.ScanState scan, GalaxyProximity.Signal reading,
                List<CarProximityEngine.TransitionEntry> control, List<CarProximityEngine.TransitionEntry> broadcast) {
        if (!current(selected)) return;
        if (reading != null && app != null) {
            app.diagnosticProbes.bleRssiRing().recordSample(
                    System.currentTimeMillis(),
                    "LYNK",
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
        if (app.phoneVisible()) app.changed();
    }

    void finished(Run selected, String message) {
        if (selected == null || run != selected) return;
        run = null;
        signal = null;
        scanState = GalaxyProximity.ScanState.STOPPED;
        link.clear();
        status = message;
        GalaxyLiveIsland.cancel(app);
        app.updateWidgetListening();
        app.changed();
    }
}
