package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Regression suite for Wuling V8.2.27 (1966) {@code wuling-v2} &amp; {@code wuling-v3} upgrades covering:
 * <ul>
 *     <li>FB-261229-2DBM / FB-261229-2F23 ({@code layout_car_widget_control_phev_4x2}, owner-confirmed 4 slots:
 *     解锁、解锁尾门、快速降温、开车窗, plus dual PHEV progress bars {@code bar_phev_fuel} + {@code bar_battery}
 *     and {@code tv_battery} + {@code tv_battery_suffix="km"} range disambiguation)</li>
 *     <li>FB-261229-GE69 / FB-261229-T3SK (+ FB-261229-6ES5 slot 3) ({@code layout_car_widget_control_4x2},
 *     dual-owner-confirmed second 4-button set: 解锁、远程启动、双闪鸣笛、快速升温, with warm-amber vs ice-blue
 *     chroma separation preventing circular-badge collisions)</li>
 *     <li>FB-261229-UMH4 / 6ES5 unverified slots (strictly returning {@code null} for unlabelled red {@code <CN:2>},
 *     map-pin {@code <CN:4>}, battery-box {@code <CN:4>}, and neutral grey circular badges)</li>
 * </ul>
 *
 * <p>Strictly 100% Java 8 compatible (no Java 9+ APIs, no Robolectric).
 */
public final class WulingV2Phev4x2Test {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final long FIXED_NOW_MS = Instant.parse("2026-12-29T12:30:00Z").toEpochMilli();

    private static Path resolveBrandPacksDir() {
        List<String> candidates = Arrays.asList("../../brand-packs", "../brand-packs", "brand-packs");
        for (int i = 0; i < candidates.size(); i++) {
            Path dir = Paths.get(candidates.get(i));
            if (Files.isDirectory(dir)) {
                return dir;
            }
        }
        throw new AssertionError("brand-packs directory not found");
    }

    private static BrandPack loadSignedWulingV3() throws Exception {
        byte[] signed = Files.readAllBytes(resolveBrandPacksDir().resolve("wuling-v3.brandpack"));
        return BrandPackStore.verified(signed);
    }

    private static BrandPack loadSignedWulingV2() throws Exception {
        byte[] signed = Files.readAllBytes(resolveBrandPacksDir().resolve("wuling-v2.brandpack"));
        return BrandPackStore.verified(signed);
    }

    private static Function<String, String> mapText(final Map<String, String> texts) {
        return new Function<String, String>() {
            @Override
            public String apply(String key) {
                String val = texts.get(key);
                return val == null ? "" : val;
            }
        };
    }

    private static Predicate<String> setVisible(final Set<String> visibleIds) {
        return new Predicate<String>() {
            @Override
            public boolean test(String key) {
                return visibleIds.contains(key);
            }
        };
    }

    private static Function<List<String>, Integer> mapBars(final Map<String, Integer> bars) {
        return new Function<List<String>, Integer>() {
            @Override
            public Integer apply(List<String> names) {
                if (names == null) return null;
                for (int i = 0; i < names.size(); i++) {
                    String name = names.get(i);
                    if (bars.containsKey(name)) {
                        return bars.get(name);
                    }
                }
                return null;
            }
        };
    }

    private static int[] solidCirclePixels48(int r, int g, int b, String alphaHex) {
        int[] pixels = new int[48 * 48];
        for (int cy = 0; cy < 16; cy++) {
            int rowWord = Integer.parseInt(alphaHex.substring(cy * 4, cy * 4 + 4), 16);
            for (int cx = 0; cx < 16; cx++) {
                boolean opaque = ((rowWord >>> (15 - cx)) & 1) == 1;
                int a = opaque ? 255 : 0;
                int dx = cx - 7;
                int dy = cy - 7;
                int lift = Math.max(0, 14 - (dx * dx + dy * dy) / 3);
                int pr = Math.min(255, Math.max(0, r - 8 + lift));
                int pg = Math.min(255, Math.max(0, g - 8 + lift));
                int pb = Math.min(255, Math.max(0, b - 8 + lift));
                int argb = opaque ? ((a << 24) | (pr << 16) | (pg << 8) | pb) : 0;
                for (int py = cy * 3; py < cy * 3 + 3; py++) {
                    for (int px = cx * 3; px < cx * 3 + 3; px++) {
                        pixels[py * 48 + px] = argb;
                    }
                }
            }
        }
        return pixels;
    }

