package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.junit.Test;

import java.io.File;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public final class XiaomiRearCameraAlignmentTest {

    private static File resolveProjectFile(String relativeFromModule) {
        List<String> candidates = Arrays.asList(
                relativeFromModule,
                "app/" + relativeFromModule,
                "android/app/" + relativeFromModule);
        for (String path : candidates) {
            File f = new File(path);
            if (f.isFile()) return f;
        }
        throw new AssertionError("File not found: " + relativeFromModule + " (cwd=" + new File(".").getAbsolutePath() + ")");
    }

    private static SharedPreferences createInMemoryPrefs() {
        final Map<String, Object> store = new HashMap<String, Object>();
        final SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                SharedPreferences.Editor.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if ("putBoolean".equals(name) || "putString".equals(name)
                                || "putInt".equals(name) || "putLong".equals(name) || "putFloat".equals(name)) {
                            store.put((String) args[0], args[1]);
                            return proxy;
                        }
                        if ("remove".equals(name)) {
                            store.remove((String) args[0]);
                            return proxy;
                        }
                        if ("clear".equals(name)) {
                            store.clear();
                            return proxy;
                        }
                        if ("commit".equals(name)) {
                            return Boolean.TRUE;
                        }
                        return null;
                    }
                });
        return (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if ("edit".equals(name)) {
                            return editor;
                        }
                        if ("contains".equals(name)) {
                            return store.containsKey((String) args[0]);
                        }
                        if ("getBoolean".equals(name)) {
                            Object val = store.get((String) args[0]);
                            return val instanceof Boolean ? val : args[1];
                        }
                        if ("getString".equals(name)) {
                            Object val = store.get((String) args[0]);
                            return val instanceof String ? val : args[1];
                        }
                        if ("getInt".equals(name)) {
                            Object val = store.get((String) args[0]);
                            return val instanceof Integer ? val : args[1];
                        }
                        if ("getAll".equals(name)) {
                            return Collections.unmodifiableMap(new HashMap<String, Object>(store));
                        }
                        return null;
                    }
                });
    }

    @Test
    public void detectsDistinctProfilesAcross17Pro17ProMax18ProAnd18ProMax() {
        assertEquals(
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_17_PRO,
                XiaomiRearScreenModel.detectRearDeviceLensProfile("25098PN5AC", "Xiaomi 17 Pro", "pandora", 0, 0));
        assertEquals(
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_17_PRO_MAX,
                XiaomiRearScreenModel.detectRearDeviceLensProfile("2509FPN0BC", "Xiaomi 17 Pro Max", "popsicle", 0, 0));
        assertEquals(
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_18_PRO,
                XiaomiRearScreenModel.detectRearDeviceLensProfile("2609BPN61C", "Xiaomi 18 Pro", "madrid", 0, 0));
        assertEquals(
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_18_PRO,
                XiaomiRearScreenModel.detectRearDeviceLensProfile("M154FF", "", "", 0, 0));
        assertEquals(
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_18_PRO_MAX,
                XiaomiRearScreenModel.detectRearDeviceLensProfile("2611FPNFAC", "Xiaomi 18 Pro Max", "hongkong", 0, 0));
        assertEquals(
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_18_PRO_MAX,
                XiaomiRearScreenModel.detectRearDeviceLensProfile("M610BB", "", "", 0, 0));

        // Dimension-only inference when hardware properties are empty
        assertEquals(
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_17_PRO,
                XiaomiRearScreenModel.detectRearDeviceLensProfile("", "", "", 904, 572));
        assertEquals(
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_18_PRO,
                XiaomiRearScreenModel.detectRearDeviceLensProfile("", "", "", 912, 596));
        assertEquals(
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_17_PRO_MAX,
                XiaomiRearScreenModel.detectRearDeviceLensProfile("", "", "", 976, 596));

        // Authoritative cold-start dimensions when Display.Mode is 0x0 and primary screen leaks into fallback metrics
        int[] cold18Pro = XiaomiRearScreenModel.resolveAuthoritativeRearDisplayDimensionsPx(
                0, 0, 1120, 2436, XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_18_PRO);
        assertEquals(912, cold18Pro[0]);
        assertEquals(596, cold18Pro[1]);

        int[] cold18ProMax = XiaomiRearScreenModel.resolveAuthoritativeRearDisplayDimensionsPx(
                0, 0, 1208, 2624, XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_18_PRO_MAX);
        assertEquals(976, cold18ProMax[0]);
        assertEquals(596, cold18ProMax[1]);

        int[] cold17ProMax = XiaomiRearScreenModel.resolveAuthoritativeRearDisplayDimensionsPx(
                0, 0, 1200, 2608, XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_17_PRO_MAX);
        assertEquals(976, cold17ProMax[0]);
        assertEquals(596, cold17ProMax[1]);
    }

    @Test
    public void alignsXiaomi18SeriesFlushUnderGlassLensesAndBlocksMergedCutoutDrift() {
        // 1. Xiaomi 18 Pro (912x596) flush under-glass dual lenses (~222px physical black holes vs 17 Pro ~252px raised bezels)
        XiaomiRearScreenModel.LensGeometry geo18Pro = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                912,
                596,
                Collections.singletonList(new int[]{0, 0, 295, 596}),
                XiaomiRearScreenModel.LensRingScale.STANDARD,
                XiaomiRearScreenModel.LensRingOffset.CENTER,
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_18_PRO,
                XiaomiRearScreenModel.LensFineTune.ZERO);

        assertEquals(912f / 596f, geo18Pro.displayAspect(), 0.001f);
        assertEquals("18 Pro flush lens ring radius must hug ~0.186H physical lens instead of oversized 0.2275H 17 Pro bezel",
                0.1960f, geo18Pro.ringRadiusHeightRatio(), 0.002f);
        assertEquals("18 Pro optical center (~162.5px / 912) must not be dragged left by merged [0,0,295,596] box",
                162.5f / 912f, geo18Pro.topCxRatio(), 0.002f);
        assertEquals(0.2601f, geo18Pro.topCyRatio(), 0.002f);
        assertEquals(0.7538f, geo18Pro.botCyRatio(), 0.002f);

        // Compact scale on 18 Pro must not hit the legacy 0.195f floor clamp
        XiaomiRearScreenModel.LensGeometry compact18Pro = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                912,
                596,
                Collections.<int[]>emptyList(),
                XiaomiRearScreenModel.LensRingScale.COMPACT,
                XiaomiRearScreenModel.LensRingOffset.CENTER,
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_18_PRO,
                XiaomiRearScreenModel.LensFineTune.ZERO);
        assertTrue("18 Pro COMPACT scale must shrink below legacy 0.195f floor cleanly",
                compact18Pro.ringRadiusHeightRatio() < 0.193f && compact18Pro.ringRadiusHeightRatio() > 0.187f);

        // 2. Xiaomi 18 Pro Max vs 17 Pro Max: identical 976x596 panel pixels, distinct generation lens geometry
        XiaomiRearScreenModel.LensGeometry geo17ProMax = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                976,
                596,
                Collections.singletonList(new int[]{0, 0, 308, 596}),
                XiaomiRearScreenModel.LensRingScale.STANDARD,
                XiaomiRearScreenModel.LensRingOffset.CENTER,
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_17_PRO_MAX,
                XiaomiRearScreenModel.LensFineTune.ZERO);
        XiaomiRearScreenModel.LensGeometry geo18ProMax = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                976,
                596,
                Collections.singletonList(new int[]{0, 0, 308, 596}),
                XiaomiRearScreenModel.LensRingScale.STANDARD,
                XiaomiRearScreenModel.LensRingOffset.CENTER,
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_18_PRO_MAX,
                XiaomiRearScreenModel.LensFineTune.ZERO);

        assertEquals("Wide merged safe-area cutout [0,0,308,596] must NOT shift 17 Pro Max right by +7px",
                (0.2548f * 596f) / 976f, geo17ProMax.topCxRatio(), 0.0015f);
        assertEquals(0.2275f, geo17ProMax.ringRadiusHeightRatio(), 0.001f);
        assertEquals(0.1960f, geo18ProMax.ringRadiusHeightRatio(), 0.001f);
        assertNotEquals(geo17ProMax.signature(), geo18ProMax.signature());

        // 3. Inflated dual safe-inset cutouts on 18 Pro ([0, 10, 290, 285] -> height 275 > 0.415*596) must not blow up radius
        XiaomiRearScreenModel.LensGeometry inflatedSafeDual18Pro = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                912,
                596,
                Arrays.asList(new int[]{0, 10, 290, 285}, new int[]{0, 311, 290, 586}),
                XiaomiRearScreenModel.LensRingScale.STANDARD,
                XiaomiRearScreenModel.LensRingOffset.CENTER,
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_18_PRO,
                XiaomiRearScreenModel.LensFineTune.ZERO);
        assertEquals(0.1960f, inflatedSafeDual18Pro.ringRadiusHeightRatio(), 0.002f);

        // Genuine optical dual-circle cutout rects on 18 Pro ([52, 44, 273, 266] -> diam 222px) are honored accurately
        XiaomiRearScreenModel.LensGeometry opticalDual18Pro = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                912,
                596,
                Arrays.asList(new int[]{52, 44, 273, 266}, new int[]{52, 338, 273, 560}),
                XiaomiRearScreenModel.LensRingScale.STANDARD,
                XiaomiRearScreenModel.LensRingOffset.CENTER,
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_18_PRO,
                XiaomiRearScreenModel.LensFineTune.ZERO);
        assertEquals(162.5f / 912f, opticalDual18Pro.topCxRatio(), 0.002f);
        assertEquals((111f / 596f) + 0.0098f, opticalDual18Pro.ringRadiusHeightRatio(), 0.002f);

        // 4. Verify 1:1 on-screen fitXY circularity on 912x596 (Xiaomi 18 Pro)
        float stripRatio = XiaomiRearScreenModel.LENS_RING_STRIP_WIDTH_RATIO;
        float rxBmp = (geo18Pro.ringRadiusHeightRatio() / (stripRatio * geo18Pro.displayAspect()))
                * XiaomiRearScreenModel.LENS_RING_BMP_W_PX;
        float ryBmp = geo18Pro.ringRadiusHeightRatio() * XiaomiRearScreenModel.LENS_RING_BMP_H_PX;
        float rxScreen = rxBmp * ((stripRatio * 912f) / XiaomiRearScreenModel.LENS_RING_BMP_W_PX);
        float ryScreen = ryBmp * (596f / XiaomiRearScreenModel.LENS_RING_BMP_H_PX);
        assertEquals("On-screen fitXY horizontal radius must equal vertical radius on 912x596",
                ryScreen, rxScreen, 0.02f);
    }

    @Test
    public void persistsFourAxisFineTuneAndOverrideWhileKeepingRingsInsideStripBounds() throws Exception {
        SharedPreferences prefs = createInMemoryPrefs();
        assertEquals(XiaomiRearScreenModel.LensProfileOverride.AUTO,
                XiaomiRearScreenModel.loadLensProfileOverride(prefs));
        assertTrue(XiaomiRearScreenModel.loadLensFineTune(prefs).isZero());

        XiaomiRearScreenModel.saveLensProfileOverride(
                prefs, XiaomiRearScreenModel.LensProfileOverride.XIAOMI_18_PRO_MAX);
        XiaomiRearScreenModel.LensFineTune customTune =
                new XiaomiRearScreenModel.LensFineTune(3, -2, 4, 2);
        XiaomiRearScreenModel.saveLensFineTune(prefs, customTune);

        assertEquals(XiaomiRearScreenModel.LensProfileOverride.XIAOMI_18_PRO_MAX,
                XiaomiRearScreenModel.loadLensProfileOverride(prefs));
        XiaomiRearScreenModel.LensFineTune loaded = XiaomiRearScreenModel.loadLensFineTune(prefs);
        assertEquals(3, loaded.dxSteps());
        assertEquals(-2, loaded.dySteps());
        assertEquals(4, loaded.drSteps());
        assertEquals(2, loaded.spanSteps());

        // Extreme clamping check
        XiaomiRearScreenModel.LensFineTune clamped =
                new XiaomiRearScreenModel.LensFineTune(99, -99, 50, -50);
        assertEquals(XiaomiRearScreenModel.LensFineTune.MAX_STEPS, clamped.dxSteps());
        assertEquals(XiaomiRearScreenModel.LensFineTune.MIN_STEPS, clamped.dySteps());
        assertEquals(XiaomiRearScreenModel.LensFineTune.MAX_STEPS, clamped.drSteps());
        assertEquals(XiaomiRearScreenModel.LensFineTune.MIN_STEPS, clamped.spanSteps());

        XiaomiRearScreenModel.LensGeometry baseGeo = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                976, 596, Collections.<int[]>emptyList(),
                XiaomiRearScreenModel.LensRingScale.STANDARD,
                XiaomiRearScreenModel.LensRingOffset.CENTER,
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_18_PRO_MAX,
                XiaomiRearScreenModel.LensFineTune.ZERO);
        XiaomiRearScreenModel.LensGeometry tunedGeo = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                976, 596, Collections.<int[]>emptyList(),
                XiaomiRearScreenModel.LensRingScale.STANDARD,
                XiaomiRearScreenModel.LensRingOffset.CENTER,
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_18_PRO_MAX,
                customTune);

        assertTrue(tunedGeo.topCxRatio() > baseGeo.topCxRatio());
        assertTrue(tunedGeo.ringRadiusHeightRatio() > baseGeo.ringRadiusHeightRatio());
        // dySteps = -2 (upward) & spanSteps = +2 (wider apart -> top moves up further, bottom cancels to 0)
        assertTrue(tunedGeo.topCyRatio() < baseGeo.topCyRatio());
        assertEquals(baseGeo.botCyRatio(), tunedGeo.botCyRatio(), 0.0005f);

        // Extreme max expansion + right shift must still remain safely inside 33.0% strip
        XiaomiRearScreenModel.LensGeometry extremeRight = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                912, 596, Collections.<int[]>emptyList(),
                XiaomiRearScreenModel.LensRingScale.EXPANDED,
                XiaomiRearScreenModel.LensRingOffset.RIGHT,
                XiaomiRearScreenModel.RearDeviceLensProfile.XIAOMI_18_PRO,
                new XiaomiRearScreenModel.LensFineTune(15, 15, 15, 15));
        float rightEdge = extremeRight.topCxRatio()
                + (extremeRight.ringRadiusHeightRatio() / extremeRight.displayAspect());
        assertTrue("Extreme fine-tuned ring must never clip 33.0% overlay strip boundary",
                rightEdge < XiaomiRearScreenModel.LENS_RING_STRIP_WIDTH_RATIO);

        // Source-wiring guard across DisplayHelper, CardController, StagePageView, StudioDialog, and CalibratorDialog
        String helperSrc = new String(
                Files.readAllBytes(resolveProjectFile(
                        "src/main/java/com/otrong/carcontrol/phone/XiaomiRearDisplayHelper.java").toPath()),
                StandardCharsets.UTF_8);
        String ctrlSrc = new String(
                Files.readAllBytes(resolveProjectFile(
                        "src/main/java/com/otrong/carcontrol/phone/XiaomiRearCardController.java").toPath()),
                StandardCharsets.UTF_8);
        String stageSrc = new String(
                Files.readAllBytes(resolveProjectFile(
                        "src/main/java/com/otrong/carcontrol/phone/XiaomiRearStagePageView.java").toPath()),
                StandardCharsets.UTF_8);
        String studioSrc = new String(
                Files.readAllBytes(resolveProjectFile(
                        "src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java").toPath()),
                StandardCharsets.UTF_8);
        assertTrue(helperSrc.contains("detectedHardwareLensProfile()"));
        assertTrue(ctrlSrc.contains("loadLensProfileOverride(rearPrefs)")
                && ctrlSrc.contains("loadLensFineTune(rearPrefs)"));
        assertTrue(stageSrc.contains("XiaomiRearLensCalibratorDialog.show("));
        assertTrue(studioSrc.contains("XiaomiRearLensCalibratorDialog.show("));
    }
}
