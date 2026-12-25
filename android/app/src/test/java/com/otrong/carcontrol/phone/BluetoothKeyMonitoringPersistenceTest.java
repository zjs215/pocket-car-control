package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Regression suite for FB-261225-59W2: preserves per-vehicle Bluetooth key monitoring intent across
 * multi-vehicle garage switching (restoring monitoring only when control authorization is safely
 * restored) and preserves deferred resume-on-arm intent across temporary widget reconfiguration /
 * disarm while stripping runtime monitoring flags from cross-device backups.
 *
 * <p>Strictly maintains Java 8 API compatibility.
 */
public final class BluetoothKeyMonitoringPersistenceTest {

    private static final String VALID_CERT_SHA =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String PACK_SHA_A =
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String PACK_SHA_B =
            "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

    @Test
    public void multiVehicleSwitchPreservesPerVehicleMonitoringWhenArmedAndClearsWhenDisarmed() throws Exception {
        InMemoryPrefs mainMap = new InMemoryPrefs();
        InMemoryPrefs lynkPlanMap = new InMemoryPrefs();
        InMemoryPrefs genericPlanMap = new InMemoryPrefs();
        SharedPreferences prefs = mainMap.asSharedPreferences();
        SharedPreferences lynkPlanPrefs = lynkPlanMap.asSharedPreferences();
        SharedPreferences genericPlanPrefs = genericPlanMap.asSharedPreferences();

        BrandPack packA = BrandPack.parse(syntheticExternalRules("CHERY", "奇瑞汽车", "com.digitalmall.chery"), PACK_SHA_A);
        BrandConfig brandA = new BrandConfig(packA);
        ModuleSettings modules = new ModuleSettings(prefs);
        modules.setExternalBrands(Arrays.asList(brandA));
        modules.selectBrand(brandA, false);

        long now = 1_735_120_000_000L;
        VehicleProfileStore store = new VehicleProfileStore(prefs, lynkPlanPrefs, genericPlanPrefs);
        store.migrateFromV1IfNeeded(Arrays.asList(BrandConfig.GALAXY, BrandConfig.LYNKCO, brandA), null, now);

        VehicleProfile carA = store.ensureVehicleForBrand(brandA, false, now);
        assertNotNull(carA);

        // Arm Car A (external generic key) with active monitoring = true.
        prefs.edit()
                .putString(brandA.cardsKey, "[{\"id\":301}]")
                .putInt("armedCardId", 301)
                .putString("armedBrand", brandA.id)
                .putInt("armedPackVersion", packA.version())
                .putString("armedPackSha256", PACK_SHA_A)
                .putString("armedCardSignature", "chery:sig_301")
                .putString(GenericKeyAutomation.KEY_ADDRESS, "AA:BB:CC:DD:EE:01")
                .putString(GenericKeyAutomation.KEY_NAME, "CHERY_BLE")
                .putString(GenericKeyAutomation.KEY_MATCH_MODE, GenericKeyProfile.MatchMode.EXACT_NAME.id)
                .putInt(GenericKeyAutomation.KEY_WIDGET_ID, 301)
                .putString(GenericKeyAutomation.KEY_WIDGET_SIGNATURE, "301:sig")
                .putBoolean(GenericKeyAutomation.KEY_UNLOCK, true)
                .putBoolean(GenericKeyAutomation.KEY_LOCK, true)
                .putBoolean(GenericKeyAutomation.KEY_MONITORING, true)
                .apply();
        store.updateActiveAuthorization(
                brandA, 301, true, "chery:sig_301",
                VehicleIdentityAnchor.capture("瑞虎8", "px_301", true), now + 10L);

        // Add Car B (LYNKCO), initially disarmed without monitoring.
        VehicleProfile carB = store.createVehicle(BrandConfig.LYNKCO, "领克08", 402, false, now + 20L);

        // 1. Switch Car A -> Car B (disarmed): Car A's monitoring=true is saved in archive; live genericKey.monitoring is cleared.
        VehicleProfileStore.SwitchVehicleResult toB = store.switchVehicle(
                carB.vehicleId(), modules, brandA, BrandConfig.LYNKCO, true, "", now + 30L);
        assertFalse(toB.restoredArmed());
        assertFalse(prefs.getBoolean(GenericKeyAutomation.KEY_MONITORING, false));
        assertFalse(prefs.getBoolean("lynkKeyMonitoringEnabled", false));

        // 2. Switch Car B -> Car A (armed & brandpack matches): Car A's armed state AND genericKey.monitoring=true restore!
        VehicleProfileStore.SwitchVehicleResult backToA = store.switchVehicle(
                carA.vehicleId(), modules, BrandConfig.LYNKCO, brandA, true, "chery:sig_301", now + 40L);
        assertTrue(backToA.restoredArmed());
        assertEquals(301, prefs.getInt("armedCardId", -1));
        assertTrue(prefs.getBoolean(GenericKeyAutomation.KEY_MONITORING, false));

        // 3. If Car A's brandpack SHA changes (cannot restore armed), live monitoring is suppressed and converted to resumeOnArm.
        BrandPack upgradedPackA = BrandPack.parse(syntheticExternalRules("CHERY", "奇瑞汽车", "com.digitalmall.chery"), PACK_SHA_B);
        BrandConfig upgradedBrandA = new BrandConfig(upgradedPackA);
        store.switchVehicle(carB.vehicleId(), modules, brandA, BrandConfig.LYNKCO, true, "", now + 50L);
        VehicleProfileStore.SwitchVehicleResult backToUnarmedA = store.switchVehicle(
                carA.vehicleId(), modules, BrandConfig.LYNKCO, upgradedBrandA, true, "chery:sig_301", now + 60L);
        assertFalse(backToUnarmedA.restoredArmed());
        assertFalse(prefs.getBoolean(GenericKeyAutomation.KEY_MONITORING, false));
        assertTrue(prefs.getBoolean(GenericKeyAutomation.KEY_RESUME_ON_ARM, false));
    }

