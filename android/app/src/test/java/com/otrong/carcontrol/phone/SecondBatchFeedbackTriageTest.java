package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression tests (strictly Java 8 APIs, pure JUnit4) covering:
 * <ul>
 *   <li>FB-261227-PHY3: XPeng 5.25.0 {@code WidgetProviderWideV2} monochrome open-padlock
 *       {@code digest16} fallback recognition and dual-padlock separate {@code UNLOCK}/{@code LOCK}
 *       slot direction resolution without breaking single-button stateful XPeng widgets.</li>
 *   <li>FB-261227-N3VT: {@code GENERIC_PROXIMITY} readback evaluation on {@code SEPARATE_BUTTONS}
 *       official widget token dispatches (GWM 2.2.5 {@code MiddleAppWidgetProvider}) so confirmed
 *       or redrawn status frames are not misclassified as {@code TIMEOUT_NO_FRAME}, while genuine
 *       zero-frame stalls or unflipped lock failures remain unverified.</li>
 * </ul>
 */
public final class SecondBatchFeedbackTriageTest {

    // Captured from FB-261227-PHY3-snap.json & FB-261225-KQ7N-snap.json (XPeng 5.25.0 WidgetProviderWideV2)
    private static final String PHY3_REFRESH_DIGEST =
            "00000000018007e00c3018181008300c300c100018000c2007e0018000000000:0000000000000000";
    private static final String PHY3_EDIT_DIGEST =
            "00000000000003c007e00c30199813c813c819980c3007e003c0000000000000:0004322d2d320400";
    private static final String PHY3_BLE_KEY_SHORTCUT_DIGEST =
            "000000600030017807e804600c200c6006c00380018001000180008000000000:0000000000000000";
    private static final String PHY3_OPEN_PADLOCK_DIGEST =
            "000000000000007000d8008800800ff00810099009900ff00ff0000000000000:0002050e2a2a0600";
    private static final String PHY3_CLOSED_PADLOCK_DIGEST =
            "000000000000018003c0024002400ff00810099009900ff00ff0000000000000:000814162a2a0600";
    private static final String PHY3_TRUNK_DIGEST =
            "00000000000000001f80006000180008018802c81e7803800100000000000000:000006010d170800";

    private static final String KQ7N_NIGHT_BLE_KEY_SHORTCUT_DIGEST =
            "00000030003003f8066004200420066003c0018001c0018001c0000000000000:020b16160c0c0c00";
    private static final String KQ7N_NIGHT_CLOSED_PADLOCK_DIGEST =
            "000000000000018003c0024002400ff00810099008100ff00ff0000000000000:000c14162a2a0600";
    private static final String KQ7N_NIGHT_CHARGE_MAP_SHORTCUT_DIGEST =
            "00000000000007e00c3008901918199809900810066003c00180000000000000:00062b2b2b160c00";

    private static Path resolveRepoFile(String relativeFromRoot) {
        List<Path> candidates = Arrays.asList(
                Paths.get("..", "..", relativeFromRoot),
                Paths.get("..", relativeFromRoot),
                Paths.get(relativeFromRoot));
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        throw new AssertionError("Missing repository file: " + relativeFromRoot);
    }

    private static JSONObject loadBrandJson(String fileName) throws Exception {
        Path path = resolveRepoFile("brand-packs/" + fileName);
        return new JSONObject(new String(Files.readAllBytes(path), StandardCharsets.UTF_8));
    }

    @Test
    public void phy3_xpengWideV2Digest16RecognizesOpenAndClosedPadlocksAndFiltersAppShortcuts() {
        assertEquals(
                new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                WidgetIcons.matchXpengWideV2Digest16(PHY3_OPEN_PADLOCK_DIGEST));
        assertEquals(
                new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                WidgetIcons.matchXpengWideV2Digest16(PHY3_CLOSED_PADLOCK_DIGEST));
        assertEquals(
                new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                WidgetIcons.matchXpengWideV2Digest16(KQ7N_NIGHT_CLOSED_PADLOCK_DIGEST));

        // Pure app-jump shortcuts (Bluetooth key page, charging map) and non-lock icons must not match lock.
        assertNull(WidgetIcons.matchXpengWideV2Digest16(PHY3_BLE_KEY_SHORTCUT_DIGEST));
        assertNull(WidgetIcons.matchXpengWideV2Digest16(KQ7N_NIGHT_BLE_KEY_SHORTCUT_DIGEST));
        assertNull(WidgetIcons.matchXpengWideV2Digest16(KQ7N_NIGHT_CHARGE_MAP_SHORTCUT_DIGEST));
        assertNull(WidgetIcons.matchXpengWideV2Digest16(PHY3_TRUNK_DIGEST));
        assertNull(WidgetIcons.matchXpengWideV2Digest16(PHY3_REFRESH_DIGEST));
        assertNull(WidgetIcons.matchXpengWideV2Digest16(PHY3_EDIT_DIGEST));
    }

