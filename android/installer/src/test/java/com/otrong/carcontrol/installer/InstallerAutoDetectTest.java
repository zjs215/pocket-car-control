package com.otrong.carcontrol.installer;

import com.otrong.carcontrol.wear.WearDeviceClassifier;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit tests verifying shared {@link WearDeviceClassifier} profile-key mapping,
 * {@link CompanionBridge} deep-link exact-model handoff, and {@link InstallerAutoDetector}
 * single-device zero-tap match, active-connected disambiguation, multi-device ranking,
 * Android 12+ permission CTA gating, and BlueOS / Zepp / closed-RTOS wrong-door triage.
 */
public class InstallerAutoDetectTest {

    @Test
    public void everySharedClassifierInstallerProfileKeyMapsCleanlyToKnownWearableProfile() {
        String[] sampleDevices = new String[]{
                "小米手环 8 Pro NFC版",
                "小米手环 9 Pro 3A4F",
                "Xiaomi Smart Band 10 Pro",
                "Xiaomi Smart Band 9",
                "Xiaomi Watch H1",
                "Xiaomi Watch S3",
                "Xiaomi Watch S4 eSIM",
                "Xiaomi Watch S5",
                "Xiaomi Watch S6",
                "REDMI Watch 5",
                "REDMI Watch 6",
                "REDMI Watch 7",
                "Xiaomi Watch 5",
                "Xiaomi Watch 2 Pro",
                "OPPO Watch 4 Pro",
                "OnePlus Watch 2",
                "Samsung Galaxy Watch7",
                "TicWatch Pro 5 Enduro",
                "HUAWEI WATCH 4 Pro",
                "Pixel Watch 3"
        };
        for (int i = 0; i < sampleDevices.length; i++) {
            String name = sampleDevices[i];
            WearDeviceClassifier.Classification cls = WearDeviceClassifier.classify(name);
            assertTrue("Expected installer-supported wearable for " + name,
                    cls.ecosystem().isInstallerSupported());
            WearableProfile resolved = WearableProfile.known(cls.installerProfileKey());
            assertNotNull("Expected non-null WearableProfile for key "
                    + cls.installerProfileKey() + " from " + name, resolved);
        }
    }

    @Test
    public void companionBridgeDeepLinkResolvesExactDetectedProfileAndNormalizesMac() {
        CompanionBridge.LaunchRequest req = CompanionBridge.parseLaunchRequest(
                "wearable",
                "vela",
                true,
                true,
                true,
                "理想汽车",
                "BAND_9_PRO",
                "aa-bb-cc-11-22-33",
                "小米手环 9 Pro");
        assertEquals(CompanionBridge.TargetTab.WEARABLE, req.targetTab());
        assertEquals("BAND_9_PRO", req.detectedProfileKey());
        assertEquals("AA:BB:CC:11:22:33", req.detectedBtAddress());
        assertEquals("小米手环 9 Pro", req.detectedBtName());
        assertEquals(WearableProfile.BAND_9_PRO,
                CompanionBridge.resolveProfileForLaunch(
                        req, WearableProfile.WATCH_5, WearableProfile.BAND_8_PRO));
        assertEquals("✦ 已由口袋车控自动匹配：小米手环 9 Pro · 点此重选 ›",
                InstallerAutoDetector.formatCompanionDeepLinkBanner(req.detectedBtName(), "小米手环 9 Pro"));

        // Falls back cleanly to legacy wearModeHint when detectedProfileKey is absent
        CompanionBridge.LaunchRequest legacyWatchHint = CompanionBridge.parseLaunchRequest(
                "wearable", "android_watch", true, true, true, "小鹏");
        assertEquals(WearableProfile.WATCH_5,
                CompanionBridge.resolveProfileForLaunch(
                        legacyWatchHint, WearableProfile.BAND_10_PRO, WearableProfile.BAND_10_PRO));
    }

