package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression tests guarding against main-thread UI stalls and rear-screen display
 * blackouts when calibrating or running proximity BLE keys on Xiaomi rear-screen phones:
 * 1) StickyNameCache negative-lookup cooldown preventing per-packet BluetoothDevice.getName()
 *    Binder IPC floods during foreground wide BLE scans;
 * 2) GenericKeyBroadcast runtime identity TTL and GenericKeyAutomation unverified-candidate
 *    multi-MAC ping-pong observer throttling;
 * 3) Decoupling high-frequency BLE RSSI telemetry updates (keyTelemetryChanged) from full
 *    GarageApp.changed() widget tree traversals and rear-screen syncs;
 * 4) XiaomiRearOverlayController yielding top-task focus when the primary front display is
 *    interactive, and XiaomiRearCardController main-thread confinement for MAML provider snapshots.
 */
public final class BleKeyRearScreenMainThreadStormTest {

    @Test
    public void stickyNameCacheSkipsRedundantSystemNameIpcAndThrottlesAnonymousBeacons() {
        GenericKeyBroadcastParser.StickyNameCache cache = new GenericKeyBroadcastParser.StickyNameCache();
        String anonMac = "AA:BB:CC:11:22:33";
        String carMac = "11:22:33:44:55:66";

        // 1. Frames that already carry AD 0x08/0x09 or ScanRecord names must never query device.getName()
        assertFalse(cache.shouldQuerySystemName(carMac, "Geely_Auto", null, 1_000L));
        assertFalse(cache.shouldQuerySystemName(carMac, "", "LynkCo_Key", 1_000L));

        // 2. First sight of an unnamed beacon allows one system name lookup; if empty/null, throttles for 15s
        assertTrue(cache.shouldQuerySystemName(anonMac, "", null, 1_000L));
        cache.recordSystemNameLookup(anonMac, null, 1_000L);
        assertFalse(cache.shouldQuerySystemName(anonMac, "", null, 1_020L));
        assertFalse(cache.shouldQuerySystemName(anonMac, "", null, 1_000L
                + GenericKeyBroadcastParser.StickyNameCache.NEGATIVE_SYSTEM_NAME_TTL_MS - 1L));
        assertTrue(cache.shouldQuerySystemName(anonMac, "", null, 1_000L
                + GenericKeyBroadcastParser.StickyNameCache.NEGATIVE_SYSTEM_NAME_TTL_MS));

        // 3. If a subsequent scan-response frame delivers a real advertised name, cache promotes immediately
        assertEquals("BYD_BLE_KEY", cache.resolve(anonMac, "BYD_BLE_KEY", null, null));
        assertEquals("BYD_BLE_KEY", cache.cached(anonMac));
        assertFalse(cache.shouldQuerySystemName(anonMac, "", null, 20_000L));

        // 4. Positive system name lookup is retained without further IPC queries
        assertTrue(cache.shouldQuerySystemName(carMac, "", null, 2_000L));
        cache.recordSystemNameLookup(carMac, "XPENG_DK_01", 2_000L);
        assertEquals("XPENG_DK_01", cache.cached(carMac));
        assertFalse(cache.shouldQuerySystemName(carMac, "", null, 25_000L));

        // 5. Negative lookup map stays bounded under randomized BLE RPA MAC rotation
        for (int i = 0; i < 400; i++) {
            String rotatingMac = String.format("DE:AD:BE:EF:%02X:%02X", (i >> 8) & 0xFF, i & 0xFF);
            cache.recordSystemNameLookup(rotatingMac, "", 3_000L + i);
        }
        String evictedEarlyMac = "DE:AD:BE:EF:00:01";
        String retainedRecentMac = "DE:AD:BE:EF:01:8F";
        assertTrue(cache.shouldQuerySystemName(evictedEarlyMac, "", null, 3_500L));
        assertFalse(cache.shouldQuerySystemName(retainedRecentMac, "", null, 3_500L));
    }

    @Test
    public void runtimeIdentityCacheAndUnverifiedObserverThrottleBlockPacketPingPong() {
        // First unverified discovery notifies immediately; alternating MAC ping-pong within 2s is throttled
        assertTrue(GenericKeyAutomation.shouldNotifyUnverifiedCandidateObserver(-1L, 1_000L));
        assertFalse(GenericKeyAutomation.shouldNotifyUnverifiedCandidateObserver(1_000L, 1_050L));
        assertFalse(GenericKeyAutomation.shouldNotifyUnverifiedCandidateObserver(
                1_000L, 1_000L + GenericKeyAutomation.UNVERIFIED_OBSERVER_THROTTLE_MS - 1L));
        assertTrue(GenericKeyAutomation.shouldNotifyUnverifiedCandidateObserver(
                1_000L, 1_000L + GenericKeyAutomation.UNVERIFIED_OBSERVER_THROTTLE_MS));

        // Runtime connected/bonded identity cache refreshes on initial packet, profile change, or TTL expiry
        assertTrue(GenericKeyBroadcast.shouldRefreshRuntimeIdentityCache(-1L, 5_000L, true));
        assertFalse(GenericKeyBroadcast.shouldRefreshRuntimeIdentityCache(5_000L, 5_200L, true));
        assertFalse(GenericKeyBroadcast.shouldRefreshRuntimeIdentityCache(
                5_000L, 5_000L + GenericKeyBroadcast.RUNTIME_IDENTITY_PROBE_TTL_MS - 1L, true));
        assertTrue(GenericKeyBroadcast.shouldRefreshRuntimeIdentityCache(
                5_000L, 5_000L + GenericKeyBroadcast.RUNTIME_IDENTITY_PROBE_TTL_MS, true));
        assertTrue("Profile change must invalidate runtime identity cache immediately",
                GenericKeyBroadcast.shouldRefreshRuntimeIdentityCache(5_000L, 5_100L, false));
    }

