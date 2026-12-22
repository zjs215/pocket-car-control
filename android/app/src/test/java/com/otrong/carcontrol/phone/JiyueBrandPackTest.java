package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public final class JiyueBrandPackTest {
    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static BrandPack rules() throws Exception {
        Path dir = brandPacks();
        byte[] json = Files.readAllBytes(dir.resolve("jiyue.json"));
        var pack = BrandPack.parse(new JSONObject(new String(json, StandardCharsets.UTF_8)));
        assertEquals(3, pack.version());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("jiyue/v3/icon.webp", pack.icon().path());
        assertEquals(List.of("iv_car"), pack.vehicleImages());
        assertEquals(pack.icon().sha256(), BrandIcons.sha256(Files.readAllBytes(dir.resolve("assets").resolve(pack.icon().path()))));
        return pack;
    }

    @Test public void validatesBrandCenterAssetsSignedPackAndSmoothUpgradeFromV2() throws Exception {
        Path dir = brandPacks();
        byte[] preview = Files.readAllBytes(dir.resolve("assets/jiyue/v3/preview.webp"));
        assertEquals("image/webp", BrandIcons.header(preview).mimeType());
        byte[] icon = Files.readAllBytes(dir.resolve("assets/jiyue/v3/icon.webp"));
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(icon);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        Path signedV3 = dir.resolve("jiyue-v3.brandpack");
        assertTrue(Files.isRegularFile(signedV3));
        byte[] signedV3Bytes = Files.readAllBytes(signedV3);
        assertEquals("50d365f3cdc03364", new JSONObject(new String(signedV3Bytes, StandardCharsets.UTF_8)).getString("kid"));
        var packV3 = BrandPackStore.verified(signedV3Bytes);
        byte[] json = Files.readAllBytes(dir.resolve("jiyue.json"));
        assertEquals(BrandPack.parse(new JSONObject(new String(json, StandardCharsets.UTF_8)), packV3.payloadSha256()), packV3);
        assertEquals(List.of("iv_car"), WidgetTree.knownBrandVehicleImageIds("JIYUE", packV3));

        // Legacy v2 pack remains readable and cleanly classifies as UPDATE rather than CONFLICT.
        Path signedV2 = dir.resolve("jiyue-v2.brandpack");
        assertTrue(Files.isRegularFile(signedV2));
        var packV2 = BrandPackStore.verified(Files.readAllBytes(signedV2));
        assertEquals(2, packV2.version());
        assertEquals(BrandResourceCenter.ImportOperation.UPDATE_CURRENT_BRAND,
                BrandResourceCenter.classifyOperation(packV3, false, packV2, true, "JIYUE").operation());
        assertEquals(BrandResourceCenter.ImportOperation.UPDATE_OTHER_BRAND,
                BrandResourceCenter.classifyOperation(packV3, false, packV2, true, "ZEEKR").operation());
    }

    private static VehicleStatus read(String km, String stamp, Set<String> visible) throws Exception {
        var fields = Map.of("tv_mileage", km, "tv_refresh_time", stamp);
        var zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 19, 11, 20).atZone(zone).toInstant().toEpochMilli();
        return rules().read(key -> fields.getOrDefault(key, ""), visible::contains,
                bars -> bars.contains("mileage_progress_yellow") ? 14 : null, now, zone, true);
    }

    @Test public void requiresUpdatedOwnerCard() throws Exception {
        var owner = Set.of("rl_normal");
        var reading = read("98", "更新于 11:19", owner);
        assertEquals(Integer.valueOf(98), reading.electricKm());
        assertEquals(Integer.valueOf(14), reading.electricPercent());
        assertEquals(VehicleStatus.EMPTY, read("--", "--", owner));
        assertEquals(VehicleStatus.EMPTY, read("98", "更新于 11:19", Set.of("rl_login", "rl_normal")));
        assertEquals(VehicleStatus.EMPTY, read("98", "更新于 11:19", Set.of("rl_root")));
    }

    @Test public void recognizesVehicleActionsByIconInsteadOfContainer() throws Exception {
        var config = new BrandConfig(rules());
        assertEquals("com.jiduauto.app", config.packageName);
        assertTrue(config.provider.endsWith(".VehicleWidgetTwoAndFour"));
        assertEquals(5, config.slotModels.size());
        assertTrue(config.controls.isIconButtons());
        assertFalse(WidgetIcons.allowsRenderedFallback(config));
        assertEquals("cl_back_door", config.slotModels.get(2).container());
        assertEquals("iv_widget_btn_2", config.slotModels.get(2).icon());
        var icons = config.controls.icons();
        assertEquals(18, icons.size());
        for (String suffix : List.of("", "_night")) {
            assertEquals(new WidgetIcons.Match(CarAction.FIND, ""), icons.get("whistle" + suffix));
            assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                    icons.get("btn_lock" + suffix));
            assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                    icons.get("btn_unlock" + suffix));
            Map.of("back_door", CarAction.TRUNK, "widget_charge", CarAction.CHARGE_PORT,
                    "window", CarAction.WINDOW_VENT).forEach((name, action) -> {
                assertEquals(new WidgetIcons.Match(action, "", ControlDirection.OPEN), icons.get(name + "_close" + suffix));
                assertEquals(new WidgetIcons.Match(action, "", ControlDirection.CLOSE), icons.get(name + "_open" + suffix));
            });
            for (String name : List.of("lock", "boot", "voice", "charge", "window")) {
                assertFalse(icons.containsKey("widget_" + name + "_disable" + suffix));
            }
        }
    }

    @Test public void trunkDisplayDoesNotChangeConfirmationDirection() throws Exception {
        var icons = new BrandConfig(rules()).controls.icons();
        for (String name : List.of("back_door_close", "back_door_open")) {
            var next = icons.get(name).direction();
            var target = new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, 1, 1, "slot", "icon",
                    next == ControlDirection.OPEN ? "开启尾门" : "关闭尾门", "", null, null, 1);
            assertEquals(next, new BrandAdapter.Control(target, "", "", "", next).wearDirection());
            assertNull(target.direction());
            assertNull(new BrandAdapter.Control(target, "加载中", "loading", "", next).wearDirection());
            assertNull(new BrandAdapter.Control(target, "").wearDirection());
        }
    }

    @Test public void chargePortRequiresDirectionAndExecutionToken() throws Exception {
        var request = new JSONObject().put("v", 1).put("id", "test-123").put("brand", "JIYUE")
                .put("action", "charge_port").put("type", "prepare");
        // Preserve the request ID so the router can reply blocked before refreshing the widget.
        var missing = decode(request);
        assertEquals("test-123", missing.id());
        assertTrue(ActionRouter.missingRequiredDirection(missing));
        for (String direction : List.of("open", "close")) {
            var message = decode(request.put("controlDirection", direction));
            assertEquals(CarAction.CHARGE_PORT, message.action());
            assertEquals(direction, message.direction().id);
            assertFalse(ActionRouter.missingRequiredDirection(message));
        }
        request.remove("controlDirection");
        assertNull(decode(request.put("type", "execute")));
        assertEquals(CarAction.CHARGE_PORT,
                decode(request.put("token", "11111111-1111-1111-1111-111111111111")).action());
    }

    @Test public void miHomeCommandsStayBoundToJiyueAndRequireMatchingDirections() throws Exception {
        var brand = new BrandConfig(rules());
        assertEquals(BrandConfig.JIYUE_NAMESPACE, brand.namespace);
        var expected = new java.util.HashMap<>(Map.of("TEST", "-", "LOCK", "lock", "UNLOCK", "lock", "TRUNK", "trunk",
                "FIND", "find", "WINDOW_VENT", "window_vent", "WINDOW_CLOSE", "window_open",
                "CHARGE_PORT_OPEN", "charge_port", "CHARGE_PORT_CLOSE", "charge_port"));
        expected.put("TRUNK_OPEN", "trunk");
        expected.put("TRUNK_CLOSE", "trunk");
        assertEquals(expected.size(), MiHomeVoice.commands(brand.namespace).length);
        for (var entry : expected.entrySet()) {
            String code = brand.namespace + ":" + entry.getKey();
            var notice = new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, code, 1000, code, null, null);
            var proposal = new MiHomeVoice().parse(brand, notice);
            assertNotNull(code, proposal);
            assertEquals(entry.getValue(), proposal.action() == null ? "-" : proposal.action().id);
            assertEquals(entry.getKey().equals("TEST") ? ActionRouter.VoiceRoute.TEST
                    : ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL, ActionRouter.classifyVoice(proposal, brand));
            if (proposal.action() == CarAction.CHARGE_PORT || entry.getKey().startsWith("TRUNK_")) {
                var direction = entry.getKey().endsWith("OPEN") ? ControlDirection.OPEN : ControlDirection.CLOSE;
                assertEquals(direction, proposal.direction());
                for (var d : ControlDirection.values()) assertEquals(d == direction, proposal.directionBlock(d).isEmpty());
                assertFalse(proposal.directionBlock(null).isEmpty());
                assertNull(MiHomeVoice.match("GALAXY_V1", "GALAXY_V1:" + entry.getKey(), null, null));
            }
        }
        assertNull(MiHomeVoice.match(brand.namespace, "JIYUE_EXTERNAL:CLIMATE", null, null));
        assertNull(MiHomeVoice.match(brand.namespace, "JIYUE_EXTERNAL:TEST", "JIYUE_EXTERNAL:UNLOCK", null));
        assertNull(MiHomeVoice.match(brand.namespace, "ZEEKR_V1:UNLOCK", null, null));
    }

    @Test public void voiceTrunkChecksTheIconAndKeepsWearTargetDirectionUnset() throws Exception {
        var brand = new BrandConfig(rules());
        for (String icon : List.of("back_door_open", "back_door_close")) {
            var direction = brand.controls.icons().get(icon).direction();
            var target = new BrandAdapter.Target(brand.brand, 1, 1, "slot", icon, "尾门", "", null, null, 1);
            var control = new BrandAdapter.Control(target, "", "", "", direction);
            var rows = MiHomeCommandList.read(brand, 1, true, Set.of("slot"), Map.of(CarAction.TRUNK, control)).rows();
            for (String suffix : List.of("OPEN", "CLOSE")) {
                String code = brand.namespace + ":TRUNK_" + suffix;
                boolean allowed = direction.name().equals(suffix);
                var proposal = new MiHomeVoice().parse(brand,
                        new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, code, 1000, code, null, null));
                assertEquals(allowed, proposal.directionBlock(control.wearDirection()).isEmpty());
                assertEquals(allowed, rows.stream().anyMatch(row -> row.code().equals(code) && row.status().equals("已配置")));
                assertNull(target.direction());
            }
        }
    }

    private static BandMessage decode(JSONObject request) throws Exception {
        return BandMessage.decode(request.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
