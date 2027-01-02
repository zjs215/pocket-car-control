package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression suite for FB-261228-GBSS & Issue #571:
 * 1. Early prepare-stage foreground launch interception when "允许跳转官方 App 执行" is disabled;
 * 2. Explicit "未发送：" wearable blocked hint with full prerequisite guidance without bypassing
 *    the user permission toggle.
 */
public final class ForegroundLaunchPrepareAndWearNoticeTest {

    @Test
    public void baojunGlobalForegroundBrandBlocksAtPrepareWhenSwitchDisabledAndAllowsWhenEnabled() throws Exception {
        BrandConfig baojun = new BrandConfig(BrandPack.parse(loadBrandPackJson("baojun.json")));
        assertTrue(baojun.controls.foregroundLaunch());

        // 1. Toggle OFF (default): pre-blocked at prepare (even before direction resolution / refreshLi)
        String wearPreRefreshLock = ForegroundLaunchPolicy.prepareBlockedHint(
                baojun, CarAction.LOCK, ControlDirection.LOCK, false, false, baojun.appName, true);
        assertEquals(
                "未发送：需跳宝骏汽车+执行，请在手机开启「允许跳转官方 App 执行」（锁屏跳转需同时安装/启动 Shizuku、完成授权并开启增强模式）",
                wearPreRefreshLock);

        String wearStatelessFind = ForegroundLaunchPolicy.prepareBlockedHint(
                baojun, CarAction.FIND, null, false, false, baojun.appName, true);
        assertEquals(
                "未发送：需跳宝骏汽车+执行，请在手机开启「允许跳转官方 App 执行」（锁屏跳转需同时安装/启动 Shizuku、完成授权并开启增强模式）",
                wearStatelessFind);

        String phonePreBlock = ForegroundLaunchPolicy.prepareBlockedHint(
                baojun, CarAction.CLIMATE, ControlDirection.OPEN, false, baojun.appName);
        assertEquals(
                "该操作会跳转宝骏汽车+前台执行，请在「授权确认」开启「允许跳转官方 App 执行」（如需锁屏息屏跳转，请同时安装并启动 Shizuku 服务、完成 ADB 授权并开启「Shizuku 增强模式」）",
                phonePreBlock);

        // 2. Toggle ON: prepare proceeds normally without pre-blocking (security gate respected, not bypassed)
        assertEquals("", ForegroundLaunchPolicy.prepareBlockedHint(
                baojun, CarAction.LOCK, ControlDirection.LOCK, false, true, baojun.appName, true));
        assertEquals("", ForegroundLaunchPolicy.prepareBlockedHint(
                baojun, CarAction.FIND, null, true, true, baojun.appName, true));
        assertEquals("", ForegroundLaunchPolicy.prepareBlockedHint(
                baojun, CarAction.CLIMATE, ControlDirection.OPEN, true, baojun.appName));
    }

    @Test
    public void pureBackgroundBrandsAndBackgroundActionsOnHybridPacksAreNeverFalseBlocked() throws Exception {
        JSONObject arcfoxJson = loadBrandPackJson("arcfox.json");
        BrandConfig arcfox = new BrandConfig(BrandPack.parse(arcfoxJson));

        // Pure background brand (foregroundLaunch=false) with toggle OFF -> never blocked
        assertEquals("", ForegroundLaunchPolicy.prepareBlockedHint(
                arcfox, CarAction.LOCK, ControlDirection.LOCK, false, false, arcfox.appName, true));
        assertEquals("", ForegroundLaunchPolicy.prepareBlockedHint(
                arcfox, CarAction.FIND, null, true, false, arcfox.appName, true));
        assertEquals("", ForegroundLaunchPolicy.prepareBlockedHint(
                BrandConfig.GALAXY, CarAction.LOCK, ControlDirection.LOCK, true, false, "吉利银河", true));

        // Hybrid brand with directional rule: LOCK(unlock) & FIND require foreground, LOCK(lock) & CLIMATE are background
        JSONObject hybridJson = loadBrandPackJson("arcfox.json");
        hybridJson.getJSONObject("controls")
                .put("foregroundLaunch", false)
                .put("foregroundLaunchActions", new JSONArray()
                        .put("lock:unlock")
                        .put("find"));
        BrandConfig hybrid = new BrandConfig(BrandPack.parse(hybridJson));

        // Before target resolution when request direction is null -> defer rather than false-blocking background LOCK
        assertEquals("", ForegroundLaunchPolicy.prepareBlockedHint(
                hybrid, CarAction.LOCK, null, false, false, hybrid.appName, true));

        // Resolved background LOCK(lock) and background CLIMATE -> never blocked when toggle is OFF
        assertEquals("", ForegroundLaunchPolicy.prepareBlockedHint(
                hybrid, CarAction.LOCK, ControlDirection.LOCK, true, false, hybrid.appName, true));
        assertEquals("", ForegroundLaunchPolicy.prepareBlockedHint(
                hybrid, CarAction.CLIMATE, ControlDirection.OPEN, false, false, hybrid.appName, true));

        // Foreground-required LOCK(unlock) or action-level FIND -> pre-blocked at prepare when toggle is OFF
        assertEquals(
                "未发送：需跳极狐执行，请在手机开启「允许跳转官方 App 执行」（锁屏跳转需同时安装/启动 Shizuku、完成授权并开启增强模式）",
                ForegroundLaunchPolicy.prepareBlockedHint(
                        hybrid, CarAction.LOCK, ControlDirection.UNLOCK, false, false, hybrid.appName, true));
        assertEquals(
                "未发送：需跳极狐执行，请在手机开启「允许跳转官方 App 执行」（锁屏跳转需同时安装/启动 Shizuku、完成授权并开启增强模式）",
                ForegroundLaunchPolicy.prepareBlockedHint(
                        hybrid, CarAction.FIND, null, false, false, hybrid.appName, true));

        // Conservative fallback after target resolution when direction is still unknown on a direction-gated slot
        assertEquals(
                "未发送：需跳极狐执行，请在手机开启「允许跳转官方 App 执行」（锁屏跳转需同时安装/启动 Shizuku、完成授权并开启增强模式）",
                ForegroundLaunchPolicy.prepareBlockedHint(
                        hybrid, CarAction.LOCK, null, true, false, hybrid.appName, true));

        // Enabling the user toggle unlocks both directional and action-level foreground controls
        assertEquals("", ForegroundLaunchPolicy.prepareBlockedHint(
                hybrid, CarAction.LOCK, ControlDirection.UNLOCK, true, true, hybrid.appName, true));
        assertEquals("", ForegroundLaunchPolicy.prepareBlockedHint(
                hybrid, CarAction.FIND, null, true, true, hybrid.appName, true));
    }

