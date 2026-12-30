package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression tests for Hub #720 vivo BlueOS connect-loop cluster
 * (FB-261228-2UE3 / FRZQ / AS2D / MV7U / MZLF / Y9UY / HWU3) while strictly preserving
 * 20B ATT coexistence with {@code com.vivo.health} and system notifications.
 */
public final class BlueOsConnectLoopClusterTest {

    @Test
    public void compact20BHelloReplyCutsChunkCountBelow19AndDefersThemeToFirstStatusReply() throws Exception {
        // Coexistence hard requirement: never force dynamic MTU on shared vivo Health links
        assertFalse("BlueOS must keep dynamic MTU disabled by default for vivo Health coexistence",
                BlueOsWatchLink.DEFAULT_DYNAMIC_MTU_ENABLED);

        JSONObject theme = new JSONObject()
                .put("themeId", "sky")
                .put("mode", "schedule")
                .put("variant", "night")
                .put("dayStartMinute", 360)
                .put("nightStartMinute", 1080);
        JSONObject bandDisplay = new JSONObject()
                .put("twoPage", false)
                .put("revision", 2);
        JSONObject dial = new JSONObject()
                .put("v", 1)
                .put("rev", 5)
                .put("car", "auto")
                .put("title", true)
                .put("settings", true)
                .put("scale", "L")
                .put("hero", "range")
                .put("slots", new JSONArray()
                        .put("lynk_unlock")
                        .put("lynk_window")
                        .put("lynk_kjck"));

        JSONObject fullHello = BandMessage.helloReply("hello_1_650124", "1.1.1")
                .put("brand", "LYNKCO")
                .put("brandName", "领克")
                .put("vehicleId", "veh_lynk_01")
                .put("vehicleType", "car")
                .put("haptics", true)
                .put("trigger", "dialog")
                .put("theme", theme)
                .put("dial", dial);
        GarageApp.applyBlueOsHelloFields(fullHello, theme, bandDisplay, false);
        List<byte[]> bloatedChunks = BlueOsBleFrames.packetizePhoneMessage(1, fullHello.toString());
        assertTrue("Bloated hello-reply exceeded 35 chunks at 20B ATT", bloatedChunks.size() >= 35);

        JSONObject compactHello = BandMessage.helloReply("hello_1_650124", "1.1.1")
                .put("brand", "LYNKCO")
                .put("brandName", "领克")
                .put("vehicleId", "veh_lynk_01")
                .put("vehicleType", "car")
                .put("haptics", true)
                .put("trigger", "dialog")
                .put("theme", theme)
                .put("dial", dial);
        GarageApp.applyBlueOsHelloFields(compactHello, null, null, false);
        GarageApp.compactBlueOsHelloReplyFor20B(compactHello);

        String compactWire = compactHello.toString();
        int utf8Bytes = compactWire.getBytes(StandardCharsets.UTF_8).length;
        List<byte[]> compactChunks = BlueOsBleFrames.packetizePhoneMessage(2, compactWire);
        assertTrue("Compact 20B hello-reply must stay <= 300B (was " + utf8Bytes + "B)", utf8Bytes <= 300);
        assertTrue("Compact 20B hello-reply must stay <= 19 chunks so legacy 5000ms watches finish in <3s",
                compactChunks.size() <= 19);

        assertEquals("hello-reply", compactHello.getString("type"));
        assertEquals("hello_1_650124", compactHello.getString("id"));
        assertEquals("1.1.1", compactHello.getString("phoneApp"));
        assertEquals(1, compactHello.getInt("protocol"));
        assertEquals("LYNKCO", compactHello.getString("brand"));
        assertEquals("领克", compactHello.getString("brandName"));
        assertEquals("veh_lynk_01", compactHello.getString("vehicleId"));
        assertTrue(compactHello.getJSONArray("features").length() >= 8);
        assertFalse(compactHello.has("dial"));
        assertFalse(compactHello.has("theme"));
        assertFalse(compactHello.has("bandDisplay"));
        assertFalse(compactHello.has("haptics"));
        assertFalse(compactHello.has("trigger"));
        assertFalse(compactHello.has("vehicleType"));

        // Deferred theme is delivered once on the first status reply and deduplicated thereafter
        WearSessionRegistry registry = new WearSessionRegistry();
        WearTransport.Session session = new WearTransport.Session(ModuleRegistry.Wear.BLUEOS_BLE, "blueos:C0:07", 1L);
        registry.recordHello(session, "1.1.0", false);
        assertNotNull("First status reply after compact 20B hello-reply must carry theme",
                registry.filterUnchangedBlueOsStateTheme(session, new JSONObject(theme.toString())));
        assertNotNull("A duplicate request before transport completion must still include the theme",
                registry.filterUnchangedBlueOsStateTheme(session, theme));
        registry.recordBlueOsTheme(session, theme);
        assertNull("Subsequent routine status replies must deduplicate unchanged theme",
                registry.filterUnchangedBlueOsStateTheme(session, new JSONObject(theme.toString())));
    }

