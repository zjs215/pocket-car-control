package com.otrong.carcontrol.phone;

import static org.junit.Assert.*;

import com.otrong.carcontrol.phone.ControlAuthorizationPrompt.Action;
import com.otrong.carcontrol.phone.ControlAuthorizationPrompt.Target;
import com.otrong.carcontrol.phone.GalaxyWidgets.RefreshEvidence;
import com.otrong.carcontrol.phone.PhoneCockpitCard.RefreshState;
import com.otrong.carcontrol.phone.WidgetReadBackJudge.Verdict;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

public final class PhoneRefreshAuthorizationTest {
    private final GalaxyWidgets.Card card = new GalaxyWidgets.Card(1, null, List.of());
    private final Target off = new Target("a", BrandConfig.GEELY, card, false, 1);
    private final Target on = new Target("a", BrandConfig.GEELY, card, true, 2);

    @Test public void guidanceCanOnlyEnableAndTheMasterKeepsItsDisplayedDirection() {
        assertTrue(ControlAuthorizationPrompt.enableOnly(off).applicableTo(off));
        assertFalse(ControlAuthorizationPrompt.enableOnly(on).applicableTo(on));
        assertFalse(ControlAuthorizationPrompt.enableOnly(off).applicableTo(on));
        ControlAuthorizationPrompt enable = ControlAuthorizationPrompt.fromMaster(off);
        ControlAuthorizationPrompt disable = ControlAuthorizationPrompt.fromMaster(on);
        assertEquals(Action.ENABLE, enable.action());
        assertEquals(Action.DISABLE, disable.action());
        assertTrue(enable.applicableTo(off));
        assertTrue(disable.applicableTo(on));
        assertFalse(enable.applicableTo(on));
        assertFalse(disable.applicableTo(off));
    }

    @Test public void staleClickOrConfirmationCannotFollowVehicleCardOrRestoredAuthorization() {
        for (Target original : List.of(on, off)) {
            ControlAuthorizationPrompt prompt = ControlAuthorizationPrompt.fromMaster(original);
            boolean armed = original.armed();
            long generation = original.generation();
            assertFalse(prompt.applicableTo(new Target("b", BrandConfig.GEELY, card, armed, generation)));
            assertFalse(prompt.applicableTo(new Target("a", BrandConfig.GALAXY, card, armed, generation)));
            assertFalse(prompt.applicableTo(new Target("a", BrandConfig.GEELY, null, armed, generation)));
            assertFalse(prompt.applicableTo(new Target("a", BrandConfig.GEELY,
                    new GalaxyWidgets.Card(card.id, null, List.of()), armed, generation)));
            assertFalse(prompt.applicableTo(new Target("a", BrandConfig.GEELY, card, !armed, generation)));
            assertFalse(prompt.applicableTo(new Target("a", BrandConfig.GEELY, card, armed, generation + 2)));
        }
    }

    @Test public void refreshAndCancelHaveNoDisarmRouteInActivityWiring() throws Exception {
        String main = new String(Files.readAllBytes(Paths.get(
                "src/main/java/com/otrong/carcontrol/phone/MainActivity.java")), StandardCharsets.UTF_8);
        assertFalse(main.contains("toggleControl("));
        assertEquals(1, main.split("ControlAuthorizationPrompt.fromMaster", -1).length - 1);
        assertTrue(main.contains("liveControl.setOnClickListener"));
        assertTrue(main.contains("dialogs.builder().setNegativeButton(\"取消\", null)"));
        assertTrue(main.contains("dialog != authorizationDialog"));
        assertTrue(main.contains("!authorizationDialog.isShowing()"));
        assertEquals(2, main.split("this::refreshCockpitReading", -1).length - 1);
        String refresh = main.substring(main.indexOf("private void refreshOfficialCard()"),
                main.indexOf("private void onCockpitTileClicked("));
        assertFalse(refresh.contains("Authorization"));
        assertFalse(refresh.contains("disarm("));
        assertFalse(refresh.contains("app.arm("));
    }

    private static final VehicleStatus BEFORE =
            new VehicleStatus(400, 100, 300, 50, null, "已驻车", 1000L, "14:10");
    private static final String SCOPE = "DEEPAL#a#1";

    private PhoneCockpitCard.RefreshBaseline baseline() {
        return PhoneCockpitCard.captureRefreshBaseline(SCOPE, BEFORE, Map.of(), 10L);
    }

    private RefreshState evaluate(RefreshEvidence evidence, long revision, VehicleStatus current) {
        return PhoneCockpitCard.evaluateRefreshCompletion(
                baseline(), SCOPE, current, Map.of(), revision, "cached", false, false, evidence);
    }

