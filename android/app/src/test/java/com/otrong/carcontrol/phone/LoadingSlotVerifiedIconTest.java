package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class LoadingSlotVerifiedIconTest {
    private static Path resolveChanganPackJson() {
        for (String candidate : Arrays.asList("../../brand-packs/changan.json", "../brand-packs/changan.json", "brand-packs/changan.json")) {
            Path p = Paths.get(candidate);
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        throw new AssertionError("Cannot locate brand-packs/changan.json");
    }

    @Test
    public void recognizesChanganStuckSpinnerSlot1WithVerifiedClosedLockDigestAsLoading4Of4() throws Exception {
        String raw = new String(Files.readAllBytes(resolveChanganPackJson()), StandardCharsets.UTF_8);
        BrandConfig changan = new BrandConfig(BrandPack.parse(new JSONObject(raw)));

        WidgetIcons.Match closedLockMatch = WidgetIcons.matchChanganTrad4x2Digest16(
                "000003c007e00c3008100ff03ffc2004218421842004200420043ffc0ff00000:0c12234149494103");
        assertNotNull(closedLockMatch);
        assertEquals(CarAction.LOCK, closedLockMatch.action());

        Map<CarAction, BrandAdapter.Control> live = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        BrandAdapter.Target t2 = new BrandAdapter.Target(
                changan.brand, 1, 1L, "widget_bt2_container", "fp2", "开启空调", "", ControlDirection.OPEN, null, 0L);
        BrandAdapter.Target t3 = new BrandAdapter.Target(
                changan.brand, 1, 1L, "widget_bt3_container", "fp3", "寻车", "", null, null, 0L);
        BrandAdapter.Target t4 = new BrandAdapter.Target(
                changan.brand, 1, 1L, "widget_bt4_container", "fp4", "开启透气", "", ControlDirection.OPEN, null, 0L);
        live.put(CarAction.CLIMATE, new BrandAdapter.Control(t2, "", "", "空调", ControlDirection.OPEN, false));
        live.put(CarAction.FIND, new BrandAdapter.Control(t3, "", "", "寻车", null, true));
        live.put(CarAction.WINDOW_OPEN, new BrandAdapter.Control(t4, "", "", "透气", ControlDirection.OPEN, false));

        Map<String, WidgetIcons.Match> coldLoading = new LinkedHashMap<String, WidgetIcons.Match>();
        coldLoading.put("widget_bt1_container", closedLockMatch);

        Map<String, BrandAdapter.Control> resolvedLoading = GalaxyWidgets.resolveColdLoadingSlotControls(
                changan, coldLoading, live, Collections.<WidgetTree.Button>emptyList());
        assertEquals(1, resolvedLoading.size());
        BrandAdapter.Control lockLoading = resolvedLoading.get("widget_bt1_container");
        assertNotNull(lockLoading);
        assertFalse(lockLoading.ready());
        assertEquals("loading", lockLoading.slotState());
        assertEquals("加载中", lockLoading.blockedReason());
        assertEquals("widget_bt1_container", lockLoading.effectiveSlot());

        Map<CarAction, BrandAdapter.Control> allControls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        allControls.put(CarAction.LOCK, lockLoading);
        allControls.putAll(live);
        assertEquals(4, allControls.size());

        String slot1Summary = MainActivity.formatRecognizedSlotSummaryLabel(changan, "widget_bt1_container", allControls);
        assertTrue("Unexpected summary: " + slot1Summary, slot1Summary.endsWith("（同步中）"));
        assertFalse(slot1Summary.contains("待识别"));

        int matchedSlots = MainActivity.countMatchedDisplaySlots(changan.slots, allControls);
        assertEquals(4, matchedSlots);
        WidgetConfigurationPolicy.IncompleteRecognitionGuide guide =
                WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                        true, false, false, false, false, false, false, false, false, false, false,
                        allControls.size(), matchedSlots, changan.slots.size(),
                        changan.name, changan.appName, "功能已同步 · 4/4",
                        Arrays.asList("1 " + slot1Summary, "2 空调", "3 寻车", "4 透气"));
        assertFalse(guide.visible());
    }

    @Test
    public void rejectsDuplicateTemplateClosedLockIconsAcrossMultipleLoadingSlots() throws Exception {
        String raw = new String(Files.readAllBytes(resolveChanganPackJson()), StandardCharsets.UTF_8);
        BrandConfig changan = new BrandConfig(BrandPack.parse(new JSONObject(raw)));
        WidgetIcons.Match closedLockMatch = WidgetIcons.matchChanganTrad4x2Digest16(
                "000003c007e00c3008100ff03ffc2004218421842004200420043ffc0ff00000:0c12234149494103");

        Map<String, WidgetIcons.Match> duplicateTemplate = new LinkedHashMap<String, WidgetIcons.Match>();
        duplicateTemplate.put("widget_bt1_container", closedLockMatch);
        duplicateTemplate.put("widget_bt2_container", closedLockMatch);

        Map<String, BrandAdapter.Control> resolved = GalaxyWidgets.resolveColdLoadingSlotControls(
                changan,
                duplicateTemplate,
                Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                Collections.<WidgetTree.Button>emptyList());
        assertTrue(resolved.isEmpty());
    }
}
