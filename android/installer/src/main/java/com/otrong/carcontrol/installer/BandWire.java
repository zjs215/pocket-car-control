package com.otrong.carcontrol.installer;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Supports both Vela SPP V2 frames (0xA5 0xA5 + CRC16, adapted from minstall under MIT) and
 * Xiaomi SPP V1 frames (0xBA 0xDC 0xFE ... 0xEF, used by Xiaomi Smart Band 8 Pro and REDMI Watch 4).
 */
final class BandWire implements AutoCloseable {
    enum Mode { V2, V1 }

    static final int NAK = 0;
    static final int ACK = 1;
    static final int SESSION = 2;
    static final int DATA = 3;
    static final int V1_PACKET = 4;

    static final int V1_CHANNEL_DEVICE = 1;
    static final int V1_CHANNEL_COMMAND = 2;
    static final int V1_CHANNEL_MASS = 5;
    static final int V1_ENCRYPTED = 1;
    static final int V1_PLAIN = 2;

    private static final int PREAMBLE = 0xa5;
    private static final int V1_PREAMBLE_0 = 0xba;
    private static final int V1_PREAMBLE_1 = 0xdc;
    private static final int V1_PREAMBLE_2 = 0xfe;
    private static final int V1_EPILOGUE = 0xef;
    private static final int V1_FLAGS_DEFAULT = 0x80;
    private static final int V1_OPCODE_DEFAULT = 2;
    private static final byte[] EMPTY = new byte[0];

    record Frame(int type, int sequence, boolean fast, int channel, int dataType, byte[] payload) {
        Frame(int type, int sequence, boolean fast, byte[] payload) {
            this(type, sequence, fast, 0, 0, payload);
        }
    }

    private final OutputStream output;
    private final BandDiagnostics.Trace trace;
    private final ArrayBlockingQueue<Frame> incoming = new ArrayBlockingQueue<>(128);
    private final Thread reader;
    private volatile Mode mode;
    private volatile IOException readFailure;
    private volatile boolean closed;
    private boolean collecting = true;

    BandWire(InputStream input, OutputStream output) {
        this(input, output, Mode.V2, BandDiagnostics.Trace.OFF);
    }

    BandWire(InputStream input, OutputStream output, BandDiagnostics.Trace trace) {
        this(input, output, Mode.V2, trace);
    }

    BandWire(InputStream input, OutputStream output, Mode initialMode, BandDiagnostics.Trace trace) {
        this.output = output;
        this.mode = initialMode == null ? Mode.V2 : initialMode;
        this.trace = trace;
        DataInputStream stream = new DataInputStream(new BufferedInputStream(input));
        reader = new Thread(() -> readFrames(stream), "Vela RFCOMM reader");
        reader.setDaemon(true);
        reader.start();
    }

    Mode mode() {
        return mode;
    }

    void setMode(Mode next) {
        Mode resolved = next == null ? Mode.V2 : next;
        synchronized (incoming) {
            if (this.mode != resolved) {
                this.mode = resolved;
                incoming.clear();
                trace.event("wire.mode", "mode", resolved);
            }
        }
    }

    synchronized void write(byte[] bytes) throws IOException {
        try {
            output.write(bytes);
            output.flush();
        } catch (IOException error) {
            boolean v2Framed = bytes.length >= 8
                    && (bytes[0] & 0xff) == PREAMBLE && (bytes[1] & 0xff) == PREAMBLE;
            boolean v1Framed = bytes.length >= 11
                    && (bytes[0] & 0xff) == V1_PREAMBLE_0
                    && (bytes[1] & 0xff) == V1_PREAMBLE_1
                    && (bytes[2] & 0xff) == V1_PREAMBLE_2;
            int type = v2Framed ? (bytes[2] & 0x0f) : v1Framed ? V1_PACKET : -1;
            int seq = v2Framed ? (bytes[3] & 0xff) : v1Framed ? (bytes[8] & 0xff) : -1;
            trace.failure("wire.write_failed", error, "bytes", bytes.length, "local_close", closed,
                    "mode", mode, "type", type, "seq", seq);
            throw error;
        }
    }

