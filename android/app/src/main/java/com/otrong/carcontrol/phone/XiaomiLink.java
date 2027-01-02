package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import com.xiaomi.xms.wearable.Wearable;
import com.xiaomi.xms.wearable.auth.AuthApi;
import com.xiaomi.xms.wearable.auth.Permission;
import com.xiaomi.xms.wearable.message.MessageApi;
import com.xiaomi.xms.wearable.message.OnMessageReceivedListener;
import com.xiaomi.xms.wearable.node.Node;
import com.xiaomi.xms.wearable.node.NodeApi;
import com.xiaomi.xms.wearable.service.OnServiceConnectionListener;
import com.xiaomi.xms.wearable.service.ServiceApi;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

final class XiaomiLink implements WearTransport {
    private static final String TAG = "XiaomiLink";
    private static final String SERVICE_ACTION = "com.xiaomi.wearable.XMS_WEARABLE_SERVICE";
    private static final String MI_HEALTH_PACKAGE = "com.mi.health";
    private static final String LEGACY_WEARABLE_PACKAGE = "com.xiaomi.wearable";
    static final String LEGACY_TIMEOUT_DETAIL = "IllegalStateException: 小米运动健康服务未返回设备列表";
    private static final long AUTHORIZE_TIMEOUT_MS = 15_000;
    static final long NODE_POLL_MS = 5_000;
    static final long SCREEN_OFF_NODE_POLL_MS = 60_000;
    static final long STEADY_INTERACTIVE_NODE_POLL_MS = 60_000;
    static final long STEADY_SCREEN_OFF_POLL_PAUSED_MS = -1L;
    static final long MISSING_WEAR_APP_COOLDOWN_MS = 5 * 60_000L;
    static final long TRANSIENT_EMPTY_NODES_CONFIRM_DELAY_MS = 1_500L;
    static final long EMPTY_NODES_DIAG_COOLDOWN_MS = 3 * 60_000L;

    record EmptyNodesLogDecision(
            boolean emitLog,
            String nextSignature,
            long nextLoggedElapsedMs,
            int nextSuppressedCount,
            int mergedFlapCount) {}

    static boolean shouldDeferTransientEmptyNodesDisconnect(
            boolean currentEmpty,
            boolean hadConnectedNodes,
            boolean listenerActive,
            boolean serviceBound,
            boolean explicitAclDisconnected,
            boolean alreadyDeferredOnce) {
        return currentEmpty
                && hadConnectedNodes
                && listenerActive
                && serviceBound
                && !explicitAclDisconnected
                && !alreadyDeferredOnce;
    }

    static EmptyNodesLogDecision evaluateEmptyNodesLogThrottle(
            String signature,
            String lastLoggedSignature,
            long lastLoggedElapsedMs,
            long nowElapsedMs,
            int priorSuppressedCount) {
        String safeSig = (signature == null || signature.trim().isEmpty()) ? "DEFAULT_EMPTY" : signature.trim();
        String prevSig = lastLoggedSignature == null ? "" : lastLoggedSignature;
        boolean sameSig = safeSig.equals(prevSig);
        boolean withinCooldown = sameSig
                && lastLoggedElapsedMs >= 0L
                && nowElapsedMs >= lastLoggedElapsedMs
                && (nowElapsedMs - lastLoggedElapsedMs) < EMPTY_NODES_DIAG_COOLDOWN_MS;
        if (withinCooldown) {
            return new EmptyNodesLogDecision(
                    false, prevSig, lastLoggedElapsedMs, priorSuppressedCount + 1, 0);
        }
        int merged = sameSig ? Math.max(0, priorSuppressedCount) : 0;
        return new EmptyNodesLogDecision(true, safeSig, nowElapsedMs, 0, merged);
    }
    private static final long NODE_REPLY_TIMEOUT_MS = 10_000;
    private static final long MAX_IDLE_POLL_MS = 60_000;
    private static final long LISTENER_TIMEOUT_MS = 12_000;
    static final int MAX_RETIRE_FAILURES = 2;

    enum ListenerRemovalDisposition {
        CLEAN_RELEASE,
        FORCE_RELEASE,
        FORCE_RELEASE_AND_REBIND,
        RETRY_LATER
    }

    record ProbeDecision(Availability availability, String environmentSummary,
                         boolean emitMissingWarning, boolean startSdkPolling, String parkedStatus) {}

    private record Registration(String node, Object token, OnMessageReceivedListener callback) {}

    private final Context context;
    private final Handler main;
    private final Receiver receiver;
    private final Consumer<String> onDisconnect;
    private final Runnable onChange;
    private final DiagnosticSink diagnostics;
    private final XiaomiNodeDiscovery discovery = new XiaomiNodeDiscovery();
    private final Set<String> connected = new HashSet<>();
    private final Set<String> permissionNeeded = new HashSet<>();
    private final XiaomiNodeDiscovery.Checks permissionChecks = new XiaomiNodeDiscovery.Checks();
    private final XiaomiNodeDiscovery.Checks installChecks = new XiaomiNodeDiscovery.Checks();
    private final Set<String> checkedWearApp = new HashSet<>();
    private final Set<String> verifiedWearApps = new HashSet<>();
    private final Set<String> missingWearApps = new HashSet<>();
    private final Map<String, Long> missingWearAppCooldownUntilMs = new HashMap<>();
    private final Set<OnMessageReceivedListener> ownedCallbacks = Collections.newSetFromMap(new WeakHashMap<>());
    private final Runnable poll = this::poll;
    private final Runnable nodePollTimeout = this::onNodePollTimeout;
    private final Runnable authorizeTimeout = this::onAuthorizeTimeout;
    private final Runnable listenerTimeout = this::onListenerTimeout;
    private final OnServiceConnectionListener serviceListener = new OnServiceConnectionListener() {
        @Override public void onServiceConnected() {
            main.post(() -> {
                if (!active || parkedWithoutService) return;
                bindWaitTimedOut = false;
                discovery.beginQuery();
                missingWearAppCooldownUntilMs.clear();
                invalidateNodePoll();
                diagnostics.log("小米穿戴服务已绑定", environmentSummary, false);
                idlePollMs = NODE_POLL_MS;
                schedulePoll(0);
            });
        }

        @Override public void onServiceDisconnected() {
            main.post(() -> {
                if (!active || parkedWithoutService) return;
                invalidateServiceSession();
                if (shouldEmitPollWarning(deviceMode, preferBluetoothWatch, everConnectedNode)) {
                    diagnostics.log("小米穿戴服务连接断开", "小米运动健康服务可能被系统回收或重启", true);
                }
                schedulePoll(NODE_POLL_MS);
            });
        }
    };