    @Test
    public void outboundLaneClassificationEvictsSupersededHelloReplyAndDuplicateConfigPushes() {
        assertEquals(BlueOsWatchLink.OutboundLane.HELLO_REPLY,
                BlueOsWatchLink.classifyOutboundLane("{\"v\":1,\"type\":\"hello-reply\",\"id\":\"hello_2\"}"));
        assertEquals(BlueOsWatchLink.OutboundLane.CONFIG_PUSH,
                BlueOsWatchLink.classifyOutboundLane("{\"v\":1,\"type\":\"config\",\"id\":\"cfg_1\"}"));
        assertEquals(BlueOsWatchLink.OutboundLane.NORMAL,
                BlueOsWatchLink.classifyOutboundLane("{\"v\":1,\"type\":\"reply\",\"id\":\"st_1\",\"status\":\"ready\"}"));
        assertEquals(BlueOsWatchLink.OutboundLane.NORMAL,
                BlueOsWatchLink.classifyOutboundLane("{\"v\":1,\"type\":\"execute_ack\",\"id\":\"exec_1\"}"));

        // Fresh HELLO_REPLY supersedes stale HELLO_REPLY and pre-handshake CONFIG_PUSH chunks, never NORMAL replies
        assertTrue(BlueOsWatchLink.shouldEvictQueuedOutboundLane(
                BlueOsWatchLink.OutboundLane.HELLO_REPLY, BlueOsWatchLink.OutboundLane.HELLO_REPLY));
        assertTrue(BlueOsWatchLink.shouldEvictQueuedOutboundLane(
                BlueOsWatchLink.OutboundLane.CONFIG_PUSH, BlueOsWatchLink.OutboundLane.HELLO_REPLY));
        assertFalse(BlueOsWatchLink.shouldEvictQueuedOutboundLane(
                BlueOsWatchLink.OutboundLane.NORMAL, BlueOsWatchLink.OutboundLane.HELLO_REPLY));
        assertFalse(BlueOsWatchLink.shouldEvictQueuedOutboundLane(
                BlueOsWatchLink.OutboundLane.INTERNAL, BlueOsWatchLink.OutboundLane.HELLO_REPLY));

        // Fresh CONFIG_PUSH supersedes older queued CONFIG_PUSH (e.g. MV7U 2ms double config), never HELLO_REPLY or NORMAL
        assertTrue(BlueOsWatchLink.shouldEvictQueuedOutboundLane(
                BlueOsWatchLink.OutboundLane.CONFIG_PUSH, BlueOsWatchLink.OutboundLane.CONFIG_PUSH));
        assertFalse(BlueOsWatchLink.shouldEvictQueuedOutboundLane(
                BlueOsWatchLink.OutboundLane.HELLO_REPLY, BlueOsWatchLink.OutboundLane.CONFIG_PUSH));
        assertFalse(BlueOsWatchLink.shouldEvictQueuedOutboundLane(
                BlueOsWatchLink.OutboundLane.NORMAL, BlueOsWatchLink.OutboundLane.CONFIG_PUSH));
    }

