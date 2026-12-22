package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class XpengTrunkDoubleTapTest {

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static JSONObject xpengJson() throws Exception {
        return new JSONObject(new String(
                Files.readAllBytes(brandPacksDir().resolve("xpeng.json")), StandardCharsets.UTF_8));
    }

    @Test public void verifiedXpengV1EnablesBuiltInTrunkDoubleTapWithoutRequiringPackReimport() throws Exception {
        BrandPack verified = BrandPackStore.verified(
                Files.readAllBytes(brandPacksDir().resolve("xpeng-v1.brandpack")));
        BrandConfig xpeng = new BrandConfig(verified);

        assertEquals("XPENG", xpeng.id);
        assertNull(verified.controls().doubleTapConfirm());
        assertNotNull(xpeng.doubleTapConfirm());
        assertEquals(Set.of(CarAction.TRUNK), xpeng.doubleTapConfirm().actions());
        assertEquals(700L, xpeng.secondTapMinDelayMs(CarAction.TRUNK));
        assertEquals(4_000L, xpeng.secondTapTimeoutMs(CarAction.TRUNK));
        assertTrue(xpeng.requiresDoubleTapConfirm(CarAction.TRUNK));
        assertTrue(xpeng.requiresSecondTap(CarAction.TRUNK));

        for (CarAction singleTap : List.of(
                CarAction.LOCK, CarAction.CLIMATE, CarAction.COOL, CarAction.HEAT,
                CarAction.PURIFY, CarAction.WINDOW_OPEN, CarAction.SENTRY, CarAction.FIND)) {
            assertFalse(singleTap.id, xpeng.requiresDoubleTapConfirm(singleTap));
            assertFalse(singleTap.id, xpeng.requiresSecondTap(singleTap));
            assertEquals(0L, xpeng.secondTapMinDelayMs(singleTap));
        }

        // Background widget broadcast passes second-tap gate even when foregroundLaunch toggle is disabled.
        assertFalse(xpeng.controls.foregroundLaunch());
        assertTrue(ActionRouter.canCompleteSecondTap(
                true, true, true, xpeng.controls.foregroundLaunch(), false, false, true));
    }

    @Test public void parsesCustomDoubleTapConfirmOverridesAndExplicitEmptyOptOut() throws Exception {
        JSONObject customJson = xpengJson();
        customJson.getJSONObject("controls").put("doubleTapConfirm", new JSONObject()
                .put("actions", new JSONArray().put("trunk").put("window_open"))
                .put("minDelayMs", 600L)
                .put("timeoutMs", 4_500L));
        BrandConfig custom = new BrandConfig(BrandPack.parse(customJson));
        assertTrue(custom.requiresDoubleTapConfirm(CarAction.TRUNK));
        assertTrue(custom.requiresDoubleTapConfirm(CarAction.WINDOW_OPEN));
        assertFalse(custom.requiresDoubleTapConfirm(CarAction.LOCK));
        assertEquals(600L, custom.secondTapMinDelayMs(CarAction.TRUNK));
        assertEquals(4_500L, custom.secondTapTimeoutMs(CarAction.TRUNK));

        // Explicit empty actions array cleanly disables built-in XPENG trunk double-tap if a future pack removes it.
        JSONObject optOutJson = xpengJson();
        optOutJson.getJSONObject("controls").put("doubleTapConfirm", new JSONObject()
                .put("actions", new JSONArray()));
        BrandConfig optOut = new BrandConfig(BrandPack.parse(optOutJson));
        assertFalse(optOut.requiresDoubleTapConfirm(CarAction.TRUNK));
        assertFalse(optOut.requiresSecondTap(CarAction.TRUNK));

        // Validation guards
        JSONObject undeclared = xpengJson();
        undeclared.getJSONObject("controls").put("doubleTapConfirm", new JSONObject()
                .put("actions", new JSONArray().put("sunroof")));
        assertThrows(JSONException.class, () -> BrandPack.parse(undeclared));

        JSONObject duplicate = xpengJson();
        duplicate.getJSONObject("controls").put("doubleTapConfirm", new JSONObject()
                .put("actions", new JSONArray().put("trunk").put("trunk")));
        assertThrows(JSONException.class, () -> BrandPack.parse(duplicate));

        JSONObject badMinDelay = xpengJson();
        badMinDelay.getJSONObject("controls").put("doubleTapConfirm", new JSONObject()
                .put("actions", new JSONArray().put("trunk"))
                .put("minDelayMs", 100L));
        assertThrows(JSONException.class, () -> BrandPack.parse(badMinDelay));

        JSONObject invertedWindow = xpengJson();
        invertedWindow.getJSONObject("controls").put("doubleTapConfirm", new JSONObject()
                .put("actions", new JSONArray().put("trunk"))
                .put("minDelayMs", 2_500L)
                .put("timeoutMs", 2_000L));
        assertThrows(JSONException.class, () -> BrandPack.parse(invertedWindow));

        JSONObject conflictOverlay = xpengJson();
        conflictOverlay.getJSONObject("controls")
                .put("confirmOverlay", new JSONObject()
                        .put("container", "layout_confirm_overlay")
                        .put("title", "tv_confirm_title")
                        .put("accept", "btn_confirm_ok")
                        .put("cancel", "btn_confirm_cancel")
                        .put("titleKeywords", new JSONObject().put("trunk", new JSONArray().put("后备箱"))))
                .put("doubleTapConfirm", new JSONObject()
                        .put("actions", new JSONArray().put("trunk")));
        assertThrows(JSONException.class, () -> BrandPack.parse(conflictOverlay));
    }

    @Test public void evaluatesSpinnerBounceBackMinuteBoundaryAndElectricTailgateSafetyGuards() {
        int cardId = 42;
        BrandAdapter.Target firstTapTarget = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 10L, "ic_widget_3", "fp_0922",
                "开启尾门", "", null, null, 0L);

        // 1. Slot settle tracking across R0 (same revision), R1 (400ms green spinner), and R2 (bounce-back to trunk_close)
        GalaxyWidgets.Card card = new GalaxyWidgets.Card(cardId, null, List.of());
        card.markSlotDispatchSettling("ic_widget_3", 10L, 11_000L);
        // Synchronous wireState() read at R0 (revision == 10L) must NOT clear settling before R1 spinner arrives
        card.observeLiveSlot("ic_widget_3", 10L);
        assertTrue(card.isSlotDispatchSettling("ic_widget_3", 1_200L));
        // At R1 (revision == 11L, green spinner active), slot is preserved as loading -> WAIT_SLOT_LOADING
        BrandAdapter.Control spinningControl = new BrandAdapter.Control(null, "加载中", "loading", "");
        assertEquals(GalaxyWidgets.SecondTapOutcome.WAIT_SLOT_LOADING,
                GalaxyWidgets.evaluateDoubleTapReadiness(
                        firstTapTarget, false, spinningControl, "鄂AC***88", "鄂AC***88"));
        // At R2 (revision == 12L, toast "请确认周边安全后再次点击" shown and trunk_close restored, even across minute 09:22 -> 09:23)
        card.observeLiveSlot("ic_widget_3", 12L);
        assertFalse(card.isSlotDispatchSettling("ic_widget_3", 1_600L));
        BrandAdapter.Target bouncedBackTarget = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 12L, "ic_widget_3", "fp_0923_minute_ticked",
                "开启尾门", "", null, null, 0L);
        BrandAdapter.Control readyForSecondTap = new BrandAdapter.Control(
                bouncedBackTarget, "", "", "", ControlDirection.OPEN, false);
        assertEquals(GalaxyWidgets.SecondTapOutcome.CLICKED_SECOND_TAP,
                GalaxyWidgets.evaluateDoubleTapReadiness(
                        firstTapTarget, false, readyForSecondTap, "鄂AC***88", "鄂AC***88"));

        // 2. If first tap already completed and flipped title ("开启尾门" -> "关闭尾门"), never send a second tap
        BrandAdapter.Target alreadyOpenedTarget = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 13L, "ic_widget_3", "fp_opened",
                "关闭尾门", "", null, null, 0L);
        BrandAdapter.Control alreadyOpened = new BrandAdapter.Control(
                alreadyOpenedTarget, "", "", "", ControlDirection.CLOSE, false);
        assertEquals(GalaxyWidgets.SecondTapOutcome.ALREADY_COMPLETED_FIRST_TAP,
                GalaxyWidgets.evaluateDoubleTapReadiness(
                        firstTapTarget, false, alreadyOpened, "鄂AC***88", "鄂AC***88"));

        // 3. Cross-vehicle switch during 700ms window aborts second tap safely
        assertEquals(GalaxyWidgets.SecondTapOutcome.ABORTED,
                GalaxyWidgets.evaluateDoubleTapReadiness(
                        firstTapTarget, false, readyForSecondTap, "鄂AC***88", "粤B***99"));

        // 4. Slot reconfigured to another slot or missing control aborts safely
        BrandAdapter.Target movedSlotTarget = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 12L, "ic_widget_4", "fp_0923",
                "开启尾门", "", null, null, 0L);
        assertEquals(GalaxyWidgets.SecondTapOutcome.ABORTED,
                GalaxyWidgets.evaluateDoubleTapReadiness(
                        firstTapTarget, false,
                        new BrandAdapter.Control(movedSlotTarget, "", "", "", ControlDirection.OPEN, false),
                        "鄂AC***88", "鄂AC***88"));
    }

    @Test public void supportsXpengDirectionalAndToggleTrunkAndClimateVoiceCommands() throws Exception {
        BrandConfig xpeng = new BrandConfig(BrandPack.parse(xpengJson()));
        MiHomeVoice miHome = new MiHomeVoice();

        var trunkToggle = miHome.parse(xpeng, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "x1", 1000L, "XPENG_EXTERNAL:TRUNK", null, null));
        assertNotNull(trunkToggle);
        assertEquals(CarAction.TRUNK, trunkToggle.action());
        assertNull(trunkToggle.direction());

        var trunkOpen = miHome.parse(xpeng, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "x2", 1000L, "XPENG_EXTERNAL:TRUNK_OPEN", null, null));
        assertNotNull(trunkOpen);
        assertEquals(CarAction.TRUNK, trunkOpen.action());
        assertEquals(ControlDirection.OPEN, trunkOpen.direction());
        assertEquals("", trunkOpen.directionBlock(ControlDirection.OPEN));
        assertFalse(trunkOpen.directionBlock(ControlDirection.CLOSE).isEmpty());

        var trunkClose = miHome.parse(xpeng, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "x3", 1000L, "XPENG_EXTERNAL:TRUNK_CLOSE", null, null));
        assertNotNull(trunkClose);
        assertEquals(CarAction.TRUNK, trunkClose.action());
        assertEquals(ControlDirection.CLOSE, trunkClose.direction());
        assertEquals("", trunkClose.directionBlock(ControlDirection.CLOSE));
        assertFalse(trunkClose.directionBlock(ControlDirection.OPEN).isEmpty());

        var climateOpen = miHome.parse(xpeng, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "x4", 1000L, "XPENG_EXTERNAL:CLIMATE_OPEN", null, null));
        assertNotNull(climateOpen);
        assertEquals(CarAction.CLIMATE, climateOpen.action());
        assertEquals(ControlDirection.OPEN, climateOpen.direction());

        var climateClose = miHome.parse(xpeng, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "x5", 1000L, "XPENG_EXTERNAL:CLIMATE_CLOSE", null, null));
        assertNotNull(climateClose);
        assertEquals(CarAction.CLIMATE, climateClose.action());
        assertEquals(ControlDirection.CLOSE, climateClose.direction());
    }
}