    @Test
    public void phy3_xpengDualPadlockSlotsResolveOpenToUnlockAndClosedToLockWhilePreservingSingleLock() throws Exception {
        BrandConfig xpeng = new BrandConfig(BrandPack.parse(loadBrandJson("xpeng.json")));
        WidgetIcons.Match openPadlockMatch = WidgetIcons.matchXpengWideV2Digest16(PHY3_OPEN_PADLOCK_DIGEST);
        WidgetIcons.Match closedPadlockMatch = xpeng.pack.controls().icons().get("car_lock_close");
        WidgetIcons.Match trunkMatch = xpeng.pack.controls().icons().get("trunk_close");
        assertNotNull(openPadlockMatch);
        assertNotNull(closedPadlockMatch);
        assertNotNull(trunkMatch);

        // 1. PHY3 dual-padlock layout: slot 2 = open padlock (解锁), slot 3 = closed padlock (上锁), slot 4 = trunk
        WidgetTree.Button slot2OpenPadlock = new WidgetTree.Button(
                null, "ic_widget_2", "fp_slot2", null, "车锁", "", openPadlockMatch, null);
        WidgetTree.Button slot3ClosedPadlock = new WidgetTree.Button(
                null, "ic_widget_3", "fp_slot3", null, "车锁", "", closedPadlockMatch, null);
        WidgetTree.Button slot4Trunk = new WidgetTree.Button(
                null, "ic_widget_4", "fp_slot4", null, "后备箱", "", trunkMatch, null);

        assertFalse(WidgetTree.shouldDropDuplicateLockIcons(true, 2, 1, 1));
        List<WidgetTree.Button> phy3Buttons = Arrays.asList(slot2OpenPadlock, slot3ClosedPadlock, slot4Trunk);
        assertTrue(GalaxyWidgets.hasDualDirectionalLockButtons(xpeng, phy3Buttons));

        // On XPeng dual-padlock widgets, open padlock (raw LOCK) resolves to UNLOCK, closed padlock (raw UNLOCK) resolves to LOCK.
        ControlDirection slot2RawDir = WidgetTree.effectiveLockDirection(openPadlockMatch);
        ControlDirection slot3RawDir = WidgetTree.effectiveLockDirection(closedPadlockMatch);
        assertEquals(ControlDirection.LOCK, slot2RawDir);
        assertEquals(ControlDirection.UNLOCK, slot3RawDir);
        assertEquals(ControlDirection.UNLOCK, GalaxyWidgets.resolveDualLockSlotDirection(xpeng, slot2RawDir));
        assertEquals(ControlDirection.LOCK, GalaxyWidgets.resolveDualLockSlotDirection(xpeng, slot3RawDir));

        // 2. Single-padlock XPeng widgets (KQ7N / ZBLT / L2SL) keep stateful single-button behavior unchanged.
        List<WidgetTree.Button> singleLockButtons = Arrays.asList(slot3ClosedPadlock, slot4Trunk);
        assertFalse(GalaxyWidgets.hasDualDirectionalLockButtons(xpeng, singleLockButtons));

        // 3. Non-XPeng dual-lock packs (e.g. AION where lock_open is already UNLOCK and lock_close is LOCK) are untouched.
        BrandConfig aion = new BrandConfig(BrandPack.parse(loadBrandJson("aion.json")));
        assertEquals(ControlDirection.UNLOCK, GalaxyWidgets.resolveDualLockSlotDirection(aion, ControlDirection.UNLOCK));
        assertEquals(ControlDirection.LOCK, GalaxyWidgets.resolveDualLockSlotDirection(aion, ControlDirection.LOCK));
        assertNull(GalaxyWidgets.resolveDualLockSlotDirection(xpeng, null));
    }

