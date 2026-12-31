package com.otrong.carcontrol.phone;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import javax.net.ssl.HttpsURLConnection;

/**
 * Out-of-band one-time high-speed car image delivery for vivo / iQOO BlueOS Standard watches.
 *
 * <p>Architecture &amp; Coexistence Redlines:
 * <ul>
 *   <li>Never transmits raster PNG chunks over the shared 20-byte BlueOS BLE GATT channel,
 *       keeping {@code vivo 运动健康 + 手机通知 + 腕上车控} 100% online simultaneously.</li>
 *   <li>Encrypts every PNG end-to-end ({@code PCC1} SHA-256 CTR stream + 128-bit Encrypt-then-MAC tag)
 *       with a one-time 128-bit key delivered exclusively over the local BLE session.</li>
 *   <li>Provides dual ephemeral pull endpoints for the watch's {@code @blueos.network.fetch}
 *       (proxied by {@code vivo 运动健康}):
 *       <ol>
 *         <li>Sub-path A: Same-Wi-Fi local LAN ephemeral HTTP server (one-shot delete-on-read, 35s TTL, zero cloud traffic).</li>
 *         <li>Sub-path B: {@code feedback.otrong.com/v1/ephemeral-car} E2EE delete-on-read mailbox (90s TTL, 5G cellular universal fallback).</li>
 *       </ol>
 *   </li>
 * </ul>
 */
