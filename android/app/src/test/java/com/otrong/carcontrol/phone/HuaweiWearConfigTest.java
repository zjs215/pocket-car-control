package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class HuaweiWearConfigTest {

    private static String repeatChar(char ch, int count) {
        StringBuilder sb = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            sb.append(ch);
        }
        return sb.toString();
    }

    @Test
    public void exposesVerifiedPublicIdentifiersAndDualPhoneReleaseCertificates() {
        assertEquals("120082997", HuaweiWearConfig.DEFAULT_APP_ID);
        assertEquals("120082997", HuaweiWearConfig.appId());
        assertEquals("com.otrong.carcontrol.huawei", HuaweiWearConfig.watchPackageName());

        assertTrue(HuaweiWearConfig.isValidSha256(HuaweiWearConfig.PHONE_CERT_SHA256_V3));
        assertTrue(HuaweiWearConfig.isValidSha256(HuaweiWearConfig.PHONE_CERT_SHA256_LEGACY));
        assertEquals(64, HuaweiWearConfig.PHONE_CERT_SHA256_V3.length());
        assertEquals(64, HuaweiWearConfig.PHONE_CERT_SHA256_LEGACY.length());
    }

    @Test
    public void normalizesColonSeparatedFingerprintsAndRejectsInvalidInputs() {
        String rawColon = "cc:0c:3a:4b:b1:ef:07:45:25:3d:9c:af:c6:a0:a1:41:"
                + "d6:92:d8:fb:8d:f8:14:1b:e8:9a:de:e3:ce:05:e8:c8";
        assertEquals(HuaweiWearConfig.PHONE_CERT_SHA256_V3, HuaweiWearConfig.normalizeSha256(rawColon));
        assertEquals("CC0C3A4B…CE05E8C8", HuaweiWearConfig.shortenFingerprint(rawColon));

        assertEquals("", HuaweiWearConfig.normalizeSha256(""));
        assertEquals("", HuaweiWearConfig.normalizeSha256(null));
        assertEquals("", HuaweiWearConfig.normalizeSha256("ABCD1234"));
        assertEquals("", HuaweiWearConfig.normalizeSha256("GG" + repeatChar('0', 62)));
        assertFalse(HuaweiWearConfig.isValidSha256("not_a_sha256"));
        assertEquals("未配置", HuaweiWearConfig.shortenFingerprint(""));
    }

    @Test
    public void parsesX509CerChainAndLitePeerIdForRuntimePublicKeyHandshake() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair caKeyPair = kpg.generateKeyPair();
        KeyPair leafKeyPair = kpg.generateKeyPair();

        byte[] caDer = buildSelfSignedOrIssuedP256Cert(
                "Huawei Watch Test CA", "Huawei Watch Test CA", caKeyPair.getPublic().getEncoded(), caKeyPair, true);
        byte[] leafDer = buildSelfSignedOrIssuedP256Cert(
                "Huawei Watch Test CA", "Pocket Car Watch Leaf", leafKeyPair.getPublic().getEncoded(), caKeyPair, false);

        String expectedSha = sha256Hex(leafDer);
        ECPublicKey leafPub = (ECPublicKey) leafKeyPair.getPublic();
        byte[] point = new byte[65];
        point[0] = 0x04;
        copyCoord32(leafPub.getW().getAffineX(), point, 1);
        copyCoord32(leafPub.getW().getAffineY(), point, 33);
        String expectedPeerId = "com.otrong.carcontrol.huawei_" + Base64.getEncoder().encodeToString(point);

        String pemChain = toPem(caDer) + "\n" + toPem(leafDer);
        HuaweiWearConfig.CertMaterial fromPem =
                HuaweiWearConfig.parseWatchCertMaterial(pemChain, "com.otrong.carcontrol.huawei");
        assertNotNull(fromPem);
        assertEquals(expectedSha, fromPem.sha256);
        assertEquals(expectedPeerId, fromPem.litePeerId);

        byte[] concatDer = new byte[caDer.length + leafDer.length];
        System.arraycopy(caDer, 0, concatDer, 0, caDer.length);
        System.arraycopy(leafDer, 0, concatDer, caDer.length, leafDer.length);
        String base64Chain = Base64.getEncoder().encodeToString(concatDer);
        HuaweiWearConfig.CertMaterial fromB64 =
                HuaweiWearConfig.parseWatchCertMaterial(base64Chain, "com.otrong.carcontrol.huawei");
        assertNotNull(fromB64);
        assertEquals(expectedSha, fromB64.sha256);
        assertEquals(expectedPeerId, fromB64.litePeerId);

        Map<String, String> store = new HashMap<String, String>();
        SharedPreferences prefs = mapBackedPrefs(store);
        assertTrue(HuaweiWearConfig.saveWatchCertFingerprintOverride(prefs, pemChain));
        assertTrue(HuaweiWearConfig.hasLiteIdentity(prefs));
        assertTrue(HuaweiWearConfig.isUsingLitePeerIdentity(prefs));
        assertEquals(expectedPeerId, HuaweiWearConfig.peerIdentity(prefs));
        assertEquals(expectedSha, HuaweiWearConfig.resolveWatchCertFingerprint(prefs));
        assertTrue(HuaweiWearConfig.describeConfiguredWatchIdentity(prefs).startsWith("公钥 · "));

        // Switching peer mode to "sha" falls back to the leaf SHA-256 while retaining Lite capability
        store.put(HuaweiWearConfig.PREF_PEER_MODE, "sha");
        assertFalse(HuaweiWearConfig.isUsingLitePeerIdentity(prefs));
        assertEquals(expectedSha, HuaweiWearConfig.peerIdentity(prefs));

        // Saving an explicit Lite Peer ID re-enables public-key mode directly
        assertTrue(HuaweiWearConfig.saveWatchCertFingerprintOverride(prefs, expectedPeerId));
        assertTrue(HuaweiWearConfig.isUsingLitePeerIdentity(prefs));
        assertEquals(expectedPeerId, HuaweiWearConfig.peerIdentity(prefs));

        // Overriding with a plain 64-hex SHA-256 clears any mismatched runtime Lite Peer ID
        String customSha = repeatChar('A', 64);
        assertTrue(HuaweiWearConfig.saveWatchCertFingerprintOverride(prefs, customSha));
        assertFalse(HuaweiWearConfig.isUsingLitePeerIdentity(prefs));
        assertEquals(customSha, HuaweiWearConfig.peerIdentity(prefs));

        // Reject malformed inputs
        assertNull(HuaweiWearConfig.parseWatchCertMaterial("com.otrong.carcontrol.huawei_invalid", "com.otrong.carcontrol.huawei"));
        byte[] wrongPrefixPoint = point.clone();
        wrongPrefixPoint[0] = 0x02;
        String compressedPeer = "com.otrong.carcontrol.huawei_" + Base64.getEncoder().encodeToString(wrongPrefixPoint);
        assertNull(HuaweiWearConfig.parseWatchCertMaterial(compressedPeer, "com.otrong.carcontrol.huawei"));
    }

    @Test
    public void formatsSafeP2pAssetFileNamesAndDecodesPackagedCarImagesLosslessly() {
        assertEquals("pcc_car_AbCdEf_12-34.png", HuaweiWearConfig.carImageFileName("AbCdEf_12-34"));
        assertEquals("", HuaweiWearConfig.carImageFileName("../traversal"));
        assertEquals("pcc_theme_aurora-mist_v2_day.png",
                HuaweiWearConfig.onlineThemeFileName("aurora-mist", 2, true));
        assertEquals("pcc_theme_aurora-mist_v2_night.png",
                HuaweiWearConfig.onlineThemeFileName("aurora-mist", 2, false));
        assertEquals("", HuaweiWearConfig.onlineThemeFileName("BAD_UPPER", 1, true));

        byte[] rawPng = new byte[2048];
        for (int i = 0; i < rawPng.length; i++) rawPng[i] = (byte) ((i * 31) & 0xFF);
        CarImage.Packaged packaged = CarImage.packagePng(rawPng);
        assertNotNull(packaged);
        assertArrayEquals(rawPng, CarImage.decodePackagedBytes(packaged));
    }

    @Test
    public void parsesStageAppIdentifierFromRawDigitsBmDumpAndP7bAndSelectsByDeviceEcosystem() {
        String sampleAppId = "6918705744784779150";
        HuaweiWearConfig.CertMaterial fromDigits =
                HuaweiWearConfig.parseWatchCertMaterial(sampleAppId, "com.otrong.carcontrol.huawei");
        assertNotNull(fromDigits);
        assertEquals(sampleAppId, fromDigits.appIdentifier);
        assertEquals("", fromDigits.sha256);
        assertEquals("", fromDigits.litePeerId);

        String bmDumpLine = "    \"appIdentifier\": \"6918705744784779150\",";
        HuaweiWearConfig.CertMaterial fromDump =
                HuaweiWearConfig.parseWatchCertMaterial(bmDumpLine, "com.otrong.carcontrol.huawei");
        assertNotNull(fromDump);
        assertEquals(sampleAppId, fromDump.appIdentifier);

        byte[] cmsLikeBytes = ("CMS_HEADER\0{\"version-code\":2,\"bundle-info\":{"
                + "\"developer-id\":\"1001\",\"app-identifier\":\"" + sampleAppId + "\","
                + "\"bundle-name\":\"com.otrong.carcontrol.huawei\"}}\0CMS_SIG")
                .getBytes(StandardCharsets.UTF_8);
        String p7bBase64 = "-----BEGIN PKCS7-----\n"
                + Base64.getEncoder().encodeToString(cmsLikeBytes)
                + "\n-----END PKCS7-----";
        HuaweiWearConfig.CertMaterial fromP7b =
                HuaweiWearConfig.parseWatchCertMaterial(p7bBase64, "com.otrong.carcontrol.huawei");
        assertNotNull(fromP7b);
        assertEquals(sampleAppId, fromP7b.appIdentifier);

        Map<String, String> store = new HashMap<String, String>();
        SharedPreferences prefs = mapBackedPrefs(store);
        byte[] fakePoint = new byte[65];
        fakePoint[0] = 0x04;
        for (int i = 1; i < 65; i++) fakePoint[i] = (byte) i;
        String litePeer = "com.otrong.carcontrol.huawei_" + Base64.getEncoder().encodeToString(fakePoint);
        String customSha = repeatChar('B', 64);
        store.put(HuaweiWearConfig.PREF_LITE_PEER_ID, litePeer);
        store.put(HuaweiWearConfig.PREF_WATCH_CERT_SHA256, customSha);

        // Without Stage appIdentifier configured: GT 6 uses Lite P-256 public key, whereas WATCH 5 avoids Lite public key and uses SHA-256
        assertEquals(litePeer, HuaweiWearConfig.peerIdentityForDevice(prefs, "HUAWEI WATCH GT 6", "GT6-B19"));
        assertEquals(customSha, HuaweiWearConfig.peerIdentityForDevice(prefs, "HUAWEI WATCH 5-A3F", "RTS-AL00"));

        // With Stage appIdentifier configured alongside Lite credentials: GT 6 still gets Lite public key while WATCH 5 gets Stage appIdentifier
        store.put(HuaweiWearConfig.PREF_WATCH_APP_IDENTIFIER, sampleAppId);
        store.put(HuaweiWearConfig.PREF_PEER_MODE, "lite");
        assertEquals(litePeer, HuaweiWearConfig.peerIdentityForDevice(prefs, "HUAWEI WATCH GT 6", "GT6-B19"));
        assertEquals(sampleAppId, HuaweiWearConfig.peerIdentityForDevice(prefs, "HUAWEI WATCH 5-A3F", "RTS-AL00"));
        assertEquals("AppID · 6918…9150",
                HuaweiWearConfig.describeConfiguredWatchIdentity(prefs, "HUAWEI WATCH 5-A3F", "RTS-AL00"));

        // Saving Stage appIdentifier directly via dialog helper sets AppID mode cleanly
        Map<String, String> dialogStore = new HashMap<String, String>();
        SharedPreferences dialogPrefs = mapBackedPrefs(dialogStore);
        assertTrue(HuaweiWearConfig.saveWatchCertFingerprintOverride(dialogPrefs, p7bBase64));
        assertTrue(HuaweiWearConfig.isUsingAppIdentifier(dialogPrefs));
        assertEquals(sampleAppId, HuaweiWearConfig.peerIdentity(dialogPrefs));
        assertEquals("AppID", HuaweiWearConfig.peerIdentityModeLabel(sampleAppId, "com.otrong.carcontrol.huawei"));
    }
    private static void copyCoord32(BigInteger coord, byte[] dest, int offset) {
        byte[] raw = coord.toByteArray();
        int n = Math.min(raw.length, 32);
        System.arraycopy(raw, raw.length - n, dest, offset + 32 - n, n);
    }

    private static String sha256Hex(byte[] data) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder sb = new StringBuilder(64);
        for (int i = 0; i < digest.length; i++) {
            int v = digest[i] & 0xFF;
            if (v < 0x10) sb.append('0');
            sb.append(Integer.toHexString(v));
        }
        return sb.toString().toUpperCase(Locale.ROOT);
    }

    private static String toPem(byte[] der) {
        return "-----BEGIN CERTIFICATE-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der)
                + "\n-----END CERTIFICATE-----";
    }

    /** Minimal pure-Java DER X.509v3 ECDSA-SHA256 certificate builder for unit tests (zero BouncyCastle dependency). */
    private static byte[] buildSelfSignedOrIssuedP256Cert(
            String issuerCn, String subjectCn, byte[] subjectSpki, KeyPair signerKeyPair, boolean isCa) throws Exception {
        // ecdsa-with-SHA256 OID: 1.2.840.10045.4.3.2
        byte[] algId = derSeq(derOid(new byte[]{0x2A, (byte) 0x86, 0x48, (byte) 0xCE, 0x3D, 0x04, 0x03, 0x02}));
        byte[] version = derExplicit(0, derInt(BigInteger.valueOf(2))); // v3
        byte[] serial = derInt(BigInteger.valueOf(isCa ? 1L : 2L));
        byte[] issuer = derNameCn(issuerCn);
        byte[] validity = derSeq(derUtcTime("260101000000Z"), derUtcTime("360101000000Z"));
        byte[] subject = derNameCn(subjectCn);
        // BasicConstraints OID: 2.5.29.19 -> CA:TRUE or CA:FALSE (empty SEQUENCE)
        byte[] bcVal = isCa ? derSeq(new byte[]{0x01, 0x01, (byte) 0xFF}) : derSeq();
        byte[] ext = derSeq(derOid(new byte[]{0x55, 0x1D, 0x13}), derOctet(bcVal));
        byte[] exts = derExplicit(3, derSeq(ext));
        byte[] tbs = derSeq(version, serial, algId, issuer, validity, subject, subjectSpki, exts);

        Signature sig = Signature.getInstance("SHA256withECDSA");
        sig.initSign(signerKeyPair.getPrivate());
        sig.update(tbs);
        byte[] sigBytes = sig.sign();
        return derSeq(tbs, algId, derBitString(sigBytes));
    }

    private static byte[] derNameCn(String cn) {
        byte[] cnOid = derOid(new byte[]{0x55, 0x04, 0x03});
        byte[] val = derTag(0x0C, cn.getBytes(StandardCharsets.UTF_8));
        return derSeq(derTag(0x31, derSeq(cnOid, val)));
    }

    private static byte[] derUtcTime(String s) {
        return derTag(0x17, s.getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] derOid(byte[] body) {
        return derTag(0x06, body);
    }

    private static byte[] derOctet(byte[] body) {
        return derTag(0x04, body);
    }

    private static byte[] derInt(BigInteger v) {
        return derTag(0x02, v.toByteArray());
    }

    private static byte[] derBitString(byte[] body) {
        byte[] out = new byte[body.length + 1];
        out[0] = 0x00;
        System.arraycopy(body, 0, out, 1, body.length);
        return derTag(0x03, out);
    }

    private static byte[] derExplicit(int tagNo, byte[] inner) {
        return derTag(0xA0 | tagNo, inner);
    }

    private static byte[] derSeq(byte[]... parts) {
        int total = 0;
        for (int i = 0; i < parts.length; i++) total += parts[i].length;
        byte[] buf = new byte[total];
        int pos = 0;
        for (int i = 0; i < parts.length; i++) {
            System.arraycopy(parts[i], 0, buf, pos, parts[i].length);
            pos += parts[i].length;
        }
        return derTag(0x30, buf);
    }

    private static byte[] derTag(int tag, byte[] body) {
        byte[] lenBytes;
        int len = body.length;
        if (len < 128) {
            lenBytes = new byte[]{(byte) len};
        } else if (len < 256) {
            lenBytes = new byte[]{(byte) 0x81, (byte) len};
        } else {
            lenBytes = new byte[]{(byte) 0x82, (byte) ((len >> 8) & 0xFF), (byte) (len & 0xFF)};
        }
        byte[] out = new byte[1 + lenBytes.length + len];
        out[0] = (byte) tag;
        System.arraycopy(lenBytes, 0, out, 1, lenBytes.length);
        System.arraycopy(body, 0, out, 1 + lenBytes.length, len);
        return out;
    }

    private static SharedPreferences mapBackedPrefs(final Map<String, String> store) {
        final SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                SharedPreferences.Editor.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("putString".equals(name)) {
                        if (args[1] == null) store.remove((String) args[0]);
                        else store.put((String) args[0], (String) args[1]);
                        return proxy;
                    }
                    if ("remove".equals(name)) {
                        store.remove((String) args[0]);
                        return proxy;
                    }
                    if ("clear".equals(name)) {
                        store.clear();
                        return proxy;
                    }
                    if ("commit".equals(name)) return Boolean.TRUE;
                    if ("apply".equals(name)) return null;
                    return proxy;
                });
        return (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("getString".equals(name)) {
                        String val = store.get((String) args[0]);
                        return val != null ? val : (String) args[1];
                    }
                    if ("contains".equals(name)) return store.containsKey((String) args[0]);
                    if ("edit".equals(name)) return editor;
                    if ("getAll".equals(name)) return Collections.unmodifiableMap(store);
                    if ("getStringSet".equals(name)) return new HashSet<String>();
                    return null;
                });
    }
}
