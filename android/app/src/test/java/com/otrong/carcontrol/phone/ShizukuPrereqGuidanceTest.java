package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 (zero Robolectric) regression suite for Issue #571 / Hub #863:
 * 1. Shizuku 3-state classification (未安装 / 未运行 / 未授权) + ready & platform guard states;
 * 2. Phone UI & wearable blocked hints delivering complete prerequisite steps (including
 *    "允许跳转官方 App 执行") and distinct 3-state visibility;
 * 3. Settings UI real-time 3-state display and transparent, non-silent dual-switch linkage;
 * 4. Zero-PII diagnostic bundle Shizuku 3-state & foreground-switch status line.
 */
public final class ShizukuPrereqGuidanceTest {

    @Test
    public void classifiesThreeCoreShizukuStatesAndPlatformGuardsDeterministically() {
        ShizukuJump.PrereqSnapshot notInstalled = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, false, null, 0L, false, false, -1, false, -1, false);
        assertEquals(ShizukuJump.State.NOT_INSTALLED, notInstalled.state());
        assertEquals("未安装", notInstalled.state().shortLabel());
        assertEquals("-", notInstalled.formattedPackageVersion());
        assertEquals("-", notInstalled.formattedServiceMode());
        assertFalse(notInstalled.isReady());
        assertNotNull(notInstalled.readinessError());
        assertTrue(notInstalled.readinessError().contains("未安装 Shizuku"));

