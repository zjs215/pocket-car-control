package com.otrong.carcontrol.installer;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;

import dadb.AdbKeyPair;
import dadb.AdbStream;
import dadb.Dadb;

/**
 * Daemonless in-process direct TCP ADB client backed by {@code dev.mobile:dadb} (Apache-2.0).
 * Connects directly to watch {@code adbd} over a plain socket (e.g. port 5555 on HarmonyOS 2-4,
 * Wear OS 2, or USB-OTG {@code tcpip:5555}-activated watches) without spawning any background
 * {@code adb} daemon process that Android 12-16 phantom-process killers terminate.
 */
final class WatchDadbTransport implements Closeable {
    static final int ANDROID_PUBKEY_MODULUS_WORDS = 64;
    static final int ANDROID_PUBKEY_STRUCT_BYTES = 4 + 4 + 256 + 256 + 4; // 524 bytes

    private final Dadb dadb;

    private WatchDadbTransport(Dadb dadb) {
        this.dadb = dadb;
    }

    static WatchDadbTransport connectDirect(String ip, int port, PrivateKey privateKey, PublicKey publicKey,
                                            String deviceName, int connectTimeoutMs, int socketTimeoutMs)
            throws IOException {
        AdbKeyPair keyPair = toDadbKeyPair(privateKey, publicKey, deviceName);
        Dadb client = Dadb.create(ip, port, keyPair, connectTimeoutMs, socketTimeoutMs);
        try {
            // Force immediate CNXN + AUTH handshake so STLS/auth errors surface right at connect time.
            try (AdbStream probe = client.open("shell:echo pcc_ok")) {
                byte[] buf = new byte[64];
                InputStream in = probe.getSource().inputStream();
                while (in.read(buf) != -1) {
                    // Drain probe output
                }
            }
            return new WatchDadbTransport(client);
        } catch (Exception failure) {
            try {
                client.close();
            } catch (Exception ignored) {
            }
            if (failure instanceof IOException io) {
                throw io;
            }
            throw new IOException("免守护直连握手未通过", failure);
        }
    }

    WatchAdb.RawStream openStream(String destination) throws IOException {
        final AdbStream stream = dadb.open(destination);
        return new WatchAdb.RawStream() {
            @Override
            public InputStream inputStream() {
                return stream.getSource().inputStream();
            }

            @Override
            public OutputStream outputStream() {
                return new OutputStream() {
                    private final OutputStream delegate = stream.getSink().outputStream();

                    @Override
                    public void write(int b) throws IOException {
                        delegate.write(b);
                    }

                    @Override
                    public void write(byte[] b, int off, int len) throws IOException {
                        delegate.write(b, off, len);
                    }

                    @Override
                    public void flush() throws IOException {
                        delegate.flush();
                        stream.getSink().flush();
                    }

                    @Override
                    public void close() throws IOException {
                        flush();
                    }
                };
            }

            @Override
            public void close() throws IOException {
                try {
                    stream.close();
                } catch (Exception e) {
                    if (e instanceof IOException io) throw io;
                    throw new IOException(e);
                }
            }
        };
    }

    @Override
    public void close() throws IOException {
        try {
            dadb.close();
        } catch (Exception e) {
            if (e instanceof IOException io) throw io;
            throw new IOException(e);
        }
    }

    /**
     * Converts an JCA 2048-bit {@link RSAPublicKey} + {@link PrivateKey} into {@link AdbKeyPair}
     * without writing any key files to disk or logging key bytes.
     */
    static AdbKeyPair toDadbKeyPair(PrivateKey privateKey, PublicKey publicKey, String deviceName)
            throws IOException {
        if (privateKey == null || !(publicKey instanceof RSAPublicKey rsaPub)) {
            throw new IOException("无效的本地手表调试密钥类型");
        }
        byte[] struct = encodeAndroidRsaPublicKeyStruct(rsaPub);
        String b64 = Base64.getEncoder().encodeToString(struct);
        String safeName = (deviceName == null || deviceName.trim().isEmpty())
                ? "PocketCarControlInstaller"
                : deviceName.trim().replaceAll("\\s+", "_");
        byte[] textBytes = (b64 + " " + safeName).getBytes(StandardCharsets.UTF_8);
        byte[] nullTerminated = new byte[textBytes.length + 1];
        System.arraycopy(textBytes, 0, nullTerminated, 0, textBytes.length);
        nullTerminated[textBytes.length] = 0;
        return new AdbKeyPair(privateKey, nullTerminated);
    }

    /**
     * Encodes a 2048-bit RSA public key into the standard 524-byte little-endian Android {@code RSAPublicKey}
     * C-struct used by {@code AUTH_RSAPUBLICKEY}.
     */
    static byte[] encodeAndroidRsaPublicKeyStruct(RSAPublicKey rsaPublicKey) throws IOException {
        BigInteger modulus = rsaPublicKey.getModulus();
        if (modulus.bitLength() != 2048) {
            throw new IOException("ADB 公钥必须为 2048 位 RSA 密钥");
        }
        BigInteger r32 = BigInteger.ZERO.setBit(32);
        BigInteger r2048 = BigInteger.ZERO.setBit(2048);
        BigInteger rr = r2048.modPow(BigInteger.valueOf(2L), modulus);
        int n0inv = modulus.remainder(r32).modInverse(r32).negate().intValue();

        int[] modWords = new int[ANDROID_PUBKEY_MODULUS_WORDS];
        int[] rrWords = new int[ANDROID_PUBKEY_MODULUS_WORDS];
        BigInteger remMod = modulus;
        BigInteger remRr = rr;
        for (int i = 0; i < ANDROID_PUBKEY_MODULUS_WORDS; i++) {
            BigInteger[] dRr = remRr.divideAndRemainder(r32);
            remRr = dRr[0];
            rrWords[i] = dRr[1].intValue();

            BigInteger[] dMod = remMod.divideAndRemainder(r32);
            remMod = dMod[0];
            modWords[i] = dMod[1].intValue();
        }

        ByteBuffer buf = ByteBuffer.allocate(ANDROID_PUBKEY_STRUCT_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(ANDROID_PUBKEY_MODULUS_WORDS);
        buf.putInt(n0inv);
        for (int word : modWords) {
            buf.putInt(word);
        }
        for (int word : rrWords) {
            buf.putInt(word);
        }
        buf.putInt(rsaPublicKey.getPublicExponent().intValue());
        return buf.array();
    }
}
