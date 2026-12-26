package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class ConfirmationTest {
    @Test public void aConfirmationOnlyDispatchesOnceForItsNode() {
        Confirmation registry = new Confirmation();
        String token = registry.prepare("band-a", CarAction.CLIMATE, "card-1-air", 0);
        assertFalse(registry.consume("band-b", CarAction.CLIMATE, token, "card-1-air", 100));
        assertTrue(registry.consume("band-a", CarAction.CLIMATE, token, "card-1-air", 100));
        assertFalse(registry.consume("band-a", CarAction.CLIMATE, token, "card-1-air", 120));
    }

    @Test public void rejectsExpiredTokensAndChangedButtons() {
        Confirmation registry = new Confirmation();
        String expired = registry.prepare("band", CarAction.TRUNK, "mapped-trunk", 0);
        assertFalse(registry.consume("band", CarAction.TRUNK, expired, "mapped-trunk", Confirmation.LIFETIME_MS));
        String changed = registry.prepare("band", CarAction.LOCK, "unlock", 0);
        assertFalse(registry.consume("band", CarAction.LOCK, changed, "lock", 100));
        assertFalse(registry.consume("band", CarAction.LOCK, changed, "unlock", 110));
    }

    @Test public void switchingModesInvalidatesAConfirmation() {
        Confirmation registry = new Confirmation();
        String token = registry.prepare("band", CarAction.SENTRY, "sentry", 0);
        registry.clear();
        assertFalse(registry.consume("band", CarAction.SENTRY, token, "sentry", 50));
    }

    @Test public void onlyTheMatchingNodeAndTokenCanCancelAConfirmation() {
        Confirmation registry = new Confirmation();
        String one = registry.prepare("first", CarAction.CLIMATE, "climate", 0);
        String two = registry.prepare("second", CarAction.SENTRY, "sentry", 0);
        registry.cancel("first", two);
        registry.cancel("second", two);
        assertTrue(registry.consume("first", CarAction.CLIMATE, one, "climate", 50));
        assertFalse(registry.consume("second", CarAction.SENTRY, two, "sentry", 50));
    }

    @Test public void reconnectingTheSameWearableCannotReuseItsOldTicket() {
        Confirmation registry = new Confirmation();
        WearTransport.Session first = new WearTransport.Session(ModuleRegistry.Wear.SPP, "bt:watch", 1);
        WearTransport.Session second = new WearTransport.Session(ModuleRegistry.Wear.SPP, "bt:watch", 2);
        String token = registry.prepare(first.confirmationKey(), CarAction.TRUNK, "card-trunk", 0);
        registry.disconnect(first.confirmationKey());
        assertFalse(registry.consume(second.confirmationKey(), CarAction.TRUNK, token, "card-trunk", 10));
    }

    @Test public void theSameSlotOnAnotherBrandOrWithAnotherDirectionInvalidatesAV1Ticket() {
        Confirmation registry = new Confirmation();
        BrandAdapter.Target original = new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 3, 5, "slot",
                "fingerprint", "锁", "状态", ControlDirection.LOCK, null, 0);
        BrandAdapter.Target otherBrand = new BrandAdapter.Target(BrandConfig.Brand.GEELY, 3, 5, "slot",
                "fingerprint", "锁", "状态", ControlDirection.LOCK, null, 0);
        BrandAdapter.Target reversed = new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 3, 6, "slot",
                "fingerprint", "锁", "状态", ControlDirection.UNLOCK, null, 0);
        BrandAdapter.Target sameButtonRedrawn = new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 3, 6, "slot",
                "fingerprint", "锁", "状态", ControlDirection.LOCK, null, 0);
        String token = registry.prepare("band", CarAction.LOCK, original.key(), 0);
        assertFalse(registry.consume("band", CarAction.LOCK, token, otherBrand.key(), 10));
        token = registry.prepare("band", CarAction.LOCK, original.key(), 0);
        assertFalse(registry.consume("band", CarAction.LOCK, token, reversed.key(), 10));
        token = registry.prepare("band", CarAction.LOCK, original.key(), 0);
        assertTrue(registry.consume("band", CarAction.LOCK, token, sameButtonRedrawn.key(), 10));
    }

    @Test public void statelessQuickActionsAndLynkFunctionNamesAreIdentified() {
        BrandAdapter.Target lynkFind = new BrandAdapter.Target(BrandConfig.Brand.LYNKCO, 1, 1, "fr_kjck",
                "fp", "寻车", "", null, LynkWidgetIcons.Kind.FIND, 0);
        BrandAdapter.Target lynkEngine = new BrandAdapter.Target(BrandConfig.Brand.LYNKCO, 1, 1, "fr_kjck",
                "fp", "发动机", "", null, LynkWidgetIcons.Kind.ENGINE, 0);
        assertTrue(ConfirmationCoordinator.isStatelessQuickAction(CarAction.FIND, null));
        assertTrue(ConfirmationCoordinator.isStatelessQuickAction(CarAction.LYNK_KJCK, lynkFind));
        assertFalse(ConfirmationCoordinator.isStatelessQuickAction(CarAction.LYNK_KJCK, lynkEngine));
        assertEquals("车锁", LynkConfirmation.LOCK_TOGGLE.functionName());
        assertEquals("车锁", LynkConfirmation.LOCK.functionName());
        assertEquals("车锁", LynkConfirmation.UNLOCK.functionName());
        assertEquals("车窗微开", LynkConfirmation.VENT.functionName());
        assertEquals("车窗全开", LynkConfirmation.OPEN.functionName());
        assertEquals("车窗", LynkConfirmation.CLOSE.functionName());
        assertEquals("后备箱", LynkConfirmation.TRUNK_OPEN.functionName());
        assertEquals("天窗", LynkConfirmation.SUNROOF_OPEN.functionName());
        assertEquals("哨兵模式", LynkConfirmation.SENTRY_CLOSE.functionName());
        assertEquals("寻车", LynkConfirmation.FIND.functionName());
        assertEquals("发动机", LynkConfirmation.ENGINE.functionName());
        assertFalse(LynkConfirmation.FIND.matches("确认寻车"));
    }

    @Test public void lynkAutomaticLockConfirmationRequiresTheRequestedDirection() {
        var departure = LynkConfirmation.forLockDirection(ControlDirection.LOCK);
        var approach = LynkConfirmation.forLockDirection(ControlDirection.UNLOCK);
        assertTrue(departure.matches("确认闭锁车辆？"));
        assertFalse(departure.matches("确认解锁车门？"));
        assertTrue(approach.matches("确认解锁车门？"));
        assertFalse(approach.matches("确认闭锁车辆？"));
        assertFalse(approach.matches("确认车锁操作？"));
        assertNull(LynkConfirmation.forLockDirection(ControlDirection.OPEN));
    }

    @Test public void lynkOfficial433PromptsMatchVerifiedCategoriesAndDirections() {
        assertTrue(LynkConfirmation.CLIMATE_OPEN.matches("确认开启空调吗?"));
        assertTrue(LynkConfirmation.CLIMATE_OPEN.matches("是否确认打开空调？"));
        assertFalse(LynkConfirmation.CLIMATE_OPEN.matches("确认关闭空调吗?"));
        assertTrue(LynkConfirmation.CLIMATE_CLOSE.matches("确认关闭空调吗?"));
        assertTrue(LynkConfirmation.CLIMATE.matches("确认开启空调吗?"));
        assertTrue(LynkConfirmation.CLIMATE.matches("确认关闭空调吗?"));

        assertTrue(LynkConfirmation.ENGINE_OPEN.matches("确认启动引擎吗?"));
        assertTrue(LynkConfirmation.ENGINE_OPEN.matches("是否确认启动引擎？"));
        assertFalse(LynkConfirmation.ENGINE_OPEN.matches("确认关闭引擎吗?"));
        assertTrue(LynkConfirmation.ENGINE_CLOSE.matches("确认关闭引擎吗?"));
        assertTrue(LynkConfirmation.ENGINE.matches("确认启动引擎吗?"));

        assertTrue(LynkConfirmation.TRUNK_OPEN.matches("确认解锁后备箱吗?"));
        assertFalse(LynkConfirmation.TRUNK_OPEN.matches("确认关闭后备箱吗?"));
        assertTrue(LynkConfirmation.TRUNK_CLOSE.matches("确认关闭后备箱吗?"));
        assertFalse(LynkConfirmation.TRUNK_CLOSE.matches("确认打开后备箱吗?"));
        assertTrue(LynkConfirmation.TRUNK_TOGGLE.matches("确认解锁后备箱吗?"));
        assertTrue(LynkConfirmation.TRUNK_TOGGLE.matches("确认关闭尾门吗?"));

        assertTrue(LynkConfirmation.SUNROOF_OPEN.matches("确认打开天窗吗?"));
        assertFalse(LynkConfirmation.SUNROOF_OPEN.matches("确认关闭天窗吗?"));
        assertTrue(LynkConfirmation.SUNROOF_CLOSE.matches("确认关闭天窗吗?"));
        assertTrue(LynkConfirmation.SUNROOF.matches("确认打开天窗吗?"));
        assertTrue(LynkConfirmation.SUNROOF.matches("确认关闭天窗吗?"));

        assertTrue(LynkConfirmation.SUNSHADE.matches("确认打开遮阳帘吗？"));
        assertTrue(LynkConfirmation.SUNSHADE.matches("是否确认关闭遮阳帘？"));

        assertTrue(LynkConfirmation.HEAT_OPEN.matches("极速升温吗?"));
        assertTrue(LynkConfirmation.HEAT_OPEN.matches("是否确认打开极速升温？"));
        assertFalse(LynkConfirmation.HEAT_OPEN.matches("确认关闭极速升温吗?"));
        assertTrue(LynkConfirmation.HEAT_CLOSE.matches("确认关闭极速升温吗?"));
        assertTrue(LynkConfirmation.HEAT.matches("极速升温吗?"));
        assertTrue(LynkConfirmation.HEAT.matches("是否确认打开极速升温？"));

        assertTrue(LynkConfirmation.COOL_OPEN.matches("确认打开极速降温吗?"));
        assertFalse(LynkConfirmation.COOL_OPEN.matches("确认关闭极速降温吗?"));
        assertTrue(LynkConfirmation.COOL_CLOSE.matches("确认关闭快速降温吗?"));
        assertTrue(LynkConfirmation.COOL.matches("确认打开极速降温吗?"));
        assertTrue(LynkConfirmation.COOL.matches("极速降温吗?"));

        assertTrue(LynkConfirmation.PURIFY_OPEN.matches("是否确认打开座舱通风？"));
        assertFalse(LynkConfirmation.PURIFY_OPEN.matches("确认关闭座舱通风吗？"));
        assertTrue(LynkConfirmation.PURIFY_CLOSE.matches("确认关闭空气净化吗？"));
        assertTrue(LynkConfirmation.PURIFY.matches("是否确认打开座舱通风？"));

        assertTrue(LynkConfirmation.DEFROST_OPEN.matches("确定开启除霜吗？"));
        assertFalse(LynkConfirmation.DEFROST_OPEN.matches("确认关闭除霜吗？"));
        assertTrue(LynkConfirmation.DEFROST_CLOSE.matches("确认关闭除霜吗？"));
        assertTrue(LynkConfirmation.DEFROST.matches("确定开启除霜吗？"));

        assertTrue(LynkConfirmation.SENTRY_OPEN.matches("确认开启哨兵模式吗？"));
        assertFalse(LynkConfirmation.SENTRY_OPEN.matches("确认关闭哨兵模式吗"));
        assertTrue(LynkConfirmation.SENTRY_CLOSE.matches("确认关闭停车守卫吗"));
        assertTrue(LynkConfirmation.SENTRY.matches("确认开启哨兵模式吗？"));
        assertTrue(LynkConfirmation.SENTRY.matches("确认关闭哨兵模式吗"));
        assertTrue(LynkConfirmation.SENTRY.matches("确认开启停车守卫吗？"));
        assertTrue(LynkConfirmation.SENTRY.matches("确认关闭停车守卫吗"));

        assertTrue(LynkConfirmation.CHARGE_PORT.matches("确认打开充电口吗？"));
        assertTrue(LynkConfirmation.CHARGE_PORT.matches("是否确认打开充电口盖？"));

        var climateOpenTarget = new BrandAdapter.Target(BrandConfig.Brand.LYNKCO, 1, 2, "fr_window",
                "fp", "空调", "", ControlDirection.OPEN, LynkWidgetIcons.Kind.CLIMATE, 0);
        assertEquals(LynkConfirmation.CLIMATE_OPEN, ActionRouter.lynkConfirmationForTarget(climateOpenTarget));
        var lockUnlockTarget = new BrandAdapter.Target(BrandConfig.Brand.LYNKCO, 1, 2, "fr_kjck",
                "fp", "车锁", "", ControlDirection.UNLOCK, LynkWidgetIcons.Kind.CLOSED_LOCK, 0);
        assertEquals(LynkConfirmation.UNLOCK, ActionRouter.lynkConfirmationForTarget(lockUnlockTarget));
        var unknownLockTarget = new BrandAdapter.Target(BrandConfig.Brand.LYNKCO, 1, 2, "fr_unlock",
                "fp", "车锁", "", null, LynkWidgetIcons.Kind.LOCK, 0);
        assertEquals(LynkConfirmation.LOCK_TOGGLE,
                ActionRouter.expectedLynkVoiceConfirmation(unknownLockTarget, LynkConfirmation.LOCK_TOGGLE));
        assertEquals(LynkConfirmation.LOCK,
                ActionRouter.expectedLynkVoiceConfirmation(unknownLockTarget, LynkConfirmation.LOCK));
        assertEquals(LynkConfirmation.UNLOCK,
                ActionRouter.expectedLynkVoiceConfirmation(unknownLockTarget, LynkConfirmation.UNLOCK));
    }

    @Test public void allBrandsAlignWithGalaxySeamlessConfirmationDefaults() throws Exception {
        assertFalse(ConfirmationCoordinator.defaultWearable(BrandConfig.GALAXY, CarAction.FIND, null));
        assertTrue(ConfirmationCoordinator.defaultWearable(BrandConfig.GALAXY, CarAction.LOCK, null));
        assertFalse(ConfirmationCoordinator.defaultVoice(BrandConfig.GALAXY));
        assertFalse(ConfirmationCoordinator.defaultVoice(BrandConfig.LYNKCO));
        assertFalse(ConfirmationCoordinator.defaultAutomation(BrandConfig.GALAXY, CarAction.LOCK, null));
        assertFalse(ConfirmationCoordinator.defaultAutomation(BrandConfig.GALAXY, CarAction.CLIMATE, null));
        assertTrue(ConfirmationCoordinator.defaultAutomation(BrandConfig.GALAXY, CarAction.TRUNK, null));
        assertTrue(ConfirmationCoordinator.defaultAutomation(BrandConfig.GALAXY, CarAction.WINDOW_VENT, null));

        var dir = java.util.List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(java.nio.file.Path::of).filter(java.nio.file.Files::isDirectory).findFirst().orElseThrow();
        BrandConfig deepal = new BrandConfig(
                BrandPackStore.verified(java.nio.file.Files.readAllBytes(dir.resolve("deepal-v4.brandpack"))));
        assertTrue(deepal.externalControl());
        assertFalse(ConfirmationCoordinator.defaultWearable(deepal, CarAction.FIND, null));
        assertTrue(ConfirmationCoordinator.defaultWearable(deepal, CarAction.LOCK, null));
        assertFalse(ConfirmationCoordinator.defaultVoice(deepal));

        BrandConfig lixiang = new BrandConfig(
                BrandPackStore.verified(java.nio.file.Files.readAllBytes(dir.resolve("lixiang-v3.brandpack"))));
        assertTrue(lixiang.externalControl());
        assertFalse(ConfirmationCoordinator.defaultWearable(lixiang, CarAction.FIND, null));
        assertTrue(ConfirmationCoordinator.defaultWearable(lixiang, CarAction.LOCK, null));
        assertFalse(ConfirmationCoordinator.defaultVoice(lixiang));
        assertFalse(ConfirmationCoordinator.defaultAutomation(lixiang, CarAction.LOCK, null));
        assertTrue(ConfirmationCoordinator.defaultAutomation(lixiang, CarAction.LI_FRUNK, null));
        assertTrue(ConfirmationCoordinator.defaultAutomation(lixiang, CarAction.LI_REMOTE, null));

        assertEquals("confirm." + deepal.id + ".voice_direction_check",
                ConfirmationCoordinator.voiceDirectionCheckKey(deepal));
        assertEquals("confirm." + BrandConfig.GALAXY.id + ".voice_direction_check",
                ConfirmationCoordinator.voiceDirectionCheckKey(BrandConfig.GALAXY));
    }

    @Test public void strictRefreshAndSwitchStateCheckKeysAndLegacyFallback() throws Exception {
        java.nio.file.Path dir = java.nio.file.Path.of("..", "..", "brand-packs");
        if (!java.nio.file.Files.isDirectory(dir)) dir = java.nio.file.Path.of("brand-packs");
        BrandConfig byd = new BrandConfig(
                BrandPackStore.verified(java.nio.file.Files.readAllBytes(dir.resolve("byd-v1.brandpack"))));
        assertEquals("confirm." + byd.id + ".strict_refresh", ConfirmationCoordinator.strictRefreshKey(byd));
        assertEquals("confirm." + byd.id + ".switch_state_check", ConfirmationCoordinator.switchStateCheckKey(byd));
        assertEquals("confirm." + byd.id + ".voice_direction_check", ConfirmationCoordinator.voiceDirectionCheckKey(byd));

        java.util.Map<String, Boolean> map = new java.util.HashMap<>();
        android.content.SharedPreferences prefs = (android.content.SharedPreferences) java.lang.reflect.Proxy.newProxyInstance(
                android.content.SharedPreferences.class.getClassLoader(),
                new Class<?>[]{android.content.SharedPreferences.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "contains" -> map.containsKey(args[0]);
                    case "getBoolean" -> map.getOrDefault(args[0], (Boolean) args[1]);
                    default -> throw new UnsupportedOperationException(method.getName());
                });

        // strictRefresh defaults to false (seamless instant dispatch like Galaxy); switchStateCheck defaults to true
        assertFalse(ConfirmationCoordinator.readStrictRefresh(prefs, byd));
        assertFalse(ConfirmationCoordinator.readStrictRefresh(prefs, BrandConfig.GALAXY));
        assertTrue(ConfirmationCoordinator.readSwitchStateCheck(prefs, byd));

        // Legacy voice_direction_check=false is honored when new key is absent
        map.put(ConfirmationCoordinator.voiceDirectionCheckKey(byd), false);
        assertFalse(ConfirmationCoordinator.readSwitchStateCheck(prefs, byd));

        // Explicit switch_state_check overrides legacy key
        map.put(ConfirmationCoordinator.switchStateCheckKey(byd), true);
        assertTrue(ConfirmationCoordinator.readSwitchStateCheck(prefs, byd));

        // Strict refresh opt-in is independent per brand
        map.put(ConfirmationCoordinator.strictRefreshKey(byd), true);
        assertTrue(ConfirmationCoordinator.readStrictRefresh(prefs, byd));
        assertFalse(ConfirmationCoordinator.readStrictRefresh(prefs, BrandConfig.GALAXY));
    }

    @Test public void refreshAcceptanceAllowsTenMinuteWindowAndCachedFreshFallback() {
        long t0 = 1_700_000_000_000L;
        // Normal refreshed response within 10 minutes
        assertTrue(ActionRouter.canAcceptRefreshResult("refreshed", true, true, t0, t0, 180_000L, 1_500L));
        // 9-second timeout ("cached" at ~9015ms) automatically falls back when card is healthy and <= 10 min old
        assertTrue(ActionRouter.canAcceptRefreshResult("cached", true, true, t0, t0, 90_000L, 9_020L));
        assertTrue(ActionRouter.canAcceptRefreshResult("cached", true, false, t0, t0, 600_000L, 9_020L));
        // Rejected when card is still loading / unhealthy (canUseCachedCard == false)
        assertFalse(ActionRouter.canAcceptRefreshResult("cached", false, true, t0, t0, 60_000L, 9_020L));
        // Rejected when reading is older than 10 minutes (> 600_000 ms)
        assertFalse(ActionRouter.canAcceptRefreshResult("cached", true, true, t0, t0, 600_001L, 9_020L));
        assertFalse(ActionRouter.canAcceptRefreshResult("refreshed", true, true, t0, t0 + 60_000L, 600_001L, 1_500L));
        // Rejected when callback exceeds guard limit
        assertFalse(ActionRouter.canAcceptRefreshResult("cached", true, true, t0, t0, 60_000L, 10_501L));
    }

    @Test public void refreshFailureMessageDistinguishesTimeoutAndStaleData() {
        assertEquals("比亚迪刷新超时（9 秒未回帧），请稍后重试",
                ActionRouter.refreshFailureMessage("比亚迪", "cached", 9_020L, 60_000L));
        assertEquals("比亚迪刷新超时（9 秒未回帧）且车况已超过 10 分钟，请稍后重试",
                ActionRouter.refreshFailureMessage("比亚迪", "cached", 9_020L, 600_001L));
        assertEquals("比亚迪车况数据已过期（超过 10 分钟），请稍后重试",
                ActionRouter.refreshFailureMessage("比亚迪", "refreshed", 1_200L, 600_001L));
        assertEquals("比亚迪车况数据已过期（超过 10 分钟），请稍后重试",
                ActionRouter.refreshFailureMessage("比亚迪", "refreshed", 1_200L, -1L));
        assertEquals("比亚迪车况未更新，请稍后重试",
                ActionRouter.refreshFailureMessage("比亚迪", "blocked", 1_200L, 5_000L));
    }
}
