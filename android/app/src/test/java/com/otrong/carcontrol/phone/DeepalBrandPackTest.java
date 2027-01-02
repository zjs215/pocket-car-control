package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class DeepalBrandPackTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void windowArtIsOnlyDisplayEvidenceAndBusyMasksIt() throws Exception {
        BrandPack pack = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("deepal-v4.brandpack")));
        var action = CarAction.WINDOW_TOGGLE;
        var neutral = new WidgetIcons.Match(action, "");
        for (String prefix : List.of("", "night_", "follow_system_")) {
            String name = prefix + "icon_widget_car_window";
            var closed = WidgetIcons.ownerDisplayMatch(pack.id(), name, pack.ownerButtons().icons().get(name));
            var open = WidgetIcons.ownerDisplayMatch(pack.id(), name + "_open", pack.ownerButtons().icons().get(name + "_open"));
            assertEquals("on", open.variantLabel());
            assertEquals("off", closed.variantLabel());
            assertEquals("", WidgetIcons.mergeExactMatch(open, closed).variantLabel());
            assertNull(WidgetIcons.mergeExactMatch(open, new WidgetIcons.Match(CarAction.FIND, "")));
            assertEquals("", WidgetIcons.ownerDisplayMatch("OTHER", name, neutral).variantLabel());
            for (var m : List.of(closed, open, neutral)) {
                assertNull(m.direction());
                assertEquals(action, m.action());
                var control = new BrandAdapter.Control(null, "", m.variantLabel(), "切换车窗", null, true);
                assertNull(control.wearDirection());
                JSONObject wire = new JSONObject();
                GarageApp.putControlDisplay(wire, null, Map.of(action, control), false, Set.of(), true);
                if (m.variantLabel().isEmpty()) assertTrue(!wire.has("controlStates"));
                else assertEquals(m.variantLabel(), wire.getJSONObject("controlStates").getString(action.id));
                GarageApp.putControlDisplay(wire, null, Map.of(action, control), false, Set.of(action), true);
                assertEquals("loading", wire.getJSONObject("controlStates").getString(action.id));
            }
        }
    }

    @Test public void scaledArtworkKeepsOnlyAnUnambiguousWindowDisplayStateOnHuawei() throws Exception {
        var action = CarAction.WINDOW_TOGGLE;
        var neutral = new WidgetIcons.Match(action, "");
        var on = WidgetIcons.ownerDisplayMatch("DEEPAL", "night_icon_widget_car_window_open", neutral);
        var off = WidgetIcons.ownerDisplayMatch("DEEPAL", "night_icon_widget_car_window", neutral);
        int[] active = new int[48 * 48], inactive = new int[active.length];
        java.util.Arrays.fill(active, 0xff2488e0);
        java.util.Arrays.fill(inactive, 0xff41464b);
        var onRef = Map.entry(on, active);
        var offRef = Map.entry(off, inactive);
        for (boolean enabled : List.of(true, false)) {
            int[] sample = (enabled ? active : inactive).clone();
            for (int i = 0; i < sample.length; i += 3) sample[i] += 0x020202;
            for (var refs : List.of(List.of(onRef, offRef), List.of(offRef, onRef))) {
                var match = WidgetIcons.nearMatchForPixels(sample, refs);
                assertEquals(enabled ? "on" : "off", match.variantLabel());
                assertNull(match.direction());
                var control = new BrandAdapter.Control(null, "", match.variantLabel(), "切换车窗", null, true);
                var wire = new JSONObject().put("status", "ready").put("actionIcons", new JSONObject());
                GarageApp.putControlDisplay(wire, null, Map.of(action, control), false, Set.of(), true);
                GarageApp.applyHuaweiStateFields(wire, new JSONObject());
                assertTrue(!wire.has("actionIcons"));
                assertEquals(enabled ? "on" : "off", wire.getJSONObject("controlStates").getString(action.id));
                assertNull(control.wearDirection());
            }
        }
        // No state from just one reference, from conflicting variants or from a generic blue icon.
        assertEquals("", WidgetIcons.nearMatchForPixels(active, List.of(onRef)).variantLabel());
        assertEquals("", WidgetIcons.nearMatchForPixels(active,
                List.of(onRef, Map.entry(off, active))).variantLabel());
        assertEquals("", WidgetIcons.nearMatchForPixels(active,
                List.of(offRef, onRef, Map.entry(neutral, active))).variantLabel());
        int[] ambiguous = active.clone();
        for (int i = 0; i < ambiguous.length; ++i) ambiguous[i] += 0x020202;
        assertEquals("", WidgetIcons.nearMatchForPixels(active,
                List.of(onRef, Map.entry(off, ambiguous))).variantLabel());
        assertNull(WidgetIcons.nearMatchForPixels(new int[active.length], List.of(offRef, onRef)));
    }

    @Test public void cachedIsNotAConfirmedUpdateAndMissingReplyIsNotSameTime() {
        assertTrue(!GarageApp.warnOnWearRefresh("cached", GalaxyWidgets.RefreshEvidence.SAME_TIME));
        assertTrue(!GarageApp.warnOnWearRefresh("refreshed", GalaxyWidgets.RefreshEvidence.OTHER));
        assertTrue(GarageApp.warnOnWearRefresh("cached", GalaxyWidgets.RefreshEvidence.NO_REPLY));
        assertTrue(GarageApp.warnOnWearRefresh("blocked", GalaxyWidgets.RefreshEvidence.SAME_TIME));
        assertTrue(GarageApp.warnOnWearRefresh("cached", GalaxyWidgets.RefreshEvidence.INCONCLUSIVE));
    }

    @Test public void deepalV4MapsTrunkSentryAndFlashOnlyFindWhileKeepingV2AndV3Compatible() throws Exception {
        BrandPack v2 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("deepal-v2.brandpack")));
        BrandPack v3 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("deepal-v3.brandpack")));
        BrandPack v4 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("deepal-v4.brandpack")));

        assertEquals(2, v2.version());
        assertEquals(3, v3.version());
        assertEquals(4, v4.version());
        assertEquals("deepal.com.cn.app", v4.packageName());
        assertEquals("1.10.7", v4.officialVersionName());
        assertEquals(1919L, v4.officialVersion());
        assertEquals(182, v4.minPhoneVersionCode());

        Map<String, WidgetIcons.Match> icons = v4.ownerButtons().icons();
        for (String name : List.of("icon_widget_car_trunk", "night_icon_widget_car_trunk", "follow_system_icon_widget_car_trunk")) {
            assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN), icons.get(name));
        }
        for (String name : List.of("icon_widget_car_trunk_open", "night_icon_widget_car_trunk_open", "follow_system_icon_widget_car_trunk_open")) {
            assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE), icons.get(name));
        }
        for (String name : List.of("icon_widget_car_light_honking", "icon_widget_car_light",
                "icon_widget_car_light_open", "night_icon_widget_car_light_open", "follow_system_icon_widget_car_light_open")) {
            assertEquals(new WidgetIcons.Match(CarAction.FIND, ""), icons.get(name));
        }
        assertEquals(new WidgetIcons.Match(CarAction.SENTRY, "", ControlDirection.OPEN),
                icons.get("icon_widget_car_sentry_mode"));
        assertEquals(new WidgetIcons.Match(CarAction.SENTRY, "", ControlDirection.CLOSE),
                icons.get("icon_widget_car_sentry_mode_open"));

        assertNull(icons.get("icon_widget_sky_window_close"));
        assertNull(icons.get("icon_widget_car_no_key_drive"));
        assertNull(icons.get("icon_widget_car_shortcut"));

        assertEquals(List.of("车况", "车锁", "空调", "寻车", "切换车窗", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(v3));
        assertEquals(List.of("车况", "车锁", "空调", "后备箱", "寻车", "切换车窗", "哨兵模式", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(v4));
    }

    @Test public void readsPureEvChargingV2gAndMultiCandidateEnergyWhileRejectingPlaceholderTemplate() throws Exception {
        BrandPack v4 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("deepal-v4.brandpack")));
        long now = LocalDateTime.of(2026, 12, 20, 20, 23, 30).atZone(ZONE).toInstant().toEpochMilli();
        Set<String> ownerVisible = Set.of("rlLoginView");

        // 1. Real pure-EV Deepal L07 charging state: llWidgetPowerMileage is GONE, llWidgetCharge shows 92 %
        Map<String, String> chargingTexts = new HashMap<>();
        chargingTexts.put("tvWidgetChargePercent", "92");
        chargingTexts.put("tvWidgetChargePercentUnit", "%");
        chargingTexts.put("tvWidgetChargeTime", "充电中，需25分");
        chargingTexts.put("tvMainInfo", "站岗中");
        chargingTexts.put("tvWidgetTime", "20:23");
        Map<String, Integer> bars = new HashMap<>();
        bars.put("pbWidgetBattery", 92);

        VehicleStatus charging = v4.read(k -> chargingTexts.getOrDefault(k, ""), ownerVisible::contains,
                names -> names.stream().filter(bars::containsKey).map(bars::get).findFirst().orElse(null),
                now, ZONE, false);
        assertNull(charging.electricKm());
        assertNull(charging.fuelKm());
        assertEquals(Integer.valueOf(92), charging.electricPercent());
        assertEquals("站岗中 · 充电中，需25分", charging.motion());
        assertEquals("20:23", charging.updatedLabel());
        assertEquals("", v4.diagnoseEmpty(k -> chargingTexts.getOrDefault(k, ""), ownerVisible::contains,
                names -> names.stream().filter(bars::containsKey).map(bars::get).findFirst().orElse(null),
                now, ZONE, false));

        // 2. Charging fallback via visible battery progress bar when charge percent text is absent (including 0% SOC)
        chargingTexts.remove("tvWidgetChargePercent");
        bars.put("pbWidgetBattery", 0);
        VehicleStatus zeroCharging = v4.read(k -> chargingTexts.getOrDefault(k, ""), ownerVisible::contains,
                names -> names.stream().filter(bars::containsKey).map(bars::get).findFirst().orElse(null),
                now, ZONE, false);
        assertEquals(Integer.valueOf(0), zeroCharging.electricPercent());

        // 3. V2G / bar-only mode without km text still reads positive battery bar
        Map<String, String> v2gTexts = Map.of("tvMainInfo", "对外放电中", "tvWidgetTime", "20:23");
        Map<String, Integer> v2gBars = Map.of("pbWidgetBatteryV2G", 75);
        VehicleStatus v2g = v4.read(k -> v2gTexts.getOrDefault(k, ""), ownerVisible::contains,
                names -> names.stream().filter(v2gBars::containsKey).map(v2gBars::get).findFirst().orElse(null),
                now, ZONE, true);
        assertEquals(Integer.valueOf(75), v2g.electricPercent());

        // 4. Uninitialized default XML template ("--" mileage with default 0 progress bar) stays EMPTY with energy_empty diagnostic
        Map<String, String> templateTexts = Map.of(
                "tvWidgetPowerMileage", "--",
                "tvWidgetPowerMileageUnit", "km",
                "tvWidgetOilAmount", "--",
                "tvWidgetOilAmountUnit", "km",
                "tvWidgetTime", "20:23");
        Map<String, Integer> zeroBars = Map.of("pbWidgetBattery", 0);
        assertEquals(VehicleStatus.EMPTY, v4.read(k -> templateTexts.getOrDefault(k, ""), ownerVisible::contains,
                names -> names.stream().filter(zeroBars::containsKey).map(zeroBars::get).findFirst().orElse(null),
                now, ZONE, true));
        assertEquals("energy_empty", v4.diagnoseEmpty(k -> templateTexts.getOrDefault(k, ""), ownerVisible::contains,
                names -> names.stream().filter(zeroBars::containsKey).map(zeroBars::get).findFirst().orElse(null),
                now, ZONE, true));
        assertEquals("widget_loading", v4.diagnoseEmpty(k -> chargingTexts.getOrDefault(k, ""),
                Set.of("rlLoginView", "pbWidgetProgress")::contains,
                names -> 92, now, ZONE, true));

        // 5. Explicit multi-candidate array schema for battery & ownerLayout.batteryUnit
        String raw = new String(Files.readAllBytes(brandPacks().resolve("deepal.json")), StandardCharsets.UTF_8);
        JSONObject multiJson = new JSONObject(raw);
        multiJson.getJSONObject("fields").put("battery",
                new JSONArray().put("tvWidgetPowerPercent").put("tvCustomChargePercent"));
        multiJson.getJSONObject("ownerLayout").put("batteryUnit",
                new JSONArray().put("tvWidgetPowerPercentUnit").put("tvCustomChargePercentUnit"));
        BrandPack multiPack = BrandPack.parse(multiJson);
        assertEquals("tvWidgetPowerPercent", multiPack.battery());
        assertEquals(List.of("tvWidgetPowerPercent", "tvCustomChargePercent"), multiPack.batteries());
        assertEquals(List.of("tvWidgetPowerPercentUnit", "tvCustomChargePercentUnit"),
                multiPack.owner().batteryUnits());
        Map<String, String> customCharge = Map.of(
                "tvCustomChargePercent", "88",
                "tvCustomChargePercentUnit", "%",
                "tvWidgetTime", "20:23");
        VehicleStatus multiReading = multiPack.read(k -> customCharge.getOrDefault(k, ""), ownerVisible::contains,
                names -> null, now, ZONE, true);
        assertEquals(Integer.valueOf(88), multiReading.electricPercent());
    }

    @Test public void ownerButtonsRejectUnpairedOptionalStatesAndUnknownKeys() throws Exception {
        String raw = new String(Files.readAllBytes(brandPacks().resolve("deepal.json")), StandardCharsets.UTF_8);

        JSONObject unpairedTrunk = new JSONObject(raw);
        unpairedTrunk.getJSONObject("ownerButtons").getJSONObject("icons").remove("trunkOn");
        assertThrows(JSONException.class, () -> BrandPack.parse(unpairedTrunk));

        JSONObject unpairedSentry = new JSONObject(raw);
        unpairedSentry.getJSONObject("ownerButtons").getJSONObject("icons").remove("sentryOff");
        assertThrows(JSONException.class, () -> BrandPack.parse(unpairedSentry));

        JSONObject unknownKey = new JSONObject(raw);
        unknownKey.getJSONObject("ownerButtons").getJSONObject("icons")
                .put("skyWindowOff", new org.json.JSONArray().put("icon_widget_sky_window_close"));
        assertThrows(JSONException.class, () -> BrandPack.parse(unknownKey));
    }

    @Test public void deepalVoiceSupportsTrunkAndSentryAlongsideExistingCommands() throws Exception {
        BrandConfig deepal = new BrandConfig(BrandPackStore.verified(
                Files.readAllBytes(brandPacks().resolve("deepal-v4.brandpack"))));
        assertEquals(9, MiHomeVoice.commands(deepal.namespace).length);

        MiHomeVoice voice = new MiHomeVoice();
        var trunk = voice.parse(deepal, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "t1", 10_000L, "DEEPAL_EXTERNAL:TRUNK", null, null));
        assertNotNull(trunk);
        assertEquals(CarAction.TRUNK, trunk.action());
        assertNull(trunk.direction());
        assertEquals(ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL, ActionRouter.classifyVoice(trunk, deepal));

        var sentry = voice.parse(deepal, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "s1", 10_000L, "DEEPAL_EXTERNAL:SENTRY", null, null));
        assertNotNull(sentry);
        assertEquals(CarAction.SENTRY, sentry.action());
        assertNull(sentry.direction());
        assertEquals(ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL, ActionRouter.classifyVoice(sentry, deepal));

        assertTrue(deepal.externalControl());
    }

    @Test public void toleratesUpToFiveMinuteCloudClockAheadWithoutRollingBackToYesterday() throws Exception {
        BrandPack v4 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("deepal-v4.brandpack")));
        Set<String> ownerVisible = Set.of("rlLoginView");
        // Phone time 11:34:30 while Deepal T-Box cloud clock reports 11:37 (+2m30s ahead, within 5m tolerance)
        long phoneNow = LocalDateTime.of(2026, 12, 22, 11, 34, 30).atZone(ZONE).toInstant().toEpochMilli();
        Map<String, String> texts = Map.of(
                "tvWidgetPowerMileage", "434",
                "tvWidgetPowerMileageUnit", "km",
                "tvWidgetPowerPercent", "96",
                "tvWidgetPowerPercentUnit", "%",
                "tvWidgetTime", "11:37");
        Map<String, Integer> bars = Map.of("pbWidgetBattery", 96);

        VehicleStatus fresh = v4.read(k -> texts.getOrDefault(k, ""), ownerVisible::contains,
                names -> names.stream().filter(bars::containsKey).map(bars::get).findFirst().orElse(null),
                phoneNow, ZONE, true);
        assertEquals(Integer.valueOf(434), fresh.electricKm());
        assertEquals(Integer.valueOf(96), fresh.electricPercent());
        assertEquals(phoneNow, fresh.updatedAt());

        // Genuine yesterday evening timestamp (20:23 when phone is 11:34, >5m ahead) still rolls back 1 day
        Map<String, String> yesterdayTexts = Map.of(
                "tvWidgetPowerMileage", "434",
                "tvWidgetPowerMileageUnit", "km",
                "tvWidgetPowerPercent", "96",
                "tvWidgetPowerPercentUnit", "%",
                "tvWidgetTime", "20:23");
        VehicleStatus yesterday = v4.read(k -> yesterdayTexts.getOrDefault(k, ""), ownerVisible::contains,
                names -> names.stream().filter(bars::containsKey).map(bars::get).findFirst().orElse(null),
                phoneNow, ZONE, true);
        long expectedYesterday = LocalDateTime.of(2026, 12, 21, 20, 23, 0).atZone(ZONE).toInstant().toEpochMilli();
        assertEquals(expectedYesterday, yesterday.updatedAt());
    }
}