    @Test
    public void galaxyDisarmPreservesResumeOnArmAndBackupSanitizationStripsRuntimeFlags() throws Exception {
        InMemoryPrefs mainMap = new InMemoryPrefs();
        SharedPreferences prefs = mainMap.asSharedPreferences();
        prefs.edit()
                .putBoolean("galaxyProximity.monitoring", true)
                .putLong("galaxyWash.until", 123456789L)
                .apply();

        // Temporary disarm (e.g. widget reconfiguration) pauses monitoring while recording resumeOnArm.
        assertTrue(GarageApp.shouldPreserveKeyResumeOnDisarm("重新配置小组件"));
        assertTrue(GarageApp.shouldPreserveKeyResumeOnDisarm("打开小组件配置页"));
        assertTrue(GarageApp.shouldPreserveKeyResumeOnDisarm(ControlPolicy.MANUAL_DISARM_REASON));
        assertFalse(GarageApp.shouldPreserveKeyResumeOnDisarm("移除当前小组件"));
        assertFalse(GarageApp.shouldPreserveKeyResumeOnDisarm("移除当前车辆档案"));
        assertFalse(GarageApp.shouldPreserveKeyResumeOnDisarm("从备份恢复配置"));

        GalaxyProximity.pauseSavedMonitoringForDisarm(prefs, true, false);
        assertFalse(prefs.getBoolean("galaxyProximity.monitoring", true));
        assertTrue(prefs.getBoolean(GalaxyProximity.RESUME_ON_ARM, false));
        assertFalse(prefs.contains("galaxyWash.until"));

        // Destructive disarm clears resumeOnArm as well.
        GalaxyProximity.pauseSavedMonitoringForDisarm(prefs, false, false);
        assertFalse(prefs.getBoolean("galaxyProximity.monitoring", true));
        assertFalse(prefs.getBoolean(GalaxyProximity.RESUME_ON_ARM, false));

        // Backup sanitization strips all monitoring and resumeOnArm flags from vehicle archives and garage prefs.
        JSONObject envelope = new JSONObject()
                .put("schema", 2)
                .put("meta", new JSONObject().put("appWidgetId", 301).put("armed", true))
                .put("brandKeys", new JSONObject()
                        .put("galaxyProximity.card", 101)
                        .put("galaxyProximity.monitoring", true)
                        .put(GalaxyProximity.RESUME_ON_ARM, true)
                        .put("lynkKeyWidgetId", 202)
                        .put("lynkKeyMonitoringEnabled", true)
                        .put(LynkKeyAutomation.RESUME_ON_ARM, true)
                        .put(GenericKeyAutomation.KEY_WIDGET_ID, 301)
                        .put(GenericKeyAutomation.KEY_MONITORING, true)
                        .put(GenericKeyAutomation.KEY_RESUME_ON_ARM, true)
                        .put(GenericKeyAutomation.KEY_NAME, "CHERY_BLE"));
        String sanitizedRaw = VehicleProfileStore.sanitizeVehicleSnapshotForBackup(envelope.toString());
        JSONObject sanitizedKeys = new JSONObject(sanitizedRaw).getJSONObject("brandKeys");
        assertEquals("CHERY_BLE", sanitizedKeys.getString(GenericKeyAutomation.KEY_NAME));
        assertFalse(sanitizedKeys.has("galaxyProximity.monitoring"));
        assertFalse(sanitizedKeys.has(GalaxyProximity.RESUME_ON_ARM));
        assertFalse(sanitizedKeys.has("lynkKeyMonitoringEnabled"));
        assertFalse(sanitizedKeys.has(LynkKeyAutomation.RESUME_ON_ARM));
        assertFalse(sanitizedKeys.has(GenericKeyAutomation.KEY_MONITORING));
        assertFalse(sanitizedKeys.has(GenericKeyAutomation.KEY_RESUME_ON_ARM));

        Map<String, Object> rawGarage = new HashMap<String, Object>();
        rawGarage.put("genericKey.name", "CHERY_BLE");
        rawGarage.put(GenericKeyAutomation.KEY_MONITORING, Boolean.TRUE);
        rawGarage.put(GenericKeyAutomation.KEY_RESUME_ON_ARM, Boolean.TRUE);
        rawGarage.put(GalaxyProximity.RESUME_ON_ARM, Boolean.TRUE);
        rawGarage.put(LynkKeyAutomation.RESUME_ON_ARM, Boolean.TRUE);
        byte[] backupBytes = AppConfigBackup.serializeBackup(
                1_735_120_000_000L, "0.10.7", 237,
                rawGarage,
                Collections.<String, Object>emptyMap(),
                Collections.<String, Object>emptyMap(),
                Collections.<String, Object>emptyMap(),
                Collections.<AppConfigBackup.BrandPackItem>emptyList(),
                Collections.<AppConfigBackup.CustomImageItem>emptyList());
        AppConfigBackup.ParsedBackup parsed = AppConfigBackup.parseBackup(backupBytes);
        assertFalse(parsed.garagePrefs().containsKey(GenericKeyAutomation.KEY_MONITORING));
        assertFalse(parsed.garagePrefs().containsKey(GenericKeyAutomation.KEY_RESUME_ON_ARM));
        assertFalse(parsed.garagePrefs().containsKey(GalaxyProximity.RESUME_ON_ARM));
        assertFalse(parsed.garagePrefs().containsKey(LynkKeyAutomation.RESUME_ON_ARM));
    }

