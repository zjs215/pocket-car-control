package com.otrong.carcontrol.phone;

/** Source bounds (exclusive right/bottom) and symmetric destination insets. */
record TileGlyph(int left, int top, int right, int bottom, float dx, float dy) {
    static TileGlyph fit(int[] pixels, int width, int height, int side) {
        int left = width, top = height, right = 0, bottom = 0, visible = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if ((pixels[y * width + x] >>> 24) < 32) continue;
                visible++;
                left = Math.min(left, x);
                top = Math.min(top, y);
                right = Math.max(right, x + 1);
                bottom = Math.max(bottom, y + 1);
            }
        }
        // Check the original background before cropping so tightly filled shapes stay valid.
        if (visible < 4 || visible > width * height * 0.85f) return null;
        int w = right - left, h = bottom - top;
        float scale = (side - 4f) / Math.max(w, h);
        return new TileGlyph(left, top, right, bottom, (side - w * scale) / 2f, (side - h * scale) / 2f);
    }
}
