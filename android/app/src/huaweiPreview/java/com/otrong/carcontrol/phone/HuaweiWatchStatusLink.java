package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import com.huawei.wearengine.HiWear;
import com.huawei.wearengine.WearEngineException;
import com.huawei.wearengine.auth.AuthCallback;
import com.huawei.wearengine.auth.Permission;
import com.huawei.wearengine.device.Device;
import com.huawei.wearengine.p2p.Message;
import com.huawei.wearengine.p2p.P2pClient;
import com.huawei.wearengine.p2p.Receiver;
import com.huawei.wearengine.p2p.SendCallback;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

final class HuaweiWatchStatusLink implements HuaweiWatchPreview {
    private static final String TAG = "HuaweiWatchStatus";
    private static final String HEALTH_PACKAGE = "com.huawei.health";
    private static final int P2P_SENT = 207;
    private static final long SCAN_INTERVAL_MS = 12_000;
    private static final long AUTHORIZATION_TIMEOUT_MS = 60_000;
    private static final long RECENT_REPLY_MS = 36_000;
    private static final int MAX_BYTES = HuaweiStatusProtocol.MAX_BYTES;

    private final GarageApp app;
    private final Handler main;
    private final Runnable onChange;
    private final Executor callbacks;
    private final Map<String, Session> sessions = new LinkedHashMap<>();
    private final Runnable scan = this::scan;
    private final Runnable expire = this::expireReplies;
    private final Runnable authorizationTimeout = () -> authorizationTimedOut();

    private P2pClient p2p;
    private boolean active;
    private boolean foreground;
    private boolean needsPermission;
    private boolean authorizing;
    private int authorizationAttempt;
    private int scanNumber;
    private String status = "华为手表 · 请启动车况预览";

    HuaweiWatchStatusLink(GarageApp app, Handler main, Runnable onChange) {
        this.app = app;
        this.main = main;
        this.onChange = onChange;
        callbacks = main::post;
    }

    @Override public void setForeground(boolean foreground) {
        this.foreground = foreground;
        if (!foreground) {
            pauseScan();
        } else if (active) {
            scan();
        }
    }

    @Override public boolean active() { return active; }

    @Override public void start() {
        if (active) return;
        active = true;
        report("华为手表 · 正在检查通信权限");
        scan();
    }

    @Override public void stop() {
        active = false;
        needsPermission = false;
        authorizing = false;
        main.removeCallbacks(authorizationTimeout);
        pauseScan();
        report("华为手表 · 请启动车况预览");
    }

    private void pauseScan() {
        scanNumber++;
        main.removeCallbacks(scan);
        clearSessions();
    }

    @Override public String status() {
        return status;
    }

    @Override public boolean canAuthorize() {
        return active && foreground && needsPermission && !authorizing;
    }

    @Override public void authorize(Activity activity) {
        if (!canAuthorize()) return;
        authorizing = true;
        int attempt = ++authorizationAttempt;
        main.postDelayed(authorizationTimeout, AUTHORIZATION_TIMEOUT_MS);
        report("华为手表 · 等待授权确认");
        try {
            HiWear.getAuthClient(activity).requestPermission(new AuthCallback() {
                @Override public void onOk(Permission[] permissions) {
                    main.post(() -> finishAuthorization(attempt, null));
                }

                @Override public void onCancel() {
                    main.post(() -> finishAuthorization(attempt, "授权已取消"));
                }
            }, Permission.DEVICE_MANAGER).addOnFailureListener(callbacks, error ->
                    finishAuthorization(attempt, failure("授权失败", error)));
        } catch (RuntimeException error) {
            finishAuthorization(attempt, failure("授权失败", error));
        }
    }

    private boolean hasRecentReply() {
        long now = SystemClock.elapsedRealtime();
        for (Session session : sessions.values()) {
            if (session.lastReply != 0 && now - session.lastReply < RECENT_REPLY_MS) return true;
        }
        return false;
    }

