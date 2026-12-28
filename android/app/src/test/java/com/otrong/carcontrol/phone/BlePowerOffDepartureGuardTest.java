package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.phone.DepartureWalkDetector.WalkCadenceTracker;
import com.otrong.carcontrol.phone.DepartureWalkDetector.WalkGateState;

import org.junit.Test;

import static org.junit.Assert.*;

/** Virtual time, fake sensor events and widget readings only. */
public final class BlePowerOffDepartureGuardTest {
    private static void peak(WalkCadenceTracker tracker, long at, float high) {
        tracker.onLinearAcceleration(at - 70, .1f);
        tracker.onLinearAcceleration(at, high);
        tracker.onLinearAcceleration(at + 70, .2f);
    }

    @Test public void doorSlamHandlingShakingAndShortWalkCannotReleaseGate() {
        WalkCadenceTracker tracker = new WalkCadenceTracker(0);
        peak(tracker, 100, 3.5f);
        for (int i = 0; i < 8; i++) peak(tracker, 2_800 + i * 2_200, 1.8f);
        for (int i = 0; i < 40; i++) peak(tracker, 22_000 + i * 200, 2.4f);
        assertEquals(WalkGateState.HOLDING_STATIONARY_OR_NEARBY, tracker.evaluate(30_000));
        for (int i = 0; i < 5; i++) peak(tracker, 33_000 + i * 520, 2f);
        assertEquals(WalkGateState.HOLDING_STATIONARY_OR_NEARBY, tracker.evaluate(36_000));
        for (int i = 0; i < 30; i++) peak(tracker, 38_000 + i * 500, 1.1f);
        assertEquals(WalkGateState.HOLDING_STATIONARY_OR_NEARBY, tracker.evaluate(55_000));
        assertEquals(WalkGateState.HOLDING_STATIONARY_OR_NEARBY, tracker.evaluate(119_999));
        assertEquals(WalkGateState.ABANDONED_DWELL_TIMEOUT, tracker.evaluate(120_000));
    }

    @Test public void nineStepsMustSpanEnoughTimeAndWaitForGrace() {
        WalkCadenceTracker tracker = new WalkCadenceTracker(0);
        for (int i = 0; i < 9; i++) peak(tracker, 100 + i * 520, 1.6f);
        assertEquals(9, tracker.totalValidSteps());
        assertEquals(4_160L, tracker.spanMs());
        assertEquals(WalkGateState.WAITING_MIN_GRACE, tracker.evaluate(7_999));
        assertEquals(WalkGateState.CONFIRMED_WALK_AWAY, tracker.evaluate(8_000));
        WalkCadenceTracker shortSpan = new WalkCadenceTracker(0);
        for (int i = 0; i < 9; i++) shortSpan.onHardwareStep(5_000 + i * 350);
        assertEquals(WalkGateState.HOLDING_STATIONARY_OR_NEARBY, shortSpan.evaluate(8_100));
    }

    @Test public void splitWalkNeedsThirteenStepsIncludingRecentActivity() {
        WalkCadenceTracker tracker = new WalkCadenceTracker(0);
        for (int i = 0; i < 6; i++) tracker.onHardwareStep(100 + i * 520);
        for (int i = 0; i < 6; i++) tracker.onHardwareStep(5_700 + i * 520);
        assertEquals(WalkGateState.HOLDING_STATIONARY_OR_NEARBY, tracker.evaluate(8_400));
        tracker.onHardwareStep(8_820);
        assertEquals(WalkGateState.CONFIRMED_WALK_AWAY, tracker.evaluate(8_820));
        assertEquals(WalkGateState.HOLDING_STATIONARY_OR_NEARBY, tracker.evaluate(15_000));
        tracker.onHardwareStep(70_000);
        assertEquals(WalkGateState.HOLDING_STATIONARY_OR_NEARBY, tracker.evaluate(70_000));
        assertEquals(0, tracker.totalValidSteps());
    }

    @Test public void onlyPhysicalDoorsAndLidsBlockDeparture() {
        for (String token : new String[]{"车门未关", "车门开启", "后备箱开启", "后备厢未关", "前备箱未关",
                "前备厢未关", "尾门：开启", "引擎盖未关", "机盖未关", "车窗透气  右后门未关严"}) {
            assertTrue(token, SmartVehicleAlerts.detectDoorOrTrunkAjar(token));
        }
        assertFalse(SmartVehicleAlerts.detectDoorOrTrunkAjar(null));
        assertFalse(SmartVehicleAlerts.detectDoorOrTrunkAjar("车窗透气 天窗未关 车锁未关 车门已关闭"));
        assertFalse(SmartVehicleAlerts.detectDoorOrTrunkAjar("开启后备箱"));
    }
}
