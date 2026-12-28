package com.otrong.carcontrol.phone;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Extracts official widget control button icons for Android / HyperOS Quick Settings tiles and
 * the in-app Quick Tiles card, converting transparent glyphs and filled button badges into crisp
 * monochrome alpha silhouettes with per-vehicle persistent micro-caching.
 */
final class QuickTileIcons {
    static final int TILE_CANVAS_SIDE_PX = 72;
    static final int TILE_GLYPH_MAX_SPAN_PX = 54;
    private static final String CACHE_DIR_NAME = "quick-tile-icons";
    private static final int MAX_MEMORY_CACHE_ENTRIES = 64;

    private static final class MemoryEntry {
        final String sourceHash;
        final Bitmap bitmap;

        MemoryEntry(String sourceHash, Bitmap bitmap) {
            this.sourceHash = sourceHash;
            this.bitmap = bitmap;
        }
    }

    private static final Map<String, MemoryEntry> MEMORY_SILHOUETTES =
            new LinkedHashMap<String, MemoryEntry>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, MemoryEntry> eldest) {
                    return size() > MAX_MEMORY_CACHE_ENTRIES;
                }
            };

    private QuickTileIcons() {}

    static CarImage.Packaged selectPackagedForTile(
            CarAction tileAction,
            QuickTiles.ResolvedTile resolved,
            Map<String, CarImage.Packaged> extractedIcons) {
        if (tileAction == null || extractedIcons == null || extractedIcons.isEmpty()) {
            return null;
        }
        if (resolved != null && resolved.dispatchAction() != null) {
            CarAction dispatch = resolved.dispatchAction();
            if (dispatch.id.startsWith("lynk_")
                    && resolved.control() != null
                    && "待验证".equals(resolved.control().slotLabel())) {
                return null;
            }
            CarImage.Packaged byDispatch = extractedIcons.get(dispatch.id);
            if (isValidPackaged(byDispatch)) {
                return byDispatch;
            }
        }
        CarImage.Packaged direct = extractedIcons.get(tileAction.id);
        return isValidPackaged(direct) ? direct : null;
    }

    private static boolean isValidPackaged(CarImage.Packaged pkg) {
        return pkg != null && pkg.chunks() != null && !pkg.chunks().isEmpty();
    }

    static Bitmap decodePackagedSoftwareBitmap(CarImage.Packaged pkg) {
        if (!isValidPackaged(pkg)) return null;
        try {
            byte[] pngBytes = Base64.getDecoder().decode(String.join("", pkg.chunks()));
            if (pngBytes == null || pngBytes.length == 0) return null;
            Bitmap raw = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.length);
            if (raw == null) return null;
            if (raw.getConfig() == Bitmap.Config.HARDWARE) {
                Bitmap copy = raw.copy(Bitmap.Config.ARGB_8888, false);
                raw.recycle();
                return copy;
            }
            return raw;
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    /**
     * Pure-Java converter turning an extracted official button bitmap (either a transparent-background
     * glyph or a filled circular/squircle badge with a contrasting motif) into a white-foreground,
     * transparent-background alpha silhouette suitable for Android SystemUI {@code SRC_IN} tile tinting.
     *
     * @return ARGB pixel array ({@code 0xAAFFFFFF}) of length {@code width * height}, or {@code null}
     *         when the bitmap contains no usable silhouette and should fall back to a vector drawable.
     */
    static int[] extractMonochromeSilhouettePixels(int[] srcPixels, int width, int height) {
        if (srcPixels == null || width < 4 || height < 4 || srcPixels.length < width * height) {
            return null;
        }

        int minX = width;
        int minY = height;
        int maxX = -1;
        int maxY = -1;
        int opaqueCount = 0;

        for (int y = 0; y < height; y++) {
            int rowOffset = y * width;
            for (int x = 0; x < width; x++) {
                int a = (srcPixels[rowOffset + x] >>> 24) & 0xFF;
                if (a > 20) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
                if (a > 48) {
                    opaqueCount++;
                }
            }
        }

        if (opaqueCount < 4 || maxX < minX || maxY < minY) {
            return null;
        }

        int bw = maxX - minX + 1;
        int bh = maxY - minY + 1;
        if (bw < 3 || bh < 3) {
            return null;
        }

        int boxArea = bw * bh;
        double fillRatio = opaqueCount / (double) boxArea;

        double cx = (minX + maxX) * 0.5;
        double cy = (minY + maxY) * 0.5;
        double halfW = Math.max(1.0, bw * 0.5);
        double halfH = Math.max(1.0, bh * 0.5);

        long rimRWeight = 0;
        long rimGWeight = 0;
        long rimBWeight = 0;
        long rimWeightSum = 0;
        int rimSamples = 0;

        for (int y = minY; y <= maxY; y++) {
            int rowOffset = y * width;
            for (int x = minX; x <= maxX; x++) {
                int px = srcPixels[rowOffset + x];
                int a = (px >>> 24) & 0xFF;
                if (a < 128) continue;

                double nx = (x - cx) / halfW;
                double ny = (y - cy) / halfH;
                double radial = Math.sqrt(nx * nx + ny * ny);
                boolean onBoxEdge = (x == minX || x == maxX || y == minY || y == maxY);
                boolean touchesExteriorTransparency = onBoxEdge
                        || ((srcPixels[rowOffset + (x - 1)] >>> 24) & 0xFF) <= 24
                        || ((srcPixels[rowOffset + (x + 1)] >>> 24) & 0xFF) <= 24
                        || ((srcPixels[(y - 1) * width + x] >>> 24) & 0xFF) <= 24
                        || ((srcPixels[(y + 1) * width + x] >>> 24) & 0xFF) <= 24;

                if (touchesExteriorTransparency && radial >= 0.72) {
                    int r = (px >>> 16) & 0xFF;
                    int g = (px >>> 8) & 0xFF;
                    int b = px & 0xFF;
                    rimRWeight += (long) r * a;
                    rimGWeight += (long) g * a;
                    rimBWeight += (long) b * a;
                    rimWeightSum += a;
                    rimSamples++;
                }
            }
        }

        int rimR = rimWeightSum > 0 ? (int) (rimRWeight / rimWeightSum) : 0;
        int rimG = rimWeightSum > 0 ? (int) (rimGWeight / rimWeightSum) : 0;
        int rimB = rimWeightSum > 0 ? (int) (rimBWeight / rimWeightSum) : 0;

        double avgRimDiff = 999.0;
        int contrastInteriorCount = 0;
        if (rimSamples >= 6 && rimWeightSum > 0) {
            long diffSum = 0;
            int checkedRim = 0;
            for (int y = minY; y <= maxY; y++) {
                int rowOffset = y * width;
                for (int x = minX; x <= maxX; x++) {
                    int px = srcPixels[rowOffset + x];
                    int a = (px >>> 24) & 0xFF;
                    if (a < 128) continue;
                    int r = (px >>> 16) & 0xFF;
                    int g = (px >>> 8) & 0xFF;
                    int b = px & 0xFF;

                    double nx = (x - cx) / halfW;
                    double ny = (y - cy) / halfH;
                    double radial = Math.sqrt(nx * nx + ny * ny);
                    boolean onBoxEdge = (x == minX || x == maxX || y == minY || y == maxY);
                    boolean touchesExterior = onBoxEdge
                            || ((srcPixels[rowOffset + (x - 1)] >>> 24) & 0xFF) <= 24
                            || ((srcPixels[rowOffset + (x + 1)] >>> 24) & 0xFF) <= 24
                            || ((srcPixels[(y - 1) * width + x] >>> 24) & 0xFF) <= 24
                            || ((srcPixels[(y + 1) * width + x] >>> 24) & 0xFF) <= 24;
                    if (touchesExterior && radial >= 0.72) {
                        diffSum += Math.abs(r - rimR) + Math.abs(g - rimG) + Math.abs(b - rimB);
                        checkedRim++;
                    }
                    if (colorAndLuminanceDistance(r, g, b, rimR, rimG, rimB) >= 48.0) {
                        contrastInteriorCount++;
                    }
                }
            }
            if (checkedRim > 0) {
                avgRimDiff = diffSum / (double) checkedRim;
            }
        }

        double contrastRatio = contrastInteriorCount / (double) boxArea;
        boolean isFilledBadge = (fillRatio >= 0.60)
                || (fillRatio >= 0.48
                        && rimSamples >= 8
                        && avgRimDiff <= 32.0
                        && contrastRatio >= 0.03
                        && contrastRatio <= 0.55);

        int total = width * height;
        int[] out = new int[total];

        if (isFilledBadge) {
            if (rimSamples == 0) {
                return null;
            }
            final double low = 26.0;
            final double high = 68.0;
            int surviving = 0;
            for (int i = 0; i < total; i++) {
                int px = srcPixels[i];
                int a = (px >>> 24) & 0xFF;
                if (a <= 24) {
                    out[i] = 0;
                    continue;
                }
                int r = (px >>> 16) & 0xFF;
                int g = (px >>> 8) & 0xFF;
                int b = px & 0xFF;
                double dist = colorAndLuminanceDistance(r, g, b, rimR, rimG, rimB);
                if (dist <= low) {
                    out[i] = 0;
                } else {
                    double ramp = Math.min(1.0, (dist - low) / (high - low));
                    int fgAlpha = Math.min(255, Math.max(0, (int) Math.round(a * ramp)));
                    if (fgAlpha <= 16) {
                        out[i] = 0;
                    } else {
                        out[i] = (fgAlpha << 24) | 0x00FFFFFF;
                        if (fgAlpha >= 64) {
                            surviving++;
                        }
                    }
                }
            }
            double survivingRatio = surviving / (double) boxArea;
            if (surviving < 4 || survivingRatio < 0.02 || survivingRatio > 0.62) {
                return null;
            }
            return out;
        }

        if (fillRatio < 0.015) {
            return null;
        }
        int visible = 0;
        for (int i = 0; i < total; i++) {
            int a = (srcPixels[i] >>> 24) & 0xFF;
            if (a <= 16) {
                out[i] = 0;
            } else {
                out[i] = (a << 24) | 0x00FFFFFF;
                if (a >= 48) visible++;
            }
        }
        return visible >= 4 ? out : null;
    }

    /**
     * Pure-Java bilinear resampler centering a white silhouette inside a square Quick Settings tile
     * canvas ({@code canvasSide x canvasSide}) with breathing padding around {@code maxGlyphSpan}.
     */
    static int[] frameSilhouettePixels(
            int[] silhouettePixels,
            int srcW,
            int srcH,
            int canvasSide,
            int maxGlyphSpan) {
        if (silhouettePixels == null || srcW <= 0 || srcH <= 0 || canvasSide <= 0 || maxGlyphSpan <= 0) {
            return null;
        }
        int minX = srcW;
        int minY = srcH;
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < srcH; y++) {
            int row = y * srcW;
            for (int x = 0; x < srcW; x++) {
                int a = (silhouettePixels[row + x] >>> 24) & 0xFF;
                if (a > 16) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        if (maxX < minX || maxY < minY) {
            return null;
        }
        int cropW = maxX - minX + 1;
        int cropH = maxY - minY + 1;
        double scale = Math.min(maxGlyphSpan / (double) cropW, maxGlyphSpan / (double) cropH);
        int dstW = Math.max(1, Math.min(canvasSide, (int) Math.round(cropW * scale)));
        int dstH = Math.max(1, Math.min(canvasSide, (int) Math.round(cropH * scale)));
        int offsetX = (canvasSide - dstW) / 2;
        int offsetY = (canvasSide - dstH) / 2;

        int[] framed = new int[canvasSide * canvasSide];
        for (int dy = 0; dy < dstH; dy++) {
            double sy = minY + ((dy + 0.5) / dstH) * cropH - 0.5;
            int y0 = clampIndex((int) Math.floor(sy), minY, maxY);
            int y1 = clampIndex(y0 + 1, minY, maxY);
            double fy = Math.max(0.0, Math.min(1.0, sy - Math.floor(sy)));

            for (int dx = 0; dx < dstW; dx++) {
                double sx = minX + ((dx + 0.5) / dstW) * cropW - 0.5;
                int x0 = clampIndex((int) Math.floor(sx), minX, maxX);
                int x1 = clampIndex(x0 + 1, minX, maxX);
                double fx = Math.max(0.0, Math.min(1.0, sx - Math.floor(sx)));

                int a00 = (silhouettePixels[y0 * srcW + x0] >>> 24) & 0xFF;
                int a10 = (silhouettePixels[y0 * srcW + x1] >>> 24) & 0xFF;
                int a01 = (silhouettePixels[y1 * srcW + x0] >>> 24) & 0xFF;
                int a11 = (silhouettePixels[y1 * srcW + x1] >>> 24) & 0xFF;

                double top = a00 + (a10 - a00) * fx;
                double bot = a01 + (a11 - a01) * fx;
                int alpha = Math.min(255, Math.max(0, (int) Math.round(top + (bot - top) * fy)));
                if (alpha > 12) {
                    framed[(offsetY + dy) * canvasSide + (offsetX + dx)] = (alpha << 24) | 0x00FFFFFF;
                }
            }
        }
        return framed;
    }

    private static double colorAndLuminanceDistance(int r, int g, int b, int bgR, int bgG, int bgB) {
        int lum = (r * 30 + g * 59 + b * 11) / 100;
        int bgLum = (bgR * 30 + bgG * 59 + bgB * 11) / 100;
        double lumDist = Math.abs(lum - bgLum) * 1.25;
        double l1Dist = (Math.abs(r - bgR) + Math.abs(g - bgG) + Math.abs(b - bgB)) / 2.2;
        return Math.max(lumDist, l1Dist);
    }

    private static int clampIndex(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    static String buildSlotCacheKey(String vehicleId, String brandId, CarAction action, boolean unlockedLockState) {
        String safeVeh = sanitizeKeySegment(vehicleId == null || vehicleId.isEmpty() ? "default" : vehicleId);
        String safeBrand = sanitizeKeySegment(brandId == null || brandId.isEmpty() ? "brand" : brandId);
        String safeAction = sanitizeKeySegment(action == null ? "unknown" : action.id);
        String stateSuffix = (action == CarAction.LOCK)
                ? (unlockedLockState ? "_unlocked" : "_locked")
                : "";
        return safeVeh + "_" + safeBrand + "_" + safeAction + stateSuffix;
    }

    static String sanitizeKeySegment(String raw) {
        if (raw == null || raw.isEmpty()) return "none";
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == '-' || c == '_') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        String result = sb.toString().toLowerCase(Locale.ROOT);
        return result.length() > 48 ? result.substring(0, 48) : result;
    }

    static Bitmap resolveSystemTileBitmap(GarageApp app, CarAction tileAction, BrandAdapter.Control control) {
        if (app == null || tileAction == null || app.brand == null) return null;
        boolean unlocked = QuickTiles.isUnlockedLockPresentation(app.brand, tileAction, control);
        String cacheKey = buildSlotCacheKey(app.activeVehicleId(), app.brand.id, tileAction, unlocked);

        if (app.widgets != null) {
            VehicleIdentityAnchor.Evaluation eval = app.evaluateActiveAntiCrossover();
            if (eval.verdict() != VehicleIdentityAnchor.VerdictKind.FREEZE_MISMATCHED_VEHICLE) {
                Map<CarAction, BrandAdapter.Control> raw = app.widgets.resolve();
                QuickTiles.ResolvedTile resolved = QuickTiles.resolveTile(app.brand, raw, tileAction);
                Map<String, CarImage.Packaged> extracted = app.widgets.retainedDisplayControlIconsReuseTheme(raw);
                CarImage.Packaged pkg = selectPackagedForTile(tileAction, resolved, extracted);
                if (isValidPackaged(pkg)) {
                    Bitmap built = getOrBuildSilhouetteBitmap(app, cacheKey, pkg);
                    if (built != null) {
                        return built;
                    }
                }
            }
        }

        return readDiskOrMemoryCachedSilhouette(app, cacheKey);
    }

    static void syncActiveVehicleTileIcons(GarageApp app) {
        if (app == null || app.widgets == null || app.brand == null || app.brand.readOnly()) return;
        VehicleIdentityAnchor.Evaluation eval = app.evaluateActiveAntiCrossover();
        if (eval.verdict() == VehicleIdentityAnchor.VerdictKind.FREEZE_MISMATCHED_VEHICLE) return;

        Map<CarAction, BrandAdapter.Control> raw = app.widgets.resolve();
        if (raw == null || raw.isEmpty()) return;
        Map<CarAction, QuickTiles.ResolvedTile> resolvedTiles = QuickTiles.resolveTiles(app.brand, raw);
        if (resolvedTiles.isEmpty()) return;
        Map<String, CarImage.Packaged> extracted = app.widgets.retainedDisplayControlIconsReuseTheme(raw);
        if (extracted == null || extracted.isEmpty()) return;

        for (Map.Entry<CarAction, QuickTiles.ResolvedTile> entry : resolvedTiles.entrySet()) {
            CarAction tileAction = entry.getKey();
            QuickTiles.ResolvedTile resolved = entry.getValue();
            if (resolved == null || resolved.control() == null || resolved.control().target() == null) {
                continue;
            }
            CarImage.Packaged pkg = selectPackagedForTile(tileAction, resolved, extracted);
            if (!isValidPackaged(pkg)) continue;
            boolean unlocked = QuickTiles.isUnlockedLockPresentation(app.brand, tileAction, resolved.control());
            String cacheKey = buildSlotCacheKey(app.activeVehicleId(), app.brand.id, tileAction, unlocked);
            getOrBuildSilhouetteBitmap(app, cacheKey, pkg);
        }
    }

    private static Bitmap getOrBuildSilhouetteBitmap(GarageApp app, String cacheKey, CarImage.Packaged pkg) {
        String sourceHash = pkg.hash() == null ? "" : pkg.hash();
        synchronized (MEMORY_SILHOUETTES) {
            MemoryEntry hit = MEMORY_SILHOUETTES.get(cacheKey);
            if (hit != null && !sourceHash.isEmpty() && sourceHash.equals(hit.sourceHash)
                    && hit.bitmap != null && !hit.bitmap.isRecycled()) {
                return hit.bitmap;
            }
        }

        Bitmap decoded = decodePackagedSoftwareBitmap(pkg);
        if (decoded == null) return null;
        try {
            int w = decoded.getWidth();
            int h = decoded.getHeight();
            if (w < 4 || h < 4) return null;
            int[] srcPixels = new int[w * h];
            decoded.getPixels(srcPixels, 0, w, 0, 0, w, h);
            int[] silhouette = extractMonochromeSilhouettePixels(srcPixels, w, h);
            if (silhouette == null) return null;
            int[] framed = frameSilhouettePixels(
                    silhouette, w, h, TILE_CANVAS_SIDE_PX, TILE_GLYPH_MAX_SPAN_PX);
            if (framed == null) return null;

            Bitmap out = Bitmap.createBitmap(
                    TILE_CANVAS_SIDE_PX, TILE_CANVAS_SIDE_PX, Bitmap.Config.ARGB_8888);
            out.setPixels(framed, 0, TILE_CANVAS_SIDE_PX, 0, 0, TILE_CANVAS_SIDE_PX, TILE_CANVAS_SIDE_PX);

            synchronized (MEMORY_SILHOUETTES) {
                MEMORY_SILHOUETTES.put(cacheKey, new MemoryEntry(sourceHash, out));
            }
            persistSilhouetteToDisk(app, cacheKey, out);
            return out;
        } finally {
            decoded.recycle();
        }
    }

    static Bitmap readCachedSilhouetteBitmap(GarageApp app, CarAction tileAction, BrandAdapter.Control control) {
        if (app == null || tileAction == null || app.brand == null) return null;
        boolean unlocked = QuickTiles.isUnlockedLockPresentation(app.brand, tileAction, control);
        String cacheKey = buildSlotCacheKey(app.activeVehicleId(), app.brand.id, tileAction, unlocked);
        return readDiskOrMemoryCachedSilhouette(app, cacheKey);
    }

    private static Bitmap readDiskOrMemoryCachedSilhouette(GarageApp app, String cacheKey) {
        synchronized (MEMORY_SILHOUETTES) {
            MemoryEntry hit = MEMORY_SILHOUETTES.get(cacheKey);
            if (hit != null && hit.bitmap != null && !hit.bitmap.isRecycled()) {
                return hit.bitmap;
            }
        }
        File file = cacheFile(app, cacheKey);
        if (file == null || !file.isFile()) return null;
        try {
            Bitmap disk = BitmapFactory.decodeFile(file.getAbsolutePath());
            if (disk == null) return null;
            Bitmap soft = disk.getConfig() == Bitmap.Config.HARDWARE
                    ? disk.copy(Bitmap.Config.ARGB_8888, false)
                    : disk;
            if (soft != disk) disk.recycle();
            if (soft != null) {
                synchronized (MEMORY_SILHOUETTES) {
                    MEMORY_SILHOUETTES.put(cacheKey, new MemoryEntry("", soft));
                }
            }
            return soft;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static void persistSilhouetteToDisk(GarageApp app, String cacheKey, Bitmap bitmap) {
        File target = cacheFile(app, cacheKey);
        if (target == null || bitmap == null) return;
        File dir = target.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(2048);
        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, buffer)) return;
        File tmp = new File(dir, target.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(buffer.toByteArray());
            out.flush();
        } catch (IOException ignored) {
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(target)) {
            target.delete();
            if (!tmp.renameTo(target)) {
                tmp.delete();
            }
        }
    }

    private static File cacheFile(GarageApp app, String cacheKey) {
        if (app == null || cacheKey == null || cacheKey.isEmpty()) return null;
        File base = app.getNoBackupFilesDir();
        if (base == null) return null;
        return new File(new File(base, CACHE_DIR_NAME), cacheKey + ".png");
    }
}
