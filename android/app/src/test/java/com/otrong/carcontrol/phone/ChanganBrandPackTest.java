package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.*;

public final class ChanganBrandPackTest {
    @Test public void signedReleasePacksUseTheirOwnConfirmationPolicies() throws Exception {
        Path dir = List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
        for (String file : List.of("lixiang", "deepal-v2", "changan")) {
            var pack = BrandPackStore.verified(Files.readAllBytes(dir.resolve(file + ".brandpack")));
            var config = new BrandConfig(pack);
            assertTrue(config.externalControl());
            assertEquals(file.equals("lixiang"), config.requiresSecondTap(CarAction.LOCK));
            assertEquals(!file.equals("deepal-v2"), config.controls != null);
            if (file.equals("deepal-v2")) assertEquals(2, pack.version());
        }
    }

    private static JSONObject changan() throws Exception {
        for (String name : List.of("../../brand-packs/changan.json", "../brand-packs/changan.json", "brand-packs/changan.json")) {
            Path path = Path.of(name);
            if (Files.exists(path))
                return new JSONObject(new String(Files.readAllBytes(path), StandardCharsets.UTF_8));
        }
        throw new AssertionError("brand-packs/changan.json not found");
    }

    @Test public void parsesChanganIconButtonsPackWithoutGuessingDisabledButtons() throws Exception {
        BrandPack pack = BrandPack.parse(changan());
        assertEquals("CHANGAN", pack.id());
        assertEquals("长安引力域", pack.name());
        assertEquals("com.changan.uni", pack.packageName());
        assertEquals("com.changan.uni.widget.CarWidget4x2", pack.provider());
        assertEquals(321, pack.officialVersion());
        assertEquals("widget_trad_car_4x2", pack.layout());
        assertEquals("tv_car_name", pack.vehicleName());
        assertEquals("layout_no_login", pack.login());
        assertEquals("tv_remaining_distance", pack.electric());
        assertEquals("tv_power_percent", pack.battery());
        assertEquals("tv_remaining_fuel", pack.fuel());
        assertEquals("widget_tv_control_state", pack.charge());
        assertEquals("widget_tv_state", pack.motion());
        assertEquals("tv_update", pack.time());
        assertNull(pack.owner());
        var controls = pack.controls();
        assertEquals(4, pack.version());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("icon_buttons", controls.profile());
        assertFalse(controls.foregroundLaunch());
        assertTrue(controls.isIconButtons());
        assertFalse(controls.isLiAuto());
        assertTrue(controls.minutePrecision());
        assertTrue(controls.loading().contains("widget_anim_refresh"));
        assertEquals("widget_bt_refresh", controls.refresh());
        assertEquals("layout_content", controls.vehicleContainer());
        assertEquals("widget_icon_", controls.iconPrefix());
        assertEquals("", controls.prompt());
        assertEquals(List.of("widget_bt1_container", "widget_bt2_container", "widget_bt3_container", "widget_bt4_container"),
                new BrandConfig(pack).slots);
        assertEquals("闭锁", controls.actionLabels().get(CarAction.LOCK));
        assertEquals("解锁", controls.actionLabels().get(CarAction.UNLOCK));
        assertEquals("空调", controls.actionLabels().get(CarAction.CLIMATE_TOGGLE));
        assertEquals("寻车/鸣笛", controls.actionLabels().get(CarAction.FIND));
        assertEquals(CarAction.LOCK, controls.icons().get("lock").action());
        assertEquals(ControlDirection.LOCK, controls.icons().get("lock").direction());
        assertEquals(CarAction.LOCK, controls.icons().get("lock_sel").action());
        assertEquals(ControlDirection.LOCK, controls.icons().get("lock_sel").direction());
        assertEquals(CarAction.UNLOCK, controls.icons().get("unlock").action());
        assertNull(controls.icons().get("unlock").direction());
        assertEquals(CarAction.UNLOCK, controls.icons().get("unlock_sel").action());
        assertEquals(CarAction.CLIMATE_TOGGLE, controls.icons().get("air").action());
        assertEquals(CarAction.FIND, controls.icons().get("find_car").action());
        assertEquals(CarAction.FIND, controls.icons().get("find_car_sel").action());
        for (String disabled : List.of("lock_dis", "unlock_dis", "air_dis", "find_car_dis")) {
            assertFalse(disabled, controls.icons().containsKey(disabled));
        }
        BrandConfig config = new BrandConfig(pack);
        assertTrue(config.external());
        assertFalse(config.readOnly());
        assertEquals(List.of("widget_bt_refresh"), config.refreshViews);
        assertEquals(List.of("widget_anim_refresh"), config.loading);
        assertEquals(controls.slots(), config.slotModels);
        assertEquals("widget_bt1_container", config.slots.get(0));
        assertEquals("widget_bt1", config.slotModels.get(0).icon());
        assertEquals("widget_bt1_anim", config.slotModels.get(0).progress());
        assertEquals(controls, config.controls);
    }

