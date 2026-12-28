package com.otrong.carcontrol.installer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;

final class GitHubRelease {
    private static final String REPO = "/zjs215/pocket-car-control";
    private static final String API = "https://api.github.com/repos" + REPO;
    private static final String MIRROR_BASE = "https://car.otrong.com";
    private static final String MIRROR_LATEST = MIRROR_BASE + "/latest.json";
    private static final String MIRROR_UPDATES = MIRROR_BASE + "/updates/latest.json";
    static final String MIRROR_PREVIEW_UPDATES = MIRROR_BASE + "/updates/preview.json";
    private static final String MIRROR_INSTALLER_LATEST = MIRROR_BASE + "/installer/latest.json";
    static final String MIRROR_INSTALLER_PREVIEW = MIRROR_BASE + "/installer/preview.json";
    private static final String LATEST = API + "/releases/latest";
    private static final String INSTALLER_TAG_PREFIX = "installer-v";
    private static final String PHONE_TAG_PREFIX = "phone-v";
    private static final String WEAR_TAG_PREFIX = "wear-v";
    private static final String INSTALLER_REF_PREFIX = "refs/tags/" + INSTALLER_TAG_PREFIX;
    private static final String INSTALLER_REFS = API + "/git/matching-refs/tags/" + INSTALLER_TAG_PREFIX;
    private static final String DOWNLOAD = "https://github.com" + REPO + "/releases/download/";
    private static final String LEGACY_DOWNLOAD = "https://github.com/zjs215/geely-band-control/releases/download/";
    private static final Pattern PREVIEW_TAG_PATTERN = Pattern.compile(
            "^(phone|wear|installer)-v([0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6})-rc\\.([1-9][0-9]{0,3})$");
    private static final int MAX_ASSET_BYTES = 24 * 1024 * 1024;
    private static final int METADATA_TIMEOUT_SECONDS = 15;
    private static final int DOWNLOAD_TIMEOUT_SECONDS = 90;

    private static final int MAX_NOTES_CHARS = 4000;
    static final String INSTALLER_ASSET = "wrist-car-control-installer.apk";

    record Asset(String tag, String name, int size, String digest,
                 int versionCode, int previewSeq, String previewBadge) {
        Asset(String tag, String name, int size, String digest) {
            this(tag, name, size, digest, 0, previewSeqOf(tag), defaultPreviewBadge(previewSeqOf(tag)));
        }

        String version() { return baseVersionOf(tag); }
        boolean isPreview() { return previewSeq > 0; }

        String displayVersion() {
            String base = version();
            if (!isPreview()) return base;
            String badge = (previewBadge == null || previewBadge.isEmpty()) ? ("RC" + previewSeq) : previewBadge;
            if (versionCode > 0) {
                return base + " (" + badge + " · #" + versionCode + ")";
            }
            return base + " (" + badge + ")";
        }
    }

    record Download(byte[] bytes, String source) {}

    interface Fetch {
        byte[] get(String url, int maxSize, int timeoutSeconds) throws IOException;
    }

    static final class Updates {
        private final EnumMap<InstallTarget, Release> releases = new EnumMap<>(InstallTarget.class);
        private final EnumMap<InstallTarget, Release> stableReleases = new EnumMap<>(InstallTarget.class);
        private Release companion;
        private boolean previewWithdrawn;

        Release forTarget(InstallTarget target) { return releases.get(target); }
        Release stableForTarget(InstallTarget target) { return stableReleases.get(target); }
        Release companion() { return companion; }
        boolean isEmpty() { return releases.isEmpty(); }
        boolean isPreviewWithdrawn() { return previewWithdrawn; }

        boolean hasAnyPreviewRelease() {
            for (Release rel : releases.values()) {
                if (rel != null && rel.isPreview()) return true;
            }
            return false;
        }

        private void add(Release release) {
            if (!release.isPreview() && release.tag().startsWith("v")
                    && (companion == null || newer(release, companion))) {
                companion = release;
            }
            for (InstallTarget target : InstallTarget.values()) {
                try {
                    release.asset(target);
                    Release current = releases.get(target);
                    if (current == null || newer(release, current)) {
                        releases.put(target, release);
                        if (!release.isPreview()) {
                            stableReleases.put(target, release);
                        }
                    }
                } catch (IOException unavailable) {
                    // A partial release only replaces targets with a usable asset.
                }
            }
        }

