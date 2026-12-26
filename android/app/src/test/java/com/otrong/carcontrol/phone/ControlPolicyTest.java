package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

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

    private final List<Runnable> pending = new ArrayList<>();
    private int expirations;
    private final ControlPolicy.SetupGrace grace = new ControlPolicy.SetupGrace((task, delay) -> {
        assertEquals(30_000L, delay.longValue());
        pending.add(task);
    }, task -> assertTrue(pending.remove(task)), () -> expirations++);

    @Test public void matchingColdStartWaitsOnceAndRecoversWithoutPermanentRevocation() {
        assertEquals(ControlPolicy.DisarmDecision.HOLD_GRACE,
                grace.evaluate(true, false, false, true, 1000));
        Runnable old = pending.get(0);
        assertEquals(ControlPolicy.DisarmDecision.HOLD_GRACE,
                grace.evaluate(true, false, false, true, 18_000));
        assertEquals(1, pending.size());
        assertTrue(grace.holding(30_999));
        assertFalse(grace.holding(31_000));
        assertEquals(ControlPolicy.DisarmDecision.KEEP_ARMED,
                grace.evaluate(true, true, false, false, 31_000));
        assertTrue(pending.isEmpty());
        old.run();
        assertEquals(0, expirations);
    }

    @Test public void previousVehicleTimerCannotRevokeNextVehicleOrExtendItsDeadline() {
        grace.evaluate(true, false, false, true, 1000);
        Runnable old = pending.get(0);
        grace.clear();
        grace.evaluate(true, false, false, true, 20_000);
        old.run();
        assertEquals(0, expirations);
        assertTrue(grace.holding(49_999));
        assertEquals(ControlPolicy.DisarmDecision.DISARM_NOW,
                grace.evaluate(true, false, false, true, 50_000));
        assertTrue(pending.isEmpty());
    }

    @Test public void timeoutWithoutNewFrameRechecksOnceAndManualRevokeCancelsIt() {
        grace.evaluate(true, false, false, true, 1000);
        Runnable timeout = pending.remove(0);
        timeout.run();
        timeout.run();
        assertEquals(1, expirations);
        assertFalse(grace.pending());
        grace.evaluate(true, false, false, true, 40_000);
        grace.clear();
        assertTrue(pending.isEmpty());
        assertFalse(grace.pending());
    }

    @Test public void mismatchedBindingNeverGetsGraceAndLossDuringWaitRevokesImmediately() {
        assertEquals(ControlPolicy.DisarmDecision.DISARM_NOW,
                grace.evaluate(true, false, false, false, 1000));
        assertTrue(pending.isEmpty());
        grace.evaluate(true, false, false, true, 2000);
        assertEquals(ControlPolicy.DisarmDecision.DISARM_NOW,
                grace.evaluate(true, false, false, false, 3000));
        assertTrue(pending.isEmpty());
        assertEquals(ControlPolicy.DisarmDecision.KEEP_ARMED,
                grace.evaluate(true, false, true, false, 4000));
        assertFalse(grace.pending());
    }

    @Test public void holdsAutoDisarmDuringTransientWidgetColdStartFlickerAndDisarmsOnSustainedLogoutOrUnbind() {
        long t0 = 10_000L;
        long deadline = t0 + ControlPolicy.SETUP_DISARM_GRACE_MS;

        // 1. Bound authorized card enters transient setup/cold-start frame -> HOLD_GRACE up to 30s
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

        // 3. Sustained logout beyond 30s grace window triggers DISARM_NOW
        assertEquals(ControlPolicy.DisarmDecision.DISARM_NOW,
                ControlPolicy.evaluateAutoDisarm(true, false, false, true, deadline, deadline));

        // 4. Unbound card, mismatched cardId, or changed brandpack authorization disarms immediately (0ms)
        assertEquals(ControlPolicy.DisarmDecision.DISARM_NOW,
                ControlPolicy.evaluateAutoDisarm(true, false, false, false, 0L, t0));
    }
}
