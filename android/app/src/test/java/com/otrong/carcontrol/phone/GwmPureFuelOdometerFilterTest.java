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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Regression test for FB-261229-Y625 / FB-261229-PY3Z (Great Wall {@code com.gwm.fusion 2.2.5},
 * {@code MiddleAppWidgetProvider} 4x2 {@code widget_layout_layout_middle}, Xiaomi Smart Band 9 Pro Lite):
 * verifies {@code gwm-v3} continues filtering cumulative 5-digit {@code "总里程"} odometer values from
 * {@code totalKm}, reads {@code appwidget_single_oil_progress} as {@code fuelPercent}, and resolves
 * pure-fuel percentage hero consistently with wearable Lite/Standard dashboards.
 *
 * <p>Strictly 100% Java 8 compatible (no Java 9+ APIs, no Robolectric).
 */
public final class GwmPureFuelOdometerFilterTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final long FIXED_NOW_MS = Instant.parse("2026-12-29T12:15:00Z").toEpochMilli();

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

    @Test
    public void gwmV3FiltersCumulativeOdometerLabelAndExposesPureFuelPercentHero() throws Exception {
        byte[] signed = Files.readAllBytes(resolveBrandPacksDir().resolve("gwm-v3.brandpack"));
        BrandPack gwmV3 = BrandPackStore.verified(signed);
        assertEquals("GWM", gwmV3.id());
        assertEquals(3, gwmV3.version());
        assertTrue(gwmV3.controls().foregroundLaunch());

        final Map<String, String> texts = new HashMap<String, String>();
        texts.put("appwidget_vehicle_name", "哈弗大狗");
        texts.put("appwidget_mileage", "25680");
        texts.put("appwidget_mileage_desc", "总里程");
        texts.put("appwidget_mileage_unit", "km");
        texts.put("appwidget_update_time", "19:22");

        // Pure-fuel 4x2 snapshot (PY3Z): appwidget_complete_mode_layout is GONE, appwidget_single_oil_progress=50 is VISIBLE
        final Set<String> visible = new HashSet<String>(Arrays.asList(
                "appwidget_car_layout",
                "appwidget_vehicle_name",
                "appwidget_mileage",
                "appwidget_mileage_desc",
                "appwidget_single_oil_progress",
                "appwidget_update_time"));
        final Map<String, Integer> bars = new HashMap<String, Integer>();
        bars.put("appwidget_single_oil_progress", Integer.valueOf(50));

        VehicleStatus status = gwmV3.read(
                new Function<String, String>() {
                    @Override
                    public String apply(String key) {
                        String val = texts.get(key);
                        return val == null ? "" : val;
                    }
                },
                new Predicate<String>() {
                    @Override
                    public boolean test(String key) {
                        return visible.contains(key);
                    }
                },
                new Function<List<String>, Integer>() {
                    @Override
                    public Integer apply(List<String> names) {
                        if (names == null) return null;
                        for (int i = 0; i < names.size(); i++) {
                            String name = names.get(i);
                            if (bars.containsKey(name)) return bars.get(name);
                        }
                        return null;
                    }
                },
                FIXED_NOW_MS,
                SHANGHAI,
                true);

        assertNull("5-digit cumulative 总里程 must never be exposed as remaining cruising range totalKm",
                status.totalKm());
        assertNull(status.electricKm());
        assertNull(status.fuelKm());
        assertNull(status.electricPercent());
        assertEquals(Integer.valueOf(50), status.fuelPercent());

        BrandConfig gwmConfig = new BrandConfig(gwmV3);
        PhoneCockpitCard.Model cockpit = PhoneCockpitCard.compileModel(
                gwmConfig,
                "哈弗大狗",
                status,
                WearDialConfig.Snapshot.DEFAULT,
                Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                true,
                false,
                true);
        assertEquals("50", cockpit.heroNumber());
        assertEquals("%", cockpit.heroUnit());
        assertEquals("当前油量", cockpit.heroCaption());
    }
}
