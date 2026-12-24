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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class SvwBrandPackTest {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static JSONObject loadSvwJson() throws Exception {
        byte[] raw = Files.readAllBytes(brandPacksDir().resolve("svw.json"));
        return new JSONObject(new String(raw, StandardCharsets.UTF_8));
    }

    @Test
    public void verifiesSignedSvwV1PackMetadataSlotsIconsAndGenericBluetoothKey() throws Exception {
        byte[] signed = Files.readAllBytes(brandPacksDir().resolve("svw-v1.brandpack"));
        BrandPack pack = BrandPackStore.verified(signed);

        assertTrue(pack.hasVerifiedPayload());
        assertEquals("SVW", pack.id());
        assertEquals("上汽大众", pack.name());
        assertEquals(1, pack.version());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("5.3.0", pack.officialVersionName());
        assertEquals("com.svw.sc.mos", pack.packageName());
        assertEquals("com.svw.sc.mos.main.appwidget.AppWidgetProvider2x4", pack.provider());
        assertEquals(325L, pack.officialVersion());
        assertEquals("21dcf0c4c803242c512d8dea201c96a1d74e46751fbc888efa651838cb8825c0", pack.certificate());
        assertEquals("mos_layout_widget2x4", pack.layout());
        assertTrue(pack.matchesLayout("mos_layout_widget2x4"));
        assertTrue(pack.matchesLayout("mos_layout_widget2x4_new"));
        assertFalse(pack.matchesLayout("mos_layout_widget2x2"));

        assertTrue(pack.evaluateOfficialState(true, true, 325L, "5.3.0").trusted());
        assertTrue(pack.evaluateOfficialState(true, true, 324L, "5.2.9").trusted());
        assertFalse(pack.evaluateOfficialState(true, false, 325L, "5.3.0").trusted());

        assertEquals("", pack.vehicleName());
        assertEquals(List.of("img_widget_f_car_img", "img_widget_car_img", "img_non_mos"), pack.vehicleImages());
        assertEquals("tv_widget_not_login", pack.login());
        assertEquals("tv_mos_f_fv_km", pack.total());
        assertEquals("tv_mos_f_fv_km_unit", pack.totalUnit());
        assertEquals(List.of("tv_mos_ev_km", "tv_phev_ev_mos_km", "tv_widget_mos_f_ev"), pack.electrics());
        assertEquals(List.of("tv_widget__mos_ev_", "tv_non_mos_km"), pack.batteries());
        assertEquals(List.of("tv_mos_fv_km", "tv_phev_mos_km", "tv_widget_mos_f_fv"), pack.fuels());
        assertEquals("tv_widget_mos_f_charging", pack.motion());
        assertEquals(List.of("tv_widget_time"), pack.times());

        BrandConfig config = new BrandConfig(pack);
        assertEquals(BrandConfig.SVW_NAMESPACE, config.namespace);
        assertFalse(config.controls.foregroundLaunch());
        assertEquals("widget_layout", config.controls.vehicleContainer());
        assertEquals(List.of("widget_refresh", "tv_widget_time"), config.refreshViews);
        assertEquals(List.of("tv_widget_data_loading_progress", "tv_widget_information_verification_in"), config.loading);
        assertEquals("mos_widget_", config.iconPrefix);
        assertEquals(List.of(
                "fl_lock", "fl_air", "fl_star", "fl_horn",
                "img_widget_f_car_lock", "img_widget_f_car_air", "img_widget_f_car_flash",
                "layout_widget_bottom_Left", "layout_widget_bottom_right", "layout_widget_bottom_right_close_air"
        ), config.slots);
        assertFalse(config.slots.contains("img_widget_f_car_rpa"));

        var icons = config.controls.icons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("mos_widget_car_lock_close"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("img_widget_f_lock"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                icons.get("mos_widget_car_lock_open"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                icons.get("img_widget_f_unlock"));

        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
                icons.get("mos_widget_car_air_close"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
                icons.get("img_widget_f_dir_close"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
                icons.get("mos_widget_phev_car_close_dir"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE),
                icons.get("mos_widget_car_air_open"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE),
                icons.get("img_widget_f_dir_open"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE),
                icons.get("mos_widget_phev_car_open_air"));

        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN),
                icons.get("mos_widget_car_star_close"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.CLOSE),
                icons.get("mos_widget_car_star"));

        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null),
                icons.get("mos_widget_car_horn_close"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null),
                icons.get("img_widget_f_flash"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null),
                icons.get("mos_widget_phev_car_light"));

        // Foreground navigation / RPA entries must remain excluded
        assertFalse(icons.containsKey("img_widget_f_rpa"));
        assertFalse(icons.containsKey("mos_widget_car_map_close"));
        assertFalse(icons.containsKey("mos_widget_phev_car"));
        assertFalse(icons.containsKey("mos_widget_charging_icon"));
        assertFalse(icons.containsKey("mos_widget_smart_fuel"));

        // Pill text label matching: directional labels match directly; neutral or jump labels stay excluded
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
                config.controls.matchTextLabel("开启空调"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE),
                config.controls.matchTextLabel("关闭空调"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null),
                config.controls.matchTextLabel("闪灯鸣笛"));
        assertNull(config.controls.matchTextLabel("远程空调"));
        assertNull(config.controls.matchTextLabel("空调控制"));
        assertNull(config.controls.matchTextLabel("车辆位置"));
        assertNull(config.controls.matchTextLabel("充电地图"));
        assertNull(config.controls.matchTextLabel("智慧加油"));

        // Stateful single lock slot without foregroundLaunch qualifies for Generic Bluetooth Proximity Key
        assertEquals(GenericKeyEligibility.LockMode.STATEFUL_SINGLE, GenericKeyEligibility.lockMode(config));
        assertTrue(GenericKeyEligibility.supportsBrand(config));
    }

    @Test
    public void readsAllFiveSvwPowertrainPanelsAndBlocksUnloggedOrPlaceholderFrames() throws Exception {
        BrandPack pack = BrandPack.parse(loadSvwJson());
        long now = LocalDateTime.of(2026, 10, 16, 14, 5, 0).atZone(SHANGHAI).toInstant().toEpochMilli();

        // 1. Unlogged / real-name / unbound prompt on tv_widget_not_login blocks reading
        Map<String, String> guestTexts = Map.of(
                "tv_widget_not_login", "登录解锁更多精彩",
                "tv_mos_ev_km", "420",
                "tv_widget_time", "更新于10/16 14:00"
        );
        Set<String> guestVisible = Set.of("widget_layout", "tv_widget_not_login", "layout_car", "layout_mos_ev");
        assertEquals(VehicleStatus.EMPTY,
                pack.read(k -> guestTexts.getOrDefault(k, ""), guestVisible::contains, bars -> null, now, SHANGHAI, true));

        // Placeholder timestamp "- -/- - - -:- -" blocks reading
        Map<String, String> omitTimeTexts = Map.of(
                "tv_mos_fv_km", "380",
                "tv_widget_time", "- -/- - - -:- -"
        );
        Set<String> fvVisible = Set.of("widget_layout", "layout_car", "layout_mos_fv", "pb_widget_mos_fv_black");
        assertEquals(VehicleStatus.EMPTY,
                pack.read(k -> omitTimeTexts.getOrDefault(k, ""), fvVisible::contains, bars -> 72, now, SHANGHAI, true));

        // 2. New F-layout PHEV/Pro panel (layout_car_f / layout_mos_f, slash timestamp "更新于10/16 14:00")
        Map<String, String> fTexts = new HashMap<>();
        fTexts.put("tv_mos_f_fv_km", "1384");
        fTexts.put("tv_mos_f_fv_km_unit", "km");
        fTexts.put("tv_widget_mos_f_ev", "1000km");
        fTexts.put("tv_widget_mos_f_fv", "384km");
        fTexts.put("tv_widget_mos_f_charging", "充电中");
        fTexts.put("tv_widget_time", "更新于10/16 14:00");
        Set<String> fVisible = new HashSet<>(List.of(
                "widget_layout", "layout_car_f", "layout_mos_f",
                "pb_widget_mos_f_ev_green", "pb_widget_mos_f_fv_blue", "tv_widget_mos_f_charging"
        ));
        VehicleStatus fStatus = pack.read(
                k -> fTexts.getOrDefault(k, ""),
                fVisible::contains,
                bars -> bars.contains("pb_widget_mos_f_ev_green") ? 80 : 45,
                now, SHANGHAI, true);
        assertEquals(Integer.valueOf(1384), fStatus.totalKm());
        assertEquals(Integer.valueOf(1000), fStatus.electricKm());
        assertEquals(Integer.valueOf(384), fStatus.fuelKm());
        assertEquals(Integer.valueOf(80), fStatus.electricPercent());
        assertEquals(Integer.valueOf(45), fStatus.fuelPercent());
        assertEquals("充电中", fStatus.motion());

        // 3. MOS Pure EV panel (ID.3 / ID.4 X / ID.6 X: layout_mos_ev)
        Map<String, String> evTexts = Map.of(
                "tv_mos_ev_km", "425",
                "tv_widget__mos_ev_", "78%",
                "tv_widget_time", "更新于 10/16 13:50"
        );
        Set<String> evVisible = Set.of("widget_layout", "layout_car", "layout_mos_ev", "pb_widget_mos_ev_green");
        VehicleStatus evStatus = pack.read(
                k -> evTexts.getOrDefault(k, ""), evVisible::contains, bars -> 78, now, SHANGHAI, true);
        assertEquals(Integer.valueOf(425), evStatus.electricKm());
        assertEquals(Integer.valueOf(78), evStatus.electricPercent());
        assertNull(evStatus.fuelKm());

        // 4. MOS Fuel panel (Passat / Tiguan L / Lavida: layout_mos_fv)
        Map<String, String> fuelTexts = Map.of(
                "tv_mos_fv_km", "580",
                "tv_widget_time", "更新于 10/16 13:40"
        );
        VehicleStatus fuelStatus = pack.read(
                k -> fuelTexts.getOrDefault(k, ""), fvVisible::contains,
                bars -> bars.contains("pb_widget_mos_fv_black") ? 72 : null,
                now, SHANGHAI, true);
        assertEquals(Integer.valueOf(580), fuelStatus.fuelKm());
        assertEquals(Integer.valueOf(72), fuelStatus.fuelPercent());
        assertNull(fuelStatus.electricKm());

        // 5. MOS PHEV panel (layout_phev_mos)
        Map<String, String> phevTexts = Map.of(
                "tv_phev_mos_km", "620",
                "tv_phev_ev_mos_km", "52",
                "tv_widget_time", "更新于 10/16 13:30"
        );
        Set<String> phevVisible = Set.of("widget_layout", "layout_car", "layout_phev_mos",
                "pb_widget_mos_phev_fuel_black", "pb_widget_mos_phev_green");
        VehicleStatus phevStatus = pack.read(
                k -> phevTexts.getOrDefault(k, ""), phevVisible::contains,
                bars -> bars.contains("pb_widget_mos_phev_green") ? 90 : 65,
                now, SHANGHAI, true);
        assertEquals(Integer.valueOf(52), phevStatus.electricKm());
        assertEquals(Integer.valueOf(620), phevStatus.fuelKm());
        assertEquals(Integer.valueOf(90), phevStatus.electricPercent());
        assertEquals(Integer.valueOf(65), phevStatus.fuelPercent());

        // 6. Legacy non-MOS panel (layout_non_mos: bare digits "85" paired with sibling "%")
        Map<String, String> nonMosTexts = Map.of(
                "tv_non_mos_km", "85",
                "tv_widget_time", "更新于 10/16 13:20"
        );
        Set<String> nonMosVisible = Set.of("widget_layout", "layout_car", "layout_non_mos");
        VehicleStatus nonMosStatus = pack.read(
                k -> nonMosTexts.getOrDefault(k, ""), nonMosVisible::contains, bars -> null, now, SHANGHAI, true);
        assertEquals(Integer.valueOf(85), nonMosStatus.electricPercent());
    }

    @Test
    public void acceptsSvwIngeekControlOnlyPanelWithoutTelemetryWhileRejectingUnboundOrMosEmptyFrames() throws Exception {
        BrandPack pack = BrandPack.parse(loadSvwJson());
        long now = LocalDateTime.of(2026, 12, 24, 17, 36, 10).atZone(SHANGHAI).toInstant().toEpochMilli();

        // FB-261224-TKTF real snapshot: mos_layout_widget2x4_new with ll_img_non_mos + layout_widget_bottom_ingeek,
        // both layout_car and layout_car_f GONE, and tv_widget_time empty.
        Map<String, String> ingeekTexts = Map.of(
                "tv_widget_name", "朗逸新锐 123456",
                "tv_widget_not_sign_in", "未签到",
                "tv_widget_time", ""
        );
        Set<String> ingeekVisible = Set.of(
                "widget_layout", "widget_refresh", "tv_widget_name", "tv_widget_not_sign_in", "tv_widget_time",
                "ll_img_non_mos", "img_non_mos",
                "layout_widget_bottom_ingeek", "fl_lock", "iv_lock", "fl_air", "iv_air", "fl_star", "iv_star", "fl_horn", "iv_horn"
        );
        VehicleStatus ingeekStatus = pack.read(
                k -> ingeekTexts.getOrDefault(k, ""), ingeekVisible::contains, bars -> null, now, SHANGHAI, true);
        assertEquals(now, ingeekStatus.updatedAt());
        assertEquals("同步于 17:36", ingeekStatus.updatedLabel());
        assertEquals("数字钥匙车控", ingeekStatus.motion());
        assertNull(ingeekStatus.totalKm());
        assertNull(ingeekStatus.electricKm());
        assertNull(ingeekStatus.fuelKm());
        assertNull(ingeekStatus.electricPercent());
        assertNull(ingeekStatus.fuelPercent());
        assertEquals("", pack.diagnoseEmpty(
                k -> ingeekTexts.getOrDefault(k, ""), ingeekVisible::contains, bars -> null, now, SHANGHAI, true));

        // Unlogged overlay must still block Ingeek panel
        Set<String> unloggedIngeek = new HashSet<>(ingeekVisible);
        unloggedIngeek.add("tv_widget_not_login");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> ingeekTexts.getOrDefault(k, ""), unloggedIngeek::contains, bars -> null, now, SHANGHAI, true));

        // Loading progress overlay must still block Ingeek panel
        Set<String> loadingIngeek = new HashSet<>(ingeekVisible);
        loadingIngeek.add("tv_widget_data_loading_progress");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> ingeekTexts.getOrDefault(k, ""), loadingIngeek::contains, bars -> null, now, SHANGHAI, true));

        // Blank tv_widget_name skeleton must still block
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> "", ingeekVisible::contains, bars -> null, now, SHANGHAI, true));

        // MOS panel (layout_car visible) with empty tv_widget_time must still return EMPTY ("time_empty")
        Set<String> mosWithEmptyTime = new HashSet<>(ingeekVisible);
        mosWithEmptyTime.add("layout_car");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> ingeekTexts.getOrDefault(k, ""), mosWithEmptyTime::contains, bars -> null, now, SHANGHAI, true));
        assertEquals("time_empty", pack.diagnoseEmpty(
                k -> ingeekTexts.getOrDefault(k, ""), mosWithEmptyTime::contains, bars -> null, now, SHANGHAI, true));
    }

    @Test
    public void opaqueCardButtonGlyphsDisambiguateAcrossMultipleCardIconsAndRejectUnmappedRpa() {
        var unlockMatch = new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK);
        var lockMatch = new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK);
        var airOpenMatch = new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN);
        var airCloseMatch = new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE);
        var findMatch = new WidgetIcons.Match(CarAction.FIND, "", null);

        for (int size : new int[]{48, 144}) {
            int cardWhite = 0xfff8f9fb;
            int cardActive = 0xffe4eaf2;
            int inkDark = 0xff16181d;
            int inkBlue = 0xff1d6fe2;

            int[] closedLockCard = renderOpaqueCardGlyph(size, cardWhite, inkDark, 0);
            int[] openLockCard = renderOpaqueCardGlyph(size, cardActive, inkBlue, 1);
            int[] fanOffCard = renderOpaqueCardGlyph(size, cardWhite, inkDark, 2);
            int[] fanOnCard = renderOpaqueCardGlyph(size, cardActive, inkBlue, 3);
            int[] flashCard = renderOpaqueCardGlyph(size, cardWhite, inkDark, 4);
            int[] rpaCard = renderOpaqueCardGlyph(size, cardWhite, inkDark, 5);

            List<Map.Entry<WidgetIcons.Match, int[]>> catalog = List.of(
                    Map.entry(unlockMatch, closedLockCard),
                    Map.entry(lockMatch, openLockCard),
                    Map.entry(airOpenMatch, fanOffCard),
                    Map.entry(airCloseMatch, fanOnCard),
                    Map.entry(findMatch, flashCard)
            );

            assertEquals(unlockMatch, WidgetIcons.nearMatchForPixels(closedLockCard, catalog));
            assertEquals(lockMatch, WidgetIcons.nearMatchForPixels(openLockCard, catalog));
            assertEquals(airOpenMatch, WidgetIcons.nearMatchForPixels(fanOffCard, catalog));
            assertEquals(airCloseMatch, WidgetIcons.nearMatchForPixels(fanOnCard, catalog));
            assertEquals(findMatch, WidgetIcons.nearMatchForPixels(flashCard, catalog));
            assertNull("Unmapped RPA opaque card icon must never match a mapped control",
                    WidgetIcons.nearMatchForPixels(rpaCard, catalog));
        }
    }

    @Test
    public void supportsSvwDirectionalVoiceQuickTilesAndOppoConfirmationRoute() throws Exception {
        BrandConfig svw = new BrandConfig(BrandPack.parse(loadSvwJson()));
        assertEquals(BrandConfig.SVW_NAMESPACE, svw.namespace);
        assertTrue(MiHomeVoice.supported(svw.namespace));
        assertFalse(MiHomeVoice.usesDedicatedUnlockButton(svw));
        assertEquals(11, MiHomeVoice.commands(svw.namespace).length);

        MiHomeVoice miHome = new MiHomeVoice();
        var unlock = miHome.parse(svw, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "1", 1000L, "SVW_EXTERNAL:UNLOCK", null, null));
        assertNotNull(unlock);
        assertEquals(CarAction.LOCK, unlock.action());
        assertEquals(ControlDirection.UNLOCK, unlock.direction());

        var lock = miHome.parse(svw, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "2", 1000L, "SVW_EXTERNAL:LOCK", null, null));
        assertNotNull(lock);
        assertEquals(CarAction.LOCK, lock.action());
        assertEquals(ControlDirection.LOCK, lock.direction());

        var climateOpen = miHome.parse(svw, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "3", 1000L, "SVW_EXTERNAL:CLIMATE_OPEN", null, null));
        assertNotNull(climateOpen);
        assertEquals(CarAction.CLIMATE, climateOpen.action());
        assertEquals(ControlDirection.OPEN, climateOpen.direction());

        var climateClose = miHome.parse(svw, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "4", 1000L, "SVW_EXTERNAL:CLIMATE_CLOSE", null, null));
        assertNotNull(climateClose);
        assertEquals(CarAction.CLIMATE, climateClose.action());
        assertEquals(ControlDirection.CLOSE, climateClose.direction());

        var engineOpen = miHome.parse(svw, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "5", 1000L, "SVW_EXTERNAL:ENGINE_OPEN", null, null));
        assertNotNull(engineOpen);
        assertEquals(CarAction.ENGINE, engineOpen.action());
        assertEquals(ControlDirection.OPEN, engineOpen.direction());

        var find = miHome.parse(svw, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "6", 1000L, "SVW_EXTERNAL:FIND", null, null));
        assertNotNull(find);
        assertEquals(CarAction.FIND, find.action());

        assertNull(miHome.parse(svw, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "7", 1000L, "SVW_EXTERNAL:TRUNK", null, null)));

        int cardId = 21;
        Map<CarAction, BrandAdapter.Control> controls = new LinkedHashMap<>();
        controls.put(CarAction.LOCK, new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 1L, "fl_lock", "fp1", "车锁", WidgetTree.LOCKED, ControlDirection.UNLOCK, null, 1L), "", WidgetTree.LOCKED, "", ControlDirection.UNLOCK, false));
        controls.put(CarAction.CLIMATE, new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 1L, "fl_air", "fp2", "空调", "", ControlDirection.OPEN, null, 1L), "", "", "", ControlDirection.OPEN));
        controls.put(CarAction.ENGINE, new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 1L, "fl_star", "fp3", "发动机", "", ControlDirection.OPEN, null, 1L), "", "", "", ControlDirection.OPEN));
        controls.put(CarAction.FIND, new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 1L, "fl_horn", "fp4", "寻车", "", null, null, 1L), "", "", "", null, true));

        MiHomeCommandList.Snapshot snapshot = MiHomeCommandList.read(
                svw, cardId, true, Set.of("fl_lock", "fl_air", "fl_star", "fl_horn"), controls);
        assertEquals(MiHomeCommandList.CardState.READABLE, snapshot.state());
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "SVW_EXTERNAL:UNLOCK".equals(r.code()) && "已配置".equals(r.status())));
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "SVW_EXTERNAL:LOCK".equals(r.code()) && "已配置 · 当前方向不可用".equals(r.status())));
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "SVW_EXTERNAL:CLIMATE_OPEN".equals(r.code()) && "已配置".equals(r.status())));
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "SVW_EXTERNAL:ENGINE_OPEN".equals(r.code()) && "已配置".equals(r.status())));
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "SVW_EXTERNAL:FIND".equals(r.code()) && "已配置".equals(r.status())));

        var climateTile = QuickSettingsTilePolicy.evaluate(CarAction.CLIMATE, true, controls.get(CarAction.CLIMATE));
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, climateTile.state());
        assertEquals("已关闭", climateTile.subtitle());

        var oppo = new OppoVoiceAdapter().parse(svw, new VoiceAdapter.Notice(
                OppoVoiceAdapter.PACKAGE, "8", 1000L, "SVW_EXTERNAL:OPEN_CONFIRMATION", null, null));
        assertNotNull(oppo);
        assertEquals(ActionRouter.VoiceRoute.CONFIRMATION_PAGE, ActionRouter.classifyVoice(oppo, svw));
    }

    /**
     * Renders a SAIC VW F-series style 92%-opaque rounded card with distinct thin center strokes:
     * 0=closed padlock, 1=open padlock, 2=fan off, 3=fan on, 4=horn+flash, 5=RPA '(P)' circle.
     */
    private static int[] renderOpaqueCardGlyph(int size, int cardArgb, int strokeArgb, int kind) {
        int[] px = new int[size * size];
        int margin = Math.max(1, size / 24);
        for (int y = margin; y < size - margin; y++) {
            for (int x = margin; x < size - margin; x++) {
                px[y * size + x] = cardArgb;
            }
        }
        int stroke = size >= 96 ? 4 : 2;
        if (kind == 0 || kind == 1) {
            int x0 = size * 16 / 48, x1 = size * 32 / 48;
            int y0 = size * 23 / 48, y1 = size * 36 / 48;
            drawRectOutline(px, size, x0, y0, x1, y1, stroke, strokeArgb);
            int sx0 = size * 19 / 48, sx1 = size * 29 / 48, sy0 = size * 13 / 48;
            fillRect(px, size, sx0, sy0, sx1, sy0 + stroke, strokeArgb);
            fillRect(px, size, sx0, sy0, sx0 + stroke, y0, strokeArgb);
            int rightEnd = kind == 0 ? y0 : (y0 - (size >= 96 ? 15 : 5));
            fillRect(px, size, sx1 - stroke, sy0, sx1, rightEnd, strokeArgb);
        } else if (kind == 2 || kind == 3) {
            int c = size / 2, blade = size * 9 / 48;
            fillRect(px, size, c - stroke / 2, c - blade, c + stroke, c + blade, strokeArgb);
            fillRect(px, size, c - blade, c - stroke / 2, c + blade, c + stroke, strokeArgb);
            fillRect(px, size, c, c - blade, c + blade / 2, c - blade + stroke, strokeArgb);
            fillRect(px, size, c - blade / 2, c + blade - stroke, c, c + blade, strokeArgb);
        } else if (kind == 4) {
            int x0 = size * 18 / 48, x1 = size * 30 / 48, y0 = size * 18 / 48, y1 = size * 30 / 48;
            fillRect(px, size, x0, size * 21 / 48, x0 + stroke * 2, size * 27 / 48, strokeArgb);
            drawRectOutline(px, size, x0 + stroke * 2, y0, x1, y1, stroke, strokeArgb);
            fillRect(px, size, size * 14 / 48, size * 20 / 48, size * 14 / 48 + stroke, size * 28 / 48, strokeArgb);
        } else {
            double cx = size / 2.0, cy = size / 2.0, r = size * 0.24;
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    if (Math.abs(Math.hypot(x - cx, y - cy) - r) <= (size >= 96 ? 2.2 : 1.0)) {
                        px[y * size + x] = strokeArgb;
                    }
                }
            }
            int px0 = size * 21 / 48;
            fillRect(px, size, px0, size * 18 / 48, px0 + stroke, size * 30 / 48, strokeArgb);
            drawRectOutline(px, size, px0, size * 18 / 48, size * 28 / 48, size * 24 / 48, stroke, strokeArgb);
        }
        return px;
    }

    private static void fillRect(int[] px, int size, int x0, int y0, int x1, int y1, int argb) {
        for (int y = Math.max(0, y0); y < Math.min(size, y1); y++) {
            for (int x = Math.max(0, x0); x < Math.min(size, x1); x++) {
                px[y * size + x] = argb;
            }
        }
    }

    private static void drawRectOutline(int[] px, int size, int x0, int y0, int x1, int y1, int stroke, int argb) {
        fillRect(px, size, x0, y0, x1, y0 + stroke, argb);
        fillRect(px, size, x0, y1 - stroke, x1, y1, argb);
        fillRect(px, size, x0, y0, x0 + stroke, y1, argb);
        fillRect(px, size, x1 - stroke, y0, x1, y1, argb);
    }
}
