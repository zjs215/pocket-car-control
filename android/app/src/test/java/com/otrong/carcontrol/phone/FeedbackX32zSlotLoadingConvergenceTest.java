package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Pure Java 8 compatible regression tests (zero Robolectric, zero Java 9+ APIs) for feedback ticket
 * FB-270102-X32Z (Geely Galaxy 2.1.0 / OPPO Watch X2 / phone 1.1.12):
 * <ul>
 *   <li>Empirical micro-window evidence: {@code window_vent@wgFun4Container} redrawn at +5133ms
 *       ({@code rev+4}, official timestamp unchanged, motion {@code 已插枪}, slot {@code ready->loading},
 *       no lock/status text flip) triggers one-shot background widget refresh probe without breaking
 *       confirmation interception;</li>
 *   <li>Follow-up refresh verification upgrades inconclusive receipt to {@code VERIFIED} when the
 *       official widget flips target direction, or {@code FAILURE} on official failure, never faking
 *       optimistic success;</li>
 *   <li>Stalled {@code slotLoading} ({@code wg_view_fun_loading} remaining {@code VISIBLE} at +86s in
 *       {@code X32Z-snap.json}) converges out of infinite {@code "loading"} to {@code "unknown"}
 *       ({@code target == null}), terminating perpetual spinner &amp; 1.5s fast-polling while strictly
 *       blocking blind clicks even when {@code switchStateCheck == false}.</li>
 * </ul>
 */
public final class FeedbackX32zSlotLoadingConvergenceTest {

    @Test
    public void x32zMicroWindowTimeoutWithStuckSlotLoadingTriggersFollowUpRefreshWithoutBypassingConfirm() {
        long stuckOfficialTs = 1_767_321_960_000L; // 2027-01-02 10:46 CST
        VehicleStatus galaxyPluggedReading = new VehicleStatus(
                420, 420, null, 82, null, "已插枪", stuckOfficialTs, "01-02 10:46");
        String coreSig = WidgetReadBackJudge.buildSettledCoreSignature(galaxyPluggedReading, "已插枪");

        BrandAdapter.Target preVentTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 23, 87L, "wgFun4Container", "fp_vent_open",
                "开启车窗", "", ControlDirection.OPEN, null, 0L);
        ActionRouter.Dispatch wearVentDispatch = new ActionRouter.Dispatch(
                23, 87L, stuckOfficialTs + 102_000L, CarAction.WINDOW_VENT, "wgFun4Container",
                preVentTarget.key(), null, null, null, ControlDirection.OPEN,
                ActionRouter.LegacyEntry.WEAR, false, false, "已插枪", "veh-galaxy-x32z", stuckOfficialTs);

        // At +5133ms: rev 87 -> 91 (rev+4), official timestamp stuck, slot ready -> loading, motion still "已插枪"
        BrandAdapter.Control stuckLoadingSlot = new BrandAdapter.Control(
                null, "加载中", "loading", "窗微开", null, false, "wgFun4Container");
        WidgetReadBackJudge.Verdict timeoutVerdict = WidgetReadBackJudge.evaluateControl(
                wearVentDispatch, "veh-galaxy-x32z", stuckLoadingSlot, 91L, stuckOfficialTs,
                coreSig, coreSig, "已插枪", true, true, false, false, false);
        assertEquals(WidgetReadBackJudge.Verdict.REDRAWN_PENDING_CONFIRM, timeoutVerdict);

        FeedbackDiagnosticProbes.ControlTraceOutcome traceOutcome = ActionRouter.resolveControlMicroTraceOutcome(
                "", false, true, true, ActionRouter.ReadBackVerdict.REFRESHED_PENDING_VERIFY,
                stuckOfficialTs, stuckOfficialTs);
        assertEquals(FeedbackDiagnosticProbes.ControlTraceOutcome.WIDGET_UPDATED, traceOutcome);
        assertEquals(
                "官方卡片无锁态文本翻转，已回刷待核状态",
                ActionRouter.resolveControlMicroTraceNote(
                        traceOutcome, true, ActionRouter.ReadBackVerdict.REFRESHED_PENDING_VERIFY,
                        87L, 91L, stuckOfficialTs, stuckOfficialTs));

