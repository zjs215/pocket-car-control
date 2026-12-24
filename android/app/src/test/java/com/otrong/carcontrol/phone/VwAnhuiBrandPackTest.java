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

public final class VwAnhuiBrandPackTest {
    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void vwAnhuiBrandPackVerifiesSignatureAssetsAndControlOnlySemantics() throws Exception {
        Path dir = brandPacks();
        byte[] icon = Files.readAllBytes(dir.resolve("assets/vwanhui/v1/icon.webp"));
        assertEquals(256, BrandIcons.header(icon).width());
        assertEquals(256, BrandIcons.header(icon).height());
        byte[] preview = Files.readAllBytes(dir.resolve("assets/vwanhui/v1/preview.webp"));
        assertEquals(512, BrandIcons.header(preview).width());

        byte[] rawJson = Files.readAllBytes(dir.resolve("vwanhui.json"));
        byte[] signedBytes = Files.readAllBytes(dir.resolve("vwanhui-v1.brandpack"));
        JSONObject envelope = new JSONObject(new String(signedBytes, StandardCharsets.UTF_8));
        assertEquals("50d365f3cdc03364", envelope.getString("kid"));
        BrandPack pack = BrandPackStore.verified(signedBytes);
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()),
                pack);

        assertEquals("VWANHUI", pack.id());
        assertEquals("大众安徽", pack.name());
        assertEquals(VehicleType.CAR, pack.vehicleType());
        assertFalse(pack.isTwoWheel());
        assertEquals(232, pack.minPhoneVersionCode());
        assertEquals("com.dssomobile.oneApp", pack.packageName());
        assertEquals("com.dssomobile.oneapp.app.app.cea_mm_widget.widget.cea_mm.widget_provider.big.OneAppWidgetBigProvider",
                pack.provider());
        assertEquals(342014160L, pack.officialVersion());
        assertEquals("1be5a57a9fddcc0edef663feaa27f8043e4ffcaee84cb888f3fe603d12736a89", pack.certificate());
        assertFalse(pack.controls().foregroundLaunch());
        assertTrue(pack.matchesLayout("ids_widget_layout_big"));
        assertTrue(pack.matchesLayout("ids_widget_layout_mid"));
        assertTrue(pack.matchesLayout("car_layout_big_new"));
        assertTrue(pack.matchesLayout("car_layout_mid_new"));
        assertEquals(4, pack.controls().slots().size());
        assertEquals(3, pack.controls().actionLabels().size());
        assertFalse(pack.controls().actionLabels().containsKey(CarAction.CHARGE_PORT));

        Map<String, WidgetIcons.Match> textMatches = pack.controls().textMatches();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, ""), textMatches.get("车锁"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, ""), textMatches.get("寻车"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, ""), textMatches.get("空调"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN), textMatches.get("开启空调"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE), textMatches.get("关闭空调"));

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 24, 22, 10).atZone(zone).toInstant().toEpochMilli();

        // Not-logged-in snapshot state must be blocked
        VehicleStatus noLogin = pack.read(
                id -> "tv_app_model_name".equals(id) ? "ID.UNYX" : "",
                Set.of("widget_root", "ll_status_no_login", "tv_status_no_login")::contains,
                ids -> null,
                now,
                zone,
                true);
        assertEquals(VehicleStatus.EMPTY, noLogin);

        // No-network overlay must be blocked
        VehicleStatus noNet = pack.read(
                id -> "tv_app_model_name".equals(id) ? "ID.UNYX" : "",
                Set.of("widget_root", "ll_status_login", "ll_status_no_net", "ll_function")::contains,
                ids -> null,
                now,
                zone,
                true);
        assertEquals(VehicleStatus.EMPTY, noNet);

        // Logged-in control-only card without battery/range/timestamp text must succeed via host_observed
        Set<String> loggedInViews = Set.of(
                "widget_root", "ll_status_login", "tv_app_model_name",
                "ll_function", "tv_update",
                "ll_function_2", "tv_update_2",
                "ll_function_3", "tv_update_3",
                "ll_function_4", "tv_update_4");
        VehicleStatus status = pack.read(
                id -> switch (id) {
                    case "tv_app_model_name" -> "ID.UNYX";
                    case "tv_update" -> "车锁";
                    case "tv_update_2" -> "寻车";
                    case "tv_update_3" -> "空调";
                    case "tv_update_4" -> "充电中心";
                    default -> "";
                },
                loggedInViews::contains,
                ids -> null,
                now,
                zone,
                true);
        assertTrue(status.updatedAt() > 0L);
        assertNull(status.totalKm());
        assertNull(status.electricKm());
        assertNull(status.fuelKm());
        assertNull(status.electricPercent());
        assertNull(status.fuelPercent());
        assertEquals("大众安徽车控", status.motion());
        assertEquals(now, status.updatedAt());

        assertEquals(BrandDirectory.GROUP_VW_ANHUI,
                BrandDirectory.resolveMeta("vwanhui", pack.name(), pack.packageName(), pack.vehicleType()).group());
    }
}
