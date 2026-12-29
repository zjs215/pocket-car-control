package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Stage S1 + S3 regression tests for vivo / iQOO BlueOS coexistence:
 * 1. Breaking shared-link service_missing permanent BluetoothGatt.refresh() deadlocks while capping
 *    post-exit refreshes so vivo Health notifications remain undisturbed (with gentle ~2-min unlocked
 *    self-heal and zero screen-off periodic refreshes);
 * 2. Hardware ScanFilter support for 31-byte shortened/suffix-stripped BLE advertisement watch names;
 * 3. Default WearDeviceMode.AUTO auto-detection CTA and tile highlight for system-paired BlueOS watches.
 */
public final class BlueOsStage1LifecycleAndDiscoveryTest {

    @Test
    public void interactiveScreenAllowsBoundedGattRefreshWhilePostExitAndPocketStayStrictlySuppressed() {
        // Initial miss refreshes once when not on cooldown
        assertTrue(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 0, false, false));
        assertTrue(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 0, false, true));

        // Same-attempt or active cooldown never refreshes
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(true, 0, false, true));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 2, true, true));

        // Pocket / screen-off (screenInteractive == false) never repeatedly wipes vivo Health GATT cache
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 1, false, false));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 2, false, false));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 4, false, false));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 8, false, false));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 12, false, false));

        // Interactive screen allows fast retry refresh (== 2), keeps a quiet post-exit window (3..7)
        // so vivo Health notifications are never disturbed after watch app exit, and permits a gentle
        // ~2-minute self-heal (>= 8 && % 4 == 0) while the phone remains unlocked on a desk/mount.
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 1, false, true));
        assertTrue(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 2, false, true));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 3, false, true));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 4, false, true));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 6, false, true));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 7, false, true));
        assertTrue(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 8, false, true));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 10, false, true));
        assertTrue(BlueOsCoexistencePolicy.shouldAllowGattRefreshOnMissingService(false, 12, false, true));
    }

    @Test
    public void hardwareWakeScanFiltersAppendShortenedWatchModelNameFor31ByteTruncatedBlueOsAdvertisements() {
        assertEquals("vivo WATCH 6", BlueOsWatchLink.shortenedBleAdvWatchName("vivo WATCH 6 C5F"));
        assertEquals("vivo WATCH GT", BlueOsWatchLink.shortenedBleAdvWatchName("vivo WATCH GT 8A2"));
        assertEquals("vivo WATCH GT 2", BlueOsWatchLink.shortenedBleAdvWatchName("vivo WATCH GT 2 B4D"));
        assertEquals("iQOO WATCH GT2", BlueOsWatchLink.shortenedBleAdvWatchName("iQOO WATCH GT2_A1B2"));
        assertEquals("", BlueOsWatchLink.shortenedBleAdvWatchName("vivo WATCH 6"));
        assertEquals("", BlueOsWatchLink.shortenedBleAdvWatchName("HUAWEI WATCH GT 6 A1B"));

        List<BlueOsWatchLink.WakeFilterSpec> baseSpecs = BlueOsWatchLink.buildWakeScanFilterSpecs(
                "C4:12:34:56:CD:03", "6A:11:22:33:44:55", "vivo WATCH 6 C5F");
        assertEquals(5, baseSpecs.size());

        List<BlueOsWatchLink.WakeFilterSpec> extendedSpecs = BlueOsWatchLink.buildExtendedWakeScanFilterSpecs(
                "C4:12:34:56:CD:03", "6A:11:22:33:44:55", "vivo WATCH 6 C5F");
        assertEquals(8, extendedSpecs.size());

        boolean foundFullName = false;
        boolean foundShortName = false;
        boolean foundBleTransportName = false;
        boolean found10CharPrefix = false;
        for (BlueOsWatchLink.WakeFilterSpec spec : extendedSpecs) {
            assertFalse(spec.isWildcard());
            if (spec.kind() == BlueOsWatchLink.WakeFilterKind.DEVICE_NAME) {
                if ("vivo WATCH 6 C5F".equals(spec.value())) foundFullName = true;
                if ("vivo WATCH 6".equals(spec.value())) foundShortName = true;
                if ("vivo WATCH 6-BLE".equals(spec.value())) foundBleTransportName = true;
                if ("vivo WATCH".equals(spec.value())) found10CharPrefix = true;
            }
        }
        assertTrue(foundFullName);
        assertTrue(foundShortName);
        assertTrue(foundBleTransportName);
        assertTrue(found10CharPrefix);
    }

    @Test
    public void defaultAutoModeSurfacesOneTapBlueOsSwitchPromptWhenPairedBlueOsWatchIsDetected() {
        List<BlueOsWatchLink.Candidate> mixedBonded = Arrays.asList(
                new BlueOsWatchLink.Candidate("11:22:33:44:55:66", "Xiaomi Buds 5", false),
                new BlueOsWatchLink.Candidate("C4:12:34:56:CD:03", "vivo WATCH 6 C5F", true),
                new BlueOsWatchLink.Candidate("AA:BB:CC:DD:EE:FF", "DEEPAL_SL03", false)
        );
        List<BlueOsWatchLink.Candidate> likely = BlueOsWatchLink.filterLikelyBlueOsCandidates(mixedBonded);
        assertEquals(1, likely.size());
        assertEquals("vivo WATCH 6 C5F", likely.get(0).name());
        assertEquals(0, BlueOsWatchLink.filterLikelyBlueOsCandidates(Collections.<BlueOsWatchLink.Candidate>emptyList()).size());

        // Without paired BlueOS watch, AUTO mode stays completely silent on BlueOS CTA
        assertFalse(WearableCardModel.shouldShowTopLevelBlueOsCta(
                WearDeviceMode.AUTO, false, false, false, ""));

        // With paired BlueOS watch and no active connection, AUTO mode surfaces one-tap switch & bind CTA
        assertTrue(WearableCardModel.shouldShowTopLevelBlueOsCta(
                WearDeviceMode.AUTO, false, false, false, "vivo WATCH 6 C5F"));
        assertEquals("检测到 vivo WATCH 6 C5F · 一键切换蓝河直连",
                WearableCardModel.topLevelBlueOsButtonText(
                        WearDeviceMode.AUTO, false, "", "vivo WATCH 6 C5F"));

        // Once another wearable is actively connected in AUTO mode, hide the BlueOS prompt
        assertFalse(WearableCardModel.shouldShowTopLevelBlueOsCta(
                WearDeviceMode.AUTO, false, true, true, "vivo WATCH 6 C5F"));

        // Device tile highlights unbound detected BlueOS watch in AUTO mode when no wear version is active
        WearVersionTracker.Snapshot emptySnap = new WearVersionTracker.Snapshot(
                "", WearVersionTracker.LABEL_VELA, false, "", "", false);
        assertEquals("检测到蓝河手表 · 待绑定",
                WearableCardModel.deviceTileSummary(
                        WearDeviceMode.AUTO, emptySnap, "", false, "", false, "", true));
        assertTrue(WearableCardModel.isDeviceTileHighlighted(
                WearDeviceMode.AUTO, emptySnap, "", false, false, false, true));
    }
}
