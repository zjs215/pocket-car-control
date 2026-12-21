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

public final class YipaiBrandPackTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static JSONObject yipaiJson() throws Exception {
        return new JSONObject(new String(Files.readAllBytes(brandPacksDir().resolve("yipai.json")), StandardCharsets.UTF_8));
    }

    @Test public void verifiesSignedYipaiPackMetadataRefreshBindingAndSevenActions() throws Exception {
        byte[] signed = Files.readAllBytes(brandPacksDir().resolve("yipai-v1.brandpack"));
        BrandPack pack = BrandPackStore.verified(signed);
        assertTrue(pack.hasVerifiedPayload());
        assertEquals("YIPAI", pack.id());
        assertEquals("东风奕派", pack.name());
        assertEquals(1, pack.version());
        assertEquals(198, pack.minPhoneVersionCode());
        assertFalse(pack.controls().foregroundLaunch());
        assertEquals("2.2.1", pack.officialVersionName());
        assertEquals("com.dfmc.dfpv.sapp", pack.packageName());
        assertEquals("com.szlanyou.quickcontrol.widget.MiddleWidget", pack.provider());
        assertEquals(58L, pack.officialVersion());
        assertEquals("717b787a70077c6b5707a6ad933401e0e9b0cf85beac387e1358b3c57cbb4226", pack.certificate());
        assertEquals("quickcontrol_app_middle_widget", pack.layout());
        assertTrue(pack.matchesLayout("quickcontrol_app_middle_widget"));
        assertFalse(pack.matchesLayout("quickcontrol_app_small_widget"));
        assertFalse(pack.matchesLayout("quickcontrol_app_big_widget"));

        assertEquals("tvName", pack.vehicleName());
        assertEquals(List.of("pic"), pack.vehicleImages());
        assertEquals("llMiddleDefault", pack.login());
        assertEquals("tvEndurance", pack.total());
        assertEquals("tvMiddleElectricQuantity", pack.battery());
        assertEquals("llIsRechargeMiddle", pack.charge());
        assertEquals("tvAddress", pack.motion());
        assertEquals(List.of("tvTime"), pack.times());

        var controls = pack.controls();
        assertNotNull(controls);
        assertTrue(controls.isIconButtons());
        assertTrue(controls.minutePrecision());
        assertEquals("llMiddleBindCar", controls.vehicleContainer());
        assertEquals("ivSet", controls.settings());
        // Must bind background refresh broadcast on llTime and avoid outer llRefresh app-open container.
        assertEquals(List.of("llTime", "llRefreshAnimContainer", "tvTime"), controls.refreshViews());
        assertFalse(controls.refreshViews().contains("llRefresh"));
        assertEquals(List.of("tvTime"), controls.loading());
        assertEquals("quickcontrol_", controls.iconPrefix());
        assertEquals(4, controls.slots().size());
        for (int i = 1; i <= 4; i++) {
            BrandConfig.Slot slot = controls.slots().get(i - 1);
            assertEquals("llButton" + i, slot.container());
            assertEquals("iv" + i, slot.icon());
        }

        var icons = controls.icons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("ic_lock"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                icons.get("ic_lock_on"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN),
                icons.get("ic_trunk"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE),
                icons.get("ic_trunk_on"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
                icons.get("ic_fun"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE),
                icons.get("ic_fun_on"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN),
                icons.get("ic_window"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.CLOSE),
                icons.get("ic_window_on"));
        assertEquals(new WidgetIcons.Match(CarAction.SUNROOF, "", ControlDirection.OPEN),
                icons.get("ic_sunshade"));
        assertEquals(new WidgetIcons.Match(CarAction.SUNROOF, "", ControlDirection.CLOSE),
                icons.get("ic_sunshade_on"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN),
                icons.get("ic_remote_boot"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.CLOSE),
                icons.get("ic_remote_boot_on"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), icons.get("ic_finding_car"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), icons.get("ic_finding_car_on"));

        for (String excluded : List.of("ic_stopping", "ic_stopping_on", "ic_light", "ic_light_on",
                "ic_ready_car", "ic_ready_car_on", "ic_bluetooth", "ic_bluetooth_on")) {
            assertFalse(excluded, icons.containsKey(excluded));
        }
    }

    @Test public void readsNormalAndChargingModesTransientTipsAndVoiceCommands() throws Exception {
        BrandPack pack = BrandPack.parse(yipaiJson());
        long decNow = LocalDateTime.of(2026, 12, 29, 22, 25, 0).atZone(ZONE).toInstant().toEpochMilli();

        // 1. Normal mode: llMileageMiddle visible with tvEndurance="560", llIsRechargeMiddle hidden
        Map<String, String> texts = new HashMap<>();
        Set<String> visible = new HashSet<>(List.of("llMiddleBindCar"));
        texts.put("tvName", "奕派007");
        texts.put("tvEndurance", "560");
        texts.put("tvTime", "更新于 12/29 22:23 ");

        VehicleStatus normal = pack.read(k -> texts.getOrDefault(k, ""), visible::contains, names -> null,
                decNow, ZONE, true);
        assertEquals(Integer.valueOf(560), normal.totalKm());
        assertNull(normal.electricPercent());
        assertEquals("", normal.motion());
        assertEquals(LocalDateTime.of(2026, 12, 29, 22, 23, 0).atZone(ZONE).toInstant().toEpochMilli(), normal.updatedAt());

        // 2. Charging mode: tvEndurance hidden, llIsRechargeMiddle extracts "充电中" and tvMiddleElectricQuantity="58%"
        texts.put("tvEndurance", "");
        texts.put("llIsRechargeMiddle", "充电中");
        texts.put("tvMiddleElectricQuantity", "58%");
        VehicleStatus charging = pack.read(k -> texts.getOrDefault(k, ""), visible::contains, names -> null,
                decNow, ZONE, true);
        assertNull(charging.totalKm());
        assertEquals(Integer.valueOf(58), charging.electricPercent());
        assertEquals("充电中", charging.motion());
        assertTrue(VehiclePlugState.indicatesPlug(charging.motion()));

        // 3. Guest overlay blocks reading
        visible.add("llMiddleDefault");
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, decNow, ZONE, true));

        // 4. Loading vs transient command tip texts in tvTime
        assertTrue(WidgetTree.isTimeLoadingText("正在刷新中"));
        assertTrue(WidgetTree.isTimeLoadingText("正在执行车门指令"));
        assertFalse(WidgetTree.isTransientTimeTipText("正在执行车门指令"));

        assertTrue(WidgetTree.isTransientTimeTipText("请确保车辆周边安全后再次点击"));
        assertTrue(WidgetTree.isTransientTimeTipText("车门指令执行完成"));
        assertTrue(WidgetTree.isTransientTimeTipText("空调指令执行失败"));
        assertTrue(WidgetTree.isTransientTimeTipText("后备箱指令执行超时"));
        assertTrue(WidgetTree.isTransientTimeTipText("后备箱不支持远程闭锁"));
        assertTrue(WidgetTree.isTransientTimeTipText("远程启动不支持远程关闭"));
        assertFalse(WidgetTree.isTransientTimeTipText("更新于 12/29 22:23 "));

        assertTrue(GalaxyWidgets.shouldPreserveExternalReading(true, true, false, true, false, true));
        assertFalse(GalaxyWidgets.shouldPreserveExternalReading(true, true, false, true, false, false));

        // 5. Voice routing & Yipai-specific MiHomeCommandList labels
        BrandConfig yipai = new BrandConfig(pack);
        assertEquals(BrandConfig.YIPAI_NAMESPACE, yipai.namespace);
        assertTrue(MiHomeVoice.supported(yipai.namespace));
        assertEquals(12, MiHomeVoice.commands(yipai.namespace).length);

        MiHomeCommandList.Snapshot snapshot = MiHomeCommandList.read(yipai, -1, false, Set.of(), Map.of());
        assertTrue(snapshot.rows().stream().anyMatch(r -> "遮阳帘".equals(r.label()) && "YIPAI_EXTERNAL:SUNROOF".equals(r.code())));
        assertTrue(snapshot.rows().stream().anyMatch(r -> "远程启动".equals(r.label()) && "YIPAI_EXTERNAL:ENGINE".equals(r.code())));

        VoiceAdapter.Proposal shade = new MiHomeVoice().parse(yipai,
                new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "YIPAI_EXTERNAL:SUNROOF", 60_000, "YIPAI_EXTERNAL:SUNROOF", null, null));
        assertNotNull(shade);
        assertEquals(CarAction.SUNROOF, shade.action());
        assertEquals(ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL, ActionRouter.classifyVoice(shade, yipai));
    }
}
