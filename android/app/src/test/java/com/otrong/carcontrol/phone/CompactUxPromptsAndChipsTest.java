package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit tests verifying MIUIX compact progressive-disclosure prompts, status banners,
 * matrix relay deduplication, and reusable {@link PhoneUiKit} micro-components across settings dialogs.
 */
public final class CompactUxPromptsAndChipsTest {

    @Test
    public void conciseControlAndForegroundCopyRemovesJargonAndCapsLength() {
        String topHint = ControlPolicy.compactConfirmationTopHint();
        assertTrue("Top hint should fit on a single compact line", topHint.length() <= 28);
        assertTrue(topHint.contains("二次确认"));

        String refreshSub = ControlPolicy.compactStrictRefreshSubtitle();
        assertTrue(refreshSub.length() <= 28);
        assertFalse("Must remove cross-brand internal jargon '与银河一致'",
                refreshSub.contains("银河"));
        assertFalse("Info detail must also avoid cross-brand jargon",
                ControlPolicy.strictRefreshInfoDetail(false).contains("银河"));

        String stateSub = ControlPolicy.compactSwitchStateCheckSubtitle();
        assertTrue(stateSub.length() <= 30);
        assertTrue(ControlPolicy.switchStateCheckInfoDetail().contains("无感钥匙"));

        String armedNormal = ControlPolicy.compactArmedControlSubtitle(false);
        String armedWarn = ControlPolicy.compactArmedControlSubtitle(true);
        assertEquals(CockpitControlBarPolicy.ARMED_CONCISE_SUBTITLE, armedNormal);
        assertTrue(armedWarn.contains("点此优化"));
        assertTrue(armedWarn.length() <= 32);

        String fgRequiredOn = ForegroundLaunchPolicy.compactSettingsSubtitle(true, true, "奇瑞汽车");
        String fgRequiredOff = ForegroundLaunchPolicy.compactSettingsSubtitle(true, false, "奇瑞汽车");
        String fgSilentOn = ForegroundLaunchPolicy.compactSettingsSubtitle(false, true, "比亚迪汽车");
        String fgSilentOff = ForegroundLaunchPolicy.compactSettingsSubtitle(false, false, "比亚迪汽车");
        assertTrue(fgRequiredOn.length() <= 32);
        assertTrue(fgRequiredOff.contains("奇瑞汽车"));
        assertTrue(fgSilentOn.contains("纯后台车型建议关闭"));
        assertTrue(fgSilentOff.contains("锁屏静默直控"));

        assertEquals("去检查 ›", ForegroundLaunchPolicy.compactOverlayActionLabel(true));
        assertEquals("去开启 ›", ForegroundLaunchPolicy.compactOverlayActionLabel(false));
        assertTrue(ForegroundLaunchPolicy.compactOverlayStatusSummary(true, "奇瑞汽车").contains("悬浮窗已就绪"));
        assertTrue(ForegroundLaunchPolicy.compactOverlayStatusSummary(false, "奇瑞汽车").contains("奇瑞汽车"));
    }

    @Test
    public void deduplicatesUniformRelaySuffixInConfirmationMatrixWhilePreservingMixedTierBadges() throws Exception {
        BrandConfig chery = loadBrand("chery.json");
        assertTrue(chery.controls.foregroundLaunch());
        // Uniform foreground-launch brands show a single top banner instead of repeating '· 需解锁接力' per row
        assertEquals("发动机", LockscreenExpectationAndSelfTest.decorateMatrixRowLabel(
                chery, CarAction.ENGINE, null, "发动机", false));
        assertEquals("车锁", LockscreenExpectationAndSelfTest.decorateMatrixRowLabel(
                chery, CarAction.LOCK, null, "车锁", false));
        assertTrue(ForegroundLaunchPolicy.compactMatrixRelayBanner(true, false, true, "奇瑞汽车")
                .contains("前台跳转模式"));
        assertTrue(ForegroundLaunchPolicy.compactMatrixRelayBanner(true, false, false, "奇瑞汽车")
                .contains("允许跳转官方 App 执行"));

        // Xiaomi mixed-tier lock row retains explicit per-row differentiation
        BrandConfig xiaomi = loadBrand("xiaomi.json");
        String xiaomiLockLabel = LockscreenExpectationAndSelfTest.decorateMatrixRowLabel(
                xiaomi, CarAction.LOCK, null, "车锁", false);
        assertTrue("Xiaomi mixed lock/unlock behavior must retain per-row badge",
                xiaomiLockLabel.contains("闭锁直控"));

        // Fine-grained per-action foregroundLaunchActions retain per-row '· 需解锁接力' only on affected actions
        BrandConfig pureByd = loadBrand("byd.json");
        assertEquals("车锁", LockscreenExpectationAndSelfTest.decorateMatrixRowLabel(
                pureByd, CarAction.LOCK, null, "车锁", false));

        JSONObject bydJson = new JSONObject(readRepoFile("brand-packs/byd.json"));
        bydJson.getJSONObject("controls")
                .put("foregroundLaunch", false)
                .put("foregroundLaunchActions", new JSONArray().put("trunk"));
        BrandConfig mixedByd = new BrandConfig(BrandPack.parse(bydJson));
        assertEquals("车锁 · 锁屏直控", LockscreenExpectationAndSelfTest.decorateMatrixRowLabel(
                mixedByd, CarAction.LOCK, null, "车锁", false));
        String trunkLabel = LockscreenExpectationAndSelfTest.decorateMatrixRowLabel(
                mixedByd, CarAction.TRUNK, null, "后备箱", false);
        assertTrue(trunkLabel.contains("需解锁接力"));
        assertEquals("", ForegroundLaunchPolicy.compactMatrixRelayBanner(false, true, true, "比亚迪汽车"));
    }

