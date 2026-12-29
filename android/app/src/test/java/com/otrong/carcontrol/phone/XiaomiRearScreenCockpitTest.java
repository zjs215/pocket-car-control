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
    public void xmlLayoutsUseFourBorderlessCaptionFreeIconSlotsAndTopStatusInlineRefresh() throws Exception {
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

            boolean[] found105dpCutoutMargin = {false};
            Map<String, Element> byId = new HashMap<>();
            inspectElementTree(root, layoutName, forbiddenShortTags, allowedTags, found105dpCutoutMargin, byId);
            assertTrue(layoutName + " must reserve 105dp left margin for Xiaomi 17/18 Pro dual-camera cutout",
                    found105dpCutoutMargin[0]);

            Element carEl = byId.get("xiaomi_rear_car_image");
            assertNotNull(layoutName + " must contain xiaomi_rear_car_image", carEl);
            String carWidthAttr = carEl.getAttribute("android:layout_width");
            assertTrue(layoutName + " car width should be >= 150dp showcase size, got " + carWidthAttr,
                    carWidthAttr.endsWith("dp") && Integer.parseInt(carWidthAttr.replace("dp", "")) >= 150);

            Element heroEl = byId.get("xiaomi_rear_hero");
            assertNotNull(layoutName + " must contain xiaomi_rear_hero", heroEl);
            assertEquals("match_parent", heroEl.getAttribute("android:layout_width"));
            assertEquals("uniform", heroEl.getAttribute("android:autoSizeTextType"));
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

        // Refresh button must be relocated out of bottom button row into top status row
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

        // All rear button & refresh drawables must be borderless (zero <stroke> tags)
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
        assertFalse(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                Display.DEFAULT_DISPLAY, "内置屏幕", 0, "内置屏幕"));
        assertFalse(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                2, "内置屏幕", Display.FLAG_PRIVATE, "内置屏幕"));
        assertFalse(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                3, "scrcpy", 0, "内置屏幕"));

        // Compact rear-deco dimensions accepted (17 Pro 904x572 & 17/18 Pro Max 976x596); foldable cover rejected
        assertTrue(XiaomiRearScreenModel.isCompactRearDisplayDimensions(904, 572, 1220, 2656));
        assertTrue(XiaomiRearScreenModel.isCompactRearDisplayDimensions(976, 596, 1440, 3200));
        assertTrue(XiaomiRearScreenModel.isCompactRearDisplayDimensions(596, 976, 1220, 2712));
        assertFalse(XiaomiRearScreenModel.isCompactRearDisplayDimensions(1080, 2520, 2224, 2488));

        // Non-Xiaomi brands (even with secondary display) -> strictly hidden
        assertFalse(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                false, true, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "V2405A", "vivo X200 Pro"));
        assertFalse(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                false, false, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "PKB110", "OPPO Find X8"));

        // Regular Xiaomi / Redmi / POCO slab phones without rear screen (including standard Xiaomi 17 25099PN0BC) -> hidden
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

        // Xiaomi foldables / flips without com.xiaomi.subscreencenter -> strictly hidden
        assertFalse(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, true, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "24072PX77C", "Xiaomi MIX Fold 4"));
        assertFalse(XiaomiRearScreenModel.isSupportedRearScreenDevice(
                true, true, XiaomiRearScreenModel.SubScreenCenterStatus.NOT_INSTALLED, "2405CPX3DC", "Xiaomi MIX Flip"));

        // Real Xiaomi 17 Pro (25098PN5AC) / 17 Pro Max (2509FPN0BC) / 18 Pro (M154FF / M610BB) -> supported even if marketName empty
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

        // Unsupported phones never show Studio tab or Stage 3rd page even if preview toggle was true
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

        // Regression guard for Xiaomi 17 Pro (v1.0.0 worked, v1.0.1-v1.0.5 broke):
        // Never attach miui.focus.param (requires Xiaomi official APP_ID signature) and never delete legacy channel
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
                XiaomiRearScreenModel.MAX_QUICK_SLOTS);
        assertEquals(294_912, maxRvBytes);
        assertTrue("Single RemoteViews bitmap payload (enlarged car + bg + 4 slot icons) must remain well below 500 KB",
                maxRvBytes < XiaomiRearScreenModel.MAX_SINGLE_RV_BITMAP_BYTES);
    }

    @Test
    public void migratesLegacyFalsePreviewPagePrefOnceWhileRespectingSubsequentUserOffToggle() {
        // 1. Legacy v1.0.0-v1.0.3 user who saved Studio while rear.stage.previewEnabled defaulted to false
        SharedPreferences legacyPrefs = createInMemoryPrefs();
        legacyPrefs.edit()
                .putBoolean(XiaomiRearScreenModel.KEY_ENABLED, true)
                .putBoolean(XiaomiRearScreenModel.KEY_PREVIEW_PAGE, false)
                .apply();

        XiaomiRearScreenModel.Config healed = XiaomiRearScreenModel.loadConfig(legacyPrefs, "GALAXY#v1", true);
        assertTrue("Legacy v1.0.0-v1.0.3 false previewPage pref must auto-heal to true on supported rear-screen device",
                healed.previewPageEnabled());
        assertTrue(legacyPrefs.getBoolean(XiaomiRearScreenModel.KEY_PREVIEW_PAGE_MIGRATED_V2, false));

        // 2. Subsequent intentional OFF toggle in v1.0.5+ must be respected (migration does not overwrite again)
        XiaomiRearScreenModel.savePreviewPageEnabled(legacyPrefs, false);
        XiaomiRearScreenModel.Config afterUserTurnedOff = XiaomiRearScreenModel.loadConfig(legacyPrefs, "GALAXY#v1", true);
        assertFalse("Intentional user OFF toggle after migration must remain respected",
                afterUserTurnedOff.previewPageEnabled());

        // 3. Unsupported phone must never be migrated to true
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

        // Xiaomi 17 Pro on early HyperOS 3 SubScreenCenter (2025-10 / pre-HyperOS 4 Live Update)
        assertEquals(
                XiaomiRearScreenModel.SubScreenCenterStatus.LEGACY_BLOCKED,
                XiaomiRearScreenModel.evaluateSubScreenCenterStatus(true, 425_101_509L, "RELEASE-1.0.2510150900"));
        assertEquals(
                XiaomiRearScreenModel.SubScreenCenterStatus.LEGACY_BLOCKED,
                XiaomiRearScreenModel.evaluateSubScreenCenterStatus(true, 0L, "RELEASE-1.0.2608211200"));

        // Early HyperOS 4 launch build (2026-09 Xiaomi 18 Pro stock baseline)
        assertEquals(
                XiaomiRearScreenModel.SubScreenCenterStatus.TRANSITIONAL,
                XiaomiRearScreenModel.evaluateSubScreenCenterStatus(true, 426_091_816L, "RELEASE-1.0.2609181612"));

        // Unified Dec 2026 SubScreenCenter release (18 Pro & upgraded 17 Pro)
        assertEquals(
                XiaomiRearScreenModel.SubScreenCenterStatus.READY,
                XiaomiRearScreenModel.evaluateSubScreenCenterStatus(true, 426_121_015L, "RELEASE-1.0.2612101509"));
        assertEquals("1.0.261210",
                XiaomiRearScreenModel.formatSubScreenVersionShort("RELEASE-1.0.2612101509", 426_121_015L));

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

        // Never allow launching display-1 home shell SubScreenLauncher on main display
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
        // 1. Healthy Xiaomi 18 Pro -> zero false-alarm issue banner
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
        assertTrue(healthy18Pro.summaryLine().contains("主屏焦点 ✓"));
        assertTrue(healthy18Pro.summaryLine().contains("背屏通知 ✓"));
        assertTrue(healthy18Pro.summaryLine().contains("背屏组件 ✓"));

        // 2. Shade notification swiped away while card switch ON -> prompts 1-tap repost
        assertEquals(
                XiaomiRearDisplayHelper.IssueActionKind.REPOST_CARD,
                healthy18Pro.primaryIssueAction(true, true));
        assertTrue(healthy18Pro.primaryIssueBanner(true, true).contains("重新推送"));

        // 3. System "背屏通知" master switch OFF (sub_screen_notification_enable = 0) while main-screen focus is ON
        XiaomiRearDisplayHelper.EnvironmentHealth rearNotifOff = new XiaomiRearDisplayHelper.EnvironmentHealth(
                true, true, true, 1, false,
                true, true, true, true,
                Boolean.TRUE, Boolean.FALSE, Boolean.TRUE, true,
                XiaomiRearScreenModel.SubScreenCenterStatus.READY,
                426_121_015L, "1.0.261210");
        assertFalse(rearNotifOff.allCriticalReady());
        assertTrue(rearNotifOff.hasDetectedRearBlocker());
        assertEquals(
                XiaomiRearDisplayHelper.IssueActionKind.OPEN_SUBSCREEN_SETTINGS,
                rearNotifOff.primaryIssueAction(true, false));
        assertTrue(rearNotifOff.primaryIssueBanner(true, false).contains("系统「背屏通知」开关未开启"));

        // 4. Xiaomi 17 Pro on legacy HyperOS 3 SubScreenCenter -> surfaces component upgrade guidance
        XiaomiRearDisplayHelper.EnvironmentHealth legacy17Pro = new XiaomiRearDisplayHelper.EnvironmentHealth(
                true, true, true, 1, false,
                true, true, true, true,
                Boolean.TRUE, null, Boolean.TRUE, true,
                XiaomiRearScreenModel.SubScreenCenterStatus.LEGACY_BLOCKED,
                425_101_509L, "1.0.251015");
        assertFalse(legacy17Pro.allCriticalReady());
        assertTrue(legacy17Pro.hasDetectedRearBlocker());
        assertEquals(
                XiaomiRearDisplayHelper.IssueActionKind.OPEN_TROUBLESHOOTING_GUIDE,
                legacy17Pro.primaryIssueAction(true, false));
        assertTrue(legacy17Pro.primaryIssueBanner(true, false).contains("1.0.251015"));

        // 5. Channel lockscreen visibility disabled (including MIUI canShowOnKeyguard = false) -> jumps to channel settings
        XiaomiRearDisplayHelper.EnvironmentHealth channelDemoted = new XiaomiRearDisplayHelper.EnvironmentHealth(
                true, true, true, 1, false,
                true, true, true, false,
                Boolean.TRUE, Boolean.TRUE, Boolean.TRUE, true,
                XiaomiRearScreenModel.SubScreenCenterStatus.READY,
                426_121_015L, "1.0.261210");
        assertFalse(channelDemoted.channelReady());
        assertFalse(channelDemoted.allCriticalReady());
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
        assertEquals(CarAction.TRUNK, gate.activePendingAction("GALAXY#v1", 3_000L));

        assertEquals(
                XiaomiRearScreenModel.TapOutcome.EXECUTE_NOW,
                gate.onSlotTapped(CarAction.TRUNK, "GALAXY#v1", true, 4_500L));
        assertNull(gate.activePendingAction("GALAXY#v1", 4_501L));

        assertEquals(
                XiaomiRearScreenModel.TapOutcome.ARMED_WAIT_SECOND_TAP,
                gate.onSlotTapped(CarAction.LOCK, "GALAXY#v1", true, 10_000L));
        assertEquals(
                XiaomiRearScreenModel.TapOutcome.ARMED_WAIT_SECOND_TAP,
                gate.onSlotTapped(CarAction.LOCK, "GALAXY#v1", true, 10_000L + XiaomiRearScreenModel.DOUBLE_TAP_WINDOW_MS + 1L));

        assertEquals(
                XiaomiRearScreenModel.TapOutcome.EXECUTE_NOW,
                gate.onSlotTapped(CarAction.CLIMATE, "GALAXY#v1", false, 20_000L));
    }

    @Test
    public void repostDeduplicationSuppressesTimestampChurnDuringAodDozeWhileAllowingTelemetryOrUrgentChanges() {
        XiaomiRearScreenModel.CardSnapshotKey base = new XiaomiRearScreenModel.CardSnapshotKey(
                "GALAXY#v1", "星舰 7", "865 km · 81%", "已驻车 · 14:26",
                "lock:READY_IDLE:false:h1|engine:ACTIVE:false:h2|", "auto:hash1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, false);

        assertFalse(XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(base, base, true));

        XiaomiRearScreenModel.CardSnapshotKey minorTimeTick = new XiaomiRearScreenModel.CardSnapshotKey(
                "GALAXY#v1", "星舰 7", "865 km · 81%", "已驻车 · 14:27",
                "lock:READY_IDLE:false:h1|engine:ACTIVE:false:h2|", "auto:hash1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, false);
        assertTrue(XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(base, minorTimeTick, true));
        assertFalse(XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(base, minorTimeTick, false));

        XiaomiRearScreenModel.CardSnapshotKey unlocked = new XiaomiRearScreenModel.CardSnapshotKey(
                "GALAXY#v1", "星舰 7", "865 km · 81%", "未上锁 · 14:27",
                "lock:ACTIVE:true:h3|engine:ACTIVE:false:h2|", "auto:hash1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, false);
        assertTrue(XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(base, unlocked, false));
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

        assertEquals("482 km · 86%", XiaomiRearScreenModel.formatRearHeroLine(geelyModel));
        assertEquals("12/28 22:25", XiaomiRearScreenModel.formatRearSubtitle(geelyModel, "", ""));
        assertEquals("再点一次确认「空调」",
                XiaomiRearScreenModel.formatRearSubtitle(geelyModel, "", "空调"));

        // Legacy 3-slot preference seamlessly auto-fills 4th available action (e.g. WINDOW_VENT)
        List<PhoneCockpitCard.TileModel> resolved = XiaomiRearScreenModel.resolveDisplaySlots(
                BrandConfig.GALAXY,
                geelyModel,
                Arrays.asList(CarAction.LOCK, CarAction.FIND, CarAction.CLIMATE));
        assertEquals(4, resolved.size());
        assertEquals(CarAction.WINDOW_VENT, resolved.get(3).slotAction());

        // 4-slot persistence round-trip
        SharedPreferences prefs = createInMemoryPrefs();
        XiaomiRearScreenModel.savePreferredSlots(
                prefs,
                "GALAXY#v1",
                Arrays.asList(CarAction.LOCK, CarAction.FIND, CarAction.CLIMATE, CarAction.WINDOW_VENT, CarAction.TRUNK));
        XiaomiRearScreenModel.Config savedCfg = XiaomiRearScreenModel.loadConfig(prefs, "GALAXY#v1", true);
        assertEquals(
                Arrays.asList(CarAction.LOCK, CarAction.FIND, CarAction.CLIMATE, CarAction.WINDOW_VENT),
                savedCfg.preferredSlots());

        // Compact 4-column assignment pills
        assertEquals("1 · 车锁", XiaomiRearScreenModel.formatCompactSlotPillLabel(0, resolved.get(0)));
        assertEquals("2 · 寻车", XiaomiRearScreenModel.formatCompactSlotPillLabel(1, resolved.get(1)));
        assertEquals("3 · 空调", XiaomiRearScreenModel.formatCompactSlotPillLabel(2, resolved.get(2)));
        assertEquals("4 · 窗微开", XiaomiRearScreenModel.formatCompactSlotPillLabel(3, resolved.get(3)));
        assertEquals("4 · 未设", XiaomiRearScreenModel.formatCompactSlotPillLabel(3, null));

        // Slot visual states & semantic mirror labels
        assertEquals(XiaomiRearScreenModel.SlotVisualState.READY_IDLE,
                XiaomiRearScreenModel.resolveSlotVisualState(resolved.get(0), true, false));
        assertEquals("已上锁", XiaomiRearScreenModel.formatSlotButtonText(resolved.get(0), false));

        assertEquals(XiaomiRearScreenModel.SlotVisualState.ACTIVE,
                XiaomiRearScreenModel.resolveSlotVisualState(resolved.get(2), true, false));
        assertEquals("空调", XiaomiRearScreenModel.formatSlotButtonText(resolved.get(2), false));

        assertEquals(XiaomiRearScreenModel.SlotVisualState.CONFIRM_WAIT,
                XiaomiRearScreenModel.resolveSlotVisualState(resolved.get(2), true, true));
        assertEquals("再确认", XiaomiRearScreenModel.formatSlotButtonText(resolved.get(2), true));

        PhoneCockpitCard.TileModel unlockedTile = new PhoneCockpitCard.TileModel(
                CarAction.LOCK, CarAction.LOCK, "上锁", "当前未锁", true, true, true, "");
        assertEquals(XiaomiRearScreenModel.SlotVisualState.ACTIVE,
                XiaomiRearScreenModel.resolveSlotVisualState(unlockedTile, true, false));
        assertEquals("未上锁", XiaomiRearScreenModel.formatSlotButtonText(unlockedTile, false));

        assertEquals(XiaomiRearScreenModel.SlotVisualState.DISABLED,
                XiaomiRearScreenModel.resolveSlotVisualState(resolved.get(0), false, false));
        assertEquals(XiaomiRearScreenModel.SlotVisualState.DISABLED,
                XiaomiRearScreenModel.resolveSlotVisualState(tiles.get(3), true, false));

        // Studio hotspot routing covers 4th rear slot
        assertEquals(
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.resolveSubTabForHotspot(WearDialStudioModel.HotspotTarget.REAR_SLOT_3));

        // Anti-crossover banner overrides rear subtitle
        PhoneCockpitCard.Model fusedModel = new PhoneCockpitCard.Model(
                true, "红旗", "已驻车", PhoneCockpitCard.StatusTone.ALERT,
                "126", "km", "续航", false, WearDialConfig.CarMode.AUTO, 1.0f,
                Collections.emptyList(), "12/26 07:21", true, false, true, tiles,
                VehicleType.CAR, Collections.emptyList(), "防串车熔断：官方卡片车型不匹配");
        assertTrue(XiaomiRearScreenModel.formatRearSubtitle(fusedModel, "", "").contains("防串车保护中"));

        // StageView 3-page snap & height interpolation
        assertEquals(1, PhoneCockpitCard.resolveSnapStagePageIndex(0f, 0.32f, 0f, 600f, 3));
        assertEquals(2, PhoneCockpitCard.resolveSnapStagePageIndex(1f, 1.32f, 0f, 600f, 3));
        assertEquals(2, PhoneCockpitCard.resolveSnapStagePageIndex(1f, 1.10f, -820f, 600f, 3));
        assertEquals(1, PhoneCockpitCard.resolveSnapStagePageIndex(2f, 1.65f, 0f, 600f, 3));
        assertEquals(1, PhoneCockpitCard.resolveSnapStagePageIndex(2f, 1.90f, 820f, 600f, 3));

        assertEquals(500, PhoneCockpitCard.interpolateStageViewportHeight(540, 420, 580, 1.5f, 3));
        assertEquals(580, PhoneCockpitCard.interpolateStageViewportHeight(540, 420, 580, 2.0f, 3));

        assertEquals(
                PhoneCockpitCard.TopCalibrationBarState.HIDDEN,
                PhoneCockpitCard.resolveTopCalibrationBarState(
                        true, true, false, false, true, false, true, true, true));

        assertEquals(
                WearDialStudioModel.StudioScope.REAR_SCREEN,
                WearDialStudioModel.StudioScope.defaultFor(WearDialStudioModel.EntrySource.REAR_CARD, true));
        assertEquals(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDialStudioModel.StudioScope.defaultFor(WearDialStudioModel.EntrySource.REAR_CARD, false));

        assertEquals(
                "已识别背屏 #1 · 常驻卡未开启",
                WearDialStudioModel.formatRearPreviewBadge(true, 1, false));
        assertEquals(
                "已识别背屏 #1 · 保存后实时投递",
                WearDialStudioModel.formatRearPreviewBadge(true, 1, true));
        assertEquals(
                "1347 km · 82%",
                WearDialStudioModel.formatRearPreviewHeroLine("1347", " km", true, 82, 0));
        assertEquals(
                "1347 km",
                WearDialStudioModel.formatRearPreviewHeroLine("1347", " km", false, 82, 0));

        assertEquals("", XiaomiRearScreenModel.formatRearTitle(new PhoneCockpitCard.Model(
                false, "星耀8", "已驻车", PhoneCockpitCard.StatusTone.ALERT,
                "1347", "km", "续航", true, WearDialConfig.CarMode.AUTO, 1.0f,
                Collections.emptyList(), "21:53", true, false, true, tiles,
                VehicleType.CAR, Collections.emptyList(), "")));
    }

    @Test
    public void studioAndStagePreviewsEnforceBorderlessFourIconDesignAndHideRearEntryOnUnsupportedPhones() throws Exception {
        File studioSrcFile = resolveProjectFile("src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java");
        String studioSrc = new String(Files.readAllBytes(studioSrcFile.toPath()), StandardCharsets.UTF_8);

        assertFalse("Must remove cross-brand rear-screen toggle copy",
                studioSrc.contains("其他机型开启后亦可"));
        assertTrue("Studio must gate rearScopeButton strictly on rearScreenSupported",
                studioSrc.contains("boolean showRearTab = rearScreenSupported;"));
        assertTrue("Studio preview must wire REAR_SLOT_3 interactive hotspot",
                studioSrc.contains("WearDialStudioModel.HotspotTarget.REAR_SLOT_3"));

        int phoneDrawIdx = studioSrc.indexOf("drawPhoneCockpitPreview(canvas");
        int rearDrawIdx = studioSrc.indexOf("drawRearScreenPreview(canvas");
        int wearDrawIdx = studioSrc.indexOf("drawDualScreenWearablePreview(canvas");
        assertTrue("MiniDialPreviewView must draw dedicated rear-screen Deco preview before wearable fallback",
                phoneDrawIdx > 0 && rearDrawIdx > phoneDrawIdx && wearDrawIdx > rearDrawIdx);

        File stageSrcFile = resolveProjectFile("src/main/java/com/otrong/carcontrol/phone/XiaomiRearStagePageView.java");
        String stageSrc = new String(Files.readAllBytes(stageSrcFile.toPath()), StandardCharsets.UTF_8);
        assertTrue("Stage page card surface must enforce zero border stroke",
                stageSrc.contains("cardSurfaceDrawable.setStroke(0, 0)"));
        assertTrue("Stage page issue banner must enforce zero border stroke",
                stageSrc.contains("issueBannerDrawable.setStroke(0, 0)"));
    }
}
