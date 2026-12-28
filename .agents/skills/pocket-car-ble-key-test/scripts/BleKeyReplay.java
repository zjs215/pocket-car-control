package com.otrong.carcontrol.phone;

import static com.otrong.carcontrol.phone.ControlDirection.UNLOCK;
import static com.otrong.carcontrol.phone.GalaxyProximityPolicy.Tuning.*;

/** Package peer of the real app classes. Simulated elapsed time, no radio or action router. */
public final class BleKeyReplay {
    private static final long CONNECTED = 400_000L;
    private static final long SCREEN_OFF = 1_000L;
    private enum Trace { RETURN, STRONG_ONLY, MANUAL_THEN_PAUSE, LOCK_THEN_PAUSE }

    private static int run(GalaxyProximityPolicy.Tuning tuning, int delay, boolean absent,
                           int offset, Trace trace) {
        var engine = new CarProximityEngine(tuning);
        var plan = GalaxyUnlockProfiles.fallback(-75);
        var cabin = new CabinPowerPolicy();
        engine.syncSettings(1L, SCREEN_OFF);
        engine.syncUnlockSelection(1L);
        if (absent) {
            engine.onSignalTick(1_000L, false, -1L);
            engine.onSignalTick(27_000L, false, -1L);
            if (engine.confirmedAbsentSinceMs() == 0L) throw new AssertionError("absence not armed");
        }
        if (trace == Trace.MANUAL_THEN_PAUSE || trace == Trace.LOCK_THEN_PAUSE) {
            engine.observeBoundLink(GalaxyKeyAcl.GattState.PRESENT, CONNECTED - 3_000);
            engine.onSignalTick(CONNECTED - 3_000, true, -1L);
            engine.suppressPocketVisit(CONNECTED - 2_000);
            if (trace == Trace.LOCK_THEN_PAUSE) engine.onLocalLockTriggered();
            engine.suspendAutomation(CONNECTED - 1_000);
            if (!engine.isPocketSuppressed()) throw new AssertionError("pause cleared manual suppression");
        }
        int first = -1;
        for (int t = 0; t <= delay + 16_000; ) {
            long now = CONNECTED + t;
            cabin.observeAudio(false, -1L, now);
            if (cabin.saving() || cabin.recovering(now)) throw new AssertionError("cabin active without audio");
            engine.observeBoundLink(GalaxyKeyAcl.GattState.PRESENT, now);
            engine.onSignalTick(now, true, -1L);
            int phase = t - delay;
            int dbm = trace == Trace.STRONG_ONLY || phase >= 4_000 ? -63
                    : trace == Trace.RETURN && phase >= offset && phase < offset + 1_500 ? -84 : -78;
            var sample = new CarTransport.Sample("SIMULATED", dbm, now, now, "CONNECTION");
            if (!engine.recordSample(sample, false, true, true, () -> plan)) {
                throw new AssertionError("sample rejected at " + t);
            }
            engine.offerLateConnectionUnlock(sample, plan, () -> true);
            if ((trace == Trace.MANUAL_THEN_PAUSE || trace == Trace.LOCK_THEN_PAUSE)
                    && !engine.isPocketSuppressed()) throw new AssertionError("no sustained far signal");
            var proposal = engine.nextProposal(now);
            if (proposal != null) {
                if (trace != Trace.RETURN || proposal.direction() != UNLOCK || first >= 0 || phase < 4_000) {
                    throw new AssertionError(trace + " unexpected " + proposal.direction() + " at " + t
                            + " ms, first=" + first + ", delay=" + delay + ", offset=" + offset + ", absent=" + absent);
                }
                first = t;
                engine.consumeProposal(proposal);
                engine.markUnlocked(); // simulate a successful acknowledgement, then keep sampling
            }
            boolean dwell = GalaxyKeyPowerSavePolicy.isScreenOffConnectedDwell(
                    false, true, false, false, engine.hasUnlockApproachTrend(now), SCREEN_OFF, CONNECTED, now);
            long step = cabin.rssiInterval(now, dwell, dwell && engine.guardWeakReturn(now));
            if (step <= 0 || step > 2_000 || (t < 15_000 && first < 0 && step != 500)) {
                throw new AssertionError("unexpected interval " + step + " ms at " + t);
            }
            t += (int) step;
        }
        return first;
    }