    @Test
    public void shizukuCompactPrereqBannerReflectsStateAndLinkageCleanly() {
        ShizukuJump.PrereqSnapshot missing = ShizukuJump.PrereqSnapshot.evaluate(
                34, false, false, false, "", 0L, false, false, 0, false, -1, false);
        assertTrue(TripSettings.compactPrereqBannerSummary(missing, false, false, true).contains("未安装"));
        assertEquals("使用指南 ›", TripSettings.compactPrereqBannerAction(missing));

        ShizukuJump.PrereqSnapshot unauthorized = ShizukuJump.PrereqSnapshot.evaluate(
                34, false, false, true, "13.5.4", 1086L, true, false, 13, false, 2000, false);
        assertTrue(TripSettings.compactPrereqBannerSummary(unauthorized, false, false, true).contains("未授权"));
        assertEquals("去授权 ›", TripSettings.compactPrereqBannerAction(unauthorized));

        ShizukuJump.PrereqSnapshot ready = ShizukuJump.PrereqSnapshot.evaluate(
                34, false, false, true, "13.5.4", 1086L, true, false, 13, true, 2000, true);
        assertTrue(TripSettings.compactPrereqBannerSummary(ready, false, true, true)
                .contains("允许跳转官方 App 执行"));
        assertTrue(TripSettings.compactPrereqBannerSummary(ready, true, true, true)
                .contains("Shizuku 已就绪"));
        assertEquals("环境体检 ›", TripSettings.compactPrereqBannerAction(ready));
    }

    @Test
    public void phoneUiKitAndRefactoredSheetsAdoptCompactPrimitivesAndPreserveGuards() throws IOException {
        String uiKit = readPhoneJava("PhoneUiKit.java");
        assertTrue(uiKit.contains("CompactSwitchRow compactSwitchRow("));
        assertTrue(uiKit.contains("HealthStatusBanner healthStatusBanner("));
        assertTrue(uiKit.contains("TextView inlineValueChip("));
        assertTrue(uiKit.contains("LinearLayout scopeTagGroup("));
        assertTrue(uiKit.contains("LinearLayout collapsibleDetailRow("));

        String main = readPhoneJava("MainActivity.java");
        assertTrue(main.contains("ControlPolicy.compactConfirmationTopHint()"));
        assertTrue(main.contains("LockscreenExpectationAndSelfTest.decorateMatrixRowLabel("));
        assertTrue(main.contains("ControlPolicy.compactArmedControlSubtitle("));
        assertFalse("Duplicate bottom confirmation paragraphs must be removed from showControlConfirmationSettings",
                main.contains("穿戴端支持锁屏点击与取消，也支持在穿戴端与手机通知栏联动确认"));

        String externalAuto = readPhoneJava("ExternalAutomationManager.java");
        assertTrue(externalAuto.contains("ui.compactSwitchRow("));
        assertTrue(externalAuto.contains("ui.healthStatusBanner("));

        String alerts = readPhoneJava("SmartVehicleAlerts.java");
        assertTrue(alerts.contains("ui.inlineValueChip("));
        assertTrue(alerts.contains("ui.healthStatusBanner("));

        String runtimeLogs = readPhoneJava("RuntimeLogSectionController.java");
        assertTrue(runtimeLogs.contains("ui.collapsibleDetailRow("));

        assertEquals(6, ConfigBackupController.BACKUP_SCOPE_TAGS.length);
        assertEquals(4, BluetoothKeyPanelController.REHEARSAL_SCOPE_TAGS.length);
        for (int i = 0; i < BluetoothKeyPanelController.REHEARSAL_SCOPE_TAGS.length; i++) {
            String tag = BluetoothKeyPanelController.REHEARSAL_SCOPE_TAGS[i];
            assertNotNull(tag);
            assertFalse("Seamless-key terminology guard must hold on rehearsal tags",
                    tag.contains("蓝牙钥匙"));
        }
    }

    private static BrandConfig loadBrand(String packFileName) throws Exception {
        String raw = readRepoFile("brand-packs/" + packFileName);
        return new BrandConfig(BrandPack.parse(new JSONObject(raw)));
    }

    private static String readPhoneJava(String fileName) throws IOException {
        return readRepoFile("android/app/src/main/java/com/otrong/carcontrol/phone/" + fileName);
    }

    private static String readRepoFile(String relativeFromRepoRoot) throws IOException {
        File cwd = new File(".").getCanonicalFile();
        File cursor = cwd;
        while (cursor != null) {
            File candidate = new File(cursor, relativeFromRepoRoot);
            if (candidate.isFile()) {
                return readUtf8(candidate);
            }
            cursor = cursor.getParentFile();
        }
        throw new IOException("Cannot locate repo file: " + relativeFromRepoRoot + " from " + cwd);
    }

    private static String readUtf8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FileInputStream in = new FileInputStream(file);
        try {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