    private void authorizationTimedOut() {
        finishAuthorization(authorizationAttempt, "授权确认超时");
    }

    private void finishAuthorization(int attempt, String error) {
        if (!active || authorizationAttempt != attempt || !authorizing) return;
        authorizing = false;
        main.removeCallbacks(authorizationTimeout);
        if (error != null) {
            report("华为手表 · " + error);
            return;
        }
        main.removeCallbacks(scan);
        scan();
    }

    private void scan() {
        if (!active || !foreground) return;
        main.removeCallbacks(scan);
        main.postDelayed(scan, SCAN_INTERVAL_MS);
        if (authorizing) return;
        int attempt = ++scanNumber;
        if (!hasHealthApp()) {
            needsPermission = false;
            clearSessions();
            report("华为手表 · 请安装并登录华为运动健康");
            return;
        }
        try {
            HiWear.getAuthClient(app).checkPermission(Permission.DEVICE_MANAGER)
                    .addOnSuccessListener(callbacks, allowed -> {
                        if (!isCurrentScan(attempt)) return;
                        if (!Boolean.TRUE.equals(allowed)) {
                            needsPermission = true;
                            clearSessions();
                            report("华为手表 · 请授权通信");
                            return;
                        }
                        needsPermission = false;
                        if (BuildConfig.HUAWEI_WATCH_FINGERPRINT.isEmpty()) {
                            report("华为手表 · 权限已就绪，待配置表端签名指纹");
                        } else {
                            scanDevices(attempt);
                        }
                    })
                    .addOnFailureListener(callbacks, error -> scanFailed(attempt, error));
        } catch (RuntimeException error) {
            scanFailed(attempt, error);
        }
    }

    private boolean hasHealthApp() {
        try {
            return app.getPackageManager().getApplicationInfo(HEALTH_PACKAGE, 0).enabled;
        } catch (PackageManager.NameNotFoundException missing) {
            return false;
        }
    }

    private boolean isCurrentScan(int attempt) {
        return active && foreground && !authorizing && scanNumber == attempt;
    }

    private void scanDevices(int attempt) {
        try {
            if (p2p == null) {
                p2p = HiWear.getP2pClient(app)
                        .setPeerPkgName(BuildConfig.HUAWEI_WATCH_BUNDLE)
                        .setPeerFingerPrint(BuildConfig.HUAWEI_WATCH_FINGERPRINT);
            }
            HiWear.getDeviceClient(app).getBondedDevices()
                    .addOnSuccessListener(callbacks, devices -> {
                        if (isCurrentScan(attempt)) updateDevices(devices);
                    })
                    .addOnFailureListener(callbacks, error -> scanFailed(attempt, error));
        } catch (RuntimeException error) {
            scanFailed(attempt, error);
        }
    }

    private void scanFailed(int attempt, Exception error) {
        if (!isCurrentScan(attempt)) return;
        needsPermission = false;
        clearSessions();
        report("华为手表 · " + failure("Wear Engine 连接失败", error));
    }

    private void updateDevices(List<Device> devices) {
        Map<String, Device> online = new LinkedHashMap<>();
        if (devices != null) {
            for (Device device : devices) {
                if (device != null && device.isConnected() && device.getUuid() != null && !device.getUuid().isEmpty()) {
                    online.put(device.getUuid(), device);
                }
            }
        }
        for (String uid : new ArrayList<>(sessions.keySet())) {
            if (!online.containsKey(uid)) unregister(sessions.remove(uid));
        }
        report(online.isEmpty() ? "华为手表 · 等待运动健康连接"
                : hasRecentReply() ? "华为手表 · 车况通信已连接" : "华为手表 · 等待表端打开腕上车控");
        for (Map.Entry<String, Device> entry : online.entrySet()) {
            if (!sessions.containsKey(entry.getKey())) register(entry.getKey(), entry.getValue());
        }
    }

