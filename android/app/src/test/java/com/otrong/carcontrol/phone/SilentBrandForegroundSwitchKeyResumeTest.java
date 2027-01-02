package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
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
 * Pure Java 8 (zero Robolectric) regression suite for FB-270102-JZBU:
 * when a pure background-broadcast brand (such as Changan Yinliyu {@code changan-v4}) already has
 * a bound Generic Proximity Key and the user toggles on "允许跳转官方 App 执行":
 * 1) pausing monitoring must never misreport "车控授权已关闭，监测已暂停" or discard active monitoring intent;
 * 2) the proximity key card must show "已暂停 · 前台跳转已开启" with preserved binding context instead of "待绑定";
 * 3) tapping "切换为后台静默控车" (or disabling the switch in settings) must automatically restore active
 *    monitoring and display an accurate toast matching the bound/resumed state.
 */
public final class SilentBrandForegroundSwitchKeyResumeTest {

    private static final String PACK_SHA =
            "0bdded5131040bdded5131040bdded5131040bdded5131040bdded5131040bdd";

    @Test
    public void foregroundBlockPreservesActiveMonitoringIntentAndRestoresOnUnblock() {
        InMemoryPrefs store = new InMemoryPrefs();
        SharedPreferences prefs = store.asSharedPreferences();

        // Case 1: Active monitoring -> foreground block pauses live flag and records deferred resume
        prefs.edit().putBoolean(GenericKeyAutomation.KEY_MONITORING, true).apply();
        assertTrue(GenericKeyAutomation.pauseSavedMonitoringForForegroundBlock(prefs, true));
        assertFalse(prefs.getBoolean(GenericKeyAutomation.KEY_MONITORING, false));
        assertTrue(prefs.getBoolean(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK, false));

        // Repeated service ticks while blocked must be idempotent and never lose deferred resume intent
        assertTrue(GenericKeyAutomation.pauseSavedMonitoringForForegroundBlock(prefs, false));
        assertTrue(prefs.getBoolean(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK, false));

        // Switching back to background silent control restores KEY_MONITORING and clears deferred flag
        assertTrue(GenericKeyAutomation.consumeDeferredMonitoringOnForegroundUnblock(prefs, true));
        assertTrue(prefs.getBoolean(GenericKeyAutomation.KEY_MONITORING, false));
        assertFalse(prefs.getBoolean(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK, false));

        // Case 2: Bound key with monitoring OFF -> foreground block must NOT auto-start on unblock
        prefs.edit().putBoolean(GenericKeyAutomation.KEY_MONITORING, false).apply();
        assertFalse(GenericKeyAutomation.pauseSavedMonitoringForForegroundBlock(prefs, false));
        assertFalse(prefs.getBoolean(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK, false));
        assertFalse(GenericKeyAutomation.consumeDeferredMonitoringOnForegroundUnblock(prefs, true));
        assertFalse(prefs.getBoolean(GenericKeyAutomation.KEY_MONITORING, false));

        // Case 3: Ineligible on unblock (e.g. permissions revoked) consumes flag safely without enabling
        prefs.edit().putBoolean(GenericKeyAutomation.KEY_MONITORING, true).apply();
        assertTrue(GenericKeyAutomation.pauseSavedMonitoringForForegroundBlock(prefs, false));
        assertFalse(GenericKeyAutomation.consumeDeferredMonitoringOnForegroundUnblock(prefs, false));
        assertFalse(prefs.getBoolean(GenericKeyAutomation.KEY_MONITORING, false));
        assertFalse(prefs.getBoolean(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK, false));
    }

