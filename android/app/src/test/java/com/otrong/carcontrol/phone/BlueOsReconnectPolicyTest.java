package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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

        assertTrue(BlueOsWatchLink.shouldEscalateToActiveRpaScan(false, true));
        assertFalse(BlueOsWatchLink.shouldEscalateToActiveRpaScan(false, false));
        assertFalse(BlueOsWatchLink.shouldEscalateToActiveRpaScan(true, true));

        assertEquals(650L, BlueOsWatchLink.GATT_REFRESH_REDISCOVER_MS);
        assertEquals(4_000L, BlueOsWatchLink.DIRECT_CONNECT_WATCHDOG_MS);
        assertEquals(5_000L, BlueOsWatchLink.ACTIVE_SCAN_WINDOW_MS);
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
}
