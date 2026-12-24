package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.appearance.ThemeStyles;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class MiuixGlassFullscreenPagesTest {

    @Test
    public void brandCenterCardsAndControlsRespectGlobalFrostedGlassToggle() {
        int dayGlassCard = BrandCenterUi.resolveBrandCardFill(ThemeStyles.DAY, false, true);
        int nightGlassCard = BrandCenterUi.resolveBrandCardFill(ThemeStyles.NIGHT, false, true);
        int daySolidCard = BrandCenterUi.resolveBrandCardFill(ThemeStyles.DAY, false, false);
        int nightSolidCard = BrandCenterUi.resolveBrandCardFill(ThemeStyles.NIGHT, false, false);

        assertTrue(((dayGlassCard >>> 24) & 0xFF) <= 210);
        assertTrue(((nightGlassCard >>> 24) & 0xFF) <= 185);
        assertEquals(255, (daySolidCard >>> 24) & 0xFF);
        assertEquals(255, (nightSolidCard >>> 24) & 0xFF);

        // Highlighted active brand card uses primary translucent tile tint + accent border
        int highlightGlassFill = BrandCenterUi.resolveBrandCardFill(ThemeStyles.NIGHT, true, true);
        int highlightStroke = BrandCenterUi.resolveBrandCardStroke(ThemeStyles.NIGHT, true, true);
        assertTrue(((highlightGlassFill >>> 24) & 0xFF) < 255);
        assertEquals(MiuixUiPrimitives.HYPER_BLUE_NIGHT_GLASS, highlightStroke);

        // Non-highlighted cards use subtle white specular rim when glass is enabled and 0 border when off
        assertEquals(MiuixUiPrimitives.LIGHT_GLASS_STROKE,
                BrandCenterUi.resolveBrandCardStroke(ThemeStyles.DAY, false, true));
        assertEquals(MiuixUiPrimitives.NIGHT_GLASS_STROKE,
                BrandCenterUi.resolveBrandCardStroke(ThemeStyles.NIGHT, false, true));
        assertEquals(0, BrandCenterUi.resolveBrandCardStroke(ThemeStyles.DAY, false, false));
        assertEquals(0, BrandCenterUi.resolveBrandCardStroke(ThemeStyles.NIGHT, false, false));

        // Category / filter / action capsules switch between translucent glass and solid tiles cleanly
        int glassControl = BrandCenterUi.resolveBrandControlFill(ThemeStyles.NIGHT, false, true);
        int solidControl = BrandCenterUi.resolveBrandControlFill(ThemeStyles.NIGHT, false, false);
        assertTrue(((glassControl >>> 24) & 0xFF) < 215);
        assertEquals(255, (solidControl >>> 24) & 0xFF);
    }

    @Test
    public void pinnedHeaderTopPaddingUsesMeasuredHeightAndFallsBackGracefullyBeforeFirstLayout() {
        assertEquals(224, BrandCenterUi.resolvePinnedBodyTopPaddingPx(208, 180, 16));
        assertEquals(196, BrandCenterUi.resolvePinnedBodyTopPaddingPx(0, 180, 16));
        assertEquals(16, BrandCenterUi.resolvePinnedBodyTopPaddingPx(0, -10, 16));
    }
}
