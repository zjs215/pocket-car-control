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
        // Subtle 7% light anti-aliased edge halo must NOT falsely trigger the two-tone badge skip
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
    public void preservesVividSemanticColorsStatusDotsAndGenuineTwoToneBadges() {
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
    }
}