    /**
     * Synthesizes a cream-white circular Wuling badge with a warm amber center sun/heat glyph
     * matching FB-261229-GE69 / T3SK / 6ES5 {@code ic_6} ({@code avgChromaRGB ~ (251, 217, 133)}).
     */
    private static int[] warmAmberHeatBadgePixels48(String alphaHex) {
        int[] pixels = solidCirclePixels48(245, 246, 244, alphaHex);
        for (int y = 16; y < 32; y++) {
            for (int x = 16; x < 32; x++) {
                int dx = x - 24;
                int dy = y - 24;
                int d2 = dx * dx + dy * dy;
                if (d2 >= 12 && d2 <= 44) {
                    pixels[y * 48 + x] = (255 << 24) | (251 << 16) | (217 << 8) | 133;
                }
            }
        }
        return pixels;
    }

    @Test
    public void matchesPhev4x2AndFuel4x2LayoutsAndReadsDualBarsPlusKilometerSuffixTelemetry() throws Exception {
        BrandPack v2Legacy = loadSignedWulingV2();
        assertEquals(2, v2Legacy.version());

        BrandPack v3 = loadSignedWulingV3();
        assertEquals(3, v3.version());
        assertEquals("V8.2.27", v3.officialVersionName());
        assertEquals(1966L, v3.officialVersion());
        assertTrue(v3.matchesLayout("layout_car_widget_control_4x2"));
        assertTrue(v3.matchesLayout("layout_car_widget_control_phev_4x2"));
        assertTrue(v3.matchesLayout("layout_car_widget_control_fuel_4x2"));
        assertTrue(v3.matchesLayout("layout_car_widget_control_4x5"));
        assertTrue(v3.matchesLayout("layout_car_widget_control_phev_4x5"));
        assertTrue(v3.matchesLayout("layout_car_widget_control_fuel_4x5"));

        // 1. FB-261229-2DBM / 2F23 PHEV 4x2: tv_battery="428" + tv_battery_suffix="km", bar_phev_fuel=41, bar_battery=76
        Map<String, String> phevTexts = new HashMap<String, String>();
        phevTexts.put("tv_car_name", "五菱星光S PHEV");
        phevTexts.put("tv_battery_label", "续航里程");
        phevTexts.put("tv_battery", "428");
        phevTexts.put("tv_battery_suffix", "km");
        phevTexts.put("tv_time", "19:42");
        Set<String> phevVis = new HashSet<String>(Arrays.asList(
                "ll_root", "layout_phev_dual_bar", "bar_phev_fuel", "bar_battery"));
        Map<String, Integer> phevBars = new HashMap<String, Integer>();
        phevBars.put("bar_phev_fuel", Integer.valueOf(41));
        phevBars.put("bar_battery", Integer.valueOf(76));

        VehicleStatus phevStatus = v3.read(
                mapText(phevTexts), setVisible(phevVis), mapBars(phevBars), FIXED_NOW_MS, SHANGHAI, true);
        assertEquals(Integer.valueOf(428), phevStatus.totalKm());
        assertEquals(Integer.valueOf(76), phevStatus.electricPercent());
        assertEquals(Integer.valueOf(41), phevStatus.fuelPercent());

        // 2. Low-range <= 100 km on EV 4x2 (tv_battery="85" + tv_battery_suffix="km", bar_battery=24)
        Map<String, String> evLowRange = new HashMap<String, String>();
        evLowRange.put("tv_car_name", "五菱缤果");
        evLowRange.put("tv_battery_label", "剩余电量");
        evLowRange.put("tv_battery", "85");
        evLowRange.put("tv_battery_suffix", "km");
        evLowRange.put("tv_time", "19:45");
        Set<String> evVis = new HashSet<String>(Arrays.asList("ll_root", "bar_battery"));
        Map<String, Integer> evBars = new HashMap<String, Integer>();
        evBars.put("bar_battery", Integer.valueOf(24));

        VehicleStatus evStatus = v3.read(
                mapText(evLowRange), setVisible(evVis), mapBars(evBars), FIXED_NOW_MS, SHANGHAI, true);
        assertEquals(Integer.valueOf(85), evStatus.electricKm());
        assertEquals(Integer.valueOf(24), evStatus.electricPercent());
        assertNull(evStatus.fuelPercent());

        // 3. 4x5 layout where tv_battery_suffix="%" continues reading tv_battery as exact SOC %
        Map<String, String> ev4x5 = new HashMap<String, String>();
        ev4x5.put("tv_car_name", "五菱星光EV");
        ev4x5.put("tv_battery_label", "剩余电量");
        ev4x5.put("tv_battery", "85");
        ev4x5.put("tv_battery_suffix", "%");
        ev4x5.put("tv_mileage", "410");
        ev4x5.put("tv_time", "19:50");
        VehicleStatus ev4x5Status = v3.read(
                mapText(ev4x5), setVisible(evVis), mapBars(Collections.<String, Integer>emptyMap()),
                FIXED_NOW_MS, SHANGHAI, true);
        assertEquals(Integer.valueOf(410), ev4x5Status.electricKm());
        assertEquals(Integer.valueOf(85), ev4x5Status.electricPercent());
    }

