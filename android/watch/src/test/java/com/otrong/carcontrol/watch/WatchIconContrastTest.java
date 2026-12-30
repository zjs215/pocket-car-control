package com.otrong.carcontrol.watch;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class WatchIconContrastTest {

    @Test
    public void tintsCachedGrayAndThemeMismatchedMonochromeIconsOnWatch() {
        // Cached Ninebot gray icon (#828996) adapts on both dark and day watch tiles
        int[] grayPixels = new int[64];
        Arrays.fill(grayPixels, 0, 24, (255 << 24) | 0x828996);
        WatchIconContrast.Profile gray = WatchIconContrast.analyzePixels(grayPixels);
        assertTrue(gray.isMonochromeAdaptable());
        assertEquals(
                Integer.valueOf(WatchIconContrast.NIGHT_INK_ARGB),
                gray.targetInkArgb(false, WatchIconContrast.DEFAULT_DAY_INK_ARGB));
        assertEquals(
                Integer.valueOf(0xFF152C3C),
                gray.targetInkArgb(true, 0xFF152C3C));

        // Already night-adapted off-white icon (#EEF7F5) needs no filter on night tiles,
        // and adapts immediately to dark ink if watch switches locally to Day theme
        int[] nightAdaptedPixels = new int[64];
        Arrays.fill(nightAdaptedPixels, 0, 24, (255 << 24) | 0xEEF7F5);
        WatchIconContrast.Profile nightAdapted = WatchIconContrast.analyzePixels(nightAdaptedPixels);
        assertNull(nightAdapted.targetInkArgb(false, 0xFF152C3C));
        assertEquals(Integer.valueOf(0xFF152C3C), nightAdapted.targetInkArgb(true, 0xFF152C3C));

        // Already day-adapted dark navy icon (#152C3C) needs no filter on day tiles,
        // and adapts immediately to off-white ink if watch switches locally to Classic/Night theme
        int[] dayAdaptedPixels = new int[64];
        Arrays.fill(dayAdaptedPixels, 0, 24, (255 << 24) | 0x152C3C);
        WatchIconContrast.Profile dayAdapted = WatchIconContrast.analyzePixels(dayAdaptedPixels);
        assertNull(dayAdapted.targetInkArgb(true, 0xFF152C3C));
        assertEquals(
                Integer.valueOf(WatchIconContrast.NIGHT_INK_ARGB),
                dayAdapted.targetInkArgb(false, 0xFF152C3C));
    }

    @Test
    public void skipsTintForVividSemanticColorsAndThinGlyphFilledBadges() {
        int[] vividGreen = new int[64];
        Arrays.fill(vividGreen, 0, 20, (255 << 24) | 0x18C93E);
        WatchIconContrast.Profile vivid = WatchIconContrast.analyzePixels(vividGreen);
        assertFalse(vivid.isMonochromeAdaptable());
        assertNull(vivid.targetInkArgb(false, 0xFF152C3C));
        assertNull(vivid.targetInkArgb(true, 0xFF152C3C));

        int[] twoTone = new int[100];
        Arrays.fill(twoTone, 0, 80, (200 << 24) | 0xFFFFFF);
        Arrays.fill(twoTone, 80, 100, (255 << 24) | 0x111111);
        WatchIconContrast.Profile badge = WatchIconContrast.analyzePixels(twoTone);
        assertFalse(badge.isMonochromeAdaptable());
        assertNull(badge.targetInkArgb(false, 0xFF152C3C));
        assertNull(badge.targetInkArgb(true, 0xFF152C3C));

        // Deepal 1.10.7 thin dark glyph (5.2%) inside filled white circular badge (~76.5% canvas)
        int[] deepalBadge = new int[2304];
        Arrays.fill(deepalBadge, 0, 1672, (255 << 24) | 0xFFFFFF);
        Arrays.fill(deepalBadge, 1672, 1764, (255 << 24) | 0x1F1F1F);
        WatchIconContrast.Profile deepalProfile = WatchIconContrast.analyzePixels(deepalBadge);
        assertFalse(deepalProfile.isMonochromeAdaptable());
        assertNull(deepalProfile.targetInkArgb(false, 0xFF152C3C));
        assertNull(deepalProfile.targetInkArgb(true, 0xFF152C3C));
    }
}
