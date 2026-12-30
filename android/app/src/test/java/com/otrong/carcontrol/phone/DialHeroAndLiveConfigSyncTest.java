package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Strictly Java 8 compatible unit tests covering:
 * 1) Single-channel pure-EV range sub-bar preservation under HeroMetric.ELEC_PCT (FB-261225-SZCJ).
 * 2) Dual-energy PHEV missing independent pure-EV/fuel sub-range fallback honesty and Studio hint (FB-261225-SZCJ).
 * 3) Live configPush vehicleName + bandDisplay payload serialization and 2048-byte budget safety (FB-261225-MZLX).
 */
public final class DialHeroAndLiveConfigSyncTest {

    private static File resolveBydBrandPackFile() {
        List<String> candidates = Arrays.asList(
                "../../brand-packs/byd-v2.brandpack",
                "../brand-packs/byd-v2.brandpack",
                "brand-packs/byd-v2.brandpack");
        for (int i = 0; i < candidates.size(); i++) {
            File file = new File(candidates.get(i));
            if (file.isFile()) {
                return file;
            }
        }
        throw new IllegalStateException("byd-v2.brandpack not found");
    }

    @Test
    public void singleChannelPureEvPreservesRangeSubBarWhenElecPctHeroSelected() throws Exception {
        BrandPack bydPack = BrandPackStore.verified(Files.readAllBytes(resolveBydBrandPackFile().toPath()));
        BrandConfig bydConfig = new BrandConfig(bydPack);

        // Single-range pure-EV widget state (tv_km=420, tv_elc_unit=82%, ry_oil GONE -> fuel fields null)
        VehicleStatus pureEvStatus = new VehicleStatus(
                Integer.valueOf(420),
                null,
                null,
                Integer.valueOf(82),
                null,
                "",
                1735140000000L,
                "12-26 01:18");

        WearDialConfig.BrandProfile elecPctProfile = new WearDialConfig.BrandProfile(
                WearDialConfig.CarMode.AUTO,
                WearDialConfig.HeroMetric.ELEC_PCT,
                true,
                true,
                false,
                Collections.<String>emptyList(),
                Collections.<String>emptySet(),
                Collections.<String, String>emptyMap(),
                true);
        WearDialConfig.Snapshot dialSnapshot = new WearDialConfig.Snapshot(
                WearDialConfig.TextScale.MEDIUM,
                3L,
                elecPctProfile);

        // 1. Phone Cockpit: Hero displays 82% ("当前电量") and sub-bar preserves "420 km" instead of repeating "82%"
        PhoneCockpitCard.Model cockpit = PhoneCockpitCard.compileModel(
                bydConfig,
                "海豹 EV",
                "",
                pureEvStatus,
                dialSnapshot,
                Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                true,
                false,
                true);
        assertEquals("82", cockpit.heroNumber());
        assertEquals("%", cockpit.heroUnit());
        assertEquals("当前电量", cockpit.heroCaption());
        assertEquals(1, cockpit.energyBars().size());
        assertEquals("纯电", cockpit.energyBars().get(0).kindLabel());
        assertEquals("420 km", cockpit.energyBars().get(0).valueLabel());
        assertEquals(82, cockpit.energyBars().get(0).percent());

        // 2. Wearable wire payload: dial.evKm carries 420 while vehicle.totalKm is stripped for zero-upgrade % hero
        JSONObject rawJson = pureEvStatus.json();
        JSONObject dialJson = dialSnapshot.toDialJson(rawJson, 4);
        assertEquals(420, dialJson.getInt("evKm"));
        JSONObject compiledVehicle = WearDialConfig.compileVehicleJson(rawJson, elecPctProfile);
        assertFalse(compiledVehicle.has("totalKm"));
        assertEquals(82, compiledVehicle.getInt("electricPercent"));

        // Pure-EV does not trigger dual-energy missing sub-range fallback hint
        assertEquals("", WearDialStudioModel.describeHeroMetricHint(
                WearDialConfig.HeroMetric.ELEC_KM, pureEvStatus, "比亚迪", VehicleType.CAR));
        assertEquals("", WearDialStudioModel.describeHeroMetricHint(
                WearDialConfig.HeroMetric.ELEC_PCT, pureEvStatus, "比亚迪", VehicleType.CAR));
    }

