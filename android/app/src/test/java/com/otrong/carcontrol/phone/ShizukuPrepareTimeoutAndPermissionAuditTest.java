package com.otrong.carcontrol.phone;

import android.app.AppOpsManager;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 (zero Robolectric) regression suite for Hub #880 / #882 / Issue #571:
 * 1. Shizuku temporary screen 4-stage timing breakdown (bindUserService connected / display created /
 *    relay attached / visible) and exact stuck-stage attribution in logs &amp; receipts;
 * 2. Extended PREPARE_MS window (safe against 4,800ms edge while below 8,000ms Vela timeout) and
 *    zero-display short-TTL service pre-warming guard;
 * 3. Android OS system checks &amp; cross-vendor ROM (ColorOS, HyperOS/MIUI, OriginOS, MagicOS,
 *    HarmonyOS/EMUI, One UI, Flyme, Stock Android) dual-app permission / AppOps auditing and
 *    zero-PII diagnostic bundle formatting;
 * 4. Step-by-step full prerequisite checklist, dual-app settings jump wiring, and timeout guidance.
 */
public final class ShizukuPrepareTimeoutAndPermissionAuditTest {

    @Test
    public void stageTimelinePinpointsEveryStuckMilestoneAndTracksPrewarmReuse() {
        long t0 = 10_000L;

        // 1. Stalled at bindUserService connected
        ShizukuJump.StageTimeline bindStall = new ShizukuJump.StageTimeline(t0);
        assertEquals(ShizukuJump.PrepareStage.BIND_USER_SERVICE, bindStall.stuckStage());
        String bindBreak = bindStall.formatStageBreakdown(t0 + 6410L);
        assertTrue(bindBreak.contains("卡在[bindUserService connected/Shizuku服务连接，等待6410ms] · 总耗时 6410ms"));
        assertTrue(bindBreak.contains("bindUserService connected=未完成"));

        // 2. Stalled at display created (after Android 16 removalChecked probe)
        ShizukuJump.StageTimeline displayStall = new ShizukuJump.StageTimeline(t0);
        displayStall.markBindConnected(t0 + 1120L);
        displayStall.markRemovalChecked(t0 + 2050L);
        assertEquals(ShizukuJump.PrepareStage.DISPLAY_CREATED, displayStall.stuckStage());
        String displayBreak = displayStall.formatStageBreakdown(t0 + 6405L);
        assertTrue(displayBreak.contains("卡在[display created/创建临时屏幕，等待4355ms] · 总耗时 6405ms"));
        assertTrue(displayBreak.contains("bindUserService connected=1120ms"));
        assertTrue(displayBreak.contains("removalChecked=2050ms[+930ms]"));
        assertTrue(displayBreak.contains("display created=未完成"));

        // 3. Stalled at relay attached (typical ColorOS / OEM lockscreen-show or bg-popup interception)
        ShizukuJump.StageTimeline relayStall = new ShizukuJump.StageTimeline(t0);
        relayStall.markBindConnected(t0 + 950L);
        relayStall.markDisplayCreated(t0 + 1580L);
        assertEquals(ShizukuJump.PrepareStage.RELAY_ATTACHED, relayStall.stuckStage());
        String relayBreak = relayStall.formatStageBreakdown(t0 + 6412L);
        assertTrue(relayBreak.contains("卡在[relay attached/拉起临时中继页，等待4832ms] · 总耗时 6412ms"));
        assertTrue(relayBreak.contains("display created=1580ms[+630ms]"));
        assertTrue(relayBreak.contains("relay attached=未完成"));

        // 4. Stalled at visible (activity attached in onCreate, but never reached visible two-frame resume)
        ShizukuJump.StageTimeline visibleStall = new ShizukuJump.StageTimeline(t0);
        visibleStall.markPrewarmed(t0);
        visibleStall.markDisplayCreated(t0 + 380L);
        visibleStall.markRelayAttached(t0 + 620L);
        assertEquals(ShizukuJump.PrepareStage.VISIBLE, visibleStall.stuckStage());
        assertTrue(visibleStall.prewarmed());
        String visibleBreak = visibleStall.formatStageBreakdown(t0 + 6408L);
        assertTrue(visibleBreak.contains("卡在[visible/临时页渲染可见，等待5788ms] · 总耗时 6408ms"));
        assertTrue(visibleBreak.contains("bindUserService connected=0ms[预热复用]"));
        assertTrue(visibleBreak.contains("relay attached=620ms[+240ms]"));
        assertTrue(visibleBreak.contains("visible=未完成"));

        // 5. All four milestones completed cleanly
        visibleStall.markVisible(t0 + 690L);
        assertNull(visibleStall.stuckStage());
        String okBreak = visibleStall.formatStageBreakdown(t0 + 690L);
        assertTrue(okBreak.contains("准备完成 · 总耗时 690ms"));
        assertTrue(okBreak.contains("visible=690ms[+70ms]"));
    }

