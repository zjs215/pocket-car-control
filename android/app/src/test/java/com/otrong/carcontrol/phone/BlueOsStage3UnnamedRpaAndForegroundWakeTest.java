package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Stage S3 unit tests (strictly Java 8 compatible) covering:
 * 1. Third-party ROM (Xiaomi HyperOS / OPPO ColorOS / Honor MagicOS / Pixel) unnamed connected BLE
 *    RPA candidate extraction, strict exclusion of all Car Bluetooth Key & Car Audio MACs, cooldown
 *    and round-robin probing, and strictly gated single-peer interactive GATT cache refresh;
 * 2. Long-idle unlocked-phone (~2-minute) GATT cache self-heal with zero screen-off refreshes;
 * 3. Debounced host UI foreground entry wake when returning to Pocket Car Control on an unlocked phone.
 */
public final class BlueOsStage3UnnamedRpaAndForegroundWakeTest {

    @Test
    public void extractsAllConfiguredCarKeyAndCarAudioMacsWhileIgnoringBlueOsAndLogPreferences() {
        Map<String, Object> prefs = new LinkedHashMap<String, Object>();
        prefs.put("genericKey.address", "aa:11:22:33:44:55");
        prefs.put("genericKey.confirmedAddresses", new HashSet<String>(Arrays.asList(
                "bb:11:22:33:44:55",
                "DEEPAL_BLE|cc:11:22:33:44:55"
        )));
        prefs.put("genericKey.carAudioAddress", "dd:11:22:33:44:55");
        prefs.put("lynkKeyAddress", "ee:11:22:33:44:55");
        prefs.put("lynkKeyCarAudioAddress", "ff:11:22:33:44:55");
        prefs.put("galaxyProximity.device", "12:34:56:78:9a:bc");
        prefs.put("vehicleProfile.v2.byd_1", "{\"keyMac\":\"21:43:65:87:a9:cb\",\"audio\":\"31:41:59:26:53:58\"}");
        // Must NOT treat BlueOS watch MACs or diagnostic event logs as excluded car peripherals
        prefs.put(BlueOsWatchLink.PREF_ADDRESS, "C4:12:34:56:CD:03");
        prefs.put(BlueOsWatchLink.PREF_BLE_ADDRESS, "6A:99:88:77:66:55");
        prefs.put("uiEvents", "99:88:77:66:55:44");
        prefs.put("exitDiag.last", "88:77:66:55:44:33");

        Set<String> excluded = BlueOsCoexistencePolicy.extractExcludedMacAddressesFromPreferences(prefs);

        assertTrue(excluded.contains("AA:11:22:33:44:55"));
        assertTrue(excluded.contains("BB:11:22:33:44:55"));
        assertTrue(excluded.contains("CC:11:22:33:44:55"));
        assertTrue(excluded.contains("DD:11:22:33:44:55"));
        assertTrue(excluded.contains("EE:11:22:33:44:55"));
        assertTrue(excluded.contains("FF:11:22:33:44:55"));
        assertTrue(excluded.contains("12:34:56:78:9A:BC"));
        assertTrue(excluded.contains("21:43:65:87:A9:CB"));
        assertTrue(excluded.contains("31:41:59:26:53:58"));

        assertFalse(excluded.contains("C4:12:34:56:CD:03"));
        assertFalse(excluded.contains("6A:99:88:77:66:55"));
        assertFalse(excluded.contains("99:88:77:66:55:44"));
        assertFalse(excluded.contains("88:77:66:55:44:33"));
    }

    @Test
    public void unnamedConnectedBlePeerFilterExcludesCarKeysBondedPeripheralsClassicLinksAndNamedNonWatchPeers() {
        String boundClassic = "C4:12:34:56:CD:03";
        String staleCachedRpa = "5A:00:00:00:00:01";
        String carKeyMac = "AA:BB:CC:11:22:33";
        String bondedEarbudsMac = "11:22:33:44:55:66";
        String duplicateHalfNamedSensor = "77:88:99:AA:BB:CC";
        String unnamedVivoHealthWatchRpa = "6a:91:ab:cd:ef:12";
        String secondUnnamedBlePeer = "7b:10:20:30:40:50";

        Set<String> excluded = new HashSet<String>(Arrays.asList(
                carKeyMac,
                bondedEarbudsMac
        ));

        List<BlueOsCoexistencePolicy.ConnectedBlePeer> connectedPeers = Arrays.asList(
                // Bound classic BR/EDR link -> excluded
                new BlueOsCoexistencePolicy.ConnectedBlePeer(boundClassic, "", false),
                // Configured Car Bluetooth Key connected with null device name -> MUST be excluded
                new BlueOsCoexistencePolicy.ConnectedBlePeer(carKeyMac, "", true),
                // System-bonded wireless earbuds connected with empty BLE name -> MUST be excluded
                new BlueOsCoexistencePolicy.ConnectedBlePeer(bondedEarbudsMac, "", true),
                // Duplicate GATT + GATT_SERVER entries where one profile reports non-watch name -> MUST be excluded
                new BlueOsCoexistencePolicy.ConnectedBlePeer(duplicateHalfNamedSensor, "", true),
                new BlueOsCoexistencePolicy.ConnectedBlePeer(duplicateHalfNamedSensor, "CGM_Sensor_X1", true),
                // Eligible unnamed BLE RPAs (e.g. vivo Health unbonded LE link on Xiaomi / OPPO / Honor ROM)
                new BlueOsCoexistencePolicy.ConnectedBlePeer(unnamedVivoHealthWatchRpa, "", true),
                new BlueOsCoexistencePolicy.ConnectedBlePeer("6A:91:AB:CD:EF:12", null, true),
                new BlueOsCoexistencePolicy.ConnectedBlePeer(secondUnnamedBlePeer, "   ", true)
        );

        List<String> candidates = BlueOsCoexistencePolicy.collectUnnamedConnectedBleCandidates(
                boundClassic, staleCachedRpa, "vivo WATCH 6 C5F", connectedPeers, excluded);

        assertEquals(Arrays.asList("6A:91:AB:CD:EF:12", "7B:10:20:30:40:50"), candidates);

        // Round-robin and probe-miss cooldown selection
        Map<String, Long> cooldowns = new HashMap<String, Long>();
        assertEquals("6A:91:AB:CD:EF:12",
                BlueOsCoexistencePolicy.selectUnnamedBleProbeCandidate(candidates, cooldowns, 10_000L, 0));
        assertEquals("7B:10:20:30:40:50",
                BlueOsCoexistencePolicy.selectUnnamedBleProbeCandidate(candidates, cooldowns, 10_000L, 1));

        // Put first candidate on 15s interactive cooldown -> automatically selects second candidate
        cooldowns.put("6A:91:AB:CD:EF:12", 25_000L);
        assertEquals("7B:10:20:30:40:50",
                BlueOsCoexistencePolicy.selectUnnamedBleProbeCandidate(candidates, cooldowns, 12_000L, 0));

        // Both on cooldown -> returns "" immediately so normal bound / active BLE scan runs without delay
        cooldowns.put("7B:10:20:30:40:50", 25_000L);
        assertEquals("",
                BlueOsCoexistencePolicy.selectUnnamedBleProbeCandidate(candidates, cooldowns, 20_000L, 0));

        // Cooldown expired -> candidate becomes eligible again
        assertEquals("6A:91:AB:CD:EF:12",
                BlueOsCoexistencePolicy.selectUnnamedBleProbeCandidate(candidates, cooldowns, 25_000L, 0));
    }

