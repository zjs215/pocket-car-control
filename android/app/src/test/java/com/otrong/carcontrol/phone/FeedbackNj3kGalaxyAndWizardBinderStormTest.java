package com.otrong.carcontrol.phone;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

/**
 * Pure Java 8 regression tests for FB-270102-NJ3K (Xiaomi 17 Pro Max + Geely Galaxy L7 + Rear Screen):
 * 1. Bounded TTL caching + ACL invalidation for {@link CarKeyConnections} and {@link BleCarTransport}
 *    to eliminate 4-8x back-to-back {@code getBondedDevices()} Binder IPC storms per evaluation tick.
 * 2. Bounded TTL caching for {@link GenericKeyService} bonded probe target resolution.
 * 3. Elimination of per-packet {@code BluetoothDevice.getBondState()} and weak-noise {@code getName()}
 *    Binder IPCs + leaked 12s stop timers in {@link KeySetupWizardDialog} and {@link GenericKeyBindDialog}.
 */
public final class FeedbackNj3kGalaxyAndWizardBinderStormTest {

    @Test
    public void carKeyConnectionsSnapshotCacheReusesWithinTtlAndExpiresCleanly() {
        CarKeyConnections snap = new CarKeyConnections(
                CarKeyConnections.State.READY,
                Collections.singletonList(new GalaxyKeyPeer("AA:BB:CC:DD:EE:01", "GeelyVehicleA1", true)));

        assertFalse(CarKeyConnections.shouldReuseCachedSnapshot(null, 1_000L, 1_100L));
        assertFalse(CarKeyConnections.shouldReuseCachedSnapshot(snap, 0L, 100L));
        assertFalse(CarKeyConnections.shouldReuseCachedSnapshot(snap, 1_000L, 999L));

        assertTrue(CarKeyConnections.shouldReuseCachedSnapshot(snap, 1_000L, 1_000L));
        assertTrue(CarKeyConnections.shouldReuseCachedSnapshot(
                snap, 1_000L, 1_000L + CarKeyConnections.SNAPSHOT_CACHE_TTL_MS - 1L));
        assertFalse(CarKeyConnections.shouldReuseCachedSnapshot(
                snap, 1_000L, 1_000L + CarKeyConnections.SNAPSHOT_CACHE_TTL_MS));

        CarKeyConnections.invalidateCache();
    }

    @Test
    public void bleCarTransportConnectionCacheMatchesCaseInsensitiveAddressWithinTtl() {
        BleCarTransport transport = new BleCarTransport();
        transport.invalidateConnectionCache();

        assertFalse(BleCarTransport.shouldReuseConnectionCheck("", 1_000L, "AA:BB:CC:DD:EE:02", 1_100L));
        assertFalse(BleCarTransport.shouldReuseConnectionCheck("AA:BB:CC:DD:EE:02", 0L, "AA:BB:CC:DD:EE:02", 100L));
        assertFalse(BleCarTransport.shouldReuseConnectionCheck(
                "AA:BB:CC:DD:EE:02", 1_000L, "AA:BB:CC:DD:EE:99", 1_100L));

        assertTrue(BleCarTransport.shouldReuseConnectionCheck(
                "AA:BB:CC:DD:EE:02", 2_000L, "aa:bb:cc:dd:ee:02", 2_000L + BleCarTransport.CONNECTION_CACHE_TTL_MS - 1L));
        assertFalse(BleCarTransport.shouldReuseConnectionCheck(
                "AA:BB:CC:DD:EE:02", 2_000L, "aa:bb:cc:dd:ee:02", 2_000L + BleCarTransport.CONNECTION_CACHE_TTL_MS));
    }

    @Test
    public void genericKeyServiceCachesBondedProbeTargetAcrossTicksUntilTtlOrProfileChange() {
        GenericKeyProfile p1 = new GenericKeyProfile(
                "11:22:33:44:55:66",
                "XPENG_DK",
                GenericKeyProfile.MatchMode.EXACT_NAME,
                "",
                GenericKeyProfile.NO_MANUFACTURER_ID,
                "11:22:33:44:55:66",
                "",
                "");
        GenericKeyProfile p2 = new GenericKeyProfile(
                "11:22:33:44:55:77",
                "XPENG_DK",
                GenericKeyProfile.MatchMode.EXACT_NAME,
                "",
                GenericKeyProfile.NO_MANUFACTURER_ID,
                "11:22:33:44:55:77",
                "",
                "");

        assertFalse(GenericKeyService.shouldRefreshBondedProbeTarget(null, null, -1L, 5_000L));
        assertTrue(GenericKeyService.shouldRefreshBondedProbeTarget(null, p1, -1L, 5_000L));
        assertFalse(GenericKeyService.shouldRefreshBondedProbeTarget(
                p1, p1, 5_000L, 5_000L + GenericKeyService.BONDED_PROBE_TARGET_CACHE_TTL_MS - 1L));
        assertTrue(GenericKeyService.shouldRefreshBondedProbeTarget(
                p1, p1, 5_000L, 5_000L + GenericKeyService.BONDED_PROBE_TARGET_CACHE_TTL_MS));
        assertTrue(GenericKeyService.shouldRefreshBondedProbeTarget(p1, p2, 5_000L, 5_100L));
    }