    @Test
    public void timeoutAndPermissionBlockedFallbackIncludeStageTimingAndDualAppGuidanceInLogsAndReceipts() {
        long t0 = 50_000L;
        ShizukuJump.StageTimeline relayStall = new ShizukuJump.StageTimeline(t0);
        relayStall.markBindConnected(t0 + 880L);
        relayStall.markDisplayCreated(t0 + 1490L);

        JumpPermissionInspector.SystemValidation colorOsSys = new JumpPermissionInspector.SystemValidation(
                36, "16", JumpPermissionInspector.RomProfile.COLOROS,
                false, false, true, "shizuku_binder(UID 2000)");
        JumpPermissionInspector.SubjectPermAudit host = new JumpPermissionInspector.SubjectPermAudit(
                "口袋车控", "com.otrong.carcontrol.phone", true, true, true, false,
                JumpPermissionInspector.PermStatus.UNREADABLE, "coloros_private",
                JumpPermissionInspector.PermStatus.UNREADABLE, "coloros_private",
                JumpPermissionInspector.PermStatus.ALLOWED, true,
                JumpPermissionInspector.PermStatus.ALLOWED,
                true,
                JumpPermissionInspector.PermStatus.ALLOWED,
                JumpPermissionInspector.PermStatus.ALLOWED,
                false, 10, true,
                Collections.<String>emptyList());
        JumpPermissionInspector.SubjectPermAudit gwmTarget = new JumpPermissionInspector.SubjectPermAudit(
                "长城汽车", "com.gwm.fusion", false, true, true, false,
                JumpPermissionInspector.PermStatus.UNREADABLE, "coloros_private",
                JumpPermissionInspector.PermStatus.UNREADABLE, "coloros_private",
                JumpPermissionInspector.PermStatus.NOT_DECLARED, false,
                JumpPermissionInspector.PermStatus.NOT_APPLICABLE,
                false,
                JumpPermissionInspector.PermStatus.ALLOWED,
                JumpPermissionInspector.PermStatus.DENIED,
                false, -1, true,
                Arrays.asList("op#70(RUN_ANY_IN_BACKGROUND)=IGNORED(1)"));
        JumpPermissionInspector.AuditReport audit =
                new JumpPermissionInspector.AuditReport(colorOsSys, host, gwmTarget);

        String detailed = relayStall.formatDetailedFailureMessage(
                "临时屏幕准备超时", t0 + 6415L, "长城汽车", audit);
        assertTrue(detailed.contains("临时屏幕准备超时 · 卡在[relay attached/拉起临时中继页"));
        assertTrue(detailed.contains("bindUserService connected=880ms"));
        assertTrue(detailed.contains("display created=1490ms[+610ms]"));
        assertTrue(detailed.contains("检测到待修复项：长城汽车[电池未设为无限制/系统后台运行权限受限"));
        assertTrue(detailed.contains("请检查「口袋车控」的「锁屏显示」「后台弹出界面」与悬浮窗，以及「长城汽车」的「后台弹出界面」权限"));
        assertTrue(detailed.contains("车企 App 无「锁屏显示」开关属正常现象"));

        String wearCompact = relayStall.formatCompactWearFallbackReceipt(
                "临时屏幕准备超时", t0 + 6415L, "长城汽车", JumpPermissionInspector.RomProfile.COLOROS);
        assertTrue(wearCompact.contains("临时屏幕准备超时（卡在拉起临时中继页[relay attached]·6415ms）"));
        assertTrue(wearCompact.contains("未点击，按原设置解锁后继续"));
        assertTrue(wearCompact.contains("请检查口袋车控与长城汽车「锁屏显示/后台弹出界面」与后台无限制权限"));

        // ActionRouter uses compact receipt for wearable when matching current failure, never leaking stale text
        assertEquals(wearCompact,
                ActionRouter.resolveJumpFallbackReplyNote(detailed, detailed, wearCompact, true));
        assertEquals(detailed + "，未点击，按原设置解锁后继续",
                ActionRouter.resolveJumpFallbackReplyNote(detailed, detailed, wearCompact, false));
        assertEquals("屏幕状态已变化，未点击，按原设置解锁后继续",
                ActionRouter.resolveJumpFallbackReplyNote("屏幕状态已变化", detailed, wearCompact, true));
    }

