package com.otrong.carcontrol.phone;

import android.appwidget.AppWidgetManager;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class MiHomeCommandListTest {
    @Test public void fourVisibleSlotsAndCommandsStayAligned() {
        for (var brand : List.of(BrandConfig.GEELY, BrandConfig.ZEEKR)) {
            var slots = brand.slots;
            var fourth = brand == BrandConfig.GEELY ? CarAction.WINDOW_VENT : CarAction.TRUNK;
            var snapshot = MiHomeCommandList.read(brand, CARD, true, Set.copyOf(slots), Map.of(
                    CarAction.LOCK, control(brand, CARD, slots.get(0), ControlDirection.LOCK, null),
                    CarAction.CLIMATE, control(brand, CARD, slots.get(1), ControlDirection.OPEN, null),
                    CarAction.FIND, control(brand, CARD, slots.get(2), null, null),
                    fourth, control(brand, CARD, slots.get(3), brand == BrandConfig.GEELY ? ControlDirection.CLOSE : null, null)));
            assertEquals(4, snapshot.functions().size());
            for (String code : List.of("LOCK", "LOCK_TOGGLE", "CLIMATE", "FIND",
                    brand == BrandConfig.GEELY ? "WINDOW_TOGGLE" : "TRUNK_TOGGLE")) {
                assertEquals("已配置", status(snapshot, brand.namespace + ":" + code));
            }
            if (brand == BrandConfig.GEELY) {
                assertEquals("已配置 · 当前方向不可用", status(snapshot, "GEELY_V1:WINDOW_VENT"));
                assertEquals("已配置", status(snapshot, "GEELY_V1:WINDOW_CLOSE"));
            }
        }
    }

    private static final int CARD = 17;

    @Test public void rereadReplacesConfigurationAndSeparatesLockDirectionFromPresence() {
        BrandConfig brand = BrandConfig.GALAXY;
        String first = brand.slots.get(0);
        var before = MiHomeCommandList.read(brand, CARD, true, Set.of(first),
                Map.of(CarAction.LOCK, control(brand, CARD, first, ControlDirection.UNLOCK, null)));
        assertEquals(List.of("车锁"), before.functions());
        assertEquals("已配置", status(before, "GALAXY_V1:LOCK_TOGGLE"));
        assertEquals("已配置", status(before, "GALAXY_V1:UNLOCK"));
        assertEquals("已配置 · 当前方向不可用", status(before, "GALAXY_V1:LOCK"));
        assertEquals("未配置", status(before, "GALAXY_V1:FIND"));

        var after = MiHomeCommandList.read(brand, CARD, true, Set.of(first),
                Map.of(CarAction.FIND, control(brand, CARD, first, null, null)));
        assertEquals(List.of("寻车"), after.functions());
        assertEquals("未配置", status(after, "GALAXY_V1:LOCK_TOGGLE"));
        assertEquals("未配置", status(after, "GALAXY_V1:UNLOCK"));
        assertEquals("已配置", status(after, "GALAXY_V1:FIND"));
    }

    @Test public void galaxyCloseCodeUsesEitherWindowSlotWithoutChangingTheOpeningCodes() {
        BrandConfig brand = BrandConfig.GALAXY;
        String vent = brand.slots.get(0);
        String full = brand.slots.get(1);
        var ventOpen = control(brand, CARD, vent, ControlDirection.OPEN, null);
        var ventClose = control(brand, CARD, vent, ControlDirection.CLOSE, null);
        var fullOpen = control(brand, CARD, full, ControlDirection.OPEN, null);
        var fullClose = control(brand, CARD, full, ControlDirection.CLOSE, null);

        var vented = MiHomeCommandList.read(brand, CARD, true, Set.of(vent),
                Map.of(CarAction.WINDOW_VENT, ventClose));
        assertEquals("已配置", status(vented, "GALAXY_V1:WINDOW_TOGGLE"));
        assertEquals("已配置", status(vented, "GALAXY_V1:WINDOW_CLOSE"));
        assertEquals("已配置 · 当前方向不可用", status(vented, "GALAXY_V1:WINDOW_VENT"));
        assertEquals("未配置", status(vented, "GALAXY_V1:WINDOW_OPEN"));

        var fullyOpen = MiHomeCommandList.read(brand, CARD, true, Set.of(vent, full),
                Map.of(CarAction.WINDOW_VENT, ventOpen, CarAction.WINDOW_OPEN, fullClose));
        assertEquals("已配置", status(fullyOpen, "GALAXY_V1:WINDOW_TOGGLE"));
        assertEquals("已配置", status(fullyOpen, "GALAXY_V1:WINDOW_CLOSE"));

        var closed = MiHomeCommandList.read(brand, CARD, true, Set.of(vent, full),
                Map.of(CarAction.WINDOW_VENT, ventOpen, CarAction.WINDOW_OPEN, fullOpen));
        assertEquals("已配置", status(closed, "GALAXY_V1:WINDOW_TOGGLE"));
        assertEquals("已配置 · 当前方向不可用", status(closed, "GALAXY_V1:WINDOW_CLOSE"));
        assertEquals("已配置", status(closed, "GALAXY_V1:WINDOW_OPEN"));
        assertEquals("已配置", status(closed, "GALAXY_V1:WINDOW_VENT"));
    }

    @Test public void unreadableAndPartialCardsDoNotAssertAbsence() {
        BrandConfig brand = BrandConfig.GEELY;
        String first = brand.slots.get(0);
        String second = brand.slots.get(1);
        var live = Map.of(CarAction.LOCK, control(brand, CARD, first, null, null),
                CarAction.CLIMATE, new BrandAdapter.Control(null, "加载中"));
        var partial = MiHomeCommandList.read(brand, CARD, true, Set.of(first, second), live);
        assertEquals(MiHomeCommandList.CardState.PARTIAL, partial.state());
        assertEquals("已配置 · 当前方向待确认", status(partial, "GEELY_V1:LOCK_TOGGLE"));
        assertEquals("已配置 · 当前方向待确认", status(partial, "GEELY_V1:LOCK"));
        assertEquals("配置待确认", status(partial, "GEELY_V1:CLIMATE"));

        var unreadable = MiHomeCommandList.read(brand, CARD, false, Set.of(first), live);
        assertEquals(MiHomeCommandList.CardState.UNREADABLE, unreadable.state());
        assertTrue(unreadable.functions().isEmpty());
        assertEquals("配置待确认", status(unreadable, "GEELY_V1:LOCK_TOGGLE"));
        assertEquals("配置待确认", status(unreadable, "GEELY_V1:LOCK"));
        var unbound = MiHomeCommandList.read(brand, AppWidgetManager.INVALID_APPWIDGET_ID, false, Set.of(), Map.of());
        assertEquals("未绑定小组件", status(unbound, "GEELY_V1:LOCK_TOGGLE"));
        assertEquals("未绑定小组件", status(unbound, "GEELY_V1:LOCK"));
        assertEquals("仅测试通知接收", status(unbound, "GEELY_V1:TEST"));
    }

    @Test public void lynkReadsCategoryInsteadOfSlotAndFlagsDuplicateRoutes() {
        BrandConfig brand = BrandConfig.LYNKCO;
        String first = brand.slots.get(0);
        String second = brand.slots.get(1);
        var live = Map.of(CarAction.LYNK_UNLOCK, control(brand, CARD, first, null, LynkWidgetIcons.Kind.FIND),
                CarAction.LYNK_WINDOW, control(brand, CARD, second, null, LynkWidgetIcons.Kind.FIND));
        var state = MiHomeCommandList.read(brand, CARD, true, Set.of(first, second), live);
        assertEquals(List.of("寻车"), state.functions());
        assertEquals("已配置 · 有多个同类按钮", status(state, "LYNKCO_V1:FIND"));
        assertEquals("未配置", status(state, "LYNKCO_V1:LOCK_TOGGLE"));
        assertEquals("未配置", status(state, "LYNKCO_V1:LOCK"));
        assertEquals("未配置", status(state, "LYNKCO_V1:UNLOCK"));

        String third = brand.slots.get(2);
        String fourth = brand.slots.get(3);
        var withClimate = MiHomeCommandList.read(brand, CARD, true, Set.of(first, second, third, fourth), Map.of(
                CarAction.LYNK_UNLOCK, control(brand, CARD, first, ControlDirection.OPEN, LynkWidgetIcons.Kind.ENGINE),
                CarAction.LYNK_WINDOW, control(brand, CARD, second, ControlDirection.OPEN, LynkWidgetIcons.Kind.CLIMATE),
                CarAction.LYNK_KJCK, control(brand, CARD, third, ControlDirection.UNLOCK, LynkWidgetIcons.Kind.CLOSED_LOCK),
                CarAction.LYNK_CCQK, control(brand, CARD, fourth, null, LynkWidgetIcons.Kind.HEAT)));
        assertEquals(Set.of("发动机", "空调", "车锁", "快速升温"), Set.copyOf(withClimate.functions()));
        assertEquals("已配置", status(withClimate, "LYNKCO_V1:ENGINE"));
        assertEquals("已配置", status(withClimate, "LYNKCO_V1:ENGINE_OPEN"));
        assertEquals("已配置 · 当前方向不可用", status(withClimate, "LYNKCO_V1:ENGINE_CLOSE"));
        assertEquals("已配置", status(withClimate, "LYNKCO_V1:CLIMATE"));
        assertEquals("已配置", status(withClimate, "LYNKCO_V1:CLIMATE_OPEN"));
        assertEquals("已配置 · 当前方向不可用", status(withClimate, "LYNKCO_V1:CLIMATE_CLOSE"));
        assertEquals("已配置", status(withClimate, "LYNKCO_V1:LOCK_TOGGLE"));
        assertEquals("已配置", status(withClimate, "LYNKCO_V1:UNLOCK"));
        assertEquals("已配置 · 当前方向不可用", status(withClimate, "LYNKCO_V1:LOCK"));
        assertEquals("已配置", status(withClimate, "LYNKCO_V1:HEAT"));
        assertEquals("已配置 · 当前方向待确认", status(withClimate, "LYNKCO_V1:HEAT_OPEN"));
        assertEquals("已配置 · 当前方向待确认", status(withClimate, "LYNKCO_V1:HEAT_CLOSE"));
    }

    @Test public void lynkWindowOpenVentAndCloseCoexistWithWindowToggle() {
        BrandConfig brand = BrandConfig.LYNKCO;
        String first = brand.slots.get(0);
        String second = brand.slots.get(1);
        String third = brand.slots.get(2);
        String fourth = brand.slots.get(3);
        var controls = Map.of(
                CarAction.LYNK_UNLOCK, control(brand, CARD, first, ControlDirection.OPEN, LynkWidgetIcons.Kind.WINDOW),
                CarAction.LYNK_WINDOW, control(brand, CARD, second, ControlDirection.CLOSE, LynkWidgetIcons.Kind.WINDOW_VENT),
                CarAction.LYNK_KJCK, control(brand, CARD, third, ControlDirection.OPEN, LynkWidgetIcons.Kind.TRUNK),
                CarAction.LYNK_CCQK, control(brand, CARD, fourth, ControlDirection.CLOSE, LynkWidgetIcons.Kind.SENTRY));
        var snap = MiHomeCommandList.read(brand, CARD, true, Set.of(first, second, third, fourth), controls);
        // With both full window and vent window on the card, WINDOW_TOGGLE warns of multiple window buttons,
        // while WINDOW_OPEN targets full window, WINDOW_VENT targets vent window, and WINDOW_CLOSE picks the open vent slot!
        assertEquals("已配置 · 有多个同类按钮", status(snap, "LYNKCO_V1:WINDOW_TOGGLE"));
        assertEquals("已配置", status(snap, "LYNKCO_V1:WINDOW_OPEN"));
        assertEquals("已配置 · 当前方向不可用", status(snap, "LYNKCO_V1:WINDOW_VENT"));
        assertEquals("已配置", status(snap, "LYNKCO_V1:WINDOW_CLOSE"));

        var closeSelection = ActionRouter.selectLynkVoiceControl(
                controls, LynkConfirmation.CLOSE, ControlDirection.CLOSE);
        assertFalse(closeSelection.ambiguous());
        assertEquals(CarAction.LYNK_WINDOW, closeSelection.action());

        assertEquals("已配置", status(snap, "LYNKCO_V1:TRUNK_TOGGLE"));
        assertEquals("已配置", status(snap, "LYNKCO_V1:TRUNK_OPEN"));
        assertEquals("已配置 · 当前方向不可用", status(snap, "LYNKCO_V1:TRUNK_CLOSE"));
        assertEquals("已配置", status(snap, "LYNKCO_V1:SENTRY"));
        assertEquals("已配置 · 当前方向不可用", status(snap, "LYNKCO_V1:SENTRY_OPEN"));
        assertEquals("已配置", status(snap, "LYNKCO_V1:SENTRY_CLOSE"));
    }

    @Test public void switchesNamespaceAndExcludesTargetsFromAnotherBrandOrCard() {
        BrandConfig brand = BrandConfig.GEELY;
        String first = brand.slots.get(0);
        String second = brand.slots.get(1);
        var stale = Map.of(CarAction.LOCK, control(BrandConfig.GALAXY, CARD, first, null, null),
                CarAction.FIND, control(brand, CARD + 1, second, null, null));
        var geely = MiHomeCommandList.read(brand, CARD, true, Set.of(first, second), stale);
        assertTrue(geely.functions().isEmpty());
        assertTrue(geely.rows().stream().allMatch(row -> row.code().startsWith("GEELY_V1:")));
        assertTrue(geely.rows().stream().anyMatch(row -> row.code().equals("GEELY_V1:LOCK_TOGGLE")));

        String zeekrSlot = BrandConfig.ZEEKR.slots.get(0);
        var zeekr = MiHomeCommandList.read(BrandConfig.ZEEKR, CARD, true, Set.of(zeekrSlot),
                Map.of(CarAction.FIND, control(BrandConfig.ZEEKR, CARD, zeekrSlot, null, null)));
        assertEquals(List.of("寻车"), zeekr.functions());
        assertEquals("已配置", status(zeekr, "ZEEKR_V1:FIND"));
        assertEquals("未配置", status(zeekr, "ZEEKR_V1:LOCK"));
        assertEquals("仅测试通知接收", status(zeekr, "ZEEKR_V1:TEST"));
    }

    private static BrandAdapter.Control control(BrandConfig brand, int cardId, String slot,
                                                ControlDirection direction, LynkWidgetIcons.Kind icon) {
        return new BrandAdapter.Control(new BrandAdapter.Target(brand.brand, cardId, 1, slot, "", "", "",
                direction, icon, 0), "");
    }

    private static String status(MiHomeCommandList.Snapshot snapshot, String code) {
        return snapshot.rows().stream().filter(row -> row.code().equals(code)).findFirst().orElseThrow().status();
    }
}
