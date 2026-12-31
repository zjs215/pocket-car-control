package com.otrong.carcontrol.appearance;

/** Describes which backgrounds need a tint for a control icon's visible pixels. */
public enum ControlIconContrast {
    ORIGINAL, TINT_ON_DAY, TINT_ON_NIGHT, TINT_ON_BOTH;

    private static final int MIN_VISIBLE_ALPHA = 24;
    private static final int DARK_LUMINANCE_MAX = 90;
    private static final int LIGHT_LUMINANCE_MIN = 170;
    private static final int VIVID_CHROMA_MIN = 68;
    private static final int MONOCHROME_CHROMA_MAX = 42;
    private static final int DAY_TINT_MIN_LUMINANCE = 125;
    private static final int NIGHT_TINT_MAX_LUMINANCE = 175;

    public static ControlIconContrast analyze(int[] pixels) {
        if (pixels == null || pixels.length == 0) return ORIGINAL;
        long alphaSum = 0;
        long luminanceSum = 0;
        long chromaSum = 0;
        long darkAlpha = 0;
        long lightAlpha = 0;
        long vividAlpha = 0;
        int visible = 0;
        for (int pixel : pixels) {
            int alpha = pixel >>> 24;
            if (alpha <= MIN_VISIBLE_ALPHA) continue;
            int red = (pixel >>> 16) & 0xff;
            int green = (pixel >>> 8) & 0xff;
            int blue = pixel & 0xff;
            int chroma = Math.max(red, Math.max(green, blue)) - Math.min(red, Math.min(green, blue));
            int luminance = (red * 30 + green * 59 + blue * 11) / 100;
            alphaSum += alpha;
            luminanceSum += (long) luminance * alpha;
            chromaSum += (long) chroma * alpha;
            if (luminance <= DARK_LUMINANCE_MAX) darkAlpha += alpha;
            else if (luminance >= LIGHT_LUMINANCE_MIN) lightAlpha += alpha;
            if (chroma >= VIVID_CHROMA_MIN) vividAlpha += alpha;
            visible++;
        }
        if (alphaSum == 0 || chromaSum / alphaSum > MONOCHROME_CHROMA_MAX
                || vividAlpha * 10 >= alphaSum) return ORIGINAL;
        // A filled badge can contain a thin contrasting glyph that a single tint would erase.
        if (darkAlpha * 8 >= alphaSum && lightAlpha * 8 >= alphaSum) return ORIGINAL;
        if (visible * 2 >= pixels.length
                && ((lightAlpha * 2 >= alphaSum && darkAlpha * 25 >= alphaSum)
                || (darkAlpha * 2 >= alphaSum && lightAlpha * 25 >= alphaSum))) return ORIGINAL;

        int luminance = (int) (luminanceSum / alphaSum);
        if (luminance <= DAY_TINT_MIN_LUMINANCE) return TINT_ON_NIGHT;
        if (luminance >= NIGHT_TINT_MAX_LUMINANCE) return TINT_ON_DAY;
        return TINT_ON_BOTH;
    }

    public Integer tint(boolean day, int dayInk, int nightInk) {
        if (this == TINT_ON_BOTH || this == (day ? TINT_ON_DAY : TINT_ON_NIGHT)) {
            return day ? dayInk : nightInk;
        }
        return null;
    }
}
