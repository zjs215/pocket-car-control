package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit & source-guard regression suite for Phase 1 Multi-Vehicle Proximity Key
 * Standby Auto-Return ({@link MultiVehicleKeyStandbyRouter} & {@link StandbyKeyMonitorService}).
 */
public final class MultiVehicleKeyStandbyRouterTest {

    private static final String PACK_SHA_BYD =
            "1111111111111111111111111111111111111111111111111111111111111111";
    private static final String PACK_SHA_NINEBOT =
            "2222222222222222222222222222222222222222222222222222222222222222";
    private static final String PACK_SHA_AITO =
            "3333333333333333333333333333333333333333333333333333333333333333";
    private static final String PACK_SHA_CHANGAN =
            "4444444444444444444444444444444444444444444444444444444444444444";

    @Test
    public void fourWheelPlusTwoWheelScooterAutoReturnsOnTwoBleFramesAndHandsOffSeedOnce() throws Exception {
        TestEnv env = new TestEnv();
        BrandConfig byd = env.loadExternalBrand("byd-v3.json", "byd.json", PACK_SHA_BYD);
        BrandConfig ninebot = env.loadExternalBrand("ninebot.json", "ninebot.json", PACK_SHA_NINEBOT);
        assertTrue(ninebot.isTwoWheel());

        long nowWall = 1_735_600_000_000L;
        env.modules.selectBrand(byd, false);
        VehicleProfile carByd = env.store.ensureVehicleForBrand(byd, false, nowWall);
        env.armAndEnableGenericKey(
                carByd, byd, PACK_SHA_BYD, 301,
                "AA:BB:CC:DD:EE:01", "BYD_BLE_KEY", "11:22:33:44:55:66", -75, false, nowWall + 10L);

        // Add Ninebot two-wheeler and switch active cockpit to Ninebot (simulating checking scooter battery).
        VehicleProfile scooter = env.store.createVehicle(ninebot, "九号电驴", 402, false, nowWall + 20L);
        env.store.switchVehicle(scooter.vehicleId(), env.modules, byd, ninebot, true, "", nowWall + 30L);
        assertEquals(scooter.vehicleId(), env.store.activeVehicleId());

        List<MultiVehicleKeyStandbyRouter.StandbyCandidate> standby =
                MultiVehicleKeyStandbyRouter.resolveStandbyCandidates(
                        env.prefs, env.store, env.brandLookup(), false, true);
        assertEquals(1, standby.size());
        MultiVehicleKeyStandbyRouter.StandbyCandidate bydCand = standby.get(0);
        assertEquals(carByd.vehicleId(), bydCand.vehicleId());
        assertEquals(MultiVehicleKeyStandbyRouter.EngineKind.GENERIC, bydCand.engineKind());
        assertEquals(-80, bydCand.switchThresholdDbm());
        assertTrue(bydCand.hasHardwareBleFilters());
        assertEquals("11:22:33:44:55:66", bydCand.carAudioAddress());

        Set<String> fleetAudio = MultiVehicleKeyStandbyRouter.collectAllFleetCarAudioAddresses(
                env.prefs, env.store, env.brandLookup());
        assertTrue(fleetAudio.contains("11:22:33:44:55:66"));

        MultiVehicleKeyStandbyRouter router = new MultiVehicleKeyStandbyRouter();
        MultiVehicleKeyStandbyRouter.AutoSwitchGate allowAll = new MultiVehicleKeyStandbyRouter.AutoSwitchGate() {
            @Override
            public boolean canAutoSwitch(String candidateVehicleId, boolean carAudioConnected) {
                return true;
            }
        };

        // 1. Far weak signal (-88 dBm) must be ignored.
        MultiVehicleKeyStandbyRouter.RouteDecision farDecision = router.evaluateBleFrame(
                frame("AA:BB:CC:DD:EE:01", "BYD_BLE_KEY", -88, 1_000L),
                standby, fleetAudio, MultiVehicleKeyStandbyRouter.ActiveKeyBusyState.IDLE, allowAll, 1_000L);
        assertFalse(farDecision.shouldSwitch());
        assertEquals(MultiVehicleKeyStandbyRouter.Verdict.IGNORED, farDecision.verdict());

        // 2. Car audio MAC spoofed as BLE advertisement must be rejected.
        MultiVehicleKeyStandbyRouter.RouteDecision audioSpoof = router.evaluateBleFrame(
                frame("11:22:33:44:55:66", "BYD_BLE_KEY", -65, 1_200L),
                standby, fleetAudio, MultiVehicleKeyStandbyRouter.ActiveKeyBusyState.IDLE, allowAll, 1_200L);
        assertEquals(MultiVehicleKeyStandbyRouter.Verdict.IGNORED, audioSpoof.verdict());

        // 3. First valid near-field frame (-76 dBm >= -80 dBm) accumulates without premature switching.
        MultiVehicleKeyStandbyRouter.RouteDecision firstNear = router.evaluateBleFrame(
                frame("AA:BB:CC:DD:EE:01", "BYD_BLE_KEY", -76, 2_000L),
                standby, fleetAudio, MultiVehicleKeyStandbyRouter.ActiveKeyBusyState.IDLE, allowAll, 2_000L);
        assertFalse(firstNear.shouldSwitch());
        assertEquals(MultiVehicleKeyStandbyRouter.Verdict.ACCUMULATING_APPROACH, firstNear.verdict());

        // 4. Second valid near-field frame (-73 dBm) within 4.5s confirms walk-up and triggers auto-return!
        MultiVehicleKeyStandbyRouter.RouteDecision secondNear = router.evaluateBleFrame(
                frame("AA:BB:CC:DD:EE:01", "BYD_BLE_KEY", -73, 2_600L),
                standby, fleetAudio, MultiVehicleKeyStandbyRouter.ActiveKeyBusyState.IDLE, allowAll, 2_600L);
        assertTrue(secondNear.shouldSwitch());
        assertEquals(MultiVehicleKeyStandbyRouter.Verdict.SWITCH_BY_BLE_APPROACH, secondNear.verdict());
        assertEquals(carByd.vehicleId(), secondNear.target().vehicleId());
        assertNotNull(secondNear.seedHandoff());
        assertEquals(2, secondNear.seedHandoff().samples().size());

        // 5. Mark auto-switch completed: seed handoff can be consumed exactly once by BYD service,
        //    and 15s cooldown blocks immediate bounce-back.
        router.markAutoSwitchCompleted(carByd.vehicleId(), secondNear.seedHandoff(), 2_600L);
        assertNull(router.consumeSeedForVehicle(scooter.vehicleId(), 2_700L));
        MultiVehicleKeyStandbyRouter.SeedHandoff consumed =
                router.consumeSeedForVehicle(carByd.vehicleId(), 2_750L);
        assertNotNull(consumed);
        assertEquals(2, consumed.samples().size());
        assertNull(router.consumeSeedForVehicle(carByd.vehicleId(), 2_800L));

        MultiVehicleKeyStandbyRouter.RouteDecision duringCooldown = router.evaluateBleFrame(
                frame("AA:BB:CC:DD:EE:01", "BYD_BLE_KEY", -70, 5_000L),
                standby, fleetAudio, MultiVehicleKeyStandbyRouter.ActiveKeyBusyState.IDLE, allowAll, 5_000L);
        assertEquals(MultiVehicleKeyStandbyRouter.Verdict.BLOCKED_POLICY_OR_COOLDOWN, duringCooldown.verdict());

        // 6. Reverse check: when BYD is active, two-wheeler Ninebot NEVER enters standby key candidates
        //    even if armed (Redline 5.1.3).
        env.store.switchVehicle(carByd.vehicleId(), env.modules, ninebot, byd, true, "byd:301", nowWall + 50L);
        List<MultiVehicleKeyStandbyRouter.StandbyCandidate> reverseStandby =
                MultiVehicleKeyStandbyRouter.resolveStandbyCandidates(
                        env.prefs, env.store, env.brandLookup(), false, true);
        assertTrue(reverseStandby.isEmpty());
    }

