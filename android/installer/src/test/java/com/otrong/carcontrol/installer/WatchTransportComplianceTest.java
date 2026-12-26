package com.otrong.carcontrol.installer;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.RSAPublicKey;
import java.util.concurrent.atomic.AtomicReference;

import dadb.AdbKeyPair;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class WatchTransportComplianceTest {
    private static final int CMD_CNXN = 0x4e584e43;
    private static final int CMD_AUTH = 0x48545541;
    private static final int CMD_OPEN = 0x4e45504f;
    private static final int CMD_OKAY = 0x59414b4f;
    private static final int CMD_WRTE = 0x45545257;
    private static final int CMD_CLSE = 0x45534c43;

    @Test
    public void disclosureAndPackagedNoticesDocumentDadbApache2Lgpl3RiskUnauditedBoundaryAndZeroSecretPolicy() throws Exception {
        String disclosure = WatchTransportCompliance.complianceDisclosureSummary();
        assertTrue(disclosure.contains("Apache-2.0"));
        assertTrue(disclosure.contains("dadb"));
        assertTrue(disclosure.contains("LGPL-3.0"));
        assertTrue(disclosure.contains("spake2-java"));
        assertTrue(disclosure.contains("未经正式独立密码学安全审计"));
        assertTrue(disclosure.contains("严禁在任何日志"));

        File noticeFile = resolveAssetFile(WatchTransportCompliance.NOTICE_ASSET_PATH);
        assertTrue("Missing compliance notice asset: " + noticeFile, noticeFile.isFile());
        String noticeText = readUtf8FileJava8(noticeFile);
        assertTrue(noticeText.contains("dev.mobile:dadb:1.2.10"));
        assertTrue(noticeText.contains("LGPL-3.0"));
        assertTrue(noticeText.contains("尚未经过独立的第三方专业密码学安全审计"));
        assertTrue(noticeText.contains("严禁且未逆向、未调用、未捆绑任何第三方闭源 APK"));

        File dadbLicenseFile = resolveAssetFile(WatchTransportCompliance.DADB_LICENSE_ASSET_PATH);
        assertTrue("Missing dadb Apache-2.0 license asset: " + dadbLicenseFile, dadbLicenseFile.isFile());
        String dadbLicense = readUtf8FileJava8(dadbLicenseFile);
        assertTrue(dadbLicense.contains("Apache License"));
        assertTrue(dadbLicense.contains("dev.mobile:dadb:1.2.10"));
    }

    @Test
    public void scrubsPairingPinsPemKeysPeerInfoDumpsAndWipesSecretBuffersInPlace() {
        char[] pinBuf = new char[]{'8', '3', '9', '2', '0', '1'};
        String transientPin = new String(pinBuf);
        WatchTransportCompliance.wipeSecret(pinBuf);
        for (int i = 0; i < pinBuf.length; i++) {
            assertEquals('\0', pinBuf[i]);
        }

        byte[] keyBuf = new byte[]{0x11, 0x22, 0x33, 0x44};
        WatchTransportCompliance.wipeSecret(keyBuf);
        for (int i = 0; i < keyBuf.length; i++) {
            assertEquals(0, keyBuf[i]);
        }

        String raw = "Handshake failed for pin=" + transientPin
                + " PeerInfo{type=0, data=[48, -126, 1, 34]}"
                + " -----BEGIN PRIVATE KEY-----\nMIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSjAgEAAoIBAQC7\n-----END PRIVATE KEY-----"
                + " hex=00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"
                + " 配对码: 654321";
        String scrubbed = WatchTransportCompliance.scrubSensitiveText(raw, transientPin);
        assertFalse(scrubbed.contains(transientPin));
        assertFalse(scrubbed.contains("654321"));
        assertFalse(scrubbed.contains("BEGIN PRIVATE KEY"));
        assertFalse(scrubbed.contains("data=[48"));
        assertFalse(scrubbed.contains("00112233445566778899aabbccddeeff"));
        assertTrue(scrubbed.contains("[已脱敏配对码]"));
        assertTrue(scrubbed.contains("[已脱敏密钥材料]"));
    }

    @Test
    public void watchAndPairingSourcesNeverInvokeAndroidLogOrStandardOutputForSecrets() throws Exception {
        File srcDir = resolveMainJavaDir();
        assertTrue("Expected installer Java source dir: " + srcDir, srcDir.isDirectory());
        File[] files = srcDir.listFiles();
        assertNotNull(files);
        int watchAndCryptoChecked = 0;
        for (int i = 0; i < files.length; i++) {
            File f = files[i];
            String name = f.getName();
            if (!f.isFile() || !name.endsWith(".java")) continue;
            String code = readUtf8FileJava8(f);
            assertFalse("Forbidden System.out.print usage in " + name,
                    code.contains("System.out.print"));
            assertFalse("Forbidden System.err.print usage in " + name,
                    code.contains("System.err.print"));
            if (name.startsWith("Watch") || name.startsWith("Wearable") || name.startsWith("Band")) {
                watchAndCryptoChecked++;
                assertFalse("Forbidden android.util.Log usage in " + name,
                        code.contains("android.util.Log"));
                assertFalse("Forbidden bare Log.d/v/i/w/e usage in " + name,
                        code.contains("Log.d(") || code.contains("Log.v(")
                                || code.contains("Log.i(") || code.contains("Log.w(") || code.contains("Log.e("));
            }
        }
        assertTrue(watchAndCryptoChecked >= 12);
    }

    @Test
    public void daemonlessDadbTransportCompletesLoopbackHandshakeAndExecutesWatchShellCommands() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048, new SecureRandom());
        KeyPair rsa = gen.generateKeyPair();

        byte[] struct = WatchDadbTransport.encodeAndroidRsaPublicKeyStruct((RSAPublicKey) rsa.getPublic());
        assertEquals(WatchDadbTransport.ANDROID_PUBKEY_STRUCT_BYTES, struct.length);
        assertEquals(WatchDadbTransport.ANDROID_PUBKEY_MODULUS_WORDS,
                ByteBuffer.wrap(struct, 0, 4).order(ByteOrder.LITTLE_ENDIAN).getInt());

        AdbKeyPair keyPair = WatchDadbTransport.toDadbKeyPair(
                rsa.getPrivate(), rsa.getPublic(), "Pocket Car Control Installer");
        assertNotNull(keyPair);

        final ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        final AtomicReference<Throwable> serverError = new AtomicReference<Throwable>();
        Thread fakeWatchAdbd = new Thread(new Runnable() {
            @Override
            public void run() {
                try (Socket sock = server.accept()) {
                    InputStream in = sock.getInputStream();
                    OutputStream out = sock.getOutputStream();

                    // 1. Receive client CNXN
                    AdbFrame cnxn = readFrame(in);
                    assertEquals(CMD_CNXN, cnxn.command);

                    // 2. Send AUTH_TOKEN (arg0 = 1)
                    byte[] token = new byte[20];
                    for (int i = 0; i < token.length; i++) token[i] = (byte) (i + 1);
                    writeFrame(out, CMD_AUTH, 1, 0, token);

                    // 3. Receive client AUTH_SIGNATURE (arg0 = 2, 256-byte RSA signature)
                    AdbFrame authSig = readFrame(in);
                    assertEquals(CMD_AUTH, authSig.command);
                    assertEquals(2, authSig.arg0);
                    assertEquals(256, authSig.payload.length);

                    // 4. Accept connection with standard Wear OS / Android adbd CNXN banner
                    writeFrame(out, CMD_CNXN, 0x01000000, 256 * 1024,
                            "device::ro.product.name=r11s;ro.product.model=SM-R960;features=cmd,stat_v2".getBytes(StandardCharsets.UTF_8));

                    // Serve two sequential streams: initial probe + getprop ro.product.model
                    for (int s = 0; s < 2; s++) {
                        AdbFrame open = readFrame(in);
                        while (open.command == CMD_CLSE || open.command == CMD_OKAY) {
                            open = readFrame(in);
                        }
                        assertEquals(CMD_OPEN, open.command);
                        int clientStreamId = open.arg0;
                        int watchStreamId = 100 + s;
                        String dest = new String(open.payload, StandardCharsets.UTF_8);
                        writeFrame(out, CMD_OKAY, watchStreamId, clientStreamId, new byte[0]);
                        String reply = dest.contains("ro.product.model") ? "SM-R960\n" : "pcc_ok\n";
                        writeFrame(out, CMD_WRTE, watchStreamId, clientStreamId,
                                reply.getBytes(StandardCharsets.UTF_8));
                        // Read client OKAY ack then close stream
                        AdbFrame ack = readFrame(in);
                        assertEquals(CMD_OKAY, ack.command);
                        writeFrame(out, CMD_CLSE, watchStreamId, clientStreamId, new byte[0]);
                    }
                } catch (Throwable t) {
                    serverError.set(t);
                } finally {
                    try {
                        server.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        }, "fake-watch-adbd");
        fakeWatchAdbd.setDaemon(true);
        fakeWatchAdbd.start();

        try (WatchDadbTransport transport = WatchDadbTransport.connectDirect(
                "127.0.0.1", server.getLocalPort(), rsa.getPrivate(), rsa.getPublic(),
                "Pocket Car Control Installer", 3_000, 3_000)) {
            try (WatchAdb.RawStream stream = transport.openStream("shell:getprop ro.product.model")) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[128];
                int n;
                while ((n = stream.inputStream().read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
                assertEquals("SM-R960", new String(out.toByteArray(), StandardCharsets.UTF_8).trim());
            }
        }
        fakeWatchAdbd.join(3_000);
        if (serverError.get() != null) {
            throw new AssertionError("Fake watch adbd failed", serverError.get());
        }
    }

    private static final class AdbFrame {
        final int command;
        final int arg0;
        final int arg1;
        final byte[] payload;

        AdbFrame(int command, int arg0, int arg1, byte[] payload) {
            this.command = command;
            this.arg0 = arg0;
            this.arg1 = arg1;
            this.payload = payload;
        }
    }

    private static AdbFrame readFrame(InputStream in) throws IOException {
        byte[] hdr = readExactBytes(in, 24);
        ByteBuffer bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN);
        int cmd = bb.getInt();
        int arg0 = bb.getInt();
        int arg1 = bb.getInt();
        int len = bb.getInt();
        bb.getInt(); // checksum
        bb.getInt(); // magic
        byte[] payload = len > 0 ? readExactBytes(in, len) : new byte[0];
        return new AdbFrame(cmd, arg0, arg1, payload);
    }

    private static void writeFrame(OutputStream out, int cmd, int arg0, int arg1, byte[] payload) throws IOException {
        int sum = 0;
        for (int i = 0; i < payload.length; i++) {
            sum += (payload[i] & 0xff);
        }
        ByteBuffer bb = ByteBuffer.allocate(24 + payload.length).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(cmd);
        bb.putInt(arg0);
        bb.putInt(arg1);
        bb.putInt(payload.length);
        bb.putInt(sum);
        bb.putInt(~cmd);
        bb.put(payload);
        out.write(bb.array());
        out.flush();
    }

    private static byte[] readExactBytes(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) throw new IOException("Unexpected EOF");
            off += n;
        }
        return buf;
    }

    private static File resolveAssetFile(String relativeAssetPath) {
        File direct = new File("src/main/assets/" + relativeAssetPath);
        if (direct.isFile()) return direct;
        return new File("android/installer/src/main/assets/" + relativeAssetPath);
    }

    private static File resolveMainJavaDir() {
        File direct = new File("src/main/java/com/otrong/carcontrol/installer");
        if (direct.isDirectory()) return direct;
        return new File("android/installer/src/main/java/com/otrong/carcontrol/installer");
    }

    private static String readUtf8FileJava8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
