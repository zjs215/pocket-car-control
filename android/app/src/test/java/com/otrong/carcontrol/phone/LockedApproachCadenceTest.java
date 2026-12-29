package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.List;

import static com.otrong.carcontrol.phone.ControlDirection.LOCK;
import static com.otrong.carcontrol.phone.ControlDirection.UNLOCK;
import static com.otrong.carcontrol.phone.KeyRuntimeHistory.FastReason;
import static org.junit.Assert.*;

/** Run the service clock separately from GATT request and callback times. No device or actions. */
public final class LockedApproachCadenceTest {
    private static final long CONNECTED = 300_000;
    private static final List<GalaxyProximityPolicy.Tuning> TUNINGS = List.of(
            GalaxyProximityPolicy.Tuning.VEHICLE_TUNED, GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
    private static final GalaxyUnlockProfiles.Choice DOOR = GalaxyUnlockProfiles.fallback(-75);
    private static final GalaxyUnlockProfiles.Choice AWAY = new GalaxyUnlockProfiles.Choice("away", -85, List.of(), true);
    private record Visit(long unlock, long lock) {}

    private Visit replay(GalaxyProximityPolicy.Tuning tuning, boolean priority, int initial, int middle,
                         int near, int phase, int stay, int lag, boolean lockEnabled) {
        return replay(tuning, priority, initial, middle, near, phase, stay, lag, lockEnabled, 0);
    }

    private Visit replay(GalaxyProximityPolicy.Tuning tuning, boolean priority, int initial, int middle,
                         int near, int phase, int stay, int lag, boolean lockEnabled, int temporaryFade) {
        var e = new CarProximityEngine(tuning);
        e.syncSettings(1L, CONNECTED);
        e.syncUnlockSelection(1L);
        e.selectLockProfile(lockEnabled ? AWAY : null);
        e.observeBoundLink(GalaxyKeyAcl.GattState.PRESENT, CONNECTED);
        var clock = new ConnectedRssiSchedule();
        long arrived = CONNECTED + 123_000L + phase;
        long departed = arrived + stay;
        long unlock = -1, lock = -1;
        for (long at = CONNECTED; at < departed + 20_000;) {
            e.onSignalTick(at, true, -1L);
            boolean motion = e.hasUnlockApproachTrend(at);
            boolean dwell = GalaxyKeyPowerSavePolicy.isScreenOffConnectedDwell(
                    false, true, false, false, motion, 1_000L, CONNECTED, at);
            long preferred = priority && dwell ? e.lockedReturnIntervalMs(at) : 0;
            long poll = preferred > 0 ? preferred
                    : GalaxyKeyPowerSavePolicy.connectedRssiIntervalMs(dwell, dwell && e.guardWeakReturn(at));
            clock.configure(poll, preferred > 0 ? FastReason.LOCKED_RETURN : FastReason.MOTION, at);
            boolean due = clock.startReadIfDue(at);
            long delay = clock.nextDelay(at, Math.min(clock.interval(),
                    GalaxyKeyPowerSavePolicy.tickIntervalMs(true, false, false, dwell)));
            assertTrue(delay > 0);
            if (due) {
                boolean back = temporaryFade > 0 && at >= departed + temporaryFade;
                int dbm = at < arrived - 500 ? initial : at < arrived ? middle : at < departed || back ? near : -95;
                long now = at + lag;
                var sample = new CarTransport.Sample("bound", dbm, at, now, "CONNECTION");
                assertTrue(e.recordSample(sample, lockEnabled, true, true, () -> DOOR));
                boolean evaluate = e.shouldRecheckRanging(now, clock.reason() == FastReason.LOCKED_RETURN)
                        && clock.beginApproach(now);
                if (evaluate) clock.configure(500, FastReason.MOTION, now);
                e.offerLateConnectionUnlock(sample, DOOR, () -> true);
                var proposal = e.nextProposal(now);
                e.observeProposal(proposal, now);
                if (proposal != null) {
                    e.consumeProposal(proposal);
                    if (proposal.direction() == UNLOCK) {
                        assertEquals(-1, unlock);
                        assertTrue(at >= arrived && at < departed);
                        unlock = now - arrived;
                        e.markUnlocked();
                    } else {
                        assertEquals(LOCK, proposal.direction());
                        assertTrue(lockEnabled && unlock >= 0 && at >= departed && temporaryFade == 0);
                        assertEquals(-1, lock);
                        lock = now - departed;
                        e.suppressPocketVisit(now);
                        e.onLocalLockTriggered();
                    }
                    evaluate |= tuning == GalaxyProximityPolicy.Tuning.VEHICLE_TUNED;
                }
                if (evaluate) delay = lag;
            }
            at += delay;
        }
        if (lockEnabled && unlock >= 0 && temporaryFade == 0) assertTrue("missing lock", lock >= 0);
        else assertEquals(-1, lock);
        return new Visit(unlock, lock);
    }

    @Test public void briefRiseAndDipBeforeTwoSecondDoorStopPreserveEveryArrivalPhase() {
        for (var tuning : TUNINGS) {
            for (int[] levels : new int[][]{{-80, -78}, {-82, -85}, {-81, -79}, {-82, -82}}) {
                for (int phase = 0; phase < 2_000; phase += 100) {
                    for (int lag : new int[]{20, 100}) {
                        var v = replay(tuning, true, levels[0], levels[1], -65, phase, 2_000, lag, true);
                        assertTrue("missed door at phase " + phase, v.unlock >= 0 && v.unlock < 2_000);
                        assertTrue("departure " + v.lock, v.lock >= 6_000 && v.lock < 8_000);
                    }
                }
            }
            assertEquals(-1, replay(tuning, true, -80, -78, -65, 0, 2_000, 20, false).lock);
        }
    }

    @Test public void earlierUnlockCannotCostAnExtraSlowPollOnDeparture() {
        for (var tuning : TUNINGS) {
            for (int stay : new int[]{6_000, 20_100, 60_500}) {
                for (int phase = 0; phase < 2_000; phase += 100) {
                    var base = replay(tuning, false, -82, -82, -65, phase, stay, 60, true);
                    var fast = replay(tuning, true, -82, -82, -65, phase, stay, 60, true);
                    assertTrue(fast.unlock >= 0 && fast.unlock <= base.unlock);
                    assertTrue("phase " + phase + " " + fast + " vs " + base,
                            fast.lock >= 6_000 && fast.lock <= base.lock);
                }
            }
        }
    }

    @Test public void temporaryShieldingAfterLongStopIsNotADeparture() {
        for (var tuning : TUNINGS) {
            for (int phase = 0; phase < 2_000; phase += 100) {
                var visit = replay(tuning, true, -82, -82, -65, phase, 20_100, 60, true, 5_900);
                assertTrue(visit.unlock >= 0);
                assertEquals(-1, visit.lock);
            }
        }
    }

    @Test public void crossingTheFarBoundaryFromGuardedRangingCannotHideAWeakerDoorSignal() {
        for (var tuning : TUNINGS) {
            var visit = replay(tuning, true, -79, -85, -71, 100, 3_300, 20, true);
            assertTrue(visit.unlock >= 0 && visit.unlock <= 2_940);
            assertTrue(visit.lock >= 6_000);
            for (int middle : new int[]{-84, -85}) {
                var shortVisit = replay(tuning, true, middle + 6, middle, -71, 1_100, 2_000, 20, true);
                assertTrue(shortVisit.unlock >= 0 && shortVisit.unlock < 2_000);
                assertTrue(shortVisit.lock >= 6_000 && shortVisit.lock < 8_000);
            }
        }
    }

    @Test public void bothDirectionsArmedNeverTurnAStationaryMiddleSignalIntoAnAction() {
        for (var tuning : TUNINGS) {
            var e = new CarProximityEngine(tuning);
            e.syncSettings(1L, CONNECTED);
            e.syncUnlockSelection(1L);
            e.selectLockProfile(AWAY);
            e.observeBoundLink(GalaxyKeyAcl.GattState.PRESENT, CONNECTED);
            for (long at = CONNECTED; at < CONNECTED + 90_000; at += 500) {
                var sample = new CarTransport.Sample("bound", -78, at, at, "CONNECTION");
                assertTrue(e.recordSample(sample, true, true, true, () -> DOOR));
                e.offerLateConnectionUnlock(sample, DOOR, () -> true);
                assertEquals(500, e.lockedReturnIntervalMs(at));
                assertFalse(e.shouldRecheckRanging(at, true));
                assertNull(e.nextProposal(at));
            }
            e.selectLockProfile(null);
            assertEquals(1_000, e.lockedReturnIntervalMs(CONNECTED + 90_000));
        }
    }

    @Test public void farHoldExpiresAndAChangeOfSessionCancelsItImmediately() {
        for (var tuning : TUNINGS) {
            var e = new CarProximityEngine(tuning);
            e.syncSettings(1L, CONNECTED);
            e.syncUnlockSelection(1L);
            e.observeBoundLink(GalaxyKeyAcl.GattState.PRESENT, CONNECTED);
            for (int i = 0; i <= 12; i++) {
                long now = CONNECTED + 500L * i;
                int dbm = i == 0 || i == 12 ? -82 : -90;
                assertTrue(e.recordSample(new CarTransport.Sample("bound", dbm, now, now, "CONNECTION"),
                        true, true, true, () -> DOOR));
                if (i <= 3 || i == 12) assertEquals(500, e.lockedReturnIntervalMs(now));
                if (i >= 8 && i < 12) assertEquals(0, e.lockedReturnIntervalMs(now));
                assertNull(e.nextProposal(now));
            }
            e.suppressPocketVisit(CONNECTED + 6_000);
            assertEquals(0, e.lockedReturnIntervalMs(CONNECTED + 6_000));
            e.observeBoundLink(GalaxyKeyAcl.GattState.ABSENT, CONNECTED + 6_000);
            assertEquals(0, e.lockedReturnIntervalMs(CONNECTED + 6_000));
        }
    }

    @Test public void burstNeedsARealTrendAndCannotRenewItselfOrSurviveDisconnect() {
        var clock = new ConnectedRssiSchedule();
        clock.configure(500, FastReason.LOCKED_RETURN, CONNECTED);
        assertTrue(clock.startReadIfDue(CONNECTED));
        assertTrue(clock.beginApproach(CONNECTED + 20));
        for (int i = 1; i <= 12; i++) {
            long at = CONNECTED + i * 250L;
            clock.configure(500, FastReason.MOTION, at);
            assertEquals(250, clock.interval());
            assertFalse(clock.startReadIfDue(at - 1));
            assertTrue(clock.startReadIfDue(at));
            assertFalse(clock.beginApproach(at + 20));
        }
        clock.configure(500, FastReason.MOTION, CONNECTED + 3_250);
        assertEquals(500, clock.interval());
        assertFalse(clock.startReadIfDue(CONNECTED + 3_250));
        assertEquals(250, clock.nextDelay(CONNECTED + 3_250, 500));
        clock.configure(500, FastReason.LOCKED_RETURN, CONNECTED + 3_500);
        assertTrue(clock.startReadIfDue(CONNECTED + 3_500));
        assertTrue(clock.beginApproach(CONNECTED + 3_520));
        clock.configure(500, FastReason.MOTION, CONNECTED + 3_520);
        clock.reset();
        assertEquals(500, clock.interval());
        assertFalse(clock.beginApproach(CONNECTED + 3_521));
        assertTrue(clock.startReadIfDue(CONNECTED + 3_521));
    }

    @Test public void backingOffWaitsOnlyForTheRemainingPartOfTheSlowInterval() {
        var clock = new ConnectedRssiSchedule();
        clock.configure(500, FastReason.LOCKED_RETURN, CONNECTED);
        assertTrue(clock.startReadIfDue(CONNECTED));
        clock.configure(2_000, FastReason.VERIFY, CONNECTED + 500);
        assertFalse(clock.startReadIfDue(CONNECTED + 500));
        assertEquals(1_500, clock.nextDelay(CONNECTED + 500, 2_000));
        assertTrue(clock.startReadIfDue(CONNECTED + 2_000));
    }

    @Test public void ordinaryMotionAndCabinRecoveryCannotEnterOrResumeTheBurst() {
        var clock = new ConnectedRssiSchedule();
        clock.configure(500, FastReason.MOTION, CONNECTED);
        assertTrue(clock.startReadIfDue(CONNECTED));
        assertFalse(clock.beginApproach(CONNECTED + 20));
        clock.configure(500, FastReason.LOCKED_RETURN, CONNECTED + 500);
        assertTrue(clock.startReadIfDue(CONNECTED + 500));
        assertTrue(clock.beginApproach(CONNECTED + 520));
        clock.configure(500, FastReason.MOTION, CONNECTED + 520);
        assertEquals(250, clock.interval());
        clock.configure(2_000, FastReason.VERIFY, CONNECTED + 530);
        assertEquals(2_000, clock.interval());
        clock.configure(500, FastReason.RECOVERY, CONNECTED + 540);
        assertEquals(500, clock.interval());
        clock.configure(500, FastReason.MOTION, CONNECTED + 550);
        assertEquals(500, clock.interval());
    }
}
