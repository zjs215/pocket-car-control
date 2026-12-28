package com.otrong.carcontrol.phone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONObject;
import org.junit.Test;

/**
 * Verifies that phone APP surfaces (native cockpit card, customizer phone preview & slot rows,
 * lockscreen queue labels, and virtual demo mode) preserve full natural action names (such as
 * {@code "快速升温"}, {@code "车窗微开"}, {@code "哨兵模式"}, {@code "方向盘加热"}, or brand-specific
 * {@code "透气模式"} / {@code "极速升温"}), while wearable bezel previews, wire {@code controlLabels},
 * and Xiaomi 2.1-inch rear-screen micro-captions keep compact 3-character abbreviations.
 */
public final class PhoneFullActionLabelsTest {

    @Test
    public void galaxyCockpitRendersFullFourAndFiveCharLabelsWhilePreservingUserCustomOverrides() {
        Map<CarAction, BrandAdapter.Control> controls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        controls.put(CarAction.LOCK, readyControl(
                BrandConfig.GALAXY, "s1", "解锁", WidgetTree.LOCKED, ControlDirection.UNLOCK, ""));
        controls.put(CarAction.FIND, readyControl(
                BrandConfig.GALAXY, "s2", "寻车", "", null, ""));
        controls.put(CarAction.HEAT, readyControl(
                BrandConfig.GALAXY, "s3", "开启快速升温", "", ControlDirection.OPEN, ""));
        controls.put(CarAction.COOL, readyControl(
                BrandConfig.GALAXY, "s4", "开启快速降温", "", ControlDirection.OPEN, ""));
        controls.put(CarAction.WINDOW_VENT, readyControl(
                BrandConfig.GALAXY, "s5", "车窗微开", "", ControlDirection.OPEN, ""));
        controls.put(CarAction.WINDOW_OPEN, readyControl(
                BrandConfig.GALAXY, "s6", "车窗全开", "", ControlDirection.OPEN, ""));
        controls.put(CarAction.SENTRY, readyControl(
                BrandConfig.GALAXY, "s7", "开启哨兵模式", "", ControlDirection.OPEN, ""));
        controls.put(CarAction.CHARGE_PORT, readyControl(
                BrandConfig.GALAXY, "s8", "开启充电口盖", "", ControlDirection.OPEN, ""));
        controls.put(CarAction.LI_WHEEL, readyControl(
                BrandConfig.GALAXY, "s9", "开启方向盘加热", "", ControlDirection.OPEN, ""));

        VehicleStatus status = new VehicleStatus(
                1303, 130, 1173, 85, 90, "已驻车", 1_735_000_000_000L, "12-29 07:08");

        PhoneCockpitCard.Model model = PhoneCockpitCard.compileModel(
                BrandConfig.GALAXY,
                "星耀8",
                status,
                WearDialConfig.Snapshot.DEFAULT,
                controls,
                true,
                false,
                true);

        Map<CarAction, String> rendered = new LinkedHashMap<CarAction, String>();
        for (PhoneCockpitCard.TileModel tile : model.tiles()) {
            rendered.put(tile.slotAction(), tile.label());
        }
        assertEquals("解锁", rendered.get(CarAction.LOCK));
        assertEquals("寻车", rendered.get(CarAction.FIND));
        assertEquals("快速升温", rendered.get(CarAction.HEAT));
        assertEquals("快速降温", rendered.get(CarAction.COOL));
        assertEquals("车窗微开", rendered.get(CarAction.WINDOW_VENT));
        assertEquals("车窗全开", rendered.get(CarAction.WINDOW_OPEN));
        assertEquals("哨兵模式", rendered.get(CarAction.SENTRY));
        assertEquals("充电口盖", rendered.get(CarAction.CHARGE_PORT));
        assertEquals("方向盘加热", rendered.get(CarAction.LI_WHEEL));

        // User-specified custom short label is never overwritten
        Map<String, String> customMap = new LinkedHashMap<String, String>();
        customMap.put("heat", "快升");
        WearDialConfig.Snapshot customDial = new WearDialConfig.Snapshot(
                WearDialConfig.TextScale.MEDIUM,
                2L,
                new WearDialConfig.BrandProfile(
                        WearDialConfig.CarMode.AUTO,
                        WearDialConfig.HeroMetric.AUTO,
                        true,
                        true,
                        false,
                        Collections.<String>emptyList(),
                        Collections.<String>emptySet(),
                        customMap));
        PhoneCockpitCard.Model customModel = PhoneCockpitCard.compileModel(
                BrandConfig.GALAXY, "星耀8", status, customDial, controls, true, false, true);
        String customHeat = "";
        for (PhoneCockpitCard.TileModel tile : customModel.tiles()) {
            if (tile.slotAction() == CarAction.HEAT) {
                customHeat = tile.label();
            }
        }
        assertEquals("快升", customHeat);
    }

