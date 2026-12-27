package com.otrong.carcontrol.phone;

import android.bluetooth.le.ScanSettings;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit tests (zero Robolectric, zero JDK 9+ APIs) covering screen-off BLE proximity
 * unlock fixes and diagnostic blackbox / micro-trace causal markers.
 */
public final class BleKeyScreenOffUnlockAndDiagnosticsTest {
    private static final String KEY_MAC = "AA:BB:CC:11:22:33";
    private static final String KEY_MAC_2 = "DD:EE:FF:44:55:66";
    private static final String SAMPLE_UUID = "0000fff0-0000-1000-8000-00805f9b34fb";

    @Test
    public void outdoorScreenOffAutoUnlockKeepsBalancedScanWhileHomeAndStandbyUseLowPower() {
        // Screen-off outdoors with active auto-unlock -> keep BALANCED hardware scan while tick stays 15s
        assertTrue(GalaxyKeyPowerSavePolicy.shouldKeepBalancedForScreenOffUnlock(
                false, false, false, false, true));
        assertEquals(ScanSettings.SCAN_MODE_BALANCED,
                GalaxyKeyPowerSavePolicy.desiredScanMode(false, false, true, true));
        assertEquals(15_000L, GalaxyKeyPowerSavePolicy.tickIntervalMs(false, true, false, false));

        // First vehicle advertisement still upgrades immediately to LOW_LATENCY
        assertEquals(ScanSettings.SCAN_MODE_LOW_LATENCY,
                GalaxyKeyPowerSavePolicy.desiredScanMode(true, false, true, true));

        // Home Wi-Fi suppression, passiveStandby (plug-paused / notice-only), connectedDwell, or unlock off -> LOW_POWER
        assertFalse(GalaxyKeyPowerSavePolicy.shouldKeepBalancedForScreenOffUnlock(
                false, true, false, false, true));
        assertFalse(GalaxyKeyPowerSavePolicy.shouldKeepBalancedForScreenOffUnlock(
                false, false, true, false, true));
        assertFalse(GalaxyKeyPowerSavePolicy.shouldKeepBalancedForScreenOffUnlock(
                false, false, false, true, true));
        assertFalse(GalaxyKeyPowerSavePolicy.shouldKeepBalancedForScreenOffUnlock(
                false, false, false, false, false));
        assertFalse(GalaxyKeyPowerSavePolicy.shouldKeepBalancedForScreenOffUnlock(
                true, false, false, false, true));

        assertEquals(ScanSettings.SCAN_MODE_LOW_POWER,
                GalaxyKeyPowerSavePolicy.desiredScanMode(false, true, true, true));
        assertEquals(ScanSettings.SCAN_MODE_LOW_POWER,
                GalaxyKeyPowerSavePolicy.desiredScanMode(false, false, true, false));
    }

