package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import com.otrong.carcontrol.wear.WearDeviceClassifier;
import com.otrong.carcontrol.wear.WearDeviceClassifier.ScreenFormFactor;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class RedmiWatch6SquareBezelTest {

    @Test
    public void redmiWatch6ModelFingerprintOverridesLegacyMisreportedRectOrCapsuleWireToken() {
        assertEquals(ScreenFormFactor.SQUARE,
                WearDeviceClassifier.resolveModelSpecificScreenFormFactor("REDMI Watch 6 · 小米运动健康"));
        assertEquals(ScreenFormFactor.SQUARE,
                WearDeviceClassifier.resolveModelSpecificScreenFormFactor("红米 Watch 6"));
        assertEquals(ScreenFormFactor.RECT,
                WearDeviceClassifier.resolveModelSpecificScreenFormFactor("小米手环 10 Pro · 小米运动健康"));
        assertEquals(ScreenFormFactor.CAPSULE,
                WearDeviceClassifier.resolveModelSpecificScreenFormFactor("小米手环 10 NFC"));
        assertEquals(ScreenFormFactor.UNKNOWN,
                WearDeviceClassifier.resolveModelSpecificScreenFormFactor("小米穿戴设备 (C5:03) · 小米运动健康"));
        assertEquals(ScreenFormFactor.UNKNOWN,
                WearDeviceClassifier.resolveModelSpecificScreenFormFactor("Android Watch · 蓝牙直连"));

        // 1. Direct connected REDMI Watch 6 wins over stale legacy hello.screen="capsule" or "rect"
        assertEquals(WearDialStudioModel.PreviewFrame.SQUARE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.XIAOMI_VELA,
                        Collections.singletonList("REDMI Watch 6 · 小米运动健康"),
                        "capsule",
                        ""));
        assertEquals(WearDialStudioModel.PreviewFrame.SQUARE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.XIAOMI_VELA,
                        Collections.singletonList("REDMI Watch 6 · 小米运动健康"),
                        "rect",
                        ""));

        // 2. Generic Xiaomi Wear SDK placeholder + paired Bluetooth fallback "REDMI Watch 6 88AB" still resolves SQUARE
        assertEquals(WearDialStudioModel.PreviewFrame.SQUARE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.XIAOMI_VELA,
                        Collections.singletonList("小米穿戴设备 (C5:03) · 小米运动健康"),
                        "capsule",
                        "REDMI Watch 6 88AB"));

        // 3. Generic Wear OS label without model fingerprint still defers to live hello.screen="square"
        assertEquals(WearDialStudioModel.PreviewFrame.SQUARE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.ANDROID_WATCH,
                        Collections.singletonList("Android Watch · 蓝牙直连"),
                        "square",
                        ""));

        // 4. Tier 0 manual bezel override wins unconditionally when user clicks [方表] and saves
        assertEquals(WearDialStudioModel.PreviewFrame.SQUARE,
                WearDialStudioModel.PreviewFrame.resolveWearableBezel(
                        WearDeviceMode.XIAOMI_VELA,
                        Collections.singletonList("小米穿戴设备 (C5:03) · 小米运动健康"),
                        "capsule",
                        "",
                        "square"));
    }

    @Test
    public void manualBezelOverridePersistsResetsAndBridgesLegacyVelaShortRectWirePayload() throws Exception {
        InMemoryPrefs store = new InMemoryPrefs();
        SharedPreferences prefs = store.asSharedPreferences();
        WearDialConfig config = new WearDialConfig(prefs);

        assertEquals(ScreenFormFactor.UNKNOWN, config.loadBezelOverride());
        assertTrue(config.saveBezelOverride(ScreenFormFactor.SQUARE));
        assertFalse(config.saveBezelOverride(ScreenFormFactor.SQUARE));
        assertEquals(ScreenFormFactor.SQUARE, config.loadBezelOverride());

        // Saving default profile with forceRevisionBump=true after bezel change bumps revision immediately
        WearDialConfig.Snapshot bumped = config.saveForVehicle(
                "veh_rw6", "GALAXY", WearDialConfig.TextScale.MEDIUM, WearDialConfig.BrandProfile.DEFAULT, true);
        assertEquals(1L, bumped.revision());

        // Resetting vehicle & global clears manual bezel override and bumps revision
        WearDialConfig.Snapshot afterReset = config.resetVehicleAndGlobal("veh_rw6", "GALAXY");
        assertEquals(ScreenFormFactor.UNKNOWN, config.loadBezelOverride());
        assertEquals(2L, afterReset.revision());

        // Square preset SQUIRCLE_BENTO with manual SQUARE override + legacy Vela "rect" report bridges rectStyle
        WearDialConfig.Snapshot sqSnap = afterReset.applyPreset(WearDialConfig.Preset.SQUIRCLE_BENTO);
        JSONObject rawEv = new JSONObject()
                .put("totalKm", 410)
                .put("electricPercent", 82)
                .put("motion", "已驻车");

        JSONObject legacyWireDial = sqSnap.toDialJson(
                rawEv,
                4,
                VehicleType.CAR,
                ScreenFormFactor.SQUARE,
                ScreenFormFactor.SQUARE,
                "rect");
        assertEquals("square", legacyWireDial.getString("bezel"));
        assertEquals("squircle_halo", legacyWireDial.getString("sqStyle"));
        assertEquals("bento_2x2", legacyWireDial.getString("sqLayout"));
        assertEquals("perimeter_ring", legacyWireDial.getString("rectStyle"));
        assertEquals(82, legacyWireDial.getInt("ringPct"));

        // Updated Vela RPK reporting "square" receives clean sqStyle + bezel without bridged rectStyle
        JSONObject updatedWireDial = sqSnap.toDialJson(
                rawEv,
                4,
                VehicleType.CAR,
                ScreenFormFactor.SQUARE,
                ScreenFormFactor.SQUARE,
                "square");
        assertEquals("square", updatedWireDial.getString("bezel"));
        assertEquals("squircle_halo", updatedWireDial.getString("sqStyle"));
        assertFalse(updatedWireDial.has("rectStyle"));

        // Smart Band 10 Pro (effectiveBezel=RECT) never receives square-to-rect bridge
        JSONObject bandProDial = sqSnap.toDialJson(
                rawEv,
                4,
                VehicleType.CAR,
                ScreenFormFactor.UNKNOWN,
                ScreenFormFactor.RECT,
                "rect");
        assertFalse(bandProDial.has("bezel"));
        assertFalse(bandProDial.has("rectStyle"));

        // applyToWireReply suppresses band headlight carCropHash when bezelOverride is locked to SQUARE
        WearDialConfig.BrandProfile mixedCapCrop = sqSnap.brandProfile()
                .withCapsuleBandDial(WearDialConfig.BandStyle.CROWN_ARC,
                        WearDialConfig.RingMetric.AUTO,
                        WearDialConfig.BandCarView.HEADLIGHT_CROP);
        WearDialConfig.Snapshot mixedSnap = new WearDialConfig.Snapshot(
                WearDialConfig.TextScale.MEDIUM, 5L, mixedCapCrop);
        JSONObject rawReply = new JSONObject()
                .put("status", "ready")
                .put("carImageHash", "full_car_hash")
                .put("carImageChunks", 3)
                .put("mapped", new JSONArray(Collections.singletonList("lock")))
                .put("vehicle", rawEv);
        CarImage.Packaged cropAsset = new CarImage.Packaged(
                "crop_hash_01", Collections.singletonList("AAAA"));
        JSONObject compiledReply = WearDialConfig.applyToWireReply(
                BrandConfig.GALAXY,
                mixedSnap,
                rawReply,
                false,
                null,
                cropAsset,
                ScreenFormFactor.SQUARE,
                ScreenFormFactor.SQUARE,
                "capsule");
        assertFalse(compiledReply.has("carCropHash"));
        assertEquals("square", compiledReply.getJSONObject("dial").getString("bezel"));
    }

    @Test
    public void studioDialogSourcePersistsManualBezelSelectionAndRestoresOnReset() throws Exception {
        File dialogFile = resolveDialogSourceFile();
        assertTrue("WearDialStudioDialog.java must exist", dialogFile.isFile());
        String src = new String(Files.readAllBytes(dialogFile.toPath()), StandardCharsets.UTF_8);

        assertTrue(src.contains("selectWearableBezel(bezel, true);"));
        assertTrue(src.contains("boolean bezelOverrideChanged = app.saveWearDialBezelOverride(nextBezelOverride);"));
        assertTrue(src.contains("app.saveWearDialConfig(draftScale, nextProfile, customImageMutated || bezelOverrideChanged)"));
        assertTrue(src.contains("draftBezelOverride = null;"));
        assertTrue(src.contains("wearableBezel = initialAutoBezel;"));
        assertTrue(src.contains("draftBezelOverride == null && draftBandTwoPage == initialBandTwoPage"));
    }

    private static File resolveDialogSourceFile() {
        String[] candidates = new String[]{
                "src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java",
                "app/src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java",
                "android/app/src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java"
        };
        for (int i = 0; i < candidates.length; i++) {
            File f = new File(candidates[i]);
            if (f.isFile()) return f;
        }
        return new File(candidates[0]);
    }

    private static final class InMemoryPrefs {
        final Map<String, Object> data = new HashMap<String, Object>();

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
