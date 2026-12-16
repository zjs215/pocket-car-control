package com.otrong.carcontrol.watch;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class WatchProtocolTest {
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
        assertEquals("请更新手表端到配套版本", WatchProtocol.compatibilityMessage(
                new JSONObject().put("v", 1).put("protocol", 1).put("phoneApp", "1.0.0"), "0.1.23"));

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
        assertEquals("84% · 电 84%", WatchProtocol.singleScreenRangeSummary(ev));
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
            assertEquals(Math.round(diameterPx * (38 / 336.0f)), scale.px(scale.roundOrb336(3), 36));
            assertEquals(Math.round(diameterPx * (30 / 336.0f)), scale.px(scale.roundIcon336(3), 26));
            assertEquals(diameterPx * (13 / 336.0f), scale.textPx(scale.roundLabel336(3)), 0.05f);
            assertEquals(Math.round(diameterPx * (42 / 336.0f)), scale.px(scale.roundOrb336(4), 38));
            assertEquals(Math.round(diameterPx * (34 / 336.0f)), scale.px(scale.roundIcon336(4), 28));
            assertEquals(diameterPx * (14 / 336.0f), scale.textPx(scale.roundLabel336(4)), 0.05f);
            assertTrue(WatchProtocol.WatchScale.roundControlsEstimatedHeight336(1, true) <= 336);
            assertTrue(WatchProtocol.WatchScale.roundControlsEstimatedHeight336(2, true) <= 336);
            assertTrue(WatchProtocol.WatchScale.roundControlsEstimatedHeight336(3, true) <= 336);
            assertTrue(WatchProtocol.WatchScale.roundControlsEstimatedHeight336(4, true) <= 336);
        }
        WatchProtocol.WatchScale rect = new WatchProtocol.WatchScale(false, 400, 2.0f);
        assertEquals(28, rect.px(36, 14));
        assertTrue(WatchProtocol.shouldInterceptBack(true, false, false, 0));
        assertTrue(WatchProtocol.shouldInterceptBack(false, true, false, 0));
        assertTrue(WatchProtocol.shouldInterceptBack(false, false, true, 1));
        assertFalse(WatchProtocol.shouldInterceptBack(false, false, true, 0));
        assertFalse(WatchProtocol.shouldInterceptBack(false, false, false, 1));
    }
}