    @Test
    public void android12UngrantedPermissionYieldsOneTapPermissionCtaState() {
        assertTrue(InstallerAutoDetector.needsBluetoothConnectPermission(31, false));
        assertFalse(InstallerAutoDetector.needsBluetoothConnectPermission(31, true));
        assertFalse(InstallerAutoDetector.needsBluetoothConnectPermission(30, false));

        InstallerAutoDetector.Resolution res = InstallerAutoDetector.evaluate(
                InstallerAutoDetector.PermissionState.NEEDS_BLUETOOTH_CONNECT,
                Collections.<InstallerAutoDetector.RawBondedPeer>emptyList(),
                true);
        assertEquals(InstallerAutoDetector.ResolutionKind.NEEDS_PERMISSION, res.kind());
        assertNull(res.primaryMatch());
        assertTrue(res.candidates().isEmpty());
    }

    @Test
    public void singlePairedSupportedWearableIgnoresEarbudsAndCarAudioForZeroTapPreselect() {
        List<InstallerAutoDetector.RawBondedPeer> peers = Arrays.asList(
                new InstallerAutoDetector.RawBondedPeer(
                        "11:22:33:44:55:01", "AirPods Pro", true, 0x0400, 0x0418, null),
                new InstallerAutoDetector.RawBondedPeer(
                        "11:22:33:44:55:02", "Lynk&Co Audio", true, 0x0400,
                        WearDeviceClassifier.BT_CLASS_CAR_AUDIO, null),
                new InstallerAutoDetector.RawBondedPeer(
                        "a2:10:20:30:40:55", "Xiaomi Smart Band 9 Pro 4055", false,
                        WearDeviceClassifier.BT_MAJOR_WEARABLE, 0x0704, null)
        );
        InstallerAutoDetector.Resolution res = InstallerAutoDetector.evaluate(
                InstallerAutoDetector.PermissionState.GRANTED, peers, true);
        assertEquals(InstallerAutoDetector.ResolutionKind.SINGLE_MATCH, res.kind());
        assertNotNull(res.primaryMatch());
        assertEquals(WearableProfile.BAND_9_PRO, res.primaryMatch().profile());
        assertEquals("A2:10:20:30:40:55", res.primaryMatch().address());
        assertEquals("✦ 已根据系统蓝牙自动匹配：Xiaomi Smart Band 9 Pro 4055 · 点此重选 ›",
                InstallerAutoDetector.formatBluetoothAutoMatchBanner(
                        res.primaryMatch().displayLabel("小米手环 9 Pro")));
    }

    @Test
    public void singleActivelyConnectedWearableWinsOverDisconnectedOldDrawerBandWhileKeepingBothInCatalog() {
        List<InstallerAutoDetector.RawBondedPeer> peers = Arrays.asList(
                new InstallerAutoDetector.RawBondedPeer(
                        "A2:10:20:30:40:01", "小米手环 8 Pro", false,
                        WearDeviceClassifier.BT_MAJOR_WEARABLE, 0x0704, null),
                new InstallerAutoDetector.RawBondedPeer(
                        "A2:10:20:30:40:02", "Xiaomi Watch S4", true,
                        WearDeviceClassifier.BT_MAJOR_WEARABLE, 0x0704, null)
        );
        InstallerAutoDetector.Resolution res = InstallerAutoDetector.evaluate(
                InstallerAutoDetector.PermissionState.GRANTED, peers, true);
        assertEquals(InstallerAutoDetector.ResolutionKind.SINGLE_MATCH, res.kind());
        assertNotNull(res.primaryMatch());
        assertEquals(WearableProfile.WATCH_S4, res.primaryMatch().profile());
        assertEquals("A2:10:20:30:40:02", res.primaryMatch().address());
        // Both remain available in catalog list with the connected watch ranked #1
        assertEquals(2, res.candidates().size());
        assertEquals(WearableProfile.WATCH_S4, res.candidates().get(0).profile());
        assertEquals(WearableProfile.BAND_8_PRO, res.candidates().get(1).profile());
    }

