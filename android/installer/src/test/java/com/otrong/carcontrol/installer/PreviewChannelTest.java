package com.otrong.carcontrol.installer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class PreviewChannelTest {

    @Test
    public void stableChannelMakesZeroPreviewRequestsAndRejectsRcTagsEvenWithoutPrereleaseFlag() throws Exception {
        JSONObject stablePhone = makeRelease("phone-v1.0.9", false, 0, "", InstallTarget.PHONE);
        JSONObject stableWear = makeRelease("wear-v1.0.9", false, 0, "",
                InstallTarget.BAND, InstallTarget.BAND_LITE, InstallTarget.WATCH);
        JSONObject leakedRc = makeRelease("phone-v1.1.0-rc.1", false, 250, "", InstallTarget.PHONE);
        JSONObject companion = makeRelease("v1.0.8", false, 0, "", InstallTarget.values());
        byte[] stableCatalog = new JSONObject()
                .put("releases", new JSONArray()
                        .put(leakedRc)
                        .put(stablePhone)
                        .put(stableWear)
                        .put(companion))
                .toString()
                .getBytes(StandardCharsets.UTF_8);

        List<String> requestedUrls = new ArrayList<String>();
        GitHubRelease.Updates updates = GitHubRelease.latestUpdates(
                UpdateChannel.Channel.STABLE, 102, (url, maxSize, timeout) -> {
                    requestedUrls.add(url);
                    if (url.endsWith("/updates/latest.json")) return stableCatalog;
                    throw new AssertionError("Unexpected URL in STABLE mode: " + url);
                });

        assertEquals(1, requestedUrls.size());
        assertEquals("https://car.otrong.com/updates/latest.json", requestedUrls.get(0));
        assertFalse(updates.hasAnyPreviewRelease());
        assertEquals("phone-v1.0.9", updates.forTarget(InstallTarget.PHONE).tag());
        assertEquals("wear-v1.0.9", updates.forTarget(InstallTarget.BAND).tag());
    }

    @Test
    public void previewChannelMergesPerTargetFallsBackToStableAndBlocksVivoZeppAndDraft() throws Exception {
        JSONObject stablePhone = makeRelease("phone-v1.0.9", false, 249, "", InstallTarget.PHONE);
        JSONObject stableWear = makeRelease("wear-v1.0.9", false, 249, "",
                InstallTarget.BAND, InstallTarget.BAND_LITE, InstallTarget.WATCH);
        JSONObject companion = makeRelease("v1.0.8", false, 0, "", InstallTarget.values());
        byte[] stableCatalog = new JSONObject()
                .put("releases", new JSONArray().put(stablePhone).put(stableWear).put(companion))
                .toString()
                .getBytes(StandardCharsets.UTF_8);

        JSONObject rc1 = makeRelease("phone-v1.1.0-rc.1", true, 250, "RC1", InstallTarget.PHONE);
        JSONObject rc2 = makeRelease("phone-v1.1.0-rc.2", true, 251, "RC2", InstallTarget.PHONE)
                .put("target_version", "1.1.0")
                .put("known_risks", "重点测试全套圆形外圈电量表盘");
        JSONObject vivoPrerelease = makeRelease("vivo-v1.1.0-rc.1", true, 30, "RC1", InstallTarget.BAND);
        JSONObject zeppPrerelease = makeRelease("zepp-v1.1.0-rc.1", true, 30, "RC1", InstallTarget.BAND);
        JSONObject draftWear = makeRelease("wear-v1.1.0-rc.1", true, 251, "RC1", InstallTarget.WATCH)
                .put("draft", true);
        byte[] previewCatalog = new JSONObject()
                .put("active", true)
                .put("releases", new JSONArray()
                        .put(rc1)
                        .put(rc2)
                        .put(vivoPrerelease)
                        .put(zeppPrerelease)
                        .put(draftWear))
                .toString()
                .getBytes(StandardCharsets.UTF_8);

        GitHubRelease.Updates merged = GitHubRelease.latestUpdates(
                UpdateChannel.Channel.PREVIEW, 103, (url, maxSize, timeout) -> {
                    if (url.endsWith("/updates/latest.json")) return stableCatalog;
                    if (url.endsWith("/updates/preview.json")) return previewCatalog;
                    throw new IOException("unreachable: " + url);
                });

        assertTrue(merged.hasAnyPreviewRelease());
        GitHubRelease.Release phoneRel = merged.forTarget(InstallTarget.PHONE);
        assertEquals("phone-v1.1.0-rc.2", phoneRel.tag());
        assertEquals("1.1.0", phoneRel.version());
        assertEquals(251, phoneRel.versionCode());
        assertEquals("RC2", phoneRel.badgeOrDefault());
        assertEquals("重点测试全套圆形外圈电量表盘", phoneRel.knownRisks());
        assertEquals("phone-v1.0.9", merged.stableForTarget(InstallTarget.PHONE).tag());

        // Wear targets have no valid preview release, so they seamlessly fall back to stable 1.0.9
        assertEquals("wear-v1.0.9", merged.forTarget(InstallTarget.BAND).tag());
        assertFalse(merged.forTarget(InstallTarget.BAND).isPreview());
        assertEquals("wear-v1.0.9", merged.forTarget(InstallTarget.WATCH).tag());
    }

    @Test
    public void previewWithdrawKillSwitchStopsImmediatelyWithoutFallingBackToGitHubPrereleases() throws Exception {
        JSONObject stablePhone = makeRelease("phone-v1.0.9", false, 249, "", InstallTarget.PHONE);
        JSONObject companion = makeRelease("v1.0.8", false, 0, "", InstallTarget.values());
        byte[] stableCatalog = new JSONObject()
                .put("releases", new JSONArray().put(stablePhone).put(companion))
                .toString()
                .getBytes(StandardCharsets.UTF_8);

        JSONObject withdrawnRc = makeRelease("phone-v1.1.0-rc.1", true, 250, "RC1", InstallTarget.PHONE);
        byte[] withdrawnPreview = new JSONObject()
                .put("active", false)
                .put("releases", new JSONArray().put(withdrawnRc))
                .toString()
                .getBytes(StandardCharsets.UTF_8);

        List<String> calls = new ArrayList<String>();
        GitHubRelease.Updates merged = GitHubRelease.latestUpdates(
                UpdateChannel.Channel.PREVIEW, 103, (url, maxSize, timeout) -> {
                    calls.add(url);
                    if (url.endsWith("/updates/latest.json")) return stableCatalog;
                    if (url.endsWith("/updates/preview.json")) return withdrawnPreview;
                    throw new AssertionError("Kill switch must not fall back to GitHub API: " + url);
                });

        assertTrue(merged.isPreviewWithdrawn());
        assertFalse(merged.hasAnyPreviewRelease());
        assertEquals("phone-v1.0.9", merged.forTarget(InstallTarget.PHONE).tag());
        assertEquals(2, calls.size());
    }

    @Test
    public void sameVersionNameHigherVersionCodeTriggersUpdateAndPromotedStableAutoRejoins() throws Exception {
        GitHubRelease.Release rc2 = GitHubRelease.parse(
                makeRelease("phone-v1.1.0-rc.2", true, 251, "RC2", InstallTarget.PHONE).toString(),
                true);
        GitHubRelease.Release stableOld = GitHubRelease.parse(
                makeRelease("phone-v1.0.9", false, 249, "", InstallTarget.PHONE).toString(),
                false);
        GitHubRelease.Release stablePromoted = GitHubRelease.parse(
                makeRelease("phone-v1.1.0", false, 251, "", InstallTarget.PHONE).toString(),
                false);
        GitHubRelease.Release stableNewer = GitHubRelease.parse(
                makeRelease("phone-v1.1.1", false, 252, "", InstallTarget.PHONE).toString(),
                false);

        // Installed RC1 (1.1.0 #250) -> Online RC2 (1.1.0 #251): must detect UPDATE!
        AppUpdate rcUpgrade = AppUpdate.compare(
                null, rc2, InstallTarget.PHONE,
                new AppUpdate.Installed("1.1.0", 250),
                UpdateChannel.Channel.PREVIEW, true);
        assertEquals(AppUpdate.Comparison.UPDATE, rcUpgrade.comparison());
        assertTrue(rcUpgrade.preview());
        assertEquals("1.1.0 (RC2 · #251)", rcUpgrade.displayVersion());

        // Installed RC2 (1.1.0 #251) -> Online RC2 (1.1.0 #251): CURRENT
        AppUpdate rcCurrent = AppUpdate.compare(
                null, rc2, InstallTarget.PHONE,
                new AppUpdate.Installed("1.1.0", 251),
                UpdateChannel.Channel.PREVIEW, true);
        assertEquals(AppUpdate.Comparison.CURRENT, rcCurrent.comparison());

        // User switches back to STABLE while online stable is still 1.0.9 (#249): AHEAD_PREVIEW (no downgrade error)
        AppUpdate ahead = AppUpdate.compare(
                null, stableOld, InstallTarget.PHONE,
                new AppUpdate.Installed("1.1.0", 251),
                UpdateChannel.Channel.STABLE, true);
        assertEquals(AppUpdate.Comparison.AHEAD_PREVIEW, ahead.comparison());

        // Once 1.1.0 (#251) is promoted to stable (or 1.1.1 is released), selectEffectiveRelease picks stable
        assertEquals("phone-v1.1.0",
                UpdateChannel.selectEffectiveRelease(stablePromoted, rc2, UpdateChannel.Channel.PREVIEW, 103).tag());
        assertFalse(UpdateChannel.selectEffectiveRelease(stablePromoted, rc2, UpdateChannel.Channel.PREVIEW, 103).isPreview());
        assertEquals("phone-v1.1.1",
                UpdateChannel.selectEffectiveRelease(stableNewer, rc2, UpdateChannel.Channel.PREVIEW, 103).tag());

        // min_installer_code guard prevents incompatible older installer from picking preview
        GitHubRelease.Release futureRc = GitHubRelease.parse(
                makeRelease("phone-v1.2.0-rc.1", true, 260, "RC1", InstallTarget.PHONE)
                        .put("min_installer_code", 110)
                        .toString(),
                true);
        assertEquals("phone-v1.0.9",
                UpdateChannel.selectEffectiveRelease(stableOld, futureRc, UpdateChannel.Channel.PREVIEW, 103).tag());
    }

    @Test
    public void verifiesPackageVersionCodeConsistencyAndPersistsChannelMetadata() throws Exception {
        GitHubRelease.Asset rcAsset = new GitHubRelease.Asset(
                "phone-v1.1.0-rc.2", InstallTarget.PHONE.asset, 1024, "ab".repeat(32), 251, 2, "RC2");
        InstallPackages.verifyOnlineVersionMatch(rcAsset, "1.1.0", 251);
        assertThrows(IOException.class, () -> InstallPackages.verifyOnlineVersionMatch(rcAsset, "1.0.9", 251));
        assertThrows(IOException.class, () -> InstallPackages.verifyOnlineVersionMatch(rcAsset, "1.1.0", 250));

        // Installer self-update supports same-SemVer higher build code on preview channel
        GitHubRelease.Asset installerRc2 = new GitHubRelease.Asset(
                "installer-v1.1.0-rc.2", GitHubRelease.INSTALLER_ASSET, 2048, "cd".repeat(32), 105, 2, "RC2");
        assertEquals("1.1.0 (RC2 · #105)",
                AppUpdate.availableInstallerVersion(installerRc2, new AppUpdate.Installed("1.1.0", 104)));
        assertNull(AppUpdate.availableInstallerVersion(installerRc2, new AppUpdate.Installed("1.1.0", 105)));

        // WearInstallStatusStore persists wear & phone channel + tag cleanly
        Map<String, String> backing = new HashMap<String, String>();
        WearInstallStatusStore.Store store = WearInstallStatusStore.mapStore(backing);
        assertTrue(WearInstallStatusStore.recordInstall(
                store, InstallTarget.BAND, "1.1.0", "小米 Watch S4", 1766900000000L,
                UpdateChannel.Channel.PREVIEW, "wear-v1.1.0-rc.1"));
        WearInstallStatusStore.Record wearRec = WearInstallStatusStore.read(store);
        assertNotNull(wearRec);
        assertEquals("preview", wearRec.channel());
        assertEquals("wear-v1.1.0-rc.1", wearRec.releaseTag());

        assertTrue(WearInstallStatusStore.recordPhoneInstall(
                store, UpdateChannel.Channel.PREVIEW, "phone-v1.1.0-rc.2", 1766900005000L));
        WearInstallStatusStore.PhoneRecord phoneRec = WearInstallStatusStore.readPhoneInstall(store);
        assertNotNull(phoneRec);
        assertEquals("preview", phoneRec.channel());
        assertEquals("phone-v1.1.0-rc.2", phoneRec.releaseTag());
    }

    private static JSONObject makeRelease(String tag, boolean prerelease, int versionCode,
                                          String badge, InstallTarget... targets) throws Exception {
        JSONArray assets = new JSONArray();
        for (InstallTarget target : targets) {
            assets.put(new JSONObject()
                    .put("name", target.asset)
                    .put("state", "uploaded")
                    .put("size", 1024)
                    .put("digest", "sha256:" + "ab".repeat(32))
                    .put("browser_download_url", "https://car.otrong.com/" + tag + "/" + target.asset));
        }
        JSONObject rel = new JSONObject()
                .put("tag_name", tag)
                .put("prerelease", prerelease)
                .put("draft", false)
                .put("assets", assets);
        if (versionCode > 0) rel.put("version_code", versionCode);
        if (badge != null && !badge.isEmpty()) rel.put("preview_badge", badge);
        return rel;
    }
}
