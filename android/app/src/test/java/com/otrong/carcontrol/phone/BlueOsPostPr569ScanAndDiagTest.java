package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class BlueOsPostPr569ScanAndDiagTest {

    @Test
    public void uncachedDualModeGt2AndWatch5WakeFiltersCoverSpacedSuffixBleTransportAnd10CharPrefix() {
        List<BlueOsWatchLink.WakeFilterSpec> gt2Specs =
                BlueOsWatchLink.buildExtendedWakeScanFilterSpecs(
                        "AA:BB:CC:DD:10:99", "", "vivo WATCH GT2 099");
        Set<String> gt2Names = new HashSet<String>();
        for (int i = 0; i < gt2Specs.size(); i++) {
            BlueOsWatchLink.WakeFilterSpec spec = gt2Specs.get(i);
            assertFalse(spec.isWildcard());
            if (spec.kind() == BlueOsWatchLink.WakeFilterKind.DEVICE_NAME) {
                assertTrue("Duplicate DEVICE_NAME filter: " + spec.value(), gt2Names.add(spec.value()));
            }
        }
        assertTrue(gt2Names.contains("vivo WATCH GT2 099"));
        assertTrue(gt2Names.contains("vivo WATCH GT2"));
        assertTrue(gt2Names.contains("vivo WATCH GT 2"));
        assertTrue(gt2Names.contains("vivo WATCH GT 2 099"));
        assertTrue(gt2Names.contains("vivo WATCH GT2-BLE"));
        assertTrue(gt2Names.contains("vivo WATCH GT 2-BLE"));
        assertTrue(gt2Names.contains("vivo WATCH"));

        List<BlueOsWatchLink.WakeFilterSpec> watch5Specs =
                BlueOsWatchLink.buildExtendedWakeScanFilterSpecs(
                        "AA:BB:CC:DD:2E:27", "", "vivo WATCH 5 E27");
        Set<String> watch5Names = new HashSet<String>();
        for (int i = 0; i < watch5Specs.size(); i++) {
            BlueOsWatchLink.WakeFilterSpec spec = watch5Specs.get(i);
            assertFalse(spec.isWildcard());
            if (spec.kind() == BlueOsWatchLink.WakeFilterKind.DEVICE_NAME) {
                assertTrue(watch5Names.add(spec.value()));
            }
        }
        assertTrue(watch5Names.contains("vivo WATCH 5 E27"));
        assertTrue(watch5Names.contains("vivo WATCH 5"));
        assertTrue(watch5Names.contains("vivo WATCH 5-BLE"));
        assertTrue(watch5Names.contains("vivo WATCH"));

        // Once BLE RPA is cached, filter list stays minimal
        List<BlueOsWatchLink.WakeFilterSpec> cachedWatch6 =
                BlueOsWatchLink.buildExtendedWakeScanFilterSpecs(
                        "C4:12:34:56:CD:03", "6A:11:22:33:44:55", "vivo WATCH 6 C5F");
        assertEquals(6, cachedWatch6.size());
    }

    @Test
    public void interactiveUncachedWatchUses10sActiveScanCooldownWithinStrictScanBudget() {
        assertEquals(10_000L, BlueOsWatchLink.activeScanCooldownMs(true, false));
        assertEquals(25_000L, BlueOsWatchLink.activeScanCooldownMs(true, true));
        assertEquals(25_000L, BlueOsWatchLink.activeScanCooldownMs(false, false));

        // 12s after first active scan timeout: interactive + uncached escalates if scan budget allows
        assertTrue(BlueOsWatchLink.shouldEscalateToActiveRpaScan(
                false, true, false, 22_500L, 10_500L, true, true, false));
        // Scan budget exhausted -> never escalates even after 10s
        assertFalse(BlueOsWatchLink.shouldEscalateToActiveRpaScan(
                false, true, false, 22_500L, 10_500L, false, true, false));
        // Cached RPA or screen-off keeps 25s cooldown
        assertFalse(BlueOsWatchLink.shouldEscalateToActiveRpaScan(
                false, true, false, 22_500L, 10_500L, true, true, true));
        assertFalse(BlueOsWatchLink.shouldEscalateToActiveRpaScan(
                false, true, false, 22_500L, 10_500L, true, false, false));
    }

    @Test
    public void blueOsModeFlagsRestrictedVivoHealthWhenGattChannelIsAbsent() {
        WearConnectionDiagnostics.ObservedWearablePeer gt2ClassicOnly =
                new WearConnectionDiagnostics.ObservedWearablePeer(
                        "vivo WATCH GT2 099",
                        "10:99",
                        true,
                        true,
                        false,
                        "DUAL",
                        WearConnectionDiagnostics.PeerFamily.BLUEOS_WATCH);
        WearConnectionDiagnostics.CompanionAppSnapshot vivoRestricted =
                new WearConnectionDiagnostics.CompanionAppSnapshot(
                        "com.vivo.health",
                        "vivo 运动健康",
                        true,
                        "7.1.3.13",
                        7010313L,
                        false,
                        true,
                        false);
        WearConnectionDiagnostics.RuntimeSnapshot snap =
                new WearConnectionDiagnostics.RuntimeSnapshot(
                        true,
                        true,
                        Collections.singletonList(gt2ClassicOnly),
                        WearConnectionDiagnostics.CompanionAppSnapshot.missing("com.mi.health", "小米运动健康"),
                        vivoRestricted,
                        WearConnectionDiagnostics.CompanionAppSnapshot.missing("com.huami.watch.hmwatchmanager", "Zepp"),
                        Collections.<String>emptyList(),
                        false,
                        "",
                        "");

        WearConnectionDiagnostics.Diagnosis diag = WearConnectionDiagnostics.evaluate(
                WearDeviceMode.BLUEOS,
                true,
                XiaomiNodeDiscovery.Result.INACTIVE,
                "等待蓝河手表打开腕上车控（打开表端后自动连接）",
                false,
                false,
                snap);

        assertEquals(WearConnectionDiagnostics.Verdict.BLUEOS_VIVO_HEALTH_RESTRICTED_OR_STOPPED, diag.verdict());
        assertTrue(diag.warning());
        assertTrue(diag.hasModalGuidance());
        assertEquals("com.vivo.health", diag.quickActionPackage());
        assertTrue(diag.headline().contains("vivo WATCH GT2 099"));
        assertTrue(diag.detail().contains("无限制"));
        assertTrue(diag.detail().contains("腕上车控"));

        // When vivo Health is already unrestricted (or GATT is live), no warning is raised
        WearConnectionDiagnostics.CompanionAppSnapshot vivoOk =
                new WearConnectionDiagnostics.CompanionAppSnapshot(
                        "com.vivo.health", "vivo 运动健康", true, "7.1.3.13", 7010313L, true, true, false);
        WearConnectionDiagnostics.RuntimeSnapshot okSnap =
                new WearConnectionDiagnostics.RuntimeSnapshot(
                        true, true, Collections.singletonList(gt2ClassicOnly),
                        null, vivoOk, null, Collections.<String>emptyList(), false, "", "");
        WearConnectionDiagnostics.Diagnosis okDiag = WearConnectionDiagnostics.evaluate(
                WearDeviceMode.BLUEOS,
                true,
                XiaomiNodeDiscovery.Result.INACTIVE,
                "等待蓝河手表打开腕上车控",
                false,
                false,
                okSnap);
        assertEquals(WearConnectionDiagnostics.Verdict.WAITING_NON_VELA_CHANNEL, okDiag.verdict());
        assertFalse(okDiag.warning());
    }
}