        // 1. Eligible stuck-loading timeout triggers background follow-up refresh
        assertTrue(ActionRouter.shouldTriggerPostTimeoutLoadingRefresh(
                true, true, false, false, ActionRouter.LegacyEntry.WEAR,
                "", timeoutVerdict, true, false));
        assertTrue(ActionRouter.shouldTriggerPostTimeoutLoadingRefresh(
                true, true, false, false, ActionRouter.LegacyEntry.PHONE_WIDGET,
                "", WidgetReadBackJudge.Verdict.NO_UPDATE, true, false));

        // 2. Safety gates: NEVER trigger follow-up refresh when official confirmation overlay or
        //    phone confirmation / another in-flight command is active, or when foregroundLaunch / failure / matched
        assertFalse("Must NEVER disturb an active official confirmation overlay",
                ActionRouter.shouldTriggerPostTimeoutLoadingRefresh(
                        true, true, true, false, ActionRouter.LegacyEntry.WEAR,
                        "", timeoutVerdict, true, false));
        assertFalse("Must NEVER collide with pending phone prompt or overlapping observation",
                ActionRouter.shouldTriggerPostTimeoutLoadingRefresh(
                        true, true, false, false, ActionRouter.LegacyEntry.WEAR,
                        "", timeoutVerdict, true, true));
        assertFalse("Foreground-launch handoffs must not background-refresh over official app",
                ActionRouter.shouldTriggerPostTimeoutLoadingRefresh(
                        true, true, false, true, ActionRouter.LegacyEntry.WEAR,
                        "", timeoutVerdict, true, false));
        assertFalse("Already verified target state needs no extra refresh",
                ActionRouter.shouldTriggerPostTimeoutLoadingRefresh(
                        true, true, false, false, ActionRouter.LegacyEntry.WEAR,
                        "", WidgetReadBackJudge.Verdict.TARGET_MATCHED, true, false));
        assertFalse("Official failure banner must not be masked by follow-up refresh",
                ActionRouter.shouldTriggerPostTimeoutLoadingRefresh(
                        true, true, false, false, ActionRouter.LegacyEntry.WEAR,
                        "指令执行失败", timeoutVerdict, true, false));
        assertFalse("Settled non-loading slot needs no loading-recovery refresh",
                ActionRouter.shouldTriggerPostTimeoutLoadingRefresh(
                        true, true, false, false, ActionRouter.LegacyEntry.WEAR,
                        "", timeoutVerdict, false, false));
        assertFalse("Dedicated Lynk/Generic proximity refresh paths do not double-trigger",
                ActionRouter.shouldTriggerPostTimeoutLoadingRefresh(
                        true, true, false, false, ActionRouter.LegacyEntry.GENERIC_PROXIMITY,
                        "", timeoutVerdict, true, false));
    }

    @Test
    public void postTimeoutRefreshUpgradesReceiptOnlyOnGenuineVerifiedFlipOrOfficialFailure() {
        long t0 = 1_767_321_960_000L;
        ControlReceipts receipts = new ControlReceipts();

        // Case A: 5s observation finished as UPDATED ("已刷新，状态待确认"), then follow-up refresh flips
        //         wgFun4Container OPEN -> CLOSE ("车窗未关") -> genuine TARGET_MATCHED -> upgrades to VERIFIED
        ControlReceipts.Entry updatedEntry = receipts.begin(
                "veh-galaxy-x32z", t0, "穿戴 · 车窗微开", ControlReceipts.Stage.WAITING);
        updatedEntry.finish(ControlReceipts.Stage.UPDATED);
        assertTrue(receipts.render("veh-galaxy-x32z", true).contains("已刷新，状态待确认"));

        BrandAdapter.Target preVentTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 23, 87L, "wgFun4Container", "fp_vent_open",
                "开启车窗", "", ControlDirection.OPEN, null, 0L);
        ActionRouter.Dispatch wearVentDispatch = new ActionRouter.Dispatch(
                23, 87L, t0, CarAction.WINDOW_VENT, "wgFun4Container",
                preVentTarget.key(), null, null, null, ControlDirection.OPEN,
                ActionRouter.LegacyEntry.WEAR, false, false, "已插枪", "veh-galaxy-x32z", t0);
        BrandAdapter.Control postRefreshedClose = new BrandAdapter.Control(
                new BrandAdapter.Target(
                        BrandConfig.Brand.GALAXY, 23, 95L, "wgFun4Container", "fp_vent_close",
                        "关闭车窗", "", ControlDirection.CLOSE, null, 0L),
                "", "", "关窗", ControlDirection.CLOSE, false);
        VehicleStatus postReading = new VehicleStatus(
                420, 420, null, 82, null, "车窗未关", t0 + 60_000L, "01-02 10:47");
        WidgetReadBackJudge.Verdict verified = WidgetReadBackJudge.evaluateControl(
                wearVentDispatch,
                "veh-galaxy-x32z",
                postRefreshedClose,
                95L,
                postReading.updatedAt(),
                WidgetReadBackJudge.buildSettledCoreSignature(
                        new VehicleStatus(420, 420, null, 82, null, "已插枪", t0, "01-02 10:46"), "已插枪"),
                WidgetReadBackJudge.buildSettledCoreSignature(postReading, "已插枪"),
                "车窗未关",
                true,
                false,
                false,
                false,
                false);
        assertEquals(WidgetReadBackJudge.Verdict.TARGET_MATCHED, verified);

        updatedEntry.upgradeAfterFollowUpRefresh(ControlReceipts.Stage.VERIFIED);
        assertTrue(receipts.render("veh-galaxy-x32z", true).contains(ControlReceipts.Stage.VERIFIED.text));

        // Case B: Official failure surfaced during follow-up refresh upgrades TIMEOUT -> FAILURE
        ControlReceipts.Entry timeoutEntry = receipts.begin(
                "veh-galaxy-fail", t0, "穿戴 · 空调", ControlReceipts.Stage.WAITING);
        timeoutEntry.finish(ControlReceipts.Stage.TIMEOUT);
        timeoutEntry.upgradeAfterFollowUpRefresh(ControlReceipts.Stage.FAILURE);
        assertTrue(receipts.render("veh-galaxy-fail", true).contains(ControlReceipts.Stage.FAILURE.text));

        // Case C: CONFIRM / WAITING / BLOCKED receipts are NEVER altered by follow-up refresh helper
        ControlReceipts.Entry confirmEntry = receipts.begin(
                "veh-confirm-guard", t0, "穿戴 · 后备箱", ControlReceipts.Stage.WAITING);
        confirmEntry.finish(ControlReceipts.Stage.CONFIRM);
        confirmEntry.upgradeAfterFollowUpRefresh(ControlReceipts.Stage.VERIFIED);
        assertTrue(receipts.render("veh-confirm-guard", true).contains(ControlReceipts.Stage.CONFIRM.text));
    }

    @Test
    public void stalledSlotLoadingConvergesToNonExecutableUnknownAndNeverBypassesConfirmationOrStateCheck()
            throws Exception {
        GalaxyWidgets.Card card = new GalaxyWidgets.Card(
                23, null, new ArrayList<GalaxyWidgets.Binding>());

        long tStart = 10_000L;
        // Within 15s grace window: slot stays in loading (not stalled)
        assertFalse(card.observeAndCheckSlotLoadingStalled(
                "wgFun4Container", tStart, GalaxyWidgets.STALLED_SLOT_LOADING_TIMEOUT_MS));
        assertFalse(card.observeAndCheckSlotLoadingStalled(
                "wgFun4Container", tStart + 14_999L, GalaxyWidgets.STALLED_SLOT_LOADING_TIMEOUT_MS));

        // At >= 15s (e.g. +86s in FB-270102-X32Z-snap.json where wg_view_fun_loading is still V): stalled!
        assertTrue(card.observeAndCheckSlotLoadingStalled(
                "wgFun4Container", tStart + 15_000L, GalaxyWidgets.STALLED_SLOT_LOADING_TIMEOUT_MS));
        assertTrue(card.observeAndCheckSlotLoadingStalled(
                "wgFun4Container", tStart + 86_000L, GalaxyWidgets.STALLED_SLOT_LOADING_TIMEOUT_MS));

        // Post-timeout refresh completion with wg_view_fun_loading still stuck can expire immediately at +7s
        card.resetSlotLoadingWindow("wgFun3Container", tStart);
        assertFalse(card.observeAndCheckSlotLoadingStalled(
                "wgFun3Container", tStart + 7_000L, GalaxyWidgets.STALLED_SLOT_LOADING_TIMEOUT_MS));
        card.forceExpireSlotLoading("wgFun3Container");
        assertTrue(card.observeAndCheckSlotLoadingStalled(
                "wgFun3Container", tStart + 7_000L, GalaxyWidgets.STALLED_SLOT_LOADING_TIMEOUT_MS));

        // When official widget later pushes a real live button frame (e.g. 10:50:23 push) or a new dispatch begins,
        // tracking resets cleanly
        card.clearSlotLoadingTracking("wgFun4Container");
        assertFalse(card.observeAndCheckSlotLoadingStalled(
                "wgFun4Container", tStart + 90_000L, GalaxyWidgets.STALLED_SLOT_LOADING_TIMEOUT_MS));
        card.resetSlotLoadingWindow("wgFun3Container", tStart + 95_000L);
        assertFalse(card.observeAndCheckSlotLoadingStalled(
                "wgFun3Container", tStart + 96_000L, GalaxyWidgets.STALLED_SLOT_LOADING_TIMEOUT_MS));

        // Verify the converged Control object obeys every safety gate on both WearWireState & PhoneCockpitCard,
        // EVEN IF the user disabled switchStateCheck (switchStateCheck == false)!
        BrandAdapter.Control convergedStalledControl = new BrandAdapter.Control(
                null,
                GalaxyWidgets.STALLED_SLOT_LOADING_REASON,
                "unknown",
                "窗微开",
                null,
                false,
                "wgFun4Container");
        assertNull("Converged stalled slot must keep target == null until real widget button reappears",
                convergedStalledControl.target());
        assertFalse(convergedStalledControl.ready());
        assertFalse("Must NOT be treated as direction-unknown bypassable control",
                WearWireState.isDirectionUnknownBlock(convergedStalledControl));
        assertFalse("GarageApp direction-unknown bypass must also reject target==null converged slot",
                GarageApp.isDirectionUnknownBlock(convergedStalledControl));

        Map<CarAction, BrandAdapter.Control> controls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        BrandAdapter.Target lockTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 23, 91L, "wgFun1Container", "fp_lock",
                "解锁车门", WidgetTree.LOCKED, ControlDirection.UNLOCK, null, 0L);
        controls.put(CarAction.LOCK, new BrandAdapter.Control(
                lockTarget, "", "", "解锁", ControlDirection.UNLOCK, false));
        controls.put(CarAction.WINDOW_VENT, convergedStalledControl);

        JSONObject wearResponse = new JSONObject();
        JSONArray wearAvailable = new JSONArray();
        Set<CarAction> emptyBusy = new HashSet<CarAction>();
        WearWireState.populateLiveControlsAndAssets(
                wearResponse,
                wearAvailable,
                new WearWireState.LiveControlsInput(
                        BrandConfig.GALAXY,
                        controls,
                        emptyBusy,
                        "",
                        false,
                        false, // switchStateCheck = false (strictest bypass test!)
                        ActionRouter.ControlPause.NONE,
                        false,
                        false,
                        false,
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
                        false));

        JSONObject wireStates = wearResponse.getJSONObject("controlStates");
        assertEquals("unknown", wireStates.optString("window_vent"));
        assertFalse("Stalled slot must exit 'loading' state on wire",
                "loading".equals(wireStates.optString("window_vent")));
        assertFalse(wearResponse.getBoolean("controlPending"));

        List<String> exposedAvailable = new ArrayList<String>();
        for (int i = 0; i < wearAvailable.length(); i++) {
            exposedAvailable.add(wearAvailable.getString(i));
        }
        assertTrue(exposedAvailable.contains("lock"));
        assertFalse("Stalled slot with target==null must NEVER become executable even when switchStateCheck=false",
                exposedAvailable.contains("window_vent"));
        assertEquals(
                GalaxyWidgets.STALLED_SLOT_LOADING_REASON,
                wearResponse.getJSONObject("blocked").getString("window_vent"));

        // Phone cockpit tile also exits "同步中" spinner while staying non-ready (blocked)
        assertFalse(PhoneCockpitCard.hasAnyLoadingControl(controls));
        List<PhoneCockpitCard.TileModel> tiles = PhoneCockpitCard.compileTiles(
                BrandConfig.GALAXY,
                WearDialConfig.BrandProfile.DEFAULT,
                controls,
                false, // switchStateCheck = false
                "");
        PhoneCockpitCard.TileModel ventTile = null;
        for (int i = 0; i < tiles.size(); i++) {
            if (tiles.get(i).slotAction() == CarAction.WINDOW_VENT) {
                ventTile = tiles.get(i);
                break;
            }
        }
        if (ventTile == null) {
            fail("Expected WINDOW_VENT tile in compiled PhoneCockpitCard tiles");
            return;
        }
        assertFalse("Phone cockpit tile must NOT allow blind click without real status target", ventTile.ready());
        assertFalse("Phone cockpit tile must exit '同步中' loading subtitle", "同步中".equals(ventTile.subtitle()));
        assertEquals(GalaxyWidgets.STALLED_SLOT_LOADING_REASON, ventTile.blockedReason());
    }

    @Test
    public void sourceGuardsVerifyPostTimeoutRefreshAndStalledSlotConvergenceWiring() throws Exception {
        String routerSrc = readJavaSource("ActionRouter.java");
        String widgetsSrc = readJavaSource("GalaxyWidgets.java");
        String receiptsSrc = readJavaSource("ControlReceipts.java");

        assertTrue(routerSrc.contains("shouldTriggerPostTimeoutLoadingRefresh("));
        assertTrue(routerSrc.contains("schedulePostTimeoutLoadingRefresh("));
        assertTrue(routerSrc.contains("expireStalledSlotLoadingIfStillLoading("));
        assertTrue(widgetsSrc.contains("STALLED_SLOT_LOADING_TIMEOUT_MS = 15_000L"));
        assertTrue(widgetsSrc.contains("observeAndCheckSlotLoadingStalled("));
        assertTrue(receiptsSrc.contains("void upgradeAfterFollowUpRefresh("));
    }

    private static String readJavaSource(String fileName) throws Exception {
        List<Path> candidates = Arrays.asList(
                Paths.get("src", "main", "java", "com", "otrong", "carcontrol", "phone", fileName),
                Paths.get("app", "src", "main", "java", "com", "otrong", "carcontrol", "phone", fileName),
                Paths.get("android", "app", "src", "main", "java", "com", "otrong", "carcontrol", "phone", fileName));
        for (int i = 0; i < candidates.size(); i++) {
            Path candidate = candidates.get(i);
            if (Files.isRegularFile(candidate)) {
                return new String(Files.readAllBytes(candidate), StandardCharsets.UTF_8);
            }
        }
        throw new IllegalStateException("Unable to locate source file: " + fileName);
    }
}