    @Test
    public void prepareWindowAndLightweightPrewarmStayWithinWearTimeoutAndZeroDisplaySafetyBounds() throws Exception {
        // Must exceed old 4,800ms edge while leaving >= 1,500ms headroom below Vela's 8,000ms request timeout
        assertTrue(ShizukuJump.PREPARE_MS >= 6000L);
        assertTrue(ShizukuJump.PREPARE_MS <= 6500L);
        assertEquals(6400L, ShizukuJump.PREPARE_MS);
        assertEquals(8000L, ShizukuJump.PREWARM_IDLE_TTL_MS);
        assertTrue(ShizukuJump.PREWARM_COOLDOWN_MS >= ShizukuJump.PREWARM_IDLE_TTL_MS);

        // Static source guard: warmup() in JumpDisplayService must never create VirtualDisplay or send PendingIntent
        String serviceSrc = readPhoneSource("JumpDisplayService.java");
        int warmupStart = serviceSrc.indexOf("public synchronized void warmup()");
        int openStart = serviceSrc.indexOf("public synchronized void open(");
        assertTrue(warmupStart > 0 && openStart > warmupStart);
        String warmupBody = serviceSrc.substring(warmupStart, openStart);
        assertFalse(warmupBody.contains("createVirtualDisplay"));
        assertFalse(warmupBody.contains(".send("));
    }

