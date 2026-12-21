package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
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

    private record HttpReply(int status, JSONObject json) {}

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
        List<String> disconnectedNodes = new ArrayList<>();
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
        assertEquals(List.of("zepp:9568512"), disconnectedNodes);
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
        String configPush = BandMessage.configPush(GarageApp.TRIGGER_LONG_PRESS, false);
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
        byte[] raw = stream == null ? new byte[0] : stream.readAllBytes();
        conn.disconnect();
        String text = new String(raw, StandardCharsets.UTF_8).trim();
        return new HttpReply(code, text.isEmpty() ? new JSONObject() : new JSONObject(text));
    }
}
