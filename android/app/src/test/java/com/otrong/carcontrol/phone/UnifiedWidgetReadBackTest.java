package com.otrong.carcontrol.phone;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Pure Java 8 compatible unit tests (zero Robolectric, zero Java 9+ APIs) covering Hub #726
 * cross-brand unified readback & refresh judgment rules and linked ticket FB-261228-JFYC:
 * <ol>
 *   <li>重绘 + 目标状态匹配 = 成功 ({@link WidgetReadBackJudge.Verdict#TARGET_MATCHED});</li>
 *   <li>重绘 + 内容已变但时间戳卡住 = 刷新成功（不要误判超时）
 *       ({@link WidgetReadBackJudge.Verdict#REFRESHED_CONTENT_CHANGED});</li>
 *   <li>重绘 + 仍为旧状态 = 提示「已刷新，状态待确认」
 *       ({@link WidgetReadBackJudge.Verdict#REDRAWN_PENDING_CONFIRM});</li>
 *   <li>已知存在无意义周期重绘的品牌显式配置例外 ({@code periodicRedrawNoise}).</li>
 * </ol>
 */
public final class UnifiedWidgetReadBackTest {

    @Test
    public void branch1_redrawWithMatchedTargetStateSucceedsAcrossToggleSeparateAndBrandChecks() {
        long stuckTs = 1_766_905_200_000L;

        // 1. Stateful single-button toggle (e.g. Geely / Galaxy / Chery / Lynk):
        //    redrawn rev 10 -> 11 + direction flipped OPEN -> CLOSE while timestamp stuck -> TARGET_MATCHED
        BrandAdapter.Target preAcTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GEELY, 7, 10L, "wgFun3Container", "fp_ac_off",
                "开启空调", "", ControlDirection.OPEN, null, 0L);
        ActionRouter.Dispatch acSent = new ActionRouter.Dispatch(
                7, 10L, stuckTs + 2_000L, CarAction.CLIMATE, "wgFun3Container", preAcTarget.key(),
                null, null, null, ControlDirection.OPEN, null,
                false, false, "已驻车", "veh-geely", stuckTs);
        BrandAdapter.Control postAcOn = new BrandAdapter.Control(
                new BrandAdapter.Target(
                        BrandConfig.Brand.GEELY, 7, 11L, "wgFun3Container", "fp_ac_on",
                        "关闭空调", "", ControlDirection.CLOSE, null, 0L),
                "", "ready", "关闭空调", ControlDirection.CLOSE, false);

        VehicleStatus preReading = new VehicleStatus(508, null, null, null, 87, "已驻车", stuckTs, "12-28 14:40");
        String coreSig = WidgetReadBackJudge.buildSettledCoreSignature(preReading, "已驻车");

        WidgetReadBackJudge.Verdict statefulVerdict = WidgetReadBackJudge.evaluateControl(
                acSent, "veh-geely", postAcOn, 11L, stuckTs,
                coreSig, coreSig, "已驻车", true, false, false, false, false);
        assertEquals(WidgetReadBackJudge.Verdict.TARGET_MATCHED, statefulVerdict);
        assertEquals(
                ActionRouter.ReadBackVerdict.VERIFIED_TARGET_STATE,
                ActionRouter.evaluateReadBack(postAcOn, acSent, "veh-geely", stuckTs, "已驻车", true));
        assertEquals(
                ControlReceipts.Stage.VERIFIED,
                ControlReceipts.outcomeForVerdict(false, false, false, statefulVerdict, true, false));

        // 2. Separate dual-button lock/unlock with motion transition while timestamp stuck -> TARGET_MATCHED
        ActionRouter.Dispatch sepUnlockSent = new ActionRouter.Dispatch(
                9, 20L, stuckTs + 3_000L, CarAction.UNLOCK, "ll_unlock", "target_unlock",
                null, null, ControlDirection.UNLOCK, ControlDirection.UNLOCK, null,
                false, false, "车辆已闭锁", "veh-sep", stuckTs);
        WidgetReadBackJudge.Verdict sepVerdict = WidgetReadBackJudge.evaluateControl(
                sepUnlockSent, "veh-sep", null, 22L, stuckTs,
                "", "", "车辆已解锁", true, false, false, true, false);
        assertEquals(WidgetReadBackJudge.Verdict.TARGET_MATCHED, sepVerdict);
        assertTrue(ActionRouter.evaluateSeparateProximityReadBack(
                sepUnlockSent, "veh-sep", 22L, stuckTs, "车辆已解锁", true, false));

        // 3. Per-brand external lock target confirmation (Lynk mark / Galaxy phone lock) -> TARGET_MATCHED
        ActionRouter.Dispatch lynkSent = new ActionRouter.Dispatch(
                12, 30L, stuckTs + 4_000L, CarAction.LYNK_UNLOCK, "fr_unlock", "target_lynk",
                null, null, ControlDirection.LOCK, ControlDirection.LOCK, null,
                false, false, "已驻车", "veh-lynk", stuckTs);
        WidgetReadBackJudge.Verdict lynkVerdict = WidgetReadBackJudge.evaluateControl(
                lynkSent, "veh-lynk", null, 31L, stuckTs,
                coreSig, coreSig, "已驻车", true, false, true, false, false);
        assertEquals(WidgetReadBackJudge.Verdict.TARGET_MATCHED, lynkVerdict);
    }

    @Test
    public void branch2_redrawWithChangedContentAndStuckTimestampSucceedsAsRefreshNeverTimeout() {
        long stuckTs = 1_766_905_200_000L;
        VehicleStatus before = new VehicleStatus(
                1303, 52, 1251, 61, 88, "已驻车", stuckTs, "更新于 12-28 14:40");
        Map<CarAction, BrandAdapter.Control> beforeControls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        beforeControls.put(CarAction.CLIMATE, readyControl(
                BrandConfig.GEELY, 7, 100L, "wgFun3Container", "开启空调", ControlDirection.OPEN));

        PhoneCockpitCard.RefreshBaseline baseline = PhoneCockpitCard.captureRefreshBaseline(
                "GEELY#v1", before, beforeControls, 100L);

        // 1. Telemetry content changed (range 1303 -> 1301, SOC 61 -> 60) while timestamp stuck at 14:40
        VehicleStatus changedTelemetrySameTime = new VehicleStatus(
                1301, 50, 1251, 60, 88, "已驻车", stuckTs, "更新于 12-28 14:40");
        assertEquals(
                PhoneCockpitCard.RefreshState.UPDATED,
                PhoneCockpitCard.evaluateRefreshCompletion(
                        baseline, "GEELY#v1", changedTelemetrySameTime, beforeControls, 102L, "cached", false));

        // 2. Control slot content changed (climate OPEN -> CLOSE) while vehicle telemetry & timestamp stuck
        Map<CarAction, BrandAdapter.Control> afterControls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        afterControls.put(CarAction.CLIMATE, readyControl(
                BrandConfig.GEELY, 7, 103L, "wgFun3Container", "关闭空调", ControlDirection.CLOSE));
        assertEquals(
                PhoneCockpitCard.RefreshState.UPDATED,
                PhoneCockpitCard.evaluateRefreshCompletion(
                        baseline, "GEELY#v1", before, afterControls, 103L, "cached", false));

        // 3. Control readback when non-loading vehicle content changed while timestamp stuck (e.g. FIND / stateless
        //    or motion updated "已驻车" -> "空调运行中"): REFRESHED_CONTENT_CHANGED, never misclassified as TIMEOUT!
        BrandAdapter.Target findTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GEELY, 7, 100L, "wgFun2Container", "fp_find",
                "寻车", "", null, null, 0L);
        ActionRouter.Dispatch findSent = new ActionRouter.Dispatch(
                7, 100L, stuckTs + 1_000L, CarAction.FIND, "wgFun2Container", findTarget.key(),
                null, null, null, null, null,
                false, false, "已驻车", "GEELY#v1", stuckTs);
        VehicleStatus postMotionChanged = new VehicleStatus(
                1303, 52, 1251, 61, 88, "双闪鸣笛寻车中", stuckTs, "更新于 12-28 14:40");
        String preCore = WidgetReadBackJudge.buildSettledCoreSignature(before, "已驻车");
        String postCore = WidgetReadBackJudge.buildSettledCoreSignature(postMotionChanged, "已驻车");

        WidgetReadBackJudge.Verdict contentChangedVerdict = WidgetReadBackJudge.evaluateControl(
                findSent, "GEELY#v1", null, 106L, stuckTs,
                preCore, postCore, postMotionChanged.motion(), true, false, false, false, false);
        assertEquals(WidgetReadBackJudge.Verdict.REFRESHED_CONTENT_CHANGED, contentChangedVerdict);

        // Even if the 5s timer expired (timedOut=true), ControlReceipts MUST record REFRESHED, NEVER TIMEOUT!
        assertEquals(
                ControlReceipts.Stage.REFRESHED,
                ControlReceipts.outcomeForVerdict(false, false, false, contentChangedVerdict, true, true));

        // Pre-control strict refresh accepts content-changed refresh even on second-precision external brands
        assertTrue(ActionRouter.canAcceptRefreshResult(
                "refreshed", true, false, false, true, stuckTs, stuckTs, 30_000L, 1_100L));
        assertFalse(ActionRouter.canAcceptRefreshResult(
                "refreshed", true, false, false, false, stuckTs, stuckTs, 30_000L, 1_100L));
    }

    @Test
    public void branch3_jfycRedrawWithUnchangedOldStatePromptsPendingConfirmAcrossRefreshAndControl() {
        long stuckTs = 1_766_905_200_000L;
        VehicleStatus jfycReading = new VehicleStatus(
                85, null, 85, null, 15, "已驻车", stuckTs, "更新于12-28 14:40");
        Map<CarAction, BrandAdapter.Control> jfycControls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        jfycControls.put(CarAction.LOCK, readyControl(
                BrandConfig.GEELY, 7, 117L, "wgFun1Container", "解锁车门", ControlDirection.UNLOCK));
        jfycControls.put(CarAction.FIND, readyControl(
                BrandConfig.GEELY, 7, 117L, "wgFun2Container", "寻车", null));
        jfycControls.put(CarAction.CLIMATE, readyControl(
                BrandConfig.GEELY, 7, 117L, "wgFun3Container", "开启空调", ControlDirection.OPEN));
        jfycControls.put(CarAction.WINDOW_VENT, readyControl(
                BrandConfig.GEELY, 7, 117L, "wgFun4Container", "车窗微开", ControlDirection.OPEN));

        // 1. Manual refresh on FB-261228-JFYC: widget redrew rev 117 -> 123, still old state -> PENDING_CONFIRM
        PhoneCockpitCard.RefreshBaseline baseline = PhoneCockpitCard.captureRefreshBaseline(
                "GEELY#jfyc", jfycReading, jfycControls, 117L);
        PhoneCockpitCard.RefreshState refreshOutcome = PhoneCockpitCard.evaluateRefreshCompletion(
                baseline, "GEELY#jfyc", jfycReading, jfycControls, 123L, "cached", false, false);
        assertEquals(PhoneCockpitCard.RefreshState.PENDING_CONFIRM, refreshOutcome);

        PhoneCockpitCard.RefreshCapsuleSpec capsuleSpec = PhoneCockpitCard.formatRefreshCapsuleSpec(
                refreshOutcome, "更新于 12-28 14:40", true);
        assertEquals("已刷新，状态待确认", capsuleSpec.text());
        assertEquals(PhoneCockpitCard.RefreshGlyphMode.REFRESH_STATIC, capsuleSpec.glyphMode());

        // Pull-to-refresh indicator and single-focus toast dedup align to "已刷新，状态待确认"
        CockpitPullRefreshPolicy.Phase pullPhase = CockpitPullRefreshPolicy.mapTerminalRefreshState(refreshOutcome);
        assertEquals(CockpitPullRefreshPolicy.Phase.SETTLING_PENDING_CONFIRM, pullPhase);
        CockpitPullRefreshPolicy.IndicatorSpec pullIndicator = CockpitPullRefreshPolicy.formatIndicatorSpec(
                pullPhase, CockpitPullRefreshPolicy.Availability.READY_LIVE_WIDGET, 1.0f, false);
        assertEquals("已刷新，状态待确认", pullIndicator.label());
        assertTrue(CockpitPullRefreshPolicy.shouldSuppressPendingConfirmToast(refreshOutcome, true, false));
        assertFalse(CockpitPullRefreshPolicy.shouldSuppressPendingConfirmToast(refreshOutcome, false, false));

        // 2. FB-261228-JFYC control readback (15:08:13 find@wgFun2Container rev+6 ready->loading,
        //    and 14:42:53 window_vent@wgFun4Container rev+8 ready->ready with stuck timestamp):
        //    both resolve to REDRAWN_PENDING_CONFIRM ("已刷新，状态待确认"), NEVER TIMEOUT_NO_FRAME or Stage.TIMEOUT!
        String coreSig = WidgetReadBackJudge.buildSettledCoreSignature(jfycReading, "已驻车");

        BrandAdapter.Control loadingFindSlot = new BrandAdapter.Control(
                null, "官方卡片正在处理", "loading", "寻车", null, true);
        ActionRouter.Dispatch findDispatch = new ActionRouter.Dispatch(
                7, 117L, stuckTs + 5_000L, CarAction.FIND, "wgFun2Container", "find_key_117",
                null, null, null, null, null,
                false, false, "已驻车", "GEELY#jfyc", stuckTs);
        WidgetReadBackJudge.Verdict loadingFindVerdict = WidgetReadBackJudge.evaluateControl(
                findDispatch, "GEELY#jfyc", loadingFindSlot, 123L, stuckTs,
                coreSig, coreSig, "已驻车", true, true, false, false, false);
        assertEquals(WidgetReadBackJudge.Verdict.REDRAWN_PENDING_CONFIRM, loadingFindVerdict);

        BrandAdapter.Control settledOldVentSlot = readyControl(
                BrandConfig.GEELY, 7, 125L, "wgFun4Container", "车窗微开", ControlDirection.OPEN);
        ActionRouter.Dispatch ventDispatch = new ActionRouter.Dispatch(
                7, 117L, stuckTs + 5_000L, CarAction.WINDOW_VENT, "wgFun4Container", "vent_key_117",
                null, null, null, ControlDirection.OPEN, null,
                false, false, "已驻车", "GEELY#jfyc", stuckTs);
        WidgetReadBackJudge.Verdict oldVentVerdict = WidgetReadBackJudge.evaluateControl(
                ventDispatch, "GEELY#jfyc", settledOldVentSlot, 125L, stuckTs,
                coreSig, coreSig, "已驻车", true, false, false, false, false);
        assertEquals(WidgetReadBackJudge.Verdict.REDRAWN_PENDING_CONFIRM, oldVentVerdict);

        ControlReceipts.Stage receiptStage = ControlReceipts.outcomeForVerdict(
                false, false, false, loadingFindVerdict, true, true);
        assertEquals(ControlReceipts.Stage.UPDATED, receiptStage);
        assertEquals("已刷新，状态待确认", receiptStage.text);

        FeedbackDiagnosticProbes.ControlTraceOutcome traceOutcome = ActionRouter.resolveControlMicroTraceOutcome(
                "", false, true, true, ActionRouter.ReadBackVerdict.REFRESHED_PENDING_VERIFY, stuckTs, stuckTs);
        assertEquals(FeedbackDiagnosticProbes.ControlTraceOutcome.WIDGET_UPDATED, traceOutcome);
    }

    @Test
    public void branch4_periodicRedrawNoiseConfigSuppressesUnchangedRedrawWhileHonoringRealChanges()
            throws Exception {
        // 1. Default built-in and existing signed .brandpack brands have periodicRedrawNoise == false
        assertFalse(BrandConfig.GALAXY.hasPeriodicRedrawNoise());
        assertFalse(BrandConfig.GEELY.hasPeriodicRedrawNoise());
        assertFalse(BrandConfig.LYNKCO.hasPeriodicRedrawNoise());
        assertFalse(BrandConfig.ZEEKR.hasPeriodicRedrawNoise());

        JSONObject basePackJson = loadBrandPackJson("byd.json");
        BrandConfig defaultExternal = new BrandConfig(BrandPack.parse(basePackJson));
        assertFalse(defaultExternal.hasPeriodicRedrawNoise());

        // 2. Explicit config via fields.periodicRedrawNoise = true
        JSONObject fieldsFlaggedJson = new JSONObject(basePackJson.toString());
        fieldsFlaggedJson.getJSONObject("fields").put("periodicRedrawNoise", true);
        BrandConfig fieldsFlaggedBrand = new BrandConfig(BrandPack.parse(fieldsFlaggedJson));
        assertTrue(fieldsFlaggedBrand.hasPeriodicRedrawNoise());

        // 3. Explicit config via controls.periodicRedrawNoise = true
        JSONObject controlsFlaggedJson = new JSONObject(basePackJson.toString());
        controlsFlaggedJson.getJSONObject("controls").put("periodicRedrawNoise", true);
        BrandConfig controlsFlaggedBrand = new BrandConfig(BrandPack.parse(controlsFlaggedJson));
        assertTrue(controlsFlaggedBrand.hasPeriodicRedrawNoise());

        // Non-boolean value must fail strict schema validation cleanly
        JSONObject invalidPeriodicJson = new JSONObject(basePackJson.toString());
        invalidPeriodicJson.getJSONObject("fields").put("periodicRedrawNoise", "yes");
        try {
            BrandPack.parse(invalidPeriodicJson);
            fail("Expected JSONException for non-boolean periodicRedrawNoise");
        } catch (JSONException expected) {
            assertTrue(expected.getMessage().contains("periodicRedrawNoise"));
        }

        // 4. Unchanged background redraw on periodicRedrawNoise=true brand -> suppressed to NO_UPDATE / UNCHANGED / TIMEOUT
        long stuckTs = 1_766_905_200_000L;
        VehicleStatus status = new VehicleStatus(420, 420, null, 78, null, "已锁车", stuckTs, "14:40");
        Map<CarAction, BrandAdapter.Control> emptyControls = Collections.emptyMap();
        PhoneCockpitCard.RefreshBaseline baseline = PhoneCockpitCard.captureRefreshBaseline(
                "BYD#v1", status, emptyControls, 50L);

        assertEquals(
                "Periodic noise brand must NOT turn unchanged redraw into PENDING_CONFIRM",
                PhoneCockpitCard.RefreshState.UNCHANGED,
                PhoneCockpitCard.evaluateRefreshCompletion(
                        baseline, "BYD#v1", status, emptyControls, 51L, "cached", false, true));

        BrandAdapter.Control unchangedControl = readyControl(
                controlsFlaggedBrand, 11, 51L, "slot_ac", "开启空调", ControlDirection.OPEN);
        ActionRouter.Dispatch acDispatch = new ActionRouter.Dispatch(
                11, 50L, stuckTs + 1_000L, CarAction.CLIMATE, "slot_ac", unchangedControl.target().key(),
                null, null, null, ControlDirection.OPEN, null,
                false, false, "已锁车", "BYD#v1", stuckTs);
        String coreSig = WidgetReadBackJudge.buildSettledCoreSignature(status, "已锁车");
        WidgetReadBackJudge.Verdict suppressedControlVerdict = WidgetReadBackJudge.evaluateControl(
                acDispatch, "BYD#v1", unchangedControl, 51L, stuckTs,
                coreSig, coreSig, "已锁车", true, false, false, false, true);
        assertEquals(WidgetReadBackJudge.Verdict.NO_UPDATE, suppressedControlVerdict);
        assertEquals(
                ActionRouter.ReadBackVerdict.NO_UPDATE,
                ActionRouter.evaluateReadBack(unchangedControl, acDispatch, "BYD#v1", stuckTs, "已锁车", true, true));
        assertEquals(
                ControlReceipts.Stage.TIMEOUT,
                ControlReceipts.outcomeForVerdict(false, false, false, suppressedControlVerdict, false, true));

        // 5. On the SAME periodicRedrawNoise=true brand:
        //    (a) Target state match STILL succeeds (TARGET_MATCHED)
        BrandAdapter.Control flippedAcControl = readyControl(
                controlsFlaggedBrand, 11, 52L, "slot_ac", "关闭空调", ControlDirection.CLOSE);
        assertEquals(
                WidgetReadBackJudge.Verdict.TARGET_MATCHED,
                WidgetReadBackJudge.evaluateControl(
                        acDispatch, "BYD#v1", flippedAcControl, 52L, stuckTs,
                        coreSig, coreSig, "已锁车", true, false, false, false, true));

        //    (b) Content change with stuck timestamp STILL succeeds (REFRESHED_CONTENT_CHANGED / UPDATED)
        VehicleStatus changedSocStatus = new VehicleStatus(418, 418, null, 77, null, "已锁车", stuckTs, "14:40");
        assertEquals(
                PhoneCockpitCard.RefreshState.UPDATED,
                PhoneCockpitCard.evaluateRefreshCompletion(
                        baseline, "BYD#v1", changedSocStatus, emptyControls, 52L, "cached", false, true));

        //    (c) Explicit refresh spinner observed & settled (sawExplicitRefreshLoading=true) STILL yields REDRAWN_PENDING_CONFIRM
        assertEquals(
                WidgetReadBackJudge.Verdict.REDRAWN_PENDING_CONFIRM,
                WidgetReadBackJudge.evaluateRefresh(
                        "BYD#v1", "BYD#v1", 50L, 53L, stuckTs, stuckTs, true,
                        "14:40", "14:40", coreSig, coreSig, "", "",
                        false, false, false, true, true));
    }

    @Test
    public void boundaryGuardsAndConvergenceInvariantsHoldAcrossAllPaths() throws Exception {
        long t0 = 1_766_905_200_000L;
        VehicleStatus base = new VehicleStatus(500, 500, null, 80, null, "已驻车", t0, "14:40");
        String coreSig = WidgetReadBackJudge.buildSettledCoreSignature(base, "已驻车");

        // 1. Vehicle mismatch -> VEHICLE_MISMATCH
        assertEquals(
                WidgetReadBackJudge.Verdict.VEHICLE_MISMATCH,
                WidgetReadBackJudge.evaluateRefresh(
                        "GEELY#carA", "GEELY#carB", 10L, 12L, t0, t0 + 60_000L, true,
                        "14:40", "14:41", coreSig, coreSig, "", "",
                        false, false, false, false, false));

        // 2. Official failure banner -> OFFICIAL_FAILURE (never masked as refresh success or pending confirm)
        ActionRouter.Dispatch lockDispatch = new ActionRouter.Dispatch(
                7, 10L, t0 + 1_000L, CarAction.LOCK, "slot_lock", "lock_k1",
                null, null, ControlDirection.LOCK, ControlDirection.LOCK, null,
                false, false, "已驻车", "GEELY#carA", t0);
        WidgetReadBackJudge.Verdict failureVerdict = WidgetReadBackJudge.evaluateControl(
                lockDispatch, "GEELY#carA", null, 12L, t0,
                coreSig, coreSig, "指令执行失败", true, false, false, false, false);
        assertEquals(WidgetReadBackJudge.Verdict.OFFICIAL_FAILURE, failureVerdict);
        assertEquals(
                ControlReceipts.Stage.FAILURE,
                ControlReceipts.outcomeForVerdict(false, false, false, failureVerdict, true, false));

        // 3. Timestamp regression (currentUpdatedAt < baselineUpdatedAt) never claims TARGET_MATCHED or REFRESHED_CONTENT_CHANGED
        BrandAdapter.Control flippedWithRegressedTs = readyControl(
                BrandConfig.GEELY, 7, 12L, "slot_lock", "解锁", ControlDirection.UNLOCK);
        assertEquals(
                WidgetReadBackJudge.Verdict.REDRAWN_PENDING_CONFIRM,
                WidgetReadBackJudge.evaluateControl(
                        lockDispatch, "GEELY#carA", flippedWithRegressedTs, 12L, t0 - 60_000L,
                        coreSig, "490|490|null|79|null|已锁车", "已锁车", true, false, false, false, false));
        assertEquals(
                WidgetReadBackJudge.Verdict.NO_UPDATE,
                WidgetReadBackJudge.evaluateControl(
                        lockDispatch, "GEELY#carA", flippedWithRegressedTs, 12L, t0 - 60_000L,
                        coreSig, "490|490|null|79|null|已锁车", "已锁车", true, false, false, false, true));

        // 4. Transient loading motion text ("指令发送中" / "正在刷新") is normalized and NOT misread as settled content change
        VehicleStatus transientLoadingStatus = new VehicleStatus(
                500, 500, null, 80, null, "指令发送中", t0, "14:40");
        assertEquals(
                coreSig,
                WidgetReadBackJudge.buildSettledCoreSignature(transientLoadingStatus, "已驻车"));

        // 5. Zero redraw + zero content change -> NO_UPDATE
        assertEquals(
                WidgetReadBackJudge.Verdict.NO_UPDATE,
                WidgetReadBackJudge.evaluateRefresh(
                        "GEELY#carA", "GEELY#carA", 10L, 10L, t0, t0, true,
                        "14:40", "14:40", coreSig, coreSig, "", "",
                        false, false, false, false, false));

        // 6. Static convergence & Geely refreshLoading guards (pure Java 8 source inspection)
        String routerSrc = readMainJavaSource("ActionRouter.java");
        String galaxyWidgetsSrc = readMainJavaSource("GalaxyWidgets.java");
        String cockpitCardSrc = readMainJavaSource("PhoneCockpitCard.java");
        String widgetTreeSrc = readMainJavaSource("WidgetTree.java");

        assertTrue("ActionRouter must converge onto WidgetReadBackJudge.evaluateControl",
                routerSrc.contains("WidgetReadBackJudge.evaluateControl("));
        assertTrue("GalaxyWidgets must converge onto WidgetReadBackJudge.evaluateRefresh",
                galaxyWidgetsSrc.contains("WidgetReadBackJudge.evaluateRefresh("));
        assertTrue("PhoneCockpitCard must converge onto WidgetReadBackJudge.evaluateRefresh",
                cockpitCardSrc.contains("WidgetReadBackJudge.evaluateRefresh("));
        assertTrue("WidgetTree.refreshLoading must include BrandConfig.GEELY (FB-261228-JFYC)",
                widgetTreeSrc.contains("config == BrandConfig.GEELY"));
    }

    private static BrandAdapter.Control readyControl(
            BrandConfig brand,
            int cardId,
            long revision,
            String slot,
            String title,
            ControlDirection direction) {
        BrandAdapter.Target target = new BrandAdapter.Target(
                brand.brand, cardId, revision, slot, "fp_" + slot + "_" + title,
                title, "", direction, null, 0L);
        return new BrandAdapter.Control(target, "", "ready", title, direction, direction == null);
    }

    private static JSONObject loadBrandPackJson(String fileName) throws Exception {
        List<Path> candidates = Arrays.asList(
                Paths.get("..", "..", "brand-packs", fileName),
                Paths.get("..", "brand-packs", fileName),
                Paths.get("brand-packs", fileName));
        for (int i = 0; i < candidates.size(); i++) {
            Path candidate = candidates.get(i);
            if (Files.isRegularFile(candidate)) {
                return new JSONObject(new String(Files.readAllBytes(candidate), StandardCharsets.UTF_8));
            }
        }
        throw new IllegalStateException("Unable to locate brand pack: " + fileName);
    }

    private static String readMainJavaSource(String fileName) throws Exception {
        String rel = "src/main/java/com/otrong/carcontrol/phone/" + fileName;
        Path direct = Paths.get(rel);
        if (!Files.exists(direct)) {
            direct = Paths.get("app/" + rel);
        }
        if (!Files.exists(direct)) {
            direct = new File("android/app/" + rel).toPath();
        }
        return new String(Files.readAllBytes(direct), StandardCharsets.UTF_8);
    }
}
