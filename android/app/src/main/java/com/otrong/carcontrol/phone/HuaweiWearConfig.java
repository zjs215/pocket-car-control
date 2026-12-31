package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Canonical public identifiers, package constants, and certificate SHA-256 fingerprint helpers
 * for Huawei Wear Engine (Lite Wearable {@code .hap} on WATCH GT 3–7 / FIT 2–4 / Ultimate).
 *
 * <p>No private keys or secrets live here: all values are public package identifiers or X.509
 * public-certificate SHA-256 digests verified by Huawei Health during P2P handshakes.
 */
final class HuaweiWearConfig {
    static final String DEFAULT_APP_ID = "120082997";
    static final String DEFAULT_WATCH_PACKAGE = "com.otrong.carcontrol.huawei";

    static final String HUAWEI_HEALTH_PACKAGE = "com.huawei.health";
    static final String HMS_CORE_PACKAGE = "com.huawei.hwid";

    /** Active APK v3.1 rotated release certificate SHA-256 (API 33+ / Android 13+). */
    static final String PHONE_CERT_SHA256_V3 =
            "CC0C3A4BB1EF0745253D9CAFC6A0A141D692D8FB8DF8141BE89ADEE3CE05E8C8";

    /** Legacy APK v1/v2/v3 release certificate SHA-256 (API 24–32). */
    static final String PHONE_CERT_SHA256_LEGACY =
            "51219F2D15849D119BC53B1046CF7E5861FA806919504850D678EB5438DBD3D7";

    static final String PREF_WATCH_CERT_SHA256 = "huaweiWear.watchCertSha256";
    static final String PREF_LAST_DEVICE_NAME = "huaweiWear.lastDeviceName";
    static final String PREF_LAST_DEVICE_UUID = "huaweiWear.lastDeviceUuid";

    static final String CAR_FILE_PREFIX = "pcc_car_";
    static final String CAR_FILE_EXT = ".png";
    static final String THEME_FILE_PREFIX = "pcc_theme_";
    static final String THEME_FILE_EXT = ".png";

    private static final Pattern HEX_64 = Pattern.compile("^[0-9A-F]{64}$");

    private HuaweiWearConfig() {}

    static String appId() {
        String built = BuildConfig.HUAWEI_APP_ID;
        return (built == null || built.isBlank()) ? DEFAULT_APP_ID : built.trim();
    }

    static String watchPackageName() {
        String built = BuildConfig.HUAWEI_WATCH_PACKAGE;
        return (built == null || built.isBlank()) ? DEFAULT_WATCH_PACKAGE : built.trim();
    }

    static String normalizeSha256(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replace(":", "")
                .replace("-", "")
                .replace(" ", "")
                .trim()
                .toUpperCase(Locale.ROOT);
        return HEX_64.matcher(cleaned).matches() ? cleaned : "";
    }

    static boolean isValidSha256(String raw) {
        return !normalizeSha256(raw).isEmpty();
    }

    static String resolveWatchCertFingerprint(SharedPreferences prefs) {
        if (prefs != null) {
            String override = normalizeSha256(prefs.getString(PREF_WATCH_CERT_SHA256, ""));
            if (!override.isEmpty()) return override;
        }
        return normalizeSha256(BuildConfig.HUAWEI_WATCH_CERT_SHA256);
    }

    static final String PREF_PEER_MODE = "huaweiWear.peerMode";

    static boolean hasLiteIdentity(SharedPreferences prefs) {
        return !BuildConfig.HUAWEI_LITE_PEER_ID.isEmpty()
                && resolveWatchCertFingerprint(prefs).equals(BuildConfig.HUAWEI_WATCH_CERT_SHA256);
    }

    static String peerIdentity(SharedPreferences prefs) {
        if (hasLiteIdentity(prefs) && (prefs == null || !"sha".equals(prefs.getString(PREF_PEER_MODE, "")))) {
            return BuildConfig.HUAWEI_LITE_PEER_ID;
        }
        return resolveWatchCertFingerprint(prefs);
    }

    static boolean saveWatchCertFingerprintOverride(SharedPreferences prefs, String raw) {
        if (prefs == null) return false;
        if (raw == null || raw.isBlank()) {
            prefs.edit().remove(PREF_WATCH_CERT_SHA256).apply();
            return true;
        }
        String normalized = normalizeSha256(raw);
        if (normalized.isEmpty()) return false;
        prefs.edit().putString(PREF_WATCH_CERT_SHA256, normalized).apply();
        return true;
    }

    static String shortenFingerprint(String sha256) {
        String norm = normalizeSha256(sha256);
        if (norm.isEmpty()) return "未配置";
        return norm.substring(0, 8) + "…" + norm.substring(56);
    }

    static String carImageFileName(String hash) {
        if (hash == null || !hash.matches("[A-Za-z0-9_-]{6,32}")) return "";
        return CAR_FILE_PREFIX + hash + CAR_FILE_EXT;
    }

    static String onlineThemeFileName(String themeId, int version, boolean day) {
        if (themeId == null || !themeId.matches("[a-z0-9][a-z0-9-]{0,31}") || version < 1) return "";
        return THEME_FILE_PREFIX + themeId + "_v" + version + (day ? "_day" : "_night") + THEME_FILE_EXT;
    }
}
