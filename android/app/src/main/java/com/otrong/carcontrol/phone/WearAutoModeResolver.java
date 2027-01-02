package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.SharedPreferences;

import com.otrong.carcontrol.wear.WearDeviceClassifier;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Separates user wearable selection policy ({@link SelectionPolicy#AUTO_DETECT} vs
 * {@link SelectionPolicy#MANUAL_LOCKED}) from the single projected runtime {@link WearDeviceMode},
 * evaluating a deterministic 5-level confidence waterfall without background transport ping-pong.
 */
final class WearAutoModeResolver {

    static final String PREF_SELECTION_POLICY = "wearSelectionPolicy";
    static final String PREF_EFFECTIVE_TARGET = "wearAutoEffectiveTarget";
    static final String PREF_AUTO_BOUND_BLUEOS = "wearAutoBoundBlueOs";
    static final String PREF_DISMISSED_SWITCH_SUGGESTION = "wearDismissedSwitchSuggestion";

    /** Handshakes within 7 days outrank disconnected drawer Bluetooth pairings. */
    static final long RECENT_HANDSHAKE_WINDOW_MS = 7L * 24L * 60L * 60L * 1000L;

    enum SelectionPolicy {
        AUTO_DETECT("auto", "自动识别（推荐）"),
        MANUAL_LOCKED("manual", "手动锁定");

        final String id;
        final String label;

        SelectionPolicy(String id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    enum ConfidenceLevel {
        MANUAL_LOCK("MANUAL_LOCK"),
        L1_ACTIVE_SESSION("L1_ACTIVE_SESSION"),
        L2_INSTALLER_RECEIPT("L2_INSTALLER_RECEIPT"),
        L3_BLUETOOTH_HARDWARE("L3_BLUETOOTH_HARDWARE"),
        L4_COMPANION_ECOSYSTEM("L4_COMPANION_ECOSYSTEM"),
        L5_DEFAULT_STANDBY("L5_DEFAULT_STANDBY");

        final String code;

        ConfidenceLevel(String code) {
            this.code = code;
        }
    }

    static final class Peer {
        private final String address;
        private final String displayName;
        private final boolean bonded;
        private final boolean connected;
        private final WearDeviceClassifier.Classification classification;

        Peer(String address,
             String displayName,
             boolean bonded,
             boolean connected,
             WearDeviceClassifier.Classification classification) {
            this.address = address == null ? "" : address.trim().toUpperCase(Locale.ROOT);
            this.displayName = displayName == null ? "" : displayName.trim();
            this.bonded = bonded;
            this.connected = connected;
            this.classification = classification == null
                    ? WearDeviceClassifier.NON_WEARABLE_RESULT
                    : classification;
        }

        String address() {
            return address;
        }

        String displayName() {
            return displayName;
        }

        boolean bonded() {
            return bonded;
        }

        boolean connected() {
            return connected;
        }

        WearDeviceClassifier.Classification classification() {
            return classification;
        }

        WearDeviceMode targetMode() {
            return modeForEcosystem(classification.ecosystem());
        }
    }

    static final class BlueOsAutoBind {
        private final String address;
        private final String name;

        BlueOsAutoBind(String address, String name) {
            this.address = address == null ? "" : address.trim().toUpperCase(Locale.ROOT);
            this.name = name == null ? "" : name.trim();
        }

        String address() {
            return address;
        }

        String name() {
            return name;
        }
    }

    static final class SwitchSuggestion {
        private final WearDeviceMode lockedMode;
        private final WearDeviceMode suggestedMode;
        private final String peerName;
        private final String peerAddress;
        private final String dismissKey;

        SwitchSuggestion(WearDeviceMode lockedMode,
                         WearDeviceMode suggestedMode,
                         String peerName,
                         String peerAddress,
                         String dismissKey) {
            this.lockedMode = lockedMode;
            this.suggestedMode = suggestedMode;
            this.peerName = peerName == null ? "" : peerName.trim();
            this.peerAddress = peerAddress == null ? "" : peerAddress.trim();
            this.dismissKey = dismissKey == null ? "" : dismissKey.trim();
        }

        WearDeviceMode lockedMode() {
            return lockedMode;
        }

        WearDeviceMode suggestedMode() {
            return suggestedMode;
        }

        String peerName() {
            return peerName;
        }

        String peerAddress() {
            return peerAddress;
        }

        String dismissKey() {
            return dismissKey;
        }
    }

    static final class Input {
        final SelectionPolicy policy;
        final WearDeviceMode manualMode;
        final WearDeviceMode previousAutoTarget;
        final Set<ModuleRegistry.Wear> confirmedLiveTransports;
        final boolean xmsNodeVisible;
        final boolean zeppPendingPair;
        final boolean zeppQuickPairArmed;
        final ModuleRegistry.Wear lastHelloTransport;
        final long lastHelloAgeMs;
        final ModuleRegistry.Wear freshPendingInstallTransport;
        final String freshPendingInstallDevice;
        final boolean hasBlueOsTarget;
        final String boundBlueOsName;
        final boolean hasZeppTarget;
        final String boundZeppName;
        final String boundHuaweiName;
        final boolean legacyWatchOnlyDetected;
        final List<Peer> bluetoothPeers;
        final boolean miHealthInstalled;
        final boolean vivoHealthInstalled;
        final boolean hostIsVivoOriginOs;
        final boolean zeppAppInstalled;
        final boolean huaweiHealthInstalled;
        final boolean hostIsHuaweiOrHonorRom;
        final String dismissedSuggestionKey;

        Input(SelectionPolicy policy,
              WearDeviceMode manualMode,
              WearDeviceMode previousAutoTarget,
              Set<ModuleRegistry.Wear> confirmedLiveTransports,
              boolean xmsNodeVisible,
              boolean zeppPendingPair,
              boolean zeppQuickPairArmed,
              ModuleRegistry.Wear lastHelloTransport,
              long lastHelloAgeMs,
              ModuleRegistry.Wear freshPendingInstallTransport,
              String freshPendingInstallDevice,
              boolean hasBlueOsTarget,
              String boundBlueOsName,
              boolean hasZeppTarget,
              String boundZeppName,
              boolean legacyWatchOnlyDetected,
              List<Peer> bluetoothPeers,
              boolean miHealthInstalled,
              boolean vivoHealthInstalled,
              boolean hostIsVivoOriginOs,
              boolean zeppAppInstalled,
              String dismissedSuggestionKey) {
            this(policy, manualMode, previousAutoTarget, confirmedLiveTransports,
                    xmsNodeVisible, zeppPendingPair, zeppQuickPairArmed,
                    lastHelloTransport, lastHelloAgeMs, freshPendingInstallTransport, freshPendingInstallDevice,
                    hasBlueOsTarget, boundBlueOsName, hasZeppTarget, boundZeppName, "",
                    legacyWatchOnlyDetected, bluetoothPeers,
                    miHealthInstalled, vivoHealthInstalled, hostIsVivoOriginOs, zeppAppInstalled,
                    false, false, dismissedSuggestionKey);
        }

        Input(SelectionPolicy policy,
              WearDeviceMode manualMode,
              WearDeviceMode previousAutoTarget,
              Set<ModuleRegistry.Wear> confirmedLiveTransports,
              boolean xmsNodeVisible,
              boolean zeppPendingPair,
              boolean zeppQuickPairArmed,
              ModuleRegistry.Wear lastHelloTransport,
              long lastHelloAgeMs,
              ModuleRegistry.Wear freshPendingInstallTransport,
              String freshPendingInstallDevice,
              boolean hasBlueOsTarget,
              String boundBlueOsName,
              boolean hasZeppTarget,
              String boundZeppName,
              String boundHuaweiName,
              boolean legacyWatchOnlyDetected,
              List<Peer> bluetoothPeers,
              boolean miHealthInstalled,
              boolean vivoHealthInstalled,
              boolean hostIsVivoOriginOs,
              boolean zeppAppInstalled,
              boolean huaweiHealthInstalled,
              boolean hostIsHuaweiOrHonorRom,
              String dismissedSuggestionKey) {
            this.policy = policy == null ? SelectionPolicy.AUTO_DETECT : policy;
            this.manualMode = manualMode == null ? WearDeviceMode.AUTO : manualMode;
            this.previousAutoTarget = previousAutoTarget;
            this.confirmedLiveTransports = confirmedLiveTransports == null
                    ? Collections.<ModuleRegistry.Wear>emptySet()
                    : confirmedLiveTransports;
            this.xmsNodeVisible = xmsNodeVisible;
            this.zeppPendingPair = zeppPendingPair;
            this.zeppQuickPairArmed = zeppQuickPairArmed;
            this.lastHelloTransport = lastHelloTransport;
            this.lastHelloAgeMs = lastHelloAgeMs;
            this.freshPendingInstallTransport = freshPendingInstallTransport;
            this.freshPendingInstallDevice = freshPendingInstallDevice == null ? "" : freshPendingInstallDevice.trim();
            this.hasBlueOsTarget = hasBlueOsTarget;
            this.boundBlueOsName = boundBlueOsName == null ? "" : boundBlueOsName.trim();
            this.hasZeppTarget = hasZeppTarget;
            this.boundZeppName = boundZeppName == null ? "" : boundZeppName.trim();
            this.boundHuaweiName = boundHuaweiName == null ? "" : boundHuaweiName.trim();
            this.legacyWatchOnlyDetected = legacyWatchOnlyDetected;
            this.bluetoothPeers = bluetoothPeers == null
                    ? Collections.<Peer>emptyList()
                    : bluetoothPeers;
            this.miHealthInstalled = miHealthInstalled;
            this.vivoHealthInstalled = vivoHealthInstalled;
            this.hostIsVivoOriginOs = hostIsVivoOriginOs;
            this.zeppAppInstalled = zeppAppInstalled;
            this.huaweiHealthInstalled = huaweiHealthInstalled;
            this.hostIsHuaweiOrHonorRom = hostIsHuaweiOrHonorRom;
            this.dismissedSuggestionKey = dismissedSuggestionKey == null ? "" : dismissedSuggestionKey.trim();
        }
    }

    static final class Resolution {
        private final SelectionPolicy policy;
        private final WearDeviceMode effectiveTarget;
        private final ConfidenceLevel confidenceLevel;
        private final String matchedDeviceLabel;
        private final String reasonSummary;
        private final BlueOsAutoBind blueOsAutoBind;
        private final List<WearDeviceMode> ambiguousModes;
        private final Map<WearDeviceMode, String> ambiguousModeDeviceNames;
        private final Peer unsupportedOnlyPeer;
        private final SwitchSuggestion switchSuggestion;
        private final Peer primaryDetectedPeer;

        Resolution(SelectionPolicy policy,
                   WearDeviceMode effectiveTarget,
                   ConfidenceLevel confidenceLevel,
                   String matchedDeviceLabel,
                   String reasonSummary,
                   BlueOsAutoBind blueOsAutoBind,
                   List<WearDeviceMode> ambiguousModes,
                   Map<WearDeviceMode, String> ambiguousModeDeviceNames,
                   Peer unsupportedOnlyPeer,
                   SwitchSuggestion switchSuggestion,
                   Peer primaryDetectedPeer) {
            this.policy = policy == null ? SelectionPolicy.AUTO_DETECT : policy;
            this.effectiveTarget = effectiveTarget == null ? WearDeviceMode.AUTO : effectiveTarget;
            this.confidenceLevel = confidenceLevel == null ? ConfidenceLevel.L5_DEFAULT_STANDBY : confidenceLevel;
            this.matchedDeviceLabel = matchedDeviceLabel == null ? "" : matchedDeviceLabel.trim();
            this.reasonSummary = reasonSummary == null ? "" : reasonSummary.trim();
            this.blueOsAutoBind = blueOsAutoBind;
            this.ambiguousModes = ambiguousModes == null
                    ? Collections.<WearDeviceMode>emptyList()
                    : Collections.unmodifiableList(new ArrayList<WearDeviceMode>(ambiguousModes));
            this.ambiguousModeDeviceNames = ambiguousModeDeviceNames == null
                    ? Collections.<WearDeviceMode, String>emptyMap()
                    : Collections.unmodifiableMap(new LinkedHashMap<WearDeviceMode, String>(ambiguousModeDeviceNames));
            this.unsupportedOnlyPeer = unsupportedOnlyPeer;
            this.switchSuggestion = switchSuggestion;
            this.primaryDetectedPeer = primaryDetectedPeer;
        }

        SelectionPolicy policy() {
            return policy;
        }

        boolean isAutoDetect() {
            return policy == SelectionPolicy.AUTO_DETECT;
        }

        WearDeviceMode effectiveTarget() {
            return effectiveTarget;
        }

        ConfidenceLevel confidenceLevel() {
            return confidenceLevel;
        }

        String matchedDeviceLabel() {
            return matchedDeviceLabel;
        }

        String reasonSummary() {
            return reasonSummary;
        }

        BlueOsAutoBind blueOsAutoBind() {
            return blueOsAutoBind;
        }

        List<WearDeviceMode> ambiguousModes() {
            return ambiguousModes;
        }

        Map<WearDeviceMode, String> ambiguousModeDeviceNames() {
            return ambiguousModeDeviceNames;
        }

        boolean hasMultiEcosystemAmbiguity() {
            return ambiguousModes.size() >= 2;
        }

        Peer unsupportedOnlyPeer() {
            return unsupportedOnlyPeer;
        }

        SwitchSuggestion switchSuggestion() {
            return switchSuggestion;
        }

        Peer primaryDetectedPeer() {
            return primaryDetectedPeer;
        }

        String formatDiagnosticLine() {
            StringBuilder sb = new StringBuilder(96);
            sb.append("穿戴自动识别策略: policy=").append(policy.id)
                    .append(" | target=").append(effectiveTarget.id)
                    .append(" | level=").append(confidenceLevel.code);
            if (!matchedDeviceLabel.isEmpty()) {
                sb.append(" | matched=")
                        .append(FeedbackDiagnosticProbes.sanitizeDiagnosticText(matchedDeviceLabel));
            }
            if (!reasonSummary.isEmpty()) {
                sb.append(" | reason=")
                        .append(FeedbackDiagnosticProbes.sanitizeDiagnosticText(reasonSummary));
            }
            if (hasMultiEcosystemAmbiguity()) {
                sb.append(" | candidates=").append(ambiguousModes.size());
            }
            return sb.toString();
        }
    }

    private WearAutoModeResolver() {}

    static SelectionPolicy resolvePolicy(String savedPolicy, String savedDeviceModeId) {
        String policyNorm = savedPolicy == null ? "" : savedPolicy.trim().toLowerCase(Locale.ROOT);
        WearDeviceMode explicitMode = parseConcreteMode(savedDeviceModeId);
        if (SelectionPolicy.MANUAL_LOCKED.id.equals(policyNorm)) {
            return explicitMode != null ? SelectionPolicy.MANUAL_LOCKED : SelectionPolicy.AUTO_DETECT;
        }
        if (SelectionPolicy.AUTO_DETECT.id.equals(policyNorm)) {
            return SelectionPolicy.AUTO_DETECT;
        }
        // Lossless migration for existing users without wearSelectionPolicy:
        // explicit "vela"/"android_watch"/"blueos"/"zepp" stays MANUAL_LOCKED; "" or "auto" enters AUTO_DETECT.
        return explicitMode != null ? SelectionPolicy.MANUAL_LOCKED : SelectionPolicy.AUTO_DETECT;
    }

    static WearDeviceMode parseConcreteMode(String rawModeId) {
        if (rawModeId == null) return null;
        String trimmed = rawModeId.trim();
        for (WearDeviceMode candidate : WearDeviceMode.values()) {
            if (candidate != WearDeviceMode.AUTO && candidate.id.equals(trimmed)) {
                return candidate;
            }
        }
        return null;
    }

    static WearDeviceMode modeForTransport(ModuleRegistry.Wear transport) {
        if (transport == null) return null;
        switch (transport) {
            case VELA:
                return WearDeviceMode.XIAOMI_VELA;
            case SPP:
                return WearDeviceMode.ANDROID_WATCH;
            case BLUEOS_BLE:
                return WearDeviceMode.BLUEOS;
            case ZEPP_LOOPBACK:
                return WearDeviceMode.ZEPP_OS;
            case HUAWEI_WEAR_ENGINE:
                return WearDeviceMode.HUAWEI;
            default:
                return null;
        }
    }

    static ModuleRegistry.Wear transportForConcreteMode(WearDeviceMode mode) {
        if (mode == null) return null;
        switch (mode) {
            case XIAOMI_VELA:
                return ModuleRegistry.Wear.VELA;
            case ANDROID_WATCH:
                return ModuleRegistry.Wear.SPP;
            case BLUEOS:
                return ModuleRegistry.Wear.BLUEOS_BLE;
            case ZEPP_OS:
                return ModuleRegistry.Wear.ZEPP_LOOPBACK;
            case HUAWEI:
                return ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE;
            default:
                return null;
        }
    }

    static WearDeviceMode modeForEcosystem(WearDeviceClassifier.Ecosystem ecosystem) {
        if (ecosystem == null) return null;
        switch (ecosystem) {
            case XIAOMI_VELA:
                return WearDeviceMode.XIAOMI_VELA;
            case ANDROID_WATCH_APK:
                return WearDeviceMode.ANDROID_WATCH;
            case VIVO_BLUEOS:
                return WearDeviceMode.BLUEOS;
            case HUAMI_ZEPP:
                return WearDeviceMode.ZEPP_OS;
            case HUAWEI_LITE:
            case HUAWEI_STAGE:
                return WearDeviceMode.HUAWEI;
            default:
                return null;
        }
    }

    static WearDeviceMode[] policyChoiceModes() {
        return new WearDeviceMode[]{
                WearDeviceMode.AUTO,
                WearDeviceMode.XIAOMI_VELA,
                WearDeviceMode.ANDROID_WATCH,
                WearDeviceMode.BLUEOS,
                WearDeviceMode.ZEPP_OS,
                WearDeviceMode.HUAWEI
        };
    }

    static String[] policyChoiceLabels() {
        WearDeviceMode[] modes = policyChoiceModes();
        String[] labels = new String[modes.length];
        labels[0] = "自动识别（推荐） · 按已连接 / 已配对穿戴设备与运动健康环境自动匹配唯一通道";
        for (int i = 1; i < modes.length; i++) labels[i] = modes[i].choiceLabel;
        return labels;
    }

    static Resolution evaluate(Input input) {
        if (input == null) {
            return new Resolution(
                    SelectionPolicy.AUTO_DETECT,
                    WearDeviceMode.AUTO,
                    ConfidenceLevel.L5_DEFAULT_STANDBY,
                    "",
                    "默认待机监听",
                    null,
                    Collections.<WearDeviceMode>emptyList(),
                    Collections.<WearDeviceMode, String>emptyMap(),
                    null,
                    null,
                    null);
        }

        List<Peer> connectedSupported = new ArrayList<Peer>();
        List<Peer> bondedSupported = new ArrayList<Peer>();
        List<Peer> unsupportedPeers = new ArrayList<Peer>();
        for (Peer peer : input.bluetoothPeers) {
            if (peer == null) continue;
            WearDeviceClassifier.Ecosystem eco = peer.classification().ecosystem();
            if (eco.isSupportedWearable()) {
                if (peer.connected()) connectedSupported.add(peer);
                if (peer.bonded() || peer.connected()) bondedSupported.add(peer);
            } else if (eco.isUnsupportedWearable()) {
                unsupportedPeers.add(peer);
            }
        }

        // 0. MANUAL_LOCKED policy: strictly honor locked mode, only emitting a dismissible suggestion
        //    if the locked mode is completely disconnected and another supported watch is actively connected.
        if (input.policy == SelectionPolicy.MANUAL_LOCKED && input.manualMode != WearDeviceMode.AUTO) {
            WearDeviceMode locked = input.manualMode;
            SwitchSuggestion suggestion = computeManualSwitchSuggestion(input, locked, connectedSupported);
            Peer matchingPeer = firstPeerForMode(connectedSupported, locked);
            if (matchingPeer == null) matchingPeer = firstPeerForMode(bondedSupported, locked);
            String label = matchingPeer != null ? matchingPeer.displayName() : boundNameForMode(input, locked);
            return new Resolution(
                    SelectionPolicy.MANUAL_LOCKED,
                    locked,
                    ConfidenceLevel.MANUAL_LOCK,
                    label,
                    "手动锁定为「" + locked.shortLabel + "」",
                    null,
                    Collections.<WearDeviceMode>emptyList(),
                    Collections.<WearDeviceMode, String>emptyMap(),
                    null,
                    suggestion,
                    matchingPeer);
        }

        // L1: Active / confirmed live session, pending Zepp pair, or live XMS node visibility
        WearDeviceMode liveSessionMode = resolveLiveSessionMode(input);
        if (liveSessionMode != null) {
            Peer livePeer = firstPeerForMode(connectedSupported, liveSessionMode);
            if (livePeer == null) livePeer = firstPeerForMode(bondedSupported, liveSessionMode);
            String liveLabel = livePeer != null ? livePeer.displayName() : boundNameForMode(input, liveSessionMode);
            BlueOsAutoBind autoBind = liveSessionMode == WearDeviceMode.BLUEOS
                    ? resolveUniqueBlueOsAutoBind(input, connectedSupported, bondedSupported)
                    : null;
            return new Resolution(
                    SelectionPolicy.AUTO_DETECT,
                    liveSessionMode,
                    ConfidenceLevel.L1_ACTIVE_SESSION,
                    liveLabel,
                    "当前活跃会话已锁定「" + liveSessionMode.shortLabel + "」",
                    autoBind,
                    Collections.<WearDeviceMode>emptyList(),
                    Collections.<WearDeviceMode, String>emptyMap(),
                    null,
                    null,
                    livePeer);
        }

        // L2: Fresh installer flash receipt awaiting first wrist open
        WearDeviceMode pendingInstallMode = modeForTransport(input.freshPendingInstallTransport);
        if (pendingInstallMode != null) {
            Peer installPeer = firstPeerForMode(connectedSupported, pendingInstallMode);
            if (installPeer == null) installPeer = firstPeerForMode(bondedSupported, pendingInstallMode);
            String devLabel = !input.freshPendingInstallDevice.isEmpty()
                    ? input.freshPendingInstallDevice
                    : (installPeer != null ? installPeer.displayName() : "");
            return new Resolution(
                    SelectionPolicy.AUTO_DETECT,
                    pendingInstallMode,
                    ConfidenceLevel.L2_INSTALLER_RECEIPT,
                    devLabel,
                    "安装助手刚刷入表端包，已自动切至「" + pendingInstallMode.shortLabel + "」等待首握",
                    null,
                    Collections.<WearDeviceMode>emptyList(),
                    Collections.<WearDeviceMode, String>emptyMap(),
                    null,
                    null,
                    installPeer);
        }

        // L3a: Actively connected supported Bluetooth hardware (ACL or GATT)
        Map<WearDeviceMode, Peer> connectedByMode = groupFirstPeerByMode(connectedSupported);
        if (connectedByMode.size() == 1) {
            Map.Entry<WearDeviceMode, Peer> entry = connectedByMode.entrySet().iterator().next();
            WearDeviceMode target = entry.getKey();
            Peer peer = entry.getValue();
            BlueOsAutoBind autoBind = target == WearDeviceMode.BLUEOS
                    ? resolveUniqueBlueOsAutoBind(input, connectedSupported, bondedSupported)
                    : null;
            return new Resolution(
                    SelectionPolicy.AUTO_DETECT,
                    target,
                    ConfidenceLevel.L3_BLUETOOTH_HARDWARE,
                    peer.displayName(),
                    "已根据当前蓝牙连接的 " + peer.displayName() + " 自动匹配",
                    autoBind,
                    Collections.<WearDeviceMode>emptyList(),
                    Collections.<WearDeviceMode, String>emptyMap(),
                    null,
                    null,
                    peer);
        }
        if (connectedByMode.size() >= 2) {
            return resolveAmbiguousModes(
                    input, connectedByMode, connectedSupported, bondedSupported, "检测到多台已连接穿戴设备");
        }

        // L1d (offline continuity): Recent verified handshake (within 7 days) or explicit user-paired
        // BlueOS / Zepp target outranks disconnected drawer Bluetooth pairings.
        WearDeviceMode recentHelloMode = resolveRecentHandshakeOrExplicitBinding(input);
        if (recentHelloMode != null) {
            Peer peer = firstPeerForMode(bondedSupported, recentHelloMode);
            String label = peer != null ? peer.displayName() : boundNameForMode(input, recentHelloMode);
            BlueOsAutoBind autoBind = recentHelloMode == WearDeviceMode.BLUEOS
                    ? resolveUniqueBlueOsAutoBind(input, connectedSupported, bondedSupported)
                    : null;
            return new Resolution(
                    SelectionPolicy.AUTO_DETECT,
                    recentHelloMode,
                    ConfidenceLevel.L1_ACTIVE_SESSION,
                    label,
                    "延续最近活跃穿戴通道「" + recentHelloMode.shortLabel + "」",
                    autoBind,
                    Collections.<WearDeviceMode>emptyList(),
                    Collections.<WearDeviceMode, String>emptyMap(),
                    null,
                    null,
                    peer);
        }

        // L3b: Bonded (currently disconnected) supported Bluetooth hardware
        Map<WearDeviceMode, Peer> bondedByMode = groupFirstPeerByMode(bondedSupported);
        if (bondedByMode.size() == 1) {
            Map.Entry<WearDeviceMode, Peer> entry = bondedByMode.entrySet().iterator().next();
            WearDeviceMode target = entry.getKey();
            Peer peer = entry.getValue();
            BlueOsAutoBind autoBind = target == WearDeviceMode.BLUEOS
                    ? resolveUniqueBlueOsAutoBind(input, connectedSupported, bondedSupported)
                    : null;
            return new Resolution(
                    SelectionPolicy.AUTO_DETECT,
                    target,
                    ConfidenceLevel.L3_BLUETOOTH_HARDWARE,
                    peer.displayName(),
                    "已根据系统已配对的 " + peer.displayName() + " 自动匹配",
                    autoBind,
                    Collections.<WearDeviceMode>emptyList(),
                    Collections.<WearDeviceMode, String>emptyMap(),
                    null,
                    null,
                    peer);
        }
        if (bondedByMode.size() >= 2) {
            return resolveAmbiguousModes(
                    input, bondedByMode, connectedSupported, bondedSupported, "检测到多台已配对穿戴设备");
        }

        // Historical handshake (> 7 days) or legacy watch-only flag before companion app heuristics
        WearDeviceMode historicalMode = resolveHistoricalMode(input);
        if (historicalMode != null) {
            return new Resolution(
                    SelectionPolicy.AUTO_DETECT,
                    historicalMode,
                    ConfidenceLevel.L1_ACTIVE_SESSION,
                    boundNameForMode(input, historicalMode),
                    "延续历史穿戴记录「" + historicalMode.shortLabel + "」",
                    null,
                    Collections.<WearDeviceMode>emptyList(),
                    Collections.<WearDeviceMode, String>emptyMap(),
                    unsupportedPeers.isEmpty() ? null : unsupportedPeers.get(0),
                    null,
                    null);
        }

        Peer unsupportedOnly = unsupportedPeers.isEmpty() ? null : unsupportedPeers.get(0);

        // L4: Companion health app ecosystem & pure-BLE hidden Mi Band 9/10/11 fallback
        //     Exclude VIVO_ORIGINOS preinstalled com.vivo.health alone to avoid false positives.
        boolean effectiveVivoCompanion = input.vivoHealthInstalled && !input.hostIsVivoOriginOs;
        boolean effectiveHuaweiCompanion = input.huaweiHealthInstalled && !input.hostIsHuaweiOrHonorRom;
        int companionCount = (input.miHealthInstalled ? 1 : 0)
                + (effectiveVivoCompanion ? 1 : 0)
                + (input.zeppAppInstalled ? 1 : 0)
                + (effectiveHuaweiCompanion ? 1 : 0);
        if (companionCount == 1 && unsupportedOnly == null) {
            if (input.miHealthInstalled) {
                return new Resolution(
                        SelectionPolicy.AUTO_DETECT,
                        WearDeviceMode.XIAOMI_VELA,
                        ConfidenceLevel.L4_COMPANION_ECOSYSTEM,
                        "小米运动健康",
                        "已检测小米运动健康环境（自动适配纯 BLE 手环与 Vela 手表）",
                        null,
                        Collections.<WearDeviceMode>emptyList(),
                        Collections.<WearDeviceMode, String>emptyMap(),
                        null,
                        null,
                        null);
            }
            if (input.zeppAppInstalled) {
                return new Resolution(
                        SelectionPolicy.AUTO_DETECT,
                        WearDeviceMode.ZEPP_OS,
                        ConfidenceLevel.L4_COMPANION_ECOSYSTEM,
                        "Zepp",
                        "已检测 Zepp 伴生环境，自动匹配华米手表通道",
                        null,
                        Collections.<WearDeviceMode>emptyList(),
                        Collections.<WearDeviceMode, String>emptyMap(),
                        null,
                        null,
                        null);
            }
            if (effectiveHuaweiCompanion) {
                return new Resolution(
                        SelectionPolicy.AUTO_DETECT,
                        WearDeviceMode.HUAWEI,
                        ConfidenceLevel.L4_COMPANION_ECOSYSTEM,
                        "华为运动健康",
                        "已检测华为运动健康环境，自动匹配华为运动手表通道",
                        null,
                        Collections.<WearDeviceMode>emptyList(),
                        Collections.<WearDeviceMode, String>emptyMap(),
                        null,
                        null,
                        null);
            }
            return new Resolution(
                    SelectionPolicy.AUTO_DETECT,
                    WearDeviceMode.BLUEOS,
                    ConfidenceLevel.L4_COMPANION_ECOSYSTEM,
                    "vivo 运动健康",
                    "已检测 vivo 运动健康环境，自动匹配蓝河手表通道",
                    null,
                    Collections.<WearDeviceMode>emptyList(),
                    Collections.<WearDeviceMode, String>emptyMap(),
                    null,
                    null,
                    null);
        }

        // L5: Narrow standby fallback (Vela + SPP)
        String l5Reason = unsupportedOnly != null
                ? ("仅检测到不支持跨端车控的 " + unsupportedOnly.displayName())
                : "待连接穿戴设备（自动监听手环与蓝牙手表）";
        return new Resolution(
                SelectionPolicy.AUTO_DETECT,
                WearDeviceMode.AUTO,
                ConfidenceLevel.L5_DEFAULT_STANDBY,
                "",
                l5Reason,
                null,
                Collections.<WearDeviceMode>emptyList(),
                Collections.<WearDeviceMode, String>emptyMap(),
                unsupportedOnly,
                null,
                null);
    }

    private static SwitchSuggestion computeManualSwitchSuggestion(
            Input input,
            WearDeviceMode locked,
            List<Peer> connectedSupported) {
        if (connectedSupported.isEmpty()) return null;
        ModuleRegistry.Wear lockedTransport = transportForConcreteMode(locked);
        if (lockedTransport != null && input.confirmedLiveTransports.contains(lockedTransport)) {
            return null;
        }
        if (locked == WearDeviceMode.XIAOMI_VELA && input.xmsNodeVisible) {
            return null;
        }
        for (Peer peer : connectedSupported) {
            if (peer.targetMode() == locked) {
                return null;
            }
        }
        Peer candidate = connectedSupported.get(0);
        WearDeviceMode suggested = candidate.targetMode();
        if (suggested == null || suggested == locked) return null;
        String peerId = !candidate.address().isEmpty() ? candidate.address() : candidate.displayName();
        String dismissKey = locked.id + "|" + suggested.id + "|" + peerId;
        if (dismissKey.equals(input.dismissedSuggestionKey)) {
            return null;
        }
        return new SwitchSuggestion(locked, suggested, candidate.displayName(), candidate.address(), dismissKey);
    }

    private static WearDeviceMode resolveLiveSessionMode(Input input) {
        if (!input.confirmedLiveTransports.isEmpty()) {
            ModuleRegistry.Wear stickyTransport = transportForConcreteMode(input.previousAutoTarget);
            if (stickyTransport != null && input.confirmedLiveTransports.contains(stickyTransport)) {
                return input.previousAutoTarget;
            }
            if (input.confirmedLiveTransports.contains(ModuleRegistry.Wear.SPP)) {
                return WearDeviceMode.ANDROID_WATCH;
            }
            if (input.confirmedLiveTransports.contains(ModuleRegistry.Wear.BLUEOS_BLE)) {
                return WearDeviceMode.BLUEOS;
            }
            if (input.confirmedLiveTransports.contains(ModuleRegistry.Wear.ZEPP_LOOPBACK)) {
                return WearDeviceMode.ZEPP_OS;
            }
            if (input.confirmedLiveTransports.contains(ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE)) {
                return WearDeviceMode.HUAWEI;
            }
            if (input.confirmedLiveTransports.contains(ModuleRegistry.Wear.VELA)) {
                return WearDeviceMode.XIAOMI_VELA;
            }
        }
        if (input.zeppPendingPair || input.zeppQuickPairArmed) {
            return WearDeviceMode.ZEPP_OS;
        }
        if (input.xmsNodeVisible) {
            return WearDeviceMode.XIAOMI_VELA;
        }
        return null;
    }

    private static WearDeviceMode resolveRecentHandshakeOrExplicitBinding(Input input) {
        if (input.lastHelloTransport != null
                && input.lastHelloAgeMs >= 0L
                && input.lastHelloAgeMs <= RECENT_HANDSHAKE_WINDOW_MS) {
            WearDeviceMode mode = modeForTransport(input.lastHelloTransport);
            if (mode == WearDeviceMode.BLUEOS && !input.hasBlueOsTarget) mode = null;
            if (mode == WearDeviceMode.ZEPP_OS && !input.hasZeppTarget) mode = null;
            if (mode != null) return mode;
        }
        if (input.hasBlueOsTarget && !input.hasZeppTarget) {
            return WearDeviceMode.BLUEOS;
        }
        if (input.hasZeppTarget && !input.hasBlueOsTarget) {
            return WearDeviceMode.ZEPP_OS;
        }
        if (input.hasBlueOsTarget && input.hasZeppTarget) {
            if (input.previousAutoTarget == WearDeviceMode.ZEPP_OS) return WearDeviceMode.ZEPP_OS;
            return WearDeviceMode.BLUEOS;
        }
        return null;
    }

    private static WearDeviceMode resolveHistoricalMode(Input input) {
        if (input.lastHelloTransport != null) {
            WearDeviceMode mode = modeForTransport(input.lastHelloTransport);
            if (mode == WearDeviceMode.BLUEOS && !input.hasBlueOsTarget) mode = null;
            if (mode == WearDeviceMode.ZEPP_OS && !input.hasZeppTarget) mode = null;
            if (mode != null) return mode;
        }
        if (input.legacyWatchOnlyDetected) {
            return WearDeviceMode.ANDROID_WATCH;
        }
        return null;
    }

    private static Resolution resolveAmbiguousModes(
            Input input,
            Map<WearDeviceMode, Peer> candidatesByMode,
            List<Peer> connectedSupported,
            List<Peer> bondedSupported,
            String reasonPrefix) {
        List<WearDeviceMode> candidateModes = new ArrayList<WearDeviceMode>(candidatesByMode.keySet());
        Map<WearDeviceMode, String> modeNames = new LinkedHashMap<WearDeviceMode, String>();
        for (Map.Entry<WearDeviceMode, Peer> e : candidatesByMode.entrySet()) {
            modeNames.put(e.getKey(), e.getValue().displayName());
        }

        WearDeviceMode chosen = null;
        WearDeviceMode fromLastHello = modeForTransport(input.lastHelloTransport);
        if (fromLastHello != null && candidatesByMode.containsKey(fromLastHello)) {
            chosen = fromLastHello;
        } else if (input.previousAutoTarget != null && candidatesByMode.containsKey(input.previousAutoTarget)) {
            chosen = input.previousAutoTarget;
        } else if (input.hasBlueOsTarget && candidatesByMode.containsKey(WearDeviceMode.BLUEOS)) {
            chosen = WearDeviceMode.BLUEOS;
        } else if (input.hasZeppTarget && candidatesByMode.containsKey(WearDeviceMode.ZEPP_OS)) {
            chosen = WearDeviceMode.ZEPP_OS;
        } else {
            WearDeviceMode[] priority = new WearDeviceMode[]{
                    WearDeviceMode.ANDROID_WATCH,
                    WearDeviceMode.XIAOMI_VELA,
                    WearDeviceMode.BLUEOS,
                    WearDeviceMode.ZEPP_OS,
                    WearDeviceMode.HUAWEI
            };
            for (WearDeviceMode p : priority) {
                if (candidatesByMode.containsKey(p)) {
                    chosen = p;
                    break;
                }
            }
        }
        if (chosen == null) {
            chosen = candidateModes.get(0);
        }
        Peer chosenPeer = candidatesByMode.get(chosen);
        BlueOsAutoBind autoBind = chosen == WearDeviceMode.BLUEOS
                ? resolveUniqueBlueOsAutoBind(input, connectedSupported, bondedSupported)
                : null;
        String label = chosenPeer == null ? "" : chosenPeer.displayName();
        return new Resolution(
                SelectionPolicy.AUTO_DETECT,
                chosen,
                ConfidenceLevel.L3_BLUETOOTH_HARDWARE,
                label,
                reasonPrefix + "，当前保持连接「" + (label.isEmpty() ? chosen.shortLabel : label) + "」",
                autoBind,
                candidateModes,
                modeNames,
                null,
                null,
                chosenPeer);
    }

    private static BlueOsAutoBind resolveUniqueBlueOsAutoBind(
            Input input,
            List<Peer> connectedSupported,
            List<Peer> bondedSupported) {
        if (input.hasBlueOsTarget) return null;
        List<Peer> connectedBlue = filterPeersForMode(connectedSupported, WearDeviceMode.BLUEOS);
        if (connectedBlue.size() == 1 && !connectedBlue.get(0).address().isEmpty()) {
            return new BlueOsAutoBind(connectedBlue.get(0).address(), connectedBlue.get(0).displayName());
        }
        if (connectedBlue.size() > 1) return null;
        List<Peer> bondedBlue = filterPeersForMode(bondedSupported, WearDeviceMode.BLUEOS);
        if (bondedBlue.size() == 1 && !bondedBlue.get(0).address().isEmpty()) {
            return new BlueOsAutoBind(bondedBlue.get(0).address(), bondedBlue.get(0).displayName());
        }
        return null;
    }

    private static Map<WearDeviceMode, Peer> groupFirstPeerByMode(List<Peer> peers) {
        Map<WearDeviceMode, Peer> out = new LinkedHashMap<WearDeviceMode, Peer>();
        for (Peer peer : peers) {
            WearDeviceMode mode = peer.targetMode();
            if (mode != null && !out.containsKey(mode)) {
                out.put(mode, peer);
            }
        }
        return out;
    }

    private static Peer firstPeerForMode(List<Peer> peers, WearDeviceMode mode) {
        for (Peer peer : peers) {
            if (peer.targetMode() == mode) return peer;
        }
        return null;
    }

    private static List<Peer> filterPeersForMode(List<Peer> peers, WearDeviceMode mode) {
        List<Peer> out = new ArrayList<Peer>();
        Set<String> seenKeys = new LinkedHashSet<String>();
        for (Peer peer : peers) {
            if (peer.targetMode() != mode) continue;
            String key = !peer.address().isEmpty() ? peer.address() : peer.displayName();
            if (seenKeys.add(key)) {
                out.add(peer);
            }
        }
        return out;
    }

    private static String boundNameForMode(Input input, WearDeviceMode mode) {
        if (mode == WearDeviceMode.BLUEOS) return input.boundBlueOsName;
        if (mode == WearDeviceMode.ZEPP_OS) return input.boundZeppName;
        if (mode == WearDeviceMode.HUAWEI) return input.boundHuaweiName;
        return "";
    }

    /**
     * Checks whether passive Bluetooth / PackageManager probing is permitted by privacy consent
     * (either the communication foreground service is already running or the user has accepted
     * the initial startup notice).
     */
    static boolean canProbeEnvironment(Context context, boolean serviceRunning) {
        if (serviceRunning) return true;
        if (context == null) return false;
        try {
            SharedPreferences noticePrefs = context.getSharedPreferences(AppNotices.PREFS_NAME, Context.MODE_PRIVATE);
            return AppNotices.hasSeenFreeNotice(noticePrefs);
        } catch (RuntimeException ignored) {
            return false;
        }
    }
}
