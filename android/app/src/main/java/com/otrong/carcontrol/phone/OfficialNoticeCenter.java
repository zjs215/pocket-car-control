package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;

/**
 * Cryptographically verified, zero-polling official notice center (`notice-manifest-v1`).
 *
 * <ul>
 *   <li>Accepts non-empty announcements strictly inside EC P-256 {@code SHA256withECDSA} envelopes
 *       signed by the unified repository key ({@code kid=50d365f3cdc03364});</li>
 *   <li>Enforces audience scoping (garage brands, installed official app version, client versionCode,
 *       wear platform), {@code P0/P1/P2} severity tiers, {@code id + rev} read/dismiss tracking,
 *       first-install historical {@code P1/P2} auto-read, 24h urgent popup cooldown, and strict
 *       {@code actionUrl} domain/route whitelisting;</li>
 *   <li>Fetches opportunistically only in foreground ({@code >= 2h} interval with {@code ETag} 304,
 *       with {@code 10m} backoff after sync error and immediate on-demand refresh when opening the
 *       notice panel while empty or expired), with zero background alarms, services, or push.</li>
 * </ul>
 */
final class OfficialNoticeCenter {

    static final String MANIFEST_TYPE = "notice-manifest-v1";
    static final int MANIFEST_SCHEMA = 1;
    static final int MAX_MANIFEST_BYTES = 64 * 1024;
    static final int MAX_NOTICES = 32;
    static final long MAX_NOTICE_DURATION_MS = 90L * 24L * 60L * 60L * 1000L;
    static final long FOREGROUND_FETCH_INTERVAL_MS = 2L * 60L * 60L * 1000L;
    static final long EMPTY_MANIFEST_FETCH_INTERVAL_MS = 2L * 60L * 60L * 1000L;
    static final long FAILURE_RETRY_INTERVAL_MS = 10L * 60L * 1000L;
    static final long URGENT_POPUP_COOLDOWN_MS = 24L * 60L * 60L * 1000L;

    static final String PRIMARY_MANIFEST_URL = "https://otrong.com/notices/active.json";
    static final String MIRROR_MANIFEST_URL = "https://car.otrong.com/notices/active.json";

    static final String KEY_CACHED_ENVELOPE = "official_notices.cached_json_v1";
    static final String KEY_CACHED_ETAG = "official_notices.etag_v1";
    static final String KEY_LAST_FETCH_MS = "official_notices.last_fetch_ms_v1";
    static final String KEY_LAST_ERROR = "official_notices.last_error_v1";
    static final String KEY_LAST_ERROR_MS = "official_notices.last_error_ms_v1";
    static final String KEY_FIRST_SEEN_MS = "official_notices.first_seen_ms_v1";
    static final String KEY_LAST_POPUP_MS = "official_notices.last_popup_ms_v1";
    static final String KEY_USER_STATES = "official_notices.user_states_v1";

    // Unified long-term signing key (kid 50d365f3cdc03364).
    private static final String UNIFIED_PUBLIC_KEY_SPKI =
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEzyS2RH57vhtDdOAenxT0i+3PCY2TDMJwmww2JNePHmmZSxiJK7VBMzVW7pjoQxffRSiNiYtNSvSYpdoiKlMjOw==";

    private static final Map<String, PublicKey> DEFAULT_TRUSTED_KEYS;
    private static final Set<String> ALLOWED_APP_ROUTES = Set.of(
            "pocket://brand-center",
            "pocket://settings",
            "pocket://updates",
            "pocket://feedback",
            "pocket://keepalive",
            "pocket://notices");
    private static final Set<String> ALLOWED_HTTPS_HOSTS = Set.of(
            "otrong.com",
            "car.otrong.com",
            "pan.quark.cn");
    private static final Set<String> ALLOWED_WEAR_PLATFORMS = Set.of(
            "wear_os",
            "vela",
            "vivo",
            "zepp",
            "huawei_lite",
            "huawei_stage");

