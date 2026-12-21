package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class WidgetIconsNativeRasterTest {

    @Test
    public void nativeBitmapDimensionsGateAcceptsNon48WidgetRastersAndRejectsOutOfBounds() {
        assertTrue(WidgetIcons.shouldMatchNativeBitmapSize(26, 26));
        assertTrue(WidgetIcons.shouldMatchNativeBitmapSize(34, 34));
        assertTrue(WidgetIcons.shouldMatchNativeBitmapSize(45, 45));
        assertTrue(WidgetIcons.shouldMatchNativeBitmapSize(47, 47));
        assertTrue(WidgetIcons.shouldMatchNativeBitmapSize(51, 51));
        assertTrue(WidgetIcons.shouldMatchNativeBitmapSize(68, 68));
        assertFalse(WidgetIcons.shouldMatchNativeBitmapSize(48, 48));
        assertFalse(WidgetIcons.shouldMatchNativeBitmapSize(12, 12));
        assertFalse(WidgetIcons.shouldMatchNativeBitmapSize(256, 256));
    }

    @Test
    public void nativeSizeAlphaMatchingSeparatesTintedPadlocksAcrossPhoneDensities() {
        var tapLock = new WidgetIcons.Match(CarAction.LOCK, "", ControlDirection.LOCK);
        var tapUnlock = new WidgetIcons.Match(CarAction.UNLOCK, "", null);
        var tapClimate = new WidgetIcons.Match(CarAction.CLIMATE_TOGGLE, "", null);
        var tapTrunk = new WidgetIcons.Match(CarAction.TRUNK, "", null);

        // 17dp rasterized icon pixel sizes across common Android densities:
        // 240dpi=26, 320dpi=34, 400dpi=42, 420dpi=45, 440dpi=47 (Xiaomi 1.5K), 480dpi=51, 560dpi=60, 640dpi=68
        for (int size : new int[]{26, 34, 42, 45, 47, 48, 51, 60, 68}) {
            List<Map.Entry<WidgetIcons.Match, int[]>> catalog = List.of(
                    Map.entry(tapLock, renderHajiruiPadlock(size, true, 0xff0a0b0d)),
                    Map.entry(tapUnlock, renderHajiruiPadlock(size, false, 0xff0a0b0d)),
                    Map.entry(tapClimate, renderSnowflake(size, 0xff0a0b0d)),
                    Map.entry(tapTrunk, renderTrunk(size, 0xff0a0b0d))
            );
            int[] greyLock = renderHajiruiPadlock(size, true, 0xff6e7178);
            int[] blueUnlock = renderHajiruiPadlock(size, false, 0xff3e61e3);
            assertEquals("Expected LOCK match at native " + size + "px",
                    tapLock, WidgetIcons.alphaMatchForPixels(greyLock, catalog, false));
            assertEquals("Expected UNLOCK match at native " + size + "px",
                    tapUnlock, WidgetIcons.alphaMatchForPixels(blueUnlock, catalog, false));
        }
    }

    @Test
    public void localizedStrokeDisambiguationSeparatesRescaledPadlocksAndRejectsAmbiguousMidpoint() {
        var tapLock = new WidgetIcons.Match(CarAction.LOCK, "", ControlDirection.LOCK);
        var tapUnlock = new WidgetIcons.Match(CarAction.UNLOCK, "", null);
        var tapClimate = new WidgetIcons.Match(CarAction.CLIMATE_TOGGLE, "", null);
        var tapTrunk = new WidgetIcons.Match(CarAction.TRUNK, "", null);

        int[] refLock48 = renderHajiruiPadlock(48, true, 0xff0a0b0d);
        int[] refUnlock48 = renderHajiruiPadlock(48, false, 0xff0a0b0d);
        List<Map.Entry<WidgetIcons.Match, int[]>> catalog48 = List.of(
                Map.entry(tapLock, refLock48),
                Map.entry(tapUnlock, refUnlock48),
                Map.entry(tapClimate, renderSnowflake(48, 0xff0a0b0d)),
                Map.entry(tapTrunk, renderTrunk(48, 0xff0a0b0d))
        );

        // Even when a 17dp raster (42px, 45px, 47px, 51px, 60px) is bilinearly rescaled to 48x48,
        // localized shackle stroke separation cleanly distinguishes LOCK from UNLOCK.
        for (int srcSize : new int[]{42, 45, 47, 51, 60}) {
            int[] rescaledLock = bilinearScale(renderHajiruiPadlock(srcSize, true, 0xff6e7178), srcSize, 48);
            int[] rescaledUnlock = bilinearScale(renderHajiruiPadlock(srcSize, false, 0xff3e61e3), srcSize, 48);
            assertEquals("Expected rescaled LOCK match from " + srcSize + "->48",
                    tapLock, WidgetIcons.alphaMatchForPixels(rescaledLock, catalog48, false));
            assertEquals("Expected rescaled UNLOCK match from " + srcSize + "->48",
                    tapUnlock, WidgetIcons.alphaMatchForPixels(rescaledUnlock, catalog48, false));
        }

        // A corrupted half-alpha shackle midpoint between LOCK and UNLOCK must still be rejected.
        int[] midpoint = new int[48 * 48];
        for (int i = 0; i < midpoint.length; i++) {
            int a = (((refLock48[i] >>> 24) & 0xff) + ((refUnlock48[i] >>> 24) & 0xff)) / 2;
            midpoint[i] = (a << 24) | 0x3e61e3;
        }
        assertNull(WidgetIcons.alphaMatchForPixels(midpoint, catalog48, false));
    }

    @Test
    public void externalBrandPackWithDedicatedUnlockRoutesMiHomeVoiceAndSupportsGenericKey() throws Exception {
        BrandPack pack = BrandPack.parse(hajiruiJson());
        BrandConfig brand = new BrandConfig(pack);

        assertEquals("HAJIRUI_EXTERNAL", brand.namespace);
        assertTrue(MiHomeVoice.usesDedicatedUnlockButton(brand));
        assertEquals(CarAction.UNLOCK, MiHomeVoice.action(brand, MiHomeVoice.Command.UNLOCK));
        assertNull(MiHomeVoice.requiredDirection(brand, MiHomeVoice.Command.UNLOCK));
        assertEquals(CarAction.LOCK, MiHomeVoice.action(brand, MiHomeVoice.Command.LOCK));
        assertEquals(ControlDirection.LOCK, MiHomeVoice.requiredDirection(brand, MiHomeVoice.Command.LOCK));

        MiHomeVoice miHome = new MiHomeVoice();
        var unlockProposal = miHome.parse(brand, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "1", 1000L, "HAJIRUI_EXTERNAL:UNLOCK", null, null));
        assertNotNull(unlockProposal);
        assertEquals(CarAction.UNLOCK, unlockProposal.action());
        assertNull(unlockProposal.direction());

        var lockProposal = miHome.parse(brand, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "2", 1000L, "HAJIRUI_EXTERNAL:LOCK", null, null));
        assertNotNull(lockProposal);
        assertEquals(CarAction.LOCK, lockProposal.action());
        assertEquals(ControlDirection.LOCK, lockProposal.direction());

        var climateProposal = miHome.parse(brand, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "3", 1000L, "HAJIRUI_EXTERNAL:CLIMATE_TOGGLE", null, null));
        assertNotNull(climateProposal);
        assertEquals(CarAction.CLIMATE_TOGGLE, climateProposal.action());

        // Verify MiHomeCommandList marks both LOCK and dedicated UNLOCK as "已配置"
        Map<CarAction, BrandAdapter.Control> controls = new LinkedHashMap<>();
        controls.put(CarAction.LOCK, new BrandAdapter.Control(
                new BrandAdapter.Target(brand.brand, 7, 1L, "widget_action_1", "fp1", "锁车", "", ControlDirection.LOCK, null, 0L),
                "", "", "", ControlDirection.LOCK, false));
        controls.put(CarAction.UNLOCK, new BrandAdapter.Control(
                new BrandAdapter.Target(brand.brand, 7, 1L, "widget_action_2", "fp2", "解锁", "", null, null, 0L),
                "", "", "", null, true));
        controls.put(CarAction.CLIMATE_TOGGLE, new BrandAdapter.Control(
                new BrandAdapter.Target(brand.brand, 7, 1L, "widget_action_3", "fp3", "空调", "", null, null, 0L),
                "", "", "", null, true));
        controls.put(CarAction.TRUNK, new BrandAdapter.Control(
                new BrandAdapter.Target(brand.brand, 7, 1L, "widget_action_4", "fp4", "尾门", "", null, null, 0L),
                "", "", "", null, true));

        MiHomeCommandList.Snapshot snapshot = MiHomeCommandList.read(
                brand, 7, true,
                Set.of("widget_action_1", "widget_action_2", "widget_action_3", "widget_action_4"),
                controls);
        assertEquals(MiHomeCommandList.CardState.READABLE, snapshot.state());
        Map<String, String> rowStatusByCode = new LinkedHashMap<>();
        for (MiHomeCommandList.Row row : snapshot.rows()) {
            rowStatusByCode.put(row.code(), row.status());
        }
        assertEquals("已配置", rowStatusByCode.get("HAJIRUI_EXTERNAL:LOCK"));
        assertEquals("已配置", rowStatusByCode.get("HAJIRUI_EXTERNAL:UNLOCK"));
        assertEquals("已配置", rowStatusByCode.get("HAJIRUI_EXTERNAL:CLIMATE_TOGGLE"));
        assertEquals("已配置", rowStatusByCode.get("HAJIRUI_EXTERNAL:TRUNK"));

        // Dedicated lock + unlock external brandpack without foregroundLaunch qualifies for Generic Bluetooth Key
        assertEquals(GenericKeyEligibility.LockMode.SEPARATE_BUTTONS, GenericKeyEligibility.lockMode(brand));
    }

    private static JSONObject hajiruiJson() throws Exception {
        return new JSONObject()
                .put("schema", 1)
                .put("id", "HAJIRUI")
                .put("name", "哈基瑞（奇瑞）")
                .put("version", 1)
                .put("packageName", "com.inkedus.hajirui")
                .put("provider", "com.inkedus.hajirui.widget.CarWidgetProvider")
                .put("officialVersion", 10030)
                .put("certificate", "14b15baa70a0d16e3a54e848fd6a8088e60452c84880e90290bc658b866f7f60")
                .put("layout", "widget_status_porcelain")
                .put("fields", new JSONObject()
                        .put("vehicleName", "widget_title")
                        .put("login", "widget_empty_icon_wrap")
                        .put("noCar", new JSONArray().put("widget_empty_title").put("widget_empty_status"))
                        .put("total", "widget_range_value")
                        .put("totalUnit", "widget_range_unit")
                        .put("electric", "widget_energy")
                        .put("fuelPercent", "widget_fuel_energy")
                        .put("charge", "widget_windows")
                        .put("motion", "widget_lock")
                        .put("time", "widget_time"))
                .put("controls", new JSONObject()
                        .put("profile", "icon_buttons")
                        .put("vehicleContainer", "widget_content")
                        .put("alternateLayout", new JSONArray().put("widget_empty_4x2").put("widget_pad_portrait"))
                        .put("refresh", new JSONArray().put("widget_refresh").put("widget_time"))
                        .put("iconPrefix", "widget_ic_")
                        .put("timePrecision", "minute")
                        .put("loading", new JSONArray().put("widget_spinner").put("widget_progress").put("widget_time"))
                        .put("slots", new JSONArray()
                                .put(new JSONObject().put("container", "widget_action_1").put("icon", "widget_action_icon_1").put("progress", "widget_action_spin_1"))
                                .put(new JSONObject().put("container", "widget_action_2").put("icon", "widget_action_icon_2").put("progress", "widget_action_spin_2"))
                                .put(new JSONObject().put("container", "widget_action_3").put("icon", "widget_action_icon_3").put("progress", "widget_action_spin_3"))
                                .put(new JSONObject().put("container", "widget_action_4").put("icon", "widget_action_icon_4").put("progress", "widget_action_spin_4")))
                        .put("actions", new JSONArray()
                                .put(new JSONObject().put("id", "lock").put("label", "锁车").put("direction", "lock").put("tap", new JSONArray().put("lock")))
                                .put(new JSONObject().put("id", "unlock").put("label", "解锁").put("tap", new JSONArray().put("unlock")))
                                .put(new JSONObject().put("id", "climate_toggle").put("label", "空调").put("tap", new JSONArray().put("climate")))
                                .put(new JSONObject().put("id", "trunk").put("label", "尾门").put("tap", new JSONArray().put("trunk")))));
    }

    /**
     * Supersampled rasterizer matching Hajirui's 24x24 viewport 1.6dp-stroke VectorDrawables
     * widget_ic_lock (closed shackle M8,10.5 V8 a4,4 0 0 1 8,0 v2.5) and
     * widget_ic_unlock (open shackle M8,10.5 V8 a4,4 0 0 1 7.5,-2).
     */
    private static int[] renderHajiruiPadlock(int size, boolean closedLock, int argb) {
        int ss = 8;
        int big = size * ss;
        double scale = big / 24.0;
        double halfStroke = 0.8 * scale;
        boolean[] mask = new boolean[big * big];

        // Body rounded rect [5, 10.5]..[19, 20] with corner radius 2.5
        List<double[]> body = new ArrayList<>();
        addArc(body, 16.5, 13.0, 2.5, -Math.PI / 2, 0, 20);
        addArc(body, 16.5, 17.5, 2.5, 0, Math.PI / 2, 20);
        addArc(body, 7.5, 17.5, 2.5, Math.PI / 2, Math.PI, 20);
        addArc(body, 7.5, 13.0, 2.5, Math.PI, 1.5 * Math.PI, 20);
        body.add(body.get(0));
        strokePolyline(mask, big, scale, halfStroke, body);

        // Filled keyhole circle at (12.0, 15.2) radius 1.15
        fillCircle(mask, big, 12.0 * scale, 15.2 * scale, 1.15 * scale);

        // Shackle
        List<double[]> shackle = new ArrayList<>();
        shackle.add(new double[]{8.0, 10.5});
        shackle.add(new double[]{8.0, 8.0});
        if (closedLock) {
            addArc(shackle, 12.0, 8.0, 4.0, Math.PI, 2 * Math.PI, 32);
            shackle.add(new double[]{16.0, 10.5});
        } else {
            double x1 = 8.0, y1 = 8.0, x2 = 15.5, y2 = 6.0;
            double dx = x2 - x1, dy = y2 - y1;
            double d = Math.hypot(dx, dy);
            double mx = (x1 + x2) / 2.0, my = (y1 + y2) / 2.0;
            double h = Math.sqrt(Math.max(0.0, 16.0 - (d / 2.0) * (d / 2.0)));
            double cx = mx - h * dy / d, cy = my + h * dx / d;
            double a1 = Math.atan2(y1 - cy, x1 - cx);
            double a2 = Math.atan2(y2 - cy, x2 - cx);
            if (a2 < a1) a2 += 2 * Math.PI;
            addArc(shackle, cx, cy, 4.0, a1, a2, 32);
        }
        strokePolyline(mask, big, scale, halfStroke, shackle);

        return downsample(mask, size, ss, argb);
    }

    private static int[] renderSnowflake(int size, int argb) {
        int ss = 8;
        int big = size * ss;
        double scale = big / 24.0;
        double halfStroke = 0.8 * scale;
        boolean[] mask = new boolean[big * big];
        strokeSegment(mask, big, 12 * scale, 3 * scale, 12 * scale, 21 * scale, halfStroke);
        strokeSegment(mask, big, 4.2 * scale, 7.5 * scale, 19.8 * scale, 16.5 * scale, halfStroke);
        strokeSegment(mask, big, 4.2 * scale, 16.5 * scale, 19.8 * scale, 7.5 * scale, halfStroke);
        return downsample(mask, size, ss, argb);
    }

    private static int[] renderTrunk(int size, int argb) {
        int ss = 8;
        int big = size * ss;
        double scale = big / 24.0;
        double halfStroke = 0.8 * scale;
        boolean[] mask = new boolean[big * big];
        strokeSegment(mask, big, 4 * scale, 17 * scale, 20 * scale, 17 * scale, halfStroke);
        strokeSegment(mask, big, 6 * scale, 17 * scale, 8 * scale, 10 * scale, halfStroke);
        strokeSegment(mask, big, 8 * scale, 10 * scale, 16 * scale, 10 * scale, halfStroke);
        strokeSegment(mask, big, 16 * scale, 10 * scale, 18 * scale, 17 * scale, halfStroke);
        return downsample(mask, size, ss, argb);
    }

    private static void addArc(List<double[]> pts, double cx, double cy, double r, double a0, double a1, int steps) {
        for (int i = 0; i <= steps; i++) {
            double a = a0 + (a1 - a0) * i / steps;
            pts.add(new double[]{cx + r * Math.cos(a), cy + r * Math.sin(a)});
        }
    }

    private static void strokePolyline(boolean[] mask, int big, double scale, double halfStroke, List<double[]> pts) {
        for (int i = 0; i < pts.size() - 1; i++) {
            strokeSegment(mask, big,
                    pts.get(i)[0] * scale, pts.get(i)[1] * scale,
                    pts.get(i + 1)[0] * scale, pts.get(i + 1)[1] * scale, halfStroke);
        }
    }

    private static void strokeSegment(boolean[] mask, int big, double x0, double y0, double x1, double y1, double r) {
        int minX = Math.max(0, (int) Math.floor(Math.min(x0, x1) - r - 1));
        int maxX = Math.min(big - 1, (int) Math.ceil(Math.max(x0, x1) + r + 1));
        int minY = Math.max(0, (int) Math.floor(Math.min(y0, y1) - r - 1));
        int maxY = Math.min(big - 1, (int) Math.ceil(Math.max(y0, y1) + r + 1));
        double dx = x1 - x0, dy = y1 - y0;
        double len2 = dx * dx + dy * dy;
        double r2 = r * r;
        for (int y = minY; y <= maxY; y++) {
            double py = y + 0.5;
            for (int x = minX; x <= maxX; x++) {
                double px = x + 0.5;
                double t = len2 == 0 ? 0 : Math.max(0.0, Math.min(1.0, ((px - x0) * dx + (py - y0) * dy) / len2));
                double nx = x0 + t * dx, ny = y0 + t * dy;
                if ((px - nx) * (px - nx) + (py - ny) * (py - ny) <= r2) {
                    mask[y * big + x] = true;
                }
            }
        }
    }

    private static void fillCircle(boolean[] mask, int big, double cx, double cy, double r) {
        int minX = Math.max(0, (int) Math.floor(cx - r - 1));
        int maxX = Math.min(big - 1, (int) Math.ceil(cx + r + 1));
        int minY = Math.max(0, (int) Math.floor(cy - r - 1));
        int maxY = Math.min(big - 1, (int) Math.ceil(cy + r + 1));
        double r2 = r * r;
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                double dx = (x + 0.5) - cx, dy = (y + 0.5) - cy;
                if (dx * dx + dy * dy <= r2) mask[y * big + x] = true;
            }
        }
    }

    private static int[] downsample(boolean[] mask, int size, int ss, int argb) {
        int big = size * ss;
        int rgb = argb & 0x00ffffff;
        int[] out = new int[size * size];
        int area = ss * ss;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int hits = 0;
                for (int sy = 0; sy < ss; sy++) {
                    int row = (y * ss + sy) * big + x * ss;
                    for (int sx = 0; sx < ss; sx++) {
                        if (mask[row + sx]) hits++;
                    }
                }
                int alpha = (hits * 255 + area / 2) / area;
                out[y * size + x] = alpha == 0 ? 0 : ((alpha << 24) | rgb);
            }
        }
        return out;
    }

    private static int[] bilinearScale(int[] src, int srcSize, int dstSize) {
        int[] dst = new int[dstSize * dstSize];
        int rgb = 0;
        for (int px : src) {
            if ((px >>> 24) != 0) {
                rgb = px & 0x00ffffff;
                break;
            }
        }
        for (int y = 0; y < dstSize; y++) {
            double sy = (y + 0.5) * srcSize / dstSize - 0.5;
            int y0 = Math.max(0, (int) Math.floor(sy));
            int y1 = Math.min(srcSize - 1, y0 + 1);
            double fy = Math.max(0.0, Math.min(1.0, sy - y0));
            for (int x = 0; x < dstSize; x++) {
                double sx = (x + 0.5) * srcSize / dstSize - 0.5;
                int x0 = Math.max(0, (int) Math.floor(sx));
                int x1 = Math.min(srcSize - 1, x0 + 1);
                double fx = Math.max(0.0, Math.min(1.0, sx - x0));
                double a00 = (src[y0 * srcSize + x0] >>> 24) & 0xff;
                double a10 = (src[y0 * srcSize + x1] >>> 24) & 0xff;
                double a01 = (src[y1 * srcSize + x0] >>> 24) & 0xff;
                double a11 = (src[y1 * srcSize + x1] >>> 24) & 0xff;
                int a = (int) Math.round(
                        a00 * (1 - fx) * (1 - fy) + a10 * fx * (1 - fy)
                                + a01 * (1 - fx) * fy + a11 * fx * fy);
                dst[y * dstSize + x] = a == 0 ? 0 : ((a << 24) | rgb);
            }
        }
        return dst;
    }
}
