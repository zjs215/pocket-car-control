package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WearVersionTrackerTest {

    @Test
    public void recordsAndResolvesExplicitDeviceModes() {
        Map<String, String> backing = new HashMap<>();
        WearVersionTracker.Store store = WearVersionTracker.mapStore(backing);

        assertTrue(WearVersionTracker.recordHello(store, ModuleRegistry.Wear.VELA, "0.6.16"));
        assertFalse("duplicate hello version should not flag state change",
                WearVersionTracker.recordHello(store, ModuleRegistry.Wear.VELA, "0.6.16"));
        assertTrue(WearVersionTracker.recordHello(store, ModuleRegistry.Wear.SPP, "0.6.15"));
        assertTrue(WearVersionTracker.recordHello(store, ModuleRegistry.Wear.BLUEOS_BLE, "0.6.17"));
        assertTrue(WearVersionTracker.recordHello(store, ModuleRegistry.Wear.ZEPP_LOOPBACK, "0.1.0"));

        WearVersionTracker.Snapshot vela = WearVersionTracker.resolve(
                store, WearDeviceMode.XIAOMI_VELA, Set.of(), false, false);
        assertEquals("0.6.16", vela.version());
        assertEquals(WearVersionTracker.LABEL_VELA, vela.channelLabel());
        assertFalse(vela.blueOsLegacySeen());

        WearVersionTracker.Snapshot watch = WearVersionTracker.resolve(
                store, WearDeviceMode.ANDROID_WATCH, Set.of(), false, false);
        assertEquals("0.6.15", watch.version());
        assertEquals(WearVersionTracker.LABEL_ANDROID_WATCH, watch.channelLabel());

        WearVersionTracker.Snapshot unboundBlueOs = WearVersionTracker.resolve(
                store, WearDeviceMode.BLUEOS, Set.of(), false, false);
        assertEquals("", unboundBlueOs.version());

        WearVersionTracker.Snapshot boundBlueOs = WearVersionTracker.resolve(
                store, WearDeviceMode.BLUEOS, Set.of(), true, false);
        assertEquals("0.6.17", boundBlueOs.version());
        assertEquals(WearVersionTracker.LABEL_BLUEOS, boundBlueOs.channelLabel());
        assertFalse(boundBlueOs.blueOsLegacySeen());

        WearVersionTracker.Snapshot unpairedZepp = WearVersionTracker.resolve(
                store, WearDeviceMode.ZEPP_OS, Set.of(), false, false, false);
        assertEquals("", unpairedZepp.version());
        assertEquals(WearVersionTracker.LABEL_ZEPP, unpairedZepp.channelLabel());

        WearVersionTracker.Snapshot pairedZepp = WearVersionTracker.resolve(
                store, WearDeviceMode.ZEPP_OS, Set.of(), false, true, false);
        assertEquals("0.1.0", pairedZepp.version());
        assertEquals(WearVersionTracker.LABEL_ZEPP, pairedZepp.channelLabel());

        assertTrue(WearVersionTracker.clearZeppVersion(store));
        assertEquals("", WearVersionTracker.resolve(
                store, WearDeviceMode.ZEPP_OS, Set.of(), false, true, false).version());
    }

    @Test
    public void autoModePrioritizesLiveSessionThenLastHandshakeTransport() {
        Map<String, String> backing = new HashMap<>();
        WearVersionTracker.Store store = WearVersionTracker.mapStore(backing);

        WearVersionTracker.recordHello(store, ModuleRegistry.Wear.VELA, "0.6.14");
        WearVersionTracker.recordHello(store, ModuleRegistry.Wear.SPP, "0.6.16");

        // Offline: SPP sent hello most recently
        WearVersionTracker.Snapshot lastWasSpp = WearVersionTracker.resolve(
                store, WearDeviceMode.AUTO, Set.of(), false, false);
        assertEquals("0.6.16", lastWasSpp.version());
        assertEquals(WearVersionTracker.LABEL_ANDROID_WATCH, lastWasSpp.channelLabel());

        // Live VELA session overrides offline history
        WearVersionTracker.Snapshot liveVela = WearVersionTracker.resolve(
                store, WearDeviceMode.AUTO, EnumSet.of(ModuleRegistry.Wear.VELA), false, true);
        assertEquals("0.6.14", liveVela.version());
        assertEquals(WearVersionTracker.LABEL_VELA, liveVela.channelLabel());
    }

    @Test
    public void blueOsLegacyHelloAndRebindCleanup() {
        Map<String, String> backing = new HashMap<>();
        WearVersionTracker.Store store = WearVersionTracker.mapStore(backing);

        // Pre-unification BlueOS watch sends hello without bandApp
        assertTrue(WearVersionTracker.recordHello(store, ModuleRegistry.Wear.BLUEOS_BLE, ""));
        WearVersionTracker.Snapshot legacy = WearVersionTracker.resolve(
                store, WearDeviceMode.BLUEOS, Set.of(), true, false);
        assertEquals("", legacy.version());
        assertTrue(legacy.blueOsLegacySeen());

        // Watch upgrades to unified wear-v0.6.17 and sends bandApp
        assertTrue(WearVersionTracker.recordHello(store, ModuleRegistry.Wear.BLUEOS_BLE, "0.6.17"));
        WearVersionTracker.Snapshot upgraded = WearVersionTracker.resolve(
                store, WearDeviceMode.BLUEOS, Set.of(), true, false);
        assertEquals("0.6.17", upgraded.version());
        assertFalse(upgraded.blueOsLegacySeen());

        // Same MAC address (case-insensitive) preserves cached version
        assertFalse(WearVersionTracker.clearBlueOsIfTargetChanged(
                store, "aa:bb:cc:dd:ee:01", "AA:BB:CC:DD:EE:01"));
        assertEquals("0.6.17", WearVersionTracker.resolve(
                store, WearDeviceMode.BLUEOS, Set.of(), true, false).version());

        // Rebinding to another watch or clearing target purges cached BlueOS version
        assertTrue(WearVersionTracker.clearBlueOsIfTargetChanged(
                store, "AA:BB:CC:DD:EE:01", "AA:BB:CC:DD:EE:02"));
        WearVersionTracker.Snapshot cleared = WearVersionTracker.resolve(
                store, WearDeviceMode.BLUEOS, Set.of(), true, false);
        assertEquals("", cleared.version());
        assertFalse(cleared.blueOsLegacySeen());
    }

    @Test
    public void ignoresMalformedVersionStrings() {
        Map<String, String> backing = new HashMap<>();
        WearVersionTracker.Store store = WearVersionTracker.mapStore(backing);

        WearVersionTracker.recordHello(store, ModuleRegistry.Wear.VELA, "0.6.15");
        WearVersionTracker.recordHello(store, ModuleRegistry.Wear.VELA, "invalid-version");
        assertEquals("0.6.15", WearVersionTracker.resolve(
                store, WearDeviceMode.XIAOMI_VELA, Set.of(), false, false).version());
    }
}
