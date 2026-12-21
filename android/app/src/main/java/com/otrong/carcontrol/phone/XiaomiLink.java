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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

final class XiaomiLink implements WearTransport {
    private static final String TAG = "XiaomiLink";
    private static final String SERVICE_ACTION = "com.xiaomi.wearable.XMS_WEARABLE_SERVICE";
    private static final String MI_HEALTH_PACKAGE = "com.mi.health";
    private static final String LEGACY_WEARABLE_PACKAGE = "com.xiaomi.wearable";
    static final String LEGACY_TIMEOUT_DETAIL = "IllegalStateException: 小米运动健康服务未返回设备列表";
    private static final long AUTHORIZE_TIMEOUT_MS = 15_000;
    static final long NODE_POLL_MS = 5_000;
    static final long SCREEN_OFF_NODE_POLL_MS = 60_000;
    private static final long NODE_REPLY_TIMEOUT_MS = 10_000;
    private static final long MAX_IDLE_POLL_MS = 60_000;
    private static final long LISTENER_TIMEOUT_MS = 12_000;

    record ProbeDecision(Availability availability, String environmentSummary,
                         boolean emitMissingWarning, boolean startSdkPolling, String parkedStatus) {}

    private record Registration(String node, Object token, OnMessageReceivedListener callback) {}

