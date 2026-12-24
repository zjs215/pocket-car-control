package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.appearance.ThemeStyles;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class MiuixGlassBorderlessPolishTest {

    @Test
    public void cardsAndFloatingBarsUseRefractiveWhiteHighlightsWhenGlassOnAndZeroBorderWhenFlat() {
        assertEquals(0, MiuixUiPrimitives.LIGHT_STROKE);
        assertEquals(0, MiuixUiPrimitives.DARK_STROKE);
        assertEquals(0, MiuixUiPrimitives.glassChromeStroke(ThemeStyles.DAY, false));
        assertEquals(0, MiuixUiPrimitives.glassChromeStroke(ThemeStyles.NIGHT, false));

        // Day frosted glass uses pure white specular rim (0xFFFFFF RGB) instead of dark grey wireframe
        assertEquals(0x00FFFFFF, MiuixUiPrimitives.LIGHT_GLASS_STROKE & 0x00FFFFFF);
        int dayBarStroke = MiuixUiPrimitives.glassChromeStroke(ThemeStyles.DAY, true);
        assertEquals(0x00FFFFFF, dayBarStroke & 0x00FFFFFF);
        assertTrue(((dayBarStroke >>> 24) & 0xFF) >= 0x60);

        // Night frosted glass uses delicate low-alpha silver glint (<= 0x22) instead of heavy white border
        int nightBarStroke = MiuixUiPrimitives.glassChromeStroke(ThemeStyles.NIGHT, true);
        assertEquals(0x00FFFFFF, nightBarStroke & 0x00FFFFFF);
        assertTrue(((nightBarStroke >>> 24) & 0xFF) <= 0x22);
        assertTrue(((MiuixUiPrimitives.NIGHT_GLASS_STROKE >>> 24) & 0xFF) <= 0x1A);

        // Non-photo header capsules are strictly borderless; Day photo capsule fades border to 0 on collapse
        assertEquals(0, MiuixUiPrimitives.headerCapsuleStrokeColor(ThemeStyles.DAY, false, true, 0f));
        assertEquals(0, MiuixUiPrimitives.headerCapsuleStrokeColor(ThemeStyles.NIGHT, false, true, 0f));
        assertEquals(0, MiuixUiPrimitives.headerCapsuleStrokeColor(ThemeStyles.DAY, true, true, 1f) >>> 24);
    }

    @Test
    public void liveBlurFloatingChromeUsesHighTranslucencyTintWhilePreservingOpaqueFallbackAndDivider() {
        int dayLive = MiuixUiPrimitives.glassChromeFill(ThemeStyles.DAY, true, true);
        int nightLive = MiuixUiPrimitives.glassChromeFill(ThemeStyles.NIGHT, true, true);
        int dayFallback = MiuixUiPrimitives.glassChromeFill(ThemeStyles.DAY, true, false);
        int nightFallback = MiuixUiPrimitives.glassChromeFill(ThemeStyles.NIGHT, true, false);

        int dayLiveAlpha = (dayLive >>> 24) & 0xFF;
        int nightLiveAlpha = (nightLive >>> 24) & 0xFF;
        // ~38%-42% translucent window (alpha 90..112) lets blurred colors refract vividly through bottom bar
        assertTrue(dayLiveAlpha >= 90 && dayLiveAlpha <= 112);
        assertTrue(nightLiveAlpha >= 90 && nightLiveAlpha <= 112);
        assertTrue(((dayFallback >>> 24) & 0xFF) >= 205);
        assertTrue(((nightFallback >>> 24) & 0xFF) >= 205);

        // Pinned header scroll divider remains subtly visible in both Day and Night modes
        assertTrue(((MiuixUiPrimitives.headerHairlineDividerColor(ThemeStyles.DAY) >>> 24) & 0xFF) > 0);
        assertTrue(((MiuixUiPrimitives.headerHairlineDividerColor(ThemeStyles.NIGHT) >>> 24) & 0xFF) > 0);
    }

    @Test
    public void runtimeLogNestedScrollerYieldsHorizontalSwipesToTabDeckWhileKeepingVerticalLogScroll() {
        int slop = 8;

        // Sub-slop micro-jitter stays undecided
        assertEquals(RuntimeLogSectionController.LOG_TOUCH_UNDECIDED,
                RuntimeLogSectionController.resolveNestedLogTouchDecision(4f, 5f, slop, true, true));

        // Horizontal left/right swipes inside Runtime Logs (even slightly curved thumb arcs) yield to 3-tab deck
        assertEquals(RuntimeLogSectionController.LOG_TOUCH_HORIZONTAL_SWIPE,
                RuntimeLogSectionController.resolveNestedLogTouchDecision(28f, 9f, slop, true, true));
        assertEquals(RuntimeLogSectionController.LOG_TOUCH_HORIZONTAL_SWIPE,
                RuntimeLogSectionController.resolveNestedLogTouchDecision(-11f, 10f, slop, true, true));

        // In-bounds vertical scroll stays inside the 220dp log box (dy < 0 scrolls down, dy > 0 scrolls up)
        assertEquals(RuntimeLogSectionController.LOG_TOUCH_VERTICAL_INNER,
                RuntimeLogSectionController.resolveNestedLogTouchDecision(3f, -24f, slop, false, true));
        assertEquals(RuntimeLogSectionController.LOG_TOUCH_VERTICAL_INNER,
                RuntimeLogSectionController.resolveNestedLogTouchDecision(-4f, 24f, slop, true, false));

        // Pulling past top/bottom log boundary hands off smoothly to the outer tab ScrollView
        assertEquals(RuntimeLogSectionController.LOG_TOUCH_VERTICAL_BOUNDARY_HANDOFF,
                RuntimeLogSectionController.resolveNestedLogTouchDecision(2f, 24f, slop, false, true));
        assertEquals(RuntimeLogSectionController.LOG_TOUCH_VERTICAL_BOUNDARY_HANDOFF,
                RuntimeLogSectionController.resolveNestedLogTouchDecision(2f, -24f, slop, true, false));

        // MiuixThreeTabDeck ignores vertical-child disallow requests while honoring horizontal widget disallow
        assertTrue(MiuixThreeTabDeck.shouldIgnoreChildDisallowIntercept(true, true));
        assertFalse(MiuixThreeTabDeck.shouldIgnoreChildDisallowIntercept(true, false));
        assertFalse(MiuixThreeTabDeck.shouldIgnoreChildDisallowIntercept(false, true));
    }
}
