package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 (zero Robolectric, zero Java 9+ APIs) regression suite for Shizuku virtual-display
 * single-switch gate simplification, dynamic lockscreen expectation summaries, and in-place
 * {@link ShizukuPermissionHealer} dual-subject permission healing inside
 * {@link LockscreenExpectationAndSelfTest}.
 */
public final class ShizukuLockscreenExpectationAndJumpUnifyTest {

    @Test
    public void lockscreenMatrixSummaryReflectsShizukuVirtualDisplayReadinessAndFallbackModes() throws Exception {
        BrandConfig gwm = loadBrand("gwm.json");
        BrandConfig xiaomi = loadBrand("xiaomi.json");
        BrandConfig tailg = loadBrand("tailg.json");
        BrandConfig byd = loadBrand("byd.json");

        ShizukuJump.PrereqSnapshot ready = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, true, false, 13, true, 2000, true);
        ShizukuJump.PrereqSnapshot notRunning = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, false, false, -1, false, -1, true);
        ShizukuJump.PrereqSnapshot notInstalled = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, false, null, 0L, false, false, -1, false, -1, false);

        Map<CarAction, BrandAdapter.Control> emptyResolved =
                Collections.<CarAction, BrandAdapter.Control>emptyMap();

        // 1. GWM with Shizuku active + fallback ON
        String gwmShizukuWithFallback = LockscreenExpectationAndSelfTest.buildBrandActionMatrixSummary(
                gwm, emptyResolved, false, true, ready, true);
        assertTrue(gwmShizukuWithFallback.contains("Shizuku 临时屏息屏直控"));
        assertTrue(gwmShizukuWithFallback.contains("无需亮屏解锁"));
        assertTrue(gwmShizukuWithFallback.contains("退回解锁接力兜底"));
        assertFalse(gwmShizukuWithFallback.contains("全部车控动作均为「需解锁接力」"));

        // 2. GWM with Shizuku active + main-screen jump fallback OFF (virtual-display only)
        String gwmShizukuOnly = LockscreenExpectationAndSelfTest.buildBrandActionMatrixSummary(
                gwm, emptyResolved, false, true, ready, false);
        assertTrue(gwmShizukuOnly.contains("Shizuku 临时屏息屏直控"));
        assertTrue(gwmShizukuOnly.contains("已关闭主屏跳转兜底"));

        // 3. GWM with Shizuku switch ON, service temporarily NOT_RUNNING
        String gwmOfflineWithFallback = LockscreenExpectationAndSelfTest.buildBrandActionMatrixSummary(
                gwm, emptyResolved, false, true, notRunning, true);
        assertTrue(gwmOfflineWithFallback.contains("未运行"));
        assertTrue(gwmOfflineWithFallback.contains("暂退回「需解锁接力」"));

        String gwmOfflineNoFallback = LockscreenExpectationAndSelfTest.buildBrandActionMatrixSummary(
                gwm, emptyResolved, false, true, notRunning, false);
        assertTrue(gwmOfflineNoFallback.contains("仅 Shizuku 临时屏直控"));
        assertTrue(gwmOfflineNoFallback.contains("未运行"));

        // 4. GWM with Shizuku READY on device, but Shizuku booster switch not yet enabled
        String gwmPromote = LockscreenExpectationAndSelfTest.buildBrandActionMatrixSummary(
                gwm, emptyResolved, false, false, ready, true);
        assertTrue(gwmPromote.contains("检测到本机 Shizuku 已就绪"));
        assertTrue(gwmPromote.contains("Shizuku 增强模式"));

        // 5. Classic non-Shizuku baseline preserved
        String gwmBaseline = LockscreenExpectationAndSelfTest.buildBrandActionMatrixSummary(
                gwm, emptyResolved, false, false, notInstalled, true);
        assertTrue(gwmBaseline.contains("全部车控动作均为「需解锁接力」"));

        // 6. Mixed action-level foreground brand upgrades relay actions when Shizuku is ready
        JSONObject mixedJson = new JSONObject(readRepoFile("brand-packs/byd.json"));
        mixedJson.getJSONObject("controls")
                .put("foregroundLaunch", false)
                .put("foregroundLaunchActions", new JSONArray().put("trunk"));
        BrandConfig mixedBrand = new BrandConfig(BrandPack.parse(mixedJson));
        Map<CarAction, BrandAdapter.Control> mixedControls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        mixedControls.put(CarAction.LOCK, null);
        mixedControls.put(CarAction.TRUNK, null);
        String mixedShizuku = LockscreenExpectationAndSelfTest.buildBrandActionMatrixSummary(
                mixedBrand, mixedControls, false, true, ready, false);
        assertTrue(mixedShizuku.contains("已启用 Shizuku 临时屏息屏直控 [后备箱]"));
        assertTrue(mixedShizuku.contains("原生锁屏直控 [车锁]"));

        // 7. Manual official-confirm & pure background brands keep exact expectations
        String tailgSummary = LockscreenExpectationAndSelfTest.buildBrandActionMatrixSummary(
                tailg, emptyResolved, false, true, ready, true);
        assertTrue(tailgSummary.contains("透明确认弹窗"));
        assertTrue(tailgSummary.contains("不支持 Shizuku 虚拟屏"));

        String xiaomiSummary = LockscreenExpectationAndSelfTest.buildBrandActionMatrixSummary(
                xiaomi, emptyResolved, false, true, ready, true);
        assertTrue(xiaomiSummary.contains("车门解锁 → 需官方二次确认"));

        String bydSummary = LockscreenExpectationAndSelfTest.buildBrandActionMatrixSummary(
                byd, emptyResolved, false, false, ready, false);
        assertTrue(bydSummary.contains("全部已适配动作均支持「锁屏直控」"));

        // 8. Compact entry subtitle in confirmation sheet reflects live Shizuku direct control
        assertTrue(LockscreenExpectationAndSelfTest.compactEntrySummary(gwm, true, ready)
                .contains("Shizuku 临时屏息屏直控已生效"));
        assertEquals(LockscreenExpectationAndSelfTest.compactEntrySummary(tailg),
                LockscreenExpectationAndSelfTest.compactEntrySummary(tailg, true, ready));
    }

    @Test
    public void dualSubjectPermissionHealLabelsAndInPlaceFlowAvoidRedundantSettingsJumps() {
        assertEquals("核对 ›", LockscreenExpectationAndSelfTest.resolveSubjectActionLabel(true, true, true));
        assertEquals("核对 ›", LockscreenExpectationAndSelfTest.resolveSubjectActionLabel(true, false, false));
        assertEquals("一键修复 ›", LockscreenExpectationAndSelfTest.resolveSubjectActionLabel(false, true, true));
        assertEquals("一键修复 ›", LockscreenExpectationAndSelfTest.resolveSubjectActionLabel(false, true, false));
        assertEquals("去开启 ›", LockscreenExpectationAndSelfTest.resolveSubjectActionLabel(false, false, true));
        assertEquals("去配置 ›", LockscreenExpectationAndSelfTest.resolveSubjectActionLabel(false, false, false));

        ShizukuPermissionHealer.HealOutcome healedOk = new ShizukuPermissionHealer.HealOutcome(
                true, false, true, false, Arrays.asList("省电无限制", "后台运行限制解除"), "");
        ShizukuPermissionHealer.HealOutcome colorOsBlocked = new ShizukuPermissionHealer.HealOutcome(
                true, true, false, false, Collections.<String>emptyList(), "coloros_adb_limited");
        ShizukuPermissionHealer.HealOutcome partialOnly = new ShizukuPermissionHealer.HealOutcome(
                true, false, false, false, Arrays.asList("后台运行限制解除"), "");

        // Restricted -> healed to healthy stays in-place without jumping out to Android Settings
        assertEquals(LockscreenExpectationAndSelfTest.HealFlowDecision.STAY_HEALED_IN_PLACE,
                LockscreenExpectationAndSelfTest.evaluatePostHealFlow(false, true, healedOk));

        // ColorOS ADB firewall blocked stays in-place with explicit developer-options guidance
        assertEquals(LockscreenExpectationAndSelfTest.HealFlowDecision.STAY_COLOROS_FIREWALL_BLOCKED,
                LockscreenExpectationAndSelfTest.evaluatePostHealFlow(false, false, colorOsBlocked));

        // Vendor private battery manager still restricted falls back to opening ROM app settings
        assertEquals(LockscreenExpectationAndSelfTest.HealFlowDecision.FALLBACK_OPEN_SYSTEM_SETTINGS,
                LockscreenExpectationAndSelfTest.evaluatePostHealFlow(false, false, partialOnly));

        // Clicking "核对 ›" on an already healthy subject still opens system Settings for manual inspection
        assertEquals(LockscreenExpectationAndSelfTest.HealFlowDecision.FALLBACK_OPEN_SYSTEM_SETTINGS,
                LockscreenExpectationAndSelfTest.evaluatePostHealFlow(true, true, healedOk));
    }

    @Test
    public void shizukuReadySatisfiesForegroundGateWithoutMainScreenJumpWhilePreservingSafetyBoundaries()
            throws Exception {
        BrandConfig gwm = loadBrand("gwm.json");
        BrandConfig tailg = loadBrand("tailg.json");
        BrandConfig byd = loadBrand("byd.json");

        ShizukuJump.PrereqSnapshot readyJumpOn = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, true, false, 13, true, 2000, true);
        ShizukuJump.PrereqSnapshot readyJumpOff = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, true, false, 13, true, 2000, false);
        ShizukuJump.PrereqSnapshot notRunningJumpOn = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, false, false, -1, false, -1, true);

        // 1. Wearable & phone pre-checks pass on GWM when Shizuku booster is ON & READY even with foregroundLaunch=false
        assertEquals("", ForegroundLaunchPolicy.prepareBlockedHint(
                gwm, CarAction.LOCK, ControlDirection.UNLOCK, true, false, gwm.appName, true, readyJumpOn));
        assertEquals("", ForegroundLaunchPolicy.prepareBlockedHint(
                gwm, CarAction.CLIMATE, ControlDirection.OPEN, true, false, gwm.appName, false, readyJumpOn));

        // 2. When Shizuku switch is OFF or Shizuku is NOT_RUNNING and foregroundLaunch=false, pre-check blocks cleanly
        assertFalse(ForegroundLaunchPolicy.prepareBlockedHint(
                gwm, CarAction.LOCK, ControlDirection.UNLOCK, true, false, gwm.appName, true, readyJumpOff).isEmpty());
        assertFalse(ForegroundLaunchPolicy.prepareBlockedHint(
                gwm, CarAction.LOCK, ControlDirection.UNLOCK, true, false, gwm.appName, true, notRunningJumpOn).isEmpty());

        // 3. Tailg transparent manual-confirm dialog still blocks without main-screen foregroundLaunch
        assertFalse(ForegroundLaunchPolicy.prepareBlockedHint(
                tailg, CarAction.LOCK, ControlDirection.UNLOCK, true, false, tailg.appName, true, readyJumpOn).isEmpty());
        assertTrue(ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(tailg, true, false, true));

        // 4. Enabling Shizuku booster when Shizuku is already READY no longer nags or warns on save
        assertFalse(ForegroundLaunchPolicy.shouldPromptForegroundLinkageOnJumpEnable(
                gwm, true, false, readyJumpOn));
        assertTrue(ForegroundLaunchPolicy.shouldPromptForegroundLinkageOnJumpEnable(
                gwm, true, false, notRunningJumpOn));
        assertFalse(ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(
                gwm, true, false, true));
        assertTrue(ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(
                gwm, true, false, false));

        // 5. Generic Proximity Key unlocks with Shizuku booster alone when Shizuku is READY
        assertTrue(GenericKeyEligibility.hasShizukuRelaySwitchesConfigured(false, true));
        assertTrue(GenericKeyEligibility.isShizukuRelayLiveReady(false, true, readyJumpOn));
        assertFalse(GenericKeyEligibility.blockedByForegroundLaunch(gwm, false, true, readyJumpOn, false));
        assertFalse(GenericKeyEligibility.blockedByForegroundLaunch(byd, false, false, readyJumpOff, false));
    }

    @Test
    public void sourceGuardsVerifyInPlaceHealerAndVirtualDisplayWiring() throws IOException {
        String lockscreenSrc = readPhoneJava("LockscreenExpectationAndSelfTest.java");
        assertTrue(lockscreenSrc.contains("ShizukuPermissionHealer.healSubjectPermissions("));
        assertTrue(lockscreenSrc.contains("evaluatePostHealFlow("));
        assertTrue(lockscreenSrc.contains("app.actions.jump.check("));

        String mainSrc = readPhoneJava("MainActivity.java");
        assertTrue(mainSrc.contains("ForegroundLaunchPolicy.applyShizukuRelaySheetState("));

        String routerSrc = readPhoneJava("ActionRouter.java");
        assertTrue(routerSrc.contains("shizukuOnlyVirtualRelay"));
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
