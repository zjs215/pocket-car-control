package com.otrong.carcontrol.phone;

import android.appwidget.AppWidgetManager;
import android.content.SharedPreferences;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public final class BrandSwitchPreservationTest {

    @Test
    public void galaxyToLynkAndBackPreservesConfigsBluetoothKeysAndEnforcesDisarmedBoundary() {
        InMemoryPreferences prefs = new InMemoryPreferences();
        InMemoryPreferences lynkPlanPrefs = new InMemoryPreferences();
        ModuleSettings modules = new ModuleSettings(prefs.asSharedPreferences());

        // 1. Configure Brand A (GALAXY) with widget card, authorization, voice, Bluetooth key, unlock plans, and custom prefs.
        modules.selectBrand(BrandConfig.GALAXY, false);
        SharedPreferences main = prefs.asSharedPreferences();
        SharedPreferences lynkPlans = lynkPlanPrefs.asSharedPreferences();

        String galaxyCardsJson = "[{\"id\":101,\"bindings\":[{\"slot\":\"wgFun1Container\","
                + "\"fingerprint\":\"fp_lock\",\"action\":\"lock\",\"lockState\":\"locked\"}]}]";
        main.edit()
                .putString(BrandConfig.GALAXY.cardsKey, galaxyCardsJson)
                .putInt("armedCardId", 101)
                .putString("armedBrand", BrandConfig.GALAXY.id)
                .putBoolean("miHomeVoiceEnabled", true)
                .putBoolean("voice.oppo.GALAXY", true)
                .putBoolean("confirm.GALAXY.lock.wearable", false)
                .putBoolean("confirm.GALAXY.lock.voice", true)
                .putString("vehicleName", "银河E5")
                .putBoolean("quickTilesEnabled", true)
                .putBoolean("bluetoothKey.pauseWhileCharging", false)
                .putBoolean("bluetoothKey.smartNetwork", true)
                .putBoolean("bluetoothKey.networkSuppressionEnabled", true)
                .putString("bluetoothKey.networkSuppressionSsids", "HomeWiFi\nGarageWiFi")
                .putInt("bluetoothKey.networkSuppressionMinDbm", -70)
                // Galaxy Bluetooth key binding & active runtime monitoring flags
                .putInt("galaxyProximity.card", 101)
                .putString("galaxyProximity.signature", "15900:1700000000:galaxy_car_hash")
                .putString("galaxyProximity.device", "AA:BB:CC:DD:EE:01")
                .putString("galaxyProximity.deviceName", "GeelyVehicle464")
                .putString("galaxyProximity.confirmedAddresses", "AA:BB:CC:DD:EE:01,AA:BB:CC:DD:EE:02")
                .putString("galaxyProximity.reviewedReturnPeers", "AA:BB:CC:DD:EE:01")
                .putBoolean("galaxyProximity.unlock", true)
                .putBoolean("galaxyProximity.lock", true)
                .putBoolean("galaxyProximity.sharedWakeOfficial", true)
                .putBoolean("galaxyProximity.nearQuickNotice", true)
                .putBoolean("galaxyProximity.noticeDismissed", true)
                .putBoolean("galaxyProximity.monitoring", true)
                .putInt("galaxyWash.minutes", 15)
                .putLong("galaxyWash.until", 999_999_999L)
                .apply();

        GalaxyUnlockProfiles galaxyProfiles = new GalaxyUnlockProfiles(main);
        galaxyProfiles.setDefaults(new GalaxyUnlockProfiles.Actions(true, -72, true, -86, true, true, true));
        galaxyProfiles.save(new GalaxyUnlockProfiles.Profile(
                "home-garage", "地库车位",
                new GalaxyUnlockProfiles.Point(31.2304, 121.4737, 25.0),
                new GalaxyUnlockProfiles.Actions(true, -70, true, -84, true, true, false),
                List.of(new GalaxyUnlockProfiles.Period(GalaxyUnlockProfiles.EVERY_DAY, 7 * 60, 23 * 60)),
                "世纪大道", true));

        assertTrue(BrandProfileStore.hasSavedProfile(main, lynkPlans, BrandConfig.GALAXY));
        assertFalse(BrandProfileStore.hasSavedProfile(main, lynkPlans, BrandConfig.LYNKCO));

        // 2. Switch A -> B (GALAXY -> LYNKCO): suspend Galaxy runtime monitoring without revoking binding.
        ModuleRegistry.CarKey.GALAXY.suspendSavedMonitoring(main);
        BrandProfileStore.SwitchResult aToB = BrandProfileStore.switchBrand(
                main, lynkPlans, modules, BrandConfig.GALAXY, BrandConfig.LYNKCO);

        assertTrue(aToB.preservedPrevious());
        assertFalse(aToB.restoredTarget());
        assertEquals(BrandConfig.LYNKCO, modules.brand());

        // Verify A's saved data and Bluetooth key remain intact after A -> B switch.
        assertTrue(BrandProfileStore.hasSavedProfile(main, lynkPlans, BrandConfig.GALAXY));
        assertEquals(galaxyCardsJson, main.getString(BrandConfig.GALAXY.cardsKey, ""));
        assertEquals(101, main.getInt("galaxyProximity.card", -1));
        assertEquals("15900:1700000000:galaxy_car_hash", main.getString("galaxyProximity.signature", ""));
        assertEquals("AA:BB:CC:DD:EE:01", main.getString("galaxyProximity.device", ""));
        assertEquals("GeelyVehicle464", main.getString("galaxyProximity.deviceName", ""));
        assertTrue(main.getBoolean("galaxyProximity.unlock", false));
        assertTrue(main.getBoolean("galaxyProximity.lock", false));
        assertTrue(main.getBoolean("galaxyProximity.sharedWakeOfficial", false));
        assertTrue(main.getBoolean("galaxyProximity.nearQuickNotice", false));
        assertEquals(15, main.getInt("galaxyWash.minutes", 30));

        // Verify B is strictly disarmed by default and old runtime/key automation is paused.
        assertDisarmedAndMonitoringPaused(main, BrandConfig.LYNKCO, 101);
        assertFalse(main.contains("galaxyWash.until"));
        assertEquals(GarageApp.DEFAULT_VEHICLE_NAME, main.getString("vehicleName", GarageApp.DEFAULT_VEHICLE_NAME));
        assertFalse(main.getBoolean("quickTilesEnabled", false));
        assertTrue(main.getBoolean("bluetoothKey.pauseWhileCharging", true));
        assertFalse(main.getBoolean("bluetoothKey.networkSuppressionEnabled", false));
        assertEquals("", main.getString("bluetoothKey.networkSuppressionSsids", ""));

        // 3. Configure & arm Brand B (LYNKCO) with its own widget, Lynk Bluetooth key, and pocket unlock plans.
        String lynkCardsJson = "[{\"id\":202,\"bindings\":[{\"slot\":\"fr_unlock\",\"fingerprint\":\"fp_lynk_lock\","
                + "\"action\":\"lynk_unlock\",\"lockState\":\"\",\"category\":\"车锁\",\"description\":\"车锁\",\"direction\":\"\"}]}]";
        main.edit()
                .putString(BrandConfig.LYNKCO.cardsKey, lynkCardsJson)
                .putInt("armedCardId", 202)
                .putString("armedBrand", BrandConfig.LYNKCO.id)
                .putBoolean("miHomeVoiceEnabled", true)
                .putString("vehicleName", "领克08")
                .putBoolean("bluetoothKey.networkSuppressionEnabled", true)
                .putString("bluetoothKey.networkSuppressionSsids", "OfficeWiFi")
                .putString("lynkKeyAddress", "11:22:33:44:55:66")
                .putString("lynkReviewedPeerName", "Lynk&CoVehicle008")
                .putString("lynkOwnerReviewedAddressesV2", "11:22:33:44:55:66")
                .putInt("lynkKeyWidgetId", 202)
                .putString("lynkKeyWidgetSignature", "30500:1700000100:lynk_car_hash")
                .putBoolean("lynkKeyAutoUnlock", true)
                .putBoolean("lynkKeyAutoLock", true)
                .putBoolean("lynkKeySharedAllowWake", true)
                .putBoolean("lynkKeyMonitoringEnabled", true)
                .putBoolean("confirm.LYNKCO.lynk_unlock.fr_unlock.车锁.wearable", false)
                .apply();

        GalaxyUnlockProfiles lynkProfiles = new GalaxyUnlockProfiles(lynkPlans);
        lynkProfiles.setDefaults(new GalaxyUnlockProfiles.Actions(true, -70, true, -85, true, false, false));
        lynkProfiles.save(new GalaxyUnlockProfiles.Profile(
                "office-lot", "公司园区",
                new GalaxyUnlockProfiles.Point(30.2741, 120.1551, 30.0),
                new GalaxyUnlockProfiles.Actions(true, -68, true, -83, true, false, true),
                List.of(), "科技园", true));

        // 4. Switch B -> A (LYNKCO -> GALAXY): restore Galaxy's full config while keeping A strictly disarmed!
        BrandProfileStore.SwitchResult bToA = BrandProfileStore.switchBrand(
                main, lynkPlans, modules, BrandConfig.LYNKCO, BrandConfig.GALAXY);

        assertTrue(bToA.preservedPrevious());
        assertTrue(bToA.restoredTarget());
        assertEquals(BrandConfig.GALAXY, modules.brand());

        // Verify ALL of Galaxy's configurations and Bluetooth key data are completely restored.
        assertEquals(galaxyCardsJson, main.getString(BrandConfig.GALAXY.cardsKey, ""));
        assertEquals("银河E5", main.getString("vehicleName", ""));
        assertTrue(main.getBoolean("quickTilesEnabled", false));
        assertFalse(main.getBoolean("bluetoothKey.pauseWhileCharging", true));
        assertTrue(main.getBoolean("bluetoothKey.smartNetwork", false));
        assertTrue(main.getBoolean("bluetoothKey.networkSuppressionEnabled", false));
        assertEquals("HomeWiFi\nGarageWiFi", main.getString("bluetoothKey.networkSuppressionSsids", ""));
        assertEquals(-70, main.getInt("bluetoothKey.networkSuppressionMinDbm", -80));
        assertFalse(main.getBoolean("confirm.GALAXY.lock.wearable", true));
        assertTrue(main.getBoolean("confirm.GALAXY.lock.voice", false));
        assertTrue(modules.voiceEnabled(ModuleRegistry.Voice.OPPO, BrandConfig.GALAXY));

        assertEquals(101, main.getInt("galaxyProximity.card", -1));
        assertEquals("15900:1700000000:galaxy_car_hash", main.getString("galaxyProximity.signature", ""));
        assertEquals("AA:BB:CC:DD:EE:01", main.getString("galaxyProximity.device", ""));
        assertEquals("GeelyVehicle464", main.getString("galaxyProximity.deviceName", ""));
        assertEquals("AA:BB:CC:DD:EE:01,AA:BB:CC:DD:EE:02", main.getString("galaxyProximity.confirmedAddresses", ""));
        assertEquals("AA:BB:CC:DD:EE:01", main.getString("galaxyProximity.reviewedReturnPeers", ""));
        assertTrue(main.getBoolean("galaxyProximity.unlock", false));
        assertTrue(main.getBoolean("galaxyProximity.lock", false));
        assertTrue(main.getBoolean("galaxyProximity.sharedWakeOfficial", false));
        assertTrue(main.getBoolean("galaxyProximity.nearQuickNotice", false));
        assertTrue(main.getBoolean("galaxyProximity.noticeDismissed", false));
        assertEquals(15, main.getInt("galaxyWash.minutes", 30));

        GalaxyUnlockProfiles restoredGalaxyProfiles = new GalaxyUnlockProfiles(main);
        assertEquals(-72, restoredGalaxyProfiles.defaults().unlockDbm());
        assertEquals(-86, restoredGalaxyProfiles.defaults().lockDbm());
        assertTrue(restoredGalaxyProfiles.defaults().pocketUnlock());
        assertTrue(restoredGalaxyProfiles.defaults().preferNotification());
        assertTrue(restoredGalaxyProfiles.defaults().pauseWhenPlugged());
        assertEquals(1, restoredGalaxyProfiles.profiles().size());
        assertEquals("地库车位", restoredGalaxyProfiles.profiles().get(0).name());
        assertTrue(restoredGalaxyProfiles.profiles().get(0).actions().pocketUnlock());

        // Verify security/authorization boundary is NOT relaxed on B -> A switch-back!
        assertDisarmedAndMonitoringPaused(main, BrandConfig.GALAXY, 101);
        QuickSettingsTilePolicy.Presentation tileWhileDisarmed =
                QuickSettingsTilePolicy.evaluate(CarAction.LOCK, false, null);
        assertEquals(QuickSettingsTilePolicy.TileState.UNAVAILABLE, tileWhileDisarmed.state());
        assertEquals("请先开启允许车控", tileWhileDisarmed.subtitle());
        assertFalse(ControlPolicy.shouldListenWidgets(false, false, false, true, false));

        // 5. Switch A -> B (GALAXY -> LYNKCO) again: verify Lynk key & widget review & pocket unlock also survived!
        BrandProfileStore.SwitchResult aToBAgain = BrandProfileStore.switchBrand(
                main, lynkPlans, modules, BrandConfig.GALAXY, BrandConfig.LYNKCO);
        assertTrue(aToBAgain.preservedPrevious());
        assertTrue(aToBAgain.restoredTarget());
        assertDisarmedAndMonitoringPaused(main, BrandConfig.LYNKCO, 202);

        assertEquals(lynkCardsJson, main.getString(BrandConfig.LYNKCO.cardsKey, ""));
        assertEquals("领克08", main.getString("vehicleName", ""));
        assertEquals("OfficeWiFi", main.getString("bluetoothKey.networkSuppressionSsids", ""));
        assertEquals("11:22:33:44:55:66", main.getString("lynkKeyAddress", ""));
        assertEquals("Lynk&CoVehicle008", main.getString("lynkReviewedPeerName", ""));
        assertEquals(202, main.getInt("lynkKeyWidgetId", -1));
        assertEquals("30500:1700000100:lynk_car_hash", main.getString("lynkKeyWidgetSignature", ""));
        assertTrue(main.getBoolean("lynkKeyAutoUnlock", false));
        assertTrue(main.getBoolean("lynkKeyAutoLock", false));
        assertTrue(main.getBoolean("lynkKeySharedAllowWake", false));
        assertEquals(LynkKeyAutomation.CardState.READY, LynkKeyAutomation.CardState.compare(
                new LynkKeyAutomation.ReviewedWidget(202, "30500:1700000100:lynk_car_hash"),
                main.getInt("lynkKeyWidgetId", -1),
                main.getString("lynkKeyWidgetSignature", "")));

        GalaxyUnlockProfiles restoredLynkProfiles = new GalaxyUnlockProfiles(lynkPlans);
        assertEquals(-70, restoredLynkProfiles.defaults().unlockDbm());
        assertTrue(restoredLynkProfiles.defaults().pocketUnlock());
        assertEquals(1, restoredLynkProfiles.profiles().size());
        assertTrue(restoredLynkProfiles.profiles().get(0).actions().pocketUnlock());
    }

    @Test
    public void externalBrandsIsolateConfirmationsAndClearSignedPackAuthorizationOnSwitch() throws Exception {
        Path packsDir = locateBrandPacksDir();
        BrandPack lixiangPack = BrandPackStore.verified(Files.readAllBytes(packsDir.resolve("lixiang-v3.brandpack")));
        BrandPack deepalPack = BrandPackStore.verified(Files.readAllBytes(packsDir.resolve("deepal-v4.brandpack")));
        BrandConfig lixiang = new BrandConfig(lixiangPack);
        BrandConfig deepal = new BrandConfig(deepalPack);

        BrandAdapter.Target dummyTarget = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 301, 1L, "slot1", "fp1", "车锁", "locked", ControlDirection.UNLOCK, null, 0L);
        String lixiangConfirmKey = ConfirmationCoordinator.confirmationKey(lixiang, CarAction.LOCK, dummyTarget);
        String deepalConfirmKey = ConfirmationCoordinator.confirmationKey(deepal, CarAction.LOCK, dummyTarget);
        assertEquals("confirm.LIXIANG.lock", lixiangConfirmKey);
        assertEquals("confirm.DEEPAL.lock", deepalConfirmKey);
        assertNotEquals(lixiangConfirmKey, deepalConfirmKey);

        InMemoryPreferences prefs = new InMemoryPreferences();
        SharedPreferences main = prefs.asSharedPreferences();
        ModuleSettings modules = new ModuleSettings(main);
        modules.setExternalBrands(List.of(lixiang, deepal));

        // Arm LIXIANG with signed pack version + payload SHA-256
        modules.selectBrand(lixiang, false);
        ControlPolicy.AuthorizationRecord liAuth =
                ControlPolicy.AuthorizationRecord.forBrand(lixiang.id, 301, true, lixiangPack);
        main.edit()
                .putString(lixiang.cardsKey, "[{\"id\":301,\"bindings\":[]}]")
                .putString("vehicleName", "理想L6")
                .putInt("armedCardId", liAuth.cardId())
                .putString("armedBrand", liAuth.brandId())
                .putInt("armedPackVersion", liAuth.packVersion())
                .putString("armedPackSha256", liAuth.packSha256())
                .putBoolean(lixiangConfirmKey + ".wearable", true)
                .apply();

        // Switch LIXIANG -> DEEPAL
        BrandProfileStore.SwitchResult liToDeepal = BrandProfileStore.switchBrand(
                main, null, modules, lixiang, deepal);
        assertTrue(liToDeepal.preservedPrevious());
        assertFalse(liToDeepal.restoredTarget());
        assertDisarmedAndMonitoringPaused(main, deepal, 301);
        assertEquals(GarageApp.DEFAULT_VEHICLE_NAME, main.getString("vehicleName", GarageApp.DEFAULT_VEHICLE_NAME));

        // Switch DEEPAL -> LIXIANG: Lixiang card & vehicle name restored, but pack authorization stays disarmed!
        BrandProfileStore.SwitchResult deepalToLi = BrandProfileStore.switchBrand(
                main, null, modules, deepal, lixiang);
        assertFalse(deepalToLi.preservedPrevious());
        assertTrue(deepalToLi.restoredTarget());
        assertEquals("[{\"id\":301,\"bindings\":[]}]", main.getString(lixiang.cardsKey, ""));
        assertEquals("理想L6", main.getString("vehicleName", ""));
        assertDisarmedAndMonitoringPaused(main, lixiang, 301);
    }

    @Test
    public void unconfiguredBrandVisitDoesNotMarkSavedProfileAndPromptsClearlyStateDisarmedPolicy() {
        InMemoryPreferences prefs = new InMemoryPreferences();
        SharedPreferences main = prefs.asSharedPreferences();
        ModuleSettings modules = new ModuleSettings(main);

        modules.selectBrand(BrandConfig.GALAXY, false);
        main.edit().putString(BrandConfig.GALAXY.cardsKey, "[{\"id\":11,\"bindings\":[]}]").apply();

        // GALAXY -> GEELY (unconfigured) -> ZEEKR
        BrandProfileStore.switchBrand(main, null, modules, BrandConfig.GALAXY, BrandConfig.GEELY);
        BrandProfileStore.SwitchResult geelyToZeekr =
                BrandProfileStore.switchBrand(main, null, modules, BrandConfig.GEELY, BrandConfig.ZEEKR);

        assertFalse(geelyToZeekr.preservedPrevious());
        assertFalse(geelyToZeekr.restoredTarget());
        assertTrue(BrandProfileStore.hasSavedProfile(main, null, BrandConfig.GALAXY));
        assertFalse(BrandProfileStore.hasSavedProfile(main, null, BrandConfig.GEELY));
        assertFalse(BrandProfileStore.hasSavedProfile(main, null, BrandConfig.ZEEKR));

        String hint = BrandProfileStore.brandCenterHint();
        assertTrue(hint.contains("保留原品牌配置"));
        assertTrue(hint.contains("默认未启用"));

        String dialogToNew = BrandProfileStore.switchDialogMessage(BrandConfig.GALAXY, BrandConfig.GEELY, false);
        assertTrue(dialogToNew.contains("已保留当前银河的配置"));
        assertTrue(dialogToNew.contains("默认处于未启用状态"));

        String dialogToSaved = BrandProfileStore.switchDialogMessage(BrandConfig.GEELY, BrandConfig.GALAXY, true);
        assertTrue(dialogToSaved.contains("恢复其已保存的配置"));
        assertTrue(dialogToSaved.contains("默认处于未启用状态"));

        // Corrupted snapshot still enforces strict disarmed boundary without throwing.
        main.edit()
                .putString(BrandProfileStore.snapshotKey(BrandConfig.GALAXY.id), "{corrupted-json")
                .putInt("armedCardId", 11)
                .putString("armedBrand", BrandConfig.GALAXY.id)
                .putBoolean("miHomeVoiceEnabled", true)
                .putBoolean("galaxyProximity.monitoring", true)
                .apply();
        BrandProfileStore.restoreSnapshot(main, null, BrandConfig.GALAXY);
        assertDisarmedAndMonitoringPaused(main, BrandConfig.GALAXY, 11);
    }

    private static void assertDisarmedAndMonitoringPaused(SharedPreferences prefs, BrandConfig current, int candidateCardId) {
        assertFalse(prefs.contains("armedCardId"));
        assertFalse(prefs.contains("armedBrand"));
        assertFalse(prefs.contains("armedPackVersion"));
        assertFalse(prefs.contains("armedPackSha256"));
        ControlPolicy.AuthorizationRecord savedAuth = new ControlPolicy.AuthorizationRecord(
                prefs.getString("armedBrand", ""),
                prefs.getInt("armedCardId", AppWidgetManager.INVALID_APPWIDGET_ID),
                prefs.getInt("armedPackVersion", ControlPolicy.AuthorizationRecord.NO_PACK_VERSION),
                prefs.getString("armedPackSha256", ""));
        assertFalse(savedAuth.matches(current.id, current.external(), current.pack, candidateCardId, true, false));
        assertFalse(prefs.getBoolean("miHomeVoiceEnabled", false));
        assertFalse(prefs.getBoolean("galaxyProximity.monitoring", false));
        assertFalse(prefs.getBoolean("lynkKeyMonitoringEnabled", false));
    }

    private static Path locateBrandPacksDir() {
        Path cwd = Path.of("").toAbsolutePath();
        for (Path cursor = cwd; cursor != null; cursor = cursor.getParent()) {
            Path candidate = cursor.resolve("brand-packs");
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new IllegalStateException("Could not locate brand-packs directory from " + cwd);
    }

    private static final class InMemoryPreferences {
        private final Map<String, Object> data = new HashMap<>();

        SharedPreferences asSharedPreferences() {
            return (SharedPreferences) Proxy.newProxyInstance(
                    InMemoryPreferences.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "contains" -> data.containsKey(args[0]);
                        case "getAll" -> Map.copyOf(data);
                        case "getString" -> {
                            Object val = data.get(args[0]);
                            yield val instanceof String s ? s : args[1];
                        }
                        case "getBoolean" -> {
                            Object val = data.get(args[0]);
                            yield val instanceof Boolean b ? b : args[1];
                        }
                        case "getInt" -> {
                            Object val = data.get(args[0]);
                            yield val instanceof Integer i ? i : args[1];
                        }
                        case "getLong" -> {
                            Object val = data.get(args[0]);
                            yield val instanceof Long l ? l : args[1];
                        }
                        case "getFloat" -> {
                            Object val = data.get(args[0]);
                            yield val instanceof Float f ? f : args[1];
                        }
                        case "getStringSet" -> {
                            Object val = data.get(args[0]);
                            yield val instanceof Set<?> s ? s : args[1];
                        }
                        case "edit" -> createEditor();
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }

        private SharedPreferences.Editor createEditor() {
            Map<String, Object> staged = new HashMap<>();
            boolean[] clearAll = {false};
            return (SharedPreferences.Editor) Proxy.newProxyInstance(
                    InMemoryPreferences.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.Editor.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "putString", "putBoolean", "putInt", "putLong", "putFloat", "putStringSet" -> {
                            staged.put((String) args[0], args[1]);
                            yield proxy;
                        }
                        case "remove" -> {
                            staged.put((String) args[0], null);
                            yield proxy;
                        }
                        case "clear" -> {
                            clearAll[0] = true;
                            staged.clear();
                            yield proxy;
                        }
                        case "apply", "commit" -> {
                            if (clearAll[0]) data.clear();
                            staged.forEach((k, v) -> {
                                if (v == null) data.remove(k);
                                else data.put(k, v);
                            });
                            yield Boolean.TRUE;
                        }
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }
}