        static Updates merge(Updates stable,
                             Updates preview,
                             UpdateChannel.Channel channel,
                             int selfInstallerCode) {
            if (stable == null) return new Updates();
            if (channel != UpdateChannel.Channel.PREVIEW || preview == null) {
                return stable;
            }
            Updates merged = new Updates();
            merged.companion = stable.companion;
            merged.previewWithdrawn = preview.previewWithdrawn;
            for (InstallTarget target : InstallTarget.values()) {
                Release stableRel = stable.forTarget(target);
                if (stableRel != null) {
                    merged.stableReleases.put(target, stableRel);
                }
                Release previewRel = preview.forTarget(target);
                Release chosen = UpdateChannel.selectEffectiveRelease(
                        stableRel, previewRel, channel, selfInstallerCode);
                if (chosen != null) {
                    merged.releases.put(target, chosen);
                }
            }
            return merged;
        }

        static boolean newer(Release first, Release second) {
            int semOrder = compareVersions(first.version(), second.version());
            if (semOrder != 0) return semOrder > 0;
            if (first.versionCode() > 0 && second.versionCode() > 0
                    && first.versionCode() != second.versionCode()) {
                return first.versionCode() > second.versionCode();
            }
            return Integer.compare(first.previewSeq(), second.previewSeq()) > 0;
        }
    }

    static Updates latestUpdates() { return latestUpdates(GitHubRelease::get); }

    static Updates latestUpdates(Fetch fetch) {
        Updates updates = new Updates();
        try {
            JSONObject catalog = new JSONObject(new String(
                    fetch.get(MIRROR_UPDATES, 512 * 1024, METADATA_TIMEOUT_SECONDS), StandardCharsets.UTF_8));
            addReleases(updates, catalog.getJSONArray("releases"), false, false);
            if (updates.companion() != null && !updates.isEmpty()) return updates;
        } catch (IOException | JSONException unavailable) {
            // Read the established companion feed and independent GitHub releases below.
        }
        if (Thread.currentThread().isInterrupted()) return updates;
        try {
            updates.add(latestRelease(fetch));
        } catch (IOException unavailable) {
            // Independent releases can still supply updates when the companion feed is unavailable.
        }
        if (Thread.currentThread().isInterrupted()) return updates;
        try {
            addReleases(updates, new JSONArray(new String(fetch.get(API + "/releases?per_page=50",
                    1024 * 1024, METADATA_TIMEOUT_SECONDS), StandardCharsets.UTF_8)), true, false);
        } catch (IOException | JSONException unavailable) {
            // Keep the companion packages when the independent channels cannot be read.
        }
        return updates;
    }

    static Updates latestUpdates(UpdateChannel.Channel channel, int selfInstallerCode) {
        return latestUpdates(channel, selfInstallerCode, GitHubRelease::get);
    }

    static Updates latestUpdates(UpdateChannel.Channel channel, int selfInstallerCode, Fetch fetch) {
        Updates stable = latestUpdates(fetch);
        if (channel != UpdateChannel.Channel.PREVIEW || Thread.currentThread().isInterrupted()) {
            return stable;
        }
        Updates preview = latestPreviewUpdates(fetch);
        return Updates.merge(stable, preview, channel, selfInstallerCode);
    }

    static Updates latestPreviewUpdates(Fetch fetch) {
        Updates preview = new Updates();
        try {
            JSONObject catalog = new JSONObject(new String(
                    fetch.get(MIRROR_PREVIEW_UPDATES, 512 * 1024, METADATA_TIMEOUT_SECONDS),
                    StandardCharsets.UTF_8));
            if (!catalog.optBoolean("active", true)) {
                preview.previewWithdrawn = true;
                return preview;
            }
            JSONArray rows = catalog.optJSONArray("releases");
            if (rows != null) {
                addReleases(preview, rows, true, true);
            }
            return preview;
        } catch (IOException | JSONException mirrorUnavailable) {
            // Mirror preview.json may not exist yet (404) or be temporarily unreachable; check GitHub prereleases.
        }
        if (Thread.currentThread().isInterrupted()) return preview;
        try {
            JSONArray rows = new JSONArray(new String(fetch.get(API + "/releases?per_page=30",
                    1024 * 1024, METADATA_TIMEOUT_SECONDS), StandardCharsets.UTF_8));
            addReleases(preview, rows, true, true);
        } catch (IOException | JSONException unavailable) {
            // Fall back cleanly to stable updates when preview metadata is unavailable.
        }
        return preview;
    }

