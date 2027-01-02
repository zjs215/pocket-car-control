package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.List;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** Owner-confirmed card and vehicle address for single-car monitoring. */
final class GalaxyProximity {
    private static final String CARD = "galaxyProximity.card";
    private static final String SIGNATURE = "galaxyProximity.signature";
    private static final String DEVICE = "galaxyProximity.device";
    private static final String DEVICE_NAME = "galaxyProximity.deviceName";
    private static final String CONFIRMED_ADDRESSES = "galaxyProximity.confirmedAddresses";
    private static final String REVIEWED_RETURN_PEERS = "galaxyProximity.reviewedReturnPeers";
    static final String CAR_AUDIO_ADDRESS = "galaxyProximity.carAudioAddress";
    static final String CAR_AUDIO_NAME = "galaxyProximity.carAudioName";
    private static final String UNLOCK = "galaxyProximity.unlock";
    private static final String LOCK = "galaxyProximity.lock";
    private static final String PREFER_NOTIFICATION = "galaxyProximity.preferNotification";
    private static final String WAKE_OFFICIAL = "galaxyProximity.sharedWakeOfficial";
    private static final String LEGACY_WAKE_OFFICIAL = "galaxyProximity.wakeOfficial";
    static final String WAKE_OFFICIAL_USER_SET = "galaxyProximity.wakeOfficialUserSet";
    private static final String POCKET_UNLOCK = "galaxyProximity.pocketUnlock";
    private static final String MONITORING = "galaxyProximity.monitoring";
    static final String RESUME_ON_ARM = "galaxyProximity.resumeOnArm";
    private static final String NOTICE_DISMISSED = "galaxyProximity.noticeDismissed";
    private static final String NEAR_QUICK_NOTICE = "galaxyProximity.nearQuickNotice";
    private static final long AUTO_CONFIRM_FALLBACK_MS = 30_000L;
    private static long nextSession;

    record Binding(int cardId, String cardSignature, String address) {}

    record PickerMapping(String address, String deviceName, String carAudioAddress, String carAudioName) {
        boolean valid() { return GenericKeyProfile.isValidMac(address); }
        boolean hasCarAudio() { return !carAudioAddress.isEmpty(); }
    }

    record Signal(boolean connected, int dbm, GalaxyProximityPolicy.Band band) {
        String label() {
            String distance = (dbm > -127 && dbm < 0) ? " · " + KeySetupAdvisor.shortMeterHint(dbm) : "";
            return (connected ? "连接态信号" : "广播信号") + " · " + dbm + " dBm" + distance
                    + (band == null ? "" : " · " + band.label);
        }
    }

    enum ScanState {
        STOPPED("未扫描"), STARTING("扫描启动中"), PAUSED("扫描已暂停"), CONNECTED("连接态测距"),
        RECOVERING("扫描恢复中"), LOW_POWER("省电扫描"), BALANCED("平衡扫描"), FAST("快速扫描");

        final String label;

        ScanState(String label) { this.label = label; }
        boolean scanning() { return this == LOW_POWER || this == BALANCED || this == FAST; }
    }

    private final GarageApp app;
    private final SharedPreferences prefs;
    private final Supplier<CarKeyConnections> connections;
    private final CarTransport transport = new BleCarTransport();
    private GalaxyUnlockProfiles unlockProfiles;
    private Binding binding;
    private GalaxyKeyAddresses addresses;
    private GalaxyKeyAddresses reviewedReturnPeers;
    private long nextReturnNoticeCheck;
    private long autoConfirmWaitSince = -1L;
    private KeyAddressObservation nameObservation;
    private Set<String> disconnectedGattBaseline = Set.of();
    private boolean hasDisconnectedGattBaseline;
    private long session;
    private long revision;
    private String status = "";
    private ScanState scanState = ScanState.STOPPED;
    private Signal signal;
    private String matchingProfile = "";
    private Runnable monitoringObserver;
    private Supplier<MultiVehicleKeyStandbyRouter.ActiveKeyBusyState> busyStateSupplier;
    private String monitoringDetails = "";
    private List<CarProximityEngine.TransitionEntry> recentTransitions = List.of();

    GalaxyProximity(GarageApp app, SharedPreferences prefs) {
        this(app, prefs, () -> readKeyConnections(app));
    }

    GalaxyProximity(GarageApp app, SharedPreferences prefs, Supplier<CarKeyConnections> connections) {
        this.app = app;
        this.prefs = prefs;
        this.connections = connections;
        int cardId = prefs.getInt(CARD, -1);
        String signature = prefs.getString(SIGNATURE, "");
        String address = prefs.getString(DEVICE, "");
        if (cardId >= 0 && !signature.isEmpty() && BluetoothAdapter.checkBluetoothAddress(address)) {
            binding = new Binding(cardId, signature, address);
            addresses = new GalaxyKeyAddresses(address, prefs.getString(CONFIRMED_ADDRESSES, ""));
            // Older histories also contain name-only rotations. A single enrolled address has no such ambiguity.
            reviewedReturnPeers = GalaxyKeyAddresses.reviewedForReturn(address, addresses,
                    prefs.getString(REVIEWED_RETURN_PEERS, null));
        }
    }

    static boolean supported() { return Build.VERSION.SDK_INT >= 31; }

    Binding binding() { return binding; }
    String savedKeyLabel() {
        if (binding == null) return "";
        String address = binding.address();
        String name = prefs.getString(DEVICE_NAME, "");
        String base = (name.isEmpty() ? "车机" : name + " ·") + " 尾号 " + address.substring(address.length() - 5);
        String audioAddr = carAudioAddress();
        if (audioAddr.isEmpty()) return base;
        String audioName = carAudioName();
        String audioLabel = audioName.isEmpty() ? ("尾号 " + audioAddr.substring(audioAddr.length() - 5)) : audioName;
        return base + " · 关联车机 " + audioLabel;
    }

    String carAudioAddress() {
        String direct = GenericKeyProfile.normalizeMac(prefs.getString(CAR_AUDIO_ADDRESS, ""));
        if (!direct.isEmpty()) return direct;
        return TopHeaderAndCarAudioPolicy.resolveInheritedForActiveVehicle(prefs, BrandConfig.GALAXY).address();
    }

    String carAudioName() {
        String directAddr = GenericKeyProfile.normalizeMac(prefs.getString(CAR_AUDIO_ADDRESS, ""));
        if (!directAddr.isEmpty()) {
            String raw = prefs.getString(CAR_AUDIO_NAME, "");
            return raw == null ? "" : raw.trim();
        }
        return TopHeaderAndCarAudioPolicy.resolveInheritedForActiveVehicle(prefs, BrandConfig.GALAXY).name();
    }

    static boolean shouldSuppressAutoLock(boolean carAudioConnected) {
        return GenericKeyCarAudioMonitor.suppressesAutoLock(carAudioConnected);
    }