    @Test
    public void carAudioConnectionBypassesManualSwitchCooldownWhileRespectingPrimaryLockAndActiveBusy() throws Exception {
        TestEnv env = new TestEnv();
        BrandConfig byd = env.loadExternalBrand("byd-v3.json", "byd.json", PACK_SHA_BYD);
        long nowWall = 1_735_610_000_000L;

        env.modules.selectBrand(BrandConfig.GALAXY, false);
        VehicleProfile galaxyCar = env.store.ensureVehicleForBrand(BrandConfig.GALAXY, false, nowWall);
        env.armAndEnableGalaxyKey(
                galaxyCar, 101, "AA:11:22:33:44:01", "Geely_Galaxy_88", "CC:DD:EE:FF:00:11", -74, nowWall + 10L);

        VehicleProfile bydCar = env.store.createVehicle(byd, "比亚迪汉", 202, false, nowWall + 20L);
        // Switch manually to BYD at nowWall + 30L and record manual switch cooldown (5 minutes).
        env.store.switchVehicle(bydCar.vehicleId(), env.modules, BrandConfig.GALAXY, byd, true, "", nowWall + 30L);
        env.store.recordManualVehicleSwitch(bydCar.vehicleId(), nowWall + 30L);

        List<MultiVehicleKeyStandbyRouter.StandbyCandidate> standby =
                MultiVehicleKeyStandbyRouter.resolveStandbyCandidates(
                        env.prefs, env.store, env.brandLookup(), false, true);
        assertEquals(1, standby.size());
        assertEquals(galaxyCar.vehicleId(), standby.get(0).vehicleId());
        assertEquals(MultiVehicleKeyStandbyRouter.EngineKind.GALAXY, standby.get(0).engineKind());

        final long checkWall = nowWall + 60_000L; // 1 minute after manual switch (inside 5-min cooldown)
        MultiVehicleKeyStandbyRouter.AutoSwitchGate storeGate = new MultiVehicleKeyStandbyRouter.AutoSwitchGate() {
            @Override
            public boolean canAutoSwitch(String candidateVehicleId, boolean carAudioConnected) {
                return env.store.canAutoSwitchActiveVehicle(candidateVehicleId, checkWall, carAudioConnected);
            }
        };

        MultiVehicleKeyStandbyRouter router = new MultiVehicleKeyStandbyRouter();
        // 1. BLE broadcast during 5-min manual switch cooldown MUST NOT hijack focus back to Galaxy.
        MultiVehicleKeyStandbyRouter.RouteDecision bleBlocked = router.evaluateBleFrame(
                frame("AA:11:22:33:44:01", "Geely_Galaxy_88", -68, 10_000L),
                standby, Collections.<String>emptySet(),
                MultiVehicleKeyStandbyRouter.ActiveKeyBusyState.IDLE, storeGate, 10_000L);
        assertEquals(MultiVehicleKeyStandbyRouter.Verdict.BLOCKED_POLICY_OR_COOLDOWN, bleBlocked.verdict());

        // 2. If active car currently has pending departure auto-lock, even Car Audio connection is blocked!
        MultiVehicleKeyStandbyRouter.ActiveKeyBusyState lockPendingBusy =
                new MultiVehicleKeyStandbyRouter.ActiveKeyBusyState(true, false, true, false, -127, -75);
        MultiVehicleKeyStandbyRouter.RouteDecision audioBlockedByLock = router.evaluateCarAudioConnected(
                "CC:DD:EE:FF:00:11", standby, lockPendingBusy, storeGate, 11_000L);
        assertEquals(MultiVehicleKeyStandbyRouter.Verdict.BLOCKED_ACTIVE_BUSY, audioBlockedByLock.verdict());

        // 3. Once active car is idle, Car Audio ACL connection penetrates the 5-min cooldown and switches immediately!
        MultiVehicleKeyStandbyRouter.RouteDecision audioAllowed = router.evaluateCarAudioConnected(
                "CC:DD:EE:FF:00:11", standby,
                MultiVehicleKeyStandbyRouter.ActiveKeyBusyState.IDLE, storeGate, 12_000L);
        assertTrue(audioAllowed.shouldSwitch());
        assertEquals(MultiVehicleKeyStandbyRouter.Verdict.SWITCH_BY_CAR_AUDIO, audioAllowed.verdict());
        assertEquals(galaxyCar.vehicleId(), audioAllowed.target().vehicleId());

        // 4. If the owner explicitly locked BYD as primary vehicle (primaryLocked=true), Car Audio also respects lock.
        env.store.setPrimaryLocked(bydCar.vehicleId(), true, checkWall);
        MultiVehicleKeyStandbyRouter.RouteDecision lockedBlocked = router.evaluateCarAudioConnected(
                "CC:DD:EE:FF:00:11", standby,
                MultiVehicleKeyStandbyRouter.ActiveKeyBusyState.IDLE, storeGate, 13_000L);
        assertFalse(lockedBlocked.shouldSwitch());
        assertEquals(MultiVehicleKeyStandbyRouter.Verdict.BLOCKED_POLICY_OR_COOLDOWN, lockedBlocked.verdict());
    }