    @Test
    public void cardSubtitleDetailStatusAndToastReflectBoundProfileAndAutoResumeTruthfully() {
        // Already-bound silent brand with foreground switch mistakenly ON -> shows paused reason, not "待绑定"
        assertEquals("已暂停 · 前台跳转已开启",
                BluetoothKeyPanelController.keyPanelStateLabel(
                        MainActivity.KeyStep.KEY, false, GalaxyProximity.ScanState.STOPPED, "",
                        true, true));

        // Already-bound foreground-required brand missing Shizuku booster -> shows relay pause reason
        assertEquals("已暂停 · 待配置无感接力",
                BluetoothKeyPanelController.keyPanelStateLabel(
                        MainActivity.KeyStep.KEY, false, GalaxyProximity.ScanState.STOPPED, "",
                        true, false));

        // Unbound profile still shows "待绑定"
        assertEquals("待绑定",
                BluetoothKeyPanelController.keyPanelStateLabel(
                        MainActivity.KeyStep.KEY, false, GalaxyProximity.ScanState.STOPPED, "",
                        false, true));

        String boundDetail = BluetoothKeyPanelController.foregroundSwitchSilentBlockDetail(
                true, "UNI-Z · 尾号 21:B3");
        assertTrue(boundDetail.contains("已保留无感钥匙配置（UNI-Z · 尾号 21:B3）"));
        assertTrue(boundDetail.contains("允许跳转官方 App 执行"));
        assertTrue(boundDetail.contains("恢复无感钥匙"));

        String unboundDetail = BluetoothKeyPanelController.foregroundSwitchSilentBlockDetail(false, "");
        assertFalse(unboundDetail.contains("已保留无感钥匙配置"));
        assertTrue(unboundDetail.contains("绑定无感钥匙"));

        // Toast copy distinguishes resumed vs bound-idle vs unbound
        assertEquals("已切换为后台静默控车，无感钥匙监测已自动恢复",
                BluetoothKeyPanelController.silentControlSwitchToast(true, true));
        assertEquals("已切换为后台静默控车，点击右上角开关即可启动监测",
                BluetoothKeyPanelController.silentControlSwitchToast(false, true));
        assertEquals("已切换为后台静默控车，请点击「绑定无感钥匙」继续",
                BluetoothKeyPanelController.silentControlSwitchToast(false, false));

        // Armed READY card never surfaces contradictory stale "车控授权已关闭，监测已暂停"
        assertEquals("", BluetoothKeyPanelController.sanitizeReadyStatusWhenArmed("监测已暂停"));
        assertEquals("", BluetoothKeyPanelController.sanitizeReadyStatusWhenArmed(
                GenericKeyAutomation.UNAUTHORIZED_PAUSED_STATUS));
        assertEquals("", BluetoothKeyPanelController.sanitizeReadyStatusWhenArmed(
                GenericKeyAutomation.FOREGROUND_PAUSED_STATUS));
        assertEquals("已保存无感钥匙与当前车卡绑定",
                BluetoothKeyPanelController.sanitizeReadyStatusWhenArmed("已保存无感钥匙与当前车卡绑定"));
    }

