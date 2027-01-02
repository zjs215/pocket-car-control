package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Strict Java 8 regression suite for FB-270102-PVRP (NIO v2 FOREGROUND_BLOCKED wearable prompt
 * + Xiaomi Band 9 Pro rapid hello/disconnect & empty-node flap throttling and diagnostic summary;
 * pure JUnit4, zero Robolectric, zero Java 9+ APIs).
 */
public final class FeedbackPvrpWearForegroundBlockAndFlapThrottleTest {

    @Test
    public void nioGlobalForegroundBlockPopulatesClearWearControlNoticeAndPerButtonBlockedReasons() throws Exception {
        BrandPack nioPack = BrandPack.parse(new JSONObject(readRepoString(new String[]{
                "../../brand-packs/nio.json",
                "../brand-packs/nio.json",
                "brand-packs/nio.json"
        })));
        BrandConfig nio = new BrandConfig(nioPack);
        assertTrue(nio.controls.foregroundLaunch());

        Map<CarAction, BrandAdapter.Control> controls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        controls.put(CarAction.LOCK, readyControl(11, "ll_control_1", "上锁车门", WidgetTree.UNLOCKED, ControlDirection.LOCK));
        controls.put(CarAction.CLIMATE, readyControl(11, "ll_control_2", "开启空调", "", ControlDirection.OPEN));
        controls.put(CarAction.TRUNK, readyControl(11, "ll_control_3", "开启尾门", "", ControlDirection.OPEN));
        controls.put(CarAction.FIND, readyControl(11, "ll_control_4", "寻车", "", null));

        ShizukuJump.PrereqSnapshot shizukuNotInstalled = null;

        // 1. User has NOT enabled "允许跳转官方 App 执行" -> mapped preserved, available=[], clear controlNotice + blocked
        JSONObject blockedReply = new JSONObject();
        JSONArray blockedAvailable = new JSONArray();
        WearWireState.populateLiveControlsAndAssets(
                blockedReply,
                blockedAvailable,
                new WearWireState.LiveControlsInput(
                        nio,
                        controls,
                        EnumSet.noneOf(CarAction.class),
                        "",
                        false,
                        true,
                        ActionRouter.ControlPause.NONE,
                        false,
                        false,
                        true,
                        true,
                        false,
                        false,
                        Collections.<String, CarImage.Packaged>emptyMap(),
                        null,
                        null,
                        false,
                        true,
                        false,
                        false,
                        false,
                        false,
                        shizukuNotInstalled,
                        null));

        assertEquals(0, blockedAvailable.length());
        assertEquals(4, blockedReply.getJSONArray("mapped").length());
        String notice = blockedReply.optString("controlNotice");
        assertTrue("Expected clear NIO foreground notice, got: " + notice,
                notice.contains("蔚来") && notice.contains("允许跳转官方 App 执行"));
        JSONObject blockedMap = blockedReply.optJSONObject("blocked");
        assertNotNull(blockedMap);
        assertTrue(blockedMap.optString("lock").contains("允许跳转官方 App 执行"));
        assertTrue(blockedMap.optString("climate").contains("允许跳转官方 App 执行"));
        assertTrue(blockedMap.optString("trunk").contains("允许跳转官方 App 执行"));
        assertTrue(blockedMap.optString("find").contains("允许跳转官方 App 执行"));

        // 2. User enables "允许跳转官方 App 执行" -> notice cleared and all 4 controls become available
        JSONObject enabledReply = new JSONObject();
        JSONArray enabledAvailable = new JSONArray();
        WearWireState.populateLiveControlsAndAssets(
                enabledReply,
                enabledAvailable,
                new WearWireState.LiveControlsInput(
                        nio,
                        controls,
                        EnumSet.noneOf(CarAction.class),
                        "",
                        false,
                        true,
                        ActionRouter.ControlPause.NONE,
                        false,
                        false,
                        true,
                        true,
                        false,
                        false,
                        Collections.<String, CarImage.Packaged>emptyMap(),
                        null,
                        null,
                        false,
                        true,
                        false,
                        false,
                        false,
                        true,
                        shizukuNotInstalled,
                        null));

        assertEquals("", enabledReply.optString("controlNotice"));
        assertEquals(4, enabledAvailable.length());
    }

