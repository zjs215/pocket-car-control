package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class WashModeEntryPointsTest {

    @Test
    public void bluetoothKeyCardHidesQuickWashButtonWhileIdleAndExposesBannerWhenActiveOrAwaitingExit() {
        assertFalse(BluetoothKeyPanelController.shouldShowQuickWashBanner(false, 0L));
        assertFalse(BluetoothKeyPanelController.shouldShowQuickWashBanner(true, 0L));
        assertFalse(BluetoothKeyPanelController.shouldShowQuickWashBanner(false, 120_000L));
        assertFalse(BluetoothKeyPanelController.shouldShowQuickWashBanner(false, GalaxyWashMode.WAIT_FOR_EXIT));

        assertTrue(BluetoothKeyPanelController.shouldShowQuickWashBanner(true, 120_000L));
        assertTrue(BluetoothKeyPanelController.shouldShowQuickWashBanner(true, GalaxyWashMode.MANUAL));
        assertTrue(BluetoothKeyPanelController.shouldShowQuickWashBanner(true, GalaxyWashMode.WAIT_FOR_EXIT));
    }

    @Test
    public void nearLockLiveNotificationRemovesWashStartButtonAndOnlyShowsRestoreDuringActivePause() throws Exception {
        assertFalse(GalaxyLiveIsland.shouldShowWashRestoreAction(0L));
        assertFalse(GalaxyLiveIsland.shouldShowWashRestoreAction(GalaxyWashMode.WAIT_FOR_EXIT));
        assertTrue(GalaxyLiveIsland.shouldShowWashRestoreAction(60_000L));
        assertTrue(GalaxyLiveIsland.shouldShowWashRestoreAction(GalaxyWashMode.MANUAL));

        Path liveIslandPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/GalaxyLiveIsland.java",
                "src/main/java/com/otrong/carcontrol/phone/GalaxyLiveIsland.java");
        String liveIslandSrc = new String(Files.readAllBytes(liveIslandPath), StandardCharsets.UTF_8);
        assertFalse(liveIslandSrc.contains("\"恢复\" : \"洗车\""));
        assertTrue(liveIslandSrc.contains("\"恢复\", wash)"));
        assertTrue(liveIslandSrc.contains("\"× 本轮不再显示\""));
    }

    @Test
    public void secondarySettingsAndMonitorNotificationRetainWashControlsAndExitReset() {
        assertEquals("开启洗车模式", GalaxyUnlockProfileDialogs.washSettingsToggleLabel(0L));
        assertEquals("结束洗车模式", GalaxyUnlockProfileDialogs.washSettingsToggleLabel(60_000L));
        assertEquals("结束洗车模式", GalaxyUnlockProfileDialogs.washSettingsToggleLabel(GalaxyWashMode.MANUAL));
        assertEquals("立即恢复靠近解锁",
                GalaxyUnlockProfileDialogs.washSettingsToggleLabel(GalaxyWashMode.WAIT_FOR_EXIT));

        assertEquals("洗车暂停", KeySetupAdvisor.washNotificationActionLabel(0L));
        assertEquals("结束洗车", KeySetupAdvisor.washNotificationActionLabel(60_000L));
    }

    private static Path resolveProjectFile(String fromRepoRoot, String fromModuleDir) {
        Path p1 = Paths.get(fromModuleDir);
        if (Files.isRegularFile(p1)) return p1;
        Path p2 = Paths.get("app", fromModuleDir);
        if (Files.isRegularFile(p2)) return p2;
        return Paths.get("..", fromRepoRoot);
    }
}
