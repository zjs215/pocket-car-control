package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Regression suite for FB-261225-86UA: when a pure-fuel 4-wheel car bound to a single-channel
 * shared-energy widget selects {@link WearDialConfig.HeroMetric#FUEL_KM}, both Phone Native Cockpit
 * and Wearable wire telemetry must display fuel range ("燃油续航") and fuel tank percentage ("燃油" /
 * {@code fuelPercent}) rather than mislabeling the single energy slot as electric ("纯电续航" /
 * {@code electricPercent}), while preserving dual-energy PHEV/EREV and two-wheeler behavior.
 *
 * <p>Strictly maintains Java 8 API compatibility.
 */
public final class FuelHeroSingleChannelDisplayTest {

    @Test
    public void singleChannelPureFuelVehicleWithFuelHeroRendersFuelCaptionAndFuelBarAcrossPhoneAndWear()
            throws Exception {
        long now = 1_735_120_000_000L;
        WearDialConfig.BrandProfile fuelProfile = new WearDialConfig.BrandProfile(
                WearDialConfig.CarMode.AUTO,
                WearDialConfig.HeroMetric.FUEL_KM,
                true,
                true,
                false,
                Collections.<String>emptyList(),
                Collections.<String>emptySet(),
                Collections.<String, String>emptyMap());
        WearDialConfig.Snapshot fuelDial = new WearDialConfig.Snapshot(
                WearDialConfig.TextScale.MEDIUM, 1L, fuelProfile);
        Map<CarAction, BrandAdapter.Control> noControls = Collections.emptyMap();

        // 1. Single-slot shared-energy widget on pure-ICE vehicle: totalKm=520, electricPercent=68, dedicated fuel fields null.
        VehicleStatus singleSlotFuel = new VehicleStatus(
                Integer.valueOf(520), null, null, Integer.valueOf(68), null,
                "已锁车 · 车窗已关", now, "16:34");
        PhoneCockpitCard.Model phoneModel = PhoneCockpitCard.compileModel(
                BrandConfig.GEELY, "星越L", singleSlotFuel, fuelDial, noControls, true, false, true);

        assertEquals("520", phoneModel.heroNumber());
        assertEquals("km", phoneModel.heroUnit());
        assertEquals("燃油续航", phoneModel.heroCaption());
        assertEquals(1, phoneModel.energyBars().size());
        PhoneCockpitCard.EnergyBarModel bar = phoneModel.energyBars().get(0);
        assertEquals("燃油", bar.kindLabel());
        assertEquals("68%", bar.valueLabel());
        assertEquals(68, bar.percent());
        assertTrue(bar.fuel());

        JSONObject wearReply = BandMessage.reply("fuel_1", "ready", "ok")
                .put("brand", "GEELY")
                .put("vehicle", singleSlotFuel.json());
        WearDialConfig.applyToWireReply(BrandConfig.GEELY, fuelDial, wearReply, false);
        JSONObject compiledWearVehicle = wearReply.getJSONObject("vehicle");
        assertEquals(520, compiledWearVehicle.getInt("totalKm"));
        assertEquals(68, compiledWearVehicle.getInt("fuelPercent"));
        assertFalse(compiledWearVehicle.has("electricPercent"));
        assertFalse(compiledWearVehicle.has("electricKm"));
        assertEquals("fuel_km", wearReply.getJSONObject("dial").getString("hero"));

        // 2. Single-range widget mapped via primary electric km field (totalKm=null, electricKm=480, no percentages).
        VehicleStatus singleRangeOnly = new VehicleStatus(
                null, Integer.valueOf(480), null, null, null,
                "已锁车", now, "16:35");
        PhoneCockpitCard.Model rangeOnlyModel = PhoneCockpitCard.compileModel(
                BrandConfig.GEELY, "博越L", singleRangeOnly, fuelDial, noControls, true, false, true);
        assertEquals("480", rangeOnlyModel.heroNumber());
        assertEquals("km", rangeOnlyModel.heroUnit());
        assertEquals("燃油续航", rangeOnlyModel.heroCaption());
        assertTrue(rangeOnlyModel.energyBars().isEmpty());

        JSONObject compiledRangeOnly = WearDialConfig.compileVehicleJson(singleRangeOnly.json(), fuelProfile);
        assertEquals(480, compiledRangeOnly.getInt("totalKm"));
        assertFalse(compiledRangeOnly.has("electricKm"));
        assertFalse(compiledRangeOnly.has("electricPercent"));

        // 3. Dual-energy PHEV/EREV with dedicated fuelKm/fuelPercent preserves both electric and fuel channels intact.
        VehicleStatus phevStatus = new VehicleStatus(
                Integer.valueOf(960), Integer.valueOf(145), Integer.valueOf(815),
                Integer.valueOf(85), Integer.valueOf(70), "已锁车", now, "16:36");
        PhoneCockpitCard.Model phevModel = PhoneCockpitCard.compileModel(
                BrandConfig.GALAXY, "银河L7", phevStatus, fuelDial, noControls, true, false, true);
        assertEquals("815", phevModel.heroNumber());
        assertEquals("燃油续航", phevModel.heroCaption());
        assertEquals(2, phevModel.energyBars().size());
        assertEquals("纯电", phevModel.energyBars().get(0).kindLabel());
        assertFalse(phevModel.energyBars().get(0).fuel());
        assertEquals("燃油", phevModel.energyBars().get(1).kindLabel());
        assertTrue(phevModel.energyBars().get(1).fuel());

        JSONObject compiledPhev = WearDialConfig.compileVehicleJson(phevStatus.json(), fuelProfile);
        assertEquals(815, compiledPhev.getInt("totalKm"));
        assertEquals(145, compiledPhev.getInt("electricKm"));
        assertEquals(85, compiledPhev.getInt("electricPercent"));
        assertEquals(815, compiledPhev.getInt("fuelKm"));
        assertEquals(70, compiledPhev.getInt("fuelPercent"));
    }
}