    @Test
    public void detectsAllAndroidRomProfilesValidatesOsCapabilitiesAndClassifiesOemAppOpsSafely() {
        assertEquals(JumpPermissionInspector.RomProfile.COLOROS,
                JumpPermissionInspector.detectRomProfile("OPPO", "OPPO", "PLG110_17.0.2"));
        assertEquals(JumpPermissionInspector.RomProfile.COLOROS,
                JumpPermissionInspector.detectRomProfile("OnePlus", "OnePlus", ""));
        assertEquals(JumpPermissionInspector.RomProfile.COLOROS,
                JumpPermissionInspector.detectRomProfile("realme", "realme", ""));
        assertEquals(JumpPermissionInspector.RomProfile.XIAOMI_HYPEROS,
                JumpPermissionInspector.detectRomProfile("Xiaomi", "Redmi", "OS2.0"));
        assertEquals(JumpPermissionInspector.RomProfile.VIVO_ORIGINOS,
                JumpPermissionInspector.detectRomProfile("vivo", "iQOO", "PD2405"));
        assertEquals(JumpPermissionInspector.RomProfile.HONOR_MAGICOS,
                JumpPermissionInspector.detectRomProfile("HONOR", "HONOR", "MagicOS 9.0"));
        assertEquals(JumpPermissionInspector.RomProfile.HUAWEI_EMUI,
                JumpPermissionInspector.detectRomProfile("HUAWEI", "HUAWEI", "HarmonyOS 4.2"));
        assertEquals(JumpPermissionInspector.RomProfile.SAMSUNG_ONEUI,
                JumpPermissionInspector.detectRomProfile("samsung", "samsung", "OneUI 7"));
        assertEquals(JumpPermissionInspector.RomProfile.MEIZU_FLYME,
                JumpPermissionInspector.detectRomProfile("Meizu", "meizu", "Flyme 11"));
        assertEquals(JumpPermissionInspector.RomProfile.STOCK_ANDROID,
                JumpPermissionInspector.detectRomProfile("Google", "google", "BP2A.250605"));

        // Android OS system validation across API 33, API 35, API 36, cleanup-blocked, and container
        JumpPermissionInspector.SystemValidation api33 = new JumpPermissionInspector.SystemValidation(
                33, "13", JumpPermissionInspector.RomProfile.STOCK_ANDROID, false, false, false, "local_appops");
        assertFalse(api33.virtualDisplaySupported());
        assertTrue(api33.summaryForSettings().contains("需 Android 14+"));

        JumpPermissionInspector.SystemValidation api36FirstRun = new JumpPermissionInspector.SystemValidation(
                36, "16", JumpPermissionInspector.RomProfile.COLOROS, false, false, false, "shizuku_binder(UID 2000)");
        assertTrue(api36FirstRun.virtualDisplaySupported());
        assertTrue(api36FirstRun.needsAndroid16RemovalProbe());

        JumpPermissionInspector.SystemValidation api36Blocked = new JumpPermissionInspector.SystemValidation(
                36, "16", JumpPermissionInspector.RomProfile.COLOROS, false, true, false, "local_appops");
        assertFalse(api36Blocked.virtualDisplaySupported());

        JumpPermissionInspector.SystemValidation container = new JumpPermissionInspector.SystemValidation(
                35, "15", JumpPermissionInspector.RomProfile.HUAWEI_EMUI, true, false, false, "public_api_only");
        assertFalse(container.virtualDisplaySupported());

        // AppOps mode mapping & dynamic OEM op discovery classification
        assertEquals(JumpPermissionInspector.PermStatus.ALLOWED,
                JumpPermissionInspector.PermStatus.fromAppOpsMode(AppOpsManager.MODE_ALLOWED));
        assertEquals(JumpPermissionInspector.PermStatus.DENIED,
                JumpPermissionInspector.PermStatus.fromAppOpsMode(AppOpsManager.MODE_IGNORED));
        assertEquals(JumpPermissionInspector.PermStatus.DENIED,
                JumpPermissionInspector.PermStatus.fromAppOpsMode(AppOpsManager.MODE_ERRORED));
        assertEquals(JumpPermissionInspector.PermStatus.FOREGROUND_ONLY,
                JumpPermissionInspector.PermStatus.fromAppOpsMode(AppOpsManager.MODE_FOREGROUND));
        assertEquals(JumpPermissionInspector.PermStatus.DEFAULT,
                JumpPermissionInspector.PermStatus.fromAppOpsMode(AppOpsManager.MODE_DEFAULT));

        Map<Integer, String> lockOps = new LinkedHashMap<Integer, String>();
        Map<Integer, String> bgOps = new LinkedHashMap<Integer, String>();
        Map<Integer, String> interesting = new LinkedHashMap<Integer, String>();
        JumpPermissionInspector.classifyDiscoveredOp(10020, "OP_SHOW_WHEN_LOCKED", lockOps, bgOps, interesting);
        JumpPermissionInspector.classifyDiscoveredOp(10021, "OP_BACKGROUND_START_ACTIVITY", lockOps, bgOps, interesting);
        JumpPermissionInspector.classifyDiscoveredOp(118, "OPLUS_LOCK_SCREEN_SHOW", lockOps, bgOps, interesting);
        JumpPermissionInspector.classifyDiscoveredOp(119, "OPLUS_START_BG_ACTIVITY", lockOps, bgOps, interesting);
        JumpPermissionInspector.classifyDiscoveredOp(10008, "OP_AUTO_START", lockOps, bgOps, interesting);
        JumpPermissionInspector.classifyDiscoveredOp(14, "OP_READ_SMS", lockOps, bgOps, interesting);

        assertTrue(lockOps.containsKey(Integer.valueOf(10020)));
        assertTrue(lockOps.containsKey(Integer.valueOf(118)));
        assertTrue(bgOps.containsKey(Integer.valueOf(10021)));
        assertTrue(bgOps.containsKey(Integer.valueOf(119)));
        assertTrue(interesting.containsKey(Integer.valueOf(10008)));
        assertFalse(interesting.containsKey(Integer.valueOf(14)));

        // Null context inspection degrades safely without throwing
        JumpPermissionInspector.AuditReport safeNull = JumpPermissionInspector.inspect(null, null, null, false);
        assertNotNull(safeNull);
        assertNotNull(safeNull.system());
    }

