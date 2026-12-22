package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GalaxyLynkUnifiedKeyPickerTest {

    @Test
    public void galaxyAndLynkPickerMappingPreservesMacAndMapsNameModesCleanly() {
        GenericKeyProfile exact = new GenericKeyProfile(
                "aa:bb:cc:dd:ee:11",
                "GeelyVehicleABC",
                GenericKeyProfile.MatchMode.EXACT_NAME,
                "0000180f-0000-1000-8000-00805f9b34fb",
                0x004C,
                "AA:BB:CC:DD:EE:11",
                "11:22:33:44:55:66",
                "Galaxy Car Audio");
        GalaxyProximity.PickerMapping galaxyExact = GalaxyProximity.mapFromPickerProfile(exact);
        assertTrue(galaxyExact.valid());
        assertEquals("AA:BB:CC:DD:EE:11", galaxyExact.address());
        assertEquals("GeelyVehicleABC", galaxyExact.deviceName());
        assertTrue(galaxyExact.hasCarAudio());
        assertEquals("11:22:33:44:55:66", galaxyExact.carAudioAddress());
        assertEquals("Galaxy Car Audio", galaxyExact.carAudioName());

        GenericKeyProfile prefixNoMac = new GenericKeyProfile(
                "",
                "Lynk&CoVehicle",
                GenericKeyProfile.MatchMode.NAME_PREFIX,
                "",
                GenericKeyProfile.NO_MANUFACTURER_ID,
                "",
                "",
                "");
        LynkKeyAutomation.PickerMapping lynkInvalid = LynkKeyAutomation.mapFromPickerProfile(prefixNoMac);
        assertFalse(lynkInvalid.valid());
        assertEquals("", lynkInvalid.address());
        assertEquals("Lynk&CoVehicle", lynkInvalid.deviceName());

        GenericKeyProfile addressOnly = new GenericKeyProfile(
                "22:33:44:55:66:77",
                "ShouldBeCleared",
                GenericKeyProfile.MatchMode.ADDRESS_ONLY,
                "",
                GenericKeyProfile.NO_MANUFACTURER_ID,
                "",
                "99:88:77:66:55:44",
                "Lynk Audio");
        LynkKeyAutomation.PickerMapping lynkAddrOnly = LynkKeyAutomation.mapFromPickerProfile(addressOnly);
        assertTrue(lynkAddrOnly.valid());
        assertEquals("22:33:44:55:66:77", lynkAddrOnly.address());
        assertEquals("", lynkAddrOnly.deviceName());
        assertEquals("99:88:77:66:55:44", lynkAddrOnly.carAudioAddress());
        assertEquals("Lynk Audio", lynkAddrOnly.carAudioName());
    }

    @Test
    public void legacyGalaxyAndLynkPreferencesLoadWithoutCarAudioOrRebinding() {
        SharedPreferences galaxyLegacy = fakePrefs();
        galaxyLegacy.edit()
                .putString("galaxyProximity.device", "AA:11:22:33:44:55")
                .putString("galaxyProximity.deviceName", "GeelyVehicle123")
                .putString("galaxyProximity.confirmedAddresses", "AA:11:22:33:44:55")
                .apply();
        GenericKeyProfile galaxyProfile = GalaxyProximity.toPickerProfile(galaxyLegacy);
        assertTrue(galaxyProfile.isValid());
        assertEquals("AA:11:22:33:44:55", galaxyProfile.address());
        assertEquals("GeelyVehicle123", galaxyProfile.keyName());
        assertEquals(GenericKeyProfile.MatchMode.EXACT_NAME, galaxyProfile.matchMode());
        assertFalse(galaxyProfile.hasCarAudio());

        SharedPreferences galaxyAddrOnlyLegacy = fakePrefs();
        galaxyAddrOnlyLegacy.edit()
                .putString("galaxyProximity.device", "AA:11:22:33:44:66")
                .putString("galaxyProximity.deviceName", "")
                .apply();
        assertEquals(GenericKeyProfile.MatchMode.ADDRESS_ONLY,
                GalaxyProximity.toPickerProfile(galaxyAddrOnlyLegacy).matchMode());

        SharedPreferences lynkLegacy = fakePrefs();
        lynkLegacy.edit()
                .putString("lynkKeyAddress", "BB:11:22:33:44:55")
                .putString("lynkReviewedPeerName", "Lynk&CoVehicle007")
                .putString("lynkOwnerReviewedAddressesV2", "BB:11:22:33:44:55")
                .apply();
        GenericKeyProfile lynkProfile = LynkKeyAutomation.toPickerProfile(lynkLegacy);
        assertTrue(lynkProfile.isValid());
        assertEquals("BB:11:22:33:44:55", lynkProfile.address());
        assertEquals("Lynk&CoVehicle007", lynkProfile.keyName());
        assertEquals(GenericKeyProfile.MatchMode.EXACT_NAME, lynkProfile.matchMode());
        assertFalse(lynkProfile.hasCarAudio());
    }

    @Test
    public void brandProfileStoreIsolatesGalaxyAndLynkCarAudioSettingsAcrossSwitches() {
        SharedPreferences prefs = fakePrefs();
        SharedPreferences lynkPlan = fakePrefs();

        prefs.edit()
                .putString("brand", BrandConfig.GALAXY.id)
                .putString("galaxyProximity.device", "AA:AA:AA:AA:AA:01")
                .putString(GalaxyProximity.CAR_AUDIO_ADDRESS, "11:11:11:11:11:01")
                .putString(GalaxyProximity.CAR_AUDIO_NAME, "银河车机")
                .putBoolean("galaxyProximity.monitoring", true)
                .apply();

        BrandProfileStore.saveSnapshot(prefs, lynkPlan, BrandConfig.GALAXY);
        assertFalse(prefs.getBoolean("galaxyProximity.monitoring", true));

        prefs.edit()
                .putString("brand", BrandConfig.LYNKCO.id)
                .putString("lynkKeyAddress", "BB:BB:BB:BB:BB:02")
                .putString(LynkKeyAutomation.CAR_AUDIO_ADDRESS, "22:22:22:22:22:02")
                .putString(LynkKeyAutomation.CAR_AUDIO_NAME, "领克车机")
                .putBoolean("lynkKeyMonitoringEnabled", true)
                .apply();

        BrandProfileStore.saveSnapshot(prefs, lynkPlan, BrandConfig.LYNKCO);
        assertFalse(prefs.contains("lynkKeyMonitoringEnabled"));

        prefs.edit()
                .remove(GalaxyProximity.CAR_AUDIO_ADDRESS)
                .remove(GalaxyProximity.CAR_AUDIO_NAME)
                .remove(LynkKeyAutomation.CAR_AUDIO_ADDRESS)
                .remove(LynkKeyAutomation.CAR_AUDIO_NAME)
                .apply();

        BrandProfileStore.restoreSnapshot(prefs, lynkPlan, BrandConfig.GALAXY);
        assertEquals("11:11:11:11:11:01", prefs.getString(GalaxyProximity.CAR_AUDIO_ADDRESS, ""));
        assertEquals("银河车机", prefs.getString(GalaxyProximity.CAR_AUDIO_NAME, ""));
        assertEquals("", prefs.getString(LynkKeyAutomation.CAR_AUDIO_ADDRESS, ""));

        BrandProfileStore.restoreSnapshot(prefs, lynkPlan, BrandConfig.LYNKCO);
        assertEquals("22:22:22:22:22:02", prefs.getString(LynkKeyAutomation.CAR_AUDIO_ADDRESS, ""));
        assertEquals("领克车机", prefs.getString(LynkKeyAutomation.CAR_AUDIO_NAME, ""));
    }

    @Test
    public void optionalCarAudioSuppressionBlocksFalseAutoLockWhileConnected() {
        assertTrue(GalaxyProximity.shouldSuppressAutoLock(true));
        assertFalse(GalaxyProximity.shouldSuppressAutoLock(false));

        assertTrue(LynkKeyAutomation.shouldSuppressAutoLock(true));
        assertFalse(LynkKeyAutomation.shouldSuppressAutoLock(false));
    }

    @Test
    public void lynkZ20GeelyVehicleNameAndAllPickerModesStayBoundInsteadOfFallingBackToPendingBind() {
        // 1. Real-car Lynk Z20 reproduction: even on pre-existing v0.7.3 saved prefs (no lynkKeyMatchMode),
        // GeelyVehicle951 + 6B:F3:91:07:04:19 + car audio "领克Z20" must immediately be recognized as bound!
        SharedPreferences z20SavedOn073 = fakePrefs();
        z20SavedOn073.edit()
                .putString("lynkKeyAddress", "6B:F3:91:07:04:19")
                .putString("lynkReviewedPeerName", "GeelyVehicle951")
                .putString("lynkOwnerReviewedAddressesV2", "6B:F3:91:07:04:19")
                .putString(LynkKeyAutomation.CAR_AUDIO_ADDRESS, "AA:BB:CC:DD:E0:C1")
                .putString(LynkKeyAutomation.CAR_AUDIO_NAME, "领克Z20")
                .apply();
        assertTrue(LynkKeyAutomation.isAddressReviewed(z20SavedOn073));
        GenericKeyProfile z20Profile = LynkKeyAutomation.toPickerProfile(z20SavedOn073);
        assertEquals("6B:F3:91:07:04:19", z20Profile.address());
        assertEquals("GeelyVehicle951", z20Profile.keyName());
        assertEquals(GenericKeyProfile.MatchMode.EXACT_NAME, z20Profile.matchMode());
        assertEquals("领克Z20", z20Profile.carAudioName());

        // 2. Explicit NAME_PREFIX mode saved from GenericKeyBindDialog stays bound and preserves mode across brand switch
        SharedPreferences prefixPrefs = fakePrefs();
        SharedPreferences lynkPlan = fakePrefs();
        prefixPrefs.edit()
                .putString("brand", BrandConfig.LYNKCO.id)
                .putString("lynkKeyAddress", "6B:F3:91:07:04:19")
                .putString("lynkReviewedPeerName", "GeelyVehicle")
                .putString(LynkKeyAutomation.MATCH_MODE, GenericKeyProfile.MatchMode.NAME_PREFIX.id)
                .putString("lynkOwnerReviewedAddressesV2", "6B:F3:91:07:04:19")
                .apply();
        assertTrue(LynkKeyAutomation.isAddressReviewed(prefixPrefs));
        assertEquals(GenericKeyProfile.MatchMode.NAME_PREFIX,
                LynkKeyAutomation.toPickerProfile(prefixPrefs).matchMode());

        BrandProfileStore.saveSnapshot(prefixPrefs, lynkPlan, BrandConfig.LYNKCO);
        prefixPrefs.edit().remove(LynkKeyAutomation.MATCH_MODE).apply();
        BrandProfileStore.restoreSnapshot(prefixPrefs, lynkPlan, BrandConfig.LYNKCO);
        assertEquals(GenericKeyProfile.MatchMode.NAME_PREFIX.id,
                prefixPrefs.getString(LynkKeyAutomation.MATCH_MODE, ""));
        assertTrue(LynkKeyAutomation.isAddressReviewed(prefixPrefs));

        // 3. Explicit ADDRESS_ONLY ("仅 MAC") mode for unnamed BLE key ("未命名蓝牙设备") stays bound
        SharedPreferences macOnlyPrefs = fakePrefs();
        macOnlyPrefs.edit()
                .putString("lynkKeyAddress", "51:2E:39:34:EB:5D")
                .putString("lynkReviewedPeerName", "")
                .putString(LynkKeyAutomation.MATCH_MODE, GenericKeyProfile.MatchMode.ADDRESS_ONLY.id)
                .putString("lynkOwnerReviewedAddressesV2", "51:2E:39:34:EB:5D")
                .apply();
        assertTrue(LynkKeyAutomation.isAddressReviewed(macOnlyPrefs));
        assertEquals(GenericKeyProfile.MatchMode.ADDRESS_ONLY,
                LynkKeyAutomation.toPickerProfile(macOnlyPrefs).matchMode());
        GalaxyKeyPeer unnamedConnected = new GalaxyKeyPeer("51:2E:39:34:EB:5D", "", true);
        CarKeyConnections unnamedSnapshot = new CarKeyConnections(
                CarKeyConnections.State.READY, java.util.List.of(unnamedConnected));
        assertTrue(LynkKeyLink.canControl(
                unnamedSnapshot,
                "51:2E:39:34:EB:5D",
                "",
                GenericKeyProfile.MatchMode.ADDRESS_ONLY,
                LynkKeyAutomation.readReviewedAddresses(macOnlyPrefs)));
    }

    @SuppressWarnings("unchecked")
    private static SharedPreferences fakePrefs() {
        Map<String, Object> data = new HashMap<>();
        return (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    return switch (name) {
                        case "getAll" -> new HashMap<>(data);
                        case "contains" -> data.containsKey(args[0]);
                        case "getString" -> data.getOrDefault(args[0], args[1]);
                        case "getBoolean" -> data.getOrDefault(args[0], args[1]);
                        case "getInt" -> data.getOrDefault(args[0], args[1]);
                        case "getLong" -> data.getOrDefault(args[0], args[1]);
                        case "getFloat" -> data.getOrDefault(args[0], args[1]);
                        case "getStringSet" -> data.getOrDefault(args[0], args[1]);
                        case "edit" -> fakeEditor(data);
                        default -> null;
                    };
                });
    }

    @SuppressWarnings("unchecked")
    private static SharedPreferences.Editor fakeEditor(Map<String, Object> data) {
        Map<String, Object> staged = new HashMap<>();
        Map<String, Boolean> removed = new HashMap<>();
        final boolean[] clear = {false};
        final SharedPreferences.Editor[] holder = new SharedPreferences.Editor[1];
        holder[0] = (SharedPreferences.Editor) Proxy.newProxyInstance(
                SharedPreferences.Editor.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    switch (name) {
                        case "putString", "putBoolean", "putInt", "putLong", "putFloat" -> {
                            staged.put((String) args[0], args[1]);
                            removed.remove(args[0]);
                            return holder[0];
                        }
                        case "putStringSet" -> {
                            staged.put((String) args[0], Set.copyOf((Set<String>) args[1]));
                            removed.remove(args[0]);
                            return holder[0];
                        }
                        case "remove" -> {
                            removed.put((String) args[0], true);
                            staged.remove(args[0]);
                            return holder[0];
                        }
                        case "clear" -> {
                            clear[0] = true;
                            staged.clear();
                            return holder[0];
                        }
                        case "apply", "commit" -> {
                            if (clear[0]) data.clear();
                            for (String key : removed.keySet()) data.remove(key);
                            data.putAll(staged);
                            return "commit".equals(name) ? Boolean.TRUE : null;
                        }
                        default -> {
                            return holder[0];
                        }
                    }
                });
        return holder[0];
    }
}