    @Test
    public void wearBlockedHintAndActionRouterPrepareGuardsRemainWired() throws Exception {
        assertEquals(
                "未发送：需跳官方 App执行，请在手机开启「允许跳转官方 App 执行」（锁屏跳转需同时安装/启动 Shizuku、完成授权并开启增强模式）",
                ForegroundLaunchPolicy.wearBlockedHint(ForegroundLaunchPolicy.Readiness.DISABLED, ""));
        assertEquals("", ForegroundLaunchPolicy.wearBlockedHint(ForegroundLaunchPolicy.Readiness.READY, "宝骏汽车+"));
        assertEquals("", ForegroundLaunchPolicy.wearBlockedHint(ForegroundLaunchPolicy.Readiness.SCREEN_OFF, "宝骏汽车+"));
        assertEquals("", ForegroundLaunchPolicy.wearBlockedHint(ForegroundLaunchPolicy.Readiness.LOCKED, "宝骏汽车+"));

        String routerSrc = readPhoneSource("ActionRouter.java");
        assertTrue(routerSrc.contains("ForegroundLaunchPolicy.prepareBlockedHint(\n"
                + "                app.brand, request.action(), request.direction(), false,\n"
                + "                confirmations.foregroundLaunchEnabled(), externalCarApp(), true,\n"
                + "                jump.prereqSnapshot(), app.learnedForegroundSnapshot())"));
        assertTrue(routerSrc.contains("ForegroundLaunchPolicy.prepareBlockedHint(\n"
                + "                app.brand, request.action(), target.direction(), true,\n"
                + "                confirmations.foregroundLaunchEnabled(), externalCarApp(), true,\n"
                + "                jump.prereqSnapshot(), app.learnedForegroundSnapshot())"));
        assertTrue(routerSrc.contains("authorized.entry() == LegacyEntry.WEAR\n"
                + "                        ? ForegroundLaunchPolicy.wearBlockedHint(readiness, externalCarApp(), shizuku)\n"
                + "                        : ForegroundLaunchPolicy.blockedHint(readiness, externalCarApp(), shizuku)"));
    }

    private static JSONObject loadBrandPackJson(String fileName) throws Exception {
        String[] dirs = new String[]{"../../brand-packs", "../brand-packs", "brand-packs"};
        for (int i = 0; i < dirs.length; i++) {
            File f = new File(dirs[i], fileName);
            if (f.isFile()) {
                String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                return new JSONObject(raw);
            }
        }
        throw new IllegalStateException("Brand pack file not found: " + fileName);
    }

    private static String readPhoneSource(String fileName) throws Exception {
        String[] candidates = new String[]{
                "src/main/java/com/otrong/carcontrol/phone/" + fileName,
                "app/src/main/java/com/otrong/carcontrol/phone/" + fileName,
                "android/app/src/main/java/com/otrong/carcontrol/phone/" + fileName
        };
        for (int i = 0; i < candidates.length; i++) {
            File f = new File(candidates[i]);
            if (f.isFile()) {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new IllegalStateException("Source file not found: " + fileName);
    }
}