    @Test
    public void lynkControlsExpandFullNamesOnPhoneWhileKeepingThreeCharWireLabelsForWearables() throws Exception {
        Map<CarAction, BrandAdapter.Control> lynkControls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        BrandAdapter.Target heatTarget = new BrandAdapter.Target(
                BrandConfig.Brand.LYNKCO, 1, 3L, "fr_kjck", "fp_heat",
                "快速升温", "快速升温", ControlDirection.OPEN, LynkWidgetIcons.Kind.HEAT, 0L);
        BrandAdapter.Target ventTarget = new BrandAdapter.Target(
                BrandConfig.Brand.LYNKCO, 1, 3L, "fr_window", "fp_vent",
                "车窗（微开）", "车窗微开", ControlDirection.OPEN, LynkWidgetIcons.Kind.WINDOW_VENT, 0L);
        BrandAdapter.Target sentryTarget = new BrandAdapter.Target(
                BrandConfig.Brand.LYNKCO, 1, 3L, "fr_ccqk", "fp_sentry",
                "哨兵模式", "哨兵模式", ControlDirection.OPEN, LynkWidgetIcons.Kind.SENTRY, 0L);

        lynkControls.put(CarAction.LYNK_KJCK, new BrandAdapter.Control(
                heatTarget, "", "off", heatTarget.lynkShortLabel(), ControlDirection.OPEN));
        lynkControls.put(CarAction.LYNK_WINDOW, new BrandAdapter.Control(
                ventTarget, "", "off", ventTarget.lynkShortLabel(), ControlDirection.OPEN));
        lynkControls.put(CarAction.LYNK_CCQK, new BrandAdapter.Control(
                sentryTarget, "", "off", sentryTarget.lynkShortLabel(), ControlDirection.OPEN));

        // 1. Wire protocol for watches/bands keeps <=3-char short labels
        JSONObject wire = new JSONObject();
        GarageApp.putControlDisplay(
                wire, BrandConfig.LYNKCO, lynkControls, true, Collections.<CarAction>emptySet(), true);
        JSONObject wireLabels = wire.getJSONObject("controlLabels");
        assertEquals("快升温", wireLabels.getString("lynk_kjck"));
        assertEquals("窗微开", wireLabels.getString("lynk_window"));
        assertEquals("哨兵", wireLabels.getString("lynk_ccqk"));

        // 2. Phone native cockpit card expands to full natural labels
        PhoneCockpitCard.Model cockpit = PhoneCockpitCard.compileModel(
                BrandConfig.LYNKCO,
                "领克 08",
                new VehicleStatus(980, 185, 795, 88, 72, "已驻车", 1_735_000_000_000L, "08:00"),
                WearDialConfig.Snapshot.DEFAULT,
                lynkControls,
                true,
                false,
                true);
        Map<CarAction, String> phoneTiles = new LinkedHashMap<CarAction, String>();
        for (PhoneCockpitCard.TileModel tile : cockpit.tiles()) {
            phoneTiles.put(tile.slotAction(), tile.label());
        }
        assertEquals("快速升温", phoneTiles.get(CarAction.LYNK_KJCK));
        assertEquals("车窗微开", phoneTiles.get(CarAction.LYNK_WINDOW));
        assertEquals("哨兵模式", phoneTiles.get(CarAction.LYNK_CCQK));

        // 3. Phone lockscreen queue notification expands 3-char slot labels
        assertEquals("快速升温", LockedActionQueue.actionDisplayLabel(
                BrandConfig.LYNKCO, CarAction.LYNK_KJCK, "快升温"));
        assertEquals("车窗微开", LockedActionQueue.actionDisplayLabel(
                BrandConfig.LYNKCO, CarAction.LYNK_WINDOW, "窗微开"));
    }

