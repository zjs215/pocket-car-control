package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class WearableCardModelTest {

    @Test public void headerStatusAppendsWearVersionOnlyWhenConnected() {
        assertEquals("通信未启动",
                WearableCardModel.headerStatusText("已收到手环消息", false, "0.7.4"));
        assertFalse(WearableCardModel.isConnectedLinkStatus("已收到手环消息", false));

        assertEquals("应用已连接 · 表端 v0.7.4",
                WearableCardModel.headerStatusText("已收到手环消息", true, "0.7.4"));
        assertTrue(WearableCardModel.isConnectedLinkStatus("已收到手环消息", true));

        assertEquals("应用已连接",
                WearableCardModel.headerStatusText("已收到手表消息", true, ""));
        assertEquals("手表已连接 · 表端 v0.7.4",
                WearableCardModel.headerStatusText("手表已连接 · Watch S4", true, "0.7.4"));

        assertEquals("设备已连接，等待打开腕上车控",
                WearableCardModel.headerStatusText("手环已连接，等待打开腕上车控", true, "0.7.4"));
        assertFalse(WearableCardModel.isConnectedLinkStatus("手环已连接，等待打开腕上车控", true));
    }

    @Test public void progressiveDisclosureHidesSteadyStateSetupButtonsAndSurfacesAlerts() {
        // Primary Start CTA avoids duplicating header Switch in steady state; surfaces only for installer handshake prompt.
        assertFalse(WearableCardModel.shouldShowPrimaryStartCta(false));
        assertFalse(WearableCardModel.shouldShowPrimaryStartCta(false, false));
        assertTrue(WearableCardModel.shouldShowPrimaryStartCta(false, true));
        assertFalse(WearableCardModel.shouldShowPrimaryStartCta(true, true));

        // Installer CTA hides in normal installed/connected steady state, shows on first-time or update.
        assertFalse(WearableCardModel.shouldShowTopLevelInstallerCta(
                WearDeviceMode.XIAOMI_VELA, "0.7.4", "0.7.4", true));
        assertFalse(WearableCardModel.shouldShowTopLevelInstallerCta(
                WearDeviceMode.XIAOMI_VELA, "0.7.4", "", false));
        assertFalse(WearableCardModel.shouldShowTopLevelInstallerCta(
                WearDeviceMode.AUTO, "", "", true));
        assertTrue(WearableCardModel.shouldShowTopLevelInstallerCta(
                WearDeviceMode.XIAOMI_VELA, "", "", false));
        assertTrue(WearableCardModel.shouldShowTopLevelInstallerCta(
                WearDeviceMode.XIAOMI_VELA, "0.7.4", "0.7.5", true));
        assertFalse(WearableCardModel.shouldShowTopLevelInstallerCta(
                WearDeviceMode.BLUEOS, "", "0.7.5", false));
        assertFalse(WearableCardModel.shouldShowTopLevelInstallerCta(
                WearDeviceMode.ZEPP_OS, "", "0.7.5", false));

        // BlueOS top-level CTA shows when unbound or disconnected while running, hides once connected.
        assertTrue(WearableCardModel.shouldShowTopLevelBlueOsCta(
                WearDeviceMode.BLUEOS, false, false, false));
        assertTrue(WearableCardModel.shouldShowTopLevelBlueOsCta(
                WearDeviceMode.BLUEOS, true, true, false));
        assertFalse(WearableCardModel.shouldShowTopLevelBlueOsCta(
                WearDeviceMode.BLUEOS, true, true, true));
        assertFalse(WearableCardModel.shouldShowTopLevelBlueOsCta(
                WearDeviceMode.XIAOMI_VELA, false, true, false));

        // Zepp top-level CTA shows when unbound, quick-pair armed, or pending pair; hides once paired & normal.
        assertTrue(WearableCardModel.shouldShowTopLevelZeppCta(
                WearDeviceMode.ZEPP_OS, false, false, false));
        assertTrue(WearableCardModel.shouldShowTopLevelZeppCta(
                WearDeviceMode.ZEPP_OS, true, false, true));
        assertTrue(WearableCardModel.shouldShowTopLevelZeppCta(
                WearDeviceMode.ZEPP_OS, false, true, true));
        assertFalse(WearableCardModel.shouldShowTopLevelZeppCta(
                WearDeviceMode.ZEPP_OS, false, false, true));
    }

    @Test public void dialTileSummaryStripsPrefixAndHandlesDefaultAndCustomProfiles() {
        assertEquals("默认车图与按键", WearableCardModel.dialTileSummary(null));
        assertEquals("默认车图与按键", WearableCardModel.dialTileSummary(WearDialConfig.Snapshot.DEFAULT));

        WearDialConfig.Snapshot customizedKeys = new WearDialConfig.Snapshot(
                WearDialConfig.TextScale.MEDIUM,
                2L,
                new WearDialConfig.BrandProfile(
                        WearDialConfig.CarMode.AUTO,
                        WearDialConfig.HeroMetric.AUTO,
                        true,
                        true,
                        false,
                        List.of("unlock", "climate"),
                        Set.of(),
                        Map.of("unlock", "开门")));
        assertEquals("按键已定制", WearableCardModel.dialTileSummary(customizedKeys));

        WearDialConfig.Snapshot customCarAndLarge = new WearDialConfig.Snapshot(
                WearDialConfig.TextScale.LARGE,
                3L,
                new WearDialConfig.BrandProfile(
                        WearDialConfig.CarMode.CUSTOM,
                        WearDialConfig.HeroMetric.AUTO,
                        true,
                        true,
                        false,
                        List.of(),
                        Set.of(),
                        Map.of()));
        assertEquals("自定义车图 · 大字 L", WearableCardModel.dialTileSummary(customCarAndLarge));
    }

    @Test public void interactionTileAdaptsTitleAndSummaryToEachWearDeviceMode() {
        assertEquals("操控与显示", WearableCardModel.interactionTileTitle(WearDeviceMode.XIAOMI_VELA));
        assertEquals("长按 · 双屏 · 30秒退 · 震动",
                WearableCardModel.interactionTileSummary(WearDeviceMode.XIAOMI_VELA, true, true, 30, true));
        assertEquals("弹框 · 单屏 · 常驻 · 免震",
                WearableCardModel.interactionTileSummary(WearDeviceMode.AUTO, false, false, 0, false));

        assertEquals("操控与显示", WearableCardModel.interactionTileTitle(WearDeviceMode.BLUEOS));
        assertEquals("长按触发 · 双屏 · 震动",
                WearableCardModel.interactionTileSummary(WearDeviceMode.BLUEOS, true, true, 30, true));
        assertEquals("弹框确认 · 单屏 · 免震",
                WearableCardModel.interactionTileSummary(WearDeviceMode.ZEPP_OS, false, false, 30, false));

        assertEquals("车控触发", WearableCardModel.interactionTileTitle(WearDeviceMode.ANDROID_WATCH));
        assertEquals("长按触发",
                WearableCardModel.interactionTileSummary(WearDeviceMode.ANDROID_WATCH, true, true, 30, true));
        assertEquals("弹框确认",
                WearableCardModel.interactionTileSummary(WearDeviceMode.ANDROID_WATCH, false, true, 30, true));
    }

    @Test public void deviceTileSummaryAndHighlightReflectVersionUpdatesAndBindings() {
        assertEquals("小米手环 · v0.7.4",
                WearableCardModel.deviceTileSummary(
                        WearDeviceMode.XIAOMI_VELA, "0.7.4", "0.7.4", false, "", false, ""));
        assertFalse(WearableCardModel.isDeviceTileHighlighted(
                WearDeviceMode.XIAOMI_VELA, "0.7.4", "0.7.4", false, false, false));

        assertEquals("可更新至 v0.7.5",
                WearableCardModel.deviceTileSummary(
                        WearDeviceMode.XIAOMI_VELA, "0.7.4", "0.7.5", false, "", false, ""));
        assertTrue(WearableCardModel.isDeviceTileHighlighted(
                WearDeviceMode.XIAOMI_VELA, "0.7.4", "0.7.5", false, false, false));

        assertEquals("安卓手表 APK",
                WearableCardModel.deviceTileSummary(
                        WearDeviceMode.ANDROID_WATCH, "", "", false, "", false, ""));
        assertEquals("自动模式 · v0.7.4",
                WearableCardModel.deviceTileSummary(
                        WearDeviceMode.AUTO, "0.7.4", "", false, "", false, ""));

        assertEquals("蓝河手表 · 待绑定",
                WearableCardModel.deviceTileSummary(
                        WearDeviceMode.BLUEOS, "", "", false, "", false, ""));
        assertTrue(WearableCardModel.isDeviceTileHighlighted(
                WearDeviceMode.BLUEOS, "", "", false, false, false));
        assertEquals("蓝河 · vivo WATCH 6",
                WearableCardModel.deviceTileSummary(
                        WearDeviceMode.BLUEOS, "", "", true, "vivo WATCH 6", false, ""));
        assertFalse(WearableCardModel.isDeviceTileHighlighted(
                WearDeviceMode.BLUEOS, "", "", true, false, false));

        assertEquals("华米 · Amazfit Balance",
                WearableCardModel.deviceTileSummary(
                        WearDeviceMode.ZEPP_OS, "", "", false, "", true, "Amazfit Balance"));
        assertTrue(WearableCardModel.isDeviceTileHighlighted(
                WearDeviceMode.ZEPP_OS, "", "", false, true, true));

        assertEquals("华为手表 · 待装运动健康",
                WearableCardModel.deviceTileSummary(
                        WearDeviceMode.HUAWEI, "", "", false, "", false, "", false, false, ""));
        assertEquals("华为手表 · 待填表端指纹",
                WearableCardModel.deviceTileSummary(
                        WearDeviceMode.HUAWEI, "", "", false, "", false, "", true, false, ""));
        assertEquals("华为 · HUAWEI WATCH GT 6 · v0.1.0",
                WearableCardModel.deviceTileSummary(
                        WearDeviceMode.HUAWEI, "0.1.0", "", false, "", false, "", true, true, "HUAWEI WATCH GT 6"));
        assertTrue(WearableCardModel.isDeviceTileHighlighted(
                WearDeviceMode.HUAWEI, "", "", false, false, false, true, false));
        assertFalse(WearableCardModel.isDeviceTileHighlighted(
                WearDeviceMode.HUAWEI, "0.1.0", "", false, false, false, true, true));
    }

    @Test public void blueOsChannelCopyAndInstallGuideExposeOrbitVAndLiteEntry() {
        String unboundDesc = WearableCardModel.blueOsChannelDescription(false, "", "");
        assertTrue(unboundDesc.contains("OrbitV"));
        assertTrue(unboundDesc.contains("Lite"));
        assertEquals("选择要连接的蓝河手表 / 安装说明", WearableCardModel.blueOsPrimaryButtonLabel(false));

        String boundDesc = WearableCardModel.blueOsChannelDescription(true, "vivo WATCH 6", "等待连接");
        assertTrue(boundDesc.contains("已绑定：vivo WATCH 6"));
        assertTrue(boundDesc.contains("等待连接"));
        assertTrue(boundDesc.contains("OrbitV"));
        assertEquals("管理蓝河手表（重连 / 安装说明 / 解绑）", WearableCardModel.blueOsPrimaryButtonLabel(true));

        assertTrue(WearableCardModel.BLUEOS_INSTALL_GUIDE_MESSAGE.contains("车控安装助手暂不支持"));
        assertTrue(WearableCardModel.BLUEOS_INSTALL_GUIDE_MESSAGE.contains("vivo 运动健康"));
        assertTrue(WearableCardModel.BLUEOS_INSTALL_GUIDE_MESSAGE.contains("OrbitV"));
        assertTrue(WearableCardModel.BLUEOS_INSTALL_GUIDE_MESSAGE.contains("Lite"));
    }

    @Test public void pendingInstallerFlashSuppressesHomeCardUpdateAlertAndShowsAwaitingOpenSummary() {
        WearVersionTracker.Snapshot pendingLatest = new WearVersionTracker.Snapshot(
                "0.7.8", WearVersionTracker.LABEL_VELA, false, "0.8.0", "小米手环 9", false);
        assertFalse(WearableCardModel.shouldShowTopLevelInstallerCta(
                WearDeviceMode.XIAOMI_VELA, pendingLatest, "0.8.0", false));
        assertEquals("已刷入 v0.8.0 · 待打开",
                WearableCardModel.deviceTileSummary(
                        WearDeviceMode.XIAOMI_VELA, pendingLatest, "0.8.0", false, "", false, ""));
        assertFalse(WearableCardModel.isDeviceTileHighlighted(
                WearDeviceMode.XIAOMI_VELA, pendingLatest, "0.8.0", false, false, false));
    }

    @Test public void firstConnectGuideUsesExactDeviceAndConnectionPathAndPairsWithBlueOsBanner() {
        assertEquals("穿戴设备 → 设备与连接", WearableCardModel.FIRST_CONNECT_GUIDE_PATH);
        assertEquals("操作路径：穿戴设备 → 设备与连接", WearableCardModel.DEVICE_AND_CONNECTION_BREADCRUMB);
        assertTrue(WearableCardModel.BLUEOS_INSTALL_GUIDE_MESSAGE.contains("穿戴设备 → 设备与连接"));
        assertFalse(WearableCardModel.BLUEOS_INSTALL_GUIDE_MESSAGE.contains("穿藏设备"));

        // Hidden when already connected or when installer handshake banner is visible.
        assertNull(WearableCardModel.resolveFirstConnectGuide(
                WearDeviceMode.AUTO, true, false, "", false, false, ""));
        assertNull(WearableCardModel.resolveFirstConnectGuide(
                WearDeviceMode.AUTO, false, true, "", false, false, "vivo WATCH 6 C5F"));

        // AUTO without detected BlueOS watch guides user directly to 设备与连接.
        WearableCardModel.FirstConnectGuide autoGeneric = WearableCardModel.resolveFirstConnectGuide(
                WearDeviceMode.AUTO, false, false, "", false, false, "");
        assertNotNull(autoGeneric);
        assertFalse(autoGeneric.highlightBlueOsBanner());
        assertTrue(autoGeneric.title().contains("穿戴设备 → 设备与连接"));
        assertEquals(3, autoGeneric.steps().length);
        assertTrue(autoGeneric.steps()[0].contains("设备与连接"));

        // AUTO with paired BlueOS watch coordinates cleanly with one-tap switch CTA.
        WearableCardModel.FirstConnectGuide autoBlueOs = WearableCardModel.resolveFirstConnectGuide(
                WearDeviceMode.AUTO, false, false, "", false, false, "vivo WATCH 6 C5F");
        assertNotNull(autoBlueOs);
        assertTrue(autoBlueOs.highlightBlueOsBanner());
        assertTrue(autoBlueOs.title().contains("穿戴设备 → 设备与连接"));
        assertTrue(autoBlueOs.steps()[0].contains("vivo WATCH 6 C5F"));
        assertTrue(autoBlueOs.steps()[1].contains("一键切换蓝河直连"));
        assertTrue(autoBlueOs.steps()[1].contains("穿戴设备 → 设备与连接"));

        // Mode-specific unbound guides hide once target is bound or wear version exists.
        assertNotNull(WearableCardModel.resolveFirstConnectGuide(
                WearDeviceMode.BLUEOS, false, false, "", false, false, ""));
        assertNull(WearableCardModel.resolveFirstConnectGuide(
                WearDeviceMode.BLUEOS, false, false, "", true, false, ""));
        assertNotNull(WearableCardModel.resolveFirstConnectGuide(
                WearDeviceMode.ZEPP_OS, false, false, "", false, false, ""));
        assertNull(WearableCardModel.resolveFirstConnectGuide(
                WearDeviceMode.ZEPP_OS, false, false, "", false, true, ""));
        assertNotNull(WearableCardModel.resolveFirstConnectGuide(
                WearDeviceMode.XIAOMI_VELA, false, false, "", false, false, ""));
        assertNull(WearableCardModel.resolveFirstConnectGuide(
                WearDeviceMode.XIAOMI_VELA, false, false, "0.9.8", false, false, ""));
    }

    @Test public void autoDetectedBlueOsWatchNamePairsCleanlyWithHardwareScanFilterSuffixStripping() {
        String pairedName = "vivo WATCH 6 C5F";
        String stripped = BlueOsWatchLink.shortenedBleAdvWatchName(pairedName);
        assertEquals("vivo WATCH 6", stripped);
        assertTrue(BlueOsWatchLink.matchesBoundWatchName(pairedName, stripped));

        List<BlueOsWatchLink.WakeFilterSpec> specs = BlueOsWatchLink.buildExtendedWakeScanFilterSpecs(
                "C4:12:34:56:CD:03", "6A:11:22:33:44:55", pairedName);
        boolean hasFull = false;
        boolean hasStripped = false;
        for (int i = 0; i < specs.size(); i++) {
            BlueOsWatchLink.WakeFilterSpec spec = specs.get(i);
            if (spec.kind() == BlueOsWatchLink.WakeFilterKind.DEVICE_NAME) {
                if (pairedName.equals(spec.value())) hasFull = true;
                if (stripped.equals(spec.value())) hasStripped = true;
            }
        }
        assertTrue(hasFull);
        assertTrue(hasStripped);
    }
}
