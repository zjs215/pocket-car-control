package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.util.Log;

import com.huawei.wearengine.HiWear;
import com.huawei.wearengine.WearEngineException;
import com.huawei.wearengine.auth.AuthCallback;
import com.huawei.wearengine.auth.Permission;
import com.huawei.wearengine.client.ServiceConnectionListener;
import com.huawei.wearengine.client.WearEngineClient;
import com.huawei.wearengine.common.WearEngineErrorCode;
import com.huawei.wearengine.device.Device;
import com.huawei.wearengine.monitor.MonitorData;
import com.huawei.wearengine.monitor.MonitorItem;
import com.huawei.wearengine.monitor.MonitorListener;
import com.huawei.wearengine.p2p.Message;
import com.huawei.wearengine.p2p.P2pClient;
import com.huawei.wearengine.p2p.Receiver;
import com.huawei.wearengine.p2p.SendCallback;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Phone-side {@link WearTransport} bridging Huawei Lite Wearable watches (WATCH GT 3–7 / Pro,
 * WATCH FIT 2–4, WATCH Ultimate) and HarmonyOS NEXT Stage watches (WATCH 5 / 6+ / Ultimate 2) via
 * Huawei Wear Engine P2P + {@link HuaweiFrameCodec} 1 KB chunking and a single-threaded serial
 * {@code MESSAGE_TYPE_FILE} media queue for real vehicle images and online theme wallpapers.
 *
 * <p>Zero background overhead when {@link WearDeviceMode#HUAWEI} is not active: no SDK client or
 * Huawei Health Binder connection is opened until {@link #connect()} is called.
 */
final class HuaweiWearEngineLink implements WearTransport {
    private static final String TAG = "HuaweiWearEngineLink";
    static final String NODE_PREFIX = "huawei:";
    private static final long RECONNECT_BACKOFF_MS = 4_500L;
    private static final int MAX_QUEUED_FILES = 12;

    record DeviceInfo(String uuid, String name, String model, boolean connected, boolean p2pSupported) {
        String displayName() {
            if (name != null && !name.isBlank()) return name.trim();
            if (model != null && !model.isBlank()) return model.trim();
            return "华为手表";
        }
    }

    interface SdkGateway {
        boolean isHealthInstalled();
        void bindService(Runnable onServiceConnect, Runnable onServiceDisconnect);
        void checkDeviceManagerPermission(Consumer<Boolean> onResult, Consumer<Exception> onError);
        void requestDeviceManagerPermission(Runnable onGranted, Runnable onCancelled, Consumer<Exception> onError);
        void queryBondedDevices(Consumer<List<DeviceInfo>> onResult, Consumer<Exception> onError);
        void subscribeConnectionMonitor(String deviceUuid, Consumer<Boolean> onConnectionChanged);
        void registerP2pReceiver(String deviceUuid, String watchPkg, String watchCertSha256,
                                 Consumer<byte[]> onDataPacket, Runnable onRegistered, Consumer<Exception> onError);
        void pingWatchApp(String deviceUuid, String watchPkg, Consumer<Integer> onPingCode, Consumer<Exception> onError);
        void sendDataPacket(String deviceUuid, String watchPkg, String watchCertSha256,
                            byte[] packet, Consumer<Integer> onResultCode, Consumer<Exception> onError);
        void sendFilePacket(String deviceUuid, String watchPkg, String watchCertSha256,
                            File file, Consumer<Integer> onResultCode, Consumer<Exception> onError);
        void releaseAll();
    }

    private record QueuedFile(String node, String deviceUuid, File file, Consumer<Boolean> callback) {}

    private final Context context;
    private final SharedPreferences prefs;
    private final Executor mainExecutor;
    private final BiConsumer<Runnable, Long> delayedScheduler;
    private final Consumer<Runnable> cancelDelayed;
    private final ReceiverAdapter inboundReceiver;
    private final Consumer<String> disconnected;
    private final Runnable changed;
    private final DiagnosticSink diagnostics;
    private final SdkGateway sdk;
    private final LongSupplier clock;
    private final File fileStagingDir;

    private final HuaweiFrameCodec.Assembler assembler = new HuaweiFrameCodec.Assembler();
    private final Deque<QueuedFile> fileQueue = new ArrayDeque<>();
    private final Runnable retryConnectTask = this::retryDiscoveryIfRunning;

    private boolean running;
    private boolean permissionGranted;
    private boolean canAuthorize;
    private boolean authorizing;
    private boolean receiverRegistered;
    private int registration;
    private String registeredPeer = "";
    private int probeSequence;
    private boolean fileTransferInFlight;
    private String activeDeviceUuid = "";
    private String activeDeviceLabel = "";
    private String activeDeviceModel = "";
    private String activeNode = "";
    private String statusText = "华为穿戴通信未启动";
    private int lastPingCode;

    private interface ReceiverAdapter {
        void onMessage(String node, byte[] data);
    }

    HuaweiWearEngineLink(Context context, Handler main, WearTransport.Receiver receiver,
                         Consumer<String> disconnected, Runnable changed, DiagnosticSink diagnostics) {
        this(
                context,
                context.getSharedPreferences("garage_prefs", Context.MODE_PRIVATE),
                main::post,
                main::postDelayed,
                main::removeCallbacks,
                receiver,
                disconnected,
                changed,
                diagnostics,
                new RealSdkGateway(context),
                System::currentTimeMillis,
                new File(context.getCacheDir(), "huawei_wear_files"));
    }

    HuaweiWearEngineLink(Context context,
                         SharedPreferences prefs,
                         Executor mainExecutor,
                         BiConsumer<Runnable, Long> delayedScheduler,
                         Consumer<Runnable> cancelDelayed,
                         WearTransport.Receiver receiver,
                         Consumer<String> disconnected,
                         Runnable changed,
                         DiagnosticSink diagnostics,
                         SdkGateway sdk,
                         LongSupplier clock,
                         File fileStagingDir) {
        this.context = context;
        this.prefs = prefs;
        this.mainExecutor = mainExecutor;
        this.delayedScheduler = delayedScheduler;
        this.cancelDelayed = cancelDelayed;
        this.inboundReceiver = receiver::onMessage;
        this.disconnected = disconnected;
        this.changed = changed;
        this.diagnostics = diagnostics;
        this.sdk = sdk;
        this.clock = clock;
        this.fileStagingDir = fileStagingDir;
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of(
                Capability.HUAWEI_AUTHORIZE,
                Capability.THEME_SYNC,
                Capability.BAND_DISPLAY,
                Capability.COMPACT_CONFIRM_ACK);
    }

    @Override
    public Availability probe() {
        if (!sdk.isHealthInstalled()) return Availability.MISSING_DEPENDENCY;
        return permissionGranted ? Availability.READY : Availability.MISSING_PERMISSION;
    }

    @Override
    public void connect() {
        if (running) return;
        running = true;
        assembler.clear();
        if (!sdk.isHealthInstalled()) {
            canAuthorize = false;
            authorizing = false;
            updateStatus("未安装华为运动健康（请先安装并连接手表）", true, "未检测到华为运动健康 com.huawei.health");
            return;
        }
        updateStatus("正在连接华为运动健康…", false, "");
        sdk.bindService(
                () -> mainExecutor.execute(() -> {
                    if (!running) return;
                    checkPermissionAndDiscover();
                }),
                () -> mainExecutor.execute(() -> {
                    if (!running) return;
                    handleTransportDrop("华为运动健康服务已断开，正在等待重连…");
                    scheduleReconnect();
                }));
        checkPermissionAndDiscover();
    }

    void reconnect() {
        if (!running) {
            connect();
            return;
        }
        cancelDelayed.accept(retryConnectTask);
        if (!sdk.isHealthInstalled()) {
            updateStatus("未安装华为运动健康（请先安装并连接手表）", false, "");
            return;
        }
        checkPermissionAndDiscover();
    }

    boolean canAuthorize() {
        return running && canAuthorize && !authorizing;
    }

    boolean isAuthorizing() {
        return running && authorizing;
    }

    boolean isPermissionGranted() {
        return permissionGranted;
    }

    void authorize() {
        if (!running || authorizing) return;
        if (!sdk.isHealthInstalled()) {
            updateStatus("未安装华为运动健康（请先安装并连接手表）", true, "授权前需安装华为运动健康");
            return;
        }
        authorizing = true;
        canAuthorize = false;
        updateStatus("正在拉起华为运动健康授权（若无弹窗请开启运动健康后台弹出界面）…", false, "");
        sdk.requestDeviceManagerPermission(
                () -> mainExecutor.execute(() -> {
                    if (!running) return;
                    authorizing = false;
                    permissionGranted = true;
                    canAuthorize = false;
                    logEvent("华为穿戴授权成功", "已获取运动健康设备通信权限", false);
                    discoverBondedWatches();
                }),
                () -> mainExecutor.execute(() -> {
                    if (!running) return;
                    authorizing = false;
                    permissionGranted = false;
                    canAuthorize = true;
                    updateStatus("未完成华为运动健康授权 · 点击重试", true, "用户取消或系统拦截了运动健康授权弹窗");
                }),
                err -> mainExecutor.execute(() -> {
                    if (!running) return;
                    authorizing = false;
                    canAuthorize = true;
                    handleWearEngineError("授权华为运动健康失败", err);
                }));
    }

    private void checkPermissionAndDiscover() {
        sdk.checkDeviceManagerPermission(
                granted -> mainExecutor.execute(() -> {
                    if (!running) return;
                    permissionGranted = Boolean.TRUE.equals(granted);
                    if (!permissionGranted) {
                        canAuthorize = true;
                        authorizing = false;
                        updateStatus("请点击授权华为穿戴通信", false, "");
                        return;
                    }
                    canAuthorize = false;
                    discoverBondedWatches();
                }),
                err -> mainExecutor.execute(() -> {
                    if (!running) return;
                    handleWearEngineError("检查华为穿戴权限失败", err);
                }));
    }

    private void discoverBondedWatches() {
        sdk.queryBondedDevices(
                devices -> mainExecutor.execute(() -> {
                    if (!running) return;
                    onDevicesQueried(devices == null ? List.of() : devices);
                }),
                err -> mainExecutor.execute(() -> {
                    if (!running) return;
                    handleWearEngineError("查询华为穿戴设备失败", err);
                }));
    }

    private String resolveActivePeerIdentity() {
        return HuaweiWearConfig.peerIdentityForDevice(prefs, activeDeviceLabel, activeDeviceModel);
    }

    private void onDevicesQueried(List<DeviceInfo> devices) {
        if (devices.isEmpty()) {
            handleTransportDrop("华为运动健康暂未配对穿戴设备");
            return;
        }
        DeviceInfo chosen = selectBestDevice(devices);
        if (chosen == null || !chosen.connected()) {
            String candidateName = chosen == null ? "华为手表" : chosen.displayName();
            handleTransportDrop("等待华为手表连接（" + candidateName + " 未在运动健康中连接）");
            if (chosen != null && !chosen.uuid().isEmpty()) {
                sdk.subscribeConnectionMonitor(chosen.uuid(), online -> mainExecutor.execute(() -> {
                    if (running && Boolean.TRUE.equals(online)) discoverBondedWatches();
                }));
            }
            return;
        }

        String nextNode = NODE_PREFIX + chosen.uuid();
        boolean switchedDevice = !Objects.equals(activeDeviceUuid, chosen.uuid());
        if (switchedDevice && !activeNode.isEmpty()) {
            disconnected.accept(activeNode);
            receiverRegistered = false;
        }
        activeDeviceUuid = chosen.uuid();
        activeDeviceLabel = chosen.displayName();
        activeDeviceModel = chosen.model() == null ? "" : chosen.model().trim();
        activeNode = nextNode;
        if (prefs != null) {
            prefs.edit()
                    .putString(HuaweiWearConfig.PREF_LAST_DEVICE_NAME, activeDeviceLabel)
                    .putString(HuaweiWearConfig.PREF_LAST_DEVICE_MODEL, activeDeviceModel)
                    .putString(HuaweiWearConfig.PREF_LAST_DEVICE_UUID, activeDeviceUuid)
                    .apply();
        }

        sdk.subscribeConnectionMonitor(chosen.uuid(), online -> mainExecutor.execute(() -> {
            if (!running) return;
            if (Boolean.TRUE.equals(online)) {
                discoverBondedWatches();
            } else {
                handleTransportDrop("手表蓝牙已断开，等待华为运动健康重连…");
            }
        }));

        String watchPkg = HuaweiWearConfig.watchPackageName();
        String watchCert = resolveActivePeerIdentity();
        if (watchCert.isEmpty()) {
            receiverRegistered = false;
            boolean isStage = HuaweiWearConfig.isStageWatchDevice(activeDeviceLabel, activeDeviceModel);
            String hint = isStage ? "（待配置表端 appIdentifier / .p7b 凭据）" : "（待配置表端证书指纹）";
            updateStatus("手表已连接 · " + activeDeviceLabel + hint, false, "");
            sdk.pingWatchApp(chosen.uuid(), watchPkg,
                    code -> mainExecutor.execute(() -> {
                        if (!running) return;
                        lastPingCode = code == null ? 0 : code;
                    }),
                    ignored -> {});
            return;
        }

        if (!receiverRegistered || switchedDevice || !watchCert.equals(registeredPeer)) {
            registerReceiverAndPing(chosen, watchPkg, watchCert);
        } else {
            pingConnectedWatch(chosen, watchPkg);
        }
    }

    static DeviceInfo selectBestDevice(List<DeviceInfo> devices) {
        if (devices == null || devices.isEmpty()) return null;
        DeviceInfo connectedP2p = null;
        DeviceInfo anyConnected = null;
        for (DeviceInfo item : devices) {
            if (item == null || item.uuid() == null || item.uuid().isBlank()) continue;
            if (item.connected()) {
                if (item.p2pSupported()) {
                    connectedP2p = item;
                    break;
                }
                if (anyConnected == null) anyConnected = item;
            }
        }
        if (connectedP2p != null) return connectedP2p;
        if (anyConnected != null) return anyConnected;
        return devices.get(0);
    }

    private void registerReceiverAndPing(DeviceInfo device, String watchPkg, String watchCert) {
        int generation = ++registration;
        receiverRegistered = false;
        assembler.clear();
        String mode = HuaweiWearConfig.peerIdentityModeLabel(watchCert, watchPkg);
        sdk.registerP2pReceiver(
                device.uuid(),
                watchPkg,
                watchCert,
                packet -> mainExecutor.execute(() -> {
                    if (!running || generation != registration || !device.uuid().equals(activeDeviceUuid)) return;
                    byte[] complete = assembler.accept(packet, clock.getAsLong());
                    if (complete != null) {
                        if (!"已收到手表消息".equals(statusText)) {
                            statusText = "已收到手表消息";
                            logEvent("华为穿戴通道", mode + " · 收到首条完整消息", false);
                            changed.run();
                        }
                        inboundReceiver.onMessage(activeNode, complete);
                    }
                }),
                () -> mainExecutor.execute(() -> {
                    if (!running || generation != registration || !device.uuid().equals(activeDeviceUuid)) return;
                    registeredPeer = watchCert;
                    receiverRegistered = true;
                    logEvent("华为穿戴通道", mode + " · 监听注册成功，等待手表消息", false);
                    updateStatus("手表已连接 · " + device.displayName() + "（等待打开腕上车控）", false, "");
                    pingConnectedWatch(device, watchPkg);
                }),
                err -> mainExecutor.execute(() -> {
                    if (!running || generation != registration || !device.uuid().equals(activeDeviceUuid)) return;
                    receiverRegistered = false;
                    handleWearEngineError("注册华为手表消息监听失败", err);
                }));
    }

    void probePhoneToWatch(Consumer<String> result) {
        if (!running || !receiverRegistered || activeDeviceUuid.isEmpty()
                || !registeredPeer.equals(resolveActivePeerIdentity())) {
            result.accept("请先重新连接华为手表并等待监听注册");
            return;
        }
        int sequence = ++probeSequence;
        int generation = registration;
        Consumer<String> finish = message -> {
            if (sequence != probeSequence) return;
            probeSequence++;
            if (generation != registration || !receiverRegistered) message = "连接已变化，请重试";
            logEvent("手机发往手表", message, false);
            result.accept(message);
        };
        delayedScheduler.accept(() -> finish.accept("测试发送超时"), 8000L);
        byte[] packet = "{\"v\":1,\"type\":\"probe\",\"id\":\"phone_probe\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        sdk.sendDataPacket(activeDeviceUuid, HuaweiWearConfig.watchPackageName(), registeredPeer, packet,
                code -> mainExecutor.execute(() -> finish.accept(code != null && code == WearEngineErrorCode.ERROR_CODE_COMM_SUCCESS
                        ? "手机发送成功，请在手表点同步验证回程" : "测试发送失败，返回码 " + code)),
                error -> mainExecutor.execute(() -> finish.accept("测试发送异常，错误码 " + extractErrorCode(error))));
    }

    private void pingConnectedWatch(DeviceInfo device, String watchPkg) {
        int generation = registration;
        sdk.pingWatchApp(
                device.uuid(),
                watchPkg,
                code -> mainExecutor.execute(() -> {
                    if (!running || generation != registration || code == null) return;
                    lastPingCode = code;
                    if (code == WearEngineErrorCode.ERROR_CODE_P2P_WATCH_APP_NOT_EXIT) {
                        updateStatus("手表已连接 · " + device.displayName() + "（表端尚未安装腕上车控）",
                                true, device.displayName() + " 返回 200：手表尚未安装腕上车控 .hap");
                    } else if (code == WearEngineErrorCode.ERROR_CODE_P2P_WATCH_APP_RUNNING
                            && !"已收到手表消息".equals(statusText)) {
                        updateStatus("手表应用已运行 · 等待同步消息", false, "");
                    }
                }),
                ignored -> {});
    }

    @Override
    public void send(String node, String text, Consumer<String> onFailure) {
        Consumer<String> fail = onFailure == null ? ignored -> {} : onFailure;
        if (!running || activeDeviceUuid.isEmpty() || !Objects.equals(activeNode, node)) {
            fail.accept("not_connected");
            return;
        }
        String watchCert = resolveActivePeerIdentity();
        if (watchCert.isEmpty()) {
            fail.accept("missing_watch_cert_fingerprint");
            return;
        }
        List<byte[]> frames;
        try {
            frames = HuaweiFrameCodec.encodeOutbound(text);
        } catch (RuntimeException invalid) {
            fail.accept("frame_encode_error");
            return;
        }
        if (frames.isEmpty()) {
            fail.accept("empty_payload");
            return;
        }
        sendFramesSequentially(activeDeviceUuid, HuaweiWearConfig.watchPackageName(), watchCert, frames, 0, fail);
    }

    private void sendFramesSequentially(String deviceUuid,
                                        String watchPkg,
                                        String watchCert,
                                        List<byte[]> frames,
                                        int index,
                                        Consumer<String> onFailure) {
        if (index >= frames.size()) return;
        if (!running || !Objects.equals(activeDeviceUuid, deviceUuid)) {
            onFailure.accept("session_closed");
            return;
        }
        sdk.sendDataPacket(
                deviceUuid,
                watchPkg,
                watchCert,
                frames.get(index),
                resultCode -> mainExecutor.execute(() -> {
                    int code = resultCode == null ? -1 : resultCode;
                    if (code == WearEngineErrorCode.ERROR_CODE_COMM_SUCCESS) {
                        sendFramesSequentially(deviceUuid, watchPkg, watchCert, frames, index + 1, onFailure);
                    } else {
                        onFailure.accept("p2p_code_" + code);
                        if (code == WearEngineErrorCode.ERROR_CODE_COMM_FAIL
                                || code == WearEngineErrorCode.ERROR_CODE_DEVICE_IS_NOT_CONNECTED) {
                            scheduleReconnect();
                        }
                    }
                }),
                err -> mainExecutor.execute(() -> {
                    onFailure.accept(describeErrorCode(err));
                }));
    }

    /**
     * Enqueues a binary asset (PNG car cutout or 48 KB PNG scene/online wallpaper) onto the
     * single-threaded {@code MESSAGE_TYPE_FILE} transfer queue so concurrent file transfers never
     * collide with {@code ERROR_CODE_INVALID_FILE (10)} or block P2P control commands.
     */
    boolean enqueueFileTransfer(String node, String fileName, byte[] content, Consumer<Boolean> callback) {
        Consumer<Boolean> done = callback == null ? ignored -> {} : callback;
        if (!running || activeDeviceUuid.isEmpty() || !Objects.equals(activeNode, node)
                || fileName == null || !fileName.matches("[A-Za-z0-9._-]{4,80}")
                || content == null || content.length == 0) {
            done.accept(false);
            return false;
        }
        String watchCert = resolveActivePeerIdentity();
        if (watchCert.isEmpty()) {
            done.accept(false);
            return false;
        }
        if (fileQueue.size() >= MAX_QUEUED_FILES) {
            QueuedFile dropped = fileQueue.pollFirst();
            if (dropped != null) {
                safeDelete(dropped.file());
                dropped.callback().accept(false);
            }
        }
        if (!fileStagingDir.exists() && !fileStagingDir.mkdirs()) {
            done.accept(false);
            return false;
        }
        File staged = new File(fileStagingDir, fileName);
        try (FileOutputStream out = new FileOutputStream(staged, false)) {
            out.write(content);
            out.flush();
        } catch (IOException ioFailure) {
            safeDelete(staged);
            done.accept(false);
            return false;
        }
        fileQueue.addLast(new QueuedFile(node, activeDeviceUuid, staged, done));
        drainNextFile();
        return true;
    }

    private void drainNextFile() {
        if (fileTransferInFlight || fileQueue.isEmpty()) return;
        QueuedFile next = fileQueue.pollFirst();
        if (next == null) return;
        if (!running || !Objects.equals(activeDeviceUuid, next.deviceUuid()) || !next.file().isFile()) {
            safeDelete(next.file());
            next.callback().accept(false);
            drainNextFile();
            return;
        }
        String watchCert = resolveActivePeerIdentity();
        if (watchCert.isEmpty()) {
            safeDelete(next.file());
            next.callback().accept(false);
            drainNextFile();
            return;
        }
        fileTransferInFlight = true;
        sdk.sendFilePacket(
                next.deviceUuid(),
                HuaweiWearConfig.watchPackageName(),
                watchCert,
                next.file(),
                code -> mainExecutor.execute(() -> {
                    fileTransferInFlight = false;
                    safeDelete(next.file());
                    boolean ok = code != null && code == WearEngineErrorCode.ERROR_CODE_COMM_SUCCESS;
                    next.callback().accept(ok);
                    drainNextFile();
                }),
                err -> mainExecutor.execute(() -> {
                    fileTransferInFlight = false;
                    safeDelete(next.file());
                    next.callback().accept(false);
                    drainNextFile();
                }));
    }

    @Override
    public void close() {
        if (!running) return;
        running = false;
        canAuthorize = false;
        authorizing = false;
        receiverRegistered = false;
        fileTransferInFlight = false;
        cancelDelayed.accept(retryConnectTask);
        assembler.clear();
        while (!fileQueue.isEmpty()) {
            QueuedFile pending = fileQueue.pollFirst();
            if (pending != null) {
                safeDelete(pending.file());
                pending.callback().accept(false);
            }
        }
        registration++;
        String prevNode = activeNode;
        activeNode = "";
        activeDeviceUuid = "";
        activeDeviceLabel = "";
        activeDeviceModel = "";
        statusText = "华为穿戴通信未启动";
        sdk.releaseAll();
        if (!prevNode.isEmpty()) {
            disconnected.accept(prevNode);
        }
        changed.run();
    }

    @Override
    public String status() {
        return statusText;
    }

    @Override
    public List<String> connectedDevices() {
        if (!running || activeDeviceUuid.isEmpty() || activeDeviceLabel.isEmpty()) {
            return List.of();
        }
        return List.of(activeDeviceLabel + " · 华为运动健康");
    }

    boolean isConnected() {
        return running && !activeDeviceUuid.isEmpty();
    }

    int lastPingCode() {
        return lastPingCode;
    }

    String targetSummary() {
        if (!activeDeviceLabel.isEmpty()) return activeDeviceLabel;
        if (prefs == null) return "";
        return prefs.getString(HuaweiWearConfig.PREF_LAST_DEVICE_NAME, "");
    }

    private void retryDiscoveryIfRunning() {
        if (running && sdk.isHealthInstalled()) {
            checkPermissionAndDiscover();
        }
    }

    private void scheduleReconnect() {
        cancelDelayed.accept(retryConnectTask);
        delayedScheduler.accept(retryConnectTask, RECONNECT_BACKOFF_MS);
    }

    private void handleTransportDrop(String nextStatus) {
        registration++;
        String prevNode = activeNode;
        activeNode = "";
        activeDeviceUuid = "";
        activeDeviceLabel = "";
        activeDeviceModel = "";
        receiverRegistered = false;
        assembler.clear();
        if (!prevNode.isEmpty()) {
            disconnected.accept(prevNode);
        }
        updateStatus(nextStatus, false, "");
    }

    private void handleWearEngineError(String title, Exception err) {
        int code = extractErrorCode(err);
        String human = describeHuaweiErrorCode(code, err);
        if (code == WearEngineErrorCode.ERROR_CODE_USER_UNAUTHORIZED_IN_HEALTH
                || code == WearEngineErrorCode.ERROR_CODE_USER_UNAUTHORIZED_IN_WEAR_ENGINE) {
            permissionGranted = false;
            canAuthorize = true;
        }
        updateStatus("华为穿戴连接异常：" + human, true, title + " · " + human);
    }

    static int extractErrorCode(Throwable error) {
        Throwable cursor = error;
        for (int i = 0; i < 6 && cursor != null; i++) {
            if (cursor instanceof WearEngineException wee) {
                return wee.getErrorCode();
            }
            String msg = cursor.getMessage();
            if (msg != null) {
                try {
                    return Integer.parseInt(msg.trim());
                } catch (NumberFormatException ignored) {
                }
            }
            cursor = cursor.getCause();
        }
        return WearEngineErrorCode.ERROR_CODE_GENERIC;
    }

    static String describeErrorCode(Throwable error) {
        int code = extractErrorCode(error);
        return "code_" + code + "_" + describeHuaweiErrorCode(code, error);
    }

    static String describeHuaweiErrorCode(int code, Throwable error) {
        return switch (code) {
            case WearEngineErrorCode.ERROR_CODE_UNINSTALL_HEALTH ->
                    "未安装华为运动健康 (code 2)";
            case WearEngineErrorCode.ERROR_CODE_HEALTH_LOGOUT ->
                    "请先在华为运动健康登录华为账号 (code 3)";
            case WearEngineErrorCode.ERROR_CODE_UNBOUND_DEVICE ->
                    "华为运动健康尚未配对穿戴设备 (code 4)";
            case WearEngineErrorCode.ERROR_CODE_USER_UNAUTHORIZED_IN_HEALTH,
                 WearEngineErrorCode.ERROR_CODE_USER_UNAUTHORIZED_IN_WEAR_ENGINE ->
                    "尚未在运动健康完成设备权限授权 (code " + code + ")";
            case WearEngineErrorCode.ERROR_CODE_SCOPE_UNAUTHORIZED ->
                    "AGC 证书指纹或 Wear Engine 权限未生效，请核对 v3 签名指纹并清理运动健康缓存 (code 8)";
            case WearEngineErrorCode.ERROR_CODE_HEALTH_VERSION_IS_LOW ->
                    "华为运动健康版本过低，请升级至官方最新版 (code 14)";
            case WearEngineErrorCode.ERROR_CODE_HEALTH_NOT_AUTO_START ->
                    "请为华为运动健康开启自启动、关联启动与后台弹出界面 (code 15)";
            case WearEngineErrorCode.ERROR_CODE_DEVICE_IS_NOT_CONNECTED ->
                    "华为手表当前未连接蓝牙 (code 16)";
            default -> {
                String detail = error == null || error.getMessage() == null ? "" : error.getMessage().trim();
                yield detail.isEmpty() ? ("错误码 " + code) : ("错误码 " + code + " (" + detail + ")");
            }
        };
    }

    private void updateStatus(String nextStatus, boolean warn, String diagnosticDetail) {
        boolean changedNow = !Objects.equals(statusText, nextStatus);
        statusText = nextStatus;
        if (warn && diagnosticDetail != null && !diagnosticDetail.isEmpty()) {
            logEvent("华为穿戴通道", diagnosticDetail, true);
        }
        if (changedNow) {
            changed.run();
        }
    }

    private void logEvent(String title, String detail, boolean warning) {
        if (diagnostics != null) {
            diagnostics.log(title, detail, warning);
        } else {
            Log.i(TAG, title + ": " + detail);
        }
    }

    private static void safeDelete(File file) {
        if (file != null && file.exists() && !file.delete()) {
            file.deleteOnExit();
        }
    }

    /**
     * Production adapter binding {@link HiWear} clients only when invoked in {@link WearDeviceMode#HUAWEI}.
     */
    private static final class RealSdkGateway implements SdkGateway {
        private final Context appContext;
        private WearEngineClient serviceClient;
        private com.huawei.wearengine.p2p.Receiver activeP2pReceiver;
        private MonitorListener activeMonitorListener;
        private List<Device> cachedBonded = List.of();

        RealSdkGateway(Context context) {
            this.appContext = context.getApplicationContext();
        }

        @Override
        public boolean isHealthInstalled() {
            return HuaweiWearEnvironment.isHealthInstalled(appContext);
        }

        @Override
        public void bindService(Runnable onServiceConnect, Runnable onServiceDisconnect) {
            try {
                if (serviceClient == null) {
                    serviceClient = HiWear.getWearEngineClient(appContext, new ServiceConnectionListener() {
                        @Override public void onServiceConnect() {
                            onServiceConnect.run();
                        }
                        @Override public void onServiceDisconnect() {
                            onServiceDisconnect.run();
                        }
                    });
                }
                serviceClient.registerServiceConnectionListener();
            } catch (RuntimeException ignored) {
            }
        }

        @Override
        public void checkDeviceManagerPermission(Consumer<Boolean> onResult, Consumer<Exception> onError) {
            try {
                HiWear.getAuthClient(appContext)
                        .checkPermission(Permission.DEVICE_MANAGER)
                        .addOnSuccessListener(onResult::accept)
                        .addOnFailureListener(onError::accept);
            } catch (RuntimeException err) {
                onError.accept(err);
            }
        }

        @Override
        public void requestDeviceManagerPermission(Runnable onGranted, Runnable onCancelled, Consumer<Exception> onError) {
            try {
                AuthCallback callback = new AuthCallback() {
                    @Override public void onOk(Permission[] permissions) {
                        boolean hasDeviceMgr = false;
                        if (permissions != null) {
                            for (Permission p : permissions) {
                                if (p != null && Permission.DEVICE_MANAGER.getName().equals(p.getName())) {
                                    hasDeviceMgr = true;
                                    break;
                                }
                            }
                        }
                        if (hasDeviceMgr) onGranted.run();
                        else onCancelled.run();
                    }
                    @Override public void onCancel() {
                        onCancelled.run();
                    }
                };
                HiWear.getAuthClient(appContext)
                        .requestPermission(callback, Permission.DEVICE_MANAGER)
                        .addOnFailureListener(onError::accept);
            } catch (RuntimeException err) {
                onError.accept(err);
            }
        }

        @Override
        public void queryBondedDevices(Consumer<List<DeviceInfo>> onResult, Consumer<Exception> onError) {
            try {
                HiWear.getDeviceClient(appContext)
                        .getBondedDevices()
                        .addOnSuccessListener(devices -> {
                            List<Device> raw = devices == null ? List.of() : List.copyOf(devices);
                            cachedBonded = raw;
                            List<DeviceInfo> mapped = new java.util.ArrayList<>(raw.size());
                            for (Device d : raw) {
                                if (d == null) continue;
                                mapped.add(new DeviceInfo(
                                        d.getUuid() == null ? "" : d.getUuid(),
                                        d.getName() == null ? "" : d.getName(),
                                        d.getModel() == null ? "" : d.getModel(),
                                        d.isConnected(),
                                        d.getP2pCapability() != Device.DEVICE_CAPABILITY_NOT_SUPPORT));
                            }
                            mapped = List.copyOf(mapped);
                            onResult.accept(mapped);
                        })
                        .addOnFailureListener(onError::accept);
            } catch (RuntimeException err) {
                onError.accept(err);
            }
        }

        @Override
        public void subscribeConnectionMonitor(String deviceUuid, Consumer<Boolean> onConnectionChanged) {
            Device target = findDevice(deviceUuid);
            if (target == null) return;
            try {
                if (activeMonitorListener != null) {
                    HiWear.getMonitorClient(appContext).unregister(activeMonitorListener);
                }
                MonitorListener listener = (int errorCode, MonitorItem item, MonitorData data) -> {
                    if (data != null) {
                        int state = data.asInt();
                        // Wear Engine connection monitor: 3 = connected, others = disconnected/connecting
                        onConnectionChanged.accept(state == 3 || target.isConnected());
                    }
                };
                activeMonitorListener = listener;
                HiWear.getMonitorClient(appContext)
                        .register(target, MonitorItem.MONITOR_ITEM_CONNECTION, listener);
            } catch (RuntimeException ignored) {
            }
        }

        @Override
        public void registerP2pReceiver(String deviceUuid, String watchPkg, String watchCertSha256,
                                        Consumer<byte[]> onDataPacket, Runnable onRegistered, Consumer<Exception> onError) {
            Device target = findDevice(deviceUuid);
            if (target == null) {
                onError.accept(new IllegalStateException("Device not found: " + deviceUuid));
                return;
            }
            try {
                P2pClient p2p = HiWear.getP2pClient(appContext);
                p2p.setPeerPkgName(watchPkg);
                p2p.setPeerFingerPrint(watchCertSha256);
                if (activeP2pReceiver != null) {
                    p2p.unregisterReceiver(activeP2pReceiver);
                }
                com.huawei.wearengine.p2p.Receiver receiver = message -> {
                    if (message != null && message.getType() != Message.MESSAGE_TYPE_FILE) {
                        byte[] payload = message.getData();
                        if (payload != null && payload.length > 0) {
                            onDataPacket.accept(payload);
                        }
                    }
                };
                activeP2pReceiver = receiver;
                p2p.registerReceiver(target, receiver)
                        .addOnSuccessListener(ignored -> onRegistered.run())
                        .addOnFailureListener(onError::accept);
            } catch (RuntimeException err) {
                onError.accept(err);
            }
        }

        @Override
        public void pingWatchApp(String deviceUuid, String watchPkg, Consumer<Integer> onPingCode, Consumer<Exception> onError) {
            Device target = findDevice(deviceUuid);
            if (target == null) return;
            try {
                P2pClient p2p = HiWear.getP2pClient(appContext);
                p2p.setPeerPkgName(watchPkg);
                p2p.ping(target, onPingCode::accept)
                        .addOnFailureListener(onError::accept);
            } catch (RuntimeException err) {
                onError.accept(err);
            }
        }

        @Override
        public void sendDataPacket(String deviceUuid, String watchPkg, String watchCertSha256,
                                   byte[] packet, Consumer<Integer> onResultCode, Consumer<Exception> onError) {
            Device target = findDevice(deviceUuid);
            if (target == null) {
                onError.accept(new IllegalStateException("Device disconnected"));
                return;
            }
            try {
                P2pClient p2p = HiWear.getP2pClient(appContext);
                p2p.setPeerPkgName(watchPkg);
                p2p.setPeerFingerPrint(watchCertSha256);
                Message msg = new Message.Builder().setPayload(packet).build();
                p2p.send(target, msg, new SendCallback() {
                    @Override public void onSendResult(int code) {
                        onResultCode.accept(code);
                    }
                    @Override public void onSendProgress(long progress) {}
                }).addOnFailureListener(onError::accept);
            } catch (RuntimeException err) {
                onError.accept(err);
            }
        }

        @Override
        public void sendFilePacket(String deviceUuid, String watchPkg, String watchCertSha256,
                                   File file, Consumer<Integer> onResultCode, Consumer<Exception> onError) {
            Device target = findDevice(deviceUuid);
            if (target == null) {
                onError.accept(new IllegalStateException("Device disconnected"));
                return;
            }
            try {
                P2pClient p2p = HiWear.getP2pClient(appContext);
                p2p.setPeerPkgName(watchPkg);
                p2p.setPeerFingerPrint(watchCertSha256);
                Message msg = new Message.Builder().setPayload(file).build();
                p2p.send(target, msg, new SendCallback() {
                    @Override public void onSendResult(int code) {
                        onResultCode.accept(code);
                    }
                    @Override public void onSendProgress(long progress) {}
                }).addOnFailureListener(onError::accept);
            } catch (RuntimeException err) {
                onError.accept(err);
            }
        }

        @Override
        public void releaseAll() {
            try {
                if (activeP2pReceiver != null) {
                    HiWear.getP2pClient(appContext).unregisterReceiver(activeP2pReceiver);
                    activeP2pReceiver = null;
                }
            } catch (RuntimeException ignored) {
            }
            try {
                if (activeMonitorListener != null) {
                    HiWear.getMonitorClient(appContext).unregister(activeMonitorListener);
                    activeMonitorListener = null;
                }
            } catch (RuntimeException ignored) {
            }
            try {
                if (serviceClient != null) {
                    serviceClient.unregisterServiceConnectionListener();
                    serviceClient.releaseConnection();
                    serviceClient = null;
                }
            } catch (RuntimeException ignored) {
            }
            cachedBonded = List.of();
        }

        private Device findDevice(String uuid) {
            if (uuid == null || uuid.isEmpty()) return null;
            for (Device d : cachedBonded) {
                if (d != null && uuid.equals(d.getUuid())) return d;
            }
            return null;
        }
    }
}
