package com.otrong.carcontrol.watch;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

public class WatchSelfUpdaterTest {
    private static final String SAMPLE_SHA =
            "d332ad506b0e6c477621420d54b1432f20d4b69e212eb84999269298d1939c02";

    @Test
    public void bulkSppBinaryFramingSupportsResumeOffsetWindowAcksAndDetectsCrcCorruption() throws Exception {
        ByteArrayOutputStream helloOut = new ByteArrayOutputStream();
        WatchBulkSppProtocol.writeHelloRequest(helloOut, 175, 16_384L);
        assertEquals(16, helloOut.size());
        WatchBulkSppProtocol.HelloRequest parsedReq = WatchBulkSppProtocol.readHelloRequest(
                new ByteArrayInputStream(helloOut.toByteArray()));
        assertEquals(175, parsedReq.targetVersionCode);
        assertEquals(16_384L, parsedReq.resumeOffset);

        ByteArrayOutputStream respOut = new ByteArrayOutputStream();
        WatchBulkSppProtocol.writeHelloReady(respOut, 1_171_169, 16_384L);
        WatchBulkSppProtocol.HelloResponse parsedResp = WatchBulkSppProtocol.readHelloResponse(
                new ByteArrayInputStream(respOut.toByteArray()));
        assertTrue(parsedResp.ok);
        assertEquals(1_171_169, parsedResp.totalBytesOrError);
        assertEquals(16_384L, parsedResp.acceptedOffset);

        byte[] payloadA = new byte[WatchBulkSppProtocol.CHUNK_BYTES];
        for (int i = 0; i < payloadA.length; i++) payloadA[i] = (byte) ((i * 31 + 7) & 0xFF);
        byte[] payloadB = "tail-bytes-for-watch-apk".getBytes(StandardCharsets.UTF_8);

        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        WatchBulkSppProtocol.writeChunkFrame(stream, 16_384, payloadA, 0, payloadA.length);
        WatchBulkSppProtocol.writeChunkFrame(stream, 16_384 + payloadA.length, payloadB, 0, payloadB.length);
        WatchBulkSppProtocol.writeChunkFrame(stream, 16_384 + payloadA.length + payloadB.length, payloadB, 0, 0);

        ByteArrayInputStream in = new ByteArrayInputStream(stream.toByteArray());
        byte[] readBuf = new byte[WatchBulkSppProtocol.CHUNK_BYTES];

        WatchBulkSppProtocol.ChunkFrame frame1 = WatchBulkSppProtocol.readChunkFrame(in, readBuf);
        assertFalse(frame1.eof);
        assertEquals(16_384, frame1.offset);
        assertEquals(payloadA.length, frame1.length);
        assertArrayEquals(payloadA, Arrays.copyOf(readBuf, frame1.length));

        WatchBulkSppProtocol.ChunkFrame frame2 = WatchBulkSppProtocol.readChunkFrame(in, readBuf);
        assertFalse(frame2.eof);
        assertEquals(16_384 + payloadA.length, frame2.offset);
        assertEquals(payloadB.length, frame2.length);
        assertArrayEquals(payloadB, Arrays.copyOf(readBuf, frame2.length));

        WatchBulkSppProtocol.ChunkFrame eof = WatchBulkSppProtocol.readChunkFrame(in, readBuf);
        assertTrue(eof.eof);

        // Corrupt 1 byte in a chunk payload and verify CrcMismatchException reports the exact failed offset
        byte[] corrupted = stream.toByteArray();
        corrupted[25] ^= 0x5A;
        WatchBulkSppProtocol.CrcMismatchException mismatch = assertThrows(
                WatchBulkSppProtocol.CrcMismatchException.class,
                () -> WatchBulkSppProtocol.readChunkFrame(new ByteArrayInputStream(corrupted), readBuf));
        assertEquals(16_384, mismatch.failedOffset);

        ByteArrayOutputStream ackOut = new ByteArrayOutputStream();
        WatchBulkSppProtocol.writeAck(ackOut, true, 49_152L);
        WatchBulkSppProtocol.AckFrame ack = WatchBulkSppProtocol.readAck(
                new ByteArrayInputStream(ackOut.toByteArray()));
        assertTrue(ack.ok);
        assertEquals(49_152L, ack.offset);
    }