final class BlueOsCarImageTransfer {
    static final int MAX_PNG_BYTES = 68 * 1024;
    static final int KEY_BYTES = 16;
    static final int NONCE_BYTES = 12;
    static final int MAC_BYTES = 16;
    static final int HEADER_BYTES = 4 + NONCE_BYTES;
    static final int OVERHEAD_BYTES = HEADER_BYTES + MAC_BYTES;
    static final long LAN_SERVER_TTL_MS = 35_000L;
    static final long TICKET_REUSE_WINDOW_MS = 20_000L;
    private static final int RELAY_CONNECT_TIMEOUT_MS = 6_000;
    private static final int RELAY_READ_TIMEOUT_MS = 8_000;
    private static final int LAN_SOCKET_READ_TIMEOUT_MS = 2_500;
    private static final byte[] MAGIC = new byte[]{'P', 'C', 'C', '1'};
    private static final byte[] MAC_DOMAIN = "PCC1-MAC".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PNG_SIGNATURE = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    };
    private static final SecureRandom RNG = new SecureRandom();

    private BlueOsCarImageTransfer() {}

    record EncryptedEnvelope(String payloadB64Url, String keyB64Url, int pngByteLength) {}

    record PreparedTicket(String hash, List<String> urls, String keyB64Url, long createdAtMs,
                          LanOneShotServer lanServer, String relayUrl) {
        boolean isReusable(String targetHash, long nowMs) {
            if (targetHash == null || !targetHash.equals(hash)) return false;
            if (nowMs < createdAtMs || (nowMs - createdAtMs) > TICKET_REUSE_WINDOW_MS) return false;
            if (lanServer != null && (lanServer.isConsumed() || lanServer.isClosed())) return false;
            return !urls.isEmpty();
        }
    }

    interface RelayUploader {
        String upload(String baseUrl, String payloadB64Url) throws IOException;
    }

    static byte[] extractPngBytes(CarImage.Packaged packaged) {
        if (packaged == null || packaged.hash() == null || packaged.hash().isEmpty()
                || packaged.chunks() == null || packaged.chunks().isEmpty()) {
            return null;
        }
        StringBuilder b64 = new StringBuilder(packaged.chunks().size() * CarImage.CHUNK_CHARS);
        for (int i = 0; i < packaged.chunks().size(); i++) {
            String chunk = packaged.chunks().get(i);
            if (chunk != null) b64.append(chunk);
        }
        if (b64.length() == 0) return null;
        byte[] png;
        try {
            png = Base64.getDecoder().decode(b64.toString());
        } catch (IllegalArgumentException malformed) {
            return null;
        }
        if (!isValidPng(png) || png.length > MAX_PNG_BYTES) {
            return null;
        }
        if (!packaged.hash().equals(computeCarImageHash(png))) {
            return null;
        }
        return png;
    }

    static boolean isValidPng(byte[] bytes) {
        if (bytes == null || bytes.length <= PNG_SIGNATURE.length) return false;
        for (int i = 0; i < PNG_SIGNATURE.length; i++) {
            if (bytes[i] != PNG_SIGNATURE[i]) return false;
        }
        return true;
    }

    static String computeCarImageHash(byte[] pngBytes) {
        if (pngBytes == null || pngBytes.length == 0) return "";
        byte[] digest = sha256(pngBytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest).substring(0, 12);
    }

    static EncryptedEnvelope encryptPng(byte[] pngBytes) {
        byte[] key = new byte[KEY_BYTES];
        byte[] nonce = new byte[NONCE_BYTES];
        RNG.nextBytes(key);
        RNG.nextBytes(nonce);
        return encryptPngWithKeyAndNonce(pngBytes, key, nonce);
    }

    static EncryptedEnvelope encryptPngWithKeyAndNonce(byte[] pngBytes, byte[] key, byte[] nonce) {
        Objects.requireNonNull(pngBytes, "pngBytes");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(nonce, "nonce");
        if (!isValidPng(pngBytes) || pngBytes.length > MAX_PNG_BYTES) {
            throw new IllegalArgumentException("Invalid or oversized PNG payload");
        }
        if (key.length != KEY_BYTES || nonce.length != NONCE_BYTES) {
            throw new IllegalArgumentException("Invalid E2EE key or nonce length");
        }
        byte[] cipher = xorSha256Ctr(pngBytes, key, nonce);
        byte[] mac = computeMacTag(key, nonce, cipher);

        byte[] envelope = new byte[OVERHEAD_BYTES + cipher.length];
        System.arraycopy(MAGIC, 0, envelope, 0, MAGIC.length);
        System.arraycopy(nonce, 0, envelope, MAGIC.length, NONCE_BYTES);
        System.arraycopy(cipher, 0, envelope, HEADER_BYTES, cipher.length);
        System.arraycopy(mac, 0, envelope, HEADER_BYTES + cipher.length, MAC_BYTES);

        String payloadB64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(envelope);
        String keyB64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(key);
        return new EncryptedEnvelope(payloadB64Url, keyB64Url, pngBytes.length);
    }

    static byte[] decryptEnvelope(String payloadB64Url, String keyB64Url, String expectedHash) throws IOException {
        if (payloadB64Url == null || keyB64Url == null) {
            throw new IOException("Missing encrypted payload or key");
        }
        byte[] envelope;
        byte[] key;
        try {
            envelope = Base64.getUrlDecoder().decode(payloadB64Url.trim());
            key = Base64.getUrlDecoder().decode(keyB64Url.trim());
        } catch (IllegalArgumentException badBase64) {
            throw new IOException("Malformed Base64url E2EE envelope", badBase64);
        }
        if (key.length != KEY_BYTES) {
            throw new IOException("Invalid E2EE key size");
        }
        if (envelope.length <= OVERHEAD_BYTES + PNG_SIGNATURE.length
                || envelope.length > OVERHEAD_BYTES + MAX_PNG_BYTES) {
            throw new IOException("E2EE envelope length out of bounds");
        }
        for (int i = 0; i < MAGIC.length; i++) {
            if (envelope[i] != MAGIC[i]) {
                throw new IOException("Unsupported E2EE envelope magic");
            }
        }
        byte[] nonce = Arrays.copyOfRange(envelope, MAGIC.length, HEADER_BYTES);
        int cipherLen = envelope.length - OVERHEAD_BYTES;
        byte[] cipher = Arrays.copyOfRange(envelope, HEADER_BYTES, HEADER_BYTES + cipherLen);
        byte[] receivedMac = Arrays.copyOfRange(envelope, HEADER_BYTES + cipherLen, envelope.length);
        byte[] expectedMac = computeMacTag(key, nonce, cipher);
        int diff = 0;
        for (int i = 0; i < MAC_BYTES; i++) {
            diff |= (receivedMac[i] ^ expectedMac[i]);
        }
        if (diff != 0) {
            throw new IOException("E2EE MAC authentication failed");
        }
        byte[] png = xorSha256Ctr(cipher, key, nonce);
        if (!isValidPng(png)) {
            throw new IOException("Decrypted payload is not a valid PNG");
        }
        if (expectedHash != null && !expectedHash.isEmpty() && !expectedHash.equals(computeCarImageHash(png))) {
            throw new IOException("Decrypted PNG hash mismatch");
        }
        return png;
    }

    private static byte[] xorSha256Ctr(byte[] input, byte[] key, byte[] nonce) {
        MessageDigest sha = newSha256();
        byte[] blockInput = new byte[KEY_BYTES + NONCE_BYTES + 4];
        System.arraycopy(key, 0, blockInput, 0, KEY_BYTES);
        System.arraycopy(nonce, 0, blockInput, KEY_BYTES, NONCE_BYTES);
        byte[] out = new byte[input.length];
        int offset = 0;
        int counter = 0;
        while (offset < input.length) {
            blockInput[28] = (byte) ((counter >>> 24) & 0xFF);
            blockInput[29] = (byte) ((counter >>> 16) & 0xFF);
            blockInput[30] = (byte) ((counter >>> 8) & 0xFF);
            blockInput[31] = (byte) (counter & 0xFF);
            sha.reset();
            byte[] stream = sha.digest(blockInput);
            int chunk = Math.min(32, input.length - offset);
            for (int i = 0; i < chunk; i++) {
                out[offset + i] = (byte) (input[offset + i] ^ stream[i]);
            }
            offset += chunk;
            counter++;
        }
        return out;
    }

    private static byte[] computeMacTag(byte[] key, byte[] nonce, byte[] cipher) {
        MessageDigest sha = newSha256();
        sha.update(MAC_DOMAIN);
        sha.update(key);
        sha.update(nonce);
        sha.update(cipher);
        return Arrays.copyOf(sha.digest(), MAC_BYTES);
    }

    private static byte[] sha256(byte[] data) {
        return newSha256().digest(data);
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static boolean isDisallowedTunnelOrCellularInterface(String ifName) {
        if (ifName == null) return true;
        String lower = ifName.trim().toLowerCase(Locale.ROOT);
        return lower.isEmpty()
                || lower.startsWith("rmnet")
                || lower.startsWith("ccmni")
                || lower.startsWith("pdp")
                || lower.startsWith("clat")
                || lower.startsWith("tun")
                || lower.startsWith("tap")
                || lower.startsWith("ppp")
                || lower.startsWith("ipsec")
                || lower.startsWith("v4-")
                || lower.startsWith("dummy")
                || lower.startsWith("lo");
    }

    static boolean isPreferredWifiInterface(String ifName) {
        if (ifName == null) return false;
        String lower = ifName.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("wlan") || lower.startsWith("ap") || lower.startsWith("swlan") || lower.startsWith("eth");
    }

    static Inet4Address findActiveLanIpv4() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            if (interfaces == null) return null;
            Inet4Address fallbackSiteLocal = null;
            while (interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                if (nif == null || !nif.isUp() || nif.isLoopback() || nif.isPointToPoint() || nif.isVirtual()) {
                    continue;
                }
                String name = nif.getName();
                if (isDisallowedTunnelOrCellularInterface(name)) {
                    continue;
                }
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address ipv4
                            && !ipv4.isLoopbackAddress()
                            && !ipv4.isLinkLocalAddress()
                            && ipv4.isSiteLocalAddress()) {
                        if (isPreferredWifiInterface(name)) {
                            return ipv4;
                        }
                        if (fallbackSiteLocal == null) {
                            fallbackSiteLocal = ipv4;
                        }
                    }
                }
            }
            return fallbackSiteLocal;
        } catch (IOException ignored) {
            return null;
        }
    }

    /**
     * Ephemeral local HTTP server bound strictly to a single private LAN IPv4 address.
     * Serves the E2EE Base64url ciphertext at {@code GET /c/<128bitToken>} at most once
     * (delete-on-read) and self-terminates within {@link #LAN_SERVER_TTL_MS}.
     */
    static final class LanOneShotServer implements AutoCloseable {
        private final ServerSocket serverSocket;
        private final String expectedPath;
        private final String url;
        private final byte[] payloadAscii;
        private final long expiresAtMs;
        private final AtomicBoolean consumed = new AtomicBoolean(false);
        private final AtomicBoolean closed = new AtomicBoolean(false);

        private LanOneShotServer(ServerSocket serverSocket,
                                 String hostAddress,
                                 String tokenHex,
                                 String payloadB64Url,
                                 long ttlMs) {
            this.serverSocket = serverSocket;
            this.expectedPath = "/c/" + tokenHex;
            this.url = "http://" + hostAddress + ":" + serverSocket.getLocalPort() + this.expectedPath;
            this.payloadAscii = payloadB64Url.getBytes(StandardCharsets.US_ASCII);
            this.expiresAtMs = System.currentTimeMillis() + Math.max(1_000L, ttlMs);
        }

        static LanOneShotServer start(InetAddress bindAddr, String payloadB64Url, long ttlMs) throws IOException {
            Objects.requireNonNull(bindAddr, "bindAddr");
            Objects.requireNonNull(payloadB64Url, "payloadB64Url");
            byte[] rnd = new byte[16];
            RNG.nextBytes(rnd);
            StringBuilder hex = new StringBuilder(32);
            for (byte b : rnd) {
                hex.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
            }
            ServerSocket ss = new ServerSocket(0, 2, bindAddr);
            ss.setReuseAddress(true);
            LanOneShotServer server = new LanOneShotServer(ss, bindAddr.getHostAddress(), hex.toString(), payloadB64Url, ttlMs);
            Thread acceptThread = new Thread(server::acceptLoop, "pcc-blueos-lan-car");
            acceptThread.setDaemon(true);
            acceptThread.start();
            return server;
        }

        String url() {
            return url;
        }

        boolean isConsumed() {
            return consumed.get();
        }

        boolean isClosed() {
            return closed.get();
        }

        private void acceptLoop() {
            try {
                while (!closed.get() && !consumed.get()) {
                    long remaining = expiresAtMs - System.currentTimeMillis();
                    if (remaining <= 0L) break;
                    serverSocket.setSoTimeout((int) Math.min(remaining, 5_000L));
                    Socket client;
                    try {
                        client = serverSocket.accept();
                    } catch (SocketTimeoutException tick) {
                        continue;
                    }
                    handleClient(client);
                }
            } catch (IOException ignored) {
                // Socket closed after consumption or TTL expiry.
            } finally {
                close();
            }
        }

        private void handleClient(Socket client) {
            try (Socket sock = client) {
                sock.setSoTimeout(LAN_SOCKET_READ_TIMEOUT_MS);
                InputStream in = sock.getInputStream();
                OutputStream out = sock.getOutputStream();
                String requestLine = readRequestLineBounded(in, 1024);
                if (requestLine == null || !matchesExpectedGet(requestLine, expectedPath)) {
                    byte[] notFound = ("HTTP/1.1 404 Not Found\r\n"
                            + "Cache-Control: no-store\r\n"
                            + "Content-Length: 0\r\n"
                            + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
                    out.write(notFound);
                    out.flush();
                    return;
                }
                if (!consumed.compareAndSet(false, true)) {
                    byte[] gone = ("HTTP/1.1 404 Not Found\r\n"
                            + "Cache-Control: no-store\r\n"
                            + "Content-Length: 0\r\n"
                            + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
                    out.write(gone);
                    out.flush();
                    return;
                }
                byte[] headers = ("HTTP/1.1 200 OK\r\n"
                        + "Content-Type: text/plain; charset=utf-8\r\n"
                        + "Cache-Control: no-store\r\n"
                        + "X-Content-Type-Options: nosniff\r\n"
                        + "Content-Length: " + payloadAscii.length + "\r\n"
                        + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
                out.write(headers);
                out.write(payloadAscii);
                out.flush();
            } catch (IOException ignored) {
            } finally {
                if (consumed.get()) {
                    close();
                }
            }
        }

        static boolean matchesExpectedGet(String requestLine, String expectedPath) {
            if (requestLine == null || expectedPath == null) return false;
            String[] parts = requestLine.trim().split("\\s+");
            if (parts.length < 2 || !"GET".equals(parts[0])) return false;
            String target = parts[1];
            int q = target.indexOf('?');
            String pathOnly = q >= 0 ? target.substring(0, q) : target;
            return expectedPath.equals(pathOnly);
        }

        private static String readRequestLineBounded(InputStream in, int maxBytes) throws IOException {
            ByteArrayOutputStream buf = new ByteArrayOutputStream(128);
            for (int i = 0; i < maxBytes; i++) {
                int b = in.read();
                if (b == -1) break;
                if (b == '\n') break;
                if (b != '\r') buf.write(b);
            }
            if (buf.size() == 0) return null;
            return new String(buf.toByteArray(), StandardCharsets.US_ASCII);
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                try {
                    serverSocket.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    static String uploadEphemeralRelay(String baseUrl, String payloadB64Url) throws IOException {
        String normalizedBase = (baseUrl == null || baseUrl.trim().isEmpty()
                ? FeedbackUploader.DEFAULT_BASE_URL
                : baseUrl.trim()).replaceAll("/+$", "");
        FeedbackUploader.ChallengeTicket ticket = fetchRelayChallenge(normalizedBase + "/v1/challenge");
        String nonce = FeedbackUploader.solveProofOfWork(
                ticket.challenge(), ticket.difficulty(), FeedbackUploader.DEFAULT_MAX_POW_ITERATIONS);
        String bodyJson;
        try {
            bodyJson = new JSONObject()
                    .put("challenge", ticket.challenge())
                    .put("nonce", nonce)
                    .put("ciphertext", payloadB64Url)
                    .toString();
        } catch (JSONException impossible) {
            throw new IOException("Failed to serialize ephemeral relay request", impossible);
        }
        byte[] utf8 = bodyJson.getBytes(StandardCharsets.UTF_8);
        HttpsURLConnection conn = openHttps(normalizedBase + "/v1/ephemeral-car", "POST");
        try {
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(utf8.length);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream out = conn.getOutputStream()) {
                out.write(utf8);
            }
            int code = conn.getResponseCode();
            String respText = readBoundedText(conn, code, 16 * 1024);
            return parseEphemeralUploadUrl(code, respText);
        } finally {
            conn.disconnect();
        }
    }

    static String parseEphemeralUploadUrl(int httpCode, String responseJson) throws IOException {
        if (httpCode != 200) {
            throw new IOException("Ephemeral relay HTTP " + httpCode);
        }
        try {
            JSONObject obj = new JSONObject(responseJson == null ? "" : responseJson);
            if (!obj.optBoolean("ok", false)) {
                throw new IOException("Ephemeral relay rejected: " + obj.optString("code", "ERR"));
            }
            String url = obj.optString("url", "").trim();
            if (!url.startsWith("https://")) {
                throw new IOException("Ephemeral relay returned non-HTTPS URL");
            }
            return url;
        } catch (JSONException badJson) {
            throw new IOException("Malformed ephemeral relay response", badJson);
        }
    }

    private static FeedbackUploader.ChallengeTicket fetchRelayChallenge(String endpoint) throws IOException {
        HttpsURLConnection conn = openHttps(endpoint, "GET");
        try {
            int code = conn.getResponseCode();
            String body = readBoundedText(conn, code, 8 * 1024);
            return FeedbackUploader.parseChallengeResponse(code, body);
        } finally {
            conn.disconnect();
        }
    }

    private static HttpsURLConnection openHttps(String urlString, String method) throws IOException {
        URL url = new URL(urlString);
        if (!"https".equalsIgnoreCase(url.getProtocol())) {
            throw new IOException("HTTPS required for ephemeral car relay");
        }
        HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(RELAY_CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(RELAY_READ_TIMEOUT_MS);
        conn.setUseCaches(false);
        conn.setInstanceFollowRedirects(false);
        conn.setRequestProperty(FeedbackUploader.CLIENT_HEADER_NAME, FeedbackUploader.CLIENT_HEADER_VALUE);
        conn.setRequestProperty("Accept", "application/json");
        return conn;
    }

    private static String readBoundedText(HttpsURLConnection conn, int status, int maxBytes) throws IOException {
        InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (stream == null) return "";
        try (InputStream in = stream) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (out.size() + n > maxBytes) {
                    throw new IOException("Relay response exceeded size cap");
                }
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /**
     * Background coordinator preparing dual-path (LAN first + E2EE relay fallback) tickets
     * completely off the main/BLE thread.
     */
    static final class Coordinator {
        private final String relayBaseUrl;
        private final RelayUploader relayUploader;
        private final ExecutorService executor;
        private PreparedTicket lastTicket;

        Coordinator() {
            this(FeedbackUploader.DEFAULT_BASE_URL, BlueOsCarImageTransfer::uploadEphemeralRelay);
        }

        Coordinator(String relayBaseUrl, RelayUploader relayUploader) {
            this.relayBaseUrl = relayBaseUrl == null ? FeedbackUploader.DEFAULT_BASE_URL : relayBaseUrl;
            this.relayUploader = Objects.requireNonNull(relayUploader, "relayUploader");
            this.executor = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "pcc-blueos-car-transfer");
                t.setDaemon(true);
                return t;
            });
        }

        void prepareAsync(String hash, byte[] pngBytes, Consumer<PreparedTicket> callback) {
            Objects.requireNonNull(callback, "callback");
            if (hash == null || hash.isEmpty() || !isValidPng(pngBytes) || pngBytes.length > MAX_PNG_BYTES) {
                callback.accept(null);
                return;
            }
            byte[] snapshot = pngBytes.clone();
            executor.execute(() -> {
                PreparedTicket ticket = prepareBlocking(hash, snapshot, System.currentTimeMillis());
                callback.accept(ticket);
            });
        }

        synchronized PreparedTicket prepareBlocking(String hash, byte[] pngBytes, long nowMs) {
            if (lastTicket != null && lastTicket.isReusable(hash, nowMs)) {
                return lastTicket;
            }
            if (lastTicket != null && lastTicket.lanServer() != null) {
                lastTicket.lanServer().close();
            }
            EncryptedEnvelope encrypted = encryptPng(pngBytes);
            List<String> urls = new ArrayList<>(2);
            LanOneShotServer lanServer = null;
            Inet4Address lanAddr = findActiveLanIpv4();
            if (lanAddr != null) {
                try {
                    lanServer = LanOneShotServer.start(lanAddr, encrypted.payloadB64Url(), LAN_SERVER_TTL_MS);
                    urls.add(lanServer.url());
                } catch (IOException ignored) {
                    lanServer = null;
                }
            }
            String relayUrl = "";
            try {
                String uploaded = relayUploader.upload(relayBaseUrl, encrypted.payloadB64Url());
                if (uploaded != null && !uploaded.isEmpty()) {
                    relayUrl = uploaded;
                    urls.add(uploaded);
                }
            } catch (IOException ignored) {
                // Offline Wi-Fi / LAN-only environment can still succeed via lanServer.
            }
            if (urls.isEmpty()) {
                if (lanServer != null) lanServer.close();
                return null;
            }
            PreparedTicket created = new PreparedTicket(
                    hash,
                    Collections.unmodifiableList(urls),
                    encrypted.keyB64Url(),
                    nowMs,
                    lanServer,
                    relayUrl);
            lastTicket = created;
            return created;
        }

        synchronized void resetActiveTicket() {
            if (lastTicket != null && lastTicket.lanServer() != null) {
                lastTicket.lanServer().close();
            }
            lastTicket = null;
        }

        synchronized void close() {
            resetActiveTicket();
            executor.shutdownNow();
        }
    }
}
