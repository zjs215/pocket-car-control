package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

final class WearLink {
    static final String PREF_DEVICE_MODE = "wearDeviceMode";
    private static final String PREF_WATCH_ONLY_DETECTED = "wearAutoWatchDetected";
    private static final long VELA_DISCOVERY_MS = 30_000;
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
    private final Set<WearTransport.Session> confirmedSessions = new HashSet<>();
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

    WearDeviceMode deviceMode() {
        return WearDeviceMode.resolve(
                prefs.getString(PREF_DEVICE_MODE, ""),
                hasBlueOsTarget(),
                hasZeppTarget(),
                prefs.getBoolean(PREF_WATCH_ONLY_DETECTED, false)
        );
    }

    void setDeviceMode(WearDeviceMode mode, boolean phoneVisible) {
        WearDeviceMode target = mode == null ? WearDeviceMode.AUTO : mode;
        prefs.edit().putString(PREF_DEVICE_MODE, target.id).apply();
        if (discovery != null) {
            if (xiaomiTransport != null) xiaomiTransport.setDeviceMode(target);
            if (target == WearDeviceMode.XIAOMI_VELA) {
                discovery = new WearDiscovery(false);
            } else if (target == WearDeviceMode.AUTO) {
                discovery = new WearDiscovery(prefs.getBoolean(PREF_WATCH_ONLY_DETECTED, false));
                if (phoneVisible && discovery.prefersWatch()) startDiscoveryWindow();
            } else {
                discoveringVela = false;
                main.removeCallbacks(finishDiscovery);
            }
            syncModeTransports(target);
            reconcileDiscovery();
        } else {
            onChange.run();
        }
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
        // AUTO can park Vela while another channel is active. The retained transport keeps
        // the service metadata but drops its live nodes and listeners on close.
        return formatDiagnosticSummary(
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
        return !prefs.getString(BlueOsWatchLink.PREF_ADDRESS, "").trim().isEmpty();
    }

    String blueOsTargetSummary() {
        BlueOsWatchLink blueOs = blueOs();
        if (blueOs != null) return blueOs.targetSummary();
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
        String previousAddress = prefs.getString(BlueOsWatchLink.PREF_ADDRESS, "").trim();
        String nextAddress = address == null ? "" : address.trim();
        boolean versionCleared = WearVersionTracker.clearBlueOsIfTargetChanged(
                WearVersionTracker.prefsStore(prefs), previousAddress, nextAddress);
        BlueOsWatchLink blueOs = blueOs();
        if (blueOs != null) {
            blueOs.bindTarget(address, name);
            refreshStatus();
            if (versionCleared) onChange.run();
            return;
        }
        prefs.edit()
                .putString(BlueOsWatchLink.PREF_ADDRESS, nextAddress)
                .putString(BlueOsWatchLink.PREF_NAME, name == null ? "" : name.trim())
                .apply();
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
        BlueOsWatchLink blueOs = blueOs();
        if (blueOs != null) {
            blueOs.onHostUiForeground();
        }
    }

    boolean hasZeppTarget() {
        return !prefs.getString(ZeppLoopbackLink.PREF_TOKEN, "").trim().isEmpty();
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
        refreshStatus();
        return ok;
    }

    boolean approveZeppPairWithSecret(String secret) {
        ZeppLoopbackLink zepp = zepp();
        if (zepp == null) return false;
        boolean ok = zepp.approvePendingPairWithSecret(secret);
        refreshStatus();
        return ok;
    }

    boolean denyZeppPair() {
        ZeppLoopbackLink zepp = zepp();
        if (zepp == null) return false;
        boolean ok = zepp.denyPendingPair();
        refreshStatus();
        return ok;
    }

    boolean denyZeppPairWithSecret(String secret) {
        ZeppLoopbackLink zepp = zepp();
        if (zepp == null) return false;
        boolean ok = zepp.denyPendingPairWithSecret(secret);
        refreshStatus();
        return ok;
    }

    void clearZeppWatch() {
        boolean versionCleared = WearVersionTracker.clearZeppVersion(WearVersionTracker.prefsStore(prefs));
        ZeppLoopbackLink zepp = zepp();
        if (zepp != null) {
            zepp.unpair();
            refreshStatus();
            if (versionCleared) onChange.run();
            return;
        }
        ZeppLoopbackLink.prefsTokenStore(prefs).clear();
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
        WearDeviceMode mode = deviceMode();
        discovery = new WearDiscovery(mode == WearDeviceMode.AUTO && prefs.getBoolean(PREF_WATCH_ONLY_DETECTED, false));
        syncModeTransports(mode);
        if (mode == WearDeviceMode.AUTO && phoneVisible && discovery.prefersWatch()) startDiscoveryWindow();
        reconcileDiscovery();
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
        if (!isCurrent(session) || !confirmedSessions.add(session)) return;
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
        discoveringVela = true;
        main.removeCallbacks(finishDiscovery);
        main.postDelayed(finishDiscovery, VELA_DISCOVERY_MS);
    }

    private void finishDiscovery() {
        discoveringVela = false;
        reconcileDiscovery();
    }

    private void queueDiscoveryUpdate() {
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
        if (mode == WearDeviceMode.AUTO && preferredWatch != discovery.prefersWatch()) {
            prefs.edit().putBoolean(PREF_WATCH_ONLY_DETECTED, discovery.prefersWatch()).apply();
        }
        boolean runVela = mode == WearDeviceMode.XIAOMI_VELA
                || discovery.shouldRunVela(discoveringVela, xiaomi != null && xiaomi.isAuthorizing());
        if (runVela && xiaomi == null) open(ModuleRegistry.Wear.VELA);
        else if (!runVela && xiaomi != null) close(ModuleRegistry.Wear.VELA);
        refreshStatus();
    }

    private boolean hasConfirmed(ModuleRegistry.Wear transport) {
        return confirmedSessions.stream().anyMatch(session -> session.transport() == transport);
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
        // XiaomiLink owns its callback generation and survives mode changes while its SDK unregister completes.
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
        if (confirmedSessions.remove(session) && discovery != null) queueDiscoveryUpdate();
        onDisconnect.accept(session);
    }

    void stop() {
        discovery = null;
        discoveringVela = false;
        main.removeCallbacks(finishDiscovery);
        main.removeCallbacks(reconcileDiscovery);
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
        return !confirmedSessions.isEmpty();
    }

    boolean hasActiveWearSessions() {
        return hasActiveWearSessions(SystemClock.elapsedRealtime());
    }

    boolean hasActiveWearSessions(long nowElapsedMs) {
        for (WearTransport.Session session : confirmedSessions) {
            if (sessionRegistry.isActiveWearSession(session, nowElapsedMs)) {
                return true;
            }
        }
        return false;
    }

    Set<ModuleRegistry.Wear> confirmedTransports() {
        Set<ModuleRegistry.Wear> out = new HashSet<>();
        for (WearTransport.Session session : confirmedSessions) {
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
                prefs.getBoolean(PREF_WATCH_ONLY_DETECTED, false));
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
                prefs.getBoolean(PREF_WATCH_ONLY_DETECTED, false));
    }

