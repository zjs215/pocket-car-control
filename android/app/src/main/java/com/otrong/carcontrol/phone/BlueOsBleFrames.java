package com.otrong.carcontrol.phone;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Default-MTU (20-byte ATT payload) BLE GATT mailbox wire format shared with BlueOS watch RPKs.
 *
 * <p>Uses a single Read/Write GATT characteristic without relying on MTU negotiation or
 * {@code notifyCharacteristicChanged}, matching physical BlueOS 3.0 watch stack behavior.
 */
final class BlueOsBleFrames {
    static final UUID SERVICE_UUID = UUID.fromString("c7a45200-6b3e-4d91-a812-5f0e9c3d4b10");
    static final UUID MAILBOX_UUID = UUID.fromString("c7a45201-6b3e-4d91-a812-5f0e9c3d4b10");

    static final int PROTOCOL_VERSION = 1;
    static final int MAX_ATT_BYTES = 20;
    static final int HEADER_BYTES = 4;
    static final int MAX_CHUNK_DATA = 16;
    static final int CRC_BYTES = 2;
    static final int MAX_MESSAGE_BYTES = BandMessage.MAX_BYTES;
    static final int MAX_CHUNKS = 129;

    static final int TYPE_WATCH_IDLE = 0xB0;
    static final int TYPE_WATCH_CHUNK = 0xB1;
    static final int TYPE_PHONE_CURSOR = 0xB2;
    static final int TYPE_PHONE_CHUNK = 0xB3;
    static final int TYPE_PHONE_RESET = 0xB4;
    static final int TYPE_WATCH_BYE = 0xBF;

    static final int CURSOR_DONE = 0xFF;

    static final int RX_IDLE = 0x00;
    static final int RX_PARTIAL = 0x01;
    static final int RX_DELIVERED = 0x02;
    static final int RX_CRC_ERROR = 0xEE;

    private static final byte[] MAGIC_TAG = {'P', 'C', 'C', '1'};

    private BlueOsBleFrames() {}

    static int crc16Ccitt(byte[] bytes, int offset, int length) {
        int crc = 0xFFFF;
        int end = offset + length;
        for (int i = offset; i < end; i++) {
            crc ^= (bytes[i] & 0xFF) << 8;
            for (int bit = 0; bit < 8; bit++) {
                if ((crc & 0x8000) != 0) crc = ((crc << 1) ^ 0x1021) & 0xFFFF;
                else crc = (crc << 1) & 0xFFFF;
            }
        }
        return crc & 0xFFFF;
    }

    static byte[] buildIdleFrame(int rxState, int lastRxMsgId) {
        return new byte[]{
                (byte) TYPE_WATCH_IDLE,
                (byte) PROTOCOL_VERSION,
                (byte) (rxState & 0xFF),
                (byte) (lastRxMsgId & 0xFF),
                MAGIC_TAG[0], MAGIC_TAG[1], MAGIC_TAG[2], MAGIC_TAG[3]
        };
    }

    static byte[] buildByeFrame() {
        return new byte[]{
                (byte) TYPE_WATCH_BYE,
                (byte) PROTOCOL_VERSION,
                0,
                0,
                MAGIC_TAG[0], MAGIC_TAG[1], MAGIC_TAG[2], MAGIC_TAG[3]
        };
    }

    static byte[] buildPhoneCursorFrame(int msgId, int cursorOrDone) {
        if ((msgId & 0xFF) == 0) throw new IllegalArgumentException("msgId must be 1..255");
        return new byte[]{
                (byte) TYPE_PHONE_CURSOR,
                (byte) (msgId & 0xFF),
                (byte) (cursorOrDone & 0xFF),
                0
        };
    }

    static byte[] buildPhoneResetFrame() {
        return new byte[]{(byte) TYPE_PHONE_RESET, (byte) PROTOCOL_VERSION, 0, 0};
    }