    @Test
    public void broadcastObservedPairedKeyFallsBackToZeroTimerPassiveStandbyAfter60sScreenOffSilence() {
        GenericKeyProbePolicy policy = new GenericKeyProbePolicy();

        // Paired BLE digital key (e.g. BYD) emits a matchable advertisement right after driving/unlocking
        policy.onBroadcastSample(10_000L);
        assertTrue(policy.isBroadcastObserved());

        // Short silence (< 60s) while screen-off stays zero-connect STOP
        assertFalse(policy.evaluate(
                69_999L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());

        // After >= 60s of screen-off silence outdoors (vehicle rotated to unnamed encrypted RPA or stopped Local Name),
        // AUTO arms zero-timer PASSIVE_STANDBY (autoConnect=true controller IRK whitelist) instead of permanent STOP
        GenericKeyProbePolicy.Decision fallback = policy.evaluate(
                70_000L, false, false, false, false, KEY_MAC, false, false, false, false);
        assertTrue(fallback.shouldProbe());
        assertEquals(GenericKeyProbePolicy.Mode.PASSIVE_STANDBY, fallback.mode());
        assertTrue(fallback.passiveAutoConnect());
        assertEquals(KEY_MAC, fallback.targetAddress());

        // Must preserve 15s awayIdle tick with zero short timers
        assertEquals(GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS,
                policy.clampTickDelayMs(GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS, false, 75_000L));

        // Under home Wi-Fi suppression, broadcast-observed key stays zero-connect STOP
        assertFalse(policy.evaluate(
                80_000L, true, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());

        // Under explicit POWER_SAVE tier, broadcast-observed screen-off key stays STOP
        GenericKeyProbePolicy powerSave = new GenericKeyProbePolicy();
        powerSave.setSensitivity(GenericKeyProbePolicy.Sensitivity.POWER_SAVE);
        powerSave.onBroadcastSample(10_000L);
        assertFalse(powerSave.evaluate(
                80_000L, false, false, false, false, KEY_MAC, false, false, false, false).shouldProbe());
    }

    @Test
    public void dozeExitOpensThrottledOneShotScreenOffDirectFastWindowAndRecoversStaleScan() {
        GenericKeyProbePolicy policy = new GenericKeyProbePolicy();
        policy.onBroadcastSample(10_000L);

        // At t = 75_000, parked in screen-off PASSIVE_STANDBY
        assertEquals(GenericKeyProbePolicy.Mode.PASSIVE_STANDBY,
                policy.evaluate(75_000L, false, false, false, false, KEY_MAC, false, false, false, false).mode());

        // Exiting Doze while walking toward the vehicle with screen still off opens one 10s DIRECT_FAST window
        assertTrue(policy.onDozeExit(80_000L));
        GenericKeyProbePolicy.Decision wakeWindow = policy.evaluate(
                80_000L, false, false, false, false, KEY_MAC, false, false, false, false);
        assertTrue(wakeWindow.shouldProbe());
        assertEquals(GenericKeyProbePolicy.Mode.DIRECT_FAST, wakeWindow.mode());
        assertFalse(wakeWindow.passiveAutoConnect());
        assertEquals(GalaxyKeyPowerSavePolicy.IDLE_TICK_INTERVAL_MS,
                policy.clampTickDelayMs(GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS, false, 81_000L));

        // Repeated Doze-exit jitter within 60s is throttled
        assertFalse(policy.onDozeExit(95_000L));

        // Once the 10s DIRECT_FAST window expires without connection, seamlessly parks back in zero-timer PASSIVE_STANDBY
        GenericKeyProbePolicy.Decision backToPassive = policy.evaluate(
                90_000L, false, false, false, false, KEY_MAC, false, false, false, false);
        assertEquals(GenericKeyProbePolicy.Mode.PASSIVE_STANDBY, backToPassive.mode());
        assertEquals(GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS,
                policy.clampTickDelayMs(GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS, false, 91_000L));

        // After >= 60s throttle elapses, next Doze exit is accepted again
        assertTrue(policy.onDozeExit(140_000L));

        // Scan health Doze-exit recovery triggers only when out of idle mode and scan is stopped or >= 60s stale
        assertFalse(GalaxyKeyScanHealthPolicy.shouldRecoverOnDozeExit(true, true, 90_000L, 10_000L, 0L));
        assertFalse(GalaxyKeyScanHealthPolicy.shouldRecoverOnDozeExit(false, true, 69_999L, 10_000L, 0L));
        assertTrue(GalaxyKeyScanHealthPolicy.shouldRecoverOnDozeExit(false, true, 70_000L, 10_000L, 0L));
        assertTrue(GalaxyKeyScanHealthPolicy.shouldRecoverOnDozeExit(false, false, 20_000L, 10_000L, 15_000L));
    }

    @Test
    public void prefixRuleUsesBondedAddressFallbackForScreenOffScanAndDialogEnrichesUniqueCandidate() {
        GenericKeyProfile prefixOnly = new GenericKeyProfile(
                "", "BYD_", GenericKeyProfile.MatchMode.NAME_PREFIX,
                "", GenericKeyProfile.NO_MANUFACTURER_ID, "", "", "");
        assertFalse(prefixOnly.hasScreenOffHardwareFilter());

        // Without bonded fallback, screen-off filter list is empty (triggers screen_off_no_hw_filter)
        assertTrue(GenericKeyBroadcastParser.buildFilterSpecs(prefixOnly, false).isEmpty());

        // With system-bonded matching key MAC fallback, screen-off scan stays active via hardware DEVICE_ADDRESS filter
        List<GenericKeyBroadcastParser.FilterSpec> fallbackSpecs = GenericKeyBroadcastParser.buildFilterSpecs(
                prefixOnly, false, Arrays.asList(KEY_MAC));
        assertEquals(1, fallbackSpecs.size());
        assertEquals(GenericKeyBroadcastParser.FilterKind.DEVICE_ADDRESS, fallbackSpecs.get(0).kind());
        assertEquals(KEY_MAC, fallbackSpecs.get(0).value());

        // Manual prefix save in GenericKeyBindDialog auto-enriches hardware features when uniquely matched
        KeySetupAdvisor.MergedBleCandidate uniqueByd = new KeySetupAdvisor.MergedBleCandidate(
                KEY_MAC, "BYD_HAN_9981", -68, -127, false, true, false,
                SAMPLE_UUID, 0x0960, KEY_MAC, Collections.<String>emptyList());
        GenericKeyProfile enriched = GenericKeyBindDialog.enrichDraftFromUniqueCandidate(
                prefixOnly, Collections.singletonList(uniqueByd));
        assertTrue(enriched.hasScreenOffHardwareFilter());
        assertEquals(KEY_MAC, enriched.activeScanAddress());
        assertEquals(SAMPLE_UUID, enriched.serviceUuid());
        assertEquals(0x0960, enriched.manufacturerId());

        // Ambiguous two-vehicle prefix match leaves manual prefix untouched to avoid binding wrong car
        KeySetupAdvisor.MergedBleCandidate secondByd = new KeySetupAdvisor.MergedBleCandidate(
                KEY_MAC_2, "BYD_SEAL_2204", -74, -127, false, true, false,
                "", GenericKeyProfile.NO_MANUFACTURER_ID, KEY_MAC_2, Collections.<String>emptyList());
        GenericKeyProfile untouched = GenericKeyBindDialog.enrichDraftFromUniqueCandidate(
                prefixOnly, Arrays.asList(uniqueByd, secondByd));
        assertFalse(untouched.hasScreenOffHardwareFilter());
    }

    @Test
    public void pocketSuppressionClearsAcrossConfirmedAbsenceSignalLossAndSuspendAutomation() {
        // 1. Abrupt departure into 25s confirmed absence (without 4-8s Band.FAR packets) clears pocketSuppressed
        CarProximityEngine engine1 = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        engine1.syncSettings(1L, 1_000L);
        engine1.observeOwnBroadcast(5_000L);
        engine1.onSignalTick(5_000L, false, 5_000L, 1_766_790_005_000L);
        engine1.suppressPocketVisit(6_000L);
        assertTrue(engine1.isPocketSuppressed());

        // Gap starts at 5_000 + 5_000 = 10_000; 25s absence confirms at t = 35_000
        engine1.onSignalTick(12_000L, false, 5_000L, 1_766_790_012_000L);
        assertTrue(engine1.isPocketSuppressed());
        engine1.onSignalTick(35_000L, false, 5_000L, 1_766_790_035_000L);
        assertTrue(engine1.isInferredLocked());
        assertFalse(engine1.isPocketSuppressed());

        // 2. 20s signal loss reset clears pocketSuppressed
        CarProximityEngine engine2 = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        engine2.syncSettings(1L, 1_000L);
        engine2.observeOwnBroadcast(10_000L);
        engine2.observeBoundLink(GalaxyKeyAcl.GattState.ABSENT, 10_000L);
        engine2.suppressPocketVisit(11_000L);
        assertTrue(engine2.isPocketSuppressed());
        assertTrue(engine2.resetAfterSignalLoss(31_000L, () -> false));
        assertFalse(engine2.isPocketSuppressed());

        // 3. Environment / wash suspendAutomation clears pocketSuppressed
        CarProximityEngine engine3 = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        engine3.suppressPocketVisit(5_000L);
        assertTrue(engine3.isPocketSuppressed());
        engine3.suspendAutomation(8_000L);
        assertFalse(engine3.isPocketSuppressed());
    }

    @Test
    public void bleLifecycleEventRingFormatsUtcPlus8DeduplicatesSteadyMarkersAndCorrelatesScreenOnUnlock() {
        TimeZone originalTz = TimeZone.getDefault();
        try {
            // Simulate CI runner in UTC; formatted timestamps MUST still render in Beijing Time (UTC+8)
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            FeedbackDiagnosticProbes.BleLifecycleEventRing ring =
                    new FeedbackDiagnosticProbes.BleLifecycleEventRing();

            // 2025-12-27 00:00:05.123 UTC == 08:00:05.123 UTC+8 (1766793605123L)
            long t0 = 1_766_793_605_123L;
            ring.recordEvent(t0, "GENERIC_KEY", FeedbackDiagnosticProbes.MARKER_SCREEN_OFF, "");
            ring.recordEvent(t0 + 60_000L, "GENERIC_KEY", FeedbackDiagnosticProbes.MARKER_DOZE_ENTER, "screenOn=false");
            ring.recordEvent(t0 + 180_000L, "GENERIC_KEY",
                    FeedbackDiagnosticProbes.MARKER_LOW_POWER_BACKOFF, "reason=home_wifi");
            // Consecutive 15s tick with identical steady-state marker is deduplicated
            ring.recordEvent(t0 + 195_000L, "GENERIC_KEY",
                    FeedbackDiagnosticProbes.MARKER_LOW_POWER_BACKOFF, "reason=home_wifi");
            ring.recordEvent(t0 + 210_000L, "GENERIC_KEY",
                    FeedbackDiagnosticProbes.MARKER_SCREEN_OFF_NO_HW_FILTER, "mode=prefix, name=BYD_");
            ring.recordEvent(t0 + 220_000L, "GENERIC_KEY",
                    FeedbackDiagnosticProbes.MARKER_POCKET_SUPPRESSED, "rssi=-81dBm");
            ring.recordEvent(t0 + 240_000L, "GENERIC_KEY", FeedbackDiagnosticProbes.MARKER_SCREEN_ON, "");
            ring.recordEvent(t0 + 240_020L, "GENERIC_KEY",
                    FeedbackDiagnosticProbes.MARKER_SCREEN_ON_RECOVERY, "silence=190s");

            List<FeedbackDiagnosticProbes.BleLifecycleEvent> snap = ring.snapshot(t0 + 241_000L);
            assertEquals(7, snap.size());

            String section = ring.formatSection(t0 + 241_000L);
            assertTrue(section.contains("UTC+8"));
            assertTrue(section.contains("[08:00:05.123] GENERIC_KEY | screen_off"));
            assertTrue(section.contains("screen_on_recovery — silence=190s"));
            assertTrue(section.contains("screen_off_no_hw_filter — mode=prefix, name=BYD_"));
            assertTrue(section.contains("pocket_suppressed — rssi=-81dBm"));
            assertTrue(section.contains("low_power_backoff — reason=home_wifi"));

            // Proximity unlock within 8s of screen_on_recovery carries explicit causal correlation note
            String wakeTag = ring.describeRecentWakeCorrelation(t0 + 240_600L);
            assertEquals("亮屏重扫后+580ms触发(screen_on_recovery)", wakeTag);
            // Beyond 8s window -> no false correlation
            assertEquals("", ring.describeRecentWakeCorrelation(t0 + 250_000L));
        } finally {
            TimeZone.setDefault(originalTz);
        }
    }

    @Test
    public void sourceGuardsVerifyDozeReceiverRegistrationAndScreenOffRefreshWakeLocks() throws IOException {
        File mainDir = resolvePhoneMainDir();
        String runtimeSrc = readUtf8Java8(new File(mainDir, "ProximityMonitorRuntime.java"));
        String galaxySrc = readUtf8Java8(new File(mainDir, "GalaxyProximityService.java"));
        String genericSrc = readUtf8Java8(new File(mainDir, "GenericKeyService.java"));
        String lynkSrc = readUtf8Java8(new File(mainDir, "LynkKeyService.java"));
        String routerSrc = readUtf8Java8(new File(mainDir, "ActionRouter.java"));

        assertTrue(runtimeSrc.contains("PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED"));
        assertTrue(runtimeSrc.contains("Intent.ACTION_USER_PRESENT"));
        assertTrue(galaxySrc.contains("PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED"));
        assertTrue(galaxySrc.contains("Intent.ACTION_USER_PRESENT"));

        assertTrue(genericSrc.contains("refreshCoordinator.inFlight()"));
        assertTrue(lynkSrc.contains("refreshCoordinator.inFlight()"));
        assertTrue(routerSrc.contains("PocketCar:WidgetRefreshCpu"));
        assertTrue(routerSrc.contains("describeRecentWakeCorrelation"));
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
}
