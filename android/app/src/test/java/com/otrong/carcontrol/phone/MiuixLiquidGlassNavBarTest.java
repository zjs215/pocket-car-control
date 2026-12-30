package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.handheld.Api33LiquidGlassShaderBridge;
import com.otrong.carcontrol.handheld.BottomNavGlass;
import com.otrong.carcontrol.handheld.BottomNavMotion;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class MiuixLiquidGlassNavBarTest {

    @Test
    public void touchMappingAlignsWithCellCentersInLtrAndRtlWithDampedEdgeOverscroll() {
        int barW = 1080;
        int pad = 15;
        int gap = 12;
        float cellW = MiuixNavigationBar.MOTION.computeCellWidthPx(barW, pad, gap);
        assertEquals(342f, cellW, 0.01f);

        float ltrCenter0 = pad + cellW * 0.5f;             // 186
        float ltrCenter1 = ltrCenter0 + cellW + gap;       // 540
        float ltrCenter2 = ltrCenter1 + cellW + gap;       // 894

        assertEquals(0f, MiuixNavigationBar.MOTION.mapTouchXToLensPosition(ltrCenter0, barW, pad, gap, false), 0.001f);
        assertEquals(1f, MiuixNavigationBar.MOTION.mapTouchXToLensPosition(ltrCenter1, barW, pad, gap, false), 0.001f);
        assertEquals(2f, MiuixNavigationBar.MOTION.mapTouchXToLensPosition(ltrCenter2, barW, pad, gap, false), 0.001f);

        // RTL mirrors tab 0 to the right and tab 2 to the left
        assertEquals(0f, MiuixNavigationBar.MOTION.mapTouchXToLensPosition(barW - ltrCenter0, barW, pad, gap, true), 0.001f);
        assertEquals(1f, MiuixNavigationBar.MOTION.mapTouchXToLensPosition(barW - ltrCenter1, barW, pad, gap, true), 0.001f);
        assertEquals(2f, MiuixNavigationBar.MOTION.mapTouchXToLensPosition(barW - ltrCenter2, barW, pad, gap, true), 0.001f);

        // Dragging past outer edges applies damped rubber-band overscroll capped at +-0.14
        float leftOverscroll = MiuixNavigationBar.MOTION.mapTouchXToLensPosition(-300f, barW, pad, gap, false);
        float rightOverscroll = MiuixNavigationBar.MOTION.mapTouchXToLensPosition(barW + 300f, barW, pad, gap, false);
        assertTrue(leftOverscroll < 0f && leftOverscroll >= -BottomNavMotion.MAX_SCRUB_OVERSCROLL - 0.001f);
        assertTrue(rightOverscroll > 2f && rightOverscroll <= 2f + BottomNavMotion.MAX_SCRUB_OVERSCROLL + 0.001f);

        assertEquals(HomeLayoutMode.Tab.COCKPIT.ordinal(),
                MiuixNavigationBar.MOTION.resolveTappedIndex(ltrCenter0, barW, pad, gap, false));
        assertEquals(HomeLayoutMode.Tab.SEAMLESS.ordinal(),
                MiuixNavigationBar.MOTION.resolveTappedIndex(ltrCenter1, barW, pad, gap, false));
        assertEquals(HomeLayoutMode.Tab.WEARABLE.ordinal(),
                MiuixNavigationBar.MOTION.resolveTappedIndex(ltrCenter2, barW, pad, gap, false));
        assertEquals(2, MiuixNavigationBar.MOTION.resolveTappedIndex(-1f, barW, pad, gap, true));
        assertEquals(0, MiuixNavigationBar.MOTION.resolveTappedIndex(barW + 1f, barW, pad, gap, true));
    }

    @Test
    public void stoppedCapsuleTapGlideAndDraggedLensPreserveFullStadiumCornerRatio() {
        int barW = 1080;
        int barH = 174;  // 58dp @ 3x
        int pad = 15;    // 5dp @ 3x
        int gap = 12;    // 4dp @ 3x
        int restH = 144; // 48dp @ 3x

        float[] rest = new float[5];
        MiuixNavigationBar.MOTION.computeLensBounds(rest, barW, barH, pad, gap, restH, 1f, 0f, 0f, false);
        assertEquals(15f, rest[1], 0.01f);
        assertEquals(159f, rest[3], 0.01f);
        assertEquals(342f, rest[2] - rest[0], 0.01f);
        // Stopped resting capsule uses full semi-circular stadium radius (height * 0.5 == 72px == 24dp)
        assertEquals((rest[3] - rest[1]) * 0.5f, rest[4], 0.01f);

        // Tap glide (lift == 0, stretch > 0) stays inside bar without waking clear droplet lens while stretching horizontally
        float tapStretch = BottomNavMotion.computeTapGlideStretch(0.5f, 1f);
        assertTrue(tapStretch > 0.06f && tapStretch < 0.14f);
        float[] tapGliding = new float[5];
        MiuixNavigationBar.MOTION.computeLensBounds(tapGliding, barW, barH, pad, gap, restH, 0.5f, 0f, tapStretch, false);
        assertTrue("Tap glide should horizontally stretch translucent blue capsule",
                (tapGliding[2] - tapGliding[0]) > (rest[2] - rest[0]) + 20f);
        assertTrue("Tap glide applies subtle volume-conserving height dip while staying inside bar",
                (tapGliding[3] - tapGliding[1]) < (rest[3] - rest[1]) && tapGliding[1] > 0f && tapGliding[3] < barH);
        assertEquals((tapGliding[3] - tapGliding[1]) * 0.5f, tapGliding[4], 0.01f);

        // Lifted state expands wider, protrudes past [0, barH], and preserves exact 0.5*height stadium corner ratio
        float[] lifted = new float[5];
        MiuixNavigationBar.MOTION.computeLensBounds(lifted, barW, barH, pad, gap, restH, 1f, 1f, 0f, false);
        assertTrue("Lifted lens top must protrude above bar top (0)", lifted[1] < 0f);
        assertTrue("Lifted lens bottom must protrude below bar bottom (barH)", lifted[3] > barH);
        assertTrue("Lifted lens width must expand over resting pill width", (lifted[2] - lifted[0]) > (rest[2] - rest[0]));
        assertEquals((lifted[3] - lifted[1]) * 0.5f, lifted[4], 0.01f);

        // Mid-settle interpolation (lift = 0.45) maintains exact 0.5*height full-stadium corner ratio with zero jump
        float[] mid = new float[5];
        MiuixNavigationBar.MOTION.computeLensBounds(mid, barW, barH, pad, gap, restH, 1f, 0.45f, 0f, false);
        assertEquals((mid[3] - mid[1]) * 0.5f, mid[4], 0.01f);

        // High-speed scrub stretches capsule horizontally and slightly compresses height (jelly volume conservation)
        float stretch = BottomNavMotion.computeVelocityStretchFactor(2800f, 342f);
        assertTrue(stretch > 0.08f && stretch <= BottomNavMotion.MAX_VELOCITY_STRETCH);
        float[] stretched = new float[5];
        MiuixNavigationBar.MOTION.computeLensBounds(stretched, barW, barH, pad, gap, restH, 1f, 1f, stretch, false);
        assertTrue((stretched[2] - stretched[0]) > (lifted[2] - lifted[0]) + 25f);
        assertTrue((stretched[3] - stretched[1]) < (lifted[3] - lifted[1]));
        assertEquals((stretched[3] - stretched[1]) * 0.5f, stretched[4], 0.01f);
    }

    @Test
    public void gestureClassifierHapticDetentsAndTapVsScrubModalitySeparationHold() {
        assertTrue("Hold-to-scrub delay must clear normal 100-150ms thumb taps",
                MiuixNavigationBar.PRESS_HOLD_SCRUB_DELAY_MS >= 180L);

        int slop = 24;
        assertFalse(BottomNavMotion.shouldEnterBarScrub(5f, 2f, slop));
        assertFalse("Sub-slop thumb roll during tap must not hijack tap into scrub",
                BottomNavMotion.shouldEnterBarScrub(16f, 6f, slop));
        assertFalse(BottomNavMotion.shouldEnterBarScrub(26f, 34f, slop));
        assertTrue(BottomNavMotion.shouldEnterBarScrub(25f, 8f, slop));
        assertTrue(BottomNavMotion.shouldEnterBarScrub(-28f, 10f, slop));

        // Regression for "first tap vibrates without switching":
        // 1) Press-hold released mid-holdGlideAnimator (lensPosition still 0.24 < 0.5) commits to tapped tab
        assertEquals(1, MiuixNavigationBar.MOTION.resolveReleaseSettleTabIndex(
                0, 1, 1, 0.24f, false, true, 3f, 342f, 0f));
        assertEquals(2, MiuixNavigationBar.MOTION.resolveReleaseSettleTabIndex(
                0, 2, 2, 0.31f, false, true, 2f, 342f, -1.8f));
        // 2) Sloppy tap on target tab with slight thumb-lift rollback stays on target tab instead of snapping back
        assertEquals(1, MiuixNavigationBar.MOTION.resolveReleaseSettleTabIndex(
                0, 1, 1, 0.68f, true, false, 34f, 342f, -3.1f));
        // 3) Deliberate short horizontal flick starting from the active tab still advances to next tab
        assertEquals(1, MiuixNavigationBar.MOTION.resolveReleaseSettleTabIndex(
                0, 0, 0, 0.32f, true, false, 96f, 342f, 3.2f));
        // 4) Full cross-tab scrub that sweeps wide and flicks back still honors velocity settle
        assertEquals(0, MiuixNavigationBar.MOTION.resolveReleaseSettleTabIndex(
                0, 1, 1, 0.70f, true, false, 260f, 342f, -3.2f));

        // Hysteresis prevents rapid chatter right at 0.50 midpoint
        assertEquals(0, MiuixNavigationBar.MOTION.resolveHapticDetentTab(0.51f, 0));
        assertEquals(1, MiuixNavigationBar.MOTION.resolveHapticDetentTab(0.60f, 0));
        assertEquals(1, MiuixNavigationBar.MOTION.resolveHapticDetentTab(0.48f, 1));
        assertEquals(0, MiuixNavigationBar.MOTION.resolveHapticDetentTab(0.40f, 1));
        assertEquals(2, MiuixNavigationBar.MOTION.resolveHapticDetentTab(1.62f, 1));

        // Hover release snaps to nearest tab; fast horizontal flick nudges across boundary
        assertEquals(1, MiuixNavigationBar.MOTION.resolveScrubSettleTabIndex(0.92f, 0f));
        assertEquals(2, MiuixNavigationBar.MOTION.resolveScrubSettleTabIndex(1.30f, 3.2f));
        assertEquals(0, MiuixNavigationBar.MOTION.resolveScrubSettleTabIndex(0.70f, -3.2f));

        // Echo guard suppresses synchronous tabDeck feedback during live scrubbing & settle forwarding
        assertTrue(BottomNavMotion.shouldIgnoreDeckPositionEcho(true, false, false, -1, 0.75f));
        assertTrue(BottomNavMotion.shouldIgnoreDeckPositionEcho(false, true, true, 2, 1.88f));
        assertTrue(BottomNavMotion.shouldIgnoreDeckPositionEcho(false, false, true, 2, 2.0f));
        assertFalse(BottomNavMotion.shouldIgnoreDeckPositionEcho(false, false, true, 2, 1.55f));
        assertFalse(BottomNavMotion.shouldIgnoreDeckPositionEcho(false, false, false, -1, 1.25f));

        // A page swipe stretches the resting pill without lifting it outside the bar.
        for (float position : new float[]{0f, 0.5f, 1f, 1.5f, 2f}) {
            float[] bounds = new float[5];
            MiuixNavigationBar.MOTION.computeLensBounds(bounds, 472, 116, 10, 8, 96, position, 0f,
                    BottomNavMotion.computeDeckMotionStretch(position), false);
            assertTrue(bounds[1] >= 10f && bounds[3] <= 106f);
        }

        assertEquals(0f, BottomNavMotion.computeDeckMotionStretch(0f), 0.0001f);
        assertEquals(0f, BottomNavMotion.computeDeckMotionStretch(1f), 0.0001f);
        assertEquals(0f, BottomNavMotion.computeDeckMotionStretch(2f), 0.0001f);
        assertTrue(BottomNavMotion.computeDeckMotionStretch(0.5f) > 0.06f);

        assertEquals(0f, BottomNavMotion.computeTapGlideStretch(0f, 1f), 0.0001f);
        assertEquals(0f, BottomNavMotion.computeTapGlideStretch(1f, 2f), 0.0001f);
        assertTrue(BottomNavMotion.computeTapGlideStretch(0.5f, 2f)
                > BottomNavMotion.computeTapGlideStretch(0.5f, 1f));
    }

    @Test
    public void lensCrossfadeAndIceBlueDropletTintEliminateSettleSnap() {
        // At resting / tap-glide lift == 0, overlay alpha is 0 and resting blue pill underlay is active
        assertEquals(0f, BottomNavMotion.computeLensOverlayAlpha(0f), 0.0001f);
        assertEquals(0f, BottomNavMotion.computeLensOverlayAlpha(0.004f), 0.0001f);
        assertTrue(BottomNavMotion.shouldDrawRestingUnderlay(0f));

        // Just above 0.004 threshold, overlay alpha eases in smoothly without a 100% opaque jump
        float nearZeroAlpha = BottomNavMotion.computeLensOverlayAlpha(0.01f);
        assertTrue("Crossfade alpha right above threshold must be tiny, not abrupt 1.0",
                nearZeroAlpha > 0f && nearZeroAlpha < 0.02f);
        assertTrue(BottomNavMotion.shouldDrawRestingUnderlay(0.15f));

        float midAlpha = BottomNavMotion.computeLensOverlayAlpha(0.15f);
        assertEquals(0.5f, midAlpha, 0.02f);

        // Above LENS_CROSSFADE_LIFT_SPAN (0.30), droplet overlay reaches 1.0 and underlay skips redundant draw
        assertEquals(1f, BottomNavMotion.computeLensOverlayAlpha(0.30f), 0.0001f);
        assertEquals(1f, BottomNavMotion.computeLensOverlayAlpha(1f), 0.0001f);
        assertFalse(BottomNavMotion.shouldDrawRestingUnderlay(0.30f));
        assertFalse(BottomNavMotion.shouldDrawRestingUnderlay(1f));

        // Lifted droplet veil retains a subtle cool ice-blue tint (B > G >= R) in both Day and Night palettes
        int dayDroplet = BottomNavGlass.resolveDropletClarityVeilColor(true, true);
        int dayR = (dayDroplet >>> 16) & 0xFF;
        int dayG = (dayDroplet >>> 8) & 0xFF;
        int dayB = dayDroplet & 0xFF;
        assertTrue("Day droplet veil should retain ice-blue hue instead of neutral white",
                dayB > dayG && dayG >= dayR && dayB > dayR + 20);

        int nightDroplet = BottomNavGlass.resolveDropletClarityVeilColor(false, true);
        int nightR = (nightDroplet >>> 16) & 0xFF;
        int nightG = (nightDroplet >>> 8) & 0xFF;
        int nightB = nightDroplet & 0xFF;
        assertTrue("Night droplet veil should retain sapphire-blue hue",
                nightB > nightG && nightG > nightR && nightB > nightR + 30);
    }

    @Test
    public void renderTierAgslShaderAndRealTimeDeckSyncContractsHold() throws Exception {
        assertEquals(BottomNavMotion.TIER_AGSL_REFRACTION,
                BottomNavMotion.resolveLensRenderTier(34, true, true, true));
        assertEquals(BottomNavMotion.TIER_AGSL_REFRACTION,
                BottomNavMotion.resolveLensRenderTier(33, true, true, true));
        assertEquals(BottomNavMotion.TIER_CLEAR_MAGNIFIED_DROPLET,
                BottomNavMotion.resolveLensRenderTier(33, true, true, false));
        assertEquals(BottomNavMotion.TIER_CLEAR_MAGNIFIED_DROPLET,
                BottomNavMotion.resolveLensRenderTier(31, true, true, false));
        assertEquals(BottomNavMotion.TIER_DUAL_CLIP_CAPSULE,
                BottomNavMotion.resolveLensRenderTier(30, true, true, false));
        assertEquals(BottomNavMotion.TIER_DUAL_CLIP_CAPSULE,
                BottomNavMotion.resolveLensRenderTier(35, false, true, true));
        assertEquals(BottomNavMotion.TIER_DUAL_CLIP_CAPSULE,
                BottomNavMotion.resolveLensRenderTier(35, true, false, true));

        String agsl = Api33LiquidGlassShaderBridge.LIQUID_GLASS_AGSL_SHADER;
        assertTrue(agsl.contains("uniform shader content;"));
        assertTrue(agsl.contains("uniform float2 uLensCenter;"));
        assertTrue(agsl.contains("uniform float2 uLensHalfSize;"));
        assertTrue(agsl.contains("half4 main(float2 fragCoord)"));
        assertTrue(agsl.contains("content.eval(uvR)"));
        assertTrue(agsl.contains("content.eval(uvG)"));
        assertTrue(agsl.contains("content.eval(uvB)"));

        assertEquals(BottomNavGlass.resolveRestingPillFill(true),
                BottomNavGlass.resolveActiveLensVeilColor(true, true, 0f));
        assertEquals(BottomNavGlass.resolveDropletClarityVeilColor(true, true),
                BottomNavGlass.resolveActiveLensVeilColor(true, true, 1f));

        Path mainPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/MainActivity.java",
                "src/main/java/com/otrong/carcontrol/phone/MainActivity.java");
        Path navPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/MiuixNavigationBar.java",
                "src/main/java/com/otrong/carcontrol/phone/MiuixNavigationBar.java");
        String mainSrc = new String(Files.readAllBytes(mainPath), StandardCharsets.UTF_8);
        Path interaction = resolveProjectFile(
                "android/shared/src/handheld/java/com/otrong/carcontrol/handheld/SlidingTabBar.java",
                "../shared/src/handheld/java/com/otrong/carcontrol/handheld/SlidingTabBar.java");
        String navSrc = new String(Files.readAllBytes(navPath), StandardCharsets.UTF_8)
                + new String(Files.readAllBytes(interaction), StandardCharsets.UTF_8);

        assertTrue(mainSrc.contains("tabDeck.syncFromNavigationBarScrub(lensPosition)"));
        assertTrue(mainSrc.contains("this::onNavBarScrubPositionChanged"));
        assertFalse("Resting pill must not switch to squircle path", navSrc.contains("buildSquirclePath"));
        assertFalse("Tap must not trigger droplet lift pulse", navSrc.contains("triggerTapPulse"));
        int holdFlagIdx = navSrc.indexOf("boolean holdGlideWasRunning = holdGlideAnimator != null && holdGlideAnimator.isRunning();");
        int holdCancelIdx = navSrc.indexOf("holdGlideAnimator.cancel();", holdFlagIdx);
        assertTrue("ACTION_UP must snapshot holdGlideWasRunning before canceling holdGlideAnimator",
                holdFlagIdx >= 0 && holdCancelIdx > holdFlagIdx);
    }

    private static Path resolveProjectFile(String fromRepoRoot, String fromModuleDir) {
        Path p1 = Paths.get(fromModuleDir);
        if (Files.isRegularFile(p1)) return p1;
        Path p2 = Paths.get("app", fromModuleDir);
        if (Files.isRegularFile(p2)) return p2;
        return Paths.get("..", fromRepoRoot);
    }
}
