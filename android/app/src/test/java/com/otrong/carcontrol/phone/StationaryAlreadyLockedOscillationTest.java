package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Regression tests for FB-270101-WJMQ (Geely Galaxy 2.1.0 · Companion 1.1.11):
 * Stationary BLE RSSI oscillation across a narrow lock boundary (-64 ~ -71 dBm around -70 dBm)
 * after confirming ALREADY_LOCKED ("卡片当前已锁") must not repeatedly refresh the official widget
 * or spam duplicate "离开自动上锁 — 卡片当前已锁" / "离开自动上锁未发出 — ...此前在等待官方锁态" logs,
 * while immediately re-arming departure auto-lock on any genuine unlock, cabin visit, manual action,
 * live UNLOCKED observation, link absence, or sustained close-in car-side contact.
 */
public class StationaryAlreadyLockedOscillationTest {
    private static final String BOUND = "AA:BB:CC:DD:EE:77";
    private static final GalaxyUnlockProfiles.Choice WJMQ_LOCK_PLAN = new GalaxyUnlockProfiles.Choice(
            "默认闭锁", -70, Collections.<GalaxyUnlockProfiles.Period>emptyList(), true);
    private static final GalaxyUnlockProfiles.Choice WJMQ_UNLOCK_PLAN = new GalaxyUnlockProfiles.Choice(
            "默认解锁", -65, Collections.<GalaxyUnlockProfiles.Period>emptyList(), true, "", true, false);

    private static final Supplier<GalaxyUnlockProfiles.Choice> NO_UNLOCK_PLAN =
            new Supplier<GalaxyUnlockProfiles.Choice>() {
                @Override
                public GalaxyUnlockProfiles.Choice get() {
                    return null;
                }
            };

    private static final Supplier<GalaxyUnlockProfiles.Choice> CHOOSE_WJMQ_UNLOCK =
            new Supplier<GalaxyUnlockProfiles.Choice>() {
                @Override
                public GalaxyUnlockProfiles.Choice get() {
                    return WJMQ_UNLOCK_PLAN;
                }
            };

