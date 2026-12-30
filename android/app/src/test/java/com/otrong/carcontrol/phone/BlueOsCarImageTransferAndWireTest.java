package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class BlueOsCarImageTransferAndWireTest {

    private static final String VECTOR_HASH = "6_T2NaF9ENbr";
    private static final String VECTOR_KEY_B64U = "AQIDBAUGBwgJCgsMDQ4PEA";
    private static final String VECTOR_PAYLOAD_B64U =
            "UENDMaGio6SlpqeoqaqrrJzMIAfVH61amjyN4An-AXao8QETTVvWMmF0NH_leAb6ejRLI-U8BRiV_Oug4_RYNvqSF6VAvmFxoTMN9qWR-Nt00ZSMCfUHviVFkHG19YuE-JRu";
    private static final String VECTOR_PNG_B64 =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAACklEQVR4nGMAAQAABQABDQottAAAAABJRU5ErkJggg==";

    private static byte[] vectorPngBytes() {
        return Base64.getDecoder().decode(VECTOR_PNG_B64);
    }

    @Test
    public void matchesCrossLanguagePcc1E2eeVectorAndRejectsTamperedCiphertext() throws Exception {
        byte[] png = vectorPngBytes();
        byte[] key = new byte[16];
        for (int i = 0; i < 16; i++) key[i] = (byte) (i + 1);
        byte[] nonce = new byte[12];
        for (int i = 0; i < 12; i++) nonce[i] = (byte) (0xA1 + i);

        assertEquals(VECTOR_HASH, BlueOsCarImageTransfer.computeCarImageHash(png));

        BlueOsCarImageTransfer.EncryptedEnvelope encrypted =
                BlueOsCarImageTransfer.encryptPngWithKeyAndNonce(png, key, nonce);
        assertEquals(VECTOR_KEY_B64U, encrypted.keyB64Url());
        assertEquals(VECTOR_PAYLOAD_B64U, encrypted.payloadB64Url());

        byte[] decrypted = BlueOsCarImageTransfer.decryptEnvelope(
                VECTOR_PAYLOAD_B64U, VECTOR_KEY_B64U, VECTOR_HASH);
        assertArrayEquals(png, decrypted);

        CarImage.Packaged packaged = CarImage.packagePng(png);
        assertNotNull(packaged);
        assertEquals(VECTOR_HASH, packaged.hash());
        assertArrayEquals(png, BlueOsCarImageTransfer.extractPngBytes(packaged));

        byte[] rawEnv = Base64.getUrlDecoder().decode(VECTOR_PAYLOAD_B64U);
        rawEnv[20] ^= 0x01;
        String tamperedB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(rawEnv);
        try {
            BlueOsCarImageTransfer.decryptEnvelope(tamperedB64, VECTOR_KEY_B64U, VECTOR_HASH);
            fail("Expected tampered E2EE envelope to fail MAC authentication");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("MAC"));
        }

        try {
            BlueOsCarImageTransfer.decryptEnvelope(VECTOR_PAYLOAD_B64U, VECTOR_KEY_B64U, "MismatchHash");
            fail("Expected wrong expectedHash to fail verification");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("hash"));
        }
    }

    @Test
    public void lanOneShotServerEnforcesTokenPathAndAtomicDeleteOnRead() throws Exception {
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        BlueOsCarImageTransfer.LanOneShotServer server = BlueOsCarImageTransfer.LanOneShotServer.start(
                loopback, VECTOR_PAYLOAD_B64U, 10_000L);
        try {
            String validUrl = server.url();
            assertTrue(validUrl.startsWith("http://127.0.0.1:"));

            // Wrong token path returns 404 without burning the legitimate one-time payload
            int slashIdx = validUrl.lastIndexOf('/');
            String wrongUrl = validUrl.substring(0, slashIdx + 1) + "00000000000000000000000000000000";
            HttpURLConnection badConn = (HttpURLConnection) new URL(wrongUrl).openConnection();
            badConn.setConnectTimeout(3000);
            badConn.setReadTimeout(3000);
            assertEquals(404, badConn.getResponseCode());
            badConn.disconnect();
            assertFalse(server.isConsumed());

            // First valid GET returns 200 OK with no-store and exact E2EE ciphertext
            HttpURLConnection okConn = (HttpURLConnection) new URL(validUrl).openConnection();
            okConn.setConnectTimeout(3000);
            okConn.setReadTimeout(3000);
            assertEquals(200, okConn.getResponseCode());
            assertEquals("no-store", okConn.getHeaderField("Cache-Control"));
            String body = readAscii(okConn.getInputStream());
            okConn.disconnect();
            assertEquals(VECTOR_PAYLOAD_B64U, body);
            assertTrue(server.isConsumed());

            // Second GET must fail (404 or connection refused because server closed immediately on read)
            boolean secondRejected = false;
            try {
                HttpURLConnection secondConn = (HttpURLConnection) new URL(validUrl).openConnection();
                secondConn.setConnectTimeout(1500);
                secondConn.setReadTimeout(1500);
                int code = secondConn.getResponseCode();
                secondConn.disconnect();
                secondRejected = (code == 404);
            } catch (IOException closedAfterFirstRead) {
                secondRejected = true;
            }
            assertTrue("Second LAN read must be rejected after delete-on-read", secondRejected);
        } finally {
            server.close();
        }
    }

    @Test
    public void filtersCellularAndTunnelInterfacesWhilePreferringWifiAndReusingUnconsumedTickets() {
        assertTrue(BlueOsCarImageTransfer.isDisallowedTunnelOrCellularInterface("rmnet_data0"));
        assertTrue(BlueOsCarImageTransfer.isDisallowedTunnelOrCellularInterface("tun0"));
        assertTrue(BlueOsCarImageTransfer.isDisallowedTunnelOrCellularInterface("clat4"));
        assertTrue(BlueOsCarImageTransfer.isDisallowedTunnelOrCellularInterface("ppp0"));
        assertTrue(BlueOsCarImageTransfer.isDisallowedTunnelOrCellularInterface("lo"));
        assertFalse(BlueOsCarImageTransfer.isDisallowedTunnelOrCellularInterface("wlan0"));
        assertTrue(BlueOsCarImageTransfer.isPreferredWifiInterface("wlan0"));
        assertTrue(BlueOsCarImageTransfer.isPreferredWifiInterface("ap0"));

        final int[] relayUploads = {0};
        BlueOsCarImageTransfer.Coordinator coordinator = new BlueOsCarImageTransfer.Coordinator(
                "https://feedback.otrong.com",
                new BlueOsCarImageTransfer.RelayUploader() {
                    @Override
                    public String upload(String baseUrl, String payloadB64Url) {
                        relayUploads[0]++;
                        return baseUrl + "/v1/ephemeral-car/0123456789abcdef0123456789abcdef?t=fedcba9876543210fedcba9876543210";
                    }
                });
        try {
            byte[] png = vectorPngBytes();
            BlueOsCarImageTransfer.PreparedTicket first = coordinator.prepareBlocking(VECTOR_HASH, png, 10_000L);
            assertNotNull(first);
            assertFalse(first.urls().isEmpty());
            assertEquals(1, relayUploads[0]);

            BlueOsCarImageTransfer.PreparedTicket reused = coordinator.prepareBlocking(VECTOR_HASH, png, 22_000L);
            assertEquals(first, reused);
            assertEquals(1, relayUploads[0]);

            BlueOsCarImageTransfer.PreparedTicket expired = coordinator.prepareBlocking(VECTOR_HASH, png, 35_000L);
            assertNotNull(expired);
            assertEquals(2, relayUploads[0]);
        } finally {
            coordinator.close();
        }
    }

    @Test
    public void negotiatesBlueOsCarFetchCapabilityAndPreserves20ByteCoexistenceInvariants() throws Exception {
        // Hard coexistence invariant: BlueOS dynamic MTU must remain disabled by default (20B GATT safety)
        assertFalse(BlueOsWatchLink.DEFAULT_DYNAMIC_MTU_ENABLED);

        BandMessage stdHello = BandMessage.decode(
                "{\"v\":1,\"id\":\"hello_std_1\",\"type\":\"hello\",\"bandApp\":\"1.1.5\",\"screen\":\"round\",\"carFetch\":true}"
                        .getBytes(StandardCharsets.UTF_8));
        assertNotNull(stdHello);
        assertFalse(stdHello.lite());
        assertTrue(stdHello.carFetch());
        assertEquals("round", stdHello.screenForm());

        // Lite hello must NEVER enable carFetch even if a malformed payload sets carFetch=true
        BandMessage liteHello = BandMessage.decode(
                "{\"v\":1,\"id\":\"hello_lite_1\",\"type\":\"hello\",\"bandApp\":\"1.1.5\",\"lite\":true,\"carFetch\":true}"
                        .getBytes(StandardCharsets.UTF_8));
        assertNotNull(liteHello);
        assertTrue(liteHello.lite());
        assertFalse(liteHello.carFetch());

        BandMessage fetchReq = BandMessage.decode(
                ("{\"v\":1,\"id\":\"cf_1_999\",\"type\":\"car_fetch\",\"hash\":\"" + VECTOR_HASH + "\"}")
                        .getBytes(StandardCharsets.UTF_8));
        assertNotNull(fetchReq);
        assertEquals("car_fetch", fetchReq.type());
        assertEquals(VECTOR_HASH, fetchReq.imageHash());

        List<String> dualUrls = Arrays.asList(
                "http://192.168.1.25:41234/c/0123456789abcdef0123456789abcdef",
                "https://feedback.otrong.com/v1/ephemeral-car/0123456789abcdef0123456789abcdef?t=fedcba9876543210fedcba9876543210");
        JSONObject reply = BandMessage.carFetchReply("cf_1_999", VECTOR_HASH, dualUrls, VECTOR_KEY_B64U, "");
        String encodedReply = reply.toString();
        assertEquals(0, BandMessage.excessBytes(encodedReply));
        assertTrue("car_fetch_reply must stay compact (<320B / <=20 BLE 20B slices)",
                encodedReply.getBytes(StandardCharsets.UTF_8).length < 320);

        // Session registry & persistent version tracker gating
        Map<String, String> backing = new HashMap<String, String>();
        WearVersionTracker.Store store = WearVersionTracker.mapStore(backing);
        WearSessionRegistry registry = new WearSessionRegistry();
        WearTransport.Session blueSession = new WearTransport.Session(ModuleRegistry.Wear.BLUEOS_BLE, "blue:01", 1L);

        WearVersionTracker.recordHello(store, ModuleRegistry.Wear.BLUEOS_BLE, "1.1.5", false, "round", true, 1000L);
        registry.recordHello(blueSession, "1.1.5", false, true, 1000L);
        assertTrue(registry.isBlueOsCarFetchSession(blueSession));
        assertTrue(WearVersionTracker.isBlueOsCarFetchSupported(store, WearDeviceMode.BLUEOS, true));

        // Switching to Lite on the same watch clears carFetch immediately
        WearVersionTracker.recordHello(store, ModuleRegistry.Wear.BLUEOS_BLE, "1.1.5", true, "round", false, 2000L);
        registry.recordHello(blueSession, "1.1.5", true, false, 2000L);
        assertFalse(registry.isBlueOsCarFetchSession(blueSession));
        assertFalse(WearVersionTracker.isBlueOsCarFetchSupported(store, WearDeviceMode.BLUEOS, true));

        // Re-handshaking Standard restores carFetch, and changing target MAC clears it
        WearVersionTracker.recordHello(store, ModuleRegistry.Wear.BLUEOS_BLE, "1.1.5", false, "square", true, 3000L);
        assertTrue(WearVersionTracker.isBlueOsCarFetchSupported(store, WearDeviceMode.BLUEOS, true));
        WearVersionTracker.clearBlueOsIfTargetChanged(store, "AA:BB:CC:DD:EE:01", "AA:BB:CC:DD:EE:02");
        assertFalse(WearVersionTracker.isBlueOsCarFetchSupported(store, WearDeviceMode.BLUEOS, true));

        // Wire state fields: Standard carFetch session preserves carImageHash/noCarImage while stripping chunks & icons
        JSONObject helloJson = BandMessage.helloReply("h1", "1.1.5");
        WearWireState.applyBlueOsHelloFields(helloJson, null, null, false, true);
        assertTrue(jsonArrayContains(helloJson.getJSONArray("features"), "car_fetch"));

        JSONObject liteHelloJson = BandMessage.helloReply("h2", "1.1.5");
        WearWireState.applyBlueOsHelloFields(liteHelloJson, null, null, true, true);
        assertFalse(jsonArrayContains(liteHelloJson.getJSONArray("features"), "car_fetch"));

        JSONObject stateForStandard = new JSONObject()
                .put("status", "ready")
                .put("carImageHash", VECTOR_HASH)
                .put("carImageChunks", 42)
                .put("carCropHash", "crop12345678")
                .put("carCropChunks", 18)
                .put("actionIcons", new JSONObject().put("lock", new JSONArray().put("h").put(2)));
        WearWireState.applyBlueOsStateFields(stateForStandard, null, new JSONObject().put("twoPage", false), true);
        assertEquals(VECTOR_HASH, stateForStandard.optString("carImageHash"));
        assertFalse(stateForStandard.has("carImageChunks"));
        assertFalse(stateForStandard.has("carCropHash"));
        assertFalse(stateForStandard.has("carCropChunks"));
        assertFalse(stateForStandard.has("actionIcons"));

        JSONObject stateForLiteOrLegacy = new JSONObject()
                .put("status", "ready")
                .put("carImageHash", VECTOR_HASH)
                .put("noCarImage", true);
        WearWireState.applyBlueOsStateFields(stateForLiteOrLegacy, null, new JSONObject().put("twoPage", false), false);
        assertNull(stateForLiteOrLegacy.opt("carImageHash"));
        assertFalse(stateForLiteOrLegacy.has("noCarImage"));
    }

    private static boolean jsonArrayContains(JSONArray arr, String expected) {
        for (int i = 0; i < arr.length(); i++) {
            if (expected.equals(arr.optString(i))) return true;
        }
        return false;
    }

    private static String readAscii(InputStream in) throws IOException {
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = stream.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.US_ASCII);
        }
    }
}