    @Test
    public void hybridActionLevelForegroundPackKeepsBackgroundControlsAvailableWhenSwitchOff() throws Exception {
        JSONObject hybridJson = new JSONObject(readRepoString(new String[]{
                "../../brand-packs/trumpchi.json",
                "../brand-packs/trumpchi.json",
                "brand-packs/trumpchi.json"
        }));
        JSONArray foregroundActions = new JSONArray();
        foregroundActions.put("trunk");
        hybridJson.getJSONObject("controls").put("foregroundLaunchActions", foregroundActions);
        BrandConfig hybridBrand = new BrandConfig(BrandPack.parse(hybridJson));
        assertFalse(hybridBrand.controls.foregroundLaunch());
        assertTrue(hybridBrand.controls.hasActionLevelForegroundRules());

        Map<CarAction, BrandAdapter.Control> controls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        controls.put(CarAction.LOCK, readyControl(21, "iv_02", "上锁", "", ControlDirection.LOCK));
        controls.put(CarAction.TRUNK, readyControl(21, "iv_04", "开启尾门", "", ControlDirection.OPEN));

        JSONObject reply = new JSONObject();
        JSONArray available = new JSONArray();
        WearWireState.populateLiveControlsAndAssets(
                reply,
                available,
                new WearWireState.LiveControlsInput(
                        hybridBrand,
                        controls,
                        EnumSet.noneOf(CarAction.class),
                        "",
                        false,
                        true,
                        ActionRouter.ControlPause.NONE,
                        false,
                        false,
                        true,
                        true,
                        false,
                        false,
                        Collections.<String, CarImage.Packaged>emptyMap(),
                        null,
                        null,
                        false,
                        true,
                        false,
                        false,
                        false,
                        false,
                        null,
                        null));

        assertEquals("", reply.optString("controlNotice"));
        assertEquals(1, available.length());
        assertEquals("lock", available.getString(0));
        JSONObject blocked = reply.optJSONObject("blocked");
        assertNotNull(blocked);
        assertTrue(blocked.optString("trunk").contains("允许跳转官方 App 执行"));
    }

    @Test
    public void xiaomiLinkDefersSingleTransientEmptyPollAndThrottlesRepeatedEmptyDiagSpam() {
        // 1. First transient empty poll while service bound, listener active, and no ACL disconnect -> defer!
        assertTrue(XiaomiLink.shouldDeferTransientEmptyNodesDisconnect(
                true, true, true, true, false, false));

        // 2. Second consecutive empty poll (alreadyDeferredOnce=true), explicit ACL disconnect, or unbound service -> disconnect immediately
        assertFalse(XiaomiLink.shouldDeferTransientEmptyNodesDisconnect(
                true, true, true, true, false, true));
        assertFalse(XiaomiLink.shouldDeferTransientEmptyNodesDisconnect(
                true, true, true, true, true, false));
        assertFalse(XiaomiLink.shouldDeferTransientEmptyNodesDisconnect(
                true, true, true, false, false, false));
        assertFalse(XiaomiLink.shouldDeferTransientEmptyNodesDisconnect(
                true, false, false, true, false, false));

        // 3. Empty-nodes diagnostic log cooldown across intermittent flaps (3-minute window)
        XiaomiLink.EmptyNodesLogDecision d1 = XiaomiLink.evaluateEmptyNodesLogThrottle(
                "EMPTY_ACL_UP", "", -1L, 10_000L, 0);
        assertTrue(d1.emitLog());
        assertEquals(0, d1.mergedFlapCount());

        // Flaps at +30s and +75s within 3-minute cooldown are suppressed & counted
        XiaomiLink.EmptyNodesLogDecision d2 = XiaomiLink.evaluateEmptyNodesLogThrottle(
                "EMPTY_ACL_UP", d1.nextSignature(), d1.nextLoggedElapsedMs(), 40_000L, d1.nextSuppressedCount());
        assertFalse(d2.emitLog());
        assertEquals(1, d2.nextSuppressedCount());

        XiaomiLink.EmptyNodesLogDecision d3 = XiaomiLink.evaluateEmptyNodesLogThrottle(
                "EMPTY_ACL_UP", d2.nextSignature(), d2.nextLoggedElapsedMs(), 85_000L, d2.nextSuppressedCount());
        assertFalse(d3.emitLog());
        assertEquals(2, d3.nextSuppressedCount());

        // After 3-minute cooldown expires, emits once with merged flap count = 2 and resets suppressed counter
        XiaomiLink.EmptyNodesLogDecision d4 = XiaomiLink.evaluateEmptyNodesLogThrottle(
                "EMPTY_ACL_UP", d3.nextSignature(), d3.nextLoggedElapsedMs(),
                10_000L + XiaomiLink.EMPTY_NODES_DIAG_COOLDOWN_MS, d3.nextSuppressedCount());
        assertTrue(d4.emitLog());
        assertEquals(2, d4.mergedFlapCount());
        assertEquals(0, d4.nextSuppressedCount());
    }

