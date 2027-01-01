package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public final class BydBrandPackTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static JSONObject bydJson() throws Exception {
        return new JSONObject(new String(Files.readAllBytes(brandPacksDir().resolve("byd.json")), StandardCharsets.UTF_8));
    }

    @Test public void verifiesSignedBydV2PackMetadataSevenActionsAndBackwardCompatibleV1() throws Exception {
        BrandPack v1 = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("byd-v1.brandpack")));
        assertEquals("BYD", v1.id());
        assertEquals(1, v1.version());
        assertFalse(v1.controls().icons().containsKey("shutdown_car"));

        BrandPack v2 = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("byd-v2.brandpack")));
        assertEquals("BYD", v2.id());
        assertEquals(2, v2.version());

        byte[] signed = Files.readAllBytes(brandPacksDir().resolve("byd-v3.brandpack"));
        BrandPack pack = BrandPackStore.verified(signed);
        assertTrue(pack.hasVerifiedPayload());
        assertEquals("BYD", pack.id());
        assertEquals("比亚迪", pack.name());
        assertEquals(3, pack.version());
        assertEquals(199, pack.minPhoneVersionCode());
        assertEquals("9.18.1", pack.officialVersionName());
        assertEquals("com.byd.aeri.caranywhere", pack.packageName());
        assertEquals("com.byd.aeri.module_widget.WidgetProvider", pack.provider());
        assertEquals(581L, pack.officialVersion());
        assertEquals("635f87782e9eee0cae4e7c8806237ce7a0829c5a5a13e47f01f0af8263293b48", pack.certificate());
        assertEquals("layout_widget", pack.layout());
        assertEquals("tv_car_name", pack.vehicleName());
        assertEquals("tv_no_login", pack.login());
        assertEquals(List.of("tv_no_card", "widget_ll_modify_mode"), pack.noCars());
        assertEquals("tv_km", pack.total());
        assertEquals("tv_km_d", pack.totalUnit());
        assertEquals("tv_xh_d", pack.totalLabel());
        assertEquals("tv_elc_unit", pack.battery());
        assertEquals(List.of("pb_ev_per", "pb_ev_per_low"), pack.electricBars());
        assertEquals("tv_oil_unit", pack.fuel());
        assertEquals(List.of("pb_oil_per", "pb_oil_per_low"), pack.fuelBars());
        assertEquals("tv_charge_tip", pack.motion());
        assertEquals(List.of("tv_refresh_time"), pack.times());

        var controls = pack.controls();
        assertNotNull(controls);
        assertTrue(controls.isIconButtons());
        assertTrue(controls.minutePrecision());
        assertEquals("ly_lookup", controls.vehicleContainer());
        assertEquals("iv_edit_bg", controls.settings());
        assertEquals(List.of("iv_refresh", "btn_refresh", "tv_refresh_time"), controls.refreshViews());
        assertEquals(List.of("img_refresh", "img_refresh_white"), controls.loading());
        assertEquals(4, controls.slots().size());

        var icons = controls.icons();
        assertEquals(new WidgetIcons.Match(CarAction.UNLOCK, "", null), icons.get("open_door"));
        assertEquals(new WidgetIcons.Match(CarAction.UNLOCK, "", null), icons.get("open_door_white"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, "", ControlDirection.LOCK), icons.get("close_door"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, "", ControlDirection.LOCK), icons.get("close_door_white"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN), icons.get("open_air"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE), icons.get("sutdown_air"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.CLOSE), icons.get("shutdown_car"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.CLOSE), icons.get("shutdown_car_white"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN), icons.get("open_backdoor"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE), icons.get("close_backdoor"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE), icons.get("back_door"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE), icons.get("back_door_white"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.CLOSE), icons.get("close_window"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), icons.get("bb"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), icons.get("open_light"));
        assertFalse(icons.containsKey("remote_drive"));
        assertFalse(icons.containsKey("change_car"));

        assertEquals("一键熄火", GalaxyWidgets.formatSwitchActionTitle("熄火", ControlDirection.CLOSE));
        assertEquals("开启发动机", GalaxyWidgets.formatSwitchActionTitle("发动机", ControlDirection.OPEN));
        assertEquals("关闭发动机", GalaxyWidgets.formatSwitchActionTitle("发动机", ControlDirection.CLOSE));
    }

    @Test public void readsBevAndDmHybridTelemetryRejectsPlaceholderBarsAndBlocksOverlays() throws Exception {
        BrandPack pack = BrandPack.parse(bydJson());
        long now = LocalDateTime.of(2026, 12, 17, 10, 0, 0).atZone(ZONE).toInstant().toEpochMilli();

        // 1. DM-i / PHEV layout with full-width colon timestamp ("更新于：12-17 08:56") and charging countdown
        Map<String, String> texts = new HashMap<>();
        Set<String> visible = new HashSet<>(List.of("ly_lookup"));
        Map<String, Integer> bars = new HashMap<>();
        texts.put("tv_car_name", "秦L DM-i");
        texts.put("tv_km", "836");
        texts.put("tv_km_d", "km");
        texts.put("tv_xh_d", "续航");
        texts.put("tv_elc_unit", "90%");
        texts.put("tv_oil_unit", "80%");
        texts.put("tv_charge_tip", "充电剩余1小时20分钟");
        texts.put("tv_refresh_time", "更新于：12-17 08:56");
        bars.put("pb_ev_per", 90);
        bars.put("pb_oil_per", 80);

        VehicleStatus dmi = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> names.stream().filter(bars::containsKey).map(bars::get).findFirst().orElse(null),
                now, ZONE, true);
        assertEquals(Integer.valueOf(836), dmi.totalKm());
        assertNull(dmi.electricKm());
        assertNull(dmi.fuelKm());
        assertEquals(Integer.valueOf(90), dmi.electricPercent());
        assertEquals(Integer.valueOf(80), dmi.fuelPercent());
        assertEquals("充电剩余1小时20分钟", dmi.motion());
        assertTrue(VehiclePlugState.indicatesPlug(dmi.motion()));
        assertTrue(VehiclePlugState.indicatesPlug("11小时50分钟后充满"));
        assertEquals(LocalDateTime.of(2026, 12, 17, 8, 56, 0).atZone(ZONE).toInstant().toEpochMilli(), dmi.updatedAt());

        // 2. Pure EV (BEV) layout with clock-only timestamp ("更新于：09:30") and hidden oil section
        texts.put("tv_car_name", "海豹EV");
        texts.put("tv_km", "550");
        texts.put("tv_elc_unit", "82%");
        texts.remove("tv_oil_unit");
        bars.remove("pb_oil_per");
        texts.put("tv_charge_tip", "");
        texts.put("tv_refresh_time", "更新于：09:30");

        VehicleStatus bev = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> names.stream().filter(bars::containsKey).map(bars::get).findFirst().orElse(null),
                now, ZONE, true);
        assertEquals(Integer.valueOf(550), bev.totalKm());
        assertEquals(Integer.valueOf(82), bev.electricPercent());
        assertNull(bev.fuelPercent());
        assertEquals(LocalDateTime.of(2026, 12, 17, 9, 30, 0).atZone(ZONE).toInstant().toEpochMilli(), bev.updatedAt());

        // 2b. Transparent/dark BEV card ("豹豹巴士", "523", "95%", "更新于： 12-18 21:43" with space after full-width colon)
        long dec18Evening = LocalDateTime.of(2026, 12, 18, 21, 50, 0).atZone(ZONE).toInstant().toEpochMilli();
        texts.put("tv_car_name", "豹豹巴士");
        texts.put("tv_km", "523");
        texts.put("tv_elc_unit", "95%");
        texts.put("tv_refresh_time", "更新于： 12-18 21:43");
        VehicleStatus transparentBev = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> names.stream().filter(bars::containsKey).map(bars::get).findFirst().orElse(null),
                dec18Evening, ZONE, true);
        assertEquals(Integer.valueOf(523), transparentBev.totalKm());
        assertEquals(Integer.valueOf(95), transparentBev.electricPercent());
        assertNull(transparentBev.fuelPercent());
        assertEquals(LocalDateTime.of(2026, 12, 18, 21, 43, 0).atZone(ZONE).toInstant().toEpochMilli(),
                transparentBev.updatedAt());

        // 3. Uninitialized placeholder card ("---" / "--%" with default 0 progress bars) -> EMPTY
        texts.put("tv_km", "---");
        texts.put("tv_elc_unit", "--%");
        texts.put("tv_oil_unit", "--%");
        bars.put("pb_ev_per", 0);
        bars.put("pb_oil_per", 0);
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> names.stream().filter(bars::containsKey).map(bars::get).findFirst().orElse(null),
                now, ZONE, true));

        // 4. Unbound car ("tv_no_card") or repair mode ("widget_ll_modify_mode") or login ("tv_no_login") -> EMPTY
        texts.put("tv_km", "550");
        texts.put("tv_elc_unit", "82%");
        for (String overlay : List.of("tv_no_login", "tv_no_card", "widget_ll_modify_mode")) {
            visible.add(overlay);
            assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                    names -> 82, now, ZONE, true));
            visible.remove(overlay);
        }
    }

    @Test public void supportsBydShutdownDirectionalClimateTrunkCloseWindowAndVoiceRoutes() throws Exception {
        BrandConfig byd = new BrandConfig(BrandPack.parse(bydJson()));
        assertEquals(BrandConfig.BYD_NAMESPACE, byd.namespace);
        assertTrue(MiHomeVoice.supported(byd.namespace));
        assertEquals(14, MiHomeVoice.commands(byd.namespace).length);

        MiHomeVoice miHome = new MiHomeVoice();
        var unlock = miHome.parse(byd, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "1", 1000L, "BYD_EXTERNAL:UNLOCK", null, null));
        assertNotNull(unlock);
        assertEquals(CarAction.UNLOCK, unlock.action());
        assertNull(unlock.direction());

        var lock = miHome.parse(byd, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "2", 1000L, "BYD_EXTERNAL:LOCK", null, null));
        assertNotNull(lock);
        assertEquals(CarAction.LOCK, lock.action());
        assertEquals(ControlDirection.LOCK, lock.direction());

        var shutdown = miHome.parse(byd, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "3", 1000L, "BYD_EXTERNAL:ENGINE_CLOSE", null, null));
        assertNotNull(shutdown);
        assertEquals(CarAction.ENGINE, shutdown.action());
        assertEquals(ControlDirection.CLOSE, shutdown.direction());
        assertEquals("一键熄火", shutdown.label());
        assertEquals("", shutdown.directionBlock(ControlDirection.CLOSE));
        assertFalse(shutdown.directionBlock(ControlDirection.OPEN).isEmpty());

        var shutdownAlias = miHome.parse(byd, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "3b", 1000L, "BYD_EXTERNAL:ENGINE", null, null));
        assertNotNull(shutdownAlias);
        assertEquals(CarAction.ENGINE, shutdownAlias.action());
        assertNull(shutdownAlias.direction());
        assertEquals("熄火", shutdownAlias.label());

        // BYD official widget has no standalone engine-start button (vehicle start is linked to 开启空调)
        assertNull(miHome.parse(byd, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "3c", 1000L, "BYD_EXTERNAL:ENGINE_OPEN", null, null)));

        var climateOpen = miHome.parse(byd, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "4a", 1000L, "BYD_EXTERNAL:CLIMATE_OPEN", null, null));
        assertNotNull(climateOpen);
        assertEquals(CarAction.CLIMATE, climateOpen.action());
        assertEquals(ControlDirection.OPEN, climateOpen.direction());

        var climateClose = miHome.parse(byd, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "4b", 1000L, "BYD_EXTERNAL:CLIMATE_CLOSE", null, null));
        assertNotNull(climateClose);
        assertEquals(CarAction.CLIMATE, climateClose.action());
        assertEquals(ControlDirection.CLOSE, climateClose.direction());

        var trunkOpen = miHome.parse(byd, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "5a", 1000L, "BYD_EXTERNAL:TRUNK_OPEN", null, null));
        assertNotNull(trunkOpen);
        assertEquals(CarAction.TRUNK, trunkOpen.action());
        assertEquals(ControlDirection.OPEN, trunkOpen.direction());

        var trunkClose = miHome.parse(byd, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "5b", 1000L, "BYD_EXTERNAL:TRUNK_CLOSE", null, null));
        assertNotNull(trunkClose);
        assertEquals(CarAction.TRUNK, trunkClose.action());
        assertEquals(ControlDirection.CLOSE, trunkClose.direction());

        var closeWindow = miHome.parse(byd, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "6", 1000L, "BYD_EXTERNAL:WINDOW_CLOSE", null, null));
        assertNotNull(closeWindow);
        assertEquals(CarAction.WINDOW_OPEN, closeWindow.action());
        assertEquals(ControlDirection.CLOSE, closeWindow.direction());

        assertNull(miHome.parse(byd, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "7", 1000L, "BYD_EXTERNAL:WINDOW_OPEN", null, null)));

        // Command list & Quick Settings tile presentation for BYD shutdown & trunk
        int cardId = 9;
        var shutdownControl = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 1L, "item_widget3", "fp_stop", "一键熄火", "",
                ControlDirection.CLOSE, null, 1L), "");
        var trunkOpenDisplay = GalaxyWidgets.resolveDisplayDirection(
                byd, CarAction.TRUNK, byd.controls.icons().get("open_backdoor"), null);
        assertEquals(ControlDirection.OPEN, trunkOpenDisplay);
        var trunkControl = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 1L, "item_widget4", "fp_trunk", "开启尾门", "",
                null, null, 1L), "", "", "", trunkOpenDisplay);

        var snapshot = MiHomeCommandList.read(byd, cardId, true, Set.of("item_widget3", "item_widget4"),
                Map.of(CarAction.ENGINE, shutdownControl, CarAction.TRUNK, trunkControl));
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "BYD_EXTERNAL:ENGINE_CLOSE".equals(r.code()) && "一键熄火".equals(r.label()) && "已配置".equals(r.status())));
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "BYD_EXTERNAL:TRUNK_OPEN".equals(r.code()) && "已配置".equals(r.status())));
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "BYD_EXTERNAL:TRUNK_CLOSE".equals(r.code()) && "未配置 · 需在小组件添加此按钮".equals(r.status())));
        assertTrue(climateClose.directionBlock(ControlDirection.OPEN).contains("未添加「关闭空调」按钮（或「一键熄火」）"));
        assertTrue(climateClose.directionBlock(ControlDirection.OPEN).contains("不会自动翻转"));

        var shutdownTile = QuickSettingsTilePolicy.evaluate(CarAction.ENGINE, true, shutdownControl);
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, shutdownTile.state());
        assertEquals("点击一键熄火", shutdownTile.subtitle());

        var oppo = new OppoVoiceAdapter().parse(byd,
                new VoiceAdapter.Notice(OppoVoiceAdapter.PACKAGE, "8", 1000L, "BYD_EXTERNAL:OPEN_CONFIRMATION", null, null));
        assertNotNull(oppo);
        assertEquals(ActionRouter.VoiceRoute.CONFIRMATION_PAGE, ActionRouter.classifyVoice(oppo, byd));
    }

    @Test public void supportsCoexistingOpenAndCloseSlotsAndStaticOneWayCockpitAndVoicePresentation() throws Exception {
        BrandConfig byd = new BrandConfig(BrandPack.parse(bydJson()));
        int cardId = 12;

        // 1. User's 4-slot setup with only 开启空调 + 开后备箱: CLIMATE_CLOSE & ENGINE_CLOSE show explicit static-button missing status
        var unlockCtrl = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 1L, "item_widget1", "fp_u", "解锁", "", null, null, 1L), "");
        var lockCtrl = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 1L, "item_widget2", "fp_l", "闭锁", "", ControlDirection.LOCK, null, 1L),
                "", "", "", ControlDirection.LOCK);
        var climateOpenCtrl = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 1L, "item_widget3", "fp_ao", "开启空调", "", ControlDirection.OPEN, null, 1L),
                "", "", GalaxyWidgets.resolveDirectionalSlotLabel(byd, CarAction.CLIMATE, ControlDirection.OPEN, false),
                ControlDirection.OPEN);
        var trunkOpenCtrl = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 1L, "item_widget4", "fp_to", "开启尾门", "", null, null, 1L),
                "", "", GalaxyWidgets.resolveDirectionalSlotLabel(byd, CarAction.TRUNK, ControlDirection.OPEN, false),
                ControlDirection.OPEN);

        var singleDirMap = new java.util.LinkedHashMap<CarAction, BrandAdapter.Control>();
        singleDirMap.put(CarAction.UNLOCK, unlockCtrl);
        singleDirMap.put(CarAction.LOCK, lockCtrl);
        singleDirMap.put(CarAction.CLIMATE, climateOpenCtrl);
        singleDirMap.put(CarAction.TRUNK, trunkOpenCtrl);

        var singleDirSnap = MiHomeCommandList.read(byd, cardId, true,
                Set.of("item_widget1", "item_widget2", "item_widget3", "item_widget4"), singleDirMap);
        assertEquals(List.of("解锁", "车锁", "开空调", "开后备箱"), singleDirSnap.functions());
        assertEquals("已配置 · 仅触发「开空调」", statusOf(singleDirSnap, "BYD_EXTERNAL:CLIMATE"));
        assertEquals("已配置", statusOf(singleDirSnap, "BYD_EXTERNAL:CLIMATE_OPEN"));
        assertEquals("未配置 · 需在小组件添加此按钮", statusOf(singleDirSnap, "BYD_EXTERNAL:CLIMATE_CLOSE"));
        assertEquals("已配置 · 仅触发「开后备箱」", statusOf(singleDirSnap, "BYD_EXTERNAL:TRUNK"));
        assertEquals("已配置", statusOf(singleDirSnap, "BYD_EXTERNAL:TRUNK_OPEN"));
        assertEquals("未配置 · 需在小组件添加此按钮", statusOf(singleDirSnap, "BYD_EXTERNAL:TRUNK_CLOSE"));
        assertEquals("未配置", statusOf(singleDirSnap, "BYD_EXTERNAL:ENGINE"));
        assertEquals("未配置", statusOf(singleDirSnap, "BYD_EXTERNAL:ENGINE_CLOSE"));

        // 2. Dual-direction 4-slot setup: [开启空调, 关闭空调, 开后备箱, 关后备箱] all 4 slots resolve without collision!
        var dualLive = new java.util.LinkedHashMap<CarAction, BrandAdapter.Control>();
        assertEquals(CarAction.CLIMATE, GalaxyWidgets.resolveSlotAction(byd, CarAction.CLIMATE, ControlDirection.OPEN, dualLive));
        dualLive.put(CarAction.CLIMATE, new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 2L, "item_widget1", "fp_ao", "开启空调", "", ControlDirection.OPEN, null, 2L),
                "", "", "开空调", ControlDirection.OPEN));

        CarAction secondClimate = GalaxyWidgets.resolveSlotAction(byd, CarAction.CLIMATE, ControlDirection.CLOSE, dualLive);
        assertEquals(CarAction.CLIMATE_TOGGLE, secondClimate);
        assertEquals(CarAction.CLIMATE, byd.canonicalControlAction(secondClimate));
        var climateCloseCtrl = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 2L, "item_widget2", "fp_ac", "关闭空调", "", null, null, 2L),
                "", "", GalaxyWidgets.resolveDirectionalSlotLabel(byd, CarAction.CLIMATE, ControlDirection.CLOSE, true),
                ControlDirection.CLOSE);
        assertEquals("关空调", climateCloseCtrl.slotLabel());
        dualLive.put(secondClimate, climateCloseCtrl);

        assertEquals(CarAction.TRUNK, GalaxyWidgets.resolveSlotAction(byd, CarAction.TRUNK, ControlDirection.OPEN, dualLive));
        dualLive.put(CarAction.TRUNK, new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 2L, "item_widget3", "fp_to", "开启尾门", "", null, null, 2L),
                "", "", "开后备箱", ControlDirection.OPEN));

        CarAction secondTrunk = GalaxyWidgets.resolveSlotAction(byd, CarAction.TRUNK, ControlDirection.CLOSE, dualLive);
        assertEquals(CarAction.LI_FRUNK, secondTrunk);
        assertEquals(CarAction.TRUNK, byd.canonicalControlAction(secondTrunk));
        var trunkCloseCtrl = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 2L, "item_widget4", "fp_tc", "关闭尾门", "", ControlDirection.CLOSE, null, 2L),
                "", "", GalaxyWidgets.resolveDirectionalSlotLabel(byd, CarAction.TRUNK, ControlDirection.CLOSE, true),
                ControlDirection.CLOSE);
        assertEquals("关后备箱", trunkCloseCtrl.slotLabel());
        assertEquals(CarAction.TRUNK.id, ControlDispatches.function(secondTrunk, trunkCloseCtrl));
        dualLive.put(secondTrunk, trunkCloseCtrl);

        // Voice router hits each exact slot for OPEN vs CLOSE
        assertEquals("item_widget1", ActionRouter.resolveVoiceControl(dualLive, CarAction.CLIMATE, ControlDirection.OPEN).control().target().slot());
        assertEquals("item_widget2", ActionRouter.resolveVoiceControl(dualLive, CarAction.CLIMATE, ControlDirection.CLOSE).control().target().slot());
        assertEquals(CarAction.CLIMATE_TOGGLE, ActionRouter.resolveVoiceControl(dualLive, CarAction.CLIMATE, ControlDirection.CLOSE).action());
        assertEquals("item_widget3", ActionRouter.resolveVoiceControl(dualLive, CarAction.TRUNK, ControlDirection.OPEN).control().target().slot());
        assertEquals("item_widget4", ActionRouter.resolveVoiceControl(dualLive, CarAction.TRUNK, ControlDirection.CLOSE).control().target().slot());
        assertEquals(CarAction.LI_FRUNK, ActionRouter.resolveVoiceControl(dualLive, CarAction.TRUNK, ControlDirection.CLOSE).action());

        var dualSnap = MiHomeCommandList.read(byd, cardId, true,
                Set.of("item_widget1", "item_widget2", "item_widget3", "item_widget4"), dualLive);
        assertEquals(MiHomeCommandList.CardState.READABLE, dualSnap.state());
        assertEquals(List.of("开空调", "关空调", "开后备箱", "关后备箱"), dualSnap.functions());
        assertEquals("已配置", statusOf(dualSnap, "BYD_EXTERNAL:CLIMATE_OPEN"));
        assertEquals("已配置", statusOf(dualSnap, "BYD_EXTERNAL:CLIMATE_CLOSE"));
        assertEquals("已配置", statusOf(dualSnap, "BYD_EXTERNAL:TRUNK_OPEN"));
        assertEquals("已配置", statusOf(dualSnap, "BYD_EXTERNAL:TRUNK_CLOSE"));

        // 3. Phone native cockpit card renders BYD static buttons cleanly without false "当前未锁" or "已开启" telemetry badges
        var cockpit = PhoneCockpitCard.compileModel(
                byd, "海豹EV", new VehicleStatus(550, null, null, 82, null, "", 1_735_000_000_000L, "11:58"),
                WearDialConfig.Snapshot.DEFAULT, singleDirMap, true, false, true);
        assertEquals(4, cockpit.tiles().size());
        assertFalse(cockpit.tiles().get(1).active());
        assertEquals("", cockpit.tiles().get(1).subtitle());

        var dualCockpit = PhoneCockpitCard.compileModel(
                byd, "海豹EV", new VehicleStatus(550, null, null, 82, null, "", 1_735_000_000_000L, "11:58"),
                WearDialConfig.Snapshot.DEFAULT, dualLive, true, false, true);
        assertEquals(4, dualCockpit.tiles().size());
        assertEquals("开空调", dualCockpit.tiles().get(0).label());
        assertEquals("关空调", dualCockpit.tiles().get(1).label());
        assertFalse(dualCockpit.tiles().get(1).active());
        assertEquals("开后备箱", dualCockpit.tiles().get(2).label());
        assertEquals("关后备箱", dualCockpit.tiles().get(3).label());
        assertEquals(CarAction.TRUNK, dualCockpit.tiles().get(3).iconAction());

        // 4. Coexisting 鸣笛 (bb) + 闪灯 (open_light) slots both resolve with distinct labels & official vehicle title "钛7" + deduplicated "更新于"
        assertEquals("鸣笛", byd.controls.icons().get("bb_white").variantLabel());
        assertEquals("闪灯", byd.controls.icons().get("open_light_white").variantLabel());

        var hornFlashLive = new java.util.LinkedHashMap<CarAction, BrandAdapter.Control>();
        hornFlashLive.put(CarAction.LOCK, lockCtrl);
        hornFlashLive.put(CarAction.ENGINE, new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 3L, "item_widget2", "fp_stop", "一键熄火", "", ControlDirection.CLOSE, null, 3L),
                "", "", "一键熄火", ControlDirection.CLOSE));
        CarAction firstFind = GalaxyWidgets.resolveSlotAction(byd, CarAction.FIND, null, "鸣笛", hornFlashLive);
        assertEquals(CarAction.FIND, firstFind);
        hornFlashLive.put(firstFind, new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 3L, "item_widget3", "fp_bb", "鸣笛", "", null, null, 3L),
                "", "", "鸣笛", null, true));
        CarAction secondFind = GalaxyWidgets.resolveSlotAction(byd, CarAction.FIND, null, "闪灯", hornFlashLive);
        assertEquals(CarAction.LI_LEFT, secondFind);
        assertEquals(CarAction.FIND, byd.canonicalControlAction(secondFind));
        var flashCtrl = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 3L, "item_widget4", "fp_light", "闪灯", "", null, null, 3L),
                "", "", "闪灯", null, true);
        assertEquals(CarAction.FIND.id, ControlDispatches.function(secondFind, flashCtrl));
        hornFlashLive.put(secondFind, flashCtrl);

        var tai7Cockpit = PhoneCockpitCard.compileModel(
                byd, GarageApp.DEFAULT_VEHICLE_NAME, "钛7",
                new VehicleStatus(312, null, null, 100, 8, "", 1_735_000_000_000L, "更新于：12-23 13:20"),
                WearDialConfig.Snapshot.DEFAULT, hornFlashLive, true, false, true);
        assertEquals("钛7", tai7Cockpit.title());
        assertEquals("更新于 12-23 13:20", tai7Cockpit.updatedText());
        assertEquals(4, tai7Cockpit.tiles().size());
        assertEquals("鸣笛", tai7Cockpit.tiles().get(2).label());
        assertEquals("闪灯", tai7Cockpit.tiles().get(3).label());
        assertEquals(CarAction.FIND, tai7Cockpit.tiles().get(3).iconAction());
    }

    private static String statusOf(MiHomeCommandList.Snapshot snapshot, String code) {
        return snapshot.rows().stream().filter(r -> code.equals(r.code())).findFirst().orElseThrow().status();
    }
}