    @Test public void onlySettledProviderReadingsQualifyForSameTimeFeedback() {
        Verdict pending = Verdict.REDRAWN_PENDING_CONFIRM;
        assertTrue(RefreshEvidence.isSettledSameTimeReply(true, false, 1000, 1000, pending));
        assertFalse(RefreshEvidence.isSettledSameTimeReply(false, false, 1000, 1000, pending));
        assertFalse(RefreshEvidence.isSettledSameTimeReply(true, true, 1000, 1000, pending));
        assertFalse(RefreshEvidence.isSettledSameTimeReply(true, false, 0, 0, pending));
        assertFalse(RefreshEvidence.isSettledSameTimeReply(true, false, 1000, 999, pending));
        assertFalse(RefreshEvidence.isSettledSameTimeReply(true, false, 1000, 1000, Verdict.NO_UPDATE));
        assertFalse(RefreshEvidence.isSettledSameTimeReply(true, false, 1000, 1000,
                Verdict.REFRESHED_CONTENT_CHANGED));
        assertEquals(RefreshEvidence.OTHER, RefreshEvidence.timeout(true, false, false, false));
        assertEquals(RefreshEvidence.OTHER, RefreshEvidence.timeout(false, true, false, true));
        assertEquals(RefreshState.PENDING_CONFIRM, evaluate(RefreshEvidence.OTHER, 11, BEFORE));
        assertEquals(RefreshState.UNCHANGED, evaluate(RefreshEvidence.OTHER, 11, VehicleStatus.EMPTY));
        assertEquals(RefreshState.UNCHANGED, evaluate(
                RefreshEvidence.timeout(false, true, false, false), 11, BEFORE));
        assertEquals(RefreshState.UNCHANGED, PhoneCockpitCard.evaluateRefreshCompletion(
                baseline(), SCOPE, BEFORE, Map.of(), 11, "cached", false, true, RefreshEvidence.OTHER));
    }

    @Test public void tapAndPullReportSameTimeAndSilenceWithoutDuplicateToastOrCheckmark() {
        RefreshState same = evaluate(RefreshEvidence.timeout(false, true, true, true), 11, BEFORE);
        RefreshState silent = evaluate(RefreshEvidence.timeout(false, false, false, false), 10, BEFORE);
        assertEquals(RefreshState.SAME_TIME_PENDING, same);
        assertEquals(RefreshState.NO_REPLY, silent);
        for (RefreshState outcome : List.of(same, silent)) {
            String copy = outcome == same ? "时间未变" : "暂未收到";
            var inline = PhoneCockpitCard.formatRefreshCapsuleSpec(outcome, "14:10", true);
            assertTrue(inline.text().contains(copy));
            assertEquals(PhoneCockpitCard.RefreshGlyphMode.REFRESH_STATIC, inline.glyphMode());
            assertTrue(CockpitPullRefreshPolicy.feedbackToast(outcome, false).contains(copy));
            assertEquals("", CockpitPullRefreshPolicy.feedbackToast(outcome, true));
            assertEquals(RefreshState.IDLE, CockpitPullRefreshPolicy.resolveInlineCapsuleDisplayState(outcome, true));
            var pull = CockpitPullRefreshPolicy.formatIndicatorSpec(
                    CockpitPullRefreshPolicy.mapTerminalRefreshState(outcome),
                    CockpitPullRefreshPolicy.Availability.READY_LIVE_WIDGET, 1f, false);
            assertTrue(pull.label().contains(copy));
            assertFalse(pull.successHighlight());
        }
    }

    @Test public void genuineChangesStillWinAndCacheCannotUpgradeAuthorization() {
        VehicleStatus changed = new VehicleStatus(390, 90, 300, 48, null, "已驻车", 1000L, "14:10");
        VehicleStatus later = new VehicleStatus(400, 100, 300, 50, null, "已驻车", 2000L, "14:11");
        assertEquals(RefreshState.UPDATED, evaluate(RefreshEvidence.OTHER, 11, changed));
        assertEquals(RefreshState.UPDATED, evaluate(RefreshEvidence.OTHER, 11, later));
        assertEquals(RefreshState.UNCHANGED, evaluate(RefreshEvidence.OTHER, 10, changed));
        assertEquals(RefreshState.UNCHANGED, PhoneCockpitCard.evaluateRefreshCompletion(
                baseline(), SCOPE, later, Map.of(), 11, "blocked", true, false, RefreshEvidence.SAME_TIME));
        assertFalse(ActionRouter.canAcceptRefreshResult(
                "cached", false, false, false, false, 1000, 1000, 1000, 9000));
    }

    @Test public void watchdogWaitsForWidgetAndStaleCallbackCannotFinishAnotherCycle() {
        assertTrue(PhoneCockpitCard.REFRESH_WATCHDOG_TIMEOUT_MS > GalaxyWidgets.MAX_REFRESH_WAIT_MS);
        var first = baseline();
        var retry = baseline();
        assertEquals(first, retry);
        assertTrue(PhoneCockpitCard.isCurrentRefresh(first, first));
        assertFalse(PhoneCockpitCard.isCurrentRefresh(null, first));
        assertFalse(PhoneCockpitCard.isCurrentRefresh(retry, first));
        assertEquals(RefreshState.IDLE, PhoneCockpitCard.evaluateRefreshCompletion(
                first, "DEEPAL#a#2", BEFORE, Map.of(), 11, "blocked", true, false, RefreshEvidence.OTHER));
    }
}