    private static JSONObject syntheticExternalRules(String id, String name, String pkg) throws Exception {
        return new JSONObject()
                .put("schema", 2)
                .put("id", id)
                .put("name", name)
                .put("version", 1)
                .put("minPhoneVersionCode", 185)
                .put("officialVersionName", "3.8.8")
                .put("packageName", pkg)
                .put("provider", pkg + ".WidgetProvider")
                .put("officialVersion", 100)
                .put("certificate", VALID_CERT_SHA)
                .put("layout", "widget_main")
                .put("icon", new JSONObject().put("path", "chery/v2/icon.webp").put("sha256", VALID_CERT_SHA))
                .put("changeNotes", "测试规则")
                .put("fields", new JSONObject()
                        .put("login", "rl_unlogin")
                        .put("total", "tv_range")
                        .put("battery", "tv_soc")
                        .put("motion", "tv_lock")
                        .put("time", "tv_time"))
                .put("controls", new JSONObject()
                        .put("profile", "icon_buttons")
                        .put("vehicleContainer", "rl_vehicle_root")
                        .put("refresh", "btn_refresh")
                        .put("iconPrefix", "ic_")
                        .put("slots", new JSONArray()
                                .put(new JSONObject().put("container", "slot_1").put("icon", "ic_1"))
                                .put(new JSONObject().put("container", "slot_2").put("icon", "ic_2")))
                        .put("actions", new JSONArray()
                                .put(new JSONObject()
                                        .put("id", "unlock")
                                        .put("label", "解锁")
                                        .put("tap", new JSONArray().put("ic_unlock")))
                                .put(new JSONObject()
                                        .put("id", "lock")
                                        .put("label", "上锁")
                                        .put("direction", "lock")
                                        .put("tap", new JSONArray().put("ic_lock")))));
    }

