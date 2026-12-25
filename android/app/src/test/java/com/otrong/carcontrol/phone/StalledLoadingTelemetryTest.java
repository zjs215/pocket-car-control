package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Regression tests for FB-261225-WH28: OEM widgets (e.g. Changan CarWidget4x2 on Honor MagicOS)
 * frozen mid-refresh with header ProgressBar stuck indeterminate while valid owner telemetry and
 * clickable non-loading control slots are already rendered.
 */
public class StalledLoadingTelemetryTest {

    private static Path findRepoRoot() {
        Path current = Paths.get("").toAbsolutePath();
        while (current != null && !Files.isDirectory(current.resolve("brand-packs"))) {
            current = current.getParent();
        }
        assertNotNull("Could not locate repo root containing brand-packs/", current);
        return current;
    }

    @Test
    public void changanStalledHeaderSpinnerStillParsesValidTelemetryAndBypassesIdleSpinnerLockout() throws Exception {
        Path packPath = findRepoRoot().resolve("brand-packs/changan-v4.brandpack");
        BrandPack changanPack = BrandPackStore.verified(Files.readAllBytes(packPath));
        BrandConfig changan = new BrandConfig(changanPack);

        final Map<String, String> texts = new HashMap<String, String>();
        texts.put("tv_car_name", "UNI-Z");
        texts.put("tv_update", "更新于 12-25 17:55");
        texts.put("tv_remaining_distance", "425km");
        texts.put("tv_remaining_power", "125 km");
        texts.put("tv_remaining_fuel", "300 km");
        texts.put("widget_tv_control_state", "车门车窗已关");
        texts.put("widget_tv_state", "");

        final Set<String> visibleIds = new HashSet<String>(Arrays.asList(
                "layout_content",
                "widget_anim_refresh",
                "tv_car_name",
                "tv_update",
                "layout_distance2",
                "tv_remaining_distance",
                "tv_remaining_power",
                "tv_remaining_fuel",
                "widget_tv_control_state",
                "widget_bt1_container",
                "widget_bt1",
                "widget_bt2_container",
                "widget_bt2",
                "widget_bt3_container",
                "widget_bt3",
                "widget_bt4_container",
                "widget_bt4"
        ));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long nowMs = ZonedDateTime.of(2026, 12, 25, 18, 2, 51, 0, zone).toInstant().toEpochMilli();

        Function<String, String> textLookup = new Function<String, String>() {
            @Override
            public String apply(String key) {
                String value = texts.get(key);
                return value == null ? "" : value;
            }
        };
        Predicate<String> visibleLookup = new Predicate<String>() {
            @Override
            public boolean test(String key) {
                return visibleIds.contains(key);
            }
        };
        Function<List<String>, Integer> barLookup = new Function<List<String>, Integer>() {
            @Override
            public Integer apply(List<String> names) {
                return null;
            }
        };

        VehicleStatus parsed = changanPack.read(textLookup, visibleLookup, barLookup, nowMs, zone, true);
        assertTrue("Expected valid timestamp from stalled-spinner Changan card", parsed.updatedAt() > 0L);
        assertEquals(Integer.valueOf(425), parsed.totalKm());
        assertEquals(Integer.valueOf(125), parsed.electricKm());
        assertEquals(Integer.valueOf(300), parsed.fuelKm());

        // Initial bind (no prior reading, no active user refresh, no slot loading) adopts valid reading
        assertTrue(GalaxyWidgets.shouldAdoptExternalReadingWhileHeaderLoading(
                changan.external(), true, true, false, false, false, false,
                false, 0L, parsed.updatedAt()));

        // Once adopted, effectiveCardLoading bypasses the stalled header spinner so all 4 ready slots resolve
        assertTrue(GalaxyWidgets.shouldBypassStalledExternalHeaderLoading(
                changan.external(), true, true, false, true, false, false, false, false));

        // Newer background timestamp is also adopted even while header spinner stays stuck
        assertTrue(GalaxyWidgets.shouldAdoptExternalReadingWhileHeaderLoading(
                changan.external(), true, true, false, false, false, false,
                true, parsed.updatedAt(), parsed.updatedAt() + 60_000L));
        // Identical timestamp when already valid preserves current reading instead of re-writing redundantly
        assertFalse(GalaxyWidgets.shouldAdoptExternalReadingWhileHeaderLoading(
                changan.external(), true, true, false, false, false, false,
                true, parsed.updatedAt(), parsed.updatedAt()));
    }

    @Test
    public void activeRefreshSlotLoadingConfirmationAndBuiltInBrandsNeverBypassLoadingGate() {
        long ts = 1766656500000L;

        // Active refresh in flight must wait for completion rather than prematurely finishing on old timestamp
        assertFalse(GalaxyWidgets.shouldAdoptExternalReadingWhileHeaderLoading(
                true, true, true, false, false, false, true, false, 0L, ts));
        assertFalse(GalaxyWidgets.shouldBypassStalledExternalHeaderLoading(
                true, true, true, true, true, false, false, false, false));

        // Per-slot action spinner, confirmation overlay, transient command tip, or guest state must stay gated
        assertFalse(GalaxyWidgets.shouldAdoptExternalReadingWhileHeaderLoading(
                true, true, true, false, true, false, false, false, 0L, ts));
        assertFalse(GalaxyWidgets.shouldBypassStalledExternalHeaderLoading(
                true, true, true, false, true, false, false, true, false));
        assertFalse(GalaxyWidgets.shouldBypassStalledExternalHeaderLoading(
                true, true, true, false, true, false, true, false, false));
        assertFalse(GalaxyWidgets.shouldBypassStalledExternalHeaderLoading(
                true, true, true, false, true, false, false, false, true));
        assertFalse(GalaxyWidgets.shouldBypassStalledExternalHeaderLoading(
                true, true, true, false, true, true, false, false, false));

        // Built-in non-external brands (GALAXY / LYNKCO / ZEEKR) preserve original header loading semantics
        assertFalse(GalaxyWidgets.shouldAdoptExternalReadingWhileHeaderLoading(
                false, true, true, false, false, false, false, false, 0L, ts));
        assertFalse(GalaxyWidgets.shouldBypassStalledExternalHeaderLoading(
                false, true, true, false, true, false, false, false, false));
    }

    @Test
    public void declaredRefreshViewHiddenByStalledSpinnerKeepsManualRefreshEnabledInsteadOfAutoPushToast() throws Exception {
        Path packPath = findRepoRoot().resolve("brand-packs/changan-v4.brandpack");
        BrandConfig changan = new BrandConfig(BrandPackStore.verified(Files.readAllBytes(packPath)));
        assertFalse(changan.refreshViews.isEmpty());

        // Changan has widget_bt_refresh hidden while widget_anim_refresh is stuck VISIBLE: manual refresh stays true
        assertTrue(PhoneCockpitCard.canManualRefreshOfficialCard(
                changan, false, true, false, false, true));
        assertTrue(PhoneCockpitCard.canManualRefreshOfficialCard(
                changan, false, false, false, false, true));

        // Truly refreshless auto-push cards (no refresh button and not header-loading) still disable manual spin
        assertFalse(PhoneCockpitCard.canManualRefreshOfficialCard(
                BrandConfig.GALAXY, false, true, false, false, false));
        // Read-only brands always return false
        Path feifanPath = findRepoRoot().resolve("brand-packs/feifan-v1.brandpack");
        BrandConfig feifan = new BrandConfig(BrandPackStore.verified(Files.readAllBytes(feifanPath)));
        assertFalse(PhoneCockpitCard.canManualRefreshOfficialCard(
                feifan, false, false, false, false, true));
    }
}