    @Test
    public void wizardSystemNameFallbackSkipsWeakUnbondedBackgroundNoise() {
        assertFalse(GenericKeyBroadcastParser.shouldAllowWizardSystemNameLookup(
                false, false, -81, KeySetupWizardDialog.WEAK_UNNAMED_NOISE_DBM));
        assertFalse(GenericKeyBroadcastParser.shouldAllowWizardSystemNameLookup(
                false, false, -83, GenericKeyBindDialog.WEAK_UNNAMED_NOISE_DBM));

        assertTrue(GenericKeyBroadcastParser.shouldAllowWizardSystemNameLookup(
                false, false, -80, KeySetupWizardDialog.WEAK_UNNAMED_NOISE_DBM));
        assertTrue(GenericKeyBroadcastParser.shouldAllowWizardSystemNameLookup(
                true, false, -95, KeySetupWizardDialog.WEAK_UNNAMED_NOISE_DBM));
        assertTrue(GenericKeyBroadcastParser.shouldAllowWizardSystemNameLookup(
                false, true, -95, GenericKeyBindDialog.WEAK_UNNAMED_NOISE_DBM));
    }

    @Test
    public void wizardAndBindDialogEliminatePerPacketGetBondStateAndCancelStopTimers() throws IOException {
        String wizardSrc = readSourceFile("KeySetupWizardDialog.java");
        String bindSrc = readSourceFile("GenericKeyBindDialog.java");
        String galaxySvcSrc = readSourceFile("GalaxyProximityService.java");

        int wizardMergeIdx = wizardSrc.indexOf("private void mergeBleScanResult(");
        assertTrue("mergeBleScanResult must exist", wizardMergeIdx > 0);
        int wizardMergeEnd = wizardSrc.indexOf("private void startExtendedScan(", wizardMergeIdx);
        String wizardMergeBody = wizardSrc.substring(wizardMergeIdx, wizardMergeEnd);
        assertFalse("Wizard per-packet callback must not invoke synchronous getBondState() IPC",
                wizardMergeBody.contains("getBondState()"));
        assertTrue("Wizard per-packet callback must use pre-seeded bonded address set",
                wizardMergeBody.contains("seededBondedAddresses.contains(addr)"));
        assertTrue("Wizard stopLiveScan must cancel activeStopTimeout",
                wizardSrc.contains("main.removeCallbacks(activeStopTimeout)"));

        int bindScanIdx = bindSrc.indexOf("public void onScanResult(");
        assertTrue("GenericKeyBindDialog onScanResult must exist", bindScanIdx > 0);
        int bindScanEnd = bindSrc.indexOf("public void onScanFailed(", bindScanIdx);
        String bindScanBody = bindSrc.substring(bindScanIdx, bindScanEnd);
        assertFalse("Manual bind dialog per-packet callback must not invoke synchronous getBondState() IPC",
                bindScanBody.contains("getBondState()"));
        assertTrue("Manual bind dialog per-packet callback must use pre-seeded bonded address set",
                bindScanBody.contains("seededBondedAddresses.contains(addr)"));
        assertTrue("Manual bind dialog stopLiveScan must cancel activeStopTimeout",
                bindSrc.contains("main.removeCallbacks(activeStopTimeout)"));

        assertTrue("GalaxyProximityService must invalidate connection cache on ACL/BT link events",
                galaxySvcSrc.contains("proximity.invalidateConnectionCache()"));
    }

    private static String readSourceFile(String fileName) throws IOException {
        File[] candidates = new File[]{
                new File("src/main/java/com/otrong/carcontrol/phone/" + fileName),
                new File("android/app/src/main/java/com/otrong/carcontrol/phone/" + fileName)
        };
        File target = null;
        for (int i = 0; i < candidates.length; i++) {
            if (candidates[i].isFile()) {
                target = candidates[i];
                break;
            }
        }
        assertTrue("Source file not found: " + fileName, target != null);
        StringBuilder sb = new StringBuilder(8192);
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(target), StandardCharsets.UTF_8));
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
        } finally {
            reader.close();
        }
        return sb.toString();
    }
}
