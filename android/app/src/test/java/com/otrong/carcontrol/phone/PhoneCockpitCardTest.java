package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class PhoneCockpitCardTest {

    @Test
    public void autoRevealOfficialWidgetHonorsSetupAndOfficialConfirmationGuards() {
        assertFalse(PhoneCockpitCard.shouldAutoRevealOfficialWidget(
                true, false, false, false, false));
        assertTrue(PhoneCockpitCard.shouldAutoRevealOfficialWidget(
                false, false, false, false, false));
        assertTrue(PhoneCockpitCard.shouldAutoRevealOfficialWidget(
                true, true, false, false, false));
        assertTrue(PhoneCockpitCard.shouldAutoRevealOfficialWidget(
                true, false, true, false, false));
        assertTrue(PhoneCockpitCard.shouldAutoRevealOfficialWidget(
                true, false, false, true, false));
        assertTrue(PhoneCockpitCard.shouldAutoRevealOfficialWidget(
                true, false, false, false, true));
    }

    @Test
    public void compilesPhevHeroMetricsEnergyBarsAndCustomCarMode() {
        VehicleStatus phev = new VehicleStatus(
                865, 138, 727, 81, 68, "已驻车", 1_735_000_000_000L, "14:26");

        PhoneCockpitCard.Model defaultModel = PhoneCockpitCard.compileModel(
                BrandConfig.GALAXY,
                "星舰 7",
                phev,
                WearDialConfig.Snapshot.DEFAULT,
                Map.of(),
                true,
                false,
                true);

        assertTrue(defaultModel.showTitle());
        assertEquals("星舰 7", defaultModel.title());
        assertEquals("已驻车", defaultModel.motionText());
        assertEquals(PhoneCockpitCard.StatusTone.NORMAL, defaultModel.statusTone());
        assertEquals("865", defaultModel.heroNumber());
        assertEquals("km", defaultModel.heroUnit());
        assertEquals("综合续航", defaultModel.heroCaption());
        assertTrue(defaultModel.showCarStage());
        assertEquals(2, defaultModel.energyBars().size());
        assertEquals("纯电", defaultModel.energyBars().get(0).kindLabel());
        assertEquals("138 km · 81%", defaultModel.energyBars().get(0).valueLabel());
        assertEquals(81, defaultModel.energyBars().get(0).percent());
        assertEquals("燃油", defaultModel.energyBars().get(1).kindLabel());
        assertEquals("727 km · 68%", defaultModel.energyBars().get(1).valueLabel());
        assertEquals("更新于 14:26", defaultModel.updatedText());

        // Switch to ELEC_PCT hero + CarMode.OFF + TextScale.LARGE + minimalMeta
        WearDialConfig.Snapshot bigPctDial = new WearDialConfig.Snapshot(
                WearDialConfig.TextScale.LARGE,
                3L,
                new WearDialConfig.BrandProfile(
                        WearDialConfig.CarMode.OFF,
                        WearDialConfig.HeroMetric.ELEC_PCT,
                        true,
                        false,
                        true,
                        List.of(),
                        Set.of(),
                        Map.of()));

        PhoneCockpitCard.Model bigModel = PhoneCockpitCard.compileModel(
                BrandConfig.GALAXY,
                "星舰 7",
                phev,
                bigPctDial,
                Map.of(),
                true,
                false,
                true);

        assertFalse(bigModel.showTitle());
        assertFalse(bigModel.showCarStage());
        assertEquals("", bigModel.motionText());
        assertEquals("81", bigModel.heroNumber());
        assertEquals("%", bigModel.heroUnit());
        assertEquals("当前电量", bigModel.heroCaption());
        assertEquals(WearDialConfig.TextScale.LARGE.factor, bigModel.textScaleFactor(), 0.001f);
        assertEquals("138 km", bigModel.energyBars().get(0).valueLabel());
        assertEquals("14:26", bigModel.updatedText());
    }

    @Test
    public void compilesOrderedControlTilesCustomLabelsUnlockedStateAndFiveSlotLayout() {
        Map<CarAction, BrandAdapter.Control> controls = new LinkedHashMap<>();
        controls.put(CarAction.LOCK, new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 7, 1L, "s1", "fp1",
                        "上锁", WidgetTree.UNLOCKED, ControlDirection.LOCK, null, 0L),
                "", "on", "", ControlDirection.LOCK));
        controls.put(CarAction.CLIMATE, new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 7, 1L, "s2", "fp2",
                        "关闭空调", "", ControlDirection.CLOSE, null, 0L),
                "", "on", "", ControlDirection.CLOSE));
        controls.put(CarAction.WINDOW_VENT, new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 7, 1L, "s3", "fp3",
                        "车窗透气", "", ControlDirection.OPEN, null, 0L),
                "", "off", "", ControlDirection.OPEN));
        controls.put(CarAction.TRUNK, new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 7, 1L, "s4", "fp4",
                        "后备箱", "", null, null, 0L),
                "", "", "", null));
        controls.put(CarAction.FIND, new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 7, 1L, "s5", "fp5",
                        "寻车", "", null, null, 0L),
                "", "", "", null));

        WearDialConfig.Snapshot dial = new WearDialConfig.Snapshot(
                WearDialConfig.TextScale.MEDIUM,
                2L,
                new WearDialConfig.BrandProfile(
                        WearDialConfig.CarMode.CUSTOM,
                        WearDialConfig.HeroMetric.AUTO,
                        true,
                        true,
                        false,
                        List.of("climate", "lock", "trunk", "window_vent", "find"),
                        Set.of(),
                        Map.of("climate", "极速凉", "find", "闪灯鸣笛")));

        PhoneCockpitCard.Model model = PhoneCockpitCard.compileModel(
                BrandConfig.GALAXY,
                "银河 E5",
                new VehicleStatus(null, 450, null, 90, null, "充电中", 1_735_000_000_000L, "09:15"),
                dial,
                controls,
                true,
                false,
                true);

        assertEquals(PhoneCockpitCard.StatusTone.CHARGING, model.statusTone());
        assertEquals("充电中", model.motionText());
        assertEquals(5, model.tiles().size());
        assertEquals(List.of(3, 2), PhoneCockpitCard.tileRowCounts(model.tiles().size()));

        PhoneCockpitCard.TileModel first = model.tiles().get(0);
        assertEquals(CarAction.CLIMATE, first.slotAction());
        assertEquals("极速凉", first.label());
        assertTrue(first.active());
        assertEquals("已开启", first.subtitle());

        PhoneCockpitCard.TileModel second = model.tiles().get(1);
        assertEquals(CarAction.LOCK, second.slotAction());
        assertEquals("上锁", second.label());
        assertTrue(second.active());
        assertTrue(second.unlockedIcon());
        assertEquals("当前未锁", second.subtitle());

        PhoneCockpitCard.TileModel fifth = model.tiles().get(4);
        assertEquals(CarAction.FIND, fifth.slotAction());
        assertEquals("闪灯鸣笛", fifth.label());
        assertTrue(fifth.ready());
    }

    @Test
    public void lynkUnverifiedSlotSuppressesCustomLabelUntilVerified() {
        Map<CarAction, BrandAdapter.Control> controls = new LinkedHashMap<>();
        controls.put(CarAction.LYNK_UNLOCK, new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.LYNKCO, 9, 2L, "fl_unlock", "fp_u",
                        "解锁", "车锁", ControlDirection.UNLOCK, LynkWidgetIcons.Kind.LOCK, 0L),
                "", "off", "解锁", ControlDirection.UNLOCK));
        controls.put(CarAction.LYNK_KJCK, new BrandAdapter.Control(
                null, "请手动标记领克按钮", "unknown", "待验证", null));

        WearDialConfig.Snapshot dial = new WearDialConfig.Snapshot(
                WearDialConfig.TextScale.SMALL,
                4L,
                new WearDialConfig.BrandProfile(
                        WearDialConfig.CarMode.AUTO,
                        WearDialConfig.HeroMetric.AUTO,
                        false,
                        true,
                        true,
                        List.of("lynk_unlock", "lynk_kjck"),
                        Set.of(),
                        Map.of("lynk_unlock", "秒解", "lynk_kjck", "伪装名")));

        PhoneCockpitCard.Model model = PhoneCockpitCard.compileModel(
                BrandConfig.LYNKCO,
                "领克 08",
                new VehicleStatus(920, 180, 740, 85, 70, "车门未锁", 1_735_000_000_000L, "18:02"),
                dial,
                controls,
                false,
                false,
                true);

        // Alert motion is NEVER hidden even when minimalMeta is true
        assertEquals(PhoneCockpitCard.StatusTone.ALERT, model.statusTone());
        assertEquals("车门未锁", model.motionText());
        assertTrue(model.energyBars().isEmpty());

        assertEquals(2, model.tiles().size());
        assertEquals("秒解", model.tiles().get(0).label());
        assertEquals(CarAction.LOCK, model.tiles().get(0).iconAction());
        assertTrue(model.tiles().get(0).ready());

        // Unverified Lynk slot must NOT show "伪装名"
        assertEquals("待验证", model.tiles().get(1).label());
        assertEquals("点此标记", model.tiles().get(1).subtitle());
        assertFalse(model.tiles().get(1).ready());
    }

    @Test
    public void retainsOfficialCarBitmapAndControlIconsAcrossRefreshFramesWithoutCrossBrandLeak() {
        // 1. Official car bitmap stays cached during refresh / loading / control-busy on the same brand
        assertTrue(PhoneCockpitCard.shouldRetainPreviousAutoCarBitmap(
                "GALAXY", "GALAXY", true, false, true));
        // Clears immediately when brand switches, card explicitly disables car image, or widget is idle with no car
        assertFalse(PhoneCockpitCard.shouldRetainPreviousAutoCarBitmap(
                "WULING", "GALAXY", true, false, true));
        assertFalse(PhoneCockpitCard.shouldRetainPreviousAutoCarBitmap(
                "GALAXY", "GALAXY", true, true, true));
        assertFalse(PhoneCockpitCard.shouldRetainPreviousAutoCarBitmap(
                "GALAXY", "GALAXY", true, false, false));
        assertFalse(PhoneCockpitCard.shouldRetainPreviousAutoCarBitmap(
                "GALAXY", "GALAXY", false, false, true));

        // 2. Official widget control icons stay retained across transient empty refresh frames on same brand & theme
        Map<String, String> cachedNight = Map.of(
                "find", "h_find_1",
                "lock", "h_lock_1",
                "purify", "h_purify_1",
                "trunk", "h_trunk_1");
        assertEquals(cachedNight, PhoneCockpitCard.mergeControlIconHashesForFrame(
                "GALAXY", false, "GALAXY", false, cachedNight, Map.of(), true));

        // Clears when idle with no extracted icons, or when brand / Day-Night theme changes
        assertTrue(PhoneCockpitCard.mergeControlIconHashesForFrame(
                "GALAXY", false, "GALAXY", false, cachedNight, Map.of(), false).isEmpty());
        assertTrue(PhoneCockpitCard.mergeControlIconHashesForFrame(
                "ZEEKR", false, "GALAXY", false, cachedNight, Map.of(), true).isEmpty());
        assertTrue(PhoneCockpitCard.mergeControlIconHashesForFrame(
                "GALAXY", true, "GALAXY", false, cachedNight, Map.of(), true).isEmpty());

        // 3. Verified tiles use official widget icon bitmap; unverified Lynk "待验证" falls back cleanly
        PhoneCockpitCard.TileModel galaxyLock = new PhoneCockpitCard.TileModel(
                CarAction.LOCK, CarAction.LOCK, "车锁", "已上锁", true, false, false, "");
        PhoneCockpitCard.TileModel verifiedLynk = new PhoneCockpitCard.TileModel(
                CarAction.LYNK_UNLOCK, CarAction.LOCK, "解锁", "", true, false, false, "");
        PhoneCockpitCard.TileModel unverifiedLynk = new PhoneCockpitCard.TileModel(
                CarAction.LYNK_KJCK, CarAction.LYNK_KJCK, "待验证", "点此标记", false, false, false, "请先识别");

        assertTrue(PhoneCockpitCard.shouldUseOfficialControlIcon(galaxyLock, true));
        assertFalse(PhoneCockpitCard.shouldUseOfficialControlIcon(galaxyLock, false));
        assertTrue(PhoneCockpitCard.shouldUseOfficialControlIcon(verifiedLynk, true));
        assertFalse(PhoneCockpitCard.shouldUseOfficialControlIcon(unverifiedLynk, true));
    }

    @Test
    public void tileRowCountsDistributeOneToFiveSlotsSymmetrically() {
        assertEquals(List.of(), PhoneCockpitCard.tileRowCounts(0));
        assertEquals(List.of(1), PhoneCockpitCard.tileRowCounts(1));
        assertEquals(List.of(2), PhoneCockpitCard.tileRowCounts(2));
        assertEquals(List.of(3), PhoneCockpitCard.tileRowCounts(3));
        assertEquals(List.of(2, 2), PhoneCockpitCard.tileRowCounts(4));
        assertEquals(List.of(3, 2), PhoneCockpitCard.tileRowCounts(5));
    }
}