    @Test
    public void wjmqStationaryBoundaryOscillationSettlesOnceWithoutRepeatLockProposalsOrLogSpam() {
        CarProximityEngine engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        engine.syncSettings(1L, 0L);
        engine.syncUnlockSelection(1L);
        engine.selectLockProfile(WJMQ_LOCK_PLAN);
        engine.observeBoundLink(GalaxyKeyAcl.GattState.PRESENT, 1_000L);

        // Cycle 1: GATT RSSI crests at -64/-65 dBm (LOCK:NEAR) then dips to -71 dBm (LOCK:LEFT)
        long cursor = 1_000L;
        int[] firstNear = new int[]{-65, -64, -65, -64, -65};
        for (int i = 0; i < firstNear.length; i++) {
            assertTrue(engine.recordSample(
                    new CarTransport.Sample(BOUND, firstNear[i], cursor, cursor, "connection"),
                    true, false, false, NO_UNLOCK_PLAN));
            assertNull(engine.nextProposal(cursor));
            cursor += 500L;
        }
        assertEquals(GalaxyProximityPolicy.Visit.NEAR,
                engine.activePolicy(ControlDirection.LOCK).visit());

        // Wait past leaveGuardMs (6s) and dip to -71 dBm for farDwellMs (2.5s) -> 1st Proposal(LOCK)
        cursor = 8_000L;
        GalaxyProximityPolicy.Proposal firstLock = null;
        for (int step = 0; step < 8; step++) {
            assertTrue(engine.recordSample(
                    new CarTransport.Sample(BOUND, -71, cursor, cursor, "connection"),
                    true, false, false, NO_UNLOCK_PLAN));
            GalaxyProximityPolicy.Proposal p = engine.nextProposal(cursor);
            if (p != null) {
                firstLock = p;
                break;
            }
            cursor += 500L;
        }
        assertNotNull("Initial departure dip must emit 1st LOCK verification proposal", firstLock);
        assertEquals(ControlDirection.LOCK, firstLock.direction());
        assertEquals("", engine.observeProposal(firstLock, cursor));
        engine.consumeProposal(firstLock);
        assertFalse(engine.recordAutoLockOutcome(false, false, cursor));
        assertFalse("First ALREADY_LOCKED confirmation must log once to runtime log",
                engine.consumeDuplicateSatisfiedLockLog());
        assertTrue(engine.isInferredLocked());
        assertTrue(engine.isStationaryLockSuppressed());

        // Cycles 2..12: 20 minutes of continuous -71 <-> -64 dBm stationary multipath oscillation
        for (int cycle = 0; cycle < 11; cycle++) {
            // 9s at -71 dBm (LOCK:LEFT -> LOCK:AWAY)
            for (int j = 0; j < 9; j++) {
                cursor += 1_000L;
                assertTrue(engine.recordSample(
                        new CarTransport.Sample(BOUND, -71, cursor, cursor, "connection"),
                        true, false, false, NO_UNLOCK_PLAN));
                assertNull("Stationary far dwell must not propose redundant LOCK (cycle=" + cycle + ")",
                        engine.nextProposal(cursor));
                assertEquals("", engine.observeProposal(null, cursor));
            }
            // Multipath crest to -65 / -64 dBm (LOCK:AWAY -> LOCK:NEAR, < -57 dBm close-contact threshold)
            int[] crest = new int[]{-66, -65, -64, -65, -64, -65};
            for (int j = 0; j < crest.length; j++) {
                cursor += 500L;
                assertTrue(engine.recordSample(
                        new CarTransport.Sample(BOUND, crest[j], cursor, cursor, "connection"),
                        true, false, false, NO_UNLOCK_PLAN));
                assertNull(engine.nextProposal(cursor));
                assertEquals("", engine.observeProposal(null, cursor));
            }
            // Advance 95s of gentle middle/near jitter (-66 ~ -68 dBm) so widget cache (>90s) would expire
            for (int j = 0; j < 48; j++) {
                cursor += 2_000L;
                int jitter = (j % 2 == 0) ? -67 : -68;
                assertTrue(engine.recordSample(
                        new CarTransport.Sample(BOUND, jitter, cursor, cursor, "connection"),
                        true, false, false, NO_UNLOCK_PLAN));
                assertNull(engine.nextProposal(cursor));
                assertEquals("", engine.observeProposal(null, cursor));
            }
            // Multipath trough back to -71 dBm for 4s: MUST NOT emit redundant Proposal(LOCK)
            for (int j = 0; j < 8; j++) {
                cursor += 500L;
                assertTrue(engine.recordSample(
                        new CarTransport.Sample(BOUND, -71, cursor, cursor, "connection"),
                        true, false, false, NO_UNLOCK_PLAN));
                assertNull("Redundant stationary LOCK must stay suppressed on cycle " + cycle,
                        engine.nextProposal(cursor));
                assertEquals("", engine.observeProposal(null, cursor));
            }
        }
        assertTrue(hasTransitionTo(engine.recentTransitions(), "SUPPRESSED_ALREADY_LOCKED"));
    }

