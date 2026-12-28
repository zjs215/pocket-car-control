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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class SquareAndBandDialConfigStudioTest {

    @Test
    public void defaultProfileEmitsZeroSquareOrBandKeysAndRoundTripsAllFiveNewPresets() throws Exception {
        InMemoryPrefs store = new InMemoryPrefs();
        SharedPreferences prefs = store.asSharedPreferences();
        WearDialConfig config = new WearDialConfig(prefs);

        WearDialConfig.Snapshot def = config.load("GALAXY");
        assertTrue(def.isDefault());
        assertEquals(WearDialConfig.SquareStyle.NONE, def.brandProfile().squareStyle());
        assertEquals(WearDialConfig.SquareLayout.CLASSIC, def.brandProfile().squareLayout());
        assertEquals(WearDialConfig.BandStyle.NONE, def.brandProfile().bandStyle());
        assertEquals(WearDialConfig.BandCarView.STANDARD, def.brandProfile().bandCarView());
        assertEquals("none", def.brandProfile().diagnosticGaugeSummary());

        JSONObject rawPhev = new JSONObject()
                .put("totalKm", 920)
                .put("electricKm", 155)
                .put("electricPercent", 84)
                .put("fuelKm", 765)
                .put("fuelPercent", 62)
                .put("motion", "已驻车");
        JSONObject defDial = def.toDialJson(rawPhev, 4);
        assertFalse(defDial.has("sqStyle"));
        assertFalse(defDial.has("sqLayout"));
        assertFalse(defDial.has("bdStyle"));
        assertFalse(defDial.has("bdCar"));
        assertFalse(defDial.has("ringPct"));

        // 1. Square Preset A: SQUIRCLE_BENTO
        WearDialConfig.Snapshot sqBento = def.applyPreset(WearDialConfig.Preset.SQUIRCLE_BENTO);
        assertEquals(WearDialConfig.SquareStyle.SQUIRCLE_HALO, sqBento.brandProfile().squareStyle());
        assertEquals(WearDialConfig.SquareLayout.BENTO_2X2, sqBento.brandProfile().squareLayout());
        assertFalse(sqBento.brandProfile().showEnergyBars());
        assertTrue(sqBento.buttonSummaryLabel().contains("超椭圆环"));
        assertEquals("sq:squircle_halo/bento_2x2", sqBento.brandProfile().diagnosticGaugeSummary());

        config.saveForVehicle("veh_1", "GALAXY", sqBento.textScale(), sqBento.brandProfile(), false);
        WearDialConfig.Snapshot reloaded = config.loadForVehicle("veh_1", "GALAXY");
        assertEquals(WearDialConfig.SquareStyle.SQUIRCLE_HALO, reloaded.brandProfile().squareStyle());
        assertEquals(WearDialConfig.SquareLayout.BENTO_2X2, reloaded.brandProfile().squareLayout());

        // 2. Square Preset B: SQUARE_HUD (Dual Rail EREV/PHEV)
        WearDialConfig.Snapshot sqHud = sqBento.applyPreset(WearDialConfig.Preset.SQUARE_HUD);
        assertEquals(WearDialConfig.SquareStyle.DUAL_RAIL, sqHud.brandProfile().squareStyle());
        assertEquals(WearDialConfig.SquareLayout.HUD_DOCK, sqHud.brandProfile().squareLayout());
        assertEquals(WearDialConfig.RingMetric.DUAL_ENERGY, sqHud.brandProfile().ringMetric());
        JSONObject sqHudDial = sqHud.toDialJson(rawPhev, 4);
        assertEquals("dual_rail", sqHudDial.getString("sqStyle"));
        assertEquals("hud_dock", sqHudDial.getString("sqLayout"));
        assertEquals("dual", sqHudDial.getString("ringCh"));
        assertEquals(84, sqHudDial.getInt("ringPct"));
        assertEquals(62, sqHudDial.getInt("ringSubPct"));

        // 3. Narrow-Rect Pro Band Preset: PRO_TWIN_RAIL
        WearDialConfig.Snapshot proBand = def.applyPreset(WearDialConfig.Preset.PRO_TWIN_RAIL);
        assertEquals(WearDialConfig.BandStyle.TWIN_RAIL, proBand.brandProfile().bandStyle());
        assertEquals(WearDialConfig.BandCarView.STANDARD, proBand.brandProfile().bandCarView());
        JSONObject proDial = proBand.toDialJson(rawPhev, 4);
        assertEquals("twin_rail", proDial.getString("bdStyle"));
        assertEquals("dual", proDial.getString("ringCh"));
        assertEquals(84, proDial.getInt("ringPct"));
        assertEquals(62, proDial.getInt("ringSubPct"));

        // 4. Pill Capsule Band Preset A: CAPSULE_HEADLIGHT
        WearDialConfig.Snapshot capHead = def.applyPreset(WearDialConfig.Preset.CAPSULE_HEADLIGHT);
        assertEquals(WearDialConfig.BandStyle.CROWN_ARC, capHead.brandProfile().bandStyle());
        assertEquals(WearDialConfig.BandCarView.HEADLIGHT_CROP, capHead.brandProfile().bandCarView());
        assertEquals("bd:crown_arc/headlight_crop", capHead.brandProfile().diagnosticGaugeSummary());

        // 5. Pill Capsule Band Preset B: CAPSULE_PILLAR
        WearDialConfig.Snapshot capPillar = def.applyPreset(WearDialConfig.Preset.CAPSULE_PILLAR);
        assertEquals(WearDialConfig.BandStyle.SIDE_PILLAR, capPillar.brandProfile().bandStyle());
        assertEquals(WearDialConfig.CarMode.OFF, capPillar.brandProfile().carMode());
        assertEquals(WearDialConfig.TextScale.LARGE, capPillar.textScale());
        assertFalse(capPillar.brandProfile().showTitle());
        assertTrue(capPillar.brandProfile().minimalMeta());
    }

    @Test
    public void emitsHeadlightCropHashAlongsideFullCarHashOnlyWhenHeadlightCropActiveAndStaysUnder2048Bytes() throws Exception {
        JSONObject rawVehicle = new JSONObject()
                .put("totalKm", 824)
                .put("electricKm", 135)
                .put("electricPercent", 85)
                .put("fuelKm", 689)
                .put("fuelPercent", 60)
                .put("motion", "已插枪")
                .put("updatedAt", 1766920000L);

        CarImage.Packaged fullCar = new CarImage.Packaged("fullCarHash12", Arrays.asList("AAAA", "BBBB"));
        CarImage.Packaged cropCar = new CarImage.Packaged("cropHeadHash", Collections.singletonList("CCCC"));

        WearDialConfig.Snapshot capHead = WearDialConfig.Snapshot.DEFAULT
                .applyPreset(WearDialConfig.Preset.CAPSULE_HEADLIGHT);
        JSONObject reply = BandMessage.reply("sts_cap_1", "ready", "ok")
                .put("brand", "GALAXY")
                .put("vehicleName", "星舰7")
                .put("carImageHash", fullCar.hash())
                .put("carImageChunks", fullCar.chunks().size())
                .put("mapped", new JSONArray(Arrays.asList("lock", "climate", "window_vent", "trunk")))
                .put("vehicle", rawVehicle);

        WearDialConfig.applyToWireReply(BrandConfig.GALAXY, capHead, reply, false, null, cropCar);

        assertEquals("fullCarHash12", reply.getString("carImageHash"));
        assertEquals(2, reply.getInt("carImageChunks"));
        assertEquals("cropHeadHash", reply.getString("carCropHash"));
        assertEquals(1, reply.getInt("carCropChunks"));

        JSONObject dial = reply.getJSONObject("dial");
        assertEquals("crown_arc", dial.getString("bdStyle"));
        assertEquals("headlight_crop", dial.getString("bdCar"));
        assertEquals("charging", dial.getString("ringState"));
        assertEquals(85, dial.getInt("ringPct"));
        assertTrue(reply.toString().getBytes(StandardCharsets.UTF_8).length <= BandMessage.MAX_BYTES);

        // Switching back to STANDARD bandCarView removes carCropHash cleanly
        WearDialConfig.Snapshot standardSnap = WearDialConfig.Snapshot.DEFAULT
                .applyPreset(WearDialConfig.Preset.PRO_TWIN_RAIL);
        WearDialConfig.applyToWireReply(BrandConfig.GALAXY, standardSnap, reply, false, null, cropCar);
        assertFalse(reply.has("carCropHash"));
        assertFalse(reply.has("carCropChunks"));
        assertEquals("fullCarHash12", reply.getString("carImageHash"));
    }

    @Test
    public void cropsFront58PercentHeadlightSilhouetteForBothLeftAndRightFacingVehiclesWithSmoothRearDissolve() {
        int w = 200;
        int h = 80;
        // 1. Left-facing SUV: front hood on left x in [20..75] (topY = 36), tall SUV roof on right x in [76..179] (topY = 14)
        int[] leftFacing = buildSyntheticSuvSilhouette(w, h, false);
        assertFalse(CarImage.detectFrontOnRight(leftFacing, w, h));

        CarImage.NormalizedPixels leftCrop = CarImage.cropCapsuleHeadlightPixels(leftFacing, w, h);
        assertNotNull(leftCrop);
        // Subject width is 160 (x=20..179); 58% of 160 = 93px
        assertEquals(93, leftCrop.width());
        int midRow = (leftCrop.height() / 2) * leftCrop.width();
        int frontBumperAlpha = (leftCrop.pixels()[midRow + 2] >>> 24) & 0xFF;
        int rearCutAlpha = (leftCrop.pixels()[midRow + leftCrop.width() - 1] >>> 24) & 0xFF;
        assertEquals("Front headlight edge must remain 100% crisp", 255, frontBumperAlpha);
        assertTrue("Trailing rear cut edge must softly dissolve (< 64 alpha)", rearCutAlpha < 64);

        // 2. Right-facing SUV: tall SUV roof on left, low front hood on right
        int[] rightFacing = buildSyntheticSuvSilhouette(w, h, true);
        assertTrue(CarImage.detectFrontOnRight(rightFacing, w, h));

        CarImage.NormalizedPixels rightCrop = CarImage.cropCapsuleHeadlightPixels(rightFacing, w, h);
        assertNotNull(rightCrop);
        assertEquals(93, rightCrop.width());
        int rMidRow = (rightCrop.height() / 2) * rightCrop.width();
        int rightFrontBumperAlpha = (rightCrop.pixels()[rMidRow + rightCrop.width() - 3] >>> 24) & 0xFF;
        int leftRearCutAlpha = (rightCrop.pixels()[rMidRow] >>> 24) & 0xFF;
        assertEquals("Right-facing front headlight edge must remain 100% crisp", 255, rightFrontBumperAlpha);
        assertTrue("Leading rear cut edge must softly dissolve (< 64 alpha)", leftRearCutAlpha < 64);
    }

    @Test
    public void routesFourFormFactorStudioBezelsPresetsAndDualScreenLayoutsDeterministically() {
        assertEquals(
                Arrays.asList(
                        WearDialStudioModel.PreviewFrame.ROUND,
                        WearDialStudioModel.PreviewFrame.SQUARE,
                        WearDialStudioModel.PreviewFrame.RECT,
                        WearDialStudioModel.PreviewFrame.CAPSULE),
                WearDialStudioModel.PreviewFrame.wearableBezels());

        assertEquals(
                WearDialStudioModel.PreviewFrame.CAPSULE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.XIAOMI_VELA, Collections.singletonList("小米手环 9")));
        assertEquals(
                WearDialStudioModel.PreviewFrame.RECT,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.XIAOMI_VELA, Collections.singletonList("小米手环 9 Pro")));
        assertEquals(
                WearDialStudioModel.PreviewFrame.SQUARE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.XIAOMI_VELA, Collections.singletonList("REDMI Watch 5")));
        assertEquals(
                WearDialStudioModel.PreviewFrame.SQUARE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.AUTO, Collections.singletonList("vivo WATCH GT")));
        assertEquals(
                WearDialStudioModel.PreviewFrame.ROUND,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.XIAOMI_VELA, Collections.singletonList("Xiaomi Watch S4")));

        assertEquals(
                WearDialStudioModel.PreviewFrame.SQUARE,
                WearDialStudioModel.targetBezelForPreset(
                        WearDialConfig.Preset.SQUIRCLE_BENTO, WearDialStudioModel.PreviewFrame.ROUND));
        assertEquals(
                WearDialStudioModel.PreviewFrame.RECT,
                WearDialStudioModel.targetBezelForPreset(
                        WearDialConfig.Preset.PRO_TWIN_RAIL, WearDialStudioModel.PreviewFrame.ROUND));
        assertEquals(
                WearDialStudioModel.PreviewFrame.CAPSULE,
                WearDialStudioModel.targetBezelForPreset(
                        WearDialConfig.Preset.CAPSULE_HEADLIGHT, WearDialStudioModel.PreviewFrame.ROUND));

        // Preserves custom car image when applying SQUIRCLE_BENTO or CAPSULE_HEADLIGHT
        WearDialConfig.Snapshot customSaved = WearDialStudioModel.applyPresetPreservingCustomCar(
                WearDialConfig.Snapshot.DEFAULT, WearDialConfig.Preset.CAPSULE_HEADLIGHT, true);
        assertEquals(WearDialConfig.CarMode.CUSTOM, customSaved.brandProfile().carMode());
        assertEquals(WearDialConfig.BandCarView.HEADLIGHT_CROP, customSaved.brandProfile().bandCarView());

        // Square Bento 2x2 exposes 4 quick tiles on Screen 1 even when twoPage is true
        List<CarAction> actions = Arrays.asList(
                CarAction.LOCK, CarAction.CLIMATE, CarAction.WINDOW_VENT, CarAction.TRUNK, CarAction.FIND);
        WearDialStudioModel.DualScreenPreviewSpec sqBentoSpec =
                WearDialStudioModel.compileDualScreenPreviewSpec(
                        BrandConfig.GALAXY,
                        actions,
                        Collections.<String>emptySet(),
                        Collections.<String, String>emptyMap(),
                        Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                        WearDeviceMode.XIAOMI_VELA,
                        WearDialStudioModel.PreviewFrame.SQUARE,
                        true,
                        true,
                        false,
                        WearDialConfig.RingStyle.NONE,
                        WearDialConfig.RoundLayout.CLASSIC_STACK,
                        WearDialConfig.SquareStyle.SQUIRCLE_HALO,
                        WearDialConfig.SquareLayout.BENTO_2X2,
                        WearDialConfig.BandStyle.NONE,
                        WearDialConfig.BandCarView.STANDARD);
        assertEquals(4, sqBentoSpec.screen1QuickButtons().size());
        assertTrue(sqBentoSpec.relationCaption().contains("2×2 毛玻璃方格"));
    }

    private static int[] buildSyntheticSuvSilhouette(int w, int h, boolean frontOnRight) {
        int[] px = new int[w * h];
        int minX = 20;
        int maxX = 179;
        int bottomY = 66;
        for (int x = minX; x <= maxX; x++) {
            float rel = (x - minX) / (float) (maxX - minX);
            float fromFront = frontOnRight ? (1f - rel) : rel;
            // Front hood (0..0.36) sits lower at y=36; windshield slopes up (0.36..0.48) to tall SUV roof y=14
            int topY;
            if (fromFront < 0.36f) {
                topY = 36;
            } else if (fromFront < 0.48f) {
                float t = (fromFront - 0.36f) / 0.12f;
                topY = Math.round(36 - t * 22f);
            } else {
                topY = 14;
            }
            for (int y = topY; y <= bottomY; y++) {
                px[y * w + x] = 0xFFF2F6FA;
            }
        }
        return px;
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