    @Test
    public void externalBrandPacksKeepAuthenticOfficialActionLabelsAndSmallScreensStayCompact() throws Exception {
        File packFile = resolveRepoFile("brand-packs/dist/xpeng-v2.brandpack", "brand-packs/dist/xpeng-v1.brandpack");
        if (packFile != null) {
            BrandPack xpengPack = BrandPackStore.verified(Files.readAllBytes(packFile.toPath()));
            BrandConfig xpeng = new BrandConfig(xpengPack);
            Map<CarAction, BrandAdapter.Control> controls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
            controls.put(CarAction.HEAT, readyControl(xpeng, "s1", "开启极速升温", "", ControlDirection.OPEN, ""));
            controls.put(CarAction.SENTRY, readyControl(xpeng, "s2", "开启哨兵模式", "", ControlDirection.OPEN, ""));

            PhoneCockpitCard.Model model = PhoneCockpitCard.compileModel(
                    xpeng, "MONA M03",
                    new VehicleStatus(null, 515, null, 88, null, "已驻车", 1_735_000_000_000L, "09:00"),
                    WearDialConfig.Snapshot.DEFAULT, controls, true, false, true);
            assertEquals("极速升温", model.tiles().get(0).label());
            assertEquals("哨兵模式", model.tiles().get(1).label());

            // Xiaomi 2.1-inch rear screen still compacts 4-char "极速升温" / "哨兵模式"
            assertEquals("快升温", XiaomiRearScreenModel.formatSlotButtonText(model.tiles().get(0), false));
            assertEquals("哨兵", XiaomiRearScreenModel.formatSlotButtonText(model.tiles().get(1), false));
        }

        // Studio preview separates PHONE_COCKPIT (full names) vs ROUND wearable bezel (3-char compact)
        List<CarAction> order = Arrays.asList(
                CarAction.LOCK, CarAction.HEAT, CarAction.WINDOW_VENT, CarAction.LI_WHEEL);
        Set<String> noHidden = new HashSet<String>();
        Map<String, String> noCustom = Collections.<String, String>emptyMap();
        Map<CarAction, BrandAdapter.Control> emptyLive = Collections.<CarAction, BrandAdapter.Control>emptyMap();

        List<String> phonePreview = WearDialStudioModel.buildPreviewButtonLabels(
                BrandConfig.GALAXY, order, noHidden, noCustom, emptyLive,
                WearDialStudioModel.PreviewFrame.PHONE_COCKPIT);
        assertEquals(Arrays.asList("车锁", "快速升温", "车窗微开", "方向盘加热"), phonePreview);

        List<String> watchPreview = WearDialStudioModel.buildPreviewButtonLabels(
                BrandConfig.GALAXY, order, noHidden, noCustom, emptyLive,
                WearDialStudioModel.PreviewFrame.ROUND);
        assertEquals(Arrays.asList("车锁", "快升温", "窗微开", "方向盘热"), watchPreview);

        // Two-column vs three-column tile title font sizing
        assertEquals(13.5f, PhoneCockpitCard.resolveTileTitleTextSizeSp("快速升温", 2, 1.0f), 0.01f);
        assertEquals(13.5f, PhoneCockpitCard.resolveTileTitleTextSizeSp("方向盘加热", 2, 1.0f), 0.01f);
        assertTrue(PhoneCockpitCard.resolveTileTitleTextSizeSp("快速升温", 3, 1.0f) < 13.5f);
        assertTrue(PhoneCockpitCard.resolveTileTitleTextSizeSp("方向盘加热", 3, 1.0f)
                < PhoneCockpitCard.resolveTileTitleTextSizeSp("快速升温", 3, 1.0f));
    }

    private static BrandAdapter.Control readyControl(
            BrandConfig brand,
            String slot,
            String title,
            String lockState,
            ControlDirection dir,
            String slotLabel) {
        BrandAdapter.Target target = new BrandAdapter.Target(
                brand.brand, 1, 1L, slot, "fp_" + slot, title, lockState, dir, null, 0L);
        return new BrandAdapter.Control(target, "", "", slotLabel, dir, dir == null);
    }

    private static File resolveRepoFile(String... candidates) {
        List<File> roots = Arrays.asList(
                new File("."),
                new File(".."),
                new File("../.."));
        for (String rel : candidates) {
            for (File r : roots) {
                File f = new File(r, rel);
                if (f.isFile()) return f;
            }
        }
        return null;
    }
}
