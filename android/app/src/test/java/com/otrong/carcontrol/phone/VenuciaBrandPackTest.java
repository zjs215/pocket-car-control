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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class VenuciaBrandPackTest {
    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void venuciaBrandPackVerifiesSignatureAssetsMultiPowertrainTelemetryAndForegroundControls() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/venucia/v1/icon.webp"));
        assertEquals(256, BrandIcons.header(icon).width());
        assertEquals(256, BrandIcons.header(icon).height());
        byte[] preview = Files.readAllBytes(dir.resolve("assets/venucia/v1/preview.webp"));
        assertEquals(512, BrandIcons.header(preview).width());

        byte[] rawJson = Files.readAllBytes(dir.resolve("venucia.json"));
        byte[] signedBytes = Files.readAllBytes(dir.resolve("venucia-v1.brandpack"));
        JSONObject envelope = new JSONObject(new String(signedBytes, StandardCharsets.UTF_8));
        assertEquals("50d365f3cdc03364", envelope.getString("kid"));
        BrandPack pack = BrandPackStore.verified(signedBytes);
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()),
                pack);

        assertEquals("VENUCIA", pack.id());
        assertEquals("启辰", pack.name());
        assertEquals(1, pack.version());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("3.6.5", pack.officialVersionName());
        assertEquals("com.szlanyou.iov", pack.packageName());
        assertEquals("com.szlanyou.iov.shortcut.widget.ShortcutWidget1", pack.provider());
        assertEquals(365L, pack.officialVersion());
        assertEquals("6d25e59fc0d24b0f128aa85cad351a81bb55a5c504d88ed1877e0a7b6f696742", pack.certificate());
        assertEquals("shortcut_layout_app_widget_1", pack.layout());
        assertEquals(VehicleType.CAR, pack.vehicleType());
        assertFalse(pack.isTwoWheel());
        assertTrue(pack.controls().foregroundLaunch());
        assertEquals(4, pack.controls().slots().size());
        assertEquals(5, pack.controls().actionLabels().size());

        BrandConfig brand = new BrandConfig(pack);
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(brand));
        assertEquals(GenericKeyEligibility.UnavailableReason.FOREGROUND_LAUNCH_REQUIRED,
                GenericKeyEligibility.unavailableGuidance(brand, false, false, "").reason());
        assertEquals(BrandDirectory.GROUP_DONGFENG,
                BrandDirectory.resolveMeta("venucia", pack.name(), pack.packageName(), pack.vehicleType()).group());

        // Icon + label matches for 5 supported car controls; non-control page-jump items must not match
        Map<String, WidgetIcons.Match> icons = pack.controls().icons();
        Map<String, WidgetIcons.Match> textMatches = pack.controls().textMatches();
        assertNotNull(icons.get("car_lock_widget"));
        assertEquals(CarAction.LOCK, icons.get("car_lock_widget").action());
        assertEquals(CarAction.CLIMATE, icons.get("air_conditioner_widget").action());
        assertEquals(CarAction.WINDOW_OPEN, icons.get("car_window_widget").action());
        assertEquals(CarAction.FIND, icons.get("flashing_lights_widget").action());
        assertEquals(CarAction.LI_REMOTE, icons.get("start_authorization_widget").action());

        assertEquals(CarAction.LOCK, textMatches.get("车锁").action());
        assertEquals(ControlDirection.UNLOCK, textMatches.get("车锁").direction());
        assertEquals(ControlDirection.LOCK, textMatches.get("上锁").direction());
        assertEquals(CarAction.CLIMATE, textMatches.get("空调").action());
        assertEquals(CarAction.WINDOW_OPEN, textMatches.get("车窗").action());
        assertEquals(CarAction.FIND, textMatches.get("闪灯鸣笛").action());
        assertEquals(CarAction.LI_REMOTE, textMatches.get("启动授权").action());

        assertNull(textMatches.get("车辆位置"));
        assertNull(textMatches.get("能源中心"));
        assertNull(textMatches.get("优惠加油"));
        assertNull(textMatches.get("一键救援"));
        assertNull(textMatches.get("遥控泊车"));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 25, 7, 40).atZone(zone).toInstant().toEpochMilli();

        // 1. Unbound overlay (llNotBind visible) must be blocked
        Map<String, String> fuelSnap = Map.of(
                "tvCollectDate", "更新于 12-25 07:38",
                "tvMileage", "520",
                "tvOilFuelGauge", "72%");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> fuelSnap.getOrDefault(k, ""),
                Set.of("rlRoot", "llNotBind", "rlBind")::contains,
                bars -> null, now, zone, true));
        assertEquals("login_or_nocar_overlay", pack.diagnoseEmpty(
                k -> fuelSnap.getOrDefault(k, ""),
                Set.of("rlRoot", "llNotBind", "rlBind")::contains,
                bars -> null, now, zone, true));

        // 2. FB-261224-JPUS fuel vehicle snapshot (llOil visible, llEv & llHybrid GONE)
        VehicleStatus fuelReading = pack.read(
                k -> fuelSnap.getOrDefault(k, ""),
                Set.of("rlRoot", "rlBind", "llRefresh", "llOil")::contains,
                bars -> null, now, zone, true);
        assertEquals(Integer.valueOf(520), fuelReading.totalKm());
        assertEquals(Integer.valueOf(72), fuelReading.fuelPercent());
        assertNull(fuelReading.electricPercent());

        // 3. Pure EV reading (llEv visible, VX6)
        Map<String, String> evSnap = Map.of(
                "tvCollectDate", "更新于 12-25 07:39",
                "tvMileage", "450",
                "tvEvSoc", "85%");
        VehicleStatus evReading = pack.read(
                k -> evSnap.getOrDefault(k, ""),
                Set.of("rlRoot", "rlBind", "llRefresh", "llEv")::contains,
                bars -> null, now, zone, true);
        assertEquals(Integer.valueOf(450), evReading.totalKm());
        assertEquals(Integer.valueOf(85), evReading.electricPercent());
        assertNull(evReading.fuelPercent());

        // 4. PHEV / DD-i Hybrid reading (llHybrid visible + abnormal warning)
        Map<String, String> hybridSnap = Map.of(
                "tvCollectDate", "更新于 12-25 07:39",
                "tvMileage", "1020",
                "tvHybridFuelGauge", "80%",
                "tvHybridSoc", "64%",
                "tvAbnormal", "右前车门未关");
        VehicleStatus hybridReading = pack.read(
                k -> hybridSnap.getOrDefault(k, ""),
                Set.of("rlRoot", "rlBind", "llRefresh", "llHybrid", "tvAbnormal")::contains,
                bars -> null, now, zone, true);
        assertEquals(Integer.valueOf(1020), hybridReading.totalKm());
        assertEquals(Integer.valueOf(64), hybridReading.electricPercent());
        assertEquals(Integer.valueOf(80), hybridReading.fuelPercent());
        assertEquals("右前车门未关", hybridReading.motion());
    }
}