    @Test
    public void gatesUnnamedPeerGattCacheRefreshStrictlyToSingleCandidateInteractiveWindow() {
        assertEquals(15_000L, BlueOsCoexistencePolicy.unnamedPeerProbeCooldownMs(true));
        assertEquals(60_000L, BlueOsCoexistencePolicy.unnamedPeerProbeCooldownMs(false));

        assertTrue(BlueOsCoexistencePolicy.isUnnamedPeerRefreshOnCooldown(30_000L, 10_000L));
        assertFalse(BlueOsCoexistencePolicy.isUnnamedPeerRefreshOnCooldown(55_000L, 10_000L));

        // Single unnamed candidate + interactive screen + no active cooldown -> allowed on initial misses (0, 1)
        assertTrue(BlueOsCoexistencePolicy.shouldAllowUnnamedPeerGattRefresh(false, 1, false, true, 0));
        assertTrue(BlueOsCoexistencePolicy.shouldAllowUnnamedPeerGattRefresh(false, 1, false, true, 1));

        // Quiet window on misses 2..3, then gentle periodic self-heal at miss 4
        assertFalse(BlueOsCoexistencePolicy.shouldAllowUnnamedPeerGattRefresh(false, 1, false, true, 2));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowUnnamedPeerGattRefresh(false, 1, false, true, 3));
        assertTrue(BlueOsCoexistencePolicy.shouldAllowUnnamedPeerGattRefresh(false, 1, false, true, 4));

        // NEVER refresh unnamed peers when screen is off, >1 unnamed peers exist, already refreshed, or on 45s cooldown
        assertFalse(BlueOsCoexistencePolicy.shouldAllowUnnamedPeerGattRefresh(false, 1, false, false, 0));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowUnnamedPeerGattRefresh(false, 2, false, true, 0));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowUnnamedPeerGattRefresh(true, 1, false, true, 0));
        assertFalse(BlueOsCoexistencePolicy.shouldAllowUnnamedPeerGattRefresh(false, 1, true, true, 0));
    }

    @Test
    public void debouncesHostUiForegroundEntryWakeOnAlreadyUnlockedPhone() {
        // Returning to Pocket Car Control while disconnected & idle triggers immediate reconnect wake
        assertTrue(BlueOsCoexistencePolicy.shouldTriggerForegroundEntryWake(
                true, true, false, false, false, 10_000L, 0L));

        // Duplicate onResume / ActivityLifecycleCallbacks within 3s debounce window is coalesced cleanly
        assertFalse(BlueOsCoexistencePolicy.shouldTriggerForegroundEntryWake(
                true, true, false, false, false, 11_500L, 10_000L));
        assertTrue(BlueOsCoexistencePolicy.shouldTriggerForegroundEntryWake(
                true, true, false, false, false, 13_000L, 10_000L));

        // Never interrupts an already-connected session, in-flight GATT dial, or active 5s connect scan
        assertFalse(BlueOsCoexistencePolicy.shouldTriggerForegroundEntryWake(
                true, true, true, false, false, 20_000L, 0L));
        assertFalse(BlueOsCoexistencePolicy.shouldTriggerForegroundEntryWake(
                true, true, false, true, false, 20_000L, 0L));
        assertFalse(BlueOsCoexistencePolicy.shouldTriggerForegroundEntryWake(
                true, true, false, false, true, 20_000L, 0L));
        assertFalse(BlueOsCoexistencePolicy.shouldTriggerForegroundEntryWake(
                false, true, false, false, false, 20_000L, 0L));
        assertFalse(BlueOsCoexistencePolicy.shouldTriggerForegroundEntryWake(
                true, false, false, false, false, 20_000L, 0L));
    }
}