    @Test
    public void adjacentGarageParkingEnforces8dBmHysteresisOverThreeFramesAndProtectsActiveNearCar() throws Exception {
        TestEnv env = new TestEnv();
        BrandConfig byd = env.loadExternalBrand("byd-v3.json", "byd.json", PACK_SHA_BYD);
        long nowWall = 1_735_620_000_000L;

        env.modules.selectBrand(BrandConfig.LYNKCO, false);
        VehicleProfile lynkCar = env.store.ensureVehicleForBrand(BrandConfig.LYNKCO, false, nowWall);
        env.armAndEnableLynkKey(
                lynkCar, 501, "BB:22:33:44:55:02", "LynkCo_Key_08", "EE:FF:00:11:22:33", -74, nowWall + 10L);

        VehicleProfile bydCar = env.store.createVehicle(byd, "比亚迪海豹", 602, false, nowWall + 20L);
        env.store.switchVehicle(bydCar.vehicleId(), env.modules, BrandConfig.LYNKCO, byd, true, "", nowWall + 30L);

        List<MultiVehicleKeyStandbyRouter.StandbyCandidate> standby =
                MultiVehicleKeyStandbyRouter.resolveStandbyCandidates(
                        env.prefs, env.store, env.brandLookup(), false, true);
        assertEquals(1, standby.size());
        assertEquals(MultiVehicleKeyStandbyRouter.EngineKind.LYNK, standby.get(0).engineKind());

        MultiVehicleKeyStandbyRouter router = new MultiVehicleKeyStandbyRouter();
        MultiVehicleKeyStandbyRouter.AutoSwitchGate allowAll = new MultiVehicleKeyStandbyRouter.AutoSwitchGate() {
            @Override
            public boolean canAutoSwitch(String candidateVehicleId, boolean carAudioConnected) {
                return true;
            }
        };

        // 1. Active BYD is already in near zone (-76 dBm >= -75 - 4 = -79 dBm): Lynk (-68 dBm) must NOT hijack!
        MultiVehicleKeyStandbyRouter.ActiveKeyBusyState activeNear =
                new MultiVehicleKeyStandbyRouter.ActiveKeyBusyState(true, false, false, true, -76, -75);
        MultiVehicleKeyStandbyRouter.RouteDecision nearBlocked = router.evaluateBleFrame(
                frame("BB:22:33:44:55:02", "LynkCo_Key_08", -68, 1_000L),
                standby, Collections.<String>emptySet(), activeNear, allowAll, 1_000L);
        assertEquals(MultiVehicleKeyStandbyRouter.Verdict.BLOCKED_ACTIVE_BUSY, nearBlocked.verdict());

        // 2. Active BYD is in weak far zone (-83 dBm < -79 dBm). Lynk at -77 dBm (lead only +6 dB < +8 dB) is ignored.
        MultiVehicleKeyStandbyRouter.ActiveKeyBusyState activeWeakFar =
                new MultiVehicleKeyStandbyRouter.ActiveKeyBusyState(true, false, false, true, -83, -75);
        MultiVehicleKeyStandbyRouter.RouteDecision insufficientLead = router.evaluateBleFrame(
                frame("BB:22:33:44:55:02", "LynkCo_Key_08", -77, 1_500L),
                standby, Collections.<String>emptySet(), activeWeakFar, allowAll, 1_500L);
        assertFalse(insufficientLead.shouldSwitch());

        // 3. Owner walks right up to Lynk (-72, -71, -70 dBm -> >= -74 dBm AND >= -83 + 8 = -75 dBm) for 3 frames -> switches!
        assertFalse(router.evaluateBleFrame(
                frame("BB:22:33:44:55:02", "LynkCo_Key_08", -72, 2_000L),
                standby, Collections.<String>emptySet(), activeWeakFar, allowAll, 2_000L).shouldSwitch());
        assertFalse(router.evaluateBleFrame(
                frame("BB:22:33:44:55:02", "LynkCo_Key_08", -71, 2_400L),
                standby, Collections.<String>emptySet(), activeWeakFar, allowAll, 2_400L).shouldSwitch());
        MultiVehicleKeyStandbyRouter.RouteDecision thirdFrame = router.evaluateBleFrame(
                frame("BB:22:33:44:55:02", "LynkCo_Key_08", -70, 2_800L),
                standby, Collections.<String>emptySet(), activeWeakFar, allowAll, 2_800L);
        assertTrue(thirdFrame.shouldSwitch());
        assertEquals(lynkCar.vehicleId(), thirdFrame.target().vehicleId());
    }

