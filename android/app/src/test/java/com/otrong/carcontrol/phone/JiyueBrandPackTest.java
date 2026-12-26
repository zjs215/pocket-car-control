package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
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

public final class JiyueBrandPackTest {
    private static Path brandPacks() {
        List<String> candidates = Arrays.asList("../../brand-packs", "../brand-packs", "brand-packs");
        for (String candidate : candidates) {
            Path p = Paths.get(candidate);
            if (Files.isDirectory(p)) {
                return p;
            }
        }
        throw new IllegalStateException("brand-packs directory not found");
    }

    private static BrandPack rules() throws Exception {
        Path dir = brandPacks();
        byte[] json = Files.readAllBytes(dir.resolve("jiyue.json"));
        BrandPack pack = BrandPack.parse(new JSONObject(new String(json, StandardCharsets.UTF_8)));
        assertEquals(4, pack.version());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("jiyue/v4/icon.webp", pack.icon().path());
        assertEquals(Collections.singletonList("iv_car"), pack.vehicleImages());
        assertEquals(pack.icon().sha256(),
                BrandIcons.sha256(Files.readAllBytes(dir.resolve("assets").resolve(pack.icon().path()))));
        return pack;
    }

    @Test
    public void validatesBrandCenterAssetsSignedPackAndSmoothUpgradeFromV2AndV3() throws Exception {
        Path dir = brandPacks();
        byte[] preview = Files.readAllBytes(dir.resolve("assets/jiyue/v4/preview.webp"));
        assertEquals("image/webp", BrandIcons.header(preview).mimeType());
        byte[] icon = Files.readAllBytes(dir.resolve("assets/jiyue/v4/icon.webp"));
        BrandIcons.ImageInfo iconInfo = BrandIcons.header(icon);
        assertEquals("image/webp", iconInfo.mimeType());
        assertEquals(256, iconInfo.width());
        assertEquals(256, iconInfo.height());

        Path signedV4 = dir.resolve("jiyue-v4.brandpack");
        assertTrue(Files.isRegularFile(signedV4));
        byte[] signedV4Bytes = Files.readAllBytes(signedV4);
        assertEquals("50d365f3cdc03364",
                new JSONObject(new String(signedV4Bytes, StandardCharsets.UTF_8)).getString("kid"));
        BrandPack packV4 = BrandPackStore.verified(signedV4Bytes);
        byte[] json = Files.readAllBytes(dir.resolve("jiyue.json"));
        assertEquals(BrandPack.parse(new JSONObject(new String(json, StandardCharsets.UTF_8)), packV4.payloadSha256()),
                packV4);
        assertEquals(Collections.singletonList("iv_car"), WidgetTree.knownBrandVehicleImageIds("JIYUE", packV4));

        // Legacy v2 and v3 packs remain readable and cleanly classify as UPDATE rather than CONFLICT.
        for (int legacyVer : Arrays.asList(2, 3)) {
            Path signedLegacy = dir.resolve("jiyue-v" + legacyVer + ".brandpack");
            assertTrue(Files.isRegularFile(signedLegacy));
            BrandPack legacyPack = BrandPackStore.verified(Files.readAllBytes(signedLegacy));
            assertEquals(legacyVer, legacyPack.version());
            assertEquals(BrandResourceCenter.ImportOperation.UPDATE_CURRENT_BRAND,
                    BrandResourceCenter.classifyOperation(packV4, false, legacyPack, true, "JIYUE").operation());
            assertEquals(BrandResourceCenter.ImportOperation.UPDATE_OTHER_BRAND,
                    BrandResourceCenter.classifyOperation(packV4, false, legacyPack, true, "ZEEKR").operation());
        }
    }

