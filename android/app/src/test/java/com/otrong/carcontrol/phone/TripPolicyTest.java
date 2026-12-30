package com.otrong.carcontrol.phone;

import org.junit.Test;

import static com.otrong.carcontrol.phone.TripPolicy.Route.*;
import static org.junit.Assert.*;

public class TripPolicyTest {
    @Test public void networkModesKeepLegacyPreferencesAndNeverEscalateConflicts() {
        assertEquals(TripPolicy.NetworkMode.OFF, TripPolicy.NetworkMode.from(false, false));
        assertEquals(TripPolicy.NetworkMode.SMART, TripPolicy.NetworkMode.from(true, false));
        assertEquals(TripPolicy.NetworkMode.STRONG, TripPolicy.NetworkMode.from(false, true));
        assertEquals(TripPolicy.NetworkMode.SMART, TripPolicy.NetworkMode.from(true, true));
    }

    @Test public void weakWifiWithNoConfirmedBackupDoesNothing() {
        for (int m = 0; m < 64; m++) {
            TripPolicy.Network n = new TripPolicy.Network((m & 1) != 0, (m & 2) != 0, (m & 4) != 0,
                    (m & 8) != 0, (m & 16) != 0, (m & 32) != 0);
            for (int flags = 0; flags < 4; flags++) {
                boolean prefer = (flags & 1) != 0, disconnect = (flags & 2) != 0;
                var route = TripPolicy.route(n, prefer, disconnect);
                if (!n.defaultWifi() || !n.cellReady() || n.vpnOrRestricted()) assertEquals(KEEP, route);
                if (route == WIFI_OFF) {
                    assertTrue(n.weak() && n.knownWifi() && n.safeToDisconnect());
                    assertTrue(!prefer && disconnect);
                }
                if (route == CELL) assertTrue(prefer && n.weak());
            }
        }
    }

    @Test public void higherPriorityNetworkIsNotEscalated() {
        var weak = new TripPolicy.Network(true, true, false, true, true, true);
        assertEquals(CELL, TripPolicy.route(weak, true, true));
        assertEquals(WIFI_OFF, TripPolicy.route(weak, false, true));
        assertEquals(KEEP, TripPolicy.route(weak, false, false));
    }

    @Test public void preferencePreservesOtherAppsAndConcurrentEdits() {
        assertEquals("10011", TripPolicy.changeUid(null, 10011, true));
        String original = "10032;10025";
        String added = TripPolicy.changeUid(original, 10011, true);
        assertEquals(original + ";10011", added);
        assertEquals(added, TripPolicy.changeUid(added, 10011, true));
        assertEquals(original + ";10099", TripPolicy.changeUid(added + ";10099", 10011, false));
        assertEquals(original, TripPolicy.changeUid(original, 10011, false));
        assertEquals("", TripPolicy.changeUid("10011", 10011, false));
    }

    @Test public void rejectUnknownFormatsAndCrossUserIds() {
        for (String malformed : new String[]{"10003,10004", "a", "10001;;10020", "-1", ";10001", " 10003"})
            assertThrows(IllegalArgumentException.class, () -> TripPolicy.changeUid(malformed, 10010, true));
        for (int uid : new int[]{-1, 0, 2000, 9999, 20000, 110001})
            assertThrows(IllegalArgumentException.class, () -> TripPolicy.changeUid("", uid, true));
    }

    @Test public void approachOnlyAfterSameSourceFreshRiseWithCooldown() {
        var p = new TripPolicy.Approach();
        assertFalse(p.sample("acl", -86, -75, 1000, 1000, true));
        assertFalse(p.sample("ble", -76, -75, 1800, 1800, true));
        assertFalse(p.sample("ble", -85, -75, 2000, 2000, true));
        assertTrue(p.sample("ble", -78, -75, 2600, 2600, true));
        assertFalse(p.sample("ble", -86, -75, 3500, 3500, true));
        assertFalse(p.sample("ble", -72, -75, 4500, 4500, true));
        assertFalse(p.sample("ble", -87, -75, 50000, 50000, true));
        assertTrue(p.sample("ble", -74, -75, 51000, 51000, true));
    }

    @Test public void staleSignalSingleSpikeColdNearAndSuppressionDoNotPrepare() {
        var p = new TripPolicy.Approach();
        for (int i = 1; i < 8; i++) assertFalse(p.sample("a", -73, -75, i * 1000, i * 1000, true));
        assertFalse(p.sample("a", -88, -75, 8000, 8000, true));
        assertFalse(p.sample("a", -73, -75, 8100, 8100, true));
        assertFalse(p.sample("a", -73, -75, 9000, 9000, false));
        assertFalse(p.sample("a", -73, -75, 9600, 9600, true));
        assertFalse(p.sample("a", -88, -75, 9000, 12000, true));
        assertFalse(p.sample("a", -73, -75, 13000, 13000, true));
    }

    @Test public void onlyUnlockedManualRequestsUseQuietMode() {
        assertTrue(TripPolicy.quiet(true,true,true,false,true,false,true));
        assertFalse(TripPolicy.quiet(true,false,true,false,true,false,true));
        assertFalse(TripPolicy.quiet(true,true,true,true,true,false,true));
        assertFalse(TripPolicy.quiet(true,true,true,false,true,true,true));
        assertFalse(TripPolicy.quiet(true,true,false,false,true,false,true));
        assertFalse(TripPolicy.quiet(true,true,true,false,true,false,false));
        assertFalse(TripPolicy.quiet(true,true,true,false,false,false,true));
    }
}