    @Test
    public void deferredAsyncTransportFiresOnCompleteOnlyAfterFinalDeliveryAndSkipsOnFailure() {
        final List<Runnable> pendingCompletions = new ArrayList<Runnable>();
        final List<Consumer<String>> pendingFailures = new ArrayList<Consumer<String>>();

        WearTransport chunkedTransport = new WearTransport() {
            @Override public Availability probe() { return Availability.READY; }
            @Override public void connect() {}
            @Override public void close() {}
            @Override public String status() { return "已收到手表消息"; }
            @Override public List<String> connectedDevices() {
                List<String> list = new ArrayList<String>();
                list.add("vivo WATCH 5");
                return list;
            }
            @Override public void send(String node, String text, Consumer<String> onFailure) {
                send(node, text, null, onFailure);
            }
            @Override public void send(String node, String text, Runnable onComplete, Consumer<String> onFailure) {
                pendingCompletions.add(onComplete);
                pendingFailures.add(onFailure);
            }
        };

        WearLink link = new WearLink(
                null, null, null,
                (s, data) -> {},
                s -> {},
                () -> {},
                (t, d, w) -> {});
        WearTransport.Session session = new WearTransport.Session(ModuleRegistry.Wear.BLUEOS_BLE, "blueos:C0:07", 7L);
        link.attachSession(session, chunkedTransport);
        link.confirm(session);

        final AtomicInteger deliveredCount = new AtomicInteger();
        final AtomicBoolean failedFlag = new AtomicBoolean(false);
        link.send(session, "{\"v\":1,\"type\":\"hello-reply\"}",
                new Runnable() {
                    @Override public void run() { deliveredCount.incrementAndGet(); }
                },
                new Consumer<String>() {
                    @Override public void accept(String reason) { failedFlag.set(true); }
                });

        // Must NOT log outbound completion at enqueue time before BLE chunks finish
        assertEquals(0, deliveredCount.get());
        assertFalse(failedFlag.get());

        // Simulating final chunk ACK triggers onComplete exactly once
        pendingCompletions.get(0).run();
        assertEquals(1, deliveredCount.get());

        // Default synchronous transport failing immediately must NOT fire onComplete
        WearTransport failingSyncTransport = new WearTransport() {
            @Override public Availability probe() { return Availability.UNAVAILABLE; }
            @Override public void connect() {}
            @Override public void close() {}
            @Override public String status() { return ""; }
            @Override public List<String> connectedDevices() { return new ArrayList<String>(); }
            @Override public void send(String node, String text, Consumer<String> onFailure) {
                onFailure.accept("not_connected");
            }
        };
        final AtomicBoolean syncComplete = new AtomicBoolean(false);
        final AtomicBoolean syncFailed = new AtomicBoolean(false);
        failingSyncTransport.send("node", "{}",
                new Runnable() {
                    @Override public void run() { syncComplete.set(true); }
                },
                new Consumer<String>() {
                    @Override public void accept(String reason) { syncFailed.set(true); }
                });
        assertTrue(syncFailed.get());
        assertFalse(syncComplete.get());
    }

    @Test
    public void invalidHandleErrorsFailFastAndPassiveBoundWakePreservesCoexistenceServiceMissingBackoff() {
        // 0x01 (ATT_ERR_INVALID_HANDLE -> ble_write_1 in 2UE3) and 0x0A (ATT_ERR_ATTR_NOT_FOUND) must NOT waste 3.15s retrying
        assertFalse(BlueOsWatchLink.isRetryableAttStatus(BlueOsWatchLink.GATT_INVALID_HANDLE));
        assertFalse(BlueOsWatchLink.isRetryableAttStatus(BlueOsWatchLink.GATT_ATTRIBUTE_NOT_FOUND));
        assertTrue(BlueOsWatchLink.isInvalidHandleFailureReason("write_status_1"));
        assertTrue(BlueOsWatchLink.isInvalidHandleFailureReason("read_status_1"));
        assertTrue(BlueOsWatchLink.isInvalidHandleFailureReason("write_status_10"));
        assertFalse(BlueOsWatchLink.isInvalidHandleFailureReason("write_status_133"));

        // Invalid-handle teardown suppresses immediate BOUND_ADDRESS_ONLY wake storm even after a confirmed frame
        assertTrue(BlueOsWatchLink.shouldSuppressPassiveBoundWakeAfterFailure(true, "write_status_1"));
        assertTrue(BlueOsWatchLink.shouldSuppressPassiveBoundWakeAfterFailure(true, "read_status_10"));
        assertFalse(BlueOsWatchLink.shouldSuppressPassiveBoundWakeAfterFailure(true, "att_timeout"));

        // Passive BOUND_ADDRESS_ONLY scan match must NEVER reset consecutiveServiceMissing (stops 15s gatt_cache_refresh loop!)
        assertTrue(BlueOsWatchLink.shouldResetServiceMissingOnScanConnect(BlueOsWatchLink.ScanMatchKind.FOREGROUND_SERVICE));
        assertFalse(BlueOsWatchLink.shouldResetServiceMissingOnScanConnect(BlueOsWatchLink.ScanMatchKind.BOUND_ADDRESS_ONLY));
        assertFalse(BlueOsWatchLink.shouldResetServiceMissingOnScanConnect(BlueOsWatchLink.ScanMatchKind.STANDBY_SERVICE));
        assertFalse(BlueOsWatchLink.shouldResetServiceMissingOnScanConnect(BlueOsWatchLink.ScanMatchKind.NONE));

        // Progressive BOUND_ADDRESS_ONLY wake cooldown aligns with coexistence service_missing backoff
        assertEquals(6_000L, BlueOsWatchLink.computePassiveBoundWakeCooldownMs(0, true));
        assertEquals(12_000L, BlueOsWatchLink.computePassiveBoundWakeCooldownMs(1, true));
        assertEquals(20_000L, BlueOsWatchLink.computePassiveBoundWakeCooldownMs(2, true));
        assertEquals(30_000L, BlueOsWatchLink.computePassiveBoundWakeCooldownMs(3, true));
        assertEquals(45_000L, BlueOsWatchLink.computePassiveBoundWakeCooldownMs(3, false));
    }