    @Test public void lockBlocksBothLockAndUnlockUntilObservationFinishes() throws Exception {
        var config = new BrandConfig(BrandPack.parse(changan()));
        assertFalse(config.requiresSecondTap(CarAction.LOCK));
        assertFalse(config.requiresSecondTap(CarAction.UNLOCK));
        var pending = new ControlDispatches<Object>();
        var command = new Object();
        String lock = ControlDispatches.function(CarAction.LOCK);
        String unlock = ControlDispatches.function(CarAction.UNLOCK);
        pending.add(lock, command, false);
        assertEquals(ControlDispatches.Block.FUNCTION, pending.block(lock, false));
        assertEquals(ControlDispatches.Block.FUNCTION, pending.block(unlock, false));
        assertFalse(pending.remove(lock, new Object()));
        assertTrue(pending.remove(lock, command));
        assertEquals(ControlDispatches.Block.NONE, pending.block(unlock, false));
    }

    @Test public void rejectsUnsafeOrAmbiguousIconButtonConfigurations() throws Exception {
        assertThrows(JSONException.class, () -> BrandPack.parse(changan().put("version", 0)));
        assertThrows(JSONException.class, () -> BrandPack.parse(changan().put("id", "GALAXY")));

        JSONObject missingDirection = changan();
        missingDirection.getJSONObject("controls").getJSONArray("actions").getJSONObject(0).remove("direction");
        assertThrows(JSONException.class, () -> BrandPack.parse(missingDirection));

        JSONObject unlockDirection = changan();
        unlockDirection.getJSONObject("controls").getJSONArray("actions").getJSONObject(1).put("direction", "lock");
        assertThrows(JSONException.class, () -> BrandPack.parse(unlockDirection));

        JSONObject duplicateTap = changan();
        duplicateTap.getJSONObject("controls").getJSONArray("actions").getJSONObject(1)
                .put("tap", new JSONArray().put("lock"));
        assertThrows(JSONException.class, () -> BrandPack.parse(duplicateTap));

        JSONObject legacyProfile = changan();
        legacyProfile.getJSONObject("controls").put("profile", "li_auto");
        assertThrows(JSONException.class, () -> BrandPack.parse(legacyProfile));

        JSONObject badPrecision = changan();
        badPrecision.getJSONObject("controls").put("timePrecision", "millisecond");
        assertThrows(JSONException.class, () -> BrandPack.parse(badPrecision));

        JSONObject badIcon = changan();
        badIcon.getJSONObject("controls").getJSONArray("actions").getJSONObject(2)
                .put("tap", new JSONArray().put("widget-icon-air"));
        assertThrows(JSONException.class, () -> BrandPack.parse(badIcon));
    }

    @Test public void changanActionsUseDedicatedWireNamesAndExistingFunctions() throws Exception {
        assertSame(CarAction.UNLOCK, CarAction.fromId("unlock"));
        assertSame(CarAction.CLIMATE_TOGGLE, CarAction.fromId("climate_toggle"));
        assertEquals("解锁", CarAction.UNLOCK.label);
        assertEquals("空调", CarAction.CLIMATE_TOGGLE.label);
        assertFalse(CarAction.UNLOCK.isSwitch());
        assertFalse(CarAction.CLIMATE_TOGGLE.isSwitch());
        for (ControlDirection direction : ControlDirection.values()) {
            assertFalse(CarAction.UNLOCK.acceptsDirection(direction));
            assertFalse(CarAction.CLIMATE_TOGGLE.acceptsDirection(direction));
        }
        assertEquals(CarAction.LOCK.id, ControlDispatches.function(CarAction.UNLOCK, null));
        assertEquals(CarAction.CLIMATE.id, ControlDispatches.function(CarAction.CLIMATE_TOGGLE, null));
        BandMessage unlockPrepare = BandMessage.decode(new JSONObject().put("v", 1).put("id", "test-123")
                .put("type", "prepare").put("action", "unlock").toString().getBytes(StandardCharsets.UTF_8));
        assertNotNull(unlockPrepare);
        assertNull(unlockPrepare.direction());
        BandMessage climatePrepare = BandMessage.decode(new JSONObject().put("v", 1).put("id", "test-123")
                .put("type", "prepare").put("action", "climate_toggle").toString().getBytes(StandardCharsets.UTF_8));
        assertNotNull(climatePrepare);
        assertNull(climatePrepare.direction());
    }

