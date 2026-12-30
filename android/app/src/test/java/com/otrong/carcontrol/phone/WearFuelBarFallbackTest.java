package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class WearFuelBarFallbackTest {

    @Test
    public void deepalFuelKmWithoutFuelPercentMatchesOuterRingGaugeAndKeepsPhoneCockpitTextClean() throws Exception {
        // Real Deepal L07 reading: electricKm=125, electricPercent=53, fuelKm=225, fuelPercent=null
        VehicleStatus deepalL07 = new VehicleStatus(
                null,
                Integer.valueOf(125),
                Integer.valueOf(225),
                Integer.valueOf(53),
                null,
                "站岗中",
                1_735_450_000_000L,
                "15:20");

        assertNull("Raw VehicleStatus.fuelPercent must stay null to avoid polluting ledger/text",
                deepalL07.fuelPercent());
        assertEquals(28, WearDialConfig.estimateFuelGaugePercent(225));
        assertEquals(0, WearDialConfig.estimateFuelGaugePercent(0));
        assertEquals(1, WearDialConfig.estimateFuelGaugePercent(3));
        assertEquals(100, WearDialConfig.estimateFuelGaugePercent(860));
        assertEquals(25, WearDialConfig.estimateElectricGaugePercent(125, false));
        assertEquals(45, WearDialConfig.estimateElectricGaugePercent(45, true));

        WearDialConfig.BrandProfile dualRingProfile = new WearDialConfig.BrandProfile(
                WearDialConfig.CarMode.AUTO,
                WearDialConfig.HeroMetric.AUTO,
                true,
                true,
                false,
                Collections.<String>emptyList(),
                Collections.<String>emptySet(),
                Collections.<String, String>emptyMap(),
                true,
                WearDialConfig.RingStyle.DUAL_SPLIT,
                WearDialConfig.RingMetric.DUAL_ENERGY,
                WearDialConfig.RoundLayout.CLASSIC_STACK);
        JSONObject rawJson = deepalL07.json();
        WearDialConfig.RingTelemetry ring = WearDialConfig.resolveRingTelemetry(
                rawJson, dualRingProfile, VehicleType.CAR);
        assertNotNull(ring);
        assertEquals(WearDialConfig.RingChannel.DUAL, ring.channel());
        assertEquals(53, ring.primaryPct());
        assertEquals("Outer ring right blue fuel arc and horizontal bar fallback share 28%",
                28, ring.secondaryPct());

        // Phone native cockpit card renders 28% estimated fuel progress track (1:1 with watch) while keeping text pure "225 km"
        PhoneCockpitCard.Model cockpit = PhoneCockpitCard.compileModel(
                BrandConfig.GALAXY,
                "深蓝L07",
                deepalL07,
                WearDialConfig.Snapshot.DEFAULT,
                Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                true,
                false,
                true);
        assertEquals("350", cockpit.heroNumber());
        assertEquals(2, cockpit.energyBars().size());
        assertTrue(cockpit.energyBars().get(0).hasPercent());
        assertTrue(cockpit.energyBars().get(0).hasTrack());
        assertEquals(53, cockpit.energyBars().get(0).trackPercent());
        assertEquals("225 km", cockpit.energyBars().get(1).valueLabel());
        assertFalse("Exact fuelPercent remains absent so rear-screen/text never fabricates 28%",
                cockpit.energyBars().get(1).hasPercent());
        assertTrue("Phone cockpit fuel track must render proportional 28% fill matching watch #616",
                cockpit.energyBars().get(1).hasTrack());
        assertEquals(28, cockpit.energyBars().get(1).trackPercent());
    }
}