    @Test
    public void mapsBothVerifiedWulingV8227ButtonSetsWithStrictChromaIsolationAndZeroUnverifiedGuessing() throws Exception {
        BrandConfig config = new BrandConfig(loadSignedWulingV3());

        // 1. Owner-confirmed text labels across 2DBM/2F23, UMH4, and GE69/T3SK
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                config.controls.matchTextLabel("解锁"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN),
                config.controls.matchTextLabel("解锁尾门"));
        assertEquals(new WidgetIcons.Match(CarAction.COOL, "", ControlDirection.OPEN),
                config.controls.matchTextLabel("快速降温"));
        assertEquals(new WidgetIcons.Match(CarAction.HEAT, "", ControlDirection.OPEN),
                config.controls.matchTextLabel("快速升温"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN),
                config.controls.matchTextLabel("远程启动"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null),
                config.controls.matchTextLabel("双闪鸣笛"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN),
                config.controls.matchTextLabel("开车窗"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                config.controls.matchTextLabel("车门未锁"));

        // 2. First verified V8.2.27 icon digest set (2DBM / 2F23 / UMH4)
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                WidgetIcons.matchWulingV2Digest16(
                        "018007e004200c300ff00e701818300c318c318c318c318c10081c380ff003c0:0e3233614d493106",
                        false, false));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                WidgetIcons.matchWulingV2Digest16(
                        "018007e004200c300ff00e701818300c318c318c318c318c10081c380ff003c0:0e3233614d49310e",
                        false, false));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                WidgetIcons.matchWulingV2Digest16(
                        "018007e004000c000fe00e701818300c318c318c318c318c18081c380ff003c0:0e3637614d693306",
                        true, false));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN),
                WidgetIcons.matchWulingV2Digest16(
                        "0008001c3f1c03d600fc003000181c180008030c0f8c08cc08d838f00f800300:010a0121192d271c",
                        false, false));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN),
                WidgetIcons.matchWulingV2Digest16(
                        "01f807fc0c0c184c1b4c310c300c3ffc3ffc280c280c600c600c600c3ffc3ff8:01356d4161614143",
                        false, false));
        assertEquals(new WidgetIcons.Match(CarAction.COOL, "", ControlDirection.OPEN),
                WidgetIcons.matchWulingV2Digest16(
                        "07e01ff83ffc7ffe7ffeffffffffffffffffffffffff7ffe7ffe3ffc1ff807e0:0f0331707031030f",
                        false, true, false));

        // 3. Second dual-owner-confirmed V8.2.27 icon digest set (FB-261229-GE69 & FB-261229-T3SK + 6ES5 slot 3)
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, ""),
                WidgetIcons.matchWulingV2Digest16(
                        "03c007e01ff8318c318c20046006781ffbdff9dfd00bc003cff3dffb781e2004:062d4d6069e0a261",
                        false, false, false));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, ""),
                WidgetIcons.matchWulingV2Digest16(
                        "018003c003e007e00f700e701c381c3c381c780e700effff7ffe00000ff007f0:0c0e173321610106",
                        false, false, false));
        String heatCircleAlpha = "07e01ff83ffc7ffe7ffeffffffffffffffffffffffff7fff7ffe3ffc1ff807f0";
        assertEquals(new WidgetIcons.Match(CarAction.HEAT, "", ControlDirection.OPEN),
                WidgetIcons.matchWulingV2Digest16(
                        heatCircleAlpha + ":0f0331786831030f",
                        false, false, true));
        assertEquals(new WidgetIcons.Match(CarAction.HEAT, "", ControlDirection.OPEN),
                WidgetIcons.matchWulingV2Digest16(
                        heatCircleAlpha + ":0f0331706831030f",
                        false, false, true));

        // 4. Chroma isolation: COOL requires iceBlueCoolBadge, HEAT requires warmAmberHeatBadge,
        // and neutral grey/achromatic circular badges (like im_set_up gear badge) return null!
        assertNull("Circular badge without ice-blue or warm-amber chroma must never match COOL or HEAT",
                WidgetIcons.matchWulingV2Digest16(heatCircleAlpha + ":0f0331786831030f", false, false, false));
        assertNull("im_set_up gear badge dHash (:0f1369545469130f) must never match HEAT even if warm-tinted",
                WidgetIcons.matchWulingV2Digest16(
                        "07e01ff83ffc7ffe7ffeffffffffffffffffffffffff7ffe7ffe3ffc1ff807e0:0f1369545469130f",
                        false, false, true));

        int[] iceBlueCoolPixels = solidCirclePixels48(226, 238, 246,
                "07e01ff83ffc7ffe7ffeffffffffffffffffffffffff7ffe7ffe3ffc1ff807e0");
        int[] neutralGreyCirclePixels = solidCirclePixels48(224, 224, 224, heatCircleAlpha);
        int[] warmAmberHeatPixels = warmAmberHeatBadgePixels48(heatCircleAlpha);
        assertTrue(WidgetIcons.isIceBlueWulingCoolBadge(iceBlueCoolPixels));
        assertFalse(WidgetIcons.isWarmAmberWulingHeatBadge(iceBlueCoolPixels));
        assertFalse(WidgetIcons.isIceBlueWulingCoolBadge(neutralGreyCirclePixels));
        assertFalse(WidgetIcons.isWarmAmberWulingHeatBadge(neutralGreyCirclePixels));
        assertNull(WidgetIcons.matchWulingV2Pixels(neutralGreyCirclePixels));
        assertFalse(WidgetIcons.isIceBlueWulingCoolBadge(warmAmberHeatPixels));
        assertTrue(WidgetIcons.isWarmAmberWulingHeatBadge(warmAmberHeatPixels));

        // 5. Unverified UMH4 & 6ES5 slots (red <CN:2>, map-pin <CN:4>, battery-box <CN:4>) MUST all return null!
        assertNull(WidgetIcons.matchWulingV2Digest16(
                "01800180018007e06c36381c1008300c300c1008381c6c3607e0018001800180:088e336161338e08",
                false, false, false));
        assertNull(WidgetIcons.matchWulingV2Digest16(
                "07e00e701818118813c8324c124819980c300c30066003c00180000007e00000:1629554d33160c06",
                false, false, false));
        assertNull(WidgetIcons.matchWulingV2Digest16(
                "07e00e701818118813c8324c124819980c100c30066003c00180000007e00000:1629554d33160c06",
                false, false, false));
        assertNull(WidgetIcons.matchWulingV2Digest16(
                "03c00ff01ff87ffe4002c003c003c183c3c3c3c3c183c003c00360063ffc0000:1623c0888c88c003",
                false, false, false));
    }
}
