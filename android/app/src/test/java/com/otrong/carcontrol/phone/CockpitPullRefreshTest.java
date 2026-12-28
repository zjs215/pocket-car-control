package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class CockpitPullRefreshTest {

    @Test
    public void availabilityResolvesAllCockpitStatesDeterministically() {
        // Needs brand selection -> UNBOUND_WIDGET even if flags look active
        assertEquals(
                CockpitPullRefreshPolicy.Availability.UNBOUND_WIDGET,
                CockpitPullRefreshPolicy.resolveAvailability(true, false, true, true, true, false, false));

        // Unbound without demo -> UNBOUND_WIDGET
        assertEquals(
                CockpitPullRefreshPolicy.Availability.UNBOUND_WIDGET,
                CockpitPullRefreshPolicy.resolveAvailability(false, false, false, false, true, false, false));

        // Unbound with inline Virtual Demo Cockpit active -> READY_DEMO_COCKPIT
        assertEquals(
                CockpitPullRefreshPolicy.Availability.READY_DEMO_COCKPIT,
                CockpitPullRefreshPolicy.resolveAvailability(false, false, false, true, true, false, false));
        assertTrue(CockpitPullRefreshPolicy.canTriggerRefresh(
                CockpitPullRefreshPolicy.Availability.READY_DEMO_COCKPIT));

        // Already refreshing takes precedence when bound
        assertEquals(
                CockpitPullRefreshPolicy.Availability.ALREADY_REFRESHING,
                CockpitPullRefreshPolicy.resolveAvailability(false, false, true, false, true, true, true));

        // Control dispatch / confirmation in flight -> CONTROL_BUSY
        assertEquals(
                CockpitPullRefreshPolicy.Availability.CONTROL_BUSY,
                CockpitPullRefreshPolicy.resolveAvailability(false, false, true, false, true, false, true));

        // Read-only brand -> READ_ONLY_BRAND
        assertEquals(
                CockpitPullRefreshPolicy.Availability.READ_ONLY_BRAND,
                CockpitPullRefreshPolicy.resolveAvailability(false, true, true, false, false, false, false));

        // Auto-push widget without refresh button (e.g. Buick) -> AUTO_PUSH_ONLY
        assertEquals(
                CockpitPullRefreshPolicy.Availability.AUTO_PUSH_ONLY,
                CockpitPullRefreshPolicy.resolveAvailability(false, false, true, false, false, false, false));

        // Normal bound controllable/refreshable widget -> READY_LIVE_WIDGET
        assertEquals(
                CockpitPullRefreshPolicy.Availability.READY_LIVE_WIDGET,
                CockpitPullRefreshPolicy.resolveAvailability(false, false, true, false, true, false, false));
        assertTrue(CockpitPullRefreshPolicy.canTriggerRefresh(
                CockpitPullRefreshPolicy.Availability.READY_LIVE_WIDGET));
        assertFalse(CockpitPullRefreshPolicy.canTriggerRefresh(
                CockpitPullRefreshPolicy.Availability.AUTO_PUSH_ONLY));
        assertFalse(CockpitPullRefreshPolicy.canTriggerRefresh(
                CockpitPullRefreshPolicy.Availability.CONTROL_BUSY));
    }

    @Test
    public void pullGestureGateEnforcesGhostKeepAliveScrollTopAndVerticalDominance() {
        int slop = 16;

        // Clean downward pull from top of Cockpit tab triggers pull gesture
        assertTrue(CockpitPullRefreshPolicy.shouldStartPullGesture(
                false, 0, 0, false, 4f, 24f, slop));

        // Ghost keep-alive (when Seamless or Wearable tab is active) strictly rejects
        assertFalse(CockpitPullRefreshPolicy.shouldStartPullGesture(
                true, 0, 0, false, 0f, 48f, slop));

        // Gesture that started while scrolled down (initialScrollY > 0) must NOT misfire refresh when scrolling back to top
        assertFalse(CockpitPullRefreshPolicy.shouldStartPullGesture(
                false, 120, 0, false, 0f, 48f, slop));
        assertFalse(CockpitPullRefreshPolicy.shouldStartPullGesture(
                false, 0, 12, false, 0f, 48f, slop));

        // Nested vertically scrollable child not at top yields to child first
        assertFalse(CockpitPullRefreshPolicy.shouldStartPullGesture(
                false, 0, 0, true, 0f, 48f, slop));

        // Upward drag or below touchSlop never triggers pull
        assertFalse(CockpitPullRefreshPolicy.shouldStartPullGesture(
                false, 0, 0, false, 0f, -36f, slop));
        assertFalse(CockpitPullRefreshPolicy.shouldStartPullGesture(
                false, 0, 0, false, 0f, 16f, slop));

        // Diagonal or horizontal swipes yield cleanly to StageView / MiuixThreeTabDeck
        assertFalse(CockpitPullRefreshPolicy.shouldStartPullGesture(
                false, 0, 0, false, 24f, 25f, slop));
        assertTrue(CockpitPullRefreshPolicy.shouldStartPullGesture(
                false, 0, 0, false, 20f, 26f, slop));
    }

    @Test
    public void rubberBandDampingIsMonotonicBoundedAndInvertibleForMidAnimationGrab() {
        float maxPull = 336f;
        CockpitPullRefreshPolicy.Availability live = CockpitPullRefreshPolicy.Availability.READY_LIVE_WIDGET;
        CockpitPullRefreshPolicy.Availability passive = CockpitPullRefreshPolicy.Availability.AUTO_PUSH_ONLY;

        assertEquals(0f, CockpitPullRefreshPolicy.computeDampedPullOffsetPx(0f, maxPull, live), 0.001f);
        assertEquals(0f, CockpitPullRefreshPolicy.computeDampedPullOffsetPx(-30f, maxPull, live), 0.001f);

        float d60 = CockpitPullRefreshPolicy.computeDampedPullOffsetPx(60f, maxPull, live);
        float d180 = CockpitPullRefreshPolicy.computeDampedPullOffsetPx(180f, maxPull, live);
        float d500 = CockpitPullRefreshPolicy.computeDampedPullOffsetPx(500f, maxPull, live);
        float d2000 = CockpitPullRefreshPolicy.computeDampedPullOffsetPx(2000f, maxPull, live);
        assertTrue(d60 > 0f && d60 < d180 && d180 < d500 && d500 < d2000);
        assertTrue(d2000 < maxPull * 1.25f);

        // Passive hint states have tighter rubber-band travel than active refresh states
        float passive500 = CockpitPullRefreshPolicy.computeDampedPullOffsetPx(500f, maxPull, passive);
        assertTrue(passive500 > 0f && passive500 < d500);

        // Inverse round-trip preserves visual continuity within < 0.2px when grabbing mid-hover
        float targetHover = 132f;
        float eqRaw = CockpitPullRefreshPolicy.computeEquivalentRawDragDyPx(targetHover, maxPull, live);
        float roundTrip = CockpitPullRefreshPolicy.computeDampedPullOffsetPx(eqRaw, maxPull, live);
        assertEquals(targetHover, roundTrip, 0.2f);
    }

    @Test
    public void dragPhaseThresholdHapticTickAndReleaseActionsMatchHonestRefreshContract() {
        float trigger = 168f;
        CockpitPullRefreshPolicy.Availability live = CockpitPullRefreshPolicy.Availability.READY_LIVE_WIDGET;
        CockpitPullRefreshPolicy.Availability demo = CockpitPullRefreshPolicy.Availability.READY_DEMO_COCKPIT;
        CockpitPullRefreshPolicy.Availability spinning = CockpitPullRefreshPolicy.Availability.ALREADY_REFRESHING;
        CockpitPullRefreshPolicy.Availability autoPush = CockpitPullRefreshPolicy.Availability.AUTO_PUSH_ONLY;

        CockpitPullRefreshPolicy.Phase p0 = CockpitPullRefreshPolicy.resolveDragPhase(live, 0f, trigger);
        CockpitPullRefreshPolicy.Phase p1 = CockpitPullRefreshPolicy.resolveDragPhase(live, 96f, trigger);
        CockpitPullRefreshPolicy.Phase p2 = CockpitPullRefreshPolicy.resolveDragPhase(live, 172f, trigger);
        CockpitPullRefreshPolicy.Phase p3 = CockpitPullRefreshPolicy.resolveDragPhase(live, 210f, trigger);

        assertEquals(CockpitPullRefreshPolicy.Phase.IDLE, p0);
        assertEquals(CockpitPullRefreshPolicy.Phase.PULLING, p1);
        assertEquals(CockpitPullRefreshPolicy.Phase.ARMED, p2);
        assertEquals(CockpitPullRefreshPolicy.Phase.ARMED, p3);

        assertTrue(CockpitPullRefreshPolicy.didCrossArmThreshold(p1, p2));
        assertFalse(CockpitPullRefreshPolicy.didCrossArmThreshold(p2, p3));
        assertFalse(CockpitPullRefreshPolicy.didCrossArmThreshold(p2, p1));

        // Passive states never arm even past trigger distance
        assertEquals(
                CockpitPullRefreshPolicy.Phase.PULLING,
                CockpitPullRefreshPolicy.resolveDragPhase(autoPush, 220f, trigger));

        // Release outcomes
        assertEquals(
                CockpitPullRefreshPolicy.ReleaseAction.COLLAPSE_TO_ZERO,
                CockpitPullRefreshPolicy.resolveReleaseAction(live, 140f, trigger, false));
        assertEquals(
                CockpitPullRefreshPolicy.ReleaseAction.TRIGGER_LIVE_REFRESH,
                CockpitPullRefreshPolicy.resolveReleaseAction(live, 175f, trigger, false));
        assertEquals(
                CockpitPullRefreshPolicy.ReleaseAction.COLLAPSE_TO_ZERO,
                CockpitPullRefreshPolicy.resolveReleaseAction(live, 175f, trigger, true));
        assertEquals(
                CockpitPullRefreshPolicy.ReleaseAction.TRIGGER_DEMO_REFRESH,
                CockpitPullRefreshPolicy.resolveReleaseAction(demo, 180f, trigger, false));
        assertEquals(
                CockpitPullRefreshPolicy.ReleaseAction.HOLD_EXISTING_REFRESH,
                CockpitPullRefreshPolicy.resolveReleaseAction(spinning, 120f, trigger, false));
        assertEquals(
                CockpitPullRefreshPolicy.ReleaseAction.COLLAPSE_TO_ZERO,
                CockpitPullRefreshPolicy.resolveReleaseAction(autoPush, 220f, trigger, false));
    }

    @Test
    public void indicatorSpecsAndTerminalStateMappingSynchronizeWithFourStateCockpitCapsule() {
        CockpitPullRefreshPolicy.IndicatorSpec pulling = CockpitPullRefreshPolicy.formatIndicatorSpec(
                CockpitPullRefreshPolicy.Phase.PULLING,
                CockpitPullRefreshPolicy.Availability.READY_LIVE_WIDGET,
                0.5f,
                false);
        assertEquals("下拉刷新车况", pulling.label());
        assertEquals(CockpitPullRefreshPolicy.GlyphMode.ARROW_ROTATING, pulling.glyphMode());
        assertEquals(90f, pulling.arrowRotationDeg(), 0.01f);
        assertFalse(pulling.accentHighlight());

        CockpitPullRefreshPolicy.IndicatorSpec armed = CockpitPullRefreshPolicy.formatIndicatorSpec(
                CockpitPullRefreshPolicy.Phase.ARMED,
                CockpitPullRefreshPolicy.Availability.READY_LIVE_WIDGET,
                1.15f,
                false);
        assertEquals("松手刷新车况", armed.label());
        assertEquals(180f, armed.arrowRotationDeg(), 0.01f);
        assertTrue(armed.accentHighlight());

        CockpitPullRefreshPolicy.IndicatorSpec refreshing = CockpitPullRefreshPolicy.formatIndicatorSpec(
                CockpitPullRefreshPolicy.Phase.REFRESHING,
                CockpitPullRefreshPolicy.Availability.READY_LIVE_WIDGET,
                1.0f,
                false);
        assertEquals("正在刷新车况…", refreshing.label());
        assertEquals(CockpitPullRefreshPolicy.GlyphMode.SPINNING, refreshing.glyphMode());
        assertTrue(refreshing.accentHighlight());

        assertEquals(
                CockpitPullRefreshPolicy.Phase.SETTLING_UPDATED,
                CockpitPullRefreshPolicy.mapTerminalRefreshState(PhoneCockpitCard.RefreshState.UPDATED));
        assertEquals(
                CockpitPullRefreshPolicy.Phase.SETTLING_UNCHANGED,
                CockpitPullRefreshPolicy.mapTerminalRefreshState(PhoneCockpitCard.RefreshState.UNCHANGED));
        assertEquals(
                CockpitPullRefreshPolicy.Phase.COLLAPSING,
                CockpitPullRefreshPolicy.mapTerminalRefreshState(PhoneCockpitCard.RefreshState.IDLE));

        CockpitPullRefreshPolicy.IndicatorSpec updated = CockpitPullRefreshPolicy.formatIndicatorSpec(
                CockpitPullRefreshPolicy.Phase.SETTLING_UPDATED,
                CockpitPullRefreshPolicy.Availability.READY_LIVE_WIDGET,
                1.0f,
                false);
        assertEquals("车况已更新", updated.label());
        assertEquals(CockpitPullRefreshPolicy.GlyphMode.CHECKMARK, updated.glyphMode());
        assertTrue(updated.successHighlight());

        CockpitPullRefreshPolicy.IndicatorSpec demoUpdated = CockpitPullRefreshPolicy.formatIndicatorSpec(
                CockpitPullRefreshPolicy.Phase.SETTLING_UPDATED,
                CockpitPullRefreshPolicy.Availability.READY_DEMO_COCKPIT,
                1.0f,
                true);
        assertEquals("演示车况已更新", demoUpdated.label());

        CockpitPullRefreshPolicy.IndicatorSpec unchanged = CockpitPullRefreshPolicy.formatIndicatorSpec(
                CockpitPullRefreshPolicy.Phase.SETTLING_UNCHANGED,
                CockpitPullRefreshPolicy.Availability.READY_LIVE_WIDGET,
                1.0f,
                false);
        assertEquals("暂未收到新数据", unchanged.label());
        assertFalse(unchanged.successHighlight());

        assertEquals(
                "官方小组件自动同步车况",
                CockpitPullRefreshPolicy.formatIndicatorSpec(
                        CockpitPullRefreshPolicy.Phase.PULLING,
                        CockpitPullRefreshPolicy.Availability.AUTO_PUSH_ONLY,
                        0.8f,
                        false).label());
        assertEquals(
                "绑定小组件后可下拉刷新",
                CockpitPullRefreshPolicy.formatIndicatorSpec(
                        CockpitPullRefreshPolicy.Phase.PULLING,
                        CockpitPullRefreshPolicy.Availability.UNBOUND_WIDGET,
                        0.8f,
                        false).label());
    }

    @Test
    public void pullRefreshSuppressesDuplicateCardCapsuleFeedbackAndLoadingSlotFalseUpdated() {
        // 1. Single-focus dedup: pull-initiated refresh keeps inline card capsule in quiet IDLE timestamp mode
        assertEquals(
                PhoneCockpitCard.RefreshState.IDLE,
                CockpitPullRefreshPolicy.resolveInlineCapsuleDisplayState(
                        PhoneCockpitCard.RefreshState.REFRESHING, true));
        assertEquals(
                PhoneCockpitCard.RefreshState.IDLE,
                CockpitPullRefreshPolicy.resolveInlineCapsuleDisplayState(
                        PhoneCockpitCard.RefreshState.UPDATED, true));
        assertEquals(
                PhoneCockpitCard.RefreshState.IDLE,
                CockpitPullRefreshPolicy.resolveInlineCapsuleDisplayState(
                        PhoneCockpitCard.RefreshState.UNCHANGED, true));

        // Direct tap on inline card capsule preserves in-place transient feedback when pull pill is closed
        assertEquals(
                PhoneCockpitCard.RefreshState.REFRESHING,
                CockpitPullRefreshPolicy.resolveInlineCapsuleDisplayState(
                        PhoneCockpitCard.RefreshState.REFRESHING, false));
        assertEquals(
                PhoneCockpitCard.RefreshState.UPDATED,
                CockpitPullRefreshPolicy.resolveInlineCapsuleDisplayState(
                        PhoneCockpitCard.RefreshState.UPDATED, false));

        // Hide small refresh glyph on card during active pull flight; hide placeholder "刷新车况" text when no timestamp yet
        assertTrue(CockpitPullRefreshPolicy.shouldHideInlineGlyphDuringPull(
                PhoneCockpitCard.RefreshState.REFRESHING, true));
        assertFalse(CockpitPullRefreshPolicy.shouldHideInlineGlyphDuringPull(
                PhoneCockpitCard.RefreshState.UPDATED, true));
        assertFalse(CockpitPullRefreshPolicy.shouldHideInlineGlyphDuringPull(
                PhoneCockpitCard.RefreshState.REFRESHING, false));

        assertTrue(CockpitPullRefreshPolicy.shouldHidePlaceholderInlineCapsuleDuringPull(
                PhoneCockpitCard.RefreshState.REFRESHING, true, "刷新车况"));
        assertFalse(CockpitPullRefreshPolicy.shouldHidePlaceholderInlineCapsuleDuringPull(
                PhoneCockpitCard.RefreshState.REFRESHING, true, "14:53"));
        assertFalse(CockpitPullRefreshPolicy.shouldHidePlaceholderInlineCapsuleDuringPull(
                PhoneCockpitCard.RefreshState.IDLE, true, "刷新车况"));

        // Duplicate bottom Toast is suppressed when top pull capsule already shows "暂未收到新数据"
        assertTrue(CockpitPullRefreshPolicy.shouldSuppressUnchangedToast(
                PhoneCockpitCard.RefreshState.UNCHANGED, true, false));
        assertFalse(CockpitPullRefreshPolicy.shouldSuppressUnchangedToast(
                PhoneCockpitCard.RefreshState.UNCHANGED, false, false));
        assertFalse(CockpitPullRefreshPolicy.shouldSuppressUnchangedToast(
                PhoneCockpitCard.RefreshState.UNCHANGED, true, true));

        // 2. Regression for screenshot: control tiles entering "loading" ("同步中") without new telemetry
        // must NOT prematurely trigger UPDATED checkmark before settled data arrives
        VehicleStatus baseReading = new VehicleStatus(
                1304, 50, 1254, 59, 88, "已驻车", 1_766_904_780_000L, "12-28 14:53");
        Map<CarAction, BrandAdapter.Control> settledControls = new HashMap<CarAction, BrandAdapter.Control>();
        settledControls.put(CarAction.LOCK, new BrandAdapter.Control(null, "", "off", "车锁"));
        PhoneCockpitCard.RefreshBaseline baseline = PhoneCockpitCard.captureRefreshBaseline(
                "GALAXY#star8", baseReading, settledControls, 20L);

        Map<CarAction, BrandAdapter.Control> loadingControls = new HashMap<CarAction, BrandAdapter.Control>();
        loadingControls.put(CarAction.LOCK, new BrandAdapter.Control(null, "", "loading", "车锁"));
        assertTrue(PhoneCockpitCard.hasAnyLoadingControl(loadingControls));
        assertFalse(PhoneCockpitCard.hasAnyLoadingControl(settledControls));

        assertEquals(
                "Intermediate off->loading control transition must not prematurely report UPDATED",
                PhoneCockpitCard.RefreshState.UNCHANGED,
                PhoneCockpitCard.evaluateRefreshCompletion(
                        baseline, "GALAXY#star8", baseReading, loadingControls, 21L, "", false));

        // Once real telemetry changes (or settled state changes), UPDATED fires honestly
        VehicleStatus updatedReading = new VehicleStatus(
                1302, 48, 1254, 57, 88, "已驻车", 1_766_904_780_000L, "12-28 14:53");
        assertEquals(
                PhoneCockpitCard.RefreshState.UPDATED,
                PhoneCockpitCard.evaluateRefreshCompletion(
                        baseline, "GALAXY#star8", updatedReading, loadingControls, 22L, "", false));
    }

    @Test
    public void cockpitPullRefreshArchitectureAndRedlineGuards() throws Exception {
        String scrollSrc = readMainJavaSource("CockpitPullRefreshScrollView.java");
        // Redline 1: Cockpit scroll view must never transition to GONE or INVISIBLE in ghost keep-alive
        assertTrue(scrollSrc.contains("void setGhostKeepAlive(boolean ghost)"));
        assertTrue(scrollSrc.contains("MiuixUiPrimitives.BackdropBlurView.isCapturingBackdrop()"));
        assertFalse(scrollSrc.contains("setVisibility(View.GONE)"));
        assertFalse(scrollSrc.contains("setVisibility(View.INVISIBLE)"));
        assertTrue(scrollSrc.contains("MiuixThreeTabDeck.callWithVerticalAncestorGuard"));

        String cardSrc = readMainJavaSource("PhoneCockpitCard.java");
        assertTrue(cardSrc.contains("void setOnRefreshStateChangedListener(Consumer<RefreshState> listener)"));
        assertTrue(cardSrc.contains("onRefreshStateChanged.accept(this.refreshState)"));

        String mainSrc = readMainJavaSource("MainActivity.java");
        assertTrue(mainSrc.contains("private CockpitPullRefreshScrollView homeScroll;"));
        assertTrue(mainSrc.contains("this::resolveCockpitPullAvailability"));
        assertTrue(mainSrc.contains("cockpitCard.setOnRefreshStateChangedListener"));
        assertTrue(mainSrc.contains("homeScroll.resetPullStateImmediate()"));
        assertTrue(mainSrc.contains("setOnPullTakeoverExistingRefresh"));
        assertTrue(mainSrc.contains("CockpitPullRefreshPolicy.TriggerSource.PULL_GESTURE"));
        assertTrue(cardSrc.contains("hasAnyLoadingControl(lastRenderedControls)"));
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
        byte[] bytes = Files.readAllBytes(direct);
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
