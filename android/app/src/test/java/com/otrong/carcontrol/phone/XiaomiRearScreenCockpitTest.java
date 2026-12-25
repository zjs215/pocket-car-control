package com.otrong.carcontrol.phone;

import android.view.Display;

import org.json.JSONObject;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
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

    private static File resolveLayoutFile(String fileName) {
        List<String> candidates = Arrays.asList(
                "src/main/res/layout/" + fileName,
                "app/src/main/res/layout/" + fileName,
                "android/app/src/main/res/layout/" + fileName);
        for (String path : candidates) {
            File f = new File(path);
            if (f.isFile()) return f;
        }
        throw new AssertionError("Layout file not found: " + fileName + " (cwd=" + new File(".").getAbsolutePath() + ")");
    }

    @Test
    public void xmlLayoutsUseFullyQualifiedWidgetTagsAndSafeCutoutClearance() throws Exception {
        Set<String> forbiddenShortTags = new HashSet<>(Arrays.asList(
                "ImageView", "TextView", "Button", "ImageButton", "Chronometer", "ViewFlipper", "Switch", "CheckBox"));
        Set<String> allowedTags = new HashSet<>(Arrays.asList(
                "FrameLayout", "LinearLayout", "RelativeLayout",
                "android.widget.ImageView", "android.widget.TextView",
                "android.widget.Chronometer", "android.widget.ViewFlipper"));

        for (String layoutName : Arrays.asList("xiaomi_rear_card.xml", "xiaomi_rear_card_aod.xml")) {
            File xmlFile = resolveLayoutFile(layoutName);
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setNamespaceAware(false);
            Document doc = dbf.newDocumentBuilder().parse(xmlFile);
            Element root = doc.getDocumentElement();
            assertNotNull(root);

            boolean[] found105dpCutoutMargin = {false};
            inspectElementTree(root, layoutName, forbiddenShortTags, allowedTags, found105dpCutoutMargin);
            assertTrue(layoutName + " must reserve 105dp left margin for Xiaomi 17/18 Pro dual-camera cutout",
                    found105dpCutoutMargin[0]);
        }
    }

    private static void inspectElementTree(
            Element el,
            String layoutName,
            Set<String> forbiddenShortTags,
            Set<String> allowedTags,
            boolean[] found105dpMargin) {
        String tag = el.getTagName();
        assertFalse(layoutName + " contains forbidden unqualified AppCompat-swapped tag <" + tag + ">",
                forbiddenShortTags.contains(tag));
        assertTrue(layoutName + " contains unexpected RemoteViews tag <" + tag + ">",
                allowedTags.contains(tag));
        if ("105dp".equals(el.getAttribute("android:layout_marginStart"))) {
            found105dpMargin[0] = true;
        }
        NodeList children = el.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child instanceof Element childEl) {
                inspectElementTree(childEl, layoutName, forbiddenShortTags, allowedTags, found105dpMargin);
            }
        }
    }

    @Test
    public void matchesBuiltInXiaomiRearDisplayAndExcludesPrivateVirtualDisplays() {
        assertTrue(XiaomiRearScreenModel.isXiaomiManufacturer("Xiaomi", "Xiaomi"));
        assertTrue(XiaomiRearScreenModel.isXiaomiManufacturer("Xiaomi", "REDMI"));
        assertFalse(XiaomiRearScreenModel.isXiaomiManufacturer("OPPO", "OnePlus"));

        // Built-in rear display shares local adapter name, non-zero ID, non-private flags
        assertTrue(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                1, "内置屏幕", 0, "内置屏幕"));
        // Reject primary display (ID 0)
        assertFalse(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                Display.DEFAULT_DISPLAY, "内置屏幕", 0, "内置屏幕"));
        // Reject private virtual display (e.g. screen recorder / presentation)
        assertFalse(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                2, "内置屏幕", Display.FLAG_PRIVATE, "内置屏幕"));
        // Reject scrcpy / wireless projection with distinct display name
        assertFalse(XiaomiRearScreenModel.isMatchingRearBuiltInDisplay(
                3, "scrcpy", 0, "内置屏幕"));

        // StageView 3rd page visibility policy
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
                true);
        assertEquals(157_440, maxRvBytes);
        assertTrue("Single RemoteViews bitmap payload must remain well below 500 KB ceiling",
                maxRvBytes < XiaomiRearScreenModel.MAX_SINGLE_RV_BITMAP_BYTES);
    }

    @Test
    public void doubleTapAntiMistouchGateRequiresSecondTapWithinWindowAndResetsAcrossActionsOrVehicles() {
        XiaomiRearScreenModel.DoubleTapGate gate = new XiaomiRearScreenModel.DoubleTapGate();

        // 1st tap arms and waits
        assertEquals(
                XiaomiRearScreenModel.TapOutcome.ARMED_WAIT_SECOND_TAP,
                gate.onSlotTapped(CarAction.LOCK, "GALAXY#v1", true, 1_000L));
        assertEquals(CarAction.LOCK, gate.activePendingAction("GALAXY#v1", 2_500L));
        assertNull(gate.activePendingAction("GALAXY#v2", 2_500L));

        // Switching to TRUNK mid-window re-arms TRUNK instead of executing LOCK or TRUNK immediately
        assertEquals(
                XiaomiRearScreenModel.TapOutcome.ARMED_WAIT_SECOND_TAP,
                gate.onSlotTapped(CarAction.TRUNK, "GALAXY#v1", true, 2_800L));
        assertEquals(CarAction.TRUNK, gate.activePendingAction("GALAXY#v1", 3_000L));

        // 2nd tap on TRUNK within 3.5s executes and clears
        assertEquals(
                XiaomiRearScreenModel.TapOutcome.EXECUTE_NOW,
                gate.onSlotTapped(CarAction.TRUNK, "GALAXY#v1", true, 4_500L));
        assertNull(gate.activePendingAction("GALAXY#v1", 4_501L));

        // Expired window requires re-arming
        assertEquals(
                XiaomiRearScreenModel.TapOutcome.ARMED_WAIT_SECOND_TAP,
                gate.onSlotTapped(CarAction.LOCK, "GALAXY#v1", true, 10_000L));
        assertEquals(
                XiaomiRearScreenModel.TapOutcome.ARMED_WAIT_SECOND_TAP,
                gate.onSlotTapped(CarAction.LOCK, "GALAXY#v1", true, 10_000L + XiaomiRearScreenModel.DOUBLE_TAP_WINDOW_MS + 1L));

        // Single-tap mode executes immediately
        assertEquals(
                XiaomiRearScreenModel.TapOutcome.EXECUTE_NOW,
                gate.onSlotTapped(CarAction.CLIMATE, "GALAXY#v1", false, 20_000L));
    }

    @Test
    public void repostDeduplicationSuppressesTimestampChurnDuringAodDozeWhileAllowingTelemetryOrUrgentChanges() {
        XiaomiRearScreenModel.CardSnapshotKey base = new XiaomiRearScreenModel.CardSnapshotKey(
                "GALAXY#v1", "星舰 7", "865 km · 81%", "已驻车 · 14:26",
                "lock:已上锁:false|climate:空调:false|", "auto:hash1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, false);

        // Identical key never reposts even when screen is on
        assertFalse(XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(base, base, true));

        // Timestamp-only subtitle change: reposts when rear screen is ON, suppressed in OFF/DOZE
        XiaomiRearScreenModel.CardSnapshotKey minorTimeTick = new XiaomiRearScreenModel.CardSnapshotKey(
                "GALAXY#v1", "星舰 7", "865 km · 81%", "已驻车 · 14:27",
                "lock:已上锁:false|climate:空调:false|", "auto:hash1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, false);
        assertTrue(XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(base, minorTimeTick, true));
        assertFalse(XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(base, minorTimeTick, false));

        // Lock state change reposts even in OFF/DOZE so AOD stays truthful
        XiaomiRearScreenModel.CardSnapshotKey unlocked = new XiaomiRearScreenModel.CardSnapshotKey(
                "GALAXY#v1", "星舰 7", "865 km · 81%", "未上锁 · 14:27",
                "lock:已解锁:false|climate:空调:false|", "auto:hash1",
                XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW, false);
        assertTrue(XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(base, unlocked, false));
    }

    @Test
    public void resolvesRearSlotsSubtitleGuardsAndStageViewThreePagePaging() {
        VehicleStatus phev = new VehicleStatus(
                865, 138, 727, 81, 68, "已驻车", 1_735_000_000_000L, "14:26");
        List<PhoneCockpitCard.TileModel> tiles = Arrays.asList(
                new PhoneCockpitCard.TileModel(CarAction.LOCK, CarAction.LOCK, "车锁", "已锁", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.CLIMATE, CarAction.CLIMATE, "空调", "已开", true, true, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.TRUNK, CarAction.TRUNK, "后备箱", "", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.FIND, CarAction.FIND, "寻车", "", true, false, false, ""));

        PhoneCockpitCard.Model armedModel = new PhoneCockpitCard.Model(
                true, "星舰 7", "已驻车", PhoneCockpitCard.StatusTone.NORMAL,
                "865", "km", "综合续航", true, WearDialConfig.CarMode.AUTO, 1.0f,
                Arrays.asList(new PhoneCockpitCard.EnergyBarModel("纯电", "138 km · 81%", 81, false)),
                "更新于 14:26", true, false, true, tiles,
                VehicleType.CAR, Collections.emptyList(), "");

        assertEquals("865 km · 81%", XiaomiRearScreenModel.formatRearHeroLine(armedModel));
        assertEquals("已驻车 · 14:26", XiaomiRearScreenModel.formatRearSubtitle(armedModel, "", ""));
        assertEquals("再点一次确认「车锁」(3.5秒内)",
                XiaomiRearScreenModel.formatRearSubtitle(armedModel, "", "车锁"));

        // Custom preferred slot ordering picks FIND, LOCK, CLIMATE
        List<PhoneCockpitCard.TileModel> resolved = XiaomiRearScreenModel.resolveDisplaySlots(
                BrandConfig.GALAXY,
                armedModel,
                Arrays.asList(CarAction.FIND, CarAction.LOCK, CarAction.CLIMATE));
        assertEquals(3, resolved.size());
        assertEquals(CarAction.FIND, resolved.get(0).slotAction());
        assertEquals("已上锁", XiaomiRearScreenModel.formatSlotButtonText(resolved.get(1), false));
        assertEquals("确认车锁", XiaomiRearScreenModel.formatSlotButtonText(resolved.get(1), true));
        assertEquals("空调·开", XiaomiRearScreenModel.formatSlotButtonText(resolved.get(2), false));

        // Anti-crossover banner overrides rear subtitle
        PhoneCockpitCard.Model fusedModel = new PhoneCockpitCard.Model(
                true, "星舰 7", "已驻车", PhoneCockpitCard.StatusTone.ALERT,
                "865", "km", "综合续航", false, WearDialConfig.CarMode.AUTO, 1.0f,
                Collections.emptyList(), "更新于 14:26", true, false, true, tiles,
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

        // Top calibration bar collapses on Page 2 (Xiaomi Rear Card)
        assertEquals(
                PhoneCockpitCard.TopCalibrationBarState.HIDDEN,
                PhoneCockpitCard.resolveTopCalibrationBarState(
                        true, true, false, false, true, false, true, true, true));

        // Studio entry routing
        assertEquals(
                WearDialStudioModel.StudioScope.REAR_SCREEN,
                WearDialStudioModel.StudioScope.defaultFor(WearDialStudioModel.EntrySource.REAR_CARD));
    }
}
