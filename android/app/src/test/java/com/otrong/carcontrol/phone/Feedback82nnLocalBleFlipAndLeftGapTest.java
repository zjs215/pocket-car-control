package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Strict Java 8 regression suite for FB-270102-82NN (Deepal 1.10.8 local BLE lock flip + departure readback gap,
 * pure JUnit4, zero Java 9+ APIs):
 * 1. Local BLE lock/unlock flips the widget lock icon in real time without advancing the official
 *    cloud timestamp; even when the unchanged cloud timestamp is >90s old, host-observed live lock
 *    flips remain confirmed for 45s from receipt while cold-start replays, idle redraws, and
 *    delayed old cloud timestamp jumps remain strictly unconfirmed.
 * 2. A departure LOCK proposal in Visit.LEFT waiting on official widget lock readback survives a
 *    brief BLE sample gap (sampleAgeMs < gap <= gapRetainMs) and sparse far-field packets instead
 *    of resetting to Visit.WAITING and aborting with "本轮距离条件未能再次确认，此前在等待官方锁态".
 * 3. Deepal v4 lock polarity remains strictly unchanged (locked=icon_widget_car_lock,
 *    unlocked=icon_widget_car_lock_open).
 */
public final class Feedback82nnLocalBleFlipAndLeftGapTest {
    private static final String BOUND = "AA:BB:CC:DD:EE:82";
    private static final GalaxyUnlockProfiles.Choice UNLOCK_PLAN = new GalaxyUnlockProfiles.Choice(
            "默认解锁", -60, Collections.<GalaxyUnlockProfiles.Period>emptyList(), true, "", false, false);
    private static final GalaxyUnlockProfiles.Choice LOCK_PLAN = new GalaxyUnlockProfiles.Choice(
            "默认闭锁", -72, Collections.<GalaxyUnlockProfiles.Period>emptyList(), true);

    private static final Supplier<GalaxyUnlockProfiles.Choice> CHOOSE_UNLOCK =
            new Supplier<GalaxyUnlockProfiles.Choice>() {
                @Override
                public GalaxyUnlockProfiles.Choice get() {
                    return UNLOCK_PLAN;
                }
            };

    @Test
    public void localBleLockFlipOnUnchangedStaleCloudTimestampConfirmsLiveFreshnessSafely() {
        long parkedCloudTime = 1_767_316_200_000L; // 09:10:00
        long lockFlipAt86s = parkedCloudTime + 86_000L; // 09:11:26 (<= 90s)
        long unlockFlipAt130s = parkedCloudTime + 130_000L; // 09:12:10 (> 90s, unchanged cloud time)
        long parkedHoursLater = parkedCloudTime + 3 * 3600_000L;

        assertTrue(GalaxyWidgets.confirmedLivePush(parkedCloudTime, parkedCloudTime, lockFlipAt86s, true));
        assertTrue(GalaxyWidgets.confirmedLivePush(parkedCloudTime, parkedCloudTime, unlockFlipAt130s, true));
        assertTrue(GalaxyWidgets.confirmedLiveLockEvent(
                parkedCloudTime, parkedCloudTime, unlockFlipAt130s, true, false));
        assertTrue(GalaxyWidgets.confirmedLivePush(parkedCloudTime, parkedCloudTime, parkedHoursLater, true));

        // 16s after the 09:12:10 unlock flip (09:12:26 departure), lock state remains fresh (<= 45s).
        long departureWall = unlockFlipAt130s + 16_000L;
        long observed = GalaxyWidgets.lockObservedAt(
                parkedCloudTime, unlockFlipAt130s, 130_000L, departureWall, 146_000L);
        assertEquals(unlockFlipAt130s, observed);

        // After 45s without a new confirmation, freshness expires back to 0.
        assertEquals(0L, GalaxyWidgets.lockObservedAt(
                parkedCloudTime, unlockFlipAt130s, 130_000L, unlockFlipAt130s + 45_001L, 175_001L));

        // Safety boundaries: idle redraw without flip, cold start (previous=0), or delayed cloud timestamp jump (>90s)
        assertFalse(GalaxyWidgets.confirmedLivePush(parkedCloudTime, parkedCloudTime, unlockFlipAt130s, false));
        assertFalse(GalaxyWidgets.confirmedLiveLockEvent(
                parkedCloudTime, parkedCloudTime, unlockFlipAt130s, false, false));
        assertFalse(GalaxyWidgets.confirmedLivePush(0L, parkedCloudTime, unlockFlipAt130s, true));
        long delayedCloudReported = parkedCloudTime + 60_000L; // 09:11:00 cloud timestamp delivered 3 min late
        assertFalse(GalaxyWidgets.confirmedLivePush(
                parkedCloudTime, delayedCloudReported, delayedCloudReported + 180_000L, true));
    }