    static GenericKeyProfile.MatchMode defaultPickerMatchMode(String savedName, String savedAddress) {
        String cleanName = savedName == null ? "" : savedName.trim();
        String normAddr = GenericKeyProfile.normalizeMac(savedAddress);
        if (cleanName.isEmpty() && !normAddr.isEmpty()) return GenericKeyProfile.MatchMode.ADDRESS_ONLY;
        return GenericKeyProfile.MatchMode.EXACT_NAME;
    }

    static GenericKeyProfile toPickerProfile(SharedPreferences prefs) {
        if (prefs == null) return GenericKeyProfile.EMPTY;
        String address = GenericKeyProfile.normalizeMac(prefs.getString(DEVICE, ""));
        String name = prefs.getString(DEVICE_NAME, "");
        String confirmed = prefs.getString(CONFIRMED_ADDRESSES, "");
        String audioAddr = GenericKeyProfile.normalizeMac(prefs.getString(CAR_AUDIO_ADDRESS, ""));
        String audioName = prefs.getString(CAR_AUDIO_NAME, "");
        if (audioAddr.isEmpty()) {
            TopHeaderAndCarAudioPolicy.CarAudioBinding inherited =
                    TopHeaderAndCarAudioPolicy.resolveInheritedForActiveVehicle(prefs, BrandConfig.GALAXY);
            audioAddr = inherited.address();
            audioName = inherited.name();
        }
        return new GenericKeyProfile(
                address,
                name,
                defaultPickerMatchMode(name, address),
                "",
                GenericKeyProfile.NO_MANUFACTURER_ID,
                confirmed,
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

    boolean running() { return session != 0; }
    long sessionId() { return session; }
    boolean current(long id) { return id != 0 && session == id; }
    long revision() { return revision; }
    String status() { return status; }
    ScanState scanState() { return scanState; }
    Signal signal() { return signal; }
    String monitoringSummary() {
        String text = status;
        if (!matchingProfile.isEmpty()) text += "\n当前匹配方案 · " + matchingProfile;
        if (!monitoringDetails.isEmpty()) text += "\n" + monitoringDetails;
        return text;
    }
    List<CarProximityEngine.TransitionEntry> recentTransitions() { return recentTransitions; }

    void updateTransitions(long id, List<CarProximityEngine.TransitionEntry> transitions) {
        if (current(id)) recentTransitions = transitions;
    }

    GalaxyUnlockProfiles unlockProfiles() {
        if (unlockProfiles == null) {
            unlockProfiles = new GalaxyUnlockProfiles(prefs, prefs.getInt(POCKET_UNLOCK, 0),
                    prefs.getBoolean(PREFER_NOTIFICATION, false), app::vehiclePluggedIn);
        }
        return unlockProfiles;
    }

    boolean enabled(ControlDirection direction) {
        return binding != null && switch (direction) {
            case UNLOCK -> prefs.getBoolean(UNLOCK, false);
            case LOCK -> prefs.getBoolean(LOCK, false);
            default -> false;
        };
    }

    boolean noticeDismissed() { return prefs.getBoolean(NOTICE_DISMISSED, false); }

    void setNoticeDismissed(boolean value) {
        prefs.edit().putBoolean(NOTICE_DISMISSED, value).apply();
    }

    boolean nearQuickNoticeEnabled() {
        return supported() && binding != null && prefs.getBoolean(NEAR_QUICK_NOTICE, false);
    }

    boolean hasEnabledAction() {
        return enabled(ControlDirection.UNLOCK) || enabled(ControlDirection.LOCK) || nearQuickNoticeEnabled();
    }

    boolean officialWakeEnabled() {
        return resolveOfficialWakeEnabled(prefs, savedDeviceName());
    }

    static boolean resolveOfficialWakeEnabled(SharedPreferences settings, String savedName) {
        if (settings == null) return false;
        if (settings.getBoolean(WAKE_OFFICIAL_USER_SET, false)) {
            return settings.getBoolean(WAKE_OFFICIAL, false);
        }
        if (settings.getBoolean(WAKE_OFFICIAL, false)) {
            return true;
        }
        if (GalaxyKeyPeer.isGenericGeelyAutoName(savedName)) {
            return true;
        }
        return GalaxyUnlockProfiles.sharedOfficialWake(settings, settings, WAKE_OFFICIAL, LEGACY_WAKE_OFFICIAL);
    }

    void setOfficialWakeEnabled(boolean enabled) {
        if (binding == null) return;
        boolean changed = officialWakeEnabled() != enabled || !prefs.getBoolean(WAKE_OFFICIAL_USER_SET, false);
        prefs.edit().putBoolean(WAKE_OFFICIAL, enabled).putBoolean(WAKE_OFFICIAL_USER_SET, true).apply();
        if (changed) recheckMonitoring();
    }

    boolean canUseOfficialNotifications() {
        return unlockProfiles().canUseOfficialNotifications(
                enabled(ControlDirection.UNLOCK), enabled(ControlDirection.LOCK));
    }

    boolean hasUniqueConnectedVehicle(Binding selected) {
        if (!matchesAuthorizedCard(selected)) return false;
        GalaxyKeyPeer peer = findKeyCandidate().peer();
        return peer != null && selected.address().equals(peer.address()) && !conflictsWithBoundName(peer.name());
    }

    String savedDeviceName() { return prefs.getString(DEVICE_NAME, ""); }

    boolean conflictsWithBoundName(String name) { return name != null && GalaxyKeyPeer.namesConflict(savedDeviceName(), name); }

    boolean hasConflictingVehicle(Binding selected, boolean rangingOnOriginalBond) {
        CarKeyConnections.Candidate live = findKeyCandidate();
        return switch (live.state()) {
            case READY -> conflictsWithBoundName(live.peer().name())
                    || !rangingOnOriginalBond && !selected.address().equals(live.peer().address());
            case MULTIPLE_VEHICLES, PERMISSION_REQUIRED, BLUETOOTH_OFF, UNAVAILABLE -> true;
            default -> false;
        };
    }

    boolean canUpdateAddress(Binding previous, GalaxyKeyPeer peer) {
        return matchesCardSignature(previous) && !conflictsWithBoundName(peer.name());
    }

    static boolean isSameVehicleName(String savedName, GalaxyKeyPeer peer) {
        if (peer == null) return false;
        return peer.matchesFullVehicleName(savedName)
                || (peer.lowEnergy()
                        && GalaxyKeyPeer.isGenericGeelyAutoName(savedName)
                        && GalaxyKeyPeer.isGenericGeelyAutoName(peer.name()));
    }

    boolean isSameNamedNewAddress(Binding previous, GalaxyKeyPeer peer) {
        return previous != null && !previous.address().equals(peer.address()) && isSameVehicleName(savedDeviceName(), peer);
    }

    boolean canAutoConfirmConnectedPeer(Binding previous, GalaxyKeyPeer peer) {
        if (previous == null || peer == null || previous.address().equalsIgnoreCase(peer.address())
                || conflictsWithBoundName(peer.name())) {
            return false;
        }
        boolean officialConfirms = app.voiceListenerConnected()
                && app.galaxyKeyNotifications.identifies(peer.address(), System.currentTimeMillis());
        boolean officialReady = app.voiceListenerConnected() && app.galaxyKeyNotifications.ready();
        return (addresses != null && addresses.canRestore(peer, savedDeviceName(), officialConfirms))
                || officialConfirms
                || isSameVehicleName(savedDeviceName(), peer)
                || officialReady;
    }

    boolean isWaitingForAddressConfirmation() {
        return autoConfirmWaitSince >= 0L || nameObservation != null;
    }

    boolean verifiedReturnPeer(Binding selected, long now) {
        if (selected == null || selected != binding) return false;
        if (reviewedReturnPeers.contains(selected.address())) return true;
        boolean officialPeer = app.galaxyKeyNotifications.identifies(selected.address(), System.currentTimeMillis());
        if (!officialPeer && now >= nextReturnNoticeCheck) {
            nextReturnNoticeCheck = now + KeyAddressObservation.RECHECK_MS;
            officialPeer = MiHomeNotificationListener.identifiesCurrentKeyPeer(BrandConfig.GALAXY, selected.address());
        }
        boolean officialReadyUniqueVehicle = app.voiceListenerConnected()
                && app.galaxyKeyNotifications.ready()
                && addresses.contains(selected.address())
                && matchesCardSignature(selected)
                && hasUniqueConnectedVehicle(selected);
        boolean rotatedSameVehicle = addresses.contains(selected.address())
                && GalaxyKeyPeer.hasRotatableGalaxyName(savedDeviceName())
                && matchesCardSignature(selected)
                && hasUniqueConnectedVehicle(selected);
        if (officialPeer || officialReadyUniqueVehicle || rotatedSameVehicle) rememberReturnPeer(selected.address());
        return officialPeer || officialReadyUniqueVehicle || rotatedSameVehicle;
    }

    private void rememberReturnPeer(String address) {
        reviewedReturnPeers = new GalaxyKeyAddresses(address, reviewedReturnPeers.encode());
        prefs.edit().putString(REVIEWED_RETURN_PEERS, reviewedReturnPeers.encode()).apply();
    }

    /** Records the live peer the owner reviewed together with the authorized vehicle card. */
    void invalidateConnectionCache() {
        CarKeyConnections.invalidateCache();
        if (transport instanceof BleCarTransport ble) {
            ble.invalidateConnectionCache();
        }
    }

    String confirmAddress(Binding reviewed, GalaxyKeyPeer reviewedPeer) {
        if (!app.phoneVisible() || !canUpdateAddress(reviewed, reviewedPeer)) return "车辆档案已变化，请重新核对";
        invalidateConnectionCache();
        CarKeyConnections snapshot = connections.get();
        CarKeyConnections.Candidate live = snapshot.candidate(GalaxyKeyPeer.Names.GALAXY);
        if (live.peer() == null) return live.state().detail;
        if (!reviewedPeer.equals(live.peer())) return "车机连接已变化，请重新核对";
        if (!reviewed.address().equals(live.peer().address()) && (snapshot.includes(reviewed.address()) || hasConnectedKey(reviewed.address()))) {
            return "原车机仍在线，请只连接要核对的车辆";
        }
        if (reviewed.address().equals(live.peer().address())) {
            rememberReturnPeer(live.peer().address());
            return "当前连接与已绑定的车机地址一致";
        }
        activateAddress(live.peer(), true);
        recheckMonitoring();
        return "已更新同车地址，继续使用原有自动动作和方案";
    }

    record AddressCheck(String detail, GalaxyKeyAcl.GattState boundLink, String candidateForBondCheck,
                        boolean checkingName, boolean waitingForOfficial) {
        AddressCheck(String detail) { this(detail, GalaxyKeyAcl.GattState.UNKNOWN); }
        AddressCheck(String detail, GalaxyKeyAcl.GattState boundLink) { this(detail, boundLink, "", false, false); }
        AddressCheck(String detail, GalaxyKeyAcl.GattState boundLink, String candidateForBondCheck, boolean checkingName) {
            this(detail, boundLink, candidateForBondCheck, checkingName, false);
        }
    }

    void clearAddressObservation() { nameObservation = null; }

    AddressCheck checkConnectedAddress(Binding selected, long now, boolean preferNotification) {
        return checkConnectedAddress(selected, now, preferNotification, "");
    }

    record AddressDecision(AddressCheck check, GalaxyKeyPeer activatedPeer, boolean independentlyReviewed,
                           KeyAddressObservation nextObservation, long nextWaitSince) {}

    static Set<String> snapshotLeAddresses(CarKeyConnections snapshot) {
        if (snapshot == null || snapshot.peers() == null || snapshot.peers().isEmpty()) return Set.of();
        Set<String> out = new LinkedHashSet<>();
        for (GalaxyKeyPeer peer : snapshot.peers()) {
            if (peer != null && peer.lowEnergy() && GalaxyKeyAddresses.isValidAddress(peer.address())) {
                out.add(peer.address());
            }
        }
        return Set.copyOf(out);
    }

    static GalaxyKeyPeer uniqueNewLePeerFromBaseline(CarKeyConnections snapshot, Set<String> baseline,
                                                     String excludedSelectedAddress) {
        if (snapshot == null || snapshot.state() != CarKeyConnections.State.READY || snapshot.peers() == null) {
            return null;
        }
        GalaxyKeyPeer unique = null;
        Set<String> seen = new LinkedHashSet<>();
        for (GalaxyKeyPeer peer : snapshot.peers()) {
            if (peer == null || !peer.lowEnergy() || !GalaxyKeyAddresses.isValidAddress(peer.address())) continue;
            if (excludedSelectedAddress != null && excludedSelectedAddress.equalsIgnoreCase(peer.address())) continue;
            if (baseline != null && baseline.contains(peer.address())) continue;
            if (seen.add(peer.address())) {
                if (unique != null) return null;
                unique = peer;
            }
        }
        return unique;
    }

    private boolean updateGattBaselineAndCheckDelta(Binding selected, CarKeyConnections snapshot,
                                                    String savedName, boolean officialReady) {
        if (selected == null || snapshot == null) return false;
        if (snapshot.state() != CarKeyConnections.State.READY
                && snapshot.state() != CarKeyConnections.State.NO_GATT_CONNECTION) {
            return false;
        }
        boolean selectedOnline = snapshot.includes(selected.address()) || hasConnectedKey(selected.address());
        if (selectedOnline) {
            disconnectedGattBaseline = Set.of();
            hasDisconnectedGattBaseline = false;
            return false;
        }
        CarKeyConnections.Candidate live = snapshot.candidate(GalaxyKeyPeer.Names.GALAXY);
        if (live.state() == CarKeyConnections.State.MULTIPLE_VEHICLES) {
            return false;
        }
        if (snapshot.state() == CarKeyConnections.State.NO_GATT_CONNECTION
                || (live.peer() == null && !officialReady)) {
            disconnectedGattBaseline = snapshotLeAddresses(snapshot);
            hasDisconnectedGattBaseline = true;
            return false;
        }
        if (!hasDisconnectedGattBaseline) return false;
        if (live.peer() != null) {
            return !disconnectedGattBaseline.contains(live.peer().address())
                    && GalaxyKeyPeer.isGenericGeelyAutoName(live.peer().name())
                    && (savedName == null || savedName.isBlank() || GalaxyKeyPeer.isGenericGeelyAutoName(savedName));
        }
        GalaxyKeyPeer uniqueNewLe = uniqueNewLePeerFromBaseline(snapshot, disconnectedGattBaseline, selected.address());
        return officialReady && uniqueNewLe != null && !GalaxyKeyPeer.namesConflict(savedName, uniqueNewLe.name());
    }

    /** A foreground review or an eligible monitoring tick can check actual system connections. */
    AddressCheck checkConnectedAddress(Binding selected, long now, boolean preferNotification,
                                       String advertisedNamedAddress) {
        KeyAddressObservation previousName = nameObservation;
        long previousWaitSince = autoConfirmWaitSince;
        clearAddressObservation();
        boolean authorizedCard = matchesAuthorizedCard(selected);
        CarKeyConnections snapshot = authorizedCard ? connections.get() : null;
        boolean officialReady = app.voiceListenerConnected() && app.galaxyKeyNotifications.ready();
        String savedName = savedDeviceName();
        boolean gattDeltaNewPeer = updateGattBaselineAndCheckDelta(selected, snapshot, savedName, officialReady);
        Set<String> baselineSnapshot = hasDisconnectedGattBaseline ? disconnectedGattBaseline : null;
        long wallNow = System.currentTimeMillis();
        AddressDecision decision = evaluateConnectedAddress(
                selected,
                authorizedCard,
                authorizedCard ? cardSignatureState(selected) : SignatureState.CHANGED,
                snapshot,
                addresses,
                savedName,
                now,
                advertisedNamedAddress == null ? "" : advertisedNamedAddress,
                addr -> app.voiceListenerConnected() && app.galaxyKeyNotifications.identifies(addr, wallNow),
                officialReady,
                app.phoneVisible(),
                () -> hasSystemBond(selected.address()),
                this::hasConnectedKey,
                previousName,
                previousWaitSince,
                gattDeltaNewPeer,
                baselineSnapshot);
        nameObservation = decision.nextObservation();
        autoConfirmWaitSince = decision.nextWaitSince();
        if (decision.activatedPeer() != null) {
            activateAddress(decision.activatedPeer(), decision.independentlyReviewed());
        }
        return decision.check();
    }

    static AddressDecision evaluateConnectedAddress(
            Binding selected,
            boolean authorizedCard,
            SignatureState cardSignature,
            CarKeyConnections snapshot,
            GalaxyKeyAddresses confirmedAddresses,
            String savedName,
            long now,
            String advertisedNamedAddress,
            java.util.function.Predicate<String> officialConfirmsAddress,
            boolean officialKeyReady,
            boolean phoneVisible,
            java.util.function.BooleanSupplier hasSystemBondOnSelected,
            java.util.function.Predicate<String> hasConnectedKey,
            KeyAddressObservation previousName,
            long previousWaitSince) {
        return evaluateConnectedAddress(
                selected, authorizedCard, cardSignature, snapshot, confirmedAddresses,
                savedName, now, advertisedNamedAddress, officialConfirmsAddress, officialKeyReady,
                phoneVisible, hasSystemBondOnSelected, hasConnectedKey, previousName, previousWaitSince,
                false, null);
    }

    static AddressDecision evaluateConnectedAddress(
            Binding selected,
            boolean authorizedCard,
            SignatureState cardSignature,
            CarKeyConnections snapshot,
            GalaxyKeyAddresses confirmedAddresses,
            String savedName,
            long now,
            String advertisedNamedAddress,
            java.util.function.Predicate<String> officialConfirmsAddress,
            boolean officialKeyReady,
            boolean phoneVisible,
            java.util.function.BooleanSupplier hasSystemBondOnSelected,
            java.util.function.Predicate<String> hasConnectedKey,
            KeyAddressObservation previousName,
            long previousWaitSince,
            boolean gattDeltaNewAutoPeer,
            Set<String> disconnectedGattBaseline) {
        if (!authorizedCard || selected == null) {
            return new AddressDecision(new AddressCheck("车辆授权已变化，请重新核对绑定"), null, false, null, -1L);
        }
        if (snapshot.state() != CarKeyConnections.State.READY
                && snapshot.state() != CarKeyConnections.State.NO_GATT_CONNECTION) {
            return new AddressDecision(new AddressCheck(snapshot.state().detail), null, false, null, -1L);
        }
        CarKeyConnections.Candidate live = snapshot.candidate(GalaxyKeyPeer.Names.GALAXY);
        if (live.state() == CarKeyConnections.State.MULTIPLE_VEHICLES) {
            return new AddressDecision(new AddressCheck("检测到多个车机连接，等待唯一的本车连接"), null, false, null, -1L);
        }
        GalaxyKeyPeer peer = live.peer();
        boolean selectedInSnapshot = snapshot.includes(selected.address());
        if (selectedInSnapshot || peer == null && hasConnectedKey.test(selected.address())) {
            if (peer != null && (!selected.address().equalsIgnoreCase(peer.address())
                    || GalaxyKeyPeer.namesConflict(savedName, peer.name()))) {
                return new AddressDecision(new AddressCheck("连接信息与档案不符，请核对车辆"), null, false, null, -1L);
            }
            return new AddressDecision(new AddressCheck("绑定地址在线", GalaxyKeyAcl.GattState.PRESENT), null, false, null, -1L);
        }
        String advertised = advertisedNamedAddress == null ? "" : advertisedNamedAddress;
        peer = resolveConnectedAdvertisedPeer(snapshot, peer, selected.address(), savedName,
                advertised, hasConnectedKey);
        if (peer == null && officialKeyReady && disconnectedGattBaseline != null) {
            GalaxyKeyPeer deltaLe = uniqueNewLePeerFromBaseline(snapshot, disconnectedGattBaseline, selected.address());
            if (deltaLe != null && !GalaxyKeyPeer.namesConflict(savedName, deltaLe.name())) {
                String fallbackName = !deltaLe.name().isEmpty() ? deltaLe.name()
                        : (savedName == null ? "" : savedName.trim());
                peer = new GalaxyKeyPeer(deltaLe.address(), fallbackName, true);
            }
        }
        if (peer == null) {
            String waitDetail = snapshot.state() == CarKeyConnections.State.NO_GATT_CONNECTION
                    ? "等待绑定车机重新连接" : "等待绑定车机连接";
            return new AddressDecision(
                    new AddressCheck(waitDetail, GalaxyKeyAcl.GattState.ABSENT, "", false, true),
                    null, false, null, -1L);
        }
        if (GalaxyKeyPeer.namesConflict(savedName, peer.name())) {
            return new AddressDecision(
                    new AddressCheck("检测到不同车机，等待已绑定车辆", GalaxyKeyAcl.GattState.ABSENT),
                    null, false, null, -1L);
        }
        boolean officialConfirms = officialConfirmsAddress.test(peer.address());
        boolean matchesVehicleBeacon = !advertised.isEmpty() && peer.address().equalsIgnoreCase(advertised);
        boolean knownAddress = confirmedAddresses != null
                && confirmedAddresses.canRestore(peer, savedName, officialConfirms);
        boolean sameName = peer.matchesFullVehicleName(savedName);
        boolean compatibleGenericAuto = GalaxyKeyPeer.isGenericGeelyAutoName(peer.name())
                && (savedName == null || savedName.isBlank() || GalaxyKeyPeer.isGenericGeelyAutoName(savedName));
        boolean verifiedGenericAutoRotation = compatibleGenericAuto
                && !hasSystemBondOnSelected.getAsBoolean()
                && (matchesVehicleBeacon || gattDeltaNewAutoPeer);
        boolean canAutoRestore = knownAddress || officialConfirms || sameName || officialKeyReady
                || verifiedGenericAutoRotation;
        if (!canAutoRestore) {
            if (!matchesVehicleBeacon) {
                long waitSince = (previousWaitSince < 0L || now < previousWaitSince) ? now : previousWaitSince;
                boolean fallbackPrompt = phoneVisible && now - waitSince >= AUTO_CONFIRM_FALLBACK_MS;
                String detail = fallbackPrompt
                        ? "检测到车机地址更新，信号确认较慢，可在「自动车锁方案」中核对车机"
                        : "检测到车机地址更新，正在自动确认信号";
                return new AddressDecision(
                        new AddressCheck(detail, GalaxyKeyAcl.GattState.ABSENT, "", true, true),
                        null, false, null, waitSince);
            }
            if (hasSystemBondOnSelected.getAsBoolean()) {
                return new AddressDecision(
                        new AddressCheck("发现唯一吉利车机，正在核对原配对连接",
                                GalaxyKeyAcl.GattState.ABSENT, peer.address(), false),
                        null, false, null, -1L);
            }
            return new AddressDecision(
                    new AddressCheck("发现新连接「" + peer.label() + "」，请在「自动车锁方案」中核对车机",
                            GalaxyKeyAcl.GattState.ABSENT),
                    null, false, null, -1L);
        }
        if (cardSignature == SignatureState.LOADING) {
            return new AddressDecision(
                    new AddressCheck("等待官方卡片同步车况后再确认车机地址",
                            GalaxyKeyAcl.GattState.ABSENT, "", true, false),
                    null, false, previousName, -1L);
        }
        if (cardSignature != SignatureState.MATCHED) {
            return new AddressDecision(new AddressCheck("车辆卡片已变化，请重新核对绑定"), null, false, null, -1L);
        }
        if (hasConnectedKey.test(selected.address())) {
            return new AddressDecision(new AddressCheck("原车机仍在线，等待唯一的本车连接"), null, false, null, -1L);
        }
        if (!knownAddress && !officialConfirms) {
            KeyAddressObservation sampled = KeyAddressObservation.sample(previousName, peer.address(), now);
            if (!sampled.stable(now)) {
                String recheckDetail = sameName ? "正在复核同名车机的连接"
                        : officialKeyReady ? "正在结合官方钥匙复核车机连接"
                        : "正在复核同车新蓝牙地址连接";
                return new AddressDecision(
                        new AddressCheck(recheckDetail, GalaxyKeyAcl.GattState.ABSENT, "", true),
                        null, false, sampled, -1L);
            }
        }
        String updatedDetail = (knownAddress || officialConfirms) ? "已切换到核实的同车地址"
                : sameName ? "已按同名车机更新地址"
                : officialKeyReady ? "已结合官方钥匙就绪更新车机地址"
                : "已按同车蓝牙连接更新地址";
        return new AddressDecision(
                new AddressCheck(updatedDetail, GalaxyKeyAcl.GattState.PRESENT),
                peer,
                officialConfirms || officialKeyReady || verifiedGenericAutoRotation,
                null,
                -1L);
    }

    static GalaxyKeyPeer resolveConnectedAdvertisedPeer(CarKeyConnections snapshot, GalaxyKeyPeer recognized,
                                                      String selectedAddress, String savedName,
                                                      String advertisedNamedAddress,
                                                      java.util.function.Predicate<String> hasConnectedKey) {
        if (!GalaxyKeyAddresses.isValidAddress(advertisedNamedAddress)
                || selectedAddress.equalsIgnoreCase(advertisedNamedAddress)) {
            return recognized;
        }
        if (!GalaxyKeyPeer.hasRotatableGalaxyName(savedName)) return recognized;
        String promotedName = savedName.trim();
        if (recognized != null) {
            if (!recognized.address().equalsIgnoreCase(advertisedNamedAddress)
                    || recognized.matchesFullVehicleName(promotedName)
                    || GalaxyKeyPeer.namesConflict(promotedName, recognized.name())) {
                return recognized;
            }
            if (GalaxyKeyPeer.isGenericGeelyAutoName(promotedName)
                    && GalaxyKeyPeer.isGenericGeelyAutoName(recognized.name())) {
                return recognized;
            }
            return new GalaxyKeyPeer(recognized.address(), promotedName, true);
        }
        if ((snapshot == null || !snapshot.includes(advertisedNamedAddress))
                && !hasConnectedKey.test(advertisedNamedAddress)) {
            return null;
        }
        return new GalaxyKeyPeer(advertisedNamedAddress, promotedName, true);
    }

    @SuppressLint("MissingPermission")
    boolean hasSystemBond(String address) {
        // Android 16 exposes a protected, peer-specific encryption change event for verifying the original bond.
        if (Build.VERSION.SDK_INT < 36) return false;
        BluetoothManager manager = app.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null) return false;
        try {
            return adapter.getRemoteDevice(address).getBondState() == BluetoothDevice.BOND_BONDED;
        } catch (SecurityException | IllegalStateException | IllegalArgumentException unavailable) {
            return false;
        }
    }

    private void activateAddress(GalaxyKeyPeer peer, boolean independentlyReviewed) {
        clearAddressObservation();
        autoConfirmWaitSince = -1L;
        disconnectedGattBaseline = Set.of();
        hasDisconnectedGattBaseline = false;
        nextReturnNoticeCheck = 0L;
        signal = null;
        addresses = new GalaxyKeyAddresses(peer.address(), addresses.encode());
        boolean sameVehicleVerified = independentlyReviewed
                || peer.matchesFullVehicleName(savedDeviceName()) && !conflictsWithBoundName(peer.name())
                && matchesCardSignature(binding);
        if (sameVehicleVerified) reviewedReturnPeers = new GalaxyKeyAddresses(peer.address(), reviewedReturnPeers.encode());
        binding = new Binding(binding.cardId(), binding.cardSignature(), peer.address());
        SharedPreferences.Editor edit = prefs.edit().putString(DEVICE, peer.address())
                .putString(CONFIRMED_ADDRESSES, addresses.encode()).putString(REVIEWED_RETURN_PEERS, reviewedReturnPeers.encode());
        if (peer.hasVehicleSuffix() || savedDeviceName().isEmpty()) edit.putString(DEVICE_NAME, peer.name());
        edit.apply();
        revision++;
        app.note("银河车机地址已更新", "已切换同车地址，重新开始测距", false);
    }

    void setEnabled(ControlDirection direction, boolean value) {
        if (binding == null || (direction != ControlDirection.LOCK && direction != ControlDirection.UNLOCK)
                || enabled(direction) == value) return;
        prefs.edit().putBoolean(direction == ControlDirection.LOCK ? LOCK : UNLOCK, value).apply();
        revision++;
        if (!hasEnabledAction()) stop();
        else recheckMonitoring();
        app.changed();
    }

    void setNearQuickNoticeEnabled(boolean value) {
        if (binding == null || prefs.getBoolean(NEAR_QUICK_NOTICE, false) == value) return;
        prefs.edit().putBoolean(NEAR_QUICK_NOTICE, value).apply();
        if (!value) GalaxyLiveIsland.cancel(app);
        revision++;
        if (!hasEnabledAction()) stop();
        else recheckMonitoring();
        app.changed();
    }

    void setMonitoringObserver(Runnable observer) { monitoringObserver = observer; }

    void setBusyStateSupplier(Supplier<MultiVehicleKeyStandbyRouter.ActiveKeyBusyState> supplier) {
        this.busyStateSupplier = supplier;
    }

    MultiVehicleKeyStandbyRouter.ActiveKeyBusyState activeBusyState() {
        Supplier<MultiVehicleKeyStandbyRouter.ActiveKeyBusyState> s = busyStateSupplier;
        if (!running() || s == null) return null;
        return s.get();
    }

    void recheckMonitoring() {
        if (running() && monitoringObserver != null) monitoringObserver.run();
    }

    void onOtherLockAction() { revision++; }

    String bind(GalaxyKeyPeer reviewedPeer, int reviewedCardId, String reviewedSignature) {
        if (!app.phoneVisible() || app.brand != BrandConfig.GALAXY || !app.isArmed()) {
            return "请在手机确认目标车辆并开启允许车控";
        }
        GalaxyWidgets.Card card = app.widgets.primary();
        String signature = app.widgets.galaxyKeyCardSignature();
        if (card == null || signature.isEmpty()) return "请刷新能显示车辆图的银河官方卡片";
        if (card.id != reviewedCardId || !signature.equals(reviewedSignature)) return "车辆卡片已变化，请重新核对绑定";
        invalidateConnectionCache();
        CarKeyConnections.Candidate candidate = findKeyCandidate();
        if (candidate.peer() == null) return candidate.state().detail;
        String address = candidate.peer().address();
        if (!reviewedPeer.equals(candidate.peer())) return "车机连接已变化，请重新核对绑定";
        stop();
        clearAddressObservation();
        autoConfirmWaitSince = -1L;
        binding = new Binding(card.id, signature, address);
        nextReturnNoticeCheck = 0L;
        addresses = new GalaxyKeyAddresses(address, "");
        reviewedReturnPeers = addresses;
        status = "";
        boolean defaultWake = GalaxyKeyPeer.isGenericGeelyAutoName(candidate.peer().name());
        prefs.edit().putInt(CARD, card.id).putString(SIGNATURE, signature).putString(DEVICE, address)
                .putString(DEVICE_NAME, candidate.peer().name()).putString(CONFIRMED_ADDRESSES, addresses.encode())
                .putString(REVIEWED_RETURN_PEERS, reviewedReturnPeers.encode())
                .putBoolean(UNLOCK, false).putBoolean(LOCK, false).putBoolean(WAKE_OFFICIAL, defaultWake)
                .remove(WAKE_OFFICIAL_USER_SET)
                .putBoolean(NEAR_QUICK_NOTICE, false).remove(NOTICE_DISMISSED)
                .remove(POCKET_UNLOCK).apply();
        unlockProfiles().clearPocketUnlock();
        revision++;
        app.note("银河钥匙档案已保存", "已关联官方卡片与用户核对的车机蓝牙地址", false);
        return "钥匙档案已保存，选择要启用的自动动作";
    }

    String bindFromPicker(GenericKeyProfile draft, int reviewedCardId, String reviewedSignature, boolean keepSettings) {
        if (!app.phoneVisible() || app.brand != BrandConfig.GALAXY || !app.isArmed()) {
            return "请在手机确认目标车辆并开启允许车控";
        }
        PickerMapping mapped = mapFromPickerProfile(draft);
        if (!mapped.valid()) {
            return "银河专有测距引擎需要有效的蓝牙 MAC 地址，请先点选扫描到的设备或手动填写 MAC";
        }
        GalaxyWidgets.Card card = app.widgets.primary();
        String signature = app.widgets.galaxyKeyCardSignature();
        if (card == null || signature.isEmpty()) return "请刷新能显示车辆图的银河官方卡片";
        if (card.id != reviewedCardId || !signature.equals(reviewedSignature)) return "车辆卡片已变化，请重新核对绑定";
        boolean sameUniqueNamedVehicle = !mapped.deviceName().isEmpty()
                && KeySetupAdvisor.hasUniqueVehicleKeyIdentity(BrandConfig.GALAXY, mapped.deviceName())
                && mapped.deviceName().equalsIgnoreCase(savedDeviceName());
        boolean sameVehicle = keepSettings && binding != null
                && binding.cardId() == card.id
                && (binding.address().equalsIgnoreCase(mapped.address()) || sameUniqueNamedVehicle)
                && !conflictsWithBoundName(mapped.deviceName());
        stop();
        clearAddressObservation();
        autoConfirmWaitSince = -1L;
        binding = new Binding(card.id, signature, mapped.address());
        nextReturnNoticeCheck = 0L;
        String pickerConfirmed = (draft != null
                && draft.matchMode() != GenericKeyProfile.MatchMode.ADDRESS_ONLY
                && KeySetupAdvisor.hasUniqueVehicleKeyIdentity(BrandConfig.GALAXY, mapped.deviceName()))
                ? draft.confirmedAddresses() : "";
        String prevConfirmed = sameVehicle && addresses != null ? addresses.encode() : "";
        String combinedConfirmed = pickerConfirmed.isEmpty() ? prevConfirmed
                : (prevConfirmed.isEmpty() ? pickerConfirmed : pickerConfirmed + "," + prevConfirmed);
        addresses = new GalaxyKeyAddresses(mapped.address(), combinedConfirmed);
        reviewedReturnPeers = new GalaxyKeyAddresses(mapped.address(),
                sameVehicle && reviewedReturnPeers != null ? reviewedReturnPeers.encode() : "");
        status = "";
        SharedPreferences.Editor editor = prefs.edit()
                .putInt(CARD, card.id)
                .putString(SIGNATURE, signature)
                .putString(DEVICE, mapped.address())
                .putString(DEVICE_NAME, mapped.deviceName())
                .putString(CONFIRMED_ADDRESSES, addresses.encode())
                .putString(REVIEWED_RETURN_PEERS, reviewedReturnPeers.encode())
                .putString(CAR_AUDIO_ADDRESS, mapped.carAudioAddress())
                .putString(CAR_AUDIO_NAME, mapped.carAudioName());
        if (!sameVehicle) {
            boolean defaultWake = GalaxyKeyPeer.isGenericGeelyAutoName(mapped.deviceName());
            editor.putBoolean(UNLOCK, false).putBoolean(LOCK, false).putBoolean(WAKE_OFFICIAL, defaultWake)
                    .remove(WAKE_OFFICIAL_USER_SET)
                    .putBoolean(NEAR_QUICK_NOTICE, false).remove(NOTICE_DISMISSED)
                    .remove(POCKET_UNLOCK);
        }
        editor.apply();
        TopHeaderAndCarAudioPolicy.syncFromBrandKeySave(
                prefs, app.activeVehicleId(), BrandConfig.GALAXY, mapped.carAudioAddress(), mapped.carAudioName());
        if (!sameVehicle) unlockProfiles().clearPocketUnlock();
        revision++;
        app.note("银河钥匙档案已保存",
                sameVehicle ? "已更新钥匙规则或关联车机蓝牙，保留原有自动动作" : "已关联官方卡片与无感钥匙",
                false);
        app.changed();
        return sameVehicle ? "已保存银河钥匙配置，保留原有开关" : "钥匙档案已保存，选择要启用的自动动作";
    }

    boolean sameBoundPeerAndCard(Binding candidate) {
        return candidate != null && binding != null
                && candidate.cardId() == binding.cardId()
                && candidate.address().equalsIgnoreCase(binding.address());
    }

    boolean matchesAuthorizedCard(Binding selected) {
        if (!sameBoundPeerAndCard(selected) || app.brand != BrandConfig.GALAXY || !app.isArmed()
                || app.widgets == null) return false;
        GalaxyWidgets.Card card = app.widgets.primary();
        return card != null && card.id == selected.cardId();
    }

    enum SignatureState { MATCHED, LOADING, CHANGED }

    boolean matchesCardSignature(Binding selected) {
        return cardSignatureState(selected) == SignatureState.MATCHED;
    }

    SignatureState cardSignatureState(Binding selected) {
        return cardSignatureState(selected, app.widgets == null ? null : app.widgets.providerIdentity());
    }

    SignatureState cardSignatureState(Binding selected, String providerIdentity) {
        if (!matchesAuthorizedCard(selected)) return SignatureState.CHANGED;
        if (providerIdentity == null) return SignatureState.LOADING;
        String saved = binding != null ? binding.cardSignature() : selected.cardSignature();
        String live = app.widgets.galaxyKeyCardSignature(providerIdentity);
        if (live.isEmpty()) return SignatureState.LOADING;
        GalaxyWidgets.KeySignatureMatch match = app.widgets.evaluatePrimaryKeySignature(saved, live);
        if (match == GalaxyWidgets.KeySignatureMatch.EXACT) {
            clearStaleSignatureWarning();
            return SignatureState.MATCHED;
        }
        if (match != GalaxyWidgets.KeySignatureMatch.MIGRATABLE
                && GalaxyWidgets.canAutoMigrateSingleGarageCarArtwork(
                        saved,
                        live,
                        GalaxyWidgets.canAutoHealSingleVehicleCarImageSignature(app),
                        app.widgets.hasRecognizedKeyLockControl())) {
            match = GalaxyWidgets.KeySignatureMatch.MIGRATABLE;
        }
        if (match == GalaxyWidgets.KeySignatureMatch.MIGRATABLE) {
            if (!GalaxyWidgets.sameSignatureVersion(saved, live) && app.widgets.isLoadingPrimaryCard()) {
                return SignatureState.LOADING;
            }
            migrateCardSignature(live);
            return SignatureState.MATCHED;
        }
        if (GalaxyWidgets.hasDistinctVehicleImageSignatureTokens(saved, live)
                && GalaxyWidgets.canAutoHealSingleVehicleCarImageSignature(app)
                && app.widgets.isAnyControlOrPrimaryCardLoading()) {
            return SignatureState.LOADING;
        }
        if (!GalaxyWidgets.sameSignatureVersion(saved, live) && app.widgets.isAnyControlOrPrimaryCardLoading()) {
            return SignatureState.LOADING;
        }
        return SignatureState.CHANGED;
    }

    private void migrateCardSignature(String newSignature) {
        if (binding == null || newSignature == null || newSignature.isEmpty()
                || newSignature.equals(binding.cardSignature())) {
            clearStaleSignatureWarning();
            return;
        }
        boolean versionChanged = !GalaxyWidgets.sameSignatureVersion(binding.cardSignature(), newSignature);
        binding = new Binding(binding.cardId(), newSignature, binding.address());
        prefs.edit().putString(SIGNATURE, newSignature).apply();
        clearStaleSignatureWarning();
        if (versionChanged) {
            app.note("银河钥匙签名已自动同步", "检测到官方 App 版本更新，核对同车与车锁正常后已无感更新绑定", false);
        }
    }

    private void clearStaleSignatureWarning() {
        if ("车辆图或官方 App 版本已变化，请重新核对绑定".equals(status)
                || "请核对当前银河卡片、允许车控与车辆绑定".equals(status)) {
            status = "";
        }
    }

    boolean wantsMonitoring() {
        return supported() && binding != null && prefs.getBoolean(MONITORING, false)
                && hasEnabledAction() && matchesAuthorizedCard(binding)
                && GalaxyKeyScan.missingPermissions(app).length == 0;
    }

    String start(Activity activity) {
        if (!supported()) return "后台无感钥匙监测需要 Android 12 或更新版本";
        if (running()) return "监测已启动";
        if (!hasEnabledAction()) return "请先开启自动动作或近距离车锁通知";
        if (!matchesCardSignature(binding)) return "请核对当前银河卡片、允许车控与车辆绑定";
        if (GalaxyKeyScan.missingPermissions(activity).length != 0) return "请先授予附近设备权限";
        if (app != null) app.clearStandbySessionPause();
        session = ++nextSession;
        prefs.edit().putBoolean(MONITORING, true).remove(RESUME_ON_ARM).apply();
        try {
            activity.startForegroundService(new Intent(activity, GalaxyProximityService.class)
                    .putExtra(GalaxyProximityService.SESSION, session));
            status = "正在启动监测";
            scanState = ScanState.STARTING;
            app.galaxyProximityChanged();
            return status;
        } catch (RuntimeException unavailable) {
            prefs.edit().putBoolean(MONITORING, false).apply();
            ended(session, "系统未能启动银河蓝牙监测");
            return status;
        }
    }

    boolean resumeMonitoring() {
        if (running() || !wantsMonitoring()) return false;
        if (cardSignatureState(binding) == SignatureState.CHANGED) return false;
        session = ++nextSession;
        try {
            app.startForegroundService(new Intent(app, GalaxyProximityService.class)
                    .putExtra(GalaxyProximityService.SESSION, session));
            status = "正在自动恢复监测";
            scanState = ScanState.STARTING;
            app.galaxyProximityChanged();
            return true;
        } catch (RuntimeException unavailable) {
            ended(session, "等待系统允许恢复银河蓝牙监测");
            return false;
        }
    }

    long restoreStickySession() {
        if (running()) return session;
        if (!wantsMonitoring() || cardSignatureState(binding) == SignatureState.CHANGED) return 0L;
        session = ++nextSession;
        status = "正在恢复监测";
        scanState = ScanState.STARTING;
        app.galaxyProximityChanged();
        return session;
    }

    void stopBySafety(long id, String reason) {
        if (current(id)) prefs.edit().putBoolean(MONITORING, false).remove(RESUME_ON_ARM).apply();
        ended(id, reason);
    }

    void stop() {
        prefs.edit().putBoolean(MONITORING, false).remove(RESUME_ON_ARM).apply();
        if (!running()) return;
        ended(session, "监测已暂停");
        app.stopService(new Intent(app, GalaxyProximityService.class));
    }

    void suspend() {
        pauseForDisarm(false);
    }

    void suspendPreservingIntent() {
        if (running()) {
            ended(session, "座驾已切换，监测已挂起");
            app.stopService(new Intent(app, GalaxyProximityService.class));
        }
        clearAddressObservation();
        autoConfirmWaitSince = -1L;
        GalaxyLiveIsland.cancel(app);
        new GalaxyWashMode(prefs).clear();
    }

    void pauseForDisarm(boolean preserveResumeOnArm) {
        boolean wasRunning = running();
        if (wasRunning) {
            ended(session, "车控授权已关闭，监测已暂停");
            app.stopService(new Intent(app, GalaxyProximityService.class));
        }
        clearAddressObservation();
        autoConfirmWaitSince = -1L;
        GalaxyLiveIsland.cancel(app);
        pauseSavedMonitoringForDisarm(prefs, preserveResumeOnArm, wasRunning);
    }

    boolean restoreDeferredMonitoringOnArm() {
        if (!prefs.getBoolean(RESUME_ON_ARM, false)) return false;
        prefs.edit().remove(RESUME_ON_ARM).apply();
        if (!supported() || binding == null || !hasEnabledAction()
                || !matchesAuthorizedCard(binding)
                || cardSignatureState(binding) == SignatureState.CHANGED) {
            return false;
        }
        prefs.edit().putBoolean(MONITORING, true).apply();
        return true;
    }

    static void suspendSavedMonitoring(SharedPreferences prefs) {
        pauseSavedMonitoringForDisarm(prefs, false, false);
    }

    static void pauseSavedMonitoringForDisarm(
            SharedPreferences prefs, boolean preserveResumeOnArm, boolean wasRunning) {
        new GalaxyWashMode(prefs).clear();
        boolean wasMonitoring = wasRunning
                || prefs.getBoolean(MONITORING, false)
                || prefs.getBoolean(RESUME_ON_ARM, false);
        SharedPreferences.Editor editor = prefs.edit();
        if (prefs.contains(MONITORING)) {
            editor.putBoolean(MONITORING, false);
        }
        if (preserveResumeOnArm && wasMonitoring) {
            editor.putBoolean(RESUME_ON_ARM, true);
        } else {
            editor.remove(RESUME_ON_ARM);
        }
        editor.apply();
    }

    void revoke() {
        stop();
        clearAddressObservation();
        autoConfirmWaitSince = -1L;
        if (binding == null) {
            revokeSavedBinding(prefs, unlockProfiles);
            return;
        }
        binding = null;
        addresses = null;
        reviewedReturnPeers = null;
        revision++;
        revokeSavedBinding(prefs, unlockProfiles);
    }

    static void revokeSavedBinding(SharedPreferences prefs) {
        revokeSavedBinding(prefs, null);
    }

    private static void revokeSavedBinding(SharedPreferences prefs, GalaxyUnlockProfiles profiles) {
        if (!prefs.contains(CARD) && !prefs.contains(MONITORING)) return;
        new GalaxyWashMode(prefs).clear();
        prefs.edit().remove(CARD).remove(SIGNATURE).remove(DEVICE).remove(DEVICE_NAME).remove(CONFIRMED_ADDRESSES).remove(REVIEWED_RETURN_PEERS)
                .remove(CAR_AUDIO_ADDRESS).remove(CAR_AUDIO_NAME)
                .remove(UNLOCK).remove(LOCK).remove(WAKE_OFFICIAL).remove(LEGACY_WAKE_OFFICIAL).remove(WAKE_OFFICIAL_USER_SET)
                .remove(NEAR_QUICK_NOTICE).remove(NOTICE_DISMISSED)
                .remove(GalaxyUnlockProfiles.LEGACY_DEFAULT_WAKE).remove(POCKET_UNLOCK).remove(MONITORING).remove(RESUME_ON_ARM).apply();
        (profiles == null ? new GalaxyUnlockProfiles(prefs) : profiles).clearPocketUnlock();
    }

    void ended(long id, String reason) {
        if (!current(id)) return;
        session = 0;
        status = reason;
        scanState = ScanState.STOPPED;
        signal = null;
        clearAddressObservation();
        autoConfirmWaitSince = -1L;
        matchingProfile = "";
        monitoringDetails = "";
        app.galaxyProximityChanged();
    }

    void showStatus(long id, String value, String details, ScanState scan, String profile, Signal sample) {
        if (current(id) && sample != null && app != null) {
            app.diagnosticProbes.bleRssiRing().recordSample(
                    System.currentTimeMillis(),
                    "GALAXY",
                    scan == null ? "" : scan.label,
                    sample.connected(),
                    sample.dbm(),
                    sample.band() == null ? "" : sample.band().label);
        }
        Signal visibleSignal = scan.scanning() ? sample : null;
        if (current(id) && (!status.equals(value) || !monitoringDetails.equals(details)
                || scanState != scan || !matchingProfile.equals(profile) || !Objects.equals(signal, visibleSignal))) {
            status = value;
            monitoringDetails = details;
            scanState = scan;
            signal = visibleSignal;
            matchingProfile = profile;
            app.keyTelemetryChanged();
        }
    }

    CarKeyConnections.Candidate findKeyCandidate() {
        return connections.get().candidate(GalaxyKeyPeer.Names.GALAXY);
    }

    private static CarKeyConnections readKeyConnections(GarageApp app) {
        if (supported() && GalaxyKeyScan.missingPermissions(app).length != 0) {
            return new CarKeyConnections(CarKeyConnections.State.PERMISSION_REQUIRED);
        }
        return CarKeyConnections.read(app);
    }

    boolean hasConnectedKey(String address) {
        return transport.isConnected(app, address);
    }
}
