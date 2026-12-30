package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class FeedbackBatch2TriageFixesTest {

    private static BrandPack loadVerifiedXpengPack() throws Exception {
        String[] candidates = {"../../brand-packs", "../brand-packs", "brand-packs"};
        for (int i = 0; i < candidates.length; i++) {
            Path dir = Paths.get(candidates[i]);
            if (Files.isDirectory(dir)) {
                byte[] bytes = Files.readAllBytes(dir.resolve("xpeng-v1.brandpack"));
                return BrandPackStore.verified(bytes);
            }
        }
        throw new IllegalStateException("brand-packs directory not found from " + new File(".").getAbsolutePath());
    }

    @Test
    public void drgc_activityRedirectRecordedRegardlessOfForegroundLaunchToggle() {
        assertTrue(GalaxyWidgets.shouldRecordActivityRedirect(
                ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY));
        assertFalse(GalaxyWidgets.shouldRecordActivityRedirect(
                ForegroundLaunchPolicy.ClickTargetKind.BACKGROUND_COMPONENT));
        assertFalse(GalaxyWidgets.shouldRecordActivityRedirect(
                ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN));
        assertFalse(GalaxyWidgets.shouldRecordActivityRedirect(null));
    }

    @Test
    public void n3vt_separateProximityReadBackDetectsGwmUnlockAndLockMotionTransitionsWithoutFalsePositives() {
        // 1. GWM screen-off unlock (10:45:12 / 10:45:52): "-" -> "车辆已解锁" with rev+2
        ActionRouter.Dispatch unlockSent = new ActionRouter.Dispatch(
                7, 10L, 100_000L, CarAction.UNLOCK, "ll_unlock", "target_unlock",
                null, null, ControlDirection.UNLOCK, ControlDirection.UNLOCK, null,
                false, false, "", "veh-gwm", 90_000L);
        assertTrue(ActionRouter.evaluateSeparateProximityReadBack(
                unlockSent, "veh-gwm", 12L, 90_000L, "车辆已解锁", true, false));
        // No frame advance -> false
        assertFalse(ActionRouter.evaluateSeparateProximityReadBack(
                unlockSent, "veh-gwm", 10L, 90_000L, "车辆已解锁", true, false));
        // Vehicle mismatch -> false
        assertFalse(ActionRouter.evaluateSeparateProximityReadBack(
                unlockSent, "veh-other", 12L, 95_000L, "车辆已解锁", true, false));

        // 2. GWM screen-off/screen-on lock (10:41:33 / 10:44:51): "车辆已解锁" -> "" with rev+2 on valid non-loading card
        ActionRouter.Dispatch lockFromUnlocked = new ActionRouter.Dispatch(
                7, 20L, 200_000L, CarAction.LOCK, "ll_lock", "target_lock",
                null, null, ControlDirection.LOCK, ControlDirection.LOCK, null,
                false, false, "车辆已解锁", "veh-gwm", 190_000L);
        assertTrue(ActionRouter.evaluateSeparateProximityReadBack(
                lockFromUnlocked, "veh-gwm", 22L, 190_000L, "", true, false));
        // Transient loading frame must NOT be mistaken for cleared unlocked banner
        assertFalse(ActionRouter.evaluateSeparateProximityReadBack(
                lockFromUnlocked, "veh-gwm", 21L, 190_000L, "", true, true));
        // Rejected lock where GWM redraws rev+1 but STILL shows "车辆已解锁" (10:44:15 / 10:46:06) -> false!
        assertFalse(ActionRouter.evaluateSeparateProximityReadBack(
                lockFromUnlocked, "veh-gwm", 21L, 190_000L, "车辆已解锁", true, false));
        // Explicit official failure text -> false
        assertFalse(ActionRouter.evaluateSeparateProximityReadBack(
                lockFromUnlocked, "veh-gwm", 21L, 195_000L, "指令执行失败", true, false));

        // 3. When pre-lock detail was already empty "", staying empty "" must NOT claim verified lock
        ActionRouter.Dispatch lockFromBlank = new ActionRouter.Dispatch(
                7, 30L, 300_000L, CarAction.LOCK, "ll_lock", "target_lock",
                null, null, ControlDirection.LOCK, ControlDirection.LOCK, null,
                false, false, "", "veh-gwm", 290_000L);
        assertFalse(ActionRouter.evaluateSeparateProximityReadBack(
                lockFromBlank, "veh-gwm", 31L, 290_000L, "", true, false));
        // Explicit locked text ("已闭锁") verifies cleanly
        assertTrue(ActionRouter.evaluateSeparateProximityReadBack(
                lockFromBlank, "veh-gwm", 31L, 295_000L, "车辆已闭锁", true, false));
    }

    @Test
    public void n3vt_separateLockTimeoutWithExplicitUnlockedMotionRollsBackOptimisticLockedState() {
        // Timed out SEPARATE_BUTTONS LOCK where live card still explicitly reads "车辆已解锁" -> roll back!
        assertTrue(ActionRouter.shouldRollBackSeparateLockStillExplicitlyUnlocked(
                GenericKeyEligibility.LockMode.SEPARATE_BUTTONS,
                ControlDirection.LOCK,
                true,
                true,
                ActionRouter.ReadBackVerdict.NO_UPDATE,
                true,
                false,
                "车辆已解锁"));

        // Blank motion text (normal post-lock GWM state when pre-lock wasn't unlocked, or BYD/Changan without lock text) -> do NOT roll back
        assertFalse(ActionRouter.shouldRollBackSeparateLockStillExplicitlyUnlocked(
                GenericKeyEligibility.LockMode.SEPARATE_BUTTONS,
                ControlDirection.LOCK,
                true,
                true,
                ActionRouter.ReadBackVerdict.NO_UPDATE,
                true,
                false,
                ""));

        // Loading card, invalid reading, UNLOCK attempt, STATEFUL_SINGLE, or already verified -> do NOT roll back
        assertFalse(ActionRouter.shouldRollBackSeparateLockStillExplicitlyUnlocked(
                GenericKeyEligibility.LockMode.SEPARATE_BUTTONS,
                ControlDirection.LOCK,
                true,
                true,
                ActionRouter.ReadBackVerdict.NO_UPDATE,
                true,
                true,
                "车辆已解锁"));
        assertFalse(ActionRouter.shouldRollBackSeparateLockStillExplicitlyUnlocked(
                GenericKeyEligibility.LockMode.SEPARATE_BUTTONS,
                ControlDirection.UNLOCK,
                true,
                true,
                ActionRouter.ReadBackVerdict.NO_UPDATE,
                true,
                false,
                "车辆已解锁"));
        assertFalse(ActionRouter.shouldRollBackSeparateLockStillExplicitlyUnlocked(
                GenericKeyEligibility.LockMode.STATEFUL_SINGLE,
                ControlDirection.LOCK,
                true,
                true,
                ActionRouter.ReadBackVerdict.NO_UPDATE,
                true,
                false,
                "车辆已解锁"));
        assertFalse(ActionRouter.shouldRollBackSeparateLockStillExplicitlyUnlocked(
                GenericKeyEligibility.LockMode.SEPARATE_BUTTONS,
                ControlDirection.LOCK,
                true,
                true,
                ActionRouter.ReadBackVerdict.VERIFIED_TARGET_STATE,
                true,
                false,
                "车辆已解锁"));
    }

    @Test
    public void phy3_xpengSupplementalUnlockPixelsAndDualButtonPromotionPreserveSingleButtonCards() throws Exception {
        BrandPack pack = loadVerifiedXpengPack();
        BrandConfig xpeng = new BrandConfig(pack);

        // 1. Pixel L1 guard: accepts close ic_widget_unlock match (L1 ~ 1.0) well separated from car_unlock_open / car_lock_close
        int count = 48 * 48;
        int[] unlockRef = new int[count];
        int[] liveUnlockSample = new int[count];
        int[] carUnlockOpenRef = new int[count];
        int[] bleStartSample = new int[count];
        for (int i = 0; i < count; i++) {
            boolean stroke = (i % 17 == 0);
            unlockRef[i] = stroke ? 0xFFFFFFFF : 0x00000000;
            liveUnlockSample[i] = stroke ? 0xFFF8F8F8 : 0x00000000;
            // Distinct accent & shifted stroke so L1 gap > 2.0
            carUnlockOpenRef[i] = (i % 11 == 0) ? 0xFF20D080 : 0x00000000;
            bleStartSample[i] = (i % 7 == 0) ? 0xFF3399FF : 0x00000000;
        }
        List<int[]> unlockRefs = Collections.singletonList(unlockRef);
        List<int[]> excludeRefs = Collections.singletonList(carUnlockOpenRef);

        WidgetIcons.Match matchedUnlock = WidgetIcons.matchXpengSupplementalUnlockPixels(
                liveUnlockSample, unlockRefs, excludeRefs);
        assertEquals(WidgetIcons.XPENG_SUPPLEMENTAL_UNLOCK_MATCH, matchedUnlock);
        assertNotNull(matchedUnlock);
        assertEquals(CarAction.UNLOCK, matchedUnlock.action());
        assertEquals(ControlDirection.UNLOCK, matchedUnlock.direction());

        // Rejects car_unlock_open and unrelated ble_start icons
        assertNull(WidgetIcons.matchXpengSupplementalUnlockPixels(
                carUnlockOpenRef, unlockRefs, excludeRefs));
        assertNull(WidgetIcons.matchXpengSupplementalUnlockPixels(
                bleStartSample, unlockRefs, excludeRefs));

        // 2. Card-level promotion: PHY3 card [ic_widget_1=unmapped ble_start, ic_widget_2=unlock, ic_widget_3=car_lock_close, ic_widget_4=trunk]
        Map<String, WidgetIcons.Match> icons = xpeng.controls.icons();
        WidgetTree.Button bleBtn = new WidgetTree.Button(
                null, "ll_widget_1", "fp_ble", null, "", "", null, null);
        WidgetTree.Button unlockBtn = new WidgetTree.Button(
                null, "ll_widget_2", "fp_unlock", null, "", "", WidgetIcons.XPENG_SUPPLEMENTAL_UNLOCK_MATCH, null);
        WidgetTree.Button closeLockBtn = new WidgetTree.Button(
                null, "ll_widget_3", "fp_lock", null, "", "", icons.get("car_lock_close"), null);
        WidgetTree.Button trunkBtn = new WidgetTree.Button(
                null, "ll_widget_4", "fp_trunk", null, "", "", icons.get("trunk_close"), null);

        List<WidgetTree.Button> phy3Buttons = Arrays.asList(bleBtn, unlockBtn, closeLockBtn, trunkBtn);
        assertTrue(GalaxyWidgets.hasCompanionSeparateUnlockAndLockButtons(xpeng, phy3Buttons));

        // Single-button KQ7N card [car_lock_close_night, air_cool, trunk, find] remains single stateful toggle (NOT promoted!)
        WidgetTree.Button singleLockBtn = new WidgetTree.Button(
                null, "ll_widget_1", "fp_single_lock", null, "", "", icons.get("car_lock_close_night"), null);
        WidgetTree.Button coolBtn = new WidgetTree.Button(
                null, "ll_widget_2", "fp_cool", null, "", "", icons.get("air_cool_close"), null);
        List<WidgetTree.Button> kq7nButtons = Arrays.asList(singleLockBtn, coolBtn, trunkBtn);
        assertFalse(GalaxyWidgets.hasCompanionSeparateUnlockAndLockButtons(xpeng, kq7nButtons));
        assertFalse(GalaxyWidgets.hasDualDirectionalLockButtons(xpeng, kq7nButtons));

        // Verify resolved SEPARATE_BUTTONS controls on PHY3 route UNLOCK -> ll_widget_2 and LOCK -> ll_widget_3
        Map<CarAction, BrandAdapter.Control> phy3Controls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        phy3Controls.put(CarAction.UNLOCK, new BrandAdapter.Control(
                new BrandAdapter.Target(xpeng.brand, 31, 4L, "ll_widget_2", "fp_unlock", "解锁", "", ControlDirection.UNLOCK, null, 4L),
                "", "", "解锁", ControlDirection.UNLOCK, true));
        phy3Controls.put(CarAction.LOCK, new BrandAdapter.Control(
                new BrandAdapter.Target(xpeng.brand, 31, 4L, "ll_widget_3", "fp_lock", "上锁", "", ControlDirection.LOCK, null, 4L),
                "", "", "上锁", ControlDirection.LOCK, false));
        phy3Controls.put(CarAction.TRUNK, new BrandAdapter.Control(
                new BrandAdapter.Target(xpeng.brand, 31, 4L, "ll_widget_4", "fp_trunk", "开启后备箱", "", null, null, 4L),
                "", "", "", ControlDirection.OPEN, false));

        assertTrue(GalaxyWidgets.hasResolvedSeparateLockControls(phy3Controls));
        assertEquals(CarAction.UNLOCK,
                ActionRouter.resolveVoiceControl(phy3Controls, CarAction.LOCK, ControlDirection.UNLOCK).action());
        assertEquals("ll_widget_2",
                ActionRouter.resolveVoiceControl(phy3Controls, CarAction.LOCK, ControlDirection.UNLOCK).control().target().slot());
        assertEquals(CarAction.LOCK,
                ActionRouter.resolveVoiceControl(phy3Controls, CarAction.LOCK, ControlDirection.LOCK).action());
        assertEquals("ll_widget_3",
                ActionRouter.resolveVoiceControl(phy3Controls, CarAction.LOCK, ControlDirection.LOCK).control().target().slot());
    }

    @Test
    public void phy3_ewug_xpengWideV2Digest16FallbackAndDualLockDirectionResolution() throws Exception {
        String openPadlockDigest =
                "000000000000007000d8008800800ff00810099009900ff00ff0000000000000:0002050e2a2a0600";
        String closedPadlockDigest =
                "000000000000018003c0024002400ff00810099009900ff00ff0000000000000:000814162a2a0600";
        String kq7nNightClosedPadlockDigest =
                "000000000000018003c0024002400ff00810099008100ff00ff0000000000000:000c14162a2a0600";
        String bleKeyShortcutDigest =
                "000000600030017807e804600c200c6006c00380018001000180008000000000:0000000000000000";
        String chargeMapShortcutDigest =
                "00000000000007e00c3008901918199809900810066003c00180000000000000:00062b2b2b160c00";

        WidgetIcons.Match openMatch = WidgetIcons.matchXpengWideV2Digest16(openPadlockDigest);
        WidgetIcons.Match closedMatch = WidgetIcons.matchXpengWideV2Digest16(closedPadlockDigest);
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK), openMatch);
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK), closedMatch);
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                WidgetIcons.matchXpengWideV2Digest16(kq7nNightClosedPadlockDigest));

        // ic_widget_ble_start maps to stateless CarAction.ENGINE ("钥匙启动", FB-261229-JVL7), never LOCK;
        // pure app-jump shortcuts and remote_start_close must remain unmapped (null).
        String remoteStartCloseDigest =
                "00000030003803d806600c3008100bd00a500bd00c30066003c0000000000000:020b122a32120c00";
        assertEquals(WidgetIcons.XPENG_BLE_START_MATCH, WidgetIcons.matchXpengWideV2Digest16(bleKeyShortcutDigest));
        assertNull(WidgetIcons.matchXpengWideV2Digest16(chargeMapShortcutDigest));
        assertNull(WidgetIcons.matchXpengWideV2Digest16(remoteStartCloseDigest));

        BrandPack xpengPack = loadVerifiedXpengPack();
        BrandConfig xpeng = new BrandConfig(xpengPack);
        WidgetTree.Button openBtn = new WidgetTree.Button(null, "ic_widget_2", "fp_open", null, "车锁", "", openMatch, null);
        WidgetTree.Button closedBtn = new WidgetTree.Button(null, "ic_widget_3", "fp_closed", null, "车锁", "", closedMatch, null);
        assertTrue(GalaxyWidgets.hasDualDirectionalLockButtons(xpeng, Arrays.asList(openBtn, closedBtn)));
        assertEquals(ControlDirection.UNLOCK,
                GalaxyWidgets.resolveDualLockSlotDirection(xpeng, WidgetTree.effectiveLockDirection(openMatch)));
        assertEquals(ControlDirection.LOCK,
                GalaxyWidgets.resolveDualLockSlotDirection(xpeng, WidgetTree.effectiveLockDirection(closedMatch)));
        // Single-button widgets (Y7M4 / KQ7N) remain stateful single-button toggles.
        assertFalse(GalaxyWidgets.hasDualDirectionalLockButtons(xpeng, Collections.singletonList(closedBtn)));
        assertNull(GalaxyWidgets.resolveDualLockSlotDirection(xpeng, null));
    }

    private static String readMainSourceUtf8(String fileName) throws Exception {
        String[] candidates = {
                "src/main/java/com/otrong/carcontrol/phone/" + fileName,
                "app/src/main/java/com/otrong/carcontrol/phone/" + fileName,
                "android/app/src/main/java/com/otrong/carcontrol/phone/" + fileName
        };
        for (int i = 0; i < candidates.length; i++) {
            Path p = Paths.get(candidates[i]);
            if (Files.isRegularFile(p)) {
                return new String(Files.readAllBytes(p), java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        throw new IllegalStateException("Source not found: " + fileName);
    }

    private static int[] buildPadlockPixelsFromDigest16(String alphaHex64, int baseR, int baseG, int baseB) {
        int[] pixels = new int[48 * 48];
        for (int cy = 0; cy < 16; cy++) {
            int rowMask = Integer.parseInt(alphaHex64.substring(cy * 4, cy * 4 + 4), 16);
            for (int cx = 0; cx < 16; cx++) {
                boolean opaque = ((rowMask >>> (15 - cx)) & 1) != 0;
                if (!opaque) continue;
                for (int dy = 0; dy < 3; dy++) {
                    for (int dx = 0; dx < 3; dx++) {
                        int y = cy * 3 + dy;
                        int x = cx * 3 + dx;
                        pixels[y * 48 + x] = (0xE4 << 24) | ((baseR & 0xFF) << 16)
                                | ((baseG & 0xFF) << 8) | (baseB & 0xFF);
                    }
                }
            }
        }
        return pixels;
    }

    @Test
    public void xpengApkAudit_monochromeOpenPadlockResolvesToStatelessUnlockEvenWithoutClosedCompanion() throws Exception {
        // 1. Source priority guard: matchXpengSupplementalUnlock must run BEFORE matchRenderedXpengWideV2
        // so live R.drawable.ic_widget_unlock is never shadowed by digest16 collision with car_unlock_open.
        String widgetIconsSrc = readMainSourceUtf8("WidgetIcons.java");
        int xpengBlock = widgetIconsSrc.indexOf("if (\"XPENG\".equals(config.id))");
        assertTrue("XPENG block missing in WidgetIcons.identify", xpengBlock > 0);
        int supplementalCall = widgetIconsSrc.indexOf("matchXpengSupplementalUnlock(resources, drawable)", xpengBlock);
        int renderedFallbackCall = widgetIconsSrc.indexOf("matchRenderedXpengWideV2(drawable)", xpengBlock);
        assertTrue("Supplemental unlock must precede rendered digest fallback",
                supplementalCall > xpengBlock && renderedFallbackCall > supplementalCall);

        // 2. Rendered pixel chroma guard on the shared open-padlock silhouette (ic_widget_unlock vs ic_widget_car_unlock_open):
        String openAlpha = "000000000000007000d8008800800ff00810099009900ff00ff0000000000000";
        String closedAlpha = "000000000000018003c0024002400ff00810099009900ff00ff0000000000000";

        int[] dayStatelessUnlock = buildPadlockPixelsFromDigest16(openAlpha, 24, 25, 22);
        int[] nightStatelessUnlock = buildPadlockPixelsFromDigest16(openAlpha, 204, 204, 204);
        int[] statefulGreenUnlocked = buildPadlockPixelsFromDigest16(openAlpha, 140, 182, 84);
        int[] closedPadlock = buildPadlockPixelsFromDigest16(closedAlpha, 24, 25, 22);

        assertFalse(WidgetIcons.isVividGreenXpengOpenPadlock(dayStatelessUnlock));
        assertFalse(WidgetIcons.isVividGreenXpengOpenPadlock(nightStatelessUnlock));
        assertTrue(WidgetIcons.isVividGreenXpengOpenPadlock(statefulGreenUnlocked));

        assertEquals(WidgetIcons.XPENG_SUPPLEMENTAL_UNLOCK_MATCH,
                WidgetIcons.matchXpengWideV2Pixels(dayStatelessUnlock));
        assertEquals(WidgetIcons.XPENG_SUPPLEMENTAL_UNLOCK_MATCH,
                WidgetIcons.matchXpengWideV2Pixels(nightStatelessUnlock));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                WidgetIcons.matchXpengWideV2Pixels(statefulGreenUnlocked));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                WidgetIcons.matchXpengWideV2Pixels(closedPadlock));

        // 3. Customized 4-slot P7(E28)/G3/G3i card keeping ONLY stateless ic_widget_unlock without closed padlock:
        BrandConfig xpeng = new BrandConfig(loadVerifiedXpengPack());
        Map<String, WidgetIcons.Match> icons = xpeng.controls.icons();
        WidgetTree.Button bleBtn = new WidgetTree.Button(
                null, "ic_widget_1", "fp_ble", null, "", "", null, null);
        WidgetTree.Button loneStatelessUnlockBtn = new WidgetTree.Button(
                null, "ic_widget_2", "fp_unlock", null, "解锁", "",
                WidgetIcons.matchXpengWideV2Pixels(dayStatelessUnlock), null);
        WidgetTree.Button coolBtn = new WidgetTree.Button(
                null, "ic_widget_3", "fp_cool", null, "极速降温", "", icons.get("air_cool_close"), null);
        WidgetTree.Button trunkBtn = new WidgetTree.Button(
                null, "ic_widget_4", "fp_trunk", null, "后备箱", "", icons.get("trunk_close"), null);

        List<WidgetTree.Button> customizedLoneUnlockButtons = Arrays.asList(
                bleBtn, loneStatelessUnlockBtn, coolBtn, trunkBtn);
        assertFalse(GalaxyWidgets.hasDualDirectionalLockButtons(xpeng, customizedLoneUnlockButtons));
        assertFalse(GalaxyWidgets.hasCompanionSeparateUnlockAndLockButtons(xpeng, customizedLoneUnlockButtons));
        assertTrue(GalaxyWidgets.hasSupplementalSeparateUnlockButton(xpeng, customizedLoneUnlockButtons));

        // Stateful single-button unlocked card (green ic_widget_car_unlock_open) stays STATEFUL_SINGLE (NOT separate!)
        WidgetTree.Button loneStatefulGreenBtn = new WidgetTree.Button(
                null, "ic_widget_1", "fp_green", null, "车锁", "",
                WidgetIcons.matchXpengWideV2Pixels(statefulGreenUnlocked), null);
        List<WidgetTree.Button> statefulUnlockedButtons = Arrays.asList(loneStatefulGreenBtn, coolBtn, trunkBtn);
        assertFalse(GalaxyWidgets.hasSupplementalSeparateUnlockButton(xpeng, statefulUnlockedButtons));
        assertFalse(GalaxyWidgets.hasCompanionSeparateUnlockAndLockButtons(xpeng, statefulUnlockedButtons));
    }
}