    /** Drive the same visit through a verified profile, disconnection, unloading and departure. */
    private static void roundTrip(GalaxyProximityPolicy.Tuning tuning, boolean lock) {
        var engine = new CarProximityEngine(tuning);
        var choice = GalaxyUnlockProfiles.fallback(-75);
        var runtime = new ProximityMonitorRuntime();
        var cabin = runtime.cabin;
        engine.syncSettings(1L, CONNECTED);
        engine.syncUnlockSelection(1L);
        long audio = CONNECTED + 20_000, stable = audio + 5_000;
        long exit = stable + 40_000, away = exit + 12_000;
        boolean unlocked = false, locked = false, recovered = false;
        for (long now = CONNECTED; now < away + 25_000; ) {
            boolean profile = now >= audio && now < exit;
            cabin.observeAudio(profile, profile ? audio : -1L, now);
            if (cabin.takeRecoveryStart(now)) {
                if (now != exit || recovered) throw new AssertionError("unexpected recovery");
                recovered = true;
                engine.resumeAfterCabin(now);
            }
            // A fresh widget observation becomes available only after a simulated unlock.
            boolean inVisit = unlocked && !locked;
            runtime.updateCabinPower(now, engine, null, wall -> inVisit
                    ? new GalaxyKeyLockDeliveryPolicy.LockEvidence(true, false, wall)
                    : GalaxyKeyLockDeliveryPolicy.LockEvidence.UNKNOWN, false, lock, inVisit);
            boolean saving = now >= stable && now < exit;
            if (cabin.saving() != saving || cabin.paused() != (saving && !lock)
                    || cabin.recovering(now) != (now >= exit && now < exit + 20_000)) {
                throw new AssertionError("cabin state at " + (now - CONNECTED) + ", lock=" + lock);
            }
            if (cabin.paused()) {
                long tick = cabin.tickDelay(now, 500L, false);
                if (tick <= 0 || tick > 5_000) throw new AssertionError("pause recheck " + tick);
                now += tick;
                continue;
            }
            engine.observeBoundLink(GalaxyKeyAcl.GattState.PRESENT, now);
            engine.onSignalTick(now, true, -1L);
            int dbm = now < CONNECTED + 10_000 ? -90 : now < away ? -65 : -95;
            var sample = new CarTransport.Sample("SIMULATED", dbm, now, now, "CONNECTION");
            if (!engine.recordSample(sample, lock, true, true, () -> choice)) throw new AssertionError("round trip sample");
            engine.offerLateConnectionUnlock(sample, choice, () -> true);
            var proposal = engine.nextProposal(now);
            if (proposal != null) {
                engine.consumeProposal(proposal);
                if (proposal.direction() == UNLOCK && !unlocked && now >= CONNECTED + 10_000 && now < audio) {
                    unlocked = true;
                    engine.markUnlocked();
                } else if (lock && proposal.direction() == ControlDirection.LOCK && !locked && now >= away) {
                    locked = true;
                    engine.onLocalLockTriggered();
                } else {
                    throw new AssertionError("unexpected " + proposal.direction() + " at " + (now - CONNECTED));
                }
            }
            long step = cabin.rssiInterval(now, now >= stable);
            if (step <= 0 || step > 2_000 || (saving && step != 2_000) || (now == exit && step != 500)) {
                throw new AssertionError("round trip interval " + step);
            }
            now += step;
        }
        if (!unlocked || !recovered || locked != lock) throw new AssertionError("incomplete round trip");
    }

    public static void main(String[] args) {
        for (var tuning : new GalaxyProximityPolicy.Tuning[]{VEHICLE_TUNED, VEHICLE_RESILIENT}) {
            String profile = tuning == VEHICLE_TUNED ? "TUNED" : "RESILIENT";
            for (int delay : new int[]{0, 16_000}) {
                for (boolean absent : new boolean[]{false, true}) {
                    for (int offset = 0; offset <= 2_500; offset += 250) {
                        int at = run(tuning, delay, absent, offset, Trace.RETURN);
                        System.out.printf("%s %d %b %d %d%n", profile, delay, absent, offset, at);
                    }
                }
                for (var trace : new Trace[]{Trace.STRONG_ONLY, Trace.MANUAL_THEN_PAUSE, Trace.LOCK_THEN_PAUSE}) {
                    run(tuning, delay, false, 0, trace);
                    System.out.printf("%s %d %s%n", profile, delay, trace);
                }
            }
            for (boolean lock : new boolean[]{false, true}) {
                roundTrip(tuning, lock);
                System.out.printf("%s ROUND_TRIP %b%n", profile, lock);
            }
        }
    }
}
