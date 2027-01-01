package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class AppUpdaterTest {
    private static final String LEGACY_CERT = "51219f2d00000000000000000000000000000000000000000000000000000001";
    private static final String ROTATED_CERT = "cc0c3a4b00000000000000000000000000000000000000000000000000000002";
    private static final String OTHER_CERT = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String SAMPLE_SHA = "2709cacba7a5f751b3f4884948086addac0e739c6f3492623b02840eab7a5798";
    private static final String WEAR_SHA = "55fd5db6a430c59ed017f34ffa7afc77df41e61fc04c6fb56f625445578429da";
    private static final String VIVO_SHA = "bd5251cffd5acb968cc7b41f120da865816c9dcfc3867b51ff13431421268b25";

    @Test
    public void formatsNestedReleaseNotesAndPreservesTheDisplayLimit() {
        String markdown = "# 更新\r\n- 一级\r\n  * [二级](https://example.com)\n\n\n`尾行`";
        assertEquals("更新\n• 一级\n  · 二级\n\n尾行", AppUpdater.formatNotes(markdown));
        String exact = "a".repeat(4000);
        assertEquals(exact, AppUpdater.formatNotes(exact));
        assertEquals("a".repeat(3999) + "…", AppUpdater.formatNotes(exact + "b"));
    }

    @Test
    public void versionParsingAndComparison() {
        assertTrue(AppUpdater.isVersion("0.6.29"));
        assertTrue(AppUpdater.isVersion("1.10.2"));
        assertFalse(AppUpdater.isVersion("0.6"));
        assertFalse(AppUpdater.isVersion("v0.6.29"));
        assertFalse(AppUpdater.isVersion(""));

        assertEquals("0.6.29", AppUpdater.versionOfTag("phone-v0.6.29"));
        assertEquals("0.6.15", AppUpdater.versionOfTag("wear-v0.6.15"));
        assertEquals("0.2.0", AppUpdater.versionOfTag("vivo-v0.2.0"));
        assertEquals("0.6.19", AppUpdater.versionOfTag("v0.6.19"));
        assertEquals("", AppUpdater.versionOfTag("beta-1"));

        assertTrue(AppUpdater.compareVersions("0.6.30", "0.6.29") > 0);
        assertTrue(AppUpdater.compareVersions("0.7.0", "0.6.99") > 0);
        assertEquals(0, AppUpdater.compareVersions("0.6.29", "0.6.29"));
        assertTrue(AppUpdater.compareVersions("0.6.28", "0.6.29") < 0);

        assertTrue(AppUpdater.isNewerVersion("0.6.29", "0.6.30"));
        assertFalse(AppUpdater.isNewerVersion("0.6.29", "0.6.29"));
        assertFalse(AppUpdater.isNewerVersion("0.6.30", "0.6.29"));
        assertFalse(AppUpdater.isNewerVersion("", "0.6.30"));
    }

    @Test
    public void parseMainUpdatesManifestSelectsNewestPhoneAndWear() throws Exception {
        String json = "{"
                + "\"releases\":["
                + "  {\"tag_name\":\"phone-v0.6.30\",\"name\":\"phone-v0.6.30\",\"draft\":false,\"prerelease\":false,"
                + "   \"body\":\"- 新增应用内更新\\r\\n  - 支持 SHA-256 校验\\r\\n- 修复已知问题\","
                + "   \"assets\":[{\"name\":\"pocket-car-control.apk\",\"size\":2380062,\"state\":\"uploaded\","
                + "     \"digest\":\"sha256:" + SAMPLE_SHA + "\","
                + "     \"browser_download_url\":\"https://car.otrong.com/phone-v0.6.30/pocket-car-control.apk\"}]},"
                + "  {\"tag_name\":\"phone-v0.6.31\",\"name\":\"phone-v0.6.31\",\"draft\":false,\"prerelease\":false,"
                + "   \"body\":\"- 新增多品牌通用蓝牙钥匙\\r\\n- 新增 iCAR 与东风奕派适配包\","
                + "   \"assets\":[{\"name\":\"pocket-car-control.apk\",\"size\":2547998,\"state\":\"uploaded\","
                + "     \"digest\":\"sha256:" + SAMPLE_SHA + "\","
                + "     \"browser_download_url\":\"https://car.otrong.com/phone-v0.6.31/pocket-car-control.apk\"}]},"
                + "  {\"tag_name\":\"phone-v0.7.0\",\"draft\":false,\"prerelease\":true,"
                + "   \"assets\":[{\"name\":\"pocket-car-control.apk\",\"size\":2380062,\"state\":\"uploaded\","
                + "     \"digest\":\"sha256:" + SAMPLE_SHA + "\","
                + "     \"browser_download_url\":\"https://car.otrong.com/phone-v0.7.0/pocket-car-control.apk\"}]},"
                + "  {\"tag_name\":\"v0.6.19\",\"draft\":false,\"prerelease\":false,"
                + "   \"body\":\"- 旧合集锚点说明\","
                + "   \"assets\":[{\"name\":\"pocket-car-control.apk\",\"size\":3179634,\"state\":\"uploaded\","
                + "     \"digest\":\"sha256:" + SAMPLE_SHA + "\","
                + "     \"browser_download_url\":\"https://car.otrong.com/v0.6.19/pocket-car-control.apk\"}]},"
                + "  {\"tag_name\":\"wear-v0.6.15\",\"draft\":false,\"prerelease\":false,"
                + "   \"body\":\"穿戴端更新说明\","
                + "   \"assets\":[{\"name\":\"wrist-car-control-watch.apk\",\"size\":1105220,\"state\":\"uploaded\","
                + "     \"digest\":\"sha256:" + WEAR_SHA + "\","
                + "     \"browser_download_url\":\"https://car.otrong.com/wear-v0.6.15/wrist-car-control-watch.apk\"}]}"
                + "]}";

        AppUpdater.UpdatesManifest manifest = AppUpdater.parseUpdatesManifest(json);
        assertNotNull(manifest.phone());
        assertEquals("phone-v0.6.31", manifest.phone().tag());
        assertEquals("0.6.31", manifest.phone().version());
        assertEquals(SAMPLE_SHA, manifest.phone().digestSha256());
        assertFalse(manifest.phone().isVivo());
        assertTrue(manifest.phone().body().contains("• 新增多品牌通用蓝牙钥匙"));

        // Recent phone history retains dedicated phone-v* releases newest-first without jump-cutting to legacy v0.6.19
        assertEquals(2, manifest.recentPhones().size());
        assertEquals("0.6.31", manifest.recentPhones().get(0).version());
        assertEquals("0.6.30", manifest.recentPhones().get(1).version());
        assertTrue(manifest.recentPhones().get(1).body().contains("• 新增应用内更新"));
        assertTrue(manifest.recentPhones().get(1).body().contains("  · 支持 SHA-256 校验"));

        assertNotNull(manifest.wear());
        assertEquals("wear-v0.6.15", manifest.wear().tag());
        assertEquals("0.6.15", manifest.wear().version());
        assertEquals(WEAR_SHA, manifest.wear().digestSha256());
    }

    @Test
    public void buildManualCheckDisplayIncludesRecentPhoneAndWearNotesWhenUpToDate() {
        AppUpdater.ReleaseInfo phone31 = new AppUpdater.ReleaseInfo(
                "phone-v0.6.31", "0.6.31", "phone-v0.6.31",
                "• 新增多品牌通用蓝牙钥匙\n• 新增奇瑞 iCAR 与东风奕派在线适配包",
                "pocket-car-control.apk", 2547998L, SAMPLE_SHA,
                "https://car.otrong.com/phone-v0.6.31/pocket-car-control.apk", false);
        AppUpdater.ReleaseInfo phone30 = new AppUpdater.ReleaseInfo(
                "phone-v0.6.30", "0.6.30", "phone-v0.6.30",
                "• 新增应用内更新检测与校验安装",
                "pocket-car-control.apk", 2380062L, SAMPLE_SHA,
                "https://car.otrong.com/phone-v0.6.30/pocket-car-control.apk", false);
        AppUpdater.ReleaseInfo wear17 = new AppUpdater.ReleaseInfo(
                "wear-v0.6.17", "0.6.17", "wear-v0.6.17",
                "• 修复 Vela 手表方形单屏车图切换竞态",
                "wrist-car-control-watch.apk", 1088768L, WEAR_SHA,
                "https://car.otrong.com/wear-v0.6.17/wrist-car-control-watch.apk", false);
        AppUpdater.ReleaseInfo vivo022 = new AppUpdater.ReleaseInfo(
                "vivo-v0.2.2", "0.2.2", "v0.2.2",
                "• 修复蓝河手表熄屏待机自动重连",
                "wrist-car-control-vivo-0.2.2.rpk", 534202L, VIVO_SHA,
                "https://car.otrong.com/vivo-v0.2.2/wrist-car-control-vivo-0.2.2.rpk", true);

        AppUpdater.CheckResult result = new AppUpdater.CheckResult(
                phone31, wear17, vivo022, List.of(phone31, phone30), List.of(wear17), null);

        AppUpdater.ManualCheckDisplay upToDate = AppUpdater.buildManualCheckDisplay(
                "0.6.31", "", false, result);
        assertEquals("当前已是最新版本", upToDate.title());
        assertEquals("手机端：当前 v0.6.31（已是最新）", upToDate.phoneStatusLine());
        assertEquals("穿戴端：最新可用 v0.6.17（wear-v0.6.17）", upToDate.wearStatusLine());
        assertEquals("", upToDate.errorLine());
        assertEquals(3, upToDate.sections().size());
        assertEquals("手机端最近更新 · v0.6.31", upToDate.sections().get(0).heading());
        assertTrue(upToDate.sections().get(0).body().contains("新增多品牌通用蓝牙钥匙"));
        assertEquals("手机端最近更新 · v0.6.30", upToDate.sections().get(1).heading());
        assertEquals("穿戴端最近更新 · v0.6.17", upToDate.sections().get(2).heading());
        assertTrue(upToDate.sections().get(2).body().contains("修复 Vela 手表方形单屏"));

        // When paired wearable has an available update, prioritize wearable update notes first
        AppUpdater.ManualCheckDisplay wearOutdated = AppUpdater.buildManualCheckDisplay(
                "0.6.31", "0.6.16", false, result);
        assertEquals("发现穿戴端新版本", wearOutdated.title());
        assertTrue(wearOutdated.wearStatusLine().contains("当前 v0.6.16 → 最新 v0.6.17（建议更新）"));
        assertEquals("穿戴端新版本 · v0.6.17", wearOutdated.sections().get(0).heading());
        assertEquals("手机端最近更新 · v0.6.31", wearOutdated.sections().get(1).heading());

        // BlueOS mode surfaces vivo channel status & notes
        AppUpdater.ManualCheckDisplay blueOsDisplay = AppUpdater.buildManualCheckDisplay(
                "0.6.31", "", true, result);
        assertEquals("当前已是最新版本", blueOsDisplay.title());
        assertTrue(blueOsDisplay.wearStatusLine().contains("vivo / iQOO 蓝河手表：最新可用 v0.2.2"));
        assertEquals("蓝河手表端最近更新 · v0.2.2", blueOsDisplay.sections().get(2).heading());

        // Network failure still builds non-empty status + error text
        AppUpdater.CheckResult failedResult = new AppUpdater.CheckResult(
                null, null, null, "检查更新失败：网络连接超时");
        AppUpdater.ManualCheckDisplay failedDisplay = AppUpdater.buildManualCheckDisplay(
                "0.6.31", "", false, failedResult);
        assertEquals("检查更新", failedDisplay.title());
        assertEquals("手机端：当前 v0.6.31", failedDisplay.phoneStatusLine());
        assertEquals("检查更新失败：网络连接超时", failedDisplay.errorLine());
        assertTrue(failedDisplay.sections().isEmpty());
    }

    @Test
    public void parseVivoManifestAllowsPrereleaseAndIsolatesChannel() throws Exception {
        String json = "{"
                + "\"tag_name\":\"vivo-v0.2.0\",\"name\":\"v0.2.0\",\"draft\":false,\"prerelease\":true,"
                + "\"body\":\"### 核心更新\\n- 蓝河手表握手修复\","
                + "\"assets\":[{\"name\":\"wrist-car-control-vivo-0.2.0.rpk\",\"size\":534202,\"state\":\"uploaded\","
                + "\"digest\":\"sha256:" + VIVO_SHA + "\","
                + "\"browser_download_url\":\"https://car.otrong.com/vivo-v0.2.0/wrist-car-control-vivo-0.2.0.rpk\"}]"
                + "}";

        AppUpdater.ReleaseInfo vivo = AppUpdater.parseVivoManifest(json);
        assertEquals("vivo-v0.2.0", vivo.tag());
        assertEquals("0.2.0", vivo.version());
        assertEquals(VIVO_SHA, vivo.digestSha256());
        assertTrue(vivo.isVivo());
        assertEquals("https://otrong.com/?tab=download&device=vivo", AppUpdater.wearDownloadUrl(true));
        assertEquals("https://otrong.com/", AppUpdater.wearDownloadUrl(false));
    }

    @Test(expected = java.io.IOException.class)
    public void parseVivoManifestRejectsDraft() throws Exception {
        String json = "{\"tag_name\":\"vivo-v0.3.0\",\"draft\":true,\"assets\":[]}";
        AppUpdater.parseVivoManifest(json);
    }

    @Test(expected = java.io.IOException.class)
    public void parseVivoManifestRejectsNonVivoTag() throws Exception {
        String json = "{\"tag_name\":\"wear-v0.6.15\",\"draft\":false,\"prerelease\":false,\"assets\":[]}";
        AppUpdater.parseVivoManifest(json);
    }

    @Test
    public void parseAndVerifySha256Sums() {
        String sums = "# comment\r\n"
                + "1b1be75d105a06ffd1e6a3fd98c9912da2ff98275b047a8db47f6af4f9c700d1  avatr-v1.brandpack\r\n"
                + SAMPLE_SHA.toUpperCase() + "  pocket-car-control.apk\r\n"
                + WEAR_SHA + " *wrist-car-control-watch.apk\n";

        assertEquals(SAMPLE_SHA, AppUpdater.parseSha256Sums(sums, "pocket-car-control.apk"));
        assertEquals(WEAR_SHA, AppUpdater.parseSha256Sums(sums, "wrist-car-control-watch.apk"));
        assertEquals("", AppUpdater.parseSha256Sums(sums, "missing.apk"));

        assertTrue(AppUpdater.verifySha256(SAMPLE_SHA.toUpperCase(), SAMPLE_SHA));
        assertFalse(AppUpdater.verifySha256(WEAR_SHA, SAMPLE_SHA));
        assertFalse(AppUpdater.verifySha256("invalid", SAMPLE_SHA));

        String helloSha = AppUpdater.sha256Hex("hello".getBytes(StandardCharsets.UTF_8));
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", helloSha);
    }

    @Test
    public void signingCompatibilitySupportsApkV31Rotation() {
        // Legacy -> Legacy
        assertTrue(AppUpdater.verifySigningCompatibility(Set.of(LEGACY_CERT), Set.of(LEGACY_CERT)));
        // Installed legacy -> v3.1 dual-signed on API 28-32 (legacy signer visible)
        assertTrue(AppUpdater.verifySigningCompatibility(Set.of(LEGACY_CERT), Set.of(LEGACY_CERT)));
        // Installed legacy -> v3.1 dual-signed on API 33+ (rotated signer + legacy in lineage history)
        assertTrue(AppUpdater.verifySigningCompatibility(Set.of(LEGACY_CERT), Set.of(ROTATED_CERT, LEGACY_CERT)));
        // Installed v3.1 dual-signed -> v3.1 dual-signed on API 33+
        assertTrue(AppUpdater.verifySigningCompatibility(Set.of(ROTATED_CERT, LEGACY_CERT), Set.of(ROTATED_CERT)));
        // Unknown third-party cert must be rejected
        assertFalse(AppUpdater.verifySigningCompatibility(Set.of(LEGACY_CERT, ROTATED_CERT), Set.of(OTHER_CERT)));
        // Empty sets rejected
        assertFalse(AppUpdater.verifySigningCompatibility(Set.of(), Set.of(LEGACY_CERT)));
        assertFalse(AppUpdater.verifySigningCompatibility(Set.of(LEGACY_CERT), Set.of()));
    }

    @Test
    public void cooldownSkipAndDialogGatePolicies() {
        long t0 = 1_700_000_000_000L;
        long cooldown = AppUpdater.AUTO_CHECK_COOLDOWN_MS;
        assertTrue(AppUpdater.shouldRunAutoCheck(0L, t0, cooldown));
        assertFalse(AppUpdater.shouldRunAutoCheck(t0, t0 + cooldown - 1, cooldown));
        assertTrue(AppUpdater.shouldRunAutoCheck(t0, t0 + cooldown, cooldown));
        // Clock jumped backwards should re-check safely
        assertTrue(AppUpdater.shouldRunAutoCheck(t0, t0 - 10_000L, cooldown));

        // Phone prompt gate
        assertTrue(AppUpdater.shouldPromptPhoneUpdate("0.6.29", "0.6.30", "", false, true, false, false));
        assertFalse(AppUpdater.shouldPromptPhoneUpdate("0.6.29", "0.6.30", "0.6.30", false, true, false, false));
        // Manual check ignores skip & overlay gate
        assertTrue(AppUpdater.shouldPromptPhoneUpdate("0.6.29", "0.6.30", "0.6.30", true, true, true, true));
        // Auto check respects freeNotice / officialDialog / overlay gate
        assertFalse(AppUpdater.shouldPromptPhoneUpdate("0.6.29", "0.6.30", "", false, false, false, false));
        assertFalse(AppUpdater.shouldPromptPhoneUpdate("0.6.29", "0.6.30", "", false, true, true, false));
        assertFalse(AppUpdater.shouldPromptPhoneUpdate("0.6.29", "0.6.30", "", false, true, false, true));

        // Wear prompt gate: never false-alarm when watch version is unavailable
        assertFalse(AppUpdater.shouldPromptWearUpdate("", "0.6.16", "", false, true, false, false));
        assertFalse(AppUpdater.shouldPromptWearUpdate(null, "0.6.16", "", true, true, false, false));
        assertTrue(AppUpdater.shouldPromptWearUpdate("0.6.15", "0.6.16", "", false, true, false, false));
        assertFalse(AppUpdater.shouldPromptWearUpdate("0.6.15", "0.6.16", "0.6.16", false, true, false, false));
        assertFalse(AppUpdater.shouldPromptWearUpdate("0.6.15", "0.6.15", "", false, true, false, false));
    }

    @Test
    public void urlHostAllowListChecks() {
        assertTrue(AppUpdater.isAllowedHost("car.otrong.com"));
        assertTrue(AppUpdater.isAllowedHost("github.com"));
        assertTrue(AppUpdater.isAllowedHost("objects.githubusercontent.com"));
        assertFalse(AppUpdater.isAllowedHost("evil.example.com"));
        assertFalse(AppUpdater.isAllowedHost(null));
    }

    @Test
    public void parseMainUpdatesManifestExtractsUnifiedWearVivoAsset() throws Exception {
        String json = "{"
                + "\"releases\":["
                + "  {\"tag_name\":\"phone-v0.6.30\",\"draft\":false,\"prerelease\":false,"
                + "   \"assets\":[{\"name\":\"pocket-car-control.apk\",\"size\":2380062,\"state\":\"uploaded\","
                + "     \"digest\":\"sha256:" + SAMPLE_SHA + "\","
                + "     \"browser_download_url\":\"https://car.otrong.com/phone-v0.6.30/pocket-car-control.apk\"}]},"
                + "  {\"tag_name\":\"wear-v0.6.17\",\"draft\":false,\"prerelease\":false,"
                + "   \"body\":\"- 穿戴与蓝河版本统一\","
                + "   \"assets\":["
                + "     {\"name\":\"wrist-car-control.rpk\",\"size\":412000,\"state\":\"uploaded\","
                + "      \"digest\":\"sha256:" + WEAR_SHA + "\","
                + "      \"browser_download_url\":\"https://car.otrong.com/wear-v0.6.17/wrist-car-control.rpk\"},"
                + "     {\"name\":\"wrist-car-control-vivo.rpk\",\"size\":535382,\"state\":\"uploaded\","
                + "      \"digest\":\"sha256:" + VIVO_SHA + "\","
                + "      \"browser_download_url\":\"https://car.otrong.com/wear-v0.6.17/wrist-car-control-vivo.rpk\"}"
                + "   ]}"
                + "]}";

        AppUpdater.UpdatesManifest manifest = AppUpdater.parseUpdatesManifest(json);
        assertNotNull(manifest.wear());
        assertEquals("0.6.17", manifest.wear().version());
        assertFalse(manifest.wear().isVivo());

        assertNotNull(manifest.vivo());
        assertEquals("wear-v0.6.17", manifest.vivo().tag());
        assertEquals("0.6.17", manifest.vivo().version());
        assertEquals("wrist-car-control-vivo.rpk", manifest.vivo().assetName());
        assertEquals(VIVO_SHA, manifest.vivo().digestSha256());
        assertTrue(manifest.vivo().isVivo());
    }

    @Test
    public void combinedAndStandaloneUpdateDialogFormattingAndPostUpgradeCooldownBypass() {
        long t0 = 1_700_000_000_000L;
        // Same phone version within cooldown stays throttled
        assertFalse(AppUpdater.shouldRunAutoCheck(
                t0, t0 + 10_000L, AppUpdater.AUTO_CHECK_COOLDOWN_MS, "0.6.30", "0.6.30"));
        // Right after phone APK upgrades from 0.6.30 -> 0.6.31, bypass cooldown once to check paired wearable
        assertTrue(AppUpdater.shouldRunAutoCheck(
                t0, t0 + 10_000L, AppUpdater.AUTO_CHECK_COOLDOWN_MS, "0.6.30", "0.6.31"));

        AppUpdater.ReleaseInfo phone = new AppUpdater.ReleaseInfo(
                "phone-v0.6.31", "0.6.31", "phone-v0.6.31", "• 修复蓝牙重连",
                "pocket-car-control.apk", 2400000L, SAMPLE_SHA,
                "https://car.otrong.com/phone-v0.6.31/pocket-car-control.apk", false);
        AppUpdater.ReleaseInfo wear = new AppUpdater.ReleaseInfo(
                "wear-v0.6.17", "0.6.17", "wear-v0.6.17", "• 新增表端同步优化",
                "wrist-car-control.rpk", 412000L, WEAR_SHA,
                "https://car.otrong.com/wear-v0.6.17/wrist-car-control.rpk", false);

        // Both phone and wearable outdated -> combined title & dual breakdown
        assertEquals("发现手机与穿戴端新版本",
                AppUpdater.buildPhoneUpdateTitle(phone, "0.6.16", wear));
        String combinedMsg = AppUpdater.buildPhoneUpdateMessage(
                "0.6.30", phone, WearVersionTracker.LABEL_VELA, "0.6.16", wear, true);
        assertTrue(combinedMsg.contains("【手机端】v0.6.30  →  v0.6.31"));
        assertTrue(combinedMsg.contains("【小米手环 / Vela 穿戴端】v0.6.16  →  v0.6.17（wear-v0.6.17）"));
        assertTrue(combinedMsg.contains("• 新增表端同步优化"));

        // Only phone outdated, wearable already up to date -> phone title + up-to-date note on manual check
        assertEquals("发现新版口袋车控 v0.6.31",
                AppUpdater.buildPhoneUpdateTitle(phone, "0.6.17", wear));
        String manualPhoneOnly = AppUpdater.buildPhoneUpdateMessage(
                "0.6.30", phone, WearVersionTracker.LABEL_VELA, "0.6.17", wear, true);
        assertTrue(manualPhoneOnly.contains("已是最新 wear-v0.6.17"));

        // Standalone BlueOS wearable update message
        AppUpdater.ReleaseInfo vivoWear = new AppUpdater.ReleaseInfo(
                "wear-v0.6.17", "0.6.17", "wear-v0.6.17", "• 蓝河表端统一版本",
                "wrist-car-control-vivo.rpk", 535382L, VIVO_SHA,
                "https://car.otrong.com/wear-v0.6.17/wrist-car-control-vivo.rpk", true);
        String vivoWearMsg = AppUpdater.buildWearUpdateMessage(
                WearVersionTracker.LABEL_BLUEOS, "0.2.1", vivoWear, true);
        assertTrue(vivoWearMsg.contains("当前表端：v0.2.1  →  最新版本：v0.6.17"));
        assertTrue(vivoWearMsg.contains("OrbitV"));

        // Manual check summary with legacy BlueOS watch vs cached version
        String legacySummary = AppUpdater.buildManualCheckSummary(
                "0.6.31", phone, WearVersionTracker.LABEL_BLUEOS, "", true, vivoWear, null);
        assertTrue(legacySummary.contains("已连接旧版蓝河表端"));
    }

    @Test
    public void parseVivoManifestSelectsStandardOrLiteAssetAccordingToWatchEdition() throws Exception {
        String dualAssetsJson = "{"
                + "\"tag_name\":\"vivo-v0.7.6\",\"name\":\"v0.7.6\",\"draft\":false,\"prerelease\":true,"
                + "\"body\":\"### 蓝河双版本\\n- 新增 Lite 轻量流畅版\","
                + "\"assets\":["
                + "{\"name\":\"wrist-car-control-vivo-0.7.6.rpk\",\"size\":534202,\"state\":\"uploaded\","
                + "\"digest\":\"sha256:" + VIVO_SHA + "\","
                + "\"browser_download_url\":\"https://car.otrong.com/vivo-v0.7.6/wrist-car-control-vivo-0.7.6.rpk\"},"
                + "{\"name\":\"wrist-car-control-vivo-lite-0.7.6.rpk\",\"size\":168420,\"state\":\"uploaded\","
                + "\"digest\":\"sha256:" + WEAR_SHA + "\","
                + "\"browser_download_url\":\"https://car.otrong.com/vivo-v0.7.6/wrist-car-control-vivo-lite-0.7.6.rpk\"}"
                + "]}";

        AppUpdater.ReleaseInfo standardPick = AppUpdater.parseVivoManifest(dualAssetsJson, false);
        assertEquals("wrist-car-control-vivo-0.7.6.rpk", standardPick.assetName());
        assertEquals(VIVO_SHA, standardPick.digestSha256());

        AppUpdater.ReleaseInfo litePick = AppUpdater.parseVivoManifest(dualAssetsJson, true);
        assertEquals("wrist-car-control-vivo-lite-0.7.6.rpk", litePick.assetName());
        assertEquals(WEAR_SHA, litePick.digestSha256());

        // Even if Lite asset appears first in JSON, Standard user still gets Standard RPK
        String reversedJson = "{"
                + "\"tag_name\":\"vivo-v0.7.6\",\"name\":\"v0.7.6\",\"draft\":false,\"prerelease\":true,"
                + "\"assets\":["
                + "{\"name\":\"wrist-car-control-vivo-lite-0.7.6.rpk\",\"size\":168420,\"state\":\"uploaded\","
                + "\"digest\":\"sha256:" + WEAR_SHA + "\","
                + "\"browser_download_url\":\"https://car.otrong.com/vivo-v0.7.6/wrist-car-control-vivo-lite-0.7.6.rpk\"},"
                + "{\"name\":\"wrist-car-control-vivo-0.7.6.rpk\",\"size\":534202,\"state\":\"uploaded\","
                + "\"digest\":\"sha256:" + VIVO_SHA + "\","
                + "\"browser_download_url\":\"https://car.otrong.com/vivo-v0.7.6/wrist-car-control-vivo-0.7.6.rpk\"}"
                + "]}";
        assertEquals("wrist-car-control-vivo-0.7.6.rpk",
                AppUpdater.parseVivoManifest(reversedJson, false).assetName());
    }

    @Test
    public void snapshotManualCheckSuppressesFalseAlarmOnPendingInstallAndSoftensOfflineCopy() {
        AppUpdater.ReleaseInfo phone90 = new AppUpdater.ReleaseInfo(
                "phone-v0.9.0", "0.9.0", "phone-v0.9.0",
                "• 蓝牙阈值预设",
                "pocket-car-control.apk", 2800000L, SAMPLE_SHA,
                "https://car.otrong.com/phone-v0.9.0/pocket-car-control.apk", false);
        AppUpdater.ReleaseInfo wear80 = new AppUpdater.ReleaseInfo(
                "wear-v0.8.0", "0.8.0", "wear-v0.8.0",
                "• 安装助手同屏布局",
                "wrist-car-control-watch.apk", 1100000L, WEAR_SHA,
                "https://car.otrong.com/wear-v0.8.0/wrist-car-control-watch.apk", false);
        AppUpdater.CheckResult result = new AppUpdater.CheckResult(
                phone90, wear80, null, List.of(phone90), List.of(wear80), null);

        // Case 1: Installer already flashed v0.8.0 (last handshake was v0.7.8), wrist app not opened yet
        WearVersionTracker.Snapshot flashedAwaitingOpen = new WearVersionTracker.Snapshot(
                "0.7.8", WearVersionTracker.LABEL_VELA, false, "0.8.0", "小米手环 9", false);
        assertFalse("auto-prompt must be suppressed when effectiveVersion matches latest",
                AppUpdater.shouldPromptWearUpdate(
                        flashedAwaitingOpen.effectiveVersion(), "0.8.0", "", false, true, false, false));

        AppUpdater.ManualCheckDisplay pendingUpToDate = AppUpdater.buildManualCheckDisplay(
                "0.9.1", flashedAwaitingOpen, WearDeviceMode.AUTO, result);
        assertEquals("当前已是最新版本", pendingUpToDate.title());
        assertEquals("穿戴端：已安装 v0.8.0（在穿戴端打开一次即可完成同步）", pendingUpToDate.wearStatusLine());
        assertEquals("手机端最近更新 · v0.9.0", pendingUpToDate.sections().get(0).heading());

        // Case 2: External install or disconnected watch with cached v0.7.8 and no installer record
        WearVersionTracker.Snapshot disconnectedCached = new WearVersionTracker.Snapshot(
                "0.7.8", WearVersionTracker.LABEL_VELA, false, "", "", false);
        AppUpdater.ManualCheckDisplay softenedOffline = AppUpdater.buildManualCheckDisplay(
                "0.9.1", disconnectedCached, WearDeviceMode.AUTO, result);
        assertEquals("发现穿戴端新版本（待连接确认）", softenedOffline.title());
        assertTrue(softenedOffline.wearStatusLine().contains("上次连接 v0.7.8 → 最新 v0.8.0"));
        assertTrue(softenedOffline.wearStatusLine().contains("打开表端即可刷新"));

        String offlinePromptBody = AppUpdater.buildWearUpdateMessage(
                WearVersionTracker.LABEL_VELA, "0.7.8", false, wear80, false);
        assertTrue(offlinePromptBody.contains("上次连接：v0.7.8  →  最新版本：v0.8.0"));
        assertTrue(offlinePromptBody.contains("打开一次「腕上车控」即可自动刷新版本"));
    }
}
