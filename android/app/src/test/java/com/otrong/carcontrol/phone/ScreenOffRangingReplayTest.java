package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

/** Virtual elapsed time, no real radio, vehicle or widget. */
public final class ScreenOffRangingReplayTest {
    private static final long CONNECTED = 300_000L;
    private static final List<GalaxyProximityPolicy.Tuning> TUNINGS = List.of(
            GalaxyProximityPolicy.Tuning.VEHICLE_TUNED, GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);

    private static final class Replay {
        final CarProximityEngine engine;
        final GalaxyUnlockProfiles.Choice choice = new GalaxyUnlockProfiles.Choice("test", -75, List.of());
        long now = CONNECTED;

        Replay(GalaxyProximityPolicy.Tuning tuning) {
            engine = new CarProximityEngine(tuning);
            engine.syncSettings(1L, now);
            engine.syncUnlockSelection(1L);
        }

        GalaxyProximityPolicy.Proposal receive(int dbm) {
            var sample = new CarTransport.Sample("bound", dbm, now, now, "CONNECTION");
            engine.observeBoundLink(GalaxyKeyAcl.GattState.PRESENT, now);
            engine.onSignalTick(now, true, -1L);
            assertTrue(engine.recordSample(sample, true, true, true, () -> choice));
            engine.offerLateConnectionUnlock(sample, choice, () -> true);
            return engine.nextProposal(now);
        }

        long interval() {
            boolean dwell = GalaxyKeyPowerSavePolicy.isScreenOffConnectedDwell(false, true,
                    engine.nextProposal(now) != null, false, engine.hasUnlockApproachTrend(now),
                    1_000L, CONNECTED, now);
            return GalaxyKeyPowerSavePolicy.connectedRssiIntervalMs(dwell, engine.guardWeakReturn(now));
        }
    }

    @Test public void stationaryWeakSeedCannotExtendFastPollingOrAuthorizeUnlock() {
        for (var tuning : TUNINGS) {
            for (int steady : new int[]{-82, -79, -78}) {
                Replay r = new Replay(tuning);
                int tail = 0;
                while (r.now < CONNECTED + 600_000L) {
                    assertNull(r.receive(r.now == CONNECTED ? -81 : steady));
                    if (r.now < CONNECTED + 15_000L) assertEquals(500L, r.interval());
                    if (r.now >= CONNECTED + 540_000L) tail++;
                    r.now += r.interval();
                }
                assertEquals(steady == -82 ? 60 : 30, tail);
            }
        }
    }

    @Test public void smallThresholdCrossingResumesFastRangingButCannotReviveExpiredEvidence() {
        for (var tuning : TUNINGS) {
            Replay r = new Replay(tuning);
            assertNull(r.receive(-81));
            r.now += 500;
            while (r.now < CONNECTED + 90_000L) {
                assertNull(r.receive(-76));
                r.now += r.interval();
            }
            assertEquals(2_000L, r.interval());
            assertNull(r.receive(-75));
            assertEquals(500L, r.interval());
            for (int i = 0; i < 20; i++) {
                r.now += r.interval();
                assertNull("no fresh return evidence", r.receive(-68));
            }
        }
    }

    @Test public void approachAndDepartureStayWithinOriginalProposalWindowsAcrossSamplingPhases() {
        for (var tuning : TUNINGS) {
            for (int rest : new int[]{-82, -90}) {
                // Sweep the full 2 s sampling period. Bounds from the same trace on main:
                // weak mid-field 2.0–2.4 s, far 1.5–2.9 s, departure 6.0–7.9 s.
                for (int offset = 0; offset < 2_000; offset += 100) {
                    verifyVisit(tuning, rest, offset);
                }
            }
        }
    }

    private void verifyVisit(GalaxyProximityPolicy.Tuning tuning, int rest, int offset) {
        Replay r = new Replay(tuning);
        long approach = CONNECTED + 123_000L + offset;
        long depart = approach + 20_100L;
        boolean firstApproachSample = true;
        int unlocks = 0, locks = 0;
        while (r.now < depart + 25_000L) {
            int dbm = r.now < approach ? rest : r.now < approach + 500L ? -78 : r.now < depart ? -65 : -95;
            var proposal = r.receive(dbm);
            if (r.now >= CONNECTED + 60_000L && r.now < approach) {
                assertEquals(rest == -82 ? 1_000L : 2_000L, r.interval());
            }
            if (r.now >= approach && firstApproachSample) {
                assertEquals(500L, r.interval());
                firstApproachSample = false;
            }
            if (proposal != null) {
                r.engine.consumeProposal(proposal);
                if (proposal.direction() == ControlDirection.UNLOCK) {
                    long time = r.now - approach;
                    assertTrue("unexpected unlock " + time, rest == -82
                            ? time >= 2_000 && time <= 2_400 : time >= 1_500 && time <= 2_900);
                    r.engine.markUnlocked();
                    unlocks++;
                } else {
                    long time = r.now - depart;
                    assertEquals(ControlDirection.LOCK, proposal.direction());
                    assertTrue("unexpected lock " + time, time >= 6_000 && time <= 7_900);
                    r.engine.onLocalLockTriggered();
                    locks++;
                }
            }
            r.now += r.interval();
        }
        assertEquals(1, unlocks);
        assertEquals(1, locks);
    }
}
