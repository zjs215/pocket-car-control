package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Stage S2 regression tests for vivo / iQOO BlueOS shared-pipe decompression:
 * 1. 4-way forward/backward compatible dynamic MTU negotiation (20B default <-> up to 244B ATT payload);
 * 2. Mixed-stride corruption rejection in WatchRxAssembler;
 * 3. Coexistence-aware adaptive idle polling and notify keepalive intervals.
 */
public final class BlueOsStage2DynamicMtuAndNotifyTest {

    @Test
    public void dynamicMtuFramingCutsAttRoundTripsOver90PercentAndPreserves4WayCompatibility() {
        assertEquals(20, BlueOsBleFrames.attBytesFromMtu(23));
        assertEquals(20, BlueOsBleFrames.attBytesFromMtu(20));
        assertEquals(182, BlueOsBleFrames.attBytesFromMtu(185));
        assertEquals(244, BlueOsBleFrames.attBytesFromMtu(247));
        assertEquals(244, BlueOsBleFrames.attBytesFromMtu(512));

        // Legacy 0-arg RESET encodes bytes[2] == 0; negotiated RESET encodes clamped ATT cap
        byte[] legacyReset = BlueOsBleFrames.buildPhoneResetFrame();
        assertArrayEquals(new byte[]{(byte) 0xB4, 1, 0, 0}, legacyReset);
        BlueOsBleFrames.ParsedFrame parsedLegacy = BlueOsBleFrames.parse(legacyReset);
        assertTrue(parsedLegacy instanceof BlueOsBleFrames.ResetFrame);
        assertEquals(0, ((BlueOsBleFrames.ResetFrame) parsedLegacy).requestedMaxAttBytes());

        byte[] mtuReset = BlueOsBleFrames.buildPhoneResetFrame(244);
        assertArrayEquals(new byte[]{(byte) 0xB4, 1, (byte) 244, 0}, mtuReset);
        BlueOsBleFrames.ParsedFrame parsedMtu = BlueOsBleFrames.parse(mtuReset);
        assertTrue(parsedMtu instanceof BlueOsBleFrames.ResetFrame);
        assertEquals(244, ((BlueOsBleFrames.ResetFrame) parsedMtu).requestedMaxAttBytes());

        // Phone TX stays locked at 20B until watch explicitly confirms dynamic MTU support
        assertEquals(20, BlueOsWatchLink.resolveEffectiveTxAttBytes(244, false));
        assertEquals(244, BlueOsWatchLink.resolveEffectiveTxAttBytes(244, true));
        assertEquals(182, BlueOsWatchLink.resolveEffectiveTxAttBytes(182, true));

        StringBuilder sb = new StringBuilder(1100);
        sb.append("{\"v\":1,\"id\":\"st_500\",\"type\":\"reply\",\"status\":\"ready\",\"note\":\"");
        for (int i = 0; i < 95; i++) {
            sb.append("蓝河车况同步_");
        }
        sb.append("\"}");
        String snapshotJson = sb.toString();

        List<byte[]> legacyChunks = BlueOsBleFrames.packetizePhoneMessage(15, snapshotJson);
        List<byte[]> upgradedChunks = BlueOsBleFrames.packetizePhoneMessage(15, snapshotJson, 244);
        assertTrue("Expected >= 100 chunks at 20B ATT", legacyChunks.size() >= 100);
        assertTrue("Expected >90% chunk reduction at 244B ATT",
                upgradedChunks.size() <= 8 && upgradedChunks.size() * 10 < legacyChunks.size());

        // Watch-to-phone large chunks reassemble cleanly and signal watchMtuNegotiated = true
        List<byte[]> watchLargeChunks = BlueOsBleFrames.packetize(
                BlueOsBleFrames.TYPE_WATCH_CHUNK, 21, snapshotJson, 244);
        BlueOsBleFrames.WatchRxAssembler rx = new BlueOsBleFrames.WatchRxAssembler();
        for (int i = 0; i < watchLargeChunks.size() - 1; i++) {
            BlueOsBleFrames.WatchRxAssembler.Step step = rx.onReadPacket(watchLargeChunks.get(i));
            assertEquals(BlueOsBleFrames.WatchRxAssembler.Status.NEED_CHUNK, step.status());
            assertTrue(step.watchMtuNegotiated());
            assertEquals(i + 1, step.nextCursor());
        }
        BlueOsBleFrames.WatchRxAssembler.Step done =
                rx.onReadPacket(watchLargeChunks.get(watchLargeChunks.size() - 1));
        assertEquals(BlueOsBleFrames.WatchRxAssembler.Status.COMPLETE, done.status());
        assertNotNull(done.payload());
        assertEquals(snapshotJson, new String(done.payload(), StandardCharsets.UTF_8));

        // IDLE frame carrying RX_MTU_NEGOTIATED_FLAG (0x40) also confirms dynamic MTU support
        BlueOsBleFrames.WatchRxAssembler.Step negotiatedIdle = rx.onReadPacket(
                BlueOsBleFrames.buildIdleFrame(
                        BlueOsBleFrames.RX_DELIVERED | BlueOsBleFrames.RX_MTU_NEGOTIATED_FLAG, 21));
        assertEquals(BlueOsBleFrames.WatchRxAssembler.Status.IDLE, negotiatedIdle.status());
        assertTrue(negotiatedIdle.watchMtuNegotiated());
        assertFalse(negotiatedIdle.watchStandby());

        // Legacy 20B watch IDLE without 0x40 keeps watchMtuNegotiated == false
        BlueOsBleFrames.WatchRxAssembler.Step legacyIdle = rx.onReadPacket(
                BlueOsBleFrames.buildIdleFrame(BlueOsBleFrames.RX_DELIVERED, 21));
        assertFalse(legacyIdle.watchMtuNegotiated());
    }

