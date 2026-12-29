package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class BlueOsBleFramesTest {
    @Test public void sharedMailboxProbeRequiresAWatchResponseAndRejectsByeAndWrongDirection() {
        byte[] idle = BlueOsBleFrames.buildIdleFrame(BlueOsBleFrames.RX_IDLE, 0);
        assertTrue(BlueOsBleFrames.isLiveMailboxResponse(idle, null));
        idle[7] = 0;
        assertFalse(BlueOsBleFrames.isLiveMailboxResponse(idle, null));
        assertFalse(BlueOsBleFrames.isLiveMailboxResponse(null, null));
        assertFalse(BlueOsBleFrames.isLiveMailboxResponse(BlueOsBleFrames.buildByeFrame(), null));
        assertFalse(BlueOsBleFrames.isLiveMailboxResponse(BlueOsBleFrames.buildPhoneResetFrame(), null));
        assertFalse(BlueOsBleFrames.isLiveMailboxResponse(BlueOsBleFrames.buildPhoneCursorFrame(1, 0), null));
        String hello = "{\"v\":1,\"type\":\"hello\"}";
        assertFalse(BlueOsBleFrames.isLiveMailboxResponse(BlueOsBleFrames.packetizePhoneMessage(1, hello).get(0), null));
        List<byte[]> frames = BlueOsBleFrames.packetize(BlueOsBleFrames.TYPE_WATCH_CHUNK, 1, hello);
        assertTrue(BlueOsBleFrames.isLiveMailboxResponse(frames.get(0), null));
        assertFalse(BlueOsBleFrames.isLiveMailboxResponse(frames.get(1), null));
        assertFalse(BlueOsBleFrames.isLiveMailboxResponse(frames.get(1), new BlueOsBleFrames.CursorFrame(2, 1)));
        assertFalse(BlueOsBleFrames.isLiveMailboxResponse(frames.get(1), new BlueOsBleFrames.CursorFrame(1, 3)));
        assertTrue(BlueOsBleFrames.isLiveMailboxResponse(frames.get(1), new BlueOsBleFrames.CursorFrame(1, 1)));
        frames.get(0)[4] = 0;
        assertFalse(BlueOsBleFrames.isLiveMailboxResponse(frames.get(0), null));
        assertFalse(BlueOsBleFrames.isLiveMailboxResponse(
                BlueOsBleFrames.packetize(BlueOsBleFrames.TYPE_WATCH_CHUNK, 1, hello, 244).get(0), null));
    }

    private static String toHex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(String.format("%02x", b & 0xFF));
        return out.toString();
    }

    private static byte[] fromHex(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private static File resolveVectorFixture() {
        File[] candidates = {
                new File("../../vivo/watch/test/fixtures/ble-vectors.json"),
                new File("../vivo/watch/test/fixtures/ble-vectors.json"),
                new File("vivo/watch/test/fixtures/ble-vectors.json")
        };
        for (File candidate : candidates) {
            if (candidate.isFile()) return candidate;
        }
        throw new AssertionError("Missing vivo/watch/test/fixtures/ble-vectors.json from working dir "
                + new File(".").getAbsolutePath());
    }

    @Test public void crc16AndCrossLanguageVectorsMatchWatchImplementation() throws Exception {
        byte[] check = "123456789".getBytes(StandardCharsets.UTF_8);
        assertEquals(0x29B1, BlueOsBleFrames.crc16Ccitt(check, 0, check.length));

        JSONObject fixture = new JSONObject(new String(Files.readAllBytes(resolveVectorFixture().toPath()), StandardCharsets.UTF_8));
        assertEquals(fixture.getString("idleDelivered19Hex"),
                toHex(BlueOsBleFrames.buildIdleFrame(BlueOsBleFrames.RX_DELIVERED, 19)));
        assertEquals(fixture.getString("byeHex"), toHex(BlueOsBleFrames.buildByeFrame()));
        assertEquals(fixture.getString("cursorDone5Hex"),
                toHex(BlueOsBleFrames.buildPhoneCursorFrame(5, BlueOsBleFrames.CURSOR_DONE)));

        JSONArray messages = fixture.getJSONArray("messages");
        for (int i = 0; i < messages.length(); i++) {
            JSONObject entry = messages.getJSONObject(i);
            int msgId = entry.getInt("msgId");
            String text = entry.getString("text");
            byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
            assertEquals(entry.getInt("crc16"), BlueOsBleFrames.crc16Ccitt(utf8, 0, utf8.length));

            List<byte[]> phoneChunks = BlueOsBleFrames.packetizePhoneMessage(msgId, text);
            JSONArray expectedPhone = entry.getJSONArray("phoneChunksHex");
            assertEquals(expectedPhone.length(), phoneChunks.size());
            for (int c = 0; c < phoneChunks.size(); c++) {
                assertTrue(phoneChunks.get(c).length <= BlueOsBleFrames.MAX_ATT_BYTES);
                assertEquals(expectedPhone.getString(c), toHex(phoneChunks.get(c)));
            }

            // Reassemble watch-produced chunks on the phone assembler
            JSONArray watchHex = entry.getJSONArray("watchChunksHex");
            BlueOsBleFrames.WatchRxAssembler rx = new BlueOsBleFrames.WatchRxAssembler();
            for (int c = 0; c < watchHex.length(); c++) {
                byte[] packet = fromHex(watchHex.getString(c));
                BlueOsBleFrames.WatchRxAssembler.Step step = rx.onReadPacket(packet);
                if (c < watchHex.length() - 1) {
                    assertEquals(BlueOsBleFrames.WatchRxAssembler.Status.NEED_CHUNK, step.status());
                    assertEquals(msgId, step.msgId());
                    assertEquals(c + 1, step.nextCursor());
                } else {
                    assertEquals(BlueOsBleFrames.WatchRxAssembler.Status.COMPLETE, step.status());
                    assertEquals(BlueOsBleFrames.CURSOR_DONE, step.nextCursor());
                    assertEquals(text, new String(step.payload(), StandardCharsets.UTF_8));
                }
            }
        }
    }

    @Test public void assemblerDetectsIdleByeDuplicateChunksAndCrcCorruption() throws Exception {
        BlueOsBleFrames.WatchRxAssembler rx = new BlueOsBleFrames.WatchRxAssembler();
        BlueOsBleFrames.WatchRxAssembler.Step fgIdle =
                rx.onReadPacket(BlueOsBleFrames.buildIdleFrame(BlueOsBleFrames.RX_DELIVERED, 7));
        assertEquals(BlueOsBleFrames.WatchRxAssembler.Status.IDLE, fgIdle.status());
        assertFalse(fgIdle.watchStandby());

        BlueOsBleFrames.WatchRxAssembler.Step standbyIdle = rx.onReadPacket(
                BlueOsBleFrames.buildIdleFrame(BlueOsBleFrames.RX_DELIVERED | BlueOsBleFrames.RX_STANDBY_FLAG, 7));
        assertEquals(BlueOsBleFrames.WatchRxAssembler.Status.IDLE, standbyIdle.status());
        assertTrue(standbyIdle.watchStandby());

        BlueOsBleFrames.WatchRxAssembler.Step crcErrIdle =
                rx.onReadPacket(BlueOsBleFrames.buildIdleFrame(BlueOsBleFrames.RX_CRC_ERROR, 7));
        assertEquals(BlueOsBleFrames.WatchRxAssembler.Status.IDLE, crcErrIdle.status());
        assertFalse(crcErrIdle.watchStandby());

        assertEquals(BlueOsBleFrames.WatchRxAssembler.Status.BYE,
                rx.onReadPacket(BlueOsBleFrames.buildByeFrame()).status());

        String requestJson = "{\"v\":1,\"id\":\"exec_201\",\"type\":\"execute\",\"action\":\"lock\","
                + "\"token\":\"123e4567-e89b-12d3-a456-426614174000\",\"compactAck\":true}";
        List<byte[]> watchPackets = BlueOsBleFrames.packetize(BlueOsBleFrames.TYPE_WATCH_CHUNK, 33, requestJson);
        assertTrue(watchPackets.size() > 3);

        // Duplicate chunk 0 delivery must remain idempotent
        assertEquals(1, rx.onReadPacket(watchPackets.get(0)).nextCursor());
        assertEquals(1, rx.onReadPacket(watchPackets.get(0)).nextCursor());
        for (int i = 1; i < watchPackets.size() - 1; i++) {
            assertEquals(i + 1, rx.onReadPacket(watchPackets.get(i)).nextCursor());
        }
        BlueOsBleFrames.WatchRxAssembler.Step complete = rx.onReadPacket(watchPackets.get(watchPackets.size() - 1));
        assertEquals(BlueOsBleFrames.WatchRxAssembler.Status.COMPLETE, complete.status());
        assertArrayEquals(requestJson.getBytes(StandardCharsets.UTF_8), complete.payload());

        BandMessage decoded = BandMessage.decode(complete.payload());
        assertNotNull(decoded);
        assertEquals("execute", decoded.type());
        assertEquals(CarAction.LOCK, decoded.action());
        assertTrue(decoded.compactAck());

        // Flip a payload bit -> CORRUPT
        List<byte[]> tampered = BlueOsBleFrames.packetize(BlueOsBleFrames.TYPE_WATCH_CHUNK, 34, requestJson);
        tampered.get(1)[6] ^= (byte) 0xFF;
        for (int i = 0; i < tampered.size() - 1; i++) rx.onReadPacket(tampered.get(i));
        assertEquals(BlueOsBleFrames.WatchRxAssembler.Status.CORRUPT,
                rx.onReadPacket(tampered.get(tampered.size() - 1)).status());
    }

    @Test public void watchNameDetectionAndWearLinkStatusCombination() {
        assertTrue(BlueOsBleFrames.isLikelyBlueOsWatchName("vivo WATCH 6"));
        assertTrue(BlueOsBleFrames.isLikelyBlueOsWatchName("vivo WATCH GT"));
        assertTrue(BlueOsBleFrames.isLikelyBlueOsWatchName("iQOO WATCH GT2"));
        assertFalse(BlueOsBleFrames.isLikelyBlueOsWatchName("HUAWEI WATCH GT 6"));
        assertFalse(BlueOsBleFrames.isLikelyBlueOsWatchName("Xiaomi Smart Band 10"));

        assertEquals("蓝河手表已连接",
                WearLink.combineStatus("等待手环连接", "蓝河手表已连接", true, true));
        assertTrue(WearLink.combineStatus("等待手环连接", "蓝河直连不可用：请开启手机蓝牙", false, false)
                .startsWith("蓝河直连不可用：请开启手机蓝牙"));
    }
}
