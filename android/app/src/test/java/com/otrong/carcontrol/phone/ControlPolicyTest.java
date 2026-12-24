package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ControlPolicyTest {
    @Test public void allowsArmingWithoutWearableService() {
        assertTrue(ControlPolicy.canArm(true, true));
        assertFalse(ControlPolicy.canArm(false, true));
        assertFalse(ControlPolicy.canArm(true, false));
    }

    @Test public void keepsWidgetsListeningInBackgroundForArmedVoiceControl() {
        assertTrue(ControlPolicy.shouldListenWidgets(false, false, true, true));
        assertTrue(ControlPolicy.shouldListenWidgets(false, true, false, false));
        assertTrue(ControlPolicy.shouldListenWidgets(true, false, false, false));
        assertFalse(ControlPolicy.shouldListenWidgets(false, false, true, false));
        assertFalse(ControlPolicy.shouldListenWidgets(false, false, false, true));
    }

    @Test public void keepsWidgetsListeningWhenOnlyBluetoothKeyMonitoringIsArmed() {
        assertTrue(ControlPolicy.shouldListenWidgets(false, false, false, true, true));
        assertFalse(ControlPolicy.shouldListenWidgets(false, false, false, true, false));
        assertFalse(ControlPolicy.shouldListenWidgets(false, false, false, false, true));
    }

    @Test public void keepsWidgetsListeningWhileSystemConfigurePageIsOpen() {
        assertTrue(ControlPolicy.shouldListenWidgets(false, false, false, false, false, true));
        assertFalse(ControlPolicy.shouldListenWidgets(false, false, false, false, false, false));
    }

    @Test public void voiceControlDoesNotRequireWearableServiceWhileWearChannelDoes() {
        assertEquals("", ControlPolicy.liveControlNotice("", false, false, true));
        assertEquals("请在手机点击「允许车控」", ControlPolicy.liveControlNotice("", false, false, false));
        assertEquals("请先启动手机端穿戴通信", ControlPolicy.liveControlNotice("", true, false, true));
        assertEquals("", ControlPolicy.liveControlNotice("", true, true, true));
        assertEquals("正在同步银河车况", ControlPolicy.liveControlNotice("正在同步银河车况", false, false, true));
    }

    @Test public void treatsWidgetLoadingAndConfirmationOverlayWaitAsTransientBlocks() {
        assertTrue(ControlPolicy.isTransientWidgetBlock("loading", "加载中"));
        assertTrue(ControlPolicy.isTransientWidgetBlock("", "加载中"));
        assertTrue(ControlPolicy.isTransientWidgetBlock("", "等待官方卡片更新"));
        assertFalse(ControlPolicy.isTransientWidgetBlock("unknown", "请在手机核对车门锁态"));
        assertFalse(ControlPolicy.isTransientWidgetBlock("", ""));
    }

    @Test public void defersBackgroundWidgetViewTreeParseOnlyWhenScreenOffAndNoConsumerActive() {
        assertFalse(ControlPolicy.shouldParseWidgetImmediately(false, false, false, false, false, false));
        assertTrue(ControlPolicy.shouldParseWidgetImmediately(true, false, false, false, false, false));
        assertTrue(ControlPolicy.shouldParseWidgetImmediately(false, true, false, false, false, false));
        assertTrue(ControlPolicy.shouldParseWidgetImmediately(false, false, true, false, false, false));
        assertTrue(ControlPolicy.shouldParseWidgetImmediately(false, false, false, true, false, false));
        assertTrue(ControlPolicy.shouldParseWidgetImmediately(false, false, false, false, true, false));
        assertTrue(ControlPolicy.shouldParseWidgetImmediately(false, false, false, false, false, true));
    }

    @Test public void restartReceiverEnablesOnlyWhenAnyBackgroundFeatureIsConfigured() {
        assertFalse(KeyMonitorRestartReceiver.shouldEnable(false, false, false));
        assertTrue(KeyMonitorRestartReceiver.shouldEnable(true, false, false));
        assertTrue(KeyMonitorRestartReceiver.shouldEnable(false, true, false));
        assertTrue(KeyMonitorRestartReceiver.shouldEnable(false, false, true));
    }

    @Test public void holdsAutoDisarmDuringTransientWidgetColdStartFlickerAndDisarmsOnSustainedLogoutOrUnbind() {
        long t0 = 10_000L;
        long deadline = t0 + ControlPolicy.SETUP_DISARM_GRACE_MS;

        // 1. Bound authorized card enters transient setup/cold-start frame -> HOLD_GRACE up to 15s
        assertEquals(ControlPolicy.DisarmDecision.HOLD_GRACE,
                ControlPolicy.evaluateAutoDisarm(true, false, false, true, 0L, t0));
        assertEquals(30_000L, ControlPolicy.SETUP_DISARM_GRACE_MS);
        assertEquals(ControlPolicy.DisarmDecision.HOLD_GRACE,
                ControlPolicy.evaluateAutoDisarm(true, false, false, true, deadline, t0 + 3_000L));
        // Covers 17s launcher desktop cold-start refresh window observed in FB-261223-DAAY
        assertEquals(ControlPolicy.DisarmDecision.HOLD_GRACE,
                ControlPolicy.evaluateAutoDisarm(true, false, false, true, deadline, t0 + 17_000L));

        // 2. Recovery RemoteViews frame within grace window restores KEEP_ARMED
        assertEquals(ControlPolicy.DisarmDecision.KEEP_ARMED,
                ControlPolicy.evaluateAutoDisarm(true, true, false, false, deadline, t0 + 2_000L));

        // 3. Sustained logout beyond 15s grace window triggers DISARM_NOW
        assertEquals(ControlPolicy.DisarmDecision.DISARM_NOW,
                ControlPolicy.evaluateAutoDisarm(true, false, false, true, deadline, deadline));

        // 4. Unbound card, mismatched cardId, or changed brandpack authorization disarms immediately (0ms)
        assertEquals(ControlPolicy.DisarmDecision.DISARM_NOW,
                ControlPolicy.evaluateAutoDisarm(true, false, false, false, 0L, t0));
    }
}