    @Test
    public void dualEnergyPhevWithoutSubRangeKmExplainsCombinedFallbackWithoutFabricatingEvKm() throws Exception {
        BrandPack bydPack = BrandPackStore.verified(Files.readAllBytes(resolveBydBrandPackFile().toPath()));
        BrandConfig bydConfig = new BrandConfig(bydPack);

        // Exact FB-261225-SZCJ BYD DM-i snapshot shape: tv_km=1045 (combined), EV=46%, Oil=72%, no electricKm/fuelKm
        VehicleStatus dmiStatus = new VehicleStatus(
                Integer.valueOf(1045),
                null,
                null,
                Integer.valueOf(46),
                Integer.valueOf(72),
                "充电剩余3小时16分钟",
                1735140000000L,
                "12-26 01:18");

        WearDialConfig.BrandProfile elecKmProfile = new WearDialConfig.BrandProfile(
                WearDialConfig.CarMode.AUTO,
                WearDialConfig.HeroMetric.ELEC_KM,
                true,
                true,
                false,
                Collections.<String>emptyList(),
                Collections.<String>emptySet(),
                Collections.<String, String>emptyMap(),
                true);
        WearDialConfig.Snapshot elecKmSnapshot = new WearDialConfig.Snapshot(
                WearDialConfig.TextScale.MEDIUM,
                4L,
                elecKmProfile);

        // Must never mislabel combined 1045 km as pure-electric range
        VehicleStatus normalizedForElecPct = WearDialConfig.normalizeStatusForHero(
                dmiStatus, WearDialConfig.HeroMetric.ELEC_PCT, VehicleType.CAR);
        assertNull(normalizedForElecPct.electricKm());

        WearDialConfig.Snapshot elecPctSnapshot = new WearDialConfig.Snapshot(
                WearDialConfig.TextScale.MEDIUM,
                5L,
                new WearDialConfig.BrandProfile(
                        WearDialConfig.CarMode.AUTO,
                        WearDialConfig.HeroMetric.ELEC_PCT,
                        true,
                        true,
                        false,
                        Collections.<String>emptyList(),
                        Collections.<String>emptySet(),
                        Collections.<String, String>emptyMap(),
                        true));
        JSONObject dmiDialJson = elecPctSnapshot.toDialJson(dmiStatus.json(), 4);
        assertFalse(dmiDialJson.has("evKm"));

        PhoneCockpitCard.Model dmiCockpit = PhoneCockpitCard.compileModel(
                bydConfig,
                "秦L DM-i",
                "",
                dmiStatus,
                elecKmSnapshot,
                Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                true,
                false,
                true);
        assertEquals("1045", dmiCockpit.heroNumber());
        assertEquals("综合续航", dmiCockpit.heroCaption());

        // Studio explains why 纯电 km / 燃油 km falls back to combined range on BYD DM-i and suggests 电量 %
        String evHint = WearDialStudioModel.describeHeroMetricHint(
                WearDialConfig.HeroMetric.ELEC_KM, dmiStatus, "比亚迪", VehicleType.CAR);
        assertTrue(evHint.contains("未开放独立纯电续航里程"));
        assertTrue(evHint.contains("综合续航"));
        assertTrue(evHint.contains("电量 %"));

        String fuelHint = WearDialStudioModel.describeHeroMetricHint(
                WearDialConfig.HeroMetric.FUEL_KM, dmiStatus, "比亚迪", VehicleType.CAR);
        assertTrue(fuelHint.contains("未开放独立燃油续航里程"));
        assertTrue(fuelHint.contains("综合续航"));

        // Selecting AUTO / TOTAL_KM / ELEC_PCT or PHEVs that DO expose electricKm/fuelKm shows no warning hint
        assertEquals("", WearDialStudioModel.describeHeroMetricHint(
                WearDialConfig.HeroMetric.AUTO, dmiStatus, "比亚迪", VehicleType.CAR));
        assertEquals("", WearDialStudioModel.describeHeroMetricHint(
                WearDialConfig.HeroMetric.ELEC_PCT, dmiStatus, "比亚迪", VehicleType.CAR));

        VehicleStatus fullDualPhev = new VehicleStatus(
                Integer.valueOf(1120),
                Integer.valueOf(145),
                Integer.valueOf(975),
                Integer.valueOf(80),
                Integer.valueOf(90),
                "已驻车",
                1735140000000L,
                "刚刚");
        assertEquals("", WearDialStudioModel.describeHeroMetricHint(
                WearDialConfig.HeroMetric.ELEC_KM, fullDualPhev, "吉利银河", VehicleType.CAR));
        assertEquals("", WearDialStudioModel.describeHeroMetricHint(
                WearDialConfig.HeroMetric.FUEL_KM, fullDualPhev, "吉利银河", VehicleType.CAR));
    }

