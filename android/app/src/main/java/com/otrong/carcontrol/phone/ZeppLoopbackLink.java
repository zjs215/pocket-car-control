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
import java.net.BindException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URLDecoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Local loopback HTTP transport ({@code 127.0.0.1:45872}) bridging the Zepp OS companion
 * {@code app-side} service inside Zepp App to {@link WearLink} without any public network exposure.
 *
 * <p>Security &amp; reliability model:
 * <ul>
 *   <li>Explicitly binds {@link ServerSocket} to IPv4 loopback {@code 127.0.0.1} (with
 *       {@code SO_REUSEADDR} enabled prior to {@code bind()}) rather than
 *       {@link InetAddress#getLoopbackAddress()}, avoiding Android {@code libcore}'s IPv6-only
 *       {@code ::1} loopback binding that causes {@code ECONNREFUSED} against
 *       {@code http://127.0.0.1:45872}, and rejects any non-loopback peer socket.</li>
 *   <li>Tracks real socket bind/close state, accept-thread liveness, and lightweight loopback
 *       {@code /v1/ping} probes; automatically tears down and rebinds the listener if the socket
 *       closes, the accept thread exits, or loopback self-check fails.</li>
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
    static final String LOOPBACK_IPV4_HOST = "127.0.0.1";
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
    static final long WATCHDOG_PERIOD_MS = 15_000L;
    static final long FAST_REBIND_DELAY_MS = 2_000L;
    private static final long ACCEPT_START_WAIT_MS = 250L;
    private static final long ACCEPT_EXIT_WAIT_MS = 180L;
    private static final int REBIND_EADDRINUSE_MAX_ATTEMPTS = 3;
    private static final long REBIND_EADDRINUSE_RETRY_BASE_MS = 45L;
    private static final int SELF_PROBE_TIMEOUT_MS = 800;
    private static final int MAX_CONSECUTIVE_ACCEPT_ERRORS = 3;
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

    interface ServerSocketFactory {
        ServerSocket create() throws IOException;
    }

    private static final class ListenerHandle {
        final long generation;
        final ServerSocket socket;
        final long boundAtMs;
        final CountDownLatch acceptStarted = new CountDownLatch(1);
        final CountDownLatch acceptFinished = new CountDownLatch(1);
        volatile Thread acceptThread;
        volatile boolean acceptExited;
        volatile String exitReason = "";

        ListenerHandle(long generation, ServerSocket socket, long boundAtMs) {
            this.generation = generation;
            this.socket = socket;
            this.boundAtMs = boundAtMs;
        }
    }

    private static final class ProbeResult {
        final boolean ok;
        final String detail;

        ProbeResult(boolean ok, String detail) {
            this.ok = ok;
            this.detail = detail;
        }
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
    private final ServerSocketFactory socketFactory;
    private final SecureRandom random = new SecureRandom();

    private final Object stateLock = new Object();
    private final Object queueLock = new Object();
    private final Object selfCheckLock = new Object();
    private final Deque<String> outboundQueue = new ArrayDeque<>();
    private final Set<Socket> activeClients = Collections.newSetFromMap(new ConcurrentHashMap<Socket, Boolean>());

    private volatile boolean wantListening;
    private volatile boolean running;
    private volatile ListenerHandle activeListener;
    private volatile ServerSocket serverSocket;
    private volatile int boundPort;
    private long listenerGeneration;
    private ExecutorService acceptAndWorkerPool;
    private ScheduledExecutorService watchdogExecutor;
    private ScheduledFuture<?> idleWatchdogTask;
    private ScheduledFuture<?> fastSelfCheckTask;

    private volatile long lastProbeAtMs;
    private volatile boolean lastProbeOk;
    private volatile String lastProbeDetail = "待自检";
    private volatile int rebindCount;
    private volatile String lastBindError = "";
    private int consecutiveSelfCheckFailures;
    private String lastLoggedRepeatedFailure = "";
    private int repeatedFailureCount;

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
                SystemClock::elapsedRealtime,
                ServerSocket::new);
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
        this(context, callbackExecutor, receiver, disconnected, changed,
                diagnostics, store, port, clock, ServerSocket::new);
    }

    ZeppLoopbackLink(Context context,
                     Executor callbackExecutor,
                     Receiver receiver,
                     Consumer<String> disconnected,
                     Runnable changed,
                     DiagnosticSink diagnostics,
                     TokenStore store,
                     int port,
                     LongSupplier clock,
                     ServerSocketFactory socketFactory) {
        this.context = context;
        this.callbackExecutor = Objects.requireNonNull(callbackExecutor, "callbackExecutor");
        this.receiver = Objects.requireNonNull(receiver, "receiver");
        this.disconnected = Objects.requireNonNull(disconnected, "disconnected");
        this.changed = Objects.requireNonNull(changed, "changed");
        this.diagnostics = diagnostics;
        this.store = Objects.requireNonNull(store, "store");
        this.configuredPort = port;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.socketFactory = Objects.requireNonNull(socketFactory, "socketFactory");
    }

    static InetAddress ipv4LoopbackAddress() throws UnknownHostException {
        return InetAddress.getByAddress(LOOPBACK_IPV4_HOST, new byte[]{127, 0, 0, 1});
    }

    static boolean isIpv4OrMappedLoopback(InetAddress addr) {
        if (addr == null) return false;
        if (addr.isLoopbackAddress()) return true;
        byte[] raw = addr.getAddress();
        if (raw == null) return false;
        if (raw.length == 4) {
            return raw[0] == 127;
        }
        if (raw.length == 16) {
            boolean prefixZeros10 = true;
            for (int i = 0; i < 10; i++) {
                if (raw[i] != 0) {
                    prefixZeros10 = false;
                    break;
                }
            }
            if (!prefixZeros10) return false;
            boolean v4Mapped = (raw[10] == (byte) 0xff && raw[11] == (byte) 0xff);
            boolean v4Compat = (raw[10] == 0 && raw[11] == 0);
            if ((v4Mapped || v4Compat) && raw[12] == 127) {
                return true;
            }
        }
        return false;
    }

    static boolean isOwnedLocalInterfaceAddress(InetAddress addr) {
        if (addr == null) return false;
        try {
            return NetworkInterface.getByInetAddress(addr) != null;
        } catch (SocketException | RuntimeException ignored) {
            return false;
        }
    }

    static boolean isAllowedLoopbackPeer(InetAddress remote, InetAddress localSocketAddr, InetAddress serverBindAddr) {
        if (isIpv4OrMappedLoopback(remote)) {
            return true;
        }
        boolean strictlyBoundToLoopback = isIpv4OrMappedLoopback(localSocketAddr)
                || isIpv4OrMappedLoopback(serverBindAddr);
        if (!strictlyBoundToLoopback) {
            return false;
        }
        return remote == null || isOwnedLocalInterfaceAddress(remote);
    }

    static long computeRebindBackoffMs(int consecutiveFailures) {
        if (consecutiveFailures <= 1) return FAST_REBIND_DELAY_MS;
        int shift = Math.min(3, consecutiveFailures - 1);
        long delay = FAST_REBIND_DELAY_MS << shift;
        return Math.min(WATCHDOG_PERIOD_MS, delay);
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
        return isListening() ? boundPort : 0;
    }

    ServerSocket activeServerSocketForTest() {
        return serverSocket;
    }

    int rebindCount() {
        return rebindCount;
    }

    /**
     * Checks real socket bind state (strictly IPv4 {@code 127.0.0.1}), open fd state, and
     * accept-thread liveness rather than relying solely on the {@code running} flag.
     */
    boolean isListening() {
        ListenerHandle handle = activeListener;
        if (!wantListening || !running || handle == null) return false;
        ServerSocket sock = handle.socket;
        if (sock == null || !sock.isBound() || sock.isClosed() || sock.getLocalPort() <= 0) {
            return false;
        }
        InetAddress boundAddr = sock.getInetAddress();
        if (!(boundAddr instanceof Inet4Address) || !boundAddr.isLoopbackAddress()) {
            return false;
        }
        if (handle.acceptExited) return false;
        Thread thread = handle.acceptThread;
        return thread == null || thread.isAlive();
    }

    String listenerShortSummary() {
        synchronized (stateLock) {
            int port = boundPort > 0 ? boundPort : configuredPort;
            if (!wantListening) {
                return "未启动(" + LOOPBACK_IPV4_HOST + ":" + port + ")";
            }
            if (isListening()) {
                return "存活(" + LOOPBACK_IPV4_HOST + ":" + boundPort + ")";
            }
            return "异常(" + LOOPBACK_IPV4_HOST + ":" + port + ")";
        }
    }

    String listenerDiagnosticSummary() {
        synchronized (stateLock) {
            long now = clock.getAsLong();
            int targetPort = boundPort > 0 ? boundPort : configuredPort;
            if (!wantListening) {
                return "未启动 (目标=" + LOOPBACK_IPV4_HOST + ":" + targetPort + ")";
            }
            ListenerHandle handle = activeListener;
            ServerSocket sock = handle == null ? null : handle.socket;
            boolean bound = sock != null && sock.isBound();
            boolean closed = sock == null || sock.isClosed();
            InetAddress addr = sock == null ? null : sock.getInetAddress();
            String host = addr == null ? "-" : addr.getHostAddress();
            int actualPort = sock == null ? 0 : sock.getLocalPort();
            Thread thread = handle == null ? null : handle.acceptThread;
            boolean acceptAlive = handle != null && !handle.acceptExited && thread != null && thread.isAlive();
            boolean healthy = isListening();

            StringBuilder sb = new StringBuilder();
            sb.append(healthy ? "存活" : "异常").append(" (");
            if (bound && actualPort > 0) {
                sb.append(host).append(':').append(actualPort);
            } else {
                sb.append("目标=").append(LOOPBACK_IPV4_HOST).append(':').append(targetPort);
            }
            sb.append(" | bound=").append(bound)
                    .append(" | closed=").append(closed)
                    .append(" | ipv4Loopback=").append(addr instanceof Inet4Address && addr.isLoopbackAddress())
                    .append(" | acceptAlive=").append(acceptAlive);
            if (handle != null && healthy) {
                long upSec = Math.max(0L, (now - handle.boundAtMs) / 1000L);
                sb.append(" | 已绑定=").append(upSec).append('s');
            }
            sb.append(" | 自检=").append(lastProbeDetail);
            if (lastProbeAtMs > 0L && now >= lastProbeAtMs) {
                long agoSec = Math.max(0L, (now - lastProbeAtMs) / 1000L);
                sb.append('@').append(agoSec).append("s前");
            }
            sb.append(" | 重绑=").append(rebindCount).append('次');
            if (!lastBindError.isEmpty()) {
                sb.append(" | 最近异常=").append(lastBindError);
            }
            sb.append(')');
            return sb.toString();
        }
    }

    boolean isConnected() {
        synchronized (stateLock) {
            return sessionConnected && isListening();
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
            return clock.getAsLong() < quickPairUntilMs && (!wantListening || isListening());
        }
    }

    void armQuickPairWindow() {
        boolean needImmediateRebind = false;
        synchronized (stateLock) {
            long now = clock.getAsLong();
            quickPairUntilMs = now + QUICK_PAIR_WINDOW_MS;
            if (pendingPair != null) {
                approvePendingLocked(pendingPair, now);
                if (wantListening && !isListening()) {
                    needImmediateRebind = true;
                } else if (wantListening) {
                    scheduleSelfCheckLocked(0L);
                }
                if (!needImmediateRebind) {
                    notifyChanged();
                    return;
                }
            } else if (!wantListening) {
                updateStatusLocked("已预开启配对窗口，正在启动通信…");
            } else if (!isListening()) {
                needImmediateRebind = true;
            } else {
                updateStatusLocked("已开启 90 秒配对窗口，请在手表打开「口袋车控」");
                scheduleSelfCheckLocked(0L);
            }
        }
        if (needImmediateRebind) {
            synchronized (selfCheckLock) {
                boolean alreadyRecovered;
                synchronized (stateLock) {
                    consecutiveSelfCheckFailures = 0;
                    alreadyRecovered = isListening();
                }
                boolean recovered = alreadyRecovered || rebindListener("开启配对窗口时监听未存活");
                synchronized (stateLock) {
                    if (recovered && isListening()) {
                        consecutiveSelfCheckFailures = 0;
                        repeatedFailureCount = 0;
                        lastLoggedRepeatedFailure = "";
                        updateStatusLocked("已开启 90 秒配对窗口，请在手表打开「口袋车控」");
                        scheduleSelfCheckLocked(0L);
                    } else if (wantListening) {
                        consecutiveSelfCheckFailures++;
                        updateStatusLocked(unavailableStatusLocked());
                        scheduleSelfCheckLocked(computeRebindBackoffMs(consecutiveSelfCheckFailures));
                    }
                }
            }
        }
        notifyChanged();
    }

    void scheduleSelfCheck() {
        synchronized (stateLock) {
            if (!wantListening) return;
            scheduleSelfCheckLocked(0L);
        }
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
            updateStatusLocked(!wantListening
                    ? "华米通信未启动"
                    : isListening()
                    ? "已解除绑定，在手表打开「口袋车控」可重新配对"
                    : unavailableStatusLocked());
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
        ListenerHandle createdHandle = null;
        synchronized (selfCheckLock) {
            synchronized (stateLock) {
                wantListening = true;
                consecutiveSelfCheckFailures = 0;
                repeatedFailureCount = 0;
                lastLoggedRepeatedFailure = "";
                ensureExecutorsLocked();
                if (isListening()) {
                    scheduleSelfCheckLocked(0L);
                    return;
                }
                createdHandle = tryBindNewListenerLocked(false, "", true);
                if (createdHandle != null) {
                    scheduleSelfCheckLocked(150L);
                } else {
                    consecutiveSelfCheckFailures = 1;
                    scheduleSelfCheckLocked(FAST_REBIND_DELAY_MS);
                }
            }
            awaitAcceptLoopStart(createdHandle);
        }
        notifyChanged();
    }

    private void ensureExecutorsLocked() {
        if (acceptAndWorkerPool == null || acceptAndWorkerPool.isShutdown()) {
            acceptAndWorkerPool = Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "PocketCar-ZeppLoopback");
                t.setDaemon(true);
                return t;
            });
        }
        if (watchdogExecutor == null || watchdogExecutor.isShutdown()) {
            watchdogExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "PocketCar-ZeppWatchdog");
                t.setDaemon(true);
                return t;
            });
        }
        if (idleWatchdogTask == null || idleWatchdogTask.isCancelled()) {
            idleWatchdogTask = watchdogExecutor.scheduleAtFixedRate(
                    this::watchdogTick, WATCHDOG_PERIOD_MS, WATCHDOG_PERIOD_MS, TimeUnit.MILLISECONDS);
        }
    }

    private void scheduleSelfCheckLocked(long delayMs) {
        if (!wantListening || watchdogExecutor == null || watchdogExecutor.isShutdown()) return;
        if (fastSelfCheckTask != null && !fastSelfCheckTask.isDone()) {
            if (delayMs > 0L) return;
            fastSelfCheckTask.cancel(false);
        }
        try {
            fastSelfCheckTask = watchdogExecutor.schedule(
                    this::runSelfCheckSafe, Math.max(0L, delayMs), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
        }
    }

    private void runSelfCheckSafe() {
        try {
            runSelfCheckNow();
        } catch (Throwable unexpected) {
            Log.w(TAG, "Self-check failed unexpectedly: " + unexpected.getMessage());
        }
    }

    private void watchdogTick() {
        checkIdleTimeout();
        runSelfCheckSafe();
    }

    /**
     * Runs an immediate structural + loopback HTTP {@code /v1/ping} self-check and automatically
     * rebinds {@code 127.0.0.1:<port>} if the socket is closed, bound to IPv6-only {@code ::1},
     * missing an active accept thread, or rejecting loopback connections.
     */
    boolean runSelfCheckNow() {
        synchronized (selfCheckLock) {
            int currentPort;
            boolean structurallyHealthy;
            synchronized (stateLock) {
                if (!wantListening) return false;
                structurallyHealthy = isListening();
                currentPort = boundPort;
            }

            if (!structurallyHealthy) {
                if (running) {
                    logDiagnostic("华米本地回环监听中断",
                            LOOPBACK_IPV4_HOST + ":" + (currentPort > 0 ? currentPort : configuredPort)
                                    + " · 自检发现监听套接字已失效（正在自动重绑）",
                            true);
                }
                boolean rebound = rebindListener("自检发现监听未存活");
                if (!rebound) {
                    synchronized (stateLock) {
                        consecutiveSelfCheckFailures++;
                        lastProbeAtMs = clock.getAsLong();
                        lastProbeOk = false;
                        lastProbeDetail = "FAIL:重绑失败(" + lastBindError + ")";
                        long nextDelay = computeRebindBackoffMs(consecutiveSelfCheckFailures);
                        if (nextDelay < WATCHDOG_PERIOD_MS) {
                            scheduleSelfCheckLocked(nextDelay);
                        }
                    }
                    notifyChanged();
                    return false;
                }
                int reboundPort;
                synchronized (stateLock) {
                    reboundPort = boundPort;
                }
                ProbeResult verify = probeLoopbackHttpPing(reboundPort, SELF_PROBE_TIMEOUT_MS);
                synchronized (stateLock) {
                    if (!wantListening) return false;
                    lastProbeAtMs = clock.getAsLong();
                    lastProbeOk = verify.ok && isListening();
                    lastProbeDetail = lastProbeOk
                            ? ("重绑恢复OK(" + LOOPBACK_IPV4_HOST + ":" + reboundPort + ")")
                            : ("FAIL:重绑后探测失败(" + verify.detail + ")");
                    if (lastProbeOk) {
                        consecutiveSelfCheckFailures = 0;
                        repeatedFailureCount = 0;
                        lastLoggedRepeatedFailure = "";
                        lastBindError = "";
                        refreshHealthyStatusLocked();
                    } else {
                        consecutiveSelfCheckFailures++;
                        lastBindError = verify.detail;
                        updateStatusLocked(unavailableStatusLocked());
                        long nextDelay = computeRebindBackoffMs(consecutiveSelfCheckFailures);
                        if (nextDelay < WATCHDOG_PERIOD_MS) {
                            scheduleSelfCheckLocked(nextDelay);
                        }
                    }
                }
                if (verify.ok) {
                    logDiagnostic("华米本地回环已自动恢复",
                            "已重绑 " + LOOPBACK_IPV4_HOST + ":" + reboundPort, false);
                }
                notifyChanged();
                return verify.ok;
            }

            ProbeResult probe = probeLoopbackHttpPing(currentPort, SELF_PROBE_TIMEOUT_MS);
            if (!probe.ok) {
                ProbeResult retryProbe = probeLoopbackHttpPing(currentPort, SELF_PROBE_TIMEOUT_MS);
                if (retryProbe.ok) {
                    probe = retryProbe;
                }
            }
            if (probe.ok) {
                synchronized (stateLock) {
                    if (wantListening && boundPort == currentPort) {
                        consecutiveSelfCheckFailures = 0;
                        repeatedFailureCount = 0;
                        lastLoggedRepeatedFailure = "";
                        lastProbeAtMs = clock.getAsLong();
                        lastProbeOk = true;
                        lastProbeDetail = "OK(" + LOOPBACK_IPV4_HOST + ":" + currentPort + ")";
                    }
                }
                return true;
            }

            boolean shouldLogProbeFailure;
            synchronized (stateLock) {
                if (!wantListening) return false;
                shouldLogProbeFailure = shouldEmitFailureDiagnosticLocked("probe:" + probe.detail);
            }
            if (shouldLogProbeFailure) {
                logDiagnostic("华米本地回环自检失败",
                        LOOPBACK_IPV4_HOST + ":" + currentPort + " · " + probe.detail + "，正在自动重绑", true);
            }
            boolean rebound = rebindListener("自检探测失败: " + probe.detail);
            if (!rebound) {
                synchronized (stateLock) {
                    consecutiveSelfCheckFailures++;
                    lastProbeAtMs = clock.getAsLong();
                    lastProbeOk = false;
                    lastProbeDetail = "FAIL:" + probe.detail + " -> 重绑失败(" + lastBindError + ")";
                    long nextDelay = computeRebindBackoffMs(consecutiveSelfCheckFailures);
                    if (nextDelay < WATCHDOG_PERIOD_MS) {
                        scheduleSelfCheckLocked(nextDelay);
                    }
                }
                notifyChanged();
                return false;
            }

            int newPort;
            synchronized (stateLock) {
                newPort = boundPort;
            }
            ProbeResult verify = probeLoopbackHttpPing(newPort, SELF_PROBE_TIMEOUT_MS);
            synchronized (stateLock) {
                if (!wantListening) return false;
                lastProbeAtMs = clock.getAsLong();
                lastProbeOk = verify.ok && isListening();
                lastProbeDetail = lastProbeOk
                        ? ("重绑恢复OK(" + LOOPBACK_IPV4_HOST + ":" + newPort + ")")
                        : ("FAIL:重绑后仍不可达(" + verify.detail + ")");
                if (lastProbeOk) {
                    consecutiveSelfCheckFailures = 0;
                    repeatedFailureCount = 0;
                    lastLoggedRepeatedFailure = "";
                    lastBindError = "";
                    refreshHealthyStatusLocked();
                } else {
                    consecutiveSelfCheckFailures++;
                    lastBindError = verify.detail;
                    updateStatusLocked(unavailableStatusLocked());
                    long nextDelay = computeRebindBackoffMs(consecutiveSelfCheckFailures);
                    if (nextDelay < WATCHDOG_PERIOD_MS) {
                        scheduleSelfCheckLocked(nextDelay);
                    }
                }
            }
            if (verify.ok) {
                logDiagnostic("华米本地回环已自动恢复",
                        "已重绑 " + LOOPBACK_IPV4_HOST + ":" + newPort, false);
            }
            notifyChanged();
            return verify.ok;
        }
    }

    private boolean shouldEmitFailureDiagnosticLocked(String key) {
        String safeKey = key == null ? "" : key;
        if (safeKey.equals(lastLoggedRepeatedFailure)) {
            repeatedFailureCount++;
            return repeatedFailureCount <= 2;
        }
        lastLoggedRepeatedFailure = safeKey;
        repeatedFailureCount = 1;
        return true;
    }

    private void closeActiveClientsAndWakePolls() {
        synchronized (queueLock) {
            queueLock.notifyAll();
        }
        List<Socket> snapshot = new ArrayList<Socket>(activeClients);
        activeClients.clear();
        for (int i = 0; i < snapshot.size(); i++) {
            closeQuietly(snapshot.get(i));
        }
    }

    private boolean rebindListener(String triggerReason) {
        synchronized (selfCheckLock) {
            ListenerHandle oldHandle;
            ServerSocket oldSocket;
            synchronized (stateLock) {
                if (!wantListening) return false;
                ensureExecutorsLocked();
                oldHandle = activeListener;
                oldSocket = serverSocket;
                activeListener = null;
                serverSocket = null;
                running = false;
                boundPort = 0;
            }
            closeServerQuietly(oldSocket);
            closeActiveClientsAndWakePolls();
            awaitAcceptLoopExit(oldHandle);

            synchronized (stateLock) {
                if (!wantListening) return false;
                rebindCount++;
            }

            ListenerHandle newHandle = null;
            for (int attempt = 1; attempt <= REBIND_EADDRINUSE_MAX_ATTEMPTS; attempt++) {
                boolean finalAttempt = (attempt == REBIND_EADDRINUSE_MAX_ATTEMPTS);
                boolean retryableAddrInUse = false;
                synchronized (stateLock) {
                    if (!wantListening) return false;
                    newHandle = tryBindNewListenerLocked(true, triggerReason, finalAttempt);
                    if (newHandle == null && !finalAttempt && isAddrInUseError(lastBindError)) {
                        retryableAddrInUse = true;
                    }
                }
                if (newHandle != null || !retryableAddrInUse) {
                    break;
                }
                closeActiveClientsAndWakePolls();
                try {
                    Thread.sleep(REBIND_EADDRINUSE_RETRY_BASE_MS * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            awaitAcceptLoopStart(newHandle);
            return newHandle != null && isListening();
        }
    }

    private static boolean isAddrInUseError(String errText) {
        if (errText == null || errText.isEmpty()) return false;
        String lower = errText.toLowerCase(Locale.ROOT);
        return lower.contains("bindexception")
                || lower.contains("eaddrinuse")
                || lower.contains("address already in use");
    }

    private ListenerHandle tryBindNewListenerLocked(boolean isRebind, String triggerReason, boolean emitFailureLog) {
        ServerSocket server = null;
        try {
            InetAddress bindAddr = ipv4LoopbackAddress();
            server = socketFactory.create();
            if (!server.isBound()) {
                server.setReuseAddress(true);
                server.bind(new InetSocketAddress(bindAddr, configuredPort), 16);
            }
            InetAddress actualAddr = server.getInetAddress();
            int actualPort = server.getLocalPort();
            if (!(actualAddr instanceof Inet4Address) || !actualAddr.isLoopbackAddress() || actualPort <= 0) {
                String mismatch = "非 IPv4 回环绑定(" + (actualAddr == null ? "null" : actualAddr.getHostAddress()) + ":" + actualPort + ")";
                closeServerQuietly(server);
                running = false;
                boundPort = 0;
                activeListener = null;
                serverSocket = null;
                lastBindError = mismatch;
                updateStatusLocked(unavailableStatusLocked());
                if (emitFailureLog && shouldEmitFailureDiagnosticLocked("bind:" + mismatch)) {
                    logDiagnostic("华米本地回环绑定校验失败", mismatch, true);
                }
                return null;
            }
            ListenerHandle handle = new ListenerHandle(++listenerGeneration, server, clock.getAsLong());
            activeListener = handle;
            serverSocket = server;
            boundPort = actualPort;
            running = true;
            lastBindError = "";
            ensureExecutorsLocked();
            refreshHealthyStatusLocked();
            acceptAndWorkerPool.execute(() -> acceptLoop(handle));
            return handle;
        } catch (IOException | RuntimeException bindFailed) {
            closeServerQuietly(server);
            running = false;
            boundPort = 0;
            activeListener = null;
            serverSocket = null;
            String errMsg = bindFailed.getClass().getSimpleName()
                    + (bindFailed.getMessage() == null ? "" : (": " + bindFailed.getMessage()));
            lastBindError = errMsg;
            updateStatusLocked(unavailableStatusLocked());
            if (emitFailureLog && shouldEmitFailureDiagnosticLocked("bind:" + errMsg)) {
                String title = isRebind ? "华米本地回环自动重绑失败" : "华米本地回环启动失败";
                String detail = LOOPBACK_IPV4_HOST + ":" + configuredPort + " · " + errMsg
                        + (triggerReason == null || triggerReason.isEmpty() ? "" : (" [" + triggerReason + "]"));
                logDiagnostic(title, detail, true);
            }
            return null;
        }
    }

    private static void awaitAcceptLoopStart(ListenerHandle handle) {
        if (handle == null) return;
        try {
            handle.acceptStarted.await(ACCEPT_START_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void awaitAcceptLoopExit(ListenerHandle handle) {
        if (handle == null) return;
        if (Thread.currentThread() == handle.acceptThread) return;
        try {
            handle.acceptFinished.await(ACCEPT_EXIT_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static ProbeResult probeLoopbackHttpPing(int port, int timeoutMs) {
        if (port <= 0) {
            return new ProbeResult(false, "invalid_port_" + port);
        }
        try (Socket probe = new Socket(Proxy.NO_PROXY)) {
            probe.setReuseAddress(true);
            probe.setSoTimeout(timeoutMs);
            probe.connect(new InetSocketAddress(ipv4LoopbackAddress(), port), timeoutMs);
            OutputStream out = probe.getOutputStream();
            String req = "GET /v1/ping HTTP/1.1\r\nHost: " + LOOPBACK_IPV4_HOST + ":" + port + "\r\nConnection: close\r\n\r\n";
            out.write(req.getBytes(StandardCharsets.US_ASCII));
            out.flush();

            BufferedInputStream in = new BufferedInputStream(probe.getInputStream());
            String statusLine = readAsciiLine(in, 256);
            if (statusLine == null || !statusLine.startsWith("HTTP/1.1 200")) {
                return new ProbeResult(false, "unexpected_status:" + (statusLine == null ? "eof" : statusLine));
            }
            return new ProbeResult(true, "OK");
        } catch (IOException ioErr) {
            String msg = ioErr.getMessage();
            return new ProbeResult(false, ioErr.getClass().getSimpleName() + (msg == null ? "" : (":" + msg)));
        }
    }

    @Override
    public void send(String node, String text, Consumer<String> onFailure) {
        if (text == null || text.isEmpty()) return;
        synchronized (stateLock) {
            if (!isListening() || !sessionConnected || (!liveNode.isEmpty() && !liveNode.equals(node))) {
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
            wantListening = false;
            running = false;
            activeListener = null;
            socketToClose = serverSocket;
            serverSocket = null;
            boundPort = 0;
            poolToStop = acceptAndWorkerPool;
            acceptAndWorkerPool = null;
            watchdogToStop = watchdogExecutor;
            watchdogExecutor = null;
            idleWatchdogTask = null;
            fastSelfCheckTask = null;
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
        closeServerQuietly(socketToClose);
        closeActiveClientsAndWakePolls();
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
            if (!wantListening) return "华米通信未启动";
            if (!isListening()) {
                long delay = computeRebindBackoffMs(consecutiveSelfCheckFailures);
                if (delay < WATCHDOG_PERIOD_MS) {
                    scheduleSelfCheckLocked(delay);
                }
                return unavailableStatusLocked();
            }
            return statusText;
        }
    }

    @Override
    public List<String> connectedDevices() {
        synchronized (stateLock) {
            if (!sessionConnected || !isListening()) return Collections.emptyList();
            String label = liveDeviceName.isEmpty() ? store.deviceName() : liveDeviceName;
            return Collections.singletonList("华米 · " + (label.isEmpty() ? "Zepp OS 手表" : label));
        }
    }

    private void acceptLoop(ListenerHandle handle) {
        handle.acceptThread = Thread.currentThread();
        handle.acceptStarted.countDown();
        ServerSocket server = handle.socket;
        int consecutiveErrors = 0;
        String exitDetail = "";
        try {
            while (wantListening && activeListener == handle && !server.isClosed()) {
                try {
                    Socket client = server.accept();
                    consecutiveErrors = 0;
                    ExecutorService pool = acceptAndWorkerPool;
                    if (!wantListening || activeListener != handle || pool == null || pool.isShutdown()) {
                        closeQuietly(client);
                        exitDetail = "工作线程池已停止";
                        break;
                    }
                    activeClients.add(client);
                    try {
                        pool.execute(() -> handleClient(handle, client));
                    } catch (RejectedExecutionException rejected) {
                        activeClients.remove(client);
                        closeQuietly(client);
                        exitDetail = "工作线程池拒绝执行: " + rejected.getMessage();
                        break;
                    }
                } catch (SocketException sockErr) {
                    if (!wantListening || activeListener != handle || server.isClosed()) {
                        exitDetail = sockErr.getMessage() == null ? "socket_closed" : sockErr.getMessage();
                        break;
                    }
                    consecutiveErrors++;
                    Log.w(TAG, "Loopback accept SocketException (" + consecutiveErrors + "): " + sockErr.getMessage());
                    if (consecutiveErrors >= MAX_CONSECUTIVE_ACCEPT_ERRORS) {
                        exitDetail = "SocketException: " + sockErr.getMessage();
                        break;
                    }
                } catch (IOException ioError) {
                    if (!wantListening || activeListener != handle || server.isClosed()) {
                        exitDetail = ioError.getMessage() == null ? "io_error" : ioError.getMessage();
                        break;
                    }
                    consecutiveErrors++;
                    Log.w(TAG, "Loopback accept error (" + consecutiveErrors + "): " + ioError.getMessage());
                    if (consecutiveErrors >= MAX_CONSECUTIVE_ACCEPT_ERRORS) {
                        exitDetail = "IOException: " + ioError.getMessage();
                        break;
                    }
                }
            }
        } catch (Throwable unexpected) {
            exitDetail = unexpected.getClass().getSimpleName()
                    + (unexpected.getMessage() == null ? "" : (": " + unexpected.getMessage()));
            Log.e(TAG, "Unexpected loopback acceptLoop exit", unexpected);
        } finally {
            handle.acceptExited = true;
            handle.exitReason = exitDetail;
            closeServerQuietly(server);
            handle.acceptFinished.countDown();
            onAcceptLoopExited(handle, exitDetail);
        }
    }

    private void onAcceptLoopExited(ListenerHandle handle, String exitDetail) {
        boolean unexpectedExit = false;
        int failedPort;
        String detail;
        synchronized (stateLock) {
            if (!wantListening || activeListener != handle) {
                return;
            }
            unexpectedExit = true;
            failedPort = boundPort > 0 ? boundPort : configuredPort;
            running = false;
            boundPort = 0;
            activeListener = null;
            serverSocket = null;
            detail = (exitDetail == null || exitDetail.isEmpty()) ? "监听套接字意外关闭" : exitDetail;
            lastBindError = detail;
            updateStatusLocked(unavailableStatusLocked());
            scheduleSelfCheckLocked(200L);
        }
        if (unexpectedExit) {
            logDiagnostic("华米本地回环监听中断",
                    LOOPBACK_IPV4_HOST + ":" + failedPort + " · " + detail + "（正在自动重绑）", true);
            notifyChanged();
        }
    }

    private void handleClient(ListenerHandle handle, Socket client) {
        try (Socket sock = client) {
            try {
                sock.setReuseAddress(true);
            } catch (SocketException ignored) {
            }
            InetAddress serverBindAddr = (handle == null || handle.socket == null)
                    ? null : handle.socket.getInetAddress();
            if (!isAllowedLoopbackPeer(sock.getInetAddress(), sock.getLocalAddress(), serverBindAddr)) {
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
            if (wantListening) {
                Log.w(TAG, "Loopback client error: " + unexpected.getMessage());
            }
        } finally {
            activeClients.remove(client);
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
        ListenerHandle expectedHandle = activeListener;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(maxWaitMs);
        synchronized (queueLock) {
            while (outboundQueue.isEmpty() && isListening() && activeListener == expectedHandle) {
                long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (remainingMs <= 0) break;
                try {
                    queueLock.wait(remainingMs);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (!outboundQueue.isEmpty() && coalesceAfterFirst && isListening()) {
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

    private void refreshHealthyStatusLocked() {
        if (sessionConnected) {
            String label = liveDeviceName.isEmpty() ? "华米手表" : liveDeviceName;
            updateStatusLocked("手表已连接（华米 · " + label + "）");
        } else if (pendingPair != null) {
            updateStatusLocked("等待确认华米手表绑定：" + pendingPair.deviceName());
        } else {
            updateStatusLocked(idleReadyStatus());
        }
    }

    private void expirePairStatesLocked(long now) {
        if (pendingPair != null && now >= pendingPair.expiresAtMs()) {
            pendingPair = null;
        }
        if (approvedPair != null && now >= approvedPair.expiresAtMs()) {
            approvedPair = null;
        }
    }

    private String unavailableStatusLocked() {
        int port = configuredPort > 0 ? configuredPort : DEFAULT_PORT;
        if (lastBindError.contains("Address already in use") || lastBindError.contains("EADDRINUSE")) {
            return "华米本地通信不可用：端口 " + port + " 被占用（正在自动重试）";
        }
        return "华米本地通信不可用：" + LOOPBACK_IPV4_HOST + ":" + port + " 监听异常（正在自动重绑）";
    }

    private String idleReadyStatus() {
        if (!wantListening) return "华米通信未启动";
        if (!isListening()) return unavailableStatusLocked();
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
        if (query == null || query.isEmpty()) return Collections.emptyMap();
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

    private static void closeServerQuietly(ServerSocket socket) {
        if (socket == null) return;
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}
