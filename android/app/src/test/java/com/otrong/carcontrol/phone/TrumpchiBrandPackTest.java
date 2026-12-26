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

public final class TrumpchiBrandPackTest {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static JSONObject loadTrumpchiJson() throws Exception {
        byte[] raw = Files.readAllBytes(brandPacksDir().resolve("trumpchi.json"));
        return new JSONObject(new String(raw, StandardCharsets.UTF_8));
    }

    @Test
    public void verifiesSignedTrumpchiV1PackMetadataSlotsIconsAndGenericBluetoothKey() throws Exception {
        byte[] signed = Files.readAllBytes(brandPacksDir().resolve("trumpchi-v1.brandpack"));
        BrandPack pack = BrandPackStore.verified(signed);

        assertTrue(pack.hasVerifiedPayload());
        assertEquals("TRUMPCHI", pack.id());
        assertEquals("广汽传祺", pack.name());
        assertEquals(1, pack.version());
        assertEquals(201, pack.minPhoneVersionCode());
        assertEquals("6.3.0", pack.officialVersionName());
        assertEquals("com.cloudy.component", pack.packageName());
        assertEquals("com.ds.widget.ui.widget.SecondWidget", pack.provider());
        assertEquals(600300L, pack.officialVersion());
        assertEquals("5b6d24594def20700c289f470e99b38645e70df72b23e3096bb7a2b787a41894", pack.certificate());
        assertEquals("widget_second", pack.layout());
        assertTrue(pack.matchesLayout("widget_second"));
        assertTrue(pack.matchesLayout("widget_first"));
        assertFalse(pack.matchesLayout("widget_third"));

        // Both probe 6.2.4 (600204) and cloud 6.3.0 (600300) with matching GAC Trumpchi certificate are trusted
        assertTrue(pack.evaluateOfficialState(true, true, 600300L, "6.3.0").trusted());
        assertTrue(pack.evaluateOfficialState(true, true, 600204L, "6.2.4").trusted());
        assertFalse(pack.evaluateOfficialState(true, false, 600300L, "6.3.0").trusted());

        assertEquals("", pack.vehicleName());
        assertEquals(List.of("iv_car_img"), pack.vehicleImages());
        assertEquals("layout_empty", pack.login());
        assertEquals("tv_remain_voyage_course", pack.total());
        assertEquals("tv_address", pack.motion());
        assertEquals(List.of("tv_refresh_time"), pack.times());

        BrandConfig config = new BrandConfig(pack);
        assertEquals(BrandConfig.TRUMPCHI_NAMESPACE, config.namespace);
        assertFalse(config.controls.foregroundLaunch());
        assertEquals("rr_back_ground", config.controls.vehicleContainer());
        assertEquals("iv_setting", config.settings);
        assertEquals(List.of("ll_refresh", "iv_refresh", "tv_refresh_time"), config.refreshViews);
        assertEquals(List.of("refresh_progress"), config.loading);
        assertEquals("ic_widget_", config.iconPrefix);
        assertEquals(List.of("iv_01", "iv_02", "iv_03", "iv_04"), config.slots);
        assertEquals("icon_01", config.slot("iv_01").icon());
        assertEquals("progress_01", config.slot("iv_01").progress());
        assertEquals("tv_01", config.slot("iv_01").labelView());

        var icons = config.controls.icons();
        assertEquals(new WidgetIcons.Match(CarAction.UNLOCK, "", null), icons.get("unlock"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, "", ControlDirection.LOCK), icons.get("lock"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN), icons.get("air_ice"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN), icons.get("air_hot"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE), icons.get("air_close"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN), icons.get("engine_open"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.CLOSE), icons.get("engine_close"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN), icons.get("hatch_open"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE), icons.get("hatch_close"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN), icons.get("window_open"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.CLOSE), icons.get("window_close"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), icons.get("horn"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), icons.get("light"));

        // Static XML white-background placeholders in widget_second.xml must remain excluded
        assertFalse(icons.containsKey("control_icon_lock"));
        assertFalse(icons.containsKey("control_icon_unlock"));
        assertFalse(icons.containsKey("control_icon_horn_on"));
        assertFalse(icons.containsKey("control_icon_flash_on"));

        // Unambiguous directional labels resolve cleanly, while neutral labels ("车窗", "后备箱", "空调", "引擎")
        // fall through to icon direction matching so open/close polarity is never lost.
        assertEquals(new WidgetIcons.Match(CarAction.UNLOCK, "", null), config.controls.matchTextLabel("解锁"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, "", ControlDirection.LOCK), config.controls.matchTextLabel("上锁"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN), config.controls.matchTextLabel("制冷"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN), config.controls.matchTextLabel("制热"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE), config.controls.matchTextLabel("关空调"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN), config.controls.matchTextLabel("启动"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.CLOSE), config.controls.matchTextLabel("熄火"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), config.controls.matchTextLabel("鸣笛"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), config.controls.matchTextLabel("闪灯"));
        assertNull(config.controls.matchTextLabel("车窗"));
        assertNull(config.controls.matchTextLabel("后备箱"));
        assertNull(config.controls.matchTextLabel("空调"));
        assertNull(config.controls.matchTextLabel("引擎"));

        // Dedicated unlock + lock slots without foregroundLaunch qualify for Generic Bluetooth Proximity Key
        assertEquals(GenericKeyEligibility.LockMode.SEPARATE_BUTTONS, GenericKeyEligibility.lockMode(config));
        assertTrue(GenericKeyEligibility.supportsBrand(config));
    }

