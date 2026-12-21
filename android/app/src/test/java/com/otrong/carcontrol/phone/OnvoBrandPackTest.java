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

public final class OnvoBrandPackTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static JSONObject onvoJson() throws Exception {
        return new JSONObject(new String(Files.readAllBytes(brandPacksDir().resolve("onvo.json")), StandardCharsets.UTF_8));
    }

    @Test public void verifiesSignedOnvoPackDualIconSlotsAndSentryMapping() throws Exception {
        byte[] signed = Files.readAllBytes(brandPacksDir().resolve("onvo-v1.brandpack"));
        BrandPack pack = BrandPackStore.verified(signed);
        assertTrue(pack.hasVerifiedPayload());
        assertEquals("ONVO", pack.id());
        assertEquals("乐道", pack.name());
        assertEquals(1, pack.version());
        assertEquals(180, pack.minPhoneVersionCode());
        assertEquals("2.11.1", pack.officialVersionName());
        assertEquals("com.nio.alps", pack.packageName());
        assertEquals("com.nio.rb.app.widget.RbAppWidgetProvider2x4", pack.provider());
        assertEquals(21101L, pack.officialVersion());
        assertEquals("6bc59b73394f7271b92ce3116723179283abdc393b2daa4878775abefd117cd9", pack.certificate());
        assertEquals("rb_aw_widget_layout_2x4", pack.layout());
        assertEquals("", pack.vehicleName());
        assertEquals("none_vehicle_view", pack.login());
        assertEquals("tv_state_remain_range", pack.electric());
        assertEquals("tv_state_soc_percent", pack.battery());
        assertTrue(pack.electricBars().isEmpty());
        assertEquals("tip_text_view_1", pack.charge());
        assertEquals("tip_text_view", pack.motion());
        assertEquals("chronometer_time", pack.time());

        var controls = pack.controls();
        assertNotNull(controls);
        assertTrue(controls.isIconButtons());
        assertTrue(controls.minutePrecision());
        assertEquals("widget_content_view", controls.vehicleContainer());
        assertEquals(List.of("ll_setting_group", "iv_setting_icon"), controls.settingsViews());
        assertEquals(List.of("ll_refresh_container", "tip_view", "chronometer_time", "loading_bar"),
                controls.refreshViews());
        assertEquals(List.of("loading_bar"), controls.loading());

        assertEquals(4, controls.slots().size());
        for (int i = 0; i < 4; i++) {
            BrandConfig.Slot slot = controls.slots().get(i);
            assertEquals("id_cmd_btn_c_" + i, slot.container());
            assertEquals("id_cmd_btn_" + i, slot.icon());
            assertEquals("id_cmd_btn_on_" + i, slot.activeIcon());
        }

        BrandConfig config = new BrandConfig(pack);
        assertEquals(BrandConfig.ONVO_NAMESPACE, config.namespace);
        assertFalse(config.requiresSecondTap(CarAction.LOCK));

        var icons = controls.icons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("lock_close_36"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                icons.get("lock_open_36"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
                icons.get("air_conditioner_close_36"));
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
        assertEquals(new WidgetIcons.Match(CarAction.SENTRY, "", ControlDirection.OPEN),
                icons.get("car_defender_off"));
        assertEquals(new WidgetIcons.Match(CarAction.SENTRY, "", ControlDirection.OPEN),
                icons.get("guardmode_s"));
        assertEquals(new WidgetIcons.Match(CarAction.SENTRY, "", ControlDirection.CLOSE),
                icons.get("car_defender_on"));

        for (String excluded : List.of("car_nbs", "prepare_car", "vehicle_prepare", "add", "delete")) {
            assertFalse("Entrance or unmapped action must not be registered: " + excluded, icons.containsKey(excluded));
        }
    }

    @Test public void readsCltcRangeSocPercentTrailingUpdateTimestampsAndBlocksGuestOrUnsupported() throws Exception {
        BrandPack pack = BrandPack.parse(onvoJson());
        long now = LocalDateTime.of(2026, 12, 17, 16, 35, 0).atZone(ZONE).toInstant().toEpochMilli();

        Map<String, String> texts = new HashMap<>();
        Set<String> visible = new HashSet<>(List.of("widget_content_view"));
        texts.put("tv_state_remain_range", "205 Km");
        texts.put("tv_state_soc_percent", "50%");
        texts.put("tip_text_view", "车门已上锁");
        texts.put("tip_text_view_1", "车辆守卫已开启");
        texts.put("chronometer_time", "16:32 更新");

        VehicleStatus status = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, now, ZONE, true);
        assertNull(status.totalKm());
        assertEquals(Integer.valueOf(205), status.electricKm());
        assertEquals(Integer.valueOf(50), status.electricPercent());
        assertNull(status.fuelKm());
        assertEquals("车门已上锁 · 车辆守卫已开启", status.motion());
        assertEquals(LocalDateTime.of(2026, 12, 17, 16, 32, 0).atZone(ZONE).toInstant().toEpochMilli(),
                status.updatedAt());

        // Unsupported vehicle prompt or guest empty view must return EMPTY
        texts.put("tip_text_view", "当前车辆不支持");
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, now, ZONE, true));

        texts.put("tip_text_view", "车门已上锁");
        visible.add("none_vehicle_view");
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, now, ZONE, true));
    }

    @Test public void accepts24HourAndMidnightWidgetTimestampsOn12HourSystemClockWithGuardMode() throws Exception {
        BrandPack pack = BrandPack.parse(onvoJson());
        Set<String> visible = Set.of("widget_content_view");

        // Exact user scenario: phone in 12-hour mode (1:32 PM -> clock24=false), ONVO widget shows
        // "254", "64%", "守卫模式已开启", "13:28更新" (24-hour format without space)
        long afternoonNow = LocalDateTime.of(2026, 12, 21, 13, 32, 0).atZone(ZONE).toInstant().toEpochMilli();
        Map<String, String> texts = new HashMap<>();
        texts.put("tv_state_remain_range", "254");
        texts.put("tv_state_soc_percent", "64%");
        texts.put("tip_text_view", "守卫模式已开启");
        texts.put("chronometer_time", "13:28更新");

        VehicleStatus afternoon = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, afternoonNow, ZONE, false);
        assertEquals(Integer.valueOf(254), afternoon.electricKm());
        assertEquals(Integer.valueOf(64), afternoon.electricPercent());
        assertEquals("守卫模式已开启", afternoon.motion());
        assertEquals(LocalDateTime.of(2026, 12, 21, 13, 28, 0).atZone(ZONE).toInstant().toEpochMilli(),
                afternoon.updatedAt());
        assertEquals("", pack.diagnoseEmpty(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, afternoonNow, ZONE, false));

        // Midnight 00:12更新 on 12-hour system clock
        long midnightNow = LocalDateTime.of(2026, 12, 21, 0, 15, 0).atZone(ZONE).toInstant().toEpochMilli();
        texts.put("chronometer_time", "00:12更新");
        VehicleStatus midnight = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, midnightNow, ZONE, false);
        assertEquals(LocalDateTime.of(2026, 12, 21, 0, 12, 0).atZone(ZONE).toInstant().toEpochMilli(),
                midnight.updatedAt());

        // Cross-midnight 23:55更新 read at 00:05 rolls back to previous day instead of failing as future
        long afterMidnight = LocalDateTime.of(2026, 12, 21, 0, 5, 0).atZone(ZONE).toInstant().toEpochMilli();
        texts.put("chronometer_time", "23:55更新");
        VehicleStatus crossMidnight = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, afterMidnight, ZONE, false);
        assertEquals(LocalDateTime.of(2026, 12, 20, 23, 55, 0).atZone(ZONE).toInstant().toEpochMilli(),
                crossMidnight.updatedAt());

        // True 12-hour TextClock widget ("1:28" at 13:32 PM, or "1:50" at 13:20 PM -> 01:50 AM) still folds accurately
        texts.put("chronometer_time", "1:28");
        VehicleStatus foldedPm = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, afternoonNow, ZONE, false);
        assertEquals(LocalDateTime.of(2026, 12, 21, 13, 28, 0).atZone(ZONE).toInstant().toEpochMilli(),
                foldedPm.updatedAt());

        long earlyPm = LocalDateTime.of(2026, 12, 21, 13, 20, 0).atZone(ZONE).toInstant().toEpochMilli();
        texts.put("chronometer_time", "1:50");
        VehicleStatus foldedAm = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, earlyPm, ZONE, false);
        assertEquals(LocalDateTime.of(2026, 12, 21, 1, 50, 0).atZone(ZONE).toInstant().toEpochMilli(),
                foldedAm.updatedAt());

        // Explicit 12-hour period ("下午 1:28 更新") and out-of-range hour ("25:00")
        texts.put("chronometer_time", "下午 1:28 更新");
        VehicleStatus explicitPm = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, afternoonNow, ZONE, false);
        assertEquals(LocalDateTime.of(2026, 12, 21, 13, 28, 0).atZone(ZONE).toInstant().toEpochMilli(),
                explicitPm.updatedAt());

        texts.put("chronometer_time", "25:00更新");
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, afternoonNow, ZONE, false));
    }

    @Test public void supportsOnvoMiHomeAndOppoVoiceCommandsIncludingSentry() throws Exception {
        BrandConfig onvo = new BrandConfig(BrandPack.parse(onvoJson()));
        assertTrue(BrandConfig.knownVoiceNamespace(onvo.namespace));
        assertTrue(MiHomeVoice.supported(onvo.namespace));
        assertEquals(11, MiHomeVoice.commands(onvo.namespace).length);

        MiHomeVoice miHome = new MiHomeVoice();
        var sentry = miHome.parse(onvo, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "1", 1000L, "ONVO_EXTERNAL:SENTRY", null, null));
        assertNotNull(sentry);
        assertEquals(CarAction.SENTRY, sentry.action());
        assertNull(sentry.direction());

        var lock = miHome.parse(onvo, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "2", 1000L, "ONVO_EXTERNAL:LOCK", null, null));
        assertNotNull(lock);
        assertEquals(CarAction.LOCK, lock.action());
        assertEquals(ControlDirection.LOCK, lock.direction());

        // DEFROST is NIO-specific and must not trigger on ONVO
        assertNull(miHome.parse(onvo, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "3", 1000L, "ONVO_EXTERNAL:DEFROST", null, null)));
        assertNull(miHome.parse(onvo, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "4", 1000L, "NIO_EXTERNAL:LOCK", null, null)));

        OppoVoiceAdapter oppo = new OppoVoiceAdapter();
        var page = oppo.parse(onvo, new VoiceAdapter.Notice(OppoVoiceAdapter.PACKAGE, "5", 1000L, "ONVO_EXTERNAL:OPEN_CONFIRMATION", null, null));
        assertNotNull(page);
        assertEquals(ActionRouter.VoiceRoute.CONFIRMATION_PAGE, ActionRouter.classifyVoice(page, onvo));
    }
}
