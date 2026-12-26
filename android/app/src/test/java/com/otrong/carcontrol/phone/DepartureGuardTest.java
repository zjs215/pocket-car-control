package com.otrong.carcontrol.phone;

import static org.junit.Assert.*;
import org.junit.Test;

public class DepartureGuardTest {
    private static final long T = 1_800_000_000_000L;
    private final SmartVehicleAlerts.Config config = new SmartVehicleAlerts.Config(true, 3, true, 20, "", "");

    private DepartureGuard.Report inspect(String motion, long time, int soc) {
        return DepartureGuard.inspect(config, "测试车", new VehicleStatus(null, null, null, soc,
                null, motion, time, ""), null, false, true, T, T + 180000);
    }

    @Test public void oneAttemptPerRoundAndNoRefreshWhenDataIsAlreadyFresh() {
        var round = new SmartVehicleAlerts.Departure("a", 2, T);
        assertTrue(DepartureGuard.canRefresh(round, 0, true, false));
        assertFalse(DepartureGuard.canRefresh(round, T, true, false));
        assertFalse(DepartureGuard.canRefresh(round, 0, false, false));
        assertFalse(DepartureGuard.canRefresh(round, 0, true, true));
        assertFalse(round.matches("b", 2, T + 180000, 3));
        assertFalse(round.matches("a", 3, T + 180000, 3));
        assertFalse(round.matches("a", 2, T + 16 * 60000, 3));
    }

    @Test public void staleMissingOrFutureEvidenceOnlyRequestsVerification() {
        for (long time : new long[]{0, T - 1, T + 180001}) {
            var r = inspect("未上锁", time, 10);
            assertFalse(r.fresh());
            assertEquals("离车待核对", r.wrist());
            assertNull(r.notices().unlockedAlert());
            assertNull(r.notices().lowBatteryAlert());
        }
    }

    @Test public void prioritizesSpecificHazardAndLabelsPhoneObservedTime() {
        var r = inspect("已上锁 · 车门全部关闭 · 天窗未关 · 已拔枪", T + 60000, 10);
        assertTrue(r.brief().contains("已上锁 · 天窗未关"));
        assertEquals("天窗未关", r.wrist());
        assertTrue(r.detail().contains("手机观察"));
        assertNotNull(r.notices().unlockedAlert());
        assertNotNull(r.notices().lowBatteryAlert());
        var recovered = inspect("已上锁 · 已插枪", T + 120000, 15);
        assertTrue(recovered.wrist().isEmpty());
        assertTrue(recovered.notices().resolvedUnlocked());
        assertTrue(recovered.notices().resolvedLowBattery());
    }

    @Test public void missingPlugEvidenceAndMissingLockDoNotImplyKnownStates() {
        var r = inspect("驻车", T + 1, 10);
        assertTrue(r.brief().contains("锁态待核对"));
        assertTrue(r.notices().lowBatteryAlert().body().contains("插枪状态待核对"));
        assertNull(r.notices().unlockedAlert());
    }
}
