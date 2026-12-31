package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit tests for Shizuku 2.0 (F3) opt-in redacted Bluetooth/NFC/logcat blackbox collector.
 */
public final class ShizukuBleBlackboxCollectorTest {

    @Test
    public void categoryDefaultsAndOptInPrivacyGateBehaveAsExpected() {
        assertTrue(ShizukuBleBlackboxCollector.defaultCheckedForCategory(FeedbackUploader.Category.BLE_KEY));
        assertTrue(ShizukuBleBlackboxCollector.defaultCheckedForCategory(FeedbackUploader.Category.CONTROL));
        assertTrue(ShizukuBleBlackboxCollector.defaultCheckedForCategory(FeedbackUploader.Category.WEARABLE));
        assertFalse(ShizukuBleBlackboxCollector.defaultCheckedForCategory(FeedbackUploader.Category.BRAND_ADAPT));
        assertFalse(ShizukuBleBlackboxCollector.defaultCheckedForCategory(FeedbackUploader.Category.OTHER));

        ShizukuBleBlackboxCollector.setIncludeInExport(false);
        assertFalse(ShizukuBleBlackboxCollector.isIncludeInExport());
        assertEquals("", ShizukuBleBlackboxCollector.collectIfRequested());
    }

    @Test
    public void sanitizeBlackboxLineMasksAllPiiWhilePreservingGattStatusRssiAndSigUuids() {
        String line1 = "12-31 09:15:02.411 BluetoothGattImpl: status=133 rssi=-68 "
                + "addr=A4:C1:38:9F:2B:07 mask=XX:XX:XX:XX:2B:07 vin=LGWEF4A58PF123456 plate=粤B12345D";
        String line2 = "phone=13812345678 mail=car@otrong.com loc=(31.230416,121.473701) "
                + "device_name=\"张三的车钥匙\" ssid=HomeWiFi_5G "
                + "hid=00001812-0000-1000-8000-00805f9b34fb custom=f47ac10b-58cc-4372-a567-0e02b2c3d479";

        String clean = ShizukuBleBlackboxCollector.sanitizeBlackboxLine(line1)
                + " | "
                + ShizukuBleBlackboxCollector.sanitizeBlackboxLine(line2);

        // Preserves diagnostic protocol signals and 17-char Java class identifier
        assertTrue(clean.contains("BluetoothGattImpl"));
        assertTrue(clean.contains("status=133"));
        assertTrue(clean.contains("rssi=-68"));
        assertTrue(clean.contains("00001812-0000-1000-8000-00805f9b34fb"));

        // Redacts every PII category
        assertFalse(clean.contains("A4:C1:38:9F:2B:07"));
        assertFalse(clean.contains("XX:XX:XX:XX:2B:07"));
        assertFalse(clean.contains("LGWEF4A58PF123456"));
        assertFalse(clean.contains("粤B12345D"));
        assertFalse(clean.contains("13812345678"));
        assertFalse(clean.contains("car@otrong.com"));
        assertFalse(clean.contains("31.230416"));
        assertFalse(clean.contains("121.473701"));
        assertFalse(clean.contains("张三的车钥匙"));
        assertFalse(clean.contains("HomeWiFi_5G"));
        assertFalse(clean.contains("f47ac10b-58cc-4372-a567-0e02b2c3d479"));
    }

    @Test
    public void formatSanitizedBlackboxSectionFiltersNoiseAndEnforcesUtf8ByteCeiling() {
        String btDump = "Unrelated audio policy line\n"
                + "AdapterProperties: State: ON mIsBleScanAvailable=true\n"
                + "AppScanStats: isTooManyScans=true downgraded=true scans started=42 addr=11:22:33:44:55:66\n";
        String nfcDump = "NFC Service Dump\nmState=ON\nmScreenState=OFF_LOCKED\nrandom line\n";
        String logcat = "12-31 09:00:00.000 I/WeatherWidget: sunny 24C\n"
                + "12-31 09:01:02.120 W/bt_stack: btm_ble_gatt connection failed status=133 peer=AA:BB:CC:DD:EE:FF\n"
                + "12-31 09:01:03.500 I/OplusBtScanManager: scan_failed app throttled\n";

        String formatted = ShizukuBleBlackboxCollector.formatSanitizedBlackboxSection(
                btDump, nfcDump, logcat, ShizukuBleBlackboxCollector.MAX_BLACKBOX_UTF8_BYTES);

        assertTrue(formatted.contains("Shizuku 蓝牙/NFC 协议栈现场黑匣子"));
        assertTrue(formatted.contains("isTooManyScans=true"));
        assertTrue(formatted.contains("mState=ON"));
        assertTrue(formatted.contains("status=133"));
        assertTrue(formatted.contains("OplusBtScanManager"));
        assertFalse(formatted.contains("WeatherWidget"));
        assertFalse(formatted.contains("11:22:33:44:55:66"));
        assertFalse(formatted.contains("AA:BB:CC:DD:EE:FF"));

        // Verify strict UTF-8 byte budget enforcement (e.g. tight 360-byte cap)
        StringBuilder hugeLogs = new StringBuilder();
        for (int i = 0; i < 120; i++) {
            hugeLogs.append("12-31 09:02:").append(i % 60)
                    .append(".000 W/BluetoothGatt: onConnectionStateChange status=133 attempt=")
                    .append(i).append(" addr=AA:BB:CC:DD:EE:FF\n");
        }
        int tightCap = 600;
        String capped = ShizukuBleBlackboxCollector.formatSanitizedBlackboxSection(
                btDump, nfcDump, hugeLogs.toString(), tightCap);
        int utf8Len = capped.getBytes(StandardCharsets.UTF_8).length;
        assertTrue("Expected <= " + tightCap + " bytes, got " + utf8Len, utf8Len <= tightCap);
        assertTrue(capped.contains("截断"));
    }

    @Test
    public void sourceGuardsVerifyFeedbackDialogOptInCheckboxAndProbeIntegration() throws Exception {
        Path phoneDir = locatePhoneSourceDir();
        String dialogSrc = new String(
                Files.readAllBytes(phoneDir.resolve("FeedbackDialog.java")), StandardCharsets.UTF_8);
        String probesSrc = new String(
                Files.readAllBytes(phoneDir.resolve("FeedbackDiagnosticProbes.java")), StandardCharsets.UTF_8);

        assertTrue(dialogSrc.contains("ShizukuBleBlackboxCollector.CHECKBOX_LABEL"));
        assertTrue(dialogSrc.contains("ShizukuBleBlackboxCollector.setIncludeInExport(false)"));
        assertTrue(probesSrc.contains("ShizukuBleBlackboxCollector.collectIfRequested()"));
    }

    private static Path locatePhoneSourceDir() {
        List<Path> candidates = Arrays.asList(
                Paths.get("src/main/java/com/otrong/carcontrol/phone"),
                Paths.get("app/src/main/java/com/otrong/carcontrol/phone"),
                Paths.get("android/app/src/main/java/com/otrong/carcontrol/phone"));
        for (int i = 0; i < candidates.size(); i++) {
            Path candidate = candidates.get(i);
            File dir = candidate.toFile();
            if (dir.isDirectory()) {
                return candidate;
            }
        }
        throw new AssertionError("Unable to locate phone source directory");
    }
}