    @Test
    public void dualModeWatchGt2SpacingVariantsAndRpaPreemptionEliminateActiveScanNoMatch() throws Exception {
        // FB-261228-FRZQ: bound Classic BT name "vivo WATCH GT2 737" vs BLE RPA advertising "vivo WATCH GT 2" / "-BLE" / 10-char prefix
        assertTrue(BlueOsWatchLink.matchesBoundWatchName("vivo WATCH GT2 737", "vivo WATCH GT 2"));
        assertTrue(BlueOsWatchLink.matchesBoundWatchName("vivo WATCH GT2 737", "vivo WATCH GT 2 737"));
        assertTrue(BlueOsWatchLink.matchesBoundWatchName("vivo WATCH GT2 737", "vivo WATCH GT2-BLE"));
        assertTrue(BlueOsWatchLink.matchesBoundWatchName("vivo WATCH GT 2 B4D", "vivo WATCH GT2"));
        assertTrue(BlueOsWatchLink.matchesBoundWatchName("iQOO WATCH GT2 A1B2", "iQOO WATCH GT 2"));
        assertTrue(BlueOsWatchLink.matchesBoundWatchName("vivo WATCH GT B11", "vivo WATCH"));

        // Safety: never cross-match different explicit watch suffixes or different numbered models
        assertFalse(BlueOsWatchLink.matchesBoundWatchName("vivo WATCH GT2 737", "vivo WATCH GT2 888"));
        assertFalse(BlueOsWatchLink.matchesBoundWatchName("vivo WATCH GT2 737", "vivo WATCH GT 2 888"));
        assertFalse(BlueOsWatchLink.matchesBoundWatchName("vivo WATCH 6 C5F", "vivo WATCH 6 999"));
        assertFalse(BlueOsWatchLink.matchesBoundWatchName("vivo WATCH 6 C5F", "vivo WATCH 5"));
        assertFalse(BlueOsWatchLink.matchesBoundWatchName("vivo WATCH GT2 737", "vivo X200"));

        // Extended hardware ScanFilter list includes both "vivo WATCH GT2" and "vivo WATCH GT 2"
        List<BlueOsWatchLink.WakeFilterSpec> gt2Filters = BlueOsWatchLink.buildExtendedWakeScanFilterSpecs(
                "AA:BB:CC:DD:E7:37", "", "vivo WATCH GT2 737");
        boolean hasCompactGt2 = false;
        boolean hasSpacedGt2 = false;
        for (BlueOsWatchLink.WakeFilterSpec spec : gt2Filters) {
            assertFalse(spec.isWildcard());
            if (spec.kind() == BlueOsWatchLink.WakeFilterKind.DEVICE_NAME) {
                if ("vivo WATCH GT2".equals(spec.value())) hasCompactGt2 = true;
                if ("vivo WATCH GT 2".equals(spec.value())) hasSpacedGt2 = true;
            }
        }
        assertTrue(hasCompactGt2);
        assertTrue(hasSpacedGt2);

        BlueOsHandshake attempt = new BlueOsHandshake("watch", (task, ms) -> {}, task -> {});
        // Hearing a distinct BLE RPA while an unverified Classic BR/EDR direct connect is stuck preempts immediately
        assertTrue(BlueOsWatchLink.shouldPreemptInFlightConnectOnWakeScan(
                attempt, false, false, BlueOsWatchLink.ScanMatchKind.BOUND_ADDRESS_ONLY,
                "AA:BB:CC:DD:E7:37", "5E:11:22:33:44:55"));
        assertFalse(BlueOsWatchLink.shouldPreemptInFlightConnectOnWakeScan(
                attempt, false, false, BlueOsWatchLink.ScanMatchKind.BOUND_ADDRESS_ONLY,
                "AA:BB:CC:DD:E7:37", "aa:bb:cc:dd:e7:37"));
        assertFalse(BlueOsWatchLink.shouldPreemptInFlightConnectOnWakeScan(
                attempt, false, true, BlueOsWatchLink.ScanMatchKind.BOUND_ADDRESS_ONLY,
                "AA:BB:CC:DD:E7:37", "5E:11:22:33:44:55"));
        assertTrue(BlueOsWatchLink.shouldPreemptInFlightConnectOnWakeScan(
                attempt, false, true, BlueOsWatchLink.ScanMatchKind.FOREGROUND_SERVICE,
                "AA:BB:CC:DD:E7:37", "AA:BB:CC:DD:E7:37"));

        // FB-261228-HWU3: initial read settle window after reset_write_ok
        assertEquals(80L, BlueOsWatchLink.INITIAL_READ_SETTLE_MS);
        Path linkPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/BlueOsWatchLink.java",
                "src/main/java/com/otrong/carcontrol/phone/BlueOsWatchLink.java");
        String src = new String(Files.readAllBytes(linkPath), StandardCharsets.UTF_8);
        assertTrue(src.contains("schedulePoll(INITIAL_READ_SETTLE_MS)"));
    }

    @Test public void wakeCannotInterruptDiscoveryOrMtuEvenWithServiceBeacon() {
        BlueOsHandshake attempt = new BlueOsHandshake("watch", (task, ms) -> {}, task -> {});
        assertTrue(attempt.beginDiscovery(false, () -> {}));
        assertFalse(BlueOsWatchLink.shouldPreemptInFlightConnectOnWakeScan(
                attempt, false, false, BlueOsWatchLink.ScanMatchKind.BOUND_ADDRESS_ONLY, "A", "B"));
        assertTrue(attempt.servicesDiscovered());
        attempt.awaitMtu(() -> {});
        assertFalse(BlueOsWatchLink.shouldPreemptInFlightConnectOnWakeScan(
                attempt, false, false, BlueOsWatchLink.ScanMatchKind.FOREGROUND_SERVICE, "A", "B"));
    }

    @Test public void supersedingMessagesKeepStartedFragmentsThroughRetryAndPacing() {
        for (BlueOsWatchLink.OutboundLane lane : new BlueOsWatchLink.OutboundLane[] {
                BlueOsWatchLink.OutboundLane.HELLO_REPLY, BlueOsWatchLink.OutboundLane.CONFIG_PUSH}) {
            ArrayDeque<BlueOsWatchLink.AttOp> queue = new ArrayDeque<>();
            BlueOsWatchLink.OutboundMessage started = new BlueOsWatchLink.OutboundMessage(lane);
            BlueOsWatchLink.OutboundMessage stale = new BlueOsWatchLink.OutboundMessage(lane);
            for (BlueOsWatchLink.OutboundMessage message : new BlueOsWatchLink.OutboundMessage[]{started, stale}) {
                for (byte i = 1; i <= 18; i++) {
                    queue.add(new BlueOsWatchLink.AttOp(BlueOsWatchLink.OpKind.WRITE, message,
                            new byte[]{i}, () -> {}, reason -> {}));
                }
            }
            for (int i = 1; i <= 9; i++) assertEquals(i, BlueOsWatchLink.takeNextAtt(queue).payload()[0]);
            assertTrue(BlueOsWatchLink.evictSupersededOutboundOps(queue, lane));
            assertEquals(9, queue.size());
            queue.addFirst(BlueOsWatchLink.takeNextAtt(queue));
            assertFalse(BlueOsWatchLink.evictSupersededOutboundOps(queue, BlueOsWatchLink.OutboundLane.HELLO_REPLY));
            for (int i = 10; i <= 18; i++) {
                BlueOsWatchLink.AttOp next = BlueOsWatchLink.takeNextAtt(queue);
                assertEquals(started, next.message());
                assertEquals(i, next.payload()[0]);
            }
            assertTrue(queue.isEmpty());
        }
    }

    private static Path resolveProjectFile(String fromRepoRoot, String fromModuleDir) {
        Path p1 = Paths.get(fromModuleDir);
        if (Files.isRegularFile(p1)) return p1;
        Path p2 = Paths.get("app", fromModuleDir);
        if (Files.isRegularFile(p2)) return p2;
        return Paths.get("..", fromRepoRoot);
    }
}
