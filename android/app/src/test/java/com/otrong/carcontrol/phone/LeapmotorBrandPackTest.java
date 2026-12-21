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

public final class LeapmotorBrandPackTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static JSONObject leapmotorJson() throws Exception {
        return new JSONObject(new String(Files.readAllBytes(brandPacksDir().resolve("leapmotor.json")), StandardCharsets.UTF_8));
    }

    @Test public void verifiesSignedLeapmotorPackDedicatedUnlockLockAndColorStatefulControls() throws Exception {
        BrandPack legacyV1 = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("leapmotor-v1.brandpack")));
        assertFalse(legacyV1.controls().foregroundLaunch());

        byte[] signed = Files.readAllBytes(brandPacksDir().resolve("leapmotor-v2.brandpack"));
        BrandPack pack = BrandPackStore.verified(signed);
        assertTrue(pack.hasVerifiedPayload());
        assertEquals("LEAPMOTOR", pack.id());
        assertEquals("零跑", pack.name());
        assertEquals(2, pack.version());
        assertEquals(196, pack.minPhoneVersionCode());
        assertTrue(pack.controls().foregroundLaunch());
        assertEquals("1.23.07", pack.officialVersionName());
        assertEquals("com.dahua.leapmotor", pack.packageName());
        assertEquals("com.dahua.leapmotor.widget.AlphaWidgetProvider", pack.provider());
        assertEquals(445L, pack.officialVersion());
        assertEquals("c228b407680fa3071521debb79d1e2ce7027f480c0ef9ace7d4cca3898989829", pack.certificate());
        assertEquals("lpcar_widget_big", pack.layout());
        assertEquals("tvWidgetBigName", pack.vehicleName());
        assertEquals("ll_a", pack.login());
        assertEquals("llWidgetBigContent", pack.noCar());
        assertEquals("tvWidgetBigElectricMileage", pack.electric());
        assertEquals(List.of("pbWidgetBigElectricNormal", "pbWidgetBigElectricLow", "pbWidgetBigElectricAlarm"),
                pack.electricBars());
        assertEquals("tvWidgetBigOilMileage", pack.fuel());
        assertEquals(List.of("pbWidgetBigOilNormal", "pbWidgetBigOilLow", "pbWidgetBigOilAlarm"),
                pack.fuelBars());
        assertEquals("tvWidgetBigElectricStatus", pack.motion());
        assertEquals("tvWidgetBigTime", pack.time());

        var controls = pack.controls();
        assertNotNull(controls);
        assertTrue(controls.isIconButtons());
        assertTrue(controls.minutePrecision());
        assertEquals("llWidgetBigCar", controls.vehicleContainer());
        assertEquals(List.of("tvWidgetBigTime", "llWidgetBigTop", "ivWidgetBigCar", "rlWidgetBigContent"),
                controls.refreshViews());
        assertEquals(List.of("tvWidgetBigTime"), controls.loading());

        assertEquals(4, controls.slots().size());
        assertEquals("ivWidgetBigUnlock", controls.slots().get(0).container());
        assertEquals("ivWidgetBigUnlock", controls.slots().get(0).icon());
        assertEquals("ivWidgetBigLock", controls.slots().get(1).container());
        assertEquals("ivWidgetBigAir", controls.slots().get(2).container());
        assertEquals("ivWidgetBigTrunk", controls.slots().get(3).container());

        assertTrue(pack.matchesLayout("lpcar_widget_big"));
        assertFalse(pack.matchesLayout("alpha_widget_layout"));
        assertFalse(pack.matchesLayout("lpcar_widget_big_cannot_control"));

        var icons = controls.icons();
        assertEquals(new WidgetIcons.Match(CarAction.UNLOCK, "", null), icons.get("unlock_gray"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, "", ControlDirection.LOCK), icons.get("lock_gray"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN), icons.get("aircondition_gray"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE), icons.get("aircondition_green"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN), icons.get("trunk_gray"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE), icons.get("trunk_green"));
    }

    @Test public void readsBevAndErevTelemetryRelativeTimestampsAndRejectsNoShareOrRefreshingStates() throws Exception {
        BrandPack pack = BrandPack.parse(leapmotorJson());
        long now = LocalDateTime.of(2026, 12, 17, 17, 10, 35).atZone(ZONE).toInstant().toEpochMilli();

        Map<String, String> texts = new HashMap<>();
        Set<String> visible = new HashSet<>(List.of("llWidgetBigCar"));
        Map<String, Integer> bars = new HashMap<>();
        texts.put("tvWidgetBigName", "零跑C11增程");
        texts.put("tvWidgetBigElectricMileage", "245 km");
        texts.put("tvWidgetBigOilMileage", "620 km");
        texts.put("tvWidgetBigElectricStatus", "充电完成");
        texts.put("tvWidgetBigTime", "刚刚更新");
        bars.put("pbWidgetBigElectricNormal", 82);
        bars.put("pbWidgetBigOilNormal", 74);

        VehicleStatus erev = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> firstBar(bars, names), now, ZONE, true);
        assertEquals(Integer.valueOf(245), erev.electricKm());
        assertEquals(Integer.valueOf(82), erev.electricPercent());
        assertEquals(Integer.valueOf(620), erev.fuelKm());
        assertEquals(Integer.valueOf(74), erev.fuelPercent());
        assertEquals("充电完成", erev.motion());
        assertEquals(now, erev.updatedAt());

        // BEV-only vehicle + "更新于6分钟前" and "更新于2小时前"
        texts.remove("tvWidgetBigOilMileage");
        bars.remove("pbWidgetBigOilNormal");
        texts.put("tvWidgetBigTime", "更新于6分钟前");
        VehicleStatus minsAgo = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> firstBar(bars, names), now, ZONE, true);
        assertEquals(Integer.valueOf(245), minsAgo.electricKm());
        assertNull(minsAgo.fuelKm());
        assertNull(minsAgo.fuelPercent());
        assertEquals(now - 6 * 60_000L, minsAgo.updatedAt());

        texts.put("tvWidgetBigTime", "更新于2小时前");
        VehicleStatus hoursAgo = pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> firstBar(bars, names), now, ZONE, true);
        assertEquals(now - 2 * 3_600_000L, hoursAgo.updatedAt());

        // "正在刷新" intermediate text has no timestamp and returns EMPTY; no-share / guest layouts also return EMPTY
        texts.put("tvWidgetBigTime", "正在刷新");
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> firstBar(bars, names), now, ZONE, true));

        texts.put("tvWidgetBigTime", "刚刚更新");
        visible.add("llWidgetBigContent");
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> firstBar(bars, names), now, ZONE, true));
    }

    @Test public void supportsLeapmotorDedicatedUnlockVoiceCommands() throws Exception {
        BrandConfig leap = new BrandConfig(BrandPack.parse(leapmotorJson()));
        assertEquals(BrandConfig.LEAPMOTOR_NAMESPACE, leap.namespace);
        assertTrue(BrandConfig.knownVoiceNamespace(leap.namespace));
        assertTrue(MiHomeVoice.supported(leap.namespace));
        assertEquals(5, MiHomeVoice.commands(leap.namespace).length);

        MiHomeVoice miHome = new MiHomeVoice();
        var unlock = miHome.parse(leap, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "1", 1000L, "LEAPMOTOR_EXTERNAL:UNLOCK", null, null));
        assertNotNull(unlock);
        assertEquals(CarAction.UNLOCK, unlock.action());
        assertNull(unlock.direction());

        var lock = miHome.parse(leap, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "2", 1000L, "LEAPMOTOR_EXTERNAL:LOCK", null, null));
        assertNotNull(lock);
        assertEquals(CarAction.LOCK, lock.action());
        assertEquals(ControlDirection.LOCK, lock.direction());

        var climate = miHome.parse(leap, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "3", 1000L, "LEAPMOTOR_EXTERNAL:CLIMATE", null, null));
        assertNotNull(climate);
        assertEquals(CarAction.CLIMATE, climate.action());

        var trunk = miHome.parse(leap, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "4", 1000L, "LEAPMOTOR_EXTERNAL:TRUNK", null, null));
        assertNotNull(trunk);
        assertEquals(CarAction.TRUNK, trunk.action());

        // FIND is not on Leapmotor's 4x2 widget
        assertNull(miHome.parse(leap, new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, "5", 1000L, "LEAPMOTOR_EXTERNAL:FIND", null, null)));

        var oppo = new OppoVoiceAdapter().parse(leap,
                new VoiceAdapter.Notice(OppoVoiceAdapter.PACKAGE, "6", 1000L, "LEAPMOTOR_EXTERNAL:OPEN_CONFIRMATION", null, null));
        assertNotNull(oppo);
        assertEquals(ActionRouter.VoiceRoute.CONFIRMATION_PAGE, ActionRouter.classifyVoice(oppo, leap));
    }

    private static Integer firstBar(Map<String, Integer> bars, List<String> names) {
        for (String name : names) {
            if (bars.containsKey(name)) return bars.get(name);
        }
        return null;
    }
}