    private final Context context;
    private final Handler main;
    private final Receiver receiver;
    private final Consumer<String> onDisconnect;
    private final Runnable onChange;
    private final DiagnosticSink diagnostics;
    private final Set<String> connected = new HashSet<>();
    private final Set<String> permissionNeeded = new HashSet<>();
    private final Set<String> registering = new HashSet<>();
    private final Set<String> checkedWearApp = new HashSet<>();
    private final Set<String> verifiedWearApps = new HashSet<>();
    private final Set<String> missingWearApps = new HashSet<>();
    private final Runnable poll = this::poll;
    private final Runnable nodePollTimeout = this::onNodePollTimeout;
    private final Runnable authorizeTimeout = this::onAuthorizeTimeout;
    private final Runnable listenerTimeout = this::onListenerTimeout;
    private final OnServiceConnectionListener serviceListener = new OnServiceConnectionListener() {
        @Override public void onServiceConnected() {
            main.post(() -> {
                if (!active) return;
                bindWaitTimedOut = false;
                invalidateNodePoll();
                diagnostics.log("小米穿戴服务已绑定", environmentSummary, false);
                idlePollMs = NODE_POLL_MS;
                schedulePoll(0);
            });
        }

        @Override public void onServiceDisconnected() {
            main.post(() -> {
                if (!active) return;
                generation++;
                bindWaitTimedOut = false;
                for (String node : connected) onDisconnect.accept(node);
                connected.clear();
                if (listener != null) lostServiceListener = listener;
                invalidateListenerOperation();
                clearListenerState();
                registering.clear();
                checkedWearApp.clear();
                verifiedWearApps.clear();
                missingWearApps.clear();
                permissionNeeded.clear();
                cancelAuthorizationWait();
                invalidateNodePoll();
                connectedDevices = List.of();
                setStatus("等待小米运动健康连接");
                idlePollMs = NODE_POLL_MS;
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
    private long listenerRetryAt;
    private String lastListenerError = "";
    private NodeApi nodes;
    private AuthApi auth;
    private final BroadcastReceiver interactiveReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context ignored, Intent intent) {
            String action = intent == null ? "" : intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                screenInteractive = false;
            } else if (Intent.ACTION_SCREEN_ON.equals(action)
                    || BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
                if (Intent.ACTION_SCREEN_ON.equals(action)) screenInteractive = true;
                if (active && !parkedWithoutService) {
                    if (isServiceBound()) {
                        idlePollMs = targetNodePollMs(screenInteractive);
                        schedulePoll(0);
                    } else {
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
    private boolean authorizing;
    private int generation;
    private int authorizeGeneration;
    private int pollSequence;
    private int lastPollResult;
    private long idlePollMs = NODE_POLL_MS;
    private String status = "通信服务未启动";
    private String environmentSummary = "未检查";
    private String lastPollError = "";
    private String lastCheckError = "";
    private String lastNodeSignature = "";
    private List<String> connectedDevices = List.of();
    private boolean emptyNodesLogged;
    private boolean preferBluetoothWatch;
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
            bindWaitTimedOut = false;
            lastPollError = "";
            schedulePoll(0);
        }
    }

    void recheckParkedService() {
        if (!active) return;
        if (parkedWithoutService) {
            ProbeDecision decision = runProbe();
            if (decision.startSdkPolling()) {
                parkedWithoutService = false;
                startSdkSessionAfterProbe();
            }
            return;
        }
        if (!isServiceBound()) {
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
        return environmentSummary;
    }

    boolean isAuthorizing() {
        return active && authorizing;
    }

    boolean hasVerifiedWearApp() { return !verifiedWearApps.isEmpty(); }

    boolean canAuthorize() {
        return active && listener == null && !permissionNeeded.isEmpty() && !authorizing;
    }

    void authorize() {
        if (!canAuthorize()) return;
        String node = permissionNeeded.iterator().next();
        int requestGeneration = generation;
        authorizing = true;
        authorizeGeneration = requestGeneration;
        main.removeCallbacks(authorizeTimeout);
        main.postDelayed(authorizeTimeout, AUTHORIZE_TIMEOUT_MS);
        setStatus("请在小米运动健康中确认设备授权");
        diagnostics.log("发起小米设备授权", "目标节点 " + WearDiagnostics.formatNodeLabel(node, ""), false);
        try {
            auth.requestPermission(node, Permission.DEVICE_MANAGER)
                    .addOnSuccessListener(granted -> main.post(() -> {
                        if (!active || generation != requestGeneration) return;
                        cancelAuthorizationWait();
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
                        if (hasDeviceManager && connected.contains(node)) {
                            permissionNeeded.remove(node);
                            diagnostics.log("设备授权已通过", String.join(", ", grantedNames), false);
                            prepareListener(node, requestGeneration);
                            return;
                        }
                        if (grantedNames.isEmpty() && !connected.contains(node)) {
                            permissionNeeded.remove(node);
                        }
                        diagnostics.log("设备授权未授予",
                                grantedNames.isEmpty() ? "未返回已授予权限" : "返回权限: " + String.join(", ", grantedNames),
                                true);
                        setStatus("小米设备通信权限未授予");
                    }))
                    .addOnFailureListener(error -> main.post(() -> authorizationFailed(requestGeneration, node, error)));
        } catch (RuntimeException unavailable) {
            authorizationFailed(requestGeneration, node, unavailable);
        }
    }

    private void onAuthorizeTimeout() {
        if (!active || !authorizing || generation != authorizeGeneration) return;
        authorizing = false;
        diagnostics.log(
                "设备授权超时",
                "15 秒内未收到小米运动健康回调。请检查「小米运动健康」的后台弹出界面权限，并确认手表是否运行 Vela 系统且已安装腕上车控 RPK",
                true);
        setStatus("设备授权超时，请检查小米运动健康后重试");
    }

    private void cancelAuthorizationWait() {
        authorizing = false;
        main.removeCallbacks(authorizeTimeout);
    }

    private void authorizationFailed(int requestGeneration, String node, Throwable error) {
        if (!active || generation != requestGeneration) return;
        cancelAuthorizationWait();
        if (WearDiagnostics.isMissingWearAppError(error)) {
            permissionNeeded.remove(node);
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
        generation++;
        lastPollError = "";
        lastCheckError = "";
        lastNodeSignature = "";
        emptyNodesLogged = false;
        startSdkSession();
    }

    private void startSdkSession() {
        ProbeDecision decision = runProbe();
        if (!decision.startSdkPolling()) {
            parkedWithoutService = true;
            setStatus(decision.parkedStatus());
            return;
        }
        startSdkSessionAfterProbe();
    }

    private void startSdkSessionAfterProbe() {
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
        registering.clear();
        checkedWearApp.clear();
        verifiedWearApps.clear();
        missingWearApps.clear();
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
        try {
            messages.sendMessage(node, text.getBytes(StandardCharsets.UTF_8))
                    .addOnFailureListener(error -> main.post(() -> {
                        String detail = WearDiagnostics.describeSdkError(error);
                        Log.w(TAG, "sendMessage failed: " + detail, error);
                        onFailure.accept(detail);
                    }));
        } catch (RuntimeException unavailable) {
            onFailure.accept(WearDiagnostics.describeSdkError(unavailable));
        }
    }

    static long targetNodePollMs(boolean screenInteractive) {
        return screenInteractive ? NODE_POLL_MS : SCREEN_OFF_NODE_POLL_MS;
    }

    private void registerInteractiveReceiver() {
        if (interactiveReceiverRegistered) return;
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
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

    private boolean isServiceBound() {
        return nodes != null && nodes.apiClient != null && nodes.apiClient.f != null;
    }

    private void requestServiceBindIfNeeded() {
        if (nodes == null || nodes.apiClient == null || nodes.apiClient.f != null) return;
        if (!nodes.apiClient.d) {
            try {
                nodes.apiClient.a();
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void clearPendingSdkQueue() {
        if (nodes == null || nodes.apiClient == null || nodes.apiClient.e == null) return;
        synchronized (nodes.apiClient.e) {
            nodes.apiClient.e.clear();
        }
    }

    private void poll() {
        if (!active || parkedWithoutService || nodes == null) return;
        invalidateNodePoll();
        if (!isServiceBound()) {
            requestServiceBindIfNeeded();
            if (!bindWaitTimedOut) {
                ++pollSequence;
                // Wait for onServiceConnected() before calling getConnectedNodes(); calling NodeApi while
                // unbound appends dead tasks into apiClient.e indefinitely without invoking callbacks.
                main.postDelayed(nodePollTimeout, NODE_REPLY_TIMEOUT_MS);
            }
            return;
        }
        bindWaitTimedOut = false;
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
        if (!isServiceBound()) {
            bindWaitTimedOut = true;
            clearPendingSdkQueue();
            handlePollFailure(SERVICE_UNRESPONSIVE_HINT, null, false);
            return;
        }
        handlePollFailure(SERVICE_UNRESPONSIVE_HINT, null, true);
    }

    private void pollFailed(Throwable error) {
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
        lastPollError = "";
        Set<String> current = new HashSet<>();
        List<String> labels = new ArrayList<>();
        List<String> devices = new ArrayList<>();
        for (Node node : result) {
            if (node != null && node.id != null && !node.id.isEmpty() && current.add(node.id)) {
                String label = WearDiagnostics.formatNodeLabel(node.id, node.name);
                labels.add(label);
                String name = node.name == null ? "" : node.name.trim();
                devices.add((name.isEmpty() ? "小米穿戴设备 (" + label + ")" : name) + " · 小米运动健康");
            }
        }
        if (!current.isEmpty()) {
            everConnectedNode = true;
        }
        for (String previous : connected) {
            if (!current.contains(previous)) onDisconnect.accept(previous);
        }
        connected.clear();
        connected.addAll(current);
        if (listener != null && !current.contains(listener.node())) retireListener();
        else if (listenerRetiring) removeRetiredListener();
        permissionNeeded.retainAll(current);
        registering.retainAll(current);
        checkedWearApp.retainAll(current);
        missingWearApps.retainAll(current);
        boolean verifiedAppsChanged = verifiedWearApps.retainAll(current);
        // MessageApi remains push-driven while screen is off; slow down discovery IPC during standby.
        long nextPollMs = targetNodePollMs(screenInteractive);
        idlePollMs = nextPollMs;
        schedulePoll(nextPollMs);
        devices.sort(String::compareTo);
        updateConnectedDevices(devices);
        if (verifiedAppsChanged) onChange.run();
        if (current.isEmpty()) {
            lastNodeSignature = "";
            if (!emptyNodesLogged && deviceMode == WearDeviceMode.XIAOMI_VELA) {
                emptyNodesLogged = true;
                diagnostics.log("小米运动健康暂未返回已连接设备", "请确认手表在小米运动健康内显示已连接", false);
            }
            setStatus("等待手环连接");
            return;
        }
        emptyNodesLogged = false;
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
        if (SystemClock.elapsedRealtime() < listenerRetryAt) return;
        List<String> candidates = new ArrayList<>(current);
        candidates.sort(String::compareTo);
        for (String id : candidates) {
            if ((authorizing && permissionNeeded.contains(id)) || !registering.add(id)) continue;
            auth.checkPermission(id, Permission.DEVICE_MANAGER).addOnSuccessListener(granted -> main.post(() -> {
                if (!active || generation != requestGeneration || !connected.contains(id)) return;
                registering.remove(id);
                lastCheckError = "";
                if (Boolean.TRUE.equals(granted)) {
                    permissionNeeded.remove(id);
                    prepareListener(id, requestGeneration);
                } else {
                    permissionNeeded.add(id);
                    if (listener == null) setStatus("手环已连接，请授权设备通信");
                }
            })).addOnFailureListener(error -> main.post(() -> {
                if (!active || generation != requestGeneration || !connected.contains(id)) return;
                registering.remove(id);
                String detail = WearDiagnostics.describeSdkError(error);
                if (WearDiagnostics.isMissingWearAppError(error)) {
                    permissionNeeded.remove(id);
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
            }));
        }
    }

    private void prepareListener(String id, int requestGeneration) {
        checkWearAppInstalled(id, requestGeneration);
        // A single node can report installation late. With several nodes, prefer a verified RPK.
        if (connected.size() == 1 || verifiedWearApps.contains(id)) register(id, requestGeneration);
    }

    private void register(String id, int requestGeneration) {
        // The SDK client has one process-wide listener slot, even though its API takes a node ID.
        if (!active || generation != requestGeneration || !connected.contains(id) || listener != null) return;
        clearListenerFromLostService();
        Object token = new Object();
        OnMessageReceivedListener callback = (device, data) -> main.post(() -> {
            if (!active || generation != requestGeneration || listener == null || listener.token() != token
                    || listenerRetiring || !connected.contains(id) || !id.equals(device)) return;
            listenerReady = true;
            setStatus("已收到手环消息");
            receiver.onMessage(id, data);
        });
        listener = new Registration(id, token, callback);
        int operation = beginListenerOperation();
        try {
            messages.addListener(id, callback).addOnSuccessListener(value -> main.post(() -> {
                if (!finishListenerOperation(operation)) return;
                lostServiceListener = null;
                lastListenerError = "";
                if (listenerRetiring || !active) {
                    removeRetiredListener();
                    return;
                }
                listenerReady = true;
                if (!status.equals("已收到手环消息")) setStatus("手环已连接，等待打开腕上车控");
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
        if (!active) return;
        if (clearListenerFromLostService()) {
            schedulePoll(0);
            return;
        }
        if (error instanceof IllegalStateException && "you have registered".equals(error.getMessage())
                && retiredListener != null && messages.apiClient.l == retiredListener.callback()) {
            listener = retiredListener;
            retireListener();
            return;
        }
        reportListenerFailure("消息监听注册失败", error);
    }

    private void retireListener() {
        if (listener == null) return;
        listenerReady = false;
        listenerRetiring = true;
        removeRetiredListener();
    }

    private void removeRetiredListener() {
        if (listenerPending || SystemClock.elapsedRealtime() < listenerRetryAt) return;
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
        if (error == null || error instanceof IllegalStateException && "you have not registered".equals(error.getMessage())) {
            retiredListener = listener;
            clearListenerState();
            lastListenerError = "";
        } else {
            reportListenerFailure("清理旧的小米消息监听失败", error);
        }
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
        if (listenerReady && active) onDisconnect.accept(listener.node());
        listenerReady = false;
        listenerRetiring = true;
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
        listenerRetryAt = 0;
    }

    private boolean clearListenerFromLostService() {
        // SDK 1.4 keeps this local callback after its remote service dies. Only clear our own old callback.
        if (lostServiceListener == null || messages.apiClient.l != lostServiceListener.callback()) return false;
        messages.apiClient.l = null;
        return true;
    }

    private void checkWearAppInstalled(String id, int requestGeneration) {
        if (!checkedWearApp.add(id)) return;
        try {
            nodes.isWearAppInstalled(id)
                    .addOnSuccessListener(installed -> main.post(() -> {
                        if (!active || generation != requestGeneration || !connected.contains(id)) return;
                        if (Boolean.TRUE.equals(installed)) {
                            missingWearApps.remove(id);
                            if (verifiedWearApps.add(id)) onChange.run();
                            diagnostics.log("穿戴端应用已就绪", "手表/手环已安装腕上车控 RPK", false);
                            register(id, requestGeneration);
                        } else {
                            checkedWearApp.remove(id);
                            if (missingWearApps.add(id)) diagnostics.log("穿戴端未检测到腕上车控",
                                    "小米运动健康报告该设备未安装包名 " + BuildConfig.APPLICATION_ID + " 的 RPK，或不支持 Vela 应用",
                                    true);
                        }
                    }))
                    .addOnFailureListener(error -> main.post(() -> {
                        if (!active || generation != requestGeneration || !connected.contains(id)) return;
                        checkedWearApp.remove(id);
                        String detail = WearDiagnostics.describeSdkError(error);
                        if (missingWearApps.add(id)) {
                            Log.w(TAG, "isWearAppInstalled failed: " + detail, error);
                            diagnostics.log("穿戴端应用安装状态未知", detail, true);
                        }
                    }));
        } catch (RuntimeException unavailable) {
            checkedWearApp.remove(id);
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