    @Test
    public void shizukuRelayPrewarmGenericGeelyAutoStrangerGuardAndSameBrandAntiCrossoverGating() throws Exception {
        TestEnv env = new TestEnv();
        BrandConfig aito = env.loadExternalBrand("aito.json", "aito.json", PACK_SHA_AITO);
        BrandConfig changan = env.loadExternalBrand("changan.json", "changan.json", PACK_SHA_CHANGAN);
        assertTrue(GenericKeyEligibility.requiresShizukuRelay(aito));

        long nowWall = 1_735_630_000_000L;
        // Setup AITO with foreground switch = true + Shizuku enabled
        env.modules.selectBrand(aito, false);
        VehicleProfile aitoCar = env.store.ensureVehicleForBrand(aito, false, nowWall);
        env.armAndEnableGenericKey(
                aitoCar, aito, PACK_SHA_AITO, 701,
                "CC:33:44:55:66:01", "AITO_M9_KEY", "", -75, true, nowWall + 10L);

        // Setup Geely car with generic Geely_Auto name and confirmed MAC DD:44:55:66:77:02
        VehicleProfile geelyCar = env.store.createVehicle(BrandConfig.GEELY, "吉利星愿", 702, false, nowWall + 20L);
        env.store.switchVehicle(geelyCar.vehicleId(), env.modules, aito, BrandConfig.GEELY, true, "", nowWall + 25L);
        env.armAndEnableGenericKey(
                geelyCar, BrandConfig.GEELY, "", 702,
                "DD:44:55:66:77:02", "Geely_Auto", "", -75, false, nowWall + 30L);

        // Setup two same-brand Changan global-follower cars (no system configure)
        VehicleProfile changan1 = env.store.createVehicle(changan, "长安UNI-V", 703, false, nowWall + 40L);
        env.store.switchVehicle(changan1.vehicleId(), env.modules, BrandConfig.GEELY, changan, true, "", nowWall + 45L);
        env.armAndEnableGenericKeyWithAnchor(
                changan1, changan, PACK_SHA_CHANGAN, 703,
                "EE:55:66:77:88:03", "CHANGAN_1", "", -75, false,
                VehicleIdentityAnchor.capture("UNI-V", "px_univ", false), nowWall + 50L);

        VehicleProfile changan2 = env.store.createVehicle(changan, "长安CS75", 704, false, nowWall + 60L);
        env.store.switchVehicle(changan2.vehicleId(), env.modules, changan, changan, true, "", nowWall + 65L);
        env.armAndEnableGenericKeyWithAnchor(
                changan2, changan, PACK_SHA_CHANGAN, 704,
                "EE:55:66:77:88:04", "CHANGAN_2", "", -75, false,
                VehicleIdentityAnchor.capture("CS75", "px_cs75", false), nowWall + 70L);

        // Active vehicle is changan2 (and live widget matches changan2: activeSameBrandFollowerMatched = true).
        // 1) When Shizuku global switch is OFF, AITO is excluded; when ON, AITO is included.
        List<MultiVehicleKeyStandbyRouter.StandbyCandidate> withoutShizuku =
                MultiVehicleKeyStandbyRouter.resolveStandbyCandidates(
                        env.prefs, env.store, env.brandLookup(), false, true);
        assertFalse(containsVehicle(withoutShizuku, aitoCar.vehicleId()));

        List<MultiVehicleKeyStandbyRouter.StandbyCandidate> withShizuku =
                MultiVehicleKeyStandbyRouter.resolveStandbyCandidates(
                        env.prefs, env.store, env.brandLookup(), true, true);
        assertTrue(containsVehicle(withShizuku, aitoCar.vehicleId()));
        assertTrue(containsVehicle(withShizuku, geelyCar.vehicleId()));
        // changan1 is same-brand Tier-2 global follower while changan2 is currently matched: allowBleAutoReturn must be false!
        MultiVehicleKeyStandbyRouter.StandbyCandidate changan1Cand = findCandidate(withShizuku, changan1.vehicleId());
        assertNotNull(changan1Cand);
        assertFalse(changan1Cand.allowBleAutoReturn());
        assertFalse(changan1Cand.hasHardwareBleFilters());

        MultiVehicleKeyStandbyRouter router = new MultiVehicleKeyStandbyRouter();
        MultiVehicleKeyStandbyRouter.AutoSwitchGate allowAll = new MultiVehicleKeyStandbyRouter.AutoSwitchGate() {
            @Override
            public boolean canAutoSwitch(String candidateVehicleId, boolean carAudioConnected) {
                return true;
            }
        };

        // 2) Approaching AITO at -85 dBm (before -80 dBm switch threshold) triggers prewarmShizuku = true!
        MultiVehicleKeyStandbyRouter.RouteDecision prewarm = router.evaluateBleFrame(
                frame("CC:33:44:55:66:01", "AITO_M9_KEY", -85, 1_000L),
                withShizuku, Collections.<String>emptySet(),
                MultiVehicleKeyStandbyRouter.ActiveKeyBusyState.IDLE, allowAll, 1_000L);
        assertTrue(prewarm.prewarmShizuku());
        assertFalse(prewarm.shouldSwitch());

        // 3) Stranger Geely_Auto with unconfirmed MAC (99:88:77:66:55:44) MUST NOT match geelyCar!
        MultiVehicleKeyStandbyRouter.RouteDecision strangerGeely = router.evaluateBleFrame(
                frame("99:88:77:66:55:44", "Geely_Auto", -65, 1_500L),
                withShizuku, Collections.<String>emptySet(),
                MultiVehicleKeyStandbyRouter.ActiveKeyBusyState.IDLE, allowAll, 1_500L);
        assertEquals(MultiVehicleKeyStandbyRouter.Verdict.IGNORED, strangerGeely.verdict());

        // Own confirmed Geely_Auto MAC (DD:44:55:66:77:02) matches cleanly.
        MultiVehicleKeyStandbyRouter.RouteDecision ownGeely1 = router.evaluateBleFrame(
                frame("DD:44:55:66:77:02", "Geely_Auto", -74, 2_000L),
                withShizuku, Collections.<String>emptySet(),
                MultiVehicleKeyStandbyRouter.ActiveKeyBusyState.IDLE, allowAll, 2_000L);
        assertEquals(MultiVehicleKeyStandbyRouter.Verdict.ACCUMULATING_APPROACH, ownGeely1.verdict());

        // 4) Merged filter budget strictly caps total filters and guarantees primary filter fairness.
        List<GenericKeyBroadcastParser.FilterSpec> capped =
                MultiVehicleKeyStandbyRouter.buildMergedFilterSpecs(withShizuku, 2);
        assertEquals(2, capped.size());
    }