    @Test
    public void n3vt_gwmSeparateButtonsProximityReadBackAndMicroTraceDistinguishUpdateFromStall() throws Exception {
        BrandConfig gwm = new BrandConfig(BrandPack.parse(loadBrandJson("gwm.json")));
        assertEquals(GenericKeyEligibility.LockMode.SEPARATE_BUTTONS, GenericKeyEligibility.lockMode(gwm));

        // 1. N3VT 10:41:18 & 10:45:12: proximity UNLOCK advances official timestamp and sets motion to "车辆已解锁"
        BrandAdapter.Target unlockTargetInitial = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 31, 10L, "appwidget_remote_function_one", "fp_u_10",
                "解锁", "", null, null, 10L);
        ActionRouter.Dispatch unlockSent = new ActionRouter.Dispatch(
                31, 10L, 1_000_000L, CarAction.UNLOCK, "appwidget_remote_function_one",
                unlockTargetInitial.key(), null, null, ControlDirection.UNLOCK, null, null,
                false, false, "", "veh-gwm", 990_000L);
        BrandAdapter.Control unlockUpdated = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 31, 12L, "appwidget_remote_function_one", "fp_u_12",
                "解锁", "", null, null, 12L), "", "", "解锁", null, true);

        ActionRouter.ReadBackVerdict verifiedUnlock = ActionRouter.evaluateReadBack(
                unlockUpdated, unlockSent, "veh-gwm", 1_002_000L, "车辆已解锁", true);
        assertEquals(ActionRouter.ReadBackVerdict.VERIFIED_TARGET_STATE, verifiedUnlock);
        assertEquals(FeedbackDiagnosticProbes.ControlTraceOutcome.WIDGET_UPDATED,
                ActionRouter.resolveControlMicroTraceOutcome("", false, true, false,
                        verifiedUnlock, 990_000L, 1_002_000L));

        // 2. N3VT 10:41:33 & 10:44:36: same-minute redraw (帧rev+2, minute timestamp unchanged) -> REFRESHED_PENDING_VERIFY -> WIDGET_UPDATED
        ActionRouter.ReadBackVerdict sameMinuteRedraw = ActionRouter.evaluateReadBack(
                unlockUpdated, unlockSent, "veh-gwm", 990_000L, "车辆已解锁", true);
        assertEquals(ActionRouter.ReadBackVerdict.REFRESHED_PENDING_VERIFY, sameMinuteRedraw);
        assertEquals(FeedbackDiagnosticProbes.ControlTraceOutcome.WIDGET_UPDATED,
                ActionRouter.resolveControlMicroTraceOutcome("", false, false, true,
                        sameMinuteRedraw, 990_000L, 990_000L));

        // 3. Separate LOCK dispatch where targetDirection is null but phoneLockDirection is LOCK:
        //    - Must NOT verify when motion still shows "车辆已解锁" (N3VT 10:45:24 real-vehicle lock rejection)
        //    - Verifies when timestamp advances and motion confirms "已闭锁"
        BrandAdapter.Target lockTargetInitial = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 31, 20L, "appwidget_remote_function_two", "fp_l_20",
                "闭锁", "", null, null, 20L);
        ActionRouter.Dispatch lockSent = new ActionRouter.Dispatch(
                31, 20L, 2_000_000L, CarAction.LOCK, "appwidget_remote_function_two",
                lockTargetInitial.key(), null, null, ControlDirection.LOCK, null, null,
                false, false, "车辆已解锁", "veh-gwm", 1_990_000L);
        BrandAdapter.Control lockRedrawnStillUnlocked = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 31, 21L, "appwidget_remote_function_two", "fp_l_21",
                "闭锁", "", null, null, 21L), "", "", "闭锁", ControlDirection.LOCK, false);
        assertEquals(ActionRouter.ReadBackVerdict.REFRESHED_PENDING_VERIFY,
                ActionRouter.evaluateReadBack(lockRedrawnStillUnlocked, lockSent,
                        "veh-gwm", 2_005_000L, "车辆已解锁", true));
        assertEquals(ActionRouter.ReadBackVerdict.VERIFIED_TARGET_STATE,
                ActionRouter.evaluateReadBack(lockRedrawnStillUnlocked, lockSent,
                        "veh-gwm", 2_005_000L, "已闭锁", true));

        // 4. N3VT 10:46:06: genuine zero-frame stall (帧rev+0, 官方时间未动) remains NO_UPDATE -> TIMEOUT_NO_FRAME
        BrandAdapter.Control lockNoFrame = new BrandAdapter.Control(lockTargetInitial, "", "", "闭锁", ControlDirection.LOCK, false);
        ActionRouter.ReadBackVerdict stalled = ActionRouter.evaluateReadBack(
                lockNoFrame, lockSent, "veh-gwm", 1_990_000L, "车辆已解锁", true);
        assertEquals(ActionRouter.ReadBackVerdict.NO_UPDATE, stalled);
        assertEquals(FeedbackDiagnosticProbes.ControlTraceOutcome.TIMEOUT_NO_FRAME,
                ActionRouter.resolveControlMicroTraceOutcome("", false, false, true,
                        stalled, 1_990_000L, 1_990_000L));
    }

    @Test
    public void n3vt_actionRouterOnWidgetChangeEvaluatesReadBackForGenericProximityFallthrough() throws Exception {
        Path routerPath = resolveRepoFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/ActionRouter.java");
        String src = new String(Files.readAllBytes(routerPath), StandardCharsets.UTF_8);
        assertTrue("GENERIC_PROXIMITY must fall through to evaluateReadBack when genericLockReadBack returns false",
                src.contains("if (sent.entry() == LegacyEntry.GENERIC_PROXIMITY && genericLockReadBack(sent))"));
        assertFalse("GENERIC_PROXIMITY must not bypass evaluateReadBack via an exclusive else-if branch",
                src.contains("} else if (sent.entry() == LegacyEntry.GENERIC_PROXIMITY) {"));
    }
}
