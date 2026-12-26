package com.otrong.carcontrol.phone;

import android.view.Display;

import org.json.JSONObject;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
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

    @Test
    public void xmlLayoutsUseFullyQualifiedWidgetTagsEnlargedCarAndNonFoldingHero() throws Exception {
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

        // Screen-on card must declare all 3 official-icon ImageViews and 4 visual-state backgrounds per slot
        File activeXml = resolveProjectFile("src/main/res/layout/xiaomi_rear_card.xml");
        Document activeDoc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(activeXml);
        Map<String, Element> activeIds = new HashMap<>();
        inspectElementTree(activeDoc.getDocumentElement(), "xiaomi_rear_card.xml",
                forbiddenShortTags, allowedTags, new boolean[]{false}, activeIds);
        for (int i = 0; i < 3; i++) {
            assertNotNull(activeIds.get("xiaomi_rear_slot" + i + "_icon"));
            assertNotNull(activeIds.get("xiaomi_rear_slot" + i + "_label"));
            assertNotNull(activeIds.get("xiaomi_rear_slot" + i + "_bg_idle"));
            assertNotNull(activeIds.get("xiaomi_rear_slot" + i + "_bg_active"));
            assertNotNull(activeIds.get("xiaomi_rear_slot" + i + "_bg_warn"));
            assertNotNull(activeIds.get("xiaomi_rear_slot" + i + "_bg_dim"));
        }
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
            if (child instanceof Element childEl) {
                inspectElementTree(childEl, layoutName, forbiddenShortTags, allowedTags, found105dpMargin, byId);
            }
        }
    }

    @Test
    public void rearScreenUiContainsZeroRootOrShizukuJargon() throws Exception {
        for (String rel : Arrays.asList(
                "src/main/java/com/otrong/carcontrol/phone/XiaomiRearStagePageView.java",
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
    public void matchesBuiltInXiaomiRearDisplayAndExcludesPrivateVirtualDisplays() {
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

        assertFalse(XiaomiRearScreenModel.shouldShowStageThirdPage(false, false, false));
        assertTrue(XiaomiRearScreenModel.shouldShowStageThirdPage(true, false, false));
        assertTrue(XiaomiRearScreenModel.shouldShowStageThirdPage(false, true, false));
        assertTrue(XiaomiRearScreenModel.shouldShowStageThirdPage(false, false, true));
    }

    @Test
    public void buildsSubscreenCenterLiveUpdateWhitelistParamAndStaysWithinParcelBitmapBudget() throws Exception {
        String json = XiaomiRearScreenModel.buildRearParamJson();
        JSONObject parsed = new JSONObject(json);
        JSONObject v1 = parsed.getJSONObject("rear_param_v1");
        String business = v1.getString("business");
        assertTrue("Business must start with live_update_ to pass subscreencenter package registry",
                business.startsWith("live_update_"));
        assertEquals("live_update_progress", business);

        int maxRvBytes = XiaomiRearScreenModel.estimateSingleRvBitmapBytes(
                XiaomiRearScreenModel.CAR_THUMB_MAX_W_PX,
                XiaomiRearScreenModel.CAR_THUMB_MAX_H_PX,
                true,
                XiaomiRearScreenModel.MAX_QUICK_SLOTS);
        assertEquals(278_528, maxRvBytes);
        assertTrue("Single RemoteViews bitmap payload (enlarged car + bg + 3 slot icons) must remain well below 500 KB",
                maxRvBytes < XiaomiRearScreenModel.MAX_SINGLE_RV_BITMAP_BYTES);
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
                "lock:已上锁:READY_IDLE:false:h1|engine:发动机:ACTIVE:false:h2|", "auto:hash1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, false);

        assertFalse(XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(base, base, true));

        XiaomiRearScreenModel.CardSnapshotKey minorTimeTick = new XiaomiRearScreenModel.CardSnapshotKey(
                "GALAXY#v1", "星舰 7", "865 km · 81%", "已驻车 · 14:27",
                "lock:已上锁:READY_IDLE:false:h1|engine:发动机:ACTIVE:false:h2|", "auto:hash1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, false);
        assertTrue(XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(base, minorTimeTick, true));
        assertFalse(XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(base, minorTimeTick, false));

        XiaomiRearScreenModel.CardSnapshotKey unlocked = new XiaomiRearScreenModel.CardSnapshotKey(
                "GALAXY#v1", "星舰 7", "865 km · 81%", "未上锁 · 14:27",
                "lock:未上锁:ACTIVE:true:h3|engine:发动机:ACTIVE:false:h2|", "auto:hash1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, false);
        assertTrue(XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(base, unlocked, false));
    }

    @Test
    public void resolvesOfficialAlignedSlotVisualStatesNonFoldingCaptionsAndThreePagePaging() {
        List<PhoneCockpitCard.TileModel> tiles = Arrays.asList(
                new PhoneCockpitCard.TileModel(CarAction.LOCK, CarAction.LOCK, "解锁", "已上锁", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.ENGINE, CarAction.ENGINE, "发动机", "已开启", true, true, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.WINDOW_OPEN, CarAction.WINDOW_OPEN, "车窗全开", "", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.FIND, CarAction.FIND, "寻车", "", false, false, false, "暂不可用"));

        PhoneCockpitCard.Model hongqiModel = new PhoneCockpitCard.Model(
                true, "红旗", "", PhoneCockpitCard.StatusTone.NORMAL,
                "126", "km", "续航", true, WearDialConfig.CarMode.AUTO, 1.0f,
                Arrays.asList(new PhoneCockpitCard.EnergyBarModel("燃油", "126 km · 24%", 24, false)),
                "12/26 07:21", true, false, true, tiles,
                VehicleType.CAR, Collections.emptyList(), "");

        assertEquals("126 km · 24%", XiaomiRearScreenModel.formatRearHeroLine(hongqiModel));
        assertEquals("12/26 07:21", XiaomiRearScreenModel.formatRearSubtitle(hongqiModel, "", ""));
        assertEquals("再点一次确认「发动机」",
                XiaomiRearScreenModel.formatRearSubtitle(hongqiModel, "", "发动机"));

        List<PhoneCockpitCard.TileModel> resolved = XiaomiRearScreenModel.resolveDisplaySlots(
                BrandConfig.GALAXY,
                hongqiModel,
                Arrays.asList(CarAction.LOCK, CarAction.ENGINE, CarAction.WINDOW_OPEN));
        assertEquals(3, resolved.size());

        // Slot 0: Locked -> READY_IDLE + "已上锁", assignment pill shows "车锁"
        assertEquals(XiaomiRearScreenModel.SlotVisualState.READY_IDLE,
                XiaomiRearScreenModel.resolveSlotVisualState(resolved.get(0), true, false));
        assertEquals("已上锁", XiaomiRearScreenModel.formatSlotButtonText(resolved.get(0), false));
        assertEquals("车锁", XiaomiRearScreenModel.formatSlotAssignmentTitle(resolved.get(0)));

        // Slot 1: Engine ON -> ACTIVE visual state + compact 3-char "发动机" (never 5-char "发动机·开" -> "发动...")
        assertEquals(XiaomiRearScreenModel.SlotVisualState.ACTIVE,
                XiaomiRearScreenModel.resolveSlotVisualState(resolved.get(1), true, false));
        assertEquals("发动机", XiaomiRearScreenModel.formatSlotButtonText(resolved.get(1), false));
        assertTrue(XiaomiRearScreenModel.formatSlotButtonText(resolved.get(1), false).length() <= 4);

        // 2nd-tap confirmation -> CONFIRM_WAIT + "再确认"
        assertEquals(XiaomiRearScreenModel.SlotVisualState.CONFIRM_WAIT,
                XiaomiRearScreenModel.resolveSlotVisualState(resolved.get(1), true, true));
        assertEquals("再确认", XiaomiRearScreenModel.formatSlotButtonText(resolved.get(1), true));

        // Slot 2: "车窗全开" -> compact 3-char "窗全开"
        assertEquals("窗全开", XiaomiRearScreenModel.formatSlotButtonText(resolved.get(2), false));

        // Unlocked lock tile -> ACTIVE + "未上锁"
        PhoneCockpitCard.TileModel unlockedTile = new PhoneCockpitCard.TileModel(
                CarAction.LOCK, CarAction.LOCK, "上锁", "当前未锁", true, true, true, "");
        assertEquals(XiaomiRearScreenModel.SlotVisualState.ACTIVE,
                XiaomiRearScreenModel.resolveSlotVisualState(unlockedTile, true, false));
        assertEquals("未上锁", XiaomiRearScreenModel.formatSlotButtonText(unlockedTile, false));

        // Disarmed or unready -> DISABLED
        assertEquals(XiaomiRearScreenModel.SlotVisualState.DISABLED,
                XiaomiRearScreenModel.resolveSlotVisualState(resolved.get(0), false, false));
        assertEquals(XiaomiRearScreenModel.SlotVisualState.DISABLED,
                XiaomiRearScreenModel.resolveSlotVisualState(tiles.get(3), true, false));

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
                WearDialStudioModel.StudioScope.defaultFor(WearDialStudioModel.EntrySource.REAR_CARD));
    }
}
