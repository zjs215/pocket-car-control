package com.otrong.carcontrol.installer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class WearableLogTest {
    private static final String FIRST = "A2:10:20:30:40:" + "01";
    private static final String SECOND = "A2:10:20:30:40:" + "02";
    private static final String KEY_A = "00112233445566778899aabbccddeeff";
    private static final String KEY_B = "ffeeddccbbaa99887766554433221100";

    @Test
    public void readsNestedDeviceDetailFromExportedLog() throws Exception {
        String record = "11-27 09:05 XiaomiFit: {\"deviceInfo\":{\"device\":"
                + binding(FIRST.toLowerCase(Locale.ROOT), KEY_A) + "}}";
        try (WearableLog.Keys keys = WearableLog.read(zip("logs/XiaomiFit.main.log", record))) {
            assertTrue(keys.hasAddress(FIRST));
            assertArrayEquals(BandProtocol.parseKey(KEY_A), keys.copyFor(FIRST));
            assertNull(keys.copyFor(SECOND));
        }
    }

    @Test
    public void extractsDeviceNameModelAndProfileAcrossNestedJsonAndSiblingBranches() throws Exception {
        String record = "{\"macAddress\":\"" + FIRST + "\",\"nickName\":\"大白\","
                + "\"detail\":{\"encryptKey\":\"" + KEY_A + "\"},"
                + "\"deviceInfo\":{\"productName\":\"小米手环 9 Pro\",\"model\":\"m2402b1\"}}";
        try (WearableLog.Keys keys = WearableLog.read(zip("XiaomiFit.main.log", record))) {
            WearableLog.DeviceRecord device = keys.device(FIRST);
            assertNotNull(device);
            assertEquals("小米手环 9 Pro", device.displayName());
            assertEquals("m2402b1", device.model());
            assertEquals(WearableProfile.BAND_9_PRO, device.profile());
            assertEquals(1, keys.devices().size());
        }
    }

    @Test
    public void preservesRecognizedProfileMetadataWhenHigherPriorityLineLacksName() throws Exception {
        String deviceLog = "DeviceInfo(bluetoothMac=" + FIRST.replace(":", "")
                + ", deviceName=\"Xiaomi Smart Band 10 Pro\", model=n66"
                + ", detail=DeviceDetail(encryptKey=" + KEY_A + "))";
        String mainLog = binding(FIRST, KEY_B);
        try (WearableLog.Keys keys = WearableLog.read(zip(
                "XiaomiFit.device.log", deviceLog,
                "XiaomiFit.main.log", mainLog))) {
            assertArrayEquals(BandProtocol.parseKey(KEY_B), keys.copyFor(FIRST));
            WearableLog.DeviceRecord device = keys.device(FIRST);
            assertNotNull(device);
            assertEquals("Xiaomi Smart Band 10 Pro", device.displayName());
            assertEquals(WearableProfile.BAND_10_PRO, device.profile());
        }
    }

    @Test
    public void sortsRecognizedDevicesAheadOfUnknownRecordsInDeviceList() throws Exception {
        String unknown = "{\"mac\":\"" + FIRST + "\",\"name\":\"Custom Tracker\",\"encryptKey\":\"" + KEY_A + "\"}";
        String watchS4 = "{\"mac\":\"" + SECOND + "\",\"deviceName\":\"小米 Watch S4\",\"encryptKey\":\"" + KEY_B + "\"}";
        try (WearableLog.Keys keys = WearableLog.read(zip("XiaomiFit.main.log", unknown + "\n" + watchS4))) {
            List<WearableLog.DeviceRecord> list = keys.devices();
            assertEquals(2, list.size());
            assertEquals(SECOND, list.get(0).address());
            assertEquals(WearableProfile.WATCH_S4, list.get(0).profile());
            assertEquals(FIRST, list.get(1).address());
            assertEquals("Custom Tracker", list.get(1).displayName());
            assertNull(list.get(1).profile());
        }
    }

    @Test
    public void keepsKeysScopedToDevicesInOneLogRecord() throws Exception {
        String record = "{\"devices\":[" + binding(FIRST, KEY_A) + "," + binding(SECOND, KEY_B) + "]}";
        try (WearableLog.Keys keys = WearableLog.read(zip("XiaomiFit.main.log", record))) {
            assertEquals(2, keys.deviceCount());
            assertArrayEquals(BandProtocol.parseKey(KEY_A), keys.copyFor(FIRST));
            assertArrayEquals(BandProtocol.parseKey(KEY_B), keys.copyFor(SECOND));
            assertNull(keys.copyFor("A2:10:20:30:40:" + "03"));
        }
    }

    @Test
    public void usesLastBindingForSameDeviceInPrimaryLog() throws Exception {
        try (WearableLog.Keys keys = WearableLog.read(zip("XiaomiFit.main.log",
                binding(FIRST, KEY_A) + "\r\n" + binding(FIRST, KEY_B),
                "XiaomiFit.device.log", binding(FIRST, KEY_A)))) {
            assertArrayEquals(BandProtocol.parseKey(KEY_B), keys.copyFor(FIRST));
        }
    }

    @Test
    public void readsDetailWhenLogSerializesItAsString() throws Exception {
        String record = "{\"mac\":\"" + FIRST + "\",\"name\":\"小米手环 8 Pro\","
                + "\"detail\":\"{\\\"encryptKey\\\":\\\"" + KEY_A + "\\\"}\"}";
        try (WearableLog.Keys keys = WearableLog.read(zip("subdir/Transfer.device.log", record))) {
            assertTrue(keys.hasAddress(FIRST));
            assertArrayEquals(BandProtocol.parseKey(KEY_A), keys.copyFor(FIRST));
            assertEquals(WearableProfile.BAND_8_PRO, keys.device(FIRST).profile());
        }
    }

    @Test
    public void unboundKeyRequiresAnExplicitDeviceSelection() throws Exception {
        try (WearableLog.Keys keys = WearableLog.read(zip("XiaomiFit.device.log",
                "DeviceDetail(encryptKey=" + KEY_A + ", authKey=null)"))) {
            assertEquals(0, keys.deviceCount());
            assertNull(keys.copyFor(""));
            assertArrayEquals(BandProtocol.parseKey(KEY_A), keys.copyFor(FIRST));
        }
    }

    @Test
    public void retainsMultipleUnboundKeysNewestAndHighestPriorityFirstForHandshakeAutoMatch() throws Exception {
        String rotatedOld = "encryptKey=" + KEY_A;
        String activeDeviceLog = "encryptKey=" + KEY_A + "\nencryptKey=" + KEY_B;
        try (WearableLog.Keys keys = WearableLog.read(zip(
                "XiaomiFit.device.log.1", rotatedOld,
                "XiaomiFit.device.log", activeDeviceLog))) {
            assertEquals(0, keys.deviceCount());
            assertEquals(2, keys.unboundCount());
            assertTrue(keys.hasMultipleUnboundKeys());
            assertFalse(keys.matches(""));
            assertTrue(keys.matches(FIRST));
            assertTrue(keys.copyCandidatesFor("").isEmpty());

            List<byte[]> candidates = keys.copyCandidatesFor(FIRST);
            assertEquals(2, candidates.size());
            assertArrayEquals(BandProtocol.parseKey(KEY_B), candidates.get(0));
            assertArrayEquals(BandProtocol.parseKey(KEY_A), candidates.get(1));
        }
    }

    @Test
    public void extractsFlatAndSingleQuotedObfuscatedDeviceBindings() throws Exception {
        String obfuscated = "03-22 15:08 BleAuth: ek0{mac='" + FIRST + "', deviceName='小米手环 9', encryptKey='" + KEY_A + "'}";
        String flatLine = "03-22 15:09 ConnectMgr: connect deviceMac=" + SECOND + " model=miwear.watch.n67 authKey=" + KEY_B;
        try (WearableLog.Keys keys = WearableLog.read(zip("XiaomiFit.device.log", obfuscated + "\n" + flatLine))) {
            assertEquals(2, keys.deviceCount());
            assertEquals(0, keys.unboundCount());
            assertArrayEquals(BandProtocol.parseKey(KEY_A), keys.copyFor(FIRST));
            assertArrayEquals(BandProtocol.parseKey(KEY_B), keys.copyFor(SECOND));
            assertEquals(WearableProfile.STRAIGHT_BAND, keys.device(FIRST).profile());
            assertEquals(WearableProfile.BAND_9_PRO, keys.device(SECOND).profile());
        }
    }

    @Test
    public void allowsUnboundFallbackCandidatesEvenWhenAnotherOldDeviceHasExplicitMac() throws Exception {
        String oldBound = binding(FIRST, KEY_A);
        String newUnbound = "authKey=" + KEY_B;
        try (WearableLog.Keys keys = WearableLog.read(zip("XiaomiFit.device.log", oldBound + "\n" + newUnbound))) {
            assertEquals(1, keys.deviceCount());
            assertEquals(1, keys.unboundCount());
            // Exact MAC gets its bound key first, followed by unbound fallback.
            List<byte[]> forFirst = keys.copyCandidatesFor(FIRST);
            assertEquals(2, forFirst.size());
            assertArrayEquals(BandProtocol.parseKey(KEY_A), forFirst.get(0));
            assertArrayEquals(BandProtocol.parseKey(KEY_B), forFirst.get(1));

            // Newly paired band without explicit MAC in log still gets the unbound key candidate.
            assertTrue(keys.matches(SECOND));
            List<byte[]> forSecond = keys.copyCandidatesFor(SECOND);
            assertEquals(1, forSecond.size());
            assertArrayEquals(BandProtocol.parseKey(KEY_B), forSecond.get(0));
        }
    }

    @Test
    public void matchesTwoKeysOnlyToTheirOwnDeviceRecordsInTextLogs() throws Exception {
        String first = "DeviceInfo(bluetoothMac=" + FIRST.replace(":", "")
                + ", name=小米手环 9, detail=DeviceDetail(encryptKey=" + KEY_A + "))";
        String second = "DeviceInfo(deviceMac=" + SECOND.replace(':', '-')
                + ", deviceName=REDMI Watch 5, detail=DeviceDetail(authKey=" + KEY_B + "))";
        try (WearableLog.Keys keys = WearableLog.read(zip("XiaomiFit.device.log", first + "\n" + second))) {
            assertEquals(2, keys.deviceCount());
            assertArrayEquals(BandProtocol.parseKey(KEY_A), keys.copyFor(FIRST));
            assertArrayEquals(BandProtocol.parseKey(KEY_B), keys.copyFor(SECOND));
            assertEquals(WearableProfile.STRAIGHT_BAND, keys.device(FIRST).profile());
            assertEquals(WearableProfile.REDMI_WATCH_5, keys.device(SECOND).profile());
            assertNull(keys.copyFor(FIRST.substring(0, FIRST.length() - 2) + "03"));
        }
    }

    @Test
    public void skipsGenericTokensDummyKeysAndNonLogEntries() {
        InstallFailure error = assertThrows(InstallFailure.class, () -> WearableLog.read(zip("XiaomiFit.main.log",
                "{\"token\":\"" + KEY_A + "\",\"encryptKey\":\"" + "0".repeat(32) + "\"}",
                "telemetry.bin", binding(FIRST, KEY_B))));
        assertTrue(error.getMessage().contains("未找到"));
    }

    @Test
    public void reportsNonZipSelection() {
        InstallFailure error = assertThrows(InstallFailure.class, () ->
                WearableLog.read(new ByteArrayInputStream("not a ZIP".getBytes(StandardCharsets.UTF_8))));
        assertTrue(error.getMessage().contains("ZIP"));
    }

    private static String binding(String mac, String key) {
        return "{\"macAddress\":\"" + mac + "\",\"detail\":{\"authKey\":null,\"encryptKey\":\"" + key + "\"}}";
    }

    private static ByteArrayInputStream zip(String... files) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream archive = new ZipOutputStream(bytes)) {
            for (int i = 0; i < files.length; i += 2) {
                archive.putNextEntry(new ZipEntry(files[i]));
                archive.write(files[i + 1].getBytes(StandardCharsets.UTF_8));
                archive.closeEntry();
            }
        }
        return new ByteArrayInputStream(bytes.toByteArray());
    }
}
