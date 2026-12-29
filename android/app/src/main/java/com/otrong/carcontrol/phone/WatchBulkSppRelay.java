package com.otrong.carcontrol.phone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import java.util.zip.CRC32;

/**
 * Dedicated Bluetooth Classic RFCOMM binary bulk sender for streaming verified
 * {@code wrist-car-control-watch.apk} packages to paired Android/Wear OS watches without
 * contending with the 2048-byte JSON control channel ({@code WatchFraming}).
 *
 * <p>Wire-compatible byte-for-byte with {@code com.otrong.carcontrol.watch.WatchBulkSppProtocol}.
 */
final class WatchBulkSppRelay {
    static final String SECURE_SERVICE_NAME = "PocketWatchApkUpdate";
    static final String INSECURE_SERVICE_NAME = "PocketWatchApkUpdateCompat";
    static final UUID SECURE_UUID = UUID.fromString("9e7c3e5a-4b1d-4d6e-9f2a-8c3b1a7e5d03");
    static final UUID INSECURE_UUID = UUID.fromString("9e7c3e5a-4b1d-4d6e-9f2a-8c3b1a7e5d04");

    static final int MAGIC_HELLO = 0x50434355; // "PCCU"
    static final int MAGIC_ACK = 0x41434B00;   // "ACK\0"
    static final int MAGIC_ERR = 0x45525200;   // "ERR\0"

    static final int ERR_NOT_CACHED = 1;
    static final int ERR_VERSION_MISMATCH = 2;
    static final int ERR_INVALID_OFFSET = 3;
    static final int ERR_IO = 4;

    static final int CHUNK_BYTES = 8 * 1024;
    static final int WINDOW_FRAMES = 4;
    static final int MIN_APK_BYTES = 64 * 1024;
    static final int MAX_APK_BYTES = 8 * 1024 * 1024;
    static final long CAR_CONTROL_YIELD_MS = 300L;

    private static final String TAG = "WatchBulkSppRelay";

    static final class CachedApk {
        final String version;
        final long versionCode;
        final File file;
        final long size;
        final String sha256;

        CachedApk(String version, long versionCode, File file, long size, String sha256) {
            this.version = version == null ? "" : version.trim();
            this.versionCode = versionCode;
            this.file = file;
            this.size = size;
            this.sha256 = sha256 == null ? "" : sha256.trim();
        }
    }

    interface CachedApkProvider {
        CachedApk resolve(int requestedVersionCode);
    }

    interface RelayCallbacks {
        default void onRelayStarted(CachedApk apk, long resumeOffset, int totalBytes) {}
        default void onRelayProgress(CachedApk apk, long ackedBytes, int totalBytes) {}
        default void onRelayCompleted(CachedApk apk, int totalBytes) {}
        default void onRelayFailed(String reason) {}
    }

    static final class HelloRequest {
        final int targetVersionCode;
        final long resumeOffset;

        HelloRequest(int targetVersionCode, long resumeOffset) {
            this.targetVersionCode = targetVersionCode;
            this.resumeOffset = resumeOffset;
        }
    }

    static final class AckFrame {
        final boolean ok;
        final long offset;

        AckFrame(boolean ok, long offset) {
            this.ok = ok;
            this.offset = offset;
        }
    }

    private final Context context;
    private final CachedApkProvider apkProvider;
    private final BooleanSupplier carControlBusy;
    private final RelayCallbacks callbacks;

    private volatile boolean listening;
    private volatile int generation;
    private volatile BluetoothServerSocket secureServer;
    private volatile BluetoothServerSocket insecureServer;
    private volatile BluetoothSocket activeClientSocket;
    private Thread secureAcceptThread;
    private Thread insecureAcceptThread;

    WatchBulkSppRelay(Context context,
                      CachedApkProvider apkProvider,
                      BooleanSupplier carControlBusy,
                      RelayCallbacks callbacks) {
        this.context = context;
        this.apkProvider = apkProvider;
        this.carControlBusy = carControlBusy;
        this.callbacks = callbacks == null ? new RelayCallbacks() {} : callbacks;
    }

    boolean isListening() {
        return listening
                && ((secureAcceptThread != null && secureAcceptThread.isAlive())
                        || (insecureAcceptThread != null && insecureAcceptThread.isAlive()));
    }

    synchronized void ensureListening() {
        if (!hasBluetoothPermission()) return;
        BluetoothAdapter adapter = adapter();
        if (adapter == null || !adapter.isEnabled()) return;
        if (!listening) {
            listening = true;
            generation++;
        }
        int gen = generation;
        if (secureAcceptThread == null || !secureAcceptThread.isAlive()) {
            secureAcceptThread = new Thread(
                    () -> acceptLoop(adapter, gen, true), "WatchBulkSppAccept");
            secureAcceptThread.setDaemon(true);
            secureAcceptThread.start();
        }
        if (insecureAcceptThread == null || !insecureAcceptThread.isAlive()) {
            insecureAcceptThread = new Thread(
                    () -> acceptLoop(adapter, gen, false), "WatchBulkSppAcceptCompat");
            insecureAcceptThread.setDaemon(true);
            insecureAcceptThread.start();
        }
    }

