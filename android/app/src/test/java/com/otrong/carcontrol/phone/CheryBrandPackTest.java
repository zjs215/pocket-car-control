package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public final class CheryBrandPackTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static JSONObject cheryJson() throws Exception {
        return new JSONObject(new String(Files.readAllBytes(brandPacksDir().resolve("chery.json")), StandardCharsets.UTF_8));
    }

    @Test public void verifiesSignedCheryPackMetadataStandardAndMiuiLayoutsAndSevenActions() throws Exception {
        byte[] signed = Files.readAllBytes(brandPacksDir().resolve("chery-v2.brandpack"));
        BrandPack pack = BrandPackStore.verified(signed);
        assertTrue(pack.hasVerifiedPayload());
        assertEquals("CHERY", pack.id());
        assertEquals("奇瑞汽车", pack.name());
        assertEquals(2, pack.version());
        assertEquals(196, pack.minPhoneVersionCode());
        assertTrue(pack.controls().foregroundLaunch());
        assertEquals("3.8.8", pack.officialVersionName());
        assertEquals("com.digitalmall.chery", pack.packageName());
        assertEquals("com.digitalmall.chery.MyWidgetProviderM", pack.provider());
        assertEquals(26113001L, pack.officialVersion());
        assertEquals("70b10e925619c61534ca4ca8e71e6008b7e8208885b72a1cb920c8c9635fdac6", pack.certificate());
        assertEquals("my_widget_layout_m", pack.layout());
        assertTrue(pack.matchesLayout("my_widget_layout_m"));
        assertTrue(pack.matchesLayout("my_widget_layout_miui_m"));
        assertFalse(pack.matchesLayout("my_widget_layout_s"));
        assertFalse(pack.matchesLayout("my_widget_layout_l"));

        assertEquals("car_name", pack.vehicleName());
        assertEquals("ll_nocar", pack.login());
        assertEquals("car_number", pack.total());
        assertEquals("car_unit", pack.totalUnit());
        assertEquals("car_electric", pack.electric());
        assertEquals("", pack.battery());
        assertEquals("car_oil", pack.fuel());
        assertEquals("charging", pack.charge());
        assertEquals("car_warning", pack.motion());
        assertEquals(List.of("car_time"), pack.times());

        // Official App trust enforces vendor signing certificate without a hard version lock.
        assertTrue(pack.evaluateOfficialState(true, true, 26113001L, "3.8.8").trusted());
        assertTrue(pack.evaluateOfficialState(true, true, 26120001L, "3.9.0").trusted());
        assertTrue(pack.evaluateOfficialState(true, true, 26100001L, "3.8.5").trusted());
        assertFalse(pack.evaluateOfficialState(true, false, 26113001L, "3.8.8").trusted());
        assertFalse(pack.evaluateOfficialState(false, false, 0L, "").trusted());

        var controls = pack.controls();
        assertNotNull(controls);
        assertTrue(controls.isIconButtons());
        assertTrue(controls.minutePrecision());
        assertEquals("ll_hascar", controls.vehicleContainer());
        assertEquals("my_widget_layout_miui_m", controls.alternateLayout());
        assertEquals("car_setting", controls.settings());
        assertEquals(List.of("ll_update", "iv_refresh", "car_time"), controls.refreshViews());
        assertEquals(List.of("car_time"), controls.loading());
        assertEquals(4, controls.slots().size());
        for (int i = 1; i <= 4; i++) {
            BrandConfig.Slot slot = controls.slots().get(i - 1);
            assertEquals("car_action" + i, slot.container());
            assertEquals("car_action" + i, slot.icon());
            assertEquals("car_pb" + i, slot.progress());
        }

        var icons = controls.icons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK), icons.get("lock_off"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK), icons.get("lock_on"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN), icons.get("air_off"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE), icons.get("air_on"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN), icons.get("engine_off"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.CLOSE), icons.get("engine_on"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN), icons.get("tailgate_off"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE), icons.get("tailgate_on"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN), icons.get("window_off"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.CLOSE), icons.get("window_on"));
        assertEquals(new WidgetIcons.Match(CarAction.SUNROOF, "", ControlDirection.OPEN), icons.get("sunroof_off"));
        assertEquals(new WidgetIcons.Match(CarAction.SUNROOF, "", ControlDirection.CLOSE), icons.get("sunroof_on"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), icons.get("find_car_off"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), icons.get("find_car_on"));

        // Static XML template placeholder drawables must never arm unconfigured cards.
        for (String placeholder : List.of("engineer", "lock", "air", "state", "door", "window", "engine", "speaker")) {
            assertFalse(placeholder, icons.containsKey(placeholder));
        }
    }

    @Test public void readsCdmHybridBevAndFuelTelemetryAndBlocksUnboundOrPlaceholderCards() throws Exception {
        BrandPack pack = BrandPack.parse(cheryJson());
        long novNow = LocalDateTime.of(2026, 11, 3, 18, 5, 0).atZone(ZONE).toInstant().toEpochMilli();

        // 1. C-DM / PHEV layout matching official car_middle preview ("奇瑞艾瑞泽 8", "车窗未关", "288 km", oil 78%, electric 19%, "11/03 18:00更新")
        Map<String, String> texts = new HashMap<>();
        Set<String> visible = new HashSet<>(List.of("ll_hascar"));
        texts.put("car_name", "奇瑞艾瑞泽 8");
        texts.put("car_warning", "车窗未关");
        texts.put("car_number", "288");
        texts.put("car_unit", "km");
        texts.put("car_oil", "78%");
        texts.put("car_electric", "19%");
        texts.put("car_time", "11/03 18:00更新");

        VehicleStatus cdm = pack.read(k -> texts.getOrDefault(k, ""), visible::contains, names -> null,
                novNow, ZONE, true);
        assertEquals(Integer.valueOf(288), cdm.totalKm());
        assertNull(cdm.electricKm());
        assertNull(cdm.fuelKm());
        assertEquals(Integer.valueOf(19), cdm.electricPercent());
        assertEquals(Integer.valueOf(78), cdm.fuelPercent());
        assertEquals("车窗未关", cdm.motion());
        assertEquals(LocalDateTime.of(2026, 11, 3, 18, 0, 0).atZone(ZONE).toInstant().toEpochMilli(), cdm.updatedAt());

        // 2. Pure EV (BEV) layout with charging badge and clock-only update time ("18:02 更新")
        texts.put("car_name", "风云E05");
        texts.put("car_warning", "");
        texts.put("charging", "充电中");
        texts.put("car_number", "510");
        texts.put("car_oil", "");
        texts.put("car_electric", "86%");
        texts.put("car_time", "18:02 更新");

        VehicleStatus bev = pack.read(k -> texts.getOrDefault(k, ""), visible::contains, names -> null,
                novNow, ZONE, true);
        assertEquals(Integer.valueOf(510), bev.totalKm());
        assertEquals(Integer.valueOf(86), bev.electricPercent());
        assertNull(bev.fuelPercent());
        assertEquals("充电中", bev.motion());
        assertTrue(VehiclePlugState.indicatesPlug(bev.motion()));
        assertEquals(LocalDateTime.of(2026, 11, 3, 18, 2, 0).atZone(ZONE).toInstant().toEpochMilli(), bev.updatedAt());

        // 3. Pure ICE / fuel vehicle ("瑞虎9", fuel 85%, hidden electric) and km-formatted sub-ranges
        texts.put("car_name", "瑞虎9");
        texts.put("charging", "");
        texts.put("car_number", "640");
        texts.put("car_oil", "85%");
        texts.put("car_electric", "");
        texts.put("car_time", "11/03 17:40更新");

        VehicleStatus ice = pack.read(k -> texts.getOrDefault(k, ""), visible::contains, names -> null,
                novNow, ZONE, true);
        assertEquals(Integer.valueOf(640), ice.totalKm());
        assertEquals(Integer.valueOf(85), ice.fuelPercent());
        assertNull(ice.electricPercent());

        texts.put("car_oil", "620km");
        texts.put("car_electric", "165km");
        VehicleStatus subKm = pack.read(k -> texts.getOrDefault(k, ""), visible::contains, names -> null,
                novNow, ZONE, true);
        assertEquals(Integer.valueOf(165), subKm.electricKm());
        assertEquals(Integer.valueOf(620), subKm.fuelKm());

        // 4. Guest / unbound container ("ll_nocar") or placeholder vehicle name ("--") -> EMPTY
        visible.add("ll_nocar");
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, novNow, ZONE, true));
        visible.remove("ll_nocar");

        texts.put("car_name", "--");
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, novNow, ZONE, true));
    }

    @Test public void preservesTwoToneControlBadgesOnDayThemesWhileRecoloringMonochromeIcons() {
        // Chery *_off icon profile: ~85% semi-transparent white badge (A=180, RGB=255) + ~15% opaque black glyph (A=255, RGB=0)
        int[] cheryOffBadge = new int[100];
        Arrays.fill(cheryOffBadge, 0, 85, (180 << 24) | 0xFFFFFF);
        Arrays.fill(cheryOffBadge, 85, 100, (255 << 24) | 0x000000);
        assertNull(ControlIcons.targetInkRgb(cheryOffBadge, true));
        assertNull(ControlIcons.targetInkRgb(cheryOffBadge, false));

        // Monochrome white line-art on transparent background still adapts to dark ink on day themes
        int[] monoWhite = new int[100];
        Arrays.fill(monoWhite, 0, 25, (255 << 24) | 0xFFFFFF);
        assertEquals(Integer.valueOf(ControlIcons.DAY_INK_RGB), ControlIcons.targetInkRgb(monoWhite, true));
        assertNull(ControlIcons.targetInkRgb(monoWhite, false));

        // Monochrome dark line-art on transparent background still adapts to light ink on night themes
        int[] monoDark = new int[100];
        Arrays.fill(monoDark, 0, 25, (255 << 24) | 0x181818);
        assertEquals(Integer.valueOf(ControlIcons.NIGHT_INK_RGB), ControlIcons.targetInkRgb(monoDark, false));
        assertNull(ControlIcons.targetInkRgb(monoDark, true));
    }

    @Test public void supportsCheryMiHomeAndOppoVoiceIncludingEngineAndSunroof() throws Exception {
        BrandConfig chery = new BrandConfig(BrandPack.parse(cheryJson()));
        assertEquals(BrandConfig.CHERY_NAMESPACE, chery.namespace);
        assertTrue(MiHomeVoice.supported(chery.namespace));
        assertEquals(12, MiHomeVoice.commands(chery.namespace).length);

        MiHomeVoice miHome = new MiHomeVoice();
        var engine = miHome.parse(chery, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "1", 1000L, "CHERY_EXTERNAL:ENGINE", null, null));
        assertNotNull(engine);
        assertEquals(CarAction.ENGINE, engine.action());
        assertNull(engine.direction());
        assertEquals(ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL, ActionRouter.classifyVoice(engine, chery));

        var sunroof = miHome.parse(chery, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "2", 1000L, "CHERY_EXTERNAL:SUNROOF", null, null));
        assertNotNull(sunroof);
        assertEquals(CarAction.SUNROOF, sunroof.action());
        assertNull(sunroof.direction());
        assertEquals(ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL, ActionRouter.classifyVoice(sunroof, chery));

        var lock = miHome.parse(chery, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "3", 1000L, "CHERY_EXTERNAL:LOCK", null, null));
        assertNotNull(lock);
        assertEquals(CarAction.LOCK, lock.action());
        assertEquals(ControlDirection.LOCK, lock.direction());

        var unlock = miHome.parse(chery, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "4", 1000L, "CHERY_EXTERNAL:UNLOCK", null, null));
        assertNotNull(unlock);
        assertEquals(CarAction.LOCK, unlock.action());
        assertEquals(ControlDirection.UNLOCK, unlock.direction());

        assertNull(miHome.parse(chery, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "5", 1000L, "CHERY_EXTERNAL:SENTRY", null, null)));

        // Verify MiHomeCommandList resolves configured ENGINE and SUNROOF slots on Chery
        int cardId = 42;
        Map<CarAction, BrandAdapter.Control> controls = Map.of(
                CarAction.ENGINE, new BrandAdapter.Control(new BrandAdapter.Target(
                        BrandConfig.Brand.EXTERNAL, cardId, 1L, "car_action1", "fp1", "发动机", "",
                        ControlDirection.OPEN, null, 1000L), ""),
                CarAction.SUNROOF, new BrandAdapter.Control(new BrandAdapter.Target(
                        BrandConfig.Brand.EXTERNAL, cardId, 1L, "car_action2", "fp2", "天窗", "",
                        ControlDirection.CLOSE, null, 1000L), "")
        );
        MiHomeCommandList.Snapshot snapshot = MiHomeCommandList.read(
                chery, cardId, true, Set.of("car_action1", "car_action2"), controls);
        assertEquals(MiHomeCommandList.CardState.READABLE, snapshot.state());
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "CHERY_EXTERNAL:ENGINE".equals(r.code()) && "已配置".equals(r.status())));
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "CHERY_EXTERNAL:SUNROOF".equals(r.code()) && "已配置".equals(r.status())));

        // Quick Settings tiles evaluate ENGINE and SUNROOF switches accurately
        var engineTile = QuickSettingsTilePolicy.evaluate(CarAction.ENGINE, true, controls.get(CarAction.ENGINE));
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, engineTile.state());
        assertEquals("已关闭", engineTile.subtitle());
        var sunroofTile = QuickSettingsTilePolicy.evaluate(CarAction.SUNROOF, true, controls.get(CarAction.SUNROOF));
        assertEquals(QuickSettingsTilePolicy.TileState.ACTIVE, sunroofTile.state());
        assertEquals("已开启", sunroofTile.subtitle());

        var oppo = new OppoVoiceAdapter().parse(chery, new VoiceAdapter.Notice(
                OppoVoiceAdapter.PACKAGE, "6", 1000L, "CHERY_EXTERNAL:OPEN_CONFIRMATION", null, null));
        assertNotNull(oppo);
        assertEquals(ActionRouter.VoiceRoute.CONFIRMATION_PAGE, ActionRouter.classifyVoice(oppo, chery));
    }

    @Test public void foregroundLaunchFlagIsBackwardCompatibleWithV1AndDeclaredInV2() throws Exception {
        byte[] signed = Files.readAllBytes(brandPacksDir().resolve("chery-v1.brandpack"));
        BrandPack v1 = BrandPackStore.verified(signed);
        assertFalse(v1.controls().foregroundLaunch());

        BrandPack v2 = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("chery-v2.brandpack")));
        assertTrue(v2.controls().foregroundLaunch());
        assertTrue(BrandResourceCenter.deriveFeatures(v2).contains(ForegroundLaunchPolicy.FEATURE_TAG));

        JSONObject invalid = cheryJson();
        invalid.getJSONObject("controls").put("foregroundLaunch", "yes");
        try {
            BrandPack.parse(invalid);
            fail("Expected JSONException for non-boolean foregroundLaunch");
        } catch (org.json.JSONException expected) {
            assertTrue(expected.getMessage().contains("前台跳转"));
        }
    }
}
