package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONObject;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class LayoutStreamlineBatch3Test {

    @Test
    public void topHeaderMergesBrandAndVehicleIntoSingleGarageCapsule() {
        assertEquals(TopHeaderAndCarAudioPolicy.TopCapsuleTarget.BRAND_CENTER,
                TopHeaderAndCarAudioPolicy.resolveTopCapsuleTarget(true));
        assertEquals(TopHeaderAndCarAudioPolicy.TopCapsuleTarget.GARAGE_DRAWER,
                TopHeaderAndCarAudioPolicy.resolveTopCapsuleTarget(false));

        assertEquals("选择车辆品牌",
                TopHeaderAndCarAudioPolicy.formatTopGarageCapsuleTitle(true, "星耀8"));
        assertEquals("星耀8",
                TopHeaderAndCarAudioPolicy.formatTopGarageCapsuleTitle(false, "星耀8"));
        assertEquals(GarageApp.DEFAULT_VEHICLE_NAME,
                TopHeaderAndCarAudioPolicy.formatTopGarageCapsuleTitle(false, "   "));

        String multiA11y = TopHeaderAndCarAudioPolicy.formatTopGarageCapsuleAccessibilityLabel(
                false, "吉利银河", "星耀8", 2);
        assertTrue(multiA11y.contains("星耀8"));
        assertTrue(multiA11y.contains("吉利银河"));
        assertTrue(multiA11y.contains("共 2 辆"));

        assertFalse(TopHeaderAndCarAudioPolicy.shouldShowSeparateRightBrandCapsule());
        assertFalse(TopHeaderAndCarAudioPolicy.shouldShowInnerCockpitGarageButton());
        assertTrue(TopHeaderAndCarAudioPolicy.shouldSuppressCardLevelDuplicateBatteryBanners());
    }

    @Test
    public void keepAliveHealthCapsuleHidesAtZeroDpWhenHealthyAndOmitsKeepAliveLiteralWhenRestricted() {
        TopHeaderAndCarAudioPolicy.HealthSummary healthy =
                TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                        true, true, false, "吉利银河", false, false, false);
        assertFalse(healthy.visible());
        assertEquals("", healthy.capsuleLabel());
        assertTrue(healthy.issues().isEmpty());

        TopHeaderAndCarAudioPolicy.HealthSummary singleOfficialIssue =
                TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                        true, true, true, "吉利银河", false, false, false);
        assertTrue(singleOfficialIssue.visible());
        assertEquals("1", singleOfficialIssue.capsuleLabel());
        assertFalse(singleOfficialIssue.capsuleLabel().contains("保活"));
        assertEquals(1, singleOfficialIssue.issues().size());
        assertEquals(TopHeaderAndCarAudioPolicy.HealthIssueKind.OFFICIAL_APP_BATTERY_RESTRICTED,
                singleOfficialIssue.issues().get(0).kind());
        assertTrue(singleOfficialIssue.issues().get(0).title().contains("吉利银河"));

        TopHeaderAndCarAudioPolicy.HealthSummary multiIssues =
                TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                        true, false, true, "领克", true, true, true);
        assertTrue(multiIssues.visible());
        assertEquals("4", multiIssues.capsuleLabel());
        assertFalse(multiIssues.capsuleLabel().contains("保活"));
        assertEquals(4, multiIssues.issues().size());
    }

    @Test
    public void unifiedCarAudioMigratesLegacyBindingsAndSynchronizesAcrossGarageBleKeyAndSmartAlerts()
            throws Exception {
        SharedPreferences prefs = createMemoryPrefs();
        String vehA = "veh_galaxy_a";
        String vehB = "veh_zeekr_b";

        // 1. Legacy user who previously configured Car Audio ONLY in Smart Departure Alerts:
        //    Bluetooth Key & Garage Archive immediately inherit it without re-pairing.
        prefs.edit()
                .putString(VehicleProfileStore.ACTIVE_VEHICLE_KEY, vehA)
                .putString("brand", BrandConfig.GALAXY.id)
                .putString("smartAlerts.vehicle." + vehA + ".carAudioAddress", "aa-bb-cc-11-22-33")
                .putString("smartAlerts.vehicle." + vehA + ".carAudioName", "银河星耀8音响")
                .apply();

        TopHeaderAndCarAudioPolicy.CarAudioBinding migratedFromAlerts =
                TopHeaderAndCarAudioPolicy.resolveForVehicle(prefs, vehA, BrandConfig.GALAXY, true);
        assertTrue(migratedFromAlerts.isBound());
        assertEquals("AA:BB:CC:11:22:33", migratedFromAlerts.address());
        assertEquals("银河星耀8音响", migratedFromAlerts.name());
        assertEquals("AA:BB:CC:11:22:33",
                GalaxyProximity.toPickerProfile(prefs).carAudioAddress());

        // 2. Writing unified Car Audio for active vehicle updates Unified Store + Smart Alerts + Live Key + Envelope
        JSONObject envA = new JSONObject().put("schema", 2).put("brandKeys", new JSONObject());
        prefs.edit().putString(VehicleProfileStore.PROFILE_PREFIX + vehA, envA.toString()).apply();

        TopHeaderAndCarAudioPolicy.CarAudioBinding savedA =
                TopHeaderAndCarAudioPolicy.writeForVehicle(
                        prefs, vehA, BrandConfig.GALAXY, true, "11:22:33:44:55:66", "星耀8多媒体");
        assertEquals("11:22:33:44:55:66", savedA.address());
        assertEquals("11:22:33:44:55:66", prefs.getString(GalaxyProximity.CAR_AUDIO_ADDRESS, ""));
        assertEquals("星耀8多媒体", prefs.getString(GalaxyProximity.CAR_AUDIO_NAME, ""));
        assertEquals("11:22:33:44:55:66",
                prefs.getString("smartAlerts.vehicle." + vehA + ".carAudioAddress", ""));
        assertEquals("11:22:33:44:55:66",
                SmartVehicleAlerts.resolveEffectiveCarAudioAddress(prefs, BrandConfig.GALAXY, null));

        JSONObject updatedEnvA = new JSONObject(
                prefs.getString(VehicleProfileStore.PROFILE_PREFIX + vehA, "{}"));
        assertEquals("11:22:33:44:55:66",
                updatedEnvA.getJSONObject("brandKeys").getString(GalaxyProximity.CAR_AUDIO_ADDRESS));

        // 3. Inactive second vehicle is isolated and does not clobber active vehicle's live key prefs
        JSONObject envB = new JSONObject().put("schema", 2).put("brandKeys", new JSONObject());
        prefs.edit().putString(VehicleProfileStore.PROFILE_PREFIX + vehB, envB.toString()).apply();
        TopHeaderAndCarAudioPolicy.writeForVehicle(
                prefs, vehB, BrandConfig.ZEEKR, false, "77:88:99:aa:bb:cc", "极氪001音响");
        assertEquals("11:22:33:44:55:66", prefs.getString(GalaxyProximity.CAR_AUDIO_ADDRESS, ""));
        TopHeaderAndCarAudioPolicy.CarAudioBinding resolvedB =
                TopHeaderAndCarAudioPolicy.resolveForVehicle(prefs, vehB, BrandConfig.ZEEKR, false);
        assertEquals("77:88:99:AA:BB:CC", resolvedB.address());
        assertEquals("极氪001音响", resolvedB.name());

        // 4. Explicit clear ("") overrides legacy keys cleanly without resurrecting stale values
        TopHeaderAndCarAudioPolicy.writeForVehicle(prefs, vehA, BrandConfig.GALAXY, true, "", "");
        TopHeaderAndCarAudioPolicy.CarAudioBinding clearedA =
                TopHeaderAndCarAudioPolicy.resolveForVehicle(prefs, vehA, BrandConfig.GALAXY, true);
        assertFalse(clearedA.isBound());
        assertEquals("", prefs.getString(GalaxyProximity.CAR_AUDIO_ADDRESS, ""));
        assertEquals("", prefs.getString("smartAlerts.vehicle." + vehA + ".carAudioAddress", ""));
    }

    @Test
    public void batch3PreservesKeepAliveRedlineLedgerFabAndSettingsVehicleConsolidation() throws Exception {
        Path mainPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/MainActivity.java",
                "src/main/java/com/otrong/carcontrol/phone/MainActivity.java");
        String mainSrc = new String(Files.readAllBytes(mainPath), StandardCharsets.UTF_8);
        assertTrue(mainSrc.contains("new PhoneCockpitCard.KeepAliveWidgetContainer("));
        assertTrue(mainSrc.contains("View ledgerButton = ledger.floatingButton();"));
        assertTrue(mainSrc.contains("headerKeepAliveCapsule"));
        assertTrue(mainSrc.contains("TopHeaderAndCarAudioPolicy.formatTopGarageCapsuleTitle("));

        Path settingsPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/SettingsPageController.java",
                "src/main/java/com/otrong/carcontrol/phone/SettingsPageController.java");
        String settingsSrc = new String(Files.readAllBytes(settingsPath), StandardCharsets.UTF_8);
        assertTrue(settingsSrc.contains("我的车库与车辆档案"));
        assertTrue(settingsSrc.contains("品牌中心与适配沙盒"));
    }

    private static Path resolveProjectFile(String fromRepoRoot, String fromModuleDir) {
        Path p1 = Paths.get(fromModuleDir);
        if (Files.isRegularFile(p1)) return p1;
        Path p2 = Paths.get("app", fromModuleDir);
        if (Files.isRegularFile(p2)) return p2;
        return Paths.get("..", fromRepoRoot);
    }

    private static SharedPreferences createMemoryPrefs() {
        final Map<String, Object> data = new HashMap<String, Object>();
        final SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                SharedPreferences.Editor.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class},
                new InvocationHandler() {
                    private final Map<String, Object> staged = new HashMap<String, Object>();
                    private boolean clearAll = false;
                    private final Object sentinelRemove = new Object();

                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if (name.startsWith("put") && args != null && args.length == 2) {
                            staged.put((String) args[0], args[1]);
                            return proxy;
                        }
                        if ("remove".equals(name) && args != null && args.length == 1) {
                            staged.put((String) args[0], sentinelRemove);
                            return proxy;
                        }
                        if ("clear".equals(name)) {
                            clearAll = true;
                            return proxy;
                        }
                        if ("apply".equals(name) || "commit".equals(name)) {
                            if (clearAll) {
                                data.clear();
                                clearAll = false;
                            }
                            for (Map.Entry<String, Object> e : staged.entrySet()) {
                                if (e.getValue() == sentinelRemove || e.getValue() == null) {
                                    data.remove(e.getKey());
                                } else {
                                    data.put(e.getKey(), e.getValue());
                                }
                            }
                            staged.clear();
                            return Boolean.TRUE;
                        }
                        return proxy;
                    }
                });

        return (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if ("edit".equals(name)) return editor;
                        if ("getAll".equals(name)) return new HashMap<String, Object>(data);
                        if ("contains".equals(name)) return Boolean.valueOf(data.containsKey(args[0]));
                        if ("getString".equals(name)) {
                            Object v = data.get(args[0]);
                            return v instanceof String ? v : args[1];
                        }
                        if ("getBoolean".equals(name)) {
                            Object v = data.get(args[0]);
                            return v instanceof Boolean ? v : args[1];
                        }
                        if ("getInt".equals(name)) {
                            Object v = data.get(args[0]);
                            return v instanceof Integer ? v : args[1];
                        }
                        if ("getLong".equals(name)) {
                            Object v = data.get(args[0]);
                            return v instanceof Long ? v : args[1];
                        }
                        return null;
                    }
                });
    }
}
