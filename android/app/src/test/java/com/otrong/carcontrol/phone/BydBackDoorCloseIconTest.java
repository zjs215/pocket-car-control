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
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class BydBackDoorCloseIconTest {
    private static Path resolveBydPackJson() {
        for (String candidate : Arrays.asList("../../brand-packs/byd.json", "../brand-packs/byd.json", "brand-packs/byd.json")) {
            Path p = Paths.get(candidate);
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        throw new AssertionError("Cannot locate brand-packs/byd.json");
    }

    @Test
    public void matchesVerifiedBydDayAndNightBackDoorDigestsAndRejectsOpenBackdoorDigests() {
        // Dark mode white glyph (FB-261230-69W8)
        WidgetIcons.Match nightClose = WidgetIcons.matchBydSupplementalBackDoorDigest16(
                "0000000000001c001f0001e0003800080008018c03cc1e781e7003c000000000:00300e010d150700");
        assertNotNull(nightClose);
        assertEquals(CarAction.TRUNK, nightClose.action());
        assertEquals(ControlDirection.CLOSE, nightClose.direction());

        WidgetIcons.Match nightOpen = WidgetIcons.matchBydSupplementalBackDoorDigest16(
                "0000000000001c001f0001e0003800080008018c03cc1e781e7003c000000000:00230e010d150700");
        assertNull(nightOpen);

        // Light mode dark glyph (Song Pro DM-i & FB-261231-BZD2 ic_9 vs ic_8)
        WidgetIcons.Match dayClose = WidgetIcons.matchBydSupplementalBackDoorDigest16(
                "0000000000001c001f8001e0003800080008018c03cc1e781e7003c000000000:00300e0109150600");
        assertNotNull(dayClose);
        assertEquals(CarAction.TRUNK, dayClose.action());
        assertEquals(ControlDirection.CLOSE, dayClose.direction());

        WidgetIcons.Match dayOpen = WidgetIcons.matchBydSupplementalBackDoorDigest16(
                "0000000000381ce01f8001e0003800080008018c03cc1e781e7003c000000000:00230e0109150600");
        assertNull(dayOpen);
    }

    @Test
    public void pixelMatcherDisambiguatesSharedCarBodyViaLocalizedTailgateLidAndRejectsAmbiguousSamples() {
        int size = 48 * 48;
        int[] backDoorRef = new int[size];
        int[] openDoorRef = new int[size];
        int[] closeSample = new int[size];
        int[] openSample = new int[size];

        for (int i = 400; i < 660; i++) {
            backDoorRef[i] = 0xEE1F2937;
            openDoorRef[i] = 0xEE1F2937;
            closeSample[i] = 0xEA1F2937;
            openSample[i] = 0xEA1F2937;
        }
        for (int i = 100; i < 147; i++) {
            openDoorRef[i] = 0xEE1F2937;
            openSample[i] = 0xEA1F2937;
        }

        WidgetIcons.Match matchedClose = WidgetIcons.matchBydSupplementalBackDoorPixels(
                closeSample,
                Collections.singletonList(backDoorRef),
                Collections.singletonList(openDoorRef));
        assertNotNull(matchedClose);
        assertEquals(CarAction.TRUNK, matchedClose.action());
        assertEquals(ControlDirection.CLOSE, matchedClose.direction());

        WidgetIcons.Match rejectedOpen = WidgetIcons.matchBydSupplementalBackDoorPixels(
                openSample,
                Collections.singletonList(backDoorRef),
                Collections.singletonList(openDoorRef));
        assertNull(rejectedOpen);

        WidgetIcons.Match ambiguous = WidgetIcons.matchBydSupplementalBackDoorPixels(
                closeSample,
                Collections.singletonList(backDoorRef),
                Collections.singletonList(backDoorRef));
        assertNull(ambiguous);
    }

    @Test
    public void dualTrunkOpenAndCloseSlotsPromoteToRearScreenSlot4PickerAndRenderSemanticMicroLabels() throws Exception {
        String raw = new String(Files.readAllBytes(resolveBydPackJson()), StandardCharsets.UTF_8);
        BrandPack pack = BrandPack.parse(new JSONObject(raw));
        BrandConfig byd = new BrandConfig(pack);

        int cardId = 21;
        Map<CarAction, BrandAdapter.Control> live = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        BrandAdapter.Target unlockTarget = new BrandAdapter.Target(
                byd.brand, cardId, 9L, "item_widget1", "fp_unlock", "解锁", "", ControlDirection.UNLOCK, null, 0L);
        live.put(CarAction.UNLOCK, new BrandAdapter.Control(unlockTarget, "", "", "解锁", ControlDirection.UNLOCK, true));

        BrandAdapter.Target lockTarget = new BrandAdapter.Target(
                byd.brand, cardId, 9L, "item_widget2", "fp_lock", "上锁", "", ControlDirection.LOCK, null, 0L);
        live.put(CarAction.LOCK, new BrandAdapter.Control(lockTarget, "", "", "上锁", ControlDirection.LOCK, false));

        CarAction firstTrunk = GalaxyWidgets.resolveSlotAction(byd, CarAction.TRUNK, ControlDirection.OPEN, live);
        assertEquals(CarAction.TRUNK, firstTrunk);
        String openLabel = GalaxyWidgets.resolveDirectionalSlotLabel(byd, CarAction.TRUNK, ControlDirection.OPEN, true);
        assertEquals("开后备箱", openLabel);
        BrandAdapter.Target openTrunkTarget = new BrandAdapter.Target(
                byd.brand, cardId, 9L, "item_widget3", "fp_trunk_open", openLabel, "", ControlDirection.OPEN, null, 0L);
        live.put(firstTrunk, new BrandAdapter.Control(openTrunkTarget, "", "", openLabel, ControlDirection.OPEN, false));

        CarAction secondTrunk = GalaxyWidgets.resolveSlotAction(byd, CarAction.TRUNK, ControlDirection.CLOSE, live);
        assertNotNull(secondTrunk);
        assertEquals(CarAction.LI_FRUNK, secondTrunk);
        String closeLabel = GalaxyWidgets.resolveDirectionalSlotLabel(byd, CarAction.TRUNK, ControlDirection.CLOSE, true);
        assertEquals("关后备箱", closeLabel);
        BrandAdapter.Target closeTrunkTarget = new BrandAdapter.Target(
                byd.brand, cardId, 9L, "item_widget4", "fp_trunk_close", closeLabel, "", ControlDirection.CLOSE, null, 0L);
        live.put(secondTrunk, new BrandAdapter.Control(closeTrunkTarget, "", "", closeLabel, ControlDirection.CLOSE, false));

        VehicleStatus status = new VehicleStatus(658, null, null, 82, 59, "", 1_767_226_620_000L, "01-01 08:17");
        PhoneCockpitCard.Model cockpitModel = PhoneCockpitCard.compileModel(
                byd, "宋ProDM-i", status, WearDialConfig.Snapshot.DEFAULT, live, true, false, true);
        assertEquals(4, cockpitModel.tiles().size());
        assertEquals(CarAction.LI_FRUNK, cockpitModel.tiles().get(3).slotAction());
        assertEquals(CarAction.TRUNK, cockpitModel.tiles().get(3).iconAction());
        assertEquals("关后备箱", cockpitModel.tiles().get(3).label());
        assertTrue(cockpitModel.tiles().get(3).ready());

        List<XiaomiRearScreenModel.RearSlotOption> candidates =
                XiaomiRearScreenModel.buildSelectableSlotOptions(byd.vehicleType(), cockpitModel.tiles());
        assertEquals(5, candidates.size());
        assertEquals("解锁", XiaomiRearScreenModel.resolveSlotOptionPickerLabel(byd, candidates.get(0), live));
        assertEquals("上锁", XiaomiRearScreenModel.resolveSlotOptionPickerLabel(byd, candidates.get(1), live));
        assertEquals("开后备箱", XiaomiRearScreenModel.resolveSlotOptionPickerLabel(byd, candidates.get(2), live));
        assertEquals("关后备箱", XiaomiRearScreenModel.resolveSlotOptionPickerLabel(byd, candidates.get(3), live));
        assertEquals("刷新车况", XiaomiRearScreenModel.resolveSlotOptionPickerLabel(byd, candidates.get(4), live));

        List<PhoneCockpitCard.TileModel> resolved = XiaomiRearScreenModel.resolveDisplaySlotOptions(
                byd, cockpitModel, Collections.<XiaomiRearScreenModel.RearSlotOption>emptyList());
        assertEquals(4, resolved.size());
        assertEquals(CarAction.LI_FRUNK, resolved.get(3).slotAction());
        assertEquals("4 · 关后备箱", XiaomiRearScreenModel.formatCompactSlotPillLabel(3, resolved.get(3)));

        assertEquals("开尾门", XiaomiRearEnhancementPolicy.formatMicroSlotLabel(resolved.get(2), false, false));
        assertEquals("关尾门", XiaomiRearEnhancementPolicy.formatMicroSlotLabel(resolved.get(3), false, false));

        PhoneCockpitCard.TileModel nativeLiFrunk = new PhoneCockpitCard.TileModel(
                CarAction.LI_FRUNK, CarAction.LI_FRUNK, "前备厢", "", true, false, false, "");
        assertEquals("前备", XiaomiRearEnhancementPolicy.formatMicroSlotLabel(nativeLiFrunk, false, false));
        assertEquals(CarAction.TRUNK.id, ControlDispatches.function(CarAction.LI_FRUNK, closeTrunkTarget, closeLabel));
        assertTrue(byd.canonicalControlAction(CarAction.LI_FRUNK) == CarAction.TRUNK);
    }
}
