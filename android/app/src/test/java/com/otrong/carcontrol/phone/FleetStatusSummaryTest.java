package com.otrong.carcontrol.phone;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public final class FleetStatusSummaryTest {
    private static VehicleProfile car(String id, int card) {
        return new VehicleProfile(id, "GALAXY", VehicleType.CAR, "模拟车", card, false,
                "", 0, "", null, false, false, true, 500L, 500L);
    }

    @Test public void bothLiveAndCachedSummariesKeepNegationAndProgress() {
        var cars = List.of(car("veh_example1", 101), car("veh_example2", 102));
        for (String motion : List.of("未上锁", "上锁失败", "正在上锁", "未充电", "充电完成", "已上锁")) {
            var reading = new VehicleStatus(100, 100, null, 50, null, motion, 1000L, "刚刚");
            var result = PhoneCockpitCard.compileFleetCapsules(
                    cars, cars.get(0).vehicleId(), reading, id -> reading);
            assertEquals(2, result.size());
            for (var card : result) assertEquals("未上锁".equals(motion) ? "未锁" : motion, card.lockSummary());
        }
    }

    @Test public void onlyUnambiguousCompletedStatesMayBeCondensed() {
        for (String m : List.of("车辆未上锁", "未锁定", "未设防", "车门未锁", "驻车 · 已解锁")) {
            assertEquals(m, "未锁", FleetStatusSummary.fromMotion(m));
        }
        for (String m : List.of("车门已锁", "设防中", "已闭锁", "充电中 · 已上锁")) {
            assertEquals(m, "已上锁", FleetStatusSummary.fromMotion(m));
        }
        for (String m : List.of("未锁 / 已上锁", "已上锁 · 解锁中", "已上锁（状态未知）", "已上锁，车辆离线")) {
            assertEquals(m, "锁态待核对", FleetStatusSummary.fromMotion(m));
        }
        assertEquals("锁态待核对", FleetStatusSummary.fromMotion("车辆已上锁状态刷新操作尚未完成"));
        assertEquals("状态未知", FleetStatusSummary.fromMotion(null));
    }
}