    @Test
    public void readsLive4x2And4x4TelemetryAndBlocksProbeUnloggedFrame() throws Exception {
        BrandPack pack = BrandPack.parse(loadTrumpchiJson());
        long now = LocalDateTime.of(2026, 3, 22, 9, 32, 0).atZone(SHANGHAI).toInstant().toEpochMilli();

        // 1. Real probe snapshot frame_a (123.json): rr_back_ground is GONE, layout_empty ("开启您的传祺之旅") is VISIBLE, "--"
        Map<String, String> emptyTexts = Map.of(
                "tv_remain_voyage_course", "--",
                "tv_refresh_time", "--"
        );
        Set<String> emptyVisible = Set.of("root_view", "iv_bg_holder", "layout_empty");
        assertEquals(VehicleStatus.EMPTY,
                pack.read(k -> emptyTexts.getOrDefault(k, ""), emptyVisible::contains, bars -> null, now, SHANGHAI, true));

        // Even if rr_back_ground were visible while layout_empty is still visible, login gate blocks reading
        Set<String> bothVisible = Set.of("rr_back_ground", "layout_empty");
        Map<String, String> validTexts = new HashMap<>();
        validTexts.put("tv_remain_voyage_course", "368");
        validTexts.put("tv_refresh_time", "03-22 09:30");
        assertEquals(VehicleStatus.EMPTY,
                pack.read(k -> validTexts.getOrDefault(k, ""), bothVisible::contains, bars -> null, now, SHANGHAI, true));

        // 2. Logged-in 4x2 SecondWidget frame (368 km, 03-22 09:30)
        Set<String> liveVisible = new HashSet<>(List.of("root_view", "rr_back_ground", "ll_km", "ll_refresh", "iv_car_img"));
        VehicleStatus live4x2 = pack.read(
                k -> validTexts.getOrDefault(k, ""), liveVisible::contains, bars -> null, now, SHANGHAI, true);
        assertEquals(Integer.valueOf(368), live4x2.totalKm());
        assertEquals("03-22 09:30", live4x2.updatedLabel());
        assertEquals("", live4x2.motion());
        assertTrue(live4x2.updatedAt() > 0L);

        // 3. En-dash timestamp ("03–22 09:30") and 4x4 FirstWidget parking address ("广汽研究院东门")
        validTexts.put("tv_refresh_time", "03\u201322 09:30");
        validTexts.put("tv_address", "广汽研究院东门");
        VehicleStatus live4x4 = pack.read(
                k -> validTexts.getOrDefault(k, ""), liveVisible::contains, bars -> null, now, SHANGHAI, true);
        assertEquals(Integer.valueOf(368), live4x4.totalKm());
        assertEquals("广汽研究院东门", live4x4.motion());
        assertTrue(live4x4.updatedAt() > 0L);
    }

    @Test
    public void thinPadlockShackleGapDisambiguatesAt48And108Pixels() {
        var lockMatch = new WidgetIcons.Match(CarAction.LOCK, "", ControlDirection.LOCK);
        var unlockMatch = new WidgetIcons.Match(CarAction.UNLOCK, "", null);
        var engineMatch = new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN);