    @Test
    public void multipleEquallyPairedOrConnectedWearablesYieldMultipleMatchesWithoutBlindGuessing() {
        List<InstallerAutoDetector.RawBondedPeer> twoDisconnected = Arrays.asList(
                new InstallerAutoDetector.RawBondedPeer(
                        "A2:10:20:30:40:01", "REDMI Watch 5", false,
                        WearDeviceClassifier.BT_MAJOR_WEARABLE, 0x0704, null),
                new InstallerAutoDetector.RawBondedPeer(
                        "A2:10:20:30:40:02", "OPPO Watch 4 Pro", false,
                        WearDeviceClassifier.BT_MAJOR_WEARABLE, 0x0704, null)
        );
        InstallerAutoDetector.Resolution res1 = InstallerAutoDetector.evaluate(
                InstallerAutoDetector.PermissionState.GRANTED, twoDisconnected, true);
        assertEquals(InstallerAutoDetector.ResolutionKind.MULTIPLE_MATCHES, res1.kind());
        assertNull(res1.primaryMatch());
        assertEquals(2, res1.candidates().size());

        List<InstallerAutoDetector.RawBondedPeer> twoConnected = Arrays.asList(
                new InstallerAutoDetector.RawBondedPeer(
                        "A2:10:20:30:40:01", "REDMI Watch 6", true,
                        WearDeviceClassifier.BT_MAJOR_WEARABLE, 0x0704, null),
                new InstallerAutoDetector.RawBondedPeer(
                        "A2:10:20:30:40:02", "HUAWEI WATCH 4", true,
                        WearDeviceClassifier.BT_MAJOR_WEARABLE, 0x0704, null)
        );
        InstallerAutoDetector.Resolution res2 = InstallerAutoDetector.evaluate(
                InstallerAutoDetector.PermissionState.GRANTED, twoConnected, true);
        assertEquals(InstallerAutoDetector.ResolutionKind.MULTIPLE_MATCHES, res2.kind());
        assertNull(res2.primaryMatch());
        assertEquals(2, res2.candidates().size());
    }

    @Test
    public void customNicknamedBandBoundInSharedPrefsIsStillRecognizedByRememberedMac() {
        List<InstallerAutoDetector.RawBondedPeer> peers = Collections.singletonList(
                new InstallerAutoDetector.RawBondedPeer(
                        "A2:10:20:30:40:99", "阿明的运动腕带", true,
                        WearDeviceClassifier.BT_MAJOR_WEARABLE, 0x0704, WearableProfile.BAND_10_PRO)
        );
        InstallerAutoDetector.Resolution res = InstallerAutoDetector.evaluate(
                InstallerAutoDetector.PermissionState.GRANTED, peers, true);
        assertEquals(InstallerAutoDetector.ResolutionKind.SINGLE_MATCH, res.kind());
        assertEquals(WearableProfile.BAND_10_PRO, res.primaryMatch().profile());
        assertEquals("A2:10:20:30:40:99", res.primaryMatch().address());
    }