    private static final class InMemoryPrefs {
        private final Map<String, Object> data = new HashMap<String, Object>();

        @SuppressWarnings("unchecked")
        SharedPreferences asSharedPreferences() {
            final SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                    SharedPreferences.Editor.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.Editor.class},
                    new InvocationHandler() {
                        private final Map<String, Object> staged = new HashMap<String, Object>();
                        private boolean clearAll;

                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String name = method.getName();
                            if ("putString".equals(name) || "putInt".equals(name)
                                    || "putLong".equals(name) || "putFloat".equals(name)
                                    || "putBoolean".equals(name)) {
                                staged.put((String) args[0], args[1]);
                                return proxy;
                            }
                            if ("putStringSet".equals(name)) {
                                Set<String> incoming = (Set<String>) args[1];
                                staged.put((String) args[0], incoming == null
                                        ? null
                                        : Collections.unmodifiableSet(new LinkedHashSet<String>(incoming)));
                                return proxy;
                            }
                            if ("remove".equals(name)) {
                                staged.put((String) args[0], null);
                                return proxy;
                            }
                            if ("clear".equals(name)) {
                                clearAll = true;
                                return proxy;
                            }
                            if ("commit".equals(name) || "apply".equals(name)) {
                                if (clearAll) {
                                    data.clear();
                                    clearAll = false;
                                }
                                for (Map.Entry<String, Object> e : staged.entrySet()) {
                                    if (e.getValue() == null) data.remove(e.getKey());
                                    else data.put(e.getKey(), e.getValue());
                                }
                                staged.clear();
                                return Boolean.TRUE;
                            }
                            throw new UnsupportedOperationException(name);
                        }
                    });

            return (SharedPreferences) Proxy.newProxyInstance(
                    SharedPreferences.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.class},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String name = method.getName();
                            if ("getAll".equals(name)) {
                                return Collections.unmodifiableMap(new HashMap<String, Object>(data));
                            }
                            if ("contains".equals(name)) {
                                return Boolean.valueOf(data.containsKey((String) args[0]));
                            }
                            if ("getString".equals(name)) {
                                return data.containsKey((String) args[0]) ? data.get((String) args[0]) : args[1];
                            }
                            if ("getInt".equals(name)) {
                                return data.containsKey((String) args[0])
                                        ? Integer.valueOf(((Number) data.get(args[0])).intValue()) : args[1];
                            }
                            if ("getLong".equals(name)) {
                                return data.containsKey((String) args[0])
                                        ? Long.valueOf(((Number) data.get(args[0])).longValue()) : args[1];
                            }
                            if ("getFloat".equals(name)) {
                                return data.containsKey((String) args[0])
                                        ? Float.valueOf(((Number) data.get(args[0])).floatValue()) : args[1];
                            }
                            if ("getBoolean".equals(name)) {
                                return data.containsKey((String) args[0]) ? (Boolean) data.get(args[0]) : args[1];
                            }
                            if ("getStringSet".equals(name)) {
                                return data.containsKey((String) args[0]) ? data.get((String) args[0]) : args[1];
                            }
                            if ("edit".equals(name)) {
                                return editor;
                            }
                            if ("registerOnSharedPreferenceChangeListener".equals(name)
                                    || "unregisterOnSharedPreferenceChangeListener".equals(name)) {
                                return null;
                            }
                            throw new UnsupportedOperationException(name);
                        }
                    });
        }
    }
}
