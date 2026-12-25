package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.protocol.WatchFraming;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Transparent 1 KB framing codec for Huawei Wear Engine {@code MESSAGE_TYPE_DATA} P2P payloads.
 *
 * <p>Wear Engine enforces a hard 1,024-byte ceiling per P2P data packet, whereas {@link BandMessage}
 * frames (including multi-vehicle rosters and 5-slot dial profiles) reach up to
 * {@link WatchFraming#MAX_FRAME_BYTES} (2,048 bytes). Messages up to {@link #MAX_DIRECT_UTF8_BYTES}
 * pass through untouched in a single packet; larger messages are sliced along Java character
 * boundaries so every JSON chunk envelope remains strictly within {@link #MAX_ENVELOPE_UTF8_BYTES}.
 */
final class HuaweiFrameCodec {
    static final int WEAR_ENGINE_P2P_MAX_BYTES = 1024;
    static final int MAX_DIRECT_UTF8_BYTES = 900;
    static final int MAX_ENVELOPE_UTF8_BYTES = 980;
    static final int TARGET_SLICE_UTF8_BYTES = 780;
    static final int MAX_REASSEMBLED_UTF8_BYTES = WatchFraming.MAX_FRAME_BYTES * 2;
    static final int MAX_CHUNKS_PER_MESSAGE = 12;
    static final int MAX_INFLIGHT_ASSEMBLIES = 8;
    static final long ASSEMBLY_TTL_MS = 3_000L;

    static final String FIELD_MARKER = "_hwf";
    static final int PROTOCOL_MARKER = 1;
    static final String FIELD_MSG_ID = "m";
    static final String FIELD_INDEX = "i";
    static final String FIELD_TOTAL = "n";
    static final String FIELD_DATA = "d";

    private static final AtomicInteger SEQ = new AtomicInteger(1);

    private HuaweiFrameCodec() {}

    static List<byte[]> encodeOutbound(String text) {
        return encodeOutbound(text, nextMessageId());
    }

    static List<byte[]> encodeOutbound(String text, String messageId) {
        if (text == null || text.isEmpty()) return List.of();
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        if (utf8.length > MAX_REASSEMBLED_UTF8_BYTES) {
            throw new IllegalArgumentException("Payload exceeds Huawei P2P frame cap: " + utf8.length);
        }
        if (utf8.length <= MAX_DIRECT_UTF8_BYTES && !looksLikeChunkEnvelope(text)) {
            return List.of(utf8);
        }
        String msgId = (messageId == null || messageId.isBlank()) ? nextMessageId() : messageId.trim();
        List<String> slices = sliceByUtf8Budget(text, TARGET_SLICE_UTF8_BYTES);
        if (slices.size() > MAX_CHUNKS_PER_MESSAGE) {
            throw new IllegalArgumentException("Too many Huawei P2P chunks: " + slices.size());
        }
        List<byte[]> frames = new ArrayList<>(slices.size());
        int total = slices.size();
        for (int i = 0; i < total; i++) {
            try {
                String envelope = new JSONObject()
                        .put(FIELD_MARKER, PROTOCOL_MARKER)
                        .put(FIELD_MSG_ID, msgId)
                        .put(FIELD_INDEX, i)
                        .put(FIELD_TOTAL, total)
                        .put(FIELD_DATA, slices.get(i))
                        .toString();
                byte[] frameBytes = envelope.getBytes(StandardCharsets.UTF_8);
                if (frameBytes.length > MAX_ENVELOPE_UTF8_BYTES) {
                    throw new IllegalStateException("Chunk envelope exceeded safety limit: " + frameBytes.length);
                }
                frames.add(frameBytes);
            } catch (JSONException impossible) {
                throw new IllegalStateException("Failed to encode Huawei frame chunk", impossible);
            }
        }
        return List.copyOf(frames);
    }

    static List<String> sliceByUtf8Budget(String text, int maxSliceUtf8Bytes) {
        List<String> out = new ArrayList<>(4);
        int len = text.length();
        int start = 0;
        while (start < len) {
            int end = start;
            int bytes = 0;
            while (end < len) {
                char ch = text.charAt(end);
                int charBytes;
                int step = 1;
                if (ch <= 0x7F) {
                    // Escape expansion guard: '"' or '\' or control chars expand inside JSON strings.
                    charBytes = (ch == '"' || ch == '\\' || ch < 0x20) ? 6 : 1;
                } else if (ch <= 0x7FF) {
                    charBytes = 2;
                } else if (Character.isHighSurrogate(ch) && end + 1 < len && Character.isLowSurrogate(text.charAt(end + 1))) {
                    charBytes = 4;
                    step = 2;
                } else {
                    charBytes = 3;
                }
                if (bytes + charBytes > maxSliceUtf8Bytes && end > start) {
                    break;
                }
                bytes += charBytes;
                end += step;
            }
            out.add(text.substring(start, end));
            start = end;
        }
        return out;
    }

    private static boolean looksLikeChunkEnvelope(String text) {
        return text != null && text.contains("\"_hwf\"");
    }

    private static String nextMessageId() {
        int next = SEQ.getAndUpdate(v -> v >= 0xFFFFF ? 1 : v + 1);
        return Integer.toString(next, 36);
    }

    /**
     * Stateful per-transport inbound chunk reassembler with TTL expiration and bounded memory.
     */
    static final class Assembler {
        private static final class Partial {
            final int total;
            final String[] parts;
            int receivedCount;
            int accumulatedUtf8Bytes;
            long createdAtMs;

            Partial(int total, long createdAtMs) {
                this.total = total;
                this.parts = new String[total];
                this.createdAtMs = createdAtMs;
            }
        }

        private final Map<String, Partial> inflight = new LinkedHashMap<>();

        synchronized byte[] accept(byte[] packet, long nowMs) {
            if (packet == null || packet.length == 0 || packet.length > WEAR_ENGINE_P2P_MAX_BYTES * 2) {
                return null;
            }
            evictExpired(nowMs);
            String raw = new String(packet, StandardCharsets.UTF_8);
            if (!looksLikeChunkEnvelope(raw)) {
                return packet.length <= MAX_REASSEMBLED_UTF8_BYTES ? packet : null;
            }
            JSONObject obj;
            try {
                obj = new JSONObject(raw);
            } catch (JSONException malformed) {
                return null;
            }
            if (obj.optInt(FIELD_MARKER, 0) != PROTOCOL_MARKER) {
                return packet.length <= MAX_REASSEMBLED_UTF8_BYTES ? packet : null;
            }
            String msgId = obj.optString(FIELD_MSG_ID, "").trim();
            int index = obj.optInt(FIELD_INDEX, -1);
            int total = obj.optInt(FIELD_TOTAL, -1);
            if (msgId.isEmpty() || msgId.length() > 32
                    || total < 1 || total > MAX_CHUNKS_PER_MESSAGE
                    || index < 0 || index >= total
                    || !obj.has(FIELD_DATA)) {
                return null;
            }
            String slice = obj.optString(FIELD_DATA, "");
            int sliceBytes = slice.getBytes(StandardCharsets.UTF_8).length;
            if (total == 1) {
                return sliceBytes <= MAX_REASSEMBLED_UTF8_BYTES
                        ? slice.getBytes(StandardCharsets.UTF_8)
                        : null;
            }
            Partial partial = inflight.get(msgId);
            if (partial != null && partial.total != total) {
                inflight.remove(msgId);
                partial = null;
            }
            if (partial == null) {
                while (inflight.size() >= MAX_INFLIGHT_ASSEMBLIES) {
                    Iterator<String> oldest = inflight.keySet().iterator();
                    if (!oldest.hasNext()) break;
                    oldest.next();
                    oldest.remove();
                }
                partial = new Partial(total, nowMs);
                inflight.put(msgId, partial);
            }
            if (partial.parts[index] == null) {
                if (partial.accumulatedUtf8Bytes + sliceBytes > MAX_REASSEMBLED_UTF8_BYTES) {
                    inflight.remove(msgId);
                    return null;
                }
                partial.parts[index] = slice;
                partial.accumulatedUtf8Bytes += sliceBytes;
                partial.receivedCount++;
            }
            if (partial.receivedCount < partial.total) {
                return null;
            }
            inflight.remove(msgId);
            StringBuilder full = new StringBuilder(partial.accumulatedUtf8Bytes);
            for (String part : partial.parts) {
                if (part == null) return null;
                full.append(part);
            }
            byte[] joined = full.toString().getBytes(StandardCharsets.UTF_8);
            return joined.length <= MAX_REASSEMBLED_UTF8_BYTES ? joined : null;
        }

        synchronized int inflightCount() {
            return inflight.size();
        }

        synchronized void clear() {
            inflight.clear();
        }

        private void evictExpired(long nowMs) {
            Iterator<Map.Entry<String, Partial>> it = inflight.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, Partial> entry = it.next();
                if (nowMs >= entry.getValue().createdAtMs
                        && (nowMs - entry.getValue().createdAtMs) > ASSEMBLY_TTL_MS) {
                    it.remove();
                }
            }
        }
    }
}