    @Test
    public void sourceGuardsVerifyManifestServiceRestartReceiverAndMiuixSingleLineBannerDiscipline() throws IOException {
        File phoneMainDir = resolvePhoneMainDir();
        File manifestFile = new File(phoneMainDir.getParentFile().getParentFile().getParentFile().getParentFile().getParentFile(),
                "AndroidManifest.xml");
        String manifest = readUtf8Java8(manifestFile);
        assertTrue(manifest.contains("android:name=\".StandbyKeyMonitorService\""));
        assertTrue(manifest.contains("android:exported=\"false\""));

        String receiverSrc = readUtf8Java8(new File(phoneMainDir, "KeyMonitorRestartReceiver.java"));
        assertTrue(receiverSrc.contains("onBluetoothAclConnectedForKeyStandby"));

        String panelSrc = readUtf8Java8(new File(phoneMainDir, "BluetoothKeyPanelController.java"));
        assertTrue(panelSrc.contains("bindBackgroundStandbyBanner"));
        assertTrue(panelSrc.contains("ui.healthStatusBanner("));
        assertTrue(panelSrc.contains("banner.root.setVisibility(View.GONE)"));

        String standbySvcSrc = readUtf8Java8(new File(phoneMainDir, "StandbyKeyMonitorService.java"));
        assertTrue(standbySvcSrc.contains("SCAN_MODE_BALANCED"));
        assertTrue(standbySvcSrc.contains("evaluateEnvironment"));
        assertFalse(standbySvcSrc.contains("newWakeLock"));
    }

