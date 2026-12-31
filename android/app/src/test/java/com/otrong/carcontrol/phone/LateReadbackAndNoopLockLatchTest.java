package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Regression suite for FB-261231-JBVU:
 * 1. Late-connection / reconnected-return / approach-fallback unlock proposals awaiting official
 *    widget lock readback survive transient Band.MIDDLE multipath dips instead of cancelling on the
 *    first band transition, while cancelling immediately on Band.FAR reversal and respecting
 *    requestAgeMs timeout.
 * 2. Automatic RSSI-departure LOCK returning "satisfied" ("卡片当前已锁") during an approach where
 *    no unlock, official wake, or car-audio cabin visit occurred records inferredLocked without
 *    falsely latching unlockConsumedForVisit or pocketSuppressed.
 */
public class LateReadbackAndNoopLockLatchTest {
    private static final String BOUND = "AA:BB:CC:DD:EE:01";
    private static final GalaxyUnlockProfiles.Choice UNLOCK_PLAN = new GalaxyUnlockProfiles.Choice(
            "默认解锁", -75, Collections.<GalaxyUnlockProfiles.Period>emptyList(), true, "", true, false);
    private static final GalaxyUnlockProfiles.Choice LOCK_PLAN = new GalaxyUnlockProfiles.Choice(
            "默认闭锁", -85, Collections.<GalaxyUnlockProfiles.Period>emptyList(), true);

    private static final BooleanSupplier PEER_VERIFIED = new BooleanSupplier() {
        @Override
        public boolean getAsBoolean() {
            return true;
        }
    };

    private static final Supplier<GalaxyUnlockProfiles.Choice> CHOOSE_UNLOCK =
            new Supplier<GalaxyUnlockProfiles.Choice>() {
                @Override
                public GalaxyUnlockProfiles.Choice get() {
                    return UNLOCK_PLAN;
                }
            };

    @Test
    public void lateConnectionReadbackSurvivesTransientMiddleDipAndCancelsOnFarReversal() {
        CarProximityEngine engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        CarProximityEngine radio = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        engine.syncSettings(1L, 0L);
        engine.syncUnlockSelection(1L);
        radio.syncSettings(1L, 0L);
        radio.syncUnlockSelection(1L);

        for (long at = 500L; at <= 9_000L; at += 500L) {
            recordBroadcast(engine, radio, -96, at);
        }
        engine.observeBoundLink(GalaxyKeyAcl.GattState.PRESENT, 10_000L);
        for (long at = 10_000L; at <= 11_500L; at += 500L) {
            recordConnected(engine, false, -68, at);
        }

        GalaxyProximityPolicy.Proposal original = engine.nextProposal(11_500L);
        assertNotNull(original);
        assertEquals(GalaxyProximityPolicy.ProposalSource.LATE_CONNECTION, original.source());
        assertEquals("", engine.observeProposal(original, 11_500L));
        engine.setWaitingReason("等待官方卡片同步有效车况");
        engine.markWaitingForLockReadback();

        // Pocket multipath dip into Band.MIDDLE (-80 dBm > -85 dBm farThreshold): must hold readback wait.
        recordConnected(engine, false, -80, 12_000L);
        recordConnected(engine, false, -80, 12_500L);
        assertNull("Must not authorize unlock dispatch while RSSI is in Band.MIDDLE",
                engine.nextProposal(12_500L));
        assertEquals("", engine.observeProposal(null, 12_500L));
        assertEquals("信号波动，正在重新确认靠近", engine.waitingReason());
        assertEquals("", engine.unlockEndReason());

        // Re-entering Band.NEAR (-66 dBm for minSamples + nearDwellMs) restores the exact proposal.
        recordConnected(engine, false, -66, 13_000L);
        recordConnected(engine, false, -66, 13_500L);
        recordConnected(engine, false, -66, 14_000L);
        recordConnected(engine, false, -66, 14_500L);
        GalaxyProximityPolicy.Proposal restored = engine.nextProposal(14_500L);
        assertSame(original, restored);
        assertEquals("", engine.observeProposal(restored, 14_500L));
        assertTrue(engine.isProposalValid(ControlDirection.UNLOCK, 1L, 14_500L, restored, LocalDateTime.now()));

        // Reversal into Band.FAR (<= -85 dBm) while waiting for lock readback must cancel immediately.
        engine.setWaitingReason("等待官方卡片同步有效车况");
        engine.markWaitingForLockReadback();
        recordConnected(engine, false, -89, 15_000L);
        assertNull(engine.nextProposal(15_000L));
        String cancelled = engine.observeProposal(null, 15_000L);
        assertTrue("Expected far-reversal cancellation reason, got: " + cancelled,
                cancelled.contains("此前在等待官方锁态"));
    }

