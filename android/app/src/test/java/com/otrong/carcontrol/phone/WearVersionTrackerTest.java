package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.Collections;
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

    @Test
    public void tracksAndClearsVelaLiteStateAcrossModesAndTransports() {
        Map<String, String> backing = new HashMap<>();
        WearVersionTracker.Store store = WearVersionTracker.mapStore(backing);

        assertFalse(WearVersionTracker.isVelaLiteActive(store, WearDeviceMode.AUTO, Set.of(), false));

        // Explicit hello.lite = true marks Vela Lite active
        assertTrue(WearVersionTracker.recordHello(store, ModuleRegistry.Wear.VELA, "0.7.5", true));
        assertTrue(WearVersionTracker.isVelaLiteActive(store, WearDeviceMode.XIAOMI_VELA, Set.of(), false));
        assertTrue(WearVersionTracker.isVelaLiteActive(store, WearDeviceMode.AUTO, Set.of(), false));
        assertFalse(WearVersionTracker.isVelaLiteActive(store, WearDeviceMode.ANDROID_WATCH, Set.of(), false));
        assertFalse(WearVersionTracker.isVelaLiteActive(store, WearDeviceMode.BLUEOS, Set.of(), false));
        assertFalse(WearVersionTracker.isVelaLiteActive(store, WearDeviceMode.ZEPP_OS, Set.of(), false));

        // In AUTO mode, a live SPP watch session suppresses Vela Lite hint
        assertFalse(WearVersionTracker.isVelaLiteActive(
                store, WearDeviceMode.AUTO, EnumSet.of(ModuleRegistry.Wear.SPP), false));

        // Reinstalling Full RPK on Watch S4 clears Lite flag when status with themeSync arrives
        assertTrue(WearVersionTracker.markVelaLite(store, false));
        assertFalse(WearVersionTracker.isVelaLiteActive(store, WearDeviceMode.XIAOMI_VELA, Set.of(), false));

        // Regression FB-261225-L2SL: a 0.8.0+ Full Vela watch (e.g. REDMI Watch 6 v0.9.5 lite=false)
        // immediately clears any stale persisted KEY_VELA_LITE directly on hello, while legacy <=0.7.8
        // hello without explicit lite flag defers clearing until status with themeSync arrives.
        assertTrue(WearVersionTracker.markVelaLite(store, true));
        assertTrue(WearVersionTracker.isVelaLiteActive(store, WearDeviceMode.XIAOMI_VELA, Set.of(), false));
        assertTrue(WearVersionTracker.recordHello(store, ModuleRegistry.Wear.VELA, "0.7.8", false));
        assertTrue(WearVersionTracker.isVelaLiteActive(store, WearDeviceMode.XIAOMI_VELA, Set.of(), false));
        assertTrue(WearVersionTracker.recordHello(store, ModuleRegistry.Wear.VELA, "0.9.5", false));
        assertFalse(WearVersionTracker.isVelaLiteActive(store, WearDeviceMode.XIAOMI_VELA, Set.of(), false));
    }

    @Test
    public void tracksAndClearsBlueOsLiteAcrossUpgradeAndTargetRebind() {
        Map<String, String> backing = new HashMap<>();
        WearVersionTracker.Store store = WearVersionTracker.mapStore(backing);

        assertFalse(WearVersionTracker.isBlueOsLiteActive(store, WearDeviceMode.BLUEOS, true));
        assertTrue(WearVersionTracker.recordHello(store, ModuleRegistry.Wear.BLUEOS_BLE, "0.7.6", true));
        assertTrue(WearVersionTracker.isBlueOsLiteActive(store, WearDeviceMode.BLUEOS, true));
        assertFalse(WearVersionTracker.isBlueOsLiteActive(store, WearDeviceMode.BLUEOS, false));
        assertFalse(WearVersionTracker.isBlueOsLiteActive(store, WearDeviceMode.XIAOMI_VELA, true));

        // Reinstalling Standard BlueOS RPK clears Lite flag on next hello
        assertTrue(WearVersionTracker.recordHello(store, ModuleRegistry.Wear.BLUEOS_BLE, "0.7.6", false));
        assertFalse(WearVersionTracker.isBlueOsLiteActive(store, WearDeviceMode.BLUEOS, true));

        // Target MAC rebind also clears Lite flag
        assertTrue(WearVersionTracker.recordHello(store, ModuleRegistry.Wear.BLUEOS_BLE, "0.7.6", true));
        assertTrue(WearVersionTracker.clearBlueOsIfTargetChanged(
                store, "AA:BB:CC:DD:EE:11", "AA:BB:CC:DD:EE:22"));
        assertFalse(WearVersionTracker.isBlueOsLiteActive(store, WearDeviceMode.BLUEOS, true));
    }

    @Test
    public void tracksPendingInstallerFlashClearsOnRealHandshakeAndGatesSingleAutoLaunch() {
        Map<String, String> backing = new HashMap<>();
        WearVersionTracker.Store store = WearVersionTracker.mapStore(backing);

        // Previous handshake was v0.7.8 at T=1000
        assertTrue(WearVersionTracker.recordHello(store, ModuleRegistry.Wear.VELA, "0.7.8", false, 1000L));

        // Installer flashes v0.8.0 Lite at T=2000; user hasn't opened wrist app yet
        assertTrue(WearVersionTracker.recordPendingInstall(
                store, ModuleRegistry.Wear.VELA, "0.8.0", true, "小米手环 9", 2000L));
        // Duplicate sync with same timestamp is idempotent
        assertFalse(WearVersionTracker.recordPendingInstall(
                store, ModuleRegistry.Wear.VELA, "0.8.0", true, "小米手环 9", 2000L));

        WearVersionTracker.Snapshot pendingSnap = WearVersionTracker.resolve(
                store, WearDeviceMode.AUTO, Set.of(), false, false);
        assertEquals("0.7.8", pendingSnap.version());
        assertEquals("0.8.0", pendingSnap.pendingInstalledVersion());
        assertEquals("小米手环 9", pendingSnap.pendingDeviceLabel());
        assertTrue(pendingSnap.hasPendingInstall());
        assertEquals("0.8.0", pendingSnap.effectiveVersion());
        assertFalse(pendingSnap.liveConnected());
        assertTrue(WearVersionTracker.isVelaLiteActive(store, WearDeviceMode.AUTO, Set.of(), false));

        // Auto-launch gate fires exactly once for T=2000
        assertTrue(WearVersionTracker.consumeAutoLaunchPendingVela(store));
        assertFalse(WearVersionTracker.consumeAutoLaunchPendingVela(store));

        // Now user opens wrist app (or remote launch succeeds) and sends real hello at T=3000
        assertTrue(WearVersionTracker.recordHello(store, ModuleRegistry.Wear.VELA, "0.8.0", true, 3000L));
        WearVersionTracker.Snapshot confirmedSnap = WearVersionTracker.resolve(
                store, WearDeviceMode.AUTO, EnumSet.of(ModuleRegistry.Wear.VELA), false, false);
        assertEquals("0.8.0", confirmedSnap.version());
        assertEquals("", confirmedSnap.pendingInstalledVersion());
        assertFalse(confirmedSnap.hasPendingInstall());
        assertEquals("0.8.0", confirmedSnap.effectiveVersion());
        assertTrue(confirmedSnap.liveConnected());

        // Subsequent ContentProvider re-read of the older T=2000 installer record must not resurrect pending state
        assertFalse(WearVersionTracker.recordPendingInstall(
                store, ModuleRegistry.Wear.VELA, "0.8.0", true, "小米手环 9", 2000L));
        assertFalse(WearVersionTracker.recordPendingInstall(
                store, ModuleRegistry.Wear.VELA, "0.7.9", true, "小米手环 9", 2500L));
    }

    @Test
    public void firstTimePendingInstallResolvesCleanlyBeforeAnyHandshake() {
        Map<String, String> backing = new HashMap<>();
        WearVersionTracker.Store store = WearVersionTracker.mapStore(backing);

        assertTrue(WearVersionTracker.recordPendingInstall(
                store, ModuleRegistry.Wear.SPP, "0.8.2", false, "小米 Watch S4 Sport", 5000L));
        WearVersionTracker.Snapshot watchPending = WearVersionTracker.resolve(
                store, WearDeviceMode.AUTO, Set.of(), false, false);
        assertEquals("", watchPending.version());
        assertEquals("0.8.2", watchPending.pendingInstalledVersion());
        assertEquals(WearVersionTracker.LABEL_ANDROID_WATCH, watchPending.channelLabel());
        assertTrue(watchPending.hasPendingInstall());
        assertEquals("0.8.2", watchPending.effectiveVersion());
    }

    @Test
    public void ignoresAndClearsUnsupportedRedmiWatch4PendingInstallReceipts() {
        Map<String, String> backing = new HashMap<String, String>();
        WearVersionTracker.Store store = WearVersionTracker.mapStore(backing);

        assertTrue(WearVersionTracker.recordPendingInstall(
                store, ModuleRegistry.Wear.VELA, "1.1.0", false, "REDMI Watch 5", 2000L));
        assertTrue(WearVersionTracker.resolve(
                store, WearDeviceMode.XIAOMI_VELA, Collections.<ModuleRegistry.Wear>emptySet(), false, false)
                .hasPendingInstall());

        // Recording a Redmi Watch 4 receipt clears pending Vela state instead of sticking in "待打开"
        assertTrue(WearVersionTracker.recordPendingInstall(
                store, ModuleRegistry.Wear.VELA, "1.1.0", false, "REDMI Watch 4", 3000L));
        WearVersionTracker.Snapshot cleared = WearVersionTracker.resolve(
                store, WearDeviceMode.XIAOMI_VELA, Collections.<ModuleRegistry.Wear>emptySet(), false, false);
        assertFalse(cleared.hasPendingInstall());
        assertEquals("", cleared.effectiveVersion());

        // Legacy persisted SharedPreferences with REDMI Watch 4 also suppresses hasPendingInstall & auto-launch
        store.put(WearVersionTracker.KEY_PENDING_VERSION_VELA, "1.1.0");
        store.put(WearVersionTracker.KEY_PENDING_AT_VELA, "4000");
        store.put(WearVersionTracker.KEY_PENDING_DEVICE_VELA, "Redmi Watch 4 32DA");
        WearVersionTracker.Snapshot legacySnap = WearVersionTracker.resolve(
                store, WearDeviceMode.XIAOMI_VELA, Collections.<ModuleRegistry.Wear>emptySet(), false, false);
        assertFalse(legacySnap.hasPendingInstall());
        assertEquals("", legacySnap.effectiveVersion());
        assertEquals("Redmi Watch 4 32DA", legacySnap.pendingDeviceLabel());
        assertFalse(WearVersionTracker.consumeAutoLaunchPendingVela(store));
    }

    @Test
    public void tracksAndClearsHuaweiWearEngineHandshakeVersionIndependently() {
        Map<String, String> backing = new HashMap<String, String>();
        WearVersionTracker.Store store = WearVersionTracker.mapStore(backing);

        assertTrue(WearVersionTracker.recordHello(store, ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE, "0.1.0", false, "round", 8000L));
        assertEquals("round", WearVersionTracker.resolveRememberedScreenForm(
                store, WearDeviceMode.HUAWEI, Collections.emptySet(), false, false));
        assertEquals("8000", store.get(WearVersionTracker.KEY_HELLO_AT_HUAWEI));
        WearVersionTracker.Snapshot hwLive = WearVersionTracker.resolve(
                store, WearDeviceMode.HUAWEI, EnumSet.of(ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE), false, false, false);
        assertEquals("0.1.0", hwLive.version());
        assertEquals(WearVersionTracker.LABEL_HUAWEI, hwLive.channelLabel());
        assertTrue(hwLive.liveConnected());

        assertTrue(WearVersionTracker.clearHuaweiVersion(store));
        assertEquals("", store.get(WearVersionTracker.KEY_SCREEN_HUAWEI));
        assertEquals("", store.get(WearVersionTracker.KEY_HELLO_AT_HUAWEI));
        WearVersionTracker.Snapshot cleared = WearVersionTracker.resolve(
                store, WearDeviceMode.HUAWEI, Collections.<ModuleRegistry.Wear>emptySet(), false, false, false);
        assertEquals("", cleared.version());
        assertFalse(cleared.liveConnected());
    }
}