        for (int size : new int[]{48, 108}) {
            int[] lockPixels = renderThinTrumpchiPadlock(size, true);
            int[] unlockPixels = renderThinTrumpchiPadlock(size, false);
            int[] enginePixels = renderPowerCircle(size);
            List<Map.Entry<WidgetIcons.Match, int[]>> catalog = List.of(
                    Map.entry(lockMatch, lockPixels),
                    Map.entry(unlockMatch, unlockPixels),
                    Map.entry(engineMatch, enginePixels)
            );
            assertEquals("Expected LOCK at " + size + "px",
                    lockMatch, WidgetIcons.nearMatchForPixels(lockPixels, catalog));
            assertEquals("Expected UNLOCK at " + size + "px",
                    unlockMatch, WidgetIcons.nearMatchForPixels(unlockPixels, catalog));
        }
    }

    @Test
    public void supportsTrumpchiDedicatedUnlockDirectionalVoiceQuickTilesAndOppoRoute() throws Exception {
        BrandConfig trumpchi = new BrandConfig(BrandPack.parse(loadTrumpchiJson()));
        assertEquals(BrandConfig.TRUMPCHI_NAMESPACE, trumpchi.namespace);
        assertTrue(MiHomeVoice.supported(trumpchi.namespace));
        assertTrue(MiHomeVoice.usesDedicatedUnlockButton(trumpchi));
        assertEquals(16, MiHomeVoice.commands(trumpchi.namespace).length);

        MiHomeVoice miHome = new MiHomeVoice();
        var unlock = miHome.parse(trumpchi, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "1", 1000L, "TRUMPCHI_EXTERNAL:UNLOCK", null, null));
        assertNotNull(unlock);
        assertEquals(CarAction.UNLOCK, unlock.action());
        assertNull(unlock.direction());

        var lock = miHome.parse(trumpchi, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "2", 1000L, "TRUMPCHI_EXTERNAL:LOCK", null, null));
        assertNotNull(lock);
        assertEquals(CarAction.LOCK, lock.action());
        assertEquals(ControlDirection.LOCK, lock.direction());

        var climateOpen = miHome.parse(trumpchi, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "3", 1000L, "TRUMPCHI_EXTERNAL:CLIMATE_OPEN", null, null));
        assertNotNull(climateOpen);
        assertEquals(CarAction.CLIMATE, climateOpen.action());
        assertEquals(ControlDirection.OPEN, climateOpen.direction());

        var engineOpen = miHome.parse(trumpchi, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "4", 1000L, "TRUMPCHI_EXTERNAL:ENGINE_OPEN", null, null));
        assertNotNull(engineOpen);
        assertEquals(CarAction.ENGINE, engineOpen.action());
        assertEquals(ControlDirection.OPEN, engineOpen.direction());

        var engineClose = miHome.parse(trumpchi, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "5", 1000L, "TRUMPCHI_EXTERNAL:ENGINE_CLOSE", null, null));
        assertNotNull(engineClose);
        assertEquals(CarAction.ENGINE, engineClose.action());
        assertEquals(ControlDirection.CLOSE, engineClose.direction());

        var trunkOpen = miHome.parse(trumpchi, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "6", 1000L, "TRUMPCHI_EXTERNAL:TRUNK_OPEN", null, null));
        assertNotNull(trunkOpen);
        assertEquals(CarAction.TRUNK, trunkOpen.action());
        assertEquals(ControlDirection.OPEN, trunkOpen.direction());

        var windowClose = miHome.parse(trumpchi, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "7", 1000L, "TRUMPCHI_EXTERNAL:WINDOW_CLOSE", null, null));
        assertNotNull(windowClose);
        assertEquals(CarAction.WINDOW_OPEN, windowClose.action());
        assertEquals(ControlDirection.CLOSE, windowClose.direction());

        int cardId = 18;
        ControlDirection trunkOpenDir = GalaxyWidgets.resolveDisplayDirection(
                trumpchi, CarAction.TRUNK, trumpchi.controls.icons().get("hatch_open"), null);
        assertEquals(ControlDirection.OPEN, trunkOpenDir);

        Map<CarAction, BrandAdapter.Control> controls = new LinkedHashMap<>();
        controls.put(CarAction.UNLOCK, new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 1L, "iv_01", "fp1", "解锁", "", null, null, 1L), "", "", "", null, true));
        controls.put(CarAction.LOCK, new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 1L, "iv_02", "fp2", "上锁", "", ControlDirection.LOCK, null, 1L), ""));
        controls.put(CarAction.ENGINE, new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 1L, "iv_03", "fp3", "开启发动机", "", ControlDirection.OPEN, null, 1L), ""));
        controls.put(CarAction.TRUNK, new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 1L, "iv_04", "fp4", "开启尾门", "", null, null, 1L), "", "", "", trunkOpenDir));

        MiHomeCommandList.Snapshot snapshot = MiHomeCommandList.read(
                trumpchi, cardId, true, Set.of("iv_01", "iv_02", "iv_03", "iv_04"), controls);
        assertEquals(MiHomeCommandList.CardState.READABLE, snapshot.state());
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "TRUMPCHI_EXTERNAL:UNLOCK".equals(r.code()) && "已配置".equals(r.status())));
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "TRUMPCHI_EXTERNAL:LOCK".equals(r.code()) && "已配置".equals(r.status())));
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "TRUMPCHI_EXTERNAL:ENGINE_OPEN".equals(r.code()) && "已配置".equals(r.status())));
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "TRUMPCHI_EXTERNAL:ENGINE_CLOSE".equals(r.code()) && "未配置 · 需在小组件添加此按钮".equals(r.status())));
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "TRUMPCHI_EXTERNAL:TRUNK_OPEN".equals(r.code()) && "已配置".equals(r.status())));

        var lockTile = QuickSettingsTilePolicy.evaluate(trumpchi, CarAction.LOCK, true, controls.get(CarAction.LOCK));
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, lockTile.state());
        assertEquals("点击上锁", lockTile.subtitle());

        var trunkTile = QuickSettingsTilePolicy.evaluate(trumpchi, CarAction.TRUNK, true, controls.get(CarAction.TRUNK));
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, trunkTile.state());
        assertEquals("点击开启", trunkTile.subtitle());

        // Trumpchi static close buttons (关空调 / 熄火 / 关窗) must NOT light up green active state in Native Cockpit or Quick Tiles
        Map<CarAction, BrandAdapter.Control> closeControls = new LinkedHashMap<>();
        closeControls.put(CarAction.LOCK, controls.get(CarAction.LOCK));
        closeControls.put(CarAction.CLIMATE, new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 2L, "iv_01", "fp_ac", "关闭空调", "", ControlDirection.CLOSE, null, 2L),
                "", "", GalaxyWidgets.resolveDirectionalSlotLabel(trumpchi, CarAction.CLIMATE, ControlDirection.CLOSE, false),
                ControlDirection.CLOSE));
        closeControls.put(CarAction.ENGINE, new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 2L, "iv_03", "fp_ec", "关闭发动机", "", ControlDirection.CLOSE, null, 2L),
                "", "", GalaxyWidgets.resolveDirectionalSlotLabel(trumpchi, CarAction.ENGINE, ControlDirection.CLOSE, false),
                ControlDirection.CLOSE));
        CarAction secondEngine = GalaxyWidgets.resolveSlotAction(trumpchi, CarAction.ENGINE, ControlDirection.OPEN, closeControls);
        assertEquals(CarAction.LI_REMOTE, secondEngine);
        assertEquals(CarAction.ENGINE, trumpchi.canonicalControlAction(secondEngine));
        closeControls.put(secondEngine, new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, cardId, 2L, "iv_04", "fp_eo", "开启发动机", "", ControlDirection.OPEN, null, 2L),
                "", "", GalaxyWidgets.resolveDirectionalSlotLabel(trumpchi, CarAction.ENGINE, ControlDirection.OPEN, true),
                ControlDirection.OPEN));

        PhoneCockpitCard.Model cockpit = PhoneCockpitCard.compileModel(
                trumpchi, GarageApp.DEFAULT_VEHICLE_NAME,
                new VehicleStatus(368, null, null, null, null, "", 1_735_000_000_000L, "03-22 09:30"),
                WearDialConfig.Snapshot.DEFAULT, closeControls, true, false, true);
        assertEquals(4, cockpit.tiles().size());
        for (PhoneCockpitCard.TileModel tile : cockpit.tiles()) {
            assertFalse("Static Trumpchi button must not render active green: " + tile.label(), tile.active());
            assertEquals("", tile.subtitle());
        }
        assertEquals("关空调", cockpit.tiles().get(1).label());
        assertEquals("熄火", cockpit.tiles().get(2).label());
        assertEquals("启动", cockpit.tiles().get(3).label());

        var acCloseTile = QuickSettingsTilePolicy.evaluate(trumpchi, CarAction.CLIMATE, true, closeControls.get(CarAction.CLIMATE));
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, acCloseTile.state());
        assertEquals("点击关闭空调", acCloseTile.subtitle());

        var oppo = new OppoVoiceAdapter().parse(trumpchi, new VoiceAdapter.Notice(
                OppoVoiceAdapter.PACKAGE, "8", 1000L, "TRUMPCHI_EXTERNAL:OPEN_CONFIRMATION", null, null));
        assertNotNull(oppo);
        assertEquals(ActionRouter.VoiceRoute.CONFIRMATION_PAGE, ActionRouter.classifyVoice(oppo, trumpchi));
    }

    @Test
    public void verifiesSignedTrumpchiV2AndAg2zFuelCarNonNumericRangeControlOnlyFallback() throws Exception {
        byte[] signedV2 = Files.readAllBytes(brandPacksDir().resolve("trumpchi-v2.brandpack"));
        BrandPack pack = BrandPackStore.verified(signedV2);
        assertTrue(pack.hasVerifiedPayload());
        assertEquals("TRUMPCHI", pack.id());
        assertEquals(2, pack.version());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("6.3.2", pack.officialVersionName());
        assertEquals(600302L, pack.officialVersion());
        assertEquals("trumpchi/v2/icon.webp", pack.icon().path());
        assertEquals(BrandPack.parse(loadTrumpchiJson(), pack.payloadSha256()), pack);

        // Trusts official 6.3.2 (MATCHED) as well as 6.3.1 / 6.3.0 / 6.2.4 with identical GAC Trumpchi certificate
        assertEquals(BrandPack.OfficialStatus.MATCHED,
                pack.evaluateOfficialState(true, true, 600302L, "6.3.2").status());
        assertTrue(pack.evaluateOfficialState(true, true, 600301L, "6.3.1").trusted());
        assertTrue(pack.evaluateOfficialState(true, true, 600300L, "6.3.0").trusted());
        assertTrue(pack.evaluateOfficialState(true, true, 600204L, "6.2.4").trusted());

        long now = LocalDateTime.of(2026, 12, 27, 0, 40, 0).atZone(SHANGHAI).toInstant().toEpochMilli();
        final Map<String, String> ag2zTexts = new HashMap<String, String>();
        ag2zTexts.put("tv_remain_voyage_course", "无");
        ag2zTexts.put("tv_refresh_time", "12-27 00:35");
        final Set<String> ag2zVisible = new HashSet<String>(java.util.Arrays.asList(
                "root_view", "rr_back_ground", "iv_car_img", "ll_km", "ll_refresh",
                "iv_01", "iv_02", "iv_03", "iv_04"));

        // 1. 4x2 SecondWidget with tv_remain_voyage_course="无" (AG2Z-snap.json) returns valid control-only status
        VehicleStatus controlOnly4x2 = pack.read(
                new java.util.function.Function<String, String>() {
                    @Override public String apply(String k) { return ag2zTexts.containsKey(k) ? ag2zTexts.get(k) : ""; }
                },
                new java.util.function.Predicate<String>() {
                    @Override public boolean test(String id) { return ag2zVisible.contains(id); }
                },
                new java.util.function.Function<List<String>, Integer>() {
                    @Override public Integer apply(List<String> bars) { return null; }
                },
                now, SHANGHAI, true);
        assertFalse(VehicleStatus.EMPTY.equals(controlOnly4x2));
        assertNull(controlOnly4x2.totalKm());
        assertEquals("广汽传祺车控", controlOnly4x2.motion());
        assertEquals("12-27 00:35", controlOnly4x2.updatedLabel());
        assertTrue(controlOnly4x2.updatedAt() > 0L);

        // 2. 4x4 FirstWidget with parking address preserves address in motion field when range is "无"
        ag2zTexts.put("tv_address", "广州市番禺区化龙镇");
        VehicleStatus controlOnly4x4 = pack.read(
                new java.util.function.Function<String, String>() {
                    @Override public String apply(String k) { return ag2zTexts.containsKey(k) ? ag2zTexts.get(k) : ""; }
                },
                new java.util.function.Predicate<String>() {
                    @Override public boolean test(String id) { return ag2zVisible.contains(id); }
                },
                new java.util.function.Function<List<String>, Integer>() {
                    @Override public Integer apply(List<String> bars) { return null; }
                },
                now, SHANGHAI, true);
        assertFalse(VehicleStatus.EMPTY.equals(controlOnly4x4));
        assertEquals("广州市番禺区化龙镇", controlOnly4x4.motion());

        // 3. Dash placeholder "--", loading spinner, missing control slots, or layout_empty must STILL return EMPTY
        final Map<String, String> dashTexts = new HashMap<String, String>(ag2zTexts);
        dashTexts.put("tv_remain_voyage_course", "--");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                new java.util.function.Function<String, String>() {
                    @Override public String apply(String k) { return dashTexts.containsKey(k) ? dashTexts.get(k) : ""; }
                },
                new java.util.function.Predicate<String>() {
                    @Override public boolean test(String id) { return ag2zVisible.contains(id); }
                },
                new java.util.function.Function<List<String>, Integer>() {
                    @Override public Integer apply(List<String> bars) { return null; }
                },
                now, SHANGHAI, true));

        final Set<String> loadingVisible = new HashSet<String>(ag2zVisible);
        loadingVisible.add("refresh_progress");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                new java.util.function.Function<String, String>() {
                    @Override public String apply(String k) { return ag2zTexts.containsKey(k) ? ag2zTexts.get(k) : ""; }
                },
                new java.util.function.Predicate<String>() {
                    @Override public boolean test(String id) { return loadingVisible.contains(id); }
                },
                new java.util.function.Function<List<String>, Integer>() {
                    @Override public Integer apply(List<String> bars) { return null; }
                },
                now, SHANGHAI, true));

        // 4. SnapshotRedactor preserves "引擎" label in SAFE_CJK_PHRASES instead of masking to <CN:2>
        assertEquals("引擎", SnapshotRedactor.redactText("引擎"));
    }

    /** Renders a thin-stroke padlock matching Trumpchi's 11px (at 48x48) / 42px (at 108x108) right-shackle gap. */
    private static int[] renderThinTrumpchiPadlock(int size, boolean closed) {
        int[] px = new int[size * size];
        int stroke = size >= 96 ? 4 : 2;
        int x0 = size / 4, x1 = size * 3 / 4;
        int y0 = size * 22 / 48, y1 = size * 38 / 48;
        // Body outline
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                if (x - x0 < stroke || x1 - x < stroke || y - y0 < stroke || y1 - y < stroke) {
                    px[y * size + x] = 0xff1a1d24;
                }
            }
        }
        // Shackle top & left leg
        int sx0 = size * 17 / 48, sx1 = size * 31 / 48;
        int sy0 = size * 12 / 48;
        for (int x = sx0; x <= sx1; x++) {
            for (int s = 0; s < stroke; s++) px[(sy0 + s) * size + x] = 0xff1a1d24;
        }
        for (int y = sy0; y < y0; y++) {
            for (int s = 0; s < stroke; s++) px[y * size + sx0 + s] = 0xff1a1d24;
        }
        // Right leg (only lower 5px at 48x48 / 11px at 108x108 differs between closed and open)
        int gapStart = closed ? y0 : (y0 - (size >= 96 ? 11 : 5));
        for (int y = sy0; y < gapStart; y++) {
            for (int s = 0; s < stroke; s++) px[y * size + sx1 - s] = 0xff1a1d24;
        }
        return px;
    }

    private static int[] renderPowerCircle(int size) {
        int[] px = new int[size * size];
        double cx = size / 2.0, cy = size / 2.0, r = size * 0.30;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                double d = Math.hypot(x - cx, y - cy);
                if (Math.abs(d - r) <= (size >= 96 ? 2.0 : 1.1)) {
                    px[y * size + x] = 0xff1a1d24;
                }
            }
        }
        return px;
    }
}
