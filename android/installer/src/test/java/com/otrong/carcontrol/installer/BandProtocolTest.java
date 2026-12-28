package com.otrong.carcontrol.installer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class BandProtocolTest {
    private static final byte[] TEST_KEY = hex("00112233445566778899aabbccddeeff");
    private static final String VELA_PACKAGE = "com.otrong.carcontrol.phone";

    @Test
    public void framesAndCryptoMatchReferenceVectors() throws Exception {
        assertEquals(0xbb3d, BandWire.crc16("123456789".getBytes(StandardCharsets.US_ASCII)));
        assertArrayEquals(hex("0801101a1a15f201120a1000000000000000000000000000000000"),
                BandMessages.phoneNonce(new byte[16]));
        assertArrayEquals(hex("0a1000000000000000000000000000000000"), BandMessages.bytes(1, new byte[16]));
        assertArrayEquals(hex("080015000008421a03504f4320e0012a02434e"), BandMessages.deviceInfo(34, "POC", "CN"));
        byte[] key = hex("2b7e151628aed2a6abf7158809cf4f3c");
        byte[] plain = hex("6bc1bee22e409f96e93d7e117393172a");
        assertArrayEquals(hex("eed3267521be8d33e40d8b9a42022d3cb1f7d769"),
                BandProtocol.encryptDeviceInfo(key, hex("deadbeef0000000007000000"), plain));
        assertArrayEquals(plain,
                BandProtocol.decryptCcm(key, hex("deadbeef0000000007000000"),
                        hex("eed3267521be8d33e40d8b9a42022d3cb1f7d769")));
        assertArrayEquals(hex("14f42f3141958835925097f1ac005c504d271f9022197c014f5a8dee8f83adaf"),
                BandProtocol.crypt(key, BandMessages.join(plain, plain)));
    }

    @Test
    public void readerSkipsLegacyGreetingAndBadChecksum() throws Exception {
        byte[] corrupt = BandWire.encode(BandWire.DATA, 4, new byte[]{1, 2});
        corrupt[corrupt.length - 1] ^= 1;
        byte[] stream = BandMessages.join(hex("badcfe00a500"), corrupt,
                BandWire.encode(BandWire.DATA, 5, new byte[]{3, 4}));
        BandWire.Frame frame = BandWire.decode(new DataInputStream(new ByteArrayInputStream(stream)));
        assertEquals(5, frame.sequence());
        assertArrayEquals(new byte[]{3, 4}, frame.payload());
    }

    @Test
    public void v1FramesEncodeAndDecodeSppPacketWithResync() throws Exception {
        byte[] badEpilogue = BandWire.encodeV1(BandWire.V1_CHANNEL_COMMAND, 2, BandWire.V1_PLAIN, new byte[]{9, 8});
        badEpilogue[badEpilogue.length - 1] = (byte) 0xee;
        byte[] valid = BandWire.encodeV1(BandWire.V1_CHANNEL_MASS, 7, BandWire.V1_ENCRYPTED, new byte[]{1, 2, 3, 4});
        byte[] stream = BandMessages.join(hex("00badc00"), badEpilogue, valid);
        BandWire.Frame frame = BandWire.decodeV1(new DataInputStream(new ByteArrayInputStream(stream)));
        assertEquals(BandWire.V1_PACKET, frame.type());
        assertEquals(BandWire.V1_CHANNEL_MASS, frame.channel());
        assertEquals(7, frame.sequence());
        assertEquals(BandWire.V1_ENCRYPTED, frame.dataType());
        assertArrayEquals(new byte[]{1, 2, 3, 4}, frame.payload());
    }

    @Test(timeout = 10000)
    public void installsWithBandReceiptDuringLastTransferWindow() throws Exception {
        assertEquals(BandProtocol.Result.CONFIRMED, exchange(true, false));
    }

    @Test(timeout = 10000)
    public void sendsAndReadsBackTheSelectedRpkPackageName() throws Exception {
        BandProtocol.InstallRejected result = assertThrows(BandProtocol.InstallRejected.class,
                () -> exchange(2, false, false, IdleProbe.NONE, "com.example.custom"));
        assertTrue(result.getMessage().contains("代码 2"));
        assertTrue(result.getMessage().contains("版本号为 49"));
    }

    @Test(timeout = 10000)
    public void reportsOnlyTransmissionWhenBandClosesWithoutReceipt() throws Exception {
        assertEquals(BandProtocol.Result.SENT, exchange(false, false));
    }

    @Test(timeout = 10000)
    public void usesNegotiatedWindowAndResendsOnlyTheRejectedSuffix() throws Exception {
        assertEquals(BandProtocol.Result.CONFIRMED, exchange(true, true));
    }

    @Test
    public void usesInstallPrepareSliceWhenMassReplyOmitsIt() {
        assertEquals(96, BandProtocol.transferSlice(96, 1024));
        assertEquals(1024, BandProtocol.transferSlice(0, 1024));
        assertEquals(4096, BandProtocol.transferSlice(0, 0));
        assertEquals(2048, BandProtocol.transferSlice(0, 0, true));
        assertEquals(1024, BandProtocol.transferSlice(0, 1024, true));
    }

    @Test(timeout = 10000)
    public void matchesTrueAuthKeyFromMultipleCandidatesInSingleSppV1HandshakeAndInstalls() throws Exception {
        byte[] wrong1 = hex("11111111222222223333333344444444");
        byte[] wrong2 = hex("aaaaaaaabbbbbbbbccccccccdddddddd");
        byte[] rpkFixture = new byte[2048];
        new Random(21).nextBytes(rpkFixture);
        ExecutorService band = Executors.newSingleThreadExecutor();
        try (PipedInputStream phoneIn = new PipedInputStream(16384);
             PipedOutputStream bandOut = new PipedOutputStream(phoneIn);
             PipedInputStream bandIn = new PipedInputStream(16384);
             PipedOutputStream phoneOut = new PipedOutputStream(bandIn);
             BandWire wire = new BandWire(phoneIn, phoneOut, BandWire.Mode.V1, BandDiagnostics.Trace.OFF);
             BandProtocol protocol = new BandProtocol(wire, BandWire.Mode.V1, false, BandDiagnostics.Trace.OFF)) {
            Future<?> hardware = band.submit(() -> {
                try (PipedOutputStream output = bandOut) {
                    emulateV1Band(new DataInputStream(bandIn), output, rpkFixture, false);
                }
                return null;
            });
            int matched = protocol.authenticate(List.of(wrong1, wrong2, TEST_KEY), 35, "Xiaomi 15");
            assertEquals(2, matched);
            assertTrue(protocol.keepSessionAlive());
            BandProtocol.Result result = protocol.install(rpkFixture, VELA_PACKAGE, (stage, percent) -> {});
            hardware.get(3, TimeUnit.SECONDS);
            assertEquals(BandProtocol.Result.CONFIRMED, result);
        } finally {
            band.shutdownNow();
        }
    }

    @Test(timeout = 10000)
    public void advisesReinstallingMiFitnessWhenAllMultipleCandidateKeysMismatchChallenge() throws Exception {
        byte[] wrong1 = hex("11111111222222223333333344444444");
        byte[] wrong2 = hex("aaaaaaaabbbbbbbbccccccccdddddddd");
        ExecutorService band = Executors.newSingleThreadExecutor();
        try (PipedInputStream phoneIn = new PipedInputStream(16384);
             PipedOutputStream bandOut = new PipedOutputStream(phoneIn);
             PipedInputStream bandIn = new PipedInputStream(16384);
             PipedOutputStream phoneOut = new PipedOutputStream(bandIn);
             BandWire wire = new BandWire(phoneIn, phoneOut, BandWire.Mode.V1, BandDiagnostics.Trace.OFF);
             BandProtocol protocol = new BandProtocol(wire, BandWire.Mode.V1, false, BandDiagnostics.Trace.OFF)) {
            Future<?> hardware = band.submit(() -> {
                try (PipedOutputStream output = bandOut) {
                    DataInputStream in = new DataInputStream(bandIn);
                    BandWire.Frame nonceFrame = BandWire.decodeV1(in);
                    byte[] phoneNonce = Arrays.copyOfRange(nonceFrame.payload(),
                            nonceFrame.payload().length - 16, nonceFrame.payload().length);
                    byte[] watchNonce = hex("11223344556677889900aabbccddeeff");
                    byte[] material = BandProtocol.sessionMaterial(TEST_KEY, phoneNonce, watchNonce);
                    byte[] toPhoneKey = Arrays.copyOfRange(material, 0, 16);
                    Mac hmac = Mac.getInstance("HmacSHA256");
                    hmac.init(new SecretKeySpec(toPhoneKey, "HmacSHA256"));
                    byte[] proof = hmac.doFinal(BandMessages.join(watchNonce, phoneNonce));
                    replyV1(output, 1, BandMessages.join(hex("0801101a"), BandMessages.bytes(3, BandMessages.bytes(31,
                            BandMessages.join(BandMessages.bytes(1, watchNonce), BandMessages.bytes(2, proof))))), null, null);
                }
                return null;
            });
            InstallFailure error = assertThrows(InstallFailure.class,
                    () -> protocol.authenticate(List.of(wrong1, wrong2), 35, "Xiaomi 15"));
            hardware.get(3, TimeUnit.SECONDS);
            assertTrue(error.getMessage().contains("2 把 AuthKey 均与当前设备不匹配"));
            assertTrue(error.getMessage().contains("卸载并重新安装「小米运动健康」"));
        } finally {
            band.shutdownNow();
        }
    }

    @Test(timeout = 10000)
    public void installsOverXiaomiSppV1WithAesCcmAndOmittedInstallResultField() throws Exception {
        byte[] rpkFixture = new byte[4500];
        new Random(8).nextBytes(rpkFixture);
        ExecutorService band = Executors.newSingleThreadExecutor();
        try (PipedInputStream phoneIn = new PipedInputStream(16384);
             PipedOutputStream bandOut = new PipedOutputStream(phoneIn);
             PipedInputStream bandIn = new PipedInputStream(16384);
             PipedOutputStream phoneOut = new PipedOutputStream(bandIn);
             BandWire wire = new BandWire(phoneIn, phoneOut, BandWire.Mode.V1, BandDiagnostics.Trace.OFF);
             BandProtocol protocol = new BandProtocol(wire, BandWire.Mode.V1, false, BandDiagnostics.Trace.OFF)) {
            Future<?> hardware = band.submit(() -> {
                try (PipedOutputStream output = bandOut) {
                    emulateV1Band(new DataInputStream(bandIn), output, rpkFixture, false);
                }
                return null;
            });
            protocol.authenticate(TEST_KEY, 35, "Xiaomi 14");
            assertEquals(BandWire.Mode.V1, protocol.activeMode());
            assertTrue(protocol.keepSessionAlive());
            BandProtocol.Result result = protocol.install(rpkFixture, VELA_PACKAGE, (stage, percent) -> {});
            hardware.get(3, TimeUnit.SECONDS);
            assertEquals(BandProtocol.Result.CONFIRMED, result);
        } finally {
            band.shutdownNow();
        }
    }

    @Test(timeout = 15000)
    public void fallsBackFromVelaV2TimeoutToXiaomiSppV1Automatically() throws Exception {
        byte[] rpkFixture = new byte[2200];
        new Random(11).nextBytes(rpkFixture);
        ExecutorService band = Executors.newSingleThreadExecutor();
        try (PipedInputStream phoneIn = new PipedInputStream(16384);
             PipedOutputStream bandOut = new PipedOutputStream(phoneIn);
             PipedInputStream bandIn = new PipedInputStream(16384);
             PipedOutputStream phoneOut = new PipedOutputStream(bandIn);
             BandWire wire = new BandWire(phoneIn, phoneOut, BandWire.Mode.V2, BandDiagnostics.Trace.OFF);
             BandProtocol protocol = new BandProtocol(wire, BandWire.Mode.V2, true, BandDiagnostics.Trace.OFF)) {
            Future<?> hardware = band.submit(() -> {
                try (PipedOutputStream output = bandOut) {
                    emulateV1Band(new DataInputStream(bandIn), output, rpkFixture, true);
                }
                return null;
            });
            protocol.authenticate(TEST_KEY, 35, "Xiaomi 14");
            assertEquals(BandWire.Mode.V1, protocol.activeMode());
            BandProtocol.Result result = protocol.install(rpkFixture, VELA_PACKAGE, (stage, percent) -> {});
            hardware.get(3, TimeUnit.SECONDS);
            assertEquals(BandProtocol.Result.CONFIRMED, result);
        } finally {
            band.shutdownNow();
        }
    }

    @Test
    public void distinguishesExplicitAuthenticationFromEmptyOrRejectedReplies() throws Exception {
        assertEquals(BandMessages.AuthStatus.APPROVED, BandMessages.authConfirmation(authConfirmation(1)).status());
        assertEquals(BandMessages.AuthStatus.REJECTED, BandMessages.authConfirmation(authConfirmation(0)).status());
        assertEquals(BandMessages.AuthStatus.UNSPECIFIED, BandMessages.authConfirmation(hex("0801101b1a00")).status());
        assertEquals(BandMessages.AuthStatus.APPROVED, BandMessages.authConfirmation(hex("080110051a024001")).status());
        assertEquals(BandMessages.AuthStatus.ERROR, BandMessages.authConfirmation(hex("0801101b1a02180a")).status());
        assertEquals(10, BandMessages.authError(hex("0801101a1a02180a"), BandMessages.AUTH_VERIFY));
        assertNull(BandMessages.authConfirmation(hex("08021002")));
    }

    @Test(timeout = 10000)
    public void verifiesAnUnspecifiedAuthReplyWithAnAuthenticatedRead() throws Exception {
        assertEquals(BandProtocol.Result.CONFIRMED, exchange(true, false, true));
    }

    @Test(timeout = 10000)
    public void installsOnTheSameSessionAfterAnIdleProbe() throws Exception {
        assertEquals(BandProtocol.Result.CONFIRMED, exchange(0, false, false, IdleProbe.REPLY));
    }

    @Test(timeout = 10000)
    public void installsWhenTheIdleProbeTimesOutButTheLinkStaysOpen() throws Exception {
        assertEquals(BandProtocol.Result.CONFIRMED, exchange(0, false, false, IdleProbe.NO_REPLY));
    }

    @Test
    public void prepareAppUsesHighVersionMarkerOnBothSppV1AndV2ToAllowOverwriteUpgrades() {
        assertArrayEquals(BandMessages.prepareApp(VELA_PACKAGE, 4096, false),
                BandMessages.prepareApp(VELA_PACKAGE, 4096, true));
        assertEquals(114514, BandMessages.effectiveInstallVersionMarker(147));
        assertEquals(200000, BandMessages.effectiveInstallVersionMarker(200000));
    }

    @Test(timeout = 10000)
    public void surfacesStructuredLowStorageGuidanceWhenMassPrepareReturnsCode3() throws Exception {
        byte[] rpkFixture = new byte[573 * 1024];
        new Random(31).nextBytes(rpkFixture);
        ExecutorService band = Executors.newSingleThreadExecutor();
        try (PipedInputStream phoneIn = new PipedInputStream(16384);
             PipedOutputStream bandOut = new PipedOutputStream(phoneIn);
             PipedInputStream bandIn = new PipedInputStream(16384);
             PipedOutputStream phoneOut = new PipedOutputStream(bandIn);
             BandWire wire = new BandWire(phoneIn, phoneOut, BandWire.Mode.V1, BandDiagnostics.Trace.OFF);
             BandProtocol protocol = new BandProtocol(wire, BandWire.Mode.V1, false, BandDiagnostics.Trace.OFF)) {
            Future<?> hardware = band.submit(() -> {
                try (PipedOutputStream output = bandOut) {
                    DataInputStream in = new DataInputStream(bandIn);
                    HandshakeKeys keys = completeV1AuthHandshake(in, output);
                    assertArrayEquals(BandMessages.prepareApp(VELA_PACKAGE, rpkFixture.length, true),
                            decryptedV1Command(BandWire.decodeV1(in), keys.toBandKey(), keys.toBandNonce(), (short) 2));
                    replyV1(output, 5, hex("08141001b201041a020800"), keys.toPhoneKey(), keys.toPhoneNonce());

                    byte[] contentId = MessageDigest.getInstance("MD5").digest(rpkFixture);
                    assertArrayEquals(BandMessages.prepareTransfer(contentId, rpkFixture.length),
                            decryptedV1Command(BandWire.decodeV1(in), keys.toBandKey(), keys.toBandNonce(), (short) 3));
                    // Mass.PrepareResponse field 2 (prepare_status) = 3 (LOW_STORAGE)
                    replyV1(output, 6, hex("08161000c2010412021003"), keys.toPhoneKey(), keys.toPhoneNonce());
                }
                return null;
            });
            protocol.authenticate(TEST_KEY, 35, "Xiaomi 14");
            BandProtocol.InstallRejected rejected = assertThrows(BandProtocol.InstallRejected.class,
                    () -> protocol.install(rpkFixture, VELA_PACKAGE, 147, (stage, percent) -> {}));
            hardware.get(3, TimeUnit.SECONDS);
            assertEquals(BandProtocol.RejectStage.MASS_PREPARE, rejected.rejectStage());
            assertEquals(BandMessages.PREPARE_LOW_STORAGE, rejected.deviceCode());
            assertTrue(rejected.isPrepareRejection());
            assertTrue(rejected.isLowStorage());
            assertFalse(protocol.transferCompleted());
            assertTrue(rejected.getMessage().contains("手环拒绝接收安装包（设备代码 3：穿戴设备存储空间不足）"));
            assertTrue(rejected.getMessage().contains("Lite 轻量包"));
        } finally {
            band.shutdownNow();
        }
    }

    @Test(timeout = 10000)
    public void readsBackQuickAppCountOnCode3AndExplainsLiteSlotFullWithoutRedundantLitePrompt() throws Exception {
        byte[] liteRpk = new byte[155 * 1024];
        new Random(55).nextBytes(liteRpk);
        ExecutorService band = Executors.newSingleThreadExecutor();
        try (PipedInputStream phoneIn = new PipedInputStream(16384);
             PipedOutputStream bandOut = new PipedOutputStream(phoneIn);
             PipedInputStream bandIn = new PipedInputStream(16384);
             PipedOutputStream phoneOut = new PipedOutputStream(bandIn);
             BandWire wire = new BandWire(phoneIn, phoneOut);
             BandProtocol protocol = new BandProtocol(wire)) {
            Future<?> hardware = band.submit(() -> {
                try (PipedOutputStream output = bandOut) {
                    DataInputStream in = new DataInputStream(bandIn);
                    byte[] greeting = new byte[11];
                    in.readFully(greeting);
                    BandWire.Frame start = BandWire.decode(in);
                    assertEquals(BandWire.SESSION, start.type());
                    output.write(BandWire.encode(BandWire.SESSION, 0, new byte[]{2}));

                    BandWire.Frame nonceFrame = nextData(in);
                    byte[] phoneNonce = Arrays.copyOfRange(nonceFrame.payload(),
                            nonceFrame.payload().length - 16, nonceFrame.payload().length);
                    byte[] watchNonce = hex("ffeeddccbbaa99887766554433221100");
                    byte[] material = BandProtocol.sessionMaterial(TEST_KEY, phoneNonce, watchNonce);
                    byte[] toPhone = Arrays.copyOfRange(material, 0, 16);
                    byte[] toBand = Arrays.copyOfRange(material, 16, 32);
                    Mac hmac = Mac.getInstance("HmacSHA256");
                    hmac.init(new SecretKeySpec(toPhone, "HmacSHA256"));
                    byte[] proof = hmac.doFinal(BandMessages.join(watchNonce, phoneNonce));
                    reply(output, 1, BandMessages.join(hex("0801101a"), BandMessages.bytes(3, BandMessages.bytes(31,
                            BandMessages.join(BandMessages.bytes(1, watchNonce), BandMessages.bytes(2, proof))))), null);

                    nextData(in);
                    reply(output, 2, authConfirmation(1), null);
                    assertArrayEquals(BandMessages.requestDeviceInfo(), decrypted(nextData(in), toBand));
                    byte[] info = BandMessages.join(BandMessages.bytes(2, new byte[]{'5'}), BandMessages.bytes(4, new byte[]{'E'}));
                    reply(output, 3, BandMessages.join(hex("08021002"), BandMessages.bytes(4, BandMessages.bytes(3, info))), toPhone);
                    BandWire.decode(in); // ACK 3

                    // Watch rejects 155 KB Lite RPK at APP_PREPARE with PrepareStatus = 3 (LOW_STORAGE)
                    assertArrayEquals(BandMessages.prepareAppWithVersion(VELA_PACKAGE, liteRpk.length, 114514),
                            decrypted(nextData(in), toBand));
                    reply(output, 4, hex("08141001b201041a020803"), toPhone);
                    BandWire.decode(in); // ACK 4

                    // Installer immediately probes INSTALLED_APPS and watch reports 19 preinstalled quick apps
                    assertArrayEquals(BandMessages.requestInstalledApps(), decrypted(nextData(in), toBand));
                    ByteArrayOutputStream appItems = new ByteArrayOutputStream();
                    for (int i = 0; i < 19; i++) {
                        byte[] item = BandMessages.join(
                                BandMessages.bytes(1, ("com.vela.preload.game" + i).getBytes(StandardCharsets.UTF_8)),
                                BandMessages.number(3, 1));
                        appItems.write(BandMessages.bytes(1, item));
                    }
                    reply(output, 5, BandMessages.join(hex("08141000"),
                            BandMessages.bytes(22, BandMessages.bytes(1, appItems.toByteArray()))), toPhone);
                    BandWire.decode(in); // ACK 5
                }
                return null;
            });

            protocol.authenticate(TEST_KEY, 35, "Xiaomi 15");
            BandProtocol.InstallRejected rejected = assertThrows(BandProtocol.InstallRejected.class,
                    () -> protocol.install(liteRpk, VELA_PACKAGE, 148, (stage, percent) -> {}));
            hardware.get(3, TimeUnit.SECONDS);

            assertEquals(BandProtocol.RejectStage.APP_PREPARE, rejected.rejectStage());
            assertTrue(rejected.isLowStorage());
            assertEquals(19, rejected.installedQuickAppCount());
            assertTrue(rejected.getMessage().contains("当前已是约 155 KB 的 Lite 轻量包"));
            assertTrue(rejected.getMessage().contains("检测到设备当前已占用 19 个快应用名额"));
            assertTrue(rejected.getMessage().contains("REDMI Watch 5 / 5 eSIM"));
            assertTrue(rejected.getMessage().contains("仅删表盘无效"));
            assertFalse(rejected.getMessage().contains("改用 Lite 轻量包重试"));
        } finally {
            band.shutdownNow();
        }
    }

    @Test(timeout = 10000)
    public void autoRetriesAppPrepareWithBumpedVersionWhenDeviceReportsDowngradeCode5() throws Exception {
        byte[] rpkFixture = new byte[1024];
        new Random(42).nextBytes(rpkFixture);
        ExecutorService band = Executors.newSingleThreadExecutor();
        try (PipedInputStream phoneIn = new PipedInputStream(16384);
             PipedOutputStream bandOut = new PipedOutputStream(phoneIn);
             PipedInputStream bandIn = new PipedInputStream(16384);
             PipedOutputStream phoneOut = new PipedOutputStream(bandIn);
             BandWire wire = new BandWire(phoneIn, phoneOut, BandWire.Mode.V1, BandDiagnostics.Trace.OFF);
             BandProtocol protocol = new BandProtocol(wire, BandWire.Mode.V1, false, BandDiagnostics.Trace.OFF)) {
            Future<?> hardware = band.submit(() -> {
                try (PipedOutputStream output = bandOut) {
                    DataInputStream in = new DataInputStream(bandIn);
                    HandshakeKeys keys = completeV1AuthHandshake(in, output);
                    // Initial PREPARE_APP with 114514 -> reply status = 5 (DOWNGRADE)
                    assertArrayEquals(BandMessages.prepareAppWithVersion(VELA_PACKAGE, rpkFixture.length, 114514),
                            decryptedV1Command(BandWire.decodeV1(in), keys.toBandKey(), keys.toBandNonce(), (short) 2));
                    replyV1(output, 5, hex("08141001b201041a020805"), keys.toPhoneKey(), keys.toPhoneNonce());

                    // Protocol reads installed app list and sees custom build 120000 (> 114514)
                    assertArrayEquals(BandMessages.requestInstalledApps(),
                            decryptedV1Command(BandWire.decodeV1(in), keys.toBandKey(), keys.toBandNonce(), (short) 3));
                    byte[] target = BandMessages.join(
                            BandMessages.bytes(1, VELA_PACKAGE.getBytes(StandardCharsets.UTF_8)),
                            BandMessages.number(3, 120000));
                    replyV1(output, 6, BandMessages.join(hex("08141000"),
                            BandMessages.bytes(22, BandMessages.bytes(1, BandMessages.bytes(1, target)))),
                            keys.toPhoneKey(), keys.toPhoneNonce());

                    // Protocol retries PREPARE_APP with 120001 -> READY (0)
                    assertArrayEquals(BandMessages.prepareAppWithVersion(VELA_PACKAGE, rpkFixture.length, 120001),
                            decryptedV1Command(BandWire.decodeV1(in), keys.toBandKey(), keys.toBandNonce(), (short) 4));
                    replyV1(output, 7, hex("08141001b201041a020800"), keys.toPhoneKey(), keys.toPhoneNonce());

                    byte[] contentId = MessageDigest.getInstance("MD5").digest(rpkFixture);
                    assertArrayEquals(BandMessages.prepareTransfer(contentId, rpkFixture.length),
                            decryptedV1Command(BandWire.decodeV1(in), keys.toBandKey(), keys.toBandNonce(), (short) 5));
                    replyV1(output, 8, hex("08161000c2010412021000"), keys.toPhoneKey(), keys.toPhoneNonce());

                    BandWire.Frame massFrame = BandWire.decodeV1(in);
                    assertEquals(BandWire.V1_CHANNEL_MASS, massFrame.channel());
                    replyV1(output, 9, hex("08141002b20100"), keys.toPhoneKey(), keys.toPhoneNonce());
                }
                return null;
            });
            protocol.authenticate(TEST_KEY, 35, "Xiaomi 14");
            BandProtocol.Result result = protocol.install(rpkFixture, VELA_PACKAGE, 147, (stage, percent) -> {});
            hardware.get(3, TimeUnit.SECONDS);
            assertEquals(BandProtocol.Result.CONFIRMED, result);
        } finally {
            band.shutdownNow();
        }
    }

    private record HandshakeKeys(byte[] toPhoneKey, byte[] toBandKey, byte[] toPhoneNonce, byte[] toBandNonce) {}

    private static HandshakeKeys completeV1AuthHandshake(DataInputStream input, PipedOutputStream output) throws Exception {
        BandWire.Frame nonceFrame = BandWire.decodeV1(input);
        byte[] phoneNonce = Arrays.copyOfRange(nonceFrame.payload(),
                nonceFrame.payload().length - 16, nonceFrame.payload().length);
        byte[] watchNonce = hex("11223344556677889900aabbccddeeff");
        byte[] material = BandProtocol.sessionMaterial(TEST_KEY, phoneNonce, watchNonce);
        byte[] toPhoneKey = Arrays.copyOfRange(material, 0, 16);
        byte[] toBandKey = Arrays.copyOfRange(material, 16, 32);
        byte[] toPhoneNonce = Arrays.copyOfRange(material, 32, 36);
        byte[] toBandNonce = Arrays.copyOfRange(material, 36, 40);
        Mac hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(toPhoneKey, "HmacSHA256"));
        byte[] proof = hmac.doFinal(BandMessages.join(watchNonce, phoneNonce));
        replyV1(output, 1, BandMessages.join(hex("0801101a"), BandMessages.bytes(3, BandMessages.bytes(31,
                BandMessages.join(BandMessages.bytes(1, watchNonce), BandMessages.bytes(2, proof))))), null, null);
        BandWire.Frame authProof = BandWire.decodeV1(input);
        assertEquals(1, authProof.sequence());
        replyV1(output, 2, authConfirmation(1), null, null);
        assertArrayEquals(BandMessages.requestDeviceInfo(),
                decryptedV1Command(BandWire.decodeV1(input), toBandKey, toBandNonce, (short) 1));
        byte[] info = BandMessages.join(BandMessages.bytes(2, new byte[]{'8'}), BandMessages.bytes(4, new byte[]{'P'}));
        byte[] infoReply = BandMessages.join(hex("08021002"), BandMessages.bytes(4, BandMessages.bytes(3, info)));
        replyV1(output, 3, infoReply, toPhoneKey, toPhoneNonce);
        return new HandshakeKeys(toPhoneKey, toBandKey, toPhoneNonce, toBandNonce);
    }

    @Test(timeout = 10000)
    public void readsInstalledAppAfterExplicitWearableRejection() throws Exception {
        BandProtocol.InstallRejected result = assertThrows(BandProtocol.InstallRejected.class,
                () -> exchange(1, false, false));
        assertTrue(result.getMessage().contains("代码 1"));
        assertTrue(result.getMessage().contains("版本号为 49"));
    }

    private static BandProtocol.Result exchange(boolean sendReceipt, boolean rejectOnePart) throws Exception {
        return exchange(sendReceipt, rejectOnePart, false);
    }

    private static BandProtocol.Result exchange(boolean sendReceipt, boolean rejectOnePart, boolean emptyConfirmation)
            throws Exception {
        return exchange(sendReceipt ? 0 : -1, rejectOnePart, emptyConfirmation);
    }

    private static BandProtocol.Result exchange(int receiptCode, boolean rejectOnePart, boolean emptyConfirmation)
            throws Exception {
        return exchange(receiptCode, rejectOnePart, emptyConfirmation, IdleProbe.NONE);
    }

    private enum IdleProbe { NONE, REPLY, NO_REPLY }

    private static BandProtocol.Result exchange(int receiptCode, boolean rejectOnePart, boolean emptyConfirmation,
                                                IdleProbe idleProbe) throws Exception {
        return exchange(receiptCode, rejectOnePart, emptyConfirmation, idleProbe, VELA_PACKAGE);
    }

    private static BandProtocol.Result exchange(int receiptCode, boolean rejectOnePart, boolean emptyConfirmation,
                                                IdleProbe idleProbe, String packageName) throws Exception {
        byte[] rpkFixture = new byte[2500];
        new Random(5).nextBytes(rpkFixture);
        ExecutorService band = Executors.newSingleThreadExecutor();
        CountDownLatch authenticated = new CountDownLatch(1);
        CountDownLatch idleAcknowledged = new CountDownLatch(1);
        try (PipedInputStream phoneIn = new PipedInputStream(8192);
             PipedOutputStream bandOut = new PipedOutputStream(phoneIn);
             PipedInputStream bandIn = new PipedInputStream(8192);
             PipedOutputStream phoneOut = new PipedOutputStream(bandIn);
             BandWire wire = new BandWire(phoneIn, phoneOut);
             BandProtocol protocol = new BandProtocol(wire)) {
            Future<?> hardware = band.submit(() -> {
                try (PipedOutputStream output = bandOut) {
                    emulateBand(new DataInputStream(bandIn), output, rpkFixture, receiptCode, rejectOnePart, emptyConfirmation,
                            authenticated, idleAcknowledged, idleProbe, packageName);
                }
                return null;
            });
            protocol.authenticate(TEST_KEY, 36, "Test phone");
            authenticated.countDown();
            assertTrue(idleAcknowledged.await(2, TimeUnit.SECONDS));
            if (idleProbe != IdleProbe.NONE) {
                assertEquals(idleProbe == IdleProbe.REPLY, protocol.keepSessionAlive());
            }
            try {
                BandProtocol.Result result = protocol.install(rpkFixture, packageName, (stage, percent) -> {});
                hardware.get(2, TimeUnit.SECONDS);
                return result;
            } catch (BandProtocol.InstallRejected rejection) {
                hardware.get(2, TimeUnit.SECONDS);
                assertTrue(protocol.transferCompleted());
                throw rejection;
            }
        } finally {
            band.shutdownNow();
        }
    }

    private static void emulateBand(DataInputStream input, PipedOutputStream output, byte[] rpk, int receiptCode,
                                    boolean rejectOnePart, boolean emptyConfirmation,
                                    CountDownLatch authenticated, CountDownLatch idleAcknowledged, IdleProbe idleProbe,
                                    String packageName)
            throws Exception {
        byte[] greeting = new byte[11];
        input.readFully(greeting);
        assertArrayEquals(hex("badcfe00c00300000100ef"), greeting);
        BandWire.Frame start = BandWire.decode(input);
        assertEquals(BandWire.SESSION, start.type());
        assertArrayEquals(hex("0101030001000002020000fc03020020000402001027"), start.payload());
        output.write(BandWire.encode(BandWire.SESSION, 0, rejectOnePart ? hex("020302000400") : new byte[]{2}));

        BandWire.Frame nonceFrame = nextData(input);
        assertEquals(0, nonceFrame.sequence());
        byte[] phoneNonce = Arrays.copyOfRange(nonceFrame.payload(), nonceFrame.payload().length - 16,
                nonceFrame.payload().length);
        byte[] nonce = hex("ffeeddccbbaa99887766554433221100");
        byte[] material = BandProtocol.sessionMaterial(TEST_KEY, phoneNonce, nonce);
        byte[] toPhone = Arrays.copyOfRange(material, 0, 16);
        byte[] toBand = Arrays.copyOfRange(material, 16, 32);
        Mac hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(toPhone, "HmacSHA256"));
        byte[] proof = hmac.doFinal(BandMessages.join(nonce, phoneNonce));
        reply(output, 1, BandMessages.join(hex("0801101a"), BandMessages.bytes(3, BandMessages.bytes(31,
                BandMessages.join(BandMessages.bytes(1, nonce), BandMessages.bytes(2, proof))))), null);
        BandWire.Frame auth = nextData(input);
        assertEquals(1, auth.sequence());
        assertFalse(auth.payload().length < 4);
        reply(output, 2, emptyConfirmation ? hex("0801101b1a00") : authConfirmation(1), null);
        assertArrayEquals(BandMessages.requestDeviceInfo(), decrypted(nextData(input), toBand));
        byte[] info = BandMessages.join(BandMessages.bytes(2, new byte[]{'1'}), BandMessages.bytes(4, new byte[]{'Q'}));
        byte[] infoReply = BandMessages.join(hex("08021002"), BandMessages.bytes(4, BandMessages.bytes(3, info)));
        reply(output, 3, infoReply, toPhone);
        assertTrue(authenticated.await(2, TimeUnit.SECONDS));
        reply(output, 77, hex("080010001a00"), toPhone);
        BandWire.Frame authAck = BandWire.decode(input);
        assertEquals(BandWire.ACK, authAck.type());
        assertEquals(3, authAck.sequence());
        BandWire.Frame idleAck = BandWire.decode(input);
        assertEquals(BandWire.ACK, idleAck.type());
        assertEquals(77, idleAck.sequence());
        idleAcknowledged.countDown();

        if (idleProbe != IdleProbe.NONE) {
            assertArrayEquals(BandMessages.requestDeviceInfo(), decrypted(nextData(input), toBand));
            if (idleProbe == IdleProbe.REPLY) {
                reply(output, 78, infoReply, toPhone);
                BandWire.Frame probeAck = BandWire.decode(input);
                assertEquals(BandWire.ACK, probeAck.type());
                assertEquals(78, probeAck.sequence());
            }
        }
        assertArrayEquals(BandMessages.prepareApp(packageName, rpk.length),
                decrypted(nextData(input), toBand));
        reply(output, 4, hex(rejectOnePart ? "08141001b201061a0408001060" : "08141001b201041a020800"), toPhone);
        byte[] contentId = MessageDigest.getInstance("MD5").digest(rpk);
        assertArrayEquals(BandMessages.prepareTransfer(contentId, rpk.length), decrypted(nextData(input), toBand));
        reply(output, 5, hex(rejectOnePart ? "08161000c2010412021000" : "08161000c20106120410002860"), toPhone);

        ByteArrayOutputStream uploaded = new ByteArrayOutputStream();
        int window = rejectOnePart ? 4 : 18;
        int firstPart = 1;
        if (rejectOnePart) {
            BandWire.Frame[] batch = new BandWire.Frame[window];
            for (int index = 0; index < batch.length; index++) batch[index] = nextData(input);
            output.write(BandWire.encode(BandWire.NAK, batch[1].sequence(), new byte[0]));
            for (int index = 1; index < batch.length; index++) {
                BandWire.Frame resent = nextData(input);
                assertEquals(batch[index].sequence(), resent.sequence());
                assertArrayEquals(batch[index].payload(), resent.payload());
            }
            for (BandWire.Frame frame : batch) uploaded.write(frame.payload(), 6, frame.payload().length - 6);
            output.write(BandWire.encode(BandWire.ACK, batch[batch.length - 1].sequence(), new byte[0]));
            firstPart = window + 1;
        }
        for (int part = firstPart; ; part++) {
            BandWire.Frame frame = nextData(input);
            ByteBuffer bytes = ByteBuffer.wrap(frame.payload()).order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(2, bytes.get());
            assertEquals(1, bytes.get());
            int count = bytes.getShort() & 0xffff;
            assertTrue(count > 18);
            assertEquals(part, bytes.getShort() & 0xffff);
            uploaded.write(frame.payload(), 6, bytes.remaining());
            if (part == count && receiptCode >= 0) {
                byte[] receipt = BandMessages.join(hex("08141002"), BandMessages.bytes(22,
                        BandMessages.bytes(4, BandMessages.number(1, receiptCode))));
                reply(output, 6, receipt, toPhone);
            }
            if (part % window == 0 || part == count) {
                output.write(BandWire.encode(BandWire.ACK, frame.sequence(), new byte[0]));
                output.flush();
            }
            if (part == count) break;
        }
        assertArrayEquals(BandProtocol.envelope(rpk, contentId), uploaded.toByteArray());
        if (receiptCode >= 0) {
            BandWire.Frame confirmation = BandWire.decode(input);
            assertEquals(BandWire.ACK, confirmation.type());
            assertEquals(6, confirmation.sequence());
        }
        if (receiptCode > 0) {
            assertArrayEquals(BandMessages.requestInstalledApps(), decrypted(nextData(input), toBand));
            byte[] target = BandMessages.join(BandMessages.bytes(1,
                    packageName.getBytes(StandardCharsets.UTF_8)), BandMessages.number(3, 49));
            byte[] legacy = BandMessages.join(BandMessages.bytes(1,
                    "com.garage.bandcontrol".getBytes(StandardCharsets.UTF_8)), BandMessages.number(3, 99));
            byte[] appList = BandMessages.join(BandMessages.bytes(1, legacy), BandMessages.bytes(1, target));
            reply(output, 7, BandMessages.join(hex("08141000"),
                    BandMessages.bytes(22, BandMessages.bytes(1, appList))), toPhone);
            BandWire.Frame listAck = BandWire.decode(input);
            assertEquals(BandWire.ACK, listAck.type());
            assertEquals(7, listAck.sequence());
        }
    }

    private static void emulateV1Band(DataInputStream input, PipedOutputStream output, byte[] rpk,
                                      boolean ignoreInitialV2Probe) throws Exception {
        if (ignoreInitialV2Probe) {
            byte[] greeting = new byte[11];
            input.readFully(greeting);
            assertArrayEquals(hex("badcfe00c00300000100ef"), greeting);
            BandWire.Frame v2Start = BandWire.decode(input);
            assertEquals(BandWire.SESSION, v2Start.type());
            // Do not reply to V2 START_SESSION: Band 8 Pro / Watch H1 stay silent on A5 A5 frames.
        }

        BandWire.Frame nonceFrame = BandWire.decodeV1(input);
        assertEquals(BandWire.V1_CHANNEL_COMMAND, nonceFrame.channel());
        assertEquals(BandWire.V1_PLAIN, nonceFrame.dataType());
        assertEquals(0, nonceFrame.sequence());
        byte[] phoneNonce = Arrays.copyOfRange(nonceFrame.payload(),
                nonceFrame.payload().length - 16, nonceFrame.payload().length);

        byte[] watchNonce = hex("11223344556677889900aabbccddeeff");
        byte[] material = BandProtocol.sessionMaterial(TEST_KEY, phoneNonce, watchNonce);
        byte[] toPhoneKey = Arrays.copyOfRange(material, 0, 16);
        byte[] toBandKey = Arrays.copyOfRange(material, 16, 32);
        byte[] toPhoneNonce = Arrays.copyOfRange(material, 32, 36);
        byte[] toBandNonce = Arrays.copyOfRange(material, 36, 40);

        Mac hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(toPhoneKey, "HmacSHA256"));
        byte[] proof = hmac.doFinal(BandMessages.join(watchNonce, phoneNonce));
        replyV1(output, 1, BandMessages.join(hex("0801101a"), BandMessages.bytes(3, BandMessages.bytes(31,
                BandMessages.join(BandMessages.bytes(1, watchNonce), BandMessages.bytes(2, proof))))), null, null);

        BandWire.Frame authProof = BandWire.decodeV1(input);
        assertEquals(BandWire.V1_CHANNEL_COMMAND, authProof.channel());
        assertEquals(BandWire.V1_PLAIN, authProof.dataType());
        assertEquals(1, authProof.sequence());
        replyV1(output, 2, authConfirmation(1), null, null);

        // Encrypted command 1: readiness probe requestDeviceInfo()
        assertArrayEquals(BandMessages.requestDeviceInfo(),
                decryptedV1Command(BandWire.decodeV1(input), toBandKey, toBandNonce, (short) 1));
        byte[] info = BandMessages.join(BandMessages.bytes(2, new byte[]{'8'}), BandMessages.bytes(4, new byte[]{'P'}));
        byte[] infoReply = BandMessages.join(hex("08021002"), BandMessages.bytes(4, BandMessages.bytes(3, info)));
        replyV1(output, 3, infoReply, toPhoneKey, toPhoneNonce);

        if (!ignoreInitialV2Probe) {
            // Encrypted command 2: keepSessionAlive() requestDeviceInfo()
            assertArrayEquals(BandMessages.requestDeviceInfo(),
                    decryptedV1Command(BandWire.decodeV1(input), toBandKey, toBandNonce, (short) 2));
            replyV1(output, 4, infoReply, toPhoneKey, toPhoneNonce);
        }

        short nextExpectedCounter = (short) (ignoreInitialV2Probe ? 2 : 3);
        // Encrypted command: prepareApp(..., v1=true -> versionCode=114514 so SPP V1 upgrades overwrite)
        assertArrayEquals(BandMessages.prepareApp(VELA_PACKAGE, rpk.length, true),
                decryptedV1Command(BandWire.decodeV1(input), toBandKey, toBandNonce, nextExpectedCounter++));
        replyV1(output, 5, hex("08141001b201041a020800"), toPhoneKey, toPhoneNonce);

        // Encrypted command: prepareTransfer (reply omits chunkSize -> V1 defaults to 2048)
        byte[] contentId = MessageDigest.getInstance("MD5").digest(rpk);
        assertArrayEquals(BandMessages.prepareTransfer(contentId, rpk.length),
                decryptedV1Command(BandWire.decodeV1(input), toBandKey, toBandNonce, nextExpectedCounter));
        replyV1(output, 6, hex("08161000c2010412021000"), toPhoneKey, toPhoneNonce);

        byte[] expectedEnvelope = BandProtocol.envelope(rpk, contentId);
        int expectedChunkPayload = BandProtocol.DEFAULT_V1_SLICE - 4;
        int expectedTotalChunks = (expectedEnvelope.length + expectedChunkPayload - 1) / expectedChunkPayload;
        ByteArrayOutputStream uploaded = new ByteArrayOutputStream();
        byte[] zeroNonce = BandProtocol.ccmNonce(toBandNonce, (short) 0);
        for (int part = 1; part <= expectedTotalChunks; part++) {
            BandWire.Frame massFrame = BandWire.decodeV1(input);
            assertEquals(BandWire.V1_CHANNEL_MASS, massFrame.channel());
            assertEquals(BandWire.V1_ENCRYPTED, massFrame.dataType());
            byte[] plainChunk = BandProtocol.decryptCcm(toBandKey, zeroNonce, massFrame.payload());
            ByteBuffer buf = ByteBuffer.wrap(plainChunk).order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(expectedTotalChunks, buf.getShort() & 0xffff);
            assertEquals(part, buf.getShort() & 0xffff);
            uploaded.write(plainChunk, 4, buf.remaining());
        }
        assertArrayEquals(expectedEnvelope, uploaded.toByteArray());

        // V1 XiaomiProto$RpkMessage omits field 4 on INSTALL_RESULT (Type=20, Subtype=2, empty field 22)
        replyV1(output, 7, hex("08141002b20100"), toPhoneKey, toPhoneNonce);
    }

    private static BandWire.Frame nextData(DataInputStream input) throws Exception {
        BandWire.Frame frame;
        do {
            frame = BandWire.decode(input);
        } while (frame.type() == BandWire.ACK);
        assertEquals(BandWire.DATA, frame.type());
        return frame;
    }

    private static byte[] authConfirmation(int result) {
        return BandMessages.join(hex("0801101b"),
                BandMessages.bytes(3, BandMessages.bytes(33, BandMessages.number(1, result))));
    }

    private static byte[] decrypted(BandWire.Frame frame, byte[] key) throws Exception {
        assertEquals(2, frame.payload()[1]);
        return BandProtocol.crypt(key, Arrays.copyOfRange(frame.payload(), 2, frame.payload().length));
    }

    private static byte[] decryptedV1Command(BandWire.Frame frame, byte[] key, byte[] nonce4, short expectedCounter)
            throws Exception {
        assertEquals(BandWire.V1_CHANNEL_COMMAND, frame.channel());
        assertEquals(BandWire.V1_ENCRYPTED, frame.dataType());
        short counter = ByteBuffer.wrap(frame.payload(), 0, 2).order(ByteOrder.LITTLE_ENDIAN).getShort();
        assertEquals(expectedCounter, counter);
        byte[] cipher = Arrays.copyOfRange(frame.payload(), 2, frame.payload().length);
        return BandProtocol.decryptCcm(key, BandProtocol.ccmNonce(nonce4, counter), cipher);
    }

    private static void reply(PipedOutputStream output, int seq, byte[] content, byte[] key) throws Exception {
        byte[] data = key == null ? content : BandProtocol.crypt(key, content);
        output.write(BandWire.encode(BandWire.DATA, seq,
                BandMessages.join(new byte[]{1, (byte) (key == null ? 1 : 2)}, data)));
        output.flush();
    }

    private static void replyV1(PipedOutputStream output, int seq, byte[] content, byte[] key, byte[] nonce4)
            throws Exception {
        boolean encrypted = key != null;
        byte[] payload = encrypted
                ? BandProtocol.encryptDeviceInfo(key, BandProtocol.ccmNonce(nonce4, (short) 0), content)
                : content;
        output.write(BandWire.encodeV1(BandWire.V1_CHANNEL_DEVICE, seq,
                encrypted ? BandWire.V1_ENCRYPTED : BandWire.V1_PLAIN, payload));
        output.flush();
    }

    private static byte[] hex(String text) {
        byte[] bytes = new byte[text.length() / 2];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) Integer.parseInt(text.substring(i * 2, i * 2 + 2), 16);
        return bytes;
    }
}
