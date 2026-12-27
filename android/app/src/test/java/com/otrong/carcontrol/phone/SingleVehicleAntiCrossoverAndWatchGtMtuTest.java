package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Regression suite for:
 * 1. FB-261226-JPH4: vivo WATCH GT BlueOS BLE dynamic MTU handshake stall / ATT timeout self-healing
 *    fallback to legacy 20-byte ATT framing;
 * 2. FB-261225-K98R: Single-vehicle garage (car count == 1) false-positive Tier 2 anti-crossover
 *    FREEZE_MISMATCHED_VEHICLE after v1->v2 migration or official App 2.0.0 car artwork refresh.
 */
public final class SingleVehicleAntiCrossoverAndWatchGtMtuTest {

    @Test
    public void blueOsDynamicMtuFallsBackToLegacy20BOnlyWhenHandshakeFailsBeforeFirstWatchFrame() {
        // Default production policy locks safe 20B ATT framing (zero ATT_EXCHANGE_MTU_REQ on shared vivo Health ACL)
        assertFalse(BlueOsWatchLink.DEFAULT_DYNAMIC_MTU_ENABLED);
        assertFalse(BlueOsWatchLink.shouldAttemptDynamicMtu(false));
        assertFalse(BlueOsWatchLink.shouldAttemptDynamicMtu(true));
        // Opt-in dynamic MTU helper remains gated by target fallback latch
        assertTrue(BlueOsWatchLink.shouldAttemptDynamicMtu(true, false));
        assertFalse(BlueOsWatchLink.shouldAttemptDynamicMtu(true, true));

        // 1. 800ms requestMtu(247) stall or 10s ATT read/write timeout before any valid watch frame -> fallback!
        assertTrue(BlueOsWatchLink.shouldFallbackToLegacy20BMtu(true, false, "mtu_negotiation_timeout"));
        assertTrue(BlueOsWatchLink.shouldFallbackToLegacy20BMtu(true, false, "att_timeout"));
        assertTrue(BlueOsWatchLink.shouldFallbackToLegacy20BMtu(true, false, "att_dispatch_failed"));
        assertTrue(BlueOsWatchLink.shouldFallbackToLegacy20BMtu(true, false, "peer_disconnected"));
        assertTrue(BlueOsWatchLink.shouldFallbackToLegacy20BMtu(true, false, "write_status_133"));
        assertTrue(BlueOsWatchLink.shouldFallbackToLegacy20BMtu(true, false, "read_status_14"));

        // 2. Once watch has delivered at least one valid frame, transient later disconnects must NOT lock out dynamic MTU
        assertFalse(BlueOsWatchLink.shouldFallbackToLegacy20BMtu(true, true, "att_timeout"));
        assertFalse(BlueOsWatchLink.shouldFallbackToLegacy20BMtu(true, true, "peer_disconnected"));

        // 3. Sessions that never attempted dynamic MTU or non-ATT reasons do not re-trigger fallback
        assertFalse(BlueOsWatchLink.shouldFallbackToLegacy20BMtu(false, false, "att_timeout"));
        assertFalse(BlueOsWatchLink.shouldFallbackToLegacy20BMtu(true, false, "service_missing"));
        assertFalse(BlueOsWatchLink.shouldFallbackToLegacy20BMtu(true, false, ""));
        assertFalse(BlueOsWatchLink.shouldFallbackToLegacy20BMtu(true, false, null));
    }