    @Test
    public void awaitingLockDepartureProposalSurvivesBriefSampleGapAndSparseFarPackets() {
        GalaxyProximityPolicy policy = new GalaxyProximityPolicy(GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        samples(policy, -70, 0L, 500L, 1_000L, 2_000L);
        assertEquals(GalaxyProximityPolicy.Visit.NEAR, policy.visit());

        samples(policy, -90, 5_600L, 6_200L, 6_800L, 7_600L, 8_500L);
        GalaxyProximityPolicy.Proposal lockProposal = policy.pending(8_500L);
        assertNotNull(lockProposal);
        assertEquals(ControlDirection.LOCK, lockProposal.direction());
        assertEquals(GalaxyProximityPolicy.Visit.LEFT, policy.visit());
        policy.waitForLock(lockProposal);

        samples(policy, -86, 9_500L);
        // 5.2s BLE sample gap (> 5s sampleAgeMs, <= 20s gapRetainMs): must retain Visit.LEFT & awaitingLock.
        assertTrue(policy.waitingForFreshRange(lockProposal, 14_600L));
        assertNull(policy.pending(14_600L));

        samples(policy, -86, 14_700L);
        assertEquals(GalaxyProximityPolicy.Visit.LEFT, policy.visit());
        assertEquals(1L, policy.retainedGaps());
        assertTrue(policy.recheckingRange(lockProposal));
        assertTrue(policy.waitingForFreshRange(lockProposal, 14_700L));
        assertNull(policy.pending(14_700L));

        // Sparse far-field packets every ~3.8s (each within 5s sampleAgeMs, total > 4.5s leaveGuardMs)
        samples(policy, -88, 18_500L);
        assertNull(policy.pending(20_000L));
        assertTrue(policy.waitingForFreshRange(lockProposal, 20_000L));

        samples(policy, -90, 22_000L);
        assertFalse(policy.recheckingRange(lockProposal));
        assertSame(lockProposal, policy.pending(22_000L));
    }

    @Test
    public void awaitingLockStillCancelsOnNearReversalMiddleTimeoutOrExcessiveSilence() {
        // 1. Immediate cancellation on return to Band.NEAR
        GalaxyProximityPolicy nearReverse = new GalaxyProximityPolicy(GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        samples(nearReverse, -70, 0L, 500L, 1_000L, 2_000L);
        samples(nearReverse, -90, 5_600L, 6_200L, 6_800L, 7_600L, 8_500L);
        GalaxyProximityPolicy.Proposal p1 = nearReverse.pending(8_500L);
        assertNotNull(p1);
        nearReverse.waitForLock(p1);
        samples(nearReverse, -86, 14_500L); // 6s gap retained
        assertTrue(nearReverse.recheckingRange(p1));
        samples(nearReverse, -68, 15_000L); // walked back to car (>= -75 dBm nearDbm)
        assertFalse(nearReverse.recheckingRange(p1));
        assertFalse(nearReverse.waitingForFreshRange(p1, 15_000L));
        assertNull(nearReverse.pending(15_000L));

        // 2. Band.MIDDLE hover still expires strictly after leaveGuardMs (4_500ms)
        GalaxyProximityPolicy middleTimeout = new GalaxyProximityPolicy(GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        samples(middleTimeout, -70, 0L, 500L, 1_000L, 2_000L);
        samples(middleTimeout, -90, 5_600L, 6_200L, 6_800L, 7_600L, 8_500L);
        GalaxyProximityPolicy.Proposal p2 = middleTimeout.pending(8_500L);
        assertNotNull(p2);
        middleTimeout.waitForLock(p2);
        samples(middleTimeout, -80, 9_500L, 11_500L, 13_500L, 14_200L); // 14_200 - 9_500 = 4_700 > 4_500ms
        assertFalse(middleTimeout.waitingForFreshRange(p2, 14_200L));
        assertNull(middleTimeout.pending(14_200L));

        // 3. Gap exceeding gapRetainMs (> 20_000ms) resets evidence cleanly
        GalaxyProximityPolicy longSilence = new GalaxyProximityPolicy(GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        samples(longSilence, -70, 0L, 500L, 1_000L, 2_000L);
        samples(longSilence, -90, 5_600L, 6_200L, 6_800L, 7_600L, 8_500L);
        GalaxyProximityPolicy.Proposal p3 = longSilence.pending(8_500L);
        assertNotNull(p3);
        longSilence.waitForLock(p3);
        samples(longSilence, -90, 29_000L); // 20_500ms gap > 20_000ms
        assertEquals(GalaxyProximityPolicy.Visit.WAITING, longSilence.visit());
        assertFalse(longSilence.waitingForFreshRange(p3, 29_000L));
    }

    @Test
    public void engineReplaysFb82nnDepartureTimelineWithoutFalseCancellation() {
        CarProximityEngine engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        engine.syncSettings(1L, 0L);
        engine.syncUnlockSelection(1L);
        engine.selectLockProfile(LOCK_PLAN);

        // Near car (-58 to -60 dBm), unlocked in this visit
        recordSample(engine, -58, 1_000L);
        recordSample(engine, -59, 1_500L);
        recordSample(engine, -60, 2_000L);
        engine.markUnlocked();

        // Walking away: -80 -> -82 -> -84 dBm (LOCK_PLAN = -72 dBm)
        recordSample(engine, -80, 6_000L);
        recordSample(engine, -82, 7_500L);
        recordSample(engine, -84, 9_000L);

        GalaxyProximityPolicy.Proposal departureLock = engine.nextProposal(9_000L);
        assertNotNull(departureLock);
        assertEquals(ControlDirection.LOCK, departureLock.direction());
        assertEquals("", engine.observeProposal(departureLock, 9_000L));
        engine.setWaitingReason("正在刷新深蓝汽车车况核对锁态");
        engine.markWaitingForLockReadback();

        // 09:12:27 sample (-84 dBm), followed by 5.2s gap to 09:12:32.2 (-85 dBm)
        recordSample(engine, -84, 10_000L);
        assertEquals("", engine.observeProposal(engine.nextProposal(15_100L), 15_100L));
        assertEquals("信号波动，正在重新确认远离", engine.waitingReason());

        recordSample(engine, -85, 15_200L);
        assertNull(engine.nextProposal(15_200L));
        assertEquals("", engine.observeProposal(null, 15_200L));

        // 09:12:36 (-88 dBm) and 09:12:39.5 (-90 dBm) re-confirm far dwell and restore proposal
        recordSample(engine, -88, 19_000L);
        assertEquals("", engine.observeProposal(engine.nextProposal(19_000L), 19_000L));
        recordSample(engine, -90, 22_500L);

        GalaxyProximityPolicy.Proposal restored = engine.nextProposal(22_500L);
        assertSame(departureLock, restored);
        assertEquals("", engine.observeProposal(restored, 22_500L));
        assertTrue(engine.isProposalValid(ControlDirection.LOCK, 1L, 22_500L, restored, LocalDateTime.now()));
    }

    @Test
    public void sourceGuardsPreserveStopListeningResetDeferredElapsedAndDeepalV4Polarity() throws IOException {
        String widgetsSrc = readRepoFile(new String[]{
                "src/main/java/com/otrong/carcontrol/phone/GalaxyWidgets.java",
                "android/app/src/main/java/com/otrong/carcontrol/phone/GalaxyWidgets.java"
        });
        assertTrue("stopListening must clear lockReadingSignature so cached replays cannot fake live flips",
                widgetsSrc.contains("card.lockReadingSignature = \"\";\n            }\n            host.stopListening();"));
        assertTrue("Deferred dirty readings must preserve arrival elapsedRealtime",
                widgetsSrc.contains("dirtyReceivedElapsed"));

        String deepalPack = readRepoFile(new String[]{
                "../../brand-packs/deepal.json",
                "brand-packs/deepal.json"
        });
        assertTrue("deepal-v4 locked icon polarity must remain untouched",
                deepalPack.contains("\"locked\": [\n        \"icon_widget_car_lock\""));
        assertTrue("deepal-v4 unlocked icon polarity must remain untouched",
                deepalPack.contains("\"unlocked\": [\n        \"icon_widget_car_lock_open\""));
    }

    private static void recordSample(CarProximityEngine engine, int rssi, long at) {
        CarTransport.Sample sample = new CarTransport.Sample(BOUND, rssi, at, at, "ble_scan");
        assertTrue(engine.recordSample(sample, true, true, false, CHOOSE_UNLOCK));
    }

    private static void samples(GalaxyProximityPolicy policy, int rssi, long... times) {
        for (int i = 0; i < times.length; i++) {
            long at = times[i];
            policy.receive(rssi, at, at);
        }
    }

    private static String readRepoFile(String[] candidatePaths) throws IOException {
        File target = null;
        for (int i = 0; i < candidatePaths.length; i++) {
            File f = new File(candidatePaths[i]);
            if (f.isFile()) {
                target = f;
                break;
            }
        }
        assertNotNull("Missing repository file: " + candidatePaths[0], target);
        FileInputStream in = new FileInputStream(target);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } finally {
            in.close();
        }
    }
}
