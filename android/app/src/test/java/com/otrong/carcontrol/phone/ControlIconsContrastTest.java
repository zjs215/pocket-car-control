package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public final class ControlIconsContrastTest {

    @Test
    public void defaultsNullPreStatusWearThemeDayToDarkClassicSurface() {
        assertEquals(Boolean.FALSE, ControlIcons.effectiveWearThemeDay(null));
        assertEquals(Boolean.FALSE, ControlIcons.effectiveWearThemeDay(Boolean.FALSE));
        assertEquals(Boolean.TRUE, ControlIcons.effectiveWearThemeDay(Boolean.TRUE));
        assertNull(ControlIcons.targetInkRgb(new int[]{(255 << 24) | 0x808080}, null));
    }

    @Test
    public void keepsDayAndNightLuminanceCutoffsExclusive() {
        assertNull(ControlIcons.targetInkRgb(new int[]{0xff7d7d7d}, true)); // 125
        assertEquals(Integer.valueOf(0x152c3c), ControlIcons.targetInkRgb(new int[]{0xff7e7e7e}, true));
        assertEquals(Integer.valueOf(0xeef7f5), ControlIcons.targetInkRgb(new int[]{0xffaeaeae}, false));
        assertNull(ControlIcons.targetInkRgb(new int[]{0xffafafaf}, false)); // 175
    }

    @Test
    public void adaptsNinebotMidGrayAndCoolSlateMonochromeIconsAcrossDarkAndLightThemes() {
        // Ninebot day-mode mid-gray line icon (#848B98, lum ~138, previously trapped in 115..165 dead zone)
        int[] midGrayIcon = new int[100];
        Arrays.fill(midGrayIcon, 0, 32, (255 << 24) | 0x848B98);
        assertEquals(
                Integer.valueOf(ControlIcons.NIGHT_INK_RGB),
                ControlIcons.targetInkRgb(midGrayIcon, Boolean.FALSE));
        assertEquals(
                Integer.valueOf(ControlIcons.DAY_INK_RGB),
                ControlIcons.targetInkRgb(midGrayIcon, Boolean.TRUE));

        // Ninebot cool slate-navy monochrome glyph (#34415A, lum ~65, chroma 38 > legacy 24 cap)
        int[] coolSlateDarkIcon = new int[100];
        Arrays.fill(coolSlateDarkIcon, 0, 28, (255 << 24) | 0x34415A);
        // Subtle 7% light anti-aliased edge halo on a 30%-coverage transparent line icon must still adapt
        Arrays.fill(coolSlateDarkIcon, 28, 30, (255 << 24) | 0xC8D0DC);
        assertEquals(
                Integer.valueOf(ControlIcons.NIGHT_INK_RGB),
                ControlIcons.targetInkRgb(coolSlateDarkIcon, Boolean.FALSE));
        assertNull(ControlIcons.targetInkRgb(coolSlateDarkIcon, Boolean.TRUE));

        // Silver-gray line icon (#A4ABB6, lum ~168): adapts to dark ink on day tiles and light ink on night tiles
        int[] silverGrayIcon = new int[100];
        Arrays.fill(silverGrayIcon, 0, 30, (255 << 24) | 0xA4ABB6);
        assertEquals(
                Integer.valueOf(ControlIcons.NIGHT_INK_RGB),
                ControlIcons.targetInkRgb(silverGrayIcon, Boolean.FALSE));
        assertEquals(
                Integer.valueOf(ControlIcons.DAY_INK_RGB),
                ControlIcons.targetInkRgb(silverGrayIcon, Boolean.TRUE));
    }

    @Test
    public void preservesVividSemanticColorsStatusDotsAndDeepalThinGlyphFilledBadges() {
        // Ninebot active green lock/power icon (#18C93E) stays untouched
        int[] vividGreen = new int[100];
        Arrays.fill(vividGreen, 0, 30, (255 << 24) | 0x18C93E);
        assertNull(ControlIcons.targetInkRgb(vividGreen, Boolean.FALSE));
        assertNull(ControlIcons.targetInkRgb(vividGreen, Boolean.TRUE));

        // Gray bell icon with 15% vivid red status indicator dot stays untouched
        int[] grayWithRedDot = new int[100];
        Arrays.fill(grayWithRedDot, 0, 25, (255 << 24) | 0x7A818E);
        Arrays.fill(grayWithRedDot, 25, 30, (255 << 24) | 0xE53935);
        assertNull(ControlIcons.targetInkRgb(grayWithRedDot, Boolean.FALSE));
        assertNull(ControlIcons.targetInkRgb(grayWithRedDot, Boolean.TRUE));

        // Genuine two-tone badge (~80% light disc + ~20% dark glyph) stays untouched
        int[] twoToneBadge = new int[100];
        Arrays.fill(twoToneBadge, 0, 80, (200 << 24) | 0xF5F7FA);
        Arrays.fill(twoToneBadge, 80, 100, (255 << 24) | 0x1A1E24);
        assertNull(ControlIcons.targetInkRgb(twoToneBadge, Boolean.FALSE));
        assertNull(ControlIcons.targetInkRgb(twoToneBadge, Boolean.TRUE));

        // Deepal 1.10.7 control icons (FB-261229-5YTV / YMJV: 48x48=2304px, 1764..1844px white disc ~76.5%
        // with a thin 5.19%..7.92% dark #1F1F1F glyph inside) must NEVER be flattened to a blank solid circle!
        int[] deepalThinDarkOnWhiteBadge = new int[2304];
        Arrays.fill(deepalThinDarkOnWhiteBadge, 0, 1672, (255 << 24) | 0xFFFFFF);
        Arrays.fill(deepalThinDarkOnWhiteBadge, 1672, 1764, (255 << 24) | 0x1F1F1F);
        assertNull(ControlIcons.targetInkRgb(deepalThinDarkOnWhiteBadge, Boolean.FALSE));
        assertNull(ControlIcons.targetInkRgb(deepalThinDarkOnWhiteBadge, Boolean.TRUE));

        // Symmetric filled dark badge (~76% canvas) with thin 5.2% white inner glyph also stays untouched
        int[] thinWhiteOnDarkBadge = new int[2304];
        Arrays.fill(thinWhiteOnDarkBadge, 0, 1672, (255 << 24) | 0x1E2228);
        Arrays.fill(thinWhiteOnDarkBadge, 1672, 1764, (255 << 24) | 0xF5F7FA);
        assertNull(ControlIcons.targetInkRgb(thinWhiteOnDarkBadge, Boolean.FALSE));
        assertNull(ControlIcons.targetInkRgb(thinWhiteOnDarkBadge, Boolean.TRUE));
    }
}
