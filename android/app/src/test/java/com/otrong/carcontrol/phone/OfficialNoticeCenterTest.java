package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.ArrayList;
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

    // Exact public signed envelope served by https://otrong.com/notices/active.json (seq=1, kid=50d365f3cdc03364).
    private static final String LIVE_ACTIVE_JSON_SEQ1 =
            "{\n"
            + "  \"kid\": \"50d365f3cdc03364\",\n"
            + "  \"payload\": \"eyJzY2hlbWEiOjEsInR5cGUiOiJub3RpY2UtbWFuaWZlc3QtdjEiLCJzZXEiOjEsImdlbmVyYXRlZEF0IjoiMjAyNi0xMi0zMFQyMzozMzowMFoiLCJub3RpY2VzIjpbeyJpZCI6IjIwMjYxMjMxLWxvY2stc2NyZWVuLWNvbnRyb2wiLCJyZXYiOjEsImxldmVsIjoiUDEiLCJzdGF0dXMiOiJhY3RpdmUiLCJ0aXRsZSI6IumUgeWxj+aOp+i9puW3suaUr+aMge+8jOasoui/juabtOaWsOS9k+mqjCIsInN1bW1hcnkiOiLljp/mnaXpnIDopoHot7PovazlrpjmlrkgQXBwIOeahOWTgeeJjOi9puWei++8jOabtOaWsOWIsOacgOaWsOeJiOWQjuWPr+WwneivlemUgeWxj+aOp+i9pu+8jOepv+aItOiuvuWkh+S5n+WPr+S7peS9v+eUqOS6huOAgiIsImJvZHkiOiLljp/mnaXpnIDopoHot7PovazlrpjmlrkgQXBwIOaJp+ihjOeahOWTgeeJjOi9puWei+eUqOaIt++8muabtOaWsOWPo+iii+i9puaOp+WIsOacgOaWsOeJiOWQju+8jOWNs+WPr+WwneivleWunueOsOmUgeWxj+aOp+i9pu+8jOaJi+eOr+OAgeaJi+ihqOetieepv+aItOiuvuWkh+S5n+WPr+S7peS9v+eUqOS6huOAglxu5aaC6ZyA5pu056iz5a6a55qE6ZSB5bGP6Lez6L2s5pWI5p6c77yM5Y+v5oyJ5a6Y572RIFNoaXp1a3Ug5aKe5by65oyH5Y2X5byA5ZCv5Y+v6YCJ55qEIFNoaXp1a3Ug5aKe5by65qih5byP44CCIiwic3RhcnRzQXQiOiIyMDI2LTEyLTMwVDIzOjMzOjAwWiIsImV4cGlyZXNBdCI6IjIwMjctMDEtMzBUMjM6MzM6MDBaIiwiYmFkZ2UiOnRydWUsIndlYnNpdGVCYW5uZXIiOnRydWUsImFjdGlvbkxhYmVsIjoi5qOA5p+l5pu05pawIiwiYWN0aW9uVXJsIjoicG9ja2V0Oi8vdXBkYXRlcyJ9XX0=\",\n"
            + "  \"signature\": \"MEUCIHXz2x11FQK9KGLrZFGjALddWd75u/IYGSknnM4YzOU7AiEA0fQD4jL+lWoIBTuv8IHJJ4jSroPsu4S09EVcQaPQ0ns=\"\n"
            + "}";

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

    @Test
    public void seqZeroEmptyManifestUsesTwoHourForegroundIntervalWhilePanelOpenRefreshesImmediately()
            throws Exception {
        assertEquals(2L * 60L * 60L * 1000L, OfficialNoticeCenter.FOREGROUND_FETCH_INTERVAL_MS);
        assertEquals(2L * 60L * 60L * 1000L, OfficialNoticeCenter.EMPTY_MANIFEST_FETCH_INTERVAL_MS);
        assertEquals(10L * 60L * 1000L, OfficialNoticeCenter.FAILURE_RETRY_INTERVAL_MS);

        SharedPreferences prefs = createMemoryPrefs();
        EphemeralSigner signer = new EphemeralSigner();
        long t0 = Instant.parse("2026-12-30T23:25:00Z").toEpochMilli();

        // Never synced -> must fetch immediately and auto-refresh on panel open
        assertTrue(OfficialNoticeCenter.shouldFetchInForeground(prefs, t0, false, signer.trustedMap));
        assertTrue(OfficialNoticeCenter.shouldAutoRefreshOnPanelOpen(
                prefs, Collections.<OfficialNoticeCenter.Notice>emptyList(), t0));

        // Cache seq=0 bootstrap empty manifest before an announcement is published
        byte[] seqZeroEmpty = makeBaseManifest(0, new JSONArray())
                .toString().getBytes(StandardCharsets.UTF_8);
        assertTrue(OfficialNoticeCenter.applyVerifiedRawBytes(
                prefs, seqZeroEmpty, "\"etag-0\"", t0, signer.trustedMap));
        assertEquals(OfficialNoticeCenter.EMPTY_MANIFEST_FETCH_INTERVAL_MS,
                OfficialNoticeCenter.effectiveForegroundFetchIntervalMs(prefs, signer.trustedMap));

        // Within 4 minutes: background onResume is throttled, BUT opening the empty notice panel auto-forces fetch!
        long fourMinLater = t0 + 4L * 60L * 1000L;
        assertFalse(OfficialNoticeCenter.shouldFetchInForeground(
                prefs, fourMinLater, false, signer.trustedMap));
        assertTrue(OfficialNoticeCenter.shouldFetchInForeground(
                prefs, fourMinLater, true, signer.trustedMap));
        assertTrue(OfficialNoticeCenter.shouldAutoRefreshOnPanelOpen(
                prefs, Collections.<OfficialNoticeCenter.Notice>emptyList(), fourMinLater));

        // At 30 minutes: background onResume stays throttled (>= 2h), while opening empty panel still auto-fetches!
        long thirtyMinLater = t0 + 30L * 60L * 1000L;
        assertFalse(OfficialNoticeCenter.shouldFetchInForeground(
                prefs, thirtyMinLater, false, signer.trustedMap));
        assertTrue(OfficialNoticeCenter.shouldAutoRefreshOnPanelOpen(
                prefs, Collections.<OfficialNoticeCenter.Notice>emptyList(), thirtyMinLater));

        // At 2 hours: foreground onResume conditional ETag check wakes up
        long twoHoursLater = t0 + 2L * 60L * 60L * 1000L;
        assertTrue(OfficialNoticeCenter.shouldFetchInForeground(
                prefs, twoHoursLater, false, signer.trustedMap));

        // Once seq=1 signed active manifest is cached, foreground throttle remains 2 hours
        JSONObject p1 = makeNotice("20261231-active", 1, "P1",
                "2026-12-30T23:30:00Z", "2027-01-30T23:30:00Z");
        byte[] seqOneSigned = signer.signManifest(makeBaseManifest(1, new JSONArray().put(p1)));
        long t1 = Instant.parse("2026-12-30T23:35:00Z").toEpochMilli();
        assertTrue(OfficialNoticeCenter.applyVerifiedRawBytes(
                prefs, seqOneSigned, "\"etag-1\"", t1, signer.trustedMap));
        assertEquals(OfficialNoticeCenter.FOREGROUND_FETCH_INTERVAL_MS,
                OfficialNoticeCenter.effectiveForegroundFetchIntervalMs(prefs, signer.trustedMap));

        OfficialNoticeCenter.Manifest loaded =
                OfficialNoticeCenter.loadCachedManifest(prefs, signer.trustedMap);
        OfficialNoticeCenter.Audience aud = new OfficialNoticeCenter.Audience(
                267, Collections.singleton("galaxy"),
                Collections.<String, Long>emptyMap(), Collections.<String>emptySet());
        List<OfficialNoticeCenter.Notice> active =
                OfficialNoticeCenter.selectMatchingNotices(loaded, aud, t1 + 10L * 60L * 1000L);
        assertEquals(1, active.size());

        // Fresh & non-empty at +10m -> neither background fetch nor panel auto-fetch needed
        assertFalse(OfficialNoticeCenter.shouldFetchInForeground(
                prefs, t1 + 10L * 60L * 1000L, false, signer.trustedMap));
        assertFalse(OfficialNoticeCenter.shouldAutoRefreshOnPanelOpen(
                prefs, active, t1 + 10L * 60L * 1000L, signer.trustedMap));

        // Still fresh at +30m -> throttled until 2h
        assertFalse(OfficialNoticeCenter.shouldFetchInForeground(
                prefs, t1 + 30L * 60L * 1000L, false, signer.trustedMap));
        assertFalse(OfficialNoticeCenter.shouldAutoRefreshOnPanelOpen(
                prefs, active, t1 + 30L * 60L * 1000L, signer.trustedMap));

        // Expired at +2h -> both foreground conditional ETag fetch and panel-open auto-refresh trigger
        assertTrue(OfficialNoticeCenter.shouldFetchInForeground(
                prefs, t1 + 2L * 60L * 60L * 1000L, false, signer.trustedMap));
        assertTrue(OfficialNoticeCenter.shouldAutoRefreshOnPanelOpen(
                prefs, active, t1 + 2L * 60L * 60L * 1000L, signer.trustedMap));
    }

    @Test
    public void syncFailuresDoNotSwallowExceptionsAndDecoupleUnsyncedFailedAndEmptyPanelStates()
            throws Exception {
        SharedPreferences prefs = createMemoryPrefs();
        List<OfficialNoticeCenter.Notice> noNotices = Collections.emptyList();

        // 1. Initial state before any sync -> UNSYNCED (never claims "当前暂无生效中的官方公告")
        OfficialNoticeCenter.PanelViewModel unsyncedVm =
                OfficialNoticeCenter.buildPanelViewModel(prefs, noNotices, false);
        assertEquals(OfficialNoticeCenter.PanelStateKind.UNSYNCED, unsyncedVm.kind());
        assertEquals("尚未同步官方公告", unsyncedVm.headline());
        assertEquals("上次同步：未同步", unsyncedVm.syncMetaLine());
        assertFalse(unsyncedVm.body().contains("当前暂无生效中的官方公告"));

        OfficialNoticeCenter.PanelViewModel syncingInitialVm =
                OfficialNoticeCenter.buildPanelViewModel(prefs, noNotices, true);
        assertEquals(OfficialNoticeCenter.PanelStateKind.UNSYNCED, syncingInitialVm.kind());
        assertEquals("正在同步官方公告…", syncingInitialVm.headline());

        // 2. Primary times out & mirror returns Cloudflare Pages SPA HTML fallback -> records primary error,
        //    leaves lastSyncMs at 0, and renders FETCH_FAILED instead of "暂无公告".
        long failAtMs = Instant.parse("2026-12-31T00:05:00Z").toEpochMilli(); // 08:05 UTC+8
        OfficialNoticeCenter.SyncResult timeoutRes = OfficialNoticeCenter.syncWithTransport(
                prefs,
                false,
                failAtMs,
                OfficialNoticeCenter.defaultTrustedKeys(),
                new OfficialNoticeCenter.EndpointTransport() {
                    @Override
                    public OfficialNoticeCenter.EndpointResponse get(
                            String urlStr, String ifNoneMatch, boolean bypassCache) throws IOException {
                        if (OfficialNoticeCenter.PRIMARY_MANIFEST_URL.equals(urlStr)) {
                            throw new SocketTimeoutException("connect timed out");
                        }
                        byte[] html = "<!doctype html><html><body>Download</body></html>"
                                .getBytes(StandardCharsets.UTF_8);
                        return new OfficialNoticeCenter.EndpointResponse(
                                200, "text/html; charset=utf-8", "", html);
                    }
                });
        assertFalse(timeoutRes.succeeded());
        assertEquals(OfficialNoticeCenter.SyncOutcomeKind.FAILED, timeoutRes.kind());
        assertEquals("网络连接超时", timeoutRes.errorMessage());
        assertEquals(0L, OfficialNoticeCenter.getLastSyncTimeMs(prefs));
        assertEquals("网络连接超时", OfficialNoticeCenter.getLastSyncError(prefs));

        OfficialNoticeCenter.PanelViewModel failedVm =
                OfficialNoticeCenter.buildPanelViewModel(prefs, noNotices, false);
        assertEquals(OfficialNoticeCenter.PanelStateKind.FETCH_FAILED, failedVm.kind());
        assertEquals("官方公告拉取失败", failedVm.headline());
        assertTrue(failedVm.body().contains("网络连接超时"));
        assertFalse(failedVm.body().contains("当前暂无生效中的官方公告"));
        assertEquals("上次同步：未同步 · 最近尝试：2026-12-31 08:05 (UTC+8)", failedVm.syncMetaLine());
        assertEquals("上次公告同步失败 · 点击刷新重试",
                OfficialNoticeCenter.formatSettingsRowSubtitle(prefs, 0, 0));

        // Failure backoff throttles automatic onResume retries for 10m (panel open still forces immediate retry)
        assertFalse(OfficialNoticeCenter.shouldFetchInForeground(prefs, failAtMs + 60_000L, false));
        assertTrue(OfficialNoticeCenter.shouldFetchInForeground(prefs, failAtMs + 10L * 60_000L, false));

        // 3. Forced refresh truly penetrates cache (bypassCache=true & empty If-None-Match)
        //    and when seq=0 empty manifest genuinely succeeds, transitions to EMPTY_NO_NOTICES with sync time.
        final List<Boolean> capturedBypassFlags = new ArrayList<Boolean>();
        final List<String> capturedEtags = new ArrayList<String>();
        final byte[] validEmptyBytes = makeBaseManifest(0, new JSONArray())
                .toString().getBytes(StandardCharsets.UTF_8);
        prefs.edit().putString(OfficialNoticeCenter.KEY_CACHED_ETAG, "\"stale-etag\"").apply();

        long emptySyncMs = Instant.parse("2026-12-31T00:06:00Z").toEpochMilli(); // 08:06 UTC+8
        OfficialNoticeCenter.SyncResult emptyOk = OfficialNoticeCenter.syncWithTransport(
                prefs,
                true,
                emptySyncMs,
                OfficialNoticeCenter.defaultTrustedKeys(),
                new OfficialNoticeCenter.EndpointTransport() {
                    @Override
                    public OfficialNoticeCenter.EndpointResponse get(
                            String urlStr, String ifNoneMatch, boolean bypassCache) {
                        capturedBypassFlags.add(Boolean.valueOf(bypassCache));
                        capturedEtags.add(ifNoneMatch);
                        return new OfficialNoticeCenter.EndpointResponse(
                                200, "application/json", "\"etag-empty\"", validEmptyBytes);
                    }
                });
        assertTrue(emptyOk.succeeded());
        assertEquals(1, capturedBypassFlags.size());
        assertEquals(Boolean.TRUE, capturedBypassFlags.get(0));
        assertEquals("", capturedEtags.get(0));
        assertEquals("", OfficialNoticeCenter.getLastSyncError(prefs));
        assertEquals(emptySyncMs, OfficialNoticeCenter.getLastSyncTimeMs(prefs));

        OfficialNoticeCenter.PanelViewModel genuineEmptyVm =
                OfficialNoticeCenter.buildPanelViewModel(prefs, noNotices, false);
        assertEquals(OfficialNoticeCenter.PanelStateKind.EMPTY_NO_NOTICES, genuineEmptyVm.kind());
        assertEquals("当前暂无生效中的官方公告", genuineEmptyVm.headline());
        assertTrue(genuineEmptyVm.body().contains("当前暂无生效中的官方公告"));
        assertEquals("上次同步：2026-12-31 08:06 (UTC+8)", genuineEmptyVm.syncMetaLine());
    }

    @Test
    public void verifiesLiveProductionActiveJsonEnvelopeAndDisplaysForGalaxy116InBeijingTime()
            throws Exception {
        SharedPreferences prefs = createMemoryPrefs();
        // Existing user installed on 2026-12-30 before announcement was published
        long installMs = Instant.parse("2026-12-30T02:00:00Z").toEpochMilli();
        OfficialNoticeCenter.ensureFirstInstallBaseline(prefs, installMs);

        // Earlier at 05:25 CST (21:25Z), app had cached bootstrap seq=0 empty manifest
        long prePublishMs = Instant.parse("2026-12-30T21:25:00Z").toEpochMilli();
        byte[] bootstrapEmpty = makeBaseManifest(0, new JSONArray())
                .toString().getBytes(StandardCharsets.UTF_8);
        assertTrue(OfficialNoticeCenter.applyVerifiedRawBytes(
                prefs, bootstrapEmpty, "\"etag-0\"", prePublishMs,
                OfficialNoticeCenter.defaultTrustedKeys()));

        // User checks at 2026-12-31 08:08 CST (2026-12-31T00:08:00Z) on Galaxy 星耀8, formal phone v1.1.6 (vc 267)
        long checkAtMs = Instant.parse("2026-12-31T00:08:00Z").toEpochMilli();
        assertTrue(OfficialNoticeCenter.shouldFetchInForeground(prefs, checkAtMs, false));
        assertTrue(OfficialNoticeCenter.shouldAutoRefreshOnPanelOpen(
                prefs, Collections.<OfficialNoticeCenter.Notice>emptyList(), prePublishMs + 10L * 60_000L));

        final byte[] liveBytes = LIVE_ACTIVE_JSON_SEQ1.getBytes(StandardCharsets.UTF_8);
        OfficialNoticeCenter.SyncResult syncRes = OfficialNoticeCenter.syncWithTransport(
                prefs,
                true,
                checkAtMs,
                OfficialNoticeCenter.defaultTrustedKeys(),
                new OfficialNoticeCenter.EndpointTransport() {
                    @Override
                    public OfficialNoticeCenter.EndpointResponse get(
                            String urlStr, String ifNoneMatch, boolean bypassCache) {
                        return new OfficialNoticeCenter.EndpointResponse(
                                200,
                                "application/json",
                                "\"777186472b25ab5923fae749c542edb8\"",
                                liveBytes);
                    }
                });
        assertTrue(syncRes.succeeded());
        assertEquals(OfficialNoticeCenter.SyncOutcomeKind.UPDATED, syncRes.kind());

        OfficialNoticeCenter.Manifest cached = OfficialNoticeCenter.loadCachedManifest(prefs);
        assertTrue(cached.signed());
        assertEquals(1, cached.seq());
        assertEquals("50d365f3cdc03364", cached.kid());
        assertEquals(1, cached.notices().size());

        OfficialNoticeCenter.Notice lockNotice = cached.notices().get(0);
        assertEquals("20261231-lock-screen-control", lockNotice.id());
        assertEquals(OfficialNoticeCenter.Level.P1, lockNotice.level());
        assertEquals("锁屏控车已支持，欢迎更新体验", lockNotice.title());
        assertEquals("检查更新", lockNotice.actionLabel());
        assertEquals("pocket://updates", lockNotice.actionUrl());
        assertEquals("2026-12-31 07:33", OfficialNoticeCenter.formatBeijingTime(lockNotice.startsAtMs()));
        assertEquals("2027-01-31 07:33", OfficialNoticeCenter.formatBeijingTime(lockNotice.expiresAtMs()));

        OfficialNoticeCenter.Audience galaxy116 = new OfficialNoticeCenter.Audience(
                267,
                Collections.singleton("galaxy"),
                Collections.singletonMap("galaxy", Long.valueOf(20000L)),
                Collections.singleton("vela"));
        List<OfficialNoticeCenter.Notice> matched =
                OfficialNoticeCenter.selectMatchingNotices(cached, galaxy116, checkAtMs);
        assertEquals(1, matched.size());
        assertEquals(1, OfficialNoticeCenter.countUnreadBadgeNotices(prefs, matched, checkAtMs));
        assertEquals("1 条未读公告 · 点击查看",
                OfficialNoticeCenter.formatSettingsRowSubtitle(prefs, matched.size(), 1));

        OfficialNoticeCenter.PanelViewModel activeVm =
                OfficialNoticeCenter.buildPanelViewModel(prefs, matched, false);
        assertEquals(OfficialNoticeCenter.PanelStateKind.HAS_NOTICES, activeVm.kind());
        assertEquals("上次同步：2026-12-31 08:08 (UTC+8)", activeVm.syncMetaLine());
        assertFalse(OfficialNoticeCenter.shouldAutoRefreshOnPanelOpen(
                prefs, matched, checkAtMs + 30L * 60L * 1000L));
        assertTrue(OfficialNoticeCenter.shouldAutoRefreshOnPanelOpen(
                prefs, matched, checkAtMs + 2L * 60L * 60L * 1000L));

        // Conditional foreground refresh after 2h sends If-None-Match and completes on HTTP 304 (0-byte body, no mirror hit)
        final List<String> conditionalUrls = new ArrayList<String>();
        final List<String> conditionalIfNoneMatch = new ArrayList<String>();
        long recheckAt2hMs = checkAtMs + 2L * 60L * 60L * 1000L;
        OfficialNoticeCenter.SyncResult notModifiedRes = OfficialNoticeCenter.syncWithTransport(
                prefs,
                false,
                recheckAt2hMs,
                OfficialNoticeCenter.defaultTrustedKeys(),
                new OfficialNoticeCenter.EndpointTransport() {
                    @Override
                    public OfficialNoticeCenter.EndpointResponse get(
                            String urlStr, String ifNoneMatch, boolean bypassCache) {
                        conditionalUrls.add(urlStr);
                        conditionalIfNoneMatch.add(ifNoneMatch);
                        assertFalse(bypassCache);
                        return new OfficialNoticeCenter.EndpointResponse(
                                304, "", "\"777186472b25ab5923fae749c542edb8\"", new byte[0]);
                    }
                });
        assertTrue(notModifiedRes.succeeded());
        assertEquals(OfficialNoticeCenter.SyncOutcomeKind.NOT_MODIFIED, notModifiedRes.kind());
        assertEquals(1, conditionalUrls.size());
        assertEquals(OfficialNoticeCenter.PRIMARY_MANIFEST_URL, conditionalUrls.get(0));
        assertEquals("\"777186472b25ab5923fae749c542edb8\"", conditionalIfNoneMatch.get(0));
        assertEquals(recheckAt2hMs, OfficialNoticeCenter.getLastSyncTimeMs(prefs));

        // If a subsequent refresh fails offline, cached seq=1 notice stays visible and meta surfaces both error & last sync!
        long offlineTryMs = Instant.parse("2026-12-31T03:15:00Z").toEpochMilli();
        OfficialNoticeCenter.SyncResult offlineFail = OfficialNoticeCenter.syncWithTransport(
                prefs,
                true,
                offlineTryMs,
                OfficialNoticeCenter.defaultTrustedKeys(),
                new OfficialNoticeCenter.EndpointTransport() {
                    @Override
                    public OfficialNoticeCenter.EndpointResponse get(
                            String urlStr, String ifNoneMatch, boolean bypassCache) throws IOException {
                        throw new UnknownHostException("Unable to resolve host");
                    }
                });
        assertFalse(offlineFail.succeeded());
        assertEquals(recheckAt2hMs, OfficialNoticeCenter.getLastSyncTimeMs(prefs));
        OfficialNoticeCenter.PanelViewModel cachedWithErrVm =
                OfficialNoticeCenter.buildPanelViewModel(prefs, matched, false);
        assertEquals(OfficialNoticeCenter.PanelStateKind.HAS_NOTICES, cachedWithErrVm.kind());
        assertTrue(cachedWithErrVm.syncMetaLine().contains("最近刷新失败（无法解析服务器地址，请检查网络）"));
        assertTrue(cachedWithErrVm.syncMetaLine().contains("上次同步：2026-12-31 10:08 (UTC+8)"));
    }

    @Test
    public void mainActivityNoticeSheetEnforcesInPlaceRefreshAutoFetchAndViewModelBinding()
            throws Exception {
        File mainFile = locateMainActivitySource();
        String src = new String(Files.readAllBytes(mainFile.toPath()), StandardCharsets.UTF_8);
        int start = src.indexOf("private void showOfficialNoticesSheet()");
        int end = src.indexOf("private void executeOfficialNoticeAction(", start);
        assertTrue("showOfficialNoticesSheet block must exist", start > 0 && end > start);
        String block = src.substring(start, end);

        assertTrue("Sheet must bind OfficialNoticeCenter.buildPanelViewModel",
                block.contains("OfficialNoticeCenter.buildPanelViewModel("));
        assertTrue("Neutral button must not auto-dismiss dialog on click",
                block.contains(".setNeutralButton(\"刷新\", null)")
                        && block.contains("getButton(AlertDialog.BUTTON_NEUTRAL)")
                        && block.contains("refreshBtn.setOnClickListener("));
        assertTrue("Opening sheet must auto-trigger forced refresh when empty or expired",
                block.contains("OfficialNoticeCenter.shouldAutoRefreshOnPanelOpen(")
                        && block.contains("OfficialNoticeCenter.fetchInForeground(noticePrefs, true,"));
        assertTrue("Sync completion must redraw open sheet in-place",
                block.contains("holder[0].isShowing()") && block.contains("render.run()"));
    }

    private static File locateMainActivitySource() {
        String rel = "src/main/java/com/otrong/carcontrol/phone/MainActivity.java";
        File[] candidates = new File[]{
                new File(rel),
                new File("app/" + rel),
                new File("android/app/" + rel)
        };
        for (int i = 0; i < candidates.length; i++) {
            if (candidates[i].isFile()) return candidates[i];
        }
        throw new AssertionError("Cannot locate MainActivity.java from working dir: "
                + new File(".").getAbsolutePath());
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
