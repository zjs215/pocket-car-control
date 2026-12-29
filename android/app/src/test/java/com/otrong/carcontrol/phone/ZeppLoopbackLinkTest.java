package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class ZeppLoopbackLinkTest {

    private static final class MemoryTokenStore implements ZeppLoopbackLink.TokenStore {
        private String token = "";
        private String deviceName = "";
        private String nodeId = "";

        @Override public String token() { return token; }
        @Override public String deviceName() { return deviceName; }
        @Override public String nodeId() { return nodeId; }

        @Override public void save(String token, String deviceName, String nodeId) {
            this.token = token == null ? "" : token;
            this.deviceName = deviceName == null ? "" : deviceName;
            this.nodeId = nodeId == null ? "" : nodeId;
        }

        @Override public void clear() {
            this.token = "";
            this.deviceName = "";
            this.nodeId = "";
        }
    }

    private static final class HttpReply {
        private final int status;
        private final JSONObject json;

        HttpReply(int status, JSONObject json) {
            this.status = status;
            this.json = json;
        }

        int status() { return status; }
        JSONObject json() { return json; }
    }

    private ZeppLoopbackLink link;

    @After
    public void tearDown() {
        if (link != null) {
            link.close();
            link = null;
        }
    }

    @Test
    public void rejectsUnauthenticatedRequestsAndSupportsExplicitApprovalHandshake() throws Exception {
        AtomicLong clock = new AtomicLong(1_000L);
        MemoryTokenStore store = new MemoryTokenStore();
        List<String> disconnectedNodes = new ArrayList<String>();
        link = new ZeppLoopbackLink(
                null,
                Runnable::run,
                (node, data) -> {},
                disconnectedNodes::add,
                () -> {},
                (title, detail, warning) -> {},
                store,
                0,
                clock::get);
        link.connect();
        int port = link.boundPort();
        assertTrue(port > 0);
        assertTrue(link.isListening());

        // Ping reports unpaired initially
        HttpReply ping = request(port, "GET", "/v1/ping", "", null);
        assertEquals(200, ping.status());
        assertFalse(ping.json().getBoolean("paired"));

        // Message endpoint rejects missing/invalid token with 401
        HttpReply unauth = request(port, "POST", "/v1/message?waitReplyMs=50", "bad_token", "{\"v\":1,\"type\":\"hello\"}");
        assertEquals(401, unauth.status());

        // First pair request without quick-pair window enters pending approval
        String nonce = "nonce_balance_001";
        HttpReply pending = request(port, "POST", "/v1/pair", "",
                new JSONObject().put("nonce", nonce).put("deviceName", "Amazfit Balance 2").put("deviceSource", 9568512).toString());
        assertEquals(200, pending.status());
        assertEquals("pending", pending.json().getString("status"));
        assertTrue(link.hasPendingPair());
        assertEquals("Amazfit Balance 2", link.pendingPairDeviceName());

        // User approves on phone
        assertTrue(link.approvePendingPair());
        assertFalse(link.hasPendingPair());

        // Next poll with matching nonce receives the 256-bit token
        HttpReply approved = request(port, "POST", "/v1/pair", "",
                new JSONObject().put("nonce", nonce).put("deviceName", "Amazfit Balance 2").put("deviceSource", 9568512).toString());
        assertEquals(200, approved.status());
        assertEquals("paired", approved.json().getString("status"));
        String token = approved.json().getString("token");
        assertEquals(64, token.length());
        assertEquals("zepp:9568512", approved.json().getString("node"));
        assertTrue(link.isConnected());

        // Explicit /v1/bye marks session disconnected cleanly
        HttpReply bye = request(port, "POST", "/v1/bye", token, "{}");
        assertEquals(200, bye.status());
        assertFalse(link.isConnected());
        assertEquals(Collections.singletonList("zepp:9568512"), disconnectedNodes);
    }

    @Test
    public void quickPairWindowMintsTokenImmediatelyAndRoundTripsInlineAndLongPollMessages() throws Exception {
        AtomicLong clock = new AtomicLong(5_000L);
        MemoryTokenStore store = new MemoryTokenStore();
        link = new ZeppLoopbackLink(
                null,
                Runnable::run,
                (node, data) -> {
                    try {
                        JSONObject msg = new JSONObject(new String(data, StandardCharsets.UTF_8));
                        if ("hello".equals(msg.optString("type"))) {
                            JSONObject reply = BandMessage.helloReply(msg.getString("id"), "0.7.1")
                                    .put("brand", "GALAXY")
                                    .put("brandName", "吉利银河");
                            link.send(node, reply.toString(), err -> {});
                        }
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                },
                node -> {},
                () -> {},
                null,
                store,
                0,
                clock::get);
        link.connect();
        int port = link.boundPort();

        // Arm 90-second quick-pair window
        link.armQuickPairWindow();
        assertTrue(link.isQuickPairArmed());

        HttpReply paired = request(port, "POST", "/v1/pair", "",
                new JSONObject().put("nonce", "quick_nonce_12345").put("deviceName", "Amazfit T-Rex 3").put("deviceSource", 8716544).toString());
        assertEquals(200, paired.status());
        assertEquals("paired", paired.json().getString("status"));
        assertFalse("quick-pair window is one-shot once consumed", link.isQuickPairArmed());
        String token = paired.json().getString("token");

        // Send BandMessage v1 hello and receive inline hello-reply within the same HTTP round-trip
        String helloReq = new JSONObject()
                .put("v", 1)
                .put("id", "hello_1")
                .put("type", "hello")
                .put("bandApp", "0.1.0")
                .put("minPhoneApp", "0.1.14")
                .toString();
        HttpReply msgReply = request(port, "POST", "/v1/message?waitReplyMs=2000", token, helloReq);
        assertEquals(200, msgReply.status());
        JSONArray inlineMessages = msgReply.json().getJSONArray("messages");
        assertEquals(1, inlineMessages.length());
        JSONObject helloReply = new JSONObject(inlineMessages.getString(0));
        assertEquals("hello-reply", helloReply.getString("type"));
        assertEquals("hello_1", helloReply.getString("id"));
        assertEquals("GALAXY", helloReply.getString("brand"));

        // Verify /v1/poll wakes immediately when phone broadcasts a wearable config push
        CompletableFuture<HttpReply> pollFuture = CompletableFuture.supplyAsync(() -> {
            try {
                return request(port, "GET", "/v1/poll?waitMs=4000", token, null);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        Thread.sleep(120);
        String configPush = new WearConfig(GarageApp.TRIGGER_LONG_PRESS, false, null, "", "", null, null, "", "")
                .encode(WearConfig.Target.ZEPP).text();
        link.send("zepp:8716544", configPush, reason -> {
            throw new AssertionError("Unexpected send failure: " + reason);
        });

        HttpReply pollReply = pollFuture.get(3, TimeUnit.SECONDS);
        assertNotNull(pollReply);
        assertEquals(200, pollReply.status());
        JSONArray pushed = pollReply.json().getJSONArray("messages");
        assertEquals(1, pushed.length());
        JSONObject pushedJson = new JSONObject(pushed.getString(0));
        assertEquals("config", pushedJson.getString("type"));
        assertEquals("long_press", pushedJson.getString("trigger"));
        assertFalse(pushedJson.getBoolean("haptics"));
    }

    @Test
    public void denyPairAndUnpairRevokeAccessImmediately() throws Exception {
        AtomicLong clock = new AtomicLong(10_000L);
        MemoryTokenStore store = new MemoryTokenStore();
        link = new ZeppLoopbackLink(
                null,
                Runnable::run,
                (node, data) -> {},
                node -> {},
                () -> {},
                null,
                store,
                0,
                clock::get);
        link.connect();
        int port = link.boundPort();

        HttpReply pending = request(port, "POST", "/v1/pair", "",
                new JSONObject().put("nonce", "deny_nonce_999").put("deviceName", "Amazfit Bip 6").toString());
        assertEquals("pending", pending.json().getString("status"));
        assertTrue(link.denyPendingPair());

        HttpReply denied = request(port, "POST", "/v1/pair", "",
                new JSONObject().put("nonce", "deny_nonce_999").put("deviceName", "Amazfit Bip 6").toString());
        assertEquals("denied", denied.json().getString("status"));

        // Pair via quick window, then unpair and confirm token returns 401
        link.armQuickPairWindow();
        String token = request(port, "POST", "/v1/pair", "",
                new JSONObject().put("nonce", "valid_nonce_777").put("deviceName", "Amazfit Bip 6").toString())
                .json().getString("token");
        assertEquals(200, request(port, "GET", "/v1/poll?waitMs=10", token, null).status());

        link.unpair();
        assertFalse(link.hasPairedDevice());
        assertEquals(401, request(port, "GET", "/v1/poll?waitMs=10", token, null).status());
    }

    @Test
    public void bindsStrictlyToIpv4LoopbackWithReuseAddressAndReportsLiveDiagnostics() throws Exception {
        InetAddress addr = ZeppLoopbackLink.ipv4LoopbackAddress();
        assertTrue(addr instanceof Inet4Address);
        assertEquals("127.0.0.1", addr.getHostAddress());

        AtomicLong clock = new AtomicLong(20_000L);
        MemoryTokenStore store = new MemoryTokenStore();
        link = new ZeppLoopbackLink(
                null,
                Runnable::run,
                (node, data) -> {},
                node -> {},
                () -> {},
                null,
                store,
                0,
                clock::get);
        assertEquals("未启动 (目标=127.0.0.1:0)", link.listenerDiagnosticSummary());

        link.connect();
        int port = link.boundPort();
        assertTrue(port > 0);
        ServerSocket sock = link.activeServerSocketForTest();
        assertNotNull(sock);
        assertTrue(sock.getInetAddress() instanceof Inet4Address);
        assertEquals("127.0.0.1", sock.getInetAddress().getHostAddress());
        assertTrue("SO_REUSEADDR must be enabled prior to bind", sock.getReuseAddress());

        clock.addAndGet(5_000L);
        assertTrue(link.runSelfCheckNow());
        clock.addAndGet(2_000L);
        String diag = link.listenerDiagnosticSummary();
        assertTrue(diag.startsWith("存活 (127.0.0.1:" + port));
        assertTrue(diag.contains("bound=true"));
        assertTrue(diag.contains("closed=false"));
        assertTrue(diag.contains("ipv4Loopback=true"));
        assertTrue(diag.contains("acceptAlive=true"));
        assertTrue(diag.contains("已绑定=7s"));
        assertTrue(diag.contains("自检=OK(127.0.0.1:" + port + ")@2s前"));
        assertEquals("存活(127.0.0.1:" + port + ")", link.listenerShortSummary());
    }

    @Test
    public void rejectsIpv6OnlyLoopbackSocketNeverEntersFakeRunningAndAutoRebindsToIpv4() throws Exception {
        AtomicLong clock = new AtomicLong(30_000L);
        MemoryTokenStore store = new MemoryTokenStore();
        List<String> diagLogs = new CopyOnWriteArrayList<String>();
        AtomicInteger createCalls = new AtomicInteger(0);

        link = new ZeppLoopbackLink(
                null,
                Runnable::run,
                (node, data) -> {},
                node -> {},
                () -> {},
                (title, detail, warning) -> diagLogs.add((warning ? "[!] " : "") + title + ": " + detail),
                store,
                0,
                clock::get,
                () -> {
                    if (createCalls.incrementAndGet() == 1) {
                        // Simulate Android libcore InetAddress.getLoopbackAddress() returning IPv6 ::1
                        ServerSocket v6 = new ServerSocket();
                        v6.setReuseAddress(true);
                        v6.bind(new InetSocketAddress(InetAddress.getByName("::1"), 0), 16);
                        return v6;
                    }
                    return new ServerSocket();
                });

        link.connect();
        // Immediately after initial ::1 misbind, link must NOT report fake running
        if (createCalls.get() == 1) {
            assertFalse("IPv6 ::1-only bind must never report listening", link.isListening());
            assertEquals(0, link.boundPort());
            assertTrue(link.status().startsWith("华米本地通信不可用："));
        }

        // Self-check detects unhealthy listener and automatically rebinds to IPv4 127.0.0.1
        assertTrue(link.runSelfCheckNow());
        assertTrue(link.isListening());
        assertTrue(link.rebindCount() >= 1);
        int port = link.boundPort();
        assertTrue(port > 0);
        assertTrue(link.activeServerSocketForTest().getInetAddress() instanceof Inet4Address);
        assertTrue(diagLogs.stream().anyMatch(entry -> entry.contains("华米本地回环绑定校验失败")));

        // Verify Zepp side-service pairing over IPv4 127.0.0.1 succeeds end-to-end after recovery
        link.armQuickPairWindow();
        assertTrue(link.isQuickPairArmed());
        HttpReply paired = request(port, "POST", "/v1/pair", "",
                new JSONObject().put("nonce", "cesb_fix_nonce").put("deviceName", "Amazfit Active 2").toString());
        assertEquals(200, paired.status());
        assertEquals("paired", paired.json().getString("status"));
    }

    @Test
    public void unexpectedAcceptSocketClosureClearsFakeRunningAndAutoRebindsPreservingArmedQuickPairWindow()
            throws Exception {
        int dedicatedPort = reserveEphemeralIpv4Port();
        AtomicLong clock = new AtomicLong(40_000L);
        MemoryTokenStore store = new MemoryTokenStore();
        List<String> diagLogs = new CopyOnWriteArrayList<String>();

        link = new ZeppLoopbackLink(
                null,
                Runnable::run,
                (node, data) -> {},
                node -> {},
                () -> {},
                (title, detail, warning) -> diagLogs.add((warning ? "[!] " : "") + title + ": " + detail),
                store,
                dedicatedPort,
                clock::get);
        link.connect();
        assertEquals(dedicatedPort, link.boundPort());
        assertTrue(link.isListening());

        link.armQuickPairWindow();
        assertTrue(link.isQuickPairArmed());

        // Wait for initial async self-check scheduled by armQuickPairWindow to settle
        assertTrue(link.runSelfCheckNow());

        // Simulate unexpected OS / Freezer fd closure of ServerSocket
        ServerSocket oldSocket = link.activeServerSocketForTest();
        assertNotNull(oldSocket);
        oldSocket.close();

        // Real socket state check must immediately detect closure (zero fake-running window)
        assertFalse("Closed ServerSocket must immediately clear listening state", link.isListening());

        // Autonomous background watchdog (scheduled by onAcceptLoopExited) automatically rebinds the port
        long recoverDeadline = System.currentTimeMillis() + 2_500L;
        while (!link.isListening() && System.currentTimeMillis() < recoverDeadline) {
            Thread.sleep(25L);
        }
        if (!link.isListening()) {
            assertTrue(link.runSelfCheckNow());
        }
        assertTrue(link.isListening());
        assertEquals(dedicatedPort, link.boundPort());
        assertTrue(link.rebindCount() >= 1);
        assertTrue("Armed 90s quick-pair window must survive automatic rebind", link.isQuickPairArmed());
        assertEquals("已开启 90 秒配对窗口，请在手表打开「口袋车控」", link.status());
        assertTrue(diagLogs.stream().anyMatch(entry -> entry.contains("华米本地回环监听中断")));
        assertTrue(diagLogs.stream().anyMatch(entry -> entry.contains("华米本地回环已自动恢复")));

        HttpReply paired = request(dedicatedPort, "POST", "/v1/pair", "",
                new JSONObject().put("nonce", "rebind_pair_001").put("deviceName", "Amazfit GTR 4").toString());
        assertEquals(200, paired.status());
        assertEquals("paired", paired.json().getString("status"));
    }

    @Test
    public void portConflictAvoidsFakeRunningAndAutoRecoversOncePortFrees() throws Exception {
        ServerSocket blocker = new ServerSocket();
        blocker.setReuseAddress(true);
        blocker.bind(new InetSocketAddress(ZeppLoopbackLink.ipv4LoopbackAddress(), 0), 4);
        int occupiedPort = blocker.getLocalPort();

        try {
            AtomicLong clock = new AtomicLong(50_000L);
            MemoryTokenStore store = new MemoryTokenStore();
            link = new ZeppLoopbackLink(
                    null,
                    Runnable::run,
                    (node, data) -> {},
                    node -> {},
                    () -> {},
                    null,
                    store,
                    occupiedPort,
                    clock::get);

            link.connect();
            assertFalse(link.isListening());
            assertEquals(0, link.boundPort());
            assertTrue(link.status().startsWith("华米本地通信不可用："));
            assertTrue(link.listenerDiagnosticSummary().startsWith("异常 ("));
            assertTrue(link.listenerDiagnosticSummary().contains("bound=false"));

            // Arming quick-pair while port is still occupied must NOT falsely claim ready
            link.armQuickPairWindow();
            assertFalse(link.isQuickPairArmed());
            assertTrue(link.status().startsWith("华米本地通信不可用："));
        } finally {
            blocker.close();
        }

        // Once the conflicting socket closes, self-check automatically rebinds and restores the armed window
        assertTrue(link.runSelfCheckNow());
        assertTrue(link.isListening());
        assertEquals(occupiedPort, link.boundPort());
        assertTrue(link.isQuickPairArmed());
        assertEquals("已开启 90 秒配对窗口，请在手表打开「口袋车控」", link.status());

        HttpReply ping = request(occupiedPort, "GET", "/v1/ping", "", null);
        assertEquals(200, ping.status());
        assertTrue(ping.json().getBoolean("ok"));
    }

    private static int reserveEphemeralIpv4Port() throws IOException {
        try (ServerSocket probe = new ServerSocket()) {
            probe.setReuseAddress(true);
            probe.bind(new InetSocketAddress(ZeppLoopbackLink.ipv4LoopbackAddress(), 0), 1);
            return probe.getLocalPort();
        }
    }

    private static byte[] readStreamBytes(InputStream stream) throws IOException {
        if (stream == null) return new byte[0];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = stream.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static HttpReply request(int port, String method, String pathAndQuery, String token, String body)
            throws Exception {
        URL url = new URL("http://127.0.0.1:" + port + pathAndQuery);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(3_000);
        conn.setReadTimeout(6_000);
        conn.setRequestMethod(method);
        if (token != null && !token.isEmpty()) {
            conn.setRequestProperty("X-PocketCar-Token", token);
        }
        if (body != null) {
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }
        }
        int code = conn.getResponseCode();
        InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        byte[] raw;
        try {
            raw = readStreamBytes(stream);
        } finally {
            if (stream != null) {
                try {
                    stream.close();
                } catch (IOException ignored) {
                }
            }
            conn.disconnect();
        }
        String text = new String(raw, StandardCharsets.UTF_8).trim();
        return new HttpReply(code, text.isEmpty() ? new JSONObject() : new JSONObject(text));
    }
}