    private void register(String id, Device device) {
        Session session = new Session(id, device);
        sessions.put(id, session);
        try {
            p2p.registerReceiver(device, session.receiver)
                    .addOnSuccessListener(callbacks, ignored -> {
                        session.registered = true;
                        if (!isCurrent(session)) unregister(session);
                    })
                    .addOnFailureListener(callbacks, error -> registerFailed(session, error));
        } catch (RuntimeException error) {
            registerFailed(session, error);
        }
    }

    private void registerFailed(Session session, Exception error) {
        if (!isCurrent(session)) return;
        sessions.remove(session.id);
        report("华为手表 · " + failure("无法接收表端消息", error));
    }

    private void clearSessions() {
        main.removeCallbacks(expire);
        for (Session session : sessions.values()) unregister(session);
        sessions.clear();
    }

    private void unregister(Session session) {
        if (!session.registered) return;
        session.registered = false;
        try {
            p2p.unregisterReceiver(session.receiver)
                    .addOnFailureListener(callbacks, error -> failure("注销接收失败", error));
        } catch (RuntimeException error) {
            failure("注销接收失败", error);
        }
    }

    private boolean isCurrent(Session session) {
        return active && foreground && sessions.get(session.id) == session;
    }

    private void onMessage(Session session, byte[] data) {
        if (!isCurrent(session)) return;
        HuaweiStatusProtocol.serve(data, BuildConfig.VERSION_NAME, app::huaweiWatchSnapshot,
                app.actions::refresh, json -> send(session, json));
    }

    private void send(Session session, String json) {
        if (!isCurrent(session)) return;
        try {
            Message message = new Message.Builder().setPayload(json.getBytes(StandardCharsets.UTF_8)).build();
            p2p.send(session.device, message, new SendCallback() {
                @Override public void onSendResult(int code) {
                    main.post(() -> onSent(session, code));
                }

                @Override public void onSendProgress(long progress) {}
            }).addOnFailureListener(callbacks, error -> {
                if (isCurrent(session)) report("华为手表 · " + failure("车况发送失败", error));
            });
        } catch (RuntimeException error) {
            report("华为手表 · " + failure("车况发送失败", error));
        }
    }

    private void onSent(Session session, int code) {
        if (!isCurrent(session)) return;
        if (code != P2P_SENT) {
            Log.i(TAG, "Wear Engine send result " + code);
            report("华为手表 · 车况发送失败 (" + code + ")");
            return;
        }
        session.lastReply = SystemClock.elapsedRealtime();
        main.removeCallbacks(expire);
        expireReplies();
    }

    private void expireReplies() {
        long now = SystemClock.elapsedRealtime();
        long next = Long.MAX_VALUE;
        for (Session session : sessions.values()) {
            if (session.lastReply != 0) {
                long remaining = session.lastReply + RECENT_REPLY_MS - now;
                if (remaining > 0) next = Math.min(next, remaining);
                else session.lastReply = 0;
            }
        }
        if (next != Long.MAX_VALUE) {
            main.postDelayed(expire, next);
            report("华为手表 · 车况通信已连接");
        } else if (active && !sessions.isEmpty()) {
            report("华为手表 · 等待表端打开腕上车控");
        }
    }

    private void report(String message) {
        status = message;
        onChange.run();
    }

    private static String failure(String message, Exception error) {
        String code = error instanceof WearEngineException wear ?
                Integer.toString(wear.getErrorCode()) : error.getClass().getSimpleName();
        Log.i(TAG, message + " " + code);
        return message + " (" + code + ")";
    }

    private final class Session {
        final String id;
        final Device device;
        final Receiver receiver;
        boolean registered;
        long lastReply;

        Session(String id, Device device) {
            this.id = id;
            this.device = device;
            receiver = message -> {
                if (message == null || message.getType() != Message.MESSAGE_TYPE_DATA) return;
                byte[] data = message.getData();
                if (data != null && data.length > 0 && data.length <= MAX_BYTES) {
                    byte[] copy = data.clone();
                    main.post(() -> onMessage(this, copy));
                }
            };
        }
    }
}