    @Test
    public void singleVehicleGarageDoesNotFalseFreezeOnOfficialAppArtworkUpdateAndAutoHealsAnchor() {
        SharedPreferences prefs = createJava8InMemoryPrefs();
        prefs.edit()
                .putString(BrandConfig.GALAXY.cardsKey, "[{\"id\":101,\"bindings\":[]}]")
                .putInt("armedCardId", 101)
                .putString("armedBrand", "GALAXY")
                .putString("armedCardSignature", "109000:1720000000:px_old_galaxy_v1")
                .putString("galaxyProximity.signature", "109000:1720000000:px_old_galaxy_v1")
                .apply();

        VehicleProfileStore store = new VehicleProfileStore(prefs);
        long t0 = 1_735_300_000_000L;
        store.migrateFromV1IfNeeded(Arrays.asList(BrandConfig.GALAXY, BrandConfig.LYNKCO), null, t0);

        // 1. Fresh v1->v2 migration must NOT poison identityAnchor with stale Bluetooth-key signature
        VehicleProfile migrated = store.getVehicle("veh_galaxy");
        assertNotNull(migrated);
        assertEquals(1, store.listVehicles().size());
        assertTrue("v1 migration must leave anti-crossover identityAnchor clean",
                migrated.identityAnchor().isEmpty());

        // 2. Even if an already-migrated 0.10.8 user has a persisted stale px_ anchor in a 1-car garage
        // (exact FB-261225-K98R reproduction: Galaxy 2.0.0 WgProviderMiddle has configure="" & liveModel="",
        // and wg_iv_car_model changed to px_galaxy_200_new), it must ALLOW rather than FREEZE_MISMATCHED_VEHICLE!
        store.recalibrateIdentityAnchor(
                "veh_galaxy",
                VehicleIdentityAnchor.capture("", "px_old_galaxy_v1", false),
                t0 + 10L);
        VehicleProfile preHeal = store.getVehicle("veh_galaxy");
        assertEquals("px_old_galaxy_v1", preHeal.identityAnchor().pixelFingerprint());

        Set<String> liveCompat = Collections.singleton("px_galaxy_200_new");
        VehicleIdentityAnchor.Evaluation singleCarEval = store.evaluateActiveAntiCrossover(
                preHeal, BrandConfig.GALAXY, "", "px_galaxy_200_new", liveCompat, false);
        assertEquals(VehicleIdentityAnchor.VerdictKind.ALLOW, singleCarEval.verdict());
        assertTrue(singleCarEval.allowCacheWrite());
        assertTrue(singleCarEval.allowRemoteControl());

        // Stored anchor auto-heals to the new 2.0.0 car artwork hash for future multi-car additions
        VehicleProfile healed = store.getVehicle("veh_galaxy");
        assertEquals("px_galaxy_200_new", healed.identityAnchor().pixelFingerprint());

        // 3. Explicit vehicle model/plate text mismatch STILL circuit-breaks even in a 1-car garage
        // (e.g. user only added 1 vehicle in Pocket Car Control but switched to a 2nd car in official App)
        store.recalibrateIdentityAnchor(
                "veh_galaxy",
                VehicleIdentityAnchor.capture("银河L7", "px_galaxy_200_new", false),
                t0 + 20L);
        VehicleIdentityAnchor.Evaluation explicitModelMismatch = store.evaluateActiveAntiCrossover(
                store.getVehicle("veh_galaxy"),
                BrandConfig.GALAXY,
                "银河E5",
                "px_galaxy_e5",
                Collections.<String>emptySet(),
                false);
        assertEquals(VehicleIdentityAnchor.VerdictKind.FREEZE_MISMATCHED_VEHICLE, explicitModelMismatch.verdict());
        assertFalse(explicitModelMismatch.allowCacheWrite());
        assertFalse(explicitModelMismatch.allowRemoteControl());

        // 4. Once a 2nd vehicle exists in the garage, px_-only mismatch on global follower cards DOES freeze
        store.createVehicle(BrandConfig.LYNKCO, "领克08", 202, false, t0 + 30L);
        assertEquals(2, store.listVehicles().size());
        VehicleIdentityAnchor.Evaluation multiCarPxMismatch = store.evaluateActiveAntiCrossover(
                store.getVehicle("veh_galaxy"),
                BrandConfig.GALAXY,
                "",
                "px_another_car",
                Collections.<String>emptySet(),
                false);
        assertEquals(VehicleIdentityAnchor.VerdictKind.FREEZE_MISMATCHED_VEHICLE, multiCarPxMismatch.verdict());
    }

    @Test
    public void normalizePixelFingerprintRejectsNonImageGenericKeyFallbackTokens() {
        assertEquals("", VehicleIdentityAnchor.normalizePixelFingerprint("590:1735000000:card_101"));
        assertEquals("", VehicleIdentityAnchor.normalizePixelFingerprint("card_101"));
        assertEquals("", VehicleIdentityAnchor.normalizePixelFingerprint("590:1735000000:veh_L6"));
        assertEquals("", VehicleIdentityAnchor.normalizePixelFingerprint("veh_L6"));
        assertEquals("px_abcd1234", VehicleIdentityAnchor.normalizePixelFingerprint("200000118:1735000000:px_abcd1234"));
        assertEquals("px_abcd1234", VehicleIdentityAnchor.normalizePixelFingerprint("px_abcd1234"));
    }

    @SuppressWarnings("unchecked")
    private static SharedPreferences createJava8InMemoryPrefs() {
        final Map<String, Object> data = new HashMap<String, Object>();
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
                                    : Collections.unmodifiableSet(new HashSet<String>(incoming)));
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
                            for (Map.Entry<String, Object> entry : staged.entrySet()) {
                                if (entry.getValue() == null) {
                                    data.remove(entry.getKey());
                                } else {
                                    data.put(entry.getKey(), entry.getValue());
                                }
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
                            Object val = data.get((String) args[0]);
                            return val != null ? (String) val : args[1];
                        }
                        if ("getInt".equals(name)) {
                            Object val = data.get((String) args[0]);
                            return val != null ? Integer.valueOf(((Number) val).intValue()) : args[1];
                        }
                        if ("getLong".equals(name)) {
                            Object val = data.get((String) args[0]);
                            return val != null ? Long.valueOf(((Number) val).longValue()) : args[1];
                        }
                        if ("getFloat".equals(name)) {
                            Object val = data.get((String) args[0]);
                            return val != null ? Float.valueOf(((Number) val).floatValue()) : args[1];
                        }
                        if ("getBoolean".equals(name)) {
                            Object val = data.get((String) args[0]);
                            return val != null ? (Boolean) val : args[1];
                        }
                        if ("getStringSet".equals(name)) {
                            Object val = data.get((String) args[0]);
                            return val != null ? val : args[1];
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