    @Test
    public void backupAndMultiVehicleSwitchHandleForegroundUnblockFlagSafely() throws Exception {
        JSONObject envelope = new JSONObject()
                .put("meta", new JSONObject().put("appWidgetId", 501).put("armed", true))
                .put("brandKeys", new JSONObject()
                        .put(GenericKeyAutomation.KEY_NAME, "UNI-Z")
                        .put(GenericKeyAutomation.KEY_MONITORING, true)
                        .put(GenericKeyAutomation.KEY_RESUME_ON_ARM, true)
                        .put(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK, true));
        String sanitizedSnapshot = VehicleProfileStore.sanitizeVehicleSnapshotForBackup(envelope.toString());
        JSONObject sanitizedKeys = new JSONObject(sanitizedSnapshot).getJSONObject("brandKeys");
        assertEquals("UNI-Z", sanitizedKeys.getString(GenericKeyAutomation.KEY_NAME));
        assertFalse(sanitizedKeys.has(GenericKeyAutomation.KEY_MONITORING));
        assertFalse(sanitizedKeys.has(GenericKeyAutomation.KEY_RESUME_ON_ARM));
        assertFalse(sanitizedKeys.has(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK));

        Map<String, Object> rawGarage = new HashMap<String, Object>();
        rawGarage.put(GenericKeyAutomation.KEY_NAME, "UNI-Z");
        rawGarage.put(GenericKeyAutomation.KEY_MONITORING, Boolean.TRUE);
        rawGarage.put(GenericKeyAutomation.KEY_RESUME_ON_ARM, Boolean.TRUE);
        rawGarage.put(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK, Boolean.TRUE);
        byte[] backupBytes = AppConfigBackup.serializeBackup(
                1_767_340_000_000L, "1.1.15", 279,
                rawGarage,
                Collections.<String, Object>emptyMap(),
                Collections.<String, Object>emptyMap(),
                Collections.<String, Object>emptyMap(),
                Collections.<AppConfigBackup.BrandPackItem>emptyList(),
                Collections.<AppConfigBackup.CustomImageItem>emptyList());
        AppConfigBackup.ParsedBackup parsed = AppConfigBackup.parseBackup(backupBytes);
        assertEquals("UNI-Z", parsed.garagePrefs().get(GenericKeyAutomation.KEY_NAME));
        assertFalse(parsed.garagePrefs().containsKey(GenericKeyAutomation.KEY_MONITORING));
        assertFalse(parsed.garagePrefs().containsKey(GenericKeyAutomation.KEY_RESUME_ON_ARM));
        assertFalse(parsed.garagePrefs().containsKey(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK));

        InMemoryPrefs mainMap = new InMemoryPrefs();
        InMemoryPrefs lynkPlanMap = new InMemoryPrefs();
        InMemoryPrefs genericPlanMap = new InMemoryPrefs();
        SharedPreferences prefs = mainMap.asSharedPreferences();

        BrandPack changanPack = BrandPack.parse(
                new JSONObject(readRepoFile("brand-packs/changan.json")), PACK_SHA);
        BrandConfig changan = new BrandConfig(changanPack);
        ModuleSettings modules = new ModuleSettings(prefs);
        modules.setExternalBrands(Arrays.asList(changan));
        modules.selectBrand(changan, false);

        long now = 1_767_340_000_000L;
        VehicleProfileStore store = new VehicleProfileStore(
                prefs, lynkPlanMap.asSharedPreferences(), genericPlanMap.asSharedPreferences());
        store.migrateFromV1IfNeeded(
                Arrays.asList(BrandConfig.GALAXY, BrandConfig.LYNKCO, changan), null, now);
        VehicleProfile carA = store.ensureVehicleForBrand(changan, false, now);
        assertNotNull(carA);

        prefs.edit()
                .putString(changan.cardsKey, "[{\"id\":501}]")
                .putInt("armedCardId", 501)
                .putString("armedBrand", changan.id)
                .putInt("armedPackVersion", changanPack.version())
                .putString("armedPackSha256", PACK_SHA)
                .putString("armedCardSignature", "changan:sig_501")
                .putString(GenericKeyAutomation.KEY_NAME, "UNI-Z")
                .putBoolean(GenericKeyAutomation.KEY_UNLOCK, true)
                .putBoolean(GenericKeyAutomation.KEY_LOCK, true)
                .putBoolean(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK, true)
                .apply();
        store.updateActiveAuthorization(
                changan, 501, true, "changan:sig_501",
                VehicleIdentityAnchor.capture("UNI-Z", "px_501", false), now + 10L);

        VehicleProfile carB = store.createVehicle(BrandConfig.LYNKCO, "领克08", 602, false, now + 20L);
        store.switchVehicle(carB.vehicleId(), modules, changan, BrandConfig.LYNKCO, true, "", now + 30L);
        assertFalse("Switching to Lynk must clear generic foreground-unblock flag from live prefs",
                prefs.getBoolean(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK, false));

        VehicleProfileStore.SwitchVehicleResult backToArmedChangan = store.switchVehicle(
                carA.vehicleId(), modules, BrandConfig.LYNKCO, changan, true, "changan:sig_501", now + 40L);
        assertTrue(backToArmedChangan.restoredArmed());
        assertTrue("Switching back to armed Changan preserves deferred foreground-unblock intent",
                prefs.getBoolean(GenericKeyAutomation.KEY_RESUME_ON_FOREGROUND_UNBLOCK, false));
    }

