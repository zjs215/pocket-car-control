package com.otrong.carcontrol.watch;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.UUID;
import java.util.zip.CRC32;

/**
 * Pure Java 8 compatible binary framing protocol for streaming {@code wrist-car-control-watch.apk}
 * over a dedicated on-demand Bluetooth Classic RFCOMM socket without touching the primary
 * 2048-byte JSON control channel ({@code WatchFraming}).
 */
final class WatchBulkSppProtocol {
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

    static final class HelloRequest {
        final int targetVersionCode;
        final long resumeOffset;

        HelloRequest(int targetVersionCode, long resumeOffset) {
            this.targetVersionCode = targetVersionCode;
            this.resumeOffset = resumeOffset;
        }
    }

    static final class HelloResponse {
        final boolean ok;
        final int totalBytesOrError;
        final long acceptedOffset;

        HelloResponse(boolean ok, int totalBytesOrError, long acceptedOffset) {
            this.ok = ok;
            this.totalBytesOrError = totalBytesOrError;
            this.acceptedOffset = acceptedOffset;
        }
    }

    static final class ChunkFrame {
        final int offset;
        final int length;
        final boolean eof;

        ChunkFrame(int offset, int length, boolean eof) {
            this.offset = offset;
            this.length = length;
            this.eof = eof;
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

    private WatchBulkSppProtocol() {}

    static void writeHelloRequest(OutputStream rawOut, int targetVersionCode, long resumeOffset) throws IOException {
        if (targetVersionCode <= 0 || resumeOffset < 0L) {
            throw new IOException("Invalid SPP hello parameters");
        }
        DataOutputStream out = new DataOutputStream(rawOut);
        out.writeInt(MAGIC_HELLO);
        out.writeInt(targetVersionCode);
        out.writeLong(resumeOffset);
        out.flush();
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

    static HelloResponse readHelloResponse(InputStream rawIn) throws IOException {
        DataInputStream in = new DataInputStream(rawIn);
        int magic = in.readInt();
        int value = in.readInt();
        long offset = in.readLong();
        if (magic == MAGIC_HELLO) {
            if (value < MIN_APK_BYTES || value > MAX_APK_BYTES || offset < 0L || offset > value) {
                throw new IOException("Out-of-bounds APK length or offset in SPP response");
            }
            return new HelloResponse(true, value, offset);
        }
        if (magic == MAGIC_ERR) {
            return new HelloResponse(false, value, 0L);
        }
        throw new IOException("Invalid SPP response magic: 0x" + Integer.toHexString(magic));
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

    static ChunkFrame readChunkFrame(InputStream rawIn, byte[] destBuffer) throws IOException {
        if (destBuffer.length < CHUNK_BYTES) {
            throw new IllegalArgumentException("Destination buffer smaller than CHUNK_BYTES");
        }
        DataInputStream in = new DataInputStream(rawIn);
        int offset = in.readInt();
        int length = in.readUnsignedShort();
        int expectedCrc = in.readInt();
        if (offset < 0 || offset > MAX_APK_BYTES || length > CHUNK_BYTES) {
            throw new IOException("SPP chunk frame out of bounds");
        }
        if (length > 0) {
            in.readFully(destBuffer, 0, length);
        }
        int actualCrc = computeChunkCrc32(offset, length, destBuffer, 0);
        if (actualCrc != expectedCrc) {
            throw new CrcMismatchException(offset);
        }
        return new ChunkFrame(offset, length, length == 0);
    }

    static void writeAck(OutputStream rawOut, boolean ok, long offset) throws IOException {
        DataOutputStream out = new DataOutputStream(rawOut);
        out.writeInt(ok ? MAGIC_ACK : MAGIC_ERR);
        out.writeLong(offset);
        out.flush();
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

    static final class CrcMismatchException extends IOException {
        final int failedOffset;

        CrcMismatchException(int failedOffset) {
            super("SPP chunk CRC32 mismatch at offset " + failedOffset);
            this.failedOffset = failedOffset;
        }
    }
}
