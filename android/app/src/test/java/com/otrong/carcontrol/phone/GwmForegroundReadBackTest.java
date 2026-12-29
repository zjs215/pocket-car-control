package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static com.otrong.carcontrol.phone.WidgetReadBackJudge.Verdict.*;
import static org.junit.Assert.*;

public final class GwmForegroundReadBackTest {
    private static ActionRouter.Dispatch sent(CarAction action, String before) {
        return new ActionRouter.Dispatch(7, 10, 1234, action, "button", "target",
                null, null, null, action == CarAction.LOCK ? ControlDirection.LOCK : null,
                null, true, false, before, "same", 1000);
    }

    private static BrandAdapter.Control button(int card, ControlDirection dir) {
        return new BrandAdapter.Control(new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, card,
                11, "button", "icon", "", "", dir, null, 0), "");
    }

    private static WidgetReadBackJudge.Verdict read(ActionRouter.Dispatch dispatch,
            String motion, long rev, long time, boolean loading) {
        return WidgetReadBackJudge.evaluateGwmLock(dispatch, "same", button(7, dispatch.targetDirection()),
                rev, time, motion, true, loading, "a", "a");
    }

    @Test public void staleTimeCanStillShowAnExplicitTransitionOnANewFrame() {
        ActionRouter.Dispatch unlock = sent(CarAction.UNLOCK, "");
        assertEquals(TARGET_MATCHED, read(unlock, "车辆已解锁", 11, 1000, false));
        assertEquals(TARGET_MATCHED, read(sent(CarAction.LOCK, "车辆已解锁"), "车辆已闭锁", 11, 1100, false));
        assertNotEquals(TARGET_MATCHED, read(unlock, "车辆已解锁", 10, 1100, false));
        assertNotEquals(TARGET_MATCHED, read(unlock, "车辆已解锁", 11, 999, false));
        assertNotEquals(TARGET_MATCHED, read(unlock, "车辆已解锁", 11, 1100, true));
        assertNotEquals(TARGET_MATCHED, read(unlock, "已闭锁/已解锁", 11, 1100, false));
        assertNotEquals(TARGET_MATCHED, read(unlock, "车辆已解锁", 12, 1100, false)); // button still at revision 11
        assertEquals(OFFICIAL_FAILURE, read(unlock, "指令执行失败", 11, 1100, false));
    }

    @Test public void aFreshTimestampOrMissingBannerNeverConfirmsLocking() {
        ActionRouter.Dispatch lock = sent(CarAction.LOCK, "车辆已解锁");
        assertEquals(REFRESHED_CONTENT_CHANGED, read(lock, "车辆已解锁", 11, 1100, false));
        assertNotEquals(TARGET_MATCHED, read(lock, "", 11, 1100, false));
        assertNotEquals(TARGET_MATCHED, read(sent(CarAction.LOCK, "已闭锁"), "已闭锁", 11, 1100, false));
        assertNotEquals(TARGET_MATCHED, read(sent(CarAction.UNLOCK, ""), "", 11, 1100, false));
        assertTrue(ControlReceipts.Stage.REFRESHED.text.contains("待核对"));
    }

    @Test public void requireSameVehicleCardAndDirection() {
        ActionRouter.Dispatch unlock = sent(CarAction.UNLOCK, "");
        assertEquals(VEHICLE_MISMATCH, WidgetReadBackJudge.evaluateGwmLock(unlock, "other",
                button(7, null), 11, 1100, "已解锁", true, false, "", ""));
        for (BrandAdapter.Control wrong : new BrandAdapter.Control[]{
                button(8, null), button(7, ControlDirection.LOCK), null}) {
            assertNotEquals(TARGET_MATCHED, WidgetReadBackJudge.evaluateGwmLock(unlock, "same",
                    wrong, 11, 1100, "已解锁", true, false, "", ""));
        }
        assertNotEquals(TARGET_MATCHED, WidgetReadBackJudge.evaluateGwmLock(unlock, "same",
                button(7, null), 11, 1100, "已解锁", false, false, "", ""));
    }

    @Test public void slowReadbackKeepsExistingSharedLockFunctionBusyWithoutReissuing() throws Exception {
        BrandConfig brand = new BrandConfig(BrandPackStore.verified(
                Files.readAllBytes(Path.of("../../brand-packs/gwm-v3.brandpack"))));
        ActionRouter.Dispatch unlock = sent(CarAction.UNLOCK, "");
        assertEquals(10_000L, ActionRouter.controlWaitMs(brand, unlock));
        assertEquals(5_000L, ActionRouter.controlWaitMs(brand, sent(CarAction.CLIMATE, "")));
        assertEquals(5_000L, ActionRouter.controlWaitMs(BrandConfig.GALAXY, unlock));
        ControlDispatches<ActionRouter.Dispatch> pending = new ControlDispatches<>();
        String key = ControlDispatches.function(CarAction.UNLOCK);
        pending.add(key, unlock, false);
        assertEquals(ControlDispatches.Block.FUNCTION, pending.block(ControlDispatches.function(CarAction.LOCK), false));
        assertEquals(ControlDispatches.Block.FUNCTION, pending.block(key, false));
        assertTrue(pending.remove(key, unlock));
        assertTrue(pending.isEmpty());
    }
}