    static List<byte[]> packetizePhoneMessage(int msgId, String text) {
        return packetize(TYPE_PHONE_CHUNK, msgId, text);
    }

    static List<byte[]> packetize(int typeByte, int msgId, String text) {
        if (typeByte != TYPE_WATCH_CHUNK && typeByte != TYPE_PHONE_CHUNK) {
            throw new IllegalArgumentException("Unsupported chunk frame type");
        }
        int id = msgId & 0xFF;
        if (id < 1) throw new IllegalArgumentException("msgId must be 1..255");
        if (text == null) throw new IllegalArgumentException("text must not be null");
        byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        if (payload.length == 0 || payload.length > MAX_MESSAGE_BYTES) {
            throw new IllegalArgumentException("Payload size out of bounds: " + payload.length);
        }
        int crc = crc16Ccitt(payload, 0, payload.length);
        byte[] framed = Arrays.copyOf(payload, payload.length + CRC_BYTES);
        framed[payload.length] = (byte) ((crc >>> 8) & 0xFF);
        framed[payload.length + 1] = (byte) (crc & 0xFF);

        int totalChunks = (framed.length + MAX_CHUNK_DATA - 1) / MAX_CHUNK_DATA;
        List<byte[]> chunks = new ArrayList<>(totalChunks);
        for (int index = 0; index < totalChunks; index++) {
            int start = index * MAX_CHUNK_DATA;
            int end = Math.min(framed.length, start + MAX_CHUNK_DATA);
            int sliceLen = end - start;
            byte[] packet = new byte[HEADER_BYTES + sliceLen];
            packet[0] = (byte) typeByte;
            packet[1] = (byte) id;
            packet[2] = (byte) index;
            packet[3] = (byte) totalChunks;
            System.arraycopy(framed, start, packet, HEADER_BYTES, sliceLen);
            chunks.add(packet);
        }
        return List.copyOf(chunks);
    }

    sealed interface ParsedFrame permits StatusFrame, ChunkFrame, CursorFrame, ResetFrame {}

    record StatusFrame(int type, int rxState, int lastRxMsgId) implements ParsedFrame {
        boolean isBye() { return type == TYPE_WATCH_BYE; }
    }

    record ChunkFrame(int type, int msgId, int index, int total, byte[] data) implements ParsedFrame {}

    record CursorFrame(int msgId, int cursor) implements ParsedFrame {}

    record ResetFrame(int version) implements ParsedFrame {}

    static ParsedFrame parse(byte[] bytes) {
        if (bytes == null || bytes.length < HEADER_BYTES || bytes.length > MAX_ATT_BYTES) return null;
        int type = bytes[0] & 0xFF;
        if (type == TYPE_WATCH_IDLE || type == TYPE_WATCH_BYE) {
            if (bytes.length != 8 || (bytes[1] & 0xFF) != PROTOCOL_VERSION) return null;
            for (int i = 0; i < MAGIC_TAG.length; i++) {
                if (bytes[4 + i] != MAGIC_TAG[i]) return null;
            }
            return new StatusFrame(type, bytes[2] & 0xFF, bytes[3] & 0xFF);
        }
        if (type == TYPE_PHONE_CURSOR) {
            int msgId = bytes[1] & 0xFF;
            int cursor = bytes[2] & 0xFF;
            if (bytes.length != 4 || msgId == 0 || (cursor != CURSOR_DONE && cursor >= MAX_CHUNKS)) return null;
            return new CursorFrame(msgId, cursor);
        }
        if (type == TYPE_PHONE_RESET) {
            if (bytes.length != 4 || (bytes[1] & 0xFF) != PROTOCOL_VERSION) return null;
            return new ResetFrame(bytes[1] & 0xFF);
        }
        if (type == TYPE_WATCH_CHUNK || type == TYPE_PHONE_CHUNK) {
            int msgId = bytes[1] & 0xFF;
            int index = bytes[2] & 0xFF;
            int total = bytes[3] & 0xFF;
            int dataLen = bytes.length - HEADER_BYTES;
            if (msgId == 0 || total < 1 || total > MAX_CHUNKS || index >= total || dataLen < 1) return null;
            if (index < total - 1 && dataLen != MAX_CHUNK_DATA) return null;
            return new ChunkFrame(type, msgId, index, total, Arrays.copyOfRange(bytes, HEADER_BYTES, bytes.length));
        }
        return null;
    }

