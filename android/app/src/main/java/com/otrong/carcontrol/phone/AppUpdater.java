package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.concurrent.TimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.HttpsURLConnection;

/**
 * Manifest parsing, version comparison, cooldown/skip policy, combined phone + wearable
 * dialog formatting, SHA-256 verification, and APK v3.1 rotation-safe signing compatibility
 * checks for in-app updates and companion Wear Installer downloads.
 */
final class AppUpdater {
    static final String MIRROR_BASE = "https://car.otrong.com";
    static final String UPDATES_MANIFEST_URL = MIRROR_BASE + "/updates/latest.json";
    static final String VIVO_MANIFEST_URL = MIRROR_BASE + "/vivo/latest.json";
    static final String INSTALLER_MANIFEST_URL = MIRROR_BASE + "/installer/latest.json";
    static final String OFFICIAL_SITE_URL = "https://otrong.com/";
    static final String VIVO_DOWNLOAD_URL = "https://otrong.com/?tab=download&device=vivo";
    static final String INSTALLER_PACKAGE = "com.otrong.carcontrol.installer";
    static final String WATCH_PACKAGE = "com.otrong.carcontrol.watch";
    static final String APK_PROVIDER_AUTHORITY = "com.otrong.carcontrol.phone.updates";
    static final String PHONE_ASSET_NAME = "pocket-car-control.apk";
    static final String INSTALLER_ASSET_NAME = "wrist-car-control-installer.apk";
    static final String WEAR_WATCH_ASSET_NAME = "wrist-car-control-watch.apk";
    static final String WEAR_BAND_ASSET_NAME = "wrist-car-control.rpk";
    static final String WEAR_LITE_ASSET_NAME = "wrist-car-control-lite.rpk";
    static final String WEAR_VIVO_ASSET_NAME = "wrist-car-control-vivo.rpk";
    static final String WEAR_VIVO_LITE_ASSET_NAME = "wrist-car-control-vivo-lite.rpk";

    static final String PHONE_TAG_PREFIX = "phone-v";
    static final String WEAR_TAG_PREFIX = "wear-v";
    static final String VIVO_TAG_PREFIX = "vivo-v";
    static final String INSTALLER_TAG_PREFIX = "installer-v";

    static final String PREFS_NAME = "app_updater";
    static final String KEY_LAST_AUTO_CHECK_MS = "last_auto_check_ms";
    static final String KEY_LAST_CHECKED_PHONE_VERSION = "last_checked_phone_version";
    static final String KEY_SKIPPED_PHONE_VERSION = "skipped_phone_version";
    static final String KEY_SKIPPED_WEAR_VERSION = "skipped_wear_version";
    static final String KEY_CACHED_LATEST_WEAR_VERSION = "cached_latest_wear_version";

    static final long AUTO_CHECK_COOLDOWN_MS = 12L * 60L * 60L * 1000L;
    static final int MAX_MANIFEST_BYTES = 512 * 1024;
    static final int MAX_SHA256_SUMS_BYTES = 128 * 1024;
    static final int MAX_APK_BYTES = 32 * 1024 * 1024;
    static final int MAX_RECENT_RELEASES = 3;
    private static final int METADATA_TIMEOUT_SECONDS = 15;
    private static final int DOWNLOAD_TIMEOUT_SECONDS = 120;
    private static final int MAX_NOTES_CHARS = 4000;

    private static final String GITHUB_API_BASE = "https://api.github.com/repos/zjs215/pocket-car-control";
    private static final String GITHUB_INSTALLER_REFS_URL = GITHUB_API_BASE + "/git/matching-refs/tags/" + INSTALLER_TAG_PREFIX;
    private static final String GITHUB_RELEASE_BY_TAG_URL = GITHUB_API_BASE + "/releases/tags/";
    private static final String DOWNLOAD_GITHUB = "https://github.com/zjs215/pocket-car-control/releases/download/";
    private static final String LEGACY_DOWNLOAD_GITHUB = "https://github.com/zjs215/geely-band-control/releases/download/";

    record ReleaseInfo(
            String tag,
            String version,
            String name,
            String body,
            String assetName,
            long assetSize,
            String digestSha256,
            String downloadUrl,
            boolean isVivo
    ) {}

    record UpdatesManifest(
            ReleaseInfo phone,
            ReleaseInfo wear,
            ReleaseInfo vivo,
            List<ReleaseInfo> recentPhones,
            List<ReleaseInfo> recentWears
    ) {
        UpdatesManifest(ReleaseInfo phone, ReleaseInfo wear, ReleaseInfo vivo) {
            this(phone, wear, vivo,
                    phone == null ? List.of() : List.of(phone),
                    wear == null ? List.of() : List.of(wear));
        }

        UpdatesManifest(ReleaseInfo phone, ReleaseInfo wear) {
            this(phone, wear, null);
        }
    }

    record CheckResult(
            ReleaseInfo phone,
            ReleaseInfo wear,
            ReleaseInfo vivo,
            List<ReleaseInfo> recentPhones,
            List<ReleaseInfo> recentWears,
            String error
    ) {
        CheckResult(ReleaseInfo phone, ReleaseInfo wear, ReleaseInfo vivo, String error) {
            this(phone, wear, vivo,
                    phone == null ? List.of() : List.of(phone),
                    wear == null ? List.of() : List.of(wear),
                    error);
        }
    }

    record NotesSection(String heading, String body) {}

    record ManualCheckDisplay(
            String title,
            String phoneStatusLine,
            String wearStatusLine,
            String errorLine,
            List<NotesSection> sections
    ) {}

    interface ProgressListener {
        void onProgress(int percent, long downloadedBytes, long totalBytes);
    }

    private AppUpdater() {}

