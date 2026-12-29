package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.protocol.WatchFraming;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import java.util.zip.CRC32;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class PhoneWatchSelfUpdateRelayTest {
    private static final String SAMPLE_STABLE_SHA =
            "8e28e6ded532d1ffa951c1c329e86a00b4227e60196fefc4b4668e74ab80ad0a";
    private static final String SAMPLE_PREVIEW_SHA =
            "d332ad506b0e6c477621420d54b1432f20d4b69e212eb84999269298d1939c02";

    @Rule
    public final TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void helloWithWatchSelfUpdateDecodesCapabilitiesWhileLegacyHelloStaysCompatible() throws Exception {
        JSONObject modernHello = new JSONObject()
                .put("v", 1)
                .put("id", "watch_hello_01")
                .put("type", "hello")
                .put("bandApp", "1.1.2")
                .put("bandCode", 174)
                .put("minPhoneApp", "0.1.14")
                .put("platform", "android_watch")
                .put("selfUpdate", new JSONObject().put("v", 1).put("canInstall", true));
        BandMessage decoded = BandMessage.decode(modernHello.toString().getBytes(StandardCharsets.UTF_8));
        assertNotNull(decoded);
        assertEquals("1.1.2", decoded.bandApp());
        assertNotNull(decoded.watchSelfUpdate());
        assertEquals(174, decoded.watchSelfUpdate().bandCode());
        assertEquals("android_watch", decoded.watchSelfUpdate().platform());
        assertTrue(decoded.watchSelfUpdate().canInstall());

        Map<String, String> backing = new HashMap<String, String>();
        WearVersionTracker.Store store = WearVersionTracker.mapStore(backing);
        WearVersionTracker.recordHello(store, ModuleRegistry.Wear.SPP, decoded.bandApp(), false, 1000L);
        WearVersionTracker.recordWatchSelfUpdateHello(
                store,
                decoded.watchSelfUpdate().bandCode(),
                true,
                decoded.watchSelfUpdate().canInstall());
        assertEquals(174, WearVersionTracker.sppBandCode(store));
        assertTrue(WearVersionTracker.sppSupportsSelfUpdate(store));
        assertTrue(WearVersionTracker.sppCanInstallPackages(store));

        WearVersionTracker.Snapshot snap = WearVersionTracker.resolve(
                store, WearDeviceMode.AUTO, EnumSet.of(ModuleRegistry.Wear.SPP), false, true);
        assertTrue(WearVersionTracker.isAndroidWatchContext(WearDeviceMode.AUTO, snap));

        // Legacy watch APK without selfUpdate object clears self-update support cleanly
        JSONObject legacyHello = new JSONObject()
                .put("v", 1)
                .put("id", "watch_hello_02")
                .put("type", "hello")
                .put("bandApp", "1.1.0");
        BandMessage legacyDecoded = BandMessage.decode(legacyHello.toString().getBytes(StandardCharsets.UTF_8));
        assertNotNull(legacyDecoded);
        assertNull(legacyDecoded.watchSelfUpdate());
        WearVersionTracker.recordWatchSelfUpdateHello(store, 0, false, false);
        assertEquals(0, WearVersionTracker.sppBandCode(store));
        assertFalse(WearVersionTracker.sppSupportsSelfUpdate(store));
        assertFalse(WearVersionTracker.sppCanInstallPackages(store));
    }

    @Test
    public void watchUpdateRequestAndProgressDecodeWithoutOrWithMessageIdAndRejectInvalidPayloads() throws Exception {
        JSONObject reqNoId = new JSONObject()
                .put("v", 1)
                .put("type", "watch_update_request")
                .put("mode", "prepare_and_relay")
                .put("bandApp", "1.1.0")
                .put("bandCode", 173)
                .put("resumeOffset", 49152L)
                .put("targetVersionCode", 175L);
        BandMessage decodedReq = BandMessage.decode(reqNoId.toString().getBytes(StandardCharsets.UTF_8));
        assertNotNull(decodedReq);
        assertEquals("watch_update_request", decodedReq.type());
        assertNotNull(decodedReq.watchUpdateRequest());
        assertEquals("prepare_and_relay", decodedReq.watchUpdateRequest().mode());
        assertEquals("1.1.0", decodedReq.watchUpdateRequest().bandApp());
        assertEquals(173, decodedReq.watchUpdateRequest().bandCode());
        assertEquals(49152L, decodedReq.watchUpdateRequest().resumeOffset());
        assertEquals(175L, decodedReq.watchUpdateRequest().targetVersionCode());

        JSONObject prgNoId = new JSONObject()
                .put("v", 1)
                .put("type", "watch_update_progress")
                .put("state", "perm_missing_need_adb")
                .put("percent", 100)
                .put("bandCode", 173)
                .put("canInstall", false)
                .put("message", "当前手表系统隐藏了安装开关")
                .put("targetVersion", "1.1.2")
                .put("targetCode", 175L);
        BandMessage decodedPrg = BandMessage.decode(prgNoId.toString().getBytes(StandardCharsets.UTF_8));
        assertNotNull(decodedPrg);
        assertEquals("watch_update_progress", decodedPrg.type());
        assertNotNull(decodedPrg.watchUpdateProgress());
        assertEquals("perm_missing_need_adb", decodedPrg.watchUpdateProgress().state());
        assertEquals(100, decodedPrg.watchUpdateProgress().percent());
        assertFalse(decodedPrg.watchUpdateProgress().canInstall());
        assertEquals("1.1.2", decodedPrg.watchUpdateProgress().targetVersion());
        assertEquals(175L, decodedPrg.watchUpdateProgress().targetCode());

        // Reject invalid mode, negative offset, or malformed explicit id
        JSONObject badMode = new JSONObject(reqNoId.toString()).put("mode", "unknown_mode");
        assertNull(BandMessage.decode(badMode.toString().getBytes(StandardCharsets.UTF_8)));

        JSONObject badOffset = new JSONObject(reqNoId.toString()).put("resumeOffset", -1L);
        assertNull(BandMessage.decode(badOffset.toString().getBytes(StandardCharsets.UTF_8)));

        JSONObject badExplicitId = new JSONObject(reqNoId.toString()).put("id", "bad");
        assertNull(BandMessage.decode(badExplicitId.toString().getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void preparedOfferBelongsToTheRequestSessionAndPackage() throws Exception {
        WearTransport.Session peer = new WearTransport.Session(ModuleRegistry.Wear.SPP, "test", 1L);
        WearTransport.Session other = new WearTransport.Session(ModuleRegistry.Wear.SPP, "test", 2L);
        PhoneWatchSelfUpdateCoordinator.WatchApkOffer offer = new PhoneWatchSelfUpdateCoordinator.WatchApkOffer("wear-v1.1.2-rc.2",
                "1.1.2", 175L, "preview", "RC2", 1171169L, SAMPLE_PREVIEW_SHA,
                "https://car.otrong.com/wear-v1.1.2-rc.2/wrist-car-control-watch.apk", String.join("", Collections.nCopies(2000, "说明")));
        String id = "request-0123456789";
        JSONObject request = new JSONObject().put("v", 1).put("type", "watch_update_request")
                .put("mode", "prepare_wifi").put("targetSha", SAMPLE_PREVIEW_SHA)
                .put("targetVersionCode", 175L).put("requestId", id);
        BandMessage.WatchUpdateRequest decoded = BandMessage.decode(request.toString().getBytes(StandardCharsets.UTF_8)).watchUpdateRequest();
        assertTrue(decoded.wifiOnly());
        assertEquals(id, decoded.requestId());
        assertEquals(SAMPLE_PREVIEW_SHA, decoded.targetSha());
        PhoneWatchSelfUpdateCoordinator.Start start = new PhoneWatchSelfUpdateCoordinator.Start(peer, decoded.requestId(), "",
                decoded.targetVersionCode(), decoded.targetSha(), decoded.wifiOnly());
        assertTrue(start.matches(peer, offer));
        assertFalse(start.matches(other, offer));
        assertFalse(new PhoneWatchSelfUpdateCoordinator.Start(peer, id, "", 176L,
                SAMPLE_PREVIEW_SHA, true).matches(peer, offer));
        assertFalse(new PhoneWatchSelfUpdateCoordinator.Start(peer, id, "", 175L,
                String.join("", Collections.nCopies(64, "0")), true).matches(peer, offer));
        BandMessage.WatchUpdateProgress cancel = new BandMessage.WatchUpdateProgress("cancelled", 7, 173, true, "", "1.1.2", 175, id);
        assertTrue(start.accepts(peer, cancel));
        assertFalse(start.accepts(other, cancel));
        assertFalse(start.accepts(peer, new BandMessage.WatchUpdateProgress(
                "cancelled", 7, 173, true, "", "1.1.2", 175, "previous")));
        String frame = PhoneWatchSelfUpdateCoordinator.buildOfferJson(offer, true, true, start);
        assertTrue(frame.getBytes(StandardCharsets.UTF_8).length <= WatchFraming.MAX_FRAME_BYTES);
        assertEquals(id, new JSONObject(frame).getString("requestId"));
        assertTrue(new JSONObject(frame).getBoolean("autoStart"));
        JSONObject uncached = new JSONObject(PhoneWatchSelfUpdateCoordinator.buildOfferJson(offer, true, false, start));
        assertFalse(uncached.has("requestId"));
        assertFalse(uncached.getBoolean("autoStart"));
        request.put("requestId", "invalid!");
        assertNull(BandMessage.decode(request.toString().getBytes(StandardCharsets.UTF_8)));
        request.put("requestId", id).put("targetSha", "bad");
        assertNull(BandMessage.decode(request.toString().getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void watchUpdateOfferStaysStrictlyWithin2048ByteWatchFramingBudgetEvenWithHugeNotes() throws Exception {
        StringBuilder hugeNotes = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            hugeNotes.append("• 第 ").append(i).append(" 条穿戴端自更新说明：支持地库离线蓝牙 8KB 滑窗直传与断点续传。\n");
        }
        PhoneWatchSelfUpdateCoordinator.WatchApkOffer offer =
                new PhoneWatchSelfUpdateCoordinator.WatchApkOffer(
                        "wear-v1.1.2-rc.2",
                        "1.1.2",
                        175L,
                        "preview",
                        "RC2",
                        1171169L,
                        SAMPLE_PREVIEW_SHA,
                        "https://car.otrong.com/wear-v1.1.2-rc.2/wrist-car-control-watch.apk",
                        hugeNotes.toString());

        String jsonFrame = PhoneWatchSelfUpdateCoordinator.buildOfferJson(offer, true, true, true);
        byte[] utf8 = jsonFrame.getBytes(StandardCharsets.UTF_8);
        assertTrue("watch_update_offer must fit <= 2048 bytes, actual=" + utf8.length,
                utf8.length <= WatchFraming.MAX_FRAME_BYTES);

        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        WatchFraming.writeFrame(wire, jsonFrame);
        byte[] readBack = WatchFraming.readFrame(new ByteArrayInputStream(wire.toByteArray()));
        assertNotNull(readBack);
        JSONObject parsed = new JSONObject(new String(readBack, StandardCharsets.UTF_8));
        assertEquals("watch_update_offer", parsed.getString("type"));
        assertEquals("1.1.2", parsed.getString("version"));
        assertEquals(175L, parsed.getLong("versionCode"));
        assertEquals("preview", parsed.getString("channel"));
        assertEquals("RC2", parsed.getString("previewBadge"));
        assertTrue(parsed.getBoolean("previewChannel"));
        assertTrue(parsed.getBoolean("phoneCached"));
        assertTrue(parsed.getBoolean("autoStart"));
        assertEquals(SAMPLE_PREVIEW_SHA, parsed.getString("sha256"));
    }

    @Test
    public void parsesLiveStableAndPreviewManifestsAndCompares2dSemVerPlusVersionCode() throws Exception {
        String stableManifest = "{"
                + "\"releases\":["
                + "  {\"tag_name\":\"phone-v1.1.1\",\"draft\":false,\"prerelease\":false,\"assets\":[]},"
                + "  {\"tag_name\":\"wear-v1.1.0\",\"version_code\":173,\"draft\":false,\"prerelease\":false,"
                + "   \"body\":\"### 穿戴端正式版\\n- 优化圆表与方表控车体验\","
                + "   \"assets\":["
                + "     {\"name\":\"wrist-car-control.rpk\",\"state\":\"uploaded\",\"size\":320000,"
                + "      \"digest\":\"sha256:" + SAMPLE_STABLE_SHA + "\","
                + "      \"browser_download_url\":\"https://car.otrong.com/wear-v1.1.0/wrist-car-control.rpk\"},"
                + "     {\"name\":\"wrist-car-control-watch.apk\",\"state\":\"uploaded\",\"size\":1134025,"
                + "      \"digest\":\"sha256:" + SAMPLE_STABLE_SHA + "\","
                + "      \"browser_download_url\":\"https://car.otrong.com/wear-v1.1.0/wrist-car-control-watch.apk\"}"
                + "   ]}"
                + "]}";

        String previewManifest = "{"
                + "\"schema\":1,\"active\":true,"
                + "\"releases\":["
                + "  {\"tag_name\":\"wear-v1.1.2-rc.2\",\"target_version\":\"1.1.2\",\"version_code\":175,"
                + "   \"preview_seq\":2,\"preview_badge\":\"RC2\",\"draft\":false,\"prerelease\":true,"
                + "   \"body\":\"- 新增穿戴 APK 应用内自更新\","
                + "   \"assets\":["
                + "     {\"name\":\"wrist-car-control-watch.apk\",\"state\":\"uploaded\",\"size\":1171169,"
                + "      \"digest\":\"sha256:" + SAMPLE_PREVIEW_SHA + "\","
                + "      \"browser_download_url\":\"https://car.otrong.com/wear-v1.1.2-rc.2/wrist-car-control-watch.apk\"}"
                + "   ]}"
                + "]}";

        PhoneWatchSelfUpdateCoordinator.WatchApkOffer stable =
                PhoneWatchSelfUpdateCoordinator.parseWatchOfferFromManifest(stableManifest, false);
        assertNotNull(stable);
        assertEquals("1.1.0", stable.version);
        assertEquals(173L, stable.versionCode);
        assertEquals("stable", stable.channel);
        assertEquals(1134025L, stable.size);

        assertNull("Prerelease RC should be ignored when allowPreview=false",
                PhoneWatchSelfUpdateCoordinator.parseWatchOfferFromManifest(previewManifest, false));

        PhoneWatchSelfUpdateCoordinator.WatchApkOffer preview =
                PhoneWatchSelfUpdateCoordinator.parseWatchOfferFromManifest(previewManifest, true);
        assertNotNull(preview);
        assertEquals("1.1.2", preview.version);
        assertEquals(175L, preview.versionCode);
        assertEquals("preview", preview.channel);
        assertEquals("RC2", preview.previewBadge);

        String inactivePreview = "{\"schema\":1,\"active\":false,\"releases\":[]}";
        assertNull(PhoneWatchSelfUpdateCoordinator.parseWatchOfferFromManifest(inactivePreview, true));

        assertEquals(stable,
                PhoneWatchSelfUpdateCoordinator.selectEffectiveWatchOffer(stable, preview, false));
        assertEquals(preview,
                PhoneWatchSelfUpdateCoordinator.selectEffectiveWatchOffer(stable, preview, true));

        assertEquals(PhoneWatchSelfUpdateCoordinator.Comparison.UPDATE,
                PhoneWatchSelfUpdateCoordinator.compareWatchVersion("1.1.0", 173L, "1.1.2", 175L));
        assertEquals(PhoneWatchSelfUpdateCoordinator.Comparison.UPDATE,
                PhoneWatchSelfUpdateCoordinator.compareWatchVersion("1.1.2", 174L, "1.1.2", 175L));
        assertEquals(PhoneWatchSelfUpdateCoordinator.Comparison.CURRENT,
                PhoneWatchSelfUpdateCoordinator.compareWatchVersion("1.1.2", 175L, "1.1.2", 175L));
        assertEquals(PhoneWatchSelfUpdateCoordinator.Comparison.AHEAD_PREVIEW,
                PhoneWatchSelfUpdateCoordinator.compareWatchVersion("1.1.2", 175L, "1.1.0", 173L));
    }

    @Test
    public void silentPreCacheAndPhoneUiStateMatrixFollowApprovedProductPolicies() {
        assertTrue(PhoneWatchSelfUpdateCoordinator.shouldSilentPreCache(true, true, false, true, false));
        assertFalse("Must not silent-precache on metered cellular",
                PhoneWatchSelfUpdateCoordinator.shouldSilentPreCache(true, true, false, false, false));
        assertFalse("Must not silent-precache when already cached",
                PhoneWatchSelfUpdateCoordinator.shouldSilentPreCache(true, true, true, true, false));
        assertFalse("Must not silent-precache for non-watch wearables",
                PhoneWatchSelfUpdateCoordinator.shouldSilentPreCache(false, true, false, true, false));

        PhoneWatchSelfUpdateCoordinator.WatchApkOffer offer =
                new PhoneWatchSelfUpdateCoordinator.WatchApkOffer(
                        "wear-v1.1.2-rc.2", "1.1.2", 175L, "preview", "RC2",
                        1171169L, SAMPLE_PREVIEW_SHA,
                        "https://car.otrong.com/wear-v1.1.2-rc.2/wrist-car-control-watch.apk", "");

        PhoneWatchSelfUpdateCoordinator.PhoneUiState readyCached =
                PhoneWatchSelfUpdateCoordinator.buildPhoneUiState(
                        true, true, true, true, false,
                        PhoneWatchSelfUpdateCoordinator.RelayPhase.OFFERED, 0, offer, "");
        assertTrue(readyCached.shouldShowDirectWatchUpdateCta());
        assertFalse(readyCached.isBusy());
        assertTrue(readyCached.primaryButtonLabel.contains("一键升级手表至 v1.1.2 RC2"));
        assertTrue(readyCached.primaryButtonLabel.contains("蓝牙秒传就绪"));

        PhoneWatchSelfUpdateCoordinator.PhoneUiState transferring =
                PhoneWatchSelfUpdateCoordinator.buildPhoneUiState(
                        true, true, true, true, false,
                        PhoneWatchSelfUpdateCoordinator.RelayPhase.TRANSFERRING, 48, offer, "");
        assertTrue(transferring.shouldShowDirectWatchUpdateCta());
        assertTrue(transferring.isBusy());
        assertEquals("正在蓝牙升级手表 · 48%", transferring.primaryButtonLabel);

        PhoneWatchSelfUpdateCoordinator.PhoneUiState needAppops =
                PhoneWatchSelfUpdateCoordinator.buildPhoneUiState(
                        true, true, true, true, true,
                        PhoneWatchSelfUpdateCoordinator.RelayPhase.NEED_INSTALLER_APPOPS_ONCE, 100, offer, "");
        assertTrue(needAppops.shouldShowDirectWatchUpdateCta());
        assertTrue(needAppops.needsInstallerAppopsOnce);
        assertTrue(needAppops.primaryButtonLabel.contains("一键激活手表自更新权限"));
    }

    @Test
    public void bulkSppBinaryStreamTransfersMultiWindowApkResumesFromMidFileAndYieldsToCarControl() throws Exception {
        final byte[] expectedPayload = new byte[140 * 1024 + 123];
        new Random(20261229L).nextBytes(expectedPayload);
        String expectedSha = AppUpdater.sha256Hex(expectedPayload);

        File apkFile = tempFolder.newFile("watch-175.apk");
        try (FileOutputStream fos = new FileOutputStream(apkFile)) {
            fos.write(expectedPayload);
        }
        final WatchBulkSppRelay.CachedApk cachedApk = new WatchBulkSppRelay.CachedApk(
                "1.1.2", 175L, apkFile, expectedPayload.length, expectedSha);

        // 1. Full transfer (offset 0 -> 143,483) with carControlBusy toggled true on first window
        final AtomicBoolean busyFlag = new AtomicBoolean(true);
        final AtomicInteger yieldCount = new AtomicInteger(0);
        final List<Long> yieldDurations = Collections.synchronizedList(new ArrayList<Long>());

        byte[] fullReceived = runSimulatedBulkTransfer(
                cachedApk,
                175,
                0L,
                new byte[0],
                new BooleanSupplier() {
                    @Override
                    public boolean getAsBoolean() {
                        // Busy for the first 2 checks, then idle
                        return yieldCount.get() < 2 && busyFlag.get();
                    }
                },
                new LongConsumer() {
                    @Override
                    public void accept(long ms) {
                        yieldCount.incrementAndGet();
                        yieldDurations.add(Long.valueOf(ms));
                    }
                });
        assertEquals(expectedPayload.length, fullReceived.length);
        assertEquals(expectedSha, AppUpdater.sha256Hex(fullReceived));
        assertEquals(2, yieldCount.get());
        assertEquals(Arrays.asList(Long.valueOf(300L), Long.valueOf(300L)), yieldDurations);

        // 2. Resume transfer from mid-file offset (49,152 bytes = 6 chunks already written on watch)
        int resumeAt = 6 * WatchBulkSppRelay.CHUNK_BYTES;
        byte[] existingPrefix = Arrays.copyOf(expectedPayload, resumeAt);
        byte[] resumedResult = runSimulatedBulkTransfer(
                cachedApk, 175, resumeAt, existingPrefix, null, null);
        assertEquals(expectedPayload.length, resumedResult.length);
        assertEquals(expectedSha, AppUpdater.sha256Hex(resumedResult));

        // 3. Error codes: version mismatch and not cached
        assertEquals(WatchBulkSppRelay.ERR_VERSION_MISMATCH,
                runExpectedBulkErrorHandshake(cachedApk, 176, 0L));
        assertEquals(WatchBulkSppRelay.ERR_NOT_CACHED,
                runExpectedBulkErrorHandshake(null, 175, 0L));
        assertEquals(WatchBulkSppRelay.ERR_INVALID_OFFSET,
                runExpectedBulkErrorHandshake(cachedApk, 175, expectedPayload.length + 10L));
    }

    @Test
    public void relayWorkerOnlyReadsPublishedBusyFlag() throws Exception {
        Path src = Paths.get("src", "main", "java", "com", "otrong", "carcontrol", "phone");
        if (!Files.isDirectory(src)) src = Paths.get("android", "app").resolve(src);
        String app = new String(Files.readAllBytes(src.resolve("GarageApp.java")), StandardCharsets.UTF_8);
        int from = app.indexOf("boolean isCarControlBusy()");
        String callback = app.substring(from, app.indexOf("}", from));
        assertTrue(callback.contains("actions == null || actions.busyForRelay()"));
        assertFalse(callback.contains("controlPause("));
        String router = new String(Files.readAllBytes(src.resolve("ActionRouter.java")), StandardCharsets.UTF_8);
        assertTrue(router.contains("private volatile boolean busyForRelay"));
        assertTrue(router.contains("boolean busyForRelay() { return busyForRelay; }"));
        String[] lines = router.split("\n");
        int mutations = 0;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.contains("inFlight.add(") || line.contains("inFlight.remove(")
                    || line.startsWith("liPending = ") || line.startsWith("handledConfirmation = ")) {
                assertTrue("busy snapshot missing after " + line, lines[i + 1].contains("publishRelayBusy()"));
                mutations++;
            }
        }
        assertTrue(mutations > 0);
    }

    @Test
    public void testSourceRemainsStrictlyJava8Compatible() throws Exception {
        Path testFile = null;
        List<Path> candidates = Arrays.asList(
                Paths.get("src", "test", "java", "com", "otrong", "carcontrol", "phone",
                        "PhoneWatchSelfUpdateRelayTest.java"),
                Paths.get("android", "app", "src", "test", "java", "com", "otrong", "carcontrol", "phone",
                        "PhoneWatchSelfUpdateRelayTest.java"));
        for (Path c : candidates) {
            if (Files.isRegularFile(c)) {
                testFile = c;
                break;
            }
        }
        assertNotNull("Could not locate PhoneWatchSelfUpdateRelayTest.java", testFile);
        String src = new String(Files.readAllBytes(testFile), StandardCharsets.UTF_8);
        assertFalse(java.util.regex.Pattern.compile("(?<![A-Za-z0-9_])(?:List|Map|Set)\\.of\\(").matcher(src).find());
        assertFalse(java.util.regex.Pattern.compile("Files\\.readString\\(|Path\\.of\\(|\\.isBlank\\(").matcher(src).find());
    }

    private static byte[] runSimulatedBulkTransfer(final WatchBulkSppRelay.CachedApk cachedApk,
                                                   final int requestedVc,
                                                   final long resumeOffset,
                                                   final byte[] existingPrefix,
                                                   final BooleanSupplier carControlBusy,
                                                   final LongConsumer yieldSleeper) throws Exception {
        final PipedInputStream serverIn = new PipedInputStream(64 * 1024);
        final PipedOutputStream clientOut = new PipedOutputStream(serverIn);
        final PipedInputStream clientIn = new PipedInputStream(64 * 1024);
        final PipedOutputStream serverOut = new PipedOutputStream(clientIn);

        final AtomicReference<Throwable> serverFailure = new AtomicReference<Throwable>();
        Thread serverThread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    WatchBulkSppRelay.serveStream(
                            serverIn,
                            serverOut,
                            new WatchBulkSppRelay.CachedApkProvider() {
                                @Override
                                public WatchBulkSppRelay.CachedApk resolve(int vc) {
                                    return cachedApk;
                                }
                            },
                            carControlBusy,
                            null,
                            yieldSleeper);
                } catch (Throwable t) {
                    serverFailure.set(t);
                } finally {
                    try {
                        serverOut.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        }, "TestBulkServer");
        serverThread.start();

        DataOutputStream watchOut = new DataOutputStream(clientOut);
        DataInputStream watchIn = new DataInputStream(clientIn);

        watchOut.writeInt(WatchBulkSppRelay.MAGIC_HELLO);
        watchOut.writeInt(requestedVc);
        watchOut.writeLong(resumeOffset);
        watchOut.flush();

        int respMagic = watchIn.readInt();
        int totalBytes = watchIn.readInt();
        long acceptedOffset = watchIn.readLong();
        assertEquals(WatchBulkSppRelay.MAGIC_HELLO, respMagic);
        assertEquals(resumeOffset, acceptedOffset);

        ByteArrayOutputStream assembled = new ByteArrayOutputStream(totalBytes);
        if (existingPrefix != null && existingPrefix.length > 0) {
            assembled.write(existingPrefix);
        }

        byte[] chunkBuf = new byte[WatchBulkSppRelay.CHUNK_BYTES];
        long written = acceptedOffset;
        int framesSinceAck = 0;

        while (written < totalBytes) {
            int offset = watchIn.readInt();
            int len = watchIn.readUnsignedShort();
            int expectedCrc = watchIn.readInt();
            if (len == 0) break;
            watchIn.readFully(chunkBuf, 0, len);

            CRC32 crc = new CRC32();
            byte[] header = ByteBuffer.allocate(6).putInt(offset).putShort((short) len).array();
            crc.update(header, 0, header.length);
            crc.update(chunkBuf, 0, len);
            assertEquals("Chunk CRC32 must match watch protocol", expectedCrc, (int) crc.getValue());
            assertEquals("Chunk offset must be sequential", written, (long) offset);

            assembled.write(chunkBuf, 0, len);
            written += len;
            framesSinceAck++;
            if (framesSinceAck >= WatchBulkSppRelay.WINDOW_FRAMES || written == totalBytes) {
                watchOut.writeInt(WatchBulkSppRelay.MAGIC_ACK);
                watchOut.writeLong(written);
                watchOut.flush();
                framesSinceAck = 0;
            }
        }

        clientOut.close();
        clientIn.close();
        serverThread.join(5_000L);
        if (serverFailure.get() != null) {
            throw new AssertionError("Bulk SPP server threw exception", serverFailure.get());
        }
        return assembled.toByteArray();
    }

    private static int runExpectedBulkErrorHandshake(final WatchBulkSppRelay.CachedApk cachedApk,
                                                     int requestedVc,
                                                     long resumeOffset) throws Exception {
        final PipedInputStream serverIn = new PipedInputStream(4096);
        final PipedOutputStream clientOut = new PipedOutputStream(serverIn);
        final PipedInputStream clientIn = new PipedInputStream(4096);
        final PipedOutputStream serverOut = new PipedOutputStream(clientIn);

        Thread serverThread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    WatchBulkSppRelay.serveStream(
                            serverIn,
                            serverOut,
                            new WatchBulkSppRelay.CachedApkProvider() {
                                @Override
                                public WatchBulkSppRelay.CachedApk resolve(int vc) {
                                    return cachedApk;
                                }
                            },
                            null,
                            null,
                            null);
                } catch (IOException ignored) {
                } finally {
                    try {
                        serverOut.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        }, "TestBulkErrServer");
        serverThread.start();

        DataOutputStream watchOut = new DataOutputStream(clientOut);
        DataInputStream watchIn = new DataInputStream(clientIn);
        watchOut.writeInt(WatchBulkSppRelay.MAGIC_HELLO);
        watchOut.writeInt(requestedVc);
        watchOut.writeLong(resumeOffset);
        watchOut.flush();

        int magic = watchIn.readInt();
        int errCode = watchIn.readInt();
        long zero = watchIn.readLong();
        assertEquals(WatchBulkSppRelay.MAGIC_ERR, magic);
        assertEquals(0L, zero);

        clientOut.close();
        clientIn.close();
        serverThread.join(3_000L);
        return errCode;
    }
}
