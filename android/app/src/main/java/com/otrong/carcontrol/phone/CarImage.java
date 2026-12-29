package com.otrong.carcontrol.phone;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PaintFlagsDrawFilter;
import android.graphics.drawable.BitmapDrawable;
import android.view.View;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class CarImage {
    static final int CHUNK_CHARS = 1400;
    static final int MAX_CHUNKS = 160;
    static final int TARGET_CHUNKS = 48;
    static final int LITE_TARGET_CHUNKS = TARGET_CHUNKS;
    static final int LITE_MAX_CHUNKS = 64;
    static final float HEADLIGHT_CROP_WIDTH_RATIO = 0.58f;
    static final int CAPSULE_CROP_TARGET_CHUNKS = 24;
    private static final int[][] CAPSULE_CROP_TIERS = {
            {200, 128},
            {176, 112},
            {152, 96},
            {132, 84}
    };
    private static final int LEGACY_PRE208_TARGET_CHUNKS = 96;
    private static final int KEY_FINGERPRINT_WIDTH = 96;
    private static final int KEY_FINGERPRINT_HEIGHT = 40;
    private static final int MIN_VEHICLE_WIDTH = 24;
    private static final int MIN_VEHICLE_HEIGHT = 12;
    private static final int TRIM_ALPHA_THRESHOLD = 16;
    private static final int[][] TIERS = {
            {320, 136},
            {280, 120},
            {240, 102},
            {200, 86},
            {180, 76}
    };
    private static final int[][] LEGACY_PRE208_TIERS = {
            {420, 180},
            {360, 154},
            {300, 128},
            {240, 102},
            {180, 76}
    };

    record Packaged(String hash, List<String> chunks) {}

    record ExtractionResult(Packaged packaged, Packaged litePackaged, boolean rejectedBackdrop,
                            String canonicalKeyHash, Set<String> compatibleKeyHashes) {
        ExtractionResult(Packaged packaged, boolean rejectedBackdrop,
                         String canonicalKeyHash, Set<String> compatibleKeyHashes) {
            this(packaged,
                    packaged != null && packaged.chunks().size() <= LITE_MAX_CHUNKS ? packaged : null,
                    rejectedBackdrop,
                    canonicalKeyHash,
                    compatibleKeyHashes);
        }

        ExtractionResult(Packaged packaged, boolean rejectedBackdrop) {
            this(packaged, rejectedBackdrop,
                    packaged == null ? "" : packaged.hash(),
                    packaged == null ? Set.of() : Set.of(packaged.hash()));
        }
    }

    record CustomImportResult(byte[] pngBytes, Packaged packaged, int width, int height, boolean mattedBackdrop) {}

    record NormalizedPixels(int[] pixels, int width, int height, boolean rejectedBackdrop,
                            boolean mattedBackdrop, boolean opaqueVignette,
                            boolean bleedLeft, boolean bleedRight, boolean bleedTop, boolean bleedBottom) {
        static NormalizedPixels rejected() {
            return new NormalizedPixels(null, 0, 0, true, false, false, false, false, false, false);
        }
    }

    static final class Cache {
        private final int capacity;
        private final Map<String, Packaged> entries = new LinkedHashMap<>();

        Cache(int capacity) {
            this.capacity = capacity;
        }

        void remember(Packaged image) {
            entries.remove(image.hash());
            entries.put(image.hash(), image);
            if (entries.size() > capacity) entries.remove(entries.keySet().iterator().next());
        }

        Packaged get(String hash) { return entries.get(hash); }

        void clear() { entries.clear(); }
    }

    private CarImage() {}

    static Packaged extract(View view) {
        return extractResult(view).packaged();
    }

    static ExtractionResult extractResult(View view) {
        if (view == null || view.getWidth() <= 0 || view.getHeight() <= 0) {
            return new ExtractionResult(null, false);
        }
        Bitmap source = captureVehicleSource(view);
        if (source == null) return new ExtractionResult(null, false);
        try {
            int srcW = source.getWidth();
            int srcH = source.getHeight();
            if (srcW < MIN_VEHICLE_WIDTH || srcH < MIN_VEHICLE_HEIGHT) {
                return new ExtractionResult(null, false);
            }
            int[] rawPixels = new int[srcW * srcH];
            source.getPixels(rawPixels, 0, srcW, 0, 0, srcW, srcH);
            NormalizedPixels normalized = normalizeVehiclePixels(rawPixels, srcW, srcH);
            if (normalized == null) return new ExtractionResult(null, false);
            if (normalized.rejectedBackdrop() || normalized.pixels() == null) {
                return new ExtractionResult(null, normalized.rejectedBackdrop());
            }
            String canonicalKeyHash = computePixelKeyFingerprint(
                    normalized.pixels(), normalized.width(), normalized.height());
            Bitmap subject = Bitmap.createBitmap(normalized.width(), normalized.height(), Bitmap.Config.ARGB_8888);
            subject.setPixels(normalized.pixels(), 0, normalized.width(), 0, 0, normalized.width(), normalized.height());
            try {
                Packaged best = null;
                int bestW = -1;
                int bestH = -1;
                for (int[] tier : TIERS) {
                    Bitmap scaled = scaleDown(subject, tier[0], tier[1]);
                    if (scaled == null) continue;
                    int scaledW = scaled.getWidth();
                    int scaledH = scaled.getHeight();
                    byte[] png;
                    try {
                        png = toPng(scaled);
                    } finally {
                        if (scaled != subject) scaled.recycle();
                    }
                    if (png == null) continue;
                    Packaged candidate = packagePng(png);
                    if (candidate == null) continue;
                    best = candidate;
                    bestW = scaledW;
                    bestH = scaledH;
                    if (candidate.chunks().size() <= TARGET_CHUNKS) break;
                }
                if (best == null) return new ExtractionResult(null, false);
                Packaged liteBest = selectLitePackaged(best, subject);
                String primaryKeyHash = canonicalKeyHash.isEmpty() ? best.hash() : canonicalKeyHash;
                LinkedHashSet<String> compatible = new LinkedHashSet<>();
                compatible.add(primaryKeyHash);
                compatible.add(best.hash());
                if (liteBest != null) compatible.add(liteBest.hash());
                String legacyHash = extractLegacyPre208Hash(subject, bestW, bestH, best.hash());
                if (!legacyHash.isEmpty()) compatible.add(legacyHash);
                return new ExtractionResult(best, liteBest, false, primaryKeyHash, Collections.unmodifiableSet(compatible));
            } finally {
                subject.recycle();
            }
        } finally {
            source.recycle();
        }
    }

    /**
     * Pure-Java normalization pipeline for user-selected album car photos:
     * runs {@link #normalizeVehiclePixels} first (studio backdrop matting, transparent halo trim,
     * bleed dissolve), and falls back to studio-keyout / soft vignette trimming if the user chose
     * a minimalist flat-shaded car illustration that falls below widget structural-edge thresholds.
     */
    static NormalizedPixels normalizeCustomPixels(int[] sourcePixels, int w, int h) {
        NormalizedPixels primary = normalizeVehiclePixels(sourcePixels, w, h);
        if (primary != null && !primary.rejectedBackdrop() && primary.pixels() != null) {
            return primary;
        }
        if (sourcePixels == null || w < MIN_VEHICLE_WIDTH || h < MIN_VEHICLE_HEIGHT || sourcePixels.length < w * h) {
            return null;
        }
        final int total = w * h;
        int[] px = Arrays.copyOf(sourcePixels, total);
        int visibleCount = 0;
        int opaqueCount = 0;
        for (int i = 0; i < total; i++) {
            int a = (px[i] >>> 24) & 0xFF;
            if (a > TRIM_ALPHA_THRESHOLD) visibleCount++;
            if (a >= 220) opaqueCount++;
        }
        if (visibleCount < MIN_VEHICLE_WIDTH * MIN_VEHICLE_HEIGHT) return null;

        int x0 = Math.max(0, w / 5);
        int x1 = Math.max(x0 + 1, w - w / 5);
        int y0 = Math.max(0, h / 5);
        int y1 = Math.max(y0 + 1, h - h / 5);
        int opaqueEdges = 0;
        if (horizontalSpanOpaque(px, w, x0, x1, Math.min(h - 1, 1))) opaqueEdges++;
        if (horizontalSpanOpaque(px, w, x0, x1, Math.max(0, h - 2))) opaqueEdges++;
        if (verticalSpanOpaque(px, w, Math.min(w - 1, 1), y0, y1)) opaqueEdges++;
        if (verticalSpanOpaque(px, w, Math.max(0, w - 2), y0, y1)) opaqueEdges++;
        boolean opaqueBackdrop = opaqueCount >= (long) total * 70L / 100L && opaqueEdges >= 2;

        boolean matted = false;
        boolean vignette = false;
        if (opaqueBackdrop) {
            matted = keyOutStudioBackdrop(px, w, h, visibleCount);
            if (!matted) vignette = true;
        }

        int minX = w;
        int minY = h;
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                if (((px[row + x] >>> 24) & 0xFF) > TRIM_ALPHA_THRESHOLD) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        if (maxX < minX || maxY < minY) return null;
        int left = Math.max(0, minX - 2);
        int right = Math.min(w, maxX + 3);
        int top = Math.max(0, minY - 2);
        int bottom = Math.min(h, maxY + 3);
        int cropW = right - left;
        int cropH = bottom - top;
        if (cropW < MIN_VEHICLE_WIDTH || cropH < MIN_VEHICLE_HEIGHT) return null;

        int[] cropped = new int[cropW * cropH];
        for (int y = 0; y < cropH; y++) {
            System.arraycopy(px, (top + y) * w + left, cropped, y * cropW, cropW);
        }
        if (vignette) {
            int fadeX = Math.max(8, Math.round(cropW * 0.12f));
            int fadeY = Math.max(6, Math.round(cropH * 0.12f));
            for (int y = 0; y < cropH; y++) {
                float fy = 1f;
                if (y < fadeY) fy = Math.min(fy, smoothstep((y + 0.5f) / fadeY));
                if ((cropH - 1 - y) < fadeY) fy = Math.min(fy, smoothstep((cropH - 0.5f - y) / fadeY));
                int row = y * cropW;
                for (int x = 0; x < cropW; x++) {
                    int p = cropped[row + x];
                    int a = (p >>> 24) & 0xFF;
                    if (a == 0) continue;
                    float fx = 1f;
                    if (x < fadeX) fx = Math.min(fx, smoothstep((x + 0.5f) / fadeX));
                    if ((cropW - 1 - x) < fadeX) fx = Math.min(fx, smoothstep((cropW - 0.5f - x) / fadeX));
                    int nextA = Math.round(a * fx * fy);
                    cropped[row + x] = nextA <= 0 ? 0 : (nextA << 24) | (p & 0x00FFFFFF);
                }
            }
        }
        return new NormalizedPixels(cropped, cropW, cropH, false,
                matted, vignette, false, false, false, false);
    }

    static CustomImportResult normalizeCustomBitmapToPng(Bitmap source) {
        if (source == null || source.isRecycled()) return null;
        int srcW = source.getWidth();
        int srcH = source.getHeight();
        if (srcW < MIN_VEHICLE_WIDTH || srcH < MIN_VEHICLE_HEIGHT) return null;
        int[] rawPixels = new int[srcW * srcH];
        source.getPixels(rawPixels, 0, srcW, 0, 0, srcW, srcH);
        NormalizedPixels normalized = normalizeCustomPixels(rawPixels, srcW, srcH);
        if (normalized == null || normalized.pixels() == null) return null;
        Bitmap subject = Bitmap.createBitmap(normalized.width(), normalized.height(), Bitmap.Config.ARGB_8888);
        subject.setPixels(normalized.pixels(), 0, normalized.width(), 0, 0, normalized.width(), normalized.height());
        try {
            byte[] bestPng = null;
            Packaged bestPackaged = null;
            int bestW = normalized.width();
            int bestH = normalized.height();
            for (int[] tier : TIERS) {
                Bitmap scaled = scaleDown(subject, tier[0], tier[1]);
                if (scaled == null) continue;
                int w = scaled.getWidth();
                int h = scaled.getHeight();
                byte[] png;
                try {
                    png = toPng(scaled);
                } finally {
                    if (scaled != subject) scaled.recycle();
                }
                if (png == null) continue;
                Packaged candidate = packagePng(png);
                if (candidate == null) continue;
                bestPng = png;
                bestPackaged = candidate;
                bestW = w;
                bestH = h;
                if (candidate.chunks().size() <= TARGET_CHUNKS) break;
            }
            if (bestPng == null || bestPackaged == null) return null;
            return new CustomImportResult(bestPng, bestPackaged, bestW, bestH, normalized.mattedBackdrop());
        } finally {
            subject.recycle();
        }
    }

    private static String extractLegacyPre208Hash(Bitmap subject, int currentBestW, int currentBestH,
                                                  String currentBestHash) {
        Packaged bestLegacy = null;
        for (int[] tier : LEGACY_PRE208_TIERS) {
            int srcW = subject.getWidth();
            int srcH = subject.getHeight();
            float scale = Math.min(1f, Math.min((float) tier[0] / srcW, (float) tier[1] / srcH));
            int dstW = Math.max(1, Math.round(srcW * scale));
            int dstH = Math.max(1, Math.round(srcH * scale));
            if (dstW == currentBestW && dstH == currentBestH && currentBestHash != null && !currentBestHash.isEmpty()) {
                return currentBestHash;
            }
            Bitmap scaled = scaleDown(subject, tier[0], tier[1]);
            if (scaled == null) continue;
            byte[] png;
            try {
                png = toPng(scaled);
            } finally {
                if (scaled != subject) scaled.recycle();
            }
            if (png == null) continue;
            Packaged candidate = packagePng(png);
            if (candidate == null) continue;
            bestLegacy = candidate;
            if (candidate.chunks().size() <= LEGACY_PRE208_TARGET_CHUNKS) break;
        }
        return bestLegacy == null ? "" : bestLegacy.hash();
    }

    /**
     * Computes a transfer-tier-independent and libpng-independent vehicle identity fingerprint
     * by resampling normalized subject pixels onto a fixed grid and hashing quantized ARGB values.
     */
    static String computePixelKeyFingerprint(int[] pixels, int w, int h) {
        if (pixels == null || w <= 0 || h <= 0 || pixels.length < w * h) return "";
        float scale = Math.min(1f, Math.min((float) KEY_FINGERPRINT_WIDTH / w, (float) KEY_FINGERPRINT_HEIGHT / h));
        int dstW = Math.max(1, Math.round(w * scale));
        int dstH = Math.max(1, Math.round(h * scale));
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update((byte) ((dstW >>> 8) & 0xFF));
            md.update((byte) (dstW & 0xFF));
            md.update((byte) ((dstH >>> 8) & 0xFF));
            md.update((byte) (dstH & 0xFF));
            byte[] rowBuf = new byte[dstW * 4];
            for (int dy = 0; dy < dstH; dy++) {
                int sy = Math.min(h - 1, (int) (((dy + 0.5f) * h) / dstH));
                int srcRow = sy * w;
                int o = 0;
                for (int dx = 0; dx < dstW; dx++) {
                    int sx = Math.min(w - 1, (int) (((dx + 0.5f) * w) / dstW));
                    int p = pixels[srcRow + sx];
                    int a = (p >>> 24) & 0xFF;
                    if (a <= TRIM_ALPHA_THRESHOLD) {
                        rowBuf[o++] = 0;
                        rowBuf[o++] = 0;
                        rowBuf[o++] = 0;
                        rowBuf[o++] = 0;
                    } else {
                        rowBuf[o++] = (byte) (a & 0xFC);
                        rowBuf[o++] = (byte) (((p >>> 16) & 0xFF) & 0xFC);
                        rowBuf[o++] = (byte) (((p >>> 8) & 0xFF) & 0xFC);
                        rowBuf[o++] = (byte) ((p & 0xFF) & 0xFC);
                    }
                }
                md.update(rowBuf);
            }
            String b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(md.digest());
            return "px_" + b64.substring(0, 12);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static Packaged resolveWearCarImage(Packaged standard, Packaged liteVariant, boolean velaLiteSession) {
        if (!velaLiteSession) return standard;
        if (liteVariant != null && liteVariant.chunks().size() <= LITE_MAX_CHUNKS) return liteVariant;
        if (standard != null && standard.chunks().size() <= LITE_MAX_CHUNKS) return standard;
        return null;
    }

    static Packaged selectLitePackaged(Packaged fullPackaged, Bitmap subject) {
        if (fullPackaged != null && fullPackaged.chunks().size() <= LITE_MAX_CHUNKS) {
            return fullPackaged;
        }
        if (subject == null) {
            return null;
        }
        Packaged bestLite = null;
        for (int[] tier : TIERS) {
            Bitmap scaled = scaleDown(subject, tier[0], tier[1]);
            if (scaled == null) continue;
            byte[] png;
            try {
                png = toPng(scaled);
            } finally {
                if (scaled != subject) scaled.recycle();
            }
            if (png == null) continue;
            Packaged candidate = packagePng(png, LITE_MAX_CHUNKS);
            if (candidate == null) continue;
            bestLite = candidate;
            if (candidate.chunks().size() <= LITE_TARGET_CHUNKS) break;
        }
        return bestLite;
    }

    static Packaged packageLiteFromPngBytes(byte[] pngBytes) {
        if (pngBytes == null || pngBytes.length == 0) return null;
        Packaged direct = packagePng(pngBytes, LITE_TARGET_CHUNKS);
        if (direct != null) return direct;
        try {
            Bitmap decoded = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.length);
            if (decoded == null) return packagePng(pngBytes, LITE_MAX_CHUNKS);
            try {
                return selectLitePackaged(null, decoded);
            } finally {
                decoded.recycle();
            }
        } catch (RuntimeException stubbedInUnitTest) {
            return packagePng(pngBytes, LITE_MAX_CHUNKS);
        }
    }

    static Packaged packagePng(byte[] pngBytes) {
        return packagePng(pngBytes, MAX_CHUNKS);
    }

    static byte[] decodePackagedBytes(Packaged packaged) {
        if (packaged == null || packaged.chunks() == null || packaged.chunks().isEmpty()) {
            return null;
        }
        try {
            return Base64.getDecoder().decode(String.join("", packaged.chunks()));
        } catch (IllegalArgumentException invalidBase64) {
            return null;
        }
    }

    static Packaged packagePng(byte[] pngBytes, int maxChunks) {
        if (pngBytes == null || pngBytes.length == 0) return null;
        String base64 = Base64.getEncoder().encodeToString(pngBytes);
        if (base64.isEmpty()) return null;
        List<String> chunks = new ArrayList<>();
        for (int i = 0; i < base64.length(); i += CHUNK_CHARS) {
            chunks.add(base64.substring(i, Math.min(base64.length(), i + CHUNK_CHARS)));
        }
        if (chunks.size() > maxChunks) return null;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(pngBytes);
            String hash = Base64.getUrlEncoder().withoutPadding().encodeToString(digest).substring(0, 12);
            return new Packaged(hash, List.copyOf(chunks));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    /**
     * Detects whether a side / three-quarter vehicle render faces right ({@code true}) or left ({@code false})
     * by comparing upper silhouette contour height across the left hood/cabin band ({@code 12%..38%}) versus
     * the right cabin/tailgate band ({@code 62%..88%}). Because a vehicle hood sits lower vertically (larger
     * top {@code y}) than the greenhouse roof / C-pillar / SUV tailgate, whichever flank has a noticeably
     * lower upper contour is the front headlight end (defaults to {@code false} for standard left-facing renders).
     */
    static boolean detectFrontOnRight(int[] pixels, int w, int h) {
        if (pixels == null || w < MIN_VEHICLE_WIDTH || h < MIN_VEHICLE_HEIGHT || pixels.length < w * h) {
            return false;
        }
        int minX = w;
        int maxX = -1;
        int minY = h;
        int maxY = -1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                if (((pixels[row + x] >>> 24) & 0xFF) > TRIM_ALPHA_THRESHOLD) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        int spanW = maxX - minX + 1;
        int spanH = maxY - minY + 1;
        if (spanW < MIN_VEHICLE_WIDTH || spanH < MIN_VEHICLE_HEIGHT) {
            return false;
        }
        int leftStart = minX + Math.round(spanW * 0.12f);
        int leftEnd = minX + Math.round(spanW * 0.38f);
        int rightStart = minX + Math.round(spanW * 0.62f);
        int rightEnd = minX + Math.round(spanW * 0.88f);

        long leftTopSum = 0L;
        int leftCols = 0;
        for (int x = leftStart; x <= leftEnd && x <= maxX; x++) {
            int topY = findSolidTopY(pixels, w, h, x, minY, maxY);
            if (topY >= 0) {
                leftTopSum += (topY - minY);
                leftCols++;
            }
        }
        long rightTopSum = 0L;
        int rightCols = 0;
        for (int x = Math.max(minX, rightStart); x <= rightEnd && x <= maxX; x++) {
            int topY = findSolidTopY(pixels, w, h, x, minY, maxY);
            if (topY >= 0) {
                rightTopSum += (topY - minY);
                rightCols++;
            }
        }
        if (leftCols < 3 || rightCols < 3) {
            return false;
        }
        float leftMeanDrop = leftTopSum / (float) leftCols;
        float rightMeanDrop = rightTopSum / (float) rightCols;
        // Right side has lower contour (larger drop from roof top) -> hood/headlights are on the right!
        return (rightMeanDrop - leftMeanDrop) >= (spanH * 0.035f);
    }

    private static int findSolidTopY(int[] pixels, int w, int h, int x, int minY, int maxY) {
        for (int y = minY; y <= maxY; y++) {
            if (((pixels[y * w + x] >>> 24) & 0xFF) > 36) {
                if (y + 1 >= h || ((pixels[(y + 1) * w + x] >>> 24) & 0xFF) > TRIM_ALPHA_THRESHOLD) {
                    return y;
                }
            }
        }
        return -1;
    }

    /**
     * Pure-Java front-58% headlight hero crop for narrow capsule smart bands ({@code 192x490} / {@code 212x520}):
     * isolates the front bumper, DRL signature, wheel arch, and A-pillar while applying a smooth Hermite
     * {@link #smoothstep} alpha dissolve across the rear cut edge so it melts cleanly into dark OLED dials.
     */
    static NormalizedPixels cropCapsuleHeadlightPixels(int[] pixels, int w, int h) {
        if (pixels == null || w < MIN_VEHICLE_WIDTH || h < MIN_VEHICLE_HEIGHT || pixels.length < w * h) {
            return null;
        }
        int minX = w;
        int maxX = -1;
        int minY = h;
        int maxY = -1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                if (((pixels[row + x] >>> 24) & 0xFF) > TRIM_ALPHA_THRESHOLD) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        int subjectW = maxX - minX + 1;
        int subjectH = maxY - minY + 1;
        if (subjectW < MIN_VEHICLE_WIDTH || subjectH < MIN_VEHICLE_HEIGHT) {
            return null;
        }
        boolean frontOnRight = detectFrontOnRight(pixels, w, h);
        int keepW = Math.min(subjectW, Math.max(MIN_VEHICLE_WIDTH, Math.round(subjectW * HEADLIGHT_CROP_WIDTH_RATIO)));
        int sliceLeft = frontOnRight ? (maxX + 1 - keepW) : minX;
        int sliceRight = sliceLeft + keepW;

        // Recompute tight vertical bounds inside the cropped front slice
        int subMinY = h;
        int subMaxY = -1;
        for (int y = minY; y <= maxY; y++) {
            int row = y * w;
            for (int x = sliceLeft; x < sliceRight; x++) {
                if (((pixels[row + x] >>> 24) & 0xFF) > TRIM_ALPHA_THRESHOLD) {
                    if (y < subMinY) subMinY = y;
                    if (y > subMaxY) subMaxY = y;
                }
            }
        }
        if (subMaxY < subMinY) {
            return null;
        }
        int top = Math.max(0, subMinY - 1);
        int bottom = Math.min(h, subMaxY + 2);
        int outW = sliceRight - sliceLeft;
        int outH = bottom - top;
        if (outW < MIN_VEHICLE_WIDTH || outH < MIN_VEHICLE_HEIGHT) {
            return null;
        }

        int[] out = new int[outW * outH];
        int fadeSpan = subjectW > keepW ? Math.max(6, Math.round(outW * 0.16f)) : 0;
        for (int y = 0; y < outH; y++) {
            int srcRow = (top + y) * w;
            int dstRow = y * outW;
            for (int x = 0; x < outW; x++) {
                int p = pixels[srcRow + sliceLeft + x];
                int a = (p >>> 24) & 0xFF;
                if (a == 0) continue;
                if (fadeSpan > 0) {
                    int distFromCut = frontOnRight ? x : (outW - 1 - x);
                    if (distFromCut < fadeSpan) {
                        float ramp = smoothstep((distFromCut + 0.5f) / fadeSpan);
                        a = Math.round(a * ramp);
                    }
                }
                out[dstRow + x] = a <= 0 ? 0 : ((a << 24) | (p & 0x00FFFFFF));
            }
        }
        return new NormalizedPixels(out, outW, outH, false, false, false,
                frontOnRight, !frontOnRight, false, false);
    }

    static Bitmap cropCapsuleHeadlightBitmap(Bitmap source) {
        if (source == null || source.isRecycled()) return null;
        int w = source.getWidth();
        int h = source.getHeight();
        if (w < MIN_VEHICLE_WIDTH || h < MIN_VEHICLE_HEIGHT) return null;
        int[] raw = new int[w * h];
        source.getPixels(raw, 0, w, 0, 0, w, h);
        NormalizedPixels cropped = cropCapsuleHeadlightPixels(raw, w, h);
        if (cropped == null || cropped.pixels() == null) return null;
        Bitmap bmp = Bitmap.createBitmap(cropped.width(), cropped.height(), Bitmap.Config.ARGB_8888);
        bmp.setPixels(cropped.pixels(), 0, cropped.width(), 0, 0, cropped.width(), cropped.height());
        return bmp;
    }

    static Packaged packageCapsuleHeadlightFromBitmap(Bitmap source) {
        Bitmap cropped = cropCapsuleHeadlightBitmap(source);
        if (cropped == null) return null;
        try {
            Packaged best = null;
            for (int[] tier : CAPSULE_CROP_TIERS) {
                Bitmap scaled = scaleDown(cropped, tier[0], tier[1]);
                if (scaled == null) continue;
                byte[] png;
                try {
                    png = toPng(scaled);
                } finally {
                    if (scaled != cropped) scaled.recycle();
                }
                if (png == null) continue;
                Packaged candidate = packagePng(png, LITE_MAX_CHUNKS);
                if (candidate == null) continue;
                best = candidate;
                if (candidate.chunks().size() <= CAPSULE_CROP_TARGET_CHUNKS) break;
            }
            return best;
        } finally {
            cropped.recycle();
        }
    }

    static Packaged packageCapsuleHeadlightFromPngBytes(byte[] pngBytes) {
        if (pngBytes == null || pngBytes.length == 0) return null;
        try {
            Bitmap decoded = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.length);
            if (decoded == null) return null;
            try {
                return packageCapsuleHeadlightFromBitmap(decoded);
            } finally {
                decoded.recycle();
            }
        } catch (RuntimeException stubbedInUnitTest) {
            return null;
        }
    }

    static Packaged packageCapsuleHeadlightFromPackaged(Packaged full) {
        if (full == null || full.chunks() == null || full.chunks().isEmpty()) return null;
        StringBuilder b64 = new StringBuilder(full.chunks().size() * CHUNK_CHARS);
        for (String chunk : full.chunks()) {
            if (chunk != null) b64.append(chunk);
        }
        if (b64.length() == 0) return null;
        byte[] pngBytes;
        try {
            pngBytes = Base64.getDecoder().decode(b64.toString());
        } catch (IllegalArgumentException badB64) {
            return null;
        }
        return packageCapsuleHeadlightFromPngBytes(pngBytes);
    }

    /**
     * Recovers the full underlying vehicle bitmap directly from {@link BitmapDrawable} even when
     * the official widget clips the view via {@code CENTER_CROP}, {@code MATRIX}, or negative margins,
     * or when the raw bitmap dimensions are smaller than the measured {@link ImageView}.
     */
    static Bitmap captureVehicleSource(View view) {
        if (view instanceof ImageView imageView && imageView.getBackground() == null
                && imageView.getImageTintList() == null && imageView.getColorFilter() == null
                && imageView.getDrawable() instanceof BitmapDrawable drawable) {
            Bitmap raw = drawable.getBitmap();
            if (raw != null && !raw.isRecycled() && raw.getWidth() >= 48 && raw.getHeight() >= 24) {
                return raw.copy(Bitmap.Config.ARGB_8888, false);
            }
        }
        return captureSource(view);
    }

    static Bitmap captureSource(View view) {
        if (view instanceof ImageView imageView && imageView.getBackground() == null
                && imageView.getImageTintList() == null && imageView.getColorFilter() == null
                && imageView.getDrawable() instanceof BitmapDrawable drawable) {
            Bitmap raw = drawable.getBitmap();
            ImageView.ScaleType scaleType = imageView.getScaleType();
            boolean fullImageFit = scaleType == ImageView.ScaleType.FIT_CENTER
                    || scaleType == ImageView.ScaleType.CENTER_INSIDE
                    || scaleType == ImageView.ScaleType.FIT_XY
                    || scaleType == ImageView.ScaleType.FIT_START
                    || scaleType == ImageView.ScaleType.FIT_END;
            if (raw != null && !raw.isRecycled() && fullImageFit
                    && raw.getWidth() >= view.getWidth() && raw.getHeight() >= view.getHeight()) {
                return raw.copy(Bitmap.Config.ARGB_8888, false);
            }
        }
        int srcW = view.getWidth();
        int srcH = view.getHeight();
        Bitmap bitmap = Bitmap.createBitmap(srcW, srcH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.setDrawFilter(new PaintFlagsDrawFilter(0, Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG));
        view.draw(canvas);
        return bitmap;
    }

    /**
     * Pure-Java normalization pipeline for official widget vehicle renders:
     * <ol>
     *   <li>Rejects flat/gradient card backdrops and soft glow blobs lacking vehicle edge structure.</li>
     *   <li>Keys out contiguous studio backdrops from multi-side smooth border clusters (or falls back
     *       to a soft 4-side vignette when vehicle paint blends into the studio floor).</li>
     *   <li>Trims transparent padding (including faint {@code alpha <= 16} shadow halos).</li>
     *   <li>Detects half-car bleed cuts flush against frame borders and dissolves only the sliced edges
     *       with a Hermite smoothstep alpha ramp while preserving intact bumpers/headlights crisp.</li>
     * </ol>
     */
    static NormalizedPixels normalizeVehiclePixels(int[] sourcePixels, int w, int h) {
        if (sourcePixels == null || w < MIN_VEHICLE_WIDTH || h < MIN_VEHICLE_HEIGHT || sourcePixels.length < w * h) {
            return null;
        }
        final int total = w * h;
        int[] px = Arrays.copyOf(sourcePixels, total);

        int visibleCount = 0;
        int opaqueCount = 0;
        int minVisX = w;
        int minVisY = h;
        int maxVisX = -1;
        int maxVisY = -1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int a = (px[row + x] >>> 24) & 0xFF;
                if (a > TRIM_ALPHA_THRESHOLD) {
                    visibleCount++;
                    if (x < minVisX) minVisX = x;
                    if (x > maxVisX) maxVisX = x;
                    if (y < minVisY) minVisY = y;
                    if (y > maxVisY) maxVisY = y;
                }
                if (a >= 220) opaqueCount++;
            }
        }
        if (visibleCount < MIN_VEHICLE_WIDTH * MIN_VEHICLE_HEIGHT || maxVisX < minVisX || maxVisY < minVisY) {
            return null;
        }

        int x0 = Math.max(0, w / 5);
        int x1 = Math.max(x0 + 1, w - w / 5);
        int y0 = Math.max(0, h / 5);
        int y1 = Math.max(y0 + 1, h - h / 5);
        int opaqueEdges = 0;
        if (horizontalSpanOpaque(px, w, x0, x1, Math.min(h - 1, 1))) opaqueEdges++;
        if (horizontalSpanOpaque(px, w, x0, x1, Math.max(0, h - 2))) opaqueEdges++;
        if (verticalSpanOpaque(px, w, Math.min(w - 1, 1), y0, y1)) opaqueEdges++;
        if (verticalSpanOpaque(px, w, Math.max(0, w - 2), y0, y1)) opaqueEdges++;
        boolean opaqueBackdrop = opaqueCount >= (long) total * 70L / 100L && opaqueEdges >= 2;

        // Evaluate structural edge density (using premultiplied RGB so both interior panel creases
        // and sharp cutout silhouettes count, while flat/linear-gradient backdrops & Gaussian glows reject).
        int sampleStartX = opaqueBackdrop ? Math.max(1, w / 12) : Math.max(0, minVisX - 2);
        int sampleEndX = opaqueBackdrop ? Math.max(sampleStartX + 1, w - 2 - Math.max(1, w / 12)) : Math.min(w - 2, maxVisX + 1);
        int sampleStartY = opaqueBackdrop ? Math.max(1, h / 12) : Math.max(0, minVisY - 2);
        int sampleEndY = opaqueBackdrop ? Math.max(sampleStartY + 1, h - 2 - Math.max(1, h / 12)) : Math.min(h - 2, maxVisY + 1);
        int structureSamples = 0;
        int sharpEdges = 0;
        for (int y = sampleStartY; y < sampleEndY; y += 2) {
            int row = y * w;
            int rowDown = Math.min(h - 1, y + 2) * w;
            for (int x = sampleStartX; x < sampleEndX; x += 2) {
                int p = px[row + x];
                int pr = px[row + Math.min(w - 1, x + 2)];
                int pd = px[rowDown + x];
                int maxA = Math.max((p >>> 24) & 0xFF, Math.max((pr >>> 24) & 0xFF, (pd >>> 24) & 0xFF));
                if (maxA <= TRIM_ALPHA_THRESHOLD) continue;
                structureSamples++;
                if (premultipliedColorDist(p, pr) + premultipliedColorDist(p, pd) >= 26) {
                    sharpEdges++;
                }
            }
        }
        int minSharpPerMille = opaqueBackdrop ? 14 : 8;
        if (structureSamples == 0 || (long) sharpEdges * 1000L < (long) structureSamples * minSharpPerMille) {
            return NormalizedPixels.rejected();
        }

        boolean mattedBackdrop = false;
        boolean opaqueVignette = false;
        if (opaqueBackdrop) {
            mattedBackdrop = keyOutStudioBackdrop(px, w, h, visibleCount);
            if (!mattedBackdrop) {
                opaqueVignette = true;
            }
        }

        int minX = w;
        int minY = h;
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                if (((px[row + x] >>> 24) & 0xFF) > TRIM_ALPHA_THRESHOLD) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        if (maxX < minX || maxY < minY) return null;

        boolean bleedLeft = minX <= 3
                && verticalBandCoverage(px, w, minX, Math.min(maxX, minX + 2), minY, maxY, 80) >= 0.26f;
        boolean bleedRight = maxX >= w - 4
                && verticalBandCoverage(px, w, Math.max(minX, maxX - 2), maxX, minY, maxY, 80) >= 0.26f;
        boolean bleedTop = minY <= 3
                && horizontalBandCoverage(px, w, minX, maxX, minY, Math.min(maxY, minY + 2), 80) >= 0.26f;
        boolean bleedBottom = maxY >= h - 4
                && horizontalBandCoverage(px, w, minX, maxX, Math.max(minY, maxY - 2), maxY, 80) >= 0.30f;

        int left = bleedLeft ? minX : Math.max(0, minX - 2);
        int right = bleedRight ? (maxX + 1) : Math.min(w, maxX + 3);
        int top = bleedTop ? minY : Math.max(0, minY - 2);
        int bottom = bleedBottom ? (maxY + 1) : Math.min(h, maxY + 3);
        int cropW = right - left;
        int cropH = bottom - top;
        if (cropW < MIN_VEHICLE_WIDTH || cropH < MIN_VEHICLE_HEIGHT) return null;

        int[] cropped = new int[cropW * cropH];
        for (int y = 0; y < cropH; y++) {
            System.arraycopy(px, (top + y) * w + left, cropped, y * cropW, cropW);
        }

        int fadeL = opaqueVignette ? Math.max(8, Math.round(cropW * 0.14f))
                : (bleedLeft ? Math.max(8, Math.round(cropW * 0.18f)) : 0);
        int fadeR = opaqueVignette ? Math.max(8, Math.round(cropW * 0.14f))
                : (bleedRight ? Math.max(8, Math.round(cropW * 0.18f)) : 0);
        int fadeT = opaqueVignette ? Math.max(6, Math.round(cropH * 0.14f))
                : (bleedTop ? Math.max(6, Math.round(cropH * 0.16f)) : 0);
        int fadeB = opaqueVignette ? Math.max(6, Math.round(cropH * 0.14f))
                : (bleedBottom ? Math.max(6, Math.round(cropH * 0.16f)) : 0);

        if (fadeL > 0 || fadeR > 0 || fadeT > 0 || fadeB > 0) {
            for (int y = 0; y < cropH; y++) {
                float fy = 1f;
                if (fadeT > 0 && y < fadeT) {
                    fy = Math.min(fy, smoothstep((y + 0.5f) / fadeT));
                }
                if (fadeB > 0 && (cropH - 1 - y) < fadeB) {
                    fy = Math.min(fy, smoothstep((cropH - 0.5f - y) / fadeB));
                }
                int row = y * cropW;
                for (int x = 0; x < cropW; x++) {
                    int p = cropped[row + x];
                    int a = (p >>> 24) & 0xFF;
                    if (a == 0) continue;
                    float fx = 1f;
                    if (fadeL > 0 && x < fadeL) {
                        fx = Math.min(fx, smoothstep((x + 0.5f) / fadeL));
                    }
                    if (fadeR > 0 && (cropW - 1 - x) < fadeR) {
                        fx = Math.min(fx, smoothstep((cropW - 0.5f - x) / fadeR));
                    }
                    int nextA = Math.round(a * fx * fy);
                    cropped[row + x] = nextA <= 0 ? 0 : (nextA << 24) | (p & 0x00FFFFFF);
                }
            }
        }

        return new NormalizedPixels(cropped, cropW, cropH, false,
                mattedBackdrop, opaqueVignette, bleedLeft, bleedRight, bleedTop, bleedBottom);
    }

    private static boolean keyOutStudioBackdrop(int[] px, int w, int h, int visibleCount) {
        final int total = w * h;
        final int insetLimit = Math.max(2, Math.min(w, h) / 5);
        List<int[]> borderCandidates = new ArrayList<>(2 * (w + h));

        for (int x = 2; x < w - 2; x++) {
            for (int y = 0; y < insetLimit && y < h; y++) {
                int p = px[y * w + x];
                if (((p >>> 24) & 0xFF) > 180) {
                    int pl = px[y * w + x - 2];
                    int pr = px[y * w + x + 2];
                    int pi = px[Math.min(h - 1, y + 2) * w + x];
                    if (colorDist(p, pl) <= 14 && colorDist(p, pr) <= 14 && colorDist(p, pi) <= 14) {
                        borderCandidates.add(new int[]{y * w + x, 0, p});
                    }
                    break;
                }
            }
            for (int d = 0; d < insetLimit && h - 1 - d >= 0; d++) {
                int y = h - 1 - d;
                int p = px[y * w + x];
                if (((p >>> 24) & 0xFF) > 180) {
                    int pl = px[y * w + x - 2];
                    int pr = px[y * w + x + 2];
                    int pi = px[Math.max(0, y - 2) * w + x];
                    if (colorDist(p, pl) <= 14 && colorDist(p, pr) <= 14 && colorDist(p, pi) <= 14) {
                        borderCandidates.add(new int[]{y * w + x, 1, p});
                    }
                    break;
                }
            }
        }
        for (int y = 2; y < h - 2; y++) {
            for (int x = 0; x < insetLimit && x < w; x++) {
                int p = px[y * w + x];
                if (((p >>> 24) & 0xFF) > 180) {
                    int pu = px[(y - 2) * w + x];
                    int pd = px[(y + 2) * w + x];
                    int pi = px[y * w + Math.min(w - 1, x + 2)];
                    if (colorDist(p, pu) <= 14 && colorDist(p, pd) <= 14 && colorDist(p, pi) <= 14) {
                        borderCandidates.add(new int[]{y * w + x, 2, p});
                    }
                    break;
                }
            }
            for (int d = 0; d < insetLimit && w - 1 - d >= 0; d++) {
                int x = w - 1 - d;
                int p = px[y * w + x];
                if (((p >>> 24) & 0xFF) > 180) {
                    int pu = px[(y - 2) * w + x];
                    int pd = px[(y + 2) * w + x];
                    int pi = px[y * w + Math.max(0, x - 2)];
                    if (colorDist(p, pu) <= 14 && colorDist(p, pd) <= 14 && colorDist(p, pi) <= 14) {
                        borderCandidates.add(new int[]{y * w + x, 3, p});
                    }
                    break;
                }
            }
        }

        final class Cluster {
            final int repColor;
            int sidesMask;
            final List<int[]> seeds = new ArrayList<>();

            Cluster(int repColor, int side, int[] seed) {
                this.repColor = repColor;
                this.sidesMask = 1 << side;
                this.seeds.add(seed);
            }
        }

        List<Cluster> clusters = new ArrayList<>();
        for (int[] cand : borderCandidates) {
            boolean placed = false;
            for (Cluster cl : clusters) {
                if (colorDist(cand[2], cl.repColor) <= 28) {
                    cl.sidesMask |= (1 << cand[1]);
                    cl.seeds.add(cand);
                    placed = true;
                    break;
                }
            }
            if (!placed) {
                clusters.add(new Cluster(cand[2], cand[1], cand));
            }
        }

        int minClusterSeeds = Math.max(12, Math.round(2f * (w + h) * 0.22f));
        Cluster best = null;
        for (Cluster cl : clusters) {
            if (Integer.bitCount(cl.sidesMask) >= 2 && cl.seeds.size() >= minClusterSeeds) {
                if (best == null || cl.seeds.size() > best.seeds.size()) {
                    best = cl;
                }
            }
        }
        if (best == null) return false;

        boolean[] isBg = new boolean[total];
        int[] seedRgb = new int[total];
        ArrayDeque<Integer> queue = new ArrayDeque<>(best.seeds.size() * 2);
        int bgCount = 0;
        for (int[] seed : best.seeds) {
            int idx = seed[0];
            if (!isBg[idx]) {
                isBg[idx] = true;
                seedRgb[idx] = seed[2];
                bgCount++;
                queue.addLast(idx);
            }
        }

        final int[] dx = {-1, 1, 0, 0};
        final int[] dy = {0, 0, -1, 1};
        while (!queue.isEmpty()) {
            int cur = queue.removeFirst();
            int cx = cur % w;
            int cy = cur / w;
            int cp = px[cur];
            int sp = seedRgb[cur];
            for (int dir = 0; dir < 4; dir++) {
                int nx = cx + dx[dir];
                int ny = cy + dy[dir];
                if (nx < 0 || nx >= w || ny < 0 || ny >= h) continue;
                int ni = ny * w + nx;
                if (isBg[ni]) continue;
                int np = px[ni];
                int na = (np >>> 24) & 0xFF;
                if (na <= 32 || (colorDist(cp, np) <= 11 && colorDist(sp, np) <= 40)) {
                    isBg[ni] = true;
                    seedRgb[ni] = sp;
                    bgCount++;
                    queue.addLast(ni);
                }
            }
        }

        float fgRatio = (visibleCount - bgCount) / (float) total;
        if (fgRatio < 0.14f || fgRatio > 0.88f || bgCount < total * 0.10f) {
            return false;
        }

        for (int i = 0; i < total; i++) {
            if (isBg[i]) px[i] = 0;
        }

        // Two-pass anti-aliased contour ramp along the matted foreground boundary.
        int[] ring = new int[total];
        int ringCount = 0;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int i = row + x;
                if (((px[i] >>> 24) & 0xFF) == 0) continue;
                boolean touchesBg = (x > 0 && px[i - 1] == 0)
                        || (x + 1 < w && px[i + 1] == 0)
                        || (y > 0 && px[i - w] == 0)
                        || (y + 1 < h && px[i + w] == 0);
                if (touchesBg) ring[ringCount++] = i;
            }
        }
        for (int k = 0; k < ringCount; k++) {
            int i = ring[k];
            int a = Math.round(((px[i] >>> 24) & 0xFF) * 0.55f);
            px[i] = a <= 0 ? 0 : (a << 24) | (px[i] & 0x00FFFFFF);
        }

        ringCount = 0;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int i = row + x;
                int a = (px[i] >>> 24) & 0xFF;
                if (a < 200) continue;
                boolean touchesSoft = (x > 0 && isSoftRingPixel(px[i - 1]))
                        || (x + 1 < w && isSoftRingPixel(px[i + 1]))
                        || (y > 0 && isSoftRingPixel(px[i - w]))
                        || (y + 1 < h && isSoftRingPixel(px[i + w]));
                if (touchesSoft) ring[ringCount++] = i;
            }
        }
        for (int k = 0; k < ringCount; k++) {
            int i = ring[k];
            int a = Math.round(((px[i] >>> 24) & 0xFF) * 0.84f);
            px[i] = (a << 24) | (px[i] & 0x00FFFFFF);
        }
        return true;
    }

    private static boolean isSoftRingPixel(int pixel) {
        int a = (pixel >>> 24) & 0xFF;
        return a > 0 && a < 200;
    }

    private static boolean horizontalSpanOpaque(int[] px, int w, int xStart, int xEnd, int y) {
        int len = xEnd - xStart;
        if (len <= 0) return false;
        int hit = 0;
        int row = y * w;
        for (int x = xStart; x < xEnd; x++) {
            if (((px[row + x] >>> 24) & 0xFF) >= 220) hit++;
        }
        return hit >= len * 0.65f;
    }

    private static boolean verticalSpanOpaque(int[] px, int w, int x, int yStart, int yEnd) {
        int len = yEnd - yStart;
        if (len <= 0) return false;
        int hit = 0;
        for (int y = yStart; y < yEnd; y++) {
            if (((px[y * w + x] >>> 24) & 0xFF) >= 220) hit++;
        }
        return hit >= len * 0.65f;
    }

    private static float verticalBandCoverage(int[] px, int w, int xMin, int xMax, int yMin, int yMax, int minAlpha) {
        int span = yMax - yMin + 1;
        if (span <= 0) return 0f;
        int hit = 0;
        for (int y = yMin; y <= yMax; y++) {
            int row = y * w;
            for (int x = xMin; x <= xMax; x++) {
                if (((px[row + x] >>> 24) & 0xFF) > minAlpha) {
                    hit++;
                    break;
                }
            }
        }
        return hit / (float) span;
    }

    private static float horizontalBandCoverage(int[] px, int w, int xMin, int xMax, int yMin, int yMax, int minAlpha) {
        int span = xMax - xMin + 1;
        if (span <= 0) return 0f;
        int hit = 0;
        for (int x = xMin; x <= xMax; x++) {
            for (int y = yMin; y <= yMax; y++) {
                if (((px[y * w + x] >>> 24) & 0xFF) > minAlpha) {
                    hit++;
                    break;
                }
            }
        }
        return hit / (float) span;
    }

    static int colorDist(int c1, int c2) {
        int r1 = (c1 >>> 16) & 0xFF;
        int g1 = (c1 >>> 8) & 0xFF;
        int b1 = c1 & 0xFF;
        int r2 = (c2 >>> 16) & 0xFF;
        int g2 = (c2 >>> 8) & 0xFF;
        int b2 = c2 & 0xFF;
        int maxRgb = Math.max(Math.abs(r1 - r2), Math.max(Math.abs(g1 - g2), Math.abs(b1 - b2)));
        int dc = Math.max(Math.abs((r1 - g1) - (r2 - g2)),
                Math.max(Math.abs((g1 - b1) - (g2 - b2)), Math.abs((r1 - b1) - (r2 - b2))));
        return maxRgb + (dc >> 1);
    }

    private static int premultipliedColorDist(int c1, int c2) {
        int a1 = (c1 >>> 24) & 0xFF;
        int r1 = (((c1 >>> 16) & 0xFF) * a1) / 255;
        int g1 = (((c1 >>> 8) & 0xFF) * a1) / 255;
        int b1 = ((c1 & 0xFF) * a1) / 255;
        int a2 = (c2 >>> 24) & 0xFF;
        int r2 = (((c2 >>> 16) & 0xFF) * a2) / 255;
        int g2 = (((c2 >>> 8) & 0xFF) * a2) / 255;
        int b2 = ((c2 & 0xFF) * a2) / 255;
        int maxRgb = Math.max(Math.abs(r1 - r2), Math.max(Math.abs(g1 - g2), Math.abs(b1 - b2)));
        int dc = Math.max(Math.abs((r1 - g1) - (r2 - g2)),
                Math.max(Math.abs((g1 - b1) - (g2 - b2)), Math.abs((r1 - b1) - (r2 - b2))));
        return Math.max(Math.abs(a1 - a2) >> 1, maxRgb + (dc >> 1));
    }

    static float smoothstep(float t) {
        if (t <= 0f) return 0f;
        if (t >= 1f) return 1f;
        return t * t * (3f - 2f * t);
    }

    static Bitmap trimTransparent(Bitmap source, int minWidth, int minHeight) {
        int w = source.getWidth();
        int h = source.getHeight();
        int[] row = new int[w];
        int minX = w;
        int minY = h;
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < h; y++) {
            source.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                if (Color.alpha(row[x]) > 4) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        if (maxX < minX || maxY < minY) return null;
        int left = Math.max(0, minX - 2);
        int top = Math.max(0, minY - 2);
        int right = Math.min(w, maxX + 3);
        int bottom = Math.min(h, maxY + 3);
        int cropW = right - left;
        int cropH = bottom - top;
        if (cropW < minWidth || cropH < minHeight || (cropW == w && cropH == h)) return null;
        return Bitmap.createBitmap(source, left, top, cropW, cropH);
    }

    static Bitmap scaleDown(Bitmap source, int maxWidth, int maxHeight) {
        int srcW = source.getWidth();
        int srcH = source.getHeight();
        float scale = Math.min((float) maxWidth / srcW, (float) maxHeight / srcH);
        if (scale > 1f) scale = 1f;
        int dstW = Math.max(1, Math.round(srcW * scale));
        int dstH = Math.max(1, Math.round(srcH * scale));
        return Bitmap.createScaledBitmap(source, dstW, dstH, true);
    }

    static byte[] toPng(Bitmap bitmap) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(16384);
        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 90, out)) return null;
        return out.toByteArray();
    }
}
