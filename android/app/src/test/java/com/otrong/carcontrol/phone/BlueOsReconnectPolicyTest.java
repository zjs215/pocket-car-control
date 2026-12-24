package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothGatt;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class BlueOsReconnectPolicyTest {

    public static final class FakeRefreshableGatt {
        int calls;
        final boolean returnValue;
        final boolean throwOnCall;

        FakeRefreshableGatt(boolean returnValue, boolean throwOnCall) {
            this.returnValue = returnValue;
            this.throwOnCall = throwOnCall;
        }

        public boolean refresh() {
            calls++;
            if (throwOnCall) throw new IllegalStateException("binder dead");
            return returnValue;
        }
    }

    public static final class NonRefreshableGatt {
        public void close() {}
    }

    @Test public void missingServiceRefreshesGattCacheOnceThenFailsCleanlyOnSecondMiss() {
        FakeRefreshableGatt gatt = new FakeRefreshableGatt(true, false);

        assertEquals(BlueOsWatchLink.MissingServiceAction.REFRESH_AND_REDISCOVER,
                BlueOsWatchLink.decideMissingServiceAction(false, gatt));
        assertEquals(1, gatt.calls);

        // Second discovery miss in the same GATT session or background loop must NOT loop refresh()
        assertEquals(BlueOsWatchLink.MissingServiceAction.FAIL_SERVICE_MISSING,
                BlueOsWatchLink.decideMissingServiceAction(true, gatt));
        assertEquals(1, gatt.calls);

        // Failure / missing method degrades gracefully to FAIL_SERVICE_MISSING without crashing
        FakeRefreshableGatt rejected = new FakeRefreshableGatt(false, false);
        assertEquals(BlueOsWatchLink.MissingServiceAction.FAIL_SERVICE_MISSING,
                BlueOsWatchLink.decideMissingServiceAction(false, rejected));
        assertEquals(1, rejected.calls);

        FakeRefreshableGatt throwing = new FakeRefreshableGatt(true, true);
        assertEquals(BlueOsWatchLink.MissingServiceAction.FAIL_SERVICE_MISSING,
                BlueOsWatchLink.decideMissingServiceAction(false, throwing));
        assertEquals(1, throwing.calls);

        assertEquals(BlueOsWatchLink.MissingServiceAction.FAIL_SERVICE_MISSING,
                BlueOsWatchLink.decideMissingServiceAction(false, new NonRefreshableGatt()));
        assertEquals(BlueOsWatchLink.MissingServiceAction.FAIL_SERVICE_MISSING,
                BlueOsWatchLink.decideMissingServiceAction(false, null));
    }

    @Test public void rpaAndWatchNameScanClassificationMatchesDualModeVivoWatch6WithoutServiceUuidInAdv() {
        String boundClassicMac = "C4:12:34:56:CD:03";
        String cachedBleRpa = "6A:11:22:33:44:55";
        String rotatedRpa = "5E:9A:BC:11:22:33";
        String unrelatedBle = "71:00:11:22:33:44";
        UUID otherUuid = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb");

        // 1. Rotated RPA advertising SERVICE_UUID (primary ADV_IND) -> FOREGROUND_SERVICE
        BlueOsWatchLink.ScanMatchKind rpaByUuid = BlueOsWatchLink.classifyScanMatch(
                boundClassicMac, rotatedRpa, List.of(BlueOsBleFrames.SERVICE_UUID), null);
        assertEquals(BlueOsWatchLink.ScanMatchKind.FOREGROUND_SERVICE, rpaByUuid);
        assertTrue(BlueOsWatchLink.shouldConnectOnScanMatch(rpaByUuid, false, true));
        assertTrue(BlueOsWatchLink.shouldConnectOnScanMatch(rpaByUuid, true, true));

        // 2. Rotated RPA advertising PCC\x01 serviceData -> FOREGROUND_SERVICE
        BlueOsWatchLink.ScanMatchKind rpaByServiceData = BlueOsWatchLink.classifyScanMatch(
                boundClassicMac, rotatedRpa, List.of(), BlueOsBleFrames.ADVERTISE_FOREGROUND_DATA);
        assertEquals(BlueOsWatchLink.ScanMatchKind.FOREGROUND_SERVICE, rpaByServiceData);
        assertTrue(BlueOsWatchLink.shouldConnectOnScanMatch(rpaByServiceData, false, true));
        assertTrue(BlueOsWatchLink.shouldConnectOnScanMatch(rpaByServiceData, true, true));

        // 3. vivo WATCH 6 C5F advertising only its watch name (full or 31-byte truncated) on a rotated BLE RPA
        //    with advertisedServiceUuids=[] (BlueOS 3 firmware behavior!)
        BlueOsWatchLink.ScanMatchKind watch6ByName = BlueOsWatchLink.classifyScanMatch(
                boundClassicMac, "", "vivo WATCH 6 C5F", rotatedRpa, "vivo WATCH 6 C5F", List.of(), null);
        assertEquals(BlueOsWatchLink.ScanMatchKind.BOUND_ADDRESS_ONLY, watch6ByName);
        assertTrue(BlueOsWatchLink.shouldConnectOnScanMatch(watch6ByName, true, true));
        assertTrue(BlueOsWatchLink.shouldConnectOnScanMatch(watch6ByName, false, false));

        BlueOsWatchLink.ScanMatchKind watch6Truncated = BlueOsWatchLink.classifyScanMatch(
                boundClassicMac, "", "vivo WATCH 6 C5F", rotatedRpa, "vivo WATCH 6", List.of(), null);
        assertEquals(BlueOsWatchLink.ScanMatchKind.BOUND_ADDRESS_ONLY, watch6Truncated);
        assertFalse(BlueOsWatchLink.matchesBoundWatchName("vivo WATCH 6 C5F", "vivo WATCH 6 999"));
        assertFalse(BlueOsWatchLink.matchesBoundWatchName("vivo WATCH 6 C5F", "vivo X100"));

        // 4. Persisted BLE address also matches even when advertisement omits device name
        BlueOsWatchLink.ScanMatchKind byCachedBle = BlueOsWatchLink.classifyScanMatch(
                boundClassicMac, cachedBleRpa, "vivo WATCH 6 C5F", "6a:11:22:33:44:55", "", List.of(), null);
        assertEquals(BlueOsWatchLink.ScanMatchKind.BOUND_ADDRESS_ONLY, byCachedBle);

        // 5. Rotated RPA advertising PCC\x00 standby serviceData -> STANDBY_SERVICE
        BlueOsWatchLink.ScanMatchKind rpaStandby = BlueOsWatchLink.classifyScanMatch(
                boundClassicMac, rotatedRpa, List.of(), BlueOsBleFrames.ADVERTISE_STANDBY_DATA);
        assertEquals(BlueOsWatchLink.ScanMatchKind.STANDBY_SERVICE, rpaStandby);
        assertFalse(BlueOsWatchLink.shouldConnectOnScanMatch(rpaStandby, false, false));
        assertTrue(BlueOsWatchLink.shouldConnectOnScanMatch(rpaStandby, true, true));

        // 6. Unrelated nearby BLE device -> NONE
        BlueOsWatchLink.ScanMatchKind unrelated = BlueOsWatchLink.classifyScanMatch(
                boundClassicMac, cachedBleRpa, "vivo WATCH 6 C5F", unrelatedBle, "Xiaomi Buds 5",
                List.of(otherUuid), new byte[]{0x01, 0x02});
        assertEquals(BlueOsWatchLink.ScanMatchKind.NONE, unrelated);
    }

    @Test public void logicalNodeIdAndDirectWatchdogEscalationStayCompatibleWithWearLinkSessions() {
        assertEquals("blueos:C4:12:34:56:CD:03", BlueOsWatchLink.logicalNodeId(" C4:12:34:56:CD:03 "));

        assertTrue(BlueOsWatchLink.shouldEscalateToActiveRpaScan(false, true, false));
        assertFalse(BlueOsWatchLink.shouldEscalateToActiveRpaScan(false, true, true));
        assertFalse(BlueOsWatchLink.shouldEscalateToActiveRpaScan(false, false, false));
        assertFalse(BlueOsWatchLink.shouldEscalateToActiveRpaScan(true, true, false));

        assertEquals(5_500L, BlueOsWatchLink.directConnectWatchdogMs(true, false));
        assertEquals(10_000L, BlueOsWatchLink.directConnectWatchdogMs(true, true));
        assertEquals(10_000L, BlueOsWatchLink.directConnectWatchdogMs(false, false));

        assertEquals(650L, BlueOsWatchLink.GATT_REFRESH_REDISCOVER_MS);
        assertEquals(5_500L, BlueOsWatchLink.DIRECT_CONNECT_WATCHDOG_MS);
        assertEquals(10_000L, BlueOsWatchLink.COEXIST_DIRECT_CONNECT_WATCHDOG_MS);
        assertEquals(5_000L, BlueOsWatchLink.ACTIVE_SCAN_WINDOW_MS);
    }

    @Test public void vivoHealthCoexistenceConvergesOntoLiveGattAddressAndBacksOffOnTransientAttContention() {
        String boundIdentity = "C4:12:34:56:CD:03";
        String staleScannedRpa = "5E:9A:BC:11:22:33";

        // When vivo Health reconnects on boundIdentity while Pocket Car Control previously cached an
        // unbonded RPA, selectPreferredDirectAddress immediately converges onto boundIdentity so both
        // apps share Android's single BLE ACL connection instead of kicking each other off.
        assertEquals(boundIdentity,
                BlueOsWatchLink.selectPreferredDirectAddress(boundIdentity, staleScannedRpa, true, false));
        // On dual-mode vivo WATCH 6 where vivo Health holds BLE GATT on cachedBleRpa while bound is Classic BT:
        assertEquals(staleScannedRpa,
                BlueOsWatchLink.selectPreferredDirectAddress(boundIdentity, staleScannedRpa, false, true));
        // When neither address is currently OS-connected, preserves cached -> bound fallback:
        assertEquals(staleScannedRpa,
                BlueOsWatchLink.selectPreferredDirectAddress(boundIdentity, staleScannedRpa, false, false));
        assertEquals(boundIdentity,
                BlueOsWatchLink.selectPreferredDirectAddress(boundIdentity, "", false, false));

        // Transient ATT busy/congestion/timeout while vivo Health syncs backs off up to 3 times
        assertTrue(BlueOsWatchLink.isRetryableAttStatus(132)); // GATT_BUSY
        assertTrue(BlueOsWatchLink.isRetryableAttStatus(BluetoothGatt.GATT_CONNECTION_CONGESTED));
        assertTrue(BlueOsWatchLink.isRetryableAttStatus(133)); // GATT_ERROR
        assertFalse(BlueOsWatchLink.isRetryableAttStatus(BluetoothGatt.GATT_READ_NOT_PERMITTED));
        assertFalse(BlueOsWatchLink.isRetryableAttStatus(BluetoothGatt.GATT_WRITE_NOT_PERMITTED));
        assertFalse(BlueOsWatchLink.isRetryableAttStatus(BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION));

        assertEquals(BlueOsWatchLink.AttFailureAction.RETRY_BACKOFF,
                BlueOsWatchLink.decideAttFailureAction(1, true, true));
        assertEquals(BlueOsWatchLink.AttFailureAction.RETRY_BACKOFF,
                BlueOsWatchLink.decideAttFailureAction(2, true, true));
        assertEquals(BlueOsWatchLink.AttFailureAction.RETRY_BACKOFF,
                BlueOsWatchLink.decideAttFailureAction(3, true, true));
        assertEquals(BlueOsWatchLink.AttFailureAction.TEARDOWN_SESSION,
                BlueOsWatchLink.decideAttFailureAction(4, true, true));
        assertEquals(BlueOsWatchLink.AttFailureAction.TEARDOWN_SESSION,
                BlueOsWatchLink.decideAttFailureAction(1, false, true));
        assertEquals(BlueOsWatchLink.AttFailureAction.TEARDOWN_SESSION,
                BlueOsWatchLink.decideAttFailureAction(1, true, false));

        assertEquals(450L, BlueOsWatchLink.computeAttRetryDelayMs(1));
        assertEquals(900L, BlueOsWatchLink.computeAttRetryDelayMs(2));
        assertEquals(1_800L, BlueOsWatchLink.computeAttRetryDelayMs(3));
    }

    @Test public void standbyKeepaliveAndCappedAutoReconnectNeverStallPermanentlyAfterScreenOff() {
        assertEquals(BlueOsWatchLink.FAST_POLL_MS,
                BlueOsWatchLink.nextIdlePollDelayMs(2_000L, 4_500L, 1_000L));
        assertEquals(BlueOsWatchLink.IDLE_POLL_MS,
                BlueOsWatchLink.nextIdlePollDelayMs(15_000L, 4_500L, 1_000L));
        assertEquals(BlueOsWatchLink.STANDBY_POLL_MS,
                BlueOsWatchLink.nextIdlePollDelayMs(120_000L, 4_500L, 1_000L));

        assertEquals(BlueOsWatchLink.WATCH_BYE_RECONNECT_DELAY_MS,
                BlueOsWatchLink.computeReconnectDelayMs(0, true, false, true));

        assertEquals(2_500L, BlueOsWatchLink.computeReconnectDelayMs(1, false, false, true));
        assertEquals(5_000L, BlueOsWatchLink.computeReconnectDelayMs(2, false, true, false));
        assertEquals(10_000L, BlueOsWatchLink.computeReconnectDelayMs(3, false, false, true));
        assertEquals(10_000L, BlueOsWatchLink.computeReconnectDelayMs(20, false, false, true));

        assertEquals(4_000L, BlueOsWatchLink.computeReconnectDelayMs(1, false, false, false));
        assertEquals(8_000L, BlueOsWatchLink.computeReconnectDelayMs(2, false, false, false));
        assertEquals(16_000L, BlueOsWatchLink.computeReconnectDelayMs(3, false, false, false));
        assertEquals(25_000L, BlueOsWatchLink.computeReconnectDelayMs(20, false, false, false));

        assertEquals("5E:9A:BC:11:22:33",
                BlueOsWatchLink.resolveDirectConnectAddress("C4:12:34:56:CD:03", " 5E:9A:BC:11:22:33 "));
        assertEquals("C4:12:34:56:CD:03",
                BlueOsWatchLink.resolveDirectConnectAddress(" C4:12:34:56:CD:03 ", ""));

        assertTrue(BlueOsWatchLink.matchesAclReconnectTrigger(
                "C4:12:34:56:CD:03", "5E:9A:BC:11:22:33", "c4:12:34:56:cd:03", ""));
        assertTrue(BlueOsWatchLink.matchesAclReconnectTrigger(
                "C4:12:34:56:CD:03", "5E:9A:BC:11:22:33", "5e:9a:bc:11:22:33", ""));
        assertTrue(BlueOsWatchLink.matchesAclReconnectTrigger(
                "C4:12:34:56:CD:03", "", "77:88:99:AA:BB:CC", "vivo WATCH 6 C5F"));
        assertFalse(BlueOsWatchLink.matchesAclReconnectTrigger(
                "C4:12:34:56:CD:03", "", "77:88:99:AA:BB:CC", "Xiaomi Buds 5"));
    }

    @Test public void screenOffDisconnectRecoversGattCachePreservesCachedRpaAndUnblocksPocketReconnect() {
        FakeRefreshableGatt gatt = new FakeRefreshableGatt(true, false);

        // 1. If watch exited on screen-off and a background probe refreshed Android's GATT cache at t=10_000,
        //    refresh is throttled during the cooldown window (8s recent / 12s interactive / 25s deep idle)
        //    so vivo Health is undisturbed, then automatically re-enabled when the user re-enters the watch app!
        long firstRefreshAt = 10_000L;
        assertTrue(BlueOsWatchLink.isGattRefreshOnCooldown(15_000L, firstRefreshAt, true, false));
        assertEquals(BlueOsWatchLink.MissingServiceAction.FAIL_SERVICE_MISSING,
                BlueOsWatchLink.decideMissingServiceAction(
                        BlueOsWatchLink.isGattRefreshOnCooldown(15_000L, firstRefreshAt, true, false), gatt));
        assertEquals(0, gatt.calls);

        // Once the 8s recent-session cooldown passes (t=18_500), refresh() runs again to clear the stale empty cache
        assertFalse(BlueOsWatchLink.isGattRefreshOnCooldown(18_500L, firstRefreshAt, true, false));
        assertEquals(BlueOsWatchLink.MissingServiceAction.REFRESH_AND_REDISCOVER,
                BlueOsWatchLink.decideMissingServiceAction(
                        BlueOsWatchLink.isGattRefreshOnCooldown(18_500L, firstRefreshAt, true, false), gatt));
        assertEquals(1, gatt.calls);

        // Deep background (no recent session, phone screen off) enforces 120s cooldown to avoid thrashing BlueOS GATT stack
        assertTrue(BlueOsWatchLink.isGattRefreshOnCooldown(35_500L, firstRefreshAt, false, false));
        assertTrue(BlueOsWatchLink.isGattRefreshOnCooldown(125_000L, firstRefreshAt, false, false));
        assertFalse(BlueOsWatchLink.isGattRefreshOnCooldown(130_500L, firstRefreshAt, false, false));

        // Consecutive BLE chunk writes are paced (18ms) to protect BlueOS RTOS GATT callback thread
        assertEquals(BlueOsWatchLink.CHUNK_WRITE_PACING_MS, BlueOsWatchLink.nextWritePacingDelayMs(true, true));
        assertEquals(0L, BlueOsWatchLink.nextWritePacingDelayMs(true, false));
        assertEquals(0L, BlueOsWatchLink.nextWritePacingDelayMs(false, true));

        // 2. Within 2 minutes of an active session, reconnect probes stay fast (<= 3.5s) even with phone screen off
        assertTrue(BlueOsWatchLink.isWithinRecentSessionWindow(120_000L, 10_000L));
        assertFalse(BlueOsWatchLink.isWithinRecentSessionWindow(140_000L, 10_000L));
        assertEquals(2_500L, BlueOsWatchLink.computeReconnectDelayMs(1, false, false, false, true));
        assertEquals(3_500L, BlueOsWatchLink.computeReconnectDelayMs(4, false, false, false, true));

        // 3. Preserves verified BLE RPA on dual-mode watches across missed wakeups while probing bound every 3rd retry
        String boundClassic = "C4:12:34:56:CD:03";
        String verifiedBleRpa = "6A:11:22:33:44:55";
        assertEquals(verifiedBleRpa,
                BlueOsWatchLink.selectPreferredDirectAddress(boundClassic, verifiedBleRpa, false, false, 1));
        assertEquals(verifiedBleRpa,
                BlueOsWatchLink.selectPreferredDirectAddress(boundClassic, verifiedBleRpa, false, false, 2));
        assertEquals(boundClassic,
                BlueOsWatchLink.selectPreferredDirectAddress(boundClassic, verifiedBleRpa, false, false, 3));
        assertEquals(verifiedBleRpa,
                BlueOsWatchLink.selectPreferredDirectAddress(boundClassic, verifiedBleRpa, false, false, 4));

        // 4. BlueOS 3 watches omitting SERVICE_UUID in ADV_IND (BOUND_ADDRESS_ONLY) are only cooldown-throttled (6s),
        //    never permanently deafened, and screen-off active RPA scan uses a non-empty wildcard filter on Android 8.1+
        assertTrue(BlueOsWatchLink.isPassiveBoundWakeSuppressed(true, 12_000L, 16_000L));
        assertFalse(BlueOsWatchLink.isPassiveBoundWakeSuppressed(true, 16_500L, 16_000L));
        assertFalse(BlueOsWatchLink.activeScanRequiresNonEmptyFilter(true));
        assertTrue(BlueOsWatchLink.activeScanRequiresNonEmptyFilter(false));

        // 5. Watch standby marker slows idle polling to 4.8s and widens ATT response timeout to 14s
        assertEquals(BlueOsWatchLink.WATCH_STANDBY_POLL_MS,
                BlueOsWatchLink.nextIdlePollDelayMs(2_000L, 4_500L, 1_000L, true));
        assertEquals(BlueOsWatchLink.FOREGROUND_ATT_TIMEOUT_MS, BlueOsWatchLink.attOperationTimeoutMs(false));
        assertEquals(BlueOsWatchLink.STANDBY_ATT_TIMEOUT_MS, BlueOsWatchLink.attOperationTimeoutMs(true));
    }

    @Test public void scanBudgetCooldownAndUnopenedBackoffPreventAndroid30sScanThrottleAndLogChurn() {
        // 1. Rolling 30.5s scan budget caps startScan() at 4 calls per window (below Android AppScanStats' 5/30s limit)
        List<Long> threeScans = List.of(5_500L, 10_500L, 18_500L);
        assertTrue(BlueOsWatchLink.canStartBleScan(23_500L, threeScans));
        assertEquals(0L, BlueOsWatchLink.computeScanBudgetWaitMs(23_500L, threeScans));

        List<Long> fourScans = List.of(5_500L, 10_500L, 18_500L, 23_500L);
        assertFalse(BlueOsWatchLink.canStartBleScan(28_500L, fourScans));
        assertEquals(7_500L, BlueOsWatchLink.computeScanBudgetWaitMs(28_500L, fourScans));
        assertTrue(BlueOsWatchLink.canStartBleScan(36_000L, fourScans));

        // 2. Active RPA scan cooldown (25s) prevents consecutive retry cycles from restarting unfiltered LOW_LATENCY scan,
        //    and preserves passive wakeScan uninterrupted during cooldown direct-connect probes
        assertTrue(BlueOsWatchLink.shouldEscalateToActiveRpaScan(false, true, false, 5_500L, 0L, true));
        assertFalse(BlueOsWatchLink.shouldEscalateToActiveRpaScan(false, true, false, 18_500L, 10_500L, true));
        assertFalse(BlueOsWatchLink.shouldEscalateToActiveRpaScan(false, true, false, 40_000L, 10_500L, false));
        assertTrue(BlueOsWatchLink.shouldEscalateToActiveRpaScan(false, true, false, 36_000L, 10_500L, true));

        assertTrue(BlueOsWatchLink.shouldKeepPassiveWakeScanDuringDirectConnect(false, true, false));
        assertFalse(BlueOsWatchLink.shouldKeepPassiveWakeScanDuringDirectConnect(false, true, true));
        assertFalse(BlueOsWatchLink.shouldKeepPassiveWakeScanDuringDirectConnect(true, true, false));
        assertFalse(BlueOsWatchLink.shouldKeepPassiveWakeScanDuringDirectConnect(false, false, false));

        // 3. Interactive wake resets retries on real screen-off -> screen-on wake or missing wakeScan,
        //    but ignores repeated Activity.onResume callbacks while screen is already interactive & wakeScan is running
        assertTrue(BlueOsWatchLink.shouldResetRetryOnInteractiveWake(false, true, false, true));
        assertTrue(BlueOsWatchLink.shouldResetRetryOnInteractiveWake(true, true, false, false));
        assertFalse(BlueOsWatchLink.shouldResetRetryOnInteractiveWake(true, true, false, true));
        assertFalse(BlueOsWatchLink.shouldResetRetryOnInteractiveWake(false, false, false, true));
        assertFalse(BlueOsWatchLink.shouldResetRetryOnInteractiveWake(false, true, true, false));

        // 4. Sustained unopened watch app backs off to 20s -> 30s at >= 4 misses while keeping initial/recent/BLE-live fast
        assertEquals(2_500L, BlueOsWatchLink.computeReconnectDelayMs(1, false, true, true, false, false));
        assertEquals(5_000L, BlueOsWatchLink.computeReconnectDelayMs(2, false, true, true, false, false));
        assertEquals(10_000L, BlueOsWatchLink.computeReconnectDelayMs(3, false, true, true, false, false));
        assertEquals(20_000L, BlueOsWatchLink.computeReconnectDelayMs(4, false, true, true, false, false));
        assertEquals(30_000L, BlueOsWatchLink.computeReconnectDelayMs(5, false, true, true, false, false));
        assertEquals(30_000L, BlueOsWatchLink.computeReconnectDelayMs(12, false, false, true, false, false));
        assertEquals(3_500L, BlueOsWatchLink.computeReconnectDelayMs(6, false, false, true, true, false));
        assertEquals(10_000L, BlueOsWatchLink.computeReconnectDelayMs(6, false, false, true, false, true));

        // 5. Status prompt stays calm on background retries (>= 1 failure) to stop 16s UiEvent ring-buffer churn
        assertEquals("正在复用系统蓝牙连接蓝河手表…", BlueOsWatchLink.directConnectPrompt(true, 0));
        assertEquals("正在连接蓝河手表（请保持手表腕上车控在前台）", BlueOsWatchLink.directConnectPrompt(false, 0));
        assertEquals("等待蓝河手表打开腕上车控（打开表端后自动连接）", BlueOsWatchLink.directConnectPrompt(false, 1));
    }

    @Test public void screenOffActiveConnectScanUsesHardwareWakeFiltersAndForbidsEmptyWildcardFilter() {
        String boundClassic = "C4:12:34:56:CD:03";
        String cachedBleRpa = "6A:11:22:33:44:55";
        String watchName = "vivo WATCH 6 C5F";

        // Interactive screen allows unfiltered short active scan
        assertNull(BlueOsWatchLink.resolveActiveConnectScanFilterSpecs(
                true, boundClassic, cachedBleRpa, watchName));

        // Screen-off active scan must use concrete hardware wake filters and NEVER an empty wildcard filter
        List<BlueOsWatchLink.WakeFilterSpec> screenOffSpecs =
                BlueOsWatchLink.resolveActiveConnectScanFilterSpecs(
                        false, boundClassic, cachedBleRpa, watchName);
        assertNotNull(screenOffSpecs);
        assertEquals(5, screenOffSpecs.size());
        assertTrue(screenOffSpecs.stream().noneMatch(BlueOsWatchLink.WakeFilterSpec::isWildcard));
        assertTrue(screenOffSpecs.stream().anyMatch(s ->
                s.kind() == BlueOsWatchLink.WakeFilterKind.SERVICE_UUID
                        && BlueOsBleFrames.SERVICE_UUID.equals(s.serviceUuid())));
        assertTrue(screenOffSpecs.stream().anyMatch(s ->
                s.kind() == BlueOsWatchLink.WakeFilterKind.SERVICE_DATA
                        && BlueOsBleFrames.SERVICE_UUID.equals(s.serviceUuid())
                        && Arrays.equals(BlueOsBleFrames.ADVERTISE_FOREGROUND_DATA, s.serviceData())));
        assertTrue(screenOffSpecs.stream().anyMatch(s ->
                s.kind() == BlueOsWatchLink.WakeFilterKind.DEVICE_ADDRESS
                        && boundClassic.equals(s.value())));
        assertTrue(screenOffSpecs.stream().anyMatch(s ->
                s.kind() == BlueOsWatchLink.WakeFilterKind.DEVICE_ADDRESS
                        && cachedBleRpa.equals(s.value())));
        assertTrue(screenOffSpecs.stream().anyMatch(s ->
                s.kind() == BlueOsWatchLink.WakeFilterKind.DEVICE_NAME
                        && watchName.equals(s.value())));

        // Duplicate cachedBle == boundAddress is deduplicated cleanly
        List<BlueOsWatchLink.WakeFilterSpec> deduped =
                BlueOsWatchLink.resolveActiveConnectScanFilterSpecs(
                        false, boundClassic, boundClassic.toLowerCase(), "");
        assertNotNull(deduped);
        assertEquals(3, deduped.size());
        assertTrue(deduped.stream().noneMatch(BlueOsWatchLink.WakeFilterSpec::isWildcard));
    }
}