    private static void addReleases(Updates updates, JSONArray releases,
                                    boolean independentOnly, boolean previewOnly) {
        for (int index = 0; index < releases.length(); index++) {
            JSONObject item = releases.optJSONObject(index);
            if (item == null) continue;
            String tag = item.optString("tag_name");
            boolean independent = tag.startsWith(PHONE_TAG_PREFIX) || tag.startsWith(WEAR_TAG_PREFIX);
            if (previewOnly) {
                if (!independent || !isPreviewTag(tag)) continue;
            } else if (!independent && (independentOnly || !tag.startsWith("v"))) {
                continue;
            }
            try {
                updates.add(parse(item, previewOnly));
            } catch (IOException | JSONException invalid) {
                // An unpublished or malformed item does not hide other published releases.
            }
        }
    }

    static Release latestRelease() throws IOException {
        return latestRelease(GitHubRelease::get);
    }

    static Release latestRelease(Fetch fetch) throws IOException {
        try {
            return readCompanionRelease(MIRROR_LATEST, fetch);
        } catch (IOException mirrorUnavailable) {
            if (Thread.currentThread().isInterrupted()) throw mirrorUnavailable;
            try {
                return readCompanionRelease(LATEST, fetch);
            } catch (IOException githubUnavailable) {
                githubUnavailable.addSuppressed(mirrorUnavailable);
                throw githubUnavailable;
            }
        }
    }

    private static Release readCompanionRelease(String url, Fetch fetch) throws IOException {
        Release release = readRelease(url, fetch);
        if (!release.tag().startsWith("v")) throw new IOException("暂无可用的手机和穿戴稳定版");
        return release;
    }

    static Asset latestInstaller(Release companion) {
        return latestInstaller(companion, GitHubRelease::get);
    }

    static Asset latestInstaller(Release companion, Fetch fetch) {
        try {
            return readRelease(MIRROR_INSTALLER_LATEST, fetch).installerAsset();
        } catch (IOException mirrorUnavailable) {
            if (Thread.currentThread().isInterrupted()) return null;
        }
        Asset independent = githubInstaller(fetch);
        if (independent != null || companion == null) return independent;
        try {
            return companion.installerAsset();
        } catch (IOException noLegacyInstaller) {
            return null;
        }
    }

    static Asset latestInstaller(Release companion, UpdateChannel.Channel channel, int selfInstallerCode) {
        return latestInstaller(companion, channel, selfInstallerCode, GitHubRelease::get);
    }

    static Asset latestInstaller(Release companion,
                                 UpdateChannel.Channel channel,
                                 int selfInstallerCode,
                                 Fetch fetch) {
        Asset stable = latestInstaller(companion, fetch);
        if (channel != UpdateChannel.Channel.PREVIEW || Thread.currentThread().isInterrupted()) {
            return stable;
        }
        Asset preview = latestPreviewInstaller(selfInstallerCode, fetch);
        return UpdateChannel.selectEffectiveInstaller(stable, preview, channel);
    }