    synchronized void stopListening() {
        if (!listening) return;
        listening = false;
        generation++;
        closeQuietly(secureServer);
        closeQuietly(insecureServer);
        closeQuietly(activeClientSocket);
        secureServer = null;
        insecureServer = null;
        activeClientSocket = null;
        if (secureAcceptThread != null) {
            secureAcceptThread.interrupt();
            secureAcceptThread = null;
        }
        if (insecureAcceptThread != null) {
            insecureAcceptThread.interrupt();
            insecureAcceptThread = null;
        }
    }

    @SuppressLint("MissingPermission")
    private void acceptLoop(BluetoothAdapter adapter, int requestGen, boolean secure) {
        while (listening && generation == requestGen) {
            BluetoothServerSocket server = null;
            try {
                if (!hasBluetoothPermission() || adapter == null || !adapter.isEnabled()) {
                    return;
                }
                server = secure
                        ? adapter.listenUsingRfcommWithServiceRecord(SECURE_SERVICE_NAME, SECURE_UUID)
                        : adapter.listenUsingInsecureRfcommWithServiceRecord(INSECURE_SERVICE_NAME, INSECURE_UUID);
                if (secure) secureServer = server;
                else insecureServer = server;

                while (listening && generation == requestGen) {
                    BluetoothSocket client = server.accept();
                    handleAcceptedClient(client, requestGen);
                }
            } catch (SecurityException | IOException stoppedOrFailed) {
                if (!listening || generation != requestGen) {
                    return;
                }
                sleepQuietly(1_500L);
            } finally {
                closeQuietly(server);
                if (secure && secureServer == server) secureServer = null;
                if (!secure && insecureServer == server) insecureServer = null;
            }
        }
    }

