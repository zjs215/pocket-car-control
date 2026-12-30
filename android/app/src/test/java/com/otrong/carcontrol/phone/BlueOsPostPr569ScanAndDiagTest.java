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

        // Even after Session 1 caches a BLE RPA, dual-mode watches (FB-261229-2AQ5 / DSPF: vivo WATCH GT D43)
        // MUST retain -BLE and 10-char "vivo WATCH" wake filters so 2nd-entry rotated BLE RPAs wake immediately!
        List<BlueOsWatchLink.WakeFilterSpec> cachedGt =
                BlueOsWatchLink.buildExtendedWakeScanFilterSpecs(
                        "AA:BB:CC:DD:AD:43", "6A:11:22:33:44:55", "vivo WATCH GT D43");
        Set<String> cachedGtNames = new HashSet<String>();
        for (int i = 0; i < cachedGt.size(); i++) {
            BlueOsWatchLink.WakeFilterSpec spec = cachedGt.get(i);
            assertFalse(spec.isWildcard());
            if (spec.kind() == BlueOsWatchLink.WakeFilterKind.DEVICE_NAME) {
                assertTrue(cachedGtNames.add(spec.value()));
            }
        }
        assertTrue(cachedGtNames.contains("vivo WATCH GT D43"));
        assertTrue(cachedGtNames.contains("vivo WATCH GT"));
        assertTrue(cachedGtNames.contains("vivo WATCH GT-BLE"));
        assertTrue(cachedGtNames.contains("vivo WATCH"));
        assertEquals(8, cachedGt.size());
    }

    @Test
    public void secondEntryRotatedRpaBypassesOldHandleSuppressionAndDemotesDeadUnconnectedCachedRpa() {
        String boundClassic = "AA:BB:CC:DD:AD:43";
        String session1CachedRpa = "6A:11:22:33:44:55";
        String session2RotatedRpa = "5E:99:88:77:66:55";

        // 1. Fast exit -> 2nd re-entry within 6s of read_status_1:
        //    Old boundClassic & session1CachedRpa stay suppressed, while a brand-new rotated BLE RPA wakes immediately!
        assertFalse(BlueOsWatchLink.isFreshRotatedRpaNameWake(
                BlueOsWatchLink.ScanMatchKind.BOUND_ADDRESS_ONLY, boundClassic, session1CachedRpa, boundClassic));
        assertFalse(BlueOsWatchLink.isFreshRotatedRpaNameWake(
                BlueOsWatchLink.ScanMatchKind.BOUND_ADDRESS_ONLY, boundClassic, session1CachedRpa, session1CachedRpa));
        assertTrue(BlueOsWatchLink.isFreshRotatedRpaNameWake(
                BlueOsWatchLink.ScanMatchKind.BOUND_ADDRESS_ONLY, boundClassic, session1CachedRpa, session2RotatedRpa));

        // 2. When vivo Health is restricted (gatt=false), cached RPA stays trusted on retry 0..1,
        //    demotes to stale at >=2 failures (enabling 10s interactive active scan without 5.5s dead direct-connect),
        //    and evicts at >=3 failures; NEVER demotes or evicts when OS BLE GATT is connected (vivo Health live)!
        assertFalse(BlueOsWatchLink.shouldTreatCachedBleRpaAsStale(
                session1CachedRpa, boundClassic, false, false, 1));
        assertTrue(BlueOsWatchLink.shouldTreatCachedBleRpaAsStale(
                session1CachedRpa, boundClassic, false, false, 2));
        assertFalse(BlueOsWatchLink.shouldEvictStaleCachedBleRpa(
                session1CachedRpa, boundClassic, false, false, 2));
        assertTrue(BlueOsWatchLink.shouldEvictStaleCachedBleRpa(
                session1CachedRpa, boundClassic, false, false, 3));

        // Coexistence hard guard: live OS GATT link NEVER treats cached RPA as stale or prefers active scan
        assertFalse(BlueOsWatchLink.shouldTreatCachedBleRpaAsStale(
                session1CachedRpa, boundClassic, true, false, 5));
        assertFalse(BlueOsWatchLink.shouldEvictStaleCachedBleRpa(
                session1CachedRpa, boundClassic, true, false, 5));
        assertFalse(BlueOsWatchLink.shouldPreferImmediateActiveScanOverStaleDirectConnect(3, false, true, true));
        assertTrue(BlueOsWatchLink.shouldPreferImmediateActiveScanOverStaleDirectConnect(2, false, false, true));
        assertFalse(BlueOsWatchLink.shouldPreferImmediateActiveScanOverStaleDirectConnect(1, false, false, true));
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

    @Test
    public void blueOsDiagSkipsBatteryUnrestrictedFalsePositiveOnOwnVivoOriginOsUnlessForceStopped() {
        WearConnectionDiagnostics.ObservedWearablePeer gt2 =
                new WearConnectionDiagnostics.ObservedWearablePeer(
                        "vivo WATCH GT2 FBB",
                        "8F:BB",
                        true,
                        true,
                        false,
                        "DUAL",
                        WearConnectionDiagnostics.PeerFamily.BLUEOS_WATCH);
        WearConnectionDiagnostics.CompanionAppSnapshot vivoDefaultOnOriginOs =
                new WearConnectionDiagnostics.CompanionAppSnapshot(
                        "com.vivo.health",
                        "vivo 运动健康",
                        true,
                        "7.1.4.63",
                        7010463L,
                        false,
                        true,
                        false);

        // 1. FB-261229-6QZY / 7A9T: on vivo/iQOO OriginOS own-brand phone, built-in vivo Health reports
        //    isIgnoringBatteryOptimizations=false without force-stop and offers no "无限制" toggle.
        WearConnectionDiagnostics.RuntimeSnapshot originOsNormalSnap =
                new WearConnectionDiagnostics.RuntimeSnapshot(
                        true,
                        true,
                        Collections.singletonList(gt2),
                        WearConnectionDiagnostics.CompanionAppSnapshot.missing("com.mi.health", "小米运动健康"),
                        vivoDefaultOnOriginOs,
                        WearConnectionDiagnostics.CompanionAppSnapshot.missing("com.huami.watch.hmwatchmanager", "Zepp"),
                        Collections.<String>emptyList(),
                        false,
                        "",
                        "",
                        VendorKeepAlive.RomFamily.VIVO_ORIGINOS);
        WearConnectionDiagnostics.Diagnosis originOsNormalDiag = WearConnectionDiagnostics.evaluate(
                WearDeviceMode.BLUEOS,
                true,
                XiaomiNodeDiscovery.Result.INACTIVE,
                "等待蓝河手表打开腕上车控（打开表端后自动连接）",
                false,
                false,
                originOsNormalSnap);
        assertEquals(WearConnectionDiagnostics.Verdict.WAITING_NON_VELA_CHANNEL, originOsNormalDiag.verdict());
        assertFalse(originOsNormalDiag.warning());
        assertFalse(originOsNormalDiag.hasModalGuidance());
        assertEquals("", originOsNormalDiag.quickActionPackage());

        // 2. If vivo Health is explicitly force-stopped on OriginOS, still warn using OriginOS battery path
        //    without calling OriginOS an "异厂系统" or asking for "省电无限制".
        WearConnectionDiagnostics.CompanionAppSnapshot vivoStoppedOnOriginOs =
                new WearConnectionDiagnostics.CompanionAppSnapshot(
                        "com.vivo.health",
                        "vivo 运动健康",
                        true,
                        "7.1.4.63",
                        7010463L,
                        false,
                        true,
                        true);
        WearConnectionDiagnostics.RuntimeSnapshot originOsStoppedSnap =
                new WearConnectionDiagnostics.RuntimeSnapshot(
                        true,
                        true,
                        Collections.singletonList(gt2),
                        WearConnectionDiagnostics.CompanionAppSnapshot.missing("com.mi.health", "小米运动健康"),
                        vivoStoppedOnOriginOs,
                        WearConnectionDiagnostics.CompanionAppSnapshot.missing("com.huami.watch.hmwatchmanager", "Zepp"),
                        Collections.<String>emptyList(),
                        false,
                        "",
                        "",
                        VendorKeepAlive.RomFamily.VIVO_ORIGINOS);
        WearConnectionDiagnostics.Diagnosis originOsStoppedDiag = WearConnectionDiagnostics.evaluate(
                WearDeviceMode.BLUEOS,
                true,
                XiaomiNodeDiscovery.Result.INACTIVE,
                "等待蓝河手表打开腕上车控",
                false,
                false,
                originOsStoppedSnap);
        assertEquals(WearConnectionDiagnostics.Verdict.BLUEOS_VIVO_HEALTH_RESTRICTED_OR_STOPPED,
                originOsStoppedDiag.verdict());
        assertTrue(originOsStoppedDiag.warning());
        assertTrue(originOsStoppedDiag.detail().contains("后台耗电管理"));
        assertFalse(originOsStoppedDiag.detail().contains("异厂系统"));
        assertEquals("打开「vivo 运动健康」应用设置", originOsStoppedDiag.quickActionButtonLabel());

        // 3. Third-party ROM (e.g. Xiaomi HyperOS) keeps flagging restricted vivo Health as before.
        WearConnectionDiagnostics.RuntimeSnapshot thirdPartySnap =
                new WearConnectionDiagnostics.RuntimeSnapshot(
                        true,
                        true,
                        Collections.singletonList(gt2),
                        WearConnectionDiagnostics.CompanionAppSnapshot.missing("com.mi.health", "小米运动健康"),
                        vivoDefaultOnOriginOs,
                        WearConnectionDiagnostics.CompanionAppSnapshot.missing("com.huami.watch.hmwatchmanager", "Zepp"),
                        Collections.<String>emptyList(),
                        false,
                        "",
                        "",
                        VendorKeepAlive.RomFamily.XIAOMI_HYPEROS);
        WearConnectionDiagnostics.Diagnosis thirdPartyDiag = WearConnectionDiagnostics.evaluate(
                WearDeviceMode.BLUEOS,
                true,
                XiaomiNodeDiscovery.Result.INACTIVE,
                "等待蓝河手表打开腕上车控",
                false,
                false,
                thirdPartySnap);
        assertEquals(WearConnectionDiagnostics.Verdict.BLUEOS_VIVO_HEALTH_RESTRICTED_OR_STOPPED,
                thirdPartyDiag.verdict());
        assertTrue(thirdPartyDiag.detail().contains("异厂系统"));
        assertEquals("设置「vivo 运动健康」省电无限制", thirdPartyDiag.quickActionButtonLabel());
    }
}
