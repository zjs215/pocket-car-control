package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ExternalVisibleSlotDenominatorTest {

    private static Path resolveBrandPacksDir() {
        String[] candidates = new String[]{"../../brand-packs", "../brand-packs", "brand-packs"};
        for (int i = 0; i < candidates.length; i++) {
            Path dir = Paths.get(candidates[i]);
            if (Files.isDirectory(dir)) return dir;
        }
        throw new IllegalStateException("brand-packs directory not found");
    }

    private static BrandPack loadPack(String jsonFileName) throws Exception {
        byte[] raw = Files.readAllBytes(resolveBrandPacksDir().resolve(jsonFileName));
        return BrandPack.parse(new JSONObject(new String(raw, StandardCharsets.UTF_8)));
    }

    @Test
    public void ninebotMutuallyExclusiveLockUnlockSlotsCountAsThreeActiveSlotsAndDiagnosticsIncludeSeatLabel() throws Exception {
        BrandPack ninebotPack = loadPack("ninebot.json");
        BrandConfig ninebot = new BrandConfig(ninebotPack);
        assertEquals(4, ninebot.slots.size());

        // FB-261229-8698: locked state has imgLock VISIBLE and imgUnlock GONE
        Set<String> lockedVisible = new HashSet<String>(Arrays.asList("imgLock", "rlSeat", "imgBell"));
        Map<CarAction, BrandAdapter.Control> controls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        controls.put(CarAction.LOCK, new BrandAdapter.Control(
                new BrandAdapter.Target(ninebot.brand, 11, 1L, "imgLock", "fp_lock", "解锁", "locked", ControlDirection.UNLOCK, null, 1L),
                "", "", "", ControlDirection.UNLOCK, false));
        controls.put(CarAction.TRUNK, new BrandAdapter.Control(
                new BrandAdapter.Target(ninebot.brand, 11, 1L, "rlSeat", "fp_seat", "开座桶", "", null, null, 1L),
                "", "", "", null, true));
        controls.put(CarAction.FIND, new BrandAdapter.Control(
                new BrandAdapter.Target(ninebot.brand, 11, 1L, "imgBell", "fp_bell", "闪灯", "", null, null, 1L),
                "", "", "闪灯", null, true));

        List<String> lockedDisplay = GalaxyWidgets.resolveDisplayControlSlots(ninebot, lockedVisible, controls);
        assertEquals(Arrays.asList("imgLock", "rlSeat", "imgBell"), lockedDisplay);

        WidgetConfigurationPolicy.IncompleteRecognitionGuide guide =
                WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                        true, false, false, false, false, false, false, false, false, false, false,
                        controls.size(), 3, lockedDisplay.size(),
                        ninebot.name, ninebot.appName, "功能已同步 · 3/3",
                        Arrays.asList("1 车锁", "2 开座桶", "3 闪灯"));
        assertFalse(guide.visible());

        // Unlocked state: imgUnlock VISIBLE and imgLock GONE -> also 3 active slots
        Set<String> unlockedVisible = new HashSet<String>(Arrays.asList("imgUnlock", "rlSeat", "imgBell"));
        Map<CarAction, BrandAdapter.Control> unlockedControls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        unlockedControls.put(CarAction.LOCK, new BrandAdapter.Control(
                new BrandAdapter.Target(ninebot.brand, 11, 2L, "imgUnlock", "fp_unlock", "上锁", "unlocked", ControlDirection.LOCK, null, 2L),
                "", "", "", ControlDirection.LOCK, false));
        unlockedControls.put(CarAction.TRUNK, controls.get(CarAction.TRUNK));
        unlockedControls.put(CarAction.FIND, controls.get(CarAction.FIND));
        assertEquals(Arrays.asList("imgUnlock", "rlSeat", "imgBell"),
                GalaxyWidgets.resolveDisplayControlSlots(ninebot, unlockedVisible, unlockedControls));

        // Genuinely unrecognized visible slot still triggers 2/3 incomplete guide
        Map<CarAction, BrandAdapter.Control> partialControls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        partialControls.put(CarAction.LOCK, controls.get(CarAction.LOCK));
        partialControls.put(CarAction.FIND, controls.get(CarAction.FIND));
        List<String> partialDisplay = GalaxyWidgets.resolveDisplayControlSlots(ninebot, lockedVisible, partialControls);
        assertEquals(3, partialDisplay.size());
        WidgetConfigurationPolicy.IncompleteRecognitionGuide partialGuide =
                WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                        true, false, false, false, false, false, false, false, false, false, false,
                        partialControls.size(), 2, partialDisplay.size(),
                        ninebot.name, ninebot.appName, "功能已同步 · 2/3",
                        Arrays.asList("1 车锁", "2 待识别", "3 闪灯"));
        assertTrue(partialGuide.visible());
        assertEquals(2, partialGuide.recognizedCount());
        assertEquals(3, partialGuide.totalSlotCount());

        // WearDiagnostics prints explicit two-wheel rewritten label (label=开座桶) even when raw slotLabel is empty
        String diag = WearDiagnostics.formatWidgetSnapshot(ninebot, true, true, "", true, controls);
        assertTrue(diag.contains("action=trunk | label=开座桶 | slot=rlSeat"));
    }

    @Test
    public void svwMultiVariantLayoutUsesVisibleBranchSlotsInsteadOfAllTenDeclaredSlots() throws Exception {
        BrandPack svwPack = loadPack("svw.json");
        BrandConfig svw = new BrandConfig(svwPack);
        assertEquals(10, svw.slots.size());

        // FB-261229-FNMR: mos_layout_widget2x4_new shows only the 4 fl_* Ingeek slots (other 6 are GONE)
        Set<String> ingeekVisible = new HashSet<String>(Arrays.asList("fl_lock", "fl_air", "fl_star", "fl_horn"));
        List<String> resolved = GalaxyWidgets.resolveDisplayControlSlots(
                svw, ingeekVisible, Collections.<CarAction, BrandAdapter.Control>emptyMap());
        assertEquals(Arrays.asList("fl_lock", "fl_air", "fl_star", "fl_horn"), resolved);

        // Before layout inflation (empty visible & empty controls), falls back to full declared slots
        assertEquals(10, GalaxyWidgets.resolveDisplayControlSlots(
                svw, Collections.<String>emptySet(), Collections.<CarAction, BrandAdapter.Control>emptyMap()).size());
    }
}
