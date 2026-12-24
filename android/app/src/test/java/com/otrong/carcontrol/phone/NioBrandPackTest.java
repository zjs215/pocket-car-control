package com.otrong.carcontrol.phone;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public final class NioBrandPackTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static JSONObject nioJson() throws Exception {
        return new JSONObject(new String(Files.readAllBytes(brandPacksDir().resolve("nio.json")), StandardCharsets.UTF_8));
    }

    @Test public void verifiesSignedNioPackDualIconSlotsAndStatefulControls() throws Exception {
        byte[] signed = Files.readAllBytes(brandPacksDir().resolve("nio-v2.brandpack"));
        assertEquals("50d365f3cdc03364",
                new JSONObject(new String(signed, StandardCharsets.UTF_8)).getString("kid"));
        BrandPack pack = BrandPackStore.verified(signed);
        byte[] rawJson = Files.readAllBytes(brandPacksDir().resolve("nio.json"));
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()),
                pack);
        assertTrue(pack.hasVerifiedPayload());
        assertEquals("NIO", pack.id());
        assertEquals("蔚来", pack.name());
        assertEquals(2, pack.version());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("nio/v2/icon.webp", pack.icon().path());
        assertEquals("6.11.1", pack.officialVersionName());
        assertEquals("cn.com.weilaihui3", pack.packageName());
        assertEquals("com.kcube.app.widget.AppWidgetProviderA", pack.provider());
        assertEquals(61101L, pack.officialVersion());
        assertEquals("c0a6c95c1f3ae60e8e20bec7574d110a62e602a194f48da57c0a60a6ceedb86d", pack.certificate());
        assertEquals("appwidget_layout_a", pack.layout());
        assertEquals("", pack.vehicleName());
        assertEquals("empty_tip_text", pack.login());
        assertEquals("tv_state_text_1", pack.electric());
        assertEquals("tv_state_text_2", pack.battery());
        assertEquals(List.of("pb_soc", "pb_soc_light", "pb_soc_dark", "pb_soc_w", "pb_soc_e"), pack.electricBars());
        assertEquals("tip_text_view_1", pack.charge());
        assertEquals("tip_text_view", pack.motion());
        assertEquals("chronometer_time", pack.time());

        var controls = pack.controls();
        assertNotNull(controls);
        assertTrue(controls.isIconButtons());
        assertTrue(controls.foregroundLaunch());
        assertTrue(controls.minutePrecision());
        assertEquals("widget_content_view", controls.vehicleContainer());
        assertEquals(List.of("ll_setting_group", "iv_setting"), controls.settingsViews());
        assertEquals("ll_setting_group", controls.settings());
        assertEquals(List.of("ll_refresh_container", "tip_view", "chronometer_time",
                "loading_bar", "loading_bar_light", "loading_bar_dark"), controls.refreshViews());
        assertEquals(List.of("tv_loading", "loading_bar", "loading_bar_light", "loading_bar_dark"), controls.loading());

        assertEquals(4, controls.slots().size());
        for (int i = 0; i < 4; i++) {
            BrandConfig.Slot slot = controls.slots().get(i);
            assertEquals("id_cmd_btn_c_" + i, slot.container());
            assertEquals("id_cmd_btn_" + i, slot.icon());
            assertEquals("id_cmd_btn_on_" + i, slot.activeIcon());
        }

        BrandConfig config = new BrandConfig(pack);
        assertEquals(BrandConfig.NIO_NAMESPACE, config.namespace);
        assertEquals(List.of("ll_setting_group", "iv_setting"), config.settingsViews);
        assertFalse(config.requiresSecondTap(CarAction.LOCK));
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(config));
        assertFalse(GenericKeyEligibility.supportsBrand(config));
        assertTrue(GenericKeyEligibility.blockedByForegroundLaunch(config, null));

        BrandPack packV1 = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("nio-v1.brandpack")));
        assertEquals(1, packV1.version());
        assertFalse(packV1.controls().foregroundLaunch());
        assertEquals(BrandResourceCenter.ImportOperation.UPDATE_CURRENT_BRAND,
                BrandResourceCenter.classifyOperation(pack, false, packV1, true, "NIO").operation());
        assertEquals(BrandResourceCenter.ImportOperation.UPDATE_OTHER_BRAND,
                BrandResourceCenter.classifyOperation(pack, false, packV1, true, "GALAXY").operation());

        var icons = controls.icons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("lock_close_36"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                icons.get("lock_open_36"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
                icons.get("air_conditioner_close_36"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
                icons.get("air_conditioner_36"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE),
                icons.get("air_conditioner_open_36"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN),
                icons.get("trunk_close_36"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE),
                icons.get("trunk_open_36"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN),
                icons.get("car_window_close"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.CLOSE),
                icons.get("car_window_open"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null),
                icons.get("find_car_close_36"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null),
                icons.get("find_car_open_36"));
        assertEquals(new WidgetIcons.Match(CarAction.DEFROST, "", ControlDirection.OPEN),
                icons.get("car_defrost_off"));
        assertEquals(new WidgetIcons.Match(CarAction.DEFROST, "", ControlDirection.CLOSE),
                icons.get("car_defrost_on"));

        for (String excluded : List.of("car_nbs", "car_defender_off", "car_defender_on", "vehicle_prepare", "add", "delete")) {
            assertFalse("Entrance or unmapped action must not be registered: " + excluded, icons.containsKey(excluded));
        }

        // Reject unlock/lock keys on non-LOCK actions and duplicate activeIcon names
        JSONObject badLockOnClimate = nioJson();
        JSONObject climateEntry = badLockOnClimate.getJSONObject("controls").getJSONArray("actions").getJSONObject(1);
        climateEntry.remove("open");
        climateEntry.remove("close");
        climateEntry.put("unlock", new org.json.JSONArray().put("air_conditioner_close_36"));
        assertThrows(JSONException.class, () -> BrandPack.parse(badLockOnClimate));

        JSONObject dupActiveIcon = nioJson();
        dupActiveIcon.getJSONObject("controls").getJSONArray("slots").getJSONObject(1)
                .put("activeIcon", "id_cmd_btn_0");
        assertThrows(JSONException.class, () -> BrandPack.parse(dupActiveIcon));
    }

    @Test public void readsElectricTelemetryLocalizedAndRelativeTimestampsAndRejectsGuestOrPlaceholders() throws Exception {
        BrandPack pack = BrandPack.parse(nioJson());
        long now = LocalDateTime.of(2026, 12, 17, 16, 30, 25).atZone(ZONE).toInstant().toEpochMilli();

        Map<String, String> texts = new HashMap<>();
        Set<String> visible = new HashSet<>(List.of("widget_content_view"));
        Map<String, Integer> bars = new HashMap<>();
        texts.put("tv_state_text_1", "508km");
        texts.put("tv_state_text_2", "80%");
        texts.put("tip_text_view", "车门已上锁");
        texts.put("tip_text_view_1", "未插枪");
        texts.put("chronometer_time", "更新于 16:28");
        bars.put("pb_soc", 80);

        VehicleStatus cnStatus = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> firstBar(bars, names), now, ZONE, true);
        assertNull(cnStatus.totalKm());
        assertEquals(Integer.valueOf(508), cnStatus.electricKm());
        assertEquals(Integer.valueOf(80), cnStatus.electricPercent());
        assertNull(cnStatus.fuelKm());
        assertEquals("车门已上锁 · 未插枪", cnStatus.motion());
        assertEquals(LocalDateTime.of(2026, 12, 17, 16, 28, 0).atZone(ZONE).toInstant().toEpochMilli(),
                cnStatus.updatedAt());

        // English "Updated on HH:mm" and progress-bar fallback when battery text is hidden
        texts.put("tv_state_text_2", "--");
        texts.put("chronometer_time", "Updated on 16:29");
        bars.put("pb_soc_dark", 76);
        bars.remove("pb_soc");
        VehicleStatus enStatus = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> firstBar(bars, names), now, ZONE, true);
        assertEquals(Integer.valueOf(508), enStatus.electricKm());
        assertEquals(Integer.valueOf(76), enStatus.electricPercent());
        assertEquals(LocalDateTime.of(2026, 12, 17, 16, 29, 0).atZone(ZONE).toInstant().toEpochMilli(),
                enStatus.updatedAt());

        // Relative timestamps: "更新于刚刚", "更新于 5 分钟前", "更新于昨天 23:45"
        texts.put("chronometer_time", "更新于刚刚");
        VehicleStatus justNow = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> firstBar(bars, names), now, ZONE, true);
        assertEquals(now, justNow.updatedAt());

        texts.put("chronometer_time", "更新于 5 分钟前");
        VehicleStatus fiveMins = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> firstBar(bars, names), now, ZONE, true);
        assertEquals(now - 5 * 60_000L, fiveMins.updatedAt());

        texts.put("chronometer_time", "更新于昨天 23:45");
        VehicleStatus yesterday = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> firstBar(bars, names), now, ZONE, true);
        assertEquals(LocalDateTime.of(2026, 12, 16, 23, 45, 0).atZone(ZONE).toInstant().toEpochMilli(),
                yesterday.updatedAt());

        // Placeholder-only card ("--" with no bar) and guest state ("empty_tip_text" visible) must return EMPTY
        texts.put("tv_state_text_1", "--");
        texts.put("tv_state_text_2", "--");
        bars.clear();
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> firstBar(bars, names), now, ZONE, true));

        texts.put("tv_state_text_1", "508km");
        texts.put("tv_state_text_2", "80%");
        visible.add("empty_tip_text");
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> firstBar(bars, names), now, ZONE, true));
    }

    @Test public void alphaSilhouetteMatchingHandlesNightTintActiveFanDisambiguationAndRejectsUnknownShapes() throws Exception {
        var lockClosed = new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK);
        var lockOpen = new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK);
        var climateOff = new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN);
        var climateOn = new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE);

        int[] closedPixels = syntheticShape(10, 14, 38, 40, 0xff050b27);
        int[] openPixels = syntheticShape(8, 4, 26, 36, 0xff00bebe);
        int[] fanOffPixels = syntheticRing(24, 24, 15, 5, 0xff050b27);
        int[] fanOnPixels = syntheticRing(24, 24, 15, 5, 0xff00bebe); // identical silhouette to fanOff!

        List<Map.Entry<WidgetIcons.Match, int[]>> catalog = new ArrayList<>();
        catalog.add(Map.entry(lockClosed, closedPixels));
        catalog.add(Map.entry(lockOpen, openPixels));
        catalog.add(Map.entry(climateOff, fanOffPixels));
        catalog.add(Map.entry(climateOn, fanOnPixels));

        // Night-tinted closed lock (#f5f6f7) matches lockClosed -> UNLOCK
        int[] nightClosedLock = syntheticShape(10, 14, 38, 40, 0xfff5f6f7);
        assertEquals(lockClosed, WidgetIcons.alphaMatchForPixels(nightClosedLock, catalog, false));

        // Identical fan silhouette disambiguates by inactive slot (OPEN) vs active slot (CLOSE)
        int[] nightFan = syntheticRing(24, 24, 15, 5, 0xfff5f6f7);
        assertEquals(climateOff, WidgetIcons.alphaMatchForPixels(nightFan, catalog, false));
        assertEquals(climateOn, WidgetIcons.alphaMatchForPixels(nightFan, catalog, true));

        // Unmapped icon shape (e.g. NBS straight summon) and blank/solid frames must return null
        int[] unmapped = syntheticShape(2, 2, 12, 46, 0xfff5f6f7);
        assertNull(WidgetIcons.alphaMatchForPixels(unmapped, catalog, false));
        assertNull(WidgetIcons.alphaMatchForPixels(new int[48 * 48], catalog, false));
        int[] solid = new int[48 * 48];
        java.util.Arrays.fill(solid, 0xffffffff);
        assertNull(WidgetIcons.alphaMatchForPixels(solid, catalog, false));

        // Thin-stroke lock vs unlock pair (e.g. Hajirui 24dp 1.8dp-stroke padlocks where only the right
        // shackle leg differs by ~25 pixels -> average alpha gap ~2.74 < 5.0) must separate cleanly
        // when vector silhouette is exact, while still rejecting ambiguous noisy shapes.
        var tapLock = new WidgetIcons.Match(CarAction.LOCK, "", ControlDirection.LOCK);
        var tapUnlock = new WidgetIcons.Match(CarAction.UNLOCK, "", null);
        int[] thinClosedRef = thinPadlock(true, 0xffffffff);
        int[] thinOpenRef = thinPadlock(false, 0xffffffff);
        List<Map.Entry<WidgetIcons.Match, int[]>> thinCatalog = List.of(
                Map.entry(tapLock, thinClosedRef),
                Map.entry(tapUnlock, thinOpenRef)
        );
        int[] tintedBlueLock = thinPadlock(true, 0xff3e61e3);
        int[] tintedGreyUnlock = thinPadlock(false, 0xff6e7178);
        assertEquals(tapLock, WidgetIcons.alphaMatchForPixels(tintedBlueLock, thinCatalog, false));
        assertEquals(tapUnlock, WidgetIcons.alphaMatchForPixels(tintedGreyUnlock, thinCatalog, false));

        // Parse stateless single-tap icon_buttons actions (trunk + switch actions without open/close)
        BrandPack nioPack = BrandPack.parse(nioJson());
        assertFalse(nioPack.controls().isStatelessTap(CarAction.LOCK));
        assertFalse(nioPack.controls().isStatelessTap(CarAction.TRUNK));
        assertFalse(nioPack.controls().isStatelessTap(CarAction.DEFROST));
        assertTrue(nioPack.controls().isStatelessTap(CarAction.FIND));

        JSONObject statelessJson = new JSONObject(nioJson().toString());
        org.json.JSONArray statelessActions = new org.json.JSONArray()
                .put(new JSONObject().put("id", "lock").put("label", "锁车").put("direction", "lock")
                        .put("tap", new org.json.JSONArray().put("ic_lock")))
                .put(new JSONObject().put("id", "unlock").put("label", "解锁")
                        .put("tap", new org.json.JSONArray().put("ic_unlock")))
                .put(new JSONObject().put("id", "climate_toggle").put("label", "空调")
                        .put("tap", new org.json.JSONArray().put("ic_climate")))
                .put(new JSONObject().put("id", "trunk").put("label", "尾门")
                        .put("tap", new org.json.JSONArray().put("ic_trunk")))
                .put(new JSONObject().put("id", "defrost").put("label", "前除霜")
                        .put("tap", new org.json.JSONArray().put("ic_defrost")))
                .put(new JSONObject().put("id", "sentry").put("label", "哨兵")
                        .put("tap", new org.json.JSONArray().put("ic_sentinel")))
                .put(new JSONObject().put("id", "sunroof").put("label", "天窗")
                        .put("tap", new org.json.JSONArray().put("ic_sunroof")))
                .put(new JSONObject().put("id", "engine").put("label", "远程启动")
                        .put("tap", new org.json.JSONArray().put("ic_engine")))
                .put(new JSONObject().put("id", "li_wheel").put("label", "方向盘加热")
                        .put("tap", new org.json.JSONArray().put("ic_steering")));
        statelessJson.getJSONObject("controls").put("actions", statelessActions);
        BrandPack statelessPack = BrandPack.parse(statelessJson);
        assertFalse(statelessPack.controls().isStatelessTap(CarAction.LOCK));
        for (CarAction stateless : List.of(CarAction.UNLOCK, CarAction.CLIMATE_TOGGLE, CarAction.TRUNK,
                CarAction.DEFROST, CarAction.SENTRY, CarAction.SUNROOF, CarAction.ENGINE, CarAction.LI_WHEEL)) {
            assertTrue("Expected stateless tap for " + stateless, statelessPack.controls().isStatelessTap(stateless));
        }
    }

    @Test public void supportsNioMiHomeAndOppoVoiceCommands() throws Exception {
        BrandConfig nio = new BrandConfig(BrandPack.parse(nioJson()));
        assertTrue(BrandConfig.knownVoiceNamespace(nio.namespace));
        assertTrue(MiHomeVoice.supported(nio.namespace));
        assertEquals(11, MiHomeVoice.commands(nio.namespace).length);

        MiHomeVoice miHome = new MiHomeVoice();
        var lock = miHome.parse(nio, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "1", 1000L, "NIO_EXTERNAL:LOCK", null, null));
        assertNotNull(lock);
        assertEquals(CarAction.LOCK, lock.action());
        assertEquals(ControlDirection.LOCK, lock.direction());

        var unlock = miHome.parse(nio, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "2", 1000L, "NIO_EXTERNAL:UNLOCK", null, null));
        assertNotNull(unlock);
        assertEquals(CarAction.LOCK, unlock.action());
        assertEquals(ControlDirection.UNLOCK, unlock.direction());

        var lockToggle = miHome.parse(nio, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "3", 1000L, "NIO_EXTERNAL:LOCK_TOGGLE", null, null));
        assertNotNull(lockToggle);
        assertEquals(CarAction.LOCK, lockToggle.action());
        assertNull(lockToggle.direction());

        var windowOpen = miHome.parse(nio, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "4", 1000L, "NIO_EXTERNAL:WINDOW_OPEN", null, null));
        assertNotNull(windowOpen);
        assertEquals(CarAction.WINDOW_OPEN, windowOpen.action());
        assertEquals(ControlDirection.OPEN, windowOpen.direction());

        var windowClose = miHome.parse(nio, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "5", 1000L, "NIO_EXTERNAL:WINDOW_CLOSE", null, null));
        assertNotNull(windowClose);
        assertEquals(CarAction.WINDOW_OPEN, windowClose.action());
        assertEquals(ControlDirection.CLOSE, windowClose.direction());

        var defrost = miHome.parse(nio, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "6", 1000L, "NIO_EXTERNAL:DEFROST", null, null));
        assertNotNull(defrost);
        assertEquals(CarAction.DEFROST, defrost.action());
        assertEquals(ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL, ActionRouter.classifyVoice(defrost, nio));

        var oppo = new OppoVoiceAdapter().parse(nio,
                new VoiceAdapter.Notice(OppoVoiceAdapter.PACKAGE, "7", 1000L, "NIO_EXTERNAL:OPEN_CONFIRMATION", null, null));
        assertNotNull(oppo);
        assertEquals(ActionRouter.VoiceRoute.CONFIRMATION_PAGE, ActionRouter.classifyVoice(oppo, nio));
    }

    private static Integer firstBar(Map<String, Integer> bars, List<String> names) {
        for (String name : names) {
            if (bars.containsKey(name)) return bars.get(name);
        }
        return null;
    }

    private static int[] syntheticShape(int x0, int y0, int x1, int y1, int argb) {
        int[] out = new int[48 * 48];
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) out[y * 48 + x] = argb;
        }
        return out;
    }

    private static int[] syntheticRing(int cx, int cy, int outerR, int innerR, int argb) {
        int[] out = new int[48 * 48];
        for (int y = 0; y < 48; y++) {
            for (int x = 0; x < 48; x++) {
                int d2 = (x - cx) * (x - cx) + (y - cy) * (y - cy);
                if (d2 <= outerR * outerR && d2 >= innerR * innerR) out[y * 48 + x] = argb;
            }
        }
        return out;
    }

    private static int[] thinPadlock(boolean closedRightShackle, int argb) {
        int[] out = new int[48 * 48];
        // 2px thin padlock body outline (x: 10..37, y: 21..40) -> ~212 px
        for (int x = 10; x <= 37; x++) {
            out[21 * 48 + x] = argb;
            out[22 * 48 + x] = argb;
            out[39 * 48 + x] = argb;
            out[40 * 48 + x] = argb;
        }
        for (int y = 21; y <= 40; y++) {
            out[y * 48 + 10] = argb;
            out[y * 48 + 11] = argb;
            out[y * 48 + 36] = argb;
            out[y * 48 + 37] = argb;
        }
        // Top shackle arch + left leg (y: 12..20)
        for (int x = 16; x <= 31; x++) {
            out[12 * 48 + x] = argb;
            out[13 * 48 + x] = argb;
        }
        for (int y = 14; y <= 20; y++) {
            out[y * 48 + 16] = argb;
            out[y * 48 + 17] = argb;
        }
        // Right leg differs by 25 non-overlapping pixels -> 25 * 255 / 2304 = 2.767 average alpha gap (< 5.0, >= 2.5)
        if (closedRightShackle) {
            for (int y = 14; y <= 20; y++) {
                out[y * 48 + 29] = argb;
                out[y * 48 + 30] = argb;
                out[y * 48 + 31] = argb;
            }
            for (int y = 23; y <= 24; y++) {
                out[y * 48 + 30] = argb;
                out[y * 48 + 31] = argb;
            }
        }
        return out;
    }
}