    private static MultiVehicleKeyStandbyRouter.ObservedAdFrame frame(
            String mac, String name, int rssi, long elapsedMs) {
        return new MultiVehicleKeyStandbyRouter.ObservedAdFrame(
                mac, name, rssi, elapsedMs * 1_000_000L, elapsedMs, null, null, null, null);
    }

    private static boolean containsVehicle(
            List<MultiVehicleKeyStandbyRouter.StandbyCandidate> list, String vehicleId) {
        return findCandidate(list, vehicleId) != null;
    }

    private static MultiVehicleKeyStandbyRouter.StandbyCandidate findCandidate(
            List<MultiVehicleKeyStandbyRouter.StandbyCandidate> list, String vehicleId) {
        for (MultiVehicleKeyStandbyRouter.StandbyCandidate c : list) {
            if (c.vehicleId().equals(vehicleId)) return c;
        }
        return null;
    }

    private static final class TestEnv {
        final InMemoryPrefs mainMap = new InMemoryPrefs();
        final InMemoryPrefs lynkPlanMap = new InMemoryPrefs();
        final InMemoryPrefs genericPlanMap = new InMemoryPrefs();
        final SharedPreferences prefs = mainMap.asSharedPreferences();
        final SharedPreferences lynkPlanPrefs = lynkPlanMap.asSharedPreferences();
        final SharedPreferences genericPlanPrefs = genericPlanMap.asSharedPreferences();
        final ModuleSettings modules = new ModuleSettings(prefs);
        final VehicleProfileStore store = new VehicleProfileStore(prefs, lynkPlanPrefs, genericPlanPrefs);
        final Map<String, BrandConfig> brandsById = new LinkedHashMap<String, BrandConfig>();

        TestEnv() {
            for (BrandConfig builtin : BrandConfig.options()) {
                brandsById.put(builtin.id, builtin);
            }
            store.migrateFromV1IfNeeded(BrandConfig.options(), null, 1_735_500_000_000L);
        }

        BrandConfig loadExternalBrand(String preferredFile, String fallbackFile, String sha) throws Exception {
            JSONObject json = loadRepoBrandPackJson(preferredFile, fallbackFile);
            BrandPack pack = BrandPack.parse(json, sha);
            BrandConfig cfg = new BrandConfig(pack);
            brandsById.put(cfg.id, cfg);
            return cfg;
        }

        Function<String, BrandConfig> brandLookup() {
            return new Function<String, BrandConfig>() {
                @Override
                public BrandConfig apply(String id) {
                    BrandConfig found = brandsById.get(id);
                    return found != null ? found : BrandConfig.GALAXY;
                }
            };
        }

        void armAndEnableGenericKey(
                VehicleProfile car,
                BrandConfig brand,
                String packSha,
                int widgetId,
                String keyMac,
                String keyName,
                String carAudioMac,
                int unlockDbm,
                boolean allowForegroundLaunch,
                long nowMs) {
            armAndEnableGenericKeyWithAnchor(
                    car, brand, packSha, widgetId, keyMac, keyName, carAudioMac, unlockDbm,
                    allowForegroundLaunch,
                    VehicleIdentityAnchor.capture(car.displayName(), "px_" + widgetId, true),
                    nowMs);
        }

