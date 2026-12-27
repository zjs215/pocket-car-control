package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit tests for FB-261227-LXHY:
 * <ul>
 *   <li>Single-vehicle garage ({@code BYD}) brand reconciliation when {@code ModuleSettings.brand()}
 *       is out of sync with {@code activeVehicle()} (e.g. interrupted temporary {@code GWM} removal
 *       or backup restore);</li>
 *   <li>Explicit outgoing vehicle tracking after {@link VehicleProfileStore#removeVehicle} so
 *       switching back to a remaining sibling still enforces twin confirmation;</li>
 *   <li>Vela Lite ({@code lite=true}, ~512 KB QuickJS heap) car-image chunk budget enforcement
 *       ({@link CarImage#LITE_TARGET_CHUNKS} / {@link CarImage#LITE_MAX_CHUNKS}).</li>
 * </ul>
 */
public final class SingleGarageBrandAndVelaLiteImageTest {

    private static final String CERT_SHA =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String BYD_PACK_SHA =
            "1111111111111111111111111111111111111111111111111111111111111111";
    private static final String GWM_PACK_SHA =
            "2222222222222222222222222222222222222222222222222222222222222222";

    @Test
    public void reconcileActiveBrandFixesStaleGwmBrandInSingleVehicleBydGarage() throws Exception {
        InMemoryPrefs backing = new InMemoryPrefs();
        SharedPreferences prefs = backing.asSharedPreferences();
        ModuleSettings modules = new ModuleSettings(prefs);

        BrandConfig byd = new BrandConfig(BrandPack.parse(loadRepoBrandPackJson("byd.json"), BYD_PACK_SHA));
        BrandConfig gwm = new BrandConfig(BrandPack.parse(loadRepoBrandPackJson("gwm.json"), GWM_PACK_SHA));
        List<BrandConfig> catalog = Arrays.asList(
                BrandConfig.GALAXY,
                BrandConfig.LYNKCO,
                BrandConfig.ZEEKR,
                byd,
                gwm);
        modules.setExternalBrands(Arrays.asList(byd, gwm));

        VehicleProfileStore store = new VehicleProfileStore(prefs);
        long now = 1_735_264_200_000L;

        // 1. Create primary BYD vehicle (bound to widget 301 and armed).
        modules.selectBrand(byd, true);
        VehicleProfile bydVeh = store.createVehicle(byd, "宋L EV", 301, true, now);
        prefs.edit()
                .putInt("armedCardId", 301)
                .putString("armedBrand", "BYD")
                .putInt("armedPackVersion", byd.pack.version())
                .putString("armedPackSha256", byd.pack.payloadSha256())
                .apply();
        store.updateActiveAuthorization(
                byd,
                301,
                true,
                "byd_sig",
                VehicleIdentityAnchor.capture("宋L EV", "px_byd001", false),
                now + 100L);

        // 2. User temporarily adds & switches to GWM, then removes GWM, leaving a crash/race window
        //    where activeVehicleId already reverted to BYD (garage count = 1) while modules.brand() is still GWM.
        VehicleProfile gwmVeh = store.createVehicle(gwm, "长城汽车", -1, false, now + 1_000L);
        store.switchVehicle(gwmVeh.vehicleId(), modules, byd, gwm, true, "", now + 1_100L);
        assertEquals("GWM", modules.brand().id);

        assertTrue(store.removeVehicle(gwmVeh.vehicleId(), null));
        assertEquals(1, store.listVehicles().size());
        assertEquals(bydVeh.vehicleId(), store.activeVehicleId());
        // Before reconciliation, ModuleSettings still points to GWM:
        assertEquals("GWM", modules.brand().id);

        // 3. Reconciling on startup/restore aligns ModuleSettings.brand() and live prefs back to BYD.
        VehicleProfile reconciled = store.reconcileActiveBrand(modules, catalog, now + 2_000L);
        assertNotNull(reconciled);
        assertEquals(bydVeh.vehicleId(), reconciled.vehicleId());
        assertEquals("BYD", modules.brand().id);
        assertEquals("宋L EV", prefs.getString("vehicleName", ""));
        assertEquals(301, prefs.getInt("armedCardId", -1));
        assertEquals("BYD", prefs.getString("armedBrand", ""));
    }

    @Test
    public void switchAfterRemovePreservesTwinConfirmationRequirement() throws Exception {
        InMemoryPrefs backing = new InMemoryPrefs();
        SharedPreferences prefs = backing.asSharedPreferences();
        ModuleSettings modules = new ModuleSettings(prefs);
        BrandConfig byd = new BrandConfig(BrandPack.parse(loadRepoBrandPackJson("byd.json"), BYD_PACK_SHA));
        modules.setExternalBrands(Collections.singletonList(byd));

        VehicleProfileStore store = new VehicleProfileStore(prefs);
        long now = 1_735_264_500_000L;

        VehicleProfile car1 = store.createVehicle(byd, "海豹06", 401, true, now);
        store.recalibrateIdentityAnchor(
                car1.vehicleId(), VehicleIdentityAnchor.capture("", "px_same", false), now + 10L);
        VehicleProfile car2 = store.createVehicle(byd, "秦L", 401, false, now + 20L);
        store.recalibrateIdentityAnchor(
                car2.vehicleId(), VehicleIdentityAnchor.capture("", "px_same", false), now + 30L);

        // Switch to car2 and remove car2: activeId jumps to car1 inside removeVehicle,
        // so explicitOutgoingVehicleId must prevent switchVehicle from treating car1 as unchanged.
        store.switchVehicle(car2.vehicleId(), modules, byd, byd, true, "", now + 40L);
        String removedId = car2.vehicleId();

        // Add a 3rd twin car3 so car1 still has an identical-follower sibling after car2 is removed.
        VehicleProfile car3 = store.createVehicle(byd, "汉EV", 401, false, now + 50L);
        store.recalibrateIdentityAnchor(
                car3.vehicleId(), VehicleIdentityAnchor.capture("", "px_same", false), now + 60L);
        store.confirmTwinSwitchForSession(car1.vehicleId());
        assertTrue(store.isTwinSwitchConfirmed(car1.vehicleId()));

        store.switchVehicle(removedId, modules, byd, byd, true, "", now + 70L);
        assertTrue(store.removeVehicle(removedId, null));
        assertEquals(car1.vehicleId(), store.activeVehicleId());

        VehicleProfileStore.SwitchVehicleResult switched = store.switchVehicle(
                removedId, car1.vehicleId(), modules, byd, byd, true, "", now + 80L);
        assertTrue(switched.requiresTwinSwitchConfirm());
        assertFalse(store.isTwinSwitchConfirmed(car1.vehicleId()));
    }

    @Test
    public void velaLiteCarImagePolicyPreservesStandard320x136ClarityAndBlocksOnlyExtremeOutliers() throws Exception {
        assertEquals(CarImage.TARGET_CHUNKS, CarImage.LITE_TARGET_CHUNKS);
        assertEquals(48, CarImage.LITE_TARGET_CHUNKS);

        // Standard full-resolution (320x136, ~45 KB / 43 chunks <= 48 TARGET_CHUNKS) car image
        // must be delivered 100% intact to Vela Lite without aggressive downscaling.
        byte[] standardHdBytes = new byte[45_000];
        Arrays.fill(standardHdBytes, (byte) 0x5A);
        CarImage.Packaged standardHd = CarImage.packagePng(standardHdBytes);
        assertNotNull(standardHd);
        assertTrue(standardHd.chunks().size() > 30);
        assertTrue(standardHd.chunks().size() <= CarImage.LITE_TARGET_CHUNKS);
        assertEquals(standardHd, CarImage.resolveWearCarImage(standardHd, standardHd, true));
        assertEquals(standardHd, CarImage.resolveWearCarImage(standardHd, null, true));
        assertEquals(standardHd, CarImage.selectLitePackaged(standardHd, null));

        // Slightly above TARGET_CHUNKS (e.g. 56 KB / 54 chunks <= 64 LITE_MAX_CHUNKS) also passes intact.
        byte[] upperNormalBytes = new byte[56_000];
        Arrays.fill(upperNormalBytes, (byte) 0x4B);
        CarImage.Packaged upperNormal = CarImage.packagePng(upperNormalBytes);
        assertNotNull(upperNormal);
        assertTrue(upperNormal.chunks().size() > CarImage.TARGET_CHUNKS);
        assertTrue(upperNormal.chunks().size() <= CarImage.LITE_MAX_CHUNKS);
        assertEquals(upperNormal, CarImage.resolveWearCarImage(upperNormal, null, true));
        assertEquals(upperNormal, CarImage.selectLitePackaged(upperNormal, null));

        // Extreme un-normalized raw payload (> 64 LITE_MAX_CHUNKS, e.g. 90 KB / 86 chunks)
        // stays intact on non-Lite sessions, while Vela Lite uses the normalized TIERS variant or drops safely.
        byte[] extremeBytes = new byte[90_000];
        Arrays.fill(extremeBytes, (byte) 0x3C);
        CarImage.Packaged extreme = CarImage.packagePng(extremeBytes);
        assertNotNull(extreme);
        assertTrue(extreme.chunks().size() > CarImage.LITE_MAX_CHUNKS);

        assertEquals(extreme, CarImage.resolveWearCarImage(extreme, standardHd, false));
        assertEquals(standardHd, CarImage.resolveWearCarImage(extreme, standardHd, true));
        assertNull(CarImage.resolveWearCarImage(extreme, null, true));

        // CustomCarImageStore delivers full 45 KB standard HD custom image to Vela Lite untouched,
        // and only blocks un-decodable raw payloads exceeding LITE_MAX_CHUNKS.
        File tempDir = Files.createTempDirectory("lite_custom_car_test").toFile();
        try {
            CustomCarImageStore store = new CustomCarImageStore(tempDir);
            store.saveCustomPngBytes("veh_byd_hd", standardHdBytes);
            CarImage.Packaged liteHdCustom = store.packagedForVehicleMode(
                    "veh_byd_hd", "BYD", WearDialConfig.CarMode.CUSTOM, true);
            assertNotNull(liteHdCustom);
            assertEquals(standardHd.hash(), liteHdCustom.hash());
            assertEquals(standardHd.chunks().size(), liteHdCustom.chunks().size());

            store.saveCustomPngBytes("veh_byd_extreme", extremeBytes);
            assertNotNull(store.packagedForVehicleMode("veh_byd_extreme", "BYD", WearDialConfig.CarMode.CUSTOM, false));
            assertNull(store.packagedForVehicleMode("veh_byd_extreme", "BYD", WearDialConfig.CarMode.CUSTOM, true));
        } finally {
            File[] children = tempDir.listFiles();
            if (children != null) {
                for (File child : children) {
                    //noinspection ResultOfMethodCallIgnored
                    child.delete();
                }
            }
            //noinspection ResultOfMethodCallIgnored
            tempDir.delete();
        }
    }

    private static JSONObject loadRepoBrandPackJson(String fileName) throws IOException, JSONException {
        File direct = new File("../brand-packs/" + fileName);
        if (!direct.isFile()) {
            direct = new File("../../brand-packs/" + fileName);
        }
        if (!direct.isFile()) {
            direct = new File("brand-packs/" + fileName);
        }
        byte[] bytes = Files.readAllBytes(direct.toPath());
        return new JSONObject(new String(bytes, StandardCharsets.UTF_8));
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
                                Set<String> src = (Set<String>) args[1];
                                staged.put((String) args[0], src == null ? null
                                        : Collections.unmodifiableSet(new HashSet<String>(src)));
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
                                String key = (String) args[0];
                                return data.containsKey(key) ? data.get(key) : args[1];
                            }
                            if ("getInt".equals(name)) {
                                String key = (String) args[0];
                                return data.containsKey(key) ? Integer.valueOf(((Number) data.get(key)).intValue()) : args[1];
                            }
                            if ("getLong".equals(name)) {
                                String key = (String) args[0];
                                return data.containsKey(key) ? Long.valueOf(((Number) data.get(key)).longValue()) : args[1];
                            }
                            if ("getFloat".equals(name)) {
                                String key = (String) args[0];
                                return data.containsKey(key) ? Float.valueOf(((Number) data.get(key)).floatValue()) : args[1];
                            }
                            if ("getBoolean".equals(name)) {
                                String key = (String) args[0];
                                return data.containsKey(key) ? (Boolean) data.get(key) : args[1];
                            }
                            if ("getStringSet".equals(name)) {
                                String key = (String) args[0];
                                return data.containsKey(key) ? data.get(key) : args[1];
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
