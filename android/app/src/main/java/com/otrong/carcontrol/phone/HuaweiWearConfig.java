package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import com.otrong.carcontrol.wear.WearDeviceClassifier;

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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Canonical public identifiers, package constants, and peer identity helpers for Huawei Wear Engine:
 * <ul>
 *   <li>Lite Wearable {@code .hap} (WATCH GT 3–7 / FIT 2–4 / Ultimate): P-256 uncompressed public-key
 *       peer ID ({@code <pkg>_<base64>}) or leaf X.509 SHA-256 digest.</li>
 *   <li>HarmonyOS NEXT Stage {@code .hap} (WATCH 5 / 6+ / Ultimate 2): numeric AGC {@code appIdentifier}
 *       (from {@code bm dump} or {@code .p7b} {@code bundle-info.app-identifier}) or leaf SHA-256 digest.</li>
 * </ul>
 *
 * <p>No private keys, passwords, or device UDIDs live here: all values are public package
 * identifiers, public AGC app identifiers, X.509 public-certificate SHA-256 digests, or
 * uncompressed P-256 public-key peer IDs verified by Huawei Health during P2P handshakes.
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
    static final String PREF_WATCH_APP_IDENTIFIER = "huaweiWear.watchAppIdentifier";
    static final String PREF_PEER_MODE = "huaweiWear.peerMode";
    static final String PREF_LAST_DEVICE_NAME = "huaweiWear.lastDeviceName";
    static final String PREF_LAST_DEVICE_MODEL = "huaweiWear.lastDeviceModel";
    static final String PREF_LAST_DEVICE_UUID = "huaweiWear.lastDeviceUuid";

    static final String CAR_FILE_PREFIX = "pcc_car_";
    static final String CAR_FILE_EXT = ".png";
    static final String THEME_FILE_PREFIX = "pcc_theme_";
    static final String THEME_FILE_EXT = ".png";

    private static final Pattern HEX_64 = Pattern.compile("^[0-9A-F]{64}$");
    private static final Pattern NUMERIC_APP_ID = Pattern.compile("^[1-9][0-9]{6,23}$");
    private static final Pattern APP_ID_KV_EXTRACT = Pattern.compile(
            "(?:\"app-identifier\"|\"appIdentifier\"|\\bapp-identifier\\b|\\bappIdentifier\\b)"
                    + "\\s*[:=]\\s*\"?([1-9][0-9]{6,23})\"?");
    private static final int MAX_LITE_PEER_ID_LENGTH = 127;

    static final class CertMaterial {
        final String sha256;
        final String litePeerId;
        final String appIdentifier;

        CertMaterial(String sha256, String litePeerId) {
            this(sha256, litePeerId, "");
        }

        CertMaterial(String sha256, String litePeerId, String appIdentifier) {
            this.sha256 = sha256 == null ? "" : sha256;
            this.litePeerId = litePeerId == null ? "" : litePeerId;
            this.appIdentifier = appIdentifier == null ? "" : appIdentifier;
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

    static String normalizeAppIdentifier(String raw) {
        if (raw == null) return "";
        String cleaned = raw.trim();
        if (cleaned.startsWith("\"") && cleaned.endsWith("\"") && cleaned.length() > 2) {
            cleaned = cleaned.substring(1, cleaned.length() - 1).trim();
        }
        return NUMERIC_APP_ID.matcher(cleaned).matches() ? cleaned : "";
    }

    static boolean isValidAppIdentifier(String raw) {
        return !normalizeAppIdentifier(raw).isEmpty();
    }

    static String extractAppIdentifier(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        String direct = normalizeAppIdentifier(trimmed);
        if (!direct.isEmpty()) return direct;

        Matcher kvMatcher = APP_ID_KV_EXTRACT.matcher(trimmed);
        if (kvMatcher.find()) {
            return kvMatcher.group(1);
        }

        // Support pasting PEM PKCS#7 or Base64-encoded HarmonyOS Stage .p7b profile directly
        String b64Candidate = trimmed
                .replace("-----BEGIN PKCS7-----", "")
                .replace("-----END PKCS7-----", "")
                .replaceAll("\\s+", "");
        if (b64Candidate.length() >= 64 && b64Candidate.length() <= 65536) {
            try {
                byte[] decoded = Base64.getDecoder().decode(b64Candidate);
                String text = new String(decoded, StandardCharsets.UTF_8);
                Matcher cmsMatcher = APP_ID_KV_EXTRACT.matcher(text);
                if (cmsMatcher.find()) {
                    return cmsMatcher.group(1);
                }
            } catch (IllegalArgumentException ignored) {
                // Not valid Base64 CMS payload
            }
        }
        return "";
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
            return new CertMaterial(sha, "", "");
        }

        String litePeer = normalizeLitePeerId(trimmed, pkg);
        if (!litePeer.isEmpty()) {
            return new CertMaterial("", litePeer, "");
        }

        String directOrJsonAppId = normalizeAppIdentifier(trimmed);
        if (!directOrJsonAppId.isEmpty()) {
            return new CertMaterial("", "", directOrJsonAppId);
        }
        Matcher kvMatcher = APP_ID_KV_EXTRACT.matcher(trimmed);
        if (kvMatcher.find()) {
            return new CertMaterial("", "", kvMatcher.group(1));
        }

        byte[] certBytes;
        try {
            if (trimmed.contains("-----BEGIN CERTIFICATE-----")) {
                certBytes = trimmed.getBytes(StandardCharsets.UTF_8);
            } else {
                String compact = trimmed.replaceAll("\\s+", "");
                if (compact.length() < 64) return null;
                certBytes = Base64.getDecoder().decode(compact);
            }
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            Collection<? extends Certificate> chain = cf.generateCertificates(new ByteArrayInputStream(certBytes));
            if (chain != null && !chain.isEmpty()) {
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
                if (target != null) {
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
                    return new CertMaterial(hex.toString().toUpperCase(Locale.ROOT), derivedPeerId, "");
                }
            }
        } catch (Exception ignoredCertFailure) {
            // Fall through to Stage .p7b CMS SignedData app-identifier extraction
        }

        String cmsAppId = extractAppIdentifier(trimmed);
        if (!cmsAppId.isEmpty()) {
            return new CertMaterial("", "", cmsAppId);
        }
        return null;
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

    static String resolveStageAppIdentifier(SharedPreferences prefs) {
        if (prefs != null) {
            String customAppId = normalizeAppIdentifier(prefs.getString(PREF_WATCH_APP_IDENTIFIER, ""));
            if (!customAppId.isEmpty()) return customAppId;
            String customSha = normalizeSha256(prefs.getString(PREF_WATCH_CERT_SHA256, ""));
            if (!customSha.isEmpty() && !customSha.equals(normalizeSha256(BuildConfig.HUAWEI_WATCH_CERT_SHA256))) {
                return "";
            }
            String pkg = watchPackageName();
            String customLite = normalizeLitePeerId(prefs.getString(PREF_LITE_PEER_ID, ""), pkg);
            if (!customLite.isEmpty() && !customLite.equals(normalizeLitePeerId(BuildConfig.HUAWEI_LITE_PEER_ID, pkg))) {
                return "";
            }
        }
        return normalizeAppIdentifier(BuildConfig.HUAWEI_STAGE_APP_IDENTIFIER);
    }

    static boolean isStageWatchDevice(String deviceName, String deviceModel) {
        if (deviceModel != null && !deviceModel.trim().isEmpty()) {
            if (WearDeviceClassifier.classify(deviceModel).ecosystem() == WearDeviceClassifier.Ecosystem.HUAWEI_STAGE) {
                return true;
            }
        }
        if (deviceName != null && !deviceName.trim().isEmpty()) {
            if (WearDeviceClassifier.classify(deviceName).ecosystem() == WearDeviceClassifier.Ecosystem.HUAWEI_STAGE) {
                return true;
            }
        }
        return false;
    }

    static boolean hasLiteIdentity(SharedPreferences prefs) {
        return !resolveLitePeerId(prefs).isEmpty();
    }

    static String peerIdentity(SharedPreferences prefs) {
        String peerMode = prefs == null ? "" : prefs.getString(PREF_PEER_MODE, "");
        String customAppId = prefs == null ? "" : normalizeAppIdentifier(prefs.getString(PREF_WATCH_APP_IDENTIFIER, ""));
        if (!customAppId.isEmpty() && ("appid".equals(peerMode) || peerMode.isEmpty())) {
            return customAppId;
        }
        String lite = resolveLitePeerId(prefs);
        if (!lite.isEmpty() && !"sha".equals(peerMode)) {
            return lite;
        }
        String sha = resolveWatchCertFingerprint(prefs);
        if (!sha.isEmpty()) return sha;
        String stageAppId = resolveStageAppIdentifier(prefs);
        if (!stageAppId.isEmpty()) return stageAppId;
        return lite;
    }

    /**
     * Device-aware peer identity selector:
     * <ul>
     *   <li>When {@code deviceName}/{@code deviceModel} identifies a HarmonyOS NEXT Stage watch
     *       (WATCH 5 / 6+ / Ultimate 2, {@code SOC-AL*} / {@code RTS-AL*}), prioritizes numeric
     *       {@code appIdentifier} -> 64-hex {@code SHA-256} (never sending Lite P-256 {@code <pkg>_<base64>}
     *       unless no Stage {@code appIdentifier} or {@code SHA-256} exists).</li>
     *   <li>Otherwise delegates to {@link #peerIdentity(SharedPreferences)} so Lite Wearable
     *       (WATCH GT 3–7 / FIT 2–4 / Ultimate) behavior stays 100% identical.</li>
     * </ul>
     */
    static String peerIdentityForDevice(SharedPreferences prefs, String deviceName, String deviceModel) {
        if (!isStageWatchDevice(deviceName, deviceModel)) {
            return peerIdentity(prefs);
        }
        String peerMode = prefs == null ? "" : prefs.getString(PREF_PEER_MODE, "");
        String sha = resolveWatchCertFingerprint(prefs);
        if ("sha".equals(peerMode) && !sha.isEmpty()) {
            return sha;
        }
        String stageAppId = resolveStageAppIdentifier(prefs);
        if (!stageAppId.isEmpty()) {
            return stageAppId;
        }
        if (!sha.isEmpty()) {
            return sha;
        }
        return resolveLitePeerId(prefs);
    }

    static String peerIdentityModeLabel(String identity, String watchPkg) {
        if (identity == null || identity.isEmpty()) return "未配置";
        String pkg = (watchPkg == null || watchPkg.trim().isEmpty()) ? DEFAULT_WATCH_PACKAGE : watchPkg.trim();
        if (identity.startsWith(pkg + "_")) return "公钥";
        if (isValidAppIdentifier(identity)) return "AppID";
        return "SHA-256";
    }

    static boolean isUsingLitePeerIdentity(SharedPreferences prefs) {
        String id = peerIdentity(prefs);
        return !id.isEmpty() && id.startsWith(watchPackageName() + "_");
    }

    static boolean isUsingAppIdentifier(SharedPreferences prefs) {
        return isValidAppIdentifier(peerIdentity(prefs));
    }

    static boolean saveWatchCertFingerprintOverride(SharedPreferences prefs, String raw) {
        if (prefs == null) return false;
        if (raw == null || raw.trim().isEmpty()) {
            prefs.edit()
                    .remove(PREF_WATCH_CERT_SHA256)
                    .remove(PREF_LITE_PEER_ID)
                    .remove(PREF_WATCH_APP_IDENTIFIER)
                    .remove(PREF_PEER_MODE)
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
            if ("sha".equals(prefs.getString(PREF_PEER_MODE, ""))
                    || "appid".equals(prefs.getString(PREF_PEER_MODE, ""))) {
                editor.putString(PREF_PEER_MODE, "lite");
            }
        } else {
            editor.remove(PREF_LITE_PEER_ID);
        }
        if (!parsed.appIdentifier.isEmpty()) {
            editor.putString(PREF_WATCH_APP_IDENTIFIER, parsed.appIdentifier);
            editor.putString(PREF_PEER_MODE, "appid");
        } else {
            editor.remove(PREF_WATCH_APP_IDENTIFIER);
            if ("appid".equals(prefs.getString(PREF_PEER_MODE, ""))) {
                editor.remove(PREF_PEER_MODE);
            }
        }
        editor.apply();
        return true;
    }

    static String shortenFingerprint(String sha256) {
        String norm = normalizeSha256(sha256);
        if (norm.isEmpty()) return "未配置";
        return norm.substring(0, 8) + "…" + norm.substring(56);
    }

    static String shortenAppIdentifier(String appId) {
        String norm = normalizeAppIdentifier(appId);
        if (norm.isEmpty()) return "未配置";
        if (norm.length() <= 10) return norm;
        return norm.substring(0, 4) + "…" + norm.substring(norm.length() - 4);
    }

    static String describeConfiguredWatchIdentity(SharedPreferences prefs) {
        String lastDeviceName = prefs == null ? "" : prefs.getString(PREF_LAST_DEVICE_NAME, "");
        String lastDeviceModel = prefs == null ? "" : prefs.getString(PREF_LAST_DEVICE_MODEL, "");
        return describeConfiguredWatchIdentity(prefs, lastDeviceName, lastDeviceModel);
    }

    static String describeConfiguredWatchIdentity(SharedPreferences prefs, String deviceName, String deviceModel) {
        String activeId = peerIdentityForDevice(prefs, deviceName, deviceModel);
        if (isValidAppIdentifier(activeId)) {
            return "AppID · " + shortenAppIdentifier(activeId);
        }
        String sha = resolveWatchCertFingerprint(prefs);
        String pkg = watchPackageName();
        if (!activeId.isEmpty() && activeId.startsWith(pkg + "_")) {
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
