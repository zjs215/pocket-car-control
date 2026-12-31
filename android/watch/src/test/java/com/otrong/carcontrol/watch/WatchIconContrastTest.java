package com.otrong.carcontrol.watch;

import com.otrong.carcontrol.appearance.ControlIconContrast;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public final class WatchIconContrastTest {

    @Test
    public void honorsCustomDayInkAndFallsBackWhenUnset() {
        ControlIconContrast white = ControlIconContrast.analyze(new int[]{0xffffffff});
        assertEquals(Integer.valueOf(0xff123456), WatchIconContrast.targetInkArgb(white, true, 0x60123456));
        assertEquals(Integer.valueOf(0xff152c3c), WatchIconContrast.targetInkArgb(white, true, 0));
    }

    @Test
    public void tintsCachedGrayAndThemeMismatchedMonochromeIconsOnWatch() {
        // Cached Ninebot gray icon (#828996) adapts on both dark and day watch tiles
        int[] grayPixels = new int[64];
        Arrays.fill(grayPixels, 0, 24, (255 << 24) | 0x828996);
        ControlIconContrast gray = ControlIconContrast.analyze(grayPixels);
        assertEquals(
                Integer.valueOf(WatchIconContrast.NIGHT_INK_ARGB),
                WatchIconContrast.targetInkArgb(gray, false, WatchIconContrast.DEFAULT_DAY_INK_ARGB));
        assertEquals(
                Integer.valueOf(0xFF152C3C),
                WatchIconContrast.targetInkArgb(gray, true, 0xFF152C3C));

        // Already night-adapted off-white icon (#EEF7F5) needs no filter on night tiles,
        // and adapts immediately to dark ink if watch switches locally to Day theme
        int[] nightAdaptedPixels = new int[64];
        Arrays.fill(nightAdaptedPixels, 0, 24, (255 << 24) | 0xEEF7F5);
        ControlIconContrast nightAdapted = ControlIconContrast.analyze(nightAdaptedPixels);
        assertNull(WatchIconContrast.targetInkArgb(nightAdapted, false, 0xFF152C3C));
        assertEquals(Integer.valueOf(0xFF152C3C), WatchIconContrast.targetInkArgb(nightAdapted, true, 0xFF152C3C));

        // Already day-adapted dark navy icon (#152C3C) needs no filter on day tiles,
        // and adapts immediately to off-white ink if watch switches locally to Classic/Night theme
        int[] dayAdaptedPixels = new int[64];
        Arrays.fill(dayAdaptedPixels, 0, 24, (255 << 24) | 0x152C3C);
        ControlIconContrast dayAdapted = ControlIconContrast.analyze(dayAdaptedPixels);
        assertNull(WatchIconContrast.targetInkArgb(dayAdapted, true, 0xFF152C3C));
        assertEquals(
                Integer.valueOf(WatchIconContrast.NIGHT_INK_ARGB),
                WatchIconContrast.targetInkArgb(dayAdapted, false, 0xFF152C3C));
    }

    @Test
    public void skipsTintForVividSemanticColorsAndThinGlyphFilledBadges() {
        int[] vividGreen = new int[64];
        Arrays.fill(vividGreen, 0, 20, (255 << 24) | 0x18C93E);
        ControlIconContrast vivid = ControlIconContrast.analyze(vividGreen);
        assertNull(WatchIconContrast.targetInkArgb(vivid, false, 0xFF152C3C));
        assertNull(WatchIconContrast.targetInkArgb(vivid, true, 0xFF152C3C));

        int[] twoTone = new int[100];
        Arrays.fill(twoTone, 0, 80, (200 << 24) | 0xFFFFFF);
        Arrays.fill(twoTone, 80, 100, (255 << 24) | 0x111111);
        ControlIconContrast badge = ControlIconContrast.analyze(twoTone);
        assertNull(WatchIconContrast.targetInkArgb(badge, false, 0xFF152C3C));
        assertNull(WatchIconContrast.targetInkArgb(badge, true, 0xFF152C3C));

        // Deepal 1.10.7 thin dark glyph (5.2%) inside filled white circular badge (~76.5% canvas)
        int[] deepalBadge = new int[2304];
        Arrays.fill(deepalBadge, 0, 1672, (255 << 24) | 0xFFFFFF);
        Arrays.fill(deepalBadge, 1672, 1764, (255 << 24) | 0x1F1F1F);
        ControlIconContrast deepalProfile = ControlIconContrast.analyze(deepalBadge);
        assertNull(WatchIconContrast.targetInkArgb(deepalProfile, false, 0xFF152C3C));
        assertNull(WatchIconContrast.targetInkArgb(deepalProfile, true, 0xFF152C3C));
    }
}
