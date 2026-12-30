package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class WearDialConfigTest {

    @Test
    public void outgoingEditsAndFrameTrimmingDoNotChangeTheSourceReadingOrLabels() throws Exception {
        JSONObject parking = new JSONObject().put("spot", "B2").put("note", "🚗".repeat(600));
        JSONArray history = new JSONArray().put(JSONObject.NULL)
                .put(new JSONObject().put("at", 9_007_199_254_740_993L));
        JSONObject vehicle = new JSONObject().put("totalKm", 401).put("parking", parking)
                .put("history", history);
        JSONObject labels = new JSONObject().put("lock", "门锁");
        JSONObject reply = BandMessage.reply("vehicle_copy", "ready", "")
                .put("vehicle", vehicle).put("controlLabels", labels)
                .put("mapped", new JSONArray(List.of("lock", "find")))
                .put("available", new JSONArray(List.of("find", "find", "unmapped", "lock")));

        WearDialConfig.applyToWireReply(BrandConfig.GALAXY, WearDialConfig.Snapshot.DEFAULT, reply, false);
        JSONArray encodedHistory = reply.getJSONObject("vehicle").getJSONArray("history");
        assertTrue(encodedHistory.isNull(0));
        assertEquals(9_007_199_254_740_993L, encodedHistory.getJSONObject(1).getLong("at"));
        encodedHistory.getJSONObject(1).remove("at");
        reply.getJSONObject("controlLabels").put("lock", "门");
        String result = BandMessage.encodeReply("vehicle_copy", () -> reply, error -> fail(error.toString())).text();
        JSONObject encoded = new JSONObject(result);
        assertFalse(encoded.getJSONObject("vehicle").getJSONObject("parking").has("note"));
        assertEquals(encoded.getJSONArray("mapped").toString(), encoded.getJSONArray("available").toString());
        assertEquals(2, encoded.getJSONArray("available").length());
        assertEquals("门锁", labels.getString("lock"));
        assertTrue(parking.has("note"));
        assertTrue(history.getJSONObject(1).has("at"));
    }

    @Test
    public void persistsGlobalScaleAndBrandIsolatedProfilesAcrossBrandSwitches() {
        InMemoryPrefs store = new InMemoryPrefs();
        SharedPreferences prefs = store.asSharedPreferences();
        WearDialConfig config = new WearDialConfig(prefs);

        assertEquals(WearDialConfig.Snapshot.DEFAULT, config.load("GALAXY"));
        assertEquals("自定义穿戴表盘 · 默认", config.load("GALAXY").buttonSummaryLabel());
        assertFalse(WearDialConfig.hasSavedBrandConfig(prefs, "GALAXY"));

        WearDialConfig.BrandProfile galaxyProfile = new WearDialConfig.BrandProfile(
                WearDialConfig.CarMode.OFF,
                WearDialConfig.HeroMetric.ELEC_KM,
                true,
                true,
                true,
                List.of("climate", "lock", "trunk"),
                Set.of("window_vent"),
                Map.of("climate", "极速降温", "trunk", "尾门"));
        WearDialConfig.Snapshot savedGalaxy = config.save("GALAXY", WearDialConfig.TextScale.LARGE, galaxyProfile);
        assertEquals(1L, savedGalaxy.revision());
        assertEquals(WearDialConfig.TextScale.LARGE, savedGalaxy.textScale());
        assertTrue(WearDialConfig.hasSavedBrandConfig(prefs, "GALAXY"));
        assertTrue(BrandProfileStore.hasSavedProfile(prefs, null, BrandConfig.GALAXY));
        assertTrue(savedGalaxy.buttonSummaryLabel().contains("无车图"));
        assertTrue(savedGalaxy.buttonSummaryLabel().contains("大字 L"));

        // Another brand (ZEEKR) keeps its own independent default profile while sharing watch textScale
        WearDialConfig.Snapshot zeekrSnap = config.load("ZEEKR");
        assertEquals(WearDialConfig.TextScale.LARGE, zeekrSnap.textScale());
        assertEquals(WearDialConfig.BrandProfile.DEFAULT, zeekrSnap.brandProfile());

        // Switching brands in BrandProfileStore preserves GALAXY's dial profile untouched
        ModuleSettings modules = new ModuleSettings(prefs);
        modules.selectBrand(BrandConfig.GALAXY, false);
        BrandProfileStore.switchBrand(prefs, null, modules, BrandConfig.GALAXY, BrandConfig.ZEEKR);
        BrandProfileStore.switchBrand(prefs, null, modules, BrandConfig.ZEEKR, BrandConfig.GALAXY);
        assertEquals(galaxyProfile, config.load("GALAXY").brandProfile());

        // Resetting restores default brand profile and removes brand pref key while advancing revision
        WearDialConfig.Snapshot reset = config.resetBrandAndGlobal("GALAXY");
        assertEquals(2L, reset.revision());
        assertTrue(reset.isDefault());
        assertFalse(WearDialConfig.hasSavedBrandConfig(prefs, "GALAXY"));
    }

    @Test
    public void carModeOffStripsCarImageChunksAndSetsNoCarImageOnLiveAndCachedReplies() throws Exception {
        WearDialConfig.Snapshot offSnap = new WearDialConfig.Snapshot(
                WearDialConfig.TextScale.LARGE,
                5L,
                new WearDialConfig.BrandProfile(
                        WearDialConfig.CarMode.OFF,
                        WearDialConfig.HeroMetric.AUTO,
                        true,
                        false,
                        true,
                        List.of(),
                        Set.of(),
                        Map.of()));

        JSONObject liveReply = BandMessage.reply("sts_1", "ready", "已读取手机车况")
                .put("brand", "GALAXY")
                .put("vehicleName", "银河 E5")
                .put("carImageHash", "img_hash_123")
                .put("carImageChunks", 6)
                .put("mapped", new JSONArray(List.of("lock", "climate", "trunk")))
                .put("available", new JSONArray(List.of("lock", "climate")))
                .put("vehicle", new JSONObject()
                        .put("totalKm", 530)
                        .put("electricPercent", 88)
                        .put("motion", "已驻车")
                        .put("updatedAt", 1700000000L));

        WearDialConfig.applyToWireReply(BrandConfig.GALAXY, offSnap, liveReply, false);
        assertFalse(liveReply.has("carImageHash"));
        assertFalse(liveReply.has("carImageChunks"));
        assertTrue(liveReply.getBoolean("noCarImage"));
        assertEquals("off", liveReply.getJSONObject("dial").getString("car"));
        assertEquals("L", liveReply.getJSONObject("dial").getString("scale"));
        assertFalse(liveReply.getJSONObject("dial").getBoolean("title"));
        assertEquals("min", liveReply.getJSONObject("dial").getString("meta"));
        assertEquals("", liveReply.getJSONObject("vehicle").getString("motion"));

        // Active alert motion ("车锁未关") must NEVER be suppressed by minimalMeta!
        JSONObject alertVehicle = new JSONObject().put("totalKm", 530).put("motion", "车锁未关");
        JSONObject compiledAlert = WearDialConfig.compileVehicleJson(alertVehicle, offSnap.brandProfile());
        assertEquals("车锁未关", compiledAlert.getString("motion"));
    }

    @Test
    public void compilesHeroMetricAndEnergyBarVisibilityForPureEvAndDualFuelHybrids() throws Exception {
        // 1. Pure EV choosing ELEC_PCT -> omits totalKm/electricKm for zero-watch-upgrade % hero while preserving dial.evKm
        JSONObject pureEv = new JSONObject()
                .put("totalKm", 420)
                .put("electricKm", 420)
                .put("electricPercent", 82)
                .put("updatedAt", 100L);
        WearDialConfig.Snapshot evPctSnap = new WearDialConfig.Snapshot(
                WearDialConfig.TextScale.MEDIUM,
                2L,
                new WearDialConfig.BrandProfile(
                        WearDialConfig.CarMode.AUTO,
                        WearDialConfig.HeroMetric.ELEC_PCT,
                        true,
                        true,
                        false,
                        List.of(),
                        Set.of(),
                        Map.of()));
        JSONObject evReply = BandMessage.reply("ev_1", "ready", "ok")
                .put("brand", "ZEEKR")
                .put("vehicle", pureEv);
        WearDialConfig.applyToWireReply(BrandConfig.ZEEKR, evPctSnap, evReply, false);
        JSONObject compiledEv = evReply.getJSONObject("vehicle");
        assertFalse(compiledEv.has("totalKm"));
        assertFalse(compiledEv.has("electricKm"));
        assertEquals(82, compiledEv.getInt("electricPercent"));
        assertEquals(420, evReply.getJSONObject("dial").getInt("evKm"));
        assertEquals("elec_pct", evReply.getJSONObject("dial").getString("hero"));

        // 2. PHEV choosing ELEC_KM / FUEL_KM / showEnergyBars=false
        JSONObject phev = new JSONObject()
                .put("totalKm", 960)
                .put("electricKm", 145)
                .put("electricPercent", 85)
                .put("fuelKm", 815)
                .put("fuelPercent", 70)
                .put("updatedAt", 200L);

        WearDialConfig.BrandProfile elecKmProfile = new WearDialConfig.BrandProfile(
                WearDialConfig.CarMode.AUTO, WearDialConfig.HeroMetric.ELEC_KM,
                true, true, false, List.of(), Set.of(), Map.of());
        JSONObject asElecKm = WearDialConfig.compileVehicleJson(phev, elecKmProfile);
        assertEquals(145, asElecKm.getInt("totalKm"));
        assertEquals(145, asElecKm.getInt("electricKm"));
        assertEquals(815, asElecKm.getInt("fuelKm"));

        // Deepal EREV / GWM PHEV omitting totalKm: AUTO and no-bars synthesize electricKm + fuelKm for legacy & modern wearables
        JSONObject deepalErev = new JSONObject()
                .put("electricKm", 85)
                .put("electricPercent", 27)
                .put("fuelKm", 620)
                .put("updatedAt", 300L);
        JSONObject deepalAuto = WearDialConfig.compileVehicleJson(deepalErev, WearDialConfig.BrandProfile.DEFAULT);
        assertEquals(705, deepalAuto.getInt("totalKm"));
        assertEquals(85, deepalAuto.getInt("electricKm"));
        assertEquals(620, deepalAuto.getInt("fuelKm"));

        WearDialConfig.BrandProfile autoNoBars = new WearDialConfig.BrandProfile(
                WearDialConfig.CarMode.AUTO, WearDialConfig.HeroMetric.AUTO,
                false, true, false, List.of(), Set.of(), Map.of());
        JSONObject deepalNoBars = WearDialConfig.compileVehicleJson(deepalErev, autoNoBars);
        assertEquals(705, deepalNoBars.getInt("totalKm"));
        assertFalse(deepalNoBars.has("electricKm"));
        assertFalse(deepalNoBars.has("fuelKm"));

        WearDialConfig.BrandProfile fuelKmNoBars = new WearDialConfig.BrandProfile(
                WearDialConfig.CarMode.AUTO, WearDialConfig.HeroMetric.FUEL_KM,
                false, true, false, List.of(), Set.of(), Map.of());
        JSONObject asFuelNoBars = WearDialConfig.compileVehicleJson(phev, fuelKmNoBars);
        assertEquals(815, asFuelNoBars.getInt("totalKm"));
        assertFalse(asFuelNoBars.has("electricKm"));
        assertFalse(asFuelNoBars.has("fuelKm"));
        assertFalse(asFuelNoBars.has("electricPercent"));
        assertFalse(asFuelNoBars.has("fuelPercent"));
    }

    @Test
    public void reordersHidesExpandsToFiveSlotsAndProtectsUnverifiedLynkSlots() throws Exception {
        // 5-slot external brand reordering + hiding + custom 4-char short labels
        WearDialConfig.BrandProfile customSlots = new WearDialConfig.BrandProfile(
                WearDialConfig.CarMode.AUTO,
                WearDialConfig.HeroMetric.AUTO,
                true,
                true,
                false,
                List.of("trunk", "li_frunk", "climate", "lock", "sentry", "find"),
                Set.of("find"),
                Map.of("trunk", "电尾门", "climate", "极速降温", "lock", "待验证"));
        assertEquals("电尾门", customSlots.customLabels().get("trunk"));
        assertEquals("极速降温", customSlots.customLabels().get("climate"));
        assertFalse("Reserved placeholder words must be stripped", customSlots.customLabels().containsKey("lock"));
        assertEquals("一二三四", WearDialConfig.normalizeCustomLabel(" 一二三四五六 "));
        assertEquals("", WearDialConfig.normalizeCustomLabel("功能2"));

        WearDialConfig.Snapshot snap5 = new WearDialConfig.Snapshot(WearDialConfig.TextScale.MEDIUM, 3L, customSlots);
        JSONObject extReply = BandMessage.reply("li_1", "ready", "ok")
                .put("brand", "LIXIANG")
                .put("mapped", new JSONArray(List.of("lock", "climate", "trunk", "find", "li_frunk", "sentry")))
                .put("available", new JSONArray(List.of("lock", "trunk", "find", "sentry")))
                .put("actionIcons", new JSONObject()
                        .put("lock", new JSONArray().put("h1").put(1))
                        .put("find", new JSONArray().put("h2").put(1)));
        WearDialConfig.applyToWireReply(null, snap5, extReply, false);

        assertEquals("[\"trunk\",\"li_frunk\",\"climate\",\"lock\",\"sentry\"]",
                extReply.getJSONArray("mapped").toString());
        assertEquals("[\"trunk\",\"lock\",\"sentry\"]",
                extReply.getJSONArray("available").toString());
        assertEquals(5, extReply.getJSONObject("dial").getInt("slots"));
        assertEquals("电尾门", extReply.getJSONObject("controlLabels").getString("trunk"));
        assertEquals("极速降温", extReply.getJSONObject("controlLabels").getString("climate"));
        assertTrue(extReply.getJSONObject("actionIcons").has("lock"));
        assertFalse("Hidden slot icon metadata should be pruned", extReply.getJSONObject("actionIcons").has("find"));

        // Safety guard: hiding ALL mapped actions keeps the first ordered slot so grid is never blank
        WearDialConfig.BrandProfile hideAll = new WearDialConfig.BrandProfile(
                WearDialConfig.CarMode.AUTO, WearDialConfig.HeroMetric.AUTO, true, true, false,
                List.of("climate", "lock"), Set.of("climate", "lock"), Map.of());
        assertEquals(List.of("climate"), WearDialConfig.reorderAndFilterMapped(
                new JSONArray(List.of("lock", "climate")), "GALAXY", hideAll));

        // Lynk safety guard: custom label applies ONLY to verified lynk_* slots, NEVER unverified/unknown slots
        WearDialConfig.Snapshot lynkSnap = new WearDialConfig.Snapshot(
                WearDialConfig.TextScale.MEDIUM,
                4L,
                new WearDialConfig.BrandProfile(
                        WearDialConfig.CarMode.AUTO, WearDialConfig.HeroMetric.AUTO, true, true, false,
                        List.of(), Set.of(),
                        Map.of("lynk_unlock", "主驾锁", "lynk_window", "透气", "lynk_ccqk", "尾门")));
        JSONObject lynkReply = BandMessage.reply("lk_1", "ready", "ok")
                .put("brand", "LYNKCO")
                .put("mapped", new JSONArray(List.of("lynk_unlock", "lynk_window", "lynk_ccqk")))
                .put("controlLabels", new JSONObject().put("lynk_unlock", "车锁").put("lynk_window", "车窗"))
                .put("controlStates", new JSONObject().put("lynk_unlock", "state_unknown").put("lynk_window", "unknown"));
        WearDialConfig.applyToWireReply(BrandConfig.LYNKCO, lynkSnap, lynkReply, false);
        JSONObject outLynkLabels = lynkReply.getJSONObject("controlLabels");
        assertEquals("主驾锁", outLynkLabels.getString("lynk_unlock"));
        assertEquals("车窗", outLynkLabels.getString("lynk_window"));
        assertFalse(outLynkLabels.has("lynk_ccqk"));
    }

    @Test
    public void configPushIncludesDialAndOversizedReplyShedsDialWithin2048ByteFrameBudget() throws Exception {
        WearDialConfig.Snapshot snap = WearDialConfig.Snapshot.DEFAULT.applyPreset(WearDialConfig.Preset.BIG_NUMERAL);
        JSONObject push = new JSONObject(new WearConfig(
                BandMessage.TRIGGER_LONG_PRESS, true, snap.toDialJson(null, 4), "", "", null, null, "", "")
                .encode(WearConfig.Target.WATCH).text());
        assertEquals("config", push.getString("type"));
        assertEquals("L", push.getJSONObject("dial").getString("scale"));
        assertEquals("off", push.getJSONObject("dial").getString("car"));
        assertTrue(push.toString().getBytes(StandardCharsets.UTF_8).length <= BandMessage.MAX_BYTES);

        JSONObject state = BandMessage.reply("big_001", "ready", "");
        int room = BandMessage.MAX_BYTES - state.toString().getBytes(StandardCharsets.UTF_8).length;
        state.put("message", "x".repeat(room));
        state.put("dial", snap.toDialJson(null, 4));
        String encoded = BandMessage.encodeReply("big_001", () -> state, err -> fail(err.toString())).text();
        assertTrue(encoded.getBytes(StandardCharsets.UTF_8).length <= BandMessage.MAX_BYTES);
        assertNull(new JSONObject(encoded).optJSONObject("dial"));
    }


    @Test
    public void persistsShowSettingsTogglePreservesAcrossPresetsAndSerializesToWireDialJson() throws Exception {
        InMemoryPrefs store = new InMemoryPrefs();
        WearDialConfig config = new WearDialConfig(store.asSharedPreferences());

        assertTrue(WearDialConfig.BrandProfile.DEFAULT.showSettings());
        WearDialConfig.BrandProfile hiddenSettings = WearDialConfig.BrandProfile.DEFAULT.withShowSettings(false);
        assertFalse(hiddenSettings.showSettings());
        assertFalse(hiddenSettings.isDefault());

        WearDialConfig.Snapshot saved = config.save("GALAXY", WearDialConfig.TextScale.MEDIUM, hiddenSettings);
        assertFalse(config.load("GALAXY").brandProfile().showSettings());
        assertTrue(saved.buttonSummaryLabel().contains("隐藏设置"));

        // Presets keep user's showSettings preference intact
        WearDialConfig.Snapshot afterPreset = saved.applyPreset(WearDialConfig.Preset.BIG_NUMERAL);
        assertFalse(afterPreset.brandProfile().showSettings());

        JSONObject dialJson = afterPreset.toDialJson(null, 4);
        assertFalse(dialJson.getBoolean("settings"));
        assertTrue(WearDialConfig.Snapshot.DEFAULT.toDialJson(null, 4).getBoolean("settings"));
    }

    private static final class InMemoryPrefs {
        private final Map<String, Object> data = new HashMap<>();

        SharedPreferences asSharedPreferences() {
            return (SharedPreferences) Proxy.newProxyInstance(
                    InMemoryPrefs.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "contains" -> data.containsKey(args[0]);
                        case "getAll" -> Map.copyOf(data);
                        case "getString" -> data.get(args[0]) instanceof String s ? s : args[1];
                        case "getBoolean" -> data.get(args[0]) instanceof Boolean b ? b : args[1];
                        case "getInt" -> data.get(args[0]) instanceof Integer i ? i : args[1];
                        case "getLong" -> data.get(args[0]) instanceof Long l ? l : args[1];
                        case "getFloat" -> data.get(args[0]) instanceof Float f ? f : args[1];
                        case "edit" -> editor();
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }

        private SharedPreferences.Editor editor() {
            Map<String, Object> staged = new HashMap<>();
            boolean[] clear = {false};
            return (SharedPreferences.Editor) Proxy.newProxyInstance(
                    InMemoryPrefs.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.Editor.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "putString", "putBoolean", "putInt", "putLong", "putFloat" -> {
                            staged.put((String) args[0], args[1]);
                            yield proxy;
                        }
                        case "remove" -> {
                            staged.put((String) args[0], null);
                            yield proxy;
                        }
                        case "clear" -> {
                            clear[0] = true;
                            staged.clear();
                            yield proxy;
                        }
                        case "apply", "commit" -> {
                            if (clear[0]) data.clear();
                            staged.forEach((k, v) -> {
                                if (v == null) data.remove(k);
                                else data.put(k, v);
                            });
                            yield Boolean.TRUE;
                        }
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }
}
