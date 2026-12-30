package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.appearance.OnlineTheme;
import com.otrong.carcontrol.appearance.ThemeConfig;
import com.otrong.carcontrol.appearance.WearThemeSync;
import com.otrong.carcontrol.appearance.WearThemeSync.Phase;
import com.otrong.carcontrol.appearance.WearThemeSync.Report;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class WearThemeSyncStatusTest {
    private static final String SELECTION = "00000000-0000-0000-0000-000000000001";
    private static final String RETRY = "00000000-0000-0000-0000-000000000002";
    private static final WearTransport.Session WATCH = new WearTransport.Session(ModuleRegistry.Wear.SPP, "watch", 1);
    private static final WearTransport.Session BAND = new WearTransport.Session(ModuleRegistry.Wear.VELA, "band", 2);

    @Test public void appliedRequiresCurrentTokenAndEachDeviceIsReportedSeparately() {
        var tracker = new WearThemeSyncStatus();
        assertTrue(tracker.summary(SELECTION).text().contains("待连接"));
        tracker.observe(WATCH, new Report("", null), 1);
        assertEquals("同步中", tracker.summary(SELECTION).text());
        tracker.observe(WATCH, new Report(SELECTION, Phase.APPLIED), 10);
        tracker.observe(BAND, new Report(SELECTION, Phase.PALETTE), 20);
        assertEquals("已应用 1 台 · 已应用配色 1 台", tracker.summary(SELECTION).text());
        assertEquals("同步中 2 台", tracker.summary(RETRY).text());
        tracker.observe(BAND, new Report(RETRY, Phase.LOCAL), 30);
        assertEquals("同步中 1 台 · 使用本机主题 1 台", tracker.summary(RETRY).text());
    }

    @Test public void failureCanRetryAndOfflineOrLegacyDevicesNeverCountAsApplied() {
        var tracker = new WearThemeSyncStatus();
        tracker.observe(WATCH, new Report(SELECTION, Phase.FAILED), 100);
        assertTrue(tracker.summary(SELECTION).canRetry());
        assertFalse(tracker.summary(RETRY).canRetry());
        assertTrue(tracker.disconnected(WATCH));
        tracker.observe(BAND, null, 200);
        assertTrue(tracker.summary(SELECTION).text().contains("需更新"));
        tracker.expire(tracker.nextExpiry());
        assertTrue(tracker.summary(SELECTION).text().contains("待连接"));
    }

    @Test public void wireDistinguishesLegacyIdleAndTypedReports() throws Exception {
        var status = new JSONObject().put("v", 1).put("type", "status").put("id", "status-01");
        assertNull(decode(status).themeSync());
        assertEquals(new Report("", null), decode(status.put(WearThemeSync.FIELD, new JSONArray())).themeSync());
        var applied = new Report(SELECTION, Phase.APPLIED);
        assertEquals(applied, decode(status.put(WearThemeSync.FIELD, applied.json())).themeSync());
        assertNull(decode(status.put(WearThemeSync.FIELD, new JSONArray().put(RETRY).put("done"))).themeSync());
    }

    @Test public void liteSessionsReportLiteUnsupportedInsteadOfLegacyUpdateNeeded() {
        var tracker = new WearThemeSyncStatus();
        tracker.observeLite(BAND, 100);
        var single = tracker.summary(SELECTION);
        assertEquals("轻量版不支持壁纸", single.text());
        assertFalse(single.canRetry());

        tracker.observe(WATCH, new Report(SELECTION, Phase.APPLIED), 110);
        assertEquals("已应用 1 台 · 轻量版不支持壁纸 1 台", tracker.summary(SELECTION).text());
    }

    @Test public void resolveWearableThemeStatusCoversLiteAndBlueOsZeppOnlineProtection() {
        var skyTheme = new ThemeConfig(
                ThemeConfig.Scene.SKY, ThemeConfig.Mode.FIXED, ThemeConfig.Variant.DAY, 360, 1080);
        var bambooOnline = ThemeConfig.CLASSIC_SYSTEM.withOnline(new OnlineTheme("bamboo", 1, "翠竹"));
        var ridgeOnline = ThemeConfig.CLASSIC_SYSTEM.withOnline(new OnlineTheme("ridge", 3, "山脊"));
        var onlinePending = new WearThemeSyncStatus.Summary("待连接 · 请在穿戴端打开腕上车控", false);

        // Vela Lite active: built-in & online wallpapers show Lite guidance, while Classic shows empty
        assertEquals("", WearThemeSyncStatus.resolveWearableThemeStatus(
                WearDeviceMode.XIAOMI_VELA, ThemeConfig.CLASSIC_SYSTEM, true, onlinePending).text());
        assertEquals(WearThemeSyncStatus.LITE_WALLPAPER_HINT,
                WearThemeSyncStatus.resolveWearableThemeStatus(
                        WearDeviceMode.XIAOMI_VELA, skyTheme, true, onlinePending).text());
        assertEquals(WearThemeSyncStatus.LITE_WALLPAPER_HINT,
                WearThemeSyncStatus.resolveWearableThemeStatus(
                        WearDeviceMode.AUTO, bambooOnline, true, onlinePending).text());

        // Vela Full or Android Watch: built-in shows empty; online delegates to onlineSyncSummary
        assertEquals("", WearThemeSyncStatus.resolveWearableThemeStatus(
                WearDeviceMode.XIAOMI_VELA, skyTheme, false, onlinePending).text());
        assertEquals(onlinePending, WearThemeSyncStatus.resolveWearableThemeStatus(
                WearDeviceMode.XIAOMI_VELA, bambooOnline, false, onlinePending));
        assertEquals(onlinePending, WearThemeSyncStatus.resolveWearableThemeStatus(
                WearDeviceMode.ANDROID_WATCH, bambooOnline, true, onlinePending));

        // BlueOS & Zepp OS: pure online wallpaper shows clear hint; built-in-mapped online scene ('ridge') has no warning
        assertEquals(WearThemeSyncStatus.BLUEOS_ONLINE_WALLPAPER_HINT,
                WearThemeSyncStatus.resolveWearableThemeStatus(
                        WearDeviceMode.BLUEOS, bambooOnline, false, onlinePending).text());
        assertEquals("", WearThemeSyncStatus.resolveWearableThemeStatus(
                WearDeviceMode.BLUEOS, ridgeOnline, false, onlinePending).text());
        assertEquals(WearThemeSyncStatus.ZEPP_ONLINE_WALLPAPER_HINT,
                WearThemeSyncStatus.resolveWearableThemeStatus(
                        WearDeviceMode.ZEPP_OS, bambooOnline, false, onlinePending).text());
        assertEquals("", WearThemeSyncStatus.resolveWearableThemeStatus(
                WearDeviceMode.ZEPP_OS, ridgeOnline, false, onlinePending).text());
    }

    @Test public void helloLiteFlagAndConfigPushThemePayloadRoundTrip() throws Exception {
        var helloLite = new JSONObject()
                .put("v", 1).put("type", "hello").put("id", "hello-lite-01")
                .put("bandApp", "0.7.5").put("lite", true);
        BandMessage decodedLite = decode(helloLite);
        assertEquals("0.7.5", decodedLite.bandApp());
        assertTrue(decodedLite.lite());

        var helloFull = new JSONObject()
                .put("v", 1).put("type", "hello").put("id", "hello-full-01")
                .put("bandApp", "0.7.5");
        assertFalse(decode(helloFull).lite());

        var themeJson = ThemeConfig.CLASSIC_SYSTEM
                .withOnline(new OnlineTheme("bamboo", 2, "翠竹"))
                .forWearableSync(ThemeConfig.Variant.DAY)
                .json()
                .put(ThemeConfig.FOLLOW_TOKEN, SELECTION);
        String pushed = new WearConfig(
                BandMessage.TRIGGER_DIALOG, true, new JSONObject().put("rev", 1),
                "GALAXY", "吉利银河", themeJson, null, "", "")
                .encode(WearConfig.Target.WATCH).text();
        JSONObject parsedPush = new JSONObject(pushed);
        assertEquals("config", parsedPush.getString("type"));
        assertEquals("bamboo", parsedPush.getJSONObject("theme").getJSONObject("online").getString("id"));
        assertEquals(SELECTION, parsedPush.getJSONObject("theme").getString(ThemeConfig.FOLLOW_TOKEN));
    }


    @Test public void blueOsLiteStripsThemeWirePacketsAndExposesLiteHint() throws Exception {
        var skyTheme = new ThemeConfig(
                ThemeConfig.Scene.SKY, ThemeConfig.Mode.FIXED, ThemeConfig.Variant.DAY, 360, 1080);
        var onlinePending = new WearThemeSyncStatus.Summary("待连接", false);

        assertEquals("", WearThemeSyncStatus.resolveWearableThemeStatus(
                WearDeviceMode.BLUEOS, ThemeConfig.CLASSIC_SYSTEM, false, true, onlinePending).text());
        assertEquals(WearThemeSyncStatus.BLUEOS_LITE_WALLPAPER_HINT,
                WearThemeSyncStatus.resolveWearableThemeStatus(
                        WearDeviceMode.BLUEOS, skyTheme, false, true, onlinePending).text());

        JSONObject hello = BandMessage.helloReply("h1", "0.8.2").put("theme", skyTheme.json());
        JSONObject bandDisplay = new JSONObject().put("twoPage", true).put("revision", 2);
        GarageApp.applyBlueOsHelloFields(hello, skyTheme.json(), bandDisplay, true);
        assertFalse("BlueOS Lite hello-reply must strip theme object", hello.has("theme"));
        JSONArray features = hello.getJSONArray("features");
        for (int i = 0; i < features.length(); i++) {
            assertFalse("BlueOS Lite features must omit theme_v1",
                    ThemeConfig.FEATURE.equals(features.getString(i)));
        }

        JSONObject stateReply = new JSONObject().put("status", "ready").put("message", "已读取手机车况")
                .put("theme", skyTheme.json());
        GarageApp.applyBlueOsStateFields(stateReply, null, bandDisplay);
        assertFalse("BlueOS Lite state reply must strip theme object", stateReply.has("theme"));
        assertTrue(stateReply.getJSONObject("bandDisplay").getBoolean("twoPage"));

        String liteConfig = new WearConfig(
                BandMessage.TRIGGER_LONG_PRESS, true, new JSONObject().put("rev", 2),
                "BYD", "比亚迪", null, bandDisplay, "", "")
                .encode(WearConfig.Target.BLUE_OS_LITE).text();
        JSONObject parsedLiteConfig = new JSONObject(liteConfig);
        assertFalse(parsedLiteConfig.has("theme"));
        assertTrue(parsedLiteConfig.getJSONObject("bandDisplay").getBoolean("twoPage"));
    }

    private static BandMessage decode(JSONObject status) throws Exception {
        return BandMessage.decode(status.toString().getBytes(StandardCharsets.UTF_8));
    }
}