    static boolean isLikelyBlueOsWatchName(String rawName) {
        if (rawName == null) return false;
        String lower = rawName.trim().toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) return false;
        return lower.contains("vivo watch")
                || lower.contains("iqoo watch")
                || lower.contains("blueos")
                || (lower.startsWith("watch gt") && !lower.contains("huawei"));
    }

    /** Reassembles {@link #TYPE_WATCH_CHUNK} packets read by the Android GATT Central. */
    static final class WatchRxAssembler {
        enum Status { IDLE, BYE, NEED_CHUNK, COMPLETE, CORRUPT, INVALID }

        record Step(Status status, int msgId, int nextCursor, byte[] payload) {}

        private int activeMsgId;
        private int activeTotal;
        private byte[][] parts;

        void reset() {
            activeMsgId = 0;
            activeTotal = 0;
            parts = null;
        }

        Step onReadPacket(byte[] raw) {
            ParsedFrame frame = parse(raw);
            if (frame == null) return new Step(Status.INVALID, 0, 0, null);
            if (frame instanceof StatusFrame status) {
                reset();
                return new Step(status.isBye() ? Status.BYE : Status.IDLE, 0, 0, null);
            }
            if (!(frame instanceof ChunkFrame chunk) || chunk.type() != TYPE_WATCH_CHUNK) {
                return new Step(Status.INVALID, 0, 0, null);
            }
            if (chunk.msgId() != activeMsgId || chunk.total() != activeTotal || parts == null) {
                activeMsgId = chunk.msgId();
                activeTotal = chunk.total();
                parts = new byte[activeTotal][];
            }
            parts[chunk.index()] = chunk.data();
            int nextMissing = -1;
            for (int i = 0; i < activeTotal; i++) {
                if (parts[i] == null) {
                    nextMissing = i;
                    break;
                }
            }
            if (nextMissing != -1) {
                return new Step(Status.NEED_CHUNK, activeMsgId, nextMissing, null);
            }

            int totalBytes = 0;
            for (byte[] part : parts) totalBytes += part.length;
            int msgId = activeMsgId;
            if (totalBytes <= CRC_BYTES || totalBytes > MAX_MESSAGE_BYTES + CRC_BYTES) {
                reset();
                return new Step(Status.CORRUPT, msgId, CURSOR_DONE, null);
            }
            byte[] merged = new byte[totalBytes];
            int offset = 0;
            for (byte[] part : parts) {
                System.arraycopy(part, 0, merged, offset, part.length);
                offset += part.length;
            }
            reset();
            int payloadLen = totalBytes - CRC_BYTES;
            int expectedCrc = ((merged[payloadLen] & 0xFF) << 8) | (merged[payloadLen + 1] & 0xFF);
            int actualCrc = crc16Ccitt(merged, 0, payloadLen);
            if (expectedCrc != actualCrc) {
                return new Step(Status.CORRUPT, msgId, CURSOR_DONE, null);
            }
            byte[] payload = Arrays.copyOf(merged, payloadLen);
            if (!isValidUtf8(payload)) {
                return new Step(Status.CORRUPT, msgId, CURSOR_DONE, null);
            }
            return new Step(Status.COMPLETE, msgId, CURSOR_DONE, payload);
        }

        private static boolean isValidUtf8(byte[] bytes) {
            try {
                StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(java.nio.ByteBuffer.wrap(bytes));
                return true;
            } catch (CharacterCodingException invalid) {
                return false;
            }
        }
    }
}
