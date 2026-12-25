package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

/** Retains the v0.3.8 storage and scopes the new voice opt-in to a brand. */
final class ModuleSettings {
    private static final String BRAND = "brand";
    private static final String MI_HOME_ENABLED = "miHomeVoiceEnabled";
    static final String MI_HOME_AUTO_DISMISS = "miHomeAutoDismissNotification";
    private static final String WEAR_ENABLED = "wearServiceEnabled";
    private static final String LEGACY_WEAR_MODE = "wearCommunicationMode";

    private final SharedPreferences prefs;

    ModuleSettings(SharedPreferences prefs) {
        this.prefs = prefs;
        if (!prefs.contains(BRAND) && prefs.contains(BrandConfig.GALAXY.cardsKey)) {
            prefs.edit().putString(BRAND, BrandConfig.Brand.GALAXY.name()).apply();
        }
        if (prefs.contains(LEGACY_WEAR_MODE)) prefs.edit().remove(LEGACY_WEAR_MODE).apply();
    }

    private java.util.List<BrandConfig> external = java.util.List.of();

    void setExternalBrands(java.util.List<BrandConfig> brands) { external = java.util.List.copyOf(brands); }

    BrandConfig brand() {
        String id = prefs.getString(BRAND, "");
        return external.stream().filter(config -> config.id.equals(id)).findFirst().orElseGet(() -> BrandConfig.fromId(id));
    }

    boolean hasBrand() { return prefs.contains(BRAND) && prefs.getString(BRAND, "").equals(brand().id); }

    void selectBrand(BrandConfig brand, boolean switching) {
        var change = prefs.edit().putString(BRAND, brand.id);
        if (switching) change.putBoolean(MI_HOME_ENABLED, false);
        change.apply();
    }

    private static String voiceKey(ModuleRegistry.Voice source, BrandConfig brand) {
        // The legacy switch is always for the selected brand and resets on a switch.
        return source == ModuleRegistry.Voice.MI_HOME ? MI_HOME_ENABLED : "voice.oppo." + brand.id;
    }

    boolean voiceEnabled(ModuleRegistry.Voice source, BrandConfig brand) {
        return !brand.readOnly() && hasBrand() && brand == brand() && prefs.getBoolean(voiceKey(source, brand), false);
    }

    void setVoiceEnabled(ModuleRegistry.Voice source, BrandConfig brand, boolean enabled) {
        if (!brand.readOnly() && hasBrand() && brand == brand()) prefs.edit().putBoolean(voiceKey(source, brand), enabled).apply();
    }

    boolean miHomeAutoDismissNotification() {
        return prefs.getBoolean(MI_HOME_AUTO_DISMISS, true);
    }

    void setMiHomeAutoDismissNotification(boolean enabled) {
        if (miHomeAutoDismissNotification() != enabled || !prefs.contains(MI_HOME_AUTO_DISMISS)) {
            prefs.edit().putBoolean(MI_HOME_AUTO_DISMISS, enabled).apply();
        }
    }

    boolean wearEnabled() { return prefs.getBoolean(WEAR_ENABLED, false); }

    void setWearEnabled(boolean enabled) {
        if (wearEnabled() != enabled) prefs.edit().putBoolean(WEAR_ENABLED, enabled).apply();
    }
}