    static {
        try {
            byte[] der = Base64.getDecoder().decode(UNIFIED_PUBLIC_KEY_SPKI);
            String kid = BrandPackStore.keyId(der);
            PublicKey pub = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der));
            DEFAULT_TRUSTED_KEYS = Map.of(kid, pub);
        } catch (GeneralSecurityException impossible) {
            throw new ExceptionInInitializerError(impossible);
        }
    }

    enum Level {
        P0(0, "紧急公告"),
        P1(1, "重要通知"),
        P2(2, "使用贴士");

        final int rank;
        final String badgeLabel;

        Level(int rank, String badgeLabel) {
            this.rank = rank;
            this.badgeLabel = badgeLabel;
        }

        static Level parse(String raw) throws IOException {
            if ("P0".equals(raw)) return P0;
            if ("P1".equals(raw)) return P1;
            if ("P2".equals(raw)) return P2;
            throw new IOException("不支持的公告级别: " + raw);
        }
    }

    enum Status {
        ACTIVE,
        REVOKED;

        static Status parse(String raw) throws IOException {
            if (raw == null || raw.isEmpty() || "active".equals(raw)) return ACTIVE;
            if ("revoked".equals(raw)) return REVOKED;
            throw new IOException("不支持的公告状态: " + raw);
        }
    }

    record Notice(
            String id,
            int rev,
            Level level,
            Status status,
            String title,
            String summary,
            String body,
            long startsAtMs,
            long expiresAtMs,
            int minVersionCode,
            int maxVersionCode,
            List<String> brands,
            long minOfficialVersion,
            long maxOfficialVersion,
            List<String> wearPlatforms,
            boolean badge,
            boolean reNotifyOnUpdate,
            String actionLabel,
            String actionUrl) {

        boolean isActiveAt(long nowMs) {
            return status == Status.ACTIVE && nowMs >= startsAtMs && nowMs < expiresAtMs;
        }
    }

    record Manifest(
            int schema,
            int seq,
            long generatedAtMs,
            boolean signed,
            String kid,
            List<Notice> notices) {

        static final Manifest EMPTY = new Manifest(
                MANIFEST_SCHEMA, 0, 0L, false, "", Collections.emptyList());
    }

    record Audience(
            int appVersionCode,
            Set<String> boundBrandIds,
            Map<String, Long> installedOfficialVersions,
            Set<String> activeWearPlatforms) {

        Audience {
            boundBrandIds = normalizeLowerSet(boundBrandIds);
            activeWearPlatforms = normalizeLowerSet(activeWearPlatforms);
            Map<String, Long> normVersions = new LinkedHashMap<>();
            if (installedOfficialVersions != null) {
                for (Map.Entry<String, Long> entry : installedOfficialVersions.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        normVersions.put(entry.getKey().trim().toLowerCase(Locale.ROOT), entry.getValue());
                    }
                }
            }
            installedOfficialVersions = Collections.unmodifiableMap(normVersions);
        }

        private static Set<String> normalizeLowerSet(Set<String> raw) {
            if (raw == null || raw.isEmpty()) return Collections.emptySet();
            Set<String> out = new LinkedHashSet<>();
            for (String item : raw) {
                if (item != null && !item.trim().isEmpty()) {
                    out.add(item.trim().toLowerCase(Locale.ROOT));
                }
            }
            return Collections.unmodifiableSet(out);
        }
    }

    record NoticeState(int readRev, int dismissedPopupRev, int dismissedBannerRev) {
        static final NoticeState EMPTY = new NoticeState(0, 0, 0);
    }

    enum SyncOutcomeKind {
        UPDATED,
        NOT_MODIFIED,
        SKIPPED_THROTTLED,
        FAILED
    }

    record SyncResult(SyncOutcomeKind kind, long syncTimeMs, String errorMessage) {
        boolean succeeded() {
            return kind == SyncOutcomeKind.UPDATED || kind == SyncOutcomeKind.NOT_MODIFIED;
        }
    }

    interface SyncCallback {
        void onSyncFinished(SyncResult result);
    }

    record EndpointResponse(int statusCode, String contentType, String etag, byte[] body) {}

    interface EndpointTransport {
        EndpointResponse get(String urlStr, String ifNoneMatch, boolean bypassCache) throws IOException;
    }

    enum PanelStateKind {
        HAS_NOTICES,
        UNSYNCED,
        FETCH_FAILED,
        EMPTY_NO_NOTICES
    }

    record PanelViewModel(
            PanelStateKind kind,
            String headline,
            String body,
            String syncMetaLine) {}

    private static final class HtmlFallbackException extends IOException {
        HtmlFallbackException(String message) {
            super(message);
        }
    }

    private static final EndpointTransport HTTPS_TRANSPORT = OfficialNoticeCenter::httpsGet;
    private static final Object SYNC_LOCK = new Object();
    private static boolean syncWorkerRunning = false;
    private static boolean currentRunForced = false;
    private static boolean pendingForceFollowup = false;
    private static final List<SyncCallback> pendingCallbacks = new ArrayList<>();

    private OfficialNoticeCenter() {}

    static Map<String, PublicKey> defaultTrustedKeys() {
        return DEFAULT_TRUSTED_KEYS;
    }

    static boolean isAllowedActionUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isEmpty()) return true;
        if (rawUrl.length() > 256 || hasSingleLineControlChar(rawUrl)) return false;
        if (ALLOWED_APP_ROUTES.contains(rawUrl)) return true;
        final URI uri;
        try {
            uri = new URI(rawUrl);
        } catch (URISyntaxException invalid) {
            return false;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) return false;
        if (uri.getRawUserInfo() != null || uri.getPort() != -1) return false;
        String host = uri.getHost();
        if (host == null) return false;
        String lowerHost = host.toLowerCase(Locale.ROOT);
        if (!ALLOWED_HTTPS_HOSTS.contains(lowerHost)) return false;
        if ("pan.quark.cn".equals(lowerHost)) {
            String path = uri.getRawPath();
            return path != null && path.startsWith("/s/");
        }
        return true;
    }

    static Manifest parseVerifiedManifestBytes(byte[] bytes) throws IOException {
        return parseVerifiedManifestBytes(bytes, DEFAULT_TRUSTED_KEYS);
    }

    static Manifest parseVerifiedManifestBytes(
            byte[] bytes,
            Map<String, PublicKey> trustedKeys) throws IOException {
        if (bytes == null || bytes.length == 0) {
            throw new IOException("公告清单为空");
        }
        if (bytes.length > MAX_MANIFEST_BYTES) {
            throw new IOException("公告清单超过大小限制");
        }
        final JSONObject outer;
        try {
            outer = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        } catch (JSONException invalid) {
            throw new IOException("公告清单 JSON 格式无效", invalid);
        }

        boolean hasEnvelopeKey = outer.has("payload") || outer.has("signature") || outer.has("kid");
        if (!hasEnvelopeKey) {
            return parseInnerManifest(outer, false, "");
        }

        Iterator<String> keys = outer.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (!"kid".equals(key) && !"payload".equals(key) && !"signature".equals(key)) {
                throw new IOException("公告签名信封包含未知字段: " + key);
            }
        }
        String kid = outer.optString("kid", "");
        String encodedPayload = outer.optString("payload", "");
        String encodedSig = outer.optString("signature", "");
        if (!kid.matches("[0-9a-f]{16}") || encodedPayload.isEmpty() || encodedSig.isEmpty()) {
            throw new IOException("公告签名信封字段不完整");
        }
        PublicKey pinnedKey = trustedKeys == null ? null : trustedKeys.get(kid);
        if (pinnedKey == null) {
            throw new IOException("不受信任的公告签名密钥: " + kid);
        }
        final byte[] payloadBytes;
        final byte[] sigBytes;
        try {
            payloadBytes = Base64.getDecoder().decode(encodedPayload);
            sigBytes = Base64.getDecoder().decode(encodedSig);
        } catch (IllegalArgumentException badBase64) {
            throw new IOException("公告签名编码无效", badBase64);
        }
        if (payloadBytes.length == 0 || !verifyEcdsaSha256(pinnedKey, payloadBytes, sigBytes)) {
            throw new IOException("公告签名校验失败");
        }
        try {
            JSONObject inner = new JSONObject(new String(payloadBytes, StandardCharsets.UTF_8));
            return parseInnerManifest(inner, true, kid);
        } catch (JSONException invalid) {
            throw new IOException("公告载荷 JSON 格式无效", invalid);
        }
    }

    private static Manifest parseInnerManifest(
            JSONObject obj,
            boolean signed,
            String kid) throws IOException {
        if (obj.optInt("schema", -1) != MANIFEST_SCHEMA) {
            throw new IOException("不支持的公告清单 schema");
        }
        if (!MANIFEST_TYPE.equals(obj.optString("type", ""))) {
            throw new IOException("公告清单类型不匹配");
        }
        int seq = obj.optInt("seq", -1);
        if (seq < (signed ? 1 : 0)) {
            throw new IOException("无效的公告清单序号 seq");
        }
        long generatedAtMs = parseIsoTimestampMs(obj.optString("generatedAt", ""), "generatedAt");
        JSONArray array = obj.optJSONArray("notices");
        if (array == null || array.length() > MAX_NOTICES) {
            throw new IOException("公告列表格式无效或超出上限");
        }
        if (!signed && array.length() > 0) {
            throw new IOException("非空官方公告必须经过离线签名");
        }
        List<Notice> notices = new ArrayList<>(array.length());
        Set<String> seenIds = new HashSet<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) throw new IOException("公告条目格式无效");
            Notice notice = parseNoticeItem(item);
            if (!seenIds.add(notice.id())) {
                throw new IOException("重复的公告 ID: " + notice.id());
            }
            notices.add(notice);
        }
        return new Manifest(MANIFEST_SCHEMA, seq, generatedAtMs, signed, kid,
                Collections.unmodifiableList(notices));
    }

    private static Notice parseNoticeItem(JSONObject item) throws IOException {
        String id = item.optString("id", "");
        if (!id.matches("[a-z0-9][a-z0-9._-]{2,63}")) {
            throw new IOException("无效的公告 ID: " + id);
        }
        int rev = item.optInt("rev", 0);
        if (rev < 1 || rev > 1_000_000) {
            throw new IOException("无效的公告修订号 rev: " + id);
        }
        Level level = Level.parse(item.optString("level", ""));
        Status status = Status.parse(item.optString("status", "active"));
        String title = requireBoundedText(item, "title", 60, false);
        String summary = requireBoundedText(item, "summary", 160, false);
        String body = requireBoundedText(item, "body", 1200, true);
        long startsAtMs = parseIsoTimestampMs(item.optString("startsAt", ""), "startsAt");
        long expiresAtMs = parseIsoTimestampMs(item.optString("expiresAt", ""), "expiresAt");
        if (expiresAtMs <= startsAtMs || (expiresAtMs - startsAtMs) > MAX_NOTICE_DURATION_MS) {
            throw new IOException("公告有效期超出安全范围: " + id);
        }
        int minVersionCode = optionalPositiveInt(item, "minVersionCode");
        int maxVersionCode = optionalPositiveInt(item, "maxVersionCode");
        if (minVersionCode > 0 && maxVersionCode > 0 && maxVersionCode < minVersionCode) {
            throw new IOException("公告客户端版本区间无效: " + id);
        }
        long minOfficialVersion = optionalPositiveLong(item, "minOfficialVersion");
        long maxOfficialVersion = optionalPositiveLong(item, "maxOfficialVersion");
        if (minOfficialVersion > 0L && maxOfficialVersion > 0L && maxOfficialVersion < minOfficialVersion) {
            throw new IOException("公告官方应用版本区间无效: " + id);
        }
        List<String> brands = parseOptionalStringList(item, "brands", 32, "[a-z0-9][a-z0-9_-]{0,23}");
        List<String> wearPlatforms = parseOptionalStringList(item, "wearPlatforms", 8, "[a-z0-9_]{2,20}");
        for (String wp : wearPlatforms) {
            if (!ALLOWED_WEAR_PLATFORMS.contains(wp)) {
                throw new IOException("不支持的穿戴平台过滤项: " + wp);
            }
        }
        boolean defaultBadge = level != Level.P2;
        boolean badge = item.has("badge") ? requireBoolean(item, "badge") : defaultBadge;
        boolean reNotify = item.has("reNotifyOnUpdate") && requireBoolean(item, "reNotifyOnUpdate");
        String actionLabel = item.has("actionLabel")
                ? optionalBoundedText(item, "actionLabel", 20)
                : "";
        String actionUrl = item.has("actionUrl")
                ? optionalBoundedText(item, "actionUrl", 256)
                : "";
        if (!isAllowedActionUrl(actionUrl)) {
            throw new IOException("公告跳转链接不在安全白名单内: " + id);
        }
        return new Notice(id, rev, level, status, title, summary, body, startsAtMs, expiresAtMs,
                minVersionCode, maxVersionCode, brands, minOfficialVersion, maxOfficialVersion,
                wearPlatforms, badge, reNotify, actionLabel, actionUrl);
    }

    static boolean matchesAudience(Notice notice, Audience audience, long nowMs) {
        if (notice == null || audience == null || !notice.isActiveAt(nowMs)) {
            return false;
        }
        if (notice.minVersionCode() > 0 && audience.appVersionCode() < notice.minVersionCode()) {
            return false;
        }
        if (notice.maxVersionCode() > 0 && audience.appVersionCode() > notice.maxVersionCode()) {
            return false;
        }
        if (!notice.brands().isEmpty()) {
            boolean brandMatched = false;
            for (String targetBrand : notice.brands()) {
                if (!audience.boundBrandIds().contains(targetBrand)) continue;
                if (notice.minOfficialVersion() > 0L || notice.maxOfficialVersion() > 0L) {
                    Long installedVer = audience.installedOfficialVersions().get(targetBrand);
                    if (installedVer == null || installedVer <= 0L) continue;
                    if (notice.minOfficialVersion() > 0L && installedVer < notice.minOfficialVersion()) continue;
                    if (notice.maxOfficialVersion() > 0L && installedVer > notice.maxOfficialVersion()) continue;
                }
                brandMatched = true;
                break;
            }
            if (!brandMatched) return false;
        }
        if (!notice.wearPlatforms().isEmpty()) {
            boolean wearMatched = false;
            for (String wp : notice.wearPlatforms()) {
                if (audience.activeWearPlatforms().contains(wp)) {
                    wearMatched = true;
                    break;
                }
            }
            if (!wearMatched) return false;
        }
        return true;
    }

    static List<Notice> selectMatchingNotices(Manifest manifest, Audience audience, long nowMs) {
        if (manifest == null || manifest.notices().isEmpty() || audience == null) {
            return Collections.emptyList();
        }
        List<Notice> out = new ArrayList<>();
        for (Notice notice : manifest.notices()) {
            if (matchesAudience(notice, audience, nowMs)) {
                out.add(notice);
            }
        }
        out.sort(Comparator
                .comparingInt((Notice n) -> n.level().rank)
                .thenComparing(Comparator.comparingLong(Notice::startsAtMs).reversed()));
        return Collections.unmodifiableList(out);
    }

    static long ensureFirstInstallBaseline(SharedPreferences prefs, long nowMs) {
        if (prefs == null) return nowMs;
        long existing = prefs.getLong(KEY_FIRST_SEEN_MS, 0L);
        if (existing > 0L) return existing;
        long baseline = Math.max(1L, nowMs);
        prefs.edit().putLong(KEY_FIRST_SEEN_MS, baseline).apply();
        return baseline;
    }

    static boolean isNoticeUnread(
            SharedPreferences prefs,
            Notice notice,
            long firstSeenMs) {
        if (notice == null) return false;
        Map<String, NoticeState> states = loadUserStates(prefs);
        NoticeState state = states.get(notice.id());
        if (state != null && state.readRev() >= notice.rev()) {
            return false;
        }
        // Fresh-install anti-spam rule: pre-existing P1/P2 historical notices are silently treated as read.
        if (state == null && notice.level() != Level.P0 && firstSeenMs > 0L
                && notice.startsAtMs() < firstSeenMs) {
            return false;
        }
        return true;
    }

    static int countUnreadBadgeNotices(
            SharedPreferences prefs,
            List<Notice> activeMatchingNotices,
            long nowMs) {
        if (activeMatchingNotices == null || activeMatchingNotices.isEmpty()) return 0;
        long firstSeenMs = ensureFirstInstallBaseline(prefs, nowMs);
        int count = 0;
        for (Notice notice : activeMatchingNotices) {
            if (notice.badge() && isNoticeUnread(prefs, notice, firstSeenMs)) {
                count++;
            }
        }
        return count;
    }

    static Notice selectActiveCockpitBannerNotice(
            SharedPreferences prefs,
            List<Notice> activeMatchingNotices) {
        if (activeMatchingNotices == null || activeMatchingNotices.isEmpty()) return null;
        Map<String, NoticeState> states = loadUserStates(prefs);
        for (Notice notice : activeMatchingNotices) {
            if (notice.level() != Level.P0) continue;
            NoticeState state = states.getOrDefault(notice.id(), NoticeState.EMPTY);
            if (state.dismissedBannerRev() < notice.rev()) {
                return notice;
            }
        }
        return null;
    }

    static Notice selectUrgentPopupNotice(
            SharedPreferences prefs,
            List<Notice> activeMatchingNotices,
            long nowMs,
            boolean freeNoticeAlreadySeen,
            boolean controlScreenReady,
            boolean otherDialogShowing,
            boolean coveredByOverlay,
            boolean actionInFlight) {
        if (!freeNoticeAlreadySeen
                || !controlScreenReady
                || otherDialogShowing
                || coveredByOverlay
                || actionInFlight
                || activeMatchingNotices == null
                || activeMatchingNotices.isEmpty()) {
            return null;
        }
        long lastPopupMs = prefs == null ? 0L : prefs.getLong(KEY_LAST_POPUP_MS, 0L);
        if (lastPopupMs > 0L && (nowMs - lastPopupMs) < URGENT_POPUP_COOLDOWN_MS) {
            return null;
        }
        Map<String, NoticeState> states = loadUserStates(prefs);
        for (Notice notice : activeMatchingNotices) {
            if (notice.level() != Level.P0) continue;
            NoticeState state = states.getOrDefault(notice.id(), NoticeState.EMPTY);
            if (state.dismissedPopupRev() == 0
                    || (notice.reNotifyOnUpdate() && state.dismissedPopupRev() < notice.rev())) {
                return notice;
            }
        }
        return null;
    }

    static void markNoticeRead(SharedPreferences prefs, Notice notice) {
        if (prefs == null || notice == null) return;
        Map<String, NoticeState> states = loadUserStates(prefs);
        NoticeState cur = states.getOrDefault(notice.id(), NoticeState.EMPTY);
        states.put(notice.id(), new NoticeState(
                Math.max(cur.readRev(), notice.rev()),
                cur.dismissedPopupRev(),
                cur.dismissedBannerRev()));
        saveUserStates(prefs, states);
    }

    static void markAllNoticesRead(SharedPreferences prefs, List<Notice> notices) {
        if (prefs == null || notices == null || notices.isEmpty()) return;
        Map<String, NoticeState> states = loadUserStates(prefs);
        for (Notice notice : notices) {
            NoticeState cur = states.getOrDefault(notice.id(), NoticeState.EMPTY);
            states.put(notice.id(), new NoticeState(
                    Math.max(cur.readRev(), notice.rev()),
                    cur.dismissedPopupRev(),
                    cur.dismissedBannerRev()));
        }
        saveUserStates(prefs, states);
    }

    static void markUrgentPopupAcknowledged(
            SharedPreferences prefs,
            Notice notice,
            long nowMs) {
        if (prefs == null || notice == null) return;
        Map<String, NoticeState> states = loadUserStates(prefs);
        NoticeState cur = states.getOrDefault(notice.id(), NoticeState.EMPTY);
        states.put(notice.id(), new NoticeState(
                Math.max(cur.readRev(), notice.rev()),
                Math.max(cur.dismissedPopupRev(), notice.rev()),
                cur.dismissedBannerRev()));
        saveUserStates(prefs, states);
        prefs.edit().putLong(KEY_LAST_POPUP_MS, nowMs).apply();
    }

    static void dismissCockpitBanner(SharedPreferences prefs, Notice notice) {
        if (prefs == null || notice == null) return;
        Map<String, NoticeState> states = loadUserStates(prefs);
        NoticeState cur = states.getOrDefault(notice.id(), NoticeState.EMPTY);
        states.put(notice.id(), new NoticeState(
                Math.max(cur.readRev(), notice.rev()),
                cur.dismissedPopupRev(),
                Math.max(cur.dismissedBannerRev(), notice.rev())));
        saveUserStates(prefs, states);
    }

    static Manifest loadCachedManifest(
            SharedPreferences prefs,
            Map<String, PublicKey> trustedKeys) {
        if (prefs == null) return Manifest.EMPTY;
        String raw = prefs.getString(KEY_CACHED_ENVELOPE, "");
        if (raw == null || raw.isEmpty()) return Manifest.EMPTY;
        try {
            return parseVerifiedManifestBytes(raw.getBytes(StandardCharsets.UTF_8), trustedKeys);
        } catch (IOException corrupted) {
            return Manifest.EMPTY;
        }
    }

    static Manifest loadCachedManifest(SharedPreferences prefs) {
        return loadCachedManifest(prefs, DEFAULT_TRUSTED_KEYS);
    }

    static long getLastSyncTimeMs(SharedPreferences prefs) {
        if (prefs == null) return 0L;
        return Math.max(0L, prefs.getLong(KEY_LAST_FETCH_MS, 0L));
    }

    static String getLastSyncError(SharedPreferences prefs) {
        if (prefs == null) return "";
        return sanitizeErrorReason(prefs.getString(KEY_LAST_ERROR, ""));
    }

    static long getLastSyncErrorTimeMs(SharedPreferences prefs) {
        if (prefs == null) return 0L;
        return Math.max(0L, prefs.getLong(KEY_LAST_ERROR_MS, 0L));
    }

    static void recordNotModified(SharedPreferences prefs, long nowMs) {
        if (prefs == null) return;
        prefs.edit()
                .putLong(KEY_LAST_FETCH_MS, Math.max(1L, nowMs))
                .remove(KEY_LAST_ERROR)
                .remove(KEY_LAST_ERROR_MS)
                .apply();
    }

    static void recordFetchFailure(SharedPreferences prefs, String reason, long nowMs) {
        if (prefs == null) return;
        String sanitized = sanitizeErrorReason(reason);
        if (sanitized.isEmpty()) {
            sanitized = "网络请求失败";
        }
        prefs.edit()
                .putString(KEY_LAST_ERROR, sanitized)
                .putLong(KEY_LAST_ERROR_MS, Math.max(1L, nowMs))
                .apply();
    }

    static boolean applyVerifiedRawBytes(
            SharedPreferences prefs,
            byte[] rawBytes,
            String etag,
            long nowMs,
            Map<String, PublicKey> trustedKeys) throws IOException {
        if (prefs == null) return false;
        Manifest incoming = parseVerifiedManifestBytes(rawBytes, trustedKeys);
        Manifest cached = loadCachedManifest(prefs, trustedKeys);
        boolean cachedHasActiveSigned = cached.signed()
                && cached.notices().stream().anyMatch(n -> n.isActiveAt(nowMs));
        if (cachedHasActiveSigned) {
            if (!incoming.signed()) {
                throw new IOException("拒绝未签名空清单覆盖本地生效中的已签名公告");
            }
            if (incoming.seq() < cached.seq()) {
                throw new IOException("拒绝旧序号公告清单回滚");
            }
        } else if (cached.signed() && incoming.signed() && incoming.seq() < cached.seq()) {
            throw new IOException("拒绝旧序号公告清单回滚");
        }
        ensureFirstInstallBaseline(prefs, nowMs);
        SharedPreferences.Editor editor = prefs.edit()
                .putString(KEY_CACHED_ENVELOPE, new String(rawBytes, StandardCharsets.UTF_8))
                .putLong(KEY_LAST_FETCH_MS, Math.max(1L, nowMs))
                .remove(KEY_LAST_ERROR)
                .remove(KEY_LAST_ERROR_MS);
        if (etag != null && !etag.isEmpty()) {
            editor.putString(KEY_CACHED_ETAG, etag);
        } else {
            editor.remove(KEY_CACHED_ETAG);
        }
        editor.apply();
        return true;
    }

    static long effectiveForegroundFetchIntervalMs(SharedPreferences prefs) {
        return effectiveForegroundFetchIntervalMs(prefs, DEFAULT_TRUSTED_KEYS);
    }

    static long effectiveForegroundFetchIntervalMs(
            SharedPreferences prefs,
            Map<String, PublicKey> trustedKeys) {
        if (prefs == null) return FOREGROUND_FETCH_INTERVAL_MS;
        if (!getLastSyncError(prefs).isEmpty()) {
            return FAILURE_RETRY_INTERVAL_MS;
        }
        Manifest cached = loadCachedManifest(prefs, trustedKeys);
        if (!cached.signed() || cached.seq() <= 0 || cached.notices().isEmpty()) {
            return EMPTY_MANIFEST_FETCH_INTERVAL_MS;
        }
        return FOREGROUND_FETCH_INTERVAL_MS;
    }

    static boolean shouldFetchInForeground(SharedPreferences prefs, long nowMs, boolean force) {
        return shouldFetchInForeground(prefs, nowMs, force, DEFAULT_TRUSTED_KEYS);
    }

    static boolean shouldFetchInForeground(
            SharedPreferences prefs,
            long nowMs,
            boolean force,
            Map<String, PublicKey> trustedKeys) {
        if (force) return true;
        if (prefs == null) return false;
        String lastError = getLastSyncError(prefs);
        if (!lastError.isEmpty()) {
            long lastAttemptMs = Math.max(getLastSyncTimeMs(prefs), getLastSyncErrorTimeMs(prefs));
            return lastAttemptMs <= 0L
                    || nowMs < lastAttemptMs
                    || (nowMs - lastAttemptMs) >= FAILURE_RETRY_INTERVAL_MS;
        }
        long last = getLastSyncTimeMs(prefs);
        if (last <= 0L || nowMs < last) return true;
        return (nowMs - last) >= effectiveForegroundFetchIntervalMs(prefs, trustedKeys);
    }

    static boolean shouldAutoRefreshOnPanelOpen(
            SharedPreferences prefs,
            List<Notice> activeMatchingNotices,
            long nowMs) {
        return shouldAutoRefreshOnPanelOpen(prefs, activeMatchingNotices, nowMs, DEFAULT_TRUSTED_KEYS);
    }

    static boolean shouldAutoRefreshOnPanelOpen(
            SharedPreferences prefs,
            List<Notice> activeMatchingNotices,
            long nowMs,
            Map<String, PublicKey> trustedKeys) {
        if (prefs == null) return false;
        if (activeMatchingNotices == null || activeMatchingNotices.isEmpty()) {
            return true;
        }
        return shouldFetchInForeground(prefs, nowMs, false, trustedKeys);
    }

    static boolean isSyncInFlight() {
        synchronized (SYNC_LOCK) {
            return syncWorkerRunning;
        }
    }

    static void maybeFetchInForeground(
            SharedPreferences prefs,
            boolean force,
            Runnable onUpdatedOnMainThread) {
        fetchInForeground(prefs, force, result -> {
            if (onUpdatedOnMainThread != null && result.kind() != SyncOutcomeKind.SKIPPED_THROTTLED) {
                onUpdatedOnMainThread.run();
            }
        });
    }

    static void fetchInForeground(
            SharedPreferences prefs,
            boolean force,
            SyncCallback callback) {
        if (prefs == null) return;
        long nowMs = System.currentTimeMillis();
        ensureFirstInstallBaseline(prefs, nowMs);

        synchronized (SYNC_LOCK) {
            if (syncWorkerRunning) {
                if (callback != null) {
                    pendingCallbacks.add(callback);
                }
                if (force && !currentRunForced) {
                    pendingForceFollowup = true;
                }
                return;
            }
            if (!shouldFetchInForeground(prefs, nowMs, force)) {
                if (callback != null) {
                    SyncResult skipped = new SyncResult(
                            SyncOutcomeKind.SKIPPED_THROTTLED,
                            getLastSyncTimeMs(prefs),
                            getLastSyncError(prefs));
                    postToMainThread(() -> callback.onSyncFinished(skipped));
                }
                return;
            }
            syncWorkerRunning = true;
            currentRunForced = force;
            pendingForceFollowup = false;
            if (callback != null) {
                pendingCallbacks.add(callback);
            }
        }

        Thread worker = new Thread(() -> {
            boolean runForce = force;
            SyncResult finalResult = new SyncResult(
                    SyncOutcomeKind.FAILED, System.currentTimeMillis(), "同步未完成");
            try {
                while (true) {
                    finalResult = syncWithTransport(
                            prefs, runForce, System.currentTimeMillis(),
                            DEFAULT_TRUSTED_KEYS, HTTPS_TRANSPORT);
                    synchronized (SYNC_LOCK) {
                        if (pendingForceFollowup) {
                            pendingForceFollowup = false;
                            currentRunForced = true;
                            runForce = true;
                            continue;
                        }
                        break;
                    }
                }
            } finally {
                final List<SyncCallback> callbacksToNotify;
                synchronized (SYNC_LOCK) {
                    callbacksToNotify = new ArrayList<>(pendingCallbacks);
                    pendingCallbacks.clear();
                    syncWorkerRunning = false;
                    currentRunForced = false;
                    pendingForceFollowup = false;
                }
                if (!callbacksToNotify.isEmpty()) {
                    final SyncResult delivered = finalResult;
                    postToMainThread(() -> {
                        for (SyncCallback cb : callbacksToNotify) {
                            cb.onSyncFinished(delivered);
                        }
                    });
                }
            }
        }, "pcc-official-notices");
        worker.setDaemon(true);
        worker.start();
    }

    static SyncResult syncWithTransport(
            SharedPreferences prefs,
            boolean force,
            long nowMs,
            Map<String, PublicKey> trustedKeys,
            EndpointTransport transport) {
        if (prefs == null || transport == null) {
            return new SyncResult(SyncOutcomeKind.FAILED, nowMs, "公告存储未初始化");
        }
        ensureFirstInstallBaseline(prefs, nowMs);
        String cachedEnvelope = prefs.getString(KEY_CACHED_ENVELOPE, "");
        boolean hasCached = cachedEnvelope != null && !cachedEnvelope.isEmpty();
        String primaryIfNoneMatch = (!force && hasCached)
                ? prefs.getString(KEY_CACHED_ETAG, "")
                : "";

        Throwable primaryError;
        try {
            EndpointResponse primaryResp = transport.get(
                    PRIMARY_MANIFEST_URL,
                    primaryIfNoneMatch == null ? "" : primaryIfNoneMatch,
                    force);
            return processEndpointResponse(prefs, primaryResp, force, nowMs, trustedKeys);
        } catch (IOException | RuntimeException err) {
            primaryError = err;
        }

        Throwable mirrorError;
        try {
            EndpointResponse mirrorResp = transport.get(MIRROR_MANIFEST_URL, "", force);
            return processEndpointResponse(prefs, mirrorResp, force, nowMs, trustedKeys);
        } catch (IOException | RuntimeException err) {
            mirrorError = err;
        }

        Throwable authoritative = chooseAuthoritativeError(primaryError, mirrorError);
        String reason = describeFetchException(authoritative);
        long failMs = Math.max(1L, nowMs);
        recordFetchFailure(prefs, reason, failMs);
        return new SyncResult(SyncOutcomeKind.FAILED, failMs, reason);
    }

    private static SyncResult processEndpointResponse(
            SharedPreferences prefs,
            EndpointResponse resp,
            boolean force,
            long nowMs,
            Map<String, PublicKey> trustedKeys) throws IOException {
        if (resp == null) {
            throw new IOException("服务器响应为空");
        }
        if (!force && resp.statusCode() == HttpsURLConnection.HTTP_NOT_MODIFIED) {
            recordNotModified(prefs, nowMs);
            return new SyncResult(SyncOutcomeKind.NOT_MODIFIED, nowMs, "");
        }
        if (resp.statusCode() != HttpsURLConnection.HTTP_OK) {
            throw new IOException("服务器返回 HTTP " + resp.statusCode());
        }
        if (isHtmlContentType(resp.contentType()) || looksLikeHtmlBody(resp.body())) {
            throw new HtmlFallbackException("返回了非 JSON 网页内容");
        }
        String etag = resp.etag() == null ? "" : resp.etag().trim();
        applyVerifiedRawBytes(prefs, resp.body(), etag, nowMs, trustedKeys);
        return new SyncResult(SyncOutcomeKind.UPDATED, nowMs, "");
    }

    private static EndpointResponse httpsGet(
            String urlStr,
            String ifNoneMatch,
            boolean bypassCache) throws IOException {
        HttpsURLConnection conn = null;
        try {
            conn = (HttpsURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(8_000);
            conn.setReadTimeout(8_000);
            conn.setUseCaches(false);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", "Pocket-Car-Control-Android");
            if (bypassCache) {
                conn.setRequestProperty("Cache-Control", "no-cache, max-age=0");
                conn.setRequestProperty("Pragma", "no-cache");
            } else if (ifNoneMatch != null && !ifNoneMatch.isEmpty()) {
                conn.setRequestProperty("If-None-Match", ifNoneMatch);
            }
            int code = conn.getResponseCode();
            String contentType = conn.getContentType();
            String etag = conn.getHeaderField("ETag");
            byte[] body = new byte[0];
            if (code == HttpsURLConnection.HTTP_OK && !isHtmlContentType(contentType)) {
                try (InputStream in = conn.getInputStream()) {
                    body = readBounded(in, MAX_MANIFEST_BYTES);
                }
            }
            return new EndpointResponse(
                    code,
                    contentType == null ? "" : contentType,
                    etag == null ? "" : etag.trim(),
                    body);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static Throwable chooseAuthoritativeError(Throwable primaryError, Throwable mirrorError) {
        if (primaryError == null) return mirrorError;
        if (mirrorError == null) return primaryError;
        if (primaryError instanceof HtmlFallbackException
                && !(mirrorError instanceof HtmlFallbackException)) {
            return mirrorError;
        }
        return primaryError;
    }

    static String describeFetchException(Throwable error) {
        if (error == null) return "未知网络异常";
        if (error instanceof SocketTimeoutException) {
            return "网络连接超时";
        }
        if (error instanceof UnknownHostException) {
            return "无法解析服务器地址，请检查网络";
        }
        if (error instanceof SSLException) {
            return "安全连接（TLS）校验失败";
        }
        if (error instanceof ConnectException || error instanceof NoRouteToHostException) {
            return "无法连接公告服务器，请检查网络";
        }
        String msg = error.getMessage();
        if (msg != null) {
            String clean = sanitizeErrorReason(msg);
            if (!clean.isEmpty() && containsCjk(clean)) {
                return clean;
            }
        }
        return "网络请求异常（" + error.getClass().getSimpleName() + "）";
    }

    private static String sanitizeErrorReason(String raw) {
        if (raw == null) return "";
        String singleLine = raw.replace('\r', ' ').replace('\n', ' ').trim();
        if (singleLine.isEmpty()) return "";
        if (singleLine.length() > 120) {
            return singleLine.substring(0, 120) + "…";
        }
        return singleLine;
    }

    private static boolean containsCjk(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) {
                return true;
            }
        }
        return false;
    }

    private static boolean isHtmlContentType(String contentType) {
        return contentType != null && contentType.toLowerCase(Locale.ROOT).contains("text/html");
    }

    private static boolean looksLikeHtmlBody(byte[] body) {
        if (body == null || body.length == 0) return false;
        int i = 0;
        if (body.length >= 3
                && (body[0] & 0xFF) == 0xEF
                && (body[1] & 0xFF) == 0xBB
                && (body[2] & 0xFF) == 0xBF) {
            i = 3;
        }
        while (i < body.length
                && (body[i] == ' ' || body[i] == '\t' || body[i] == '\r' || body[i] == '\n')) {
            i++;
        }
        return i < body.length && body[i] == '<';
    }

    private static void postToMainThread(Runnable task) {
        if (task == null) return;
        try {
            Looper mainLooper = Looper.getMainLooper();
            if (mainLooper != null) {
                new Handler(mainLooper).post(task);
                return;
            }
        } catch (RuntimeException unitTestStub) {
            // Fall through to synchronous invocation under pure JVM unit tests.
        }
        task.run();
    }

    static String formatLastSyncTimeLine(long lastSyncMs) {
        if (lastSyncMs <= 0L) {
            return "上次同步：未同步";
        }
        return "上次同步：" + formatBeijingTime(lastSyncMs) + " (UTC+8)";
    }

    static PanelViewModel buildPanelViewModel(
            SharedPreferences prefs,
            List<Notice> activeNotices,
            boolean syncing) {
        long lastSyncMs = getLastSyncTimeMs(prefs);
        String lastError = getLastSyncError(prefs);
        long lastErrorMs = getLastSyncErrorTimeMs(prefs);
        String syncLine = formatLastSyncTimeLine(lastSyncMs);

        if (activeNotices != null && !activeNotices.isEmpty()) {
            final String meta;
            if (syncing) {
                meta = "正在刷新… · " + syncLine;
            } else if (!lastError.isEmpty()) {
                meta = "最近刷新失败（" + lastError + "）· " + syncLine;
            } else {
                meta = syncLine;
            }
            return new PanelViewModel(PanelStateKind.HAS_NOTICES, "", "", meta);
        }

        if (!lastError.isEmpty()) {
            String headline = syncing ? "正在重新拉取官方公告…" : "官方公告拉取失败";
            String body = "失败原因：" + lastError
                    + "\n请检查网络连接后点击下方「刷新」重试，或点击「官网归档页」在浏览器查看。";
            String meta = lastErrorMs > 0L
                    ? syncLine + " · 最近尝试：" + formatBeijingTime(lastErrorMs) + " (UTC+8)"
                    : syncLine;
            return new PanelViewModel(PanelStateKind.FETCH_FAILED, headline, body, meta);
        }

        if (lastSyncMs <= 0L) {
            String headline = syncing ? "正在同步官方公告…" : "尚未同步官方公告";
            String body = syncing
                    ? "正在从官方服务器拉取并校验最新公告清单，请稍候…"
                    : "本地尚未完成首次公告同步，请点击下方「刷新」拉取最新官方公告、兼容提醒与使用贴士。";
            return new PanelViewModel(PanelStateKind.UNSYNCED, headline, body, syncLine);
        }

        String headline = syncing ? "正在刷新官方公告…" : "当前暂无生效中的官方公告";
        String body = "当前暂无生效中的官方公告、兼容预警或使用贴士。\n\n"
                + "我们仅在车企官方 App 大改版需要兼容提醒或有重要功能上新时定向发布通知，平时保持静默零打扰。";
        return new PanelViewModel(PanelStateKind.EMPTY_NO_NOTICES, headline, body, syncLine);
    }

    static String formatSettingsRowSubtitle(
            SharedPreferences prefs,
            int activeCount,
            int unreadBadgeCount) {
        if (unreadBadgeCount > 0 || activeCount > 0) {
            return formatSettingsRowSubtitle(activeCount, unreadBadgeCount);
        }
        if (!getLastSyncError(prefs).isEmpty()) {
            return "上次公告同步失败 · 点击刷新重试";
        }
        return formatSettingsRowSubtitle(activeCount, unreadBadgeCount);
    }

    static String formatSettingsRowSubtitle(int activeCount, int unreadBadgeCount) {
        if (unreadBadgeCount > 0) {
            return unreadBadgeCount + " 条未读公告 · 点击查看";
        }
        if (activeCount > 0) {
            return "当前有 " + activeCount + " 条有效公告或使用贴士";
        }
        return "查看兼容提醒、重要通知与省电贴士";
    }

    static String formatBeijingTime(long epochMs) {
        if (epochMs <= 0L) return "";
        ZonedDateTime bj = Instant.ofEpochMilli(epochMs).atZone(ZoneId.of("Asia/Shanghai"));
        return String.format(Locale.ROOT, "%04d-%02d-%02d %02d:%02d",
                bj.getYear(), bj.getMonthValue(), bj.getDayOfMonth(), bj.getHour(), bj.getMinute());
    }

    private static Map<String, NoticeState> loadUserStates(SharedPreferences prefs) {
        Map<String, NoticeState> out = new LinkedHashMap<>();
        if (prefs == null) return out;
        String raw = prefs.getString(KEY_USER_STATES, "");
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONObject obj = new JSONObject(raw);
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String id = keys.next();
                JSONObject item = obj.optJSONObject(id);
                if (item == null) continue;
                out.put(id, new NoticeState(
                        Math.max(0, item.optInt("r", 0)),
                        Math.max(0, item.optInt("p", 0)),
                        Math.max(0, item.optInt("b", 0))));
            }
        } catch (JSONException ignored) {
            // Reset corrupted preference map cleanly.
        }
        return out;
    }

    private static void saveUserStates(SharedPreferences prefs, Map<String, NoticeState> states) {
        if (prefs == null) return;
        JSONObject obj = new JSONObject();
        int kept = 0;
        List<String> keys = new ArrayList<>(states.keySet());
        int start = Math.max(0, keys.size() - 64);
        for (int i = start; i < keys.size(); i++) {
            String id = keys.get(i);
            NoticeState st = states.get(id);
            if (st == null) continue;
            try {
                JSONObject entry = new JSONObject();
                entry.put("r", st.readRev());
                entry.put("p", st.dismissedPopupRev());
                entry.put("b", st.dismissedBannerRev());
                obj.put(id, entry);
                kept++;
            } catch (JSONException ignored) {
            }
        }
        if (kept == 0) {
            prefs.edit().remove(KEY_USER_STATES).apply();
        } else {
            prefs.edit().putString(KEY_USER_STATES, obj.toString()).apply();
        }
    }

    private static byte[] readBounded(InputStream input, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = input.read(buf)) != -1) {
            if (out.size() + n > maxBytes) {
                throw new IOException("公告清单超过大小限制");
            }
            out.write(buf, 0, n);
        }
        if (out.size() == 0) throw new IOException("公告清单为空");
        return out.toByteArray();
    }

    private static boolean verifyEcdsaSha256(PublicKey key, byte[] payload, byte[] sigBytes) {
        try {
            Signature sig = Signature.getInstance("SHA256withECDSA");
            sig.initVerify(key);
            sig.update(payload);
            return sig.verify(sigBytes);
        } catch (GeneralSecurityException invalid) {
            return false;
        }
    }

    private static long parseIsoTimestampMs(String raw, String fieldName) throws IOException {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IOException("缺少时间字段: " + fieldName);
        }
        try {
            return Instant.parse(raw.trim()).toEpochMilli();
        } catch (DateTimeParseException invalid) {
            try {
                return ZonedDateTime.parse(raw.trim()).toInstant().toEpochMilli();
            } catch (DateTimeParseException secondInvalid) {
                throw new IOException("时间格式无效: " + fieldName, secondInvalid);
            }
        }
    }

    private static String requireBoundedText(
            JSONObject obj,
            String key,
            int maxChars,
            boolean allowNewlines) throws IOException {
        Object val = obj.opt(key);
        if (!(val instanceof String str)) {
            throw new IOException("缺少文本字段: " + key);
        }
        String trimmed = str.trim();
        if (trimmed.isEmpty() || str.length() > maxChars) {
            throw new IOException("文本字段长度无效: " + key);
        }
        if (allowNewlines ? hasMultiLineControlChar(str) : hasSingleLineControlChar(str)) {
            throw new IOException("文本字段包含非法控制字符: " + key);
        }
        return str;
    }

    private static String optionalBoundedText(
            JSONObject obj,
            String key,
            int maxChars) throws IOException {
        if (!obj.has(key) || obj.isNull(key)) return "";
        Object val = obj.opt(key);
        if (!(val instanceof String str) || str.length() > maxChars || hasSingleLineControlChar(str)) {
            throw new IOException("可选文本字段无效: " + key);
        }
        return str.trim();
    }

    private static boolean requireBoolean(JSONObject obj, String key) throws IOException {
        Object val = obj.opt(key);
        if (!(val instanceof Boolean b)) {
            throw new IOException("布尔字段无效: " + key);
        }
        return b;
    }

    private static int optionalPositiveInt(JSONObject obj, String key) throws IOException {
        if (!obj.has(key) || obj.isNull(key)) return 0;
        int v = obj.optInt(key, -1);
        if (v < 1) throw new IOException("整数字段无效: " + key);
        return v;
    }

    private static long optionalPositiveLong(JSONObject obj, String key) throws IOException {
        if (!obj.has(key) || obj.isNull(key)) return 0L;
        long v = obj.optLong(key, -1L);
        if (v < 1L) throw new IOException("长整数字段无效: " + key);
        return v;
    }

    private static List<String> parseOptionalStringList(
            JSONObject obj,
            String key,
            int maxItems,
            String itemPattern) throws IOException {
        if (!obj.has(key) || obj.isNull(key)) return Collections.emptyList();
        JSONArray arr = obj.optJSONArray(key);
        if (arr == null || arr.length() > maxItems) {
            throw new IOException("列表字段无效: " + key);
        }
        List<String> out = new ArrayList<>(arr.length());
        for (int i = 0; i < arr.length(); i++) {
            Object raw = arr.opt(i);
            if (!(raw instanceof String s) || !s.matches(itemPattern)) {
                throw new IOException("列表元素无效: " + key);
            }
            out.add(s);
        }
        return Collections.unmodifiableList(out);
    }

    private static boolean hasSingleLineControlChar(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c <= 0x1F || c == 0x7F || c == 0xFFFD) return true;
        }
        return false;
    }

    private static boolean hasMultiLineControlChar(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\n') continue;
            if (c <= 0x1F || c == 0x7F || c == 0xFFFD) return true;
        }
        return false;
    }
}
