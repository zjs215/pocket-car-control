package com.otrong.carcontrol.installer;

import android.content.SharedPreferences;

import java.util.Map;

/**
 * Persists the most recently flashed or ADB-verified wearable package metadata so
 * {@code 口袋车控} can read it silently via {@link WearInstallStatusProvider} even when the user
 * has not yet opened {@code 腕上车控} on their wrist or skipped the verification deep-link button.
 */
final class WearInstallStatusStore {
    static final String PREFS_NAME = "wear_install_status";
    static final String AUTHORITY_SUFFIX = ".wearstatus";
    static final String METHOD_GET_LAST_WEAR_INSTALL = "getLastWearInstall";

    static final String KEY_VERSION = "version";
    static final String KEY_TARGET = "target";
    static final String KEY_LITE = "lite";
    static final String KEY_DEVICE_LABEL = "deviceLabel";
    static final String KEY_INSTALLED_AT_MS = "installedAtMs";

    interface Store {
        String get(String key);
        void put(String key, String value);
    }

    record Record(
            String version,
            String targetHint,
            boolean lite,
            String deviceLabel,
            long installedAtMs) {}

    private WearInstallStatusStore() {}

    static Store prefsStore(SharedPreferences prefs) {
        return new Store() {
            @Override public String get(String key) {
                return prefs == null ? "" : prefs.getString(key, "");
            }

            @Override public void put(String key, String value) {
                if (prefs == null) return;
                if (value == null || value.isEmpty()) {
                    prefs.edit().remove(key).apply();
                } else {
                    prefs.edit().putString(key, value).apply();
                }
            }
        };
    }

    static Store mapStore(Map<String, String> backing) {
        return new Store() {
            @Override public String get(String key) {
                String value = backing.get(key);
                return value == null ? "" : value;
            }

            @Override public void put(String key, String value) {
                if (value == null || value.isEmpty()) backing.remove(key);
                else backing.put(key, value);
            }
        };
    }

    static boolean recordInstall(Store store,
                                 InstallTarget target,
                                 String rawVersion,
                                 String deviceLabel,
                                 long nowMs) {
        if (store == null || target == null || target == InstallTarget.PHONE) return false;
        String cleanVersion = rawVersion == null ? "" : rawVersion.trim();
        if (!GitHubRelease.isVersion(cleanVersion)) return false;

        String targetHint = CompanionBridge.wearTargetHint(target);
        boolean lite = target == InstallTarget.BAND_LITE;
        String cleanDevice = deviceLabel == null ? "" : deviceLabel.trim();
        long timestamp = nowMs > 0 ? nowMs : System.currentTimeMillis();

        store.put(KEY_VERSION, cleanVersion);
        store.put(KEY_TARGET, targetHint);
        store.put(KEY_LITE, lite ? "1" : "");
        store.put(KEY_DEVICE_LABEL, cleanDevice);
        store.put(KEY_INSTALLED_AT_MS, Long.toString(timestamp));
        return true;
    }

    static Record read(Store store) {
        if (store == null) return null;
        String version = store.get(KEY_VERSION).trim();
        if (!GitHubRelease.isVersion(version)) return null;

        String rawTarget = store.get(KEY_TARGET).trim();
        String targetHint = CompanionBridge.HINT_ANDROID_WATCH.equals(rawTarget)
                ? CompanionBridge.HINT_ANDROID_WATCH
                : CompanionBridge.HINT_VELA;
        boolean lite = "1".equals(store.get(KEY_LITE));
        String deviceLabel = store.get(KEY_DEVICE_LABEL).trim();
        long installedAtMs = parsePositiveLong(store.get(KEY_INSTALLED_AT_MS));
        return new Record(version, targetHint, lite, deviceLabel, installedAtMs);
    }

    static boolean isAuthorizedCaller(String selfPackage,
                                      String companionPackage,
                                      String callingPackage,
                                      String[] uidPackages) {
        if (callingPackage == null || callingPackage.isBlank()) return false;
        String cleanCaller = callingPackage.trim();
        boolean allowedName = cleanCaller.equals(selfPackage) || cleanCaller.equals(companionPackage);
        if (!allowedName) return false;
        if (uidPackages == null || uidPackages.length == 0) return false;
        for (String pkg : uidPackages) {
            if (cleanCaller.equals(pkg)) return true;
        }
        return false;
    }

    private static long parsePositiveLong(String raw) {
        if (raw == null || raw.isBlank()) return 0L;
        try {
            long parsed = Long.parseLong(raw.trim());
            return Math.max(0L, parsed);
        } catch (NumberFormatException malformed) {
            return 0L;
        }
    }
}
