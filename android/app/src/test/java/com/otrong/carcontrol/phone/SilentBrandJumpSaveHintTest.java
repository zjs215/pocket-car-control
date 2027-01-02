package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 (zero Robolectric) regression suite for FB-261231-MYNL:
 * silent background-broadcast brands (such as Changan UNI {@code changan-v4}, BYD, Deepal, Arcfox,
 * and Geely Galaxy) must never emit false "跳转类指令将被拦截" warnings when saving confirmation or
 * Shizuku settings with "允许跳转官方 App 执行" disabled, while global or action-level foreground-launch
 * brands continue to warn accurately.
 */
public final class SilentBrandJumpSaveHintTest {

    @Test
    public void silentBackgroundBrandsNeverWarnMissingForegroundLaunchOnSave() throws Exception {
        BrandConfig changan = loadBrand("changan.json");
        BrandConfig byd = loadBrand("byd.json");
        BrandConfig deepal = loadBrand("deepal.json");
        BrandConfig arcfox = loadBrand("arcfox.json");

        assertFalse(ForegroundLaunchPolicy.brandRequiresForegroundJump(null));
        assertFalse(ForegroundLaunchPolicy.brandRequiresForegroundJump(BrandConfig.GALAXY));
        assertFalse(ForegroundLaunchPolicy.brandRequiresForegroundJump(changan));
        assertFalse(ForegroundLaunchPolicy.brandRequiresForegroundJump(byd));
        assertFalse(ForegroundLaunchPolicy.brandRequiresForegroundJump(deepal));
        assertFalse(ForegroundLaunchPolicy.brandRequiresForegroundJump(arcfox));

        // Exact FB-261231-MYNL state: Shizuku jump toggle ON + foregroundLaunch switch OFF on Changan v4
        assertFalse(ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(
                changan, true, false));
        assertFalse(ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(
                byd, true, false));
        assertFalse(ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(
                deepal, true, false));
        assertFalse(ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(
                arcfox, true, false));
        assertFalse(ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(
                BrandConfig.GALAXY, true, false));
        assertFalse(ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(
                null, true, false));
    }

    @Test
    public void globalAndActionLevelForegroundBrandsContinueToWarnWhenForegroundSwitchIsOff() throws Exception {
        BrandConfig chery = loadBrand("chery.json");
        BrandConfig gwm = loadBrand("gwm.json");
        BrandConfig wuling = loadBrand("wuling.json");

        assertTrue(ForegroundLaunchPolicy.brandRequiresForegroundJump(chery));
        assertTrue(ForegroundLaunchPolicy.brandRequiresForegroundJump(gwm));
        assertTrue(ForegroundLaunchPolicy.brandRequiresForegroundJump(wuling));

        assertTrue(ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(
                chery, true, false));
        assertTrue(ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(
                gwm, true, false));
        assertFalse(ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(
                chery, true, true));
        assertFalse(ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(
                chery, false, false));

        // Hybrid brand with fine-grained action-level foreground rules must also warn
        JSONObject hybridJson = new JSONObject(readRepoFile("brand-packs/changan.json"));
        hybridJson.getJSONObject("controls")
                .put("foregroundLaunch", false)
                .put("foregroundLaunchActions", new JSONArray().put("lock:unlock"));
        BrandConfig hybrid = new BrandConfig(BrandPack.parse(hybridJson));
        assertTrue(ForegroundLaunchPolicy.brandRequiresForegroundJump(hybrid));
        assertTrue(ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(
                hybrid, true, false));
        assertFalse(ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(
                hybrid, true, true));
    }

    @Test
    public void shizukuSettingsStatusDoesNotMisleadSilentBrandsIntoEnablingForegroundSwitch() {
        ShizukuJump.PrereqSnapshot ready = ShizukuJump.PrereqSnapshot.evaluate(
                37, false, false, true, "13.6.0", 1086L, true, false, 13, true, 2000, true);

        // Silent background brand with jump=true & foreground=false must NOT report blocked jump prerequisite
        String silentStatus = ShizukuJump.formatSettingsStatus(
                ready, false, true, false, "长安引力域", "暂无记录");
        assertTrue(silentStatus.contains("默认支持后台直控"));
        assertFalse(silentStatus.contains("跳转指令在派发前会被拦截"));
        assertFalse(silentStatus.contains("需同时勾选「允许跳转官方 App 执行」"));

        // Foreground-required brand with jump=true & Shizuku READY runs directly via virtual display;
        // only when Shizuku is offline and foreground fallback is off does it report missing prerequisite
        String fgReadyStatus = ShizukuJump.formatSettingsStatus(
                ready, false, true, true, "奇瑞汽车", "暂无记录");
        assertTrue(fgReadyStatus.contains("前置状态：全部满足"));
        assertTrue(fgReadyStatus.contains("后台临时屏无感直控"));

        ShizukuJump.PrereqSnapshot offline = ShizukuJump.PrereqSnapshot.evaluate(
                37, false, false, true, "13.6.0", 1086L, false, false, -1, false, -1, true);
        String fgOfflineStatus = ShizukuJump.formatSettingsStatus(
                offline, false, true, true, "奇瑞汽车", "暂无记录");
        assertTrue(fgOfflineStatus.contains("前置未满足：上方「允许跳转官方 App 执行」尚未开启"));
    }

    @Test
    public void sourceGuardsVerifyMainActivityAndTripSettingsUseBrandAwareSaveWarningGate() throws IOException {
        String mainSrc = readPhoneJava("MainActivity.java");
        String tripSettingsSrc = readPhoneJava("TripSettings.java");

        assertTrue(mainSrc.contains("ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave("));
        assertFalse(mainSrc.contains("saved && app.actions.jump.enabled()"));

        assertTrue(tripSettingsSrc.contains("ForegroundLaunchPolicy.brandRequiresForegroundJump(app.brand)"));
        assertTrue(tripSettingsSrc.contains("ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave("));
        assertFalse(tripSettingsSrc.contains("if (jumpChecked && !pendingForegroundLaunchEnable)"));
    }

    private static BrandConfig loadBrand(String packFileName) throws Exception {
        String raw = readRepoFile("brand-packs/" + packFileName);
        return new BrandConfig(BrandPack.parse(new JSONObject(raw)));
    }

    private static String readPhoneJava(String fileName) throws IOException {
        return readRepoFile("android/app/src/main/java/com/otrong/carcontrol/phone/" + fileName);
    }

    private static String readRepoFile(String relativeFromRepoRoot) throws IOException {
        File cwd = new File(".").getCanonicalFile();
        File cursor = cwd;
        while (cursor != null) {
            File candidate = new File(cursor, relativeFromRepoRoot);
            if (candidate.isFile()) {
                return readUtf8(candidate);
            }
            cursor = cursor.getParentFile();
        }
        throw new IOException("Cannot locate repo file: " + relativeFromRepoRoot + " from " + cwd);
    }

    private static String readUtf8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FileInputStream in = new FileInputStream(file);
        try {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