    @Test
    public void firstRefreshCompletingAfterMiddleBounceSettlesAlreadyLockedAndStopsLoop() {
        CarProximityEngine engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        engine.syncSettings(1L, 0L);
        engine.selectLockProfile(WJMQ_LOCK_PLAN);
        engine.observeBoundLink(GalaxyKeyAcl.GattState.PRESENT, 1_000L);

        long cursor = 1_000L;
        for (int i = 0; i < 5; i++) {
            engine.recordSample(new CarTransport.Sample(BOUND, -64, cursor, cursor, "connection"),
                    true, false, false, NO_UNLOCK_PLAN);
            cursor += 500L;
        }
        cursor = 8_500L;
        GalaxyProximityPolicy.Proposal lockProposal = null;
        for (int i = 0; i < 7; i++) {
            engine.recordSample(new CarTransport.Sample(BOUND, -71, cursor, cursor, "connection"),
                    true, false, false, NO_UNLOCK_PLAN);
            lockProposal = engine.nextProposal(cursor);
            if (lockProposal != null) break;
            cursor += 500L;
        }
        assertNotNull(lockProposal);
        engine.observeProposal(lockProposal, cursor);
        engine.setWaitingReason("等待官方卡片同步有效车况");
        engine.markWaitingForLockReadback();

        // RSSI bounces back to NEAR (-64 dBm) before async widget refresh callback arrives
        cursor += 500L;
        engine.recordSample(new CarTransport.Sample(BOUND, -64, cursor, cursor, "connection"),
                true, false, false, NO_UNLOCK_PLAN);
        assertNull(engine.nextProposal(cursor));
        String firstCancelled = engine.observeProposal(null, cursor);
        assertTrue(firstCancelled.contains("此前在等待官方锁态"));
        assertFalse(engine.isStationaryLockSuppressed());

        // 1s later the in-flight official widget refresh finishes and confirms LockState.LOCKED
        cursor += 1_000L;
        engine.onConfirmedWidgetAlreadyLocked(cursor);
        assertTrue(engine.isInferredLocked());
        assertTrue(engine.isStationaryLockSuppressed());

        // Next -71 dBm oscillation dip is now cleanly suppressed with zero repeat refresh
        for (int i = 0; i < 20; i++) {
            cursor += 1_000L;
            engine.recordSample(new CarTransport.Sample(BOUND, -71, cursor, cursor, "connection"),
                    true, false, false, NO_UNLOCK_PLAN);
            assertNull(engine.nextProposal(cursor));
        }
    }

