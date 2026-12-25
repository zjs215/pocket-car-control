package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class CarAudioFlapAndSeparateLockDebounceTest {

    @Test
    public void resolveLiveAudioConnectionIgnoresDualModeRawAclFlapsOnceAudioProxiesAreReady() {
        // Bluetooth adapter off -> never connected
        assertFalse(GenericKeyCarAudioMonitor.resolveLiveAudioConnection(
                false, true, true, true, true));

        // Before both Classic profile proxies (A2DP + HEADSET) finish binding, keep conservative ACL fallback
        assertTrue(GenericKeyCarAudioMonitor.resolveLiveAudioConnection(
                true, false, false, false, true));
        assertTrue(GenericKeyCarAudioMonitor.resolveLiveAudioConnection(
                true, true, false, false, true));

        // Once both A2DP & HEADSET proxies are ready and neither reports STATE_CONNECTED,
        // dual-mode T-Box / BLE GATT wakes firing raw ACTION_ACL_CONNECTED (FB-261225-J5UD 0~1s bounce)
        // must NOT mark Car Audio connected
        assertFalse(GenericKeyCarAudioMonitor.resolveLiveAudioConnection(
                true, true, true, false, true));

        // Real Classic A2DP or HFP connection is immediately recognized
        assertTrue(GenericKeyCarAudioMonitor.resolveLiveAudioConnection(
                true, true, true, true, false));
        assertTrue(GenericKeyCarAudioMonitor.resolveLiveAudioConnection(
                true, true, true, true, true));
    }

    @Test
    public void corroboratedCarAudioDepartureRejectsSub15sFlapsAndLatchedRepeatsAtFarBle() {
        // 1. Sub-second / <15s uncorroborated ACL flap while standing far (-99 dBm, no recent near BLE)
        // must NOT trigger 10s Car-Audio departure lock (FB-261225-J5UD 21:50:18 / 21:51:33 / 21:54:36)
        assertFalse(ProximityMonitorRuntime.isCorroboratedCarAudioDeparture(
                100_000L, 111_000L, 1_200L, -1L, false, false));

        // 2. Corroborated by recent near BLE within 60s before OR during exit right after disconnect -> allowed
        assertTrue(ProximityMonitorRuntime.isCorroboratedCarAudioDeparture(
                100_000L, 111_000L, 3_000L, 85_000L, false, true));
        assertTrue(ProximityMonitorRuntime.isCorroboratedCarAudioDeparture(
                100_000L, 111_000L, 1_000L, 108_000L, false, false));

        // 3. Genuine >=15s in-cabin Classic audio session when vehicle is not already inferred locked -> allowed
        assertTrue(ProximityMonitorRuntime.isCorroboratedCarAudioDeparture(
                200_000L, 211_000L, 25_000L, -1L, false, false));

        // 4. Once vehicle is already inferred locked without near-BLE re-entry, uncorroborated Car Audio drops
        // (e.g. remote head-unit wake while parked) must NOT re-trigger departure lock
        assertFalse(ProximityMonitorRuntime.isCorroboratedCarAudioDeparture(
                200_000L, 211_000L, 25_000L, -1L, false, true));

        // 5. Once latched after a departure lock attempt (FB-261225-KQR9 / J5UD), subsequent flaps stay suppressed
        // until near-BLE or unlock rearms the latch
        assertFalse(ProximityMonitorRuntime.isCorroboratedCarAudioDeparture(
                200_000L, 211_000L, 30_000L, 195_000L, true, false));
    }

    @Test
    public void decouplingCarAudioFromBoundLinkPreventsReconnectVisitAndStationaryReUnlock() {
        final GalaxyUnlockProfiles.Choice unlockChoice =
                new GalaxyUnlockProfiles.Choice("默认解锁", -78, Collections.<GalaxyUnlockProfiles.Period>emptyList());
        final GalaxyUnlockProfiles.Choice lockChoice =
                new GalaxyUnlockProfiles.Choice("默认闭锁", -88, Collections.<GalaxyUnlockProfiles.Period>emptyList());

        CarProximityEngine engine = new CarProximityEngine();
        engine.syncSettings(1L, 0L);
        engine.selectLockProfile(lockChoice);
        engine.selectUnlockProfile(() -> unlockChoice);

        // Initial startup with BLE GATT absent settles initial UNKNOWN -> ABSENT link state
        engine.observeBoundLink(GalaxyKeyAcl.GattState.ABSENT, 1_000L);
        engine.onSignalTick(1_000L, false, -1L, 1_000_000L);
        engine.onSignalTick(30_000L, false, -1L, 1_029_000L);
        engine.resetAfterSignalLoss(30_000L, () -> false);
        assertTrue(engine.isInferredLocked());

        // Driver walks up to the car -> APPROACH_FALLBACK unlock proposes once
        long at = 31_000L;
        GalaxyProximityPolicy.Proposal firstUnlock = null;
        for (int i = 0; i < 8; i++, at += 600L) {
            engine.observeOwnBroadcast(at);
            engine.recordSample(sample(-70, at), true, true, true, () -> unlockChoice);
            firstUnlock = engine.nextProposal(at);
            if (firstUnlock != null) break;
        }
        assertNotNull(firstUnlock);
        engine.consumeProposal(firstUnlock);
        engine.markUnlocked();
        engine.onUnlockCompleted();

        // BLE GATT remains ABSENT even if Car Audio bounces in the background (t = 40s..41s):
        // boundLink never transitions PRESENT -> ABSENT, ReconnectVisit stays empty,
        // and ongoing BLE broadcast samples keep resetAfterSignalLoss from wiping unlockPolicy
        engine.observeBoundLink(GalaxyKeyAcl.GattState.ABSENT, 40_000L);
        engine.observeBoundLink(GalaxyKeyAcl.GattState.ABSENT, 41_000L);
        assertEquals("", engine.reconnectProgress());

        for (int i = 0; i < 10; i++) {
            long t = 42_000L + i * 2_500L;
            engine.observeOwnBroadcast(t);
            engine.recordSample(sample(-72, t), true, true, true, () -> unlockChoice);
            assertFalse(engine.resetAfterSignalLoss(t, () -> false));
            assertNull(engine.nextProposal(t));
        }
    }

    @Test
    public void separateButtonLockGuardSuppressesPostUnlockBounceDuplicateLocksAndFailureHammering() {
        SeparateButtonLockGuard guard = new SeparateButtonLockGuard();

        // 1. Right after auto-unlock at T = 100_000, a multipath dip within 10s holds reverse auto-lock
        guard.onAutoUnlockDispatched(100_000L);
        assertEquals(SeparateButtonLockGuard.State.UNLOCKED, guard.state());
        assertEquals(SeparateButtonLockGuard.LockGate.WAIT_POST_UNLOCK_STABILIZE,
                guard.evaluateLock(false, true, 106_000L));

        // After 10s stabilization window (T = 112_000), real departure auto-lock is allowed
        assertEquals(SeparateButtonLockGuard.LockGate.ALLOW,
                guard.evaluateLock(false, true, 112_000L));
        guard.onAutoLockDispatched(112_000L, true);
        assertEquals(SeparateButtonLockGuard.State.LOCKED, guard.state());

        // 2. Once LOCKED, repeated lock triggers (FB-261225-KQR9) are suppressed both when auto-unlock is active
        // and during repeat-lock cooldown when only auto-lock is enabled
        assertEquals(SeparateButtonLockGuard.LockGate.SKIP_ALREADY_LOCKED,
                guard.evaluateLock(true, true, 180_000L));
        assertEquals(SeparateButtonLockGuard.LockGate.SKIP_ALREADY_LOCKED,
                guard.evaluateLock(true, false, 140_000L));

        // Sustained in-cabin presence + near BLE (e.g. driver unlocked via physical handle and entered cabin)
        // resets LOCKED -> UNLOCKED so next exit can lock normally
        guard.observeNearVehiclePresence(true);
        assertEquals(SeparateButtonLockGuard.State.UNLOCKED, guard.state());
        assertEquals(SeparateButtonLockGuard.LockGate.ALLOW,
                guard.evaluateLock(false, true, 200_000L));

        // 3. Official widget returns "指令执行失败" on lock at T = 203_000 (FB-261225-J5UD door ajar / key in car):
        // state rolls back to UNLOCKED, and uncorroborated background retries within 60s are throttled
        guard.onAutoLockDispatched(200_000L, true);
        guard.onOfficialControlFailure(ControlDirection.LOCK, 203_000L);
        assertEquals(SeparateButtonLockGuard.State.UNLOCKED, guard.state());
        assertEquals(SeparateButtonLockGuard.LockGate.WAIT_AFTER_OFFICIAL_LOCK_FAILURE,
                guard.evaluateLock(false, true, 215_000L));

        // Driver walks back to the car to shut the door (near BLE observed) -> immediately rearms departure lock!
        guard.observeNearVehiclePresence(false);
        assertEquals(SeparateButtonLockGuard.LockGate.ALLOW,
                guard.evaluateLock(false, true, 225_000L));
    }

    private static CarTransport.Sample sample(int rssi, long atMs) {
        return new CarTransport.Sample("AA:BB:CC:DD:EE:01", rssi, atMs, atMs, "broadcast");
    }
}