    @Test
    public void rearDirectOverlayYieldsFocusWheneverPrimaryFrontDisplayIsInteractive() {
        // When both displays are interactive (e.g. holding phone upright debugging BLE keys),
        // rear host must NEVER assert top focus or auto-resurface over the active front screen.
        assertFalse(XiaomiRearEnhancementPolicy.shouldAssertRearHostTopFocus(
                true, true, true, false));
        assertFalse(XiaomiRearEnhancementPolicy.shouldAutoResurfaceCoveredHost(
                true, true, true, false, false, 0, -1L));

        // When primary front screen is OFF and rear screen is interactive, focus assertion & resurface work normally
        assertTrue(XiaomiRearEnhancementPolicy.shouldAssertRearHostTopFocus(
                true, true, false, false));
        assertFalse("Already top-resumed rear host needs no focus re-assertion",
                XiaomiRearEnhancementPolicy.shouldAssertRearHostTopFocus(
                        true, true, false, true));
        assertTrue(XiaomiRearEnhancementPolicy.shouldAutoResurfaceCoveredHost(
                true, true, false, false, false, 0, -1L));
        assertFalse(XiaomiRearEnhancementPolicy.shouldAutoResurfaceCoveredHost(
                true, true, false, false, false, 1, 100L));
    }

    @Test
    public void sourceGuardsEnforceTelemetryDecouplingAndMainThreadMamlConfinement() throws IOException {
        String galaxySrc = readPhoneSource("GalaxyProximity.java");
        String genericSrc = readPhoneSource("GenericKeyAutomation.java");
        String lynkSrc = readPhoneSource("LynkKeyAutomation.java");
        String garageSrc = readPhoneSource("GarageApp.java");
        String mainActSrc = readPhoneSource("MainActivity.java");
        String overlaySrc = readPhoneSource("XiaomiRearOverlayController.java");
        String rearCtrlSrc = readPhoneSource("XiaomiRearCardController.java");

        // 1. High-frequency BLE RSSI status updates route through keyTelemetryChanged(), not full app.changed()
        assertTrue(garageSrc.contains("void keyTelemetryChanged()"));
        assertTrue(mainActSrc.contains("this::onKeyTelemetryUpdated"));
        assertTrue(extractMethodBlock(galaxySrc, "void showStatus(").contains("app.keyTelemetryChanged();"));
        assertFalse(extractMethodBlock(galaxySrc, "void showStatus(").contains("app.changed();"));
        assertTrue(extractMethodBlock(genericSrc, "void report(").contains("app.keyTelemetryChanged();"));
        assertFalse(extractMethodBlock(genericSrc, "void report(").contains("app.changed();"));
        assertTrue(extractMethodBlock(lynkSrc, "void report(").contains("app.keyTelemetryChanged();"));
        assertFalse(extractMethodBlock(lynkSrc, "void report(").contains("app.changed();"));

        // 2. XiaomiRearOverlayController checks primary display interactivity and cancels wake reasserts
        assertTrue(overlaySrc.contains("isPrimaryDisplayCurrentlyInteractive()"));
        assertTrue(overlaySrc.contains("shouldAssertRearHostTopFocus("));

        // 3. XiaomiRearCardController.snapshotForMamlProvider() serves pre-published volatile snapshot
        //    and confines computeMamlSnapshotOnMainThread() strictly to Looper.getMainLooper()
        String mamlMethod = extractMethodBlock(rearCtrlSrc, "MamlSnapshot snapshotForMamlProvider()");
        assertTrue(mamlMethod.contains("Looper.myLooper() == Looper.getMainLooper()"));
        assertFalse("Binder entry snapshotForMamlProvider() must never directly call widgets.resolve()",
                mamlMethod.contains("widgets.resolve()"));
    }

    private static String extractMethodBlock(String source, String signaturePrefix) {
        int start = source.indexOf(signaturePrefix);
        assertTrue("Missing method signature: " + signaturePrefix, start >= 0);
        int openBrace = source.indexOf('{', start);
        assertTrue("Missing method body: " + signaturePrefix, openBrace >= 0);
        int depth = 0;
        for (int i = openBrace; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return source.substring(start, i + 1);
                }
            }
        }
        throw new AssertionError("Unclosed method block: " + signaturePrefix);
    }

    private static String readPhoneSource(String fileName) throws IOException {
        String rel = "src/main/java/com/otrong/carcontrol/phone/" + fileName;
        File direct = new File(rel);
        if (direct.isFile()) {
            return new String(Files.readAllBytes(direct.toPath()), StandardCharsets.UTF_8);
        }
        File fromRoot = new File("android/app/" + rel);
        if (fromRoot.isFile()) {
            return new String(Files.readAllBytes(fromRoot.toPath()), StandardCharsets.UTF_8);
        }
        File cursor = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        while (cursor != null) {
            File candidate = new File(cursor, "android/app/" + rel);
            if (candidate.isFile()) {
                return new String(Files.readAllBytes(candidate.toPath()), StandardCharsets.UTF_8);
            }
            cursor = cursor.getParentFile();
        }
        throw new IOException("Cannot locate source file: " + fileName);
    }
}