    private static Asset latestPreviewInstaller(int selfInstallerCode, Fetch fetch) {
        try {
            JSONObject raw = new JSONObject(new String(
                    fetch.get(MIRROR_INSTALLER_PREVIEW, 512 * 1024, METADATA_TIMEOUT_SECONDS),
                    StandardCharsets.UTF_8));
            if (!raw.optBoolean("active", true)) {
                return null;
            }
            JSONArray rows = raw.optJSONArray("releases");
            if (rows != null) {
                Asset best = null;
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject item = rows.optJSONObject(i);
                    if (item == null || !item.optString("tag_name").startsWith(INSTALLER_TAG_PREFIX)) continue;
                    try {
                        Release rel = parse(item, true);
                        if (rel.minInstallerCode() > 0 && selfInstallerCode > 0
                                && selfInstallerCode < rel.minInstallerCode()) {
                            continue;
                        }
                        Asset candidate = rel.installerAsset();
                        best = UpdateChannel.selectEffectiveInstaller(best, candidate, UpdateChannel.Channel.PREVIEW);
                    } catch (IOException | JSONException ignored) {
                    }
                }
                return best;
            }
            Release single = parse(raw, true);
            if (single.minInstallerCode() > 0 && selfInstallerCode > 0
                    && selfInstallerCode < single.minInstallerCode()) {
                return null;
            }
            return single.installerAsset();
        } catch (IOException | JSONException unavailable) {
            return null;
        }
    }

    private static Asset githubInstaller(Fetch fetch) {
        List<String> tags = new ArrayList<>();
        try {
            JSONArray refs = new JSONArray(new String(fetch.get(INSTALLER_REFS, 512 * 1024,
                    METADATA_TIMEOUT_SECONDS), StandardCharsets.UTF_8));
            for (int index = 0; index < refs.length(); index++) {
                JSONObject ref = refs.optJSONObject(index);
                if (ref == null) continue;
                String name = ref.optString("ref");
                if (name.startsWith(INSTALLER_REF_PREFIX) && isVersion(name.substring(INSTALLER_REF_PREFIX.length()))) {
                    tags.add(name.substring("refs/tags/".length()));
                }
            }
        } catch (IOException | JSONException unavailable) {
            return null;
        }
        tags.sort((left, right) -> compareVersions(rawVersionOf(right), rawVersionOf(left)));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(METADATA_TIMEOUT_SECONDS);
        for (String tag : tags) {
            try {
                checkTime(deadline);
            } catch (IOException timedOut) {
                break;
            }
            try {
                Release release = readRelease(API + "/releases/tags/" + tag, fetch);
                if (tag.equals(release.tag())) return release.installerAsset();
            } catch (IOException unpublished) {
                // Tags can exist before an installer release is published.
            }
        }
        return null;
    }

    private static Release readRelease(String url, Fetch fetch) throws IOException {
        return parse(new String(fetch.get(url, 512 * 1024, METADATA_TIMEOUT_SECONDS), StandardCharsets.UTF_8));
    }

    static Asset select(String json, InstallTarget target) throws IOException {
        return parse(json).asset(target);
    }

    static Release parse(String json) throws IOException {
        return parse(json, false);
    }

    static Release parse(String json, boolean allowPrerelease) throws IOException {
        try {
            return parse(new JSONObject(json), allowPrerelease);
        } catch (JSONException invalid) {
            throw new IOException("无法读取线上发布信息", invalid);
        }
    }

    private static Release parse(JSONObject release, boolean allowPrerelease) throws IOException, JSONException {
        String tag = release.getString("tag_name");
        if (release.optBoolean("draft")) {
            throw new IOException("暂无可用的线上版本");
        }
        boolean isPrerelease = release.optBoolean("prerelease");
        if (!allowPrerelease) {
            if (isPrerelease || !isVersion(rawVersionOf(tag))) {
                throw new IOException("暂无可用的线上稳定版");
            }
            String name = release.optString("name", "").trim();
            String body = formatNotes(release.optString("body", ""));
            int code = Math.max(0, release.optInt("version_code", 0));
            return new Release(tag, name, body, release.getJSONArray("assets"), false, code, 0, "", 0, "");
        }
        Matcher previewMatcher = PREVIEW_TAG_PATTERN.matcher(tag);
        if (!isPrerelease || !previewMatcher.matches()) {
            throw new IOException("非受管预览版标签");
        }
        String baseVersion = previewMatcher.group(2);
        String declaredTargetVer = release.optString("target_version", "").trim();
        if (!declaredTargetVer.isEmpty() && !baseVersion.equals(declaredTargetVer)) {
            throw new IOException("预览版目标版本号与标签不一致");
        }
        int seqFromTag = Integer.parseInt(previewMatcher.group(3));
        int previewSeq = Math.max(seqFromTag, release.optInt("preview_seq", 0));
        int versionCode = Math.max(0, release.optInt("version_code", 0));
        String badge = cleanPreviewBadge(release.optString("preview_badge", ""), previewSeq);
        int minInstallerCode = Math.max(0, release.optInt("min_installer_code", 0));
        String knownRisks = formatNotes(release.optString("known_risks", ""));
        String name = release.optString("name", "").trim();
        String body = formatNotes(release.optString("body", ""));
        return new Release(tag, name, body, release.getJSONArray("assets"),
                true, versionCode, previewSeq, badge, minInstallerCode, knownRisks);
    }

    private static String cleanPreviewBadge(String raw, int previewSeq) {
        if (raw != null) {
            String trimmed = raw.trim();
            if (trimmed.matches("(?i)RC[1-9][0-9]{0,3}")) {
                return trimmed.toUpperCase(Locale.ROOT);
            }
        }
        return defaultPreviewBadge(previewSeq);
    }

    private static String defaultPreviewBadge(int previewSeq) {
        return previewSeq > 0 ? ("RC" + previewSeq) : "";
    }

    static String formatNotes(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String text = raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (text.isEmpty()) return "";
        StringBuilder formatted = new StringBuilder(Math.min(text.length(), MAX_NOTES_CHARS));
        int blankLines = 0;
        for (String rawLine : text.split("\n", -1)) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                if (formatted.length() > 0 && blankLines == 0) {
                    formatted.append('\n');
                    blankLines = 1;
                }
                continue;
            }
            blankLines = 0;
            line = line.replaceAll("^#{1,6}\\s+", "");
            if (line.startsWith("- ") || line.startsWith("* ")) {
                line = "• " + line.substring(2).trim();
            }
            line = line.replaceAll("\\[([^\\]]+)\\]\\(([^)]+)\\)", "$1")
                    .replace("**", "")
                    .replace("__", "")
                    .replace("`", "");
            if (formatted.length() > 0) formatted.append('\n');
            if (formatted.length() + line.length() > MAX_NOTES_CHARS) {
                int remaining = Math.max(0, MAX_NOTES_CHARS - formatted.length() - 1);
                if (remaining > 0) formatted.append(line, 0, Math.min(line.length(), remaining));
                formatted.append('…');
                break;
            }
            formatted.append(line);
        }
        return formatted.toString().trim();
    }

    record Release(String tag, String name, String body, JSONArray assets,
                   boolean prerelease, int versionCode, int previewSeq, String previewBadge,
                   int minInstallerCode, String knownRisks) {
        Release(String tag, JSONArray assets) {
            this(tag, "", "", assets, false, 0, 0, "", 0, "");
        }

        Release(String tag, String name, String body, JSONArray assets) {
            this(tag, name, body, assets, false, 0, 0, "", 0, "");
        }

        String version() {
            return baseVersionOf(tag);
        }

        boolean isPreview() {
            return prerelease || previewSeq > 0;
        }

        String badgeOrDefault() {
            if (!isPreview()) return "";
            if (previewBadge != null && !previewBadge.isEmpty()) return previewBadge;
            return previewSeq > 0 ? ("RC" + previewSeq) : "RC";
        }

        Asset asset(InstallTarget target) throws IOException {
            boolean eligible = tag.startsWith("v")
                    || (target == InstallTarget.PHONE ? tag.startsWith(PHONE_TAG_PREFIX) : tag.startsWith(WEAR_TAG_PREFIX));
            if (!eligible) throw new IOException("该发布不包含此设备");
            return assetByNames(target.asset, target.previousAsset);
        }

        Asset installerAsset() throws IOException {
            if (!tag.startsWith("v") && !tag.startsWith(INSTALLER_TAG_PREFIX)) {
                throw new IOException("该发布不包含安装助手");
            }
            return assetByNames(INSTALLER_ASSET);
        }

        private Asset assetByNames(String... names) throws IOException {
            for (String name : names) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject item = assets.optJSONObject(i);
                    if (item == null || !name.equals(item.optString("name"))) continue;
                    String path = tag + "/" + name;
                    String actualUrl = item.optString("browser_download_url");
                    boolean knownUrl = (DOWNLOAD + path).equals(actualUrl) || (LEGACY_DOWNLOAD + path).equals(actualUrl)
                            || (MIRROR_BASE + "/" + path).equals(actualUrl);
                    long size = item.optLong("size");
                    String digest = item.optString("digest").toLowerCase(Locale.ROOT);
                    if (size <= 0 || size > MAX_ASSET_BYTES || !"uploaded".equals(item.optString("state"))
                            || !knownUrl
                            || !digest.matches("sha256:[0-9a-f]{64}")) {
                        throw new IOException("线上安装包缺少有效的校验信息");
                    }
                    return new Asset(tag, name, (int) size, digest.substring(7),
                            versionCode, previewSeq, badgeOrDefault());
                }
            }
            throw new IOException("线上稳定版未提供此设备的安装包");
        }
    }

    static Download download(Asset asset) throws IOException {
        return download(asset, GitHubRelease::get);
    }

    static Download download(Asset asset, Fetch fetch) throws IOException {
        String path = asset.tag + "/" + asset.name;
        try {
            return new Download(downloadChecked(asset, MIRROR_BASE + "/" + path, fetch), "下载镜像");
        } catch (IOException mirrorUnavailable) {
            if (Thread.currentThread().isInterrupted()) throw mirrorUnavailable;
            try {
                return new Download(downloadChecked(asset, DOWNLOAD + path, fetch), "GitHub");
            } catch (IOException githubUnavailable) {
                githubUnavailable.addSuppressed(mirrorUnavailable);
                throw githubUnavailable;
            }
        }
    }

    private static byte[] downloadChecked(Asset asset, String url, Fetch fetch) throws IOException {
        byte[] data = fetch.get(url, asset.size, DOWNLOAD_TIMEOUT_SECONDS);
        if (data.length != asset.size || !BundledPackages.sha256(data).equals(asset.digest)) {
            throw new IOException("安装包 SHA-256 或大小校验失败");
        }
        return data;
    }

    static boolean isVersion(String value) {
        return value != null && value.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}");
    }

    static boolean isPreviewTag(String tag) {
        return tag != null && PREVIEW_TAG_PATTERN.matcher(tag).matches();
    }

    static int previewSeqOf(String tag) {
        if (tag == null) return 0;
        Matcher matcher = PREVIEW_TAG_PATTERN.matcher(tag);
        return matcher.matches() ? Integer.parseInt(matcher.group(3)) : 0;
    }

    static String baseVersionOf(String tag) {
        if (tag == null) return "";
        String raw = rawVersionOf(tag);
        if (isVersion(raw)) return raw;
        Matcher matcher = PREVIEW_TAG_PATTERN.matcher(tag);
        return matcher.matches() ? matcher.group(2) : "";
    }

    private static String rawVersionOf(String tag) {
        if (tag.startsWith(INSTALLER_TAG_PREFIX)) return tag.substring(INSTALLER_TAG_PREFIX.length());
        if (tag.startsWith(PHONE_TAG_PREFIX)) return tag.substring(PHONE_TAG_PREFIX.length());
        if (tag.startsWith(WEAR_TAG_PREFIX)) return tag.substring(WEAR_TAG_PREFIX.length());
        return tag.startsWith("v") ? tag.substring(1) : "";
    }

    static int compareVersions(String first, String second) {
        if (first == null || second == null) return 0;
        String[] left = first.split("\\.");
        String[] right = second.split("\\.");
        if (left.length != 3 || right.length != 3) return 0;
        try {
            for (int i = 0; i < left.length; i++) {
                int difference = Integer.compare(Integer.parseInt(left[i]), Integer.parseInt(right[i]));
                if (difference != 0) return difference;
            }
        } catch (NumberFormatException malformed) {
            return 0;
        }
        return 0;
    }

    private static byte[] get(String source, int maxSize, int timeoutSeconds) throws IOException {
        URL url = new URL(source);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        for (int redirect = 0; redirect < 4; redirect++) {
            String host = url.getHost();
            if (!"https".equals(url.getProtocol()) || url.getUserInfo() != null
                    || (url.getPort() != -1 && url.getPort() != 443)
                    || !(host.equals("car.otrong.com")
                        || host.equals("api.github.com") || host.equals("github.com")
                        || host.equals("release-assets.githubusercontent.com")
                        || host.equals("objects.githubusercontent.com"))) {
                throw new IOException("下载地址无效");
            }
            HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(20_000);
            connection.setRequestProperty("User-Agent", "Wrist-Car-Control-Installer");
            if (host.equals("api.github.com")) {
                connection.setRequestProperty("Accept", "application/vnd.github+json");
            }
            try {
                checkTime(deadline);
                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException("下载地址缺失");
                    url = new URL(url, location);
                    continue;
                }
                if (status != 200) throw new IOException(host + " 返回 HTTP " + status);
                try (InputStream input = connection.getInputStream()) {
                    return readBounded(input, maxSize, deadline);
                }
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("下载跳转次数过多");
    }

    static byte[] readBounded(InputStream input, int maxSize, long deadline) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int count; (count = input.read(buffer)) != -1;) {
            checkTime(deadline);
            if (count > maxSize - data.size()) throw new IOException("安装文件超过预期大小");
            data.write(buffer, 0, count);
        }
        return data.toByteArray();
    }

    private static void checkTime(long deadline) throws IOException {
        if (Thread.currentThread().isInterrupted() || System.nanoTime() - deadline >= 0) {
            throw new IOException("读取已停止或超时");
        }
    }
}