    Frame pollImmediate() {
        return incoming.poll();
    }

    Frame receive(long deadline) throws IOException, InterruptedException {
        while (true) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) throw new SocketTimeoutException();
            Frame frame = incoming.poll(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(200)),
                    TimeUnit.NANOSECONDS);
            if (frame != null) return frame;
            if (readFailure != null) throw readFailure;
            if (closed) throw new IOException("Bluetooth session closed");
        }
    }

    private void readFrames(DataInputStream stream) {
        int lastType = -1;
        int lastSeq = -1;
        int received = 0;
        try {
            while (!closed) {
                Frame frame = decodeDynamic(stream);
                lastType = frame.type();
                lastSeq = frame.sequence();
                received++;
                if (frame.type() == SESSION && frame.payload().length > 0) {
                    trace.event("wire.session_command", "command", frame.payload()[0] & 0xff, "seq", frame.sequence());
                }
                if (frame.type() == DATA && !frame.fast()) write(encode(ACK, frame.sequence(), EMPTY));
                synchronized (incoming) {
                    if (!collecting) {
                        if (frame.type() == DATA || frame.type() == V1_PACKET) {
                            trace.event("wire.idle_data", "seq", frame.sequence(), "bytes", frame.payload().length);
                        }
                    } else if (!incoming.offer(frame)) {
                        throw new IOException("Too many Bluetooth replies");
                    }
                }
            }
        } catch (IOException error) {
            if (!closed) trace.failure("wire.read_failed", error, "received_frames", received,
                    "mode", mode, "last_type", lastType, "last_seq", lastSeq);
            readFailure = error;
        }
    }

    private Frame decodeDynamic(DataInputStream stream) throws IOException {
        int b0 = -1;
        int b1 = -1;
        while (true) {
            int b2 = stream.readUnsignedByte();
            if (mode == Mode.V1) {
                if (b0 == V1_PREAMBLE_0 && b1 == V1_PREAMBLE_1 && b2 == V1_PREAMBLE_2) {
                    Frame v1 = decodeV1Body(stream, trace);
                    if (v1 != null) return v1;
                    b0 = -1;
                    b1 = -1;
                    continue;
                }
            } else {
                if (b1 == PREAMBLE && b2 == PREAMBLE) {
                    Frame v2 = decodeV2Body(stream, trace);
                    if (v2 != null) return v2;
                    b0 = -1;
                    b1 = -1;
                    continue;
                }
            }
            b0 = b1;
            b1 = b2;
        }
    }

    void collectReplies(boolean enabled) {
        synchronized (incoming) {
            if (collecting != enabled) incoming.clear();
            collecting = enabled;
        }
    }

    boolean isOpen() {
        return !closed && readFailure == null;
    }

    @Override
    public void close() {
        // The caller owns the socket and closes it to wake any blocking read.
        closed = true;
        incoming.clear();
        reader.interrupt();
    }

    static byte[] encode(int type, int sequence, byte[] payload) {
        if (payload.length > 0xffff) throw new IllegalArgumentException("Vela frame too large");
        return ByteBuffer.allocate(8 + payload.length).order(ByteOrder.LITTLE_ENDIAN)
                .put((byte) PREAMBLE).put((byte) PREAMBLE)
                .put((byte) type).put((byte) sequence)
                .putShort((short) payload.length).putShort((short) crc16(payload))
                .put(payload).array();
    }

    static byte[] encodeV1(int channel, int sequence, int dataType, byte[] payload) {
        if (payload.length + 3 > 0xffff) throw new IllegalArgumentException("Xiaomi SPP V1 frame too large");
        return ByteBuffer.allocate(11 + payload.length).order(ByteOrder.LITTLE_ENDIAN)
                .put((byte) V1_PREAMBLE_0).put((byte) V1_PREAMBLE_1).put((byte) V1_PREAMBLE_2)
                .put((byte) (channel & 0x0f))
                .put((byte) V1_FLAGS_DEFAULT)
                .putShort((short) (payload.length + 3))
                .put((byte) V1_OPCODE_DEFAULT)
                .put((byte) (sequence & 0xff))
                .put((byte) (dataType & 0xff))
                .put(payload)
                .put((byte) V1_EPILOGUE)
                .array();
    }

    static Frame decode(DataInputStream stream) throws IOException {
        return decode(stream, BandDiagnostics.Trace.OFF);
    }

    private static Frame decode(DataInputStream stream, BandDiagnostics.Trace trace) throws IOException {
        while (true) {
            int previous = -1;
            int next = stream.readUnsignedByte();
            while (previous != PREAMBLE || next != PREAMBLE) {
                previous = next;
                next = stream.readUnsignedByte();
            }
            Frame frame = decodeV2Body(stream, trace);
            if (frame != null) return frame;
        }
    }

    static Frame decodeV1(DataInputStream stream) throws IOException {
        while (true) {
            int b0 = -1;
            int b1 = -1;
            int b2 = stream.readUnsignedByte();
            while (b0 != V1_PREAMBLE_0 || b1 != V1_PREAMBLE_1 || b2 != V1_PREAMBLE_2) {
                b0 = b1;
                b1 = b2;
                b2 = stream.readUnsignedByte();
            }
            Frame frame = decodeV1Body(stream, BandDiagnostics.Trace.OFF);
            if (frame != null) return frame;
        }
    }

    private static Frame decodeV2Body(DataInputStream stream, BandDiagnostics.Trace trace) throws IOException {
        int flags = stream.readUnsignedByte();
        int type = flags & 0x0f;
        int sequence = stream.readUnsignedByte();
        int length = readUnsignedShortLe(stream);
        int expectedCrc = readUnsignedShortLe(stream);
        byte[] payload = new byte[length];
        stream.readFully(payload);
        if (crc16(payload) == expectedCrc) return new Frame(type, sequence, (flags & 0x10) != 0, payload);
        trace.event("wire.bad_crc", "type", type, "seq", sequence, "bytes", length);
        return null;
    }

    private static Frame decodeV1Body(DataInputStream stream, BandDiagnostics.Trace trace) throws IOException {
        int rawChannel = stream.readUnsignedByte();
        int channel = (rawChannel & 0xf0) == 0 ? (rawChannel & 0x0f) : 0x0f;
        stream.readUnsignedByte(); // flags
        int lengthWithHeader = readUnsignedShortLe(stream);
        if (lengthWithHeader < 3) {
            trace.event("wire.v1_bad_len", "length", lengthWithHeader);
            return null;
        }
        stream.readUnsignedByte(); // opCode
        int sequence = stream.readUnsignedByte();
        int dataType = stream.readUnsignedByte();
        byte[] payload = new byte[lengthWithHeader - 3];
        stream.readFully(payload);
        int epilogue = stream.readUnsignedByte();
        if (epilogue == V1_EPILOGUE) {
            return new Frame(V1_PACKET, sequence, true, channel, dataType, payload);
        }
        trace.event("wire.v1_bad_epilogue", "channel", channel, "seq", sequence, "epilogue", epilogue);
        return null;
    }

    private static int readUnsignedShortLe(DataInputStream stream) throws IOException {
        return stream.readUnsignedByte() | (stream.readUnsignedByte() << 8);
    }

    static int crc16(byte[] payload) {
        int crc = 0;
        for (byte value : payload) {
            crc ^= value & 0xff;
            for (int bit = 0; bit < 8; bit++) {
                crc = (crc >>> 1) ^ ((crc & 1) == 0 ? 0 : 0xa001);
            }
        }
        return crc;
    }
}