    @Test
    public void reconnectedReturnAndApproachFallbackReadbackSurviveTransientMiddleDip() {
        // 1. APPROACH_FALLBACK waiting for lock readback survives a brief Band.MIDDLE dip
        CarProximityEngine fallbackEngine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        fallbackEngine.syncSettings(1L, 0L);
        fallbackEngine.syncUnlockSelection(1L);
        fallbackEngine.observeBoundLink(GalaxyKeyAcl.GattState.PRESENT, 1_000L);
        int[] fallbackRssi = new int[]{-92, -92, -92, -79, -68, -68, -68, -68, -68};
        long t = 1_000L;
        for (int i = 0; i < fallbackRssi.length; i++) {
            CarTransport.Sample s = new CarTransport.Sample(BOUND, fallbackRssi[i], t, t, "connection");
            assertTrue(fallbackEngine.recordSample(s, true, true, true, CHOOSE_UNLOCK));
            t += 500L;
        }
        long proposedAt = t - 500L;
        GalaxyProximityPolicy.Proposal fallbackProposal = fallbackEngine.nextProposal(proposedAt);
        assertNotNull(fallbackProposal);
        assertTrue(fallbackProposal.approachFallback());
        fallbackEngine.observeProposal(fallbackProposal, proposedAt);
        fallbackEngine.setWaitingReason("等待官方卡片同步有效车况");
        fallbackEngine.markWaitingForLockReadback();

        CarTransport.Sample dip = new CarTransport.Sample(BOUND, -80, proposedAt + 500L, proposedAt + 500L, "connection");
        assertTrue(fallbackEngine.recordSample(dip, true, true, true, CHOOSE_UNLOCK));
        CarTransport.Sample dip2 = new CarTransport.Sample(BOUND, -80, proposedAt + 1_000L, proposedAt + 1_000L, "connection");
        assertTrue(fallbackEngine.recordSample(dip2, true, true, true, CHOOSE_UNLOCK));
        assertNull(fallbackEngine.nextProposal(proposedAt + 1_000L));
        assertEquals("", fallbackEngine.observeProposal(null, proposedAt + 1_000L));

        for (long recoverAt = proposedAt + 1_500L; recoverAt <= proposedAt + 3_000L; recoverAt += 500L) {
            CarTransport.Sample near = new CarTransport.Sample(BOUND, -67, recoverAt, recoverAt, "connection");
            assertTrue(fallbackEngine.recordSample(near, true, true, true, CHOOSE_UNLOCK));
        }
        assertSame(fallbackProposal, fallbackEngine.nextProposal(proposedAt + 3_000L));

        // 2. RECONNECTED_RETURN waiting for lock readback survives a brief Band.MIDDLE dip
        CarProximityEngine reconnectEngine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        reconnectEngine.syncSettings(1L, 1_000L);
        reconnectEngine.syncUnlockSelection(7L);
        reconnectEngine.setAclConnected(true, 1_000L);
        for (long at = 1_500L; at <= 12_000L; at += 500L) {
            recordConnected(reconnectEngine, true, -92, at);
        }
        assertEquals(GalaxyProximityPolicy.Visit.AWAY,
                reconnectEngine.activePolicy(ControlDirection.UNLOCK).visit());
        reconnectEngine.setAclConnected(false, 12_500L);
        reconnectEngine.resetRangingAfterDisconnect(12_500L);

        reconnectEngine.setAclConnected(true, 60_000L);
        reconnectEngine.resetDistanceEvidence();
        for (long at = 60_500L; at <= 62_000L; at += 500L) {
            recordConnected(reconnectEngine, true, -66, at);
        }
        GalaxyProximityPolicy.Proposal reconnected = reconnectEngine.nextProposal(62_000L);
        assertNotNull(reconnected);
        assertTrue(reconnected.reconnectedReturn());
        reconnectEngine.observeProposal(reconnected, 62_000L);
        reconnectEngine.setWaitingReason("已确认靠近，等待官方锁态");
        reconnectEngine.markWaitingForLockReadback();

        recordConnected(reconnectEngine, true, -80, 62_500L);
        recordConnected(reconnectEngine, true, -80, 63_000L);
        assertNull(reconnectEngine.nextProposal(63_000L));
        assertEquals("", reconnectEngine.observeProposal(null, 63_000L));

        for (long at = 63_500L; at <= 65_000L; at += 500L) {
            recordConnected(reconnectEngine, true, -66, at);
        }
        assertSame(reconnected, reconnectEngine.nextProposal(65_000L));
        assertTrue(reconnectEngine.isProposalValid(
                ControlDirection.UNLOCK, 1L, 65_000L, reconnected, LocalDateTime.now()));
    }

