package com.otrong.carcontrol.watch;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class VehicleMotionColorTest {
    @Test
    public void vehicleStatesUseDistinctColorsAndDayContrast() {
        assertEquals(0xff53b9f5, VehicleMotionColor.of("已驻车", false));
        assertEquals(0xff17648f, VehicleMotionColor.of("已驻车", true));
        assertEquals(0xffffb16a, VehicleMotionColor.of("已驻车 · 车窗未关", false));
        assertEquals(0xff55d8c8, VehicleMotionColor.of("行驶中", false));
        assertEquals(0xffc7a7ff, VehicleMotionColor.of("充电中", false));
        assertEquals(0xffc7a7ff, VehicleMotionColor.of("预计01小时25分钟充满", false));
        assertEquals(0xff683bbc, VehicleMotionColor.of("剩余35分钟充满", true));
        assertEquals(0xffc7a7ff, VehicleMotionColor.of("快充中 · 80%", false));
        assertEquals(0xffc7a7ff, VehicleMotionColor.of("已插枪", false));
        assertEquals(0xff8999a6, VehicleMotionColor.of("已充满", false));
        assertEquals(0xff8999a6, VehicleMotionColor.of("未充电", false));
        assertEquals(0xffffb16a, VehicleMotionColor.of("充电异常", false));
        assertEquals(0xff8999a6, VehicleMotionColor.of("状态未知", false));
        org.junit.Assert.assertTrue(WatchProtocol.isAlertMotion("预计01小时25分钟充满"));
        org.junit.Assert.assertTrue(WatchProtocol.isAlertMotion("快充中"));
    }
}