    boolean isBlueOsLiteActive() {
        return WearVersionTracker.isBlueOsLiteActive(
                WearVersionTracker.prefsStore(prefs),
                deviceMode(),
                hasBlueOsTarget());
    }

    static boolean supportsConfigBroadcast(ModuleRegistry.Wear transport) {
        return transport == ModuleRegistry.Wear.VELA
                || transport == ModuleRegistry.Wear.SPP
                || transport == ModuleRegistry.Wear.BLUEOS_BLE
                || transport == ModuleRegistry.Wear.ZEPP_LOOPBACK
                || transport == ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE;
    }

    void broadcastConfig(String payload) {
        broadcastConfig(ignored -> payload);
    }

    void broadcastConfig(Function<ModuleRegistry.Wear, String> payloadByTransport) {
        if (payloadByTransport == null) return;
        Map<ModuleRegistry.Wear, String> cache = new EnumMap<>(ModuleRegistry.Wear.class);
        broadcastConfigBySession(session -> cache.computeIfAbsent(session.transport(), payloadByTransport));
    }

    void broadcastConfigBySession(Function<WearTransport.Session, String> payloadBySession) {
        broadcastConfigBySession(payloadBySession, null);
    }

    void broadcastConfigBySession(Function<WearTransport.Session, String> payloadBySession,
                                  Consumer<WearTransport.Session> onDelivered) {
        if (payloadBySession == null) return;
        for (WearTransport.Session session : List.copyOf(confirmedSessions)) {
            if (!supportsConfigBroadcast(session.transport())) continue;
            String payload = payloadBySession.apply(session);
            if (payload != null && !payload.isEmpty()) {
                send(session, payload,
                        onDelivered == null ? null : () -> onDelivered.accept(session),
                        ignored -> {});
            }
        }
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
        onChange.run();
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