    @Test
    public void comparesSemVerAndVersionCodeAcrossStablePreviewRcHotfixAndPromote() {
        // Normal upgrade
        assertEquals(WatchSelfUpdater.Comparison.UPDATE,
                WatchSelfUpdater.compareWithInstalled("1.1.0", 173L, "1.1.2", 175L));
        // Same versionName across RC1 -> RC2 hotfix
        assertEquals(WatchSelfUpdater.Comparison.UPDATE,
                WatchSelfUpdater.compareWithInstalled("1.1.2", 174L, "1.1.2", 175L));
        // Promoted to stable with identical versionCode -> no redundant download
        assertEquals(WatchSelfUpdater.Comparison.CURRENT,
                WatchSelfUpdater.compareWithInstalled("1.1.2", 175L, "1.1.2", 175L));
        // Switched back to stable while running higher preview build -> prevent downgrade crash
        assertEquals(WatchSelfUpdater.Comparison.AHEAD_PREVIEW,
                WatchSelfUpdater.compareWithInstalled("1.1.2", 175L, "1.1.0", 173L));
        assertEquals(WatchSelfUpdater.Comparison.AHEAD_PREVIEW,
                WatchSelfUpdater.compareWithInstalled("1.1.2", 175L, "1.1.2", 174L));
    }