        ShizukuJump.PrereqSnapshot notRunning = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, false, false, -1, false, -1, true);
        assertEquals(ShizukuJump.State.NOT_RUNNING, notRunning.state());
        assertEquals("未运行", notRunning.state().shortLabel());
        assertEquals("13.6.0(1086)", notRunning.formattedPackageVersion());
        assertEquals("-", notRunning.formattedServiceMode());
        assertFalse(notRunning.isReady());
        assertTrue(notRunning.readinessError().contains("未运行"));

        ShizukuJump.PrereqSnapshot unauthorized = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, true, false, 13, false, 2000, true);
        assertEquals(ShizukuJump.State.UNAUTHORIZED, unauthorized.state());
        assertEquals("未授权", unauthorized.state().shortLabel());
        assertEquals("ADB(2000)", unauthorized.formattedServiceMode());
        assertFalse(unauthorized.isReady());
        assertTrue(unauthorized.readinessError().contains("未授权"));

        ShizukuJump.PrereqSnapshot ready = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, true, false, 13, true, 2000, true);
        assertEquals(ShizukuJump.State.READY, ready.state());
        assertEquals("已就绪", ready.state().shortLabel());
        assertTrue(ready.isReady());
        assertNull(ready.readinessError());

        // Edge & safety guards remain strictly enforced
        assertEquals(ShizukuJump.State.UNSUPPORTED_ANDROID,
                ShizukuJump.classifyState(33, false, false, true, true, false, 13, true, 2000));
        assertEquals(ShizukuJump.State.CLEANUP_BLOCKED,
                ShizukuJump.classifyState(36, true, false, true, true, false, 13, true, 2000));
        assertEquals(ShizukuJump.State.ERROR,
                ShizukuJump.classifyState(36, false, true, true, true, false, 13, true, 2000));
        assertEquals(ShizukuJump.State.OUTDATED_SERVICE,
                ShizukuJump.classifyState(36, false, false, true, true, false, 12, true, 2000));
        assertEquals(ShizukuJump.State.OUTDATED_SERVICE,
                ShizukuJump.classifyState(36, false, false, true, true, true, 13, true, 2000));
        assertEquals(ShizukuJump.State.NON_ADB_MODE,
                ShizukuJump.classifyState(36, false, false, true, true, false, 13, true, 0));
    }

    @Test
    public void gwmV3BlockedHintsDistinguishThreeStatesAndDeliverCompletePrerequisites() throws Exception {
        BrandConfig gwm = new BrandConfig(BrandPack.parse(loadBrandPackJson("gwm.json")));
        assertTrue(gwm.controls.foregroundLaunch());

        ShizukuJump.PrereqSnapshot notInstalled = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, false, null, 0L, false, false, -1, false, -1, false);
        ShizukuJump.PrereqSnapshot notRunning = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, false, false, -1, false, -1, false);
        ShizukuJump.PrereqSnapshot unauthorized = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, true, false, 13, false, 2000, true);
        ShizukuJump.PrereqSnapshot readyJumpOff = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, true, false, 13, true, 2000, false);

        String wearNotInstalled = ForegroundLaunchPolicy.prepareBlockedHint(
                gwm, CarAction.LOCK, ControlDirection.UNLOCK, false, false, gwm.appName, true, notInstalled);
        String wearNotRunning = ForegroundLaunchPolicy.prepareBlockedHint(
                gwm, CarAction.LOCK, ControlDirection.UNLOCK, false, false, gwm.appName, true, notRunning);
        String wearUnauthorized = ForegroundLaunchPolicy.prepareBlockedHint(
                gwm, CarAction.LOCK, ControlDirection.UNLOCK, false, false, gwm.appName, true, unauthorized);
        String wearReadyJumpOff = ForegroundLaunchPolicy.prepareBlockedHint(
                gwm, CarAction.LOCK, ControlDirection.UNLOCK, false, false, gwm.appName, true, readyJumpOff);

        // Wearable blocked receipts clearly distinguish all 3 states and give full steps
        assertTrue(wearNotInstalled.startsWith("未发送："));
        assertTrue(wearNotInstalled.contains("Shizuku未安装"));
        assertTrue(wearNotInstalled.contains("允许跳转官方 App 执行"));
        assertTrue(wearNotInstalled.contains("安装并启动 Shizuku"));
        assertTrue(wearNotInstalled.contains("增强模式"));

        assertTrue(wearNotRunning.contains("Shizuku未运行"));
        assertTrue(wearNotRunning.contains("启动 Shizuku 服务"));
        assertTrue(wearNotRunning.contains("允许跳转官方 App 执行"));

        assertTrue(wearUnauthorized.contains("Shizuku未授权"));
        assertTrue(wearUnauthorized.contains("授权口袋车控"));
        assertTrue(wearUnauthorized.contains("允许跳转官方 App 执行"));

        assertTrue(wearReadyJumpOff.contains("Shizuku已就绪/增强未开"));
        assertTrue(wearReadyJumpOff.contains("Shizuku 增强模式"));

        assertNotEquals(wearNotInstalled, wearNotRunning);
        assertNotEquals(wearNotRunning, wearUnauthorized);
        assertNotEquals(wearNotInstalled, wearUnauthorized);

        // Phone blocked hints also distinguish all 3 states and enumerate complete steps 1 & 2
        String phoneNotInstalled = ForegroundLaunchPolicy.prepareBlockedHint(
                gwm, CarAction.LOCK, ControlDirection.UNLOCK, true, false, gwm.appName, false, notInstalled);
        String phoneNotRunning = ForegroundLaunchPolicy.prepareBlockedHint(
                gwm, CarAction.LOCK, ControlDirection.UNLOCK, true, false, gwm.appName, false, notRunning);
        String phoneUnauthorized = ForegroundLaunchPolicy.prepareBlockedHint(
                gwm, CarAction.LOCK, ControlDirection.UNLOCK, true, false, gwm.appName, false, unauthorized);

        assertTrue(phoneNotInstalled.contains("Shizuku：未安装"));
        assertTrue(phoneNotInstalled.contains("1.在「授权确认」开启「允许跳转官方 App 执行」"));
        assertTrue(phoneNotInstalled.contains("2.如需锁屏息屏跳转"));
        assertTrue(phoneNotRunning.contains("Shizuku：未运行"));
        assertTrue(phoneUnauthorized.contains("Shizuku：未授权"));

        // Once user enables "允许跳转官方 App 执行", prepare is never blocked (even if Shizuku is absent)
        assertEquals("", ForegroundLaunchPolicy.prepareBlockedHint(
                gwm, CarAction.LOCK, ControlDirection.UNLOCK, true, true, gwm.appName, true, notInstalled));
    }

    @Test
    public void settingsStatusExposesThreeStatesEvenBeforeEnablingToggleAndWarnsOnMissingJumpSwitch() {
        ShizukuJump.PrereqSnapshot notInstalled = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, false, null, 0L, false, false, -1, false, -1, false);
        String copyOff = ShizukuJump.formatSettingsStatus(
                notInstalled, false, false, true, "长城汽车", "暂无记录");
        assertTrue(copyOff.contains("Shizuku 三态：未安装"));
        assertTrue(copyOff.contains("1.开启上方「允许跳转官方 App 执行」"));
        assertTrue(copyOff.contains("3.开启「Shizuku 增强模式」并保存"));

        // Jump checked while foregroundLaunch unchecked -> explicit blocking warning in settings
        ShizukuJump.PrereqSnapshot notRunning = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, false, false, -1, false, -1, true);
        String halfEnabled = ShizukuJump.formatSettingsStatus(
                notRunning, false, true, true, "长城汽车", "暂无记录");
        assertTrue(halfEnabled.contains("Shizuku 三态：未运行（已安装 v13.6.0"));
        assertTrue(halfEnabled.contains("前置未满足：上方「允许跳转官方 App 执行」尚未开启"));

        // Both switches checked while Shizuku is running -> unauthorized vs ready
        ShizukuJump.PrereqSnapshot unauthorized = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, true, false, 13, false, 2000, true);
        String pendingAuth = ShizukuJump.formatSettingsStatus(
                unauthorized, true, true, true, "长城汽车", "暂无记录");
        assertTrue(pendingAuth.contains("Shizuku 三态：未授权"));
        assertTrue(pendingAuth.contains("前置待补齐"));

        ShizukuJump.PrereqSnapshot ready = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, true, false, 13, true, 2000, true);
        String allGood = ShizukuJump.formatSettingsStatus(
                ready, true, true, true, "长城汽车", "临时屏幕检查通过，未发送车控");
        assertTrue(allGood.contains("Shizuku 三态：已就绪"));
        assertTrue(allGood.contains("前置状态：全部满足"));
    }

    @Test
    public void transparentLinkagePromptsUserInsteadOfSilentEscalationAndExplainsLockedFallback() throws Exception {
        assertTrue(ForegroundLaunchPolicy.shouldPromptForegroundLinkageOnJumpEnable(true, true, false));
        assertFalse(ForegroundLaunchPolicy.shouldPromptForegroundLinkageOnJumpEnable(true, true, true));
        assertFalse(ForegroundLaunchPolicy.shouldPromptForegroundLinkageOnJumpEnable(true, false, false));
        assertFalse(ForegroundLaunchPolicy.shouldPromptForegroundLinkageOnJumpEnable(false, true, false));

        assertFalse(ForegroundLaunchPolicy.shouldShowSilentBrandDirectControlNoticeOnJumpEnable(true, true));
        assertTrue(ForegroundLaunchPolicy.shouldShowSilentBrandDirectControlNoticeOnJumpEnable(false, true));
        assertFalse(ForegroundLaunchPolicy.shouldShowSilentBrandDirectControlNoticeOnJumpEnable(false, false));

        ShizukuJump.PrereqSnapshot notInstalled = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, false, null, 0L, false, false, -1, false, -1, true);
        String fgBrandPrompt = ForegroundLaunchPolicy.jumpForegroundLinkagePromptMessage(
                true, "长城汽车", notInstalled);
        assertTrue(fgBrandPrompt.contains("长城汽车"));
        assertTrue(fgBrandPrompt.contains("不保存任何密码"));
        assertTrue(fgBrandPrompt.contains("1. 开启「允许跳转官方 App 执行」"));
        assertTrue(fgBrandPrompt.contains("未安装"));

        String bgBrandPrompt = ForegroundLaunchPolicy.jumpForegroundLinkagePromptMessage(
                false, "深蓝汽车", notInstalled);
        assertTrue(bgBrandPrompt.contains("原生支持后台静默直控"));
        assertTrue(bgBrandPrompt.contains("无需开启跳转或临时屏接力"));
        assertTrue(bgBrandPrompt.contains("弱网加速"));
        assertTrue(bgBrandPrompt.contains("控后自动冻结"));
        assertTrue(bgBrandPrompt.contains("熄屏音量键盲操"));
        assertFalse(bgBrandPrompt.contains("允许跳转官方 App 执行"));
        assertFalse(bgBrandPrompt.contains("是否同步勾选"));

        // Verify ShizukuJump.enable(true) never calls setForegroundLaunchEnabled silently in source
        String shizukuSrc = readPhoneSource("ShizukuJump.java");
        assertFalse(shizukuSrc.contains("setForegroundLaunchEnabled("));
        String tripSettingsSrc = readPhoneSource("TripSettings.java");
        assertTrue(tripSettingsSrc.contains("ForegroundLaunchPolicy.shouldShowSilentBrandDirectControlNoticeOnJumpEnable("));
        assertTrue(tripSettingsSrc.contains("ForegroundLaunchPolicy.shouldPromptForegroundLinkageOnJumpEnable("));

        // When both switches are ON and screen is locked, fallback note includes exact Shizuku 3-state
        String fallbackNote = ForegroundLaunchPolicy.lockedFallbackNoteWithShizukuHint(
                "已排队，请解锁手机后继续", true, true, notInstalled);
        assertEquals("已排队，请解锁手机后继续（Shizuku未安装，已转回解锁续跑）", fallbackNote);
        assertEquals("已排队，请解锁手机后继续",
                ForegroundLaunchPolicy.lockedFallbackNoteWithShizukuHint(
                        "已排队，请解锁手机后继续", false, true, notInstalled));
    }

    @Test
    public void diagnosticBundleIncludesShizukuThreeStateAndJumpSwitchLineAcrossAllStates() {
        ShizukuJump.PrereqSnapshot notInstalled = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, false, null, 0L, false, false, -1, false, -1, false);
        FeedbackDiagnosticProbes.ActiveConfigDigest gwmBlockedDigest =
                new FeedbackDiagnosticProbes.ActiveConfigDigest(
                        "GWM",
                        "长城汽车",
                        true,
                        3,
                        "fd6b24cf604b",
                        false,
                        false,
                        true,
                        false,
                        true,
                        false,
                        false,
                        true,
                        "CONFIRM_AFTER_UNLOCK",
                        false,
                        false,
                        1,
                        "包名锁定",
                        "ALLOW",
                        "AUTO",
                        4,
                        0,
                        "none",
                        "preview(phone-v1.1.5-rc.1)",
                        FeedbackDiagnosticProbes.ShizukuDiagnosticDigest.fromSnapshot(notInstalled));
        String formattedNotInstalled = FeedbackDiagnosticProbes.formatActiveConfigDigestSection(gwmBlockedDigest);
        assertTrue(formattedNotInstalled.contains("前台拉起=包声明:true/开关:false"));
        assertTrue(formattedNotInstalled.contains(
                "Shizuku增强: 三态=未安装 | 增强开关=false | 允许跳转开关=false(包声明=true)"
                        + " | 已安装=false | 版本=- | 服务运行=false | 已授权=false | 模式=-"));

        ShizukuJump.PrereqSnapshot unauthorized = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, true, false, 13, false, 2000, true);
        FeedbackDiagnosticProbes.ActiveConfigDigest gwmUnauthDigest =
                new FeedbackDiagnosticProbes.ActiveConfigDigest(
                        "GWM",
                        "长城汽车",
                        true,
                        3,
                        "fd6b24cf604b",
                        false,
                        false,
                        true,
                        false,
                        true,
                        true,
                        false,
                        true,
                        "CONFIRM_AFTER_UNLOCK",
                        false,
                        false,
                        1,
                        "包名锁定",
                        "ALLOW",
                        "AUTO",
                        4,
                        0,
                        "none",
                        "preview(phone-v1.1.5-rc.1)",
                        FeedbackDiagnosticProbes.ShizukuDiagnosticDigest.fromSnapshot(unauthorized));
        String formattedUnauth = FeedbackDiagnosticProbes.formatActiveConfigDigestSection(gwmUnauthDigest);
        assertTrue(formattedUnauth.contains(
                "Shizuku增强: 三态=未授权 | 增强开关=true | 允许跳转开关=true(包声明=true)"
                        + " | 已安装=true | 版本=13.6.0(1086) | 服务运行=true(v13) | 已授权=false | 模式=ADB(2000)"));
    }

    private static JSONObject loadBrandPackJson(String fileName) throws Exception {
        String[] dirs = new String[]{"../../brand-packs", "../brand-packs", "brand-packs"};
        for (int i = 0; i < dirs.length; i++) {
            File f = new File(dirs[i], fileName);
            if (f.isFile()) {
                String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                return new JSONObject(raw);
            }
        }
        throw new IllegalStateException("Brand pack file not found: " + fileName);
    }

    private static String readPhoneSource(String fileName) throws Exception {
        String[] candidates = new String[]{
                "src/main/java/com/otrong/carcontrol/phone/" + fileName,
                "app/src/main/java/com/otrong/carcontrol/phone/" + fileName,
                "android/app/src/main/java/com/otrong/carcontrol/phone/" + fileName
        };
        for (int i = 0; i < candidates.length; i++) {
            File f = new File(candidates[i]);
            if (f.isFile()) {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new IllegalStateException("Source file not found: " + fileName);
    }
}
