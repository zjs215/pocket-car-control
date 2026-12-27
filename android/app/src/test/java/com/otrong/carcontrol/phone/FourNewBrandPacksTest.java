package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class FourNewBrandPacksTest {
    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static BrandPack verifySignedAndAssets(String slug, String expectedId, String expectedName,
                                                   String expectedPkg, String expectedProvider,
                                                   long expectedCode, boolean expectedForeground) throws Exception {
        return verifySignedAndAssets(slug, 1, expectedId, expectedName, expectedPkg, expectedProvider, expectedCode, expectedForeground);
    }

    private static BrandPack verifySignedAndAssets(String slug, int expectedVersion, String expectedId, String expectedName,
                                                   String expectedPkg, String expectedProvider,
                                                   long expectedCode, boolean expectedForeground) throws Exception {
        Path dir = brandPacks();
        String verDir = "v" + expectedVersion;
        byte[] icon = Files.readAllBytes(dir.resolve("assets/" + slug + "/" + verDir + "/icon.webp"));
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(icon);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        byte[] preview = Files.readAllBytes(dir.resolve("assets/" + slug + "/" + verDir + "/preview.webp"));
        assertEquals("image/webp", BrandIcons.header(preview).mimeType());

        Path signed = dir.resolve(slug + "-v" + expectedVersion + ".brandpack");
        assertTrue(Files.isRegularFile(signed));
        byte[] signedBytes = Files.readAllBytes(signed);
        String kid = new JSONObject(new String(signedBytes, StandardCharsets.UTF_8)).getString("kid");
        assertTrue(BrandPackStore.trustedKeyIds().contains(kid));

        BrandPack verified = BrandPackStore.verified(signedBytes);
        byte[] rawJson = Files.readAllBytes(dir.resolve(slug + ".json"));
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), verified.payloadSha256()),
                verified);
        assertEquals(expectedId, verified.id());
        assertEquals(expectedName, verified.name());
        assertEquals(expectedVersion, verified.version());
        assertEquals(203, verified.minPhoneVersionCode());
        assertEquals(expectedPkg, verified.packageName());
        assertEquals(expectedProvider, verified.provider());
        assertEquals(expectedCode, verified.officialVersion());
        assertEquals(expectedForeground, verified.controls().foregroundLaunch());
        assertEquals(verified.icon().sha256(), BrandIcons.sha256(icon));
        return verified;
    }

    @Test public void mercedesPackValidatesHostObservedTelemetryRelativeSyncRegexesAndVoice() throws Exception {
        BrandPack legacyV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("mercedes-v1.brandpack")));
        assertEquals(1, legacyV1.version());
        BrandPack pack = verifySignedAndAssets("mercedes", 2, "MERCEDES", "梅赛德斯-奔驰",
                "com.daimler.ris.mercedesme.cn.android",
                "com.daimler.mycar.screen.appwidget.MBLargeAppWidget", 3357L, true);
        BrandConfig config = new BrandConfig(pack);
        assertTrue(pack.matchesLayout("layout_app_widget_large_size"));
        assertFalse(pack.matchesLayout("layout_app_widget_medium_size"));
        assertFalse(pack.matchesLayout("layout_app_widget_small_size"));
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(config));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 22, 16, 30).atZone(zone).toInstant().toEpochMilli();

        Map<String, String> valid = Map.of(
                "app_widget_large_widget_tv_range", "350km",
                "app_widget_large_widget_tv_tank", "50%",
                "app_widget_large_tv_end_of_charge", "剩余 15 分钟");
        VehicleStatus reading = pack.read(key -> valid.getOrDefault(key, ""),
                Set.of("app_widget_large_rl_vehicle_status_group")::contains,
                bars -> null, now, zone, true);
        assertEquals(Integer.valueOf(350), reading.totalKm());
        assertEquals(Integer.valueOf(50), reading.electricPercent());
        assertEquals("剩余 15 分钟", reading.motion());
        assertEquals(now, reading.updatedAt());

        // Login prompt or bottom CTA visible -> EMPTY
        assertEquals(VehicleStatus.EMPTY, pack.read(key -> valid.getOrDefault(key, ""),
                Set.of("app_widget_large_rl_vehicle_status_group", "app_widget_large_tv_default_title")::contains,
                bars -> null, now, zone, true));
        assertEquals(VehicleStatus.EMPTY, pack.read(key -> valid.getOrDefault(key, ""),
                Set.of("app_widget_large_rl_vehicle_status_group", "app_widget_large_btn_bottom")::contains,
                bars -> null, now, zone, true));

        // Verify BrandPack relative vehicle-sync timestamp regexes (Chinese & English variants)
        JSONObject withWidgetTime = new JSONObject(new String(
                Files.readAllBytes(brandPacks().resolve("mercedes.json")), StandardCharsets.UTF_8));
        withWidgetTime.getJSONObject("fields").remove("timePolicy");
        withWidgetTime.getJSONObject("fields").put("time", "app_widget_large_tv_last_update");
        BrandPack timedPack = BrandPack.parse(withWidgetTime);
        for (String stamp : List.of("15 分钟以前从车辆上同步", "最近已从车辆上同步",
                "Updated from vehicle 15 minutes ago", "Vehicle updated 15 mins ago",
                "Recently updated from vehicle", "2 小时以前从车辆上同步", "1 天以前从车辆上同步")) {
            Map<String, String> sample = new HashMap<>(valid);
            sample.put("app_widget_large_tv_last_update", stamp);
            VehicleStatus parsed = timedPack.read(key -> sample.getOrDefault(key, ""),
                    Set.of("app_widget_large_rl_vehicle_status_group")::contains,
                    bars -> null, now, zone, true);
            assertTrue(stamp, parsed.updatedAt() > 0L);
        }

        Map<String, WidgetIcons.Match> icons = config.controls.icons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("remote_control_cn_lock_closed"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                icons.get("remote_control_cn_lock_open"));
        assertNull(icons.get("shortcut_vehicle_lock"));
        // MBLargeAppWidget YHA2-snap.json bottom 4 icon-only *_shadow deeplink buttons (p1..p4)
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("shortcut_vehicle_lock_shadow"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", null),
                icons.get("shortcut_windows_shadow"));
        WidgetIcons.Match flashShadow = icons.get("remote_control_flash_shadow");
        assertNotNull(flashShadow);
        assertEquals(CarAction.FIND, flashShadow.action());
        assertEquals("闪灯", flashShadow.variantLabel());
        WidgetIcons.Match hornShadow = icons.get("remote_control_horn_shadow");
        assertNotNull(hornShadow);
        assertEquals(CarAction.FIND, hornShadow.action());
        assertEquals("鸣笛", hornShadow.variantLabel());

        // Digest16 fallback matches all 4 real YHA2-snap.json fingerprints including distinct 闪灯 / 鸣笛 variant labels
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                WidgetIcons.matchMercedesLargeDigest16("0000000003e00ff00ff80c180ff00ff80ff80ff80ff80ff80ff807f000000000:0016320f13160600"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", null),
                WidgetIcons.matchMercedesLargeDigest16("000000000000000003fc07fe1ffe3ffe7ffe3ffe3ffe3ffe1ffe000000000000:0003192301010300"));
        WidgetIcons.Match digestFlash = WidgetIcons.matchMercedesLargeDigest16(
                "0000000000800df87ffc7dfe7fff7fff7fff7fff7fff7dfe7ffc78f000000000:0027636121276700");
        assertNotNull(digestFlash);
        assertEquals("闪灯", digestFlash.variantLabel());
        WidgetIcons.Match digestHorn = WidgetIcons.matchMercedesLargeDigest16(
                "000000000000000000008000e000ffffffffffffec06c7fe03fc000000000000:000080e0b1910000");
        assertNotNull(digestHorn);
        assertEquals("鸣笛", digestHorn.variantLabel());

        // Dual FIND slots (p3=闪灯 + p4=鸣笛) coexist side-by-side via companion action LI_LEFT -> canonical FIND
        Map<CarAction, BrandAdapter.Control> live = new java.util.LinkedHashMap<CarAction, BrandAdapter.Control>();
        CarAction p3Slot = GalaxyWidgets.resolveSlotAction(config, CarAction.FIND, null, "闪灯", live);
        assertEquals(CarAction.FIND, p3Slot);
        live.put(p3Slot, new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 7, 1L, "app_widget_large_iv_deeplink_p3", "fp3", "闪灯", "", null, null, 1L), "", "", "闪灯", null));
        CarAction p4Slot = GalaxyWidgets.resolveSlotAction(config, CarAction.FIND, null, "鸣笛", live);
        assertEquals(CarAction.LI_LEFT, p4Slot);
        assertEquals(CarAction.FIND, config.canonicalControlAction(p4Slot));

        // Pixel nearMatch / alphaMatch must replace the stored Match key when a lower-cost FIND variant wins
        int[] flashPixels = new int[48 * 48];
        int[] hornPixels = new int[48 * 48];
        for (int y = 8; y < 18; y++) {
            for (int x = 8; x < 40; x++) {
                flashPixels[y * 48 + x] = 0xffffffff;
            }
        }
        for (int y = 28; y < 40; y++) {
            for (int x = 14; x < 34; x++) {
                hornPixels[y * 48 + x] = 0xffffffff;
            }
        }
        List<Map.Entry<WidgetIcons.Match, int[]>> findRefs = java.util.Arrays.asList(
                new java.util.AbstractMap.SimpleImmutableEntry<WidgetIcons.Match, int[]>(flashShadow, flashPixels),
                new java.util.AbstractMap.SimpleImmutableEntry<WidgetIcons.Match, int[]>(hornShadow, hornPixels));
        WidgetIcons.Match wonNear = WidgetIcons.nearMatchForPixels(hornPixels, findRefs);
        assertNotNull(wonNear);
        assertEquals("鸣笛", wonNear.variantLabel());
        WidgetIcons.Match wonAlpha = WidgetIcons.alphaMatchForPixels(hornPixels, findRefs, false);
        assertNotNull(wonAlpha);
        assertEquals("鸣笛", wonAlpha.variantLabel());

        assertEquals("辅助加热", MiHomeVoice.commandLabel(config.namespace, MiHomeVoice.Command.HEAT));
        assertEquals(14, MiHomeVoice.commands(config.namespace).length);
    }

    @Test public void buickPackValidatesDualSplitLockGenericBluetoothKeyAndDedicatedUnlockVoice() throws Exception {
        BrandPack legacyV1 = BrandPackStore.verified(Files.readAllBytes(brandPacks().resolve("buick-v1.brandpack")));
        assertEquals(1, legacyV1.version());
        BrandPack pack = verifySignedAndAssets("buick", 2, "BUICK", "别克",
                "com.buick",
                "com.example.drive_link_widget.widget.MyWidgetProvider", 340L, false);
        BrandConfig config = new BrandConfig(pack);
        assertTrue(pack.matchesLayout("layout_widget"));
        assertFalse(pack.matchesLayout("layout_little_widget"));
        assertEquals(GenericKeyEligibility.LockMode.SEPARATE_BUTTONS, GenericKeyEligibility.lockMode(config));
        assertTrue(GenericKeyEligibility.supportsBrand(config));
        assertFalse(GenericKeyEligibility.blockedByForegroundLaunch(config, null));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 22, 18, 10).atZone(zone).toInstant().toEpochMilli();

        Map<String, String> ev = Map.of(
                "text_nickname", "我的爱车",
                "text_endurance", "550",
                "text_endurance_km", "km",
                "tv_charging", "80 %",
                "tv_car_condition", "车辆位置",
                "text_update_time", "18:00更新");
        VehicleStatus reading = pack.read(key -> ev.getOrDefault(key, ""),
                Set.of("main_widget")::contains, bars -> null, now, zone, true);
        assertEquals(Integer.valueOf(550), reading.totalKm());
        assertEquals(Integer.valueOf(80), reading.electricPercent());
        assertEquals("", reading.motion());

        for (String overlay : List.of("no_login_s", "no_bind_s", "ly_no_data", "text_no_bind")) {
            assertEquals(overlay, VehicleStatus.EMPTY, pack.read(key -> ev.getOrDefault(key, ""),
                    Set.of("main_widget", overlay)::contains, bars -> null, now, zone, true));
        }

        assertEquals("远程启动", MiHomeVoice.commandLabel(config.namespace, MiHomeVoice.Command.ENGINE));
        assertEquals(6, MiHomeVoice.commands(config.namespace).length);
        VoiceAdapter.Proposal unlockProposal = new MiHomeVoice().parse(config,
                new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "u", 60_000, config.namespace + ":UNLOCK", null, null));
        assertNotNull(unlockProposal);
        assertEquals(CarAction.UNLOCK, unlockProposal.action());
        assertNull(unlockProposal.direction());
    }

    @Test public void exeedPackValidatesFourByTwoAndFourByFourLayoutsLockPolarityAndTenActions() throws Exception {
        BrandPack pack = verifySignedAndAssets("exeed", "EXEED", "星途汽车",
                "com.chery.exeed",
                "com.lion.module_remote_car.view.page.appwidget.widget.MyWidgetProviderM", 1103L, true);
        BrandConfig config = new BrandConfig(pack);
        assertTrue(pack.matchesLayout("my_widget_layout_m"));
        assertTrue(pack.matchesLayout("my_widget_layout_l"));
        assertFalse(pack.matchesLayout("my_widget_layout_s"));
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(config));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 7, 3, 15, 30).atZone(zone).toInstant().toEpochMilli();

        Map<String, String> hybrid = Map.of(
                "car_name", "E03/长续航版",
                "car_number", "386",
                "car_unit", "km",
                "car_electric", "20%",
                "car_oil", "80%",
                "car_time", "07–03 15:22更新");
        VehicleStatus reading = pack.read(key -> hybrid.getOrDefault(key, ""),
                Set.of("ll_hascar")::contains, bars -> null, now, zone, true);
        assertEquals(Integer.valueOf(386), reading.totalKm());
        assertEquals(Integer.valueOf(20), reading.electricPercent());
        assertEquals(Integer.valueOf(80), reading.fuelPercent());

        assertEquals(VehicleStatus.EMPTY, pack.read(key -> hybrid.getOrDefault(key, ""),
                Set.of("ll_hascar", "ll_nocar")::contains, bars -> null, now, zone, true));

        Map<String, WidgetIcons.Match> icons = config.controls.icons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("vehical_popup_doorlock"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("control_lockcar_un"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                icons.get("vehical_popup_doorlock_un"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                icons.get("control_lockcar_on"));
        assertEquals(10, config.controls.actionLabels().size());
        assertEquals(21, MiHomeVoice.commands(config.namespace).length);
    }

    @Test public void nissanPackValidatesEvAndPhevTelemetryDualIconTextMatchingAndVoice() throws Exception {
        BrandPack pack = verifySignedAndAssets("nissan", "NISSAN", "东风日产",
                "com.szlanyou.nissaniov",
                "com.szlanyou.quickcontrol.widget.QuickControlWidget1", 124L, true);
        BrandConfig config = new BrandConfig(pack);
        assertTrue(pack.matchesLayout("quickcontrol_app_widget_1"));
        assertFalse(pack.matchesLayout("quickcontrol_app_widget_blank"));
        assertFalse(pack.matchesLayout("quickcontrol_app_widget_2"));
        assertFalse(pack.matchesLayout("quickcontrol_app_widget_3"));
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(config));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 28, 10, 20).atZone(zone).toInstant().toEpochMilli();

        Map<String, String> ev = Map.of(
                "textviewRange", "375",
                "textviewSoc", "80",
                "refreshTime", "12–28 10:15");
        VehicleStatus evReading = pack.read(key -> ev.getOrDefault(key, ""),
                Set.of("layoutRoot")::contains, bars -> null, now, zone, true);
        assertEquals(Integer.valueOf(375), evReading.totalKm());
        assertEquals(Integer.valueOf(80), evReading.electricPercent());
        assertEquals("", evReading.motion());

        Map<String, String> phev = Map.of(
                "textviewRange", "960",
                "textviewRangeEv", "135公里",
                "textviewRangeOil", "825公里",
                "textviewIssue", "车门未关",
                "refreshTime", "12-28 10:18");
        VehicleStatus phevReading = pack.read(key -> phev.getOrDefault(key, ""),
                Set.of("layoutRoot")::contains, bars -> null, now, zone, true);
        assertEquals(Integer.valueOf(960), phevReading.totalKm());
        assertEquals(Integer.valueOf(135), phevReading.electricKm());
        assertEquals(Integer.valueOf(825), phevReading.fuelKm());
        assertEquals("车门未关", phevReading.motion());

        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                config.controls.matchTextLabel("车门解锁"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                config.controls.matchTextLabel("车门上锁"));
        assertNull(config.controls.matchTextLabel("车锁"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", null),
                config.controls.matchTextLabel("空调"));
        assertNull(config.controls.matchTextLabel("车辆状态"));
        assertNull(config.controls.matchTextLabel("一键救援"));
        assertEquals(11, MiHomeVoice.commands(config.namespace).length);
    }
}
