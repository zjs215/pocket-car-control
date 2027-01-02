package com.otrong.carcontrol.watch;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class WatchProtocolTest {
    @Test public void prepareAllowsSlowRefreshAndHonorsExplicitCapability() throws Exception {
        for (String brand : new String[]{"CHANGAN", "LIXIANG"}) {
            JSONObject reply = new JSONObject().put("brand", brand);
            assertEquals(13000, WatchProtocol.requestTimeout("prepare", WatchProtocol.refreshBeforePrepare(reply)));
            assertFalse(WatchProtocol.refreshBeforePrepare(reply.put("refreshBeforePrepare", false)));
        }
        JSONObject other = new JSONObject().put("brand", "DEEPAL");
        assertFalse(WatchProtocol.refreshBeforePrepare(other));
        assertTrue(WatchProtocol.refreshBeforePrepare(other.put("refreshBeforePrepare", true)));
        assertEquals(8000, WatchProtocol.requestTimeout("prepare", false));
        assertEquals(8000, WatchProtocol.requestTimeout("execute", true));
        assertEquals(13000, WatchProtocol.requestTimeout("refresh", false));
    }

    @Test public void iconButtonActionsAreKnownWithoutRequiringSwitchDirection() throws Exception {
        assertEquals("解锁", WatchProtocol.controlLabel("unlock", null));
        assertEquals("空调", WatchProtocol.controlLabel("climate_toggle", null));
        assertFalse(WatchProtocol.needsDirection("unlock", true));
        assertFalse(WatchProtocol.needsDirection("climate_toggle", true));
        assertTrue(WatchProtocol.needsDirection("lock", true));
        assertEquals("lock-open.png", WatchProtocol.iconAsset("unlock", ""));
        assertEquals("lock-open.png", WatchProtocol.iconAsset("unlock", "", "", true));
        assertEquals("lock.png", WatchProtocol.iconAsset("lock", "lock", "", true));
        assertEquals("climate.png", WatchProtocol.iconAsset("climate_toggle", ""));
        assertEquals("lock-open.png", WatchProtocol.iconAsset("lock", "lock"));
        assertEquals("lock.png", WatchProtocol.iconAsset("lock", "unlock"));
        assertEquals("find.png", WatchProtocol.iconAsset("li_left", "", "闪灯", false));
        assertEquals("find.png", WatchProtocol.iconAsset("li_left", "", "鸣笛", false));
        assertEquals("window_open.png", WatchProtocol.iconAsset("li_left", "open", "左侧滑门", false));
        assertEquals("window_open.png", WatchProtocol.iconAsset("li_left", "open", "", false));
        assertFalse(WatchProtocol.isActionActive("lock", "lock", true, true, false));
        assertTrue(WatchProtocol.isActionActive("lock", "lock", true, true, true));
        assertTrue(WatchProtocol.isVehicleUnlocked("unlocked", ""));
        assertTrue(WatchProtocol.isVehicleUnlocked("", "车锁未关"));
        assertFalse(WatchProtocol.isVehicleUnlocked("", "已驻车"));
        var known = WatchProtocol.knownActions(new JSONArray().put("lock").put("unlock").put("climate_toggle").put("find"));
        assertEquals(java.util.List.of("lock", "unlock", "climate_toggle", "find"), known);
        var directions = WatchProtocol.readControlDirections(new JSONObject().put("lock", "lock"), "");
        assertEquals(Map.of("lock", "lock"), directions);
    }

    @Test public void liControlsRequireExplicitDirection() throws Exception {
        for (String id : new String[]{"li_remote", "li_wheel", "li_frunk", "li_left", "li_right"}) {
            assertTrue(WatchProtocol.needsDirection(id, true));
            assertEquals("close", WatchProtocol.readControlDirections(new JSONObject().put(id, "close"), "").get(id));
        }
    }

    @Test public void pullRefreshRequiresAnUpwardGestureAndEnoughTravel() {
        assertEquals(0, VerticalPagerView.refreshStage(-85, 0, 8, 50));
        assertEquals(0, VerticalPagerView.refreshStage(60, 62, 8, 50));
        assertEquals(0, VerticalPagerView.refreshStage(8, 0, 8, 50));
        assertEquals(1, VerticalPagerView.refreshStage(36, 12, 8, 50));
        assertEquals(2, VerticalPagerView.refreshStage(51, 11, 8, 50));
    }
    @Test public void reconnectStartsImmediatelyAndCapsTheDelay() {
        long[] expected = {0, 1000, 2000, 4000, 8000, 16000, 16000, 16000};
        for (int attempt = 0; attempt < expected.length; attempt++) {
            assertEquals(expected[attempt], WatchProtocol.reconnectDelayMillis(attempt));
        }
    }

    @Test public void executionAcknowledgmentsAndPerSlotHintsAreExplicit() throws Exception {
        JSONObject ack = new JSONObject().put("v", 1).put("type", "execute_ack").put("status", "dispatched");
        assertTrue(WatchProtocol.isExecuteAck(ack));
        assertTrue(WatchProtocol.isExecuteAck(ack.put("status", "unknown")));
        assertFalse(WatchProtocol.isExecuteAck(ack.put("status", "ready")));
        assertFalse(WatchProtocol.isExecuteAck(ack.put("status", "blocked").put("type", "reply")));
        JSONObject states = new JSONObject().put("lynk_unlock", "loading").put("climate", "unknown")
                .put("lock", "ready");
        assertEquals("加载中", WatchProtocol.controlHint(states, "lynk_unlock"));
        assertEquals("状态未知", WatchProtocol.controlHint(states, "climate"));
        assertEquals("", WatchProtocol.controlHint(states, "lock"));
    }

    @Test public void sentReceiptUsesThePhoneMessageOrFallsBackToThePreparedAction() {
        assertEquals("已发送「切换车锁」", WatchProtocol.dispatchedMessage("已发送「切换车锁」", "领克 · 切换车锁"));
        assertEquals("已发送「解锁车门」", WatchProtocol.dispatchedMessage("已发送命令", "解锁车门"));
        assertEquals("已发送「关闭车窗」", WatchProtocol.dispatchedMessage("", "关闭车窗"));
        assertEquals("指令已发送", WatchProtocol.dispatchedMessage("", ""));
    }

    @Test public void lynkDistinguishesUnverifiedCategoryFromUnverifiedVehicleState() throws Exception {
        var labels = new JSONObject().put("lynk_unlock", "车锁").put("lynk_kjck", "车窗").put("lynk_ccqk", "功能4");
        var states = new JSONObject().put("lynk_unlock", "state_unknown").put("lynk_window", "unknown")
                .put("lynk_kjck", "loading");
        var mapped = new JSONArray().put("lynk_unlock").put("lynk_window").put("lynk_kjck").put("lynk_ccqk");
        assertEquals(java.util.List.of("lynk_unlock", "lynk_window", "lynk_kjck", "lynk_ccqk"), WatchProtocol.knownActions(mapped));
        assertEquals("车锁", WatchProtocol.lynkControlLabel(labels, states, "lynk_unlock"));
        assertEquals("状态未知", WatchProtocol.controlHint(states, "lynk_unlock"));
        assertFalse(WatchProtocol.blocksControl(labels, states, "lynk_unlock"));
        assertEquals("待验证", WatchProtocol.lynkControlLabel(labels, states, "lynk_window"));
        labels.put("lynk_window", "后备箱");
        assertEquals("待验证", WatchProtocol.lynkControlLabel(labels, states, "lynk_window"));
        assertTrue(WatchProtocol.blocksControl(labels, states, "lynk_window"));
        assertEquals("加载中", WatchProtocol.controlHint(states, "lynk_kjck"));
        assertTrue(WatchProtocol.blocksControl(labels, states, "lynk_kjck"));
        assertTrue(WatchProtocol.blocksControl(labels, states, "lynk_ccqk"));
        assertTrue(WatchProtocol.blocksControl(null, null, "lynk_window"));
    }

    @Test public void jiyueRetainsFiveControlsAndRequiresChargePortDirection() throws Exception {
        var actions = java.util.List.of("lock", "trunk", "find", "charge_port", "window_vent");
        assertEquals(actions, WatchProtocol.knownActions(new JSONArray(actions)));
        assertEquals(5, WatchProtocol.homeActions("JIYUE"));
        assertEquals(4, WatchProtocol.homeActions("CHERY"));
        assertEquals(3, WatchProtocol.controlRowColumns(2, 5));
        assertEquals(1, WatchProtocol.controlRowColumns(1, 5));
        assertTrue(WatchProtocol.needsDirection("charge_port", false));
        assertTrue(WatchProtocol.readControlDirections(new JSONObject().put("charge_port", "toggle"), "").isEmpty());
        for (String direction : java.util.List.of("open", "close")) {
            assertEquals(("open".equals(direction) ? "开" : "关") + "充电口",
                    WatchProtocol.controlLabel("charge_port", direction));
            assertEquals("lynk-charge-port.png", WatchProtocol.iconAsset("charge_port", direction));
            assertEquals(direction, WatchProtocol.buildRequest("req1", "prepare", "charge_port", null,
                    direction, "0.6.8").getString("controlDirection"));
        }
    }

    @Test public void controlGridUsesShapeAndAspectRatio() {
        assertEquals(2, WatchProtocol.controlColumns(true, 480, 480));
        assertEquals(2, WatchProtocol.controlColumns(false, 400, 400));
        assertEquals(1, WatchProtocol.controlColumns(false, 336, 396));
        assertEquals(1, WatchProtocol.controlColumns(false, 336, 480));
        assertEquals(1, WatchProtocol.controlColumns(false, 192, 490));
        assertEquals(3, WatchProtocol.controlRowColumns(2, 3));
        assertEquals(2, WatchProtocol.controlRowColumns(2, 4));
        assertEquals(1, WatchProtocol.controlRowColumns(1, 3));
    }
    @org.junit.Test public void lynkVoiceFiltersBrandAndUnverifiedActions() {
        org.junit.Assert.assertEquals("lynk_unlock", WatchProtocol.voiceAction("LYNKCO", "lynk_unlock"));
        org.junit.Assert.assertEquals("lynk_window", WatchProtocol.voiceAction("LYNKCO", "lynk_window"));
        for (String action : new String[]{"lynk_kjck", "lynk_ccqk", "lock", "engine"})
            org.junit.Assert.assertEquals("", WatchProtocol.voiceAction("LYNKCO", action));
        org.junit.Assert.assertEquals("", WatchProtocol.voiceAction("GALAXY", "lynk_unlock"));
    }
    @Test public void buildsHelloAndPrepareRequestsMatchingCompanionWireFormat() throws Exception {
        JSONObject hello = WatchProtocol.buildRequest("abc_1", "hello", null, null, null, "0.1.23");
        assertEquals(1, hello.getInt("v"));
        assertEquals("hello", hello.getString("type"));
        assertEquals("0.1.23", hello.getString("bandApp"));
        assertEquals("0.1.14", hello.getString("minPhoneApp"));

        assertEquals("round", WatchProtocol.resolveScreenFormFactor(true, 466, 466));
        assertEquals("square", WatchProtocol.resolveScreenFormFactor(false, 378, 476));
        assertEquals("square", WatchProtocol.resolveScreenFormFactor(false, 372, 430));
        assertEquals("capsule", WatchProtocol.resolveScreenFormFactor(false, 212, 520));
        JSONObject roundHello = WatchProtocol.buildHelloRequest("h_round", "1.1.4", 180, true, "round");
        assertEquals("round", roundHello.getString("screen"));
        JSONObject squareHello = WatchProtocol.buildHelloRequest("h_sq", "1.1.4", 180, false, "square");
        assertEquals("square", squareHello.getString("screen"));

        JSONObject prepare = WatchProtocol.buildRequest("abc_2", "prepare", "climate", null, "open", "0.1.23");
        assertEquals("prepare", prepare.getString("type"));
        assertEquals("climate", prepare.getString("action"));
        assertEquals("open", prepare.getString("controlDirection"));

        JSONObject carImg = WatchProtocol.buildCarImageRequest("abc_3", "hash1234", 2);
        assertEquals("car_image", carImg.getString("type"));
        assertEquals("hash1234", carImg.getString("hash"));
        assertEquals(2, carImg.getInt("index"));

        JSONObject ctrlIcon = WatchProtocol.buildControlIconRequest("abc_4", "iconhash", 1);
        assertEquals("control_icon", ctrlIcon.getString("type"));
        assertEquals("iconhash", ctrlIcon.getString("hash"));
        assertEquals(1, ctrlIcon.getInt("index"));

        assertTrue(WatchProtocol.isActionActive("lock", "lock", true));
        assertFalse(WatchProtocol.isActionActive("lock", "unlock", true));
        assertTrue(WatchProtocol.isActionActive("climate", "close", true));
        assertFalse(WatchProtocol.isActionActive("climate", "open", true));
        assertFalse(WatchProtocol.isActionActive("lock", "lock", false));
    }

    @Test public void validatesCompatibilityAndDirectionLabels() throws Exception {
        assertEquals("", WatchProtocol.compatibilityMessage(
                new JSONObject().put("v", 1).put("protocol", 1).put("phoneApp", "0.1.23"), "0.1.23"));
        assertEquals("请更新手机端到配套版本", WatchProtocol.compatibilityMessage(
                new JSONObject().put("v", 1).put("protocol", 1).put("phoneApp", "0.1.10"), "0.1.23"));
        assertEquals("", WatchProtocol.compatibilityMessage(
                new JSONObject().put("v", 1).put("protocol", 1).put("phoneApp", "1.0.0"), "0.9.8"));
        assertEquals("", WatchProtocol.compatibilityMessage(
                new JSONObject().put("v", 1).put("protocol", 1).put("phoneApp", "0.10.8"), "1.0.0"));
        assertEquals("请更新手表端到配套版本", WatchProtocol.compatibilityMessage(
                new JSONObject().put("v", 1).put("protocol", 1).put("phoneApp", "2.0.0"), "1.0.0"));
        assertEquals("请更新手机端到配套版本", WatchProtocol.compatibilityMessage(
                new JSONObject().put("v", 1).put("protocol", 1).put("phoneApp", "1.0.0"), "2.0.0"));

        Map<String, String> directions = WatchProtocol.readControlDirections(
                new JSONObject().put("lock", "unlock").put("window_vent", "close").put("climate", "open"), null);
        assertEquals("解锁", WatchProtocol.controlLabel("lock", directions.get("lock")));
        assertEquals("关窗", WatchProtocol.controlLabel("window_vent", directions.get("window_vent")));
        assertEquals("开空调", WatchProtocol.controlLabel("climate", directions.get("climate")));
        assertEquals("lock-open.png", WatchProtocol.iconAsset("lock", "lock"));
        assertEquals("lock.png", WatchProtocol.iconAsset("lock", "unlock"));
        assertTrue(WatchProtocol.needsDirection("climate", false));
        assertFalse(WatchProtocol.needsDirection("trunk", true));
        assertEquals(2, WatchProtocol.knownActions(new JSONArray().put("climate").put("climate").put("bad").put("find")).size());
    }

    @Test public void crownScrollSwitchesBetweenFirstAndSecondPageWithThresholdAndDebounce() {
        // Light accidental brushes stay below CROWN_TRIGGER_THRESHOLD (1.4f).
        assertEquals(-1, VerticalPagerView.nextPageFromCrown(0, 2, -0.4f, 1000L, 0L));
        assertEquals(-1, VerticalPagerView.nextPageFromCrown(0, 2, -1.0f, 1000L, 0L));
        assertEquals(1, VerticalPagerView.nextPageFromCrown(0, 2, -1.5f, 1000L, 0L));
        assertEquals(0, VerticalPagerView.nextPageFromCrown(1, 2, 1.5f, 1500L, 1000L));
        assertEquals(-1, VerticalPagerView.nextPageFromCrown(0, 2, 1.5f, 1500L, 1000L));
        assertEquals(-1, VerticalPagerView.nextPageFromCrown(1, 2, -1.5f, 1500L, 1000L));
        assertEquals(-1, VerticalPagerView.nextPageFromCrown(0, 2, -1.5f, 1200L, 1000L));
        assertEquals(-1, VerticalPagerView.nextPageFromCrown(0, 2, 0.0f, 1500L, 1000L));

        // Intentional ticks within 260 ms accumulate to trigger; stale ticks reset.
        VerticalPagerView.CrownStep firstTick = VerticalPagerView.stepCrownScroll(0, 2, -0.8f, 0f, 1000L, 0L, 0L);
        assertEquals(-1, firstTick.targetPage());
        assertEquals(-0.8f, firstTick.nextAccum(), 0.001f);
        VerticalPagerView.CrownStep secondTick = VerticalPagerView.stepCrownScroll(
                0, 2, -0.8f, firstTick.nextAccum(), 1120L, 1000L, 0L);
        assertEquals(1, secondTick.targetPage());

        VerticalPagerView.CrownStep staleTick = VerticalPagerView.stepCrownScroll(
                0, 2, -0.8f, firstTick.nextAccum(), 1400L, 1000L, 0L);
        assertEquals(-1, staleTick.targetPage());
        assertEquals(-0.8f, staleTick.nextAccum(), 0.001f);
    }

    @Test public void startupRequiresUsableVehicleData() throws Exception {
        assertFalse(WatchProtocol.hasVehicleData(null));
        assertFalse(WatchProtocol.hasVehicleData(new JSONObject().put("motion", "等待车况")
                .put("fuelKm", -1).put("electricPercent", 101)));
        assertTrue(WatchProtocol.hasVehicleData(new JSONObject().put("fuelKm", 0)));
        assertTrue(WatchProtocol.hasVehicleData(new JSONObject().put("updatedAt", 1)));
        assertTrue(WatchProtocol.hasVehicleData(new JSONObject().put("motion", "已驻车")));
    }

    @Test public void fallsBackToPercentageWhenKilometersAreUnavailable() throws Exception {
        JSONObject hybrid = new JSONObject()
                .put("totalKm", 643)
                .put("electricPercent", 97)
                .put("fuelKm", 517)
                .put("fuelPercent", 48);
        assertEquals("643 km", WatchProtocol.heroDisplay(hybrid));
        WatchProtocol.EnergyBreakdown hybridEnergy = WatchProtocol.energyBreakdown(hybrid);
        assertEquals("97%", hybridEnergy.electric());
        assertEquals("517 km", hybridEnergy.fuel());
        assertTrue(hybridEnergy.showElectric());
        assertTrue(hybridEnergy.showFuel());
        assertTrue(hybridEnergy.showsBreakdown());

        JSONObject ev = new JSONObject().put("electricPercent", 84);
        assertEquals("84%", WatchProtocol.heroDisplay(ev));
        assertEquals("84%", WatchProtocol.heroNumber("84%"));
        assertEquals("", WatchProtocol.heroUnit("84%"));
        assertEquals("301", WatchProtocol.heroNumber("301 km"));
        assertEquals(" km", WatchProtocol.heroUnit("301 km"));
        WatchProtocol.EnergyBreakdown evEnergy = WatchProtocol.energyBreakdown(ev);
        assertEquals("84%", evEnergy.electric());
        assertEquals("— km", evEnergy.fuel());
        assertTrue(evEnergy.showElectric());
        assertFalse(evEnergy.showFuel());
        assertTrue(evEnergy.showsBreakdown());

        WatchProtocol.EnergyBreakdown fuelOnly = WatchProtocol.energyBreakdown(new JSONObject().put("fuelKm", 0));
        assertFalse(fuelOnly.showElectric());
        assertTrue(fuelOnly.showFuel());
        assertEquals("0 km", fuelOnly.fuel());

        WatchProtocol.EnergyBreakdown unknown = WatchProtocol.energyBreakdown(null);
        assertTrue(unknown.showElectric());
        assertTrue(unknown.showFuel());
        JSONObject totalOnly = new JSONObject().put("totalKm", 277);
        assertEquals("277 km", WatchProtocol.heroDisplay(totalOnly));
        WatchProtocol.EnergyBreakdown totalOnlyEnergy = WatchProtocol.energyBreakdown(totalOnly);
        assertFalse(totalOnlyEnergy.showsBreakdown());
        assertFalse(unknown.showsBreakdown());
        assertEquals("", WatchProtocol.singleScreenRangeSummary(null));
        assertEquals("643 km · 电 97% · 油 517 km", WatchProtocol.singleScreenRangeSummary(hybrid));
        JSONObject deepalErev = new JSONObject()
                .put("electricKm", 85)
                .put("electricPercent", 27)
                .put("fuelKm", 620);
        assertEquals("705 km", WatchProtocol.heroDisplay(deepalErev));
        assertEquals("705 km · 电 85 km · 油 620 km", WatchProtocol.singleScreenRangeSummary(deepalErev));
        assertEquals("540 km", WatchProtocol.heroDisplay(new JSONObject().put("fuelKm", 540)));

        assertEquals("84% · 电 84%", WatchProtocol.singleScreenRangeSummary(ev));
        JSONObject gwmPureFuelPctOnly = new JSONObject().put("fuelPercent", 50);
        assertEquals("50%", WatchProtocol.heroDisplay(gwmPureFuelPctOnly));
        assertEquals("50% · 油 50%", WatchProtocol.singleScreenRangeSummary(gwmPureFuelPctOnly));
    }

    @Test public void adaptsRoundWatchHomeMetricsByDialSizeAndPreservesRectDefault() {
        WatchProtocol.RoundHomeMetrics compact = WatchProtocol.RoundHomeMetrics.forDiameterDp(192);
        WatchProtocol.RoundHomeMetrics standard = WatchProtocol.RoundHomeMetrics.forDiameterDp(233);
        WatchProtocol.RoundHomeMetrics large = WatchProtocol.RoundHomeMetrics.forDiameterDp(290);
        WatchProtocol.RoundHomeMetrics rect = WatchProtocol.RoundHomeMetrics.rectDefault();

        assertEquals(14, rect.hPadDp());
        assertEquals(0, rect.modelMaxWidthDp());
        assertEquals(40, standard.heroSp());
        assertEquals(22, standard.hPadDp());
        assertTrue(compact.heroSp() < standard.heroSp());
        assertTrue(compact.hPadDp() < standard.hPadDp());
        assertTrue(large.heroSp() > standard.heroSp());
        assertTrue(large.hPadDp() > standard.hPadDp());
        assertTrue(compact.modelMaxWidthDp() < standard.modelMaxWidthDp()
                && standard.modelMaxWidthDp() < large.modelMaxWidthDp());
    }

    @Test public void mapsCircularWatchDimensionsToS5DesignWidth336AndFitsWithoutOverflow() {
        for (int diameterPx : new int[]{396, 454, 466, 480}) {
            WatchProtocol.WatchScale scale = new WatchProtocol.WatchScale(true, diameterPx, 2.0f);
            assertEquals(diameterPx, scale.px(336, 233));
            assertEquals(Math.round(diameterPx * (48 / 336.0f)), scale.px(scale.roundOrb336(3), 38));
            assertEquals(Math.round(diameterPx * (36 / 336.0f)), scale.px(scale.roundIcon336(3), 28));
            assertEquals(diameterPx * (16 / 336.0f), scale.textPx(scale.roundLabel336(3)), 0.05f);
            assertEquals(diameterPx * (13 / 336.0f), scale.textPx(scale.roundHint336(3)), 0.05f);
            assertEquals(Math.round(diameterPx * (46 / 336.0f)), scale.px(scale.roundOrb336(4), 40));
            assertEquals(Math.round(diameterPx * (36 / 336.0f)), scale.px(scale.roundIcon336(4), 30));
            assertEquals(diameterPx * (16 / 336.0f), scale.textPx(scale.roundLabel336(4)), 0.05f);
            for (float factor : new float[]{0.90f, 1.00f, 1.14f, 1.24f}) {
                for (int count = 1; count <= 5; count++) {
                    assertTrue("overflow at count=" + count + " scale=" + factor,
                            WatchProtocol.WatchScale.roundControlsEstimatedHeight336(count, true, factor) <= 336);
                }
            }
        }
        // Verify OPPO Watch X2 (466x466, 320dpi) 3-action controls legibility & L/XL scaling
        WatchProtocol.WatchScale oppoX2 = new WatchProtocol.WatchScale(true, 466, 2.0f);
        WatchProtocol.WatchScale.RoundControlMetrics m3 = oppoX2.roundControlMetrics336(3, 1.0f);
        WatchProtocol.WatchScale.RoundControlMetrics l3 = oppoX2.roundControlMetrics336(3, 1.14f);
        WatchProtocol.WatchScale.RoundControlMetrics xl3 = oppoX2.roundControlMetrics336(3, 1.24f);
        assertEquals(22, m3.sidePad336());
        assertEquals(26, WatchProtocol.WatchScale.roundControlsSidePadding336(4));
        assertTrue(oppoX2.px(m3.orb336(), 38) >= 66);
        assertTrue(oppoX2.px(m3.icon336(), 28) >= 49);
        assertTrue(oppoX2.textPx(m3.label336()) >= 22.0f);
        assertTrue(oppoX2.textPx(m3.hint336()) >= 18.0f);
        assertTrue(l3.orb336() > m3.orb336() && xl3.orb336() > l3.orb336());
        assertTrue(l3.tileHeight336() > m3.tileHeight336() && xl3.tileHeight336() > l3.tileHeight336());
        WatchProtocol.WatchScale rect = new WatchProtocol.WatchScale(false, 400, 2.0f);
        assertEquals(28, rect.px(36, 14));
        assertTrue(WatchProtocol.shouldInterceptBack(true, false, false, 0));
        assertTrue(WatchProtocol.shouldInterceptBack(false, true, false, 0));
        assertTrue(WatchProtocol.shouldInterceptBack(false, false, true, 1));
        assertFalse(WatchProtocol.shouldInterceptBack(false, false, true, 0));
        assertFalse(WatchProtocol.shouldInterceptBack(false, false, false, 1));
    }

    @Test public void mapsLynkClimateAndAllExpandedCategoriesToBuiltInAssets() {
        assertEquals("climate.png", WatchProtocol.iconAsset("lynk_window", null, "空调"));
        assertEquals("climate.png", WatchProtocol.iconAsset("lynk_window", "close", "关空调"));
        assertEquals("lynk-engine.png", WatchProtocol.iconAsset("lynk_unlock", "open", "发动机"));
        assertEquals("lock.png", WatchProtocol.iconAsset("lynk_kjck", "unlock", "解锁"));
        assertEquals("lock-open.png", WatchProtocol.iconAsset("lynk_kjck", "lock", "上锁"));
        assertEquals("lynk-sunroof.png", WatchProtocol.iconAsset("lynk_ccqk", "open", "遮阳帘"));
        assertEquals("purify.png", WatchProtocol.iconAsset("lynk_ccqk", "open", "净化"));
        assertEquals("defrost.png", WatchProtocol.iconAsset("lynk_ccqk", "open", "除霜"));
        assertEquals("sentry.png", WatchProtocol.iconAsset("lynk_ccqk", "open", "哨兵"));
        assertEquals("lynk-engine.png", WatchProtocol.iconAsset("engine", "open"));
        assertEquals("lynk-sunroof.png", WatchProtocol.iconAsset("sunroof", "close"));
    }

    @Test public void disablingSwitchStateCheckExposesDirectionlessControlsOnWatch() throws Exception {
        // Default switchStateCheck=true blocks missing-direction switch/lock actions in live mode
        assertFalse(WatchProtocol.canExposeAction("live", true, false, true, false, false));
        assertFalse(WatchProtocol.canExposeAction("live", true, false, false, true, true));
        assertTrue(WatchProtocol.canExposeAction("live", true, true, true, false, false));

        // When switchStateCheck=false, watch exposes phone-approved controls without local direction gate
        assertTrue(WatchProtocol.canExposeAction("live", false, false, true, false, false));
        assertTrue(WatchProtocol.canExposeAction("live", false, false, true, true, true));

        // Stateless single-tap switch actions declared in tapActions bypass direction requirement even with switchStateCheck=true
        var taps = WatchProtocol.readTapActions(new JSONArray().put("defrost").put("li_wheel").put("unknown_id"));
        assertEquals(java.util.Set.of("defrost", "li_wheel"), taps);
        assertFalse(WatchProtocol.needsDirection("defrost", true, taps));
        assertFalse(WatchProtocol.needsDirection("li_wheel", true, taps));
        assertTrue(WatchProtocol.needsDirection("sentry", true, taps));
        assertTrue(WatchProtocol.canExposeAction("live", true, false,
                WatchProtocol.needsDirection("defrost", true, taps), false, false));

        // li_* actions are supported on any control-enabled external brandpack (e.g. HAJIRUI, AVATR, MG, ROEWE, XIAOMI, LIXIANG)
        for (String ext : new String[]{"LIXIANG", "HAJIRUI", "AVATR", "XIAOMI", "MG", "ROEWE"}) {
            assertTrue(WatchProtocol.isBrandActionSupported(ext, true, "li_wheel"));
            assertTrue(WatchProtocol.isBrandActionSupported(ext, true, "li_frunk"));
            assertFalse(WatchProtocol.isBrandActionSupported(ext, false, "li_wheel"));
        }
        for (String builtin : new String[]{"GALAXY", "LYNKCO", "GEELY", "ZEEKR"}) {
            assertFalse(WatchProtocol.isBrandActionSupported(builtin, true, "li_wheel"));
        }
    }

    @Test public void longPressTriggerHelpersValidateModeSlopProgressAndPrepareAutoExecution() throws Exception {
        assertEquals(WatchProtocol.TRIGGER_DIALOG, WatchProtocol.normalizeTriggerMode(null));
        assertEquals(WatchProtocol.TRIGGER_DIALOG, WatchProtocol.normalizeTriggerMode(""));
        assertEquals(WatchProtocol.TRIGGER_DIALOG, WatchProtocol.normalizeTriggerMode("dialog"));
        assertEquals(WatchProtocol.TRIGGER_LONG_PRESS, WatchProtocol.normalizeTriggerMode("long_press"));
        assertFalse(WatchProtocol.isLongPressTrigger("dialog"));
        assertTrue(WatchProtocol.isLongPressTrigger("long_press"));

        assertFalse(WatchProtocol.exceedsHoldSlop(6f, 8f, 12));
        assertTrue(WatchProtocol.exceedsHoldSlop(13f, 0f, 12));
        assertTrue(WatchProtocol.exceedsHoldSlop(9f, 9f, 12));

        assertEquals(1500, WatchProtocol.holdProgressLevel(0L));
        assertTrue(WatchProtocol.holdProgressLevel(350L) > 5000 && WatchProtocol.holdProgressLevel(350L) < 6500);
        assertEquals(10_000, WatchProtocol.holdProgressLevel(WatchProtocol.HOLD_DURATION_MS));
        assertEquals(10_000, WatchProtocol.holdProgressLevel(900L));

        assertTrue(WatchProtocol.shouldAutoExecutePrepare(Boolean.FALSE, false, false));
        assertFalse(WatchProtocol.shouldAutoExecutePrepare(Boolean.TRUE, false, false));
        assertTrue(WatchProtocol.shouldAutoExecutePrepare(Boolean.TRUE, true, false));
        assertFalse(WatchProtocol.shouldAutoExecutePrepare(Boolean.TRUE, true, true));

        JSONObject config = new JSONObject().put("v", 1).put("id", "cfg_123456").put("type", "config")
                .put("trigger", "long_press").put("haptics", true);
        assertTrue(WatchProtocol.isConfigPush(config));
        assertFalse(WatchProtocol.isConfigPush(new JSONObject().put("v", 1).put("type", "reply")));
        assertFalse(WatchProtocol.isConfigPush(null));
    }

    @Test public void dialTokensAndAllBrandCustomControlLabelsHonorFourCharCapAndLynkSafety() throws Exception {
        JSONObject labels = new JSONObject()
                .put("climate", "极速降温")
                .put("trunk", "电尾门")
                .put("lock", "功能1")
                .put("lynk_unlock", "主驾车锁")
                .put("lynk_window", "透气");
        JSONObject states = new JSONObject().put("lynk_window", "unknown");

        assertEquals("极速降温", WatchProtocol.displayControlLabel(labels, states, "climate", "open"));
        assertEquals("电尾门", WatchProtocol.displayControlLabel(labels, states, "trunk", null));
        assertEquals("解锁", WatchProtocol.displayControlLabel(labels, states, "lock", "unlock"));
        assertEquals("主驾车锁", WatchProtocol.displayControlLabel(labels, states, "lynk_unlock", null));
        assertEquals("待验证", WatchProtocol.displayControlLabel(labels, states, "lynk_window", null));

        JSONObject dial5 = new JSONObject()
                .put("rev", 3)
                .put("scale", "L")
                .put("hero", "elec_pct")
                .put("evKm", 410)
                .put("bars", true)
                .put("title", false)
                .put("meta", "min")
                .put("slots", 5);
        assertEquals(5, WatchProtocol.homeActions("LIXIANG", dial5));
        assertEquals(4, WatchProtocol.homeActions("LIXIANG", null));
        assertEquals(1.14f, WatchProtocol.textScaleFactor(dial5), 0.001f);
        assertEquals(0.90f, WatchProtocol.textScaleFactor(new JSONObject().put("scale", "S")), 0.001f);
        assertFalse(WatchProtocol.dialShowsTitle(dial5));
        assertTrue(WatchProtocol.dialMinimalMeta(dial5));
        assertTrue(WatchProtocol.dialShowsSettings(dial5));
        assertTrue(WatchProtocol.dialShowsSettings(null));
        assertFalse(WatchProtocol.dialShowsSettings(new JSONObject().put("settings", false)));

        JSONObject phev = new JSONObject()
                .put("totalKm", 920)
                .put("electricPercent", 86)
                .put("fuelKm", 770)
                .put("fuelPercent", 65);
        assertEquals("86%", WatchProtocol.heroDisplay(phev, dial5));
        WatchProtocol.EnergyBreakdown breakdown = WatchProtocol.energyBreakdown(phev, dial5);
        assertEquals("410 km", breakdown.electric());
        assertEquals("770 km", breakdown.fuel());

        JSONObject noBarsDial = new JSONObject().put("bars", false);
        assertFalse(WatchProtocol.energyBreakdown(phev, noBarsDial).showsBreakdown());
        assertEquals("920 km", WatchProtocol.singleScreenRangeSummary(phev, noBarsDial));
    }

    @Test public void detectsProactiveBrandSwitchConfigPushEvenWhenDialRevisionRemainsZero() throws Exception {
        JSONObject switchPush = new JSONObject()
                .put("v", 1)
                .put("id", "cfg_switch")
                .put("type", "config")
                .put("brand", "DEEPAL")
                .put("brandName", "深蓝汽车")
                .put("trigger", "long_press")
                .put("haptics", true)
                .put("dial", new JSONObject().put("rev", 0));

        assertTrue(WatchProtocol.isBrandSwitchPush(switchPush, "ZEEKR"));
        assertFalse(WatchProtocol.isBrandSwitchPush(switchPush, "DEEPAL"));
        assertFalse(WatchProtocol.isBrandSwitchPush(
                new JSONObject().put("v", 1).put("id", "cfg_plain").put("type", "config"), "ZEEKR"));
        assertEquals("DEEPAL", WatchProtocol.normalizeBrand("DEEPAL"));
        assertEquals("GALAXY", WatchProtocol.normalizeBrand("invalid-brand"));
    }

    @Test public void watchLocalTextScaleOverrideFollowsPhoneByDefaultAndSupportsDirectWristOverride() throws Exception {
        JSONObject phoneLarge = new JSONObject().put("scale", "L");
        assertEquals(WatchProtocol.SCALE_AUTO, WatchProtocol.normalizeLocalTextScale(null));
        assertEquals(WatchProtocol.SCALE_AUTO, WatchProtocol.normalizeLocalTextScale(""));
        assertEquals(WatchProtocol.SCALE_AUTO, WatchProtocol.normalizeLocalTextScale("unknown"));
        assertEquals(WatchProtocol.SCALE_LARGE, WatchProtocol.normalizeLocalTextScale("l"));
        assertEquals(WatchProtocol.SCALE_XL, WatchProtocol.normalizeLocalTextScale("xl"));

        // Default AUTO inherits phone dial scale (M=1.00 when absent, L=1.14 when configured in phone Dial Studio)
        assertEquals(1.00f, WatchProtocol.resolveEffectiveTextScale(null, WatchProtocol.SCALE_AUTO), 0.001f);
        assertEquals(1.14f, WatchProtocol.resolveEffectiveTextScale(phoneLarge, WatchProtocol.SCALE_AUTO), 0.001f);
        assertEquals("跟随手机（大字 L）", WatchProtocol.localTextScaleSummary(WatchProtocol.SCALE_AUTO, phoneLarge));
        assertEquals("跟随手机（标准 M）", WatchProtocol.localTextScaleSummary(null, null));

        // Explicit watch-side override takes precedence over phone scale without mutating phone config
        assertEquals(1.24f, WatchProtocol.resolveEffectiveTextScale(null, "XL"), 0.001f);
        assertEquals(0.90f, WatchProtocol.resolveEffectiveTextScale(phoneLarge, "S"), 0.001f);
        assertEquals("特大 (XL)", WatchProtocol.localTextScaleSummary("XL", phoneLarge));
    }

    @Test public void regularConfirmationShowsDisableHintWhileTier3VehicleSwitchOmitsIt() {
        assertEquals("可在手机「车控授权」关闭确认",
                WatchProtocol.resolveConfirmHint("开启空调", "123e4567-e89b-12d3-a456-426614174000"));
        assertEquals("",
                WatchProtocol.resolveConfirmHint("确认官方App已切至「深蓝 S07」？", WatchProtocol.TIER3_CONFIRM_TOKEN));
        assertEquals("",
                WatchProtocol.resolveConfirmHint("", "123e4567-e89b-12d3-a456-426614174000"));
    }

    @Test public void resolvesEstimatedFuelAndElectricBarPercentsWhenOfficialWidgetExposesOnlyRangeKm() throws Exception {
        JSONObject deepalL07 = new JSONObject()
                .put("electricKm", 125)
                .put("electricPercent", 53)
                .put("fuelKm", 225);
        assertEquals(53, WatchProtocol.resolveElectricBarPercent(deepalL07, null, false));
        assertEquals(28, WatchProtocol.resolveFuelBarPercent(deepalL07, false));
        assertEquals(-1, WatchProtocol.resolveFuelBarPercent(deepalL07, true));

        JSONObject kmOnly = new JSONObject().put("electricKm", 150).put("fuelKm", 0);
        assertEquals(30, WatchProtocol.resolveElectricBarPercent(kmOnly, null, false));
        assertEquals(0, WatchProtocol.resolveFuelBarPercent(kmOnly, false));

        JSONObject dialEvKmFallback = new JSONObject();
        JSONObject dial = new JSONObject().put("evKm", 200);
        assertEquals(40, WatchProtocol.resolveElectricBarPercent(dialEvKmFallback, dial, false));
        assertEquals(-1, WatchProtocol.resolveFuelBarPercent(dialEvKmFallback, false));
    }

    @Test public void compactsVerboseChargingStatusWhilePreservingRemainingTimeAndAlerts() {
        assertEquals("已驻车", WatchProtocol.compactChargingMotion("已驻车"));
        assertEquals("正在充电", WatchProtocol.compactChargingMotion("正在充电"));
        assertEquals("已充满", WatchProtocol.compactChargingMotion("已充满"));
        assertEquals("充电 · 剩1小时25分",
                WatchProtocol.compactChargingMotion("正在充电 · 预计剩余 1 小时 25 分钟充满"));
        assertEquals("充电 · 剩2小时10分",
                WatchProtocol.compactChargingMotion("站岗中 · 正在充电 · 预计剩余 2 小时 10 分钟充满"));
        assertEquals("充电 · 剩25分",
                WatchProtocol.compactChargingMotion("站岗中 · 充电中，需25分"));
        assertEquals("快充 · 剩28分",
                WatchProtocol.compactChargingMotion("充电中 · 快充 · 28分钟后充满"));
        assertEquals("车门未锁 · 充1小时25分",
                WatchProtocol.compactChargingMotion("车门未锁 · 正在充电 · 预计剩余 1 小时 25 分钟充满"));
        assertEquals(0xffc7a7ff,
                VehicleMotionColor.of(WatchProtocol.compactChargingMotion("正在充电 · 预计剩余 1 小时 25 分钟充满"), false));
        assertEquals(0xff683bbc,
                VehicleMotionColor.of(WatchProtocol.compactChargingMotion("正在充电 · 预计剩余 1 小时 25 分钟充满"), true));
    }

    @Test public void stalledSlotLoadingTriggersOneShotAutoRefreshAndConvergesWithoutBypassingBlocks() throws Exception {
        java.util.List<String> galaxyMapped = java.util.Arrays.asList("lock", "find", "climate", "window_vent");
        java.util.Map<String, Long> loadingSince = new java.util.LinkedHashMap<String, Long>();
        java.util.Set<String> autoRefreshed = new java.util.HashSet<String>();
        JSONObject rawLoading = new JSONObject().put("window_vent", "loading");

        // 1. While controlPending or phoneConfirmation is active, loading timer keeps refreshing and never expires
        JSONObject whilePending = WatchProtocol.normalizeStalledLoadingStates(
                rawLoading, null, galaxyMapped, true, loadingSince, 1_000L,
                WatchProtocol.STALLED_SLOT_LOADING_TIMEOUT_MS);
        assertEquals("loading", whilePending.optString("window_vent"));
        assertFalse(WatchProtocol.shouldAutoRefreshStalledLoading(
                rawLoading, galaxyMapped, true, loadingSince, autoRefreshed, 20_000L,
                WatchProtocol.AUTO_REFRESH_STALLED_LOADING_MS));

        JSONObject stillPendingAt20s = WatchProtocol.normalizeStalledLoadingStates(
                rawLoading, null, galaxyMapped, true, loadingSince, 20_000L,
                WatchProtocol.STALLED_SLOT_LOADING_TIMEOUT_MS);
        assertEquals("loading", stillPendingAt20s.optString("window_vent"));

        // 2. Once controlPending turns false (t = 21_000ms), post-observation countdown starts from 20_000ms
        JSONObject at25s = WatchProtocol.normalizeStalledLoadingStates(
                rawLoading, null, galaxyMapped, false, loadingSince, 25_000L,
                WatchProtocol.STALLED_SLOT_LOADING_TIMEOUT_MS);
        assertEquals("loading", at25s.optString("window_vent"));
        assertFalse(WatchProtocol.shouldAutoRefreshStalledLoading(
                rawLoading, galaxyMapped, false, loadingSince, autoRefreshed, 25_000L,
                WatchProtocol.AUTO_REFRESH_STALLED_LOADING_MS));

        // At +6.5s (t = 26_500ms): triggers ONE automatic refresh probe, and does not repeat on next poll
        assertTrue(WatchProtocol.shouldAutoRefreshStalledLoading(
                rawLoading, galaxyMapped, false, loadingSince, autoRefreshed, 26_500L,
                WatchProtocol.AUTO_REFRESH_STALLED_LOADING_MS));
        assertFalse("One-shot auto-refresh must not loop on subsequent status polls",
                WatchProtocol.shouldAutoRefreshStalledLoading(
                        rawLoading, galaxyMapped, false, loadingSince, autoRefreshed, 28_500L,
                        WatchProtocol.AUTO_REFRESH_STALLED_LOADING_MS));

        // 3. At +15s (t = 35_000ms): converges "loading" -> "unknown" ("状态未知"), exits "加载中", and STILL blocks control
        JSONObject converged = WatchProtocol.normalizeStalledLoadingStates(
                rawLoading, null, galaxyMapped, false, loadingSince, 35_000L,
                WatchProtocol.STALLED_SLOT_LOADING_TIMEOUT_MS);
        assertEquals("unknown", converged.optString("window_vent"));
        assertEquals("状态未知", WatchProtocol.controlHint(converged, "window_vent"));
        assertTrue("Converged unknown slot must remain blocked from blind execution",
                WatchProtocol.blocksControl(null, converged, "window_vent"));

        // 4. Verified Lynk slot converges "loading" -> "state_unknown" while preserving its short label
        java.util.List<String> lynkMapped = java.util.Arrays.asList("lynk_window");
        java.util.Map<String, Long> lynkSince = new java.util.LinkedHashMap<String, Long>();
        JSONObject lynkLabels = new JSONObject().put("lynk_window", "关窗");
        JSONObject lynkRaw = new JSONObject().put("lynk_window", "loading");
        WatchProtocol.normalizeStalledLoadingStates(
                lynkRaw, lynkLabels, lynkMapped, false, lynkSince, 1_000L,
                WatchProtocol.STALLED_SLOT_LOADING_TIMEOUT_MS);
        JSONObject lynkConverged = WatchProtocol.normalizeStalledLoadingStates(
                lynkRaw, lynkLabels, lynkMapped, false, lynkSince, 16_000L,
                WatchProtocol.STALLED_SLOT_LOADING_TIMEOUT_MS);
        assertEquals("state_unknown", lynkConverged.optString("lynk_window"));
        assertEquals("状态未知", WatchProtocol.controlHint(lynkConverged, "lynk_window"));
        assertEquals("关窗", WatchProtocol.lynkControlLabel(lynkLabels, lynkConverged, "lynk_window"));

        // 5. Once official card pushes settled frame (rawStates empty), tracking resets so a future command starts fresh
        WatchProtocol.normalizeStalledLoadingStates(
                new JSONObject(), null, galaxyMapped, false, loadingSince, 40_000L,
                WatchProtocol.STALLED_SLOT_LOADING_TIMEOUT_MS);
        assertTrue(loadingSince.isEmpty());
        assertFalse(WatchProtocol.shouldAutoRefreshStalledLoading(
                new JSONObject(), galaxyMapped, false, loadingSince, autoRefreshed, 40_000L,
                WatchProtocol.AUTO_REFRESH_STALLED_LOADING_MS));
        assertTrue(autoRefreshed.isEmpty());
    }
}