        void armAndEnableGenericKeyWithAnchor(
                VehicleProfile car,
                BrandConfig brand,
                String packSha,
                int widgetId,
                String keyMac,
                String keyName,
                String carAudioMac,
                int unlockDbm,
                boolean allowForegroundLaunch,
                VehicleIdentityAnchor anchor,
                long nowMs) {
            SharedPreferences.Editor ed = prefs.edit()
                    .putString(brand.cardsKey, "[{\"id\":" + widgetId + "}]")
                    .putInt("armedCardId", widgetId)
                    .putString("armedBrand", brand.id)
                    .putString("armedCardSignature", brand.id + ":" + widgetId)
                    .putString(GenericKeyAutomation.KEY_ADDRESS, keyMac)
                    .putString(GenericKeyAutomation.KEY_CONFIRMED_ADDRESSES, keyMac)
                    .putString(GenericKeyAutomation.KEY_NAME, keyName)
                    .putString(GenericKeyAutomation.KEY_MATCH_MODE, GenericKeyProfile.MatchMode.EXACT_NAME.id)
                    .putString(GenericKeyAutomation.KEY_CAR_AUDIO_ADDRESS, carAudioMac)
                    .putInt(GenericKeyAutomation.KEY_WIDGET_ID, widgetId)
                    .putString(GenericKeyAutomation.KEY_WIDGET_SIGNATURE, widgetId + ":sig")
                    .putBoolean(GenericKeyAutomation.KEY_UNLOCK, true)
                    .putBoolean(GenericKeyAutomation.KEY_LOCK, true)
                    .putBoolean(GenericKeyAutomation.KEY_MONITORING, true)
                    .putBoolean(ConfirmationCoordinator.foregroundLaunchKey(brand.id), allowForegroundLaunch);
            if (brand.external() && brand.pack != null) {
                ed.putInt("armedPackVersion", brand.pack.version())
                        .putString("armedPackSha256", packSha);
            }
            ed.apply();
            genericPlanPrefs.edit()
                    .putBoolean("galaxyUnlock.defaultEnabled", true)
                    .putInt("galaxyUnlock.defaultDbm", unlockDbm)
                    .apply();
            if (carAudioMac != null && !carAudioMac.isEmpty()) {
                TopHeaderAndCarAudioPolicy.writeForVehicle(prefs, car.vehicleId(), brand, true, carAudioMac, "车载蓝牙");
            }
            store.updateActiveAuthorization(brand, widgetId, true, brand.id + ":" + widgetId, anchor, nowMs);
            store.saveLiveSnapshotForVehicle(store.getVehicle(car.vehicleId()), brand, nowMs);
        }

        void armAndEnableGalaxyKey(
                VehicleProfile car,
                int widgetId,
                String keyMac,
                String keyName,
                String carAudioMac,
                int unlockDbm,
                long nowMs) {
            prefs.edit()
                    .putString(BrandConfig.GALAXY.cardsKey, "[{\"id\":" + widgetId + "}]")
                    .putInt("armedCardId", widgetId)
                    .putString("armedBrand", BrandConfig.GALAXY.id)
                    .putString("armedCardSignature", "galaxy:" + widgetId)
                    .putInt("galaxyProximity.card", widgetId)
                    .putString("galaxyProximity.signature", widgetId + ":gsig")
                    .putString("galaxyProximity.device", keyMac)
                    .putString("galaxyProximity.deviceName", keyName)
                    .putString("galaxyProximity.confirmedAddresses", keyMac)
                    .putString(GalaxyProximity.CAR_AUDIO_ADDRESS, carAudioMac)
                    .putBoolean("galaxyProximity.unlock", true)
                    .putBoolean("galaxyProximity.lock", true)
                    .putBoolean("galaxyUnlock.defaultEnabled", true)
                    .putInt("galaxyUnlock.defaultDbm", unlockDbm)
                    .putBoolean("galaxyProximity.monitoring", true)
                    .apply();
            if (carAudioMac != null && !carAudioMac.isEmpty()) {
                TopHeaderAndCarAudioPolicy.writeForVehicle(
                        prefs, car.vehicleId(), BrandConfig.GALAXY, true, carAudioMac, "银河车机");
            }
            store.updateActiveAuthorization(
                    BrandConfig.GALAXY, widgetId, true, "galaxy:" + widgetId,
                    VehicleIdentityAnchor.capture("银河L7", "px_gal", true), nowMs);
            store.saveLiveSnapshotForVehicle(store.getVehicle(car.vehicleId()), BrandConfig.GALAXY, nowMs);
        }

