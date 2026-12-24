package com.otrong.carcontrol.phone;

import android.bluetooth.le.ScanCallback;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GalaxyKeyScanHealthPolicyTest {
    @Test public void classifiesHardResetErrorsAndRetryDelays() {
        assertTrue(GalaxyKeyScanHealthPolicy.requiresHardReset(ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED));
        assertTrue(GalaxyKeyScanHealthPolicy.requiresHardReset(ScanCallback.SCAN_FAILED_INTERNAL_ERROR));
        assertTrue(GalaxyKeyScanHealthPolicy.requiresHardReset(ScanCallback.SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES));
        assertFalse(GalaxyKeyScanHealthPolicy.requiresHardReset(ScanCallback.SCAN_FAILED_ALREADY_STARTED));
        assertFalse(GalaxyKeyScanHealthPolicy.requiresHardReset(ScanCallback.SCAN_FAILED_SCANNING_TOO_FREQUENTLY));

        assertEquals(GalaxyKeyScanHealthPolicy.HARD_RESET_RETRY_MS,
                GalaxyKeyScanHealthPolicy.retryDelayMs(ScanCallback.SCAN_FAILED_INTERNAL_ERROR));
        assertEquals(GalaxyKeyScanHealthPolicy.TOO_FREQUENT_RETRY_MS,
                GalaxyKeyScanHealthPolicy.retryDelayMs(ScanCallback.SCAN_FAILED_SCANNING_TOO_FREQUENTLY));
        assertEquals(GalaxyKeyScanHealthPolicy.NORMAL_RETRY_MS,
                GalaxyKeyScanHealthPolicy.retryDelayMs(ScanCallback.SCAN_FAILED_ALREADY_STARTED));
    }

    @Test public void escalatesBackgroundStaleRestartsThenBacksOffTo180Seconds() {
        long start = 1_000L;
        assertEquals(GalaxyKeyScanHealthPolicy.Action.NONE,
                GalaxyKeyScanHealthPolicy.evaluate(true, false, false, false, 29_999L, start, 0L, 0L, 0));
        assertEquals(GalaxyKeyScanHealthPolicy.Action.RESTART,
                GalaxyKeyScanHealthPolicy.evaluate(true, false, false, false, 31_000L, start, 0L, 0L, 0));
        assertEquals(GalaxyKeyScanHealthPolicy.Action.HARD_RESET,
                GalaxyKeyScanHealthPolicy.evaluate(true, false, false, false, 62_000L, 31_000L, 0L, 31_000L, 1));
        assertEquals(GalaxyKeyScanHealthPolicy.Action.NONE,
                GalaxyKeyScanHealthPolicy.evaluate(true, false, false, false, 122_000L, 62_000L, 0L, 62_000L, 2));
        assertEquals(GalaxyKeyScanHealthPolicy.Action.RESTART,
                GalaxyKeyScanHealthPolicy.evaluate(true, false, false, false, 242_000L, 62_000L, 0L, 62_000L, 2));
    }

    @Test public void screenOnHardResetsOnlyWhenScanIsStaleBeyondEightSeconds() {
        assertEquals(GalaxyKeyScanHealthPolicy.Action.NONE,
                GalaxyKeyScanHealthPolicy.evaluate(true, false, true, true, 17_999L, 10_000L, 0L, 0L, 0));
        assertEquals(GalaxyKeyScanHealthPolicy.Action.HARD_RESET,
                GalaxyKeyScanHealthPolicy.evaluate(true, false, true, true, 18_000L, 10_000L, 0L, 0L, 0));
        assertEquals(GalaxyKeyScanHealthPolicy.Action.NONE,
                GalaxyKeyScanHealthPolicy.evaluate(true, true, true, true, 50_000L, 10_000L, 0L, 0L, 0));
    }

    @Test public void screenOnRecoveryGateAndInteractiveAwayBackoffStopFrequentScannerChurn() {
        assertEquals(60_000L, GalaxyKeyScanHealthPolicy.SCREEN_ON_RECOVERY_STALE_MS);
        // Not scanning -> always recover on screen-on
        assertTrue(GalaxyKeyScanHealthPolicy.shouldRecoverOnScreenOn(false, 25_000L, 10_000L, 20_000L));
        // Scanning with recent start or callback (< 60s) -> skip recovery to avoid scanner teardown on frequent screen toggles
        assertFalse(GalaxyKeyScanHealthPolicy.shouldRecoverOnScreenOn(true, 69_999L, 10_000L, 0L));
        assertFalse(GalaxyKeyScanHealthPolicy.shouldRecoverOnScreenOn(true, 85_000L, 10_000L, 30_000L));
        // Scanning without start/callback evidence for >= 60s -> allow single screen-on recovery
        assertTrue(GalaxyKeyScanHealthPolicy.shouldRecoverOnScreenOn(true, 70_000L, 10_000L, 0L));
        assertTrue(GalaxyKeyScanHealthPolicy.shouldRecoverOnScreenOn(true, 90_000L, 10_000L, 30_000L));

        // Interactive away backoff (>= 120s screen-on away from vehicle) suppresses 8s/25s restarts and uses 180s / 15m backoff
        assertEquals(GalaxyKeyScanHealthPolicy.Action.NONE,
                GalaxyKeyScanHealthPolicy.evaluate(true, false, false, true, false, true,
                        150_000L, 100_000L, 0L, 100_000L, 0));
        assertEquals(GalaxyKeyScanHealthPolicy.Action.NONE,
                GalaxyKeyScanHealthPolicy.evaluate(true, false, false, true, false, true,
                        279_999L, 100_000L, 0L, 100_000L, 0));
        assertEquals(GalaxyKeyScanHealthPolicy.Action.RESTART,
                GalaxyKeyScanHealthPolicy.evaluate(true, false, false, true, false, true,
                        280_000L, 100_000L, 0L, 100_000L, 0));
        // At >= 4 consecutive restarts, interactive away backoff escalates to 15-minute deep idle stale threshold
        assertEquals(GalaxyKeyScanHealthPolicy.Action.NONE,
                GalaxyKeyScanHealthPolicy.evaluate(true, false, false, true, false, true,
                        500_000L, 100_000L, 0L, 100_000L, 4));
        assertEquals(GalaxyKeyScanHealthPolicy.Action.RESTART,
                GalaxyKeyScanHealthPolicy.evaluate(true, false, false, true, false, true,
                        100_000L + GalaxyKeyScanHealthPolicy.DEEP_IDLE_STALE_MS, 100_000L, 0L, 100_000L, 4));
    }

    @Test public void discoveryBoostTriggersOncePerCooldownWindowAndExpiresAfterSixSeconds() {
        var boost = new GalaxyKeyScanHealthPolicy.DiscoveryBoost();
        assertFalse(boost.onDiscoveryHint(1_000L, false, false));
        assertFalse(boost.onDiscoveryHint(1_000L, true, true));

        // Works even shortly after boot (< 25s) and lasts exactly 6 seconds.
        assertTrue(boost.onDiscoveryHint(1_000L, true, false));
        assertTrue(boost.active(6_999L));
        assertFalse(boost.active(7_000L));

        // Cooldown holds for 25 seconds from trigger even after window expires.
        assertFalse(boost.onDiscoveryHint(25_999L, true, false));
        assertTrue(boost.onDiscoveryHint(26_000L, true, false));
        assertTrue(boost.active(31_999L));

        boost.clearWindow();
        assertFalse(boost.active(27_000L));
        assertFalse(boost.onDiscoveryHint(30_000L, true, false));

        // Matched unbound reconnect also unlocks 6s fast boost while awaiting second sample.
        assertFalse(boost.onMatchedReconnect(30_000L, true, true, false));
        assertTrue(boost.onMatchedReconnect(30_000L, true, false, false));
        assertTrue(boost.active(35_999L));
        boost.reset();
        assertFalse(boost.active(31_000L));
        assertTrue(boost.onDiscoveryHint(31_000L, true, false));
    }

    @Test public void suppressesBackgroundRestartsAtHomeAndEntersDeepIdleAfterFourRestarts() {
        // Confirmed at home on Wi-Fi: never tear down BLE hardware scanner unless forceInteractive on screen-on.
        assertEquals(GalaxyKeyScanHealthPolicy.Action.NONE,
                GalaxyKeyScanHealthPolicy.evaluate(true, false, true, false, false, 600_000L, 1_000L, 0L, 0L, 0));
        assertEquals(GalaxyKeyScanHealthPolicy.Action.HARD_RESET,
                GalaxyKeyScanHealthPolicy.evaluate(true, false, true, true, true, 20_000L, 1_000L, 0L, 0L, 0));

        // After 4 stale restarts away from the vehicle, back off to 15 minutes instead of 3 minutes.
        assertEquals(GalaxyKeyScanHealthPolicy.Action.NONE,
                GalaxyKeyScanHealthPolicy.evaluate(true, false, false, false, false,
                        500_000L, 100_000L, 0L, 100_000L, 4));
        assertEquals(GalaxyKeyScanHealthPolicy.Action.RESTART,
                GalaxyKeyScanHealthPolicy.evaluate(true, false, false, false, false,
                        100_000L + GalaxyKeyScanHealthPolicy.DEEP_IDLE_STALE_MS, 100_000L, 0L, 100_000L, 4));
    }
}
