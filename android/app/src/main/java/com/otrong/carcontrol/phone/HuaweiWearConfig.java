package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPublicKey;
import java.util.Base64;
import java.util.Collection;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Canonical public identifiers, package constants, and certificate / P-256 public-key peer helpers
 * for Huawei Wear Engine (Lite Wearable {@code .hap} on WATCH GT 3–7 / FIT 2–4 / Ultimate).
 *
 * <p>No private keys, passwords, or device UDIDs live here: all values are public package
 * identifiers, X.509 public-certificate SHA-256 digests, or uncompressed P-256 public-key peer IDs
 * verified by Huawei Health during P2P handshakes.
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
    static final String PREF_LITE_PEER_ID = "huaweiWear.litePeerId";
    static final String PREF_PEER_MODE = "huaweiWear.peerMode";
    static final String PREF_LAST_DEVICE_NAME = "huaweiWear.lastDeviceName";
    static final String PREF_LAST_DEVICE_UUID = "huaweiWear.lastDeviceUuid";

    static final String CAR_FILE_PREFIX = "pcc_car_";
    static final String CAR_FILE_EXT = ".png";
    static final String THEME_FILE_PREFIX = "pcc_theme_";
    static final String THEME_FILE_EXT = ".png";

    private static final Pattern HEX_64 = Pattern.compile("^[0-9A-F]{64}$");
    private static final int MAX_LITE_PEER_ID_LENGTH = 127;

    static final class CertMaterial {
        final String sha256;
        final String litePeerId;

        CertMaterial(String sha256, String litePeerId) {
            this.sha256 = sha256 == null ? "" : sha256;
            this.litePeerId = litePeerId == null ? "" : litePeerId;
        }
    }

    private HuaweiWearConfig() {}

    static String appId() {
        String built = BuildConfig.HUAWEI_APP_ID;
        return (built == null || built.trim().isEmpty()) ? DEFAULT_APP_ID : built.trim();
    }

    static String watchPackageName() {
        String built = BuildConfig.HUAWEI_WATCH_PACKAGE;
        return (built == null || built.trim().isEmpty()) ? DEFAULT_WATCH_PACKAGE : built.trim();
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

    static String normalizeLitePeerId(String raw, String watchPkg) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        String pkg = (watchPkg == null || watchPkg.trim().isEmpty()) ? DEFAULT_WATCH_PACKAGE : watchPkg.trim();
        String prefix = pkg + "_";
        String b64Part = trimmed.startsWith(prefix) ? trimmed.substring(prefix.length()).trim() : trimmed;
        if (b64Part.length() < 80 || b64Part.length() > 96) return "";
        try {
            byte[] point = Base64.getDecoder().decode(b64Part);
            if (point.length != 65 || point[0] != 0x04) return "";
            String canonical = prefix + Base64.getEncoder().encodeToString(point);
            return canonical.length() <= MAX_LITE_PEER_ID_LENGTH ? canonical : "";
        } catch (IllegalArgumentException badBase64) {
            return "";
        }
    }

    static CertMaterial parseWatchCertMaterial(String raw, String watchPkg) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return null;
        String pkg = (watchPkg == null || watchPkg.trim().isEmpty()) ? DEFAULT_WATCH_PACKAGE : watchPkg.trim();

        String sha = normalizeSha256(trimmed);
        if (!sha.isEmpty()) {
            return new CertMaterial(sha, "");
        }

        String litePeer = normalizeLitePeerId(trimmed, pkg);
        if (!litePeer.isEmpty()) {
            return new CertMaterial("", litePeer);
        }

        byte[] certBytes;
        try {
            if (trimmed.contains("-----BEGIN CERTIFICATE-----")) {
                certBytes = trimmed.getBytes(StandardCharsets.UTF_8);
            } else {
                String compact = trimmed.replaceAll("\\s+", "");
                if (compact.length() < 160) return null;
                certBytes = Base64.getDecoder().decode(compact);
            }
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            Collection<? extends Certificate> chain = cf.generateCertificates(new ByteArrayInputStream(certBytes));
            if (chain == null || chain.isEmpty()) return null;

            X509Certificate leafEc = null;
            X509Certificate fallbackEc = null;
            for (Certificate item : chain) {
                if (!(item instanceof X509Certificate)) continue;
                X509Certificate x509 = (X509Certificate) item;
                PublicKey pub = x509.getPublicKey();
                if (!(pub instanceof ECPublicKey)) continue;
                ECPublicKey ec = (ECPublicKey) pub;
                if (ec.getParams() == null
                        || ec.getParams().getCurve() == null
                        || ec.getParams().getCurve().getField() == null
                        || ec.getParams().getCurve().getField().getFieldSize() != 256) {
                    continue;
                }
                if (fallbackEc == null) fallbackEc = x509;
                if (x509.getBasicConstraints() < 0) {
                    leafEc = x509;
                    break;
                }
            }
            X509Certificate target = leafEc != null ? leafEc : (chain.size() == 1 ? fallbackEc : null);
            if (target == null) return null;

            ECPublicKey key = (ECPublicKey) target.getPublicKey();
            byte[] point = new byte[65];
            point[0] = 0x04;
            if (!copyP256Coord(key.getW().getAffineX().toByteArray(), point, 1)
                    || !copyP256Coord(key.getW().getAffineY().toByteArray(), point, 33)) {
                return null;
            }
            String derivedPeerId = pkg + "_" + Base64.getEncoder().encodeToString(point);
            if (derivedPeerId.length() > MAX_LITE_PEER_ID_LENGTH) return null;

            byte[] digest = MessageDigest.getInstance("SHA-256").digest(target.getEncoded());
            StringBuilder hex = new StringBuilder(64);
            for (int i = 0; i < digest.length; i++) {
                int v = digest[i] & 0xFF;
                if (v < 0x10) hex.append('0');
                hex.append(Integer.toHexString(v));
            }
            return new CertMaterial(hex.toString().toUpperCase(Locale.ROOT), derivedPeerId);
        } catch (Exception invalidCert) {
            return null;
        }
    }

    private static boolean copyP256Coord(byte[] raw, byte[] dest, int offset) {
        if (raw == null || raw.length == 0) return false;
        if (raw.length == 33) {
            if (raw[0] != 0) return false;
            System.arraycopy(raw, 1, dest, offset, 32);
            return true;
        }
        if (raw.length > 32) return false;
        System.arraycopy(raw, 0, dest, offset + (32 - raw.length), raw.length);
        return true;
    }

    static boolean isValidWatchCertInput(String raw) {
        return parseWatchCertMaterial(raw, watchPackageName()) != null;
    }

    static String resolveWatchCertFingerprint(SharedPreferences prefs) {
        if (prefs != null) {
            String override = normalizeSha256(prefs.getString(PREF_WATCH_CERT_SHA256, ""));
            if (!override.isEmpty()) return override;
        }
        return normalizeSha256(BuildConfig.HUAWEI_WATCH_CERT_SHA256);
    }

    static String resolveLitePeerId(SharedPreferences prefs) {
        String pkg = watchPackageName();
        if (prefs != null) {
            String customLite = normalizeLitePeerId(prefs.getString(PREF_LITE_PEER_ID, ""), pkg);
            if (!customLite.isEmpty()) return customLite;
            String customSha = normalizeSha256(prefs.getString(PREF_WATCH_CERT_SHA256, ""));
            if (!customSha.isEmpty() && !customSha.equals(normalizeSha256(BuildConfig.HUAWEI_WATCH_CERT_SHA256))) {
                return "";
            }
        }
        return normalizeLitePeerId(BuildConfig.HUAWEI_LITE_PEER_ID, pkg);
    }

    static boolean hasLiteIdentity(SharedPreferences prefs) {
        return !resolveLitePeerId(prefs).isEmpty();
    }

    static String peerIdentity(SharedPreferences prefs) {
        String lite = resolveLitePeerId(prefs);
        if (!lite.isEmpty() && (prefs == null || !"sha".equals(prefs.getString(PREF_PEER_MODE, "")))) {
            return lite;
        }
        String sha = resolveWatchCertFingerprint(prefs);
        if (!sha.isEmpty()) return sha;
        return lite;
    }

    static boolean isUsingLitePeerIdentity(SharedPreferences prefs) {
        String id = peerIdentity(prefs);
        return !id.isEmpty() && id.startsWith(watchPackageName() + "_");
    }

    static boolean saveWatchCertFingerprintOverride(SharedPreferences prefs, String raw) {
        if (prefs == null) return false;
        if (raw == null || raw.trim().isEmpty()) {
            prefs.edit()
                    .remove(PREF_WATCH_CERT_SHA256)
                    .remove(PREF_LITE_PEER_ID)
                    .apply();
            return true;
        }
        CertMaterial parsed = parseWatchCertMaterial(raw, watchPackageName());
        if (parsed == null) return false;
        SharedPreferences.Editor editor = prefs.edit();
        if (!parsed.sha256.isEmpty()) {
            editor.putString(PREF_WATCH_CERT_SHA256, parsed.sha256);
        } else {
            editor.remove(PREF_WATCH_CERT_SHA256);
        }
        if (!parsed.litePeerId.isEmpty()) {
            editor.putString(PREF_LITE_PEER_ID, parsed.litePeerId);
            if ("sha".equals(prefs.getString(PREF_PEER_MODE, ""))) {
                editor.putString(PREF_PEER_MODE, "lite");
            }
        } else {
            editor.remove(PREF_LITE_PEER_ID);
        }
        editor.apply();
        return true;
    }

    static String shortenFingerprint(String sha256) {
        String norm = normalizeSha256(sha256);
        if (norm.isEmpty()) return "未配置";
        return norm.substring(0, 8) + "…" + norm.substring(56);
    }

    static String describeConfiguredWatchIdentity(SharedPreferences prefs) {
        String sha = resolveWatchCertFingerprint(prefs);
        boolean usingLite = isUsingLitePeerIdentity(prefs);
        if (usingLite) {
            return sha.isEmpty() ? "公钥已配置" : ("公钥 · " + shortenFingerprint(sha));
        }
        return shortenFingerprint(sha);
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