        void armAndEnableLynkKey(
                VehicleProfile car,
                int widgetId,
                String keyMac,
                String keyName,
                String carAudioMac,
                int unlockDbm,
                long nowMs) {
            prefs.edit()
                    .putString(BrandConfig.LYNKCO.cardsKey, "[{\"id\":" + widgetId + "}]")
                    .putInt("armedCardId", widgetId)
                    .putString("armedBrand", BrandConfig.LYNKCO.id)
                    .putString("armedCardSignature", "lynk:" + widgetId)
                    .putInt("lynkKeyWidgetId", widgetId)
                    .putString("lynkKeyWidgetSignature", widgetId + ":lsig")
                    .putString("lynkKeyAddress", keyMac)
                    .putString("lynkReviewedPeerName", keyName)
                    .putString("lynkOwnerReviewedAddressesV2", keyMac)
                    .putString(LynkKeyAutomation.CAR_AUDIO_ADDRESS, carAudioMac)
                    .putBoolean("lynkKeyAutoUnlock", true)
                    .putBoolean("lynkKeyAutoLock", true)
                    .putBoolean("lynkKeyMonitoringEnabled", true)
                    .apply();
            lynkPlanPrefs.edit()
                    .putBoolean("galaxyUnlock.defaultEnabled", true)
                    .putInt("galaxyUnlock.defaultDbm", unlockDbm)
                    .apply();
            if (carAudioMac != null && !carAudioMac.isEmpty()) {
                TopHeaderAndCarAudioPolicy.writeForVehicle(
                        prefs, car.vehicleId(), BrandConfig.LYNKCO, true, carAudioMac, "领克车机");
            }
            store.updateActiveAuthorization(
                    BrandConfig.LYNKCO, widgetId, true, "lynk:" + widgetId,
                    VehicleIdentityAnchor.capture("领克08", "px_lynk", true), nowMs);
            store.saveLiveSnapshotForVehicle(store.getVehicle(car.vehicleId()), BrandConfig.LYNKCO, nowMs);
        }
    }

    private static JSONObject loadRepoBrandPackJson(String preferredName, String fallbackName) throws Exception {
        File cursor = new File("").getAbsoluteFile();
        while (cursor != null) {
            File dir = new File(cursor, "brand-packs");
            if (dir.isDirectory()) {
                File p = new File(dir, preferredName);
                if (p.isFile()) return new JSONObject(readUtf8Java8(p));
                File f = new File(dir, fallbackName);
                if (f.isFile()) return new JSONObject(readUtf8Java8(f));
            }
            cursor = cursor.getParentFile();
        }
        throw new IllegalStateException("Unable to locate brand-packs/" + preferredName);
    }

    private static File resolvePhoneMainDir() {
        File cursor = new File("").getAbsoluteFile();
        while (cursor != null) {
            File candidate = new File(cursor, "android/app/src/main/java/com/otrong/carcontrol/phone");
            if (candidate.isDirectory()) return candidate;
            File direct = new File(cursor, "src/main/java/com/otrong/carcontrol/phone");
            if (direct.isDirectory()) return direct;
            cursor = cursor.getParentFile();
        }
        throw new IllegalStateException("Cannot locate phone main source directory");
    }

    private static String readUtf8Java8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        FileInputStream in = new FileInputStream(file);
        try {
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static final class InMemoryPrefs {
        final Map<String, Object> data = new HashMap<String, Object>();

        SharedPreferences asSharedPreferences() {
            return (SharedPreferences) Proxy.newProxyInstance(
                    SharedPreferences.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.class},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String name = method.getName();
                            if ("getAll".equals(name)) return new HashMap<String, Object>(data);
                            if ("contains".equals(name)) return data.containsKey(args[0]);
                            if ("getString".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof String ? v : args[1];
                            }
                            if ("getInt".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof Integer ? v : args[1];
                            }
                            if ("getLong".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof Long ? v : args[1];
                            }
                            if ("getBoolean".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof Boolean ? v : args[1];
                            }
                            if ("getStringSet".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof Set ? v : args[1];
                            }
                            if ("edit".equals(name)) return newEditor();
                            return null;
                        }
                    });
        }

        private SharedPreferences.Editor newEditor() {
            final Map<String, Object> staged = new HashMap<String, Object>();
            final Set<String> removals = new LinkedHashSet<String>();
            final boolean[] clearAll = new boolean[]{false};
            return (SharedPreferences.Editor) Proxy.newProxyInstance(
                    SharedPreferences.Editor.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.Editor.class},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String name = method.getName();
                            if ("putString".equals(name) || "putStringSet".equals(name)) {
                                if (args[1] == null) {
                                    removals.add((String) args[0]);
                                    staged.remove(args[0]);
                                } else {
                                    removals.remove(args[0]);
                                    staged.put((String) args[0], args[1]);
                                }
                                return proxy;
                            }
                            if ("putInt".equals(name) || "putLong".equals(name)
                                    || "putFloat".equals(name) || "putBoolean".equals(name)) {
                                removals.remove(args[0]);
                                staged.put((String) args[0], args[1]);
                                return proxy;
                            }
                            if ("remove".equals(name)) {
                                removals.add((String) args[0]);
                                staged.remove(args[0]);
                                return proxy;
                            }
                            if ("clear".equals(name)) {
                                clearAll[0] = true;
                                staged.clear();
                                removals.clear();
                                return proxy;
                            }
                            if ("commit".equals(name) || "apply".equals(name)) {
                                if (clearAll[0]) data.clear();
                                for (String k : removals) data.remove(k);
                                data.putAll(staged);
                                return Boolean.TRUE;
                            }
                            return proxy;
                        }
                    });
        }
    }
}
