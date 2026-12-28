package com.otrong.carcontrol.installer;

import android.content.SharedPreferences;

/**
 * Pure-Java dual-track release channel policy ({@code STABLE} vs {@code PREVIEW}) for
 * {@code 车控安装助手}.
 *
 * <p>Guarantees 100% physical isolation for default {@link Channel#STABLE} users while allowing
 * opt-in {@link Channel#PREVIEW} testers to receive {@code *-rc.N} prereleases from
 * {@code updates/preview.json} and automatically rejoin the stable track once a preview build is
 * promoted or superseded by a newer stable release.
 */
final class UpdateChannel {
    static final String KEY_RELEASE_CHANNEL = "releaseChannel";
    static final String KEY_PREVIEW_CONSENT_AT_MS = "previewConsentAtMs";

    enum Channel {
        STABLE("stable"),
        PREVIEW("preview");

        final String key;

        Channel(String key) {
            this.key = key;
        }

        boolean isPreview() {
            return this == PREVIEW;
        }

        static Channel fromKey(String raw) {
            if (raw != null && PREVIEW.key.equalsIgnoreCase(raw.trim())) {
                return PREVIEW;
            }
            return STABLE;
        }
    }

    private UpdateChannel() {}

    static Channel load(SharedPreferences prefs) {
        if (prefs == null) return Channel.STABLE;
        return Channel.fromKey(prefs.getString(KEY_RELEASE_CHANNEL, Channel.STABLE.key));
    }

    static boolean hasPreviewHistory(SharedPreferences prefs) {
        return prefs != null && prefs.getLong(KEY_PREVIEW_CONSENT_AT_MS, 0L) > 0L;
    }

    static void save(SharedPreferences prefs, Channel channel, long nowMs) {
        if (prefs == null) return;
        Channel target = channel == null ? Channel.STABLE : channel;
        SharedPreferences.Editor editor = prefs.edit().putString(KEY_RELEASE_CHANNEL, target.key);
        if (target == Channel.PREVIEW && prefs.getLong(KEY_PREVIEW_CONSENT_AT_MS, 0L) <= 0L) {
            editor.putLong(KEY_PREVIEW_CONSENT_AT_MS, Math.max(1L, nowMs));
        }
        editor.apply();
    }

    /**
     * Deterministically picks the effective release for a single target between {@code stable}
     * and {@code preview}:
     * <ul>
     *   <li>In {@link Channel#STABLE}, always returns {@code stable}.</li>
     *   <li>In {@link Channel#PREVIEW}, falls back to {@code stable} whenever {@code preview} is
     *       absent, requires a newer installer build ({@code minInstallerCode}), or has already
     *       been matched/superseded by {@code stable}.</li>
     * </ul>
     */
    static GitHubRelease.Release selectEffectiveRelease(GitHubRelease.Release stable,
                                                        GitHubRelease.Release preview,
                                                        Channel channel,
                                                        int selfInstallerCode) {
        if (channel != Channel.PREVIEW || preview == null) {
            return stable;
        }
        if (preview.minInstallerCode() > 0 && selfInstallerCode > 0
                && selfInstallerCode < preview.minInstallerCode()) {
            return stable;
        }
        if (stable == null) {
            return preview;
        }
        int semOrder = GitHubRelease.compareVersions(preview.version(), stable.version());
        if (semOrder > 0) {
            return preview;
        }
        if (semOrder < 0) {
            return stable;
        }
        if (preview.versionCode() > 0 && stable.versionCode() > 0
                && preview.versionCode() > stable.versionCode()) {
            return preview;
        }
        return stable;
    }

    /**
     * Deterministically picks the effective self-update installer asset between {@code stable}
     * and {@code preview}.
     */
    static GitHubRelease.Asset selectEffectiveInstaller(GitHubRelease.Asset stable,
                                                        GitHubRelease.Asset preview,
                                                        Channel channel) {
        if (channel != Channel.PREVIEW || preview == null) {
            return stable;
        }
        if (stable == null) {
            return preview;
        }
        int semOrder = GitHubRelease.compareVersions(preview.version(), stable.version());
        if (semOrder > 0) {
            return preview;
        }
        if (semOrder < 0) {
            return stable;
        }
        if (preview.versionCode() > 0 && stable.versionCode() > 0
                && preview.versionCode() > stable.versionCode()) {
            return preview;
        }
        return stable;
    }
}