    @Test
    public void jbvuDeepPocketDipToAlreadyLockedCardKeepsApproachArmedAndUnlocksAtDoor() {
        // Replay both direct jump (-89 -> -73 -> -63) and progressive rise (-89 -> -80 -> -73 -> -63)
        boolean[] modes = new boolean[]{false, true};
        for (int m = 0; m < modes.length; m++) {
            boolean includeMiddleStep = modes[m];
            CarProximityEngine engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
            CarProximityEngine radio = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
            engine.syncSettings(1L, 0L);
            engine.syncUnlockSelection(1L);
            engine.selectLockProfile(LOCK_PLAN);
            engine.selectPocketPlan(UNLOCK_PLAN);
            radio.syncSettings(1L, 0L);
            radio.syncUnlockSelection(1L);

            // Confirmed far away before walking toward the car (20:48:25)
            for (long at = 500L; at <= 9_000L; at += 500L) {
                recordBroadcast(engine, radio, -95, at);
            }

            // 20:49:32-34: GATT connects, initial near spike proposes LATE_CONNECTION, waits for Shizuku widget readback
            engine.observeBoundLink(GalaxyKeyAcl.GattState.PRESENT, 20_000L);
            for (long at = 20_000L; at <= 21_500L; at += 500L) {
                recordConnected(engine, true, -72, at);
            }
            GalaxyProximityPolicy.Proposal initialUnlock = engine.nextProposal(21_500L);
            assertNotNull(initialUnlock);
            assertTrue(initialUnlock.lateConnection());
            engine.observeProposal(initialUnlock, 21_500L);
            engine.setWaitingReason("等待官方卡片同步有效车况");
            engine.markWaitingForLockReadback();

            // 20:49:35-39: Deep body/pocket shielding drops RSSI to -89 dBm for >= 6s (LOCK:NEAR -> LOCK:LEFT)
            GalaxyProximityPolicy.Proposal satisfiedLock = null;
            for (long at = 22_000L; at <= 28_500L; at += 500L) {
                recordConnected(engine, true, -89, at);
                GalaxyProximityPolicy.Proposal p = engine.nextProposal(at);
                if (p != null && p.direction() == ControlDirection.LOCK) {
                    satisfiedLock = p;
                    break;
                }
            }
            assertNotNull("Expected LOCK proposal after 6s pocket dip to -89 dBm", satisfiedLock);

            // Official widget finished refreshing and reported "satisfied" ("卡片当前已锁") — zero unlock happened!
            long lockHandledAt = satisfiedLock.at();
            engine.consumeProposal(satisfiedLock);
            boolean latched = engine.recordAutoLockOutcome(false, false, lockHandledAt);
            assertFalse("No-op satisfied lock without prior unlock must not latch visit", latched);
            assertTrue(engine.isInferredLocked());
            assertFalse(engine.unlockConsumedForVisit());
            assertFalse(engine.isPocketSuppressed());
            assertTrue(hasTransitionTo(engine.recentTransitions(), "ALREADY_LOCKED"));

            // 20:49:45: Owner steps up to car door (-73 -> -65 -> -63 dBm) -> MUST still propose UNLOCK!
            long cursor = lockHandledAt + 1_000L;
            if (includeMiddleStep) {
                recordConnected(engine, true, -80, cursor);
                cursor += 500L;
            }
            int[] doorRssi = new int[]{-73, -65, -63, -63, -63, -63};
            GalaxyProximityPolicy.Proposal doorUnlock = null;
            for (int i = 0; i < doorRssi.length; i++) {
                recordConnected(engine, true, doorRssi[i], cursor);
                GalaxyProximityPolicy.Proposal p = engine.nextProposal(cursor);
                if (p != null && p.direction() == ControlDirection.UNLOCK) {
                    doorUnlock = p;
                }
                cursor += 500L;
            }
            assertNotNull("Owner arriving at car door must receive UNLOCK proposal (middleStep="
                    + includeMiddleStep + ")", doorUnlock);
            assertEquals(ControlDirection.UNLOCK, doorUnlock.direction());

            // Once UNLOCK actually dispatches, subsequent satisfied LOCK (e.g. after 45s relock + walk-away)
            // MUST latch the visit and prevent any ping-pong quick-return double unlock.
            engine.consumeProposal(doorUnlock);
            engine.markUnlocked();
            engine.onUnlockCompleted();
            assertTrue(engine.hasUnlockActivityThisVisit());

            GalaxyProximityPolicy.Proposal realVisitLock = null;
            for (long at = cursor + 1_000L; at <= cursor + 9_000L; at += 500L) {
                recordConnected(engine, true, -91, at);
                GalaxyProximityPolicy.Proposal p = engine.nextProposal(at);
                if (p != null && p.direction() == ControlDirection.LOCK) {
                    realVisitLock = p;
                    cursor = at;
                    break;
                }
            }
            assertNotNull(realVisitLock);
            engine.consumeProposal(realVisitLock);
            assertTrue("Satisfied lock after a real unlock visit must latch visit",
                    engine.recordAutoLockOutcome(false, false, cursor));
            assertTrue(engine.unlockConsumedForVisit());
            assertTrue(engine.isPocketSuppressed());

            // Quick turn-around without full far rearm/25s absence must NOT double-unlock
            int[] quickBack = new int[]{-91, -80, -65, -63, -63, -63};
            for (int i = 0; i < quickBack.length; i++) {
                cursor += 500L;
                recordConnected(engine, true, quickBack[i], cursor);
                assertNull("Must never double-unlock on quick return after a completed visit",
                        engine.nextProposal(cursor));
            }
        }
    }

