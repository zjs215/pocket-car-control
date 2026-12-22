package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.time.Instant;

import static org.junit.Assert.*;

public final class LynkKeyRangingTest {
    private static final String ADDRESS = "02:00:00:00:10:01";
    private static final String NAME = "Lynk&CoVehicle007";

    @Test public void broadcastRangingRequiresTheBoundAddressAndRejectsAnExplicitlyDifferentName() {
        assertTrue(LynkKeyLink.matchesAdvertisement(ADDRESS, NAME, ADDRESS, "LYNK&COVEHICLE007"));
        assertTrue(LynkKeyLink.matchesAdvertisement(ADDRESS, NAME, ADDRESS, null));
        assertTrue(LynkKeyLink.matchesAdvertisement(ADDRESS, NAME, ADDRESS, ""));
        assertFalse(LynkKeyLink.matchesAdvertisement(ADDRESS, NAME, "02:00:00:00:10:02", NAME));
        for (String other : new String[]{"Lynk&Co007", "Lynk&CoVehicle7", "GeelyVehicle007"}) {
            assertFalse(LynkKeyLink.matchesAdvertisement(ADDRESS, NAME, ADDRESS, other));
        }
        assertFalse(LynkKeyLink.matchesAdvertisement(ADDRESS, "Lynk&Co007", ADDRESS, "Lynk&Co007"));

        // SEA-platform Lynk Z20 BLE key ("GeelyVehicle951") & picker modes (prefix / MAC-only)
        String z20Addr = "6B:F3:91:07:04:19";
        assertTrue(LynkKeyLink.matchesAdvertisement(z20Addr, "GeelyVehicle951", z20Addr, "GeelyVehicle951"));
        assertTrue(LynkKeyLink.matchesAdvertisement(z20Addr, "GeelyVehicle951", z20Addr, ""));
        assertFalse(LynkKeyLink.matchesAdvertisement(z20Addr, "GeelyVehicle951", z20Addr, "GeelyVehicle999"));

        assertTrue(LynkKeyLink.matchesAdvertisement(
                z20Addr, "GeelyVehicle", GenericKeyProfile.MatchMode.NAME_PREFIX, z20Addr, "GeelyVehicle951"));
        assertFalse(LynkKeyLink.matchesAdvertisement(
                z20Addr, "GeelyVehicle", GenericKeyProfile.MatchMode.NAME_PREFIX, z20Addr, "OtherDevice"));

        assertTrue(LynkKeyLink.matchesAdvertisement(
                z20Addr, "", GenericKeyProfile.MatchMode.ADDRESS_ONLY, z20Addr, ""));
        assertTrue(LynkKeyLink.matchesAdvertisement(
                z20Addr, "", GenericKeyProfile.MatchMode.ADDRESS_ONLY, z20Addr, "UnnamedKey"));
    }

    @Test public void onlyTimedUnlockStartsThirtySecondsEarlyAndIdleWindowsPause() {
        Instant start = Instant.parse("2026-12-03T08:00:00Z");
        assertEquals(KeyRangingWindow.Phase.PAUSED, KeyRangingWindow.phase(false, false, start.minusSeconds(31), start));
        assertEquals(KeyRangingWindow.Phase.PREPARING, KeyRangingWindow.phase(false, false, start.minusSeconds(30), start));
        assertEquals(KeyRangingWindow.Phase.ACTIVE, KeyRangingWindow.phase(false, true, start, null));
        assertEquals(KeyRangingWindow.Phase.PAUSED, KeyRangingWindow.phase(false, false, start, null));
        assertEquals(KeyRangingWindow.Phase.ACTIVE, KeyRangingWindow.phase(true, false, start, null));
    }

    @Test public void optionalWakeNeedsAFreshEligibleSampleAndAnUnconnectedCar() {
        var visit = new LynkWakeVisit();
        assertFalse(visit.observe(false, false, -80, 10_000, 10_000));
        assertFalse(visit.observe(true, true, -80, 11_000, 11_000));
        assertFalse(visit.observe(true, false, -105, 12_000, 12_000));
        assertFalse(visit.observe(true, false, -80, 13_000, 20_000));
        assertFalse(visit.observe(true, false, -80, 21_000, 20_000));
        assertTrue(visit.observe(true, false, -80, 20_000, 20_000));
        assertFalse(visit.observe(true, false, -80, 20_000, 20_100));
    }

    @Test public void oneWakePerVisitAndCooldownSurvivesASettingsChange() {
        var visit = new LynkWakeVisit();
        assertTrue(visit.observe(true, false, -97, 10_000, 10_000));
        for (long at = 15_000; at <= 75_000; at += 5_000) {
            assertFalse(visit.observe(true, false, -80, at, at));
        }
        assertTrue(visit.observe(true, false, -80, 106_000, 106_000));
        visit.reset();
        assertFalse(visit.observe(true, false, -80, 108_000, 108_000));
        assertTrue(visit.observe(true, false, -80, 113_000, 113_000));
    }

    @Test public void reportsRealSampleSourceStrengthAndBandAndExpiresOldReadings() {
        var radio = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        var control = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        var choice = GalaxyUnlockProfiles.fallback(-70);
        radio.syncSettings(1, 1000);
        control.syncSettings(1, 1000);
        for (long at = 1500; at <= 4500; at += 500) {
            assertTrue(radio.recordSample(new CarTransport.Sample(ADDRESS, -90, at, at, "ble_scan"), true, true, () -> choice));
        }
        var displayed = BluetoothKeyDisplay.signal(radio, 4500, false, true, true);
        assertEquals("广播信号 · -90 dBm · 远场", displayed.label());
        assertNull(BluetoothKeyDisplay.signal(control, 4500, true, true, true));
        assertNull(control.nextProposal(4500));
        assertTrue(control.recordSample(new CarTransport.Sample(ADDRESS, -60, 4800, 4800, "connection"),
                true, true, () -> choice));
        assertTrue(BluetoothKeyDisplay.signal(control, 4800, true, true, true).label().startsWith("连接态信号 · -60 dBm"));
        assertNull(BluetoothKeyDisplay.signal(radio, 60_000, false, true, true));
        assertEquals("等待车机测距信号", BluetoothKeyDisplay.distanceStatus(radio, 60_000, true, true));
    }
}