    @Test
    public void throttlesRedundantUiRefreshOnRapidIdenticalHelloBurstsWhileHonoringVersionOrSessionChanges() {
        WearTransport.Session s1 = new WearTransport.Session(ModuleRegistry.Wear.VELA, "node-7f22", 1L);
        WearTransport.Session s2 = new WearTransport.Session(ModuleRegistry.Wear.VELA, "node-7f22", 2L);

        // 16:53:38 first hello -> refreshes UI
        assertTrue(GarageApp.shouldRefreshUiOnWearHello(false, ModuleRegistry.Wear.VELA, null, s1, -1L, 1_000L));
        // 16:53:46 (+8s) & 16:53:49 (+11s) unchanged-version repeat hello on same session -> throttled
        assertFalse(GarageApp.shouldRefreshUiOnWearHello(false, ModuleRegistry.Wear.VELA, s1, s1, 1_000L, 9_000L));
        assertFalse(GarageApp.shouldRefreshUiOnWearHello(false, ModuleRegistry.Wear.VELA, s1, s1, 1_000L, 12_000L));
        // 16:53:59 (+21s >= 15s) -> allowed
        assertTrue(GarageApp.shouldRefreshUiOnWearHello(false, ModuleRegistry.Wear.VELA, s1, s1, 1_000L, 22_000L));
        // Version change or new session generation -> always allowed immediately
        assertTrue(GarageApp.shouldRefreshUiOnWearHello(true, ModuleRegistry.Wear.VELA, s1, s1, 1_000L, 2_000L));
        assertTrue(GarageApp.shouldRefreshUiOnWearHello(false, ModuleRegistry.Wear.VELA, s1, s2, 1_000L, 2_000L));
    }

    @Test
    public void wearWireEventRingCoalescesHandshakeBurstsPreservesControlActionsAndEmitsFlapSummary() {
        FeedbackDiagnosticProbes.WearWireEventRing ring = new FeedbackDiagnosticProbes.WearWireEventRing();
        WearTransport.Session vela = new WearTransport.Session(
                ModuleRegistry.Wear.VELA, "7c49eb1122337f22", 1L);
        long t0 = 1_767_343_500_000L; // 16:45:00 CST

        // Real user control attempt before a storm of rapid hello/disconnect cycles
        ring.recordInbound(t0, vela, "hello", "ver=1.1.12 lite=true");
        ring.recordOutbound(t0 + 40L, vela, "hello-reply", "ver=1.1.14 brand=NIO");
        ring.recordInbound(t0 + 120L, vela, "prepare", "action=lock");
        ring.recordOutbound(t0 + 160L, vela, "blocked", "req=prepare/lock");

        // 10 rapid 4-second burst handshakes (40 frames if uncoalesced, which would otherwise evict prepare/blocked!)
        long cursor = t0 + 2_000L;
        for (int i = 0; i < 10; i++) {
            ring.recordInbound(cursor, vela, "hello", "ver=1.1.12 lite=true");
            ring.recordOutbound(cursor + 30L, vela, "hello-reply", "ver=1.1.14 brand=NIO");
            ring.recordInbound(cursor + 80L, vela, "status", "");
            cursor += 4_000L;
        }
        ring.recordInbound(cursor + 1_000L, vela, "disconnect", "穿戴会话断开");
        ring.recordInbound(cursor + 5_000L, vela, "hello", "ver=1.1.12 lite=true");
        ring.recordInbound(cursor + 6_000L, vela, "disconnect", "穿戴会话断开");

        String formatted = ring.formatSection();
        assertTrue("Expected flap summary header, got:\n" + formatted,
                formatted.contains("[重连抖动汇总] hello=12次 / disconnect=2次"));
        assertTrue(formatted.contains("折叠重复握手帧="));
        assertTrue("Real prepare/blocked action must survive burst coalescing:\n" + formatted,
                formatted.contains("| prepare — action=lock"));
        assertTrue(formatted.contains("| blocked — req=prepare/lock"));
        assertFalse("Full raw node ID must remain redacted", formatted.contains("7c49eb1122337f22"));
    }

    private static BrandAdapter.Control readyControl(
            int cardId,
            String slot,
            String title,
            String lockState,
            ControlDirection dir) {
        BrandAdapter.Target target = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 1L, slot, "fp_" + slot, title, lockState, dir, null, 1L);
        return new BrandAdapter.Control(target, "", "", title, dir, dir == null);
    }

    private static String readRepoString(String[] candidatePaths) throws IOException {
        File target = null;
        for (int i = 0; i < candidatePaths.length; i++) {
            File f = new File(candidatePaths[i]);
            if (f.isFile()) {
                target = f;
                break;
            }
        }
        assertNotNull("Missing repository file: " + candidatePaths[0], target);
        FileInputStream in = new FileInputStream(target);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } finally {
            in.close();
        }
    }
}