    @Test
    public void genuineUnlockObservationCabinAudioAndCloseContactImmediatelyOrSafelyRearmAutoLock() {
        CarProximityEngine engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        KeyLockRefreshCoordinator refresh = new KeyLockRefreshCoordinator();
        engine.syncSettings(1L, 0L);
        engine.syncUnlockSelection(1L);
        engine.selectLockProfile(WJMQ_LOCK_PLAN);
        engine.observeBoundLink(GalaxyKeyAcl.GattState.PRESENT, 1_000L);

        // Settle ALREADY_LOCKED once
        assertFalse(engine.recordAutoLockOutcome(false, false, 10_000L));
        assertTrue(engine.isStationaryLockSuppressed());
        long lockedWallMs = engine.lastConfirmedLockedWallMs();
        assertTrue(lockedWallMs > 0L);

        // 1. Live official widget push showing UNLOCKED after lockedWallMs immediately clears suppression
        ProximityMonitorRuntime.reconcileWidgetLock(
                refresh, engine, KeyLockRefreshCoordinator.LockState.UNLOCKED,
                lockedWallMs + 2_000L, lockedWallMs + 2_000L, false, 0L);
        assertFalse(engine.isInferredLocked());
        assertFalse("Fresh UNLOCKED widget snapshot must re-arm away-lock immediately",
                engine.isStationaryLockSuppressed());

        // Re-settle ALREADY_LOCKED, then verify car-audio disconnect & manual non-lock reset immediately
        engine.recordAutoLockOutcome(false, false, 20_000L);
        assertTrue(engine.isStationaryLockSuppressed());
        engine.onInCabinAudioDisconnected(25_000L);
        assertFalse("Car audio disconnect must re-arm away-lock immediately",
                engine.isStationaryLockSuppressed());

        engine.recordAutoLockOutcome(false, false, 30_000L);
        assertTrue(engine.isStationaryLockSuppressed());
        engine.clearStationaryLockSuppression();
        assertFalse(engine.isStationaryLockSuppressed());

        // 2. Passive close-in car-door contact (>= -57 dBm after 5-min cooldown) re-arms silently;
        //    if readback bounces, it cancels quietly without orange warning spam;
        //    if readback still finds "卡片当前已锁", duplicate log is suppressed;
        //    if car really was unlocked via physical handle (delivered=true), real lock dispatches & logs!
        engine.recordAutoLockOutcome(false, false, 40_000L);
        assertFalse(engine.consumeDuplicateSatisfiedLockLog());
        assertTrue(engine.isStationaryLockSuppressed());

        long cursor = 40_000L + CarProximityEngine.PASSIVE_CLOSE_REVERIFY_COOLDOWN_MS + 5_000L;
        for (int i = 0; i < 6; i++) {
            engine.recordSample(new CarTransport.Sample(BOUND, -54, cursor, cursor, "connection"),
                    true, false, false, NO_UNLOCK_PLAN);
            cursor += 500L;
        }
        assertFalse("Sustained -54 dBm close-in car contact after cooldown must re-arm passive check",
                engine.isStationaryLockSuppressed());
        assertTrue(engine.isPassiveLockReverify());

        // Walk back to -71 dBm -> passive re-verify LOCK proposal appears
        cursor += 6_500L;
        GalaxyProximityPolicy.Proposal passiveProposal = null;
        for (int i = 0; i < 8; i++) {
            engine.recordSample(new CarTransport.Sample(BOUND, -71, cursor, cursor, "connection"),
                    true, false, false, NO_UNLOCK_PLAN);
            passiveProposal = engine.nextProposal(cursor);
            if (passiveProposal != null) break;
            cursor += 500L;
        }
        assertNotNull("Passive close-contact re-arm must allow departure LOCK check", passiveProposal);
        engine.observeProposal(passiveProposal, cursor);
        engine.setWaitingReason("等待官方卡片同步有效车况");
        engine.markWaitingForLockReadback();

        // Bounce back to -64 dBm while waiting -> passive re-verify cancels QUIETLY (no orange warning!)
        cursor += 500L;
        engine.recordSample(new CarTransport.Sample(BOUND, -64, cursor, cursor, "connection"),
                true, false, false, NO_UNLOCK_PLAN);
        assertNull(engine.nextProposal(cursor));
        assertEquals("Passive re-verify bounce must not emit scary orange warning log",
                "", engine.observeProposal(null, cursor));
        assertTrue(engine.isStationaryLockSuppressed());
        assertTrue(hasTransitionTo(engine.recentTransitions(), "PASSIVE_REVERIFY_CANCELLED"));

        // Another 5+ minutes later, owner approaches car door (-53 dBm) and walks away (-75 dBm):
        cursor += CarProximityEngine.PASSIVE_CLOSE_REVERIFY_COOLDOWN_MS + 5_000L;
        for (int i = 0; i < 6; i++) {
            engine.recordSample(new CarTransport.Sample(BOUND, -53, cursor, cursor, "connection"),
                    true, false, false, NO_UNLOCK_PLAN);
            cursor += 500L;
        }
        cursor += 6_500L;
        GalaxyProximityPolicy.Proposal secondPassive = null;
        for (int i = 0; i < 8; i++) {
            engine.recordSample(new CarTransport.Sample(BOUND, -75, cursor, cursor, "connection"),
                    true, false, false, NO_UNLOCK_PLAN);
            secondPassive = engine.nextProposal(cursor);
            if (secondPassive != null) break;
            cursor += 500L;
        }
        assertNotNull(secondPassive);
        engine.consumeProposal(secondPassive);

        // Case A: Card is STILL locked ("satisfied") -> duplicate log flag is true!
        engine.recordAutoLockOutcome(false, false, cursor);
        assertTrue("Repeated satisfied outcome in same locked epoch must be marked duplicate",
                engine.consumeDuplicateSatisfiedLockLog());

        // Case B: If instead delivered == true (car had been opened by physical handle!), log is NOT suppressed!
        engine.recordAutoLockOutcome(true, false, cursor + 1_000L);
        assertFalse("Actual delivered LOCK command must always be logged",
                engine.consumeDuplicateSatisfiedLockLog());

        // 3. 20s complete signal loss clears stationaryLockSuppressed for the next visit
        engine.observeBoundLink(GalaxyKeyAcl.GattState.ABSENT, cursor + 2_000L);
        assertTrue(engine.resetAfterSignalLoss(cursor + 25_000L, new BooleanSupplier() {
            @Override
            public boolean getAsBoolean() {
                return false;
            }
        }));
        assertFalse(engine.isStationaryLockSuppressed());
    }