    @Test
    public void sourceWiringGuardSeparatesForegroundBlockFromUnauthorizedDisarm() throws IOException {
        String serviceSrc = readPhoneJava("GenericKeyService.java");
        String automationSrc = readPhoneJava("GenericKeyAutomation.java");
        String coordinatorSrc = readPhoneJava("ConfirmationCoordinator.java");
        String panelSrc = readPhoneJava("BluetoothKeyPanelController.java");

        assertTrue(serviceSrc.contains("app.genericKey.pauseForForegroundBlocked();"));
        assertFalse(serviceSrc.contains("card == GenericKeyAutomation.CardState.FOREGROUND_BLOCKED) {\n"
                + "            app.genericKey.pauseForUnauthorized();"));
        assertTrue(automationSrc.contains("onForegroundLaunchPolicyChanged()"));
        assertTrue(coordinatorSrc.contains("app.genericKey.onForegroundLaunchPolicyChanged();"));
        assertTrue(panelSrc.contains("silentControlSwitchToast(resumed, app.genericKey.profileConfigured())"));
    }

    private static String readPhoneJava(String fileName) throws IOException {
        return readRepoFile("android/app/src/main/java/com/otrong/carcontrol/phone/" + fileName);
    }

    private static String readRepoFile(String relativeFromRepoRoot) throws IOException {
        File cwd = new File(".").getCanonicalFile();
        File cursor = cwd;
        while (cursor != null) {
            File candidate = new File(cursor, relativeFromRepoRoot);
            if (candidate.isFile()) {
                return readUtf8(candidate);
            }
            cursor = cursor.getParentFile();
        }
        throw new IOException("Cannot locate repo file: " + relativeFromRepoRoot + " from " + cwd);
    }

    private static String readUtf8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FileInputStream in = new FileInputStream(file);
        try {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static final class InMemoryPrefs {
        final Map<String, Object> data = new HashMap<String, Object>();

        SharedPreferences asSharedPreferences() {
            return (SharedPreferences) Proxy.newProxyInstance(
                    SharedPreferences.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.class},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String name = method.getName();
                            if ("getAll".equals(name)) {
                                return new HashMap<String, Object>(data);
                            }
                            if ("contains".equals(name)) {
                                return data.containsKey(args[0]);
                            }
                            if ("edit".equals(name)) {
                                return newEditor();
                            }
                            if ("getString".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof String ? v : args[1];
                            }
                            if ("getStringSet".equals(name)) {
                                Object v = data.get(args[0]);
                                if (v instanceof Set) {
                                    @SuppressWarnings("unchecked")
                                    Set<String> s = (Set<String>) v;
                                    return new LinkedHashSet<String>(s);
                                }
                                return args[1];
                            }
                            if ("getInt".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof Integer ? v : args[1];
                            }
                            if ("getLong".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof Long ? v : args[1];
                            }
                            if ("getFloat".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof Float ? v : args[1];
                            }
                            if ("getBoolean".equals(name)) {
                                Object v = data.get(args[0]);
                                return v instanceof Boolean ? v : args[1];
                            }
                            return null;
                        }
                    });
        }

        private SharedPreferences.Editor newEditor() {
            final Map<String, Object> staged = new HashMap<String, Object>();
            final Set<String> removals = new LinkedHashSet<String>();
            final boolean[] clearAll = new boolean[]{false};
            return (SharedPreferences.Editor) Proxy.newProxyInstance(
                    SharedPreferences.Editor.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.Editor.class},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String name = method.getName();
                            if ("clear".equals(name)) {
                                clearAll[0] = true;
                                staged.clear();
                                removals.clear();
                                return proxy;
                            }
                            if ("remove".equals(name)) {
                                String k = (String) args[0];
                                staged.remove(k);
                                removals.add(k);
                                return proxy;
                            }
                            if (name.startsWith("put") && args != null && args.length == 2) {
                                String k = (String) args[0];
                                Object v = args[1];
                                if (v == null) {
                                    staged.remove(k);
                                    removals.add(k);
                                } else if ("putStringSet".equals(name) && v instanceof Set) {
                                    @SuppressWarnings("unchecked")
                                    Set<String> s = (Set<String>) v;
                                    removals.remove(k);
                                    staged.put(k, Collections.unmodifiableSet(new LinkedHashSet<String>(s)));
                                } else {
                                    removals.remove(k);
                                    staged.put(k, v);
                                }
                                return proxy;
                            }
                            if ("apply".equals(name) || "commit".equals(name)) {
                                if (clearAll[0]) data.clear();
                                for (String r : removals) data.remove(r);
                                data.putAll(staged);
                                return Boolean.TRUE;
                            }
                            return proxy;
                        }
                    });
        }
    }
}
