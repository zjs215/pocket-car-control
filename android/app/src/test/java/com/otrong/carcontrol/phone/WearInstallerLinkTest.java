package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class WearInstallerLinkTest {
    private static final String SAMPLE_SHA = "2709cacba7a5f751b3f4884948086addac0e739c6f3492623b02840eab7a5798";

    @Test
    public void supportsInstallerHelperOnlyForVelaSppAndAutoModes() {
        assertTrue(WearInstallerLink.supportsInstallerHelper(WearDeviceMode.AUTO));
        assertTrue(WearInstallerLink.supportsInstallerHelper(WearDeviceMode.XIAOMI_VELA));
        assertTrue(WearInstallerLink.supportsInstallerHelper(WearDeviceMode.ANDROID_WATCH));
        assertTrue(WearInstallerLink.supportsInstallerHelper(null));
        assertFalse(WearInstallerLink.supportsInstallerHelper(WearDeviceMode.BLUEOS));
        assertFalse(WearInstallerLink.supportsInstallerHelper(WearDeviceMode.ZEPP_OS));

        assertEquals("vela", WearInstallerLink.wearModeHint(WearDeviceMode.XIAOMI_VELA));
        assertEquals("android_watch", WearInstallerLink.wearModeHint(WearDeviceMode.ANDROID_WATCH));
        assertEquals("auto", WearInstallerLink.wearModeHint(WearDeviceMode.AUTO));
    }

    @Test
    public void buttonLabelReflectsInstallerAvailabilityInstalledVersionAndWearUpdate() {
        assertEquals("安装手表 / 手环端 · 一键下载安装助手",
                WearInstallerLink.buttonLabel(false, "", "0.7.3"));
        assertEquals("打开安装助手 · 安装手表 / 手环端",
                WearInstallerLink.buttonLabel(true, "", "0.7.3"));
        assertEquals("安装或重装腕上车控 · 表端 v0.7.3",
                WearInstallerLink.buttonLabel(true, "0.7.3", "0.7.3"));
        assertEquals("更新腕上车控至 v0.7.4 · 打开安装助手",
                WearInstallerLink.buttonLabel(true, "0.7.3", "0.7.4"));
        assertEquals("更新腕上车控至 v0.7.4 · 一键下载助手",
                WearInstallerLink.buttonLabel(false, "0.7.3", "0.7.4"));
    }

    @Test
    public void reconcileModeAfterInstallUnmutesInstalledTransportChannel() {
        assertEquals(WearDeviceMode.AUTO,
                WearInstallerLink.reconcileModeAfterInstall(WearDeviceMode.XIAOMI_VELA, "android_watch"));
        assertEquals(WearDeviceMode.AUTO,
                WearInstallerLink.reconcileModeAfterInstall(WearDeviceMode.ANDROID_WATCH, "vela"));
        assertEquals(WearDeviceMode.XIAOMI_VELA,
                WearInstallerLink.reconcileModeAfterInstall(WearDeviceMode.BLUEOS, "vela"));
        assertEquals(WearDeviceMode.ANDROID_WATCH,
                WearInstallerLink.reconcileModeAfterInstall(WearDeviceMode.ZEPP_OS, "android_watch"));
        assertEquals(WearDeviceMode.XIAOMI_VELA,
                WearInstallerLink.reconcileModeAfterInstall(WearDeviceMode.XIAOMI_VELA, "vela"));
        assertEquals(WearDeviceMode.AUTO,
                WearInstallerLink.reconcileModeAfterInstall(WearDeviceMode.AUTO, "android_watch"));
    }

    @Test
    public void evaluateHandshakeBannerTracksWaitingAndLiveConfirmationStates() {
        var registry = new WearSessionRegistry();
        assertNull(WearInstallerLink.evaluateHandshakeBanner(null, true, registry, 500L));

        WearInstallerLink.HandshakeSession velaSession =
                new WearInstallerLink.HandshakeSession("vela", "0.7.3", "小米手环 8 Pro", 1000L, true);
        WearInstallerLink.HandshakeBanner stopped =
                WearInstallerLink.evaluateHandshakeBanner(velaSession, false, registry, 500L);
        assertNotNull(stopped);
        assertFalse(stopped.confirmed());
        assertTrue(stopped.message().contains("启动通信"));
        assertTrue(stopped.message().contains("小米手环 8 Pro"));

        WearInstallerLink.HandshakeBanner waitingVela =
                WearInstallerLink.evaluateHandshakeBanner(velaSession, true, registry, 500L);
        assertFalse(waitingVela.confirmed());
        assertTrue(waitingVela.message().contains("小米运动健康"));
        assertTrue(waitingVela.message().contains("v0.7.3"));

        WearInstallerLink.HandshakeSession watchSession =
                new WearInstallerLink.HandshakeSession("android_watch", "0.7.3", "小米 Watch 5 / 6", 1000L, false);
        WearInstallerLink.HandshakeBanner waitingWatch =
                WearInstallerLink.evaluateHandshakeBanner(watchSession, true, registry, 500L);
        assertFalse(waitingWatch.confirmed());
        assertTrue(waitingWatch.message().contains("蓝牙配对"));

        var watch = new WearTransport.Session(ModuleRegistry.Wear.SPP, "watch", 1L);
        var band = new WearTransport.Session(ModuleRegistry.Wear.VELA, "band", 2L);
        registry.recordHello(watch, "0.7.3", false, 1100L);
        assertTrue(WearInstallerLink.evaluateHandshakeBanner(watchSession, true, registry, 500L).confirmed());
        assertFalse(WearInstallerLink.evaluateHandshakeBanner(velaSession, true, registry, 500L).confirmed());
        registry.recordInboundActivity(band, 450L);
        registry.recordHello(band, "0.7.3", true, 999L);
        assertFalse(WearInstallerLink.evaluateHandshakeBanner(velaSession, true, registry, 500L).confirmed());
        registry.recordHello(band, "0.7.3", false, 1100L);
        assertFalse(WearInstallerLink.evaluateHandshakeBanner(velaSession, true, registry, 500L).confirmed());
        registry.recordHello(band, "0.7.2", true, 1100L);
        assertFalse(WearInstallerLink.evaluateHandshakeBanner(velaSession, true, registry, 500L).confirmed());
        registry.recordHello(band, "0.7.3", true, 1100L);
        WearInstallerLink.HandshakeBanner connectedLive =
                WearInstallerLink.evaluateHandshakeBanner(velaSession, true, registry, 500L);
        assertTrue(connectedLive.confirmed());
        assertTrue(connectedLive.message().contains("穿戴通信握手成功"));
        assertTrue(connectedLive.message().contains("v0.7.3"));

        assertTrue(connectedLive.message().contains("等待表端请求车况"));
        assertTrue(registry.recordStatusRequest(band));
        assertFalse(registry.recordStatusRequest(band));
        assertTrue(WearInstallerLink.evaluateHandshakeBanner(velaSession, true, registry, 500L).message().contains("已请求车况"));
        assertFalse(WearInstallerLink.evaluateHandshakeBanner(velaSession, false, registry, 500L).confirmed());
        assertFalse(WearInstallerLink.evaluateHandshakeBanner(velaSession, true, registry, 50000L).confirmed());
        var other = new WearTransport.Session(ModuleRegistry.Wear.VELA, "other", 3L);
        registry.recordInboundActivity(other, 480L);
        registry.recordHello(other, "0.7.3", true, 1100L);
        assertFalse(WearInstallerLink.evaluateHandshakeBanner(velaSession, true, registry, 500L).confirmed());
        registry.onDisconnected(other);
        registry.onDisconnected(band);
        assertFalse(WearInstallerLink.evaluateHandshakeBanner(velaSession, true, registry, 500L).confirmed());
        registry.clear();
        assertFalse(WearInstallerLink.evaluateHandshakeBanner(watchSession, true, registry, 500L).confirmed());
    }

    @Test
    public void appUpdaterParsesInstallerManifestAndSortsMatchingGitRefs() throws Exception {
        assertEquals("0.6.3", AppUpdater.versionOfTag("installer-v0.6.3"));

        String installerJson = "{"
                + "\"tag_name\":\"installer-v0.6.3\","
                + "\"name\":\"v0.6.3\","
                + "\"draft\":false,"
                + "\"prerelease\":false,"
                + "\"body\":\"- 原生支持小米手环 8 Pro 蓝牙直装\","
                + "\"assets\":[{\"name\":\"wrist-car-control-installer.apk\",\"size\":4123456,\"state\":\"uploaded\","
                + "\"digest\":\"sha256:" + SAMPLE_SHA + "\","
                + "\"browser_download_url\":\"https://car.otrong.com/installer-v0.6.3/wrist-car-control-installer.apk\"}]"
                + "}";
        AppUpdater.ReleaseInfo parsed = AppUpdater.parseInstallerManifest(installerJson);
        assertEquals("installer-v0.6.3", parsed.tag());
        assertEquals("0.6.3", parsed.version());
        assertEquals("wrist-car-control-installer.apk", parsed.assetName());
        assertEquals(SAMPLE_SHA, parsed.digestSha256());

        String draftJson = installerJson.replace("\"draft\":false", "\"draft\":true");
        assertThrows(IOException.class, () -> AppUpdater.parseInstallerManifest(draftJson));

        String refsJson = "["
                + "{\"ref\":\"refs/tags/installer-v0.6.2\"},"
                + "{\"ref\":\"refs/tags/installer-v0.6.10\"},"
                + "{\"ref\":\"refs/tags/installer-v0.6.3\"},"
                + "{\"ref\":\"refs/tags/installer-vbeta\"}"
                + "]";
        assertEquals(List.of("installer-v0.6.10", "installer-v0.6.3", "installer-v0.6.2"),
                AppUpdater.selectNewestInstallerTagsFromRefs(refsJson));
    }

    @Test
    public void updateApkProviderWhitelistsOnlyPhoneAndInstallerAssets() {
        assertTrue(UpdateApkProvider.isAllowedAssetName("pocket-car-control.apk"));
        assertTrue(UpdateApkProvider.isAllowedAssetName("wrist-car-control-installer.apk"));
        assertFalse(UpdateApkProvider.isAllowedAssetName("../wrist-car-control-installer.apk"));
        assertFalse(UpdateApkProvider.isAllowedAssetName("other.apk"));
        assertFalse(UpdateApkProvider.isAllowedAssetName(null));
    }

    @Test
    public void parsesInstallerStatusAndFormatsPendingInstallButtonLabel() {
        WearInstallerLink.InstallerWearStatus velaLite = WearInstallerLink.parseInstallerWearStatus(
                " 0.8.0 ", "vela", true, " 小米手环 9 ", 1766500000L);
        assertNotNull(velaLite);
        assertEquals(ModuleRegistry.Wear.VELA, velaLite.transport());
        assertEquals("0.8.0", velaLite.version());
        assertTrue(velaLite.lite());
        assertEquals("小米手环 9", velaLite.deviceLabel());

        WearInstallerLink.InstallerWearStatus watch = WearInstallerLink.parseInstallerWearStatus(
                "0.8.2", "android_watch", true, "小米 Watch S4 Sport", 1766500100L);
        assertNotNull(watch);
        assertEquals(ModuleRegistry.Wear.SPP, watch.transport());
        assertFalse("watch APK never marks Vela Lite", watch.lite());

        assertNull(WearInstallerLink.parseInstallerWearStatus("", "vela", false, "", 0L));

        WearVersionTracker.Snapshot pendingUpToDate = new WearVersionTracker.Snapshot(
                "0.7.8", WearVersionTracker.LABEL_VELA, false, "0.8.0", "小米手环 9", false);
        assertEquals("已刷入 v0.8.0（打开表端即可同步） · 重装",
                WearInstallerLink.buttonLabel(true, pendingUpToDate, "0.8.0"));

        WearVersionTracker.Snapshot pendingStillOutdated = new WearVersionTracker.Snapshot(
                "0.7.8", WearVersionTracker.LABEL_VELA, false, "0.7.9", "小米手环 9", false);
        assertEquals("更新腕上车控至 v0.8.0 · 打开安装助手",
                WearInstallerLink.buttonLabel(true, pendingStillOutdated, "0.8.0"));
    }
}
