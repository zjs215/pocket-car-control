package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;
import android.view.Display;

import org.json.JSONObject;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class XiaomiRearScreenCockpitTest {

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
        final Map<String, Object> store = new HashMap<>();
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
                        if ("getAll".equals(name)) {
                            return Collections.unmodifiableMap(new HashMap<>(store));
                        }
                        return null;
                    }
                });
    }

    @Test
    public void xmlLayoutsUseFourBorderlessCaptionFreeIconSlotsDualLensRingsAndTopStatusInlineRefresh() throws Exception {
        Set<String> forbiddenShortTags = new HashSet<>(Arrays.asList(
                "ImageView", "TextView", "Button", "ImageButton", "Chronometer", "ViewFlipper", "Switch", "CheckBox", "View"));
        Set<String> allowedTags = new HashSet<>(Arrays.asList(
                "FrameLayout", "LinearLayout", "RelativeLayout",
                "android.widget.ImageView", "android.widget.TextView",
                "android.widget.Chronometer", "android.widget.ViewFlipper"));

        for (String layoutName : Arrays.asList("xiaomi_rear_card.xml", "xiaomi_rear_card_aod.xml")) {
            File xmlFile = resolveProjectFile("src/main/res/layout/" + layoutName);
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setNamespaceAware(false);
            Document doc = dbf.newDocumentBuilder().parse(xmlFile);
            Element root = doc.getDocumentElement();
            assertNotNull(root);

            boolean[] foundHardcoded105dpCutoutMargin = {false};
            Map<String, Element> byId = new HashMap<>();
            inspectElementTree(root, layoutName, forbiddenShortTags, allowedTags, foundHardcoded105dpCutoutMargin, byId);
            assertFalse(layoutName + " must NOT use hardcoded 105dp marginStart (collapses under custom low DPI)",
                    foundHardcoded105dpCutoutMargin[0]);

            Element contentHostEl = byId.get("xiaomi_rear_content_host");
            Element cutoutSpacerEl = byId.get("xiaomi_rear_cutout_spacer");
            Element contentPanelEl = "xiaomi_rear_card.xml".equals(layoutName)
                    ? byId.get("xiaomi_rear_content_panel")
                    : byId.get("xiaomi_rear_aod_content_panel");
            assertNotNull(layoutName + " must declare DPI-invariant xiaomi_rear_content_host", contentHostEl);
            assertNotNull(layoutName + " must declare DPI-invariant xiaomi_rear_cutout_spacer", cutoutSpacerEl);
            assertNotNull(layoutName + " must declare right content panel", contentPanelEl);
            assertEquals("1000", contentHostEl.getAttribute("android:weightSum"));
            assertEquals("0dp", cutoutSpacerEl.getAttribute("android:layout_width"));
            assertEquals("303", cutoutSpacerEl.getAttribute("android:layout_weight"));
            assertEquals("0dp", contentPanelEl.getAttribute("android:layout_width"));
            assertEquals("697", contentPanelEl.getAttribute("android:layout_weight"));

            Element carEl = byId.get("xiaomi_rear_car_image");
            assertNotNull(layoutName + " must contain xiaomi_rear_car_image", carEl);
            String carWidthAttr = carEl.getAttribute("android:layout_width");
            assertTrue(layoutName + " car fallback width should be >= 150dp showcase size, got " + carWidthAttr,
                    carWidthAttr.endsWith("dp") && Integer.parseInt(carWidthAttr.replace("dp", "")) >= 150);

            Element heroEl = byId.get("xiaomi_rear_hero");
            assertNotNull(layoutName + " must contain xiaomi_rear_hero", heroEl);
            assertEquals("match_parent", heroEl.getAttribute("android:layout_width"));
            assertFalse(layoutName + " xiaomi_rear_hero must NOT set XML autoSizeTextType=uniform (blocks runtime COMPLEX_UNIT_PX setTextSize in AOSP TextView)",
                    "uniform".equalsIgnoreCase(heroEl.getAttribute("android:autoSizeTextType")));
            assertFalse(layoutName + " xiaomi_rear_hero must NOT set singleLine=true",
                    "true".equalsIgnoreCase(heroEl.getAttribute("android:singleLine")));
            assertFalse(layoutName + " xiaomi_rear_hero must use fixed fallback height rather than wrap_content",
                    "wrap_content".equalsIgnoreCase(heroEl.getAttribute("android:layout_height")));

            Element titleEl = byId.get("xiaomi_rear_title");
            assertNotNull(layoutName + " must contain xiaomi_rear_title", titleEl);
            assertFalse(layoutName + " xiaomi_rear_title must NOT set XML autoSizeTextType=uniform",
                    "uniform".equalsIgnoreCase(titleEl.getAttribute("android:autoSizeTextType")));
            assertFalse(layoutName + " xiaomi_rear_title must NOT set singleLine=true",
                    "true".equalsIgnoreCase(titleEl.getAttribute("android:singleLine")));

            Element ringsHostEl = byId.get("xiaomi_rear_lens_rings_host");
            Element ringsImgEl = byId.get("xiaomi_rear_lens_rings");
            assertNotNull(layoutName + " must declare DPI-invariant dual-lens ring host", ringsHostEl);
            assertNotNull(layoutName + " must declare dual-lens ring ImageView", ringsImgEl);
            assertEquals("1000", ringsHostEl.getAttribute("android:weightSum"));
            assertEquals("330", ringsImgEl.getAttribute("android:layout_weight"));
        }

        assertEquals(4, XiaomiRearScreenModel.MAX_QUICK_SLOTS);
        assertEquals("com.otrong.carcontrol.phone.XIAOMI_REAR_SLOT_3", XiaomiRearActionReceiver.ACTION_SLOT_3);

        File activeXml = resolveProjectFile("src/main/res/layout/xiaomi_rear_card.xml");
        Document activeDoc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(activeXml);
        Map<String, Element> activeIds = new HashMap<>();
        inspectElementTree(activeDoc.getDocumentElement(), "xiaomi_rear_card.xml",
                forbiddenShortTags, allowedTags, new boolean[]{false}, activeIds);

        for (int i = 0; i < 4; i++) {
            assertNotNull("Slot " + i + " must declare centered icon ImageView",
                    activeIds.get("xiaomi_rear_slot" + i + "_icon"));
            assertNull("Slot " + i + " must NOT declare any button text label (caption-free pure icon mode)",
                    activeIds.get("xiaomi_rear_slot" + i + "_label"));
            assertNotNull(activeIds.get("xiaomi_rear_slot" + i + "_bg_idle"));
            assertNotNull(activeIds.get("xiaomi_rear_slot" + i + "_bg_active"));
            assertNotNull(activeIds.get("xiaomi_rear_slot" + i + "_bg_warn"));
            assertNotNull(activeIds.get("xiaomi_rear_slot" + i + "_bg_dim"));
        }

        Element refreshEl = activeIds.get("xiaomi_rear_refresh_btn");
        Element statusRowEl = activeIds.get("xiaomi_rear_status_row");
        Element buttonRowEl = activeIds.get("xiaomi_rear_button_row");
        assertNotNull(refreshEl);
        assertNotNull(statusRowEl);
        assertNotNull(buttonRowEl);
        assertTrue("Refresh button must reside inside top xiaomi_rear_status_row",
                isDescendantOf(refreshEl, statusRowEl));
        assertFalse("Refresh button must NOT occupy the bottom 4-slot quick-action dock",
                isDescendantOf(refreshEl, buttonRowEl));

        for (String drawableName : Arrays.asList(
                "bg_xiaomi_rear_pill.xml",
                "bg_xiaomi_rear_pill_active.xml",
                "bg_xiaomi_rear_pill_warn.xml",
                "bg_xiaomi_rear_pill_dim.xml",
                "bg_xiaomi_rear_refresh_chip.xml")) {
            File dFile = resolveProjectFile("src/main/res/drawable/" + drawableName);
            String xml = new String(Files.readAllBytes(dFile.toPath()), StandardCharsets.UTF_8);
            assertFalse(drawableName + " must be borderless (no <stroke> tag)", xml.contains("<stroke"));
        }
    }

    private static boolean isDescendantOf(Node child, Node ancestor) {
        Node cursor = child == null ? null : child.getParentNode();
        while (cursor != null) {
            if (cursor == ancestor) return true;
            cursor = cursor.getParentNode();
        }
        return false;
    }

    private static void inspectElementTree(
            Element el,
            String layoutName,
            Set<String> forbiddenShortTags,
            Set<String> allowedTags,
            boolean[] found105dpMargin,
            Map<String, Element> byId) {
        String tag = el.getTagName();
        assertFalse(layoutName + " contains forbidden unqualified AppCompat-swapped tag <" + tag + ">",
                forbiddenShortTags.contains(tag));
        assertTrue(layoutName + " contains unexpected RemoteViews tag <" + tag + ">",
                allowedTags.contains(tag));
        if ("105dp".equals(el.getAttribute("android:layout_marginStart"))) {
            found105dpMargin[0] = true;
        }
        String rawId = el.getAttribute("android:id");
        if (rawId != null && rawId.startsWith("@+id/")) {
            byId.put(rawId.substring("@+id/".length()), el);
        }
        NodeList children = el.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child instanceof Element) {
                inspectElementTree((Element) child, layoutName, forbiddenShortTags, allowedTags, found105dpMargin, byId);
            }
        }
    }

    @Test
    public void resolvesDualLensCutoutGeometryAndDualEnergyEvFuelNeonRingsWithoutPlaceholderFabrication() {
        // 1. BYD PHEV charging (34% EV + 53% Fuel, matching reference photo): Top = EV charging mint, Bottom = Fuel amber
        VehicleStatus bydCharging = new VehicleStatus(
                595, 75, 520, 34, 53, "充电剩余2小时26分钟", 1700000000L, "12-29 09:08");
        XiaomiRearScreenModel.LensRingsSpec bydRings = XiaomiRearScreenModel.resolveLensRings(
                XiaomiRearScreenModel.LensRingMode.AUTO, VehicleType.CAR, bydCharging, null);
        assertTrue(bydRings.isVisible());
        assertTrue(bydRings.topRing().hasProgress());
        assertEquals(34, bydRings.topRing().percent());
        assertEquals(XiaomiRearScreenModel.LensRingTheme.ELECTRIC_CHARGING, bydRings.topRing().theme());
        assertTrue(bydRings.bottomRing().hasProgress());
        assertEquals(53, bydRings.bottomRing().percent());
        assertEquals(XiaomiRearScreenModel.LensRingTheme.FUEL_AMBER, bydRings.bottomRing().theme());

        // 2. Pure EV (86% EV, no fuel): AUTO lights top lens EV% + subtle bottom track; DUAL_MIRROR lights both lenses
        VehicleStatus pureEv = new VehicleStatus(482, 482, null, 86, null, "已驻车", 1700000000L, "22:25");
        XiaomiRearScreenModel.LensRingsSpec evAuto = XiaomiRearScreenModel.resolveLensRings(
                XiaomiRearScreenModel.LensRingMode.AUTO, VehicleType.CAR, pureEv, null);
        assertTrue(evAuto.topRing().hasProgress());
        assertEquals(86, evAuto.topRing().percent());
        assertEquals(XiaomiRearScreenModel.LensRingTheme.ELECTRIC_MINT, evAuto.topRing().theme());
        assertFalse("Pure EV AUTO bottom lens must not fabricate fake fuel progress", evAuto.bottomRing().hasProgress());
        assertTrue(evAuto.bottomRing().showTrack());

        XiaomiRearScreenModel.LensRingsSpec evMirror = XiaomiRearScreenModel.resolveLensRings(
                XiaomiRearScreenModel.LensRingMode.DUAL_MIRROR, VehicleType.CAR, pureEv, null);
        assertTrue(evMirror.topRing().hasProgress());
        assertTrue(evMirror.bottomRing().hasProgress());
        assertEquals(86, evMirror.bottomRing().percent());

        // 3. Pure ICE fuel car (68% fuel): AUTO lights bottom lens Fuel% + subtle top track
        VehicleStatus pureFuel = new VehicleStatus(510, null, 510, null, 68, "已驻车", 1700000000L, "18:00");
        XiaomiRearScreenModel.LensRingsSpec fuelAuto = XiaomiRearScreenModel.resolveLensRings(
                XiaomiRearScreenModel.LensRingMode.AUTO, VehicleType.CAR, pureFuel, null);
        assertFalse(fuelAuto.topRing().hasProgress());
        assertTrue(fuelAuto.bottomRing().hasProgress());
        assertEquals(68, fuelAuto.bottomRing().percent());
        assertEquals(XiaomiRearScreenModel.LensRingTheme.FUEL_AMBER, fuelAuto.bottomRing().theme());

        // 4. Low battery alert (12% EV) & km-only status without real percentage (must NOT fabricate 50%!)
        VehicleStatus lowEv = new VehicleStatus(60, 60, null, 12, null, "已驻车", 1700000000L, "18:00");
        XiaomiRearScreenModel.LensRingsSpec lowSpec = XiaomiRearScreenModel.resolveLensRings(
                XiaomiRearScreenModel.LensRingMode.AUTO, VehicleType.CAR, lowEv, null);
        assertEquals(XiaomiRearScreenModel.LensRingTheme.LOW_ALERT, lowSpec.topRing().theme());

        VehicleStatus kmOnlyNoPercent = new VehicleStatus(300, 300, null, null, null, "已驻车", 1700000000L, "18:00");
        XiaomiRearScreenModel.LensRingsSpec noPctSpec = XiaomiRearScreenModel.resolveLensRings(
                XiaomiRearScreenModel.LensRingMode.AUTO, VehicleType.CAR, kmOnlyNoPercent, null);
        assertFalse("Must never fabricate fake 50% ring when official widget reports km without %",
                noPctSpec.isVisible());

        // 5. Cutout geometry solver: dual individual camera cutouts vs merged left cutout vs fine-tune clamping
        XiaomiRearScreenModel.LensGeometry dualCutoutGeo = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                976, 596,
                Arrays.asList(new int[]{28, 18, 272, 262}, new int[]{28, 326, 272, 570}),
                XiaomiRearScreenModel.LensRingScale.STANDARD,
                XiaomiRearScreenModel.LensRingOffset.CENTER);
        assertEquals(150f / 976f, dualCutoutGeo.topCxRatio(), 0.004f);
        assertEquals(140f / 596f, dualCutoutGeo.topCyRatio(), 0.004f);
        assertEquals(448f / 596f, dualCutoutGeo.botCyRatio(), 0.004f);

        XiaomiRearScreenModel.LensGeometry shiftedRightExpanded = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                904, 572,
                Arrays.asList(new int[]{0, 12, 274, 560}),
                XiaomiRearScreenModel.LensRingScale.EXPANDED,
                XiaomiRearScreenModel.LensRingOffset.RIGHT);
        float aspect17Pro = 904f / 572f;
        float rightEdgeRatio = shiftedRightExpanded.topCxRatio() + (shiftedRightExpanded.ringRadiusHeightRatio() / aspect17Pro);
        assertTrue("Expanded + right-shifted ring must stay safely inside 33.0% left overlay strip",
                rightEdgeRatio < XiaomiRearScreenModel.LENS_RING_STRIP_WIDTH_RATIO);

        // 6. Config persistence round-trip for lens ring mode, scale, and offset
        SharedPreferences prefs = createInMemoryPrefs();
        XiaomiRearScreenModel.saveLensRingMode(prefs, XiaomiRearScreenModel.LensRingMode.DUAL_MIRROR);
        XiaomiRearScreenModel.saveLensRingScale(prefs, XiaomiRearScreenModel.LensRingScale.COMPACT);
        XiaomiRearScreenModel.saveLensRingOffset(prefs, XiaomiRearScreenModel.LensRingOffset.LEFT);
        XiaomiRearScreenModel.Config loaded = XiaomiRearScreenModel.loadConfig(prefs, "BYD#v1", true);
        assertEquals(XiaomiRearScreenModel.LensRingMode.DUAL_MIRROR, loaded.lensRingMode());
        assertEquals(XiaomiRearScreenModel.LensRingScale.COMPACT, loaded.lensRingScale());
        assertEquals(XiaomiRearScreenModel.LensRingOffset.LEFT, loaded.lensRingOffset());
    }
    @Test
    public void calibratesXiaomi17ProMergedCutoutCentersPreventsFitXyEllipseSquishAndFormatsDualEnergyHeroWithoutTruncation() {
        // 1. Real Xiaomi 17 Pro (904x572) merged left-edge DisplayCutout [0, 0, 294, 572]:
        // Must align symmetrically to true physical camera centers (topCy ~ 0.2576, botCy ~ 0.7466) and clear physical 0.2148f black hole
        XiaomiRearScreenModel.LensGeometry merged17Pro = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                904, 572,
                Collections.singletonList(new int[]{0, 0, 294, 572}),
                XiaomiRearScreenModel.LensRingScale.STANDARD,
                XiaomiRearScreenModel.LensRingOffset.CENTER);
        assertEquals(904f / 572f, merged17Pro.displayAspect(), 0.001f);
        assertEquals(0.1672f, merged17Pro.topCxRatio(), 0.003f);
        assertEquals(0.2576f, merged17Pro.topCyRatio(), 0.002f);
        assertEquals(0.7466f, merged17Pro.botCyRatio(), 0.002f);
        assertTrue("Standard ring radius must clear 0.2148f physical camera mask on all 360 degrees",
                merged17Pro.ringRadiusHeightRatio() >= 0.224f);
        assertTrue("Top and bottom rings must keep clean separation inside inter-camera AMOLED bridge",
                (merged17Pro.topCyRatio() + merged17Pro.ringRadiusHeightRatio())
                        < (merged17Pro.botCyRatio() - merged17Pro.ringRadiusHeightRatio() - 0.012f));

        // Even COMPACT scale must stay strictly outside the 0.2148f physical camera mask
        XiaomiRearScreenModel.LensGeometry compact17Pro = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                904, 572,
                Collections.singletonList(new int[]{0, 0, 294, 572}),
                XiaomiRearScreenModel.LensRingScale.COMPACT,
                XiaomiRearScreenModel.LensRingOffset.CENTER);
        assertTrue("Compact ring radius must still clear 0.2148f physical camera cutout",
                compact17Pro.ringRadiusHeightRatio() > 0.218f);

        // Left-edge-extended Android dual safe-inset cutouts [0, 26, 273, 271] & [0, 296, 273, 541] must NOT pull cx left by 13px
        XiaomiRearScreenModel.LensGeometry edgeExtendedDual = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                904, 572,
                Arrays.asList(new int[]{0, 26, 273, 271}, new int[]{0, 296, 273, 541}),
                XiaomiRearScreenModel.LensRingScale.STANDARD,
                XiaomiRearScreenModel.LensRingOffset.CENTER);
        assertEquals((273f - 245f * 0.5f) / 904f, edgeExtendedDual.topCxRatio(), 0.003f);

        // Verify fitXY pre-compensation yields exact 1:1 on-screen circularity (rx_screen == ry_screen) on both 904x572 and 976x596
        for (int[] dims : Arrays.asList(new int[]{904, 572}, new int[]{976, 596})) {
            int dw = dims[0];
            int dh = dims[1];
            XiaomiRearScreenModel.LensGeometry g = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                    dw, dh, Collections.<int[]>emptyList(),
                    XiaomiRearScreenModel.LensRingScale.STANDARD,
                    XiaomiRearScreenModel.LensRingOffset.CENTER);
            float stripRatio = XiaomiRearScreenModel.LENS_RING_STRIP_WIDTH_RATIO;
            float rxBmp = (g.ringRadiusHeightRatio() / (stripRatio * g.displayAspect())) * XiaomiRearScreenModel.LENS_RING_BMP_W_PX;
            float ryBmp = g.ringRadiusHeightRatio() * XiaomiRearScreenModel.LENS_RING_BMP_H_PX;
            float rxScreen = rxBmp * ((stripRatio * dw) / XiaomiRearScreenModel.LENS_RING_BMP_W_PX);
            float ryScreen = ryBmp * ((float) dh / XiaomiRearScreenModel.LENS_RING_BMP_H_PX);
            assertEquals("On-screen fitXY horizontal radius must equal vertical radius on " + dw + "x" + dh,
                    ryScreen, rxScreen, 0.02f);
        }

        // 2. Dual-energy PHEV (大叔的宋pro: 168 km, 95% EV + 8% Fuel) complete hero telemetry & adaptive text sizing
        VehicleStatus songProPhev = new VehicleStatus(
                168, 98, 70, 95, 8, "", 1700000000L, "12-29 12:36");
        List<PhoneCockpitCard.TileModel> bydSplitLockTiles = Arrays.asList(
                new PhoneCockpitCard.TileModel(CarAction.UNLOCK, CarAction.UNLOCK, "解锁", "", true, false, true, ""),
                new PhoneCockpitCard.TileModel(CarAction.TRUNK, CarAction.TRUNK, "后备箱", "", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.LOCK, CarAction.LOCK, "上锁", "", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.CLIMATE, CarAction.CLIMATE, "空调", "", true, false, false, ""));
        PhoneCockpitCard.Model songProBarsHiddenModel = new PhoneCockpitCard.Model(
                true, "大叔的宋pro", "", PhoneCockpitCard.StatusTone.NORMAL,
                "168", "km", "综合续航", true, WearDialConfig.CarMode.CUSTOM, 1.0f,
                Collections.<PhoneCockpitCard.EnergyBarModel>emptyList(),
                "12-29 12:36", true, false, true, bydSplitLockTiles,
                VehicleType.CAR, Collections.<PhoneCockpitCard.FleetCapsuleModel>emptyList(), "");

        String phevHero = XiaomiRearScreenModel.formatRearHeroLine(songProBarsHiddenModel, songProPhev);
        assertEquals("168 km · 电95% 油8%", phevHero);
        assertEquals("12-29 12:36", XiaomiRearScreenModel.formatRearSubtitle(songProBarsHiddenModel, "", ""));

        float singleSp = XiaomiRearScreenModel.recommendRearHeroTextSizeSp("168 km · 95%");
        float phevSp = XiaomiRearScreenModel.recommendRearHeroTextSizeSp(phevHero);
        float longPhevSp = XiaomiRearScreenModel.recommendRearHeroTextSizeSp("1303 km · 电100% 油100%");
        assertEquals(16.5f, singleSp, 0.01f);
        assertTrue("Dual-energy PHEV hero text size should step down smoothly to fit clock-safe header",
                phevSp >= 13.5f && phevSp <= 15.0f);
        assertTrue("4-digit dual-100% PHEV hero text size should step down further without truncation",
                longPhevSp >= 11.5f && longPhevSp <= 13.0f);

        // Stateful lock tile enriches empty motion subtitle without inventing state for stateless split-lock
        List<PhoneCockpitCard.TileModel> statefulLockTiles = Collections.singletonList(
                new PhoneCockpitCard.TileModel(CarAction.LOCK, CarAction.LOCK, "解锁", "已上锁", true, false, false, ""));
        PhoneCockpitCard.Model statefulParkedModel = new PhoneCockpitCard.Model(
                true, "吉利汽车", "", PhoneCockpitCard.StatusTone.NORMAL,
                "482", "km", "纯电续航", true, WearDialConfig.CarMode.AUTO, 1.0f,
                Collections.singletonList(new PhoneCockpitCard.EnergyBarModel("纯电", "482 km · 86%", 86, false)),
                "12-28 22:25", true, false, true, statefulLockTiles,
                VehicleType.CAR, Collections.<PhoneCockpitCard.FleetCapsuleModel>emptyList(), "");
        assertEquals("已上锁 · 12-28 22:25", XiaomiRearScreenModel.formatRearSubtitle(statefulParkedModel, "", ""));

        // 3. Single-percent hybrid (real EV% + fuelKm only) and pure-fuel cars explicitly distinguish 电% vs 油%,
        //    while km-only PHEVs (Voyah 4x2 FB-261229-D8KW) emit zero fabricated percentage
        VehicleStatus erevEvPctOnly = new VehicleStatus(
                Integer.valueOf(730), Integer.valueOf(110), Integer.valueOf(620),
                Integer.valueOf(58), null, "已驻车", 1700000000L, "13:14");
        PhoneCockpitCard.Model erevModel = new PhoneCockpitCard.Model(
                true, "深蓝", "已驻车", PhoneCockpitCard.StatusTone.NORMAL,
                "730", "km", "综合续航", true, WearDialConfig.CarMode.AUTO, 1.0f,
                Collections.<PhoneCockpitCard.EnergyBarModel>emptyList(),
                "13:14", true, false, true, statefulLockTiles,
                VehicleType.CAR, Collections.<PhoneCockpitCard.FleetCapsuleModel>emptyList(), "");
        assertEquals("730 km · 电58%", XiaomiRearScreenModel.formatRearHeroLine(erevModel, erevEvPctOnly));
        assertEquals("电110km · 油620km · 已驻车",
                XiaomiRearScreenModel.formatRearSubtitle(erevModel, erevEvPctOnly, "", ""));
        assertEquals("电98km · 油70km · 12-29 12:36",
                XiaomiRearScreenModel.formatRearSubtitle(songProBarsHiddenModel, songProPhev, "", ""));
        assertEquals("再点一次确认「解锁」",
                XiaomiRearScreenModel.formatRearSubtitle(erevModel, erevEvPctOnly, "", "解锁"));
        assertEquals("已转交深蓝汽车，请核对车况",
                XiaomiRearScreenModel.formatRearSubtitle(erevModel, erevEvPctOnly, "已转交深蓝汽车，请核对车况", ""));
        assertEquals("730 km · 电58%",
                WearDialStudioModel.formatRearPreviewHeroLine("730", "km", false, 58, 0, true));

        VehicleStatus pureFuelWithPct = new VehicleStatus(
                Integer.valueOf(553), null, Integer.valueOf(553),
                null, Integer.valueOf(75), "已驻车", 1700000000L, "16:00");
        PhoneCockpitCard.Model fuelModel = new PhoneCockpitCard.Model(
                true, "红旗", "已驻车", PhoneCockpitCard.StatusTone.NORMAL,
                "553", "km", "燃油续航", true, WearDialConfig.CarMode.AUTO, 1.0f,
                Collections.<PhoneCockpitCard.EnergyBarModel>emptyList(),
                "16:00", true, false, true, statefulLockTiles,
                VehicleType.CAR, Collections.<PhoneCockpitCard.FleetCapsuleModel>emptyList(), "");
        assertEquals("553 km · 油75%", XiaomiRearScreenModel.formatRearHeroLine(fuelModel, pureFuelWithPct));
        assertEquals("553 km · 油75%",
                WearDialStudioModel.formatRearPreviewHeroLine("553", "km", false, 0, 75, true));

        VehicleStatus voyahKmOnly = new VehicleStatus(
                Integer.valueOf(178), Integer.valueOf(170), Integer.valueOf(8),
                null, null, "", 1700000000L, "13:12");
        PhoneCockpitCard.Model voyahModel = new PhoneCockpitCard.Model(
                true, "岚图", "", PhoneCockpitCard.StatusTone.NORMAL,
                "178", "km", "综合续航", true, WearDialConfig.CarMode.AUTO, 1.0f,
                Collections.<PhoneCockpitCard.EnergyBarModel>emptyList(),
                "13:12", true, false, true, statefulLockTiles,
                VehicleType.CAR, Collections.<PhoneCockpitCard.FleetCapsuleModel>emptyList(), "");
        assertEquals("178 km", XiaomiRearScreenModel.formatRearHeroLine(voyahModel, voyahKmOnly));
        assertEquals("电170km · 油8km · 已上锁",
                XiaomiRearScreenModel.formatRearSubtitle(voyahModel, voyahKmOnly, "", ""));
    }


    @Test
    public void manifestDeclaresSubScreenCenterVisibilityAndUiContainsZeroRootOrShizukuJargon() throws Exception {
        File manifestFile = resolveProjectFile("src/main/AndroidManifest.xml");
        String manifestXml = new String(Files.readAllBytes(manifestFile.toPath()), StandardCharsets.UTF_8);
        assertTrue("AndroidManifest.xml <queries> must declare com.xiaomi.subscreencenter for Android 11-16 package visibility",
                manifestXml.contains("<package android:name=\"com.xiaomi.subscreencenter\" />"));

        for (String rel : Arrays.asList(
                "src/main/java/com/otrong/carcontrol/phone/XiaomiRearStagePageView.java",
                "src/main/java/com/otrong/carcontrol/phone/XiaomiRearDisplayHelper.java",
                "src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java")) {
            File src = resolveProjectFile(rel);
            String content = new String(Files.readAllBytes(src.toPath()), StandardCharsets.UTF_8);
            assertFalse(rel + " must not mention 免 Root", content.contains("免 Root") || content.contains("免root"));
            assertFalse(rel + " must not mention 零 Root", content.contains("零 Root") || content.contains("零root"));
            assertFalse(rel + " must not mention Shizuku in rear-screen UI copy",
                    content.contains("免 Shizuku") || content.contains("零 Shizuku"));
        }
    }

    @Test
    public void matchesBuiltInXiaomiRearDisplayAndVerified17ProModelCodesWhileExcludingSlabAndFoldPhones() {
        assertTrue(XiaomiRearScreenModel.isXiaomiManufacturer("Xiaomi", "Xiaomi"));
        assertTrue(XiaomiRearScreenModel.isXiaomiManufacturer("Xiaomi", "REDMI"));
        assertFalse(XiaomiRearScreenModel.isXiaomiManufacturer("OPPO", "OnePlus"));

        assertTrue(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                1, "内置屏幕", 0, "内置屏幕"));
        // HyperOS 4 Xiaomi 18 Pro (OS4.0.27 / M610BB / 2609BPN61C): Display 1 carries FLAG_OWN_CONTENT_ONLY (128)
        // and may report distinct subscreen / built-in display names from Display 0
        assertTrue(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                1, "副屏", XiaomiRearScreenModel.DISPLAY_FLAG_OWN_CONTENT_ONLY, "内置屏幕"));
        assertTrue(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                1, "背屏", XiaomiRearScreenModel.DISPLAY_FLAG_OWN_CONTENT_ONLY, "Built-in Screen"));
        assertTrue(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                1, "SubScreen", XiaomiRearScreenModel.DISPLAY_FLAG_OWN_CONTENT_ONLY, "Built-in Screen"));
        assertTrue(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                1, "local:4630947134992368257", XiaomiRearScreenModel.DISPLAY_FLAG_OWN_CONTENT_ONLY, "内置屏幕"));
        assertFalse(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                Display.DEFAULT_DISPLAY, "内置屏幕", 0, "内置屏幕"));
        assertFalse(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                2, "内置屏幕", Display.FLAG_PRIVATE, "内置屏幕"));
        assertFalse(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                3, "scrcpy", 0, "内置屏幕"));
        assertFalse(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                4, "Pocket Car Control", XiaomiRearScreenModel.DISPLAY_FLAG_OWN_CONTENT_ONLY, "内置屏幕"));
        assertFalse(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                5, "Overlay #1", 0, "内置屏幕"));
        assertFalse(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                6, "HDMI Screen", Display.FLAG_PRESENTATION, "内置屏幕"));

        // Candidate scoring prefers physical displayId=1 + exact 912x596 (Xiaomi 18 Pro) over arbitrary secondary displays
        int score18Pro = XiaomiRearScreenModel.scoreRearDisplayCandidate(
                1, "副屏", XiaomiRearScreenModel.DISPLAY_FLAG_OWN_CONTENT_ONLY, 912, 596, "内置屏幕", 1220, 2670);
        int scoreVirtual = XiaomiRearScreenModel.scoreRearDisplayCandidate(
                3, "Pocket Car Control", XiaomiRearScreenModel.DISPLAY_FLAG_OWN_CONTENT_ONLY, 720, 1280, "内置屏幕", 1220, 2670);
        assertTrue("Xiaomi 18 Pro Display 1 (912x596) must score strongly positive", score18Pro >= 80);
        assertEquals(-1, scoreVirtual);

        assertTrue(XiaomiRearScreenModel.isCompactRearDisplayDimensions(904, 572, 1220, 2656));
        assertTrue(XiaomiRearScreenModel.isCompactRearDisplayDimensions(912, 596, 1220, 2670));
        assertTrue(XiaomiRearScreenModel.isCompactRearDisplayDimensions(976, 596, 1440, 3200));
        assertTrue(XiaomiRearScreenModel.isCompactRearDisplayDimensions(596, 976, 1220, 2712));
        assertFalse(XiaomiRearScreenModel.isCompactRearDisplayDimensions(1080, 2520, 2224, 2488));

        assertFalse(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                false, true, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "V2405A", "vivo X200 Pro"));
        assertFalse(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                false, false, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "PKB110", "OPPO Find X8"));

        assertFalse(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, false, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "24129PN74C", "Xiaomi 15"));
        assertFalse(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, false, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "25099PN0BC", "Xiaomi 17"));
        assertFalse(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, false, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "25099PN0BC", ""));
        assertFalse(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, false, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "24117RK2CC", "REDMI K80"));
        assertFalse(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, false, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "23116PN5BC", ""));

        assertFalse(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, true, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "24072PX77C", "Xiaomi MIX Fold 4"));
        assertFalse(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, true, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "2405CPX3DC", "Xiaomi MIX Flip"));

        assertTrue(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, false, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "25098PN5AC", ""));
        assertTrue(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, false, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "2509FPN0BC", ""));
        assertTrue(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, false, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "M154FF", ""));
        assertTrue(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, false, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "M610BB", ""));
        assertTrue(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, true, XiaomiRearScreenModel.SubScreenCenterStatus.READY, "2509FPN0BC", "Xiaomi 17 Pro"));
        assertTrue(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, false, XiaomiRearScreenModel.SubScreenCenterStatus.READY, "M1544F", "Xiaomi 18 Pro"));
        // Retail Xiaomi 18 Pro (2609BPN61C/G/I, codename madrid) & 18 Pro Max (2611FPNFAC/G/R, codename hongkong)
        assertTrue(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, false, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "2609BPN61C", ""));
        assertTrue(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, false, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "2609BPN61G", ""));
        assertTrue(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, false, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "2611FPNFAC", ""));
        assertTrue(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, false, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "UNKNOWN", "", "madrid"));
        assertTrue(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, false, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "UNKNOWN", "", "hongkong"));
        assertTrue(XiaomiRearScreenModel.isLikelyXiaomi18Series("2609BPN61C", "", "madrid"));
        assertTrue(XiaomiRearScreenModel.isLikelyXiaomi18Series("2611FPNFAC", "Xiaomi 18 Pro Max", "hongkong"));
        assertFalse(XiaomiRearScreenModel.isLikelyXiaomi18Series("25098PN5AC", "Xiaomi 17 Pro", "pandora"));

        assertFalse(XiaomiRearScreenModel.shouldShowStudioRearScope(false));
        assertTrue(XiaomiRearScreenModel.shouldShowStudioRearScope(true));
        assertFalse(XiaomiRearScreenModel.shouldShowStageThirdPage(false, false));
        assertFalse(XiaomiRearScreenModel.shouldShowStageThirdPage(false, true));
        assertFalse(XiaomiRearScreenModel.shouldShowStageThirdPage(true, false));
        assertTrue(XiaomiRearScreenModel.shouldShowStageThirdPage(true, true));
    }

    @Test
    public void buildsPureV100RearParamWithoutUnwhitelistedFocusParamOrDestructiveChannelDelete() throws Exception {
        assertEquals("xiaomi_rear_cockpit_card_v2", XiaomiRearCardController.CHANNEL_ID);
        assertEquals("xiaomi_rear_cockpit_card", XiaomiRearCardController.LEGACY_CHANNEL_ID);

        String json = XiaomiRearScreenModel.buildRearParamJson();
        assertEquals("{\"rear_param_v1\":{\"business\":\"live_update_progress\"}}", json);
        JSONObject parsed = new JSONObject(json);
        JSONObject v1 = parsed.getJSONObject("rear_param_v1");
        assertEquals(1, v1.length());
        assertEquals("live_update_progress", v1.getString("business"));

        File ctrlFile = resolveProjectFile("src/main/java/com/otrong/carcontrol/phone/XiaomiRearCardController.java");
        String ctrlSrc = new String(Files.readAllBytes(ctrlFile.toPath()), StandardCharsets.UTF_8);
        assertFalse("Must NEVER attach miui.focus.param to rear notification extras on unwhitelisted APK",
                ctrlSrc.contains("miui.focus.param") || ctrlSrc.contains("EXTRA_FOCUS_PARAM"));
        assertFalse("Must NOT call deleteNotificationChannel which resets user lockscreen grants on HyperOS",
                ctrlSrc.contains("deleteNotificationChannel("));
        assertFalse("Must NOT force Notification.CATEGORY_STATUS on v1.0.0 rear card notification",
                ctrlSrc.contains("CATEGORY_STATUS"));

        int maxRvBytes = XiaomiRearScreenModel.estimateSingleRvBitmapBytes(
                XiaomiRearScreenModel.CAR_THUMB_MAX_W_PX,
                XiaomiRearScreenModel.CAR_THUMB_MAX_H_PX,
                true,
                XiaomiRearScreenModel.MAX_QUICK_SLOTS,
                true);
        assertEquals(432_000, maxRvBytes);
        assertTrue("Single RemoteViews bitmap payload (car + bg + 4 slot icons + dual-lens rings) must stay below 500 KB",
                maxRvBytes < XiaomiRearScreenModel.MAX_SINGLE_RV_BITMAP_BYTES);
    }

    @Test
    public void migratesLegacyFalsePreviewPagePrefOnceWhileRespectingSubsequentUserOffToggle() {
        SharedPreferences legacyPrefs = createInMemoryPrefs();
        legacyPrefs.edit()
                .putBoolean(XiaomiRearScreenModel.KEY_ENABLED, true)
                .putBoolean(XiaomiRearScreenModel.KEY_PREVIEW_PAGE, false)
                .apply();

        XiaomiRearScreenModel.Config healed = XiaomiRearScreenModel.loadConfig(legacyPrefs, "GALAXY#v1", true);
        assertTrue("Legacy v1.0.0-v1.0.3 false previewPage pref must auto-heal to true on supported rear-screen device",
                healed.previewPageEnabled());
        assertTrue(legacyPrefs.getBoolean(XiaomiRearScreenModel.KEY_PREVIEW_PAGE_MIGRATED_V2, false));

        XiaomiRearScreenModel.savePreviewPageEnabled(legacyPrefs, false);
        XiaomiRearScreenModel.Config afterUserTurnedOff = XiaomiRearScreenModel.loadConfig(legacyPrefs, "GALAXY#v1", true);
        assertFalse("Intentional user OFF toggle after migration must remain respected",
                afterUserTurnedOff.previewPageEnabled());

        SharedPreferences slabPrefs = createInMemoryPrefs();
        slabPrefs.edit().putBoolean(XiaomiRearScreenModel.KEY_PREVIEW_PAGE, false).apply();
        XiaomiRearScreenModel.Config slabCfg = XiaomiRearScreenModel.loadConfig(slabPrefs, "GALAXY#v1", false);
        assertFalse(slabCfg.previewPageEnabled());
        assertFalse(slabPrefs.getBoolean(XiaomiRearScreenModel.KEY_PREVIEW_PAGE_MIGRATED_V2, false));
    }

    @Test
    public void classifiesXiaomi17ProVs18ProSubScreenCenterVersionsAndFiltersSafeSettingsActivities() {
        assertEquals(
                XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED,
                XiaomiRearScreenModel.evaluateSubScreenCenterStatus(false, 0L, null));
        assertEquals(
                XiaomiRearScreenModel.SubScreenCenterStatus.LEGACY_BLOCKED,
                XiaomiRearScreenModel.evaluateSubScreenCenterStatus(true, 425_101_509L, "RELEASE-1.0.2510150900"));
        assertEquals(
                XiaomiRearScreenModel.SubScreenCenterStatus.LEGACY_BLOCKED,
                XiaomiRearScreenModel.evaluateSubScreenCenterStatus(true, 0L, "RELEASE-1.0.2608211200"));
        assertEquals(
                XiaomiRearScreenModel.SubScreenCenterStatus.TRANSITIONAL,
                XiaomiRearScreenModel.evaluateSubScreenCenterStatus(true, 426_091_816L, "RELEASE-1.0.2609181612"));
        assertEquals(
                XiaomiRearScreenModel.SubScreenCenterStatus.READY,
                XiaomiRearScreenModel.evaluateSubScreenCenterStatus(true, 426_121_015L, "RELEASE-1.0.2612101509"));
        assertEquals("1.0.261210",
                XiaomiRearScreenModel.formatSubScreenVersionShort("RELEASE-1.0.2612101509", 426_121_015L));
        // HyperOS semantic 4.0.x branch (FB-261229-F2N8: versionName "4.0.8.0" with non-date versionCode) must be READY
        assertEquals(
                XiaomiRearScreenModel.SubScreenCenterStatus.READY,
                XiaomiRearScreenModel.evaluateSubScreenCenterStatus(true, 40_008_000L, "4.0.8.0"));
        assertEquals(
                XiaomiRearScreenModel.SubScreenCenterStatus.READY,
                XiaomiRearScreenModel.evaluateSubScreenCenterStatus(true, 4_008_000L, "RELEASE-4.0.8.0"));
        assertEquals("4.0.8.0",
                XiaomiRearScreenModel.formatSubScreenVersionShort("4.0.8.0", 40_008_000L));
        assertTrue(XiaomiRearScreenModel.buildStep4VersionGuideBody().contains("4.0.x"));

        assertTrue(XiaomiRearScreenModel.isLikelyXiaomi17Series("25098PN5AC", ""));
        assertTrue(XiaomiRearScreenModel.isLikelyXiaomi17Series("2509FPN0BC", ""));
        assertTrue(XiaomiRearScreenModel.isLikelyXiaomi17Series("2509FPN0BC", "Xiaomi 17 Pro"));
        assertTrue(XiaomiRearScreenModel.isLikelyXiaomi17Series("Xiaomi 17 Pro Max", ""));
        assertFalse(XiaomiRearScreenModel.isLikelyXiaomi17Series("25099PN0BC", "Xiaomi 17"));
        assertFalse(XiaomiRearScreenModel.isLikelyXiaomi17Series("M1544F", "Xiaomi 18 Pro"));

        assertEquals(Boolean.TRUE, XiaomiRearScreenModel.parseNullableToggleSetting("1"));
        assertEquals(Boolean.FALSE, XiaomiRearScreenModel.parseNullableToggleSetting("0"));
        assertNull(XiaomiRearScreenModel.parseNullableToggleSetting(null));
        assertNull(XiaomiRearScreenModel.parseNullableToggleSetting(""));

        assertFalse(XiaomiRearScreenModel.isSafeSubScreenSettingsActivityName(
                "com.xiaomi.subscreencenter.SubScreenLauncher"));
        assertFalse(XiaomiRearScreenModel.isSafeSubScreenSettingsActivityName(
                "com.xiaomi.subscreencenter.MainPanel"));
        assertTrue(XiaomiRearScreenModel.isSafeSubScreenSettingsActivityName(
                "com.xiaomi.subscreencenter.settings.SubScreenSettingsActivity"));
        assertTrue(XiaomiRearScreenModel.isSafeSubScreenSettingsActivityName(
                "com.android.settings.SubScreenSettings"));
    }

    @Test
    public void environmentHealthSurfacesActionable17ProAndChannelBlockersWithoutFalseAlarmsOn18Pro() {
        XiaomiRearDisplayHelper.EnvironmentHealth healthy18Pro = new XiaomiRearDisplayHelper.EnvironmentHealth(
                true, false, true, 1, false,
                true, true, true, true,
                Boolean.TRUE, Boolean.TRUE, Boolean.TRUE, true,
                XiaomiRearScreenModel.SubScreenCenterStatus.READY,
                426_121_015L, "1.0.261210");
        assertTrue(healthy18Pro.channelReady());
        assertTrue(healthy18Pro.allCriticalReady());
        assertFalse(healthy18Pro.hasDetectedRearBlocker());
        assertEquals("", healthy18Pro.primaryIssueBanner(true, false));
        assertEquals(XiaomiRearDisplayHelper.IssueActionKind.NONE, healthy18Pro.primaryIssueAction(true, false));

        assertEquals(
                XiaomiRearDisplayHelper.IssueActionKind.REPOST_CARD,
                healthy18Pro.primaryIssueAction(true, true));

        XiaomiRearDisplayHelper.EnvironmentHealth rearNotifOff = new XiaomiRearDisplayHelper.EnvironmentHealth(
                true, true, true, 1, false,
                true, true, true, true,
                Boolean.TRUE, Boolean.FALSE, Boolean.TRUE, true,
                XiaomiRearScreenModel.SubScreenCenterStatus.READY,
                426_121_015L, "1.0.261210");
        assertEquals(
                XiaomiRearDisplayHelper.IssueActionKind.OPEN_SUBSCREEN_SETTINGS,
                rearNotifOff.primaryIssueAction(true, false));

        XiaomiRearDisplayHelper.EnvironmentHealth legacy17Pro = new XiaomiRearDisplayHelper.EnvironmentHealth(
                true, true, true, 1, false,
                true, true, true, true,
                Boolean.TRUE, null, Boolean.TRUE, true,
                XiaomiRearScreenModel.SubScreenCenterStatus.LEGACY_BLOCKED,
                425_101_509L, "1.0.251015");
        assertEquals(
                XiaomiRearDisplayHelper.IssueActionKind.OPEN_TROUBLESHOOTING_GUIDE,
                legacy17Pro.primaryIssueAction(true, false));

        XiaomiRearDisplayHelper.EnvironmentHealth channelDemoted = new XiaomiRearDisplayHelper.EnvironmentHealth(
                true, true, true, 1, false,
                true, true, true, false,
                Boolean.TRUE, Boolean.TRUE, Boolean.TRUE, true,
                XiaomiRearScreenModel.SubScreenCenterStatus.READY,
                426_121_015L, "1.0.261210");
        assertEquals(
                XiaomiRearDisplayHelper.IssueActionKind.OPEN_CHANNEL_SETTINGS,
                channelDemoted.primaryIssueAction(true, false));
    }

    @Test
    public void doubleTapAntiMistouchGateRequiresSecondTapWithinWindowAndResetsAcrossActionsOrVehicles() {
        XiaomiRearScreenModel.DoubleTapGate gate = new XiaomiRearScreenModel.DoubleTapGate();

        assertEquals(
                XiaomiRearScreenModel.TapOutcome.ARMED_WAIT_SECOND_TAP,
                gate.onSlotTapped(CarAction.LOCK, "GALAXY#v1", true, 1_000L));
        assertEquals(CarAction.LOCK, gate.activePendingAction("GALAXY#v1", 2_500L));
        assertNull(gate.activePendingAction("GALAXY#v2", 2_500L));

        assertEquals(
                XiaomiRearScreenModel.TapOutcome.ARMED_WAIT_SECOND_TAP,
                gate.onSlotTapped(CarAction.TRUNK, "GALAXY#v1", true, 2_800L));
        assertEquals(
                XiaomiRearScreenModel.TapOutcome.EXECUTE_NOW,
                gate.onSlotTapped(CarAction.TRUNK, "GALAXY#v1", true, 4_500L));
        assertNull(gate.activePendingAction("GALAXY#v1", 4_501L));
    }

    @Test
    public void repostDeduplicationSuppressesTimestampChurnDuringAodDozeWhileAllowingTelemetryOrRingChanges() {
        XiaomiRearScreenModel.CardSnapshotKey base = new XiaomiRearScreenModel.CardSnapshotKey(
                "GALAXY#v1", "星舰 7", "865 km · 81%", "已驻车 · 14:26",
                "lock:READY_IDLE:false:h1|engine:ACTIVE:false:h2|", "auto:hash1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, "ELECTRIC_MINT:81+FUEL_AMBER:65", false);

        assertFalse(XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(base, base, true));

        XiaomiRearScreenModel.CardSnapshotKey minorTimeTick = new XiaomiRearScreenModel.CardSnapshotKey(
                "GALAXY#v1", "星舰 7", "865 km · 81%", "已驻车 · 14:27",
                "lock:READY_IDLE:false:h1|engine:ACTIVE:false:h2|", "auto:hash1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, "ELECTRIC_MINT:81+FUEL_AMBER:65", false);
        assertTrue(XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(base, minorTimeTick, true));
        assertFalse(XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(base, minorTimeTick, false));

        XiaomiRearScreenModel.CardSnapshotKey fuelChangedInDoze = new XiaomiRearScreenModel.CardSnapshotKey(
                "GALAXY#v1", "星舰 7", "865 km · 81%", "已驻车 · 14:27",
                "lock:READY_IDLE:false:h1|engine:ACTIVE:false:h2|", "auto:hash1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, "ELECTRIC_MINT:81+FUEL_AMBER:60", false);
        assertTrue("Fuel ring percentage change must trigger repost even during Doze/AOD",
                XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(base, fuelChangedInDoze, false));
    }

    @Test
    public void resolvesFourQuickActionSlotsCompactPillsAndThreePagePaging() {
        List<PhoneCockpitCard.TileModel> tiles = Arrays.asList(
                new PhoneCockpitCard.TileModel(CarAction.LOCK, CarAction.LOCK, "解锁", "已上锁", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.FIND, CarAction.FIND, "寻车", "", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.CLIMATE, CarAction.CLIMATE, "空调", "已开启", true, true, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.WINDOW_VENT, CarAction.WINDOW_VENT, "车窗微开", "", false, false, false, "暂不可用"));

        PhoneCockpitCard.Model geelyModel = new PhoneCockpitCard.Model(
                true, "吉利汽车", "", PhoneCockpitCard.StatusTone.NORMAL,
                "482", "km", "续航", true, WearDialConfig.CarMode.AUTO, 1.0f,
                Arrays.asList(new PhoneCockpitCard.EnergyBarModel("纯电", "482 km · 86%", 86, false)),
                "12/28 22:25", true, false, true, tiles,
                VehicleType.CAR, Collections.emptyList(), "");

        List<PhoneCockpitCard.TileModel> resolved = XiaomiRearScreenModel.resolveDisplaySlots(
                BrandConfig.GALAXY,
                geelyModel,
                Arrays.asList(CarAction.LOCK, CarAction.FIND, CarAction.CLIMATE));
        assertEquals(4, resolved.size());
        assertEquals(CarAction.WINDOW_VENT, resolved.get(3).slotAction());

        assertEquals("1 · 车锁", XiaomiRearScreenModel.formatCompactSlotPillLabel(0, resolved.get(0)));
        assertEquals("2 · 寻车", XiaomiRearScreenModel.formatCompactSlotPillLabel(1, resolved.get(1)));
        assertEquals("3 · 空调", XiaomiRearScreenModel.formatCompactSlotPillLabel(2, resolved.get(2)));
        assertEquals("4 · 窗微开", XiaomiRearScreenModel.formatCompactSlotPillLabel(3, resolved.get(3)));

        assertEquals(
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.resolveSubTabForHotspot(WearDialStudioModel.HotspotTarget.REAR_SLOT_3));
        assertEquals(
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.resolveSubTabForHotspot(WearDialStudioModel.HotspotTarget.REAR_LENS_RINGS));
    }

    @Test
    public void studioAndStagePreviewsEnforceBorderlessFourIconAndDualLensRingDesign() throws Exception {
        File studioSrcFile = resolveProjectFile("src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java");
        String studioSrc = new String(Files.readAllBytes(studioSrcFile.toPath()), StandardCharsets.UTF_8);

        assertFalse("Must remove cross-brand rear-screen toggle copy",
                studioSrc.contains("其他机型开启后亦可"));
        assertTrue("Studio must gate rearScopeButton strictly on rearScreenSupported",
                studioSrc.contains("boolean showRearTab = rearScreenSupported;"));
        assertTrue("Studio preview must wire REAR_SLOT_3 interactive hotspot",
                studioSrc.contains("WearDialStudioModel.HotspotTarget.REAR_SLOT_3"));
        assertTrue("Studio preview must wire REAR_LENS_RINGS interactive hotspot",
                studioSrc.contains("WearDialStudioModel.HotspotTarget.REAR_LENS_RINGS"));

        File stageSrcFile = resolveProjectFile("src/main/java/com/otrong/carcontrol/phone/XiaomiRearStagePageView.java");
        String stageSrc = new String(Files.readAllBytes(stageSrcFile.toPath()), StandardCharsets.UTF_8);
        assertTrue("Stage page card surface must enforce zero border stroke",
                stageSrc.contains("cardSurfaceDrawable.setStroke(0, 0)"));
        assertTrue("Stage page issue banner must enforce zero border stroke",
                stageSrc.contains("issueBannerDrawable.setStroke(0, 0)"));
    }

    @Test
    public void rearScreenGuideIncludesQuarkOfficialUpdatePackageFolderAndShareLink() throws Exception {
        String step4Body = XiaomiRearScreenModel.buildStep4VersionGuideBody();
        assertTrue("Step 4 rear-screen guide must include exact Quark official update package notice",
                step4Body.contains("背屏软件不是最新版的，可去夸克网盘主分享『小米背屏官方软件更新包』目录下载官方更新包"));
        assertTrue("Step 4 rear-screen guide must include main Quark share URL",
                step4Body.contains("https://pan.quark.cn/s/d3dd8ef1cf7a"));
        assertEquals("小米背屏官方软件更新包", XiaomiRearScreenModel.QUARK_REAR_UPDATE_FOLDER);

        File helperSrcFile = resolveProjectFile("src/main/java/com/otrong/carcontrol/phone/XiaomiRearDisplayHelper.java");
        String helperSrc = new String(Files.readAllBytes(helperSrcFile.toPath()), StandardCharsets.UTF_8);
        assertTrue("Troubleshooting sheet must render buildStep4VersionGuideBody()",
                helperSrc.contains("XiaomiRearScreenModel.buildStep4VersionGuideBody()"));
        assertTrue("Troubleshooting sheet must wire 1-tap openQuarkRearUpdateShare button",
                helperSrc.contains("openQuarkRearUpdateShare(context, safeToast)"));
    }

    @Test
    public void calibratesBottomCameraLensRingConcentricityAcross17ProAnd17ProMaxWithoutUpwardDriftOrClampShift() {
        // Real Xiaomi 17 Pro Max / 18 Pro (976x596) subscreencenter 68% dual-ring concentricity calibration:
        // Previously botCy=0.7320f shifted the bottom ring ~8.7 native px too high so 5-7 o'clock clipped into the bottom lens mask.
        XiaomiRearScreenModel.LensGeometry merged17ProMax = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                976, 596,
                Collections.singletonList(new int[]{0, 0, 295, 596}),
                XiaomiRearScreenModel.LensRingScale.STANDARD,
                XiaomiRearScreenModel.LensRingOffset.CENTER);
        assertEquals(976f / 596f, merged17ProMax.displayAspect(), 0.001f);
        assertEquals(0.1554f, merged17ProMax.topCxRatio(), 0.002f);
        assertEquals(0.1554f, merged17ProMax.botCxRatio(), 0.002f);
        assertEquals(0.2576f, merged17ProMax.topCyRatio(), 0.002f);
        assertEquals(0.7466f, merged17ProMax.botCyRatio(), 0.002f);

        // Fallback (empty cutout) on 976x596 must match physical horizontal center without drifting right
        XiaomiRearScreenModel.LensGeometry fallback17ProMax = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                976, 596,
                Collections.<int[]>emptyList(),
                XiaomiRearScreenModel.LensRingScale.STANDARD,
                XiaomiRearScreenModel.LensRingOffset.CENTER);
        assertEquals(0.1556f, fallback17ProMax.topCxRatio(), 0.0025f);
        assertEquals(0.7466f, fallback17ProMax.botCyRatio(), 0.001f);

        // Vertical symmetry & 6-o'clock bottom lens mask clearance across both 904x572 and 976x596
        for (int[] dims : Arrays.asList(new int[]{904, 572}, new int[]{976, 596})) {
            XiaomiRearScreenModel.LensGeometry std = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                    dims[0], dims[1],
                    Collections.singletonList(new int[]{0, 0, 294, dims[1]}),
                    XiaomiRearScreenModel.LensRingScale.STANDARD,
                    XiaomiRearScreenModel.LensRingOffset.CENTER);
            float topMargin = std.topCyRatio();
            float botMargin = 1.0f - std.botCyRatio();
            assertTrue("Top and bottom camera centers must remain vertically symmetric within 0.6% of height",
                    Math.abs(topMargin - botMargin) <= 0.006f);

            float physicalMaskRadiusH = 0.2137f;
            float southRingClearance = (std.botCyRatio() + std.ringRadiusHeightRatio())
                    - (std.botCyRatio() + physicalMaskRadiusH);
            assertTrue("Bottom ring 6-o'clock arc must stay cleanly outside physical camera mask",
                    southRingClearance >= 0.012f);
            assertTrue("Bottom ring 6-o'clock arc must stay inside bottom display border",
                    std.botCyRatio() + std.ringRadiusHeightRatio() <= 0.992f);

            // EXPANDED scale must NEVER push botCy upward via bottom clamp (which would misalign the ring center)
            XiaomiRearScreenModel.LensGeometry expanded = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                    dims[0], dims[1],
                    Collections.singletonList(new int[]{0, 0, 294, dims[1]}),
                    XiaomiRearScreenModel.LensRingScale.EXPANDED,
                    XiaomiRearScreenModel.LensRingOffset.CENTER);
            assertEquals("Expanded scale must keep bottom ring center locked to physical lens center",
                    std.botCyRatio(), expanded.botCyRatio(), 0.0001f);
            assertEquals("Expanded scale must keep top ring center locked to physical lens center",
                    std.topCyRatio(), expanded.topCyRatio(), 0.0001f);
            assertEquals("Expanded scale must never shift topCx leftward into right camera bezel",
                    std.topCxRatio(), expanded.topCxRatio(), 0.0001f);
            assertEquals("Expanded scale must never shift botCx leftward into right camera bezel",
                    std.botCxRatio(), expanded.botCxRatio(), 0.0001f);
            assertTrue("Expanded scale on " + dims[0] + "x" + dims[1] + " must expand radius >= 0.241f to clear bezel",
                    expanded.ringRadiusHeightRatio() >= 0.241f);
            float expRightEdge = expanded.topCxRatio() + (expanded.ringRadiusHeightRatio() / expanded.displayAspect());
            assertTrue("Expanded ring right edge must stay inside 33.0% strip without clipping",
                    expRightEdge < XiaomiRearScreenModel.LENS_RING_STRIP_WIDTH_RATIO);
        }

        // Dual safe-inset cutouts where bottom cutout touches bottom screen edge [0, 322, 273, 596]
        XiaomiRearScreenModel.LensGeometry bottomEdgeDual = XiaomiRearScreenModel.resolveLensGeometryFromCutoutRects(
                976, 596,
                Arrays.asList(new int[]{0, 31, 273, 277}, new int[]{0, 322, 273, 596}),
                XiaomiRearScreenModel.LensRingScale.STANDARD,
                XiaomiRearScreenModel.LensRingOffset.CENTER);
        assertEquals(154f / 596f, bottomEdgeDual.topCyRatio(), 0.004f);
        assertEquals((322f + 246f * 0.5f) / 596f, bottomEdgeDual.botCyRatio(), 0.004f);
    }

    @Test
    public void supportsTogglingRearButtonBackgroundVisibilityAcrossModelRemoteViewsStageAndStudio() throws Exception {
        SharedPreferences prefs = createInMemoryPrefs();
        XiaomiRearScreenModel.Config defaultCfg = XiaomiRearScreenModel.loadConfig(prefs, "HONGQI#v1", true);
        assertTrue("Button background should default to visible for existing users",
                defaultCfg.showButtonBackground());

        XiaomiRearScreenModel.saveShowButtonBackground(prefs, false);
        XiaomiRearScreenModel.Config hiddenBgCfg = XiaomiRearScreenModel.loadConfig(prefs, "HONGQI#v1", true);
        assertFalse("Saving false must persist hidden button background preference",
                hiddenBgCfg.showButtonBackground());

        XiaomiRearScreenModel.saveShowButtonBackground(prefs, true);
        assertTrue(XiaomiRearScreenModel.loadConfig(prefs, "HONGQI#v1", true).showButtonBackground());

        // Layer visibility gate: when showButtonBackground == false, all 4 pill background layers hide
        for (XiaomiRearScreenModel.SlotVisualState active : XiaomiRearScreenModel.SlotVisualState.values()) {
            for (XiaomiRearScreenModel.SlotVisualState layer : XiaomiRearScreenModel.SlotVisualState.values()) {
                assertFalse("All pill background layers must hide when showButtonBackground is false",
                        XiaomiRearScreenModel.shouldShowSlotBackgroundLayer(layer, active, false));
                assertEquals(layer == active,
                        XiaomiRearScreenModel.shouldShowSlotBackgroundLayer(layer, active, true));
            }
        }

        // Static guard on xiaomi_rear_card.xml, XiaomiRearCardController, XiaomiRearStagePageView, and WearDialStudioDialog
        File xmlFile = resolveProjectFile("src/main/res/layout/xiaomi_rear_card.xml");
        String xml = new String(Files.readAllBytes(xmlFile.toPath()), StandardCharsets.UTF_8);
        assertTrue("xiaomi_rear_card.xml must expose independent xiaomi_rear_refresh_bg for background toggling",
                xml.contains("@+id/xiaomi_rear_refresh_bg"));

        File ctrlFile = resolveProjectFile("src/main/java/com/otrong/carcontrol/phone/XiaomiRearCardController.java");
        String ctrlSrc = new String(Files.readAllBytes(ctrlFile.toPath()), StandardCharsets.UTF_8);
        assertTrue("Controller must include btnBg in slot signature so toggling immediately reposts RemoteViews",
                ctrlSrc.contains("slotSig.append(\"btnBg=\").append(cfg.showButtonBackground())"));
        assertTrue("Controller must toggle xiaomi_rear_refresh_bg visibility",
                ctrlSrc.contains("R.id.xiaomi_rear_refresh_bg, showButtonBackground ? View.VISIBLE : View.GONE"));

        File stageFile = resolveProjectFile("src/main/java/com/otrong/carcontrol/phone/XiaomiRearStagePageView.java");
        String stageSrc = new String(Files.readAllBytes(stageFile.toPath()), StandardCharsets.UTF_8);
        assertTrue("Stage page 3 must provide inline button background toggle switch",
                stageSrc.contains("setShowButtonBackground(checked)"));

        File studioFile = resolveProjectFile("src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java");
        String studioSrc = new String(Files.readAllBytes(studioFile.toPath()), StandardCharsets.UTF_8);
        assertTrue("Studio rear-screen tab must wire rearButtonBgSwitch and save draftRearShowButtonBg atomically",
                studioSrc.contains("rearCtrl.setShowButtonBackground(draftRearShowButtonBg)")
                        || (studioSrc.contains("rearCtrl.applyStudioBatchSettings(")
                        && studioSrc.contains("draftRearShowButtonBg")
                        && ctrlSrc.contains("XiaomiRearScreenModel.saveShowButtonBackground(rearPrefs, showButtonBackground)")));
    }

    @Test
    public void resolvesDpiInvariantPhysicalPixelLayoutAndLiveDensitySyncAcrossXiaomi17ProAnd18Pro() throws Exception {
        assertEquals(1000, XiaomiRearScreenModel.CONTENT_WEIGHT_SUM_PERMILLE);
        assertEquals(
                XiaomiRearScreenModel.CONTENT_WEIGHT_SUM_PERMILLE,
                XiaomiRearScreenModel.CONTENT_CUTOUT_WEIGHT_PERMILLE
                        + XiaomiRearScreenModel.CONTENT_PANEL_WEIGHT_PERMILLE);

        // 1. Xiaomi 17 Pro Max / 18 Pro (976x596 physical px): identical physical geometry at 450dpi, 320dpi, or 180dpi
        XiaomiRearScreenModel.RearPhysicalLayoutSpec spec18Pro =
                XiaomiRearScreenModel.resolveRearPhysicalLayout(976, 596);
        assertEquals(976, spec18Pro.displayWidthPx());
        assertEquals(596, spec18Pro.displayHeightPx());
        assertEquals(296, spec18Pro.cutoutLeftPx());
        assertEquals(680, spec18Pro.contentPanelWidthPx());
        assertEquals(118, spec18Pro.buttonRowHeightPx());
        assertEquals(62, spec18Pro.slotIconSidePx());
        assertEquals(42, spec18Pro.slotCornerRadiusPx());
        assertTrue("Car showcase on 976x596 must span >= 440px physical width", spec18Pro.carWidthPx() >= 440);
        assertTrue("Car showcase on 976x596 must span >= 225px physical height", spec18Pro.carHeightPx() >= 225);

        int headerTotal18 = spec18Pro.titleHeightPx()
                + spec18Pro.heroMarginTopPx() + spec18Pro.heroHeightPx()
                + spec18Pro.statusRowMarginTopPx() + spec18Pro.statusRowHeightPx();
        int totalStack18 = spec18Pro.padTopPx() + headerTotal18
                + spec18Pro.carHeightPx() + spec18Pro.carMarginBottomPx()
                + spec18Pro.buttonRowHeightPx() + spec18Pro.padBottomPx();
        assertTrue("Screen-on vertical stack on 976x596 must never overlap (" + totalStack18 + " <= 596)",
                totalStack18 <= spec18Pro.displayHeightPx());

        // Portrait-reported display dimensions (596x976) must normalize identically to landscape (976x596)
        assertEquals(spec18Pro, XiaomiRearScreenModel.resolveRearPhysicalLayout(596, 976));

        // 1B. Retail Xiaomi 18 Pro (912x596 physical px @ 450dpi) physical stack & portrait normalization
        XiaomiRearScreenModel.RearPhysicalLayoutSpec spec18ProStd =
                XiaomiRearScreenModel.resolveRearPhysicalLayout(912, 596);
        assertEquals(912, spec18ProStd.displayWidthPx());
        assertEquals(596, spec18ProStd.displayHeightPx());
        assertEquals(spec18ProStd, XiaomiRearScreenModel.resolveRearPhysicalLayout(596, 912));
        int headerTotal18Std = spec18ProStd.titleHeightPx()
                + spec18ProStd.heroMarginTopPx() + spec18ProStd.heroHeightPx()
                + spec18ProStd.statusRowMarginTopPx() + spec18ProStd.statusRowHeightPx();
        int totalStack18Std = spec18ProStd.padTopPx() + headerTotal18Std
                + spec18ProStd.carHeightPx() + spec18ProStd.carMarginBottomPx()
                + spec18ProStd.buttonRowHeightPx() + spec18ProStd.padBottomPx();
        assertTrue("Screen-on vertical stack on Xiaomi 18 Pro 912x596 must never overlap (" + totalStack18Std + " <= 596)",
                totalStack18Std <= spec18ProStd.displayHeightPx());

        // 2. Xiaomi 17 Pro (904x572 physical px) & fallback (0x0)
        XiaomiRearScreenModel.RearPhysicalLayoutSpec spec17Pro =
                XiaomiRearScreenModel.resolveRearPhysicalLayout(904, 572);
        assertEquals(spec17Pro, XiaomiRearScreenModel.resolveRearPhysicalLayout(0, 0));
        assertEquals(274, spec17Pro.cutoutLeftPx());
        assertEquals(630, spec17Pro.contentPanelWidthPx());
        assertEquals(113, spec17Pro.buttonRowHeightPx());
        int headerTotal17 = spec17Pro.titleHeightPx()
                + spec17Pro.heroMarginTopPx() + spec17Pro.heroHeightPx()
                + spec17Pro.statusRowMarginTopPx() + spec17Pro.statusRowHeightPx();
        int totalStack17 = spec17Pro.padTopPx() + headerTotal17
                + spec17Pro.carHeightPx() + spec17Pro.carMarginBottomPx()
                + spec17Pro.buttonRowHeightPx() + spec17Pro.padBottomPx();
        assertTrue("Screen-on vertical stack on 904x572 must never overlap (" + totalStack17 + " <= 572)",
                totalStack17 <= spec17Pro.displayHeightPx());

        // 3. Physical-pixel text sizers keep Geely '311 km · 油49%' crisp & fit long PHEV / warning strings without truncation
        float geelyHeroPx18 = XiaomiRearScreenModel.recommendRearHeroTextSizePx("311 km · 油49%", spec18Pro);
        float longPhevPx18 = XiaomiRearScreenModel.recommendRearHeroTextSizePx("1303 km · 电100% 油100%", spec18Pro);
        assertEquals(46.5f, geelyHeroPx18, 0.6f);
        assertTrue("Long dual-100% PHEV hero px must step down smoothly while remaining >= 32px",
                longPhevPx18 >= 32.0f && longPhevPx18 < geelyHeroPx18);
        assertTrue("Rendered long PHEV hero width must fit inside clock-safe header width",
                XiaomiRearScreenModel.measureTextEmUnits("1303 km · 电100% 油100%") * longPhevPx18
                        <= spec18Pro.clockSafeHeaderWidthPx());

        String longLockWarn = "锁屏保护中 · 请解锁或开启背屏锁屏直控";
        float shortSubPx = XiaomiRearScreenModel.recommendRearSubtitleTextSizePx("已驻车 · 12-29 17:18", spec18Pro);
        float longSubPx = XiaomiRearScreenModel.recommendRearSubtitleTextSizePx(longLockWarn, spec18Pro);
        assertEquals(29.5f, shortSubPx, 0.6f);
        assertTrue("Long warning subtitle must fit inside status row without getting chopped by old 172dp limit",
                XiaomiRearScreenModel.measureTextEmUnits(longLockWarn) * longSubPx <= spec18Pro.subtitleMaxWidthPx());

        // 4. Pure-ICE vehicle reporting electricPercent=0 without electricKm mirrors fuel% cleanly in DUAL_MIRROR
        VehicleStatus geelyFuelWithZeroEvField = new VehicleStatus(
                Integer.valueOf(311), null, Integer.valueOf(311),
                Integer.valueOf(0), Integer.valueOf(49), "已驻车", 1700000000L, "12-29 17:18");
        XiaomiRearScreenModel.LensRingsSpec mirrorFuel = XiaomiRearScreenModel.resolveLensRings(
                XiaomiRearScreenModel.LensRingMode.DUAL_MIRROR, VehicleType.CAR, geelyFuelWithZeroEvField, null);
        assertTrue(mirrorFuel.topRing().hasProgress());
        assertEquals(49, mirrorFuel.topRing().percent());
        assertEquals(XiaomiRearScreenModel.LensRingTheme.FUEL_AMBER, mirrorFuel.topRing().theme());
        assertEquals(49, mirrorFuel.bottomRing().percent());

        // 5. Static guards on subtitle status row XML, COMPLEX_UNIT_PX RemoteViews sizing, and live DPI change reposting
        File activeXmlFile = resolveProjectFile("src/main/res/layout/xiaomi_rear_card.xml");
        String activeXml = new String(Files.readAllBytes(activeXmlFile.toPath()), StandardCharsets.UTF_8);
        assertFalse("xiaomi_rear_subtitle must NOT hardcode android:maxWidth=172dp (truncates at 180dpi)",
                activeXml.contains("android:maxWidth=\"172dp\""));

        File ctrlFile = resolveProjectFile("src/main/java/com/otrong/carcontrol/phone/XiaomiRearCardController.java");
        String ctrlSrc = new String(Files.readAllBytes(ctrlFile.toPath()), StandardCharsets.UTF_8);
        assertTrue("Controller must size text and layout in physical COMPLEX_UNIT_PX",
                ctrlSrc.contains("TypedValue.COMPLEX_UNIT_PX")
                        && ctrlSrc.contains("applyScreenOnPhysicalLayoutApi31(")
                        && ctrlSrc.contains("applyAodPhysicalLayoutApi31(")
                        && ctrlSrc.contains("setViewOutlinePreferredRadius("));
        assertTrue("Controller slot signature must track displayMetricsSignature so live wm density changes trigger repost",
                ctrlSrc.contains("slotSig.append(\"layout=\")"));

        File helperFile = resolveProjectFile("src/main/java/com/otrong/carcontrol/phone/XiaomiRearDisplayHelper.java");
        String helperSrc = new String(Files.readAllBytes(helperFile.toPath()), StandardCharsets.UTF_8);
        assertTrue("DisplayHelper must track rear densityDpi and fire callback on live density/resolution change",
                helperSrc.contains("matchedRearDensityDpi")
                        && helperSrc.contains("if (prevActive != nowActive || metricsChanged)"));
    }

    @Test
    public void rejectsPrimaryDisplayMetricsPollutionAndSuppressesLockscreenWakeNotificationPopupSpam() throws Exception {
        // 1. Display.Mode (912x596 / 596x912 / 904x572) always wins over polluted Application Display.getRealMetrics (1220x2656)
        int[] dims18Pro = XiaomiRearScreenModel.resolveAuthoritativeRearDisplayDimensionsPx(596, 912, 1220, 2656);
        assertEquals(912, dims18Pro[0]);
        assertEquals(596, dims18Pro[1]);

        int[] dims17Pro = XiaomiRearScreenModel.resolveAuthoritativeRearDisplayDimensionsPx(904, 572, 1220, 2656);
        assertEquals(904, dims17Pro[0]);
        assertEquals(572, dims17Pro[1]);

        int[] dimsSanitizedWhenModeZero = XiaomiRearScreenModel.resolveAuthoritativeRearDisplayDimensionsPx(0, 0, 1220, 2656);
        assertEquals(XiaomiRearScreenModel.DEFAULT_REAR_WIDTH_PX, dimsSanitizedWhenModeZero[0]);
        assertEquals(XiaomiRearScreenModel.DEFAULT_REAR_HEIGHT_PX, dimsSanitizedWhenModeZero[1]);

        // Even if leaked primary dimensions (1220x2656) reach resolveRearPhysicalLayout directly, it must sanitize to 904x572
        // instead of scaling buttonRowHeightPx to 242px (2.05x blowup overlapping status_row onto buttons)
        XiaomiRearScreenModel.RearPhysicalLayoutSpec sanitizedSpec =
                XiaomiRearScreenModel.resolveRearPhysicalLayout(1220, 2656);
        assertEquals(XiaomiRearScreenModel.DEFAULT_REAR_WIDTH_PX, sanitizedSpec.displayWidthPx());
        assertEquals(XiaomiRearScreenModel.DEFAULT_REAR_HEIGHT_PX, sanitizedSpec.displayHeightPx());
        assertEquals(113, sanitizedSpec.buttonRowHeightPx());

        // 2. Lockscreen wake anti-popup deduplication (fixes 20s full-screen purple app-icon banner on rear wake)
        XiaomiRearScreenModel.CardSnapshotKey postedWithUrgentFlag = new XiaomiRearScreenModel.CardSnapshotKey(
                "XPENG#v1", "G7Ultra", "514 km · 82%", "已上锁 · 12/31 16:24",
                "lock:READY_IDLE:false:true:h1|", "auto:xpeng1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, "ELECTRIC_MINT:82+track", true);
        XiaomiRearScreenModel.CardSnapshotKey passiveWakeSameVisuals = new XiaomiRearScreenModel.CardSnapshotKey(
                "XPENG#v1", "G7Ultra", "514 km · 82%", "已上锁 · 12/31 16:24",
                "lock:READY_IDLE:false:true:h1|", "auto:xpeng1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, "ELECTRIC_MINT:82+track", false);

        assertFalse("Identical visual content must never repost merely because urgentInteractiveState flipped true->false",
                XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(
                        postedWithUrgentFlag, passiveWakeSameVisuals, true, true));
        assertFalse(XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(
                postedWithUrgentFlag, passiveWakeSameVisuals, true, false));

        XiaomiRearScreenModel.CardSnapshotKey baseIdle = new XiaomiRearScreenModel.CardSnapshotKey(
                "LYNK#v1", "领克大宝贝", "185 km · 电53% 油54%", "已上锁 · 12/31 16:24",
                "lock:READY_IDLE:false:true:h1|", "auto:lynk1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, "ELECTRIC_MINT:53+FUEL_AMBER:54", false);
        XiaomiRearScreenModel.CardSnapshotKey passiveTimeTickWhileLocked = new XiaomiRearScreenModel.CardSnapshotKey(
                "LYNK#v1", "领克大宝贝", "185 km · 电53% 油54%", "已上锁 · 12/31 16:25",
                "lock:READY_IDLE:false:true:h1|", "auto:lynk1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, "ELECTRIC_MINT:53+FUEL_AMBER:54", false);

        assertFalse("Passive minute tick while phone is locked must NOT fire nm.notify(70588) popup on rear screen",
                XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(
                        baseIdle, passiveTimeTickWhileLocked, true, true));
        assertTrue("Unlocked interactive rear screen still refreshes timestamp normally",
                XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(
                        baseIdle, passiveTimeTickWhileLocked, true, false));

        XiaomiRearScreenModel.CardSnapshotKey userDoubleTapOnLockedRear = new XiaomiRearScreenModel.CardSnapshotKey(
                "LYNK#v1", "领克大宝贝", "185 km · 电53% 油54%", "再点一次确认「解锁」",
                "lock:CONFIRM_WAIT:false:true:h1|", "auto:lynk1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, "ELECTRIC_MINT:53+FUEL_AMBER:54", true);
        assertTrue("Explicit rear-screen button tap while locked must immediately update card",
                XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(
                        baseIdle, userDoubleTapOnLockedRear, true, true));

        XiaomiRearScreenModel.CardSnapshotKey rangeChangedWhileLocked = new XiaomiRearScreenModel.CardSnapshotKey(
                "LYNK#v1", "领克大宝贝", "180 km · 电51% 油54%", "已上锁 · 12/31 16:25",
                "lock:READY_IDLE:false:true:h1|", "auto:lynk1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, "ELECTRIC_MINT:51+FUEL_AMBER:54", false);
        assertTrue("Substantive vehicle range/energy/slot state change must still update card while locked",
                XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(
                        baseIdle, rangeChangedWhileLocked, false, true));

        File helperFile = resolveProjectFile("src/main/java/com/otrong/carcontrol/phone/XiaomiRearDisplayHelper.java");
        String helperSrc = new String(Files.readAllBytes(helperFile.toPath()), StandardCharsets.UTF_8);
        assertTrue("DisplayHelper must use resolveAuthoritativeRearDisplayDimensionsPx to block primary-screen getRealMetrics pollution",
                helperSrc.contains("resolveAuthoritativeRearDisplayDimensionsPx("));
    }
}
