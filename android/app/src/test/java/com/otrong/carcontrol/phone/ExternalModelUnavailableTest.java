package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ExternalModelUnavailableTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test public void detectsRoeweAdaptingVehicleModelStateAndExitsNeedsConfigurationLoop() throws Exception {
        // Reproduces FB-261223-VMPJ (Roewe 3.4.1 MiddleAppWidget after tapping Save in WidgetConfigureActivity):
        // middle_widget_nologin_layout is GONE, ll_middle_widget_vehicle_g25 is VISIBLE,
        // and tv_middle_widget_adapting_vehicle_model displays "车型适配中 待开放".
        assertTrue(BrandPack.isModelUnavailableStatus("车型适配中 待开放"));
        assertTrue(BrandPack.isModelUnavailableStatus("车型适配中 敬请期待"));
        assertTrue(BrandPack.isModelUnavailableStatus("当前车辆不支持远程控制"));
        assertTrue(BrandPack.isModelUnavailableStatus("暂时不支持此功能"));
        assertFalse(BrandPack.isModelUnavailableStatus("车门已锁"));
        assertFalse(BrandPack.isModelUnavailableStatus("--"));
        assertFalse(BrandPack.isModelUnavailableStatus(""));

        BrandPack roewe = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("roewe-v2.brandpack")));
        long now = LocalDateTime.of(2026, 12, 24, 1, 49, 32).atZone(ZONE).toInstant().toEpochMilli();
        Map<String, String> texts = Map.of(
                "tv_middle_widget_title", "--",
                "tv_middle_widget_mileage", "--",
                "tv_middle_widget_battery_level", "--",
                "tv_middle_widget_fuel_level", "--",
                "tv_middle_widget_adapting_vehicle_model", "车型适配中 待开放",
                "tv_middle_widget_update_str", "更新： 12-24 01:48");
        Set<String> visibleLoggedInUnsupported = Set.of(
                "middle_widget_normal_layout",
                "ll_middle_widget_vehicle_g25",
                "tv_middle_widget_adapting_vehicle_model",
                "middle_widget_refresh_data",
                "tv_middle_widget_update_str");

        assertEquals(VehicleStatus.EMPTY,
                roewe.read(k -> texts.getOrDefault(k, ""), visibleLoggedInUnsupported::contains,
                        names -> null, now, ZONE, true));
        assertEquals("model_unavailable",
                roewe.diagnoseEmpty(k -> texts.getOrDefault(k, ""), visibleLoggedInUnsupported::contains,
                        names -> null, now, ZONE, true));

        // When not logged in (middle_widget_nologin_layout visible), diagnoseEmpty still reports login_or_nocar_overlay
        Set<String> visibleNotLoggedIn = Set.of("middle_widget_nologin_layout", "ll_middle_widget_vehicle_g25");
        assertEquals("login_or_nocar_overlay",
                roewe.diagnoseEmpty(k -> texts.getOrDefault(k, ""), visibleNotLoggedIn::contains,
                        names -> null, now, ZONE, true));

        // Once showsUnavailable is true:
        // 1) needsConfiguration turns false even when provider has AppWidgetProviderInfo.configure
        assertFalse(WidgetConfigurationPolicy.needsConfiguration(true, true, false, true, false));
        // 2) Configure button remains available so multi-car owners can switch vehicles
        assertTrue(WidgetConfigurationPolicy.showsConfigureButton(false, false, true, true));
        // 3) Card status & hints explain official model limitation instead of looping "待配置荣威小组件"
        assertEquals("当前车辆不支持远程控制",
                WidgetConfigurationPolicy.mappingStatusOverride(true, false, true, false, "荣威", "上汽荣威"));
        assertEquals("官方小组件提示当前车辆暂不支持远程控制（如名下有其他已适配车辆，可点击下方「配置小组件」切换）",
                WidgetConfigurationPolicy.unavailableControlHint(true, "上汽荣威"));
        assertEquals("当前车辆在上汽荣威官方小组件中暂不支持远程控制，已切换展示官方卡片原貌",
                WidgetConfigurationPolicy.cockpitAutoRevealToast(true, "上汽荣威"));
    }
}
