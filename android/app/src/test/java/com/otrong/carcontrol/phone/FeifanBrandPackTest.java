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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class FeifanBrandPackTest {
    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void feifanBrandPackVerifiesSignatureAssetsReadOnlyMediumWidgetTelemetryAndVisitorGate() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/feifan/v1/icon.webp"));
        assertEquals(256, BrandIcons.header(icon).width());
        assertEquals(256, BrandIcons.header(icon).height());
        byte[] preview = Files.readAllBytes(dir.resolve("assets/feifan/v1/preview.webp"));
        assertEquals(512, BrandIcons.header(preview).width());

        byte[] rawJson = Files.readAllBytes(dir.resolve("feifan.json"));
        byte[] signedBytes = Files.readAllBytes(dir.resolve("feifan-v1.brandpack"));
        JSONObject envelope = new JSONObject(new String(signedBytes, StandardCharsets.UTF_8));
        assertEquals("50d365f3cdc03364", envelope.getString("kid"));
        BrandPack pack = BrandPackStore.verified(signedBytes);
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()),
                pack);

        assertEquals("FEIFAN", pack.id());
        assertEquals("飞凡汽车", pack.name());
        assertEquals(1, pack.version());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("4.3.2", pack.officialVersionName());
        assertEquals("com.saicmotor.r", pack.packageName());
        assertEquals("com.rcar.module.launcherwidget.widget.VehicleMediumLauncherWidget", pack.provider());
        assertEquals(20261130L, pack.officialVersion());
        assertEquals("61d7d1518588158a3fad3058595feabcc4d61c05a73190700eb900deeabf9a68", pack.certificate());
        assertEquals("launcherwidget_appwidget_vehicle_medium", pack.layout());
        assertEquals(VehicleType.CAR, pack.vehicleType());
        assertFalse(pack.isTwoWheel());
        assertNull(pack.controls());
        assertNull(pack.ownerButtons());
        assertEquals(List.of("iv_vehicle_logo"), WidgetTree.knownBrandVehicleImageIds("FEIFAN", pack));
        assertEquals(List.of("车况"), BrandResourceCenter.deriveFeatures(pack));

        BrandConfig brand = new BrandConfig(pack);
        assertTrue(brand.readOnly());
        assertEquals(0, brand.slots.size());
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(brand));
        assertFalse(GenericKeyEligibility.supportsBrand(brand));
        assertEquals(BrandDirectory.GROUP_SAIC,
                BrandDirectory.resolveMeta("feifan", pack.name(), pack.packageName(), pack.vehicleType()).group());

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 25, 11, 20).atZone(zone).toInstant().toEpochMilli();

        // 1. Visitor / unlogged overlay (layout_visitor_view visible, layout_content GONE) must be blocked
        Map<String, String> visitorTexts = Map.of(
                "tv_tip", "未登录，点击查看爱车",
                "tv_mileage", "450km",
                "tv_battery", "55%",
                "tv_update_time", "12-25 11:17");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> visitorTexts.getOrDefault(k, ""),
                Set.of("layout_widget", "layout_visitor_view", "tv_tip")::contains,
                bars -> 55, now, zone, true));
        assertEquals("owner_panel_hidden", pack.diagnoseEmpty(
                k -> visitorTexts.getOrDefault(k, ""),
                Set.of("layout_widget", "layout_visitor_view", "tv_tip")::contains,
                bars -> 55, now, zone, true));

        // 2. Login overlay visible simultaneously with layout_content must still be blocked
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> visitorTexts.getOrDefault(k, ""),
                Set.of("layout_widget", "layout_visitor_view", "layout_content")::contains,
                bars -> 55, now, zone, true));
        assertEquals("login_or_nocar_overlay", pack.diagnoseEmpty(
                k -> visitorTexts.getOrDefault(k, ""),
                Set.of("layout_widget", "layout_visitor_view", "layout_content")::contains,
                bars -> 55, now, zone, true));

        // 3. Real FB-261225-DPDX owner snapshot (layout_content visible, layout_visitor_view & tv_tip GONE)
        Map<String, String> ownerSnap = Map.of(
                "tv_mileage", "450km",
                "tv_battery", "55%",
                "tv_update_time", "12-25 11:17");
        Set<String> ownerVisible = Set.of(
                "layout_widget", "layout_content", "layout_mileage",
                "tv_mileage", "tv_battery", "progress_bar_battery",
                "tv_update_time", "iv_vehicle_logo", "layout_sign_in", "layout_function_button");
        VehicleStatus reading = pack.read(
                k -> ownerSnap.getOrDefault(k, ""),
                ownerVisible::contains,
                bars -> bars.contains("progress_bar_battery") ? 55 : null,
                now, zone, true);
        assertEquals(Integer.valueOf(450), reading.totalKm());
        assertEquals(Integer.valueOf(450), reading.electricKm());
        assertEquals(Integer.valueOf(55), reading.electricPercent());
        assertNull(reading.fuelKm());
        assertNull(reading.fuelPercent());
        assertEquals("", reading.motion());
        assertTrue(reading.updatedAt() > 0L);

        // 4. Battery ProgressBar fallback when tv_battery text is omitted
        Map<String, String> barFallbackSnap = Map.of(
                "tv_mileage", "380km",
                "tv_update_time", "12-25 11:18");
        VehicleStatus barReading = pack.read(
                k -> barFallbackSnap.getOrDefault(k, ""),
                ownerVisible::contains,
                bars -> bars.contains("progress_bar_battery") ? 68 : null,
                now, zone, true);
        assertEquals(Integer.valueOf(380), barReading.electricKm());
        assertEquals(Integer.valueOf(68), barReading.electricPercent());
    }
}