    @Test public void readsChanganFuelPhevEvAndRejectsNoCarOverlay() throws Exception {
        BrandPack pack = BrandPackStore.verified(Files.readAllBytes(
                List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                        .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow()
                        .resolve("changan-v2.brandpack")));
        java.time.ZoneId shanghai = java.time.ZoneId.of("Asia/Shanghai");
        long now = java.time.Instant.parse("2026-12-18T03:07:00Z").toEpochMilli(); // 2026-12-18 11:07 +08:00
        long expected1103 = java.time.Instant.parse("2026-12-18T03:03:00Z").toEpochMilli();

        // 1. Real pure-fuel Changan widget screenshot: "我的爱车", "510" km, blue pb_fuel_percent bar, "车锁未关", "更新于 2026.12.18 11:03"
        var fuelTexts = new java.util.HashMap<String, String>();
        fuelTexts.put("tv_car_name", "我的爱车");
        fuelTexts.put("tv_remaining_distance", "510");
        fuelTexts.put("widget_tv_state", "车锁未关");
        fuelTexts.put("tv_update", "更新于 2026.12.18 11:03");
        var fuelVisible = java.util.Set.of("layout_content", "pb_fuel_percent");
        VehicleStatus fuelStatus = pack.read(
                k -> fuelTexts.getOrDefault(k, ""),
                fuelVisible::contains,
                bars -> bars.contains("pb_fuel_percent") ? 65 : null,
                now, shanghai, true);
        assertEquals(Integer.valueOf(510), fuelStatus.totalKm());
        assertNull(fuelStatus.electricKm());
        assertNull(fuelStatus.fuelKm());
        assertNull(fuelStatus.electricPercent());
        assertEquals(Integer.valueOf(65), fuelStatus.fuelPercent());
        assertEquals("车锁未关", fuelStatus.motion());
        assertEquals(expected1103, fuelStatus.updatedAt());
        assertEquals("更新于 2026.12.18 11:03", fuelStatus.updatedLabel());

        // 2. PHEV / REEV dual-range mode (layout_distance2 visible with tv_remaining_power & tv_remaining_fuel, colon prefix 更新于：)
        var phevTexts = new java.util.HashMap<String, String>();
        phevTexts.put("tv_car_name", "长安启源");
        phevTexts.put("tv_remaining_distance", "935");
        phevTexts.put("tv_remaining_power", "115 km");
        phevTexts.put("tv_remaining_fuel", "820 km");
        phevTexts.put("tv_power_percent", "92%");
        phevTexts.put("tv_update", "更新于：2026.12.18 11:03");
        var phevVisible = java.util.Set.of("layout_content", "layout_distance2");
        VehicleStatus phevStatus = pack.read(
                k -> phevTexts.getOrDefault(k, ""),
                phevVisible::contains,
                bars -> null,
                now, shanghai, true);
        assertEquals(Integer.valueOf(935), phevStatus.totalKm());
        assertEquals(Integer.valueOf(115), phevStatus.electricKm());
        assertEquals(Integer.valueOf(820), phevStatus.fuelKm());
        assertEquals(Integer.valueOf(92), phevStatus.electricPercent());
        assertEquals(expected1103, phevStatus.updatedAt());

        // 3. Pure EV mode with pb_power_percent bar when tv_power_percent is hidden
        var evTexts = new java.util.HashMap<String, String>();
        evTexts.put("tv_car_name", "我的电动车");
        evTexts.put("tv_remaining_distance", "430");
        evTexts.put("tv_update", "更新于 2026.12.18 11:03");
        var evVisible = java.util.Set.of("layout_content", "pb_power_percent");
        VehicleStatus evStatus = pack.read(
                k -> evTexts.getOrDefault(k, ""),
                evVisible::contains,
                bars -> bars.contains("pb_power_percent") ? 78 : null,
                now, shanghai, true);
        assertNull(evStatus.totalKm());
        assertEquals(Integer.valueOf(430), evStatus.electricKm());
        assertEquals(Integer.valueOf(78), evStatus.electricPercent());

        // 4. Server clock 15s ahead of phone is clamped to now rather than dropped
        long slightlyBehindPhone = expected1103 - 15_000L;
        VehicleStatus skewStatus = pack.read(
                k -> fuelTexts.getOrDefault(k, ""),
                fuelVisible::contains,
                bars -> 65,
                slightlyBehindPhone, shanghai, true);
        assertEquals(slightlyBehindPhone, skewStatus.updatedAt());

        // 5. layout_no_car ("开启您的U享之旅") overlay rejects reading
        var noCarVisible = java.util.Set.of("layout_content", "pb_fuel_percent", "layout_no_car");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> fuelTexts.getOrDefault(k, ""),
                noCarVisible::contains,
                bars -> 65,
                now, shanghai, true));
    }

    @Test public void qiyuanRepairsNegativeFuelSentinelTotalAndSurfacesControlFailureBanner() throws Exception {
        Path qiyuanJson = List.of("../../brand-packs/qiyuan.json", "../brand-packs/qiyuan.json", "brand-packs/qiyuan.json")
                .stream().map(Path::of).filter(Files::exists).findFirst().orElseThrow();
        BrandPack qiyuan = BrandPack.parse(new JSONObject(new String(Files.readAllBytes(qiyuanJson), StandardCharsets.UTF_8)));
        java.time.ZoneId shanghai = java.time.ZoneId.of("Asia/Shanghai");
        long now = java.time.Instant.parse("2026-12-23T04:42:00Z").toEpochMilli(); // 12:42 +08:00

        // Matches real owner screenshot: total=142 (143 + -1), electric=143 km, fuel=-1 km, control_state=指令执行失败
        var texts = new java.util.HashMap<String, String>();
        texts.put("tv_car_name", "我的爱车");
        texts.put("tv_remaining_distance", "142");
        texts.put("tv_remaining_power", "143 km");
        texts.put("tv_remaining_fuel", "-1 km");
        texts.put("widget_tv_control_state", "指令执行失败");
        texts.put("tv_update", "更新于 12.23 12:41");
        var visible = java.util.Set.of("layout_content", "layout_distance2", "widget_tv_control_state");
        VehicleStatus status = qiyuan.read(
                k -> texts.getOrDefault(k, ""),
                visible::contains,
                bars -> null,
                now, shanghai, true);
        assertEquals(Integer.valueOf(143), status.totalKm());
        assertEquals(Integer.valueOf(143), status.electricKm());
        assertNull(status.fuelKm());
        assertEquals("指令执行失败", status.motion());
    }

    @Test public void v4RestoresBackgroundSilentControlAndResetsStaleV3ForegroundToggle() throws Exception {
        Path dir = List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
        BrandPack v2 = BrandPackStore.verified(Files.readAllBytes(dir.resolve("changan-v2.brandpack")));
        assertEquals(2, v2.version());
        assertFalse(v2.controls().foregroundLaunch());

        BrandPack v3 = BrandPackStore.verified(Files.readAllBytes(dir.resolve("changan-v3.brandpack")));
        assertEquals(3, v3.version());
        assertEquals(203, v3.minPhoneVersionCode());
        assertTrue(v3.controls().foregroundLaunch());

        BrandPack v4 = BrandPackStore.verified(Files.readAllBytes(dir.resolve("changan-v4.brandpack")));
        assertEquals(4, v4.version());
        assertEquals(203, v4.minPhoneVersionCode());
        assertFalse(v4.controls().foregroundLaunch());

        assertTrue(ConfirmationCoordinator.shouldResetForegroundLaunchOnPackUpgrade(v3, v4));
        assertFalse(ConfirmationCoordinator.shouldResetForegroundLaunchOnPackUpgrade(v2, v3));
        assertFalse(ConfirmationCoordinator.shouldResetForegroundLaunchOnPackUpgrade(v2, v4));
        assertFalse(ConfirmationCoordinator.shouldResetForegroundLaunchOnPackUpgrade(v3, v3));
        assertFalse(ConfirmationCoordinator.shouldResetForegroundLaunchOnPackUpgrade(null, v4));
    }

    @Test public void blankVehicleNameAcceptsBoundOwnerTelemetryEvidenceWhileRejectingUnboundAndPlaceholders() throws Exception {
        Path dir = List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
        BrandPack pack = BrandPackStore.verified(Files.readAllBytes(dir.resolve("changan-v4.brandpack")));
        java.time.ZoneId shanghai = java.time.ZoneId.of("Asia/Shanghai");
        long now = java.time.Instant.parse("2026-12-24T20:02:00Z").toEpochMilli(); // 2026-12-25 04:02 CST

        // Reproduces FB-261224-ZVUR: com.changan.uni 3.3.0 (321) bound PHEV card with empty tv_car_name ("")
        var phevBlankName = new java.util.HashMap<String, String>();
        phevBlankName.put("tv_car_name", "");
        phevBlankName.put("tv_remaining_distance", "845");
        phevBlankName.put("tv_remaining_power", "115 km");
        phevBlankName.put("tv_remaining_fuel", "730 km");
        phevBlankName.put("widget_tv_control_state", "车门已上锁");
        phevBlankName.put("tv_update", "更新于 2026.12.25 04:01");
        var boundVisible = java.util.Set.of("layout_content", "layout_distance2", "widget_tv_control_state");

        VehicleStatus status = pack.read(
                k -> phevBlankName.getOrDefault(k, ""),
                boundVisible::contains,
                bars -> null,
                now, shanghai, true);
        assertEquals(Integer.valueOf(845), status.totalKm());
        assertEquals(Integer.valueOf(115), status.electricKm());
        assertEquals(Integer.valueOf(730), status.fuelKm());
        assertEquals("车门已上锁", status.motion());
        assertEquals("", pack.diagnoseEmpty(
                k -> phevBlankName.getOrDefault(k, ""),
                boundVisible::contains,
                bars -> null,
                now, shanghai, true));

        // Uninitialized blank name + dashed placeholders must still return EMPTY & vehicle_name_placeholder
        var uninitialized = java.util.Map.of(
                "tv_car_name", "",
                "tv_remaining_distance", "--",
                "tv_update", "--");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> uninitialized.getOrDefault(k, ""),
                java.util.Set.of("layout_content")::contains,
                bars -> null,
                now, shanghai, true));
        assertEquals("vehicle_name_placeholder", pack.diagnoseEmpty(
                k -> uninitialized.getOrDefault(k, ""),
                java.util.Set.of("layout_content")::contains,
                bars -> null,
                now, shanghai, true));

        // Explicit dash placeholder ("--") must also stay rejected even if stale digits exist
        var dashedName = new java.util.HashMap<>(phevBlankName);
        dashedName.put("tv_car_name", "--");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> dashedName.getOrDefault(k, ""),
                boundVisible::contains,
                bars -> null,
                now, shanghai, true));
        assertEquals("vehicle_name_placeholder", pack.diagnoseEmpty(
                k -> dashedName.getOrDefault(k, ""),
                boundVisible::contains,
                bars -> null,
                now, shanghai, true));

                // Explicit unbound labels ("选择我的车辆" / "无车辆") must NEVER bypass via telemetry digits
        var explicitUnbound = new java.util.HashMap<>(phevBlankName);
        explicitUnbound.put("tv_car_name", "选择我的车辆");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> explicitUnbound.getOrDefault(k, ""),
                boundVisible::contains,
                bars -> null,
                now, shanghai, true));
        assertEquals("vehicle_name_placeholder", pack.diagnoseEmpty(
                k -> explicitUnbound.getOrDefault(k, ""),
                boundVisible::contains,
                bars -> null,
                now, shanghai, true));

        // layout_no_login or layout_no_car visible must still reject with login_or_nocar_overlay
        var noCarOverlay = java.util.Set.of("layout_content", "layout_distance2", "layout_no_car");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> phevBlankName.getOrDefault(k, ""),
                noCarOverlay::contains,
                bars -> null,
                now, shanghai, true));
        assertEquals("login_or_nocar_overlay", pack.diagnoseEmpty(
                k -> phevBlankName.getOrDefault(k, ""),
                noCarOverlay::contains,
                bars -> null,
                now, shanghai, true));
    }
}