    @Test
    public void approachUnlockStillWorksNormallyWhileStationaryLockOscillationIsSuppressed() {
        CarProximityEngine engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        engine.syncSettings(1L, 0L);
        engine.syncUnlockSelection(1L);
        engine.selectLockProfile(WJMQ_LOCK_PLAN);
        engine.observeBoundLink(GalaxyKeyAcl.GattState.PRESENT, 1_000L);

        // Settle ALREADY_LOCKED at -71 dBm and hold far to arm unlockPolicy (Visit.AWAY)
        long cursor = 1_000L;
        for (int i = 0; i < 20; i++) {
            engine.recordSample(new CarTransport.Sample(BOUND, -72, cursor, cursor, "connection"),
                    true, true, true, CHOOSE_WJMQ_UNLOCK);
            cursor += 500L;
        }
        engine.recordAutoLockOutcome(false, false, cursor);
        assertTrue(engine.isStationaryLockSuppressed());

        // Owner walks to car door (-60 dBm >= -65 dBm) -> UNLOCK proposes normally!
        GalaxyProximityPolicy.Proposal unlock = null;
        for (int i = 0; i < 6; i++) {
            cursor += 500L;
            engine.recordSample(new CarTransport.Sample(BOUND, -60, cursor, cursor, "connection"),
                    true, true, true, CHOOSE_WJMQ_UNLOCK);
            GalaxyProximityPolicy.Proposal p = engine.nextProposal(cursor);
            if (p != null && p.direction() == ControlDirection.UNLOCK) {
                unlock = p;
                break;
            }
        }
        assertNotNull("Stationary lock suppression must never block a genuine UNLOCK proposal", unlock);
        engine.consumeProposal(unlock);
        engine.markUnlocked();
        assertFalse("Completed UNLOCK must immediately clear stationary lock suppression",
                engine.isStationaryLockSuppressed());

        // Owner later walks away (-75 dBm) -> LOCK proposes normally!
        cursor += 7_000L;
        GalaxyProximityPolicy.Proposal departureLock = null;
        for (int i = 0; i < 8; i++) {
            engine.recordSample(new CarTransport.Sample(BOUND, -75, cursor, cursor, "connection"),
                    true, true, true, CHOOSE_WJMQ_UNLOCK);
            GalaxyProximityPolicy.Proposal p = engine.nextProposal(cursor);
            if (p != null && p.direction() == ControlDirection.LOCK) {
                departureLock = p;
                break;
            }
            cursor += 500L;
        }
        assertNotNull("Departure after completed UNLOCK must emit LOCK proposal", departureLock);
    }

    @Test
    public void allThreeServicesWirePostRefreshSettlementAndDuplicateSatisfiedDeduplication() throws IOException {
        File mainDir = resolvePhoneMainDir();
        String galaxySrc = readUtf8Java8(new File(mainDir, "GalaxyProximityService.java"));
        String genericSrc = readUtf8Java8(new File(mainDir, "GenericKeyService.java"));
        String lynkSrc = readUtf8Java8(new File(mainDir, "LynkKeyService.java"));

        assertTrue(galaxySrc.contains("engine.onConfirmedWidgetAlreadyLocked("));
        assertTrue(genericSrc.contains("engine.onConfirmedWidgetAlreadyLocked("));
        assertTrue(lynkSrc.contains("engine.onConfirmedWidgetAlreadyLocked("));

        assertTrue(galaxySrc.contains("engine.consumeDuplicateSatisfiedLockLog()"));
        assertTrue(genericSrc.contains("engine.consumeDuplicateSatisfiedLockLog()"));
        assertTrue(lynkSrc.contains("engine.consumeDuplicateSatisfiedLockLog()"));

        assertTrue(galaxySrc.contains("engine.clearStationaryLockSuppression()"));
        assertTrue(genericSrc.contains("engine.clearStationaryLockSuppression()"));
        assertTrue(lynkSrc.contains("engine.clearStationaryLockSuppression()"));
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