    @Test
    public void configPushIncludesVehicleNameAndBandDisplayWithinWireBudget() throws Exception {
        JSONObject dial = new JSONObject().put("rev", 7).put("title", true).put("scale", "M");
        JSONObject bandDisplay = new JSONObject().put("twoPage", true).put("revision", 4);
        JSONObject theme = new JSONObject().put("themeId", "classic").put("mode", "schedule");

        String wire = new WearConfig(
                BandMessage.TRIGGER_DIALOG,
                true,
                dial,
                "LYNKCO",
                "领克",
                theme,
                bandDisplay,
                "veh_lynk08",
                "领克 08 EM-P")
                .encode(WearConfig.Target.VELA).text();
        assertTrue(wire.getBytes(StandardCharsets.UTF_8).length <= BandMessage.MAX_BYTES);

        JSONObject parsed = new JSONObject(wire);
        assertEquals("config", parsed.getString("type"));
        assertEquals("LYNKCO", parsed.getString("brand"));
        assertEquals("veh_lynk08", parsed.getString("vehicleId"));
        assertEquals("领克 08 EM-P", parsed.getString("vehicleName"));
        assertTrue(parsed.getJSONObject("bandDisplay").getBoolean("twoPage"));
        assertEquals(4, parsed.getJSONObject("bandDisplay").getInt("revision"));
        assertEquals(7, parsed.getJSONObject("dial").getInt("rev"));

        // Oversized theme gracefully drops theme while preserving bandDisplay, dial, and vehicleName <= 2048 B
        StringBuilder huge = new StringBuilder(2200);
        for (int i = 0; i < 220; i++) {
            huge.append("0123456789");
        }
        JSONObject oversizedTheme = new JSONObject().put("themeId", "classic").put("blob", huge.toString());
        String trimmedWire = new WearConfig(
                BandMessage.TRIGGER_LONG_PRESS,
                false,
                dial,
                "LYNKCO",
                "领克",
                oversizedTheme,
                bandDisplay,
                "veh_lynk08",
                "领克 08 EM-P")
                .encode(WearConfig.Target.VELA).text();
        assertTrue(trimmedWire.getBytes(StandardCharsets.UTF_8).length <= BandMessage.MAX_BYTES);
        JSONObject trimmedParsed = new JSONObject(trimmedWire);
        assertFalse(trimmedParsed.has("theme"));
        assertEquals("领克 08 EM-P", trimmedParsed.getString("vehicleName"));
        assertEquals(4, trimmedParsed.getJSONObject("bandDisplay").getInt("revision"));
    }
}