    @Test
    public void assemblerRejectsInconsistentNonFinalChunkStridesAndOversizedPackets() {
        BlueOsBleFrames.WatchRxAssembler rx = new BlueOsBleFrames.WatchRxAssembler();

        // Packet > 244 bytes is rejected
        assertEquals(BlueOsBleFrames.WatchRxAssembler.Status.INVALID,
                rx.onReadPacket(new byte[245]).status());

        // Chunk 0 with 100B data followed by non-final Chunk 1 with 60B data (total=3) is rejected
        byte[] chunk0 = new byte[4 + 100];
        chunk0[0] = (byte) BlueOsBleFrames.TYPE_WATCH_CHUNK;
        chunk0[1] = 9;
        chunk0[2] = 0;
        chunk0[3] = 3;
        assertEquals(BlueOsBleFrames.WatchRxAssembler.Status.NEED_CHUNK, rx.onReadPacket(chunk0).status());

        byte[] mismatchedChunk1 = new byte[4 + 60];
        mismatchedChunk1[0] = (byte) BlueOsBleFrames.TYPE_WATCH_CHUNK;
        mismatchedChunk1[1] = 9;
        mismatchedChunk1[2] = 1;
        mismatchedChunk1[3] = 3;
        assertEquals(BlueOsBleFrames.WatchRxAssembler.Status.INVALID, rx.onReadPacket(mismatchedChunk1).status());
    }

    @Test
    public void coexistenceIdlePollingWidensOnSharedVivoHealthLinkAndDropsToKeepaliveOnNotify() {
        // Fast interactive window stays 260ms regardless of coexistence
        assertEquals(BlueOsWatchLink.FAST_POLL_MS,
                BlueOsWatchLink.nextIdlePollDelayMs(2_000L, 5_000L, 1_000L, false, true, false));

        // Outside fast window: standalone = 1,200ms; shared vivo Health link = 2,000ms (40% fewer ATT reads)
        assertEquals(BlueOsWatchLink.IDLE_POLL_MS,
                BlueOsWatchLink.nextIdlePollDelayMs(12_000L, 5_000L, 1_000L, false, false, false));
        assertEquals(BlueOsWatchLink.COEXIST_IDLE_POLL_MS,
                BlueOsWatchLink.nextIdlePollDelayMs(12_000L, 5_000L, 1_000L, false, true, false));

        // 30s deep idle = 3,200ms; watch wrist-down standby = 4,800ms; notify subscribed = 12,000ms keepalive
        assertEquals(BlueOsWatchLink.STANDBY_POLL_MS,
                BlueOsWatchLink.nextIdlePollDelayMs(45_000L, 5_000L, 1_000L, false, true, false));
        assertEquals(BlueOsWatchLink.WATCH_STANDBY_POLL_MS,
                BlueOsWatchLink.nextIdlePollDelayMs(12_000L, 5_000L, 1_000L, true, true, false));
        assertEquals(BlueOsWatchLink.NOTIFY_KEEPALIVE_POLL_MS,
                BlueOsWatchLink.nextIdlePollDelayMs(2_000L, 5_000L, 1_000L, false, true, true));
    }
}
