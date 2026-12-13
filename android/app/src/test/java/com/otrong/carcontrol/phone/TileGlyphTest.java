package com.otrong.carcontrol.phone;

import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

public final class TileGlyphTest {
    @Test public void fitsOffsetGlyphWithoutStretchingOrCountingFaintFringe() {
        int[] pixels = new int[96 * 80];
        pixels[0] = 0x08000000;
        for (int y = 51; y < 61; y++) Arrays.fill(pixels, y * 96 + 8, y * 96 + 28, 0xff000000);
        assertEquals(new TileGlyph(8, 51, 28, 61, 2, 17), TileGlyph.fit(pixels, 96, 80, 64));
    }

    @Test public void rejectsEmptyAndSolidBackgrounds() {
        int[] pixels = new int[64 * 64];
        assertNull(TileGlyph.fit(pixels, 64, 64, 64));
        Arrays.fill(pixels, -1);
        assertNull(TileGlyph.fit(pixels, 64, 64, 64));
    }
}
