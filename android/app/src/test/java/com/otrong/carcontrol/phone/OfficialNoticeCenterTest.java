package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class OfficialNoticeCenterTest {

    private static final long BASE_NOW_MS =
            Instant.parse("2026-12-27T08:00:00Z").toEpochMilli();

    private static final class EphemeralSigner {
        final String kid;
        final KeyPair keyPair;
        final Map<String, PublicKey> trustedMap;

        EphemeralSigner() throws Exception {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
            kpg.initialize(new ECGenParameterSpec("secp256r1"));
            this.keyPair = kpg.generateKeyPair();
            this.kid = BrandPackStore.keyId(keyPair.getPublic().getEncoded());
            this.trustedMap = Collections.singletonMap(kid, keyPair.getPublic());
        }

        byte[] signManifest(JSONObject manifestJson) throws Exception {
            byte[] payloadBytes = manifestJson.toString().getBytes(StandardCharsets.UTF_8);
            Signature sig = Signature.getInstance("SHA256withECDSA");
            sig.initSign(keyPair.getPrivate());
            sig.update(payloadBytes);
            byte[] sigBytes = sig.sign();

            JSONObject envelope = new JSONObject();
            envelope.put("kid", kid);
            envelope.put("payload", Base64.getEncoder().encodeToString(payloadBytes));
            envelope.put("signature", Base64.getEncoder().encodeToString(sigBytes));
            return envelope.toString().getBytes(StandardCharsets.UTF_8);
        }
    }

    private static JSONObject makeBaseManifest(int seq, JSONArray notices) throws Exception {
        JSONObject m = new JSONObject();
        m.put("schema", 1);
        m.put("type", "notice-manifest-v1");
        m.put("seq", seq);
        m.put("generatedAt", "2026-12-27T06:30:00Z");
        m.put("notices", notices);
        return m;
    }

    private static JSONObject makeNotice(
            String id,
            int rev,
            String level,
            String startsAt,
            String expiresAt) throws Exception {
        JSONObject n = new JSONObject();
        n.put("id", id);
        n.put("rev", rev);
        n.put("level", level);
        n.put("status", "active");
        n.put("title", "标题 " + id);
        n.put("summary", "摘要 " + id);
        n.put("body", "正文内容 " + id);
        n.put("startsAt", startsAt);
        n.put("expiresAt", expiresAt);
        return n;
    }

    @Test
    public void defaultTrustedKeyMatchesUnifiedSigningKeyIdAndRejectsUnsignedNonEmptyOrCrossProtocol()
            throws Exception {
        assertTrue(OfficialNoticeCenter.defaultTrustedKeys().containsKey("50d365f3cdc03364"));
        assertEquals(1, OfficialNoticeCenter.defaultTrustedKeys().size());

        // 1. Bootstrap empty unsigned manifest is accepted
        JSONObject bootstrapEmpty = makeBaseManifest(0, new JSONArray());
        OfficialNoticeCenter.Manifest emptyParsed = OfficialNoticeCenter.parseVerifiedManifestBytes(
                bootstrapEmpty.toString().getBytes(StandardCharsets.UTF_8));
        assertFalse(emptyParsed.signed());
        assertTrue(emptyParsed.notices().isEmpty());

        // 2. Unsigned non-empty manifest MUST be rejected
        JSONArray oneNotice = new JSONArray()
                .put(makeNotice("20261227-fake-alert", 1, "P0",
                        "2026-12-27T00:00:00Z", "2026-12-30T00:00:00Z"));
        JSONObject unsignedAttack = makeBaseManifest(1, oneNotice);
        try {
            OfficialNoticeCenter.parseVerifiedManifestBytes(
                    unsignedAttack.toString().getBytes(StandardCharsets.UTF_8));
            fail("Expected unsigned non-empty notice manifest to be rejected");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("必须经过离线签名"));
        }

        // 3. Cross-protocol replay (signed envelope with wrong type) MUST be rejected
        EphemeralSigner signer = new EphemeralSigner();
        JSONObject wrongType = makeBaseManifest(1, new JSONArray());
        wrongType.put("type", "parking-ocr-pack");
        try {
            OfficialNoticeCenter.parseVerifiedManifestBytes(
                    signer.signManifest(wrongType), signer.trustedMap);
            fail("Expected wrong manifest type to be rejected");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("类型不匹配"));
        }

        // 4. Tampered payload inside signed envelope MUST fail ECDSA check
        byte[] validSigned = signer.signManifest(makeBaseManifest(2, oneNotice));
        JSONObject tamperedEnv = new JSONObject(new String(validSigned, StandardCharsets.UTF_8));
        JSONObject mutatedInner = makeBaseManifest(99, oneNotice);
        tamperedEnv.put("payload", Base64.getEncoder().encodeToString(
                mutatedInner.toString().getBytes(StandardCharsets.UTF_8)));
        try {
            OfficialNoticeCenter.parseVerifiedManifestBytes(
                    tamperedEnv.toString().getBytes(StandardCharsets.UTF_8), signer.trustedMap);
            fail("Expected tampered payload to fail signature verification");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("签名校验失败"));
        }
    }

    @Test
    public void strictActionUrlWhitelistAllowsOfficialTargetsAndBlocksPhishingUrls() {
        assertTrue(OfficialNoticeCenter.isAllowedActionUrl(""));
        assertTrue(OfficialNoticeCenter.isAllowedActionUrl("pocket://brand-center"));
        assertTrue(OfficialNoticeCenter.isAllowedActionUrl("pocket://settings"));
        assertTrue(OfficialNoticeCenter.isAllowedActionUrl("pocket://updates"));
        assertTrue(OfficialNoticeCenter.isAllowedActionUrl("pocket://notices"));
        assertTrue(OfficialNoticeCenter.isAllowedActionUrl("https://otrong.com/notices"));
        assertTrue(OfficialNoticeCenter.isAllowedActionUrl("https://car.otrong.com/updates/latest.json"));
        assertTrue(OfficialNoticeCenter.isAllowedActionUrl("https://pan.quark.cn/s/abc123xyz"));

        assertFalse(OfficialNoticeCenter.isAllowedActionUrl("http://otrong.com/notices"));
        assertFalse(OfficialNoticeCenter.isAllowedActionUrl("https://evil.example.com/fake.apk"));
        assertFalse(OfficialNoticeCenter.isAllowedActionUrl("https://otrong.com@evil.example.com/"));
        assertFalse(OfficialNoticeCenter.isAllowedActionUrl("https://otrong.com:8443/notices"));
        assertFalse(OfficialNoticeCenter.isAllowedActionUrl("https://pan.quark.cn/other/path"));
        assertFalse(OfficialNoticeCenter.isAllowedActionUrl("javascript:alert(1)"));
        assertFalse(OfficialNoticeCenter.isAllowedActionUrl("pocket://unknown-route"));
    }

    @Test
    public void audienceFilteringScopesByBrandOfficialVersionClientVersionWearAndRevokedKillSwitch()
            throws Exception {
        EphemeralSigner signer = new EphemeralSigner();

        JSONObject buickUrgent = makeNotice("20261227-buick-compat", 1, "P0",
                "2026-12-27T00:00:00Z", "2027-01-05T00:00:00Z");
        buickUrgent.put("brands", new JSONArray().put("buick"));
        buickUrgent.put("minOfficialVersion", 340L);
        buickUrgent.put("maxVersionCode", 245);
        buickUrgent.put("actionUrl", "pocket://brand-center");

        JSONObject revokedNotice = makeNotice("20261227-revoked-alert", 2, "P0",
                "2026-12-27T00:00:00Z", "2027-01-05T00:00:00Z");
        revokedNotice.put("status", "revoked");

        JSONObject generalTip = makeNotice("20261227-keepalive-tip", 1, "P2",
                "2026-12-27T01:00:00Z", "2027-01-08T00:00:00Z");

        JSONArray arr = new JSONArray().put(generalTip).put(buickUrgent).put(revokedNotice);
        OfficialNoticeCenter.Manifest manifest = OfficialNoticeCenter.parseVerifiedManifestBytes(
                signer.signManifest(makeBaseManifest(3, arr)), signer.trustedMap);

        // Galaxy owner -> sees ONLY general P2 tip, completely unaffected by Buick P0 alert or revoked alert
        Set<String> galaxyBrands = new LinkedHashSet<String>(Collections.singletonList("GALAXY"));
        OfficialNoticeCenter.Audience galaxyAudience = new OfficialNoticeCenter.Audience(
                245, galaxyBrands, Collections.<String, Long>emptyMap(), Collections.<String>emptySet());
        List<OfficialNoticeCenter.Notice> galaxyMatches =
                OfficialNoticeCenter.selectMatchingNotices(manifest, galaxyAudience, BASE_NOW_MS);
        assertEquals(1, galaxyMatches.size());
        assertEquals("20261227-keepalive-tip", galaxyMatches.get(0).id());
        assertFalse(galaxyMatches.get(0).badge());

        // Buick owner on official 340 & app 245 -> sees P0 first, then P2
        Set<String> buickBrands = new LinkedHashSet<String>(Collections.singletonList("BUICK"));
        Map<String, Long> buickVersions = Collections.singletonMap("buick", Long.valueOf(340L));
        OfficialNoticeCenter.Audience buickAudience = new OfficialNoticeCenter.Audience(
                245, buickBrands, buickVersions, Collections.<String>emptySet());
        List<OfficialNoticeCenter.Notice> buickMatches =
                OfficialNoticeCenter.selectMatchingNotices(manifest, buickAudience, BASE_NOW_MS);
        assertEquals(2, buickMatches.size());
        assertEquals("20261227-buick-compat", buickMatches.get(0).id());
        assertEquals("20261227-keepalive-tip", buickMatches.get(1).id());

        // Buick owner after upgrading client to 246 (> maxVersionCode 245) -> P0 auto-expires!
        OfficialNoticeCenter.Audience upgradedAudience = new OfficialNoticeCenter.Audience(
                246, buickBrands, buickVersions, Collections.<String>emptySet());
        List<OfficialNoticeCenter.Notice> upgradedMatches =
                OfficialNoticeCenter.selectMatchingNotices(manifest, upgradedAudience, BASE_NOW_MS);
        assertEquals(1, upgradedMatches.size());
        assertEquals("20261227-keepalive-tip", upgradedMatches.get(0).id());
    }

    @Test
    public void readStateFirstInstallProtectionCooldownAndDowngradeProtectionBehaveDeterministically()
            throws Exception {
        EphemeralSigner signer = new EphemeralSigner();
        SharedPreferences prefs = createMemoryPrefs();

        // Simulate fresh install at BASE_NOW_MS (08:00Z):
        // - Historical P1 started at 01:00Z (< 08:00Z) -> silently auto-read!
        // - Active P0 started at 02:00Z -> still counts as unread & eligible for 1 popup!
        // - New P1 started at 09:00Z (> 08:00Z) -> counts as unread!
        OfficialNoticeCenter.ensureFirstInstallBaseline(prefs, BASE_NOW_MS);

        JSONObject oldP1 = makeNotice("20261227-old-p1", 1, "P1",
                "2026-12-27T01:00:00Z", "2027-01-05T00:00:00Z");
        JSONObject activeP0 = makeNotice("20261227-urgent-p0", 1, "P0",
                "2026-12-27T02:00:00Z", "2027-01-05T00:00:00Z");
        JSONObject futureP1 = makeNotice("20261227-new-p1", 1, "P1",
                "2026-12-27T09:00:00Z", "2027-01-05T00:00:00Z");
        JSONObject silentP2 = makeNotice("20261227-tip-p2", 1, "P2",
                "2026-12-27T09:00:00Z", "2027-01-05T00:00:00Z");

        byte[] signedSeq1 = signer.signManifest(makeBaseManifest(
                1, new JSONArray().put(oldP1).put(activeP0).put(futureP1).put(silentP2)));
        long laterMs = Instant.parse("2026-12-27T10:00:00Z").toEpochMilli();
        assertTrue(OfficialNoticeCenter.applyVerifiedRawBytes(
                prefs, signedSeq1, "\"etag-1\"", laterMs, signer.trustedMap));

        // Unsigned empty manifest MUST NOT blank out cached active signed manifest
        byte[] unsignedEmpty = makeBaseManifest(0, new JSONArray())
                .toString().getBytes(StandardCharsets.UTF_8);
        try {
            OfficialNoticeCenter.applyVerifiedRawBytes(
                    prefs, unsignedEmpty, "", laterMs + 1000L, signer.trustedMap);
            fail("Expected unsigned empty manifest to be blocked when signed notices are active");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("拒绝未签名空清单"));
        }

        OfficialNoticeCenter.Manifest cached =
                OfficialNoticeCenter.loadCachedManifest(prefs, signer.trustedMap);
        OfficialNoticeCenter.Audience aud = new OfficialNoticeCenter.Audience(
                245, Collections.singleton("galaxy"),
                Collections.<String, Long>emptyMap(), Collections.<String>emptySet());
        List<OfficialNoticeCenter.Notice> matched =
                OfficialNoticeCenter.selectMatchingNotices(cached, aud, laterMs);
        assertEquals(4, matched.size());

        // Badge count: activeP0 (1) + futureP1 (1) = 2 (oldP1 auto-read, silentP2 badge=false!)
        assertEquals(2, OfficialNoticeCenter.countUnreadBadgeNotices(prefs, matched, laterMs));

        // Combined header bell helper check
        TopHeaderAndCarAudioPolicy.HealthSummary healthy =
                TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                        true, true, false, "吉利银河", false, false, false);
        assertTrue(TopHeaderAndCarAudioPolicy.isCombinedHeaderBellVisible(healthy, 2));
        assertEquals("2", TopHeaderAndCarAudioPolicy.combinedHeaderBadgeText(healthy, 2));

        // Urgent popup suppressed while actionInFlight == true or freeNoticeAlreadySeen == false
        assertNull(OfficialNoticeCenter.selectUrgentPopupNotice(
                prefs, matched, laterMs, false, true, false, false, false));
        assertNull(OfficialNoticeCenter.selectUrgentPopupNotice(
                prefs, matched, laterMs, true, true, false, false, true));

        // Urgent popup allowed when screen is ready and idle
        OfficialNoticeCenter.Notice popup = OfficialNoticeCenter.selectUrgentPopupNotice(
                prefs, matched, laterMs, true, true, false, false, false);
        assertNotNull(popup);
        assertEquals("20261227-urgent-p0", popup.id());

        // Acknowledge popup -> unread badge drops from 2 to 1, and 24h cooldown blocks second popup
        OfficialNoticeCenter.markUrgentPopupAcknowledged(prefs, popup, laterMs);
        assertEquals(1, OfficialNoticeCenter.countUnreadBadgeNotices(prefs, matched, laterMs));
        assertNull(OfficialNoticeCenter.selectUrgentPopupNotice(
                prefs, matched, laterMs + 3600_000L, true, true, false, false, false));

        // Mark all read -> unread badge drops to 0 and top bell hides when health is clean
        OfficialNoticeCenter.markAllNoticesRead(prefs, matched);
        assertEquals(0, OfficialNoticeCenter.countUnreadBadgeNotices(prefs, matched, laterMs));
        assertFalse(TopHeaderAndCarAudioPolicy.isCombinedHeaderBellVisible(healthy, 0));
    }

    private static SharedPreferences createMemoryPrefs() {
        final Map<String, Object> data = new HashMap<String, Object>();
        final SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                SharedPreferences.Editor.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class},
                new InvocationHandler() {
                    private final Map<String, Object> staged = new HashMap<String, Object>();
                    private final Object sentinelRemove = new Object();

                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if (name.startsWith("put") && args != null && args.length == 2) {
                            staged.put((String) args[0], args[1]);
                            return proxy;
                        }
                        if ("remove".equals(name) && args != null && args.length == 1) {
                            staged.put((String) args[0], sentinelRemove);
                            return proxy;
                        }
                        if ("apply".equals(name) || "commit".equals(name)) {
                            for (Map.Entry<String, Object> e : staged.entrySet()) {
                                if (e.getValue() == sentinelRemove || e.getValue() == null) {
                                    data.remove(e.getKey());
                                } else {
                                    data.put(e.getKey(), e.getValue());
                                }
                            }
                            staged.clear();
                            return Boolean.TRUE;
                        }
                        return proxy;
                    }
                });

        return (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if ("edit".equals(name)) return editor;
                        if ("contains".equals(name)) return Boolean.valueOf(data.containsKey(args[0]));
                        if ("getString".equals(name)) {
                            Object v = data.get(args[0]);
                            return v instanceof String ? v : args[1];
                        }
                        if ("getBoolean".equals(name)) {
                            Object v = data.get(args[0]);
                            return v instanceof Boolean ? v : args[1];
                        }
                        if ("getInt".equals(name)) {
                            Object v = data.get(args[0]);
                            return v instanceof Integer ? v : args[1];
                        }
                        if ("getLong".equals(name)) {
                            Object v = data.get(args[0]);
                            return v instanceof Long ? v : args[1];
                        }
                        return null;
                    }
                });
    }
}
