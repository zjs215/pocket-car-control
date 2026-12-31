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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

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
    public void matchesVerifiedBydBackDoorWhiteDigestAndRejectsOpenBackdoorDigest() {
        WidgetIcons.Match closeMatch = WidgetIcons.matchBydSupplementalBackDoorDigest16(
                "0000000000001c001f0001e0003800080008018c03cc1e781e7003c000000000:00300e010d150700");
        assertNotNull(closeMatch);
        assertEquals(CarAction.TRUNK, closeMatch.action());
        assertEquals(ControlDirection.CLOSE, closeMatch.direction());

        WidgetIcons.Match openDigest = WidgetIcons.matchBydSupplementalBackDoorDigest16(
                "0000000000001c001f0001e0003800080008018c03cc1e781e7003c000000000:00230e010d150700");
        assertNull(openDigest);
    }

    @Test
    public void pixelMatcherEnforcesL1CeilingAndOpenBackdoorSeparationGap() {
        int size = 48 * 48;
        int[] backDoorRef = new int[size];
        int[] openDoorRef = new int[size];
        int[] sample = new int[size];
        for (int i = 0; i < 320; i++) {
            backDoorRef[i] = 0xFFFFFFFF;
            sample[i] = 0xFAFFFFFF;
        }
        for (int i = 320; i < 640; i++) {
            openDoorRef[i] = 0xFFFFFFFF;
        }

        WidgetIcons.Match matched = WidgetIcons.matchBydSupplementalBackDoorPixels(
                sample,
                Collections.singletonList(backDoorRef),
                Collections.singletonList(openDoorRef));
        assertNotNull(matched);
        assertEquals(CarAction.TRUNK, matched.action());
        assertEquals(ControlDirection.CLOSE, matched.direction());

        // Ambiguous sample equidistant to open_backdoor must be rejected.
        WidgetIcons.Match ambiguous = WidgetIcons.matchBydSupplementalBackDoorPixels(
                sample,
                Collections.singletonList(backDoorRef),
                Collections.singletonList(backDoorRef));
        assertNull(ambiguous);
    }

    @Test
    public void dualTrunkOpenAndCloseSlotsPromoteCleanlyOnBydConfig() throws Exception {
        String raw = new String(Files.readAllBytes(resolveBydPackJson()), StandardCharsets.UTF_8);
        BrandPack pack = BrandPack.parse(new JSONObject(raw));
        BrandConfig byd = new BrandConfig(pack);

        Map<CarAction, BrandAdapter.Control> live = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        CarAction firstSlot = GalaxyWidgets.resolveSlotAction(byd, CarAction.TRUNK, ControlDirection.OPEN, live);
        assertEquals(CarAction.TRUNK, firstSlot);
        live.put(firstSlot, new BrandAdapter.Control(null, "", "", "开后备箱", ControlDirection.OPEN));

        CarAction secondSlot = GalaxyWidgets.resolveSlotAction(byd, CarAction.TRUNK, ControlDirection.CLOSE, live);
        assertNotNull(secondSlot);
        assertEquals(CarAction.LI_FRUNK, secondSlot);
        assertEquals("开后备箱", GalaxyWidgets.resolveDirectionalSlotLabel(byd, CarAction.TRUNK, ControlDirection.OPEN, true));
        assertEquals("关后备箱", GalaxyWidgets.resolveDirectionalSlotLabel(byd, CarAction.TRUNK, ControlDirection.CLOSE, true));
    }
}
