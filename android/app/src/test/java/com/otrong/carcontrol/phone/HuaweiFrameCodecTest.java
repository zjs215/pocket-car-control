package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class HuaweiFrameCodecTest {

    @Test
    public void smallUtf8PayloadsPassThroughInSingleDirectPacket() {
        String compact = "{\"id\":\"1\",\"type\":\"hello-reply\",\"phoneApp\":\"0.10.7\",\"brand\":\"GEELY\"}";
        List<byte[]> frames = HuaweiFrameCodec.encodeOutbound(compact);
        assertEquals(1, frames.size());
        assertEquals(compact, new String(frames.get(0), StandardCharsets.UTF_8));

        HuaweiFrameCodec.Assembler assembler = new HuaweiFrameCodec.Assembler();
        byte[] decoded = assembler.accept(frames.get(0), 1000L);
        assertNotNull(decoded);
        assertEquals(compact, new String(decoded, StandardCharsets.UTF_8));
        assertEquals(0, assembler.inflightCount());
    }

    @Test
    public void largeMultibyteAndEscapedPayloadsChunkWithinWearEngine1KbCeilingAndReassemble() throws Exception {
        StringBuilder roster = new StringBuilder();
        for (int i = 0; i < 36; i++) {
            roster.append("银河E5-第").append(i).append("台座驾\"带引号\\反斜杠\"\uD83D\uDE97|");
        }
        String original = new JSONObject()
                .put("id", "st_99")
                .put("type", "reply")
                .put("status", "ready")
                .put("vehicleName", "吉利银河 E5 探索+ 旗舰版")
                .put("notes", roster.toString())
                .toString();
        assertTrue(original.getBytes(StandardCharsets.UTF_8).length > HuaweiFrameCodec.MAX_DIRECT_UTF8_BYTES);

        List<byte[]> frames = HuaweiFrameCodec.encodeOutbound(original, "msg_42");
        assertTrue(frames.size() >= 2);
        for (byte[] frame : frames) {
            assertTrue("Every P2P packet must stay strictly under 1024B: " + frame.length,
                    frame.length <= HuaweiFrameCodec.MAX_ENVELOPE_UTF8_BYTES);
            assertTrue(frame.length < HuaweiFrameCodec.WEAR_ENGINE_P2P_MAX_BYTES);
        }

        // Deliver out-of-order + duplicate middle chunk to verify order-independent reassembly
        HuaweiFrameCodec.Assembler assembler = new HuaweiFrameCodec.Assembler();
        assertNull(assembler.accept(frames.get(frames.size() - 1), 2000L));
        assertEquals(1, assembler.inflightCount());
        // Duplicate delivery is idempotent
        assertNull(assembler.accept(frames.get(frames.size() - 1), 2010L));
        for (int i = 0; i < frames.size() - 2; i++) {
            assertNull(assembler.accept(frames.get(i), 2020L + i));
        }
        byte[] reassembled = assembler.accept(frames.get(frames.size() - 2), 2100L);
        assertNotNull(reassembled);
        assertEquals(original, new String(reassembled, StandardCharsets.UTF_8));
        assertEquals(0, assembler.inflightCount());
    }

    @Test
    public void smallPayloadContainingMarkerLiteralStillWrapsSafelyAndRoundTrips() {
        String tricky = "{\"note\":\"contains \\\"_hwf\\\" literal\"}";
        // Contains "_hwf" substring after escaping? Check direct literal:
        String withLiteralMarker = "{\"_hwf\":99,\"text\":\"user vehicle name\"}";
        List<byte[]> frames = HuaweiFrameCodec.encodeOutbound(withLiteralMarker, "wrap1");
        assertEquals(1, frames.size());
        HuaweiFrameCodec.Assembler assembler = new HuaweiFrameCodec.Assembler();
        byte[] out = assembler.accept(frames.get(0), 500L);
        assertNotNull(out);
        assertEquals(withLiteralMarker, new String(out, StandardCharsets.UTF_8));
        assertArrayEquals(tricky.getBytes(StandardCharsets.UTF_8),
                assembler.accept(HuaweiFrameCodec.encodeOutbound(tricky).get(0), 600L));
    }

    @Test
    public void evictsExpiredPartialAssembliesAfterTtl() {
        String large = "A".repeat(1600);
        List<byte[]> frames = HuaweiFrameCodec.encodeOutbound(large, "ttl_test");
        assertEquals(3, frames.size());

        HuaweiFrameCodec.Assembler assembler = new HuaweiFrameCodec.Assembler();
        assertNull(assembler.accept(frames.get(0), 1_000L));
        assertEquals(1, assembler.inflightCount());

        // Arrive after 3,000ms TTL -> previous partial assembly must be evicted
        String quick = "{\"id\":\"2\",\"type\":\"status\"}";
        byte[] quickOut = assembler.accept(quick.getBytes(StandardCharsets.UTF_8), 5_000L);
        assertNotNull(quickOut);
        assertEquals(0, assembler.inflightCount());
    }
}
