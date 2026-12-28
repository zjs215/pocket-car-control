package com.otrong.carcontrol.installer;

import java.io.IOException;

record AppUpdate(String available, boolean online, Comparison comparison,
                 boolean preview, int availableCode, String previewBadge) {
    AppUpdate(String available, boolean online, Comparison comparison) {
        this(available, online, comparison, false, 0, "");
    }

    record Installed(String version, long code) {
        String label() { return version.isEmpty() ? "#" + code : "v" + version; }
    }

    enum Comparison { UPDATE, CURRENT, UNKNOWN, CODE_CONFLICT, AHEAD_PREVIEW }

    String displayVersion() {
        if (!preview || available == null || available.isEmpty()) {
            return available;
        }
        String badge = (previewBadge == null || previewBadge.isEmpty()) ? "RC" : previewBadge;
        if (availableCode > 0) {
            return available + " (" + badge + " · #" + availableCode + ")";
        }
        return available + " (" + badge + ")";
    }

    static AppUpdate compare(BundledPackages.Package bundled, GitHubRelease.Release release,
                             InstallTarget target, Installed installed) {
        return compare(bundled, release, target, installed, UpdateChannel.Channel.STABLE, false);
    }

    static AppUpdate compare(BundledPackages.Package bundled,
                             GitHubRelease.Release release,
                             InstallTarget target,
                             Installed installed,
                             UpdateChannel.Channel activeChannel,
                             boolean hasPreviewHistory) {
        GitHubRelease.Asset asset = newerAsset(bundled, release, target);
        boolean newerOnline = asset != null;
        if (bundled == null && !newerOnline) {
            return new AppUpdate("", false, Comparison.UNKNOWN);
        }
        String available = newerOnline ? asset.version() : bundled.version();
        boolean isPreview = newerOnline && asset.isPreview();
        int onlineCode = newerOnline ? asset.versionCode() : 0;
        String badge = newerOnline ? asset.previewBadge() : "";
        if (installed == null) {
            return new AppUpdate(available, newerOnline, Comparison.UNKNOWN, isPreview, onlineCode, badge);
        }

        if (bundled == null) {
            if (GitHubRelease.isVersion(installed.version())) {
                int versionOrder = GitHubRelease.compareVersions(available, installed.version());
                if (versionOrder > 0) {
                    if (onlineCode > 0 && installed.code() > onlineCode) {
                        return new AppUpdate(available, true, Comparison.CODE_CONFLICT, isPreview, onlineCode, badge);
                    }
                    return new AppUpdate(available, true, Comparison.UPDATE, isPreview, onlineCode, badge);
                }
                if (versionOrder == 0 && onlineCode > 0 && installed.code() > 0) {
                    if (onlineCode > installed.code()) {
                        return new AppUpdate(available, true, Comparison.UPDATE, isPreview, onlineCode, badge);
                    }
                    if (installed.code() > onlineCode
                            && activeChannel == UpdateChannel.Channel.STABLE && hasPreviewHistory) {
                        return new AppUpdate(available, true, Comparison.AHEAD_PREVIEW, false, onlineCode, badge);
                    }
                }
                if (versionOrder < 0 && activeChannel == UpdateChannel.Channel.STABLE && hasPreviewHistory) {
                    return new AppUpdate(available, true, Comparison.AHEAD_PREVIEW, false, onlineCode, badge);
                }
                return new AppUpdate(available, true, Comparison.CURRENT, isPreview, onlineCode, badge);
            }
            if (onlineCode > 0 && installed.code() > 0 && onlineCode > installed.code()) {
                return new AppUpdate(available, true, Comparison.UPDATE, isPreview, onlineCode, badge);
            }
            return new AppUpdate(available, true, Comparison.UNKNOWN, isPreview, onlineCode, badge);
        }

        int codeOrder = Long.compare(bundled.versionCode(), installed.code());
        if (GitHubRelease.isVersion(installed.version())) {
            int versionOrder = GitHubRelease.compareVersions(available, installed.version());
            if (versionOrder > 0 && !newerOnline && codeOrder < 0) {
                return new AppUpdate(available, false, Comparison.CODE_CONFLICT, false, 0, "");
            }
            if (newerOnline) {
                if (versionOrder > 0) {
                    if (onlineCode > 0 && installed.code() > onlineCode) {
                        return new AppUpdate(available, true, Comparison.CODE_CONFLICT, isPreview, onlineCode, badge);
                    }
                    return new AppUpdate(available, true, Comparison.UPDATE, isPreview, onlineCode, badge);
                }
                if (versionOrder == 0 && onlineCode > 0 && installed.code() > 0) {
                    if (onlineCode > installed.code()) {
                        return new AppUpdate(available, true, Comparison.UPDATE, isPreview, onlineCode, badge);
                    }
                    if (installed.code() > onlineCode
                            && activeChannel == UpdateChannel.Channel.STABLE && hasPreviewHistory) {
                        return new AppUpdate(available, true, Comparison.AHEAD_PREVIEW, false, onlineCode, badge);
                    }
                }
                if (versionOrder < 0 && activeChannel == UpdateChannel.Channel.STABLE && hasPreviewHistory) {
                    return new AppUpdate(available, true, Comparison.AHEAD_PREVIEW, false, onlineCode, badge);
                }
                return new AppUpdate(available, true, Comparison.CURRENT, isPreview, onlineCode, badge);
            }
            if (versionOrder < 0 && activeChannel == UpdateChannel.Channel.STABLE && hasPreviewHistory) {
                return new AppUpdate(available, false, Comparison.AHEAD_PREVIEW, false, 0, "");
            }
            if (versionOrder != 0) {
                return new AppUpdate(available, false,
                        versionOrder > 0 ? Comparison.UPDATE : Comparison.CURRENT, false, 0, "");
            }
        }
        if (!newerOnline) {
            return new AppUpdate(available, false, codeOrder > 0 ? Comparison.UPDATE : Comparison.CURRENT);
        }
        if (onlineCode > 0 && installed.code() > 0) {
            return new AppUpdate(available, true,
                    onlineCode > installed.code() ? Comparison.UPDATE : Comparison.CURRENT,
                    isPreview, onlineCode, badge);
        }
        return new AppUpdate(available, true, codeOrder >= 0 ? Comparison.UPDATE : Comparison.UNKNOWN,
                isPreview, onlineCode, badge);
    }

    static GitHubRelease.Asset newerAsset(BundledPackages.Package bundled, GitHubRelease.Release release,
                                          InstallTarget target) {
        if (release == null) return null;
        try {
            GitHubRelease.Asset asset = release.asset(target);
            if (bundled == null) return asset;
            int versionOrder = GitHubRelease.compareVersions(asset.version(), bundled.version());
            if (versionOrder > 0) return asset;
            if (versionOrder == 0 && asset.versionCode() > bundled.versionCode()) return asset;
            return null;
        } catch (IOException unavailable) {
            return null;
        }
    }

    static String availableInstallerVersion(GitHubRelease.Asset installer, String currentVersion) {
        return availableInstallerVersion(installer, new Installed(currentVersion == null ? "" : currentVersion, 0));
    }

    static String availableInstallerVersion(GitHubRelease.Asset installer, Installed self) {
        if (installer == null || self == null || !GitHubRelease.isVersion(self.version())) return null;
        int versionOrder = GitHubRelease.compareVersions(installer.version(), self.version());
        if (versionOrder > 0) {
            return installer.displayVersion();
        }
        if (versionOrder == 0 && installer.versionCode() > 0 && self.code() > 0
                && installer.versionCode() > self.code()) {
            return installer.displayVersion();
        }
        return null;
    }
}