    @Test
    public void deliveredLockOrCarAudioDepartureAlwaysLatchesAndAllThreeServicesShareHelper() throws IOException {
        CarProximityEngine deliveredEngine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        deliveredEngine.syncSettings(1L, 0L);
        assertTrue(deliveredEngine.recordAutoLockOutcome(true, false, 5_000L));
        assertTrue(deliveredEngine.isInferredLocked());
        assertTrue(deliveredEngine.unlockConsumedForVisit());
        assertTrue(deliveredEngine.isPocketSuppressed());

        CarProximityEngine cabinDepartureEngine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        cabinDepartureEngine.syncSettings(1L, 0L);
        assertTrue(cabinDepartureEngine.recordAutoLockOutcome(false, true, 5_000L));
        assertTrue(cabinDepartureEngine.isInferredLocked());
        assertTrue(cabinDepartureEngine.unlockConsumedForVisit());
        assertTrue(cabinDepartureEngine.isPocketSuppressed());

        File mainDir = resolvePhoneMainDir();
        String galaxySrc = readUtf8Java8(new File(mainDir, "GalaxyProximityService.java"));
        String genericSrc = readUtf8Java8(new File(mainDir, "GenericKeyService.java"));
        String lynkSrc = readUtf8Java8(new File(mainDir, "LynkKeyService.java"));

        assertTrue(galaxySrc.contains("engine.recordAutoLockOutcome(delivered, hadCarAudioDeparture,"));
        assertTrue(genericSrc.contains("engine.recordAutoLockOutcome(delivered, hadCarAudioDeparture,"));
        assertTrue(lynkSrc.contains("engine.recordAutoLockOutcome(delivered, hadCarAudioDeparture,"));
    }

    private static void recordBroadcast(CarProximityEngine engine, CarProximityEngine radio, int rssi, long at) {
        CarTransport.Sample sample = new CarTransport.Sample(BOUND, rssi, at, at, "broadcast");
        assertTrue(radio.recordSample(sample, false, true, CHOOSE_UNLOCK));
        engine.recordLateConnectionBroadcast(radio, sample, UNLOCK_PLAN);
    }

    private static void recordConnected(CarProximityEngine engine, boolean lockEnabled, int rssi, long at) {
        CarTransport.Sample sample = new CarTransport.Sample(BOUND, rssi, at, at, "connection");
        assertTrue(engine.recordSample(sample, lockEnabled, true, true, CHOOSE_UNLOCK));
        engine.offerLateConnectionUnlock(sample, UNLOCK_PLAN, PEER_VERIFIED);
    }

    private static boolean hasTransitionTo(List<CarProximityEngine.TransitionEntry> entries, String toState) {
        for (int i = 0; i < entries.size(); i++) {
            if (toState.equals(entries.get(i).toState())) {
                return true;
            }
        }
        return false;
    }

    private static File resolvePhoneMainDir() {
        File cursor = new File("").getAbsoluteFile();
        while (cursor != null) {
            File candidate = new File(cursor, "android/app/src/main/java/com/otrong/carcontrol/phone");
            if (candidate.isDirectory()) return candidate;
            File direct = new File(cursor, "src/main/java/com/otrong/carcontrol/phone");
            if (direct.isDirectory()) return direct;
            cursor = cursor.getParentFile();
        }
        throw new IllegalStateException("Cannot locate phone main source directory");
    }

    private static String readUtf8Java8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        FileInputStream in = new FileInputStream(file);
        try {
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