    @Test
    public void diagnosticBundleAndSettingsChecklistExposeDualAppPermissionsAndStageTimings() throws Exception {
        JumpPermissionInspector.SystemValidation colorOsSys = new JumpPermissionInspector.SystemValidation(
                36, "16", JumpPermissionInspector.RomProfile.COLOROS,
                false, false, true, "shizuku_binder(UID 2000)");
        JumpPermissionInspector.SubjectPermAudit host = new JumpPermissionInspector.SubjectPermAudit(
                "口袋车控", "com.otrong.carcontrol.phone", true, true, true, false,
                JumpPermissionInspector.PermStatus.DENIED, "oem_op#118(OPLUS_LOCK_SCREEN_SHOW)",
                JumpPermissionInspector.PermStatus.ALLOWED, "oem_op#119(OPLUS_START_BG_ACTIVITY)",
                JumpPermissionInspector.PermStatus.ALLOWED, true,
                JumpPermissionInspector.PermStatus.ALLOWED,
                true,
                JumpPermissionInspector.PermStatus.ALLOWED,
                JumpPermissionInspector.PermStatus.ALLOWED,
                false, 10, true,
                Arrays.asList("op#118(OPLUS_LOCK_SCREEN_SHOW)=IGNORED(1)"));
        JumpPermissionInspector.SubjectPermAudit target = new JumpPermissionInspector.SubjectPermAudit(
                "长城汽车", "com.gwm.fusion", false, true, true, false,
                JumpPermissionInspector.PermStatus.UNREADABLE, "coloros_private",
                JumpPermissionInspector.PermStatus.DENIED, "oem_op#119(OPLUS_START_BG_ACTIVITY)",
                JumpPermissionInspector.PermStatus.NOT_DECLARED, false,
                JumpPermissionInspector.PermStatus.NOT_APPLICABLE,
                false,
                JumpPermissionInspector.PermStatus.ALLOWED,
                JumpPermissionInspector.PermStatus.ALLOWED,
                false, -1, true,
                Arrays.asList("op#119(OPLUS_START_BG_ACTIVITY)=IGNORED(1)"));
        JumpPermissionInspector.AuditReport jumpReport =
                new JumpPermissionInspector.AuditReport(colorOsSys, host, target);

        FeedbackDiagnosticProbes.HostKeepAliveHealth keepHost =
                new FeedbackDiagnosticProbes.HostKeepAliveHealth(
                        "ColorOS（OPPO / 一加 / 真我）", "COLOROS", true,
                        FeedbackDiagnosticProbes.STANDBY_BUCKET_ACTIVE, false,
                        true, false, true, true, true, false, true,
                        Collections.<FeedbackDiagnosticProbes.HistoricalExitEntry>emptyList());
        FeedbackDiagnosticProbes.TargetOfficialAppHealth keepTarget =
                new FeedbackDiagnosticProbes.TargetOfficialAppHealth(
                        "com.gwm.fusion", "长城汽车", true, "3.4.5", 345L, false, true, false);

        String keepAliveSection = FeedbackDiagnosticProbes.formatKeepAliveSection(keepHost, keepTarget, jumpReport);
        assertTrue(keepAliveSection.contains(
                "锁屏跳转系统校验: Android=16(API 36) | ROM=ColorOS（OPPO / 一加 / 真我）[ColorOS]"
                        + " | 临时屏系统支持=true(API16首跑已验=true/回收受限=false) | 容器受限=false"
                        + " | AppOps探针=shizuku_binder(UID 2000)"));
        assertTrue(keepAliveSection.contains(
                "锁屏与后台弹出权限(口袋车控): 锁屏显示=DENIED(oem_op#118(OPLUS_LOCK_SCREEN_SHOW))"
                        + " | 后台弹出界面=ALLOWED(oem_op#119(OPLUS_START_BG_ACTIVITY))"
                        + " | 悬浮窗(SAW)=ALLOWED"));
        assertTrue(keepAliveSection.contains(
                "锁屏与后台弹出权限(长城汽车 com.gwm.fusion): 锁屏显示=UNREADABLE(coloros_private)"
                        + " | 后台弹出界面=DENIED(oem_op#119(OPLUS_START_BG_ACTIVITY))"
                        + " | 悬浮窗(SAW)=NOT_DECLARED(声明=false) | 电池无限制=false"));

        // ActiveConfigDigest includes Shizuku临时屏阶段 line when present
        ShizukuJump.PrereqSnapshot ready = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.6.0", 1086L, true, false, 13, true, 2000, true);
        String stageSummary = "临时屏幕准备超时 · 卡在[relay attached/拉起临时中继页，等待4820ms] · 总耗时 6410ms";
        FeedbackDiagnosticProbes.ActiveConfigDigest configDigest =
                new FeedbackDiagnosticProbes.ActiveConfigDigest(
                        "GWM", "长城汽车", true, 3, "fd6b24cf604b",
                        false, false, true, false, true, true, false, true,
                        "CONFIRM_AFTER_UNLOCK", false, false, 1, "包名锁定", "ALLOW",
                        "AUTO", 4, 0, "none", "preview(phone-v1.1.5-rc.1)",
                        FeedbackDiagnosticProbes.ShizukuDiagnosticDigest.fromSnapshot(ready, stageSummary));
        String activeSection = FeedbackDiagnosticProbes.formatActiveConfigDigestSection(configDigest);
        assertTrue(activeSection.contains("Shizuku增强: 三态=已就绪"));
        assertTrue(activeSection.contains("Shizuku临时屏阶段: " + stageSummary));

        // Settings status displays full 6-step checklist and flags confirmed permission blockers
        String settingsCopy = ShizukuJump.formatSettingsStatus(
                ready, true, true, true, "长城汽车", stageSummary, jumpReport);
        assertTrue(settingsCopy.contains("前置待补齐：Shizuku 与双开关已就绪，但检测到下方系统权限/保活项未满足"));
        assertTrue(settingsCopy.contains("全前置核对清单："));
        assertTrue(settingsCopy.contains("① 安装 Shizuku（Android 14+）：[已就绪]"));
        assertTrue(settingsCopy.contains("② 无线调试/ADB 启动服务：[已运行]"));
        assertTrue(settingsCopy.contains("③ 授权口袋车控：[已授权]"));
        assertTrue(settingsCopy.contains("④ 开启增强模式并保存：[已勾选]"));
        assertTrue(settingsCopy.contains("· 口袋车控：[待修复] 锁屏显示=已拒绝"));
        assertEquals(Arrays.asList("后台弹出界面=已拒绝", "电池未设为无限制"),
                target.listIssues(JumpPermissionInspector.RomProfile.COLOROS));
        assertTrue(settingsCopy.contains("· 长城汽车：[待修复] 后台弹出界面=已拒绝、电池未设为无限制"));
        assertTrue(settingsCopy.contains("无「锁屏显示」开关属正常现象"));

        JumpPermissionInspector.SubjectPermAudit colorOsTargetOk = new JumpPermissionInspector.SubjectPermAudit(
                "长城汽车", "com.gwm.fusion", false, true, true, false,
                JumpPermissionInspector.PermStatus.UNREADABLE, "coloros_private",
                JumpPermissionInspector.PermStatus.UNREADABLE, "coloros_private",
                JumpPermissionInspector.PermStatus.NOT_DECLARED, false,
                JumpPermissionInspector.PermStatus.NOT_APPLICABLE,
                true,
                JumpPermissionInspector.PermStatus.ALLOWED,
                JumpPermissionInspector.PermStatus.ALLOWED,
                false, -1, true,
                Collections.<String>emptyList());
        assertEquals(Collections.singletonList("后台弹出界面待手动确认开启"),
                colorOsTargetOk.listIssues(JumpPermissionInspector.RomProfile.COLOROS));
        assertTrue(colorOsTargetOk.settingsStatusLine(JumpPermissionInspector.RomProfile.COLOROS)
                .contains("无「锁屏显示」开关属正常现象"));
        assertTrue(settingsCopy.contains("设置 → 应用 → 应用管理 → 对应应用 → 权限管理"));
        assertTrue(settingsCopy.contains("⑥ 息屏实测："));

        // Verify unified TripSettings wires both host & target permission jump buttons
        String tripSettingsSrc = readPhoneSource("TripSettings.java");
        assertTrue(tripSettingsSrc.contains("JumpPermissionInspector.openHostJumpPermissionSettings("));
        assertTrue(tripSettingsSrc.contains("JumpPermissionInspector.openTargetJumpPermissionSettings("));
    }

