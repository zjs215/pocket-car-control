package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class CircularDialConfigAndStudioTest {

    @Test
    public void defaultProfileEmitsZeroCircularWireFieldsAndRoundTripsAllThreeOuterRingSchemes() throws Exception {
        InMemoryPrefs store = new InMemoryPrefs();
        SharedPreferences prefs = store.asSharedPreferences();
        WearDialConfig config = new WearDialConfig(prefs);

        // 1. Default profile keeps 100% zero wire overhead & zero behavior change
        WearDialConfig.Snapshot def = config.load("GALAXY");
        assertTrue(def.isDefault());
        assertEquals(WearDialConfig.RingStyle.NONE, def.brandProfile().ringStyle());
        assertEquals(WearDialConfig.RingMetric.AUTO, def.brandProfile().ringMetric());
        assertEquals(WearDialConfig.RoundLayout.CLASSIC_STACK, def.brandProfile().roundLayout());

        JSONObject rawEv = new JSONObject()
                .put("totalKm", 530)
                .put("electricKm", 530)
                .put("electricPercent", 84)
                .put("motion", "已驻车");
        JSONObject defDial = def.toDialJson(rawEv, 4);
        assertFalse("Default profile must not emit ring key", defDial.has("ring"));
        assertFalse("Default profile must not emit ringPct key", defDial.has("ringPct"));
        assertFalse("Default profile must not emit roundLayout key", defDial.has("roundLayout"));

        // 2. Legacy stored JSON without ring fields deserializes to NONE / AUTO / CLASSIC_STACK
        WearDialConfig.BrandProfile legacy = WearDialConfig.BrandProfile.fromJson(
                "{\"car\":\"auto\",\"hero\":\"auto\",\"bars\":true,\"title\":true,\"meta\":\"full\",\"settings\":true}");
        assertTrue(legacy.isDefault());

        // 3. Scheme A (STAR_RING: 270° Star Ring + Cockpit Card), Scheme B (DUAL_ORBIT), Scheme C (CHRONO_TICKS)
        WearDialConfig.Snapshot starSnap = def.applyPreset(WearDialConfig.Preset.STAR_RING);
        assertEquals(WearDialConfig.RingStyle.ARC_270, starSnap.brandProfile().ringStyle());
        assertEquals(WearDialConfig.RoundLayout.COCKPIT_CARD, starSnap.brandProfile().roundLayout());
        assertFalse(starSnap.brandProfile().showEnergyBars());
        assertTrue(starSnap.buttonSummaryLabel().contains("270°星环"));

        config.save("GALAXY", starSnap.textScale(), starSnap.brandProfile());
        WearDialConfig.Snapshot reloaded = config.load("GALAXY");
        assertEquals(WearDialConfig.RingStyle.ARC_270, reloaded.brandProfile().ringStyle());
        assertEquals(WearDialConfig.RoundLayout.COCKPIT_CARD, reloaded.brandProfile().roundLayout());

        WearDialConfig.Snapshot dualSnap = starSnap.applyPreset(WearDialConfig.Preset.DUAL_ORBIT);
        assertEquals(WearDialConfig.RingStyle.DUAL_SPLIT, dualSnap.brandProfile().ringStyle());
        assertEquals(WearDialConfig.RingMetric.DUAL_ENERGY, dualSnap.brandProfile().ringMetric());
        assertEquals(WearDialConfig.RoundLayout.CHRONO_NUMERAL, dualSnap.brandProfile().roundLayout());

        WearDialConfig.Snapshot ticksSnap = dualSnap.applyPreset(WearDialConfig.Preset.CHRONO_TICKS);
        assertEquals(WearDialConfig.RingStyle.TICKS_360, ticksSnap.brandProfile().ringStyle());
        assertEquals(WearDialConfig.RoundLayout.ORBITAL_DOCK, ticksSnap.brandProfile().roundLayout());
        assertEquals(WearDialConfig.CarMode.OFF, ticksSnap.brandProfile().carMode());
        assertEquals(WearDialConfig.TextScale.LARGE, ticksSnap.textScale());
    }

    @Test
    public void precomputesWireRingTelemetryBeforeEnergyBarStrippingAndStaysWithin2048ByteBudget() throws Exception {
        // EREV / PHEV with dual energy & bars=false (standard for outer-ring schemes)
        JSONObject phevVehicle = new JSONObject()
                .put("totalKm", 980)
                .put("electricKm", 160)
                .put("electricPercent", 82)
                .put("fuelKm", 820)
                .put("fuelPercent", 64)
                .put("motion", "已驻车")
                .put("updatedAt", 1766900000L);

        WearDialConfig.Snapshot dualSnap = WearDialConfig.Snapshot.DEFAULT
                .applyPreset(WearDialConfig.Preset.DUAL_ORBIT);
        JSONObject reply = BandMessage.reply("sts_ring_1", "ready", "ok")
                .put("brand", "GALAXY")
                .put("vehicleName", "银河星耀8")
                .put("mapped", new JSONArray(Arrays.asList("lock", "climate", "window_vent", "trunk")))
                .put("vehicle", phevVehicle);

        WearDialConfig.applyToWireReply(BrandConfig.GALAXY, dualSnap, reply, false);

        // Legacy linear bar fields are stripped from vehicle because bars=false,
        // while pre-computed dual outer-ring percentages are preserved in dial!
        JSONObject outVehicle = reply.getJSONObject("vehicle");
        assertEquals(980, outVehicle.getInt("totalKm"));
        assertFalse(outVehicle.has("electricPercent"));
        assertFalse(outVehicle.has("fuelPercent"));

        JSONObject outDial = reply.getJSONObject("dial");
        assertEquals("dual_split", outDial.getString("ring"));
        assertEquals("dual_energy", outDial.getString("ringMetric"));
        assertEquals("chrono_numeral", outDial.getString("roundLayout"));
        assertEquals("dual", outDial.getString("ringCh"));
        assertEquals(82, outDial.getInt("ringPct"));
        assertEquals(64, outDial.getInt("ringSubPct"));
        assertEquals("normal", outDial.getString("ringState"));
        assertFalse(outDial.optBoolean("ringLow", false));
        assertFalse(outDial.optBoolean("ringSubLow", false));

        // Frame size stays well below BandMessage.MAX_BYTES (2048 bytes)
        assertTrue(reply.toString().getBytes(StandardCharsets.UTF_8).length <= BandMessage.MAX_BYTES);

        // Deepal-style EREV widget omitting fuelPercent while providing fuelKm=620 still computes dual ringSubPct
        // for graphic arc length, while explicitly flagging ringSubEst=true so wearables never print fake fuel % text
        JSONObject deepalNoFuelPct = new JSONObject()
                .put("electricKm", 110)
                .put("electricPercent", 58)
                .put("fuelKm", 620)
                .put("motion", "已驻车");
        WearDialConfig.RingTelemetry deepalRing = WearDialConfig.resolveRingTelemetry(
                deepalNoFuelPct, dualSnap.brandProfile(), VehicleType.CAR);
        assertNotNull(deepalRing);
        assertEquals(WearDialConfig.RingChannel.DUAL, deepalRing.channel());
        assertEquals(58, deepalRing.primaryPct());
        assertTrue(deepalRing.secondaryPct() >= 70 && deepalRing.secondaryPct() <= 85);
        assertFalse(deepalRing.primaryEstimated());
        assertTrue(deepalRing.secondaryEstimated());
        JSONObject deepalDial = dualSnap.toDialJson(deepalNoFuelPct, 3, VehicleType.CAR);
        assertFalse(deepalDial.optBoolean("ringEst", false));
        assertTrue(deepalDial.optBoolean("ringSubEst", false));

        // Voyah PHEV 4x2 (FB-261229-D8KW: tv_widget_battery GONE, progressbar_widget_battery INVISIBLE,
        // only totalKm/electricKm/fuelKm visible in km) marks both ringEst and ringSubEst true
        JSONObject voyahPhevKmOnly = new JSONObject()
                .put("totalKm", 178)
                .put("electricKm", 170)
                .put("fuelKm", 8)
                .put("motion", "CLTC");
        WearDialConfig.RingTelemetry voyahRing = WearDialConfig.resolveRingTelemetry(
                voyahPhevKmOnly, dualSnap.brandProfile(), VehicleType.CAR);
        assertNotNull(voyahRing);
        assertTrue(voyahRing.primaryEstimated());
        assertTrue(voyahRing.secondaryEstimated());
        JSONObject voyahDial = dualSnap.toDialJson(voyahPhevKmOnly, 3, VehicleType.CAR);
        assertTrue(voyahDial.optBoolean("ringEst", false));
        assertTrue(voyahDial.optBoolean("ringSubEst", false));

        // Single-channel pure-fuel car (86UA: HeroMetric.FUEL_KM) maps outer ring to FUEL channel
        WearDialConfig.BrandProfile singleFuelRingProfile = new WearDialConfig.BrandProfile(
                WearDialConfig.CarMode.AUTO,
                WearDialConfig.HeroMetric.FUEL_KM,
                false,
                true,
                false,
                Collections.<String>emptyList(),
                Collections.<String>emptySet(),
                Collections.<String, String>emptyMap(),
                true,
                WearDialConfig.RingStyle.ARC_270,
                WearDialConfig.RingMetric.AUTO,
                WearDialConfig.RoundLayout.COCKPIT_CARD);
        JSONObject singleSlotIce = new JSONObject()
                .put("totalKm", 560)
                .put("electricPercent", 71)
                .put("motion", "已驻车");
        WearDialConfig.RingTelemetry iceRing = WearDialConfig.resolveRingTelemetry(
                singleSlotIce, singleFuelRingProfile, VehicleType.CAR);
        assertNotNull(iceRing);
        assertEquals(WearDialConfig.RingChannel.FUEL, iceRing.channel());
        assertEquals(71, iceRing.primaryPct());
    }

    @Test
    public void detectsFastChargingLowBatteryAmberAndSplitHybridDepletionStates() throws Exception {
        WearDialConfig.BrandProfile starProfile = WearDialConfig.Snapshot.DEFAULT
                .applyPreset(WearDialConfig.Preset.STAR_RING)
                .brandProfile();

        // 1. Fast charging ("快充中") -> CHARGING
        JSONObject chargingEv = new JSONObject()
                .put("totalKm", 380)
                .put("electricPercent", 68)
                .put("motion", "超级快充中 · 剩余22分钟");
        WearDialConfig.RingTelemetry chargingTel = WearDialConfig.resolveRingTelemetry(
                chargingEv, starProfile, VehicleType.CAR);
        assertNotNull(chargingTel);
        assertEquals(WearDialConfig.RingState.CHARGING, chargingTel.state());
        assertFalse(chargingTel.primaryLow());

        // 2. Charging finished ("已充满" / "未充电") -> must NOT false-trigger charging glow
        JSONObject fullEv = new JSONObject()
                .put("totalKm", 520)
                .put("electricPercent", 100)
                .put("motion", "充电完成 · 已驻车");
        WearDialConfig.RingTelemetry fullTel = WearDialConfig.resolveRingTelemetry(
                fullEv, starProfile, VehicleType.CAR);
        assertNotNull(fullTel);
        assertEquals(WearDialConfig.RingState.NORMAL, fullTel.state());

        // 3. Low battery (<20%) on single EV ring -> LOW + ringLow=true
        JSONObject lowEv = new JSONObject()
                .put("totalKm", 72)
                .put("electricPercent", 15)
                .put("motion", "已驻车");
        WearDialConfig.RingTelemetry lowTel = WearDialConfig.resolveRingTelemetry(
                lowEv, starProfile, VehicleType.CAR);
        assertNotNull(lowTel);
        assertEquals(WearDialConfig.RingState.LOW, lowTel.state());
        assertTrue(lowTel.primaryLow());

        // 4. EREV with low EV (12%) but ample fuel (75%, totalKm=640):
        // Left EV arc flags primaryLow=true (amber), Right Fuel arc stays secondaryLow=false (ice-blue), overall state NORMAL
        WearDialConfig.BrandProfile dualProfile = WearDialConfig.Snapshot.DEFAULT
                .applyPreset(WearDialConfig.Preset.DUAL_ORBIT)
                .brandProfile();
        JSONObject erevEvDepletedOnly = new JSONObject()
                .put("totalKm", 640)
                .put("electricKm", 18)
                .put("electricPercent", 12)
                .put("fuelKm", 622)
                .put("fuelPercent", 75)
                .put("motion", "已驻车");
        WearDialConfig.RingTelemetry splitTel = WearDialConfig.resolveRingTelemetry(
                erevEvDepletedOnly, dualProfile, VehicleType.CAR);
        assertNotNull(splitTel);
        assertEquals(WearDialConfig.RingChannel.DUAL, splitTel.channel());
        assertEquals(WearDialConfig.RingState.NORMAL, splitTel.state());
        assertTrue(splitTel.primaryLow());
        assertFalse(splitTel.secondaryLow());
    }

    @Test
    public void studioModelAllocatesOrbitalDockButtonsPreservesCustomCarAndFiltersTwoWheelMetrics() {
        List<CarAction> actions = Arrays.asList(
                CarAction.LOCK, CarAction.CLIMATE, CarAction.WINDOW_VENT, CarAction.TRUNK, CarAction.FIND);

        // Scheme C (ORBITAL_DOCK on ROUND): Screen 1 exposes 4 lower-arc circular buttons even when twoPage=true
        WearDialStudioModel.DualScreenPreviewSpec orbitalSpec =
                WearDialStudioModel.compileDualScreenPreviewSpec(
                        BrandConfig.GALAXY,
                        actions,
                        Collections.<String>emptySet(),
                        Collections.<String, String>emptyMap(),
                        Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                        WearDeviceMode.ANDROID_WATCH,
                        WearDialStudioModel.PreviewFrame.ROUND,
                        true,
                        false,
                        false,
                        WearDialConfig.RingStyle.TICKS_360,
                        WearDialConfig.RoundLayout.ORBITAL_DOCK);
        assertTrue(orbitalSpec.twoPageLayout());
        assertEquals(4, orbitalSpec.screen1QuickButtons().size());
        assertEquals(Arrays.asList("车锁", "空调", "窗微开", "后备箱"), orbitalSpec.screen1QuickButtons());
        assertEquals(5, orbitalSpec.screen2ControlButtons().size());

        // Same profile previewed on RECT band falls back cleanly to standard 0-button Screen 1 in two-page mode
        WearDialStudioModel.DualScreenPreviewSpec rectFallback =
                WearDialStudioModel.compileDualScreenPreviewSpec(
                        BrandConfig.GALAXY,
                        actions,
                        Collections.<String>emptySet(),
                        Collections.<String, String>emptyMap(),
                        Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                        WearDeviceMode.XIAOMI_VELA,
                        WearDialStudioModel.PreviewFrame.RECT,
                        true,
                        false,
                        false,
                        WearDialConfig.RingStyle.TICKS_360,
                        WearDialConfig.RoundLayout.ORBITAL_DOCK);
        assertTrue(rectFallback.screen1QuickButtons().isEmpty());

        // Custom car image is preserved across STAR_RING and DUAL_ORBIT presets
        WearDialConfig.Snapshot ticks = WearDialConfig.Snapshot.DEFAULT
                .applyPreset(WearDialConfig.Preset.CHRONO_TICKS);
        WearDialConfig.Snapshot starWithCustom = WearDialStudioModel.applyPresetPreservingCustomCar(
                ticks, WearDialConfig.Preset.STAR_RING, true);
        assertEquals(WearDialConfig.CarMode.CUSTOM, starWithCustom.brandProfile().carMode());
        assertEquals(
                WearDialConfig.Preset.STAR_RING,
                WearDialStudioModel.matchingPreset(
                        starWithCustom.textScale(),
                        starWithCustom.brandProfile().carMode(),
                        starWithCustom.brandProfile().heroMetric(),
                        starWithCustom.brandProfile().showEnergyBars(),
                        starWithCustom.brandProfile().showTitle(),
                        starWithCustom.brandProfile().minimalMeta(),
                        starWithCustom.brandProfile().ringStyle(),
                        starWithCustom.brandProfile().ringMetric(),
                        starWithCustom.brandProfile().roundLayout()));

        // Card visibility & outer-ring hotspot routing
        assertEquals(
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.resolveSubTabForHotspot(WearDialStudioModel.HotspotTarget.OUTER_RING));
        assertTrue(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.WEARABLE_DIAL,
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.StudioCardKind.WEAR_CIRCULAR_RING,
                false));
        assertFalse(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.StudioCardKind.WEAR_CIRCULAR_RING,
                false));

        // Two-wheel hides fuel/dual ring metrics
        List<WearDialConfig.RingMetric> twoWheelMetrics =
                WearDialStudioModel.availableRingMetrics(VehicleType.TWO_WHEEL);
        assertEquals(2, twoWheelMetrics.size());
        assertFalse(twoWheelMetrics.contains(WearDialConfig.RingMetric.FUEL_PCT));
        assertFalse(twoWheelMetrics.contains(WearDialConfig.RingMetric.DUAL_ENERGY));
        assertEquals(
                WearDialConfig.RingMetric.AUTO,
                WearDialStudioModel.sanitizeRingMetric(
                        WearDialConfig.RingMetric.DUAL_ENERGY, VehicleType.TWO_WHEEL));
    }

    @Test
    public void diagnosticDigestReportsOuterRingModeAndPreviewInstallChannel() {
        WearInstallerLink.InstallerChannelSnapshot stableSnap =
                WearInstallerLink.parseInstallerChannelSnapshot("stable", "", 0L, "stable", "", 0L);
        assertFalse(stableSnap.hasPreviewTrack());
        assertEquals("stable", stableSnap.formatDiagnosticSummary());

        WearInstallerLink.InstallerChannelSnapshot previewBoth =
                WearInstallerLink.parseInstallerChannelSnapshot(
                        "preview", "phone-v1.1.2-rc.1", 1766900000L,
                        "preview", "wear-v1.1.2-rc.1", 1766900010L);
        assertTrue(previewBoth.hasPreviewTrack());
        assertEquals("preview(phone-v1.1.2-rc.1,wear-v1.1.2-rc.1)", previewBoth.formatDiagnosticSummary());

        FeedbackDiagnosticProbes.ActiveConfigDigest digest = new FeedbackDiagnosticProbes.ActiveConfigDigest(
                "xpeng-v3",
                "小鹏汽车",
                true,
                3,
                "a1b2c3d4e5f6",
                false,
                false,
                true,
                false,
                false,
                false,
                false,
                true,
                "RELAY_UNLOCK",
                false,
                false,
                1,
                "包名锁定",
                "ALLOW",
                "AUTO",
                4,
                0,
                "arc_270",
                previewBoth.formatDiagnosticSummary());
        String formatted = FeedbackDiagnosticProbes.formatActiveConfigDigestSection(digest);
        assertTrue(formatted.contains("表盘外圈=arc_270"));
        assertTrue(formatted.contains("installChannel=preview(phone-v1.1.2-rc.1,wear-v1.1.2-rc.1)"));
    }

    private static final class InMemoryPrefs {
        private final Map<String, Object> data = new HashMap<String, Object>();

        SharedPreferences asSharedPreferences() {
            return (SharedPreferences) Proxy.newProxyInstance(
                    InMemoryPrefs.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.class},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String name = method.getName();
                            if ("contains".equals(name)) return data.containsKey(args[0]);
                            if ("getAll".equals(name)) return new HashMap<String, Object>(data);
                            if ("getString".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof String ? v : args[1];
                            }
                            if ("getBoolean".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof Boolean ? v : args[1];
                            }
                            if ("getInt".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof Integer ? v : args[1];
                            }
                            if ("getLong".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof Long ? v : args[1];
                            }
                            if ("getFloat".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof Float ? v : args[1];
                            }
                            if ("edit".equals(name)) return editor();
                            throw new UnsupportedOperationException(name);
                        }
                    });
        }

        private SharedPreferences.Editor editor() {
            final Map<String, Object> staged = new HashMap<String, Object>();
            final boolean[] clear = new boolean[]{false};
            return (SharedPreferences.Editor) Proxy.newProxyInstance(
                    InMemoryPrefs.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.Editor.class},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String name = method.getName();
                            if ("putString".equals(name) || "putBoolean".equals(name)
                                    || "putInt".equals(name) || "putLong".equals(name)
                                    || "putFloat".equals(name)) {
                                staged.put((String) args[0], args[1]);
                                return proxy;
                            }
                            if ("remove".equals(name)) {
                                staged.put((String) args[0], null);
                                return proxy;
                            }
                            if ("clear".equals(name)) {
                                clear[0] = true;
                                staged.clear();
                                return proxy;
                            }
                            if ("apply".equals(name) || "commit".equals(name)) {
                                if (clear[0]) data.clear();
                                for (Map.Entry<String, Object> entry : staged.entrySet()) {
                                    if (entry.getValue() == null) data.remove(entry.getKey());
                                    else data.put(entry.getKey(), entry.getValue());
                                }
                                return Boolean.TRUE;
                            }
                            throw new UnsupportedOperationException(name);
                        }
                    });
        }
    }
}