    @Test
    public void parsesStableAndPreviewManifestsWhileEnforcingIsolationAndDomainWhitelist() throws Exception {
        String mixedManifest = "{\n"
                + "  \"schema\": 1,\n"
                + "  \"active\": true,\n"
                + "  \"releases\": [\n"
                + "    {\n"
                + "      \"tag_name\": \"vivo-v1.1.2\",\n"
                + "      \"prerelease\": true,\n"
                + "      \"assets\": [{\"name\": \"wrist-car-control-watch.apk\", \"size\": 1171169,\n"
                + "        \"digest\": \"sha256:" + SAMPLE_SHA + "\",\n"
                + "        \"browser_download_url\": \"https://car.otrong.com/vivo-v1.1.2/wrist-car-control-watch.apk\"}]\n"
                + "    },\n"
                + "    {\n"
                + "      \"tag_name\": \"wear-v1.1.0\",\n"
                + "      \"prerelease\": false,\n"
                + "      \"version_code\": 173,\n"
                + "      \"body\": \"稳定版穿戴优化\",\n"
                + "      \"assets\": [{\"name\": \"wrist-car-control-watch.apk\", \"size\": 1134025,\n"
                + "        \"state\": \"uploaded\",\n"
                + "        \"digest\": \"sha256:8e28e6ded532d1ffa951c1c329e86a00b4227e60196fefc4b4668e74ab80ad0a\",\n"
                + "        \"browser_download_url\": \"https://car.otrong.com/wear-v1.1.0/wrist-car-control-watch.apk\"}]\n"
                + "    },\n"
                + "    {\n"
                + "      \"tag_name\": \"wear-v1.1.2-rc.2\",\n"
                + "      \"target_version\": \"1.1.2\",\n"
                + "      \"version_code\": 175,\n"
                + "      \"preview_badge\": \"RC2\",\n"
                + "      \"prerelease\": true,\n"
                + "      \"assets\": [{\"name\": \"wrist-car-control-watch.apk\", \"size\": 1171169,\n"
                + "        \"state\": \"uploaded\",\n"
                + "        \"digest\": \"sha256:" + SAMPLE_SHA + "\",\n"
                + "        \"browser_download_url\": \"https://car.otrong.com/wear-v1.1.2-rc.2/wrist-car-control-watch.apk\"}]\n"
                + "    }\n"
                + "  ]\n"
                + "}";

        // Stable mode strictly ignores -rc.2 and vivo-v1.1.2
        WatchSelfUpdater.Offer stableOnly = WatchSelfUpdater.parseManifestWatchOffer(mixedManifest, false);
        assertNotNull(stableOnly);
        assertEquals("1.1.0", stableOnly.version);
        assertEquals(173L, stableOnly.versionCode);
        assertFalse(stableOnly.isPreview());

        // Preview mode picks wear-v1.1.2-rc.2 while still ignoring vivo-v*
        WatchSelfUpdater.Offer preview = WatchSelfUpdater.parseManifestWatchOffer(mixedManifest, true);
        assertNotNull(preview);
        assertEquals("1.1.2", preview.version);
        assertEquals(175L, preview.versionCode);
        assertEquals("RC2", preview.previewBadge);
        assertTrue(preview.isPreview());

        // Emergency withdraw (active: false) returns null
        String withdrawn = "{\"schema\":1,\"active\":false,\"releases\":[{\"tag_name\":\"wear-v1.1.2-rc.2\","
                + "\"prerelease\":true,\"assets\":[{\"name\":\"wrist-car-control-watch.apk\",\"size\":1171169,"
                + "\"digest\":\"sha256:" + SAMPLE_SHA + "\","
                + "\"browser_download_url\":\"https://car.otrong.com/wear-v1.1.2-rc.2/wrist-car-control-watch.apk\"}]}]}";
        assertNull(WatchSelfUpdater.parseManifestWatchOffer(withdrawn, true));

        // Untrusted domain is rejected
        JSONObject evilOffer = new JSONObject()
                .put("version", "1.1.9")
                .put("versionCode", 199)
                .put("size", 1171169)
                .put("sha256", SAMPLE_SHA)
                .put("url", "https://evil.example.com/wrist-car-control-watch.apk");
        assertNull(WatchSelfUpdater.parseOfferJson(evilOffer));

        // Dual-channel effective selection never lets preview lag behind a newer stable release
        WatchSelfUpdater.Offer newerStable = new WatchSelfUpdater.Offer(
                "1.1.3", 176L, "stable", "", 1180000L, SAMPLE_SHA,
                "https://car.otrong.com/wear-v1.1.3/wrist-car-control-watch.apk", "", false);
        assertEquals("1.1.3", WatchSelfUpdater.selectEffectiveOffer(newerStable, preview, true).version);
    }

    @Test
    public void selectsOptimalTransportRouteAndAvoidsSlowBluetoothProxy() {
        // Phone already cached APK + SPP online -> prefer zero-Wi-Fi-wake SPP bulk relay
        assertEquals(WatchSelfUpdater.TransportRoute.SPP_BULK,
                WatchSelfUpdater.chooseTransportRoute(true, true, true, false));
        assertEquals(WatchSelfUpdater.TransportRoute.SPP_BULK,
                WatchSelfUpdater.chooseTransportRoute(true, true, true, true));

        // Watch has active Wi-Fi/eSIM and phone hasn't cached yet -> direct fast-lane HTTPS
        assertEquals(WatchSelfUpdater.TransportRoute.DIRECT_HTTPS,
                WatchSelfUpdater.chooseTransportRoute(true, true, false, true));

        // Underground garage / watch Wi-Fi asleep + phone SPP online -> ask phone to fetch & relay
        assertEquals(WatchSelfUpdater.TransportRoute.REQUEST_PHONE_CACHE_AND_RELAY,
                WatchSelfUpdater.chooseTransportRoute(true, true, false, false));

        // Watch standalone (phone offline) -> wake watch saved Wi-Fi on demand
        assertEquals(WatchSelfUpdater.TransportRoute.WAKE_WIFI_HTTPS,
                WatchSelfUpdater.chooseTransportRoute(false, false, false, false));
    }