    private MessageApi messages;
    private Registration listener;
    private Registration lostServiceListener;
    private Registration retiredListener;
    private int listenerOperation;
    private boolean listenerPending;
    private boolean listenerReady;
    private boolean listenerRetiring;
    private int retireFailures;
    private boolean immediateSlotClearRetried;
    private long listenerRetryAt;
    private String lastListenerError = "";
    private String lastResetDetail = "";
    private NodeApi nodes;
    private AuthApi auth;
    private final BroadcastReceiver interactiveReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context ignored, Intent intent) {
            String action = intent == null ? "" : intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                screenInteractive = false;
                if (active && !parkedWithoutService && isSteadyState()) {
                    main.removeCallbacks(poll);
                }
            } else if (Intent.ACTION_SCREEN_ON.equals(action)
                    || BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)
                    || BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)) {
                if (Intent.ACTION_SCREEN_ON.equals(action)) screenInteractive = true;
                if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
                    lastBroadcastWasAclDisconnect = false;
                    clearMissingWearAppCooldowns(checkedWearApp, verifiedWearApps, missingWearAppCooldownUntilMs);
                } else if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)) {
                    lastBroadcastWasAclDisconnect = true;
                }
                if (active && !parkedWithoutService) {
                    if (isServiceBound()) {
                        long nextMs = targetNodePollMs(
                                screenInteractive, true, listenerReady, listenerRetiring, isAuthorizing());
                        idlePollMs = nextMs > 0L ? nextMs : SCREEN_OFF_NODE_POLL_MS;
                        schedulePoll(0);
                    } else if (shouldTriggerImmediateRecheckOnBroadcast(action, false)) {
                        requestServiceBindIfNeeded();
                    }
                }
            }
        }
    };

    private ServiceApi serviceApi;
    private boolean serviceListenerRegistered;
    private boolean interactiveReceiverRegistered;
    private boolean screenInteractive = true;
    private boolean active;
    private XiaomiNodeDiscovery.PermissionRequest pendingAuthorization;
    private int generation;
    private int pollSequence;
    private int lastPollResult;
    private long idlePollMs = NODE_POLL_MS;
    private String status = "通信服务未启动";
    private String environmentSummary = "未检查";
    private String lastPollError = "";
    private String lastCheckError = "";
    private String lastNodeSignature = "";
    private List<String> connectedDevices = List.of();
    private String lastEmptyNodesSignature = "";
    private boolean pendingTransientEmptyConfirm;
    private boolean lastBroadcastWasAclDisconnect;
    private long lastEmptyNodesLoggedElapsedMs = -1L;
    private int suppressedEmptyNodesDiagCount;
    static final String VELA_ENTRY_PATH = "/garage";
    static final String VELA_ROUND_LITE_ENTRY_PATH = "/round";
    private boolean preferBluetoothWatch;
    private BooleanSupplier pendingAutoLaunchGate = () -> false;
    private Supplier<String> pendingAutoLaunchEntrySupplier = () -> VELA_ENTRY_PATH;
    private Supplier<WearConnectionDiagnostics.Diagnosis> emptyNodesDiagnosisSupplier;
    private WearDeviceMode deviceMode = WearDeviceMode.AUTO;
    private boolean parkedWithoutService;
    private boolean bindWaitTimedOut;
    private boolean everConnectedNode;

    XiaomiLink(Context context, Handler main, Receiver receiver, Consumer<String> onDisconnect,
               Runnable onChange, DiagnosticSink diagnostics) {
        this.context = context;
        this.main = main;
        this.receiver = receiver;
        this.onDisconnect = onDisconnect;
        this.onChange = onChange;
        this.diagnostics = diagnostics == null ? (title, detail, warning) -> {} : diagnostics;
    }

    void setPreferBluetoothWatch(boolean prefer) {
        this.preferBluetoothWatch = prefer;
    }

    void setPendingAutoLaunchGate(BooleanSupplier gate) {
        this.pendingAutoLaunchGate = gate == null ? () -> false : gate;
    }

    void setPendingAutoLaunchEntrySupplier(Supplier<String> supplier) {
        this.pendingAutoLaunchEntrySupplier = supplier == null ? () -> VELA_ENTRY_PATH : supplier;
    }

    static String resolveAutoLaunchEntryPath(
            boolean velaLiteActive,
            List<String> connectedDeviceLabels,
            String pendingDeviceLabel) {
        if (!velaLiteActive) {
            return VELA_ENTRY_PATH;
        }
        if (isRoundVelaDeviceLabel(pendingDeviceLabel)) {
            return VELA_ROUND_LITE_ENTRY_PATH;
        }
        if (connectedDeviceLabels != null) {
            for (String label : connectedDeviceLabels) {
                if (isRoundVelaDeviceLabel(label)) {
                    return VELA_ROUND_LITE_ENTRY_PATH;
                }
            }
        }
        return VELA_ENTRY_PATH;
    }

    private static boolean isRoundVelaDeviceLabel(String label) {
        if (label == null || label.trim().isEmpty()) {
            return false;
        }
        com.otrong.carcontrol.wear.WearDeviceClassifier.Classification cls =
                com.otrong.carcontrol.wear.WearDeviceClassifier.classify(label);
        return cls.ecosystem() == com.otrong.carcontrol.wear.WearDeviceClassifier.Ecosystem.XIAOMI_VELA
                && cls.screenFormFactor() == com.otrong.carcontrol.wear.WearDeviceClassifier.ScreenFormFactor.ROUND;
    }

    void setEmptyNodesDiagnosisSupplier(Supplier<WearConnectionDiagnostics.Diagnosis> supplier) {
        this.emptyNodesDiagnosisSupplier = supplier;
    }

    void tryLaunchPendingWearApp() {
        if (!active || nodes == null) return;
        if (listener != null && !verifiedWearApps.contains(listener.node())) {
            missingWearAppCooldownUntilMs.remove(listener.node());
            checkWearAppInstalled(listener.node(), generation);
            return;
        }
        if (!listenerReady || listener == null) return;
        String nodeId = listener.node();
        if (!connected.contains(nodeId) || !verifiedWearApps.contains(nodeId)) return;
        if (!pendingAutoLaunchGate.getAsBoolean()) return;
        int requestGeneration = generation;
        String targetEntry = pendingAutoLaunchEntrySupplier.get();
        final String entryPath = (targetEntry == null || targetEntry.isEmpty()) ? VELA_ENTRY_PATH : targetEntry;
        try {
            nodes.launchWearApp(nodeId, entryPath)
                    .addOnSuccessListener(ignored -> main.post(() -> {
                        if (!active || generation != requestGeneration) return;
                        diagnostics.log("已自动唤起穿戴端同步新版本",
                                "目标节点 " + WearDiagnostics.formatNodeLabel(nodeId, "") + " · " + entryPath,
                                false);
                    }))
                    .addOnFailureListener(ignored -> {
                        if (VELA_ROUND_LITE_ENTRY_PATH.equals(entryPath)) {
                            main.post(() -> fallbackLaunchDefaultGarage(nodeId, requestGeneration));
                        }
                    });
        } catch (RuntimeException ignored) {
        }
    }

    private void fallbackLaunchDefaultGarage(String nodeId, int requestGeneration) {
        if (!active || nodes == null || generation != requestGeneration || !connected.contains(nodeId)) {
            return;
        }
        try {
            nodes.launchWearApp(nodeId, VELA_ENTRY_PATH)
                    .addOnSuccessListener(ignored -> main.post(() -> {
                        if (!active || generation != requestGeneration) return;
                        diagnostics.log("已自动唤起穿戴端同步新版本",
                                "目标节点 " + WearDiagnostics.formatNodeLabel(nodeId, "") + " · " + VELA_ENTRY_PATH,
                                false);
                    }))
                    .addOnFailureListener(ignored -> {});
        } catch (RuntimeException ignored) {
        }
    }

    boolean isParkedWithoutService() {
        return active && parkedWithoutService;
    }

    void setDeviceMode(WearDeviceMode mode) {
        WearDeviceMode next = mode == null ? WearDeviceMode.AUTO : mode;
        if (this.deviceMode == next) return;
        this.deviceMode = next;
        if (!active) return;
        if (parkedWithoutService) {
            parkedWithoutService = false;
            startSdkSession();
        } else if (next == WearDeviceMode.AUTO
                && resolveWearableServicePackage(context.getPackageManager()).isEmpty()) {
            teardownSdkSession();
            parkedWithoutService = true;
            setStatus("通信服务未启动");
        } else if (next == WearDeviceMode.XIAOMI_VELA && !isServiceBound()) {
            // Re-arm bind diagnostics when the user explicitly switches to Xiaomi Vela mode.
            lastPollError = "";
            if (bindWaitTimedOut) restartSdkBinding();
            else schedulePoll(0);
        }
    }

    void recheckParkedService() {
        if (!active) return;
        clearMissingWearAppCooldowns(checkedWearApp, verifiedWearApps, missingWearAppCooldownUntilMs);
        if (parkedWithoutService) {
            ProbeDecision decision = runProbe();
            if (decision.startSdkPolling()) {
                parkedWithoutService = false;
                startSdkSessionAfterProbe();
            }
            return;
        }
        if (isServiceBound()) {
            schedulePoll(0);
        } else if (bindWaitTimedOut) {
            // Only an explicit foreground recheck revives a timed-out bind. SDK 1.4 can
            // leave its binding flag set indefinitely when no service callback arrives.
            restartSdkBinding();
        } else {
            requestServiceBindIfNeeded();
        }
    }

    @Override public String status() {
        return status;
    }

    @Override public List<String> connectedDevices() {
        return connectedDevices;
    }

    String environmentSummary() {
        String summary = environmentSummary + " · " + discovery.summary();
        if (nodeResult() != XiaomiNodeDiscovery.Result.VISIBLE) return summary;
        String rpk = !verifiedWearApps.isEmpty() ? "已确认" : missingWearApps.isEmpty() ? "待检查" : "未确认";
        String listening = listenerRetiring ? "清理中" : listenerReady ? "就绪" : listenerPending ? "注册中" : "未注册";
        return summary + " · RPK=" + rpk + " · 消息监听=" + listening;
    }

    XiaomiNodeDiscovery.Result nodeResult() { return discovery.result(); }

    Set<String> visibleNodes() { return Set.copyOf(connected); }

    boolean isAuthorizing() {
        return active && pendingAuthorization != null;
    }

    boolean hasVerifiedWearApp() { return !verifiedWearApps.isEmpty(); }

    boolean canAuthorize() {
        return active && listener == null && !permissionNeeded.isEmpty() && pendingAuthorization == null;
    }

    void authorize() {
        if (!canAuthorize()) return;
        String node = permissionNeeded.iterator().next();
        var request = new XiaomiNodeDiscovery.PermissionRequest(node, generation);
        pendingAuthorization = request;
        permissionChecks.cancel(node);
        main.removeCallbacks(authorizeTimeout);
        main.postDelayed(authorizeTimeout, AUTHORIZE_TIMEOUT_MS);
        setStatus("请在小米运动健康中确认设备授权");
        diagnostics.log("发起小米设备授权", "目标节点 " + WearDiagnostics.formatNodeLabel(node, ""), false);
        try {
            auth.requestPermission(node, Permission.DEVICE_MANAGER)
                    .addOnSuccessListener(granted -> main.post(() -> {
                        if (!consumeAuthorization(request)) return;
                        List<String> grantedNames = new ArrayList<>();
                        boolean hasDeviceManager = false;
                        if (granted != null) {
                            for (Permission item : granted) {
                                if (item == null || item.getName() == null) continue;
                                grantedNames.add(item.getName());
                                if (Permission.DEVICE_MANAGER.getName().equals(item.getName())) {
                                    hasDeviceManager = true;
                                }
                            }
                        }
                        if (hasDeviceManager) {
                            permissionNeeded.remove(node);
                            diagnostics.log("设备授权已通过", String.join(", ", grantedNames), false);
                            prepareListener(node, request.generation());
                            return;
                        }
                        diagnostics.log("设备授权未授予",
                                grantedNames.isEmpty() ? "未返回已授予权限" : "返回权限: " + String.join(", ", grantedNames),
                                true);
                        setStatus("小米设备通信权限未授予");
                    }))
                    .addOnFailureListener(error -> main.post(() -> authorizationFailed(request, error)));
        } catch (RuntimeException unavailable) {
            authorizationFailed(request, unavailable);
        }
    }

    private void onAuthorizeTimeout() {
        if (!isAuthorizing()) return;
        cancelAuthorizationWait();
        diagnostics.log(
                "设备授权超时",
                "15 秒内未收到小米运动健康回调。请检查「小米运动健康」的后台弹出界面权限，并确认手表是否运行 Vela 系统且已安装腕上车控 RPK",
                true);
        setStatus("设备授权超时，请检查小米运动健康后重试");
    }

    private void cancelAuthorizationWait() {
        pendingAuthorization = null;
        main.removeCallbacks(authorizeTimeout);
    }

    private boolean consumeAuthorization(XiaomiNodeDiscovery.PermissionRequest request) {
        if (!active || !request.isCurrent(pendingAuthorization, generation, connected)) return false;
        cancelAuthorizationWait();
        return true;
    }

    private void authorizationFailed(XiaomiNodeDiscovery.PermissionRequest request, Throwable error) {
        if (!consumeAuthorization(request)) return;
        if (WearDiagnostics.isMissingWearAppError(error)) {
            permissionNeeded.remove(request.node());
        }
        String detail = WearDiagnostics.describeSdkError(error);
        Log.w(TAG, "Authorization failed: " + detail, error);
        diagnostics.log("设备授权失败", detail, true);
        setStatus("设备授权未完成：" + detail);
    }

    static ProbeDecision evaluateProbe(String resolvedPackage, String miHealthVersion,
                                       WearDeviceMode mode, DiagnosticSink diagnostics) {
        String pkg = resolvedPackage == null ? "" : resolvedPackage.trim();
        String ver = (miHealthVersion == null || miHealthVersion.isEmpty()) ? "未安装" : miHealthVersion;
        WearDeviceMode effectiveMode = mode == null ? WearDeviceMode.AUTO : mode;
        if (pkg.isEmpty()) {
            String summary = "未解析到穿戴服务 (小米运动健康: " + ver + ")";
            boolean explicitVela = effectiveMode == WearDeviceMode.XIAOMI_VELA;
            if (explicitVela && diagnostics != null) {
                diagnostics.log("未检测到小米通信服务",
                        "未解析到 " + SERVICE_ACTION + "（小米运动健康版本: " + ver + "）", true);
            }
            // Never start NodeApi polling when XMS_WEARABLE_SERVICE is missing: the SDK queues unbound
            // tasks indefinitely and triggers a misleading 10s timeout IllegalStateException.
            String parkedStatus = explicitVela ? "等待安装小米运动健康" : "通信服务未启动";
            return new ProbeDecision(Availability.MISSING_DEPENDENCY, summary, explicitVela, false, parkedStatus);
        }
        String summary = "服务包 " + pkg + " · 小米运动健康 " + ver;
        if (diagnostics != null) {
            diagnostics.log("检测到小米通信环境", summary, false);
        }
        return new ProbeDecision(Availability.READY, summary, false, true, "");
    }

    static boolean shouldEmitPollWarning(WearDeviceMode mode,
                                         boolean preferBluetoothWatch,
                                         boolean everConnectedInSession) {
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        if (effective == WearDeviceMode.XIAOMI_VELA) return true;
        if (effective != WearDeviceMode.AUTO) return false;
        return !preferBluetoothWatch && everConnectedInSession;
    }

    static boolean isObsoletePersistedWarning(GarageApp.UiEvent event,
                                              WearDeviceMode mode,
                                              boolean hasWearableService) {
        if (event == null || !event.warning()) return false;
        String title = event.title() == null ? "" : event.title();
        String detail = event.detail() == null ? "" : event.detail();
        if (LEGACY_TIMEOUT_DETAIL.equals(detail)) {
            return true;
        }
        WearDeviceMode effective = mode == null ? WearDeviceMode.AUTO : mode;
        if (effective == WearDeviceMode.XIAOMI_VELA) {
            return false;
        }
        if ("未检测到小米通信服务".equals(title)) {
            return true;
        }
        if ("获取小米穿戴设备失败".equals(title)) {
            return !hasWearableService || SERVICE_UNRESPONSIVE_HINT.equals(detail);
        }
        return false;
    }

    static ListenerRemovalDisposition classifyListenerRemovalOutcome(Throwable error,
                                                                     int consecutiveFailures,
                                                                     boolean active) {
        if (error == null || WearDiagnostics.isNotRegisteredListenerError(error)) {
            return ListenerRemovalDisposition.CLEAN_RELEASE;
        }
        if (!active) {
            return ListenerRemovalDisposition.FORCE_RELEASE;
        }
        if (WearDiagnostics.isDeadBinderError(error)) {
            return ListenerRemovalDisposition.FORCE_RELEASE_AND_REBIND;
        }
        if (WearDiagnostics.isRemoteBinderError(error)
                || WearDiagnostics.isKnownListenerTargetInvalidError(error)
                || WearDiagnostics.isReflectionProxyWrapper(error)
                || consecutiveFailures >= MAX_RETIRE_FAILURES) {
            return ListenerRemovalDisposition.FORCE_RELEASE;
        }
        return ListenerRemovalDisposition.RETRY_LATER;
    }

    static boolean shouldClearOwnedCallbackSlot(OnMessageReceivedListener currentSlot,
                                                Set<OnMessageReceivedListener> ownedCallbacks) {
        return currentSlot != null && ownedCallbacks != null && ownedCallbacks.contains(currentSlot);
    }

    private ProbeDecision runProbe() {
        PackageManager pm = context.getPackageManager();
        String miHealthVersion = packageVersion(pm, MI_HEALTH_PACKAGE);
        String resolvedPackage = resolveWearableServicePackage(pm);
        ProbeDecision decision = evaluateProbe(resolvedPackage, miHealthVersion, deviceMode, diagnostics);
        environmentSummary = decision.environmentSummary();
        return decision;
    }

    @Override public Availability probe() {
        return runProbe().availability();
    }

    @Override public void connect() {
        if (active) return;
        active = true;
        parkedWithoutService = false;
        bindWaitTimedOut = false;
        everConnectedNode = false;
        missingWearAppCooldownUntilMs.clear();
        generation++;
        lastPollError = "";
        lastCheckError = "";
        lastListenerError = "";
        lastResetDetail = "";
        lastNodeSignature = "";
        pendingTransientEmptyConfirm = false;
        lastBroadcastWasAclDisconnect = false;
        pendingTransientEmptyConfirm = false;
        lastBroadcastWasAclDisconnect = false;
        lastEmptyNodesLoggedElapsedMs = -1L;
        suppressedEmptyNodesDiagCount = 0;
        immediateSlotClearRetried = false;
        if (!listenerPending && listener != null && listenerRetiring) {
            retiredListener = listener;
            clearOwnedSdkListenerSlot();
            clearListenerState();
        }
        startSdkSession();
    }

    private void startSdkSession() {
        ProbeDecision decision = runProbe();
        if (!decision.startSdkPolling()) {
            discovery.reset(XiaomiNodeDiscovery.Result.NO_SERVICE);
            parkedWithoutService = true;
            setStatus(decision.parkedStatus());
            return;
        }
        startSdkSessionAfterProbe();
    }

    private void startSdkSessionAfterProbe() {
        discovery.reset(XiaomiNodeDiscovery.Result.WAITING_BIND);
        PowerManager power = context.getSystemService(PowerManager.class);
        screenInteractive = power == null || power.isInteractive();
        registerInteractiveReceiver();
        // Keep the existing SDK reconnect behavior when explicitly in XIAOMI_VELA mode or when service exists.
        setStatus("正在连接小米运动健康");
        try {
            if (messages == null) messages = Wearable.getMessageApi(context);
            nodes = Wearable.getNodeApi(context);
            auth = Wearable.getAuthApi(context);
            serviceApi = Wearable.getServiceApi(context);
            serviceApi.registerServiceConnectionListener(serviceListener);
            serviceListenerRegistered = true;
            poll();
        } catch (RuntimeException unavailable) {
            active = false;
            parkedWithoutService = false;
            unregisterInteractiveReceiver();
            String detail = WearDiagnostics.describeSdkError(unavailable);
            Log.w(TAG, "Wearable service initialization failed", unavailable);
            diagnostics.log("小米通信 SDK 启动失败", detail + " | " + environmentSummary, true);
            setStatus("无法启动小米通信 SDK");
        }
    }

    private void teardownSdkSession() {
        discovery.reset(XiaomiNodeDiscovery.Result.INACTIVE);
        unregisterInteractiveReceiver();
        main.removeCallbacks(poll);
        invalidateNodePoll();
        cancelAuthorizationWait();
        if (serviceListenerRegistered && serviceApi != null) {
            try {
                serviceApi.unregisterServiceConnectionListener(serviceListener);
            } catch (RuntimeException ignored) {
            }
            serviceListenerRegistered = false;
        }
        retireListener();
        clearPendingSdkQueue();
        connected.clear();
        permissionNeeded.clear();
        permissionChecks.clear();
        installChecks.clear();
        checkedWearApp.clear();
        verifiedWearApps.clear();
        missingWearApps.clear();
        missingWearAppCooldownUntilMs.clear();
        nodes = null;
        auth = null;
        serviceApi = null;
        connectedDevices = List.of();
        bindWaitTimedOut = false;
    }

    @Override public void close() {
        active = false;
        parkedWithoutService = false;
        everConnectedNode = false;
        generation++;
        teardownSdkSession();
        setStatus("通信服务未启动");
    }

    @Override public void send(String node, String text, Consumer<String> onFailure) {
        if (!active || !listenerReady || listener == null || !listener.node().equals(node) || !connected.contains(node)) {
            onFailure.accept("not_connected");
            return;
        }
        Registration sentVia = listener;
        try {
            messages.sendMessage(node, text.getBytes(StandardCharsets.UTF_8))
                    .addOnFailureListener(error -> main.post(() -> {
                        if (active && listener == sentVia
                                && (WearDiagnostics.isDeadBinderError(error) || hasDeadBoundBinder())) {
                            restartSdkBinding();
                        }
                        String detail = WearDiagnostics.describeSdkError(error);
                        Log.w(TAG, "sendMessage failed: " + detail, error);
                        onFailure.accept(detail);
                    }));
        } catch (RuntimeException unavailable) {
            if (WearDiagnostics.isDeadBinderError(unavailable) || hasDeadBoundBinder()) restartSdkBinding();
            onFailure.accept(WearDiagnostics.describeSdkError(unavailable));
        }
    }

    static boolean isSteadyReady(boolean serviceBound,
                                 boolean listenerReady,
                                 boolean listenerRetiring,
                                 boolean authorizing) {
        return serviceBound && listenerReady && !listenerRetiring && !authorizing;
    }

    static long targetNodePollMs(boolean screenInteractive) {
        return screenInteractive ? NODE_POLL_MS : SCREEN_OFF_NODE_POLL_MS;
    }

    static long targetNodePollMs(boolean screenInteractive,
                                 boolean serviceBound,
                                 boolean listenerReady,
                                 boolean listenerRetiring,
                                 boolean authorizing) {
        if (isSteadyReady(serviceBound, listenerReady, listenerRetiring, authorizing)) {
            return screenInteractive ? STEADY_INTERACTIVE_NODE_POLL_MS : STEADY_SCREEN_OFF_POLL_PAUSED_MS;
        }
        return targetNodePollMs(screenInteractive);
    }

    static boolean shouldTriggerImmediateRecheckOnBroadcast(String action, boolean serviceBound) {
        if (Intent.ACTION_SCREEN_ON.equals(action) || BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
            return true;
        }
        return serviceBound && BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action);
    }

    static boolean isMissingWearAppCoolingDown(String nodeId,
                                               Map<String, Long> missingCooldownUntilMs,
                                               long nowElapsedMs) {
        if (nodeId == null || nodeId.isEmpty() || missingCooldownUntilMs == null) return false;
        Long cooldownUntil = missingCooldownUntilMs.get(nodeId);
        if (cooldownUntil == null) return false;
        if (nowElapsedMs < cooldownUntil) return true;
        missingCooldownUntilMs.remove(nodeId);
        return false;
    }

    static boolean shouldQueryWearAppInstalled(String nodeId,
                                               Set<String> checkedWearApp,
                                               Map<String, Long> missingCooldownUntilMs,
                                               long nowElapsedMs) {
        if (nodeId == null || nodeId.isEmpty() || checkedWearApp == null) return false;
        if (checkedWearApp.contains(nodeId)) return false;
        if (isMissingWearAppCoolingDown(nodeId, missingCooldownUntilMs, nowElapsedMs)) return false;
        return checkedWearApp.add(nodeId);
    }

    static void recordMissingWearAppCooldown(String nodeId,
                                             Set<String> checkedWearApp,
                                             Map<String, Long> missingCooldownUntilMs,
                                             long nowElapsedMs) {
        if (checkedWearApp != null) checkedWearApp.remove(nodeId);
        if (missingCooldownUntilMs != null && nodeId != null && !nodeId.isEmpty()) {
            missingCooldownUntilMs.put(nodeId, nowElapsedMs + MISSING_WEAR_APP_COOLDOWN_MS);
        }
    }

    static void clearMissingWearAppCooldowns(Set<String> checkedWearApp,
                                             Set<String> verifiedWearApps,
                                             Map<String, Long> missingCooldownUntilMs) {
        if (missingCooldownUntilMs != null) missingCooldownUntilMs.clear();
        if (checkedWearApp != null) {
            if (verifiedWearApps == null || verifiedWearApps.isEmpty()) {
                checkedWearApp.clear();
            } else {
                checkedWearApp.retainAll(verifiedWearApps);
            }
        }
    }

    private boolean isSteadyState() {
        return isSteadyReady(isServiceBound(), listenerReady, listenerRetiring, isAuthorizing());
    }

    private void applyScheduledPollPolicy() {
        long nextPollMs = targetNodePollMs(
                screenInteractive, isServiceBound(), listenerReady, listenerRetiring, isAuthorizing());
        if (nextPollMs < 0L) {
            main.removeCallbacks(poll);
            return;
        }
        idlePollMs = nextPollMs;
        schedulePoll(nextPollMs);
    }

    private void registerInteractiveReceiver() {
        if (interactiveReceiverRegistered) return;
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(interactiveReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(interactiveReceiver, filter);
            }
            interactiveReceiverRegistered = true;
        } catch (RuntimeException ignored) {
        }
    }

    private void unregisterInteractiveReceiver() {
        if (!interactiveReceiverRegistered) return;
        interactiveReceiverRegistered = false;
        try {
            context.unregisterReceiver(interactiveReceiver);
        } catch (RuntimeException ignored) {
        }
    }

    private static String packageVersion(PackageManager pm, String packageName) {
        try {
            PackageInfo info = pm.getPackageInfo(packageName, 0);
            return info.versionName == null ? "已安装" : info.versionName;
        } catch (PackageManager.NameNotFoundException missing) {
            return "未安装";
        } catch (RuntimeException unavailable) {
            return "读取失败";
        }
    }

    static String resolveWearableServicePackage(PackageManager pm) {
        if (pm == null) return "";
        for (String pkg : new String[]{MI_HEALTH_PACKAGE, LEGACY_WEARABLE_PACKAGE}) {
            try {
                ResolveInfo info = pm.resolveService(new Intent(SERVICE_ACTION).setPackage(pkg), 0);
                if (info != null) return pkg;
            } catch (RuntimeException ignored) {
            }
        }
        return "";
    }

    private com.xiaomi.xms.wearable.d sdkClient() {
        if (nodes != null && nodes.apiClient != null) return nodes.apiClient;
        if (messages != null && messages.apiClient != null) return messages.apiClient;
        return null;
    }

    private boolean hasDeadBoundBinder() {
        var client = sdkClient();
        var service = client == null ? null : client.f;
        if (service == null) return false;
        IBinder binder = service.asBinder();
        return binder != null && !binder.isBinderAlive();
    }

    private boolean isServiceBound() {
        var service = nodes == null || nodes.apiClient == null ? null : nodes.apiClient.f;
        if (service == null) return false;
        IBinder binder = service.asBinder();
        return binder != null && binder.isBinderAlive();
    }

    private void bindSdkClient() {
        var client = sdkClient();
        if (client == null || client.f != null || client.d) return;
        try {
            client.a();
        } catch (RuntimeException ignored) {
        }
    }

    private void requestServiceBindIfNeeded() {
        if (hasDeadBoundBinder() || (!connected.isEmpty() && !isServiceBound())) {
            restartSdkBinding();
            return;
        }
        bindSdkClient();
    }

    // Android can report a dead Binder before (or without) onServiceDisconnected.
    // Both paths must invalidate the app's registration as well as the SDK callback slot.
    private void invalidateServiceSession() {
        generation++;
        bindWaitTimedOut = false;
        discovery.reset(XiaomiNodeDiscovery.Result.WAITING_BIND);
        invalidateNodePoll();
        cancelAuthorizationWait();
        if (listener != null) lostServiceListener = listener;
        invalidateListenerOperation();
        clearListenerState();
        permissionChecks.clear();
        installChecks.clear();
        checkedWearApp.clear();
        verifiedWearApps.clear();
        missingWearApps.clear();
        missingWearAppCooldownUntilMs.clear();
        permissionNeeded.clear();
        lastNodeSignature = "";
        lastEmptyNodesSignature = "";
        lastPollError = "";
        idlePollMs = NODE_POLL_MS;
        connectedDevices = List.of();
        Set<String> previous = Set.copyOf(connected);
        connected.clear();
        for (String node : previous) onDisconnect.accept(node);
        setStatus("等待小米运动健康连接");
    }

    private void restartSdkBinding() {
        var client = sdkClient();
        if (client == null) return;
        if (active && !parkedWithoutService) invalidateServiceSession();
        clearOwnedSdkListenerSlot();
        clearPendingSdkQueue();
        if (client.f != null || client.d) {
            try {
                if (client.c != null && client.i != null) {
                    client.c.unbindService(client.i);
                }
            } catch (RuntimeException ignored) {
            }
            client.f = null;
            client.d = false;
        }
        if (active && !parkedWithoutService) {
            bindSdkClient();
            schedulePoll(NODE_POLL_MS);
        }
    }

    private void clearPendingSdkQueue() {
        var client = sdkClient();
        if (client == null || client.e == null) return;
        synchronized (client.e) {
            client.e.clear();
        }
    }

    private void poll() {
        if (!active || parkedWithoutService || nodes == null) return;
        invalidateNodePoll();
        if (hasDeadBoundBinder()) {
            restartSdkBinding();
            return;
        }
        if (!isServiceBound()) {
            if (!connected.isEmpty()) {
                restartSdkBinding();
                return;
            }
            bindSdkClient();
            if (!bindWaitTimedOut) {
                discovery.reset(XiaomiNodeDiscovery.Result.WAITING_BIND);
                ++pollSequence;
                // Wait for onServiceConnected() before calling getConnectedNodes(); calling NodeApi while
                // unbound appends dead tasks into apiClient.e indefinitely without invoking callbacks.
                main.postDelayed(nodePollTimeout, NODE_REPLY_TIMEOUT_MS);
            }
            return;
        }
        bindWaitTimedOut = false;
        discovery.beginQuery();
        int requestGeneration = generation;
        int sequence = ++pollSequence;
        main.postDelayed(nodePollTimeout, NODE_REPLY_TIMEOUT_MS);
        try {
            nodes.getConnectedNodes()
                    .addOnSuccessListener(result -> main.post(() -> {
                        if (!acceptPollResult(requestGeneration, sequence)) return;
                        updateNodes(result, requestGeneration);
                    }))
                    .addOnFailureListener(error -> main.post(() -> {
                        if (acceptPollResult(requestGeneration, sequence)) pollFailed(error);
                    }));
        } catch (RuntimeException unavailable) {
            if (acceptPollResult(requestGeneration, sequence)) pollFailed(unavailable);
        }
    }

    private void schedulePoll(long delay) {
        main.removeCallbacks(poll);
        main.postDelayed(poll, delay);
    }

    private void backOffPoll() {
        schedulePoll(idlePollMs);
        idlePollMs = Math.min(MAX_IDLE_POLL_MS, idlePollMs * 2);
    }

    private boolean acceptPollResult(int requestGeneration, int sequence) {
        if (!active || generation != requestGeneration || sequence <= lastPollResult) return false;
        lastPollResult = sequence;
        main.removeCallbacks(nodePollTimeout);
        return true;
    }

    private void invalidateNodePoll() {
        lastPollResult = pollSequence;
        main.removeCallbacks(nodePollTimeout);
    }

    static final String SERVICE_UNRESPONSIVE_HINT =
            "小米运动健康服务未响应，请先打开小米运动健康并允许后台运行或关联启动";

    private void onNodePollTimeout() {
        if (!active || lastPollResult == pollSequence) return;
        invalidateNodePoll();
        if (hasDeadBoundBinder()) {
            restartSdkBinding();
            return;
        }
        if (!isServiceBound()) {
            if (!connected.isEmpty()) {
                restartSdkBinding();
                return;
            }
            bindWaitTimedOut = true;
            discovery.reset(XiaomiNodeDiscovery.Result.BIND_TIMEOUT);
            clearPendingSdkQueue();
            handlePollFailure(SERVICE_UNRESPONSIVE_HINT, null, false);
            return;
        }
        discovery.reset(XiaomiNodeDiscovery.Result.QUERY_TIMEOUT);
        handlePollFailure(SERVICE_UNRESPONSIVE_HINT, null, true);
    }

    private void pollFailed(Throwable error) {
        if (WearDiagnostics.isDeadBinderError(error) || hasDeadBoundBinder()) {
            restartSdkBinding();
            return;
        }
        discovery.reset(XiaomiNodeDiscovery.Result.QUERY_FAILED);
        handlePollFailure(WearDiagnostics.describeSdkError(error), error, true);
    }

    private void handlePollFailure(String detail, Throwable error, boolean reschedulePoll) {
        if (reschedulePoll) {
            backOffPoll();
        }
        connectedDevices = List.of();
        boolean emitWarning = shouldEmitPollWarning(deviceMode, preferBluetoothWatch, everConnectedNode);
        if (!detail.equals(lastPollError)) {
            if (error != null) Log.w(TAG, "getConnectedNodes failed: " + detail, error);
            else Log.w(TAG, "getConnectedNodes timed out: " + detail);
            if (emitWarning) {
                lastPollError = detail;
                diagnostics.log("获取小米穿戴设备失败", detail, true);
            }
        }
        setStatus("等待小米运动健康连接");
    }

    private void updateNodes(Iterable<Node> result, int requestGeneration) {
        int returnedCount = result == null ? -1 : 0;
        Set<String> current = new HashSet<>();
        List<String> labels = new ArrayList<>();
        List<String> devices = new ArrayList<>();
        for (Node node : result == null ? List.<Node>of() : result) {
            returnedCount++;
            if (node != null && node.id != null && !node.id.trim().isEmpty() && current.add(node.id)) {
                String label = WearDiagnostics.formatNodeLabel(node.id, node.name);
                labels.add(label);
                String name = node.name == null ? "" : node.name.trim();
                devices.add((name.isEmpty() ? "小米穿戴设备 (" + label + ")" : name) + " · 小米运动健康");
            }
        }
        discovery.recordReply(returnedCount, current.size(), SystemClock.elapsedRealtime());
        if (discovery.result() == XiaomiNodeDiscovery.Result.INVALID_REPLY) {
            handlePollFailure("小米运动健康返回的设备列表无效，正在重试", null, true);
            return;
        }
        lastPollError = "";
        long nowElapsed = SystemClock.elapsedRealtime();
        if (shouldDeferTransientEmptyNodesDisconnect(
                current.isEmpty(),
                !connected.isEmpty(),
                listener != null && (listenerReady || listenerPending) && !listenerRetiring,
                isServiceBound(),
                lastBroadcastWasAclDisconnect,
                pendingTransientEmptyConfirm)) {
            pendingTransientEmptyConfirm = true;
            suppressedEmptyNodesDiagCount++;
            schedulePoll(TRANSIENT_EMPTY_NODES_CONFIRM_DELAY_MS);
            return;
        }
        pendingTransientEmptyConfirm = false;
        if (!current.isEmpty()) {
            everConnectedNode = true;
            lastBroadcastWasAclDisconnect = false;
        }
        for (String previous : connected) {
            if (!current.contains(previous)) onDisconnect.accept(previous);
        }
        connected.clear();
        connected.addAll(current);
        if (listener != null && !current.contains(listener.node())) retireListener();
        else if (listenerRetiring) removeRetiredListener();
        permissionNeeded.retainAll(current);
        if (pendingAuthorization != null && !current.contains(pendingAuthorization.node())) {
            cancelAuthorizationWait();
        }
        permissionChecks.retainAll(current);
        installChecks.retainAll(current);
        checkedWearApp.retainAll(current);
        missingWearApps.retainAll(current);
        missingWearAppCooldownUntilMs.keySet().retainAll(current);
        boolean verifiedAppsChanged = verifiedWearApps.retainAll(current);
        // Pause periodic discovery IPC completely during steady screen-off push standby and relax steady screen-on poll.
        applyScheduledPollPolicy();
        devices.sort(String::compareTo);
        updateConnectedDevices(devices);
        if (verifiedAppsChanged) onChange.run();
        if (current.isEmpty()) {
            lastNodeSignature = "";
            if (deviceMode == WearDeviceMode.XIAOMI_VELA || deviceMode == WearDeviceMode.AUTO) {
                WearConnectionDiagnostics.Diagnosis diag = emptyNodesDiagnosisSupplier == null
                        ? null : emptyNodesDiagnosisSupplier.get();
                String sig = (diag != null && !diag.logTitle().trim().isEmpty())
                        ? diag.signature() : "DEFAULT_EMPTY";
                EmptyNodesLogDecision logDecision = evaluateEmptyNodesLogThrottle(
                        sig,
                        lastEmptyNodesSignature,
                        lastEmptyNodesLoggedElapsedMs,
                        nowElapsed,
                        suppressedEmptyNodesDiagCount);
                lastEmptyNodesSignature = logDecision.nextSignature();
                lastEmptyNodesLoggedElapsedMs = logDecision.nextLoggedElapsedMs();
                suppressedEmptyNodesDiagCount = logDecision.nextSuppressedCount();
                if (logDecision.emitLog()) {
                    String mergeSuffix = logDecision.mergedFlapCount() > 0
                            ? ("（期间已合并 " + logDecision.mergedFlapCount() + " 次重复瞬态抖动）")
                            : "";
                    if (diag != null && !diag.logTitle().trim().isEmpty()) {
                        String body = diag.headline().trim().isEmpty()
                                ? diag.detail()
                                : (diag.headline() + " — " + diag.detail());
                        diagnostics.log(diag.logTitle(), body + mergeSuffix, diag.warning());
                    } else {
                        diagnostics.log("小米运动健康暂未返回已连接设备",
                                "请确认穿戴设备在小米运动健康内已连接，并关闭表盘自定义工具等占连应用" + mergeSuffix, false);
                    }
                }
            }
            setStatus(deviceMode == WearDeviceMode.XIAOMI_VELA ? "小米运动健康返回空设备列表" : "等待手环连接");
            return;
        }
        if (lastNodeSignature.isEmpty() && listener == null && !isAuthorizing()) {
            setStatus("已发现小米穿戴设备，正在检查通信状态");
        }
        labels.sort(String::compareTo);
        String signature = String.join(", ", labels);
        if (!signature.equals(lastNodeSignature)) {
            lastNodeSignature = signature;
            diagnostics.log("发现已连接小米设备", signature, false);
        }
        if (listener != null) {
            if (!listenerRetiring) checkWearAppInstalled(listener.node(), requestGeneration);
            return;
        }
        if (nowElapsed < listenerRetryAt) return;
        List<String> candidates = new ArrayList<>(current);
        candidates.sort(String::compareTo);
        for (String id : candidates) {
            if (!verifiedWearApps.contains(id)
                    && isMissingWearAppCoolingDown(id, missingWearAppCooldownUntilMs, nowElapsed)) {
                continue;
            }
            if (isAuthorizing() && permissionNeeded.contains(id)) continue;
            if (generation != requestGeneration) return;
            checkNodePermission(id, requestGeneration, nowElapsed);
        }
    }

    private void checkNodePermission(String id, int requestGeneration, long nowMs) {
        boolean timedOut = permissionChecks.expired(id, nowMs);
        var ticket = permissionChecks.begin(id, nowMs, NODE_REPLY_TIMEOUT_MS);
        if (ticket == null) return;
        if (timedOut && !"permission_timeout".equals(lastCheckError)) {
            lastCheckError = "permission_timeout";
            diagnostics.log("小米设备权限查询超时", "已发现设备，正在重新检查通信权限", true);
        }
        try {
            auth.checkPermission(id, Permission.DEVICE_MANAGER).addOnSuccessListener(granted -> main.post(() -> {
                if (!active || generation != requestGeneration || !connected.contains(id)
                        || !permissionChecks.finish(ticket)) return;
                lastCheckError = "";
                if (Boolean.TRUE.equals(granted)) {
                    permissionNeeded.remove(id);
                    prepareListener(id, requestGeneration);
                } else {
                    permissionNeeded.add(id);
                    if (listener == null) setStatus("手环已连接，请授权设备通信");
                }
            })).addOnFailureListener(error -> main.post(() -> permissionCheckFailed(ticket, requestGeneration, error)));
        } catch (RuntimeException error) {
            permissionCheckFailed(ticket, requestGeneration, error);
        }
    }

    private void permissionCheckFailed(XiaomiNodeDiscovery.Checks.Ticket ticket, int requestGeneration, Throwable error) {
        String id = ticket.node();
        if (!active || generation != requestGeneration || !connected.contains(id)
                || !permissionChecks.finish(ticket)) return;
        if (WearDiagnostics.isDeadBinderError(error) || hasDeadBoundBinder()) {
            restartSdkBinding();
            return;
        }
        String detail = WearDiagnostics.describeSdkError(error);
        if (WearDiagnostics.isMissingWearAppError(error)) {
            permissionNeeded.remove(id);
            recordMissingWearAppCooldown(
                    id, checkedWearApp, missingWearAppCooldownUntilMs, SystemClock.elapsedRealtime());
            if (!preferBluetoothWatch && !detail.equals(lastCheckError)) {
                lastCheckError = detail;
                Log.w(TAG, "checkPermission failed (missing/mismatched RPK): " + detail, error);
                diagnostics.log("穿戴端未检测到可用 RPK", detail, true);
            }
            if (listener == null) setStatus(detail);
            return;
        }
        permissionNeeded.add(id);
        if (!detail.equals(lastCheckError)) {
            lastCheckError = detail;
            Log.w(TAG, "checkPermission failed: " + detail, error);
            diagnostics.log("读取设备授权状态失败", detail, true);
        }
        if (listener == null) setStatus("无法读取小米授权状态：" + detail);
    }

    private void prepareListener(String id, int requestGeneration) {
        checkWearAppInstalled(id, requestGeneration);
        if (!active || generation != requestGeneration) return;
        // A single node can report installation late. With several nodes, prefer a verified RPK.
        if (connected.size() == 1 || verifiedWearApps.contains(id)) register(id, requestGeneration);
    }

    private void register(String id, int requestGeneration) {
        // The SDK client has one process-wide listener slot, even though its API takes a node ID.
        if (!active || generation != requestGeneration || !connected.contains(id) || listener != null) return;
        clearListenerFromLostService();
        clearOwnedSdkListenerSlot();
        Object token = new Object();
        OnMessageReceivedListener callback = (device, data) -> main.post(() -> {
            if (!active || generation != requestGeneration || listener == null || listener.token() != token
                    || listenerRetiring || !connected.contains(id) || !id.equals(device)) return;
            boolean becameReady = !listenerReady;
            listenerReady = true;
            if (becameReady) applyScheduledPollPolicy();
            setStatus("已收到手环消息");
            receiver.onMessage(id, data);
        });
        ownedCallbacks.add(callback);
        listener = new Registration(id, token, callback);
        int operation = beginListenerOperation();
        try {
            messages.addListener(id, callback).addOnSuccessListener(value -> main.post(() -> {
                if (!finishListenerOperation(operation)) return;
                immediateSlotClearRetried = false;
                lostServiceListener = null;
                lastListenerError = "";
                lastResetDetail = "";
                if (listenerRetiring || !active) {
                    removeRetiredListener();
                    return;
                }
                listenerReady = true;
                applyScheduledPollPolicy();
                if (!status.equals("已收到手环消息")) setStatus("手环已连接，等待打开腕上车控");
                tryLaunchPendingWearApp();
            })).addOnFailureListener(error -> main.post(() -> listenerRegistrationFailed(id, operation, error)));
        } catch (RuntimeException unavailable) {
            listenerRegistrationFailed(id, operation, unavailable);
        }
    }

    private void listenerRegistrationFailed(String id, int operation, Throwable error) {
        if (!finishListenerOperation(operation)) return;
        boolean hadMessages = listenerReady;
        clearListenerState();
        if (hadMessages) onDisconnect.accept(id);
        if (!active) {
            clearOwnedSdkListenerSlot();
            return;
        }
        if (WearDiagnostics.isDeadBinderError(error) || hasDeadBoundBinder()) {
            immediateSlotClearRetried = false;
            restartSdkBinding();
            return;
        }
        if (clearListenerFromLostService()) {
            immediateSlotClearRetried = false;
            schedulePoll(0);
            return;
        }
        if (WearDiagnostics.isAlreadyRegisteredListenerError(error) && clearOwnedSdkListenerSlot()) {
            if (!immediateSlotClearRetried) {
                immediateSlotClearRetried = true;
                schedulePoll(0);
                return;
            }
        }
        immediateSlotClearRetried = false;
        reportListenerFailure("消息监听注册失败", error);
    }

    private void retireListener() {
        if (listener == null) return;
        listenerReady = false;
        if (!listenerRetiring) {
            listenerRetiring = true;
            retireFailures = 0;
        }
        removeRetiredListener();
    }

    private void removeRetiredListener() {
        if (listener == null || listenerPending || SystemClock.elapsedRealtime() < listenerRetryAt) return;
        int operation = beginListenerOperation();
        try {
            messages.removeListener(listener.node())
                    .addOnSuccessListener(value -> main.post(() -> listenerRemovalFinished(operation, null)))
                    .addOnFailureListener(error -> main.post(() -> listenerRemovalFinished(operation, error)));
        } catch (RuntimeException unavailable) {
            listenerRemovalFinished(operation, unavailable);
        }
    }

    private void listenerRemovalFinished(int operation, Throwable error) {
        if (!finishListenerOperation(operation)) return;
        int failures = error == null ? 0 : ++retireFailures;
        ListenerRemovalDisposition disposition = classifyListenerRemovalOutcome(error, failures, active);
        switch (disposition) {
            case CLEAN_RELEASE -> {
                retiredListener = listener;
                clearOwnedSdkListenerSlot();
                clearListenerState();
                lastListenerError = "";
                if (active && !connected.isEmpty()) {
                    schedulePoll(0);
                }
            }
            case FORCE_RELEASE_AND_REBIND -> {
                String detail = WearDiagnostics.describeSdkError(error);
                retiredListener = listener;
                clearOwnedSdkListenerSlot();
                clearListenerState();
                lastListenerError = "";
                restartSdkBinding();
                if (active) {
                    Log.w(TAG, "Force-resetting retired Xiaomi listener after dead binder: " + detail, error);
                    logResetOnce(detail + "，正在重连小米穿戴服务");
                    setStatus("等待小米运动健康连接");
                    schedulePoll(NODE_POLL_MS);
                }
            }
            case FORCE_RELEASE -> {
                String detail = error == null ? "旧监听清理未完成" : WearDiagnostics.describeSdkError(error);
                forceReleaseRetiredListener(detail, error);
            }
            case RETRY_LATER -> reportListenerFailure("清理旧的小米消息监听失败", error);
        }
    }

    private void forceReleaseRetiredListener(String detail, Throwable error) {
        retiredListener = listener;
        clearOwnedSdkListenerSlot();
        clearListenerState();
        lastListenerError = "";
        boolean deadBinder = hasDeadBoundBinder();
        if (deadBinder) {
            restartSdkBinding();
        }
        if (!active) return;
        if (error != null) {
            Log.w(TAG, "Force-resetting retired Xiaomi listener: " + detail, error);
        } else {
            Log.w(TAG, "Force-resetting retired Xiaomi listener: " + detail);
        }
        if (deadBinder || !isServiceBound()) {
            logResetOnce(detail + "，正在重连小米穿戴服务");
            setStatus("等待小米运动健康连接");
            schedulePoll(NODE_POLL_MS);
        } else if (!connected.isEmpty()) {
            logResetOnce(detail + "，正在重新建立监听");
            schedulePoll(0);
        } else {
            logResetOnce(detail);
            setStatus("等待手环连接");
            schedulePoll(NODE_POLL_MS);
        }
    }

    private void logResetOnce(String resetSummary) {
        if (resetSummary.equals(lastResetDetail)) return;
        lastResetDetail = resetSummary;
        diagnostics.log("已重置旧的小米消息监听", resetSummary, false);
    }

    private int beginListenerOperation() {
        listenerPending = true;
        main.postDelayed(listenerTimeout, LISTENER_TIMEOUT_MS);
        return ++listenerOperation;
    }

    private boolean finishListenerOperation(int operation) {
        if (operation != listenerOperation || !listenerPending) return false;
        invalidateListenerOperation();
        return true;
    }

    private void invalidateListenerOperation() {
        listenerOperation++;
        listenerPending = false;
        main.removeCallbacks(listenerTimeout);
    }

    private void onListenerTimeout() {
        if (!listenerPending) return;
        invalidateListenerOperation();
        if (listener == null) return;
        if (listenerReady && active) onDisconnect.accept(listener.node());
        listenerReady = false;
        if (!active) {
            retiredListener = listener;
            clearOwnedSdkListenerSlot();
            clearListenerState();
            return;
        }
        if (listenerRetiring) {
            retireFailures++;
            if (retireFailures >= MAX_RETIRE_FAILURES) {
                forceReleaseRetiredListener("旧监听清理超时 (12s)", null);
                return;
            }
        } else {
            listenerRetiring = true;
            retireFailures = 0;
        }
        reportListenerFailure("小米消息监听操作超时", null);
    }

    private void reportListenerFailure(String title, Throwable error) {
        listenerRetryAt = SystemClock.elapsedRealtime() + NODE_POLL_MS;
        if (!active) return;
        String detail = error == null ? "小米运动健康未返回监听操作结果" : WearDiagnostics.describeSdkError(error);
        if (!detail.equals(lastListenerError)) {
            lastListenerError = detail;
            Log.w(TAG, title + ": " + detail, error);
            diagnostics.log(title, detail, true);
        }
        setStatus("手环已连接，正在恢复消息监听");
    }

    private void clearListenerState() {
        listener = null;
        listenerReady = false;
        listenerRetiring = false;
        retireFailures = 0;
        listenerRetryAt = 0;
    }

    private boolean clearListenerFromLostService() {
        // SDK 1.4 keeps this local callback after its remote service dies. Only clear our own old callback.
        if (lostServiceListener == null || messages == null || messages.apiClient == null
                || messages.apiClient.l != lostServiceListener.callback()) {
            return false;
        }
        messages.apiClient.l = null;
        lostServiceListener = null;
        return true;
    }

    private boolean clearOwnedSdkListenerSlot() {
        if (messages == null || messages.apiClient == null) return false;
        if (!shouldClearOwnedCallbackSlot(messages.apiClient.l, ownedCallbacks)) return false;
        messages.apiClient.l = null;
        return true;
    }

    private void checkWearAppInstalled(String id, int requestGeneration) {
        long nowMs = SystemClock.elapsedRealtime();
        if (installChecks.expired(id, nowMs)) checkedWearApp.remove(id);
        if (!shouldQueryWearAppInstalled(id, checkedWearApp, missingWearAppCooldownUntilMs, nowMs)) return;
        var ticket = installChecks.begin(id, nowMs, NODE_REPLY_TIMEOUT_MS);
        if (ticket == null) return;
        try {
            nodes.isWearAppInstalled(id)
                    .addOnSuccessListener(installed -> main.post(() -> {
                        if (!active || generation != requestGeneration || !connected.contains(id)
                                || !installChecks.finish(ticket)) return;
                        if (Boolean.TRUE.equals(installed)) {
                            missingWearAppCooldownUntilMs.remove(id);
                            missingWearApps.remove(id);
                            if (verifiedWearApps.add(id)) onChange.run();
                            diagnostics.log("穿戴端应用已就绪", "手表/手环已安装腕上车控 RPK", false);
                            register(id, requestGeneration);
                            tryLaunchPendingWearApp();
                        } else {
                            recordMissingWearAppCooldown(
                                    id, checkedWearApp, missingWearAppCooldownUntilMs, SystemClock.elapsedRealtime());
                            if (missingWearApps.add(id)) diagnostics.log("穿戴端未检测到腕上车控",
                                    "小米运动健康报告该设备未安装包名 " + BuildConfig.APPLICATION_ID + " 的 RPK，或不支持 Vela 应用",
                                    true);
                        }
                    }))
                    .addOnFailureListener(error -> main.post(() -> {
                        if (!active || generation != requestGeneration || !connected.contains(id)
                                || !installChecks.finish(ticket)) return;
                        checkedWearApp.remove(id);
                        if (WearDiagnostics.isDeadBinderError(error) || hasDeadBoundBinder()) {
                            restartSdkBinding();
                            return;
                        }
                        String detail = WearDiagnostics.describeSdkError(error);
                        if (missingWearApps.add(id)) {
                            Log.w(TAG, "isWearAppInstalled failed: " + detail, error);
                            diagnostics.log("穿戴端应用安装状态未知", detail, true);
                        }
                    }));
        } catch (RuntimeException unavailable) {
            if (!installChecks.finish(ticket)) return;
            checkedWearApp.remove(id);
            if (WearDiagnostics.isDeadBinderError(unavailable) || hasDeadBoundBinder()) {
                restartSdkBinding();
                return;
            }
            if (missingWearApps.add(id)) diagnostics.log("穿戴端应用检查异常", WearDiagnostics.describeSdkError(unavailable), true);
        }
    }

    private void setStatus(String value) {
        status = value;
        onChange.run();
    }

    private void updateConnectedDevices(List<String> devices) {
        if (connectedDevices.equals(devices)) return;
        connectedDevices = List.copyOf(devices);
        onChange.run();
    }
}