    @SuppressLint("MissingPermission")
    private void handleAcceptedClient(BluetoothSocket socket, int requestGen) {
        if (!listening || generation != requestGen) {
            closeQuietly(socket);
            return;
        }
        BluetoothDevice remote = socket.getRemoteDevice();
        if (remote == null || remote.getBondState() != BluetoothDevice.BOND_BONDED) {
            Log.w(TAG, "Rejected unbonded bulk SPP connection");
            closeQuietly(socket);
            return;
        }
        Thread worker = new Thread(() -> {
            BluetoothSocket prev = activeClientSocket;
            activeClientSocket = socket;
            closeQuietly(prev);
            try {
                InputStream in = new BufferedInputStream(socket.getInputStream(), 1024);
                OutputStream out = new BufferedOutputStream(socket.getOutputStream(), 16 * 1024);
                serveStream(in, out, apkProvider, carControlBusy, callbacks, WatchBulkSppRelay::sleepQuietly);
            } catch (IOException | RuntimeException err) {
                String msg = err.getMessage() == null ? "io_error" : err.getMessage();
                callbacks.onRelayFailed(msg);
            } finally {
                if (activeClientSocket == socket) {
                    activeClientSocket = null;
                }
                closeQuietly(socket);
            }
        }, "WatchBulkSppStream");
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * Pure-stream server execution matching {@code WatchBulkSppProtocol} on the watch side.
     */
    static void serveStream(InputStream rawIn,
                            OutputStream rawOut,
                            CachedApkProvider apkProvider,
                            BooleanSupplier carControlBusy,
                            RelayCallbacks callbacks,
                            LongConsumer yieldSleeper) throws IOException {
        RelayCallbacks cb = callbacks == null ? new RelayCallbacks() {} : callbacks;
        LongConsumer sleeper = yieldSleeper == null ? WatchBulkSppRelay::sleepQuietly : yieldSleeper;

        HelloRequest hello = readHelloRequest(rawIn);
        CachedApk apk = apkProvider == null ? null : apkProvider.resolve(hello.targetVersionCode);
        if (apk == null || apk.file == null || !apk.file.isFile()) {
            writeHelloError(rawOut, ERR_NOT_CACHED);
            cb.onRelayFailed("not_cached");
            return;
        }
        long actualLength = apk.file.length();
        if (actualLength < MIN_APK_BYTES || actualLength > MAX_APK_BYTES) {
            writeHelloError(rawOut, ERR_NOT_CACHED);
            cb.onRelayFailed("invalid_cached_size");
            return;
        }
        if (apk.versionCode > 0L && hello.targetVersionCode > 0 && apk.versionCode != hello.targetVersionCode) {
            writeHelloError(rawOut, ERR_VERSION_MISMATCH);
            cb.onRelayFailed("version_mismatch");
            return;
        }
        int totalBytes = (int) actualLength;
        if (hello.resumeOffset < 0L || hello.resumeOffset > totalBytes) {
            writeHelloError(rawOut, ERR_INVALID_OFFSET);
            cb.onRelayFailed("invalid_offset");
            return;
        }

        writeHelloReady(rawOut, totalBytes, hello.resumeOffset);
        cb.onRelayStarted(apk, hello.resumeOffset, totalBytes);

        if (hello.resumeOffset == totalBytes) {
            cb.onRelayCompleted(apk, totalBytes);
            return;
        }

        int sentOffset = (int) hello.resumeOffset;
        int framesInWindow = 0;
        byte[] buffer = new byte[CHUNK_BYTES];

        try (RandomAccessFile raf = new RandomAccessFile(apk.file, "r")) {
            if (sentOffset > 0) {
                raf.seek(sentOffset);
            }
            while (sentOffset < totalBytes) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new IOException("relay_interrupted");
                }
                if (carControlBusy != null && carControlBusy.getAsBoolean()) {
                    sleeper.accept(CAR_CONTROL_YIELD_MS);
                }
                int toRead = Math.min(CHUNK_BYTES, totalBytes - sentOffset);
                int read = raf.read(buffer, 0, toRead);
                if (read <= 0) {
                    throw new EOFException("Unexpected EOF reading cached watch APK");
                }
                writeChunkFrame(rawOut, sentOffset, buffer, 0, read);
                sentOffset += read;
                framesInWindow++;

                if (framesInWindow >= WINDOW_FRAMES || sentOffset == totalBytes) {
                    rawOut.flush();
                    AckFrame ack = readAck(rawIn);
                    if (!ack.ok || ack.offset != sentOffset) {
                        throw new IOException("Watch reported NACK at offset " + ack.offset);
                    }
                    framesInWindow = 0;
                    cb.onRelayProgress(apk, sentOffset, totalBytes);
                }
            }
        }
        cb.onRelayCompleted(apk, totalBytes);
    }

    static HelloRequest readHelloRequest(InputStream rawIn) throws IOException {
        DataInputStream in = new DataInputStream(rawIn);
        int magic = in.readInt();
        if (magic != MAGIC_HELLO) {
            throw new IOException("Unexpected SPP hello magic: 0x" + Integer.toHexString(magic));
        }
        int vc = in.readInt();
        long offset = in.readLong();
        if (vc <= 0 || offset < 0L || offset > MAX_APK_BYTES) {
            throw new IOException("Invalid SPP hello payload");
        }
        return new HelloRequest(vc, offset);
    }

    static void writeHelloReady(OutputStream rawOut, int totalBytes, long acceptedOffset) throws IOException {
        DataOutputStream out = new DataOutputStream(rawOut);
        out.writeInt(MAGIC_HELLO);
        out.writeInt(totalBytes);
        out.writeLong(acceptedOffset);
        out.flush();
    }

    static void writeHelloError(OutputStream rawOut, int errorCode) throws IOException {
        DataOutputStream out = new DataOutputStream(rawOut);
        out.writeInt(MAGIC_ERR);
        out.writeInt(errorCode);
        out.writeLong(0L);
        out.flush();
    }

    static int computeChunkCrc32(int offset, int length, byte[] buffer, int bufOffset) {
        CRC32 crc = new CRC32();
        byte[] header = ByteBuffer.allocate(6).putInt(offset).putShort((short) length).array();
        crc.update(header, 0, header.length);
        if (length > 0) {
            crc.update(buffer, bufOffset, length);
        }
        return (int) crc.getValue();
    }

    static void writeChunkFrame(OutputStream rawOut, int offset, byte[] buffer, int bufOffset, int length)
            throws IOException {
        if (offset < 0 || length < 0 || length > CHUNK_BYTES) {
            throw new IOException("Invalid SPP chunk bounds");
        }
        int crc = computeChunkCrc32(offset, length, buffer, bufOffset);
        DataOutputStream out = new DataOutputStream(rawOut);
        out.writeInt(offset);
        out.writeShort(length & 0xFFFF);
        out.writeInt(crc);
        if (length > 0) {
            out.write(buffer, bufOffset, length);
        }
    }

    static AckFrame readAck(InputStream rawIn) throws IOException {
        DataInputStream in = new DataInputStream(rawIn);
        int magic = in.readInt();
        long offset = in.readLong();
        if (magic == MAGIC_ACK) {
            return new AckFrame(true, offset);
        }
        if (magic == MAGIC_ERR) {
            return new AckFrame(false, offset);
        }
        throw new EOFException("Invalid SPP ACK magic: 0x" + Integer.toHexString(magic));
    }

    private BluetoothAdapter adapter() {
        BluetoothManager manager = context == null ? null : context.getSystemService(BluetoothManager.class);
        return manager == null ? null : manager.getAdapter();
    }

    private boolean hasBluetoothPermission() {
        return context != null && (Build.VERSION.SDK_INT < 31
                || context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                        == PackageManager.PERMISSION_GRANTED);
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (IOException ignored) {
        }
    }
}