    @Test
    public void verifiesSigningLineageCachePurgeAndHelloHandshakeContract() throws Exception {
        Set<String> selfCerts = new HashSet<>(Arrays.asList("cert_old_v2", "cert_new_v31"));
        Set<String> rotatedArchive = Collections.singleton("cert_new_v31");
        Set<String> attackerArchive = Collections.singleton("cert_attacker");
        assertTrue(WatchSelfInstaller.areSigningDigestsCompatible(selfCerts, rotatedArchive));
        assertFalse(WatchSelfInstaller.areSigningDigestsCompatible(selfCerts, attackerArchive));
        assertFalse(WatchSelfInstaller.areSigningDigestsCompatible(selfCerts, Collections.<String>emptySet()));

        long now = 1_767_000_000_000L;
        // Installed code 175 purges <= 175 staged files immediately, keeps fresh 176 .part, purges >48h stale 176
        assertTrue(WatchSelfInstaller.shouldPurgeCachedUpdateFile("watch-175-d332ad506b0e.apk", now - 1000L, now, 175L));
        assertFalse(WatchSelfInstaller.shouldPurgeCachedUpdateFile("watch-176-d332ad506b0e.apk.part", now - 60_000L, now, 175L));
        assertTrue(WatchSelfInstaller.shouldPurgeCachedUpdateFile("watch-176-d332ad506b0e.apk.part", now - 50L * 3600_000L, now, 175L));

        JSONObject hello = WatchProtocol.buildHelloRequest("h_1", "1.1.2", 175, true);
        assertEquals("hello", hello.getString("type"));
        assertEquals("1.1.2", hello.getString("bandApp"));
        assertEquals(175, hello.getInt("bandCode"));
        assertEquals("android_watch", hello.getString("platform"));
        assertTrue(hello.getJSONObject("selfUpdate").getBoolean("canInstall"));
        assertTrue(hello.toString().getBytes(StandardCharsets.UTF_8).length < 512);

        JSONObject offerMsg = new JSONObject()
                .put("v", 1)
                .put("type", "watch_update_offer")
                .put("version", "1.1.3");
        assertTrue(WatchProtocol.isWatchUpdateOffer(offerMsg));
    }

    @Test
    public void manifestAndProguardRetainSelfUpdatePermissionsAndReceiver() throws Exception {
        String manifest = readRepoFile("src/main/AndroidManifest.xml");
        assertTrue(manifest.contains("android.permission.INTERNET"));
        assertTrue(manifest.contains("android.permission.ACCESS_NETWORK_STATE"));
        assertTrue(manifest.contains("android.permission.CHANGE_WIFI_STATE"));
        assertTrue(manifest.contains("android.permission.WAKE_LOCK"));
        assertTrue(manifest.contains("android.permission.REQUEST_INSTALL_PACKAGES"));
        assertTrue(manifest.contains("android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION"));
        assertTrue(manifest.contains("android:name=\".WatchUpdateReceiver\""));
        assertTrue(manifest.contains("android.intent.action.MY_PACKAGE_REPLACED"));

        String proguard = readRepoFile("proguard-rules.pro");
        assertTrue(proguard.contains("com.otrong.carcontrol.watch.WatchUpdateReceiver"));
    }

    private static String readRepoFile(String relativeToWatchModule) throws Exception {
        File direct = new File(relativeToWatchModule);
        if (!direct.isFile()) {
            direct = new File("android/watch", relativeToWatchModule);
        }
        if (!direct.isFile()) {
            direct = new File("../watch", relativeToWatchModule);
        }
        assertTrue("Missing file: " + relativeToWatchModule, direct.isFile());
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        try (FileInputStream fis = new FileInputStream(direct)) {
            int n;
            while ((n = fis.read(buf)) != -1) bos.write(buf, 0, n);
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
}
