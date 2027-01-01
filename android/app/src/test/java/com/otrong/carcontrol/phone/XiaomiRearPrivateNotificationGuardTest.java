package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class XiaomiRearPrivateNotificationGuardTest {

    private static File resolveProjectFile(String relativeFromModule) {
        List<String> candidates = Arrays.asList(
                relativeFromModule,
                "app/" + relativeFromModule,
                "android/app/" + relativeFromModule);
        for (String path : candidates) {
            File f = new File(path);
            if (f.isFile()) {
                return f;
            }
        }
        throw new AssertionError("File not found: " + relativeFromModule);
    }

    private static String readUtf8(String relativeFromModule) throws Exception {
        File f = resolveProjectFile(relativeFromModule);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void suppressesPassiveLiveIslandUpdatesOnLockedXiaomiRearDevicesWhilePreservingUrgentAndUnlockedPaths() {
        // Locked Xiaomi 17/18 Pro during passive BLE RSSI ranging or 60s lease renewal -> suppress rear popup
        assertTrue(GalaxyLiveIsland.shouldSuppressLockedRearScreenPassiveUpdate(
                true, true, false, false));

        // Unlocked Xiaomi 17/18 Pro -> show live quick-control notification immediately
        assertFalse(GalaxyLiveIsland.shouldSuppressLockedRearScreenPassiveUpdate(
                true, false, false, false));

        // Active power-off departure guard ("本轮不锁 / 立即上锁") or explicit action feedback -> do not suppress
        assertFalse(GalaxyLiveIsland.shouldSuppressLockedRearScreenPassiveUpdate(
                true, true, true, false));
        assertFalse(GalaxyLiveIsland.shouldSuppressLockedRearScreenPassiveUpdate(
                true, true, false, true));

        // Non-rear-screen phone -> preserve stock behavior
        assertFalse(GalaxyLiveIsland.shouldSuppressLockedRearScreenPassiveUpdate(
                false, true, false, false));
    }

    @Test
    public void subScreenSettingsGuidanceDistinguishesDirectOverlayFromNativeCardMode() {
        String directOpenedToast = XiaomiRearScreenModel.formatSubScreenSettingsToast(true, true);
        String directFallbackToast = XiaomiRearScreenModel.formatSubScreenSettingsToast(true, false);
        assertTrue(directOpenedToast.contains("取消勾选口袋车控"));
        assertTrue(directOpenedToast.contains("你有一条新消息"));
        assertEqualsText(directOpenedToast, directFallbackToast);

        String sysCardOpenedToast = XiaomiRearScreenModel.formatSubScreenSettingsToast(false, true);
        String sysCardFallbackToast = XiaomiRearScreenModel.formatSubScreenSettingsToast(false, false);
        assertTrue(sysCardOpenedToast.contains("取消勾选口袋车控"));
        assertTrue(sysCardFallbackToast.contains("取消勾选口袋车控"));

        String directStep2 = XiaomiRearScreenModel.buildStep2SubScreenNotificationGuideBody(true);
        assertTrue(directStep2.contains("无通知直显"));
        assertTrue(directStep2.contains("取消勾选"));
        assertTrue(directStep2.contains("你有一条新消息"));

        String sysCardStep2 = XiaomiRearScreenModel.buildStep2SubScreenNotificationGuideBody(false);
        assertTrue(sysCardStep2.contains("系统应用卡"));
        assertTrue(sysCardStep2.contains("我的应用"));
        assertTrue(sysCardStep2.contains("取消勾选"));
    }

    @Test
    public void backgroundDaemonsUseVisibilitySecretAndEveryPrivateNotificationProvidesPublicSummary() throws Exception {
        String bandSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/BandService.java");
        assertTrue("BandService must hide background keep-alive notice from secure lockscreen/rear screen",
                bandSrc.contains("Notification.VISIBILITY_SECRET"));
        assertFalse("BandService must not use VISIBILITY_PRIVATE",
                bandSrc.contains("Notification.VISIBILITY_PRIVATE"));

        String runtimeSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/ProximityMonitorRuntime.java");
        assertTrue("ProximityMonitorRuntime monitor notice must use VISIBILITY_SECRET",
                runtimeSrc.contains("Notification.VISIBILITY_SECRET"));
        assertFalse("ProximityMonitorRuntime monitor notice must not use VISIBILITY_PRIVATE",
                runtimeSrc.contains("Notification.VISIBILITY_PRIVATE"));

        List<String> privateNotifFiles = Arrays.asList(
                "src/main/java/com/otrong/carcontrol/phone/GalaxyLiveIsland.java",
                "src/main/java/com/otrong/carcontrol/phone/SmartVehicleAlerts.java",
                "src/main/java/com/otrong/carcontrol/phone/ActionRouter.java",
                "src/main/java/com/otrong/carcontrol/phone/ConfirmationCoordinator.java",
                "src/main/java/com/otrong/carcontrol/phone/ParkingReminder.java");
        for (String rel : privateNotifFiles) {
            String src = readUtf8(rel);
            int privateCount = countOccurrences(src, "Notification.VISIBILITY_PRIVATE");
            int publicVersionCount = countOccurrences(src, ".setPublicVersion(");
            assertTrue(rel + " expected at least 1 VISIBILITY_PRIVATE", privateCount >= 1);
            assertTrue(rel + " must attach .setPublicVersion(...) to every VISIBILITY_PRIVATE notification ("
                            + publicVersionCount + " vs " + privateCount + ")",
                    publicVersionCount >= privateCount);
        }
    }

    private static void assertEqualsText(String expected, String actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }
}
