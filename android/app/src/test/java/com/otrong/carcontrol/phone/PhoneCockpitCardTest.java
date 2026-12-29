package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.Collections;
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

        // Deepal EREV without raw totalKm synthesizes 705 km 综合续航 while hiding unknown fuel % track
        VehicleStatus deepalErev = new VehicleStatus(
                null, 85, 620, 27, null, "已驻车", 1_735_000_000_000L, "12:10");
        PhoneCockpitCard.Model deepalModel = PhoneCockpitCard.compileModel(
                BrandConfig.GALAXY, "深蓝 S07", deepalErev, WearDialConfig.Snapshot.DEFAULT,
                Collections.<CarAction, BrandAdapter.Control>emptyMap(), true, false, true);
        assertEquals("705", deepalModel.heroNumber());
        assertEquals("km", deepalModel.heroUnit());
        assertEquals("综合续航", deepalModel.heroCaption());
        assertEquals(2, deepalModel.energyBars().size());
        assertTrue(deepalModel.energyBars().get(0).hasPercent());
        assertEquals(27, deepalModel.energyBars().get(0).percent());
        assertFalse("Missing fuelPercent must hide fuel progress bar instead of fabricating range-share %",
                deepalModel.energyBars().get(1).hasPercent());
        assertEquals(0, deepalModel.energyBars().get(1).percent());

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
    public void tileRowCountsDistributeOneToTwelveSlotsWithoutDroppingMultiRowWidgets() {
        assertEquals(List.of(), PhoneCockpitCard.tileRowCounts(0));
        assertEquals(List.of(1), PhoneCockpitCard.tileRowCounts(1));
        assertEquals(List.of(2), PhoneCockpitCard.tileRowCounts(2));
        assertEquals(List.of(3), PhoneCockpitCard.tileRowCounts(3));
        assertEquals(List.of(2, 2), PhoneCockpitCard.tileRowCounts(4));
        assertEquals(List.of(3, 2), PhoneCockpitCard.tileRowCounts(5));
        assertEquals(List.of(3, 3), PhoneCockpitCard.tileRowCounts(6));
        assertEquals(List.of(3, 2, 2), PhoneCockpitCard.tileRowCounts(7));
        assertEquals(List.of(3, 3, 2), PhoneCockpitCard.tileRowCounts(8));
        assertEquals(List.of(3, 3, 3), PhoneCockpitCard.tileRowCounts(9));
        assertEquals(List.of(3, 3, 2, 2), PhoneCockpitCard.tileRowCounts(10));
        assertEquals(List.of(3, 3, 3, 2), PhoneCockpitCard.tileRowCounts(11));
        assertEquals(List.of(3, 3, 3, 3), PhoneCockpitCard.tileRowCounts(12));
    }

    @Test
    public void multiSlotOfficialCardsKeepAllButtonsAndDeduplicateUpdatedPrefixAndVehicleTitle() {
        // 8-slot card (like Aion MiddleAppWidget) must render all 8 buttons on phone cockpit even with DEFAULT profile
        Map<CarAction, BrandAdapter.Control> eightControls = new LinkedHashMap<>();
        List<CarAction> eightActions = List.of(
                CarAction.LOCK, CarAction.CLIMATE, CarAction.WINDOW_OPEN, CarAction.WINDOW_VENT,
                CarAction.TRUNK, CarAction.SUNROOF, CarAction.ENGINE, CarAction.FIND);
        int idx = 0;
        for (CarAction action : eightActions) {
            idx++;
            eightControls.put(action, new BrandAdapter.Control(
                    new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, 5, 1L, "gv_" + idx, "fp_" + idx,
                            action.label, "", action == CarAction.LOCK ? ControlDirection.UNLOCK : ControlDirection.OPEN, null, 1L),
                    "", "", "", action == CarAction.LOCK ? ControlDirection.UNLOCK : ControlDirection.OPEN));
        }

        PhoneCockpitCard.Model model = PhoneCockpitCard.compileModel(
                BrandConfig.GALAXY,
                GarageApp.DEFAULT_VEHICLE_NAME,
                "AION Y Plus",
                new VehicleStatus(null, 389, null, 78, null, "", 1_735_000_000_000L, "更新于：12-23 13:20"),
                WearDialConfig.Snapshot.DEFAULT,
                eightControls,
                true,
                false,
                true);

        assertEquals("AION Y Plus", model.title());
        assertEquals("更新于 12-23 13:20", model.updatedText());
        assertEquals(8, model.tiles().size());
        assertEquals(List.of(3, 3, 2), PhoneCockpitCard.tileRowCounts(model.tiles().size()));

        // Custom user vehicle name overrides official widget title; placeholder official titles fall back cleanly
        assertEquals("黑武士", PhoneCockpitCard.resolveCockpitTitle(BrandConfig.GALAXY, "黑武士", "钛7"));
        assertEquals(GarageApp.DEFAULT_VEHICLE_NAME,
                PhoneCockpitCard.resolveCockpitTitle(BrandConfig.GALAXY, GarageApp.DEFAULT_VEHICLE_NAME, "我的爱车"));
        assertEquals("12-23 13:20", PhoneCockpitCard.formatUpdatedText("更新于： 12-23 13:20", true));
        assertEquals("更新于 08.04 12:00", PhoneCockpitCard.formatUpdatedText("更新于 08.04 12:00", false));
        assertEquals("更新于 12-23 07:33", PhoneCockpitCard.formatUpdatedText("更新于12-23 07:33", false));
        assertEquals("更新于 12-23 07:33", PhoneCockpitCard.formatUpdatedText("更新于 更新于12-23 07:33", false));
        assertEquals("更新于 14:45", PhoneCockpitCard.formatUpdatedText("车况更新于： 14:45", false));
    }

    @Test
    public void geelyCockpitWindowVentAndFullWindowTilesStayReadyWithSwitchStateCheckEnabled() {
        Map<CarAction, BrandAdapter.Control> closedVentControls = new LinkedHashMap<>();
        closedVentControls.put(CarAction.LOCK, readyControl(BrandConfig.GEELY, "wgFun1Container",
                "解锁车门", WidgetTree.LOCKED, ControlDirection.UNLOCK));
        closedVentControls.put(CarAction.CLIMATE, readyControl(BrandConfig.GEELY, "wgFun3Container",
                "开启空调", "", ControlDirection.OPEN));
        closedVentControls.put(CarAction.WINDOW_VENT, readyControl(BrandConfig.GEELY, "wgFun4Container",
                "车窗微开", "", ControlDirection.OPEN));
        closedVentControls.put(CarAction.FIND, readyControl(BrandConfig.GEELY, "wgFun2Container",
                "寻车", "", null));

        PhoneCockpitCard.Model closedModel = PhoneCockpitCard.compileModel(
                BrandConfig.GEELY,
                GarageApp.DEFAULT_VEHICLE_NAME,
                "",
                new VehicleStatus(508, null, null, null, 87, "已驻车", 1_735_000_000_000L, "更新于12-23 07:33"),
                WearDialConfig.Snapshot.DEFAULT,
                closedVentControls,
                true,
                false,
                true);

        assertEquals("更新于 12-23 07:33", closedModel.updatedText());
        PhoneCockpitCard.TileModel ventClosedTile = closedModel.tiles().stream()
                .filter(t -> t.slotAction() == CarAction.WINDOW_VENT)
                .findFirst()
                .orElseThrow();
        assertTrue(ventClosedTile.ready());
        assertFalse(ventClosedTile.active());
        assertEquals("车窗微开", ventClosedTile.label());
        assertEquals("", ventClosedTile.subtitle());
        assertEquals("", ventClosedTile.blockedReason());

        Map<CarAction, BrandAdapter.Control> openVentControls = new LinkedHashMap<>(closedVentControls);
        openVentControls.put(CarAction.WINDOW_VENT, readyControl(BrandConfig.GEELY, "wgFun4Container",
                "关闭车窗", "", ControlDirection.CLOSE));

        PhoneCockpitCard.Model openModel = PhoneCockpitCard.compileModel(
                BrandConfig.GEELY,
                GarageApp.DEFAULT_VEHICLE_NAME,
                "",
                new VehicleStatus(508, null, null, null, 87, "已驻车", 1_735_000_000_000L, "更新于12-23 07:33"),
                WearDialConfig.Snapshot.DEFAULT,
                openVentControls,
                true,
                false,
                true);
        PhoneCockpitCard.TileModel ventOpenTile = openModel.tiles().stream()
                .filter(t -> t.slotAction() == CarAction.WINDOW_VENT)
                .findFirst()
                .orElseThrow();
        assertTrue(ventOpenTile.ready());
        assertTrue(ventOpenTile.active());
        assertEquals("关窗", ventOpenTile.label());
        assertEquals("车窗已开", ventOpenTile.subtitle());
    }

    private static BrandAdapter.Control readyControl(
            BrandConfig brand,
            String slot,
            String title,
            String lockState,
            ControlDirection direction) {
        BrandAdapter.Target target = new BrandAdapter.Target(
                brand.brand, 7, 1L, slot, "fp-" + slot, title, lockState, direction, null, 0L);
        return new BrandAdapter.Control(target, "", "", "", direction, false);
    }

    @Test
    public void horizontalPagerSnapAndViewportHeightInterpolationHonorFlingAndDragThresholds() {
        // From Page 0 (native cockpit, startOffset = 0f):
        // Short drag (< 28%) snaps back to cockpit (false); deliberate drag (>= 28%) snaps to official card (true)
        assertFalse(PhoneCockpitCard.shouldSnapToOfficialPage(0f, 0.22f, 0f, 600f));
        assertTrue(PhoneCockpitCard.shouldSnapToOfficialPage(0f, 0.30f, 0f, 600f));
        // Fast left swipe (vx < -minFling) snaps to official even on short travel
        assertTrue(PhoneCockpitCard.shouldSnapToOfficialPage(0f, 0.14f, -850f, 600f));
        // Fast right reversal (vx >= +minFling) snaps back to cockpit even past 50%
        assertFalse(PhoneCockpitCard.shouldSnapToOfficialPage(0f, 0.62f, 920f, 600f));

        // From Page 1 (official card, startOffset = 1f):
        // Short right drag (> 72% offset) stays on official (true); >= 28% right drag (<= 0.72f) snaps to cockpit (false)
        assertTrue(PhoneCockpitCard.shouldSnapToOfficialPage(1f, 0.80f, 0f, 600f));
        assertFalse(PhoneCockpitCard.shouldSnapToOfficialPage(1f, 0.70f, 0f, 600f));
        assertFalse(PhoneCockpitCard.shouldSnapToOfficialPage(1f, 0.88f, 820f, 600f));

        // Smooth viewport height interpolation between cockpit card height and official widget height
        assertEquals(540, PhoneCockpitCard.interpolateCardViewportHeight(540, 420, 0f));
        assertEquals(480, PhoneCockpitCard.interpolateCardViewportHeight(540, 420, 0.5f));
        assertEquals(420, PhoneCockpitCard.interpolateCardViewportHeight(540, 420, 1f));
    }

    @Test
    public void chargingEtaAndPluggedStatesUseChargingToneAndSurviveMinimalMetaWhileFinishedDoesNot() {
        assertEquals(PhoneCockpitCard.StatusTone.CHARGING,
                PhoneCockpitCard.classifyStatusTone("预计01小时25分钟充满"));
        assertEquals(PhoneCockpitCard.StatusTone.CHARGING,
                PhoneCockpitCard.classifyStatusTone("剩余35分钟充满"));
        assertEquals(PhoneCockpitCard.StatusTone.CHARGING,
                PhoneCockpitCard.classifyStatusTone("充电剩余 1小时20分"));
        assertEquals(PhoneCockpitCard.StatusTone.CHARGING,
                PhoneCockpitCard.classifyStatusTone("直流快充"));
        assertEquals(PhoneCockpitCard.StatusTone.CHARGING,
                PhoneCockpitCard.classifyStatusTone("已插枪"));
        assertEquals(PhoneCockpitCard.StatusTone.NORMAL,
                PhoneCockpitCard.classifyStatusTone("已充满"));
        assertEquals(PhoneCockpitCard.StatusTone.ALERT,
                PhoneCockpitCard.classifyStatusTone("充电故障"));
        assertTrue(WearDialConfig.isAlertMotion("预计01小时25分钟充满"));
    }

    @Test
    public void topCalibrationBarCollapsesOnCockpitWhenSlotsReadyAndShowsOnOfficialCardPage() {
        // Page 0 (Native Cockpit) with recognized slots: completely hidden so users don't confuse it with Studio
        PhoneCockpitCard.TopCalibrationBarState cockpitReady =
                PhoneCockpitCard.resolveTopCalibrationBarState(
                        true, true, false, true, false, true, false, false);
        assertFalse(cockpitReady.visible());

        // Page 0 (Native Cockpit) with unverified Lynk slot needing manual mark: shows gentle mark prompt
        PhoneCockpitCard.TopCalibrationBarState cockpitLynkUnmarked =
                PhoneCockpitCard.resolveTopCalibrationBarState(
                        true, true, false, true, false, false, true, false);
        assertTrue(cockpitLynkUnmarked.visible());
        assertEquals("待标记原卡槽位", cockpitLynkUnmarked.tagText());
        assertEquals("标记按钮", cockpitLynkUnmarked.configButtonLabel());

        // Page 0 (Native Cockpit) with 0 mapped controls on configurable card: guides initial slot setup
        PhoneCockpitCard.TopCalibrationBarState cockpitNeedsSlots =
                PhoneCockpitCard.resolveTopCalibrationBarState(
                        true, true, false, true, false, true, false, true);
        assertTrue(cockpitNeedsSlots.visible());
        assertEquals("配置原卡槽位", cockpitNeedsSlots.configButtonLabel());

        // Page 1 (Official Widget Card): clearly exposes official widget calibration entry
        PhoneCockpitCard.TopCalibrationBarState officialPage =
                PhoneCockpitCard.resolveTopCalibrationBarState(
                        true, true, false, false, false, true, false, false);
        assertTrue(officialPage.visible());
        assertEquals("官方原厂卡片", officialPage.tagText());
        assertTrue(officialPage.showConfigButton());
        assertEquals("配置原卡槽位", officialPage.configButtonLabel());
    }

    @Test
    public void fourStateHonestRefreshCapsuleNeverFakesSuccessAndRespectsMissingRefreshButtonBrands() {
        // 1. Brands without refresh button (#395 bypass) or read-only disable manual spin
        assertFalse(PhoneCockpitCard.canManualRefreshOfficialCard(
                BrandConfig.GALAXY, false, true, false, false));
        assertTrue(PhoneCockpitCard.canManualRefreshOfficialCard(
                BrandConfig.GALAXY, true, false, false, false));
        assertTrue(PhoneCockpitCard.canManualRefreshOfficialCard(
                BrandConfig.LYNKCO, false, false, true, false));

        PhoneCockpitCard.RefreshCapsuleSpec autoPushIdle = PhoneCockpitCard.formatRefreshCapsuleSpec(
                PhoneCockpitCard.RefreshState.IDLE, "更新于 12-25 06:51", false);
        assertEquals("12-25 06:51", autoPushIdle.text());
        assertEquals(PhoneCockpitCard.RefreshGlyphMode.NONE, autoPushIdle.glyphMode());

        PhoneCockpitCard.RefreshCapsuleSpec manualIdle = PhoneCockpitCard.formatRefreshCapsuleSpec(
                PhoneCockpitCard.RefreshState.IDLE, "更新于 12-25 06:51", true);
        assertEquals("12-25 06:51", manualIdle.text());
        assertEquals(PhoneCockpitCard.RefreshGlyphMode.REFRESH_STATIC, manualIdle.glyphMode());

        PhoneCockpitCard.RefreshCapsuleSpec spinning = PhoneCockpitCard.formatRefreshCapsuleSpec(
                PhoneCockpitCard.RefreshState.REFRESHING, "更新于 12-25 06:51", true);
        assertEquals("刷新中…", spinning.text());
        assertEquals(PhoneCockpitCard.RefreshGlyphMode.SPINNING, spinning.glyphMode());
        assertTrue(spinning.accentHighlight());

        PhoneCockpitCard.RefreshCapsuleSpec updatedSpec = PhoneCockpitCard.formatRefreshCapsuleSpec(
                PhoneCockpitCard.RefreshState.UPDATED, "更新于 12-25 06:52", true);
        assertEquals("已更新", updatedSpec.text());
        assertEquals(PhoneCockpitCard.RefreshGlyphMode.CHECKMARK, updatedSpec.glyphMode());

        PhoneCockpitCard.RefreshCapsuleSpec unchangedSpec = PhoneCockpitCard.formatRefreshCapsuleSpec(
                PhoneCockpitCard.RefreshState.UNCHANGED, "更新于 12-25 06:51", true);
        assertEquals("暂未更新", unchangedSpec.text());
        assertTrue(unchangedSpec.warningHighlight());

        // 2. Honest evaluation: unchanged cached/timeout/rollback returns UNCHANGED, never UPDATED
        VehicleStatus beforeStatus = new VehicleStatus(
                1308, 48, 1260, 56, 92, "已驻车", 1_735_080_660_000L, "12-25 06:51");
        PhoneCockpitCard.RefreshBaseline baseline = PhoneCockpitCard.captureRefreshBaseline(
                "GALAXY#v1", beforeStatus, Map.of(), 10L);

        assertEquals(
                PhoneCockpitCard.RefreshState.UNCHANGED,
                PhoneCockpitCard.evaluateRefreshCompletion(
                        baseline, "GALAXY#v1", beforeStatus, Map.of(), 10L, "cached", false));
        assertEquals(
                PhoneCockpitCard.RefreshState.UNCHANGED,
                PhoneCockpitCard.evaluateRefreshCompletion(
                        baseline, "GALAXY#v1", beforeStatus, Map.of(), 12L, "blocked", true));

        // 3. Real timestamp advance -> UPDATED
        VehicleStatus newerTime = new VehicleStatus(
                1308, 48, 1260, 56, 92, "已驻车", 1_735_080_720_000L, "12-25 06:52");
        assertEquals(
                PhoneCockpitCard.RefreshState.UPDATED,
                PhoneCockpitCard.evaluateRefreshCompletion(
                        baseline, "GALAXY#v1", newerTime, Map.of(), 11L, "cached", false));

        // 4. Real telemetry field change even within same minute -> UPDATED
        VehicleStatus changedSoc = new VehicleStatus(
                1305, 45, 1260, 54, 92, "已驻车", 1_735_080_660_000L, "12-25 06:51");
        assertEquals(
                PhoneCockpitCard.RefreshState.UPDATED,
                PhoneCockpitCard.evaluateRefreshCompletion(
                        baseline, "GALAXY#v1", changedSoc, Map.of(), 11L, "cached", false));

        // 5. Hub #726 Rule 3: redrawn snapshot revision advance while remaining at old state -> PENDING_CONFIRM
        PhoneCockpitCard.RefreshCapsuleSpec pendingConfirmSpec = PhoneCockpitCard.formatRefreshCapsuleSpec(
                PhoneCockpitCard.RefreshState.PENDING_CONFIRM, "更新于 12-25 06:51", true);
        assertEquals("已刷新，状态待确认", pendingConfirmSpec.text());
        assertEquals(
                PhoneCockpitCard.RefreshState.PENDING_CONFIRM,
                PhoneCockpitCard.evaluateRefreshCompletion(
                        baseline, "GALAXY#v1", beforeStatus,
                        java.util.Collections.<CarAction, BrandAdapter.Control>emptyMap(), 11L, "refreshed", false));

        // 6. Vehicle switch mid-refresh resets cleanly to IDLE without false UPDATED
        assertEquals(
                PhoneCockpitCard.RefreshState.IDLE,
                PhoneCockpitCard.evaluateRefreshCompletion(
                        baseline, "GALAXY#v2", newerTime, Map.of(), 12L, "refreshed", false));
    }

    @Test
    public void armStripDistinguishesUnreadyZeroControlsFromArmableControls() throws Exception {
        java.nio.file.Path dir = List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(java.nio.file.Path::of)
                .filter(java.nio.file.Files::isDirectory)
                .findFirst()
                .orElseThrow();
        BrandPack changanPack = BrandPackStore.verified(
                java.nio.file.Files.readAllBytes(dir.resolve("changan-v4.brandpack")));
        BrandConfig changan = new BrandConfig(changanPack);

        // 1. 0/4 unready controls (e.g. Changan waiting for first valid reading, liveControls empty):
        // must NOT tell user to tap disabled「允许车控」; instead guides refresh / official-card check.
        PhoneCockpitCard.Model unreadyModel = PhoneCockpitCard.compileModel(
                changan,
                "",
                VehicleStatus.EMPTY,
                WearDialConfig.Snapshot.DEFAULT,
                Map.of(),
                false,
                false,
                true);
        assertEquals(4, unreadyModel.tiles().size());
        assertTrue(unreadyModel.tiles().stream().noneMatch(PhoneCockpitCard.TileModel::ready));

        PhoneCockpitCard.ArmStripState unreadyIdle = PhoneCockpitCard.resolveArmStripState(
                unreadyModel, Map.of(), true, PhoneCockpitCard.RefreshState.IDLE);
        assertTrue(unreadyIdle.visible());
        assertEquals(PhoneCockpitCard.UNREADY_REFRESH_PROMPT_TEXT, unreadyIdle.text());
        assertFalse(unreadyIdle.text().contains("允许车控"));
        assertEquals(PhoneCockpitCard.ArmStripAction.REFRESH_READING, unreadyIdle.action());

        // 2. While refresh is spinning on an unready card, tapping reveals the official widget card
        PhoneCockpitCard.ArmStripState unreadySpinning = PhoneCockpitCard.resolveArmStripState(
                unreadyModel, Map.of(), true, PhoneCockpitCard.RefreshState.REFRESHING);
        assertTrue(unreadySpinning.visible());
        assertEquals(PhoneCockpitCard.UNREADY_REFRESHING_PROMPT_TEXT, unreadySpinning.text());
        assertEquals(PhoneCockpitCard.ArmStripAction.REVEAL_OFFICIAL_CARD, unreadySpinning.action());

        // 3. Auto-push brand without manual refresh button guides directly to official card
        PhoneCockpitCard.ArmStripState unreadyAutoPush = PhoneCockpitCard.resolveArmStripState(
                unreadyModel, Map.of(), false, PhoneCockpitCard.RefreshState.IDLE);
        assertTrue(unreadyAutoPush.visible());
        assertEquals(PhoneCockpitCard.UNREADY_SWIPE_CHECK_PROMPT_TEXT, unreadyAutoPush.text());
        assertEquals(PhoneCockpitCard.ArmStripAction.REVEAL_OFFICIAL_CARD, unreadyAutoPush.action());

        // 4. Switch control blocked by unknown direction (ready == false in liveControls) stays unready
        // even if switchStateCheck is disabled for tile display, matching GarageApp.arm() & liveControl button
        Map<CarAction, BrandAdapter.Control> blockedControls = Map.of(
                CarAction.CLIMATE,
                new BrandAdapter.Control(
                        new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 5, 1L, "s1", "fp1",
                                "空调", "", null, null, 0L),
                        "请在手机核对空调开关状态", "unknown", "", null));
        PhoneCockpitCard.Model bypassedTileModel = PhoneCockpitCard.compileModel(
                BrandConfig.GALAXY,
                "银河",
                new VehicleStatus(500, 100, 400, 80, 70, "已驻车", 1_735_080_660_000L, "06:51"),
                WearDialConfig.Snapshot.DEFAULT,
                blockedControls,
                false,
                false,
                false);
        PhoneCockpitCard.ArmStripState blockedState = PhoneCockpitCard.resolveArmStripState(
                bypassedTileModel, blockedControls, true, PhoneCockpitCard.RefreshState.IDLE);
        assertEquals(PhoneCockpitCard.ArmStripAction.REFRESH_READING, blockedState.action());
        assertFalse(blockedState.text().contains("允许车控"));

        // 5. Lynk & Co unverified slots (0 ready controls, markable slots) guides manual slot marking
        Map<CarAction, BrandAdapter.Control> lynkUnmarked = Map.of(
                CarAction.LYNK_KJCK,
                new BrandAdapter.Control(null, "请手动标记领克按钮", "unknown", "待验证", null));
        PhoneCockpitCard.Model lynkModel = PhoneCockpitCard.compileModel(
                BrandConfig.LYNKCO,
                "领克 08",
                new VehicleStatus(800, 120, 680, 75, 80, "已驻车", 1_735_080_660_000L, "06:51"),
                WearDialConfig.Snapshot.DEFAULT,
                lynkUnmarked,
                false,
                false,
                true);
        PhoneCockpitCard.ArmStripState lynkState = PhoneCockpitCard.resolveArmStripState(
                lynkModel, lynkUnmarked, true, PhoneCockpitCard.RefreshState.IDLE);
        assertTrue(lynkState.visible());
        assertEquals(PhoneCockpitCard.UNREADY_LYNK_MARK_PROMPT_TEXT, lynkState.text());
        assertEquals(PhoneCockpitCard.ArmStripAction.REVEAL_OFFICIAL_CARD, lynkState.action());

        // 6. Once >= 1 control is ready in liveControls and unarmed -> prompts「允许车控」and triggers REQUEST_ARM
        Map<CarAction, BrandAdapter.Control> readyControls = Map.of(
                CarAction.LOCK,
                new BrandAdapter.Control(
                        new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, 11, 2L,
                                "widget_bt1_container", "fp_lock", "闭锁", "", ControlDirection.LOCK, null, 0L),
                        "", "off", "闭锁", ControlDirection.LOCK));
        VehicleStatus validReading = new VehicleStatus(
                845, 115, 730, null, null, "车门已上锁", 1_735_080_660_000L, "04:01");
        PhoneCockpitCard.Model armableModel = PhoneCockpitCard.compileModel(
                changan,
                "我的CS75",
                validReading,
                WearDialConfig.Snapshot.DEFAULT,
                readyControls,
                false,
                false,
                true);
        PhoneCockpitCard.ArmStripState armableState = PhoneCockpitCard.resolveArmStripState(
                armableModel, readyControls, true, PhoneCockpitCard.RefreshState.IDLE);
        assertTrue(armableState.visible());
        assertEquals(PhoneCockpitCard.ARM_READY_PROMPT_TEXT, armableState.text());
        assertEquals(PhoneCockpitCard.ArmStripAction.REQUEST_ARM, armableState.action());

        // 7. Armed or anti-crossover blocked -> hidden
        PhoneCockpitCard.Model armedModel = PhoneCockpitCard.compileModel(
                changan, "我的CS75", validReading, WearDialConfig.Snapshot.DEFAULT,
                readyControls, true, false, true);
        assertFalse(PhoneCockpitCard.resolveArmStripState(
                armedModel, readyControls, true, PhoneCockpitCard.RefreshState.IDLE).visible());

        VehicleIdentityAnchor anchorA = VehicleIdentityAnchor.capture("银河 L7", "hashA", false);
        VehicleIdentityAnchor.Evaluation fused = anchorA.evaluate(
                2, true, "银河 E5", "hashB", Set.of("hashB"), false, false, "吉利银河");
        PhoneCockpitCard.Model fusedModel = PhoneCockpitCard.compileModel(
                BrandConfig.GALAXY, "银河 L7", "银河 E5", validReading,
                WearDialConfig.Snapshot.DEFAULT, readyControls, false, false, true, List.of(), fused);
        assertFalse(PhoneCockpitCard.resolveArmStripState(
                fusedModel, readyControls, true, PhoneCockpitCard.RefreshState.IDLE).visible());
    }

    @Test
    public void syncArmStripVisualsGuardsNullDuringConstructorThemeBind() throws Exception {
        java.nio.file.Path cardPath = java.util.Arrays.asList(
                        "src/main/java/com/otrong/carcontrol/phone/PhoneCockpitCard.java",
                        "app/src/main/java/com/otrong/carcontrol/phone/PhoneCockpitCard.java",
                        "android/app/src/main/java/com/otrong/carcontrol/phone/PhoneCockpitCard.java")
                .stream()
                .map(java.nio.file.Paths::get)
                .filter(java.nio.file.Files::isRegularFile)
                .findFirst()
                .orElseThrow(() -> new AssertionError("PhoneCockpitCard.java not found"));
        String src = new String(java.nio.file.Files.readAllBytes(cardPath), java.nio.charset.StandardCharsets.UTF_8);
        int methodIdx = src.indexOf("private void syncArmStripVisuals()");
        assertTrue("syncArmStripVisuals must exist", methodIdx >= 0);
        int bodyEnd = src.indexOf("armHintStrip.setVisibility", methodIdx);
        assertTrue("syncArmStripVisuals must update armHintStrip", bodyEnd > methodIdx);
        String preamble = src.substring(methodIdx, bodyEnd);
        assertTrue("syncArmStripVisuals must guard armHintStrip == null before use",
                preamble.contains("if (armHintStrip == null) return;"));
    }

    @Test
    public void rangeOnlyEnergyBarsRenderVisualTrackWithoutPollutingAuthoritativePercentOrLeadingDashTime() {
        VehicleStatus deepalS07 = new VehicleStatus(
                null,
                Integer.valueOf(85),
                Integer.valueOf(620),
                Integer.valueOf(27),
                null,
                "已驻车",
                1_735_000_000_000L,
                "-21:12");
        PhoneCockpitCard.Model model = PhoneCockpitCard.compileModel(
                BrandConfig.GALAXY,
                "深蓝 S07",
                deepalS07,
                WearDialConfig.Snapshot.DEFAULT,
                Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                true,
                false,
                true);
        assertEquals(2, model.energyBars().size());
        PhoneCockpitCard.EnergyBarModel evBar = model.energyBars().get(0);
        assertTrue(evBar.hasPercent());
        assertEquals(27, evBar.percent());
        assertTrue(evBar.hasTrack());
        assertEquals(27, evBar.trackPercent());

        PhoneCockpitCard.EnergyBarModel fuelBar = model.energyBars().get(1);
        assertEquals("620 km", fuelBar.valueLabel());
        assertFalse(fuelBar.hasPercent());
        assertEquals(0, fuelBar.percent());
        assertTrue(fuelBar.hasTrack());
        assertEquals(WearDialConfig.estimateFuelGaugePercent(Integer.valueOf(620)), fuelBar.trackPercent());
        assertEquals("705 km · 电27%", XiaomiRearScreenModel.formatRearHeroLine(model, deepalS07));
        assertEquals("更新于 21:12", model.updatedText());
        assertEquals("21:12", PhoneCockpitCard.formatUpdatedText("-21:12", true));
        assertEquals("更新于 21:12", PhoneCockpitCard.formatUpdatedText("更新于：-21:12", false));
    }
}