    @Test
    public void blueOsZeppAndClosedRtosOnlyPairingsRenderExplicitWrongDoorTriageGuidance() {
        InstallerAutoDetector.Resolution blueOsRes = InstallerAutoDetector.evaluate(
                InstallerAutoDetector.PermissionState.GRANTED,
                Collections.singletonList(new InstallerAutoDetector.RawBondedPeer(
                        "B1:22:33:44:55:66", "vivo WATCH 3", true,
                        WearDeviceClassifier.BT_MAJOR_WEARABLE, 0x0704, null)),
                true);
        assertEquals(InstallerAutoDetector.ResolutionKind.TRIAGE_ONLY, blueOsRes.kind());
        assertNotNull(blueOsRes.triageNotice());
        assertEquals(InstallerAutoDetector.TriageKind.BLUEOS_NO_INSTALLER_NEEDED,
                blueOsRes.triageNotice().kind());
        assertTrue(blueOsRes.triageNotice().body().contains("应用商店"));
        assertEquals("打开口袋车控", blueOsRes.triageNotice().actionLabel());

        InstallerAutoDetector.Resolution zeppRes = InstallerAutoDetector.evaluate(
                InstallerAutoDetector.PermissionState.GRANTED,
                Collections.singletonList(new InstallerAutoDetector.RawBondedPeer(
                        "B2:22:33:44:55:66", "Amazfit Balance", false,
                        WearDeviceClassifier.BT_MAJOR_WEARABLE, 0x0704, null)),
                false);
        assertEquals(InstallerAutoDetector.ResolutionKind.TRIAGE_ONLY, zeppRes.kind());
        assertEquals(InstallerAutoDetector.TriageKind.ZEPP_USE_ZEPP_APP,
                zeppRes.triageNotice().kind());
        assertTrue(zeppRes.triageNotice().body().contains("Zepp"));
        assertTrue(zeppRes.triageNotice().body().contains("应用商店"));
        assertTrue(zeppRes.triageNotice().body().contains("口袋车控"));
        assertFalse(zeppRes.triageNotice().body().contains("腕上车控"));
        assertEquals("前往安装口袋车控", zeppRes.triageNotice().actionLabel());

        InstallerAutoDetector.Resolution rw4Res = InstallerAutoDetector.evaluate(
                InstallerAutoDetector.PermissionState.GRANTED,
                Collections.singletonList(new InstallerAutoDetector.RawBondedPeer(
                        "B3:22:33:44:55:66", "Redmi Watch 4", true,
                        WearDeviceClassifier.BT_MAJOR_WEARABLE, 0x0704, null)),
                true);
        assertEquals(InstallerAutoDetector.ResolutionKind.TRIAGE_ONLY, rw4Res.kind());
        assertEquals(InstallerAutoDetector.TriageKind.UNSUPPORTED_CLOSED_RTOS,
                rw4Res.triageNotice().kind());
        assertEquals("仅使用手机端口袋车控", rw4Res.triageNotice().actionLabel());

        // Catalog search lookup hint also recognizes BlueOS and Zepp queries directly
        InstallerAutoDetector.TriageNotice blueOsLookup =
                InstallerAutoDetector.describeEcosystemLookupHint("iQOO WATCH GT", true);
        assertNotNull(blueOsLookup);
        assertEquals(InstallerAutoDetector.TriageKind.BLUEOS_NO_INSTALLER_NEEDED, blueOsLookup.kind());

        InstallerAutoDetector.Resolution huaweiGt7Res = InstallerAutoDetector.evaluate(
                InstallerAutoDetector.PermissionState.GRANTED,
                Collections.singletonList(new InstallerAutoDetector.RawBondedPeer(
                        "B4:22:33:44:55:66", "HUAWEI WATCH GT 7-E64", true,
                        WearDeviceClassifier.BT_MAJOR_WEARABLE, 0x0704, null)),
                true);
        assertEquals(InstallerAutoDetector.ResolutionKind.TRIAGE_ONLY, huaweiGt7Res.kind());
        assertNotNull(huaweiGt7Res.triageNotice());
        assertEquals(InstallerAutoDetector.TriageKind.HUAWEI_LITE_USE_HEALTH_HAP,
                huaweiGt7Res.triageNotice().kind());
        assertTrue(huaweiGt7Res.triageNotice().body().contains(".hap"));
        assertEquals("打开口袋车控", huaweiGt7Res.triageNotice().actionLabel());

        InstallerAutoDetector.TriageNotice huaweiLookup =
                InstallerAutoDetector.describeEcosystemLookupHint("HUAWEI WATCH GT 7", true);
        assertNotNull(huaweiLookup);
        assertEquals(InstallerAutoDetector.TriageKind.HUAWEI_LITE_USE_HEALTH_HAP, huaweiLookup.kind());

        InstallerAutoDetector.Resolution huaweiWatch5Res = InstallerAutoDetector.evaluate(
                InstallerAutoDetector.PermissionState.GRANTED,
                Collections.singletonList(new InstallerAutoDetector.RawBondedPeer(
                        "B5:22:33:44:55:66", "HUAWEI WATCH 5-A3F", true,
                        WearDeviceClassifier.BT_MAJOR_WEARABLE, 0x0704, null)),
                true);
        assertEquals(InstallerAutoDetector.ResolutionKind.TRIAGE_ONLY, huaweiWatch5Res.kind());
        assertNotNull(huaweiWatch5Res.triageNotice());
        assertEquals(InstallerAutoDetector.TriageKind.HUAWEI_STAGE_USE_HDC_HAP,
                huaweiWatch5Res.triageNotice().kind());
        assertTrue(huaweiWatch5Res.triageNotice().body().contains("Stage"));
        assertTrue(huaweiWatch5Res.triageNotice().body().contains("hdc install"));
        assertEquals("打开口袋车控", huaweiWatch5Res.triageNotice().actionLabel());

        InstallerAutoDetector.TriageNotice huaweiStageLookup =
                InstallerAutoDetector.describeEcosystemLookupHint("RTS-AL00", true);
        assertNotNull(huaweiStageLookup);
        assertEquals(InstallerAutoDetector.TriageKind.HUAWEI_STAGE_USE_HDC_HAP, huaweiStageLookup.kind());
    }
}
