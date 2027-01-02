package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 (zero Java 9+ APIs, zero Robolectric) regression suite for Shizuku virtual-display
 * Generic Proximity Key support on foreground-launch car brands.
 */
public final class ShizukuProximityKeyForegroundBrandsTest {

    @Test
    public void unlocksAllSixteenFourWheelForegroundBrandPacksWhilePreservingLegacyDefaultsAndExclusions() throws Exception {
        List<String> statefulForegroundPacks = Arrays.asList(
                "aion.json",
                "aito.json",
                "baojun.json",
                "chery.json",
                "cheryqq.json",
                "exeed.json",
                "fawvw.json",
                "freelander.json",
                "jetour.json",
                "mercedes.json",
                "nio.json",
                "nissan.json",
                "qiankun.json",
                "roewe.json",
                "venucia.json",
                "wuling.json"
        );
        for (int i = 0; i < statefulForegroundPacks.size(); i++) {
            String packName = statefulForegroundPacks.get(i);
            BrandConfig cfg = loadBrandConfig(packName);
            assertEquals(packName, GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(cfg));
            assertFalse(packName, GenericKeyEligibility.supportsBrand(cfg));
            assertTrue(packName, GenericKeyEligibility.blockedByForegroundLaunch(cfg, false));

            assertEquals(packName, GenericKeyEligibility.LockMode.STATEFUL_SINGLE,
                    GenericKeyEligibility.widgetLockMode(cfg));
            assertEquals(packName, GenericKeyEligibility.LockMode.STATEFUL_SINGLE,
                    GenericKeyEligibility.lockMode(cfg, true));
            assertTrue(packName, GenericKeyEligibility.supportsBrand(cfg, true));
            assertTrue(packName, GenericKeyEligibility.requiresShizukuRelay(cfg));
        }

        List<String> separateForegroundPacks = Arrays.asList("gwm.json", "leapmotor.json");
        for (int i = 0; i < separateForegroundPacks.size(); i++) {
            String packName = separateForegroundPacks.get(i);
            BrandConfig cfg = loadBrandConfig(packName);
            assertEquals(packName, GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(cfg));
            assertFalse(packName, GenericKeyEligibility.supportsBrand(cfg));
            assertTrue(packName, GenericKeyEligibility.blockedByForegroundLaunch(cfg, false));

            assertEquals(packName, GenericKeyEligibility.LockMode.SEPARATE_BUTTONS,
                    GenericKeyEligibility.widgetLockMode(cfg));
            assertEquals(packName, GenericKeyEligibility.LockMode.SEPARATE_BUTTONS,
                    GenericKeyEligibility.lockMode(cfg, true));
            assertTrue(packName, GenericKeyEligibility.supportsBrand(cfg, true));
            assertTrue(packName, GenericKeyEligibility.requiresShizukuRelay(cfg));
        }

        // Dedicated Galaxy & Lynk modules remain strictly excluded
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(BrandConfig.GALAXY, true));
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(BrandConfig.LYNKCO, true));
        assertFalse(GenericKeyEligibility.requiresShizukuRelay(BrandConfig.GEELY));

        // Compliance Redline 5.1.3: two-wheelers remain NONE even with Shizuku relay allowed
        List<String> twoWheelPacks = Arrays.asList(
                "benda.json",
                "niu.json",
                "tailg.json",
                "ninebot.json",
                "yadea.json",
                "sundirohonda.json",
                "cyclone.json"
        );
        for (int i = 0; i < twoWheelPacks.size(); i++) {
            String packName = twoWheelPacks.get(i);
            BrandConfig cfg = loadBrandConfig(packName);
            assertEquals(packName, GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.widgetLockMode(cfg));
            assertEquals(packName, GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(cfg, true));
            assertFalse(packName, GenericKeyEligibility.supportsBrand(cfg, true));
            assertFalse(packName, GenericKeyEligibility.requiresShizukuRelay(cfg));
        }

        // Read-only and single-direction/stateless packs remain excluded
        BrandConfig deepalReadOnly = loadSignedOrSourceBrandConfig("deepal.brandpack");
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(deepalReadOnly, true));

        List<String> incompletePacks = Arrays.asList(
                "ford.json",
                "forthing.json",
                "feifan.json",
                "hondaconnect.json",
                "jinjian.json",
                "vwanhui.json"
        );
        for (int i = 0; i < incompletePacks.size(); i++) {
            String packName = incompletePacks.get(i);
            BrandConfig cfg = loadBrandConfig(packName);
            assertEquals(packName, GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.widgetLockMode(cfg));
            assertEquals(packName, GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(cfg, true));
            assertFalse(packName, GenericKeyEligibility.supportsBrand(cfg, true));
            assertFalse(packName, GenericKeyEligibility.requiresShizukuRelay(cfg));
        }
    }

    @Test
    public void enforcesInitialLiveReadinessAndRetainsBoundProfileAcrossTransientShizukuDisconnects() throws Exception {
        BrandConfig gwm = loadBrandConfig("gwm.json");

        ShizukuJump.PrereqSnapshot notInstalled = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, false, null, 0L, false, false, -1, false, -1, true);
        ShizukuJump.PrereqSnapshot notRunning = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, false, false, -1, false, -1, true);
        ShizukuJump.PrereqSnapshot unauthorized = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, true, false, 13, false, 2000, true);
        ShizukuJump.PrereqSnapshot ready = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, true, false, 13, true, 2000, true);
        ShizukuJump.PrereqSnapshot unsupportedAndroid = ShizukuJump.PrereqSnapshot.evaluate(
                33, false, false, true, "13.6.0", 1086L, true, false, 13, true, 2000, true);
        ShizukuJump.PrereqSnapshot cleanupBlocked = ShizukuJump.PrereqSnapshot.evaluate(
                36, true, false, true, "13.6.0", 1086L, true, false, 13, true, 2000, true);

        // Missing Shizuku booster switch blocks regardless of bound state; Shizuku booster ON + READY alone unlocks
        assertFalse(GenericKeyEligibility.blockedByForegroundLaunch(gwm, false, true, ready, false));
        assertTrue(GenericKeyEligibility.blockedByForegroundLaunch(gwm, true, false, ready, false));
        assertFalse(GenericKeyEligibility.blockedByForegroundLaunch(gwm, false, true, ready, true));
        assertTrue(GenericKeyEligibility.blockedByForegroundLaunch(gwm, true, false, ready, true));

        // Before initial binding (!alreadyBoundProfile): requires live Shizuku READY
        assertTrue(GenericKeyEligibility.blockedByForegroundLaunch(gwm, true, true, notInstalled, false));
        assertTrue(GenericKeyEligibility.blockedByForegroundLaunch(gwm, true, true, notRunning, false));
        assertTrue(GenericKeyEligibility.blockedByForegroundLaunch(gwm, true, true, unauthorized, false));
        assertFalse(GenericKeyEligibility.blockedByForegroundLaunch(gwm, true, true, ready, false));

        // After binding (alreadyBoundProfile): transient service loss keeps monitoring alive for safety alerts
        assertFalse(GenericKeyEligibility.blockedByForegroundLaunch(gwm, true, true, notRunning, true));
        assertFalse(GenericKeyEligibility.blockedByForegroundLaunch(gwm, true, true, unauthorized, true));
        assertFalse(GenericKeyEligibility.blockedByForegroundLaunch(gwm, true, true, notInstalled, true));
        assertFalse(GenericKeyEligibility.blockedByForegroundLaunch(gwm, true, true, ready, true));

        // Fatal platform/cleanup states block even when already bound
        assertTrue(GenericKeyEligibility.blockedByForegroundLaunch(gwm, true, true, unsupportedAndroid, true));
        assertTrue(GenericKeyEligibility.blockedByForegroundLaunch(gwm, true, true, cleanupBlocked, true));

        // Standby hints & setup guidance
        assertEquals("", GenericKeyEligibility.shizukuRuntimeStandbyHint(gwm, true, true, ready));
        assertTrue(GenericKeyEligibility.shizukuRuntimeStandbyHint(gwm, true, true, notRunning)
                .contains("Shizuku 未运行"));
        assertTrue(GenericKeyEligibility.shizukuRuntimeStandbyHint(gwm, true, true, unauthorized)
                .contains("Shizuku 未授权"));
        assertEquals("", GenericKeyEligibility.shizukuRuntimeStandbyHint(gwm, false, true, ready));
        assertTrue(GenericKeyEligibility.shizukuRuntimeStandbyHint(gwm, true, false, ready)
                .contains("Shizuku 增强模式"));

        String setupGuide = GenericKeyEligibility.formatShizukuRelaySetupGuidance(
                gwm, false, false, notRunning, true, "GWM_BLE_01");
        assertTrue(setupGuide.contains("已保留原无感钥匙配置（GWM_BLE_01）"));
        assertTrue(setupGuide.contains("Shizuku 增强模式"));
        assertTrue(setupGuide.contains("原生蓝牙钥匙"));
    }

    @Test
    public void gatesProximityForegroundDispatchWithoutUnlockReplayAndProtectsClickSafety() throws Exception {
        BrandConfig xiaomi = loadBrandConfig("xiaomi.json");
        assertTrue(ForegroundLaunchPolicy.requiresXiaomiOfficialConfirm(
                xiaomi.id, CarAction.LOCK, ControlDirection.UNLOCK));
        assertFalse(ForegroundLaunchPolicy.requiresXiaomiOfficialConfirm(
                xiaomi.id, CarAction.LOCK, ControlDirection.LOCK));

        ShizukuJump.PrereqSnapshot ready = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, true, false, 13, true, 2000, true);
        ShizukuJump.PrereqSnapshot notRunning = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, false, false, -1, false, -1, true);

        // Manual official confirmation (e.g. Xiaomi unlock dialog) is never silently automated
        assertEquals(ActionRouter.ProximityJumpGateOutcome.BLOCKED_OFFICIAL_MANUAL_CONFIRM,
                ActionRouter.evaluateProximityForegroundGate(true, true, true, ready, false));

        // Offline Shizuku or disabled jump switch blocks immediately without unlock queue enqueue,
        // while Shizuku READY + jump switch ON proceeds even when main-screen jump fallback is OFF
        assertEquals(ActionRouter.ProximityJumpGateOutcome.BLOCKED_SHIZUKU_UNREADY,
                ActionRouter.evaluateProximityForegroundGate(false, true, true, notRunning, false));
        assertEquals(ActionRouter.ProximityJumpGateOutcome.BLOCKED_SHIZUKU_UNREADY,
                ActionRouter.evaluateProximityForegroundGate(false, true, false, ready, false));
        assertEquals(ActionRouter.ProximityJumpGateOutcome.PROCEED_SILENT_JUMP,
                ActionRouter.evaluateProximityForegroundGate(false, false, true, ready, false));

        String lockBlockedReason = ActionRouter.formatProximityShizukuBlockedReason(
                ControlDirection.LOCK, true, true, notRunning, "长城汽车");
        assertTrue(lockBlockedReason.contains("未运行"));
        assertTrue(lockBlockedReason.contains("长城汽车"));
        assertTrue(lockBlockedReason.contains("离开自动上锁"));

        String unlockBlockedReason = ActionRouter.formatProximityShizukuBlockedReason(
                ControlDirection.UNLOCK, false, false, ready, "蔚来");
        assertTrue(unlockBlockedReason.contains("Shizuku 增强模式"));
        assertTrue(unlockBlockedReason.contains("靠近自动解锁"));

        // Busy virtual display yields WAITING_JUMP_BUSY
        assertEquals(ActionRouter.ProximityJumpGateOutcome.WAITING_JUMP_BUSY,
                ActionRouter.evaluateProximityForegroundGate(false, true, true, ready, true));

        // Ready & idle proceeds via silent virtual display
        assertEquals(ActionRouter.ProximityJumpGateOutcome.PROCEED_SILENT_JUMP,
                ActionRouter.evaluateProximityForegroundGate(false, true, true, ready, false));

        // Post-settle click safety checks
        assertEquals(ActionRouter.ProximityJumpClickDecision.ABORT_STATE_CHANGED,
                ActionRouter.evaluateProximityJumpClickSafety(
                        false, true, true, ControlDirection.LOCK, false, false,
                        OfficialWidgetWakePolicy.PostWakeControlCheck.PROCEED_CLICK));
        assertEquals(ActionRouter.ProximityJumpClickDecision.ABORT_IN_CABIN_OR_DRIVING,
                ActionRouter.evaluateProximityJumpClickSafety(
                        true, true, true, ControlDirection.LOCK, true, false,
                        OfficialWidgetWakePolicy.PostWakeControlCheck.PROCEED_CLICK));
        assertEquals(ActionRouter.ProximityJumpClickDecision.ABORT_IN_CABIN_OR_DRIVING,
                ActionRouter.evaluateProximityJumpClickSafety(
                        true, true, true, ControlDirection.UNLOCK, false, true,
                        OfficialWidgetWakePolicy.PostWakeControlCheck.PROCEED_CLICK));
        assertEquals(ActionRouter.ProximityJumpClickDecision.SKIP_ALREADY_AT_TARGET,
                ActionRouter.evaluateProximityJumpClickSafety(
                        true, true, true, ControlDirection.LOCK, false, false,
                        OfficialWidgetWakePolicy.PostWakeControlCheck.ALREADY_AT_TARGET_DIRECTION));
        assertEquals(ActionRouter.ProximityJumpClickDecision.PROCEED_CLICK,
                ActionRouter.evaluateProximityJumpClickSafety(
                        true, true, true, ControlDirection.LOCK, false, false,
                        OfficialWidgetWakePolicy.PostWakeControlCheck.PROCEED_CLICK));
    }

    @Test
    public void rollsBackProximityEngineOnUnlockFailureAndSupportsOneTapBannerLinkage() {
        CarProximityEngine engine = new CarProximityEngine();
        engine.onLocalLockTriggered();
        assertTrue(engine.isInferredLocked());

        engine.onUnlockCompleted();
        assertFalse(engine.isInferredLocked());

        engine.onLocalUnlockFailed();
        assertTrue(engine.isInferredLocked());

        ShizukuJump.PrereqSnapshot ready = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, true, false, 13, true, 2000, true);
        assertEquals("环境体检 ›", TripSettings.compactPrereqBannerAction(ready));
        assertEquals("环境体检 ›",
                TripSettings.compactPrereqBannerAction(ready, false, true, true));
        assertEquals("环境体检 ›",
                TripSettings.compactPrereqBannerAction(ready, true, true, true));
    }

    @Test
    public void enforcesStaticArchitecturalAndCopyInvariants() throws Exception {
        String actionRouterSrc = readPhoneSource("ActionRouter.java");
        int routePos = actionRouterSrc.indexOf("dispatchGenericProximityViaShizukuJump(");
        assertTrue("ActionRouter must route GENERIC_PROXIMITY foreground actions via ShizukuJump", routePos > 0);
        int implStart = actionRouterSrc.indexOf("private DispatchResult dispatchGenericProximityViaShizukuJump(");
        assertTrue(implStart > 0);
        int implEnd = actionRouterSrc.indexOf("private void notifyProximityLockBlockedByShizuku(", implStart);
        String proximityJumpBody = implEnd > implStart
                ? actionRouterSrc.substring(implStart, implEnd)
                : actionRouterSrc.substring(implStart);
        assertFalse("Proximity Shizuku jump must never enqueue unlock continuations",
                proximityJumpBody.contains("enqueueLockedContinuation"));

        String panelSrc = readPhoneSource("BluetoothKeyPanelController.java");
        assertTrue(panelSrc.contains("配置 Shizuku 无感接力"));
        assertFalse("BluetoothKeyPanelController must never contain legacy term 蓝牙钥匙",
                panelSrc.contains("蓝牙钥匙"));

        String eligibilitySrc = readPhoneSource("GenericKeyEligibility.java");
        assertTrue(eligibilitySrc.contains("原生蓝牙钥匙"));
        assertTrue(eligibilitySrc.contains("无感钥匙"));
        assertFalse(eligibilitySrc.contains("无感蓝牙钥匙"));

        String jumpSrc = readPhoneSource("ShizukuJump.java");
        assertTrue(jumpSrc.contains("PROXIMITY_SILENT_CONTROL"));
        assertTrue(jumpSrc.contains("prewarmForProximityApproach"));
        assertFalse("ShizukuJump must never silently mutate foreground-launch preference",
                jumpSrc.contains("setForegroundLaunchEnabled("));

        String widgetsSrc = readPhoneSource("GalaxyWidgets.java");
        assertTrue("Background proximity refresh must suppress DIRECT_ACTIVITY widget clicks",
                widgetsSrc.contains("suppressDirectActivityClick"));
    }

    private static BrandConfig loadBrandConfig(String fileName) throws Exception {
        String raw = readBrandPackFile(fileName);
        return new BrandConfig(BrandPack.parse(new JSONObject(raw)));
    }

    private static BrandConfig loadSignedOrSourceBrandConfig(String fileName) throws Exception {
        String raw = readBrandPackFile(fileName);
        JSONObject outer = new JSONObject(raw);
        if (outer.has("payload") && !outer.has("package")) {
            byte[] decoded = java.util.Base64.getDecoder().decode(outer.getString("payload"));
            String innerJson = new String(decoded, StandardCharsets.UTF_8);
            return new BrandConfig(BrandPack.parse(new JSONObject(innerJson)));
        }
        return new BrandConfig(BrandPack.parse(outer));
    }

    private static String readBrandPackFile(String fileName) throws Exception {
        String[] dirs = new String[]{"../../brand-packs", "../brand-packs", "brand-packs"};
        for (int i = 0; i < dirs.length; i++) {
            File f = new File(dirs[i], fileName);
            if (f.isFile()) {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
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