    @Test
    public void manifestDeclaresDisableKeyguardAndUndeclaredFsiNeverCausesFalseDenied() throws Exception {
        String manifestXml = readPhoneManifest();
        assertTrue(manifestXml.contains("android.permission.DISABLE_KEYGUARD"));

        // Undeclared USE_FULL_SCREEN_INTENT on Android 14+ must resolve to NOT_DECLARED, never false DENIED
        assertEquals(JumpPermissionInspector.PermStatus.NOT_APPLICABLE,
                JumpPermissionInspector.resolveHostFullScreenIntentStatus(33, false, false));
        assertEquals(JumpPermissionInspector.PermStatus.NOT_DECLARED,
                JumpPermissionInspector.resolveHostFullScreenIntentStatus(34, false, false));
        assertEquals(JumpPermissionInspector.PermStatus.NOT_DECLARED,
                JumpPermissionInspector.resolveHostFullScreenIntentStatus(36, false, true));
        assertEquals(JumpPermissionInspector.PermStatus.DENIED,
                JumpPermissionInspector.resolveHostFullScreenIntentStatus(35, true, false));
        assertEquals(JumpPermissionInspector.PermStatus.ALLOWED,
                JumpPermissionInspector.resolveHostFullScreenIntentStatus(35, true, true));

        // On Stock Android / Samsung One UI, NOT_DECLARED FSI must degrade to NOT_APPLICABLE instead of false DENIED
        JumpPermissionInspector.OpProbeResultView stockNoFsi =
                JumpPermissionInspector.probeNonDedicatedRomLockscreenFallback(
                        JumpPermissionInspector.RomProfile.STOCK_ANDROID,
                        JumpPermissionInspector.PermStatus.NOT_DECLARED);
        assertEquals(JumpPermissionInspector.PermStatus.NOT_APPLICABLE, stockNoFsi.status);
        assertEquals("aosp_no_separate_op", stockNoFsi.source);

        JumpPermissionInspector.OpProbeResultView oneUiDeniedFsi =
                JumpPermissionInspector.probeNonDedicatedRomLockscreenFallback(
                        JumpPermissionInspector.RomProfile.SAMSUNG_ONEUI,
                        JumpPermissionInspector.PermStatus.DENIED);
        assertEquals(JumpPermissionInspector.PermStatus.DENIED, oneUiDeniedFsi.status);
        assertEquals("android14_fsi", oneUiDeniedFsi.source);

        // Diagnostic output formats NOT_DECLARED cleanly rather than false DENIED
        JumpPermissionInspector.SystemValidation stockSys = new JumpPermissionInspector.SystemValidation(
                35, "15", JumpPermissionInspector.RomProfile.STOCK_ANDROID,
                false, false, true, "local_appops");
        JumpPermissionInspector.SubjectPermAudit hostNoFsi = new JumpPermissionInspector.SubjectPermAudit(
                "口袋车控", "com.otrong.carcontrol.phone", true, true, true, false,
                stockNoFsi.status, stockNoFsi.source,
                JumpPermissionInspector.PermStatus.ALLOWED, "android_saw_bal",
                JumpPermissionInspector.PermStatus.ALLOWED, true,
                JumpPermissionInspector.PermStatus.NOT_DECLARED,
                true,
                JumpPermissionInspector.PermStatus.ALLOWED,
                JumpPermissionInspector.PermStatus.ALLOWED,
                false, 10, true,
                Collections.<String>emptyList());
        assertFalse(hostNoFsi.hasConfirmedBlocker());
        String diag = JumpPermissionInspector.formatDiagnosticLines(
                new JumpPermissionInspector.AuditReport(stockSys, hostNoFsi, null));
        assertTrue(diag.contains("全屏锁屏通知(FSI)=NOT_DECLARED"));
        assertFalse(diag.contains("全屏锁屏通知(FSI)=DENIED"));
    }

    private static String readPhoneManifest() throws Exception {
        String[] candidates = new String[]{
                "src/main/AndroidManifest.xml",
                "app/src/main/AndroidManifest.xml",
                "android/app/src/main/AndroidManifest.xml"
        };
        for (int i = 0; i < candidates.length; i++) {
            File f = new File(candidates[i]);
            if (f.isFile()) {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new IllegalStateException("AndroidManifest.xml not found");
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