    static boolean isVersion(String value) {
        return value != null && value.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}");
    }

    static String versionOfTag(String tag) {
        if (tag == null) return "";
        if (tag.startsWith(PHONE_TAG_PREFIX)) return tag.substring(PHONE_TAG_PREFIX.length());
        if (tag.startsWith(WEAR_TAG_PREFIX)) return tag.substring(WEAR_TAG_PREFIX.length());
        if (tag.startsWith(VIVO_TAG_PREFIX)) return tag.substring(VIVO_TAG_PREFIX.length());
        if (tag.startsWith(INSTALLER_TAG_PREFIX)) return tag.substring(INSTALLER_TAG_PREFIX.length());
        if (tag.startsWith("v")) return tag.substring(1);
        return "";
    }

    static int compareVersions(String first, String second) {
        if (!isVersion(first) || !isVersion(second)) return 0;
        String[] left = first.split("\\.");
        String[] right = second.split("\\.");
        for (int i = 0; i < 3; i++) {
            int diff = Integer.compare(Integer.parseInt(left[i]), Integer.parseInt(right[i]));
            if (diff != 0) return diff;
        }
        return 0;
    }

    static boolean isNewerVersion(String installedVersion, String availableVersion) {
        return isVersion(installedVersion) && isVersion(availableVersion)
                && compareVersions(availableVersion, installedVersion) > 0;
    }

    static boolean shouldRunAutoCheck(long lastCheckMs, long nowMs, long cooldownMs) {
        return shouldRunAutoCheck(lastCheckMs, nowMs, cooldownMs, "", "");
    }

    static boolean shouldRunAutoCheck(long lastCheckMs,
                                      long nowMs,
                                      long cooldownMs,
                                      String lastCheckedPhoneVersion,
                                      String currentPhoneVersion) {
        if (isVersion(lastCheckedPhoneVersion) && isVersion(currentPhoneVersion)
                && !lastCheckedPhoneVersion.equals(currentPhoneVersion)) {
            // Re-run once immediately after a phone APK upgrade so a remaining paired wearable update can be offered.
            return true;
        }
        if (cooldownMs <= 0 || lastCheckMs <= 0 || nowMs < lastCheckMs) return true;
        return nowMs - lastCheckMs >= cooldownMs;
    }

    static boolean shouldPromptPhoneUpdate(String installedVersion,
                                           String availableVersion,
                                           String skippedVersion,
                                           boolean manualCheck,
                                           boolean screenReady,
                                           boolean otherDialogShowing,
                                           boolean coveredByOverlay) {
        if (!isNewerVersion(installedVersion, availableVersion)) return false;
        if (manualCheck) return true;
        if (!screenReady || otherDialogShowing || coveredByOverlay) return false;
        return !availableVersion.equals(skippedVersion == null ? "" : skippedVersion.trim());
    }

    static boolean shouldPromptWearUpdate(String installedWearVersion,
                                          String availableWearVersion,
                                          String skippedWearVersion,
                                          boolean manualCheck,
                                          boolean screenReady,
                                          boolean otherDialogShowing,
                                          boolean coveredByOverlay) {
        // Never false-alarm when the watch's installed version cannot be read.
        if (!isVersion(installedWearVersion) || !isNewerVersion(installedWearVersion, availableWearVersion)) {
            return false;
        }
        if (manualCheck) return true;
        if (!screenReady || otherDialogShowing || coveredByOverlay) return false;
        return !availableWearVersion.equals(skippedWearVersion == null ? "" : skippedWearVersion.trim());
    }

    static ManualCheckDisplay buildManualCheckDisplay(String installedPhone,
                                                      String installedWear,
                                                      boolean blueOsMode,
                                                      CheckResult result) {
        return buildManualCheckDisplay(
                installedPhone,
                installedWear,
                blueOsMode ? WearDeviceMode.BLUEOS : WearDeviceMode.AUTO,
                result);
    }

    static ManualCheckDisplay buildManualCheckDisplay(String installedPhone,
                                                      String installedWear,
                                                      WearDeviceMode deviceMode,
                                                      CheckResult result) {
        String cleanWear = installedWear == null ? "" : installedWear.trim();
        WearVersionTracker.Snapshot legacySnap = new WearVersionTracker.Snapshot(
                cleanWear, "", false, "", "", true);
        return buildManualCheckDisplay(installedPhone, legacySnap, deviceMode, result);
    }

    static ManualCheckDisplay buildManualCheckDisplay(String installedPhone,
                                                      WearVersionTracker.Snapshot wearSnapshot,
                                                      WearDeviceMode deviceMode,
                                                      CheckResult result) {
        boolean blueOsMode = deviceMode == WearDeviceMode.BLUEOS;
        boolean zeppMode = deviceMode == WearDeviceMode.ZEPP_OS;
        boolean huaweiMode = deviceMode == WearDeviceMode.HUAWEI;
        WearVersionTracker.Snapshot snap = wearSnapshot == null
                ? new WearVersionTracker.Snapshot("", "", false, "", "", false)
                : wearSnapshot;
        String confirmedWear = snap.version() == null ? "" : snap.version().trim();
        String effectiveWear = snap.effectiveVersion();
        boolean pendingAwaitingOpen = !blueOsMode && !zeppMode && !huaweiMode
                && snap.hasPendingInstall()
                && effectiveWear.equals(snap.pendingInstalledVersion());

        String safeInstalledPhone = (installedPhone == null || installedPhone.isBlank())
                ? "未知" : installedPhone.trim();
        ReleaseInfo phone = result == null ? null : result.phone();
        ReleaseInfo wear = (result == null || zeppMode || huaweiMode) ? null : (blueOsMode ? result.vivo() : result.wear());
        boolean wearHasUpdate = wear != null && isVersion(effectiveWear)
                && isNewerVersion(effectiveWear, wear.version());

        String title;
        if (wearHasUpdate) {
            title = snap.liveConnected() ? "发现穿戴端新版本" : "发现穿戴端新版本（待连接确认）";
        } else {
            title = phone != null ? "当前已是最新版本" : "检查更新";
        }

        String phoneStatusLine;
        if (phone != null) {
            if (isVersion(safeInstalledPhone) && compareVersions(safeInstalledPhone, phone.version()) > 0) {
                phoneStatusLine = "手机端：当前 v" + safeInstalledPhone + "（线上正式版 v" + phone.version() + "）";
            } else {
                phoneStatusLine = "手机端：当前 v" + safeInstalledPhone + "（已是最新）";
            }
        } else {
            phoneStatusLine = "手机端：当前 v" + safeInstalledPhone;
        }

        String errorLine = (result != null && result.error() != null && !result.error().isBlank())
                ? result.error().trim() : "";

        String wearLabel = zeppMode ? WearVersionTracker.LABEL_ZEPP
                : huaweiMode ? WearVersionTracker.LABEL_HUAWEI
                : (blueOsMode ? "vivo / iQOO 蓝河手表" : "穿戴端");
        String wearStatusLine;
        if (zeppMode) {
            wearStatusLine = isVersion(confirmedWear)
                    ? (wearLabel + "：当前 v" + confirmedWear + "（通过 Zepp App 管理）")
                    : (wearLabel + "：通过 Zepp App 安装与更新");
        } else if (huaweiMode) {
            wearStatusLine = isVersion(confirmedWear)
                    ? (wearLabel + "：当前 v" + confirmedWear + "（通过华为运动健康管理）")
                    : (wearLabel + "：通过华为运动健康 / 应用调测助手安装");
        } else if (wear != null) {
            if (pendingAwaitingOpen) {
                wearStatusLine = wearHasUpdate
                        ? (wearLabel + "：已安装 v" + effectiveWear + " → 最新 v" + wear.version() + "（建议更新）")
                        : (wearLabel + "：已安装 v" + effectiveWear + "（在穿戴端打开一次即可完成同步）");
            } else if (isVersion(confirmedWear)) {
                if (wearHasUpdate) {
                    wearStatusLine = snap.liveConnected()
                            ? (wearLabel + "：当前 v" + confirmedWear + " → 最新 v" + wear.version() + "（建议更新）")
                            : (wearLabel + "：上次连接 v" + confirmedWear + " → 最新 v" + wear.version()
                                    + "（如已安装，打开表端即可刷新）");
                } else {
                    wearStatusLine = wearLabel + "：当前 v" + confirmedWear + "（已是最新）";
                }
            } else if (blueOsMode && snap.blueOsLegacySeen()) {
                wearStatusLine = wearLabel + "：已连接旧版表端 → 最新 v" + wear.version() + "（升级后可自动识别版本号）";
            } else {
                wearStatusLine = wearLabel + "：最新可用 v" + wear.version() + "（" + wear.tag() + "）";
            }
        } else {
            wearStatusLine = wearLabel + "：暂未获取到版本信息";
        }

        List<NotesSection> phoneSections = new ArrayList<>();
        List<ReleaseInfo> recentPhones = (result != null && result.recentPhones() != null && !result.recentPhones().isEmpty())
                ? result.recentPhones()
                : (phone != null ? List.of(phone) : List.of());
        for (ReleaseInfo item : recentPhones) {
            String notes = item.body().isEmpty() ? "包含功能改进与稳定性修复。" : item.body();
            phoneSections.add(new NotesSection("手机端最近更新 · v" + item.version(), notes));
        }

        List<NotesSection> wearSections = new ArrayList<>();
        List<ReleaseInfo> recentWears = (zeppMode || huaweiMode)
                ? List.of()
                : blueOsMode
                ? (wear != null ? List.of(wear) : List.of())
                : ((result != null && result.recentWears() != null && !result.recentWears().isEmpty())
                        ? result.recentWears()
                        : (wear != null ? List.of(wear) : List.of()));
        String wearNotesPrefix = blueOsMode ? "蓝河手表端" : "穿戴端";
        for (ReleaseInfo item : recentWears) {
            boolean isTargetUpdate = wearHasUpdate && wear != null && item.tag().equals(wear.tag());
            String notes = item.body();
            if (notes.isEmpty() && isTargetUpdate) {
                notes = "包含功能改进与稳定性修复。";
            }
            if (notes.isEmpty()) continue;
            String heading = wearNotesPrefix + (isTargetUpdate ? "新版本 · v" : "最近更新 · v") + item.version();
            wearSections.add(new NotesSection(heading, notes));
        }

        List<NotesSection> sections = new ArrayList<>(phoneSections.size() + wearSections.size());
        if (wearHasUpdate) {
            sections.addAll(wearSections);
            sections.addAll(phoneSections);
        } else {
            sections.addAll(phoneSections);
            sections.addAll(wearSections);
        }
        return new ManualCheckDisplay(title, phoneStatusLine, wearStatusLine, errorLine, List.copyOf(sections));
    }

    static String buildPhoneUpdateTitle(ReleaseInfo phone, String installedWear, ReleaseInfo wear) {
        if (wear != null && isNewerVersion(installedWear, wear.version())) {
            return "发现手机与穿戴端新版本";
        }
        return "发现新版口袋车控 v" + phone.version();
    }

    static String buildPhoneUpdateMessage(String installedPhone,
                                          ReleaseInfo phone,
                                          String wearLabel,
                                          String installedWear,
                                          ReleaseInfo wear,
                                          boolean includeUpToDateWear) {
        String label = (wearLabel == null || wearLabel.isBlank()) ? "穿戴端" : wearLabel.trim();
        boolean wearHasUpdate = wear != null && isNewerVersion(installedWear, wear.version());
        String phoneBody = phone.body().isEmpty() ? "包含功能改进与稳定性修复。" : phone.body();

        StringBuilder content = new StringBuilder();
        if (wearHasUpdate) {
            content.append("【手机端】v").append(installedPhone)
                    .append("  →  v").append(phone.version())
                    .append("\n").append(phoneBody);
            content.append("\n\n【").append(label).append("】v").append(installedWear)
                    .append("  →  v").append(wear.version())
                    .append("（").append(wear.tag()).append("）");
            if (!wear.body().isEmpty() && !wear.body().equals(phone.body())) {
                content.append("\n").append(wear.body());
            }
            content.append("\n\n提示：请先更新手机端，安装完成后重新打开应用即可继续更新穿戴端。");
            return content.toString();
        }

        content.append("当前版本：v").append(installedPhone)
                .append("  →  最新版本：v").append(phone.version())
                .append("\n\n").append(phoneBody);
        if (includeUpToDateWear && wear != null && isVersion(installedWear)) {
            content.append("\n\n").append(label)
                    .append("：当前表端 v").append(installedWear)
                    .append("（已是最新 ").append(wear.tag()).append("）");
        }
        return content.toString();
    }

    static String buildWearUpdateMessage(String wearLabel,
                                         String installedWear,
                                         ReleaseInfo wear,
                                         boolean blueOsMode) {
        return buildWearUpdateMessage(wearLabel, installedWear, true, wear, blueOsMode);
    }

    static String buildWearUpdateMessage(String wearLabel,
                                         String installedWear,
                                         boolean liveConnected,
                                         ReleaseInfo wear,
                                         boolean blueOsMode) {
        String label = (wearLabel == null || wearLabel.isBlank())
                ? (blueOsMode ? "vivo / iQOO 蓝河手表" : "腕上车控")
                : wearLabel.trim();
        StringBuilder content = new StringBuilder();
        content.append("发现新版").append(label).append(" ").append(wear.tag());
        if (isVersion(installedWear)) {
            content.append(liveConnected ? "\n当前表端：v" : "\n上次连接：v")
                    .append(installedWear.trim())
                    .append("  →  最新版本：v").append(wear.version());
            if (!liveConnected) {
                content.append("\n（如您刚完成刷入，在穿戴端打开一次「腕上车控」即可自动刷新版本）");
            }
        }
        if (!wear.body().isEmpty()) {
            content.append("\n\n").append(wear.body());
        }
        if (blueOsMode) {
            content.append("\n\n提示：下载 .rpk 安装包后，请先强行停止后台「vivo 运动健康」，再用 OrbitV 安装至手表（安装后恢复运动健康即可）。");
        }
        return content.toString();
    }

    static String buildManualCheckSummary(String installedPhone,
                                          ReleaseInfo phone,
                                          String wearLabel,
                                          String installedWear,
                                          boolean blueOsLegacySeen,
                                          ReleaseInfo wear,
                                          String error) {
        String label = (wearLabel == null || wearLabel.isBlank()) ? "穿戴端" : wearLabel.trim();
        boolean wearHasUpdate = wear != null && isVersion(installedWear)
                && isNewerVersion(installedWear, wear.version());

        StringBuilder msg = new StringBuilder();
        msg.append("手机端当前版本：v").append(installedPhone);
        if (phone != null) {
            msg.append("\n手机端最新版本：").append(phone.tag()).append("（已是最新）");
        } else if (error != null && !error.isBlank()) {
            msg.append("\n").append(error);
        }

        msg.append("\n\n").append(label).append("：");
        if (wear != null) {
            msg.append("最新可用 ").append(wear.tag());
            if (isVersion(installedWear)) {
                msg.append("（当前表端 v").append(installedWear)
                        .append(wearHasUpdate ? "，建议更新）" : "，已是最新）");
            } else if (blueOsLegacySeen) {
                msg.append("（已连接旧版蓝河表端，升级新版后支持自动识别版本号）");
            } else {
                msg.append("（连接一次腕上车控后即可自动记录表端版本）");
            }
            if (!wear.body().isEmpty()) {
                msg.append("\n\n").append(wear.body());
            }
        } else {
            msg.append("暂未获取到版本信息");
        }
        return msg.toString();
    }

    static boolean isSkippedVersion(SharedPreferences prefs, String key, String version) {
        if (prefs == null || !isVersion(version)) return false;
        return version.equals(prefs.getString(key, ""));
    }

    static void skipVersion(SharedPreferences prefs, String key, String version) {
        if (prefs == null || !isVersion(version)) return;
        prefs.edit().putString(key, version).apply();
    }

    static void recordAutoCheck(SharedPreferences prefs, long nowMs, String currentPhoneVersion) {
        if (prefs == null) return;
        SharedPreferences.Editor editor = prefs.edit().putLong(KEY_LAST_AUTO_CHECK_MS, nowMs);
        if (isVersion(currentPhoneVersion)) {
            editor.putString(KEY_LAST_CHECKED_PHONE_VERSION, currentPhoneVersion);
        }
        editor.apply();
    }

    static long lastAutoCheck(SharedPreferences prefs) {
        return prefs == null ? 0L : prefs.getLong(KEY_LAST_AUTO_CHECK_MS, 0L);
    }

    static String lastCheckedPhoneVersion(SharedPreferences prefs) {
        return prefs == null ? "" : prefs.getString(KEY_LAST_CHECKED_PHONE_VERSION, "");
    }

    static String wearDownloadUrl(boolean blueOsMode) {
        return blueOsMode ? VIVO_DOWNLOAD_URL : OFFICIAL_SITE_URL;
    }

    static String sha256SumsUrl(ReleaseInfo release) {
        return MIRROR_BASE + "/" + release.tag() + "/SHA256SUMS.txt";
    }

    static String formatNotes(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String text = raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (text.isEmpty()) return "";
        StringBuilder formatted = new StringBuilder(Math.min(text.length(), MAX_NOTES_CHARS));
        int blankLines = 0;
        for (String rawLine : text.split("\n", -1)) {
            boolean indented = rawLine.startsWith("  ") || rawLine.startsWith("\t");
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
                line = (indented ? "  · " : "• ") + line.substring(2).trim();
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

    static UpdatesManifest parseUpdatesManifest(String json) throws IOException {
        return parseUpdatesManifest(json, false);
    }

    static UpdatesManifest parseUpdatesManifest(String json, boolean preferVivoLite) throws IOException {
        if (json == null || json.isBlank()) throw new IOException("更新清单为空");
        try {
            JSONObject root = new JSONObject(json);
            JSONArray releases = root.getJSONArray("releases");
            List<ReleaseInfo> phoneCandidates = new ArrayList<>();
            List<ReleaseInfo> wearCandidates = new ArrayList<>();
            ReleaseInfo vivo = null;
            for (int i = 0; i < releases.length(); i++) {
                JSONObject item = releases.optJSONObject(i);
                if (item == null) continue;
                if (item.optBoolean("draft") || item.optBoolean("prerelease")) continue;
                String tag = item.optString("tag_name", "").trim();
                String version = versionOfTag(tag);
                if (!isVersion(version)) continue;
                JSONArray assets = item.optJSONArray("assets");
                if (assets == null) continue;

                boolean isPhoneChannel = tag.startsWith(PHONE_TAG_PREFIX) || tag.startsWith("v");
                boolean isWearChannel = tag.startsWith(WEAR_TAG_PREFIX) || tag.startsWith("v");
                boolean isVivoChannel = tag.startsWith(VIVO_TAG_PREFIX);

                if (isPhoneChannel) {
                    ReleaseInfo candidate = findAsset(item, tag, version, assets, false, PHONE_ASSET_NAME);
                    if (candidate != null) {
                        phoneCandidates.add(candidate);
                    }
                }
                if (isWearChannel) {
                    ReleaseInfo candidate = findAsset(item, tag, version, assets, false,
                            WEAR_WATCH_ASSET_NAME, WEAR_BAND_ASSET_NAME, WEAR_LITE_ASSET_NAME);
                    if (candidate != null) {
                        wearCandidates.add(candidate);
                    }
                    ReleaseInfo vivoCandidate = preferVivoLite
                            ? findAsset(item, tag, version, assets, true, WEAR_VIVO_LITE_ASSET_NAME, WEAR_VIVO_ASSET_NAME)
                            : findAsset(item, tag, version, assets, true, WEAR_VIVO_ASSET_NAME);
                    if (vivoCandidate != null && (vivo == null || compareVersions(vivoCandidate.version(), vivo.version()) > 0)) {
                        vivo = vivoCandidate;
                    }
                }
                if (isVivoChannel) {
                    ReleaseInfo vivoCandidate = findVivoRpkAsset(item, tag, version, assets, preferVivoLite);
                    if (vivoCandidate != null && (vivo == null || compareVersions(vivoCandidate.version(), vivo.version()) > 0)) {
                        vivo = vivoCandidate;
                    }
                }
            }
            List<ReleaseInfo> recentPhones = selectRecentReleases(phoneCandidates, PHONE_TAG_PREFIX);
            List<ReleaseInfo> recentWears = selectRecentReleases(wearCandidates, WEAR_TAG_PREFIX);
            ReleaseInfo phone = recentPhones.isEmpty() ? null : recentPhones.get(0);
            ReleaseInfo wear = recentWears.isEmpty() ? null : recentWears.get(0);
            return new UpdatesManifest(phone, wear, vivo, recentPhones, recentWears);
        } catch (JSONException invalid) {
            throw new IOException("更新清单格式无效", invalid);
        }
    }

    private static List<ReleaseInfo> selectRecentReleases(List<ReleaseInfo> candidates, String channelPrefix) {
        if (candidates.isEmpty()) return List.of();
        List<ReleaseInfo> sorted = new ArrayList<>(candidates);
        sorted.sort((left, right) -> {
            int versionOrder = compareVersions(right.version(), left.version());
            if (versionOrder != 0) return versionOrder;
            boolean leftPrefixed = left.tag().startsWith(channelPrefix);
            boolean rightPrefixed = right.tag().startsWith(channelPrefix);
            return Boolean.compare(rightPrefixed, leftPrefixed);
        });
        boolean preferDedicatedChannel = sorted.get(0).tag().startsWith(channelPrefix);
        List<ReleaseInfo> selected = new ArrayList<>(Math.min(MAX_RECENT_RELEASES, sorted.size()));
        Set<String> seenVersions = new HashSet<>();
        for (ReleaseInfo item : sorted) {
            if (preferDedicatedChannel && !item.tag().startsWith(channelPrefix)) continue;
            if (!seenVersions.add(item.version())) continue;
            selected.add(item);
            if (selected.size() >= MAX_RECENT_RELEASES) break;
        }
        return List.copyOf(selected);
    }

    static ReleaseInfo parseVivoManifest(String json) throws IOException {
        return parseVivoManifest(json, false);
    }

    static ReleaseInfo parseVivoManifest(String json, boolean preferLite) throws IOException {
        if (json == null || json.isBlank()) throw new IOException("蓝河手表更新清单为空");
        try {
            JSONObject item = new JSONObject(json);
            if (item.optBoolean("draft")) throw new IOException("暂无可用的蓝河手表版本");
            String tag = item.optString("tag_name", "").trim();
            if (!tag.startsWith(VIVO_TAG_PREFIX)) throw new IOException("蓝河手表版本标签无效");
            String version = versionOfTag(tag);
            if (!isVersion(version)) throw new IOException("蓝河手表版本号无效");
            JSONArray assets = item.optJSONArray("assets");
            if (assets == null) throw new IOException("蓝河手表清单缺少安装包");
            ReleaseInfo candidate = findVivoRpkAsset(item, tag, version, assets, preferLite);
            if (candidate != null) return candidate;
            throw new IOException("蓝河手表清单未包含有效 RPK 安装包");
        } catch (JSONException invalid) {
            throw new IOException("蓝河手表更新清单格式无效", invalid);
        }
    }

    static ReleaseInfo parseInstallerManifest(String json) throws IOException {
        if (json == null || json.isBlank()) throw new IOException("安装助手清单为空");
        try {
            JSONObject item = new JSONObject(json);
            if (item.optBoolean("draft") || item.optBoolean("prerelease")) {
                throw new IOException("暂无可用的安装助手正式版");
            }
            String tag = item.optString("tag_name", "").trim();
            if (!tag.startsWith(INSTALLER_TAG_PREFIX) && !tag.startsWith("v")) {
                throw new IOException("安装助手版本标签无效");
            }
            String version = versionOfTag(tag);
            if (!isVersion(version)) throw new IOException("安装助手版本号无效");
            JSONArray assets = item.optJSONArray("assets");
            if (assets == null) throw new IOException("安装助手清单缺少安装包");
            ReleaseInfo candidate = findAsset(item, tag, version, assets, false, INSTALLER_ASSET_NAME);
            if (candidate != null) return candidate;
            throw new IOException("安装助手清单未包含有效 APK 安装包");
        } catch (JSONException invalid) {
            throw new IOException("安装助手清单格式无效", invalid);
        }
    }

    static List<String> selectNewestInstallerTagsFromRefs(String refsJson) throws IOException {
        if (refsJson == null || refsJson.isBlank()) return List.of();
        try {
            JSONArray refs = new JSONArray(refsJson);
            String refPrefix = "refs/tags/" + INSTALLER_TAG_PREFIX;
            List<String> tags = new ArrayList<>();
            for (int i = 0; i < refs.length(); i++) {
                JSONObject ref = refs.optJSONObject(i);
                if (ref == null) continue;
                String name = ref.optString("ref", "").trim();
                if (name.startsWith(refPrefix)) {
                    String ver = name.substring(refPrefix.length());
                    if (isVersion(ver)) {
                        tags.add(name.substring("refs/tags/".length()));
                    }
                }
            }
            tags.sort((left, right) -> compareVersions(versionOfTag(right), versionOfTag(left)));
            return List.copyOf(tags);
        } catch (JSONException invalid) {
            throw new IOException("安装助手标签列表格式无效", invalid);
        }
    }

    private static ReleaseInfo findVivoRpkAsset(JSONObject item,
                                                String tag,
                                                String version,
                                                JSONArray assets,
                                                boolean preferLite) {
        String versionedStandard = "wrist-car-control-vivo-" + version + ".rpk";
        String versionedLite = "wrist-car-control-vivo-lite-" + version + ".rpk";
        ReleaseInfo exact = preferLite
                ? findAsset(item, tag, version, assets, true,
                        WEAR_VIVO_LITE_ASSET_NAME, versionedLite, WEAR_VIVO_ASSET_NAME, versionedStandard)
                : findAsset(item, tag, version, assets, true,
                        WEAR_VIVO_ASSET_NAME, versionedStandard);
        if (exact != null) return exact;
        ReleaseInfo fallback = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            String name = asset.optString("name", "").trim();
            if (!name.endsWith(".rpk") || !"uploaded".equals(asset.optString("state"))) continue;
            long size = asset.optLong("size", 0L);
            String digest = normalizeDigest(asset.optString("digest", ""));
            String url = asset.optString("browser_download_url", "").trim();
            if (size <= 0 || size > MAX_APK_BYTES || digest.isEmpty() || !isAllowedAssetUrl(tag, name, url)) continue;
            boolean isLiteAsset = name.contains("-lite");
            ReleaseInfo candidate = new ReleaseInfo(tag, version, item.optString("name", "").trim(),
                    formatNotes(item.optString("body", "")), name, size, digest, url, true);
            if (isLiteAsset == preferLite) return candidate;
            if (fallback == null) fallback = candidate;
        }
        return fallback;
    }

    private static ReleaseInfo findAsset(JSONObject release,
                                         String tag,
                                         String version,
                                         JSONArray assets,
                                         boolean isVivo,
                                         String... candidateNames) {
        for (String targetName : candidateNames) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset == null || !targetName.equals(asset.optString("name"))) continue;
                if (!"uploaded".equals(asset.optString("state"))) continue;
                long size = asset.optLong("size", 0L);
                String digest = normalizeDigest(asset.optString("digest", ""));
                String url = asset.optString("browser_download_url", "").trim();
                if (size <= 0 || size > MAX_APK_BYTES || digest.isEmpty() || !isAllowedAssetUrl(tag, targetName, url)) {
                    continue;
                }
                return new ReleaseInfo(
                        tag,
                        version,
                        release.optString("name", "").trim(),
                        formatNotes(release.optString("body", "")),
                        targetName,
                        size,
                        digest,
                        url,
                        isVivo
                );
            }
        }
        return null;
    }

    private static String normalizeDigest(String raw) {
        if (raw == null) return "";
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith("sha256:")) value = value.substring(7);
        return value.matches("[0-9a-f]{64}") ? value : "";
    }

    static boolean isAllowedAssetUrl(String tag, String assetName, String url) {
        if (tag == null || assetName == null || url == null) return false;
        String suffix = tag + "/" + assetName;
        return (MIRROR_BASE + "/" + suffix).equals(url)
                || (DOWNLOAD_GITHUB + suffix).equals(url)
                || (LEGACY_DOWNLOAD_GITHUB + suffix).equals(url);
    }

    static boolean isAllowedHost(String host) {
        if (host == null) return false;
        String lower = host.toLowerCase(Locale.ROOT);
        return lower.equals("car.otrong.com")
                || lower.equals("github.com")
                || lower.equals("api.github.com")
                || lower.equals("release-assets.githubusercontent.com")
                || lower.equals("objects.githubusercontent.com");
    }

    /**
     * Parses standard sha256sum output ("<hex>  <file>" or "<hex> *<file>") and returns
     * the lowercase 64-character SHA-256 hex string for targetFileName, or "".
     */
    static String parseSha256Sums(String text, String targetFileName) {
        if (text == null || text.isEmpty() || targetFileName == null || targetFileName.isEmpty()) {
            return "";
        }
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        for (String rawLine : normalized.split("\n")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int sep = -1;
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (c == ' ' || c == '\t') {
                    sep = i;
                    break;
                }
            }
            if (sep != 64) continue;
            String hex = line.substring(0, 64).toLowerCase(Locale.ROOT);
            if (!hex.matches("[0-9a-f]{64}")) continue;
            String file = line.substring(sep).trim();
            if (file.startsWith("*")) file = file.substring(1).trim();
            if (targetFileName.equals(file)) return hex;
        }
        return "";
    }

    static boolean verifySha256(String actualHex, String expectedHex) {
        String actual = normalizeDigest(actualHex);
        String expected = normalizeDigest(expectedHex);
        if (actual.isEmpty() || expected.isEmpty()) return false;
        return MessageDigest.isEqual(
                actual.getBytes(StandardCharsets.US_ASCII),
                expected.getBytes(StandardCharsets.US_ASCII));
    }

    static String sha256Hex(byte[] data) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            return toHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    static String sha256Hex(File file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = new FileInputStream(file)) {
                byte[] buffer = new byte[16 * 1024];
                for (int count; (count = input.read(buffer)) != -1; ) {
                    digest.update(buffer, 0, count);
                }
            }
            return toHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private static String toHex(byte[] bytes) {
        char[] digits = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int value = bytes[i] & 0xFF;
            out[i * 2] = digits[value >>> 4];
            out[i * 2 + 1] = digits[value & 0x0F];
        }
        return new String(out);
    }

    /**
     * Checks whether the downloaded APK is signing-compatible with the installed app.
     * Both sets should include getApkContentsSigners() and (when single-signer) the full
     * getSigningCertificateHistory() so APK v3.1 rotated keys match seamlessly across
     * API 24-32 (legacy cert) and API 33+ (rotated cert + lineage history).
     */
    static boolean verifySigningCompatibility(Set<String> installedCerts, Set<String> archiveCerts) {
        if (installedCerts == null || installedCerts.isEmpty()
                || archiveCerts == null || archiveCerts.isEmpty()) {
            return false;
        }
        for (String cert : archiveCerts) {
            String normalized = normalizeDigest(cert);
            if (!normalized.isEmpty() && installedCerts.contains(normalized)) {
                return true;
            }
        }
        return false;
    }

    static Set<String> extractSigningCertSha256s(SigningInfo signingInfo) {
        Set<String> result = new HashSet<>();
        if (signingInfo == null) return result;
        addSignatures(result, signingInfo.getApkContentsSigners());
        if (!signingInfo.hasMultipleSigners()) {
            addSignatures(result, signingInfo.getSigningCertificateHistory());
        }
        return result;
    }

    private static void addSignatures(Set<String> out, Signature[] signatures) {
        if (signatures == null) return;
        for (Signature signature : signatures) {
            if (signature == null) continue;
            out.add(sha256Hex(signature.toByteArray()));
        }
    }

    static String verifyApkPackageAndSignature(Context context,
                                               File apkFile,
                                               String expectedPackageName,
                                               long currentVersionCode) {
        PackageManager pm = context.getPackageManager();
        PackageInfo archive = pm.getPackageArchiveInfo(
                apkFile.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
        if (archive == null) return "无法解析下载的 APK 安装包";
        if (!expectedPackageName.equals(archive.packageName)) {
            return "安装包名不匹配（预期 " + expectedPackageName + "）";
        }
        long archiveCode = archive.getLongVersionCode();
        if (archiveCode < currentVersionCode) {
            return "安装包构建号（#" + archiveCode + "）低于当前版本（#" + currentVersionCode + "），无法覆盖升级";
        }
        PackageInfo installed;
        try {
            installed = pm.getPackageInfo(expectedPackageName, PackageManager.GET_SIGNING_CERTIFICATES);
        } catch (PackageManager.NameNotFoundException missing) {
            return "未能读取当前已安装应用信息";
        }
        Set<String> installedCerts = extractSigningCertSha256s(installed.signingInfo);
        Set<String> archiveCerts = extractSigningCertSha256s(archive.signingInfo);
        if (archiveCerts.isEmpty()) return "下载的安装包缺少有效签名";
        if (!verifySigningCompatibility(installedCerts, archiveCerts)) {
            return "安装包签名与当前应用不兼容，已阻止安装";
        }
        return null;
    }

    /**
     * Verifies a downloaded {@code wrist-car-control-installer.apk} (which uses an isolated
     * installer keystore). Allows fresh installation when not yet present on the phone, and
     * enforces versionCode + certificate compatibility when upgrading an existing installer.
     */
    static String verifyInstallerApkPackageAndSignature(Context context, File apkFile) {
        PackageManager pm = context.getPackageManager();
        PackageInfo archive = pm.getPackageArchiveInfo(
                apkFile.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
        if (archive == null) return "无法解析下载的安装助手 APK";
        if (!INSTALLER_PACKAGE.equals(archive.packageName)) {
            return "安装助手包名不匹配（预期 " + INSTALLER_PACKAGE + "）";
        }
        long archiveCode = archive.getLongVersionCode();
        if (archiveCode <= 0) return "安装助手构建号无效";
        Set<String> archiveCerts = extractSigningCertSha256s(archive.signingInfo);
        if (archiveCerts.isEmpty()) return "下载的安装助手缺少有效签名";
        try {
            PackageInfo installed = pm.getPackageInfo(INSTALLER_PACKAGE, PackageManager.GET_SIGNING_CERTIFICATES);
            if (archiveCode < installed.getLongVersionCode()) {
                return "安装助手构建号（#" + archiveCode + "）低于已安装版本（#" + installed.getLongVersionCode() + "）";
            }
            Set<String> installedCerts = extractSigningCertSha256s(installed.signingInfo);
            if (!verifySigningCompatibility(installedCerts, archiveCerts)) {
                return "安装助手签名与本机已装版本不兼容，请先卸载旧版安装助手后重试";
            }
        } catch (PackageManager.NameNotFoundException freshInstall) {
            // Fresh installation: SHA-256 against official SHA256SUMS.txt was already verified.
        }
        return null;
    }

    /**
     * Verifies a pre-cached {@code wrist-car-control-watch.apk} before relaying it over
     * Bluetooth SPP: enforces {@link #WATCH_PACKAGE} package identity, positive versionCode,
     * and signing certificate lineage compatibility with the installed phone companion app.
     */
    static String verifyWatchApkPackageAndCompanionSignature(Context context, File apkFile) {
        PackageManager pm = context.getPackageManager();
        PackageInfo archive = pm.getPackageArchiveInfo(
                apkFile.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
        if (archive == null) return "无法解析下载的手表 APK";
        if (!WATCH_PACKAGE.equals(archive.packageName)) {
            return "手表安装包名不匹配（预期 " + WATCH_PACKAGE + "）";
        }
        if (archive.getLongVersionCode() <= 0L) {
            return "手表安装包构建号无效";
        }
        Set<String> archiveCerts = extractSigningCertSha256s(archive.signingInfo);
        if (archiveCerts.isEmpty()) return "下载的手表安装包缺少有效签名";
        try {
            PackageInfo companion = pm.getPackageInfo(
                    context.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            Set<String> companionCerts = extractSigningCertSha256s(companion.signingInfo);
            if (!verifySigningCompatibility(companionCerts, archiveCerts)) {
                return "手表安装包签名与当前手机伴侣端不匹配，已拦截异常包";
            }
        } catch (PackageManager.NameNotFoundException missing) {
            return "未能读取手机端签名信息";
        }
        return null;
    }

    static CheckResult fetchLatest(boolean blueOsMode) {
        return fetchLatest(blueOsMode, false);
    }

    static CheckResult fetchLatest(boolean blueOsMode, boolean preferVivoLite) {
        ReleaseInfo phone = null;
        ReleaseInfo wear = null;
        ReleaseInfo vivo = null;
        List<ReleaseInfo> recentPhones = List.of();
        List<ReleaseInfo> recentWears = List.of();
        String error = null;

        try {
            String mainJson = new String(
                    httpGetBytes(UPDATES_MANIFEST_URL, MAX_MANIFEST_BYTES, METADATA_TIMEOUT_SECONDS),
                    StandardCharsets.UTF_8);
            UpdatesManifest manifest = parseUpdatesManifest(mainJson, preferVivoLite);
            phone = manifest.phone();
            wear = manifest.wear();
            vivo = manifest.vivo();
            recentPhones = manifest.recentPhones();
            recentWears = manifest.recentWears();
        } catch (IOException failed) {
            error = "检查更新失败：" + safeReason(failed);
        }

        if (blueOsMode && vivo == null) {
            try {
                String vivoJson = new String(
                        httpGetBytes(VIVO_MANIFEST_URL, MAX_MANIFEST_BYTES, METADATA_TIMEOUT_SECONDS),
                        StandardCharsets.UTF_8);
                vivo = parseVivoManifest(vivoJson, preferVivoLite);
            } catch (IOException failed) {
                if (error == null) error = "蓝河手表更新信息暂不可用：" + safeReason(failed);
            }
        }
        return new CheckResult(phone, wear, vivo, recentPhones, recentWears, error);
    }

    static ReleaseInfo fetchLatestInstaller() throws IOException {
        IOException primaryFailure;
        try {
            String mirrorJson = new String(
                    httpGetBytes(INSTALLER_MANIFEST_URL, MAX_MANIFEST_BYTES, METADATA_TIMEOUT_SECONDS),
                    StandardCharsets.UTF_8);
            return parseInstallerManifest(mirrorJson);
        } catch (IOException mirrorFailed) {
            primaryFailure = mirrorFailed;
        }
        try {
            String refsJson = new String(
                    httpGetBytes(GITHUB_INSTALLER_REFS_URL, MAX_MANIFEST_BYTES, METADATA_TIMEOUT_SECONDS),
                    StandardCharsets.UTF_8);
            List<String> tags = selectNewestInstallerTagsFromRefs(refsJson);
            for (int i = 0; i < Math.min(3, tags.size()); i++) {
                String tag = tags.get(i);
                try {
                    String releaseJson = new String(
                            httpGetBytes(GITHUB_RELEASE_BY_TAG_URL + tag, MAX_MANIFEST_BYTES, METADATA_TIMEOUT_SECONDS),
                            StandardCharsets.UTF_8);
                    ReleaseInfo parsed = parseInstallerManifest(releaseJson);
                    if (tag.equals(parsed.tag())) return parsed;
                } catch (IOException unpublished) {
                    // Tag may exist before release assets finish uploading.
                }
            }
        } catch (IOException githubFailed) {
            primaryFailure.addSuppressed(githubFailed);
        }
        throw new IOException("未能获取安装助手下载清单：" + safeReason(primaryFailure), primaryFailure);
    }

    static void downloadAndVerifyPhoneApk(ReleaseInfo release,
                                          File destFile,
                                          ProgressListener progress,
                                          AtomicBoolean cancelled) throws IOException {
        if (cancelled.get()) throw new IOException("已取消下载");
        String sumsUrl = sha256SumsUrl(release);
        String sumsText = new String(
                httpGetBytes(sumsUrl, MAX_SHA256_SUMS_BYTES, METADATA_TIMEOUT_SECONDS),
                StandardCharsets.UTF_8);
        String expectedSha = parseSha256Sums(sumsText, release.assetName());
        if (expectedSha.isEmpty()) {
            throw new IOException("SHA256SUMS.txt 中未找到 " + release.assetName() + " 的校验值");
        }
        if (!release.digestSha256().isEmpty() && !verifySha256(expectedSha, release.digestSha256())) {
            throw new IOException("更新清单与 SHA256SUMS.txt 校验值不一致");
        }
        if (cancelled.get()) throw new IOException("已取消下载");

        File parent = destFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建更新缓存目录");
        }
        File tempFile = new File(parent, destFile.getName() + ".part");
        try {
            downloadToFile(release.downloadUrl(), tempFile, release.assetSize(), progress, cancelled);
            if (release.assetSize() > 0 && tempFile.length() != release.assetSize()) {
                throw new IOException("安装包大小校验失败（预期 " + release.assetSize() + " 字节）");
            }
            String actualSha = sha256Hex(tempFile);
            if (!verifySha256(actualSha, expectedSha)) {
                throw new IOException("安装包 SHA-256 校验失败，文件可能已损坏");
            }
            if (destFile.exists() && !destFile.delete()) {
                throw new IOException("无法替换旧的更新缓存文件");
            }
            if (!tempFile.renameTo(destFile)) {
                throw new IOException("保存已校验的安装包失败");
            }
        } finally {
            if (tempFile.exists()) tempFile.delete();
        }
    }

    private static byte[] httpGetBytes(String source, int maxSize, int timeoutSeconds) throws IOException {
        URL url = new URL(source);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        for (int redirect = 0; redirect < 4; redirect++) {
            validateUrl(url);
            HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(20_000);
            connection.setRequestProperty("User-Agent", "Pocket-Car-Control-Android");
            try {
                checkDeadline(deadline, null);
                int status = connection.getResponseCode();
                if (isRedirect(status)) {
                    String location = connection.getHeaderField("Location");
                    if (location == null || location.isEmpty()) throw new IOException("重定向地址缺失");
                    url = new URL(url, location);
                    continue;
                }
                if (status != 200) throw new IOException("服务器返回 HTTP " + status);
                try (InputStream input = connection.getInputStream()) {
                    ByteArrayOutputStream output = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    for (int count; (count = input.read(buffer)) != -1; ) {
                        checkDeadline(deadline, null);
                        if (count > maxSize - output.size()) throw new IOException("响应内容超出大小限制");
                        output.write(buffer, 0, count);
                    }
                    return output.toByteArray();
                }
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("重定向次数过多");
    }

    private static void downloadToFile(String source,
                                       File target,
                                       long expectedSize,
                                       ProgressListener progress,
                                       AtomicBoolean cancelled) throws IOException {
        URL url = new URL(source);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(DOWNLOAD_TIMEOUT_SECONDS);
        for (int redirect = 0; redirect < 4; redirect++) {
            validateUrl(url);
            HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(12_000);
            connection.setReadTimeout(30_000);
            connection.setRequestProperty("User-Agent", "Pocket-Car-Control-Android");
            try {
                checkDeadline(deadline, cancelled);
                int status = connection.getResponseCode();
                if (isRedirect(status)) {
                    String location = connection.getHeaderField("Location");
                    if (location == null || location.isEmpty()) throw new IOException("下载地址缺失");
                    url = new URL(url, location);
                    continue;
                }
                if (status != 200) throw new IOException("下载服务器返回 HTTP " + status);
                long contentLength = connection.getContentLengthLong();
                long total = expectedSize > 0 ? expectedSize : Math.max(0L, contentLength);
                long downloaded = 0L;
                int lastPercent = -1;
                try (InputStream input = connection.getInputStream();
                     FileOutputStream output = new FileOutputStream(target)) {
                    byte[] buffer = new byte[16 * 1024];
                    for (int count; (count = input.read(buffer)) != -1; ) {
                        checkDeadline(deadline, cancelled);
                        if (downloaded + count > MAX_APK_BYTES) {
                            throw new IOException("安装包超出允许大小");
                        }
                        output.write(buffer, 0, count);
                        downloaded += count;
                        if (progress != null) {
                            int percent = total > 0 ? (int) Math.min(100L, (downloaded * 100L) / total) : -1;
                            if (percent != lastPercent || percent == 100) {
                                lastPercent = percent;
                                progress.onProgress(percent, downloaded, total);
                            }
                        }
                    }
                }
                return;
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("下载跳转次数过多");
    }

    private static void validateUrl(URL url) throws IOException {
        if (!"https".equals(url.getProtocol())
                || url.getUserInfo() != null
                || (url.getPort() != -1 && url.getPort() != 443)
                || !isAllowedHost(url.getHost())) {
            throw new IOException("下载地址不受信任");
        }
    }

    private static boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private static void checkDeadline(long deadline, AtomicBoolean cancelled) throws IOException {
        if (cancelled != null && cancelled.get()) throw new IOException("已取消下载");
        if (Thread.currentThread().isInterrupted() || System.nanoTime() - deadline >= 0) {
            throw new IOException("网络连接超时");
        }
    }

    private static String safeReason(IOException error) {
        String message = error == null ? "" : error.getMessage();
        return (message == null || message.isBlank()) ? "网络请求失败" : message;
    }

    static boolean isTimeoutError(String raw) {
        if (raw == null || raw.isEmpty()) return false;
        String lower = raw.toLowerCase(Locale.ROOT);
        return lower.contains("超时")
                || lower.contains("timed out")
                || lower.contains("timeout")
                || lower.contains("time out");
    }

    static boolean isTimeoutException(Throwable error) {
        if (error == null) return false;
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        return scanTimeoutChain(error, visited, 0);
    }

    private static boolean scanTimeoutChain(Throwable cur, Set<Throwable> visited, int depth) {
        if (cur == null || depth > 16 || !visited.add(cur)) return false;
        if (cur instanceof SocketTimeoutException || cur instanceof TimeoutException) {
            return true;
        }
        if (!(cur instanceof InterruptedException)) {
            if (cur instanceof InterruptedIOException && isTimeoutError(cur.getMessage())) {
                return true;
            }
            if (isTimeoutError(cur.getMessage())) {
                return true;
            }
        }
        if (scanTimeoutChain(cur.getCause(), visited, depth + 1)) {
            return true;
        }
        for (Throwable sup : cur.getSuppressed()) {
            if (scanTimeoutChain(sup, visited, depth + 1)) {
                return true;
            }
        }
        return false;
    }

    static boolean hasSystemInstallTimedOut(boolean awaitingInstallerReturn,
                                            boolean installerInstalled,
                                            long startedElapsedMs,
                                            long nowElapsedMs,
                                            long timeoutMs) {
        return awaitingInstallerReturn
                && !installerInstalled
                && startedElapsedMs > 0L
                && timeoutMs > 0L
                && nowElapsedMs >= startedElapsedMs
                && (nowElapsedMs - startedElapsedMs) >= timeoutMs;
    }

    static String formatDownloadFailureTitle(boolean installerApk, boolean timedOut) {
        if (installerApk) {
            return timedOut ? "安装助手下载超时" : "安装助手下载未完成";
        }
        return timedOut ? "安装包下载超时" : "下载或校验未完成";
    }

    static String formatDownloadFailureMessage(String reason, boolean installerApk, boolean timedOut) {
        String clean = (reason == null || reason.trim().isEmpty()) ? "下载或校验未完成" : reason.trim();
        if (timedOut) {
            String target = installerApk ? "「车控安装助手」与穿戴全套安装包" : "「口袋车控」全套安装包";
            return clean + "\n\n当前在线直连响应超时，可直接跳转夸克网盘高速获取最新" + target + "（保存整包后即可直接下载安装）。";
        }
        if (installerApk) {
            return clean + "\n\n你也可以直接跳转夸克网盘获取最新「车控安装助手」与全套离线安装包。";
        }
        return clean + "\n\n你也可以跳转夸克网盘或前往官网手动下载最新安装包。";
    }

    static String formatInstallerSystemInstallTimeoutMessage() {
        return "系统安装程序长时间未完成「车控安装助手」安装（如遇系统安全守护扫描卡顿或拦截，可直接跳转夸克网盘保存最新 APK 手动点击安装）。";
    }
}
