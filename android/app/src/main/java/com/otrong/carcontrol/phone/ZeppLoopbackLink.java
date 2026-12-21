package com.otrong.carcontrol.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Local loopback HTTP transport ({@code 127.0.0.1:45872}) bridging the Zepp OS companion
 * {@code app-side} service inside Zepp App to {@link WearLink} without any public network exposure.
 *
 * <p>Security model:
 * <ul>
 *   <li>Strictly binds {@link ServerSocket} to {@link InetAddress#getLoopbackAddress()} and rejects
 *       any non-loopback peer socket.</li>
 *   <li>Requires a 256-bit {@link SecureRandom} bearer token ({@code X-PocketCar-Token}) verified in
 *       constant time for all message, poll, and session endpoints.</li>
 *   <li>Token issuance requires explicit user authorization on the phone (either an armed 90-second
 *       quick-pair window inside the app, an in-app confirmation dialog, or an Allow/Deny system
 *       notification guarded by a one-shot action secret).</li>
 * </ul>
 */
final class ZeppLoopbackLink implements WearTransport {
    private static final String TAG = "ZeppLoopbackLink";

    static final int DEFAULT_PORT = 45872;
    static final String HEADER_TOKEN = "x-pocketcar-token";
    static final String NODE_PREFIX = "zepp:";
    static final String DEFAULT_NODE = NODE_PREFIX + "watch";

    static final String PREF_TOKEN = "zeppWear.token";
    static final String PREF_DEVICE_NAME = "zeppWear.deviceName";
    static final String PREF_NODE_ID = "zeppWear.nodeId";

    static final String ACTION_APPROVE_PAIR = "com.otrong.carcontrol.phone.ZEPP_PAIR_APPROVE";
    static final String ACTION_DENY_PAIR = "com.otrong.carcontrol.phone.ZEPP_PAIR_DENY";
    static final String EXTRA_PAIR_SECRET = "zeppPairSecret";
    private static final String PAIR_CHANNEL_ID = "zepp_wear_pair";
    private static final int PAIR_NOTIFICATION_ID = 70580;

    static final long QUICK_PAIR_WINDOW_MS = 90_000L;
    static final long PENDING_PAIR_TTL_MS = 90_000L;
    static final long SESSION_IDLE_TIMEOUT_MS = 75_000L;
    private static final int MAX_REQUEST_LINE_BYTES = 2048;
    private static final int MAX_HEADER_LINE_BYTES = 4096;
    private static final int MAX_HEADERS = 32;
    private static final int MAX_BODY_BYTES = 65_536;
    private static final int SOCKET_TIMEOUT_MS = 10_000;
    private static final int MAX_LONG_POLL_MS = 8_000;
    private static final int REPLY_COALESCE_MS = 25;
    private static final int MAX_OUTBOUND_QUEUE = 48;

    interface TokenStore {
        String token();
        String deviceName();
        String nodeId();
        void save(String token, String deviceName, String nodeId);
        void clear();
    }

    private record PendingPair(String nonce, String deviceName, String nodeId,
                               String actionSecret, long expiresAtMs) {}

    private record ApprovedPair(String nonce, String token, String deviceName,
                                String nodeId, long expiresAtMs) {}

    private final Context context;
    private final Executor callbackExecutor;
    private final Receiver receiver;
    private final Consumer<String> disconnected;
    private final Runnable changed;
    private final DiagnosticSink diagnostics;
    private final TokenStore store;
    private final int configuredPort;
    private final LongSupplier clock;
    private final SecureRandom random = new SecureRandom();

    private final Object stateLock = new Object();
    private final Object queueLock = new Object();
    private final Deque<String> outboundQueue = new ArrayDeque<>();

    private volatile ServerSocket serverSocket;
    private volatile int boundPort;
    private ExecutorService acceptAndWorkerPool;
    private ScheduledExecutorService watchdogExecutor;
    private ScheduledFuture<?> idleWatchdogTask;
    private volatile boolean running;

    private String statusText = "华米通信未启动";
    private boolean sessionConnected;
    private String liveNode = "";
    private String liveDeviceName = "";
    private long lastActivityAtMs;
    private long quickPairUntilMs;
    private PendingPair pendingPair;
    private ApprovedPair approvedPair;
    private String deniedNonce = "";

    ZeppLoopbackLink(Context context, Handler main, Receiver receiver,
                     Consumer<String> disconnected, Runnable changed, DiagnosticSink diagnostics) {
        this(
                context,
                main::post,
                receiver,
                disconnected,
                changed,
                diagnostics,
                prefsTokenStore(context.getSharedPreferences("garage", Context.MODE_PRIVATE)),
                DEFAULT_PORT,
                SystemClock::elapsedRealtime);
    }

    ZeppLoopbackLink(Context context,
                     Executor callbackExecutor,
                     Receiver receiver,
                     Consumer<String> disconnected,
                     Runnable changed,
                     DiagnosticSink diagnostics,
                     TokenStore store,
                     int port,
                     LongSupplier clock) {
        this.context = context;
        this.callbackExecutor = Objects.requireNonNull(callbackExecutor, "callbackExecutor");
        this.receiver = Objects.requireNonNull(receiver, "receiver");
        this.disconnected = Objects.requireNonNull(disconnected, "disconnected");
        this.changed = Objects.requireNonNull(changed, "changed");
        this.diagnostics = diagnostics;
        this.store = Objects.requireNonNull(store, "store");
        this.configuredPort = port;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    static TokenStore prefsTokenStore(SharedPreferences prefs) {
        return new TokenStore() {
            @Override public String token() {
                return prefs == null ? "" : prefs.getString(PREF_TOKEN, "").trim();
            }

            @Override public String deviceName() {
                return prefs == null ? "" : prefs.getString(PREF_DEVICE_NAME, "").trim();
            }

            @Override public String nodeId() {
                return prefs == null ? "" : prefs.getString(PREF_NODE_ID, "").trim();
            }

            @Override public void save(String token, String deviceName, String nodeId) {
                if (prefs == null) return;
                prefs.edit()
                        .putString(PREF_TOKEN, token == null ? "" : token.trim())
                        .putString(PREF_DEVICE_NAME, deviceName == null ? "" : deviceName.trim())
                        .putString(PREF_NODE_ID, nodeId == null ? "" : nodeId.trim())
                        .apply();
            }

            @Override public void clear() {
                if (prefs == null) return;
                prefs.edit()
                        .remove(PREF_TOKEN)
                        .remove(PREF_DEVICE_NAME)
                        .remove(PREF_NODE_ID)
                        .apply();
            }
        };
    }

    int boundPort() {
        return boundPort;
    }

    boolean isConnected() {
        synchronized (stateLock) {
            return sessionConnected;
        }
    }

    boolean hasPairedDevice() {
        return !store.token().isEmpty();
    }

    String targetSummary() {
        String pending = pendingPairDeviceName();
        if (!pending.isEmpty()) {
            return "待确认绑定 · " + pending;
        }
        if (!hasPairedDevice()) {
            return isQuickPairArmed() ? "等待手表发起配对（免确认窗口已开启）" : "未配对";
        }
        String savedName = store.deviceName();
        return savedName.isEmpty() ? "华米 Zepp OS 手表" : savedName;
    }

    boolean hasPendingPair() {
        synchronized (stateLock) {
            expirePairStatesLocked(clock.getAsLong());
            return pendingPair != null;
        }
    }

    String pendingPairDeviceName() {
        synchronized (stateLock) {
            expirePairStatesLocked(clock.getAsLong());
            return pendingPair == null ? "" : pendingPair.deviceName();
        }
    }

    boolean isQuickPairArmed() {
        synchronized (stateLock) {
            return clock.getAsLong() < quickPairUntilMs;
        }
    }

    void armQuickPairWindow() {
        synchronized (stateLock) {
            quickPairUntilMs = clock.getAsLong() + QUICK_PAIR_WINDOW_MS;
            if (pendingPair != null) {
                approvePendingLocked(pendingPair, clock.getAsLong());
                return;
            }
            updateStatusLocked(running
                    ? "已开启 90 秒配对窗口，请在手表打开「口袋车控」"
                    : "已预开启配对窗口，正在启动通信…");
        }
        notifyChanged();
    }

    boolean approvePendingPair() {
        return approvePendingPairWithSecret(null);
    }

    boolean approvePendingPairWithSecret(String expectedSecret) {
        String deviceLabel;
        synchronized (stateLock) {
            long now = clock.getAsLong();
            expirePairStatesLocked(now);
            if (pendingPair == null) return false;
            if (expectedSecret != null && !constantTimeEquals(expectedSecret, pendingPair.actionSecret())) {
                return false;
            }
            deviceLabel = pendingPair.deviceName();
            approvePendingLocked(pendingPair, now);
        }
        cancelPairNotification();
        logDiagnostic("华米手表已允许绑定", deviceLabel, false);
        notifyChanged();
        return true;
    }

    boolean denyPendingPair() {
        return denyPendingPairWithSecret(null);
    }

    boolean denyPendingPairWithSecret(String expectedSecret) {
        String deviceLabel;
        synchronized (stateLock) {
            long now = clock.getAsLong();
            expirePairStatesLocked(now);
            if (pendingPair == null) return false;
            if (expectedSecret != null && !constantTimeEquals(expectedSecret, pendingPair.actionSecret())) {
                return false;
            }
            deviceLabel = pendingPair.deviceName();
            deniedNonce = pendingPair.nonce();
            pendingPair = null;
            updateStatusLocked(idleReadyStatus());
        }
        cancelPairNotification();
        logDiagnostic("已拒绝华米手表绑定请求", deviceLabel, true);
        notifyChanged();
        return true;
    }

    void unpair() {
        String disconnectedNode = "";
        synchronized (stateLock) {
            store.clear();
            pendingPair = null;
            approvedPair = null;
            deniedNonce = "";
            quickPairUntilMs = 0L;
            if (sessionConnected) {
                disconnectedNode = liveNode;
                sessionConnected = false;
                liveNode = "";
                liveDeviceName = "";
            }
            updateStatusLocked(running ? "已解除绑定，在手表打开「口袋车控」可重新配对" : "华米通信未启动");
        }
        synchronized (queueLock) {
            outboundQueue.clear();
            queueLock.notifyAll();
        }
        cancelPairNotification();
        if (!disconnectedNode.isEmpty()) {
            String nodeToClose = disconnectedNode;
            callbackExecutor.execute(() -> disconnected.accept(nodeToClose));
        }
        notifyChanged();
    }

    @Override
    public Availability probe() {
        return Availability.READY;
    }

    @Override
    public void connect() {
        synchronized (stateLock) {
            if (running) return;
            try {
                ServerSocket server = new ServerSocket(configuredPort, 16, InetAddress.getLoopbackAddress());
                server.setReuseAddress(true);
                serverSocket = server;
                boundPort = server.getLocalPort();
                running = true;
                acceptAndWorkerPool = Executors.newCachedThreadPool(r -> {
                    Thread t = new Thread(r, "PocketCar-ZeppLoopback");
                    t.setDaemon(true);
                    return t;
                });
                watchdogExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
                    Thread t = new Thread(r, "PocketCar-ZeppWatchdog");
                    t.setDaemon(true);
                    return t;
                });
                idleWatchdogTask = watchdogExecutor.scheduleAtFixedRate(
                        this::checkIdleTimeout, 15, 15, TimeUnit.SECONDS);
                updateStatusLocked(idleReadyStatus());
                acceptAndWorkerPool.execute(() -> acceptLoop(server));
            } catch (IOException bindFailed) {
                running = false;
                boundPort = 0;
                updateStatusLocked("华米本地通信不可用：端口 " + configuredPort + " 被占用");
                logDiagnostic("华米本地回环启动失败", bindFailed.getMessage(), true);
            }
        }
        notifyChanged();
    }

    @Override
    public void send(String node, String text, Consumer<String> onFailure) {
        if (text == null || text.isEmpty()) return;
        synchronized (stateLock) {
            if (!running || !sessionConnected || (!liveNode.isEmpty() && !liveNode.equals(node))) {
                if (onFailure != null) onFailure.accept("zepp_not_connected");
                return;
            }
        }
        synchronized (queueLock) {
            while (outboundQueue.size() >= MAX_OUTBOUND_QUEUE) {
                outboundQueue.pollFirst();
            }
            outboundQueue.addLast(text);
            queueLock.notifyAll();
        }
    }

    @Override
    public void close() {
        String nodeToDisconnect = "";
        ServerSocket socketToClose;
        ExecutorService poolToStop;
        ScheduledExecutorService watchdogToStop;
        synchronized (stateLock) {
            running = false;
            socketToClose = serverSocket;
            serverSocket = null;
            boundPort = 0;
            poolToStop = acceptAndWorkerPool;
            acceptAndWorkerPool = null;
            watchdogToStop = watchdogExecutor;
            watchdogExecutor = null;
            idleWatchdogTask = null;
            pendingPair = null;
            if (sessionConnected) {
                nodeToDisconnect = liveNode;
                sessionConnected = false;
                liveNode = "";
                liveDeviceName = "";
            }
            statusText = "华米通信未启动";
        }
        synchronized (queueLock) {
            outboundQueue.clear();
            queueLock.notifyAll();
        }
        cancelPairNotification();
        if (socketToClose != null) {
            try {
                socketToClose.close();
            } catch (IOException ignored) {
            }
        }
        if (watchdogToStop != null) watchdogToStop.shutdownNow();
        if (poolToStop != null) poolToStop.shutdownNow();
        if (!nodeToDisconnect.isEmpty()) {
            String closedNode = nodeToDisconnect;
            callbackExecutor.execute(() -> disconnected.accept(closedNode));
        }
        notifyChanged();
    }

    @Override
    public String status() {
        synchronized (stateLock) {
            return statusText;
        }
    }

    @Override
    public List<String> connectedDevices() {
        synchronized (stateLock) {
            if (!sessionConnected) return List.of();
            String label = liveDeviceName.isEmpty() ? store.deviceName() : liveDeviceName;
            return List.of("华米 · " + (label.isEmpty() ? "Zepp OS 手表" : label));
        }
    }

    private void acceptLoop(ServerSocket server) {
        while (running && serverSocket == server && !server.isClosed()) {
            try {
                Socket client = server.accept();
                ExecutorService pool = acceptAndWorkerPool;
                if (!running || pool == null) {
                    closeQuietly(client);
                    break;
                }
                pool.execute(() -> handleClient(client));
            } catch (SocketException closed) {
                break;
            } catch (IOException ioError) {
                if (running) {
                    Log.w(TAG, "Loopback accept error: " + ioError.getMessage());
                }
            }
        }
    }

    private void handleClient(Socket client) {
        try (Socket sock = client) {
            InetAddress remote = sock.getInetAddress();
            if (remote == null || !remote.isLoopbackAddress()) {
                return;
            }
            sock.setSoTimeout(SOCKET_TIMEOUT_MS);
            BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
            OutputStream out = sock.getOutputStream();

            String requestLine = readAsciiLine(in, MAX_REQUEST_LINE_BYTES);
            if (requestLine == null || requestLine.isEmpty()) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                writeJsonResponse(out, 400, new JSONObject().put("error", "bad_request"));
                return;
            }
            String method = parts[0].trim().toUpperCase(Locale.ROOT);
            String rawTarget = parts[1].trim();
            int qIdx = rawTarget.indexOf('?');
            String path = qIdx >= 0 ? rawTarget.substring(0, qIdx) : rawTarget;
            Map<String, String> query = parseQuery(qIdx >= 0 ? rawTarget.substring(qIdx + 1) : "");

            Map<String, String> headers = new HashMap<>();
            for (int i = 0; i < MAX_HEADERS; i++) {
                String line = readAsciiLine(in, MAX_HEADER_LINE_BYTES);
                if (line == null || line.isEmpty()) break;
                int colon = line.indexOf(':');
                if (colon > 0) {
                    String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                    String val = line.substring(colon + 1).trim();
                    headers.put(name, val);
                }
            }

            int contentLength = 0;
            String lenHeader = headers.get("content-length");
            if (lenHeader != null && !lenHeader.isEmpty()) {
                try {
                    contentLength = Integer.parseInt(lenHeader);
                } catch (NumberFormatException invalidLen) {
                    writeJsonResponse(out, 400, new JSONObject().put("error", "invalid_length"));
                    return;
                }
                if (contentLength < 0 || contentLength > MAX_BODY_BYTES) {
                    writeJsonResponse(out, 413, new JSONObject().put("error", "payload_too_large"));
                    return;
                }
            }

            byte[] bodyBytes = contentLength > 0 ? readExactBytes(in, contentLength) : new byte[0];
            String presentedToken = headers.getOrDefault(HEADER_TOKEN, "");

            routeRequest(method, path, query, presentedToken, bodyBytes, out);
        } catch (SocketTimeoutException timeout) {
            // Client dropped or timed out cleanly.
        } catch (Exception unexpected) {
            if (running) {
                Log.w(TAG, "Loopback client error: " + unexpected.getMessage());
            }
        }
    }

    private void routeRequest(String method,
                              String path,
                              Map<String, String> query,
                              String presentedToken,
                              byte[] bodyBytes,
                              OutputStream out) throws IOException, JSONException {
        if ("GET".equals(method) && "/v1/ping".equals(path)) {
            boolean paired = verifyToken(presentedToken);
            boolean pending;
            synchronized (stateLock) {
                expirePairStatesLocked(clock.getAsLong());
                pending = pendingPair != null;
            }
            writeJsonResponse(out, 200, new JSONObject()
                    .put("ok", true)
                    .put("app", "pocket-car-control")
                    .put("paired", paired)
                    .put("pendingApproval", pending));
            return;
        }

        if ("POST".equals(method) && "/v1/pair".equals(path)) {
            handlePairRequest(bodyBytes, out);
            return;
        }

        if (!verifyToken(presentedToken)) {
            writeJsonResponse(out, 401, new JSONObject().put("ok", false).put("error", "unpaired"));
            return;
        }

        if ("POST".equals(method) && "/v1/message".equals(path)) {
            handleInboundMessage(query, bodyBytes, out);
            return;
        }

        if ("GET".equals(method) && "/v1/poll".equals(path)) {
            handleLongPoll(query, out);
            return;
        }

        if ("POST".equals(method) && "/v1/bye".equals(path)) {
            handleBye(out);
            return;
        }

        writeJsonResponse(out, 404, new JSONObject().put("ok", false).put("error", "not_found"));
    }

    private void handlePairRequest(byte[] bodyBytes, OutputStream out) throws IOException, JSONException {
        String bodyText = new String(bodyBytes, StandardCharsets.UTF_8).trim();
        JSONObject req = bodyText.isEmpty() ? new JSONObject() : new JSONObject(bodyText);
        String nonce = sanitizeShort(req.optString("nonce", ""), 64);
        if (nonce.length() < 6) {
            writeJsonResponse(out, 400, new JSONObject().put("status", "error").put("error", "invalid_nonce"));
            return;
        }
        String deviceName = sanitizeDeviceName(req.optString("deviceName", ""));
        int deviceSource = req.optInt("deviceSource", 0);
        String nodeId = deviceSource > 0 ? (NODE_PREFIX + deviceSource) : DEFAULT_NODE;

        boolean triggerNotification = false;
        PendingPair notifyTarget = null;
        JSONObject reply;

        synchronized (stateLock) {
            long now = clock.getAsLong();
            expirePairStatesLocked(now);

            if (approvedPair != null && approvedPair.nonce().equals(nonce)) {
                ApprovedPair approved = approvedPair;
                approvedPair = null;
                markSessionActiveLocked(approved.nodeId(), approved.deviceName(), now);
                reply = new JSONObject()
                        .put("status", "paired")
                        .put("token", approved.token())
                        .put("node", approved.nodeId());
            } else if (!deniedNonce.isEmpty() && deniedNonce.equals(nonce)) {
                deniedNonce = "";
                reply = new JSONObject().put("status", "denied");
            } else if (now < quickPairUntilMs) {
                quickPairUntilMs = 0L;
                String minted = generateHexToken(32);
                store.save(minted, deviceName, nodeId);
                pendingPair = null;
                approvedPair = null;
                markSessionActiveLocked(nodeId, deviceName, now);
                logDiagnostic("华米手表已完成配对", deviceName, false);
                reply = new JSONObject()
                        .put("status", "paired")
                        .put("token", minted)
                        .put("node", nodeId);
            } else {
                if (pendingPair == null || !pendingPair.nonce().equals(nonce)) {
                    String actionSecret = generateHexToken(16);
                    pendingPair = new PendingPair(nonce, deviceName, nodeId, actionSecret, now + PENDING_PAIR_TTL_MS);
                    notifyTarget = pendingPair;
                    triggerNotification = true;
                    updateStatusLocked("等待确认华米手表绑定：" + deviceName);
                }
                reply = new JSONObject().put("status", "pending");
            }
        }

        if (triggerNotification && notifyTarget != null) {
            postPairNotification(notifyTarget);
        }
        notifyChanged();
        writeJsonResponse(out, 200, reply);
    }

    private void handleInboundMessage(Map<String, String> query, byte[] bodyBytes, OutputStream out)
            throws IOException, JSONException {
        if (bodyBytes.length == 0) {
            writeJsonResponse(out, 400, new JSONObject().put("ok", false).put("error", "empty_body"));
            return;
        }
        int waitReplyMs = parseClampedInt(query.get("waitReplyMs"), 7_500, 0, MAX_LONG_POLL_MS);
        String node;
        boolean newlyConnected;
        synchronized (stateLock) {
            long now = clock.getAsLong();
            String savedNode = store.nodeId();
            node = savedNode.isEmpty() ? DEFAULT_NODE : savedNode;
            newlyConnected = !sessionConnected;
            markSessionActiveLocked(node, store.deviceName(), now);
        }
        if (newlyConnected) {
            notifyChanged();
        }

        byte[] payloadCopy = bodyBytes.clone();
        callbackExecutor.execute(() -> receiver.onMessage(node, payloadCopy));

        List<String> replies = awaitOutboundMessages(waitReplyMs, true);
        JSONArray array = new JSONArray();
        for (String msg : replies) array.put(msg);
        writeJsonResponse(out, 200, new JSONObject().put("ok", true).put("messages", array));
    }

    private void handleLongPoll(Map<String, String> query, OutputStream out) throws IOException, JSONException {
        int waitMs = parseClampedInt(query.get("waitMs"), 7_000, 0, MAX_LONG_POLL_MS);
        boolean newlyConnected;
        synchronized (stateLock) {
            long now = clock.getAsLong();
            String savedNode = store.nodeId();
            String node = savedNode.isEmpty() ? DEFAULT_NODE : savedNode;
            newlyConnected = !sessionConnected;
            markSessionActiveLocked(node, store.deviceName(), now);
        }
        if (newlyConnected) {
            notifyChanged();
        }

        List<String> messages = awaitOutboundMessages(waitMs, false);
        JSONArray array = new JSONArray();
        for (String msg : messages) array.put(msg);
        writeJsonResponse(out, 200, new JSONObject().put("ok", true).put("messages", array));
    }

    private void handleBye(OutputStream out) throws IOException, JSONException {
        String closedNode = "";
        synchronized (stateLock) {
            if (sessionConnected) {
                closedNode = liveNode;
                sessionConnected = false;
                liveNode = "";
                liveDeviceName = "";
                updateStatusLocked(idleReadyStatus());
            }
        }
        synchronized (queueLock) {
            outboundQueue.clear();
            queueLock.notifyAll();
        }
        if (!closedNode.isEmpty()) {
            String targetNode = closedNode;
            callbackExecutor.execute(() -> disconnected.accept(targetNode));
            notifyChanged();
        }
        writeJsonResponse(out, 200, new JSONObject().put("ok", true));
    }

    private List<String> awaitOutboundMessages(int maxWaitMs, boolean coalesceAfterFirst) {
        List<String> drained = new ArrayList<>(4);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(maxWaitMs);
        synchronized (queueLock) {
            while (outboundQueue.isEmpty() && running) {
                long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (remainingMs <= 0) break;
                try {
                    queueLock.wait(remainingMs);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (!outboundQueue.isEmpty() && coalesceAfterFirst && running) {
                try {
                    queueLock.wait(REPLY_COALESCE_MS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            while (!outboundQueue.isEmpty() && drained.size() < 16) {
                drained.add(outboundQueue.pollFirst());
            }
        }
        return drained;
    }

    private void checkIdleTimeout() {
        String timedOutNode = "";
        boolean statusUpdated = false;
        synchronized (stateLock) {
            long now = clock.getAsLong();
            boolean hadPending = pendingPair != null;
            expirePairStatesLocked(now);
            if (hadPending && pendingPair == null) {
                updateStatusLocked(idleReadyStatus());
                statusUpdated = true;
            }
            if (sessionConnected && now - lastActivityAtMs >= SESSION_IDLE_TIMEOUT_MS) {
                timedOutNode = liveNode;
                sessionConnected = false;
                liveNode = "";
                liveDeviceName = "";
                updateStatusLocked(idleReadyStatus());
                statusUpdated = true;
            }
        }
        if (!timedOutNode.isEmpty()) {
            synchronized (queueLock) {
                outboundQueue.clear();
                queueLock.notifyAll();
            }
            String node = timedOutNode;
            callbackExecutor.execute(() -> disconnected.accept(node));
        }
        if (statusUpdated) {
            cancelPairNotification();
            notifyChanged();
        }
    }

    private void approvePendingLocked(PendingPair target, long now) {
        String minted = generateHexToken(32);
        store.save(minted, target.deviceName(), target.nodeId());
        approvedPair = new ApprovedPair(
                target.nonce(), minted, target.deviceName(), target.nodeId(), now + PENDING_PAIR_TTL_MS);
        pendingPair = null;
        quickPairUntilMs = 0L;
        updateStatusLocked("已允许 " + target.deviceName() + "，等待手表完成握手…");
    }

    private void markSessionActiveLocked(String node, String deviceName, long now) {
        sessionConnected = true;
        liveNode = node == null || node.isEmpty() ? DEFAULT_NODE : node;
        liveDeviceName = deviceName == null || deviceName.isEmpty() ? "华米手表" : deviceName;
        lastActivityAtMs = now;
        updateStatusLocked("手表已连接（华米 · " + liveDeviceName + "）");
    }

    private void expirePairStatesLocked(long now) {
        if (pendingPair != null && now >= pendingPair.expiresAtMs()) {
            pendingPair = null;
        }
        if (approvedPair != null && now >= approvedPair.expiresAtMs()) {
            approvedPair = null;
        }
    }

    private String idleReadyStatus() {
        if (!running) return "华米通信未启动";
        if (clock.getAsLong() < quickPairUntilMs) {
            return "已开启 90 秒配对窗口，请在手表打开「口袋车控」";
        }
        if (hasPairedDevice()) {
            String saved = store.deviceName();
            String label = saved.isEmpty() ? "华米手表" : saved;
            return "等待手表打开腕上车控（" + label + "）";
        }
        return "等待华米手表配对（请保持 Zepp 运行并在表端打开口袋车控）";
    }

    private void updateStatusLocked(String next) {
        statusText = next == null ? "" : next;
    }

    private boolean verifyToken(String presented) {
        String saved = store.token();
        if (saved.isEmpty() || presented == null || presented.isEmpty()) return false;
        return constantTimeEquals(saved, presented.trim());
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }

    private String generateHexToken(int numBytes) {
        byte[] bytes = new byte[numBytes];
        random.nextBytes(bytes);
        StringBuilder sb = new StringBuilder(numBytes * 2);
        for (byte value : bytes) {
            sb.append(Character.forDigit((value >> 4) & 0xF, 16));
            sb.append(Character.forDigit(value & 0xF, 16));
        }
        return sb.toString();
    }

    private void postPairNotification(PendingPair target) {
        if (context == null) return;
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager == null || !manager.areNotificationsEnabled()) return;
            NotificationChannel channel = new NotificationChannel(
                    PAIR_CHANNEL_ID, "华米穿戴配对确认", NotificationManager.IMPORTANCE_HIGH);
            manager.createNotificationChannel(channel);

            int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
            PendingIntent openApp = PendingIntent.getActivity(
                    context, PAIR_NOTIFICATION_ID,
                    new Intent(context, MainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    flags);

            Intent approveIntent = new Intent(context, BandService.class)
                    .setAction(ACTION_APPROVE_PAIR)
                    .putExtra(EXTRA_PAIR_SECRET, target.actionSecret());
            PendingIntent approve = PendingIntent.getService(
                    context, PAIR_NOTIFICATION_ID + 1, approveIntent, flags);

            Intent denyIntent = new Intent(context, BandService.class)
                    .setAction(ACTION_DENY_PAIR)
                    .putExtra(EXTRA_PAIR_SECRET, target.actionSecret());
            PendingIntent deny = PendingIntent.getService(
                    context, PAIR_NOTIFICATION_ID + 2, denyIntent, flags);

            Notification notification = new Notification.Builder(context, PAIR_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_garage)
                    .setContentTitle("允许绑定华米手表？")
                    .setContentText("检测到「" + target.deviceName() + "」请求连接口袋车控（90 秒内有效）")
                    .setContentIntent(openApp)
                    .setAutoCancel(true)
                    .setTimeoutAfter(PENDING_PAIR_TTL_MS)
                    .addAction(new Notification.Action.Builder(
                            Icon.createWithResource(context, R.drawable.ic_garage), "允许绑定", approve).build())
                    .addAction(new Notification.Action.Builder(
                            Icon.createWithResource(context, R.drawable.ic_key_close), "拒绝", deny).build())
                    .build();
            manager.notify(PAIR_NOTIFICATION_ID, notification);
        } catch (RuntimeException ignored) {
            // Unit-test or restricted notification environment; in-app confirmation button remains available.
        }
    }

    private void cancelPairNotification() {
        if (context == null) return;
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager != null) manager.cancel(PAIR_NOTIFICATION_ID);
        } catch (RuntimeException ignored) {
        }
    }

    private void notifyChanged() {
        callbackExecutor.execute(changed);
    }

    private void logDiagnostic(String title, String detail, boolean warning) {
        if (diagnostics == null) return;
        callbackExecutor.execute(() -> diagnostics.log(title, detail == null ? "" : detail, warning));
    }

    static String sanitizeDeviceName(String raw) {
        String clean = sanitizeShort(raw, 40);
        return clean.isEmpty() ? "Amazfit 手表" : clean;
    }

    private static String sanitizeShort(String raw, int maxLen) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length() && sb.length() < maxLen; i++) {
            char c = raw.charAt(i);
            if (c >= 0x20 && c != 0x7F) sb.append(c);
        }
        return sb.toString().trim();
    }

    private static int parseClampedInt(String raw, int defaultVal, int min, int max) {
        if (raw == null || raw.isEmpty()) return defaultVal;
        try {
            int parsed = Integer.parseInt(raw.trim());
            return Math.max(min, Math.min(max, parsed));
        } catch (NumberFormatException ignored) {
            return defaultVal;
        }
    }

    private static Map<String, String> parseQuery(String query) {
        if (query == null || query.isEmpty()) return Map.of();
        Map<String, String> out = new HashMap<>();
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String k = eq >= 0 ? pair.substring(0, eq) : pair;
            String v = eq >= 0 ? pair.substring(eq + 1) : "";
            out.put(urlDecode(k), urlDecode(v));
        }
        return out;
    }

    private static String urlDecode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
        } catch (Exception ignored) {
            return value;
        }
    }

    private static String readAsciiLine(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(128);
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') {
                if (buf.size() >= maxBytes) throw new IOException("HTTP line exceeded max length");
                buf.write(b);
            }
        }
        if (b == -1 && buf.size() == 0) return null;
        return buf.toString(StandardCharsets.US_ASCII.name());
    }

    private static byte[] readExactBytes(InputStream in, int length) throws IOException {
        byte[] data = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = in.read(data, offset, length - offset);
            if (read == -1) throw new IOException("Unexpected EOF while reading HTTP body");
            offset += read;
        }
        return data;
    }

    private static void writeJsonResponse(OutputStream out, int statusCode, JSONObject body) throws IOException {
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        String reason = switch (statusCode) {
            case 200 -> "OK";
            case 400 -> "Bad Request";
            case 401 -> "Unauthorized";
            case 404 -> "Not Found";
            case 413 -> "Payload Too Large";
            default -> "Error";
        };
        String headers = "HTTP/1.1 " + statusCode + " " + reason + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + payload.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(headers.getBytes(StandardCharsets.US_ASCII));
        out.write(payload);
        out.flush();
    }

    private static void closeQuietly(Socket socket) {
        if (socket == null) return;
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}
