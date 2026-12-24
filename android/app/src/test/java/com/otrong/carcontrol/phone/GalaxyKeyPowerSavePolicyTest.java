package com.otrong.carcontrol.phone;

import android.bluetooth.le.ScanSettings;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GalaxyKeyPowerSavePolicyTest {
    @Test public void entersAwayIdleOnlyAfterThreeMinutesScreenOffWithoutVehicleActivity() {
        assertFalse(GalaxyKeyPowerSavePolicy.isAwayIdle(true, false, false, 0L, 0L, 200_000L));
        assertFalse(GalaxyKeyPowerSavePolicy.isAwayIdle(false, true, false, 0L, 1_000L, 200_000L));
        assertFalse(GalaxyKeyPowerSavePolicy.isAwayIdle(false, false, true, 0L, 1_000L, 200_000L));
        assertFalse(GalaxyKeyPowerSavePolicy.isAwayIdle(false, false, false, 50_000L, 1_000L, 200_000L));
        assertTrue(GalaxyKeyPowerSavePolicy.isAwayIdle(false, false, false, 10_000L, 1_000L, 190_000L));
    }

    @Test public void entersInteractiveAwayIdleAfterTwoMinutesScreenOnWithoutVehicleActivity() {
        assertEquals(120_000L, GalaxyKeyPowerSavePolicy.INTERACTIVE_AWAY_IDLE_DELAY_MS);
        // Screen off or < 120s screen-on -> false
        assertFalse(GalaxyKeyPowerSavePolicy.isInteractiveAwayIdle(false, false, false, 0L, 1_000L, 200_000L));
        assertFalse(GalaxyKeyPowerSavePolicy.isInteractiveAwayIdle(true, false, false, 0L, 10_000L, 129_999L));
        // Active connection, pending proposal, or recent vehicle sample (< 120s) -> false
        assertFalse(GalaxyKeyPowerSavePolicy.isInteractiveAwayIdle(true, true, false, 0L, 10_000L, 200_000L));
        assertFalse(GalaxyKeyPowerSavePolicy.isInteractiveAwayIdle(true, false, true, 0L, 10_000L, 200_000L));
        assertFalse(GalaxyKeyPowerSavePolicy.isInteractiveAwayIdle(true, false, false, 90_000L, 10_000L, 200_000L));
        // Continuous screen-on >= 120s away from vehicle -> true, relaxing tick to 15_000ms
        assertTrue(GalaxyKeyPowerSavePolicy.isInteractiveAwayIdle(true, false, false, 0L, 10_000L, 130_000L));
        assertTrue(GalaxyKeyPowerSavePolicy.isInteractiveAwayIdle(true, false, false, 20_000L, 10_000L, 140_000L));
        assertEquals(GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS,
                GalaxyKeyPowerSavePolicy.tickIntervalMs(false, true, false));
    }

    @Test public void adjustsTickScanModeAndConnectedRssiIntervals() {
        assertEquals(GalaxyKeyPowerSavePolicy.ACTIVE_TICK_INTERVAL_MS,
                GalaxyKeyPowerSavePolicy.tickIntervalMs(true, true, true));
        assertEquals(GalaxyKeyPowerSavePolicy.IDLE_TICK_INTERVAL_MS,
                GalaxyKeyPowerSavePolicy.tickIntervalMs(false, false));
        assertEquals(GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS,
                GalaxyKeyPowerSavePolicy.tickIntervalMs(false, true));
        assertEquals(GalaxyKeyPowerSavePolicy.HOME_TICK_INTERVAL_MS,
                GalaxyKeyPowerSavePolicy.tickIntervalMs(false, false, true));
        assertEquals(15_000L, GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS);
        assertEquals(15_000L, GalaxyKeyPowerSavePolicy.HOME_TICK_INTERVAL_MS);

        // Two-arg overload backward compatibility
        assertEquals(ScanSettings.SCAN_MODE_LOW_LATENCY,
                GalaxyKeyPowerSavePolicy.desiredScanMode(true, false));
        assertEquals(ScanSettings.SCAN_MODE_BALANCED,
                GalaxyKeyPowerSavePolicy.desiredScanMode(false, false));
        assertEquals(ScanSettings.SCAN_MODE_LOW_POWER,
                GalaxyKeyPowerSavePolicy.desiredScanMode(false, true));

        // Three-arg awayIdle scan mode downgrade & instant fast recovery on first vehicle frame
        assertEquals(ScanSettings.SCAN_MODE_LOW_POWER,
                GalaxyKeyPowerSavePolicy.desiredScanMode(false, false, true));
        assertEquals(ScanSettings.SCAN_MODE_LOW_POWER,
                GalaxyKeyPowerSavePolicy.desiredScanMode(false, true, false));
        assertEquals(ScanSettings.SCAN_MODE_BALANCED,
                GalaxyKeyPowerSavePolicy.desiredScanMode(false, false, false));
        assertEquals(ScanSettings.SCAN_MODE_LOW_LATENCY,
                GalaxyKeyPowerSavePolicy.desiredScanMode(true, false, true));
        assertTrue(GalaxyProximity.ScanState.LOW_POWER.scanning());

        assertEquals(GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS,
                GalaxyKeyPowerSavePolicy.connectedRssiIntervalMs(false));
        assertEquals(GalaxyKeyPowerSavePolicy.DRIVING_CONNECTED_RSSI_INTERVAL_MS,
                GalaxyKeyPowerSavePolicy.connectedRssiIntervalMs(true));
    }
}