    private static VehicleStatus read(final String km, final String stamp, final Set<String> visible) throws Exception {
        final Map<String, String> fields = new HashMap<>();
        fields.put("tv_mileage", km);
        fields.put("tv_refresh_time", stamp);
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 19, 11, 20).atZone(zone).toInstant().toEpochMilli();
        return rules().read(
                key -> fields.containsKey(key) ? fields.get(key) : "",
                visible::contains,
                bars -> bars.contains("mileage_progress_yellow") ? 14 : null,
                now,
                zone,
                true);
    }

    @Test
    public void requiresUpdatedOwnerCard() throws Exception {
        Set<String> owner = Collections.singleton("rl_normal");
        VehicleStatus reading = read("98", "更新于 11:19", owner);
        assertEquals(Integer.valueOf(98), reading.electricKm());
        assertEquals(Integer.valueOf(14), reading.electricPercent());
        assertEquals(VehicleStatus.EMPTY, read("--", "--", owner));
        assertEquals(VehicleStatus.EMPTY, read("98", "更新于 11:19",
                new HashSet<>(Arrays.asList("rl_login", "rl_normal"))));
        assertEquals(VehicleStatus.EMPTY, read("98", "更新于 11:19", Collections.singleton("rl_root")));
    }

    @Test
    public void recognizesVehicleActionsIncludingClimateByIconInsteadOfContainer() throws Exception {
        BrandConfig config = new BrandConfig(rules());
        assertEquals("com.jiduauto.app", config.packageName);
        assertTrue(config.provider.endsWith(".VehicleWidgetTwoAndFour"));
        assertEquals(5, config.slotModels.size());
        assertTrue(config.controls.isIconButtons());
        assertFalse(WidgetIcons.allowsRenderedFallback(config));
        assertEquals("cl_back_door", config.slotModels.get(2).container());
        assertEquals("iv_widget_btn_2", config.slotModels.get(2).icon());
        Map<String, WidgetIcons.Match> icons = config.controls.icons();
        assertEquals(22, icons.size());
        Map<String, CarAction> switchActions = new LinkedHashMap<>();
        switchActions.put("air", CarAction.CLIMATE);
        switchActions.put("back_door", CarAction.TRUNK);
        switchActions.put("widget_charge", CarAction.CHARGE_PORT);
        switchActions.put("window", CarAction.WINDOW_VENT);

        for (String suffix : Arrays.asList("", "_night")) {
            assertEquals(new WidgetIcons.Match(CarAction.FIND, ""), icons.get("whistle" + suffix));
            assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                    icons.get("btn_lock" + suffix));
            assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                    icons.get("btn_unlock" + suffix));
            for (Map.Entry<String, CarAction> entry : switchActions.entrySet()) {
                String name = entry.getKey();
                CarAction action = entry.getValue();
                assertEquals(new WidgetIcons.Match(action, "", ControlDirection.OPEN),
                        icons.get(name + "_close" + suffix));
                assertEquals(new WidgetIcons.Match(action, "", ControlDirection.CLOSE),
                        icons.get(name + "_open" + suffix));
            }
            for (String name : Arrays.asList("lock", "air", "boot", "voice", "charge", "window")) {
                assertFalse(icons.containsKey("widget_" + name + "_disable" + suffix));
            }
        }
    }

    @Test
    public void trunkDisplayDoesNotChangeConfirmationDirection() throws Exception {
        Map<String, WidgetIcons.Match> icons = new BrandConfig(rules()).controls.icons();
        for (String name : Arrays.asList("back_door_close", "back_door_open")) {
            ControlDirection next = icons.get(name).direction();
            BrandAdapter.Target target = new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, 1, 1, "slot", "icon",
                    next == ControlDirection.OPEN ? "开启尾门" : "关闭尾门", "", null, null, 1);
            assertEquals(next, new BrandAdapter.Control(target, "", "", "", next).wearDirection());
            assertNull(target.direction());
            assertNull(new BrandAdapter.Control(target, "加载中", "loading", "", next).wearDirection());
            assertNull(new BrandAdapter.Control(target, "").wearDirection());
        }
    }

    @Test
    public void chargePortRequiresDirectionAndExecutionToken() throws Exception {
        JSONObject request = new JSONObject().put("v", 1).put("id", "test-123").put("brand", "JIYUE")
                .put("action", "charge_port").put("type", "prepare");
        BandMessage missing = decode(request);
        assertEquals("test-123", missing.id());
        assertTrue(ActionRouter.missingRequiredDirection(missing));
        for (String direction : Arrays.asList("open", "close")) {
            BandMessage message = decode(request.put("controlDirection", direction));
            assertEquals(CarAction.CHARGE_PORT, message.action());
            assertEquals(direction, message.direction().id);
            assertFalse(ActionRouter.missingRequiredDirection(message));
        }
        request.remove("controlDirection");
        assertNull(decode(request.put("type", "execute")));
        assertEquals(CarAction.CHARGE_PORT,
                decode(request.put("token", "11111111-1111-1111-1111-111111111111")).action());
    }

    @Test
    public void miHomeCommandsStayBoundToJiyueAndSupportClimateAndDirectionalChecks() throws Exception {
        BrandConfig brand = new BrandConfig(rules());
        assertEquals(BrandConfig.JIYUE_NAMESPACE, brand.namespace);
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("TEST", "-");
        expected.put("LOCK", "lock");
        expected.put("UNLOCK", "lock");
        expected.put("CLIMATE", "climate");
        expected.put("CLIMATE_OPEN", "climate");
        expected.put("CLIMATE_CLOSE", "climate");
        expected.put("TRUNK", "trunk");
        expected.put("TRUNK_OPEN", "trunk");
        expected.put("TRUNK_CLOSE", "trunk");
        expected.put("FIND", "find");
        expected.put("WINDOW_VENT", "window_vent");
        expected.put("WINDOW_CLOSE", "window_open");
        expected.put("CHARGE_PORT_OPEN", "charge_port");
        expected.put("CHARGE_PORT_CLOSE", "charge_port");

        assertEquals(expected.size(), MiHomeVoice.commands(brand.namespace).length);
        for (Map.Entry<String, String> entry : expected.entrySet()) {
            String key = entry.getKey();
            String code = brand.namespace + ":" + key;
            VoiceAdapter.Notice notice = new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, code, 1000, code, null, null);
            VoiceAdapter.Proposal proposal = new MiHomeVoice().parse(brand, notice);
            assertNotNull(code, proposal);
            assertEquals(entry.getValue(), proposal.action() == null ? "-" : proposal.action().id);
            assertEquals("TEST".equals(key) ? ActionRouter.VoiceRoute.TEST
                    : ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL, ActionRouter.classifyVoice(proposal, brand));
            if (proposal.action() == CarAction.CHARGE_PORT
                    || key.startsWith("TRUNK_")
                    || key.startsWith("CLIMATE_")) {
                ControlDirection direction = key.endsWith("OPEN") ? ControlDirection.OPEN : ControlDirection.CLOSE;
                assertEquals(direction, proposal.direction());
                for (ControlDirection d : ControlDirection.values()) {
                    assertEquals(d == direction, proposal.directionBlock(d).isEmpty());
                }
                assertFalse(proposal.directionBlock(null).isEmpty());
                if (proposal.action() == CarAction.CHARGE_PORT) {
                    assertNull(MiHomeVoice.match("GALAXY_V1", "GALAXY_V1:" + key, null, null));
                }
            }
        }
        assertNull(MiHomeVoice.match(brand.namespace, "JIYUE_EXTERNAL:ENGINE", null, null));
        assertNull(MiHomeVoice.match(brand.namespace, "JIYUE_EXTERNAL:TEST", "JIYUE_EXTERNAL:UNLOCK", null));
        assertNull(MiHomeVoice.match(brand.namespace, "ZEEKR_V1:UNLOCK", null, null));
    }

    @Test
    public void voiceTrunkAndClimateCheckIconDirectionProperly() throws Exception {
        BrandConfig brand = new BrandConfig(rules());
        for (String icon : Arrays.asList("back_door_open", "back_door_close")) {
            ControlDirection direction = brand.controls.icons().get(icon).direction();
            BrandAdapter.Target target = new BrandAdapter.Target(brand.brand, 1, 1, "slot", icon, "尾门", "", null, null, 1);
            BrandAdapter.Control control = new BrandAdapter.Control(target, "", "", "", direction);
            List<MiHomeCommandList.Row> rows = MiHomeCommandList.read(
                    brand, 1, true, Collections.singleton("slot"),
                    Collections.singletonMap(CarAction.TRUNK, control)).rows();
            for (String suffix : Arrays.asList("OPEN", "CLOSE")) {
                final String code = brand.namespace + ":TRUNK_" + suffix;
                boolean allowed = direction.name().equals(suffix);
                VoiceAdapter.Proposal proposal = new MiHomeVoice().parse(brand,
                        new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, code, 1000, code, null, null));
                assertEquals(allowed, proposal.directionBlock(control.wearDirection()).isEmpty());
                boolean rowConfigured = false;
                for (MiHomeCommandList.Row row : rows) {
                    if (code.equals(row.code()) && "已配置".equals(row.status())) {
                        rowConfigured = true;
                        break;
                    }
                }
                assertEquals(allowed, rowConfigured);
                assertNull(target.direction());
            }
        }

        for (String icon : Arrays.asList("air_close", "air_open")) {
            ControlDirection direction = brand.controls.icons().get(icon).direction();
            String title = direction == ControlDirection.OPEN ? "开启空调" : "关闭空调";
            BrandAdapter.Target target = new BrandAdapter.Target(brand.brand, 1, 1, "cl_whistle", icon, title, "", direction, null, 1);
            BrandAdapter.Control control = new BrandAdapter.Control(target, "", "", "", direction);
            List<MiHomeCommandList.Row> rows = MiHomeCommandList.read(
                    brand, 1, true, Collections.singleton("cl_whistle"),
                    Collections.singletonMap(CarAction.CLIMATE, control)).rows();
            for (String suffix : Arrays.asList("OPEN", "CLOSE")) {
                String code = brand.namespace + ":CLIMATE_" + suffix;
                boolean allowed = direction.name().equals(suffix);
                boolean rowConfigured = false;
                for (MiHomeCommandList.Row row : rows) {
                    if (code.equals(row.code()) && "已配置".equals(row.status())) {
                        rowConfigured = true;
                        break;
                    }
                }
                assertEquals(allowed, rowConfigured);
            }
        }
    }

    private static BandMessage decode(JSONObject request) throws Exception {
        return BandMessage.decode(request.toString().getBytes(StandardCharsets.UTF_8));
    }
}
