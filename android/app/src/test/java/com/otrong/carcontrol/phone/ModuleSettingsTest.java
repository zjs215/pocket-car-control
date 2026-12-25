package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public final class ModuleSettingsTest {
    private final Map<String, Object> saved = new HashMap<>();

    @Test public void migratesGalaxySelectionAndKeepsExistingVoiceAndWearOptions() {
        saved.put("widgetCards", "existing card IDs");
        saved.put("miHomeVoiceEnabled", true);
        saved.put("wearServiceEnabled", true);
        saved.put("confirm.GALAXY.lock.wearable", false);
        ModuleSettings settings = new ModuleSettings(preferences());
        assertEquals("GALAXY", saved.get("brand"));
        assertSame(BrandConfig.GALAXY, settings.brand());
        assertEquals("existing card IDs", saved.get("widgetCards"));
        assertEquals(false, saved.get("confirm.GALAXY.lock.wearable"));
        assertTrue(settings.voiceEnabled(ModuleRegistry.Voice.MI_HOME, settings.brand()));
        assertFalse(settings.voiceEnabled(ModuleRegistry.Voice.OPPO, settings.brand()));
        assertTrue(settings.wearEnabled());

        settings.setWearEnabled(false);
        assertFalse(new ModuleSettings(preferences()).wearEnabled());
    }

    @Test public void removesManualWearModeAndKeepsCommunicationEnabled() {
        for (String legacyMode : new String[]{"VELA", "WATCH", "BOTH"}) {
            saved.put("wearCommunicationMode", legacyMode);
            saved.put("wearServiceEnabled", true);

            ModuleSettings settings = new ModuleSettings(preferences());

            assertFalse(saved.containsKey("wearCommunicationMode"));
            assertTrue(settings.wearEnabled());
        }
    }

    @Test public void selectingAnotherBrandClearsMiHomeAndUsesThatBrandsOppoConsent() {
        ModuleSettings settings = new ModuleSettings(preferences());
        assertFalse(settings.hasBrand());
        settings.setVoiceEnabled(ModuleRegistry.Voice.OPPO, BrandConfig.GALAXY, true);
        settings.selectBrand(BrandConfig.GALAXY, false);
        assertFalse(settings.voiceEnabled(ModuleRegistry.Voice.OPPO, BrandConfig.GALAXY));
        settings.setVoiceEnabled(ModuleRegistry.Voice.OPPO, BrandConfig.GALAXY, true);
        settings.setVoiceEnabled(ModuleRegistry.Voice.MI_HOME, BrandConfig.GALAXY, true);
        assertFalse(settings.voiceEnabled(ModuleRegistry.Voice.MI_HOME, BrandConfig.GEELY));
        settings.selectBrand(BrandConfig.GEELY, true);
        assertFalse(settings.voiceEnabled(ModuleRegistry.Voice.MI_HOME, settings.brand()));
        assertFalse(settings.voiceEnabled(ModuleRegistry.Voice.OPPO, settings.brand()));
        settings.selectBrand(BrandConfig.GALAXY, true);
        assertTrue(settings.voiceEnabled(ModuleRegistry.Voice.OPPO, settings.brand()));
    }

    @Test public void miHomeAutoDismissDefaultsToTruePersistsAndSurvivesBrandSwitchAndBackup() {
        ModuleSettings settings = new ModuleSettings(preferences());
        assertTrue(settings.miHomeAutoDismissNotification());
        assertTrue(AppConfigBackup.shouldIncludeGaragePrefKey(ModuleSettings.MI_HOME_AUTO_DISMISS));

        settings.setMiHomeAutoDismissNotification(false);
        assertFalse(settings.miHomeAutoDismissNotification());
        assertFalse(new ModuleSettings(preferences()).miHomeAutoDismissNotification());

        settings.selectBrand(BrandConfig.GALAXY, false);
        settings.selectBrand(BrandConfig.GEELY, true);
        assertFalse(new ModuleSettings(preferences()).miHomeAutoDismissNotification());

        settings.setMiHomeAutoDismissNotification(true);
        assertTrue(new ModuleSettings(preferences()).miHomeAutoDismissNotification());
    }

    @Test public void onlyTheGalaxyBrandOffersTheCarKeyModule() {
        assertSame(ModuleRegistry.CarKey.GALAXY, ModuleRegistry.CarKey.forBrand(BrandConfig.GALAXY));
        assertNull(ModuleRegistry.CarKey.forBrand(BrandConfig.GEELY));
        assertNull(ModuleRegistry.CarKey.forBrand(BrandConfig.LYNKCO));
        assertNull(ModuleRegistry.CarKey.forBrand(BrandConfig.ZEEKR));
    }

    @Test public void revokingAnUnopenedCarKeyClearsLegacyConsentAndPreservesUnlockProfiles() {
        saved.put("galaxyProximity.card", 12);
        saved.put("galaxyProximity.signature", "existing signature");
        saved.put("galaxyProximity.device", "existing device");
        saved.put("galaxyProximity.unlock", true);
        saved.put("galaxyProximity.lock", true);
        saved.put("galaxyProximity.sharedWakeOfficial", true);
        saved.put("galaxyProximity.wakeOfficial", true);
        saved.put("galaxyUnlock.defaultOfficialWake", true);
        saved.put("galaxyUnlock.defaultDbm", -72);
        saved.put("galaxyUnlock.placeProfiles", "existing choices");

        ModuleRegistry.CarKey entry = ModuleRegistry.CarKey.forBrand(BrandConfig.GALAXY);
        assertEquals(12, saved.get("galaxyProximity.card"));
        entry.revokeSavedBinding(preferences());

        assertFalse(saved.keySet().stream().anyMatch(key -> key.startsWith("galaxyProximity.")));
        assertFalse(saved.containsKey("galaxyUnlock.defaultOfficialWake"));
        assertEquals(-72, saved.get("galaxyUnlock.defaultDbm"));
        assertEquals("existing choices", saved.get("galaxyUnlock.placeProfiles"));
    }

    private SharedPreferences preferences() {
        return (SharedPreferences) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "contains" -> saved.containsKey(args[0]);
                    case "getString", "getBoolean", "getInt" -> saved.getOrDefault(args[0], args[1]);
                    case "edit" -> editor();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private SharedPreferences.Editor editor() {
        Map<String, Object> changes = new HashMap<>();
        return (SharedPreferences.Editor) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "putString", "putBoolean" -> {
                        changes.put((String) args[0], args[1]);
                        yield proxy;
                    }
                    case "remove" -> {
                        changes.put((String) args[0], null);
                        yield proxy;
                    }
                    case "apply" -> {
                        changes.forEach((key, value) -> {
                            if (value == null) saved.remove(key);
                            else saved.put(key, value);
                        });
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
