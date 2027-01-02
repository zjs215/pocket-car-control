package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;

import org.json.JSONException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class WearLink {
    static final String PREF_DEVICE_MODE = "wearDeviceMode";
    private static final String PREF_WATCH_ONLY_DETECTED = "wearAutoWatchDetected";
    private static final String PREF_USER_UNBOUND_BLUEOS_ADDR = "wearUserUnboundBlueOsAddr";
    private static final long VELA_DISCOVERY_MS = 30_000;
    private static final long BT_TOPOLOGY_DEBOUNCE_MS = 800L;
    static final long VELA_ACTIVE_SESSION_WINDOW_MS = WearSessionRegistry.VELA_ACTIVE_SESSION_WINDOW_MS;

    private record Device(ModuleRegistry.Wear transport, String node) {}

    private final Context context;
    private final Handler main;
    private final SharedPreferences prefs;
    private final BiConsumer<WearTransport.Session, byte[]> receiver;
    private final Consumer<WearTransport.Session> onDisconnect;
    private final Runnable onChange;
    private final WearTransport.DiagnosticSink diagnostics;
    private final Map<ModuleRegistry.Wear, WearTransport> active = new EnumMap<>(ModuleRegistry.Wear.class);
    private final Map<ModuleRegistry.Wear, Long> generations = new EnumMap<>(ModuleRegistry.Wear.class);
    private final Map<Device, WearTransport.Session> sessions = new HashMap<>();
    // Last decoded app message. Raw transport activity alone is not proof of a current handshake.
    private final Map<WearTransport.Session, Long> confirmedAt = new HashMap<>();
    private final WearSessionRegistry sessionRegistry = new WearSessionRegistry();
    private final Runnable reconcileDiscovery = this::reconcileDiscovery;
    private final Runnable finishDiscovery = this::finishDiscovery;
    private XiaomiLink xiaomiTransport;
    private long connectionGeneration;
    private long sessionGeneration;
    private WearDiscovery discovery;
    private boolean discoveringVela;
    private String lastStatus = "通信服务未启动";
    private XiaomiNodeDiscovery.Result lastNodeResult = XiaomiNodeDiscovery.Result.INACTIVE;
    private String lastBlueOsStatus = "";
    private String lastZeppStatus = "";
    private String lastHuaweiStatus = "";
    private boolean lastZeppPendingPair;
    private boolean lastZeppQuickPairArmed;
    private boolean lastZeppListening;
    private List<String> connectedDevices = List.of();
    private boolean lastCanAuthorize;
    private boolean lastAuthorizing;
    private final Runnable debouncedTopologyReeval = this::runBackgroundTopologyReeval;
    private BroadcastReceiver btTopologyReceiver;
    private boolean phoneVisibleHint;
    private WearAutoModeResolver.Resolution cachedResolution;
    private WearConnectionDiagnostics.AutoEnvironmentProbe lastEnvironmentProbe =
            new WearConnectionDiagnostics.AutoEnvironmentProbe(
                    Collections.<WearAutoModeResolver.Peer>emptyList(), false, false, false, false);
    private boolean environmentProbedOnce;

    WearLink(Context context, SharedPreferences prefs, Handler main, BiConsumer<WearTransport.Session, byte[]> receiver,
             Consumer<WearTransport.Session> onDisconnect, Runnable onChange, WearTransport.DiagnosticSink diagnostics) {
        this.context = context;
        this.main = main;
        this.prefs = prefs;
        this.receiver = receiver;
        this.onDisconnect = onDisconnect;
        this.onChange = onChange;
        this.diagnostics = diagnostics;
    }

    WearAutoModeResolver.SelectionPolicy selectionPolicy() {
        if (prefs == null) return WearAutoModeResolver.SelectionPolicy.AUTO_DETECT;
        return WearAutoModeResolver.resolvePolicy(
                prefs.getString(WearAutoModeResolver.PREF_SELECTION_POLICY, ""),
                prefs.getString(PREF_DEVICE_MODE, ""));
    }

    WearAutoModeResolver.Resolution autoResolution() {
        if (cachedResolution == null) {
            recomputeResolution(WearAutoModeResolver.canProbeEnvironment(context, discovery != null));
        }
        return cachedResolution;
    }

    WearDeviceMode deviceMode() {
        if (prefs == null) return WearDeviceMode.AUTO;
        return autoResolution().effectiveTarget();
    }

    void refreshAutoResolution(boolean allowEnvironmentProbe) {
        boolean canProbe = allowEnvironmentProbe
                && WearAutoModeResolver.canProbeEnvironment(context, discovery != null);
        WearDeviceMode previousEffective = cachedResolution == null ? null : cachedResolution.effectiveTarget();
        String previousReason = cachedResolution == null ? "" : cachedResolution.reasonSummary();
        WearAutoModeResolver.SwitchSuggestion prevSug =
                cachedResolution == null ? null : cachedResolution.switchSuggestion();
        recomputeResolution(canProbe);
        WearDeviceMode currentEffective = cachedResolution.effectiveTarget();
        boolean changed = previousEffective != currentEffective
                || !previousReason.equals(cachedResolution.reasonSummary())
                || (prevSug == null) != (cachedResolution.switchSuggestion() == null);
        if (discovery != null && previousEffective != currentEffective) {
            if (xiaomiTransport != null) xiaomiTransport.setDeviceMode(currentEffective);
            if (currentEffective == WearDeviceMode.XIAOMI_VELA) {
                discovery = new WearDiscovery(false);
            } else if (currentEffective == WearDeviceMode.AUTO) {
                discovery = new WearDiscovery(prefs != null && prefs.getBoolean(PREF_WATCH_ONLY_DETECTED, false));
                if (phoneVisibleHint && discovery.prefersWatch()) startDiscoveryWindow();
            } else {
                discoveringVela = false;
                if (main != null) main.removeCallbacks(finishDiscovery);
            }
            syncModeTransports(currentEffective);
            reconcileDiscovery();
            return;
        }
        if (changed && onChange != null) {
            onChange.run();
        }
    }

    private void recomputeResolution(boolean probeEnvironment) {
        if (prefs == null) {
            cachedResolution = WearAutoModeResolver.evaluate(null);
            return;
        }
        if (probeEnvironment || !environmentProbedOnce && WearAutoModeResolver.canProbeEnvironment(context, discovery != null)) {
            lastEnvironmentProbe = WearConnectionDiagnostics.collectAutoEnvironment(context);
            environmentProbedOnce = true;
        }
        String savedPolicy = prefs.getString(WearAutoModeResolver.PREF_SELECTION_POLICY, "");
        String savedMode = prefs.getString(PREF_DEVICE_MODE, "");
        WearAutoModeResolver.SelectionPolicy policy = WearAutoModeResolver.resolvePolicy(savedPolicy, savedMode);
        WearDeviceMode manualMode = WearAutoModeResolver.parseConcreteMode(savedMode);
        WearDeviceMode prevAuto = WearAutoModeResolver.parseConcreteMode(
                prefs.getString(WearAutoModeResolver.PREF_EFFECTIVE_TARGET, ""));

        WearVersionTracker.Store vStore = WearVersionTracker.prefsStore(prefs);
        ModuleRegistry.Wear lastHello = WearVersionTracker.lastHelloTransport(vStore);
        long lastHelloTs = WearVersionTracker.lastHelloTimestampMs(vStore, lastHello);
        long nowMs = System.currentTimeMillis();
        long lastHelloAgeMs = (lastHello != null && lastHelloTs > 0L && nowMs >= lastHelloTs)
                ? (nowMs - lastHelloTs) : Long.MAX_VALUE;
        ModuleRegistry.Wear freshInstall = WearVersionTracker.freshPendingInstallTransport(vStore);
        String freshInstallDev = WearVersionTracker.pendingInstallDeviceFor(vStore, freshInstall);

        XiaomiLink xiaomi = vela();
        boolean xmsVisible = xiaomi != null && xiaomi.nodeResult() == XiaomiNodeDiscovery.Result.VISIBLE;
        boolean blueBound = hasBlueOsTarget();
        String blueName = prefs.getString(BlueOsWatchLink.PREF_NAME, "").trim();
        boolean zeppBound = hasZeppTarget();
        String zeppName = prefs.getString(ZeppLoopbackLink.PREF_DEVICE_NAME, "").trim();
        String huaweiName = prefs.getString(HuaweiWearConfig.PREF_LAST_DEVICE_NAME, "").trim();

        WearAutoModeResolver.Input input = new WearAutoModeResolver.Input(
                policy,
                manualMode == null ? WearDeviceMode.AUTO : manualMode,
                prevAuto,
                confirmedTransports(),
                xmsVisible,
                hasPendingZeppPair(),
                isZeppQuickPairArmed(),
                lastHello,
                lastHelloAgeMs,
                freshInstall,
                freshInstallDev,
                blueBound,
                blueName,
                zeppBound,
                zeppName,
                huaweiName,
                prefs.getBoolean(PREF_WATCH_ONLY_DETECTED, false),
                lastEnvironmentProbe.peers(),
                lastEnvironmentProbe.miHealthInstalled(),
                lastEnvironmentProbe.vivoHealthInstalled(),
                lastEnvironmentProbe.hostIsVivoOriginOs(),
                lastEnvironmentProbe.zeppAppInstalled(),
                lastEnvironmentProbe.huaweiHealthInstalled(),
                lastEnvironmentProbe.hostIsHuaweiOrHonorRom(),
                prefs.getString(WearAutoModeResolver.PREF_DISMISSED_SWITCH_SUGGESTION, ""));

        WearAutoModeResolver.Resolution next = WearAutoModeResolver.evaluate(input);

        // Zero-tap single BlueOS watch auto-binding when uniquely identified and not manually unbound by user
        WearAutoModeResolver.BlueOsAutoBind autoBind = next.blueOsAutoBind();
        if (next.isAutoDetect()
                && next.effectiveTarget() == WearDeviceMode.BLUEOS
                && autoBind != null
                && !hasBlueOsTarget()) {
            String userUnboundAddr = prefs.getString(PREF_USER_UNBOUND_BLUEOS_ADDR, "").trim().toUpperCase(Locale.ROOT);
            if (!autoBind.address().equals(userUnboundAddr)) {
                prefs.edit()
                        .putString(BlueOsWatchLink.PREF_ADDRESS, autoBind.address())
                        .putString(BlueOsWatchLink.PREF_NAME, autoBind.name())
                        .putBoolean(WearAutoModeResolver.PREF_AUTO_BOUND_BLUEOS, true)
                        .apply();
                BlueOsWatchLink blueOs = blueOs();
                if (blueOs != null) {
                    blueOs.bindTarget(autoBind.address(), autoBind.name());
                }
            }
        }

        if (next.isAutoDetect() && next.effectiveTarget() != WearDeviceMode.AUTO) {
            String curSaved = prefs.getString(WearAutoModeResolver.PREF_EFFECTIVE_TARGET, "");
            if (!next.effectiveTarget().id.equals(curSaved)) {
                prefs.edit().putString(WearAutoModeResolver.PREF_EFFECTIVE_TARGET, next.effectiveTarget().id).apply();
            }
        }
        cachedResolution = next;
    }

    void setAutoDetectPolicy(boolean phoneVisible) {
        this.phoneVisibleHint = phoneVisible;
        if (prefs != null) {
            prefs.edit()
                    .putString(WearAutoModeResolver.PREF_SELECTION_POLICY, WearAutoModeResolver.SelectionPolicy.AUTO_DETECT.id)
                    .putString(PREF_DEVICE_MODE, WearDeviceMode.AUTO.id)
                    .remove(PREF_USER_UNBOUND_BLUEOS_ADDR)
                    .apply();
        }
        applyUpdatedSelection(phoneVisible);
    }

    void claimAutoAmbiguousMode(WearDeviceMode preferredMode, boolean phoneVisible) {
        if (preferredMode == null || preferredMode == WearDeviceMode.AUTO) {
            setAutoDetectPolicy(phoneVisible);
            return;
        }
        this.phoneVisibleHint = phoneVisible;
        if (prefs != null) {
            prefs.edit()
                    .putString(WearAutoModeResolver.PREF_SELECTION_POLICY, WearAutoModeResolver.SelectionPolicy.AUTO_DETECT.id)
                    .putString(PREF_DEVICE_MODE, WearDeviceMode.AUTO.id)
                    .putString(WearAutoModeResolver.PREF_EFFECTIVE_TARGET, preferredMode.id)
                    .apply();
        }
        applyUpdatedSelection(phoneVisible);
    }

    void dismissManualSwitchSuggestion(String dismissKey) {
        if (prefs == null || dismissKey == null || dismissKey.trim().isEmpty()) return;
        prefs.edit().putString(WearAutoModeResolver.PREF_DISMISSED_SWITCH_SUGGESTION, dismissKey.trim()).apply();
        refreshAutoResolution(false);
    }

    void setDeviceMode(WearDeviceMode mode, boolean phoneVisible) {
        WearDeviceMode target = mode == null ? WearDeviceMode.AUTO : mode;
        if (target == WearDeviceMode.AUTO) {
            setAutoDetectPolicy(phoneVisible);
            return;
        }
        this.phoneVisibleHint = phoneVisible;
        if (prefs != null) {
            prefs.edit()
                    .putString(WearAutoModeResolver.PREF_SELECTION_POLICY, WearAutoModeResolver.SelectionPolicy.MANUAL_LOCKED.id)
                    .putString(PREF_DEVICE_MODE, target.id)
                    .remove(WearAutoModeResolver.PREF_DISMISSED_SWITCH_SUGGESTION)
                    .apply();
        }
        applyUpdatedSelection(phoneVisible);
    }

    private void applyUpdatedSelection(boolean phoneVisible) {
        recomputeResolution(WearAutoModeResolver.canProbeEnvironment(context, discovery != null));
        WearDeviceMode effective = cachedResolution.effectiveTarget();
        if (discovery != null) {
            if (xiaomiTransport != null) xiaomiTransport.setDeviceMode(effective);
            if (effective == WearDeviceMode.XIAOMI_VELA) {
                discovery = new WearDiscovery(false);
            } else if (effective == WearDeviceMode.AUTO) {
                discovery = new WearDiscovery(prefs != null && prefs.getBoolean(PREF_WATCH_ONLY_DETECTED, false));
                if (phoneVisible && discovery.prefersWatch()) startDiscoveryWindow();
            } else {
                discoveringVela = false;
                if (main != null) main.removeCallbacks(finishDiscovery);
            }
            syncModeTransports(effective);
            reconcileDiscovery();
        } else if (onChange != null) {
            onChange.run();
        }
    }

    String rememberedOrLiveScreenForm() {
        String live = sessionRegistry.latestLiveScreenForm();
        if (!live.isEmpty()) return live;
        if (prefs == null) return "";
        return WearVersionTracker.resolveRememberedScreenForm(
                WearVersionTracker.prefsStore(prefs),
                deviceMode(),
                confirmedTransports(),
                hasBlueOsTarget(),
                hasZeppTarget());
    }

    String fallbackDeviceModelHint() {
        WearAutoModeResolver.Resolution res = autoResolution();
        if (res.primaryDetectedPeer() != null && !res.primaryDetectedPeer().displayName().isEmpty()) {
            return res.primaryDetectedPeer().displayName();
        }
        if (!res.matchedDeviceLabel().isEmpty()) {
            return res.matchedDeviceLabel();
        }
        WearVersionTracker.Snapshot snap = wearVersionSnapshot();
        if (snap.pendingDeviceLabel() != null && !snap.pendingDeviceLabel().trim().isEmpty()) {
            return snap.pendingDeviceLabel().trim();
        }
        if (prefs != null) {
            WearDeviceMode mode = deviceMode();
            if (mode == WearDeviceMode.BLUEOS) {
                return prefs.getString(BlueOsWatchLink.PREF_NAME, "").trim();
            }
            if (mode == WearDeviceMode.ZEPP_OS) {
                return prefs.getString(ZeppLoopbackLink.PREF_DEVICE_NAME, "").trim();
            }
        }
        return "";
    }

    WearAutoModeResolver.Peer detectedInstallerPeer() {
        WearAutoModeResolver.Resolution res = autoResolution();
        WearAutoModeResolver.Peer primary = res.primaryDetectedPeer();
        if (primary != null && primary.classification().ecosystem().isInstallerSupported()) {
            return primary;
        }
        for (WearAutoModeResolver.Peer p : lastEnvironmentProbe.peers()) {
            if (p != null && p.classification().ecosystem().isInstallerSupported()) {
                return p;
            }
        }
        return null;
    }

    String status() {
        return lastStatus;
    }

    List<String> connectedDevices() {
        return connectedDevices;
    }

    XiaomiNodeDiscovery.Result velaNodeResult() {
        XiaomiLink xiaomi = vela();
        return xiaomi == null ? XiaomiNodeDiscovery.Result.INACTIVE : xiaomi.nodeResult();
    }

    String diagnosticSummary() {
        WearDeviceMode mode = deviceMode();
        BluetoothWatchLink watch = (BluetoothWatchLink) active.get(ModuleRegistry.Wear.SPP);
        String base = formatDiagnosticSummary(
                mode,
                xiaomiTransport == null ? "未检查" : xiaomiTransport.environmentSummary(),
                watch == null ? "" : watch.status(),
                hasBlueOsTarget(),
                blueOsTargetSummary(),
                blueOsStatus(),
                hasZeppTarget(),
                zeppTargetSummary(),
                zeppStatus(),
                zeppListenerShortSummary(),
                huaweiTargetSummary(),
                huaweiStatus());
        WearAutoModeResolver.Resolution res = cachedResolution;
        if (res != null && res.isAutoDetect()) {
            return base + " | 策略=auto(" + res.confidenceLevel().code + ")";
        }
        return base;
    }

    static String formatDiagnosticSummary(WearDeviceMode mode,
                                          String velaEnvironment,
                                          String sppStatus,
                                          boolean hasBlueOsTarget,
                                          String blueOsTargetSummary,
                                          String blueOsStatus,
                                          boolean hasZeppTarget,
                                          String zeppTargetSummary,
                                          String zeppStatus) {
        return formatDiagnosticSummary(
                mode,
                velaEnvironment,
                sppStatus,
                hasBlueOsTarget,
                blueOsTargetSummary,
                blueOsStatus,
                hasZeppTarget,
                zeppTargetSummary,
                zeppStatus,
                "",
                "",
                "");
    }

    static String formatDiagnosticSummary(WearDeviceMode mode,
                                          String velaEnvironment,
                                          String sppStatus,
                                          boolean hasBlueOsTarget,
                                          String blueOsTargetSummary,
                                          String blueOsStatus,
                                          boolean hasZeppTarget,
                                          String zeppTargetSummary,
                                          String zeppStatus,
                                          String zeppListenerShort) {
        return formatDiagnosticSummary(
                mode,
                velaEnvironment,
                sppStatus,
                hasBlueOsTarget,
                blueOsTargetSummary,
                blueOsStatus,
                hasZeppTarget,
                zeppTargetSummary,
                zeppStatus,
                zeppListenerShort,
                "",
                "");
    }

    static String formatDiagnosticSummary(WearDeviceMode mode,
                                          String velaEnvironment,
                                          String sppStatus,
                                          boolean hasBlueOsTarget,
                                          String blueOsTargetSummary,
                                          String blueOsStatus,
                                          boolean hasZeppTarget,
                                          String zeppTargetSummary,
                                          String zeppStatus,
                                          String zeppListenerShort,
                                          String huaweiTargetSummary,
                                          String huaweiStatus) {
        WearDeviceMode resolved = mode == null ? WearDeviceMode.AUTO : mode;
        StringBuilder base = new StringBuilder("模式=").append(resolved.id);
        if (resolved.runsVela()) {
            String vela = (velaEnvironment == null || velaEnvironment.isEmpty()) ? "未检查" : velaEnvironment;
            base.append(" | ").append(vela);
        } else if (resolved == WearDeviceMode.ANDROID_WATCH) {
            String spp = (sppStatus == null || sppStatus.isEmpty()) ? "经典蓝牙 SPP" : "安卓手表: " + sppStatus;
            base.append(" | ").append(spp);
        }
        if (resolved.showsBlueOsControls() || hasBlueOsTarget) {
            String target = (blueOsTargetSummary == null || blueOsTargetSummary.isEmpty()) ? "未绑定" : blueOsTargetSummary;
            String state = blueOsStatus == null ? "" : blueOsStatus;
            base.append(" | 蓝河手表: ").append(target);
            if (!state.isEmpty()) base.append(" (").append(state).append(")");
        }
        if (resolved.showsZeppControls() || hasZeppTarget) {
            String target = (zeppTargetSummary == null || zeppTargetSummary.isEmpty()) ? "未配对" : zeppTargetSummary;
            String state = zeppStatus == null ? "" : zeppStatus;
            base.append(" | 华米手表: ").append(target);
            if (!state.isEmpty()) base.append(" (").append(state).append(")");
            if (zeppListenerShort != null && !zeppListenerShort.trim().isEmpty()) {
                base.append(" | 回环监听: ").append(zeppListenerShort.trim());
            }
        }
        if (resolved.showsHuaweiControls()) {
            String target = (huaweiTargetSummary == null || huaweiTargetSummary.isEmpty()) ? "华为运动健康" : huaweiTargetSummary;
            String state = huaweiStatus == null ? "" : huaweiStatus;
            base.append(" | 华为手表: ").append(target);
            if (!state.isEmpty()) base.append(" (").append(state).append(")");
        }
        return base.toString();
    }

    boolean hasBlueOsTarget() {
        return prefs != null && !prefs.getString(BlueOsWatchLink.PREF_ADDRESS, "").trim().isEmpty();
    }

    String blueOsTargetSummary() {
        BlueOsWatchLink blueOs = blueOs();
        if (blueOs != null) return blueOs.targetSummary();
        if (prefs == null) return "未绑定";
        String address = prefs.getString(BlueOsWatchLink.PREF_ADDRESS, "").trim();
        if (address.isEmpty()) return "未绑定";
        String name = prefs.getString(BlueOsWatchLink.PREF_NAME, "").trim();
        String suffix = address.length() >= 5 ? address.substring(address.length() - 5) : address;
        return (name.isEmpty() ? "蓝河手表" : name) + " (" + suffix + ")";
    }

    String blueOsStatus() {
        BlueOsWatchLink blueOs = blueOs();
        if (blueOs != null) return blueOs.status();
        return hasBlueOsTarget() ? "启动穿戴通信后可连接已绑定手表" : "";
    }

    void bindBlueOsWatch(String address, String name) {
        if (prefs == null) return;
        String previousAddress = prefs.getString(BlueOsWatchLink.PREF_ADDRESS, "").trim();
        String nextAddress = address == null ? "" : address.trim();
        if (nextAddress.isEmpty() && !previousAddress.isEmpty()) {
            prefs.edit()
                    .putString(PREF_USER_UNBOUND_BLUEOS_ADDR, previousAddress.toUpperCase(Locale.ROOT))
                    .putBoolean(WearAutoModeResolver.PREF_AUTO_BOUND_BLUEOS, false)
                    .apply();
        } else if (!nextAddress.isEmpty()) {
            prefs.edit()
                    .remove(PREF_USER_UNBOUND_BLUEOS_ADDR)
                    .putBoolean(WearAutoModeResolver.PREF_AUTO_BOUND_BLUEOS, false)
                    .apply();
        }
        boolean versionCleared = WearVersionTracker.clearBlueOsIfTargetChanged(
                WearVersionTracker.prefsStore(prefs), previousAddress, nextAddress);
        BlueOsWatchLink blueOs = blueOs();
        if (blueOs != null) {
            blueOs.bindTarget(address, name);
            recomputeResolution(false);
            refreshStatus();
            if (versionCleared) onChange.run();
            return;
        }
        prefs.edit()
                .putString(BlueOsWatchLink.PREF_ADDRESS, nextAddress)
                .putString(BlueOsWatchLink.PREF_NAME, name == null ? "" : name.trim())
                .apply();
        refreshAutoResolution(false);
        onChange.run();
    }

    void clearBlueOsWatch() {
        bindBlueOsWatch("", "");
    }

    void reconnectBlueOsWatch() {
        BlueOsWatchLink blueOs = blueOs();
        if (blueOs != null) {
            blueOs.reconnectNow();
            refreshStatus();
        }
    }

    void onHostUiForeground() {
        phoneVisibleHint = true;
        refreshAutoResolution(true);
        BlueOsWatchLink blueOs = blueOs();
        if (blueOs != null) {
            blueOs.onHostUiForeground();
        }
    }

    boolean hasZeppTarget() {
        return prefs != null && !prefs.getString(ZeppLoopbackLink.PREF_TOKEN, "").trim().isEmpty();
    }

    String zeppTargetSummary() {
        ZeppLoopbackLink zepp = zepp();
        if (zepp != null) return zepp.targetSummary();
        if (!hasZeppTarget()) return "未配对";
        String name = prefs.getString(ZeppLoopbackLink.PREF_DEVICE_NAME, "").trim();
        return name.isEmpty() ? "华米 Zepp OS 手表" : name;
    }

    String zeppStatus() {
        ZeppLoopbackLink zepp = zepp();
        if (zepp != null) return zepp.status();
        return hasZeppTarget() ? "启动穿戴通信后可连接已配对华米手表" : "";
    }

    boolean hasPendingZeppPair() {
        ZeppLoopbackLink zepp = zepp();
        return zepp != null && zepp.hasPendingPair();
    }

    String pendingZeppPairDeviceName() {
        ZeppLoopbackLink zepp = zepp();
        return zepp == null ? "" : zepp.pendingPairDeviceName();
    }

    boolean isZeppQuickPairArmed() {
        ZeppLoopbackLink zepp = zepp();
        return zepp != null && zepp.isQuickPairArmed();
    }

    boolean isZeppListenerHealthy() {
        ZeppLoopbackLink zepp = zepp();
        return zepp != null && zepp.isListening();
    }

    String zeppListenerShortSummary() {
        ZeppLoopbackLink zepp = zepp();
        return zepp == null ? "" : zepp.listenerShortSummary();
    }

    String zeppListenerDiagnostic() {
        ZeppLoopbackLink zepp = zepp();
        if (zepp != null) return zepp.listenerDiagnosticSummary();
        return discovery == null
                ? ("通信服务未启动 (目标=" + ZeppLoopbackLink.LOOPBACK_IPV4_HOST + ":" + ZeppLoopbackLink.DEFAULT_PORT + ")")
                : "";
    }

    void armZeppQuickPairWindow() {
        if (discovery != null && zepp() == null && deviceMode().runsZepp()) {
            open(ModuleRegistry.Wear.ZEPP_LOOPBACK);
        }
        ZeppLoopbackLink zepp = zepp();
        if (zepp != null) {
            zepp.armQuickPairWindow();
            refreshAutoResolution(false);
            refreshStatus();
        }
    }

    void recheckZeppLoopback() {
        if (discovery == null || !deviceMode().runsZepp()) return;
        ZeppLoopbackLink zepp = zepp();
        if (zepp == null) {
            open(ModuleRegistry.Wear.ZEPP_LOOPBACK);
            refreshStatus();
            return;
        }
        zepp.scheduleSelfCheck();
        refreshStatus();
    }

    boolean approveZeppPair() {
        ZeppLoopbackLink zepp = zepp();
        if (zepp == null) return false;
        boolean ok = zepp.approvePendingPair();
        refreshAutoResolution(false);
        refreshStatus();
        return ok;
    }

    boolean approveZeppPairWithSecret(String secret) {
        ZeppLoopbackLink zepp = zepp();
        if (zepp == null) return false;
        boolean ok = zepp.approvePendingPairWithSecret(secret);
        refreshAutoResolution(false);
        refreshStatus();
        return ok;
    }

    boolean denyZeppPair() {
        ZeppLoopbackLink zepp = zepp();
        if (zepp == null) return false;
        boolean ok = zepp.denyPendingPair();
        refreshAutoResolution(false);
        refreshStatus();
        return ok;
    }

    boolean denyZeppPairWithSecret(String secret) {
        ZeppLoopbackLink zepp = zepp();
        if (zepp == null) return false;
        boolean ok = zepp.denyPendingPairWithSecret(secret);
        refreshAutoResolution(false);
        refreshStatus();
        return ok;
    }

    void clearZeppWatch() {
        if (prefs == null) return;
        boolean versionCleared = WearVersionTracker.clearZeppVersion(WearVersionTracker.prefsStore(prefs));
        ZeppLoopbackLink zepp = zepp();
        if (zepp != null) {
            zepp.unpair();
            refreshAutoResolution(false);
            refreshStatus();
            if (versionCleared) onChange.run();
            return;
        }
        ZeppLoopbackLink.prefsTokenStore(prefs).clear();
        refreshAutoResolution(false);
        onChange.run();
    }

    String huaweiTargetSummary() {
        HuaweiWearEngineLink huawei = huawei();
        if (huawei != null) return huawei.targetSummary();
        return prefs.getString(HuaweiWearConfig.PREF_LAST_DEVICE_NAME, "").trim();
    }

    String huaweiStatus() {
        HuaweiWearEngineLink huawei = huawei();
        if (huawei != null) return huawei.status();
        return "";
    }

    boolean isHuaweiPermissionGranted() {
        HuaweiWearEngineLink huawei = huawei();
        return huawei != null && huawei.isPermissionGranted();
    }

    void probeHuaweiWatch(java.util.function.Consumer<String> result) {
        HuaweiWearEngineLink link = huawei();
        if (link == null) result.accept("请先选择华为运动手表");
        else link.probePhoneToWatch(result);
    }

    void reconnectHuaweiWatch() {
        HuaweiWearEngineLink huawei = huawei();
        if (huawei != null) {
            huawei.reconnect();
            refreshStatus();
        }
    }

    boolean enqueueHuaweiFile(WearTransport.Session session,
                              String fileName,
                              byte[] content,
                              Consumer<Boolean> callback) {
        HuaweiWearEngineLink huawei = huawei();
        if (huawei == null || session == null
                || session.transport() != ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE
                || !isCurrent(session)) {
            if (callback != null) callback.accept(false);
            return false;
        }
        return huawei.enqueueFileTransfer(session.node(), fileName, content, callback);
    }

    boolean isAuthorizing() {
        if (deviceMode().runsHuawei()) {
            HuaweiWearEngineLink huawei = huawei();
            return huawei != null && huawei.isAuthorizing();
        }
        XiaomiLink xiaomi = vela();
        return xiaomi != null && xiaomi.isAuthorizing();
    }

    boolean canAuthorize() {
        if (deviceMode().runsHuawei()) {
            HuaweiWearEngineLink huawei = huawei();
            return huawei != null && huawei.canAuthorize();
        }
        XiaomiLink xiaomi = vela();
        return xiaomi != null && xiaomi.canAuthorize();
    }

    void authorize() {
        if (deviceMode().runsHuawei()) {
            HuaweiWearEngineLink huawei = huawei();
            if (huawei != null) huawei.authorize();
            return;
        }
        XiaomiLink xiaomi = vela();
        if (xiaomi != null) xiaomi.authorize();
    }

    void start(boolean phoneVisible) {
        if (discovery != null) return;
        this.phoneVisibleHint = phoneVisible;
        recomputeResolution(true);
        WearDeviceMode mode = deviceMode();
        discovery = new WearDiscovery(mode == WearDeviceMode.AUTO
                && prefs != null && prefs.getBoolean(PREF_WATCH_ONLY_DETECTED, false));
        registerBluetoothTopologyReceiver();
        syncModeTransports(mode);
        if (mode == WearDeviceMode.AUTO && phoneVisible && discovery.prefersWatch()) startDiscoveryWindow();
        reconcileDiscovery();
    }

    private Handler topologyWorkerHandler() {
        Handler bg = BlueOsWatchLink.sharedWorkerHandler();
        return bg != null ? bg : main;
    }

    private void registerBluetoothTopologyReceiver() {
        if (context == null || btTopologyReceiver != null) return;
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        Handler scheduler = topologyWorkerHandler();
        BroadcastReceiver receiverInstance = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                scheduleDebouncedTopologyReeval();
            }
        };
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                if (scheduler != null) {
                    context.registerReceiver(
                            receiverInstance, filter, null, scheduler, Context.RECEIVER_EXPORTED);
                } else {
                    context.registerReceiver(receiverInstance, filter, Context.RECEIVER_EXPORTED);
                }
            } else {
                if (scheduler != null) {
                    context.registerReceiver(receiverInstance, filter, null, scheduler);
                } else {
                    context.registerReceiver(receiverInstance, filter);
                }
            }
            btTopologyReceiver = receiverInstance;
        } catch (RuntimeException ignored) {
        }
    }

    private void unregisterBluetoothTopologyReceiver() {
        if (context == null || btTopologyReceiver == null) return;
        try {
            context.unregisterReceiver(btTopologyReceiver);
        } catch (RuntimeException ignored) {
        }
        btTopologyReceiver = null;
        Handler scheduler = topologyWorkerHandler();
        if (scheduler != null) {
            scheduler.removeCallbacks(debouncedTopologyReeval);
        }
        if (main != null && main != scheduler) {
            main.removeCallbacks(debouncedTopologyReeval);
        }
    }

    private void scheduleDebouncedTopologyReeval() {
        Handler scheduler = topologyWorkerHandler();
        if (scheduler == null) return;
        scheduler.removeCallbacks(debouncedTopologyReeval);
        scheduler.postDelayed(debouncedTopologyReeval, BT_TOPOLOGY_DEBOUNCE_MS);
    }

    private void runBackgroundTopologyReeval() {
        Context ctx = context;
        if (ctx == null || discovery == null) return;
        if (!WearAutoModeResolver.canProbeEnvironment(ctx, true)) {
            if (main != null) {
                main.post(() -> {
                    if (discovery != null) refreshAutoResolution(false);
                });
            }
            return;
        }
        WearConnectionDiagnostics.AutoEnvironmentProbe probed =
                WearConnectionDiagnostics.collectAutoEnvironment(ctx);
        if (main != null) {
            main.post(() -> {
                if (discovery == null) return;
                lastEnvironmentProbe = probed;
                environmentProbedOnce = true;
                refreshAutoResolution(false);
            });
        }
    }

    private void syncModeTransports(WearDeviceMode mode) {
        if (mode.runsSpp()) open(ModuleRegistry.Wear.SPP);
        else close(ModuleRegistry.Wear.SPP);

        if (mode.runsBlueOs()) open(ModuleRegistry.Wear.BLUEOS_BLE);
        else close(ModuleRegistry.Wear.BLUEOS_BLE);

        if (mode.runsZepp()) open(ModuleRegistry.Wear.ZEPP_LOOPBACK);
        else close(ModuleRegistry.Wear.ZEPP_LOOPBACK);

        if (mode.runsHuawei()) open(ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE);
        else close(ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE);

        if (!mode.runsVela()) close(ModuleRegistry.Wear.VELA);
    }

    void discoverVela() {
        if (discovery == null || !deviceMode().runsVela()) return;
        XiaomiLink xiaomi = vela();
        if (xiaomi != null) {
            xiaomi.recheckParkedService();
        }
        if (!discovery.prefersWatch()) return;
        startDiscoveryWindow();
        queueDiscoveryUpdate();
    }

    void confirm(WearTransport.Session session) {
        if (!isCurrent(session)) return;
        Long inbound = sessionRegistry.lastInboundActivityFor(session);
        Long previous = confirmedAt.put(session, inbound == null ? -1L : inbound);
        if (previous != null) {
            if (session.transport() == ModuleRegistry.Wear.VELA && inbound != null
                    && inbound - previous > VELA_ACTIVE_SESSION_WINDOW_MS) {
                sessionRegistry.statusReplies.forget(session);
            }
            return;
        }
        if (active.get(session.transport()) instanceof BlueOsWatchLink blueOs) {
            blueOs.confirmApplication(session.node());
        }
        if (discovery != null) queueDiscoveryUpdate();
    }

    void attachSession(WearTransport.Session session, WearTransport transport) {
        if (transport != null) active.put(session.transport(), transport);
        sessions.put(new Device(session.transport(), session.node()), session);
    }

    private void startDiscoveryWindow() {
        if (main == null) return;
        discoveringVela = true;
        main.removeCallbacks(finishDiscovery);
        main.postDelayed(finishDiscovery, VELA_DISCOVERY_MS);
    }

    private void finishDiscovery() {
        discoveringVela = false;
        reconcileDiscovery();
    }

    private void queueDiscoveryUpdate() {
        if (main == null) return;
        main.removeCallbacks(reconcileDiscovery);
        main.post(reconcileDiscovery);
    }

    private void reconcileDiscovery() {
        if (discovery == null) return;
        WearDeviceMode mode = deviceMode();
        if (!mode.runsVela()) {
            close(ModuleRegistry.Wear.VELA);
            refreshStatus();
            return;
        }
        XiaomiLink xiaomi = vela();
        boolean watch = mode == WearDeviceMode.AUTO
                && (hasConfirmed(ModuleRegistry.Wear.SPP) || hasConfirmed(ModuleRegistry.Wear.BLUEOS_BLE));
        boolean velaReady = xiaomi != null && (hasConfirmed(ModuleRegistry.Wear.VELA) || xiaomi.hasVerifiedWearApp());
        boolean preferredWatch = discovery.prefersWatch();
        if (mode == WearDeviceMode.AUTO && discovery.updateConnections(watch, velaReady)) startDiscoveryWindow();
        if (mode == WearDeviceMode.AUTO && prefs != null && preferredWatch != discovery.prefersWatch()) {
            prefs.edit().putBoolean(PREF_WATCH_ONLY_DETECTED, discovery.prefersWatch()).apply();
        }
        boolean runVela = mode == WearDeviceMode.XIAOMI_VELA
                || discovery.shouldRunVela(discoveringVela, xiaomi != null && xiaomi.isAuthorizing());
        if (runVela && xiaomi == null) open(ModuleRegistry.Wear.VELA);
        else if (!runVela && xiaomi != null) close(ModuleRegistry.Wear.VELA);
        refreshStatus();
    }

    private boolean hasConfirmed(ModuleRegistry.Wear transport) {
        return confirmedAt.keySet().stream().anyMatch(session -> session.transport() == transport);
    }

    private void open(ModuleRegistry.Wear entry) {
        if (active.containsKey(entry)) return;
        long generation = ++connectionGeneration;
        generations.put(entry, generation);
        WearTransport transport = entry == ModuleRegistry.Wear.VELA ? xiaomiTransport : null;
        if (transport == null) transport = entry.open(context, main, (node, data) -> {
            if (!acceptTransportCallback(entry, generation)) return;
            deliverInbound(entry, node, data, SystemClock.elapsedRealtime());
        }, node -> {
            if (!acceptTransportCallback(entry, generation)) return;
            WearTransport.Session session = sessions.remove(new Device(entry, node));
            if (session != null) disconnect(session);
        }, () -> {
            if (!acceptTransportCallback(entry, generation)) return;
            refreshStatus();
            queueDiscoveryUpdate();
        }, diagnostics);
        active.put(entry, transport);
        if (transport instanceof XiaomiLink xiaomi) {
            xiaomiTransport = xiaomi;
            xiaomi.setDeviceMode(deviceMode());
            xiaomi.setPreferBluetoothWatch(discovery != null && discovery.prefersWatch());
            xiaomi.setPendingAutoLaunchGate(
                    () -> WearVersionTracker.consumeAutoLaunchPendingVela(WearVersionTracker.prefsStore(prefs)));
            xiaomi.setPendingAutoLaunchEntrySupplier(
                    () -> XiaomiLink.resolveAutoLaunchEntryPath(
                            isVelaLiteActive(),
                            xiaomi.connectedDevices(),
                            wearVersionSnapshot().pendingDeviceLabel()));
            xiaomi.setEmptyNodesDiagnosisSupplier(() -> WearConnectionDiagnostics.collectAndEvaluate(
                    context,
                    deviceMode(),
                    true,
                    XiaomiNodeDiscovery.Result.EMPTY,
                    "等待手环连接",
                    false,
                    false,
                    wearVersionSnapshot()));
        }
        transport.connect();
    }

    private boolean acceptTransportCallback(ModuleRegistry.Wear entry, long generation) {
        return entry == ModuleRegistry.Wear.VELA ? active.containsKey(entry)
                : generations.getOrDefault(entry, 0L) == generation;
    }

    private void close(ModuleRegistry.Wear entry) {
        if (!active.containsKey(entry)) return;
        generations.remove(entry);
        WearTransport transport = active.remove(entry);
        for (Device device : List.copyOf(sessions.keySet())) {
            if (device.transport() == entry) disconnect(sessions.remove(device));
        }
        transport.close();
    }

    WearSessionRegistry sessions() {
        return sessionRegistry;
    }

    static Set<WearTransport.Capability> capabilitiesOf(ModuleRegistry.Wear transport) {
        if (transport == null) return Set.of();
        return switch (transport) {
            case VELA -> Set.of(
                    WearTransport.Capability.VELA_AUTHORIZE,
                    WearTransport.Capability.THEME_SYNC,
                    WearTransport.Capability.BAND_DISPLAY);
            case SPP -> Set.of(
                    WearTransport.Capability.THEME_SYNC);
            case BLUEOS_BLE -> Set.of(
                    WearTransport.Capability.BLUEOS_TARGET_BINDING,
                    WearTransport.Capability.BAND_DISPLAY,
                    WearTransport.Capability.COMPACT_CONFIRM_ACK);
            case ZEPP_LOOPBACK -> Set.of(
                    WearTransport.Capability.ZEPP_PAIRING,
                    WearTransport.Capability.BAND_DISPLAY);
            case HUAWEI_WEAR_ENGINE -> Set.of(
                    WearTransport.Capability.HUAWEI_AUTHORIZE,
                    WearTransport.Capability.THEME_SYNC,
                    WearTransport.Capability.BAND_DISPLAY,
                    WearTransport.Capability.COMPACT_CONFIRM_ACK);
        };
    }

    static boolean supportsCapability(ModuleRegistry.Wear transport, WearTransport.Capability capability) {
        return capability != null && capabilitiesOf(transport).contains(capability);
    }

    private void disconnect(WearTransport.Session session) {
        sessionRegistry.onDisconnected(session);
        if (confirmedAt.remove(session) != null && discovery != null) queueDiscoveryUpdate();
        onDisconnect.accept(session);
    }

    void stop() {
        unregisterBluetoothTopologyReceiver();
        discovery = null;
        discoveringVela = false;
        if (main != null) {
            main.removeCallbacks(finishDiscovery);
            main.removeCallbacks(reconcileDiscovery);
        }
        for (ModuleRegistry.Wear entry : List.copyOf(active.keySet())) close(entry);
        sessionRegistry.clear();
        refreshStatus();
    }

    void deliverInbound(ModuleRegistry.Wear entry, String node, byte[] data, long nowElapsedMs) {
        Device device = new Device(entry, node);
        WearTransport.Session session = sessions.computeIfAbsent(device,
                ignored -> new WearTransport.Session(entry, node, ++sessionGeneration));
        sessionRegistry.recordInboundActivity(session, nowElapsedMs);
        receiver.accept(session, data);
    }

    boolean hasConfirmedSessions() {
        return !confirmedAt.isEmpty();
    }

    WearConnectionReview.Signal connectionSignal(WearDeviceMode mode, long nowElapsedMs) {
        WearTransport.Session match = null;
        long expiresAt = 0L;
        for (var entry : confirmedAt.entrySet()) {
            var session = entry.getKey();
            boolean selected = switch (session.transport()) {
                case VELA -> mode.runsVela();
                case SPP -> mode.runsSpp();
                case BLUEOS_BLE -> mode.runsBlueOs();
                case ZEPP_LOOPBACK -> mode.runsZepp();
                case HUAWEI_WEAR_ENGINE -> mode.runsHuawei();
            };
            if (!selected || !isCurrent(session)) continue;
            if (session.transport() == ModuleRegistry.Wear.VELA) {
                long last = entry.getValue();
                if (last < 0L || nowElapsedMs < last || nowElapsedMs - last > VELA_ACTIVE_SESSION_WINDOW_MS) continue;
                long expiry = last + VELA_ACTIVE_SESSION_WINDOW_MS + 1L;
                expiresAt = expiresAt == 0L ? expiry : Math.min(expiresAt, expiry);
            }
            if (match != null) {
                return new WearConnectionReview.Signal(mode, null, "", true, false,
                        WearStatusReplies.Phase.WAITING, expiresAt);
            }
            match = session;
        }
        if (match != null) {
            return new WearConnectionReview.Signal(mode, match.transport(), match.node(), false, true,
                    sessionRegistry.statusReplies.phase(match), expiresAt);
        }
        XiaomiLink xiaomi = vela();
        Set<String> nodes = mode.runsVela() && xiaomi != null ? xiaomi.visibleNodes() : Set.of();
        String node = "";
        if (mode.runsBlueOs() && hasBlueOsTarget()) {
            node = BlueOsWatchLink.logicalNodeId(prefs.getString(BlueOsWatchLink.PREF_ADDRESS, ""));
        } else if (mode.runsZepp()) {
            node = prefs.getString(ZeppLoopbackLink.PREF_NODE_ID, "").trim();
        }
        return WearConnectionReview.Signal.waiting(mode, velaNodeResult(), nodes, node);
    }

    boolean hasActiveWearSessions() {
        return hasActiveWearSessions(SystemClock.elapsedRealtime());
    }

    boolean hasActiveWearSessions(long nowElapsedMs) {
        for (WearTransport.Session session : confirmedAt.keySet()) {
            if (sessionRegistry.isActiveWearSession(session, nowElapsedMs)) {
                return true;
            }
        }
        return false;
    }

    Set<ModuleRegistry.Wear> confirmedTransports() {
        Set<ModuleRegistry.Wear> out = new HashSet<>();
        for (WearTransport.Session session : confirmedAt.keySet()) {
            out.add(session.transport());
        }
        return Set.copyOf(out);
    }

    WearVersionTracker.Snapshot wearVersionSnapshot() {
        return WearVersionTracker.resolve(
                WearVersionTracker.prefsStore(prefs),
                deviceMode(),
                confirmedTransports(),
                hasBlueOsTarget(),
                hasZeppTarget(),
                prefs != null && prefs.getBoolean(PREF_WATCH_ONLY_DETECTED, false));
    }

    boolean recordPendingWearInstall(ModuleRegistry.Wear transport,
                                     String version,
                                     boolean lite,
                                     String deviceLabel,
                                     long installedAtMs) {
        boolean changed = WearVersionTracker.recordPendingInstall(
                WearVersionTracker.prefsStore(prefs),
                transport,
                version,
                lite,
                deviceLabel,
                installedAtMs);
        if (changed) {
            refreshAutoResolution(false);
        }
        XiaomiLink xiaomi = vela();
        if (xiaomi != null && transport == ModuleRegistry.Wear.VELA) {
            xiaomi.tryLaunchPendingWearApp();
        }
        return changed;
    }

    boolean isVelaLiteActive() {
        return WearVersionTracker.isVelaLiteActive(
                WearVersionTracker.prefsStore(prefs),
                deviceMode(),
                confirmedTransports(),
                prefs != null && prefs.getBoolean(PREF_WATCH_ONLY_DETECTED, false));
    }

    boolean isBlueOsLiteActive() {
        return WearVersionTracker.isBlueOsLiteActive(
                WearVersionTracker.prefsStore(prefs),
                deviceMode(),
                hasBlueOsTarget());
    }

    void broadcastToWatchSpp(String frame) {
        for (WearTransport.Session session : List.copyOf(confirmedAt.keySet())) {
            if (session.transport() == ModuleRegistry.Wear.SPP) send(session, frame, ignored -> {});
        }
    }

    void broadcastConfig(WearConfig config, Consumer<WearTransport.Session> onDelivered) throws JSONException {
        Map<WearConfig.Target, BandMessage.EncodedFrame> frames = new EnumMap<>(WearConfig.Target.class);
        for (WearTransport.Session session : List.copyOf(confirmedAt.keySet())) {
            WearConfig.Target target = WearConfig.Target.forSession(session, sessionRegistry);
            BandMessage.EncodedFrame frame = frames.get(target);
            if (frame == null) {
                frame = config.encode(target);
                frames.put(target, frame);
            }
            sendFrame(session, frame, onDelivered == null ? null : () -> onDelivered.accept(session), ignored -> {});
        }
    }

    void sendFrame(WearTransport.Session session, BandMessage.EncodedFrame frame,
                   Runnable onComplete, Consumer<String> onFailure) {
        if (session.transport() != ModuleRegistry.Wear.BLUEOS_BLE || frame.includedTheme() == null) {
            send(session, frame.text(), onComplete, onFailure);
            return;
        }
        // send() suppresses completions from a superseded connection.
        send(session, frame.text(), () -> {
            sessionRegistry.recordBlueOsTheme(session, frame.includedTheme());
            if (onComplete != null) onComplete.run();
        }, onFailure);
    }

    void send(WearTransport.Session session, String text, Consumer<String> onFailure) {
        send(session, text, null, onFailure);
    }

    void send(WearTransport.Session session, String text, Runnable onComplete, Consumer<String> onFailure) {
        WearTransport transport = active.get(session.transport());
        if (transport == null || !isCurrent(session)) {
            onFailure.accept("not_connected");
            return;
        }
        transport.send(session.node(), text,
                () -> {
                    if (isCurrent(session) && onComplete != null) onComplete.run();
                },
                reason -> {
                    if (isCurrent(session)) onFailure.accept(reason);
                });
    }

    boolean isBlueOsDynamicMtuActive() {
        BlueOsWatchLink blueOs = blueOs();
        return blueOs != null && blueOs.isDynamicMtuConfirmed();
    }

    boolean isCurrent(WearTransport.Session session) {
        return session.equals(sessions.get(new Device(session.transport(), session.node())));
    }

    private XiaomiLink vela() { return (XiaomiLink) active.get(ModuleRegistry.Wear.VELA); }

    private BlueOsWatchLink blueOs() { return (BlueOsWatchLink) active.get(ModuleRegistry.Wear.BLUEOS_BLE); }

    private ZeppLoopbackLink zepp() { return (ZeppLoopbackLink) active.get(ModuleRegistry.Wear.ZEPP_LOOPBACK); }

    private HuaweiWearEngineLink huawei() { return (HuaweiWearEngineLink) active.get(ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE); }

    private void refreshStatus() {
        XiaomiLink xiaomi = vela();
        BluetoothWatchLink watch = (BluetoothWatchLink) active.get(ModuleRegistry.Wear.SPP);
        BlueOsWatchLink blueOs = blueOs();
        ZeppLoopbackLink zepp = zepp();
        HuaweiWearEngineLink huawei = huawei();
        String x = xiaomi == null ? "通信服务未启动" : xiaomi.status();
        boolean sppConnected = watch != null && watch.isConnected();
        boolean blueConnected = blueOs != null && blueOs.isConnected();
        boolean zeppConnected = zepp != null && zepp.isConnected();
        boolean huaweiConnected = huawei != null && huawei.isConnected();
        boolean btConnected = sppConnected || blueConnected || zeppConnected || huaweiConnected;
        boolean preferBluetoothWatch = discovery != null && discovery.prefersWatch();
        if (xiaomi != null) xiaomi.setPreferBluetoothWatch(preferBluetoothWatch);
        String bluetooth;
        if (huawei != null && watch == null && blueOs == null && zepp == null) {
            bluetooth = huawei.status();
        } else if (zepp != null && watch == null && blueOs == null) {
            bluetooth = zepp.status();
        } else if (blueConnected) {
            bluetooth = blueOs.status();
        } else if (zeppConnected) {
            bluetooth = zepp.status();
        } else if (huaweiConnected) {
            bluetooth = huawei.status();
        } else {
            bluetooth = watch == null ? "" : watch.status();
            if (bluetooth.isEmpty() && blueOs != null && blueOs.hasTarget()) {
                bluetooth = blueOs.status();
            } else if (bluetooth.isEmpty() && zepp != null) {
                bluetooth = zepp.status();
            } else if (bluetooth.isEmpty() && huawei != null) {
                bluetooth = huawei.status();
            }
        }
        boolean velaParked = xiaomi != null && xiaomi.isParkedWithoutService();
        String combined = resolveCombinedStatus(
                x,
                xiaomi == null || velaParked,
                bluetooth,
                watch != null || blueOs != null || zepp != null || huawei != null,
                blueOs != null && watch == null && zepp == null && huawei == null,
                btConnected,
                preferBluetoothWatch);
        String blueStatus = blueOs == null ? "" : blueOs.status();
        String zStatus = zepp == null ? "" : zepp.status();
        String hStatus = huawei == null ? "" : huawei.status();
        boolean zPending = zepp != null && zepp.hasPendingPair();
        boolean zQuick = zepp != null && zepp.isQuickPairArmed();
        boolean zListening = zepp != null && zepp.isListening();
        List<String> devices = new ArrayList<>();
        for (WearTransport transport : active.values()) devices.addAll(transport.connectedDevices());
        boolean canAuthorize = canAuthorize();
        boolean authorizing = isAuthorizing();
        XiaomiNodeDiscovery.Result nodeResult = velaNodeResult();
        if (nodeResult != lastNodeResult && nodeResult == XiaomiNodeDiscovery.Result.VISIBLE) {
            recomputeResolution(false);
        }
        if (combined.equals(lastStatus)
                && nodeResult == lastNodeResult
                && blueStatus.equals(lastBlueOsStatus)
                && zStatus.equals(lastZeppStatus)
                && hStatus.equals(lastHuaweiStatus)
                && zPending == lastZeppPendingPair
                && zQuick == lastZeppQuickPairArmed
                && zListening == lastZeppListening
                && devices.equals(connectedDevices)
                && canAuthorize == lastCanAuthorize
                && authorizing == lastAuthorizing) {
            return;
        }
        lastStatus = combined;
        lastNodeResult = nodeResult;
        lastBlueOsStatus = blueStatus;
        lastZeppStatus = zStatus;
        lastHuaweiStatus = hStatus;
        lastZeppPendingPair = zPending;
        lastZeppQuickPairArmed = zQuick;
        lastZeppListening = zListening;
        connectedDevices = List.copyOf(devices);
        lastCanAuthorize = canAuthorize;
        lastAuthorizing = authorizing;
        if (onChange != null) onChange.run();
    }

    static String resolveCombinedStatus(String xiaomiStatus,
                                        boolean velaInactiveOrParked,
                                        String bluetoothStatus,
                                        boolean hasBluetoothTransport,
                                        boolean blueOsOnly,
                                        boolean bluetoothConnected,
                                        boolean preferBluetoothWatch) {
        if (velaInactiveOrParked && hasBluetoothTransport) {
            String b = bluetoothStatus == null ? "" : bluetoothStatus;
            if (!b.isEmpty()) return b;
            return blueOsOnly ? "请在下方选择已配对的蓝河手表" : "等待手表重连（蓝牙直连）";
        }
        return combineStatus(xiaomiStatus, bluetoothStatus, bluetoothConnected,
                hasBluetoothTransport && preferBluetoothWatch);
    }

    static String combineStatus(String xiaomiStatus, String bluetoothStatus, boolean bluetoothConnected) {
        return combineStatus(xiaomiStatus, bluetoothStatus, bluetoothConnected, false);
    }

    static String combineStatus(String xiaomiStatus, String bluetoothStatus,
                                boolean bluetoothConnected, boolean preferBluetoothWatch) {
        String x = xiaomiStatus == null ? "" : xiaomiStatus;
        String b = bluetoothStatus == null ? "" : bluetoothStatus;
        if (b.startsWith("蓝牙直连不可用：") || b.startsWith("蓝河直连不可用：")
                || b.startsWith("华米本地通信不可用：") || b.startsWith("华为穿戴连接异常：")) {
            return b + (x.isEmpty() || x.equals("通信服务未启动") ? "" : "；" + x);
        }
        if (bluetoothConnected && !b.isEmpty()) {
            if (x.equals("已收到手环消息")) return "已收到穿戴设备消息";
            if (!x.startsWith("手环已连接，等待打开")) return b;
        }
        if (preferBluetoothWatch && !x.equals("已收到手环消息") && !x.startsWith("手环已连接，等待打开")) {
            return x.equals("通信服务未启动") ? x : "等待手表重连（蓝牙直连）";
        }
        if ("等待手环连接".equals(x) && "等待手表连接（蓝牙直连）".equals(b)) {
            return "等待穿戴连接（小米运动健康 / 蓝牙手表）";
        }
        if (!b.isEmpty() && (x.equals("通信服务未启动") || x.equals("正在连接小米运动健康")
                || x.equals("等待小米运动健康连接") || x.equals("等待手环连接") || x.equals("无法启动小米通信 SDK"))) {
            return b;
        }
        return x;
    }
}
